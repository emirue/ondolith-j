package dev.ondolithj.commerce.payment;

import static dev.ondolithj.commerce.payment.RefundFixture.ledgerHolds;
import static dev.ondolithj.commerce.payment.RefundFixture.placed;
import static dev.ondolithj.commerce.payment.RefundFixture.returnRow;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.ADMIN;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.JSON;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.SHOP;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.expect;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.id;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.json;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.key;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.reauthRequired;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.refund;
import static dev.ondolithj.commerce.payment.RefundSendApiTest.pg;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import dev.ondolithj.commerce.payment.PaymentGateway.Outcome;
import dev.ondolithj.commerce.payment.RefundFixture.Line;
import dev.ondolithj.commerce.payment.RefundFixture.Placed;
import fixture.payment.FakeGateway;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.util.HashMap;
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
import tools.jackson.databind.JsonNode;

/**
 * 반품 수거 확인·거부·정산과 3-G 넓힘(3-H 스펙 PH-5~12·14·16, 2.3·2.4·2.6·2.7, P3H-4~11·14·15). 반품은 P-511 API 로 만들고, SQL 로 만드는
 * 것은 배송비 ≥ 몫인 collected(M-4)와 반품 중 3-G 거부(P3H-10)뿐이다. 가짜 PG 는 RefundSendApiTest 와 같다(조회는 남은 금액, 취소는 적용됨).
 * 돈을 쓰는 시험은 끝마다 ledgerHolds — 예외는 M-4 하나(장부가 그대로인지 따로 본다).
 */
class ReturnSettleApiTest {

	static final String FAULT = "구매자·판매자 중 하나를 고르세요";

	static final String FEE_OVER = "반품 배송비가 환불 금액 이상입니다 — 귀책과 반품 배송비 정책을 확인하세요";

	static final String CHANGED = "반품 상태가 이미 바뀌었습니다";

	static final String NO_REJECT = "수거한 반품은 거부할 수 없습니다";

	static final String SETTLE_FIRST = "수거 확인 후에 환불할 수 있습니다";

	static final String NO_REFUND = "환불 확정 권한이 없습니다";

	static final String RETURN_OPEN = "반품을 처리하는 동안에는 환불을 거부할 수 없습니다 — 반품을 정산·거부한 뒤 다시 하세요";

	static final String NO_REJECT_RETURN = "반품 환불은 거부할 수 없습니다 — 물건을 받았습니다. 다시 실행하거나, PG 밖에서 돌려줬으면 「직접 돌려줌」으로 닫으세요";

	static final String IN_FLIGHT = "결제사에 보낸 지 14일이 지나지 않았습니다 — 다시 확인하세요";

	static final String REASON = "사유를 1~500자로 적어 주세요";

	static final AtomicInteger SEQ = new AtomicInteger();

	static AuthFixture f;

	static TestHttp operator;

	static TestHttp returnOnly;

