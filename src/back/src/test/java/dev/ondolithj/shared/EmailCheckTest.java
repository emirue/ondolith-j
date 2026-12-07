package dev.ondolithj.shared;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.hibernate.validator.messageinterpolation.ParameterMessageInterpolator;
import org.junit.jupiter.api.Test;

/** 사용자 주소의 서버 판정(1-E 스펙 6.12·M-7, 1-E2 계획 해석 3·5). 관리자 생성·A-205 발신 주소가 같은 함수를 쓴다. */
class EmailCheckTest {

	static final String FORMAT = "이메일 형식이 아닙니다";

	// EL 없이 — 문구는 쓰지 않고 위반이 있는지만 본다
	final EmailCheck check = new EmailCheck(Validation.byDefaultProvider().configure()
		.messageInterpolator(new ParameterMessageInterpolator()).buildValidatorFactory().getValidator());

	/** 길이 n 의 형식이 맞는 주소. 로컬 64자·라벨 63자 이하라 @Email 의 다른 상한에 걸리지 않는다(MailApiTest.email 꼴). */
	static String email(int n) {
		return "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(n - 207) + ".ondolith.test";
	}

	/** 출력 가능한 ASCII 밖의 글자를 코드값으로 — 실패한 줄을 읽을 수 있게. */
	static String show(String v) {
		return v == null ? "null"
				: v.codePoints()
					.mapToObj(c -> c >= 0x21 && c <= 0x7E ? Character.toString(c) : String.format("<U+%04X>", c))
					.collect(Collectors.joining());
	}

	record Row(String raw, String expected) {
	}

	@Test
	void 판정_차례와_문구() {
		List<Row> rows = new ArrayList<>();
		for (String ok : new String[] { "someone@ondolith.test", " someone@ondolith.test ",
				"　someone@ondolith.test　", "a+b@ondolith.test", email(254) }) {
			rows.add(new Row(ok, null));
		}
		for (String blank : new String[] { null, "", "   " }) {
			rows.add(new Row(blank, "필수입니다"));
		}
		rows.add(new Row(email(255), "254자 이하"));
		for (String bad : new String[] {
				// 제어 문자
				"a\r\nb@ondolith.test", "a\tb@ondolith.test", "a\u0000b@ondolith.test", "a\u0085b@ondolith.test",
				"a@ondolith.test\r\nBcc: x@ondolith.test",
				// 봉투 안전(Ruling 후보, 해석 3) — @Email 은 로컬 부분의 U+0080 이상을 통과시킨다
				" someone@ondolith.test", "﻿someone@ondolith.test", "š@ondolith.test",
				"a b@ondolith.test", "a@š.test",
				// 형식
				"a b@ondolith.test", "not-an-email" }) {
			rows.add(new Row(bad, FORMAT));
		}
		List<String> wrong = new ArrayList<>();
		for (Row row : rows) {
			Optional<String> got = check.error(row.raw());
			if (!got.equals(Optional.ofNullable(row.expected()))) {
				wrong.add(show(row.raw()) + " → " + got.orElse("통과") + " (기대 " + Optional.ofNullable(row.expected()).orElse("통과") + ")");
			}
		}
		assertThat(wrong).isEmpty();
	}

	/** 20절 12 의 사실 — 서버 strip 은 프런트의 JS trim 보다 좁다. */
	@Test
	void Java_strip_은_U3000_은_빼고_NBSP_와_BOM_은_남긴다() {
		assertThat("　a@ondolith.test　".strip()).isEqualTo("a@ondolith.test");
		assertThat(" a@ondolith.test ".strip()).isEqualTo(" a@ondolith.test ");
		assertThat("﻿a@ondolith.test﻿".strip()).isEqualTo("﻿a@ondolith.test﻿");
	}

	@Test
	void 정규화는_strip_뒤_소문자() {
		assertThat(EmailCheck.normalize(" A@Ondolith.test ")).isEqualTo("a@ondolith.test");
	}
}
