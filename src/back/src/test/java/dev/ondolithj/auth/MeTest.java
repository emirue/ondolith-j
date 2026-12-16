package dev.ondolithj.auth;

import static dev.ondolithj.auth.AuthFixture.PASSWORD;
import static dev.ondolithj.auth.AuthFixture.loginBody;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** GET /api/me — 화면 표시용 로그인 상태(1-A 스펙 6절). 보안 판정은 서버가 한다. */
class MeTest {

	static AuthFixture f;

	static final JsonMapper json = JsonMapper.builder().build();

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().start(false);
		f.user("admin@ondolith.test", "admin");
		f.user("member@ondolith.test");
		f.user("operator@ondolith.test", "operator");
		f.user("editor@ondolith.test", "editor");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	static JsonNode me(TestHttp http) throws Exception {
		var r = http.get("/api/me");
		assertThat(r.statusCode()).isEqualTo(200);
		return json.readTree(r.body());
	}

	static TestHttp as(String email) throws Exception {
		TestHttp http = f.http();
		assertThat(http.post("/api/auth/login", loginBody(email, PASSWORD)).statusCode()).isEqualTo(204);
		return http;
	}

	/** 역할 key 에 게시판 slug 범위로 권한을 준다(SQL — 게시판을 지우면 CASCADE 로 간다). */
	static void grantOn(String role, String perm, String board) throws SQLException {
		f.sql("INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT r.id, p.id, b.id "
				+ "FROM roles r, permissions p, boards b WHERE r.key = ? AND p.key = ? AND b.slug = ?", role, perm, board);
	}

	/** 그 계정의 세션이 만드는 authority(SessionContextRepository.token). */
	static Set<String> authorities(UUID id) {
		return SessionContextRepository.token(f.ctx.getBean(ActorQuery.class).load(id, Instant.now().plusSeconds(60)).orElseThrow())
			.getAuthorities().stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
	}

	/** BQ13·BQ15: authority 는 전역 부여만, /api/me 의 can 은 전역 또는 어느 게시판에서든. superuser 는 둘 다 전부다. */
	@Test
	void P2A_2_범위_부여만_가진_사용자는_authority_에_없고_me_의_can_은_참이다() throws Exception {
		f.sql("INSERT INTO boards (slug, name) VALUES ('me-p2a2', '시험')");
		f.sql("INSERT INTO roles (key, name) VALUES ('me_p2a2', '시험')");
		try {
			grantOn("me_p2a2", "post.read", "me-p2a2");
			UUID id = f.user("p2a2@ondolith.test", "me_p2a2");
			TestHttp http = as("p2a2@ondolith.test");
			assertThat(me(http).at("/can/post.read").asBoolean(false)).isTrue();
			assertThat(authorities(id)).doesNotContain("POST_READ").isEmpty();
			// Review Focus 5: SQL 로 넣은 범위 불가 키의 범위 행도 관리자 경로를 열지 않는다(API 는 422 로 막는다)
			grantOn("me_p2a2", "admin.access", "me-p2a2");
			assertThat(http.get("/api/admin").statusCode()).isEqualTo(403);
			assertThat(authorities(id)).isEmpty();
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug = 'me-p2a2'");
		}
		UUID admin = f.user("p2a2-admin@ondolith.test", "admin");
		JsonNode can = me(as("p2a2-admin@ondolith.test")).get("can");
		assertThat(can.propertyNames()).hasSize(38);
		can.propertyNames().forEach(k -> assertThat(can.get(k).asBoolean(false)).as(k).isTrue());
		assertThat(authorities(admin)).isEqualTo(Arrays.stream(Permission.values()).map(Enum::name).collect(Collectors.toSet()))
			.hasSize(38);
	}

