package dev.ondolithj.commerce;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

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

	/**
	 * 할인 배분 — 금액 비례 + 최대 나머지법(3-C 스펙 C-18, 원문 50). 몫은 ⌊d·a/S⌋ 이고, 남은 원은 나머지(d·a mod S)가 큰 줄부터 1원씩, 같으면
	 * 앞 줄이 먼저다. 합은 d, 각 몫은 0 이상 그 줄 금액 이하다. 마지막 줄 보정은 [999,1,1]·1000 에서 셋째 줄이 2 가 되어 품목 CHECK 를 깬다.
	 * 계약: 금액 모두 0 이상, Σ ≤ MAX_AMOUNT, 0 ≤ discount ≤ Σ — 그래서 d·a ≤ 4×10¹⁸ 이 long 안이다.
	 */
	public static List<Long> apportion(List<Long> amounts, long discount) {
		long sum = 0;
		for (long a : amounts) {
			if (a < 0 || a > MAX_AMOUNT) {
				throw new IllegalArgumentException("금액은 0 이상 MAX_AMOUNT 이하여야 합니다");
			}
			sum = Math.addExact(sum, a);
		}
		if (sum > MAX_AMOUNT || discount < 0 || discount > sum) {
			throw new IllegalArgumentException("할인은 0 이상 금액 합 이하이고, 금액 합은 MAX_AMOUNT 이하여야 합니다");
		}
		int n = amounts.size();
		long[] share = new long[n];
		long[] rest = new long[n];
		long left = discount;
		for (int i = 0; i < n && sum > 0; i++) {
			long part = Math.multiplyExact(discount, amounts.get(i));
			share[i] = part / sum;
			rest[i] = part % sum;
			left -= share[i];
		}
		// 안정 정렬이라 나머지가 같으면 앞 줄이 먼저다
		List<Integer> byRest = IntStream.range(0, n).boxed().sorted(Comparator.comparingLong((Integer i) -> rest[i]).reversed()).toList();
		for (int k = 0; k < left; k++) {
			share[byRest.get(k)]++;
		}
		return LongStream.of(share).boxed().toList();
	}

	/** 배송비(3-C 스펙 C-19, CQ19 (나)): 기준액 > 0 이고 상품 합계 ≥ 기준액이면 무료, 아니면 기본 배송비. 기준액 0 은 늘 유료다. */
	public static long shippingFee(long subtotal, long flat, long threshold) {
		return threshold > 0 && subtotal >= threshold ? 0 : flat;
	}
}
