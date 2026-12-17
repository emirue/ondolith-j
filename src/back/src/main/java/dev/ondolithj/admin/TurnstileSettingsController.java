package dev.ondolithj.admin;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.Reauth;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.Seal;
import dev.ondolithj.shared.Turnstile;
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
 * A-201 의 Turnstile 키 조회·저장(6-G, FR-216 — 원문 19-screen-io A-201). 화면은 A-201 안의 따로 저장하는 구역이다. 저장 차례는 소셜 설정과 같다 — 재인증 →
 * 최고 관리자 → 칸 → 한 트랜잭션(설정과 작업 로그, 요약은 키 이름뿐). 원문은 settings.update 로 충분하다고 보지만 지시대로 더 좁혔다(사용자 확인).
 * 비밀 키는 봉인해 두고 다시 내보내지 않는다. 빈 비밀 키는 「그대로」, 빈 사이트 키는 끄기다.
 */
@RestController
class TurnstileSettingsController {

	private static final String PROBLEM = "application/problem+json";

	static final String KEY_ERROR = "영문·숫자·-·_ 200자 이하로 입력하세요";

	/** 원문 상한 200자. Cloudflare 키는 영문·숫자다(문서의 시험 키 1x0000…AA 꼴) — 따옴표·꺾쇠·줄바꿈이 섞인 붙여 넣기를 거른다. */
	private static final Pattern KEY = Pattern.compile("^[A-Za-z0-9_-]{0,200}$");

	/** SettingsController.UPSERT 와 같은 글자 — 값이 실제로 바뀐 행만 돌려준다. */
	private static final String UPSERT = """
			INSERT INTO settings (key, value) VALUES (?, ?)
			ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_at = now()
			WHERE settings.value IS DISTINCT FROM EXCLUDED.value
			RETURNING key
			""";

	/** secretUnreadable: 저장돼 있는데 열 수 없다 — 켜진 채로 모든 확인이 502 다. canManage 는 저장할 수 있는가(최고 관리자). */
	record TurnstileView(String siteKey, boolean secretSet, boolean secretUnreadable, boolean canManage) {
	}

	/** 빈 비밀 키는 「그대로 둔다」. */
	record TurnstileInput(String siteKey, String secretKey) {

		@Override
		public String toString() {
			return "TurnstileInput[siteKey=" + siteKey + "]";
		}
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final OperationLog operationLog;

	private final Reauth reauth;

	private final Seal seal;

	TurnstileSettingsController(JdbcClient jdbc, TransactionTemplate tx, OperationLog operationLog, Reauth reauth, Seal seal) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.operationLog = operationLog;
		this.reauth = reauth;
		this.seal = seal;
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@GetMapping("/api/admin/turnstile")
	@ApiResponse(responseCode = "200", description = "사이트 키(공개 값)와 비밀 키 있음·열 수 없음. 비밀 키는 내보내지 않는다. can_manage 는 저장할 수 있는가(최고 관리자)")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	TurnstileView view(@AuthenticationPrincipal Actor actor) {
		Map<String, String> v = new HashMap<>();
		jdbc.sql("SELECT key, value FROM settings WHERE key IN (:keys)").param("keys", List.of(Turnstile.SITE_KEY, Turnstile.SECRET_KEY))
			.query(rs -> {
				v.put(rs.getString(1), rs.getString(2));
			});
		String sealed = v.get(Turnstile.SECRET_KEY);
		return new TurnstileView(v.getOrDefault(Turnstile.SITE_KEY, ""), sealed != null,
				sealed != null && seal.open(Turnstile.SECRET_KEY, sealed).isEmpty(), actor.superuser());
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@PostMapping("/api/admin/turnstile")
	@ApiResponse(responseCode = "204", description = "저장됨(값이 같아도). 바뀐 키가 있으면 같은 트랜잭션에서 settings.update 기록(요약은 키 이름뿐)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·재인증 필요·최고 관리자 아님·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.site_key·errors.secret_key(영문·숫자·-·_ 200자 이하가 아님)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> save(@RequestBody TurnstileInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		reauth.require(request);
		if (!actor.superuser()) {
			operationLog.record(actor, Action.SETTINGS_DENIED, null, Action.SETTINGS_UPDATE.key() + " superuser_only",
					ClientIp.of(request));
			throw new Refused(HttpStatus.FORBIDDEN, SocialSettingsController.SUPERUSER_ONLY);
		}
		String site = in.siteKey() == null ? "" : in.siteKey().strip();
		String secret = in.secretKey() == null ? "" : in.secretKey().strip();
		Map<String, String> errors = new HashMap<>();
		if (!KEY.matcher(site).matches()) {
			errors.put("site_key", KEY_ERROR);
		}
		if (!KEY.matcher(secret).matches()) {
			errors.put("secret_key", KEY_ERROR);
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		String ip = ClientIp.of(request);
		tx.executeWithoutResult(status -> {
			List<String> changed = new ArrayList<>();
			(site.isEmpty()
					? jdbc.sql("DELETE FROM settings WHERE key = ? RETURNING key").param(Turnstile.SITE_KEY).query(String.class).optional()
					: upsert(Turnstile.SITE_KEY, site)).ifPresent(changed::add);
			if (!secret.isEmpty()) {
				// 봉인 값은 매번 달라 늘 바뀐 것으로 센다
				upsert(Turnstile.SECRET_KEY, seal.seal(Turnstile.SECRET_KEY, secret)).ifPresent(changed::add);
			}
			if (!changed.isEmpty()) {
				operationLog.recordInTx(actor, Action.SETTINGS_UPDATE, null, String.join(",", changed), ip);
			}
		});
		return ResponseEntity.noContent().build();
	}

	private Optional<String> upsert(String key, String value) {
		return jdbc.sql(UPSERT).params(key, value).query(String.class).optional();
	}
}
