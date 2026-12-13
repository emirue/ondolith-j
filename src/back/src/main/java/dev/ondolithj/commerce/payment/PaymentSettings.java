package dev.ondolithj.commerce.payment;

import dev.ondolithj.shared.Seal;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 결제 설정 읽기와 「결제를 받는가」 판정(3-D 스펙 PD-8·9·26). 판정은 {@link #state} 한 곳이고, 어댑터도 그 판정을 거쳐 요청마다 만든다 — 다음
 * 요청부터 반영된다. 공장 빈이 없으면(본 코드) 토스 공장을 쓴다. 기본 주소를 설정으로 덮는 길은 없다.
 */
@Component
public final class PaymentSettings {

	public static final String PROVIDER = "payment.provider";

	public static final String CLIENT_KEY = "payment.client_key";

	/** 봉인 AAD 도 이 이름이다. */
	public static final String SECRET_KEY = "payment.secret_key";

	/** 웹훅 보안 키(3-E PE-3). 봉인 AAD 도 이 이름이다. 결제 판정(state) 밖이다 — 웹훅 경로만 막는다(R-5). */
	public static final String WEBHOOK_KEY = "payment.webhook_key";

	public static final List<String> KEYS = List.of(PROVIDER, CLIENT_KEY, SECRET_KEY, WEBHOOK_KEY);

	/** 「사용 안 함」·키 없음·열 수 없음의 503 문구(주문서·주문 생성·결제 준비·승인). */
	public static final String OFF = "지금은 결제를 받지 않습니다";

	public enum State {
		DISABLED, MISSING, UNREADABLE, CONFIGURED;

		public String code() {
			return name().toLowerCase(Locale.ROOT);
		}
	}

	/** 사용 중일 때만 있다. 어댑터는 저장된 시크릿으로 만든 것이다. */
	public record Active(PaymentGateway gateway, String clientKey) {
	}

	private final JdbcClient jdbc;

	private final Seal seal;

	private final PaymentGateway.Factory factory;

	PaymentSettings(JdbcClient jdbc, Seal seal, ObjectProvider<PaymentGateway.Factory> factories) {
		this.jdbc = jdbc;
		this.seal = seal;
		this.factory = factories.getIfAvailable(() -> TossGateway.FACTORY);
	}

	/** 네 키를 질의 하나로 읽는다. 행이 없는 키는 지도에 없다. */
	public Map<String, String> read() {
		Map<String, String> values = new HashMap<>();
		jdbc.sql("SELECT key, value FROM settings WHERE key IN ('payment.provider', 'payment.client_key', 'payment.secret_key', "
				+ "'payment.webhook_key')")
			.query(rs -> {
				values.put(rs.getString(1), rs.getString(2));
			});
		return values;
	}

	/** PD-9 차례: 결제사(toss)가 없으면 DISABLED, 저장된 시크릿을 열 수 없으면 UNREADABLE, 키 하나라도 없으면 MISSING. */
	public static State state(Map<String, String> values, Seal seal) {
		if (!"toss".equals(values.get(PROVIDER))) {
			return State.DISABLED;
		}
		String sealed = values.get(SECRET_KEY);
		if (sealed != null && seal.open(SECRET_KEY, sealed).isEmpty()) {
			return State.UNREADABLE;
		}
		String client = values.get(CLIENT_KEY);
		if (sealed == null || client == null || client.isBlank()) {
			return State.MISSING;
		}
		return State.CONFIGURED;
	}

	public State state() {
		return state(read(), seal);
	}

	public Optional<Active> active() {
		return active(read());
	}

	/** 이미 읽은 값으로(웹훅 수신은 read() 한 번으로 판정과 보안 키를 함께 본다 — 3-E 스펙 2.1). */
	public Optional<Active> active(Map<String, String> values) {
		if (state(values, seal) != State.CONFIGURED) {
			return Optional.empty();
		}
		return Optional.of(new Active(factory.create(seal.open(SECRET_KEY, values.get(SECRET_KEY)).orElseThrow()),
				values.get(CLIENT_KEY)));
	}

	/** 저장된 보안 키. 행이 없거나 열 수 없으면 빈 값. */
	public Optional<String> webhookKey(Map<String, String> values) {
		String sealed = values.get(WEBHOOK_KEY);
		return sealed == null ? Optional.empty() : seal.open(WEBHOOK_KEY, sealed);
	}
}
