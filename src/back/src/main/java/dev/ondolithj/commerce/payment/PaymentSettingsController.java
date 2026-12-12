package dev.ondolithj.commerce.payment;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.auth.Reauth;
import dev.ondolithj.commerce.payment.PaymentGateway.Outcome;
import dev.ondolithj.shared.ApiErrors;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.Seal;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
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
 * A-209 결제 설정(3-D 스펙 PD-8~10·23, 2.6). 저장은 재인증 → 최고 관리자 → 칸 → 한 트랜잭션(설정과 작업 로그 — CQ13). 시크릿은 봉인해 두고 다시
 * 내보내지 않는다. 연결 확인은 저장된 설정으로 존재할 수 없는 결제 키를 조회한다 — 늘 200 이고 관리자마다 시간당 한도가 있다.
 */
@RestController
class PaymentSettingsController {

	private static final String PROBLEM = "application/problem+json";

	/** MailController.SUPERUSER_ONLY 와 같은 글자(그쪽은 mail 패키지의 package-private). */
	static final String SUPERUSER_ONLY = "저장과 시험 발송은 「관리자」 역할만 할 수 있습니다.";

	static final String NOT_CONFIGURED = "결제 설정을 먼저 저장하세요";

	private static final String PROVIDER_ERROR = "사용 안 함 또는 토스페이먼츠만 고를 수 있습니다";

	private static final String WIDGET = "결제창(구버전)·API 개별 연동 키(…_ck_…/…_sk_…)를 넣으세요";

	private static final String CLIENT_ERROR = "test_ck_ 또는 live_ck_ 로 시작하는 198자 이하 키를 넣으세요";

	private static final String SECRET_ERROR = "test_sk_ 또는 live_sk_ 로 시작하는 198자 이하 키를 넣으세요";

	private static final String MIXED = "클라이언트 키와 시크릿 키의 test/live 가 다릅니다";

	private static final String UNREADABLE = "저장된 시크릿 키를 열 수 없습니다. 다시 입력하세요";

	private static final String WEBHOOK_ERROR = "보안 키는 64자 16진수입니다";

	private static final Set<String> PROVIDERS = Set.of("", "toss");

	// 주문서형·결제창형(위젯) 키 — 이 연동은 결제창(구버전)·API 개별 연동 키만 받는다(PD-2)
	private static final Pattern WIDGET_KEY = Pattern.compile("^(test|live)_g(ck|sk)_.*", Pattern.DOTALL);

	private static final Pattern CLIENT = Pattern.compile("^(test|live)_ck_[!-~]{1,190}$");

	private static final Pattern SECRET = Pattern.compile("^(test|live)_sk_[!-~]{1,190}$");

	/** 웹훅 보안 키(3-E PE-3 — 공식 「64자의 Hexadecimal」). 대문자도 받는다. */
	private static final Pattern WEBHOOK = Pattern.compile("^[0-9a-fA-F]{64}$");

	/** SettingsController.UPSERT 와 같은 글자 — 값이 실제로 바뀐 행만 돌려준다. */
	private static final String UPSERT = """
			INSERT INTO settings (key, value) VALUES (?, ?)
			ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_at = now()
			WHERE settings.value IS DISTINCT FROM EXCLUDED.value
			RETURNING key
			""";

	/**
	 * 시크릿·보안 키는 secret_key_set·webhook_key_set 뿐이다. mode 는 클라이언트 키 접두사(test·live), state 는 disabled·missing·unreadable·configured
	 * (보안 키는 판정 밖 — 3-E R-5).
	 */
	record PaymentView(String provider, String clientKey, boolean secretKeySet, @Schema(nullable = true) String mode, String state,
			boolean canManage, boolean webhookKeySet) {
	}

	/** 고정 레코드(D86 2.5). provider 는 「」(사용 안 함)·toss, 시크릿·보안 키 빈 칸은 「그대로 둔다」. */
	record PaymentInput(String provider, String clientKey, String secretKey, String webhookKey) {

		/** 시크릿·보안 키가 로그(DEBUG 의 요청 본문 등)에 새지 않게 가린다. */
		@Override
		public String toString() {
			return "PaymentInput[provider=" + provider + ", clientKey=" + clientKey + "]";
		}
	}

