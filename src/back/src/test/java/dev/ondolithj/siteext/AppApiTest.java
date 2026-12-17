package dev.ondolithj.siteext;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * 앱 API 문(사이트 확장 스펙 3.1·3.2, FR-728). 예제 사이트 컨텍스트 하나를 AppApiSettingsTest 와 함께 쓴다 — 시험마다 켜기·키·IP 를 스스로 정한다.
 * IP 는 원본 확인 값과 X-Forwarded-For 로 바꾼다(시험마다 다른 IP — 분당 상한이 시험끼리 섞이지 않게).
 */
@ExtendWith(OutputCaptureExtension.class)
class AppApiTest {

	static AuthFixture f;

	@BeforeAll
	static void up() throws Exception {
		f = SiteFixture.app();
	}

	static Map<String, String> from(String ip) {
		return Map.of("X-Origin-Verify", SiteFixture.ORIGIN_SECRET, "X-Forwarded-For", ip);
	}

	static Map<String, String> from(String ip, String key) {
		Map<String, String> h = new HashMap<>(from(ip));
		h.put("X-Ondolith-App-Key", key);
		return h;
	}

	static String[] lines(Map<String, String> headers) {
		return headers.entrySet().stream().map(e -> e.getKey() + ": " + e.getValue()).toArray(String[]::new);
	}

	static void enabled(boolean on) throws Exception {
		f.sql("DELETE FROM settings WHERE key = 'api.enabled'");
		if (on) {
			f.sql("INSERT INTO settings (key, value) VALUES ('api.enabled', 'true')");
		}
	}

	static AppKeys.IssuedAppKey issue(String name) {
		return f.ctx.getBean(AppKeys.class).issue(name, null);
	}

	static HttpResponse<String> notes(String ip, String key) throws Exception {
		return f.http().get("/api/app/v1/notes", key == null ? from(ip) : from(ip, key));
	}

