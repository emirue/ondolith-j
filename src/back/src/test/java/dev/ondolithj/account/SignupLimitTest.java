package dev.ondolithj.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.auth.CountingEncoder;
import dev.ondolithj.mail.FakeSmtp;
import dev.ondolithj.shared.Refused;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * P-103 의 {@code signup-ip} 기본 한도(시간당 5, 1-E 스펙 3.5). 기본 한도 고정물이다(1-E3 계획 해석 5) — 시험 요청은 모두
 * 127.0.0.1 이라 같은 키를 쓴다. 처리기를 직접 만들어 세는 인코더로 BCrypt 수를 본다.
 */
class SignupLimitTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static AuthFixture f;

	static FakeSmtp smtp;

	interface Scenario {

		void run() throws Exception;
	}

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().startWith(false, "--ondolithj.mail.retry-delays=50ms,50ms");
		smtp = FakeSmtp.start(new FakeSmtp.Script());
		f.mail(smtp.port());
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

	/** 시간 창(한 시간)이 바뀐 실패만 한 번 다시 돈다(MailApiTest.withinOneHour 꼴). 시나리오가 주소를 스스로 새로 만든다. */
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

	/** 분 창이 바뀐 실패만 한 번 다시 돈다(RateLimitTest.withinOneWindow 꼴 — 그 도우미는 auth 패키지 전용이다). */
	static void withinOneWindow(Scenario s) throws Exception {
		long window = System.currentTimeMillis() / 60_000;
		try {
			s.run();
		}
		catch (AssertionError | Exception e) {
			if (System.currentTimeMillis() / 60_000 == window) {
				throw e;
			}
			s.run();
		}
	}

	static String email() {
		return "signuplimit" + SEQ.incrementAndGet() + "@ondolith.test";
	}

	static HttpResponse<String> login(String email, String password) throws Exception {
		return f.http().post("/api/auth/login", AuthFixture.loginBody(email, password));
	}

	/** 인증 시각이 NULL 인 계정을 만들고 맞는 비밀번호로 로그인해(403) 재발송 메일의 확인 토큰을 받는다. */
	static String unverifiedToken(String email) throws Exception {
		UUID id = f.user(email);
		f.sql("UPDATE users SET email_verified_at = NULL WHERE id = ?", id);
		assertThat(login(email, AuthFixture.PASSWORD).statusCode()).isEqualTo(403);
		f.drainMail();
		return VerifyApiTest.token(smtp.await(email, Duration.ofSeconds(10)).firstLink());
	}

	static void tooMany(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(429);
		assertThat(r.headers().firstValue("Retry-After")).isPresent();
	}

	static long unusedTokens(String email) throws Exception {
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT count(*) FROM email_verification_tokens t "
						+ "JOIN users u ON u.id = t.user_id WHERE u.email = ? AND t.used_at IS NULL AND u.email_verified_at IS NULL")) {
			s.setString(1, email);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getLong(1);
			}
		}
	}

	/** E3-3·E3-12: 여섯째는 BCrypt 앞에서 429. 닫힘은 버킷보다 앞이라 닫힌 요청은 버킷을 태우지 않는다(13.2). */
	@Test
	void 여섯째는_429_이고_인코더를_부르지_않으며_닫힘은_버킷보다_먼저() throws Exception {
		withinOneHour(() -> {
			try {
				f.sql("DELETE FROM settings WHERE key LIKE 'auth.%'");
				f.sql("INSERT INTO settings (key, value) VALUES ('auth.signup_method', 'password')");
				CountingEncoder encoder = new CountingEncoder();
				SignupController c = SignupApiTest.handler(f, encoder);
				for (int i = 0; i < 5; i++) {
					assertThat(SignupApiTest.direct(c, email()).getStatusCode().value()).isEqualTo(204);
				}
				assertThat(encoder.encodes()).isEqualTo(5);

				f.sql("INSERT INTO settings (key, value) VALUES ('auth.signup_closed', 'true')");
				assertThatThrownBy(() -> SignupApiTest.direct(c, email())).isInstanceOfSatisfying(Refused.class, e -> {
					assertThat(e.status()).isEqualTo(HttpStatus.FORBIDDEN);
					assertThat(e.getMessage()).isEqualTo(SignupApiTest.CLOSED);
				});
				assertThat(encoder.encodes()).isEqualTo(5);

				f.sql("DELETE FROM settings WHERE key = 'auth.signup_closed'");
				ResponseEntity<?> r = SignupApiTest.direct(c, email());
				assertThat(r.getStatusCode().value()).isEqualTo(429);
				assertThat(r.getHeaders().getFirst("Retry-After")).isNotBlank();
				assertThat(encoder.encodes()).isEqualTo(5);
			}
			finally {
				f.sql("DELETE FROM settings WHERE key LIKE 'auth.%'");
			}
		});
	}

	/**
	 * E3-7·T33(1-E 스펙 7.5·3.5): 확인 API 는 로그인과 같은 키(login-account·login-ip, 분 창, 기본 5·10)를 쓴다. 한 분 안에서
	 * 계정 키(a)와 IP 키(b) 차례로 막힌다. 막힌 확인은 토큰을 소모하지 않는다.
	 */
	@Test
	void 확인_API_는_로그인_버킷을_공유한다_로그인을_틀린_비밀번호로_보낸_같은_분_안에서_맞는_확인은_429() throws Exception {
		withinOneWindow(() -> {
			String a = email();
			String b = email();
			String ta = unverifiedToken(a); // IP 1, a 1
			String tb = unverifiedToken(b); // IP 2, b 1
			for (int i = 0; i < 4; i++) {
				assertThat(login(a, "wrong-pass-0000").statusCode()).isEqualTo(401); // IP 6, a 5
			}
			tooMany(f.http().post("/api/account/verify", VerifyApiTest.body(ta, AuthFixture.PASSWORD))); // IP 7, a 6
			for (int i = 0; i < 3; i++) {
				assertThat(login(email(), "wrong-pass-0000").statusCode()).isEqualTo(401); // IP 10
			}
			tooMany(f.http().post("/api/account/verify", VerifyApiTest.body(tb, AuthFixture.PASSWORD))); // IP 11
			assertThat(unusedTokens(a)).isEqualTo(1);
			assertThat(unusedTokens(b)).isEqualTo(1);
		});
	}
}
