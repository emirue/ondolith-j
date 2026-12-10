package dev.ondolithj.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import dev.ondolithj.shared.CustomFields.Def;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.DoubleNode;
import tools.jackson.databind.node.NullNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 글의 커스텀 필드 값 검증기(Phase 2 스펙 4.4, P2C-10, 2-C 계획 해석 3·4). 입력은 JSON 글자이고, 정의는 키 f 하나다(선택형의 선택지는
 * 가·나). JSON 이스케이프는 소스에 두 겹 역빗금으로 적는다 — 글자 그대로의 제어 문자는 JSON 해석기가 먼저 거부한다.
 */
class CustomFieldsTest {

	static final JsonMapper json = JsonMapper.builder().build();

	static JsonNode node(String literal) {
		return json.readTree(literal);
	}

	static ObjectNode obj(String literal) {
		return (ObjectNode) json.readTree(literal);
	}

	static Def def(String key, String type, boolean required) {
		return new Def(key, type, required, type.equals("select") || type.equals("multiselect") ? List.of("가", "나") : List.of());
	}

	static Map<String, String> errors(List<Def> defs, JsonNode input, ObjectNode existing) {
		FieldErrors e = catchThrowableOfType(FieldErrors.class, () -> CustomFields.merge(defs, input, existing, false));
		assertThat(e).as("%s", input).isNotNull();
		return e.errors();
	}

	/** 타입, 맞는 입력과 저장 값의 짝, 틀린 입력. */
	record Row(String type, List<String[]> good, List<String> bad) {
	}

	static final List<Row> TABLE = List.of(
			new Row("text", List.of(new String[] { "\"  가  \"", "\"가\"" }, new String[] { "\"😀\"", "\"😀\"" }),
					List.of("1", "{\"a\":1}", "\"a\\u0000b\"", "\"\\ud800\"", "\"a\\nb\"")),
			new Row("textarea", List.<String[]>of(new String[] { "\"가\\n나\"", "\"가\\n나\"" }), List.of("\"a\\u0000\"", "[]")),
			new Row("number", List.of(new String[] { "1.5", "1.5" }, new String[] { "-3", "-3" },
					new String[] { "12345678901234567890", "12345678901234567890" }), List.of("\"1\"", "1e400", "true")),
			new Row("select", List.<String[]>of(new String[] { "\"가\"", "\"가\"" }), List.of("\"다\"", "[\"가\"]")),
			new Row("checkbox", List.<String[]>of(new String[] { "false", "false" }), List.of("\"true\"", "0")),
			new Row("multiselect", List.of(new String[] { "[\"나\",\"가\"]", "[\"나\",\"가\"]" }, new String[] { "[]", "[]" }),
					List.of("[\"가\",\"가\"]", "[\"다\"]", "\"가\"", "[1]")),
			new Row("date", List.<String[]>of(new String[] { "\"2024-02-29\"", "\"2024-02-29\"" }),
					List.of("\"2026-02-30\"", "\"2026-2-1\"", "\"+2026-01-01\"", "\"２０２６-01-01\"", "\"\"")),
			new Row("url", List.of(new String[] { "\"/a\"", "\"/a\"" }, new String[] { "\"https://x.test/\"", "\"https://x.test/\"" }),
					List.of("\"javascript:alert(1)\"", "\"//evil.test\"", "\"\"")));

	@Test
	void P2C_10_타입_여덟_곱하기_맞음_틀림_없음_null() {
		assertThat(TABLE).extracting(Row::type).containsExactlyElementsOf(CustomFields.TYPES);
		List<String> wrong = new ArrayList<>();
		for (Row row : TABLE) {
			List<Def> defs = List.of(def("f", row.type(), false));
			for (String[] g : row.good()) {
				ObjectNode stored = obj("{\"f\":" + g[1] + "}");
				ObjectNode got = CustomFields.merge(defs, node("{\"f\":" + g[0] + "}"), obj("{}"), false);
				if (!got.equals(stored)) {
					wrong.add(row.type() + " 맞음 " + g[0] + " → " + got);
				}
				// 없음: 보내지 않은 키는 기존 값 그대로, null: 키가 빠진다
				if (!CustomFields.merge(defs, obj("{}"), stored.deepCopy(), false).equals(stored)) {
					wrong.add(row.type() + " 없음 " + g[0]);
				}
				if (!CustomFields.merge(defs, node("{\"f\":null}"), stored.deepCopy(), false).equals(obj("{}"))) {
					wrong.add(row.type() + " null " + g[0]);
				}
			}
			for (String b : row.bad()) {
				try {
					ObjectNode got = CustomFields.merge(defs, node("{\"f\":" + b + "}"), obj("{}"), false);
					wrong.add(row.type() + " 틀림 " + b + " 이 지남 → " + got);
				}
				catch (FieldErrors e) {
					if (!e.errors().equals(Map.of("custom_fields.f", CustomFields.INVALID))) {
						wrong.add(row.type() + " 틀림 " + b + " → " + e.errors());
					}
				}
			}
		}
		assertThat(wrong).isEmpty();
	}

