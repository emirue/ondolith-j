package dev.ondolithj.shared;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.postgresql.util.PSQLException;
import org.springframework.dao.DataIntegrityViolationException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * 커스텀 필드 값 검증기(Phase 2 스펙 4.4·8.4, 2-C 계획 해석 2·3·4). posts·users 의 custom_fields 에 쓰는 길은 merge 하나다(BQ18).
 * 글은 모르는 키가 422 이고, 회원 항목(dropUnknown)은 조용히 버린다. 결과는 existing 의
 * 사본에 입력 키를 덮은 것 — 보내지 않은 키(지운 필드의 옛 값 포함)는 남고, null 은 키를 뺀다. 오류는 한 번에 모아 FieldErrors 로 던진다.
 * 필드별 길이·범위 상한은 없고(BQ19) 총량은 DB CHECK(posts_custom_fields_shape)가 잰다(해석 5).
 */
public final class CustomFields {

	/** 필드 키 꼴. 늘 matches() 로 본다. */
	public static final Pattern KEY = Pattern.compile("[a-z][a-z0-9_]{0,31}");

	/** V15 field_type CHECK 와 같은 순서. */
	public static final List<String> TYPES = List.of("text", "textarea", "number", "select", "checkbox", "multiselect", "date",
			"url");

	public static final String UNKNOWN = "알 수 없는 항목입니다", REQUIRED = "입력해 주세요", INVALID = "올바른 값이 아닙니다";

	private static final String FIELD = "custom_fields";

	// jsonb 는 NUL(U+0000)을 받지 않아(22P05) 저장이 500 이 된다. 짝 없는 서로게이트도 거부한다(정규식은 코드 포인트로 돌아 짝 맞은 쌍은 지난다)
	private static final Pattern TEXT_BAD = Pattern.compile("[\\p{Cc}\\p{Cs}]");

	private static final Pattern TEXTAREA_BAD = Pattern.compile("[\\p{Cc}\\p{Cs}&&[^\\n\\r\\t]]");

	// ASCII 숫자만(전각 숫자·부호를 먼저 떨어뜨린다). ISO_LOCAL_DATE 는 STRICT 라 2026-02-30 을 거부한다
	private static final Pattern DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");

	public record Def(String key, String type, boolean required, List<String> options) {
	}

	private CustomFields() {
	}

	/**
	 * 정의 만들기·수정이 함께 쓰는 칸 검사(2-C 해석 6, 2-G 해석 2). 게시판 필드와 회원 항목이 예약 키만 달리 넘긴다. 바꿀 수 있는 맵을
	 * 돌려준다 — 칸 이름은 key·label·type·options·sort_order.
	 */
	public static Map<String, String> defErrors(String key, String label, String type, List<String> options,
			BigDecimal sortOrder, Set<String> reserved) {
		Map<String, String> errors = new HashMap<>();
		if (key == null || key.isEmpty()) {
			errors.put("key", "필수입니다");
		}
		else if (!KEY.matcher(key).matches()) {
			errors.put("key", "소문자로 시작하는 소문자·숫자·밑줄 32자 이하");
		}
		else if (reserved.contains(key)) {
			errors.put("key", "쓸 수 없는 키입니다");
		}
		SiteName.error(label, 100).ifPresent(m -> errors.put("label", m));
		// null 을 먼저 본다 — 불변 Set 의 contains(null) 은 NPE(500)다(2-C 최종 검토 M-1)
		if (type == null || !TYPES.contains(type)) {
			errors.put("type", "알 수 없는 타입입니다");
		}
		List<String> opts = options == null ? List.of() : options;
		boolean choice = "select".equals(type) || "multiselect".equals(type);
		if (choice && (opts.isEmpty() || opts.size() > 50)) {
			errors.put("options", "선택지를 1~50개 넣으세요");
		}
		else if (!choice && !opts.isEmpty()) {
			errors.put("options", "이 타입은 선택지를 받지 않습니다");
		}
		else {
			Set<String> seen = new HashSet<>();
			for (String o : opts) {
				if (SiteName.error(o, 100).isPresent()) {
					errors.put("options", "선택지는 1~100자 글자입니다");
					break;
				}
				if (!seen.add(SiteName.strip(o))) {
					errors.put("options", "같은 선택지가 있습니다");
					break;
				}
			}
		}
		if (sortOrder != null) {
			try {
				sortOrder.intValueExact(); // 소수부가 있거나 int 밖이면 던진다(1.0·1e2 는 받는다)
			}
			catch (ArithmeticException e) {
				errors.put("sort_order", "정수로 입력하세요");
			}
		}
		return errors;
	}

