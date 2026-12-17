package dev.ondolithj.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class RateLimiterTest {

	/** 시험이 돌리는 시계. */
	static final class FakeClock extends Clock {

		long millis;

		FakeClock(long millis) {
			this.millis = millis;
		}

		@Override
		public long millis() {
			return millis;
		}

		@Override
		public Instant instant() {
			return Instant.ofEpochMilli(millis);
		}

		@Override
		public java.time.ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(java.time.ZoneId zone) {
			return this;
		}
	}

	@Test
	void 한도까지_허용하고_넘으면_창이_끝날_때까지_기다리라고_한다() {
		FakeClock clock = new FakeClock(60_000L * 1000 + 15_000); // 창 시작 15초 뒤
		RateLimiter limiter = new RateLimiter(clock);
		for (int i = 0; i < 10; i++) {
			assertThat(limiter.hit("k", 10).allowed()).isTrue();
		}
		RateLimiter.Decision d = limiter.hit("k", 10);
		assertThat(d.allowed()).isFalse();
		assertThat(d.retryAfterSeconds()).isEqualTo(45);
	}

	@Test
	void 창이_바뀌면_회복한다() {
		FakeClock clock = new FakeClock(60_000L * 1000 + 59_000);
		RateLimiter limiter = new RateLimiter(clock);
		assertThat(limiter.hit("k", 1).allowed()).isTrue();
		assertThat(limiter.hit("k", 1).allowed()).isFalse();
		clock.millis += 1_000;
		assertThat(limiter.hit("k", 1).allowed()).isTrue();
	}

	@Test
	void 키는_서로_독립이다() {
		RateLimiter limiter = new RateLimiter(new FakeClock(0));
		assertThat(limiter.hit("a", 1).allowed()).isTrue();
		assertThat(limiter.hit("a", 1).allowed()).isFalse();
		assertThat(limiter.hit("b", 1).allowed()).isTrue();
	}

	@Test
	void 동시에_두드려도_정확히_한도만_허용한다() throws Exception {
		RateLimiter limiter = new RateLimiter(new FakeClock(0));
		AtomicInteger allowed = new AtomicInteger();
		CountDownLatch go = new CountDownLatch(1);
		try (ExecutorService pool = Executors.newFixedThreadPool(16)) {
			for (int i = 0; i < 100; i++) {
				pool.submit(() -> {
					go.await();
					if (limiter.hit("k", 50).allowed()) {
						allowed.incrementAndGet();
					}
					return null;
				});
			}
			go.countDown();
		}
		assertThat(allowed.get()).isEqualTo(50);
	}

	@Test
	void IP_한도를_넘은_로그인은_계정_키를_세지_않는다() {
		RateLimiter limiter = new RateLimiter(new FakeClock(0));
		RateLimitProperties limits = new RateLimitProperties(1, 1, 60, 5, 5, 3, 5, 3, 60, 10, 60, 10, 10, 5, 5, 10, 5, 3, 120, 10, 300, 20);
		assertThat(LoginController.limit(limiter, limits, "10.0.0.1", "a@ondolith.test")).isEmpty();
		assertThat(LoginController.limit(limiter, limits, "10.0.0.1", "b@ondolith.test")).isPresent(); // IP 에서 막힘
		// b 는 세지 않았으므로 다른 IP 에서 b 의 첫 시도는 허용된다
		assertThat(LoginController.limit(limiter, limits, "10.0.0.2", "b@ondolith.test")).isEmpty();
	}

	@Test
	void 시간_창은_59분_59초까지_한도를_지키고_1시간에_풀린다() {
		FakeClock clock = new FakeClock(3_600_000L * 1000);
		RateLimiter limiter = new RateLimiter(clock, Duration.ofHours(1), 10_000);
		for (int i = 0; i < 5; i++) {
			assertThat(limiter.hit("k", 5).allowed()).as("허용 %d", i + 1).isTrue();
		}
		RateLimiter.Decision d = limiter.hit("k", 5);
		assertThat(d.allowed()).isFalse();
		assertThat(d.retryAfterSeconds()).isEqualTo(3600);
		clock.millis += 3_599_000;
		d = limiter.hit("k", 5);
		assertThat(d.allowed()).isFalse();
		assertThat(d.retryAfterSeconds()).isEqualTo(1);
		clock.millis += 1_000;
		assertThat(limiter.hit("k", 5).allowed()).isTrue();
	}

	@Test
	void 상한을_채운_뒤_새_키는_막히고_있는_키는_한도까지_센다(CapturedOutput out) {
		FakeClock clock = new FakeClock(3_600_000L * 1000);
		RateLimiter limiter = new RateLimiter(clock, Duration.ofHours(1), 2);
		assertThat(limiter.hit("secret-key-a", 3).allowed()).isTrue();
		assertThat(limiter.hit("secret-key-b", 3).allowed()).isTrue();
		RateLimiter.Decision c = limiter.hit("secret-key-c", 3);
		assertThat(c.allowed()).isFalse();
		assertThat(c.retryAfterSeconds()).isEqualTo(3600);
		assertThat(limiter.hit("secret-key-d", 3).allowed()).isFalse();
		// 있는 키는 상한과 상관없이 한도까지 센다
		assertThat(limiter.hit("secret-key-a", 3).allowed()).isTrue();
		assertThat(limiter.hit("secret-key-a", 3).allowed()).isTrue();
		assertThat(limiter.hit("secret-key-a", 3).allowed()).isFalse();
		assertThat(warnLines(out)).isEqualTo(1);
		assertThat(out.getAll()).doesNotContain("secret-key");
		// 창이 바뀌면 지도가 비어 새 키가 들어가고, 그 창에서 다시 상한에 닿으면 한 줄이 는다
		clock.millis += 3_600_000;
		assertThat(limiter.hit("secret-key-c", 3).allowed()).isTrue();
		assertThat(limiter.hit("secret-key-e", 3).allowed()).isTrue();
		assertThat(limiter.hit("secret-key-f", 3).allowed()).isFalse();
		assertThat(limiter.hit("secret-key-g", 3).allowed()).isFalse();
		assertThat(warnLines(out)).isEqualTo(2);
		assertThat(out.getAll()).doesNotContain("secret-key");
	}

	private static long warnLines(CapturedOutput out) {
		return out.getAll().lines().filter(l -> l.contains("시간 창 키가 상한에 닿았습니다")).count();
	}

	@Test
	void 분_창과_시간_창은_셈을_나누지_않는다() {
		FakeClock clock = new FakeClock(3_600_000L * 1000);
		RateLimiter minute = new RateLimiter(clock);
		RateLimiter hour = new RateLimiter(clock, Duration.ofHours(1), 10_000);
		assertThat(minute.hit("k", 1).allowed()).isTrue();
		assertThat(minute.hit("k", 1).allowed()).isFalse();
		assertThat(hour.hit("k", 1).allowed()).isTrue();
	}

	/** 4-B: 올리기 IP 키 제한기는 메모리를 1만 키로 묶고, 가득 차면 새 IP 는 통과시킨다(계정 한도는 이미 지난 요청이다). */
	@Test
	void 올리기_IP_제한기는_1만_키까지만_기억하고_넘는_새_키는_통과시킨다() {
		RateLimiter ips = new AuthConfig().uploadIpLimiter();
		for (int i = 0; i < 10_000; i++) {
			assertThat(ips.hit("ip:" + i, 1).allowed()).isTrue();
		}
		// 상한 밖의 키는 기억하지 않으므로 몇 번을 와도 통과한다 — 기억했다면 둘째가 한도 1 에 걸린다
		assertThat(ips.hit("ip:over", 1).allowed()).isTrue();
		assertThat(ips.hit("ip:over", 1).allowed()).isTrue();
		// 이미 기억한 키는 그대로 센다
		assertThat(ips.hit("ip:0", 1).allowed()).isFalse();
	}
}
