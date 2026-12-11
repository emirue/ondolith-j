package dev.ondolithj.commerce.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-501 목록·A-502 상세와 상품 쓰기(3-A2 스펙 2.1·3절, P3A2-2~7·12). shop 으로 띄운다.
 * 이 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다 — shop 컨텍스트의 CommerceModule 이 시험 클래스패스까지 스캔한다.
 */
class ProductsApiTest {

	static final String LIST = "/api/admin/shop/products";

	static final String NOT_FOUND = "상품을 찾을 수 없습니다";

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
			new Route("상세", true, (f, http) -> http.get(LIST + "/" + product(f, "p3a2-r" + SEQ.incrementAndGet(), 0, false))));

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
	static UUID product(AuthFixture f, String slug, int basePrice, boolean visible) throws SQLException {
		UUID id = UUID.fromString(one("INSERT INTO products (slug, name, base_price, is_visible, created_at) "
				+ "VALUES (?, '시험 상품', ?, ?, clock_timestamp()) RETURNING id", slug, basePrice, visible));
		f.sql("INSERT INTO product_variants (product_id, option_values, created_at) VALUES (?, '{}', clock_timestamp())", id);
		return id;
	}

	static UUID variant(AuthFixture f, UUID product, String optionValuesJson, int stock, int priceDelta, boolean visible)
			throws SQLException {
		return UUID.fromString(one("INSERT INTO product_variants (product_id, option_values, stock, price_delta, is_visible, "
				+ "created_at) VALUES (?, ?::jsonb, ?, ?, ?, clock_timestamp()) RETURNING id", product, optionValuesJson, stock,
				priceDelta, visible));
	}

	/** 행만 넣는다(파일 없음). */
	static UUID imageRow(AuthFixture f, UUID product) throws SQLException {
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
}
