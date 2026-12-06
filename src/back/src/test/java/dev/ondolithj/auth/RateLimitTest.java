package dev.ondolithj.auth;

import static dev.ondolithj.auth.AuthFixture.PASSWORD;
import static dev.ondolithj.auth.AuthFixture.loginBody;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;

/** 로그인·관리자 경로 횟수 제한(1-A 스펙 4절). 시험마다 새 컨텍스트라 셈이 섞이지 않는다. */
class RateLimitTest {

	interface Scenario {
		void run() throws Exception;
	}

	/**
	 * 운영 RateLimiter 는 실제 시계의 1분 고정 창을 쓴다. 시나리오 도중 분이 바뀌면 셈이 0 이 되어 429 대신 401 이 나온다 —
	 * 창이 바뀐 실패만 새 컨텍스트로 한 번 다시 돌린다(고정 대기 없이).
	 */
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

	static void problem429(HttpResponse<String> r) {
		assertThat(r.statusCode()).isEqualTo(429);
		assertThat(r.headers().firstValue("Retry-After")).hasValueSatisfying(v -> assertThat(Integer.parseInt(v)).isBetween(1, 60));
		assertThat(r.headers().firstValue("Content-Type")).hasValueSatisfying(v -> assertThat(v).contains("problem+json"));
	}

	@Test
	void 같은_IP_의_로그인은_10번까지이고_11번째는_429() throws Exception {
		withinOneWindow(() -> {
			try (AuthFixture f = new AuthFixture().startWith(false, "--ondolithj.rate-limit.login-account=100000")) {
				TestHttp http = f.http();
				for (int i = 0; i < 10; i++) {
					assertThat(http.post("/api/auth/login", loginBody("n" + i + "@ondolith.test", PASSWORD)).statusCode())
						.as("시도 %d", i + 1).isEqualTo(401);
				}
				problem429(http.post("/api/auth/login", loginBody("n10@ondolith.test", PASSWORD)));
			}
		});
	}

	@Test
	void 같은_계정의_로그인은_5번까지이고_없는_계정도_똑같이_센다() throws Exception {
		withinOneWindow(() -> {
			try (AuthFixture f = new AuthFixture().startWith(false, "--ondolithj.rate-limit.login-ip=100000")) {
				f.user("real@ondolith.test", "admin");
				for (String email : new String[] { "real@ondolith.test", "ghost@ondolith.test" }) {
					for (int i = 0; i < 5; i++) {
						assertThat(f.http().post("/api/auth/login", loginBody(email, "wrong-pass-0000")).statusCode())
							.as("%s 시도 %d", email, i + 1).isEqualTo(401);
					}
					problem429(f.http().post("/api/auth/login", loginBody(email, PASSWORD)));
				}
				// 다른 계정은 영향이 없다
				assertThat(f.http().post("/api/auth/login", loginBody("other@ondolith.test", PASSWORD)).statusCode()).isEqualTo(401);
			}
		});
	}

	@Test
	void 퍼센트_인코딩한_관리자_경로도_센다() throws Exception {
		withinOneWindow(() -> {
			try (AuthFixture f = new AuthFixture().startWith(false)) {
				TestHttp http = f.http();
				for (int i = 0; i < 60; i++) {
					assertThat(http.get("/api/%61dmin").statusCode()).as("요청 %d", i + 1).isEqualTo(401);
				}
				problem429(http.get("/api/%61dmin"));
			}
		});
	}

	@Test
	void 관리자_경로는_IP_당_60번까지이고_한_번만_센다() throws Exception {
		withinOneWindow(() -> {
			try (AuthFixture f = new AuthFixture().startWith(false)) {
				TestHttp http = f.http();
				for (int i = 0; i < 60; i++) {
					// 두 번 세면 31번째에 막힌다
					assertThat(http.get("/api/admin").statusCode()).as("요청 %d", i + 1).isEqualTo(401);
				}
				problem429(http.get("/api/admin"));
				// 관리자 경로 밖은 영향이 없다
				assertThat(http.get("/api/health").statusCode()).isEqualTo(200);
			}
		});
	}

	@Test
	void 시간_창_빈은_분_창_빈과_다른_인스턴스이고_창이_한_시간() throws Exception {
		long hour = 3_600_000;
		try (AuthFixture f = new AuthFixture().start(false)) {
			RateLimiter minute = (RateLimiter) f.ctx.getBean("rateLimiter");
			RateLimiter hourly = (RateLimiter) f.ctx.getBean("hourlyLimiter");
			assertThat(hourly).isNotSameAs(minute);
			assertThat(f.ctx.getBean(RateLimitProperties.class).mailTestPerHour()).isEqualTo(5);
			for (int attempt = 0; attempt < 2; attempt++) {
				long window = System.currentTimeMillis() / hour;
				String key = "hourly-test-" + attempt;
				assertThat(hourly.hit(key, 1).allowed()).isTrue();
				RateLimiter.Decision d = hourly.hit(key, 1);
				long now = System.currentTimeMillis();
				if (now / hour != window) {
					continue; // 시 경계를 걸쳤다 — 새 키로 한 번 다시
				}
				long expected = (window + 1) * hour / 1000 - now / 1000;
				assertThat(d.allowed()).isFalse();
				assertThat(d.retryAfterSeconds()).isBetween(expected - 2, expected + 2);
				return;
			}
			throw new AssertionError("시 경계를 두 번 걸쳤다");
		}
	}
}
