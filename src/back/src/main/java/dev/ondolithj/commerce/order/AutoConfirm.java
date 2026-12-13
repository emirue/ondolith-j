package dev.ondolithj.commerce.order;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 자동 구매확정(3-F 스펙 PF-16, 2.7 #4·5). 배송완료 뒤 A-512 일수가 지난 주문을 1분마다 구매확정으로 옮긴다(PaymentExpiry 꼴 — 데몬 스레드 하나).
 * 회차마다 설정을 읽고 깨졌으면 그 회차를 통째로 건너뛴다 — 확정은 환불·반품 길을 닫으므로 늦게 확정하는 쪽이 안전하다. 주문마다 따로 트랜잭션이고,
 * 잠금에서 같은 술어(상태 + 시각)를 다시 본다 — 고른 뒤 잠그기 전에 상태·시각이 바뀌면 확정하지 않는다. 사건이 아니라 조건으로 고르므로 놓친 회차는
 * 다음 회차가 줍는다. 작업 로그는 남기지 않는다(PF-21).
 * ponytail: 한 건이 늘 실패해도 다음 건으로 간다. 늘 실패하는 100건이 delivered_at 차례의 앞줄을 채우면 뒤가 굶는다(PaymentExpiry 와 같은 한계) —
 * 보이면 확인 시각 칸을 더한다(3-E DepositExpiry 꼴).
 */
@Component
class AutoConfirm implements DisposableBean {

	private static final Logger log = LoggerFactory.getLogger(AutoConfirm.class);

	// 고르기(잠금 없음). delivered_at 이 NULL 인 행(SQL 로만 생긴다)은 고르지 않는다 — 부분 색인 orders_delivered_idx
	static final String PICK = "SELECT id FROM orders WHERE status = 'delivered' AND delivered_at <= clock_timestamp() - ? * interval '1 day' "
			+ "AND NOT EXISTS (SELECT 1 FROM refunds r WHERE r.order_id = orders.id AND r.status IN ('requested', 'sent')) "
			+ "ORDER BY delivered_at, id LIMIT 100";

	private static final String LOCK = "SELECT id FROM orders WHERE id = ? AND status = 'delivered' "
			+ "AND delivered_at <= clock_timestamp() - ? * interval '1 day' FOR NO KEY UPDATE";

	// 3-H1 최종 검토 I-1: 반품이 거부·정산됐거나 반품 환불이 끝난 지 하루가 안 된 주문은 건너뛴다 — 반품 중에는 부분 환불이 막혀 있었다.
	// ponytail: PICK 은 거르지 않는다. 그런 주문이 앞줄 100건을 채우면 뒤가 길어야 하루 늦는다
	private static final String RETURN_JUST_CLOSED = "SELECT EXISTS (SELECT 1 FROM returns t LEFT JOIN refunds f ON f.return_id = t.id "
			+ "WHERE t.order_id = ? AND (t.status IN ('rejected', 'settled') AND t.updated_at > clock_timestamp() - interval '1 day' "
			+ "OR f.done_at > clock_timestamp() - interval '1 day'))";

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final ScheduledExecutorService timer = Executors
		.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("auto-confirm").factory());

	AutoConfirm(JdbcClient jdbc, TransactionTemplate tx) {
		this.jdbc = jdbc;
		this.tx = tx;
		timer.scheduleWithFixedDelay(this::sweep, 1, 1, TimeUnit.MINUTES);
	}

	void sweep() {
		int days;
		List<UUID> ids;
		try {
			days = PolicyController.autoConfirmDays(jdbc);
			// 3-H PH-15: 반품 기간 안에 확정하면 반품 길이 닫힌다 — 저장은 교차 검사가 막고, SQL 로 생긴 값은 깨진 설정과 같다(검토 M-3)
			if (days <= PolicyController.returnDays(jdbc)) {
				throw new IllegalStateException("구매확정 기간이 반품 기간 이하입니다");
			}
			ids = jdbc.sql(PICK).param(days).query(UUID.class).list();
		}
		catch (IllegalStateException e) {
			log.warn("자동 구매확정 건너뜀: 설정 값이 올바르지 않습니다");
			return;
		}
		catch (RuntimeException e) {
			// 던지면 타이머가 멈추므로 삼킨다
			log.warn("자동 구매확정 실패: {}", e.getClass().getSimpleName());
			return;
		}
		for (UUID id : ids) {
			try {
				tx.executeWithoutResult(status -> confirm(id, days));
			}
			catch (RuntimeException e) {
				log.warn("자동 구매확정 실패: {}", e.getClass().getSimpleName());
			}
		}
	}

	/**
	 * 잠금 술어가 0행(이미 바뀜)이거나 열린 환불·방금 닫힌 반품이 있으면 그 자리에서 끝. 둘은 잠금 뒤의 새 문장으로 본다 — 잠금 문장의 술어는 기다리기 전의
	 * 스냅샷이라, 주문을 쥔 채 커밋된 환불 접수(주문 행은 바꾸지 않는다)를 보지 못한다(3-G Ruling 1).
	 */
	private void confirm(UUID id, int days) {
		if (jdbc.sql(LOCK).params(id, days).query(UUID.class).optional().isEmpty()
				|| jdbc.sql(OrdersController.OPEN_REFUND).param(id).query(Boolean.class).single()
				|| jdbc.sql(RETURN_JUST_CLOSED).param(id).query(Boolean.class).single()) {
			return;
		}
		OrderStatus.move(jdbc, id, OrderStatus.DELIVERED, OrderStatus.CONFIRMED);
	}

	@Override
	public void destroy() throws InterruptedException {
		timer.shutdown();
		timer.awaitTermination(5, TimeUnit.SECONDS);
	}
}
