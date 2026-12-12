package dev.ondolithj.commerce.order;

import static dev.ondolithj.commerce.catalog.ProductsApiTest.product;
import static dev.ondolithj.commerce.catalog.ProductsApiTest.variant;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import fixture.payment.FakeGateway;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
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
 * P-405 주문서(3-C 스펙 C-1·C-19·C-20, 2.1, P3C-20). shop 으로 띄운다.
 * 이 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다 — shop 컨텍스트의 CommerceModule 이 시험 클래스패스까지 스캔한다.
 */
public class CheckoutApiTest {

	static final String CHECKOUT = "/api/shop/checkout";

	static final JsonMapper json = JsonMapper.builder().build();

	static final AtomicInteger SEQ = new AtomicInteger();

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 질의 수를 세려고 pg_stat_statements 를 올린다(CartApiTest 와 같다)
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		f.startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		f.sql("CREATE EXTENSION pg_stat_statements");
		FakeGateway.configure(f);
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	/** 약관 행은 DELETE 트리거가 막는다 — TRUNCATE 는 행 트리거를 부르지 않는다(스펙 C-5). */
	@AfterEach
	void clear() throws SQLException {
		f.sql("TRUNCATE order_agreements, terms, carts, products, categories CASCADE");
		f.sql("DELETE FROM settings WHERE key LIKE 'shipping.%'");
	}

	static String slug() {
		return "p3c-" + SEQ.incrementAndGet();
	}

