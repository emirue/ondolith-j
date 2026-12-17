package dev.ondolithj.admin;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A-206 소셜 로그인 설정(소셜 로그인 스펙). 저장은 재인증 → 최고 관리자 → 칸 → 한 트랜잭션(설정과 작업 로그). 키는 누가 봐도 가짜다. */
class SocialSettingsApiTest {

	static final String REAUTH = "urn:ondolithj:problem:reauth-required";

	static final String SECRET = "fake-social-secret-77aa";

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper JSON = JsonMapper.builder().build();

	static AuthFixture f;

	record Who(UUID id, TestHttp http) {
	}

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().start(false);
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@AfterEach
	void clean() throws SQLException {
		f.sql("DELETE FROM settings WHERE key LIKE 'social.%'");
	}

	static Who as(String role) throws Exception {
		String email = "socialset" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = f.user(email, role);
		return new Who(id, f.loginAs(email));
	}

	static HttpResponse<String> save(TestHttp http, Object... kv) throws Exception {
		Map<String, Object> body = new HashMap<>();
		for (int i = 0; i < kv.length; i += 2) {
			body.put((String) kv[i], kv[i + 1]);
		}
		return http.post("/api/admin/social", JSON.writeValueAsString(body));
	}

	static JsonNode view(TestHttp http, String provider) throws Exception {
		HttpResponse<String> r = http.get("/api/admin/social");
		assertThat(r.statusCode()).isEqualTo(200);
		for (JsonNode p : JSON.readTree(r.body()).get("providers")) {
			if (p.get("provider").asString().equals(provider)) {
				return p;
			}
		}
		throw new AssertionError(provider);
	}

	static Map<String, String> stored() throws SQLException {
		Map<String, String> out = new HashMap<>();
		try (Connection c = f.db(); ResultSet r = c.createStatement().executeQuery("SELECT key, value FROM settings WHERE key LIKE 'social.%'")) {
			while (r.next()) {
				out.put(r.getString(1), r.getString(2));
			}
		}
		return out;
	}

