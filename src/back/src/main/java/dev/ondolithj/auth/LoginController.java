package dev.ondolithj.auth;

import dev.ondolithj.account.EmailVerification;
import dev.ondolithj.shared.ApiErrors;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.OperationLog;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Content;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.WebUtils;

/**
 * POST /api/auth/login·logout(1-A 스펙 3.1·3.2). Spring 문서의 REST 로그인 방식을 따른다.
 * 아이디 저장(FR-218, 6-A R6): 로그인 성공 때만 쿠키 하나를 쓰거나 지운다. 값은 정규화한 이메일의 base64url 이다(쿠키에 쓸 수 없는 글자가 든
 * 이메일도 있다). 로그인 화면(SPA)이 GET /api/auth/remembered 로 읽는다 — 원문 Path=/login 은 껍데기 문서라 읽어 줄 곳이 없어 경로를 /api/auth 로
 * 옮겼다. 인증·세션 수명에 쓰지 않는다.
 */
@RestController
class LoginController {

	private static final Logger log = LoggerFactory.getLogger(LoginController.class);

	private final AuthenticationManager authentication;

	private final SessionAuthenticationStrategy sessionStrategy;

	private final SecurityContextRepository contexts;

	private final ActorQuery actors;

	private final RateLimiter limiter;

	private final RateLimitProperties limits;

	private final OperationLog operationLog;

	private final Reauth reauth;

	private final EmailVerification verification;

	private final ApplicationEventPublisher events;

	private final boolean secureCookie;

	static final String REMEMBER = "ondolithj_remember";

	static final Duration REMEMBER_FOR = Duration.ofDays(30);

	/** GET /api/auth/remembered. 저장된 값이 없거나 손댄 값이면 null. */
	record Remembered(@Schema(nullable = true) String email) {
	}

	static final String UNVERIFIED = "이메일 확인이 끝나지 않았습니다. 받은 메일의 링크를 열고 비밀번호를 넣어 확인하세요. "
			+ "확인 메일은 로그인을 시도할 때 다시 보냅니다(한 시간에 세 번까지). 메일이 오지 않으면 비밀번호 찾기를 쓰거나 사이트 관리자에게 문의하세요.";

	private static final URI EMAIL_UNVERIFIED = URI.create("urn:ondolithj:problem:email-unverified");

	LoginController(AuthenticationManager authentication, SessionAuthenticationStrategy sessionStrategy,
			SecurityContextRepository contexts, ActorQuery actors, RateLimiter limiter, RateLimitProperties limits,
			OperationLog operationLog, Reauth reauth, EmailVerification verification, ApplicationEventPublisher events,
			@Value("${server.servlet.session.cookie.secure:false}") boolean secureCookie) {
		this.authentication = authentication;
		this.sessionStrategy = sessionStrategy;
		this.contexts = contexts;
		this.actors = actors;
		this.limiter = limiter;
		this.limits = limits;
		this.operationLog = operationLog;
		this.reauth = reauth;
		this.verification = verification;
		this.events = events;
		this.secureCookie = secureCookie;
	}

