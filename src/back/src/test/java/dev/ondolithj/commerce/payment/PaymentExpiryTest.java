package dev.ondolithj.commerce.payment;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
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
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 결제대기 만료(3-D 스펙 PD-21, 2.4·2.5, P3D-16·17). sweep() 을 바로 부르고 DB 상태를 단언한다(반환 수가 아니다 — 스펙 8.4). 1분 주기 타이머는
 * 기동 뒤 멈춘다 — 회차가 시험과 겹쳐 WARN 줄 수·재고가 흔들리지 않게(sweep 자체는 그대로 돈다). 경쟁은 원시 연결의 잠금과 pg_locks 로 차례를
 * 정하고, 원시 연결 쪽 예외(40P01 등)를 삼키지 않는다. 이 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다.
 */
class PaymentExpiryTest {

	static final String ALPHABET = "34679ACDEFGHJKMNPQRTUVWXY";

	static final SecureRandom RANDOM = new SecureRandom();

	static final AtomicInteger SEQ = new AtomicInteger();

	static AuthFixture f;

	static PaymentExpiry expiry;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		expiry = f.ctx.getBean(PaymentExpiry.class);
		expiry.destroy();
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

	record Order(UUID id, String no) {
	}

	/** 재고 stock 인 공개 상품의 {} 조합. */
	static UUID variant(int stock) throws SQLException {
		UUID p = ProductsApiTest.product(f, "p3d-x" + SEQ.incrementAndGet(), 1000, true);
		f.sql("UPDATE product_variants SET stock = ? WHERE product_id = ?", stock, p);
		return UUID.fromString(one("SELECT id FROM product_variants WHERE product_id = ?", p));
	}

	/** SQL 로 주문과 품목(조합·수량 짝). created_at 은 지금 − age(고칠 수 없는 칸이라 넣을 때 정한다). */
	static Order order(UUID user, String status, String age, Object... variantQuantity) throws SQLException {
		StringBuilder no = new StringBuilder("20261212-");
		for (int i = 0; i < 10; i++) {
			no.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
		}
		int total = 0;
		for (int i = 1; i < variantQuantity.length; i += 2) {
			total += 1000 * (Integer) variantQuantity[i];
		}
		UUID id = UUID.fromString(one("INSERT INTO orders (order_no, user_id, status, subtotal_amount, discount_amount, shipping_fee, "
				+ "total_amount, orderer_email, orderer_phone, receiver_name, receiver_phone, postcode, address1, created_at) VALUES "
				+ "(?, ?, ?, ?, 0, 0, ?, 'p3d-order@ondolith.test', '01000000000', '시험 손님', '01000000000', '01234', '시험시 시험로 1', "
				+ "clock_timestamp() - ?::interval) RETURNING id", no.toString(), user, status, total, total, age));
		for (int i = 0; i < variantQuantity.length; i += 2) {
			f.sql("INSERT INTO order_items (order_id, product_id, variant_id, product_name, option_label, unit_price, quantity, "
					+ "discount_amount) SELECT ?, product_id, id, '시험 상품', '', 1000, ?, 0 FROM product_variants WHERE id = ?", id,
					variantQuantity[i + 1], variantQuantity[i]);
		}
		return new Order(id, no.toString());
	}

	static void payment(Order o, String status) throws SQLException {
		f.sql("INSERT INTO payments (order_id, kind, status, pg, payment_key, amount, approved_at) SELECT id, 'order', ?, 'toss', ?, "
				+ "total_amount, CASE WHEN ? = 'approved' THEN now() END FROM orders WHERE id = ?", status, "tpay-FAKE-x" + SEQ.incrementAndGet(),
				status, o.id());
	}

	static String status(Order o) throws SQLException {
		return one("SELECT status FROM orders WHERE id = ?", o.id());
	}

	static int stock(UUID variant) throws SQLException {
		return Integer.parseInt(one("SELECT stock FROM product_variants WHERE id = ?", variant));
	}

	/** 자동 커밋을 끈 원시 연결(잠금을 쥔다). 그 문장의 예외는 삼키지 않는다. */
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
	void P3D_16_10분_지난_결제대기_셋은_한_번에_payment_failed_이고_재고가_정확히_돌아온다() throws Exception {
		UUID a = variant(10);
		UUID b = variant(20);
		UUID c = variant(30);
		Order o1 = order(null, "payment_pending", "10 minutes 1 second", a, 2, b, 3);
		Order o2 = order(null, "payment_pending", "11 minutes", a, 1, c, 4);
		Order o3 = order(null, "payment_pending", "1 hour", b, 5, c, 6);
		expiry.sweep();
		for (Order o : List.of(o1, o2, o3)) {
			assertThat(status(o)).isEqualTo("payment_failed");
		}
		assertThat(List.of(stock(a), stock(b), stock(c))).containsExactly(13, 28, 40);
	}

