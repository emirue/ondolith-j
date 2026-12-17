package dev.ondolithj.site;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** 휴대폰 번호 정규화(사이트 확장 스펙 2.3, 원문 internal/applogin NormalizePhone). 모양이 하나여야 상한도 인증번호도 한 사람에게 하나다. */
class PhonesTest {

	@Test
	void 국가번호와_기호를_걷어_숫자만_남긴다() {
		assertThat(Phones.normalize("+82 10-1234-5678")).contains("01012345678");
		assertThat(Phones.normalize("821012345678")).contains("01012345678");
		assertThat(Phones.normalize("+82 010-1234-5678")).contains("01012345678");
		assertThat(Phones.normalize("010-1234-5678")).contains("01012345678");
		assertThat(Phones.normalize("011 234 5678")).contains("0112345678");
	}

	@Test
	void 공백_점_괄호는_받는다() {
		assertThat(Phones.normalize("(010) 1234.5678")).contains("01012345678");
	}

	@Test
	void 다른_문자는_거부한다() {
		for (String bad : List.of("010-1234-567a", "010_1234_5678", "010/1234/5678", "０１０12345678", "010 1234 5678\n", "")) {
			assertThat(Phones.normalize(bad)).as(bad).isEmpty();
		}
		assertThat(Phones.normalize(null)).isEmpty();
	}

	@Test
	void 휴대폰_모양이_아니면_거부한다() {
		// 9자리·12자리, 01 로 시작하지 않는 번호
		for (String bad : List.of("010123456", "010123456789", "0212345678", "82212345678", "1012345678")) {
			assertThat(Phones.normalize(bad)).as(bad).isEmpty();
		}
	}

	@Test
	void 로그에는_가운데를_가린다() {
		assertThat(Phones.mask("01012345678")).isEqualTo("010****5678");
		assertThat(Phones.mask("0101234567")).isEqualTo("010***4567");
		assertThat(Phones.mask("123")).isEqualTo("***");
		assertThat(Phones.mask("")).isEmpty();
	}
}
