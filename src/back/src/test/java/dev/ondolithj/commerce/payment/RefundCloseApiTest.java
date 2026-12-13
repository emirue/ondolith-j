package dev.ondolithj.commerce.payment;

import static dev.ondolithj.commerce.payment.RefundFixture.STOCK;
import static dev.ondolithj.commerce.payment.RefundFixture.ledgerHolds;
import static dev.ondolithj.commerce.payment.RefundFixture.placed;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.ADMIN;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.CANCEL_PATH;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.JSON;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.SHOP;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.cancel;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.expect;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.field;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.id;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.json;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.key;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.reauthRequired;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.refund;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.refundBody;
import static dev.ondolithj.commerce.payment.RefundSendApiTest.BUSY;
import static dev.ondolithj.commerce.payment.RefundSendApiTest.CHANGED;
import static dev.ondolithj.commerce.payment.RefundSendApiTest.DISABLED;
import static dev.ondolithj.commerce.payment.RefundSendApiTest.act;
import static dev.ondolithj.commerce.payment.RefundSendApiTest.cancelled;
import static dev.ondolithj.commerce.payment.RefundSendApiTest.idem;
import static dev.ondolithj.commerce.payment.RefundSendApiTest.outside;
import static dev.ondolithj.commerce.payment.RefundSendApiTest.path;
import static dev.ondolithj.commerce.payment.RefundSendApiTest.pg;
import static dev.ondolithj.commerce.payment.RefundSendApiTest.result;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import dev.ondolithj.commerce.payment.PaymentGateway.Outcome;
import dev.ondolithj.commerce.payment.RefundFixture.Line;
import dev.ondolithj.commerce.payment.RefundFixture.Placed;
import fixture.payment.FakeGateway;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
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
 * 거부·사람 확인·0원·취소 주문의 길(3-G 스펙 2.5·2.8, PG-13·15·30·31, P3G-2·7·13·15·16·22·26~30). 가짜 PG 는 RefundSendApiTest 와 같다 — 조회는
 * 남은 금액 = 총액 − 「PG 가 취소한 합」, 취소는 그 합에 더한다. 돈을 쓰는 시험은 끝마다 ledgerHolds.
 */
class RefundCloseApiTest {

	static final String NO_REJECT = "취소된 주문의 환불은 거부할 수 없습니다 — 다시 실행하거나, PG 밖에서 돌려줬으면 「직접 돌려줌」으로 닫으세요";

	static final String NO_TRACE = "결제사에 이 환불의 흔적이 없습니다 — 돌려주지 않았으면 거부하세요";

	static final String DIRECT_ONLY = "앱에서 결제사로 돌려줄 수 있는 결제입니다 — 돌려주지 않았으면 거부하세요";

	static final String IN_FLIGHT = "결제사에 보낸 지 14일이 지나지 않았습니다 — 다시 확인하세요";

	static final String REASON = "사유를 1~500자로 적어 주세요";

	static final AtomicInteger SEQ = new AtomicInteger();

	static AuthFixture f;

	static TestHttp operator;