	/** 기본 JsonMapper 는 1e400 을 DoubleNode(Infinity)로 읽는다(Jackson 3.1.7 실측). 그래서 유한성 검사가 필요하다. */
	@Test
	void 범위_밖의_수_1e400_은_무한_DoubleNode_로_읽힌다() {
		JsonNode n = node("1e400");
		assertThat(n).isInstanceOf(DoubleNode.class);
		assertThat(n.doubleValue()).isInfinite();
	}

	@Test
	void 필수는_병합_결과로_본다() {
		List<Def> text = List.of(def("f", "text", true));
		assertThat(CustomFields.merge(text, obj("{}"), obj("{\"f\":\"a\"}"), false)).isEqualTo(obj("{\"f\":\"a\"}"));
		Map<String, String> required = Map.of("custom_fields.f", CustomFields.REQUIRED);
		assertThat(errors(text, obj("{\"f\":\"\"}"), obj("{\"f\":\"a\"}"))).isEqualTo(required);
		assertThat(errors(text, obj("{\"f\":null}"), obj("{\"f\":\"a\"}"))).isEqualTo(required);
		assertThat(errors(text, obj("{}"), obj("{}"))).isEqualTo(required);
		List<Def> checkbox = List.of(def("f", "checkbox", true));
		assertThat(errors(checkbox, obj("{\"f\":false}"), obj("{}"))).isEqualTo(required);
		assertThat(CustomFields.merge(checkbox, obj("{\"f\":true}"), obj("{}"), false)).isEqualTo(obj("{\"f\":true}"));
		// 지금 타입과 맞지 않는 옛 값은 비어 있지 않으면 필수를 지난다(해석 4)
		assertThat(CustomFields.merge(checkbox, obj("{}"), obj("{\"f\":\"x\"}"), false)).isEqualTo(obj("{\"f\":\"x\"}"));
		assertThat(errors(List.of(def("f", "multiselect", true)), obj("{\"f\":[]}"), obj("{}"))).isEqualTo(required);
	}

	@Test
	void 모르는_키는_그_키로_꼴이_아닌_키는_custom_fields_로() {
		List<Def> defs = List.of(def("f", "text", false));
		assertThat(errors(defs, obj("{\"zz\":1}"), obj("{}"))).isEqualTo(Map.of("custom_fields.zz", CustomFields.UNKNOWN));
		for (String key : List.of("__proto__", "A", "a-b", "a.b", "a'b", "a".repeat(33), "")) {
			ObjectNode input = json.createObjectNode();
			input.put(key, 1);
			assertThat(errors(defs, input, obj("{}"))).as("[%s]", key).isEqualTo(Map.of("custom_fields", CustomFields.INVALID));
		}
	}

	static Map<String, String> dropped(List<Def> defs, JsonNode input, ObjectNode existing) {
		FieldErrors e = catchThrowableOfType(FieldErrors.class, () -> CustomFields.merge(defs, input, existing, true));
		assertThat(e).as("%s", input).isNotNull();
		return e.errors();
	}

