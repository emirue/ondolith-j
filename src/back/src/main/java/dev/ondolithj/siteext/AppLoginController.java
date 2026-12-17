package dev.ondolithj.siteext;

import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.site.AppApi;
import dev.ondolithj.site.Auth;
import dev.ondolithj.site.PhoneLookup;
import dev.ondolithj.site.Phones;
import dev.ondolithj.site.SiteExtension;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 앱 문자 로그인 P-909(사이트 확장 스펙 3.3, 원문 §8·19-screen-io P-909). 앱 체인 뒤다(IP 상한 → 켜짐 → 앱 키 → (키, IP) 상한 → 본문 1 MiB). 사이트가
 * PhoneLookup 을 주지 않았으면 키를 확인한 뒤 404 다.
 * <p>
 * code 는 등록·미등록·그만둔 번호 모두 같은 202 다 — 응답 전에는 번호 읽기와 상한만 하고, Lookup·인증번호·발송은 SmsQueue 가 응답 밖에서 한다. 상한은 Lookup
 * 보다 먼저 건다(429 로도 등록 여부가 새지 않게). verify 의 실패는 이유와 관계없이 같은 401 이다.
 */
@RestController
class AppLoginController {

	private static final Logger log = LoggerFactory.getLogger(AppLoginController.class);

	private static final String PROBLEM = "application/problem+json";

	static final String SESSION_HEADER = "X-Ondolith-Session";

	static final String NOT_PHONE = "휴대폰 번호가 필요합니다";

	static final String TOO_MANY_CODES = "인증번호 요청이 너무 많습니다. 잠시 후 다시 시도하세요";

	static final String WRONG_CODE = "인증번호가 맞지 않거나 시간이 지났습니다";

	// 원문 §8 의 상한. 문자는 돈이고 남의 번호로 폭탄을 보낼 수 있다. verify 의 IP 상한은 번호를 바꿔 가며 맞히기를 막는다(번호마다는 5회가 막는다)
	static final int CODES_PER_IP_HOUR = 20;

	static final int CODES_PER_PHONE_10M = 3;

	static final int CODES_PER_PHONE_DAY = 10;

	static final int VERIFY_PER_IP_10M = 30;

	record PhoneInput(String phone) {
	}

	record CodeAccepted(boolean accepted) {
	}

	/** 인증번호가 로그(DEBUG 의 요청 본문 등)에 새지 않게 가린다. 이름은 OpenAPI 스키마에서 겹치지 않게 짓는다(VerifyInput 은 account.VerifyController 몫). */
	record LoginCodeInput(String phone, String code) {

		@Override
		public String toString() {
			return "LoginCodeInput[phone=" + (phone == null ? null : Phones.mask(phone)) + "]";
		}
	}

	private final PhoneLookup lookup;

	private final SmsQueue queue;

	private final AppLoginCodes codes;

	private final AppSessionStore sessions;

	/**
	 * 고정 창 상한기(스펙 5절 — 원문의 토큰 버킷 대신, 창 경계에서 두 배까지, 하루 창은 UTC 0시). 시험이 시계를 바꿔 끼운다.
	 * ponytail: 메모리라 재시작·재조립 때 풀린다. 비용이 문제되면 DB 로 센다(원문 §8). 상한은 코드 상수다(앱 상한 600·120 과 같다).
	 */
	volatile RateLimiter tenMinutes;

	volatile RateLimiter hourly;

	/**
	 * 키 상한 10,000 에 닿으면 열린다(세지 않고 통과). 미등록 번호 요청은 문자를 쓰지 않아 공짜로 채울 수 있고, 닫히면 문자 로그인 전체가 그날 UTC 0시까지 멈춘다.
	 * 가득 찬 동안에도 번호별 하루 10통은 SmsQueue 가 Lookup 이 대상을 돌려준 번호만 세어 지킨다(그때는 11번째도 202 이고 문자만 나가지 않는다).
	 */
	volatile RateLimiter daily;

	/** 확인의 IP 상한. 문자 요청 상한기와 따로 둔다 — 미등록 번호로 가득 찬 쪽이 확인을 막지 않게. */
	volatile RateLimiter verifies;

	AppLoginController(ObjectProvider<SiteExtension> site, SmsQueue queue, AppLoginCodes codes, AppSessionStore sessions) {
		SiteExtension ext = site.getIfAvailable();
		this.lookup = ext == null ? null : ext.phone();
		this.queue = queue;
		this.codes = codes;
		this.sessions = sessions;
		clock(Clock.systemUTC());
	}

	void clock(Clock clock) {
		tenMinutes = new RateLimiter(clock, Duration.ofMinutes(10), 10_000);
		hourly = new RateLimiter(clock, Duration.ofHours(1), 10_000);
		daily = new RateLimiter(clock, Duration.ofDays(1), 10_000, true);
		verifies = new RateLimiter(clock, Duration.ofMinutes(10), 10_000);
	}

