package dev.ondolithj.admin;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.RequiresPermission;
import dev.ondolithj.auth.ThemeScreenScope;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.CustomFields;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.ThemeSpec;
import dev.ondolithj.shared.Themes;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * A-212 테마 화면 값 읽기·저장(6-J1, U12 (가)+(다) 설정형만). 화면은 활성 테마의 선언이 정하고, 값은 (테마 키, 화면 키)마다 JSONB 하나다.
 * 판정 차례: 키 꼴 404 → 권한(최고 관리자 ∨ 전역 부여 ∨ 켜진 테마의 그 화면 부여) 403 → (저장만) 폼이 연 테마 422·409 → 선언에 없음 404 — 권한을 먼저 보아
 * 범위 밖 화면이 있는지 새지 않는다. 화면 범위 부여는 (테마 키, 화면 키)다(6-J3) — 다른 테마로 바꾸면 남되 효력이 없다.
 * 저장은 보낸 칸만 바꾸고(빈 글자는 그 칸을 지운다) 선언에 없는 저장값은 남긴다(원문 D41 지배 원칙 2). 읽기는 저장값을 지금 선언으로 다시 검사한다 —
 * 칸 종류가 바뀌어 맞지 않는 옛 값이 새지 않게. 일상 편집이라 재인증하지 않는다(원문 D15 5.3-1 표에 없다). 기록에는 테마 키와 칸 이름만 남긴다.
 * 값은 글자로만 다룬다 — 공개로 내는 것은 ops/ThemeValuesController(6-J2)다.
 */
@RestController
class ThemeScreensController {

	private static final String PROBLEM = "application/problem+json";

	private static final String NOT_FOUND = "찾을 수 없습니다";

	private static final String DENIED = "권한이 없습니다";

	private static final Map<String, String> BAD = Map.of("text", "500자 이하의 한 줄 글자만 받습니다", "textarea", "5,000자 이하의 글자만 받습니다",
			"url", "http·https 주소나 / 로 시작하는 사이트 안 경로만 받습니다", "image", SeoController.BAD_IMAGE);

	// 켜진 테마의 그 화면으로 좁힌 부여. 모두가 갖는 역할(anonymous·member)의 부여는 방문자 권한만 센다(R9, ActorQuery 와 같다) — 이 권한은 방문자 권한이 아니다
	private static final String SCOPED = """
			SELECT EXISTS (SELECT 1 FROM role_permissions rp JOIN roles r ON r.id = rp.role_id
			    JOIN permissions p ON p.id = rp.permission_id
			    WHERE p.key = 'theme.edit_content' AND rp.theme_key = ? AND rp.theme_screen = ? AND r.key NOT IN ('anonymous', 'member')
			      AND r.id IN (SELECT ur.role_id FROM user_roles ur WHERE ur.user_id = ?))""";

	// 보낸 칸을 덮고 지운 칸을 뺀다 — 문장 하나라 동시 저장이 서로의 칸을 지우지 않는다
	private static final String SAVE = """
			INSERT INTO theme_screen_values (theme_key, screen_key, data) VALUES (?, ?, ?::jsonb)
			ON CONFLICT (theme_key, screen_key) DO UPDATE
			SET data = (theme_screen_values.data || EXCLUDED.data) - ?::text[], updated_at = now()
			""";

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	/** 사이드바 항목 하나(6-J2). 칸·값은 화면을 열 때 GET /{key} 가 준다. */
	record ThemeScreenItem(String key, String title) {
	}

	record ThemeScreenList(List<ThemeScreenItem> screens) {
	}

	/** 화면 하나. fields 는 선언 차례, values 는 값이 있는 칸만(칸 키 → 글자). 사진은 media id 다. */
	record ScreenView(String themeKey, String key, String title, List<ThemeSpec.Field> fields, Map<String, String> values) {
	}

