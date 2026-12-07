package dev.ondolithj.account;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.mail.FakeSmtp;
import jakarta.mail.Multipart;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.json.JsonMapper;

/**
 * P-104 비밀번호 찾기(1-E 스펙 6.4·6.5). 버킷은 크게 준다 — 한도·넘침은 PasswordResetLimitTest. 받는 주소는 시험마다 고유하고,
 * 「안 왔다」는 장벽(drainMail) 뒤 가짜가 받은 RCPT 명령으로 본다.
 */
@ExtendWith(OutputCaptureExtension.class)
class PasswordResetApiTest {

	static final String PATH = "/api/account/password/forgot";

	static final String NO_MAIL = "이 사이트는 아직 메일을 보낼 수 없어 비밀번호를 재설정할 수 없습니다. 사이트 관리자에게 문의하세요.";

	static final String LINK = "^http://site\\.ondolith\\.test/password/new#([A-Za-z0-9_-]{43})$";

	static final Duration WAIT = Duration.ofSeconds(10);

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper JSON = JsonMapper.builder().build();

	static AuthFixture f;

	static FakeSmtp smtp;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 요청 스레드가 계정 질의를 보내지 않는지 세려고 pg_stat_statements 를 올린다(SiteThemeApiTest 와 같다)
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		f.start(false, "--ondolithj.rate-limit.reset-ip-per-hour=100000", "--ondolithj.mail.retry-delays=50ms,50ms",
				"--ondolithj.mail.io-timeout=10s", "--ondolithj.mail.exchange-timeout=10s");
		f.sql("CREATE EXTENSION pg_stat_statements");
		f.sql("INSERT INTO settings (key, value) VALUES ('site.name', '재설정 사이트')"
				+ " ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value");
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

	@BeforeEach
	void receiving() throws SQLException {
		f.mail(smtp.port());
	}

	static String email() {
		return "forgot" + SEQ.incrementAndGet() + "@ondolith.test";
	}

	static String body(String email) {
		return JSON.writeValueAsString(Map.of("email", email));
	}

	/** 새 클라이언트로 보낸다 — 응답 쿠키를 견줄 수 있게. */
	static HttpResponse<String> forgot(String email) throws Exception {
		return f.http().post(PATH, body(email));
	}

	static List<String> cookieNames(HttpResponse<String> r) {
		return r.headers().allValues("set-cookie").stream().map(c -> c.substring(0, c.indexOf('='))).sorted().toList();
	}

