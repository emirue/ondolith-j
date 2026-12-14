package dev.ondolithj.shared;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * CloudFront 를 거친 요청만 받는다(4-A 스펙 PA-1~5). CloudFront 원본 설정의 사용자 정의 헤더 값을 설정 파일의 origin.secret 과 대조한다.
 * 헤더 이름은 공개다 — 비밀은 값뿐이다. 모든 경로에 걸고, 예외는 정확히 GET /api/health 하나다(PA-4).
 * 차례는 헬스 예외 → 헤더(403) → X-Forwarded-For(400)이고, 거부는 RequestSizeLimit 과 같은 꼴이다(PA-3).
 * RequestSizeLimit 다음·세션 필터 앞이라 거부된 요청은 세션 표·보안 체인·한도에 닿지 않는다. 운영은 shared 스캔으로 얻고, 설치 컨텍스트의 @Import 에는 없다.
 * 켜짐·꺼짐과 값 검사는 실효 속성 값으로 한다 — Launcher 가 넘기는 값은 기본 속성이라 기동 인자·환경변수가 덮는다(PA-2).
 * ponytail: 값은 하나다 — 바꾸는 동안(CloudFront 를 바꾼 뒤 재시작까지) 403 이다. 정기적으로 바꾸게 되면 둘을 받는다(RA-3).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class OriginCheck extends OncePerRequestFilter {

	static final String HEADER = "X-Origin-Verify";

	private static final Logger log = LoggerFactory.getLogger(OriginCheck.class);

	/** null 이면 꺼짐(설정 없음 — 지금 동작 그대로, RA-2). */
	private final byte[] secret;

	private final JsonMapper json;

	public OriginCheck(@Value("${ondolithj.origin-secret}") String secret, JsonMapper json) {
		this.json = json;
		if (secret.isEmpty()) {
			log.warn("origin.secret 이 없어 원본 확인이 꺼져 있습니다");
			this.secret = null;
		}
		else {
			this.secret = check(secret).getBytes(StandardCharsets.UTF_8);
		}
	}

	/**
	 * 설정 값 검사(PA-2): base64·base64url 글자 32자 이상. 문구에 값을 싣지 않는다(P4A-6).
	 * 그 밖의 글자를 막는 까닭: {@code ${…}} 는 속성 해석기가 값 전체를 오류 문구에 싣거나 다른 글자로 바꾼다.
	 */
	public static String check(String value) {
		if (value.length() < 32 || !value.matches("[A-Za-z0-9+/=_-]+")) {
			throw new IllegalArgumentException("origin.secret: 영문·숫자·+ / = _ - 로 32자 이상이 아님");
		}
		return value;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		if (secret == null || "GET".equals(request.getMethod()) && "/api/health".equals(request.getRequestURI())) {
			chain.doFilter(request, response);
			return;
		}
		String got = request.getHeader(HEADER);
		if (got == null || !MessageDigest.isEqual(secret, got.getBytes(StandardCharsets.UTF_8))) {
			RequestSizeLimit.refuse(response, json, HttpStatus.FORBIDDEN, "CloudFront 를 거친 요청만 받습니다");
			return;
		}
		// 엣지 IP(getRemoteAddr)로 돌아가지 않는다 — 엣지가 여럿이라 XFF 를 일부러 두 줄로 보내면 엣지마다 새 버킷을 얻는다(PA-5 ④)
		if (!ClientIp.trust(request)) {
			RequestSizeLimit.refuse(response, json, HttpStatus.BAD_REQUEST, "요청의 X-Forwarded-For 를 읽을 수 없습니다");
			return;
		}
		chain.doFilter(request, response);
	}
}