	static List<String> logs(UUID actor) throws SQLException {
		List<String> out = new ArrayList<>();
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT action || ' ' || coalesce(summary, '') FROM operation_logs "
						+ "WHERE actor_user_id = ? AND action LIKE 'settings.%' ORDER BY created_at, id")) {
			s.setObject(1, actor);
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					out.add(r.getString(1));
				}
			}
		}
		return out;
	}

	@Test
	void 조회는_세_프로바이더와_표시_전용_콜백_주소이고_시크릿은_있음만_보인다() throws Exception {
		Who admin = as("admin");
		JsonNode body = JSON.readTree(admin.http().get("/api/admin/social").body());
		assertThat(body.get("can_manage").asBoolean()).isTrue();
		assertThat(body.get("providers")).hasSize(3);
		JsonNode google = view(admin.http(), "google");
		assertThat(google.get("callback_url").asString()).isEqualTo("http://site.ondolith.test/api/auth/social/google/callback");
		assertThat(google.get("client_id").asString()).isEmpty();
		assertThat(google.get("secret_set").asBoolean()).isFalse();
		assertThat(google.get("enabled").asBoolean()).isFalse();
		assertThat(save(admin.http(), "provider", "google", "client_id", "fake-client-1", "client_secret", SECRET, "enabled", true)
			.statusCode()).isEqualTo(204);
		HttpResponse<String> r = admin.http().get("/api/admin/social");
		assertThat(r.body()).doesNotContain(SECRET);
		google = view(admin.http(), "google");
		assertThat(google.get("client_id").asString()).isEqualTo("fake-client-1");
		assertThat(google.get("secret_set").asBoolean()).isTrue();
		assertThat(google.get("enabled").asBoolean()).isTrue();
		assertThat(JSON.readTree(f.http().get("/api/auth/social/providers").body()).get("providers").toString()).isEqualTo("[\"google\"]");
	}

	@Test
	void 저장은_봉인하고_작업_로그에는_키_이름만_남긴다() throws Exception {
		Who admin = as("admin");
		assertThat(save(admin.http(), "provider", "kakao", "client_id", "fake-client-2", "client_secret", SECRET, "enabled", true)
			.statusCode()).isEqualTo(204);
		Map<String, String> s = stored();
		assertThat(s.get("social.kakao.client_secret")).startsWith("v1:").doesNotContain(SECRET);
		assertThat(s).containsEntry("social.kakao.client_id", "fake-client-2").containsEntry("social.kakao.enabled", "true");
		assertThat(logs(admin.id())).containsExactly("settings.update social.kakao.client_id,social.kakao.client_secret,social.kakao.enabled");
		assertThat(logs(admin.id()).toString()).doesNotContain(SECRET).doesNotContain("fake-client-2");
	}

	@Test
	void 빈_시크릿은_그대로_두고_끄면_단추가_사라진다() throws Exception {
		Who admin = as("admin");
		save(admin.http(), "provider", "naver", "client_id", "fake-client-3", "client_secret", SECRET, "enabled", true);
		String sealed = stored().get("social.naver.client_secret");
		assertThat(save(admin.http(), "provider", "naver", "client_id", "fake-client-3", "client_secret", "", "enabled", false)
			.statusCode()).isEqualTo(204);
		assertThat(stored()).containsEntry("social.naver.client_secret", sealed).doesNotContainKey("social.naver.enabled");
		assertThat(JSON.readTree(f.http().get("/api/auth/social/providers").body()).get("providers")).isEmpty();
		assertThat(save(admin.http(), "provider", "naver", "client_id", "fake-client-3", "enabled", true).statusCode()).isEqualTo(204);
		assertThat(stored()).containsEntry("social.naver.client_secret", sealed);
	}

	@Test
	void 키_없이_켜면_422() throws Exception {
		Who admin = as("admin");
		HttpResponse<String> r = save(admin.http(), "provider", "google", "client_id", "fake-client-4", "enabled", true);
		assertThat(r.statusCode()).isEqualTo(422);
		assertThat(JSON.readTree(r.body()).at("/errors/client_secret").asString()).isEqualTo("키를 먼저 입력하세요");
		r = save(admin.http(), "provider", "google", "client_secret", SECRET, "enabled", true);
		assertThat(r.statusCode()).isEqualTo(422);
		assertThat(JSON.readTree(r.body()).at("/errors/client_id").asString()).isEqualTo("키를 먼저 입력하세요");
		assertThat(stored()).isEmpty();
	}

	@Test
	void 모르는_프로바이더와_꼴이_틀린_키는_422() throws Exception {
		Who admin = as("admin");
		HttpResponse<String> r = save(admin.http(), "provider", "github", "client_id", "x", "client_secret", "y", "enabled", false);
		assertThat(r.statusCode()).isEqualTo(422);
		assertThat(JSON.readTree(r.body()).at("/errors/provider").asString()).isEqualTo("지원하지 않는 프로바이더입니다");
		for (String bad : List.of("has space", "a".repeat(256), "줄\n바꿈")) {
			r = save(admin.http(), "provider", "google", "client_id", bad, "client_secret", bad, "enabled", false);
			assertThat(r.statusCode()).isEqualTo(422);
			assertThat(JSON.readTree(r.body()).at("/errors/client_id").isString()).isTrue();
			assertThat(JSON.readTree(r.body()).at("/errors/client_secret").isString()).isTrue();
		}
		assertThat(stored()).isEmpty();
	}

	@Test
	void 열_수_없는_저장된_시크릿으로는_켜지_않는다() throws Exception {
		Who admin = as("admin");
		f.sql("INSERT INTO settings (key, value) VALUES ('social.google.client_id', 'fake-client-5'), ('social.google.client_secret', 'v1:broken')");
		HttpResponse<String> r = save(admin.http(), "provider", "google", "client_id", "fake-client-5", "enabled", true);
		assertThat(r.statusCode()).isEqualTo(422);
		assertThat(JSON.readTree(r.body()).at("/errors/client_secret").asString()).isEqualTo("저장된 시크릿을 열 수 없습니다. 다시 입력하세요");
		assertThat(view(admin.http(), "google").get("secret_set").asBoolean()).isTrue();
	}

	@Test
	void 저장은_재인증과_최고_관리자가_필요하다() throws Exception {
		Who admin = as("admin");
		f.reauthAt(admin.http(), null);
		HttpResponse<String> r = save(admin.http(), "provider", "google", "client_id", "fake-client-6", "client_secret", SECRET, "enabled", true);
		assertThat(r.statusCode()).isEqualTo(403);
		assertThat(JSON.readTree(r.body()).get("type").asString()).isEqualTo(REAUTH);
		Who op = as("operator");
		assertThat(JSON.readTree(op.http().get("/api/admin/social").body()).get("can_manage").asBoolean()).isFalse();
		r = save(op.http(), "provider", "google", "client_id", "fake-client-6", "client_secret", SECRET, "enabled", true);
		assertThat(r.statusCode()).isEqualTo(403);
		assertThat(JSON.readTree(r.body()).get("detail").asString()).isEqualTo("저장은 「관리자」 역할만 할 수 있습니다.");
		assertThat(logs(op.id())).containsExactly("settings.denied settings.update superuser_only");
		Who editor = as("editor");
		assertThat(editor.http().get("/api/admin/social").statusCode()).isEqualTo(403);
		assertThat(stored()).isEmpty();
	}
}
