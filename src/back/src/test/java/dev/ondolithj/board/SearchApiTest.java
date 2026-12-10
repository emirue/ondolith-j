package dev.ondolithj.board;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

	static HttpResponse<String> search(TestHttp http, String query) throws Exception {
		return http.get("/api/search" + query);
	}

	/** 앱이 ActorQuery 를 보낸 횟수(BoardReadMatrixTest.actorQueries 와 같은 질의). */
	static long actorQueries() throws SQLException {
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT coalesce(sum(calls), 0) FROM pg_stat_statements "
						+ "WHERE query ILIKE '%FROM users u%' AND query ILIKE '%user_roles%' AND query NOT ILIKE '%pg_stat_statements%'");
				ResultSet r = s.executeQuery()) {
			r.next();
			return r.getLong(1);
		}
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
			// 통합 검색도 같은 상한(Task 2). 쪽 크기는 20 이다
			JsonNode all = ok(search(f.http(), q));
			assertThat(all.get("total").asLong()).isEqualTo(10000);
			assertThat(all.path("capped").asBoolean()).isTrue();
			assertThat(all.get("last_page").asLong()).isEqualTo(500);
			JsonNode allLast = ok(search(f.http(), q + "&page=999999"));
			assertThat(allLast.get("page").asLong()).isEqualTo(500);
			assertThat(allLast.get("items").size()).isEqualTo(20);
			f.sql("DELETE FROM posts WHERE id = (SELECT id FROM posts WHERE board_id = ? LIMIT 1)", b);
			JsonNode exact = ok(list(f.http(), "sr-cap", q));
			assertThat(exact.get("total").asLong()).isEqualTo(10000);
			assertThat(exact.path("capped").asBoolean()).isFalse();
			JsonNode allExact = ok(search(f.http(), q));
			assertThat(allExact.get("total").asLong()).isEqualTo(10000);
			assertThat(allExact.path("capped").asBoolean()).isFalse();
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

	// ---- 통합 검색 P-212(스펙 7.2·7.3, 해석 5·6·7) ----

	/** BQ2 (라)·R2-2: 비밀글 본문에만 있는 낱말은 결과·건수·요약 어디에서도 다른 사람에게 보이지 않는다. */
	@Test
	void P2F_2_비밀글_본문에만_있는_낱말은_작성자와_read_secret_보유자에게만_나오고_다른_사람의_건수는_0() throws Exception {
		UUID b = board("sr-secret", PUBLIC);
		String role = "sr_secret" + SEQ.incrementAndGet();
		f.sql("INSERT INTO roles (key, name) VALUES (?, '시험')", role);
		try {
			f.sql("INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT r.id, p.id, ? FROM roles r, permissions p "
					+ "WHERE r.key = ? AND p.key = 'post.read_secret'", b, role);
			Login w = login();
			UUID secret = post(b, w.id(), "감춘 제목", "앞말 비밀낱말 뒷말", "published", true);
			String q = "?q=%EB%B9%84%EB%B0%80%EB%82%B1%EB%A7%90";
			for (TestHttp h : List.of(w.http(), login(role).http())) {
				JsonNode r = ok(search(h, q));
				assertThat(ids(r)).containsExactly(secret.toString());
				assertThat(r.get("total").asLong()).isEqualTo(1);
			}
			for (TestHttp h : List.of(f.http(), login().http())) {
				HttpResponse<String> r = search(h, q);
				JsonNode l = ok(r);
				assertThat(l.get("items").size()).isZero();
				assertThat(l.get("total").asLong()).isZero();
				assertThat(r.body()).doesNotContain(secret.toString(), "감춘 제목", "앞말", "비밀낱말");
			}
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	@Test
	void P2F_3_연산자_따옴표_백슬래시_괄호는_오류_없이_낱말로만_찾고_게시판을이_게시판으로_찾힌다() throws Exception {
		UUID b = board("sr-all-ops", PUBLIC);
		try {
			UUID w = writer();
			UUID intro = post(b, w, "게시판을 소개합니다", "본문", "published", false);
			post(b, w, "다른 글", "본문", "published", false);
			assertThat(ids(ok(search(f.http(), "?q=%EA%B2%8C%EC%8B%9C%ED%8C%90")))).containsExactly(intro.toString());
			// 낱말이 있으면 연산자·따옴표·백슬래시·괄호는 구분자일 뿐이다
			for (String q : List.of("a%20%26%20!b%20%7C%20c%3A*", "%27x", "x%5C", "%28x")) {
				ok(search(f.http(), "?q=" + q));
			}
			// 낱말이 없으면(그것들만이면) 500 이 아니라 422 다(해석 5)
			for (String query : List.of("", "?q=", "?q=%21%21%21", "?q=%20%20", "?q=%27", "?q=%5C", "?q=%28")) {
				HttpResponse<String> r = search(f.http(), query);
				assertThat(r.statusCode()).as("%s %s", query, r.body()).isEqualTo(422);
				JsonNode body = json.readTree(r.body());
				List<String> names = new ArrayList<>();
				body.get("errors").properties().forEach(e -> names.add(e.getKey()));
				assertThat(names).as(query).containsExactly("q");
				assertThat(body.at("/errors/q").asString()).isEqualTo("검색어를 입력하세요");
			}
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/**
	 * 독립 최종 검토 I-1: 글에 그대로 있는 날짜·도메인·메일·전화번호·판 번호·결합 문자 낱말을 같은 글자와 그 접두로 찾는다. search_vector 를 만든
	 * PG 파서가 검색어도 가른다(Java 가 글자·숫자로 가르면 2026-12-10 이 2026 & 12 & 10 이 되어 글의 2026·-12·-10 과 맞지 않았다).
	 */
	@Test
	void 글에_있는_날짜_도메인_메일_전화번호_판_번호_결합_문자_낱말을_그대로와_접두로_찾는다() throws Exception {
		UUID b = board("sr-tokens", PUBLIC);
		try {
			UUID w = writer();
			Map<String, List<String>> cases = new LinkedHashMap<>();
			cases.put("2026-12-10", List.of("2026-12-10", "2026-12"));
			cases.put("node.js", List.of("node.js", "node."));
			cases.put("a@b.ondolith.test", List.of("a@b.ondolith.test"));
			cases.put("010-1234-5678", List.of("010-1234-5678", "010-1234"));
			cases.put("1.2.3", List.of("1.2.3", "1.2"));
			cases.put("हिन्दी", List.of("हिन्दी"));
			Map<String, UUID> posts = new LinkedHashMap<>();
			boolean inTitle = true;
			for (String token : cases.keySet()) {
				posts.put(token, inTitle ? post(b, w, "모임 " + token, "연락 바람", "published", false)
						: post(b, w, "모임 안내", "연락 " + token + " 바람", "published", false));
				inTitle = !inTitle;
			}
			List<String> wrong = new ArrayList<>();
			for (var e : cases.entrySet()) {
				List<String> want = List.of(posts.get(e.getKey()).toString());
				for (String q : e.getValue()) {
					String enc = "?q=" + URLEncoder.encode(q, StandardCharsets.UTF_8);
					List<String> all = ids(ok(search(f.http(), enc)));
					List<String> in = ids(ok(list(f.http(), "sr-tokens", enc)));
					if (!all.equals(want) || !in.equals(want)) {
						wrong.add(q + " 통합 " + all.size() + " 게시판 " + in.size());
					}
				}
			}
			assertThat(wrong).isEmpty();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 해석 15: 결과 1개·30개에서 건수·쪽 두 문장이다. 익명은 ActorQuery 를 부르지 않고 로그인은 세션 복원의 한 번이다. */
	@Test
	void P2F_8_통합_검색_한_쪽의_질의_수는_결과_수와_무관하다_익명과_로그인_둘_다() throws Exception {
		UUID b = board("sr-all-q", PUBLIC);
		try {
			UUID w = writer();
			post(b, w, "하나낱말", "본문", "published", false);
			f.sql("INSERT INTO posts (board_id, author_id, title, body, body_html) "
					+ "SELECT ?, ?, '서른낱말 ' || g, 'a', '<p>a</p>' FROM generate_series(1, 30) g", b, w);
			Login member = login();
			for (TestHttp h : List.of(f.http(), member.http())) {
				long logged = h == member.http() ? 1 : 0;
				for (String[] c : List.of(new String[] { "%ED%95%98%EB%82%98%EB%82%B1%EB%A7%90", "1" },
						new String[] { "%EC%84%9C%EB%A5%B8%EB%82%B1%EB%A7%90", "20" })) {
					long before = reads(f, "%bd AS MATERIALIZED%search_vector%");
					long actor = actorQueries();
					JsonNode l = ok(search(h, "?q=" + c[0]));
					assertThat(l.get("items").size()).isEqualTo(Integer.parseInt(c[1]));
					assertThat(reads(f, "%bd AS MATERIALIZED%search_vector%") - before).as("%s %s", c[1], logged).isEqualTo(2);
					assertThat(actorQueries() - actor).as("%s %s", c[1], logged).isEqualTo(logged);
				}
			}
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	@Test
	void 통합_검색은_최신순이고_요약은_평문_앞_150자이며_응답에_이메일이_없다() throws Exception {
		UUID a = board("sr-all-a", PUBLIC);
		UUID b = board("sr-all-b", PUBLIC);
		UUID c = board("sr-all-c", PUBLIC);
		try {
			Login w = login();
			f.sql("UPDATE users SET display_name = '글쓴이' WHERE id = ?", w.id());
			UUID gone = writer();
			String longBody = "최신낱말 " + "가".repeat(195);
			UUID first = post(a, w.id(), "가 최신낱말", longBody, "published", false);
			UUID pinned = post(b, w.id(), "나 최신낱말", "본문", "published", false);
			UUID orphan = post(c, gone, "다 최신낱말", "본문", "published", false);
			ago(first, 1);
			ago(pinned, 2);
			ago(orphan, 3);
			f.sql("UPDATE posts SET is_pinned = true WHERE id = ?", pinned);
			f.sql("DELETE FROM users WHERE id = ?", gone);
			HttpResponse<String> r = search(f.http(), "?q=%EC%B5%9C%EC%8B%A0%EB%82%B1%EB%A7%90");
			JsonNode l = ok(r);
			assertThat(ids(l)).containsExactly(first.toString(), pinned.toString(), orphan.toString());
			List<String> names = new ArrayList<>();
			l.properties().forEach(e -> names.add(e.getKey()));
			assertThat(names).containsExactly("items", "total", "capped", "page", "last_page");
			JsonNode top = l.get("items").get(0);
			List<String> item = new ArrayList<>();
			top.properties().forEach(e -> item.add(e.getKey()));
			assertThat(item).containsExactly("board_slug", "board_name", "id", "title", "snippet", "author_name", "created_at");
			assertThat(top.get("board_slug").asString()).isEqualTo("sr-all-a");
			assertThat(top.get("board_name").asString()).isEqualTo("시험");
			assertThat(top.get("snippet").asString()).isEqualTo(longBody.substring(0, 150));
			assertThat(top.get("author_name").asString()).isEqualTo("글쓴이");
			assertThat(l.get("items").get(2).get("author_name").isNull()).isTrue();
			assertThat(l.get("total").asLong()).isEqualTo(3);
			assertThat(l.get("page").asLong()).isEqualTo(1);
			assertThat(l.get("last_page").asLong()).isEqualTo(1);
			assertThat(r.body()).doesNotContain("@ondolith.test", "email");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?, ?)", a, b, c);
		}
	}

	/**
	 * Review Focus 2: 원시 질의 문자열 그대로 보낸다(URI 를 만들지 않는 머리만 요청 — %ZZ 는 java.net.URI 가 받지 않는다). 어느 것도 500 이
	 * 아니다. 올바른 UTF-8 인 것은 통합 검색 200·422, 게시판 목록 200 이다. 깨진 퍼센트 인코딩·UTF-8 은 Tomcat 11 이 처리기의 매개변수 읽기에서
	 * 던지는 예외라 ApiErrors 가 400 으로 바꾼다(그 전에는 2-B 목록부터 500 이었다).
	 */
	@Test
	void q_의_경계_입력은_500_이_아니다() throws Exception {
		UUID b = board("sr-edge", PUBLIC);
		try {
			post(b, writer(), "경계 글", "본문", "published", false);
			List<String> valid = List.of("%00", "x%00y", "%E2%80%8B", "%C2%B2%C2%BD%E2%85%AB%E2%91%A0", "%EF%BC%A1%EF%BC%A2%EF%BC%A3",
					"e%CC%81", "%F0%A0%80%80".repeat(60),
					String.join("%20", List.of("w1", "w2", "w3", "w4", "w5", "w6", "w7", "w8", "w9", "w10", "w11")),
					"abcd+".repeat(1000));
			List<String> broken = List.of("%E0%A4", "%ED%A0%80", "%ZZ");
			TestHttp h = f.http();
			List<String> wrong = new ArrayList<>();
			for (String q : valid) {
				int all = h.headersOnly("GET", "/api/search?q=" + q);
				int in = h.headersOnly("GET", "/api/boards/sr-edge/posts?q=" + q);
				if (all != 200 && all != 422 || in != 200) {
					wrong.add(q.substring(0, Math.min(q.length(), 30)) + " " + all + " " + in);
				}
			}
			for (String q : broken) {
				int all = h.headersOnly("GET", "/api/search?q=" + q);
				int in = h.headersOnly("GET", "/api/boards/sr-edge/posts?q=" + q);
				if (all != 400 || in != 400) {
					wrong.add(q + " " + all + " " + in);
				}
			}
			assertThat(wrong).isEmpty();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** Review Focus 3·해석 7: 검색 문장 넷이 생성 열 술어를 담고 to_tsvector 를 다시 계산하지 않는다(GIN 을 쓸 수 있는 꼴). */
	@Test
	void 검색_술어는_생성_열_search_vector_를_쓴다() {
		List<String> sqls = new ArrayList<>(List.of(SearchController.COUNT, SearchController.PAGE, PostsController.COUNT_Q));
		for (PostsController.Sort s : PostsController.Sort.values()) {
			sqls.add(s.searched);
		}
		assertThat(sqls).hasSize(6).allSatisfy(sql -> assertThat(sql).contains(SearchTerms.MATCH).doesNotContain("to_tsvector("));
	}
}
