package dev.ondolithj.commerce.catalog;

import static dev.ondolithj.commerce.catalog.ProductsApiTest.imageRow;
import static dev.ondolithj.commerce.catalog.ProductsApiTest.product;
import static dev.ondolithj.commerce.catalog.ProductsApiTest.variant;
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
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 공개 상품 목록·상세·카테고리(3-B 스펙 B-2~B-6, P3B-2~6). shop 으로 띄운다.
 * 이 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다 — shop 컨텍스트의 CommerceModule 이 시험 클래스패스까지 스캔한다.
 */
class StorefrontApiTest {

	static final String LIST = "/api/shop/products";

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 질의 수를 세려고 pg_stat_statements 를 올린다(ProductsApiTest 와 같다)
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		f.startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		f.sql("CREATE EXTENSION pg_stat_statements");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@AfterEach
	void clear() throws SQLException {
		f.sql("TRUNCATE products, categories CASCADE");
	}

	static String slug() {
		return "p3b-" + SEQ.incrementAndGet();
	}

	/** 공개 상품. {} 조합(판매 중)의 차액·재고를 준다. */
	static UUID sellable(String slug, int basePrice, int delta, int stock) throws SQLException {
		UUID p = product(f, slug, basePrice, true);
		f.sql("UPDATE product_variants SET price_delta = ?, stock = ? WHERE product_id = ?", delta, stock, p);
		return p;
	}

	static UUID category(String slug, UUID parent) throws SQLException {
		return UUID.fromString(ProductsApiTest.one(f, "INSERT INTO categories (name, slug, parent_id, created_at) "
				+ "VALUES ('시험 분류', ?, ?, clock_timestamp()) RETURNING id", slug, parent));
	}

	static void link(UUID product, UUID category) throws SQLException {
		f.sql("INSERT INTO product_categories (product_id, category_id) VALUES (?, ?)", product, category);
	}

	static JsonNode ok(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return json.readTree(r.body());
	}

	static List<String> slugs(JsonNode page) {
		List<String> out = new ArrayList<>();
		page.get("items").forEach(i -> out.add(i.get("slug").asString()));
		return out;
	}

	static JsonNode item(JsonNode page, String slug) {
		for (JsonNode i : page.get("items")) {
			if (i.get("slug").asString().equals(slug)) {
				return i;
			}
		}
		throw new AssertionError(slug + " 없음");
	}

	static String enc(String s) {
		return URLEncoder.encode(s, StandardCharsets.UTF_8);
	}

