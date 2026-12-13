package dev.ondolithj.commerce.payment;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import dev.ondolithj.commerce.payment.PaymentGateway.PgState;
import fixture.payment.FakeGateway;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 장부(3-E 스펙 2.3·2.7, P3E-5). 웹훅 대신 settle 을 바로 부른다 — 같은 문장이다(스펙 10절). DB 상태를 단언한다. 두 만료의 1분 타이머는 기동 뒤
 * 멈춘다(sweep 자체는 그대로 돈다). 경쟁은 원시 연결의 잠금과 pg_locks 로 차례를 정하고 원시 연결 쪽 예외를 삼키지 않는다. 이 패키지의 시험
 * 클래스에는 스프링 애너테이션을 달지 않는다.
 */
class PaymentLedgerTest {

	static final String ALPHABET = "34679ACDEFGHJKMNPQRTUVWXY";

	static final SecureRandom RANDOM = new SecureRandom();

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper JSON = JsonMapper.builder().build();

	static final BiConsumer<String, String> NONE = (pg, outcome) -> {
	};

	static AuthFixture f;

	static PaymentLedger ledger;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		ledger = f.ctx.getBean(PaymentLedger.class);
		f.ctx.getBean(PaymentExpiry.class).destroy();
		f.ctx.getBean(DepositExpiry.class).destroy();
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@BeforeEach
	void configured() throws SQLException {
		FakeGateway.reset();
		FakeGateway.configure(f);
	}

