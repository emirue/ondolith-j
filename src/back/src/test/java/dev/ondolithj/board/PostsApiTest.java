package dev.ondolithj.board;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.auth.BoardAccess;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.shared.Seal;
import fixture.turnstile.FakeTurnstile;
import java.io.InputStream;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 공개 글 읽기 — 목록·보기(Phase 2 스펙 3.3·3.4, P2B-1·2·9·10). 시험이 SQL 로 넣은 게시판은 그 시험의 finally 에서 지운다(글·범위 행은
 * CASCADE). 계정은 시험마다 새로 만든다(공유 계정의 이름·역할을 바꾸면 다른 시험과 얽힌다).
 */
class PostsApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static AuthFixture f;

	/** 원문 D15 2.4 「프리셋의 정확한 구성」의 공개·회원전용 행(역할 키 권한 키). */
	static final List<String> PUBLIC = List.of("anonymous post.read", "member post.read", "member post.write",
			"member comment.write", "operator post.moderate", "operator comment.moderate");

	static final List<String> MEMBERS = List.of("member post.read", "member post.write", "member comment.write",
			"operator post.moderate", "operator comment.moderate");

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 질의 수를 세려고 pg_stat_statements 를 올린다(BoardsApiTest 와 같다)
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		f.start(false);
		f.sql("CREATE EXTENSION pg_stat_statements");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	record Login(UUID id, String email, TestHttp http) {
	}

	static Login login(String... roles) throws Exception {
		String email = "posts" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = f.user(email, roles);
		return new Login(id, email, f.loginAs(email));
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

	/** SQL 게시판과 범위 행(「역할 키 권한 키」 글자). */
	static UUID board(String slug, List<String> rows) throws SQLException {
		UUID id = uuid("INSERT INTO boards (slug, name) VALUES (?, '시험') RETURNING id", slug);
		for (String row : rows) {
			String[] rk = row.split(" ");
			grant(rk[0], rk[1], id);
		}
		return id;
	}

	static void grant(String role, String perm, UUID board) throws SQLException {
		uuid("INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT r.id, p.id, ? FROM roles r, permissions p "
				+ "WHERE r.key = ? AND p.key = ? RETURNING id", board, role, perm);
	}

	/** SQL 글. cols 가 body·body_html·status·is_secret·is_pinned·view_count·created_at·custom_fields 를 바꾼다(열 이름은 시험의 글자). */
	static UUID post(UUID board, UUID author, String title, Map<String, Object> cols) throws SQLException {
		Map<String, Object> all = new LinkedHashMap<>(Map.of("body", "a", "body_html", "<p>a</p>"));
		all.putAll(cols);
		List<Object> params = new ArrayList<>();
		params.add(board);
		params.add(author);
		params.add(title);
		params.addAll(all.values());
		// custom_fields 는 JSON 글자로 받아 jsonb 로 바꾼다
		return uuid("INSERT INTO posts (board_id, author_id, title, " + String.join(", ", all.keySet()) + ") VALUES (?, ?::uuid, ?, "
				+ String.join(", ", all.keySet().stream().map(k -> k.equals("custom_fields") ? "?::jsonb" : "?").toList())
				+ ") RETURNING id", params.toArray());
	}

	static UUID post(UUID board, UUID author, String title) throws SQLException {
		return post(board, author, title, Map.of());
	}

	static HttpResponse<String> list(TestHttp http, String slug, String query) throws Exception {
		return http.get("/api/boards/" + slug + "/posts" + query);
	}

	static HttpResponse<String> view(TestHttp http, String slug, Object id) throws Exception {
		return http.get("/api/boards/" + slug + "/posts/" + id);
	}

	static JsonNode ok(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(200);
		return json.readTree(r.body());
	}

	/** 404 몸에서 경로가 든 instance 만 뺀 것. */
	static ObjectNode notFound(HttpResponse<String> r, String detail) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(404);
		ObjectNode body = (ObjectNode) json.readTree(r.body());
		assertThat(body.get("detail").asString()).isEqualTo(detail);
		body.remove("instance");
		return body;
	}

	static ObjectNode noPost(HttpResponse<String> r) {
		return notFound(r, "글을 찾을 수 없습니다");
	}

	static ObjectNode noBoard(HttpResponse<String> r) {
		return notFound(r, "게시판을 찾을 수 없습니다");
	}

	static List<String> names(JsonNode node) {
		List<String> out = new ArrayList<>();
		node.properties().forEach(e -> out.add(e.getKey()));
		return out;
	}

	static List<String> titles(JsonNode list) {
		List<String> out = new ArrayList<>();
		list.get("items").forEach(i -> out.add(i.get("title").asString()));
		return out;
	}

	static List<String> ids(JsonNode list) {
		List<String> out = new ArrayList<>();
		list.get("items").forEach(i -> out.add(i.get("id").asString()));
		return out;
	}

	/** 앱이 보낸 질의 중 like 에 맞는 것의 수(이 시험의 통계 질의는 뺀다). */
	static long reads(String like) throws SQLException {
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT coalesce(sum(calls), 0) FROM pg_stat_statements "
						+ "WHERE query ILIKE ? AND query NOT ILIKE '%pg_stat_statements%'")) {
			s.setString(1, like);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getLong(1);
			}
		}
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

	static OffsetDateTime ago(int minutes) {
		return OffsetDateTime.now().minusMinutes(minutes);
	}

	// ---- 목록 ----

	@Test
	void 목록은_발행된_글만_고정_글이_먼저이고_칸이_정확하다() throws Exception {
		UUID b = board("ps-list", PUBLIC);
		try {
			Login w = login();
			f.sql("UPDATE users SET display_name = '글쓴이 W' WHERE id = ?", w.id());
			post(b, w.id(), "가", Map.of("created_at", ago(3)));
			UUID pinned = post(b, w.id(), "나", Map.of("created_at", ago(4), "is_pinned", true));
			post(b, w.id(), "다", Map.of("created_at", ago(1), "status", "hidden"));
			post(b, w.id(), "라", Map.of("created_at", ago(2)));
			JsonNode l = ok(list(f.http(), "ps-list", ""));
			assertThat(names(l)).containsExactly("items", "total", "capped", "page", "last_page");
			assertThat(titles(l)).containsExactly("나", "라", "가");
			assertThat(l.get("total").asLong()).isEqualTo(3);
			assertThat(l.get("page").asLong()).isEqualTo(1);
			assertThat(l.get("last_page").asLong()).isEqualTo(1);
			JsonNode first = l.get("items").get(0);
			// 본문·검색 벡터·이메일이 없다(원문 86 7.12)
			assertThat(names(first)).containsExactly("id", "title", "author_name", "created_at", "view_count", "pinned", "secret",
					"fields", "comment_count", "cover", "has_attachments");
			assertThat(first.get("id").asString()).isEqualTo(pinned.toString());
			assertThat(first.get("author_name").asString()).isEqualTo("글쓴이 W");
			assertThat(first.get("pinned").asBoolean()).isTrue();
			assertThat(first.get("secret").asBoolean()).isFalse();
			assertThat(first.get("view_count").asInt()).isZero();
			assertThat(OffsetDateTime.parse(first.get("created_at").asString())).isBefore(OffsetDateTime.now());
			assertThat(l.get("items").get(1).get("pinned").asBoolean()).isFalse();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** BQ2 (라): 목록·건수·단건이 같은 공개 모드 조각을 쓴다. 앞 요청자의 판정이 뒤 요청자에게 남지 않는다. */
	@Test
	void 숨긴_글과_남의_비밀글은_목록_건수_보기에_없고_작성자와_read_secret_보유자에게는_있다() throws Exception {
		UUID b = board("ps-sec", PUBLIC);
		String role = "ps_secret" + SEQ.incrementAndGet();
		f.sql("INSERT INTO roles (key, name) VALUES (?, '시험')", role);
		try {
			Login w = login();
			UUID pub = post(b, w.id(), "발행");
			UUID hid = post(b, w.id(), "숨김", Map.of("status", "hidden"));
			UUID sec = post(b, w.id(), "비밀", Map.of("is_secret", true));
			grant(role, "post.read_secret", b);
			TestHttp anonymous = f.http();
			Login member = login();
			Login holder = login(role);
			Login admin = login("admin");
			ObjectNode missing = noPost(view(anonymous, "ps-sec", UUID.randomUUID()));
			for (TestHttp h : List.of(anonymous, member.http())) {
				JsonNode l = ok(list(h, "ps-sec", ""));
				assertThat(ids(l)).containsExactly(pub.toString());
				assertThat(l.get("total").asLong()).isEqualTo(1);
				ok(view(h, "ps-sec", pub));
				assertThat(noPost(view(h, "ps-sec", hid))).isEqualTo(missing);
				assertThat(noPost(view(h, "ps-sec", sec))).isEqualTo(missing);
			}
			for (TestHttp h : List.of(w.http(), holder.http(), admin.http())) {
				JsonNode l = ok(list(h, "ps-sec", ""));
				assertThat(ids(l)).containsExactlyInAnyOrder(pub.toString(), sec.toString());
				assertThat(l.get("total").asLong()).isEqualTo(2);
				assertThat(ok(view(h, "ps-sec", sec)).get("secret").asBoolean()).isTrue();
				// superuser·작성자도 공개 모드에서는 숨긴 글을 보지 않는다(관리 화면 몫)
				assertThat(noPost(view(h, "ps-sec", hid))).isEqualTo(missing);
			}
			// 넓게 읽는 요청자 뒤에 다시 익명 — 건수·목록이 앞 판정을 물려받지 않는다
			JsonNode again = ok(list(anonymous, "ps-sec", ""));
			assertThat(again.get("total").asLong()).isEqualTo(1);
			assertThat(ids(again)).containsExactly(pub.toString());
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** NFR-105: 목록 질의는 게시판·건수·쪽 셋(모두 bd CTE 로 시작)이고 글 수와 무관하다. 로그인 요청자는 세션 복원의 ActorQuery 하나가 더해진다. */
	@Test
	void P2B_1_목록_한_쪽의_질의_수는_글_1개와_30개에서_같다_익명과_로그인_둘_다() throws Exception {
		UUID one = board("ps-q1", PUBLIC);
		UUID many = board("ps-q30", PUBLIC);
		try {
			Login w = login();
			post(one, w.id(), "하나");
			f.sql("INSERT INTO posts (board_id, author_id, title, body, body_html, is_pinned) "
					+ "SELECT ?, ?, '시험 글 ' || g, 'a', '<p>a</p>', g <= 3 FROM generate_series(1, 30) g", many, w.id());
			Login member = login();
			for (TestHttp h : List.of(f.http(), member.http())) {
				long logged = h == member.http() ? 1 : 0;
				for (String slug : List.of("ps-q1", "ps-q30")) {
					long before = reads("%bd AS MATERIALIZED%");
					long actor = actorQueries();
					JsonNode l = ok(list(h, slug, ""));
					assertThat(l.get("items").size()).as(slug).isEqualTo(slug.equals("ps-q1") ? 1 : 20);
					assertThat(reads("%bd AS MATERIALIZED%") - before).as("%s %s", slug, logged).isEqualTo(3);
					assertThat(actorQueries() - actor).as("%s %s", slug, logged).isEqualTo(logged);
				}
			}
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", one, many);
		}
	}

	/** SQL 댓글. deleted 면 툼스톤(본문 '', V16 CHECK)이다. */
	static UUID comment(UUID post, UUID parent, UUID author, boolean deleted) throws SQLException {
		return uuid("INSERT INTO comments (post_id, parent_id, author_id, body, deleted_at) "
				+ "VALUES (?, ?::uuid, ?, ?, CASE WHEN ? THEN now() END) RETURNING id", post, parent, author, deleted ? "" : "댓글",
				deleted);
	}

	/**
	 * P2D-8(2-D 계획 해석 25): 댓글 수 열은 쪽 질의의 부질의라 목록의 문장 수가 P2B_1·P2C_8 과 같고, 댓글을 세는 문장은 쪽 질의 하나다. 댓글
	 * 목록은 댓글 수와 무관하게 bd 로 시작하는 한 문장이다(글 확인과 댓글 읽기를 나누지 않는다). 로그인 요청자는 세션 복원의 ActorQuery 하나가 더해진다.
	 */
	@Test
	void P2D_8_댓글_수_열을_더해도_목록_질의_수가_같고_댓글_목록은_댓글_수와_무관하게_한_문장이다_익명과_로그인_둘_다() throws Exception {
		UUID one = board("ps-dq1", PUBLIC);
		UUID many = board("ps-dq30", PUBLIC);
		try {
			Login w = login();
			UUID single = post(one, w.id(), "하나");
			comment(single, null, w.id(), false);
			f.sql("INSERT INTO posts (board_id, author_id, title, body, body_html) "
					+ "SELECT ?, ?, '시험 글 ' || g, 'a', '<p>a</p>' FROM generate_series(1, 29) g", many, w.id());
			UUID busy = post(many, w.id(), "댓글 많은 글");
			// 툼스톤 하나 + 그 답글·최상위가 섞인 스물아홉
			UUID dead = comment(busy, null, w.id(), true);
			for (int i = 0; i < 29; i++) {
				comment(busy, i % 2 == 0 ? dead : null, w.id(), false);
			}
			Login member = login();
			for (TestHttp h : List.of(f.http(), member.http())) {
				long logged = h == member.http() ? 1 : 0;
				for (String slug : List.of("ps-dq1", "ps-dq30")) {
					long before = reads("%bd AS MATERIALIZED%");
					long page = reads("%bd AS MATERIALIZED%board_fields%");
					long counted = reads("%bd AS MATERIALIZED%FROM comments%");
					long actor = actorQueries();
					JsonNode l = ok(list(h, slug, ""));
					assertThat(l.get("items").size()).as(slug).isEqualTo(slug.equals("ps-dq1") ? 1 : 20);
					assertThat(reads("%bd AS MATERIALIZED%") - before).as("%s %s", slug, logged).isEqualTo(3);
					assertThat(reads("%bd AS MATERIALIZED%board_fields%") - page).as("%s %s", slug, logged).isEqualTo(1);
					assertThat(reads("%bd AS MATERIALIZED%FROM comments%") - counted).as("%s %s", slug, logged).isEqualTo(1);
					assertThat(actorQueries() - actor).as("%s %s", slug, logged).isEqualTo(logged);
				}
				for (Object[] c : List.of(new Object[] { "ps-dq1", single, 1 }, new Object[] { "ps-dq30", busy, 30 })) {
					long before = reads("%bd AS MATERIALIZED%");
					long joined = reads("%bd AS MATERIALIZED%JOIN comments%");
					long actor = actorQueries();
					JsonNode l = ok(h.get("/api/boards/" + c[0] + "/posts/" + c[1] + "/comments"));
					assertThat(l.get("items").size()).as("%s", c[0]).isEqualTo(c[2]);
					assertThat(reads("%bd AS MATERIALIZED%") - before).as("%s %s", c[0], logged).isEqualTo(1);
					assertThat(reads("%bd AS MATERIALIZED%JOIN comments%") - joined).as("%s %s", c[0], logged).isEqualTo(1);
					assertThat(actorQueries() - actor).as("%s %s", c[0], logged).isEqualTo(logged);
				}
			}
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", one, many);
		}
	}

	/** 스펙 5.4: 목록의 댓글 수는 툼스톤을 세지 않는다(툼스톤 아래 답글은 센다). 댓글이 없으면 0 이다. */
	@Test
	void 목록의_comment_count_는_툼스톤을_세지_않는다() throws Exception {
		UUID b = board("ps-cc", PUBLIC);
		try {
			Login w = login();
			UUID p = post(b, w.id(), "글", Map.of("created_at", ago(1)));
			post(b, w.id(), "빈 글", Map.of("created_at", ago(2)));
			UUID dead = comment(p, null, w.id(), true);
			comment(p, dead, w.id(), false);
			comment(p, null, w.id(), false);
			JsonNode items = ok(list(f.http(), "ps-cc", "")).get("items");
			assertThat(titles(ok(list(f.http(), "ps-cc", "")))).containsExactly("글", "빈 글");
			assertThat(items.get(0).get("comment_count").asLong()).isEqualTo(2);
			assertThat(items.get(1).get("comment_count").isNumber()).isTrue();
			assertThat(items.get(1).get("comment_count").asLong()).isZero();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 쪽 2 개·글 넷(고정 하나). 정렬마다 고정 글 뒤의 순서가 다르다. */
	static UUID sortBoard(String slug) throws Exception {
		UUID b = board(slug, PUBLIC);
		f.sql("UPDATE boards SET per_page = 2 WHERE id = ?", b);
		UUID w = f.user("posts" + SEQ.incrementAndGet() + "@ondolith.test");
		post(b, w, "다", Map.of("created_at", ago(1), "view_count", 5));
		post(b, w, "가", Map.of("created_at", ago(2), "view_count", 1));
		post(b, w, "나", Map.of("created_at", ago(3), "view_count", 9));
		post(b, w, "하", Map.of("created_at", ago(4), "view_count", 0, "is_pinned", true));
		return b;
	}

	static List<String> allPages(String slug, String sort) throws Exception {
		List<String> out = new ArrayList<>();
		for (int p = 1; p <= 2; p++) {
			JsonNode l = ok(list(f.http(), slug, "?sort=" + sort + "&page=" + p));
			assertThat(l.get("page").asLong()).isEqualTo(p);
			assertThat(l.get("last_page").asLong()).isEqualTo(2);
			out.addAll(titles(l));
		}
		return out;
	}

	@Test
	void P2B_2_정렬은_허용_목록이고_밖이면_최신순이며_쪽은_고쳐_받는다() throws Exception {
		UUID b = sortBoard("ps-sort");
		try {
			assertThat(allPages("ps-sort", "latest")).containsExactly("하", "다", "가", "나");
			assertThat(allPages("ps-sort", "views")).containsExactly("하", "나", "다", "가");
			assertThat(allPages("ps-sort", "title")).containsExactly("하", "가", "나", "다");
			// 허용 목록 밖(SQL 조각처럼 보이는 값 포함)은 최신순 200
			for (String bad : List.of("created_at;drop", "VIEWS", "p.title", "")) {
				String q = "?sort=" + URLEncoder.encode(bad, StandardCharsets.UTF_8);
				assertThat(titles(ok(list(f.http(), "ps-sort", q)))).as(bad).containsExactly("하", "다");
			}
			assertThat(titles(ok(list(f.http(), "ps-sort", "")))).containsExactly("하", "다");
			for (String first : List.of("0", "abc")) {
				JsonNode l = ok(list(f.http(), "ps-sort", "?page=" + first));
				assertThat(l.get("page").asLong()).as(first).isEqualTo(1);
				assertThat(titles(l)).as(first).containsExactly("하", "다");
			}
			JsonNode last = ok(list(f.http(), "ps-sort", "?page=999999999"));
			assertThat(last.get("page").asLong()).isEqualTo(2);
			assertThat(titles(last)).containsExactly("가", "나");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** Review Focus 3: 형 변환이 받아 줄 꼴(+2·전각 ２)도 1쪽이다. 쪽 2 개라 2 로 읽으면 갈린다. 아주 긴 수는 마지막 쪽. */
	@Test
	void 쪽_꼴_변형은_1쪽_또는_마지막_쪽이고_200() throws Exception {
		UUID b = sortBoard("ps-page");
		try {
			for (String odd : List.of("+2", " 2", "1e3", "２", "-1", "1.5", "", "0x2")) {
				JsonNode l = ok(list(f.http(), "ps-page", "?page=" + URLEncoder.encode(odd, StandardCharsets.UTF_8)));
				assertThat(l.get("page").asLong()).as("[%s]", odd).isEqualTo(1);
				assertThat(titles(l)).as("[%s]", odd).containsExactly("하", "다");
			}
			for (String big : List.of("2".repeat(25), "9".repeat(19), "2")) {
				JsonNode l = ok(list(f.http(), "ps-page", "?page=" + big));
				assertThat(l.get("page").asLong()).as(big).isEqualTo(2);
				assertThat(titles(l)).as(big).containsExactly("가", "나");
			}
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	// ---- 보기 ----

	@Test
	void 보기는_정화된_본문과_정확한_칸을_내보내고_DB_에_넣은_옛_HTML_도_정화된다() throws Exception {
		UUID b = board("ps-view", PUBLIC);
		try {
			Login w = login();
			UUID id = post(b, w.id(), "보기", Map.of("body_html", "<p onclick=\"x\">a</p><script>alert(1)</script>"));
			JsonNode v = ok(view(f.http(), "ps-view", id));
			assertThat(names(v)).containsExactly("id", "title", "body_html", "author_name", "created_at", "updated_at", "view_count",
					"pinned", "secret", "custom_fields", "attachments", "can");
			assertThat(names(v.get("can"))).containsExactly("edit");
			assertThat(v.get("body_html").asString()).isEqualTo("<p>a</p>");
			assertThat(v.get("id").asString()).isEqualTo(id.toString());
			assertThat(v.get("title").asString()).isEqualTo("보기");
			assertThat(v.get("secret").asBoolean()).isFalse();
			assertThat(v.get("pinned").asBoolean()).isFalse();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/**
	 * 스펙 1.2 주소 묶음: 글의 게시판이 주소의 게시판이 아니면 없는 글과 같은 404 다(superuser 도). 못 읽는 게시판·없는 게시판도 같은 몸이라
	 * 존재가 갈리지 않는다 — 읽기 경로에는 403 이 없다.
	 */
	@Test
	void 보기는_다른_게시판_슬러그와_옮긴_글의_옛_슬러그에서_없는_글과_같은_404() throws Exception {
		UUID a = board("ps-a", PUBLIC);
		UUID b = board("ps-b", MEMBERS);
		try {
			Login w = login();
			UUID id = post(a, w.id(), "옮길 글");
			UUID inB = post(b, w.id(), "회원 글");
			Login member = login();
			Login admin = login("admin");
			TestHttp anonymous = f.http();
			ObjectNode missing = noPost(view(member.http(), "ps-a", UUID.randomUUID()));
			for (TestHttp h : List.of(member.http(), admin.http())) {
				ok(view(h, "ps-a", id));
				ok(view(h, "ps-b", inB));
				assertThat(noPost(view(h, "ps-b", id))).isEqualTo(missing);
				assertThat(noPost(view(h, "ps-a", inB))).isEqualTo(missing);
			}
			// 못 읽는 게시판의 글·없는 게시판·형식이 틀린 슬러그도 없는 글과 같다
			assertThat(noPost(view(anonymous, "ps-b", inB))).isEqualTo(missing);
			assertThat(noPost(view(anonymous, "ps-nope", inB))).isEqualTo(missing);
			assertThat(noPost(view(anonymous, "PS-B", inB))).isEqualTo(missing);
			assertThat(view(anonymous, "ps-a", "x").statusCode()).isEqualTo(404);
			// 목록도 못 읽는 게시판은 없는 게시판과 같다
			ObjectNode noList = noBoard(list(anonymous, "ps-nope", ""));
			assertThat(noBoard(list(anonymous, "ps-b", ""))).isEqualTo(noList);
			assertThat(noBoard(list(anonymous, "PS-B", ""))).isEqualTo(noList);
			assertThat(noBoard(list(anonymous, "a".repeat(65), ""))).isEqualTo(noList);
			// 옮긴 글(A-307 이동과 같은 결과)은 옛 슬러그에서 없다
			f.sql("UPDATE posts SET board_id = ? WHERE id = ?", b, id);
			for (TestHttp h : List.of(member.http(), admin.http())) {
				assertThat(noPost(view(h, "ps-a", id))).isEqualTo(missing);
				assertThat(ok(view(h, "ps-b", id)).get("id").asString()).isEqualTo(id.toString());
			}
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", a, b);
		}
	}

	@Test
	void P2B_9_표시_이름이_빈_글쓴이와_지워진_글쓴이는_author_name_null_이고_응답에_이메일이_없다() throws Exception {
		UUID b = board("ps-p9", PUBLIC);
		try {
			// 이 시험 전용 계정 — 표시 이름은 기본값 ''
			String email = "posts-p9-" + SEQ.incrementAndGet() + "@ondolith.test";
			UUID blank = f.user(email);
			UUID mine = post(b, blank, "빈 이름");
			UUID gone = post(b, null, "지워진 글쓴이");
			HttpResponse<String> l = list(f.http(), "ps-p9", "");
			for (JsonNode item : ok(l).get("items")) {
				assertThat(item.get("author_name").isNull()).as("%s", item).isTrue();
			}
			assertThat(ok(l).get("items").size()).isEqualTo(2);
			assertThat(l.body()).doesNotContain(email);
			for (UUID id : List.of(mine, gone)) {
				HttpResponse<String> v = view(f.http(), "ps-p9", id);
				assertThat(ok(v).get("author_name").isNull()).as("%s", id).isTrue();
				assertThat(v.body()).doesNotContain(email);
			}
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	@Test
	void can_edit_은_작성자만이고_superuser_도_거짓() throws Exception {
		UUID b = board("ps-edit", PUBLIC);
		try {
			Login w = login();
			UUID id = post(b, w.id(), "내 글");
			assertThat(ok(view(w.http(), "ps-edit", id)).at("/can/edit").asBoolean()).isTrue();
			for (TestHttp h : List.of(f.http(), login().http(), login("admin").http(), login("editor").http())) {
				assertThat(ok(view(h, "ps-edit", id)).at("/can/edit").asBoolean()).isFalse();
			}
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/**
	 * P2B-7 의 일부: 조회수는 쿠키로 세지 않는다. 체인은 토큰 쿠키 없는 요청에 XSRF-TOKEN 을 심으므로(모든 경로 공통, MediaApiTest 와 같다)
	 * 토큰 쿠키를 먼저 받아 둔 뒤 본다. 처음 온 요청에도 세션 쿠키는 없다.
	 */
	@Test
	void 목록과_보기_응답에_Set_Cookie_가_없다() throws Exception {
		UUID b = board("ps-cookie", PUBLIC);
		try {
			UUID id = post(b, null, "쿠키");
			TestHttp anonymous = f.http();
			anonymous.get("/api/health");
			HttpResponse<String> l = list(anonymous, "ps-cookie", "");
			HttpResponse<String> v = view(anonymous, "ps-cookie", id);
			ok(l);
			ok(v);
			assertThat(l.headers().allValues("Set-Cookie")).isEmpty();
			assertThat(v.headers().allValues("Set-Cookie")).isEmpty();
			for (HttpResponse<String> fresh : List.of(list(f.http(), "ps-cookie", ""), view(f.http(), "ps-cookie", id))) {
				ok(fresh);
				assertThat(fresh.headers().allValues("Set-Cookie")).noneMatch(c -> !c.startsWith("XSRF-TOKEN="));
			}
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	// ---- 게시판 정의 API 의 2-B 칸 ----

	@Test
	void 게시판_응답의_allow_secret_과_can_write_는_이_게시판에서다() throws Exception {
		UUID pub = board("ps-def", PUBLIC);
		UUID ro = board("ps-def-ro", List.of("member post.read"));
		try {
			f.sql("UPDATE boards SET allow_secret = true WHERE id = ?", pub);
			Login member = login();
			JsonNode d = ok(member.http().get("/api/boards/ps-def"));
			assertThat(names(d)).containsExactly("slug", "name", "skin", "per_page", "allow_secret", "allow_comments", "list_style",
					"allow_attachments", "fields", "can");
			assertThat(names(d.get("can"))).containsExactly("write", "comment");
			assertThat(d.get("allow_secret").asBoolean()).isTrue();
			assertThat(d.at("/can/write").asBoolean()).isTrue();
			JsonNode anonymous = ok(f.http().get("/api/boards/ps-def"));
			assertThat(anonymous.at("/can/write").asBoolean()).isFalse();
			JsonNode readOnly = ok(member.http().get("/api/boards/ps-def-ro"));
			assertThat(readOnly.at("/can/write").asBoolean()).isFalse();
			assertThat(readOnly.get("allow_secret").asBoolean()).isFalse();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", pub, ro);
		}
	}

	// ---- 표지(2-E1, 스펙 6.5·P2E-3·P2E-6) ----

	/** SQL 사진 행(파일 없음 — 목록은 파일을 보지 않는다). thumb 이 거짓이면 V17 전 꼴의 옛 사진(thumb_mime NULL)이다. */
	static UUID media(boolean thumb) throws SQLException {
		UUID id = UUID.randomUUID();
		f.sql("INSERT INTO media (id, stored_path, mime_type, width, height, byte_size, thumb_mime) VALUES (?, ?, 'image/jpeg', 1, 1, 1, ?)",
				id, "media/2026/12/" + id, thumb ? "image/jpeg" : null);
		return id;
	}

	static String img(Object id) {
		return "<img src=\"/api/media/" + id + "\">";
	}

	static String coverOf(UUID post) throws SQLException {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement("SELECT cover_media_id::text FROM posts WHERE id = ?")) {
			s.setObject(1, post);
			try (ResultSet r = s.executeQuery()) {
				assertThat(r.next()).isTrue();
				return r.getString(1);
			}
		}
	}

	/** 목록에서 그 글 항목의 cover(없으면 null). */
	static String listedCover(TestHttp http, String slug, UUID post) throws Exception {
		for (JsonNode i : ok(list(http, slug, "")).get("items")) {
			if (i.get("id").asString().equals(post.toString())) {
				assertThat(i.has("cover")).isTrue();
				return i.get("cover").isNull() ? null : i.get("cover").asString();
			}
		}
		throw new AssertionError("목록에 글이 없다: " + post);
	}

	/**
	 * P2E-3·해석 12: 표지는 정화된 본문의 첫 사진이다. 그 사진 행이 없으면 NULL 이고 뒤 사진으로 넘어가지 않는다(23503 이 아니라 201). 옛 사진은
	 * 표지로 잡히지만 썸네일이 없어 cover 가 null 이다. 정화가 지운 바깥 그림은 첫 사진이 아니다.
	 */
	@Test
	void P2E_3_표지는_정화된_본문의_첫_사진이고_없는_사진_썸네일_없는_옛_사진이면_cover_가_null() throws Exception {
		UUID b = board("ps-cover", PUBLIC);
		UUID a = media(true), second = media(true), old = media(false);
		try {
			Login w = login();
			UUID first = created(write(w.http(), "ps-cover", input("둘", "<p>" + img(a) + img(second) + "</p>", false)));
			assertThat(listedCover(f.http(), "ps-cover", first)).isEqualTo("/api/media/" + a + "/thumb");
			assertThat(coverOf(first)).isEqualTo(a.toString());
			UUID missing = created(write(w.http(), "ps-cover", input("없는 첫", "<p>" + img(UUID.randomUUID()) + img(second) + "</p>", false)));
			assertThat(listedCover(f.http(), "ps-cover", missing)).isNull();
			assertThat(coverOf(missing)).isNull();
			UUID legacy = created(write(w.http(), "ps-cover", input("옛 사진", "<p>" + img(old) + img(second) + "</p>", false)));
			assertThat(listedCover(f.http(), "ps-cover", legacy)).isNull();
			assertThat(coverOf(legacy)).isEqualTo(old.toString());
			UUID evil = created(write(w.http(), "ps-cover",
					input("바깥 그림", "<p><img src=\"https://evil.example/x.png\">" + img(a) + "</p>", false)));
			assertThat(listedCover(f.http(), "ps-cover", evil)).isEqualTo("/api/media/" + a + "/thumb");
			UUID plain = created(write(w.http(), "ps-cover", input("사진 없음")));
			assertThat(listedCover(f.http(), "ps-cover", plain)).isNull();
			assertThat(coverOf(plain)).isNull();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
			f.sql("DELETE FROM media WHERE id IN (?, ?, ?)", a, second, old);
		}
	}

	/** Review Focus 1: 수정 저장이 표지를 다시 정한다 — 첫 사진을 바꾸면 바뀌고 사진을 모두 지우면 null 이다. */
	@Test
	void 수정에서_첫_사진을_바꾸면_표지가_바뀌고_사진을_모두_지우면_null() throws Exception {
		UUID b = board("ps-cover-ed", PUBLIC);
		UUID a = media(true), second = media(true);
		try {
			Login w = login();
			UUID id = created(write(w.http(), "ps-cover-ed", input("사진 글", "<p>" + img(a) + "</p>", false)));
			assertThat(listedCover(f.http(), "ps-cover-ed", id)).isEqualTo("/api/media/" + a + "/thumb");
			noContent(edit(w.http(), "ps-cover-ed", id, input("사진 글", "<p>" + img(second) + img(a) + "</p>", false)));
			assertThat(listedCover(f.http(), "ps-cover-ed", id)).isEqualTo("/api/media/" + second + "/thumb");
			assertThat(coverOf(id)).isEqualTo(second.toString());
			noContent(edit(w.http(), "ps-cover-ed", id, input("사진 글", "<p>사진 없음</p>", false)));
			assertThat(listedCover(f.http(), "ps-cover-ed", id)).isNull();
			assertThat(coverOf(id)).isNull();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
			f.sql("DELETE FROM media WHERE id IN (?, ?)", a, second);
		}
	}

	/**
	 * P2E-6(NFR-105, 해석 16): 표지는 쪽 질의 바깥의 LEFT JOIN 이라 목록의 문장 수가 P2B_1·P2C_8·P2D_8 과 같고, 사진을 잇는 문장은 쪽 질의
	 * 하나다. 글 1개·30개 모두 표지가 있다. 로그인 요청자는 세션 복원의 ActorQuery 하나가 더해진다.
	 */
	@Test
	void P2E_6_표지_열을_더해도_목록_질의_수가_같다_익명과_로그인_둘_다() throws Exception {
		UUID one = board("ps-eq1", PUBLIC);
		UUID many = board("ps-eq30", PUBLIC);
		List<UUID> photos = new ArrayList<>();
		try {
			Login w = login();
			UUID single = post(one, w.id(), "하나");
			f.sql("INSERT INTO posts (board_id, author_id, title, body, body_html) "
					+ "SELECT ?, ?, '시험 글 ' || g, 'a', '<p>a</p>' FROM generate_series(1, 30) g", many, w.id());
			List<UUID> posts = new ArrayList<>(List.of(single));
			try (Connection c = f.db(); ResultSet r = c.createStatement().executeQuery("SELECT id FROM posts WHERE board_id = '" + many + "'")) {
				while (r.next()) {
					posts.add(r.getObject(1, UUID.class));
				}
			}
			for (UUID p : posts) {
				UUID m = media(true);
				photos.add(m);
				f.sql("UPDATE posts SET cover_media_id = ? WHERE id = ?", m, p);
			}
			Login member = login();
			for (TestHttp h : List.of(f.http(), member.http())) {
				long logged = h == member.http() ? 1 : 0;
				for (String slug : List.of("ps-eq1", "ps-eq30")) {
					long before = reads("%bd AS MATERIALIZED%");
					long page = reads("%bd AS MATERIALIZED%board_fields%");
					long counted = reads("%bd AS MATERIALIZED%FROM comments%");
					long joined = reads("%bd AS MATERIALIZED%JOIN media%");
					long actor = actorQueries();
					JsonNode l = ok(list(h, slug, ""));
					assertThat(l.get("items").size()).as(slug).isEqualTo(slug.equals("ps-eq1") ? 1 : 20);
					l.get("items").forEach(i -> assertThat(i.get("cover").asString()).startsWith("/api/media/").endsWith("/thumb"));
					assertThat(reads("%bd AS MATERIALIZED%") - before).as("%s %s", slug, logged).isEqualTo(3);
					assertThat(reads("%bd AS MATERIALIZED%board_fields%") - page).as("%s %s", slug, logged).isEqualTo(1);
					assertThat(reads("%bd AS MATERIALIZED%FROM comments%") - counted).as("%s %s", slug, logged).isEqualTo(1);
					assertThat(reads("%bd AS MATERIALIZED%JOIN media%") - joined).as("%s %s", slug, logged).isEqualTo(1);
					assertThat(actorQueries() - actor).as("%s %s", slug, logged).isEqualTo(logged);
				}
			}
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", one, many);
			for (UUID m : photos) {
				f.sql("DELETE FROM media WHERE id = ?", m);
			}
		}
	}

	/** 스펙 6.3·해석 13: 보기 attachments 는 {id, name, size} 를 만든 순서로, 목록 has_attachments 는 첨부가 있는 글만 참이다. */
	@Test
	void 보기의_attachments_는_만든_순서이고_목록의_has_attachments_는_첨부가_있는_글만_참() throws Exception {
		UUID b = board("ps-att", PUBLIC);
		try {
			Login w = login();
			UUID with = post(b, w.id(), "첨부 있음");
			UUID without = post(b, w.id(), "첨부 없음");
			String insert = "INSERT INTO attachments (post_id, stored_path, original_name, mime_type, byte_size, created_at) "
					+ "VALUES (?, ?, ?, 'text/plain', ?, now() - ?::interval) RETURNING id";
			UUID second = uuid(insert, with, "attachments/2026/12/" + UUID.randomUUID(), "둘.txt", 2, "0 minutes");
			UUID first = uuid(insert, with, "attachments/2026/12/" + UUID.randomUUID(), "하나.txt", 1, "1 minute");
			List<String> got = new ArrayList<>();
			ok(view(f.http(), "ps-att", with)).get("attachments").forEach(a -> got.add(
					names(a) + " " + a.get("id").asString() + " " + a.get("name").asString() + " " + a.get("size").asLong()));
			assertThat(got).containsExactly("[id, name, size] " + first + " 하나.txt 1", "[id, name, size] " + second + " 둘.txt 2");
			assertThat(ok(view(f.http(), "ps-att", without)).get("attachments").toString()).isEqualTo("[]");
			Map<String, Boolean> has = new HashMap<>();
			ok(list(f.http(), "ps-att", "")).get("items").forEach(i -> has.put(i.get("id").asString(), i.get("has_attachments").asBoolean()));
			assertThat(has).isEqualTo(Map.of(with.toString(), true, without.toString(), false));
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/**
	 * P2E-19(NFR-105, 해석 15): 첨부 유무는 쪽 질의 바깥의 EXISTS 라 목록 문장 수가 P2E_6 과 같고, 첨부를 보는 문장은 쪽 질의 하나다. 글 1개·30개
	 * 모두 첨부가 있다. 로그인 요청자는 세션 복원의 ActorQuery 하나가 더해진다.
	 */
	@Test
	void P2E_19_첨부_유무_열을_더해도_목록_질의_수가_같다_익명과_로그인_둘_다() throws Exception {
		UUID one = board("ps-at1", PUBLIC);
		UUID many = board("ps-at30", PUBLIC);
		try {
			Login w = login();
			post(one, w.id(), "하나");
			f.sql("INSERT INTO posts (board_id, author_id, title, body, body_html) "
					+ "SELECT ?, ?, '시험 글 ' || g, 'a', '<p>a</p>' FROM generate_series(1, 30) g", many, w.id());
			f.sql("INSERT INTO attachments (post_id, stored_path, original_name, mime_type, byte_size) "
					+ "SELECT id, 'attachments/2026/12/' || gen_random_uuid(), 'a.txt', 'text/plain', 1 FROM posts WHERE board_id IN (?, ?)",
					one, many);
			Login member = login();
			for (TestHttp h : List.of(f.http(), member.http())) {
				long logged = h == member.http() ? 1 : 0;
				for (String slug : List.of("ps-at1", "ps-at30")) {
					long before = reads("%bd AS MATERIALIZED%");
					long page = reads("%bd AS MATERIALIZED%board_fields%");
					long counted = reads("%bd AS MATERIALIZED%FROM comments%");
					long joined = reads("%bd AS MATERIALIZED%JOIN media%");
					long attached = reads("%bd AS MATERIALIZED%FROM attachments%");
					long actor = actorQueries();
					JsonNode l = ok(list(h, slug, ""));
					assertThat(l.get("items").size()).as(slug).isEqualTo(slug.equals("ps-at1") ? 1 : 20);
					l.get("items").forEach(i -> assertThat(i.get("has_attachments").asBoolean()).isTrue());
					assertThat(reads("%bd AS MATERIALIZED%") - before).as("%s %s", slug, logged).isEqualTo(3);
					assertThat(reads("%bd AS MATERIALIZED%board_fields%") - page).as("%s %s", slug, logged).isEqualTo(1);
					assertThat(reads("%bd AS MATERIALIZED%FROM comments%") - counted).as("%s %s", slug, logged).isEqualTo(1);
					assertThat(reads("%bd AS MATERIALIZED%JOIN media%") - joined).as("%s %s", slug, logged).isEqualTo(1);
					assertThat(reads("%bd AS MATERIALIZED%FROM attachments%") - attached).as("%s %s", slug, logged).isEqualTo(1);
					assertThat(actorQueries() - actor).as("%s %s", slug, logged).isEqualTo(logged);
				}
			}
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", one, many);
		}
	}

	/** 스펙 6.3: 정의 API 의 allow_attachments 는 게시판 값이다(쓰기 화면이 파일 칸을 보인다). */
	@Test
	void 정의_API_의_allow_attachments_는_게시판_값이다() throws Exception {
		UUID off = board("ps-at", PUBLIC);
		UUID on = board("ps-at-on", PUBLIC);
		try {
			f.sql("UPDATE boards SET allow_attachments = true WHERE id = ?", on);
			assertThat(ok(f.http().get("/api/boards/ps-at")).get("allow_attachments").asBoolean()).isFalse();
			assertThat(ok(f.http().get("/api/boards/ps-at-on")).get("allow_attachments").asBoolean()).isTrue();
			assertThat(ok(login().http().get("/api/boards/ps-at-on")).get("allow_attachments").asBoolean()).isTrue();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", off, on);
		}
	}

	/** 스펙 6.3: 정의 API 의 list_style 은 게시판 값이다(공개 목록 화면이 갤러리 카드를 고른다). */
	@Test
	void 정의_API_의_list_style_은_게시판_값이다() throws Exception {
		UUID list = board("ps-ls", PUBLIC);
		UUID gallery = board("ps-ls-gl", PUBLIC);
		try {
			f.sql("UPDATE boards SET list_style = 'gallery' WHERE id = ?", gallery);
			assertThat(ok(f.http().get("/api/boards/ps-ls")).get("list_style").asString()).isEqualTo("list");
			assertThat(ok(f.http().get("/api/boards/ps-ls-gl")).get("list_style").asString()).isEqualTo("gallery");
			assertThat(ok(login().http().get("/api/boards/ps-ls-gl")).get("list_style").asString()).isEqualTo("gallery");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", list, gallery);
		}
	}

	/**
	 * 스펙 5.4·P2D-5: can.comment = 로그인 ∧ 이 게시판의 comment.write ∧ allow_comments. 익명은 방문자 키 comment.write 를 받아도 거짓이다
	 * (S-25 와 같은 이유 — 비회원 쓰기는 범위 밖).
	 */
	@Test
	void P2D_5_allow_comments_끔이면_정의의_allow_comments_와_can_comment_가_거짓이고_로그인한_쓸_수_있는_회원도_거짓() throws Exception {
		UUID b = board("ps-cm", List.of("anonymous post.read", "anonymous comment.write", "member post.read", "member comment.write"));
		try {
			Login member = login();
			JsonNode on = ok(member.http().get("/api/boards/ps-cm"));
			// 칸이 없으면 asBoolean 이 거짓이라 헛통과한다 — 불리언 칸이 있는지 먼저 본다
			assertThat(on.get("allow_comments").isBoolean()).as("%s", on).isTrue();
			assertThat(on.at("/can/comment").isBoolean()).as("%s", on).isTrue();
			assertThat(on.get("allow_comments").asBoolean()).isTrue();
			assertThat(on.at("/can/comment").asBoolean()).isTrue();
			JsonNode anonymous = ok(f.http().get("/api/boards/ps-cm"));
			assertThat(anonymous.at("/can/comment").isBoolean()).as("%s", anonymous).isTrue();
			assertThat(anonymous.at("/can/comment").asBoolean()).isFalse();
			f.sql("UPDATE boards SET allow_comments = false WHERE id = ?", b);
			JsonNode off = ok(member.http().get("/api/boards/ps-cm"));
			assertThat(off.get("allow_comments").asBoolean()).isFalse();
			assertThat(off.at("/can/comment").isBoolean()).as("%s", off).isTrue();
			assertThat(off.at("/can/comment").asBoolean()).isFalse();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** Review Focus 5·S-25: 방문자 키라 R9 를 지나 조각은 익명에게 참이지만, 비회원 쓰기는 범위 밖이라 can.write 는 로그인일 때만이다. */
	@Test
	void 익명에게_post_write_를_줘도_can_write_는_거짓() throws Exception {
		UUID b = board("ps-anon", List.of("anonymous post.read", "anonymous post.write"));
		try {
			JsonNode d = ok(f.http().get("/api/boards/ps-anon"));
			// 칸이 없으면 asBoolean 이 거짓이라 헛통과한다 — 불리언 칸이 있는지 먼저 본다
			assertThat(d.at("/can/write").isBoolean()).as("%s", d).isTrue();
			assertThat(d.at("/can/write").asBoolean()).isFalse();
			// 대조: 같은 조각을 직접 돌리면 익명의 canOn(post.write) 은 참이다 — 위 단언이 뜻이 있다
			boolean raw = f.ctx.getBean(JdbcClient.class)
				.sql(BoardAccess.ACTOR + " SELECT " + BoardAccess.canOn(Permission.POST_WRITE, "b.id")
						+ " FROM boards b CROSS JOIN actor a WHERE b.slug = ?")
				.params(null, false, "ps-anon").query(Boolean.class).single();
			assertThat(raw).isTrue();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/**
	 * 6-J1 검토 M-1: 테마 화면 범위 행(board_id NULL, theme_screen 있음)은 게시판 판정에서 전역이 아니다. API 는 그런 행을 theme.edit_content
	 * 에만 만들지만, DB 에 직접 넣은 행도 게시판 권한을 열지 않는다.
	 */
	@Test
	void 테마_화면_범위_행은_게시판_권한의_전역_부여가_아니다() throws Exception {
		UUID b = board("ps-screen", List.of());
		try {
			f.sql("INSERT INTO role_permissions (role_id, permission_id, theme_key, theme_screen) SELECT r.id, p.id, 'ocean', 'hero' FROM roles r, permissions p "
					+ "WHERE r.key = 'anonymous' AND p.key = 'post.read'");
			boolean raw = f.ctx.getBean(JdbcClient.class)
				.sql(BoardAccess.ACTOR + " SELECT " + BoardAccess.canOn(Permission.POST_READ, "b.id")
						+ " FROM boards b CROSS JOIN actor a WHERE b.slug = ?")
				.params(null, false, "ps-screen").query(Boolean.class).single();
			assertThat(raw).isFalse();
		}
		finally {
			f.sql("DELETE FROM role_permissions WHERE theme_screen IS NOT NULL");
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	// ---- 커스텀 필드 읽기(2-C 스펙 4.3, S-26, P2C-5·8) ----

	/** SQL 필드 정의. 라벨은 「라벨 <키>」. 게시판을 지우면 CASCADE 로 간다. */
	static void field(UUID board, String key, String type, boolean required, boolean showInList, int sortOrder,
			String... options) throws SQLException {
		f.sql("INSERT INTO board_fields (board_id, key, label, field_type, is_required, show_in_list, options, sort_order) "
				+ "VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?)", board, key, "라벨 " + key, type, required, showInList,
				json.writeValueAsString(List.of(options)), sortOrder);
	}

	/** 해석 8: 목록 표시 필드의 값은 쪽 질의의 부질의다 — 문장 수가 2-B 와 같고 board_fields 를 담은 문장은 쪽 질의 하나다. */
	@Test
	void P2C_8_목록_열_둘을_더해도_질의_수가_같고_board_fields_문장은_하나다_익명과_로그인_둘_다() throws Exception {
		UUID one = board("ps-cq1", PUBLIC);
		UUID many = board("ps-cq30", PUBLIC);
		try {
			for (UUID b : List.of(one, many)) {
				field(b, "a", "text", false, true, 0);
				field(b, "n", "number", false, true, 1);
				field(b, "c", "text", false, false, 2);
			}
			Login w = login();
			String values = "{\"a\": \"에이\", \"n\": 3, \"c\": \"씨\"}";
			post(one, w.id(), "하나", Map.of("custom_fields", values));
			f.sql("INSERT INTO posts (board_id, author_id, title, body, body_html, custom_fields) "
					+ "SELECT ?, ?, '시험 글 ' || g, 'a', '<p>a</p>', ?::jsonb FROM generate_series(1, 30) g", many, w.id(), values);
			Login member = login();
			for (TestHttp h : List.of(f.http(), member.http())) {
				long logged = h == member.http() ? 1 : 0;
				for (String slug : List.of("ps-cq1", "ps-cq30")) {
					long before = reads("%bd AS MATERIALIZED%");
					long fields = reads("%board_fields%");
					long page = reads("%bd AS MATERIALIZED%board_fields%");
					long actor = actorQueries();
					JsonNode l = ok(list(h, slug, ""));
					assertThat(l.get("items").size()).as(slug).isEqualTo(slug.equals("ps-cq1") ? 1 : 20);
					l.get("items").forEach(i -> assertThat(names(i.get("fields"))).containsExactlyInAnyOrder("a", "n"));
					assertThat(reads("%bd AS MATERIALIZED%") - before).as("%s %s", slug, logged).isEqualTo(3);
					assertThat(reads("%board_fields%") - fields).as("%s %s", slug, logged).isEqualTo(1);
					// 그 하나가 술어를 실은 쪽 질의다 — 값만 따로 읽는 문장이 아니다
					assertThat(reads("%bd AS MATERIALIZED%board_fields%") - page).as("%s %s", slug, logged).isEqualTo(1);
					assertThat(actorQueries() - actor).as("%s %s", slug, logged).isEqualTo(logged);
				}
				long boards = reads("%FROM boards%");
				long fields = reads("%board_fields%");
				long def = reads("%board_fields%FROM boards%");
				assertThat(ok(h.get("/api/boards/ps-cq30")).get("fields").size()).isEqualTo(3);
				assertThat(reads("%FROM boards%") - boards).isEqualTo(1);
				assertThat(reads("%board_fields%") - fields).isEqualTo(1);
				assertThat(reads("%board_fields%FROM boards%") - def).isEqualTo(1);
			}
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", one, many);
		}
	}

	@Test
	void 목록_fields_는_목록_표시_필드의_지금_값만이고_필드가_없으면_빈_객체() throws Exception {
		UUID b = board("ps-cf-list", PUBLIC);
		UUID bare = board("ps-cf-bare", PUBLIC);
		try {
			field(b, "a", "text", false, true, 0);
			field(b, "s", "select", false, true, 1, "가", "나");
			field(b, "c", "text", false, false, 2);
			UUID w = f.user("posts" + SEQ.incrementAndGet() + "@ondolith.test");
			post(b, w, "모두", Map.of("created_at", ago(2), "custom_fields",
					"{\"a\": \"에이\", \"s\": \"가\", \"c\": \"씨\", \"gone\": \"지운 필드\"}"));
			post(b, w, "목록 밖만", Map.of("created_at", ago(1), "custom_fields", "{\"c\": \"씨\"}"));
			post(bare, w, "필드 없음", Map.of("custom_fields", "{\"gone\": \"지운 필드\"}"));
			JsonNode items = ok(list(f.http(), "ps-cf-list", "")).get("items");
			assertThat(items.get(0).get("fields").toString()).isEqualTo("{}");
			JsonNode all = items.get(1).get("fields");
			assertThat(names(all)).containsExactlyInAnyOrder("a", "s");
			assertThat(all.get("a").asString()).isEqualTo("에이");
			assertThat(all.get("s").asString()).isEqualTo("가");
			JsonNode none = ok(list(f.http(), "ps-cf-bare", "")).get("items").get(0).get("fields");
			assertThat(none.isObject()).as("%s", none).isTrue();
			assertThat(none.toString()).isEqualTo("{}");
			assertThat(ok(f.http().get("/api/boards/ps-cf-bare")).get("fields").toString()).isEqualTo("[]");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", b, bare);
		}
	}

	/** S-26: 보기는 지금 정의된 키의 값만 내보낸다(목록 밖 필드 포함). 지운 필드의 값은 DB 에 남고 응답에만 없다. */
	@Test
	void P2C_5_보기의_custom_fields_는_지금_정의된_키만() throws Exception {
		UUID b = board("ps-cf-view", PUBLIC);
		try {
			field(b, "color", "text", false, false, 0);
			UUID id = post(b, null, "보기", Map.of("custom_fields", "{\"color\": \"빨강\", \"gone\": \"지운 필드\"}"));
			String stored = (String) one("SELECT custom_fields::text FROM posts WHERE id = ?", id);
			JsonNode v = ok(view(f.http(), "ps-cf-view", id)).get("custom_fields");
			assertThat(names(v)).containsExactly("color");
			assertThat(v.get("color").asString()).isEqualTo("빨강");
			f.sql("DELETE FROM board_fields WHERE board_id = ? AND key = 'color'", b);
			assertThat(ok(view(f.http(), "ps-cf-view", id)).get("custom_fields").toString()).isEqualTo("{}");
			assertThat(one("SELECT custom_fields::text FROM posts WHERE id = ?", id)).isEqualTo(stored);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	@Test
	void 정의_API_의_fields_는_순서_키_순이고_칸이_정확하다() throws Exception {
		UUID b = board("ps-cf-def", PUBLIC);
		try {
			field(b, "z", "text", false, false, 0);
			field(b, "b", "select", true, true, 1, "가", "나");
			field(b, "a", "checkbox", false, false, 1);
			JsonNode fields = ok(f.http().get("/api/boards/ps-cf-def")).get("fields");
			List<String> keys = new ArrayList<>();
			fields.forEach(i -> keys.add(i.get("key").asString()));
			assertThat(keys).containsExactly("z", "a", "b");
			for (JsonNode i : fields) {
				assertThat(names(i)).containsExactlyInAnyOrder("key", "label", "type", "required", "show_in_list", "options");
			}
			JsonNode select = fields.get(2);
			assertThat(select.get("label").asString()).isEqualTo("라벨 b");
			assertThat(select.get("type").asString()).isEqualTo("select");
			assertThat(select.get("required").asBoolean()).isTrue();
			assertThat(select.get("show_in_list").asBoolean()).isTrue();
			assertThat(select.get("options").toString()).isEqualTo("[\"가\",\"나\"]");
			JsonNode checkbox = fields.get(1);
			assertThat(checkbox.get("required").isBoolean()).isTrue();
			assertThat(checkbox.get("required").asBoolean()).isFalse();
			assertThat(checkbox.get("show_in_list").asBoolean()).isFalse();
			assertThat(checkbox.get("options").toString()).isEqualTo("[]");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	// ---- 쓰기(작성·수정·삭제) ----

	static final String VERIFY = "auth.email_verification_required";

	static final String GATE = "이메일을 확인한 뒤 쓸 수 있습니다";

	static String input(String title, String bodyHtml, Boolean secret) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("title", title);
		m.put("body_html", bodyHtml);
		m.put("secret", secret);
		return json.writeValueAsString(m);
	}

	static String input(String title) {
		return input(title, "<p>a</p>", false);
	}

	static HttpResponse<String> write(TestHttp http, String slug, String body) throws Exception {
		return http.post("/api/boards/" + slug + "/posts", body);
	}

	static HttpResponse<String> edit(TestHttp http, String slug, Object id, String body) throws Exception {
		return http.post("/api/boards/" + slug + "/posts/" + id, body);
	}

	static HttpResponse<String> remove(TestHttp http, String slug, Object id) throws Exception {
		return http.post("/api/boards/" + slug + "/posts/" + id + "/delete", "");
	}

	/** 201 몸은 id 하나뿐이다(이메일 등 다른 칸이 없다 — P2B-9). */
	static UUID created(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(201);
		JsonNode body = json.readTree(r.body());
		assertThat(names(body)).containsExactly("id");
		return UUID.fromString(body.get("id").asString());
	}

	static void noContent(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(204);
	}

	static void refused(HttpResponse<String> r, int status, String detail) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(status);
		assertThat(json.readTree(r.body()).get("detail").asString()).isEqualTo(detail);
	}

	static void fieldError(HttpResponse<String> r, String field, String message) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(422);
		assertThat(json.readTree(r.body()).at("/errors/" + field).asString()).as("%s", r.body()).isEqualTo(message);
	}

	/** 첫 행의 첫 칸(행이 없으면 null). */
	static Object one(String sql, Object... params) throws SQLException {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			try (ResultSet r = s.executeQuery()) {
				return r.next() ? r.getObject(1) : null;
			}
		}
	}

	/** 글 행(view_count 뺌 — 조회수는 배경에서 쓰인다). 없으면 null. */
	static Object row(UUID id) throws SQLException {
		return one("SELECT row(board_id, author_id, title, body, body_html, status, is_pinned, is_secret, created_at, updated_at)::text "
				+ "FROM posts WHERE id = ?", id);
	}

	static long postCount(UUID board) throws SQLException {
		return (Long) one("SELECT count(*) FROM posts WHERE board_id = ?", board);
	}

	/** 그 계정이 남긴 작업 로그 행 수(로그인 행은 뺀다). */
	static long logs(UUID actor) throws SQLException {
		return (Long) one("SELECT count(*) FROM operation_logs WHERE actor_user_id = ? AND action <> 'auth.login'", actor);
	}

	/** 해석 10: 인증 필수 켬(설정 행 없음이 기본값)에서 이미 로그인한 계정을 미인증으로 바꾼다 — 정상 흐름으로는 닿지 않는 겹이다. */
	static void unverify(UUID user) throws SQLException {
		f.sql("DELETE FROM settings WHERE key = ?", VERIFY);
		f.sql("UPDATE users SET email_verified_at = NULL WHERE id = ?", user);
	}

	static void reverify(UUID user) throws SQLException {
		f.sql("DELETE FROM settings WHERE key = ?", VERIFY);
		f.sql("UPDATE users SET email_verified_at = now() WHERE id = ?", user);
	}

	@Test
	void P2B_6_인증_필수_켬_미인증_계정의_작성은_403_끄면_201_인증한_계정은_켬에도_201() throws Exception {
		UUID b = board("ps-w6", PUBLIC);
		Login w = login();
		try {
			unverify(w.id());
			refused(write(w.http(), "ps-w6", input("시험 글")), 403, GATE);
			assertThat(postCount(b)).isZero();
			f.sql("INSERT INTO settings (key, value) VALUES (?, 'false')", VERIFY);
			created(write(w.http(), "ps-w6", input("시험 글")));
			f.sql("DELETE FROM settings WHERE key = ?", VERIFY);
			created(write(login().http(), "ps-w6", input("시험 글")));
			assertThat(postCount(b)).isEqualTo(2);
		}
		finally {
			reverify(w.id());
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 스펙 1.10: 존재(404) → 관문(403) → 입력(422). 404 가 관문보다 앞이라 미인증 계정에게도 못 쓰는 게시판의 존재가 갈리지 않는다. */
	@Test
	void 판정_순서는_404_관문_422이고_못_쓰는_게시판은_미인증_계정에게도_틀린_본문에도_404() throws Exception {
		UUID pub = board("ps-order", PUBLIC);
		UUID closed = board("ps-order-x", List.of());
		Login w = login();
		try {
			unverify(w.id());
			String bad = input("", "<p> </p>", true);
			ObjectNode missing = noBoard(write(w.http(), "ps-order-nope", bad));
			assertThat(noBoard(write(w.http(), "ps-order-x", bad))).isEqualTo(missing);
			assertThat(noBoard(write(w.http(), "PS-ORDER", bad))).isEqualTo(missing);
			refused(write(w.http(), "ps-order", bad), 403, GATE);
			reverify(w.id());
			fieldError(write(w.http(), "ps-order", bad), "title", "필수입니다");
			assertThat(postCount(pub) + postCount(closed)).isZero();
		}
		finally {
			reverify(w.id());
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", pub, closed);
		}
	}

	@Test
	void 읽기만_되는_게시판의_작성은_404() throws Exception {
		UUID b = board("ps-ro", List.of("member post.read"));
		try {
			Login m = login();
			// 대조: 읽을 수는 있다 — 404 는 쓰기 판정 때문이다
			ok(list(m.http(), "ps-ro", ""));
			ObjectNode missing = noBoard(write(m.http(), "ps-ro-nope", input("시험 글")));
			assertThat(noBoard(write(m.http(), "ps-ro", input("시험 글")))).isEqualTo(missing);
			assertThat(postCount(b)).isZero();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	@Test
	void P2B_8_저장된_본문은_forSave_를_지난_것이고_평문은_text_이며_넘치는_값은_422() throws Exception {
		UUID b = board("ps-p8", PUBLIC);
		try {
			Login w = login();
			UUID id = created(write(w.http(), "ps-p8",
					input("  제목  ", "<p onclick=\"x\">가 <strong>나</strong></p><script>alert(1)</script><p>다</p>", false)));
			assertThat(one("SELECT body_html FROM posts WHERE id = ?", id)).isEqualTo("<p>가 <strong>나</strong></p><p>다</p>");
			assertThat(one("SELECT body FROM posts WHERE id = ?", id)).isEqualTo("가 나 다");
			assertThat(one("SELECT title FROM posts WHERE id = ?", id)).isEqualTo("제목");
			// 평문 상한은 정화한 HTML 의 글자이지 태그가 아니다 — 꼭 50,000 은 받는다
			created(write(w.http(), "ps-p8", input("경계", "<p>" + "가".repeat(50_000) + "</p>", false)));
			assertThat(postCount(b)).isEqualTo(2);
			fieldError(write(w.http(), "ps-p8", input("넘침", "<p>" + "가".repeat(50_001) + "</p>", false)), "body_html",
					"50,000자 이하");
			fieldError(write(w.http(), "ps-p8", input("빈 본문", "<p> </p>", false)), "body_html", "본문을 입력하세요");
			fieldError(write(w.http(), "ps-p8", input("가".repeat(201))), "title", "200자 이하");
			fieldError(write(w.http(), "ps-p8", input("a\u0007")), "title", "쓸 수 없는 문자가 있습니다");
			fieldError(edit(w.http(), "ps-p8", id, input("넘침", "<p>" + "가".repeat(50_001) + "</p>", false)), "body_html",
					"50,000자 이하");
			assertThat(postCount(b)).isEqualTo(2);
			assertThat(one("SELECT body FROM posts WHERE id = ?", id)).isEqualTo("가 나 다");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	record Vector(String id, String input, String server) {
	}

	/** BQ6: 글은 페이지와 같은 정화·같은 짝 시험 고정 파일이다. 저장값과 보기 응답이 바이트까지 server 와 같다. */
	@Test
	void 벡터_입력을_저장하면_저장값과_보기_응답이_server_와_같다() throws Exception {
		List<Vector> vectors;
		try (InputStream in = PostsApiTest.class.getResourceAsStream("/richtext/vectors.json")) {
			vectors = List.of(json.readValue(in, Vector[].class));
		}
		assertThat(vectors).hasSizeGreaterThan(80);
		UUID b = board("ps-vec", PUBLIC);
		try {
			Login w = login();
			List<String> failed = new ArrayList<>();
			for (Vector v : vectors) {
				// 본문이 비지 않게 앞에 붙인다(PagesApiTest 와 같다)
				UUID id = created(write(w.http(), "ps-vec", input("벡터", "<p>z</p>" + v.input(), false)));
				String want = "<p>z</p>" + v.server();
				String shown = ok(view(f.http(), "ps-vec", id)).get("body_html").asString();
				if (!want.equals(one("SELECT body_html FROM posts WHERE id = ?", id)) || !want.equals(shown)) {
					failed.add(v.id() + ": " + one("SELECT body_html FROM posts WHERE id = ?", id));
				}
			}
			assertThat(failed).isEmpty();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 6-C(FR-216): 숨은 칸(website-url)을 채운 작성은 422 「자동 입력 방지…」(원문 P-205, errors 없음)이고 행이 없다. 정상 작성은 그대로 저장된다. */
	@Test
	void 숨은_칸을_채운_작성은_422_이고_행이_없다() throws Exception {
		UUID b = board("ps-trap", PUBLIC);
		try {
			Login w = login();
			created(write(w.http(), "ps-trap", input("정상 글")));
			Map<String, Object> m = new LinkedHashMap<>(Map.of("title", "스팸", "body_html", "<p>a</p>", "secret", false,
					"website-url", "http://spam.example/"));
			HttpResponse<String> r = write(w.http(), "ps-trap", json.writeValueAsString(m));
			refused(r, 422, "자동 입력 방지 확인을 통과하지 못했습니다. 다시 시도하세요.");
			assertThat(json.readTree(r.body()).has("errors")).as("%s", r.body()).isFalse();
			assertThat(postCount(b)).isEqualTo(1);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 6-C: 글 수정은 숨은 칸을 읽지 않는다(원문은 P-205 새 글만) — 채워 보내도 204 이고 고친 제목이 저장된다. */
	@Test
	void 글_수정은_숨은_칸을_채워도_저장된다() throws Exception {
		UUID b = board("ps-trap3", PUBLIC);
		try {
			Login w = login();
			UUID id = created(write(w.http(), "ps-trap3", input("처음 글")));
			Map<String, Object> m = new LinkedHashMap<>(Map.of("title", "고친 글", "body_html", "<p>a</p>", "secret", false,
					"website-url", "http://spam.example/"));
			noContent(edit(w.http(), "ps-trap3", id, json.writeValueAsString(m)));
			assertThat(one("SELECT title FROM posts WHERE id = ?", id)).isEqualTo("고친 글");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 6-C: 숨은 칸은 칸 검사 뒤다(원문 P-205 「다른 검증을 다 지난 뒤」) — 제목이 비면 채워 있어도 errors.title 의 422 이고 행이 없다. */
	@Test
	void 숨은_칸을_채워도_제목이_비면_제목의_422_다() throws Exception {
		UUID b = board("ps-trap2", PUBLIC);
		try {
			Login w = login();
			Map<String, Object> m = new LinkedHashMap<>(Map.of("title", "", "body_html", "<p>a</p>", "secret", false,
					"website-url", "http://spam.example/"));
			fieldError(write(w.http(), "ps-trap2", json.writeValueAsString(m)), "title", "필수입니다");
			assertThat(postCount(b)).isZero();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/**
	 * 6-G(FR-216): Turnstile 이 켜지면 새 글은 토큰이 있어야 한다 — 없으면 422 「자동 입력 방지…」(errors 없음)이고 행이 없다. 칸 검사가 먼저라 제목이 비면
	 * 바깥 호출 없이 제목의 422 다(원문 P-205 「다른 검증을 다 지난 뒤」). 통과한 토큰이면 저장된다. 수정은 토큰을 묻지 않는다.
	 */
	@Test
	void Turnstile_이_켜지면_새_글만_토큰을_묻고_칸_검사가_먼저다() throws Exception {
		UUID b = board("ps-human", PUBLIC);
		f.sql("INSERT INTO settings (key, value) VALUES ('turnstile.site_key', '0x-fake-site-key'), ('turnstile.secret_key', ?)",
				f.ctx.getBean(Seal.class).seal("turnstile.secret_key", "fake-turnstile-secret-31c"));
		try {
			Login w = login();
			HttpResponse<String> r = write(w.http(), "ps-human", input("토큰 없는 글"));
			refused(r, 422, "자동 입력 방지 확인을 통과하지 못했습니다. 다시 시도하세요.");
			assertThat(json.readTree(r.body()).has("errors")).as("%s", r.body()).isFalse();
			Map<String, Object> m = new LinkedHashMap<>(Map.of("title", "", "body_html", "<p>a</p>", "secret", false,
					"cf-turnstile-response", "pass-post"));
			fieldError(write(w.http(), "ps-human", json.writeValueAsString(m)), "title", "필수입니다");
			assertThat(FakeTurnstile.REQUESTS).isEmpty();
			assertThat(postCount(b)).isZero();
			m.put("title", "사람의 글");
			UUID id = created(write(w.http(), "ps-human", json.writeValueAsString(m)));
			assertThat(FakeTurnstile.REQUESTS).hasSize(1);
			noContent(edit(w.http(), "ps-human", id, input("고친 글")));
			assertThat(one("SELECT title FROM posts WHERE id = ?", id)).isEqualTo("고친 글");
			assertThat(FakeTurnstile.REQUESTS).hasSize(1);
		}
		finally {
			f.sql("DELETE FROM settings WHERE key LIKE 'turnstile.%'");
			FakeTurnstile.REQUESTS.clear();
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 원문 19 P-205·P-206 「받지 않는 필드」: 요청 레코드에 없는 칸은 보내도 읽지 않는다. */
	@Test
	void P2B_3_작성과_수정_본문의_board_id_author_id_status_is_pinned_view_count_는_반영되지_않는다() throws Exception {
		UUID b = board("ps-p3", PUBLIC);
		UUID other = board("ps-p3-x", PUBLIC);
		try {
			Login w = login();
			Login m = login();
			Map<String, Object> m1 = new LinkedHashMap<>(Map.of("title", "시험 글", "body_html", "<p>a</p>", "secret", false,
					"board_id", other.toString(), "author_id", m.id().toString(), "status", "hidden", "is_pinned", true,
					"view_count", 99));
			UUID id = created(write(w.http(), "ps-p3", json.writeValueAsString(m1)));
			String want = "(" + b + "," + w.id() + ",published,f,0)";
			String cols = "SELECT row(board_id, author_id, status, is_pinned, view_count)::text FROM posts WHERE id = ?";
			assertThat(one(cols, id)).isEqualTo(want);
			m1.put("title", "고친 글");
			noContent(edit(w.http(), "ps-p3", id, json.writeValueAsString(m1)));
			assertThat(one(cols, id)).isEqualTo(want);
			assertThat(one("SELECT title FROM posts WHERE id = ?", id)).isEqualTo("고친 글");
			assertThat(postCount(other)).isZero();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", b, other);
		}
	}

	/**
	 * 스펙 1.2 주소 묶음·1.7 소유: 수정·삭제는 주소의 게시판에서 읽을 수 있는 자기 발행 글만 찾는다. 그 밖은 모두 없는 글과 같은 404 이고
	 * 행이 그대로다. 각 경우는 바른 주소·바른 요청자로는 지나는 글이라(끝의 대조) 404 가 그 조건 하나 때문이다.
	 */
	@Test
	void P2B_4_남의_글_없는_글_다른_게시판_경로_옮긴_자기_글의_옛_슬러그_숨긴_자기_글_못_읽게_된_게시판의_자기_글의_수정_삭제는_같은_404이고_행이_그대로()
			throws Exception {
		UUID a = board("ps-4a", PUBLIC);
		UUID b = board("ps-4b", PUBLIC);
		UUID c = board("ps-4c", MEMBERS);
		try {
			Login w = login();
			Login m = login();
			Login admin = login("admin");
			UUID others = post(a, m.id(), "남의 글");
			UUID inA = post(a, w.id(), "다른 경로");
			UUID moved = post(a, w.id(), "옮긴 글");
			UUID hidden = post(a, w.id(), "숨긴 글", Map.of("status", "hidden"));
			UUID unreadable = post(c, w.id(), "못 읽게 된 게시판의 글");
			UUID adminOwn = post(a, admin.id(), "관리자 글");
			// A-307 이동과 같은 결과, 그리고 S-3: 회원전용 게시판의 member post.read 를 거둔다
			f.sql("UPDATE posts SET board_id = ? WHERE id = ?", b, moved);
			f.sql("DELETE FROM role_permissions rp USING roles r, permissions p WHERE rp.role_id = r.id AND rp.permission_id = p.id "
					+ "AND rp.board_id = ? AND r.key = 'member' AND p.key = 'post.read'", c);
			record Case(String name, TestHttp http, String slug, UUID id) {
			}
			List<Case> cases = List.of(new Case("남의 글", w.http(), "ps-4a", others),
					new Case("없는 글", w.http(), "ps-4a", UUID.randomUUID()),
					new Case("다른 게시판 경로", w.http(), "ps-4b", inA), new Case("옛 슬러그", w.http(), "ps-4a", moved),
					new Case("숨긴 자기 글", w.http(), "ps-4a", hidden),
					new Case("못 읽게 된 게시판", w.http(), "ps-4c", unreadable),
					new Case("superuser 다른 경로", admin.http(), "ps-4b", adminOwn));
			List<UUID> ids = List.of(others, inA, moved, hidden, unreadable, adminOwn);
			Map<UUID, Object> before = new LinkedHashMap<>();
			for (UUID id : ids) {
				before.put(id, row(id));
			}
			ObjectNode missing = noPost(view(w.http(), "ps-4a", UUID.randomUUID()));
			String body = input("바꾼 제목");
			for (Case k : cases) {
				assertThat(noPost(edit(k.http(), k.slug(), k.id(), body))).as(k.name()).isEqualTo(missing);
				// 존재가 입력보다 앞이다(1.10) — 틀린 본문도 같은 404
				assertThat(noPost(edit(k.http(), k.slug(), k.id(), input("")))).as(k.name()).isEqualTo(missing);
				assertThat(noPost(remove(k.http(), k.slug(), k.id()))).as(k.name()).isEqualTo(missing);
			}
			for (UUID id : ids) {
				assertThat(row(id)).as("%s", id).isEqualTo(before.get(id));
			}
			// 대조: 바른 주소면 자기 글은 지난다
			noContent(edit(w.http(), "ps-4a", inA, body));
			noContent(edit(w.http(), "ps-4b", moved, body));
			noContent(edit(admin.http(), "ps-4a", adminOwn, body));
			noContent(remove(w.http(), "ps-4b", moved));
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?, ?)", a, b, c);
		}
	}

	@Test
	void 비밀글을_받지_않는_게시판에_secret_true_작성은_422() throws Exception {
		UUID b = board("ps-s1", PUBLIC);
		try {
			Login w = login();
			fieldError(write(w.http(), "ps-s1", input("비밀", "<p>a</p>", true)), "secret", "비밀글을 받지 않는 게시판입니다");
			assertThat(postCount(b)).isZero();
			// 받는 게시판이면 비밀로 쓰인다. null 은 거짓이다
			f.sql("UPDATE boards SET allow_secret = true WHERE id = ?", b);
			UUID sec = created(write(w.http(), "ps-s1", input("비밀", "<p>a</p>", true)));
			UUID plain = created(write(w.http(), "ps-s1", input("공개", "<p>a</p>", null)));
			assertThat(one("SELECT is_secret FROM posts WHERE id = ?", sec)).isEqualTo(true);
			assertThat(one("SELECT is_secret FROM posts WHERE id = ?", plain)).isEqualTo(false);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 해석 11(Ruling 후보): 비밀글 허용을 끈 뒤에도 이미 비밀인 글은 그대로 저장하면 비밀이다. 새로 비밀로 바꾸는 것만 422 다. */
	@Test
	void 비밀글을_받지_않게_된_게시판의_기존_비밀글은_secret_true_로_고쳐도_비밀이고_false_면_풀리며_비밀_아닌_글을_비밀로는_422()
			throws Exception {
		UUID b = board("ps-s2", PUBLIC);
		try {
			f.sql("UPDATE boards SET allow_secret = true WHERE id = ?", b);
			Login w = login();
			UUID sec = created(write(w.http(), "ps-s2", input("비밀", "<p>a</p>", true)));
			UUID plain = created(write(w.http(), "ps-s2", input("공개", "<p>a</p>", false)));
			f.sql("UPDATE boards SET allow_secret = false WHERE id = ?", b);
			noContent(edit(w.http(), "ps-s2", sec, input("비밀", "<p>b</p>", true)));
			assertThat(one("SELECT is_secret FROM posts WHERE id = ?", sec)).isEqualTo(true);
			assertThat(one("SELECT body FROM posts WHERE id = ?", sec)).isEqualTo("b");
			noContent(edit(w.http(), "ps-s2", sec, input("비밀", "<p>b</p>", false)));
			assertThat(one("SELECT is_secret FROM posts WHERE id = ?", sec)).isEqualTo(false);
			Object kept = row(plain);
			fieldError(edit(w.http(), "ps-s2", plain, input("공개", "<p>c</p>", true)), "secret", "비밀글을 받지 않는 게시판입니다");
			assertThat(row(plain)).isEqualTo(kept);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/**
	 * 2-B 최종 검토 I: 수정 요청에서 secret 을 빼거나 null 로 보내면 비밀글이 말없이 공개되던 것(되돌릴 수 없는 노출)을 막는다 — 값이 없으면
	 * 기존 값 그대로다(게시판 수정의 「null 은 그대로」, 해석 12 와 같다). 명시한 false 는 여전히 해제다. 작성에서는 null 이 거짓이다.
	 */
	@Test
	void 수정에서_secret_을_빼거나_null_로_보내면_기존_비밀_여부가_그대로다() throws Exception {
		UUID b = board("ps-s3", PUBLIC);
		try {
			f.sql("UPDATE boards SET allow_secret = true WHERE id = ?", b);
			Login w = login();
			UUID sec = created(write(w.http(), "ps-s3", input("비밀", "<p>a</p>", true)));
			UUID plain = created(write(w.http(), "ps-s3", input("공개", "<p>a</p>", false)));
			for (String body : List.of("{\"title\":\"비밀\",\"body_html\":\"<p>b</p>\"}",
					"{\"title\":\"비밀\",\"body_html\":\"<p>b</p>\",\"secret\":null}")) {
				noContent(edit(w.http(), "ps-s3", sec, body));
				assertThat(one("SELECT is_secret FROM posts WHERE id = ?", sec)).as(body).isEqualTo(true);
				assertThat(one("SELECT body FROM posts WHERE id = ?", sec)).as(body).isEqualTo("b");
			}
			noContent(edit(w.http(), "ps-s3", plain, "{\"title\":\"공개\",\"body_html\":\"<p>c</p>\"}"));
			assertThat(one("SELECT is_secret FROM posts WHERE id = ?", plain)).isEqualTo(false);
			// 작성에서는 null·누락이 거짓이다
			UUID made = created(write(w.http(), "ps-s3", "{\"title\":\"새 글\",\"body_html\":\"<p>a</p>\"}"));
			assertThat(one("SELECT is_secret FROM posts WHERE id = ?", made)).isEqualTo(false);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 해석 13: 존재 확인 뒤 INSERT 전에 게시판이 지워지면 FK 위반(23503)이다 — 없는 게시판의 404 로 바꾼다. */
	@Test
	void 작성_중_게시판이_지워지면_500_이_아니라_404() throws Exception {
		UUID b = board("ps-race", PUBLIC);
		f.sql("CREATE FUNCTION ps_race() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN DELETE FROM boards WHERE id = NEW.board_id; "
				+ "RETURN NEW; END $$");
		f.sql("CREATE TRIGGER ps_race BEFORE INSERT ON posts FOR EACH ROW WHEN (NEW.board_id = '" + b + "') "
				+ "EXECUTE FUNCTION ps_race()");
		try {
			Login w = login();
			ObjectNode missing = noBoard(write(w.http(), "ps-race-nope", input("시험 글")));
			assertThat(noBoard(write(w.http(), "ps-race", input("시험 글")))).isEqualTo(missing);
			// 실패한 INSERT 와 함께 트리거의 DELETE 도 되돌려져 게시판은 남는다 — 404 는 존재 확인이 아니라 23503 처리에서 왔다
			assertThat(one("SELECT count(*) FROM boards WHERE id = ?", b)).isEqualTo(1L);
			assertThat(postCount(b)).isZero();
		}
		finally {
			f.sql("DROP TRIGGER ps_race ON posts");
			f.sql("DROP FUNCTION ps_race()");
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 3-J PJ-9: 작성 중 작성자 계정이 지워지면 작성자 FK 위반(23503)이다 — 게시판 FK 만 404 라 이쪽은 500 이고 문장째 되돌아간다. */
	@Test
	void P3J_8_작성_중_작성자_계정이_지워지면_404_가_아니라_500_이고_롤백() throws Exception {
		UUID b = board("p3j-author", PUBLIC);
		f.sql("CREATE FUNCTION p3j_author() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN DELETE FROM users WHERE id = NEW.author_id; "
				+ "RETURN NEW; END $$");
		f.sql("CREATE TRIGGER p3j_author BEFORE INSERT ON posts FOR EACH ROW WHEN (NEW.board_id = '" + b + "') "
				+ "EXECUTE FUNCTION p3j_author()");
		try {
			Login w = login();
			HttpResponse<String> r = write(w.http(), "p3j-author", input("시험 글"));
			assertThat(r.statusCode()).as(r.body()).isEqualTo(500);
			assertThat(r.body()).doesNotContain("게시판을 찾을 수 없습니다");
			assertThat(one("SELECT count(*) FROM users WHERE id = ?", w.id())).isEqualTo(1L);
			assertThat(one("SELECT count(*) FROM boards WHERE id = ?", b)).isEqualTo(1L);
			assertThat(postCount(b)).isZero();
		}
		finally {
			f.sql("DROP TRIGGER p3j_author ON posts");
			f.sql("DROP FUNCTION p3j_author()");
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 스펙 1.8: 자기 글의 수정·삭제는 작업 로그를 남기지 않는다. */
	@Test
	void 본인_수정은_204_updated_at_이_바뀌고_본인_삭제는_204_행이_없으며_둘_다_작업_로그가_없다() throws Exception {
		UUID b = board("ps-own", PUBLIC);
		try {
			Login w = login();
			long logs = logs(w.id());
			UUID id = created(write(w.http(), "ps-own", input("처음", "<p>a</p>", false)));
			// 같은 밀리초에 몰려도 갈리게 한 시간 전으로 돌려 둔다
			f.sql("UPDATE posts SET updated_at = now() - interval '1 hour', created_at = now() - interval '1 hour' WHERE id = ?", id);
			noContent(edit(w.http(), "ps-own", id, input("고침", "<p>b <em>c</em></p>", false)));
			assertThat(one("SELECT row(title, body, body_html)::text FROM posts WHERE id = ?", id))
				.isEqualTo("(고침,\"b c\",\"<p>b <em>c</em></p>\")");
			assertThat(one("SELECT updated_at > now() - interval '1 minute' AND created_at < now() - interval '1 minute' "
					+ "FROM posts WHERE id = ?", id)).isEqualTo(true);
			noContent(remove(w.http(), "ps-own", id));
			assertThat(row(id)).isNull();
			// 지운 글은 다시 지우거나 고칠 수 없다
			noPost(remove(w.http(), "ps-own", id));
			noPost(edit(w.http(), "ps-own", id, input("다시")));
			assertThat(logs(w.id())).isEqualTo(logs);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	// ---- 커스텀 필드 쓰기(2-C 스펙 4.4, BQ18·BQ19, P2C-2·3·5·7) ----

	static final String INVALID = "올바른 값이 아닙니다";

	static final String REQUIRED = "입력해 주세요";

	static final String TOO_BIG = "16,384바이트 이하";

	/** 맞는 제목·본문에 custom_fields 칸의 JSON 글자를 그대로 싣는다(HTTP 본문 글자 — 앱 JsonMapper 를 지나는 실제 경로). */
	static String withFields(String customFields) {
		return "{\"title\":\"시험 글\",\"body_html\":\"<p>a</p>\",\"custom_fields\":" + customFields + "}";
	}

	static JsonNode stored(UUID post) throws SQLException {
		return json.readTree((String) one("SELECT custom_fields::text FROM posts WHERE id = ?", post));
	}

	static List<String> errorKeys(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(422);
		return names(json.readTree(r.body()).get("errors"));
	}

	@Test
	void P2C_2_모르는_키는_custom_fields_점_키이고_꼴이_아닌_키는_custom_fields_이며_형_위반은_422() throws Exception {
		UUID b = board("ps-cf-p2", PUBLIC);
		try {
			field(b, "n", "number", false, false, 0);
			field(b, "s", "select", false, false, 1, "가", "나");
			field(b, "d", "date", false, false, 2);
			field(b, "u", "url", false, false, 3);
			field(b, "m", "multiselect", false, false, 4, "가", "나");
			TestHttp w = login().http();
			fieldError(write(w, "ps-cf-p2", withFields("{\"zz\":1}")), "custom_fields.zz", "알 수 없는 항목입니다");
			assertThat(errorKeys(write(w, "ps-cf-p2", withFields("{\"__proto__\":1}")))).containsExactly("custom_fields");
			for (String[] c : List.of(new String[] { "n", "\"1\"" }, new String[] { "s", "\"다\"" },
					new String[] { "d", "\"2026-02-30\"" }, new String[] { "u", "\"javascript:alert(1)\"" },
					new String[] { "m", "[\"가\",\"가\"]" }, new String[] { "m", "[\"다\"]" })) {
				HttpResponse<String> r = write(w, "ps-cf-p2", withFields("{\"" + c[0] + "\":" + c[1] + "}"));
				fieldError(r, "custom_fields." + c[0], INVALID);
				assertThat(errorKeys(r)).as(c[1]).containsExactly("custom_fields." + c[0]);
			}
			assertThat(postCount(b)).isZero();
			UUID ok = created(write(w, "ps-cf-p2",
					withFields("{\"n\":1,\"s\":\"가\",\"d\":\"2024-02-29\",\"u\":\"/a\",\"m\":[\"나\",\"가\"]}")));
			assertThat(stored(ok)).isEqualTo(json.readTree("{\"n\":1,\"s\":\"가\",\"d\":\"2024-02-29\",\"u\":\"/a\",\"m\":[\"나\",\"가\"]}"));
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** Review Focus 2: jsonb 가 거부하는 NUL·Infinity 와 중첩 객체가 저장 단계의 500 이 되지 않는다. 본문은 JSON 이스케이프 글자다. */
	@Test
	void 값의_NUL_짝_없는_서로게이트_1e400_중첩_객체는_500_이_아니라_422() throws Exception {
		UUID b = board("ps-cf-nul", PUBLIC);
		try {
			field(b, "t", "text", false, false, 0);
			field(b, "n", "number", false, false, 1);
			TestHttp w = login().http();
			for (String[] c : List.of(new String[] { "t", "\"a\\u0000b\"" }, new String[] { "t", "\"\\ud800\"" },
					new String[] { "n", "1e400" }, new String[] { "t", "{\"x\":{\"y\":1}}" })) {
				HttpResponse<String> r = write(w, "ps-cf-nul", withFields("{\"" + c[0] + "\":" + c[1] + "}"));
				fieldError(r, "custom_fields." + c[0], INVALID);
			}
			assertThat(postCount(b)).isZero();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	@Test
	void P2C_3_필수가_없거나_빈_문자열_빈_배열_false_면_422_수정에서_보내지_않으면_기존_값으로_204() throws Exception {
		UUID b = board("ps-cf-p3", PUBLIC);
		try {
			field(b, "t", "text", true, false, 0);
			field(b, "m", "multiselect", true, false, 1, "가", "나");
			field(b, "c", "checkbox", true, false, 2);
			TestHttp w = login().http();
			HttpResponse<String> none = write(w, "ps-cf-p3", input("시험 글"));
			assertThat(errorKeys(none)).containsExactlyInAnyOrder("custom_fields.t", "custom_fields.m", "custom_fields.c");
			fieldError(none, "custom_fields.t", REQUIRED);
			fieldError(write(w, "ps-cf-p3", withFields("{\"t\":\"\",\"m\":[\"가\"],\"c\":true}")), "custom_fields.t", REQUIRED);
			fieldError(write(w, "ps-cf-p3", withFields("{\"t\":\"a\",\"m\":[],\"c\":true}")), "custom_fields.m", REQUIRED);
			fieldError(write(w, "ps-cf-p3", withFields("{\"t\":\"a\",\"m\":[\"가\"],\"c\":false}")), "custom_fields.c", REQUIRED);
			assertThat(postCount(b)).isZero();
			UUID id = created(write(w, "ps-cf-p3", withFields("{\"t\":\"a\",\"m\":[\"가\"],\"c\":true}")));
			JsonNode before = stored(id);
			noContent(edit(w, "ps-cf-p3", id, input("새 제목")));
			assertThat(one("SELECT title FROM posts WHERE id = ?", id)).isEqualTo("새 제목");
			assertThat(stored(id)).isEqualTo(before).isEqualTo(json.readTree("{\"t\":\"a\",\"m\":[\"가\"],\"c\":true}"));
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** Review Focus 1: 비워 둔 선택 칸은 null 로 온다 — 꼴 검사에 걸리지 않고 키가 없다. */
	@Test
	void 비워_둔_선택_칸의_null_은_201_이고_수정의_null_은_키를_뺀다() throws Exception {
		UUID b = board("ps-cf-null", PUBLIC);
		try {
			field(b, "site", "url", false, false, 0);
			field(b, "day", "date", false, false, 1);
			field(b, "n", "number", false, false, 2);
			field(b, "s", "select", false, false, 3, "가", "나");
			TestHttp w = login().http();
			UUID id = created(write(w, "ps-cf-null", withFields("{\"site\":null,\"day\":null,\"n\":null,\"s\":null}")));
			assertThat(stored(id).toString()).isEqualTo("{}");
			noContent(edit(w, "ps-cf-null", id, withFields("{\"site\":\"/a\",\"day\":\"2024-02-29\",\"n\":3,\"s\":\"가\"}")));
			noContent(edit(w, "ps-cf-null", id, withFields("{\"site\":null}")));
			assertThat(stored(id)).isEqualTo(json.readTree("{\"day\":\"2024-02-29\",\"n\":3,\"s\":\"가\"}"));
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 해석 3: 칸이 빠지거나 JSON null 이면 빈 입력이다 — 작성은 빈 객체, 수정은 그대로. 객체가 아니면 422. */
	@Test
	void custom_fields_가_빠지거나_null_이면_작성은_빈_객체_수정은_그대로이고_객체가_아니면_422() throws Exception {
		UUID b = board("ps-cf-shape", PUBLIC);
		try {
			field(b, "t", "text", false, false, 0);
			TestHttp w = login().http();
			UUID missing = created(write(w, "ps-cf-shape", input("시험 글")));
			UUID nul = created(write(w, "ps-cf-shape", withFields("null")));
			assertThat(stored(missing).toString()).isEqualTo("{}");
			assertThat(stored(nul).toString()).isEqualTo("{}");
			noContent(edit(w, "ps-cf-shape", missing, withFields("{\"t\":\"a\"}")));
			noContent(edit(w, "ps-cf-shape", missing, input("시험 글")));
			noContent(edit(w, "ps-cf-shape", missing, withFields("null")));
			assertThat(stored(missing)).isEqualTo(json.readTree("{\"t\":\"a\"}"));
			for (String bad : List.of("[]", "\"x\"", "1")) {
				HttpResponse<String> r = write(w, "ps-cf-shape", withFields(bad));
				fieldError(r, "custom_fields", INVALID);
				fieldError(edit(w, "ps-cf-shape", missing, withFields(bad)), "custom_fields", INVALID);
			}
			assertThat(postCount(b)).isEqualTo(2);
			assertThat(stored(missing)).isEqualTo(json.readTree("{\"t\":\"a\"}"));
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** BQ18: 지운 필드의 값은 남고, 보내지 않으면 수정이 남기며, 그 키를 다시 보내면 모르는 키 422 다. */
	@Test
	void P2C_5_필드를_지워도_값이_남고_수정이_그_키를_보내지_않아도_남는다() throws Exception {
		UUID b = board("ps-cf-p5", PUBLIC);
		try {
			field(b, "color", "text", false, false, 0);
			field(b, "size", "text", false, false, 1);
			TestHttp w = login().http();
			UUID id = created(write(w, "ps-cf-p5", withFields("{\"color\":\"빨강\",\"size\":\"L\"}")));
			Object color = one("SELECT id FROM board_fields WHERE board_id = ? AND key = 'color'", b);
			noContent(login("admin").http().post("/api/admin/boards/" + b + "/fields/" + color + "/delete", ""));
			noContent(edit(w, "ps-cf-p5", id, withFields("{\"size\":\"M\"}")));
			assertThat(stored(id)).isEqualTo(json.readTree("{\"color\":\"빨강\",\"size\":\"M\"}"));
			assertThat(ok(view(w, "ps-cf-p5", id)).get("custom_fields")).isEqualTo(json.readTree("{\"size\":\"M\"}"));
			fieldError(edit(w, "ps-cf-p5", id, withFields("{\"color\":\"파랑\"}")), "custom_fields.color", "알 수 없는 항목입니다");
			assertThat(stored(id)).isEqualTo(json.readTree("{\"color\":\"빨강\",\"size\":\"M\"}"));
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** PG 의 jsonb 텍스트는 {"t": "<s>"} — ASCII s 면 9 + n 바이트다. 총량은 DB CHECK 가 재고 그 위반을 422 로 바꾼다(해석 5). */
	@Test
	void P2C_7_병합_결과_16385바이트는_422_이고_16384바이트는_201() throws Exception {
		UUID b = board("ps-cf-p7", PUBLIC);
		try {
			field(b, "t", "text", false, false, 0);
			TestHttp w = login().http();
			UUID id = created(write(w, "ps-cf-p7", withFields("{\"t\":\"" + "a".repeat(16_375) + "\"}")));
			assertThat(one("SELECT octet_length(custom_fields::text) FROM posts WHERE id = ?", id)).isEqualTo(16_384);
			fieldError(write(w, "ps-cf-p7", withFields("{\"t\":\"" + "a".repeat(16_376) + "\"}")), "custom_fields", TOO_BIG);
			assertThat(postCount(b)).isEqualTo(1);
			UUID small = created(write(w, "ps-cf-p7", withFields("{\"t\":\"a\"}")));
			fieldError(edit(w, "ps-cf-p7", small, withFields("{\"t\":\"" + "a".repeat(16_376) + "\"}")), "custom_fields", TOO_BIG);
			assertThat(stored(small)).isEqualTo(json.readTree("{\"t\":\"a\"}"));
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** Review Focus 3: PG 텍스트는 ": "·", " 에 공백을 넣어 Jackson 압축 출력보다 길다 — Java 로 미리 재면 경계에서 500 이 된다. */
	@Test
	void 압축_JSON_으로는_이하지만_PG_텍스트로는_넘는_값도_422() throws Exception {
		UUID b = board("ps-cf-pg", PUBLIC);
		try {
			field(b, "a", "text", false, false, 0);
			field(b, "b", "text", false, false, 1);
			Map<String, String> value = new LinkedHashMap<>();
			value.put("a", "x".repeat(8_000));
			value.put("b", "y".repeat(8_369));
			String compact = json.writeValueAsString(value);
			assertThat(compact.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(16_384);
			assertThat((Integer) one("SELECT octet_length(CAST(? AS jsonb)::text)", compact)).isGreaterThan(16_384);
			TestHttp w = login().http();
			fieldError(write(w, "ps-cf-pg", withFields(compact)), "custom_fields", TOO_BIG);
			assertThat(postCount(b)).isZero();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** Review Focus 5·S-25: 익명에게 post.write 를 준 게시판에서도 비회원 쓰기는 범위 밖이다 — 보안 표시(@SignedIn)가 먼저 401. */
	@Test
	void 익명의_작성_수정_삭제는_401() throws Exception {
		UUID b = board("ps-anon-w", List.of("anonymous post.read", "anonymous post.write"));
		try {
			Login w = login();
			UUID id = post(b, w.id(), "글");
			Object before = row(id);
			TestHttp anonymous = f.http();
			assertThat(write(anonymous, "ps-anon-w", input("시험 글")).statusCode()).isEqualTo(401);
			assertThat(edit(anonymous, "ps-anon-w", id, input("시험 글")).statusCode()).isEqualTo(401);
			assertThat(remove(anonymous, "ps-anon-w", id).statusCode()).isEqualTo(401);
			assertThat(postCount(b)).isEqualTo(1);
			assertThat(row(id)).isEqualTo(before);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	// ---- 조회수(스펙 3.4, BQ21) ----

	static Views views() {
		return f.ctx.getBean(Views.class);
	}

	static Object viewCount(UUID id) throws SQLException {
		return one("SELECT view_count FROM posts WHERE id = ?", id);
	}

	/** 배경 타이머와 경주하지 않게 flush 를 직접 부른 뒤의 값만 본다(Global Constraints). */
	@Test
	void P2B_7_같은_IP_가_같은_글을_두_번_열면_flush_뒤_1_만_오른다() throws Exception {
		UUID b = board("ps-v1", PUBLIC);
		try {
			UUID id = post(b, null, "조회");
			ok(view(f.http(), "ps-v1", id));
			ok(view(f.http(), "ps-v1", id));
			views().flush();
			assertThat(viewCount(id)).isEqualTo(1);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 새 인스턴스의 첫 타이머는 30초 뒤라 결정적이다. */
	@Test
	void hit_는_바로_쓰지_않고_flush_가_쓴다() throws Exception {
		UUID b = board("ps-v2", PUBLIC);
		Views own = new Views(f.ctx.getBean(JdbcClient.class));
		try {
			UUID id = post(b, null, "조회");
			own.hit("10.0.9.1", id);
			assertThat(viewCount(id)).isEqualTo(0);
			own.flush();
			assertThat(viewCount(id)).isEqualTo(1);
			own.flush();
			assertThat(viewCount(id)).isEqualTo(1);
		}
		finally {
			own.destroy();
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/**
	 * 404 뒤에 한 번, 같은 IP 의 200 뒤에 한 번 본다 — 404 가 셌으면 첫 값이 1, 제한기 키를 썼으면 둘째 값이 0 이다. 끝 값만 보면 둘이
	 * 겹친 경우(질의 앞에서 세기)가 1 로 지나간다.
	 */
	@Test
	void 못_읽는_요청자의_404_는_세지_않고_제한기_키도_쓰지_않는다() throws Exception {
		UUID b = board("ps-v3", PUBLIC);
		try {
			Login w = login();
			UUID id = post(b, w.id(), "비밀", Map.of("is_secret", true));
			noPost(view(f.http(), "ps-v3", id));
			views().flush();
			assertThat(viewCount(id)).isEqualTo(0);
			ok(view(w.http(), "ps-v3", id));
			views().flush();
			assertThat(viewCount(id)).isEqualTo(1);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** Review Focus 2: IP 는 ClientIp 한 곳이고 X-Forwarded-For 를 믿지 않는다 — 머리를 바꿔 보내도 같은 (IP, 글)이다. */
	@Test
	void X_Forwarded_For_를_바꿔_보내도_한_번만_센다() throws Exception {
		UUID b = board("ps-v4", PUBLIC);
		try {
			UUID id = post(b, null, "조회");
			for (String ip : List.of("10.0.0.1", "10.0.0.2")) {
				ok(f.http().get("/api/boards/ps-v4/posts/" + id, Map.of("X-Forwarded-For", ip)));
			}
			views().flush();
			assertThat(viewCount(id)).isEqualTo(1);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	@Test
	void 다른_IP_와_다른_글은_따로_센다() throws Exception {
		UUID b = board("ps-v5", PUBLIC);
		try {
			UUID one = post(b, null, "하나");
			UUID two = post(b, null, "둘");
			views().hit("10.0.5.1", one);
			views().hit("10.0.5.2", one);
			views().hit("10.0.5.1", two);
			views().flush();
			assertThat(viewCount(one)).isEqualTo(2);
			assertThat(viewCount(two)).isEqualTo(1);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 스프링은 컨텍스트를 닫을 때 DisposableBean.destroy 를 부른다 — 그때 남은 셈을 쓴다. */
	@Test
	void destroy_는_남은_셈을_쓴다() throws Exception {
		UUID b = board("ps-v6", PUBLIC);
		try {
			UUID id = post(b, null, "조회");
			Views own = new Views(f.ctx.getBean(JdbcClient.class));
			own.hit("10.0.6.1", id);
			own.destroy();
			assertThat(viewCount(id)).isEqualTo(1);
			assertThat(DisposableBean.class.isAssignableFrom(Views.class)).isTrue();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** S-10·R2-6: 같은 인스턴스면 키 상한을 함께 세서 조회 크롤러 하나가 한 시간 동안 가입·재설정을 막는다. */
	@Test
	void 조회수_제한기는_가입_재설정의_제한기와_다른_인스턴스다() {
		RateLimiter limiter = views().limiter;
		assertThat(limiter).isNotNull();
		assertThat(limiter).isNotSameAs(f.ctx.getBean("rateLimiter")).isNotSameAs(f.ctx.getBean("hourlyLimiter"));
	}
}
