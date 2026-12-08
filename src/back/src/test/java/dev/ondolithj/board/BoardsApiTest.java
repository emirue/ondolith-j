package dev.ondolithj.board;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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

/**
 * A-304 게시판 목록·상세, A-305 만들기(Phase 2 스펙 2.3·2.5 P2A-12~15·17). operation_logs 는 비울 수 없으니 요청자는 시험마다 새로
 * 만든다. 시험이 만든 게시판은 그 시험의 finally 에서 지운다(범위 행은 CASCADE).
 */
class BoardsApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 질의 수를 세려고 pg_stat_statements 를 올린다(MenusApiTest 와 같다)
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		// 앱 연결의 잠금 대기에 상한을 둔다 — 잠금이 잘못되면 멈추지 않고 실패한다
		f.start(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		f.sql("CREATE EXTENSION pg_stat_statements");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	record Login(UUID id, TestHttp http) {
	}

	static Login login(String... roles) throws Exception {
		String email = "boards" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = f.user(email, roles);
		return new Login(id, f.loginAs(email));
	}

	/** 맞는 생성 본문. 칸을 바꾸려면 put 한다(null 도 넣을 수 있다). */
	static Map<String, Object> board(String slug, String preset) {
		Map<String, Object> b = new LinkedHashMap<>();
		b.put("name", "시험");
		b.put("slug", slug);
		b.put("skin", "default");
		b.put("per_page", 20);
		b.put("preset", preset);
		return b;
	}

	static Map<String, Object> with(Map<String, Object> base, String key, Object value) {
		Map<String, Object> b = new LinkedHashMap<>(base);
		b.put(key, value);
		return b;
	}

	static HttpResponse<String> create(TestHttp http, Map<String, Object> body) throws Exception {
		return http.post("/api/admin/boards", json.writeValueAsString(body));
	}

	static UUID created(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(201);
		return UUID.fromString(json.readTree(r.body()).get("id").asString());
	}

	/** SQL 로 게시판을 넣는다. 시험의 finally 에서 지운다. */
	static UUID insert(String slug, String name) throws SQLException {
		return UUID.fromString(strings("INSERT INTO boards (slug, name) VALUES (?, ?) RETURNING id::text", slug, name).getFirst());
	}

	static long count(String slug) throws SQLException {
		return Long.parseLong(strings("SELECT count(*) FROM boards WHERE slug = ?", slug).getFirst());
	}

	static long boards() throws SQLException {
		return Long.parseLong(strings("SELECT count(*) FROM boards").getFirst());
	}

	/** 그 게시판의 범위 행 `역할 키 권한 키`. */
	static List<String> rows(UUID board) throws SQLException {
		return strings("SELECT r.key || ' ' || p.key FROM role_permissions rp JOIN roles r ON r.id = rp.role_id "
				+ "JOIN permissions p ON p.id = rp.permission_id WHERE rp.board_id = ?", board);
	}

	/** 요청자의 작업 로그 행 `action|target_type|target_id|summary`, 시각 순(로그인은 뺀다). */
	static List<String> logs(UUID actor) throws SQLException {
		return strings("SELECT action || '|' || target_type || '|' || coalesce(target_id, '') || '|' || summary FROM operation_logs "
				+ "WHERE actor_user_id = ? AND action <> 'auth.login' ORDER BY created_at, id", actor);
	}

	/** 시험 역할을 새로 만들고 전역 권한 키들을 준다. 역할 키를 돌려준다. */
	static String testRole(String... perms) throws SQLException {
		String key = "probe_b" + SEQ.incrementAndGet();
		f.sql("INSERT INTO roles (key, name) VALUES (?, '시험')", key);
		for (String p : perms) {
			f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
					+ "WHERE r.key = ? AND p.key = ?", key, p);
		}
		return key;
	}

	/** 역할 key 에 게시판 slug 범위로 권한을 준다(SQL — 게시판을 지우면 CASCADE 로 간다). */
	static void grantOn(String role, String perm, String board) throws SQLException {
		f.sql("INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT r.id, p.id, b.id "
				+ "FROM roles r, permissions p, boards b WHERE r.key = ? AND p.key = ? AND b.slug = ?", role, perm, board);
	}

	/** 앱이 boards 를 읽은 문장 횟수(이 시험의 통계 질의는 뺀다). */
	static long calls() throws SQLException {
		return Long.parseLong(strings("SELECT coalesce(sum(calls), 0) FROM pg_stat_statements "
				+ "WHERE query ILIKE '%from boards%' AND query NOT ILIKE '%pg_stat_statements%'").getFirst());
	}

	static List<String> strings(String sql, Object... params) throws SQLException {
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

	static void refused(HttpResponse<String> r, int status, String detail) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(status);
		assertThat(json.readTree(r.body()).get("detail").asString()).isEqualTo(detail);
	}

	static void fieldError(HttpResponse<String> r, String field, String message) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(422);
		assertThat(json.readTree(r.body()).at("/errors/" + field).asString()).as("%s", r.body()).isEqualTo(message);
	}

	static List<String> names(JsonNode node) {
		List<String> out = new ArrayList<>();
		node.properties().forEach(e -> out.add(e.getKey()));
		return out;
	}

	// ---- A-305 만들기 ----

	@Test
	void P2A_12_만든_공개_게시판은_익명과_회원이_회원전용은_회원만_읽는다() throws Exception {
		try {
			TestHttp op = login("operator").http();
			created(create(op, board("bd-p12-pub", "public")));
			created(create(op, board("bd-p12-mem", "members")));
			TestHttp anonymous = f.http();
			assertThat(anonymous.get("/api/boards/bd-p12-pub").statusCode()).isEqualTo(200);
			assertThat(anonymous.get("/api/boards/bd-p12-mem").statusCode()).isEqualTo(404);
			TestHttp member = login().http();
			assertThat(member.get("/api/boards/bd-p12-pub").statusCode()).isEqualTo(200);
			assertThat(member.get("/api/boards/bd-p12-mem").statusCode()).isEqualTo(200);
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug IN ('bd-p12-pub', 'bd-p12-mem')");
		}
	}

	/** 기대 행은 원문 15 2.4 「프리셋의 정확한 구성」 표의 글자다 — Preset 을 읽지 않는다(R2-3). */
	@Test
	void P2A_13_프리셋_셋이_넣는_행은_원문_표와_정확히_같다() throws Exception {
		Map<String, List<String>> expected = Map.of(
				"public", List.of("anonymous post.read", "member post.read", "member post.write", "member comment.write",
						"operator post.moderate", "operator comment.moderate"),
				"members", List.of("member post.read", "member post.write", "member comment.write", "operator post.moderate",
						"operator comment.moderate"),
				"private", List.of("editor post.read", "editor post.write", "editor comment.write", "operator post.read",
						"operator post.moderate", "operator comment.moderate"));
		String global = "SELECT count(*) FROM role_permissions WHERE board_id IS NULL";
		String before = strings(global).getFirst();
		try {
			TestHttp admin = login("admin").http();
			for (Map.Entry<String, List<String>> e : expected.entrySet()) {
				UUID id = created(create(admin, board("bd-p13-" + e.getKey(), e.getKey())));
				assertThat(rows(id)).as(e.getKey()).containsExactlyInAnyOrderElementsOf(e.getValue());
			}
			assertThat(strings(global).getFirst()).isEqualTo(before);
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug LIKE 'bd-p13-%'");
		}
	}

	@Test
	void P2A_14_범위_부여_INSERT_가_실패하면_500_이고_게시판이_없다() throws Exception {
		f.sql("CREATE FUNCTION bd_p14_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'bd_p14'; END $$");
		f.sql("CREATE TRIGGER bd_p14 BEFORE INSERT ON role_permissions FOR EACH ROW WHEN (NEW.board_id IS NOT NULL) "
				+ "EXECUTE FUNCTION bd_p14_fail()");
		try {
			Login admin = login("admin");
			assertThat(create(admin.http(), board("bd-p14-t", "public")).statusCode()).isEqualTo(500);
			assertThat(count("bd-p14-t")).isZero();
			assertThat(logs(admin.id())).isEmpty();
		}
		finally {
			f.sql("DROP TRIGGER bd_p14 ON role_permissions");
			f.sql("DROP FUNCTION bd_p14_fail()");
			f.sql("DELETE FROM boards WHERE slug = 'bd-p14-t'");
		}
	}

	/** 역할 key 가 바뀐 설치에서 INSERT … SELECT 가 조용히 덜 넣는 것을 막는다(스펙 2.3 ④). 키는 finally 에서 되돌린다. */
	@Test
	void P2A_14_operator_키가_바뀌어_프리셋_행이_모자라면_500_이고_게시판이_없다() throws Exception {
		f.sql("UPDATE roles SET key = 'operator_p2a14' WHERE key = 'operator'");
		try {
			Login admin = login("admin");
			assertThat(create(admin.http(), board("bd-p14-op", "public")).statusCode()).isEqualTo(500);
			assertThat(count("bd-p14-op")).isZero();
			assertThat(logs(admin.id())).isEmpty();
		}
		finally {
			f.sql("UPDATE roles SET key = 'operator' WHERE key = 'operator_p2a14'");
			f.sql("DELETE FROM boards WHERE slug = 'bd-p14-op'");
		}
	}

	/** R4(BQ14): 프리셋이 넣는 키 다섯을 전역으로 가져야 한다. 범위 행으로 가진 post.moderate 는 세지 않는다. R4 가 422 보다 먼저다. */
	@Test
	void P2A_15_전역_post_moderate_가_없는_board_manage_보유자는_403_board_denied_한_행이고_operator_는_201() throws Exception {
		insert("bd-p15-x", "시험");
		try {
			String holder = testRole("admin.access", "board.manage", "post.read", "post.write", "comment.write",
					"comment.moderate");
			grantOn(holder, "post.moderate", "bd-p15-x");
			Login p = login(holder);
			long before = boards();
			refused(create(p.http(), board("Bad", "public")), 403, "잘못된 요청입니다");
			assertThat(logs(p.id())).containsExactly("board.denied|board||preset r4");
			assertThat(boards()).isEqualTo(before);
			created(create(login("operator").http(), board("bd-p15-ok", "public")));
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug IN ('bd-p15-x', 'bd-p15-ok')");
		}
	}

	@Test
	void P2A_17_슬러그_이름_모양_쪽당_프리셋_검사는_422_admin_은_201() throws Exception {
		Map<String, Object> ok = board("bd-p17-ok", "private");
		try {
			Login admin = login("admin");
			TestHttp h = admin.http();
			long before = boards();
			String format = "소문자·숫자·하이픈만 쓸 수 있습니다";
			fieldError(create(h, with(ok, "slug", "a".repeat(65))), "slug", "64자 이하");
			fieldError(create(h, with(ok, "slug", "Ab")), "slug", format);
			fieldError(create(h, with(ok, "slug", "-a")), "slug", format);
			fieldError(create(h, with(ok, "slug", "")), "slug", "필수입니다");
			fieldError(create(h, with(ok, "slug", null)), "slug", "필수입니다");
			fieldError(create(h, with(ok, "name", "   ")), "name", "필수입니다");
			fieldError(create(h, with(ok, "name", "가".repeat(101))), "name", "100자 이하");
			fieldError(create(h, with(ok, "skin", "fancy")), "skin", "사용할 수 없는 모양입니다");
			fieldError(create(h, with(ok, "per_page", 0)), "per_page", "1 이상 100 이하");
			fieldError(create(h, with(ok, "per_page", 101)), "per_page", "1 이상 100 이하");
			fieldError(create(h, with(ok, "per_page", null)), "per_page", "필수입니다");
			fieldError(create(h, with(ok, "preset", "open")), "preset", "알 수 없는 프리셋입니다");
			fieldError(create(h, with(ok, "preset", null)), "preset", "필수입니다");
			assertThat(boards()).isEqualTo(before);
			assertThat(logs(admin.id())).isEmpty();
			// 페이지 예약어를 보지 않는다(S-8) — /board/ 아래라 이름 공간이 따로다
			UUID id = created(create(h, with(ok, "slug", "admin")));
			assertThat(logs(admin.id())).containsExactly("board.create|board|" + id + "|admin");
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug IN ('admin', 'bd-p17-ok')");
		}
	}

	/**
	 * 시험 연결이 role_permissions 를 SHARE 로 쥐면 하나는 프리셋 INSERT 에서, 다른 하나는 슬러그 유일성에서 기다린다. 놓으면 하나만 201 이고
	 * 나머지는 409 이며 남는 행이 없다.
	 */
	@Test
	void P2A_17_같은_슬러그를_동시에_만들면_하나만_201_나머지는_409_이고_남는_행이_없다() throws Exception {
		String body = json.writeValueAsString(board("bd-p17-race", "private"));
		TestHttp a = login("admin").http();
		TestHttp b = login("admin").http();
		try {
			List<Integer> statuses = new ArrayList<>();
			try (Connection c = f.db()) {
				c.setAutoCommit(false);
				c.createStatement().execute("LOCK TABLE role_permissions IN SHARE MODE");
				CompletableFuture<HttpResponse<String>> one = a.postAsync("/api/admin/boards", body, Duration.ofSeconds(30));
				CompletableFuture<HttpResponse<String>> two = b.postAsync("/api/admin/boards", body, Duration.ofSeconds(30));
				f.awaitLockWaiters(2);
				c.commit();
				statuses.add(one.get(30, TimeUnit.SECONDS).statusCode());
				statuses.add(two.get(30, TimeUnit.SECONDS).statusCode());
			}
			assertThat(statuses).containsExactlyInAnyOrder(201, 409);
			assertThat(count("bd-p17-race")).isEqualTo(1);
			UUID id = UUID.fromString(strings("SELECT id::text FROM boards WHERE slug = 'bd-p17-race'").getFirst());
			assertThat(rows(id)).hasSize(6);
			assertThat(strings("SELECT count(*) FROM role_permissions rp WHERE rp.board_id IS NOT NULL "
					+ "AND NOT EXISTS (SELECT 1 FROM boards b WHERE b.id = rp.board_id)")).containsExactly("0");
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug = 'bd-p17-race'");
		}
	}

	/** Review Focus 5: 값이 바뀌는 변환(Integer 칸이면 Jackson 3 이 20.5 를 20 으로 자른다)은 422, 숫자가 아닌 형은 400. */
	@Test
	void 쪽당_글_수가_소수_큰_지수_문자열_소수면_422_이고_게시판이_없다() throws Exception {
		TestHttp h = login("admin").http();
		String body = "{\"name\":\"시험\",\"slug\":\"bd-pp\",\"skin\":\"default\",\"per_page\":%s,\"preset\":\"public\"}";
		for (String v : List.of("20.5", "\"1.5\"", "1e100", "2147483648")) {
			fieldError(h.post("/api/admin/boards", body.formatted(v)), "per_page", "정수로 입력하세요");
		}
		assertThat(h.post("/api/admin/boards", body.formatted("\"abc\"")).statusCode()).isEqualTo(400);
		assertThat(count("bd-pp")).isZero();
	}

	// ---- A-304 목록·상세 ----

	@Test
	void 목록은_이름_순이고_부여_행_수를_싣고_질의는_하나_상세는_같은_칸() throws Exception {
		UUID na = insert("bd-ls-na", "나");
		UUID ga = insert("bd-ls-ga", "가");
		try {
			String r = testRole();
			grantOn(r, "post.read", "bd-ls-ga");
			grantOn(r, "post.write", "bd-ls-ga");
			TestHttp op = login("operator").http();
			List<String> seen = new ArrayList<>();
			for (JsonNode item : list(op)) {
				String id = item.get("id").asString();
				if (id.equals(ga.toString()) || id.equals(na.toString())) {
					seen.add(item.get("name").asString() + " " + item.get("slug").asString() + " " + item.get("grant_count").asLong());
				}
			}
			assertThat(seen).containsExactly("가 bd-ls-ga 2", "나 bd-ls-na 0");
			assertThat(names(list(op).get(0))).containsExactly("id", "slug", "name", "grant_count");
			long before = calls();
			list(op);
			long few = calls() - before;
			for (int i = 0; i < 3; i++) {
				insert("bd-ls-more" + i, "시험");
			}
			before = calls();
			list(op);
			long many = calls() - before;
			assertThat(few).isEqualTo(1);
			assertThat(many).isEqualTo(1);
			HttpResponse<String> detail = op.get("/api/admin/boards/" + ga);
			assertThat(detail.statusCode()).isEqualTo(200);
			JsonNode d = json.readTree(detail.body());
			assertThat(names(d)).containsExactly("id", "slug", "name", "skin", "per_page", "grant_count");
			assertThat(d.get("id").asString()).isEqualTo(ga.toString());
			assertThat(d.get("slug").asString()).isEqualTo("bd-ls-ga");
			assertThat(d.get("name").asString()).isEqualTo("가");
			assertThat(d.get("skin").asString()).isEqualTo("default");
			assertThat(d.get("per_page").asInt()).isEqualTo(20);
			assertThat(d.get("grant_count").asLong()).isEqualTo(2);
			refused(op.get("/api/admin/boards/" + UUID.randomUUID()), 404, "게시판을 찾을 수 없습니다");
			assertThat(op.get("/api/admin/boards/x").statusCode()).isEqualTo(404);
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug LIKE 'bd-ls-%'");
		}
	}

	static JsonNode list(TestHttp http) throws Exception {
		HttpResponse<String> r = http.get("/api/admin/boards");
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(200);
		return json.readTree(r.body()).get("items");
	}

	@Test
	void editor_는_목록과_상세가_되고_만들기는_403_이며_게시판이_없다() throws Exception {
		UUID x = insert("bd-ed-x", "시험");
		try {
			TestHttp ed = login("editor").http();
			assertThat(ed.get("/api/admin/boards").statusCode()).isEqualTo(200);
			assertThat(ed.get("/api/admin/boards/" + x).statusCode()).isEqualTo(200);
			assertThat(create(ed, board("bd-ed-new", "public")).statusCode()).isEqualTo(403);
			assertThat(count("bd-ed-new")).isZero();
			assertThat(f.http().get("/api/admin/boards").statusCode()).isEqualTo(401);
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug IN ('bd-ed-x', 'bd-ed-new')");
		}
	}
}
