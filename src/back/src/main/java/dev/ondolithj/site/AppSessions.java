package dev.ondolithj.site;

/**
 * 앱 토큰 끊기(사이트 확장 스펙 2.3 — 약속, 원문 EndSessions). 사이트 모듈이 있으면 코어가 빈으로 둔다 — 사이트 처리기가 주입받는다. 부르는 곳을 가리지 않으므로
 * 작업 로그는 부르는 사이트 관리자 처리기가 SiteAdminTools.log 로 남긴다.
 */
public interface AppSessions {

	/** subject 의 앱 토큰을 모두 끊고 끊은 개수를 돌려준다. 그 뒤 그 토큰의 PERSON 요청은 401 이다. */
	int endAll(String subject);
}
