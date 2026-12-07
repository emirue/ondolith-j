package dev.ondolithj.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 인증·가입 설정 키 셋을 읽는 한 함수(1-E 스펙 3.1·3.4, 16절 N-28). 모르는 값은 강한 쪽이다. */
class AuthSettingsTest {

	static Map<String, String> all(String v) {
		return Map.of("auth.email_verification_required", v, "auth.signup_method", v, "auth.signup_closed", v);
	}

	@Test
	void 행이_없으면_켬_link_받음() {
		AuthSettings s = AuthSettings.of(Map.of());
		assertThat(s).isEqualTo(new AuthSettings(true, "link", false));
		assertThat(AuthSettings.of(Map.of("auth.email_verification_required", "false", "auth.signup_method", "password",
				"auth.signup_closed", "true"))).isEqualTo(new AuthSettings(false, "password", true));
		assertThat(AuthSettings.of(all("false")).closed()).isFalse();
		assertThat(AuthSettings.KEYS).containsExactly("auth.email_verification_required", "auth.signup_method",
				"auth.signup_closed");
	}

	/** 손으로 넣은 값 하나로 확인 전 계정이 로그인되지 않게(3.1). 대문자 FALSE 도 켬이다. */
	@ParameterizedTest
	@ValueSource(strings = { "yes", "PASSWORD", "1", "TRUE", "FALSE", "" })
	void 알_수_없는_값은_켬_link_닫힘(String v) {
		assertThat(AuthSettings.of(all(v))).isEqualTo(new AuthSettings(true, "link", true));
	}

	@Test
	void 가입_가능은_닫히지_않았고_인증_끔이거나_메일_있음() {
		for (boolean required : new boolean[] { true, false }) {
			for (boolean closed : new boolean[] { true, false }) {
				for (boolean mail : new boolean[] { true, false }) {
					assertThat(new AuthSettings(required, "link", closed).signupOpen(mail))
						.as("인증 %s 닫힘 %s 메일 %s", required, closed, mail)
						.isEqualTo(!closed && (!required || mail));
				}
			}
		}
	}

	@Test
	void 끔이면_방식을_읽지_않고_OFF() {
		assertThat(AuthSettings.of(Map.of("auth.email_verification_required", "false", "auth.signup_method", "password"))
			.branch()).isEqualTo(AuthSettings.Branch.OFF);
		assertThat(AuthSettings.of(Map.of("auth.email_verification_required", "false")).branch())
			.isEqualTo(AuthSettings.Branch.OFF);
		assertThat(AuthSettings.of(Map.of("auth.signup_method", "password")).branch()).isEqualTo(AuthSettings.Branch.PASSWORD);
		assertThat(AuthSettings.of(Map.of()).branch()).isEqualTo(AuthSettings.Branch.LINK);
	}
}
