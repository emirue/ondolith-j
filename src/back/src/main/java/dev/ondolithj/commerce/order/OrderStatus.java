package dev.ondolithj.commerce.order;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 주문 상태 16개와 전이 표(3-C 스펙 C-6·C-7, 5절). 코드는 V23 의 orders_status_check 목록과 같다(시험이 대조한다).
 * 상태를 쓰는 문장은 move 하나다 — 3-D 이후 다른 패키지가 부른다.
 */
public enum OrderStatus {
	PAYMENT_PENDING("payment_pending"), AWAITING_DEPOSIT("awaiting_deposit"), PAID("paid"), PAYMENT_FAILED("payment_failed"),
	PREPARING("preparing"), IN_TRANSIT("in_transit"), DELIVERED("delivered"), CONFIRMED("confirmed"), CANCELLED("cancelled"),
	REFUNDED("refunded"), RETURN_REQUESTED("return_requested"), RETURN_COLLECTED("return_collected"),
	EXCHANGE_REQUESTED("exchange_requested"), EXCHANGE_COLLECTED("exchange_collected"),
	EXCHANGE_PAYMENT_PENDING("exchange_payment_pending"), EXCHANGE_SHIPPED("exchange_shipped");

	private final String code;

	OrderStatus(String code) {
		this.code = code;
	}

	public String code() {
		return code;
	}

	/** 스펙 5.2 의 허용 25쌍. 나머지 231쌍은 거부다. */
	private Set<OrderStatus> next() {
		return switch (this) {
			case PAYMENT_PENDING -> EnumSet.of(PAID, PAYMENT_FAILED, AWAITING_DEPOSIT);
			case AWAITING_DEPOSIT -> EnumSet.of(PAID, PAYMENT_FAILED);
			case PAID -> EnumSet.of(PREPARING, CANCELLED);
			case PREPARING -> EnumSet.of(IN_TRANSIT, CANCELLED);
			case IN_TRANSIT -> EnumSet.of(DELIVERED, REFUNDED);
			case DELIVERED -> EnumSet.of(CONFIRMED, REFUNDED, RETURN_REQUESTED, EXCHANGE_REQUESTED);
			case RETURN_REQUESTED -> EnumSet.of(RETURN_COLLECTED, DELIVERED);
			case RETURN_COLLECTED -> EnumSet.of(REFUNDED, DELIVERED);
			case EXCHANGE_REQUESTED -> EnumSet.of(EXCHANGE_COLLECTED, DELIVERED);
			case EXCHANGE_COLLECTED -> EnumSet.of(EXCHANGE_SHIPPED, EXCHANGE_PAYMENT_PENDING);
			case EXCHANGE_PAYMENT_PENDING -> EnumSet.of(EXCHANGE_SHIPPED);
			case EXCHANGE_SHIPPED -> EnumSet.of(DELIVERED);
			case PAYMENT_FAILED, CONFIRMED, CANCELLED, REFUNDED -> EnumSet.noneOf(OrderStatus.class);
		};
	}

	public boolean canMove(OrderStatus to) {
		return next().contains(to);
	}

	/** 종료 상태(결제실패·구매확정·취소·환불) — 나가는 전이가 없다. */
	public boolean terminal() {
		return next().isEmpty();
	}

	/**
	 * 비교-교환 전이 한 문장(스펙 2.4). 부르는 쪽의 트랜잭션에서 돈다. 표 밖이면 코드 결함이다. 다른 트랜잭션이 먼저 바꿨으면 0행 — 거짓이고,
	 * 부른 쪽이 409 로 바꾼다.
	 */
	public static boolean move(JdbcClient jdbc, UUID id, OrderStatus from, OrderStatus to) {
		if (!from.canMove(to)) {
			throw new IllegalStateException(from + " → " + to);
		}
		return jdbc.sql("UPDATE orders SET status = ?, updated_at = now() WHERE id = ? AND status = ?")
			.params(to.code(), id, from.code())
			.update() == 1;
	}
}
