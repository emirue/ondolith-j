package dev.ondolithj.commerce.order;

import static dev.ondolithj.commerce.catalog.ProductsApiTest.product;
import static dev.ondolithj.commerce.catalog.ProductsApiTest.variant;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import fixture.payment.FakeGateway;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.text.Normalizer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * P-406 주문 생성(3-C 스펙 C-9~C-14·C-16·C-20, 2.2·2.3, P3C-4~11·14~16). shop 으로 띄운다. 경쟁 시험은 원시 연결이 잠금을 쥐고
 * 기다림을 pg_locks 로 본다 — 시간에 기대지 않는다. 주문·품목·동의 행은 DELETE 트리거가 막아 TRUNCATE 로 정리한다(C-5).
 * 이 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다 — shop 컨텍스트의 CommerceModule 이 시험 클래스패스까지 스캔한다.
 */
public class OrderApiTest {

	static final String ORDERS = "/api/shop/orders";

	static final String EMPTY = "장바구니가 비었습니다";

	static final String TERMS_CHANGED = "약관이 바뀌었습니다. 다시 확인해 주세요";

	static final String CLOSED = "쇼핑몰이 닫혀 주문할 수 없습니다";

	static final String OVER_LIMIT = "한 번에 주문할 수 있는 금액(20억 원)을 넘습니다. 수량을 줄이세요";

	static final String STOCK_RACE = "재고가 부족한 상품이 있습니다. 장바구니를 다시 확인해 주세요";

	static final String UNSELLABLE = "구매할 수 없는 상품이 있습니다: ";

	static final String PHONE = "숫자와 - 만 쓸 수 있습니다(숫자 8~15개)";

	static final String POSTCODE = "숫자 5자리로 입력하세요";

	static final String UNVERIFIED = "이메일을 확인한 뒤 주문할 수 있습니다";

	static final String VERIFY = "auth.email_verification_required";

	static final String NO_NO = "^\\d{8}-[34679ACDEFGHJKMNPQRTUVWXY]{10}$";

	/** 본문 도우미에서 그 칸을 빼라는 표지(null 은 JSON null 로 싣는다). */
	static final Object ABSENT = new Object();

	static final JsonMapper json = JsonMapper.builder().build();

	static final AtomicInteger SEQ = new AtomicInteger();

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 질의 수를 세려고 pg_stat_statements 를 올린다(CheckoutApiTest 와 같다)
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		f.startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		f.sql("CREATE EXTENSION pg_stat_statements");
		FakeGateway.configure(f);
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	/** 유형 행을 바꾸는 시험(P3C-15 ②)이 있어 시험마다 shop 으로 둔다. 뜬 모드는 바뀌지 않는다(재기동 없음). */
	@BeforeEach
	void shop() throws SQLException {
		f.sql("INSERT INTO settings (key, value) VALUES ('site.type', 'shop') ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value");
	}

	@AfterEach
	void clear() throws SQLException {
		f.sql("TRUNCATE orders, order_items, order_agreements, terms, carts, products, categories CASCADE");
		f.sql("DELETE FROM settings WHERE key LIKE 'shipping.%'");
	}

	static String slug() {
		return "p3c-o-" + SEQ.incrementAndGet();
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	static long count(String sql, Object... params) throws SQLException {
		return Long.parseLong(one(sql, params));
	}

	/** 이름 name 인 공개 상품의 {} 조합(판매 중)을 단가 basePrice·재고 stock 으로. 조합 id. */
	static UUID sellable(String name, int basePrice, int stock) throws SQLException {
		UUID p = product(f, slug(), basePrice, true);
		f.sql("UPDATE products SET name = ? WHERE id = ?", name, p);
		f.sql("UPDATE product_variants SET stock = ? WHERE product_id = ?", stock, p);
		return UUID.fromString(one("SELECT id FROM product_variants WHERE product_id = ?", p));
	}

	/** 옵션 그룹 「색상」(빨강) 하나인 상품의 빨강 조합. SKU 가 있다. */
	static UUID optioned(String name, int basePrice, String sku, int stock) throws SQLException {
		UUID p = product(f, slug(), basePrice, true);
		f.sql("UPDATE products SET name = ? WHERE id = ?", name, p);
		f.sql("INSERT INTO product_options (product_id, name, values) VALUES (?, '색상', '[\"빨강\"]'::jsonb)", p);
		UUID v = variant(f, p, "{\"색상\": \"빨강\"}", stock, 0, true);
		f.sql("UPDATE product_variants SET sku = ? WHERE id = ?", sku, v);
		return v;
	}

	static UUID productOf(UUID variant) throws SQLException {
		return UUID.fromString(one("SELECT product_id FROM product_variants WHERE id = ?", variant));
	}

	static void shipping(long flat, long threshold) throws SQLException {
		f.sql("INSERT INTO settings (key, value) VALUES ('shipping.flat_fee', ?), ('shipping.free_threshold', ?) "
				+ "ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value", Long.toString(flat), Long.toString(threshold));
	}

	/** 시행 시각 effective(SQL 식) 의 약관 한 버전. */
	static UUID terms(String kind, String version, boolean required, String effective) throws SQLException {
		return UUID.fromString(one("INSERT INTO terms (kind, version, body, effective_at, is_required) VALUES (?, ?, '시험 본문', "
				+ effective + ", ?) RETURNING id", kind, version, required));
	}

	static TestHttp guest(UUID variant, int quantity) throws Exception {
		TestHttp http = f.http();
		CheckoutApiTest.add(http, variant, quantity);
		return http;
	}

	record Member(UUID id, String email, TestHttp http) {
	}

	static Member member() throws Exception {
		String email = "p3c-o-" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = f.user(email);
		return new Member(id, email, f.loginAs(email));
	}

	/** 아홉 칸 기본값에 kv(이름·값 짝)를 덮어쓴다. 값이 ABSENT 면 그 칸을 뺀다. */
	static String body(Object... kv) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("orderer_email", "p3c-guest@ondolith.test");
		m.put("orderer_phone", "010-0000-0000");
		m.put("receiver_name", "시험 손님");
		m.put("receiver_phone", "010-0000-0000");
		m.put("postcode", "01234");
		m.put("address1", "시험시 시험로 1");
		m.put("address2", "");
		m.put("delivery_memo", "");
		m.put("agreed_terms", List.of());
		for (int i = 0; i < kv.length; i += 2) {
			if (kv[i + 1] == ABSENT) {
				m.remove((String) kv[i]);
			}
			else {
				m.put((String) kv[i], kv[i + 1]);
			}
		}
		return json.writeValueAsString(m);
	}

	static HttpResponse<String> order(TestHttp http, Object... kv) throws Exception {
		return http.post(ORDERS, body(kv));
	}

