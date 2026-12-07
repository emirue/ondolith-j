package dev.ondolithj.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.auth.BoardAccess;
import dev.ondolithj.auth.Permission;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 게시판 읽기 술어(Phase 2 스펙 1.2·1.6). 공개 정의 API 는 읽을 수 있는 요청자에게만 200 이고, 없음·못 읽음·형식이 틀린 슬러그는 같은 404 다.
 * 시험이 SQL 로 넣은 게시판·부여 행은 그 시험의 finally 에서 지운다(게시판을 지우면 범위 행은 CASCADE).
 */
class BoardReadMatrixTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 질의 수를 세려고 pg_stat_statements 를 올린다(SiteThemeApiTest 와 같다)
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		f.start(false);
		f.sql("CREATE EXTENSION pg_stat_statements");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	static UUID uuid(String sql, Object... params) throws SQLException {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			try (ResultSet r = s.executeQuery()) {
				assertThat(r.next()).as(sql).isTrue();
				return r.getObject(1, UUID.class);
			}
		}
	}

	static UUID board(String slug) throws SQLException {
		return uuid("INSERT INTO boards (slug, name) VALUES (?, '시험') RETURNING id", slug);
	}

	/** 역할 key 에 권한을 준다. board 가 null 이면 전역. 행이 하나 들어가야 한다. */
	static void grant(String role, String perm, UUID board) throws SQLException {
		uuid("INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT r.id, p.id, ?::uuid FROM roles r, permissions p "
				+ "WHERE r.key = ? AND p.key = ? RETURNING id", board, role, perm);
	}

	/** 원문 D15 2.4 「프리셋의 정확한 구성」의 공개·회원전용 행. */
	static void publicPreset(UUID board) throws SQLException {
		grant("anonymous", "post.read", board);
		membersPreset(board);
	}

	static void membersPreset(UUID board) throws SQLException {
		for (String p : List.of("post.read", "post.write", "comment.write")) {
			grant("member", p, board);
		}
		for (String p : List.of("post.moderate", "comment.moderate")) {
			grant("operator", p, board);
		}
	}

	static void role(String key) throws SQLException {
		f.sql("INSERT INTO roles (key, name) VALUES (?, '시험')", key);
	}

	/** 역할 key 의 부여 행을 모두 지운다(시험 역할은 user_roles 가 RESTRICT 라 역할은 남긴다). */
	static void dropGrants(String role) throws SQLException {
		f.sql("DELETE FROM role_permissions WHERE role_id = (SELECT id FROM roles WHERE key = ?)", role);
	}

	static UUID user(String... roles) throws SQLException {
		return f.user("board" + SEQ.incrementAndGet() + "@ondolith.test", roles);
	}

	static TestHttp login(String... roles) throws Exception {
		String email = "board" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, roles);
		return f.loginAs(email);
	}

	static HttpResponse<String> get(TestHttp http, String slug) throws Exception {
		return http.get("/api/boards/" + slug);
	}

	/** 404 몸에서 경로가 든 instance 만 뺀 것. 없는 게시판·못 읽는 게시판·형식이 틀린 슬러그가 같아야 한다. */
	static ObjectNode notFound(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(404);
		ObjectNode body = (ObjectNode) json.readTree(r.body());
		assertThat(body.get("detail").asString()).isEqualTo("게시판을 찾을 수 없습니다");
		body.remove("instance");
		return body;
	}

	static void ok(HttpResponse<String> r, String slug) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(200);
		assertThat(json.readTree(r.body()).get("slug").asString()).isEqualTo(slug);
	}

	/** 앱이 boards 를 읽은 횟수(이 시험의 통계 질의는 뺀다). */
	static long boardReads() throws SQLException {
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT coalesce(sum(calls), 0) FROM pg_stat_statements "
						+ "WHERE query ILIKE '%FROM boards%' AND query NOT ILIKE '%pg_stat_statements%'");
				ResultSet r = s.executeQuery()) {
			r.next();
			return r.getLong(1);
		}
	}

	/** 조각을 그대로 돌린다: 머리 CTE(uid·superuser) + canOn(p, b.id). */
	static boolean can(Permission p, UUID uid, boolean su, String slug) {
		return f.ctx.getBean(JdbcClient.class)
			.sql(BoardAccess.ACTOR + " SELECT " + BoardAccess.canOn(p, "b.id") + " FROM boards b CROSS JOIN actor a WHERE b.slug = ?")
			.params(uid, su, slug).query(Boolean.class).single();
	}

	/** 원문 W2-12: 범위 부여는 그 게시판만 연다. 같은 키를 전역으로 주면 다른 게시판도 열린다. */
	@Test
	void P2A_1_게시판_A_범위_부여로는_B_가_404_이고_전역으로_주면_B_도_200() throws Exception {
		UUID a = board("w12-a");
		board("w12-b");
		role("w12_probe");
		try {
			grant("w12_probe", "post.read", a);
			TestHttp holder = login("w12_probe");
			TestHttp plain = login();
			ok(get(holder, "w12-a"), "w12-a");
			ObjectNode missing = notFound(get(holder, "w12-nope"));
			assertThat(notFound(get(holder, "w12-b"))).isEqualTo(missing);
			assertThat(notFound(get(plain, "w12-a"))).isEqualTo(missing);
			assertThat(notFound(get(plain, "w12-b"))).isEqualTo(missing);
			grant("w12_probe", "post.read", null);
			ok(get(holder, "w12-b"), "w12-b");
			assertThat(notFound(get(plain, "w12-b"))).isEqualTo(missing);
		}
		finally {
			dropGrants("w12_probe");
			f.sql("DELETE FROM boards WHERE slug IN ('w12-a', 'w12-b')");
		}
	}

	/** 허용 방향(Review Focus 3): 프리셋의 anonymous·member 부여가 R9 를 지나 실제로 읽힌다. */
	@Test
	void P2A_5_공개_프리셋은_익명과_회원이_회원전용은_회원만_읽는다() throws Exception {
		publicPreset(board("p5-public"));
		membersPreset(board("p5-members"));
		try {
			TestHttp anonymous = f.http();
			TestHttp member = login();
			ok(get(anonymous, "p5-public"), "p5-public");
			notFound(get(anonymous, "p5-members"));
			ok(get(member, "p5-public"), "p5-public");
			ok(get(member, "p5-members"), "p5-members");
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug IN ('p5-public', 'p5-members')");
		}
	}

	/** Review Focus 2: 형식이 틀린 슬러그는 DB 에 가지 않고, 없는 게시판과 같은 몸의 404 다. */
	@Test
	void 형식이_틀린_슬러그는_DB_에_가지_않고_없는_게시판과_같은_404() throws Exception {
		TestHttp http = f.http();
		long before = boardReads();
		ObjectNode missing = notFound(get(http, "mx-nope"));
		assertThat(boardReads() - before).isEqualTo(1);
		before = boardReads();
		for (String bad : List.of("MX-Public", "a".repeat(65), "a_b", "-a")) {
			assertThat(notFound(get(http, bad))).as(bad).isEqualTo(missing);
		}
		assertThat(boardReads() - before).isZero();
	}

	/** 해석 12: 정의 API 는 방문자 키 post.read 만 묻는다. 그래서 R9·익명 갈래·superuser 는 조각을 직접 돌려 본다. */
	@Test
	void canOn_조각을_직접_돌리면_R9_범위_superuser_가_맞다() throws Exception {
		UUID x = board("canon-x");
		board("canon-y");
		role("canon_probe");
		UUID member = user();
		UUID holder = user("canon_probe");
		try {
			// R9: 모두가 갖는 역할의 비방문자 부여는 효력이 없다
			grant("member", "post.moderate", x);
			grant("anonymous", "post.read_secret", x);
			assertThat(can(Permission.POST_MODERATE, member, false, "canon-x")).isFalse();
			assertThat(can(Permission.POST_READ_SECRET, null, false, "canon-x")).isFalse();
			// member 의 방문자 부여는 로그인 요청자에게만
			grant("member", "post.write", x);
			assertThat(can(Permission.POST_WRITE, member, false, "canon-x")).isTrue();
			assertThat(can(Permission.POST_WRITE, null, false, "canon-x")).isFalse();
			// 범위 부여는 그 게시판만, 전역은 모든 게시판
			grant("canon_probe", "post.moderate", x);
			assertThat(can(Permission.POST_MODERATE, holder, false, "canon-x")).isTrue();
			assertThat(can(Permission.POST_MODERATE, holder, false, "canon-y")).isFalse();
			f.sql("UPDATE role_permissions SET board_id = NULL WHERE role_id = (SELECT id FROM roles WHERE key = 'canon_probe')");
			assertThat(can(Permission.POST_MODERATE, holder, false, "canon-x")).isTrue();
			assertThat(can(Permission.POST_MODERATE, holder, false, "canon-y")).isTrue();
			// superuser 는 부여 없는 게시판도
			assertThat(can(Permission.POST_READ_SECRET, member, false, "canon-y")).isFalse();
			assertThat(can(Permission.POST_READ_SECRET, member, true, "canon-y")).isTrue();
		}
		finally {
			dropGrants("canon_probe");
			f.sql("DELETE FROM boards WHERE slug IN ('canon-x', 'canon-y')");
		}
		assertThatThrownBy(() -> BoardAccess.canOn(Permission.ADMIN_ACCESS, "b.id"))
			.isInstanceOf(IllegalArgumentException.class);
	}
}