	static void problem(HttpResponse<String> r, int status) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
		assertThat(r.headers().firstValue("Content-Type")).hasValueSatisfying(v -> assertThat(v).contains("problem+json"));
	}

	@Test
	void 끄면_키가_있어도_없어도_404() throws Exception {
		AppKeys.IssuedAppKey k = issue("off-app");
		enabled(false);
		problem(notes("203.0.113.1", k.key()), 404);
		problem(notes("203.0.113.1", null), 404);
		enabled(true);
		assertThat(notes("203.0.113.1", k.key()).statusCode()).isEqualTo(200);
	}

	@Test
	void 키_없음_틀림_폐기는_401() throws Exception {
		enabled(true);
		AppKeys.IssuedAppKey k = issue("revoke-app");
		problem(notes("203.0.113.2", null), 401);
		problem(notes("203.0.113.2", "not-a-real-key-" + "x".repeat(28)), 401);
		assertThat(notes("203.0.113.2", k.key()).statusCode()).isEqualTo(200);
		f.sql("UPDATE api_keys SET revoked_at = now() WHERE id = ?", k.id());
		problem(notes("203.0.113.2", k.key()), 401);
	}

	@Test
	void 발급한_키로_200_이고_처리기는_키_이름을_안다() throws Exception {
		enabled(true);
		AppKeys.IssuedAppKey k = issue("flutter-android");
		HttpResponse<String> r = notes("203.0.113.3", k.key());
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		assertThat(r.body()).contains("\"app\":\"flutter-android\"").contains("첫 메모");
		// 표에는 SHA-256 해시만 있고 원문은 없다. 마지막 사용은 1분에 한 번만 고친다
		try (var c = f.db(); var s = c.prepareStatement("SELECT key_hash, last_used_at FROM api_keys WHERE id = ?")) {
			s.setObject(1, k.id());
			try (var rs = s.executeQuery()) {
				rs.next();
				assertThat(rs.getBytes(1)).isEqualTo(AppKeys.hash(k.key())).hasSize(32);
				assertThat(rs.getObject(2)).isNotNull();
			}
		}
		f.sql("UPDATE api_keys SET last_used_at = now() - interval '30 seconds' WHERE id = ?", k.id());
		String before = lastUsed(k);
		assertThat(notes("203.0.113.3", k.key()).statusCode()).isEqualTo(200);
		assertThat(lastUsed(k)).isEqualTo(before);
		f.sql("UPDATE api_keys SET last_used_at = now() - interval '2 minutes' WHERE id = ?", k.id());
		before = lastUsed(k);
		assertThat(notes("203.0.113.3", k.key()).statusCode()).isEqualTo(200);
		assertThat(lastUsed(k)).isNotEqualTo(before);
	}

	static String lastUsed(AppKeys.IssuedAppKey k) throws Exception {
		try (var c = f.db(); var s = c.prepareStatement("SELECT last_used_at::text FROM api_keys WHERE id = ?")) {
			s.setObject(1, k.id());
			try (var rs = s.executeQuery()) {
				rs.next();
				return rs.getString(1);
			}
		}
	}

	/** 0단계는 DB(켜짐 확인)보다 앞이다 — 601번째는 꺼진 뒤에도 404 가 아니라 429 다. */
	@Test
	void IP_601번째는_DB_를_읽기_전에_429() throws Exception {
		IpLimit.withinOneWindow(ip -> {
			enabled(true);
			AppKeys.IssuedAppKey k = issue("ip-app");
			TestHttp http = f.http();
			for (int i = 0; i < 600; i++) {
				// 키 없는 요청도 센다(틀린 키로 두드리는 경우)
				assertThat(http.get("/api/app/v1/notes", from(ip)).statusCode()).as("%d", i).isEqualTo(401);
			}
			enabled(false);
			HttpResponse<String> r = http.get("/api/app/v1/notes", from(ip, k.key()));
			problem(r, 429);
			assertThat(r.headers().firstValue("Retry-After")).isPresent();
			enabled(true);
		});
	}

	/** (키, IP) 묶음 분당 120. 키 하나에 걸지 않는다 — 다른 IP 는 같은 키로 통과한다. */
	@Test
	void 키_IP_121번째는_429_이고_다른_IP_는_통과() throws Exception {
		IpLimit.withinOneWindow(ip -> {
			enabled(true);
			AppKeys.IssuedAppKey k = issue("key-ip-app");
			TestHttp http = f.http();
			for (int i = 0; i < 120; i++) {
				assertThat(http.get("/api/app/v1/notes", from(ip, k.key())).statusCode()).as("%d", i).isEqualTo(200);
			}
			problem(http.get("/api/app/v1/notes", from(ip, k.key())), 429);
			assertThat(http.get("/api/app/v1/notes", from(IpLimit.next(), k.key())).statusCode()).isEqualTo(200);
		});
	}

	/**
	 * 비동기 처리기는 ASYNC 디스패치로 체인을 한 번 더 지난다 — 두 상한 모두 요청 하나를 한 번만 센다. 같은 IP 에서 키 셋으로 301번: 첫 키가 키·IP
	 * 상한(120)을 채우고 IP 상한(600)의 절반을 넘긴다. 두 번 세면 61번째나 301번째가 429 다.
	 */
	@Test
	void 비동기_처리기도_상한을_한_번만_센다() throws Exception {
		IpLimit.withinOneWindow(ip -> {
			enabled(true);
			List<AppKeys.IssuedAppKey> keys = List.of(issue("async-app"), issue("async-app-2"), issue("async-app-3"));
			TestHttp http = f.http();
			for (int i = 0; i < 301; i++) {
				HttpResponse<String> r = http.get("/api/app/v1/later", from(ip, keys.get(i / 120).key()));
				assertThat(r.statusCode()).as("%d", i).isEqualTo(200);
				assertThat(r.body()).contains("async-app");
			}
			problem(http.get("/api/app/v1/later", from(ip, keys.get(0).key())), 429);
			problem(http.get("/api/app/v1/later", from(IpLimit.next())), 401);
		});
	}

	@Test
	void 본문이_1_MiB_를_넘으면_413() throws Exception {
		enabled(true);
		AppKeys.IssuedAppKey k = issue("big-app");
		byte[] body = ("{\"body\":\"" + "가".repeat(400_000) + "\"}").getBytes(StandardCharsets.UTF_8);
		problem(f.http().send("POST", "/api/app/v1/notes", "application/json", body, false, false,
				lines(from("203.0.113.6", k.key()))), 413);
	}

	@Test
	void 처리기_예외는_500_Problem() throws Exception {
		enabled(true);
		AppKeys.IssuedAppKey k = issue("boom-app");
		HttpResponse<String> r = f.http().get("/api/app/v1/boom", from("203.0.113.7", k.key()));
		problem(r, 500);
		assertThat(r.body()).doesNotContain("사이트 처리기 예외");
	}

	/** 앱 체인은 세션을 읽지 않는다: 관리자 쿠키만으로는 401 이고, 앱 키와 함께 와도 관리자 세션은 건드리지 않는다. */
	@Test
	void 관리자_세션_쿠키만으로는_401_이고_관리자_세션을_건드리지_않는다() throws Exception {
		enabled(true);
		f.user("app-admin@ondolith.test", "admin");
		TestHttp admin = f.http();
		assertThat(admin.post("/api/auth/login", AuthFixture.loginBody("app-admin@ondolith.test", AuthFixture.PASSWORD),
				from("203.0.113.8")).statusCode()).isEqualTo(204);
		String session = admin.cookie("SESSION");
		AppKeys.IssuedAppKey k = issue("admin-cookie-app");
		long[] before = sessionTable();
		Thread.sleep(10); // last_access_time 은 밀리초다 — 읽으면 값이 바뀌게 시각을 띄운다
		problem(admin.get("/api/app/v1/notes", from("203.0.113.8")), 401);
		assertThat(admin.get("/api/app/v1/notes", from("203.0.113.8", k.key())).statusCode()).isEqualTo(200);
		assertThat(sessionTable()).as("세션 표(행 수·last_access_time·expiry_time)").containsExactly(before);
		assertThat(admin.cookie("SESSION")).isEqualTo(session);
		assertThat(admin.get("/api/admin", from("203.0.113.8")).statusCode()).isEqualTo(200);
	}

	static long[] sessionTable() throws Exception {
		try (var c = f.db(); var r = c.createStatement()
			.executeQuery("SELECT count(*), coalesce(sum(last_access_time), 0), coalesce(sum(expiry_time), 0) FROM spring_session")) {
			r.next();
			return new long[] { r.getLong(1), r.getLong(2), r.getLong(3) };
		}
	}

	/** CSRF 예외는 앱 체인 하나다(3.2): Origin·XSRF 없는 POST 가 지나고, 세션 행을 만들지 않는다(1-A 스펙 3.3). */
	@Test
	void Origin_없는_POST_가_XSRF_없이_지나고_세션을_만들지_않는다() throws Exception {
		enabled(true);
		AppKeys.IssuedAppKey k = issue("post-app");
		long rows = f.sessions();
		TestHttp http = f.http();
		HttpResponse<String> r = http.send("POST", "/api/app/v1/notes", "application/json",
				"{\"body\":\"앱이 쓴 메모\"}".getBytes(StandardCharsets.UTF_8), false, false, lines(from("203.0.113.9", k.key())));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		problem(http.send("POST", "/api/app/v1/notes", "application/json", "{}".getBytes(StandardCharsets.UTF_8), false, false,
				lines(from("203.0.113.9"))), 401);
		assertThat(http.cookie("SESSION")).isNull();
		assertThat(f.sessions()).isEqualTo(rows);
		// 기본 체인의 CSRF 는 그대로다
		assertThat(http.send("POST", "/api/auth/logout", "application/json", new byte[0], false, false,
				lines(from("203.0.113.9"))).statusCode()).isEqualTo(403);
	}

	@Test
	void 출력에_키_원문이_없다(CapturedOutput output) throws Exception {
		enabled(true);
		AppKeys.IssuedAppKey k = issue("log-app");
		notes("203.0.113.10", k.key());
		notes("203.0.113.10", k.key() + "x");
		f.http().get("/api/app/v1/boom", from("203.0.113.10", k.key()));
		assertThat(output.getAll()).doesNotContain(k.key());
	}

	/** 분당 창이 바뀌면 셈이 비어 실패할 수 있다 — 새 IP 로 한 번 다시 돈다(IpLimitTest.withinOneWindow 와 같은 까닭). */
	static final class IpLimit {

		private static int seq = 100;

		interface Scenario {
			void run(String ip) throws Exception;
		}

		static synchronized String next() {
			return "198.51.100." + (++seq);
		}

		static void withinOneWindow(Scenario s) throws Exception {
			long window = System.currentTimeMillis() / 60_000;
			try {
				s.run(next());
			}
			catch (AssertionError | Exception e) {
				if (System.currentTimeMillis() / 60_000 == window) {
					throw e;
				}
				s.run(next());
			}
		}
	}
}