	/** 공개 상품의 {} 조합(판매 중)을 재고 stock 으로. 조합 id. */
	static UUID sellable(int basePrice, int stock) throws SQLException {
		UUID p = product(f, slug(), basePrice, true);
		f.sql("UPDATE product_variants SET stock = ? WHERE product_id = ?", stock, p);
		return UUID.fromString(one("SELECT id FROM product_variants WHERE product_id = ?", p));
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	static void add(TestHttp http, UUID variant, int quantity) throws Exception {
		HttpResponse<String> r = http.post("/api/shop/cart/items", "{\"variant_id\":\"" + variant + "\",\"quantity\":" + quantity + "}");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
	}

	static JsonNode get(TestHttp http, String path) throws Exception {
		HttpResponse<String> r = http.get(path);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return json.readTree(r.body());
	}

	static void shipping(long flat, long threshold) throws SQLException {
		f.sql("INSERT INTO settings (key, value) VALUES ('shipping.flat_fee', ?), ('shipping.free_threshold', ?) "
				+ "ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value", Long.toString(flat), Long.toString(threshold));
	}

	/** 상품 합계|배송비|합계|over_limit. */
	static String amounts(JsonNode c) {
		return c.get("subtotal_amount").asLong() + "|" + c.get("shipping_fee").asLong() + "|" + c.get("total_amount").asLong() + "|"
				+ c.get("over_limit").asBoolean();
	}

	static JsonNode line(JsonNode view, UUID variant) {
		for (JsonNode l : view.get("items")) {
			if (l.get("variant_id").asString().equals(variant.toString())) {
				return l;
			}
		}
		throw new AssertionError("줄이 없다: " + variant);
	}

	/** 앱이 보낸 질의 중 like 에 맞는 것의 수(CartApiTest.reads 와 같은 몸). */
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
	void P3C_20_줄과_status_는_장바구니_보기와_같고_subtotal_은_장바구니_total() throws Exception {
		UUID ok = sellable(1000, 5);
		UUID shortOf = sellable(700, 3);
		UUID hidden = sellable(500, 5);
		TestHttp anon = f.http();
		add(anon, ok, 2);
		add(anon, shortOf, 3);
		add(anon, hidden, 1);
		f.sql("UPDATE product_variants SET stock = 1 WHERE id = ?", shortOf);
		f.sql("UPDATE products SET is_visible = false WHERE id = (SELECT product_id FROM product_variants WHERE id = ?)", hidden);
		JsonNode cart = get(anon, "/api/shop/cart");
		JsonNode checkout = get(anon, CHECKOUT);
		assertThat(checkout.get("items")).isEqualTo(cart.get("items"));
		assertThat(List.of(line(checkout, ok), line(checkout, shortOf), line(checkout, hidden)).stream()
			.map(l -> l.get("status").asString()).toList()).containsExactly("ok", "short", "unavailable");
		assertThat(checkout.get("subtotal_amount").asLong()).isEqualTo(cart.get("total").asLong()).isEqualTo(2000);
		assertThat(amounts(checkout)).isEqualTo("2000|0|2000|false");
	}

	@Test
	void P3C_20_배송비_경계는_기준액과_같으면_무료() throws Exception {
		UUID v = sellable(49_999, 5);
		TestHttp anon = f.http();
		add(anon, v, 1);
		shipping(3000, 50_000);
		assertThat(amounts(get(anon, CHECKOUT))).isEqualTo("49999|3000|52999|false");
		f.sql("UPDATE products SET base_price = 50000 WHERE id = (SELECT product_id FROM product_variants WHERE id = ?)", v);
		assertThat(amounts(get(anon, CHECKOUT))).isEqualTo("50000|0|50000|false");
		shipping(3000, 0); // 기준액 0 = 늘 유료
		assertThat(amounts(get(anon, CHECKOUT))).isEqualTo("50000|3000|53000|false");
	}

	@Test
	void P3C_20_over_limit_은_배송비를_포함한다() throws Exception {
		UUID v = sellable(999_999_000, 5);
		TestHttp anon = f.http();
		add(anon, v, 2);
		shipping(2000, 0);
		assertThat(amounts(get(anon, CHECKOUT))).isEqualTo("1999998000|2000|2000000000|false");
		shipping(2001, 0);
		assertThat(amounts(get(anon, CHECKOUT))).isEqualTo("1999998000|2001|2000000001|true");
		// 장바구니의 over_limit 은 상품 합계만 본다(R-24)
		assertThat(get(anon, "/api/shop/cart").get("over_limit").asBoolean()).isFalse();
	}

	@Test
	void P3C_20_약관은_종류마다_시행_중_최신_하나이고_미래와_폐기는_없다() throws Exception {
		TestHttp anon = f.http();
		add(anon, sellable(1000, 5), 1);
		String terms = "INSERT INTO terms (kind, version, body, effective_at, is_required) VALUES (?, ?, '본문', %s, ?) RETURNING id";
		one(terms.formatted("now()"), "가 약관", "v1", true);
		String current = one(terms.formatted("now()"), "가 약관", "v2", true);
		one(terms.formatted("now() + interval '1 day'"), "가 약관", "v3", true);
		String retired = one(terms.formatted("now()"), "나 약관", "v1", true);
		f.sql("UPDATE terms SET retired_at = now() WHERE id = ?::uuid", retired);
		String optional = one(terms.formatted("now()"), "다 약관", "v1", false);
		JsonNode list = get(anon, CHECKOUT).get("terms");
		List<String> got = new ArrayList<>();
		list.forEach(t -> got.add(t.get("id").asString() + " " + t.get("kind").asString() + " " + t.get("version").asString() + " "
				+ t.get("is_required").asBoolean()));
		assertThat(got).containsExactly(current + " 가 약관 v2 true", optional + " 다 약관 v1 false");
		assertThat(list.get(0).properties().stream().map(java.util.Map.Entry::getKey).toList())
			.containsExactlyInAnyOrder("id", "kind", "version", "is_required");
	}

	@Test
	void P3C_20_단가_불변식_밖_공개_줄은_주문서와_장바구니_보기_모두_unavailable() throws Exception {
		UUID ok = sellable(1000, 5);
		TestHttp anon = f.http();
		add(anon, ok, 1);
		UUID p = product(f, slug(), 100, true);
		UUID under = variant(f, p, "{\"k\": \"under\"}", 5, -200, true);
		f.sql("INSERT INTO cart_items (cart_id, variant_id, quantity) SELECT id, ?, 1 FROM carts", under);
		for (String path : List.of("/api/shop/cart", CHECKOUT)) {
			JsonNode view = get(anon, path);
			JsonNode l = line(view, under);
			assertThat(l.get("status").asString()).as(path).isEqualTo("unavailable");
			assertThat(l.get("unit_price").isNull()).as(path).isTrue();
			assertThat(line(view, ok).get("status").asString()).as(path).isEqualTo("ok");
			assertThat(view.get(path.equals(CHECKOUT) ? "subtotal_amount" : "total").asLong()).as(path).isEqualTo(1000);
		}
		assertThat(amounts(get(anon, CHECKOUT))).isEqualTo("1000|0|1000|false");
	}

	@Test
	void P3C_20_배송_설정이_깨졌으면_500() throws Exception {
		TestHttp anon = f.http();
		add(anon, sellable(1000, 5), 1);
		f.sql("INSERT INTO settings (key, value) VALUES ('shipping.flat_fee', 'abc')");
		assertThat(anon.get(CHECKOUT).statusCode()).isEqualTo(500);
	}

	@Test
	void P3C_20_키_없는_익명은_질의_없이_빈_응답이고_세션을_만들지_않는다() throws Exception {
		long lines = reads("%FROM cart_items ci%");
		TestHttp anon = f.http();
		HttpResponse<String> r = anon.get(CHECKOUT);
		assertThat(r.statusCode()).isEqualTo(200);
		assertThat(json.readTree(r.body())).isEqualTo(json.readTree(
				"{\"items\":[],\"subtotal_amount\":0,\"shipping_fee\":0,\"total_amount\":0,\"over_limit\":false,\"terms\":[]}"));
		assertThat(reads("%FROM cart_items ci%") - lines).isZero();
		assertThat(r.headers().allValues("Set-Cookie")).noneMatch(c -> c.startsWith("SESSION="));
		assertThat(anon.cookie("SESSION")).isNull();
	}

	static final List<String> QUERIES = List.of("%FROM cart_items ci%", "%FROM product_options WHERE product_id = ANY%",
			"%FROM settings WHERE key IN%", "%FROM terms WHERE effective_at <= clock_timestamp()%");

	static List<Long> checkoutReads(TestHttp http) throws Exception {
		List<Long> before = new ArrayList<>();
		for (String q : QUERIES) {
			before.add(reads(q));
		}
		get(http, CHECKOUT);
		List<Long> delta = new ArrayList<>();
		for (int i = 0; i < QUERIES.size(); i++) {
			delta.add(reads(QUERIES.get(i)) - before.get(i));
		}
		return delta;
	}

	/** 3-D PD-9: 결제 설정 읽기가 하나 는다. PG 18 의 pg_stat_statements 는 IN 목록을 접어 배송·결제 설정 읽기를 한 항목으로 센다(3-D 9절 12). */
	@Test
	void P3C_20_질의는_다섯이고_줄_수와_무관하다() throws Exception {
		TestHttp anon = f.http();
		add(anon, sellable(1000, 5), 1);
		assertThat(checkoutReads(anon)).containsExactly(1L, 1L, 2L, 1L);
		UUID p = product(f, slug(), 100, true);
		f.sql("INSERT INTO product_options (product_id, name, values) VALUES (?, 'n', to_jsonb(ARRAY(SELECT g::text FROM generate_series(1, 19) g)))", p);
		f.sql("INSERT INTO product_variants (product_id, option_values, stock) SELECT ?, jsonb_build_object('n', g::text), 10 "
				+ "FROM generate_series(1, 19) g", p);
		f.sql("INSERT INTO cart_items (cart_id, variant_id, quantity) SELECT c.id, v.id, 1 FROM carts c, product_variants v "
				+ "WHERE v.product_id = ? AND v.option_values <> '{}'", p);
		assertThat(get(anon, CHECKOUT).get("items")).hasSize(20);
		assertThat(checkoutReads(anon)).containsExactly(1L, 1L, 2L, 1L);
	}
}
