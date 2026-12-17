package dev.ondolithj.site;

/**
 * 앱 처리기가 {@code @AuthenticationPrincipal} 로 받는 호출자(사이트 확장 스펙 2.3 — 약속). app 은 앱 키의 이름(A-213 에서 정함),
 * subject 는 문자 로그인(PERSON, PR3) 때만 있다.
 */
public record AppCaller(String app, String subject) {
}