	/** accepted·rejected·unreachable. */
	record VerifyResult(String result) {
	}

	private final SecureRandom random = new SecureRandom();

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final OperationLog operationLog;

	private final Reauth reauth;

	private final Seal seal;

	private final PaymentSettings settings;

	private final RateLimiter hourly;

	private final RateLimitProperties limits;

	PaymentSettingsController(JdbcClient jdbc, TransactionTemplate tx, OperationLog operationLog, Reauth reauth, Seal seal,
			PaymentSettings settings, @Qualifier("hourlyLimiter") RateLimiter hourly, RateLimitProperties limits) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.operationLog = operationLog;
		this.reauth = reauth;
		this.seal = seal;
		this.settings = settings;
		this.hourly = hourly;
		this.limits = limits;
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@GetMapping("/api/admin/shop/payment")
	@ApiResponse(responseCode = "200", description = "결제사·클라이언트 키·상태. 시크릿은 secret_key_set 뿐, 웹훅 보안 키는 webhook_key_set 뿐(상태 판정 밖). mode 는 클라이언트 키 접두사(test·live, 없으면 null). can_manage 는 저장할 수 있는가(최고 관리자)")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	PaymentView view(@AuthenticationPrincipal Actor actor) {
		Map<String, String> v = settings.read();
		String client = v.getOrDefault(PaymentSettings.CLIENT_KEY, "");
		String mode = mode(client);
		return new PaymentView("toss".equals(v.get(PaymentSettings.PROVIDER)) ? "toss" : "", client,
				v.containsKey(PaymentSettings.SECRET_KEY), mode.isEmpty() ? null : mode, PaymentSettings.state(v, seal).code(),
				actor.superuser(), v.containsKey(PaymentSettings.WEBHOOK_KEY));
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@PostMapping("/api/admin/shop/payment")
	@ApiResponse(responseCode = "204", description = "저장됨(값이 같아도). 바뀐 키가 있으면 같은 트랜잭션에서 settings.update 기록(요약은 키 이름뿐)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·재인증 필요·최고 관리자 아님·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.provider·errors.client_key·errors.secret_key(키 꼴·위젯 키·테스트와 라이브 섞임·열 수 없는 저장된 시크릿)·errors.webhook_key(64자 16진수가 아님)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> save(@RequestBody PaymentInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		reauth.require(request);
		if (!actor.superuser()) {
			operationLog.record(actor, Action.SETTINGS_DENIED, null, Action.SETTINGS_UPDATE.key() + " superuser_only",
					ClientIp.of(request));
			throw new Refused(HttpStatus.FORBIDDEN, SUPERUSER_ONLY);
		}
		String provider = orEmpty(in.provider());
		String client = orEmpty(in.clientKey());
		String secret = orEmpty(in.secretKey());
		String webhook = orEmpty(in.webhookKey());
		Map<String, String> errors = new HashMap<>();
		if (!PROVIDERS.contains(provider)) {
			errors.put("provider", PROVIDER_ERROR);
		}
		boolean clientOk = check(client, CLIENT, CLIENT_ERROR, "client_key", errors);
		boolean secretOk = check(secret, SECRET, SECRET_ERROR, "secret_key", errors);
		if (!webhook.isEmpty() && !WEBHOOK.matcher(webhook).matches()) {
			errors.put("webhook_key", WEBHOOK_ERROR);
		}
		// 섞임은 저장될 두 키로 본다 — 시크릿 빈 칸이면 저장된 시크릿을 열어 접두사만 본다. 두 관리자의 동시 저장 경쟁은 받아들인다(메일과 같다)
		Map<String, String> stored = settings.read();
		String sealed = stored.get(PaymentSettings.SECRET_KEY);
		Optional<String> storedSecret = sealed == null ? Optional.empty() : seal.open(PaymentSettings.SECRET_KEY, sealed);
		// 사용 안 함 저장은 저장된 시크릿을 열지 못해도 지난다 — 끄는 동작은 늘 안전해야 한다(주 세션 Ruling, 스펙 2.6 글자와 다름)
		if ("toss".equals(provider) && secret.isEmpty() && sealed != null && storedSecret.isEmpty()) {
			errors.put("secret_key", UNREADABLE);
		}
		String effective = secret.isEmpty() ? storedSecret.orElse("") : secret;
		if (clientOk && !client.isEmpty() && secretOk && !effective.isEmpty() && !mode(client).equals(mode(effective))) {
			errors.putIfAbsent("secret_key", MIXED);
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		String ip = ClientIp.of(request);
		tx.executeWithoutResult(status -> {
			List<String> changed = new ArrayList<>();
			put(PaymentSettings.PROVIDER, provider).ifPresent(changed::add);
			put(PaymentSettings.CLIENT_KEY, client).ifPresent(changed::add);
			if (!secret.isEmpty()) {
				// 봉인 값은 매번 달라 늘 바뀐 것으로 센다
				put(PaymentSettings.SECRET_KEY, seal.seal(PaymentSettings.SECRET_KEY, secret)).ifPresent(changed::add);
			}
			if (!webhook.isEmpty()) {
				put(PaymentSettings.WEBHOOK_KEY, seal.seal(PaymentSettings.WEBHOOK_KEY, webhook)).ifPresent(changed::add);
			}
			if (!changed.isEmpty()) {
				// 요약은 키 이름뿐이다 — 값·길이가 없다
				operationLog.recordInTx(actor, Action.SETTINGS_UPDATE, null, String.join(",", changed), ip);
			}
		});
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@PostMapping("/api/admin/shop/payment/verify")
	@ApiResponse(responseCode = "200", description = "저장된 설정으로 존재할 수 없는 결제 키를 조회한 결과(실패도 200): accepted(키가 맞다)·rejected(키 거부)·unreachable(그 밖)", content = @Content(schema = @Schema(implementation = VerifyResult.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "결제 설정이 사용 중(configured)이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "연결 확인이 너무 많음(관리자마다 시간당)·관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> verify(@AuthenticationPrincipal Actor actor) {
		PaymentSettings.Active active = settings.active().orElseThrow(() -> new Refused(HttpStatus.CONFLICT, NOT_CONFIGURED));
		// 셈은 설정 판정(409) 뒤, 바깥 호출 앞이다(2.6)
		RateLimiter.Decision d = hourly.hit("payment-verify:" + actor.id(), limits.paymentVerifyPerHour());
		if (!d.allowed()) {
			return ApiErrors.tooMany(d.retryAfterSeconds());
		}
		byte[] b = new byte[8];
		random.nextBytes(b);
		Outcome o = active.gateway().lookup("ondolithj-probe-" + HexFormat.of().formatHex(b));
		String result = switch (o) {
			case Outcome.NotFound n -> "accepted";
			case Outcome.BadKey k -> "rejected";
			default -> "unreachable";
		};
		return ResponseEntity.ok(new VerifyResult(result));
	}

	/** 빈 값이면 행을 지우고, 아니면 UPSERT. 바뀐 키 이름(바뀌지 않았으면 빈 값). */
	private Optional<String> put(String key, String value) {
		if (value.isEmpty()) {
			return jdbc.sql("DELETE FROM settings WHERE key = ? RETURNING key").param(key).query(String.class).optional();
		}
		return jdbc.sql(UPSERT).params(key, value).query(String.class).optional();
	}

	/** 빈 값은 지나간다. 위젯 키를 일반 꼴보다 먼저 본다. */
	private static boolean check(String value, Pattern format, String message, String field, Map<String, String> errors) {
		if (value.isEmpty()) {
			return true;
		}
		if (WIDGET_KEY.matcher(value).matches()) {
			errors.put(field, WIDGET);
			return false;
		}
		if (!format.matcher(value).matches()) {
			errors.put(field, message);
			return false;
		}
		return true;
	}

	/** test·live, 그 밖은 빈 값. 조회 화면의 mode 와 섞임 판정이 같이 쓴다. */
	private static String mode(String key) {
		return key.startsWith("test_") ? "test" : key.startsWith("live_") ? "live" : "";
	}

	private static String orEmpty(String v) {
		return v == null ? "" : v;
	}
}
