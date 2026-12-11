package dev.ondolithj.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** 재기동은 컨텍스트마다 한 번(3-A1 스펙 A1-6, P3A1-8). 동작을 가짜로 넘겨 센다. */
class RestartTest {

	@Test
	void P3A1_8_두_번_불러도_동작은_한_번이고_둘째는_거짓이며_비데몬_스레드다() throws Exception {
		CountDownLatch ran = new CountDownLatch(1);
		AtomicInteger count = new AtomicInteger();
		AtomicReference<Boolean> daemon = new AtomicReference<>();
		AtomicReference<String> name = new AtomicReference<>();
		Restart restart = new Restart(() -> {
			daemon.set(Thread.currentThread().isDaemon());
			name.set(Thread.currentThread().getName());
			count.incrementAndGet();
			ran.countDown();
		});
		assertThat(restart.request()).isTrue();
		assertThat(restart.request()).isFalse();
		assertThat(ran.await(5, TimeUnit.SECONDS)).isTrue();
		assertThat(count.get()).isEqualTo(1);
		assertThat(daemon.get()).isFalse();
		assertThat(name.get()).isEqualTo("ondolith-restart");
	}
}
