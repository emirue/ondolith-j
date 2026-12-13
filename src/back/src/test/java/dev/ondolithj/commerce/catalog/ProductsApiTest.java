package dev.ondolithj.commerce.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.payment.RefundFixture;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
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
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-501 목록·A-502 상세와 상품 쓰기(3-A2 스펙 2.1·3절, P3A2-2~7·12). shop 으로 띄운다.
 * 이 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다 — shop 컨텍스트의 CommerceModule 이 시험 클래스패스까지 스캔한다.
 */
public class ProductsApiTest {

	static final String LIST = "/api/admin/shop/products";

	static final String NOT_FOUND = "상품을 찾을 수 없습니다";

	static final String UNIT = "판매 중인 조합의 가격(기본가 + 차액)이 0원 아래이거나 상한을 넘습니다";

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static AuthFixture f;

	/** superuser·시드 operator·editor(product.* 없음)·product.view 만 받은 역할. */
	static TestHttp admin;

	static TestHttp operator;

	static TestHttp editor;

	static TestHttp viewer;

	/** 권한 표의 한 행. call 은 자기 대상을 SQL 로 새로 심은 뒤 보낸다 — 두 주체가 돌려도 서로의 대상을 쓰지 않는다. */
	record Route(String name, boolean read, Call call) {
	}

	interface Call {
		HttpResponse<String> send(AuthFixture f, TestHttp http) throws Exception;
	}

	static final List<Route> ROUTES = List.of(new Route("목록", true, (f, http) -> http.get(LIST)),
			new Route("상세", true, (f, http) -> http.get(LIST + "/" + product(f, "p3a2-r" + SEQ.incrementAndGet(), 0, false))),
			new Route("만들기", false, (f, http) -> http.post(LIST, input("p3a2-r" + SEQ.incrementAndGet()))),
			new Route("고치기", false, (f, http) -> {
				String slug = "p3a2-r" + SEQ.incrementAndGet();
				return http.post(LIST + "/" + product(f, slug, 0, false), input(slug));
			}),
			new Route("지우기", false,
					(f, http) -> http.post(LIST + "/" + product(f, "p3a2-r" + SEQ.incrementAndGet(), 0, false) + "/delete", "")),
			new Route("옵션", false, (f, http) -> http
				.post(LIST + "/" + product(f, "p3a2-r" + SEQ.incrementAndGet(), 0, false) + "/options", "{\"options\":[]}")),
			new Route("조합", false, (f, http) -> {
				UUID p = product(f, "p3a2-r" + SEQ.incrementAndGet(), 0, false);
				String v = one(f, "SELECT id FROM product_variants WHERE product_id = ?", p);
				return http.post(LIST + "/" + p + "/variants",
						"{\"variants\":[{\"id\":\"" + v + "\",\"price_delta\":0,\"hidden\":false}]}");
			}),
			new Route("사진 올리기", false, (f, http) -> http.send("POST",
					LIST + "/" + product(f, "p3a2-r" + SEQ.incrementAndGet(), 0, false) + "/images", "image/png",
					ProductImagesApiTest.png(), false, true)),
			new Route("사진 지우기", false, (f, http) -> http.post(
					"/api/admin/shop/images/" + imageRow(f, product(f, "p3a2-r" + SEQ.incrementAndGet(), 0, false)) + "/delete", "")),
			new Route("관리 썸네일", true, (f, http) -> http.get("/api/admin/shop/images/"
					+ ProductImagesApiTest.photo(f, product(f, "p3a2-r" + SEQ.incrementAndGet(), 0, false)) + "/thumb")));

	/** 이름·값 짝. null 값은 JSON null 로 싣는다. */
	static String body(Object... kv) {
		Map<String, Object> m = new LinkedHashMap<>();
		for (int i = 0; i < kv.length; i += 2) {
			m.put((String) kv[i], kv[i + 1]);
		}
		return json.writeValueAsString(m);
	}

