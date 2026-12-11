package dev.ondolithj.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** 금액 판정(3-A2 스펙 A2-1). 순수 함수라 DB·Spring 없이 돈다. */
class MoneyTest {

	static final String UNIT = "판매 중인 조합의 가격(기본가 + 차액)이 0원 아래이거나 상한을 넘습니다";

	@Test
	void 가격_판정_표() {
		long max = Money.MAX_AMOUNT;
		assertThat(max).isEqualTo(2_000_000_000L);
		assertThat(Money.priceError(null, 0, max)).hasValue("필수입니다");
		assertThat(Money.priceError(new BigDecimal("1.5"), 0, max)).hasValue("정수로 입력하세요");
		assertThat(Money.priceError(new BigDecimal("2147483648"), 0, max)).hasValue("정수로 입력하세요");
		assertThat(Money.priceError(new BigDecimal("1E+400"), 0, max)).hasValue("정수로 입력하세요");
		assertThat(Money.priceError(new BigDecimal("-1"), 0, max)).hasValue("0 이상 2,000,000,000 이하");
		assertThat(Money.priceError(new BigDecimal("2000000001"), 0, max)).hasValue("0 이상 2,000,000,000 이하");
		assertThat(Money.priceError(BigDecimal.ZERO, 0, max)).isEmpty();
		assertThat(Money.priceError(new BigDecimal("2000000000"), 0, max)).isEmpty();
		assertThat(Money.priceError(new BigDecimal("1000.0"), 0, max)).isEmpty();
		// 가격 차액은 ±MAX_AMOUNT
		assertThat(Money.priceError(new BigDecimal("-2000000000"), -max, max)).isEmpty();
		assertThat(Money.priceError(new BigDecimal("2000000000"), -max, max)).isEmpty();
		assertThat(Money.priceError(new BigDecimal("-2000000001"), -max, max)).hasValue("-2,000,000,000 이상 2,000,000,000 이하");

		assertThat(Money.unitPriceError(1000, -1000)).isEmpty();
		assertThat(Money.unitPriceError(1000, -1001)).hasValue(UNIT);
		assertThat(Money.unitPriceError(1_999_999_001, 1000)).hasValue(UNIT);
		assertThat(Money.unitPriceError(2_000_000_000L, -2_000_000_000L)).isEmpty();
		// long 셈이라 int 둘의 합이 넘치지 않는다
		assertThat(Money.unitPriceError(2_000_000_000L, 2_000_000_000L)).hasValue(UNIT);
	}
}
