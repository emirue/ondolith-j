package dev.ondolithj.shared;

/** CloudFront 를 거친 요청만 받는다(4-A 스펙 PA-1~5). */
public final class OriginCheck {

	private OriginCheck() {
	}

	/** 설정 값 검사(PA-2): 보이는 ASCII(0x21~0x7E) 32자 이상. 문구에 값을 싣지 않는다(P4A-6). */
	public static String check(String value) {
		if (value.length() < 32 || !value.chars().allMatch(c -> c >= 0x21 && c <= 0x7E)) {
			throw new IllegalArgumentException("origin.secret: 공백 없는 ASCII 32자 이상이 아님");
		}
		return value;
	}
}