	static TestHttp refundOnly;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		f.startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		f.sql("INSERT INTO roles (key, name) VALUES ('p3g_refund', '시험')");
		f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
				+ "WHERE r.key = 'p3g_refund' AND p.key IN ('admin.access', 'order.view', 'order.refund')");
		operator = login("operator");
		refundOnly = login("p3g_refund");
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
		String email = "p3g-c" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, role);
		return f.loginAs(email);
	}

	record Member(UUID id, TestHttp http) {
	}

	static Member member() throws Exception {
		String email = "p3g-k" + SEQ.incrementAndGet() + "@ondolith.test";
		return new Member(f.user(email), f.loginAs(email));
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	static long num(String sql, Object... params) throws SQLException {
		return Long.parseLong(one(sql, params));
	}

	/** 손님 접수(보내지 않는다 — 관리자가 실행·거부·확인한다). */
	static UUID requested(Member m, Placed p, Object... itemQty) throws Exception {
		return id(json(refund(m.http(), SHOP, p, key(), itemQty), 201));
	}

	static HttpResponse<String> reject(TestHttp http, Placed p, UUID id, String reason) throws Exception {
		Map<String, Object> body = new HashMap<>();
		body.put("reason", reason);
		return http.post(path(p, id, "reject"), JSON.writeValueAsString(body));
	}

	static HttpResponse<String> resolve(TestHttp http, Placed p, UUID id, String reason, boolean direct) throws Exception {
		Map<String, Object> body = new HashMap<>();
		body.put("reason", reason);
		body.put("direct", direct);
		return http.post(path(p, id, "resolve"), JSON.writeValueAsString(body));
	}

	static void rejected(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
	}

	/** 「상태|attempt|pg_code|done_via」. */
	static String row(UUID id) throws SQLException {
		return one("SELECT status || '|' || attempt || '|' || coalesce(pg_code, '') || '|' || coalesce(done_via, '') FROM refunds WHERE id = ?",
				id);
	}

	static String status(Placed p) throws SQLException {
		return one("SELECT status FROM orders WHERE id = ?", p.orderId());
	}

	static long stock(UUID item) throws SQLException {
		return num("SELECT v.stock FROM product_variants v JOIN order_items i ON i.variant_id = v.id WHERE i.id = ?", item);
	}

	static long refunded(Placed p) throws SQLException {
		return num("SELECT refunded_amount FROM payments WHERE id = ?", p.paymentId());
	}

	static long settled(UUID item) throws SQLException {
		return num("SELECT settled_quantity FROM order_items WHERE id = ?", item);
	}

	/** 닫힌(done) 환불의 합 — 돌려준 돈. */
	static long done(Placed p) throws SQLException {
		return num("SELECT coalesce(sum(amount), 0) FROM refunds WHERE order_id = ? AND status = 'done'", p.orderId());
	}

	/** 이 주문의 작업 로그(order.refund·order.cancel) 요약을 차례대로. */
	static String logs(Placed p) throws SQLException {
		return one("SELECT coalesce(string_agg(action || '|' || summary, ',' ORDER BY created_at), '') FROM operation_logs WHERE target_id = ?",
				p.orderNo());
	}

	static String id8(UUID id) {
		return id.toString().substring(0, 8);
	}

	static void sentAgo(UUID id, String ago) throws SQLException {
		f.sql("UPDATE refunds SET sent_at = now() - ?::interval, updated_at = now() - ?::interval WHERE id = ?", ago, ago, id);
	}

	static void settingsOff() throws SQLException {
		f.sql("DELETE FROM settings WHERE key LIKE 'payment.%'");
	}

	static UUID refundOf(JsonNode cancelResult) {
		return UUID.fromString(cancelResult.get("refund").get("id").asString());
	}

	// ── P3G-2(통합) ───────────────────────────────────────────────────────────────────

	@Test
	void P3G_2_품목_셋_전_수량을_섞어_접수_실행_하나는_거부_뒤_다시_접수하면_합이_subtotal_빼기_discount_이어_전체_취소하면_결제_금액() throws Exception {
		Member m = member();
		// net 10,000·n 3, net 4,999·n 2, net 1·n 4(단가 1원 미만 몫) + 배송비 3,000
		Placed p = placed(f, "paid", m.id(), false, 3000, new Line(3334, 3, 2), new Line(2500, 2, 1), new Line(1, 4, 3));
		pg(p);
		UUID a = p.items().get(0);
		UUID b = p.items().get(1);
		UUID c = p.items().get(2);
		JsonNode first = json(refund(operator, ADMIN, p, key(), a, 1, c, 2), 201);
		result(first, "done", "done");
		assertThat(first.get("amount").asLong()).isEqualTo(3333);
		UUID no = requested(m, p, b, 1);
		rejected(reject(operator, p, no, "다시 고르세요"));
		JsonNode second = json(refund(operator, ADMIN, p, key(), b, 2), 201);
		result(second, "done", "done");
		assertThat(second.get("amount").asLong()).isEqualTo(4999);
		UUID last = requested(m, p, a, 2, c, 2);
		result(json(act(operator, p, last, "execute"), 200), "done", "done");
		assertThat(num("SELECT amount FROM refunds WHERE id = ?", last)).isEqualTo(6668);
		assertThat(done(p)).isEqualTo(num("SELECT subtotal_amount - discount_amount FROM orders WHERE id = ?", p.orderId())).isEqualTo(15000);
		// 배송 전은 전 품목을 돌려줘도 열려 있다(PG-15)
		assertThat(status(p)).isEqualTo("paid");
		ledgerHolds(f, p.orderId());
		JsonNode all = json(cancel(m.http(), SHOP, p, key()), 200);
		cancelled(all, "done", "done");
		assertThat(all.get("refund").get("amount").asLong()).isEqualTo(3000);
		assertThat(done(p)).isEqualTo(p.total()).isEqualTo(18000);
		ledgerHolds(f, p.orderId());
	}

	// ── P3G-7 재고 ───────────────────────────────────────────────────────────────────

	@Test
	void P3G_7_배송_뒤_환불은_실행_거부_종료까지_재고_그대로() throws Exception {
		Member m = member();
		// 배송 전 부분 환불(접수·실행·거부)도 재고를 바꾸지 않는다
		for (String s : List.of("delivered", "paid")) {
			Placed p = placed(f, s, m.id(), false, 0, new Line(10000, 3, 0));
			pg(p);
			UUID item = p.items().get(0);
			UUID a = requested(m, p, item, 1);
			assertThat(stock(item)).as(s + " 접수").isEqualTo(STOCK);
			rejected(reject(operator, p, a, "반품 불가"));
			assertThat(stock(item)).as(s + " 거부").isEqualTo(STOCK);
			UUID b = requested(m, p, item, 1);
			result(json(act(operator, p, b, "execute"), 200), "done", "done");
			assertThat(stock(item)).as(s + " 실행").isEqualTo(STOCK);
			result(json(refund(operator, ADMIN, p, key(), item, 2), 201), "done", "done");
			assertThat(stock(item)).as(s + " 끝").isEqualTo(STOCK);
			assertThat(status(p)).isEqualTo(s.equals("delivered") ? "refunded" : "paid");
			ledgerHolds(f, p.orderId());
		}
	}

	// ── P3G-13 종료 ──────────────────────────────────────────────────────────────────

	@Test
	void P3G_13_resolve_와_0원이_마지막_건을_닫아도_refunded() throws Exception {
		Member m = member();
		// 결제사 확인(ⓐ) — 상점관리자에서 돌려줬다
		Placed a = placed(f, "delivered", m.id(), false, 0, new Line(10000, 2, 0));
		pg(a);
		UUID ra = requested(m, a, a.items().get(0), 2);
		outside(a, 20000);
		result(json(resolve(operator, a, ra, "상점관리자에서 환불함", false), 200), "done", "done");
		assertThat(row(ra)).isEqualTo("done|1||manual");
		assertThat(status(a)).isEqualTo("refunded");
		ledgerHolds(f, a.orderId());
		// 직접 확인(ⓑ) — 가상계좌
		Placed b = placed(f, "delivered", m.id(), true, 0, new Line(10000, 1, 0));
		UUID rb = requested(m, b, b.items().get(0), 1);
		result(json(resolve(operator, b, rb, "계좌로 송금함", true), 200), "done", "done");
		assertThat(row(rb)).isEqualTo("done|1||direct");
		assertThat(status(b)).isEqualTo("refunded");
		ledgerHolds(f, b.orderId());
		// 0원 품목이 마지막
		Placed c = placed(f, "delivered", m.id(), false, 0, new Line(0, 1, 0), new Line(1000, 1, 0));
		pg(c);
		result(json(refund(operator, ADMIN, c, key(), c.items().get(1), 1), 201), "done", "done");
		assertThat(status(c)).isEqualTo("delivered");
		UUID rc = requested(m, c, c.items().get(0), 1);
		result(json(act(operator, c, rc, "execute"), 200), "done", "done");
		assertThat(row(rc)).isEqualTo("done|1||zero");
		assertThat(status(c)).isEqualTo("refunded");
		ledgerHolds(f, c.orderId());
	}

	@Test
	void P3G_13_배송_전_전_품목_done_이면_열린_채_전체_취소가_배송비로_닫는다() throws Exception {
		Placed p = placed(f, "preparing", null, false, 3000, new Line(10000, 2, 0));
		pg(p);
		result(json(refund(operator, ADMIN, p, key(), p.items().get(0), 2), 201), "done", "done");
		assertThat(status(p)).isEqualTo("preparing");
		JsonNode c = json(cancel(operator, ADMIN, p, key()), 200);
		cancelled(c, "done", "done");
		assertThat(FakeGateway.CANCEL_ARGS.getLast()).containsExactly(p.paymentKey(), "주문 취소", 3000L, idem(refundOf(c), 1));
		assertThat(done(p)).isEqualTo(p.total());
		assertThat(stock(p.items().get(0))).isEqualTo(STOCK + 2);
		ledgerHolds(f, p.orderId());
	}

	// ── P3G-15 권한·재인증(거부·확인) ──────────────────────────────────────────────────

	@Test
	void P3G_15_재인증_창이_닫히면_resolve_403_거부는_204() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), true, 0, new Line(10000, 3, 0));
		pg(p);
		UUID a = requested(m, p, p.items().get(0), 1);
		UUID b = requested(m, p, p.items().get(0), 1);
		TestHttp op = login("operator");
		f.reauthAt(op, null);
		reauthRequired(resolve(op, p, a, "계좌로 송금함", true));
		reauthRequired(resolve(op, p, a, "상점관리자에서 환불함", false));
		assertThat(row(a)).isEqualTo("requested|1||");
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
		rejected(reject(op, p, b, "반품 불가"));
		assertThat(row(b)).isEqualTo("rejected|1||");
		assertThat(logs(p)).isEqualTo("order.refund|거부 · " + id8(b));
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_15_order_refund_만이면_취소된_주문의_resolve_403() throws Exception {
		Member m = member();
		Placed p = placed(f, "paid", m.id(), false, 0, new Line(10000, 1, 0));
		pg(p);
		FakeGateway.onLookup = k -> new Outcome.NotFound();
		JsonNode c = json(cancel(m.http(), SHOP, p, key()), 200);
		cancelled(c, "requested", "lookup_failed");
		UUID id = refundOf(c);
		int lookups = FakeGateway.LOOKUPS.get();
		// 취소 경로 검사는 조회·쓰기보다 먼저
		expect(resolve(refundOnly, p, id, "계좌로 송금함", true), 403, CANCEL_PATH);
		expect(resolve(refundOnly, p, id, "상점관리자에서 환불함", false), 403, CANCEL_PATH);
		expect(reject(refundOnly, p, id, "반품 불가"), 403, CANCEL_PATH);
		assertThat(FakeGateway.LOOKUPS.get()).isEqualTo(lookups);
		assertThat(row(id)).isEqualTo("requested|1||");
		assertThat(logs(p)).isEmpty();
		JsonNode r = json(resolve(operator, p, id, "계좌로 송금함", true), 200);
		result(r, "done", "done");
		assertThat(r.get("done_via").asString()).isEqualTo("direct");
		ledgerHolds(f, p.orderId());
	}

	// ── P3G-16 거부 ──────────────────────────────────────────────────────────────────

	@Test
	void P3G_16_거부는_requested_만_사유_빈_값_422_선점과_수량이_돌아간다() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 4, 0));
		Placed other = placed(f, "delivered", m.id(), false, 0, new Line(10000, 1, 0));
		pg(p);
		UUID item = p.items().get(0);
		UUID a = requested(m, p, item, 2);
		assertThat(List.of(refunded(p), settled(item))).containsExactly(20000L, 2L);
		field(reject(operator, p, a, ""), "reason", REASON);
		field(reject(operator, p, a, null), "reason", REASON);
		// 다른 주문의 환불 id 는 404(P-502 와 같은 글자)
		expect(reject(operator, other, a, "반품 불가"), 404, RefundRequestApiTest.NOT_FOUND);
		assertThat(row(a)).isEqualTo("requested|1||");
		rejected(reject(operator, p, a, "  반품 기한이 지났습니다 \n"));
		assertThat(one("SELECT status || '|' || reject_reason || '|' || reason FROM refunds WHERE id = ?", a))
			.isEqualTo("rejected|반품 기한이 지났습니다|");
		assertThat(List.of(refunded(p), settled(item))).containsExactly(0L, 0L);
		ledgerHolds(f, p.orderId());
		expect(reject(operator, p, a, "다시"), 409, CHANGED);
		// done·sent 도 409
		UUID d = id(json(refund(operator, ADMIN, p, key(), item, 1), 201));
		FakeGateway.onCancel = k -> new Outcome.Unknown("timeout");
		UUID s = id(json(refund(operator, ADMIN, p, key(), item, 1), 201));
		assertThat(List.of(row(d), row(s))).containsExactly("done|1||pg", "sent|1|timeout|");
		expect(reject(operator, p, d, "반품 불가"), 409, CHANGED);
		expect(reject(operator, p, s, "반품 불가"), 409, CHANGED);
		assertThat(List.of(row(d), row(s))).containsExactly("done|1||pg", "sent|1|timeout|");
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_16_취소된_주문의_requested_거부는_409_NO_REJECT_선점_수량_그대로() throws Exception {
		Member m = member();
		Placed p = placed(f, "paid", m.id(), false, 0, new Line(10000, 2, 0));
		pg(p);
		FakeGateway.onCancel = k -> new Outcome.Declined("NOT_CANCELABLE_PAYMENT");
		UUID s = id(json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201));
		JsonNode c = json(cancel(m.http(), SHOP, p, key()), 200);
		cancelled(c, "requested", "busy");
		UUID all = refundOf(c);
		// 냉각 뒤 다시 확인이 S 를 attempt 2 로 되돌린다
		sentAgo(s, "1 hour 1 minute");
		result(json(act(operator, p, s, "recheck"), 200), "requested", "requeued");
		expect(reject(operator, p, s, "반품 불가"), 409, NO_REJECT);
		expect(reject(operator, p, all, "반품 불가"), 409, NO_REJECT);
		assertThat(List.of(row(s), row(all))).containsExactly("requested|2|NOT_APPLIED|", "requested|1||");
		assertThat(List.of(refunded(p), settled(p.items().get(0)))).containsExactly(20000L, 2L);
		ledgerHolds(f, p.orderId());
	}

	// ── P3G-22 작업 로그(거부·확인) ───────────────────────────────────────────────────

	@Test
	void P3G_22_거부_결제사_확인_직접_확인_작업_로그() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 3, 0));
		Placed v = placed(f, "delivered", m.id(), true, 0, new Line(10000, 2, 0));
		pg(p);
		UUID a = requested(m, p, p.items().get(0), 1);
		UUID b = requested(m, p, p.items().get(0), 1);
		rejected(reject(operator, p, a, "반품 불가"));
		outside(p, 10000);
		result(json(resolve(operator, p, b, "상점관리자에서 환불함", false), 200), "done", "done");
		UUID c = requested(m, v, v.items().get(0), 1);
		result(json(resolve(operator, v, c, "계좌로 송금함", true), 200), "done", "done");
		assertThat(logs(p)).isEqualTo("order.refund|거부 · " + id8(a) + ",order.refund|결제사 확인: 상점관리자에서 환불함 · " + id8(b));
		assertThat(logs(v)).isEqualTo("order.refund|직접 환불 확인: 계좌로 송금함 · " + id8(c));
		// 기록이 실패하면 그 동작도 되돌린다
		UUID d = requested(m, p, p.items().get(0), 1);
		UUID e = requested(m, v, v.items().get(0), 1);
		f.sql("CREATE FUNCTION p3g_close_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'p3g'; END $$");
		try {
			f.sql("CREATE TRIGGER p3g_close_fail BEFORE INSERT ON operation_logs FOR EACH ROW WHEN (NEW.action = 'order.refund') "
					+ "EXECUTE FUNCTION p3g_close_fail()");
			assertThat(reject(operator, p, d, "반품 불가").statusCode()).isEqualTo(500);
			assertThat(resolve(operator, v, e, "계좌로 송금함", true).statusCode()).isEqualTo(500);
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS p3g_close_fail ON operation_logs");
			f.sql("DROP FUNCTION IF EXISTS p3g_close_fail()");
		}
		assertThat(List.of(row(d), row(e))).containsExactly("requested|1||", "requested|1||");
		assertThat(List.of(refunded(p), refunded(v))).containsExactly(20000L, 20000L);
		assertThat(logs(p).split(",")).hasSize(2);
		assertThat(logs(v).split(",")).hasSize(1);
		ledgerHolds(f, p.orderId());
		ledgerHolds(f, v.orderId());
	}

	// ── P3G-26 resolve ────────────────────────────────────────────────────────────────

	@Test
	void P3G_26_a_조회_c_ne_d_면_done_manual_취소_0회() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 3, 0));
		pg(p);
		UUID a = requested(m, p, p.items().get(0), 1);
		// 상점관리자에서 품목 식으로 만들 수 없는 금액을 돌려줬다(2.7 #9)
		outside(p, 7777);
		JsonNode r = json(resolve(operator, p, a, "상점관리자에서 7,777원 환불함", false), 200);
		result(r, "done", "done");
		assertThat(r.get("done_via").asString()).isEqualTo("manual");
		assertThat(row(a)).isEqualTo("done|1||manual");
		assertThat(List.of(FakeGateway.LOOKUPS.get(), FakeGateway.CANCELS.get())).containsExactly(1, 0);
		ledgerHolds(f, p.orderId());
		// sent 도 닫는다
		Placed q = placed(f, "delivered", null, false, 0, new Line(10000, 2, 0));
		pg(q);
		FakeGateway.onCancel = k -> new Outcome.Unknown("timeout");
		UUID s = id(json(refund(operator, ADMIN, q, key(), q.items().get(0), 1), 201));
		outside(q, 3000);
		result(json(resolve(operator, q, s, "상점관리자에서 3,000원 환불함", false), 200), "done", "done");
		assertThat(row(s)).isEqualTo("done|1|timeout|manual");
		assertThat(FakeGateway.CANCELS.get()).isEqualTo(1);
		ledgerHolds(f, q.orderId());
	}

	@Test
	void P3G_26_a_c_eq_d_면_409_NO_TRACE() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 2, 0));
		pg(p);
		UUID a = requested(m, p, p.items().get(0), 1);
		expect(resolve(operator, p, a, "상점관리자에서 환불함", false), 409, NO_TRACE);
		assertThat(row(a)).isEqualTo("requested|1||");
		assertThat(List.of(FakeGateway.LOOKUPS.get(), FakeGateway.CANCELS.get())).containsExactly(1, 0);
		assertThat(logs(p)).isEmpty();
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_26_a_이_건_밖_sent_면_busy() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 2, 0));
		pg(p);
		FakeGateway.onCancel = k -> new Outcome.Unknown("timeout");
		UUID s = id(json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201));
		UUID a = requested(m, p, p.items().get(0), 1);
		outside(p, 10000);
		int lookups = FakeGateway.LOOKUPS.get();
		expect(resolve(operator, p, a, "상점관리자에서 환불함", false), 409, BUSY);
		assertThat(FakeGateway.LOOKUPS.get()).isEqualTo(lookups);
		assertThat(List.of(row(s), row(a))).containsExactly("sent|1|timeout|", "requested|1||");
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_26_a_설정_꺼짐_503() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 2, 0));
		Placed v = placed(f, "delivered", m.id(), true, 0, new Line(10000, 2, 0));
		UUID a = requested(m, p, p.items().get(0), 1);
		UUID b = requested(m, v, v.items().get(0), 1);
		settingsOff();
		expect(resolve(operator, p, a, "상점관리자에서 환불함", false), 503, DISABLED);
		assertThat(row(a)).isEqualTo("requested|1||");
		// 직접 확인은 PG 를 쓰지 않아 설정과 무관하다(PG-19)
		result(json(resolve(operator, v, b, "계좌로 송금함", true), 200), "done", "done");
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
		ledgerHolds(f, p.orderId());
		ledgerHolds(f, v.orderId());
	}

	@Test
	void P3G_26_b_가상계좌와_취소_주문의_requested_는_done_direct() throws Exception {
		Member m = member();
		Placed v = placed(f, "delivered", m.id(), true, 0, new Line(10000, 2, 0));
		UUID a = requested(m, v, v.items().get(0), 1);
		JsonNode r = json(resolve(operator, v, a, "계좌로 송금함", true), 200);
		result(r, "done", "done");
		assertThat(r.get("done_via").asString()).isEqualTo("direct");
		assertThat(List.of(FakeGateway.LOOKUPS.get(), FakeGateway.CANCELS.get())).containsExactly(0, 0);
		ledgerHolds(f, v.orderId());
		Placed p = placed(f, "paid", m.id(), false, 0, new Line(10000, 1, 0));
		pg(p);
		FakeGateway.onLookup = k -> new Outcome.NotFound();
		UUID c = refundOf(json(cancel(m.http(), SHOP, p, key()), 200));
		assertThat(row(c)).isEqualTo("requested|1||");
		result(json(resolve(operator, p, c, "계좌로 송금함", true), 200), "done", "done");
		assertThat(row(c)).isEqualTo("done|1||direct");
		assertThat(status(p)).isEqualTo("cancelled");
		assertThat(List.of(FakeGateway.LOOKUPS.get(), FakeGateway.CANCELS.get())).containsExactly(1, 0);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_26_b_14일_지난_sent_는_done_14일_안은_409_IN_FLIGHT() throws Exception {
		Member m = member();
		Placed p = placed(f, "paid", m.id(), false, 0, new Line(10000, 1, 0));
		pg(p);
		FakeGateway.onCancel = k -> new Outcome.Unknown("timeout");
		JsonNode c = json(cancel(m.http(), SHOP, p, key()), 200);
		cancelled(c, "sent", "sent");
		UUID id = refundOf(c);
		expect(resolve(operator, p, id, "계좌로 송금함", true), 409, IN_FLIGHT);
		sentAgo(id, "13 days 23 hours 59 minutes");
		expect(resolve(operator, p, id, "계좌로 송금함", true), 409, IN_FLIGHT);
		assertThat(row(id)).isEqualTo("sent|1|timeout|");
		sentAgo(id, "14 days 1 minute");
		result(json(resolve(operator, p, id, "계좌로 송금함", true), 200), "done", "done");
		assertThat(row(id)).isEqualTo("done|1|timeout|direct");
		assertThat(FakeGateway.CANCELS.get()).isEqualTo(1);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_26_b_살아_있는_카드_주문은_409_DIRECT_ONLY() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 2, 0));
		pg(p);
		UUID a = requested(m, p, p.items().get(0), 1);
		expect(resolve(operator, p, a, "계좌로 송금함", true), 409, DIRECT_ONLY);
		assertThat(row(a)).isEqualTo("requested|1||");
		assertThat(logs(p)).isEmpty();
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_26_direct_뒤_다음_send_가_mismatch_가_아니다() throws Exception {
		Member m = member();
		Placed p = placed(f, "paid", m.id(), false, 0, new Line(10000, 2, 0));
		pg(p);
		FakeGateway.onCancel = k -> new Outcome.Unknown("timeout");
		UUID s = id(json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201));
		JsonNode c = json(cancel(m.http(), SHOP, p, key()), 200);
		cancelled(c, "requested", "busy");
		// S 는 PG 에 닿지 않았고 14일 뒤 계좌로 돌려줬다 — direct 는 d 에 들지 않는다
		sentAgo(s, "14 days 1 minute");
		result(json(resolve(operator, p, s, "계좌로 송금함", true), 200), "done", "done");
		FakeGateway.onCancel = RefundSendApiTest::applied;
		JsonNode r = json(act(operator, p, refundOf(c), "execute"), 200);
		result(r, "done", "done");
		assertThat(List.of(row(s), row(refundOf(c)))).containsExactly("done|1|timeout|direct", "done|1||pg");
		assertThat(done(p)).isEqualTo(p.total());
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_26_done_rejected_는_409() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), true, 0, new Line(10000, 3, 0));
		pg(p);
		UUID d = requested(m, p, p.items().get(0), 1);
		result(json(resolve(operator, p, d, "계좌로 송금함", true), 200), "done", "done");
		UUID r = requested(m, p, p.items().get(0), 1);
		rejected(reject(operator, p, r, "반품 불가"));
		for (UUID id : List.of(d, r)) {
			expect(resolve(operator, p, id, "상점관리자에서 환불함", false), 409, CHANGED);
			expect(resolve(operator, p, id, "계좌로 송금함", true), 409, CHANGED);
		}
		assertThat(List.of(row(d), row(r))).containsExactly("done|1||direct", "rejected|1||");
		ledgerHolds(f, p.orderId());
	}

	// ── P3G-27 0원(실행) ─────────────────────────────────────────────────────────────

	@Test
	void P3G_27_0원_실행은_done_zero_조회_취소_0회_설정_꺼짐에도() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(0, 3, 0), new Line(1000, 2, 0));
		pg(p);
		UUID zero = p.items().get(0);
		UUID a = requested(m, p, zero, 1);
		settingsOff();
		JsonNode r = json(act(operator, p, a, "execute"), 200);
		result(r, "done", "done");
		assertThat(r.get("done_via").asString()).isEqualTo("zero");
		assertThat(row(a)).isEqualTo("done|1||zero");
		// 관리 접수는 곧바로 닫힌다(PG-30)
		JsonNode b = json(refund(operator, ADMIN, p, key(), zero, 1), 201);
		result(b, "done", "done");
		assertThat(row(id(b))).isEqualTo("done|1||zero");
		assertThat(List.of(FakeGateway.LOOKUPS.get(), FakeGateway.CANCELS.get())).containsExactly(0, 0);
		// 같은 결제에 보내는 중인 환불이 있어도 0원은 busy 를 보지 않는다(0 단계의 busy 앞)
		FakeGateway.configure(f);
		FakeGateway.onCancel = k -> new Outcome.Unknown("timeout");
		UUID s = id(json(refund(operator, ADMIN, p, key(), p.items().get(1), 1), 201));
		assertThat(row(s)).isEqualTo("sent|1|timeout|");
		UUID c = requested(m, p, zero, 1);
		result(json(act(operator, p, c, "execute"), 200), "done", "done");
		assertThat(row(c)).isEqualTo("done|1||zero");
		assertThat(List.of(FakeGateway.LOOKUPS.get(), FakeGateway.CANCELS.get())).containsExactly(1, 1);
		assertThat(logs(p)).startsWith("order.refund|실행 #1 · " + id8(a) + ",order.refund|접수 0,");
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_27_배송_뒤_0원_품목이_마지막이면_refunded() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(0, 1, 0), new Line(1000, 1, 0));
		pg(p);
		result(json(refund(operator, ADMIN, p, key(), p.items().get(1), 1), 201), "done", "done");
		assertThat(status(p)).isEqualTo("delivered");
		UUID z = requested(m, p, p.items().get(0), 1);
		settingsOff();
		result(json(act(operator, p, z, "execute"), 200), "done", "done");
		assertThat(row(z)).isEqualTo("done|1||zero");
		assertThat(status(p)).isEqualTo("refunded");
		ledgerHolds(f, p.orderId());
	}

	// ── P3G-28 취소 + sent 부분 환불 ─────────────────────────────────────────────────

	/** 배송 전 주문(10,000×3·배송비 2,500)에 done 하나(D)와 결과가 s 인 sent 하나(S)를 두고 손님이 취소한다. [S, 취소 행]. */
	static UUID[] sentThenCancel(Member m, Placed p, Outcome s) throws Exception {
		pg(p);
		result(json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201), "done", "done");
		FakeGateway.onCancel = k -> s;
		UUID sent = id(json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201));
		FakeGateway.onCancel = RefundSendApiTest::applied;
		JsonNode c = json(cancel(m.http(), SHOP, p, key()), 200);
		cancelled(c, "requested", "busy");
		// 결제 32,500 − (D 10,000 + S 10,000)
		assertThat(c.get("refund").get("amount").asLong()).isEqualTo(12500);
		return new UUID[] { sent, refundOf(c) };
	}

	@Test
	void P3G_28_취소_더하기_sent_부분_환불은_취소_행_금액이_S_를_빼고_busy_로_requested() throws Exception {
		Member m = member();
		Placed p = placed(f, "paid", m.id(), false, 2500, new Line(10000, 3, 0));
		UUID[] r = sentThenCancel(m, p, new Outcome.Unknown("timeout"));
		assertThat(List.of(row(r[0]), row(r[1]))).containsExactly("sent|1|timeout|", "requested|1||");
		assertThat(status(p)).isEqualTo("cancelled");
		assertThat(refunded(p)).isEqualTo(p.total());
		assertThat(FakeGateway.CANCELS.get()).isEqualTo(2);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_28_S_가_done_이_된_뒤_취소_행_실행은_done_합이_결제_금액() throws Exception {
		Member m = member();
		Placed p = placed(f, "paid", m.id(), false, 2500, new Line(10000, 3, 0));
		UUID[] r = sentThenCancel(m, p, new Outcome.Unknown("timeout"));
		// S 가 PG 에서 늦게 적용됐다
		outside(p, 10000);
		result(json(act(operator, p, r[0], "recheck"), 200), "done", "done");
		result(json(act(operator, p, r[1], "execute"), 200), "done", "done");
		assertThat(FakeGateway.CANCEL_ARGS.getLast()).containsExactly(p.paymentKey(), "주문 취소", 12500L, idem(r[1], 1));
		assertThat(done(p)).isEqualTo(p.total());
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_28_S_가_requested_로_돌아오면_거부_409_실행_가능() throws Exception {
		Member m = member();
		Placed p = placed(f, "paid", m.id(), false, 2500, new Line(10000, 3, 0));
		UUID[] r = sentThenCancel(m, p, new Outcome.Declined("NOT_CANCELABLE_PAYMENT"));
		sentAgo(r[0], "1 hour 1 minute");
		result(json(act(operator, p, r[0], "recheck"), 200), "requested", "requeued");
		expect(reject(operator, p, r[0], "반품 불가"), 409, NO_REJECT);
		result(json(act(operator, p, r[0], "execute"), 200), "done", "done");
		assertThat(FakeGateway.CANCEL_ARGS.getLast().get(3)).isEqualTo(idem(r[0], 2));
		result(json(act(operator, p, r[1], "execute"), 200), "done", "done");
		assertThat(done(p)).isEqualTo(p.total());
		ledgerHolds(f, p.orderId());
	}

	// ── P3G-29 resolve 와 진행 중 send ────────────────────────────────────────────────

	@Test
	@Timeout(60)
	void P3G_29_PG_취소를_붙잡은_동안_resolve_a_와_b_는_409_놓으면_done_하나() throws Exception {
		Member m = member();
		Placed p = placed(f, "paid", m.id(), false, 0, new Line(10000, 1, 0));
		pg(p);
		CountDownLatch release = new CountDownLatch(1);
		FakeGateway.cancelHold = release;
		CompletableFuture<HttpResponse<String>> r;
		UUID id;
		try {
			r = m.http().postAsync(SHOP + p.orderNo() + "/cancel", JSON.writeValueAsString(Map.of("request_key", key())),
					Duration.ofSeconds(40));
			assertThat(FakeGateway.CANCEL_ENTERED.await(30, TimeUnit.SECONDS)).isTrue();
			id = UUID.fromString(one("SELECT id FROM refunds WHERE order_id = ?", p.orderId()));
			assertThat(row(id)).isEqualTo("sent|1||");
			// ⓐ 조회는 아직 c = d(PG 가 적용하기 전), ⓑ 는 14일 안 sent
			expect(resolve(operator, p, id, "상점관리자에서 환불함", false), 409, NO_TRACE);
			expect(resolve(operator, p, id, "계좌로 송금함", true), 409, IN_FLIGHT);
		}
		finally {
			release.countDown();
		}
		cancelled(json(r.get(30, TimeUnit.SECONDS), 200), "done", "done");
		assertThat(row(id)).isEqualTo("done|1||pg");
		assertThat(num("SELECT count(*) FROM refunds WHERE order_id = ? AND status = 'done'", p.orderId())).isEqualTo(1);
		ledgerHolds(f, p.orderId());
	}

	// ── P3G-30 CSRF ──────────────────────────────────────────────────────────────────

	@Test
	void P3G_30_토큰_없는_P506_P507_관리_POST_여섯은_403_상태_행_그대로() throws Exception {
		Member m = member();
		Placed p = placed(f, "paid", m.id(), true, 0, new Line(10000, 2, 0));
		pg(p);
		UUID item = p.items().get(0);
		UUID a = requested(m, p, item, 1);
		String state = "SELECT o.status || '|' || p.refunded_amount || '|' || (SELECT string_agg(r.id || ':' || r.status || ':' || r.attempt, ',' "
				+ "ORDER BY r.id) FROM refunds r WHERE r.order_id = o.id) || '|' || (SELECT string_agg(i.settled_quantity || ':' || v.stock, ',' "
				+ "ORDER BY i.id) FROM order_items i JOIN product_variants v ON v.id = i.variant_id WHERE i.order_id = o.id) "
				+ "FROM orders o JOIN payments p ON p.order_id = o.id WHERE o.id = ?";
		String before = one(state, p.orderId());
		String cancelBody = JSON.writeValueAsString(Map.of("request_key", key()));
		List<HttpResponse<String>> all = List.of(m.http().postRaw(SHOP + p.orderNo() + "/cancel", cancelBody),
				m.http().postRaw(SHOP + p.orderNo() + "/refunds", refundBody(key(), item, 1)),
				operator.postRaw(ADMIN + p.orderNo() + "/cancel", cancelBody),
				operator.postRaw(ADMIN + p.orderNo() + "/refunds", refundBody(key(), item, 1)),
				operator.postRaw(path(p, a, "execute"), ""), operator.postRaw(path(p, a, "recheck"), ""),
				operator.postRaw(path(p, a, "reject"), "{\"reason\":\"반품 불가\"}"),
				operator.postRaw(path(p, a, "resolve"), "{\"reason\":\"계좌로 송금함\",\"direct\":true}"));
		assertThat(all.stream().map(HttpResponse::statusCode)).containsOnly(403);
		assertThat(one(state, p.orderId())).isEqualTo(before);
		assertThat(List.of(FakeGateway.LOOKUPS.get(), FakeGateway.CANCELS.get())).containsExactly(0, 0);
		assertThat(logs(p)).isEmpty();
		ledgerHolds(f, p.orderId());
	}

	// ── Review Focus 2(거부·확인) ─────────────────────────────────────────────────────

	@Test
	void 거부와_확인의_공백만_사유는_422() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), true, 0, new Line(10000, 2, 0));
		UUID a = requested(m, p, p.items().get(0), 1);
		UUID b = requested(m, p, p.items().get(0), 1);
		for (String bad : new String[] { null, "", "   ", " \n\t ", "가".repeat(501) }) {
			field(reject(operator, p, a, bad), "reason", REASON);
			field(resolve(operator, p, a, bad, false), "reason", REASON);
			field(resolve(operator, p, a, bad, true), "reason", REASON);
		}
		assertThat(row(a)).isEqualTo("requested|1||");
		// 앞뒤를 뗀 뒤 500자면 받는다
		rejected(reject(operator, p, a, "  " + "가".repeat(500) + "\n"));
		assertThat(one("SELECT reject_reason FROM refunds WHERE id = ?", a)).isEqualTo("가".repeat(500));
		result(json(resolve(operator, p, b, " " + "나".repeat(500) + " ", true), 200), "done", "done");
		assertThat(logs(p)).endsWith("직접 환불 확인: " + "나".repeat(500) + " · " + id8(b));
		ledgerHolds(f, p.orderId());
	}
}
