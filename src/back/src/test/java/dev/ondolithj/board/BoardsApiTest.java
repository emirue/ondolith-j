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
			assertThat(names(list(op).get(0))).containsExactly("id", "slug", "name", "grant_count", "post_count");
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
			assertThat(names(d)).containsExactly("id", "slug", "name", "skin", "per_page", "grant_count", "allow_secret", "allow_comments",
					"list_style", "allow_attachments", "post_count");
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

	// ---- A-305 수정·삭제 ----

	static final String REAUTH = "urn:ondolithj:problem:reauth-required";

	static HttpResponse<String> update(TestHttp http, Object id, Map<String, Object> body) throws Exception {
		return http.post("/api/admin/boards/" + id, json.writeValueAsString(body));
	}

	static HttpResponse<String> delete(TestHttp http, Object id) throws Exception {
		return http.post("/api/admin/boards/" + id + "/delete", "");
	}

	/** 맞는 수정 본문(만들기에서 preset 을 뺀 칸). */
	static Map<String, Object> input(String name, String slug) {
		Map<String, Object> b = board(slug, null);
		b.remove("preset");
		b.put("name", name);
		return b;
	}

	static String row(UUID board) throws SQLException {
		return strings("SELECT row_to_json(b)::text FROM boards b WHERE id = ?", board).getFirst();
	}

	@Test
	void P2A_17_수정은_같은_검사이고_다른_게시판의_슬러그면_409_자기_슬러그는_204() throws Exception {
		UUID a = insert("bd-up-a", "시험");
		insert("bd-up-b", "시험");
		try {
			TestHttp h = login("admin").http();
			Map<String, Object> same = input("시험", "bd-up-a");
			String format = "소문자·숫자·하이픈만 쓸 수 있습니다";
			fieldError(update(h, a, with(same, "slug", "Ab")), "slug", format);
			fieldError(update(h, a, with(same, "slug", "a".repeat(65))), "slug", "64자 이하");
			fieldError(update(h, a, with(same, "slug", "")), "slug", "필수입니다");
			fieldError(update(h, a, with(same, "per_page", 0)), "per_page", "1 이상 100 이하");
			refused(update(h, a, with(same, "slug", "bd-up-b")), 409, "이미 사용 중인 주소입니다");
			assertThat(update(h, a, same).statusCode()).isEqualTo(204);
			assertThat(count("bd-up-a")).isEqualTo(1);
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug LIKE 'bd-up-%'");
		}
	}

	@Test
	void 수정의_404_가_422_보다_먼저이고_UUID_가_아니면_404() throws Exception {
		TestHttp h = login("admin").http();
		refused(update(h, UUID.randomUUID(), input("", "Bad")), 404, "게시판을 찾을 수 없습니다");
		assertThat(update(h, "x", input("시험", "bd-x")).statusCode()).isEqualTo(404);
	}

	@Test
	void 수정_요약은_바뀐_칸_이름이고_슬러그를_바꿀_수_있다() throws Exception {
		UUID x = insert("bd-sum-a", "시험");
		try {
			Login admin = login("admin");
			assertThat(update(admin.http(), x, input("새 이름", "bd-sum-b")).statusCode()).isEqualTo(204);
			assertThat(login("operator").http().get("/api/boards/bd-sum-b").statusCode()).isEqualTo(200);
			assertThat(update(admin.http(), x, input("새 이름", "bd-sum-b")).statusCode()).isEqualTo(204);
			String u = "board.update|board|" + x + "|";
			assertThat(logs(admin.id())).containsExactly(u + "name,slug", u);
			assertThat(strings("SELECT name || ' ' || slug FROM boards WHERE id = ?", x)).containsExactly("새 이름 bd-sum-b");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", x);
		}
	}

	/** BQ24 (나): 메뉴를 건드리지 않는다 — 지운 게시판의 항목은 공개 메뉴 술어가 뺀다(2-A2 Task 4). */
	@Test
	void P2A_18_창_안_삭제는_204_범위_부여는_CASCADE_board_delete_한_행_메뉴_행은_그대로() throws Exception {
		try {
			Login admin = login("admin");
			UUID id = created(create(admin.http(), board("bd-del-in", "public")));
			assertThat(rows(id)).hasSize(6);
			UUID top = UUID.fromString(strings("INSERT INTO menus (title, url) VALUES ('bd-del-top', '/board/bd-del-in') "
					+ "RETURNING id::text").getFirst());
			f.sql("INSERT INTO menus (title, url, parent_id) VALUES ('bd-del-child', '/about', ?)", top);
			String menus = "SELECT row_to_json(m)::text FROM menus m WHERE title LIKE 'bd-del-%' ORDER BY title";
			String menuLogs = "SELECT count(*) FROM operation_logs WHERE action LIKE 'menu.%'";
			List<String> before = strings(menus);
			String menuLogsBefore = strings(menuLogs).getFirst();
			assertThat(delete(admin.http(), id).statusCode()).isEqualTo(204);
			assertThat(strings("SELECT count(*) FROM role_permissions WHERE board_id = ?", id)).containsExactly("0");
			assertThat(count("bd-del-in")).isZero();
			String made = "board.create|board|" + id + "|bd-del-in";
			String gone = "board.delete|board|" + id + "|bd-del-in";
			assertThat(logs(admin.id())).containsExactly(made, gone);
			assertThat(strings(menus)).hasSize(2).isEqualTo(before);
			assertThat(strings(menuLogs).getFirst()).isEqualTo(menuLogsBefore);
			refused(delete(admin.http(), id), 404, "게시판을 찾을 수 없습니다");
			assertThat(logs(admin.id())).containsExactly(made, gone);
		}
		finally {
			f.sql("DELETE FROM menus WHERE title LIKE 'bd-del-%'");
			f.sql("DELETE FROM boards WHERE slug = 'bd-del-in'");
		}
	}

	@Test
	void P2A_18_창_밖_삭제는_재인증_403_이고_게시판과_부여가_그대로() throws Exception {
		try {
			Login admin = login("admin");
			UUID id = created(create(admin.http(), board("bd-del-out", "public")));
			String before = row(id);
			f.reauthAt(admin.http(), null);
			HttpResponse<String> r = delete(admin.http(), id);
			assertThat(r.statusCode()).isEqualTo(403);
			assertThat(json.readTree(r.body()).get("type").asString()).isEqualTo(REAUTH);
			assertThat(json.readTree(r.body()).get("detail").asString()).isEqualTo("비밀번호를 다시 입력하세요");
			assertThat(row(id)).isEqualTo(before);
			assertThat(rows(id)).hasSize(6);
			assertThat(logs(admin.id())).containsExactly("board.create|board|" + id + "|bd-del-out");
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug = 'bd-del-out'");
		}
	}

	static JsonNode detail(TestHttp http, UUID id) throws Exception {
		HttpResponse<String> r = http.get("/api/admin/boards/" + id);
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(200);
		return json.readTree(r.body());
	}

	/** P2B-13(해석 16): 글 수는 상태·비밀을 거르지 않는다 — 삭제 대화상자의 「함께 지워질 글」이다. 게시판을 지우면 글은 CASCADE 로 간다. */
	@Test
	void P2B_13_목록과_상세의_글_수이고_게시판_삭제는_글을_CASCADE_로_지운다() throws Exception {
		UUID x = insert("bd-pc", "시험");
		try {
			String post = "INSERT INTO posts (board_id, title, body, body_html, status, is_secret) VALUES (?, '시험 글', 'a', '<p>a</p>', ?, ?)";
			f.sql(post, x, "published", false);
			f.sql(post, x, "hidden", false);
			f.sql(post, x, "published", true);
			Login admin = login("admin");
			List<Long> listed = new ArrayList<>();
			for (JsonNode item : list(admin.http())) {
				if (item.get("id").asString().equals(x.toString())) {
					listed.add(item.get("post_count").asLong());
				}
			}
			assertThat(listed).containsExactly(3L);
			assertThat(detail(admin.http(), x).get("post_count").asLong()).isEqualTo(3);
			assertThat(delete(admin.http(), x).statusCode()).isEqualTo(204);
			assertThat(strings("SELECT count(*) FROM posts WHERE board_id = ?", x)).containsExactly("0");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", x);
		}
	}

	/** 해석 12: 만들기의 null 은 거짓, 수정의 null 은 그대로다. 바뀌면 summary 에 allow_secret(칸 순서 name,slug,skin,per_page,allow_secret). */
	@Test
	void 비밀글_허용은_만들기에서_기본_거짓이고_수정에서_빠지면_그대로_바뀌면_요약에_allow_secret() throws Exception {
		try {
			Login admin = login("admin");
			UUID id = created(create(admin.http(), board("bd-sec", "public")));
			assertThat(detail(admin.http(), id).get("allow_secret").asBoolean()).isFalse();
			UUID on = created(create(admin.http(), with(board("bd-sec-on", "public"), "allow_secret", true)));
			assertThat(detail(admin.http(), on).get("allow_secret").asBoolean()).isTrue();
			assertThat(update(admin.http(), id, with(input("시험", "bd-sec"), "allow_secret", true)).statusCode()).isEqualTo(204);
			assertThat(detail(admin.http(), id).get("allow_secret").asBoolean()).isTrue();
			assertThat(update(admin.http(), id, input("시험", "bd-sec")).statusCode()).isEqualTo(204);
			assertThat(detail(admin.http(), id).get("allow_secret").asBoolean()).isTrue();
			assertThat(update(admin.http(), id, with(input("새 이름", "bd-sec"), "allow_secret", false)).statusCode()).isEqualTo(204);
			assertThat(detail(admin.http(), id).get("allow_secret").asBoolean()).isFalse();
			String u = "board.update|board|" + id + "|";
			assertThat(logs(admin.id())).containsExactly("board.create|board|" + id + "|bd-sec", "board.create|board|" + on + "|bd-sec-on",
					u + "allow_secret", u, u + "name,allow_secret");
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug IN ('bd-sec', 'bd-sec-on')");
		}
	}

	/**
	 * 2-D 계획 해석 16(2-B 해석 12 와 같은 규칙): 만들기의 null 은 참(DB 기본값, 스펙 5.2), 수정의 null 은 그대로다. 바뀌면 summary 에
	 * allow_comments(칸 순서 name,slug,skin,per_page,allow_secret,allow_comments).
	 */
	@Test
	void 댓글_허용은_만들기에서_기본_참이고_수정에서_빠지면_그대로_바뀌면_요약에_allow_comments() throws Exception {
		try {
			Login admin = login("admin");
			UUID id = created(create(admin.http(), board("bd-cm", "public")));
			assertThat(detail(admin.http(), id).get("allow_comments").asBoolean()).isTrue();
			UUID off = created(create(admin.http(), with(board("bd-cm-off", "public"), "allow_comments", false)));
			assertThat(detail(admin.http(), off).get("allow_comments").asBoolean()).isFalse();
			assertThat(update(admin.http(), id, with(input("시험", "bd-cm"), "allow_comments", false)).statusCode()).isEqualTo(204);
			assertThat(detail(admin.http(), id).get("allow_comments").asBoolean()).isFalse();
			assertThat(update(admin.http(), id, input("시험", "bd-cm")).statusCode()).isEqualTo(204);
			assertThat(detail(admin.http(), id).get("allow_comments").asBoolean()).isFalse();
			assertThat(update(admin.http(), id, with(with(input("새 이름", "bd-cm"), "allow_secret", true), "allow_comments", true))
				.statusCode()).isEqualTo(204);
			assertThat(detail(admin.http(), id).get("allow_comments").asBoolean()).isTrue();
			String u = "board.update|board|" + id + "|";
			assertThat(logs(admin.id())).containsExactly("board.create|board|" + id + "|bd-cm", "board.create|board|" + off + "|bd-cm-off",
					u + "allow_comments", u, u + "name,allow_secret,allow_comments");
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug IN ('bd-cm', 'bd-cm-off')");
		}
	}

	/**
	 * 2-E1 계획 해석 14(2-D 해석 16 과 같은 규칙): 만들기의 null 은 list, 수정의 null 은 그대로다. 허용 목록 밖은 만들기·수정 모두 422 이고
	 * 행이 그대로다. 바뀌면 summary 에 list_style(칸 순서 name,slug,skin,per_page,allow_secret,allow_comments,list_style).
	 */
	@Test
	void 목록_모양은_만들기에서_기본_list_이고_수정에서_빠지면_그대로_바뀌면_요약에_list_style_밖의_값은_422() throws Exception {
		try {
			Login admin = login("admin");
			UUID id = created(create(admin.http(), board("bd-gal", "public")));
			assertThat(detail(admin.http(), id).get("list_style").asString()).isEqualTo("list");
			UUID on = created(create(admin.http(), with(board("bd-gal-on", "public"), "list_style", "gallery")));
			assertThat(detail(admin.http(), on).get("list_style").asString()).isEqualTo("gallery");
			assertThat(update(admin.http(), id, with(input("시험", "bd-gal"), "list_style", "gallery")).statusCode()).isEqualTo(204);
			assertThat(detail(admin.http(), id).get("list_style").asString()).isEqualTo("gallery");
			assertThat(update(admin.http(), id, input("시험", "bd-gal")).statusCode()).isEqualTo(204);
			assertThat(detail(admin.http(), id).get("list_style").asString()).isEqualTo("gallery");
			assertThat(update(admin.http(), id, with(input("새 이름", "bd-gal"), "list_style", "list")).statusCode()).isEqualTo(204);
			assertThat(detail(admin.http(), id).get("list_style").asString()).isEqualTo("list");
			String before = row(id);
			for (String bad : List.of("", "grid", "LIST")) {
				fieldError(create(admin.http(), with(board("bd-gal-bad", "public"), "list_style", bad)), "list_style",
						"사용할 수 없는 목록 모양입니다");
				assertThat(count("bd-gal-bad")).as(bad).isZero();
				fieldError(update(admin.http(), id, with(input("다른 이름", "bd-gal"), "list_style", bad)), "list_style",
						"사용할 수 없는 목록 모양입니다");
				assertThat(row(id)).as(bad).isEqualTo(before);
			}
			String u = "board.update|board|" + id + "|";
			assertThat(logs(admin.id())).containsExactly("board.create|board|" + id + "|bd-gal", "board.create|board|" + on + "|bd-gal-on",
					u + "list_style", u, u + "name,list_style");
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug IN ('bd-gal', 'bd-gal-on', 'bd-gal-bad')");
		}
	}

	/**
	 * 2-E2 계획 해석 13(2-E1 해석 14 와 같은 규칙): 만들기의 null 은 끔, 수정의 null 은 그대로다. 바뀌면 summary 끝에 allow_attachments(칸
	 * 순서 name,slug,skin,per_page,allow_secret,allow_comments,list_style,allow_attachments).
	 */
	@Test
	void 첨부_허용은_만들기에서_기본_끔이고_수정에서_빠지면_그대로_바뀌면_요약에_allow_attachments() throws Exception {
		try {
			Login admin = login("admin");
			UUID id = created(create(admin.http(), board("bd-at", "public")));
			assertThat(detail(admin.http(), id).get("allow_attachments").asBoolean()).isFalse();
			UUID on = created(create(admin.http(), with(board("bd-at-on", "public"), "allow_attachments", true)));
			assertThat(detail(admin.http(), on).get("allow_attachments").asBoolean()).isTrue();
			assertThat(update(admin.http(), id, with(input("시험", "bd-at"), "allow_attachments", true)).statusCode()).isEqualTo(204);
			assertThat(detail(admin.http(), id).get("allow_attachments").asBoolean()).isTrue();
			assertThat(update(admin.http(), id, input("시험", "bd-at")).statusCode()).isEqualTo(204);
			assertThat(detail(admin.http(), id).get("allow_attachments").asBoolean()).isTrue();
			assertThat(update(admin.http(), id, with(with(input("새 이름", "bd-at"), "list_style", "gallery"), "allow_attachments", false))
				.statusCode()).isEqualTo(204);
			assertThat(detail(admin.http(), id).get("allow_attachments").asBoolean()).isFalse();
			String u = "board.update|board|" + id + "|";
			assertThat(logs(admin.id())).containsExactly("board.create|board|" + id + "|bd-at", "board.create|board|" + on + "|bd-at-on",
					u + "allow_attachments", u, u + "name,list_style,allow_attachments");
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug IN ('bd-at', 'bd-at-on')");
		}
	}

	/** board.manage 가 없으면 있는 게시판과 없는 게시판이 같은 403 이다 — 존재를 알리지 않는다(스펙 1.10 예외 ①). */
	@Test
	void board_manage_가_없으면_수정과_삭제는_있는_게시판이든_없는_게시판이든_403_이고_그대로다() throws Exception {
		UUID x = insert("bd-ed-up", "시험");
		try {
			String before = row(x);
			TestHttp ed = login("editor").http();
			for (Object id : List.of(x, UUID.randomUUID())) {
				assertThat(update(ed, id, input("바꿈", "bd-ed-up2")).statusCode()).as("%s", id).isEqualTo(403);
				assertThat(delete(ed, id).statusCode()).as("%s", id).isEqualTo(403);
			}
			assertThat(row(x)).isEqualTo(before);
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug IN ('bd-ed-up', 'bd-ed-up2')");
		}
	}

	/** Review Focus 4(서버), 2-A1 최종 검토 이월 넷째: 게시판을 지운 뒤 열어 둔 A-404 의 낡은 줄 빼기는 404, 낡은 고르기 부여는 422. */
	@Test
	void 게시판을_지운_뒤_열어_둔_A_404_의_낡은_줄_빼기는_404_낡은_고르기_부여는_422() throws Exception {
		UUID x = insert("bd-stale", "시험");
		try {
			TestHttp admin = login("admin").http();
			UUID r = UUID.fromString(strings("SELECT id::text FROM roles WHERE key = ?", testRole()).getFirst());
			String grant = "{\"permission\": \"post.read\", \"board_id\": \"" + x + "\"}";
			assertThat(admin.post("/api/admin/roles/" + r + "/permissions", grant).statusCode()).isEqualTo(204);
			assertThat(strings("SELECT count(*) FROM role_permissions WHERE role_id = ?", r)).containsExactly("1");
			assertThat(delete(admin, x).statusCode()).isEqualTo(204);
			assertThat(strings("SELECT count(*) FROM role_permissions WHERE role_id = ?", r)).containsExactly("0");
			refused(admin.post("/api/admin/roles/" + r + "/permissions/revoke", grant), 404, "그런 부여가 없습니다");
			fieldError(admin.post("/api/admin/roles/" + r + "/permissions", grant), "board_id", "없는 게시판입니다");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", x);
		}
	}
}
