package dev.ondolithj.siteext;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.auth.Reauth;
import dev.ondolithj.shared.ApiErrors;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.Seal;
import dev.ondolithj.site.Phones;
import dev.ondolithj.site.SiteExtension;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * A-215 문자(SMS) 설정(사이트 확장 스펙 3.4, 원문 19-screen-io A-215). 사이트 모듈이 있을 때만 있다. 보기는 settings.update, 저장은 재확인 → 최고 관리자 → 칸 →
 * 한 트랜잭션(설정과 settings.update 작업 로그, 요약은 키 이름뿐 — A-201 Turnstile 과 같다). 시크릿 키는 봉인해 두고 다시 내보내지 않는다. 빈 시크릿은 「그대로」,
 * 다른 빈 칸은 지우기다. 시험 발송은 최고 관리자에 계정당 시간 5번이고 작업 로그를 남기지 않는다(원문·메일 시험 발송과 같다).
 */
@RestController
class SmsSettingsController {

	private static final String PROBLEM = "application/problem+json";

	static final String SUPERUSER_ONLY = "문자(SMS) 설정은 최고 관리자만 바꿀 수 있습니다";

	static final String TEST_TEXT = "[문자 설정 시험] 관리자 화면에서 보낸 시험 문자입니다.";

	static final int TESTS_PER_HOUR = 5;

	/** 원문 상한 200자. 머리글로 가는 값이라 보이는 ASCII 만 받는다(공백·줄바꿈 없음). */
	private static final Pattern KEY = Pattern.compile("^[\\x21-\\x7E]{0,200}$");

	/** TurnstileSettingsController.UPSERT 와 같은 글자 — 값이 실제로 바뀐 행만 돌려준다. */
	private static final String UPSERT = """
			INSERT INTO settings (key, value) VALUES (?, ?)
			ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_at = now()
			WHERE settings.value IS DISTINCT FROM EXCLUDED.value
			RETURNING key
			""";

	/**
	 * phoneLogin: 이 실행 파일에 문자 로그인이 있다. customSender: 사이트가 발송 함수를 줬다(SENS 설정을 쓰지 않는다). warning: 문자 로그인이 켜졌는데 보낼 길이
	 * 없다. canManage: 저장·시험 발송을 할 수 있는가(최고 관리자).
	 */
	record SmsView(String accessKey, boolean secretSet, boolean secretUnreadable, String serviceId, String from, boolean phoneLogin,
			boolean customSender, @Schema(nullable = true) String warning, boolean canManage) {
	}

	/** 빈 시크릿은 「그대로 둔다」. 두 키는 로그로 가지 않게 toString 에서 뺀다. */
	record SmsInput(String accessKey, String secretKey, String serviceId, String from) {

		@Override
		public String toString() {
			return "SmsInput[serviceId=" + serviceId + ", from=" + from + "]";
		}
	}

	record SmsTestInput(String phone) {

		@Override
		public String toString() {
			return "SmsTestInput[phone=" + (phone == null ? null : Phones.mask(phone)) + "]";
		}
	}

	record SmsTestResult(boolean sent, String message) {
	}

	private final SiteExtension ext;

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final OperationLog operationLog;

	private final Reauth reauth;

	private final Seal seal;

	private final SmsQueue queue;

	private final RateLimiter hourly;

