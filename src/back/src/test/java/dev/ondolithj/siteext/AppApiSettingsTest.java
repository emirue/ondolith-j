package dev.ondolithj.siteext;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.net.http.HttpResponse;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;

/**
 * A-213 커스텀 API(원문 19-screen-io A-213, 사이트 확장 스펙 4절 PR1). 보기는 settings.update, 바꾸기는 최고 관리자, 발급·폐기는 재확인.
 * AppApiTest 와 같은 예제 사이트 컨텍스트를 쓴다. 관리자 요청에도 원본 확인 값과 시험마다 다른 IP 를 붙인다.
 */
class AppApiSettingsTest {

	static final String SUPERUSER_ONLY = "커스텀 API 는 최고 관리자만 바꿀 수 있습니다";

	static AuthFixture f;

	@BeforeAll
	static void up() throws Exception {
		f = SiteFixture.app();
	}

	record Who(UUID id, TestHttp http, Map<String, String> headers) {

		HttpResponse<String> get(String path) throws Exception {
			return http.get(path, headers);
		}

		HttpResponse<String> post(String path, String json) throws Exception {
			return http.post(path, json, headers);
		}
	}

	static Who as(String email, String role, String ip) throws Exception {
		UUID id = f.user(email, role);
		Map<String, String> h = Map.of("X-Origin-Verify", SiteFixture.ORIGIN_SECRET, "X-Forwarded-For", ip);
		TestHttp http = f.http();
		assertThat(http.post("/api/auth/login", AuthFixture.loginBody(email, AuthFixture.PASSWORD), h).statusCode()).isEqualTo(204);
		return new Who(id, http, h);
	}

