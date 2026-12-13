package dev.ondolithj.commerce.payment;

import static dev.ondolithj.commerce.payment.RefundFixture.ledgerHolds;
import static dev.ondolithj.commerce.payment.RefundFixture.placed;
import static dev.ondolithj.commerce.payment.RefundFixture.variant;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.ADMIN;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.JSON;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.SHOP;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.expect;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.field;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.json;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.key;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.refused;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import dev.ondolithj.commerce.payment.RefundFixture.Line;
import dev.ondolithj.commerce.payment.RefundFixture.Placed;
import fixture.payment.FakeGateway;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import tools.jackson.databind.JsonNode;

/**
 * 고를 조합·교환 요청 P-512·수거 확인·거부(3-H2 스펙 PX-2~8·21·22, 2.2·2.3, P3H2-2(a)·3·4·12(교환 경로)·14(a — 셋)). 주문은 SQL 행이고 새 조합은
 * RefundFixture.variant(품목 상품에 노출 조합 하나)다. 재고를 보는 시험은 교환을 P-512 로 만든다 — exchangeRow 는 재고를 잡지 않는다(Task 1 넘김).
 * 경쟁은 원시 연결이 주문(또는 조합) 행을 쥐고 pg_locks 로 기다림을 본 뒤 놓는다. 결제 설정은 주문 생성 경쟁 하나만 켠다.
 */
class ExchangeRequestApiTest {

	static final String NOT_DELIVERED = "배송 완료된 주문만 교환을 요청할 수 있습니다";

	static final String CONFIRMED = "구매확정된 주문은 교환할 수 없습니다";

	static final String AGAIN = "이미 교환한 품목입니다";

	static final String OTHER_PRODUCT = "교환은 같은 상품의 다른 옵션으로만 됩니다";

	static final String PICK = "교환할 품목·옵션·수량을 고르세요";

	static final String REMAINING = "남은 수량을 넘습니다";

	static final String REASON = "사유를 1~500자로 적어 주세요";

	static final String SAME = "지금과 다른 옵션을 고르세요";

	static final String NO_STOCK = "선택하신 옵션의 재고가 부족합니다";

	static final String NOT_YET = "더 비싼 옵션으로의 교환은 아직 받지 않습니다";

	static final String TOO_BIG = "차액이 너무 큽니다";

	static final String CHANGED = "교환 상태가 이미 바뀌었습니다";

	static final String NO_REJECT = "수거한 교환은 거부할 수 없습니다";

	static final String STOCK_RACE = "재고가 부족한 상품이 있습니다. 장바구니를 다시 확인해 주세요";

	static final String GHOST = "20261215-P3GYYYYYYY";

	static final AtomicInteger SEQ = new AtomicInteger();

	static AuthFixture f;

	static TestHttp operator;

