package dev.ondolithj.site;

/**
 * 앱 처리기의 인증 방식(사이트 확장 스펙 2.3 — 약속). 값 이름이 그대로 Spring Security 권한 이름이다: 유효한 앱 키면 APP, 거기에 문자 로그인 토큰
 * (X-Ondolith-Session)까지 유효하면 PERSON 도 있다. 사람마다 다른 데이터는 PERSON 으로만 연다 — 앱 키는 앱을 풀면 꺼낼 수 있다(원문 지배 원칙 5).
 * PERSON 처리기는 SiteExtension.phone 이 있어야 한다(없으면 기동 점검이 거부한다). 토큰이 없거나 끝났거나 끊겼으면 401 이다.
 */
public enum Auth {
	APP, PERSON
}
