package dev.ondolithj.commerce.order;

import static dev.ondolithj.commerce.order.OrderStatus.CANCELLED;
import static dev.ondolithj.commerce.order.OrderStatus.CONFIRMED;
import static dev.ondolithj.commerce.order.OrderStatus.DELIVERED;
import static dev.ondolithj.commerce.order.OrderStatus.EXCHANGE_REQUESTED;
import static dev.ondolithj.commerce.order.OrderStatus.IN_TRANSIT;
import static dev.ondolithj.commerce.order.OrderStatus.PAID;
import static dev.ondolithj.commerce.order.OrderStatus.PAYMENT_PENDING;
import static dev.ondolithj.commerce.order.OrderStatus.PREPARING;
import static dev.ondolithj.commerce.order.OrderStatus.REFUNDED;
import static dev.ondolithj.commerce.order.OrderStatus.RETURN_COLLECTED;
import static dev.ondolithj.commerce.order.OrderStatus.RETURN_REQUESTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 주문 상태 표와 비교-교환 전이(3-C 스펙 C-6·C-7, 5절, P3C-2·17). shop 으로 띄운다.
 * 이 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다 — shop 컨텍스트의 CommerceModule 이 시험 클래스패스까지 스캔한다.
 */
public class OrderStatusTest {

	/** 스펙 5.2 의 허용 25쌍. */
	static final Set<String> ALLOWED = Set.of("payment_pending>paid", "payment_pending>payment_failed",
			"payment_pending>awaiting_deposit", "awaiting_deposit>paid", "awaiting_deposit>payment_failed", "paid>preparing",
			"paid>cancelled", "preparing>in_transit", "preparing>cancelled", "in_transit>delivered", "in_transit>refunded",
			"delivered>confirmed", "delivered>refunded", "delivered>return_requested", "delivered>exchange_requested",
			"return_requested>return_collected", "return_requested>delivered", "return_collected>refunded",
			"return_collected>delivered", "exchange_requested>exchange_collected", "exchange_requested>delivered",
			"exchange_collected>exchange_shipped", "exchange_collected>exchange_payment_pending",
			"exchange_payment_pending>exchange_shipped", "exchange_shipped>delivered");

	static AuthFixture f;

	static JdbcClient jdbc;

	static TransactionTemplate tx;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 앱 연결의 잠금 대기에 상한을 둔다 — 잠금이 잘못되면 멈추지 않고 실패한다
		f.startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		jdbc = f.ctx.getBean(JdbcClient.class);
		tx = f.ctx.getBean(TransactionTemplate.class);
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	/** 주문 행은 DELETE 트리거가 막는다 — TRUNCATE 는 행 트리거를 부르지 않는다(스펙 C-5). */
	@AfterEach
	void clear() throws SQLException {
		f.sql("TRUNCATE orders, order_items, order_agreements, terms CASCADE");
	}

	/** 칸 열다섯을 채운 비회원 주문(SQL). */
	static UUID order(String status) throws SQLException {
		return UUID.fromString(ProductsApiTest.one(f, "INSERT INTO orders (order_no, user_id, status, subtotal_amount, "
				+ "discount_amount, shipping_fee, total_amount, orderer_email, orderer_phone, receiver_name, receiver_phone, postcode, "
				+ "address1, address2, delivery_memo) VALUES (?, NULL, ?, 1000, 0, 0, 1000, 'status@ondolith.test', '01000000000', "
				+ "'시험 손님', '01000000000', '01234', '시험시 시험로 1', '', '') RETURNING id",
				"P3C-" + UUID.randomUUID().toString().substring(0, 8), status));
	}

	static String status(UUID id) throws SQLException {
		return ProductsApiTest.one(f, "SELECT status FROM orders WHERE id = ?", id);
	}

	@Test
	void P3C_2_16x16_전수에서_허용은_정확히_25쌍이다() {
		assertThat(OrderStatus.values()).hasSize(16);
		Set<String> allowed = Arrays.stream(OrderStatus.values())
			.flatMap(from -> Arrays.stream(OrderStatus.values()).filter(from::canMove).map(to -> from.code() + ">" + to.code()))
			.collect(Collectors.toSet());
		assertThat(allowed).isEqualTo(ALLOWED);
	}

	@Test
	void P3C_2_정방향_사슬에_역전이가_없다() {
		List<OrderStatus> chain = List.of(PAYMENT_PENDING, PAID, PREPARING, IN_TRANSIT, DELIVERED, CONFIRMED);
		for (int i = 0; i < chain.size(); i++) {
			for (int j = 0; j < i; j++) {
				assertThat(chain.get(i).canMove(chain.get(j))).as("%s → %s", chain.get(i), chain.get(j)).isFalse();
			}
		}
	}

