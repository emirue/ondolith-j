package dev.ondolithj.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.auth.BoardAccess;
import dev.ondolithj.auth.BoardScope;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.board.Expect.Act;
import dev.ondolithj.board.Expect.Board;
import dev.ondolithj.board.Expect.Post;
import dev.ondolithj.board.Expect.Who;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.util.ClassUtils;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 게시판 읽기 술어(Phase 2 스펙 1.2·1.6). 공개 정의 API 는 읽을 수 있는 요청자에게만 200 이고, 없음·못 읽음·형식이 틀린 슬러그는 같은 404 다.
 * 시험이 SQL 로 넣은 게시판·부여 행은 그 시험의 finally 에서 지운다(게시판을 지우면 범위 행은 CASCADE). 예외는 읽기 시험 표의 고정
 * 데이터(mx-*)로, start 에서 한 번 넣고 클래스 끝까지 둔다.
 */
class BoardReadMatrixTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static AuthFixture f;

	/**
	 * 시험 표의 경로 열(스펙 1.6). 2-A1 은 정의 API, 2-A2 가 공개 메뉴, 2-B 가 글 목록·단건, 2-D 가 댓글 목록과 A-308 셋, 3-J 가 대시보드를 더했다.
	 * 4-D1 이 껍데기 문서 둘(GET /board/…)을 더했다. 껍데기는 익명 고정(binds(null, …))이라 요청자 열을 돌지 않는다 — ops.ShellApiTest 의
	 * P4D_2 가 익명·관리자 쿠키에서 같은 대상의 익명 API 와 상태·값을, 없던 대상과 바이트를 대조한다(다른 슬러그 포함).
	 * 4-D2a 가 GET /sitemap.xml 을 더했다. 역시 익명 고정이고, ops.ShellApiTest 의 P4D_13 이 담긴 주소와 같은 대상의 익명 API 를 대조한다.
	 */
	static final Set<String> PATHS = Set.of("GET /api/boards/{slug}", "GET /api/menus", "GET /api/boards/{slug}/posts",
			"GET /api/boards/{slug}/posts/{id}", "GET /api/boards/{slug}/posts/{id}/comments", "GET /api/admin/comments",
			"POST /api/admin/comments/delete", "POST /api/admin/comments/{id}", "GET /api/attachments/{id}",
			"GET /api/admin/attachments", "POST /api/admin/attachments/{id}/delete", "GET /api/search", "GET /api/home",
			"GET /api/admin/posts", "POST /api/admin/posts/action", "GET /api/admin/dashboard", "GET /board/{slug}", "GET /board/{slug}/{id}",
			"GET /sitemap.xml");

	/**
	 * 표 밖 쓰기 경로 → 그 경로를 단언하는 시험 클래스(같은 패키지). 쓰기는 읽기 표의 요청자 열로 돌지 않고, 소유·관문·주소 묶음을 그 클래스가
	 * 따로 단언한다(스펙 1.6 대조 시험 문장, 해석 21).
	 */
	static final Map<String, String> WRITE_PATHS = Map.of("POST /api/boards/{slug}/posts", "PostsApiTest",
			"POST /api/boards/{slug}/posts/{id}", "PostsApiTest", "POST /api/boards/{slug}/posts/{id}/delete", "PostsApiTest",
			"POST /api/boards/{slug}/posts/{id}/comments", "CommentsApiTest", "POST /api/comments/{id}", "CommentsApiTest",
			"POST /api/comments/{id}/delete", "CommentsApiTest", "POST /api/boards/{slug}/media", "BoardMediaApiTest",
			"POST /api/boards/{slug}/posts/{id}/attachments", "AttachmentsApiTest", "POST /api/attachments/{id}/delete",
			"AttachmentsApiTest");

	/**
	 * 「다른 슬러그」 열을 도는 경로 — 슬러그와 글 id 를 함께 받는다. 단건·댓글 목록은 이 클래스가, 글 수정·삭제는 PostsApiTest 「P2B_4_…」가,
	 * 댓글 작성은 CommentsApiTest 「P2D_7_…」가 단언한다. 껍데기 글 문서는 ops.ShellApiTest 「P4D_2_비공개_대상은_…」가 단언한다.
	 */
	static final Set<String> OTHER_SLUG = Set.of("GET /api/boards/{slug}/posts/{id}", "POST /api/boards/{slug}/posts/{id}",
			"POST /api/boards/{slug}/posts/{id}/delete", "GET /api/boards/{slug}/posts/{id}/comments",
			"POST /api/boards/{slug}/posts/{id}/comments", "POST /api/boards/{slug}/posts/{id}/attachments", "GET /board/{slug}/{id}");

	static final Map<Board, String> SLUG = new EnumMap<>(Map.of(Board.PUBLIC, "mx-public", Board.MEMBERS, "mx-members",
			Board.PRIVATE, "mx-private", Board.NONE, "mx-none", Board.MISSING, "mx-nope", Board.Z, "mx-z"));

	/** 고정 계정의 id. N 은 없다(익명). */
	static final Map<Who, UUID> ID = new EnumMap<>(Who.class);

	/** 고정 게시판의 id. MISSING 은 없다. */
	static final Map<Board, UUID> BOARD_ID = new EnumMap<>(Board.class);

	/** 고정 글(스펙 1.6 글 상태 열): MISSING 을 뺀 게시판마다 상태 넷, 작성자는 W. DELETED 는 넣은 뒤 지운 id 다. */
	static final Map<Board, Map<Post, UUID>> POSTS = new EnumMap<>(Board.class);

	/**
	 * 고정 댓글(2-D 계획 해석 19): 고정 글마다 하나, 작성자 W, 본문은 「댓글 <게시판> <글 상태>」. DELETED 글의 댓글은 글을 지울 때 CASCADE 로
	 * 사라진다 — 그 id 가 「없는 댓글」이다.
	 */
	static final Map<Board, Map<Post, UUID>> COMMENTS = new EnumMap<>(Board.class);

	/**
	 * 고정 표지(2-E1 계획 해석 15): 고정 글마다 서로 다른 사진 행 하나(파일 없음, 썸네일 있음). id 는 시험이 정한 글자다 — 기대값을 구현의 SQL 로
	 * 만들지 않는다.
	 */
	static final Map<Board, Map<Post, UUID>> COVERS = new EnumMap<>(Board.class);

	/** 고정 글마다 첨부 하나(2-E2 해석 14). 파일 내용은 「첨부 <게시판> <글 상태>」. DELETED 글의 첨부는 CASCADE 로 사라진다 — 그 id 가 없는 첨부다. */
	static final Map<Board, Map<Post, UUID>> ATTACHMENTS = new EnumMap<>(Board.class);

	/** 원문 81 「지우면 게이트가 통과하지 않게」: 대조 시험이 이 이름의 @Test 메서드를 요구한다(P2E-9). */
	static final String DOWNLOAD_TEST = "첨부_다운로드는_요청자_열_모두에서_판정_함수와_같고_404_몸은_하나다";

	/** 범위 가능 키 여섯(원문 D15 2.4) — 조각을 직접 돌리는 대조의 키 축. */
	static final List<String> SCOPED = List.of("post.read", "post.write", "post.moderate", "post.read_secret",
			"comment.write", "comment.moderate");

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 질의 수를 세려고 pg_stat_statements 를 올린다(SiteThemeApiTest 와 같다)
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		f.start(false);
		f.sql("CREATE EXTENSION pg_stat_statements");
		// 읽기 시험 표의 고정 데이터(스펙 1.6): 게시판 다섯, 시험 역할 셋, 판정 함수와 같은 글자 목록의 부여 행, 계정 아홉, 글 스물
		for (Board b : Board.values()) {
			if (b != Board.MISSING) {
				BOARD_ID.put(b, board(SLUG.get(b)));
			}
		}
		for (String r : List.of("mx_o", "mx_s", "mx_c")) {
			role(r);
		}
		for (Expect.Grant g : Expect.grants()) {
			grant(g.role(), g.key(), g.board() == null ? null : BOARD_ID.get(g.board()));
		}
		for (Who w : Who.values()) {
			if (w != Who.N) {
				ID.put(w, f.user(email(w), switch (w) {
					case O -> new String[] { "mx_o" };
					case S -> new String[] { "mx_s" };
					case C -> new String[] { "mx_c" };
					case E, I -> new String[] { "editor" };
					case P -> new String[] { "operator" };
					case A -> new String[] { "admin" };
					default -> new String[0];
				}));
			}
		}
		// 값 표지(2-C 계획 해석 21): 게시판마다 목록 표시 필드 mark, 글마다 mark 값과 정의가 없는 키 gone(지운 필드의 값)
		for (UUID b : BOARD_ID.values()) {
			f.sql("INSERT INTO board_fields (board_id, key, label, field_type, show_in_list) VALUES (?, 'mark', '표지', 'text', true)", b);
		}
		for (Board b : BOARD_ID.keySet()) {
			Map<Post, UUID> posts = new EnumMap<>(Post.class);
			for (Post p : Post.values()) {
				posts.put(p, uuid("INSERT INTO posts (board_id, author_id, title, body, body_html, status, is_secret, custom_fields) "
						+ "VALUES (?, ?, ?, 'a', '<p>a</p>', ?, ?, jsonb_build_object('mark', ?::text, 'gone', ?::text)) RETURNING id",
						BOARD_ID.get(b), ID.get(Who.W), b + " " + p, p == Post.HIDDEN ? "hidden" : "published", p == Post.SECRET,
						b + " " + p, "gone-" + b + "-" + p));
			}
			Map<Post, UUID> comments = new EnumMap<>(Post.class);
			for (Post p : Post.values()) {
				comments.put(p, uuid("INSERT INTO comments (post_id, author_id, body) VALUES (?, ?, ?) RETURNING id", posts.get(p),
						ID.get(Who.W), "댓글 " + b + " " + p));
			}
			Map<Post, UUID> covers = new EnumMap<>(Post.class);
			for (Post p : Post.values()) {
				UUID m = UUID.randomUUID();
				f.sql("INSERT INTO media (id, stored_path, mime_type, width, height, byte_size, thumb_mime) "
						+ "VALUES (?, ?, 'image/jpeg', 1, 1, 1, 'image/jpeg')", m, "media/2026/12/" + m);
				f.sql("UPDATE posts SET cover_media_id = ? WHERE id = ?", m, posts.get(p));
				covers.put(p, m);
			}
			COVERS.put(b, covers);
			Map<Post, UUID> attachments = new EnumMap<>(Post.class);
			for (Post p : Post.values()) {
				UUID t = UUID.randomUUID();
				String stored = "attachments/2026/12/" + t;
				byte[] content = ("첨부 " + b + " " + p).getBytes(StandardCharsets.UTF_8);
				Files.createDirectories(f.uploads.resolve(stored).getParent());
				Files.write(f.uploads.resolve(stored), content);
				f.sql("INSERT INTO attachments (id, post_id, stored_path, original_name, mime_type, byte_size) "
						+ "VALUES (?, ?, ?, 'mx.txt', 'text/plain', ?)", t, posts.get(p), stored, content.length);
				attachments.put(p, t);
			}
			ATTACHMENTS.put(b, attachments);
			f.sql("DELETE FROM posts WHERE id = ?", posts.get(Post.DELETED));
			POSTS.put(b, posts);
			COMMENTS.put(b, comments);
		}
	}

	static String email(Who w) {
		return "mx" + w.name().toLowerCase(Locale.ROOT) + "@ondolith.test";
	}

	/**
	 * 요청자의 세션. N 은 쿠키 없음. I 는 해석 11: 활성으로 로그인한 뒤 SQL 로 비활성 — 그 세션의 첫 요청이 세션을 지우므로 요청마다 새로
	 * 연다(AuthFixture.start 가 로그인 한도를 올려 둔다).
	 */
	static TestHttp session(Who w) throws Exception {
		if (w == Who.N) {
			return f.http();
		}
		if (w == Who.I) {
			f.sql("UPDATE users SET is_active = true WHERE id = ?", ID.get(w));
			TestHttp h = f.loginAs(email(w));
			f.sql("UPDATE users SET is_active = false WHERE id = ?", ID.get(w));
			return h;
		}
		return f.loginAs(email(w));
	}

	@AfterAll
	static void stop() {
		f.close();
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

	static UUID board(String slug) throws SQLException {
		return uuid("INSERT INTO boards (slug, name) VALUES (?, '시험') RETURNING id", slug);
	}

	/** 역할 key 에 권한을 준다. board 가 null 이면 전역. 행이 하나 들어가야 한다. */
	static void grant(String role, String perm, UUID board) throws SQLException {
		uuid("INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT r.id, p.id, ?::uuid FROM roles r, permissions p "
				+ "WHERE r.key = ? AND p.key = ? RETURNING id", board, role, perm);
	}

	/** 원문 D15 2.4 「프리셋의 정확한 구성」의 공개·회원전용 행. */
	static void publicPreset(UUID board) throws SQLException {
		grant("anonymous", "post.read", board);
		membersPreset(board);
	}

	static void membersPreset(UUID board) throws SQLException {
		for (String p : List.of("post.read", "post.write", "comment.write")) {
			grant("member", p, board);
		}
		for (String p : List.of("post.moderate", "comment.moderate")) {
			grant("operator", p, board);
		}
	}

	static void role(String key) throws SQLException {
		f.sql("INSERT INTO roles (key, name) VALUES (?, '시험')", key);
	}

	/** 역할 key 의 부여 행을 모두 지운다(시험 역할은 user_roles 가 RESTRICT 라 역할은 남긴다). */
	static void dropGrants(String role) throws SQLException {
		f.sql("DELETE FROM role_permissions WHERE role_id = (SELECT id FROM roles WHERE key = ?)", role);
	}

	static UUID user(String... roles) throws SQLException {
		return f.user("board" + SEQ.incrementAndGet() + "@ondolith.test", roles);
	}

	static TestHttp login(String... roles) throws Exception {
		String email = "board" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, roles);
		return f.loginAs(email);
	}

	static HttpResponse<String> get(TestHttp http, String slug) throws Exception {
		return http.get("/api/boards/" + slug);
	}

	/** 404 몸에서 경로가 든 instance 만 뺀 것. 없는 게시판·못 읽는 게시판·형식이 틀린 슬러그가 같아야 한다. */
	static ObjectNode notFound(HttpResponse<String> r) {
		return notFound(r, "게시판을 찾을 수 없습니다");
	}

	/** 글 경로의 404(없는 글·못 읽는 글·다른 슬러그가 같아야 한다). */
	static ObjectNode noPost(HttpResponse<String> r) {
		return notFound(r, "글을 찾을 수 없습니다");
	}

	static ObjectNode notFound(HttpResponse<String> r, String detail) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(404);
		ObjectNode body = (ObjectNode) json.readTree(r.body());
		assertThat(body.get("detail").asString()).isEqualTo(detail);
		body.remove("instance");
		return body;
	}

	/** I 는 요청마다 새 세션이다(그 세션의 첫 요청이 세션을 지운다). 나머지는 h 를 다시 쓴다. */
	static HttpResponse<String> as(Who w, TestHttp h, String path) throws Exception {
		return (w == Who.I ? session(w) : h).get(path);
	}

	static String postPath(String slug, UUID id) {
		return "/api/boards/" + slug + "/posts/" + id;
	}

	static void ok(HttpResponse<String> r, String slug) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(200);
		assertThat(json.readTree(r.body()).get("slug").asString()).isEqualTo(slug);
	}

	/** 앱이 boards 를 읽은 횟수(이 시험의 통계 질의는 뺀다). */
	static long boardReads() throws SQLException {
		return reads("%FROM boards%");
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

	/** 조각을 그대로 돌린다: 머리 CTE(uid·superuser) + canOn(p, b.id). */
	static boolean can(Permission p, UUID uid, boolean su, String slug) {
		return f.ctx.getBean(JdbcClient.class)
			.sql(BoardAccess.ACTOR + " SELECT " + BoardAccess.canOn(p, "b.id") + " FROM boards b CROSS JOIN actor a WHERE b.slug = ?")
			.params(uid, su, slug).query(Boolean.class).single();
	}

	/** 원문 W2-12: 범위 부여는 그 게시판만 연다. 같은 키를 전역으로 주면 다른 게시판도 열린다. */
	@Test
	void P2A_1_게시판_A_범위_부여로는_B_가_404_이고_전역으로_주면_B_도_200() throws Exception {
		UUID a = board("w12-a");
		board("w12-b");
		role("w12_probe");
		try {
			grant("w12_probe", "post.read", a);
			TestHttp holder = login("w12_probe");
			TestHttp plain = login();
			ok(get(holder, "w12-a"), "w12-a");
			ObjectNode missing = notFound(get(holder, "w12-nope"));
			assertThat(notFound(get(holder, "w12-b"))).isEqualTo(missing);
			assertThat(notFound(get(plain, "w12-a"))).isEqualTo(missing);
			assertThat(notFound(get(plain, "w12-b"))).isEqualTo(missing);
			grant("w12_probe", "post.read", null);
			ok(get(holder, "w12-b"), "w12-b");
			assertThat(notFound(get(plain, "w12-b"))).isEqualTo(missing);
		}
		finally {
			dropGrants("w12_probe");
			f.sql("DELETE FROM boards WHERE slug IN ('w12-a', 'w12-b')");
		}
	}

	/** 허용 방향(Review Focus 3): 프리셋의 anonymous·member 부여가 R9 를 지나 실제로 읽힌다. */
	@Test
	void P2A_5_공개_프리셋은_익명과_회원이_회원전용은_회원만_읽는다() throws Exception {
		publicPreset(board("p5-public"));
		membersPreset(board("p5-members"));
		try {
			TestHttp anonymous = f.http();
			TestHttp member = login();
			ok(get(anonymous, "p5-public"), "p5-public");
			notFound(get(anonymous, "p5-members"));
			ok(get(member, "p5-public"), "p5-public");
			ok(get(member, "p5-members"), "p5-members");
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug IN ('p5-public', 'p5-members')");
		}
	}

	/** Review Focus 2: 형식이 틀린 슬러그는 DB 에 가지 않고, 없는 게시판과 같은 몸의 404 다. */
	@Test
	void 형식이_틀린_슬러그는_DB_에_가지_않고_없는_게시판과_같은_404() throws Exception {
		TestHttp http = f.http();
		long before = boardReads();
		ObjectNode missing = notFound(get(http, "mx-nope"));
		assertThat(boardReads() - before).isEqualTo(1);
		before = boardReads();
		for (String bad : List.of("MX-Public", "a".repeat(65), "a_b", "-a")) {
			assertThat(notFound(get(http, bad))).as(bad).isEqualTo(missing);
		}
		assertThat(boardReads() - before).isZero();
	}

	/** 해석 12: 정의 API 는 방문자 키 post.read 만 묻는다. 그래서 R9·익명 갈래·superuser 는 조각을 직접 돌려 본다. */
	@Test
	void canOn_조각을_직접_돌리면_R9_범위_superuser_가_맞다() throws Exception {
		UUID x = board("canon-x");
		board("canon-y");
		role("canon_probe");
		UUID member = user();
		UUID holder = user("canon_probe");
		try {
			// R9: 모두가 갖는 역할의 비방문자 부여는 효력이 없다
			grant("member", "post.moderate", x);
			grant("anonymous", "post.read_secret", x);
			assertThat(can(Permission.POST_MODERATE, member, false, "canon-x")).isFalse();
			assertThat(can(Permission.POST_READ_SECRET, null, false, "canon-x")).isFalse();
			// member 의 방문자 부여는 로그인 요청자에게만
			grant("member", "post.write", x);
			assertThat(can(Permission.POST_WRITE, member, false, "canon-x")).isTrue();
			assertThat(can(Permission.POST_WRITE, null, false, "canon-x")).isFalse();
			// 범위 부여는 그 게시판만, 전역은 모든 게시판
			grant("canon_probe", "post.moderate", x);
			assertThat(can(Permission.POST_MODERATE, holder, false, "canon-x")).isTrue();
			assertThat(can(Permission.POST_MODERATE, holder, false, "canon-y")).isFalse();
			f.sql("UPDATE role_permissions SET board_id = NULL WHERE role_id = (SELECT id FROM roles WHERE key = 'canon_probe')");
			assertThat(can(Permission.POST_MODERATE, holder, false, "canon-x")).isTrue();
			assertThat(can(Permission.POST_MODERATE, holder, false, "canon-y")).isTrue();
			// superuser 는 부여 없는 게시판도
			assertThat(can(Permission.POST_READ_SECRET, member, false, "canon-y")).isFalse();
			assertThat(can(Permission.POST_READ_SECRET, member, true, "canon-y")).isTrue();
		}
		finally {
			dropGrants("canon_probe");
			f.sql("DELETE FROM boards WHERE slug IN ('canon-x', 'canon-y')");
		}
		assertThatThrownBy(() -> BoardAccess.canOn(Permission.ADMIN_ACCESS, "b.id"))
			.isInstanceOf(IllegalArgumentException.class);
	}

	// ---- 읽기 시험 표(스펙 1.6, P2A-10) ----

	/** 손으로 쓴 표의 열 순서. I 는 표에 없다(판정 함수는 N 과 같게 낸다). */
	static final List<Who> COLS = List.of(Who.N, Who.M, Who.W, Who.O, Who.S, Who.C, Who.E, Who.P, Who.A);

	/** 스펙 1.6 게시판 읽기(○ 200 · × 404). 열은 COLS. */
	static final Map<Board, String> BOARD_READ = Map.of(
			Board.PUBLIC, "○○○○○○○○○",
			Board.MEMBERS, "×○○○○○○○○",
			Board.PRIVATE, "××××○×○○○",
			Board.NONE, "××××××○○○",
			Board.MISSING, "×××××××××");

	/** 스펙 3.4·S-25 can.write(○ 참 · × 거짓). 열은 COLS. 게시판 키만 본다 — HTTP 는 정의 API 의 200 칸에서 대조한다. */
	static final Map<Board, String> CAN_WRITE = Map.of(
			Board.PUBLIC, "×○○○○○○○○",
			Board.MEMBERS, "×○○○○○○○○",
			Board.PRIVATE, "××××××○○○",
			Board.NONE, "××××××○○○",
			Board.MISSING, "×××××××××");

	/** 스펙 5.4 can.comment(○ 참 · × 거짓). 열은 COLS. S 는 비공개 게시판의 comment.write 로 can.write 와 갈린다(해석 18). */
	static final Map<Board, String> CAN_COMMENT = Map.of(
			Board.PUBLIC, "×○○○○○○○○",
			Board.MEMBERS, "×○○○○○○○○",
			Board.PRIVATE, "××××○×○○○",
			Board.NONE, "××××××○○○",
			Board.MISSING, "×××××××××");

	/** 스펙 1.6 공개 모드 글(○ 있음·200 · × 없음·404). 게시판 「*」는 지움(모든 게시판). */
	static final List<String> PUBLIC_POST = List.of(
			"PUBLIC PUBLISHED ○○○○○○○○○",
			"PUBLIC HIDDEN ×××××××××",
			"PUBLIC SECRET ××○×××○○○",
			"MEMBERS PUBLISHED ×○○○○○○○○",
			"MEMBERS HIDDEN ×××××××××",
			"MEMBERS SECRET ××○×××○○○",
			"PRIVATE PUBLISHED ××××○×○○○",
			"PRIVATE HIDDEN ×××××××××",
			"PRIVATE SECRET ××××○×○○○",
			"NONE PUBLISHED ××××××○○○",
			"NONE HIDDEN ×××××××××",
			"NONE SECRET ××××××○○○",
			"* DELETED ×××××××××");

	/** 스펙 1.6 조정 모드 글: C 목록 · C 동작 · E·P·A 목록 · E·P·A 동작. post.moderate 와 comment.moderate 가 같은 표다. */
	static final List<String> MODERATE = List.of(
			"PUBLIC PUBLISHED × 403 ○ 통과",
			"PUBLIC HIDDEN × 404 ○ 통과",
			"PUBLIC SECRET × 404 ○ 통과",
			"MEMBERS PUBLISHED × 403 ○ 통과",
			"MEMBERS HIDDEN × 404 ○ 통과",
			"MEMBERS SECRET × 404 ○ 통과",
			"PRIVATE PUBLISHED ○ 통과 ○ 통과",
			"PRIVATE HIDDEN ○ 통과 ○ 통과",
			"PRIVATE SECRET × 404 ○ 통과",
			"NONE PUBLISHED × 404 ○ 통과",
			"NONE HIDDEN × 404 ○ 통과",
			"NONE SECRET × 404 ○ 통과",
			"* DELETED × 404·행없음 × 404·행없음");

	static List<Board> boards(String cell) {
		return cell.equals("*") ? List.of(Board.PUBLIC, Board.MEMBERS, Board.PRIVATE, Board.NONE)
				: List.of(Board.valueOf(cell));
	}

	/** 「404·행없음」(없는 대상)과 「404」(보이지 않는 대상)는 응답이 같다 — 행은 대상이 있는지로 갈린다(스펙 1.7). */
	static Act act(String cell) {
		return switch (cell) {
			case "통과" -> Act.PASS;
			case "403" -> Act.FORBIDDEN;
			case "404", "404·행없음" -> Act.NOT_FOUND;
			default -> throw new IllegalArgumentException(cell);
		};
	}

	@Test
	void 판정_함수가_손으로_쓴_게시판_읽기_표와_같다() {
		List<String> wrong = new ArrayList<>();
		BOARD_READ.forEach((b, cells) -> {
			for (int i = 0; i < COLS.size(); i++) {
				if (Expect.boardRead(COLS.get(i), b) != (cells.charAt(i) == '○')) {
					wrong.add(b + " " + COLS.get(i));
				}
			}
		});
		assertThat(BOARD_READ).hasSize(5);
		assertThat(wrong).isEmpty();
	}

	@Test
	void 판정_함수가_손으로_쓴_can_write_표와_같다() {
		List<String> wrong = new ArrayList<>();
		CAN_WRITE.forEach((b, cells) -> {
			for (int i = 0; i < COLS.size(); i++) {
				if (Expect.canWrite(COLS.get(i), b) != (cells.charAt(i) == '○')) {
					wrong.add(b + " " + COLS.get(i));
				}
			}
		});
		assertThat(CAN_WRITE).hasSize(5);
		assertThat(wrong).isEmpty();
	}

	@Test
	void 판정_함수가_손으로_쓴_can_comment_표와_같다() {
		List<String> wrong = new ArrayList<>();
		CAN_COMMENT.forEach((b, cells) -> {
			for (int i = 0; i < COLS.size(); i++) {
				if (Expect.canComment(COLS.get(i), b) != (cells.charAt(i) == '○')) {
					wrong.add(b + " " + COLS.get(i));
				}
			}
		});
		assertThat(CAN_COMMENT).hasSize(5);
		assertThat(wrong).isEmpty();
	}

	@Test
	void 판정_함수가_손으로_쓴_공개_모드_글_표와_같다() {
		List<String> wrong = new ArrayList<>();
		for (String row : PUBLIC_POST) {
			String[] c = row.split(" ");
			for (Board b : boards(c[0])) {
				for (int i = 0; i < COLS.size(); i++) {
					if (Expect.publicPost(COLS.get(i), b, Post.valueOf(c[1])) != (c[2].charAt(i) == '○')) {
						wrong.add(b + " " + c[1] + " " + COLS.get(i));
					}
				}
			}
		}
		assertThat(PUBLIC_POST).hasSize(13);
		assertThat(wrong).isEmpty();
	}

	@Test
	void 판정_함수가_손으로_쓴_조정_모드_글_표와_같다() {
		List<String> wrong = new ArrayList<>();
		for (String row : MODERATE) {
			String[] c = row.split(" ");
			Post p = Post.valueOf(c[1]);
			for (Board b : boards(c[0])) {
				for (String key : List.of("post.moderate", "comment.moderate")) {
					for (Who w : List.of(Who.C, Who.E, Who.P, Who.A)) {
						String list = w == Who.C ? c[2] : c[4];
						String act = w == Who.C ? c[3] : c[5];
						if (Expect.moderateList(w, b, p, key) != list.equals("○") || Expect.moderate(w, b, p, key) != act(act)) {
							wrong.add(b + " " + p + " " + key + " " + w);
						}
					}
				}
			}
		}
		assertThat(MODERATE).hasSize(13);
		assertThat(wrong).isEmpty();
	}

	/** 해석 14: 이동 대상 판정의 손으로 쓴 표(관리 경로의 C·E·P·A). 칸 차례는 PUBLIC·MEMBERS·PRIVATE·NONE·MISSING·Z. */
	@Test
	void 판정_함수가_손으로_쓴_이동_대상_표와_같다() {
		Map<Who, List<String>> table = Map.of(Who.C, List.of("403", "403", "통과", "404", "404", "404"), Who.E,
				List.of("통과", "통과", "통과", "통과", "404", "통과"), Who.P, List.of("통과", "통과", "통과", "통과", "404", "통과"),
				Who.A, List.of("통과", "통과", "통과", "통과", "404", "통과"));
		List<String> wrong = new ArrayList<>();
		table.forEach((w, row) -> {
			for (Board b : Board.values()) {
				if (Expect.moveTarget(w, b) != act(row.get(b.ordinal()))) {
					wrong.add(w + " " + b);
				}
			}
		});
		assertThat(List.of(Board.values())).containsExactly(Board.PUBLIC, Board.MEMBERS, Board.PRIVATE, Board.NONE, Board.MISSING,
				Board.Z);
		assertThat(wrong).isEmpty();
	}

	/** P2A-10: 판정 함수의 출처가 구현과 같으면 같은 실수를 함께 한다. 같은 패키지라 import 없이 닿는 Preset 도 글자로 본다. */
	@Test
	void 판정_함수_소스는_구현의_권한_출처를_읽지_않는다() throws Exception {
		String src = Files.readString(Path.of("src/test/java/dev/ondolithj/board/Expect.java"));
		assertThat(src).contains("final class Expect")
			.doesNotContain("import dev.ondolithj", "dev.ondolithj.auth", "Permission", "Preset", "role_permissions");
	}

	/**
	 * P2A-10·P2A-9(M 열): 요청자 열 열 개 × 게시판(표 밖 Z 포함). 200 이면 판정이 참이고 can.write·can.comment 가 판정 함수와 같으며, 404 의 몸은 모두
	 * 없는 게시판과 같다.
	 */
	@Test
	void 정의_API_는_요청자_열_모두에서_판정_함수와_같다() throws Exception {
		ObjectNode missing = notFound(get(f.http(), SLUG.get(Board.MISSING)));
		List<String> wrong = new ArrayList<>();
		for (Who w : Who.values()) {
			TestHttp h = w == Who.I ? null : session(w);
			for (Board b : Board.values()) {
				HttpResponse<String> r = get(w == Who.I ? session(w) : h, SLUG.get(b));
				if (r.body().contains("gone-")) {
					wrong.add(w + " " + b + " gone-");
				}
				if (r.statusCode() == 200) {
					ok(r, SLUG.get(b));
					// 해석 21: 정의는 지금 필드 mark 하나뿐이다
					List<String> keys = new ArrayList<>();
					json.readTree(r.body()).path("fields").forEach(i -> keys.add(i.get("key").asString()));
					if (!keys.equals(List.of("mark"))) {
						wrong.add(w + " " + b + " fields " + keys);
					}
					JsonNode write = json.readTree(r.body()).at("/can/write");
					assertThat(write.isBoolean()).as("%s %s %s", w, b, r.body()).isTrue();
					if (write.asBoolean() != Expect.canWrite(w, b)) {
						wrong.add(w + " " + b + " can.write " + write);
					}
					JsonNode comment = json.readTree(r.body()).at("/can/comment");
					assertThat(comment.isBoolean()).as("%s %s %s", w, b, r.body()).isTrue();
					if (comment.asBoolean() != Expect.canComment(w, b)) {
						wrong.add(w + " " + b + " can.comment " + comment);
					}
				}
				else {
					assertThat(notFound(r)).as("%s %s", w, b).isEqualTo(missing);
				}
				if ((r.statusCode() == 200) != Expect.boardRead(w, b)) {
					wrong.add(w + " " + b + " " + r.statusCode());
				}
			}
		}
		assertThat(wrong).isEmpty();
	}

	/**
	 * 해석 12 의 보강: 정의 API 는 방문자 키 post.read 만 물어 R9 의 닫힌 방향이 HTTP 로 보이지 않는다. 그래서 고정 데이터 위에서 조각을
	 * 직접 돌려 범위 가능 키 여섯 모두를 판정 함수와 맞춘다. I 는 세션의 성질(ActorQuery)이라 조각 대조에서 뺀다.
	 */
	@Test
	void canOn_조각이_고정_데이터의_모든_칸에서_판정_함수와_같다() {
		List<String> wrong = new ArrayList<>();
		for (Who w : Who.values()) {
			for (Board b : Board.values()) {
				if (w == Who.I || b == Board.MISSING) {
					continue;
				}
				for (String key : SCOPED) {
					if (can(Permission.ofKey(key).orElseThrow(), ID.get(w), w == Who.A, SLUG.get(b)) != Expect.canOn(w, key, b)) {
						wrong.add(w + " " + b + " " + key);
					}
				}
			}
		}
		assertThat(wrong).isEmpty();
	}

	/**
	 * BQ12: 실행 중 컨텍스트의 @BoardScope 처리기 집합이 표의 경로 열과 쓰기 목록을 합친 것과 같다. 쓰기 목록의 값은 같은 패키지에 있는 시험
	 * 클래스다. 슬러그와 다른 경로 변수를 함께 받으면 「다른 슬러그」 열에 있어야 한다.
	 */
	@Test
	void BoardScope_처리기_집합이_시험_표의_경로와_같다() throws Exception {
		Set<String> scoped = new TreeSet<>();
		f.ctx.getBeansOfType(RequestMappingHandlerMapping.class).values().forEach(m -> m.getHandlerMethods().forEach((info, h) -> {
			if (AnnotatedElementUtils.hasAnnotation(h.getMethod(), BoardScope.class)) {
				info.getMethodsCondition().getMethods()
					.forEach(rm -> info.getPatternValues().forEach(p -> scoped.add(rm.name() + " " + p)));
			}
		}));
		Set<String> listed = new TreeSet<>(PATHS);
		listed.addAll(WRITE_PATHS.keySet());
		assertThat(scoped).isEqualTo(listed);
		for (String test : WRITE_PATHS.values()) {
			assertThat(Class.forName("dev.ondolithj.board." + test)).isNotNull();
		}
		assertThat(scoped.stream().filter(k -> k.contains("{slug}") && k.replace("{slug}", "").contains("{")).toList())
			.containsExactlyInAnyOrderElementsOf(OTHER_SLUG);
		assertThat(BoardReadMatrixTest.class.getDeclaredMethod(DOWNLOAD_TEST).isAnnotationPresent(Test.class)).isTrue();
	}

	/** 앱이 ActorQuery 를 보낸 횟수 — users u 와 user_roles 를 함께 담은 문장(이 시험의 통계 질의는 뺀다). */
	static long actorQueries() throws SQLException {
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT coalesce(sum(calls), 0) FROM pg_stat_statements "
						+ "WHERE query ILIKE '%FROM users u%' AND query ILIKE '%user_roles%' AND query NOT ILIKE '%pg_stat_statements%'");
				ResultSet r = s.executeQuery()) {
			r.next();
			return r.getLong(1);
		}
	}

	/** Review Focus 1: 익명은 1-A 대로 권한 질의가 없고, 로그인 요청자는 세션 복원의 한 번(R1). 게시판 질의는 둘 다 하나. */
	@Test
	void 익명_정의_요청은_ActorQuery_를_부르지_않고_로그인은_한_번() throws Exception {
		TestHttp member = session(Who.M);
		long actor = actorQueries();
		long boards = boardReads();
		ok(get(f.http(), "mx-public"), "mx-public");
		assertThat(actorQueries() - actor).isZero();
		assertThat(boardReads() - boards).isEqualTo(1);
		actor = actorQueries();
		boards = boardReads();
		ok(get(member, "mx-public"), "mx-public");
		assertThat(actorQueries() - actor).isEqualTo(1);
		assertThat(boardReads() - boards).isEqualTo(1);
	}

	/**
	 * P2A-16(해석 19): 고정 게시판 여섯(MISSING·Z 포함)마다 /board/<slug> 항목과 자식 하나. 요청자 열 열 개의 공개 메뉴에서 항목이 있는지가
	 * 판정 함수와 같고, 있는 항목은 자식을 하나 가진다. 메뉴 판정 = 게시판 읽기라 Expect 를 그대로 쓴다.
	 */
	@Test
	void 공개_메뉴는_요청자_열_모두에서_판정_함수와_같다() throws Exception {
		try {
			for (Board b : Board.values()) {
				UUID m = uuid("INSERT INTO menus (title, url) VALUES (?, ?) RETURNING id", b.name(), "/board/" + SLUG.get(b));
				uuid("INSERT INTO menus (title, url, parent_id) VALUES (?, '/a', ?) RETURNING id", b.name() + "-1", m);
			}
			List<String> wrong = new ArrayList<>();
			for (Who w : Who.values()) {
				HttpResponse<String> r = session(w).get("/api/menus");
				assertThat(r.statusCode()).as("%s %s", w, r.body()).isEqualTo(200);
				Set<String> seen = new TreeSet<>();
				for (var n : json.readTree(r.body()).get("items")) {
					String title = n.get("title").asString();
					seen.add(title);
					// 읽을 수 있는 게시판 항목은 자식 하나를 그대로 갖고, 읽을 수 없는 항목은 빠지며 그 자식("<이름>-1")이 뿌리로 올라온다
					int kids = title.endsWith("-1") ? 0 : 1;
					if (n.get("children").size() != kids
							|| (kids == 1 && !n.get("children").get(0).get("title").asString().equals(title + "-1"))) {
						wrong.add(w + " " + title + " 자식");
					}
				}
				Set<String> expected = new TreeSet<>();
				for (Board b : Board.values()) {
					expected.add(Expect.boardRead(w, b) ? b.name() : b.name() + "-1");
				}
				if (!seen.equals(expected)) {
					wrong.add(w + " " + seen + " ≠ " + expected);
				}
			}
			assertThat(wrong).isEmpty();
		}
		finally {
			f.sql("DELETE FROM menus");
		}
	}

	/** 해석 15(R1 확장): 공개 메뉴도 정의 API 와 같다 — 익명은 권한 질의가 없고 로그인 요청자는 세션 복원의 한 번. 메뉴 질의는 둘 다 하나. */
	@Test
	void 익명_메뉴_요청은_ActorQuery_를_부르지_않고_로그인은_한_번() throws Exception {
		TestHttp member = session(Who.M);
		long actor = actorQueries();
		long menus = reads("%FROM menus%");
		assertThat(f.http().get("/api/menus").statusCode()).isEqualTo(200);
		assertThat(actorQueries() - actor).isZero();
		assertThat(reads("%FROM menus%") - menus).isEqualTo(1);
		actor = actorQueries();
		menus = reads("%FROM menus%");
		assertThat(member.get("/api/menus").statusCode()).isEqualTo(200);
		assertThat(actorQueries() - actor).isEqualTo(1);
		assertThat(reads("%FROM menus%") - menus).isEqualTo(1);
	}

	// ---- 읽기 시험 표의 2-B 열(스펙 1.6, P2B-5) ----

	/** 목록: 200 은 게시판 읽기와 같고, 항목은 공개 모드 글이며 「전체 N건」이 그 수다. 404 몸은 없는 게시판과 같다. */
	@Test
	void 목록은_요청자_열_모두에서_판정_함수와_같다() throws Exception {
		ObjectNode missing = notFound(f.http().get("/api/boards/" + SLUG.get(Board.MISSING) + "/posts"));
		List<String> wrong = new ArrayList<>();
		for (Who w : Who.values()) {
			TestHttp h = w == Who.I ? null : session(w);
			for (Board b : Board.values()) {
				HttpResponse<String> r = as(w, h, "/api/boards/" + SLUG.get(b) + "/posts");
				if (r.body().contains("gone-")) {
					wrong.add(w + " " + b + " gone-");
				}
				if ((r.statusCode() == 200) != Expect.boardRead(w, b)) {
					wrong.add(w + " " + b + " " + r.statusCode());
					continue;
				}
				if (r.statusCode() != 200) {
					assertThat(notFound(r)).as("%s %s", w, b).isEqualTo(missing);
					continue;
				}
				JsonNode l = json.readTree(r.body());
				// 항목마다 (id, fields.mark) — 값이 글과 같은 술어를 따른다(해석 21, 기대값은 판정 함수와 글자)
				Set<String> got = new TreeSet<>();
				l.get("items").forEach(i -> got.add(i.get("id").asString() + " " + i.at("/fields/mark").asString("")));
				Set<String> want = new TreeSet<>();
				for (Post p : List.of(Post.PUBLISHED, Post.HIDDEN, Post.SECRET)) {
					if (Expect.publicPost(w, b, p)) {
						want.add(POSTS.get(b).get(p) + " " + b + " " + p);
					}
				}
				if (!got.equals(want) || l.get("total").asLong() != Expect.listed(w, b)) {
					wrong.add(w + " " + b + " 항목 " + got.size() + "/" + want.size() + " total " + l.get("total"));
				}
				// 2-D: 고정 글마다 댓글 하나 — 댓글 수도 글과 같은 행의 부질의다
				l.get("items").forEach(i -> {
					if (!i.has("comment_count") || i.get("comment_count").asLong() != 1) {
						wrong.add(w + " " + b + " comment_count " + i.get("comment_count"));
					}
				});
			}
		}
		assertThat(wrong).isEmpty();
	}

	/**
	 * P2F-1 게시판 안 q 열(2-F 계획 해석 14): q 는 게시판 enum 이름 소문자 — 고정 글 제목(「<게시판> <글 상태>」)의 낱말이라 그 게시판의 고정 글이
	 * 모두 맞는다. 200 은 게시판 읽기와 같고, 항목은 공개 모드 글, total 은 그 수, capped 는 거짓이다. 404 몸은 없는 게시판과 같다.
	 */
	@Test
	void 게시판_안_q_는_요청자_열_모두에서_판정_함수와_같다() throws Exception {
		ObjectNode missing = notFound(f.http().get("/api/boards/" + SLUG.get(Board.MISSING) + "/posts"));
		List<String> wrong = new ArrayList<>();
		for (Who w : Who.values()) {
			TestHttp h = w == Who.I ? null : session(w);
			for (Board b : Board.values()) {
				HttpResponse<String> r = as(w, h,
						"/api/boards/" + SLUG.get(b) + "/posts?q=" + b.name().toLowerCase(Locale.ROOT));
				if ((r.statusCode() == 200) != Expect.boardRead(w, b)) {
					wrong.add(w + " " + b + " " + r.statusCode());
					continue;
				}
				if (r.statusCode() != 200) {
					assertThat(notFound(r)).as("%s %s", w, b).isEqualTo(missing);
					continue;
				}
				JsonNode l = json.readTree(r.body());
				Set<String> got = new TreeSet<>();
				l.get("items").forEach(i -> got.add(i.get("id").asString()));
				Set<String> want = new TreeSet<>();
				for (Post p : List.of(Post.PUBLISHED, Post.HIDDEN, Post.SECRET)) {
					if (Expect.publicPost(w, b, p)) {
						want.add(POSTS.get(b).get(p).toString());
					}
				}
				if (!got.equals(want) || l.get("total").asLong() != Expect.listed(w, b) || !l.path("capped").isBoolean()
						|| l.path("capped").asBoolean()) {
					wrong.add(w + " " + b + " 항목 " + got.size() + "/" + want.size() + " total " + l.get("total") + " capped "
							+ l.get("capped"));
				}
			}
		}
		assertThat(wrong).isEmpty();
	}

	/**
	 * P2F-1 통합 검색 열(2-F 계획 해석 14): 낱말 셋(published·hidden·secret)은 고정 글 제목의 상태 낱말이다. 늘 200 이고, 항목은 모든 고정
	 * 게시판 × 그 상태 가운데 공개 모드 글이며 total 이 그 수다(hidden 은 모든 칸에서 0). 보이지 않는 고정 글의 id·제목은 응답 글자 어디에도
	 * 없다 — 요약·순서로 새지 않는다(갤러리 표지 열과 같은 단언).
	 */
	@Test
	void 통합_검색은_요청자_열_모두에서_판정_함수와_같고_보이지_않는_글은_응답_어디에도_없다() throws Exception {
		List<String> wrong = new ArrayList<>();
		for (Who w : Who.values()) {
			TestHttp h = w == Who.I ? null : session(w);
			for (Post word : List.of(Post.PUBLISHED, Post.HIDDEN, Post.SECRET)) {
				HttpResponse<String> r = as(w, h, "/api/search?q=" + word.name().toLowerCase(Locale.ROOT));
				if (r.statusCode() != 200) {
					wrong.add(w + " " + word + " " + r.statusCode());
					continue;
				}
				Set<String> want = new TreeSet<>();
				for (Board b : POSTS.keySet()) {
					for (Post p : Post.values()) {
						boolean shown = p == word && Expect.publicPost(w, b, p);
						if (shown) {
							want.add(POSTS.get(b).get(p).toString());
						}
						else if (r.body().contains(POSTS.get(b).get(p).toString()) || r.body().contains(b + " " + p)) {
							wrong.add(w + " " + word + " 보이지 않는 글 " + b + " " + p);
						}
					}
				}
				JsonNode l = json.readTree(r.body());
				Set<String> got = new TreeSet<>();
				l.get("items").forEach(i -> got.add(i.get("id").asString()));
				if (!got.equals(want) || l.get("total").asLong() != want.size() || l.path("capped").asBoolean(true)) {
					wrong.add(w + " " + word + " 항목 " + got.size() + "/" + want.size() + " total " + l.get("total"));
				}
			}
		}
		assertThat(wrong).isEmpty();
	}

	/**
	 * P2E-5(스펙 1.6 「갤러리 표지」 열): 200 목록의 항목마다 cover 는 그 글의 고정 표지 썸네일이다. 판정 함수가 보이지 않는다고 한 글(숨김·남의
	 * 비밀글·지운 글·읽을 수 없는 게시판의 글)의 표지 id 는 응답 어디에도 없다. 사진 주소 자체는 「주소를 아는 누구나」다(BoardMediaApiTest
	 * 「GAP_33_…」) — 이 열은 목록이 표지로 그 주소를 흘리지 않는지 본다.
	 */
	@Test
	void 갤러리_표지는_요청자_열_모두에서_목록과_같고_보이지_않는_글의_표지는_응답에_없다() throws Exception {
		List<String> wrong = new ArrayList<>();
		for (Who w : Who.values()) {
			TestHttp h = w == Who.I ? null : session(w);
			for (Board b : Board.values()) {
				HttpResponse<String> r = as(w, h, "/api/boards/" + SLUG.get(b) + "/posts");
				for (Board ob : COVERS.keySet()) {
					for (Post p : Post.values()) {
						boolean shown = ob == b && r.statusCode() == 200 && p != Post.DELETED && Expect.publicPost(w, ob, p);
						if (!shown && r.body().contains(COVERS.get(ob).get(p).toString())) {
							wrong.add(w + " " + b + " 보이지 않는 표지 " + ob + " " + p);
						}
					}
				}
				if (r.statusCode() != 200) {
					continue;
				}
				Map<String, Post> byId = new HashMap<>();
				POSTS.get(b).forEach((p, id) -> byId.put(id.toString(), p));
				json.readTree(r.body()).get("items").forEach(i -> {
					Post p = byId.get(i.get("id").asString());
					String want = "/api/media/" + COVERS.get(b).get(p) + "/thumb";
					JsonNode cover = i.path("cover");
					if (!cover.isString() || !want.equals(cover.asString())) {
						wrong.add(w + " " + b + " " + p + " cover " + i.get("cover"));
					}
				});
			}
		}
		assertThat(wrong).isEmpty();
	}

	@Test
	void 단건은_요청자_열_모두에서_판정_함수와_같고_404_몸은_하나다() throws Exception {
		ObjectNode missing = noPost(f.http().get(postPath(SLUG.get(Board.PUBLIC), UUID.randomUUID())));
		List<String> wrong = new ArrayList<>();
		for (Who w : Who.values()) {
			TestHttp h = w == Who.I ? null : session(w);
			for (Board b : POSTS.keySet()) {
				for (Post p : Post.values()) {
					UUID id = POSTS.get(b).get(p);
					HttpResponse<String> r = as(w, h, postPath(SLUG.get(b), id));
					if (r.body().contains("gone-")) {
						wrong.add(w + " " + b + " " + p + " gone-");
					}
					if (r.statusCode() == 200) {
						JsonNode v = json.readTree(r.body());
						if (!v.get("id").asString().equals(id.toString())) {
							wrong.add(w + " " + b + " " + p + " 다른 글");
						}
						if (!String.valueOf(v.get("custom_fields")).equals(json.writeValueAsString(Map.of("mark", b + " " + p)))) {
							wrong.add(w + " " + b + " " + p + " custom_fields " + v.get("custom_fields"));
						}
					}
					else {
						assertThat(noPost(r)).as("%s %s %s", w, b, p).isEqualTo(missing);
					}
					if ((r.statusCode() == 200) != Expect.publicPost(w, b, p)) {
						wrong.add(w + " " + b + " " + p + " " + r.statusCode());
					}
				}
			}
		}
		assertThat(wrong).isEmpty();
	}

	/**
	 * P2E-9(스펙 1.6 「첨부 다운로드」 열): 첨부 id 로 직접 요청해도 부모 글의 공개 모드 술어를 다시 본다(원문 15 8절 1순위). 모든 요청자 열 × 고정
	 * 게시판 × 글 상태에서 200 이면 몸이 고정 내용이고, 아니면 404 이며 몸이 없는 첨부의 404 와 같다.
	 */
	@Test
	void 첨부_다운로드는_요청자_열_모두에서_판정_함수와_같고_404_몸은_하나다() throws Exception {
		ObjectNode missing = notFound(f.http().get("/api/attachments/" + UUID.randomUUID()), "첨부를 찾을 수 없습니다");
		List<String> wrong = new ArrayList<>();
		for (Who w : Who.values()) {
			TestHttp h = w == Who.I ? null : session(w);
			for (Board b : ATTACHMENTS.keySet()) {
				for (Post p : Post.values()) {
					HttpResponse<String> r = as(w, h, "/api/attachments/" + ATTACHMENTS.get(b).get(p));
					if (Expect.publicPost(w, b, p)) {
						if (r.statusCode() != 200 || !r.body().equals("첨부 " + b + " " + p)) {
							wrong.add(w + " " + b + " " + p + " " + r.statusCode() + " " + r.body());
						}
					}
					else if (r.statusCode() != 404) {
						wrong.add(w + " " + b + " " + p + " " + r.statusCode());
					}
					else {
						assertThat(notFound(r, "첨부를 찾을 수 없습니다")).as("%s %s %s", w, b, p).isEqualTo(missing);
					}
				}
			}
		}
		assertThat(wrong).isEmpty();
	}

	/** 스펙 1.6 「다른 슬러그」 열: PUBLIC 의 글은 MEMBERS 슬러그로, 나머지는 PUBLIC 슬러그로 부른다 — 둘 다 넓게 읽히는 게시판이다. */
	@Test
	void 다른_슬러그로_부른_단건은_모든_칸_404() throws Exception {
		ObjectNode missing = noPost(f.http().get(postPath(SLUG.get(Board.PUBLIC), UUID.randomUUID())));
		List<String> wrong = new ArrayList<>();
		for (Who w : Who.values()) {
			TestHttp h = w == Who.I ? null : session(w);
			for (Board b : POSTS.keySet()) {
				String other = SLUG.get(b == Board.PUBLIC ? Board.MEMBERS : Board.PUBLIC);
				for (Post p : Post.values()) {
					HttpResponse<String> r = as(w, h, postPath(other, POSTS.get(b).get(p)));
					if (r.statusCode() != 404) {
						wrong.add(w + " " + b + " " + p + " " + r.statusCode());
					}
					else {
						assertThat(noPost(r)).as("%s %s %s", w, b, p).isEqualTo(missing);
					}
				}
			}
		}
		assertThat(wrong).isEmpty();
	}

	// ---- 읽기 시험 표의 2-D 열(스펙 1.6, P2D-9) ----

	static String commentsPath(String slug, UUID post) {
		return postPath(slug, post) + "/comments";
	}

	/**
	 * P2D-9: 댓글 목록은 부모 글의 공개 모드를 따른다. 200 이면 그 글의 고정 댓글 하나뿐이고(기대값은 판정 함수와 고정 데이터의 글자), 404 몸은
	 * 없는 글과 같다 — 못 읽는 글·숨긴 글·없는 글을 가르지 않는다.
	 */
	@Test
	void 댓글_목록은_요청자_열_모두에서_판정_함수와_같고_404_몸은_글과_같다() throws Exception {
		ObjectNode missing = noPost(f.http().get(commentsPath(SLUG.get(Board.PUBLIC), UUID.randomUUID())));
		List<String> wrong = new ArrayList<>();
		for (Who w : Who.values()) {
			TestHttp h = w == Who.I ? null : session(w);
			for (Board b : POSTS.keySet()) {
				for (Post p : Post.values()) {
					HttpResponse<String> r = as(w, h, commentsPath(SLUG.get(b), POSTS.get(b).get(p)));
					if (r.statusCode() == 200) {
						Set<String> got = new TreeSet<>();
						json.readTree(r.body()).get("items")
							.forEach(i -> got.add(i.get("id").asString() + " " + i.get("body").asString()));
						if (!got.equals(Set.of(COMMENTS.get(b).get(p) + " 댓글 " + b + " " + p))) {
							wrong.add(w + " " + b + " " + p + " 항목 " + got);
						}
					}
					else {
						assertThat(noPost(r)).as("%s %s %s", w, b, p).isEqualTo(missing);
					}
					if ((r.statusCode() == 200) != Expect.publicPost(w, b, p)) {
						wrong.add(w + " " + b + " " + p + " " + r.statusCode());
					}
				}
			}
		}
		assertThat(wrong).isEmpty();
	}

	/** 스펙 1.6 「다른 슬러그」 열: 단건과 같은 슬러그 고르기. 글의 게시판이 아닌 슬러그로 부른 댓글 목록은 모든 칸에서 없는 글과 같은 404 다. */
	@Test
	void 다른_슬러그로_부른_댓글_목록은_모든_칸_404() throws Exception {
		ObjectNode missing = noPost(f.http().get(commentsPath(SLUG.get(Board.PUBLIC), UUID.randomUUID())));
		List<String> wrong = new ArrayList<>();
		for (Who w : Who.values()) {
			TestHttp h = w == Who.I ? null : session(w);
			for (Board b : POSTS.keySet()) {
				String other = SLUG.get(b == Board.PUBLIC ? Board.MEMBERS : Board.PUBLIC);
				for (Post p : Post.values()) {
					HttpResponse<String> r = as(w, h, commentsPath(other, POSTS.get(b).get(p)));
					if (r.statusCode() != 404) {
						wrong.add(w + " " + b + " " + p + " " + r.statusCode());
					}
					else {
						assertThat(noPost(r)).as("%s %s %s", w, b, p).isEqualTo(missing);
					}
				}
			}
		}
		assertThat(wrong).isEmpty();
	}

	/** 그 계정이 남긴 comment.denied 행 수. */
	static long denied(Who w) throws SQLException {
		return denied(w, "comment.denied");
	}

	static long denied(Who w, String action) throws SQLException {
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT count(*) FROM operation_logs WHERE actor_user_id = ? AND action = ?")) {
			s.setObject(1, ID.get(w));
			s.setString(2, action);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getLong(1);
			}
		}
	}

	/** 댓글 행(글자). 없으면 「없음」. */
	static String commentRow(UUID id) throws SQLException {
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement(
						"SELECT row(post_id, parent_id, author_id, body, deleted_at, created_at, updated_at)::text FROM comments WHERE id = ?")) {
			s.setObject(1, id);
			try (ResultSet r = s.executeQuery()) {
				return r.next() ? r.getString(1) : "없음";
			}
		}
	}

	/**
	 * P2D-9 A-308 목록 열: N·I 는 401, admin.access 가 없는 M·W·O·S 는 403(표 밖). C·E·P·A 는 200 이고, 고정 댓글 가운데 items 에 있는 것과
	 * boards 의 고정 게시판이 판정 함수(조정 모드 목록·canOn)와 같다. 지움 칸의 댓글은 없다.
	 */
	@Test
	void A308_목록은_요청자_열_모두에서_판정_함수와_같다() throws Exception {
		Set<String> fixture = new HashSet<>();
		COMMENTS.values().forEach(m -> m.values().forEach(id -> fixture.add(id.toString())));
		Set<String> fixtureBoards = new HashSet<>();
		BOARD_ID.values().forEach(id -> fixtureBoards.add(id.toString()));
		List<String> wrong = new ArrayList<>();
		for (Who w : Who.values()) {
			HttpResponse<String> r = as(w, w == Who.I ? null : session(w), "/api/admin/comments");
			int expected = switch (w) {
				case N, I -> 401;
				case M, W, O, S -> 403;
				default -> 200;
			};
			if (r.statusCode() != expected) {
				wrong.add(w + " " + r.statusCode());
				continue;
			}
			if (expected != 200) {
				continue;
			}
			JsonNode body = json.readTree(r.body());
			Set<String> items = new TreeSet<>();
			body.get("items").forEach(i -> items.add(i.get("id").asString()));
			items.retainAll(fixture);
			Set<String> want = new TreeSet<>();
			Set<String> boards = new TreeSet<>();
			body.get("boards").forEach(b -> boards.add(b.get("id").asString()));
			boards.retainAll(fixtureBoards);
			Set<String> wantBoards = new TreeSet<>();
			for (Board b : POSTS.keySet()) {
				for (Post p : Post.values()) {
					if (Expect.moderateList(w, b, p, "comment.moderate")) {
						want.add(COMMENTS.get(b).get(p).toString());
					}
				}
				if (Expect.canOn(w, "comment.moderate", b)) {
					wantBoards.add(BOARD_ID.get(b).toString());
				}
			}
			if (!items.equals(want)) {
				wrong.add(w + " items " + items.size() + " " + want.size());
			}
			if (!boards.equals(wantBoards)) {
				wrong.add(w + " boards " + boards + " " + wantBoards);
			}
		}
		assertThat(wrong).isEmpty();
	}

	/**
	 * P2D-9 A-308 삭제·수정 열(스펙 1.6 「거절 칸만」): C·E·P·A × 고정 글 칸 가운데 판정이 통과가 아닌 칸마다 삭제(ids 하나)와 수정(정상 본문)을
	 * 보낸다. 403·404 가 판정 함수와 같고(404 몸은 없는 댓글과 같다), 댓글 행이 그대로이며, 요청마다 comment.denied 가 대상이 있으면 1, 지움
	 * 칸이면 0 늘어난다. 통과 칸은 보내지 않는다 — 공유 고정 데이터가 바뀐다(P2D-3·P2D-12 가 본다).
	 */
	@Test
	void A308_삭제_수정의_거절_칸은_판정_함수와_같고_데이터가_그대로다() throws Exception {
		List<String> wrong = new ArrayList<>();
		for (Who w : List.of(Who.C, Who.E, Who.P, Who.A)) {
			TestHttp h = session(w);
			ObjectNode missing = notFound(h.post("/api/admin/comments/delete", "{\"ids\": [\"" + UUID.randomUUID() + "\"]}"),
					"댓글을 찾을 수 없습니다");
			for (Board b : POSTS.keySet()) {
				for (Post p : Post.values()) {
					Act act = Expect.moderate(w, b, p, "comment.moderate");
					if (act == Act.PASS) {
						continue;
					}
					UUID id = COMMENTS.get(b).get(p);
					String before = commentRow(id);
					int want = act == Act.FORBIDDEN ? 403 : 404;
					long rows = p == Post.DELETED ? 0 : 1;
					for (String[] call : List.of(new String[] { "/api/admin/comments/delete", "{\"ids\": [\"" + id + "\"]}" },
							new String[] { "/api/admin/comments/" + id, "{\"body\": \"고침\"}" })) {
						long logged = denied(w);
						HttpResponse<String> r = h.post(call[0], call[1]);
						if (r.statusCode() != want) {
							wrong.add(w + " " + b + " " + p + " " + call[0] + " " + r.statusCode());
						}
						else if (want == 404) {
							assertThat(notFound(r, "댓글을 찾을 수 없습니다")).as("%s %s %s", w, b, p).isEqualTo(missing);
						}
						if (!commentRow(id).equals(before)) {
							wrong.add(w + " " + b + " " + p + " " + call[0] + " 행이 바뀜");
						}
						if (denied(w) - logged != rows) {
							wrong.add(w + " " + b + " " + p + " " + call[0] + " denied " + (denied(w) - logged));
						}
					}
				}
			}
		}
		assertThat(wrong).isEmpty();
	}

	/** P2E-17 A-309 목록 열(A-308 꼴, 키 post.moderate): 상태 코드·items(고정 첨부)·boards(고정 게시판)가 판정 함수와 같다. */
	@Test
	void A309_목록은_요청자_열_모두에서_판정_함수와_같다() throws Exception {
		Set<String> fixture = new HashSet<>();
		ATTACHMENTS.values().forEach(m -> m.values().forEach(id -> fixture.add(id.toString())));
		Set<String> fixtureBoards = new HashSet<>();
		BOARD_ID.values().forEach(id -> fixtureBoards.add(id.toString()));
		List<String> wrong = new ArrayList<>();
		for (Who w : Who.values()) {
			HttpResponse<String> r = as(w, w == Who.I ? null : session(w), "/api/admin/attachments");
			int expected = switch (w) {
				case N, I -> 401;
				case M, W, O, S -> 403;
				default -> 200;
			};
			if (r.statusCode() != expected) {
				wrong.add(w + " " + r.statusCode());
				continue;
			}
			if (expected != 200) {
				continue;
			}
			JsonNode body = json.readTree(r.body());
			Set<String> items = new TreeSet<>();
			body.get("items").forEach(i -> items.add(i.get("id").asString()));
			items.retainAll(fixture);
			Set<String> boards = new TreeSet<>();
			body.get("boards").forEach(b -> boards.add(b.get("id").asString()));
			boards.retainAll(fixtureBoards);
			Set<String> want = new TreeSet<>();
			Set<String> wantBoards = new TreeSet<>();
			for (Board b : POSTS.keySet()) {
				for (Post p : Post.values()) {
					if (Expect.moderateList(w, b, p, "post.moderate")) {
						want.add(ATTACHMENTS.get(b).get(p).toString());
					}
				}
				if (Expect.canOn(w, "post.moderate", b)) {
					wantBoards.add(BOARD_ID.get(b).toString());
				}
			}
			if (!items.equals(want)) {
				wrong.add(w + " items " + items.size() + " " + want.size());
			}
			if (!boards.equals(wantBoards)) {
				wrong.add(w + " boards " + boards + " " + wantBoards);
			}
		}
		assertThat(wrong).isEmpty();
	}

	/**
	 * P2E-17 A-309 삭제 열(「거절 칸만」): C·E·P·A × 고정 글 칸 가운데 판정이 통과가 아닌 칸마다 삭제를 보낸다. 403·404 가 판정 함수와 같고(404
	 * 몸은 없는 첨부와 같다), 첨부 행과 파일이 그대로이며, 요청마다 attachment.denied 가 대상이 있으면 1, 지움 칸이면 0 늘어난다. 통과 칸은
	 * 보내지 않는다 — 공유 고정 데이터가 바뀐다(AttachmentsModApiTest 가 본다).
	 */
	@Test
	void A309_삭제의_거절_칸은_판정_함수와_같고_행과_파일이_그대로다() throws Exception {
		List<String> wrong = new ArrayList<>();
		for (Who w : List.of(Who.C, Who.E, Who.P, Who.A)) {
			TestHttp h = session(w);
			ObjectNode missing = notFound(h.post("/api/admin/attachments/" + UUID.randomUUID() + "/delete", ""), "첨부를 찾을 수 없습니다");
			for (Board b : POSTS.keySet()) {
				for (Post p : Post.values()) {
					Act act = Expect.moderate(w, b, p, "post.moderate");
					if (act == Act.PASS) {
						continue;
					}
					UUID id = ATTACHMENTS.get(b).get(p);
					String before = attachmentRow(id);
					Path file = f.uploads.resolve("attachments/2026/12/" + id);
					int want = act == Act.FORBIDDEN ? 403 : 404;
					long rows = p == Post.DELETED ? 0 : 1;
					long logged = denied(w, "attachment.denied");
					HttpResponse<String> r = h.post("/api/admin/attachments/" + id + "/delete", "");
					if (r.statusCode() != want) {
						wrong.add(w + " " + b + " " + p + " " + r.statusCode());
					}
					else if (want == 404) {
						assertThat(notFound(r, "첨부를 찾을 수 없습니다")).as("%s %s %s", w, b, p).isEqualTo(missing);
					}
					if (!attachmentRow(id).equals(before) || !Files.exists(file)) {
						wrong.add(w + " " + b + " " + p + " 행이나 파일이 바뀜");
					}
					if (denied(w, "attachment.denied") - logged != rows) {
						wrong.add(w + " " + b + " " + p + " denied " + (denied(w, "attachment.denied") - logged));
					}
				}
			}
		}
		assertThat(wrong).isEmpty();
	}

	/** P2F-1 A-307 목록 열(A-309 꼴, 키 post.moderate): 상태 코드·items(고정 글)·boards(고정 게시판)가 판정 함수와 같다. */
	@Test
	void A307_목록은_요청자_열_모두에서_판정_함수와_같다() throws Exception {
		Set<String> fixture = new HashSet<>();
		POSTS.values().forEach(m -> m.values().forEach(id -> fixture.add(id.toString())));
		Set<String> fixtureBoards = new HashSet<>();
		BOARD_ID.values().forEach(id -> fixtureBoards.add(id.toString()));
		List<String> wrong = new ArrayList<>();
		for (Who w : Who.values()) {
			HttpResponse<String> r = as(w, w == Who.I ? null : session(w), "/api/admin/posts");
			int expected = switch (w) {
				case N, I -> 401;
				case M, W, O, S -> 403;
				default -> 200;
			};
			if (r.statusCode() != expected) {
				wrong.add(w + " " + r.statusCode());
				continue;
			}
			if (expected != 200) {
				continue;
			}
			JsonNode body = json.readTree(r.body());
			Set<String> items = new TreeSet<>();
			body.get("items").forEach(i -> items.add(i.get("id").asString()));
			items.retainAll(fixture);
			Set<String> boards = new TreeSet<>();
			body.get("boards").forEach(b -> boards.add(b.get("id").asString()));
			boards.retainAll(fixtureBoards);
			Set<String> want = new TreeSet<>();
			Set<String> wantBoards = new TreeSet<>();
			for (Board b : POSTS.keySet()) {
				for (Post p : Post.values()) {
					if (Expect.moderateList(w, b, p, "post.moderate")) {
						want.add(POSTS.get(b).get(p).toString());
					}
				}
				if (Expect.canOn(w, "post.moderate", b)) {
					wantBoards.add(BOARD_ID.get(b).toString());
				}
			}
			if (!items.equals(want)) {
				wrong.add(w + " items " + items.size() + " " + want.size());
			}
			if (!boards.equals(wantBoards)) {
				wrong.add(w + " boards " + boards + " " + wantBoards);
			}
		}
		assertThat(wrong).isEmpty();
	}

	/**
	 * 3-J P3J-5: 대시보드 최근 글. 상태 코드는 A307 과 같다(admin.access). 200 이면 판정 함수가 보이지 않는다고 한 고정 글의 id·제목이 몸
	 * 어디에도 없다 — 그러니 몸에 있는 고정 글은 모두 보이는 글이다. 「최신 다섯」은 DashboardApiTest 가 본다(다른 시험이 글을 더하고 옮긴다).
	 */
	@Test
	void 대시보드_최근_글은_요청자_열_모두에서_판정_함수와_같고_보이지_않는_글은_응답_어디에도_없다() throws Exception {
		List<String> wrong = new ArrayList<>();
		for (Who w : Who.values()) {
			HttpResponse<String> r = as(w, w == Who.I ? null : session(w), "/api/admin/dashboard");
			int expected = switch (w) {
				case N, I -> 401;
				case M, W, O, S -> 403;
				default -> 200;
			};
			if (r.statusCode() != expected) {
				wrong.add(w + " " + r.statusCode());
				continue;
			}
			if (expected != 200) {
				continue;
			}
			JsonNode posts = json.readTree(r.body()).get("posts");
			if (posts.size() > 5) {
				wrong.add(w + " " + posts.size() + "줄");
			}
			for (Board b : POSTS.keySet()) {
				for (Post p : Post.values()) {
					if (!Expect.publicPost(w, b, p)
							&& (r.body().contains(POSTS.get(b).get(p).toString()) || r.body().contains("\"" + b + " " + p + "\""))) {
						wrong.add(w + " " + b + " " + p + " 보임");
					}
				}
			}
		}
		assertThat(wrong).isEmpty();
	}

	/** A-307 동작이 보내는 본문(ids 하나). move 면 대상 게시판 target 을 싣는다. */
	static String postAction(String action, UUID id, UUID target) {
		Map<String, Object> body = new HashMap<>(Map.of("ids", List.of(id.toString()), "action", action));
		if (target != null) {
			body.put("target_board_id", target.toString());
		}
		return json.writeValueAsString(body);
	}

	/** 글 행에서 A-307 동작이 바꿀 수 있는 칸(글자). 없으면 「없음」. */
	static String postRow(UUID id) throws SQLException {
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement(
						"SELECT row(board_id, status, is_pinned, is_secret, updated_at)::text FROM posts WHERE id = ?")) {
			s.setObject(1, id);
			try (ResultSet r = s.executeQuery()) {
				return r.next() ? r.getString(1) : "없음";
			}
		}
	}

	/** A-307 동작의 몫(해석 14): 다섯 동작에 Task 4 가 move(대상 PRIVATE — C·E·P·A 모두 조정하는 게시판이라 판정이 글에서만 갈린다)를 더한다. */
	static final List<String> POST_ACTIONS = List.of("hide", "show", "pin", "unpin", "delete", "move");

	/**
	 * P2F-1 A-307 동작 열(「거절 칸만」): C·E·P·A × 고정 글 칸 가운데 판정이 통과가 아닌 칸마다 동작을 보낸다. 403·404 가 판정 함수와 같고(404
	 * 몸은 없는 글과 같다), 글 행과 첨부 파일이 그대로이며, 요청마다 post.denied 가 대상이 있으면 1, 지움 칸이면 0 늘어난다. 통과 칸은 보내지
	 * 않는다 — 공유 고정 데이터가 바뀐다(PostsModApiTest 가 본다).
	 */
	@Test
	void A307_동작의_거절_칸은_판정_함수와_같고_행과_파일이_그대로다() throws Exception {
		List<String> wrong = new ArrayList<>();
		for (Who w : List.of(Who.C, Who.E, Who.P, Who.A)) {
			TestHttp h = session(w);
			for (String action : POST_ACTIONS) {
				UUID target = action.equals("move") ? BOARD_ID.get(Board.PRIVATE) : null;
				ObjectNode missing = noPost(h.post("/api/admin/posts/action", postAction(action, UUID.randomUUID(), target)));
				for (Board b : POSTS.keySet()) {
					for (Post p : Post.values()) {
						Act act = Expect.moderate(w, b, p, "post.moderate");
						if (act == Act.PASS) {
							continue;
						}
						UUID id = POSTS.get(b).get(p);
						String before = postRow(id);
						Path file = f.uploads.resolve("attachments/2026/12/" + ATTACHMENTS.get(b).get(p));
						int want = act == Act.FORBIDDEN ? 403 : 404;
						long rows = p == Post.DELETED ? 0 : 1;
						long logged = denied(w, "post.denied");
						HttpResponse<String> r = h.post("/api/admin/posts/action", postAction(action, id, target));
						if (r.statusCode() != want) {
							wrong.add(w + " " + b + " " + p + " " + action + " " + r.statusCode());
						}
						else if (want == 404) {
							assertThat(noPost(r)).as("%s %s %s %s", w, b, p, action).isEqualTo(missing);
						}
						if (!postRow(id).equals(before) || p != Post.DELETED && !Files.exists(file)) {
							wrong.add(w + " " + b + " " + p + " " + action + " 행이나 파일이 바뀜");
						}
						if (denied(w, "post.denied") - logged != rows) {
							wrong.add(w + " " + b + " " + p + " " + action + " denied " + (denied(w, "post.denied") - logged));
						}
					}
				}
			}
		}
		assertThat(wrong).isEmpty();
	}

	/**
	 * P2F-1 A-307 이동 대상 열(해석 14): 글은 POSTS[PRIVATE][PUBLISHED](C·E·P·A 모두 ⓐ)이고, 판정이 통과가 아닌 대상 게시판만 보낸다. 403·404 가
	 * 판정 함수와 같고(404 몸은 없는 게시판 id 와 같다), 글 행이 그대로이며, post.denied(move target_scope)가 대상 게시판이 있으면 1, 없는
	 * 게시판이면 0 늘어난다.
	 */
	@Test
	void A307_이동_대상의_거절_칸은_판정_함수와_같고_글이_그대로다() throws Exception {
		UUID id = POSTS.get(Board.PRIVATE).get(Post.PUBLISHED);
		List<String> wrong = new ArrayList<>();
		for (Who w : List.of(Who.C, Who.E, Who.P, Who.A)) {
			TestHttp h = session(w);
			ObjectNode missing = notFound(h.post("/api/admin/posts/action", postAction("move", id, UUID.randomUUID())));
			for (Board b : Board.values()) {
				Act act = Expect.moveTarget(w, b);
				if (act == Act.PASS) {
					continue;
				}
				String before = postRow(id);
				long logged = denied(w, "post.denied");
				UUID target = b == Board.MISSING ? UUID.randomUUID() : BOARD_ID.get(b);
				HttpResponse<String> r = h.post("/api/admin/posts/action", postAction("move", id, target));
				int want = act == Act.FORBIDDEN ? 403 : 404;
				if (r.statusCode() != want) {
					wrong.add(w + " " + b + " " + r.statusCode());
				}
				else if (want == 404) {
					assertThat(notFound(r)).as("%s %s", w, b).isEqualTo(missing);
				}
				else if (!json.readTree(r.body()).get("detail").asString().equals("권한이 없습니다")) {
					wrong.add(w + " " + b + " " + r.body());
				}
				if (!postRow(id).equals(before)) {
					wrong.add(w + " " + b + " 행이 바뀜");
				}
				if (denied(w, "post.denied") - logged != (b == Board.MISSING ? 0 : 1)) {
					wrong.add(w + " " + b + " denied " + (denied(w, "post.denied") - logged));
				}
			}
		}
		assertThat(wrong).isEmpty();
	}

	/** P2F-5(1.6 「다른 슬러그」 열의 A-307 move 칸): E 가 API 로 옮긴 글도 SQL 로 옮긴 글과 같은 단언을 지난다. finally 에서 API 로 되돌린다. */
	@Test
	void A307_로_옮긴_글의_옛_슬러그는_모든_칸_404이고_새_슬러그는_판정_함수와_같다() throws Exception {
		UUID id = POSTS.get(Board.PUBLIC).get(Post.PUBLISHED);
		TestHttp e = session(Who.E);
		assertThat(e.post("/api/admin/posts/action", postAction("move", id, BOARD_ID.get(Board.MEMBERS))).statusCode()).isEqualTo(204);
		try {
			assertMoved(id);
		}
		finally {
			assertThat(e.post("/api/admin/posts/action", postAction("move", id, BOARD_ID.get(Board.PUBLIC))).statusCode())
				.isEqualTo(204);
		}
	}

	static String attachmentRow(UUID id) throws SQLException {
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement(
						"SELECT row(post_id, stored_path, original_name, mime_type, byte_size, created_at)::text FROM attachments WHERE id = ?")) {
			s.setObject(1, id);
			try (ResultSet r = s.executeQuery()) {
				return r.next() ? r.getString(1) : "없음";
			}
		}
	}

	/** 해석 21: 공유 고정 데이터라 이 시험 안에서 옮기고 finally 에서 되돌린다(A-307 이동과 같은 결과). */
	@Test
	void 옮긴_글의_옛_슬러그는_모든_칸_404이고_새_슬러그는_판정_함수와_같다() throws Exception {
		UUID id = POSTS.get(Board.PUBLIC).get(Post.PUBLISHED);
		f.sql("UPDATE posts SET board_id = ? WHERE id = ?", BOARD_ID.get(Board.MEMBERS), id);
		try {
			assertMoved(id);
		}
		finally {
			f.sql("UPDATE posts SET board_id = ? WHERE id = ?", BOARD_ID.get(Board.PUBLIC), id);
		}
	}

	/** 공개 게시판 발행 글 id 가 회원전용 게시판으로 옮겨진 뒤: 옛 슬러그의 단건·댓글 목록은 모든 칸 404, 새 슬러그는 판정 함수와 같다. */
	static void assertMoved(UUID id) throws Exception {
		ObjectNode missing = noPost(f.http().get(postPath(SLUG.get(Board.PUBLIC), UUID.randomUUID())));
		List<String> wrong = new ArrayList<>();
		for (Who w : Who.values()) {
			TestHttp h = w == Who.I ? null : session(w);
			HttpResponse<String> old = as(w, h, postPath(SLUG.get(Board.PUBLIC), id));
			if (old.statusCode() != 404) {
				wrong.add(w + " 옛 슬러그 " + old.statusCode());
			}
			else {
				assertThat(noPost(old)).as("%s", w).isEqualTo(missing);
			}
			HttpResponse<String> now = as(w, h, postPath(SLUG.get(Board.MEMBERS), id));
			if ((now.statusCode() == 200) != Expect.publicPost(w, Board.MEMBERS, Post.PUBLISHED)) {
				wrong.add(w + " 새 슬러그 " + now.statusCode());
			}
			// 2-D: 댓글 목록도 같은 주소 묶음이다
			HttpResponse<String> oldComments = as(w, h, postPath(SLUG.get(Board.PUBLIC), id) + "/comments");
			if (oldComments.statusCode() != 404) {
				wrong.add(w + " 댓글 목록 옛 슬러그 " + oldComments.statusCode());
			}
			else {
				assertThat(noPost(oldComments)).as("%s", w).isEqualTo(missing);
			}
			HttpResponse<String> nowComments = as(w, h, postPath(SLUG.get(Board.MEMBERS), id) + "/comments");
			if ((nowComments.statusCode() == 200) != Expect.publicPost(w, Board.MEMBERS, Post.PUBLISHED)) {
				wrong.add(w + " 댓글 목록 새 슬러그 " + nowComments.statusCode());
			}
		}
		assertThat(wrong).isEmpty();
	}

	/**
	 * 해석 20(2-A1 최종 검토 Minor 6): 술어 조각을 쓰는 처리기 클래스와 @BoardScope 처리기를 가진 클래스가 같다 — 표시 없이 술어를 쓰는 새
	 * 처리기 클래스(예: 2-F 검색)와 표시만 단 클래스를 잡는다. ponytail: 클래스 단위다 — 한 클래스 안에서 표시를 빠뜨린 처리기는 경로 대조가 잡는다.
	 */
	@Test
	void BoardAccess_를_쓰는_처리기_클래스와_BoardScope_처리기_클래스가_같다() throws Exception {
		Set<Class<?>> types = new HashSet<>();
		Set<String> scoped = new TreeSet<>();
		f.ctx.getBeansOfType(RequestMappingHandlerMapping.class).values().forEach(m -> m.getHandlerMethods().forEach((info, h) -> {
			Class<?> type = ClassUtils.getUserClass(h.getBeanType());
			if (type.getPackageName().startsWith("dev.ondolithj")) {
				types.add(type);
				if (AnnotatedElementUtils.hasAnnotation(h.getMethod(), BoardScope.class)) {
					scoped.add(type.getSimpleName());
				}
			}
		}));
		Set<String> access = new TreeSet<>();
		for (Class<?> type : types) {
			Path src = Path.of("src/main/java/" + type.getName().replace('.', '/') + ".java");
			assertThat(src).as("처리기 소스").exists();
			if (Files.readString(src).contains("BoardAccess.")) {
				access.add(type.getSimpleName());
			}
		}
		assertThat(access).isEqualTo(scoped).containsExactly("AdminController", "AttachmentsController", "AttachmentsModController", "BoardController", "CommentsController",
				"CommentsModController", "HomeController", "MenuController", "PostsController", "PostsModController", "SearchController", "ShellController", "SitemapController");
	}
}
