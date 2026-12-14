package dev.ondolithj.commerce.payment;

import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.commerce.payment.PaymentGateway.WebhookCheck;
import dev.ondolithj.commerce.payment.PaymentGateway.WebhookEvent;
import dev.ondolithj.commerce.payment.PaymentGateway.WebhookKind;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.RequestSizeLimit;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import org.postgresql.util.PSQLException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * PG 웹훅 수신 P-905 와 처리 큐(3-E 스펙 PE-2~10·25·26, 2.1·2.2). 수신은 서명·발송 시각을 본 뒤에만 본문을 해석하고, 우리 주문·결제와 맞은 알림만
 * 기록한 뒤 곧바로 200 이다(본문은 늘 비어 있다). 결제 상태는 처리 큐가 조회 API 로만 바꾼다(PaymentLedger.settle) — 본문의 상태·금액은 쓰지
 * 않는다. 큐는 스레드 하나이고, 결과 불명·오류는 같은 스레드에서 정해진 간격으로 세 번까지 다시 시도한 뒤에만 끝 상태를 적는다. 기동 때 생성 1분 지난
 * received 행을 다시 넣는다. 세션을 읽지도 만들지도 않는다.
 * ponytail: 시도 수는 메모리에만 있다 — 재기동마다 세 번이 새로 생긴다. 넘친 행은 다음 기동까지 received 다(그동안 A-508 반영이 닫는다).
 */
@RestController
class WebhookController implements DisposableBean {

	private static final Logger log = LoggerFactory.getLogger(WebhookController.class);

	private static final String PROBLEM = "application/problem+json";

	/** 처리기 첫 줄 — 퍼센트 인코딩 경로는 필터 접두에 걸리지 않는다(14절 M-1). */
	static final int MAX_BODY = 65_536;

	/** RequestSizeLimit 의 413 과 같은 글자. */
	static final String TOO_LARGE = "요청 본문이 너무 큽니다";

	/** 거부 로그 창(PE-25). */
	private static final long WINDOW = TimeUnit.SECONDS.toNanos(10);

	/** 판정이 난 결과(done). 그 밖(다 쓴 unknown·error, mismatch·disabled)은 failed. */
	private static final Set<String> DECIDED = Set.of("paid", "awaiting_deposit", "failed", "unchanged");

	private static final BiConsumer<String, String> NONE = (pg, outcome) -> {
	};

	// 2.1 4 — 수신 트랜잭션(잠금 없음. FK 가 주문·결제에 KEY SHARE — 9절 4)
	private static final String ORDER = "SELECT id FROM orders WHERE order_no = ?";

	private static final String PAYMENT = "SELECT id FROM payments WHERE pg = 'toss' AND payment_key = ? AND order_id = ?";

	private static final String SECRETS = "SELECT id, secret FROM payments WHERE order_id = ? AND kind = 'order' AND secret IS NOT NULL";

	private static final String INSERT = "INSERT INTO webhook_events (pg, event_id, event_type, order_id, payment_id, payload) "
			+ "VALUES ('toss', ?, ?, ?, ?, ?::jsonb) ON CONFLICT (pg, event_id) DO NOTHING RETURNING id";

	// 2.2
	private static final String WORK = "SELECT w.payment_id, p.status, p.kind FROM webhook_events w JOIN payments p ON p.id = w.payment_id "
			+ "WHERE w.id = ? AND w.status = 'received'";

	private static final String FINISH = "UPDATE webhook_events SET status = ?, outcome = ?, updated_at = now() WHERE id = ? AND status = 'received'";

	private static final String STALE = "SELECT id FROM webhook_events WHERE status = 'received' "
			+ "AND created_at <= clock_timestamp() - interval '1 minute' ORDER BY created_at LIMIT ?";

	/** ok 거짓 = 400. id 가 있으면 새로 기록한 행. reason 은 로그 낱말. */
	private record Stored(boolean ok, String reason, UUID id) {
	}

