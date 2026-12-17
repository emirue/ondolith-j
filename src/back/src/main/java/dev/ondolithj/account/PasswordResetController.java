package dev.ondolithj.account;

import com.fasterxml.jackson.annotation.JsonProperty;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.mail.MailQueue;
import dev.ondolithj.mail.MailSettings;
import dev.ondolithj.shared.ApiErrors;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.EmailCheck;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.Honeypot;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.Password;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.Turnstile;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * P-104 비밀번호 찾기(1-E 스펙 6.4·6.5). 응답은 계정 유무와 무관하다 — 요청 스레드는 계정을 보지 않는다(T2). 토큰 옮기기·P-105
 * 재설정 수행(6.6·6.7)은 세션을 만들지 않는다. 토큰은 옮기기 본문에서 HttpOnly 경로 쿠키로 옮겨지고 P-105 는 쿠키에서만 읽는다.
 */
@RestController
class PasswordResetController {

	private static final Logger log = LoggerFactory.getLogger(PasswordResetController.class);

	private static final String PROBLEM = "application/problem+json";

	static final String NO_MAIL = "이 사이트는 아직 메일을 보낼 수 없어 비밀번호를 재설정할 수 없습니다. 사이트 관리자에게 문의하세요.";

	static final String INVALID = "링크가 유효하지 않거나 만료되었습니다";

	static final String COOKIE = "ondolithj_reset";

	static final String COMPLETE = "/api/account/password/complete";

	/** websiteUrl 은 숨은 칸이다(6-C). turnstile 은 위젯 토큰이다(6-G). */
	record ForgotInput(String email,
			@JsonProperty(Honeypot.FIELD) @Schema(description = "숨은 칸 — 사람은 비워 둔다. 채우면 메일·토큰 없이 정상과 같은 204") String websiteUrl,
			@JsonProperty(Turnstile.FIELD) @Schema(description = "Turnstile 위젯 토큰(켜져 있을 때만 본다)") String turnstile) {
	}

	record TokenInput(String token) {

		@Override
		public String toString() {
			return "TokenInput[]";
		}
	}

	/** 고정 레코드 — 본문의 token·email·user_id 는 받지 않는다(D86 2.5). */
	record CompleteInput(String password) {

		@Override
		public String toString() {
			return "CompleteInput[]";
		}
	}

	private final MailSettings settings;

	private final MailQueue queue;

	private final PasswordReset reset;

	private final EmailCheck emails;

	private final RateLimiter hourly;

	private final RateLimitProperties limits;

	private final PasswordEncoder encoder;

	private final OperationLog operationLog;

	private final boolean secureCookie;

	private final Turnstile turnstile;

	PasswordResetController(MailSettings settings, MailQueue queue, PasswordReset reset, EmailCheck emails,
			@Qualifier("hourlyLimiter") RateLimiter hourly, RateLimitProperties limits, PasswordEncoder encoder,
			OperationLog operationLog, @Value("${server.servlet.session.cookie.secure:false}") boolean secureCookie,
			Turnstile turnstile) {
		this.settings = settings;
		this.queue = queue;
		this.reset = reset;
		this.emails = emails;
		this.hourly = hourly;
		this.limits = limits;
		this.encoder = encoder;
		this.operationLog = operationLog;
		this.secureCookie = secureCookie;
		this.turnstile = turnstile;
	}

