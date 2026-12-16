package dev.ondolithj.admin;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.mail.FakeSmtp;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-403 역할 목록, A-404 역할 권한 부여·빼기, A-405 사용자 역할 부여·빼기(1-B2 스펙 6절). operation_logs 는 비울 수 없으니
 * 계정·시험 역할은 시험마다 새로 만든다.
 */
class RolesApiTest {

	static final String URN = "urn:ondolithj:problem:reauth-required";

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 질의 수를 세려고 pg_stat_statements 를 올린다(UsersApiTest 와 같다)
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		f.start(false);
		f.sql("CREATE EXTENSION pg_stat_statements");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	static String email() {
		return "roles" + SEQ.incrementAndGet() + "@ondolith.test";
	}

	record Login(UUID id, TestHttp http) {
	}

	static Login login(String... roles) throws Exception {
		String email = email();
		UUID id = f.user(email, roles);
		return new Login(id, f.loginAs(email));
	}

	static UUID role(String key) throws SQLException {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement("SELECT id FROM roles WHERE key = ?")) {
			s.setString(1, key);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getObject(1, UUID.class);
			}
		}
	}

	/** 시험 역할을 새로 만들고 권한 키들을 준다. 역할 키를 돌려준다. */
	static String testRole(String... perms) throws SQLException {
		String key = "probe_r" + SEQ.incrementAndGet();
		f.sql("INSERT INTO roles (key, name) VALUES (?, '시험')", key);
		for (String p : perms) {
			f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
					+ "WHERE r.key = ? AND p.key = ?", key, p);
		}
		return key;
	}

	static HttpResponse<String> grantRole(TestHttp http, Object user, Object roleId) throws Exception {
		return http.post("/api/admin/users/" + user + "/roles", "{\"role_id\": \"" + roleId + "\"}");
	}

	static HttpResponse<String> revokeRole(TestHttp http, Object user, Object roleId) throws Exception {
		return http.post("/api/admin/users/" + user + "/roles/revoke", "{\"role_id\": \"" + roleId + "\"}");
	}

	static HttpResponse<String> grantPerm(TestHttp http, Object roleId, String permission) throws Exception {
		return http.post("/api/admin/roles/" + roleId + "/permissions", "{\"permission\": \"" + permission + "\"}");
	}

	static HttpResponse<String> revokePerm(TestHttp http, Object roleId, String permission) throws Exception {
		return http.post("/api/admin/roles/" + roleId + "/permissions/revoke", "{\"permission\": \"" + permission + "\"}");
	}

	/** 게시판 범위 부여(본문 board_id). */
	static HttpResponse<String> grantPerm(TestHttp http, Object roleId, String permission, Object board) throws Exception {
		return http.post("/api/admin/roles/" + roleId + "/permissions",
				"{\"permission\": \"" + permission + "\", \"board_id\": \"" + board + "\"}");
	}

	static HttpResponse<String> revokePerm(TestHttp http, Object roleId, String permission, Object board) throws Exception {
		return http.post("/api/admin/roles/" + roleId + "/permissions/revoke",
				"{\"permission\": \"" + permission + "\", \"board_id\": \"" + board + "\"}");
	}

	static List<String> permKeys(UUID roleId) throws SQLException {
		return strings("SELECT p.key FROM role_permissions rp JOIN permissions p ON p.id = rp.permission_id "
				+ "WHERE rp.role_id = ? ORDER BY p.key", roleId);
	}

	/** 역할의 부여 행 `키|board_id`(전역은 빈칸), 키·전역 먼저 순. */
	static List<String> grants(UUID roleId) throws SQLException {
		return strings("SELECT p.key || '|' || coalesce(rp.board_id::text, '') FROM role_permissions rp "
				+ "JOIN permissions p ON p.id = rp.permission_id WHERE rp.role_id = ? ORDER BY p.key, rp.board_id NULLS FIRST",
				roleId);
	}

	/** SQL 로 게시판을 넣는다. 시험의 finally 에서 지운다(범위 행은 CASCADE). */
	static UUID board(String slug) throws SQLException {
		return UUID.fromString(strings("INSERT INTO boards (slug, name) VALUES (?, '시험') RETURNING id::text", slug).getFirst());
	}

	static boolean active(UUID id) throws SQLException {
		return strings("SELECT is_active::text FROM users WHERE id = ?", id).equals(List.of("true"));
	}

	static void fieldError(HttpResponse<String> r, String field, String message) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(422);
		assertThat(json.readTree(r.body()).at("/errors/" + field).asString()).as("%s", r.body()).isEqualTo(message);
	}

	/** 앱이 roles·permissions·boards 가 든 문장을 보낸 횟수(이 시험의 통계 질의는 뺀다). */
	static long calls() throws SQLException {
		return Long.parseLong(strings("SELECT coalesce(sum(calls), 0) FROM pg_stat_statements "
				+ "WHERE (query ILIKE '%roles%' OR query ILIKE '%permissions%' OR query ILIKE '%boards%') "
				+ "AND query NOT ILIKE '%pg_stat_statements%'")
			.getFirst());
	}

	static JsonNode roles(TestHttp http) throws Exception {
		HttpResponse<String> r = http.get("/api/admin/roles");
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(200);
		return json.readTree(r.body());
	}

	static JsonNode roleIn(JsonNode list, String key) {
		for (JsonNode r : list.get("roles")) {
			if (r.get("key").asString().equals(key)) {
				return r;
			}
		}
		throw new AssertionError("역할이 없다: " + key);
	}

	static List<String> roleKeys(UUID user) throws SQLException {
		return strings("SELECT r.key FROM user_roles ur JOIN roles r ON r.id = ur.role_id WHERE ur.user_id = ? ORDER BY r.key",
				user);
	}

	/** 요청자의 작업 로그 행 `action|target_id|summary`, 시각 순(로그인은 뺀다). */
	static List<String> rows(UUID actor) throws SQLException {
		return strings("SELECT action || '|' || coalesce(target_id, '') || '|' || summary FROM operation_logs "
				+ "WHERE actor_user_id = ? AND action <> 'auth.login' ORDER BY created_at, id", actor);
	}

	static List<String> strings(String sql, Object... params) throws SQLException {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			List<String> out = new ArrayList<>();
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					out.add(r.getString(1));
				}
			}
			return out;
		}
	}

	static void refused(HttpResponse<String> r, int status, String detail) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(status);
		JsonNode body = json.readTree(r.body());
		assertThat(body.get("detail").asString()).isEqualTo(detail);
		assertThat(r.body()).doesNotContain(URN);
	}

	@Test
	void R1_자기에게_역할을_주면_403_이고_r1_행_하나() throws Exception {
		Login admin = login("admin");
		refused(grantRole(admin.http(), admin.id(), role("editor")), 403, "자기 계정의 역할은 변경할 수 없습니다");
		assertThat(rows(admin.id())).containsExactly("user.denied|" + admin.id() + "|user.grant_role editor r1");
		assertThat(roleKeys(admin.id())).containsExactly("admin");
	}

	// ---- A-405 ----

	@Test
	void R3_비superuser_가_admin_을_주면_403_r3() throws Exception {
		Login p = login(testRole("admin.access", "role.assign"));
		UUID t = f.user(email());
		refused(grantRole(p.http(), t, role("admin")), 403, "이 역할은 관리자만 부여할 수 있습니다");
		assertThat(rows(p.id())).containsExactly("user.denied|" + t + "|user.grant_role admin r3");
		assertThat(roleKeys(t)).isEmpty();
	}

	@Test
	void R2_자기에게_없는_권한이_든_operator_를_주면_403_r2() throws Exception {
		// editor 의 권한(admin.access, V5 의 page.* 다섯, V13 의 게시판 일곱)은 모두 가졌다
		Login p = login(testRole("admin.access", "role.assign", "page.view", "page.create", "page.update",
				"page.delete", "page.publish", "board.view", "post.read", "post.write", "post.moderate", "post.read_secret",
				"comment.write", "comment.moderate"));
		UUID t = f.user(email());
		refused(grantRole(p.http(), t, role("operator")), 403, "보유하지 않은 권한이 포함된 역할입니다");
		assertThat(grantRole(p.http(), t, role("editor")).statusCode()).isEqualTo(204);
		assertThat(rows(p.id())).containsExactly("user.denied|" + t + "|user.grant_role operator r2",
				"user.grant_role|" + t + "|editor");
		assertThat(roleKeys(t)).containsExactly("editor");
	}

	@Test
	void anonymous_를_주면_422_줄_수_없는_역할_기록_없음() throws Exception {
		Login admin = login("admin");
		UUID t = f.user(email());
		fieldError(grantRole(admin.http(), t, role("anonymous")), "role_id", "줄 수 없는 역할입니다");
		fieldError(grantRole(admin.http(), t, role("member")), "role_id", "줄 수 없는 역할입니다");
		assertThat(rows(admin.id())).isEmpty();
		assertThat(roleKeys(t)).isEmpty();
	}

	@Test
	void 없는_사용자나_역할은_404_기록_없음() throws Exception {
		Login admin = login("admin");
		UUID t = f.user(email());
		refused(grantRole(admin.http(), UUID.randomUUID(), role("editor")), 404, "찾을 수 없습니다");
		refused(grantRole(admin.http(), t, UUID.randomUUID()), 404, "찾을 수 없습니다");
		refused(revokeRole(admin.http(), UUID.randomUUID(), role("editor")), 404, "찾을 수 없습니다");
		refused(revokeRole(admin.http(), t, UUID.randomUUID()), 404, "찾을 수 없습니다");
		assertThat(rows(admin.id())).isEmpty();
	}

	@Test
	void 이미_가진_역할을_다시_주면_204_행_하나_그대로() throws Exception {
		Login admin = login("admin");
		UUID t = f.user(email());
		assertThat(grantRole(admin.http(), t, role("editor")).statusCode()).isEqualTo(204);
		assertThat(grantRole(admin.http(), t, role("editor")).statusCode()).isEqualTo(204);
		assertThat(roleKeys(t)).containsExactly("editor");
		assertThat(rows(admin.id())).containsExactly("user.grant_role|" + t + "|editor", "user.grant_role|" + t + "|editor");
	}

	@Test
	void 갖지_않은_역할_빼기는_404() throws Exception {
		Login admin = login("admin");
		UUID t = f.user(email());
		refused(revokeRole(admin.http(), t, role("editor")), 404, "그 사용자는 이 역할을 갖고 있지 않습니다");
		// superuser 역할은 잠금 아래서 지우고, 0행이면 같은 404
		refused(revokeRole(admin.http(), t, role("admin")), 404, "그 사용자는 이 역할을 갖고 있지 않습니다");
		assertThat(rows(admin.id())).isEmpty();
	}

	@Test
	void 다른_관리자의_admin_은_뺄_수_있다() throws Exception {
		Login admin = login("admin");
		UUID other = f.user(email(), "admin");
		assertThat(revokeRole(admin.http(), other, role("admin")).statusCode()).isEqualTo(204);
		assertThat(roleKeys(other)).isEmpty();
		assertThat(rows(admin.id())).containsExactly("user.revoke_role|" + other + "|admin");
	}

	@Test
	void 자기_역할_빼기는_403_r1() throws Exception {
		Login admin = login("admin");
		refused(revokeRole(admin.http(), admin.id(), role("admin")), 403, "자기 계정의 역할은 변경할 수 없습니다");
		// 대문자 경로도 같은 사람이다
		refused(revokeRole(admin.http(), admin.id().toString().toUpperCase(java.util.Locale.ROOT), role("admin")), 403,
				"자기 계정의 역할은 변경할 수 없습니다");
		assertThat(rows(admin.id())).containsExactly("user.denied|" + admin.id() + "|user.revoke_role admin r1",
				"user.denied|" + admin.id() + "|user.revoke_role admin r1");
		assertThat(roleKeys(admin.id())).containsExactly("admin");
	}

	@Test
	void 주고_나면_다음_요청부터_그_사람의_can_이_바뀐다() throws Exception {
		Login admin = login("admin");
		Login t = login();
		assertThat(json.readTree(t.http().get("/api/me").body()).at("/can/user.view").asBoolean(true)).isFalse();
		assertThat(grantRole(admin.http(), t.id(), role("operator")).statusCode()).isEqualTo(204);
		assertThat(json.readTree(t.http().get("/api/me").body()).at("/can/user.view").asBoolean(false)).isTrue();
		assertThat(revokeRole(admin.http(), t.id(), role("operator")).statusCode()).isEqualTo(204);
		assertThat(json.readTree(t.http().get("/api/me").body()).at("/can/user.view").asBoolean(true)).isFalse();
	}

	@Test
	void 비활성_계정에_editor_를_주고_빼면_각각_204_와_행_is_active_는_false_Q18() throws Exception {
		Login admin = login("admin");
		UUID t = f.user(email());
		f.sql("UPDATE users SET is_active = false WHERE id = ?", t);
		assertThat(grantRole(admin.http(), t, role("editor")).statusCode()).isEqualTo(204);
		assertThat(roleKeys(t)).containsExactly("editor");
		assertThat(revokeRole(admin.http(), t, role("editor")).statusCode()).isEqualTo(204);
		assertThat(roleKeys(t)).isEmpty();
		assertThat(active(t)).isFalse();
		assertThat(rows(admin.id())).containsExactly("user.grant_role|" + t + "|editor", "user.revoke_role|" + t + "|editor");
	}

	@Test
	void 비superuser_가_비활성_계정에_admin_을_주면_403_r3() throws Exception {
		Login p = login(testRole("admin.access", "role.assign"));
		UUID t = f.user(email());
		f.sql("UPDATE users SET is_active = false WHERE id = ?", t);
		refused(grantRole(p.http(), t, role("admin")), 403, "이 역할은 관리자만 부여할 수 있습니다");
		assertThat(rows(p.id())).containsExactly("user.denied|" + t + "|user.grant_role admin r3");
		assertThat(roleKeys(t)).isEmpty();
	}

	@Test
	void 본문이_비거나_role_id_가_null_이면_422_필수_기록_없음() throws Exception {
		Login admin = login("admin");
		UUID t = f.user(email());
		for (String body : List.of("{}", "{\"role_id\": null}")) {
			fieldError(admin.http().post("/api/admin/users/" + t + "/roles", body), "role_id", "필수입니다");
			fieldError(admin.http().post("/api/admin/users/" + t + "/roles/revoke", body), "role_id", "필수입니다");
		}
		assertThat(rows(admin.id())).isEmpty();
	}

	@Test
	void role_id_가_UUID_가_아니면_400() throws Exception {
		Login admin = login("admin");
		UUID t = f.user(email());
		assertThat(grantRole(admin.http(), t, "editor").statusCode()).isEqualTo(400);
		assertThat(revokeRole(admin.http(), t, "editor").statusCode()).isEqualTo(400);
		assertThat(rows(admin.id())).isEmpty();
	}

	// ---- A-404 ----

	@Test
	void R5_admin_역할의_권한은_403_r5() throws Exception {
		Login admin = login("admin");
		UUID r = role("admin");
		refused(grantPerm(admin.http(), r, "log.view"), 403, "이 역할의 권한은 변경할 수 없습니다");
		refused(revokePerm(admin.http(), r, "log.view"), 403, "이 역할의 권한은 변경할 수 없습니다");
		assertThat(rows(admin.id())).containsExactly("role.denied|" + r + "|role.grant_permission log.view r5",
				"role.denied|" + r + "|role.revoke_permission log.view r5");
		assertThat(permKeys(r)).isEmpty();
	}

	@Test
	void R9_member_에_user_view_는_422_r9_행() throws Exception {
		Login admin = login("admin");
		UUID r = role("member");
		fieldError(grantPerm(admin.http(), r, "user.view"), "permission", "모두가 갖는 역할에는 방문자 권한만 줄 수 있습니다");
		assertThat(rows(admin.id())).containsExactly("role.denied|" + r + "|role.grant_permission user.view r9");
		assertThat(permKeys(r)).isEmpty();
	}

	@Test
	void 이미_들어간_member_의_user_view_는_뺄_수_있다() throws Exception {
		Login admin = login("admin");
		UUID r = role("member");
		f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT ?, id FROM permissions WHERE key = 'user.view'", r);
		assertThat(revokePerm(admin.http(), r, "user.view").statusCode()).isEqualTo(204);
		assertThat(permKeys(r)).isEmpty();
		assertThat(rows(admin.id())).containsExactly("role.revoke_permission|" + r + "|user.view");
	}

	@Test
	void R4_자기에게_없는_user_update_를_주면_403_r4() throws Exception {
		Login p = login(testRole("admin.access", "role.manage"));
		UUID r = role("editor");
		refused(grantPerm(p.http(), r, "user.update"), 403, "보유하지 않은 권한은 부여할 수 없습니다");
		refused(revokePerm(p.http(), r, "user.update"), 403, "보유하지 않은 권한은 뺄 수 없습니다");
		// 가진 권한은 준다(이미 있으면 그대로)
		assertThat(grantPerm(p.http(), r, "admin.access").statusCode()).isEqualTo(204);
		assertThat(rows(p.id())).containsExactly("role.denied|" + r + "|role.grant_permission user.update r4",
				"role.denied|" + r + "|role.revoke_permission user.update r4", "role.grant_permission|" + r + "|admin.access");
		assertThat(permKeys(r)).containsExactly("admin.access", "board.view", "comment.moderate", "comment.write", "page.create", "page.delete", "page.publish",
				"page.update", "page.view", "post.moderate", "post.read", "post.read_secret", "post.write");
	}

	@Test
	void 모르는_키는_422_unknown_permission_행에_보낸_키_문자열이_없다() throws Exception {
		Login admin = login("admin");
		UUID r = role("editor");
		fieldError(grantPerm(admin.http(), r, "ghost.key-9f2a"), "permission", "알 수 없는 권한입니다");
		fieldError(revokePerm(admin.http(), r, "ghost.key-9f2a"), "permission", "알 수 없는 권한입니다");
		assertThat(rows(admin.id())).containsExactly("role.denied|" + r + "|role.grant_permission unknown_permission",
				"role.denied|" + r + "|role.revoke_permission unknown_permission");
		assertThat(strings("SELECT row_to_json(l)::text FROM operation_logs l WHERE actor_user_id = ?", admin.id()))
			.isNotEmpty().allSatisfy(row -> assertThat(row).doesNotContain("ghost"));
	}

	@Test
	void 없는_부여_빼기는_404() throws Exception {
		Login admin = login("admin");
		refused(revokePerm(admin.http(), role("editor"), "log.view"), 404, "그런 부여가 없습니다");
		refused(grantPerm(admin.http(), UUID.randomUUID(), "log.view"), 404, "찾을 수 없습니다");
		refused(revokePerm(admin.http(), UUID.randomUUID(), "log.view"), 404, "찾을 수 없습니다");
		assertThat(rows(admin.id())).isEmpty();
	}

	@Test
	void 권한이_null_이면_422_필수_기록_없음() throws Exception {
		Login admin = login("admin");
		UUID r = role("editor");
		for (String body : List.of("{}", "{\"permission\": null}")) {
			fieldError(admin.http().post("/api/admin/roles/" + r + "/permissions", body), "permission", "필수입니다");
			fieldError(admin.http().post("/api/admin/roles/" + r + "/permissions/revoke", body), "permission", "필수입니다");
		}
		assertThat(rows(admin.id())).isEmpty();
	}

	@Test
	void editor_에_log_view_를_주고_빼면_204_와_행_둘() throws Exception {
		Login admin = login("admin");
		UUID r = role("editor");
		assertThat(grantPerm(admin.http(), r, "log.view").statusCode()).isEqualTo(204);
		// editor 는 V5 의 page.* 다섯도 갖는다
		assertThat(permKeys(r)).containsExactly("admin.access", "board.view", "comment.moderate", "comment.write", "log.view", "page.create",
				"page.delete", "page.publish", "page.update", "page.view", "post.moderate", "post.read", "post.read_secret", "post.write");
		assertThat(revokePerm(admin.http(), r, "log.view").statusCode()).isEqualTo(204);
		assertThat(permKeys(r)).containsExactly("admin.access", "board.view", "comment.moderate", "comment.write", "page.create", "page.delete", "page.publish",
				"page.update", "page.view", "post.moderate", "post.read", "post.read_secret", "post.write");
		assertThat(rows(admin.id())).containsExactly("role.grant_permission|" + r + "|log.view",
				"role.revoke_permission|" + r + "|log.view");
	}

	// ---- A-404 게시판 범위(Phase 2 스펙 1.4) ----

	@Test
	void P2A_3_범위_빼기는_전역을_전역_빼기는_범위를_지우지_않고_두_번_줘도_한_행() throws Exception {
		UUID x = board("p2a3-x");
		try {
			Login admin = login("admin");
			UUID r = role(testRole());
			assertThat(grantPerm(admin.http(), r, "post.read").statusCode()).isEqualTo(204);
			assertThat(grantPerm(admin.http(), r, "post.read", x).statusCode()).isEqualTo(204);
			assertThat(grants(r)).containsExactly("post.read|", "post.read|" + x);
			assertThat(revokePerm(admin.http(), r, "post.read", x).statusCode()).isEqualTo(204);
			assertThat(grants(r)).containsExactly("post.read|");
			assertThat(grantPerm(admin.http(), r, "post.read", x).statusCode()).isEqualTo(204);
			assertThat(revokePerm(admin.http(), r, "post.read").statusCode()).isEqualTo(204);
			assertThat(grants(r)).containsExactly("post.read|" + x);
			// 같은 범위·같은 전역을 두 번 줘도 각각 한 행
			assertThat(grantPerm(admin.http(), r, "post.read", x).statusCode()).isEqualTo(204);
			assertThat(grantPerm(admin.http(), r, "post.read").statusCode()).isEqualTo(204);
			assertThat(grantPerm(admin.http(), r, "post.read").statusCode()).isEqualTo(204);
			assertThat(grants(r)).containsExactly("post.read|", "post.read|" + x);
			String g = "role.grant_permission|" + r + "|post.read";
			String v = "role.revoke_permission|" + r + "|post.read";
			String on = " board=" + x;
			assertThat(rows(admin.id())).containsExactly(g, g + on, v + on, g + on, v, g + on, g, g);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", x);
		}
	}

	@Test
	void P2A_6_범위_불가_키와_없는_게시판은_422_R9_는_422_R4_는_403_이고_모두_role_denied() throws Exception {
		UUID x = board("p2a6-x");
		UUID y = board("p2a6-y");
		try {
			Login admin = login("admin");
			UUID r = role(testRole());
			UUID anonymous = role("anonymous");
			UUID nope = UUID.randomUUID();
			String scopeOnly = "게시판 범위로 줄 수 없는 권한입니다";
			fieldError(grantPerm(admin.http(), r, "board.manage", x), "board_id", scopeOnly);
			// 빼기는 게시판 검사를 건너뛴다(2-A2 해석 3) — 그런 행이 없으면 404, 남기지 않는다
			refused(revokePerm(admin.http(), r, "board.manage", x), 404, "그런 부여가 없습니다");
			fieldError(grantPerm(admin.http(), r, "post.read", nope), "board_id", "없는 게시판입니다");
			refused(revokePerm(admin.http(), r, "post.read", nope), 404, "그런 부여가 없습니다");
			// 없는 게시판이 범위 불가 키보다 먼저
			fieldError(grantPerm(admin.http(), r, "board.manage", nope), "board_id", "없는 게시판입니다");
			// R9 가 범위 검사보다 먼저
			fieldError(grantPerm(admin.http(), anonymous, "post.moderate", x), "permission",
					"모두가 갖는 역할에는 방문자 권한만 줄 수 있습니다");
			String d = "role.denied|" + r + "|role.";
			assertThat(rows(admin.id())).containsExactly(d + "grant_permission board.manage not_scoped",
					d + "grant_permission post.read board_missing", d + "grant_permission board.manage board_missing",
					"role.denied|" + anonymous + "|role.grant_permission post.moderate r9");
			// 요청 본문의 UUID 는 남기지 않는다(summary 는 enum·DB 값만)
			assertThat(strings("SELECT row_to_json(l)::text FROM operation_logs l WHERE actor_user_id = ?", admin.id()))
				.isNotEmpty().allSatisfy(row -> assertThat(row).doesNotContain(nope.toString()));
			// R4(BQ13 (다)): 요청자 쪽은 전역 보유만 센다 — X 범위 post.moderate 로는 Y 범위도, X 범위도 주거나 빼지 못한다
			String holder = testRole("admin.access", "role.manage");
			grantOn(holder, "post.moderate", "p2a6-x");
			Login p = login(holder);
			refused(grantPerm(p.http(), r, "post.moderate", y), 403, "보유하지 않은 권한은 부여할 수 없습니다");
			refused(grantPerm(p.http(), r, "post.moderate", x), 403, "보유하지 않은 권한은 부여할 수 없습니다");
			refused(revokePerm(p.http(), r, "post.moderate", x), 403, "보유하지 않은 권한은 뺄 수 없습니다");
			refused(grantPerm(p.http(), r, "post.read", x), 403, "보유하지 않은 권한은 부여할 수 없습니다");
			assertThat(rows(p.id())).containsExactly(d + "grant_permission post.moderate r4",
					d + "grant_permission post.moderate r4", d + "revoke_permission post.moderate r4",
					d + "grant_permission post.read r4");
			assertThat(grants(r)).isEmpty();
			assertThat(grants(anonymous)).isEmpty();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", x, y);
		}
	}

	/** 2-A1 최종 검토 Minor 1: SQL 로 잘못 들어간 범위 불가 키의 범위 행도 A-404 로 뺀다. summary 의 게시판 id 는 DB 값이다. */
	@Test
	void 빼기는_게시판_검사를_건너뛰어_SQL_로_넣은_범위_불가_키의_범위_행도_뺀다() throws Exception {
		UUID x = board("rv-skip-x");
		try {
			Login admin = login("admin");
			String key = testRole();
			UUID r = role(key);
			grantOn(key, "admin.access", "rv-skip-x");
			assertThat(grants(r)).containsExactly("admin.access|" + x);
			assertThat(revokePerm(admin.http(), r, "admin.access", x).statusCode()).isEqualTo(204);
			assertThat(grants(r)).isEmpty();
			assertThat(rows(admin.id())).containsExactly("role.revoke_permission|" + r + "|admin.access board=" + x);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", x);
		}
	}

	@Test
	void 없는_게시판이나_없는_범위_부여의_빼기는_404_이고_role_denied_가_없다() throws Exception {
		UUID x = board("rv-none-x");
		try {
			Login admin = login("admin");
			UUID r = role(testRole());
			refused(revokePerm(admin.http(), r, "post.read", UUID.randomUUID()), 404, "그런 부여가 없습니다");
			refused(revokePerm(admin.http(), r, "board.manage", x), 404, "그런 부여가 없습니다");
			assertThat(rows(admin.id())).isEmpty();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", x);
		}
	}

	/**
	 * 2-A1 최종 검토 Minor 4: 사전 검사 뒤 INSERT 전에 게시판이 지워지면 FK 위반(23503)이다 — 500 이 아니라 404. 시험 전용 트리거가
	 * INSERT 직전에 게시판을 지워 그 상태를 결정적으로 만든다(트리거의 DELETE 는 실패한 문장과 함께 롤백되어 X 는 남는다).
	 */
	@Test
	void 부여_중에_게시판이_지워지면_500_이_아니라_404_이고_행이_없다() throws Exception {
		UUID x = board("rv-race-x");
		f.sql("CREATE FUNCTION rv_race_drop() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
				+ "DELETE FROM boards WHERE id = NEW.board_id; RETURN NEW; END $$");
		f.sql("CREATE TRIGGER rv_race BEFORE INSERT ON role_permissions FOR EACH ROW WHEN (NEW.board_id = '" + x
				+ "') EXECUTE FUNCTION rv_race_drop()");
		try {
			Login admin = login("admin");
			UUID r = role(testRole());
			refused(grantPerm(admin.http(), r, "post.read", x), 404, "없는 게시판입니다");
			assertThat(grants(r)).isEmpty();
			assertThat(rows(admin.id())).isEmpty();
		}
		finally {
			f.sql("DROP TRIGGER rv_race ON role_permissions");
			f.sql("DROP FUNCTION rv_race_drop()");
			f.sql("DELETE FROM boards WHERE id = ?", x);
		}
	}

	/** Review Focus 3: UUID 꼴이 아니면 Jackson 400(500 이 아니다), null 은 칸이 없을 때와 같은 전역 부여. */
	@Test
	void board_id_가_UUID_가_아니면_400_null_은_전역() throws Exception {
		Login admin = login("admin");
		UUID r = role(testRole());
		String path = "/api/admin/roles/" + r + "/permissions";
		assertThat(admin.http().post(path, "{\"permission\": \"post.read\", \"board_id\": \"x\"}").statusCode())
			.isEqualTo(400);
		assertThat(admin.http().post(path + "/revoke", "{\"permission\": \"post.read\", \"board_id\": \"x\"}").statusCode())
			.isEqualTo(400);
		assertThat(rows(admin.id())).isEmpty();
		assertThat(grants(r)).isEmpty();
		assertThat(admin.http().post(path, "{\"permission\": \"post.read\", \"board_id\": null}").statusCode())
			.isEqualTo(204);
		assertThat(grants(r)).containsExactly("post.read|");
		assertThat(rows(admin.id())).containsExactly("role.grant_permission|" + r + "|post.read");
	}

	// ---- A-403 ----

	@Test
	void 역할_목록은_운영자_200_편집자_403() throws Exception {
		assertThat(login("operator").http().get("/api/admin/roles").statusCode()).isEqualTo(200);
		assertThat(login("editor").http().get("/api/admin/roles").statusCode()).isEqualTo(403);
	}

	@Test
	void member_에_넣어_둔_관리_권한은_effective_false() throws Exception {
		UUID member = role("member");
		f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT ?, id FROM permissions WHERE key = 'log.view'",
				member);
		String other = testRole("admin.access", "log.view");
		try {
			JsonNode list = roles(login("operator").http());
			assertThat(roleIn(list, "member").get("permissions").toString())
				.isEqualTo("[{\"key\":\"log.view\",\"board_id\":null,\"board_name\":null,\"theme_key\":null,\"theme_screen\":null,\"effective\":false}]");
			assertThat(roleIn(list, other).get("permissions").toString())
				.isEqualTo("[{\"key\":\"admin.access\",\"board_id\":null,\"board_name\":null,\"theme_key\":null,\"theme_screen\":null,\"effective\":true},"
						+ "{\"key\":\"log.view\",\"board_id\":null,\"board_name\":null,\"theme_key\":null,\"theme_screen\":null,\"effective\":true}]");
		}
		finally {
			f.sql("DELETE FROM role_permissions WHERE role_id = ?", member);
		}
	}

	@Test
	void admin_은_permissions_가_비고_is_superuser_true() throws Exception {
		JsonNode list = roles(login("operator").http());
		JsonNode admin = roleIn(list, "admin");
		assertThat(admin.get("is_superuser").asBoolean()).isTrue();
		assertThat(admin.get("permissions")).isEmpty();
		assertThat(admin.get("is_builtin").asBoolean()).isTrue();
		assertThat(admin.get("is_assignable").asBoolean()).isTrue();
		assertThat(admin.get("name").asString()).isEqualTo("관리자");
		assertThat(admin.get("description").asString()).isNotEmpty();
		assertThat(admin.get("id").asString()).isEqualTo(role("admin").toString());
		List<String> operatorPerms = new ArrayList<>();
		roleIn(list, "operator").get("permissions").forEach(p -> operatorPerms.add(p.get("key").asString()));
		assertThat(operatorPerms).containsExactlyInAnyOrder("admin.access", "settings.view", "settings.update", "log.view",
				"user.view", "role.view", "page.view", "page.create", "page.update", "page.delete", "page.publish",
				"menu.manage", "theme.view", "theme.activate", "theme.edit_content", "board.view", "board.manage", "post.read", "post.write",
				"post.moderate", "post.read_secret", "comment.write", "comment.moderate", "product.manage", "product.view",
				"payment.view", "order.update", "order.view", "order.cancel", "order.refund", "order.return");
		List<String> editorPerms = new ArrayList<>();
		roleIn(list, "editor").get("permissions").forEach(p -> editorPerms.add(p.get("key").asString()));
		assertThat(editorPerms).doesNotContain("theme.view", "theme.activate", "theme.upload");
		JsonNode anonymous = roleIn(list, "anonymous");
		assertThat(anonymous.get("is_superuser").asBoolean()).isFalse();
		assertThat(anonymous.get("is_assignable").asBoolean()).isFalse();
		List<String> keys = new ArrayList<>();
		list.get("roles").forEach(r -> keys.add(r.get("key").asString()));
		assertThat(keys).isSorted().contains("admin", "anonymous", "editor", "member", "operator");
		// A-404 가 고를 권한 목록은 코드의 권한 전부, 키 순
		List<String> perms = new ArrayList<>();
		list.get("permissions").forEach(p -> perms.add(p.get("key").asString()));
		assertThat(perms).isSorted().hasSize(dev.ondolithj.auth.Permission.values().length);
		assertThat(list.at("/permissions/0/description").asString()).isNotEmpty();
	}

	@Test
	void 역할의_visitor_only_와_권한의_visitor() throws Exception {
		JsonNode list = roles(login("operator").http());
		for (JsonNode r : list.get("roles")) {
			String key = r.get("key").asString();
			assertThat(r.get("visitor_only").isBoolean()).as(key).isTrue();
			assertThat(r.get("visitor_only").asBoolean()).as(key).isEqualTo(key.equals("anonymous") || key.equals("member"));
		}
		// 방문자 권한은 post.read·post.write·comment.write 셋뿐이다(D15 R9, Phase 2 스펙 1.5)
		assertThat(list.get("permissions")).hasSize(dev.ondolithj.auth.Permission.values().length);
		List<String> visitors = new ArrayList<>();
		for (JsonNode p : list.get("permissions")) {
			assertThat(p.get("visitor").isBoolean()).as(p.toString()).isTrue();
			if (p.get("visitor").asBoolean()) {
				visitors.add(p.get("key").asString());
			}
		}
		assertThat(visitors).containsExactly("comment.write", "post.read", "post.write");
		// 게시판 범위로 줄 수 있는 권한은 여섯이다(원문 D15 2.4, Phase 2 스펙 1.5)
		List<String> scoped = new ArrayList<>();
		for (JsonNode p : list.get("permissions")) {
			assertThat(p.get("scoped").isBoolean()).as(p.toString()).isTrue();
			if (p.get("scoped").asBoolean()) {
				scoped.add(p.get("key").asString());
			}
		}
		assertThat(scoped).containsExactly("comment.moderate", "comment.write", "post.moderate", "post.read",
				"post.read_secret", "post.write");
	}

	@Test
	void 질의_수는_역할과_부여_수와_관계없이_같다() throws Exception {
		TestHttp http = login("operator").http();
		long before = calls();
		roles(http);
		long few = calls() - before;
		String r = testRole("admin.access", "log.view");
		UUID x = board("calls-x");
		try {
			grantOn(r, "post.read", "calls-x");
			before = calls();
			roles(http);
			long many = calls() - before;
			// 인증(ActorQuery) 하나 + 목록 셋(역할+부여 집계, 권한 목록, 게시판 목록)
			assertThat(few).isEqualTo(4);
			assertThat(many).isEqualTo(4);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", x);
		}
	}

	@Test
	void P2A_7_범위_조정_행만_가진_역할을_전역으로_갖지_않은_요청자가_주면_403_r2_이고_A403_에는_범위_줄이다() throws Exception {
		UUID x = board("p2a7-x");
		try {
			String scoped = testRole();
			grantOn(scoped, "post.moderate", "p2a7-x");
			// 요청자가 같은 게시판의 범위 post.moderate 를 가져도 R2 는 요청자의 전역 보유만 센다(BQ13 (다))
			String holder = testRole("admin.access", "role.assign");
			grantOn(holder, "post.moderate", "p2a7-x");
			Login p = login(holder);
			UUID t = f.user(email());
			refused(grantRole(p.http(), t, role(scoped)), 403, "보유하지 않은 권한이 포함된 역할입니다");
			assertThat(rows(p.id())).containsExactly("user.denied|" + t + "|user.grant_role " + scoped + " r2");
			assertThat(roleKeys(t)).isEmpty();
			// 목록은 (키, 게시판)이고 R2 셈은 키다(스펙 12절 2)
			assertThat(roleIn(roles(login("operator").http()), scoped).get("permissions").toString()).isEqualTo(
					"[{\"key\":\"post.moderate\",\"board_id\":\"" + x + "\",\"board_name\":\"시험\",\"theme_key\":null,\"theme_screen\":null,\"effective\":true}]");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", x);
		}
	}

	@Test
	void P2A_9_부여_없는_역할도_permissions_는_빈_배열() throws Exception {
		String empty = testRole();
		JsonNode perms = roleIn(roles(login("operator").http()), empty).get("permissions");
		assertThat(perms.isArray()).isTrue();
		assertThat(perms).isEmpty();
	}

	/** Review Focus 4(서버): 같은 키의 전역 줄과 범위 줄은 따로 나오고, 전역이 먼저, 범위는 게시판 이름 순. */
	@Test
	void 같은_키의_전역과_범위_부여는_두_줄이고_전역이_먼저() throws Exception {
		UUID na = UUID.fromString(strings("INSERT INTO boards (slug, name) VALUES ('rf4-na', '나') RETURNING id::text").getFirst());
		UUID ga = UUID.fromString(strings("INSERT INTO boards (slug, name) VALUES ('rf4-ga', '가') RETURNING id::text").getFirst());
		try {
			String r = testRole("post.read");
			grantOn(r, "post.read", "rf4-na");
			grantOn(r, "post.read", "rf4-ga");
			JsonNode list = roles(login("operator").http());
			String grant = "{\"key\":\"post.read\",\"board_id\":%s,\"board_name\":%s,\"theme_key\":null,\"theme_screen\":null,\"effective\":true}";
			assertThat(roleIn(list, r).get("permissions").toString()).isEqualTo("[" + grant.formatted("null", "null") + ","
					+ grant.formatted("\"" + ga + "\"", "\"가\"") + "," + grant.formatted("\"" + na + "\"", "\"나\"") + "]");
			// A-404 게시판 고르기용 목록: 이름 순, {id, name, slug} — 이름은 유일하지 않아 주소로 가른다(2-A1 최종 검토 Minor 3)
			assertThat(list.get("boards").toString()).isEqualTo("[{\"id\":\"" + ga + "\",\"name\":\"가\",\"slug\":\"rf4-ga\"},"
					+ "{\"id\":\"" + na + "\",\"name\":\"나\",\"slug\":\"rf4-na\"}]");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", na, ga);
		}
	}

	@Test
	void 생성_재인증_부여_흐름_뒤_작업_로그에_비밀번호_세션_토큰이_없다() throws Exception {
		Login admin = login("admin");
		String to = email();
		HttpResponse<String> created;
		String link;
		// 생성은 링크 방식이다(1-E 스펙 6.9) — 받은 메일의 토큰·링크가 비밀 목록에 든다
		try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script())) {
			f.mail(smtp.port());
			created = admin.http().post("/api/admin/users",
					json.writeValueAsString(java.util.Map.of("email", to, "display_name", "새 사용자")));
			assertThat(created.statusCode()).isEqualTo(201);
			f.drainMail();
			link = smtp.await(to, Duration.ofSeconds(10)).firstLink();
		}
		UUID t = UUID.fromString(json.readTree(created.body()).get("id").asString());
		f.reauthAt(admin.http(), null);
		assertThat(admin.http().post("/api/admin/reauth", "{\"password\": \"" + AuthFixture.PASSWORD + "\"}").statusCode())
			.isEqualTo(204);
		assertThat(grantRole(admin.http(), t, role("editor")).statusCode()).isEqualTo(204);
		String cookie = admin.http().cookie("SESSION");
		List<String> secrets = List.of(link, link.substring(link.indexOf('#') + 1), AuthFixture.PASSWORD, cookie,
				new String(Base64.getDecoder().decode(cookie), StandardCharsets.UTF_8), admin.http().xsrf());
		List<String> logged = strings("SELECT row_to_json(l)::text FROM operation_logs l "
				+ "WHERE actor_user_id IN (?, ?) OR target_id IN (?, ?)", admin.id(), t, admin.id().toString(), t.toString());
		assertThat(logged).hasSizeGreaterThanOrEqualTo(3); // 로그인·생성·부여
		for (String row : logged) {
			for (String secret : secrets) {
				assertThat(secret).isNotBlank();
				assertThat(row).doesNotContain(secret);
			}
		}
	}

	// ---- 활성화 R2 의 대상 쪽(Phase 2 스펙 1.3, 검토 반영 3) ----

	/** 역할 key 에 게시판 slug 범위로 권한을 준다(SQL — 게시판을 지우면 CASCADE 로 간다). */
	static void grantOn(String role, String perm, String board) throws SQLException {
		f.sql("INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT r.id, p.id, b.id "
				+ "FROM roles r, permissions p, boards b WHERE r.key = ? AND p.key = ? AND b.slug = ?", role, perm, board);
	}

	static HttpResponse<String> activate(TestHttp http, Object id) throws Exception {
		return http.post("/api/admin/users/" + id + "/activate", "");
	}

	@Test
	void P2A_8_범위_조정_행만_가진_역할의_비활성_계정은_전역으로_갖지_않은_요청자가_못_연다() throws Exception {
		f.sql("INSERT INTO boards (slug, name) VALUES ('p2a8-x', '시험')");
		try {
			String scoped = testRole();
			grantOn(scoped, "post.moderate", "p2a8-x");
			UUID t = f.user(email(), scoped);
			f.sql("UPDATE users SET is_active = false WHERE id = ?", t);
			Login p = login(testRole("admin.access", "user.update"));
			refused(activate(p.http(), t), 403, "권한이 없습니다");
			assertThat(rows(p.id())).containsExactly("user.denied|" + t + "|user.activate r2");
			assertThat(active(t)).isFalse();
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug = 'p2a8-x'");
		}
	}

	/** 공개 프리셋의 anonymous·member 범위 행(방문자 부여)은 대상 쪽에 세지 않는다 — 세면 아무 회원도 다시 열지 못한다. 500 도 아니다(P2A-9). */
	@Test
	void P2A_8_공개_프리셋의_member_범위_행이_있어도_역할_없는_비활성_회원은_다시_연다() throws Exception {
		f.sql("INSERT INTO boards (slug, name) VALUES ('p2a8-public', '시험')");
		try {
			grantOn("anonymous", "post.read", "p2a8-public");
			for (String perm : List.of("post.read", "post.write", "comment.write")) {
				grantOn("member", perm, "p2a8-public");
			}
			for (String perm : List.of("post.moderate", "comment.moderate")) {
				grantOn("operator", perm, "p2a8-public");
			}
			UUID t = f.user(email());
			f.sql("UPDATE users SET is_active = false WHERE id = ?", t);
			Login p = login(testRole("admin.access", "user.update"));
			assertThat(activate(p.http(), t).statusCode()).isEqualTo(204);
			assertThat(active(t)).isTrue();
			assertThat(rows(p.id())).containsExactly("user.activate|" + t + "|");
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug = 'p2a8-public'");
		}
	}

	// ---- 검사 순서(스펙 6절) ----

	@Test
	void 창이_닫히면_입력_오류와_R_거절보다_재인증이_먼저이고_기록하지_않는다() throws Exception {
		Login admin = login("admin");
		f.reauthAt(admin.http(), null);
		TestHttp h = admin.http();
		List<HttpResponse<String>> rs = List.of(grantRole(h, admin.id(), role("editor")),
				revokeRole(h, admin.id(), role("admin")), h.post("/api/admin/users/" + admin.id() + "/roles", "{}"),
				grantPerm(h, role("editor"), "ghost.key-9f2a"), grantPerm(h, role("admin"), "log.view"),
				h.post("/api/admin/roles/" + role("editor") + "/permissions/revoke", "{}"),
				// 게시판 범위 검사(Phase 2)도 재인증 뒤다
				grantPerm(h, role("editor"), "post.read", UUID.randomUUID()),
				revokePerm(h, role("editor"), "board.manage", UUID.randomUUID()));
		for (HttpResponse<String> r : rs) {
			assertThat(r.statusCode()).as("%s", r.uri()).isEqualTo(403);
			assertThat(r.body()).as("%s", r.uri()).contains(URN);
		}
		assertThat(rows(admin.id())).isEmpty();
	}

	@Test
	void A_405_는_줄_수_없는_역할_R1_R3_순서() throws Exception {
		Login p = login(testRole("admin.access", "role.assign"));
		// 줄 수 없는 역할 422 가 R1 보다 먼저(남기지 않음)
		fieldError(grantRole(p.http(), p.id(), role("anonymous")), "role_id", "줄 수 없는 역할입니다");
		// R1 이 R3 보다 먼저
		refused(grantRole(p.http(), p.id(), role("admin")), 403, "자기 계정의 역할은 변경할 수 없습니다");
		assertThat(rows(p.id())).containsExactly("user.denied|" + p.id() + "|user.grant_role admin r1");
	}

	@Test
	void A_404_는_모르는_키_R5_R9_R4_순서() throws Exception {
		Login p = login(testRole("admin.access", "role.manage"));
		UUID admin = role("admin");
		UUID member = role("member");
		// 모르는 키가 R5 보다, R5 가 R4 보다, R9 가 R4 보다 먼저
		fieldError(grantPerm(p.http(), admin, "ghost.key-9f2a"), "permission", "알 수 없는 권한입니다");
		refused(grantPerm(p.http(), admin, "user.update"), 403, "이 역할의 권한은 변경할 수 없습니다");
		fieldError(grantPerm(p.http(), member, "user.update"), "permission", "모두가 갖는 역할에는 방문자 권한만 줄 수 있습니다");
		assertThat(rows(p.id())).containsExactly("role.denied|" + admin + "|role.grant_permission unknown_permission",
				"role.denied|" + admin + "|role.grant_permission user.update r5",
				"role.denied|" + member + "|role.grant_permission user.update r9");
	}
}