	private record Work(UUID paymentId, String status, String kind) {
	}

	private record Secret(UUID id, String secret) {
	}

	/** 같은 패키지 시험이 큐가 비기를 기다린다. */
	final ThreadPoolExecutor executor;

	/** PE-25 처리기 안의 시각·셈 두 칸(this 잠금). 같은 패키지 시험이 창을 당긴다. */
	long rejectFrom = System.nanoTime() - WINDOW;

	long rejected;

	private final JdbcClient jdbc;

	private final JsonMapper json;

	private final TransactionTemplate tx;

	private final PaymentSettings settings;

	private final PaymentLedger ledger;

	private final Duration[] retryDelays;

	private final int capacity;

	WebhookController(JdbcClient jdbc, JsonMapper json, TransactionTemplate tx, PaymentSettings settings, PaymentLedger ledger,
			@Value("${ondolithj.webhook.retry-delays:2s,10s,60s}") Duration[] retryDelays,
			@Value("${ondolithj.webhook.queue-capacity:100}") int capacity) {
		this.jdbc = jdbc;
		this.json = json;
		this.tx = tx;
		this.settings = settings;
		this.ledger = ledger;
		this.retryDelays = retryDelays;
		this.capacity = capacity;
		// 데몬 — 컨텍스트가 닫힌 뒤 JVM 종료를 막지 않는다(MailQueue 꼴). 넘치면 execute 가 던진다
		this.executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(capacity),
				Thread.ofPlatform().daemon().name("webhook-worker").factory());
	}

	@PublicApi
	@PostMapping("/api/webhooks/payment/{pg}")
	@ApiResponse(responseCode = "200", description = "받았다(같은 이벤트 포함)·토스가 보냈지만 우리와 무관(처리하지 않는 종류·우리 주문의 모르는 결제 키). 응답 본문이 없다, 400 사유를 알리지 않는다", content = @Content)
	@ApiResponse(responseCode = "400", description = "확인할 수 없거나 설정이 어긋남(보안 키 없음·서명·발송 시각·꼴·우리 주문번호 없음·입금 알림 secret) — 재전송이 뜻이 있다. 본문 없음", content = @Content)
	@ApiResponse(responseCode = "404", description = "pg 가 toss 가 아님·결제 설정이 사용 중이 아님(경로가 없는 것과 같다)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "413", description = "본문 64 KiB 초과", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "500", description = "기록하지 못함(재전송이 뜻이 있다)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> receive(@PathVariable String pg, HttpServletRequest request) throws IOException {
		// 받은 바이트 그대로(PE-5 ③). @RequestBody byte[] 변환기는 세는 스트림의 초과(chunked)를 읽기 실패 400 으로 감싸므로 직접 읽는다
		byte[] b;
		try {
			b = request.getInputStream().readNBytes(MAX_BODY + 1);
		}
		catch (RequestSizeLimit.TooLarge x) {
			throw new Refused(HttpStatus.CONTENT_TOO_LARGE, TOO_LARGE);
		}
		if (b.length > MAX_BODY) {
			throw new Refused(HttpStatus.CONTENT_TOO_LARGE, TOO_LARGE);
		}
		if (!"toss".equals(pg)) {
			throw new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND);
		}
		// 서명 앞의 질의는 설정 하나다
		Map<String, String> values = settings.read();
		PaymentGateway gateway = settings.active(values)
			.map(PaymentSettings.Active::gateway)
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND));
		String key = settings.webhookKey(values).orElse(null);
		if (key == null) {
			return reject("no_key", pg, b.length);
		}
		Map<String, String> headers = new HashMap<>();
		for (String name : List.of(TossGateway.TIME_HEADER, TossGateway.SIGNATURE_HEADER)) {
			String value = request.getHeader(name);
			if (value != null) {
				headers.put(name, value);
			}
		}
		WebhookEvent e;
		switch (gateway.verifyWebhook(key, headers, b, Instant.now())) {
			case WebhookCheck.Rejected r -> {
				return reject(r.reason(), pg, b.length);
			}
			case WebhookCheck.Ignored i -> {
				log.debug("웹훅 무관: 종류 {}", i.type());
				return ResponseEntity.ok().build();
			}
			case WebhookCheck.Verified v -> e = v.event();
		}
		// 교환 차액 결제(orderId = 교환 id)는 적지 않는다 — 닫는 길은 두 「다시 확인」(3-H2 PX-12)
		if (e.orderNo() != null && Refunds.KEY.matcher(e.orderNo()).matches()) {
			log.debug("웹훅 무관: 교환 차액 결제");
			return ResponseEntity.ok().build();
		}
		if (e.orderNo() == null || !PaymentController.ORDER_NO.matcher(e.orderNo()).matches()) {
			return reject("order_no", pg, b.length);
		}
		Stored s;
		try {
			s = tx.execute(status -> store(e));
		}
		catch (DataAccessException | TransactionException x) {
			log.error("웹훅을 기록하지 못했습니다: SQLState={}", x.getMostSpecificCause() instanceof PSQLException p ? p.getSQLState() : "-");
			throw new IllegalStateException("웹훅을 기록하지 못했습니다");
		}
		if (!s.ok()) {
			return reject(s.reason(), pg, b.length);
		}
		if (s.id() == null) {
			log.debug("웹훅 기록 없음: {}", s.reason());
			return ResponseEntity.ok().build();
		}
		// 커밋 뒤 — 일감은 행 id 만 든다
		enqueue(s.id());
		return ResponseEntity.ok().build();
	}

	/** 기록 전 대조(PE-8, 잠금 없음). 본문의 금액·상태·내부 id 는 읽지 않는다. */
	private Stored store(WebhookEvent e) {
		UUID order = jdbc.sql(ORDER).param(e.orderNo()).query(UUID.class).optional().orElse(null);
		if (order == null) {
			// 서명이 맞은 진짜 알림인데 우리 주문이 없다 = 설정 어긋남(PE-6)
			return new Stored(false, "no_order", null);
		}
		UUID payment = null;
		if (e.kind() == WebhookKind.PAYMENT) {
			payment = jdbc.sql(PAYMENT).params(e.paymentKey(), order).query(UUID.class).optional().orElse(null);
			if (payment == null) {
				// 버려진 결제창의 EXPIRED 등 — 토스가 보냈지만 우리와 무관
				return new Stored(true, "unknown_key", null);
			}
		}
		else {
			List<Secret> rows = jdbc.sql(SECRETS)
				.param(order)
				.query((rs, n) -> new Secret(rs.getObject("id", UUID.class), rs.getString("secret")))
				.list();
			if (rows.isEmpty()) {
				return new Stored(false, "no_secret", null);
			}
			byte[] sent = (e.secret() == null ? "" : e.secret()).getBytes(StandardCharsets.UTF_8);
			for (Secret r : rows) {
				if (MessageDigest.isEqual(r.secret().getBytes(StandardCharsets.UTF_8), sent)) {
					payment = r.id();
				}
			}
			if (payment == null) {
				return new Stored(false, "secret", null);
			}
		}
		UUID id = jdbc.sql(INSERT)
			.params(e.eventKey(), e.type(), order, payment, PaymentController.mask(json, e.raw()))
			.query(UUID.class)
			.optional()
			.orElse(null);
		return new Stored(true, id == null ? "duplicate" : null, id);
	}

	/** 400 빈 본문. WARN 은 10초에 한 줄(사유·pg·크기)이고 다음 줄에 그동안 삼킨 수(PE-25 — 헤더 값·본문·주문번호를 싣지 않는다). */
	private ResponseEntity<Void> reject(String reason, String pg, int size) {
		long dropped = -1;
		synchronized (this) {
			long now = System.nanoTime();
			if (now - rejectFrom >= WINDOW) {
				dropped = rejected;
				rejected = 0;
				rejectFrom = now;
			}
			else {
				rejected++;
			}
		}
		if (dropped >= 0) {
			log.warn("웹훅 거부: 사유 {} pg {} 크기 {}", reason, pg, size);
			if (dropped > 0) {
				log.warn("웹훅 거부 {}건을 줄였습니다", dropped);
			}
		}
		return ResponseEntity.badRequest().build();
	}

	/** 넘치면 WARN 한 줄이고 행은 received 로 남는다(다음 기동이 다시 넣는다). 거짓 = 넘쳤다. */
	boolean enqueue(UUID webhookId) {
		try {
			executor.execute(() -> process(webhookId));
			return true;
		}
		catch (RejectedExecutionException x) {
			log.warn("웹훅 큐가 넘쳤습니다: 행 {}", webhookId);
			return false;
		}
	}

	/** 일감 몸(2.2). 결과가 unknown·error 면 행을 고치지 않고 간격만큼 기다려 다시 — 끝 상태는 한 번만 적는다(V25 트리거). */
	void process(UUID webhookId) {
		try {
			for (int attempt = 0;; attempt++) {
				String outcome = once(webhookId);
				if (outcome == null) {
					return;
				}
				if ((outcome.equals("unknown") || outcome.equals("error")) && attempt < retryDelays.length) {
					Thread.sleep(retryDelays[attempt]);
					continue;
				}
				jdbc.sql(FINISH).params(DECIDED.contains(outcome) ? "done" : "failed", outcome, webhookId).update();
				return;
			}
		}
		catch (InterruptedException x) {
			// 종료 — 행은 received 로 남고 다음 기동이 다시 넣는다(MailQueue 의 종료 처리와 같다)
			Thread.currentThread().interrupt();
		}
		catch (RuntimeException x) {
			// 예외·메시지를 남기지 않는다 — 결제 키가 섞일 수 있다. 스레드는 다음 일감을 받는다
			log.error("웹훅 처리 실패: 행 {} {}", webhookId, x.getClass().getSimpleName());
		}
	}

	/** 한 번의 시도. 행이 없거나 이미 끝났으면 null. 결제가 pending 주문결제가 아니면 조회 없이 unchanged. */
	private String once(UUID webhookId) {
		Work w = jdbc.sql(WORK)
			.param(webhookId)
			.query((rs, n) -> new Work(rs.getObject("payment_id", UUID.class), rs.getString("status"), rs.getString("kind")))
			.optional()
			.orElse(null);
		if (w == null) {
			return null;
		}
		if (!"pending".equals(w.status()) || !"order".equals(w.kind())) {
			return "unchanged";
		}
		try {
			return ledger.settle(w.paymentId(), false, NONE).outcome();
		}
		catch (RuntimeException x) {
			log.error("웹훅 처리 실패: 행 {} {}", webhookId, x.getClass().getSimpleName());
			return "error";
		}
	}

	/** 기동 재투입(R-19): 생성 1분 지난 received 를 오래된 차례로 큐 용량까지. 방금 받은 행은 그 요청의 일감이 처리한다. */
	@EventListener(ApplicationReadyEvent.class)
	void requeue() {
		try {
			for (UUID id : jdbc.sql(STALE).param(capacity).query(UUID.class).list()) {
				if (!enqueue(id)) {
					return;
				}
			}
		}
		catch (RuntimeException x) {
			log.warn("웹훅 다시 넣기 실패: {}", x.getClass().getSimpleName());
		}
	}

	/** 기다리는 일감은 인터럽트로 끝나고 행은 received 다(2.2 4). */
	@Override
	public void destroy() throws InterruptedException {
		executor.shutdownNow();
		executor.awaitTermination(5, TimeUnit.SECONDS);
	}
}
