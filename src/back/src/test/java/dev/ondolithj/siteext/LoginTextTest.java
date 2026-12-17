package dev.ondolithj.siteext;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 인증번호 문자 내용(사이트 확장 스펙 3.3, 원문 internal/sms LoginText). SMS 는 EUC-KR 90바이트까지다 — 원문처럼 ASCII 1바이트, 그 밖 2바이트로 세고(문자셋을
 * 쓰지 않는다), 넘치면 사이트 이름만 코드포인트 단위로 줄인다. 인증번호와 시한은 줄이지 않는다.
 */
class LoginTextTest {

	@Test
	void 짧은_이름은_그대로다() {
		assertThat(SmsQueue.loginText("주원산림", "123456")).isEqualTo("[주원산림] 인증번호 123456 (5분)");
		assertThat(SmsQueue.loginText("  ", "111111")).isEqualTo("인증번호 111111 (5분)");
		assertThat(SmsQueue.loginText(null, "111111")).isEqualTo("인증번호 111111 (5분)");
	}

	@Test
	void 긴_사이트_이름도_90바이트_안에_든다() {
		String text = SmsQueue.loginText("가".repeat(60), "654321");
		assertThat(SmsQueue.euckrLength(text)).isLessThanOrEqualTo(90);
		assertThat(text).startsWith("[가").endsWith("] 인증번호 654321 (5분)");
		// 바로 한 글자 더 넣으면 넘친다 — 남는 자리를 다 쓴다
		String name = text.substring(1, text.indexOf(']'));
		assertThat(SmsQueue.euckrLength("[" + name + "가] 인증번호 654321 (5분)")).isGreaterThan(90);
		// 서로게이트 쌍을 가르지 않는다(코드포인트 단위)
		String emoji = SmsQueue.loginText("😀".repeat(60), "654321");
		assertThat(SmsQueue.euckrLength(emoji)).isLessThanOrEqualTo(90);
		assertThat(new String(emoji.getBytes(java.nio.charset.StandardCharsets.UTF_8), java.nio.charset.StandardCharsets.UTF_8))
			.isEqualTo(emoji).startsWith("[😀");
	}

	@Test
	void 바이트는_ASCII_1_그_밖_2로_센다() {
		Map.of("", 0, "abc", 3, "가나", 4, "a가", 3, "😀", 2).forEach((s, n) -> assertThat(SmsQueue.euckrLength(s)).as(s).isEqualTo(n));
	}
}
