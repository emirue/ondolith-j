package dev.ondolithj.admin;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.Reauth;
import dev.ondolithj.ops.SiteController.SiteTheme;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.ThemeSpec;
import dev.ondolithj.shared.Themes;
import dev.ondolithj.shared.Themes.Detail;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * A-202 테마 목록·활성 교체와 A-203 올리기·지우기·상세(1-D 스펙 5.2). 기록기를 부르므로 @Transactional 을 달지 않는다 — 쓰기는
 * TransactionTemplate 안, 기록은 커밋 뒤. 작업 로그에는 키만 남기고 요약은 비운다(값·색을 남기지 않는다). 올리기만 재인증 대상이다
 * (D15 5.3-1). 켜기는 되돌릴 수 있고(D15:544) 지우기는 다시 올릴 수 있다. 쓰기 셋은 모두 같은 THEME_LOCK 아래에서 읽고 쓴다.
 */
@RestController
class ThemesController {

	private static final String PROBLEM = "application/problem+json";

	static final String NOT_FOUND = "테마를 찾을 수 없습니다";

	private static final String UNUSABLE = "사용할 수 없는 테마입니다";

	private static final String BUILTIN = "내장 테마는 덮어쓸 수 없습니다";

	private static final String IN_USE_UPLOAD = "사용 중인 테마는 덮어쓸 수 없습니다";

	private static final String IN_USE_DELETE = "사용 중인 테마는 지울 수 없습니다";

	private static final String LIMIT = "테마는 20개까지 둘 수 있습니다";

	// ponytail: 사용자 정의 테마 20개(1-D 스펙 5.2) — 모자라다는 보고가 생기면 값을 올린다. 설정으로 빼지 않는다
	static final int MAX_THEMES = 20;

	// 선언은 서버가 정규화한 값(toJson)이다. 같은 키면 덮어쓴다(활성이 아닐 때만 — 호출부가 잠금 아래에서 본다)
	private static final String UPSERT_THEME = """
			INSERT INTO themes (key, definition) VALUES (?, ?::jsonb)
			ON CONFLICT (key) DO UPDATE SET definition = EXCLUDED.definition, updated_at = now()
			""";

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

	record Uploaded(String key) {
	}

	record ThemeDetail(String key, String name, String state, @Schema(nullable = true) SiteTheme theme) {
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final OperationLog operationLog;

	private final Themes themes;

	private final Reauth reauth;

	ThemesController(JdbcClient jdbc, TransactionTemplate tx, OperationLog operationLog, Themes themes, Reauth reauth) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.operationLog = operationLog;
		this.themes = themes;
		this.reauth = reauth;
	}

	/** 활성 키. 설정 행이 없으면 내장 기본. */
	private String active() {
		return jdbc.sql("SELECT value FROM settings WHERE key = 'theme.active'")
			.query(String.class)
			.optional()
			.orElse(Themes.DEFAULT.key());
	}

	@AdminPermission(Permission.THEME_VIEW)
	@GetMapping("/api/admin/themes")
	@ApiResponse(responseCode = "200", description = "내장 둘 먼저, 사용자 정의는 키 순. state 는 ok·invalid(선언이 깨짐)·requires(코어보다 높은 요구). active_key 와 effective_key 가 다르면 선택됐지만 대체된 것. dev_build 면 requires 를 비교하지 않는다")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "theme.view 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ThemeList listThemes() {
		List<ThemeRow> items = themes.list();
		String active = active();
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

	@AdminPermission(Permission.THEME_VIEW)
	@GetMapping("/api/admin/themes/{key}")
	@ApiResponse(responseCode = "200", description = "해결된 테마 하나(미리보기용). 선언이 깨졌으면 422 가 아니라 200 이고 state=invalid, theme=null. requires 면 theme 을 준다")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "theme.view 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 테마·형식이 틀린 키", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ThemeDetail getTheme(@PathVariable String key) {
		if (!ThemeSpec.validKey(key)) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		Detail d = themes.detail(key).orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
		return new ThemeDetail(d.key(), d.name(), d.state(), d.theme() == null ? null : SiteTheme.of(d.theme()));
	}

