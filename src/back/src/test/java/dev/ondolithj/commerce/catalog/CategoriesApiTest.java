package dev.ondolithj.commerce.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-509 카테고리 API(3-A1 스펙 3절, P3A1-13~17). shop 으로 띄운다.
 * 이 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다 — shop 컨텍스트의 CommerceModule 이 시험 클래스패스까지 스캔한다.
 */
class CategoriesApiTest {

	static final String LIST = "/api/admin/shop/categories";

	static final String NOT_FOUND = "카테고리를 찾을 수 없습니다";

	static final String CYCLE = "자기 자신이나 하위 카테고리를 상위 카테고리로 지정할 수 없습니다";

	static final String DEPTH = "카테고리는 10단계까지 둘 수 있습니다";

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 질의 수를 세려고 pg_stat_statements 를 올린다(PostsApiTest 와 같다)
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		// 앱 연결의 잠금 대기에 상한을 둔다 — 잠금이 잘못되면 멈추지 않고 실패한다(MenusApiTest 와 같다)
		f.startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		f.sql("CREATE EXTENSION pg_stat_statements");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	/** 자기 참조 RESTRICT 라 한 문장 DELETE 는 행 차례에 따라 23503 이 날 수 있다. 3-A2 부터 product_categories 가 가리켜 CASCADE 다. */
	@AfterEach
	void clear() throws SQLException {
		f.sql("TRUNCATE categories CASCADE");
	}

	record Login(UUID id, TestHttp http) {
	}

	static Login login(String... roles) throws Exception {
		String email = "cat" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = f.user(email, roles);
		return new Login(id, f.loginAs(email));
	}

