package dev.ondolithj.siteext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.ActorQuery;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.shared.OperationLog;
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
import java.util.function.BiConsumer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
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

	@Test
	void A_602_에_사이트_칸이_있다() throws Exception {
		HttpResponse<String> r = as("admin").get("/api/admin/system");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		// 시험 classpath 에는 사이트 jar 의 pom.properties 가 없다 — 이름은 사이트 모듈 패키지, 판은 dev 다
		JsonNode site = json.readTree(r.body()).get("site");
		assertThat(site.get("name").asString()).isEqualTo("example.site");
		assertThat(site.get("version").asString()).isEqualTo("dev");
	}

	// --- 역할 편집기(A-404·A-405)와 Q20 활성화: 사이트 키도 R2·R4·R9 를 받는다 ---

	static UUID roleId(String key) throws Exception {
		return UUID.fromString(rows("SELECT id::text FROM roles WHERE key = ?", key).getFirst().getFirst());
	}

	static String grantsOf(String roleKey) throws Exception {
		return rows("SELECT coalesce(string_agg(p.key, ',' ORDER BY p.key), '') FROM role_permissions rp JOIN permissions p ON p.id = rp.permission_id "
				+ "JOIN roles r ON r.id = rp.role_id WHERE r.key = ?", roleKey).getFirst().getFirst();
	}

	/** A-404 의 부여 경로. 빼기는 뒤에 /revoke 를 붙인다. */
	static String grants(String roleKey) throws Exception {
		return "/api/admin/roles/" + roleId(roleKey) + "/permissions";
	}

	static String perm(String key) {
		return "{\"permission\": \"" + key + "\"}";
	}

	@Test
	void 역할_목록에_사이트_키가_이름과_함께_있고_superuser_가_주고_뺀다() throws Exception {
		Who admin = as("admin");
		JsonNode list = json.readTree(admin.get("/api/admin/roles").body()).get("permissions");
		assertThat(list.valueStream().filter(p -> p.get("key").asString().equals("site.notes_view")).map(p -> p.get("description").asString()))
			.containsExactly("메모 보기");
		String r = role("site_grantee");
		HttpResponse<String> g = admin.post(grants(r), perm("site.notes_view"));
		assertThat(g.statusCode()).as(g.body()).isEqualTo(204);
		assertThat(grantsOf(r)).isEqualTo("site.notes_view");
		HttpResponse<String> v = admin.post(grants(r) + "/revoke", perm("site.notes_view"));
		assertThat(v.statusCode()).as(v.body()).isEqualTo(204);
		assertThat(grantsOf(r)).isEmpty();
		assertThat(rows("SELECT action, summary FROM operation_logs WHERE actor_user_id = ? AND action LIKE 'role.%' ORDER BY created_at, id", admin.id()))
			.containsExactly(List.of("role.grant_permission", "site.notes_view"), List.of("role.revoke_permission", "site.notes_view"));
	}

	@Test
	void 사이트_키는_모두가_갖는_역할에_줄_수_없고_게시판_범위로도_못_주고_권한_표에_없으면_422() throws Exception {
		Who admin = as("admin");
		for (String everyone : List.of("member", "anonymous")) {
			HttpResponse<String> r = admin.post(grants(everyone), perm("site.notes_view"));
			assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
			assertThat(json.readTree(r.body()).path("errors").has("permission")).isTrue();
		}
		assertThat(grantsOf("member")).doesNotContain("site.");
		String role = role("site_scoped");
		UUID board = UUID.fromString(rows("INSERT INTO boards (slug, name) VALUES ('site-scope', '사이트') RETURNING id::text").getFirst().getFirst());
		HttpResponse<String> scoped = admin.post(grants(role), "{\"permission\": \"site.notes_view\", \"board_id\": \"" + board + "\"}");
		assertThat(scoped.statusCode()).as(scoped.body()).isEqualTo(422);
		assertThat(json.readTree(scoped.body()).path("errors").has("board_id")).isTrue();
		// 테마 화면 범위도 theme.edit_content 만이다 — 켜진 테마인지 보기 전에 거절한다
		HttpResponse<String> themed = admin.post(grants(role), "{\"permission\": \"site.notes_view\", \"theme_key\": \"nope\", \"theme_screen\": \"hero\"}");
		assertThat(themed.statusCode()).as(themed.body()).isEqualTo(422);
		assertThat(json.readTree(themed.body()).path("errors").has("theme_screen")).isTrue();
		HttpResponse<String> unknown = admin.post(grants(role), perm("site.nope"));
		assertThat(unknown.statusCode()).as(unknown.body()).isEqualTo(422);
		assertThat(grantsOf(role)).isEmpty();
	}

	@Test
	void 사이트_키를_갖지_않은_role_manage_관리자는_주지도_빼지도_못한다_R4() throws Exception {
		Who manager = as(role("site_rm", "admin.access", "role.manage", "site.notes_view"));
		String target = role("site_rm_target", "site.notes_edit");
		HttpResponse<String> give = manager.post(grants(target), perm("site.notes_edit"));
		assertThat(give.statusCode()).as(give.body()).isEqualTo(403);
		HttpResponse<String> take = manager.post(grants(target) + "/revoke", perm("site.notes_edit"));
		assertThat(take.statusCode()).as(take.body()).isEqualTo(403);
		assertThat(grantsOf(target)).isEqualTo("site.notes_edit");
		// 가진 사이트 키는 준다
		HttpResponse<String> own = manager.post(grants(target), perm("site.notes_view"));
		assertThat(own.statusCode()).as(own.body()).isEqualTo(204);
	}

	@Test
	void 사이트_키가_든_역할은_그_키가_없는_관리자가_사용자에게_주지_못한다_R2() throws Exception {
		String withSite = role("site_r2_role", "site.notes_edit");
		UUID user = f.user("site-r2-target" + SEQ.incrementAndGet() + "@ondolith.test");
		String body = "{\"role_id\": \"" + roleId(withSite) + "\"}";
		HttpResponse<String> denied = as(role("site_r2_assigner", "admin.access", "role.assign")).post("/api/admin/users/" + user + "/roles", body);
		assertThat(denied.statusCode()).as(denied.body()).isEqualTo(403);
		HttpResponse<String> ok = as(role("site_r2_holder", "admin.access", "role.assign", "site.notes_edit")).post("/api/admin/users/" + user + "/roles", body);
		assertThat(ok.statusCode()).as(ok.body()).isEqualTo(204);
	}

	@Test
	void 사이트_키를_가진_비활성_계정은_그_키가_없는_관리자가_다시_열지_못한다_Q20() throws Exception {
		UUID user = f.user("site-q20-target" + SEQ.incrementAndGet() + "@ondolith.test", role("site_q20_role", "site.notes_edit"));
		f.sql("UPDATE users SET is_active = false WHERE id = ?", user);
		HttpResponse<String> denied = as(role("site_q20_opener", "admin.access", "user.update")).post("/api/admin/users/" + user + "/activate", "");
		assertThat(denied.statusCode()).as(denied.body()).isEqualTo(403);
		// 등록되지 않은 키도 센다(닫힌 쪽)
		f.sql("INSERT INTO permissions (key, description) VALUES ('site.gone', '옛 사이트 권한') ON CONFLICT DO NOTHING");
		UUID stale = f.user("site-q20-stale" + SEQ.incrementAndGet() + "@ondolith.test", role("site_q20_stale", "site.gone"));
		f.sql("UPDATE users SET is_active = false WHERE id = ?", stale);
		Who opener = as(role("site_q20_full", "admin.access", "user.update", "site.notes_edit", "site.notes_view"));
		assertThat(opener.post("/api/admin/users/" + stale + "/activate", "").statusCode()).isEqualTo(403);
		HttpResponse<String> ok = opener.post("/api/admin/users/" + user + "/activate", "");
		assertThat(ok.statusCode()).as(ok.body()).isEqualTo(204);
	}

	@Test
	void 코드에서_빠진_사이트_키의_부여는_superuser_가_뺀다() throws Exception {
		f.sql("INSERT INTO permissions (key, description) VALUES ('site.gone', '옛 사이트 권한') ON CONFLICT DO NOTHING");
		String r = role("site_stale_grant", "site.gone");
		Who admin = as("admin");
		HttpResponse<String> v = admin.post(grants(r) + "/revoke", perm("site.gone"));
		assertThat(v.statusCode()).as(v.body()).isEqualTo(204);
		assertThat(grantsOf(r)).isEmpty();
		// 그 키를 가진 역할을 사용자에게 주는 R2 도 500 이 아니다 — 등록되지 않은 키는 superuser 만 덮는다
		String r2 = role("site_stale_assign", "site.gone");
		UUID user = f.user("site-stale-target" + SEQ.incrementAndGet() + "@ondolith.test");
		Who assigner = as(role("site_stale_assigner", "admin.access", "role.assign"));
		String body = "{\"role_id\": \"" + roleId(r2) + "\"}";
		HttpResponse<String> a = assigner.post("/api/admin/users/" + user + "/roles", body);
		assertThat(a.statusCode()).as(a.body()).isEqualTo(403);
		// 빼기도 같다(A-405 R2 는 주기·빼기 공통)
		UUID holder = f.user("site-stale-holder" + SEQ.incrementAndGet() + "@ondolith.test", r2);
		HttpResponse<String> take = assigner.post("/api/admin/users/" + holder + "/roles/revoke", body);
		assertThat(take.statusCode()).as(take.body()).isEqualTo(403);
	}

	/** SiteAdminTools 를 관리자 요청 안처럼 부른다(SecurityContext 에 그 관리자의 Actor). */
	static void inRequest(Who who, BiConsumer<SiteAdminTools, MockHttpServletRequest> body) {
		Actor actor = f.ctx.getBean(ActorQuery.class).load(who.id(), Instant.now()).orElseThrow();
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.setRemoteAddr("203.0.113.250");
		SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(actor, null, List.of()));
		try {
			body.accept(f.ctx.getBean(SiteAdminTools.class), request);
		}
		finally {
			SecurityContextHolder.clearContext();
		}
	}

	/** 작업 로그 동작은 site.한마디만 받는다 — 사이트가 코어 동작(role.grant_permission 등)으로 남기지 못하게. 틀리면 남기지 않고 요청은 그대로다. */
	@Test
	void SiteAdminTools_log_는_site_한_마디_동작만_남긴다() throws Exception {
		Who admin = as("admin");
		inRequest(admin, (tools, request) -> {
			for (String bad : List.of("role.grant_permission", "site", "site.A", "site.a.b", "sitex.a", "site.a\n")) {
				tools.log(request, bad, "t0", "틀린 동작");
			}
			tools.log(request, "site.ok_action", "t1", "요약");
		});
		assertThat(rows("SELECT action, target_type, target_id, summary FROM operation_logs WHERE actor_user_id = ? "
				+ "AND action <> 'auth.login' ORDER BY created_at, id", admin.id())).containsExactly(List.of("site.ok_action", "site", "t1", "요약"));
	}

	/**
	 * 작업 로그 표의 CHECK(대상 255자·요약 2000자·요약 NOT NULL)와 PostgreSQL 의 NUL 거부에 걸리면 기록 실패를 삼켜, 쓰기는 끝났는데 로그가 없었다.
	 * 글자 수는 코드포인트로 센다(PostgreSQL length) — 서로게이트 쌍을 가르지 않고 자른다.
	 */
	@Test
	void SiteAdminTools_log_는_긴_값을_코드포인트로_자르고_null_요약과_NUL_도_남긴다() throws Exception {
		Who admin = as("admin");
		String face = "\uD83D\uDE00";
		inRequest(admin, (tools, request) -> {
			tools.log(request, "site.long_one", "t".repeat(254) + face + "x", "가".repeat(1999) + face + "끝");
			tools.log(request, "site.null_one", "t2", null);
			tools.log(request, "site.nul_one", "t\u00003", "a\u0000b");
		});
		assertThat(rows("SELECT action, target_id, summary FROM operation_logs WHERE actor_user_id = ? AND action LIKE 'site.%' ORDER BY created_at, id",
				admin.id())).containsExactly(List.of("site.long_one", "t".repeat(254) + face, "가".repeat(1999) + face), List.of("site.null_one", "t2", ""),
						List.of("site.nul_one", "t3", "ab"));
	}

	/** deploy 14절의 주의가 사실인지: 부른 쪽 트랜잭션에 들고, 그 안에서 기록이 실패하면 예외 없이 트랜잭션이 중단돼 다음 문장이 실패한다. */
	@Test
	void 트랜잭션_안의_작업_로그는_그_트랜잭션을_따르고_실패하면_다음_문장이_실패한다() throws Exception {
		Who admin = as("admin");
		TransactionTemplate tx = new TransactionTemplate(f.ctx.getBean(PlatformTransactionManager.class));
		inRequest(admin, (tools, request) -> tx.executeWithoutResult(s -> {
			tools.log(request, "site.rolled_back", "t", "");
			s.setRollbackOnly();
		}));
		assertThat(logs(admin.id())).isEmpty();
		// SiteAdminTools 는 값을 맞춰 보내므로 CHECK 위반은 OperationLog 를 바로 불러 낸다(DB 오류의 대역)
		Actor actor = f.ctx.getBean(ActorQuery.class).load(admin.id(), Instant.now()).orElseThrow();
		assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
			f.ctx.getBean(OperationLog.class).recordSite(actor, "Bad", "t", "", "203.0.113.250");
			f.ctx.getBean(JdbcClient.class).sql("SELECT 1").query(Integer.class).single();
		})).isInstanceOf(DataAccessException.class);
		assertThat(logs(admin.id())).isEmpty();
	}
}
