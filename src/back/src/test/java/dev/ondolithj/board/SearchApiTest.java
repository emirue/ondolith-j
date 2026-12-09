package dev.ondolithj.board;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 게시판 안 q·통합 검색(Phase 2 스펙 7.2·7.3, P2F-2·3·4·8). 게시판은 SQL(공개 프리셋 행), 글도 SQL 로 넣는다. 시험이 만든 게시판은 finally
 * 에서 지운다(글은 CASCADE). 질의 수를 세려고 pg_stat_statements 를 올린다. 다른 클래스가 도우미를 쓸 때는 자기 픽스처를 넘긴다.
 */
class SearchApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static final List<String> PUBLIC = CommentsModApiTest.PUBLIC;

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		f.start(false);
		f.sql("CREATE EXTENSION pg_stat_statements");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	record Login(UUID id, TestHttp http) {
	}

	static Login login(String... roles) throws Exception {
		String email = "search" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = f.user(email, roles);
		return new Login(id, f.loginAs(email));
	}

	static UUID writer() throws SQLException {
		return f.user("search" + SEQ.incrementAndGet() + "@ondolith.test");
	}

	static UUID uuid(AuthFixture fx, String sql, Object... params) throws SQLException {
		try (Connection c = fx.db(); PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			try (ResultSet r = s.executeQuery()) {
				assertThat(r.next()).as(sql).isTrue();
				return r.getObject(1, UUID.class);
			}
		}
	}

	/** SQL 게시판과 범위 행(「역할 키 권한 키」 글자). */
	static UUID board(AuthFixture fx, String slug, List<String> rows) throws SQLException {
		UUID id = uuid(fx, "INSERT INTO boards (slug, name) VALUES (?, '시험') RETURNING id", slug);
		for (String row : rows) {
			String[] rk = row.split(" ");
			uuid(fx, "INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT r.id, p.id, ? FROM roles r, permissions p "
					+ "WHERE r.key = ? AND p.key = ? RETURNING id", id, rk[0], rk[1]);
		}
		return id;
	}

	static UUID board(String slug, List<String> rows) throws SQLException {
		return board(f, slug, rows);
	}

	/** SQL 글. body_html 은 평문을 p 로 감싼 것이다. */
	static UUID post(AuthFixture fx, UUID board, UUID author, String title, String body, String status, boolean secret)
			throws SQLException {
		return uuid(fx, "INSERT INTO posts (board_id, author_id, title, body, body_html, status, is_secret) "
				+ "VALUES (?, ?, ?, ?, '<p>' || ? || '</p>', ?, ?) RETURNING id", board, author, title, body, body, status, secret);
	}

	static UUID post(UUID board, UUID author, String title, String body, String status, boolean secret) throws SQLException {
		return post(f, board, author, title, body, status, secret);
	}

	/** 앱이 보낸 질의 중 like 에 맞는 것의 수(이 시험의 통계 질의는 뺀다). */
	static long reads(AuthFixture fx, String like) throws SQLException {
		try (Connection c = fx.db();
				PreparedStatement s = c.prepareStatement("SELECT coalesce(sum(calls), 0) FROM pg_stat_statements "
						+ "WHERE query ILIKE ? AND query NOT ILIKE '%pg_stat_statements%'")) {
			s.setString(1, like);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getLong(1);
			}
		}
	}

	static JsonNode ok(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(200);
		return json.readTree(r.body());
	}

	static List<String> ids(JsonNode list) {
		List<String> out = new ArrayList<>();
		list.get("items").forEach(i -> out.add(i.get("id").asString()));
		return out;
	}

	/** 404 몸에서 경로가 든 instance 만 뺀 것. */
	static ObjectNode noBoard(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(404);
		ObjectNode body = (ObjectNode) json.readTree(r.body());
		assertThat(body.get("detail").asString()).isEqualTo("게시판을 찾을 수 없습니다");
		body.remove("instance");
		return body;
	}

	static HttpResponse<String> list(TestHttp http, String slug, String query) throws Exception {
		return http.get("/api/boards/" + slug + "/posts" + query);
	}

	static void ago(UUID post, int minutes) throws SQLException {
		f.sql("UPDATE posts SET created_at = now() - ? * interval '1 minute' WHERE id = ?", minutes, post);
	}

	// ---- 게시판 안 q(스펙 7.2·7.3, 해석 4) ----

	@Test
	void 게시판_안_q_는_정렬_키를_그대로_쓰고_고정_글이_먼저이며_capped_가_거짓이다() throws Exception {
		UUID b = board("sr-sort", PUBLIC);
		try {
			UUID w = writer();
			UUID na = post(b, w, "나 검색낱말", "본문", "published", false);
			UUID ga = post(b, w, "가 검색낱말", "본문", "published", false);
			UUID pinned = post(b, w, "다 검색낱말", "본문", "published", false);
			UUID other = post(b, w, "라 다른 글", "본문", "published", false);
			ago(na, 1);
			ago(ga, 3);
			ago(pinned, 5);
			ago(other, 2);
			f.sql("UPDATE posts SET is_pinned = true WHERE id = ?", pinned);
			JsonNode latest = ok(list(f.http(), "sr-sort", "?q=%EA%B2%80%EC%83%89%EB%82%B1%EB%A7%90"));
			assertThat(ids(latest)).containsExactly(pinned.toString(), na.toString(), ga.toString());
			assertThat(latest.get("total").asLong()).isEqualTo(3);
			assertThat(latest.path("capped").asBoolean()).isFalse();
			assertThat(latest.path("capped").isBoolean()).isTrue();
			JsonNode title = ok(list(f.http(), "sr-sort", "?q=%EA%B2%80%EC%83%89%EB%82%B1%EB%A7%90&sort=title"));
			assertThat(ids(title)).containsExactly(pinned.toString(), ga.toString(), na.toString());
			// q 가 없으면 capped 는 거짓이고 건수에 상한이 없다
			JsonNode all = ok(list(f.http(), "sr-sort", ""));
			assertThat(all.get("total").asLong()).isEqualTo(4);
			assertThat(all.path("capped").asBoolean()).isFalse();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	@Test
	void P2F_3_게시판_안_q_는_연산자를_벗기고_낱말_없는_q_는_q_없음과_같다() throws Exception {
		UUID b = board("sr-ops", PUBLIC);
		try {
			UUID w = writer();
			UUID intro = post(b, w, "게시판을 소개합니다", "본문", "published", false);
			post(b, w, "다른 글", "본문", "published", false);
			// 「게시판」 = %EA%B2%8C%EC%8B%9C%ED%8C%90
			assertThat(ids(ok(list(f.http(), "sr-ops", "?q=%EA%B2%8C%EC%8B%9C%ED%8C%90")))).containsExactly(intro.toString());
			for (String q : List.of("a%20%26%20!b%20%7C%20c%3A*", "%27", "%5C", "%28")) {
				ok(list(f.http(), "sr-ops", "?q=" + q));
			}
			assertThat(ok(list(f.http(), "sr-ops", "?q=%21%21%21"))).isEqualTo(ok(list(f.http(), "sr-ops", "")));
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	@Test
	void P2F_4_맞는_글이_10001건이면_total_10000_capped_이고_마지막_쪽이_거기까지() throws Exception {
		UUID b = board("sr-cap", PUBLIC);
		try {
			UUID w = writer();
			f.sql("INSERT INTO posts (board_id, author_id, title, body, body_html) "
					+ "SELECT ?, ?, '상한낱말 ' || g, 'a', '<p>a</p>' FROM generate_series(1, 10001) g", b, w);
			String q = "?q=%EC%83%81%ED%95%9C%EB%82%B1%EB%A7%90";
			JsonNode first = ok(list(f.http(), "sr-cap", q));
			assertThat(first.get("total").asLong()).isEqualTo(10000);
			assertThat(first.path("capped").asBoolean()).isTrue();
			assertThat(first.get("last_page").asLong()).isEqualTo(500);
			JsonNode last = ok(list(f.http(), "sr-cap", q + "&page=999999"));
			assertThat(last.get("page").asLong()).isEqualTo(500);
			assertThat(last.get("items").size()).isEqualTo(20);
			f.sql("DELETE FROM posts WHERE id = (SELECT id FROM posts WHERE board_id = ? LIMIT 1)", b);
			JsonNode exact = ok(list(f.http(), "sr-cap", q));
			assertThat(exact.get("total").asLong()).isEqualTo(10000);
			assertThat(exact.path("capped").asBoolean()).isFalse();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 해석 15: 같은 낱말이 든 글 1개·30개에서 건수·쪽 두 문장이다. 게시판 문장(PER_PAGE)은 search_vector 를 담지 않는다. */
	@Test
	void 게시판_안_q_한_쪽의_질의_수는_결과_수와_무관하다_익명과_로그인_둘_다() throws Exception {
		UUID one = board("sr-q1", PUBLIC);
		UUID many = board("sr-q30", PUBLIC);
		try {
			UUID w = writer();
			post(one, w, "질의낱말 하나", "본문", "published", false);
			f.sql("INSERT INTO posts (board_id, author_id, title, body, body_html) "
					+ "SELECT ?, ?, '질의낱말 ' || g, 'a', '<p>a</p>' FROM generate_series(1, 30) g", many, w);
			Login member = login();
			for (TestHttp h : List.of(f.http(), member.http())) {
				for (String slug : List.of("sr-q1", "sr-q30")) {
					long before = reads(f, "%bd AS MATERIALIZED%search_vector%");
					JsonNode l = ok(list(h, slug, "?q=%EC%A7%88%EC%9D%98%EB%82%B1%EB%A7%90"));
					assertThat(l.get("items").size()).as(slug).isEqualTo(slug.equals("sr-q1") ? 1 : 20);
					assertThat(reads(f, "%bd AS MATERIALIZED%search_vector%") - before).as(slug).isEqualTo(2);
				}
			}
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", one, many);
		}
	}

	/** 해석 6: 읽을 수 없는 게시판의 q 는 PER_PAGE 질의가 먼저 404 다 — q 가 없을 때·없는 게시판과 같은 몸. */
	@Test
	void 읽을_수_없는_게시판의_q_는_q_없을_때와_같은_404() throws Exception {
		UUID b = board("sr-none", List.of());
		try {
			post(b, writer(), "x", "x", "published", false);
			ObjectNode missing = noBoard(list(f.http(), "sr-nope", "?q=x"));
			assertThat(noBoard(list(f.http(), "sr-none", "?q=x"))).isEqualTo(missing);
			assertThat(noBoard(list(f.http(), "sr-none", ""))).isEqualTo(missing);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}
}