	/** 응답 코드는 OpenApiFileTest 가 문서를 확인한다. 애너테이션은 실행 jar 에 없어도 무시된다. */
	@PublicApi
	@PostMapping("/api/auth/login")
	@ApiResponse(responseCode = "204", description = "로그인됨. 세션 쿠키와 새 CSRF 토큰. remember 가 참이면 ondolithj_remember(이메일, HttpOnly·SameSite=Lax·Path=/api/auth·30일, Secure 는 세션 쿠키와 같다)를 쓰고 아니면 지운다", content = @Content)
	@ApiResponse(responseCode = "401", description = "이메일 또는 비밀번호가 맞지 않음(원인과 관계없이 같다)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음·이메일 확인 전(type urn:ondolithj:problem:email-unverified, 비밀번호가 맞을 때만)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "시도가 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> login(@Valid @RequestBody LoginRequest req, HttpServletRequest request, HttpServletResponse response) {
		String email = req.email().strip().toLowerCase(Locale.ROOT);
		String ip = ClientIp.key(request);
		// 비밀번호를 대조하기 전에 거른다(FR-209)
		Optional<RateLimiter.Decision> blocked = limit(limiter, limits, ip, email);
		if (blocked.isPresent()) {
			log.info("로그인 횟수 제한");
			return tooMany(blocked.get());
		}
		Authentication result;
		try {
			result = authentication.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(email, req.password()));
		}
		// 계정을 읽지 못한 것(DB 장애 등)은 비밀번호 실패가 아니다 — 500·ERROR 로그로 낸다.
		// 그대로 다시 던지면 보안 필터가 401 「로그인이 필요합니다」로 바꾸므로 다른 예외로 감싼다
		catch (InternalAuthenticationServiceException e) {
			throw new IllegalStateException("로그인 중 계정을 읽지 못했습니다", e);
		}
		// spring-security-crypto 7.1.2 의 BCrypt.checkpw 는 73바이트 비밀번호에 false 를 낸다. catch 는 판이 바뀌어 다시 던질 때를 위해 둔다
		catch (AuthenticationException | IllegalArgumentException e) {
			log.info("로그인 실패");
			return failed();
		}
		LoginUser user = (LoginUser) result.getPrincipal();
		// 대조가 맞은 뒤·세션 앞이다(1-E 스펙 7.3). 공유 관리자에 넣지 않는다 — 확인 API·재인증·P-109 가 같은 관리자로 대조한다
		if (!user.verified() && verification.loginBlocked(user.id())) {
			log.info("이메일 확인 전 로그인");
			ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, UNVERIFIED);
			p.setType(EMAIL_UNVERIFIED);
			return ResponseEntity.status(HttpStatus.FORBIDDEN).body(p);
		}
		// authAt 은 비밀번호 해시와 같은 질의에서 읽은 sessions_valid_from 이다(앱 시계가 아니다, D15 5.4)
		Optional<Actor> actor = actors.load(user.id(), user.validFrom());
		if (actor.isEmpty()) {
			log.info("로그인 실패");
			return failed();
		}
		Authentication token = SessionContextRepository.token(actor.get());
		sessionStrategy.onAuthentication(token, request, response);
		SecurityContext context = SecurityContextHolder.createEmptyContext();
		context.setAuthentication(token);
		SecurityContextHolder.setContext(context);
		contexts.saveContext(context, request, response);
		// 재인증 창을 연다(1-B2 스펙 3.1)
		reauth.stamp(request);
		events.publishEvent(new LoginSucceeded(user.id(), request.getSession(false)));
		// 새 CSRF 토큰을 이 응답의 쿠키로 바로 낸다(다음 요청이 옛 토큰을 쓰지 않게)
		if (request.getAttribute(CsrfToken.class.getName()) instanceof CsrfToken csrf) {
			csrf.getToken();
		}
		log.info("로그인 성공: 사용자 {}", user.id());
		// 세션 저장 뒤 따로 남긴다 — 기록 실패는 로그인을 되돌리지 않는다(실패 경로는 남기지 않는다, 1-B1 스펙 4.2).
		// admin.access 보유자만(superuser 포함) 남긴다 — 회원 로그인은 지울 수 없는 표를 회원 수만큼 불린다(1-E 스펙 7.7).
		// ponytail: 회원 로그인 시각·IP 는 남지 않는다 — 회원이 글·주문을 갖는 Phase 2·3 에서 다시 본다
		if (actor.get().permissions().contains(Permission.ADMIN_ACCESS)) {
			operationLog.record(actor.get(), OperationLog.Action.AUTH_LOGIN, actor.get().id().toString(), "", ClientIp.of(request));
		}
		boolean remember = Boolean.TRUE.equals(req.remember());
		String value = remember ? Base64.getUrlEncoder().withoutPadding().encodeToString(email.getBytes(StandardCharsets.UTF_8)) : "";
		// 응답에 더한다 — ResponseEntity 의 Set-Cookie 는 앞서 쓴 CSRF 쿠키 줄을 덮는다
		response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(REMEMBER, value).httpOnly(true).secure(secureCookie)
			.sameSite("Lax").path("/api/auth").maxAge(remember ? REMEMBER_FOR : Duration.ZERO).build().toString());
		return ResponseEntity.noContent().build();
	}

	/** 아이디 저장 쿠키의 이메일(FR-218). 로그인 칸 상한(254자)·정규형(앞뒤 공백 없음·소문자)·@·공백과 제어 문자 없음을 지나야 돌려준다. */
	@PublicApi
	@GetMapping("/api/auth/remembered")
	@ApiResponse(responseCode = "200", description = "저장된 이메일. 쿠키가 없거나 손댄 값이면 null")
	Remembered remembered(HttpServletRequest request) {
		// @CookieValue 는 값을 URL 디코드해 손댄 % 에 500 을 낸다 — 쿠키를 그대로 읽는다
		Cookie cookie = WebUtils.getCookie(request, REMEMBER);
		if (cookie == null || cookie.getValue().isEmpty()) {
			return new Remembered(null);
		}
		String email;
		try {
			email = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(Base64.getUrlDecoder().decode(cookie.getValue()))).toString();
		}
		catch (IllegalArgumentException | CharacterCodingException e) {
			return new Remembered(null);
		}
		boolean ok = email.length() <= 254 && email.indexOf('@') > 0 && email.equals(email.strip().toLowerCase(Locale.ROOT))
				&& email.codePoints().noneMatch(c -> Character.isISOControl(c) || Character.isWhitespace(c));
		return new Remembered(ok ? email : null);
	}

	@PublicApi
	@PostMapping("/api/auth/logout")
	@ApiResponse(responseCode = "204", description = "로그아웃됨(세션이 없어도)", content = @Content)
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response) {
		// 세션이 있으면 무효화한다 → SPRING_SESSION 행이 지워진다(FR-203). 없으면 만들지 않는다
		new SecurityContextLogoutHandler().logout(request, response, null);
		return ResponseEntity.noContent().build();
	}

	/**
	 * 막혔으면 그 결정. IP 를 먼저 보고, IP 에서 막히면 계정 키는 세지 않는다 — 한 IP 가 1분에 만드는 키 수를 묶는다.
	 * 계정 키는 없는 계정도 똑같이 센다(셈으로 계정이 있는지 드러나지 않게).
	 */
	static Optional<RateLimiter.Decision> limit(RateLimiter limiter, RateLimitProperties limits, String ip, String email) {
		RateLimiter.Decision byIp = limiter.hit("login-ip:" + ip, limits.loginIp());
		if (!byIp.allowed()) {
			return Optional.of(byIp);
		}
		RateLimiter.Decision byAccount = limiter.hit("login-account:" + email, limits.loginAccount());
		return byAccount.allowed() ? Optional.empty() : Optional.of(byAccount);
	}

	static ResponseEntity<ProblemDetail> tooMany(RateLimiter.Decision d) {
		return ApiErrors.tooMany(d.retryAfterSeconds());
	}

	private static final String PROBLEM = "application/problem+json";

	private static ResponseEntity<ProblemDetail> failed() {
		return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
			.body(ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "이메일 또는 비밀번호가 맞지 않습니다"));
	}
}
