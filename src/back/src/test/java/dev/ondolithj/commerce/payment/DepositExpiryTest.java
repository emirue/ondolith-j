package dev.ondolithj.commerce.payment;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import dev.ondolithj.commerce.payment.PaymentGateway.Outcome;
import dev.ondolithj.commerce.payment.PaymentGateway.PgState;
import fixture.payment.FakeGateway;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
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

/**
 * 입금 기한 만료(3-E 스펙 PE-14·15, 2.4, P3E-6). sweep() 을 바로 부르고 DB 상태를 단언한다. 두 만료의 1분 타이머는 기동 뒤 멈춘다. 날짜 멱등키는
 * 시계를 고정해 본다(자정 경계에 기대지 않는다). 경쟁은 원시 연결의 잠금과 pg_locks 로 차례를 정한다. 이 패키지의 시험 클래스에는 스프링
 * 애너테이션을 달지 않는다.
 */
class DepositExpiryTest {

	static final String ALPHABET = "34679ACDEFGHJKMNPQRTUVWXY";

	static final SecureRandom RANDOM = new SecureRandom();

	static final AtomicInteger SEQ = new AtomicInteger();

	/** 2026-12-12 12:00 서울. */
	static final Instant DAY = Instant.parse("2026-12-12T03:00:00Z");

	static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

	static final DateTimeFormatter DUE = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");

	static AuthFixture f;

	static DepositExpiry expiry;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		expiry = f.ctx.getBean(DepositExpiry.class);
		expiry.destroy();
		f.ctx.getBean(PaymentExpiry.class).destroy();
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@BeforeEach
	void configured() throws SQLException {
		FakeGateway.reset();
		FakeGateway.configure(f);
		expiry.clock = Clock.fixed(DAY, SEOUL);
	}

