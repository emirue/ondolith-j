package dev.ondolithj.admin;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.ActorQuery;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.Reauth;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.CustomFields;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.ThemeSpec;
import dev.ondolithj.shared.Themes;
import dev.ondolithj.site.SitePermission;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntSupplier;
import org.springframework.dao.DataIntegrityViolationException;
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
import tools.jackson.databind.json.JsonMapper;

/**
 * A-403 역할 목록, A-404 역할 권한 부여·빼기, A-405 사용자 역할 부여·빼기(1-B2 스펙 6절). 기록기를 부르므로 @Transactional 을 달지
 * 않는다. 부여·빼기 넷은 재인증 대상이라 본문 첫 줄이 reauth.require 이고 @Valid 를 쓰지 않는다(칸 검사는 본문에서).
 * 작업 로그 summary 에는 enum 의 권한 키와 DB 에서 읽은 역할 키·게시판 id 만 넣는다 — 요청 본문 문자열은 넣지 않는다(스펙 8절).
 */
@RestController
class RolesController {

	private static final String PROBLEM = "application/problem+json";

	private static final String NOT_FOUND = "찾을 수 없습니다";

	private static final String REQUIRED = "필수입니다";

	/** 모두가 갖는 역할. 방문자 권한만 효력이 있다(D15 R9). */
	private static final Set<String> EVERYONE = Set.of("anonymous", "member");

	// 역할+부여 집계 하나. 행 수와 관계없이 문장 하나다. perms 는 R2 의 「역할이 주는 권한」 — 범위 행도 키로 센다(BQ13).
	// grants 는 A-403 표시 — (키, 게시판, 테마 키, 테마 화면), 키 → 전역 먼저 → 게시판 이름 → 테마 → 화면 순. 부여 없는 역할에서 NULL 이 되지 않게 COALESCE(P2A-9)
	private static final String ROLES = """
			SELECT r.id, r.key, r.name, r.description, r.is_builtin, r.is_assignable, %s AS superuser,
			       array_remove(array_agg(p.key ORDER BY p.key), NULL) AS perms,
			       COALESCE(json_agg(json_build_object('key', p.key, 'board_id', rp.board_id, 'board_name', b.name, 'theme_key', rp.theme_key,
			           'theme_screen', rp.theme_screen)
			           ORDER BY p.key, b.name NULLS FIRST, rp.board_id, rp.theme_key NULLS FIRST, rp.theme_screen NULLS FIRST)
			           FILTER (WHERE p.key IS NOT NULL), '[]') AS grants
			FROM roles r
			LEFT JOIN role_permissions rp ON rp.role_id = r.id
			LEFT JOIN permissions p ON p.id = rp.permission_id
			LEFT JOIN boards b ON b.id = rp.board_id
			%s
			GROUP BY r.id
			ORDER BY r.key""";

	private static final String LIST = ROLES.formatted(ActorQuery.SUPERUSER_ROLE, "");

	private static final String ONE = ROLES.formatted(ActorQuery.SUPERUSER_ROLE, "WHERE r.id = ?");

	/**
	 * boardId·boardName·themeKey·themeScreen 이 모두 null 이면 전역 부여다. (themeKey, themeScreen) 은 테마 화면 하나로 좁힌 theme.edit_content 이고
	 * 늘 함께 있다(6-J1·6-J3). 켜진 테마가 아닌 테마의 부여는 남되 효력이 없다 — effective 는 R9 만 말한다.
	 */
	record Grant(String key, @Schema(nullable = true) UUID boardId, @Schema(nullable = true) String boardName,
			@Schema(nullable = true) String themeKey, @Schema(nullable = true) String themeScreen, boolean effective) {
	}

	/** A-404 게시판 고르기용. 이름은 유일하지 않아 주소(slug)로 가른다. */
	record BoardRef(UUID id, String name, String slug) {
	}

	/** visitorOnly: 모두가 갖는 역할(EVERYONE) — 방문자 권한만 줄 수 있다(R9). */
	record RoleView(UUID id, String key, String name, String description, boolean isBuiltin, boolean isSuperuser,
			boolean isAssignable, boolean visitorOnly, List<Grant> permissions) {
	}

	/** scoped: 게시판 범위로 줄 수 있는 권한(A-404 가 게시판 고르기를 보일지). */
	record PermissionView(String key, String description, boolean visitor, boolean scoped) {
	}

