package dev.ondolithj.ops;

import dev.ondolithj.shared.SecurityConfig;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpSession;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * 껍데기 전용 보안 체인(4-D 스펙 PD-2·9). 운영 컨텍스트에만 있다(ops 스캔). REQUEST 디스패치의 GET·HEAD 가운데 /api·/error 가 아닌 요청만 받는다.
 * 안전한 메서드뿐이라 CSRF 를 끈다 — XSRF-TOKEN 쿠키를 싣지 않는다. SecurityContext 는 요청 속성에 둔다. 그 밖의 요청은 SecurityConfig 의 api 체인 그대로다.
 */
@Configuration
class ShellSecurity {

	/**
	 * vite.config.ts 의 CSP 상수와 같은 글자 + frame-ancestors(헤더로만 걸린다). 헤더와 <meta> 는 둘 다 걸린다. ShellApiTest 가 그 파일과 대조한다.
	 * 6-G: Turnstile(script·frame)과 GA4(script·img·connect)의 출처만 더했다. 6-H: 카카오맵(script·img·connect) — 까닭은 그 파일의 주석.
	 */
	static final String SHELL_CSP = "default-src 'self'; script-src 'self' https://challenges.cloudflare.com https://www.googletagmanager.com "
			+ "https://dapi.kakao.com https://*.kakaocdn.net; style-src 'self' 'unsafe-inline'; "
			+ "img-src 'self' https://www.googletagmanager.com https://*.google-analytics.com https://*.kakaocdn.net; font-src 'self'; "
			+ "connect-src 'self' https://www.googletagmanager.com https://*.google-analytics.com https://*.google.com https://dapi.kakao.com; object-src 'none'; "
			+ "base-uri 'none'; form-action 'self'; frame-src https://challenges.cloudflare.com; style-src-attr 'none'; frame-ancestors 'none'";

	private static final RequestMatcher ERROR = PathPatternRequestMatcher.pathPattern("/error");

	/**
	 * 껍데기 요청은 세션에 닿지 않는다. 체인의 저장소만으로는 모자라다 — DispatcherServlet 의 SessionFlashMapManager 가 요청마다 getSession(false) 를
	 * 불러, 관리자 쿠키가 붙으면 Spring Session 이 그 세션의 last_access_time·expiry_time 을 고쳐 썼다(ShellApiTest P4D-1 실측). 쿠키의 세션 ID 도 숨긴다. 빈으로 두지 않는다 —
	 * 서블릿 필터로 등록되면 모든 요청에 걸린다.
	 */
	private static final Filter SESSIONLESS = (req, res, chain) -> chain.doFilter(new HttpServletRequestWrapper((HttpServletRequest) req) {

		@Override
		public HttpSession getSession(boolean create) {
			if (create) {
				throw new IllegalStateException("껍데기 요청은 세션을 만들지 않는다");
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

	@Bean
	@Order(Ordered.HIGHEST_PRECEDENCE)
	SecurityFilterChain shell(HttpSecurity http) throws Exception {
		http.securityMatcher(r -> r.getDispatcherType() == DispatcherType.REQUEST
				&& ("GET".equals(r.getMethod()) || "HEAD".equals(r.getMethod())) && !SecurityConfig.API_PATHS.matches(r)
				&& !ERROR.matches(r))
			.addFilterBefore(SESSIONLESS, SecurityContextHolderFilter.class)
			.csrf(c -> c.disable())
			.securityContext(s -> s.securityContextRepository(new RequestAttributeSecurityContextRepository()))
			.sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.requestCache(r -> r.requestCache(new NullRequestCache()))
			.logout(l -> l.disable())
			.headers(h -> h.frameOptions(f -> f.deny())
				.referrerPolicy(r -> r.policy(ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
				.contentSecurityPolicy(csp -> csp.policyDirectives(SHELL_CSP)))
			.authorizeHttpRequests(a -> a.anyRequest().permitAll());
		return http.build();
	}
}
