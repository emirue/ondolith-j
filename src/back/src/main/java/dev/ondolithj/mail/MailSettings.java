package dev.ondolithj.mail;

import dev.ondolithj.shared.Seal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 메일 설정 행 읽기와 「메일 설정 있음」 판정(1-E 스펙 3.1·3.4). 요청마다 읽는다 — 캐시가 없다.
 * 판정은 {@link #state} 한 곳이고, 보낼 설정({@link #config})도 그 판정을 거친다.
 */
@Component
public class MailSettings {

	private static final Logger log = LoggerFactory.getLogger(MailSettings.class);

	/** 3.1 표 순서. */
	public static final List<String> KEYS = List.of("mail.host", "mail.port", "mail.tls", "mail.username",
			"mail.password", "mail.from", "mail.from_name");

	private static final String PASSWORD = "mail.password";

	public enum State {
		CONFIGURED, MISSING, UNREADABLE;

		public String key() {
			return name().toLowerCase();
		}
	}

	private final JdbcClient jdbc;
	private final Seal seal;

	MailSettings(JdbcClient jdbc, Seal seal) {
		this.jdbc = jdbc;
		this.seal = seal;
	}

	/** 일곱 키와 {@code site.name}(시험 발송 제목 머리말)을 질의 하나로 읽는다. 행이 없는 키는 지도에 없다. */
	public Map<String, String> read() {
		Map<String, String> values = new HashMap<>();
		List<String> keys = new ArrayList<>(KEYS);
		keys.add("site.name");
		jdbc.sql("SELECT key, value FROM settings WHERE key IN (:keys)").param("keys", keys).query(rs -> {
			values.put(rs.getString(1), rs.getString(2));
		});
		return values;
	}

	/** 「메일 설정 있음」(3.4): P-104·관리자 생성·강제 재설정이 요청마다 본다. */
	public boolean configured() {
		return state(read(), seal) == State.CONFIGURED;
	}

	/** 3.4 차례: 비밀번호를 열 수 없으면 UNREADABLE, 호스트·포트·발신이 비면 MISSING, 아니면 CONFIGURED. */
	public static State state(Map<String, String> values, Seal seal) {
		String sealed = values.get(PASSWORD);
		if (sealed != null && seal.open(PASSWORD, sealed).isEmpty()) {
			return State.UNREADABLE;
		}
		// 포트는 정수 1~65535 여야 「있다」 — 손으로 넣은 값이 「설정됨」인데 보내기는 409 가 되는 어긋남을 막는다
		if (blank(values.get("mail.host")) || port(values).isEmpty() || blank(values.get("mail.from"))) {
			return State.MISSING;
		}
		return State.CONFIGURED;
	}

	/** CONFIGURED 일 때만 값이 있다. {@code tls} 는 {@code tls}·{@code none} 이 아니면 {@code starttls}(해석 7). */
	public static Optional<SmtpTransport.Config> config(Map<String, String> values, Seal seal) {
		if (state(values, seal) != State.CONFIGURED) {
			return Optional.empty();
		}
		return Optional.of(new SmtpTransport.Config(values.get("mail.host"), port(values).orElseThrow(), tls(values),
				values.getOrDefault("mail.username", ""),
				Optional.ofNullable(values.get(PASSWORD)).flatMap(s -> seal.open(PASSWORD, s)).orElse(null),
				values.get("mail.from"), values.getOrDefault("mail.from_name", "")));
	}

	/** {@code tls}·{@code none} 이 아니면(행 없음 포함) {@code starttls}(해석 7). 전송 설정·A-205 조회·I-3 견주기가 같이 쓴다. */
	static String tls(Map<String, String> values) {
		String tls = values.getOrDefault("mail.tls", "");
		return "tls".equals(tls) || "none".equals(tls) ? tls : "starttls";
	}

	/** 정수가 아니거나 1~65535 밖이면 빈 값. 던지지 않는다. A-205 조회의 {@code port} 도 이것이다. */
	static Optional<Integer> port(Map<String, String> values) {
		try {
			int p = Integer.parseInt(values.getOrDefault("mail.port", ""));
			return p >= 1 && p <= 65535 ? Optional.of(p) : Optional.empty();
		}
		catch (NumberFormatException e) {
			return Optional.empty();
		}
	}

	private static boolean blank(String v) {
		return v == null || v.isBlank();
	}

	@EventListener(ApplicationReadyEvent.class)
	void warnUnreadable() {
		String sealed = read().get(PASSWORD);
		if (sealed != null && seal.open(PASSWORD, sealed).isEmpty()) {
			log.warn("저장된 SMTP 비밀번호를 열 수 없습니다. 메일 설정 화면에서 다시 입력하세요");
		}
	}
}
