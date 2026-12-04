package dev.ondolithj.admin;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.ThemeSpec;
import dev.ondolithj.shared.Themes;
import dev.ondolithj.shared.Themes.ThemeRow;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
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
 * A-202 테마 목록·활성 교체(1-D 스펙 5.2). 기록기를 부르므로 @Transactional 을 달지 않는다 — 쓰기는 TransactionTemplate 안, 기록은
 * 커밋 뒤. 작업 로그에는 키만 남기고 요약은 비운다(값·색을 남기지 않는다). 재인증 대상이 아니다(D15:544 켜기는 되돌릴 수 있다).
 */
@RestController
class ThemesController {

	private static final String PROBLEM = "application/problem+json";

	static final String NOT_FOUND = "테마를 찾을 수 없습니다";

	private static final String UNUSABLE = "사용할 수 없는 테마입니다";

	// 값이 실제로 바뀌었을 때만 행을 돌려준다 — 문장 하나라 동시 요청에도 기록 수가 맞다
	private static final String UPSERT = """
			INSERT INTO settings (key, value) VALUES ('theme.active', ?)
			ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_at = now()
			WHERE settings.value IS DISTINCT FROM EXCLUDED.value
			RETURNING key
			""";

	/** 고정 레코드 — 다른 칸은 읽지 않는다(D86 2.5). */
	record ActivateInput(String key) {
	}

	record ThemeList(List<ThemeRow> items, String activeKey, String effectiveKey, boolean devBuild) {
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final OperationLog operationLog;

	private final Themes themes;

	ThemesController(JdbcClient jdbc, TransactionTemplate tx, OperationLog operationLog, Themes themes) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.operationLog = operationLog;
		this.themes = themes;
	}

	@AdminPermission(Permission.THEME_VIEW)
	@GetMapping("/api/admin/themes")
	@ApiResponse(responseCode = "200", description = "내장 둘 먼저, 사용자 정의는 키 순. state 는 ok·invalid(선언이 깨짐)·requires(코어보다 높은 요구). active_key 와 effective_key 가 다르면 선택됐지만 대체된 것. dev_build 면 requires 를 비교하지 않는다")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "theme.view 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ThemeList listThemes() {
		List<ThemeRow> items = themes.list();
		String active = jdbc.sql("SELECT value FROM settings WHERE key = 'theme.active'")
			.query(String.class)
			.optional()
			.orElse(Themes.DEFAULT.key());
		return new ThemeList(items, active, themes.effective(active).key(), themes.devBuild());
	}

	@AdminPermission(Permission.THEME_ACTIVATE)
	@PostMapping("/api/admin/themes/active")
	@ApiResponse(responseCode = "204", description = "켬(같은 값이어도). 값이 바뀔 때만 작업 로그를 남긴다", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "theme.activate 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 테마·형식이 틀린 키", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "선언이 깨졌거나 코어보다 높은 요구라 켤 수 없음. errors.key", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> activateTheme(@RequestBody ActivateInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		String key = in.key();
		if (!ThemeSpec.validKey(key)) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		boolean changed = Boolean.TRUE.equals(tx.execute(status -> {
			lock();
			// 잠금 아래에서 읽는다 — 읽은 뒤 삭제가 커밋돼 없는 키가 활성이 되는 경쟁을 막는다(스펙 5.2)
			String state = themes.state(key);
			if (state == null) {
				throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
			}
			if (!state.equals(Themes.OK)) {
				throw new FieldErrors(Map.of("key", UNUSABLE));
			}
			return jdbc.sql(UPSERT).param(key).query(String.class).optional().isPresent();
		}));
		if (changed) {
			operationLog.record(actor, Action.THEME_ACTIVATE, key, "", ClientIp.of(request));
		}
		return ResponseEntity.noContent().build();
	}

	/** 트랜잭션이 끝날 때 풀리는 전역 잠금. 쓰기 트랜잭션의 첫 문장이다. */
	private void lock() {
		jdbc.sql("SELECT pg_advisory_xact_lock(?)").param(Themes.THEME_LOCK).query().singleRow();
	}
}
