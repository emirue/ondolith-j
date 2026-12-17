package dev.ondolithj.auth;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 메모리 안 고정 창 셈(ondolith D15 4.3-2: 재시작 때 초기화는 받아들인다). 창이 바뀌면 지난 창의 셈을 통째로 버리므로
 * 메모리는 한 창 동안 본 키 수까지만 쓴다. 키가 {@code maxKeys} 개에 닿으면 새 키는 넣지 않고 막는다(닫힌 쪽).
 * ponytail: 전역 잠금 하나. 단일 인스턴스·요청 수가 적어 충분하다 — 경합이 보이면 키별 원자 셈으로 바꾼다.
 * ponytail: 시간 창 키 상한 10,000 은 정책값이다 — Phase 1 끝 측정에서 본다.
 * ponytail: 한 버킷이 아니라 한 인스턴스가 상한을 센다(버킷들이 함께 쓴다) — 버킷마다 상한이 필요하면 버킷마다 인스턴스.
 */
public final class RateLimiter {

	public record Decision(boolean allowed, long retryAfterSeconds) {
	}

	private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

	private final Clock clock;

	private final long windowMs;

	private final int maxKeys;

	private final boolean openWhenFull;

	private boolean warned;

	private long window = Long.MIN_VALUE;

	private Map<String, Integer> counts = new HashMap<>();

	public RateLimiter(Clock clock) {
		this(clock, Duration.ofMinutes(1), Integer.MAX_VALUE);
	}

	public RateLimiter(Clock clock, Duration window, int maxKeys) {
		this(clock, window, maxKeys, false);
	}

	/** openWhenFull: 키가 상한에 닿으면 새 키를 막지 않고 세지 않은 채 통과시킨다. 다른 한도를 이미 지난 요청에 덧대는 제한기만 쓴다. */
	public RateLimiter(Clock clock, Duration window, int maxKeys, boolean openWhenFull) {
		this.openWhenFull = openWhenFull;
		this.clock = clock;
		this.windowMs = window.toMillis();
		this.maxKeys = maxKeys;
	}

	public synchronized Decision hit(String key, int limit) {
		long now = clock.millis();
		long current = Math.floorDiv(now, windowMs);
		if (current != window) {
			window = current;
			counts = new HashMap<>();
			warned = false;
		}
		long untilNext = (current + 1) * windowMs - now;
		Decision wait = new Decision(false, Math.max(1, (untilNext + 999) / 1000));
		if (counts.size() >= maxKeys && !counts.containsKey(key)) {
			if (openWhenFull) {
				return new Decision(true, 0);
			}
			if (!warned) {
				warned = true;
				log.warn("시간 창 키가 상한에 닿았습니다. 새 키는 창이 끝날 때까지 막습니다");
			}
			return wait;
		}
		return counts.merge(key, 1, Integer::sum) <= limit ? new Decision(true, 0) : wait;
	}
}