	@Test
	void P3C_2_반품수거_없이_환불은_없다() {
		assertThat(RETURN_REQUESTED.canMove(REFUNDED)).isFalse();
		assertThat(RETURN_COLLECTED.canMove(REFUNDED)).isTrue();
	}

	@Test
	void P3C_2_구매확정에서_나가는_전이가_없다() {
		assertThat(CONFIRMED.canMove(RETURN_REQUESTED)).isFalse();
		assertThat(CONFIRMED.canMove(EXCHANGE_REQUESTED)).isFalse();
		assertThat(Arrays.stream(OrderStatus.values()).filter(CONFIRMED::canMove)).isEmpty();
	}

	@Test
	void P3C_2_종료_넷은_나가는_전이가_없고_나머지는_하나_이상() {
		Set<String> terminal = Arrays.stream(OrderStatus.values()).filter(OrderStatus::terminal).map(OrderStatus::code)
			.collect(Collectors.toSet());
		assertThat(terminal).containsExactlyInAnyOrder("payment_failed", "confirmed", "cancelled", "refunded");
		for (OrderStatus from : OrderStatus.values()) {
			long out = Arrays.stream(OrderStatus.values()).filter(from::canMove).count();
			if (from.terminal()) {
				assertThat(out).as(from.code()).isZero();
			}
			else {
				assertThat(out).as(from.code()).isPositive();
			}
		}
	}

	@Test
	void P3C_2_enum_코드_집합은_CHECK_목록과_같다() throws SQLException {
		String def = ProductsApiTest.one(f, "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'orders_status_check'");
		Set<String> check = Pattern.compile("'([a-z_]+)'").matcher(def).results().map(m -> m.group(1)).collect(Collectors.toSet());
		Set<String> codes = Arrays.stream(OrderStatus.values()).map(OrderStatus::code).collect(Collectors.toSet());
		assertThat(check).hasSize(16).isEqualTo(codes);
	}

	/** 원시 연결이 paid → preparing 을 쥐면 move(paid → cancelled) 가 기다리고, 커밋 뒤 술어를 새 판으로 다시 보아 0행이다. */
	@Test
	@Timeout(60)
	void P3C_17_비교_교환은_먼저_커밋한_전이를_덮지_않는다() throws Exception {
		UUID id = order("paid");
		try (Connection c = f.db()) {
			c.setAutoCommit(false);
			try (PreparedStatement s = c.prepareStatement("UPDATE orders SET status = 'preparing', updated_at = now() WHERE id = ?")) {
				s.setObject(1, id);
				assertThat(s.executeUpdate()).isEqualTo(1);
			}
			CompletableFuture<Boolean> moved = CompletableFuture
				.supplyAsync(() -> tx.execute(st -> OrderStatus.move(jdbc, id, PAID, CANCELLED)));
			f.awaitLockWaiters(1);
			c.commit();
			assertThat(moved.get(30, TimeUnit.SECONDS)).isFalse();
		}
		assertThat(status(id)).isEqualTo("preparing");
	}

	@Test
	void P3C_17_표_밖_move_는_IllegalStateException_이고_행이_그대로() throws SQLException {
		UUID id = order("payment_pending");
		String before = ProductsApiTest.one(f, "SELECT status || '|' || updated_at FROM orders WHERE id = ?", id);
		assertThatThrownBy(() -> OrderStatus.move(jdbc, id, PAYMENT_PENDING, CONFIRMED)).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> OrderStatus.move(jdbc, id, CONFIRMED, PAID)).isInstanceOf(IllegalStateException.class);
		assertThat(ProductsApiTest.one(f, "SELECT status || '|' || updated_at FROM orders WHERE id = ?", id)).isEqualTo(before);
	}

	@Test
	void P3C_17_성공하면_updated_at_이_오른다() throws SQLException {
		UUID id = order("payment_pending");
		f.sql("UPDATE orders SET updated_at = now() - interval '1 hour' WHERE id = ?", id);
		assertThat(OrderStatus.move(jdbc, id, PAYMENT_PENDING, PAID)).isTrue();
		assertThat(ProductsApiTest.one(f, "SELECT status || '|' || (updated_at > now() - interval '1 minute') FROM orders WHERE id = ?", id))
			.isEqualTo("paid|true");
		// 읽어 둔 상태가 이미 아니면 0행 — 거짓
		assertThat(OrderStatus.move(jdbc, id, PAYMENT_PENDING, PAID)).isFalse();
	}
}
