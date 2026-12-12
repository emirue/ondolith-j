package dev.ondolithj.commerce.cart;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 비회원 장바구니 정리(3-B 스펙 B-13, 2.5). 마지막 담기·병합 뒤 7일이 지난 비회원 장바구니를 한 시간마다 지운다(Views 꼴 — 데몬 스레드 하나).
 * 줄은 CASCADE 로 간다. 회원 장바구니는 지우지 않는다. shop 컨텍스트에만 있어 cms 인 동안에는 돌지 않는다.
 */
@Component
class CartSweep implements DisposableBean {

	private static final Logger log = LoggerFactory.getLogger(CartSweep.class);

	private final JdbcClient jdbc;

	private final ScheduledExecutorService timer = Executors
		.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("cart-sweep").factory());

	CartSweep(JdbcClient jdbc) {
		this.jdbc = jdbc;
		timer.scheduleWithFixedDelay(this::sweep, 1, 1, TimeUnit.HOURS);
	}

	// ponytail: 한 문장으로 다 지운다 — 행이 수십만이면 묶음으로 나눈다
	void sweep() {
		try {
			jdbc.sql("DELETE FROM carts WHERE user_id IS NULL AND updated_at < now() - interval '7 days'").update();
		}
		catch (RuntimeException e) {
			// 던지면 타이머가 멈추므로 삼킨다
			log.warn("비회원 장바구니를 정리하지 못했습니다: {}", e.getClass().getSimpleName());
		}
	}

	@Override
	public void destroy() throws InterruptedException {
		timer.shutdown();
		timer.awaitTermination(5, TimeUnit.SECONDS);
	}
}
