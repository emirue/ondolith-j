package dev.ondolithj.commerce.payment;

import static dev.ondolithj.commerce.payment.RefundFixture.diffPayment;
import static dev.ondolithj.commerce.payment.RefundFixture.diffPending;
import static dev.ondolithj.commerce.payment.RefundFixture.ledgerHolds;
import static dev.ondolithj.commerce.payment.RefundFixture.placed;
import static dev.ondolithj.commerce.payment.RefundFixture.variant;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.ADMIN;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.expect;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.field;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.json;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.reauthRequired;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import dev.ondolithj.commerce.payment.PaymentGateway.PgState;
import dev.ondolithj.commerce.payment.RefundFixture.DiffPending;
import dev.ondolithj.commerce.payment.RefundFixture.Line;
import dev.ondolithj.commerce.payment.RefundFixture.Placed;
import fixture.payment.FakeGateway;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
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
import tools.jackson.databind.json.JsonMapper;

/**
 * 관리 「차액 결제 다시 확인」·「차액 직접 받음」(3-H2 스펙 PX-12·19, 2.4, 2.8 #6·10·15, P3H2-9·14(b 둘), RX-2). 차액결제대기 교환은 SQL 도우미
 * (diffPending, Δ 2,000)로 만든다. 결제 행 created_at 은 고칠 수 없는 칸이라 지난 시각은 INSERT 때 정한다. 돈을 쓰는 시험은 끝마다 ledgerHolds.
 */
class ExchangePayAdminApiTest {

	static final String NOTHING = "반영할 것이 없습니다";

	static final String LOOKUP_FAILED = "결제사 조회에 실패했습니다";

	static final String OFF = "지금은 결제를 받지 않습니다";

	static final String NO_DIRECT = "차액 확인 권한이 없습니다";

	static final String CHECK_FIRST = "차액 결제 결과를 먼저 확인하세요";

	static final String CHANGED = "교환 상태가 이미 바뀌었습니다";

	static final String CLOSE_REASON = "사유를 1~500자로 적어 주세요";

	static final String NOT_FOUND = "찾을 수 없습니다";

	static final String GHOST = "20261215-P3GYYYYYYY";

	static final String WHY = "손님이 계좌로 보냄";

	static final long DIFF = 2000;

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper JSON = JsonMapper.builder().build();

	static AuthFixture f;

	static TestHttp operator;

