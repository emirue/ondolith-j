package dev.ondolithj.mail;

import java.net.URI;

/** 서버의 메일 문구 한 파일(1-E 스펙 8절). 시험 발송(6번, 1-E1), 토큰 메일 3·4·5번(1-E2), 가입 메일 1·2·7번(1-E3). */
public final class MailTexts {

	public static final String TEST_TITLE = "메일 설정 시험";

	public static final String TEST_BODY = "관리자 화면에서 보낸 메일 설정 시험입니다. 이 메일이 보이면 메일 설정이 맞습니다.";

	private MailTexts() {
	}

	public record Text(String subject, String body) {
	}

	/** 토큰 링크는 본문의 첫 주소이고 그 줄에 혼자다. 보조 링크도 그 뒤 줄에 혼자(5.2). */
	private static final String TOKEN_MAIL = """
			%s %s

			%s

			링크는 %d분 동안 한 번 쓸 수 있습니다. 시간이 지났으면 비밀번호 찾기에서 새 링크를 받으세요.
			%s

			%s
			""";

	/** 3번(P-104). */
	public static Text passwordReset(String siteName, URI link, URI resetPage, int minutes) {
		return tokenMail(siteName, "비밀번호 재설정", "비밀번호를 새로 정하려면 아래 링크를 여세요.", link, resetPage, minutes,
				"요청하지 않았다면 이 메일을 무시하세요. 비밀번호는 바뀌지 않습니다.");
	}

	/** 4번(A-402 강제 재설정, 활성 대상만). */
	public static Text passwordResetForced(String siteName, URI link, URI resetPage, int minutes) {
		return tokenMail(siteName, "비밀번호를 다시 정하세요",
				"관리자가 이 계정의 로그인을 모두 끊고 비밀번호를 비웠습니다. 아래 링크를 열어 새 비밀번호를 정하세요.", link, resetPage,
				minutes, "이유를 모르겠다면 사이트 관리자에게 문의하세요.");
	}

	/** 5번(A-402 계정 생성). */
	public static Text accountCreated(String siteName, URI link, URI resetPage, int minutes) {
		return tokenMail(siteName, "계정이 만들어졌습니다",
				"관리자가 이 주소로 계정을 만들었습니다. 아래 링크를 열어 비밀번호를 정하면 로그인할 수 있습니다.", link, resetPage, minutes,
				"계정을 만들 이유가 없다면 이 메일을 무시하고 사이트 관리자에게 알리세요.");
	}

	/** 1번(P-103 링크 방식). */
	public static Text signupLink(String siteName, URI link, URI resetPage, int minutes) {
		return tokenMail(siteName, "가입을 마치려면 비밀번호를 정하세요", "가입을 마치려면 아래 링크를 열어 비밀번호를 정하세요.", link,
				resetPage, minutes, "가입한 적이 없다면 이 메일을 무시하세요.");
	}

	/** 2번(P-103 중복 주소). 토큰 링크가 없다 — 첫 주소는 로그인이다. */
	public static Text signupExists(String siteName, URI loginPage, URI resetPage) {
		return new Text(subject(siteName, "가입 시도 알림"), """
				이 주소로 %s 가입을 시도한 요청이 있었습니다. 이 주소로는 이미 계정이 있습니다.

				로그인:
				%s

				비밀번호가 기억나지 않거나 가입하고 아직 비밀번호를 정하지 않았다면 비밀번호 찾기:
				%s

				이용이 중지된 계정이면 로그인과 비밀번호 찾기가 되지 않습니다. 사이트 관리자에게 문의하세요.
				본인이 시도하지 않았다면 이 메일을 무시하세요.
				""".formatted(siteOrDefault(siteName), loginPage, resetPage));
	}

	/** 7번(P-103 비밀번호 방식·P-101 로그인 재발송). 링크는 확인 표의 토큰이다. */
	public static Text signupVerify(String siteName, URI link, URI resetPage, int hours) {
		return new Text(subject(siteName, "이메일 주소를 확인하세요"), """
				%s 가입을 마치려면 아래 링크를 열고, 가입할 때 정한 비밀번호를 넣으세요.

				%s

				링크는 %d시간 동안 한 번 쓸 수 있습니다. 시간이 지났으면 로그인을 시도하세요. 새 확인 메일을 보냅니다.

				가입한 적이 없다면 이 메일을 무시하세요. 이 링크는 가입할 때 정한 비밀번호를 아는 사람만 쓸 수 있습니다.
				이 주소로 직접 계정을 쓰려면 비밀번호 찾기에서 비밀번호를 정하세요.
				%s
				""".formatted(siteOrDefault(siteName), link, hours, resetPage));
	}

	private static Text tokenMail(String siteName, String title, String lead, URI link, URI resetPage, int minutes,
			String tail) {
		return new Text(subject(siteName, title),
				TOKEN_MAIL.formatted(siteOrDefault(siteName), lead, link, minutes, resetPage, tail));
	}

	/** 본문의 {@code {사이트}}: 비면 「이 사이트」(16절 N-12). */
	static String siteOrDefault(String siteName) {
		return siteName == null || siteName.isEmpty() ? "이 사이트" : siteName;
	}

	/** {@code [사이트] 제목}. 사이트 이름이 비면 머리말을 뺀다(5.2). */
	public static String subject(String siteName, String title) {
		return siteName == null || siteName.isEmpty() ? title : "[" + siteName + "] " + title;
	}
}