	@AfterEach
	void clear() throws SQLException {
		f.sql("TRUNCATE orders, order_items, order_agreements, payments, carts, products, categories CASCADE");
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	record Order(UUID id, String no, long total) {
	}

	record Pay(UUID id, String key) {
	}

	/** 재고 stock 인 공개 상품의 {} 조합. */
	static UUID variant(int stock) throws SQLException {
		UUID p = ProductsApiTest.product(f, "p3e-l" + SEQ.incrementAndGet(), 1000, true);
		f.sql("UPDATE product_variants SET stock = ? WHERE product_id = ?", stock, p);
		return UUID.fromString(one("SELECT id FROM product_variants WHERE product_id = ?", p));
	}

	/** SQL 로 주문과 품목 하나(조합·수량). created_at 은 지금 − age. */
	static Order order(String status, String age, UUID variant, int quantity) throws SQLException {
		StringBuilder no = new StringBuilder("20261212-");
		for (int i = 0; i < 10; i++) {
			no.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
		}
		int total = 1000 * quantity;
		UUID id = UUID.fromString(one("INSERT INTO orders (order_no, status, subtotal_amount, discount_amount, shipping_fee, total_amount, "
				+ "orderer_email, orderer_phone, receiver_name, receiver_phone, postcode, address1, created_at) VALUES "
				+ "(?, ?, ?, 0, 0, ?, 'p3e-order@ondolith.test', '01000000000', '시험 손님', '01000000000', '01234', '시험시 시험로 1', "
				+ "clock_timestamp() - ?::interval) RETURNING id", no.toString(), status, total, total, age));
		f.sql("INSERT INTO order_items (order_id, product_id, variant_id, product_name, option_label, unit_price, quantity, discount_amount) "
				+ "SELECT ?, product_id, id, '시험 상품', '', 1000, ?, 0 FROM product_variants WHERE id = ?", id, quantity, variant);
		return new Order(id, no.toString(), total);
	}

	/** 그 주문의 pending 주문결제(created_at 은 지금 − age, 금액은 주문 합계). */
	static Pay payment(Order o, String age) throws SQLException {
		String key = "tpay-FAKE-l" + SEQ.incrementAndGet();
		UUID id = UUID.fromString(one("INSERT INTO payments (order_id, kind, status, pg, payment_key, amount, created_at) VALUES "
				+ "(?, 'order', 'pending', 'toss', ?, ?, clock_timestamp() - ?::interval) RETURNING id", o.id(), key, (int) o.total(), age));
		return new Pay(id, key);
	}

	static String status(Order o) throws SQLException {
		return one("SELECT status FROM orders WHERE id = ?", o.id());
	}

	static String payStatus(Pay p) throws SQLException {
		return one("SELECT status FROM payments WHERE id = ?", p.id());
	}

	static int stock(UUID variant) throws SQLException {
		return Integer.parseInt(one("SELECT stock FROM product_variants WHERE id = ?", variant));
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

	/** 3-D 승인 트랜잭션 2 를 흉내낸 원시 연결이 주문을 쥐고 paid 로 바꾼 뒤 settle 이 기다렸다가 쓰지 않는다. 쓴 시각이 원시 연결의 것 그대로다. */
	@Test
	@Timeout(60)
	void P3E_5_원시_연결이_주문을_쥐고_paid_로_바꾸면_settle_은_기다린_뒤_unchanged_이고_전이는_한_번() throws Exception {
		UUID v = variant(10);
		Order o = order("payment_pending", "1 minute", v, 2);
		Pay p = payment(o, "1 minute");
		FakeGateway.onLookup = k -> FakeGateway.done(k, o.no(), o.total(), PgState.APPROVED);
		CompletableFuture<PaymentLedger.Settled> s;
		try (Connection h = hold()) {
			run(h, "SELECT 1 FROM orders WHERE id = ? FOR NO KEY UPDATE", o.id());
			run(h, "UPDATE payments SET status = 'approved', approved_at = now(), updated_at = now() WHERE id = ?", p.id());
			run(h, "UPDATE orders SET status = 'paid', updated_at = now() WHERE id = ?", o.id());
			s = CompletableFuture.supplyAsync(() -> ledger.settle(p.id(), false, NONE));
			f.awaitLockWaiters(1);
			h.commit();
		}
		assertThat(s.get(30, TimeUnit.SECONDS).outcome()).isEqualTo("unchanged");
		assertThat(List.of(status(o), payStatus(p))).containsExactly("paid", "approved");
		assertThat(one("SELECT o.updated_at = p.approved_at AND p.updated_at = p.approved_at FROM orders o JOIN payments p "
				+ "ON p.order_id = o.id WHERE p.id = ?", p.id())).isEqualTo("t");
		assertThat(FakeGateway.LOOKUPS.get()).isEqualTo(1);
	}

	/** 웹훅(settle false)과 반영(settle true)이 같은 실패를 함께 적는다 — 주문 행에서 줄을 서고 늦은 쪽은 unchanged, 재고는 한 번. */
	@Test
	@Timeout(60)
	void P3E_5_awaiting_deposit_에_ABORTED_를_웹훅과_반영이_함께_적어도_재고는_한_번() throws Exception {
		UUID v = variant(10);
		Order o = order("awaiting_deposit", "1 hour", v, 3);
		Pay p = payment(o, "1 hour");
		FakeGateway.onLookup = k -> FakeGateway.done(k, o.no(), o.total(), PgState.FAILED);
		List<String> logged = new CopyOnWriteArrayList<>();
		CompletableFuture<PaymentLedger.Settled> web;
		CompletableFuture<PaymentLedger.Settled> admin;
		try (Connection h = hold()) {
			run(h, "SELECT 1 FROM orders WHERE id = ? FOR NO KEY UPDATE", o.id());
			web = CompletableFuture.supplyAsync(() -> ledger.settle(p.id(), false, NONE));
			admin = CompletableFuture.supplyAsync(() -> ledger.settle(p.id(), true, (pg, out) -> logged.add(pg + " → " + out)));
			f.awaitLockWaiters(2);
			h.commit();
		}
		String byAdmin = admin.get(30, TimeUnit.SECONDS).outcome();
		assertThat(List.of(web.get(30, TimeUnit.SECONDS).outcome(), byAdmin)).containsExactlyInAnyOrder("failed", "unchanged");
		assertThat(List.of(status(o), payStatus(p))).containsExactly("payment_failed", "failed");
		assertThat(stock(v)).isEqualTo(13);
		// 반영의 콜백은 반영이 쓴 때만 — 진 쪽은 부르지 않는다
		assertThat(logged).isEqualTo(byAdmin.equals("failed") ? List.of("ABORTED → failed") : List.of());
	}

	@Test
	void P3E_5_settle_이_failed_로_내린_뒤_결제대기_만료가_재고를_한_번_푼다() throws Exception {
		UUID v = variant(10);
		Order o = order("payment_pending", "11 minutes", v, 2);
		Pay p = payment(o, "11 minutes");
		FakeGateway.onLookup = k -> FakeGateway.done(k, o.no(), o.total(), PgState.FAILED);
		assertThat(ledger.settle(p.id(), false, NONE).outcome()).isEqualTo("failed");
		// payment_pending 은 결제만 내린다 — 재고는 결제대기 만료가 다음 회차에 푼다
		assertThat(List.of(status(o), payStatus(p))).containsExactly("payment_pending", "failed");
		assertThat(stock(v)).isEqualTo(10);
		assertThat(JSON.readTree(one("SELECT raw_response::text FROM payments WHERE id = ?", p.id())).get("status").asString())
			.isEqualTo("ABORTED");
		PaymentExpiry expiry = f.ctx.getBean(PaymentExpiry.class);
		expiry.sweep();
		expiry.sweep();
		assertThat(status(o)).isEqualTo("payment_failed");
		assertThat(stock(v)).isEqualTo(12);
	}

	/** 2.8 #24: 승인 선점이 커밋된 뒤 confirm 을 붙잡은 동안 settle 이 paid 로 적는다. 놓으면 3-D record 는 잠근 주문이 paid 라 쓰지 않고 200 paid. */
	@Test
	@Timeout(60)
	@ExtendWith(OutputCaptureExtension.class)
	void P3E_5_settle_먼저_paid_뒤_승인_요청은_200_paid_confirm_1회(CapturedOutput out) throws Exception {
		String email = "p3e-l" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email);
		TestHttp http = f.loginAs(email);
		UUID v = variant(5);
		assertThat(http.post("/api/shop/cart/items", "{\"variant_id\":\"" + v + "\",\"quantity\":1}").statusCode()).isEqualTo(204);
		HttpResponse<String> made = http.post("/api/shop/orders", "{\"orderer_email\":\"p3e-guest@ondolith.test\","
				+ "\"orderer_phone\":\"010-0000-0000\",\"receiver_name\":\"시험 손님\",\"receiver_phone\":\"010-0000-0000\","
				+ "\"postcode\":\"01234\",\"address1\":\"시험시 시험로 1\"}");
		assertThat(made.statusCode()).as(made.body()).isEqualTo(201);
		JsonNode c = JSON.readTree(made.body());
		Order o = new Order(UUID.fromString(c.get("id").asString()), c.get("order_no").asString(), c.get("total_amount").asLong());
		String k = "tpay-FAKE-l" + SEQ.incrementAndGet();
		FakeGateway.onLookup = key -> FakeGateway.done(key, o.no(), o.total(), PgState.APPROVED);
		FakeGateway.hold = new CountDownLatch(1);
		CompletableFuture<HttpResponse<String>> confirm;
		String written;
		try {
			confirm = http.postAsync("/api/shop/payments/confirm",
					"{\"order_no\":\"" + o.no() + "\",\"payment_key\":\"" + k + "\",\"amount\":\"" + o.total() + "\"}", Duration.ofSeconds(40));
			assertThat(FakeGateway.ENTERED.await(10, TimeUnit.SECONDS)).isTrue();
			UUID pay = UUID.fromString(one("SELECT id FROM payments WHERE order_id = ?", o.id()));
			assertThat(ledger.settle(pay, false, NONE).outcome()).isEqualTo("paid");
			written = one("SELECT o.updated_at || '|' || p.approved_at FROM orders o JOIN payments p ON p.order_id = o.id WHERE p.id = ?", pay);
		}
		finally {
			FakeGateway.hold.countDown();
		}
		HttpResponse<String> r = confirm.get(30, TimeUnit.SECONDS);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		assertThat(JSON.readTree(r.body()).get("status").asString()).isEqualTo("paid");
		assertThat(FakeGateway.CONFIRMS.get()).isEqualTo(1);
		assertThat(one("SELECT count(*) FROM payments WHERE order_id = ? AND status = 'approved'", o.id())).isEqualTo("1");
		assertThat(one("SELECT o.updated_at || '|' || p.approved_at FROM orders o JOIN payments p ON p.order_id = o.id WHERE o.id = ?",
				o.id())).isEqualTo(written);
		assertThat(out.getAll().lines().filter(l -> l.contains(" ERROR ")).toList()).isEmpty();
	}

	@Test
	void P3E_5_WAITING_은_payment_pending_을_awaiting_deposit_으로_secret_을_남기고_이미_awaiting_이면_unchanged() throws Exception {
		UUID v = variant(10);
		Order o = order("payment_pending", "1 minute", v, 1);
		Pay p = payment(o, "1 minute");
		FakeGateway.onLookup = k -> FakeGateway.done(k, o.no(), o.total(), PgState.WAITING);
		assertThat(ledger.settle(p.id(), false, NONE).outcome()).isEqualTo("awaiting_deposit");
		assertThat(List.of(status(o), payStatus(p))).containsExactly("awaiting_deposit", "pending");
		assertThat(one("SELECT secret FROM payments WHERE id = ?", p.id())).isEqualTo("fake-secret-0001");
		JsonNode raw = JSON.readTree(one("SELECT raw_response::text FROM payments WHERE id = ?", p.id()));
		assertThat(raw.get("status").asString()).isEqualTo("WAITING_FOR_DEPOSIT");
		assertThat(raw.get("secret").asString()).isEqualTo(PaymentController.MASKED);
		assertThat(raw.get("card").get("number").asString()).isEqualTo(PaymentController.MASKED);
		String touched = one("SELECT updated_at FROM payments WHERE id = ?", p.id());
		assertThat(ledger.settle(p.id(), true, NONE).outcome()).isEqualTo("unchanged");
		assertThat(List.of(status(o), payStatus(p))).containsExactly("awaiting_deposit", "pending");
		assertThat(one("SELECT updated_at FROM payments WHERE id = ?", p.id())).isEqualTo(touched);
		assertThat(stock(v)).isEqualTo(10);
	}

	/** 입금 확인 — 출발 상태는 잠근 주문의 상태다(3-D record 의 payment_pending 고정을 베끼지 않는다). */
	@Test
	void P3E_5_awaiting_deposit_에_DONE_이면_paid_로_옮긴다() throws Exception {
		UUID v = variant(10);
		Order o = order("awaiting_deposit", "1 hour", v, 1);
		Pay p = payment(o, "1 hour");
		FakeGateway.onLookup = k -> FakeGateway.done(k, o.no(), o.total(), PgState.APPROVED);
		assertThat(ledger.settle(p.id(), false, NONE).outcome()).isEqualTo("paid");
		assertThat(List.of(status(o), payStatus(p))).containsExactly("paid", "approved");
		assertThat(stock(v)).isEqualTo(10);
	}

	@Test
	void P3E_5_byAdmin_의_전액_취소는_failed_이고_awaiting_deposit_이면_재고까지_웹훅은_unknown() throws Exception {
		UUID v = variant(10);
		Order pending = order("payment_pending", "1 minute", v, 1);
		Pay a = payment(pending, "1 minute");
		Order waiting = order("awaiting_deposit", "1 hour", v, 2);
		Pay b = payment(waiting, "1 hour");
		FakeGateway.onLookup = k -> k.equals(a.key()) ? FakeGateway.done(k, pending.no(), pending.total(), PgState.CANCELLED)
				: FakeGateway.done(k, waiting.no(), waiting.total(), PgState.CANCELLED);
		assertThat(ledger.settle(a.id(), false, NONE).outcome()).isEqualTo("unknown");
		assertThat(ledger.settle(b.id(), false, NONE).outcome()).isEqualTo("unknown");
		assertThat(List.of(payStatus(a), payStatus(b), status(pending), status(waiting))).containsExactly("pending", "pending",
				"payment_pending", "awaiting_deposit");
		List<String> logged = new CopyOnWriteArrayList<>();
		assertThat(ledger.settle(a.id(), true, (pg, out) -> logged.add(pg + " → " + out)).outcome()).isEqualTo("failed");
		assertThat(ledger.settle(b.id(), true, (pg, out) -> logged.add(pg + " → " + out)).outcome()).isEqualTo("failed");
		assertThat(List.of(payStatus(a), payStatus(b), status(pending), status(waiting))).containsExactly("failed", "failed",
				"payment_pending", "payment_failed");
		assertThat(stock(v)).isEqualTo(12);
		assertThat(logged).containsExactly("CANCELED → failed", "CANCELED → failed");
	}

	@Test
	void P3E_5_부분_취소와_WAITING_더하기_만료_칸은_어느_쪽도_적지_않는다() throws Exception {
		UUID v = variant(10);
		Order partial = order("payment_pending", "1 minute", v, 1);
		Pay a = payment(partial, "1 minute");
		Order expired = order("awaiting_deposit", "2 days", v, 2);
		Pay b = payment(expired, "2 days");
		FakeGateway.onLookup = k -> k.equals(a.key())
				? FakeGateway.done(k, partial.no(), partial.total(), PgState.PENDING, "PARTIAL_CANCELED", false)
				: FakeGateway.done(k, expired.no(), expired.total(), PgState.WAITING, "WAITING_FOR_DEPOSIT", true);
		for (boolean byAdmin : List.of(false, true)) {
			assertThat(ledger.settle(a.id(), byAdmin, NONE).outcome()).isEqualTo("unknown");
			assertThat(ledger.settle(b.id(), byAdmin, NONE).outcome()).isEqualTo("unchanged");
		}
		assertThat(List.of(payStatus(a), payStatus(b), status(partial), status(expired))).containsExactly("pending", "pending",
				"payment_pending", "awaiting_deposit");
		assertThat(one("SELECT count(*) FROM payments WHERE raw_response IS NOT NULL")).isEqualTo("0");
		assertThat(stock(v)).isEqualTo(10);
	}

	@Test
	void P3E_5_기록_DB_오류는_error_이고_되돌린다() throws Exception {
		UUID v = variant(10);
		Order o = order("awaiting_deposit", "1 hour", v, 2);
		Pay p = payment(o, "1 hour");
		FakeGateway.onLookup = k -> FakeGateway.done(k, o.no(), o.total(), PgState.FAILED);
		f.sql("CREATE FUNCTION p3e_ledger_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'p3e'; END $$");
		List<String> logged = new CopyOnWriteArrayList<>();
		try {
			f.sql("CREATE TRIGGER p3e_ledger_fail BEFORE UPDATE ON payments FOR EACH ROW WHEN (NEW.status = 'failed') "
					+ "EXECUTE FUNCTION p3e_ledger_fail()");
			assertThat(ledger.settle(p.id(), true, (pg, out) -> logged.add(out)).outcome()).isEqualTo("error");
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS p3e_ledger_fail ON payments");
			f.sql("DROP FUNCTION IF EXISTS p3e_ledger_fail()");
		}
		assertThat(List.of(status(o), payStatus(p))).containsExactly("awaiting_deposit", "pending");
		assertThat(stock(v)).isEqualTo(10);
		assertThat(logged).isEmpty();
	}
}