	SmsSettingsController(ObjectProvider<SiteExtension> site, JdbcClient jdbc, TransactionTemplate tx, OperationLog operationLog, Reauth reauth,
			Seal seal, SmsQueue queue, @Qualifier("hourlyLimiter") RateLimiter hourly) {
		this.ext = site.getIfAvailable();
		this.jdbc = jdbc;
		this.tx = tx;
		this.operationLog = operationLog;
		this.reauth = reauth;
		this.seal = seal;
		this.queue = queue;
		this.hourly = hourly;
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@GetMapping("/api/admin/sms")
	@ApiResponse(responseCode = "200", description = "SENS 값과 시크릿 있음·열 수 없음(시크릿은 내보내지 않는다), 문자 로그인·사이트 발송 함수 있음, 보낼 길이 없을 때의 경고, can_manage(최고 관리자)")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	SmsView smsSettings(@AuthenticationPrincipal Actor actor) {
		Map<String, String> v = SensSms.read(jdbc);
		String sealed = v.get(SensSms.SECRET_KEY);
		return new SmsView(v.getOrDefault(SensSms.ACCESS_KEY, ""), sealed != null, sealed != null && seal.open(SensSms.SECRET_KEY, sealed).isEmpty(),
				v.getOrDefault(SensSms.SERVICE_ID, ""), v.getOrDefault(SensSms.FROM, ""), ext != null && ext.phone() != null,
				ext != null && ext.sms() != null, SmsQueue.noSender(ext, v) ? "설정이 비어 있어 앱의 인증번호 문자가 나가지 않습니다" : null,
				actor.superuser());
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@PostMapping("/api/admin/sms")
	@ApiResponse(responseCode = "204", description = "저장됨(값이 같아도). 바뀐 키가 있으면 같은 트랜잭션에서 settings.update 기록(요약은 키 이름뿐)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·재인증 필요·최고 관리자 아님·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.access_key·errors.secret_key·errors.service_id·errors.from", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> saveSmsSettings(@RequestBody SmsInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		reauth.require(request);
		superuser(actor);
		String access = strip(in.accessKey());
		String secret = strip(in.secretKey());
		String service = strip(in.serviceId());
		String from = strip(in.from());
		Map<String, String> errors = new HashMap<>();
		if (!KEY.matcher(access).matches()) {
			errors.put("access_key", "공백 없는 200자 이하로 입력하세요");
		}
		if (!KEY.matcher(secret).matches()) {
			errors.put("secret_key", "공백 없는 200자 이하로 입력하세요");
		}
		if (!service.isEmpty() && (service.length() > 200 || !SensSms.SERVICE.matcher(service).matches())) {
			errors.put("service_id", "서비스 ID 는 SENS 콘솔의 값 그대로 넣으세요 (ncp:sms:kr:…:…)");
		}
		if (!from.isEmpty() && !SensSms.NUMBER.matcher(from).matches()) {
			errors.put("from", "발신번호는 숫자만 넣으세요 — SENS 콘솔에 등록한 번호입니다");
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		String ip = ClientIp.of(request);
		tx.executeWithoutResult(status -> {
			List<String> changed = new ArrayList<>();
			put(SensSms.ACCESS_KEY, access).ifPresent(changed::add);
			if (!secret.isEmpty()) {
				// 봉인 값은 매번 달라 늘 바뀐 것으로 센다
				upsert(SensSms.SECRET_KEY, seal.seal(SensSms.SECRET_KEY, secret)).ifPresent(changed::add);
			}
			put(SensSms.SERVICE_ID, service).ifPresent(changed::add);
			put(SensSms.FROM, from).ifPresent(changed::add);
			if (!changed.isEmpty()) {
				operationLog.recordInTx(actor, Action.SETTINGS_UPDATE, null, String.join(",", changed), ip);
			}
		});
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@PostMapping("/api/admin/sms/test")
	@ApiResponse(responseCode = "200", description = "보냈거나 못 보냄(실패도 200). message 는 가린 번호 또는 「발송에 실패했습니다: 이유」(200자)", content = @Content(schema = @Schema(implementation = SmsTestResult.class)))
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·최고 관리자 아님·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.phone(휴대폰 번호가 아님)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "시험 발송이 너무 많음(계정마다 시간당 5번)·관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> sendSmsTest(@RequestBody SmsTestInput in, @AuthenticationPrincipal Actor actor) {
		superuser(actor);
		String phone = Phones.normalize(in.phone()).orElseThrow(() -> new FieldErrors(Map.of("phone", "휴대폰 번호를 넣으세요")));
		RateLimiter.Decision d = hourly.hit("sms-test:" + actor.id(), TESTS_PER_HOUR);
		if (!d.allowed()) {
			return ApiErrors.tooMany(d.retryAfterSeconds());
		}
		try {
			queue.send(phone, TEST_TEXT);
		}
		catch (Exception e) {
			return ResponseEntity.ok(new SmsTestResult(false, "발송에 실패했습니다: " + SmsQueue.cut(SmsQueue.scrub(e, phone, null), 200)));
		}
		return ResponseEntity.ok(new SmsTestResult(true, Phones.mask(phone) + " 로 시험 문자를 보냈습니다 — 업체가 접수했습니다. 도착은 휴대폰에서 확인하세요"));
	}

	/** A-213 과 같이 로그 없이 거절한다. */
	private static void superuser(Actor actor) {
		if (!actor.superuser()) {
			throw new Refused(HttpStatus.FORBIDDEN, SUPERUSER_ONLY);
		}
	}

	private static String strip(String s) {
		return s == null ? "" : s.strip();
	}

	private Optional<String> put(String key, String value) {
		return value.isEmpty() ? jdbc.sql("DELETE FROM settings WHERE key = ? RETURNING key").param(key).query(String.class).optional()
				: upsert(key, value);
	}

	private Optional<String> upsert(String key, String value) {
		return jdbc.sql(UPSERT).params(key, value).query(String.class).optional();
	}
}
