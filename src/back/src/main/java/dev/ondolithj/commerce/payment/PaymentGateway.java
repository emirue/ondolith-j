package dev.ondolithj.commerce.payment;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/** PG 어댑터(3-D 스펙 PD-4, 5절, 3-E 스펙 5절). 토스 고유 이름이 없다. */
public interface PaymentGateway {

	Outcome confirm(String paymentKey, String orderNo, long amount, String idempotencyKey);

	/** amount 가 null 이면 전액. */
	Outcome cancel(String paymentKey, String reason, Long amount, String idempotencyKey);

	Outcome lookup(String paymentKey);

	/** 시한을 받는 조회 — A-508 목록이 쓴다(4-B 스펙 PB-6). 기본은 어댑터의 시한 그대로다. */
	default Outcome lookup(String paymentKey, Duration limit) {
		return lookup(paymentKey);
	}

	/** 서명·발송 시각·꼴을 본다(3-E PE-4·5). headers 는 소문자 이름. 서명이 맞기 전에는 본문을 해석하지 않는다. */
	WebhookCheck verifyWebhook(String webhookKey, Map<String, String> headers, byte[] body, Instant now);

	/** 본 코드에는 이 형의 빈이 없다(PD-26) — 시험만 가짜 공장을 넣는다. */
	interface Factory {
		PaymentGateway create(String secretKey);
	}

	enum PgState {
		APPROVED, WAITING, FAILED, CANCELLED, PENDING
	}

	/**
	 * toString 은 secret·raw 를 싣지 않고 결제 키는 앞 네 글자다. raw 는 가리기 전 원문이다 — 저장하는 쪽이 가린다(PD-20). depositExpired 는 입금
	 * 대기이고 가상계좌가 만료됐다고 PG 가 답했을 때만 참이다(3-E PE-16 — 상태 접기와 따로 둔다). balance 는 PG 의 남은 금액(토스
	 * balanceAmount)이고 정수가 아니면 null 이다 — 환불의 조회 대조만 쓴다(3-G 스펙 5절, 승인·조회 판정은 쓰지 않는다).
	 */
	record PgPayment(String paymentKey, String orderNo, PgState state, long totalAmount, String secret, String raw,
			boolean depositExpired, Long balance) {

		public PgPayment(String paymentKey, String orderNo, PgState state, long totalAmount, String secret, String raw) {
			this(paymentKey, orderNo, state, totalAmount, secret, raw, false, null);
		}

		public PgPayment(String paymentKey, String orderNo, PgState state, long totalAmount, String secret, String raw,
				boolean depositExpired) {
			this(paymentKey, orderNo, state, totalAmount, secret, raw, depositExpired, null);
		}

		@Override
		public String toString() {
			return "PgPayment[paymentKey=" + head(paymentKey) + "…, orderNo=" + orderNo + ", state=" + state + ", totalAmount="
					+ totalAmount + ", depositExpired=" + depositExpired + "]";
		}
	}

	sealed interface Outcome {

		record Done(PgPayment payment) implements Outcome {
		}

		/** 승인 안 됨이 확정인 코드(2.3 표). 그래도 부르는 쪽이 조회 한 번 뒤에만 실패로 적는다. */
		record Declined(String code) implements Outcome {
		}

		/** 인증 단계에서 키를 거부했다. */
		record BadKey(String code) implements Outcome {
		}

		/** 조회: 그런 결제가 없다(인증은 지났다). */
		record NotFound() implements Outcome {
		}

		/** 결과 불명 — reason 은 HTTP 상태·코드(또는 timeout 같은 고정 낱말)뿐이다. */
		record Unknown(String reason) implements Outcome {
		}
	}

	sealed interface WebhookCheck {

		/** 서명·시각·꼴이 맞고 처리하는 종류. */
		record Verified(WebhookEvent event) implements WebhookCheck {
		}

		/** 서명은 맞고 처리하지 않는 종류. */
		record Ignored(String type) implements WebhookCheck {
		}

		/** reason: no_header·time·signature·shape. */
		record Rejected(String reason) implements WebhookCheck {
		}
	}

	enum WebhookKind {
		PAYMENT, DEPOSIT
	}

	/**
	 * 받은 알림(3-E PE-4·7). eventKey 는 중복 판정 키, type 은 PG 의 종류 글자다. DEPOSIT 의 paymentKey 는 null. raw 는 가리기 전 본문 글자다 —
	 * 저장하는 쪽이 가린다. toString 은 eventKey(결제 키가 든다)·secret·raw 를 싣지 않고 결제 키는 앞 네 글자다.
	 */
	record WebhookEvent(String eventKey, String type, WebhookKind kind, String orderNo, String paymentKey, String secret,
			String raw) {

		@Override
		public String toString() {
			return "WebhookEvent[type=" + type + ", kind=" + kind + ", orderNo=" + orderNo + ", paymentKey=" + head(paymentKey) + "…]";
		}
	}

	/** 로그·글자에 싣는 결제 키는 앞 네 글자까지다(5절). */
	static String head(String paymentKey) {
		return paymentKey == null ? "" : paymentKey.substring(0, Math.min(4, paymentKey.length()));
	}
}
