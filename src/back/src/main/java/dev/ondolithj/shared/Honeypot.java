package dev.ondolithj.shared;

/**
 * 공개 폼의 숨은 칸(FR-216, 원문 ondolith {@code spam.go} 의 honeypotField). 사람에게는 화면 밖·탭 순서 밖·보조기기 밖이라 비어 오고, 채워
 * 오는 것은 폼을 읽지 않고 칸마다 값을 넣는 프로그램이다 — 그 제출은 저장하지 않는다. 가입·재설정 요청·새 글·새 댓글 넷이 쓴다. 이름은 원문 그대로다.
 */
public final class Honeypot {

	public static final String FIELD = "website-url";

	/** 글·댓글의 422 문구(원문 19-screen-io P-205·P-208). 가입·재설정 요청은 정상과 같은 204 라 쓰지 않는다. */
	public static final String REJECTED = "자동 입력 방지 확인을 통과하지 못했습니다. 다시 시도하세요.";

	private Honeypot() {
	}

	/** 공백만이어도 채운 것이다(원문 {@code != ""}). */
	public static boolean filled(String value) {
		return value != null && !value.isEmpty();
	}
}
