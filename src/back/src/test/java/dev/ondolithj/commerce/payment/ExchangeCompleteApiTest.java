package dev.ondolithj.commerce.payment;

import static dev.ondolithj.commerce.payment.RefundFixture.ledgerHolds;
import static dev.ondolithj.commerce.payment.RefundFixture.placed;
import static dev.ondolithj.commerce.payment.RefundFixture.variant;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.ADMIN;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.SHOP;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.expect;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.json;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.key;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.reauthRequired;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.refund;
import static dev.ondolithj.commerce.payment.RefundSendApiTest.pg;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
 * 교환 완료와 3-G 넓힘, 교환 송장·도착(3-H2 스펙 PX-9·10·14~16·23, 2.3 complete, 2.5, 2.6, P3H2-5·6(a)·10·14(complete)). 교환은 P-512 → 수거 확인 API 로 만들고,
 * SQL 로 만드는 것은 장부 불변식의 자체 검사뿐이다. 가짜 PG 는 RefundSendApiTest 와 같다(조회는 남은 금액,
 * 취소는 적용됨). 돈을 쓰는 시험은 끝마다 ledgerHolds.
 */
class ExchangeCompleteApiTest {

	static final String COLLECT_FIRST = "수거 확인 후에 교환을 마칠 수 있습니다";

	static final String CHANGED = "교환 상태가 이미 바뀌었습니다";

	static final String NO_REFUND = "환불 확정 권한이 없습니다";

	static final String NO_REJECT_EXCHANGE = "교환 차액 환불은 거부할 수 없습니다 — 교환을 마쳤습니다. 다시 실행하거나, PG 밖에서 돌려줬으면 「직접 돌려줌」으로 닫으세요";

	static final String NO_SHIPMENT = "교환품 송장을 먼저 넣으세요";

	static final String GHOST = "20261215-P3GYYYYYYY";

	static final AtomicInteger SEQ = new AtomicInteger();

	static AuthFixture f;

	static TestHttp operator;

