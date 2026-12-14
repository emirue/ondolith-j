package dev.ondolithj.commerce.order;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import dev.ondolithj.commerce.payment.RefundFixture;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * 자동 구매확정(3-F 스펙 PF-16·17, 2.7 #4·5, P3F-11). sweep() 을 바로 부르고 DB 상태를 단언한다. 1분 주기 타이머는 기동 뒤 멈춘다 — 회차가 시험과
 * 겹쳐 WARN 줄 수·상태가 흔들리지 않게(PaymentExpiryTest 꼴). 경계는 DB 시계 기준 ±1분이고, 경쟁은 원시 연결의 잠금과 pg_locks 로 차례를 정한다.
 * 이 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다.
 */
@ExtendWith(OutputCaptureExtension.class)
class AutoConfirmTest {

	static final String ALPHABET = "34679ACDEFGHJKMNPQRTUVWXY";

	static final String SKIPPED = "자동 구매확정 건너뜀: 설정 값이 올바르지 않습니다";

	static final String FAILED = "자동 구매확정 실패";

	static final AtomicInteger SEQ = new AtomicInteger();

	static AuthFixture f;

	static AutoConfirm auto;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		auto = f.ctx.getBean(AutoConfirm.class);
		auto.destroy();
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@AfterEach
	void clear() throws SQLException {
		f.sql("TRUNCATE orders CASCADE");
		f.sql("DELETE FROM settings WHERE key = 'order.auto_confirm_days' OR key LIKE 'order.return_%'");
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	record Row(UUID id, String no) {
	}

	/** 배송완료 주문. ago 는 delivered_at 을 now() 에서 뺄 interval 글자(null 이면 delivered_at 이 NULL). */
	static Row delivered(String ago) throws SQLException {
		StringBuilder no = new StringBuilder("20261213-P3F");
		long n = SEQ.incrementAndGet();
		for (int i = 0; i < 7; i++) {
			no.append(ALPHABET.charAt((int) (n % 25)));
			n /= 25;
		}
		UUID id = UUID.fromString(one("INSERT INTO orders (order_no, status, subtotal_amount, discount_amount, shipping_fee, total_amount, "
				+ "orderer_email, orderer_phone, receiver_name, receiver_phone, postcode, address1, delivered_at) VALUES (?, 'delivered', "
				+ "1000, 0, 0, 1000, 'p3f-auto@ondolith.test', '01000000000', '시험 손님', '01000000000', '01234', '시험시 시험로 1', "
				+ "now() - ?::interval) RETURNING id", no.toString(), ago));
		return new Row(id, no.toString());
	}

	static String status(Row r) throws SQLException {
		return one("SELECT status FROM orders WHERE id = ?", r.id());
	}

	static void days(String value) throws SQLException {
		f.sql("INSERT INTO settings (key, value) VALUES ('order.auto_confirm_days', ?) ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value",
				value);
	}

	static List<String> lines(CapturedOutput out, String text) {
		return out.getAll().lines().filter(l -> l.contains(text)).toList();
	}

	static Connection hold(Row r) throws SQLException {
		Connection c = f.db();
		c.createStatement().execute("SET lock_timeout = '20s'");
		c.setAutoCommit(false);
		run(c, "SELECT 1 FROM orders WHERE id = ? FOR NO KEY UPDATE", r.id());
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

	@Test
	void P3F_11_설정이_없으면_8일_경계는_DB_시계_앞뒤_1분() throws Exception {
		Row past = delivered("8 days 1 minute");
		Row before = delivered("8 days -1 minute");
		auto.sweep();
		assertThat(List.of(status(past), status(before))).containsExactly("confirmed", "delivered");
		// 구매확정은 배송완료 시각을 건드리지 않는다
		assertThat(one("SELECT '' || (delivered_at < now() - interval '8 days') FROM orders WHERE id = ?", past.id())).isEqualTo("true");
	}

	/** 배송완료 시각은 A-506 이 적는다(PF-14) — 그 시각을 9일 앞으로 당기면 확정된다(V14: 시각이 없으면 고르지 않는다). */
	@Test
	void P3F_11_A506_으로_배송완료한_주문은_그_시각부터_센다() throws Exception {
		f.user("p3f-auto-op@ondolith.test", "operator");
		TestHttp operator = f.loginAs("p3f-auto-op@ondolith.test");
		Row r = delivered(null);
		f.sql("UPDATE orders SET status = 'in_transit' WHERE id = ?", r.id());
		assertThat(operator.post("/api/admin/shop/orders/" + r.no() + "/transition", "{\"from\":\"in_transit\",\"to\":\"delivered\"}")
			.statusCode()).isEqualTo(204);
		f.sql("UPDATE orders SET delivered_at = delivered_at - interval '9 days' WHERE id = ?", r.id());
		auto.sweep();
		assertThat(status(r)).isEqualTo("confirmed");
	}

	@Test
	void P3F_11_설정_9_면_8일_반은_그대로_9일_넘으면_확정() throws Exception {
		days("9");
		Row half = delivered("8 days 12 hours");
		Row past = delivered("9 days 1 minute");
		auto.sweep();
		assertThat(List.of(status(half), status(past))).containsExactly("delivered", "confirmed");
	}

	@Test
	void P3F_11_깨진_설정이면_회차를_통째로_건너뛰고_WARN_한_줄(CapturedOutput out) throws Exception {
		Row past = delivered("100 days");
		for (String broken : List.of("x", "7")) {
			days(broken);
			int before = lines(out, SKIPPED).size();
			auto.sweep();
			assertThat(status(past)).as(broken).isEqualTo("delivered");
			assertThat(lines(out, SKIPPED).subList(before, lines(out, SKIPPED).size())).as(broken).singleElement().asString()
				.contains("WARN");
		}
		days("8");
		auto.sweep();
		assertThat(status(past)).isEqualTo("confirmed");
	}

	/**
	 * 3-H2b P3H2-7(⑤): 차액결제대기 주문은 배송완료 시각이 100일 전이어도 자동 확정이 고르지 않는다 — 원문은 자동 취소를 금한다(19:1588). 주문·재고
	 * 그대로.
	 */
	@Test
	void P3H2_7_차액결제대기_주문은_자동_확정이_건드리지_않는다() throws Exception {
		RefundFixture.DiffPending d = RefundFixture.diffPending(f, null, 2000);
		f.sql("UPDATE orders SET delivered_at = now() - interval '100 days', updated_at = now() - interval '100 days' WHERE id = ?",
				d.placed().orderId());
		String stock = "SELECT string_agg(stock::text, ',' ORDER BY id) FROM product_variants WHERE id IN (?, (SELECT variant_id FROM order_items "
				+ "WHERE id = ?))";
		String before = one(stock, d.variantId(), d.placed().items().get(0));
		auto.sweep();
		assertThat(one("SELECT status FROM orders WHERE id = ?", d.placed().orderId())).isEqualTo("exchange_payment_pending");
		assertThat(one("SELECT status FROM returns WHERE id = ?", d.returnId())).isEqualTo("collected");
		assertThat(one(stock, d.variantId(), d.placed().items().get(0))).isEqualTo(before).isEqualTo("10,10");
		RefundFixture.ledgerHolds(f, d.placed().orderId());
	}

	@Test
	void P3F_11_delivered_at_이_NULL_인_배송완료는_고르지_않는다() throws Exception {
		Row unknown = delivered(null);
		auto.sweep();
		assertThat(status(unknown)).isEqualTo("delivered");
	}

	/** 2.7 #5 — 고른 뒤 잠그기 전에 배송완료 시각이 바뀌면 잠금 술어(상태 + 시각)가 0행이다(V15). */
	@Test
	@Timeout(60)
	void P3F_11_원시_연결이_delivered_at_을_now_로_바꿔_두면_기다린_뒤_확정하지_않는다() throws Exception {
		Row r = delivered("10 days");
		CompletableFuture<Void> sweep;
		try (Connection h = hold(r)) {
			sweep = CompletableFuture.runAsync(auto::sweep);
			f.awaitLockWaiters(1);
			run(h, "UPDATE orders SET delivered_at = now() WHERE id = ?", r.id());
			h.commit();
		}
		sweep.get(30, TimeUnit.SECONDS);
		assertThat(status(r)).isEqualTo("delivered");
	}

	/** 2.7 #4 — 손님 확정이 먼저 커밋하면 자동 확정은 0행이고 예외·WARN 이 없다. */
	@Test
	@Timeout(60)
	void P3F_11_원시_연결이_confirmed_로_바꿔_두면_0행이고_WARN_없음(CapturedOutput out) throws Exception {
		Row r = delivered("10 days");
		CompletableFuture<Void> sweep;
		try (Connection h = hold(r)) {
			sweep = CompletableFuture.runAsync(auto::sweep);
			f.awaitLockWaiters(1);
			run(h, "UPDATE orders SET status = 'confirmed', updated_at = now() WHERE id = ?", r.id());
			h.commit();
		}
		sweep.get(30, TimeUnit.SECONDS);
		assertThat(status(r)).isEqualTo("confirmed");
		assertThat(lines(out, FAILED)).isEmpty();
	}

	@Test
	void P3F_11_한_주문의_예외는_삼키고_나머지는_확정하며_WARN_한_줄(CapturedOutput out) throws Exception {
		Row bad = delivered("10 days");
		Row a = delivered("11 days");
		Row b = delivered("9 days");
		f.sql("CREATE FUNCTION p3f_auto_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'p3f'; END $$");
		try {
			f.sql("CREATE TRIGGER p3f_auto_fail BEFORE UPDATE ON orders FOR EACH ROW WHEN (OLD.order_no = '" + bad.no() + "') "
					+ "EXECUTE FUNCTION p3f_auto_fail()");
			auto.sweep();
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS p3f_auto_fail ON orders");
			f.sql("DROP FUNCTION IF EXISTS p3f_auto_fail()");
		}
		assertThat(List.of(status(bad), status(a), status(b))).containsExactly("delivered", "confirmed", "confirmed");
		// 클래스 이름만 — 주문 id·번호를 싣지 않는다
		assertThat(lines(out, FAILED)).singleElement().asString().contains("WARN").doesNotContain(bad.no()).doesNotContain(bad.id().toString());
	}

	@Test
	void P3F_11_101건은_한_회차에_100_다음_회차에_1() throws Exception {
		List<Row> rows = new ArrayList<>();
		for (int i = 0; i < 101; i++) {
			rows.add(delivered((20 + i) + " days"));
		}
		auto.sweep();
		assertThat(one("SELECT count(*) FROM orders WHERE status = 'confirmed'")).isEqualTo("100");
		// delivered_at 차례 — 가장 최근(20일 전)이 남는다
		assertThat(status(rows.get(0))).isEqualTo("delivered");
		auto.sweep();
		assertThat(one("SELECT count(*) FROM orders WHERE status = 'confirmed'")).isEqualTo("101");
	}

	/** 3-H PH-15(검토 M-3): 자동 확정 일수가 반품 기간 이하면(SQL 로만 생긴다) 회차를 통째로 건너뛴다 — 깨진 설정과 같은 WARN 한 줄. */
	@Test
	void P3H_12_자동_확정이_반품_기간_이하면_회차를_건너뛰고_WARN(CapturedOutput out) throws Exception {
		Row past = delivered("100 days");
		days("5");
		f.sql("INSERT INTO settings (key, value) VALUES ('order.return_days', '7')");
		int before = lines(out, SKIPPED).size();
		auto.sweep();
		assertThat(status(past)).isEqualTo("delivered");
		assertThat(lines(out, SKIPPED).subList(before, lines(out, SKIPPED).size())).singleElement().asString().contains("WARN");
		f.sql("UPDATE settings SET value = '4' WHERE key = 'order.return_days'");
		auto.sweep();
		assertThat(status(past)).isEqualTo("confirmed");
	}

	// ── P3G-18 열린 환불(3-G Ruling 1) ─────────────────────────────────────────────────

	/** 그 주문의 승인 결제(1000). */
	static UUID pay(Row r) throws SQLException {
		return UUID.fromString(one("INSERT INTO payments (order_id, kind, status, pg, payment_key, amount, approved_at) VALUES "
				+ "(?, 'order', 'approved', 'toss', ?, 1000, now()) RETURNING id", r.id(), "tpay-FAKE-a" + SEQ.incrementAndGet()));
	}

	@Test
	void P3G_18_열린_환불이_있으면_sweep_이_건너뛴다() throws Exception {
		Row requested = delivered("10 days");
		Row sent = delivered("10 days");
		Row closed = delivered("10 days");
		Row plain = delivered("10 days");
		RefundFixture.refund(f, requested.id(), pay(requested), "requested", null, 500);
		RefundFixture.refund(f, sent.id(), pay(sent), "sent", null, 500);
		UUID p = pay(closed);
		RefundFixture.refund(f, closed.id(), p, "done", "pg", 300);
		RefundFixture.refund(f, closed.id(), p, "rejected", null, 500);
		auto.sweep();
		assertThat(List.of(status(requested), status(sent), status(closed), status(plain))).containsExactly("delivered", "delivered",
				"confirmed", "confirmed");
	}

	/** 고른 뒤 잠그기 전에 환불 접수가 주문을 쥐고 행을 넣으면, 자동 확정은 기다린 뒤 그 행을 보고 건너뛴다. */
	@Test
	@Timeout(60)
	void P3G_18_환불_접수가_주문을_쥔_동안_sweep_은_기다린_뒤_건너뛴다() throws Exception {
		Row r = delivered("10 days");
		UUID p = pay(r);
		CompletableFuture<Void> sweep;
		try (Connection h = hold(r)) {
			run(h, "INSERT INTO refunds (order_id, payment_id, kind, requester, amount, request_key) VALUES (?, ?, 'cancel', 'customer', 500, "
					+ "gen_random_uuid()::text)", r.id(), p);
			run(h, "UPDATE payments SET refunded_amount = 500 WHERE id = ?", p);
			sweep = CompletableFuture.runAsync(auto::sweep);
			f.awaitLockWaiters(1);
			h.commit();
		}
		sweep.get(30, TimeUnit.SECONDS);
		assertThat(status(r)).isEqualTo("delivered");
	}

	// ── I-1 닫힌 지 얼마 안 된 반품(3-H1 최종 검토) ──────────────────────────────

	/** ago 만큼 전에 닫힌 반품. status 는 rejected·settled. */
	static UUID closedReturn(Row r, String status, String ago) throws SQLException {
		return UUID.fromString(one("INSERT INTO returns (order_id, status, reason, reject_reason, fault, fee_policy, fee_amount, updated_at) "
				+ "VALUES (?, ?, '시험', CASE WHEN ? = 'rejected' THEN '시험' END, CASE WHEN ? = 'settled' THEN 'seller' END, "
				+ "CASE WHEN ? = 'settled' THEN 'deduct' END, CASE WHEN ? = 'settled' THEN 0 END, now() - ?::interval) RETURNING id", r.id(),
				status, status, status, status, status, ago));
	}

	/** ago 만큼 전에 done 이 된 반품 환불. */
	static void returnRefund(Row r, UUID returnId, String ago) throws SQLException {
		f.sql("INSERT INTO refunds (order_id, payment_id, kind, status, requester, amount, request_key, done_via, done_at, return_id) "
				+ "VALUES (?, ?, 'return', 'done', 'admin', 500, gen_random_uuid()::text, 'direct', now() - ?::interval, ?)", r.id(), pay(r), ago,
				returnId);
	}

	/** 거부·정산 직후에 확정하면 반품 중에 막혔던 부분 환불을 접수할 틈이 없다. */
	@Test
	void I1_반품이_닫힌_지_하루_안이면_확정하지_않고_지나면_확정() throws Exception {
		Row rejectedNow = delivered("10 days");
		Row rejectedOld = delivered("10 days");
		Row settledNow = delivered("10 days");
		Row doneNow = delivered("10 days");
		Row doneOld = delivered("10 days");
		closedReturn(rejectedNow, "rejected", "23 hours 59 minutes");
		closedReturn(rejectedOld, "rejected", "1 day 1 minute");
		closedReturn(settledNow, "settled", "0 seconds");
		// 환불이 늦게 끝난 주문 — 정산은 이틀 전이다
		returnRefund(doneNow, closedReturn(doneNow, "settled", "2 days"), "0 seconds");
		returnRefund(doneOld, closedReturn(doneOld, "settled", "2 days"), "1 day 1 minute");
		auto.sweep();
		assertThat(List.of(status(rejectedNow), status(rejectedOld), status(settledNow), status(doneNow), status(doneOld)))
			.containsExactly("delivered", "confirmed", "delivered", "delivered", "confirmed");
	}

	/** 고른 뒤 잠그기 전에 거부가 커밋되면, 잠금 뒤의 새 문장이 그 반품을 본다. */
	@Test
	@Timeout(60)
	void I1_sweep_이_기다리는_동안_거부된_반품도_본다() throws Exception {
		Row r = delivered("10 days");
		CompletableFuture<Void> sweep;
		try (Connection h = hold(r)) {
			run(h, "INSERT INTO returns (order_id, status, reason, reject_reason) VALUES (?, 'rejected', '시험', '시험')", r.id());
			sweep = CompletableFuture.runAsync(auto::sweep);
			f.awaitLockWaiters(1);
			h.commit();
		}
		sweep.get(30, TimeUnit.SECONDS);
		assertThat(status(r)).isEqualTo("delivered");
	}
}