	/** 차례로 두 번, 그리고 두 스레드가 같은 주문을 함께 고른 뒤(주문 행을 원시 연결이 쥔 동안) — 재고는 한 번만 돌아온다. */
	@Test
	@Timeout(60)
	void P3D_16_다시_sweep_해도_재고가_그대로() throws Exception {
		UUID a = variant(10);
		UUID b = variant(10);
		Order first = order(null, "payment_pending", "11 minutes", a, 2, b, 3);
		expiry.sweep();
		expiry.sweep();
		assertThat(status(first)).isEqualTo("payment_failed");
		assertThat(List.of(stock(a), stock(b))).containsExactly(12, 13);
		UUID c = variant(10);
		Order twice = order(null, "payment_pending", "11 minutes", c, 4);
		CompletableFuture<Void> s1;
		CompletableFuture<Void> s2;
		try (Connection h = hold()) {
			run(h, "SELECT 1 FROM orders WHERE id = ? FOR NO KEY UPDATE", twice.id());
			s1 = CompletableFuture.runAsync(expiry::sweep);
			s2 = CompletableFuture.runAsync(expiry::sweep);
			f.awaitLockWaiters(2);
			h.commit();
		}
		s1.get(30, TimeUnit.SECONDS);
		s2.get(30, TimeUnit.SECONDS);
		assertThat(status(twice)).isEqualTo("payment_failed");
		assertThat(stock(c)).isEqualTo(14);
		assertThat(List.of(stock(a), stock(b))).containsExactly(12, 13);
	}

	@Test
	void P3D_16_pending_결제_paid_awaiting_deposit_9분_59초는_건드리지_않고_failed_결제만_있으면_만료된다() throws Exception {
		UUID v = variant(100);
		Order busy = order(null, "payment_pending", "11 minutes", v, 1);
		payment(busy, "pending");
		Order paid = order(null, "paid", "11 minutes", v, 1);
		payment(paid, "approved");
		Order waiting = order(null, "awaiting_deposit", "11 minutes", v, 1);
		payment(waiting, "pending");
		Order fresh = order(null, "payment_pending", "9 minutes 59 seconds", v, 1);
		Order declined = order(null, "payment_pending", "11 minutes", v, 2);
		payment(declined, "failed");
		expiry.sweep();
		assertThat(List.of(status(busy), status(paid), status(waiting), status(fresh), status(declined))).containsExactly("payment_pending",
				"paid", "awaiting_deposit", "payment_pending", "payment_failed");
		assertThat(stock(v)).isEqualTo(102);
	}