	static List<List<String>> rows(String sql, Object... params) throws Exception {
		try (var c = f.db(); var s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			List<List<String>> out = new ArrayList<>();
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					List<String> row = new ArrayList<>();
					for (int i = 1; i <= r.getMetaData().getColumnCount(); i++) {
						row.add(r.getString(i));
					}
					out.add(row);
				}
			}
			return out;
		}
	}

	static List<List<String>> logs(UUID actor) throws Exception {
		return rows("SELECT action, target_type, coalesce(target_id, ''), summary FROM operation_logs "
				+ "WHERE actor_user_id = ? AND action LIKE 'api.%' ORDER BY created_at, id", actor);
	}

	/** 사이트 API 목록은 /api/app/ 아래에서 코어 몫(auth)을 뺀다. 코어만 있는 실행 파일이면 빈 목록이다(화면이 「없습니다」를 그린다). */
	@Test
	void 사이트_API_목록은_api_app_아래_auth_밖이다() {
		java.util.function.Function<String, RequestMappingInfo> get = p -> RequestMappingInfo.paths(p).methods(RequestMethod.GET).build();
		Map<RequestMappingInfo, HandlerMethod> m = new java.util.LinkedHashMap<>();
		for (String p : List.of("/api/app/v1/b", "/api/app/auth/code", "/api/app/auth", "/api/admin/app-api", "/api/apps", "/api/app/v1/a")) {
			m.put(get.apply(p), null);
		}
		m.put(RequestMappingInfo.paths("/api/app/v2/any").build(), null);
		assertThat(AppApiController.routes(m)).containsExactly(new AppApiController.AppRoute("GET", "/api/app/v1/a"),
				new AppApiController.AppRoute("GET", "/api/app/v1/b"), new AppApiController.AppRoute("*", "/api/app/v2/any"));
		Map<RequestMappingInfo, HandlerMethod> core = new java.util.LinkedHashMap<>();
		core.put(get.apply("/api/admin"), null);
		core.put(get.apply("/api/app/auth/verify"), null);
		assertThat(AppApiController.routes(core)).isEmpty();
	}

	@Test
	void 보기는_켜짐_사이트_API_목록_키_목록이고_키_원문은_없다() throws Exception {
		Who admin = as("a213-view@ondolith.test", "admin", "203.0.113.21");
		AppKeys.IssuedAppKey k = f.ctx.getBean(AppKeys.class).issue("view-app", null);
		HttpResponse<String> r = admin.get("/api/admin/app-api");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		assertThat(r.body()).contains("\"method\":\"GET\",\"path\":\"/api/app/v1/notes\"")
			.contains("\"method\":\"POST\",\"path\":\"/api/app/v1/notes\"")
			.contains("\"name\":\"view-app\"")
			.contains("\"can_manage\":true")
			.contains("\"enabled\":")
			.doesNotContain(k.key())
			.doesNotContain("key_hash");
		assertThat(as("a213-editor@ondolith.test", "editor", "203.0.113.22").get("/api/admin/app-api").statusCode()).isEqualTo(403);
	}

	@Test
	void 최고_관리자가_아니면_바꾸지_못하고_로그도_없다() throws Exception {
		Who op = as("a213-op@ondolith.test", "operator", "203.0.113.23");
		AppKeys.IssuedAppKey k = f.ctx.getBean(AppKeys.class).issue("op-app", null);
		HttpResponse<String> view = op.get("/api/admin/app-api");
		assertThat(view.statusCode()).isEqualTo(200);
		assertThat(view.body()).contains("\"can_manage\":false");
		for (HttpResponse<String> r : List.of(op.post("/api/admin/app-api", "{\"enabled\":true}"),
				op.post("/api/admin/app-api/keys", "{\"name\":\"op-new\"}"),
				op.post("/api/admin/app-api/keys/" + k.id() + "/revoke", "{}"))) {
			assertThat(r.statusCode()).as(r.body()).isEqualTo(403);
			assertThat(r.body()).contains(SUPERUSER_ONLY);
		}
		assertThat(rows("SELECT name FROM api_keys WHERE name = 'op-new' OR (id = ? AND revoked_at IS NOT NULL)", k.id())).isEmpty();
		assertThat(logs(op.id())).isEmpty();
	}

	@Test
	void 켜기_끄기는_재확인을_묻지_않고_로그를_남긴다() throws Exception {
		Who admin = as("a213-toggle@ondolith.test", "admin", "203.0.113.24");
		f.reauthAt(admin.http(), null);
		assertThat(admin.post("/api/admin/app-api", "{\"enabled\":true}").statusCode()).isEqualTo(204);
		assertThat(rows("SELECT value FROM settings WHERE key = 'api.enabled'")).containsExactly(List.of("true"));
		assertThat(admin.post("/api/admin/app-api", "{\"enabled\":false}").statusCode()).isEqualTo(204);
		assertThat(rows("SELECT value FROM settings WHERE key = 'api.enabled'")).containsExactly(List.of("false"));
		assertThat(logs(admin.id())).containsExactly(List.of("api.toggle", "settings", "api.enabled", "켜짐"),
				List.of("api.toggle", "settings", "api.enabled", "꺼짐"));
		// enabled 가 없으면 끄기로 읽지 않는다
		for (String bad : List.of("{}", "{\"enabled\":null}")) {
			HttpResponse<String> r = admin.post("/api/admin/app-api", bad);
			assertThat(r.statusCode()).as(bad).isEqualTo(422);
			assertThat(r.body()).contains("\"enabled\"");
		}
		assertThat(logs(admin.id())).hasSize(2);
	}

	@Test
	void 발급은_재확인이_필요하고_키는_응답에만_있고_해시만_저장한다() throws Exception {
		Who admin = as("a213-issue@ondolith.test", "admin", "203.0.113.25");
		f.reauthAt(admin.http(), null);
		assertThat(admin.post("/api/admin/app-api/keys", "{\"name\":\"ios-app\"}").statusCode()).isEqualTo(403);
		assertThat(rows("SELECT id FROM api_keys WHERE name = 'ios-app'")).isEmpty();
		f.reauthAt(admin.http(), Instant.now());
		for (String bad : List.of("{\"name\":\"\"}", "{\"name\":\"   \"}", "{}", "{\"name\":\"" + "x".repeat(61) + "\"}")) {
			HttpResponse<String> r = admin.post("/api/admin/app-api/keys", bad);
			assertThat(r.statusCode()).as(bad).isEqualTo(422);
			assertThat(r.body()).contains("키 이름은 1~60자로 넣으세요");
		}
		HttpResponse<String> r = admin.post("/api/admin/app-api/keys", "{\"name\":\"  ios-app  \"}");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		assertThat(r.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
		var body = tools.jackson.databind.json.JsonMapper.builder().build().readTree(r.body());
		String key = body.get("key").asString();
		String id = body.get("id").asString();
		assertThat(body.get("name").asString()).isEqualTo("ios-app");
		assertThat(key).matches("[A-Za-z0-9_-]{43}");
		assertThat(rows("SELECT encode(key_hash, 'hex'), created_by FROM api_keys WHERE id = ?::uuid", id))
			.containsExactly(List.of(java.util.HexFormat.of().formatHex(AppKeys.hash(key)), admin.id().toString()));
		assertThat(admin.get("/api/admin/app-api").body()).contains("ios-app").doesNotContain(key);
		assertThat(logs(admin.id())).containsExactly(List.of("api.key_create", "api_key", id, "ios-app"));
	}

	@Test
	void 폐기는_재확인이_필요하고_없거나_이미_폐기한_키는_404() throws Exception {
		Who admin = as("a213-revoke@ondolith.test", "admin", "203.0.113.26");
		AppKeys.IssuedAppKey k = f.ctx.getBean(AppKeys.class).issue("old-app", null);
		String path = "/api/admin/app-api/keys/" + k.id() + "/revoke";
		f.reauthAt(admin.http(), null);
		assertThat(admin.post(path, "{}").statusCode()).isEqualTo(403);
		assertThat(rows("SELECT id FROM api_keys WHERE id = ? AND revoked_at IS NULL", k.id())).hasSize(1);
		f.reauthAt(admin.http(), Instant.now());
		assertThat(admin.post(path, "{}").statusCode()).isEqualTo(204);
		assertThat(rows("SELECT id FROM api_keys WHERE id = ? AND revoked_at IS NOT NULL", k.id())).hasSize(1);
		for (String p : List.of(path, "/api/admin/app-api/keys/" + UUID.randomUUID() + "/revoke", "/api/admin/app-api/keys/not-a-uuid/revoke")) {
			HttpResponse<String> r = admin.post(p, "{}");
			assertThat(r.statusCode()).as(p).isEqualTo(404);
		}
		assertThat(admin.post("/api/admin/app-api/keys/" + UUID.randomUUID() + "/revoke", "{}").body())
			.contains("그 키가 없거나 이미 폐기됐습니다");
		assertThat(logs(admin.id())).containsExactly(List.of("api.key_revoke", "api_key", k.id().toString(), "old-app"));
	}
}
