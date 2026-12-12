package dev.ondolithj.commerce.catalog;

import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.SiteName;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 옵션 그룹의 정규화·곱·포함·라벨(3-A2 스펙 A2-2, 2.2 1). 순수 함수다 — DB·Spring 을 모른다. 조합의 option_values 는 그룹 이름을 키로 한
 * 객체이고, 옵션 없는 상품의 조합은 {} 하나다.
 */
public final class Options {

	static final int MAX_GROUPS = 3;

	static final int MAX_VALUES = 50;

	static final int MAX_COMBOS = 500;

	// ponytail: 조합은 지우지 않아(판매 중지만) 이름 바꾸기마다 최대 500행이 쌓인다 — 2,000 에 닿은 상품은 새 조합을 만드는 옵션 저장을 못 한다.
	// 3-C 가 주문이 가리키지 않는 판매 중지 조합의 지우기를 더할 때 올린다(R-21)
	static final int MAX_ROWS = 2_000;

	/** 그룹 이름과 값 하나의 글자 수 상한. */
	private static final int MAX_TEXT = 50;

	/** 상세 응답과 옵션 저장 본문이 함께 쓴다. */
	public record OptionGroup(String name, List<String> values) {
	}

	private Options() {
	}

	/**
	 * 앞뒤 공백을 떼고 NFC 로 맞춘 그룹 목록. 맥의 NFD 한글이 다른 키·다른 값이 되지 않게 비교 전에 맞춘다. 글자와 섞인 영폭 문자(\p{Cf})는
	 * 받는다(SiteName 규칙). 문제가 있으면 첫 문제 하나를 errors.options 로 던진다.
	 */
	static List<OptionGroup> normalize(List<OptionGroup> in) {
		List<OptionGroup> groups = in == null ? List.of() : in;
		if (groups.size() > MAX_GROUPS) {
			throw bad("옵션 그룹은 3개까지입니다");
		}
		List<OptionGroup> out = new ArrayList<>();
		Set<String> names = new HashSet<>();
		long combos = 1;
		for (OptionGroup g : groups) {
			OptionGroup group = g == null ? new OptionGroup(null, null) : g;
			String name = nfc(group.name());
			SiteName.error(name, MAX_TEXT).ifPresent(m -> {
				throw bad("그룹 이름 — " + m);
			});
			List<String> raw = group.values() == null ? List.of() : group.values();
			if (raw.isEmpty() || raw.size() > MAX_VALUES) {
				throw bad("값은 그룹마다 1~50개입니다");
			}
			List<String> values = new ArrayList<>();
			for (String r : raw) {
				String v = nfc(r);
				SiteName.error(v, MAX_TEXT).ifPresent(m -> {
					throw bad("값 — " + m);
				});
				if (values.contains(v)) {
					throw bad("한 그룹에 같은 값이 있습니다");
				}
				values.add(v);
			}
			if (!names.add(name)) {
				throw bad("같은 이름의 그룹이 있습니다");
			}
			combos *= values.size();
			out.add(new OptionGroup(name, List.copyOf(values)));
		}
		if (combos > MAX_COMBOS) {
			throw bad("조합이 500개를 넘습니다");
		}
		return List.copyOf(out);
	}

	/** 값의 곱. 그룹 순서의 사전순이고 키 순서도 그룹 순이다. 그룹이 없으면 [{}]. */
	static List<Map<String, String>> product(List<OptionGroup> groups) {
		List<Map<String, String>> acc = new ArrayList<>();
		acc.add(new LinkedHashMap<>());
		for (OptionGroup g : groups) {
			List<Map<String, String>> next = new ArrayList<>();
			for (Map<String, String> m : acc) {
				for (String v : g.values()) {
					Map<String, String> c = new LinkedHashMap<>(m);
					c.put(g.name(), v);
					next.add(c);
				}
			}
			acc = next;
		}
		return acc;
	}

	/** 지금 그룹의 곱에 드는가: 키 집합이 그룹 이름 집합과 같고, 값마다 그 그룹의 값에 있다. */
	static boolean contains(List<OptionGroup> groups, Map<String, String> values) {
		if (values.size() != groups.size()) {
			return false;
		}
		for (OptionGroup g : groups) {
			String v = values.get(g.name());
			if (v == null || !g.values().contains(v)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * 화면과 작업 로그의 조합 이름. 곱 안이면 그룹 순서, 곱 밖이면 지금 옵션에 그 키의 순서가 없어 키의 UTF-16 코드 단위 순(String.compareTo
	 * — JS 기본 sort 와 같다)으로 값을 잇는다.
	 */
	public static String label(List<OptionGroup> groups, Map<String, String> values) {
		if (values.isEmpty()) {
			return "옵션 없음";
		}
		List<String> keys = contains(groups, values) ? groups.stream().map(OptionGroup::name).toList()
				: values.keySet().stream().sorted().toList();
		return keys.stream().map(values::get).collect(Collectors.joining(" / "));
	}

	private static String nfc(String raw) {
		return Normalizer.normalize(SiteName.strip(raw), Normalizer.Form.NFC);
	}

	private static FieldErrors bad(String message) {
		return new FieldErrors(Map.of("options", message));
	}
}
