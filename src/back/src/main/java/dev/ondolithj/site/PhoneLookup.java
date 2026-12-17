package dev.ondolithj.site;

import java.util.Optional;

/**
 * 문자 로그인을 켠다(사이트 확장 스펙 2.3 — 약속, 원문 Phone.Lookup). 정규화한 번호(Phones.normalize 의 꼴, "01012345678")를 받아 로그인할 대상(사이트의 사람
 * id 등)을 돌려준다. 빈 값이면 거절이다 — 앱이 받는 응답은 허락한 번호와 같아 등록 여부가 새지 않는다. 그만둔 사람은 빈 값을 돌려주고, 이미 받은 토큰은
 * AppSessions.endAll 로 끊는다.
 * <p>
 * 인증번호 요청(code)에서는 응답 뒤 코어의 발송 스레드에서 불린다 — 요청도 SecurityContext 도 없다. 확인(verify)에서는 요청 스레드에서 한 번 더 불린다. 던지면
 * code 는 작업 로그 sms.failed 에만 남고(응답은 같은 202), verify 는 500 이다. 대상은 1~200자여야 한다.
 */
@FunctionalInterface
public interface PhoneLookup {

	Optional<String> subject(String phone);
}