	/** API 를 거치지 않고 넣는다. created_at 은 넣는 순서대로 늘어난다. */
	static UUID category(String name, String slug, UUID parentId) throws SQLException {
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("INSERT INTO categories (name, slug, parent_id, created_at) "
						+ "VALUES (?, ?, ?, clock_timestamp()) RETURNING id")) {
			s.setString(1, name);
			s.setString(2, slug);
			s.setObject(3, parentId);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getObject(1, UUID.class);
			}
		}
	}

	/** 이름·값 짝. null 값은 JSON null 로 싣는다. */
	static String body(Object... kv) {
		Map<String, Object> m = new LinkedHashMap<>();
		for (int i = 0; i < kv.length; i += 2) {
			m.put((String) kv[i], kv[i + 1]);
		}
		return json.writeValueAsString(m);
	}

	static HttpResponse<String> create(TestHttp http, String body) throws Exception {
		return http.post(LIST, body);
	}

	static HttpResponse<String> update(TestHttp http, UUID id, String body) throws Exception {
		return http.post(LIST + "/" + id, body);
	}

	static CompletableFuture<HttpResponse<String>> updateAsync(TestHttp http, UUID id, String body) throws Exception {
		return http.postAsync(LIST + "/" + id, body, Duration.ofSeconds(60));
	}

	static HttpResponse<String> delete(TestHttp http, UUID id) throws Exception {
		return http.post(LIST + "/" + id + "/delete", "");
	}

	static UUID created(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
		return UUID.fromString(json.readTree(r.body()).get("id").asString());
	}

	static void noContent(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
	}

	static void fieldError(HttpResponse<String> r, String field) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
		assertThat(json.readTree(r.body()).at("/errors/" + field).isString()).as(r.body()).isTrue();
	}

	static void fieldError(HttpResponse<String> r, String field, String message) {
		fieldError(r, field);
		assertThat(json.readTree(r.body()).at("/errors/" + field).asString()).isEqualTo(message);
	}

	static void refused(HttpResponse<String> r, int status, String detail) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
		assertThat(r.headers().firstValue("Content-Type")).hasValue("application/problem+json");
		assertThat(json.readTree(r.body()).get("detail").asString()).isEqualTo(detail);
	}

	static String one(String sql, Object... params) throws SQLException {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getString(1);
			}
		}
	}

	static long rows() throws SQLException {
		return Long.parseLong(one("SELECT count(*) FROM categories"));
	}

	static long logCount() throws SQLException {
		return Long.parseLong(one("SELECT count(*) FROM operation_logs"));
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

	/** 앱이 보낸 질의 중 like 에 맞는 것의 수(이 시험의 통계 질의는 뺀다 — PostsApiTest.reads 와 같다). */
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

	@Test
	void P3A1_13_칸_검사는_422_이고_행이_없다() throws Exception {
		TestHttp http = login("admin").http();
		UUID target = category("시험", "p13-target", null);
		long before = rows();
		for (String name : List.of("", "   ", "가".repeat(101))) {
			fieldError(create(http, body("name", name, "slug", "p13-ok")), "name");
			fieldError(update(http, target, body("name", name)), "name");
		}
		for (String slug : List.of("Abc", "-a", "a".repeat(101), "admin", "shop")) {
			fieldError(create(http, body("name", "시험", "slug", slug)), "slug");
		}
		for (Object sort : List.of(new BigDecimal("1.5"), 2_147_483_648L)) {
			fieldError(create(http, body("name", "시험", "slug", "p13-ok", "sort_order", sort)), "sort_order");
			fieldError(update(http, target, body("name", "시험", "sort_order", sort)), "sort_order");
		}
		fieldError(create(http, body("name", "시험", "slug", "p13-ok", "parent_id", UUID.randomUUID())), "parent_id",
				"없는 상위 카테고리입니다");
		fieldError(update(http, target, body("name", "시험", "parent_id", UUID.randomUUID())), "parent_id",
				"없는 상위 카테고리입니다");
		assertThat(rows()).isEqualTo(before);
		assertThat(one("SELECT name || '|' || sort_order || '|' || coalesce(parent_id::text, '') FROM categories WHERE id = ?",
				target)).isEqualTo("시험|0|");
	}

	@Test
	void P3A1_13_수정_본문의_slug_는_읽지_않는다() throws Exception {
		TestHttp http = login("admin").http();
		UUID id = category("원래", "p13-keep", null);
		noContent(update(http, id, body("name", "새 이름", "slug", "other")));
		assertThat(one("SELECT name || '|' || slug FROM categories WHERE id = ?", id)).isEqualTo("새 이름|p13-keep");
	}

	@Test
	void P3A1_13_같은_슬러그는_409_이고_동시에_만들면_하나만_201() throws Exception {
		TestHttp http = login("admin").http();
		category("있음", "p13-dup", null);
		refused(create(http, body("name", "시험", "slug", "p13-dup")), 409, "이미 사용 중인 주소입니다");
		String race = body("name", "시험", "slug", "p13-race");
		List<CompletableFuture<HttpResponse<String>>> sent = List.of(http.postAsync(LIST, race, Duration.ofSeconds(60)),
				http.postAsync(LIST, race, Duration.ofSeconds(60)));
		List<Integer> codes = new ArrayList<>();
		for (CompletableFuture<HttpResponse<String>> r : sent) {
			codes.add(r.get(60, TimeUnit.SECONDS).statusCode());
		}
		codes.sort(null);
		assertThat(codes).containsExactly(201, 409);
		assertThat(one("SELECT count(*) FROM categories WHERE slug = 'p13-race'")).isEqualTo("1");
	}

	@Test
	void P3A1_13_없는_id_와_UUID_가_아닌_경로는_404() throws Exception {
		TestHttp http = login("admin").http();
		UUID none = UUID.randomUUID();
		refused(update(http, none, body("name", "시험")), 404, NOT_FOUND);
		refused(delete(http, none), 404, NOT_FOUND);
		assertThat(http.post(LIST + "/abc", body("name", "시험")).statusCode()).isEqualTo(404);
		assertThat(http.post(LIST + "/abc/delete", "").statusCode()).isEqualTo(404);
	}

	@Test
	void P3A1_14_익명_401_editor_403_operator_와_superuser_는_된다() throws Exception {
		UUID target = category("시험", "p14-target", null);
		TestHttp editor = login("editor").http();
		for (var e : Map.of(401, f.http(), 403, editor).entrySet()) {
			long rowsBefore = rows();
			long logsBefore = logCount();
			TestHttp http = e.getValue();
			assertThat(http.get(LIST).statusCode()).isEqualTo(e.getKey());
			assertThat(create(http, body("name", "시험", "slug", "p14-no")).statusCode()).isEqualTo(e.getKey());
			assertThat(update(http, target, body("name", "바꿈")).statusCode()).isEqualTo(e.getKey());
			assertThat(delete(http, target).statusCode()).isEqualTo(e.getKey());
			assertThat(rows()).isEqualTo(rowsBefore);
			assertThat(logCount()).isEqualTo(logsBefore);
		}
		assertThat(one("SELECT name FROM categories WHERE id = ?", target)).isEqualTo("시험");
		for (String role : List.of("operator", "admin")) {
			TestHttp http = login(role).http();
			assertThat(http.get(LIST).statusCode()).as(role).isEqualTo(200);
			UUID id = created(create(http, body("name", "시험", "slug", "p14-" + role)));
			noContent(update(http, id, body("name", "바꿈")));
			noContent(delete(http, id));
		}
	}

	@Test
	void P3A1_14_성공마다_category_한_행이고_요약은_슬러그_거절은_행이_없다() throws Exception {
		Login op = login("operator");
		UUID id = created(create(op.http(), body("name", "시험", "slug", "p14-log")));
		noContent(update(op.http(), id, body("name", "새")));
		refused(create(op.http(), body("name", "시험", "slug", "p14-log")), 409, "이미 사용 중인 주소입니다");
		fieldError(update(op.http(), id, body("name", "")), "name");
		refused(update(op.http(), UUID.randomUUID(), body("name", "시험")), 404, NOT_FOUND);
		noContent(delete(op.http(), id));
		assertThat(logs(op.id())).containsExactly("category.create|category|" + id + "|p14-log",
				"category.update|category|" + id + "|p14-log", "category.delete|category|" + id + "|p14-log");
	}

	@Test
	void P3A1_15_자기_자신과_자손을_상위로_하면_422() throws Exception {
		TestHttp http = login("admin").http();
		UUID a = category("가", "p15-a", null);
		UUID b = category("나", "p15-b", a);
		UUID c = category("다", "p15-c", b);
		fieldError(update(http, a, body("name", "가", "parent_id", a)), "parent_id", CYCLE);
		fieldError(update(http, a, body("name", "가", "parent_id", c)), "parent_id", CYCLE);
		assertThat(one("SELECT parent_id FROM categories WHERE id = ?", a)).isNull();
	}

	@Test
	void P3A1_15_십_단계_사슬은_201_열한_번째는_422() throws Exception {
		TestHttp http = login("admin").http();
		UUID parent = null;
		for (int i = 1; i <= 10; i++) {
			parent = created(create(http, body("name", "단계", "slug", "p15-d" + i, "parent_id", parent)));
		}
		fieldError(create(http, body("name", "단계", "slug", "p15-d11", "parent_id", parent)), "parent_id", DEPTH);
		assertThat(rows()).isEqualTo(10);
	}

	@Test
	void P3A1_15_높이_3_서브트리를_깊이_8_아래로_옮기면_422() throws Exception {
		TestHttp http = login("admin").http();
		UUID parent = null;
		List<UUID> chain = new ArrayList<>();
		for (int i = 1; i <= 8; i++) {
			parent = category("단계", "p15-c" + i, parent);
			chain.add(parent);
		}
		UUID s1 = category("위", "p15-s1", null);
		UUID s2 = category("가운데", "p15-s2", s1);
		category("아래", "p15-s3", s2);
		fieldError(update(http, s1, body("name", "위", "parent_id", chain.get(7))), "parent_id", DEPTH);
		assertThat(one("SELECT parent_id FROM categories WHERE id = ?", s1)).isNull();
		noContent(update(http, s1, body("name", "위", "parent_id", chain.get(6))));
	}

	/** 시험 연결이 카테고리 잠금을 쥔 동안 두 요청을 보내고, 둘이 기다리는 것을 본 뒤 푼다. 뒤에 간 쪽은 새 상태를 읽어 422 다. */
	@Test
	@Timeout(90)
	void P3A1_15_동시에_A_를_B_아래로_B_를_A_아래로_보내면_하나만_204_이고_순환이_없다() throws Exception {
		Login op = login("operator");
		UUID a = category("가", "p15-ra", null);
		UUID b = category("나", "p15-rb", null);
		List<CompletableFuture<HttpResponse<String>>> sent;
		try (Connection c = f.db()) {
			c.setAutoCommit(false);
			try {
				try (PreparedStatement s = c.prepareStatement("SELECT pg_advisory_xact_lock(?)")) {
					s.setLong(1, CategoriesController.CATEGORY_LOCK);
					s.execute();
				}
				sent = List.of(updateAsync(op.http(), a, body("name", "가", "parent_id", b)),
						updateAsync(op.http(), b, body("name", "나", "parent_id", a)));
				f.awaitLockWaiters(2);
			}
			finally {
				c.rollback();
			}
		}
		List<Integer> codes = new ArrayList<>();
		for (CompletableFuture<HttpResponse<String>> r : sent) {
			codes.add(r.get(60, TimeUnit.SECONDS).statusCode());
		}
		codes.sort(null);
		assertThat(codes).containsExactly(204, 422);
		assertThat(one("SELECT count(*) FROM categories WHERE parent_id IS NOT NULL")).isEqualTo("1");
		assertThat(logs(op.id())).hasSize(1).allMatch(l -> l.startsWith("category.update|category|"));
	}

	@Test
	void P3A1_16_하위가_있으면_409_이고_두_행이_그대로_잎은_204_없는_id_는_404() throws Exception {
		TestHttp http = login("admin").http();
		UUID parent = category("상위", "p16-parent", null);
		UUID child = category("하위", "p16-child", parent);
		refused(delete(http, parent), 409, "상품이나 하위 카테고리가 있는 카테고리는 삭제할 수 없습니다");
		assertThat(rows()).isEqualTo(2);
		// RESTRICT 위반의 실제 SQLState 는 23001 이다(postgres 18 — 스펙 13절 미확인을 여기서 확인. 코드는 23503·23001 둘 다 409 로 받는다)
		assertThatThrownBy(() -> f.sql("DELETE FROM categories WHERE id = ?", parent))
			.isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23001"));
		noContent(delete(http, child));
		refused(delete(http, child), 404, NOT_FOUND);
		assertThat(rows()).isEqualTo(1);
	}

	@Test
	void P3A1_17_목록은_질의_하나이고_sort_order_created_at_id_순이며_평면이다() throws Exception {
		TestHttp http = login("admin").http();
		category("하나", "p17-one", null);
		long before = reads("%FROM categories ORDER BY%");
		assertThat(http.get(LIST).statusCode()).isEqualTo(200);
		long one = reads("%FROM categories ORDER BY%") - before;
		f.sql("INSERT INTO categories (name, slug) SELECT '많이', 'p17-' || g FROM generate_series(1, 29) g");
		before = reads("%FROM categories ORDER BY%");
		assertThat(http.get(LIST).statusCode()).isEqualTo(200);
		long thirty = reads("%FROM categories ORDER BY%") - before;
		assertThat(one).isEqualTo(1);
		assertThat(thirty).isEqualTo(one);

		f.sql("TRUNCATE categories CASCADE");
		UUID x = category("x", "p17-x", null);
		UUID y = category("y", "p17-y", x);
		UUID z = category("z", "p17-z", null);
		f.sql("UPDATE categories SET sort_order = -1 WHERE id = ?", z);
		Timestamp same = Timestamp.from(Instant.now());
		f.sql("INSERT INTO categories (name, slug, sort_order, created_at) VALUES ('w', 'p17-w1', 5, ?), ('w', 'p17-w2', 5, ?)",
				same, same);
		List<String> w = List.of(one("SELECT id FROM categories WHERE slug = 'p17-w1'"),
				one("SELECT id FROM categories WHERE slug = 'p17-w2'")).stream().sorted().toList();
		JsonNode items = json.readTree(http.get(LIST).body()).get("items");
		List<String> ids = new ArrayList<>();
		items.forEach(i -> ids.add(i.get("id").asString()));
		assertThat(ids).containsExactly(z.toString(), x.toString(), y.toString(), w.get(0), w.get(1));
		assertThat(items.get(2).get("parent_id").asString()).isEqualTo(x.toString());
		assertThat(items.get(2).get("slug").asString()).isEqualTo("p17-y");
		assertThat(items.get(0).get("sort_order").asInt()).isEqualTo(-1);
		assertThat(items.get(0).get("parent_id").isNull()).isTrue();
	}
}
