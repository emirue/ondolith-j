package dev.ondolithj.mail;

/** 서버의 메일 문구 한 파일(1-E 스펙 8절). 1-E1 은 시험 발송(6번)만 둔다 — 1-E2·1-E3 이 나머지 문구를 더한다. */
public final class MailTexts {

	public static final String TEST_TITLE = "메일 설정 시험";

	public static final String TEST_BODY = "관리자 화면에서 보낸 메일 설정 시험입니다. 이 메일이 보이면 메일 설정이 맞습니다.";

	private MailTexts() {
	}

	/** {@code [사이트] 제목}. 사이트 이름이 비면 머리말을 뺀다(5.2). */
	public static String subject(String siteName, String title) {
		return siteName == null || siteName.isEmpty() ? title : "[" + siteName + "] " + title;
	}
}