	@AfterEach
	void clear() throws SQLException {
		f.sql("TRUNCATE orders, order_items, order_agreements, payments, carts, products, categories CASCADE");
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	record Deposit(UUID order, String no, long total, UUID payment, String key) {
	}

	static UUID variant(int stock) throws SQLException {
		UUID p = ProductsApiTest.product(f, "p3e-d" + SEQ.incrementAndGet(), 1000, true);
		f.sql("UPDATE product_variants SET stock = ? WHERE product_id = ?", stock, p);
		return UUID.fromString(one("SELECT id FROM product_variants WHERE product_id = ?", p));
	}

	/**
	 * SQL 로 주문(상태 status, 품목은 조합·수량 짝)과 그 pending 결제. 결제의 created_at 은 지금 − age(고칠 수 없는 칸), updated_at(확인 시각)은 지금
	 * − touched, 원문은 raw(null 가능).
	 */
	static Deposit deposit(String status, String age, String touched, String raw, Object... variantQuantity) throws SQLException {
		StringBuilder no = new StringBuilder("20261212-");
		for (int i = 0; i < 10; i++) {
			no.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
		}
		// 품목이 없는 행도 결제 금액은 1 이상이다
		int total = variantQuantity.length == 0 ? 1000 : 0;
		for (int i = 1; i < variantQuantity.length; i += 2) {
			total += 1000 * (Integer) variantQuantity[i];
		}
		UUID id = UUID.fromString(one("INSERT INTO orders (order_no, status, subtotal_amount, discount_amount, shipping_fee, total_amount, "
				+ "orderer_email, orderer_phone, receiver_name, receiver_phone, postcode, address1, created_at) VALUES "
				+ "(?, ?, ?, 0, 0, ?, 'p3e-order@ondolith.test', '01000000000', '시험 손님', '01000000000', '01234', '시험시 시험로 1', "
				+ "clock_timestamp() - ?::interval - interval '1 minute') RETURNING id", no.toString(), status, total, total, age));
		for (int i = 0; i < variantQuantity.length; i += 2) {
			f.sql("INSERT INTO order_items (order_id, product_id, variant_id, product_name, option_label, unit_price, quantity, "
					+ "discount_amount) SELECT ?, product_id, id, '시험 상품', '', 1000, ?, 0 FROM product_variants WHERE id = ?", id,
					variantQuantity[i + 1], variantQuantity[i]);
		}
		String key = "tpay-FAKE-d" + SEQ.incrementAndGet();
		UUID pay = UUID.fromString(one("INSERT INTO payments (order_id, kind, status, pg, payment_key, amount, raw_response, created_at, "
				+ "updated_at) VALUES (?, 'order', 'pending', 'toss', ?, ?, ?::jsonb, clock_timestamp() - ?::interval, "
				+ "clock_timestamp() - ?::interval) RETURNING id", id, key, total, raw, age, touched));
		return new Deposit(id, no.toString(), total, pay, key);
	}

	/** 상한(24시간)이 지난 입금 대기. */
	static Deposit due(Object... variantQuantity) throws SQLException {
		return deposit("awaiting_deposit", "25 hours", "1 hour", null, variantQuantity);
	}

	static String dueRaw(String dueDate) {
		return "{\"status\":\"WAITING_FOR_DEPOSIT\",\"virtualAccount\":{\"dueDate\":" + dueDate + "}}";
	}

	static String in(long minutes) {
		return "\"" + DUE.format(OffsetDateTime.now(ZoneOffset.ofHours(9)).plusMinutes(minutes)) + "\"";
	}

	static Outcome.Done done(Deposit d, PgState state) {
		return FakeGateway.done(d.key(), d.no(), d.total(), state);
	}

	static Outcome.Done waiting(Deposit d, boolean expired) {
		return FakeGateway.done(d.key(), d.no(), d.total(), PgState.WAITING, "WAITING_FOR_DEPOSIT", expired);
	}

	/** 결제 키마다 조회 결과를 차례로 — 마지막 것은 되풀이한다. */
	static void lookups(Map<String, List<Outcome>> plan) {
		Map<String, Deque<Outcome>> q = new ConcurrentHashMap<>();
		plan.forEach((k, l) -> q.put(k, new ArrayDeque<>(l)));
		FakeGateway.onLookup = k -> {
			Deque<Outcome> d = q.get(k);
			return d.size() > 1 ? d.poll() : d.peek();
		};
	}

	static String status(Deposit d) throws SQLException {
		return one("SELECT status FROM orders WHERE id = ?", d.order());
	}

	static String payStatus(Deposit d) throws SQLException {
		return one("SELECT status FROM payments WHERE id = ?", d.payment());
	}

	static String touched(Deposit d) throws SQLException {
		return one("SELECT updated_at FROM payments WHERE id = ?", d.payment());
	}

	static int stock(UUID variant) throws SQLException {
		return Integer.parseInt(one("SELECT stock FROM product_variants WHERE id = ?", variant));
	}

	static String key(Deposit d, String day) {
		return "deposit-expire-" + d.payment() + "-" + day;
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

	@Test
	void P3E_6_상한_지난_셋_WAITING_이면_cancel_한_번_CANCELED_면_payment_failed_와_재고() throws Exception {
		UUID a = variant(10);
		UUID b = variant(20);
		Deposit d1 = due(a, 2, b, 3);
		Deposit d2 = due(a, 1);
		Deposit d3 = due(b, 5);
		Map<String, Deposit> byKey = Map.of(d1.key(), d1, d2.key(), d2, d3.key(), d3);
		FakeGateway.onLookup = k -> waiting(byKey.get(k), false);
		FakeGateway.onCancel = k -> done(byKey.get(k), PgState.CANCELLED);
		expiry.sweep();
		for (Deposit d : List.of(d1, d2, d3)) {
			assertThat(List.of(status(d), payStatus(d))).containsExactly("payment_failed", "failed");
		}
		assertThat(List.of(stock(a), stock(b))).containsExactly(13, 28);
		assertThat(FakeGateway.CANCEL_ARGS).containsExactlyInAnyOrder(
				Arrays.asList(d1.key(), "입금 기한 만료", null, key(d1, "20261212")),
				Arrays.asList(d2.key(), "입금 기한 만료", null, key(d2, "20261212")),
				Arrays.asList(d3.key(), "입금 기한 만료", null, key(d3, "20261212")));
		assertThat(FakeGateway.LOOKUPS.get()).isEqualTo(3);
		assertThat(one("SELECT raw_response ->> 'status' FROM payments WHERE id = ?", d1.payment())).isEqualTo("CANCELED");
	}

	@Test
	void P3E_6_조회_DONE_이면_paid_재고_그대로_cancel_0() throws Exception {
		UUID v = variant(10);
		Deposit d = due(v, 2);
		FakeGateway.onLookup = k -> done(d, PgState.APPROVED);
		expiry.sweep();
		assertThat(List.of(status(d), payStatus(d))).containsExactly("paid", "approved");
		assertThat(stock(v)).isEqualTo(10);
		assertThat(FakeGateway.CANCELS.get()).isZero();
	}

	@Test
	void P3E_6_cancel_Unknown_뒤_WAITING_이면_그대로_updated_at_밀림_같은_날_같은_키_하루_넘기면_다른_키() throws Exception {
		UUID v = variant(10);
		Deposit d = due(v, 2);
		FakeGateway.onLookup = k -> waiting(d, false);
		FakeGateway.onCancel = k -> new Outcome.Unknown("fake");
		String before = touched(d);
		expiry.sweep();
		assertThat(List.of(status(d), payStatus(d))).containsExactly("awaiting_deposit", "pending");
		assertThat(touched(d)).isNotEqualTo(before);
		assertThat(one("SELECT updated_at > clock_timestamp() - interval '1 minute' FROM payments WHERE id = ?", d.payment())).isEqualTo("t");
		assertThat(stock(v)).isEqualTo(10);
		expiry.sweep();
		expiry.clock = Clock.fixed(DAY.plusSeconds(86_400), SEOUL);
		expiry.sweep();
		assertThat(FakeGateway.CANCEL_ARGS.stream().map(a -> a.get(3)).toList()).containsExactly(key(d, "20261212"),
				key(d, "20261212"), key(d, "20261213"));
		assertThat(FakeGateway.LOOKUPS.get()).isEqualTo(6);
		assertThat(List.of(status(d), payStatus(d))).containsExactly("awaiting_deposit", "pending");
	}

	/** 조회와 취소 사이에 입금 — 입금 뒤 취소는 환불 계좌가 없어 거절되고 재조회가 DONE 이다(2.8 #11). */
	@Test
	void P3E_6_cancel_Declined_뒤_DONE_이면_paid() throws Exception {
		UUID v = variant(10);
		Deposit d = due(v, 2);
		lookups(Map.of(d.key(), List.of(waiting(d, false), done(d, PgState.APPROVED))));
		FakeGateway.onCancel = k -> new Outcome.Declined("FAKE_REFUND_ACCOUNT_REQUIRED");
		expiry.sweep();
		assertThat(List.of(status(d), payStatus(d))).containsExactly("paid", "approved");
		assertThat(stock(v)).isEqualTo(10);
		assertThat(List.of(FakeGateway.LOOKUPS.get(), FakeGateway.CANCELS.get())).containsExactly(2, 1);
	}

	@Test
	void P3E_6_처음_조회_CANCELED_도_cancel_을_부른다() throws Exception {
		UUID v = variant(10);
		Deposit d = due(v, 2);
		FakeGateway.onLookup = k -> done(d, PgState.CANCELLED);
		FakeGateway.onCancel = k -> done(d, PgState.CANCELLED);
		expiry.sweep();
		assertThat(List.of(FakeGateway.LOOKUPS.get(), FakeGateway.CANCELS.get())).containsExactly(1, 1);
		assertThat(List.of(status(d), payStatus(d))).containsExactly("payment_failed", "failed");
		assertThat(stock(v)).isEqualTo(12);
	}

	/** 14절 I-2: 만료 칸은 우리 취소 뒤의 재조회에서만 근거다. 처음 조회의 만료 칸도 취소를 먼저 부른다. */
	@Test
	void P3E_6_처음_만료_칸도_cancel_을_먼저_부르고_재조회_만료_칸이면_로컬_만료_아니면_그대로() throws Exception {
		UUID v = variant(10);
		Deposit gone = due(v, 2);
		Deposit open = due(v, 3);
		lookups(Map.of(gone.key(), List.of(waiting(gone, true), waiting(gone, true)), open.key(),
				List.of(waiting(open, true), waiting(open, false))));
		FakeGateway.onCancel = k -> new Outcome.Declined("FAKE_NOT_CANCELABLE");
		expiry.sweep();
		assertThat(FakeGateway.CANCEL_ARGS.stream().map(a -> a.get(0)).toList()).containsExactlyInAnyOrder(gone.key(), open.key());
		assertThat(List.of(status(gone), payStatus(gone))).containsExactly("payment_failed", "failed");
		assertThat(List.of(status(open), payStatus(open))).containsExactly("awaiting_deposit", "pending");
		assertThat(stock(v)).isEqualTo(12);
	}

	/** 14절 I-3: 부분 취소는 정하지 못함 — 남은 돈이 있어 어느 쪽으로도 닫지 않는다. */
	@Test
	void P3E_6_재조회_PARTIAL_CANCELED_는_그대로() throws Exception {
		UUID v = variant(10);
		Deposit d = due(v, 2);
		lookups(Map.of(d.key(), List.of(waiting(d, false),
				FakeGateway.done(d.key(), d.no(), d.total(), PgState.PENDING, "PARTIAL_CANCELED", false))));
		FakeGateway.onCancel = k -> new Outcome.Unknown("fake");
		expiry.sweep();
		assertThat(List.of(FakeGateway.LOOKUPS.get(), FakeGateway.CANCELS.get())).containsExactly(2, 1);
		assertThat(List.of(status(d), payStatus(d))).containsExactly("awaiting_deposit", "pending");
		assertThat(stock(v)).isEqualTo(10);
	}

	/** 14절 I-5: 기한 = min(결제 행 + 24시간, 저장 원문의 PG 기한). 꼴이 아닌 기한은 그 행만 상한을 쓰고 질의를 깨지 않는다. */
	@Test
	void P3E_6_PG_기한이_상한보다_이르면_그때_골라지고_늦으면_상한이며_꼴이_아닌_기한은_질의를_깨지_않는다() throws Exception {
		Deposit early = deposit("awaiting_deposit", "2 hours", "1 hour", dueRaw(in(-60)));
		Deposit late = deposit("awaiting_deposit", "25 hours", "1 hour", dueRaw("\"2099-01-01T00:00:00+09:00\""));
		Deposit notYet = deposit("awaiting_deposit", "2 hours", "1 hour", dueRaw(in(60)));
		Deposit word = deposit("awaiting_deposit", "2 hours", "1 hour", dueRaw("\"now\""));
		Deposit endless = deposit("awaiting_deposit", "2 hours", "1 hour", dueRaw("\"infinity\""));
		Deposit bad = deposit("awaiting_deposit", "2 hours", "1 hour", dueRaw("\"2026-13-45T00:00:00+09:00\""));
		Deposit number = deposit("awaiting_deposit", "2 hours", "1 hour", dueRaw("12345"));
		Deposit badButCapped = deposit("awaiting_deposit", "25 hours", "1 hour", dueRaw("\"2026-13-45T00:00:00+09:00\""));
		FakeGateway.onLookup = k -> new Outcome.Unknown("fake");
		expiry.sweep();
		assertThat(FakeGateway.LOOKUP_KEYS).containsExactlyInAnyOrder(early.key(), late.key(), badButCapped.key());
		assertThat(List.of(notYet, word, endless, bad, number).stream().map(Deposit::key).toList())
			.doesNotContainAnyElementsOf(FakeGateway.LOOKUP_KEYS);
	}

	@Test
	void P3E_6_상한_전_payment_pending_결제_사용_안_함은_호출_0() throws Exception {
		UUID v = variant(10);
		Deposit young = deposit("awaiting_deposit", "23 hours", "1 hour", null, v, 1);
		Deposit unpaid = deposit("payment_pending", "25 hours", "1 hour", null, v, 1);
		FakeGateway.onLookup = k -> new Outcome.Unknown("fake");
		expiry.sweep();
		assertThat(List.of(FakeGateway.LOOKUPS.get(), FakeGateway.CANCELS.get())).containsExactly(0, 0);
		Deposit old = due(v, 2);
		f.sql("DELETE FROM settings WHERE key = 'payment.provider'");
		String before = touched(old);
		expiry.sweep();
		assertThat(List.of(FakeGateway.LOOKUPS.get(), FakeGateway.CANCELS.get())).containsExactly(0, 0);
		assertThat(List.of(status(young), status(unpaid), status(old))).containsExactly("awaiting_deposit", "payment_pending",
				"awaiting_deposit");
		assertThat(touched(old)).isEqualTo(before);
		assertThat(stock(v)).isEqualTo(10);
	}

	/** 확인 시각(updated_at) 오름차순 20건 — 늘 실패하는 앞줄이 확인 시각을 밀어 다음 회차에 뒤가 온다. */
	@Test
	void P3E_6_21건_가운데_앞_20건이_늘_Unknown_이면_다음_회차에_21번째() throws Exception {
		List<Deposit> stuck = new ArrayList<>();
		for (int i = 0; i < 20; i++) {
			stuck.add(deposit("awaiting_deposit", "25 hours", (2 * 60 + i) + " minutes", null));
		}
		Deposit last = deposit("awaiting_deposit", "25 hours", "1 hour", null);
		FakeGateway.onLookup = k -> k.equals(last.key()) ? done(last, PgState.APPROVED) : new Outcome.Unknown("fake");
		expiry.sweep();
		assertThat(FakeGateway.LOOKUP_KEYS).hasSize(20).doesNotContain(last.key());
		assertThat(status(last)).isEqualTo("awaiting_deposit");
		expiry.sweep();
		assertThat(status(last)).isEqualTo("paid");
		assertThat(stuck.stream().map(d -> {
			try {
				return status(d);
			}
			catch (SQLException e) {
				throw new IllegalStateException(e);
			}
		}).distinct().toList()).containsExactly("awaiting_deposit");
	}

	/** 2.8 #10: 원시 연결이 주문을 쥐고 paid 로 바꾼 뒤 — release 는 기다렸다가 0행이고 재고를 풀지 않는다. */
	@Test
	@Timeout(60)
	void P3E_6_원시_연결이_주문을_쥐고_paid_로_바꾸면_release_는_0행_재고_그대로() throws Exception {
		UUID v = variant(10);
		Deposit d = due(v, 2);
		FakeGateway.onLookup = k -> waiting(d, false);
		FakeGateway.onCancel = k -> done(d, PgState.CANCELLED);
		CompletableFuture<Void> sweep;
		try (Connection h = hold()) {
			run(h, "SELECT 1 FROM orders WHERE id = ? FOR NO KEY UPDATE", d.order());
			run(h, "UPDATE payments SET status = 'approved', approved_at = now(), updated_at = now() WHERE id = ?", d.payment());
			run(h, "UPDATE orders SET status = 'paid', updated_at = now() WHERE id = ?", d.order());
			sweep = CompletableFuture.runAsync(expiry::sweep);
			f.awaitLockWaiters(1);
			h.commit();
		}
		sweep.get(30, TimeUnit.SECONDS);
		assertThat(FakeGateway.CANCELS.get()).isEqualTo(1);
		assertThat(List.of(status(d), payStatus(d))).containsExactly("paid", "approved");
		assertThat(stock(v)).isEqualTo(10);
	}

	/** 3-D 14절 M-1 꼴: 상품 지우기 흉내(상품 FOR UPDATE + 조합 하나)가 쥔 동안 release 는 상품 KEY SHARE 에서 기다린다 — 40P01 이 없다. */
	@Test
	@Timeout(60)
	void P3E_6_상품_지우기가_상품과_조합을_쥔_동안_release_는_상품에서_기다리고_40P01_이_없다() throws Exception {
		UUID p = ProductsApiTest.product(f, "p3e-d" + SEQ.incrementAndGet(), 1000, true);
		f.sql("DELETE FROM product_variants WHERE product_id = ?", p);
		for (String color : List.of("빨강", "파랑")) {
			ProductsApiTest.variant(f, p, "{\"색상\": \"" + color + "\"}", 10, 0, true);
		}
		UUID a1 = UUID.fromString(one("SELECT id FROM product_variants WHERE product_id = ? ORDER BY id LIMIT 1", p));
		UUID a2 = UUID.fromString(one("SELECT id FROM product_variants WHERE product_id = ? ORDER BY id DESC LIMIT 1", p));
		Deposit d = due(a1, 2, a2, 3);
		FakeGateway.onLookup = k -> done(d, PgState.FAILED);
		CompletableFuture<Void> sweep;
		try (Connection h = hold()) {
			run(h, "SELECT 1 FROM products WHERE id = ? FOR UPDATE", p);
			run(h, "SELECT 1 FROM product_variants WHERE id = ? FOR UPDATE", a2);
			sweep = CompletableFuture.runAsync(expiry::sweep);
			f.awaitLockWaiters(1);
			run(h, "SELECT 1 FROM product_variants WHERE id = ? FOR UPDATE", a1);
			h.rollback();
		}
		sweep.get(30, TimeUnit.SECONDS);
		assertThat(List.of(status(d), payStatus(d))).containsExactly("payment_failed", "failed");
		assertThat(List.of(stock(a1), stock(a2))).containsExactly(12, 13);
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void P3E_6_한_행의_예외는_삼키고_나머지를_처리하며_WARN_한_줄(CapturedOutput out) throws Exception {
		UUID v = variant(10);
		Deposit before = deposit("awaiting_deposit", "25 hours", "3 hours", null, v, 1);
		Deposit broken = deposit("awaiting_deposit", "25 hours", "2 hours", null, v, 2);
		Deposit after = deposit("awaiting_deposit", "25 hours", "1 hour", null, v, 3);
		Map<String, Deposit> byKey = Map.of(before.key(), before, broken.key(), broken, after.key(), after);
		FakeGateway.onLookup = k -> done(byKey.get(k), PgState.FAILED);
		f.sql("CREATE FUNCTION p3e_deposit_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'p3e'; END $$");
		try {
			f.sql("CREATE TRIGGER p3e_deposit_fail BEFORE UPDATE ON orders FOR EACH ROW WHEN (NEW.status = 'payment_failed' AND "
					+ "OLD.order_no = '" + broken.no() + "') EXECUTE FUNCTION p3e_deposit_fail()");
			expiry.sweep();
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS p3e_deposit_fail ON orders");
			f.sql("DROP FUNCTION IF EXISTS p3e_deposit_fail()");
		}
		assertThat(List.of(status(before), status(broken), status(after))).containsExactly("payment_failed", "awaiting_deposit",
				"payment_failed");
		assertThat(stock(v)).isEqualTo(14);
		assertThat(out.getAll().lines().filter(l -> l.contains("입금 기한 만료 실패")).toList()).singleElement().asString().contains("WARN")
			.doesNotContain(broken.order().toString(), broken.key(), "p3e-order@");
	}
}
