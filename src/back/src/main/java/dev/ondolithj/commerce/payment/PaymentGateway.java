package dev.ondolithj.commerce.payment;

import java.util.Map;
import java.util.Optional;

/** PG 어댑터(3-D 스펙 PD-4, 5절). 토스 고유 이름이 없다. 3-D 가 부르는 것은 confirm·lookup 이다. */
public interface PaymentGateway {

	Outcome confirm(String paymentKey, String orderNo, long amount, String idempotencyKey);

	/** amount 가 null 이면 전액. 첫 호출은 3-G 다. */
	Outcome cancel(String paymentKey, String reason, Long amount, String idempotencyKey);

	Outcome lookup(String paymentKey);

	/**
	 * 이름만 둔다(14절 M-6). 3-D 의 토스 구현은 UnsupportedOperationException, 부르는 곳이 없다. 보안 키 파라미터·헤더 대소문자·Optional 빈 값의
	 * 뜻·WebhookEvent 의 칸은 3-E 가 정한다(시그니처가 바뀔 수 있다).
	 */
	Optional<WebhookEvent> verifyWebhook(Map<String, String> headers, byte[] body);

	/** 본 코드에는 이 형의 빈이 없다(PD-26) — 시험만 가짜 공장을 넣는다. */
	interface Factory {
		PaymentGateway create(String secretKey);
	}

	enum PgState {
		APPROVED, WAITING, FAILED, CANCELLED, PENDING
	}

	/** toString 은 secret·raw 를 싣지 않고 결제 키는 앞 네 글자다. raw 는 가리기 전 원문이다 — 저장하는 쪽이 가린다(PD-20). */
	record PgPayment(String paymentKey, String orderNo, PgState state, long totalAmount, String secret, String raw) {

		@Override
		public String toString() {
			return "PgPayment[paymentKey=" + head(paymentKey) + "…, orderNo=" + orderNo + ", state=" + state + ", totalAmount="
					+ totalAmount + "]";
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

	/** 자리만 둔다 — 칸은 3-E 가 정한다(M-6). toString 은 secret 을 싣지 않는다. */
	record WebhookEvent(String eventKey, String type, String orderNo, String paymentKey, String secret) {

		@Override
		public String toString() {
			return "WebhookEvent[eventKey=" + eventKey + ", type=" + type + ", orderNo=" + orderNo + ", paymentKey="
					+ head(paymentKey) + "…]";
		}
	}

	/** 로그·글자에 싣는 결제 키는 앞 네 글자까지다(5절). */
	static String head(String paymentKey) {
		return paymentKey == null ? "" : paymentKey.substring(0, Math.min(4, paymentKey.length()));
	}
}
