package dev.ondolithj.account;

import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.mail.MailQueue;
import dev.ondolithj.mail.MailSettings;
import dev.ondolithj.shared.ApiErrors;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.EmailCheck;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.Refused;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** P-104 비밀번호 찾기(1-E 스펙 6.4·6.5). 응답은 계정 유무와 무관하다 — 요청 스레드는 계정을 보지 않는다(T2). */
@RestController
class PasswordResetController {

	private static final Logger log = LoggerFactory.getLogger(PasswordResetController.class);

	private static final String PROBLEM = "application/problem+json";

	static final String NO_MAIL = "이 사이트는 아직 메일을 보낼 수 없어 비밀번호를 재설정할 수 없습니다. 사이트 관리자에게 문의하세요.";

	record ForgotInput(String email) {
	}

	private final MailSettings settings;

	private final MailQueue queue;

	private final PasswordReset reset;

	private final EmailCheck emails;

	private final RateLimiter hourly;

	private final RateLimitProperties limits;

	PasswordResetController(MailSettings settings, MailQueue queue, PasswordReset reset, EmailCheck emails,
			@Qualifier("hourlyLimiter") RateLimiter hourly, RateLimitProperties limits) {
		this.settings = settings;
		this.queue = queue;
		this.reset = reset;
		this.emails = emails;
		this.hourly = hourly;
		this.limits = limits;
	}

	/** 차례는 16절 N-8: 메일 설정 → 버킷 → 입력 검사 → 정규화 → 큐. 계정 조회·발급은 발송 스레드가 한다(6.3). */
	@PublicApi
	@PostMapping("/api/account/password/forgot")
	@ApiResponse(responseCode = "204", description = "받았음(어느 주소에나 같다)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "메일 설정 없음(어느 주소에나 같다)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.email", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "요청이 너무 많음(IP 시간당). Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> forgot(@RequestBody ForgotInput in, HttpServletRequest request) {
		if (!settings.configured()) {
			throw new Refused(HttpStatus.CONFLICT, NO_MAIL);
		}
		// 계정 유무와 무관하게 센다(3.5)
		RateLimiter.Decision d = hourly.hit("reset-ip:" + ClientIp.of(request), limits.resetIpPerHour());
		if (!d.allowed()) {
			return ApiErrors.tooMany(d.retryAfterSeconds());
		}
		Optional<String> error = emails.error(in.email());
		if (error.isPresent()) {
			throw new FieldErrors(Map.of("email", error.get()));
		}
		String email = EmailCheck.normalize(in.email());
		queue.enqueue(MailQueue.Kind.PASSWORD_RESET, null, site -> reset.issueFor(email)
			.map(i -> reset.letter(MailQueue.Kind.PASSWORD_RESET, i.userId(), i.email(), i.token(), site)));
		log.info("재설정 요청");
		return ResponseEntity.noContent().build();
	}
}
