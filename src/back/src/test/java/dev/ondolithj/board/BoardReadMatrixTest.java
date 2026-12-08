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
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumMap;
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
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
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

	/** 시험 표의 경로 열(스펙 1.6). 2-A1 은 정의 API, 2-A2 가 공개 메뉴, 2-B 가 글 목록·단건을 더했다. */
	static final Set<String> PATHS = Set.of("GET /api/boards/{slug}", "GET /api/menus", "GET /api/boards/{slug}/posts",
			"GET /api/boards/{slug}/posts/{id}");

	/**
	 * 표 밖 쓰기 경로 → 그 경로를 단언하는 시험 클래스(같은 패키지). 쓰기는 읽기 표의 요청자 열로 돌지 않고, 소유·관문·주소 묶음을 그 클래스가
	 * 따로 단언한다(스펙 1.6 대조 시험 문장, 해석 21).
	 */
	static final Map<String, String> WRITE_PATHS = Map.of("POST /api/boards/{slug}/posts", "PostsApiTest",
			"POST /api/boards/{slug}/posts/{id}", "PostsApiTest", "POST /api/boards/{slug}/posts/{id}/delete", "PostsApiTest");

	/** 「다른 슬러그」 열을 도는 경로 — 슬러그와 글 id 를 함께 받는다. 단건은 이 클래스가, 수정·삭제는 PostsApiTest 「P2B_4_…」가 단언한다. */
	static final Set<String> OTHER_SLUG = Set.of("GET /api/boards/{slug}/posts/{id}", "POST /api/boards/{slug}/posts/{id}",
			"POST /api/boards/{slug}/posts/{id}/delete");

	static final Map<Board, String> SLUG = new EnumMap<>(Map.of(Board.PUBLIC, "mx-public", Board.MEMBERS, "mx-members",
			Board.PRIVATE, "mx-private", Board.NONE, "mx-none", Board.MISSING, "mx-nope", Board.Z, "mx-z"));

	/** 고정 계정의 id. N 은 없다(익명). */
	static final Map<Who, UUID> ID = new EnumMap<>(Who.class);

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
		// 읽기 시험 표의 고정 데이터(스펙 1.6): 게시판 다섯, 시험 역할 셋, 판정 함수와 같은 글자 목록의 부여 행, 계정 아홉
		Map<Board, UUID> boards = new EnumMap<>(Board.class);
		for (Board b : Board.values()) {
			if (b != Board.MISSING) {
				boards.put(b, board(SLUG.get(b)));
			}
		}
		for (String r : List.of("mx_o", "mx_s", "mx_c")) {
			role(r);
		}
		for (Expect.Grant g : Expect.grants()) {
			grant(g.role(), g.key(), g.board() == null ? null : boards.get(g.board()));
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
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(404);
		ObjectNode body = (ObjectNode) json.readTree(r.body());
		assertThat(body.get("detail").asString()).isEqualTo("게시판을 찾을 수 없습니다");
		body.remove("instance");
		return body;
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

	/** P2A-10: 판정 함수의 출처가 구현과 같으면 같은 실수를 함께 한다. 같은 패키지라 import 없이 닿는 Preset 도 글자로 본다. */
	@Test
	void 판정_함수_소스는_구현의_권한_출처를_읽지_않는다() throws Exception {
		String src = Files.readString(Path.of("src/test/java/dev/ondolithj/board/Expect.java"));
		assertThat(src).contains("final class Expect")
			.doesNotContain("import dev.ondolithj", "dev.ondolithj.auth", "Permission", "Preset", "role_permissions");
	}

	/** P2A-10·P2A-9(M 열): 요청자 열 열 개 × 게시판(표 밖 Z 포함). 200 이면 판정이 참이고, 404 의 몸은 모두 없는 게시판과 같다. */
	@Test
	void 정의_API_는_요청자_열_모두에서_판정_함수와_같다() throws Exception {
		ObjectNode missing = notFound(get(f.http(), SLUG.get(Board.MISSING)));
		List<String> wrong = new ArrayList<>();
		for (Who w : Who.values()) {
			TestHttp h = w == Who.I ? null : session(w);
			for (Board b : Board.values()) {
				HttpResponse<String> r = get(w == Who.I ? session(w) : h, SLUG.get(b));
				if (r.statusCode() == 200) {
					ok(r, SLUG.get(b));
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
}
