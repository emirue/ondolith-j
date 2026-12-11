package dev.ondolithj.commerce;

import java.math.BigDecimal;
import java.util.Optional;

/**
 * 금액 판정(3-A2 스펙 A2-1, CQ6). 금액은 DB integer 정수 원이고, API 는 JSON 숫자를 BigDecimal 로 받는다 — Integer 로 받으면 Jackson 이
 * 1.5 를 1 로 자른다. 셈은 long 이다. 3-C 가 품목·합계를 같은 클래스에 더한다.
 */
public final class Money {

	/** 금액 칸(integer, 약 21.4억)에 들어가는 가장 큰 둥근 수(원문 amount.go 의 MaxAmount). */
	public static final long MAX_AMOUNT = 2_000_000_000L;

	private static final String UNIT = "판매 중인 조합의 가격(기본가 + 차액)이 0원 아래이거나 상한을 넘습니다";

	private Money() {
	}

	/** 필수 정수 칸: 소수부가 있거나 int 밖이면 「정수로 입력하세요」, min~max 밖이면 범위 문구. */
	public static Optional<String> priceError(BigDecimal v, long min, long max) {
		if (v == null) {
			return Optional.of("필수입니다");
		}
		int n;
		try {
			n = v.intValueExact();
		}
		catch (ArithmeticException e) {
			return Optional.of("정수로 입력하세요");
		}
		return n < min || n > max ? Optional.of("%,d 이상 %,d 이하".formatted(min, max)) : Optional.empty();
	}

	/** 판매 중 조합의 단가 불변식 0 ≤ base + delta ≤ MAX_AMOUNT. DB 가 표 둘에 걸쳐 막지 못한다 — 앱 불변식이다. */
	public static Optional<String> unitPriceError(long base, long delta) {
		long unit = base + delta;
		return unit < 0 || unit > MAX_AMOUNT ? Optional.of(UNIT) : Optional.empty();
	}
}
