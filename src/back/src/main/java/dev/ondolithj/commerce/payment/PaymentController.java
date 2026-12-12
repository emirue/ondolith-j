package dev.ondolithj.commerce.payment;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

/** 결제 준비·승인(3-D 스펙 2.1·2.2)과 저장 전 원문 가림(PD-20). */
final class PaymentController {

	static final String MASKED = "[가림]";

	static final String UNPARSED = "{\"masked\":\"파싱 실패로 원문을 버렸습니다\"}";

	/** 값을 통째로 가리는 키 이름(소문자 비교). */
	private static final Set<String> CARD_KEYS = Set.of("cardnumber", "number", "pan", "cvc", "cvv", "expirydate", "expyear",
			"expmonth", "secret");

	/** 앞뒤가 숫자가 아닌 숫자 13~19자(14절 M-4 — 주문번호·16진 키의 숫자 줄을 건드리지 않게 좁혔다). */
	private static final Pattern DIGITS = Pattern.compile("(?<![0-9])[0-9]{13,19}(?![0-9])");

	/** PG 200 원문을 raw_response 에 넣기 전에 가린다. 파싱이 실패하면 원문을 버리고 {@link #UNPARSED}. */
	static String mask(JsonMapper json, String raw) {
		JsonNode root;
		try {
			root = raw == null ? null : json.readTree(raw);
		}
		catch (JacksonException e) {
			return UNPARSED;
		}
		if (root == null || root.isMissingNode()) {
			return UNPARSED;
		}
		return json.writeValueAsString(walk(root, ""));
	}

	/** key 는 이 값이 달린 칸 이름(배열 원소는 배열의 칸 이름). 문자열이 아닌 값은 키로만 가린다. */
	private static JsonNode walk(JsonNode node, String key) {
		if (node instanceof ObjectNode o) {
			for (Map.Entry<String, JsonNode> e : List.copyOf(o.properties())) {
				String k = e.getKey().toLowerCase(Locale.ROOT);
				o.set(e.getKey(), CARD_KEYS.contains(k) ? StringNode.valueOf(MASKED) : walk(e.getValue(), k));
			}
			return o;
		}
		if (node instanceof ArrayNode a) {
			for (int i = 0; i < a.size(); i++) {
				a.set(i, walk(a.get(i), key));
			}
			return a;
		}
		if (node.isString() && !(key.equals("orderid") || key.equals("paymentkey") || key.endsWith("key"))) {
			return StringNode.valueOf(DIGITS.matcher(node.stringValue()).replaceAll(MASKED));
		}
		return node;
	}
}
