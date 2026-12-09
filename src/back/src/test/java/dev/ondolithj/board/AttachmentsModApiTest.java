package dev.ondolithj.board;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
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
 * A-309 첨부 관리(2-E2 스펙 6.3·6.5, 1.7·1.8, P2E-15·17). C 꼴 역할 am_c 는 전역 admin.access + 비공개 게시판 범위 post.moderate,
 * am_a 는 admin.access 만이다. 첨부는 SQL 행과 업로드 폴더의 파일로 둔다. 시험이 만든 게시판은 finally 에서 지운다.
 */
class AttachmentsModApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static final List<String> PUBLIC = CommentsModApiTest.PUBLIC;

	/** 비공개 행 + am_c 의 범위 조정. */
	static final List<String> PRIVATE = List.of("editor post.read", "editor post.write", "operator post.read",
			"operator post.moderate", "am_c post.moderate");

	static final String DENIED = "권한이 없습니다";

	static final String NO_ATTACHMENT = "첨부를 찾을 수 없습니다";

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		f.start(false);
		f.sql("INSERT INTO roles (key, name) VALUES ('am_c', '시험'), ('am_a', '시험')");
		f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
				+ "WHERE r.key IN ('am_c', 'am_a') AND p.key = 'admin.access'");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	record Login(UUID id, TestHttp http) {
	}

	static Login login(String... roles) throws Exception {
		String email = "atmod" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = f.user(email, roles);
		return new Login(id, f.loginAs(email));
	}

	static UUID writer() throws SQLException {
		return f.user("atmod" + SEQ.incrementAndGet() + "@ondolith.test");
	}

	static UUID board(String slug, List<String> rows) throws SQLException {
		UUID id = uuid("INSERT INTO boards (slug, name) VALUES (?, '시험') RETURNING id", slug);
		for (String row : rows) {
			String[] rk = row.split(" ");
			uuid("INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT r.id, p.id, ? FROM roles r, permissions p "
					+ "WHERE r.key = ? AND p.key = ? RETURNING id", id, rk[0], rk[1]);
		}
		return id;
	}

	static UUID uuid(String sql, Object... params) throws SQLException {
		Object v = one(sql, params);
		assertThat(v).as(sql).isNotNull();
		return (UUID) v;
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

	static UUID post(UUID board, UUID author, String status, boolean secret) throws SQLException {
		return uuid("INSERT INTO posts (board_id, author_id, title, body, body_html, status, is_secret) "
				+ "VALUES (?, ?, '첨부 글', 'a', '<p>a</p>', ?, ?) RETURNING id", board, author, status, secret);
	}

	/** 첨부 행과 파일. 만든 시각은 minutesAgo 분 전이다. */
	static UUID attachment(UUID post, int minutesAgo) throws Exception {
		UUID id = UUID.randomUUID();
		String stored = "attachments/2026/12/" + id;
		Path file = f.uploads.resolve(stored);
		Files.createDirectories(file.getParent());
		Files.writeString(file, "첨부");
		uuid("INSERT INTO attachments (id, post_id, stored_path, original_name, mime_type, byte_size, created_at) "
				+ "VALUES (?, ?, ?, '관리 메모.txt', 'text/plain', 6, ?) RETURNING id", id, post, stored,
				OffsetDateTime.now().minusMinutes(minutesAgo));
		return id;
	}

	static Path file(UUID attachment) {
		return f.uploads.resolve("attachments/2026/12/" + attachment);
	}

	/** 첨부 행 전부(글자). 없으면 null. */
	static Object row(UUID attachment) throws SQLException {
		return one("SELECT row(post_id, stored_path, original_name, mime_type, byte_size, created_at)::text FROM attachments WHERE id = ?",
				attachment);
	}

	/** 그 계정의 작업 로그(로그인 행 뺌): 「동작 target summary」. */
	static List<String> logs(UUID actor) throws SQLException {
		return column("SELECT action || ' ' || coalesce(target_id, '-') || ' ' || coalesce(summary, '-') FROM operation_logs "
						+ "WHERE actor_user_id = ? AND action <> 'auth.login'",
				actor);
	}

	static HttpResponse<String> list(TestHttp http, String query) throws Exception {
		return http.get("/api/admin/attachments" + query);
	}

	static HttpResponse<String> delete(TestHttp http, UUID id) throws Exception {
		return http.post("/api/admin/attachments/" + id + "/delete", "");
	}

	static JsonNode ok(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(200);
		return json.readTree(r.body());
	}

	static ObjectNode refused(HttpResponse<String> r, int status, String detail) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(status);
		ObjectNode body = (ObjectNode) json.readTree(r.body());
		assertThat(body.get("detail").asString()).isEqualTo(detail);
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

	/** P2E-17 앞 절: ⓑ(공개 모드로 보이는 범위 밖)는 403 「권한이 없습니다」이고 attachment.denied 한 행(요약 scope), 행·파일이 그대로다. */
	@Test
	void P2E_17_C_가_범위_밖_공개_게시판_첨부를_지우면_403_attachment_denied_이고_행과_파일이_그대로() throws Exception {
		UUID pub = board("am-p17-pub", PUBLIC);
		// C 가 어디에선가 post.moderate 를 갖게(없으면 처리기 첫 줄 403 이고 기록이 없다)
		UUID priv = board("am-p17-own", PRIVATE);
		try {
			Login c = login("am_c");
			UUID outside = attachment(post(pub, writer(), "published", false), 1);
			Object before = row(outside);
			refused(delete(c.http(), outside), 403, DENIED);
			assertThat(row(outside)).isEqualTo(before);
			assertThat(file(outside)).exists();
			assertThat(logs(c.id())).containsExactly("attachment.denied " + outside + " scope");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", pub, priv);
		}
	}

	/** P2E-17 뒤 절·S-29: ⓒ(비밀 조건을 못 지나는 비밀글)는 없는 첨부와 같은 404 이고 attachment.denied 가 남는다. 없는 id 는 행이 없다. */
	@Test
	void P2E_17_비공개_게시판_비밀글_첨부는_없는_첨부와_같은_404_이고_denied_가_남으며_없는_id_는_행이_없다() throws Exception {
		UUID priv = board("am-p17-priv", PRIVATE);
		try {
			Login c = login("am_c");
			UUID secret = attachment(post(priv, writer(), "published", true), 1);
			Object before = row(secret);
			ObjectNode missing = refused(delete(c.http(), UUID.randomUUID()), 404, NO_ATTACHMENT);
			assertThat(logs(c.id())).isEmpty();
			assertThat(refused(delete(c.http(), secret), 404, NO_ATTACHMENT)).isEqualTo(missing);
			assertThat(row(secret)).isEqualTo(before);
			assertThat(file(secret)).exists();
			assertThat(logs(c.id())).containsExactly("attachment.denied " + secret + " scope");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", priv);
		}
	}

	/** P2E-15(A-309): ⓐ 면 204 이고 행과 파일이 사라지며 attachment.delete(대상 첨부 id, 요약 글 id)가 남는다 — 파일 이름은 남지 않는다. */
	@Test
	void P2E_15_A309_삭제는_204_이고_파일이_사라지며_attachment_delete_요약은_글_id() throws Exception {
		UUID priv = board("am-p15", PRIVATE);
		try {
			Login c = login("am_c");
			UUID post = post(priv, writer(), "published", false);
			UUID target = attachment(post, 1);
			HttpResponse<String> r = delete(c.http(), target);
			assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
			assertThat(row(target)).isNull();
			assertThat(file(target)).doesNotExist();
			assertThat(logs(c.id())).containsExactly("attachment.delete " + target + " " + post);
			assertThat(column("SELECT coalesce(summary, '') FROM operation_logs WHERE actor_user_id = ?",
					c.id())).noneMatch(s -> s.contains("메모"));
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", priv);
		}
	}

	/** 스펙 1.5·S-4: 어디에서도 post.moderate 가 없으면 처리기 첫 줄의 403 이다 — 대상에 대해 아무것도 알리지 않고 행을 남기지 않는다. */
	@Test
	void 어디에서도_post_moderate_가_없는_admin_access_보유자는_목록과_삭제가_403_이고_기록이_없다() throws Exception {
		UUID pub = board("am-none", PUBLIC);
		try {
			Login only = login("am_a");
			UUID visible = attachment(post(pub, writer(), "published", false), 1);
			Object before = row(visible);
			ObjectNode body = refused(list(only.http(), ""), 403, DENIED);
			assertThat(refused(delete(only.http(), visible), 403, DENIED)).isEqualTo(body);
			assertThat(refused(delete(only.http(), UUID.randomUUID()), 403, DENIED)).isEqualTo(body);
			assertThat(row(visible)).isEqualTo(before);
			assertThat(logs(only.id())).isEmpty();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", pub);
		}
	}

	/**
	 * P2D-14 꼴: boards 는 요청자가 조정할 수 있는 게시판만(이름 순). 조정할 수 없는 게시판·없는 게시판의 ?board= 는 같은 200 빈 목록이고 boards
	 * 는 그대로, UUID 꼴이 아니면 400.
	 */
	@Test
	void boards_는_C_에게_비공개_하나_E_에게_모든_게시판이고_조정할_수_없는_board_와_없는_board_는_같은_200_빈_목록_abc_는_400()
			throws Exception {
		UUID pub = board("am-b-pub", PUBLIC);
		UUID priv = board("am-b-priv", PRIVATE);
		UUID none = board("am-b-none", List.of());
		try {
			Login c = login("am_c");
			Login e = login("editor");
			UUID w = writer();
			UUID inPub = attachment(post(pub, w, "published", false), 3);
			UUID inPriv = attachment(post(priv, w, "published", false), 2);
			UUID inNone = attachment(post(none, w, "published", false), 1);
			JsonNode mine = ok(list(c.http(), ""));
			assertThat(boardIds(mine)).containsExactly(priv.toString());
			assertThat(itemIds(mine)).containsExactly(inPriv.toString());
			assertThat(mine.get("next").isNull()).isTrue();
			JsonNode item = mine.get("items").get(0);
			List<String> names = new ArrayList<>();
			item.properties().forEach(p -> names.add(p.getKey()));
			assertThat(names).containsExactly("id", "post_id", "post_title", "name", "size", "created_at");
			assertThat(item.get("post_title").asString()).isEqualTo("첨부 글");
			assertThat(item.get("name").asString()).isEqualTo("관리 메모.txt");
			assertThat(item.get("size").asLong()).isEqualTo(6);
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

	/** Review Focus 2: 조정할 수 없는 첨부의 id 를 before 로 주면 없는 id 와 같은 빈 목록이다 — 커서가 존재 오라클이 되지 않는다. */
	@Test
	void 조정할_수_없는_첨부를_before_로_주면_빈_목록이다() throws Exception {
		UUID pub = board("am-cur-pub", PUBLIC);
		UUID priv = board("am-cur-priv", PRIVATE);
		try {
			Login c = login("am_c");
			UUID w = writer();
			UUID privPost = post(priv, w, "published", false);
			UUID older = attachment(privPost, 10);
			UUID newer = attachment(privPost, 5);
			UUID outside = attachment(post(pub, w, "published", false), 1);
			UUID secret = attachment(post(priv, w, "published", true), 1);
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

	/** 해석 12: 최신순 200행, next 는 200번째 id, 다음 쪽은 before. 조정 모드라 숨긴 글의 첨부가 있다. */
	@Test
	void 목록은_200행씩_이전_다음으로_넘기고_숨긴_글의_첨부가_있다() throws Exception {
		UUID b = board("am-page", PUBLIC);
		try {
			Login e = login("editor");
			UUID hidden = post(b, writer(), "hidden", false);
			f.sql("INSERT INTO attachments (post_id, stored_path, original_name, mime_type, byte_size, created_at) "
					+ "SELECT ?, 'attachments/2026/12/' || gen_random_uuid(), 'a.txt', 'text/plain', 1, now() - n * interval '1 second' "
					+ "FROM generate_series(1, 201) n", hidden);
			List<String> newest = column("SELECT id FROM attachments WHERE post_id = ? ORDER BY created_at DESC, id DESC", hidden);
			assertThat(newest).hasSize(201);
			JsonNode first = ok(list(e.http(), "?board=" + b));
			assertThat(itemIds(first)).containsExactlyElementsOf(newest.subList(0, 200));
			assertThat(first.get("next").asString()).isEqualTo(newest.get(199));
			JsonNode second = ok(list(e.http(), "?board=" + b + "&before=" + newest.get(199)));
			assertThat(itemIds(second)).containsExactly(newest.get(200));
			assertThat(second.get("next").isNull()).isTrue();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}
}
