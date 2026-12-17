package dev.ondolithj.siteext;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.Reauth;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.Refused;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * A-213 커스텀 API(원문 19-screen-io A-213, FR-728). 보기는 settings.update, 바꾸기는 최고 관리자(아니면 403, 로그 없음). 켜기·끄기는 되돌릴 수 있어
 * 재확인을 묻지 않고, 키 발급·폐기는 재확인 → 최고 관리자(TurnstileSettingsController 와 같은 차례). 원문의 303·알림은 JSON 204 로 옮긴다.
 * 발급한 키는 그 응답에만 싣는다(no-store) — 작업 로그에는 이름만.
 */
@RestController
class AppApiController {

	private static final String PROBLEM = "application/problem+json";

	static final String SUPERUSER_ONLY = "커스텀 API 는 최고 관리자만 바꿀 수 있습니다";

	static final String NAME_ERROR = "키 이름은 1~60자로 넣으세요";

	static final String ENABLED_ERROR = "켜기(true)나 끄기(false)를 넣으세요";

	static final String NO_KEY = "그 키가 없거나 이미 폐기됐습니다";

	private static final String ENABLED = "api.enabled";

	record AppRoute(String method, String path) {
	}

	record AppKey(UUID id, String name, OffsetDateTime createdAt, OffsetDateTime lastUsedAt, OffsetDateTime revokedAt) {
	}

	/** routes 는 이 실행 파일의 사이트 API(/api/app/ 아래, 코어 몫 auth 밖). 비면 코어만 있는 실행 파일이다. keys 는 폐기한 것도 싣는다(폐기 시각). */
	record AppApiView(boolean enabled, List<AppRoute> routes, List<AppKey> keys, boolean canManage) {
	}

	record AppApiToggle(Boolean enabled) {
	}

	record AppKeyInput(String name) {
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final OperationLog operationLog;

	private final Reauth reauth;

	private final AppKeys keys;

	private final ListableBeanFactory beans;

	AppApiController(JdbcClient jdbc, TransactionTemplate tx, OperationLog operationLog, Reauth reauth, AppKeys keys,
			ListableBeanFactory beans) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.operationLog = operationLog;
		this.reauth = reauth;
		this.keys = keys;
		this.beans = beans;
	}

	static List<AppRoute> routes(Map<RequestMappingInfo, HandlerMethod> mappings) {
		return mappings.keySet().stream()
			.flatMap(info -> info.getPatternValues().stream()
				.filter(p -> p.startsWith("/api/app/") && !p.equals("/api/app/auth") && !p.startsWith("/api/app/auth/"))
				.flatMap(p -> (info.getMethodsCondition().getMethods().isEmpty() ? List.of("*")
						: info.getMethodsCondition().getMethods().stream().map(Enum::name).toList()).stream()
					.map(m -> new AppRoute(m, p))))
			.sorted(Comparator.comparing(AppRoute::path).thenComparing(AppRoute::method))
			.toList();
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@GetMapping("/api/admin/app-api")
	@ApiResponse(responseCode = "200", description = "켜짐, 이 실행 파일의 사이트 API 목록(코어만이면 빈 목록), 앱 키 목록(원문 없음). can_manage 는 바꿀 수 있는가(최고 관리자)")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	AppApiView appApi(@AuthenticationPrincipal Actor actor) {
		boolean enabled = "true".equals(jdbc.sql("SELECT value FROM settings WHERE key = ?").param(ENABLED).query(String.class).optional().orElse(null));
		List<AppRoute> routes = beans.getBeansOfType(RequestMappingHandlerMapping.class).values().stream()
			.flatMap(m -> routes(m.getHandlerMethods()).stream())
			.toList();
		List<AppKey> list = jdbc.sql("SELECT id, name, created_at, last_used_at, revoked_at FROM api_keys ORDER BY created_at DESC, id")
			.query(AppKey.class)
			.list();
		return new AppApiView(enabled, routes, list, actor.superuser());
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@PostMapping("/api/admin/app-api")
	@ApiResponse(responseCode = "204", description = "켜거나 껐다. 작업 로그 api.toggle(켜짐·꺼짐). 재확인은 묻지 않는다", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·최고 관리자 아님·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.enabled(없음·null)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> toggleAppApi(@RequestBody AppApiToggle in, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		superuser(actor);
		if (in.enabled() == null) {
			throw new FieldErrors(Map.of("enabled", ENABLED_ERROR));
		}
		String ip = ClientIp.of(request);
		tx.executeWithoutResult(status -> {
			jdbc.sql("INSERT INTO settings (key, value) VALUES (?, ?) ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_at = now()")
				.params(ENABLED, Boolean.toString(in.enabled()))
				.update();
			operationLog.recordInTx(actor, Action.API_TOGGLE, ENABLED, in.enabled() ? "켜짐" : "꺼짐", ip);
		});
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@PostMapping("/api/admin/app-api/keys")
	@ApiResponse(responseCode = "200", description = "발급한 키. key 는 이 응답에만 있다(no-store). 작업 로그 api.key_create(이름)")
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·재인증 필요·최고 관리자 아님·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.name(앞뒤 공백을 뺀 1~60자가 아님)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<AppKeys.IssuedAppKey> issueAppKey(@RequestBody AppKeyInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		reauth.require(request);
		superuser(actor);
		String name = in.name() == null ? "" : in.name().strip();
		if (name.isEmpty() || name.codePointCount(0, name.length()) > 60) {
			throw new FieldErrors(Map.of("name", NAME_ERROR));
		}
		String ip = ClientIp.of(request);
		AppKeys.IssuedAppKey issued = tx.execute(status -> {
			AppKeys.IssuedAppKey k = keys.issue(name, actor.id());
			operationLog.recordInTx(actor, Action.API_KEY_CREATE, k.id().toString(), name, ip);
			return k;
		});
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(issued);
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@PostMapping("/api/admin/app-api/keys/{id}/revoke")
	@ApiResponse(responseCode = "204", description = "폐기했다 — 그 키의 앱 요청은 곧바로 401. 작업 로그 api.key_revoke(이름)", content = @Content)
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·재인증 필요·최고 관리자 아님·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 키·이미 폐기한 키", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> revokeAppKey(@PathVariable UUID id, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		reauth.require(request);
		superuser(actor);
		String ip = ClientIp.of(request);
		tx.executeWithoutResult(status -> {
			String name = jdbc.sql("UPDATE api_keys SET revoked_at = now() WHERE id = ? AND revoked_at IS NULL RETURNING name")
				.param(id)
				.query(String.class)
				.optional()
				.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NO_KEY));
			operationLog.recordInTx(actor, Action.API_KEY_REVOKE, id.toString(), name, ip);
		});
		return ResponseEntity.noContent().build();
	}

	private static void superuser(Actor actor) {
		if (!actor.superuser()) {
			throw new Refused(HttpStatus.FORBIDDEN, SUPERUSER_ONLY);
		}
	}
}
