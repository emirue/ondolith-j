package fixture.payment;

import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.payment.PaymentGateway;
import dev.ondolithj.shared.Seal;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

	public static final AtomicInteger CONFIRMS = new AtomicInteger();

	public static final AtomicInteger LOOKUPS = new AtomicInteger();

	public static final AtomicInteger CANCELS = new AtomicInteger();

	public static final AtomicInteger WEBHOOKS = new AtomicInteger();

	/** 공장이 받은 시크릿(차례대로). */
	public static final List<String> SECRETS = new CopyOnWriteArrayList<>();

	/** confirm 마다 [paymentKey, orderNo, amount, idempotencyKey]. */
	public static final List<List<Object>> CONFIRM_ARGS = new CopyOnWriteArrayList<>();

	public static final List<String> LOOKUP_KEYS = new CopyOnWriteArrayList<>();

	/** 결제 키·금액 → 결과. null 이면 done(key, orderNo, amount, APPROVED). */
	public static volatile BiFunction<String, Long, Outcome> onConfirm;

	public static volatile Function<String, Outcome> onLookup = k -> new Outcome.NotFound();

	/** null 이 아니면 confirm 이 ENTERED 를 내린 뒤 이것을 30초까지 기다린다. 시험은 finally 에서 놓는다. */
	public static volatile CountDownLatch hold;

	public static volatile CountDownLatch ENTERED = new CountDownLatch(1);

	public static void reset() {
		CONFIRMS.set(0);
		LOOKUPS.set(0);
		CANCELS.set(0);
		WEBHOOKS.set(0);
		SECRETS.clear();
		CONFIRM_ARGS.clear();
		LOOKUP_KEYS.clear();
		onConfirm = null;
		onLookup = k -> new Outcome.NotFound();
		hold = null;
		ENTERED = new CountDownLatch(1);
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
		String raw = "{\"paymentKey\":\"" + paymentKey + "\",\"orderId\":\"" + orderNo + "\",\"status\":\"" + status
				+ "\",\"totalAmount\":" + amount + ",\"secret\":\"fake-secret-0001\",\"card\":{\"number\":\"4330000000000000\"},"
				+ "\"lastTransactionKey\":\"9f1c0e2a7b3d4c5e8a6b\"}";
		return new Outcome.Done(new PgPayment(paymentKey, orderNo, state, amount, "fake-secret-0001", raw));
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

	@Override
	public Outcome cancel(String paymentKey, String reason, Long amount, String idempotencyKey) {
		CANCELS.incrementAndGet();
		return new Outcome.Unknown("fake");
	}

	@Override
	public Outcome lookup(String paymentKey) {
		LOOKUPS.incrementAndGet();
		LOOKUP_KEYS.add(paymentKey);
		return onLookup.apply(paymentKey);
	}

	@Override
	public Optional<WebhookEvent> verifyWebhook(Map<String, String> headers, byte[] body) {
		WEBHOOKS.incrementAndGet();
		return Optional.empty();
	}
}
