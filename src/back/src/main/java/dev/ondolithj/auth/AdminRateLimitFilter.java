package dev.ondolithj.auth;

import dev.ondolithj.shared.ClientIp;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.regex.Pattern;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * 관리자 경로 /api/admin/** 의 IP 당 분당 한도(D15 4.3-2). 보안 체인에만 넣는다 — 빈으로 두면 Boot 가 서블릿 필터로도
 * 등록해 두 번 센다(AuthConfig 가 서블릿 등록을 끈다). IP 는 ClientIp 한 곳에서 정한다.
 * 예외는 날 URI 정확 일치 하나 — 변형은 센다(3-A2 A2-14): 관리 썸네일 GET 은 목록 한 쪽이 50번 부르고 no-store 라 매번 다시 받는다.
 * 인증·권한(product.view)은 그대로이고 셈만 빠진다.
 */
public class AdminRateLimitFilter extends OncePerRequestFilter {

	private final RateLimiter limiter;

	private final RateLimitProperties limits;

	private final JsonMapper json;

	AdminRateLimitFilter(RateLimiter limiter, RateLimitProperties limits, JsonMapper json) {
		this.limiter = limiter;
		this.limits = limits;
		this.json = json;
	}

	// MVC 와 같은 방식(디코딩한 경로 조각)으로 맞춘다 — 날 URI 를 비교하면 /api/%61dmin 이 세지 않고 MVC 에는 닿았다
	private static final RequestMatcher ADMIN = new OrRequestMatcher(PathPatternRequestMatcher.pathPattern("/api/admin"),
			PathPatternRequestMatcher.pathPattern("/api/admin/**"));

	// 대소문자를 가리고 전체 일치(matches)로만 본다 — 끝 /·;x·대문자 UUID·퍼센트 인코딩·뒤 조각은 일치하지 않아 센다(RequestSizeLimit 과 같은 UUID 꼴)
	static final Pattern ADMIN_THUMB = Pattern
		.compile("/api/admin/shop/images/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/thumb");

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return !ADMIN.matches(request)
				|| ("GET".equals(request.getMethod()) && ADMIN_THUMB.matcher(request.getRequestURI()).matches());
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		RateLimiter.Decision d = limiter.hit("admin-ip:" + ClientIp.key(request), limits.adminIp());
		if (!d.allowed()) {
			response.setStatus(429);
			response.setHeader("Retry-After", Long.toString(d.retryAfterSeconds()));
			response.setContentType("application/problem+json");
			response.setCharacterEncoding("UTF-8");
			json.writeValue(response.getOutputStream(), java.util.Map.of("type", "about:blank", "title", "Too Many Requests",
					"status", 429, "detail", "잠시 뒤 다시 시도하세요"));
			return;
		}
		chain.doFilter(request, response);
	}
}