	@AppApi(Auth.APP)
	@PostMapping("/api/app/auth/code")
	@ApiResponse(responseCode = "202", description = "{\"accepted\":true} — 등록·미등록·그만둔 번호 모두 같다. 등록된 번호에만 6자리 인증번호(5분)를 응답 밖에서 보낸다", content = @Content(schema = @Schema(implementation = CodeAccepted.class)))
	@ApiResponse(responseCode = "400", description = "휴대폰 번호가 아님·JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "앱 키가 없거나 맞지 않음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "커스텀 API 가 꺼짐·이 실행 파일에 문자 로그인이 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "IP 당 시간 20통·번호당 10분 3통·하루 10통(이 차례, Lookup 보다 먼저). Retry-After: 600", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> requestLoginCode(@RequestBody PhoneInput in, HttpServletRequest request) {
		String phone = phone(in.phone());
		String ip = ClientIp.key(request);
		// 짧게 끊는다 — 앞이 막히면 뒤 셈을 태우지 않는다(원문)
		if (!hourly.hit("sms-ip:" + ip, CODES_PER_IP_HOUR).allowed() || !tenMinutes.hit("sms-10m:" + phone, CODES_PER_PHONE_10M).allowed()
				|| !daily.hit("sms-day:" + phone, CODES_PER_PHONE_DAY).allowed()) {
			return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
				.header("Retry-After", "600")
				.body(ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, TOO_MANY_CODES));
		}
		queue.submit(phone);
		return ResponseEntity.status(HttpStatus.ACCEPTED).body(new CodeAccepted(true));
	}

	@AppApi(Auth.APP)
	@PostMapping("/api/app/auth/verify")
	@ApiResponse(responseCode = "200", description = "앱 토큰(32바이트, X-Ondolith-Session 으로 보낸다)과 첫 만료(180일). 쓰는 동안 늘어나므로 앱이 이 시각에 스스로 로그아웃하면 안 된다. no-store", content = @Content(schema = @Schema(implementation = AppSessionStore.AppToken.class)))
	@ApiResponse(responseCode = "400", description = "휴대폰 번호가 아님·JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "틀림·지남·다섯 번·요청 없음·Lookup 거절(이유를 나누지 않는다)·앱 키가 없거나 맞지 않음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "커스텀 API 가 꺼짐·이 실행 파일에 문자 로그인이 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "같은 IP 에서 10분 30번 넘게 확인. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> verifyLoginCode(@RequestBody LoginCodeInput in, HttpServletRequest request) {
		String phone = phone(in.phone());
		RateLimiter.Decision d = verifies.hit("verify-ip:" + ClientIp.key(request), VERIFY_PER_IP_10M);
		if (!d.allowed()) {
			return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
				.header("Retry-After", Long.toString(d.retryAfterSeconds()))
				.body(ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, "잠시 뒤 다시 시도하세요"));
		}
		String subject;
		try {
			// 인증번호를 보낸 뒤 그만뒀을 수 있다 — 대상도 이때 받는다
			subject = codes.verify(phone, in.code()) ? lookup.subject(phone).orElse(null) : null;
		}
		catch (RuntimeException e) {
			// 사이트 Lookup 의 오류 문구에 번호가 들 수 있다 — ApiErrors 의 기본 로그(문구 그대로) 대신 가려서 남긴다(SmsQueue 와 같다)
			log.error("앱 로그인 확인에서 대상을 찾지 못했습니다: 받는 번호 {} — {}", Phones.mask(phone), SmsQueue.cut(SmsQueue.scrub(e, phone, null), 300));
			return ResponseEntity.internalServerError()
				.body(ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류가 났습니다. 서버 로그를 확인하세요"));
		}
		if (subject == null) {
			throw new Refused(HttpStatus.UNAUTHORIZED, WRONG_CODE);
		}
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(sessions.start(subject));
	}

	@AppApi(Auth.APP)
	@PostMapping("/api/app/auth/logout")
	@ApiResponse(responseCode = "204", description = "X-Ondolith-Session 의 토큰을 끊었다. 없거나 모르는 토큰도 204", content = @Content)
	@ApiResponse(responseCode = "401", description = "앱 키가 없거나 맞지 않음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "커스텀 API 가 꺼짐·이 실행 파일에 문자 로그인이 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> logoutAppSession(HttpServletRequest request) {
		phoneLogin();
		String token = request.getHeader(SESSION_HEADER);
		if (token != null) {
			sessions.end(token);
		}
		return ResponseEntity.noContent().build();
	}

	private String phone(String raw) {
		phoneLogin();
		return Phones.normalize(raw).orElseThrow(() -> new Refused(HttpStatus.BAD_REQUEST, NOT_PHONE));
	}

	private void phoneLogin() {
		if (lookup == null) {
			throw new Refused(HttpStatus.NOT_FOUND, "없는 주소입니다");
		}
	}
}
