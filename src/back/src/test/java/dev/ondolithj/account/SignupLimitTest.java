package dev.ondolithj.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.auth.CountingEncoder;
import dev.ondolithj.mail.FakeSmtp;
import dev.ondolithj.shared.Refused;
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

	static String email() {
		return "signuplimit" + SEQ.incrementAndGet() + "@ondolith.test";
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
}
