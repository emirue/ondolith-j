package dev.ondolithj.board;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.auth.BoardAccess;
import dev.ondolithj.auth.Permission;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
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

	/** SQL 글. cols 가 body·body_html·status·is_secret·is_pinned·view_count·created_at 을 바꾼다(열 이름은 시험의 글자). */
	static UUID post(UUID board, UUID author, String title, Map<String, Object> cols) throws SQLException {
		Map<String, Object> all = new LinkedHashMap<>(Map.of("body", "a", "body_html", "<p>a</p>"));
		all.putAll(cols);
		List<Object> params = new ArrayList<>();
		params.add(board);
		params.add(author);
		params.add(title);
		params.addAll(all.values());
		return uuid("INSERT INTO posts (board_id, author_id, title, " + String.join(", ", all.keySet()) + ") VALUES (?, ?::uuid, ?, "
				+ String.join(", ", Collections.nCopies(all.size(), "?")) + ") RETURNING id", params.toArray());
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
			assertThat(names(l)).containsExactly("items", "total", "page", "last_page");
			assertThat(titles(l)).containsExactly("나", "라", "가");
			assertThat(l.get("total").asLong()).isEqualTo(3);
			assertThat(l.get("page").asLong()).isEqualTo(1);
			assertThat(l.get("last_page").asLong()).isEqualTo(1);
			JsonNode first = l.get("items").get(0);
			// 본문·검색 벡터·이메일이 없다(원문 86 7.12)
			assertThat(names(first)).containsExactly("id", "title", "author_name", "created_at", "view_count", "pinned", "secret");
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
					"pinned", "secret", "can");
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
			assertThat(names(d)).containsExactly("slug", "name", "skin", "per_page", "allow_secret", "can");
			assertThat(names(d.get("can"))).containsExactly("write");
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
}
