package dev.ondolithj.commerce.payment;

import static dev.ondolithj.commerce.payment.RefundFixture.ledgerHolds;
import static dev.ondolithj.commerce.payment.RefundFixture.placed;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import dev.ondolithj.commerce.payment.RefundFixture.Line;
import dev.ondolithj.commerce.payment.RefundFixture.Placed;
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
import tools.jackson.databind.json.JsonMapper;

/**
 * 반품 요청 P-511 `/returns`(3-H 스펙 PH-2~4, 2.2, P3H-2·3·15). 결제 설정이 꺼진 스택이라 PG 를 부르지 않는다. 주문은 SQL 행이고 배송완료 시각은 SQL
 * 로 정한다(DB 시계). 경쟁은 원시 연결이 주문 행을 쥐고 pg_locks 로 기다림을 확인한 뒤 놓는다. 기동한 컨텍스트의 자동 확정 타이머가 살아 있어 배송완료
 * 시각은 8일 안쪽에만 둔다.
 */
class ReturnRequestApiTest {

	static final String SHOP = "/api/shop/orders/";

	static final String NOT_FOUND = "찾을 수 없습니다";

	static final String NOT_DELIVERED = "배송 완료된 주문만 반품을 요청할 수 있습니다";

	static final String CONFIRMED = "구매확정된 주문은 반품할 수 없습니다";

	static final String PICK = "환불할 품목을 고르세요";

	static final String REMAINING = "남은 수량을 넘습니다";

	static final String REASON = "사유를 1~500자로 적어 주세요";

	static final String GHOST = "20261215-P3GYYYYYYY";

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper JSON = JsonMapper.builder().build();

	static AuthFixture f;