	@AdminPermission(Permission.THEME_UPLOAD)
	@PostMapping("/api/admin/themes")
	@ApiResponse(responseCode = "201", description = "저장함(정규화한 선언). 올린 즉시 켜지 않는다. 같은 키가 비활성이면 덮어쓴다")
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "theme.upload 권한 없음·CSRF 토큰 없음·재인증 창이 닫힘(type 이 재인증 전용)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "내장 키이거나 같은 키가 활성임", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "413", description = "본문이 1 MiB 를 넘음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "선언 오류는 errors{경로: 문구}(예 colors.primary·layout.header·format). 새 키로 21번째는 errors.key", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Uploaded> uploadTheme(
			@RequestBody @Schema(type = "object", additionalProperties = Schema.AdditionalPropertiesValue.TRUE, description = "테마 선언 v1 — 칸은 1-D 스펙 3절") JsonNode in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		reauth.require(request);
		// 오류는 잠금보다 앞에서 낸다. 저장하는 것은 받은 JSON 이 아니라 정규화한 선언이다
		ThemeSpec.Declaration declaration = switch (ThemeSpec.parse(in, true)) {
			case ThemeSpec.Err err -> throw new FieldErrors(err.errors());
			case ThemeSpec.Ok ok -> ok.declaration();
		};
		String key = declaration.resolved().key();
		String definition = ThemeSpec.toJson(declaration);
		tx.executeWithoutResult(status -> {
			lock();
			if (Themes.BUILTIN_KEYS.contains(key)) {
				throw new Refused(HttpStatus.CONFLICT, BUILTIN);
			}
			if (key.equals(active())) {
				throw new Refused(HttpStatus.CONFLICT, IN_USE_UPLOAD);
			}
			// 잠금 아래에서 코드로 센다 — 한 문장 INSERT … WHERE count < 20 은 덮어쓰기까지 0행으로 막는다
			List<String> keys = jdbc.sql("SELECT key FROM themes").query(String.class).list();
			if (!keys.contains(key) && keys.size() >= MAX_THEMES) {
				throw new FieldErrors(Map.of("key", LIMIT));
			}
			jdbc.sql(UPSERT_THEME).params(key, definition).update();
		});
		operationLog.record(actor, Action.THEME_UPLOAD, key, "", ClientIp.of(request));
		return ResponseEntity.status(HttpStatus.CREATED).body(new Uploaded(key));
	}

	@AdminPermission(Permission.THEME_UPLOAD)
	@PostMapping("/api/admin/themes/{key}/delete")
	@ApiResponse(responseCode = "204", description = "지움(다시 올릴 수 있다). 그 테마 키의 화면 범위 부여(theme.edit_content)도 지운다 — 테마 화면 값은 남긴다", content = @Content)
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "theme.upload 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "내장·없는 테마·형식이 틀린 키", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "활성 테마는 지울 수 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> deleteTheme(@PathVariable String key, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		if (!ThemeSpec.validKey(key) || Themes.BUILTIN_KEYS.contains(key)) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		tx.executeWithoutResult(status -> {
			lock();
			boolean exists = jdbc.sql("SELECT EXISTS (SELECT 1 FROM themes WHERE key = ?)").param(key).query(Boolean.class).single();
			if (!exists) {
				throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
			}
			if (key.equals(active())) {
				throw new Refused(HttpStatus.CONFLICT, IN_USE_DELETE);
			}
			jdbc.sql("DELETE FROM themes WHERE key = ?").param(key).update();
			// 그 테마의 화면 범위 부여도 지운다 — 같은 키로 다른 내용을 올려 켜면 옛 부여가 되살아난다(6-J3 독립 검토 I-1). 저장값은 남긴다(J1).
			// 덮어쓰기 올리기는 테마 갱신이라 부여를 남긴다. 게시판 삭제(ON DELETE CASCADE)처럼 지운 수는 기록하지 않는다
			jdbc.sql("DELETE FROM role_permissions WHERE theme_key = ?").param(key).update();
		});
		operationLog.record(actor, Action.THEME_DELETE, key, "", ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}

	/** 트랜잭션이 끝날 때 풀리는 전역 잠금. 쓰기 트랜잭션의 첫 문장이다. */
	private void lock() {
		jdbc.sql("SELECT pg_advisory_xact_lock(?)").param(Themes.THEME_LOCK).query().singleRow();
	}
}
