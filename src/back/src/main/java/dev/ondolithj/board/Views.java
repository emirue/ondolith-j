package dev.ondolithj.board;

import dev.ondolithj.auth.RateLimiter;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 조회수(Phase 2 스펙 3.4, BQ21). 보기가 글을 돌려줄 때만 (IP, 글) 키를 한 시간 창으로 한 번 거른 뒤 메모리에 더하고, 30초마다 글당 한 번
 * 쓴다. 쿠키를 쓰지 않는다. 제한기는 전용 인스턴스다 — 가입·재설정의 hourlyLimiter 와 키 상한을 함께 세면 조회 크롤러 하나가 한 시간 동안
 * 가입을 막는다(S-10). 키 상한에 닿으면 세지 않는다. 응답의 조회수는 DB 값이다(최대 30초 늦다).
 * ponytail: 비정상 종료 때 최대 30초 몫을 잃는다 — 조회수는 정확성 요구가 낮다. 문제가 되면 간격을 줄인다.
 * ponytail: IP 키는 ClientIp.key 이고, origin.secret 이 없으면 CloudFront 뒤에서 한 IP 로 뭉친다(D86 1.12, 4-A RA-2) — 배포에서 켠다.
 */
@Component
class Views implements DisposableBean {

	private static final Logger log = LoggerFactory.getLogger(Views.class);

	final RateLimiter limiter = new RateLimiter(Clock.systemUTC(), Duration.ofHours(1), 20_000);

	// merge·remove 는 키마다 원자적이다 — 꺼내는 사이에 더해진 셈은 다음 차례로 남는다
	private final ConcurrentHashMap<UUID, Long> counts = new ConcurrentHashMap<>();

	private final JdbcClient jdbc;

	private final ScheduledExecutorService timer = Executors
		.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("view-flush").factory());

	Views(JdbcClient jdbc) {
		this.jdbc = jdbc;
		timer.scheduleWithFixedDelay(this::flush, 30, 30, TimeUnit.SECONDS);
	}

	void hit(String ip, UUID postId) {
		if (limiter.hit(ip + "|" + postId, 1).allowed()) {
			counts.merge(postId, 1L, Long::sum);
		}
	}

	/** 글마다 꺼내 UPDATE 한 문장. ponytail: 30초에 읽힌 글이 수천이면 unnest 한 문장으로 묶는다. */
	void flush() {
		try {
			for (UUID id : counts.keySet()) {
				Long n = counts.remove(id);
				if (n != null) {
					jdbc.sql("UPDATE posts SET view_count = view_count + ? WHERE id = ?").params(n, id).update();
				}
			}
		}
		catch (RuntimeException e) {
			// 꺼낸 글 하나의 셈은 버린다(해석 9). 남은 글은 다음 차례에 쓴다. 던지면 타이머가 멈추므로 삼킨다
			log.warn("조회수를 쓰지 못했습니다", e);
		}
	}

	@Override
	public void destroy() throws InterruptedException {
		timer.shutdown();
		timer.awaitTermination(5, TimeUnit.SECONDS);
		flush();
	}
}
