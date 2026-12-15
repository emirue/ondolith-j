package dev.ondolithj.account;

import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.shared.ApiErrors;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * P-112 이메일 확인(1-E 스펙 7.5). 토큰이 살아 있고 그 계정의 지금 비밀번호가 맞을 때만 소모한다(C-1 — 메일함 주인·검사기는 소모하지
 * 못한다). 로그인과 같은 버킷 키·같은 인증 관리자를 쓴다. 세션·쿠키를 만들지 않고 작업 로그에 남기지 않는다(3.6).
 */
@RestController
class VerifyController {

	private static final Logger log = LoggerFactory.getLogger(VerifyController.class);

	private static final String PROBLEM = "application/problem+json";

	static final String WRONG = "비밀번호가 올바르지 않습니다";

	/** 고정 레코드. {@code toString} 은 토큰·비밀번호를 가린다. */
	record VerifyInput(String token, String password) {

		@Override
		public String toString() {
			return "VerifyInput[]";
		}
	}

	private final EmailVerification verification;

	private final RateLimiter limiter;

	private final RateLimitProperties limits;

	private final AuthenticationManager authentication;

	VerifyController(EmailVerification verification, RateLimiter limiter, RateLimitProperties limits,
			AuthenticationManager authentication) {
		this.verification = verification;
		this.limiter = limiter;
		this.limits = limits;
		this.authentication = authentication;
	}

	/** 차례는 16절 N-8: IP 버킷 → 토큰 읽기 검사(BCrypt 앞) → 계정 버킷 → 대조 → 소모 → 204. */
	@PublicApi
	@PostMapping("/api/account/verify")
	@ApiResponse(responseCode = "204", description = "확인됨. 세션을 만들지 않는다", content = @Content)
	@ApiResponse(responseCode = "400", description = "링크가 유효하지 않거나 만료됨(형식·불일치·만료·사용됨·비활성, 한 문구)·본문이 JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "비밀번호가 맞지 않음. errors.password(토큰은 그대로)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "시도가 너무 많음(로그인과 같은 버킷). Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> verify(@RequestBody VerifyInput in, HttpServletRequest request) {
		// 로그인과 같은 키다 — 다르면 로그인·확인 두 창구로 비밀번호 시도 수가 두 배가 된다(3.5)
		RateLimiter.Decision byIp = limiter.hit("login-ip:" + ClientIp.key(request), limits.loginIp());
		if (!byIp.allowed()) {
			return ApiErrors.tooMany(byIp.retryAfterSeconds());
		}
		Optional<EmailVerification.Verifying> found = verification.check(in.token());
		if (found.isEmpty()) {
			return invalid();
		}
		String email = found.get().email();
		RateLimiter.Decision byAccount = limiter.hit("login-account:" + email, limits.loginAccount());
		if (!byAccount.allowed()) {
			return ApiErrors.tooMany(byAccount.retryAfterSeconds());
		}
		String password = in.password() == null ? "" : in.password();
		try {
			authentication.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(email, password));
		}
		// 로그인과 같다(LoginController): 계정을 읽지 못한 것은 500, 대조 실패·73바이트는 비밀번호 오류
		catch (InternalAuthenticationServiceException e) {
			throw new IllegalStateException("이메일 확인 중 계정을 읽지 못했습니다", e);
		}
		catch (AuthenticationException | IllegalArgumentException e) {
			throw new FieldErrors(Map.of("password", WRONG));
		}
		if (!verification.confirm(in.token())) {
			return invalid();
		}
		log.info("이메일 확인");
		return ResponseEntity.noContent().build();
	}

	private static ResponseEntity<ProblemDetail> invalid() {
		return ResponseEntity.badRequest()
			.body(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, PasswordResetController.INVALID));
	}
}