	/** 101건을 넣고 고르기 문장을 바로 돌린다 — sweep() 으로 보면 건수가 아니라 상태를 단언하게 된다(스펙 8.4). */
	@Test
	void P3D_16_고르기는_한_번에_100건() throws Exception {
		UUID v = variant(1000);
		for (int i = 0; i < 101; i++) {
			order(null, "payment_pending", (11 + i) + " minutes", v, 1);
		}
		List<UUID> picked = f.ctx.getBean(JdbcClient.class).sql(PaymentExpiry.PICK).query(UUID.class).list();
		assertThat(picked).hasSize(100).doesNotHaveDuplicates();
		// 오래된 것부터 — 가장 최근(11분) 한 건이 빠진다
		assertThat(picked).doesNotContain(UUID.fromString(one("SELECT id FROM orders ORDER BY created_at DESC LIMIT 1")));
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void P3D_16_한_주문의_예외는_삼키고_나머지를_처리하며_WARN_한_줄(CapturedOutput out) throws Exception {
		UUID v = variant(10);
		Order before = order(null, "payment_pending", "13 minutes", v, 1);
		Order broken = order(null, "payment_pending", "12 minutes", v, 2);
		Order after = order(null, "payment_pending", "11 minutes", v, 3);
		f.sql("CREATE FUNCTION p3d_expire_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'p3d'; END $$");
		try {
			f.sql("CREATE TRIGGER p3d_expire_fail BEFORE UPDATE ON orders FOR EACH ROW WHEN (NEW.status = 'payment_failed' AND OLD.order_no = '"
					+ broken.no() + "') EXECUTE FUNCTION p3d_expire_fail()");
			expiry.sweep();
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS p3d_expire_fail ON orders");
			f.sql("DROP FUNCTION IF EXISTS p3d_expire_fail()");
		}
		assertThat(List.of(status(before), status(broken), status(after))).containsExactly("payment_failed", "payment_pending",
				"payment_failed");
		assertThat(stock(v)).isEqualTo(14);
		assertThat(out.getAll().lines().filter(l -> l.contains("결제대기 만료 실패")).toList()).singleElement().asString().contains("WARN")
			.doesNotContain(broken.id().toString(), "p3d-order@");
	}

	/** ① 승인 선점(주문 행 잠금 + pending 결제)이 쥔 동안 만료는 그 행에서 기다리고, 놓인 뒤 진행 중 결제를 보고 건너뛴다. */
	@Test
	@Timeout(60)
	void P3D_17_승인_선점이_주문_행을_쥔_동안_만료는_기다린_뒤_건너뛴다() throws Exception {
		UUID v = variant(10);
		Order o = order(null, "payment_pending", "11 minutes", v, 2);
		CompletableFuture<Void> sweep;
		try (Connection h = hold()) {
			run(h, "SELECT 1 FROM orders WHERE id = ? FOR NO KEY UPDATE", o.id());
			run(h, "INSERT INTO payments (order_id, kind, status, pg, payment_key, amount) SELECT id, 'order', 'pending', 'toss', "
					+ "'tpay-FAKE-race-1', total_amount FROM orders WHERE id = ?", o.id());
			sweep = CompletableFuture.runAsync(expiry::sweep);
			f.awaitLockWaiters(1);
			h.commit();
		}
		sweep.get(30, TimeUnit.SECONDS);
		assertThat(status(o)).isEqualTo("payment_pending");
		assertThat(stock(v)).isEqualTo(10);
		assertThat(one("SELECT status FROM payments WHERE order_id = ?", o.id())).isEqualTo("pending");
	}

	/** ② 만료(주문 행 잠금 + payment_failed + 재고 복원)가 쥔 동안 승인은 기다린 뒤 409 이고 PG 를 부르지 않는다. 재고는 한 번만 돌아온다. */
	@Test
	@Timeout(60)
	void P3D_17_만료가_쥔_동안_승인은_기다린_뒤_409_호출_0_재고는_한_번만() throws Exception {
		UUID v = variant(10);
		String email = "p3d-x" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID user = f.user(email);
		TestHttp http = f.loginAs(email);
		Order o = order(user, "payment_pending", "11 minutes", v, 2);
		CompletableFuture<HttpResponse<String>> confirm;
		try (Connection h = hold()) {
			run(h, "SELECT 1 FROM orders WHERE id = ? AND status = 'payment_pending' FOR NO KEY UPDATE", o.id());
			run(h, "UPDATE orders SET status = 'payment_failed', updated_at = now() WHERE id = ? AND status = 'payment_pending'", o.id());
			run(h, "UPDATE product_variants SET stock = stock + 2 WHERE id = ?", v);
			confirm = http.postAsync("/api/shop/payments/confirm",
					"{\"order_no\":\"" + o.no() + "\",\"payment_key\":\"tpay-FAKE-race-2\",\"amount\":\"2000\"}", Duration.ofSeconds(30));
			f.awaitLockWaiters(1);
			h.commit();
		}
		HttpResponse<String> r = confirm.get(30, TimeUnit.SECONDS);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(409);
		assertThat(r.body()).contains("결제 시간이 지났습니다");
		expiry.sweep();
		assertThat(FakeGateway.CONFIRMS.get() + FakeGateway.LOOKUPS.get()).isZero();
		assertThat(one("SELECT count(*) FROM payments WHERE order_id = ?", o.id())).isEqualTo("0");
		assertThat(status(o)).isEqualTo("payment_failed");
		assertThat(stock(v)).isEqualTo(12);
	}

	/**
	 * ③(14절 M-1) 품목이 같은 상품의 조합 둘(id 차례 A1, A2)일 때, 원시 연결이 상품 지우기를 흉내내 상품 행 FOR UPDATE → A2 FOR UPDATE 를 쥔다. 만료는
	 * 상품 KEY SHARE 에서 기다리고, 원시 연결이 A1 을 잡은 뒤 되돌리면 만료가 끝난다. 어느 쪽도 40P01 이 아니다(원시 연결의 예외를 삼키지 않는다).
	 */
	@Test
	@Timeout(60)
	void P3D_17_상품_지우기가_상품과_조합_하나를_쥔_동안_만료는_상품에서_기다리고_40P01_이_없다() throws Exception {
		UUID p = ProductsApiTest.product(f, "p3d-x" + SEQ.incrementAndGet(), 1000, true);
		f.sql("DELETE FROM product_variants WHERE product_id = ?", p);
		for (String color : List.of("빨강", "파랑")) {
			ProductsApiTest.variant(f, p, "{\"색상\": \"" + color + "\"}", 10, 0, true);
		}
		// 차례는 DB 의 uuid 차례다(Java UUID.compareTo 는 부호 있는 비교라 다를 수 있다)
		UUID a1 = UUID.fromString(one("SELECT id FROM product_variants WHERE product_id = ? ORDER BY id LIMIT 1", p));
		UUID a2 = UUID.fromString(one("SELECT id FROM product_variants WHERE product_id = ? ORDER BY id DESC LIMIT 1", p));
		Order o = order(null, "payment_pending", "11 minutes", a1, 2, a2, 3);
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
		assertThat(status(o)).isEqualTo("payment_failed");
		assertThat(List.of(stock(a1), stock(a2))).containsExactly(12, 13);
	}
}