	static TestHttp refundOnly;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		f.startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		for (String[] role : List.of(new String[] { "p3h_return", "order.return" }, new String[] { "p3h_refund", "order.refund" })) {
			f.sql("INSERT INTO roles (key, name) VALUES (?, '시험')", role[0]);
			f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
					+ "WHERE r.key = ? AND p.key IN ('admin.access', 'order.view', ?)", role[0], role[1]);
		}
		operator = login("operator");
		returnOnly = login("p3h_return");
		refundOnly = login("p3h_refund");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@BeforeEach
	void configured() throws SQLException {
		FakeGateway.reset();
		FakeGateway.configure(f);
		RefundSendApiTest.ORDERS.clear();
		RefundSendApiTest.CANCELLED.clear();
	}

	@AfterEach
	void clear() throws SQLException {
		FakeGateway.reset();
		f.sql("TRUNCATE orders, products CASCADE");
		f.sql("DELETE FROM settings WHERE key LIKE 'order.return_%'");
	}

	static TestHttp login(String role) throws Exception {
		String email = "p3h-s" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, role);
		return f.loginAs(email);
	}

	record Member(UUID id, TestHttp http) {
	}

	static Member member() throws Exception {
		String email = "p3h-k" + SEQ.incrementAndGet() + "@ondolith.test";
		return new Member(f.user(email), f.loginAs(email));
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	static long num(String sql, Object... params) throws SQLException {
		return Long.parseLong(one(sql, params));
	}

	/** 배송완료 주문(회원 m, 카드 결제)을 가짜 PG 에 올린다. */
	static Placed delivered(Member m, Line... lines) throws SQLException {
		Placed p = placed(f, "delivered", m.id(), false, 0, lines);
		pg(p);
		return p;
	}

	/** A-512 반품 배송비(SQL — 저장 경로는 PolicyApiTest 가 본다). */
	static void fee(String policy, long amount) throws SQLException {
		f.sql("INSERT INTO settings (key, value) VALUES ('order.return_fee_policy', ?), ('order.return_fee_amount', ?) "
				+ "ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value", policy, Long.toString(amount));
	}

	static void settingsOff() throws SQLException {
		f.sql("DELETE FROM settings WHERE key LIKE 'payment.%'");
	}

	/** 손님 반품 요청(P-511) — 반품 id. */
	static UUID asked(Member m, Placed p, Object... itemQty) throws Exception {
		JsonNode b = json(ReturnRequestApiTest.ask(m.http(), p, "사이즈가 맞지 않음", itemQty), 201);
		return UUID.fromString(b.get("return_id").asString());
	}

	static String path(Placed p, UUID ret, String action) {
		return ADMIN + p.orderNo() + "/returns/" + ret + "/" + action;
	}

	static HttpResponse<String> collect(TestHttp http, Placed p, UUID ret, String fault) throws Exception {
		Map<String, Object> body = new HashMap<>();
		if (fault != null) {
			body.put("fault", fault);
		}
		return http.post(path(p, ret, "collect"), JSON.writeValueAsString(body));
	}

	static HttpResponse<String> reject(TestHttp http, Placed p, UUID ret, String reason) throws Exception {
		Map<String, Object> body = new HashMap<>();
		body.put("reason", reason);
		return http.post(path(p, ret, "reject"), JSON.writeValueAsString(body));
	}

	static HttpResponse<String> settle(TestHttp http, Placed p, UUID ret) throws Exception {
		return http.post(path(p, ret, "settle"), "");
	}

	/** 수거 확인(200)까지. */
	static UUID collected(Member m, Placed p, String fault, Object... itemQty) throws Exception {
		UUID ret = asked(m, p, itemQty);
		json(collect(operator, p, ret, fault), 200);
		return ret;
	}

	/** 정산 응답의 환불 id. */
	static UUID refundOf(JsonNode settled) {
		return UUID.fromString(settled.get("refund").get("id").asString());
	}

	static void settled(JsonNode r, UUID ret, String status, long amount, String result) {
		assertThat(r.propertyNames()).as(r.toString()).containsExactlyInAnyOrder("return_id", "status", "refund");
		assertThat(r.get("return_id").asString()).isEqualTo(ret.toString());
		assertThat(r.get("status").asString()).isEqualTo("settled");
		assertThat(r.get("refund").propertyNames()).as(r.toString()).containsExactlyInAnyOrder("id", "status", "amount", "result");
		assertThat(r.get("refund").get("status").asString()).as(r.toString()).isEqualTo(status);
		assertThat(r.get("refund").get("amount").asLong()).as(r.toString()).isEqualTo(amount);
		assertThat(r.get("refund").get("result").asString()).as(r.toString()).isEqualTo(result);
	}

	static String status(Placed p) throws SQLException {
		return one("SELECT status FROM orders WHERE id = ?", p.orderId());
	}

	static String ret(UUID id) throws SQLException {
		return one("SELECT status || '|' || coalesce(fault, '-') || '|' || coalesce(fee_policy, '-') || '|' || coalesce(fee_amount::text, '-') "
				+ "|| '|' || coalesce(reject_reason, '-') FROM returns WHERE id = ?", id);
	}

	static long refunds(Placed p) throws SQLException {
		return num("SELECT count(*) FROM refunds WHERE order_id = ?", p.orderId());
	}

	static long refunded(Placed p) throws SQLException {
		return num("SELECT refunded_amount FROM payments WHERE id = ?", p.paymentId());
	}

	static long settledQty(UUID item) throws SQLException {
		return num("SELECT settled_quantity FROM order_items WHERE id = ?", item);
	}

	/** 「상태|kind|금액|done_via」. */
	static String refundRow(UUID id) throws SQLException {
		return one("SELECT status || '|' || kind || '|' || amount || '|' || coalesce(done_via, '-') FROM refunds WHERE id = ?", id);
	}

	static String refundItems(UUID id) throws SQLException {
		return one("SELECT coalesce(string_agg(order_item_id || ':' || quantity || ':' || amount, ',' ORDER BY order_item_id), '') "
				+ "FROM refund_items WHERE refund_id = ?", id);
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

	// ── P3H-4 수거 확인 ──────────────────────────────────────────────────────────────

	@Test
	void P3H_4_구매자_deduct_3000_은_스냅샷_판매자는_0_separate_는_그대로() throws Exception {
		Member m = member();
		fee("deduct", 3000);
		Placed buyer = delivered(m, new Line(10000, 1, 0));
		Placed seller = delivered(m, new Line(10000, 1, 0));
		UUID b = asked(m, buyer, buyer.items().get(0), 1);
		UUID s = asked(m, seller, seller.items().get(0), 1);
		JsonNode r = json(collect(operator, buyer, b, "buyer"), 200);
		assertThat(r.propertyNames()).containsExactlyInAnyOrder("return_id", "status", "fee_policy", "fee_amount");
		assertThat(List.of(r.get("return_id").asString(), r.get("status").asString(), r.get("fee_policy").asString(), r.get("fee_amount").asString()))
			.containsExactly(b.toString(), "collected", "deduct", "3000");
		JsonNode z = json(collect(operator, seller, s, "seller"), 200);
		assertThat(List.of(z.get("fee_policy").asString(), z.get("fee_amount").asString())).containsExactly("deduct", "0");
		assertThat(ret(b)).isEqualTo("collected|buyer|deduct|3000|-");
		assertThat(ret(s)).isEqualTo("collected|seller|deduct|0|-");
		fee("separate", 3000);
		Placed sep = delivered(m, new Line(10000, 1, 0));
		UUID x = asked(m, sep, sep.items().get(0), 1);
		json(collect(operator, sep, x, "buyer"), 200);
		assertThat(ret(x)).isEqualTo("collected|buyer|separate|3000|-");
		for (Placed p : List.of(buyer, seller, sep)) {
			assertThat(status(p)).isEqualTo("return_collected");
			// 수거 확인은 장부를 바꾸지 않는다(PH-13)
			assertThat(List.of(refunds(p), refunded(p), settledQty(p.items().get(0)))).containsExactly(0L, 0L, 0L);
			ledgerHolds(f, p.orderId());
		}
		assertThat(logs(buyer)).containsExactly("order.return|수거 확인 buyer · deduct 3000 · " + id8(b));
		assertThat(logs(seller)).containsExactly("order.return|수거 확인 seller · deduct 0 · " + id8(s));
	}

	@Test
	void P3H_4_deduct_배송비가_몫_이상이면_422_반품_주문_그대로_separate_는_200() throws Exception {
		Member m = member();
		fee("deduct", 10000);
		Placed p = delivered(m, new Line(10000, 1, 0));
		UUID r = asked(m, p, p.items().get(0), 1);
		HttpResponse<String> refused = collect(operator, p, r, "buyer");
		expect(refused, 422, FEE_OVER);
		assertThat(refused.body()).doesNotContain("거부");
		assertThat(ret(r)).isEqualTo("requested|-|-|-|-");
		assertThat(status(p)).isEqualTo("return_requested");
		assertThat(logs(p)).isEmpty();
		// 한 칸 아래는 지난다
		fee("deduct", 9999);
		json(collect(operator, p, r, "buyer"), 200);
		assertThat(ret(r)).isEqualTo("collected|buyer|deduct|9999|-");
		// 같은 값이어도 separate 면 빼지 않는다
		fee("separate", 10000);
		Placed q = delivered(m, new Line(10000, 1, 0));
		UUID s = asked(m, q, q.items().get(0), 1);
		json(collect(operator, q, s, "buyer"), 200);
		assertThat(ret(s)).isEqualTo("collected|buyer|separate|10000|-");
		ledgerHolds(f, p.orderId());
		ledgerHolds(f, q.orderId());
	}

	@Test
	void P3H_4_fault_없음_x_는_422() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		UUID r = asked(m, p, p.items().get(0), 1);
		for (String bad : new String[] { null, "", "x", "BUYER" }) {
			HttpResponse<String> res = collect(operator, p, r, bad);
			assertThat(json(res, 422).at("/errors/fault").asString()).as(bad + " " + res.body()).isEqualTo(FAULT);
		}
		assertThat(ret(r)).isEqualTo("requested|-|-|-|-");
		assertThat(status(p)).isEqualTo("return_requested");
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H_4_기록이_실패하면_수거_확인도_되돌린다() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		UUID r = asked(m, p, p.items().get(0), 1);
		f.sql("CREATE FUNCTION p3h_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'p3h'; END $$");
		try {
			f.sql("CREATE TRIGGER p3h_fail BEFORE INSERT ON operation_logs FOR EACH ROW WHEN (NEW.action = 'order.return') "
					+ "EXECUTE FUNCTION p3h_fail()");
			HttpResponse<String> res = collect(operator, p, r, "buyer");
			assertThat(res.statusCode()).as(res.body()).isEqualTo(500);
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS p3h_fail ON operation_logs");
			f.sql("DROP FUNCTION IF EXISTS p3h_fail()");
		}
		assertThat(ret(r)).isEqualTo("requested|-|-|-|-");
		assertThat(status(p)).isEqualTo("return_requested");
		ledgerHolds(f, p.orderId());
	}

	// ── P3H-5 스냅샷(④) ──────────────────────────────────────────────────────────────

	@Test
	void P3H_5_수거_뒤_A512_를_deduct_9000_으로_바꿔도_스냅샷_3000_으로_정산() throws Exception {
		Member m = member();
		fee("deduct", 3000);
		Placed p = delivered(m, new Line(10000, 1, 0));
		UUID r = collected(m, p, "buyer", p.items().get(0), 1);
		fee("deduct", 9000);
		JsonNode s = json(settle(operator, p, r), 200);
		settled(s, r, "done", 7000, "done");
		assertThat(refundRow(refundOf(s))).isEqualTo("done|return|7000|pg");
		assertThat(ret(r)).isEqualTo("settled|buyer|deduct|3000|-");
		ledgerHolds(f, p.orderId());
	}

	// ── P3H-6 정산은 수거 확인 뒤(①) ─────────────────────────────────────────────────

	@Test
	void P3H_6_requested_정산은_409_수거_확인_후에_문구_환불_행_선점_PG_0() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 2, 0));
		UUID r = asked(m, p, p.items().get(0), 2);
		expect(settle(operator, p, r), 409, SETTLE_FIRST);
		assertThat(ret(r)).isEqualTo("requested|-|-|-|-");
		assertThat(status(p)).isEqualTo("return_requested");
		assertThat(List.of(refunds(p), refunded(p), settledQty(p.items().get(0)))).containsExactly(0L, 0L, 0L);
		assertThat(FakeGateway.CANCELS.get()).isZero();
		assertThat(logs(p)).isEmpty();
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H_6_A506_반품_상태에서_refunded_로는_422() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		UUID r = asked(m, p, p.items().get(0), 1);
		String path = ADMIN + p.orderNo() + "/transition";
		assertThat(operator.post(path, "{\"from\":\"return_requested\",\"to\":\"refunded\"}").statusCode()).isEqualTo(422);
		json(collect(operator, p, r, "buyer"), 200);
		assertThat(operator.post(path, "{\"from\":\"return_collected\",\"to\":\"refunded\"}").statusCode()).isEqualTo(422);
		assertThat(status(p)).isEqualTo("return_collected");
		ledgerHolds(f, p.orderId());
	}

	@Test
	@Timeout(60)
	void P3H_6_같은_반품의_정산_둘은_하나만_PG_1회() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 2, 0));
		UUID r = collected(m, p, "buyer", p.items().get(0), 2);
		CompletableFuture<HttpResponse<String>> a;
		CompletableFuture<HttpResponse<String>> b;
		try (Connection h = hold()) {
			run(h, "SELECT 1 FROM orders WHERE id = ? FOR NO KEY UPDATE", p.orderId());
			a = operator.postAsync(path(p, r, "settle"), "", Duration.ofSeconds(40));
			b = operator.postAsync(path(p, r, "settle"), "", Duration.ofSeconds(40));
			f.awaitLockWaiters(2);
			h.commit();
		}
		HttpResponse<String> ra = a.get(30, TimeUnit.SECONDS);
		HttpResponse<String> rb = b.get(30, TimeUnit.SECONDS);
		assertThat(List.of(ra.statusCode(), rb.statusCode())).as(ra.body() + " / " + rb.body()).containsExactlyInAnyOrder(200, 409);
		expect(ra.statusCode() == 409 ? ra : rb, 409, CHANGED);
		assertThat(FakeGateway.CANCELS.get()).isEqualTo(1);
		assertThat(refunds(p)).isEqualTo(1);
		assertThat(refunded(p)).isEqualTo(20000);
		assertThat(status(p)).isEqualTo("refunded");
		ledgerHolds(f, p.orderId());
	}

	@Test
	@Timeout(60)
	void P3H_6_같은_반품의_수거_확인과_거부는_하나만() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		UUID r = asked(m, p, p.items().get(0), 1);
		CompletableFuture<HttpResponse<String>> a;
		CompletableFuture<HttpResponse<String>> b;
		try (Connection h = hold()) {
			run(h, "SELECT 1 FROM orders WHERE id = ? FOR NO KEY UPDATE", p.orderId());
			a = operator.postAsync(path(p, r, "collect"), "{\"fault\":\"buyer\"}", Duration.ofSeconds(40));
			b = operator.postAsync(path(p, r, "reject"), "{\"reason\":\"사진과 다름\"}", Duration.ofSeconds(40));
			f.awaitLockWaiters(2);
			h.commit();
		}
		HttpResponse<String> ra = a.get(30, TimeUnit.SECONDS);
		HttpResponse<String> rb = b.get(30, TimeUnit.SECONDS);
		String both = ra.statusCode() + "/" + rb.statusCode();
		assertThat(both).as(ra.body() + " / " + rb.body()).isIn("200/409", "409/204");
		if (ra.statusCode() == 200) {
			expect(rb, 409, NO_REJECT);
			assertThat(ret(r)).startsWith("collected|");
			assertThat(status(p)).isEqualTo("return_collected");
		}
		else {
			expect(ra, 409, CHANGED);
			assertThat(ret(r)).startsWith("rejected|");
			assertThat(status(p)).isEqualTo("delivered");
		}
		assertThat(logs(p)).hasSize(1);
		ledgerHolds(f, p.orderId());
	}

	// ── P3H-7 금액(스펙 손셈) ────────────────────────────────────────────────────────

	@Test
	void P3H_7_a_net_10000_n_3_에서_P507_1개_뒤_2개_반품_deduct_3667_separate_6667_seller_6667() throws Exception {
		Member m = member();
		Map<String, Long> want = new java.util.LinkedHashMap<>();
		want.put("deduct|buyer", 3667L);
		want.put("separate|buyer", 6667L);
		want.put("deduct|seller", 6667L);
		for (Map.Entry<String, Long> e : want.entrySet()) {
			String[] k = e.getKey().split("\\|");
			fee(k[0], 3000);
			// net 10,000(3,334 × 3 − 2)
			Placed p = delivered(m, new Line(3334, 3, 2));
			UUID item = p.items().get(0);
			JsonNode first = json(refund(operator, ADMIN, p, key(), item, 1), 201);
			assertThat(first.get("amount").asLong()).isEqualTo(3333);
			UUID r = collected(m, p, k[1], item, 2);
			JsonNode s = json(settle(operator, p, r), 200);
			settled(s, r, "done", e.getValue(), "done");
			UUID refund = refundOf(s);
			assertThat(refundRow(refund)).as(e.getKey()).isEqualTo("done|return|" + e.getValue() + "|pg");
			// 장부의 품목 몫은 배송비를 빼기 전(PH-9)
			assertThat(refundItems(refund)).as(e.getKey()).isEqualTo(item + ":2:6667");
			assertThat(FakeGateway.CANCEL_ARGS.getLast().get(2)).as(e.getKey()).isEqualTo(e.getValue());
			assertThat(refunded(p)).isEqualTo(3333 + e.getValue());
			assertThat(settledQty(item)).isEqualTo(3);
			assertThat(status(p)).isEqualTo("refunded");
			ledgerHolds(f, p.orderId());
		}
	}

	@Test
	void P3H_7_b_반품_1개_정산_뒤_남은_1개_P507_은_5000_합_10000() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(5000, 2, 0));
		UUID item = p.items().get(0);
		UUID r = collected(m, p, "buyer", item, 1);
		JsonNode s = json(settle(operator, p, r), 200);
		settled(s, r, "done", 5000, "done");
		assertThat(refundItems(refundOf(s))).isEqualTo(item + ":1:5000");
		assertThat(status(p)).isEqualTo("delivered");
		JsonNode rest = json(refund(m.http(), SHOP, p, key(), item, 1), 201);
		assertThat(rest.get("amount").asLong()).isEqualTo(5000);
		assertThat(refunded(p)).isEqualTo(10000);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H_7_c_품목_둘_net_7000_과_0_은_refund_items_둘_환불_7000() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 3000, new Line(7000, 1, 0), new Line(0, 2, 0));
		pg(p);
		UUID a = p.items().get(0);
		UUID b = p.items().get(1);
		UUID r = collected(m, p, "buyer", a, 1, b, 2);
		JsonNode s = json(settle(operator, p, r), 200);
		settled(s, r, "done", 7000, "done");
		assertThat(refundItems(refundOf(s)).split(",")).containsExactlyInAnyOrder(a + ":1:7000", b + ":2:0");
		// 주문 배송비는 반품 정산에 들지 않는다(PH-10)
		assertThat(refunded(p)).isEqualTo(7000);
		assertThat(status(p)).isEqualTo("refunded");
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H_7_d_net_0_만이면_0원_환불_행이_zero_로_done() throws Exception {
		Member m = member();
		fee("deduct", 3000);
		Placed p = placed(f, "delivered", m.id(), false, 3000, new Line(0, 1, 0));
		pg(p);
		UUID r = collected(m, p, "buyer", p.items().get(0), 1);
		JsonNode s = json(settle(operator, p, r), 200);
		// 몫이 0 이면 배송비를 빼지 않는다(0 − 3000 이 아니다)
		settled(s, r, "done", 0, "done");
		assertThat(refundRow(refundOf(s))).isEqualTo("done|return|0|zero");
		assertThat(FakeGateway.CANCELS.get()).isZero();
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
		assertThat(status(p)).isEqualTo("refunded");
		ledgerHolds(f, p.orderId());
	}

	// ── P3H-8 보내기와 종료 ───────────────────────────────────────────────────────────

	@Test
	void P3H_8_Done_이면_남은_품목_있으면_delivered_전_품목이면_refunded() throws Exception {
		Member m = member();
		Placed part = delivered(m, new Line(10000, 2, 0));
		Placed all = delivered(m, new Line(10000, 2, 0));
		settled(json(settle(operator, part, collected(m, part, "buyer", part.items().get(0), 1)), 200), returnOf(part), "done", 10000, "done");
		settled(json(settle(operator, all, collected(m, all, "buyer", all.items().get(0), 2)), 200), returnOf(all), "done", 20000, "done");
		assertThat(status(part)).isEqualTo("delivered");
		assertThat(status(all)).isEqualTo("refunded");
		ledgerHolds(f, part.orderId());
		ledgerHolds(f, all.orderId());
	}

	static UUID returnOf(Placed p) throws SQLException {
		return UUID.fromString(one("SELECT id FROM returns WHERE order_id = ?", p.orderId()));
	}

	@Test
	void P3H_8_불명이면_delivered_와_sent() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 2, 0));
		UUID r = collected(m, p, "buyer", p.items().get(0), 2);
		FakeGateway.onCancel = k -> new Outcome.Unknown("timeout");
		JsonNode s = json(settle(operator, p, r), 200);
		settled(s, r, "sent", 20000, "sent");
		assertThat(refundRow(refundOf(s))).isEqualTo("sent|return|20000|-");
		// 돈의 결과를 모르면 주문은 「환불」이 아니다(PH-10)
		assertThat(status(p)).isEqualTo("delivered");
		assertThat(ret(r)).startsWith("settled|");
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H_8_가상계좌는_virtual_account_설정_꺼짐은_disabled_환불_requested() throws Exception {
		Member m = member();
		Placed va = placed(f, "delivered", m.id(), true, 0, new Line(10000, 1, 0));
		pg(va);
		JsonNode s = json(settle(operator, va, collected(m, va, "buyer", va.items().get(0), 1)), 200);
		settled(s, returnOf(va), "requested", 10000, "virtual_account");
		assertThat(refundRow(refundOf(s))).isEqualTo("requested|return|10000|-");
		Placed off = delivered(m, new Line(10000, 1, 0));
		UUID r = collected(m, off, "buyer", off.items().get(0), 1);
		settingsOff();
		JsonNode d = json(settle(operator, off, r), 200);
		settled(d, r, "requested", 10000, "disabled");
		assertThat(FakeGateway.CANCELS.get()).isZero();
		for (Placed p : List.of(va, off)) {
			assertThat(status(p)).isEqualTo("delivered");
			ledgerHolds(f, p.orderId());
		}
	}

	@Test
	void P3H_8_배송비가_몫_이상인_collected_정산은_500_되돌림() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		UUID item = p.items().get(0);
		// 수거 확인은 이 반품을 막는다 — SQL 로만 생긴다(M-4)
		UUID r = returnRow(f, p.orderId(), "collected", "buyer", "deduct", 10000L, item, 1);
		HttpResponse<String> res = settle(operator, p, r);
		assertThat(res.statusCode()).as(res.body()).isEqualTo(500);
		assertThat(ret(r)).isEqualTo("collected|buyer|deduct|10000|-");
		assertThat(status(p)).isEqualTo("return_collected");
		assertThat(List.of(refunds(p), refunded(p), settledQty(item))).containsExactly(0L, 0L, 0L);
		assertThat(FakeGateway.CANCELS.get()).isZero();
		assertThat(logs(p)).isEmpty();
	}

	@Test
	void P3H_8_작업_로그는_정산_요약과_send_실행_1() throws Exception {
		Member m = member();
		fee("deduct", 3000);
		Placed a = delivered(m, new Line(10000, 1, 0));
		UUID ra = collected(m, a, "buyer", a.items().get(0), 1);
		UUID fa = refundOf(json(settle(operator, a, ra), 200));
		assertThat(logs(a)).containsExactly("order.return|수거 확인 buyer · deduct 3000 · " + id8(ra),
				"order.return|정산 7000 (배송비 3000 차감) → 환불 #" + id8(fa) + " · " + id8(ra), "order.refund|실행 #1 · " + id8(fa));
		fee("separate", 3000);
		Placed b = delivered(m, new Line(10000, 1, 0));
		UUID rb = collected(m, b, "buyer", b.items().get(0), 1);
		UUID fb = refundOf(json(settle(operator, b, rb), 200));
		assertThat(logs(b)).containsExactly("order.return|수거 확인 buyer · separate 3000 · " + id8(rb),
				"order.return|정산 10000 (배송비 3000 별도) → 환불 #" + id8(fb) + " · " + id8(rb), "order.refund|실행 #1 · " + id8(fb));
		// 배송비 0 은 괄호 없음. 설정이 꺼지면 send 가 쓰기 전에 돌아가 정산 한 줄뿐(해석 5)
		Placed c = delivered(m, new Line(10000, 1, 0));
		UUID rc = collected(m, c, "seller", c.items().get(0), 1);
		settingsOff();
		UUID fc = refundOf(json(settle(operator, c, rc), 200));
		assertThat(logs(c)).containsExactly("order.return|수거 확인 seller · separate 0 · " + id8(rc),
				"order.return|정산 10000 → 환불 #" + id8(fc) + " · " + id8(rc));
		for (Placed p : List.of(a, b, c)) {
			ledgerHolds(f, p.orderId());
		}
	}

	// ── P3H-9 권한 ───────────────────────────────────────────────────────────────────

	@Test
	void P3H_9_order_return_만이면_수거_거부는_되고_정산은_403_쓴_것_없음() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		Placed q = delivered(m, new Line(10000, 1, 0));
		UUID r = asked(m, p, p.items().get(0), 1);
		UUID s = asked(m, q, q.items().get(0), 1);
		json(collect(returnOnly, p, r, "buyer"), 200);
		assertThat(reject(returnOnly, q, s, "사진과 다름").statusCode()).isEqualTo(204);
		long logs = logs(p).size();
		expect(settle(returnOnly, p, r), 403, NO_REFUND);
		assertThat(ret(r)).startsWith("collected|");
		assertThat(status(p)).isEqualTo("return_collected");
		assertThat(List.of(refunds(p), refunded(p), settledQty(p.items().get(0)))).containsExactly(0L, 0L, 0L);
		assertThat(logs(p)).hasSize((int) logs);
		assertThat(FakeGateway.CANCELS.get()).isZero();
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H_9_order_refund_만이면_수거_403() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		UUID r = asked(m, p, p.items().get(0), 1);
		assertThat(collect(refundOnly, p, r, "buyer").statusCode()).isEqualTo(403);
		assertThat(reject(refundOnly, p, r, "사진과 다름").statusCode()).isEqualTo(403);
		json(collect(operator, p, r, "buyer"), 200);
		assertThat(settle(refundOnly, p, r).statusCode()).isEqualTo(403);
		assertThat(ret(r)).startsWith("collected|");
		assertThat(refunds(p)).isZero();
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H_9_재인증_없으면_정산_403() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		UUID r = collected(m, p, "buyer", p.items().get(0), 1);
		TestHttp stale = login("operator");
		f.reauthAt(stale, null);
		reauthRequired(settle(stale, p, r));
		assertThat(ret(r)).startsWith("collected|");
		assertThat(status(p)).isEqualTo("return_collected");
		assertThat(List.of(refunds(p), refunded(p))).containsExactly(0L, 0L);
		ledgerHolds(f, p.orderId());
	}

	// ── P3H-10 3-G 넓힘(Ruling 1) ────────────────────────────────────────────────────

	@Test
	void P3H_10_반품_환불_거부는_409() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		UUID r = collected(m, p, "buyer", p.items().get(0), 1);
		settingsOff();
		UUID refund = refundOf(json(settle(operator, p, r), 200));
		assertThat(refundRow(refund)).isEqualTo("requested|return|10000|-");
		expect(RefundCloseApiTest.reject(operator, p, refund, "물건이 상함"), 409, NO_REJECT_RETURN);
		assertThat(refundRow(refund)).isEqualTo("requested|return|10000|-");
		assertThat(List.of(refunded(p), settledQty(p.items().get(0)))).containsExactly(10000L, 1L);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H_10_반품_중_P507_거부는_409_장부_그대로_정산_뒤는_204() throws Exception {
		Member m = member();
		// 반품 전에 들어온 P-507 requested(1개 3,333)가 있는 주문 둘 — 하나는 반품접수, 하나는 반품수거
		Placed open = delivered(m, new Line(3334, 3, 2));
		Placed held = delivered(m, new Line(3334, 3, 2));
		Map<Placed, UUID> before = new HashMap<>();
		for (Placed p : List.of(open, held)) {
			before.put(p, id(json(refund(m.http(), SHOP, p, key(), p.items().get(0), 1), 201)));
		}
		returnRow(f, open.orderId(), "requested", null, null, null, open.items().get(0), 2);
		UUID r = returnRow(f, held.orderId(), "collected", "buyer", "deduct", 0L, held.items().get(0), 2);
		for (Placed p : List.of(open, held)) {
			expect(RefundCloseApiTest.reject(operator, p, before.get(p), "다시 고르세요"), 409, RETURN_OPEN);
			assertThat(refundRow(before.get(p))).isEqualTo("requested|partial|3333|-");
			assertThat(List.of(refunded(p), settledQty(p.items().get(0)))).containsExactly(3333L, 1L);
			ledgerHolds(f, p.orderId());
		}
		// 정산하면 주문이 delivered 로 돌아와 거부가 열린다
		settled(json(settle(operator, held, r), 200), r, "done", 6667, "done");
		assertThat(status(held)).isEqualTo("delivered");
		assertThat(RefundCloseApiTest.reject(operator, held, before.get(held), "다시 고르세요").statusCode()).isEqualTo(204);
		assertThat(refundRow(before.get(held))).isEqualTo("rejected|partial|3333|-");
		assertThat(List.of(refunded(held), settledQty(held.items().get(0)))).containsExactly(6667L, 2L);
		ledgerHolds(f, held.orderId());
	}

	@Test
	void P3H_10_카드_반품_환불_requested_직접_돌려줌_200_direct_14일_안_sent_는_409() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		UUID r = collected(m, p, "buyer", p.items().get(0), 1);
		settingsOff();
		UUID requested = refundOf(json(settle(operator, p, r), 200));
		JsonNode d = json(RefundCloseApiTest.resolve(operator, p, requested, "계좌로 보냄", true), 200);
		assertThat(List.of(d.get("status").asString(), d.get("done_via").asString())).containsExactly("done", "direct");
		assertThat(status(p)).isEqualTo("refunded");
		ledgerHolds(f, p.orderId());
		// 보낸 지 14일 안의 sent 는 다시 확인부터
		FakeGateway.configure(f);
		Placed q = delivered(m, new Line(10000, 1, 0));
		UUID s = collected(m, q, "buyer", q.items().get(0), 1);
		FakeGateway.onCancel = k -> new Outcome.Unknown("timeout");
		UUID sent = refundOf(json(settle(operator, q, s), 200));
		expect(RefundCloseApiTest.resolve(operator, q, sent, "계좌로 보냄", true), 409, IN_FLIGHT);
		assertThat(refundRow(sent)).isEqualTo("sent|return|10000|-");
		ledgerHolds(f, q.orderId());
	}

	// ── P3H-11 거부 ──────────────────────────────────────────────────────────────────

	@Test
	void P3H_11_거부는_rejected_와_delivered_delivered_at_그대로_로그_다시_요청_201() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 2, 0));
		f.sql("UPDATE orders SET delivered_at = now() - interval '2 days' WHERE id = ?", p.orderId());
		String at = one("SELECT delivered_at::text FROM orders WHERE id = ?", p.orderId());
		UUID r = asked(m, p, p.items().get(0), 2);
		assertThat(reject(operator, p, r, "  사진과 다름 \n").statusCode()).isEqualTo(204);
		assertThat(ret(r)).isEqualTo("rejected|-|-|-|사진과 다름");
		assertThat(status(p)).isEqualTo("delivered");
		assertThat(one("SELECT delivered_at::text FROM orders WHERE id = ?", p.orderId())).isEqualTo(at);
		assertThat(logs(p)).containsExactly("order.return|거부 · " + id8(r));
		// 끝난 반품은 다음 요청을 막지 않는다
		UUID again = asked(m, p, p.items().get(0), 2);
		assertThat(again).isNotEqualTo(r);
		assertThat(status(p)).isEqualTo("return_requested");
		assertThat(List.of(refunds(p), refunded(p))).containsExactly(0L, 0L);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H_11_collected_거부_409_사유_없음_422() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		UUID r = asked(m, p, p.items().get(0), 1);
		for (String bad : new String[] { null, "", "  \n", "가".repeat(501) }) {
			HttpResponse<String> res = reject(operator, p, r, bad);
			assertThat(json(res, 422).at("/errors/reason").asString()).as(res.body()).isEqualTo(REASON);
		}
		assertThat(ret(r)).isEqualTo("requested|-|-|-|-");
		json(collect(operator, p, r, "buyer"), 200);
		expect(reject(operator, p, r, "사진과 다름"), 409, NO_REJECT);
		assertThat(ret(r)).startsWith("collected|");
		assertThat(status(p)).isEqualTo("return_collected");
		// 끝난 반품에는 수거 확인도 거부도 409
		settled(json(settle(operator, p, r), 200), r, "done", 10000, "done");
		expect(collect(operator, p, r, "buyer"), 409, CHANGED);
		expect(reject(operator, p, r, "사진과 다름"), 409, CHANGED);
		expect(settle(operator, p, r), 409, CHANGED);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H_11_다른_주문의_반품_id_와_없는_주문은_404() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		Placed q = delivered(m, new Line(10000, 1, 0));
		UUID r = asked(m, p, p.items().get(0), 1);
		asked(m, q, q.items().get(0), 1);
		for (String action : List.of("collect", "reject", "settle")) {
			String body = action.equals("collect") ? "{\"fault\":\"buyer\"}" : action.equals("reject") ? "{\"reason\":\"사유\"}" : "";
			for (String path : List.of(path(q, r, action), path(p, UUID.randomUUID(), action),
					ADMIN + "20261215-P3GYYYYYYY/returns/" + r + "/" + action)) {
				expect(operator.post(path, body), 404, ReturnRequestApiTest.NOT_FOUND);
			}
		}
		assertThat(ret(r)).isEqualTo("requested|-|-|-|-");
		ledgerHolds(f, p.orderId());
	}

	/** 3-H2 P3H2-12(a)·V13: 반품 경로(수거 확인·거부·정산)는 반품 행만 본다 — 교환 id 는 셋 다 404 이고 교환 행·주문·재고·장부가 그대로다. */
	@Test
	void P3H2_12_반품_경로에_교환_id_는_404() throws Exception {
		Member m = member();
		for (String status : List.of("requested", "collected")) {
			Placed p = delivered(m, new Line(10000, 1, 0));
			UUID item = p.items().get(0);
			UUID v = RefundFixture.variant(f, item, 0, 5);
			UUID x = RefundFixture.exchangeRow(f, p.orderId(), status, item, 1, v, -2000);
			expect(collect(operator, p, x, "buyer"), 404, ReturnRequestApiTest.NOT_FOUND);
			expect(reject(operator, p, x, "사진과 다름"), 404, ReturnRequestApiTest.NOT_FOUND);
			expect(settle(operator, p, x), 404, ReturnRequestApiTest.NOT_FOUND);
			assertThat(ret(x)).as(status).isEqualTo(status + "|-|-|-|-");
			assertThat(status(p)).isEqualTo("exchange_" + status);
			assertThat(List.of(num("SELECT stock FROM product_variants WHERE id = ?", v),
					num("SELECT v.stock FROM product_variants v JOIN order_items i ON i.variant_id = v.id WHERE i.id = ?", item), settledQty(item),
					refunds(p), refunded(p))).as(status).containsExactly(5L, (long) RefundFixture.STOCK, 0L, 0L, 0L);
			ledgerHolds(f, p.orderId());
		}
	}

	// ── P3H-14 cancelReason ──────────────────────────────────────────────────────────

	@Test
	void P3H_14_반품_환불의_cancelReason_은_반품_환불() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		UUID r = collected(m, p, "buyer", p.items().get(0), 1);
		UUID refund = refundOf(json(settle(operator, p, r), 200));
		assertThat(FakeGateway.CANCEL_ARGS).hasSize(1);
		assertThat(FakeGateway.CANCEL_ARGS.getFirst()).containsExactly(p.paymentKey(), "반품 환불", 10000L, "refund-" + refund + "-1");
		ledgerHolds(f, p.orderId());
	}

	// ── P3H-15 CSRF ──────────────────────────────────────────────────────────────────

	@Test
	void P3H_15_수거_거부_정산은_CSRF_없으면_403_상태_그대로() throws Exception {
		Member m = member();
		Placed p = delivered(m, new Line(10000, 1, 0));
		UUID r = asked(m, p, p.items().get(0), 1);
		assertThat(operator.postRaw(path(p, r, "collect"), "{\"fault\":\"buyer\"}").statusCode()).isEqualTo(403);
		assertThat(operator.postRaw(path(p, r, "reject"), "{\"reason\":\"사유\"}").statusCode()).isEqualTo(403);
		assertThat(ret(r)).isEqualTo("requested|-|-|-|-");
		json(collect(operator, p, r, "buyer"), 200);
		assertThat(operator.postRaw(path(p, r, "settle"), "").statusCode()).isEqualTo(403);
		assertThat(ret(r)).startsWith("collected|");
		assertThat(status(p)).isEqualTo("return_collected");
		assertThat(refunds(p)).isZero();
		ledgerHolds(f, p.orderId());
	}
}
