package dev.ondolithj.siteext;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.ActorQuery;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.site.SiteAdminTools;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 사이트 관리자 확장(사이트 확장 스펙 4절 PR2): 사이트 권한이 /api/me·역할·사이트 관리자 API 에 닿는 길. AppApiTest 와 같은 예제 사이트 컨텍스트를 쓴다 —
 * 역할·계정 이름은 시험마다 다르게 둔다. 관리자 요청에도 원본 확인 값과 시험마다 다른 IP 를 붙인다.
 */
class SiteAdminApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static AuthFixture f;

	@BeforeAll
	static void up() throws Exception {
		f = SiteFixture.app();
	}

	record Who(UUID id, TestHttp http, Map<String, String> headers) {

		HttpResponse<String> get(String path) throws Exception {
			return http.get(path, headers);
		}

		HttpResponse<String> post(String path, String body) throws Exception {
			return http.post(path, body, headers);
		}

		JsonNode me() throws Exception {
			HttpResponse<String> r = get("/api/me");
			assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
			return json.readTree(r.body()).get("can");
		}
	}

	/** 새 역할(키는 시험마다 다르게)에 전역 부여를 넣는다. 없는 키는 넣지 않는다 — 부르는 쪽이 DB 에 있는 키만 준다. */
	static String role(String key, String... perms) throws Exception {
		f.sql("INSERT INTO roles (key, name) VALUES (?, '사이트 시험')", key);
		for (String p : perms) {
			f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p WHERE r.key = ? AND p.key = ?",
					key, p);
		}
		return key;
	}

	static Who as(String... roles) throws Exception {
		int n = SEQ.incrementAndGet();
		String email = "site-admin" + n + "@ondolith.test";
		UUID id = f.user(email, roles);
		Map<String, String> h = Map.of("X-Origin-Verify", SiteFixture.ORIGIN_SECRET, "X-Forwarded-For", "203.0.113." + (100 + n));
		TestHttp http = f.http();
		assertThat(http.post("/api/auth/login", AuthFixture.loginBody(email, AuthFixture.PASSWORD), h).statusCode()).isEqualTo(204);
		return new Who(id, http, h);
	}

	@Test
	void me_의_can_에_등록된_사이트_키가_있고_가진_것만_참이다() throws Exception {
		JsonNode admin = as("admin").me();
		assertThat(admin.path("site.notes_view").asBoolean(false)).isTrue();
		assertThat(admin.path("site.notes_edit").asBoolean(false)).isTrue();
		JsonNode viewer = as(role("me_viewer", "admin.access", "site.notes_view")).me();
		assertThat(viewer.path("site.notes_view").asBoolean(false)).isTrue();
		assertThat(viewer.path("site.notes_edit").asBoolean(true)).isFalse();
		assertThat(viewer.path("admin.access").asBoolean(false)).isTrue();
	}

	/** 사이트 jar 에서 코어 jar 로 돌아가면 DB 에 등록되지 않은 site.* 가 남는다. 그 키를 가진 사용자도 로그인하고 /api/me·역할 목록이 200 이다. */
	@Test
	void 등록되지_않은_사이트_키를_가진_사용자도_로그인하고_me_와_역할_목록이_200() throws Exception {
		f.sql("INSERT INTO permissions (key, description) VALUES ('site.gone', '옛 사이트 권한') ON CONFLICT DO NOTHING");
		Who stale = as(role("stale_holder", "admin.access", "role.view", "site.gone"));
		JsonNode can = stale.me();
		assertThat(can.has("site.gone")).isFalse();
		assertThat(can.path("role.view").asBoolean(false)).isTrue();
		// 효력이 없다 — authority 로도 들어가지 않는다
		assertThat(f.ctx.getBean(ActorQuery.class).load(stale.id(), Instant.now()).orElseThrow().sitePermissions()).isEmpty();
		HttpResponse<String> roles = stale.get("/api/admin/roles");
		assertThat(roles.statusCode()).as(roles.body()).isEqualTo(200);
	}

	// --- 사이트 관리자 API(예제 ExampleAdminController): admin.access + 그 사이트 키, 쓰기는 재확인과 작업 로그 ---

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

	static long notes() throws Exception {
		return Long.parseLong(rows("SELECT count(*) FROM site_notes").getFirst().getFirst());
	}

	static List<List<String>> logs(UUID actor) throws Exception {
		return rows("SELECT action, target_type, coalesce(target_id, ''), summary FROM operation_logs "
				+ "WHERE actor_user_id = ? AND action LIKE 'site.%' ORDER BY created_at, id", actor);
	}

	@Test
	void 사이트_키가_없는_관리자와_admin_access_가_없는_사이트_키_보유자는_403_익명은_401() throws Exception {
		HttpResponse<String> operator = as("operator").get("/api/admin/site/notes");
		assertThat(operator.statusCode()).as(operator.body()).isEqualTo(403);
		HttpResponse<String> bare = as(role("bare_site", "site.notes_view", "site.notes_edit")).get("/api/admin/site/notes");
		assertThat(bare.statusCode()).as(bare.body()).isEqualTo(403);
		Map<String, String> h = Map.of("X-Origin-Verify", SiteFixture.ORIGIN_SECRET, "X-Forwarded-For", "203.0.113.99");
		assertThat(f.http().get("/api/admin/site/notes", h).statusCode()).isEqualTo(401);
	}

	@Test
	void 화면마다_그_키를_본다_보기만_가진_관리자는_쓰기가_403() throws Exception {
		Who viewer = as(role("notes_viewer", "admin.access", "site.notes_view"));
		HttpResponse<String> r = viewer.get("/api/admin/site/notes");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		assertThat(r.body()).contains("첫 메모");
		long before = notes();
		assertThat(viewer.post("/api/admin/site/notes", "{\"body\":\"보기만\"}").statusCode()).isEqualTo(403);
		assertThat(notes()).isEqualTo(before);
	}

	@Test
	void superuser_는_통과하고_쓰기는_작업_로그_site_한_줄() throws Exception {
		Who admin = as("admin");
		assertThat(admin.get("/api/admin/site/notes").statusCode()).isEqualTo(200);
		HttpResponse<String> r = admin.post("/api/admin/site/notes", "{\"body\":\"관리자 메모\"}");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
		String id = rows("SELECT id::text FROM site_notes WHERE body = '관리자 메모'").getFirst().getFirst();
		assertThat(logs(admin.id())).containsExactly(List.of("site.note_add", "site", id, ""));
	}

	@Test
	void CSRF_없는_POST_는_403_이고_쓰지_않는다() throws Exception {
		Who editor = as(role("notes_editor", "admin.access", "site.notes_edit"));
		long before = notes();
		HttpResponse<String> r = editor.http().send("POST", "/api/admin/site/notes", "application/json",
				"{\"body\":\"CSRF 없음\"}".getBytes(StandardCharsets.UTF_8), false, false,
				"X-Origin-Verify: " + SiteFixture.ORIGIN_SECRET, "X-Forwarded-For: " + editor.headers().get("X-Forwarded-For"));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(403);
		assertThat(notes()).isEqualTo(before);
	}

	@Test
	void 재확인_창이_닫혀_있으면_재인증_403_이고_쓰지도_남기지도_않는다() throws Exception {
		Who editor = as(role("notes_reauth", "admin.access", "site.notes_edit"));
		f.reauthAt(editor.http(), null);
		long before = notes();
		HttpResponse<String> r = editor.post("/api/admin/site/notes", "{\"body\":\"재확인 없음\"}");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(403);
		assertThat(json.readTree(r.body()).path("type").asString("")).isEqualTo("urn:ondolithj:problem:reauth-required");
		assertThat(notes()).isEqualTo(before);
		assertThat(logs(editor.id())).isEmpty();
	}

	/** 작업 로그 동작은 site.한마디만 받는다 — 사이트가 코어 동작(role.grant_permission 등)으로 남기지 못하게. 틀리면 남기지 않고 요청은 그대로다. */
	@Test
	void SiteAdminTools_log_는_site_한_마디_동작만_남긴다() throws Exception {
		Who admin = as("admin");
		var actor = f.ctx.getBean(ActorQuery.class).load(admin.id(), Instant.now()).orElseThrow();
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.setRemoteAddr("203.0.113.250");
		SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(actor, null, List.of()));
		try {
			SiteAdminTools tools = f.ctx.getBean(SiteAdminTools.class);
			for (String bad : List.of("role.grant_permission", "site", "site.A", "site.a.b", "sitex.a", "site.a\n")) {
				tools.log(request, bad, "t0", "틀린 동작");
			}
			tools.log(request, "site.ok_action", "t1", "요약");
		}
		finally {
			SecurityContextHolder.clearContext();
		}
		assertThat(rows("SELECT action, target_type, target_id, summary FROM operation_logs WHERE actor_user_id = ? "
				+ "AND action <> 'auth.login' ORDER BY created_at, id", admin.id())).containsExactly(List.of("site.ok_action", "site", "t1", "요약"));
	}
}