	public static ObjectNode merge(List<Def> defs, JsonNode input, ObjectNode existing, boolean dropUnknown) {
		Map<String, Def> byKey = new HashMap<>();
		defs.forEach(d -> byKey.put(d.key(), d));
		ObjectNode out = existing.deepCopy();
		Map<String, String> errors = new LinkedHashMap<>();
		if (input != null && !input.isNull()) {
			if (!input.isObject()) {
				errors.put(FIELD, INVALID);
			}
			else {
				for (Map.Entry<String, JsonNode> e : input.properties()) {
					String key = e.getKey();
					// 회원 항목은 정의에 없는 키(꼴이 아닌 키 포함)를 값과 상관없이 건너뛴다 — null 이어도 옛 값이 남는다(2-G 해석 3)
					if (dropUnknown && !byKey.containsKey(key)) {
						continue;
					}
					// 꼴이 아닌 키는 오류 키로 되돌리지 않는다(스펙 4.4)
					if (!KEY.matcher(key).matches()) {
						errors.put(FIELD, INVALID);
						continue;
					}
					Def def = byKey.get(key);
					if (def == null) {
						errors.put(FIELD + "." + key, UNKNOWN);
						continue;
					}
					if (e.getValue().isNull()) {
						out.remove(key);
						continue;
					}
					JsonNode v = value(def, e.getValue());
					if (v == null) {
						errors.put(FIELD + "." + key, INVALID);
					}
					else {
						out.set(key, v);
					}
				}
			}
		}
		for (Def d : defs) {
			if (d.required() && empty(out.get(d.key()))) {
				errors.putIfAbsent(FIELD + "." + d.key(), REQUIRED);
			}
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		return out;
	}

	/** 저장할 값, 맞지 않으면 null. 객체 값은 어느 타입에서도 맞지 않는다. */
	private static JsonNode value(Def def, JsonNode v) {
		return switch (def.type()) {
			case "text", "textarea" -> {
				if (!v.isString()) {
					yield null;
				}
				String s = SiteName.strip(v.asString());
				yield (def.type().equals("text") ? TEXT_BAD : TEXTAREA_BAD).matcher(s).find() ? null
						: JsonNodeFactory.instance.stringNode(s);
			}
			// JS 가 Infinity 로 읽는 값(1e400, 자릿수 400의 정수)을 거부한다. numberValue 는 Double·BigDecimal·BigInteger 를 같게 다룬다
			case "number" -> v.isNumber() && Double.isFinite(v.numberValue().doubleValue()) ? v : null;
			case "select" -> v.isString() && def.options().contains(v.asString()) ? v : null;
			case "checkbox" -> v.isBoolean() ? v : null;
			case "multiselect" -> {
				if (!v.isArray()) {
					yield null;
				}
				Set<String> seen = new HashSet<>();
				for (JsonNode item : v) {
					if (!item.isString() || !def.options().contains(item.asString()) || !seen.add(item.asString())) {
						yield null;
					}
				}
				yield v;
			}
			case "date" -> v.isString() && DATE.matcher(v.asString()).matches() && realDate(v.asString()) ? v : null;
			case "url" -> v.isString() && LinkCheck.ok(v.asString()) ? v : null;
			default -> null;
		};
	}

	/**
	 * 이 이름의 CHECK 위반(23514)인가(해석 5). 총량 CHECK 는 PG 가 잰 jsonb 텍스트 바이트라 Java 로 미리 재지 않고, 그 위반만 422 로 바꾼다 —
	 * 다른 무결성 오류는 부른 쪽이 그대로 던진다.
	 */
	public static boolean violates(DataIntegrityViolationException e, String constraint) {
		return e.getMostSpecificCause() instanceof PSQLException x && "23514".equals(x.getSQLState())
				&& x.getServerErrorMessage() != null && constraint.equals(x.getServerErrorMessage().getConstraint());
	}

	private static boolean realDate(String s) {
		try {
			LocalDate.parse(s, DateTimeFormatter.ISO_LOCAL_DATE);
			return true;
		}
		catch (DateTimeParseException e) {
			return false;
		}
	}

	/** 필수 판정의 「비었음」: 없음·null·빈 글자·빈 배열·false. 지금 타입과 맞지 않는 옛 값도 비어 있지 않으면 지난다. */
	private static boolean empty(JsonNode v) {
		return v == null || v.isNull() || (v.isString() && v.asString().isEmpty()) || (v.isArray() && v.isEmpty())
				|| (v.isBoolean() && !v.asBoolean());
	}
}