	static CompletableFuture<HttpResponse<String>> orderAsync(TestHttp http, Object... kv) throws Exception {
		return http.postAsync(ORDERS, body(kv), Duration.ofSeconds(30));
	}

	static JsonNode created(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
		return json.readTree(r.body());
	}

	static void refused(HttpResponse<String> r, int status, String detail) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
		assertThat(json.readTree(r.body()).get("detail").asString()).isEqualTo(detail);
	}

	/** 422 이고 칸 오류가 그 칸 하나다. */
	static void fieldError(HttpResponse<String> r, String field, String message) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
		JsonNode errors = json.readTree(r.body()).get("errors");
		assertThat(errors.at("/" + field).asString()).as(r.body()).isEqualTo(message);
		assertThat(errors.size()).as(r.body()).isEqualTo(1);
	}

	/** 상품 합계|할인|배송비|합계(응답). */
	static String amounts(JsonNode r) {
		return r.get("subtotal_amount").asLong() + "|" + r.get("discount_amount").asLong() + "|" + r.get("shipping_fee").asLong()
				+ "|" + r.get("total_amount").asLong();
	}

	/** 쓴 것의 지문: 주문·품목·동의 수, 조합마다 재고, 장바구니 줄마다 수량. 거절 앞뒤가 같아야 한다. */
	static String state() throws SQLException {
		return one("SELECT (SELECT count(*) FROM orders) || '|' || (SELECT count(*) FROM order_items) || '|' "
				+ "|| (SELECT count(*) FROM order_agreements) || '|' "
				+ "|| coalesce((SELECT string_agg(id || ':' || stock, ',' ORDER BY id) FROM product_variants), '') || '|' "
				+ "|| coalesce((SELECT string_agg(variant_id || ':' || quantity, ',' ORDER BY variant_id) FROM cart_items), '')");
	}

	/** 품목 스냅샷: 이름|라벨|SKU|단가|수량|소계|할인. */
	static List<String> items(UUID order) throws SQLException {
		List<String> out = new ArrayList<>();
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT product_name || '|' || option_label || '|' || coalesce(sku, 'null') "
						+ "|| '|' || unit_price || '|' || quantity || '|' || line_amount || '|' || discount_amount FROM order_items "
						+ "WHERE order_id = ? ORDER BY product_name")) {
			s.setObject(1, order);
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					out.add(r.getString(1));
				}
			}
		}
		return out;
	}

	static List<String> agreed(UUID order) throws SQLException {
		List<String> out = new ArrayList<>();
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT terms_id FROM order_agreements WHERE order_id = ? ORDER BY terms_id")) {
			s.setObject(1, order);
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					out.add(r.getString(1));
				}
			}
		}
		return out;
	}

	static UUID id(JsonNode created) {
		return UUID.fromString(created.get("id").asString());
	}

	/** 원시 연결이 문장 하나를 돌리고 커밋하지 않은 채 돌려준다(잠금을 쥔다). */
	static Connection hold(String sql, Object... params) throws SQLException {
		Connection c = f.db();
		c.createStatement().execute("SET lock_timeout = '20s'");
		c.setAutoCommit(false);
		try (PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			s.execute();
		}
		return c;
	}

	static long waiters() throws SQLException {
		return count("SELECT count(DISTINCT pid) FROM pg_locks WHERE NOT granted");
	}

	/** 기다리는 연결이 n 개가 되거나 그 요청이 끝날 때까지 본다 — 잠금을 뺀 변이 아래서는 요청이 먼저 끝난다(시한에 기대지 않는 Red). */
	static void awaitWaitersOr(int n, CompletableFuture<?> done) throws Exception {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
		while (waiters() < n && !done.isDone()) {
			if (System.nanoTime() > deadline) {
				throw new AssertionError("10초 안에 기다림 " + n + "개도, 요청의 끝도 없었다");
			}
			Thread.sleep(100);
		}
	}

	static String sessionId(TestHttp http) {
		return new String(Base64.getDecoder().decode(http.cookie("SESSION")), StandardCharsets.UTF_8);
	}

	@SuppressWarnings("unchecked")
	static Session sessionOf(String id) {
		return ((SessionRepository<Session>) f.ctx.getBean(SessionRepository.class)).findById(id);
	}

	static boolean newSessionCookie(HttpResponse<String> r) {
		return r.headers().allValues("Set-Cookie").stream().anyMatch(c -> c.startsWith("SESSION="));
	}

	/** 앱이 보낸 질의 중 like 에 맞는 것의 수(CheckoutApiTest.reads 와 같은 몸). */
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
	void P3C_4_비회원_주문은_201_이고_금액_스냅샷_재고_장바구니_동의가_맞다() throws Exception {
		shipping(3000, 50_000);
		UUID shirt = optioned("티셔츠", 12_000, "P3C-A1", 10);
		UUID cup = sellable("머그컵", 5_000, 10);
		UUID required = terms("시험 이용약관", "v1", true, "now()");
		UUID optional = terms("시험 마케팅", "v1", false, "now()");
		TestHttp anon = guest(shirt, 2);
		CheckoutApiTest.add(anon, cup, 1);
		JsonNode r = created(order(anon, "orderer_email", "P3C-Guest@Ondolith.test", "agreed_terms", List.of(required, optional)));
		// 응답은 금액과 번호뿐이다 — 개인정보를 싣지 않는다(3절)
		List<String> keys = new ArrayList<>();
		r.properties().forEach(e -> keys.add(e.getKey()));
		assertThat(keys).containsExactlyInAnyOrder("id", "order_no", "subtotal_amount", "discount_amount", "shipping_fee",
				"total_amount");
		String no = r.get("order_no").asString();
		assertThat(no).matches(NO_NO);
		// 12,000 × 2 + 5,000 × 1 = 29,000 은 기준액 50,000 아래 — 배송비 3,000 이 합계에 든다(M-9)
		assertThat(amounts(r)).isEqualTo("29000|0|3000|32000");
		UUID id = id(r);
		assertThat(one("SELECT order_no || '|' || coalesce(user_id::text, 'null') || '|' || status || '|' || subtotal_amount || '|' "
				+ "|| discount_amount || '|' || shipping_fee || '|' || total_amount || '|' || orderer_email || '|' || orderer_phone || '|' "
				+ "|| receiver_name || '|' || receiver_phone || '|' || postcode || '|' || address1 || '|' || address2 || '|' "
				+ "|| delivery_memo FROM orders WHERE id = ?", id))
			.isEqualTo(no + "|null|payment_pending|29000|0|3000|32000|p3c-guest@ondolith.test|01000000000|시험 손님|01000000000|01234"
					+ "|시험시 시험로 1||");
		// 옵션 없는 조합의 라벨은 빈 글자(장바구니 화면의 「옵션 없음」이 아니다), SKU 없는 조합은 NULL
		assertThat(items(id)).containsExactly("머그컵||null|5000|1|5000|0", "티셔츠|빨강|P3C-A1|12000|2|24000|0");
		assertThat(one("SELECT o.subtotal_amount = sum(i.line_amount) AND o.discount_amount = sum(i.discount_amount) "
				+ "FROM orders o JOIN order_items i ON i.order_id = o.id WHERE o.id = ? GROUP BY o.id", id)).isEqualTo("t");
		assertThat(one("SELECT stock FROM product_variants WHERE id = ?", shirt)).isEqualTo("8");
		assertThat(one("SELECT stock FROM product_variants WHERE id = ?", cup)).isEqualTo("9");
		// 산 줄은 지우고 장바구니 행은 남긴다
		assertThat(count("SELECT count(*) FROM cart_items")).isZero();
		assertThat(count("SELECT count(*) FROM carts")).isEqualTo(1);
		List<String> want = new ArrayList<>(List.of(required.toString(), optional.toString()));
		Collections.sort(want);
		assertThat(agreed(id)).isEqualTo(want);
	}

	@Test
	void P3C_4_회원_주문은_user_id_와_계정_이메일이다() throws Exception {
		UUID v = sellable("시험 상품", 1000, 5);
		Member m = member();
		CheckoutApiTest.add(m.http(), v, 1);
		// 회원은 본문의 이메일을 보지도 않는다(꼴이 틀려도 422 가 아니다)
		JsonNode r = created(order(m.http(), "orderer_email", "not-an-email"));
		assertThat(one("SELECT user_id || '|' || orderer_email FROM orders WHERE id = ?", id(r))).isEqualTo(m.id() + "|" + m.email());
		assertThat(amounts(r)).isEqualTo("1000|0|0|1000");
	}

	static final List<String> ORDER_QUERIES = List.of("%FROM carts WHERE % FOR UPDATE%", "%FROM settings WHERE key = % FOR SHARE%",
			"%ORDER BY p.id FOR KEY SHARE%", "%ORDER BY v.id FOR NO KEY UPDATE%", "%price_delta AS unit_price%",
			"%FROM product_options WHERE product_id = ANY%", "%FROM settings WHERE key IN%",
			"%FROM terms WHERE effective_at <= clock_timestamp()%", "%INSERT INTO orders%", "%INSERT INTO order_items%",
			"%INSERT INTO order_agreements%", "%UPDATE product_variants v SET stock%", "%DELETE FROM cart_items WHERE id = ANY%");

	static List<Long> orderReads(TestHttp http, UUID terms) throws Exception {
		List<Long> before = new ArrayList<>();
		for (String q : ORDER_QUERIES) {
			before.add(reads(q));
		}
		created(order(http, "agreed_terms", List.of(terms)));
		List<Long> delta = new ArrayList<>();
		for (int i = 0; i < ORDER_QUERIES.size(); i++) {
			delta.add(reads(ORDER_QUERIES.get(i)) - before.get(i));
		}
		return delta;
	}

	@Test
	void P3C_4_질의_수는_줄_1개와_20개에서_같다() throws Exception {
		UUID optional = terms("시험 마케팅", "v1", false, "now()");
		// 3-D PD-9: 결제 설정 판정의 읽기가 배송 설정 읽기와 한 항목으로 접혀 그 칸만 둘이다(PG 18 pg_stat_statements — 3-D 9절 12)
		List<Long> once = ORDER_QUERIES.stream().map(q -> q.equals("%FROM settings WHERE key IN%") ? 2L : 1L).toList();
		assertThat(orderReads(guest(sellable("시험 상품", 1000, 5), 1), optional)).isEqualTo(once);
		TestHttp anon = guest(sellable("시험 상품", 1000, 5), 1);
		UUID p = product(f, slug(), 100, true);
		f.sql("INSERT INTO product_options (product_id, name, values) VALUES (?, 'n', to_jsonb(ARRAY(SELECT g::text FROM generate_series(1, 19) g)))", p);
		f.sql("INSERT INTO product_variants (product_id, option_values, stock) SELECT ?, jsonb_build_object('n', g::text), 10 "
				+ "FROM generate_series(1, 19) g", p);
		f.sql("INSERT INTO cart_items (cart_id, variant_id, quantity) SELECT (SELECT cart_id FROM cart_items LIMIT 1), v.id, 1 "
				+ "FROM product_variants v WHERE v.product_id = ? AND v.option_values <> '{}'", p);
		assertThat(count("SELECT count(*) FROM cart_items")).isEqualTo(20);
		assertThat(orderReads(anon, optional)).isEqualTo(once);
		assertThat(count("SELECT count(*) FROM order_items")).isEqualTo(21);
	}

	@Test
	void P3C_5_금액_상태_주인_칸을_실어도_결과가_같다() throws Exception {
		shipping(3000, 0);
		UUID a = sellable("가 상품", 1000, 10);
		UUID b = sellable("나 상품", 2500, 10);
		TestHttp plain = guest(a, 2);
		CheckoutApiTest.add(plain, b, 1);
		TestHttp forged = guest(a, 2);
		CheckoutApiTest.add(forged, b, 1);
		Member m = member();
		String plainCart = one("SELECT cart_id FROM cart_items ORDER BY created_at LIMIT 1");
		JsonNode p = created(order(plain));
		JsonNode x = created(order(forged, "amount", 1, "price", 1, "unit_price", 1, "discount", 999, "total", 1, "shipping_fee", 0,
				"status", "paid", "order_no", "20260101-AAAAAAAAAA", "user_id", m.id().toString(), "cart_id", plainCart));
		assertThat(amounts(x)).isEqualTo(amounts(p)).isEqualTo("4500|0|3000|7500");
		assertThat(x.get("order_no").asString()).matches(NO_NO).isNotEqualTo("20260101-AAAAAAAAAA");
		String row = "SELECT coalesce(user_id::text, 'null') || '|' || status || '|' || subtotal_amount || '|' || discount_amount || '|' "
				+ "|| shipping_fee || '|' || total_amount || '|' || orderer_email FROM orders WHERE id = ?";
		assertThat(one(row, id(x))).isEqualTo(one(row, id(p))).isEqualTo("null|payment_pending|4500|0|3000|7500|p3c-guest@ondolith.test");
		assertThat(items(id(x))).isEqualTo(items(id(p)));
	}

	@Test
	void P3C_6_주문_뒤_상품을_바꿔도_스냅샷이_그대로() throws Exception {
		UUID v = optioned("티셔츠", 12_000, "P3C-A1", 10);
		UUID p = productOf(v);
		UUID id = id(created(order(guest(v, 2))));
		List<String> before = items(id);
		assertThat(before).containsExactly("티셔츠|빨강|P3C-A1|12000|2|24000|0");
		f.sql("UPDATE products SET name = '바뀐 이름', base_price = 99000 WHERE id = ?", p);
		f.sql("UPDATE product_variants SET price_delta = 500, sku = 'P3C-B2' WHERE id = ?", v);
		// 옵션 그룹 이름을 바꾸면 그 조합은 판매 중지다(3-A2)
		f.sql("UPDATE product_options SET name = '색깔' WHERE product_id = ?", p);
		f.sql("UPDATE product_variants SET is_visible = false WHERE id = ?", v);
		f.sql("UPDATE products SET is_visible = false WHERE id = ?", p);
		assertThat(items(id)).isEqualTo(before);
	}

	@Test
	void P3C_7_살_수_없는_줄은_422_이고_상품명이_있으며_쓴_것이_없다() throws Exception {
		// 숨긴 상품
		UUID hidden = sellable("숨긴 상품", 1000, 5);
		TestHttp a = guest(hidden, 1);
		f.sql("UPDATE products SET is_visible = false WHERE id = ?", productOf(hidden));
		String before = state();
		refused(order(a), 422, UNSELLABLE + "「숨긴 상품」 판매하지 않음");
		assertThat(state()).isEqualTo(before);
		// 판매 중지 조합 — 옵션 라벨을 괄호로 싣는다
		UUID stopped = optioned("티셔츠", 1000, "P3C-S1", 5);
		TestHttp b = guest(stopped, 1);
		f.sql("UPDATE product_variants SET is_visible = false WHERE id = ?", stopped);
		before = state();
		refused(order(b), 422, UNSELLABLE + "「티셔츠」(빨강) 판매하지 않음");
		assertThat(state()).isEqualTo(before);
		// 재고 부족
		UUID few = sellable("모자란 상품", 1000, 5);
		TestHttp c = guest(few, 3);
		f.sql("UPDATE product_variants SET stock = 2 WHERE id = ?", few);
		before = state();
		refused(order(c), 422, UNSELLABLE + "「모자란 상품」 재고 2개");
		assertThat(state()).isEqualTo(before);
		// 재고 0
		UUID none = sellable("품절 상품", 1000, 5);
		TestHttp d = guest(none, 1);
		f.sql("UPDATE product_variants SET stock = 0 WHERE id = ?", none);
		before = state();
		refused(order(d), 422, UNSELLABLE + "「품절 상품」 품절");
		assertThat(state()).isEqualTo(before);
		// 단가 불변식 밖(기본가 + 차액 < 0)
		UUID under = sellable("불변식 상품", 100, 5);
		TestHttp e = guest(under, 1);
		f.sql("UPDATE product_variants SET price_delta = -200 WHERE id = ?", under);
		before = state();
		refused(order(e), 422, UNSELLABLE + "「불변식 상품」 판매하지 않음");
		assertThat(state()).isEqualTo(before);
		// 섞인 장바구니: 좋은 줄은 문구에 없고, 좋은 줄도 사지 않는다
		UUID good = sellable("좋은 상품", 1000, 5);
		TestHttp mixed = guest(good, 1);
		UUID bad = sellable("섞인 품절", 1000, 5);
		CheckoutApiTest.add(mixed, bad, 1);
		f.sql("UPDATE product_variants SET stock = 0 WHERE id = ?", bad);
		before = state();
		refused(order(mixed), 422, UNSELLABLE + "「섞인 품절」 품절");
		assertThat(state()).isEqualTo(before);
		// 넷째부터는 「외 n개」(담은 차례)
		TestHttp many = guest(good, 1);
		for (String name : List.of("가", "나", "다", "라")) {
			UUID v = sellable(name, 1000, 5);
			CheckoutApiTest.add(many, v, 1);
			f.sql("UPDATE product_variants SET stock = 0 WHERE id = ?", v);
		}
		before = state();
		refused(order(many), 422, UNSELLABLE + "「가」 품절, 「나」 품절, 「다」 품절 외 1개");
		assertThat(state()).isEqualTo(before);
		assertThat(count("SELECT count(*) FROM orders")).isZero();
	}

	@Test
	void P3C_7_20억_경계는_정확히_20억이면_201_하나_넘으면_422() throws Exception {
		UUID v = sellable("비싼 상품", 999_999_000, 4);
		shipping(2000, 0);
		assertThat(amounts(created(order(guest(v, 2))))).isEqualTo("1999998000|0|2000|2000000000");
		shipping(2001, 0);
		TestHttp over = guest(v, 2);
		String before = state();
		refused(order(over), 422, OVER_LIMIT);
		assertThat(state()).isEqualTo(before);
		assertThat(count("SELECT count(*) FROM orders")).isEqualTo(1);
	}

	@Test
	void P3C_7_배송_설정이_깨졌으면_500_이고_쓴_것이_없다() throws Exception {
		TestHttp anon = guest(sellable("시험 상품", 1000, 5), 1);
		f.sql("INSERT INTO settings (key, value) VALUES ('shipping.flat_fee', 'abc')");
		String before = state();
		assertThat(order(anon).statusCode()).isEqualTo(500);
		assertThat(state()).isEqualTo(before);
	}

	/** 스펙 P3C-8: 원시 연결이 조합 행을 쥔 동안 둘이 기다리고, 놓으면 하나만 산다. 진 쪽은 재고 거절이다. */
	@Test
	@Timeout(60)
	void P3C_8_재고_1_에_동시_주문_둘은_201_하나_422_하나() throws Exception {
		UUID v = sellable("마지막 하나", 1000, 1);
		TestHttp a = guest(v, 1);
		TestHttp b = guest(v, 1);
		CompletableFuture<HttpResponse<String>> ra;
		CompletableFuture<HttpResponse<String>> rb;
		try (Connection c = hold("SELECT 1 FROM product_variants WHERE id = ? FOR NO KEY UPDATE", v)) {
			ra = orderAsync(a);
			rb = orderAsync(b);
			f.awaitLockWaiters(2);
			c.commit();
		}
		List<HttpResponse<String>> rs = List.of(ra.get(), rb.get());
		assertThat(rs.stream().map(HttpResponse::statusCode).sorted().toList()).as(rs.toString()).containsExactly(201, 422);
		String detail = json.readTree(rs.stream().filter(r -> r.statusCode() == 422).findFirst().orElseThrow().body()).get("detail")
			.asString();
		assertThat(detail).containsAnyOf("품절", "재고");
		assertThat(one("SELECT stock FROM product_variants WHERE id = ?", v)).isEqualTo("0");
		assertThat(count("SELECT count(*) FROM orders")).isEqualTo(1);
	}

	@Test
	void P3C_9_같은_요청을_두_번_보내면_둘째는_409() throws Exception {
		TestHttp anon = guest(sellable("시험 상품", 1000, 5), 1);
		created(order(anon));
		refused(order(anon), 409, EMPTY);
		assertThat(count("SELECT count(*) FROM orders")).isEqualTo(1);
	}

	/** 조합 행을 쥐므로 장바구니 잠금이 있든 없든 기다림이 둘이다 — 한 겹을 뺀 변이 아래서도 시한에 걸리지 않는다(스펙 P3C-9). */
	@Test
	@Timeout(60)
	void P3C_9_두_번_누름은_주문_하나() throws Exception {
		UUID v = sellable("시험 상품", 1000, 10);
		TestHttp anon = guest(v, 1);
		CompletableFuture<HttpResponse<String>> first;
		CompletableFuture<HttpResponse<String>> second;
		try (Connection c = hold("SELECT 1 FROM product_variants WHERE id = ? FOR NO KEY UPDATE", v)) {
			first = orderAsync(anon);
			second = orderAsync(anon);
			f.awaitLockWaiters(2);
			c.commit();
		}
		List<HttpResponse<String>> rs = List.of(first.get(), second.get());
		assertThat(rs.stream().map(HttpResponse::statusCode).sorted().toList()).as(rs.toString()).containsExactly(201, 409);
		refused(rs.stream().filter(r -> r.statusCode() == 409).findFirst().orElseThrow(), 409, EMPTY);
		assertThat(count("SELECT count(*) FROM orders")).isEqualTo(1);
		assertThat(one("SELECT stock FROM product_variants WHERE id = ?", v)).isEqualTo("9");
	}

	/** 주문이 조합 잠금에서 기다리는 동안 담기는 장바구니 행에서 기다린다 — 주문에 들지 않고 남는다(C-9 ①). */
	@Test
	@Timeout(60)
	void P3C_9_주문_중_담은_줄은_주문에_들지_않고_장바구니에_남는다() throws Exception {
		UUID a = sellable("가 상품", 1000, 10);
		UUID b = sellable("나 상품", 2000, 10);
		TestHttp anon = guest(a, 1);
		CompletableFuture<HttpResponse<String>> ordering;
		CompletableFuture<HttpResponse<String>> adding;
		try (Connection c = hold("SELECT 1 FROM product_variants WHERE id = ? FOR NO KEY UPDATE", a)) {
			ordering = orderAsync(anon);
			f.awaitLockWaiters(1);
			adding = anon.postAsync("/api/shop/cart/items", "{\"variant_id\":\"" + b + "\",\"quantity\":1}", Duration.ofSeconds(30));
			awaitWaitersOr(2, adding);
			c.commit();
		}
		JsonNode r = created(ordering.get());
		assertThat(adding.get().statusCode()).as(adding.get().body()).isEqualTo(204);
		assertThat(items(id(r))).containsExactly("가 상품||null|1000|1|1000|0");
		assertThat(one("SELECT string_agg(variant_id || ':' || quantity, ',') FROM cart_items")).isEqualTo(b + ":1");
		assertThat(one("SELECT stock FROM product_variants WHERE id = ?", b)).isEqualTo("10");
	}

	@Test
	void P3C_10_필수_미동의는_422_errors_agreed_terms() throws Exception {
		terms("시험 이용약관", "v1", true, "now()");
		UUID optional = terms("시험 마케팅", "v1", false, "now()");
		TestHttp anon = guest(sellable("시험 상품", 1000, 5), 1);
		String before = state();
		fieldError(order(anon), "agreed_terms", "필수 약관에 동의해 주세요");
		fieldError(order(anon, "agreed_terms", List.of(optional)), "agreed_terms", "필수 약관에 동의해 주세요");
		assertThat(state()).isEqualTo(before);
	}

	@Test
	void P3C_10_주문서를_읽은_뒤_새_버전이_시행되면_옛_버전_id_는_409() throws Exception {
		UUID old = terms("시험 마케팅", "v1", false, "now()");
		TestHttp anon = guest(sellable("시험 상품", 1000, 5), 1);
		assertThat(CheckoutApiTest.get(anon, CheckoutApiTest.CHECKOUT).at("/terms/0/id").asString()).isEqualTo(old.toString());
		UUID current = terms("시험 마케팅", "v2", false, "now()");
		String before = state();
		refused(order(anon, "agreed_terms", List.of(old)), 409, TERMS_CHANGED);
		// 필수 종류도 같다 — 새 필수본에 동의했어도 옛 버전이 섞이면 409
		UUID requiredOld = terms("시험 이용약관", "v1", true, "now()");
		UUID requiredNew = terms("시험 이용약관", "v2", true, "now()");
		refused(order(anon, "agreed_terms", List.of(requiredNew, requiredOld, current)), 409, TERMS_CHANGED);
		assertThat(state()).isEqualTo(before);
	}

	@Test
	void P3C_10_시행_전_버전과_없는_id_는_409() throws Exception {
		terms("시험 마케팅", "v1", false, "now()");
		UUID future = terms("시험 마케팅", "v2", false, "now() + interval '1 day'");
		TestHttp anon = guest(sellable("시험 상품", 1000, 5), 1);
		String before = state();
		refused(order(anon, "agreed_terms", List.of(future)), 409, TERMS_CHANGED);
		refused(order(anon, "agreed_terms", List.of(UUID.randomUUID())), 409, TERMS_CHANGED);
		assertThat(state()).isEqualTo(before);
	}

	@Test
	void P3C_10_선택_약관은_동의하면_기록되고_하지_않아도_201() throws Exception {
		UUID required = terms("시험 이용약관", "v1", true, "now()");
		UUID optional = terms("시험 마케팅", "v1", false, "now()");
		UUID v = sellable("시험 상품", 1000, 5);
		// 같은 id 를 두 번 보내도 한 행이다
		UUID both = id(created(order(guest(v, 1), "agreed_terms", List.of(optional, required, optional))));
		List<String> want = new ArrayList<>(List.of(required.toString(), optional.toString()));
		Collections.sort(want);
		assertThat(agreed(both)).isEqualTo(want);
		UUID only = id(created(order(guest(v, 1), "agreed_terms", List.of(required))));
		assertThat(agreed(only)).containsExactly(required.toString());
	}

	@Test
	void P3C_10_약관이_없으면_빈_목록으로_201() throws Exception {
		UUID v = sellable("시험 상품", 1000, 5);
		// 칸이 빠지거나 null 이면 빈 목록이다(3-C 실측 9)
		assertThat(agreed(id(created(order(guest(v, 1), "agreed_terms", ABSENT))))).isEmpty();
		assertThat(agreed(id(created(order(guest(v, 1), "agreed_terms", null))))).isEmpty();
		assertThat(agreed(id(created(order(guest(v, 1)))))).isEmpty();
	}

	@Test
	void P3C_10_필수에서_선택으로_개정한_종류는_옛_필수본을_요구하지_않는다() throws Exception {
		terms("시험 이용약관", "v1", true, "now()");
		UUID now = terms("시험 이용약관", "v2", false, "now()");
		TestHttp anon = guest(sellable("시험 상품", 1000, 5), 1);
		assertThat(agreed(id(created(order(anon))))).isEmpty();
		assertThat(agreed(id(created(order(guest(sellable("시험 상품", 1000, 5), 1), "agreed_terms", List.of(now))))))
			.containsExactly(now.toString());
	}

	/** 폐기(SQL — R-11): 폐기된 필수 종류는 요구하지 않고, 폐기된 id 는 409, 가장 늦은 버전을 폐기하면 앞 버전이 시행 중이다(I-5). */
	@Test
	void P3C_10_폐기된_필수_종류는_요구하지_않고_폐기된_버전은_409_이며_가장_늦은_버전을_폐기하면_앞_버전이_시행_중() throws Exception {
		UUID gone = terms("폐기 약관", "v1", true, "now()");
		f.sql("UPDATE terms SET retired_at = now() WHERE id = ?", gone);
		UUID v = sellable("시험 상품", 1000, 10);
		created(order(guest(v, 1)));
		TestHttp anon = guest(v, 1);
		String before = state();
		refused(order(anon, "agreed_terms", List.of(gone)), 409, TERMS_CHANGED);
		UUID first = terms("시험 이용약관", "v1", true, "now()");
		UUID latest = terms("시험 이용약관", "v2", true, "now()");
		f.sql("UPDATE terms SET retired_at = now() WHERE id = ?", latest);
		refused(order(anon, "agreed_terms", List.of(latest)), 409, TERMS_CHANGED);
		assertThat(state()).isEqualTo(before);
		assertThat(agreed(id(created(order(anon, "agreed_terms", List.of(first)))))).containsExactly(first.toString());
	}

	@Test
	void P3C_10_agreed_terms_51개는_422_이고_50개는_칸_오류가_아니다() throws Exception {
		TestHttp anon = guest(sellable("시험 상품", 1000, 5), 1);
		List<UUID> fifty = new ArrayList<>();
		for (int i = 0; i < 50; i++) {
			fifty.add(UUID.randomUUID());
		}
		List<UUID> fiftyOne = new ArrayList<>(fifty);
		fiftyOne.add(UUID.randomUUID());
		String before = state();
		fieldError(order(anon, "agreed_terms", fiftyOne), "agreed_terms", "약관은 50개까지 보낼 수 있습니다");
		refused(order(anon, "agreed_terms", fifty), 409, TERMS_CHANGED);
		assertThat(state()).isEqualTo(before);
	}

	/**
	 * 조합 잠금을 기다린 사이 새 필수본이 시행되면 그것을 본다 — 시행 판정은 now()(트랜잭션 시작)가 아니라 clock_timestamp() 다(M-4, 3-C 실측
	 * 10 의 뒤 절반).
	 */
	@Test
	@Timeout(60)
	void P3C_10_조합_잠금을_기다린_사이_시행된_새_버전이면_옛_id_는_409() throws Exception {
		UUID old = terms("시험 이용약관", "v1", true, "now()");
		UUID v = sellable("시험 상품", 1000, 5);
		TestHttp anon = guest(v, 1);
		String before = state();
		CompletableFuture<HttpResponse<String>> r;
		try (Connection c = hold("SELECT 1 FROM product_variants WHERE id = ? FOR NO KEY UPDATE", v)) {
			r = orderAsync(anon, "agreed_terms", List.of(old));
			f.awaitLockWaiters(1);
			terms("시험 이용약관", "v2", true, "now()");
			c.commit();
		}
		refused(r.get(), 409, TERMS_CHANGED);
		assertThat(state()).isEqualTo(before);
	}

	@Test
	void P3C_11_칸마다_빈_값_상한_제어_문자는_422() throws Exception {
		TestHttp anon = guest(sellable("시험 상품", 1000, 5), 1);
		String before = state();
		Object[][] cases = { { "orderer_email", "", "필수입니다" }, { "orderer_email", null, "필수입니다" },
				{ "orderer_email", "a".repeat(241) + "@ondolith.test", "254자 이하" },
				{ "orderer_email", "p3c\u0001@ondolith.test", "이메일 형식이 아닙니다" }, { "orderer_phone", "", PHONE },
				{ "orderer_phone", null, PHONE }, { "orderer_phone", "010-0000\u0000-0000", PHONE }, { "receiver_phone", "", PHONE },
				{ "receiver_name", "", "필수입니다" }, { "receiver_name", null, "필수입니다" }, { "receiver_name", " ​ ", "필수입니다" },
				{ "receiver_name", "가".repeat(101), "100자 이하" }, { "receiver_name", "시험\u0000손님", "쓸 수 없는 문자가 있습니다" },
				{ "postcode", "", POSTCODE }, { "postcode", null, POSTCODE }, { "address1", "", "필수입니다" },
				{ "address1", "가".repeat(201), "200자 이하" }, { "address1", "시험시\n시험로", "쓸 수 없는 문자가 있습니다" },
				{ "address2", "가".repeat(201), "200자 이하" }, { "address2", "101동\u0007", "쓸 수 없는 문자가 있습니다" },
				{ "delivery_memo", "가".repeat(201), "200자 이하" }, { "delivery_memo", "문\r\n앞", "쓸 수 없는 문자가 있습니다" } };
		for (Object[] c : cases) {
			fieldError(order(anon, c[0], c[1]), (String) c[0], (String) c[2]);
		}
		// 칸 오류는 한 번에 모인다
		HttpResponse<String> all = order(anon, "receiver_name", "", "postcode", "1", "orderer_phone", "x");
		assertThat(all.statusCode()).isEqualTo(422);
		List<String> fields = new ArrayList<>();
		json.readTree(all.body()).get("errors").properties().forEach(e -> fields.add(e.getKey()));
		assertThat(fields).containsExactlyInAnyOrder("receiver_name", "postcode", "orderer_phone");
		assertThat(state()).isEqualTo(before);
		// 선택 칸은 비우거나 빼도 된다 — 빈 글자로 저장
		JsonNode r = created(order(anon, "address2", ABSENT, "delivery_memo", null));
		assertThat(one("SELECT address2 || '|' || delivery_memo || '|' || length(address2) FROM orders WHERE id = ?", id(r)))
			.isEqualTo("||0");
	}

	@Test
	void P3C_11_전화_꼴과_우편번호와_이메일_꼴은_422_이고_전화는_숫자만_저장() throws Exception {
		TestHttp anon = guest(sellable("시험 상품", 1000, 5), 1);
		String before = state();
		for (String field : List.of("orderer_phone", "receiver_phone")) {
			for (String bad : List.of("+82-10-1234-5678", "010 1234 5678", "010-1234-567a", "0101234", "0101234567890123",
					"0-1-2-3-4-5-6-7-8-9-0", "０１０-１２３４-５６７８")) {
				fieldError(order(anon, field, bad), field, PHONE);
			}
		}
		for (String bad : List.of("1234", "123456", "1234a", "０１２３４")) {
			fieldError(order(anon, "postcode", bad), "postcode", POSTCODE);
		}
		fieldError(order(anon, "orderer_email", "not-an-email"), "orderer_email", "이메일 형식이 아닙니다");
		assertThat(state()).isEqualTo(before);
		// 숫자만 저장한다(M-1) — 3-F 비회원 조회가 그대로 견준다. 숫자 8개·15개는 경계 안
		JsonNode r = created(order(anon, "orderer_phone", " 010-1234-5678 ", "receiver_phone", "02-123-4567"));
		assertThat(one("SELECT orderer_phone || '|' || receiver_phone FROM orders WHERE id = ?", id(r)))
			.isEqualTo("01012345678|021234567");
		JsonNode edge = created(order(guest(sellable("시험 상품", 1000, 5), 1), "orderer_phone", "1234-5678", "receiver_phone",
				"123456789012345"));
		assertThat(one("SELECT orderer_phone || '|' || receiver_phone FROM orders WHERE id = ?", id(edge)))
			.isEqualTo("12345678|123456789012345");
	}

	@Test
	void P3C_11_NFD_이름은_NFC_로_저장() throws Exception {
		String name = Normalizer.normalize("시험 손님", Normalizer.Form.NFD);
		String address = Normalizer.normalize("시험시 시험로 1", Normalizer.Form.NFD);
		assertThat(name).isNotEqualTo("시험 손님");
		JsonNode r = created(order(guest(sellable("시험 상품", 1000, 5), 1), "receiver_name", "  " + name + " ", "address1", address,
				"address2", Normalizer.normalize(" 101동 ", Normalizer.Form.NFD)));
		assertThat(one("SELECT receiver_name || '|' || address1 || '|' || address2 FROM orders WHERE id = ?", id(r)))
			.isEqualTo("시험 손님|시험시 시험로 1|101동");
	}

	/** 9절 9: agreed_terms 의 원소가 UUID 꼴이 아니면 본문 읽기에서 막힌다 — 쓴 것이 없다. */
	@Test
	void P3C_11_agreed_terms_원소가_UUID_가_아니면_400() throws Exception {
		TestHttp anon = guest(sellable("시험 상품", 1000, 5), 1);
		String before = state();
		assertThat(order(anon, "agreed_terms", List.of("x")).statusCode()).isEqualTo(400);
		assertThat(state()).isEqualTo(before);
	}

	/** IDOR(D86 2.6): 주인은 세션·로그인이 정하고 본문의 cart_id·user_id 는 읽지 않는다. */
	@Test
	void P3C_14_본문의_cart_id_user_id_는_무시하고_내_장바구니로_만든다() throws Exception {
		UUID va = sellable("가 상품", 1000, 5);
		UUID vb = sellable("나 상품", 2000, 5);
		UUID vc = sellable("다 상품", 3000, 5);
		TestHttp a = guest(va, 1);
		guest(vb, 1);
		Member c = member();
		CheckoutApiTest.add(c.http(), vc, 1);
		String bCart = one("SELECT cart_id FROM cart_items WHERE variant_id = ?", vb);
		String others = "SELECT string_agg(ci.variant_id || ':' || ci.quantity || ':' || v.stock, ',' ORDER BY ci.variant_id) "
				+ "FROM cart_items ci JOIN product_variants v ON v.id = ci.variant_id WHERE ci.variant_id <> ?";
		String before = one(others, va);
		JsonNode r = created(order(a, "cart_id", bCart, "user_id", c.id().toString()));
		assertThat(items(id(r))).containsExactly("가 상품||null|1000|1|1000|0");
		assertThat(one("SELECT coalesce(user_id::text, 'null') FROM orders WHERE id = ?", id(r))).isEqualTo("null");
		assertThat(one(others, va)).isEqualTo(before);
		// 내 장바구니가 비었으면 남의 것을 실어도 409
		refused(order(a, "cart_id", bCart, "user_id", c.id().toString()), 409, EMPTY);
		assertThat(one(others, va)).isEqualTo(before);
		assertThat(count("SELECT count(*) FROM orders")).isEqualTo(1);
	}

	/** 경쟁 ②(스펙 P3C-15): 전환이 유형 행을 쥔 채 cms 로 커밋하면, 공유 잠금에서 기다린 주문은 새 판을 읽어 409 다. */
	@Test
	@Timeout(60)
	void P3C_15_site_type_이_cms_로_바뀌는_중이면_주문은_기다린_뒤_409() throws Exception {
		TestHttp anon = guest(sellable("시험 상품", 1000, 5), 1);
		String before = state();
		CompletableFuture<HttpResponse<String>> r;
		try {
			try (Connection c = hold("UPDATE settings SET value = 'cms' WHERE key = 'site.type'")) {
				r = orderAsync(anon);
				awaitWaitersOr(1, r);
				c.commit();
			}
			refused(r.get(), 409, CLOSED);
			assertThat(state()).isEqualTo(before);
		}
		finally {
			shop();
		}
	}

	/**
	 * 스펙 P3C-16 경쟁: 지우기가 상품 행을 쥔 동안 주문은 상품 잠금에서 기다리고, 지우기가 커밋되면 줄이 사라져 409 다. 원시 연결의 DELETE 예외를
	 * 잡지 않는다 — 교착의 희생자는 그쪽일 수 있다(M-10, 3-C 실측 14).
	 */
	@Test
	@Timeout(60)
	void P3C_16_상품_지우기가_상품을_쥔_동안_주문은_기다리고_지우기가_커밋되면_409_이며_어느_쪽도_40P01_이_아니다() throws Exception {
		UUID v = sellable("지울 상품", 1000, 5);
		UUID p = productOf(v);
		TestHttp anon = guest(v, 1);
		CompletableFuture<HttpResponse<String>> r;
		try (Connection c = hold("SELECT 1 FROM products WHERE id = ? FOR UPDATE", p)) {
			r = orderAsync(anon);
			f.awaitLockWaiters(1);
			try (PreparedStatement d = c.prepareStatement("DELETE FROM products WHERE id = ?")) {
				d.setObject(1, p);
				assertThat(d.executeUpdate()).isEqualTo(1);
			}
			c.commit();
		}
		refused(r.get(), 409, EMPTY);
		assertThat(count("SELECT count(*) FROM products WHERE id = ?", p)).isZero();
		assertThat(count("SELECT count(*) FROM orders")).isZero();
	}

	/** Review Focus 1: 주문서의 금액은 안내일 뿐이다 — 주문은 POST 때의 값으로 만든다(R-5). */
	@Test
	void 주문서를_읽은_뒤_기본가가_바뀌면_주문은_새_값이다() throws Exception {
		UUID v = sellable("시험 상품", 10_000, 5);
		TestHttp anon = guest(v, 1);
		assertThat(CheckoutApiTest.get(anon, CheckoutApiTest.CHECKOUT).get("subtotal_amount").asLong()).isEqualTo(10_000);
		f.sql("UPDATE products SET base_price = 12000 WHERE id = ?", productOf(v));
		assertThat(amounts(created(order(anon)))).isEqualTo("12000|0|0|12000");
	}

	/** Review Focus 3: 우편번호는 글자다 — 숫자로 바뀌어 1234 가 되지 않는다. */
	@Test
	void 우편번호의_앞자리_0_이_남는다() throws Exception {
		JsonNode r = created(order(guest(sellable("시험 상품", 1000, 5), 1), "postcode", "01234"));
		assertThat(one("SELECT postcode FROM orders WHERE id = ?", id(r))).isEqualTo("01234");
	}

	/**
	 * C-16·P3C-11: 합계 CHECK 를 어기게 하는 시험 트리거로 DB 오류를 낸다. 서버 출력에는 SQLState·제약 이름 한 줄뿐이고 주문자 이메일·전화·주소가
	 * 없다(CHECK 위반 메시지 「Failing row contains」에 행 값이 든다 — 3-C 실측 11).
	 */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void P3C_11_DB_오류는_500_이고_출력에_이메일_전화_주소가_없다(CapturedOutput out) throws Exception {
		TestHttp anon = guest(sellable("시험 상품", 1000, 5), 1);
		String before = state();
		f.sql("CREATE FUNCTION p3c_bump() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN NEW.total_amount := NEW.total_amount + 1; "
				+ "RETURN NEW; END $$");
		HttpResponse<String> r;
		try {
			f.sql("CREATE TRIGGER p3c_bump BEFORE INSERT ON orders FOR EACH ROW EXECUTE FUNCTION p3c_bump()");
			r = order(anon, "orderer_email", "p3c-leak@ondolith.test", "orderer_phone", "010-9876-5432", "receiver_phone",
					"010-9876-5432", "address1", "시험시 누출로 77", "address2", "누출동 88호");
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS p3c_bump ON orders");
			f.sql("DROP FUNCTION IF EXISTS p3c_bump()");
		}
		assertThat(r.statusCode()).as(r.body()).isEqualTo(500);
		assertThat(state()).isEqualTo(before);
		for (String secret : List.of("p3c-leak@ondolith.test", "010-9876-5432", "01098765432", "누출로 77", "누출동 88호")) {
			assertThat(out.getAll()).as(secret).doesNotContain(secret);
			assertThat(r.body()).as(secret).doesNotContain(secret);
		}
		assertThat(out.getAll().lines().filter(l -> l.contains("주문을 만들지 못했습니다: SQLState=")).toList()).singleElement()
			.asString().contains("ERROR").endsWith("주문을 만들지 못했습니다: SQLState=23514 제약=orders_total_check");
	}

	@Test
	void P3C_12_인증_필수_켬에_인증_전_회원은_403_이고_쓴_것이_없다() throws Exception {
		Member m = member();
		CheckoutApiTest.add(m.http(), sellable("시험 상품", 1000, 5), 1);
		// 로그인 뒤 인증이 풀린 계정(설정이 없으면 인증 필수 켬)
		f.sql("UPDATE users SET email_verified_at = NULL WHERE id = ?", m.id());
		String before = state();
		refused(order(m.http()), 403, UNVERIFIED);
		assertThat(state()).isEqualTo(before);
	}

	@Test
	void P3C_12_인증_필수_끔이면_201() throws Exception {
		Member m = member();
		CheckoutApiTest.add(m.http(), sellable("시험 상품", 1000, 5), 1);
		f.sql("UPDATE users SET email_verified_at = NULL WHERE id = ?", m.id());
		f.sql("INSERT INTO settings (key, value) VALUES (?, 'false')", VERIFY);
		try {
			created(order(m.http()));
		}
		finally {
			f.sql("DELETE FROM settings WHERE key = ?", VERIFY);
		}
	}

	/** C-13: 심어 둔 세션으로 남의 주문 뒤를 따라가지 못하게 비회원 주문의 커밋 뒤 세션 ID 를 바꾼다. 장바구니 키는 남는다. */
	@Test
	void P3C_13_비회원_201_뒤_세션_ID_가_바뀌고_키가_남으며_옛_ID_로는_못_읽는다() throws Exception {
		TestHttp anon = guest(sellable("시험 상품", 1000, 5), 1);
		String old = sessionId(anon);
		HttpResponse<String> r = order(anon);
		created(r);
		assertThat(newSessionCookie(r)).isTrue();
		String now = sessionId(anon);
		assertThat(now).isNotEqualTo(old);
		assertThat((String) sessionOf(now).getAttribute("ondolithj.cart_key")).isNotNull();
		assertThat(sessionOf(old)).isNull();
		assertThat(count("SELECT count(*) FROM spring_session WHERE session_id = ?", old)).isZero();
	}

	@Test
	void P3C_13_회원_주문과_모든_거절은_세션_ID_를_바꾸지_않는다() throws Exception {
		Member m = member();
		CheckoutApiTest.add(m.http(), sellable("시험 상품", 1000, 5), 1);
		String member = sessionId(m.http());
		HttpResponse<String> mine = order(m.http());
		created(mine);
		assertThat(newSessionCookie(mine)).isFalse();
		assertThat(sessionId(m.http())).isEqualTo(member);
		UUID few = sellable("모자란 상품", 1000, 5);
		TestHttp anon = guest(few, 3);
		String guest = sessionId(anon);
		List<HttpResponse<String>> refusals = new ArrayList<>();
		refusals.add(order(anon, "postcode", "1"));
		refusals.add(order(anon, "agreed_terms", List.of(UUID.randomUUID())));
		f.sql("UPDATE product_variants SET stock = 2 WHERE id = ?", few);
		refusals.add(order(anon));
		assertThat(refusals.stream().map(HttpResponse::statusCode).toList()).containsExactly(422, 409, 422);
		for (HttpResponse<String> r : refusals) {
			assertThat(newSessionCookie(r)).as(r.body()).isFalse();
		}
		assertThat(sessionId(anon)).isEqualTo(guest);
		assertThat(sessionOf(guest)).isNotNull();
	}

	@Test
	void P3C_13_키_없는_익명은_409_이고_세션을_만들지_않는다() throws Exception {
		long sessions = f.sessions();
		TestHttp anon = f.http();
		HttpResponse<String> r = order(anon);
		refused(r, 409, EMPTY);
		assertThat(newSessionCookie(r)).isFalse();
		assertThat(anon.cookie("SESSION")).isNull();
		assertThat(f.sessions()).isEqualTo(sessions);
	}
}
