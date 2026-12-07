package dev.ondolithj.mail;

import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.Seal;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 메일 발송 큐(1-E 스펙 6.3): 스레드 하나·상한 있는 FIFO·세 번 시도. 넣는 쪽은 커밋 뒤에 부르고, 응답은 넘쳐도 바뀌지 않는다.
 * {@code Executor} 를 구현하지 않는다 — {@code Executor} 빈이 있으면 Boot 의 {@code applicationTaskExecutor} 가 사라진다(1-E2 계획 해석 6).
 * 로그·행에는 종류·시도 수·분류·코드만 싣는다(받는 주소·본문·링크·서버 문장·예외 없음).
 */
@Component
public class MailQueue implements DisposableBean {

	private static final Logger log = LoggerFactory.getLogger(MailQueue.class);

	/** {@code key()} 는 요약·로그의 종류 낱말(3.6). {@code recordsDrop} 은 넘침을 행으로 남기는 관리자 동작(I-2). */
	public enum Kind {

		PASSWORD_RESET("password_reset", false), PASSWORD_RESET_FORCED("password_reset_forced", true),
		ACCOUNT_CREATED("account_created", true), SIGNUP_LINK("signup_link", false),
		SIGNUP_EXISTS("signup_exists", false), SIGNUP_VERIFY("signup_verify", false);

		private final String key;

		private final boolean recordsDrop;

		Kind(String key, boolean recordsDrop) {
			this.key = key;
			this.recordsDrop = recordsDrop;
		}

		public String key() {
			return key;
		}

		public boolean recordsDrop() {
			return recordsDrop;
		}
	}

	/** 한 통. {@code toString} 은 받는 계정 id 만 보인다(5.2). */
	public record Letter(UUID userId, String to, String subject, String body) {

		@Override
		public String toString() {
			return "Letter[userId=" + userId + "]";
		}
	}

	private final SmtpTransport transport;

	private final MailSettings settings;

	private final Seal seal;

	private final OperationLog oplog;

	private final Duration[] retryDelays;

	private final Duration exchangeTimeout;

	private final ThreadPoolExecutor executor;

	MailQueue(SmtpTransport transport, MailSettings settings, Seal seal, OperationLog oplog,
			@Value("${ondolithj.mail.retry-delays:1s,2s}") Duration[] retryDelays,
			@Value("${ondolithj.mail.queue-capacity:100}") int capacity,
			@Value("${ondolithj.mail.exchange-timeout:30s}") Duration exchangeTimeout) {
		this.transport = transport;
		this.settings = settings;
		this.seal = seal;
		this.oplog = oplog;
		this.retryDelays = retryDelays;
		this.exchangeTimeout = exchangeTimeout;
		// 데몬 — 컨텍스트가 닫힌 뒤 JVM 종료를 막지 않는다. 기본 거부 정책(넘치면 던짐)을 enqueue 가 받는다
		this.executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(capacity),
				Thread.ofPlatform().daemon().name("mail-sender").factory());
	}

	/**
	 * 일감 하나를 넣는다. {@code letter} 는 사이트 이름(행이 없으면 빈 값)을 받아 편지를 만든다 — 비면 보내지 않는다. 발송 스레드에서
	 * 돈다. {@code target} 은 관리자 동작의 받는 계정 id(넘침·보낼 때 설정 없음의 행), 익명 일감은 null.
	 */
	public void enqueue(Kind kind, UUID target, Function<String, Optional<Letter>> letter) {
		try {
			executor.execute(() -> {
				try {
					deliver(kind, target, letter);
				}
				// 예외·메시지·스택을 남기지 않는다 — 주소가 섞일 수 있다(해석 8). 스레드는 다음 일감을 받는다
				catch (RuntimeException e) {
					log.error("메일 일감이 실패했습니다: 종류 {}", kind.key());
				}
			});
		}
		catch (RejectedExecutionException e) {
			log.warn("메일 큐가 넘쳐 버렸습니다: 종류 {}", kind.key());
			if (kind.recordsDrop() && target != null) {
				oplog.recordSystem(OperationLog.Action.MAIL_FAILED, target.toString(), kind.key() + " dropped");
			}
		}
	}

	private void deliver(Kind kind, UUID target, Function<String, Optional<Letter>> letter) {
		// 설정을 먼저 본다 — 비었으면 편지를 만들지 않는다(P-104 는 계정을 찾지도, 토큰을 발급하지도 않는다. 해석 7)
		Map<String, String> values = settings.read();
		Optional<SmtpTransport.Config> config = MailSettings.config(values, seal);
		if (config.isEmpty()) {
			failed(kind, target, 0, "other", null);
			return;
		}
		Optional<Letter> made = letter.apply(values.getOrDefault("site.name", ""));
		if (made.isEmpty()) {
			return;
		}
		Letter m = made.get();
		for (int attempt = 1;; attempt++) {
			SmtpTransport.Result r = transport.send(config.get(), m.to(), m.subject(), m.body());
			// 종료(shutdownNow)의 인터럽트 — 재시작으로 사라진 메일과 같게 다룬다(행 없음)
			if (r.sent() || Thread.currentThread().isInterrupted()) {
				return;
			}
			if (attempt > retryDelays.length) {
				failed(kind, m.userId(), attempt, r.category(), r.code());
				return;
			}
			try {
				// 대기는 일감 안에서 잔다 — 장벽이 재시도까지 기다린다
				Thread.sleep(retryDelays[attempt - 1]);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return;
			}
		}
	}

	private void failed(Kind kind, UUID target, int attempts, String category, String code) {
		log.error("메일 발송 실패: 종류 {} 시도 {} 분류 {} 코드 {}", kind.key(), attempts, category, code == null ? "-" : code);
		if (target != null) {
			oplog.recordSystem(OperationLog.Action.MAIL_FAILED, target.toString(),
					kind.key() + " " + category + (code == null ? "" : " " + code));
		}
	}

	/** 큐를 버리고 진행 중인 한 통만 교환 마감까지 기다린다(6.3 재시작). */
	@Override
	public void destroy() throws InterruptedException {
		executor.shutdownNow();
		executor.awaitTermination(exchangeTimeout.plusSeconds(1).toMillis(), TimeUnit.MILLISECONDS);
	}
}
