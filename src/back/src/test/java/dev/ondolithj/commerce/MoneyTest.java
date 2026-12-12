package dev.ondolithj.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.regex.Pattern;
import java.util.stream.Stream;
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

	/** 3-C 스펙 C-18, P3C-3: 손으로 셈한 표. 마지막 줄 보정은 [999,1,1]·1000 에서 [998,0,2] 로 품목 CHECK 를 깬다. */
	@Test
	void P3C_3_apportion_표() {
		assertThat(Money.apportion(List.of(999L, 1L, 1L), 1000)).containsExactly(998L, 1L, 1L);
		assertThat(Money.apportion(List.of(1L, 1L, 1L), 2)).containsExactly(1L, 1L, 0L); // 나머지가 같으면 앞 줄
		assertThat(Money.apportion(List.of(5L, 5L, 5L, 1L), 15)).containsExactly(5L, 5L, 4L, 1L);
		assertThat(Money.apportion(List.of(1L), 1)).containsExactly(1L);
		assertThat(Money.apportion(List.of(0L, 0L), 0)).containsExactly(0L, 0L); // S = 0 — 0 으로 나누지 않는다
		assertThat(Money.apportion(List.of(100L), 0)).containsExactly(0L);
		assertThat(Money.apportion(List.of(2_000_000_000L), 2_000_000_000L)).containsExactly(2_000_000_000L);
		assertThat(Money.apportion(List.of(1_000_000_000L, 1_000_000_000L), 2_000_000_000L))
			.containsExactly(1_000_000_000L, 1_000_000_000L);
	}

	@Test
	void P3C_3_무작위_100표에서_합과_범위와_비례가_맞다() {
		Random rnd = new Random(3);
		for (int t = 0; t < 100; t++) {
			int n = 1 + rnd.nextInt(100);
			// 반은 작은 금액(나머지가 같은 줄이 많다), 반은 큰 금액. 어느 쪽이든 Σ ≤ MAX_AMOUNT
			long cap = t % 2 == 0 ? 10 : Money.MAX_AMOUNT / n;
			List<Long> amounts = new ArrayList<>();
			long sum = 0;
			for (int i = 0; i < n; i++) {
				long a = rnd.nextLong(cap + 1);
				amounts.add(a);
				sum += a;
			}
			long d = rnd.nextLong(sum + 1);
			List<Long> shares = Money.apportion(amounts, d);
			assertThat(shares).as("표 %d", t).hasSize(n);
			assertThat(shares.stream().mapToLong(Long::longValue).sum()).as("표 %d", t).isEqualTo(d);
			for (int i = 0; i < n; i++) {
				long a = amounts.get(i);
				assertThat(shares.get(i)).as("표 %d 줄 %d", t, i).isBetween(0L, a);
				if (sum > 0) {
					BigDecimal exact = BigDecimal.valueOf(d).multiply(BigDecimal.valueOf(a))
						.divide(BigDecimal.valueOf(sum), MathContext.DECIMAL128);
					assertThat(BigDecimal.valueOf(shares.get(i)).subtract(exact).abs()).as("표 %d 줄 %d", t, i)
						.isLessThan(BigDecimal.ONE);
				}
			}
		}
	}

	@Test
	void P3C_3_계약_밖은_IllegalArgumentException() {
		for (Object[] bad : List.of(new Object[] { List.of(1L, 2L), 4L }, new Object[] { List.of(0L, 0L), 1L },
				new Object[] { List.of(5L), -1L }, new Object[] { List.of(-1L, 2L), 0L },
				new Object[] { List.of(2_000_000_000L, 1L), 0L })) {
			@SuppressWarnings("unchecked")
			List<Long> amounts = (List<Long>) bad[0];
			assertThatThrownBy(() -> Money.apportion(amounts, (long) bad[1])).as("%s %s", bad[0], bad[1])
				.isInstanceOf(IllegalArgumentException.class);
		}
	}

	/** 3-C 스펙 C-19: 기준액 > 0 이고 상품 합계 ≥ 기준액이면 무료, 아니면 기본 배송비(기준액 0 = 늘 유료). */
	@Test
	void P3C_3_shippingFee_경계() {
		assertThat(Money.shippingFee(0, 3000, 0)).isEqualTo(3000);
		assertThat(Money.shippingFee(1_000_000, 3000, 0)).isEqualTo(3000);
		assertThat(Money.shippingFee(1_000_000, 3000, -1)).isEqualTo(3000);
		assertThat(Money.shippingFee(49_999, 3000, 50_000)).isEqualTo(3000);
		assertThat(Money.shippingFee(50_000, 3000, 50_000)).isZero();
		assertThat(Money.shippingFee(Money.MAX_AMOUNT, 3000, 50_000)).isZero();
		assertThat(Money.shippingFee(0, 0, 0)).isZero();
	}

	/** 원문 W3-08: 주문 요청은 금액 칸을 받지 않는다 — 받을 칸 아홉뿐이다(P3C-5). 다른 패키지의 package-private 레코드라 이름으로 연다. */
	@Test
	void P3C_3_주문_요청_레코드에_금액_칸이_없다() throws ClassNotFoundException {
		List<String> names = Stream.of(Class.forName("dev.ondolithj.commerce.order.CheckoutController$OrderInput").getRecordComponents())
			.map(c -> c.getName().toLowerCase(java.util.Locale.ROOT)).toList();
		assertThat(names).hasSize(9)
			.noneMatch(n -> Stream.of("amount", "price", "total", "discount", "fee").anyMatch(n::contains));
	}

	/** 원문 W3-08: commerce 소스에 부동소수 낱말이 없다(지금 0 — 회귀 방지). */
	@Test
	void P3C_3_commerce_소스에_double_float_낱말이_없다() throws IOException {
		Pattern word = Pattern.compile("\\b(double|float)\\b");
		List<String> hits;
		try (Stream<Path> files = Files.walk(Path.of("src/main/java/dev/ondolithj/commerce"))) {
			hits = files.filter(p -> p.toString().endsWith(".java")).filter(p -> {
				try {
					return word.matcher(Files.readString(p)).find();
				}
				catch (IOException e) {
					throw new IllegalStateException(e);
				}
			}).map(Path::toString).toList();
		}
		assertThat(hits).isEmpty();
	}
}