	static TestHttp returnOnly;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		f.startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		f.sql("INSERT INTO roles (key, name) VALUES ('p3h2b_return', '시험')");
		f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
				+ "WHERE r.key = 'p3h2b_return' AND p.key IN ('admin.access', 'order.view', 'order.return')");
		operator = login("operator");
		returnOnly = login("p3h2b_return");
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
		String email = "p3h2b-a" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, role);
		return f.loginAs(email);
	}

	record Member(UUID id, TestHttp http) {
	}

	static Member member() throws Exception {
		String email = "p3h2b-k" + SEQ.incrementAndGet() + "@ondolith.test";
		return new Member(f.user(email), f.loginAs(email));
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	static String path(Placed p, UUID exchange, String action) {
		return ADMIN + p.orderNo() + "/exchanges/" + exchange + "/" + action;
	}

	static HttpResponse<String> recheck(TestHttp http, DiffPending d) throws Exception {
		return http.post(path(d.placed(), d.returnId(), "payment/recheck"), "");
	}

	/** 직접 받음 — 사유가 null 이면 빈 객체. */
	static String reason(String why) {
		return why == null ? "{}" : JSON.writeValueAsString(Map.of("reason", why));
	}

	static HttpResponse<String> direct(TestHttp http, DiffPending d, String why) throws Exception {
		return http.post(path(d.placed(), d.returnId(), "paid-directly"), reason(why));
	}

	static HttpResponse<String> waive(TestHttp http, DiffPending d, String why) throws Exception {
		return http.post(path(d.placed(), d.returnId(), "waive-difference"), reason(why));
	}

	static String status(DiffPending d) throws SQLException {
		return one("SELECT status FROM orders WHERE id = ?", d.placed().orderId());
	}

	/** 그 교환의 차액 결제들 「상태」(만든 차례). */
	static String diffPayments(UUID exchange) throws SQLException {
		return one("SELECT coalesce(string_agg(status, ',' ORDER BY created_at, id), '') FROM payments WHERE return_id = ?", exchange);
	}

	/** 이 주문의 작업 로그 「action|요약」을 차례대로. */
	static List<String> logs(Placed p) throws SQLException {
		String all = one("SELECT coalesce(string_agg(action || '|' || summary, ',' ORDER BY created_at, id), '') FROM operation_logs "
				+ "WHERE target_id = ?", p.orderNo());
		return all.isEmpty() ? List.of() : List.of(all.split(","));
	}

	/** 「주문 상태|차액 결제들|작업 로그 수」 — 아무것도 바뀌지 않았는지 볼 때. */
	static String untouched(DiffPending d) throws SQLException {
		return status(d) + "|" + diffPayments(d.returnId()) + "|" + logs(d.placed()).size();
	}

	static String id8(UUID id) {
		return id.toString().substring(0, 8);
	}

	/** 가짜 조회가 그 교환 id·차액으로 state 를 답한다. */
	static void pgSays(DiffPending d, PgState state) {
		FakeGateway.onLookup = k -> FakeGateway.done(k, d.returnId().toString(), DIFF, state);
	}

	/** created_at 이 minutes 분 전이고 원문이 raw(null 이면 없음)인 pending 차액 결제. 결제 id. */
	static UUID agedPending(DiffPending d, int minutes, String raw) throws SQLException {
		return UUID.fromString(one("INSERT INTO payments (order_id, kind, status, pg, payment_key, amount, return_id, raw_response, created_at) "
				+ "SELECT order_id, 'exchange_diff', 'pending', 'toss', ?, ?, id, ?::jsonb, now() - make_interval(mins => ?) FROM returns "
				+ "WHERE id = ? RETURNING id", "tpay-FAKE-aged" + SEQ.incrementAndGet(), DIFF, raw, minutes, d.returnId()));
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

	// ── 다시 확인 ────────────────────────────────────────────────────────────────────

	/** order.return 만으로 된다(재인증 없음 — 결과는 PG 가 정한다). */
	@Test
	void P3H2_9_다시_확인_Done_이면_approved_exchange_shipped_로그_한_줄() throws Exception {
		DiffPending d = diffPending(f, null, DIFF);
		UUID pay = diffPayment(f, d.returnId(), "pending", DIFF);
		pgSays(d, PgState.APPROVED);
		JsonNode b = json(recheck(returnOnly, d), 200);
		assertThat(b.propertyNames()).containsExactly("result");
		assertThat(b.get("result").asString()).isEqualTo("paid");
		assertThat(FakeGateway.LOOKUP_KEYS).containsExactly(one("SELECT payment_key FROM payments WHERE id = ?", pay));
		assertThat(FakeGateway.CONFIRMS.get()).isZero();
		assertThat(one("SELECT status || '|' || (approved_at IS NOT NULL) || '|' || secret FROM payments WHERE id = ?", pay))
			.isEqualTo("approved|true|fake-secret-0001");
		assertThat(one("SELECT raw_response::text FROM payments WHERE id = ?", pay)).contains("[가림]").doesNotContain("4330000000000000");
		assertThat(status(d)).isEqualTo("exchange_shipped");
		assertThat(logs(d.placed())).containsExactly("order.return|차액 결제 다시 확인 → paid · " + id8(d.returnId()));
		ledgerHolds(f, d.placed().orderId());
	}

	/**
	 * PG 상점관리자에서 전액 취소한 결제(금액 불일치로 남은 것 등)는 실패로 닫는다 — 안 닫으면 직접 받음도 409 라 주문이 영구히 남는다(3-E 의
	 * pg_cancelled 꼴). 다른 키·다른 주문번호의 답으로는 쓰지 않는다.
	 */
	@Test
	void P3H2_9_다시_확인_전액_취소면_failed_뒤_직접_받음이_열린다() throws Exception {
		DiffPending d = diffPending(f, null, DIFF);
		UUID pay = diffPayment(f, d.returnId(), "pending", DIFF);
		FakeGateway.onLookup = k -> FakeGateway.done("tpay-FAKE-elsewhere", UUID.randomUUID().toString(), DIFF, PgState.CANCELLED);
		expect(recheck(operator, d), 502, LOOKUP_FAILED);
		assertThat(untouched(d)).isEqualTo("exchange_payment_pending|pending|0");
		pgSays(d, PgState.CANCELLED);
		assertThat(json(recheck(operator, d), 200).get("result").asString()).isEqualTo("failed");
		assertThat(one("SELECT status || '|' || (approved_at IS NULL) || '|' || (secret IS NULL) FROM payments WHERE id = ?", pay))
			.isEqualTo("failed|true|true");
		assertThat(status(d)).isEqualTo("exchange_payment_pending");
		assertThat(direct(operator, d, WHY).statusCode()).isEqualTo(204);
		assertThat(status(d)).isEqualTo("exchange_shipped");
		ledgerHolds(f, d.placed().orderId());
	}

	/**
	 * 「없음」은 PG 가 한 번도 답하지 않은(원문에 상태 없음) 40분 넘은 결제만 실패로 닫는다(3-E R-18 꼴). 39분·원문에 상태가 있으면 쓰지 않고 502 —
	 * 원문의 입금 대기·DONE 은 돈이 움직였을 수 있다.
	 */
	@Test
	void P3H2_9_다시_확인_없음_41분이면_failed_39분이면_그대로_502() throws Exception {
		DiffPending young = diffPending(f, null, DIFF);
		agedPending(young, 39, null);
		DiffPending answered = diffPending(f, null, DIFF);
		agedPending(answered, 41, "{\"status\":\"WAITING_FOR_DEPOSIT\"}");
		for (DiffPending d : List.of(young, answered)) {
			expect(recheck(operator, d), 502, LOOKUP_FAILED);
			assertThat(untouched(d)).isEqualTo("exchange_payment_pending|pending|0");
			ledgerHolds(f, d.placed().orderId());
		}
		DiffPending old = diffPending(f, null, DIFF);
		UUID pay = agedPending(old, 41, null);
		assertThat(json(recheck(operator, old), 200).get("result").asString()).isEqualTo("failed");
		assertThat(one("SELECT status || '|' || (approved_at IS NULL) || '|' || (raw_response ->> 'code') FROM payments WHERE id = ?", pay))
			.isEqualTo("failed|true|NOT_FOUND");
		assertThat(status(old)).isEqualTo("exchange_payment_pending");
		assertThat(logs(old.placed())).containsExactly("order.return|차액 결제 다시 확인 → failed · " + id8(old.returnId()));
		assertThat(FakeGateway.LOOKUPS.get()).isEqualTo(3);
		ledgerHolds(f, old.placed().orderId());
	}

	@Test
	void P3H2_9_다시_확인은_pending_없으면_409_설정_꺼짐_503() throws Exception {
		DiffPending d = diffPending(f, null, DIFF);
		expect(recheck(operator, d), 409, NOTHING);
		diffPayment(f, d.returnId(), "failed", DIFF);
		expect(recheck(operator, d), 409, NOTHING);
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
		diffPayment(f, d.returnId(), "pending", DIFF);
		f.sql("DELETE FROM settings WHERE key LIKE 'payment.%'");
		expect(recheck(operator, d), 503, OFF);
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
		assertThat(untouched(d)).isEqualTo("exchange_payment_pending|failed,pending|0");
		ledgerHolds(f, d.placed().orderId());
	}

	// ── 직접 받음 ────────────────────────────────────────────────────────────────────

	/** V11: 결과를 모르는 차액 결제가 있는데 직접 받음으로 닫으면 손님 돈이 기록 없이 남는다. failed 만 있으면 된다. */
	@Test
	void P3H2_9_직접_받음은_pending_approved_있으면_409_없으면_exchange_shipped_로그() throws Exception {
		DiffPending d = diffPending(f, null, DIFF);
		diffPayment(f, d.returnId(), "failed", DIFF);
		UUID pay = diffPayment(f, d.returnId(), "pending", DIFF);
		expect(direct(operator, d, WHY), 409, CHECK_FIRST);
		assertThat(untouched(d)).isEqualTo("exchange_payment_pending|failed,pending|0");
		ledgerHolds(f, d.placed().orderId());
		f.sql("UPDATE payments SET status = 'failed' WHERE id = ?", pay);
		assertThat(direct(operator, d, "  " + WHY + "  ").statusCode()).isEqualTo(204);
		assertThat(status(d)).isEqualTo("exchange_shipped");
		assertThat(one("SELECT status FROM returns WHERE id = ?", d.returnId())).isEqualTo("collected");
		assertThat(logs(d.placed())).containsExactly("order.return|차액 직접 받음 2000 · " + WHY + " · " + id8(d.returnId()));
		assertThat(FakeGateway.LOOKUPS.get() + FakeGateway.CONFIRMS.get()).isZero();
		ledgerHolds(f, d.placed().orderId());
		// 승인된 차액 결제도 막는다 — 승인과 전이는 한 트랜잭션이라 앱이 만들지 않는 겹이다(둑만 본다)
		DiffPending e = diffPending(f, null, DIFF);
		diffPayment(f, e.returnId(), "approved", DIFF);
		expect(direct(operator, e, WHY), 409, CHECK_FIRST);
		assertThat(untouched(e)).isEqualTo("exchange_payment_pending|approved|0");
	}

	/** V18(I-4, 2.8 #15): 돈을 받았다고 적는 일이라 order.refund 도 있어야 한다. order.return 만이면 403·쓴 것 없음. */
	@Test
	void P3H2_9_직접_받음_order_return_만이면_403_쓴_것_없음() throws Exception {
		DiffPending d = diffPending(f, null, DIFF);
		expect(direct(returnOnly, d, WHY), 403, NO_DIRECT);
		assertThat(untouched(d)).isEqualTo("exchange_payment_pending||0");
		ledgerHolds(f, d.placed().orderId());
	}

	@Test
	void P3H2_9_직접_받음_재인증_없으면_403_사유_없으면_422() throws Exception {
		DiffPending d = diffPending(f, null, DIFF);
		TestHttp stale = login("operator");
		f.reauthAt(stale, null);
		reauthRequired(direct(stale, d, WHY));
		for (String why : java.util.Arrays.asList(null, "   ", "가".repeat(501))) {
			field(direct(operator, d, why), "reason", CLOSE_REASON);
		}
		assertThat(untouched(d)).isEqualTo("exchange_payment_pending||0");
		ledgerHolds(f, d.placed().orderId());
	}

	/** 주문이 차액결제대기가 아니거나, 같은 주문의 거부된 교환 id 면 409 — 살아 있는 교환의 차액 결제 검사를 건너뛰지 못한다(Task 2 의 collected 조건). */
	@Test
	void P3H2_9_직접_받음은_차액결제대기가_아니면_409() throws Exception {
		DiffPending d = diffPending(f, null, DIFF);
		for (String s : List.of("exchange_collected", "exchange_shipped")) {
			f.sql("UPDATE orders SET status = ? WHERE id = ?", s, d.placed().orderId());
			expect(direct(operator, d, WHY), 409, CHANGED);
			assertThat(untouched(d)).isEqualTo(s + "||0");
		}
		ledgerHolds(f, d.placed().orderId());
		DiffPending e = diffPending(f, null, DIFF);
		diffPayment(f, e.returnId(), "pending", DIFF);
		UUID item = e.placed().items().get(0);
		UUID rejected = RefundFixture.exchangeRow(f, e.placed().orderId(), "rejected", item, 1, variant(f, item, 100, 10), 100);
		expect(operator.post(path(e.placed(), rejected, "paid-directly"), reason(WHY)), 409, CHANGED);
		assertThat(untouched(e)).isEqualTo("exchange_payment_pending|pending|0");
		ledgerHolds(f, e.placed().orderId());
	}

	/** 최종 검토 I-1: 손님이 차액을 끝내 안 내면 면제하고 발송한다 — 문은 직접 받음과 같고(권한 둘·재인증·사유·결과 모르는 결제 없음) 로그만 「면제」다. */
	@Test
	void P3H2_9_차액_면제는_직접_받음과_같은_문_로그는_면제() throws Exception {
		DiffPending d = diffPending(f, null, DIFF);
		expect(waive(returnOnly, d, WHY), 403, NO_DIRECT);
		TestHttp stale = login("operator");
		f.reauthAt(stale, null);
		reauthRequired(waive(stale, d, WHY));
		field(waive(operator, d, "   "), "reason", CLOSE_REASON);
		UUID pay = diffPayment(f, d.returnId(), "pending", DIFF);
		expect(waive(operator, d, WHY), 409, CHECK_FIRST);
		assertThat(untouched(d)).isEqualTo("exchange_payment_pending|pending|0");
		f.sql("UPDATE payments SET status = 'failed' WHERE id = ?", pay);
		assertThat(waive(operator, d, "  " + WHY + "  ").statusCode()).isEqualTo(204);
		assertThat(status(d)).isEqualTo("exchange_shipped");
		assertThat(logs(d.placed())).containsExactly("order.return|차액 면제 2000 · " + WHY + " · " + id8(d.returnId()));
		ledgerHolds(f, d.placed().orderId());
	}

	// ── 미납(P3H2-7) ─────────────────────────────────────────────────────────────────

	/**
	 * P3H2-7(⑤): 결제대기 만료·입금 만료 회차는 주문결제만 본다(PX-12) — 이틀 지난 pending 차액 결제(입금 기한이 지난 원문)와 100일 지난 차액결제대기
	 * 주문을 그대로 둔다. 자동 취소 없음(원문 19:1588), PG 0회. 자동 확정은 AutoConfirmTest(order 패키지).
	 */
	@Test
	void P3H2_7_결제대기_만료_입금_만료_회차를_돌려도_차액결제대기_주문_재고_그대로() throws Exception {
		DiffPending d = diffPending(f, null, DIFF);
		agedPending(d, 60 * 48, "{\"virtualAccount\":{\"dueDate\":\"2026-01-01T00:00:00+09:00\"}}");
		f.sql("UPDATE orders SET updated_at = now() - interval '100 days' WHERE id = ?", d.placed().orderId());
		String stock = "SELECT string_agg(stock::text, ',' ORDER BY id) FROM product_variants WHERE id IN (?, (SELECT variant_id FROM order_items "
				+ "WHERE id = ?))";
		String before = one(stock, d.variantId(), d.placed().items().get(0));
		f.ctx.getBean(PaymentExpiry.class).sweep();
		f.ctx.getBean(DepositExpiry.class).sweep();
		assertThat(untouched(d)).isEqualTo("exchange_payment_pending|pending|0");
		assertThat(one("SELECT status FROM returns WHERE id = ?", d.returnId())).isEqualTo("collected");
		assertThat(one(stock, d.variantId(), d.placed().items().get(0))).isEqualTo(before).isEqualTo("10,10");
		assertThat(FakeGateway.LOOKUPS.get() + FakeGateway.CANCELS.get()).isZero();
		ledgerHolds(f, d.placed().orderId());
	}

	// ── 경쟁·위조 ────────────────────────────────────────────────────────────────────

	/** 2.8 #6: 주문 행에서 줄 — 선점이 먼저면 직접 받음 409, 직접 받음이 먼저면 승인 409(PG 0회). 「승인 수 + 204 수」= 1. */
	@Test
	@Timeout(60)
	void P3H2_9_승인과_직접_받음_경쟁은_하나() throws Exception {
		Member m = member();
		DiffPending d = diffPending(f, m.id(), DIFF);
		String pay = "{\"return_id\":\"" + d.returnId() + "\",\"payment_key\":\"tpay-FAKE-race" + SEQ.incrementAndGet() + "\",\"amount\":\"2000\"}";
		CompletableFuture<HttpResponse<String>> a;
		CompletableFuture<HttpResponse<String>> b;
		try (Connection h = hold()) {
			run(h, "SELECT 1 FROM orders WHERE id = ? FOR NO KEY UPDATE", d.placed().orderId());
			a = m.http().postAsync(ExchangePayApiTest.CONFIRM, pay, Duration.ofSeconds(40));
			b = operator.postAsync(path(d.placed(), d.returnId(), "paid-directly"), reason(WHY), Duration.ofSeconds(40));
			f.awaitLockWaiters(2);
			h.commit();
		}
		HttpResponse<String> ra = a.get(30, TimeUnit.SECONDS);
		HttpResponse<String> rb = b.get(30, TimeUnit.SECONDS);
		assertThat(List.of(ra.statusCode(), rb.statusCode())).as(ra.body() + " / " + rb.body()).isIn(List.of(200, 409), List.of(409, 204));
		long approved = Long.parseLong(one("SELECT count(*) FROM payments WHERE return_id = ? AND status = 'approved'", d.returnId()));
		assertThat(approved + (rb.statusCode() == 204 ? 1 : 0)).isEqualTo(1);
		assertThat((long) FakeGateway.CONFIRMS.get()).isEqualTo(approved);
		assertThat(status(d)).isEqualTo("exchange_shipped");
		ledgerHolds(f, d.placed().orderId());
	}

	/** 2.8 #10: 다른 주문의 교환 id·반품 id·없는 id·없는 주문은 한 몸 404(다시 확인·직접 받음 모두). */
	@Test
	void P3H2_9_교환_경로에_반품_id_다른_주문의_교환_id_는_404() throws Exception {
		DiffPending d = diffPending(f, null, DIFF);
		DiffPending e = diffPending(f, null, DIFF);
		Placed r = placed(f, "delivered", null, false, 0, new Line(10000, 1, 0));
		UUID ret = RefundFixture.returnRow(f, r.orderId(), "requested", null, null, null, r.items().get(0), 1);
		diffPayment(f, d.returnId(), "pending", DIFF);
		diffPayment(f, e.returnId(), "pending", DIFF);
		pgSays(d, PgState.APPROVED);
		for (String action : List.of("payment/recheck", "paid-directly", "waive-difference")) {
			for (String p : List.of(path(d.placed(), e.returnId(), action), path(r, ret, action), path(d.placed(), UUID.randomUUID(), action),
					ADMIN + GHOST + "/exchanges/" + d.returnId() + "/" + action)) {
				expect(operator.post(p, reason(WHY)), 404, NOT_FOUND);
			}
		}
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
		assertThat(untouched(d)).isEqualTo("exchange_payment_pending|pending|0");
		assertThat(untouched(e)).isEqualTo("exchange_payment_pending|pending|0");
		assertThat(one("SELECT status FROM orders WHERE id = ?", r.orderId())).isEqualTo("return_requested");
		for (Placed p : List.of(d.placed(), e.placed(), r)) {
			ledgerHolds(f, p.orderId());
		}
	}

	/**
	 * Review Focus 5(PX-11·RX-2): 차액 결제를 승인한 주문의 반품 환불은 주문결제에서만 나간다 — 환불 행·PG 취소 모두 주문결제, 차액 결제의
	 * refunded_amount 는 0.
	 */
	@Test
	void P3H2_RX2_차액_결제_승인_뒤_반품_정산은_주문결제에서만() throws Exception {
		Member m = member();
		DiffPending d = diffPending(f, m.id(), DIFF);
		Placed p = d.placed();
		assertThat(ExchangePayApiTest.confirm(m.http(), d.returnId(), "tpay-FAKE-rx" + SEQ.incrementAndGet(), "2000").statusCode()).isEqualTo(200);
		f.sql("UPDATE returns SET status = 'settled', updated_at = now() WHERE id = ?", d.returnId());
		f.sql("UPDATE orders SET status = 'delivered', delivered_at = now() WHERE id = ?", p.orderId());
		// 차액 승인 뒤에 올린다 — 가짜 조회는 올린 키만 안다
		RefundSendApiTest.pg(p);
		UUID item = p.items().get(0);
		UUID ret = UUID.fromString(json(ReturnRequestApiTest.ask(m.http(), p, "사이즈가 맞지 않음", item, 1), 201).get("return_id").asString());
		json(ReturnSettleApiTest.collect(operator, p, ret, "seller"), 200);
		JsonNode refund = json(ReturnSettleApiTest.settle(operator, p, ret), 200).get("refund");
		assertThat(one("SELECT payment_id FROM refunds WHERE id = ?::uuid", refund.get("id").asString())).isEqualTo(p.paymentId().toString());
		assertThat(FakeGateway.CANCEL_ARGS).isNotEmpty().allSatisfy(c -> assertThat(c.getFirst()).isEqualTo(p.paymentKey()));
		assertThat(one("SELECT status || '|' || refunded_amount FROM payments WHERE return_id = ?", d.returnId())).isEqualTo("approved|0");
		assertThat(one("SELECT refunded_amount FROM payments WHERE id = ?", p.paymentId())).isEqualTo(Long.toString(refund.get("amount").asLong()));
		ledgerHolds(f, p.orderId());
	}

	// ── P3H3-6 양수 교환 뒤 교환 단위 반품(3-H3 스펙 3.4 P·W, 계획 해석 3) ─────────────────────────

	/** 5,000 × 2 배송완료 주문(가짜 PG)에 1개 +3,000 교환(settled)을 SQL 로. 교환 id. */
	static UUID plusExchanged(Placed p) throws SQLException {
		UUID item = p.items().get(0);
		UUID x = RefundFixture.exchangeRow(f, p.orderId(), "settled", item, 1, variant(f, item, 3000, 5), 3000);
		RefundSendApiTest.pg(p);
		return x;
	}

	/** 교환 단위 1개를 반품(e 1)·수거 확인(판매자 귀책)·정산하고 환불 칸. */
	static JsonNode unitReturned(Member m, Placed p) throws Exception {
		UUID ret = ReturnRequestApiTest.created(ReturnRequestApiTest.askSplit(m.http(), p, "사이즈가 맞지 않음", p.items().get(0), 1, 1));
		json(ReturnSettleApiTest.collect(operator, p, ret, "seller"), 200);
		return json(ReturnSettleApiTest.settle(operator, p, ret), 200).get("refund");
	}

	@Test
	void P3H3_6_차액_결제_승인_뒤_교환_1개_반품은_5000_주문결제에서만() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(5000, 2, 0));
		UUID x = plusExchanged(p);
		diffPayment(f, x, "approved", 3000);
		JsonNode refund = unitReturned(m, p);
		assertThat(refund.get("amount").asLong()).isEqualTo(5000);
		assertThat(one("SELECT payment_id FROM refunds WHERE id = ?::uuid", refund.get("id").asString())).isEqualTo(p.paymentId().toString());
		assertThat(FakeGateway.CANCEL_ARGS).isNotEmpty().allSatisfy(c -> assertThat(c.getFirst()).isEqualTo(p.paymentKey()));
		assertThat(one("SELECT status || '|' || refunded_amount FROM payments WHERE return_id = ?", x)).isEqualTo("approved|0");
		ledgerHolds(f, p.orderId());
	}

	/** 면제(ece0dfc)와 같은 장부 — 차액 결제·교환 차액 환불 행이 없다. */
	@Test
	void P3H3_6_차액_면제_뒤_교환_1개_반품은_5000() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(5000, 2, 0));
		plusExchanged(p);
		assertThat(unitReturned(m, p).get("amount").asLong()).isEqualTo(5000);
		assertThat(one("SELECT (SELECT count(*) FROM payments WHERE order_id = ? AND kind = 'exchange_diff') || '|' "
				+ "|| (SELECT count(*) FROM refunds WHERE order_id = ? AND kind = 'exchange')", p.orderId(), p.orderId())).isEqualTo("0|0");
		ledgerHolds(f, p.orderId());
	}

	/** P3H2-14(b): CSRF 없으면 403·상태 그대로. 같은 요청에 CSRF 를 실으면 된다(양성 대조). */
	@Test
	void P3H2_14_다시_확인_직접_받음은_CSRF_없으면_403_상태_그대로() throws Exception {
		DiffPending d = diffPending(f, null, DIFF);
		diffPayment(f, d.returnId(), "pending", DIFF);
		pgSays(d, PgState.APPROVED);
		assertThat(operator.postRaw(path(d.placed(), d.returnId(), "payment/recheck"), "").statusCode()).isEqualTo(403);
		DiffPending e = diffPending(f, null, DIFF);
		assertThat(operator.postRaw(path(e.placed(), e.returnId(), "paid-directly"), reason(WHY)).statusCode()).isEqualTo(403);
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
		assertThat(untouched(d)).isEqualTo("exchange_payment_pending|pending|0");
		assertThat(untouched(e)).isEqualTo("exchange_payment_pending||0");
		assertThat(json(recheck(operator, d), 200).get("result").asString()).isEqualTo("paid");
		assertThat(direct(operator, e, WHY).statusCode()).isEqualTo(204);
		for (DiffPending x : List.of(d, e)) {
			ledgerHolds(f, x.placed().orderId());
		}
	}
}
