package dev.ondolithj.shared;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 6-C 숨은 칸: 없거나 빈 값은 사람의 제출이고, 공백 하나라도 있으면 채운 것이다(원문 {@code != ""}). */
class HoneypotTest {

	@Test
	void 없거나_빈_값은_채우지_않은_것() {
		assertThat(Honeypot.filled(null)).isFalse();
		assertThat(Honeypot.filled("")).isFalse();
	}

	@Test
	void 공백_하나라도_있으면_채운_것() {
		assertThat(Honeypot.filled(" ")).isTrue();
		assertThat(Honeypot.filled("x")).isTrue();
	}
}
