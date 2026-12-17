package dev.ondolithj.board;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.shared.Seal;
import fixture.turnstile.FakeTurnstile;
import java.net.http.HttpResponse;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 공개 댓글(Phase 2 스펙 5.3·5.4, P-208~210). 목록은 부모 글의 공개 모드를 따른다 — 요청자 열 전부의 판정은 BoardReadMatrixTest 가 본다. 시험이
 * SQL 로 넣은 게시판은 그 시험의 finally 에서 지운다(글·댓글은 CASCADE).
 */
class CommentsApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	/** 원문 D15 2.4 「프리셋의 정확한 구성」의 공개 행(역할 키 권한 키). */
	static final List<String> PUBLIC = List.of("anonymous post.read", "member post.read", "member post.write",
			"member comment.write", "operator post.moderate", "operator comment.moderate");

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		f.start(false);
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	record Login(UUID id, TestHttp http) {
	}

	static Login login(String... roles) throws Exception {
		String email = "comments" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = f.user(email, roles);
		return new Login(id, f.loginAs(email));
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

	/** 공개 프리셋 게시판(SQL). */
	static UUID board(String slug) throws SQLException {
		UUID id = uuid("INSERT INTO boards (slug, name) VALUES (?, '시험') RETURNING id", slug);
		for (String row : PUBLIC) {
			String[] rk = row.split(" ");
			uuid("INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT r.id, p.id, ? FROM roles r, permissions p "
					+ "WHERE r.key = ? AND p.key = ? RETURNING id", id, rk[0], rk[1]);
		}
		return id;
	}

	static UUID post(UUID board, UUID author) throws SQLException {
		return uuid("INSERT INTO posts (board_id, author_id, title, body, body_html) VALUES (?, ?, '글', 'a', '<p>a</p>') RETURNING id",
				board, author);
	}

	/** SQL 댓글. 작성 시각은 minutesAgo 분 전이다. */
	static UUID comment(UUID post, UUID parent, UUID author, String body, int minutesAgo) throws SQLException {
		return uuid("INSERT INTO comments (post_id, parent_id, author_id, body, created_at, updated_at) "
				+ "VALUES (?, ?::uuid, ?::uuid, ?, ?, ?) RETURNING id", post, parent, author, body,
				OffsetDateTime.now().minusMinutes(minutesAgo), OffsetDateTime.now().minusMinutes(minutesAgo));
	}

	static void tombstone(UUID comment) throws SQLException {
		f.sql("UPDATE comments SET deleted_at = now(), body = '' WHERE id = ?", comment);
	}

	static HttpResponse<String> list(TestHttp http, String slug, UUID post) throws Exception {
		return http.get("/api/boards/" + slug + "/posts/" + post + "/comments");
	}

	static JsonNode ok(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(200);
		return json.readTree(r.body());
	}

	static List<String> names(JsonNode node) {
		List<String> out = new ArrayList<>();
		node.properties().forEach(e -> out.add(e.getKey()));
		return out;
	}

	static List<String> ids(JsonNode list) {
		List<String> out = new ArrayList<>();
		list.get("items").forEach(i -> out.add(i.get("id").asString()));
		return out;
	}

	/** 댓글 id → can.edit. */
	static Map<String, Boolean> edits(JsonNode list) {
		Map<String, Boolean> out = new HashMap<>();
		list.get("items").forEach(i -> {
			assertThat(i.at("/can/edit").isBoolean()).as("%s", i).isTrue();
			out.put(i.get("id").asString(), i.at("/can/edit").asBoolean());
		});
		return out;
	}

	// ---- 쓰기 도우미 ----

	static final String VERIFY = "auth.email_verification_required";

	static final String GATE = "이메일을 확인한 뒤 쓸 수 있습니다";

	static final String NO_POST = "글을 찾을 수 없습니다";

	static final String NO_COMMENT = "댓글을 찾을 수 없습니다";

	static final String NO_PARENT = "답글을 달 수 없는 댓글입니다";

	static final String CLOSED = "댓글을 받지 않는 게시판입니다";

	/** 범위 행을 글자로 준 게시판(SQL). */
	static UUID board(String slug, List<String> rows) throws SQLException {
		UUID id = uuid("INSERT INTO boards (slug, name) VALUES (?, '시험') RETURNING id", slug);
		for (String row : rows) {
			String[] rk = row.split(" ");
			uuid("INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT r.id, p.id, ? FROM roles r, permissions p "
					+ "WHERE r.key = ? AND p.key = ? RETURNING id", id, rk[0], rk[1]);
		}
		return id;
	}

	/** 작성 본문(JSON). parentId 가 null 이면 칸을 null 로 보낸다. */
	static String input(String body, UUID parentId) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("body", body);
		m.put("parent_id", parentId);
		return json.writeValueAsString(m);
	}

	static String body(String body) {
		return json.writeValueAsString(Map.of("body", body));
	}

	static HttpResponse<String> write(TestHttp http, String slug, UUID post, String body) throws Exception {
		return http.post("/api/boards/" + slug + "/posts/" + post + "/comments", body);
	}

	static HttpResponse<String> edit(TestHttp http, UUID comment, String body) throws Exception {
		return http.post("/api/comments/" + comment, body);
	}

	static HttpResponse<String> remove(TestHttp http, UUID comment) throws Exception {
		return http.post("/api/comments/" + comment + "/delete", "");
	}

	static UUID created(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(201);
		JsonNode body = json.readTree(r.body());
		assertThat(names(body)).containsExactly("id");
		return UUID.fromString(body.get("id").asString());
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

	static ObjectNode noPost(HttpResponse<String> r) {
		return refused(r, 404, NO_POST);
	}

	static ObjectNode noComment(HttpResponse<String> r) {
		return refused(r, 404, NO_COMMENT);
	}

	/** 422 의 errors 가 정확히 그 칸 하나다. 몸에서 instance 만 뺀 것을 돌려준다. */
	static ObjectNode fieldError(HttpResponse<String> r, String field, String message) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(422);
		ObjectNode body = (ObjectNode) json.readTree(r.body());
		assertThat(names(body.get("errors"))).as("%s", r.body()).containsExactly(field);
		assertThat(body.at("/errors/" + field).asString()).as("%s", r.body()).isEqualTo(message);
		body.remove("instance");
		return body;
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

	/** 댓글 행 전부(글자). 없으면 null. */
	static Object row(UUID comment) throws SQLException {
		return one("SELECT row(post_id, parent_id, author_id, body, deleted_at, created_at, updated_at)::text FROM comments WHERE id = ?",
				comment);
	}

	static long count(UUID post) throws SQLException {
		return (Long) one("SELECT count(*) FROM comments WHERE post_id = ?", post);
	}

	/** 그 계정이 남긴 작업 로그 행 수(로그인 행은 뺀다). */
	static long logs(UUID actor) throws SQLException {
		return (Long) one("SELECT count(*) FROM operation_logs WHERE actor_user_id = ? AND action <> 'auth.login'", actor);
	}

	/** 인증 필수 켬(설정 행 없음이 기본값)에서 이미 로그인한 계정을 미인증으로 바꾼다(PostsApiTest 와 같다). */
	static void unverify(UUID user) throws SQLException {
		f.sql("DELETE FROM settings WHERE key = ?", VERIFY);
		f.sql("UPDATE users SET email_verified_at = NULL WHERE id = ?", user);
	}

	static void reverify(UUID user) throws SQLException {
		f.sql("DELETE FROM settings WHERE key = ?", VERIFY);
		f.sql("UPDATE users SET email_verified_at = now() WHERE id = ?", user);
	}

	// ---- 목록(P-208, 스펙 5.4) ----

	@Test
	void 댓글_목록은_최상위_작성_순_답글은_부모_아래_작성_순이고_툼스톤은_빈_본문과_이름_null() throws Exception {
		UUID b = board("cm-order");
		try {
			Login w = login();
			f.sql("UPDATE users SET display_name = '글쓴이' WHERE id = ?", w.id());
			UUID p = post(b, w.id());
			// 작성 시각을 엇갈리게 둔다 — 작성 시각만으로 줄 세우면 A B a1 b1 a2 C c1 이다
			UUID a = comment(p, null, w.id(), "A", 10);
			UUID bb = comment(p, null, w.id(), "B", 8);
			UUID a1 = comment(p, a, w.id(), "a1", 7);
			UUID b1 = comment(p, bb, w.id(), "b1", 6);
			UUID a2 = comment(p, a, w.id(), "a2", 5);
			UUID c = comment(p, null, w.id(), "C", 4);
			UUID c1 = comment(p, c, w.id(), "c1", 3);
			tombstone(c);
			JsonNode l = ok(list(f.http(), "cm-order", p));
			assertThat(ids(l)).containsExactly(a.toString(), a1.toString(), a2.toString(), bb.toString(), b1.toString(), c.toString(),
					c1.toString());
			List<String> bodies = new ArrayList<>();
			l.get("items").forEach(i -> bodies.add(i.get("body").asString()));
			assertThat(bodies).containsExactly("A", "a1", "a2", "B", "b1", "", "c1");
			JsonNode items = l.get("items");
			JsonNode dead = items.get(5);
			assertThat(dead.get("deleted").asBoolean()).isTrue();
			assertThat(dead.get("author_name").isNull()).as("%s", dead).isTrue();
			assertThat(dead.get("parent_id").isNull()).isTrue();
			for (int i : List.of(0, 1, 2, 3, 4, 6)) {
				assertThat(items.get(i).get("deleted").asBoolean()).as("%d", i).isFalse();
				assertThat(items.get(i).get("author_name").asString()).as("%d", i).isEqualTo("글쓴이");
			}
			assertThat(items.get(1).get("parent_id").asString()).isEqualTo(a.toString());
			assertThat(items.get(6).get("parent_id").asString()).isEqualTo(c.toString());
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 작성자의 살아 있는 댓글만 참이다 — 툼스톤은 작성자에게도 거짓, superuser 도 남의 댓글은 거짓(A-308 몫), 익명은 모두 거짓. */
	@Test
	void can_edit_은_자기_살아_있는_댓글만() throws Exception {
		UUID b = board("cm-can");
		try {
			Login w = login();
			Login other = login();
			Login admin = login("admin");
			UUID p = post(b, w.id());
			UUID mine = comment(p, null, w.id(), "내 것", 3);
			UUID dead = comment(p, null, w.id(), "지울 것", 2);
			UUID reply = comment(p, dead, other.id(), "남의 답글", 1);
			tombstone(dead);
			assertThat(edits(ok(list(w.http(), "cm-can", p)))).containsExactlyInAnyOrderEntriesOf(
					Map.of(mine.toString(), true, dead.toString(), false, reply.toString(), false));
			assertThat(edits(ok(list(other.http(), "cm-can", p)))).containsExactlyInAnyOrderEntriesOf(
					Map.of(mine.toString(), false, dead.toString(), false, reply.toString(), true));
			for (TestHttp h : List.of(f.http(), admin.http())) {
				assertThat(edits(ok(list(h, "cm-can", p)))).containsExactlyInAnyOrderEntriesOf(
						Map.of(mine.toString(), false, dead.toString(), false, reply.toString(), false));
			}
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** BQ25: 작성자 표시는 표시 이름뿐이다. 비었거나 작성자가 지워졌으면 null 이고, 이메일은 어디에도 없다. */
	@Test
	void 표시_이름이_빈_작성자는_null_이고_응답에_이메일이_없다() throws Exception {
		UUID b = board("cm-name");
		try {
			Login named = login();
			f.sql("UPDATE users SET display_name = '이름 있음' WHERE id = ?", named.id());
			Login blank = login();
			UUID gone = f.user("comments" + SEQ.incrementAndGet() + "@ondolith.test");
			UUID p = post(b, named.id());
			comment(p, null, named.id(), "이름", 3);
			comment(p, null, blank.id(), "빈 이름", 2);
			comment(p, null, gone, "지운 계정", 1);
			f.sql("DELETE FROM users WHERE id = ?", gone);
			HttpResponse<String> r = list(blank.http(), "cm-name", p);
			Map<String, JsonNode> byBody = new HashMap<>();
			ok(r).get("items").forEach(i -> byBody.put(i.get("body").asString(), i.get("author_name")));
			assertThat(byBody.get("이름").asString()).isEqualTo("이름 있음");
			assertThat(byBody.get("빈 이름").isNull()).isTrue();
			assertThat(byBody.get("지운 계정").isNull()).isTrue();
			assertThat(r.body()).doesNotContain("@ondolith.test", "email");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	@Test
	void 글은_있고_댓글이_없으면_빈_목록() throws Exception {
		UUID b = board("cm-empty");
		try {
			UUID p = post(b, login().id());
			JsonNode l = ok(list(f.http(), "cm-empty", p));
			assertThat(names(l)).containsExactly("items");
			assertThat(l.get("items").isArray()).isTrue();
			assertThat(l.get("items").size()).isZero();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** S-14: 끄면 작성만 막는다 — 기존 댓글은 그대로 보인다. */
	@Test
	void P2D_5_allow_comments_를_꺼도_기존_댓글_목록은_200() throws Exception {
		UUID b = board("cm-off-list");
		try {
			Login w = login();
			UUID p = post(b, w.id());
			UUID c = comment(p, null, w.id(), "남는 댓글", 1);
			f.sql("UPDATE boards SET allow_comments = false WHERE id = ?", b);
			assertThat(ids(ok(list(f.http(), "cm-off-list", p)))).containsExactly(c.toString());
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 2-D 계획 「응답·요청 칸」: 댓글 항목은 여덟 칸이고 can 은 edit 하나다. 글 id·작성자 id·삭제 시각은 내보내지 않는다. */
	@Test
	void 항목_칸이_정확하다() throws Exception {
		UUID b = board("cm-cols");
		try {
			Login w = login();
			UUID p = post(b, w.id());
			UUID top = comment(p, null, w.id(), "위", 2);
			comment(p, top, w.id(), "아래", 1);
			JsonNode l = ok(list(w.http(), "cm-cols", p));
			for (JsonNode i : l.get("items")) {
				assertThat(names(i)).containsExactly("id", "parent_id", "author_name", "body", "created_at", "updated_at", "deleted",
						"can");
				assertThat(names(i.get("can"))).containsExactly("edit");
				assertThat(OffsetDateTime.parse(i.get("created_at").asString())).isBefore(OffsetDateTime.now());
				assertThat(OffsetDateTime.parse(i.get("updated_at").asString())).isBefore(OffsetDateTime.now());
			}
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	// ---- 쓰기(P-208 작성, P-209 본인 수정, P-210 본인 삭제 — 스펙 5.4) ----

	/** P2D-1: 부모는 같은 글의 최상위·툼스톤 아닌 댓글뿐이다. 다른 글·답글(2단계)·툼스톤·없는 id 를 가르지 않는 같은 422 이고 행이 늘지 않는다. */
	@Test
	void P2D_1_parent_id_가_다른_글의_댓글_답글_툼스톤_없는_id_면_같은_422() throws Exception {
		UUID b = board("cm-p1");
		try {
			Login w = login();
			UUID p = post(b, w.id());
			UUID q = post(b, w.id());
			UUID elsewhere = comment(q, null, w.id(), "다른 글", 5);
			UUID top = comment(p, null, w.id(), "최상위", 4);
			UUID reply = comment(p, top, w.id(), "답글", 3);
			UUID dead = comment(p, null, w.id(), "툼스톤", 2);
			comment(p, dead, w.id(), "툼스톤 아래", 1);
			tombstone(dead);
			List<ObjectNode> bodies = new ArrayList<>();
			for (UUID parent : List.of(elsewhere, reply, dead, UUID.randomUUID())) {
				bodies.add(fieldError(write(w.http(), "cm-p1", p, input("답", parent)), "parent_id", NO_PARENT));
			}
			assertThat(bodies).allSatisfy(x -> assertThat(x).isEqualTo(bodies.getFirst()));
			assertThat(count(p)).isEqualTo(4);
			assertThat(count(q)).isEqualTo(1);
			UUID made = created(write(w.http(), "cm-p1", p, input("답", top)));
			assertThat(one("SELECT parent_id FROM comments WHERE id = ?", made)).isEqualTo(top);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** P2D-2·S-15: 자식이 있으면 툼스톤(body '', deleted_at, 작성자 그대로), 없으면 행 삭제. 답글은 툼스톤 아래 그대로다. 작업 로그는 없다(1.8). */
	@Test
	void P2D_2_자식_있는_댓글의_본인_삭제는_툼스톤_자식_없으면_행_삭제() throws Exception {
		UUID b = board("cm-p2");
		try {
			Login w = login();
			Login other = login();
			UUID p = post(b, w.id());
			UUID parent = comment(p, null, w.id(), "부모", 3);
			UUID reply = comment(p, parent, other.id(), "답글", 2);
			UUID lone = comment(p, null, w.id(), "혼자", 1);
			noContent(remove(w.http(), lone));
			assertThat(row(lone)).isNull();
			noContent(remove(w.http(), parent));
			assertThat(one("SELECT body FROM comments WHERE id = ?", parent)).isEqualTo("");
			assertThat(one("SELECT deleted_at IS NOT NULL FROM comments WHERE id = ?", parent)).isEqualTo(true);
			assertThat(one("SELECT author_id FROM comments WHERE id = ?", parent)).isEqualTo(w.id());
			JsonNode l = ok(list(f.http(), "cm-p2", p));
			assertThat(ids(l)).containsExactly(parent.toString(), reply.toString());
			assertThat(l.get("items").get(0).get("deleted").asBoolean()).isTrue();
			assertThat(l.get("items").get(1).get("body").asString()).isEqualTo("답글");
			assertThat(logs(w.id())).isZero();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/**
	 * P2D-2 경쟁(2-D 계획 해석 9): DELETE 먼저인 구현에는 확인과 지우기 사이에 틈이 없어, 시험 전용 BEFORE DELETE 트리거가 지울 행의 답글을 그
	 * 순간에 넣는다. 바깥 DELETE 의 NO ACTION 검사가 23503 이면 처리기가 툼스톤으로 바꾼다 — 500 이 아니다. 끼운 답글은 실패한 DELETE 와 같은
	 * 문장이라 함께 되돌려지므로 툼스톤만 본다.
	 */
	@Test
	void P2D_2_DELETE_직전에_끼운_답글도_500_이_아니라_툼스톤() throws Exception {
		UUID b = board("cm-race");
		f.sql("CREATE FUNCTION cm_race() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
				+ "INSERT INTO comments (post_id, parent_id, body) VALUES (OLD.post_id, OLD.id, '끼운 답글'); RETURN OLD; END $$");
		f.sql("CREATE TRIGGER cm_race BEFORE DELETE ON comments FOR EACH ROW WHEN (OLD.body = '경쟁') EXECUTE FUNCTION cm_race()");
		try {
			Login w = login();
			UUID p = post(b, w.id());
			UUID c = comment(p, null, w.id(), "경쟁", 1);
			noContent(remove(w.http(), c));
			assertThat(one("SELECT deleted_at IS NOT NULL AND body = '' FROM comments WHERE id = ?", c)).isEqualTo(true);
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS cm_race ON comments");
			f.sql("DROP FUNCTION IF EXISTS cm_race()");
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** P2D-5·S-14: 끄면 작성만 409 다(본인 수정·삭제는 된다). 미인증 계정에게는 409 가 아니라 관문 403 이다(1.10 — 권한이 상태보다 앞). */
	@Test
	void P2D_5_allow_comments_끔은_작성_409_이고_미인증은_409_가_아니라_관문_403() throws Exception {
		UUID b = board("cm-p5");
		Login w = login();
		try {
			UUID p = post(b, w.id());
			UUID mine = comment(p, null, w.id(), "내 것", 2);
			UUID gone = comment(p, null, w.id(), "지울 것", 1);
			f.sql("UPDATE boards SET allow_comments = false WHERE id = ?", b);
			refused(write(w.http(), "cm-p5", p, input("새 댓글", null)), 409, CLOSED);
			unverify(w.id());
			refused(write(w.http(), "cm-p5", p, input("새 댓글", null)), 403, GATE);
			reverify(w.id());
			assertThat(count(p)).isEqualTo(2);
			noContent(edit(w.http(), mine, body("고친 댓글")));
			assertThat(one("SELECT body FROM comments WHERE id = ?", mine)).isEqualTo("고친 댓글");
			noContent(remove(w.http(), gone));
			assertThat(count(p)).isEqualTo(1);
		}
		finally {
			reverify(w.id());
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** P2D-6: 미인증 작성 403, 익명 401, 2,001자·공백만·NUL 422(2,000자는 201). 관문은 작성만이다 — 미인증 계정의 본인 수정은 204(BQ26). */
	@Test
	void P2D_6_미인증_작성_403_익명_401_2001자_공백만_NUL_422() throws Exception {
		UUID b = board("cm-p6");
		Login w = login();
		try {
			UUID p = post(b, w.id());
			UUID mine = comment(p, null, w.id(), "내 것", 1);
			unverify(w.id());
			refused(write(w.http(), "cm-p6", p, input("새 댓글", null)), 403, GATE);
			noContent(edit(w.http(), mine, body("미인증 수정")));
			reverify(w.id());
			assertThat(write(f.http(), "cm-p6", p, input("익명", null)).statusCode()).isEqualTo(401);
			fieldError(write(w.http(), "cm-p6", p, input("가".repeat(2001), null)), "body", "2,000자 이하");
			fieldError(write(w.http(), "cm-p6", p, input("  ", null)), "body", "필수입니다");
			fieldError(write(w.http(), "cm-p6", p, input(null, null)), "body", "필수입니다");
			fieldError(write(w.http(), "cm-p6", p, "{\"body\":\"a\\u0000b\"}"), "body", "쓸 수 없는 문자가 있습니다");
			fieldError(edit(w.http(), mine, body("가".repeat(2001))), "body", "2,000자 이하");
			fieldError(edit(w.http(), mine, body(" ")), "body", "필수입니다");
			assertThat(count(p)).isEqualTo(1);
			assertThat(one("SELECT body FROM comments WHERE id = ?", mine)).isEqualTo("미인증 수정");
			UUID made = created(write(w.http(), "cm-p6", p, input("가".repeat(2000), null)));
			assertThat(one("SELECT length(body) FROM comments WHERE id = ?", made)).isEqualTo(2000);
		}
		finally {
			reverify(w.id());
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** P2D-7·S-3: 남의 댓글, 숨긴 글·못 읽게 된 게시판의 자기 댓글, 없는 댓글의 수정·삭제는 같은 404 이고 행이 그대로다. */
	@Test
	void P2D_7_남의_댓글_숨긴_글_못_읽게_된_게시판의_자기_댓글_수정_삭제는_404이고_행이_그대로() throws Exception {
		UUID b = board("cm-p7");
		UUID lostBoard = board("cm-p7-lost");
		try {
			Login w = login();
			Login other = login();
			UUID p = post(b, w.id());
			UUID theirs = comment(p, null, other.id(), "남의 것", 3);
			UUID hidden = post(b, w.id());
			UUID onHidden = comment(hidden, null, w.id(), "숨길 글의 내 것", 2);
			f.sql("UPDATE posts SET status = 'hidden' WHERE id = ?", hidden);
			UUID lost = post(lostBoard, w.id());
			UUID onLost = comment(lost, null, w.id(), "못 읽게 될 게시판의 내 것", 1);
			f.sql("DELETE FROM role_permissions WHERE board_id = ? AND role_id IN (SELECT id FROM roles WHERE key IN ('anonymous', 'member'))",
					lostBoard);
			ObjectNode missing = noComment(edit(w.http(), UUID.randomUUID(), body("고침")));
			for (UUID c : List.of(theirs, onHidden, onLost)) {
				Object before = row(c);
				assertThat(noComment(edit(w.http(), c, body("고침")))).as("%s", c).isEqualTo(missing);
				assertThat(noComment(remove(w.http(), c))).as("%s", c).isEqualTo(missing);
				assertThat(row(c)).as("%s", c).isEqualTo(before);
			}
			assertThat(noComment(remove(w.http(), UUID.randomUUID()))).isEqualTo(missing);
			// 대조: 같은 요청자가 읽을 수 있는 자기 댓글은 고쳐진다
			noContent(edit(w.http(), comment(p, null, w.id(), "내 것", 0), body("고침")));
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", b, lostBoard);
		}
	}

	/** P2D-7·스펙 1.2 주소 묶음: 글의 게시판이 아닌 슬러그·옮긴 글의 옛 슬러그로 보낸 작성은 없는 글과 같은 404 이고 행이 없다. superuser 도. */
	@Test
	void P2D_7_다른_슬러그_옮긴_글의_옛_슬러그로_보낸_작성은_404이고_행이_없다() throws Exception {
		UUID b = board("cm-p7s");
		UUID o = board("cm-p7s-o");
		try {
			Login w = login();
			Login admin = login("admin");
			UUID p = post(b, w.id());
			UUID moved = post(b, w.id());
			f.sql("UPDATE posts SET board_id = ? WHERE id = ?", o, moved);
			ObjectNode missing = noPost(write(w.http(), "cm-p7s", UUID.randomUUID(), input("댓글", null)));
			for (Login who : List.of(w, admin)) {
				assertThat(noPost(write(who.http(), "cm-p7s-o", p, input("댓글", null)))).isEqualTo(missing);
				assertThat(noPost(write(who.http(), "cm-p7s", moved, input("댓글", null)))).isEqualTo(missing);
			}
			assertThat(count(p) + count(moved)).isZero();
			created(write(w.http(), "cm-p7s-o", moved, input("댓글", null)));
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", b, o);
		}
	}

	/**
	 * 스펙 1.10 판정 순서: 존재 404 → 관문 403 → 상태 409 → 입력 422. 쓸 수 없는 글(comment.write 없는 게시판·숨긴 글·읽을 수 없는 비밀글·
	 * 형식이 틀린 슬러그)은 미인증 계정에게도 틀린 본문에도 없는 글과 같은 404 다.
	 */
	@Test
	void 판정_순서는_404_관문_409_422_이고_쓸_수_없는_글은_미인증에게도_틀린_본문에도_404() throws Exception {
		UUID pub = board("cm-ord");
		UUID readOnly = board("cm-ord-ro", List.of("anonymous post.read", "member post.read"));
		Login w = login();
		try {
			Login other = login();
			UUID open = post(pub, other.id());
			UUID ro = post(readOnly, other.id());
			UUID hidden = post(pub, other.id());
			f.sql("UPDATE posts SET status = 'hidden' WHERE id = ?", hidden);
			UUID secret = post(pub, other.id());
			f.sql("UPDATE posts SET is_secret = true WHERE id = ?", secret);
			unverify(w.id());
			String bad = input("", null);
			ObjectNode missing = noPost(write(w.http(), "cm-ord", UUID.randomUUID(), bad));
			assertThat(noPost(write(w.http(), "cm-ord-ro", ro, bad))).isEqualTo(missing);
			assertThat(noPost(write(w.http(), "cm-ord", hidden, bad))).isEqualTo(missing);
			assertThat(noPost(write(w.http(), "cm-ord", secret, bad))).isEqualTo(missing);
			assertThat(noPost(write(w.http(), "CM-ORD", open, bad))).isEqualTo(missing);
			f.sql("UPDATE boards SET allow_comments = false WHERE id = ?", pub);
			refused(write(w.http(), "cm-ord", open, bad), 403, GATE);
			reverify(w.id());
			refused(write(w.http(), "cm-ord", open, bad), 409, CLOSED);
			f.sql("UPDATE boards SET allow_comments = true WHERE id = ?", pub);
			fieldError(write(w.http(), "cm-ord", open, bad), "body", "필수입니다");
			assertThat(count(open) + count(ro) + count(hidden) + count(secret)).isZero();
		}
		finally {
			reverify(w.id());
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", pub, readOnly);
		}
	}

	/** 스펙 5.4: 툼스톤은 본인 술어(deleted_at IS NULL)를 지나지 않는다 — 고치거나 다시 지우면 404 이고 행이 그대로다. */
	@Test
	void 툼스톤의_본인_수정_삭제는_404() throws Exception {
		UUID b = board("cm-dead");
		try {
			Login w = login();
			UUID p = post(b, w.id());
			UUID dead = comment(p, null, w.id(), "지운 것", 2);
			comment(p, dead, w.id(), "답", 1);
			tombstone(dead);
			Object before = row(dead);
			noComment(edit(w.http(), dead, body("되살림")));
			noComment(remove(w.http(), dead));
			assertThat(row(dead)).isEqualTo(before);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 스펙 1.7·원문 19 「받지 않는 필드」: 요청 record 는 받을 칸만이다. 보내도 읽지 않는다. */
	@Test
	void 작성_본문의_post_id_author_id_deleted_at_은_반영되지_않고_수정의_parent_id_도_읽지_않는다() throws Exception {
		UUID b = board("cm-extra");
		try {
			Login w = login();
			Login other = login();
			UUID p = post(b, w.id());
			UUID q = post(b, w.id());
			UUID top = comment(p, null, w.id(), "위", 1);
			Map<String, Object> sneaky = new LinkedHashMap<>();
			sneaky.put("body", "댓글");
			sneaky.put("id", UUID.randomUUID());
			sneaky.put("post_id", q);
			sneaky.put("author_id", other.id());
			sneaky.put("deleted_at", "2020-01-01T00:00:00Z");
			UUID made = created(write(w.http(), "cm-extra", p, json.writeValueAsString(sneaky)));
			assertThat(one("SELECT post_id = ? AND author_id = ? AND deleted_at IS NULL AND parent_id IS NULL FROM comments WHERE id = ?",
					p, w.id(), made)).isEqualTo(true);
			Map<String, Object> move = new LinkedHashMap<>();
			move.put("body", "고침");
			move.put("parent_id", top);
			move.put("post_id", q);
			move.put("author_id", other.id());
			noContent(edit(w.http(), made, json.writeValueAsString(move)));
			assertThat(one("SELECT post_id = ? AND author_id = ? AND parent_id IS NULL AND body = '고침' FROM comments WHERE id = ?",
					p, w.id(), made)).isEqualTo(true);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 6-C(FR-216): 숨은 칸(website-url)을 채운 작성은 최상위·답글 모두 422 「자동 입력 방지…」(원문 P-208)이고 행이 없다. 정상 작성은 그대로 저장된다. */
	@Test
	void 숨은_칸을_채운_작성은_최상위_답글_모두_422_이고_행이_없다() throws Exception {
		UUID b = board("cm-trap");
		try {
			Login w = login();
			UUID p = post(b, w.id());
			UUID top = created(write(w.http(), "cm-trap", p, input("정상", null)));
			for (UUID parent : java.util.Arrays.asList(null, top)) {
				Map<String, Object> m = new LinkedHashMap<>();
				m.put("body", "스팸");
				m.put("parent_id", parent);
				m.put("website-url", "http://spam.example/");
				ObjectNode r = refused(write(w.http(), "cm-trap", p, json.writeValueAsString(m)), 422,
						"자동 입력 방지 확인을 통과하지 못했습니다. 다시 시도하세요.");
				assertThat(r.has("errors")).as("%s", r).isFalse();
			}
			assertThat(count(p)).isEqualTo(1);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 6-C: 숨은 칸은 본문 검사 뒤다(원문 P-208) — 본문이 공백뿐이면 채워 있어도 errors.body 의 422 이고 행이 없다. */
	@Test
	void 숨은_칸을_채워도_본문이_비면_본문의_422_다() throws Exception {
		UUID b = board("cm-trap2");
		try {
			Login w = login();
			UUID p = post(b, w.id());
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("body", "   ");
			m.put("website-url", "http://spam.example/");
			HttpResponse<String> r = write(w.http(), "cm-trap2", p, json.writeValueAsString(m));
			assertThat(json.readTree(r.body()).has("errors")).as("%s", r.body()).isTrue();
			fieldError(r, "body", "필수입니다");
			assertThat(count(p)).isZero();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/**
	 * 6-G(FR-216): Turnstile 이 켜지면 최상위·답글 모두 토큰이 있어야 한다 — 없으면 422(errors 없음)이고 행이 없다. 본문 검사가 먼저라 본문이 비면 바깥 호출 없이
	 * 본문의 422 다(원문 P-208). 통과한 토큰이면 저장된다.
	 */
	@Test
	void Turnstile_이_켜지면_최상위_답글_모두_토큰을_묻고_본문_검사가_먼저다() throws Exception {
		UUID b = board("cm-human");
		f.sql("INSERT INTO settings (key, value) VALUES ('turnstile.site_key', '0x-fake-site-key'), ('turnstile.secret_key', ?)",
				f.ctx.getBean(Seal.class).seal("turnstile.secret_key", "fake-turnstile-secret-31c"));
		try {
			Login w = login();
			UUID p = post(b, w.id());
			UUID top = comment(p, null, w.id(), "먼저 단 댓글", 1);
			for (UUID parent : java.util.Arrays.asList(null, top)) {
				ObjectNode r = refused(write(w.http(), "cm-human", p, input("토큰 없음", parent)), 422,
						"자동 입력 방지 확인을 통과하지 못했습니다. 다시 시도하세요.");
				assertThat(r.has("errors")).as("%s", r).isFalse();
			}
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("body", "   ");
			m.put("cf-turnstile-response", "pass-comment");
			fieldError(write(w.http(), "cm-human", p, json.writeValueAsString(m)), "body", "필수입니다");
			assertThat(FakeTurnstile.REQUESTS).isEmpty();
			assertThat(count(p)).isEqualTo(1);
			for (UUID parent : java.util.Arrays.asList(null, top)) {
				m.put("body", "사람의 댓글");
				m.put("parent_id", parent);
				created(write(w.http(), "cm-human", p, json.writeValueAsString(m)));
			}
			assertThat(count(p)).isEqualTo(3);
			assertThat(FakeTurnstile.REQUESTS).hasSize(2);
		}
		finally {
			f.sql("DELETE FROM settings WHERE key LIKE 'turnstile.%'");
			FakeTurnstile.REQUESTS.clear();
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	@Test
	void 익명의_작성_수정_삭제는_401() throws Exception {
		UUID b = board("cm-anon", List.of("anonymous post.read", "anonymous comment.write"));
		try {
			Login w = login();
			UUID p = post(b, w.id());
			UUID c = comment(p, null, w.id(), "댓글", 1);
			Object before = row(c);
			TestHttp anonymous = f.http();
			assertThat(write(anonymous, "cm-anon", p, input("익명", null)).statusCode()).isEqualTo(401);
			assertThat(edit(anonymous, c, body("고침")).statusCode()).isEqualTo(401);
			assertThat(remove(anonymous, c).statusCode()).isEqualTo(401);
			assertThat(count(p)).isEqualTo(1);
			assertThat(row(c)).isEqualTo(before);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	// ---- Review Focus 1: 본문의 경계 입력(2-D 계획 해석 6) ----

	@Test
	void 줄바꿈_영폭_공백만은_422_이고_CRLF_와_탭은_그대로_저장() throws Exception {
		UUID b = board("cm-blank");
		try {
			Login w = login();
			UUID p = post(b, w.id());
			UUID mine = comment(p, null, w.id(), "내 것", 1);
			for (String blank : List.of("\n\n", "\u200B", "\u00A0", "\r\n\t")) {
				fieldError(write(w.http(), "cm-blank", p, input(blank, null)), "body", "필수입니다");
				fieldError(edit(w.http(), mine, body(blank)), "body", "필수입니다");
			}
			assertThat(count(p)).isEqualTo(1);
			UUID kept = created(write(w.http(), "cm-blank", p, input("가\r\n\t나", null)));
			assertThat(one("SELECT body FROM comments WHERE id = ?", kept)).isEqualTo("가\r\n\t나");
			// 앞뒤 공백은 떼고 저장한다
			UUID trimmed = created(write(w.http(), "cm-blank", p, input(" \n 앞뒤 \u00A0", null)));
			assertThat(one("SELECT body FROM comments WHERE id = ?", trimmed)).isEqualTo("앞뒤");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** NUL 은 PostgreSQL text 가 받지 않고, 짝 없는 서로게이트는 저장 인코딩에서 깨진다 — 저장 단계의 500 이 아니라 422 다. 본문은 JSON 이스케이프 글자다. */
	@Test
	void NUL_과_짝_없는_서로게이트는_500_이_아니라_422() throws Exception {
		UUID b = board("cm-nul");
		try {
			Login w = login();
			UUID p = post(b, w.id());
			UUID mine = comment(p, null, w.id(), "내 것", 1);
			for (String raw : List.of("\"a\\u0000b\"", "\"a\\ud800\"", "\"a\\udc00b\"", "\"a\\u0007\"")) {
				fieldError(write(w.http(), "cm-nul", p, "{\"body\":" + raw + "}"), "body", "쓸 수 없는 문자가 있습니다");
				fieldError(edit(w.http(), mine, "{\"body\":" + raw + "}"), "body", "쓸 수 없는 문자가 있습니다");
			}
			assertThat(count(p)).isEqualTo(1);
			assertThat(one("SELECT body FROM comments WHERE id = ?", mine)).isEqualTo("내 것");
			// 짝을 이룬 서로게이트(이모지)는 받는다
			UUID emoji = created(write(w.http(), "cm-nul", p, "{\"body\":\"\\ud83d\\ude00\"}"));
			assertThat(one("SELECT body FROM comments WHERE id = ?", emoji)).isEqualTo("\uD83D\uDE00");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 길이는 코드 포인트로 센다 — DB CHECK length(body) 와 같은 단위라 Java 가 받은 값이 DB 에서 500 이 되지 않는다. */
	@Test
	void 이모지_2000개는_201_2001개는_422() throws Exception {
		UUID b = board("cm-emoji");
		try {
			Login w = login();
			UUID p = post(b, w.id());
			String emoji = "\uD83D\uDE00";
			UUID made = created(write(w.http(), "cm-emoji", p, input(emoji.repeat(2000), null)));
			assertThat(one("SELECT length(body) FROM comments WHERE id = ?", made)).isEqualTo(2000);
			fieldError(write(w.http(), "cm-emoji", p, input(emoji.repeat(2001), null)), "body", "2,000자 이하");
			fieldError(edit(w.http(), made, body(emoji.repeat(2001))), "body", "2,000자 이하");
			noContent(edit(w.http(), made, body("가" + emoji.repeat(1999))));
			assertThat(count(p)).isEqualTo(1);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/**
	 * Review Focus 3(2-D 계획 해석 7): 확인과 넣기 사이에 글이 지워지면 INSERT 의 글 FK(comments_post_fk) 위반이다 — 422·500 이 아니라 없는 글과
	 * 같은 404 다. 시험 전용 BEFORE INSERT 트리거가 본문이 「글 지움」인 행일 때만 그 글을 지운다.
	 */
	@Test
	void 확인_뒤_글이_지워지면_작성은_404() throws Exception {
		UUID b = board("cm-gone");
		f.sql("CREATE FUNCTION cm_gone() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN DELETE FROM posts WHERE id = NEW.post_id; "
				+ "RETURN NEW; END $$");
		f.sql("CREATE TRIGGER cm_gone BEFORE INSERT ON comments FOR EACH ROW WHEN (NEW.body = '글 지움') EXECUTE FUNCTION cm_gone()");
		try {
			Login w = login();
			UUID p = post(b, w.id());
			ObjectNode missing = noPost(write(w.http(), "cm-gone", UUID.randomUUID(), input("글 지움", null)));
			assertThat(noPost(write(w.http(), "cm-gone", p, input("글 지움", null)))).isEqualTo(missing);
			// 트리거의 글 DELETE 는 실패한 INSERT 와 같은 문장이라 함께 되돌려진다 — 남는 사실은 댓글 행이 없다는 것이다
			assertThat(count(p)).isZero();
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS cm_gone ON comments");
			f.sql("DROP FUNCTION IF EXISTS cm_gone()");
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/**
	 * 2-D 계획 해석 7: 부모 확인(EXISTS)을 지난 뒤 부모가 지워지면 INSERT 의 부모 FK(comments_parent_fk) 위반이다 — 500 이 아니라 P2D-1 과
	 * 같은 422 errors.parent_id 다(실제 경쟁은 A-308 잠금, P2D-13). 시험 전용 BEFORE INSERT 트리거가 본문이 「부모 지움」인 행일 때만 그 부모를 지운다.
	 */
	@Test
	void 확인_뒤_부모가_지워지면_작성은_같은_422() throws Exception {
		UUID b = board("cm-orphan");
		f.sql("CREATE FUNCTION cm_orphan() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN DELETE FROM comments WHERE id = NEW.parent_id; "
				+ "RETURN NEW; END $$");
		f.sql("CREATE TRIGGER cm_orphan BEFORE INSERT ON comments FOR EACH ROW WHEN (NEW.body = '부모 지움') EXECUTE FUNCTION cm_orphan()");
		try {
			Login w = login();
			UUID p = post(b, w.id());
			UUID parent = comment(p, null, w.id(), "부모", 1);
			ObjectNode wrong = fieldError(write(w.http(), "cm-orphan", p, input("답", UUID.randomUUID())), "parent_id", NO_PARENT);
			assertThat(fieldError(write(w.http(), "cm-orphan", p, input("부모 지움", parent)), "parent_id", NO_PARENT)).isEqualTo(wrong);
			// 트리거의 부모 DELETE 도 실패한 INSERT 와 함께 되돌려진다 — 댓글 수가 그대로다
			assertThat(count(p)).isEqualTo(1);
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS cm_orphan ON comments");
			f.sql("DROP FUNCTION IF EXISTS cm_orphan()");
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}
}
