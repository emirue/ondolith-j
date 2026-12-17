package dev.ondolithj.siteext;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.ActorQuery;
import dev.ondolithj.auth.AuthFixture;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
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
}
