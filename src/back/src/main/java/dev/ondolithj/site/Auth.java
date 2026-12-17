package dev.ondolithj.site;

/**
 * 앱 처리기의 인증 방식(사이트 확장 스펙 2.3 — 약속). 값 이름이 그대로 Spring Security 권한 이름이다: 유효한 앱 키면 APP.
 * PERSON(문자 로그인 토큰)은 PR3 에서 더한다.
 */
public enum Auth {
	APP
}