	static TestHttp operator;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		f.startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		String email = "p3h-o" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, "operator");
		operator = f.loginAs(email);
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@AfterEach
	void clear() throws SQLException {
		f.sql("TRUNCATE orders, products CASCADE");
		f.sql("DELETE FROM settings WHERE key LIKE 'order.return_%'");
	}

	record Member(UUID id, TestHttp http) {
	}

	static Member member() throws Exception {
		String email = "p3h-m" + SEQ.incrementAndGet() + "@ondolith.test";
		return new Member(f.user(email), f.loginAs(email));
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	static long num(String sql, Object... params) throws SQLException {
		return Long.parseLong(one(sql, params));
	}

	/** 품목 id·수량 짝과 사유를 실은 요청 본문. 사유가 null 이면 칸을 싣지 않는다. */
	static String body(String reason, Object... itemQty) {
		List<Map<String, Object>> items = new ArrayList<>();
		for (int i = 0; i < itemQty.length; i += 2) {
			items.add(Map.of("order_item_id", itemQty[i].toString(), "quantity", itemQty[i + 1]));
		}
		Map<String, Object> b = new LinkedHashMap<>();
		b.put("items", items);
		if (reason != null) {
			b.put("reason", reason);
		}
		return JSON.writeValueAsString(b);
	}

	static HttpResponse<String> ask(TestHttp http, Placed p, String reason, Object... itemQty) throws Exception {
		return http.post(SHOP + p.orderNo() + "/returns", body(reason, itemQty));
	}

	/** 품목 하나를 원래·교환 옵션으로 나눈 요청(3-H3 SP-1) — exchanged_quantity 를 늘 싣는다. */
	static HttpResponse<String> askSplit(TestHttp http, Placed p, String reason, UUID item, int quantity, int exchanged) throws Exception {
		Map<String, Object> b = new LinkedHashMap<>();
		b.put("items", List.of(Map.of("order_item_id", item.toString(), "quantity", quantity, "exchanged_quantity", exchanged)));
		b.put("reason", reason);
		return http.post(SHOP + p.orderNo() + "/returns", JSON.writeValueAsString(b));
	}

	static JsonNode json(HttpResponse<String> r, int code) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(code);
		return JSON.readTree(r.body());
	}

	static void expect(HttpResponse<String> r, int code, String detail) {
		assertThat(json(r, code).get("detail").asString()).as(r.body()).isEqualTo(detail);
	}

	static void field(HttpResponse<String> r, String field, String message) {
		JsonNode b = json(r, 422);
		assertThat(b.at("/errors/" + field).asString()).as(r.body()).isEqualTo(message);
	}

	/** 404·「찾을 수 없습니다」를 단언하고, 몸에서 요청 경로를 {path} 로 바꾼다. */
	static String refused(HttpResponse<String> r, String path) {
		expect(r, 404, NOT_FOUND);
		return r.body().replace(path, "{path}");
	}

	static UUID created(HttpResponse<String> r) {
		JsonNode b = json(r, 201);
		assertThat(b.propertyNames()).containsExactly("return_id");
		return UUID.fromString(b.get("return_id").asString());
	}

	static String status(Placed p) throws SQLException {
		return one("SELECT status FROM orders WHERE id = ?", p.orderId());
	}

	static long returns(Placed p) throws SQLException {
		return num("SELECT count(*) FROM returns WHERE order_id = ?", p.orderId());
	}

	/** 배송완료 시각을 DB 시계로 now() − ago 에 둔다. */
	static void deliveredAgo(Placed p, String ago) throws SQLException {
		f.sql("UPDATE orders SET delivered_at = now() - ?::interval WHERE id = ?", ago, p.orderId());
	}

	static Placed delivered(Member m, Line... lines) throws SQLException {
		return placed(f, "delivered", m.id(), false, 0, lines);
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

	// ── P3H-2 상태·기간 ──────────────────────────────────────────────────────────────

	@Test
	void P3H_2_배송완료만_받고_구매확정은_다른_409() throws Exception {
		Member m = member();
		for (String s : List.of("paid", "preparing", "in_transit", "return_requested", "return_collected", "refunded", "cancelled",
				"confirmed")) {
			Placed p = placed(f, s, m.id(), false, 0, new Line(10000, 1, 0));
			expect(ask(m.http(), p, "사이즈가 맞지 않음", p.items().get(0), 1), 409, s.equals("confirmed") ? CONFIRMED : NOT_DELIVERED);
			assertThat(status(p)).as(s).isEqualTo(s);
			assertThat(returns(p)).as(s).isZero();
		}
		Placed ok = delivered(m, new Line(10000, 1, 0));
		created(ask(m.http(), ok, "사이즈가 맞지 않음", ok.items().get(0), 1));
		assertThat(status(ok)).isEqualTo("return_requested");
	}

	@Test
	void P3H_2_기간은_DB_시계_7일_앞뒤_1분_설정_3_이면_4일_전_409() throws Exception {
		Member m = member();
		Placed inside = delivered(m, new Line(10000, 1, 0));
		Placed past = delivered(m, new Line(10000, 1, 0));
		deliveredAgo(inside, "7 days -1 minute");
		deliveredAgo(past, "7 days 1 minute");
		expect(ask(m.http(), past, "늦었지만 반품", past.items().get(0), 1), 409, "반품 기간(배송완료 후 7일)이 지났습니다");
		created(ask(m.http(), inside, "기간 안", inside.items().get(0), 1));
		f.sql("INSERT INTO settings (key, value) VALUES ('order.return_days', '3')");
		Placed four = delivered(m, new Line(10000, 1, 0));
		Placed two = delivered(m, new Line(10000, 1, 0));
		deliveredAgo(four, "4 days");
		deliveredAgo(two, "2 days");
		expect(ask(m.http(), four, "늦었지만 반품", four.items().get(0), 1), 409, "반품 기간(배송완료 후 3일)이 지났습니다");
		created(ask(m.http(), two, "기간 안", two.items().get(0), 1));
		for (Placed p : List.of(past, four)) {
			assertThat(status(p)).isEqualTo("delivered");
			assertThat(returns(p)).isZero();
		}
		// 배송완료 시각은 그대로다(PH-14)
		assertThat(one("SELECT '' || (delivered_at < now() - interval '6 days') FROM orders WHERE id = ?", inside.orderId())).isEqualTo("true");
	}

	@Test
	void P3H_2_delivered_at_NULL_은_받는다() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		assertThat(one("SELECT coalesce(delivered_at::text, 'NULL') FROM orders WHERE id = ?", p.orderId())).isEqualTo("NULL");
		created(ask(m.http(), p, "시각 없는 주문", p.items().get(0), 1));
		assertThat(status(p)).isEqualTo("return_requested");
	}

	// ── P3H-2 품목·사유 ──────────────────────────────────────────────────────────────

	@Test
	void P3H_2_남은_수량까지_받고_넘으면_422() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 3, 0), new Line(5000, 2, 0));
		UUID a = p.items().get(0);
		UUID b = p.items().get(1);
		// P-507 로 a 1개를 정산(requested — 선점이 남은 수량을 줄인다)
		json(RefundRequestApiTest.refund(m.http(), SHOP, p, UUID.randomUUID().toString(), a, 1), 201);
		field(ask(m.http(), p, "남은 것보다 많이", a, 3), "items", REMAINING);
		field(ask(m.http(), p, "남은 것보다 많이", a, 2, b, 3), "items", REMAINING);
		assertThat(returns(p)).isZero();
		assertThat(status(p)).isEqualTo("delivered");
		UUID id = created(ask(m.http(), p, "남은 만큼", a, 2, b, 2));
		assertThat(one("SELECT string_agg(order_item_id || ':' || quantity, ',') FROM return_items WHERE return_id = ?", id).split(","))
			.containsExactlyInAnyOrder(a + ":2", b + ":2");
		// 반품 요청은 장부를 바꾸지 않는다
		assertThat(List.of(num("SELECT settled_quantity FROM order_items WHERE id = ?", a),
				num("SELECT settled_quantity FROM order_items WHERE id = ?", b))).containsExactly(1L, 0L);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H_2_사유_없음_501자_빈_품목_같은_id_둘은_422() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 3, 0));
		UUID a = p.items().get(0);
		for (String bad : new String[] { null, "", "   ", " \n\t ", "가".repeat(501) }) {
			field(ask(m.http(), p, bad, a, 1), "reason", REASON);
		}
		field(ask(m.http(), p, "사유"), "items", PICK);
		field(ask(m.http(), p, "사유", a, 0), "items", PICK);
		field(ask(m.http(), p, "사유", a, 1000), "items", PICK);
		field(ask(m.http(), p, "사유", a, 1, a, 1), "items", PICK);
		assertThat(m.http().post(SHOP + p.orderNo() + "/returns", "{\"reason\":\"사유\"}").statusCode()).isEqualTo(422);
		// 둘 다 틀리면 칸 둘
		JsonNode both = json(ask(m.http(), p, "", a, 0), 422);
		assertThat(both.get("errors").propertyNames()).containsExactlyInAnyOrder("items", "reason");
		assertThat(returns(p)).isZero();
		assertThat(status(p)).isEqualTo("delivered");
		// 앞뒤를 뗀 뒤 500자면 받는다
		UUID id = created(ask(m.http(), p, "  " + "가".repeat(500) + "\n", a, 1));
		assertThat(one("SELECT reason FROM returns WHERE id = ?", id)).isEqualTo("가".repeat(500));
	}

	// ── P3H-2 소유권 ─────────────────────────────────────────────────────────────────

	@Test
	void P3H_2_다른_주문_품목과_남의_주문은_404_한_몸_비회원_grant_는_201() throws Exception {
		Member a = member();
		Placed mine = delivered(a, new Line(10000, 2, 0));
		Placed other = delivered(a, new Line(10000, 2, 0));
		Placed hidden = placed(f, "delivered", null, false, 0, new Line(10000, 2, 0));
		Placed granted = placed(f, "delivered", null, false, 0, new Line(10000, 2, 0));
		TestHttp withGrant = f.http();
		json(withGrant.post(SHOP + "guest", JSON.writeValueAsString(Map.of("order_no", granted.orderNo(), "contact", RefundFixture.PHONE))), 200);
		String ref = refused(f.http().get(SHOP + GHOST), SHOP + GHOST);
		TestHttp b = member().http();
		List<Object[]> cases = new ArrayList<>();
		cases.add(new Object[] { f.http(), GHOST, UUID.randomUUID() });
		// 남의 회원 주문(회원 B·익명·다른 grant 만 든 세션), grant 없는 비회원 주문
		for (TestHttp who : List.of(b, f.http(), withGrant)) {
			cases.add(new Object[] { who, mine.orderNo(), mine.items().get(0) });
			cases.add(new Object[] { who, hidden.orderNo(), hidden.items().get(0) });
		}
		// 주인이어도 다른 주문의 품목(하나만·섞어서)
		cases.add(new Object[] { a.http(), mine.orderNo(), other.items().get(0) });
		// 꼴 불량: 쓰지 않는 글자 O·소문자·아홉 자리
		for (String no : List.of("20261215-OOOOOOOOOO", hidden.orderNo().toLowerCase(), "20261215-P3GYYYYYY")) {
			cases.add(new Object[] { f.http(), no, hidden.items().get(0) });
		}
		for (Object[] c : cases) {
			String path = SHOP + c[1] + "/returns";
			assertThat(refused(((TestHttp) c[0]).post(path, body("반품", c[2], 1)), path)).as(path).isEqualTo(ref);
		}
		String path = SHOP + mine.orderNo() + "/returns";
		assertThat(refused(a.http().post(path, body("반품", mine.items().get(0), 1, other.items().get(0), 1)), path)).isEqualTo(ref);
		for (Placed p : List.of(mine, other, hidden, granted)) {
			assertThat(status(p)).isEqualTo("delivered");
			assertThat(returns(p)).isZero();
		}
		// 주인과 grant 는 지난다(소유권 술어의 두 갈래)
		created(ask(a.http(), mine, "반품", mine.items().get(0), 1));
		created(ask(withGrant, granted, "반품", granted.items().get(0), 1));
		assertThat(List.of(status(mine), status(granted))).containsOnly("return_requested");
	}

	// ── P3H-2 받지 않는 칸 ───────────────────────────────────────────────────────────

	@Test
	void P3H_2_201_이면_주문은_return_requested_delivered_at_그대로_본문의_금액_칸은_읽지_않는다() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 3, 1000));
		deliveredAgo(p, "2 days");
		String before = one("SELECT delivered_at::text FROM orders WHERE id = ?", p.orderId());
		UUID item = p.items().get(0);
		Map<String, Object> junk = new LinkedHashMap<>();
		junk.put("items", List.of(Map.of("order_item_id", item.toString(), "quantity", 2, "amount", 1, "variant_id", UUID.randomUUID().toString())));
		junk.put("reason", "색이 다름");
		junk.put("amount", 1);
		junk.put("fee_amount", 0);
		junk.put("fee_policy", "separate");
		junk.put("fault", "seller");
		junk.put("status", "settled");
		junk.put("request_key", UUID.randomUUID().toString());
		UUID id = created(m.http().post(SHOP + p.orderNo() + "/returns", JSON.writeValueAsString(junk)));
		assertThat(one("SELECT order_id || '|' || kind || '|' || status || '|' || reason || '|' || coalesce(reject_reason, '-') || '|' "
				+ "|| coalesce(fault, '-') || '|' || coalesce(fee_policy, '-') || '|' || coalesce(fee_amount::text, '-') FROM returns WHERE id = ?",
				id)).isEqualTo(p.orderId() + "|return|requested|색이 다름|-|-|-|-");
		assertThat(one("SELECT string_agg(order_item_id || ':' || quantity, ',') FROM return_items WHERE return_id = ?", id))
			.isEqualTo(item + ":2");
		assertThat(status(p)).isEqualTo("return_requested");
		assertThat(one("SELECT delivered_at::text FROM orders WHERE id = ?", p.orderId())).isEqualTo(before);
		assertThat(List.of(num("SELECT settled_quantity FROM order_items WHERE id = ?", item),
				num("SELECT refunded_amount FROM payments WHERE id = ?", p.paymentId()),
				num("SELECT count(*) FROM refunds WHERE order_id = ?", p.orderId()))).containsExactly(0L, 0L, 0L);
		// 손님 동작이라 작업 로그가 없다(PH-3)
		assertThat(num("SELECT count(*) FROM operation_logs WHERE target_id = ?", p.orderNo())).isZero();
		// 두 번째 요청은 주문 상태가 막는다
		expect(ask(m.http(), p, "또", item, 1), 409, NOT_DELIVERED);
		assertThat(returns(p)).isEqualTo(1);
		ledgerHolds(f, p.orderId());
	}

	// ── P3H-3 같은 주문의 열린 반품 하나(②) ──────────────────────────────────────────

	@Test
	@Timeout(60)
	void P3H_3_같은_주문의_P511_둘은_하나만_201() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0), new Line(5000, 1, 0));
		CompletableFuture<HttpResponse<String>> a;
		CompletableFuture<HttpResponse<String>> b;
		try (Connection h = hold()) {
			run(h, "SELECT 1 FROM orders WHERE id = ? FOR NO KEY UPDATE", p.orderId());
			a = m.http().postAsync(SHOP + p.orderNo() + "/returns", body("첫째", p.items().get(0), 1), Duration.ofSeconds(40));
			b = m.http().postAsync(SHOP + p.orderNo() + "/returns", body("둘째", p.items().get(1), 1), Duration.ofSeconds(40));
			f.awaitLockWaiters(2);
			h.commit();
		}
		HttpResponse<String> ra = a.get(30, TimeUnit.SECONDS);
		HttpResponse<String> rb = b.get(30, TimeUnit.SECONDS);
		assertThat(List.of(ra.statusCode(), rb.statusCode())).as(ra.body() + " / " + rb.body()).containsExactlyInAnyOrder(201, 409);
		expect(ra.statusCode() == 409 ? ra : rb, 409, NOT_DELIVERED);
		assertThat(returns(p)).isEqualTo(1);
		assertThat(status(p)).isEqualTo("return_requested");
	}

	// ── P3H-15 CSRF ──────────────────────────────────────────────────────────────────

	@Test
	void P3H_15_P511_은_CSRF_없으면_403_상태_그대로() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		assertThat(m.http().postRaw(SHOP + p.orderNo() + "/returns", body("반품", p.items().get(0), 1)).statusCode()).isEqualTo(403);
		assertThat(status(p)).isEqualTo("delivered");
		assertThat(returns(p)).isZero();
	}

	// ── P3H3-2 원래·교환 옵션 나눔(3-H3 SP-1·5). 교환은 SQL 행(settled — 주문 상태 그대로, 단위 −3,000) ──────────

	/** 그 품목의 q 개를 교환한 행(상태 status)을 SQL 로. */
	static void exchange(Placed p, UUID item, int q, String status) throws SQLException {
		RefundFixture.exchangeRow(f, p.orderId(), status, item, q, RefundFixture.variant(f, item, -3000, 5), -3000L * q);
	}

	/** 반품 품목 「품목:수량:교환 수량」. */
	static String split(UUID ret) throws SQLException {
		return one("SELECT string_agg(order_item_id || ':' || quantity || ':' || exchanged_quantity, ',') FROM return_items WHERE return_id = ?", ret);
	}

	static long asked(Placed p) throws SQLException {
		return num("SELECT count(*) FROM returns WHERE order_id = ? AND kind = 'return'", p.orderId());
	}

	@Test
	void P3H3_2_생략하면_교환_단위부터_정해_적고_보낸_값은_그대로_적힌다() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(5000, 2, 0));
		UUID item = p.items().get(0);
		exchange(p, item, 1, "settled");
		// 생략: min(q 2, x 1 − sx 0) = 1
		UUID omitted = created(ask(m.http(), p, "사이즈가 맞지 않음", item, 2));
		assertThat(split(omitted)).isEqualTo(item + ":2:1");
		assertThat(ReturnSettleApiTest.reject(operator, p, omitted, "시험 거부").statusCode()).isEqualTo(204);
		// 보낸 0 은 그대로(생략 규칙이면 1)
		UUID sent = created(askSplit(m.http(), p, "사이즈가 맞지 않음", item, 1, 0));
		assertThat(split(sent)).isEqualTo(item + ":1:0");
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H3_2_보낸_exchanged_quantity_가_음수이거나_quantity_를_넘으면_422_items_행_없음() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(5000, 2, 0));
		UUID item = p.items().get(0);
		exchange(p, item, 2, "settled");
		field(askSplit(m.http(), p, "사이즈가 맞지 않음", item, 1, -1), "items", PICK);
		field(askSplit(m.http(), p, "사이즈가 맞지 않음", item, 1, 2), "items", PICK);
		assertThat(asked(p)).isZero();
		assertThat(status(p)).isEqualTo("delivered");
		// 양 끝(quantity 와 같음)은 받는다
		assertThat(split(created(askSplit(m.http(), p, "사이즈가 맞지 않음", item, 2, 2)))).isEqualTo(item + ":2:2");
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H3_2_교환_없는_줄과_거부된_교환만_있는_줄의_e_1_은_422_items() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(5000, 2, 0), new Line(3000, 1, 0));
		UUID plain = p.items().get(0);
		UUID gone = p.items().get(1);
		exchange(p, gone, 1, "rejected");
		field(askSplit(m.http(), p, "사이즈가 맞지 않음", plain, 1, 1), "items", REMAINING);
		field(askSplit(m.http(), p, "사이즈가 맞지 않음", gone, 1, 1), "items", REMAINING);
		assertThat(asked(p)).isZero();
		assertThat(status(p)).isEqualTo("delivered");
		// 같은 줄의 원래 옵션(e 0)은 받는다
		assertThat(split(created(askSplit(m.http(), p, "사이즈가 맞지 않음", gone, 1, 0)))).isEqualTo(gone + ":1:0");
		ledgerHolds(f, p.orderId());
	}

	/** SP-5: 교환 옵션 남은 수 x − sx(B 교환의 교환 단위를 반품·정산한 뒤 0), 원래 옵션 남은 수 (n − x) − (s − sx)(A6 — 둘 다 교환하면 0). */
	@Test
	void P3H3_2_교환_옵션_남은_수를_넘으면_422_원래_옵션_남은_수를_넘으면_422_주문_delivered_그대로() throws Exception {
		Member m = member();
		Placed b = delivered(m, new Line(5000, 2, 0));
		UUID bi = b.items().get(0);
		exchange(b, bi, 1, "settled");
		UUID first = created(askSplit(m.http(), b, "사이즈가 맞지 않음", bi, 1, 1));
		json(ReturnSettleApiTest.collect(operator, b, first, "seller"), 200);
		json(ReturnSettleApiTest.settle(operator, b, first), 200);
		field(askSplit(m.http(), b, "사이즈가 맞지 않음", bi, 1, 1), "items", REMAINING);
		Placed a = delivered(m, new Line(5000, 2, 0));
		UUID ai = a.items().get(0);
		exchange(a, ai, 2, "settled");
		field(askSplit(m.http(), a, "사이즈가 맞지 않음", ai, 1, 0), "items", REMAINING);
		assertThat(List.of(asked(b), asked(a))).containsExactly(1L, 0L);
		for (Placed p : List.of(b, a)) {
			assertThat(status(p)).isEqualTo("delivered");
			ledgerHolds(f, p.orderId());
		}
	}
}