	/** A-404 화면 고르기용(6-J3): 켜진 테마의 키와 그 테마가 선언한 화면(선언 차례). 화면이 없는 테마면 빈 목록. */
	record ActiveTheme(String key, List<ThemeScreensController.ThemeScreenItem> screens) {
	}

	record RolesView(List<RoleView> roles, List<PermissionView> permissions, List<BoardRef> boards, ActiveTheme theme) {
	}

	/**
	 * boardId·themeKey·themeScreen 이 null 이거나 없으면 전역 부여다. (themeKey, themeScreen) 은 theme.edit_content 를 켜진 테마가 선언한 화면 하나로
	 * 좁힌다 — 부여는 themeKey 가 지금 켜진 테마여야 하고, 빼기는 그 짝의 행만 지운다(6-J1·6-J3).
	 */
	record PermissionRequest(String permission, UUID boardId, String themeKey, String themeScreen) {
	}

	record RoleRequest(UUID roleId) {
	}

	/** DB 에서 읽은 역할 한 행. superuser 는 ActorQuery 의 술어 값이다(anonymous·member 의 표시는 false). */
	private record Role(UUID id, String key, String name, String description, boolean builtin, boolean assignable,
			boolean superuser, List<String> perms, String grants) {
	}

	/** ROLES 의 grants 한 칸(JSON). */
	private record GrantRow(String key, UUID boardId, String boardName, String themeKey, String themeScreen) {
	}

	/**
	 * 검사를 지난 A-404 요청. boardId 는 DB 에서 읽은 값이거나 null(전역 부여, 또는 빼기 — 빼기는 게시판을 읽지 않는다)이다. themeKey·themeScreen 은
	 * 켜진 테마의 키와 그 선언에서 찾은 키이거나(부여) DB 에서 돌려받은 값이다(빼기).
	 */
	private record Asked(String key, UUID boardId, String themeKey, String themeScreen) {

		/** 작업 로그 summary: 키, 범위면 게시판 id 또는 테마·화면 키를 붙인다. */
		String summary() {
			return key + (boardId == null ? "" : " board=" + boardId)
					+ (themeScreen == null ? "" : " theme=" + themeKey + " screen=" + themeScreen);
		}
	}

	private final JdbcClient jdbc;

	private final OperationLog operationLog;

	private final Reauth reauth;

	private final LastAdmin lastAdmin;

	private final JsonMapper json;

	private final Themes themes;

	RolesController(JdbcClient jdbc, OperationLog operationLog, Reauth reauth, LastAdmin lastAdmin, JsonMapper json, Themes themes) {
		this.jdbc = jdbc;
		this.operationLog = operationLog;
		this.reauth = reauth;
		this.lastAdmin = lastAdmin;
		this.json = json;
		this.themes = themes;
	}

	/**
	 * 역할이 주는 권한. superuser 역할은 role_permissions 행이 없어도 코드의 권한 전부다 — 빈 집합으로 보면 R2 를 지나간다.
	 * 코드에 없는 키는 버리지 않고 던진다(버리면 필요한 집합이 줄어 열린 쪽으로 실패한다. 기동 점검이 막으므로 나지 않는다).
	 * 사이트 키(site.*)는 여기서 세지 않는다 — R2 가 Actor.coversSite 로 따로 센다(사이트 확장 스펙 PR2).
	 */
	static Set<Permission> permissionsOf(boolean superuserRole, Collection<String> keys) {
		if (superuserRole) {
			return EnumSet.allOf(Permission.class);
		}
		Set<Permission> out = EnumSet.noneOf(Permission.class);
		for (String k : keys) {
			if (SitePermission.KEY.matcher(k).matches()) {
				continue;
			}
			out.add(Permission.ofKey(k).orElseThrow(() -> new IllegalStateException("코드에 없는 권한 키")));
		}
		return out;
	}

