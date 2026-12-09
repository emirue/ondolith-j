package dev.ondolithj.board;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** 검색어 → tsquery 글자(Phase 2 스펙 7.3, 2-F 계획 해석 3). Spring 없이 돈다. */
class SearchTermsTest {

	@Test
	void 낱말은_글자와_숫자_묶음이고_연산자는_사라진다() {
		assertThat(SearchTerms.tsquery("a & !b | c:*")).hasValue("a:* & b:* & c:*");
		assertThat(SearchTerms.tsquery("게시판을 찾기")).hasValue("게시판을:* & 찾기:*");
		assertThat(SearchTerms.tsquery("x\u0000y")).hasValue("x:* & y:*");
		assertThat(SearchTerms.tsquery("²½Ⅻ①")).hasValue("²½Ⅻ①:*");
		assertThat(SearchTerms.tsquery("ＡＢＣ")).hasValue("ＡＢＣ:*");
		assertThat(SearchTerms.tsquery("a\u200Bb")).hasValue("a:* & b:*");
		for (String empty : Arrays.asList("<->", "'", "\\", "(", "   ", "", null)) {
			assertThat(SearchTerms.tsquery(empty)).as("%s", empty).isEmpty();
		}
	}

	@Test
	void 낱말은_열_개_낱말당_오십_코드_포인트까지이고_서로게이트를_가르지_않는다() {
		String eleven = IntStream.rangeClosed(1, 11).mapToObj(i -> "w" + i).collect(Collectors.joining(" "));
		assertThat(SearchTerms.tsquery(eleven))
			.hasValue(IntStream.rangeClosed(1, 10).mapToObj(i -> "w" + i + ":*").collect(Collectors.joining(" & ")));
		assertThat(SearchTerms.tsquery("a".repeat(60))).hasValue("a".repeat(50) + ":*");
		String wide = SearchTerms.tsquery("\uD840\uDC00".repeat(60)).orElseThrow();
		assertThat(wide.codePointCount(0, wide.length())).isEqualTo(52);
		assertThat(wide).isEqualTo("\uD840\uDC00".repeat(50) + ":*");
		assertThat(wide.chars().filter(c -> Character.isSurrogate((char) c)).count()).isEqualTo(100);
	}

	@Test
	void 분해형은_조합형으로_모은_뒤_자른다() {
		assertThat(SearchTerms.tsquery("e\u0301")).isEqualTo(Optional.of("\u00E9:*"));
		assertThat(SearchTerms.tsquery("\u1112\u1161\u11AB")).isEqualTo(Optional.of("\uD55C:*"));
	}
}
