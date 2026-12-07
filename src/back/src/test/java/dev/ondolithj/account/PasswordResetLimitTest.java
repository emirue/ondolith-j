package dev.ondolithj.account;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.mail.FakeSmtp;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.json.JsonMapper;

/**
 * P-104 의 {@code reset-ip} 기본 한도(시간당 3)와 큐 넘침(1-E 스펙 3.5·6.3·6.5). 시험 HTTP 는 모두 127.0.0.1 에서 나가 같은 키를
 * 쓰므로 한 시험이 함께 본다(1-E2 계획 해석 12·25).
 */
@ExtendWith(OutputCaptureExtension.class)
class PasswordResetLimitTest {

	static final String PATH = "/api/account/password/forgot";

	static final String WARN = "메일 큐가 넘쳐 버렸습니다: 종류 password_reset";

	static final Duration WAIT = Duration.ofSeconds(10);

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper JSON = JsonMapper.builder().build();

	static AuthFixture f;

	static FakeSmtp smtp;

	interface Scenario {

		void run() throws Exception;
	}

	@BeforeAll
	static void start() throws Exception {
		// reset-ip 는 기본값(3) 그대로 — start 는 로그인·관리자 한도만 올린다. 쿠키 Secure 는 재설정 쿠키 시험용(이 클래스는 로그인하지 않는다)
		f = new AuthFixture().start(false, "--server.servlet.session.cookie.secure=true", "--ondolithj.mail.queue-capacity=1", "--ondolithj.mail.retry-delays=50ms,50ms",
				"--ondolithj.mail.io-timeout=10s", "--ondolithj.mail.exchange-timeout=10s");
		smtp = FakeSmtp.start(new FakeSmtp.Script());
	}

	@AfterAll
	static void stop() throws InterruptedException {
		try {
			smtp.close();
		}
		finally {
			f.close();
		}
	}

	/** 시간 창(한 시간)이 바뀐 실패만 한 번 다시 돈다(MailApiTest.withinOneHour 꼴). 시나리오가 가짜·계정을 스스로 만든다. */
	static void withinOneHour(Scenario s) throws Exception {
		long window = System.currentTimeMillis() / 3_600_000;
		try {
			s.run();
		}
		catch (AssertionError | Exception e) {
			if (System.currentTimeMillis() / 3_600_000 == window) {
				throw e;
			}
			s.run();
		}
	}

	static String email() {
		return "limit" + SEQ.incrementAndGet() + "@ondolith.test";
	}

	static HttpResponse<String> forgot(String email) throws Exception {
		return f.http().post(PATH, JSON.writeValueAsString(Map.of("email", email)));
	}

	static long rows() throws SQLException {
		try (Connection c = f.db(); ResultSet r = c.createStatement().executeQuery("SELECT count(*) FROM operation_logs")) {
			r.next();
			return r.getLong(1);
		}
	}

	static void awaitConnections(FakeSmtp s, int n) throws InterruptedException {
		long end = System.nanoTime() + WAIT.toNanos();
		while (s.connections() < n) {
			if (System.nanoTime() > end) {
				throw new AssertionError("가짜 SMTP 연결이 " + n + "개가 되지 않았습니다");
			}
			Thread.sleep(20);
		}
	}

	@Test
	void 설치_값이_secure_면_재설정_쿠키에_Secure() throws Exception {
		String token = f.ctx.getBean(PasswordReset.class).issue(f.user(email()));
		HttpResponse<String> r = f.http().post("/api/account/password/token", JSON.writeValueAsString(Map.of("token", token)));
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(204);
		assertThat(r.headers().allValues("set-cookie").stream().filter(c -> c.startsWith("ondolithj_reset=")))
			.singleElement().satisfies(c -> assertThat(c.split(";")).extracting(String::strip).contains("Secure"));
	}

	@Test
	void 큐가_넘쳐도_응답이_같고_WARN_한_줄_넷째부터는_있는_주소_없는_주소_모두_429(CapturedOutput out) throws Exception {
		withinOneHour(() -> {
			// 앞 시도의 일감을 비운다(받기 가짜로)
			f.mail(smtp.port());
			f.drainMail();
			int mark = out.getAll().length();
			long rows = rows();
			String first = email();
			String second = email();
			String third = email();
			String fourth = email();
			for (String e : List.of(first, second, third, fourth)) {
				f.user(e);
			}
			try (FakeSmtp held = FakeSmtp.start(new FakeSmtp.Script().holdGreeting())) {
				try {
					f.mail(held.port());
					HttpResponse<String> one = forgot(first);
					awaitConnections(held, 1);
					HttpResponse<String> two = forgot(second);
					HttpResponse<String> three = forgot(third);
					for (HttpResponse<String> r : List.of(one, two, three)) {
						assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(204);
						assertThat(r.body()).isEmpty();
					}
					assertThat(out.getAll().substring(mark).lines().filter(l -> l.contains(WARN)).toList()).hasSize(1);
					assertThat(rows()).isEqualTo(rows);

					HttpResponse<String> four = forgot(fourth);
					HttpResponse<String> five = forgot(email());
					for (HttpResponse<String> r : List.of(four, five)) {
						assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(429);
						assertThat(Long.parseLong(r.headers().firstValue("Retry-After").orElseThrow())).isBetween(1L, 3600L);
					}
					assertThat(four.body()).isEqualTo(five.body());

					// 메일 없음이 버킷보다 먼저다(16절 N-8)
					f.sql("DELETE FROM settings WHERE key LIKE 'mail.%'");
					assertThat(forgot(fourth).statusCode()).isEqualTo(409);
					f.mail(held.port());

					held.release();
					held.await(first, WAIT);
					held.await(second, WAIT);
					f.drainMail();
				}
				finally {
					held.release();
					f.mail(smtp.port());
				}
			}
		});
	}
}
