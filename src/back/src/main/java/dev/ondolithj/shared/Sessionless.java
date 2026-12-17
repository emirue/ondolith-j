package dev.ondolithj.shared;

import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpSession;

/**
 * 세션에 닿지 않는 체인(껍데기 4-D PD-2, 앱 API 사이트 확장 스펙 3.1)의 맨 앞에 둔다. 체인의 저장소만으로는 모자라다 — DispatcherServlet 의
 * SessionFlashMapManager 가 요청마다 getSession(false) 를 불러, 관리자 쿠키가 붙으면 Spring Session 이 그 세션의 last_access_time·expiry_time 을
 * 고쳐 썼다(ShellApiTest P4D-1 실측). 쿠키의 세션 ID 도 숨긴다. 빈으로 두지 않는다 — 서블릿 필터로 등록되면 모든 요청에 걸린다.
 */
public final class Sessionless {

	public static final Filter FILTER = (req, res, chain) -> chain.doFilter(new HttpServletRequestWrapper((HttpServletRequest) req) {

		@Override
		public HttpSession getSession(boolean create) {
			if (create) {
				throw new IllegalStateException("이 요청은 세션을 만들지 않는다");
			}
			return null;
		}

		@Override
		public HttpSession getSession() {
			return getSession(true);
		}

		/** 체인의 SessionManagementFilter 가 이 값으로 Spring Session 의 findById 를 부른다 — 쿠키만으로 세션 표 질의가 나가지 않게 숨긴다(4-D1 최종 검토 I-1). */
		@Override
		public String getRequestedSessionId() {
			return null;
		}

		@Override
		public boolean isRequestedSessionIdValid() {
			return false;
		}
	}, res);

	private Sessionless() {
	}
}
