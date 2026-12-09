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
}
