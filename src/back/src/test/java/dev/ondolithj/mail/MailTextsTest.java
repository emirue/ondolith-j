package dev.ondolithj.mail;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.mail.MailTexts.Text;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 메일 문구 3·4·5번(1-E 스펙 8절). 문구 전체가 아니라 형식·첫 링크·사이트 이름·만료 숫자만 본다(5.2). */
class MailTextsTest {

	interface TokenMail {

		Text make(String siteName, URI link, URI resetPage, int minutes);
	}

	static final URI LINK = URI.create("https://site.ondolith.test/password/new#" + "T".repeat(43));

	static final URI RESET = URI.create("https://site.ondolith.test/password/reset");

	static final List<TokenMail> ALL = List.of(MailTexts::passwordReset, MailTexts::passwordResetForced,
			MailTexts::accountCreated);

	@Test
	void 토큰_메일_셋은_첫_주소가_토큰_링크이고_그_줄에_혼자다() {
		for (TokenMail m : ALL) {
			List<String> links = m.make("시험 사이트", LINK, RESET, 30).body().lines().filter(l -> l.contains("http")).toList();
			assertThat(links).containsExactly(LINK.toString(), RESET.toString());
		}
	}

	@Test
	void 사이트_이름이_비면_본문은_이_사이트_제목은_머리말_없음() {
		for (TokenMail m : ALL) {
			for (String empty : new String[] { "", null }) {
				Text t = m.make(empty, LINK, RESET, 30);
				assertThat(t.body()).startsWith("이 사이트 ");
				assertThat(t.subject()).doesNotStartWith("[").isNotBlank();
			}
			assertThat(m.make("시험 사이트", LINK, RESET, 30).body()).startsWith("시험 사이트 ").doesNotContain("이 사이트");
		}
		assertThat(MailTexts.passwordReset("시험 사이트", LINK, RESET, 30).subject()).isEqualTo("[시험 사이트] 비밀번호 재설정");
		assertThat(MailTexts.passwordResetForced("시험 사이트", LINK, RESET, 30).subject())
			.isEqualTo("[시험 사이트] 비밀번호를 다시 정하세요");
		assertThat(MailTexts.accountCreated("시험 사이트", LINK, RESET, 30).subject())
			.isEqualTo("[시험 사이트] 계정이 만들어졌습니다");
	}

	@Test
	void 만료_분은_인자에서_온다() {
		for (TokenMail m : ALL) {
			assertThat(m.make("시험 사이트", LINK, RESET, 17).body()).contains("17분").doesNotContain("30분");
		}
	}
}
