package dev.ondolithj.account;

import dev.ondolithj.admin.LastAdmin;
import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.auth.SignedIn;
import dev.ondolithj.shared.ApiErrors;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.Refused;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * P-110 회원 탈퇴(3-J 스펙 PJ-1). 비활성화만 한다 — 계정 행·주문은 남고, 관리자가 A-402 「활성화」로 되돌린다. 차례는 P-109(MeController)와
 * 같다: 칸 → 버킷 → 대조 → 쓰기. 재인증 창이 열려 있어도 매번 대조한다. 기록은 커밋 뒤라 @Transactional 을 달지 않는다.
 * <p>
 * account → admin(LastAdmin) 이 생긴다 — admin → account(UsersController → PasswordReset)가 이미 있어 두 패키지가 서로 부른다(스펙 PJ-1).
 * 처리기를 auth 에 두면 보안 층이 admin 을 부르게 되어 피했다.
 */
@RestController
class WithdrawController {

	private static final Logger log = LoggerFactory.getLogger(WithdrawController.class);

	private static final String PROBLEM = "application/problem+json";

	/** 본문의 다른 칸(user_id·is_active·hard_delete 등)은 읽지 않는다. 확인 체크는 화면에만 있다. */
	record WithdrawInput(String password) {

		/** 비밀번호가 로그(DEBUG 의 요청 본문 등)에 새지 않게 가린다. */
		@Override
		public String toString() {
			return "WithdrawInput[]";
		}
	}

	private final JdbcClient jdbc;

	private final AuthenticationManager authentication;

	private final RateLimiter limiter;

	private final RateLimitProperties limits;

	private final LastAdmin lastAdmin;

	private final PasswordReset reset;

	private final EmailVerification verification;

	private final OperationLog operationLog;

	WithdrawController(JdbcClient jdbc, AuthenticationManager authentication, RateLimiter limiter, RateLimitProperties limits,
			LastAdmin lastAdmin, PasswordReset reset, EmailVerification verification, OperationLog operationLog) {
		this.jdbc = jdbc;
		this.authentication = authentication;
		this.limiter = limiter;
		this.limits = limits;
		this.lastAdmin = lastAdmin;
		this.reset = reset;
		this.verification = verification;
		this.operationLog = operationLog;
	}

	@SignedIn
	@PostMapping("/api/me/withdraw")
	@ApiResponse(responseCode = "204", description = "탈퇴함(비활성화). 이 세션과 다른 기기의 로그인이 끝나고 재설정·확인 토큰과 소셜 연결이 지워진다. 주문·글은 남는다", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문을 읽을 수 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함·쓰는 사이 계정이 지워짐", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "마지막 활성 관리자", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류·비밀번호 불일치. errors.password", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "시도가 너무 많음(재인증과 같은 계정당 셈). Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> withdraw(@RequestBody WithdrawInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		String password = in.password();
		if (password == null || password.isEmpty()) {
			throw new FieldErrors(Map.of("password", "필수입니다"));
		}
		if (password.length() > 1000) {
			throw new FieldErrors(Map.of("password", "1000자 이하"));
		}
		// 관리자 재인증·P-109 와 같은 키다 — 한쪽에서 틀린 횟수가 다른 쪽을 막는다(원문 86:54)
		RateLimiter.Decision d = limiter.hit("reauth:" + actor.id(), limits.reauth());
		if (!d.allowed()) {
			log.info("탈퇴 횟수 제한: 사용자 {}", actor.id());
			return ApiErrors.tooMany(d.retryAfterSeconds());
		}
		try {
			authentication.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(actor.email(), password));
		}
		// 계정을 읽지 못한 것(DB 장애 등)은 비밀번호 실패가 아니다 — 로그인과 같게 500 으로 낸다
		catch (InternalAuthenticationServiceException e) {
			throw new IllegalStateException("탈퇴 중 계정을 읽지 못했습니다", e);
		}
		// spring-security-crypto 7.1.2 의 BCrypt.checkpw 는 73바이트 비밀번호에 false 를 낸다. catch 는 판이 바뀌어 다시 던질 때를 위해 둔다
		catch (AuthenticationException | IllegalArgumentException e) {
			log.info("탈퇴 비밀번호 실패: 사용자 {}", actor.id());
			throw new FieldErrors(Map.of("password", "비밀번호가 올바르지 않습니다"));
		}
		// 두 인자 — 본인이라 R6 이 없다. 마지막 활성 관리자는 잠금 아래서 막는다
		LastAdmin.Outcome outcome = lastAdmin.run(actor.id(), () -> {
			int n = jdbc.sql(LastAdmin.DEACTIVATE).param(actor.id()).update();
			// 같은 트랜잭션에서 토큰 둘을 지운다 — 다시 켤 때 옛 링크가 살아나지 않게
			if (n == 1) {
				reset.revoke(actor.id());
				verification.revoke(actor.id());
				// 소셜 연결도 지운다 — 다시 켜도 옛 연결로 들어오지 않게(소셜 로그인 스펙)
				jdbc.sql("DELETE FROM social_accounts WHERE user_id = ?").param(actor.id()).update();
			}
			return n;
		});
		switch (outcome) {
			// 본인 화면의 실패라 기록하지 않는다(P-109 의 422 와 같다)
			case REFUSED -> throw new Refused(HttpStatus.CONFLICT, "마지막 관리자 계정은 탈퇴할 수 없습니다");
			case R6 -> throw new IllegalStateException("본인 탈퇴에 R6 이 왔습니다");
			case GONE, DONE -> {
			}
		}
		HttpSession session = request.getSession(false);
		if (session != null) {
			session.invalidate();
		}
		SecurityContextHolder.clearContext();
		// 대조 뒤 계정이 지워졌다 — 세션을 버리고 진입점과 같은 401(MeController.signedOut 의 몸)
		if (outcome == LastAdmin.Outcome.GONE) {
			return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
				.body(ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다"));
		}
		operationLog.record(actor, OperationLog.Action.USER_DEACTIVATE, actor.id().toString(), "withdraw", ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}
}