	static long one(String sql, Object... params) throws SQLException {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getLong(1);
			}
		}
	}

	static long tokens(UUID id) throws SQLException {
		return one("SELECT count(*) FROM password_reset_tokens WHERE user_id = ?", id);
	}

	/** 사용자를 이메일로 찾는 질의의 호출 수(이 시험의 통계 질의는 뺀다). */
	static long lookups() throws SQLException {
		return one("SELECT coalesce(sum(calls), 0) FROM pg_stat_statements "
				+ "WHERE query ILIKE '%from users%where%email%' AND query NOT ILIKE '%pg_stat_statements%'");
	}

	static boolean rcpt(FakeSmtp s, String to) {
		return s.commands().stream().anyMatch(c -> c.toUpperCase(Locale.ROOT).startsWith("RCPT") && c.contains("<" + to + ">"));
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

	static void same204(List<HttpResponse<String>> rs) {
		for (HttpResponse<String> r : rs) {
			assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(204);
			assertThat(r.body()).isEmpty();
			assertThat(cookieNames(r)).isEqualTo(cookieNames(rs.get(0)));
		}
	}

	@Test
	void 있는_주소_없는_주소_비활성_주소에_같은_204() throws Exception {
		String active = email();
		String inactive = email();
		String none = email();
		f.user(active);
		UUID off = f.user(inactive);
		f.sql("UPDATE users SET is_active = false WHERE id = ?", off);

		same204(List.of(forgot(active), forgot(none), forgot(inactive)));
		f.drainMail();
		assertThat(smtp.await(active, WAIT).rcpts()).containsExactly(active);
		assertThat(rcpt(smtp, none)).isFalse();
		assertThat(rcpt(smtp, inactive)).isFalse();
		assertThat(tokens(off)).isZero();
	}

	@Test
	void 재설정_메일은_text_plain_한_파트_첫_주소가_토큰_링크이고_그_줄_전체가_링크() throws Exception {
		String to = email();
		UUID id = f.user(to);
		assertThat(forgot(to).statusCode()).isEqualTo(204);
		f.drainMail();
		FakeSmtp.Received got = smtp.await(to, WAIT);
		assertThat(got.message().getContentType().toLowerCase(Locale.ROOT)).startsWith("text/plain; charset=utf-8");
		assertThat(got.message().getContent()).isNotInstanceOf(Multipart.class);
		assertThat(got.message().getSubject()).isEqualTo("[재설정 사이트] 비밀번호 재설정");
		String link = got.firstLink();
		assertThat(link).matches(LINK);
		assertThat(got.text().lines().filter(l -> l.contains("password/new")).toList()).containsExactly(link);
		assertThat(f.ctx.getBean(PasswordReset.class).check(link.substring(link.indexOf('#') + 1))).contains(id);
	}

	@Test
	void Host_와_X_Forwarded_를_바꿔도_링크는_site_url_로_시작한다() throws Exception {
		String to = email();
		f.user(to);
		HttpResponse<String> r = f.http().post(PATH, body(to), Map.of("Host", "evil.test", "X-Forwarded-Host",
				"evil.test", "X-Forwarded-Proto", "http", "Origin", "https://evil.test"));
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(204);
		f.drainMail();
		String link = smtp.await(to, WAIT).firstLink();
		assertThat(link).startsWith("http://site.ondolith.test/").doesNotContain("evil");
	}

	@Test
	void 요청_스레드는_계정을_보지_않는다() throws Exception {
		String a = email();
		String b = email();
		String none = email();
		f.user(a);
		UUID bid = f.user(b);
		try (FakeSmtp held = FakeSmtp.start(new FakeSmtp.Script().holdGreeting())) {
			try {
				f.mail(held.port());
				assertThat(forgot(a).statusCode()).isEqualTo(204);
				// A 의 조회·발급이 끝나고 발송 스레드가 인사에서 멈췄다 — 그 뒤의 셈은 요청 스레드 몫만이다
				awaitConnections(held, 1);
				long q0 = lookups();
				same204(List.of(forgot(b), forgot(none)));
				assertThat(lookups()).isEqualTo(q0);
				assertThat(tokens(bid)).isZero();

				held.release();
				held.await(a, WAIT);
				held.await(b, WAIT);
				f.drainMail();
				// 패턴이 맞는 질의를 센다는 증거: 발송 스레드가 B·없는 주소를 찾았다
				assertThat(lookups()).isEqualTo(q0 + 2);
				assertThat(tokens(bid)).isEqualTo(1);
			}
			finally {
				held.release();
				f.mail(smtp.port());
			}
		}
	}

	@Test
	void 대소문자와_앞뒤_공백이_섞인_주소도_그_계정에_간다() throws Exception {
		f.user("reset-case@ondolith.test");
		assertThat(f.http().post(PATH, body("  Reset-Case@Ondolith.test ")).statusCode()).isEqualTo(204);
		f.drainMail();
		assertThat(smtp.await("reset-case@ondolith.test", WAIT).rcpts()).containsExactly("reset-case@ondolith.test");
	}

	@Test
	void 메일_설정이_없으면_409_이고_토큰도_일감도_없다() throws Exception {
		String active = email();
		String none = email();
		UUID id = f.user(active);
		try {
			f.sql("DELETE FROM settings WHERE key LIKE 'mail.%'");
			HttpResponse<String> one = forgot(active);
			HttpResponse<String> two = forgot(none);
			for (HttpResponse<String> r : List.of(one, two)) {
				assertThat(r.statusCode()).isEqualTo(409);
				assertThat(JSON.readTree(r.body()).get("detail").asString()).isEqualTo(NO_MAIL);
			}
			assertThat(one.body()).isEqualTo(two.body());
			assertThat(tokens(id)).isZero();
		}
		finally {
			f.mail(smtp.port());
		}
		f.drainMail();
		assertThat(rcpt(smtp, active)).isFalse();
		assertThat(rcpt(smtp, none)).isFalse();
		assertThat(tokens(id)).isZero();
	}

	@Test
	void P104_와_관리자_생성의_이메일에_CR_LF_탭이_있으면_422_이고_일감이_없다() throws Exception {
		String admin = email();
		f.user(admin, "admin");
		TestHttp http = f.loginAs(admin);
		long users = one("SELECT count(*) FROM users");
		int commands = smtp.commands().size();
		for (String bad : List.of("a\r\nb@ondolith.test", "a\tb@ondolith.test",
				"a@ondolith.test\r\nBcc: someone@example.test")) {
			HttpResponse<String> r = f.http().post(PATH, body(bad));
			assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(422);
			assertThat(JSON.readTree(r.body()).at("/errors/email").isString()).isTrue();

			HttpResponse<String> c = http.post("/api/admin/users",
					JSON.writeValueAsString(Map.of("email", bad, "display_name", "이름", "password", "create-pass-5e1f-not-real")));
			assertThat(c.statusCode()).as("%s", c.body()).isEqualTo(422);
			assertThat(JSON.readTree(c.body()).at("/errors/email").isString()).isTrue();
		}
		f.drainMail();
		assertThat(smtp.commands()).hasSize(commands);
		assertThat(one("SELECT count(*) FROM users")).isEqualTo(users);
	}

	@Test
	void P104_를_되풀이해도_작업_로그_행이_늘지_않는다() throws Exception {
		// 앞 시험의 일감이 남긴 행이 기준값 뒤에 끼지 않게 먼저 비운다
		f.drainMail();
		long before = one("SELECT count(*) FROM operation_logs");
		String active = email();
		f.user(active);
		String none = email();
		for (int i = 0; i < 5; i++) {
			assertThat(forgot(active).statusCode()).isEqualTo(204);
			assertThat(forgot(none).statusCode()).isEqualTo(204);
		}
		f.drainMail();
		assertThat(one("SELECT count(*) FROM operation_logs")).isEqualTo(before);
	}

	@Test
	void 흐름_뒤_앱_로그에_토큰과_받는_주소가_없다(CapturedOutput out) throws Exception {
		String to = email();
		f.user(to);
		String none = email();
		assertThat(forgot(to).statusCode()).isEqualTo(204);
		assertThat(forgot(none).statusCode()).isEqualTo(204);
		f.drainMail();
		String link = smtp.await(to, WAIT).firstLink();
		String token = link.substring(link.indexOf('#') + 1);
		assertThat(out.getAll()).doesNotContain(token).doesNotContain(to).doesNotContain(none).contains("재설정 요청");
	}
}
