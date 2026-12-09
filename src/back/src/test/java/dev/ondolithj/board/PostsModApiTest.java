package dev.ondolithj.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * A-307 글 관리(Phase 2 스펙 7.2·7.3, 1.7·1.8, P2F-5·6·7·8). C 꼴 역할 pm_c 는 전역 admin.access + 비공개 게시판 범위 post.moderate,
 * pm_a 는 admin.access 만이다. 게시판·글·댓글·첨부는 SQL 과 업로드 폴더의 파일로 둔다. 시험이 만든 게시판은 finally 에서 지운다(글·댓글·첨부
 * 행은 CASCADE). 질의 수를 세려고 pg_stat_statements 를 올린다.
 */
class PostsModApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static final List<String> PUBLIC = CommentsModApiTest.PUBLIC;

	/** 비공개 행 + pm_c 의 범위 조정. */
	static final List<String> PRIVATE = List.of("editor post.read", "editor post.write", "operator post.read",
			"operator post.moderate", "pm_c post.moderate");

	static final String DENIED = "권한이 없습니다";

	static final String NO_POST = "글을 찾을 수 없습니다";

	static final String IDS = "글을 1~100개 고르세요";

	static final String ACTION = "알 수 없는 동작입니다";

	static final String NO_BOARD = "게시판을 찾을 수 없습니다";

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		f.start(false);
		f.sql("CREATE EXTENSION pg_stat_statements");
		f.sql("INSERT INTO roles (key, name) VALUES ('pm_c', '시험'), ('pm_a', '시험')");
		f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
				+ "WHERE r.key IN ('pm_c', 'pm_a') AND p.key = 'admin.access'");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	record Login(UUID id, TestHttp http) {
	}

	static Login login(String... roles) throws Exception {
		String email = "postmod" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = f.user(email, roles);
		return new Login(id, f.loginAs(email));
	}

	static UUID writer() throws SQLException {
		return f.user("postmod" + SEQ.incrementAndGet() + "@ondolith.test");
	}

	static UUID board(String slug, List<String> rows) throws SQLException {
		return SearchApiTest.board(f, slug, rows);
	}

	static UUID post(UUID board, UUID author, String title, String status, boolean secret) throws SQLException {
		return SearchApiTest.post(f, board, author, title, "관리 본문", status, secret);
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

	/** 첫 칸의 모든 행(글자). */
	static List<String> column(String sql, Object... params) throws SQLException {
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

	/** 글 행에서 동작이 바꿀 수 있는 칸 전부(글자). 없으면 null. */
	static Object row(UUID post) throws SQLException {
		return one("SELECT row(board_id, status, is_pinned, is_secret, updated_at)::text FROM posts WHERE id = ?", post);
	}

	static long count(String sql, Object... params) throws SQLException {
		return ((Number) one(sql, params)).longValue();
	}

	/** 그 계정이 남긴 작업 로그(로그인 행은 뺀다): 「동작 target summary」. */
	static List<String> logs(UUID actor) throws SQLException {
		return column("SELECT action || ' ' || coalesce(target_id, '-') || ' ' || coalesce(summary, '-') FROM operation_logs "
				+ "WHERE actor_user_id = ? AND action <> 'auth.login'", actor);
	}

	static String body(String action, UUID... ids) {
		return json.writeValueAsString(Map.of("ids", Arrays.stream(ids).map(UUID::toString).toList(), "action", action));
	}

	static HttpResponse<String> act(TestHttp http, String action, UUID... ids) throws Exception {
		return http.post("/api/admin/posts/action", body(action, ids));
	}

	static String move(UUID target, UUID... ids) {
		Map<String, Object> m = new HashMap<>(Map.of("ids", Arrays.stream(ids).map(UUID::toString).toList(), "action", "move"));
		if (target != null) {
			m.put("target_board_id", target.toString());
		}
		return json.writeValueAsString(m);
	}

	static HttpResponse<String> moveTo(TestHttp http, UUID target, UUID... ids) throws Exception {
		return http.post("/api/admin/posts/action", move(target, ids));
	}

	static Object boardOf(UUID post) throws SQLException {
		return one("SELECT board_id FROM posts WHERE id = ?", post);
	}

	static HttpResponse<String> list(TestHttp http, String query) throws Exception {
		return http.get("/api/admin/posts" + query);
	}

	static JsonNode ok(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(200);
		return json.readTree(r.body());
	}

	static void noContent(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(204);
	}

	/** 거절 몸에서 경로가 든 instance 만 뺀 것. */
	static ObjectNode refused(HttpResponse<String> r, int status, String detail) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(status);
		ObjectNode body = (ObjectNode) json.readTree(r.body());
		assertThat(body.get("detail").asString()).isEqualTo(detail);
		body.remove("instance");
		return body;
	}

	static void fieldError(HttpResponse<String> r, String field, String message) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(422);
		ObjectNode body = (ObjectNode) json.readTree(r.body());
		List<String> names = new ArrayList<>();
		body.get("errors").properties().forEach(e -> names.add(e.getKey()));
		assertThat(names).as("%s", r.body()).containsExactly(field);
		assertThat(body.at("/errors/" + field).asString()).as("%s", r.body()).isEqualTo(message);
	}

	static List<String> itemIds(JsonNode list) {
		List<String> out = new ArrayList<>();
		list.get("items").forEach(i -> out.add(i.get("id").asString()));
		return out;
	}

	static List<String> boardIds(JsonNode list) {
		List<String> out = new ArrayList<>();
		list.get("boards").forEach(b -> out.add(b.get("id").asString()));
		return out;
	}

	/** 첨부 행과 파일. */
	static UUID attachment(UUID post) throws Exception {
		UUID id = UUID.randomUUID();
		String stored = "attachments/2026/12/" + id;
		Path file = f.uploads.resolve(stored);
		Files.createDirectories(file.getParent());
		Files.writeString(file, "첨부");
		f.sql("INSERT INTO attachments (id, post_id, stored_path, original_name, mime_type, byte_size) "
				+ "VALUES (?, ?, ?, 'a.txt', 'text/plain', 6)", id, post, stored);
		return id;
	}

	static Path file(UUID attachment) {
		return f.uploads.resolve("attachments/2026/12/" + attachment);
	}

	static UUID comment(UUID post, UUID author) throws SQLException {
		return SearchApiTest.uuid(f, "INSERT INTO comments (post_id, author_id, body) VALUES (?, ?, '댓글') RETURNING id", post, author);
	}

	static void ago(UUID post, int minutes) throws SQLException {
		f.sql("UPDATE posts SET created_at = now() - ? * interval '1 minute' WHERE id = ?", minutes, post);
	}

	// ---- 판정(스펙 1.7 ⓐⓑⓒ, P2F-5) ----

	@Test
	void P2F_5_C_가_공개_게시판_발행_글을_섞어_숨기면_403_post_denied_이고_아무것도_바뀌지_않는다() throws Exception {
		UUID pub = board("pm-p5-pub", PUBLIC);
		UUID priv = board("pm-p5-priv", PRIVATE);
		try {
			Login c = login("pm_c");
			UUID w = writer();
			UUID mine = post(priv, w, "관리 글", "published", false);
			UUID outside = post(pub, w, "관리 글", "published", false);
			Object mineRow = row(mine);
			Object outsideRow = row(outside);
			refused(act(c.http(), "hide", mine, outside), 403, DENIED);
			assertThat(row(mine)).isEqualTo(mineRow);
			assertThat(row(outside)).isEqualTo(outsideRow);
			assertThat(logs(c.id())).containsExactly("post.denied " + outside + " hide scope");
			// 범위 안만이면 통과한다
			noContent(act(c.http(), "hide", mine));
			assertThat(one("SELECT status FROM posts WHERE id = ?", mine)).isEqualTo("hidden");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", pub, priv);
		}
	}

	@Test
	void P2F_5_C_가_공개_게시판의_비밀글_숨긴_글을_섞으면_404_post_denied_이고_없는_id_는_행이_없다() throws Exception {
		UUID pub = board("pm-p5b-pub", PUBLIC);
		UUID priv = board("pm-p5b-priv", PRIVATE);
		try {
			Login c = login("pm_c");
			UUID w = writer();
			UUID mine = post(priv, w, "관리 글", "published", false);
			UUID secret = post(pub, w, "관리 글", "published", true);
			UUID hidden = post(pub, w, "관리 글", "hidden", false);
			UUID visible = post(pub, w, "관리 글", "published", false);
			Map<UUID, Object> before = new HashMap<>();
			for (UUID id : List.of(mine, secret, hidden, visible)) {
				before.put(id, row(id));
			}
			ObjectNode missing = refused(act(c.http(), "hide", mine, UUID.randomUUID()), 404, NO_POST);
			assertThat(refused(act(c.http(), "hide", mine, secret), 404, NO_POST)).isEqualTo(missing);
			assertThat(refused(act(c.http(), "hide", mine, hidden), 404, NO_POST)).isEqualTo(missing);
			// 404 가 403 보다 앞이다(S-29)
			assertThat(refused(act(c.http(), "hide", mine, visible, secret), 404, NO_POST)).isEqualTo(missing);
			for (UUID id : before.keySet()) {
				assertThat(row(id)).isEqualTo(before.get(id));
			}
			assertThat(logs(c.id())).containsExactlyInAnyOrder("post.denied " + secret + " hide scope",
					"post.denied " + hidden + " hide scope", "post.denied " + visible + " hide scope",
					"post.denied " + secret + " hide scope");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", pub, priv);
		}
	}

	// ---- 숨김·고정·삭제(P2F-6) ----

	/** Review Focus 6: 숨긴 글은 공개 길 일곱(목록 항목·건수·게시판 안 q·통합 검색·단건·댓글 목록·첨부 내려받기)에서 빠지고 A-307 에는 남는다. */
	@Test
	void P2F_6_숨기면_공개_목록_건수_검색_게시판_안_q_단건_댓글_첨부에서_빠지고_A307_에는_남으며_보이면_돌아온다() throws Exception {
		UUID b = board("pm-p6", PUBLIC);
		try {
			Login e = login("editor");
			UUID w = writer();
			UUID target = post(b, w, "숨김낱말 글", "published", false);
			post(b, w, "다른 글", "published", false);
			comment(target, w);
			UUID file = attachment(target);
			TestHttp anonymous = f.http();
			String q = "?q=%EC%88%A8%EA%B9%80%EB%82%B1%EB%A7%90";
			noContent(act(e.http(), "hide", target));
			assertThat(publicPaths(anonymous, target, file, q)).containsExactly("목록 없음", "total 1", "q 0", "검색 0", "단건 404",
					"댓글 404", "첨부 404");
			JsonNode mod = ok(list(e.http(), "?board=" + b));
			JsonNode item = null;
			for (JsonNode i : mod.get("items")) {
				if (i.get("id").asString().equals(target.toString())) {
					item = i;
				}
			}
			assertThat(item).isNotNull();
			assertThat(item.get("status").asString()).isEqualTo("hidden");
			noContent(act(e.http(), "show", target));
			assertThat(publicPaths(anonymous, target, file, q)).containsExactly("목록 있음", "total 2", "q 1", "검색 1", "단건 200",
					"댓글 200", "첨부 200");
			// 숨긴 채로 고정해도 공개 목록에 없다
			noContent(act(e.http(), "hide", target));
			noContent(act(e.http(), "pin", target));
			assertThat(publicPaths(anonymous, target, file, q).getFirst()).isEqualTo("목록 없음");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	private static List<String> publicPaths(TestHttp h, UUID target, UUID file, String q) throws Exception {
		JsonNode l = ok(h.get("/api/boards/pm-p6/posts"));
		List<String> out = new ArrayList<>();
		out.add(itemIds(l).contains(target.toString()) ? "목록 있음" : "목록 없음");
		out.add("total " + l.get("total").asLong());
		out.add("q " + ok(h.get("/api/boards/pm-p6/posts" + q)).get("total").asLong());
		out.add("검색 " + ok(h.get("/api/search" + q)).get("total").asLong());
		out.add("단건 " + h.get("/api/boards/pm-p6/posts/" + target).statusCode());
		out.add("댓글 " + h.get("/api/boards/pm-p6/posts/" + target + "/comments").statusCode());
		out.add("첨부 " + h.get("/api/attachments/" + file).statusCode());
		return out;
	}

	@Test
	void P2F_6_고정하면_공개_목록_1쪽_맨_앞이고_풀면_제자리다() throws Exception {
		UUID b = board("pm-pin", PUBLIC);
		try {
			Login e = login("editor");
			UUID w = writer();
			List<UUID> posts = new ArrayList<>();
			for (int i = 0; i < 25; i++) {
				UUID p = post(b, w, "고정 글 " + i, "published", false);
				ago(p, 100 - i);
				posts.add(p);
			}
			UUID oldest = posts.getFirst();
			noContent(act(e.http(), "pin", oldest));
			assertThat(itemIds(ok(f.http().get("/api/boards/pm-pin/posts"))).getFirst()).isEqualTo(oldest.toString());
			noContent(act(e.http(), "unpin", oldest));
			assertThat(itemIds(ok(f.http().get("/api/boards/pm-pin/posts?page=2"))).getLast()).isEqualTo(oldest.toString());
			assertThat(itemIds(ok(f.http().get("/api/boards/pm-pin/posts"))).getFirst()).isEqualTo(posts.getLast().toString());
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	@Test
	void P2F_6_삭제는_댓글_첨부_행과_첨부_파일까지_지운다() throws Exception {
		UUID b = board("pm-del", PUBLIC);
		try {
			Login e = login("editor");
			UUID w = writer();
			List<UUID> posts = new ArrayList<>();
			List<UUID> files = new ArrayList<>();
			for (int i = 0; i < 2; i++) {
				UUID p = post(b, w, "지울 글", "published", false);
				posts.add(p);
				comment(p, w);
				comment(p, w);
				files.add(attachment(p));
				files.add(attachment(p));
			}
			noContent(act(e.http(), "delete", posts.toArray(UUID[]::new)));
			assertThat(count("SELECT count(*) FROM posts WHERE board_id = ?", b)).isZero();
			assertThat(count("SELECT count(*) FROM comments WHERE post_id IN (?, ?)", posts.get(0), posts.get(1))).isZero();
			assertThat(count("SELECT count(*) FROM attachments WHERE post_id IN (?, ?)", posts.get(0), posts.get(1))).isZero();
			assertThat(files).allSatisfy(id -> assertThat(file(id)).doesNotExist());
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	// ---- 작업 로그(P2F-7, 해석 9·13) ----

	@Test
	void P2F_7_동작은_글마다_한_행이고_요약에_제목과_본문이_없다() throws Exception {
		UUID pub = board("pm-log-pub", PUBLIC);
		UUID priv = board("pm-log-priv", PRIVATE);
		try {
			Login e = login("editor");
			UUID w = writer();
			UUID a = post(pub, w, "로그제목", "published", false);
			UUID b = post(priv, w, "로그제목", "published", false);
			f.sql("UPDATE posts SET updated_at = now() - interval '1 day' WHERE id IN (?, ?)", a, b);
			Object updatedA = one("SELECT updated_at::text FROM posts WHERE id = ?", a);
			Object updatedB = one("SELECT updated_at::text FROM posts WHERE id = ?", b);
			List<String> want = new ArrayList<>();
			// 이미 숨긴 글 숨기기도 204 이고 행이 남는다(해석 9)
			for (String action : List.of("hide", "hide", "show", "pin", "unpin")) {
				noContent(act(e.http(), action, a, b));
				want.add("post." + action + " " + a + " board=" + pub);
				want.add("post." + action + " " + b + " board=" + priv);
			}
			// 조정 동작은 가리킨 칸만 바꾼다 — updated_at 은 그대로다
			assertThat(one("SELECT updated_at::text FROM posts WHERE id = ?", a)).isEqualTo(updatedA);
			assertThat(one("SELECT updated_at::text FROM posts WHERE id = ?", b)).isEqualTo(updatedB);
			noContent(act(e.http(), "delete", b, a));
			want.add("post.delete " + a + " board=" + pub);
			want.add("post.delete " + b + " board=" + priv);
			List<String> got = logs(e.id());
			assertThat(got).containsExactlyInAnyOrderElementsOf(want);
			assertThat(got).noneMatch(l -> l.contains("로그제목") || l.contains("관리 본문"));
			assertThat(column("SELECT target_type FROM operation_logs WHERE actor_user_id = ? AND action LIKE 'post.%'", e.id()))
				.hasSize(12).containsOnly("post");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", pub, priv);
		}
	}

	// ---- 대상과 무관한 거절(스펙 1.10 예외 ①②) ----

	/** S-4·스펙 1.5: 어디에서도 post.moderate 가 없으면 처리기 첫 줄의 403 이다 — 대상에 대해 아무것도 알리지 않고 행을 남기지 않는다. */
	@Test
	void 어디에서도_post_moderate_가_없는_admin_access_보유자는_목록과_동작이_403_이고_기록이_없다() throws Exception {
		UUID pub = board("pm-none", PUBLIC);
		try {
			Login only = login("pm_a");
			UUID visible = post(pub, writer(), "관리 글", "published", false);
			Object before = row(visible);
			ObjectNode body = refused(list(only.http(), ""), 403, DENIED);
			assertThat(refused(act(only.http(), "hide", visible), 403, DENIED)).isEqualTo(body);
			assertThat(refused(act(only.http(), "hide", UUID.randomUUID()), 403, DENIED)).isEqualTo(body);
			assertThat(row(visible)).isEqualTo(before);
			assertThat(logs(only.id())).isEmpty();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", pub);
		}
	}

	/** Review Focus 8·스펙 1.10 예외 ②: 봉투가 틀리면 대상을 찾기 전에 422(UUID 가 아닌 원소는 Jackson 400). 101개 갈래는 모두 없는 id 다. */
	@Test
	void 봉투가_틀리면_422_이고_대상을_찾기_전이다() throws Exception {
		UUID pub = board("pm-env", PUBLIC);
		try {
			Login e = login("editor");
			UUID x = post(pub, writer(), "관리 글", "published", false);
			Object before = row(x);
			List<String> many = new ArrayList<>();
			while (many.size() < 101) {
				many.add(UUID.randomUUID().toString());
			}
			for (String bad : List.of("{\"action\": \"hide\"}", "{\"ids\": null, \"action\": \"hide\"}",
					"{\"ids\": [], \"action\": \"hide\"}", "{\"ids\": [null], \"action\": \"hide\"}",
					"{\"ids\": [\"" + x + "\", null], \"action\": \"hide\"}",
					"{\"ids\": [\"" + x + "\", \"" + x + "\"], \"action\": \"hide\"}",
					json.writeValueAsString(Map.of("ids", many, "action", "hide")))) {
				fieldError(e.http().post("/api/admin/posts/action", bad), "ids", IDS);
			}
			for (String bad : List.of("{\"ids\": [\"" + x + "\"], \"action\": \"edit\"}",
					"{\"ids\": [\"" + x + "\"], \"action\": \"HIDE\"}", "{\"ids\": [\"" + x + "\"]}",
					"{\"ids\": [\"" + x + "\"], \"action\": null}")) {
				fieldError(e.http().post("/api/admin/posts/action", bad), "action", ACTION);
			}
			assertThat(e.http().post("/api/admin/posts/action", "{\"ids\": [\"abc\"], \"action\": \"hide\"}").statusCode())
				.isEqualTo(400);
			// 100개는 봉투를 지나 판정으로 간다(없는 id 가 있으니 404)
			List<String> hundred = new ArrayList<>(many.subList(0, 99));
			hundred.add(x.toString());
			refused(e.http().post("/api/admin/posts/action", json.writeValueAsString(Map.of("ids", hundred, "action", "hide"))), 404,
					NO_POST);
			assertThat(row(x)).isEqualTo(before);
			assertThat(logs(e.id())).isEmpty();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", pub);
		}
	}

	// ---- 목록(스펙 7.2, A-308 꼴) ----

	/** P2D-14 꼴·S-30: boards 는 조정할 수 있는 게시판만(이름 순). 조정할 수 없는·없는 ?board= 는 같은 200 빈 목록이고 UUID 꼴이 아니면 400. */
	@Test
	void boards_는_C_에게_비공개_하나_E_에게_모든_게시판이고_조정할_수_없는_board_와_없는_board_는_같은_200_빈_목록_abc_는_400()
			throws Exception {
		UUID pub = board("pm-l-pub", PUBLIC);
		UUID priv = board("pm-l-priv", PRIVATE);
		UUID none = board("pm-l-none", List.of());
		try {
			Login c = login("pm_c");
			Login e = login("editor");
			UUID w = writer();
			f.sql("UPDATE users SET display_name = '글쓴이' WHERE id = ?", w);
			UUID inPub = post(pub, w, "공개", "published", false);
			UUID inPriv = post(priv, w, "비공개", "hidden", false);
			UUID inNone = post(none, w, "부여 없음", "published", false);
			ago(inPub, 3);
			ago(inPriv, 2);
			ago(inNone, 1);
			HttpResponse<String> raw = list(c.http(), "");
			JsonNode mine = ok(raw);
			assertThat(boardIds(mine)).containsExactly(priv.toString());
			assertThat(mine.get("boards").get(0).get("name").asString()).isEqualTo("시험");
			assertThat(itemIds(mine)).containsExactly(inPriv.toString());
			assertThat(mine.get("next").isNull()).isTrue();
			JsonNode first = mine.get("items").get(0);
			List<String> names = new ArrayList<>();
			first.properties().forEach(en -> names.add(en.getKey()));
			assertThat(names).containsExactly("id", "board_id", "title", "author_name", "status", "pinned", "secret", "created_at");
			assertThat(first.get("board_id").asString()).isEqualTo(priv.toString());
			assertThat(first.get("title").asString()).isEqualTo("비공개");
			assertThat(first.get("author_name").asString()).isEqualTo("글쓴이");
			assertThat(first.get("status").asString()).isEqualTo("hidden");
			assertThat(raw.body()).doesNotContain("@ondolith.test", "관리 본문");
			JsonNode all = ok(list(e.http(), ""));
			assertThat(boardIds(all)).containsExactlyElementsOf(column("SELECT id FROM boards ORDER BY name, id"));
			assertThat(itemIds(all)).containsExactly(inNone.toString(), inPriv.toString(), inPub.toString());
			JsonNode cannot = ok(list(c.http(), "?board=" + pub));
			assertThat(boardIds(cannot)).isEqualTo(boardIds(mine));
			assertThat(cannot.get("items").size()).isZero();
			assertThat(cannot.get("next").isNull()).isTrue();
			assertThat(ok(list(c.http(), "?board=" + UUID.randomUUID()))).isEqualTo(cannot);
			assertThat(itemIds(ok(list(c.http(), "?board=" + priv)))).containsExactly(inPriv.toString());
			assertThat(itemIds(ok(list(e.http(), "?board=" + pub)))).containsExactly(inPub.toString());
			assertThat(list(c.http(), "?board=abc").statusCode()).isEqualTo(400);
			assertThat(list(c.http(), "?before=abc").statusCode()).isEqualTo(400);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?, ?)", pub, priv, none);
		}
	}

	/** Review Focus 8: 커서가 존재 오라클이 되지 않는다 — 조정할 수 없는 글의 id 를 before 로 주면 없는 id 와 같은 빈 목록이다. */
	@Test
	void 조정할_수_없는_글을_before_로_주면_빈_목록이다() throws Exception {
		UUID pub = board("pm-cur-pub", PUBLIC);
		UUID priv = board("pm-cur-priv", PRIVATE);
		try {
			Login c = login("pm_c");
			UUID w = writer();
			UUID older = post(priv, w, "오래된", "published", false);
			UUID newer = post(priv, w, "새", "published", false);
			UUID outside = post(pub, w, "밖", "published", false);
			UUID secret = post(priv, w, "비밀글", "published", true);
			ago(older, 10);
			ago(newer, 5);
			ago(outside, 1);
			ago(secret, 1);
			assertThat(itemIds(ok(list(c.http(), "?before=" + newer)))).containsExactly(older.toString());
			JsonNode missing = ok(list(c.http(), "?before=" + UUID.randomUUID()));
			assertThat(missing.get("items").size()).isZero();
			assertThat(missing.get("next").isNull()).isTrue();
			assertThat(ok(list(c.http(), "?before=" + outside))).isEqualTo(missing);
			assertThat(ok(list(c.http(), "?before=" + secret))).isEqualTo(missing);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", pub, priv);
		}
	}

	/** 해석 15: 201행(숨긴 글 섞임)을 100·100·1 로 넘기고, 쪽마다 mb 로 시작하는 문장이 둘(BOARDS·ITEMS)이다. */
	@Test
	void P2F_8_A307_목록은_100행씩_이전_다음으로_끝까지_넘기고_질의_수가_쪽마다_같다() throws Exception {
		UUID b = board("pm-page", PUBLIC);
		try {
			Login e = login("editor");
			UUID w = writer();
			f.sql("INSERT INTO posts (board_id, author_id, title, body, body_html, status, created_at) SELECT ?, ?, '쪽 ' || g, 'a', "
					+ "'<p>a</p>', CASE WHEN g % 3 = 0 THEN 'hidden' ELSE 'published' END, now() - g * interval '1 minute' "
					+ "FROM generate_series(1, 201) g", b, w);
			List<String> newest = column("SELECT id FROM posts WHERE board_id = ? ORDER BY created_at DESC, id DESC", b);
			List<String> got = new ArrayList<>();
			String before = null;
			List<Integer> sizes = new ArrayList<>();
			do {
				long reads = SearchApiTest.reads(f, "%mb AS MATERIALIZED%");
				JsonNode page = ok(list(e.http(), "?board=" + b + (before == null ? "" : "&before=" + before)));
				assertThat(SearchApiTest.reads(f, "%mb AS MATERIALIZED%") - reads).isEqualTo(2);
				got.addAll(itemIds(page));
				sizes.add(page.get("items").size());
				before = page.get("next").isNull() ? null : page.get("next").asString();
				if (before != null) {
					assertThat(before).isEqualTo(got.getLast());
				}
			}
			while (before != null);
			assertThat(sizes).containsExactly(100, 100, 1);
			assertThat(got).isEqualTo(newest);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	// ---- 잠금·고아 파일(Review Focus 7, 해석 11·12) ----

	@Test
	void A307_은_대상_글을_id_순으로_잠근다() throws Exception {
		UUID b = board("pm-lock", PUBLIC);
		try {
			Login e = login("editor");
			UUID w = writer();
			post(b, w, "잠금 글", "published", false);
			post(b, w, "잠금 글", "published", false);
			List<String> ordered = column("SELECT id FROM posts WHERE board_id = ? ORDER BY id", b);
			UUID lo = UUID.fromString(ordered.get(0));
			UUID hi = UUID.fromString(ordered.get(1));
			CompletableFuture<HttpResponse<String>> pending;
			try (Connection holder = f.db(); Connection probe = f.db()) {
				holder.setAutoCommit(false);
				try (PreparedStatement s = holder.prepareStatement("SELECT 1 FROM posts WHERE id = ? FOR UPDATE")) {
					s.setObject(1, hi);
					s.executeQuery().close();
				}
				pending = e.http().postAsync("/api/admin/posts/action", body("hide", hi, lo), Duration.ofSeconds(20));
				f.awaitLockWaiters(1);
				// A-307 이 hi 를 기다리는 동안 lo 는 이미 쥐고 있다 — id 순으로 잠갔다
				try (PreparedStatement s = probe.prepareStatement("SELECT 1 FROM posts WHERE id = ? FOR UPDATE NOWAIT")) {
					s.setObject(1, lo);
					assertThatThrownBy(() -> s.executeQuery().close()).isInstanceOfSatisfying(SQLException.class,
							x -> assertThat(x.getSQLState()).isEqualTo("55P03"));
				}
				holder.rollback();
			}
			noContent(pending.get(20, TimeUnit.SECONDS));
			assertThat(column("SELECT status FROM posts WHERE board_id = ?", b)).containsOnly("hidden");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 해석 11: 글 행을 먼저 잠그므로 그 글에 올리는 중인 첨부(⑪ 이 글 행을 쥔 채 INSERT·파일 이동)도 경로 모으기가 보고 지운다. */
	@Test
	void A307_삭제는_진행_중인_올리기의_첨부_파일도_지운다() throws Exception {
		UUID b = board("pm-race", PUBLIC);
		try {
			Login e = login("editor");
			UUID p = post(b, writer(), "올리는 중", "published", false);
			UUID id = UUID.randomUUID();
			Path file = file(id);
			Files.createDirectories(file.getParent());
			CompletableFuture<HttpResponse<String>> pending;
			try (Connection c = f.db()) {
				c.setAutoCommit(false);
				try (PreparedStatement s = c.prepareStatement("SELECT id FROM posts WHERE id = ? FOR UPDATE")) {
					s.setObject(1, p);
					s.executeQuery().close();
				}
				try (PreparedStatement s = c.prepareStatement("INSERT INTO attachments (id, post_id, stored_path, original_name, mime_type, "
						+ "byte_size) VALUES (?, ?, ?, 'a.txt', 'text/plain', 1)")) {
					s.setObject(1, id);
					s.setObject(2, p);
					s.setString(3, "attachments/2026/12/" + id);
					s.executeUpdate();
				}
				Files.writeString(file, "a");
				pending = e.http().postAsync("/api/admin/posts/action", body("delete", p), Duration.ofSeconds(20));
				f.awaitLockWaiters(1);
				c.commit();
			}
			noContent(pending.get(20, TimeUnit.SECONDS));
			assertThat(count("SELECT count(*) FROM attachments WHERE id = ?", id)).isZero();
			assertThat(file).doesNotExist();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	// ---- 이동(스펙 7.3 move, S-32, Review Focus 4·5) ----

	/** Review Focus 4: 원래·대상 양쪽 범위가 있어야 한다. 판정 순서는 글 404 → 대상 404 → 글 403 → 대상 403 이고 어느 갈래든 아무것도 바뀌지 않는다. */
	@Test
	void P2F_5_이동_대상이_읽을_수_있지만_조정할_수_없으면_403_읽지도_못하면_없는_게시판과_같은_404_이며_post_denied_가_남는다()
			throws Exception {
		UUID pub = board("pm-mv-pub", PUBLIC);
		UUID priv = board("pm-mv-priv", PRIVATE);
		UUID none = board("pm-mv-none", List.of());
		try {
			Login c = login("pm_c");
			UUID w = writer();
			UUID mine = post(priv, w, "옮길 글", "published", false);
			UUID outside = post(pub, w, "옮길 글", "published", false);
			refused(moveTo(c.http(), pub, mine), 403, DENIED);
			assertThat(logs(c.id())).containsExactly("post.denied " + mine + " move target_scope");
			ObjectNode missing = refused(moveTo(c.http(), UUID.randomUUID(), mine), 404, NO_BOARD);
			assertThat(logs(c.id())).hasSize(1);
			assertThat(refused(moveTo(c.http(), none, mine), 404, NO_BOARD)).isEqualTo(missing);
			assertThat(logs(c.id())).hasSize(2);
			// 섞기: 글 ⓑ + 대상 ⓒ 는 대상 404 가 글 403 보다 앞이다. 범위 밖 사실마다 행이 남는다
			assertThat(refused(moveTo(c.http(), none, outside), 404, NO_BOARD)).isEqualTo(missing);
			// 글 ⓐ + 대상 ⓑ 는 403
			refused(moveTo(c.http(), pub, mine), 403, DENIED);
			assertThat(logs(c.id())).containsExactlyInAnyOrder("post.denied " + mine + " move target_scope",
					"post.denied " + mine + " move target_scope", "post.denied " + outside + " move scope",
					"post.denied " + outside + " move target_scope", "post.denied " + mine + " move target_scope");
			assertThat(boardOf(mine)).isEqualTo(priv);
			assertThat(boardOf(outside)).isEqualTo(pub);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?, ?)", pub, priv, none);
		}
	}

	@Test
	void P2F_5_양쪽_범위가_있으면_옮겨지고_post_move_요약이_from_to_이다() throws Exception {
		UUID from = board("pm-mv-from", PRIVATE);
		UUID to = board("pm-mv-to", PRIVATE);
		try {
			Login c = login("pm_c");
			UUID p = post(from, writer(), "옮길 글", "published", false);
			noContent(moveTo(c.http(), to, p));
			assertThat(boardOf(p)).isEqualTo(to);
			assertThat(logs(c.id())).containsExactly("post.move " + p + " from=" + from + " to=" + to);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", from, to);
		}
	}

	@Test
	void P2F_5_옮긴_글은_옛_슬러그의_단건_댓글_목록_댓글_작성_첨부_올리기가_404이고_새_슬러그로는_200() throws Exception {
		UUID pub = board("pm-mv-old", PUBLIC);
		UUID members = board("pm-mv-new", PostsApiTest.MEMBERS);
		try {
			f.sql("UPDATE boards SET allow_attachments = true WHERE id IN (?, ?)", pub, members);
			Login e = login("editor");
			Login w = login();
			UUID p = post(pub, w.id(), "옮길 글", "published", false);
			noContent(moveTo(e.http(), members, p));
			String old = "/api/boards/pm-mv-old/posts/" + p;
			assertThat(w.http().get(old).statusCode()).isEqualTo(404);
			assertThat(w.http().get(old + "/comments").statusCode()).isEqualTo(404);
			assertThat(w.http().post(old + "/comments", "{\"body\": \"댓글\"}").statusCode()).isEqualTo(404);
			String[] text = { "Content-Type: text/plain", "X-File-Name: a.txt", "Content-Length: 1" };
			assertThat(w.http().headersOnly("POST", old + "/attachments",
					dev.ondolithj.admin.MediaApiTest.with(dev.ondolithj.admin.MediaApiTest.auth(w.http(), true), text)))
				.isEqualTo(404);
			ok(w.http().get("/api/boards/pm-mv-new/posts/" + p));
			ok(w.http().get("/api/boards/pm-mv-new/posts/" + p + "/comments"));
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", pub, members);
		}
	}

	@Test
	void move_에_target_board_id_가_없으면_422_이고_다른_동작의_target_board_id_는_읽지_않는다() throws Exception {
		UUID pub = board("pm-mv-env", PUBLIC);
		try {
			Login e = login("editor");
			UUID p = post(pub, writer(), "옮길 글", "published", false);
			fieldError(moveTo(e.http(), null, p), "target_board_id", "옮길 게시판을 고르세요");
			assertThat(boardOf(p)).isEqualTo(pub);
			noContent(e.http().post("/api/admin/posts/action", json.writeValueAsString(Map.of("ids", List.of(p.toString()),
					"action", "hide", "target_board_id", UUID.randomUUID().toString()))));
			assertThat(one("SELECT status FROM posts WHERE id = ?", p)).isEqualTo("hidden");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", pub);
		}
	}

	/** Review Focus 5·S-26: 값은 남고 보기·목록은 대상 게시판의 정의로만 보인다. 같은 키·다른 타입이어도 보기는 jsonb 값 그대로 200 이다. */
	@Test
	void 옮긴_글의_커스텀_필드_값은_남고_대상_정의의_키만_보이며_타입이_달라도_보기는_200_이고_보내지_않은_수정은_204() throws Exception {
		UUID from = board("pm-cf-from", PUBLIC);
		UUID to = board("pm-cf-to", PUBLIC);
		try {
			f.sql("INSERT INTO board_fields (board_id, key, label, field_type, options) VALUES (?, 'price', '값', 'text', '[]'), "
					+ "(?, 'color', '색', 'select', '[\"빨강\", \"파랑\"]')", from, from);
			f.sql("INSERT INTO board_fields (board_id, key, label, field_type, show_in_list) VALUES (?, 'price', '값', 'number', true)", to);
			Login e = login("editor");
			Login w = login();
			UUID p = post(from, w.id(), "필드 글", "published", false);
			f.sql("UPDATE posts SET custom_fields = '{\"price\": \"싸다\", \"color\": \"빨강\"}'::jsonb WHERE id = ?", p);
			Object before = one("SELECT custom_fields::text FROM posts WHERE id = ?", p);
			noContent(moveTo(e.http(), to, p));
			assertThat(one("SELECT custom_fields::text FROM posts WHERE id = ?", p)).isEqualTo(before);
			JsonNode view = ok(w.http().get("/api/boards/pm-cf-to/posts/" + p));
			assertThat(view.get("custom_fields")).isEqualTo(json.readTree("{\"price\": \"싸다\"}"));
			ok(w.http().get("/api/boards/pm-cf-to/posts"));
			noContent(w.http().post("/api/boards/pm-cf-to/posts/" + p, "{\"title\": \"필드 글\", \"body_html\": \"<p>고침</p>\"}"));
			assertThat(one("SELECT custom_fields::text FROM posts WHERE id = ?", p)).isEqualTo(before);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", from, to);
		}
	}

	/** Review Focus 5·S-12·S-14: 비밀은 풀지 않고, 댓글·첨부를 받지 않는 게시판으로 옮겨도 기존 댓글·첨부가 따라간다. */
	@Test
	void 비밀글을_비밀글을_받지_않는_게시판으로_옮겨도_비밀이고_댓글과_첨부가_따라간다() throws Exception {
		UUID from = board("pm-sec-from", PUBLIC);
		UUID to = board("pm-sec-to", PUBLIC);
		try {
			f.sql("UPDATE boards SET allow_secret = true, allow_attachments = true WHERE id = ?", from);
			f.sql("UPDATE boards SET allow_secret = false, allow_comments = false, allow_attachments = false WHERE id = ?", to);
			Login e = login("editor");
			Login w = login();
			UUID p = post(from, w.id(), "비밀 글", "published", true);
			UUID c = comment(p, w.id());
			UUID file = attachment(p);
			noContent(moveTo(e.http(), to, p));
			assertThat(one("SELECT is_secret FROM posts WHERE id = ?", p)).isEqualTo(true);
			JsonNode comments = ok(w.http().get("/api/boards/pm-sec-to/posts/" + p + "/comments"));
			assertThat(comments.get("items").get(0).get("id").asString()).isEqualTo(c.toString());
			assertThat(w.http().get("/api/attachments/" + file).statusCode()).isEqualTo(200);
			// 작성자가 아닌 회원에게는 여전히 보이지 않는다
			assertThat(login().http().get("/api/boards/pm-sec-to/posts/" + p).statusCode()).isEqualTo(404);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", from, to);
		}
	}

	/** Review Focus 5·해석 10: 판정 뒤 대상 게시판이 지워지면 UPDATE 의 FK 검사가 23503 이다 — 500 이 아니라 없는 게시판의 404 이고 롤백된다. */
	@Test
	void 이동_중_대상_게시판이_지워지면_404_이고_아무것도_바뀌지_않는다() throws Exception {
		UUID from = board("pm-fk-from", PUBLIC);
		UUID to = board("pm-fk-to", PUBLIC);
		try {
			Login e = login("editor");
			UUID p = post(from, writer(), "옮길 글", "published", false);
			CompletableFuture<HttpResponse<String>> pending;
			try (Connection c = f.db()) {
				c.setAutoCommit(false);
				try (PreparedStatement s = c.prepareStatement("DELETE FROM boards WHERE id = ?")) {
					s.setObject(1, to);
					s.executeUpdate();
				}
				pending = e.http().postAsync("/api/admin/posts/action", move(to, p), Duration.ofSeconds(20));
				f.awaitLockWaiters(1);
				c.commit();
			}
			refused(pending.get(20, TimeUnit.SECONDS), 404, NO_BOARD);
			assertThat(boardOf(p)).isEqualTo(from);
			assertThat(logs(e.id())).isEmpty();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", from, to);
		}
	}

	/**
	 * 주 세션 Ruling (나): A-305 게시판 삭제가 그 게시판 글을 id 순으로 먼저 잠근 뒤 경로를 모은다. A-307 이 A 의 글을 잠그고 B 로 옮기는 중에 A 를
	 * 지우면, 삭제는 그 글을 기다렸다가 옮겨 간 뒤의 행을 건너뛴다 — 옮긴 글의 첨부 행·파일이 남고, A 에 남은 글의 파일만 지워진다. 잠금이 없으면
	 * 경로를 먼저 모아 옮긴 글의 파일까지 지운다(행은 B 에 남고 파일만 없다).
	 */
	@Test
	void 게시판_삭제와_겹친_이동은_옮긴_글의_첨부_파일을_지우지_않는다() throws Exception {
		UUID a = board("pm-bd-a", PUBLIC);
		UUID b = board("pm-bd-b", PUBLIC);
		try {
			Login admin = login("admin");
			UUID w = writer();
			UUID moved = post(a, w, "옮길 글", "published", false);
			UUID stay = post(a, w, "남을 글", "published", false);
			UUID movedFile = attachment(moved);
			UUID stayFile = attachment(stay);
			CompletableFuture<HttpResponse<String>> pending;
			try (Connection c = f.db()) {
				c.setAutoCommit(false);
				// A-307 이동과 같은 차례: 대상 글 행을 id 순으로 잠그고 옮긴다(커밋 전)
				try (PreparedStatement s = c.prepareStatement("SELECT id FROM posts WHERE id = ? ORDER BY id FOR UPDATE")) {
					s.setObject(1, moved);
					s.executeQuery().close();
				}
				try (PreparedStatement s = c.prepareStatement("UPDATE posts SET board_id = ? WHERE id = ?")) {
					s.setObject(1, b);
					s.setObject(2, moved);
					s.executeUpdate();
				}
				pending = admin.http().postAsync("/api/admin/boards/" + a + "/delete", "", Duration.ofSeconds(20));
				f.awaitLockWaiters(1);
				c.commit();
			}
			noContent(pending.get(20, TimeUnit.SECONDS));
			assertThat(boardOf(moved)).isEqualTo(b);
			assertThat(count("SELECT count(*) FROM attachments WHERE id = ?", movedFile)).isEqualTo(1);
			assertThat(file(movedFile)).exists();
			assertThat(count("SELECT count(*) FROM attachments WHERE id = ?", stayFile)).isZero();
			assertThat(file(stayFile)).doesNotExist();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", a, b);
		}
	}

	/**
	 * 교착 없음(주 세션 Ruling (나)): 이동은 글 행 → 대상 게시판(UPDATE 의 FK 검사) 차례로 잡고, 고친 게시판 삭제도 글 행(id 순) → 게시판 행 차례다.
	 * 원시 연결이 고친 삭제처럼 대상 게시판 T 의 글 t 를 쥔 채, [p(다른 게시판), t] 를 T 로 옮기는 A-307 을 보낸다. A-307 은 t 를 기다리기만 하고
	 * 게시판 행은 쥐지 않으므로 원시 연결의 DELETE 가 막히지 않는다 — 커밋 뒤 t 가 없어 A-307 은 404 이고 p 는 그대로다(40P01·500 이 아니다).
	 */
	@Test
	void 이동과_대상_게시판_삭제가_겹쳐도_교착이_아니다() throws Exception {
		UUID a = board("pm-dl-a", PUBLIC);
		UUID t = board("pm-dl-t", PUBLIC);
		try {
			Login e = login("editor");
			UUID w = writer();
			UUID p = post(a, w, "옮길 글", "published", false);
			UUID inT = post(t, w, "대상 게시판 글", "published", false);
			CompletableFuture<HttpResponse<String>> pending;
			try (Connection c = f.db()) {
				c.setAutoCommit(false);
				try (PreparedStatement s = c.prepareStatement("SELECT id FROM posts WHERE board_id = ? ORDER BY id FOR UPDATE")) {
					s.setObject(1, t);
					s.executeQuery().close();
				}
				pending = e.http().postAsync("/api/admin/posts/action", move(t, p, inT), Duration.ofSeconds(20));
				f.awaitLockWaiters(1);
				try (PreparedStatement s = c.prepareStatement("DELETE FROM boards WHERE id = ?")) {
					s.setQueryTimeout(10);
					s.setObject(1, t);
					s.executeUpdate();
				}
				c.commit();
			}
			refused(pending.get(20, TimeUnit.SECONDS), 404, NO_POST);
			assertThat(boardOf(p)).isEqualTo(a);
			assertThat(logs(e.id())).isEmpty();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", a, t);
		}
	}
}
