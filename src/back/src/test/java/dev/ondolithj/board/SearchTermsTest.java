package dev.ondolithj.board;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** 검색어 → tsquery 글자(Phase 2 스펙 7.3, 2-F 계획 해석 3). Spring 없이 돈다. */
class SearchTermsTest {

	/**
	 * 독립 최종 검토 I-1: 낱말은 공백·제어 문자·따옴표·역슬래시로 나눈 덩어리이고 따옴표 구절로 감싸 PG 파서가 가른다 — 구절 안의 연산자는 글자일 뿐이다.
	 * 글자·숫자가 없는 덩어리는 버린다.
	 */
	@Test
	void 낱말은_공백_제어_문자_따옴표_역슬래시로_나눈_덩어리를_따옴표_구절로_감싼_것이다() {
		assertThat(SearchTerms.tsquery("a & !b | c:*")).hasValue("'a':* & '!b':* & 'c:*':*");
		assertThat(SearchTerms.tsquery("게시판을 찾기")).hasValue("'게시판을':* & '찾기':*");
		assertThat(SearchTerms.tsquery("2026-12-10 node.js a@b.ondolith.test")).hasValue("'2026-12-10':* & 'node.js':* & 'a@b.ondolith.test':*");
		assertThat(SearchTerms.tsquery("हिन्दी")).hasValue("'हिन्दी':*");
		assertThat(SearchTerms.tsquery("x\u0000y\ty\u3000z")).hasValue("'x':* & 'y':* & 'y':* & 'z':*");
		assertThat(SearchTerms.tsquery("it's a\\b")).hasValue("'it':* & 's':* & 'a':* & 'b':*");
		assertThat(SearchTerms.tsquery("x\uD800y\uDC00")).hasValue("'x':* & 'y':*");
		assertThat(SearchTerms.tsquery("²½Ⅻ①")).hasValue("'²½Ⅻ①':*");
		assertThat(SearchTerms.tsquery("ＡＢＣ")).hasValue("'ＡＢＣ':*");
		assertThat(SearchTerms.tsquery("a\u200Bb")).hasValue("'a\u200Bb':*");
		for (String empty : Arrays.asList("<->", "'", "\\", "(", "   ", "", null, "& | ! : * ( ) <->", "\u0000")) {
			assertThat(SearchTerms.tsquery(empty)).as("%s", empty).isEmpty();
		}
	}

	/** 바인드 값은 따옴표·역슬래시·NUL·홀로 선 서로게이트가 없는 따옴표 구절을 & 로 이은 꼴뿐이다 — 구절 밖에 연산자가 설 수 없다. */
	@Test
	void 아스키_글자_하나하나와_홀로_선_서로게이트를_붙여도_따옴표_구절만_나온다() {
		List<String> inputs = new ArrayList<>(List.of("x\uD800y", "\uDFFFx", "x\uDBFF"));
		for (char c = 0; c < 128; c++) {
			inputs.addAll(List.of("x" + c + "y" + c, c + "x", "x" + c));
		}
		for (String in : inputs) {
			assertThat(SearchTerms.tsquery(in)).as("%s", in.chars().boxed().toList())
				.hasValueSatisfying(q -> assertThat(q).matches("'[^'\\\\\\x00\\p{Cs}]+':\\*( & '[^'\\\\\\x00\\p{Cs}]+':\\*)*"));
		}
	}

	@Test
	void 낱말은_열_개_낱말당_오십_코드_포인트까지이고_서로게이트를_가르지_않는다() {
		String eleven = IntStream.rangeClosed(1, 11).mapToObj(i -> "w" + i).collect(Collectors.joining(" "));
		assertThat(SearchTerms.tsquery(eleven))
			.hasValue(IntStream.rangeClosed(1, 10).mapToObj(i -> "'w" + i + "':*").collect(Collectors.joining(" & ")));
		assertThat(SearchTerms.tsquery("a".repeat(60))).hasValue("'" + "a".repeat(50) + "':*");
		String wide = SearchTerms.tsquery("\uD840\uDC00".repeat(60)).orElseThrow();
		assertThat(wide.codePointCount(0, wide.length())).isEqualTo(54);
		assertThat(wide).isEqualTo("'" + "\uD840\uDC00".repeat(50) + "':*");
		assertThat(wide.chars().filter(c -> Character.isSurrogate((char) c)).count()).isEqualTo(100);
	}

	@Test
	void 분해형은_조합형으로_모은_뒤_자른다() {
		assertThat(SearchTerms.tsquery("e\u0301")).isEqualTo(Optional.of("'\u00E9':*"));
		assertThat(SearchTerms.tsquery("\u1112\u1161\u11AB")).isEqualTo(Optional.of("'\uD55C':*"));
	}
}