	/** 스펙 1.3: 공개 프리셋 게시판이 있으면 역할 없는 회원의 JOIN 행은 모두 범위 행이다 — 집계가 NULL 이 되면 그 회원의 모든 요청이 500 이다. */
	@Test
	void P2A_9_공개_프리셋_행만_있어도_역할_없는_회원의_로그인과_me_가_200_이고_authority_는_비었다() throws Exception {
		f.sql("INSERT INTO boards (slug, name) VALUES ('me-p2a9', '시험')");
		try {
			grantOn("anonymous", "post.read", "me-p2a9");
			for (String p : List.of("post.read", "post.write", "comment.write")) {
				grantOn("member", p, "me-p2a9");
			}
			for (String p : List.of("post.moderate", "comment.moderate")) {
				grantOn("operator", p, "me-p2a9");
			}
			UUID id = f.user("p2a9@ondolith.test");
			TestHttp http = as("p2a9@ondolith.test");
			JsonNode can = me(http).get("can");
			assertThat(can.get("post.read").asBoolean(false)).isTrue();
			assertThat(can.get("post.read_secret").asBoolean(true)).isFalse();
			assertThat(f.ctx.getBean(ActorQuery.class).load(id, Instant.now().plusSeconds(60)).orElseThrow().permissions())
				.isEmpty();
			assertThat(http.get("/api/boards/me-p2a9").statusCode()).isEqualTo(200);
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug = 'me-p2a9'");
		}
	}

	@Test
	void 익명은_user_가_null_이고_권한이_모두_false_이며_세션을_만들지_않는다() throws Exception {
		f.sql("DELETE FROM spring_session");
		JsonNode me = me(f.http());
		assertThat(me.get("user").isNull()).isTrue();
		assertThat(me.at("/can/admin.access").asBoolean(true)).isFalse();
		assertThat(f.sessions()).isZero();
	}

	@Test
	void 관리자는_이메일과_권한이_보인다() throws Exception {
		JsonNode me = me(as("admin@ondolith.test"));
		assertThat(me.at("/user/email").asString()).isEqualTo("admin@ondolith.test");
		assertThat(me.at("/user").has("display_name")).isTrue();
		assertThat(me.at("/can/admin.access").asBoolean()).isTrue();
	}

	@Test
	void 회원은_관리자_권한이_false_이다() throws Exception {
		assertThat(me(as("member@ondolith.test")).at("/can/admin.access").asBoolean(true)).isFalse();
	}

	@Test
	void 운영자는_보기_권한_여섯과_페이지_다섯이_true_바꾸는_여섯은_false() throws Exception {
		JsonNode can = me(as("operator@ondolith.test")).get("can");
		for (String key : new String[] { "admin.access", "settings.view", "settings.update", "log.view", "user.view",
				"role.view", "page.view", "page.create", "page.update", "page.delete", "page.publish", "menu.manage", "theme.view", "theme.activate" }) {
			assertThat(can.get(key).asBoolean(false)).as(key).isTrue();
		}
		for (String key : new String[] { "user.create", "user.update", "role.assign", "role.manage", "theme.upload",
				"user.reset_password" }) {
			assertThat(can.get(key).asBoolean(true)).as(key).isFalse();
		}
	}

	@Test
	void can_의_키가_권한_열이다() throws Exception {
		assertThat(me(f.http()).get("can").propertyNames()).containsExactlyInAnyOrder("admin.access", "settings.view",
				"settings.update", "log.view", "user.view", "user.create", "user.update", "role.view", "role.assign",
				"role.manage", "page.view", "page.create", "page.update", "page.delete", "page.publish", "menu.manage", "theme.view",
				"theme.activate", "theme.upload", "theme.edit_content", "user.reset_password", "user.delete", "board.view", "board.manage", "post.read", "post.write",
				"post.moderate", "post.read_secret", "comment.write", "comment.moderate", "product.manage", "product.view",
				"payment.view", "order.update", "order.view", "order.cancel", "order.refund", "order.return");
	}

	@Test
	void 편집자는_admin_access_와_페이지_다섯과_게시판_일곱이_true_이다() throws Exception {
		JsonNode can = me(as("editor@ondolith.test")).get("can");
		for (String key : new String[] { "admin.access", "page.view", "page.create", "page.update", "page.delete",
				"page.publish", "board.view", "post.read", "post.write", "post.moderate", "post.read_secret", "comment.write",
				"comment.moderate" }) {
			assertThat(can.get(key).asBoolean(false)).as(key).isTrue();
		}
		for (String key : new String[] { "settings.view", "settings.update", "log.view", "user.view", "user.create",
				"user.update", "role.view", "role.assign", "role.manage", "menu.manage", "theme.view", "theme.activate", "theme.upload",
				"user.reset_password", "board.manage" }) {
			assertThat(can.get(key).asBoolean(true)).as(key).isFalse();
		}
	}
}
