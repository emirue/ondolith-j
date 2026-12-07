package dev.ondolithj.mail;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.mail.MailTexts.Text;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 메일 문구 1·2·3·4·5·7번(1-E 스펙 8절). 문구 전체가 아니라 형식·첫 링크·사이트 이름·만료 숫자만 본다(5.2). */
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
	static final URI VERIFY = URI.create("https://site.ondolith.test/verify#" + "V".repeat(43));

	static final URI LOGIN = URI.create("https://site.ondolith.test/login");

	/** 1·2·7번(1-E 스펙 8절). 2번은 토큰 링크가 없다. */
	@Test
	void 가입_메일_셋의_제목과_주소() {
		Text link = MailTexts.signupLink("시험 사이트", LINK, RESET, 30);
		Text exists = MailTexts.signupExists("시험 사이트", LOGIN, RESET);
		Text verify = MailTexts.signupVerify("시험 사이트", VERIFY, RESET, 24);
		assertThat(link.subject()).isEqualTo("[시험 사이트] 가입을 마치려면 비밀번호를 정하세요");
		assertThat(exists.subject()).isEqualTo("[시험 사이트] 가입 시도 알림");
		assertThat(verify.subject()).isEqualTo("[시험 사이트] 이메일 주소를 확인하세요");
		assertThat(link.body().lines().filter(l -> l.contains("http")).toList()).containsExactly(LINK.toString(),
				RESET.toString());
		assertThat(verify.body().lines().filter(l -> l.contains("http")).toList()).containsExactly(VERIFY.toString(),
				RESET.toString());
		assertThat(exists.body().lines().filter(l -> l.contains("http")).toList()).containsExactly(LOGIN.toString(),
				RESET.toString());
		assertThat(exists.body()).doesNotContain("#");
		assertThat(link.body()).contains("30분").startsWith("시험 사이트 ");
		assertThat(verify.body()).contains("24시간").startsWith("시험 사이트 ");
		assertThat(MailTexts.signupVerify("시험 사이트", VERIFY, RESET, 7).body()).contains("7시간").doesNotContain("24시간");
		for (String empty : new String[] { "", null }) {
			for (Text t : List.of(MailTexts.signupLink(empty, LINK, RESET, 30), MailTexts.signupExists(empty, LOGIN, RESET),
					MailTexts.signupVerify(empty, VERIFY, RESET, 24))) {
				assertThat(t.subject()).doesNotStartWith("[").isNotBlank();
				assertThat(t.body()).contains("이 사이트 ");
			}
		}
	}
}
