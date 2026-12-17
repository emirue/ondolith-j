package example.site;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * 시험용 문자 로그인(사이트 확장 스펙 4절 PR3 고정물): 시험 표의 번호만 허락하는 Lookup 과 문자를 보내지 않고 붙잡아 두는 발송 함수. 시험끼리 컨텍스트를 함께 쓰므로
 * 시험마다 다른 번호를 쓴다. 번호는 누가 봐도 가짜인 010-0000-xxxx 꼴이다.
 */
@Component
public class ExamplePhones {

	/** 허락한 번호(정규화한 꼴) → 대상. */
	public final Map<String, String> subjects = new ConcurrentHashMap<>();

	/** Lookup 이 던지는 번호. 예외 문구에 번호를 담는다(코어가 가리는지 본다). */
	public final Set<String> lookupFails = ConcurrentHashMap.newKeySet();

	/** 발송이 던지는 번호. 예외 문구에 번호와 문자 내용(인증번호)을 담는다. */
	public final Set<String> sendFails = ConcurrentHashMap.newKeySet();

	/** 이 번호의 Lookup 은 풀어 줄 때까지 멈춘다(대기열 시험). entered 는 멈춘 자리에 닿았다는 표시다. */
	public final Map<String, CountDownLatch> hold = new ConcurrentHashMap<>();

	public final CountDownLatch entered = new CountDownLatch(1);

	public final Map<String, AtomicInteger> lookups = new ConcurrentHashMap<>();

	private final Map<String, BlockingQueue<String>> inbox = new ConcurrentHashMap<>();

	public Optional<String> subject(String phone) {
		lookups.computeIfAbsent(phone, p -> new AtomicInteger()).incrementAndGet();
		CountDownLatch wait = hold.get(phone);
		if (wait != null) {
			entered.countDown();
			try {
				wait.await(30, TimeUnit.SECONDS);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}
		if (lookupFails.contains(phone)) {
			throw new IllegalStateException("시험 Lookup 실패: " + phone);
		}
		return Optional.ofNullable(subjects.get(phone));
	}

	public void send(String to, String text) throws Exception {
		if (sendFails.contains(to)) {
			throw new java.io.IOException("시험 발송 실패: " + to + " 에 「" + text + "」");
		}
		inbox.computeIfAbsent(to, t -> new LinkedBlockingQueue<>()).add(text);
	}

	/** to 로 붙잡힌 다음 문자. 시한 안에 없으면 null. */
	public String next(String to, long seconds) throws InterruptedException {
		return inbox.computeIfAbsent(to, t -> new LinkedBlockingQueue<>()).poll(seconds, TimeUnit.SECONDS);
	}

	/** 지금까지 붙잡힌 to 의 문자 수(가져가지 않는다). */
	public int waiting(String to) {
		return inbox.computeIfAbsent(to, t -> new LinkedBlockingQueue<>()).size();
	}
}
