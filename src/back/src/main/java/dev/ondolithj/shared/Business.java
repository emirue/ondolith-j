package dev.ondolithj.shared;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 사업자 정보 열 칸(3-A1 스펙 A1-9). settings 의 business.<키> 행이고 공개 값이다. 요청(SettingsRequest — 칸 null 은 그대로)과
 * 응답(/api/site — 없는 키는 "")이 같이 쓴다. 키·순서는 원문 terms.go 와 같다.
 */
public record Business(String name, String owner, String regNo, String salesNo, String address, String phone, String email,
		String privacyOn, String fax, String hours) {

	public static final List<String> KEYS = List.of("name", "owner", "reg_no", "sales_no", "address", "phone", "email",
			"privacy_on", "fax", "hours");

	/** settings 값(키 business.<k>)에서. 없는 키는 "". */
	public static Business of(Map<String, String> settings) {
		List<String> v = KEYS.stream().map(k -> settings.getOrDefault("business." + k, "")).toList();
		return new Business(v.get(0), v.get(1), v.get(2), v.get(3), v.get(4), v.get(5), v.get(6), v.get(7), v.get(8), v.get(9));
	}

	/** KEYS 순서의 키 → 값. 값은 null 일 수 있다(요청에서 빠진 칸). */
	public Map<String, String> byKey() {
		List<String> v = Arrays.asList(name, owner, regNo, salesNo, address, phone, email, privacyOn, fax, hours);
		Map<String, String> m = new LinkedHashMap<>();
		for (int i = 0; i < KEYS.size(); i++) {
			m.put(KEYS.get(i), v.get(i));
		}
		return m;
	}
}