	static TestHttp refundOnly;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		f.startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		f.sql("INSERT INTO roles (key, name) VALUES ('p3h2_refund', '시험')");
		f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
				+ "WHERE r.key = 'p3h2_refund' AND p.key IN ('admin.access', 'order.view', 'order.refund')");
		operator = login("operator");
		refundOnly = login("p3h2_refund");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@AfterEach
	void clear() throws SQLException {
		f.sql("TRUNCATE orders, products, carts CASCADE");
		f.sql("DELETE FROM settings WHERE key LIKE 'order.return_%' OR key LIKE 'payment.%'");
	}

	static TestHttp login(String role) throws Exception {
		String email = "p3h2-a" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, role);
		return f.loginAs(email);
	}

	record Member(UUID id, TestHttp http) {
	}

	static Member member() throws Exception {
		String email = "p3h2-m" + SEQ.incrementAndGet() + "@ondolith.test";
		return new Member(f.user(email), f.loginAs(email));
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	static long num(String sql, Object... params) throws SQLException {
		return Long.parseLong(one(sql, params));
	}

	static Placed delivered(Member m, Line... lines) throws SQLException {
		return placed(f, "delivered", m.id(), false, 0, lines);
	}

	/** 품목의 조합(placed 가 만든 {} 조합, 재고 10). */
	static UUID itemVariant(UUID item) throws SQLException {
		return UUID.fromString(one("SELECT variant_id FROM order_items WHERE id = ?", item));
	}

	static long stock(UUID variant) throws SQLException {
		return num("SELECT stock FROM product_variants WHERE id = ?", variant);
	}

	/** RefundFixture.variant 의 옵션 글자(상품에 옵션 그룹이 없어 값 하나 — Options.label). */
	static String label(UUID variant) throws SQLException {
		return one("SELECT option_values->>'색상' FROM product_variants WHERE id = ?", variant);
	}

	/** null 인 칸은 싣지 않는다. */
	static String body(UUID item, Object quantity, UUID variant, String reason) {
		Map<String, Object> b = new LinkedHashMap<>();
		if (item != null) {
			b.put("order_item_id", item.toString());
		}
		if (quantity != null) {
			b.put("quantity", quantity);
		}
		if (variant != null) {
			b.put("variant_id", variant.toString());
		}
		if (reason != null) {
			b.put("reason", reason);
		}
		return JSON.writeValueAsString(b);
	}

	static String asks(Placed p) {
		return SHOP + p.orderNo() + "/exchanges";
	}

	static HttpResponse<String> ask(TestHttp http, Placed p, UUID item, Object quantity, UUID variant, String reason) throws Exception {
		return http.post(asks(p), body(item, quantity, variant, reason));
	}

	static String optionsPath(Placed p, UUID item) {
		return SHOP + p.orderNo() + "/items/" + item + "/exchange-options";
	}

	static HttpResponse<String> options(TestHttp http, Placed p, UUID item) throws Exception {
		return http.get(optionsPath(p, item));
	}

	/** 201 이고 칸이 return_id·price_difference 둘, 차액이 diff 다. 교환 id. */
	static UUID created(HttpResponse<String> r, long diff) {
		JsonNode b = json(r, 201);
		assertThat(b.propertyNames()).containsExactlyInAnyOrder("return_id", "price_difference");
		assertThat(b.get("price_difference").asLong()).as(r.body()).isEqualTo(diff);
		return UUID.fromString(b.get("return_id").asString());
	}

	static String path(Placed p, UUID exchange, String action) {
		return ADMIN + p.orderNo() + "/exchanges/" + exchange + "/" + action;
	}

	static HttpResponse<String> collect(TestHttp http, Placed p, UUID exchange) throws Exception {
		return http.post(path(p, exchange, "collect"), "");
	}

	static HttpResponse<String> reject(TestHttp http, Placed p, UUID exchange, String reason) throws Exception {
		Map<String, Object> b = new LinkedHashMap<>();
		b.put("reason", reason);
		return http.post(path(p, exchange, "reject"), JSON.writeValueAsString(b));
	}

	static String status(Placed p) throws SQLException {
		return one("SELECT status FROM orders WHERE id = ?", p.orderId());
	}

	static long exchanges(Placed p) throws SQLException {
		return num("SELECT count(*) FROM returns WHERE order_id = ?", p.orderId());
	}

	/** 「종류|상태|사유|거부 사유|새 조합|옵션 글자|차액|귀책|배송비 정책|배송비」. */
	static String row(UUID exchange) throws SQLException {
		return one("SELECT kind || '|' || status || '|' || reason || '|' || coalesce(reject_reason, '-') || '|' || coalesce(new_variant_id::text, '-') "
				+ "|| '|' || coalesce(new_option_label, '-') || '|' || coalesce(price_difference::text, '-') || '|' || coalesce(fault, '-') || '|' "
				+ "|| coalesce(fee_policy, '-') || '|' || coalesce(fee_amount::text, '-') FROM returns WHERE id = ?", exchange);
	}

	static String rowStatus(UUID exchange) throws SQLException {
		return one("SELECT status FROM returns WHERE id = ?", exchange);
	}

	/** 이 주문의 작업 로그 「action|요약」을 차례대로. */
	static List<String> logs(Placed p) throws SQLException {
		String all = one("SELECT coalesce(string_agg(action || '|' || summary, ',' ORDER BY created_at, id), '') FROM operation_logs "
				+ "WHERE target_id = ?", p.orderNo());
		return all.isEmpty() ? List.of() : List.of(all.split(","));
	}

	static String id8(UUID id) {
		return id.toString().substring(0, 8);
	}

	/** 배송완료 시각을 DB 시계로 now() − ago 에 둔다. */
	static void deliveredAgo(Placed p, String ago) throws SQLException {
		f.sql("UPDATE orders SET delivered_at = now() - ?::interval WHERE id = ?", ago, p.orderId());
	}

	static Connection hold() throws SQLException {
		Connection c = f.db();
		c.createStatement().execute("SET lock_timeout = '20s'");
		c.setAutoCommit(false);
		return c;
	}

	static void run(Connection c, String sql, Object... params) throws SQLException {
		try (PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			s.execute();
		}
	}

	static List<String> lines(JsonNode options) {
		List<String> out = new ArrayList<>();
		for (JsonNode o : options) {
			assertThat(o.propertyNames()).containsExactlyInAnyOrder("variant_id", "option_label", "unit_difference", "in_stock");
			out.add(o.get("variant_id").asString() + "|" + o.get("option_label").asString() + "|" + o.get("unit_difference").asLong() + "|"
					+ o.get("in_stock").asBoolean());
		}
		return out;
	}

	// ── PX-21 고를 조합 ──────────────────────────────────────────────────────────────

	@Test
	void PX21_고를_조합은_같은_상품_노출_지금_조합_빼고_차액과_재고() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		UUID item = p.items().get(0);
		f.sql("UPDATE product_variants SET price_delta = 2000 WHERE id = ?", itemVariant(item));
		UUID cheap = variant(f, item, 0, 5);
		UUID gone = variant(f, item, 0, 0);
		UUID hidden = variant(f, item, 0, 5);
		f.sql("UPDATE product_variants SET is_visible = false WHERE id = ?", hidden);
		UUID dear = variant(f, item, 3000, 5);
		// 다른 상품의 조합은 나오지 않는다
		Placed other = delivered(m, new Line(10000, 1, 0));
		variant(f, other.items().get(0), 0, 5);
		HttpResponse<String> r = options(m.http(), p, item);
		assertThat(lines(json(r, 200))).containsExactly(cheap + "|" + label(cheap) + "|-2000|true", gone + "|" + label(gone) + "|-2000|false",
				dear + "|" + label(dear) + "|1000|true");
		// 읽기만 한다
		assertThat(List.of(stock(cheap), stock(gone), stock(dear))).containsExactly(5L, 0L, 5L);
		assertThat(status(p)).isEqualTo("delivered");
	}

	@Test
	void PX21_상품이_숨김이면_빈_목록_남의_주문은_404() throws Exception {
		Member a = member();
		Placed p = delivered(a, new Line(10000, 1, 0));
		Placed other = delivered(a, new Line(10000, 1, 0));
		Placed guest = placed(f, "delivered", null, false, 0, new Line(10000, 1, 0));
		UUID item = p.items().get(0);
		variant(f, item, 0, 5);
		assertThat(json(options(a.http(), p, item), 200).size()).isEqualTo(1);
		String ref = refused(f.http().get(SHOP + GHOST), SHOP + GHOST);
		TestHttp b = member().http();
		List<Object[]> cases = new ArrayList<>();
		// 남의 회원 주문(회원 B·익명), grant 없는 비회원 주문, 다른 주문의 품목, 없는 품목, 없는 번호, 꼴이 아닌 번호
		cases.add(new Object[] { b, p, item });
		cases.add(new Object[] { f.http(), p, item });
		cases.add(new Object[] { a.http(), guest, guest.items().get(0) });
		cases.add(new Object[] { a.http(), p, other.items().get(0) });
		cases.add(new Object[] { a.http(), p, UUID.randomUUID() });
		for (Object[] c : cases) {
			String path = optionsPath((Placed) c[1], (UUID) c[2]);
			assertThat(refused(((TestHttp) c[0]).get(path), path)).as(path).isEqualTo(ref);
		}
		for (String no : List.of(GHOST, p.orderNo().toLowerCase(), "20261215-OOOOOOOOOO")) {
			String path = SHOP + no + "/items/" + item + "/exchange-options";
			assertThat(refused(a.http().get(path), path)).as(path).isEqualTo(ref);
		}
		f.sql("UPDATE products SET is_visible = false WHERE id = (SELECT product_id FROM order_items WHERE id = ?)", item);
		assertThat(json(options(a.http(), p, item), 200).size()).isZero();
	}

	// ── P3H2-2 P-512 상태·기간 ───────────────────────────────────────────────────────

	@Test
	void P3H2_2_배송완료만_받고_구매확정은_다른_409() throws Exception {
		Member m = member();
		for (String s : List.of("paid", "preparing", "in_transit", "return_requested", "return_collected", "exchange_requested",
				"exchange_collected", "exchange_payment_pending", "exchange_shipped", "refunded", "cancelled", "confirmed")) {
			Placed p = placed(f, s, m.id(), false, 0, new Line(10000, 1, 0));
			UUID v = variant(f, p.items().get(0), 0, 5);
			expect(ask(m.http(), p, p.items().get(0), 1, v, "색을 바꿔 주세요"), 409, s.equals("confirmed") ? CONFIRMED : NOT_DELIVERED);
			assertThat(status(p)).as(s).isEqualTo(s);
			assertThat(exchanges(p)).as(s).isZero();
			assertThat(stock(v)).as(s).isEqualTo(5);
		}
		Placed ok = delivered(m, new Line(10000, 1, 0));
		UUID v = variant(f, ok.items().get(0), 0, 5);
		created(ask(m.http(), ok, ok.items().get(0), 1, v, "색을 바꿔 주세요"), 0);
		assertThat(status(ok)).isEqualTo("exchange_requested");
	}

	@Test
	void P3H2_2_기간은_DB_시계_7일_앞뒤_1분() throws Exception {
		Member m = member();
		Placed inside = delivered(m, new Line(10000, 1, 0));
		Placed past = delivered(m, new Line(10000, 1, 0));
		deliveredAgo(inside, "7 days -1 minute");
		deliveredAgo(past, "7 days 1 minute");
		UUID vi = variant(f, inside.items().get(0), 0, 5);
		UUID vp = variant(f, past.items().get(0), 0, 5);
		expect(ask(m.http(), past, past.items().get(0), 1, vp, "늦었지만 교환"), 409, "교환 기간(배송완료 후 7일)이 지났습니다");
		assertThat(List.of(status(past), Long.toString(exchanges(past)), Long.toString(stock(vp)))).containsExactly("delivered", "0", "5");
		created(ask(m.http(), inside, inside.items().get(0), 1, vi, "기간 안"), 0);
		assertThat(status(inside)).isEqualTo("exchange_requested");
		// 기간은 A-512 반품·교환 기간 하나다
		f.sql("INSERT INTO settings (key, value) VALUES ('order.return_days', '3')");
		Placed four = delivered(m, new Line(10000, 1, 0));
		deliveredAgo(four, "4 days");
		UUID v4 = variant(f, four.items().get(0), 0, 5);
		expect(ask(m.http(), four, four.items().get(0), 1, v4, "늦었지만 교환"), 409, "교환 기간(배송완료 후 3일)이 지났습니다");
		assertThat(stock(v4)).isEqualTo(5);
	}

	// ── P3H2-2 품목·조합·입력 ─────────────────────────────────────────────────────────

	@Test
	void P3H2_2_남은_수량까지_201_넘으면_422() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 3, 0));
		UUID item = p.items().get(0);
		UUID v = variant(f, item, 0, 10);
		// P-507 로 1개를 정산(requested — 선점이 남은 수량을 줄인다)
		json(RefundRequestApiTest.refund(m.http(), SHOP, p, key(), item, 1), 201);
		field(ask(m.http(), p, item, 3, v, "남은 것보다 많이"), "quantity", REMAINING);
		// 입력 칸 — 품목·조합 id 없음, 수량 없음·1~999 밖
		for (Object bad : new Object[] { null, 0, -1, 1000 }) {
			field(ask(m.http(), p, item, bad, v, "사유"), "items", PICK);
		}
		field(ask(m.http(), p, null, 1, v, "사유"), "items", PICK);
		field(ask(m.http(), p, item, 1, null, "사유"), "items", PICK);
		// 둘 다 틀리면 칸 둘
		assertThat(json(ask(m.http(), p, item, 0, v, ""), 422).get("errors").propertyNames()).containsExactlyInAnyOrder("items", "reason");
		assertThat(List.of(exchanges(p), stock(v))).containsExactly(0L, 10L);
		assertThat(status(p)).isEqualTo("delivered");
		UUID x = created(ask(m.http(), p, item, 2, v, "남은 만큼"), 0);
		assertThat(one("SELECT string_agg(order_item_id || ':' || quantity, ',') FROM return_items WHERE return_id = ?", x)).isEqualTo(item + ":2");
		assertThat(stock(v)).isEqualTo(8);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H2_2_다른_주문_품목_남의_주문_404_숨긴_조합_숨긴_상품_404_다른_상품_409_지금_조합_422_사유_없음_422() throws Exception {
		Member a = member();
		Placed p = delivered(a, new Line(10000, 2, 0));
		Placed other = delivered(a, new Line(10000, 2, 0));
		Placed shy = delivered(a, new Line(10000, 2, 0));
		UUID item = p.items().get(0);
		UUID v = variant(f, item, 0, 5);
		UUID hidden = variant(f, item, 0, 5);
		f.sql("UPDATE product_variants SET is_visible = false WHERE id = ?", hidden);
		UUID foreign = variant(f, other.items().get(0), 0, 5);
		UUID shyVariant = variant(f, shy.items().get(0), 0, 5);
		f.sql("UPDATE products SET is_visible = false WHERE id = (SELECT product_id FROM order_items WHERE id = ?)", shy.items().get(0));
		String ref = refused(f.http().get(SHOP + GHOST), SHOP + GHOST);
		TestHttp b = member().http();
		List<Object[]> cases = new ArrayList<>();
		// 남의 주문(회원 B·익명), 다른 주문의 품목, 없는 품목, 없는 조합, 숨긴 조합, 숨긴 상품의 조합
		cases.add(new Object[] { b, p, item, v });
		cases.add(new Object[] { f.http(), p, item, v });
		cases.add(new Object[] { a.http(), p, other.items().get(0), v });
		cases.add(new Object[] { a.http(), p, UUID.randomUUID(), v });
		cases.add(new Object[] { a.http(), p, item, UUID.randomUUID() });
		cases.add(new Object[] { a.http(), p, item, hidden });
		cases.add(new Object[] { a.http(), shy, shy.items().get(0), shyVariant });
		for (Object[] c : cases) {
			String path = asks((Placed) c[1]);
			assertThat(refused(((TestHttp) c[0]).post(path, body((UUID) c[2], 1, (UUID) c[3], "바꿔 주세요")), path)).as(path).isEqualTo(ref);
		}
		expect(ask(a.http(), p, item, 1, foreign, "다른 상품으로"), 409, OTHER_PRODUCT);
		field(ask(a.http(), p, item, 1, itemVariant(item), "같은 것으로"), "variant_id", SAME);
		for (String bad : new String[] { null, "", "  \n", "가".repeat(501) }) {
			field(ask(a.http(), p, item, 1, v, bad), "reason", REASON);
		}
		assertThat(List.of(stock(v), stock(hidden), stock(foreign), stock(shyVariant), stock(itemVariant(item)))).containsExactly(5L, 5L, 5L, 5L,
				(long) RefundFixture.STOCK);
		for (Placed q : List.of(p, other, shy)) {
			assertThat(status(q)).isEqualTo("delivered");
			assertThat(exchanges(q)).isZero();
		}
	}

	@Test
	void P3H2_2_Δ_손셈과_Δ_양수_422() throws Exception {
		Member m = member();
		// 옛 +2,000·새 0·q 1 → −2,000, q 2 → −4,000
		Placed p = delivered(m, new Line(10000, 1, 0));
		f.sql("UPDATE product_variants SET price_delta = 2000 WHERE id = ?", itemVariant(p.items().get(0)));
		UUID cheap = variant(f, p.items().get(0), 0, 5);
		UUID x = created(ask(m.http(), p, p.items().get(0), 1, cheap, "싼 것으로"), -2000);
		assertThat(one("SELECT price_difference::text FROM returns WHERE id = ?", x)).isEqualTo("-2000");
		Placed two = delivered(m, new Line(10000, 2, 0));
		f.sql("UPDATE product_variants SET price_delta = 2000 WHERE id = ?", itemVariant(two.items().get(0)));
		created(ask(m.http(), two, two.items().get(0), 2, variant(f, two.items().get(0), 0, 5), "둘 다"), -4000);
		// 같은 값 → 0
		Placed even = delivered(m, new Line(10000, 1, 0));
		created(ask(m.http(), even, even.items().get(0), 1, variant(f, even.items().get(0), 0, 5), "같은 값"), 0);
		// 옛 0·새 +2,000 → 422 이고 아무것도 바뀌지 않는다(0.1)
		Placed up = delivered(m, new Line(10000, 1, 0));
		UUID dear = variant(f, up.items().get(0), 2000, 5);
		field(ask(m.http(), up, up.items().get(0), 1, dear, "비싼 것으로"), "variant_id", NOT_YET);
		assertThat(List.of(stock(dear), exchanges(up))).containsExactly(5L, 0L);
		assertThat(status(up)).isEqualTo("delivered");
	}

	@Test
	void P3H2_2_요청_뒤_옛_조합_차액을_바꿔도_저장된_Δ_그대로_본문의_금액_칸은_읽지_않는다() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		UUID item = p.items().get(0);
		UUID old = itemVariant(item);
		f.sql("UPDATE product_variants SET price_delta = 2000 WHERE id = ?", old);
		UUID cheap = variant(f, item, 0, 5);
		Map<String, Object> junk = new LinkedHashMap<>();
		junk.put("order_item_id", item.toString());
		junk.put("quantity", 1);
		junk.put("variant_id", cheap.toString());
		junk.put("reason", "색 바꿈");
		junk.put("price_difference", 5);
		junk.put("amount", 1);
		junk.put("unit_difference", 7);
		junk.put("new_option_label", "가짜 옵션");
		junk.put("kind", "return");
		junk.put("status", "settled");
		junk.put("fault", "seller");
		UUID x = created(m.http().post(asks(p), JSON.writeValueAsString(junk)), -2000);
		assertThat(row(x)).isEqualTo("exchange|requested|색 바꿈|-|" + cheap + "|" + label(cheap) + "|-2000|-|-|-");
		// 요청 뒤 옛 조합 차액을 바꿔도 저장된 Δ 그대로(PX-2)
		f.sql("UPDATE product_variants SET price_delta = 500 WHERE id = ?", old);
		assertThat(one("SELECT price_difference::text FROM returns WHERE id = ?", x)).isEqualTo("-2000");
		JsonNode detail = json(m.http().get(SHOP + p.orderNo()), 200);
		assertThat(detail.at("/returns/0/price_difference").asLong()).isEqualTo(-2000);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H2_2_201_이면_주문은_exchange_requested_delivered_at_그대로() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 2, 0));
		deliveredAgo(p, "2 days");
		String before = one("SELECT delivered_at::text FROM orders WHERE id = ?", p.orderId());
		UUID item = p.items().get(0);
		UUID product = UUID.fromString(one("SELECT product_id FROM order_items WHERE id = ?", item));
		// 옵션 글자는 그룹 차례(sort_order)를 따른다 — 이름 차례면 「빨강 / M」이다
		f.sql("INSERT INTO product_options (product_id, name, values, sort_order) VALUES (?, '크기', '[\"S\", \"M\"]'::jsonb, 0), "
				+ "(?, '색상', '[\"빨강\"]'::jsonb, 1)", product, product);
		UUID v = ProductsApiTest.variant(f, product, "{\"색상\": \"빨강\", \"크기\": \"M\"}", 5, 0, true);
		UUID x = created(ask(m.http(), p, item, 2, v, "  색을 바꿔 주세요 \n"), 0);
		assertThat(one("SELECT order_id::text FROM returns WHERE id = ?", x)).isEqualTo(p.orderId().toString());
		assertThat(row(x)).isEqualTo("exchange|requested|색을 바꿔 주세요|-|" + v + "|M / 빨강|0|-|-|-");
		assertThat(one("SELECT string_agg(order_item_id || ':' || quantity, ',') FROM return_items WHERE return_id = ?", x)).isEqualTo(item + ":2");
		assertThat(status(p)).isEqualTo("exchange_requested");
		assertThat(one("SELECT delivered_at::text FROM orders WHERE id = ?", p.orderId())).isEqualTo(before);
		assertThat(List.of(stock(v), stock(itemVariant(item)), num("SELECT settled_quantity FROM order_items WHERE id = ?", item),
				num("SELECT refunded_amount FROM payments WHERE id = ?", p.paymentId()), num("SELECT count(*) FROM refunds WHERE order_id = ?",
						p.orderId()))).containsExactly(3L, (long) RefundFixture.STOCK, 0L, 0L, 0L);
		// 손님 동작이라 작업 로그가 없다(PH-3)
		assertThat(logs(p)).isEmpty();
		// 두 번째 요청은 주문 상태가 막는다
		expect(ask(m.http(), p, item, 1, v, "또"), 409, NOT_DELIVERED);
		assertThat(List.of(exchanges(p), stock(v))).containsExactly(1L, 3L);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H2_2_차액이_한도를_넘으면_422() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(500_000_000, 2, 0));
		UUID item = p.items().get(0);
		f.sql("UPDATE product_variants SET price_delta = 1500000000 WHERE id = ?", itemVariant(item));
		UUID v = variant(f, item, -500_000_000, 5);
		field(ask(m.http(), p, item, 2, v, "많이 싼 것으로"), "variant_id", TOO_BIG);
		assertThat(List.of(stock(v), exchanges(p))).containsExactly(5L, 0L);
		assertThat(status(p)).isEqualTo("delivered");
		// 한도와 같으면 받는다
		created(ask(m.http(), p, item, 1, v, "하나만"), -2_000_000_000L);
		assertThat(stock(v)).isEqualTo(4);
	}

	@Test
	void P3H2_2_도착한_교환의_품목은_409_거부된_교환의_품목은_201() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0), new Line(10000, 1, 0));
		UUID a = p.items().get(0);
		UUID b = p.items().get(1);
		UUID va = variant(f, a, 0, 5);
		UUID vb = variant(f, b, 0, 5);
		RefundFixture.exchangeRow(f, p.orderId(), "settled", a, 1, va, 0);
		RefundFixture.exchangeRow(f, p.orderId(), "rejected", b, 1, vb, 0);
		expect(ask(m.http(), p, a, 1, va, "또 바꿔 주세요"), 409, AGAIN);
		assertThat(List.of(stock(va), exchanges(p))).containsExactly(5L, 2L);
		assertThat(status(p)).isEqualTo("delivered");
		created(ask(m.http(), p, b, 1, vb, "다시 요청"), 0);
		assertThat(stock(vb)).isEqualTo(4);
		assertThat(status(p)).isEqualTo("exchange_requested");
	}

	// ── Review Focus 2·3·5 ───────────────────────────────────────────────────────────

	@Test
	void P3H2_2_품목_조합이_숨겨져도_고를_조합과_P512_는_된다() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		UUID item = p.items().get(0);
		f.sql("UPDATE product_variants SET price_delta = 2000, is_visible = false WHERE id = ?", itemVariant(item));
		UUID v = variant(f, item, 0, 5);
		assertThat(lines(json(options(m.http(), p, item), 200))).containsExactly(v + "|" + label(v) + "|-2000|true");
		created(ask(m.http(), p, item, 1, v, "숨긴 옵션에서"), -2000);
		assertThat(stock(v)).isEqualTo(4);
	}

	@Test
	void P3H2_2_비회원_grant_는_201_없으면_GET_과_P512_모두_404() throws Exception {
		Placed g = placed(f, "delivered", null, false, 0, new Line(10000, 1, 0));
		UUID item = g.items().get(0);
		UUID v = variant(f, item, 0, 5);
		long sessions = f.sessions();
		TestHttp none = f.http();
		for (HttpResponse<String> r : List.of(options(none, g, item), ask(none, g, item, 1, v, "바꿔 주세요"))) {
			expect(r, 404, RefundRequestApiTest.NOT_FOUND);
			assertThat(r.headers().allValues("Set-Cookie")).noneMatch(c -> c.startsWith("SESSION="));
		}
		assertThat(f.sessions()).isEqualTo(sessions);
		// 다른 회원도 404
		TestHttp other = member().http();
		expect(options(other, g, item), 404, RefundRequestApiTest.NOT_FOUND);
		expect(ask(other, g, item, 1, v, "바꿔 주세요"), 404, RefundRequestApiTest.NOT_FOUND);
		assertThat(List.of(stock(v), exchanges(g))).containsExactly(5L, 0L);
		TestHttp withGrant = f.http();
		json(withGrant.post(SHOP + "guest", JSON.writeValueAsString(Map.of("order_no", g.orderNo(), "contact", RefundFixture.PHONE))), 200);
		assertThat(json(options(withGrant, g, item), 200).size()).isEqualTo(1);
		created(ask(withGrant, g, item, 1, v, "바꿔 주세요"), 0);
		assertThat(status(g)).isEqualTo("exchange_requested");
		assertThat(stock(v)).isEqualTo(4);
	}

	@Test
	void P3H2_2_교환_중_P511_P507_P510_은_409_장부_그대로() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 2, 0));
		UUID item = p.items().get(0);
		UUID x = created(ask(m.http(), p, item, 1, variant(f, item, 0, 5), "바꿔 주세요"), 0);
		for (String s : List.of("exchange_requested", "exchange_collected")) {
			if (s.equals("exchange_collected")) {
				assertThat(collect(operator, p, x).statusCode()).isEqualTo(204);
			}
			assertThat(ReturnRequestApiTest.ask(m.http(), p, "반품", item, 1).statusCode()).as(s).isEqualTo(409);
			assertThat(RefundRequestApiTest.refund(m.http(), SHOP, p, key(), item, 1).statusCode()).as(s).isEqualTo(409);
			assertThat(m.http().post(SHOP + p.orderNo() + "/confirm", "").statusCode()).as(s).isEqualTo(409);
			assertThat(status(p)).isEqualTo(s);
			assertThat(List.of(num("SELECT settled_quantity FROM order_items WHERE id = ?", item),
					num("SELECT refunded_amount FROM payments WHERE id = ?", p.paymentId()), num("SELECT count(*) FROM refunds WHERE order_id = ?",
							p.orderId()), exchanges(p))).as(s).containsExactly(0L, 0L, 0L, 1L);
			ledgerHolds(f, p.orderId());
		}
	}

	// ── P3H2-3 재고 예약·해제 ────────────────────────────────────────────────────────

	@Test
	void P3H2_3_요청하면_새_조합_재고_빼기_q_재고_q_빼기_1_이면_422_그대로() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 3, 0));
		UUID v = variant(f, p.items().get(0), 0, 5);
		created(ask(m.http(), p, p.items().get(0), 2, v, "둘 바꿈"), 0);
		// 새 조합만 줄고 옛 조합은 그대로다(돌아온 옛 물건은 재입고하지 않는다 — PH-13)
		assertThat(List.of(stock(v), stock(itemVariant(p.items().get(0))))).containsExactly(3L, (long) RefundFixture.STOCK);
		Placed q = delivered(m, new Line(10000, 3, 0));
		UUID w = variant(f, q.items().get(0), 0, 1);
		field(ask(m.http(), q, q.items().get(0), 2, w, "둘 바꿈"), "variant_id", NO_STOCK);
		assertThat(List.of(stock(w), exchanges(q))).containsExactly(1L, 0L);
		assertThat(status(q)).isEqualTo("delivered");
	}

	@Test
	void P3H2_3_거부하면_재고_더하기_q_주문_delivered_delivered_at_그대로_로그() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 2, 0));
		deliveredAgo(p, "2 days");
		String at = one("SELECT delivered_at::text FROM orders WHERE id = ?", p.orderId());
		UUID item = p.items().get(0);
		UUID v = variant(f, item, 0, 5);
		UUID x = created(ask(m.http(), p, item, 2, v, "둘 바꿈"), 0);
		assertThat(stock(v)).isEqualTo(3);
		assertThat(reject(operator, p, x, "  사진과 다름 \n").statusCode()).isEqualTo(204);
		assertThat(stock(v)).isEqualTo(5);
		assertThat(row(x)).isEqualTo("exchange|rejected|둘 바꿈|사진과 다름|" + v + "|" + label(v) + "|0|-|-|-");
		assertThat(status(p)).isEqualTo("delivered");
		assertThat(one("SELECT delivered_at::text FROM orders WHERE id = ?", p.orderId())).isEqualTo(at);
		assertThat(logs(p)).containsExactly("order.return|교환 거부 · " + id8(x));
		// 거부된 교환은 다음 요청을 막지 않는다
		created(ask(m.http(), p, item, 1, v, "하나만"), 0);
		assertThat(stock(v)).isEqualTo(4);
	}

	@Test
	void P3H2_3_실패한_요청과_수거한_교환_거부_409_뒤_재고_그대로() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 2, 0));
		UUID item = p.items().get(0);
		UUID v = variant(f, item, 0, 5);
		UUID dear = variant(f, item, 1000, 5);
		UUID hidden = variant(f, item, 0, 5);
		f.sql("UPDATE product_variants SET is_visible = false WHERE id = ?", hidden);
		// 실패한 요청: 404(숨긴 조합)·422(Δ > 0)
		expect(ask(m.http(), p, item, 1, hidden, "숨긴 것"), 404, RefundRequestApiTest.NOT_FOUND);
		field(ask(m.http(), p, item, 1, dear, "비싼 것"), "variant_id", NOT_YET);
		UUID x = created(ask(m.http(), p, item, 1, v, "바꿈"), 0);
		// 409(두 번째 요청)
		expect(ask(m.http(), p, item, 1, v, "또"), 409, NOT_DELIVERED);
		assertThat(List.of(stock(v), stock(dear), stock(hidden))).containsExactly(4L, 5L, 5L);
		// 수거한 교환은 거부하지 못한다 — 재고 그대로
		assertThat(collect(operator, p, x).statusCode()).isEqualTo(204);
		expect(reject(operator, p, x, "사진과 다름"), 409, NO_REJECT);
		assertThat(stock(v)).isEqualTo(4);
		assertThat(rowStatus(x)).isEqualTo("collected");
		assertThat(status(p)).isEqualTo("exchange_collected");
	}

	@Test
	@Timeout(60)
	void P3H2_3_거부_둘은_하나만_재고_한_번() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 2, 0));
		UUID v = variant(f, p.items().get(0), 0, 5);
		UUID x = created(ask(m.http(), p, p.items().get(0), 2, v, "둘 바꿈"), 0);
		CompletableFuture<HttpResponse<String>> a;
		CompletableFuture<HttpResponse<String>> b;
		try (Connection h = hold()) {
			run(h, "SELECT 1 FROM orders WHERE id = ? FOR NO KEY UPDATE", p.orderId());
			a = operator.postAsync(path(p, x, "reject"), "{\"reason\":\"첫째\"}", Duration.ofSeconds(40));
			b = operator.postAsync(path(p, x, "reject"), "{\"reason\":\"둘째\"}", Duration.ofSeconds(40));
			f.awaitLockWaiters(2);
			h.commit();
		}
		HttpResponse<String> ra = a.get(30, TimeUnit.SECONDS);
		HttpResponse<String> rb = b.get(30, TimeUnit.SECONDS);
		assertThat(List.of(ra.statusCode(), rb.statusCode())).as(ra.body() + " / " + rb.body()).containsExactlyInAnyOrder(204, 409);
		expect(ra.statusCode() == 409 ? ra : rb, 409, CHANGED);
		assertThat(stock(v)).isEqualTo(5);
		assertThat(rowStatus(x)).isEqualTo("rejected");
		assertThat(status(p)).isEqualTo("delivered");
		assertThat(logs(p)).hasSize(1);
	}

	// ── P3H2-4 경쟁 ──────────────────────────────────────────────────────────────────

	@Test
	@Timeout(60)
	void P3H2_4_같은_주문의_P512_둘은_하나만_201() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0), new Line(10000, 1, 0));
		UUID va = variant(f, p.items().get(0), 0, 5);
		UUID vb = variant(f, p.items().get(1), 0, 5);
		CompletableFuture<HttpResponse<String>> a;
		CompletableFuture<HttpResponse<String>> b;
		try (Connection h = hold()) {
			run(h, "SELECT 1 FROM orders WHERE id = ? FOR NO KEY UPDATE", p.orderId());
			a = m.http().postAsync(asks(p), body(p.items().get(0), 1, va, "첫째"), Duration.ofSeconds(40));
			b = m.http().postAsync(asks(p), body(p.items().get(1), 1, vb, "둘째"), Duration.ofSeconds(40));
			f.awaitLockWaiters(2);
			h.commit();
		}
		HttpResponse<String> ra = a.get(30, TimeUnit.SECONDS);
		HttpResponse<String> rb = b.get(30, TimeUnit.SECONDS);
		assertThat(List.of(ra.statusCode(), rb.statusCode())).as(ra.body() + " / " + rb.body()).containsExactlyInAnyOrder(201, 409);
		expect(ra.statusCode() == 409 ? ra : rb, 409, NOT_DELIVERED);
		assertThat(exchanges(p)).isEqualTo(1);
		assertThat(stock(va) + stock(vb)).isEqualTo(9);
		assertThat(status(p)).isEqualTo("exchange_requested");
	}

	@Test
	@Timeout(60)
	void P3H2_4_P512_와_주문_생성이_마지막_재고_하나를_두고_하나만() throws Exception {
		FakeGateway.configure(f);
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		UUID item = p.items().get(0);
		UUID v = variant(f, item, 0, 1);
		TestHttp buyer = f.http();
		HttpResponse<String> added = buyer.post("/api/shop/cart/items", "{\"variant_id\":\"" + v + "\",\"quantity\":1}");
		assertThat(added.statusCode()).as(added.body()).isEqualTo(204);
		Map<String, Object> order = new LinkedHashMap<>();
		order.put("orderer_email", "p3h2-guest@ondolith.test");
		order.put("orderer_phone", "010-0000-0000");
		order.put("receiver_name", "시험 손님");
		order.put("receiver_phone", "010-0000-0000");
		order.put("postcode", "01234");
		order.put("address1", "시험시 시험로 1");
		order.put("address2", "");
		order.put("delivery_memo", "");
		order.put("agreed_terms", List.of());
		CompletableFuture<HttpResponse<String>> a;
		CompletableFuture<HttpResponse<String>> b;
		try (Connection h = hold()) {
			run(h, "SELECT 1 FROM product_variants WHERE id = ? FOR NO KEY UPDATE", v);
			a = m.http().postAsync(asks(p), body(item, 1, v, "마지막 하나"), Duration.ofSeconds(40));
			b = buyer.postAsync("/api/shop/orders", JSON.writeValueAsString(order), Duration.ofSeconds(40));
			f.awaitLockWaiters(2);
			h.commit();
		}
		HttpResponse<String> ra = a.get(30, TimeUnit.SECONDS);
		HttpResponse<String> rb = b.get(30, TimeUnit.SECONDS);
		assertThat(List.of(ra.statusCode(), rb.statusCode())).as(ra.body() + " / " + rb.body()).containsExactlyInAnyOrder(201, 422);
		if (ra.statusCode() == 201) {
			// 주문 생성이 졌다 — 잠금 뒤 다시 읽은 줄이 품절이거나(C-12) 차감 문장이 CHECK 에 걸린다
			String detail = json(rb, 422).get("detail").asString();
			assertThat(detail.equals(STOCK_RACE) || detail.startsWith("구매할 수 없는 상품이 있습니다")).as(rb.body()).isTrue();
			assertThat(status(p)).isEqualTo("exchange_requested");
		}
		else {
			field(ra, "variant_id", NO_STOCK);
			assertThat(exchanges(p)).isZero();
			assertThat(status(p)).isEqualTo("delivered");
		}
		assertThat(stock(v)).isZero();
	}

	// ── PX-7·8 수거 확인·거부 ────────────────────────────────────────────────────────

	@Test
	void PX7_수거_확인은_collected_와_exchange_collected_로그_다시_하면_409() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		UUID v = variant(f, p.items().get(0), 0, 5);
		UUID x = created(ask(m.http(), p, p.items().get(0), 1, v, "바꿈"), 0);
		HttpResponse<String> r = collect(operator, p, x);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
		assertThat(r.body()).isEmpty();
		// 귀책·배송비 스냅샷을 적지 않는다(PX-7)
		assertThat(row(x)).isEqualTo("exchange|collected|바꿈|-|" + v + "|" + label(v) + "|0|-|-|-");
		assertThat(status(p)).isEqualTo("exchange_collected");
		assertThat(logs(p)).containsExactly("order.return|교환 수거 확인 · " + id8(x));
		expect(collect(operator, p, x), 409, CHANGED);
		assertThat(logs(p)).hasSize(1);
		assertThat(stock(v)).isEqualTo(4);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void PX8_거부_사유_없음_501자는_422() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		UUID v = variant(f, p.items().get(0), 0, 5);
		UUID x = created(ask(m.http(), p, p.items().get(0), 1, v, "바꿈"), 0);
		for (String bad : new String[] { null, "", "  \n", "가".repeat(501) }) {
			field(reject(operator, p, x, bad), "reason", REASON);
		}
		assertThat(rowStatus(x)).isEqualTo("requested");
		assertThat(status(p)).isEqualTo("exchange_requested");
		assertThat(stock(v)).isEqualTo(4);
		assertThat(logs(p)).isEmpty();
		// 앞뒤를 뗀 뒤 500자면 받는다
		assertThat(reject(operator, p, x, "  " + "가".repeat(500) + "\n").statusCode()).isEqualTo(204);
		assertThat(one("SELECT reject_reason FROM returns WHERE id = ?", x)).isEqualTo("가".repeat(500));
		assertThat(stock(v)).isEqualTo(5);
	}

	@Test
	void P3H2_12_교환_경로에_반품_id_와_다른_주문의_교환_id_는_404() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		Placed q = delivered(m, new Line(10000, 1, 0));
		UUID v = variant(f, p.items().get(0), 0, 5);
		UUID x = created(ask(m.http(), p, p.items().get(0), 1, v, "바꿈"), 0);
		UUID r = UUID.fromString(json(ReturnRequestApiTest.ask(m.http(), q, "반품", q.items().get(0), 1), 201).get("return_id").asString());
		for (String action : List.of("collect", "reject")) {
			String body = action.equals("reject") ? "{\"reason\":\"사유\"}" : "";
			for (String path : List.of(path(q, r, action), path(q, x, action), path(p, r, action), path(p, UUID.randomUUID(), action),
					ADMIN + GHOST + "/exchanges/" + x + "/" + action)) {
				expect(operator.post(path, body), 404, RefundRequestApiTest.NOT_FOUND);
			}
		}
		assertThat(List.of(rowStatus(x), rowStatus(r), status(p), status(q))).containsExactly("requested", "requested", "exchange_requested",
				"return_requested");
		assertThat(stock(v)).isEqualTo(4);
		assertThat(logs(p)).isEmpty();
		assertThat(logs(q)).isEmpty();
	}

	@Test
	void PX22_order_return_없으면_수거_거부_403_재고_그대로() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		UUID v = variant(f, p.items().get(0), 0, 5);
		UUID x = created(ask(m.http(), p, p.items().get(0), 1, v, "바꿈"), 0);
		assertThat(collect(refundOnly, p, x).statusCode()).isEqualTo(403);
		assertThat(reject(refundOnly, p, x, "사진과 다름").statusCode()).isEqualTo(403);
		assertThat(rowStatus(x)).isEqualTo("requested");
		assertThat(status(p)).isEqualTo("exchange_requested");
		assertThat(stock(v)).isEqualTo(4);
		assertThat(logs(p)).isEmpty();
	}

	// ── P3H2-14 CSRF ─────────────────────────────────────────────────────────────────

	@Test
	void P3H2_14_P512_수거_거부는_CSRF_없으면_403_상태_그대로() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		UUID item = p.items().get(0);
		UUID v = variant(f, item, 0, 5);
		assertThat(m.http().postRaw(asks(p), body(item, 1, v, "바꿈")).statusCode()).isEqualTo(403);
		assertThat(List.of(exchanges(p), stock(v))).containsExactly(0L, 5L);
		assertThat(status(p)).isEqualTo("delivered");
		UUID x = created(ask(m.http(), p, item, 1, v, "바꿈"), 0);
		assertThat(operator.postRaw(path(p, x, "collect"), "").statusCode()).isEqualTo(403);
		assertThat(operator.postRaw(path(p, x, "reject"), "{\"reason\":\"사유\"}").statusCode()).isEqualTo(403);
		assertThat(rowStatus(x)).isEqualTo("requested");
		assertThat(status(p)).isEqualTo("exchange_requested");
		assertThat(stock(v)).isEqualTo(4);
	}
}
