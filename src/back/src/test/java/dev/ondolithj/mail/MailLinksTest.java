package dev.ondolithj.mail;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MailLinksTest {

	private static String base(String siteUrl) {
		return new MailLinks(siteUrl).base().toString();
	}

	@Test
	void 기준_주소는_scheme_host_port_뿐이다() {
		assertThat(base("https://site.ondolith.test/sub/?q=1#x")).isEqualTo("https://site.ondolith.test");
		assertThat(base("https://u@site.ondolith.test")).isEqualTo("https://site.ondolith.test");
		assertThat(base("http://site.ondolith.test:8080/")).isEqualTo("http://site.ondolith.test:8080");
		// 포트가 없으면 URI.getPort() 는 -1 이다 — 이어 붙이면 「:-1」 이 붙는다
		assertThat(base("http://site.ondolith.test")).isEqualTo("http://site.ondolith.test");
	}

	@Test
	void IPv6_호스트는_대괄호_그대로() {
		assertThat(base("http://[::1]:8080/a")).isEqualTo("http://[::1]:8080");
	}
}
