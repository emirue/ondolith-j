package dev.ondolithj.commerce.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.ondolithj.commerce.catalog.Options.OptionGroup;
import dev.ondolithj.shared.FieldErrors;
import java.text.Normalizer;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** 옵션 정규화·곱·포함·라벨(3-A2 스펙 A2-2, P3A2-8). 순수 함수라 DB·Spring 없이 돈다. */
class OptionsTest {

	static OptionGroup g(String name, String... values) {
		return new OptionGroup(name, List.of(values));
	}

	static OptionGroup many(String name, int n) {
		return new OptionGroup(name, IntStream.rangeClosed(1, n).mapToObj(i -> "v" + i).toList());
	}

	@Test
	void 곱은_그룹_순서의_사전순이고_그룹이_없으면_빈_객체_하나() {
		List<Map<String, String>> p = Options.product(List.of(g("색상", "빨강", "파랑"), g("사이즈", "S", "M")));
		assertThat(p).containsExactly(Map.of("색상", "빨강", "사이즈", "S"), Map.of("색상", "빨강", "사이즈", "M"),
				Map.of("색상", "파랑", "사이즈", "S"), Map.of("색상", "파랑", "사이즈", "M"));
		assertThat(p).allSatisfy(m -> assertThat(m.keySet()).containsExactly("색상", "사이즈"));
		assertThat(Options.product(List.of())).containsExactly(Map.of());
	}

	static Stream<Arguments> bad() {
		List<String> fiftyOne = IntStream.rangeClosed(1, 51).mapToObj(i -> "v" + i).toList();
		return Stream.of(
				Arguments.of(List.of(g("a", "1"), g("b", "1"), g("c", "1"), g("d", "1")), "옵션 그룹은 3개까지입니다"),
				Arguments.of(List.of(new OptionGroup("색상", List.of())), "값은 그룹마다 1~50개입니다"),
				Arguments.of(List.of(new OptionGroup("색상", null)), "값은 그룹마다 1~50개입니다"),
				Arguments.of(List.of(new OptionGroup("색상", fiftyOne)), "값은 그룹마다 1~50개입니다"),
				Arguments.of(List.of(g("색상", "빨강", "빨강")), "한 그룹에 같은 값이 있습니다"),
				Arguments.of(List.of(g("색상", "빨강"), g("색상", "파랑")), "같은 이름의 그룹이 있습니다"),
				Arguments.of(List.of(g("가".repeat(51), "빨강")), "그룹 이름 — 50자 이하"),
				Arguments.of(List.of(g("a\u0001", "빨강")), "그룹 이름 — 쓸 수 없는 문자가 있습니다"),
				Arguments.of(List.of(g("  ", "빨강")), "그룹 이름 — 필수입니다"),
				Arguments.of(List.of(g("색상", "가".repeat(51))), "값 — 50자 이하"),
				Arguments.of(List.of(g("색상", "a\u0001")), "값 — 쓸 수 없는 문자가 있습니다"),
				Arguments.of(List.of(many("a", 12), many("b", 42)), "조합이 500개를 넘습니다"),
				Arguments.of(List.of(g("색상", Normalizer.normalize("빨강", Normalizer.Form.NFD), "빨강")),
						"한 그룹에 같은 값이 있습니다"));
	}

	@ParameterizedTest
	@MethodSource("bad")
	void P3A2_8_칸_검사_표(List<OptionGroup> in, String message) {
		assertThatThrownBy(() -> Options.normalize(in))
			.isInstanceOfSatisfying(FieldErrors.class, e -> assertThat(e.errors()).containsExactly(Map.entry("options", message)));
	}

	@Test
	void P3A2_8_통과하는_입력은_앞뒤_공백을_떼고_NFC_로_맞추며_섞인_영폭_문자는_그대로() {
		assertThat(Options.normalize(null)).isEmpty();
		assertThat(Options.normalize(List.of(many("a", 50), many("b", 10)))).hasSize(2);
		String nfd = Normalizer.normalize("빨강", Normalizer.Form.NFD);
		assertThat(nfd).isNotEqualTo("빨강");
		assertThat(Options.normalize(List.of(g(" " + Normalizer.normalize("색상", Normalizer.Form.NFD) + " ", " 빨강 ", nfd + "x",
				"빨​강")))).containsExactly(g("색상", "빨강", "빨강x", "빨​강"));
	}

	@Test
	void 포함_판정은_키_집합과_값이_모두_맞을_때만() {
		List<OptionGroup> groups = List.of(g("색상", "빨강", "파랑"), g("사이즈", "S"));
		assertThat(Options.contains(groups, Map.of("색상", "빨강", "사이즈", "S"))).isTrue();
		assertThat(Options.contains(groups, Map.of("색상", "빨강"))).isFalse();
		assertThat(Options.contains(groups, Map.of("색상", "빨강", "사이즈", "S", "무게", "1kg"))).isFalse();
		assertThat(Options.contains(groups, Map.of("색상", "노랑", "사이즈", "S"))).isFalse();
		assertThat(Options.contains(List.of(), Map.of())).isTrue();
		assertThat(Options.contains(groups, Map.of())).isFalse();
	}

	@Test
	void 라벨은_곱_안이면_옵션_순서_곱_밖이면_키_코드_단위_순() {
		List<OptionGroup> groups = List.of(g("사이즈", "L"), g("색상", "빨강"));
		assertThat(Options.label(groups, Map.of("색상", "빨강", "사이즈", "L"))).isEqualTo("L / 빨강");
		// 「무」 U+BB34 < 「색」 U+C0C9
		assertThat(Options.label(groups, Map.of("색상", "빨강", "무게", "1kg"))).isEqualTo("1kg / 빨강");
		assertThat(Options.label(groups, Map.of())).isEqualTo("옵션 없음");
	}
}
