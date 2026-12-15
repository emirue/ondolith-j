package fixture.payment;

import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.payment.PaymentGateway;
import dev.ondolithj.shared.Seal;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * 시험 전용 가짜 PG(3-D 스펙 PD-26, 계획 해석 2). 메서드마다 호출 횟수·받은 인자를 세고, 결과는 시험이 미리 정한다. 상태가 정적이라 시험마다
 * {@link #reset()} 한다. 시험 소스에만 있다 — 운영 jar 에 들어가면 아무 결제나 승인한다(CQ10).
 */
public final class FakeGateway implements PaymentGateway {

	public static final String CLIENT_KEY = "test_ck_FAKE00000000000000";

	public static final String SECRET_KEY = "test_sk_FAKE00000000000000";

	/** 웹훅 보안 키(64자 hex 라 FAKE 를 넣을 수 없다 — 누가 봐도 반복 무늬다). */
	public static final String WEBHOOK_KEY = "fa4e".repeat(16);

	public static final AtomicInteger CONFIRMS = new AtomicInteger();

	public static final AtomicInteger LOOKUPS = new AtomicInteger();

	public static final AtomicInteger CANCELS = new AtomicInteger();

	public static final AtomicInteger WEBHOOKS = new AtomicInteger();

	/** 공장이 받은 시크릿(차례대로). */
	public static final List<String> SECRETS = new CopyOnWriteArrayList<>();

	/** confirm 마다 [paymentKey, orderNo, amount, idempotencyKey]. */
	public static final List<List<Object>> CONFIRM_ARGS = new CopyOnWriteArrayList<>();

	public static final List<String> LOOKUP_KEYS = new CopyOnWriteArrayList<>();

	/** 시한을 받은 lookup 의 시한(4-B 스펙 PB-6). 시한 없는 lookup 은 남기지 않는다. */
	public static final List<Duration> LOOKUP_LIMITS = new CopyOnWriteArrayList<>();

	/** cancel 마다 [paymentKey, reason, amount, idempotencyKey] — amount 는 null 일 수 있다. */
	public static final List<List<Object>> CANCEL_ARGS = new CopyOnWriteArrayList<>();

	/** verifyWebhook 이 받은 보안 키(차례대로). */
	public static final List<String> VERIFY_KEYS = new CopyOnWriteArrayList<>();

	/** 웹훅 판정. 시험이 정하고, 진짜 서명 판정을 보는 시험은 같은 패키지에서 TossGateway::verify 를 꽂는다. */
	public interface Verify {
		PaymentGateway.WebhookCheck apply(String webhookKey, Map<String, String> headers, byte[] body, Instant now);
	}

	/** 결제 키·금액 → 결과. null 이면 done(key, orderNo, amount, APPROVED). */
	public static volatile BiFunction<String, Long, Outcome> onConfirm;

	public static volatile Function<String, Outcome> onLookup = k -> new Outcome.NotFound();

	public static volatile Function<String, Outcome> onCancel = k -> new Outcome.Unknown("fake");

	public static volatile Verify onVerify = (k, h, b, n) -> new WebhookCheck.Rejected("signature");

	/** null 이 아니면 confirm 이 ENTERED 를 내린 뒤 이것을 30초까지 기다린다. 시험은 finally 에서 놓는다. */
	public static volatile CountDownLatch hold;

	public static volatile CountDownLatch ENTERED = new CountDownLatch(1);

	/** null 이 아니면 lookup 이 LOOKUP_ENTERED 를 내린 뒤 이것을 30초까지 기다린다(hold 와 같은 꼴). */
	public static volatile CountDownLatch lookupHold;

	public static volatile CountDownLatch LOOKUP_ENTERED = new CountDownLatch(1);

	/** null 이 아니면 cancel 이 CANCEL_ENTERED 를 내린 뒤 이것을 30초까지 기다린다(hold 와 같은 꼴, 3-G 계획 해석 3). */
	public static volatile CountDownLatch cancelHold;

	public static volatile CountDownLatch CANCEL_ENTERED = new CountDownLatch(1);

	public static void reset() {
		CONFIRMS.set(0);
		LOOKUPS.set(0);
		CANCELS.set(0);
		WEBHOOKS.set(0);
		SECRETS.clear();
		CONFIRM_ARGS.clear();
		LOOKUP_KEYS.clear();
		LOOKUP_LIMITS.clear();
		CANCEL_ARGS.clear();
		VERIFY_KEYS.clear();
		onConfirm = null;
		onLookup = k -> new Outcome.NotFound();
		onCancel = k -> new Outcome.Unknown("fake");
		onVerify = (k, h, b, n) -> new WebhookCheck.Rejected("signature");
		hold = null;
		ENTERED = new CountDownLatch(1);
		lookupHold = null;
		LOOKUP_ENTERED = new CountDownLatch(1);
		cancelHold = null;
		CANCEL_ENTERED = new CountDownLatch(1);
	}

	/**
	 * 남은 금액(balanceAmount)을 실은 Done(3-G 계획 해석 3). 상태는 남은 금액이 총액이면 DONE, 0 이면 CANCELED, 그 밖은 PARTIAL_CANCELED 다.
	 */
	public static Outcome.Done balance(String paymentKey, String orderNo, long total, long balance) {
		PgState state = balance == total ? PgState.APPROVED : balance == 0 ? PgState.CANCELLED : PgState.PENDING;
		String status = balance == total ? "DONE" : balance == 0 ? "CANCELED" : "PARTIAL_CANCELED";
		return new Outcome.Done(new PgPayment(paymentKey, orderNo, state, total, "fake-secret-0001",
				raw(paymentKey, orderNo, status, total, ",\"balanceAmount\":" + balance), false, balance));
	}

	/** 가짜 원문과 secret 을 실은 Done. 상태 글자는 토스 status 로 옮긴다. */
	public static Outcome.Done done(String paymentKey, String orderNo, long amount, PgState state) {
		String status = switch (state) {
			case APPROVED -> "DONE";
			case WAITING -> "WAITING_FOR_DEPOSIT";
			case FAILED -> "ABORTED";
			case CANCELLED -> "CANCELED";
			case PENDING -> "IN_PROGRESS";
		};
		return new Outcome.Done(
				new PgPayment(paymentKey, orderNo, state, amount, "fake-secret-0001", raw(paymentKey, orderNo, status, amount, "")));
	}

	/** 원문의 status 글자와 virtualAccount.expired 를 시험이 정한다(PARTIAL_CANCELED·만료 칸 — 계획 해석 2). */
	public static Outcome.Done done(String paymentKey, String orderNo, long amount, PgState state, String status,
			boolean depositExpired) {
		String raw = raw(paymentKey, orderNo, status, amount, ",\"virtualAccount\":{\"expired\":" + depositExpired + "}");
		return new Outcome.Done(new PgPayment(paymentKey, orderNo, state, amount, "fake-secret-0001", raw, depositExpired));
	}

	private static String raw(String paymentKey, String orderNo, String status, long amount, String extra) {
		return "{\"paymentKey\":\"" + paymentKey + "\",\"orderId\":\"" + orderNo + "\",\"status\":\"" + status
				+ "\",\"totalAmount\":" + amount + ",\"secret\":\"fake-secret-0001\",\"card\":{\"number\":\"4330000000000000\"},"
				+ "\"lastTransactionKey\":\"9f1c0e2a7b3d4c5e8a6b\"" + extra + "}";
	}

	/** 앱의 Seal 로 시크릿을 봉인해 결제 설정 세 행을 넣는다(사용 중). 설정은 요청마다 읽으므로 곧바로 반영된다. */
	public static void configure(AuthFixture f) throws SQLException {
		String sealed = f.ctx.getBean(Seal.class).seal("payment.secret_key", SECRET_KEY);
		for (Map.Entry<String, String> e : Map.of("payment.provider", "toss", "payment.client_key", CLIENT_KEY,
				"payment.secret_key", sealed).entrySet()) {
			f.sql("INSERT INTO settings (key, value) VALUES (?, ?) ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value",
					e.getKey(), e.getValue());
		}
	}

	@Override
	public Outcome confirm(String paymentKey, String orderNo, long amount, String idempotencyKey) {
		CONFIRMS.incrementAndGet();
		CONFIRM_ARGS.add(List.of(paymentKey, orderNo, amount, idempotencyKey));
		CountDownLatch h = hold;
		if (h != null) {
			ENTERED.countDown();
			try {
				h.await(30, TimeUnit.SECONDS);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}
		BiFunction<String, Long, Outcome> c = onConfirm;
		return c == null ? done(paymentKey, orderNo, amount, PgState.APPROVED) : c.apply(paymentKey, amount);
	}

	/** 웹훅 보안 키를 앱의 Seal 로 봉인해 넣는다(봉인 AAD 는 키 이름). */
	public static void configureWebhookKey(AuthFixture f) throws SQLException {
		f.sql("INSERT INTO settings (key, value) VALUES (?, ?) ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value",
				"payment.webhook_key", f.ctx.getBean(Seal.class).seal("payment.webhook_key", WEBHOOK_KEY));
	}

	@Override
	public Outcome cancel(String paymentKey, String reason, Long amount, String idempotencyKey) {
		CANCELS.incrementAndGet();
		CANCEL_ARGS.add(Arrays.asList(paymentKey, reason, amount, idempotencyKey));
		CountDownLatch h = cancelHold;
		if (h != null) {
			CANCEL_ENTERED.countDown();
			try {
				h.await(30, TimeUnit.SECONDS);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}
		return onCancel.apply(paymentKey);
	}

	@Override
	public Outcome lookup(String paymentKey, Duration limit) {
		LOOKUP_LIMITS.add(limit);
		return lookup(paymentKey);
	}

	@Override
	public Outcome lookup(String paymentKey) {
		LOOKUPS.incrementAndGet();
		LOOKUP_KEYS.add(paymentKey);
		CountDownLatch h = lookupHold;
		if (h != null) {
			LOOKUP_ENTERED.countDown();
			try {
				h.await(30, TimeUnit.SECONDS);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}
		return onLookup.apply(paymentKey);
	}

	@Override
	public WebhookCheck verifyWebhook(String webhookKey, Map<String, String> headers, byte[] body, Instant now) {
		WEBHOOKS.incrementAndGet();
		VERIFY_KEYS.add(webhookKey);
		return onVerify.apply(webhookKey, headers, body, now);
	}
}
