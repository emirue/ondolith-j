package dev.ondolithj.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 경쟁·교착을 사실로(Phase 2 스펙 5.4 「답글과의 경쟁」·「교착」, 13절, P2D-13, R2-27). 원시 연결(자동 커밋 끔, lock_timeout)로 잠금을 잡고
 * 다른 쪽을 HTTP 나 다른 연결로 보낸다. 행 잠금의 모드는 pg_locks 에 보이지 않으므로(튜플 머리에 있다) NOWAIT 충돌로 정하고, 표 수준 잠금만
 * pg_locks 로 본다. 실패를 기대하는 탐침은 그 연결의 마지막 문장이거나 따로 연 연결에서 보낸다 — 실패한 문장은 그 트랜잭션을 25P02 로 만든다.
 * 시험이 넣은 게시판은 그 시험의 finally 에서 지운다(글·댓글은 CASCADE).
 */
class CommentLockTest {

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

	/** 공개 프리셋 게시판·글 하나·작성자. */
	record Place(String slug, UUID board, UUID post, Login author) {
	}

	static Login login(String... roles) throws Exception {
		String email = "lock" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = f.user(email, roles);
		return new Login(id, f.loginAs(email));
	}

	static UUID uuid(Connection c, String sql, Object... params) throws SQLException {
		try (PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			try (ResultSet r = s.executeQuery()) {
				assertThat(r.next()).as(sql).isTrue();
				return r.getObject(1, UUID.class);
			}
		}
	}

	static UUID uuid(String sql, Object... params) throws SQLException {
		try (Connection c = f.db()) {
			return uuid(c, sql, params);
		}
	}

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

	static Place place(String slug) throws Exception {
		UUID board = uuid("INSERT INTO boards (slug, name) VALUES (?, '시험') RETURNING id", slug);
		for (String row : PUBLIC) {
			String[] rk = row.split(" ");
			uuid("INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT r.id, p.id, ? FROM roles r, permissions p "
					+ "WHERE r.key = ? AND p.key = ? RETURNING id", board, rk[0], rk[1]);
		}
		Login author = login();
		UUID post = uuid("INSERT INTO posts (board_id, author_id, title, body, body_html) VALUES (?, ?, '글', 'a', '<p>a</p>') RETURNING id",
				board, author.id());
		return new Place(slug, board, post, author);
	}

	static UUID comment(UUID post, UUID parent, String body) throws SQLException {
		return uuid("INSERT INTO comments (post_id, parent_id, body) VALUES (?, ?::uuid, ?) RETURNING id", post, parent, body);
	}

	/** 원시 연결: 자동 커밋 끔, 버그가 시험을 멈추지 않게 lock_timeout. 부른 쪽이 finally 에서 롤백·닫는다. */
	static Connection raw() throws SQLException {
		Connection c = f.db();
		c.setAutoCommit(false);
		try (Statement s = c.createStatement()) {
			s.execute("SET lock_timeout = '10s'");
		}
		return c;
	}

	static void close(Connection c) throws SQLException {
		if (c != null && !c.isClosed()) {
			c.rollback();
			c.close();
		}
	}

