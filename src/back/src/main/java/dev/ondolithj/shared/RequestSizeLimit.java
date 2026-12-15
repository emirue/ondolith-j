package dev.ondolithj.shared;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.apache.tomcat.util.http.InvalidParameterException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * 모든 요청 본문을 1 MiB 로 묶는다(1-C1 스펙 17절 2). 서블릿 필터의 맨 앞이라 세션·보안 체인보다 먼저 돈다 —
 * URL 층이 permitAll 이라 @RequestBody 해석이 권한 검사보다 앞이기 때문이다. 운영은 shared 스캔, 설치는 @Import 로 얻는다.
 * Content-Length 초과는 읽기 전에 413, 길이가 없으면(chunked) 읽는 바이트를 세어 상한 + 1 바이트째에 끊는다.
 * 사진 올리기 한 행(1-C3 스펙 2.1): 메서드가 POST 이고 원본 getRequestURI() 가 정확히 MEDIA_PATH 일 때만 상한이 MEDIA_MAX(10 MiB)다.
 * 변형(끝 /, ;x, //, 대소문자, 퍼센트 인코딩)은 정확히 같지 않으니 1 MiB 다(fail-closed). 두 상한이 같은 두 갈래를 지난다.
 * 게시판 사진 올리기(Phase 2 스펙 6.5, P-214)도 같다 — 원본 getRequestURI() 가 BOARD_MEDIA 에 전체 일치할 때만 10 MiB 다.
 * 첨부 올리기(2-E2 스펙 6.5)는 BOARD_ATTACHMENTS 에 전체 일치할 때만 20 MiB 다. 대문자 UUID 는 1 MiB 다(fail-closed — 프런트는 서버가 준 소문자 id 를 쓴다).
 * 상품 사진 올리기(3-A2 스펙 A2-7)는 PRODUCT_IMAGES 에 전체 일치할 때만 10 MiB 다 — 경로 글자만 두고 커머스를 import 하지 않는다.
 * PG 웹훅(3-E PE-26)은 내리는 쪽이라 WEBHOOK_PREFIX 로 시작하는 POST 면 64 KiB 다(변형이 1 MiB 를 받지 않게 접두로 넓힌다 — 퍼센트 인코딩 변형은 처리기가 다시 본다).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestSizeLimit extends OncePerRequestFilter {

	public static final long MAX = 1_048_576;

	public static final long MEDIA_MAX = 10_485_760;

	/** 첨부 한 파일(본문이 파일 그대로라 여유를 두지 않는다). */
	public static final long ATTACHMENT_MAX = 20_971_520;

	/** PG 웹훅 본문(원문 maxWebhookBody). */
	public static final long WEBHOOK_MAX = 65_536;

	static final String MEDIA_PATH = "/api/admin/pages/media";

	static final String WEBHOOK_PREFIX = "/api/webhooks/payment/";

	/** 슬러그는 boards.slug CHECK 꼴(64자). 대소문자를 가리고 전체 일치(matches)로만 본다. */
	static final Pattern BOARD_MEDIA = Pattern.compile("/api/boards/[a-z0-9][a-z0-9-]{0,63}/media");

	static final Pattern BOARD_ATTACHMENTS = Pattern.compile(
			"/api/boards/[a-z0-9][a-z0-9-]{0,63}/posts/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/attachments");

	static final Pattern PRODUCT_IMAGES = Pattern
		.compile("/api/admin/shop/products/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/images");

	/** 세는 스트림이 상한을 넘었다. */
	public static class TooLarge extends IOException {

		TooLarge() {
			super("요청 본문이 너무 큽니다");
		}
	}

	private final JsonMapper json;

	public RequestSizeLimit(JsonMapper json) {
		this.json = json;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		long limit = limit(request);
		if (request.getContentLengthLong() > limit) {
			refuse(response, json, HttpStatus.CONTENT_TOO_LARGE, "요청 본문이 너무 큽니다");
			return;
		}
		try {
			chain.doFilter(new Counted(request, limit), response);
		}
		catch (IOException | ServletException | RuntimeException e) {
			// MVC 밖에서 본문을 읽는 곳의 초과는 여기까지 올라온다 — 500·컨테이너 오류 본문이 아니라 413 Problem Details.
			// PUT·PATCH·DELETE 폼은 FormContentFilter 가 세는 스트림으로 읽고, CSRF 헤더 없는 POST 폼은 CsrfFilter 의
			// getParameter 가 Tomcat 폼 해석(max-http-form-post-size)을 열어 InvalidParameterException(413)을 낸다
			if (response.isCommitted() || !tooLarge(e)) {
				throw e;
			}
			response.reset();
			refuse(response, json, HttpStatus.CONTENT_TOO_LARGE, "요청 본문이 너무 큽니다");
		}
	}

	/**
	 * 보안 체인 앞의 거부를 쓰는 한 곳(413, OriginCheck 의 403·400 — 4-A 스펙 PA-3). 보안 체인보다 앞이라(또는 reset 이 지워서) 체인의 헤더 필터가
	 * 단 헤더가 없다 — 보통 응답의 넷을 직접 단다(1-C2 스펙 6.4).
	 * Cache-Control 은 Spring Security 의 CacheControlHeadersWriter 값과 같다(RequestSizeLimitTest 가 보통 응답과 비교한다).
	 */
	static void refuse(HttpServletResponse response, JsonMapper json, HttpStatus status, String detail) throws IOException {
		response.setHeader("X-Content-Type-Options", "nosniff");
		response.setHeader("Content-Security-Policy", SecurityConfig.API_CSP);
		response.setHeader("X-Frame-Options", "DENY");
		response.setHeader("Cache-Control", "no-cache, no-store, max-age=0, must-revalidate");
		SecurityConfig.problem(response, json, status, detail);
	}

	static long limit(HttpServletRequest r) {
		String uri = r.getRequestURI();
		if (!"POST".equals(r.getMethod())) {
			return MAX;
		}
		if (uri.startsWith(WEBHOOK_PREFIX)) {
			return WEBHOOK_MAX;
		}
		if (BOARD_ATTACHMENTS.matcher(uri).matches()) {
			return ATTACHMENT_MAX;
		}
		return MEDIA_PATH.equals(uri) || BOARD_MEDIA.matcher(uri).matches() || PRODUCT_IMAGES.matcher(uri).matches() ? MEDIA_MAX
				: MAX;
	}

	private static boolean tooLarge(Throwable e) {
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof TooLarge || t instanceof InvalidParameterException p && p.getErrorCode() == 413) {
				return true;
			}
		}
		return false;
	}

	private static final class Counted extends HttpServletRequestWrapper {

		private final long limit;

		private ServletInputStream in;

		private BufferedReader reader;

		Counted(HttpServletRequest request, long limit) {
			super(request);
			this.limit = limit;
		}

		@Override
		public ServletInputStream getInputStream() throws IOException {
			return stream();
		}

		@Override
		public BufferedReader getReader() throws IOException {
			if (reader == null) {
				// 인코딩은 부를 때 읽는다 — CharacterEncodingFilter 와 순서가 같아 선후가 정해지지 않는다
				String enc = getCharacterEncoding();
				reader = new BufferedReader(
						new InputStreamReader(stream(), enc == null ? StandardCharsets.UTF_8 : Charset.forName(enc)));
			}
			return reader;
		}

		private ServletInputStream stream() throws IOException {
			if (in == null) {
				in = new CountingStream(super.getInputStream(), limit);
			}
			return in;
		}
	}

	private static final class CountingStream extends ServletInputStream {

		private final ServletInputStream in;

		private final long limit;

		private long count;

		CountingStream(ServletInputStream in, long limit) {
			this.in = in;
			this.limit = limit;
		}

		private int counted(int n) throws TooLarge {
			if (n > 0 && (count += n) > limit) {
				throw new TooLarge();
			}
			return n;
		}

		@Override
		public int read() throws IOException {
			int b = in.read();
			if (b >= 0) {
				counted(1);
			}
			return b;
		}

		@Override
		public int read(byte[] b, int off, int len) throws IOException {
			return counted(in.read(b, off, len));
		}

		@Override
		public boolean isFinished() {
			return in.isFinished();
		}

		@Override
		public boolean isReady() {
			return in.isReady();
		}

		@Override
		public void setReadListener(ReadListener listener) {
			in.setReadListener(listener);
		}
	}
}