	static void fieldError(HttpResponse<String> r, String field, String message) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
		assertThat(json.readTree(r.body()).at("/errors/" + field).asString()).as(r.body()).isEqualTo(message);
	}

	/** 앱이 보낸 질의 중 like 에 맞는 것의 수(ProductsApiTest.reads 와 같다). */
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
	void P3B_2_숨긴_상품은_없고_가격_칸이_맞다() throws Exception {
		UUID p1 = sellable("p3b-a", 1000, 0, 5);
		variant(f, p1, "{\"k\": \"b\"}", 0, 500, true);
		variant(f, p1, "{\"k\": \"c\"}", 9, -500, false); // 판매 중지 — 최저가에 들지 않는다
		UUID first = imageRow(f, p1);
		imageRow(f, p1);
		UUID p2 = product(f, "p3b-b", 3000, true);
		f.sql("UPDATE product_variants SET is_visible = false WHERE product_id = ?", p2);
		sellable("p3b-zero", 700, 0, 0);
		product(f, "p3b-hidden", 100, false);

		JsonNode page = ok(f.http().get(LIST));
		assertThat(slugs(page)).containsExactlyInAnyOrder("p3b-a", "p3b-b", "p3b-zero");
		JsonNode a = item(page, "p3b-a");
		assertThat(a.get("id").asString()).isEqualTo(p1.toString());
		assertThat(a.get("name").asString()).isEqualTo("시험 상품");
		assertThat(a.get("price").asLong()).isEqualTo(1000);
		assertThat(a.get("price_varies").asBoolean()).isTrue();
		assertThat(a.get("sold_out").asBoolean()).isFalse();
		assertThat(a.get("image_id").asString()).isEqualTo(first.toString());
		JsonNode b = item(page, "p3b-b");
		assertThat(b.get("price").isNull()).isTrue();
		assertThat(b.get("price_varies").asBoolean()).isFalse();
		assertThat(b.get("sold_out").asBoolean()).isTrue();
		assertThat(b.get("image_id").isNull()).isTrue();
		JsonNode zero = item(page, "p3b-zero");
		assertThat(zero.get("price").asLong()).isEqualTo(700);
		assertThat(zero.get("price_varies").asBoolean()).isFalse();
		assertThat(zero.get("sold_out").asBoolean()).isTrue();
		assertThat(page.get("page").asInt()).isEqualTo(1);
		assertThat(page.get("has_next").asBoolean()).isFalse();
		assertThat(page.get("category").isNull()).isTrue();
	}

	@Test
	void P3B_2_정렬_넷의_차례와_값이_같으면_id() throws Exception {
		UUID a = sellable("p3b-sa", 3000, 0, 1);
		UUID b = sellable("p3b-sb", 1000, 0, 1);
		UUID c = sellable("p3b-sc", 500, 500, 1);
		UUID d = product(f, "p3b-sd", 0, true);
		f.sql("UPDATE product_variants SET is_visible = false WHERE product_id = ?", d); // 가격 null
		f.sql("UPDATE products SET created_at = (SELECT created_at FROM products WHERE id = ?) WHERE id = ?", c, b);
		f.sql("UPDATE products SET name = 'n-c' WHERE id = ?", a);
		f.sql("UPDATE products SET name = 'n-a' WHERE id IN (?, ?)", b, c);
		f.sql("UPDATE products SET name = 'n-b' WHERE id = ?", d);
		// 값이 같으면 id 오름차순(uuid 의 바이트 차례 = 소문자 16진 글자 차례)
		List<String> bc = b.toString().compareTo(c.toString()) < 0 ? List.of("p3b-sb", "p3b-sc") : List.of("p3b-sc", "p3b-sb");
		TestHttp http = f.http();
		List<String> expectNew = new ArrayList<>(List.of("p3b-sd"));
		expectNew.addAll(bc);
		expectNew.add("p3b-sa");
		assertThat(slugs(ok(http.get(LIST)))).containsExactlyElementsOf(expectNew);
		assertThat(slugs(ok(http.get(LIST + "?sort=new")))).containsExactlyElementsOf(expectNew);
		List<String> price = new ArrayList<>(bc);
		price.addAll(List.of("p3b-sa", "p3b-sd"));
		assertThat(slugs(ok(http.get(LIST + "?sort=price")))).containsExactlyElementsOf(price);
		List<String> desc = new ArrayList<>(List.of("p3b-sa"));
		desc.addAll(bc);
		desc.add("p3b-sd");
		assertThat(slugs(ok(http.get(LIST + "?sort=price_desc")))).containsExactlyElementsOf(desc);
		List<String> name = new ArrayList<>(bc);
		name.addAll(List.of("p3b-sd", "p3b-sa"));
		assertThat(slugs(ok(http.get(LIST + "?sort=name")))).containsExactlyElementsOf(name);
	}

	@Test
	void P3B_2_21번째_상품이면_has_next_와_2쪽() throws Exception {
		f.sql("INSERT INTO products (slug, name, base_price, is_visible, created_at) "
				+ "SELECT 'p3b-g' || g, '시험 상품', 0, true, now() - g * interval '1 second' FROM generate_series(1, 21) g");
		JsonNode one = ok(f.http().get(LIST));
		assertThat(one.get("items")).hasSize(20);
		assertThat(one.get("has_next").asBoolean()).isTrue();
		assertThat(slugs(one).getFirst()).isEqualTo("p3b-g1");
		JsonNode two = ok(f.http().get(LIST + "?page=2"));
		assertThat(slugs(two)).containsExactly("p3b-g21");
		assertThat(two.get("page").asInt()).isEqualTo(2);
		assertThat(two.get("has_next").asBoolean()).isFalse();
		assertThat(ok(f.http().get(LIST + "?page=100")).get("items")).isEmpty();
	}

	@Test
	void P3B_2_page_와_sort_의_422() throws Exception {
		TestHttp http = f.http();
		for (String page : List.of("0", "101", "x", "01", "1.0", "-1")) {
			fieldError(http.get(LIST + "?page=" + enc(page)), "page", "1 이상 100 이하의 정수");
		}
		for (String sort : List.of("price; DROP", "PRICE", "created_at")) {
			fieldError(http.get(LIST + "?sort=" + enc(sort)), "sort", "허용하지 않는 정렬입니다");
		}
	}

	@Test
	void P3B_2_목록은_질의_하나이고_상품_조합_사진_수와_무관하다() throws Exception {
		sellable("p3b-n0", 100, 0, 1);
		long before = reads("%FROM products p%");
		ok(f.http().get(LIST));
		long one = reads("%FROM products p%") - before;
		f.sql("INSERT INTO products (slug, name, base_price, is_visible) SELECT 'p3b-n' || g, '시험 상품', 0, true "
				+ "FROM generate_series(1, 24) g");
		f.sql("INSERT INTO product_variants (product_id, option_values, stock) SELECT id, v, 3 FROM products, "
				+ "(VALUES ('{\"색상\": \"빨강\"}'::jsonb), ('{\"색상\": \"파랑\"}'::jsonb)) o(v) WHERE slug <> 'p3b-n0'");
		f.sql("INSERT INTO product_images (id, product_id, stored_path, mime_type, width, height, byte_size) "
				+ "SELECT u, id, 'products/2026/12/' || u, 'image/png', 4, 3, 1 FROM (SELECT gen_random_uuid() u, id FROM products) s");
		before = reads("%FROM products p%");
		assertThat(ok(f.http().get(LIST)).get("items")).hasSize(20);
		long many = reads("%FROM products p%") - before;
		assertThat(one).isEqualTo(1);
		assertThat(many).isEqualTo(one);
	}

	@Test
	void P3B_3_부모_목록에_자손_상품이_있고_질의는_둘() throws Exception {
		UUID parent = category("p3b-cat-p", null);
		UUID child = category("p3b-cat-c", parent);
		UUID grand = category("p3b-cat-g", child);
		UUID pp = sellable("p3b-pp", 100, 0, 1);
		link(pp, parent);
		link(pp, child); // 두 카테고리에 있어도 한 번
		link(sellable("p3b-pc", 100, 0, 1), child);
		link(sellable("p3b-pg", 100, 0, 1), grand);
		link(product(f, "p3b-ph", 100, false), child); // 숨김
		sellable("p3b-none", 100, 0, 1);

		long cats = reads("%FROM categories WHERE slug%");
		long products = reads("%FROM products p%");
		JsonNode top = ok(f.http().get(LIST + "?category=p3b-cat-p"));
		assertThat(reads("%FROM categories WHERE slug%") - cats).isEqualTo(1);
		assertThat(reads("%FROM products p%") - products).isEqualTo(1);
		assertThat(slugs(top)).containsExactlyInAnyOrder("p3b-pp", "p3b-pc", "p3b-pg");
		assertThat(top.get("category").get("id").asString()).isEqualTo(parent.toString());
		assertThat(top.get("category").get("name").asString()).isEqualTo("시험 분류");
		assertThat(top.get("category").get("slug").asString()).isEqualTo("p3b-cat-p");
		assertThat(top.get("category").properties()).hasSize(3);
		assertThat(slugs(ok(f.http().get(LIST + "?category=p3b-cat-c")))).containsExactlyInAnyOrder("p3b-pp", "p3b-pc", "p3b-pg");
		assertThat(slugs(ok(f.http().get(LIST + "?category=p3b-cat-g")))).containsExactly("p3b-pg");

		f.sql("INSERT INTO categories (name, slug) VALUES ('빈 분류', 'p3b-cat-e')");
		assertThat(slugs(ok(f.http().get(LIST + "?category=p3b-cat-e")))).isEmpty();
		for (String missing : List.of("p3b-cat-nope", "Bad%00")) {
			HttpResponse<String> r = f.http().get(LIST + "?category=" + missing);
			assertThat(r.statusCode()).as(r.body()).isEqualTo(404);
			assertThat(json.readTree(r.body()).get("detail").asString()).isEqualTo("카테고리를 찾을 수 없습니다");
		}
	}

	@Test
	void P3B_4_검색은_접두이고_연산자는_글자이며_숨긴_상품은_없다() throws Exception {
		UUID shirt = sellable("p3b-q1", 100, 0, 1);
		f.sql("UPDATE products SET name = '셔츠를 입다' WHERE id = ?", shirt);
		UUID amp = sellable("p3b-q2", 100, 0, 1);
		f.sql("UPDATE products SET name = 'a&b 상품' WHERE id = ?", amp);
		UUID apart = sellable("p3b-q3", 100, 0, 1);
		f.sql("UPDATE products SET name = 'a 상품 b' WHERE id = ?", apart);
		UUID hidden = product(f, "p3b-q4", 100, false);
		f.sql("UPDATE products SET name = '셔츠 숨김' WHERE id = ?", hidden);
		UUID described = sellable("p3b-q5", 100, 0, 1);
		f.sql("UPDATE products SET description = '면 셔츠입니다' WHERE id = ?", described);
		UUID k = category("p3b-cat-k", null);
		UUID inCat = sellable("p3b-q6", 100, 0, 1);
		f.sql("UPDATE products SET name = '셔츠 카테고리' WHERE id = ?", inCat);
		link(inCat, k);

		assertThat(slugs(ok(f.http().get(LIST + "?q=" + enc("셔츠"))))).containsExactlyInAnyOrder("p3b-q1", "p3b-q5", "p3b-q6");
		// & 가 연산자라면 a 상품 b 도 찾힌다 — 글자라 이어진 a&b 만 찾는다
		assertThat(slugs(ok(f.http().get(LIST + "?q=" + enc("a&b"))))).containsExactly("p3b-q2");
		assertThat(slugs(ok(f.http().get(LIST + "?q=" + enc("셔츠") + "&category=p3b-cat-k")))).containsExactly("p3b-q6");
	}

	@Test
	void P3B_4_공백과_연산자만이면_422_q() throws Exception {
		for (String q : List.of("", "   ", "& | !", "'\\")) {
			fieldError(f.http().get(LIST + "?q=" + enc(q)), "q", "검색어를 입력하세요");
		}
	}

	@Test
	void P3B_5_상세는_판매_중_조합만이고_가격_재고_옵션_사진_차례가_맞다() throws Exception {
		UUID p = product(f, "p3b-d", 10_000, true);
		f.sql("UPDATE products SET description = '설명\n둘째 줄' WHERE id = ?", p);
		f.sql("DELETE FROM product_variants WHERE product_id = ?", p);
		f.sql("INSERT INTO product_options (product_id, name, values, sort_order) VALUES (?, '색상', '[\"빨강\", \"파랑\"]', 1), "
				+ "(?, '사이즈', '[\"S\", \"L\"]', 0)", p, p);
		UUID s = variant(f, p, "{\"사이즈\": \"S\", \"색상\": \"빨강\"}", 3, 0, true);
		variant(f, p, "{\"사이즈\": \"S\", \"색상\": \"파랑\"}", 9, 0, false);
		UUID l = variant(f, p, "{\"사이즈\": \"L\", \"색상\": \"빨강\"}", 0, 2_000, true);
		UUID i1 = imageRow(f, p);
		UUID i2 = imageRow(f, p);

		JsonNode d = ok(f.http().get(LIST + "/p3b-d"));
		assertThat(d.properties().stream().map(e -> e.getKey()).toList()).containsExactlyInAnyOrder("id", "slug", "name",
				"description", "options", "variants", "images");
		assertThat(d.get("id").asString()).isEqualTo(p.toString());
		assertThat(d.get("slug").asString()).isEqualTo("p3b-d");
		assertThat(d.get("name").asString()).isEqualTo("시험 상품");
		assertThat(d.get("description").asString()).isEqualTo("설명\n둘째 줄");
		assertThat(json.writeValueAsString(d.get("options")))
			.isEqualTo("[{\"name\":\"사이즈\",\"values\":[\"S\",\"L\"]},{\"name\":\"색상\",\"values\":[\"빨강\",\"파랑\"]}]");
		JsonNode variants = d.get("variants");
		assertThat(variants).hasSize(2);
		assertThat(variants.get(0).get("id").asString()).isEqualTo(s.toString());
		assertThat(variants.get(0).get("price").asLong()).isEqualTo(10_000);
		assertThat(variants.get(0).get("stock").asInt()).isEqualTo(3);
		assertThat(variants.get(0).get("option_values").get("사이즈").asString()).isEqualTo("S");
		assertThat(variants.get(0).get("option_values").get("색상").asString()).isEqualTo("빨강");
		assertThat(variants.get(0).properties()).hasSize(4);
		assertThat(variants.get(1).get("id").asString()).isEqualTo(l.toString());
		assertThat(variants.get(1).get("price").asLong()).isEqualTo(12_000);
		assertThat(variants.get(1).get("stock").asInt()).isZero();
		assertThat(d.get("images")).hasSize(2);
		assertThat(d.get("images").get(0).get("id").asString()).isEqualTo(i1.toString());
		assertThat(d.get("images").get(1).get("id").asString()).isEqualTo(i2.toString());
		assertThat(d.get("images").get(0).get("width").asInt()).isEqualTo(4);
		assertThat(d.get("images").get(0).get("height").asInt()).isEqualTo(3);
	}

	@Test
	void P3B_5_숨긴_상품과_없는_slug_는_같은_404_몸() throws Exception {
		product(f, "p3b-hide", 100, false);
		HttpResponse<String> hidden = f.http().get(LIST + "/p3b-hide");
		HttpResponse<String> missing = f.http().get(LIST + "/p3b-nope");
		assertThat(hidden.statusCode()).as(hidden.body()).isEqualTo(404);
		assertThat(missing.statusCode()).isEqualTo(404);
		assertThat(hidden.body().replace("p3b-hide", "{p}")).isEqualTo(missing.body().replace("p3b-nope", "{p}"));
		assertThat(json.readTree(hidden.body()).get("detail").asString()).isEqualTo("상품을 찾을 수 없습니다");
	}

	static final List<String> DETAIL_QUERIES = List.of("%FROM products WHERE slug%", "%FROM product_options WHERE%",
			"%FROM product_variants WHERE product_id%", "%FROM product_images WHERE%");

	static List<Long> detailReads(String slug) throws Exception {
		List<Long> before = new ArrayList<>();
		for (String q : DETAIL_QUERIES) {
			before.add(reads(q));
		}
		ok(f.http().get(LIST + "/" + slug));
		List<Long> delta = new ArrayList<>();
		for (int i = 0; i < DETAIL_QUERIES.size(); i++) {
			delta.add(reads(DETAIL_QUERIES.get(i)) - before.get(i));
		}
		return delta;
	}

	@Test
	void P3B_5_상세는_질의_넷이고_조합_수와_무관하다() throws Exception {
		sellable("p3b-d1", 100, 0, 1);
		UUID many = sellable("p3b-d30", 100, 0, 1);
		f.sql("INSERT INTO product_variants (product_id, option_values, stock) SELECT ?, jsonb_build_object('n', g::text), 1 "
				+ "FROM generate_series(1, 29) g", many);
		imageRow(f, many);
		imageRow(f, many);
		assertThat(detailReads("p3b-d1")).containsExactly(1L, 1L, 1L, 1L);
		assertThat(detailReads("p3b-d30")).containsExactly(1L, 1L, 1L, 1L);
	}

	static boolean sessionExists(String id) throws SQLException {
		return Long.parseLong(ProductsApiTest.one(f, "SELECT count(*) FROM spring_session WHERE session_id = ?", id)) == 1;
	}

	@Test
	void P3B_5_목록_상세_카테고리는_세션을_읽지_않는다() throws Exception {
		sellable("p3b-sess", 100, 0, 1);
		String email = "p3b-" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email);
		TestHttp http = f.loginAs(email);
		String id = new String(Base64.getDecoder().decode(http.cookie("SESSION")), StandardCharsets.UTF_8);
		f.sql("UPDATE users SET is_active = false WHERE email = ?", email);
		// 권한을 읽었다면 비활성 계정의 세션이 지워졌을 것이다(RevocationTest 「공개_API_는_권한을_읽지_않는다」 꼴)
		ok(http.get(LIST));
		ok(http.get(LIST + "/p3b-sess"));
		ok(http.get("/api/shop/categories"));
		assertThat(sessionExists(id)).isTrue();
		http.get("/api/me");
		assertThat(sessionExists(id)).isFalse();
	}

	@Test
	void P3B_6_카테고리_목록은_관리_목록과_칸과_차례가_같다() throws Exception {
		f.sql("INSERT INTO categories (name, slug, sort_order) VALUES ('나중', 'p3b-cat-2', 2), ('먼저', 'p3b-cat-1', 1)");
		f.sql("INSERT INTO categories (name, slug, parent_id) SELECT '하위', 'p3b-cat-3', id FROM categories WHERE slug = 'p3b-cat-1'");
		String email = "p3b-" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, "admin");
		JsonNode admin = ok(f.loginAs(email).get("/api/admin/shop/categories")).get("items");
		JsonNode open = ok(f.http().get("/api/shop/categories"));
		assertThat(open.isArray()).isTrue();
		assertThat(open).hasSize(3);
		assertThat(open).isEqualTo(admin);
	}
}