	static int pid(Connection c) throws SQLException {
		try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("SELECT pg_backend_pid()")) {
			r.next();
			return r.getInt(1);
		}
	}

	/** A-308 1단계(CommentsModController.LOCK)를 superuser 로 돌린다 — 잠근 행 수. */
	static int lock(Connection c, UUID... ids) throws SQLException {
		try (PreparedStatement s = c.prepareStatement(CommentsModController.LOCK)) {
			s.setObject(1, null);
			s.setBoolean(2, true);
			s.setObject(3, ids);
			int n = 0;
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					n++;
				}
			}
			return n;
		}
	}

	/** A-308 2~4단계 가운데 하나(바인드는 ids 하나) — 바꾼 행 수. */
	static int step(Connection c, String sql, UUID... ids) throws SQLException {
		try (PreparedStatement s = c.prepareStatement(sql)) {
			s.setObject(1, ids);
			return s.executeUpdate();
		}
	}

	/** sql 을 보내고 SQLState 를 돌려준다(성공이면 null). */
	static String state(Connection c, String sql, Object... params) {
		try (PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			s.execute();
			return null;
		}
		catch (SQLException e) {
			return e.getSQLState();
		}
	}

	interface Call {
		HttpResponse<String> send() throws Exception;
	}

	static CompletableFuture<HttpResponse<String>> async(Call call) {
		return CompletableFuture.supplyAsync(() -> {
			try {
				return call.send();
			}
			catch (Exception e) {
				throw new IllegalStateException(e);
			}
		});
	}

	static String reply(UUID parent) {
		return "{\"body\": \"답글\", \"parent_id\": \"" + parent + "\"}";
	}

	/**
	 * 스펙 13절 「FK 검사의 잠금 모드」: 답글 INSERT 의 FK 검사가 부모 행에 FOR KEY SHARE 를 잡는다. FOR NO KEY UPDATE 는 지나고 FOR UPDATE 만
	 * 막히는 행 잠금은 FOR KEY SHARE 뿐이다(문서 13.3.2 충돌 표). 표 수준에서는 그 검사가 잠그는 SELECT 를 했음이 RowShareLock 으로 보인다.
	 */
	@Test
	void 답글_INSERT_의_FK_검사는_부모_행에_FOR_KEY_SHARE_를_잡는다() throws Exception {
		Place at = place("lock-mode");
		Connection a = null;
		Connection b = null;
		Connection c = null;
		try {
			UUID x = comment(at.post(), null, "부모");
			a = raw();
			uuid(a, "INSERT INTO comments (post_id, parent_id, body) VALUES (?, ?, '답글') RETURNING id", at.post(), x);
			int pid = pid(a);
			// 표 수준: INSERT 의 RowExclusiveLock 과 함께 FK 검사의 잠그는 SELECT 가 RowShareLock 을 남긴다
			assertThat((String) one("SELECT string_agg(mode, ',' ORDER BY mode) FROM pg_locks WHERE pid = ? "
					+ "AND relation = 'comments'::regclass", pid)).contains("RowShareLock");
			b = raw();
			assertThat(state(b, "SELECT 1 FROM comments WHERE id = ? FOR NO KEY UPDATE NOWAIT", x)).isNull();
			c = raw();
			// c 의 마지막 문장이다 — 실패한 탐침은 그 트랜잭션을 중단시킨다
			assertThat(state(c, "SELECT 1 FROM comments WHERE id = ? FOR UPDATE NOWAIT", x)).isEqualTo("55P03");
		}
		finally {
			close(c);
			close(b);
			close(a);
			f.sql("DELETE FROM boards WHERE id = ?", at.board());
		}
	}

	/**
	 * P2D-13 경쟁(스펙 5.4 ⓐ): A-308 이 1단계 잠금을 잡은 동안 그 부모에 보낸 답글은 FK 검사에서 커밋까지 기다린다. 부모가 행 삭제됐으면 422
	 * errors.parent_id(500 아님), 툼스톤이 됐으면 201 이고 새 답글의 부모는 툼스톤이다(스펙 5.4 「한계」).
	 */
	@Test
	void A308_이_잠근_부모에_보낸_답글은_커밋까지_기다리고_부모가_지워지면_422_툼스톤이면_201() throws Exception {
		Place at = place("lock-reply");
		Connection a = null;
		try {
			Login member = login();
			String path = "/api/boards/" + at.slug() + "/posts/" + at.post() + "/comments";
			// (가) 자식 없는 X — 행 삭제
			UUID leaf = comment(at.post(), null, "자식 없음");
			a = raw();
			assertThat(lock(a, leaf)).isEqualTo(1);
			CompletableFuture<HttpResponse<String>> first = async(() -> member.http().post(path, reply(leaf)));
			f.awaitLockWaiters(1);
			assertThat(first).isNotDone();
			assertThat(step(a, CommentsModController.DELETE_REPLIES, leaf)).isZero();
			assertThat(step(a, CommentsModController.DELETE_LEAVES, leaf)).isEqualTo(1);
			a.commit();
			HttpResponse<String> gone = first.get(15, TimeUnit.SECONDS);
			assertThat(gone.statusCode()).as(gone.body()).isEqualTo(422);
			JsonNode body = json.readTree(gone.body());
			assertThat(body.at("/errors/parent_id").asString()).isEqualTo("답글을 달 수 없는 댓글입니다");
			assertThat(one("SELECT count(*) FROM comments WHERE post_id = ?", at.post())).isEqualTo(0L);
			close(a);
			// (나) 자식 있는 X — 툼스톤
			UUID parent = comment(at.post(), null, "자식 있음");
			comment(at.post(), parent, "먼저 단 답글");
			a = raw();
			assertThat(lock(a, parent)).isEqualTo(1);
			CompletableFuture<HttpResponse<String>> second = async(() -> member.http().post(path, reply(parent)));
			f.awaitLockWaiters(1);
			assertThat(second).isNotDone();
			assertThat(step(a, CommentsModController.DELETE_REPLIES, parent)).isZero();
			assertThat(step(a, CommentsModController.DELETE_LEAVES, parent)).isZero();
			assertThat(step(a, CommentsModController.TOMBSTONE, parent)).isEqualTo(1);
			a.commit();
			HttpResponse<String> made = second.get(15, TimeUnit.SECONDS);
			assertThat(made.statusCode()).as(made.body()).isEqualTo(201);
			UUID id = UUID.fromString(json.readTree(made.body()).get("id").asString());
			assertThat(one("SELECT parent_id FROM comments WHERE id = ?", id)).isEqualTo(parent);
			assertThat(one("SELECT deleted_at IS NOT NULL FROM comments WHERE id = ?", parent)).isEqualTo(true);
		}
		finally {
			close(a);
			f.sql("DELETE FROM boards WHERE id = ?", at.board());
		}
	}

	/** 스펙 5.4 ⓑ: 1단계 전에 FK 검사를 마친 답글이 있으면 1단계가 그 커밋을 기다리고, 3단계가 그 답글을 자식으로 봐 부모는 툼스톤이다. */
	@Test
	void 먼저_FK_검사를_마친_답글이_있으면_A308_삭제가_그_커밋을_기다리고_부모는_툼스톤() throws Exception {
		Place at = place("lock-first");
		Connection a = null;
		try {
			Login admin = login("admin");
			UUID x = comment(at.post(), null, "부모");
			a = raw();
			UUID late = uuid(a, "INSERT INTO comments (post_id, parent_id, body) VALUES (?, ?, '먼저 온 답글') RETURNING id", at.post(), x);
			CompletableFuture<HttpResponse<String>> delete = async(
					() -> admin.http().post("/api/admin/comments/delete", "{\"ids\": [\"" + x + "\"]}"));
			f.awaitLockWaiters(1);
			assertThat(delete).isNotDone();
			a.commit();
			HttpResponse<String> r = delete.get(15, TimeUnit.SECONDS);
			assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
			assertThat(one("SELECT body FROM comments WHERE id = ?", x)).isEqualTo("");
			assertThat(one("SELECT deleted_at IS NOT NULL FROM comments WHERE id = ?", x)).isEqualTo(true);
			assertThat(one("SELECT body FROM comments WHERE id = ?", late)).isEqualTo("먼저 온 답글");
		}
		finally {
			close(a);
			f.sql("DELETE FROM boards WHERE id = ?", at.board());
		}
	}

	/**
	 * R2-27·스펙 5.4 「교착」: 글 삭제(P-207)의 CASCADE 는 댓글을 만든 순으로, A-308 1단계는 id 순으로 잠근다. id 순과 만든 순이 반대인 X(먼저,
	 * id …f)·Y(나중, X 의 답글, id …1)에서 A-308 이 Y 를 잡은 중간에 글을 지우면 CASCADE 가 X 를 잡고 Y 를 기다린다. 그때 A-308 이 X 를
	 * 잠그면 교착이고 PostgreSQL 이 한쪽을 40P01 로 끊는다. 원시 쪽의 deadlock_timeout 을 늘려 검출을 앱 연결이 하게 한다 — 앱은 재시도하지
	 * 않으므로 그 요청은 500 이고 글·댓글은 그대로다.
	 */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void 글_삭제_CASCADE_와_A308_잠금이_엇갈리면_한쪽이_40P01(CapturedOutput out) throws Exception {
		Place at = place("lock-dead");
		Connection a = null;
		Connection probe = null;
		try {
			UUID x = UUID.fromString("0d000000-0000-4000-8000-00000000000f");
			UUID y = UUID.fromString("0d000000-0000-4000-8000-000000000001");
			// 한 문장으로 넣어 같은 페이지에 X 다음 Y 로 놓는다 — CASCADE 가 표 순서(seq scan)로 읽든 (post_id, created_at) 인덱스로 읽든 X 가
			// 먼저다. 전제가 깨지면 교착 시험이 아니라 전제에서 실패한다
			f.sql("INSERT INTO comments (id, post_id, parent_id, body, created_at) VALUES (?, ?, NULL, '먼저', now() - interval '1 minute'), "
					+ "(?, ?, ?, '나중', now())", x, at.post(), y, at.post(), x);
			assertThat(one("SELECT (SELECT ctid FROM comments WHERE id = ?) < (SELECT ctid FROM comments WHERE id = ?)", x, y))
				.isEqualTo(true);
			a = raw();
			try (Statement s = a.createStatement()) {
				s.execute("SET deadlock_timeout = '10s'");
				s.execute("SET lock_timeout = '20s'");
			}
			// 탐침 연결은 미리 연다 — 앱 연결의 교착 검사(기다린 지 1초)가 돌기 전에 A 가 X 를 기다려야 앱 쪽이 교착을 본다
			probe = raw();
			assertThat(lock(a, y)).isEqualTo(1);
			CompletableFuture<HttpResponse<String>> delete = async(
					() -> at.author().http().post("/api/boards/" + at.slug() + "/posts/" + at.post() + "/delete", ""));
			f.awaitLockWaiters(1);
			// 셋째 연결의 탐침: CASCADE 가 X 를 먼저 잡았다(A 에서 보내면 실패가 A 를 25P02 로 만든다)
			assertThat(state(probe, "SELECT 1 FROM comments WHERE id = ? FOR UPDATE NOWAIT", x)).isEqualTo("55P03");
			close(probe);
			probe = null;
			// A-308 이 이어서 X 를 잠근다 — 교착. 앱 연결(deadlock_timeout 1초)이 먼저 검출해 스스로 끊기고, A 는 X 를 얻는다
			assertThat(lock(a, x)).isEqualTo(1);
			HttpResponse<String> r = delete.get(15, TimeUnit.SECONDS);
			assertThat(r.statusCode()).as(r.body()).isEqualTo(500);
			assertThat(out.getAll()).contains("deadlock detected");
			a.rollback();
			assertThat(one("SELECT count(*) FROM posts WHERE id = ?", at.post())).isEqualTo(1L);
			assertThat(one("SELECT count(*) FROM comments WHERE id IN (?, ?)", x, y)).isEqualTo(2L);
		}
		finally {
			close(probe);
			close(a);
			f.sql("DELETE FROM boards WHERE id = ?", at.board());
		}
	}
}
