package dev.ondolithj.admin;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.Reauth;
import dev.ondolithj.auth.SocialClient;
import dev.ondolithj.auth.SocialProvider;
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
import java.util.ArrayList;
import java.util.Arrays;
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
 * A-206 소셜 로그인 설정(소셜 로그인 스펙). 결제·메일 설정과 같은 차례다 — 재인증 → 최고 관리자 → 칸 → 한 트랜잭션(설정과 작업 로그, 요약은 키 이름뿐).
 * 시크릿은 봉인해 두고 다시 내보내지 않는다. 콜백 주소는 설정의 사이트 주소로 만들어 보여 주기만 한다.
 */
@RestController
class SocialSettingsController {

	private static final String PROBLEM = "application/problem+json";

	static final String SUPERUSER_ONLY = "저장은 「관리자」 역할만 할 수 있습니다.";

	static final String PROVIDER_ERROR = "지원하지 않는 프로바이더입니다";

	static final String KEY_ERROR = "공백 없는 255자 이하로 입력하세요";

	static final String MISSING = "키를 먼저 입력하세요";

	static final String UNREADABLE = "저장된 시크릿을 열 수 없습니다. 다시 입력하세요";

	/** 프로바이더 콘솔이 주는 키는 공백 없는 ASCII 다 — 따옴표·줄바꿈이 섞인 붙여 넣기를 거른다. */
	private static final Pattern KEY = Pattern.compile("^[!-~]{0,255}$");

	/** SettingsController.UPSERT 와 같은 글자 — 값이 실제로 바뀐 행만 돌려준다. */
	private static final String UPSERT = """
			INSERT INTO settings (key, value) VALUES (?, ?)
			ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_at = now()
			WHERE settings.value IS DISTINCT FROM EXCLUDED.value
			RETURNING key
			""";

	/** state 는 disabled(꺼짐)·missing(키 없음)·unreadable(저장된 시크릿을 열 수 없음)·configured(로그인 단추가 나옴). */
	record ProviderView(String provider, String label, String clientId, boolean secretSet, boolean enabled, String state,
			String callbackUrl) {
	}

	record SocialView(List<ProviderView> providers, boolean canManage) {
	}

	/** 한 번에 한 프로바이더. 빈 시크릿은 「그대로 둔다」. */
	record SocialInput(String provider, String clientId, String clientSecret, Boolean enabled) {

		@Override
		public String toString() {
			return "SocialInput[provider=" + provider + ", clientId=" + clientId + ", enabled=" + enabled + "]";
		}
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final OperationLog operationLog;

	private final Reauth reauth;

	private final Seal seal;

	private final SocialClient client;

	SocialSettingsController(JdbcClient jdbc, TransactionTemplate tx, OperationLog operationLog, Reauth reauth, Seal seal,
			SocialClient client) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.operationLog = operationLog;
		this.reauth = reauth;
		this.seal = seal;
		this.client = client;
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@GetMapping("/api/admin/social")
	@ApiResponse(responseCode = "200", description = "프로바이더별 클라이언트 ID·상태·콜백 주소(설정의 사이트 주소로 만든 표시용). 시크릿은 secret_set 뿐. can_manage 는 저장할 수 있는가(최고 관리자)")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	SocialView view(@AuthenticationPrincipal Actor actor) {
		Map<SocialProvider, SocialClient.Stored> stored = client.read();
		List<ProviderView> list = Arrays.stream(SocialProvider.values()).map(p -> {
			SocialClient.Stored s = stored.get(p);
			String state = !s.enabled() ? "disabled" : s.unreadable() ? "unreadable" : s.active() ? "configured" : "missing";
			return new ProviderView(p.key(), p.label(), s.clientId(), s.secretSet(), s.enabled(), state, client.callback(p));
		}).toList();
		return new SocialView(list, actor.superuser());
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@PostMapping("/api/admin/social")
	@ApiResponse(responseCode = "204", description = "저장됨(값이 같아도). 바뀐 키가 있으면 같은 트랜잭션에서 settings.update 기록(요약은 키 이름뿐)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·재인증 필요·최고 관리자 아님·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.provider·errors.client_id·errors.client_secret(꼴·켤 때 키 없음·열 수 없는 저장된 시크릿)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> save(@RequestBody SocialInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		reauth.require(request);
		if (!actor.superuser()) {
			operationLog.record(actor, Action.SETTINGS_DENIED, null, Action.SETTINGS_UPDATE.key() + " superuser_only",
					ClientIp.of(request));
			throw new Refused(HttpStatus.FORBIDDEN, SUPERUSER_ONLY);
		}
		Optional<SocialProvider> provider = SocialProvider.of(in.provider() == null ? "" : in.provider());
		if (provider.isEmpty()) {
			throw new FieldErrors(Map.of("provider", PROVIDER_ERROR));
		}
		SocialProvider p = provider.get();
		String clientId = in.clientId() == null ? "" : in.clientId();
		String secret = in.clientSecret() == null ? "" : in.clientSecret();
		boolean enabled = Boolean.TRUE.equals(in.enabled());
		Map<String, String> errors = new HashMap<>();
		if (!KEY.matcher(clientId).matches()) {
			errors.put("client_id", KEY_ERROR);
		}
		if (!KEY.matcher(secret).matches()) {
			errors.put("client_secret", KEY_ERROR);
		}
		// 끄는 저장은 저장된 시크릿을 열지 못해도 지난다 — 끄는 동작은 늘 안전해야 한다(결제 설정과 같다)
		SocialClient.Stored stored = client.read().get(p);
		if (enabled && errors.isEmpty()) {
			if (clientId.isEmpty()) {
				errors.put("client_id", MISSING);
			}
			if (secret.isEmpty() && stored.unreadable()) {
				errors.put("client_secret", UNREADABLE);
			} else if (secret.isEmpty() && !stored.secretSet()) {
				errors.put("client_secret", MISSING);
			}
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		String ip = ClientIp.of(request);
		tx.executeWithoutResult(status -> {
			List<String> changed = new ArrayList<>();
			put(p.clientIdKey(), clientId).ifPresent(changed::add);
			if (!secret.isEmpty()) {
				// 봉인 값은 매번 달라 늘 바뀐 것으로 센다
				put(p.secretKey(), seal.seal(p.secretKey(), secret)).ifPresent(changed::add);
			}
			put(p.enabledKey(), enabled ? "true" : "").ifPresent(changed::add);
			if (!changed.isEmpty()) {
				operationLog.recordInTx(actor, Action.SETTINGS_UPDATE, null, String.join(",", changed), ip);
			}
		});
		return ResponseEntity.noContent().build();
	}

	/** 빈 값이면 행을 지우고, 아니면 UPSERT. 바뀐 키 이름(바뀌지 않았으면 빈 값). */
	private Optional<String> put(String key, String value) {
		if (value.isEmpty()) {
			return jdbc.sql("DELETE FROM settings WHERE key = ? RETURNING key").param(key).query(String.class).optional();
		}
		return jdbc.sql(UPSERT).params(key, value).query(String.class).optional();
	}
}
