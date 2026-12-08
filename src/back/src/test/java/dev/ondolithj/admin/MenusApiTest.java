package dev.ondolithj.admin;

import static dev.ondolithj.admin.PagesApiTest.fieldError;
import static dev.ondolithj.admin.PagesApiTest.refused;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.io.InputStream;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-204 메뉴 관리 API(1-C4 스펙 4.6·5.1·5.2·5.4, 13.2). 행 수에 기대는 시험(상한·목록)이 있어 시험마다 menus 를 비운다.
 * operation_logs 는 비울 수 없으니 시험마다 새 계정으로 센다.
 */
class MenusApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static final String NOT_FOUND = "메뉴를 찾을 수 없습니다";

	static final String CAP = "메뉴는 100개까지 둘 수 있습니다";

	record Links(List<String> reject, List<String> allow) {
	}

	static final Links LINKS = load();

	static AuthFixture f;

	static Links load() {
		try (InputStream in = MenusApiTest.class.getResourceAsStream("/richtext/links.json")) {
			return json.readValue(in, Links.class);
		}
		catch (java.io.IOException e) {
			throw new IllegalStateException(e);
		}
	}

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 질의 수를 세려고 pg_stat_statements 를 올린다(UsersApiTest 와 같다, Task 4 가 쓴다)
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		// 앱 연결의 잠금 대기에 상한을 둔다 — 잠금이 잘못되면 멈추지 않고 실패한다(LastAdminTest 와 같다)
		f.start(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		f.sql("CREATE EXTENSION pg_stat_statements");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@BeforeEach
	void clear() throws SQLException {
		f.sql("DELETE FROM menus");
	}

	record Login(UUID id, TestHttp http) {
	}

	static Login login(String... roles) throws Exception {
		String email = "menus" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = f.user(email, roles);
		return new Login(id, f.loginAs(email));
	}

	/** 시험 역할을 새로 만들고 권한 키들을 준다. 역할 키를 돌려준다. */
	static String role(String... perms) throws SQLException {
		String key = "probe_mn" + SEQ.incrementAndGet();
		f.sql("INSERT INTO roles (key, name) VALUES (?, '시험')", key);
		for (String p : perms) {
			f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
					+ "WHERE r.key = ? AND p.key = ?", key, p);
		}
		return key;
	}

	/** API 를 거치지 않고 넣는다(상한·순환·깊이 준비용). created_at 은 넣는 순서대로 늘어난다. */
	static UUID insert(String title, String url, UUID parent, int sort) throws SQLException {
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("INSERT INTO menus (title, url, parent_id, sort_order, created_at) "
						+ "VALUES (?, ?, ?, ?, clock_timestamp()) RETURNING id")) {
			s.setString(1, title);
			s.setString(2, url);
			s.setObject(3, parent);
			s.setInt(4, sort);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getObject(1, UUID.class);
			}
		}
	}

	/** 뿌리 n 개를 한 문장으로. */
	static void seed(int n) throws SQLException {
		f.sql("INSERT INTO menus (title, url) SELECT '메뉴' || g, '/m' || g FROM generate_series(1, ?) g", n);
	}

	/** 칸 넷. null 값은 JSON null 로 싣는다. */
	static Map<String, Object> fields(Object title, Object url, Object parentId, Object sortOrder) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("title", title);
		m.put("url", url);
		m.put("parent_id", parentId);
		m.put("sort_order", sortOrder);
		return m;
	}

	static Map<String, Object> ok() {
		return fields("메뉴", "/about", null, 0);
	}

	static HttpResponse<String> create(TestHttp http, Map<String, Object> body) throws Exception {
		return http.post("/api/admin/menus", json.writeValueAsString(body));
	}

	static HttpResponse<String> update(TestHttp http, UUID id, Map<String, Object> body) throws Exception {
		return http.post("/api/admin/menus/" + id, json.writeValueAsString(body));
	}

	static HttpResponse<String> delete(TestHttp http, UUID id) throws Exception {
		return http.post("/api/admin/menus/" + id + "/delete", "");
	}

	static UUID created(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
		return UUID.fromString(json.readTree(r.body()).get("id").asString());
	}

	static void noContent(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
	}

	/** 그 계정의 작업 로그(로그인 빼고) `action|target_type|target_id|summary`, 남긴 순서. */
	static List<String> logs(UUID actor) throws SQLException {
		List<String> out = new ArrayList<>();
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT action || '|' || target_type || '|' || target_id || '|' || summary "
						+ "FROM operation_logs WHERE actor_user_id = ? AND action <> 'auth.login' ORDER BY created_at, id")) {
			s.setObject(1, actor);
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					out.add(r.getString(1));
				}
			}
		}
		return out;
	}

	static long one(String sql, Object... params) throws SQLException {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getLong(1);
			}
		}
	}

	static String text(String sql, Object... params) throws SQLException {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			try (ResultSet r = s.executeQuery()) {
				return r.next() ? r.getString(1) : null;
			}
		}
	}

	static long count() throws SQLException {
		return one("SELECT count(*) FROM menus");
	}

	/** 행 전체(제목·링크·부모·순서·시각). 없으면 null. */
	static String row(UUID id) throws SQLException {
		return text("SELECT row_to_json(m)::text FROM menus m WHERE id = ?", id);
	}

	static String stored(UUID id, String column) throws SQLException {
		return text("SELECT " + column + "::text FROM menus WHERE id = ?", id);
	}

	static JsonNode list(TestHttp http) throws Exception {
		HttpResponse<String> r = http.get("/api/admin/menus");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return json.readTree(r.body());
	}

	// ---- 첫 Red ----

	@Test
	void 거부_벡터는_모두_422_이고_행과_기록이_그대로() throws Exception {
		Login op = login("operator");
		UUID m = insert("원래", "/orig", null, 0);
		String before = row(m);
		assertThat(LINKS.reject()).hasSize(40);
		for (String v : LINKS.reject()) {
			String message = v.isEmpty() ? "필수입니다" : "사용할 수 없는 링크입니다";
			fieldError(create(op.http(), fields("메뉴", v, null, 0)), "url", message);
			fieldError(update(op.http(), m, fields("메뉴", v, null, 0)), "url", message);
		}
		assertThat(count()).isEqualTo(1);
		assertThat(row(m)).isEqualTo(before);
		assertThat(logs(op.id())).isEmpty();
	}

	// ---- 링크·제목 ----

	@Test
	void 허용_벡터는_201_이고_저장값이_입력_그대로() throws Exception {
		TestHttp op = login("operator").http();
		UUID m = insert("원래", "/orig", null, 0);
		assertThat(LINKS.allow()).hasSize(9);
		for (String v : LINKS.allow()) {
			UUID id = created(create(op, fields("메뉴", v, null, 0)));
			assertThat(stored(id, "url")).as(v).isEqualTo(v);
			noContent(update(op, m, fields("메뉴", v, null, 0)));
			assertThat(stored(m, "url")).as(v).isEqualTo(v);
		}
	}

	@Test
	void 링크가_없거나_null_이면_필수() throws Exception {
		TestHttp op = login("operator").http();
		fieldError(create(op, fields("메뉴", null, null, 0)), "url", "필수입니다");
		fieldError(op.post("/api/admin/menus", "{\"title\": \"메뉴\"}"), "url", "필수입니다");
		assertThat(count()).isZero();
	}

	@Test
	void 제목은_공백만_NBSP_만_영폭_공백만_51자_NUL_개행이면_422_50자는_201_앞뒤_공백은_뺀다() throws Exception {
		TestHttp op = login("operator").http();
		UUID m = insert("원래", "/orig", null, 0);
		Map<String, String> bad = new LinkedHashMap<>();
		bad.put("   ", "필수입니다");
		bad.put(" ", "필수입니다");
		bad.put("​", "필수입니다");
		bad.put("가".repeat(51), "50자 이하");
		bad.put("a\u0000b", "쓸 수 없는 문자가 있습니다");
		bad.put("a\nb", "쓸 수 없는 문자가 있습니다");
		for (Map.Entry<String, String> e : bad.entrySet()) {
			fieldError(create(op, fields(e.getKey(), "/about", null, 0)), "title", e.getValue());
			fieldError(update(op, m, fields(e.getKey(), "/about", null, 0)), "title", e.getValue());
		}
		fieldError(create(op, fields(null, "/about", null, 0)), "title", "필수입니다");
		assertThat(count()).isEqualTo(1);
		assertThat(stored(m, "title")).isEqualTo("원래");
		UUID fifty = created(create(op, fields("가".repeat(50), "/about", null, 0)));
		assertThat(stored(fifty, "title")).isEqualTo("가".repeat(50));
		UUID padded = created(create(op, fields("  앞 뒤\t ", "/about", null, 0)));
		assertThat(stored(padded, "title")).isEqualTo("앞 뒤");
		noContent(update(op, m, fields("  고친 제목  ", "/about", null, 0)));
		assertThat(stored(m, "title")).isEqualTo("고친 제목");
	}

	@Test
	void 제목의_태그는_정화하지_않고_그대로() throws Exception {
		TestHttp op = login("operator").http();
		UUID id = created(create(op, fields("<script>x</script>", "/about", null, 0)));
		assertThat(stored(id, "title")).isEqualTo("<script>x</script>");
		assertThat(list(op).at("/items/0/title").asString()).isEqualTo("<script>x</script>");
	}

	@Test
	void 칸_오류는_한_번에_모은다() throws Exception {
		TestHttp op = login("operator").http();
		HttpResponse<String> r = create(op, fields(" ", "javascript:alert(1)", null, 0));
		fieldError(r, "title", "필수입니다");
		fieldError(r, "url", "사용할 수 없는 링크입니다");
	}

	// ---- sort_order ----

	@Test
	void sort_order_는_없거나_null_이면_0() throws Exception {
		TestHttp op = login("operator").http();
		UUID absent = created(op.post("/api/admin/menus", "{\"title\": \"메뉴\", \"url\": \"/about\"}"));
		assertThat(stored(absent, "sort_order")).isEqualTo("0");
		UUID nul = created(create(op, fields("메뉴", "/about", null, null)));
		assertThat(stored(nul, "sort_order")).isEqualTo("0");
		UUID m = insert("원래", "/orig", null, 7);
		noContent(update(op, m, fields("메뉴", "/about", null, null)));
		assertThat(stored(m, "sort_order")).isEqualTo("0");
	}

	@Test
	void sort_order_음수와_int_최대는_201() throws Exception {
		TestHttp op = login("operator").http();
		for (int v : List.of(-1, Integer.MAX_VALUE, Integer.MIN_VALUE)) {
			UUID id = created(create(op, fields("메뉴", "/about", null, v)));
			assertThat(stored(id, "sort_order")).isEqualTo(String.valueOf(v));
		}
	}

	/** 탐침(스펙 17절 1): Integer 칸이면 Jackson 3 이 1.5 를 1 로 잘라 201 이었다. 넘침·1e100 은 400 이었다. 지금은 모두 422 다. */
	@Test
	void 값이_바뀌는_변환은_422_이고_행이_늘지_않는다() throws Exception {
		Login op = login("operator");
		UUID m = insert("원래", "/orig", null, 3);
		String before = row(m);
		for (String v : List.of("1.5", "-0.5", "2147483648", "-2147483649", "1e100", "\"1.5\"",
				// 지수가 큰 값 — JDK 의 intValueExact 는 10^n 을 계산하기 전에 거른다(BigDecimal.longValueExact 의 빠른 길)
				"1e999999999", "1e-999999999")) {
			String body = "{\"title\": \"메뉴\", \"url\": \"/about\", \"sort_order\": " + v + "}";
			fieldError(op.http().post("/api/admin/menus", body), "sort_order", "정수로 입력하세요");
			fieldError(op.http().post("/api/admin/menus/" + m, body), "sort_order", "정수로 입력하세요");
		}
		assertThat(count()).isEqualTo(1);
		assertThat(row(m)).isEqualTo(before);
		assertThat(logs(op.id())).isEmpty();
	}

	/** 값이 바뀌지 않는 변환은 받는다(스펙 5.2). 숫자가 아닌 형은 400(1-B 관례). */
	@Test
	void 문자열_숫자는_탐침_결과대로() throws Exception {
		TestHttp op = login("operator").http();
		Map<String, String> same = new LinkedHashMap<>();
		same.put("\"1\"", "1");
		same.put("1.0", "1");
		same.put("1e2", "100");
		same.put("\"-7\"", "-7");
		same.put("\"\"", "0"); // 빈 문자열은 null 과 같이 0
		for (Map.Entry<String, String> e : same.entrySet()) {
			UUID id = created(op.post("/api/admin/menus",
					"{\"title\": \"메뉴\", \"url\": \"/about\", \"sort_order\": " + e.getKey() + "}"));
			assertThat(stored(id, "sort_order")).as(e.getKey()).isEqualTo(e.getValue());
		}
		for (String v : List.of("\"abc\"", "true", "[1]", "{}")) {
			assertThat(op.post("/api/admin/menus", "{\"title\": \"메뉴\", \"url\": \"/about\", \"sort_order\": " + v + "}")
				.statusCode()).as(v).isEqualTo(400);
		}
		assertThat(count()).isEqualTo(same.size());
	}

	// ---- 부모 ----

	@Test
	void 없는_부모는_422_UUID_가_아니면_400() throws Exception {
		Login op = login("operator");
		UUID m = insert("원래", "/orig", null, 0);
		String before = row(m);
		UUID ghost = UUID.randomUUID();
		fieldError(create(op.http(), fields("메뉴", "/about", ghost.toString(), 0)), "parent_id", "없는 상위 메뉴입니다");
		fieldError(update(op.http(), m, fields("메뉴", "/about", ghost.toString(), 0)), "parent_id", "없는 상위 메뉴입니다");
		assertThat(create(op.http(), fields("메뉴", "/about", "abc", 0)).statusCode()).isEqualTo(400);
		assertThat(update(op.http(), m, fields("메뉴", "/about", "abc", 0)).statusCode()).isEqualTo(400);
		assertThat(count()).isEqualTo(1);
		assertThat(row(m)).isEqualTo(before);
		assertThat(logs(op.id())).isEmpty();
	}

	@Test
	void 있는_부모_아래에_추가하고_옮길_수_있다() throws Exception {
		TestHttp op = login("operator").http();
		UUID a = insert("가", "/a", null, 0);
		UUID b = insert("나", "/b", null, 0);
		UUID child = created(create(op, fields("하위", "/c", a.toString(), 0)));
		assertThat(stored(child, "parent_id")).isEqualTo(a.toString());
		noContent(update(op, child, fields("하위", "/c", b.toString(), 0)));
		assertThat(stored(child, "parent_id")).isEqualTo(b.toString());
	}

	// ---- 권한 ----

	@Test
	void operator_는_목록_추가_수정_삭제가_된다() throws Exception {
		TestHttp op = login("operator").http();
		// 모르는 칸(id·created_at)은 읽지 않는다 — 고정 레코드
		Map<String, Object> body = ok();
		body.put("id", "00000000-0000-4000-8000-000000000001");
		body.put("created_at", "2000-01-01T00:00:00Z");
		UUID id = created(create(op, body));
		assertThat(id.toString()).isNotEqualTo("00000000-0000-4000-8000-000000000001");
		assertThat(stored(id, "created_at")).doesNotStartWith("2000");
		assertThat(list(op).at("/items/0/id").asString()).isEqualTo(id.toString());
		noContent(update(op, id, fields("고침", "/b", null, 1)));
		noContent(delete(op, id));
		assertThat(count()).isZero();
	}

	@Test
	void editor_와_admin_access_만인_역할은_403_이고_행과_기록이_그대로() throws Exception {
		UUID m = insert("원래", "/orig", null, 0);
		String before = row(m);
		for (Login who : List.of(login("editor"), login(role("admin.access")))) {
			assertThat(who.http().get("/api/admin/menus").statusCode()).isEqualTo(403);
			assertThat(create(who.http(), ok()).statusCode()).isEqualTo(403);
			assertThat(update(who.http(), m, ok()).statusCode()).isEqualTo(403);
			assertThat(delete(who.http(), m).statusCode()).isEqualTo(403);
			assertThat(logs(who.id())).isEmpty();
		}
		assertThat(count()).isEqualTo(1);
		assertThat(row(m)).isEqualTo(before);
	}

	@Test
	void 익명은_401_CSRF_없으면_403() throws Exception {
		UUID m = insert("원래", "/orig", null, 0);
		String before = row(m);
		TestHttp anon = f.http();
		assertThat(anon.get("/api/admin/menus").statusCode()).isEqualTo(401);
		assertThat(create(anon, ok()).statusCode()).isEqualTo(401);
		assertThat(update(anon, m, ok()).statusCode()).isEqualTo(401);
		assertThat(delete(anon, m).statusCode()).isEqualTo(401);
		Login op = login("operator");
		String body = json.writeValueAsString(ok());
		assertThat(op.http().postRaw("/api/admin/menus", body).statusCode()).isEqualTo(403);
		assertThat(op.http().postRaw("/api/admin/menus/" + m, body).statusCode()).isEqualTo(403);
		assertThat(op.http().postRaw("/api/admin/menus/" + m + "/delete", "").statusCode()).isEqualTo(403);
		assertThat(count()).isEqualTo(1);
		assertThat(row(m)).isEqualTo(before);
		assertThat(logs(op.id())).isEmpty();
	}

	// ---- 삭제·404 ----

	@Test
	void 삭제는_하위도_지우고_기록은_한_줄() throws Exception {
		Login op = login("operator");
		UUID a = insert("가", "/a", null, 0);
		UUID b = insert("나", "/b", a, 0);
		insert("다", "/c", b, 0);
		UUID other = insert("남음", "/d", null, 0);
		noContent(delete(op.http(), a));
		assertThat(count()).isEqualTo(1);
		assertThat(row(other)).isNotNull();
		assertThat(logs(op.id())).containsExactly("menu.delete|menu|" + a + "|");
	}

	@Test
	void 없는_id_와_UUID_가_아닌_경로는_404_지워진_뒤_수정도_404() throws Exception {
		TestHttp op = login("operator").http();
		UUID ghost = UUID.randomUUID();
		refused(update(op, ghost, ok()), 404, NOT_FOUND);
		refused(delete(op, ghost), 404, NOT_FOUND);
		for (String bad : List.of("abc", "%20", "1")) {
			assertThat(op.post("/api/admin/menus/" + bad, json.writeValueAsString(ok())).statusCode()).as(bad).isEqualTo(404);
			assertThat(op.post("/api/admin/menus/" + bad + "/delete", "").statusCode()).as(bad).isEqualTo(404);
		}
		UUID m = insert("원래", "/orig", null, 0);
		noContent(delete(op, m));
		refused(update(op, m, ok()), 404, NOT_FOUND);
		refused(delete(op, m), 404, NOT_FOUND);
		assertThat(count()).isZero();
	}

	// ---- 작업 로그 ----

	@Test
	void 작업_로그는_동작마다_한_줄이고_요약은_비어_있다() throws Exception {
		Login op = login("operator");
		UUID id = created(create(op.http(), fields("비밀 제목", "/secret-path", null, 0)));
		noContent(update(op.http(), id, fields("다른 제목", "/other-path", null, 1)));
		noContent(delete(op.http(), id));
		assertThat(logs(op.id())).containsExactly("menu.create|menu|" + id + "|", "menu.update|menu|" + id + "|",
				"menu.delete|menu|" + id + "|");
	}

	@Test
	void 거절은_기록하지_않는다() throws Exception {
		Login op = login("operator");
		UUID m = insert("원래", "/orig", null, 0);
		assertThat(op.http().post("/api/admin/menus", "{").statusCode()).isEqualTo(400);
		assertThat(op.http().post("/api/admin/menus/" + m, "{").statusCode()).isEqualTo(400);
		assertThat(op.http().postRaw("/api/admin/menus", json.writeValueAsString(ok())).statusCode()).isEqualTo(403);
		refused(update(op.http(), UUID.randomUUID(), ok()), 404, NOT_FOUND);
		refused(delete(op.http(), UUID.randomUUID()), 404, NOT_FOUND);
		fieldError(create(op.http(), fields("메뉴", "//evil.example", null, 0)), "url");
		fieldError(update(op.http(), m, fields("", "/about", null, 0)), "title");
		assertThat(logs(op.id())).isEmpty();
	}

	// ---- 목록 ----

	@Test
	void 목록은_평면이고_sort_order_created_at_id_순() throws Exception {
		TestHttp op = login("operator").http();
		UUID a = insert("가", "/a", null, 1);
		UUID b = insert("나", "/b", a, 0);
		UUID c = insert("다", "/c", null, 0);
		UUID d = insert("라", "/d", null, -1);
		// 같은 순서·같은 시각이면 id 순
		f.sql("INSERT INTO menus (title, url, sort_order, created_at) VALUES ('마', '/e', 5, '2026-01-01T00:00:00Z'), "
				+ "('바', '/f', 5, '2026-01-01T00:00:00Z')");
		List<String> tied = new ArrayList<>();
		try (Connection conn = f.db();
				ResultSet r = conn.createStatement().executeQuery("SELECT id::text FROM menus WHERE sort_order = 5 ORDER BY id")) {
			while (r.next()) {
				tied.add(r.getString(1));
			}
		}
		JsonNode items = list(op).get("items");
		List<String> ids = new ArrayList<>();
		items.forEach(i -> ids.add(i.get("id").asString()));
		assertThat(ids).containsExactly(d.toString(), b.toString(), c.toString(), a.toString(), tied.get(0), tied.get(1));
		JsonNode first = items.get(0);
		List<String> keys = new ArrayList<>();
		first.properties().forEach(e -> keys.add(e.getKey()));
		assertThat(keys).containsExactlyInAnyOrder("id", "title", "url", "parent_id", "sort_order");
		assertThat(first.get("title").asString()).isEqualTo("라");
		assertThat(first.get("url").asString()).isEqualTo("/d");
		assertThat(first.get("parent_id").isNull()).isTrue();
		assertThat(first.get("sort_order").asInt()).isEqualTo(-1);
		assertThat(items.get(1).get("parent_id").asString()).isEqualTo(a.toString());
	}

	@Test
	void 메뉴가_없으면_빈_목록() throws Exception {
		assertThat(list(login("operator").http()).get("items")).isEmpty();
	}

	@Test
	void 같은_항목을_두_번_고치면_나중_값() throws Exception {
		TestHttp op = login("operator").http();
		UUID m = insert("원래", "/orig", null, 0);
		noContent(update(op, m, fields("첫째", "/first", null, 1)));
		noContent(update(op, m, fields("둘째", "/second", null, 2)));
		assertThat(stored(m, "title")).isEqualTo("둘째");
		assertThat(stored(m, "url")).isEqualTo("/second");
		assertThat(stored(m, "sort_order")).isEqualTo("2");
	}

	// ---- 상한(스펙 4.6) ----

	@Test
	void 백_개면_추가가_422_이고_행과_기록이_그대로() throws Exception {
		Login op = login("operator");
		seed(100);
		fieldError(create(op.http(), ok()), "title", CAP);
		assertThat(count()).isEqualTo(100);
		assertThat(logs(op.id())).isEmpty();
	}

	@Test
	void 구십구_개면_추가는_201() throws Exception {
		TestHttp op = login("operator").http();
		seed(99);
		created(create(op, ok()));
		assertThat(count()).isEqualTo(100);
	}

	@Test
	void 백_개에서도_수정_삭제는_204() throws Exception {
		TestHttp op = login("operator").http();
		seed(99);
		UUID m = insert("원래", "/orig", null, 0);
		UUID doomed = UUID.fromString(text("SELECT id::text FROM menus WHERE title = '메뉴1'"));
		noContent(update(op, m, fields("고침", "/b", null, 1)));
		noContent(delete(op, doomed));
		assertThat(count()).isEqualTo(99);
	}

	@Test
	void DB_에_직접_넣은_백_한_개에서도_수정_삭제는_204_추가는_422() throws Exception {
		TestHttp op = login("operator").http();
		seed(100);
		UUID m = insert("원래", "/orig", null, 0);
		UUID doomed = UUID.fromString(text("SELECT id::text FROM menus WHERE title = '메뉴1'"));
		fieldError(create(op, ok()), "title", CAP);
		noContent(update(op, m, fields("고침", "/b", null, 1)));
		noContent(delete(op, doomed));
		assertThat(count()).isEqualTo(100);
	}

	@Test
	void 칸_오류가_상한보다_먼저() throws Exception {
		TestHttp op = login("operator").http();
		seed(100);
		fieldError(create(op, fields("   ", "/about", null, 0)), "title", "필수입니다");
		assertThat(count()).isEqualTo(100);
	}

	// ---- 트리 불변식(스펙 4.1~4.4) ----

	static final String CYCLE = "자기 자신이나 하위 메뉴를 상위 메뉴로 지정할 수 없습니다";

	static final String DEPTH = "메뉴는 10단계까지 둘 수 있습니다";

	/** n 단계 사슬을 DB 로 만든다. 뿌리부터 순서대로 돌려준다. */
	static List<UUID> chain(int n) throws SQLException {
		List<UUID> ids = new ArrayList<>();
		UUID parent = null;
		for (int i = 1; i <= n; i++) {
			parent = insert("깊이" + i, "/d" + i, parent, 0);
			ids.add(parent);
		}
		return ids;
	}

	static Map<String, Object> under(UUID parent) {
		return fields("메뉴", "/about", parent == null ? null : parent.toString(), 0);
	}

	@Test
	void 자기_자신을_부모로_지정하면_422() throws Exception {
		Login op = login("operator");
		UUID m = insert("원래", "/orig", null, 0);
		String before = row(m);
		fieldError(update(op.http(), m, under(m)), "parent_id", CYCLE);
		assertThat(row(m)).isEqualTo(before);
		assertThat(logs(op.id())).isEmpty();
	}

	@Test
	void 자손을_부모로_지정하면_422() throws Exception {
		Login op = login("operator");
		List<UUID> c = chain(3);
		String before = row(c.get(0));
		fieldError(update(op.http(), c.get(0), under(c.get(2))), "parent_id", CYCLE);
		fieldError(update(op.http(), c.get(0), under(c.get(1))), "parent_id", CYCLE);
		assertThat(row(c.get(0))).isEqualTo(before);
		assertThat(logs(op.id())).isEmpty();
	}

	@Test
	void 십_단계_사슬은_201_십일_단계째는_422() throws Exception {
		Login op = login("operator");
		List<UUID> c = chain(9);
		UUID tenth = created(create(op.http(), under(c.get(8))));
		assertThat(count()).isEqualTo(10);
		fieldError(create(op.http(), under(tenth)), "parent_id", DEPTH);
		assertThat(count()).isEqualTo(10);
		assertThat(logs(op.id())).containsExactly("menu.create|menu|" + tenth + "|");
	}

	@Test
	void 하위를_가진_항목을_깊은_곳으로_옮기면_422() throws Exception {
		Login op = login("operator");
		UUID x = insert("옮길 것", "/x", null, 0);
		UUID y = insert("둘째", "/y", x, 0);
		insert("셋째", "/z", y, 0); // 서브트리 높이 3
		List<UUID> deep = chain(8);
		String before = row(x);
		fieldError(update(op.http(), x, under(deep.get(7))), "parent_id", DEPTH); // 8 + 3 = 11
		assertThat(row(x)).isEqualTo(before);
		assertThat(logs(op.id())).isEmpty();
		noContent(update(op.http(), x, under(deep.get(6)))); // 7 + 3 = 10
		assertThat(stored(x, "parent_id")).isEqualTo(deep.get(6).toString());
	}

	@Test
	void 맨_위로_옮기면_204() throws Exception {
		TestHttp op = login("operator").http();
		List<UUID> c = chain(3);
		noContent(update(op, c.get(2), under(null)));
		assertThat(stored(c.get(2), "parent_id")).isNull();
	}

	@Test
	void DB_의_순환과_무관한_항목은_고칠_수_있고_순환_항목을_맨_위로_고치면_204() throws Exception {
		TestHttp op = login("operator").http();
		UUID a = insert("가", "/a", null, 0);
		UUID b = insert("나", "/b", a, 0);
		f.sql("UPDATE menus SET parent_id = ? WHERE id = ?", b, a); // A↔B
		UUID c = insert("무관", "/c", null, 0);
		noContent(update(op, c, fields("무관 고침", "/c2", null, 3)));
		assertThat(stored(c, "title")).isEqualTo("무관 고침");
		noContent(update(op, a, under(null)));
		assertThat(stored(a, "parent_id")).isNull();
		assertThat(stored(b, "parent_id")).isEqualTo(a.toString());
	}

	@Test
	void 순환_아래로_옮기면_깊이_거부() throws Exception {
		Login op = login("operator");
		UUID a = insert("가", "/a", null, 0);
		UUID b = insert("나", "/b", a, 0);
		f.sql("UPDATE menus SET parent_id = ? WHERE id = ?", b, a); // A↔B
		UUID c = insert("무관", "/c", null, 0);
		fieldError(update(op.http(), c, under(a)), "parent_id", DEPTH);
		fieldError(create(op.http(), under(b)), "parent_id", DEPTH);
		assertThat(stored(c, "parent_id")).isNull();
		assertThat(logs(op.id())).isEmpty();
	}

	// ---- 동시 쓰기(스펙 4.4) — 모든 대기에 상한이 있다 ----

	static CompletableFuture<HttpResponse<String>> async(TestHttp http, String path, String body) {
		try {
			return http.postAsync(path, body, Duration.ofSeconds(30));
		}
		catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	static CompletableFuture<HttpResponse<String>> updateAsync(TestHttp http, UUID id, Map<String, Object> body) {
		return async(http, "/api/admin/menus/" + id, json.writeValueAsString(body));
	}

	static CompletableFuture<HttpResponse<String>> deleteAsync(TestHttp http, UUID id) {
		return async(http, "/api/admin/menus/" + id + "/delete", "");
	}

	/** 잠금을 기다리는 연결이 n 개 이상이 될 때까지 100ms 마다 본다. 10초를 넘기면 실패 — 헛통과가 아니다. */
	static void awaitWaiters(int n) throws Exception {
		try (Connection o = f.db(); Statement s = o.createStatement()) {
			s.execute("SET statement_timeout = '5s'");
			long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
			while (true) {
				try (ResultSet r = s.executeQuery("SELECT count(DISTINCT pid) FROM pg_locks WHERE NOT granted")) {
					r.next();
					if (r.getLong(1) >= n) {
						return;
					}
				}
				if (System.nanoTime() > deadline) {
					throw new AssertionError("앱 연결 " + n + "개가 10초 안에 잠금을 기다리지 않았다");
				}
				Thread.sleep(100);
			}
		}
	}

	static int code(CompletableFuture<HttpResponse<String>> r) throws Exception {
		return r.get(30, TimeUnit.SECONDS).statusCode();
	}

	/**
	 * 시험 연결이 menus 를 EXCLUSIVE 로 잡는다 — SELECT 는 막지 않고 UPDATE·DELETE·INSERT 는 막는다. 두 요청을 보내고 기다리는
	 * 연결이 둘이 될 때까지 기다린 뒤 푼다. 잠금이 없는 코드는 둘 다 검사를 지나 UPDATE 에서 기다리고(풀면 순환), 잠금이 있는 코드는
	 * 하나가 UPDATE 에서, 다른 하나가 advisory 잠금에서 기다린다(풀면 뒤가 새 상태를 읽어 422).
	 */
	@Test
	@Timeout(90)
	void 동시에_A_를_B_아래로_B_를_A_아래로_보내면_하나만_204_이고_순환이_없다() throws Exception {
		Login op = login("operator");
		UUID a = insert("가", "/a", null, 0);
		UUID b = insert("나", "/b", null, 0);
		List<CompletableFuture<HttpResponse<String>>> sent;
		try (Connection c = f.db()) {
			c.setAutoCommit(false);
			try {
				try (Statement s = c.createStatement()) {
					s.execute("SET lock_timeout = '5s'");
					s.execute("LOCK TABLE menus IN EXCLUSIVE MODE");
				}
				sent = List.of(updateAsync(op.http(), a, under(b)), updateAsync(op.http(), b, under(a)));
				awaitWaiters(2);
			}
			finally {
				c.rollback();
			}
		}
		List<Integer> codes = new ArrayList<>();
		for (CompletableFuture<HttpResponse<String>> r : sent) {
			codes.add(code(r));
		}
		codes.sort(null);
		assertThat(codes).isEqualTo(List.of(204, 422));
		assertThat(one("SELECT count(*) FROM menus WHERE parent_id IS NOT NULL")).isEqualTo(1);
		assertThat(logs(op.id())).hasSize(1).allMatch(l -> l.startsWith("menu.update|menu|"));
	}

	/**
	 * 지우는 요청이 먼저 서고 고치는 요청이 뒤에 선다. 지우기가 커밋한 뒤의 고치기는 404 여야 한다. 잠금이 없으면 고치기가 지도에서
	 * 항목을 본 채 UPDATE 0행으로 지나가 204 와 기록이 남는다. 시험 연결이 그 행의 행 잠금을 잡아 둘을 같은 자리에 세운다(먼저 선 쪽이
	 * 먼저 간다).
	 */
	@Test
	@Timeout(90)
	void 지운_뒤에_서_있던_수정은_404_이고_기록이_남지_않는다() throws Exception {
		Login op = login("operator");
		UUID m = insert("원래", "/orig", null, 0);
		CompletableFuture<HttpResponse<String>> del;
		CompletableFuture<HttpResponse<String>> upd;
		try (Connection c = f.db()) {
			c.setAutoCommit(false);
			try {
				try (Statement s = c.createStatement()) {
					s.execute("SET lock_timeout = '5s'");
				}
				try (PreparedStatement s = c.prepareStatement("SELECT 1 FROM menus WHERE id = ? FOR UPDATE")) {
					s.setObject(1, m);
					s.executeQuery().close();
				}
				del = deleteAsync(op.http(), m);
				awaitWaiters(1);
				upd = updateAsync(op.http(), m, fields("고침", "/new", null, 1));
				awaitWaiters(2);
			}
			finally {
				c.rollback();
			}
		}
		assertThat(code(del)).isEqualTo(204);
		assertThat(code(upd)).isEqualTo(404);
		assertThat(count()).isZero();
		assertThat(logs(op.id())).containsExactly("menu.delete|menu|" + m + "|");
	}

	// ---- 공개 GET /api/menus(스펙 4.5·5.3·9) ----

	/** 앱만 막는 일곱 값(MigrationTest.APP_ONLY 와 같다) — DB CHECK 는 지나가고 LinkCheck 만 막는다. */
	static final List<String> APP_ONLY = List.of("/.//evil.example", "/a/..//evil.example", "/%2e//evil.example",
			"/%2E%2E//evil.example", "/a/./b", "http://a.example:99999/", "http://a.example:0/");

	static HttpResponse<String> pub(TestHttp http) throws Exception {
		return http.get("/api/menus");
	}

	static JsonNode published(TestHttp http) throws Exception {
		HttpResponse<String> r = pub(http);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return json.readTree(r.body());
	}

	/** 앱이 보낸 질의 중 like 에 맞는 것의 수(이 시험의 통계 질의는 뺀다). */
	static long queries(String like) throws SQLException {
		return one("SELECT coalesce(sum(calls), 0) FROM pg_stat_statements WHERE query ILIKE ? "
				+ "AND query NOT ILIKE '%pg_stat_statements%'", like);
	}

	static List<String> titles(JsonNode nodes) {
		List<String> out = new ArrayList<>();
		nodes.forEach(n -> out.add(n.get("title").asString()));
		return out;
	}

	@Test
	void 내보낼_때_앱만_막는_일곱_값은_url_null_이고_목록은_저장값() throws Exception {
		for (int i = 0; i < APP_ONLY.size(); i++) {
			insert("앱만" + i, APP_ONLY.get(i), null, i);
		}
		JsonNode items = published(f.http()).get("items");
		assertThat(items).hasSize(7);
		items.forEach(n -> assertThat(n.get("url").isNull()).as(n.get("title").asString()).isTrue());
		JsonNode admin = list(login("operator").http()).get("items");
		List<String> urls = new ArrayList<>();
		admin.forEach(n -> urls.add(n.get("url").asString()));
		assertThat(urls).containsExactlyElementsOf(APP_ONLY);
	}

	@Test
	void 메뉴가_없으면_items_는_빈_배열() throws Exception {
		HttpResponse<String> r = pub(f.http());
		assertThat(r.statusCode()).isEqualTo(200);
		assertThat(r.body()).isEqualTo("{\"items\":[]}");
	}

	@Test
	void 공개_메뉴는_중첩이고_children_는_늘_배열이며_id_와_순서는_없다() throws Exception {
		UUID a = insert("가", "/a", null, 0);
		insert("가-1", "/a/1", a, 0);
		insert("나", "https://example.com/", null, 1);
		JsonNode items = published(f.http()).get("items");
		assertThat(items).hasSize(2);
		assertThat(json.writeValueAsString(items.get(0)))
			.isEqualTo("{\"title\":\"가\",\"url\":\"/a\",\"children\":[{\"title\":\"가-1\",\"url\":\"/a/1\",\"children\":[]}]}");
		assertThat(json.writeValueAsString(items.get(1)))
			.isEqualTo("{\"title\":\"나\",\"url\":\"https://example.com/\",\"children\":[]}");
	}

	@Test
	void 같은_sort_order_는_먼저_만든_것이_앞() throws Exception {
		insert("둘째", "/b", null, 5);
		insert("셋째", "/c", null, 5);
		insert("첫째", "/a", null, -1);
		UUID p = insert("부모", "/p", null, 9);
		insert("자식둘", "/p2", p, 2);
		insert("자식하나", "/p1", p, 1);
		JsonNode items = published(f.http()).get("items");
		assertThat(titles(items)).containsExactly("첫째", "둘째", "셋째", "부모");
		assertThat(titles(items.get(3).get("children"))).containsExactly("자식하나", "자식둘");
	}

	@Test
	void 깊이_11_행은_빠진다() throws Exception {
		chain(11);
		JsonNode node = published(f.http()).get("items");
		int depth = 0;
		while (node.size() == 1) {
			depth++;
			node = node.get(0).get("children");
		}
		assertThat(depth).isEqualTo(10);
		assertThat(node).isEmpty();
	}

	@Test
	void DB_의_순환은_공개에서_빠지고_나머지는_그대로이며_목록에는_보인다() throws Exception {
		UUID a = insert("가", "/a", null, 0);
		UUID b = insert("나", "/b", a, 0);
		f.sql("UPDATE menus SET parent_id = ? WHERE id = ?", b, a); // A↔B
		UUID c = insert("순환의_자식", "/c", a, 0);
		UUID r = insert("뿌리", "/r", null, 0);
		insert("뿌리의_자식", "/r1", r, 0);
		HttpResponse<String> res = pub(f.http());
		assertThat(res.statusCode()).as(res.body()).isEqualTo(200);
		JsonNode items = json.readTree(res.body()).get("items");
		assertThat(titles(items)).containsExactly("뿌리");
		assertThat(titles(items.get(0).get("children"))).containsExactly("뿌리의_자식");
		List<String> ids = new ArrayList<>();
		list(login("operator").http()).get("items").forEach(i -> ids.add(i.get("id").asString()));
		assertThat(ids).contains(a.toString(), b.toString(), c.toString(), r.toString());
	}

	@Test
	void 쿠키가_있어도_없어도_본문이_바이트까지_같다() throws Exception {
		TestHttp editor = login("editor").http();
		TestHttp operator = login("operator").http();
		TestHttp member = login().http();
		UUID a = insert("가", "/a", null, 0);
		insert("가-1", "https://example.com/x", a, 0);
		insert("앱만", "/a/./b", null, 1);
		HttpResponse<String> anon = pub(f.http());
		assertThat(anon.statusCode()).isEqualTo(200);
		for (TestHttp http : List.of(editor, operator, member)) {
			HttpResponse<String> r = pub(http);
			assertThat(r.statusCode()).isEqualTo(200);
			assertThat(r.body()).isEqualTo(anon.body());
		}
	}

	@Test
	void Cache_Control_에_no_store() throws Exception {
		insert("가", "/a", null, 0);
		for (TestHttp http : List.of(f.http(), login("operator").http())) {
			HttpResponse<String> r = pub(http);
			assertThat(r.statusCode()).isEqualTo(200); // 404 의 no-store 로 헛통과하지 않는다
			assertThat(r.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
		}
	}

	@Test
	void 질의_수는_공개_1_목록_1_행_수와_무관() throws Exception {
		TestHttp anon = f.http();
		TestHttp op = login("operator").http();
		for (int rows : new int[] { 3, 30 }) {
			f.sql("DELETE FROM menus");
			seed(rows);
			// 연결이 데워진 뒤에 센다
			assertThat(pub(anon).statusCode()).isEqualTo(200);
			assertThat(published(anon).get("items")).hasSize(rows);
			long before = queries("%menus%");
			assertThat(pub(anon).statusCode()).isEqualTo(200);
			assertThat(queries("%menus%") - before).as("공개 %d행", rows).isEqualTo(1);
			before = queries("%menus%");
			assertThat(list(op).get("items")).hasSize(rows);
			assertThat(queries("%menus%") - before).as("목록 %d행", rows).isEqualTo(1);
		}
	}

	@Test
	void 페이지를_지우거나_슬러그를_바꿔도_메뉴_행이_그대로이고_menu_기록이_없다() throws Exception {
		Login editor = login("editor");
		long menuLogs = one("SELECT count(*) FROM operation_logs WHERE action LIKE 'menu.%'");
		UUID menu = insert("소개", "/mn-x", null, 0);
		UUID menuNew = insert("새 주소", "/mn-y", null, 1); // 바꾼 슬러그를 가리키는 메뉴 — 지울 때 걸린다
		String before = row(menu);
		String beforeNew = row(menuNew);
		HttpResponse<String> made = editor.http().post("/api/admin/pages", PagesApiTest.body("mn-x", "소개", "<p>a</p>"));
		assertThat(made.statusCode()).as(made.body()).isEqualTo(201);
		UUID page = UUID.fromString(json.readTree(made.body()).get("id").asString());
		HttpResponse<String> renamed = editor.http().post("/api/admin/pages/" + page,
				PagesApiTest.body("mn-y", "소개", "<p>a</p>"));
		assertThat(renamed.statusCode()).as(renamed.body()).isEqualTo(204);
		assertThat(row(menu)).isEqualTo(before);
		HttpResponse<String> deleted = editor.http().post("/api/admin/pages/" + page + "/delete", "");
		assertThat(deleted.statusCode()).as(deleted.body()).isEqualTo(204);
		assertThat(row(menu)).isEqualTo(before);
		assertThat(row(menuNew)).isEqualTo(beforeNew);
		assertThat(one("SELECT count(*) FROM operation_logs WHERE action LIKE 'menu.%'")).isEqualTo(menuLogs);
		assertThat(published(f.http()).get("items").get(0).get("url").asString()).isEqualTo("/mn-x");
	}

	// ---- 공개 메뉴의 게시판 링크 숨김(Phase 2 스펙 2.3, BQ7, P2A-16). 게시판·부여는 SQL 로 넣고 finally 에서 게시판을 지운다 ----

	/** 원문 D15 2.4 「프리셋의 정확한 구성」의 비공개·회원전용 행(역할 키, 권한 키 짝). */
	static final List<String> PRIVATE = List.of("editor", "post.read", "editor", "post.write", "editor", "comment.write", "operator",
			"post.read", "operator", "post.moderate", "operator", "comment.moderate");

	static final List<String> MEMBERS = List.of("member", "post.read", "member", "post.write", "member", "comment.write", "operator",
			"post.moderate", "operator", "comment.moderate");

	static void board(String slug, List<String> preset) throws SQLException {
		UUID id = UUID.fromString(text("INSERT INTO boards (slug, name) VALUES (?, '시험') RETURNING id::text", slug));
		for (int i = 0; i < preset.size(); i += 2) {
			f.sql("INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT r.id, p.id, ? FROM roles r, permissions p "
					+ "WHERE r.key = ? AND p.key = ?", id, preset.get(i), preset.get(i + 1));
		}
	}

	@Test
	void P2A_16_비공개_게시판_링크는_익명_회원에게_없고_그_자식은_부모_자리로_올라오며_editor_에게는_원래대로_있고_없는_게시판과_대문자도_같다() throws Exception {
		board("mn-priv", PRIVATE);
		try {
			UUID priv = insert("비공개", "/board/mn-priv", null, 0);
			insert("비공개-1", "/a", priv, 0);
			insert("대문자", "/Board/MN-PRIV", null, 1);
			insert("없음", "/board/mn-nope", null, 2);
			insert("소개", "/about", null, 3);
			for (TestHttp http : List.of(f.http(), login().http())) {
				// 읽을 수 없는 게시판 항목만 빠지고 그 자식은 부모 자리로 올라온다(원문 「하위 메뉴를 올림」). 부모 이름은 나오지 않는다
				JsonNode items = published(http).get("items");
				assertThat(titles(items)).containsExactly("비공개-1", "소개");
				assertThat(items.toString()).doesNotContain("비공개\"");
			}
			for (TestHttp http : List.of(login("editor").http(), login("admin").http())) {
				JsonNode items = published(http).get("items");
				assertThat(titles(items)).containsExactly("비공개", "대문자", "소개");
				assertThat(titles(items.get(0).get("children"))).containsExactly("비공개-1");
			}
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug = 'mn-priv'");
		}
	}

	@Test
	void P2A_16_게시판_링크가_섞여도_질의는_하나이고_행_수와_무관_익명_로그인_둘_다() throws Exception {
		board("mn-priv", PRIVATE);
		try {
			TestHttp anon = f.http();
			TestHttp editor = login("editor").http();
			for (int rows : new int[] { 3, 30 }) {
				f.sql("DELETE FROM menus");
				f.sql("INSERT INTO menus (title, url) SELECT '메뉴' || g, CASE WHEN g % 2 = 0 THEN '/board/mn-priv' ELSE '/m' || g END "
						+ "FROM generate_series(1, ?) g", rows);
				for (TestHttp http : List.of(anon, editor)) {
					// 연결이 데워진 뒤에 센다
					assertThat(pub(http).statusCode()).isEqualTo(200);
					long before = queries("%menus%");
					JsonNode items = published(http).get("items");
					assertThat(queries("%menus%") - before).as("%d행", rows).isEqualTo(1);
					assertThat(items).as("%d행", rows).hasSize(http == anon ? rows - rows / 2 : rows);
				}
			}
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug = 'mn-priv'");
		}
	}

	/** Review Focus 2: 꼴 변형은 같은 게시판 판정이고(editor 에게는 모두 보인다), 비슷한 주소는 게시판 링크가 아니다. */
	@Test
	void 게시판_링크_꼴_변형은_같은_판정이고_비슷한_주소는_판정_밖이다() throws Exception {
		board("mn-priv", PRIVATE);
		try {
			List<String> same = List.of("/board/mn-priv/", "/board/mn-priv?a=1", "/board/mn-priv#x", "/BOARD/mn-priv/x");
			List<String> outside = List.of("/boards/mn-priv", "/board-mn-priv", "/board/");
			int i = 0;
			for (String url : same) {
				insert("같음" + i, url, null, i++);
			}
			for (String url : outside) {
				insert(url, url, null, i++);
			}
			assertThat(titles(published(f.http()).get("items"))).containsExactlyElementsOf(outside);
			assertThat(published(login("editor").http()).get("items")).hasSize(7);
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug = 'mn-priv'");
		}
	}

	/** Review Focus 3·스펙 2.3 수정: 메뉴 행은 그대로이고 판정만 새 슬러그를 따른다. */
	@Test
	void 슬러그를_바꾸면_옛_주소_메뉴는_빠지고_새_주소_메뉴가_보인다() throws Exception {
		board("mn-old", MEMBERS);
		try {
			insert("옛", "/board/mn-old", null, 0);
			insert("새", "/board/mn-new", null, 1);
			TestHttp member = login().http();
			assertThat(titles(published(member).get("items"))).containsExactly("옛");
			f.sql("UPDATE boards SET slug = 'mn-new' WHERE slug = 'mn-old'");
			assertThat(titles(published(member).get("items"))).containsExactly("새");
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug IN ('mn-old', 'mn-new')");
		}
	}

	/** BQ24 (나): 게시판 삭제는 메뉴를 건드리지 않는다 — 공개에서는 술어로 빠지고(자식은 조립에서) A-204 목록에는 남는다. */
	@Test
	void 지운_게시판의_메뉴_항목은_공개에서_빠지고_그_자식은_올라오며_A_204_목록에는_둘_다_남는다() throws Exception {
		board("mn-priv", PRIVATE);
		try {
			UUID priv = insert("비공개", "/board/mn-priv", null, 0);
			UUID child = insert("비공개-1", "/a", priv, 0);
			TestHttp editor = login("editor").http();
			assertThat(titles(published(editor).get("items"))).containsExactly("비공개");
			f.sql("DELETE FROM boards WHERE slug = 'mn-priv'");
			// 없는 게시판 항목은 숨김과 같다 — 항목만 빠지고 자식은 그 자리로 올라온다
			assertThat(titles(published(editor).get("items"))).containsExactly("비공개-1");
			List<String> ids = new ArrayList<>();
			list(login("operator").http()).get("items").forEach(n -> ids.add(n.get("id").asString()));
			assertThat(ids).containsExactly(priv.toString(), child.toString());
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug = 'mn-priv'");
		}
	}
}