	@AdminPermission(Permission.ROLE_VIEW)
	@GetMapping("/api/admin/roles")
	@ApiResponse(responseCode = "200", description = "역할(키 순)과 A-404 가 고를 권한·게시판·켜진 테마의 화면 목록. 부여는 (키, 게시판, 테마 화면) 한 줄씩(전역 먼저). superuser 역할은 permissions 가 비어 있다")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "role.view 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	RolesView list() {
		Themes.Active active = themes.active();
		List<RoleView> roles = jdbc.sql(LIST).query((rs, n) -> role(rs)).list().stream().map(r -> new RoleView(r.id(),
				r.key(), r.name(), r.description(), r.builtin(), r.superuser(), r.assignable(), EVERYONE.contains(r.key()),
				r.superuser() ? List.of() : Arrays.stream(json.readValue(r.grants(), GrantRow[].class))
					.map(g -> new Grant(g.key(), g.boardId(), g.boardName(), g.themeKey(), g.themeScreen(), effective(r.key(), g.key())))
					.toList()))
			.toList();
		List<PermissionView> perms = jdbc.sql("SELECT key, description FROM permissions ORDER BY key").query((rs, n) -> {
			Optional<Permission> p = Permission.ofKey(rs.getString("key"));
			return new PermissionView(rs.getString("key"), rs.getString("description"),
					p.map(Permission::visitor).orElse(false), p.map(Permission::scoped).orElse(false));
		}).list();
		List<BoardRef> boards = jdbc.sql("SELECT id, name, slug FROM boards ORDER BY name, id").query(BoardRef.class).list();
		return new RolesView(roles, perms, boards, new ActiveTheme(active.key(),
				active.screens().stream().map(s -> new ThemeScreensController.ThemeScreenItem(s.key(), s.title())).toList()));
	}

	/** anonymous·member 의 방문자 권한 밖 부여는 효력이 없다(R9, ActorQuery 와 같은 규칙). */
	private static boolean effective(String roleKey, String permKey) {
		return !EVERYONE.contains(roleKey) || Permission.ofKey(permKey).map(Permission::visitor).orElse(false);
	}

	@AdminPermission(Permission.ROLE_MANAGE)
	@PostMapping("/api/admin/roles/{id}/permissions")
	@ApiResponse(responseCode = "204", description = "부여함(이미 있어도)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "권한 없음·재인증 필요·superuser 역할(R5)·보유하지 않은 권한(R4)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 역할·검사 뒤 부여 중 지워진 게시판·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "칸이 비었음·모르는 권한·모두가 갖는 역할에 방문자 권한 밖(R9). errors.permission. 없는 게시판·게시판 범위로 줄 수 없는 권한. errors.board_id. 테마 화면 범위가 theme.edit_content 가 아님·게시판과 함께·활성 테마가 선언하지 않은 화면. errors.theme_screen. 테마 키가 없거나 지금 켜진 테마가 아님. errors.theme_key", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> grantPermission(@PathVariable UUID id, @RequestBody PermissionRequest req,
			@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		reauth.require(request);
		Asked a = permission(id, req, actor, Action.ROLE_GRANT_PERMISSION, request);
		// 유일성이 NULLS NOT DISTINCT 라 전역 중복도 막는다
		try {
			jdbc.sql("INSERT INTO role_permissions (role_id, permission_id, board_id, theme_key, theme_screen) SELECT ?, id, ?::uuid, ?::text, ?::text "
					+ "FROM permissions WHERE key = ? ON CONFLICT DO NOTHING")
				.params(id, a.boardId(), a.themeKey(), a.themeScreen(), a.key())
				.update();
		}
		catch (DataIntegrityViolationException e) {
			// 존재 확인 뒤 게시판이 지워졌다(FK 위반) — 없는 대상의 404, 남기지 않는다. 다른 무결성 오류는 500 그대로
			if (e.getMostSpecificCause() instanceof SQLException s && "23503".equals(s.getSQLState())) {
				throw new Refused(HttpStatus.NOT_FOUND, "없는 게시판입니다");
			}
			throw e;
		}
		operationLog.record(actor, Action.ROLE_GRANT_PERMISSION, id.toString(), a.summary(), ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.ROLE_MANAGE)
	@PostMapping("/api/admin/roles/{id}/permissions/revoke")
	@ApiResponse(responseCode = "204", description = "뺌", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "권한 없음·재인증 필요·superuser 역할(R5)·보유하지 않은 권한(R4)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 역할·그런 부여가 없음(없는 게시판 포함)·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "칸이 비었음·모르는 권한. errors.permission", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> revokePermission(@PathVariable UUID id, @RequestBody PermissionRequest req,
			@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		reauth.require(request);
		String key = permission(id, req, actor, Action.ROLE_REVOKE_PERMISSION, request).key();
		// 꼴이 틀린 테마·화면 키의 부여는 있을 수 없다 — DB 에 보내지 않는다(NUL 이 든 글자는 500 이었다, 6-J3 독립 검토 M-1)
		if ((req.themeKey() != null && !ThemeSpec.validKey(req.themeKey()))
				|| (req.themeScreen() != null && !CustomFields.KEY.matcher(req.themeScreen()).matches())) {
			throw new Refused(HttpStatus.NOT_FOUND, "그런 부여가 없습니다");
		}
		// 그 범위만 — 전역 빼기가 범위 행을, 범위 빼기가 전역 행이나 다른 테마의 같은 화면 행을 지우지 않는다. 켜진 테마는 보지 않는다(다른 테마의
		// 부여도 빼는 길이다). summary 의 게시판 id·테마·화면 키는 요청 값이 아니라 RETURNING
		String summary = jdbc.sql("DELETE FROM role_permissions WHERE role_id = ? "
				+ "AND permission_id = (SELECT id FROM permissions WHERE key = ?) AND board_id IS NOT DISTINCT FROM ?::uuid "
				+ "AND theme_key IS NOT DISTINCT FROM ?::text AND theme_screen IS NOT DISTINCT FROM ?::text RETURNING board_id, theme_key, theme_screen")
			.params(id, key, req.boardId(), req.themeKey(), req.themeScreen())
			.query((rs, n) -> new Asked(key, rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3)).summary()).optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, "그런 부여가 없습니다"));
		operationLog.record(actor, Action.ROLE_REVOKE_PERMISSION, id.toString(), summary, ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}

	/**
	 * A-404 순서(스펙 6절): 칸 없음 422 → 역할 없음 404(둘 다 남기지 않음) → 모르는 키 422 → R5 403 → (부여만) R9 422 → R4 403(넷은
	 * 남김). 모르는 키 거절 행에 그 키를 넣지 않는다 — 요청 본문 문자열이다. 그 뒤 부여만, boardId 가 있으면 없는 게시판 422 → 범위
	 * 불가 키 422(둘 다 남김, Phase 2 스펙 1.4). 빼기는 게시판을 보지 않는다 — 잘못 들어간 행·지운 게시판의 낡은 줄도 빼는 길이고, 없으면
	 * DELETE 0행 404 다(2-A1 최종 검토 Minor 1, R9 와 같은 방향). 요청의 UUID 는 남기지 않는다.
	 * 사이트 키(사이트 확장 스펙 PR2)는 권한 표에 있는 site.* 다 — 등록 여부는 보지 않는다(코드에서 빠진 키의 부여도 빼는 길이다. 등록되지 않은 키는
	 * superuser 만 덮는다). 방문자 권한도 범위 키도 아니다.
	 */
	private Asked permission(UUID id, PermissionRequest req, Actor actor, Action action, HttpServletRequest request) {
		if (req.permission() == null) {
			throw new FieldErrors(Map.of("permission", REQUIRED));
		}
		Role role = role(id);
		Permission p = Permission.ofKey(req.permission()).orElse(null);
		boolean site = p == null && SitePermission.KEY.matcher(req.permission()).matches()
				&& jdbc.sql("SELECT EXISTS (SELECT 1 FROM permissions WHERE key = ?)").param(req.permission()).query(Boolean.class).single();
		if (p == null && !site) {
			throw deny(actor, Action.ROLE_DENIED, id, action.key() + " unknown_permission", request,
					new FieldErrors(Map.of("permission", "알 수 없는 권한입니다")));
		}
		String key = req.permission();
		String tried = action.key() + " " + key;
		if (role.superuser()) {
			throw deny(actor, Action.ROLE_DENIED, id, tried + " r5", request,
					new Refused(HttpStatus.FORBIDDEN, "이 역할의 권한은 변경할 수 없습니다"));
		}
		// 빼기에는 걸지 않는다 — 잘못 들어간 것을 빼는 길이다(D13)
		if (action == Action.ROLE_GRANT_PERMISSION && EVERYONE.contains(role.key()) && (site || !p.visitor())) {
			throw deny(actor, Action.ROLE_DENIED, id, tried + " r9", request,
					new FieldErrors(Map.of("permission", "모두가 갖는 역할에는 방문자 권한만 줄 수 있습니다")));
		}
		if (site ? !actor.coversSite(Set.of(key)) : !actor.covers(EnumSet.of(p))) {
			throw deny(actor, Action.ROLE_DENIED, id, tried + " r4", request, new Refused(HttpStatus.FORBIDDEN,
					action == Action.ROLE_GRANT_PERMISSION ? "보유하지 않은 권한은 부여할 수 없습니다" : "보유하지 않은 권한은 뺄 수 없습니다"));
		}
		// 테마 화면 범위(6-J1·6-J3): theme.edit_content 에만, 게시판 범위와 함께는 안 되고, 테마 키는 지금 켜진 테마(다른 테마에서 고른 화면을 지금 테마에
		// 붙이지 않는다), 화면은 그 테마가 선언한 것만(원문 D41 4절). 넷 다 남긴다. 저장하는 키는 요청 값이 아니라 켜진 테마·선언에서 찾은 값이다
		if ((req.themeKey() != null || req.themeScreen() != null) && action == Action.ROLE_GRANT_PERMISSION) {
			if (p != Permission.THEME_EDIT_CONTENT) {
				throw deny(actor, Action.ROLE_DENIED, id, tried + " not_screen_scoped", request,
						new FieldErrors(Map.of("theme_screen", "테마 화면 범위로 줄 수 없는 권한입니다")));
			}
			if (req.boardId() != null) {
				throw deny(actor, Action.ROLE_DENIED, id, tried + " two_scopes", request,
						new FieldErrors(Map.of("theme_screen", "게시판 범위와 함께 줄 수 없습니다")));
			}
			Themes.Active active = themes.active();
			if (!active.key().equals(req.themeKey())) {
				throw deny(actor, Action.ROLE_DENIED, id, tried + " theme_not_active", request,
						new FieldErrors(Map.of("theme_key", "지금 켜진 테마의 키여야 합니다")));
			}
			String screen = active.screens().stream().map(ThemeSpec.Screen::key).filter(k -> k.equals(req.themeScreen()))
				.findFirst().orElseThrow(() -> deny(actor, Action.ROLE_DENIED, id, tried + " screen_missing", request,
						new FieldErrors(Map.of("theme_screen", "활성 테마가 선언한 화면이 아닙니다"))));
			return new Asked(key, null, active.key(), screen);
		}
		if (req.boardId() == null || action != Action.ROLE_GRANT_PERMISSION) {
			return new Asked(key, null, null, null);
		}
		UUID board = jdbc.sql("SELECT id FROM boards WHERE id = ?").param(req.boardId()).query(UUID.class).optional()
			.orElseThrow(() -> deny(actor, Action.ROLE_DENIED, id, tried + " board_missing", request,
					new FieldErrors(Map.of("board_id", "없는 게시판입니다"))));
		if (site || !p.scoped()) {
			throw deny(actor, Action.ROLE_DENIED, id, tried + " not_scoped", request,
					new FieldErrors(Map.of("board_id", "게시판 범위로 줄 수 없는 권한입니다")));
		}
		return new Asked(key, board, null, null);
	}

	@AdminPermission(Permission.ROLE_ASSIGN)
	@PostMapping("/api/admin/users/{id}/roles")
	@ApiResponse(responseCode = "204", description = "부여함(이미 있어도). 비활성 계정에도 준다", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·role_id 가 UUID 가 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "권한 없음·재인증 필요·자기 계정(R1)·superuser 역할(R3)·보유하지 않은 권한이 든 역할(R2)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 사용자·역할·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "칸이 비었음·줄 수 없는 역할. errors.role_id", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> grantRole(@PathVariable UUID id, @RequestBody RoleRequest req, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		reauth.require(request);
		Role role = target(id, req, actor, Action.USER_GRANT_ROLE, request);
		jdbc.sql("INSERT INTO user_roles (user_id, role_id) VALUES (?, ?) ON CONFLICT DO NOTHING").params(id, role.id())
			.update();
		operationLog.record(actor, Action.USER_GRANT_ROLE, id.toString(), role.key(), ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.ROLE_ASSIGN)
	@PostMapping("/api/admin/users/{id}/roles/revoke")
	@ApiResponse(responseCode = "204", description = "뺌", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·role_id 가 UUID 가 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "권한 없음·재인증 필요·자기 계정(R1)·superuser 역할(R3)·보유하지 않은 권한이 든 역할(R2)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 사용자·역할·그 역할을 갖고 있지 않음·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "마지막 활성 관리자의 superuser 역할", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "칸이 비었음. errors.role_id", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> revokeRole(@PathVariable UUID id, @RequestBody RoleRequest req, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		reauth.require(request);
		Role role = target(id, req, actor, Action.USER_REVOKE_ROLE, request);
		String notHeld = "그 사용자는 이 역할을 갖고 있지 않습니다";
		IntSupplier delete = () -> jdbc.sql("DELETE FROM user_roles WHERE user_id = ? AND role_id = ?")
			.params(id, role.id()).update();
		if (role.superuser()) {
			// 미리 「갖지 않음」을 읽지 않는다 — 잠금 아래 쓰기가 0행이면 GONE 이다(스펙 5절). 기록은 커밋·롤백 뒤
			switch (lastAdmin.run(id, delete)) {
				case REFUSED -> {
					operationLog.record(actor, Action.USER_DENIED, id.toString(),
							Action.USER_REVOKE_ROLE.key() + " " + role.key() + " last_admin", ClientIp.of(request));
					throw new Refused(HttpStatus.CONFLICT, "마지막 관리자의 역할은 회수할 수 없습니다");
				}
				case GONE -> throw new Refused(HttpStatus.NOT_FOUND, notHeld);
				// R3 을 지난 요청자는 superuser 라 닿지 않는다. 닿으면 성공으로 떨어지지 않고 500 으로 멈춘다(1-B2 최종 검토 M-1)
				case R6 -> throw new IllegalStateException("역할 빼기에서 R6 이 나왔다");
				case DONE -> {
				}
			}
		}
		else if (delete.getAsInt() == 0) {
			throw new Refused(HttpStatus.NOT_FOUND, notHeld);
		}
		operationLog.record(actor, Action.USER_REVOKE_ROLE, id.toString(), role.key(), ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}

	/**
	 * A-405 순서(스펙 6절): 칸 없음 422 → 사용자·역할 없음 404 → (부여만) 줄 수 없는 역할 422(셋 다 남기지 않음) → R1 → R3 → R2(셋은
	 * 남김). R3 은 R2 와 독립으로 먼저 본다. 대상이 비활성이어도 거부하지 않는다(Q18). 비교는 UUID 값끼리다.
	 */
	private Role target(UUID id, RoleRequest req, Actor actor, Action action, HttpServletRequest request) {
		if (req.roleId() == null) {
			throw new FieldErrors(Map.of("role_id", REQUIRED));
		}
		if (!jdbc.sql("SELECT EXISTS (SELECT 1 FROM users WHERE id = ?)").param(id).query(Boolean.class).single()) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		Role role = role(req.roleId());
		if (action == Action.USER_GRANT_ROLE && !role.assignable()) {
			throw new FieldErrors(Map.of("role_id", "줄 수 없는 역할입니다"));
		}
		String tried = action.key() + " " + role.key();
		if (id.equals(actor.id())) {
			throw deny(actor, Action.USER_DENIED, id, tried + " r1", request,
					new Refused(HttpStatus.FORBIDDEN, "자기 계정의 역할은 변경할 수 없습니다"));
		}
		if (role.superuser() && !actor.superuser()) {
			throw deny(actor, Action.USER_DENIED, id, tried + " r3", request,
					new Refused(HttpStatus.FORBIDDEN, "이 역할은 관리자만 부여할 수 있습니다"));
		}
		if (!actor.covers(permissionsOf(role.superuser(), role.perms()))
				|| !actor.coversSite(role.perms().stream().filter(k -> SitePermission.KEY.matcher(k).matches()).toList())) {
			throw deny(actor, Action.USER_DENIED, id, tried + " r2", request,
					new Refused(HttpStatus.FORBIDDEN, "보유하지 않은 권한이 포함된 역할입니다"));
		}
		return role;
	}

	private Role role(UUID id) {
		return jdbc.sql(ONE).param(id).query((rs, n) -> role(rs)).optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
	}

	private static Role role(ResultSet rs) throws SQLException {
		return new Role(rs.getObject("id", UUID.class), rs.getString("key"), rs.getString("name"),
				rs.getString("description"), rs.getBoolean("is_builtin"), rs.getBoolean("is_assignable"),
				rs.getBoolean("superuser"), List.of((String[]) rs.getArray("perms").getArray()), rs.getString("grants"));
	}

	/** 거절을 남기고 던질 예외를 돌려준다. summary 는 코드 상수·enum 키·DB 의 역할 키로만 만든다. */
	private RuntimeException deny(Actor actor, Action denied, UUID target, String summary, HttpServletRequest request,
			RuntimeException refusal) {
		operationLog.record(actor, denied, target.toString(), summary, ClientIp.of(request));
		return refusal;
	}
}
