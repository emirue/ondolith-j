package dev.ondolithj.shared;

import jakarta.validation.Validator;
import jakarta.validation.constraints.Email;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 사용자 주소의 서버 판정 하나(1-E 스펙 6.12·M-7). 관리자 생성·A-205 발신 주소가 쓰고 P-104(1-E2)·P-103(1-E3)이 쓴다.
 * 설치는 쓰지 않는다(1-B2 결정 6). 판정만 한다 — 계정 주소를 쓰는 곳이 {@link #normalize} 를 따로 부른다(1-E2 계획 해석 5).
 */
@Component
public class EmailCheck {

	private static final String FORMAT = "이메일 형식이 아닙니다";

	private static final Pattern CONTROL = Pattern.compile("\\p{Cc}");

	/** {@code @Email} 판정을 값 하나에 걸려고 둔 그릇. */
	record Address(@Email String value) {
	}

	private final Validator validator;

	public EmailCheck(Validator validator) {
		this.validator = validator;
	}

	/** strip → 필수 → 254자 → 제어 문자 → 봉투 안전 → {@code @Email}. 봉투 안전이 제어 문자를 모두 잡아도 명시 검사를 둔다(6.12). */
	public Optional<String> error(String raw) {
		String v = raw == null ? "" : raw.strip();
		if (v.isEmpty()) {
			return Optional.of("필수입니다");
		}
		if (v.length() > 254) {
			return Optional.of("254자 이하");
		}
		// 1-E2 계획 해석 3(Ruling 후보): 스펙 6.12 끝 문장(ASCII 만 받는 규칙은 고르지 않았다)을 뒤집는다 — 봉투에 실을 수 없는
		// 주소는 메일이 늘 other 로 실패해 주인이 돌아올 길이 없다
		if (CONTROL.matcher(v).find() || !envelopeSafe(v)
				|| !validator.validateValue(Address.class, "value", v).isEmpty()) {
			return Optional.of(FORMAT);
		}
		return Optional.empty();
	}

	public static String normalize(String raw) {
		return raw.strip().toLowerCase(Locale.ROOT);
	}

	/**
	 * 봉투(MAIL FROM·RCPT TO)에 실을 수 있는 주소 — 출력 가능한 ASCII(0x21~0x7E)만. 라이브러리는 봉투에 글자의 하위 바이트만
	 * 쓴다(U+2028 은 {@code (}, U+010D U+010A 는 CR LF) — 헤더와 다른 주소가 된다. A-205 저장의 발신 주소 검사도 이것을 쓴다.
	 * ponytail: SMTPUTF8·국제화 도메인은 받지 않는다(도메인은 xn-- 꼴로 넣는다). 필요해지면 서버 광고를 보고 싣는다.
	 */
	public static boolean envelopeSafe(String address) {
		return address.chars().allMatch(ch -> ch >= 0x21 && ch <= 0x7E);
	}
}
