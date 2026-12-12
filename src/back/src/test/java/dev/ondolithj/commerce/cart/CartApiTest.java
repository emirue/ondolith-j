package dev.ondolithj.commerce.cart;

import static dev.ondolithj.commerce.catalog.ProductsApiTest.imageRow;
import static dev.ondolithj.commerce.catalog.ProductsApiTest.one;
import static dev.ondolithj.commerce.catalog.ProductsApiTest.product;
import static dev.ondolithj.commerce.catalog.ProductsApiTest.variant;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 장바구니 보기·담기(3-B 스펙 B-7~B-11, 2.1·2.3, P3B-7~11·14). shop 으로 띄운다. 익명은 새 TestHttp, 회원은 loginAs.
 * 이 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다 — shop 컨텍스트의 CommerceModule 이 시험 클래스패스까지 스캔한다.
 * 비회원 키는 앱이 만든 값만 쓰고 출력하지 않는다.
 */
class CartApiTest {

	static final String CART = "/api/shop/cart";

	static final String ITEMS = "/api/shop/cart/items";

	static final String NOT_SELLING = "판매하지 않는 상품입니다";

	static final String QUANTITY = "1~999 사이의 정수로 입력하세요";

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
		f.sql("TRUNCATE carts, products, categories CASCADE");
	}

	static String slug() {
		return "p3b-" + SEQ.incrementAndGet();
	}

	/** 공개 상품의 {} 조합(판매 중)을 재고 stock 으로. 조합 id. */
	static UUID sellable(int basePrice, int stock) throws SQLException {
		UUID p = product(f, slug(), basePrice, true);
		f.sql("UPDATE product_variants SET stock = ? WHERE product_id = ?", stock, p);
		return UUID.fromString(one(f, "SELECT id FROM product_variants WHERE product_id = ?", p));
	}

	static UUID productOf(UUID variant) throws SQLException {
		return UUID.fromString(one(f, "SELECT product_id FROM product_variants WHERE id = ?", variant));
	}

	/** 이름·값 짝. null 값은 JSON null 로 싣는다. */
	static String body(Object... kv) {
		Map<String, Object> m = new LinkedHashMap<>();
		for (int i = 0; i < kv.length; i += 2) {
			m.put((String) kv[i], kv[i + 1]);
		}
		return json.writeValueAsString(m);
	}

	static HttpResponse<String> add(TestHttp http, UUID variant, Object quantity) throws Exception {
		return http.post(ITEMS, body("variant_id", variant.toString(), "quantity", quantity));
	}

	static void noContent(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
	}

	static void fieldError(HttpResponse<String> r, String field, String message) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
		assertThat(json.readTree(r.body()).at("/errors/" + field).asString()).as(r.body()).isEqualTo(message);
	}

	static long count(String sql, Object... params) throws SQLException {
		return Long.parseLong(one(f, sql, params));
	}

	static JsonNode view(TestHttp http) throws Exception {
		HttpResponse<String> r = http.get(CART);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return json.readTree(r.body());
	}

	static TestHttp member() throws Exception {
		String email = "p3b-" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email);
		return f.loginAs(email);
	}

	static String sessionId(TestHttp http) {
		return new String(Base64.getDecoder().decode(http.cookie("SESSION")), StandardCharsets.UTF_8);
	}

	@SuppressWarnings("unchecked")
	static Session sessionOf(String id) {
		return ((SessionRepository<Session>) f.ctx.getBean(SessionRepository.class)).findById(id);
	}

	/** 앱이 보낸 질의 중 like 에 맞는 것의 수(CategoriesApiTest.reads 와 같은 몸). */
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

	static JsonNode line(JsonNode cart, UUID variant) {
		for (JsonNode l : cart.get("items")) {
			if (l.get("variant_id").asString().equals(variant.toString())) {
				return l;
			}
		}
		throw new AssertionError(variant + " 줄 없음");
	}

	@Test
	void P3B_7_없는_조합_숨긴_상품의_조합_판매_중지_조합은_404_이고_몸이_같다() throws Exception {
		UUID hiddenProduct = product(f, slug(), 1000, false);
		f.sql("UPDATE product_variants SET stock = 5 WHERE product_id = ?", hiddenProduct);
		UUID ofHidden = UUID.fromString(one(f, "SELECT id FROM product_variants WHERE product_id = ?", hiddenProduct));
		UUID stopped = variant(f, productOf(sellable(1000, 5)), "{\"k\": \"x\"}", 5, 0, false);
		TestHttp anon = f.http();
		long sessions = f.sessions();
		HttpResponse<String> missing = add(anon, UUID.randomUUID(), 1);
		HttpResponse<String> hidden = add(anon, ofHidden, 1);
		HttpResponse<String> off = add(anon, stopped, 1);
		assertThat(missing.statusCode()).as(missing.body()).isEqualTo(404);
		assertThat(json.readTree(missing.body()).get("detail").asString()).isEqualTo(NOT_SELLING);
		assertThat(hidden.body()).isEqualTo(missing.body());
		assertThat(off.body()).isEqualTo(missing.body());
		assertThat(count("SELECT count(*) FROM carts")).isZero();
		assertThat(f.sessions()).isEqualTo(sessions);
	}

	@Test
	void P3B_7_재고_0_은_422_품절() throws Exception {
		fieldError(add(f.http(), sellable(1000, 0), 1), "quantity", "품절된 상품입니다");
		assertThat(count("SELECT count(*) FROM carts")).isZero();
	}

	@Test
	void P3B_7_수량_0_1000_1_5_와_빠짐은_422_글자는_400() throws Exception {
		UUID v = sellable(1000, 5000);
		TestHttp anon = f.http();
		for (Object bad : List.of(0, 1000, new BigDecimal("1.5"), new BigDecimal("1E+400"))) {
			fieldError(add(anon, v, bad), "quantity", QUANTITY);
		}
		// 숫자가 아닌 글자는 칸의 형이 다른 것이다 — Jackson 3 의 BigDecimal 이 읽지 못해 400(variant_id 의 UUID 아님과 같은 길, Task 1 실측 7)
		HttpResponse<String> text = add(anon, v, "x");
		assertThat(text.statusCode()).as(text.body()).isEqualTo(400);
		fieldError(anon.post(ITEMS, body("variant_id", v.toString())), "quantity", QUANTITY);
		fieldError(anon.post(ITEMS, body("quantity", 1)), "variant_id", "필수입니다");
		assertThat(count("SELECT count(*) FROM carts")).isZero();
	}

	@Test
	void P3B_7_variant_id_가_UUID_가_아니면_400() throws Exception {
		TestHttp anon = f.http();
		HttpResponse<String> r = anon.post(ITEMS, body("variant_id", "x", "quantity", 1));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(400);
		assertThat(anon.cookie("SESSION")).isNull();
	}

	@Test
	void P3B_7_재고_3_에_4_는_422_남은_수량() throws Exception {
		UUID v = sellable(1000, 3);
		TestHttp anon = f.http();
		fieldError(add(anon, v, 4), "quantity", "재고가 부족합니다. (남은 수량 3개)");
		assertThat(count("SELECT count(*) FROM cart_items")).isZero();
		noContent(add(anon, v, 2));
		fieldError(add(anon, v, 2), "quantity", "재고가 부족합니다. (남은 수량 3개, 장바구니에 이미 2개)");
		assertThat(one(f, "SELECT quantity FROM cart_items")).isEqualTo("2");
	}

	@Test
	void P3B_7_본문의_price_cart_id_user_id_는_무시된다() throws Exception {
		UUID v = sellable(1000, 10);
		TestHttp c = member();
		noContent(add(c, v, 1));
		String cartC = one(f, "SELECT id FROM carts WHERE user_id IS NOT NULL");
		String userC = one(f, "SELECT user_id FROM carts WHERE user_id IS NOT NULL");
		TestHttp anon = f.http();
		noContent(anon.post(ITEMS, body("variant_id", v.toString(), "quantity", 1, "price", 1, "cart_id", cartC, "user_id", userC)));
		assertThat(line(view(anon), v).get("unit_price").asLong()).isEqualTo(1000);
		assertThat(one(f, "SELECT quantity FROM cart_items WHERE cart_id = ?::uuid", cartC)).isEqualTo("1");
		assertThat(count("SELECT count(*) FROM carts WHERE guest_key IS NOT NULL")).isEqualTo(1);
	}

	@Test
	void P3B_8_같은_조합_2_와_3_은_한_행_5() throws Exception {
		UUID v = sellable(1000, 10);
		TestHttp anon = f.http();
		noContent(add(anon, v, 2));
		noContent(add(anon, v, 3));
		assertThat(count("SELECT count(*) FROM cart_items")).isEqualTo(1);
		assertThat(one(f, "SELECT quantity FROM cart_items")).isEqualTo("5");
	}

	@Test
	void P3B_8_합이_999_를_넘으면_422_이고_행이_그대로이며_이미_담긴_수를_싣는다() throws Exception {
		UUID v = sellable(1000, 2000);
		TestHttp anon = f.http();
		noContent(add(anon, v, 998));
		fieldError(add(anon, v, 2), "quantity", "한 상품은 999개까지 담을 수 있습니다. (장바구니에 이미 998개)");
		assertThat(one(f, "SELECT quantity FROM cart_items")).isEqualTo("998");
		noContent(add(anon, v, 1));
		assertThat(one(f, "SELECT quantity FROM cart_items")).isEqualTo("999");
	}

	@Test
	void P3B_8_합이_재고를_넘으면_422_이고_행이_그대로() throws Exception {
		UUID v = sellable(1000, 5);
		TestHttp anon = f.http();
		noContent(add(anon, v, 3));
		fieldError(add(anon, v, 3), "quantity", "재고가 부족합니다. (남은 수량 5개, 장바구니에 이미 3개)");
		assertThat(one(f, "SELECT quantity FROM cart_items")).isEqualTo("3");
	}

	/** 하나는 줄 행을, 하나는 장바구니 행을 기다린다(스펙 P3B-8 경쟁). 시간에 기대지 않는다. */
	@Test
	@Timeout(60)
	void P3B_8_줄_행을_쥔_동안_동시_담기_둘이_모두_반영된다() throws Exception {
		UUID v = sellable(1000, 20);
		TestHttp anon = f.http();
		noContent(add(anon, v, 5));
		String line = one(f, "SELECT id FROM cart_items");
		CompletableFuture<HttpResponse<String>> three;
		CompletableFuture<HttpResponse<String>> four;
		try (Connection c = f.db()) {
			c.createStatement().execute("SET lock_timeout = '20s'");
			c.setAutoCommit(false);
			try (PreparedStatement s = c.prepareStatement("SELECT 1 FROM cart_items WHERE id = ?::uuid FOR UPDATE")) {
				s.setString(1, line);
				s.executeQuery().close();
			}
			three = anon.postAsync(ITEMS, body("variant_id", v.toString(), "quantity", 3), Duration.ofSeconds(30));
			four = anon.postAsync(ITEMS, body("variant_id", v.toString(), "quantity", 4), Duration.ofSeconds(30));
			f.awaitLockWaiters(2);
			c.commit();
		}
		noContent(three.get());
		noContent(four.get());
		assertThat(one(f, "SELECT quantity FROM cart_items WHERE id = ?::uuid", line)).isEqualTo("12");
	}

	@Test
	void P3B_9_익명_GET_넷은_세션을_만들지_않는다() throws Exception {
		UUID v = sellable(1000, 5);
		String productSlug = one(f, "SELECT slug FROM products WHERE id = ?", productOf(v));
		long sessions = f.sessions();
		TestHttp anon = f.http();
		for (String path : List.of("/api/shop/products", "/api/shop/products/" + productSlug, "/api/shop/categories", CART)) {
			HttpResponse<String> r = anon.get(path);
			assertThat(r.statusCode()).as(path).isEqualTo(200);
			assertThat(r.headers().allValues("Set-Cookie")).as(path).noneMatch(h -> h.startsWith("SESSION="));
		}
		assertThat(anon.cookie("SESSION")).isNull();
		assertThat(f.sessions()).isEqualTo(sessions);
	}

	@Test
	void P3B_9_실패한_익명_담기는_세션을_남기지_않는다() throws Exception {
		UUID v = sellable(1000, 5);
		long sessions = f.sessions();
		TestHttp anon = f.http();
		HttpResponse<String> broken = anon.post(ITEMS, "{");
		assertThat(broken.statusCode()).as(broken.body()).isEqualTo(400);
		assertThat(anon.postRaw(ITEMS, body("variant_id", v.toString(), "quantity", 1)).statusCode()).isEqualTo(403);
		assertThat(add(anon, UUID.randomUUID(), 1).statusCode()).isEqualTo(404);
		fieldError(add(anon, v, 0), "quantity", QUANTITY);
		fieldError(add(anon, v, 6), "quantity", "재고가 부족합니다. (남은 수량 5개)");
		assertThat(anon.cookie("SESSION")).isNull();
		assertThat(f.sessions()).isEqualTo(sessions);
		assertThat(count("SELECT count(*) FROM carts")).isZero();
	}

	@Test
	void P3B_9_성공한_익명_담기만_세션_하나와_쿠키를_만든다() throws Exception {
		UUID v = sellable(1000, 5);
		long sessions = f.sessions();
		TestHttp anon = f.http();
		HttpResponse<String> r = add(anon, v, 1);
		noContent(r);
		assertThat(f.sessions()).isEqualTo(sessions + 1);
		List<String> cookies = r.headers().allValues("Set-Cookie").stream().filter(h -> h.startsWith("SESSION=")).toList();
		assertThat(cookies).hasSize(1);
		String attrs = cookies.getFirst().substring(cookies.getFirst().indexOf(';'));
		assertThat(attrs).contains("HttpOnly").contains("SameSite=Lax").doesNotContain("Max-Age").doesNotContain("Expires");
		String id = sessionId(anon);
		Session s = sessionOf(id);
		assertThat(s.getAttributeNames()).containsExactly("ondolithj.cart_key");
		String key = s.getAttribute("ondolithj.cart_key");
		assertThat(key.length()).isEqualTo(43);
		assertThat(key.equals(id)).isFalse();
		assertThat(key.equals(one(f, "SELECT guest_key FROM carts"))).isTrue();
	}

	@Test
	void P3B_9_비회원_세션으로_api_me_는_익명이고_admin_은_401_이며_세션과_줄이_남는다() throws Exception {
		UUID v = sellable(1000, 5);
		TestHttp anon = f.http();
		noContent(add(anon, v, 1));
		String id = sessionId(anon);
		HttpResponse<String> me = anon.get("/api/me");
		assertThat(me.statusCode()).isEqualTo(200);
		assertThat(me.body()).contains("\"user\":null");
		assertThat(anon.get("/api/admin").statusCode()).isEqualTo(401);
		assertThat(sessionOf(id)).isNotNull();
		assertThat(view(anon).get("items")).hasSize(1);
		assertThat(count("SELECT count(*) FROM cart_items")).isEqualTo(1);
	}

	@Test
	void P3B_9_키를_가진_비회원의_둘째_담기는_새_세션을_만들지_않는다() throws Exception {
		UUID v = sellable(1000, 5);
		UUID w = sellable(1000, 5);
		TestHttp anon = f.http();
		noContent(add(anon, v, 1));
		long sessions = f.sessions();
		String id = sessionId(anon);
		HttpResponse<String> second = add(anon, w, 1);
		noContent(second);
		assertThat(second.headers().allValues("Set-Cookie")).noneMatch(h -> h.startsWith("SESSION="));
		assertThat(f.sessions()).isEqualTo(sessions);
		assertThat(sessionId(anon)).isEqualTo(id);
		assertThat(count("SELECT count(*) FROM carts")).isEqualTo(1);
		assertThat(count("SELECT count(*) FROM cart_items")).isEqualTo(2);
	}

	@Test
	void P3B_11_99줄에_새_조합_둘은_204_와_422_있는_줄에는_더_담긴다() throws Exception {
		TestHttp anon = f.http();
		noContent(add(anon, sellable(100, 10), 1));
		UUID p = product(f, slug(), 100, true);
		f.sql("INSERT INTO product_variants (product_id, option_values, stock) SELECT ?, jsonb_build_object('n', g::text), 10 "
				+ "FROM generate_series(1, 100) g", p);
		f.sql("INSERT INTO cart_items (cart_id, variant_id, quantity) SELECT c.id, v.id, 1 FROM carts c, product_variants v "
				+ "WHERE v.product_id = ? AND (v.option_values->>'n')::int <= 98", p);
		UUID x = UUID.fromString(one(f, "SELECT id FROM product_variants WHERE product_id = ? AND option_values->>'n' = '99'", p));
		UUID y = UUID.fromString(one(f, "SELECT id FROM product_variants WHERE product_id = ? AND option_values->>'n' = '100'", p));
		assertThat(count("SELECT count(*) FROM cart_items")).isEqualTo(99);
		noContent(add(anon, x, 1));
		fieldError(add(anon, y, 1), "quantity", "장바구니에는 100가지까지 담을 수 있습니다");
		noContent(add(anon, x, 1));
		assertThat(count("SELECT count(*) FROM cart_items")).isEqualTo(100);
		assertThat(one(f, "SELECT quantity FROM cart_items WHERE variant_id = ?", x)).isEqualTo("2");
	}

	@Test
	void P3B_14_보기는_현재_단가로_셈한다() throws Exception {
		UUID v = sellable(1000, 10);
		TestHttp anon = f.http();
		noContent(add(anon, v, 2));
		f.sql("UPDATE products SET base_price = 1500 WHERE id = ?", productOf(v));
		JsonNode cart = view(anon);
		JsonNode l = line(cart, v);
		assertThat(l.get("unit_price").asLong()).isEqualTo(1500);
		assertThat(l.get("line_amount").asLong()).isEqualTo(3000);
		assertThat(l.get("status").asString()).isEqualTo("ok");
		assertThat(cart.get("total").asLong()).isEqualTo(3000);
		assertThat(cart.get("over_limit").asBoolean()).isFalse();
	}

	@Test
	void P3B_14_숨긴_상품의_줄은_unavailable_이고_값이_null_이며_합계에_없다() throws Exception {
		UUID shown = sellable(1000, 10);
		UUID image = imageRow(f, productOf(shown));
		UUID gone = sellable(2000, 10);
		imageRow(f, productOf(gone));
		TestHttp anon = f.http();
		noContent(add(anon, shown, 1));
		noContent(add(anon, gone, 2));
		f.sql("UPDATE products SET is_visible = false WHERE id = ?", productOf(gone));
		JsonNode cart = view(anon);
		JsonNode ok = line(cart, shown);
		assertThat(ok.get("status").asString()).isEqualTo("ok");
		assertThat(ok.get("image_id").asString()).isEqualTo(image.toString());
		assertThat(ok.get("product_slug").asString()).isEqualTo(one(f, "SELECT slug FROM products WHERE id = ?", productOf(shown)));
		assertThat(ok.get("stock").asInt()).isEqualTo(10);
		JsonNode off = line(cart, gone);
		assertThat(off.get("status").asString()).isEqualTo("unavailable");
		for (String field : List.of("unit_price", "stock", "line_amount", "product_slug", "image_id")) {
			assertThat(off.get(field).isNull()).as(field).isTrue();
		}
		assertThat(off.get("product_name").asString()).isEqualTo("시험 상품");
		assertThat(off.get("option_label").asString()).isEqualTo("옵션 없음");
		assertThat(off.get("quantity").asInt()).isEqualTo(2);
		assertThat(off.properties()).hasSize(11);
		assertThat(cart.get("total").asLong()).isEqualTo(1000);
	}

	@Test
	void P3B_14_재고가_수량보다_작으면_short_이고_합계에_없다() throws Exception {
		UUID v = sellable(1000, 5);
		TestHttp anon = f.http();
		noContent(add(anon, v, 3));
		f.sql("UPDATE product_variants SET stock = 2 WHERE id = ?", v);
		JsonNode cart = view(anon);
		JsonNode l = line(cart, v);
		assertThat(l.get("status").asString()).isEqualTo("short");
		assertThat(l.get("unit_price").asLong()).isEqualTo(1000);
		assertThat(l.get("stock").asInt()).isEqualTo(2);
		assertThat(l.get("line_amount").isNull()).isTrue();
		assertThat(cart.get("total").asLong()).isZero();
	}

	@Test
	void P3B_14_판매_중지_조합의_단가가_20억을_넘어도_500_이_아니라_unavailable() throws Exception {
		UUID shown = sellable(1000, 10);
		TestHttp anon = f.http();
		noContent(add(anon, shown, 1));
		UUID p = product(f, slug(), 2_000_000_000, true);
		UUID over = variant(f, p, "{\"k\": \"over\"}", 5, 2_000_000_000, false);
		f.sql("INSERT INTO cart_items (cart_id, variant_id, quantity) SELECT id, ?, 1 FROM carts", over);
		JsonNode cart = view(anon);
		assertThat(line(cart, over).get("status").asString()).isEqualTo("unavailable");
		assertThat(line(cart, over).get("unit_price").isNull()).isTrue();
		assertThat(cart.get("total").asLong()).isEqualTo(1000);
	}

	@Test
	void P3B_14_합계가_20억을_넘으면_over_limit() throws Exception {
		UUID v = sellable(1_000_000_000, 5);
		TestHttp anon = f.http();
		noContent(add(anon, v, 3));
		JsonNode cart = view(anon);
		assertThat(line(cart, v).get("line_amount").asLong()).isEqualTo(3_000_000_000L);
		assertThat(cart.get("total").asLong()).isEqualTo(3_000_000_000L);
		assertThat(cart.get("over_limit").asBoolean()).isTrue();
	}

	@Test
	void P3B_14_라벨은_그룹_차례() throws Exception {
		UUID p = product(f, slug(), 1000, true);
		f.sql("INSERT INTO product_options (product_id, name, values, sort_order) VALUES (?, '색상', '[\"빨강\"]', 1), "
				+ "(?, '사이즈', '[\"S\", \"L\"]', 0)", p, p);
		UUID lred = variant(f, p, "{\"색상\": \"빨강\", \"사이즈\": \"L\"}", 5, 0, true);
		UUID plain = sellable(1000, 5);
		TestHttp anon = f.http();
		noContent(add(anon, lred, 1));
		noContent(add(anon, plain, 1));
		JsonNode cart = view(anon);
		assertThat(line(cart, lred).get("option_label").asString()).isEqualTo("L / 빨강");
		assertThat(line(cart, plain).get("option_label").asString()).isEqualTo("옵션 없음");
		assertThat(cart.get("items").get(0).get("variant_id").asString()).isEqualTo(lred.toString()); // 담은 차례
	}

	static long[] viewReads(TestHttp http) throws Exception {
		long lines = reads("%FROM cart_items ci%");
		long options = reads("%FROM product_options WHERE product_id = ANY%");
		view(http);
		return new long[] { reads("%FROM cart_items ci%") - lines, reads("%FROM product_options WHERE product_id = ANY%") - options };
	}

	@Test
	void P3B_14_보기는_질의_둘이고_줄_수와_무관하다() throws Exception {
		TestHttp anon = f.http();
		noContent(add(anon, sellable(1000, 5), 1));
		assertThat(viewReads(anon)).containsExactly(1, 1);
		UUID p = product(f, slug(), 100, true);
		f.sql("INSERT INTO product_options (product_id, name, values) VALUES (?, 'n', to_jsonb(ARRAY(SELECT g::text FROM generate_series(1, 19) g)))", p);
		f.sql("INSERT INTO product_variants (product_id, option_values, stock) SELECT ?, jsonb_build_object('n', g::text), 10 "
				+ "FROM generate_series(1, 19) g", p);
		f.sql("INSERT INTO cart_items (cart_id, variant_id, quantity) SELECT c.id, v.id, 1 FROM carts c, product_variants v "
				+ "WHERE v.product_id = ? AND v.option_values <> '{}'", p);
		assertThat(view(anon).get("items")).hasSize(20);
		assertThat(viewReads(anon)).containsExactly(1, 1);
	}

	@Test
	void P3B_14_키_없는_익명의_보기는_질의_없이_빈_장바구니() throws Exception {
		long lines = reads("%FROM cart_items ci%");
		HttpResponse<String> r = f.http().get(CART);
		assertThat(r.statusCode()).isEqualTo(200);
		assertThat(json.readTree(r.body())).isEqualTo(json.readTree("{\"items\":[],\"total\":0,\"over_limit\":false}"));
		assertThat(reads("%FROM cart_items ci%") - lines).isZero();
	}

	static HttpResponse<String> change(TestHttp http, Object line, Object quantity) throws Exception {
		return http.post(ITEMS + "/" + line, body("quantity", quantity));
	}

	static HttpResponse<String> remove(TestHttp http, Object line) throws Exception {
		return http.post(ITEMS + "/" + line + "/delete", "");
	}

	/** 그 장바구니(주인 칸 = 값)의 줄 id 하나. */
	static String lineOf(String column, Object owner) throws SQLException {
		return one(f, "SELECT ci.id FROM cart_items ci JOIN carts c ON c.id = ci.cart_id WHERE c." + column + " = ?", owner);
	}

	static String guestLine(TestHttp http) throws SQLException {
		return lineOf("guest_key", (String) sessionOf(sessionId(http)).getAttribute("ondolithj.cart_key"));
	}

	/** 404 몸이 경로의 꼬리를 {p} 로 바꾼 뒤 같다. */
	static void sameGone(HttpResponse<String> r, String tail, HttpResponse<String> reference, String referenceTail) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(404);
		assertThat(json.readTree(r.body()).get("detail").asString()).isEqualTo("찾을 수 없습니다");
		assertThat(r.body().replace(tail, "{p}")).isEqualTo(reference.body().replace(referenceTail, "{p}"));
	}

	@Test
	void P3B_12_남의_줄의_수량_변경과_빼기는_404_이고_없는_id_UUID_아님과_몸이_같으며_DB_가_그대로() throws Exception {
		UUID v = sellable(1000, 10);
		TestHttp a = f.http();
		TestHttp b = f.http();
		TestHttp c = member();
		noContent(add(a, v, 1));
		noContent(add(b, v, 1));
		noContent(add(c, v, 1));
		String la = guestLine(a);
		String lb = guestLine(b);
		String lc = one(f, "SELECT ci.id FROM cart_items ci JOIN carts c ON c.id = ci.cart_id WHERE c.user_id IS NOT NULL");
		String missing = UUID.randomUUID().toString();
		HttpResponse<String> missingChange = change(a, missing, 2);
		HttpResponse<String> notUuid = change(a, "not-a-uuid", 2);
		sameGone(missingChange, missing, notUuid, "not-a-uuid");
		HttpResponse<String> missingRemove = remove(a, missing);
		sameGone(remove(a, "not-a-uuid"), "not-a-uuid", missingRemove, missing);
		for (Object[] pair : List.of(new Object[] { a, lb }, new Object[] { a, lc }, new Object[] { c, la })) {
			TestHttp who = (TestHttp) pair[0];
			String target = (String) pair[1];
			sameGone(change(who, target, 2), target, missingChange, missing);
			sameGone(remove(who, target), target, missingRemove, missing);
		}
		assertThat(count("SELECT count(*) FROM cart_items WHERE quantity = 1")).isEqualTo(3);
	}

	@Test
	void P3B_12_남의_줄에_재고_초과_수량도_404() throws Exception {
		UUID v = sellable(1000, 3);
		TestHttp a = f.http();
		TestHttp b = f.http();
		noContent(add(a, v, 1));
		noContent(add(b, v, 1));
		String lb = guestLine(b);
		String missing = UUID.randomUUID().toString();
		sameGone(change(a, lb, 50), lb, change(a, missing, 50), missing);
		f.sql("UPDATE product_variants SET is_visible = false WHERE id = ?", v);
		sameGone(change(a, lb, 1), lb, change(a, missing, 1), missing);
		assertThat(one(f, "SELECT quantity FROM cart_items WHERE id = ?::uuid", lb)).isEqualTo("1");
	}

	/** 읽기는 커밋된 옛 판을 보고 지나가고, UPDATE 가 줄 행에서 기다린 뒤 술어를 새 판으로 다시 본다(V1b, 스펙 8절 12). */
	@Test
	@Timeout(60)
	void P3B_12_읽기와_쓰기_사이에_다른_장바구니로_옮겨진_줄은_404_이고_그대로() throws Exception {
		UUID v = sellable(1000, 10);
		UUID w = sellable(1000, 10);
		TestHttp a = f.http();
		TestHttp b = f.http();
		noContent(add(a, v, 1));
		noContent(add(b, w, 1));
		String line = guestLine(a);
		String cartB = one(f, "SELECT id FROM carts WHERE guest_key = ?", (String) sessionOf(sessionId(b)).getAttribute("ondolithj.cart_key"));
		CompletableFuture<HttpResponse<String>> changed;
		try (Connection c = f.db()) {
			c.createStatement().execute("SET lock_timeout = '20s'");
			c.setAutoCommit(false);
			try (PreparedStatement s = c.prepareStatement("UPDATE cart_items SET cart_id = ?::uuid WHERE id = ?::uuid")) {
				s.setString(1, cartB);
				s.setString(2, line);
				s.executeUpdate();
			}
			changed = a.postAsync(ITEMS + "/" + line, body("quantity", 2), Duration.ofSeconds(30));
			f.awaitLockWaiters(1);
			c.commit();
		}
		HttpResponse<String> r = changed.get();
		assertThat(r.statusCode()).as(r.body()).isEqualTo(404);
		assertThat(one(f, "SELECT quantity || '|' || cart_id FROM cart_items WHERE id = ?::uuid", line)).isEqualTo("1|" + cartB);
	}

	@Test
	void P3B_12_비우기는_자기_장바구니만() throws Exception {
		UUID v = sellable(1000, 10);
		UUID w = sellable(1000, 10);
		TestHttp a = f.http();
		TestHttp b = f.http();
		TestHttp c = member();
		for (TestHttp who : List.of(a, b, c)) {
			noContent(add(who, v, 1));
			noContent(add(who, w, 1));
		}
		noContent(a.post(CART + "/clear", ""));
		assertThat(view(a).get("items")).isEmpty();
		assertThat(view(b).get("items")).hasSize(2);
		assertThat(view(c).get("items")).hasSize(2);
		noContent(c.post(CART + "/clear", ""));
		assertThat(view(c).get("items")).isEmpty();
		assertThat(view(b).get("items")).hasSize(2);
		assertThat(count("SELECT count(*) FROM carts")).isEqualTo(3); // 장바구니 행은 남긴다
	}

	@Test
	void P3B_12_키_없는_익명의_수량_빼기는_404_비우기는_204_이고_세션을_만들지_않는다() throws Exception {
		UUID v = sellable(1000, 10);
		TestHttp owner = f.http();
		noContent(add(owner, v, 1));
		String line = guestLine(owner);
		TestHttp anon = f.http();
		anon.get("/api/health"); // CSRF 토큰을 먼저 받아 둔다
		long sessions = f.sessions();
		long reads = reads("%FROM cart_items%");
		assertThat(change(anon, line, 2).statusCode()).isEqualTo(404);
		assertThat(remove(anon, line).statusCode()).isEqualTo(404);
		noContent(anon.post(CART + "/clear", ""));
		assertThat(reads("%FROM cart_items%") - reads).isZero();
		assertThat(anon.cookie("SESSION")).isNull();
		assertThat(f.sessions()).isEqualTo(sessions);
		assertThat(count("SELECT count(*) FROM cart_items")).isEqualTo(1);
	}

	@Test
	void P3B_13_수량_범위와_재고_초과는_422_이고_행이_그대로() throws Exception {
		UUID v = sellable(1000, 3);
		TestHttp a = f.http();
		noContent(add(a, v, 1));
		String line = guestLine(a);
		for (Object bad : List.of(0, 1000, new BigDecimal("1.5"))) {
			fieldError(change(a, line, bad), "quantity", QUANTITY);
		}
		fieldError(change(a, line, 4), "quantity", "재고가 부족합니다. (남은 수량 3개)");
		f.sql("UPDATE product_variants SET stock = 0 WHERE id = ?", v);
		fieldError(change(a, line, 1), "quantity", "품절된 상품입니다");
		assertThat(one(f, "SELECT quantity FROM cart_items")).isEqualTo("1");
	}

	@Test
	void P3B_13_판매_중지_줄의_수량_변경은_422_이고_빼기는_된다() throws Exception {
		UUID v = sellable(1000, 10);
		TestHttp a = f.http();
		noContent(add(a, v, 1));
		String line = guestLine(a);
		f.sql("UPDATE product_variants SET is_visible = false WHERE id = ?", v);
		fieldError(change(a, line, 2), "quantity", "판매하지 않는 상품입니다. 장바구니에서 빼세요");
		assertThat(one(f, "SELECT quantity FROM cart_items")).isEqualTo("1");
		noContent(remove(a, line));
		assertThat(count("SELECT count(*) FROM cart_items")).isZero();
	}

	@Test
	void P3B_13_바꾼_수량이_보기에_보인다() throws Exception {
		UUID v = sellable(1000, 10);
		TestHttp a = f.http();
		noContent(add(a, v, 1));
		noContent(change(a, guestLine(a), 4));
		assertThat(line(view(a), v).get("quantity").asInt()).isEqualTo(4);
		assertThat(view(a).get("total").asLong()).isEqualTo(4000);
	}

	@Test
	void P3B_16_8일_지난_비회원_장바구니만_정리된다() throws Exception {
		UUID v = sellable(1000, 10);
		String old = one(f, "INSERT INTO carts (guest_key, updated_at) VALUES (?, now() - interval '8 days') RETURNING id", "g".repeat(43));
		f.sql("INSERT INTO cart_items (cart_id, variant_id, quantity) VALUES (?::uuid, ?, 1)", old, v);
		String recent = one(f, "INSERT INTO carts (guest_key, updated_at) VALUES (?, now() - interval '6 days') RETURNING id", "h".repeat(43));
		String email = "p3b-" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID user = f.user(email);
		String memberCart = one(f, "INSERT INTO carts (user_id, updated_at) VALUES (?, now() - interval '8 days') RETURNING id", user);
		f.ctx.getBean(CartSweep.class).sweep();
		assertThat(count("SELECT count(*) FROM carts WHERE id = ?::uuid", old)).isZero();
		assertThat(count("SELECT count(*) FROM cart_items")).isZero();
		assertThat(count("SELECT count(*) FROM carts WHERE id IN (?::uuid, ?::uuid)", recent, memberCart)).isEqualTo(2);
	}

	@Test
	void P3B_16_정리_질의가_실패해도_던지지_않는다() throws Exception {
		f.sql("INSERT INTO carts (guest_key, updated_at) VALUES (?, now() - interval '8 days')", "g".repeat(43));
		f.sql("CREATE FUNCTION p3b_sweep_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'p3b 시험 실패'; END $$");
		f.sql("CREATE TRIGGER p3b_sweep_fail BEFORE DELETE ON carts FOR EACH STATEMENT EXECUTE FUNCTION p3b_sweep_fail()");
		try {
			f.ctx.getBean(CartSweep.class).sweep();
		}
		finally {
			f.sql("DROP TRIGGER p3b_sweep_fail ON carts");
			f.sql("DROP FUNCTION p3b_sweep_fail()");
		}
		assertThat(count("SELECT count(*) FROM carts")).isEqualTo(1);
	}
}
