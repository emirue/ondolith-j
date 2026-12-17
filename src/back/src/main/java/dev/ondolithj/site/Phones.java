package dev.ondolithj.site;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 휴대폰 번호의 한 모양(사이트 확장 스펙 2.3 — 약속, 원문 internal/applogin NormalizePhone). PhoneLookup 은 이 모양("01012345678")을 받는다 — 사이트가 번호를
 * 저장할 때 이것을 거쳐야 Lookup 에서 찾는다.
 */
public final class Phones {

	private static final Pattern MOBILE = Pattern.compile("^01[0-9]{8,9}$");

	private Phones() {
	}

	/** 숫자와 공백·-·+·(·)·. 만 받고 숫자만 남긴다. 82 로 시작하면 0 으로 바꾼다("+82 10-1234-5678" → "01012345678"). 휴대폰 번호가 아니면 빈 값. */
	public static Optional<String> normalize(String raw) {
		if (raw == null) {
			return Optional.empty();
		}
		StringBuilder b = new StringBuilder();
		for (int i = 0; i < raw.length(); i++) {
			char c = raw.charAt(i);
			if (c >= '0' && c <= '9') {
				b.append(c);
			}
			else if (" -+().".indexOf(c) < 0) {
				return Optional.empty();
			}
		}
		String d = b.toString();
		if (d.startsWith("82")) {
			String rest = d.substring(2);
			d = "0" + (rest.startsWith("0") ? rest.substring(1) : rest);
		}
		return MOBILE.matcher(d).matches() ? Optional.of(d) : Optional.empty();
	}

	/** 로그에 남길 꼴: 가운데를 가린다(010****5678). 8자보다 짧으면 모두 가린다. */
	public static String mask(String phone) {
		if (phone.length() < 8) {
			return "*".repeat(phone.length());
		}
		return phone.substring(0, 3) + "*".repeat(phone.length() - 7) + phone.substring(phone.length() - 4);
	}
}