	/** 고정 레코드 — 다른 칸은 읽지 않는다(D86 2.5). */
	record ScreenInput(@Schema(description = "폼을 연 때의 테마 키(GET 의 theme_key). 지금 켜진 테마와 다르면 409, 없으면 422") String themeKey,
			@Schema(implementation = Map.class, description = "칸 키 → 글자. 보낸 칸만 바뀌고 빈 글자는 그 칸을 지운다") JsonNode values) {
	}

	private record Found(String theme, ThemeSpec.Screen screen) {
	}

	private final JdbcClient jdbc;

	private final Themes themes;

	private final OperationLog operationLog;

	ThemeScreensController(JdbcClient jdbc, Themes themes, OperationLog operationLog) {
		this.jdbc = jdbc;
		this.themes = themes;
		this.operationLog = operationLog;
	}

	/**
	 * 요청자가 고칠 수 있는 화면(6-J2 사이드바). 판정은 GET·POST 와 같은 allowed 다 — /api/me 의 can 은 범위 부여만 있어도 참이라(J1 검토 M-6)
	 * 사이드바가 그것으로 「모든 화면」을 그리지 않게 화면마다 판정해 돌려준다. 범위 부여는 켜진 테마의 것만 센다(6-J3).
	 */
	@RequiresPermission(Permission.ADMIN_ACCESS)
	@ThemeScreenScope
	@GetMapping("/api/admin/theme-screens")
	@ApiResponse(responseCode = "200", description = "활성 테마가 선언한 화면 가운데 요청자가 고칠 수 있는 것(최고 관리자·전역 부여면 모두, 화면 범위 부여면 그 화면), 선언 차례. 없으면 빈 목록")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "admin.access 가 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ThemeScreenList listThemeScreens(@AuthenticationPrincipal Actor actor) {
		Themes.Active active = themes.active();
		return new ThemeScreenList(active.screens().stream().filter(s -> allowed(active.key(), s.key(), actor))
			.map(s -> new ThemeScreenItem(s.key(), s.title())).toList());
	}

	@RequiresPermission(Permission.ADMIN_ACCESS)
	@ThemeScreenScope
	@GetMapping("/api/admin/theme-screens/{key}")
	@ApiResponse(responseCode = "200", description = "활성 테마가 선언한 화면과 저장값. 지금 선언과 맞지 않는 저장값·선언에 없는 칸은 내지 않는다")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "admin.access 가 없음·theme.edit_content 가 전역으로도 이 화면으로도 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "키 꼴이 틀림·활성 테마가 선언하지 않은 화면(내장 테마·깨진 선언 포함)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ScreenView getThemeScreen(@PathVariable String key, @AuthenticationPrincipal Actor actor) {
		Found s = declared(permitted(key, actor), key);
		JsonNode stored = MAPPER.readTree(jdbc.sql("SELECT data::text FROM theme_screen_values WHERE theme_key = ? AND screen_key = ?")
			.params(s.theme(), key).query(String.class).optional().orElse("{}"));
		Map<String, String> values = new LinkedHashMap<>();
		for (ThemeSpec.Field f : s.screen().fields()) {
			String v = ThemeSpec.value(f.type(), stored.get(f.key()));
			if (v != null && !v.isEmpty()) {
				values.put(f.key(), v);
			}
		}
		return new ScreenView(s.theme(), key, s.screen().title(), s.screen().fields(), values);
	}

	@RequiresPermission(Permission.ADMIN_ACCESS)
	@ThemeScreenScope
	@PostMapping("/api/admin/theme-screens/{key}")
	@ApiResponse(responseCode = "204", description = "저장함. 작업 로그에는 테마 키와 보낸 칸 이름만 남긴다(값은 남기지 않는다)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "admin.access 가 없음·theme.edit_content 가 전역으로도 이 화면으로도 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "키 꼴이 틀림·활성 테마가 선언하지 않은 화면", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "폼을 연 테마(theme_key)가 지금 켜진 테마가 아님 — 저장하지 않는다. 다시 읽어야 한다", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "errors.theme_key(없음)·errors.values(객체가 아님·선언에 없는 칸 — 칸 이름을 되비추지 않는다)·errors[\"values.<칸 키>\"](글 500자·긴 글 5,000자·제어 문자·링크 꼴·올린 사진이 아님·글자가 아님)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> saveThemeScreen(@PathVariable String key, @RequestBody ScreenInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		Themes.Active active = permitted(key, actor);
		// 폼을 연 뒤 테마가 바뀌었으면 같은 화면·칸 키라도 새 테마에 쓰지 않는다(J2 검토 I-1 의 서버 쪽). 새 테마가 그 화면을 선언하지 않아도 409 다
		if (in.themeKey() == null) {
			throw new FieldErrors(Map.of("theme_key", "필수입니다"));
		}
		if (!in.themeKey().equals(active.key())) {
			throw new Refused(HttpStatus.CONFLICT, "테마가 바뀌었습니다. 새로 고침해 주세요");
		}
		Found s = declared(active, key);
		JsonNode input = in.values();
		if (input == null || !input.isObject()) {
			throw new FieldErrors(Map.of("values", "칸 키와 글자의 객체여야 합니다"));
		}
		Map<String, String> errors = new LinkedHashMap<>();
		ObjectNode set = MAPPER.createObjectNode();
		List<String> cleared = new ArrayList<>();
		List<String> sent = new ArrayList<>();
		if (!s.screen().fields().stream().map(ThemeSpec.Field::key).toList().containsAll(input.propertyNames())) {
			errors.put("values", "선언에 없는 칸입니다");
		}
		for (ThemeSpec.Field f : s.screen().fields()) {
			if (!input.has(f.key())) {
				continue;
			}
			String v = ThemeSpec.value(f.type(), input.get(f.key()));
			if (v != null && !v.isEmpty() && f.type().equals("image") && !jdbc.sql("SELECT EXISTS (SELECT 1 FROM media WHERE id = ?)")
				.param(UUID.fromString(v)).query(Boolean.class).single()) {
				v = null;
			}
			if (v == null) {
				errors.put("values." + f.key(), BAD.get(f.type()));
			}
			else if (v.isEmpty()) {
				cleared.add(f.key());
			}
			else {
				set.put(f.key(), v);
			}
			sent.add(f.key());
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		if (sent.isEmpty()) {
			return ResponseEntity.noContent().build();
		}
		// 원소마다 따옴표 — 따옴표 없는 null 은 배열 글자에서 SQL NULL 이라 그 칸이 지워지지 않는다(검토 I-2). 키에 따옴표·역슬래시는 없다(키 규칙)
		String drop = cleared.stream().map(k -> '"' + k + '"').collect(Collectors.joining(",", "{", "}"));
		jdbc.sql(SAVE).params(s.theme(), key, set.toString(), drop).update();
		operationLog.record(actor, Action.THEME_EDIT_CONTENT, key, s.theme() + ": " + String.join(",", sent), ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}

	/** 키 꼴 404 → 권한 403. 켜진 테마를 한 번 읽어 판정·비교·저장이 같은 값을 쓴다. */
	private Themes.Active permitted(String key, Actor actor) {
		if (!CustomFields.KEY.matcher(key).matches()) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		Themes.Active active = themes.active();
		if (!allowed(active.key(), key, actor)) {
			throw new Refused(HttpStatus.FORBIDDEN, DENIED);
		}
		return active;
	}

	/** 켜진 테마가 선언한 화면, 없으면 404. */
	private static Found declared(Themes.Active active, String key) {
		ThemeSpec.Screen screen = active.screens().stream().filter(x -> x.key().equals(key)).findFirst()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
		return new Found(active.key(), screen);
	}

	/** 최고 관리자 ∨ 전역 부여 ∨ 켜진 테마(theme)의 그 화면 부여(원문 D41 4절 CanOnScreen, 6-J3 테마 키). 목록·읽기·저장이 함께 쓴다. */
	private boolean allowed(String theme, String key, Actor actor) {
		return actor.covers(EnumSet.of(Permission.THEME_EDIT_CONTENT))
				|| jdbc.sql(SCOPED).params(theme, key, actor.id()).query(Boolean.class).single();
	}
}
