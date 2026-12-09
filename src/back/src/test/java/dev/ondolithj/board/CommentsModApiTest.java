package dev.ondolithj.board;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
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
 * A-308 댓글 관리(Phase 2 스펙 5.3·5.4, 1.7 ⓐⓑⓒ, P2D-3·12·13·14). C 꼴 시험 역할 cm_c 는 전역 admin.access 와 시험마다 만든 비공개
 * 게시판의 범위 comment.moderate·post.moderate 를 갖는다(post.read 없음 — 스펙 1.6 C). 요청자 열 전부의 거절 칸은 BoardReadMatrixTest 가
 * 본다. 시험이 SQL 로 넣은 게시판은 그 시험의 finally 에서 지운다(글·댓글은 CASCADE).
 */
class CommentsModApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	/** 원문 D15 2.4 「프리셋의 정확한 구성」의 공개 행(역할 키 권한 키). */
	static final List<String> PUBLIC = List.of("anonymous post.read", "member post.read", "member post.write",
			"member comment.write", "operator post.moderate", "operator comment.moderate");

	/** 비공개 행 + C 꼴 시험 역할의 범위 조정 둘. */
	static final List<String> PRIVATE = List.of("editor post.read", "editor post.write", "editor comment.write",
			"operator post.read", "operator post.moderate", "operator comment.moderate", "cm_c post.moderate",
			"cm_c comment.moderate");

	static final String DENIED = "권한이 없습니다";

	static final String NO_COMMENT = "댓글을 찾을 수 없습니다";

	static final String IDS = "댓글을 1~100개 고르세요";

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		f.start(false);
		// C 꼴(전역 admin.access + 게시판마다 범위 조정), 관리자 경로만 들어오는 역할(comment.moderate 없음)
		f.sql("INSERT INTO roles (key, name) VALUES ('cm_c', '시험'), ('cm_a', '시험')");
		f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
				+ "WHERE r.key IN ('cm_c', 'cm_a') AND p.key = 'admin.access'");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	record Login(UUID id, TestHttp http) {
	}

	static Login login(String... roles) throws Exception {
		String email = "mod" + SEQ.incrementAndGet() + "@ondolith.test";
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

	/** 글(SQL). status 는 published·hidden. */
	static UUID post(UUID board, UUID author, String status, boolean secret) throws SQLException {
		return uuid("INSERT INTO posts (board_id, author_id, title, body, body_html, status, is_secret) "
				+ "VALUES (?, ?, '글', 'a', '<p>a</p>', ?, ?) RETURNING id", board, author, status, secret);
	}

	/** SQL 댓글. 작성 시각은 minutesAgo 분 전이다. */
	static UUID comment(UUID post, UUID parent, UUID author, String body, int minutesAgo) throws SQLException {
		return uuid("INSERT INTO comments (post_id, parent_id, author_id, body, created_at, updated_at) "
				+ "VALUES (?, ?::uuid, ?::uuid, ?, ?, ?) RETURNING id", post, parent, author, body,
				OffsetDateTime.now().minusMinutes(minutesAgo), OffsetDateTime.now().minusMinutes(minutesAgo));
	}

	/** 댓글 행 전부(글자). 없으면 null. */
	static Object row(UUID comment) throws SQLException {
		return one("SELECT row(post_id, parent_id, author_id, body, deleted_at, created_at, updated_at)::text FROM comments WHERE id = ?",
				comment);
	}

	/** 그 계정이 남긴 작업 로그(로그인 행은 뺀다): 「동작 target summary」. id 가 uuid 라 순서는 보지 않는다. */
	static List<String> logs(UUID actor) throws SQLException {
		return column("SELECT action || ' ' || coalesce(target_id, '-') || ' ' || coalesce(summary, '-') FROM operation_logs "
				+ "WHERE actor_user_id = ? AND action <> 'auth.login'", actor);
	}

	static String ids(UUID... ids) {
		return json.writeValueAsString(Map.of("ids", Arrays.stream(ids).map(UUID::toString).toList()));
	}

	static String body(String body) {
		return json.writeValueAsString(Map.of("body", body));
	}

	static HttpResponse<String> delete(TestHttp http, UUID... ids) throws Exception {
		return http.post("/api/admin/comments/delete", ids(ids));
	}

	static HttpResponse<String> edit(TestHttp http, UUID comment, String body) throws Exception {
		return http.post("/api/admin/comments/" + comment, body);
	}

	static HttpResponse<String> list(TestHttp http, String query) throws Exception {
		return http.get("/api/admin/comments" + query);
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

	static ObjectNode fieldError(HttpResponse<String> r, String field, String message) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(422);
		ObjectNode body = (ObjectNode) json.readTree(r.body());
		List<String> names = new ArrayList<>();
		body.get("errors").properties().forEach(e -> names.add(e.getKey()));
		assertThat(names).as("%s", r.body()).containsExactly(field);
		assertThat(body.at("/errors/" + field).asString()).as("%s", r.body()).isEqualTo(message);
		body.remove("instance");
		return body;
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

	static String deleteRow(UUID comment, UUID post) {
		return "comment.delete " + comment + " " + post;
	}

	static String deniedRow(UUID comment, String what) {
		return "comment.denied " + comment + " " + what + " scope";
	}

	// ---- 삭제·수정의 판정(스펙 1.7 ⓐⓑⓒ, P2D-3) ----

	/** P2D-3 앞 절: ⓑ(공개 모드로 보이는 범위 밖)는 403 이고 섞이면 아무것도 지우지 않는다. 범위 안만이면 204 + 지운 댓글마다 comment.delete. */
	@Test
	void P2D_3_C_가_공개_게시판_발행_글의_댓글을_지우면_403_comment_denied_이고_섞이면_아무것도_지워지지_않는다() throws Exception {
		UUID pub = board("mod-p3-pub", PUBLIC);
		UUID priv = board("mod-p3-priv", PRIVATE);
		try {
			Login c = login("cm_c");
			UUID w = f.user("mod" + SEQ.incrementAndGet() + "@ondolith.test");
			UUID pubPost = post(pub, w, "published", false);
			UUID privPost = post(priv, w, "published", false);
			UUID outside = comment(pubPost, null, w, "밖", 3);
			UUID inside = comment(privPost, null, w, "안", 2);
			UUID inside2 = comment(privPost, null, w, "안 둘", 1);
			Object outsideRow = row(outside);
			Object insideRow = row(inside);
			refused(delete(c.http(), outside), 403, DENIED);
			assertThat(row(outside)).isEqualTo(outsideRow);
			assertThat(logs(c.id())).containsExactly(deniedRow(outside, "delete"));
			// 범위 안·밖 섞임: 범위 안도 지우지 않는다. 기록은 밖의 것 하나
			refused(delete(c.http(), inside, outside), 403, DENIED);
			assertThat(row(inside)).isEqualTo(insideRow);
			assertThat(row(outside)).isEqualTo(outsideRow);
			assertThat(logs(c.id())).containsExactly(deniedRow(outside, "delete"), deniedRow(outside, "delete"));
			noContent(delete(c.http(), inside2));
			assertThat(row(inside2)).isNull();
			assertThat(row(inside)).isEqualTo(insideRow);
			assertThat(logs(c.id())).containsExactlyInAnyOrder(deniedRow(outside, "delete"), deniedRow(outside, "delete"),
					deleteRow(inside2, privPost));
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", pub, priv);
		}
	}

	/**
	 * P2D-3 뒤 절·S-29: ⓒ(비밀 조건을 못 지나는 비밀글, 조정할 수 없는 게시판의 숨긴 글, 읽지도 조정하지도 못하는 게시판)는 없는 댓글과 같은 404
	 * 이고 comment.denied 가 남는다. 없는 id 는 행이 없다. 404 대상과 403 대상이 섞이면 404 다.
	 */
	@Test
	void P2D_3_보이지_않는_대상은_없는_댓글과_같은_404_이고_denied_가_남으며_없는_id_는_행이_없다() throws Exception {
		UUID pub = board("mod-p3b-pub", PUBLIC);
		UUID priv = board("mod-p3b-priv", PRIVATE);
		UUID none = board("mod-p3b-none", List.of());
		try {
			Login c = login("cm_c");
			UUID w = f.user("mod" + SEQ.incrementAndGet() + "@ondolith.test");
			UUID secret = comment(post(priv, w, "published", true), null, w, "비밀글의 댓글", 4);
			UUID hidden = comment(post(pub, w, "hidden", false), null, w, "숨긴 글의 댓글", 3);
			UUID unreadable = comment(post(none, w, "published", false), null, w, "부여 없는 게시판", 2);
			UUID visible = comment(post(pub, w, "published", false), null, w, "보이는 범위 밖", 1);
			UUID missing = UUID.randomUUID();
			ObjectNode noDelete = refused(delete(c.http(), missing), 404, NO_COMMENT);
			ObjectNode noEdit = refused(edit(c.http(), missing, body("고침")), 404, NO_COMMENT);
			assertThat(logs(c.id())).isEmpty();
			List<String> expected = new ArrayList<>();
			for (UUID target : List.of(secret, hidden, unreadable)) {
				Object before = row(target);
				assertThat(refused(delete(c.http(), target), 404, NO_COMMENT)).as("%s", target).isEqualTo(noDelete);
				assertThat(refused(edit(c.http(), target, body("고침")), 404, NO_COMMENT)).as("%s", target).isEqualTo(noEdit);
				assertThat(row(target)).isEqualTo(before);
				expected.add(deniedRow(target, "delete"));
				expected.add(deniedRow(target, "update"));
			}
			assertThat(logs(c.id())).containsExactlyInAnyOrderElementsOf(expected);
			// 404 대상과 403 대상이 섞이면 404 — 보이지 않는 대상의 존재가 응답으로 갈리지 않는다. 기록은 둘 다(id 순)
			Object hiddenRow = row(hidden);
			Object visibleRow = row(visible);
			assertThat(refused(delete(c.http(), visible, hidden), 404, NO_COMMENT)).isEqualTo(noDelete);
			assertThat(row(hidden)).isEqualTo(hiddenRow);
			assertThat(row(visible)).isEqualTo(visibleRow);
			expected.add(deniedRow(visible, "delete"));
			expected.add(deniedRow(hidden, "delete"));
			assertThat(logs(c.id())).containsExactlyInAnyOrderElementsOf(expected);
			// 없는 id 와 403 대상이 섞여도 404 이고 행은 있는 대상 것만
			assertThat(refused(delete(c.http(), visible, missing), 404, NO_COMMENT)).isEqualTo(noDelete);
			expected.add(deniedRow(visible, "delete"));
			assertThat(logs(c.id())).containsExactlyInAnyOrderElementsOf(expected);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?, ?)", pub, priv, none);
		}
	}

	/**
	 * P2D-12·S-31: 범위 안의 수정은 본문·updated_at 만 바꾸고 작성자·created_at·부모는 그대로다. 성공은 작업 로그에 남지 않는다. 툼스톤 409,
	 * 본문 규칙은 작성과 같다(422). 범위 밖 수정도 update scope 행이다.
	 */
	@Test
	void P2D_12_C_의_수정은_204_이고_작성자_created_at_그대로_성공_행이_없다() throws Exception {
		UUID pub = board("mod-p12-pub", PUBLIC);
		UUID priv = board("mod-p12-priv", PRIVATE);
		try {
			Login c = login("cm_c");
			UUID w = f.user("mod" + SEQ.incrementAndGet() + "@ondolith.test");
			UUID privPost = post(priv, w, "published", false);
			UUID other = comment(privPost, null, w, "다른 최상위", 20);
			UUID target = comment(privPost, null, w, "원래", 10);
			Object created = one("SELECT created_at FROM comments WHERE id = ?", target);
			Object updated = one("SELECT updated_at FROM comments WHERE id = ?", target);
			Map<String, Object> sneaky = new HashMap<>();
			sneaky.put("body", "  고친 본문\n둘째 줄  ");
			sneaky.put("author_id", c.id().toString());
			sneaky.put("parent_id", other.toString());
			sneaky.put("post_id", UUID.randomUUID().toString());
			noContent(edit(c.http(), target, json.writeValueAsString(sneaky)));
			assertThat(one("SELECT body FROM comments WHERE id = ?", target)).isEqualTo("고친 본문\n둘째 줄");
			assertThat(one("SELECT author_id FROM comments WHERE id = ?", target)).isEqualTo(w);
			assertThat(one("SELECT parent_id FROM comments WHERE id = ?", target)).isNull();
			assertThat(one("SELECT post_id FROM comments WHERE id = ?", target)).isEqualTo(privPost);
			assertThat(one("SELECT created_at FROM comments WHERE id = ?", target)).isEqualTo(created);
			assertThat(one("SELECT updated_at FROM comments WHERE id = ?", target)).isNotEqualTo(updated);
			assertThat(one("SELECT deleted_at FROM comments WHERE id = ?", target)).isNull();
			assertThat(logs(c.id())).isEmpty();
			// 본문 규칙(작성과 같다): 2,001자·공백만·NUL 은 422 이고 행이 그대로
			Object before = row(target);
			fieldError(edit(c.http(), target, body("가".repeat(2001))), "body", "2,000자 이하");
			fieldError(edit(c.http(), target, body(" \n​ ")), "body", "필수입니다");
			fieldError(edit(c.http(), target, body("a\u0000b")), "body", "쓸 수 없는 문자가 있습니다");
			fieldError(edit(c.http(), target, "{}"), "body", "필수입니다");
			assertThat(row(target)).isEqualTo(before);
			// 툼스톤은 409(본문 검사보다 앞)
			UUID dead = comment(privPost, null, w, "지울 것", 5);
			comment(privPost, dead, w, "남는 답글", 4);
			f.sql("UPDATE comments SET deleted_at = now(), body = '' WHERE id = ?", dead);
			Object deadRow = row(dead);
			refused(edit(c.http(), dead, body("되살림")), 409, "삭제된 댓글은 고칠 수 없습니다");
			refused(edit(c.http(), dead, body("가".repeat(2001))), 409, "삭제된 댓글은 고칠 수 없습니다");
			assertThat(row(dead)).isEqualTo(deadRow);
			assertThat(logs(c.id())).isEmpty();
			// 범위 밖(공개 게시판 발행 글) 수정은 403 + update scope, 본문이 틀려도 403
			UUID outside = comment(post(pub, w, "published", false), null, w, "밖", 1);
			Object outsideRow = row(outside);
			refused(edit(c.http(), outside, body("고침")), 403, DENIED);
			refused(edit(c.http(), outside, body("")), 403, DENIED);
			assertThat(row(outside)).isEqualTo(outsideRow);
			assertThat(logs(c.id())).containsExactlyInAnyOrder(deniedRow(outside, "update"), deniedRow(outside, "update"));
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", pub, priv);
		}
	}

	/** P2D-13·S-33: 답글을 먼저 지운 뒤 최상위의 자식 유무를 본다. 지운 id 마다 comment.delete(summary 는 글 id). */
	@Test
	void P2D_13_자식_있는_최상위는_툼스톤_자식_없는_최상위와_답글은_행_삭제_부모와_답글_전부면_부모도_행_삭제() throws Exception {
		UUID pub = board("mod-p13", PUBLIC);
		try {
			Login e = login("editor");
			UUID w = f.user("mod" + SEQ.incrementAndGet() + "@ondolith.test");
			UUID p = post(pub, w, "published", false);
			UUID kept = comment(p, null, w, "자식 남음", 10);
			UUID keptChild = comment(p, kept, w, "남는 답글", 9);
			UUID keptGone = comment(p, kept, w, "지울 답글", 8);
			UUID leaf = comment(p, null, w, "자식 없음", 7);
			UUID all = comment(p, null, w, "답글 전부와 함께", 6);
			UUID all1 = comment(p, all, w, "함께 하나", 5);
			UUID all2 = comment(p, all, w, "함께 둘", 4);
			noContent(delete(e.http(), kept, keptGone, leaf, all, all1, all2));
			assertThat(one("SELECT body FROM comments WHERE id = ?", kept)).isEqualTo("");
			assertThat(one("SELECT deleted_at FROM comments WHERE id = ?", kept)).isNotNull();
			assertThat(one("SELECT author_id FROM comments WHERE id = ?", kept)).isEqualTo(w);
			assertThat(one("SELECT body FROM comments WHERE id = ?", keptChild)).isEqualTo("남는 답글");
			for (UUID gone : List.of(keptGone, leaf, all, all1, all2)) {
				assertThat(row(gone)).as("%s", gone).isNull();
			}
			assertThat(logs(e.id())).containsExactlyInAnyOrderElementsOf(
					List.of(kept, keptGone, leaf, all, all1, all2).stream().map(id -> deleteRow(id, p)).toList());
			// 이미 툼스톤인 최상위(자식 있음)도 204 이고 그대로 툼스톤, 기록은 남긴다
			Object keptRow = row(kept);
			noContent(delete(e.http(), kept));
			assertThat(row(kept)).isEqualTo(keptRow);
			assertThat(logs(e.id())).hasSize(7).filteredOn(deleteRow(kept, p)::equals).hasSize(2);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", pub);
		}
	}

	// ---- 목록(스펙 5.4 A-308 목록, P2D-14, 해석 11·14) ----

	/**
	 * P2D-14·S-30: boards 는 요청자가 조정할 수 있는 게시판만(이름 순). 조정할 수 없는 게시판·없는 게시판의 ?board= 는 같은 200 빈 목록이고
	 * boards 는 그대로, UUID 꼴이 아니면 400.
	 */
	@Test
	void P2D_14_boards_는_C_에게_비공개_하나_E_에게_모든_게시판이고_조정할_수_없는_board_와_없는_board_는_같은_200_빈_목록_abc_는_400()
			throws Exception {
		UUID pub = board("mod-p14-pub", PUBLIC);
		UUID priv = board("mod-p14-priv", PRIVATE);
		UUID none = board("mod-p14-none", List.of());
		try {
			Login c = login("cm_c");
			Login e = login("editor");
			UUID w = f.user("mod" + SEQ.incrementAndGet() + "@ondolith.test");
			UUID inPub = comment(post(pub, w, "published", false), null, w, "공개", 3);
			UUID inPriv = comment(post(priv, w, "published", false), null, w, "비공개", 2);
			UUID inNone = comment(post(none, w, "published", false), null, w, "부여 없음", 1);
			JsonNode mine = ok(list(c.http(), ""));
			assertThat(boardIds(mine)).containsExactly(priv.toString());
			assertThat(mine.get("boards").get(0).get("name").asString()).isEqualTo("시험");
			assertThat(itemIds(mine)).containsExactly(inPriv.toString());
			assertThat(mine.get("next").isNull()).isTrue();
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

	/** 해석 14: 조정 모드는 숨긴 글의 댓글을 보이고, 툼스톤에도 작성자 이름을 보인다(분쟁 근거). 이메일은 읽지 않는다(BQ25). */
	@Test
	void 목록_항목은_숨긴_글의_댓글을_보이고_툼스톤에도_작성자_이름이며_이메일이_없다() throws Exception {
		UUID priv = board("mod-items", PRIVATE);
		try {
			Login c = login("cm_c");
			UUID w = f.user("mod" + SEQ.incrementAndGet() + "@ondolith.test");
			f.sql("UPDATE users SET display_name = '글쓴이' WHERE id = ?", w);
			UUID blank = f.user("mod" + SEQ.incrementAndGet() + "@ondolith.test");
			UUID hiddenPost = post(priv, w, "hidden", false);
			f.sql("UPDATE posts SET title = '숨긴 글' WHERE id = ?", hiddenPost);
			UUID inHidden = comment(hiddenPost, null, w, "숨긴 글의 댓글", 4);
			UUID dead = comment(hiddenPost, null, w, "지운 것", 3);
			comment(hiddenPost, dead, blank, "답글", 2);
			f.sql("UPDATE comments SET deleted_at = now(), body = '' WHERE id = ?", dead);
			// 비밀글의 댓글은 post.read_secret 이 없는 C 에게 보이지 않는다
			comment(post(priv, w, "published", true), null, w, "비밀글의 댓글", 1);
			HttpResponse<String> r = list(c.http(), "");
			JsonNode l = ok(r);
			Map<String, JsonNode> byId = new HashMap<>();
			l.get("items").forEach(i -> byId.put(i.get("id").asString(), i));
			assertThat(byId).hasSize(3);
			JsonNode first = byId.get(inHidden.toString());
			List<String> names = new ArrayList<>();
			first.properties().forEach(en -> names.add(en.getKey()));
			assertThat(names).containsExactly("id", "post_id", "post_title", "author_name", "body", "created_at", "deleted");
			assertThat(first.get("post_id").asString()).isEqualTo(hiddenPost.toString());
			assertThat(first.get("post_title").asString()).isEqualTo("숨긴 글");
			assertThat(first.get("author_name").asString()).isEqualTo("글쓴이");
			assertThat(first.get("body").asString()).isEqualTo("숨긴 글의 댓글");
			assertThat(first.get("deleted").asBoolean()).isFalse();
			JsonNode tomb = byId.get(dead.toString());
			assertThat(tomb.get("deleted").asBoolean()).isTrue();
			assertThat(tomb.get("body").asString()).isEmpty();
			assertThat(tomb.get("author_name").asString()).isEqualTo("글쓴이");
			assertThat(byId.values().stream().filter(i -> i.get("body").asString().equals("답글")).findFirst().orElseThrow()
				.get("author_name").isNull()).isTrue();
			assertThat(r.body()).doesNotContain("@ondolith.test", "email");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", priv);
		}
	}

	/** Review Focus 4·해석 11: 최신순 100행, next 는 100번째 id, 다음 쪽은 before. board 와 함께여도 그 게시판만이다. */
	@Test
	void 목록은_최신순_100행이고_next_로_다음_쪽을_받으며_board_와_함께여도_그_게시판만() throws Exception {
		UUID a = board("mod-page-a", PUBLIC);
		UUID b = board("mod-page-b", PUBLIC);
		try {
			Login e = login("editor");
			UUID w = f.user("mod" + SEQ.incrementAndGet() + "@ondolith.test");
			UUID pa = post(a, w, "published", false);
			UUID pb = post(b, w, "published", false);
			// a 에 105개(1·3·5…분 전), b 에 3개(2·4·6분 전) — 시각이 엇갈린다
			f.sql("INSERT INTO comments (post_id, author_id, body, created_at) SELECT ?, ?, 'a' || n, now() - (2 * n - 1) * interval '1 minute' "
					+ "FROM generate_series(1, 105) n", pa, w);
			f.sql("INSERT INTO comments (post_id, author_id, body, created_at) SELECT ?, ?, 'b' || n, now() - (2 * n) * interval '1 minute' "
					+ "FROM generate_series(1, 3) n", pb, w);
			List<String> newest = column("SELECT id FROM comments WHERE post_id IN (?, ?) ORDER BY created_at DESC, id DESC", pa, pb);
			assertThat(newest).hasSize(108);
			JsonNode first = ok(list(e.http(), ""));
			assertThat(itemIds(first)).containsExactlyElementsOf(newest.subList(0, 100));
			assertThat(first.get("next").asString()).isEqualTo(newest.get(99));
			JsonNode second = ok(list(e.http(), "?before=" + newest.get(99)));
			assertThat(itemIds(second)).containsExactlyElementsOf(newest.subList(100, 108));
			assertThat(second.get("next").isNull()).isTrue();
			List<String> onlyA = column("SELECT id FROM comments WHERE post_id = ? ORDER BY created_at DESC, id DESC", pa);
			JsonNode firstA = ok(list(e.http(), "?board=" + a));
			assertThat(itemIds(firstA)).containsExactlyElementsOf(onlyA.subList(0, 100));
			assertThat(firstA.get("next").asString()).isEqualTo(onlyA.get(99));
			JsonNode secondA = ok(list(e.http(), "?board=" + a + "&before=" + onlyA.get(99)));
			assertThat(itemIds(secondA)).containsExactlyElementsOf(onlyA.subList(100, 105));
			assertThat(secondA.get("next").isNull()).isTrue();
			// 정확히 100행이면 next 는 null 이다
			f.sql("DELETE FROM comments WHERE id IN (SELECT id FROM comments WHERE post_id = ? ORDER BY created_at LIMIT 5)", pa);
			JsonNode exact = ok(list(e.http(), "?board=" + a));
			assertThat(exact.get("items").size()).isEqualTo(100);
			assertThat(exact.get("next").isNull()).isTrue();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", a, b);
		}
	}

	/**
	 * 커서가 존재 오라클이 되지 않는다: 조정할 수 없는 댓글의 id 를 before 로 주면 없는 id 와 같은 빈 목록이다(있으면 그보다 오래된 행이 나와 그
	 * 댓글이 있다는 것과 작성 시각이 샌다). 조정할 수 있는 댓글의 id 는 커서로 쓴다.
	 */
	@Test
	void before_에_조정할_수_없는_댓글_id_를_주면_없는_id_와_같은_빈_목록() throws Exception {
		UUID pub = board("mod-cursor-pub", PUBLIC);
		UUID priv = board("mod-cursor-priv", PRIVATE);
		try {
			Login c = login("cm_c");
			UUID w = f.user("mod" + SEQ.incrementAndGet() + "@ondolith.test");
			UUID privPost = post(priv, w, "published", false);
			UUID older = comment(privPost, null, w, "오래된", 10);
			UUID newer = comment(privPost, null, w, "새", 5);
			UUID outside = comment(post(pub, w, "published", false), null, w, "밖", 1);
			UUID secret = comment(post(priv, w, "published", true), null, w, "비밀글", 1);
			assertThat(itemIds(ok(list(c.http(), "?before=" + newer)))).containsExactly(older.toString());
			JsonNode missing = ok(list(c.http(), "?before=" + UUID.randomUUID()));
			assertThat(missing.get("items").size()).isZero();
			assertThat(ok(list(c.http(), "?before=" + outside))).isEqualTo(missing);
			assertThat(ok(list(c.http(), "?before=" + secret))).isEqualTo(missing);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", pub, priv);
		}
	}

	// ---- 대상과 무관한 거절(스펙 1.10 예외 ①②) ----

	/** S-4·스펙 1.5: 어디에서도 comment.moderate 가 없으면 처리기 첫 줄의 403 이다 — 대상에 대해 아무것도 알리지 않고 행을 남기지 않는다. */
	@Test
	void comment_moderate_가_어디에도_없으면_대상과_무관하게_403_이고_행이_없다() throws Exception {
		UUID pub = board("mod-none", PUBLIC);
		try {
			Login only = login("cm_a");
			UUID w = f.user("mod" + SEQ.incrementAndGet() + "@ondolith.test");
			UUID visible = comment(post(pub, w, "published", false), null, w, "보임", 1);
			Object before = row(visible);
			UUID missing = UUID.randomUUID();
			ObjectNode body = refused(list(only.http(), ""), 403, DENIED);
			assertThat(refused(delete(only.http(), visible), 403, DENIED)).isEqualTo(body);
			assertThat(refused(delete(only.http(), missing), 403, DENIED)).isEqualTo(body);
			assertThat(refused(edit(only.http(), visible, body("고침")), 403, DENIED)).isEqualTo(body);
			assertThat(refused(edit(only.http(), missing, body("고침")), 403, DENIED)).isEqualTo(body);
			assertThat(row(visible)).isEqualTo(before);
			assertThat(logs(only.id())).isEmpty();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", pub);
		}
	}

	@Test
	void 익명_401_admin_access_없으면_403() throws Exception {
		UUID pub = board("mod-anon", PUBLIC);
		try {
			UUID w = f.user("mod" + SEQ.incrementAndGet() + "@ondolith.test");
			UUID visible = comment(post(pub, w, "published", false), null, w, "보임", 1);
			Object before = row(visible);
			TestHttp anonymous = f.http();
			assertThat(list(anonymous, "").statusCode()).isEqualTo(401);
			assertThat(delete(anonymous, visible).statusCode()).isEqualTo(401);
			assertThat(edit(anonymous, visible, body("고침")).statusCode()).isEqualTo(401);
			Login member = login();
			assertThat(list(member.http(), "").statusCode()).isEqualTo(403);
			assertThat(delete(member.http(), visible).statusCode()).isEqualTo(403);
			assertThat(edit(member.http(), visible, body("고침")).statusCode()).isEqualTo(403);
			assertThat(row(visible)).isEqualTo(before);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", pub);
		}
	}

	/** Review Focus 2·스펙 1.10 예외 ②: 봉투가 틀리면 대상을 찾기 전에 422(UUID 가 아닌 원소는 Jackson 400). NPE·잘못된 404 가 아니다. */
	@Test
	void ids_가_null_원소_중복_0개_101개면_422_이고_UUID_가_아니면_400() throws Exception {
		UUID pub = board("mod-ids", PUBLIC);
		try {
			Login e = login("editor");
			UUID w = f.user("mod" + SEQ.incrementAndGet() + "@ondolith.test");
			UUID x = comment(post(pub, w, "published", false), null, w, "그대로", 1);
			Object before = row(x);
			List<String> many = new ArrayList<>();
			many.add(x.toString());
			while (many.size() < 101) {
				many.add(UUID.randomUUID().toString());
			}
			for (String bad : List.of("{}", "{\"ids\": null}", "{\"ids\": []}", "{\"ids\": [null]}",
					"{\"ids\": [\"" + x + "\", null]}", "{\"ids\": [\"" + x + "\", \"" + x + "\"]}",
					json.writeValueAsString(Map.of("ids", many)))) {
				fieldError(e.http().post("/api/admin/comments/delete", bad), "ids", IDS);
			}
			assertThat(e.http().post("/api/admin/comments/delete", "{\"ids\": [\"abc\"]}").statusCode()).isEqualTo(400);
			// 100개는 봉투를 지나 판정으로 간다(없는 id 가 있으니 404)
			refused(e.http().post("/api/admin/comments/delete", json.writeValueAsString(Map.of("ids", many.subList(0, 100)))), 404,
					NO_COMMENT);
			assertThat(row(x)).isEqualTo(before);
			assertThat(logs(e.id())).isEmpty();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", pub);
		}
	}
}
