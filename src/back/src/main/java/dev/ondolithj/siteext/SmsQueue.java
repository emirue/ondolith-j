package dev.ondolithj.siteext;

/** 인증번호 문자(사이트 확장 스펙 3.3). */
class SmsQueue {

	/** SENS 의 SMS 본문 상한(공식 문서 sens-sms-send content 행 「SMS: 0-90」 바이트, EUC-KR). */
	static final int SMS_BYTES = 90;

	/** 「[사이트 이름] 인증번호 123456 (5분)」. 90바이트를 넘으면 사이트 이름만 코드포인트 단위로 줄인다(원문 LoginText). */
	static String loginText(String site, String code) {
		String tail = "인증번호 " + code + " (5분)";
		String name = site == null ? "" : site.strip();
		int room = SMS_BYTES - euckrLength(tail) - "[] ".length();
		while (!name.isEmpty() && euckrLength(name) > room) {
			name = name.substring(0, name.offsetByCodePoints(name.length(), -1));
		}
		return name.isEmpty() ? tail : "[" + name + "] " + tail;
	}

	/** EUC-KR 문자처럼 센다: ASCII 1바이트, 그 밖 2바이트(원문 EUCKRLen — 문자셋을 쓰지 않는다). */
	static int euckrLength(String s) {
		return s.codePoints().map(c -> c < 0x80 ? 1 : 2).sum();
	}
}