	/** 차례는 16절 N-8: 메일 설정 → 버킷 → 입력 검사 → 정규화 → 큐. 계정 조회·발급은 발송 스레드가 한다(6.3). */
	@PublicApi
	@PostMapping("/api/account/password/forgot")
	@ApiResponse(responseCode = "204", description = "받았음(어느 주소에나 같다)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "메일 설정 없음(어느 주소에나 같다)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.email·Turnstile 토큰 없음·거부(detail 만, errors 없음 — 계정 유무와 무관한 같은 답)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "502", description = "Turnstile 을 확인할 수 없음(Cloudflare 불통·비밀 키 오류) — 저장하지 않는다", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "요청이 너무 많음(IP 시간당). Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> forgot(@RequestBody ForgotInput in, HttpServletRequest request) {
		if (!settings.configured()) {
			throw new Refused(HttpStatus.CONFLICT, NO_MAIL);
		}
		// 계정 유무와 무관하게 센다(3.5)
		RateLimiter.Decision d = hourly.hit("reset-ip:" + ClientIp.key(request), limits.resetIpPerHour());
		if (!d.allowed()) {
			return ApiErrors.tooMany(d.retryAfterSeconds());
		}
		Optional<String> error = emails.error(in.email());
		if (error.isPresent()) {
			throw new FieldErrors(Map.of("email", error.get()));
		}
		// 숨은 칸(6-C): 버킷 뒤라 한도를 쓰고, 큐 앞이다. 계정을 보지 않으니 어느 주소에나 정상과 같은 204 다
		if (Honeypot.filled(in.websiteUrl())) {
			log.info("재설정 요청 — 숨은 칸이 채워져 보내지 않음");
			return ResponseEntity.noContent().build();
		}
		// Turnstile(6-G): 숨은 칸 뒤, 큐 앞이다. 계정을 보지 않으니 어느 주소에나 같은 답이다
		turnstile.check(in.turnstile());
		String email = EmailCheck.normalize(in.email());
		queue.enqueue(MailQueue.Kind.PASSWORD_RESET, null, site -> reset.issueFor(email)
			.map(i -> reset.letter(MailQueue.Kind.PASSWORD_RESET, i.userId(), i.email(), i.token(), site)));
		log.info("재설정 요청");
		return ResponseEntity.noContent().build();
	}

	/** 6.6: 읽기만 하는 검사. 소모하지 않고, 세션을 만들지 않고, 로그를 남기지 않는다(메일 검사기가 열어도 링크가 산다). */
	@PublicApi
	@PostMapping("/api/account/password/token")
	@ApiResponse(responseCode = "204", description = "유효함. Set-Cookie ondolithj_reset(HttpOnly, SameSite=Strict, P-105 경로 하나)", content = @Content)
	@ApiResponse(responseCode = "400", description = "링크가 무효·만료(쿠키 지움)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> token(@RequestBody TokenInput in) {
		if (reset.check(in.token()).isEmpty()) {
			return invalid();
		}
		return ResponseEntity.noContent()
			.header(HttpHeaders.SET_COOKIE, cookie(in.token(), PasswordReset.MINUTES * 60L).toString())
			.build();
	}

	/** 6.7 차례: 읽기 검사(BCrypt 앞) → 비밀번호 검사(422 는 쿠키 유지) → 인코딩(트랜잭션 밖) → 한 트랜잭션 → 커밋 뒤 기록. */
	@PublicApi
	@PostMapping(COMPLETE)
	@ApiResponse(responseCode = "204", description = "비밀번호를 정함(쿠키 지움). 그 계정의 세션은 모두 끝나고 새 세션은 만들지 않는다", content = @Content)
	@ApiResponse(responseCode = "400", description = "쿠키 없음·링크가 무효·만료(쿠키 지움)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "비밀번호 오류(쿠키 유지). errors.password", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> complete(@CookieValue(name = COOKIE, required = false) String token, @RequestBody CompleteInput in,
			HttpServletRequest request) {
		if (reset.check(token).isEmpty()) {
			return invalid();
		}
		Optional<String> error = Password.error(in.password());
		if (error.isPresent()) {
			throw new FieldErrors(Map.of("password", error.get()));
		}
		Optional<PasswordReset.Completed> done = reset.complete(token, encoder.encode(in.password()));
		if (done.isEmpty()) {
			return invalid();
		}
		PasswordReset.Completed d = done.get();
		operationLog.record(d.id(), d.email(), OperationLog.Action.AUTH_PASSWORD_RESET, d.id().toString(), "",
				ClientIp.of(request));
		return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie("", 0).toString()).build();
	}

	private ResponseCookie cookie(String value, long maxAgeSeconds) {
		return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(secureCookie).sameSite("Strict").path(COMPLETE)
			.maxAge(maxAgeSeconds).build();
	}

	private ResponseEntity<ProblemDetail> invalid() {
		return ResponseEntity.badRequest().header(HttpHeaders.SET_COOKIE, cookie("", 0).toString())
			.body(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, INVALID));
	}
}