	/** Review Focus 5: 회원 항목(dropUnknown)은 모르는 키·꼴이 아닌 키를 값과 상관없이 건너뛴다 — null 이어도 옛 값이 남는다. 글 호출은 422 그대로다. */
	@Test
	void dropUnknown_은_모르는_키와_꼴이_아닌_키를_오류_없이_버리고_옛_값을_남긴다() {
		List<Def> defs = List.of(def("f", "text", false));
		ObjectNode existing = obj("{\"gone\":\"old\",\"f\":\"a\"}");
		String longKey = "{\"" + "a".repeat(33) + "\":1}";
		for (String input : List.of("{\"nope\":\"x\"}", "{\"__proto__\":\"x\"}", "{\"a-b\":1}", "{\"\":1}", longKey,
				"{\"gone\":\"new\"}", "{\"gone\":null}")) {
			assertThat(CustomFields.merge(defs, node(input), existing, true)).as(input).isEqualTo(existing);
		}
		assertThat(CustomFields.merge(defs, obj("{\"f\":\"b\",\"nope\":\"x\"}"), existing, true))
			.isEqualTo(obj("{\"gone\":\"old\",\"f\":\"b\"}"));
		assertThat(existing).isEqualTo(obj("{\"gone\":\"old\",\"f\":\"a\"}"));
		// 같은 입력의 글 호출(P2C_2 그대로)
		assertThat(errors(defs, node("{\"nope\":\"x\"}"), existing)).isEqualTo(Map.of("custom_fields.nope", CustomFields.UNKNOWN));
		assertThat(errors(defs, node("{\"gone\":null}"), existing)).isEqualTo(Map.of("custom_fields.gone", CustomFields.UNKNOWN));
		for (String input : List.of("{\"__proto__\":\"x\"}", "{\"a-b\":1}", "{\"\":1}", longKey)) {
			assertThat(errors(defs, node(input), existing)).as(input).isEqualTo(Map.of("custom_fields", CustomFields.INVALID));
		}
	}

	/** Review Focus 5: 키를 버리는 규칙이지 봉투를 받는 규칙이 아니다(해석 3 Ruling 후보). */
	@Test
	void dropUnknown_이어도_객체가_아닌_입력과_정의된_키의_형_위반_필수는_422() {
		List<Def> defs = List.of(def("f", "text", false));
		for (String input : List.of("\"x\"", "[1]", "1")) {
			assertThat(dropped(defs, node(input), obj("{}"))).as(input).isEqualTo(Map.of("custom_fields", CustomFields.INVALID));
		}
		for (String input : List.of("{\"f\":1}", "{\"f\":\"a\\u0000b\"}", "{\"f\":\"\\ud800\"}")) {
			assertThat(dropped(defs, node(input), obj("{}"))).as(input).isEqualTo(Map.of("custom_fields.f", CustomFields.INVALID));
		}
		assertThat(dropped(List.of(def("f", "text", true)), obj("{\"nope\":\"x\"}"), obj("{}")))
			.isEqualTo(Map.of("custom_fields.f", CustomFields.REQUIRED));
	}

	@Test
	void 입력이_객체가_아니면_custom_fields_이고_null_과_NullNode_는_빈_입력() {
		List<Def> defs = List.of(def("f", "text", false));
		for (String input : List.of("[]", "\"x\"", "1")) {
			assertThat(errors(defs, node(input), obj("{}"))).as(input).isEqualTo(Map.of("custom_fields", CustomFields.INVALID));
		}
		assertThat(CustomFields.merge(defs, null, obj("{\"f\":\"a\"}"), false)).isEqualTo(obj("{\"f\":\"a\"}"));
		assertThat(CustomFields.merge(defs, NullNode.getInstance(), obj("{\"f\":\"a\"}"), false)).isEqualTo(obj("{\"f\":\"a\"}"));
	}

	@Test
	void 지운_필드의_옛_값은_남고_existing_은_바뀌지_않는다() {
		List<Def> defs = List.of(def("f", "text", false), def("g", "text", false));
		ObjectNode existing = obj("{\"gone\":\"x\",\"f\":\"a\"}");
		assertThat(CustomFields.merge(defs, obj("{\"f\":\"b\"}"), existing, false)).isEqualTo(obj("{\"gone\":\"x\",\"f\":\"b\"}"));
		assertThat(existing).isEqualTo(obj("{\"gone\":\"x\",\"f\":\"a\"}"));
		assertThat(CustomFields.merge(defs, obj("{\"f\":null}"), existing, false)).isEqualTo(obj("{\"gone\":\"x\"}"));
		assertThat(existing).isEqualTo(obj("{\"gone\":\"x\",\"f\":\"a\"}"));
		// f 를 덮은 뒤 g 에서 오류가 나도 existing 은 그대로다
		assertThat(errors(defs, obj("{\"f\":\"c\",\"g\":1}"), existing)).isEqualTo(Map.of("custom_fields.g", CustomFields.INVALID));
		assertThat(existing).isEqualTo(obj("{\"gone\":\"x\",\"f\":\"a\"}"));
	}

	@Test
	void 여러_오류를_한_번에_모은다() {
		List<Def> defs = List.of(def("f", "number", false), def("g", "date", false));
		assertThat(errors(defs, obj("{\"f\":\"1\",\"g\":\"x\"}"), obj("{}")).keySet())
			.isEqualTo(Set.of("custom_fields.f", "custom_fields.g"));
	}
}
