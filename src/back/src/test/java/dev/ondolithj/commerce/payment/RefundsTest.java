package dev.ondolithj.commerce.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** 금액 식(3-G 스펙 PG-7, P3G-2 ③ 순수 표). 앱을 띄우지 않는다. */
class RefundsTest {

	// {net, n, settled, q, live, 기대} — 스펙 P3G-2 손셈(품목 하나, 한 건에 1개)
	static Stream<long[]> rows() {
		return Stream.of(new long[] { 25000, 2, 0, 1, 0, 12500 }, new long[] { 25000, 2, 1, 1, 12500, 12500 },
				new long[] { 10001, 3, 0, 3, 0, 10001 }, new long[] { 10001, 3, 0, 2, 0, 6667 }, new long[] { 10001, 3, 2, 1, 6667, 3334 },
				new long[] { 10001, 3, 1, 2, 3333, 6668 },
				// net 10,000·n 3: A 3333·B 3333·C 3334, A 거부 뒤 D(살아 있는 B·C 6667) = 3333 → 합 10,000(원문 식이면 3334)
				new long[] { 10000, 3, 0, 1, 0, 3333 }, new long[] { 10000, 3, 1, 1, 3333, 3333 }, new long[] { 10000, 3, 2, 1, 6666, 3334 },
				new long[] { 10000, 3, 2, 1, 6667, 3333 },
				// net 6·n 4: A 1·B 2·C 1, B 거부 뒤 D 2·E 2 → 살아 있는 1·1·2·2 합 6(원문 식이면 D 1·합 5)
				new long[] { 6, 4, 0, 1, 0, 1 }, new long[] { 6, 4, 1, 1, 1, 2 }, new long[] { 6, 4, 2, 1, 3, 1 },
				new long[] { 6, 4, 2, 1, 2, 2 }, new long[] { 6, 4, 3, 1, 4, 2 },
				// net 1·n 4: A·B·C 0·D 1, A·B·C 거부 뒤 E·F·G 는 0(max 가 없으면 E 가 −1)
				new long[] { 1, 4, 3, 1, 0, 1 }, new long[] { 1, 4, 1, 1, 1, 0 }, new long[] { 1, 4, 2, 1, 1, 0 }, new long[] { 1, 4, 3, 1, 1, 0 },
				new long[] { 0, 5, 0, 5, 0, 0 });
	}

	@ParameterizedTest
	@MethodSource("rows")
	void P3G_2_금액_식(long[] r) {
		assertThat(Refunds.amount(r[0], (int) r[1], (int) r[2], (int) r[3], r[4])).isEqualTo(r[5]);
	}

	@Test
	void P3G_12_PG_취소_호출처는_Refunds_와_DepositExpiry_뿐() throws Exception {
		// 계획 해석 9: `.cancel(` 뒤가 `true)` 가 아닌 곳(HttpClient 의 f.cancel(true) 는 PG 취소가 아니다). 정의(`Outcome cancel(`)는 점이 없다.
		// 받는 쪽이 refunds 인 호출(RefundController 의 refunds.cancel — 주문 전체 취소 메서드)은 PG 호출이 아니라 뺀다
		Pattern call = Pattern.compile("(?<!refunds)\\.cancel\\((?!true\\))");
		List<String> found;
		try (Stream<Path> files = Files.walk(Path.of("src/main/java/dev/ondolithj/commerce"))) {
			found = files.filter(p -> p.toString().endsWith(".java")).filter(p -> {
				try {
					return call.matcher(Files.readString(p)).find();
				}
				catch (IOException e) {
					throw new UncheckedIOException(e);
				}
			}).map(p -> p.getParent().getFileName() + "/" + p.getFileName()).sorted().toList();
		}
		assertThat(found).containsExactly("payment/DepositExpiry.java", "payment/Refunds.java");
	}

	@Test
	void P3G_2_최대값에서_넘치지_않는다() {
		// 2×10⁹ − floor(2×10⁹ × 998 / 999) = 2×10⁹ − 1,997,997,997 — 곱이 int 를 넘어도 long 으로 셈한다
		assertThat(Refunds.amount(2_000_000_000L, 999, 998, 1, 1_997_997_997L)).isEqualTo(2_002_003L);
	}
}
