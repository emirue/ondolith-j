package dev.ondolithj.commerce.payment;

import dev.ondolithj.commerce.order.OrderStatus;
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
 * 결제대기 만료(3-D 스펙 PD-21, 2.4). 생성 10분이 지나도 결제되지 않은 주문을 1분마다 payment_failed 로 내리고 재고를 돌려준다(CartSweep 꼴 — 데몬
 * 스레드 하나). 주문마다 따로 트랜잭션이다: 주문 행 잠금(상태 술어 — 기다린 뒤 새 판으로 다시 본다) → 진행 중 결제 재확인 → 전이 → 상품 id 순 KEY SHARE
 * → 조합 id 순 잠금 → 증감 한 문장. 재고는 전이가 참인 트랜잭션에서만 돌아온다 — 승인 선점과 겹쳐도 두 번 풀리지 않는다.
 * ponytail: 한 건이 늘 실패해도 다음 건으로 간다. 늘 실패하는 100건이 앞줄을 채우면 뒤가 밀린다 — 그때 확인 시각 칸을 더한다.
 */
@Component
class PaymentExpiry implements DisposableBean {

	private static final Logger log = LoggerFactory.getLogger(PaymentExpiry.class);

	// 고르기(잠금 없음). 경계는 승인의 창(created_at > … − 10분)과 짝이다
	static final String PICK = "SELECT o.id FROM orders o WHERE o.status = 'payment_pending' "
			+ "AND o.created_at <= clock_timestamp() - interval '10 minutes' "
			+ "AND NOT EXISTS (SELECT 1 FROM payments p WHERE p.order_id = o.id AND p.kind = 'order' AND p.status = 'pending') "
			+ "ORDER BY o.created_at LIMIT 100";

	private static final String LOCK = "SELECT id FROM orders WHERE id = ? AND status = 'payment_pending' FOR NO KEY UPDATE";

	private static final String BUSY = "SELECT EXISTS (SELECT 1 FROM payments WHERE order_id = ? AND kind = 'order' AND status = 'pending')";

	// 상품을 먼저 — 상품 지우기(상품 FOR UPDATE → CASCADE 조합)와 상품 행에서 줄을 선다(14절 M-1)
	private static final String LOCK_PRODUCTS = "SELECT p.id FROM products p WHERE p.id IN (SELECT product_id FROM order_items "
			+ "WHERE order_id = ?) ORDER BY p.id FOR KEY SHARE";

	private static final String LOCK_VARIANTS = "SELECT v.id FROM product_variants v WHERE v.id IN (SELECT variant_id FROM order_items "
			+ "WHERE order_id = ?) ORDER BY v.id FOR NO KEY UPDATE";

	private static final String RESTORE = "UPDATE product_variants v SET stock = v.stock + i.q FROM (SELECT variant_id, "
			+ "sum(quantity)::int AS q FROM order_items WHERE order_id = ? GROUP BY variant_id) i WHERE v.id = i.variant_id";

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final ScheduledExecutorService timer = Executors
		.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("payment-expiry").factory());

	PaymentExpiry(JdbcClient jdbc, TransactionTemplate tx) {
		this.jdbc = jdbc;
		this.tx = tx;
		timer.scheduleWithFixedDelay(this::sweep, 1, 1, TimeUnit.MINUTES);
	}

	void sweep() {
		List<UUID> ids;
		try {
			ids = jdbc.sql(PICK).query(UUID.class).list();
		}
		catch (RuntimeException e) {
			// 던지면 타이머가 멈추므로 삼킨다
			log.warn("결제대기 만료 실패: {}", e.getClass().getSimpleName());
			return;
		}
		for (UUID id : ids) {
			try {
				tx.executeWithoutResult(status -> expire(id));
			}
			catch (RuntimeException e) {
				log.warn("결제대기 만료 실패: {}", e.getClass().getSimpleName());
			}
		}
	}

	/** 0행(이미 바뀜)·진행 중 결제·전이 거짓이면 그 자리에서 끝 — 쓴 것이 없다. */
	private void expire(UUID id) {
		if (jdbc.sql(LOCK).param(id).query(UUID.class).optional().isEmpty()) {
			return;
		}
		if (Boolean.TRUE.equals(jdbc.sql(BUSY).param(id).query(Boolean.class).single())) {
			return;
		}
		if (!OrderStatus.move(jdbc, id, OrderStatus.PAYMENT_PENDING, OrderStatus.PAYMENT_FAILED)) {
			return;
		}
		jdbc.sql(LOCK_PRODUCTS).param(id).query(UUID.class).list();
		jdbc.sql(LOCK_VARIANTS).param(id).query(UUID.class).list();
		jdbc.sql(RESTORE).param(id).update();
	}

	@Override
	public void destroy() throws InterruptedException {
		timer.shutdown();
		timer.awaitTermination(5, TimeUnit.SECONDS);
	}
}
