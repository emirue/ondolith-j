package dev.ondolithj.shared;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 인증·가입 설정 키 셋을 읽는 한 함수(1-E 스펙 3.1·3.4, 16절 N-28). {@code /api/site}·가입·로그인 403·A-201 견주기가 모두 이것으로
 * 읽는다. 행이 없으면 켬·{@code link}·받음이고, 그 밖의 값(손으로 넣은 값·복원)은 강한 쪽인 켬·{@code link}·닫힘이다.
 */
public record AuthSettings(boolean verificationRequired, String method, boolean closed) {

	/** 가입 갈래(7절): 인증 끔이면 방식을 읽지 않는다. */
	public enum Branch {
		LINK, PASSWORD, OFF
	}

	/** 3.1 표 차례. */
	public static final List<String> KEYS = List.of("auth.email_verification_required", "auth.signup_method",
			"auth.signup_closed");

	public static AuthSettings of(Map<String, String> values) {
		String closed = values.get("auth.signup_closed");
		return new AuthSettings(!"false".equals(values.get("auth.email_verification_required")),
				"password".equals(values.get("auth.signup_method")) ? "password" : "link",
				closed != null && !"false".equals(closed));
	}

	/** 키 셋을 질의 하나로 읽는다(로그인 403·A-201). 자기 질의가 있는 곳({@code /api/site}·가입)은 그 값으로 {@link #of} 를 부른다. */
	public static AuthSettings read(JdbcClient jdbc) {
		Map<String, String> values = new HashMap<>();
		jdbc.sql("SELECT key, value FROM settings WHERE key IN (:keys)").param("keys", KEYS).query(rs -> {
			values.put(rs.getString(1), rs.getString(2));
		});
		return of(values);
	}

	/** 「가입 가능」(3.4) = 닫히지 않음 ∧ (인증 끔 ∨ 메일 설정 있음). */
	public boolean signupOpen(boolean mailConfigured) {
		return !closed && (!verificationRequired || mailConfigured);
	}

	public Branch branch() {
		if (!verificationRequired) {
			return Branch.OFF;
		}
		return "password".equals(method) ? Branch.PASSWORD : Branch.LINK;
	}
}