	/** 만들기·고치기 둘 다 받는 본문(숨김, 미분류). */
	static String input(String slug, Object... more) {
		Map<String, Object> m = new LinkedHashMap<>(Map.of("name", "시험 상품", "slug", slug, "base_price", 0,
				"is_visible", false, "category_ids", List.of()));
		for (int i = 0; i < more.length; i += 2) {
			m.put((String) more[i], more[i + 1]);
		}
		return json.writeValueAsString(m);
	}

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 질의 수를 세려고 pg_stat_statements 를 올린다(CategoriesApiTest 와 같다)
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		// 앱 연결의 잠금 대기에 상한을 둔다 — 잠금이 잘못되면 멈추지 않고 실패한다
		f.startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		f.sql("CREATE EXTENSION pg_stat_statements");
		// @AdminPermission 은 admin.access 와 그 권한을 함께 요구한다
		f.sql("INSERT INTO roles (key, name) VALUES ('p3a2_viewer', '시험')");
		f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
				+ "WHERE r.key = 'p3a2_viewer' AND p.key IN ('admin.access', 'product.view')");
		admin = login("admin");
		operator = login("operator");
		editor = login("editor");
		viewer = login("p3a2_viewer");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	/** CASCADE 가 연결·옵션·조합·사진 행을 함께 지운다. */
	@AfterEach
	void clear() throws SQLException {
		f.sql("TRUNCATE products, categories CASCADE");
	}

	static TestHttp login(String role) throws Exception {
		String email = "p3a2-" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, role);
		return f.loginAs(email);
	}

	static String one(String sql, Object... params) throws SQLException {
		return one(f, sql, params);
	}

	/** 그 fixture 의 DB 에서 첫 행 첫 칸. 같은 패키지의 다른 시험 클래스가 자기 fixture 로 도우미를 쓴다. */
	public static String one(AuthFixture f, String sql, Object... params) throws SQLException {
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

	/** SQL 로 상품과 {} 조합(재고 0·차액 0·판매 중)을 넣는다. created_at 은 넣는 순서대로 는다. */
	public static UUID product(AuthFixture f, String slug, int basePrice, boolean visible) throws SQLException {
		UUID id = UUID.fromString(one(f, "INSERT INTO products (slug, name, base_price, is_visible, created_at) "
				+ "VALUES (?, '시험 상품', ?, ?, clock_timestamp()) RETURNING id", slug, basePrice, visible));
		f.sql("INSERT INTO product_variants (product_id, option_values, created_at) VALUES (?, '{}', clock_timestamp())", id);
		return id;
	}

	public static UUID variant(AuthFixture f, UUID product, String optionValuesJson, int stock, int priceDelta, boolean visible)
			throws SQLException {
		return UUID.fromString(one(f, "INSERT INTO product_variants (product_id, option_values, stock, price_delta, is_visible, "
				+ "created_at) VALUES (?, ?::jsonb, ?, ?, ?, clock_timestamp()) RETURNING id", product, optionValuesJson, stock,
				priceDelta, visible));
	}

	/** 행만 넣는다(파일 없음). */
	public static UUID imageRow(AuthFixture f, UUID product) throws SQLException {
		UUID id = UUID.randomUUID();
		f.sql("INSERT INTO product_images (id, product_id, stored_path, mime_type, width, height, byte_size, created_at) "
				+ "VALUES (?, ?, ?, 'image/png', 4, 3, 1, clock_timestamp())", id, product, "products/2026/12/" + id);
		return id;
	}

	/** 앱이 보낸 질의 중 like 에 맞는 것의 수(CategoriesApiTest.reads 와 같다). */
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

	static JsonNode ok(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return json.readTree(r.body());
	}

	static void fieldError(HttpResponse<String> r, String field) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
		assertThat(json.readTree(r.body()).at("/errors/" + field).isString()).as(r.body()).isTrue();
	}

	static void refused(HttpResponse<String> r, int status, String detail) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
		assertThat(r.headers().firstValue("Content-Type")).hasValue("application/problem+json");
		assertThat(json.readTree(r.body()).get("detail").asString()).isEqualTo(detail);
	}

	static List<String> texts(JsonNode items, String field) {
		List<String> out = new ArrayList<>();
		items.forEach(i -> out.add(i.get(field).asString()));
		return out;
	}

	static JsonNode row(JsonNode items, UUID id) {
		for (JsonNode i : items) {
			if (i.get("id").asString().equals(id.toString())) {
				return i;
			}
		}
		throw new AssertionError("목록에 없다: " + id);
	}

	@Test
	void P3A2_7_권한_표() throws Exception {
		for (Route r : ROUTES) {
			assertThat(r.call().send(f, f.http()).statusCode()).as(r.name() + " 익명").isEqualTo(401);
			assertThat(r.call().send(f, editor).statusCode()).as(r.name() + " editor").isEqualTo(403);
			assertThat(r.call().send(f, viewer).statusCode()).as(r.name() + " viewer").isEqualTo(r.read() ? 200 : 403);
			assertThat(r.call().send(f, operator).statusCode()).as(r.name() + " operator").isBetween(200, 299);
			assertThat(r.call().send(f, admin).statusCode()).as(r.name() + " admin").isBetween(200, 299);
		}
	}

	@Test
	void P3A2_5_q_는_이름과_주소의_부분_일치이고_퍼센트와_밑줄은_글자다() throws Exception {
		f.sql("UPDATE products SET name = '50%_할인' WHERE id = ?", product(f, "p3a2-q-one", 0, false));
		f.sql("UPDATE products SET name = '500 할인' WHERE id = ?", product(f, "p3a2-q-two", 0, false));
		assertThat(texts(ok(admin.get(LIST + "?q=%25_")).get("items"), "name")).containsExactly("50%_할인");
		assertThat(texts(ok(admin.get(LIST + "?q=Q-TWO")).get("items"), "name")).containsExactly("500 할인");
		assertThat(texts(ok(admin.get(LIST + "?q=%20%20")).get("items"), "name")).containsExactly("500 할인", "50%_할인");
	}

	@Test
	void P3A2_5_q_와_page_의_422() throws Exception {
		fieldError(admin.get(LIST + "?page=0"), "page");
		fieldError(admin.get(LIST + "?q=" + "a".repeat(201)), "q");
		fieldError(admin.get(LIST + "?q=a%00"), "q");
		assertThat(admin.get(LIST + "?page=x").statusCode()).isEqualTo(400);
		ok(admin.get(LIST + "?q=" + URLEncoder.encode("가".repeat(200), StandardCharsets.UTF_8)));
	}

	@Test
	void P3A2_5_visible_거르기와_51번째_상품의_has_next_와_2쪽() throws Exception {
		f.sql("INSERT INTO products (slug, name, base_price, is_visible, created_at) SELECT 'p3a2-l' || g, '시험 상품', 0, "
				+ "g % 2 = 0, now() - g * interval '1 second' FROM generate_series(1, 51) g");
		JsonNode first = ok(admin.get(LIST));
		assertThat(first.get("items")).hasSize(50);
		assertThat(first.get("items").get(0).get("slug").asString()).isEqualTo("p3a2-l1");
		assertThat(first.get("items").get(49).get("slug").asString()).isEqualTo("p3a2-l50");
		assertThat(first.get("has_next").asBoolean()).isTrue();
		assertThat(first.get("page").asInt()).isEqualTo(1);
		assertThat(first.get("page_size").asInt()).isEqualTo(50);
		JsonNode second = ok(admin.get(LIST + "?page=2"));
		assertThat(texts(second.get("items"), "slug")).containsExactly("p3a2-l51");
		assertThat(second.get("has_next").asBoolean()).isFalse();
		JsonNode shown = ok(admin.get(LIST + "?visible=true"));
		assertThat(shown.get("items")).hasSize(25).allSatisfy(i -> assertThat(i.get("is_visible").asBoolean()).isTrue());
		assertThat(shown.get("has_next").asBoolean()).isFalse();
		JsonNode hidden = ok(admin.get(LIST + "?visible=false"));
		assertThat(hidden.get("items")).hasSize(26).allSatisfy(i -> assertThat(i.get("is_visible").asBoolean()).isFalse());
	}

	@Test
	void P3A2_5_대표_사진은_첫_장이고_판매_중_조합_수와_재고_합은_판매_중지를_뺀다() throws Exception {
		UUID p = product(f, "p3a2-img", 1200, true);
		f.sql("UPDATE product_variants SET stock = 3 WHERE product_id = ?", p);
		variant(f, p, "{\"색상\": \"빨강\"}", 4, 0, true);
		variant(f, p, "{\"색상\": \"파랑\"}", 9, 0, false);
		UUID firstImage = imageRow(f, p);
		imageRow(f, p);
		UUID bare = product(f, "p3a2-bare", 0, false);
		JsonNode items = ok(admin.get(LIST)).get("items");
		JsonNode row = row(items, p);
		assertThat(row.get("image_id").asString()).isEqualTo(firstImage.toString());
		assertThat(row.get("variant_count").asInt()).isEqualTo(2);
		assertThat(row.get("stock_total").asLong()).isEqualTo(7);
		assertThat(row.get("base_price").asInt()).isEqualTo(1200);
		assertThat(row.get("is_visible").asBoolean()).isTrue();
		assertThat(row.get("name").asString()).isEqualTo("시험 상품");
		JsonNode none = row(items, bare);
		assertThat(none.get("image_id").isNull()).isTrue();
		assertThat(none.get("variant_count").asInt()).isEqualTo(1);
		assertThat(none.get("stock_total").asLong()).isZero();
	}

	@Test
	void P3A2_5_목록은_질의_하나이고_상품_조합_사진_수와_무관하다() throws Exception {
		product(f, "p3a2-n0", 0, false);
		long before = reads("%FROM products p%");
		ok(admin.get(LIST));
		long one = reads("%FROM products p%") - before;
		f.sql("INSERT INTO products (slug, name, base_price) SELECT 'p3a2-n' || g, '시험 상품', 0 FROM generate_series(1, 29) g");
		f.sql("INSERT INTO product_variants (product_id, option_values) SELECT id, v FROM products, "
				+ "(VALUES ('{}'::jsonb), ('{\"색상\": \"빨강\"}'::jsonb)) o(v) WHERE slug <> 'p3a2-n0'");
		f.sql("INSERT INTO product_images (id, product_id, stored_path, mime_type, width, height, byte_size) "
				+ "SELECT u, id, 'products/2026/12/' || u, 'image/png', 4, 3, 1 FROM (SELECT gen_random_uuid() u, id FROM products) s");
		before = reads("%FROM products p%");
		assertThat(ok(admin.get(LIST)).get("items")).hasSize(30);
		long thirty = reads("%FROM products p%") - before;
		assertThat(one).isEqualTo(1);
		assertThat(thirty).isEqualTo(one);
	}

	static final List<String> DETAIL_QUERIES = List.of("%FROM products WHERE id%", "%FROM product_categories WHERE%",
			"%FROM product_options WHERE%", "%FROM product_variants WHERE%", "%FROM product_images WHERE%",
			"%FROM categories ORDER BY%");

	static Map<String, Long> detailReads(TestHttp http, UUID id) throws Exception {
		Map<String, Long> before = new HashMap<>();
		for (String q : DETAIL_QUERIES) {
			before.put(q, reads(q));
		}
		ok(http.get(LIST + "/" + id));
		Map<String, Long> delta = new HashMap<>();
		for (String q : DETAIL_QUERIES) {
			delta.put(q, reads(q) - before.get(q));
		}
		return delta;
	}

	@Test
	void P3A2_5_상세는_질의_여섯이고_categories_는_카테고리_목록과_같은_칸과_차례다() throws Exception {
		f.sql("INSERT INTO categories (name, slug, sort_order) VALUES ('나중', 'p3a2-c2', 2), ('먼저', 'p3a2-c1', 1)");
		f.sql("INSERT INTO categories (name, slug, parent_id) SELECT '하위', 'p3a2-c3', id FROM categories WHERE slug = 'p3a2-c1'");
		UUID p = product(f, "p3a2-six", 0, false);
		Map<String, Long> one = detailReads(admin, p);
		assertThat(one.values()).containsOnly(1L);
		assertThat(one).hasSize(6);
		for (int i = 0; i < 29; i++) {
			variant(f, p, "{\"n\": \"" + i + "\"}", 0, 0, true);
		}
		imageRow(f, p);
		assertThat(detailReads(admin, p)).isEqualTo(one);

		JsonNode categories = ok(admin.get("/api/admin/shop/categories")).get("items");
		assertThat(categories).hasSize(3);
		assertThat(ok(admin.get(LIST + "/" + p)).get("categories")).isEqualTo(categories);
		assertThat(ok(viewer.get(LIST + "/" + p)).get("categories")).isEqualTo(categories);
		assertThat(viewer.get("/api/admin/shop/categories").statusCode()).isEqualTo(403);
	}

	@Test
	void P3A2_5_상세의_in_options_는_지금_옵션의_곱에_드는지다() throws Exception {
		UUID p = product(f, "p3a2-in", 1500, true);
		f.sql("UPDATE products SET description = ? WHERE id = ?", "설명\n둘째 줄", p);
		f.sql("UPDATE product_variants SET sku = 'SKU-T1', barcode = '880-T1', stock = 2, price_delta = -100 WHERE product_id = ?", p);
		f.sql("INSERT INTO product_options (product_id, name, values) VALUES (?, '색상', '[\"빨강\"]')", p);
		UUID red = variant(f, p, "{\"색상\": \"빨강\"}", 5, 300, true);
		UUID blue = variant(f, p, "{\"색상\": \"파랑\"}", 0, 0, false);
		UUID c = UUID.fromString(one("INSERT INTO categories (name, slug) VALUES ('시험', 'p3a2-cat') RETURNING id"));
		f.sql("INSERT INTO product_categories (product_id, category_id) VALUES (?, ?)", p, c);
		UUID image = imageRow(f, p);
		JsonNode d = ok(viewer.get(LIST + "/" + p));
		assertThat(d.get("id").asString()).isEqualTo(p.toString());
		assertThat(d.get("name").asString()).isEqualTo("시험 상품");
		assertThat(d.get("slug").asString()).isEqualTo("p3a2-in");
		assertThat(d.get("description").asString()).isEqualTo("설명\n둘째 줄");
		assertThat(d.get("base_price").asInt()).isEqualTo(1500);
		assertThat(d.get("is_visible").asBoolean()).isTrue();
		assertThat(d.get("category_ids")).hasSize(1);
		assertThat(d.get("category_ids").get(0).asString()).isEqualTo(c.toString());
		assertThat(d.at("/options/0/name").asString()).isEqualTo("색상");
		assertThat(d.at("/options/0/values/0").asString()).isEqualTo("빨강");
		JsonNode variants = d.get("variants");
		assertThat(texts(variants, "id")).containsExactly(variants.get(0).get("id").asString(), red.toString(), blue.toString());
		assertThat(variants.get(0).get("option_values").isEmpty()).isTrue();
		assertThat(variants.get(0).get("in_options").asBoolean()).isFalse();
		assertThat(variants.get(0).get("sku").asString()).isEqualTo("SKU-T1");
		assertThat(variants.get(0).get("barcode").asString()).isEqualTo("880-T1");
		assertThat(variants.get(0).get("stock").asInt()).isEqualTo(2);
		assertThat(variants.get(0).get("price_delta").asInt()).isEqualTo(-100);
		assertThat(variants.get(1).at("/option_values/색상").asString()).isEqualTo("빨강");
		assertThat(variants.get(1).get("in_options").asBoolean()).isTrue();
		assertThat(variants.get(1).get("sku").isNull()).isTrue();
		assertThat(variants.get(2).get("in_options").asBoolean()).isFalse();
		assertThat(variants.get(2).get("is_visible").asBoolean()).isFalse();
		assertThat(d.at("/images/0/id").asString()).isEqualTo(image.toString());
		assertThat(d.at("/images/0/width").asInt()).isEqualTo(4);
		assertThat(d.at("/images/0/height").asInt()).isEqualTo(3);
	}

	@Test
	void P3A2_5_없는_id_와_UUID_가_아닌_경로는_404() throws Exception {
		refused(admin.get(LIST + "/" + UUID.randomUUID()), 404, NOT_FOUND);
		assertThat(admin.get(LIST + "/abc").statusCode()).isEqualTo(404);
	}

	static UUID created(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
		return UUID.fromString(json.readTree(r.body()).get("id").asString());
	}

	static void noContent(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
	}

	static void fieldError(HttpResponse<String> r, String field, String message) {
		fieldError(r, field);
		assertThat(json.readTree(r.body()).at("/errors/" + field).asString()).isEqualTo(message);
	}

	static HttpResponse<String> update(TestHttp http, UUID id, String body) throws Exception {
		return http.post(LIST + "/" + id, body);
	}

	static long count(String sql, Object... params) throws SQLException {
		return Long.parseLong(one(sql, params));
	}

	static UUID category(String slug) throws SQLException {
		return UUID.fromString(one("INSERT INTO categories (name, slug) VALUES ('시험', ?) RETURNING id", slug));
	}

	static List<String> links(UUID product) throws SQLException {
		List<String> out = new ArrayList<>();
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT category_id FROM product_categories WHERE product_id = ? "
						+ "ORDER BY category_id")) {
			s.setObject(1, product);
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					out.add(r.getString(1));
				}
			}
		}
		return out;
	}

	static List<String> sorted(UUID... ids) {
		return java.util.Arrays.stream(ids).map(UUID::toString).sorted().toList();
	}

	/** 그 대상의 작업 로그 `action|target_type|summary`, 남긴 순서. */
	static List<String> logs(UUID target) throws SQLException {
		List<String> out = new ArrayList<>();
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT action || '|' || target_type || '|' || summary "
						+ "FROM operation_logs WHERE target_id = ? ORDER BY created_at, id")) {
			s.setString(1, target.toString());
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					out.add(r.getString(1));
				}
			}
		}
		return out;
	}

	static long productLogs() throws SQLException {
		return count("SELECT count(*) FROM operation_logs WHERE action LIKE 'product.%'");
	}

	@Test
	void P3A2_2_칸_검사는_422_이고_행이_없다() throws Exception {
		UUID target = product(f, "p3a2-target", 0, false);
		long before = count("SELECT count(*) FROM products");
		for (String name : List.of("", "가".repeat(201))) {
			fieldError(admin.post(LIST, input("p3a2-ok", "name", name)), "name");
			fieldError(update(admin, target, input("p3a2-target", "name", name)), "name");
		}
		for (String slug : List.of("Abc", "-a", "admin")) {
			fieldError(admin.post(LIST, input(slug)), "slug");
			fieldError(update(admin, target, input(slug)), "slug");
		}
		for (String d : List.of("a".repeat(20_001), "a\u0000", "a\u0001")) {
			fieldError(admin.post(LIST, input("p3a2-ok", "description", d)), "description");
			fieldError(update(admin, target, input("p3a2-target", "description", d)), "description");
		}
		// 짝 잃은 대리 문자는 JSON 이스케이프로만 실어 보낼 수 있다(UTF-8 로 바꾸면 ? 가 된다)
		fieldError(admin.post(LIST, input("p3a2-ok", "description", "aLONE").replace("LONE", "\\ud800")), "description");
		assertThat(count("SELECT count(*) FROM products")).isEqualTo(before);
		assertThat(one("SELECT name || '|' || description FROM products WHERE id = ?", target)).isEqualTo("시험 상품|");
		noContent(update(admin, target, input("p3a2-target", "description", "가".repeat(20_000))));
	}

	@Test
	void P3A2_2_설명의_줄바꿈과_탭은_저장된다() throws Exception {
		UUID id = created(admin.post(LIST, input("p3a2-nl", "description", "첫 줄\n\t둘째 줄\r\n")));
		assertThat(one("SELECT description FROM products WHERE id = ?", id)).isEqualTo("첫 줄\n\t둘째 줄\r\n");
	}

	@Test
	void P3A2_2_같은_주소는_409_이고_동시에_만들면_하나만_201() throws Exception {
		product(f, "p3a2-dup", 0, false);
		UUID other = product(f, "p3a2-other", 0, false);
		refused(admin.post(LIST, input("p3a2-dup")), 409, "이미 사용 중인 주소입니다");
		refused(update(admin, other, input("p3a2-dup")), 409, "이미 사용 중인 주소입니다");
		String race = input("p3a2-race");
		List<CompletableFuture<HttpResponse<String>>> sent = List.of(admin.postAsync(LIST, race, Duration.ofSeconds(60)),
				admin.postAsync(LIST, race, Duration.ofSeconds(60)));
		List<Integer> codes = new ArrayList<>();
		for (CompletableFuture<HttpResponse<String>> r : sent) {
			codes.add(r.get(60, TimeUnit.SECONDS).statusCode());
		}
		codes.sort(null);
		assertThat(codes).containsExactly(201, 409);
		assertThat(count("SELECT count(*) FROM products WHERE slug = 'p3a2-race'")).isEqualTo(1);
	}

	@Test
	void P3A2_2_만들기_본문의_is_visible_과_id_는_무시되고_새_상품은_숨김이며_빈_조합_하나() throws Exception {
		UUID sent = UUID.randomUUID();
		UUID id = created(admin.post(LIST, input("p3a2-new", "is_visible", true, "id", sent, "base_price", 1200)));
		assertThat(id).isNotEqualTo(sent);
		assertThat(one("SELECT is_visible || '|' || base_price FROM products WHERE id = ?", id)).isEqualTo("false|1200");
		assertThat(one("SELECT string_agg(option_values::text || '|' || stock || '|' || price_delta || '|' || is_visible, ',') "
				+ "FROM product_variants WHERE product_id = ?", id)).isEqualTo("{}|0|0|true");
	}

	@Test
	void P3A2_3_기본가_경계와_정수() throws Exception {
		UUID zero = created(admin.post(LIST, input("p3a2-zero", "base_price", 0)));
		UUID top = created(admin.post(LIST, input("p3a2-top", "base_price", 2_000_000_000)));
		assertThat(one("SELECT base_price FROM products WHERE id = ?", top)).isEqualTo("2000000000");
		for (Object bad : List.of(-1, new BigDecimal("1.5"), 2_000_000_001, new BigDecimal("1E+400"))) {
			fieldError(admin.post(LIST, input("p3a2-bad", "base_price", bad)), "base_price");
		}
		fieldError(admin.post(LIST, input("p3a2-bad", "base_price", null)), "base_price", "필수입니다");
		for (Object bad : List.of(-1, new BigDecimal("1.5"))) {
			fieldError(update(admin, zero, input("p3a2-zero", "base_price", bad)), "base_price");
		}
		assertThat(count("SELECT count(*) FROM products WHERE slug = 'p3a2-bad'")).isZero();
		assertThat(one("SELECT base_price FROM products WHERE id = ?", zero)).isEqualTo("0");
		// R-1: 값이 정수인 숫자 꼴과 JSON 문자열의 실제 동작(Jackson 3 기본값)
		String raw = "{\"name\":\"시험 상품\",\"slug\":\"%s\",\"base_price\":%s,\"category_ids\":[]}";
		UUID dotZero = created(admin.post(LIST, raw.formatted("p3a2-r1a", "1000.0")));
		UUID exp = created(admin.post(LIST, raw.formatted("p3a2-r1b", "1e3")));
		HttpResponse<String> text = admin.post(LIST, raw.formatted("p3a2-r1c", "\"1000\""));
		assertThat(one("SELECT base_price FROM products WHERE id = ?", dotZero)).isEqualTo("1000");
		assertThat(one("SELECT base_price FROM products WHERE id = ?", exp)).isEqualTo("1000");
		assertThat(text.statusCode()).as(text.body()).isEqualTo(201);
	}

	@Test
	void P3A2_3_단가_불변식은_판매_중_조합만_보고_DB_가_그대로다() throws Exception {
		UUID p = product(f, "p3a2-unit", 1000, false);
		f.sql("UPDATE product_variants SET price_delta = -500 WHERE product_id = ?", p);
		fieldError(update(admin, p, input("p3a2-unit", "base_price", 400)), "base_price", UNIT);
		assertThat(one("SELECT base_price FROM products WHERE id = ?", p)).isEqualTo("1000");
		noContent(update(admin, p, input("p3a2-unit", "base_price", 500)));
		f.sql("UPDATE product_variants SET is_visible = false WHERE product_id = ?", p);
		noContent(update(admin, p, input("p3a2-unit", "base_price", 400)));
		assertThat(one("SELECT base_price FROM products WHERE id = ?", p)).isEqualTo("400");

		UUID q = product(f, "p3a2-cap", 1000, false);
		f.sql("UPDATE product_variants SET price_delta = 1000 WHERE product_id = ?", q);
		fieldError(update(admin, q, input("p3a2-cap", "base_price", 1_999_999_001)), "base_price", UNIT);
		assertThat(one("SELECT base_price FROM products WHERE id = ?", q)).isEqualTo("1000");
		noContent(update(admin, q, input("p3a2-cap", "base_price", 1_999_999_000)));
	}

	@Test
	void P3A2_4_카테고리_집합을_통째로_바꾸고_없는_카테고리면_422_이고_다른_칸도_그대로() throws Exception {
		UUID a = category("p3a2-ca");
		UUID b = category("p3a2-cb");
		UUID c = category("p3a2-cc");
		UUID p = created(admin.post(LIST, input("p3a2-set", "category_ids", List.of(a, b))));
		assertThat(links(p)).isEqualTo(sorted(a, b));
		noContent(update(admin, p, input("p3a2-set", "category_ids", List.of(b, c))));
		assertThat(links(p)).isEqualTo(sorted(b, c));
		noContent(update(admin, p, input("p3a2-set", "category_ids", List.of())));
		assertThat(links(p)).isEmpty();
		noContent(update(admin, p, input("p3a2-set", "category_ids", List.of(a))));
		fieldError(update(admin, p, input("p3a2-set", "name", "바뀜", "base_price", 5000, "category_ids", List.of(b, UUID.randomUUID()))),
				"category_ids", "없는 카테고리입니다");
		assertThat(one("SELECT name || '|' || base_price FROM products WHERE id = ?", p)).isEqualTo("시험 상품|0");
		assertThat(links(p)).isEqualTo(sorted(a));
		long before = count("SELECT count(*) FROM products");
		fieldError(admin.post(LIST, input("p3a2-ghost", "category_ids", List.of(UUID.randomUUID()))), "category_ids",
				"없는 카테고리입니다");
		assertThat(count("SELECT count(*) FROM products")).isEqualTo(before);
	}

	@Test
	void P3A2_4_category_ids_가_빠지면_422_필수() throws Exception {
		UUID p = product(f, "p3a2-req", 0, false);
		String missing = "{\"name\":\"시험 상품\",\"slug\":\"%s\",\"base_price\":0}";
		fieldError(admin.post(LIST, missing.formatted("p3a2-req2")), "category_ids", "필수입니다");
		fieldError(update(admin, p, missing.formatted("p3a2-req")), "category_ids", "필수입니다");
	}

	@Test
	void 같은_카테고리_id_가_두_번이면_한_행이다() throws Exception {
		UUID a = category("p3a2-twice-a");
		UUID b = category("p3a2-twice-b");
		UUID p = created(admin.post(LIST, input("p3a2-twice", "category_ids", List.of(a, a))));
		assertThat(links(p)).isEqualTo(sorted(a));
		noContent(update(admin, p, input("p3a2-twice", "category_ids", List.of(a, b, a))));
		assertThat(links(p)).isEqualTo(sorted(a, b));
	}

	@Test
	void P3A2_4_연결된_카테고리를_지우면_409_이고_두_행이_그대로() throws Exception {
		UUID c = category("p3a2-held");
		UUID p = created(admin.post(LIST, input("p3a2-held", "category_ids", List.of(c))));
		refused(admin.post("/api/admin/shop/categories/" + c + "/delete", ""), 409,
				"상품이나 하위 카테고리가 있는 카테고리는 삭제할 수 없습니다");
		assertThat(count("SELECT count(*) FROM categories WHERE id = ?", c)).isEqualTo(1);
		assertThat(links(p)).isEqualTo(sorted(c));
	}

	/**
	 * 그대로인 연결 행은 건드리지 않는다(A2-5): 원시 연결이 (P, C) 를 FOR UPDATE 로 쥔 동안에도 상품 저장은 기다리지 않는다
	 * (ON CONFLICT DO NOTHING 이 잠긴 행을 기다리지 않는다 — 스펙 13절을 여기서 고정한다). 카테고리 지우기는 그 행의 RESTRICT 검사에서 기다린다.
	 */
	@Test
	@Timeout(60)
	void P3A2_4_그대로인_연결은_잠금을_기다리지_않고_카테고리_지우기는_놓은_뒤_409() throws Exception {
		UUID c = category("p3a2-race-c");
		UUID d = category("p3a2-race-d");
		UUID p = created(admin.post(LIST, input("p3a2-race-p", "category_ids", List.of(c))));
		CompletableFuture<HttpResponse<String>> deleting;
		try (Connection raw = f.db()) {
			raw.setAutoCommit(false);
			try (PreparedStatement s = raw.prepareStatement(
					"SELECT 1 FROM product_categories WHERE product_id = ? AND category_id = ? FOR UPDATE")) {
				s.setObject(1, p);
				s.setObject(2, c);
				s.executeQuery().close();
			}
			HttpResponse<String> saved = admin
				.postAsync(LIST + "/" + p, input("p3a2-race-p", "category_ids", List.of(c, d)), Duration.ofSeconds(5))
				.get(10, TimeUnit.SECONDS);
			noContent(saved);
			deleting = admin.postAsync("/api/admin/shop/categories/" + c + "/delete", "", Duration.ofSeconds(30));
			f.awaitLockWaiters(1);
			raw.commit();
		}
		refused(deleting.get(30, TimeUnit.SECONDS), 409, "상품이나 하위 카테고리가 있는 카테고리는 삭제할 수 없습니다");
		assertThat(links(p)).isEqualTo(sorted(c, d));
	}

	@Test
	void P3A2_6_지우면_옵션_조합_연결_사진_행이_사라지고_없는_id_는_404() throws Exception {
		UUID c = category("p3a2-del-c");
		UUID p = product(f, "p3a2-del", 0, false);
		f.sql("INSERT INTO product_options (product_id, name, values) VALUES (?, '색상', '[\"빨강\"]')", p);
		variant(f, p, "{\"색상\": \"빨강\"}", 3, 0, true);
		f.sql("INSERT INTO product_categories (product_id, category_id) VALUES (?, ?)", p, c);
		imageRow(f, p);
		UUID kept = product(f, "p3a2-kept", 0, false);
		noContent(admin.post(LIST + "/" + p + "/delete", ""));
		assertThat(count("SELECT (SELECT count(*) FROM products WHERE id = ?) + (SELECT count(*) FROM product_options WHERE product_id = ?) "
				+ "+ (SELECT count(*) FROM product_variants WHERE product_id = ?) + (SELECT count(*) FROM product_categories WHERE product_id = ?) "
				+ "+ (SELECT count(*) FROM product_images WHERE product_id = ?)", p, p, p, p, p)).isZero();
		assertThat(count("SELECT count(*) FROM categories WHERE id = ?", c)).isEqualTo(1);
		assertThat(count("SELECT count(*) FROM product_variants WHERE product_id = ?", kept)).isEqualTo(1);
		refused(admin.post(LIST + "/" + p + "/delete", ""), 404, NOT_FOUND);
		refused(update(admin, UUID.randomUUID(), input("p3a2-none")), 404, NOT_FOUND);
		assertThat(admin.post(LIST + "/abc/delete", "").statusCode()).isEqualTo(404);
		assertThat(admin.post(LIST + "/abc", input("p3a2-none")).statusCode()).isEqualTo(404);
	}

	/** 3-C 스펙 C-4, P3C-16: 주문된 상품·조합은 RESTRICT 23001 이고 409 다(전엔 500). 사진·조합이 그대로이고 기록이 없다. */
	@Test
	void P3C_16_주문된_상품_지우기는_409_이고_상품_조합_사진이_그대로() throws Exception {
		UUID p = product(f, "p3c-ordered", 1000, true);
		UUID v = variant(f, p, "{\"색상\": \"빨강\"}", 3, 0, true);
		imageRow(f, p);
		UUID o = UUID.fromString(one("INSERT INTO orders (order_no, user_id, status, subtotal_amount, discount_amount, shipping_fee, "
				+ "total_amount, orderer_email, orderer_phone, receiver_name, receiver_phone, postcode, address1, address2, delivery_memo) "
				+ "VALUES ('P3C-DEL1', NULL, 'payment_pending', 1000, 0, 0, 1000, 'ordered@ondolith.test', '01000000000', '시험 손님', "
				+ "'01000000000', '01234', '시험시 시험로 1', '', '') RETURNING id"));
		f.sql("INSERT INTO order_items (order_id, product_id, variant_id, product_name, option_label, unit_price, quantity, "
				+ "discount_amount) VALUES (?, ?, ?, '시험 상품', '빨강', 1000, 1, 0)", o, p, v);
		refused(admin.post(LIST + "/" + p + "/delete", ""), 409, "주문된 상품은 지울 수 없습니다. 숨기세요");
		assertThat(one("SELECT (SELECT count(*) FROM products WHERE id = ?) || '|' || (SELECT count(*) FROM product_variants "
				+ "WHERE product_id = ?) || '|' || (SELECT count(*) FROM product_images WHERE product_id = ?)", p, p, p)).isEqualTo("1|2|1");
		assertThat(logs(p)).isEmpty();
	}

	/**
	 * 3-H2 Review Focus 4·P3H2-1(a): 교환이 가리키는 조합(returns_new_variant_fkey)의 상품도 주문 품목의 RESTRICT(order_items_product_fkey)가
	 * 먼저 와 409 다 — 500 이 아니다. 상품·조합이 그대로다.
	 */
	@Test
	void P3H2_1_교환이_가리키는_조합의_상품_지우기는_409() throws Exception {
		RefundFixture.Placed o = RefundFixture.placed(f, "delivered", null, false, 0, new RefundFixture.Line(1000, 1, 0));
		UUID item = o.items().get(0);
		UUID v = RefundFixture.variant(f, item, 0, 1);
		RefundFixture.exchangeRow(f, o.orderId(), "requested", item, 1, v, 0);
		UUID p = UUID.fromString(one("SELECT product_id FROM order_items WHERE id = ?", item));
		refused(admin.post(LIST + "/" + p + "/delete", ""), 409, ProductsController.ORDERED);
		assertThat(one("SELECT (SELECT count(*) FROM products WHERE id = ?) || '|' || (SELECT count(*) FROM product_variants "
				+ "WHERE product_id = ?) || '|' || (SELECT count(*) FROM returns WHERE new_variant_id = ?)", p, p, v)).isEqualTo("1|2|1");
		assertThat(logs(p)).isEmpty();
	}

	@Test
	void P3A2_7_성공마다_6절의_행이_남고_거절은_행이_없다() throws Exception {
		UUID id = created(operator.post(LIST, input("p3a2-log", "base_price", 3000)));
		noContent(update(operator, id, input("p3a2-log", "name", "새 이름", "base_price", 3000)));
		long before = productLogs();
		fieldError(operator.post(LIST, input("p3a2-log2", "name", "")), "name");
		refused(operator.post(LIST, input("p3a2-log")), 409, "이미 사용 중인 주소입니다");
		refused(update(operator, UUID.randomUUID(), input("p3a2-none")), 404, NOT_FOUND);
		refused(operator.post(LIST + "/" + UUID.randomUUID() + "/delete", ""), 404, NOT_FOUND);
		fieldError(update(operator, id, input("p3a2-log", "category_ids", List.of(UUID.randomUUID()))), "category_ids");
		assertThat(productLogs()).isEqualTo(before);
		noContent(operator.post(LIST + "/" + id + "/delete", ""));
		assertThat(logs(id)).containsExactly("product.create|product|p3a2-log base_price=3000",
				"product.update|product|p3a2-log name", "product.delete|product|p3a2-log");
	}

	@Test
	void P3A2_12_기본가를_바꾸면_요약에_옛값과_새값이_있고_설명_글은_없다() throws Exception {
		UUID c = category("p3a2-sum-c");
		UUID id = created(admin.post(LIST, input("p3a2-sum", "base_price", 1000, "description", "숨길 설명 글자")));
		String changed = input("p3a2-sum", "base_price", 1200, "description", "다른 설명 글자");
		noContent(update(admin, id, changed));
		long before = productLogs();
		noContent(update(admin, id, changed));
		assertThat(productLogs()).isEqualTo(before);
		noContent(update(admin, id, input("p3a2-sum2", "name", "새 이름", "base_price", 1200, "description", "다른 설명 글자",
				"is_visible", true, "category_ids", List.of(c))));
		assertThat(logs(id)).containsExactly("product.create|product|p3a2-sum base_price=1000",
				"product.update|product|p3a2-sum description,base_price=1000→1200",
				"product.update|product|p3a2-sum2 name,slug,is_visible,categories");
		assertThat(count("SELECT count(*) FROM operation_logs WHERE summary LIKE '%설명 글자%' OR target_id LIKE '%설명%'")).isZero();
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void P3A2_12_product_update_기록이_실패하면_500_이고_기본가가_그대로이며_출력에_이메일이_없다(CapturedOutput out) throws Exception {
		String email = "p3a2-trigger@ondolith.test";
		f.user(email, "operator");
		TestHttp http = f.loginAs(email);
		UUID id = created(http.post(LIST, input("p3a2-fail", "base_price", 1000)));
		f.sql("CREATE FUNCTION p3a2_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION '%', NEW.actor_email; END $$");
		try {
			f.sql("CREATE TRIGGER p3a2_fail BEFORE INSERT ON operation_logs FOR EACH ROW WHEN (NEW.action = 'product.update') "
					+ "EXECUTE FUNCTION p3a2_fail()");
			HttpResponse<String> r = update(http, id, input("p3a2-fail", "base_price", 1200));
			assertThat(r.statusCode()).as(r.body()).isEqualTo(500);
			assertThat(r.body()).doesNotContain(email);
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS p3a2_fail ON operation_logs");
			f.sql("DROP FUNCTION IF EXISTS p3a2_fail()");
		}
		assertThat(one("SELECT base_price FROM products WHERE id = ?", id)).isEqualTo("1000");
		assertThat(out.getAll()).contains("작업 로그를 남기지 못했습니다: 동작=product.update SQLState=P0001");
		assertThat(out.getAll()).doesNotContain(email);
		noContent(update(http, id, input("p3a2-fail", "base_price", 1200)));
	}
}
