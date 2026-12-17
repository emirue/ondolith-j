package dev.ondolithj.siteext;

import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.SecurityConfig;
import dev.ondolithj.shared.Sessionless;
import dev.ondolithj.site.AppCaller;
import dev.ondolithj.site.Auth;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AuthenticationFilter;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import tools.jackson.databind.json.JsonMapper;

/**
 * 앱 API 체인(사이트 확장 스펙 3.1·3.2). /api/app/** 만 받고 셸 체인 다음, 기본 api 체인보다 먼저 본다. 무상태다 — 세션을 만들지도 읽지도 않아 관리자
 * 쿠키로는 열리지 않고, 쿠키 인증이 없으니 CSRF 를 끈다(CSRF 예외는 이 체인 하나). 차례: IP 상한(DB 전) → 켜짐 → 키 → (키, IP) 상한 → 토큰(PERSON, 있을 때만). 본문 1 MiB 는 맨 앞
 * RequestSizeLimit 이 먼저 막는다. 필터는 빈으로 두지 않는다 — 서블릿 필터로도 등록되면 모든 요청에 걸린다.
 */
@Configuration
class AppSecurity {

	static final String KEY_HEADER = "X-Ondolith-App-Key";

	// ponytail: 상한은 코드 상수다(원문 §5 값). 설치처마다 바꿔야 한다는 요청이 오면 RateLimitProperties 로 옮긴다
	static final int IP_PER_MINUTE = 600;

	static final int KEY_IP_PER_MINUTE = 120;

	@Bean
	@Order(Ordered.HIGHEST_PRECEDENCE + 1)
	SecurityFilterChain app(HttpSecurity http, AppKeys keys, AppSessionStore sessions, RateLimiter limiter, JdbcClient jdbc, JsonMapper json)
			throws Exception {
		AuthenticationFilter key = new AuthenticationFilter(keys::authenticate, req -> {
			String raw = req.getHeader(KEY_HEADER);
			return raw == null ? null : UsernamePasswordAuthenticationToken.unauthenticated(null, raw);
		});
		// 성공하면 그대로 처리기로 간다(기본 처리기는 리다이렉트다). 실패는 401 Problem
		key.setSuccessHandler((req, res, a) -> {
		});
		key.setFailureHandler((req, res, e) -> SecurityConfig.problem(res, json, HttpStatus.UNAUTHORIZED, "앱 키가 없거나 맞지 않습니다"));
		// REQUEST 가 아닌 디스패치(비동기 처리기의 ASYNC 등)는 세지도, 켜짐을 다시 보지도 않는다 — 첫 디스패치가 했다. 인증은 첫 디스패치의 문맥(요청 속성)을 쓰고 인가는 다시 돈다
		Filter gate = (req, res, chain) -> {
			if (req.getDispatcherType() != DispatcherType.REQUEST) {
				chain.doFilter(req, res);
				return;
			}
			HttpServletResponse out = (HttpServletResponse) res;
			if (tooMany(out, json, limiter.hit("app-ip:" + ClientIp.key((HttpServletRequest) req), IP_PER_MINUTE))) {
				return;
			}
			if (!"true".equals(jdbc.sql("SELECT value FROM settings WHERE key = 'api.enabled'").query(String.class).optional().orElse(null))) {
				SecurityConfig.problem(out, json, HttpStatus.NOT_FOUND, "없는 주소입니다");
				return;
			}
			chain.doFilter(req, res);
		};
		Filter perKey = (req, res, chain) -> {
			Authentication a = SecurityContextHolder.getContext().getAuthentication();
			if (req.getDispatcherType() == DispatcherType.REQUEST && a != null && a.getDetails() instanceof UUID id && tooMany((HttpServletResponse) res, json,
					limiter.hit("app-key:" + id + "|" + ClientIp.key((HttpServletRequest) req), KEY_IP_PER_MINUTE))) {
				return;
			}
			chain.doFilter(req, res);
		};
		RequestAttributeSecurityContextRepository contexts = new RequestAttributeSecurityContextRepository();
		// 4단계: 토큰이 유효할 때만 PERSON 과 대상을 더한다. 거부하지 않는다 — APP 처리기는 토큰 머리글과 관계없이 그대로고, PERSON 처리기는 메서드 보안이
		// 막아 아래 거부 처리기가 401 로 답한다. 비동기 재디스패치는 첫 디스패치가 저장한 문맥을 쓴다
		Filter person = (req, res, chain) -> {
			String token = ((HttpServletRequest) req).getHeader(AppLoginController.SESSION_HEADER);
			Authentication a = SecurityContextHolder.getContext().getAuthentication();
			if (req.getDispatcherType() == DispatcherType.REQUEST && token != null && a != null && a.getPrincipal() instanceof AppCaller c) {
				sessions.subject(token).ifPresent(subject -> {
					UsernamePasswordAuthenticationToken done = UsernamePasswordAuthenticationToken.authenticated(new AppCaller(c.app(), subject),
							null, List.of(new SimpleGrantedAuthority(Auth.APP.name()), new SimpleGrantedAuthority(Auth.PERSON.name())));
					done.setDetails(a.getDetails());
					SecurityContext context = SecurityContextHolder.createEmptyContext();
					context.setAuthentication(done);
					SecurityContextHolder.setContext(context);
					contexts.saveContext(context, (HttpServletRequest) req, (HttpServletResponse) res);
				});
			}
			chain.doFilter(req, res);
		};
		http.securityMatcher(PathPatternRequestMatcher.pathPattern("/api/app/**"))
			.addFilterBefore(Sessionless.FILTER, SecurityContextHolderFilter.class)
			.addFilterBefore(gate, AuthenticationFilter.class)
			.addFilterAt(key, AuthenticationFilter.class)
			.addFilterAfter(perKey, AuthenticationFilter.class)
			.addFilterAfter(person, perKey.getClass())
			.csrf(c -> c.disable())
			.securityContext(s -> s.securityContextRepository(contexts))
			.sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.requestCache(r -> r.requestCache(new NullRequestCache()))
			.logout(l -> l.disable())
			.exceptionHandling(e -> e
				.authenticationEntryPoint((req, res, ex) -> SecurityConfig.problem(res, json, HttpStatus.UNAUTHORIZED, "앱 키가 없거나 맞지 않습니다"))
				// 앱 키가 맞은 요청에서 권한이 모자란 경우는 PERSON 뿐이다 — 토큰이 없거나 끝났거나 끊겼다. 403 이 아니라 401 이다(스펙 3.1 4단계)
				.accessDeniedHandler((req, res, ex) -> SecurityConfig.problem(res, json, HttpStatus.UNAUTHORIZED, "로그인이 필요합니다")))
			.headers(h -> h.frameOptions(f -> f.deny())
				.referrerPolicy(r -> r.policy(ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
				.contentSecurityPolicy(csp -> csp.policyDirectives(SecurityConfig.API_CSP)))
			.authorizeHttpRequests(a -> a.anyRequest().hasAuthority(Auth.APP.name()));
		return http.build();
	}

	private static boolean tooMany(HttpServletResponse res, JsonMapper json, RateLimiter.Decision d) throws IOException {
		if (d.allowed()) {
			return false;
		}
		res.setHeader("Retry-After", Long.toString(d.retryAfterSeconds()));
		SecurityConfig.problem(res, json, HttpStatus.TOO_MANY_REQUESTS, "잠시 뒤 다시 시도하세요");
		return true;
	}
}