	static TestHttp returnOnly;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		f.startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		f.sql("INSERT INTO roles (key, name) VALUES ('p3h2_return', '시험')");
		f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
				+ "WHERE r.key = 'p3h2_return' AND p.key IN ('admin.access', 'order.view', 'order.return')");
		operator = login("operator");
		returnOnly = login("p3h2_return");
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
	}

	static TestHttp login(String role) throws Exception {
		String email = "p3h2-c" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, role);
		return f.loginAs(email);
	}

	record Member(UUID id, TestHttp http) {
	}

	static Member member() throws Exception {
		String email = "p3h2-k" + SEQ.incrementAndGet() + "@ondolith.test";
		return new Member(f.user(email), f.loginAs(email));
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	static long num(String sql, Object... params) throws SQLException {
		return Long.parseLong(one(sql, params));
	}

	/** 배송완료 주문(회원 m, 카드 결제, 배송비 shippingFee)을 가짜 PG 에 올린다. */
	static Placed delivered(Member m, long shippingFee, Line... lines) throws SQLException {
		Placed p = placed(f, "delivered", m.id(), false, shippingFee, lines);
		pg(p);
		return p;
	}

	/** 품목의 q 개를 단가 차액 unitDiff 조합(품목 조합의 차액은 0)으로 교환 요청(P-512)하고 수거 확인까지. 교환 id. */
	static UUID collected(Member m, Placed p, UUID item, int q, int unitDiff) throws Exception {
		UUID v = variant(f, item, unitDiff, 5);
		UUID x = ExchangeRequestApiTest.created(ExchangeRequestApiTest.ask(m.http(), p, item, q, v, "색을 바꿔 주세요"), (long) unitDiff * q);
		assertThat(ExchangeRequestApiTest.collect(operator, p, x).statusCode()).isEqualTo(204);
		return x;
	}

	static String path(Placed p, UUID exchange) {
		return ExchangeRequestApiTest.path(p, exchange, "complete");
	}

	static HttpResponse<String> complete(TestHttp http, Placed p, UUID exchange) throws Exception {
		return http.post(path(p, exchange), "");
	}

	/** 200 이고 칸이 셋, 주문 상태 exchange_shipped. 환불 칸(없으면 JSON null). */
	static JsonNode completed(HttpResponse<String> r, UUID exchange) {
		JsonNode b = json(r, 200);
		assertThat(b.propertyNames()).as(r.body()).containsExactlyInAnyOrder("return_id", "order_status", "refund");
		assertThat(b.get("return_id").asString()).isEqualTo(exchange.toString());
		assertThat(b.get("order_status").asString()).isEqualTo("exchange_shipped");
		return b.get("refund");
	}

	/** 환불 칸이 status·amount·result 이고 id 를 돌려준다. */
	static UUID refunded(JsonNode refund, String status, long amount, String result) {
		assertThat(refund.propertyNames()).as(refund.toString()).containsExactlyInAnyOrder("id", "status", "amount", "result");
		assertThat(List.of(refund.get("status").asString(), refund.get("amount").asLong(), refund.get("result").asString())).as(refund.toString())
			.containsExactly(status, amount, result);
		return UUID.fromString(refund.get("id").asString());
	}

	static String status(Placed p) throws SQLException {
		return one("SELECT status FROM orders WHERE id = ?", p.orderId());
	}

	static String exchangeStatus(UUID exchange) throws SQLException {
		return one("SELECT status FROM returns WHERE id = ?", exchange);
	}

	static long refunds(Placed p) throws SQLException {
		return num("SELECT count(*) FROM refunds WHERE order_id = ?", p.orderId());
	}

	static long paidAmount(Placed p) throws SQLException {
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

	static void settingsOff() throws SQLException {
		f.sql("DELETE FROM settings WHERE key LIKE 'payment.%'");
	}

	/** 「주문 상태|교환 상태|환불 수|선점액|품목 정산 수량」 — 아무것도 바뀌지 않았는지 볼 때. */
	static String untouched(Placed p, UUID exchange) throws SQLException {
		return status(p) + "|" + exchangeStatus(exchange) + "|" + refunds(p) + "|" + paidAmount(p) + "|" + settledQty(p.items().get(0));
	}

	/** 새 조합 재고 — 요청 때 잡은 값(5 − q) 그대로인지 볼 때. */
	static long newStock(UUID exchange) throws SQLException {
		return num("SELECT v.stock FROM product_variants v JOIN returns t ON t.new_variant_id = v.id WHERE t.id = ?", exchange);
	}

	/** A-510 교환 송장(from exchange_shipped). */
	static HttpResponse<String> ship(Placed p, String carrier, String trackingNo) throws Exception {
		return operator.post(ADMIN + p.orderNo() + "/shipment",
				"{\"from\":\"exchange_shipped\",\"carrier\":\"" + carrier + "\",\"tracking_no\":\"" + trackingNo + "\"}");
	}

	/** A-506 교환품 도착(exchange_shipped → delivered). */
	static HttpResponse<String> arrive(Placed p) throws Exception {
		return operator.post(ADMIN + p.orderNo() + "/transition", "{\"from\":\"exchange_shipped\",\"to\":\"delivered\"}");
	}

	/** 그 교환의 송장 「kind|주문 id|택배사|번호」. 없으면 null. */
	static String exchangeShipment(UUID exchange) throws SQLException {
		return one("SELECT (SELECT kind || '|' || order_id || '|' || carrier || '|' || tracking_no FROM shipments WHERE return_id = ?)", exchange);
	}

	/**
	 * 교환을 마치고(200) 교환 송장을 넣어 도착(A-506)까지. 도착 전에 delivered_at 을 반품 기간 상한(89일) 밖으로 옮겨 둔다 — 도착이 다시 적어야
	 * 뒤의 반품·P-507 이 기간 안이다(PX-16).
	 */
	static UUID arrived(Member m, Placed p, UUID item, int q, int unitDiff) throws Exception {
		UUID x = collected(m, p, item, q, unitDiff);
		json(complete(operator, p, x), 200);
		f.sql("UPDATE orders SET delivered_at = now() - interval '200 days' WHERE id = ?", p.orderId());
		assertThat(ship(p, "cj", "1234-5678").statusCode()).isEqualTo(204);
		assertThat(arrive(p).statusCode()).isEqualTo(204);
		return x;
	}

	/** 반품 1개를 요청·수거 확인(판매자 귀책 — 배송비 0)·정산하고 환불액. */
	static long settledReturn(Member m, Placed p, UUID item) throws Exception {
		UUID ret = UUID.fromString(json(ReturnRequestApiTest.ask(m.http(), p, "사이즈가 맞지 않음", item, 1), 201).get("return_id").asString());
		json(ReturnSettleApiTest.collect(operator, p, ret, "seller"), 200);
		return json(ReturnSettleApiTest.settle(operator, p, ret), 200).get("refund").get("amount").asLong();
	}

	/** 반품 quantity 개(그중 교환 옵션 exchanged 개 — 칸을 싣는다)를 요청·수거 확인(판매자 귀책)·정산하고 환불액. */
	static long settledReturn(Member m, Placed p, UUID item, int quantity, int exchanged) throws Exception {
		UUID ret = ReturnRequestApiTest.created(ReturnRequestApiTest.askSplit(m.http(), p, "사이즈가 맞지 않음", item, quantity, exchanged));
		json(ReturnSettleApiTest.collect(operator, p, ret, "seller"), 200);
		return json(ReturnSettleApiTest.settle(operator, p, ret), 200).get("refund").get("amount").asLong();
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

	// ── P3H2-5(a) 완료 Δ ≥ 0 ─────────────────────────────────────────────────────────

	@Test
	void P3H2_5_Δ_0_은_exchange_shipped_환불_행_0_교환_행_collected_그대로() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(10000, 1, 0));
		UUID x = collected(m, p, p.items().get(0), 1, 0);
		assertThat(completed(complete(operator, p, x), x).isNull()).isTrue();
		assertThat(untouched(p, x)).isEqualTo("exchange_shipped|collected|0|0|0");
		assertThat(FakeGateway.CANCELS.get()).isZero();
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H2_5_requested_완료는_409_수거_확인_후에() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(10000, 1, 0));
		UUID item = p.items().get(0);
		UUID x = ExchangeRequestApiTest.created(ExchangeRequestApiTest.ask(m.http(), p, item, 1, variant(f, item, -3000, 5), "색을 바꿔 주세요"),
				-3000);
		expect(complete(operator, p, x), 409, COLLECT_FIRST);
		assertThat(untouched(p, x)).isEqualTo("exchange_requested|requested|0|0|0");
		assertThat(logs(p)).isEmpty();
		ledgerHolds(f, p.orderId());
	}

	@Test
	@Timeout(60)
	void P3H2_5_같은_교환의_완료_둘은_하나만() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(5000, 2, 0));
		UUID x = collected(m, p, p.items().get(0), 1, -3000);
		CompletableFuture<HttpResponse<String>> a;
		CompletableFuture<HttpResponse<String>> b;
		try (Connection h = hold()) {
			run(h, "SELECT 1 FROM orders WHERE id = ? FOR NO KEY UPDATE", p.orderId());
			a = operator.postAsync(path(p, x), "", Duration.ofSeconds(40));
			b = operator.postAsync(path(p, x), "", Duration.ofSeconds(40));
			f.awaitLockWaiters(2);
			h.commit();
		}
		HttpResponse<String> ra = a.get(30, TimeUnit.SECONDS);
		HttpResponse<String> rb = b.get(30, TimeUnit.SECONDS);
		assertThat(List.of(ra.statusCode(), rb.statusCode())).as(ra.body() + " / " + rb.body()).containsExactlyInAnyOrder(200, 409);
		expect(ra.statusCode() == 409 ? ra : rb, 409, CHANGED);
		assertThat(FakeGateway.CANCELS.get()).isEqualTo(1);
		assertThat(untouched(p, x)).isEqualTo("exchange_shipped|collected|1|3000|0");
		assertThat(logs(p)).hasSize(3);
		ledgerHolds(f, p.orderId());
	}

	/** P3H2-5(b): Δ > 0 완료는 돈이 나가지 않는다 — order.return 만·재인증 없이 200, 주문은 차액결제대기, PG·환불·차액 결제 행 0. */
	@Test
	void P3H2_5_Δ_양수는_exchange_payment_pending_PG_0_환불_행_0() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(10000, 1, 0));
		UUID x = collected(m, p, p.items().get(0), 1, 2000);
		JsonNode b = json(complete(returnOnly, p, x), 200);
		assertThat(b.propertyNames()).as(b.toString()).containsExactlyInAnyOrder("return_id", "order_status", "refund");
		assertThat(List.of(b.get("return_id").asString(), b.get("order_status").asString())).containsExactly(x.toString(), "exchange_payment_pending");
		assertThat(b.get("refund").isNull()).isTrue();
		assertThat(untouched(p, x)).isEqualTo("exchange_payment_pending|collected|0|0|0");
		assertThat(num("SELECT count(*) FROM payments WHERE order_id = ?", p.orderId())).isEqualTo(1);
		assertThat(List.of(FakeGateway.CONFIRMS.get(), FakeGateway.CANCELS.get())).containsExactly(0, 0);
		assertThat(logs(p)).containsExactly("order.return|교환 수거 확인 · " + id8(x), "order.return|교환 완료 Δ 2000 → exchange_payment_pending · " + id8(x));
		ledgerHolds(f, p.orderId());
	}

	// ── P3H2-6(a) 완료 Δ < 0(도착 전) ────────────────────────────────────────────────

	@Test
	void P3H2_6_n_2_net_10000_에서_1개_Δ_빼기_3000_은_환불_3000_품목_행_수량_0() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(5000, 2, 0));
		UUID item = p.items().get(0);
		UUID x = collected(m, p, item, 1, -3000);
		UUID refund = refunded(completed(complete(operator, p, x), x), "done", 3000, "done");
		assertThat(refundItems(refund)).isEqualTo(item + ":0:3000");
		// 교환한 단위는 정산 수량에 들지 않는다(PX-10)
		assertThat(untouched(p, x)).isEqualTo("exchange_shipped|collected|1|3000|0");
		ledgerHolds(f, p.orderId());
	}

	/** V5: 몫 상한 — net 1,000·n 1 을 Δ −3,000 으로 바꾸면 1,000 만 나간다(결제는 배송비로 4,000 — 상한이 없으면 DB 가 아니라 이 단언이 잡는다). */
	@Test
	void P3H2_6_상한_net_1000_n_1_Δ_빼기_3000_은_1000() throws Exception {
		Member m = member();
		Placed p = delivered(m, 3000, new Line(1000, 1, 0));
		UUID item = p.items().get(0);
		UUID x = collected(m, p, item, 1, -3000);
		UUID refund = refunded(completed(complete(operator, p, x), x), "done", 1000, "done");
		assertThat(refundItems(refund)).isEqualTo(item + ":0:1000");
		assertThat(untouched(p, x)).isEqualTo("exchange_shipped|collected|1|1000|0");
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H2_6_net_0_이면_환불_행_없이_발송() throws Exception {
		Member m = member();
		Placed p = delivered(m, 3000, new Line(3000, 1, 3000));
		UUID x = collected(m, p, p.items().get(0), 1, -1000);
		assertThat(completed(complete(operator, p, x), x).isNull()).isTrue();
		assertThat(untouched(p, x)).isEqualTo("exchange_shipped|collected|0|0|0");
		assertThat(logs(p)).containsExactly("order.return|교환 수거 확인 · " + id8(x), "order.return|교환 완료 Δ -1000 → exchange_shipped · " + id8(x));
		assertThat(List.of(FakeGateway.LOOKUPS.get(), FakeGateway.CANCELS.get())).containsExactly(0, 0);
		ledgerHolds(f, p.orderId());
	}

	/** Review Focus 1: n 2·net 10,000 에서 P-507 로 1개(5,000)를 돌려준 뒤 남은 1개를 Δ −6,000 으로 바꾸면 5,000 이다. */
	@Test
	void P3H2_6_부분_환불_뒤_교환_차액은_남은_몫까지() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(5000, 2, 0));
		UUID item = p.items().get(0);
		assertThat(json(refund(m.http(), SHOP, p, key(), item, 1), 201).get("amount").asLong()).isEqualTo(5000);
		UUID x = collected(m, p, item, 1, -6000);
		UUID refund = refunded(completed(complete(operator, p, x), x), "done", 5000, "done");
		assertThat(refundItems(refund)).isEqualTo(item + ":0:5000");
		assertThat(untouched(p, x)).isEqualTo("exchange_shipped|collected|2|10000|1");
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H2_6_Done_이면_환불_done_주문_exchange_shipped_그대로() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(10000, 1, 0));
		UUID x = collected(m, p, p.items().get(0), 1, -3000);
		UUID refund = refunded(completed(complete(operator, p, x), x), "done", 3000, "done");
		assertThat(refundRow(refund)).isEqualTo("done|exchange|3000|pg");
		// exchange_* 는 3-G 종료 판정에 들지 않는다(2.6)
		assertThat(status(p)).isEqualTo("exchange_shipped");
		assertThat(exchangeStatus(x)).isEqualTo("collected");
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H2_6_가상계좌는_virtual_account_결제_설정_꺼짐은_disabled_환불_requested() throws Exception {
		Member m = member();
		Placed va = placed(f, "delivered", m.id(), true, 0, new Line(10000, 1, 0));
		pg(va);
		UUID vx = collected(m, va, va.items().get(0), 1, -3000);
		assertThat(refundRow(refunded(completed(complete(operator, va, vx), vx), "requested", 3000, "virtual_account")))
			.isEqualTo("requested|exchange|3000|-");
		Placed off = delivered(m, 0, new Line(10000, 1, 0));
		UUID ox = collected(m, off, off.items().get(0), 1, -3000);
		settingsOff();
		assertThat(refundRow(refunded(completed(complete(operator, off, ox), ox), "requested", 3000, "disabled")))
			.isEqualTo("requested|exchange|3000|-");
		assertThat(FakeGateway.CANCELS.get()).isZero();
		for (Placed p : List.of(va, off)) {
			assertThat(status(p)).isEqualTo("exchange_shipped");
			ledgerHolds(f, p.orderId());
		}
	}

	/** V7: Δ < 0 완료는 환불 확정이다 — order.return 만이면 403 이고 쓴 것이 없다. Δ = 0 은 order.return 으로 된다. */
	@Test
	void P3H2_6_order_return_만이면_Δ_음수_완료_403_쓴_것_없음_Δ_0_은_200() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(10000, 1, 0));
		UUID x = collected(m, p, p.items().get(0), 1, -3000);
		int before = logs(p).size();
		expect(complete(returnOnly, p, x), 403, NO_REFUND);
		assertThat(untouched(p, x)).isEqualTo("exchange_collected|collected|0|0|0");
		assertThat(logs(p)).hasSize(before);
		assertThat(FakeGateway.CANCELS.get()).isZero();
		ledgerHolds(f, p.orderId());
		Placed q = delivered(m, 0, new Line(10000, 1, 0));
		UUID y = collected(m, q, q.items().get(0), 1, 0);
		assertThat(completed(complete(returnOnly, q, y), y).isNull()).isTrue();
		assertThat(status(q)).isEqualTo("exchange_shipped");
		ledgerHolds(f, q.orderId());
	}

	@Test
	void P3H2_6_재인증_없으면_Δ_음수_완료_403() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(10000, 1, 0));
		UUID x = collected(m, p, p.items().get(0), 1, -3000);
		TestHttp stale = login("operator");
		f.reauthAt(stale, null);
		reauthRequired(complete(stale, p, x));
		assertThat(untouched(p, x)).isEqualTo("exchange_collected|collected|0|0|0");
		assertThat(FakeGateway.CANCELS.get()).isZero();
		ledgerHolds(f, p.orderId());
	}

	/** 3-H1 해석 5 와 같다 — 기록 실행 #1 은 send 가 쓰고, 설정이 꺼지면 send 가 쓰기 전에 돌아가 완료 한 줄뿐. */
	@Test
	void P3H2_6_작업_로그는_교환_완료_요약과_send_실행_1() throws Exception {
		Member m = member();
		Placed a = delivered(m, 0, new Line(10000, 1, 0));
		UUID xa = collected(m, a, a.items().get(0), 1, -3000);
		UUID ra = refunded(completed(complete(operator, a, xa), xa), "done", 3000, "done");
		assertThat(logs(a)).containsExactly("order.return|교환 수거 확인 · " + id8(xa),
				"order.return|교환 완료 Δ -3000 → exchange_shipped (환불 #" + id8(ra) + ") · " + id8(xa), "order.refund|실행 #1 · " + id8(ra));
		Placed b = delivered(m, 0, new Line(10000, 1, 0));
		UUID xb = collected(m, b, b.items().get(0), 1, 0);
		completed(complete(operator, b, xb), xb);
		assertThat(logs(b)).containsExactly("order.return|교환 수거 확인 · " + id8(xb), "order.return|교환 완료 Δ 0 → exchange_shipped · " + id8(xb));
		Placed c = delivered(m, 0, new Line(10000, 1, 0));
		UUID xc = collected(m, c, c.items().get(0), 1, -3000);
		settingsOff();
		UUID rc = refunded(completed(complete(operator, c, xc), xc), "requested", 3000, "disabled");
		assertThat(logs(c)).containsExactly("order.return|교환 수거 확인 · " + id8(xc),
				"order.return|교환 완료 Δ -3000 → exchange_shipped (환불 #" + id8(rc) + ") · " + id8(xc));
		for (Placed p : List.of(a, b, c)) {
			ledgerHolds(f, p.orderId());
		}
	}

	// ── P3H2-6 3-G 넓힘(PX-23) ───────────────────────────────────────────────────────

	@Test
	void P3H2_6_교환_차액_환불_거부는_409() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(10000, 1, 0));
		UUID x = collected(m, p, p.items().get(0), 1, -3000);
		settingsOff();
		UUID refund = refunded(completed(complete(operator, p, x), x), "requested", 3000, "disabled");
		expect(RefundCloseApiTest.reject(operator, p, refund, "물건이 상함"), 409, NO_REJECT_EXCHANGE);
		assertThat(refundRow(refund)).isEqualTo("requested|exchange|3000|-");
		assertThat(untouched(p, x)).isEqualTo("exchange_shipped|collected|1|3000|0");
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H2_6_카드_교환_차액_환불_requested_직접_돌려줌_200() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(10000, 1, 0));
		UUID x = collected(m, p, p.items().get(0), 1, -3000);
		settingsOff();
		UUID refund = refunded(completed(complete(operator, p, x), x), "requested", 3000, "disabled");
		JsonNode d = json(RefundCloseApiTest.resolve(operator, p, refund, "계좌로 보냄", true), 200);
		assertThat(List.of(d.get("status").asString(), d.get("done_via").asString())).containsExactly("done", "direct");
		assertThat(refundRow(refund)).isEqualTo("done|exchange|3000|direct");
		assertThat(status(p)).isEqualTo("exchange_shipped");
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H2_6_cancelReason_은_교환_차액_환불() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(10000, 1, 0));
		UUID x = collected(m, p, p.items().get(0), 1, -3000);
		UUID refund = refunded(completed(complete(operator, p, x), x), "done", 3000, "done");
		assertThat(FakeGateway.CANCEL_ARGS).hasSize(1);
		assertThat(FakeGateway.CANCEL_ARGS.getFirst()).containsExactly(p.paymentKey(), "교환 차액 환불", 3000L, "refund-" + refund + "-1");
		ledgerHolds(f, p.orderId());
	}

	/**
	 * V6: 교환 차액 환불은 refund_items 한 행(수량 0)을 남기고 ledgerHolds(해석 4)가 이를 본다. 자체 검사 — SQL 로 어긴 장부(−Δ 를 넘는 교환 차액
	 * 환불, 수량 0 인 부분 환불 품목)를 넣으면 새 질의 둘이 깨진다.
	 */
	@Test
	void P3H2_6_장부_불변식() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(5000, 2, 0));
		UUID item = p.items().get(0);
		UUID x = collected(m, p, item, 1, -3000);
		UUID refund = refunded(completed(complete(operator, p, x), x), "done", 3000, "done");
		assertThat(refundItems(refund)).isEqualTo(item + ":0:3000");
		ledgerHolds(f, p.orderId());
		Placed over = delivered(m, 0, new Line(10000, 1, 0));
		UUID overItem = over.items().get(0);
		UUID y = RefundFixture.exchangeRow(f, over.orderId(), "collected", overItem, 1, variant(f, overItem, -1000, 5), -1000);
		sqlRefund(over, "exchange", y, overItem, 2000);
		assertThatThrownBy(() -> ledgerHolds(f, over.orderId())).hasMessageContaining("교환 차액 환불 ≤ −Δ");
		Placed zero = delivered(m, 0, new Line(10000, 1, 0));
		sqlRefund(zero, "partial", null, zero.items().get(0), 1000);
		assertThatThrownBy(() -> ledgerHolds(f, zero.orderId())).hasMessageContaining("교환 밖 환불의 품목 수량 ≥ 1");
	}

	// ── 완료의 422 둘(Task 3 넘김) — 아무것도 쓰지 않는다 ─────────────────────────────

	@Test
	void P3H2_6_환불할_결제가_없으면_Δ_음수_완료는_422_쓴_것_없음() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(10000, 1, 0));
		UUID x = collected(m, p, p.items().get(0), 1, -3000);
		// 승인 결제 행을 없앤다(지우기는 트리거가 막는다 — RefundRequestApiTest.PG_11 과 같은 길)
		f.sql("TRUNCATE payments CASCADE");
		List<String> before = logs(p);
		expect(complete(operator, p, x), 422, RefundRequestApiTest.NO_PAYMENT);
		assertThat(status(p) + "|" + exchangeStatus(x) + "|" + refunds(p) + "|" + settledQty(p.items().get(0)) + "|" + newStock(x))
			.isEqualTo("exchange_collected|collected|0|0|4");
		assertThat(num("SELECT count(*) FROM refund_items")).isZero();
		assertThat(logs(p)).isEqualTo(before);
		assertThat(List.of(FakeGateway.LOOKUPS.get(), FakeGateway.CANCELS.get())).containsExactly(0, 0);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H2_6_환불_한도를_넘으면_Δ_음수_완료는_422_쓴_것_없음() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(10000, 1, 0));
		UUID x = collected(m, p, p.items().get(0), 1, -3000);
		// 결제 10,000 중 8,000 이 이미 나갔다(품목 행 없는 취소 행 — 불변식은 지킨다). 몫 3,000 을 더하면 결제를 넘는다(CHECK 23514)
		RefundFixture.refund(f, p.orderId(), p.paymentId(), "done", "manual", 8000);
		List<String> before = logs(p);
		expect(complete(operator, p, x), 422, RefundRequestApiTest.OVER);
		assertThat(untouched(p, x) + "|" + newStock(x)).isEqualTo("exchange_collected|collected|1|8000|0|4");
		assertThat(num("SELECT count(*) FROM refund_items ri JOIN refunds r ON r.id = ri.refund_id WHERE r.order_id = ?", p.orderId())).isZero();
		assertThat(logs(p)).isEqualTo(before);
		assertThat(List.of(FakeGateway.LOOKUPS.get(), FakeGateway.CANCELS.get())).containsExactly(0, 0);
		ledgerHolds(f, p.orderId());
	}

	/** SQL 로 환불 한 행과 수량 0 품목 행(금액 = 환불액), 결제 선점. */
	static void sqlRefund(Placed p, String kind, UUID returnId, UUID item, long amount) throws SQLException {
		UUID id = UUID.fromString(one("INSERT INTO refunds (order_id, payment_id, kind, requester, amount, request_key, return_id) "
				+ "VALUES (?, ?, ?, 'admin', ?, gen_random_uuid()::text, ?::uuid) RETURNING id", p.orderId(), p.paymentId(), kind, amount,
				returnId == null ? null : returnId.toString()));
		f.sql("INSERT INTO refund_items (refund_id, order_item_id, quantity, amount) VALUES (?, ?, 0, ?)", id, item, amount);
		f.sql("UPDATE payments SET refunded_amount = refunded_amount + ? WHERE id = ?", amount, p.paymentId());
	}

	// ── P3H2-10 교환 송장·도착(PX-14~16) ──────────────────────────────────────────────

	/** PX-14: 교환 송장은 교환 건당 한 행(kind exchange·return_id)이고 다시 넣으면 그 행을 고친다. 최초 송장·주문·교환 상태는 그대로. */
	@Test
	void P3H2_10_교환발송에서_A510_은_교환_송장을_넣고_다시_하면_고친다_주문_상태_그대로() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(10000, 1, 0));
		f.sql("INSERT INTO shipments (order_id, carrier, tracking_no) VALUES (?, 'lotte', '1111')", p.orderId());
		UUID x = collected(m, p, p.items().get(0), 1, 0);
		completed(complete(operator, p, x), x);
		assertThat(ship(p, "cj", "1234-5678-9012").statusCode()).isEqualTo(204);
		assertThat(exchangeShipment(x)).isEqualTo("exchange|" + p.orderId() + "|cj|1234-5678-9012");
		String before = one("SELECT id || '|' || shipped_at FROM shipments WHERE return_id = ?", x);
		assertThat(ship(p, "hanjin", "999").statusCode()).isEqualTo(204);
		assertThat(one("SELECT id || '|' || shipped_at FROM shipments WHERE return_id = ?", x)).isEqualTo(before);
		assertThat(one("SELECT string_agg(kind || '|' || carrier || '|' || tracking_no, ',' ORDER BY created_at, id) FROM shipments WHERE order_id = ?",
				p.orderId())).isEqualTo("initial|lotte|1111,exchange|hanjin|999");
		assertThat(untouched(p, x)).isEqualTo("exchange_shipped|collected|0|0|0");
		assertThat(logs(p)).containsExactly("order.return|교환 수거 확인 · " + id8(x), "order.return|교환 완료 Δ 0 → exchange_shipped · " + id8(x),
				"order.shipment|교환 cj ****9012", "order.shipment|교환 hanjin ****999 수정");
		ledgerHolds(f, p.orderId());
	}

	/** PX-15·16·V12: 교환품 도착은 교환 송장이 있어야 한다. 도착하면 주문 delivered·delivered_at 새로(= updated_at)·교환 행 settled. */
	@Test
	void P3H2_10_송장_없이_A506_은_409_있으면_delivered_delivered_at_새로_교환_행_settled() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(10000, 1, 0));
		UUID x = collected(m, p, p.items().get(0), 1, -3000);
		refunded(completed(complete(operator, p, x), x), "done", 3000, "done");
		f.sql("UPDATE orders SET delivered_at = now() - interval '200 days' WHERE id = ?", p.orderId());
		String old = one("SELECT delivered_at::text FROM orders WHERE id = ?", p.orderId());
		int before = logs(p).size();
		expect(arrive(p), 409, NO_SHIPMENT);
		assertThat(untouched(p, x)).isEqualTo("exchange_shipped|collected|1|3000|0");
		assertThat(one("SELECT delivered_at::text FROM orders WHERE id = ?", p.orderId())).isEqualTo(old);
		assertThat(logs(p)).hasSize(before);
		assertThat(ship(p, "cj", "1234").statusCode()).isEqualTo(204);
		assertThat(arrive(p).statusCode()).isEqualTo(204);
		assertThat(one("SELECT (delivered_at = updated_at) || '|' || (delivered_at > now() - interval '1 minute') FROM orders WHERE id = ?",
				p.orderId())).isEqualTo("true|true");
		assertThat(untouched(p, x)).isEqualTo("delivered|settled|1|3000|0");
		assertThat(logs(p).getLast()).isEqualTo("order.transition|exchange_shipped → delivered");
		ledgerHolds(f, p.orderId());
	}

	/** PX-16: 도착이 delivered_at 을 다시 적어 반품 기간이 다시 열린다(도착 전 200일 전으로 옮겨 둠). */
	@Test
	void P3H2_10_도착_뒤_P511_은_201() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(10000, 1, 0));
		UUID item = p.items().get(0);
		arrived(m, p, item, 1, 0);
		json(ReturnRequestApiTest.ask(m.http(), p, "사이즈가 맞지 않음", item, 1), 201);
		assertThat(status(p)).isEqualTo("return_requested");
		ledgerHolds(f, p.orderId());
	}

	// ── P3H2-6(a) 도착 뒤(PX-10 손셈) ───────────────────────────────────────────────

	/** 개요 ⑥: n 2·net 10,000 에서 1개를 Δ −3,000(환불 3,000)으로 바꾼 뒤 교환하지 않은 1개 반품은 5,000 − 3,000, 이어 나머지 1개는 5,000. */
	@Test
	void P3H2_6_도착_뒤_교환하지_않은_1개_반품은_2000_이어서_나머지는_5000_합_10000() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(5000, 2, 0));
		UUID item = p.items().get(0);
		arrived(m, p, item, 1, -3000);
		assertThat(settledReturn(m, p, item)).isEqualTo(2000);
		assertThat(settledReturn(m, p, item)).isEqualTo(5000);
		assertThat(paidAmount(p)).isEqualTo(10000);
		assertThat(settledQty(item)).isEqualTo(2);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H2_6_도착_뒤_P507_1개는_2000() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(5000, 2, 0));
		UUID item = p.items().get(0);
		arrived(m, p, item, 1, -3000);
		assertThat(json(refund(m.http(), SHOP, p, key(), item, 1), 201).get("amount").asLong()).isEqualTo(2000);
		assertThat(paidAmount(p)).isEqualTo(5000);
		ledgerHolds(f, p.orderId());
	}

	// ── P3H3-3 교환 뒤 반품 정산(3-H3 스펙 3.4 손셈 — 단가 5,000, 반품은 e 를 보낸다) ─────────────────

	/** A1: n 2 를 둘 다 −3,000 교환(c 6,000) → 교환 1 → 교환 1. 첫 정산 뒤에도 장부가 선다(V7). */
	@Test
	void P3H3_3_둘_다_교환_교환_1개씩_2000_2000_합_10000() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(5000, 2, 0));
		UUID item = p.items().get(0);
		arrived(m, p, item, 2, -3000);
		assertThat(settledReturn(m, p, item, 1, 1)).isEqualTo(2000);
		ledgerHolds(f, p.orderId());
		assertThat(settledReturn(m, p, item, 1, 1)).isEqualTo(2000);
		assertThat(List.of(paidAmount(p), settledQty(item))).containsExactly(10000L, 2L);
		ledgerHolds(f, p.orderId());
	}

	/** A2: 같은 교환 → 한꺼번에(q 2·e 2). */
	@Test
	void P3H3_3_둘_다_교환_한꺼번에_4000() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(5000, 2, 0));
		UUID item = p.items().get(0);
		arrived(m, p, item, 2, -3000);
		assertThat(settledReturn(m, p, item, 2, 2)).isEqualTo(4000);
		assertThat(List.of(paidAmount(p), settledQty(item))).containsExactly(10000L, 2L);
		ledgerHolds(f, p.orderId());
	}

	/** B1: 1개만 −3,000 교환(c 3,000) → 원래 1 → 교환 1. */
	@Test
	void P3H3_3_1개_교환_원래_1개_5000_이어서_교환_1개_2000() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(5000, 2, 0));
		UUID item = p.items().get(0);
		arrived(m, p, item, 1, -3000);
		assertThat(settledReturn(m, p, item, 1, 0)).isEqualTo(5000);
		assertThat(settledReturn(m, p, item, 1, 1)).isEqualTo(2000);
		assertThat(paidAmount(p)).isEqualTo(10000);
		ledgerHolds(f, p.orderId());
	}

	/** B2: 같은 교환 → 교환 1 → 원래 1. */
	@Test
	void P3H3_3_1개_교환_교환_1개_2000_이어서_원래_1개_5000() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(5000, 2, 0));
		UUID item = p.items().get(0);
		arrived(m, p, item, 1, -3000);
		assertThat(settledReturn(m, p, item, 1, 1)).isEqualTo(2000);
		assertThat(settledReturn(m, p, item, 1, 0)).isEqualTo(5000);
		assertThat(paidAmount(p)).isEqualTo(10000);
		ledgerHolds(f, p.orderId());
	}

	/** B3: 같은 교환 → 한꺼번에(q 2·e 1). */
	@Test
	void P3H3_3_1개_교환_한꺼번에_원래_1_교환_1_은_7000() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(5000, 2, 0));
		UUID item = p.items().get(0);
		arrived(m, p, item, 1, -3000);
		assertThat(settledReturn(m, p, item, 2, 1)).isEqualTo(7000);
		assertThat(paidAmount(p)).isEqualTo(10000);
		ledgerHolds(f, p.orderId());
	}

	/** D: n 3·N 15,000, P-507 1(5,000) → 남은 2개 −3,000 교환(c 6,000) → 교환 1 → 교환 1. */
	@Test
	void P3H3_3_부분_환불_뒤_교환_2개_반품은_2000씩_합_15000() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(5000, 3, 0));
		UUID item = p.items().get(0);
		assertThat(json(refund(m.http(), SHOP, p, key(), item, 1), 201).get("amount").asLong()).isEqualTo(5000);
		arrived(m, p, item, 2, -3000);
		assertThat(paidAmount(p)).isEqualTo(11000);
		assertThat(settledReturn(m, p, item, 1, 1)).isEqualTo(2000);
		assertThat(settledReturn(m, p, item, 1, 1)).isEqualTo(2000);
		assertThat(List.of(paidAmount(p), settledQty(item))).containsExactly(15000L, 3L);
		ledgerHolds(f, p.orderId());
	}

	/** 주문 상세(P-502·A-505)의 collected 환불 예정액은 정산과 같은 식(e 포함)이다 — B 교환의 원래 옵션 1개(e 를 안 보면 2,000). */
	@Test
	void P3H3_3_수거_뒤_주문_상세_refund_amount_는_정산_금액과_같다() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(5000, 2, 0));
		UUID item = p.items().get(0);
		arrived(m, p, item, 1, -3000);
		UUID ret = ReturnRequestApiTest.created(ReturnRequestApiTest.askSplit(m.http(), p, "사이즈가 맞지 않음", item, 1, 0));
		json(ReturnSettleApiTest.collect(operator, p, ret, "seller"), 200);
		List<Long> shown = new ArrayList<>();
		for (JsonNode o : List.of(json(m.http().get(SHOP + p.orderNo()), 200), json(operator.get(ADMIN + p.orderNo()), 200))) {
			JsonNode rs = o.get("returns");
			for (int i = 0; i < rs.size(); i++) {
				if (rs.get(i).get("id").asString().equals(ret.toString())) {
					shown.add(rs.get(i).get("refund_amount").asLong());
				}
			}
		}
		shown.add(json(ReturnSettleApiTest.settle(operator, p, ret), 200).get("refund").get("amount").asLong());
		assertThat(shown).containsExactly(5000L, 5000L, 5000L);
		ledgerHolds(f, p.orderId());
	}

	// ── P3H3-4 배송비(A3, RX-13) ──────────────────────────────────────────────────────

	@Test
	void P3H3_4_교환_1개_구매자_귀책_3000_은_수거_확인_422_1500_은_환불_500_품목_몫_2000() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(5000, 2, 0));
		UUID item = p.items().get(0);
		arrived(m, p, item, 2, -3000);
		UUID ret = ReturnRequestApiTest.created(ReturnRequestApiTest.askSplit(m.http(), p, "사이즈가 맞지 않음", item, 1, 1));
		String fee = "INSERT INTO settings (key, value) VALUES ('order.return_fee_policy', 'deduct'), ('order.return_fee_amount', ?) "
				+ "ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value";
		try {
			f.sql(fee, "3000");
			expect(ReturnSettleApiTest.collect(operator, p, ret, "buyer"), 422, ReturnController.FEE_OVER);
			assertThat(status(p)).isEqualTo("return_requested");
			f.sql(fee, "1500");
			json(ReturnSettleApiTest.collect(operator, p, ret, "buyer"), 200);
			JsonNode refund = json(ReturnSettleApiTest.settle(operator, p, ret), 200).get("refund");
			assertThat(refund.get("amount").asLong()).isEqualTo(500);
			assertThat(refundItems(UUID.fromString(refund.get("id").asString()))).isEqualTo(item + ":1:2000");
		}
		finally {
			f.sql("DELETE FROM settings WHERE key LIKE 'order.return_%'");
		}
		assertThat(paidAmount(p)).isEqualTo(6500);
		ledgerHolds(f, p.orderId());
	}

	// ── P3H3-5 부분 환불은 교환 단위부터(SP-4) ──────────────────────────────────────

	/** A5: 둘 다 교환 → 교환 1 반품 → P-507 마지막 1개. */
	@Test
	void P3H3_5_교환_1개_반품_뒤_P507_마지막_1개는_2000() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(5000, 2, 0));
		UUID item = p.items().get(0);
		arrived(m, p, item, 2, -3000);
		assertThat(settledReturn(m, p, item, 1, 1)).isEqualTo(2000);
		assertThat(json(refund(m.http(), SHOP, p, key(), item, 1), 201).get("amount").asLong()).isEqualTo(2000);
		assertThat(paidAmount(p)).isEqualTo(10000);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H3_5_P507_은_교환_단위부터_e_를_적고_본문의_exchanged_quantity_는_읽지_않는다() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(5000, 2, 0));
		UUID item = p.items().get(0);
		arrived(m, p, item, 1, -3000);
		String body = RefundRequestApiTest.JSON.writeValueAsString(Map.of("request_key", key(), "items",
				List.of(Map.of("order_item_id", item.toString(), "quantity", 1, "exchanged_quantity", 0))));
		UUID refund = RefundRequestApiTest.id(json(m.http().post(SHOP + p.orderNo() + "/refunds", body), 201));
		assertThat(one("SELECT quantity || ':' || exchanged_quantity || ':' || amount FROM refund_items WHERE refund_id = ?", refund))
			.isEqualTo("1:1:2000");
		ledgerHolds(f, p.orderId());
	}

	/** B5: 1개만 교환 → P-507 1(2,000) 거부 → 원래 1 → 교환 1. 거부한 환불 행의 e 는 sx 에 들지 않는다(V3). */
	@Test
	void P3H3_5_P507_거부하면_교환_단위가_돌아와_원래_1개_5000_교환_1개_2000() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(5000, 2, 0));
		UUID item = p.items().get(0);
		arrived(m, p, item, 1, -3000);
		JsonNode partial = json(refund(m.http(), SHOP, p, key(), item, 1), 201);
		assertThat(partial.get("amount").asLong()).isEqualTo(2000);
		assertThat(RefundCloseApiTest.reject(operator, p, RefundRequestApiTest.id(partial), "물건이 멀쩡함").statusCode()).isEqualTo(204);
		assertThat(settledReturn(m, p, item, 1, 0)).isEqualTo(5000);
		assertThat(settledReturn(m, p, item, 1, 1)).isEqualTo(2000);
		assertThat(paidAmount(p)).isEqualTo(10000);
		ledgerHolds(f, p.orderId());
	}

	// ── P3H3-7 재고(SP-8·PH-13) ─────────────────────────────────────────────────────

	@Test
	void P3H3_7_교환_단위_반품_수거_정산은_옛_조합_새_조합_재고를_바꾸지_않는다() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(5000, 2, 0));
		UUID item = p.items().get(0);
		UUID x = arrived(m, p, item, 1, -3000);
		String stocks = "SELECT (SELECT v.stock FROM product_variants v JOIN order_items i ON i.variant_id = v.id WHERE i.id = ?) || '|' "
				+ "|| (SELECT v.stock FROM product_variants v JOIN returns t ON t.new_variant_id = v.id WHERE t.id = ?)";
		assertThat(one(stocks, item, x)).isEqualTo(RefundFixture.STOCK + "|4");
		assertThat(settledReturn(m, p, item, 1, 1)).isEqualTo(2000);
		assertThat(one(stocks, item, x)).isEqualTo(RefundFixture.STOCK + "|4");
		ledgerHolds(f, p.orderId());
	}

	// ── P3H3-9 경쟁(Review Focus 5) ─────────────────────────────────────────────────

	/** 품목 행을 쥔 채 P-507 둘(각 1개)을 보내고 놓는다 — 차례대로 e 1·0 이라 Σe 는 x(1)를 넘지 않고 합은 2,000 + 5,000. */
	@Test
	@Timeout(60)
	void P3H3_9_같은_품목의_P507_둘이_교환_단위_마지막_1개를_두고_겹쳐도_Σe_는_x_를_넘지_않는다() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(5000, 2, 0));
		UUID item = p.items().get(0);
		arrived(m, p, item, 1, -3000);
		String path = SHOP + p.orderNo() + "/refunds";
		CompletableFuture<HttpResponse<String>> a;
		CompletableFuture<HttpResponse<String>> b;
		try (Connection h = hold()) {
			run(h, "SELECT 1 FROM order_items WHERE id = ? FOR NO KEY UPDATE", item);
			a = m.http().postAsync(path, RefundRequestApiTest.refundBody(key(), item, 1), Duration.ofSeconds(40));
			b = m.http().postAsync(path, RefundRequestApiTest.refundBody(key(), item, 1), Duration.ofSeconds(40));
			f.awaitLockWaiters(2);
			h.commit();
		}
		HttpResponse<String> ra = a.get(30, TimeUnit.SECONDS);
		HttpResponse<String> rb = b.get(30, TimeUnit.SECONDS);
		assertThat(List.of(json(ra, 201).get("amount").asLong(), json(rb, 201).get("amount").asLong())).containsExactlyInAnyOrder(2000L, 5000L);
		assertThat(num("SELECT sum(ri.exchanged_quantity) FROM refund_items ri JOIN refunds r ON r.id = ri.refund_id "
				+ "WHERE ri.order_item_id = ? AND r.status <> 'rejected'", item)).isEqualTo(1);
		assertThat(paidAmount(p)).isEqualTo(10000);
		ledgerHolds(f, p.orderId());
	}

	// ── P3H3-10 응답 칸(SP-10) ─────────────────────────────────────────────────────

	/** 품목 줄마다 「exchanged_left|exchanged_option_label」(JSON 글자 — 칸이 없으면 null|null), P-502 다음 A-505. */
	static List<String> exchangedLines(Member m, Placed p) throws Exception {
		List<String> got = new ArrayList<>();
		for (JsonNode o : List.of(json(m.http().get(SHOP + p.orderNo()), 200), json(operator.get(ADMIN + p.orderNo()), 200))) {
			for (JsonNode l : o.get("items")) {
				got.add(l.get("exchanged_left") + "|" + l.get("exchanged_option_label"));
			}
		}
		return got;
	}

	/** 첫 품목 1개를 −3,000 교환 — 수거 동안에도 1(스펙 6절), 도착 뒤 P-507 1개(교환 단위 먼저 e 1)면 0 이고 글자는 남는다. */
	@Test
	void P3H3_10_P502_A505_items_의_exchanged_left_와_교환_옵션_글자_교환_없는_줄은_0_null() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(5000, 2, 0), new Line(1000, 1, 0));
		UUID item = p.items().get(0);
		UUID x = collected(m, p, item, 1, -3000);
		String label = "\"" + one("SELECT new_option_label FROM returns WHERE id = ?", x) + "\"";
		assertThat(exchangedLines(m, p)).containsExactly("1|" + label, "0|null", "1|" + label, "0|null");
		json(complete(operator, p, x), 200);
		assertThat(ship(p, "cj", "1234-5678").statusCode()).isEqualTo(204);
		assertThat(arrive(p).statusCode()).isEqualTo(204);
		assertThat(json(refund(m.http(), SHOP, p, key(), item, 1), 201).get("amount").asLong()).isEqualTo(2000);
		assertThat(exchangedLines(m, p)).containsExactly("0|" + label, "0|null", "0|" + label, "0|null");
		ledgerHolds(f, p.orderId());
	}

	/** B 교환 뒤 반품 q 2·e 1 은 반품 품목에 교환품 수 1·교환 옵션 글자, 교환 없는 주문의 반품은 0·null — P-502·A-505 둘 다. */
	@Test
	void P3H3_10_반품_품목에_exchanged_quantity_와_교환_옵션_글자() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(5000, 2, 0));
		UUID item = p.items().get(0);
		UUID x = arrived(m, p, item, 1, -3000);
		String label = "\"" + one("SELECT new_option_label FROM returns WHERE id = ?", x) + "\"";
		UUID split = ReturnRequestApiTest.created(ReturnRequestApiTest.askSplit(m.http(), p, "사이즈가 맞지 않음", item, 2, 1));
		Placed plain = delivered(m, 0, new Line(5000, 2, 0));
		UUID other = ReturnRequestApiTest.created(ReturnRequestApiTest.ask(m.http(), plain, "사이즈가 맞지 않음", plain.items().get(0), 1));
		List<String> asked = List.of(split.toString(), other.toString());
		List<String> got = new ArrayList<>();
		for (Placed o : List.of(p, plain)) {
			for (JsonNode d : List.of(json(m.http().get(SHOP + o.orderNo()), 200), json(operator.get(ADMIN + o.orderNo()), 200))) {
				for (JsonNode r : d.get("returns")) {
					if (asked.contains(r.get("id").asString())) {
						JsonNode it = r.get("items").get(0);
						got.add(it.get("quantity") + "|" + it.get("exchanged_quantity") + "|" + it.get("exchanged_option_label"));
					}
				}
			}
		}
		assertThat(got).containsExactly("2|1|" + label, "2|1|" + label, "1|0|null", "1|0|null");
		ledgerHolds(f, p.orderId());
		ledgerHolds(f, plain.orderId());
	}

	// ── P3H2-12·해석 7 완료 경로의 404──────────────────────────────────────────────

	/** 다른 주문의 교환 id·반품 id·없는 id·없는 주문은 한 몸 404 이고, order.return 만 가진 관리자에게도 403 보다 먼저다(해석 7). */
	@Test
	void P3H2_12_완료_경로에_반품_id_다른_주문의_교환_id_는_404_권한보다_먼저() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(10000, 1, 0));
		Placed q = delivered(m, 0, new Line(10000, 1, 0));
		Placed r = delivered(m, 0, new Line(10000, 1, 0));
		UUID x = collected(m, p, p.items().get(0), 1, -3000);
		UUID y = collected(m, q, q.items().get(0), 1, -3000);
		UUID ret = UUID.fromString(json(ReturnRequestApiTest.ask(m.http(), r, "사이즈가 맞지 않음", r.items().get(0), 1), 201).get("return_id").asString());
		for (TestHttp http : List.of(operator, returnOnly)) {
			for (String path : List.of(path(p, y), path(r, ret), path(p, UUID.randomUUID()), ADMIN + GHOST + "/exchanges/" + x + "/complete")) {
				expect(http.post(path, ""), 404, ReturnRequestApiTest.NOT_FOUND);
			}
		}
		assertThat(untouched(p, x)).isEqualTo("exchange_collected|collected|0|0|0");
		assertThat(untouched(q, y)).isEqualTo("exchange_collected|collected|0|0|0");
		assertThat(status(r)).isEqualTo("return_requested");
		assertThat(FakeGateway.CANCELS.get()).isZero();
		for (Placed o : List.of(p, q, r)) {
			ledgerHolds(f, o.orderId());
		}
	}

	// ── P3H2-14 CSRF ─────────────────────────────────────────────────────────────────

	@Test
	void P3H2_14_완료는_CSRF_없으면_403_상태_그대로() throws Exception {
		Member m = member();
		Placed p = delivered(m, 0, new Line(10000, 1, 0));
		UUID x = collected(m, p, p.items().get(0), 1, -3000);
		assertThat(operator.postRaw(path(p, x), "").statusCode()).isEqualTo(403);
		assertThat(untouched(p, x)).isEqualTo("exchange_collected|collected|0|0|0");
		assertThat(FakeGateway.CANCELS.get()).isZero();
		ledgerHolds(f, p.orderId());
	}
}
