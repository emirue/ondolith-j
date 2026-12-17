package dev.ondolithj.admin;

import dev.ondolithj.account.PasswordReset;
import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.ActorQuery;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.Reauth;
import dev.ondolithj.mail.MailQueue;
import dev.ondolithj.mail.MailSettings;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.EmailCheck;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.SiteName;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.postgresql.util.PSQLException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-401 사용자 목록, A-402 생성·상세·비활성·활성(1-B2 스펙 4절). 기록기를 부르므로 @Transactional 을 달지 않는다.
 * 비활성·활성은 재인증 대상이다 — 본문 첫 줄이 reauth.require 이고, 창이 닫힌 요청은 아무것도 바꾸지 않고 기록하지 않는다.
 */
@RestController
class UsersController {

	private static final String PROBLEM = "application/problem+json";

	private static final String NOT_FOUND = "사용자를 찾을 수 없습니다";

	// R6·R2 거절의 detail
	private static final String DENIED = "권한이 없습니다";

	private static final String SELF = "자기 계정에는 이 작업을 할 수 없습니다";

	// 강제 재설정의 자기 계정 거절만 문구가 다르다(1-E 스펙 18절 C-3)
	static final String RESET_SELF = "자기 계정은 여기서 재설정할 수 없습니다. 「내 정보」의 「비밀번호 변경」을 쓰세요.";

	static final String RESET_NO_MAIL = "메일 설정이 없어 비밀번호를 재설정할 수 없습니다. 주인이 돌아올 길이 메일뿐이라 막았습니다. "
			+ "관리자 메뉴 「메일 설정」에서 먼저 설정하세요.";

	static final String RESET_BAD_ADDRESS = "이 계정의 이메일 주소로는 메일을 보낼 수 없어 재설정할 수 없습니다";

	static final String ORDERED = "주문 기록이 있어 삭제할 수 없습니다. 결제 실패·취소된 주문도 주문 기록입니다. 비활성화하세요";

	// 주문의 RESTRICT(V23 이 이름을 단다). 주문을 미리 세지 않는다 — DB 가 막는다(3-J PJ-2)
	private static final String ORDERS_FK = "orders_user_fkey";

	private static final int PAGE_SIZE = 50;

	// 전체 건수는 세지 않고 한 행 더 읽어 다음 쪽을 안다(원문 코드, D86 7.13). 역할 키는 같은 질의의 집계 — 질의는 행 수와 관계없이 하나다.
	// LIKE 의 기본 이스케이프 문자는 \ 다
	private static final String LIST = """
			SELECT u.id, u.email, u.display_name, u.is_active, u.created_at,
			       array_remove(array_agg(r.key ORDER BY r.key), NULL) AS roles
			FROM users u
			LEFT JOIN user_roles ur ON ur.user_id = u.id
			LEFT JOIN roles r ON r.id = ur.role_id
			WHERE :pattern = '' OR u.email ILIKE :pattern OR u.display_name ILIKE :pattern
			GROUP BY u.id
			ORDER BY u.created_at DESC, u.id
			LIMIT 51 OFFSET :offset""";

	private static final String ROLE_COLUMNS = "r.id, r.key, r.name, " + ActorQuery.SUPERUSER_ROLE + " AS is_superuser";

	static final String NO_MAIL = "메일 설정이 없어 계정을 만들 수 없습니다. 비밀번호를 정하는 링크를 메일로 보내야 합니다. "
			+ "관리자 메뉴 「메일 설정」에서 먼저 설정하세요. "
			+ "또는 「사이트 설정」에서 회원가입을 받으면서 이메일 인증을 끄면 가입으로 계정을 받을 수 있습니다.";

	/**
	 * 고정 레코드 — 비밀번호·역할·활성 상태·기준 시각은 받지 않는다(D19, D86 2.5, 1-E 스펙 6.9.1). 이메일은 처리기가 EmailCheck 로
	 * 본다.
	 */
	record CreateUser(String email, String displayName) {
	}

	/** 이름이 MeController.DisplayNameInput 과 달라야 OpenAPI 스키마가 하나로 합쳐지지 않는다. */
	record UserDisplayNameInput(String displayName) {
	}

	record Created(UUID id) {
	}

	record UserItem(UUID id, String email, String displayName, boolean isActive, List<String> roles, Instant createdAt) {
	}

	record UserPage(List<UserItem> items, int page, int pageSize, boolean hasNext) {
	}

	record RoleRef(UUID id, String key, String name, boolean isSuperuser) {
	}

	/** 회원 항목 값(Phase 2 스펙 8.4, 읽기 전용). value 는 저장된 JSON 그대로다(글자·수·참거짓·배열). */
	record UserFieldValue(String key, String label, String type, Object value) {
	}

	/**
	 * {@code emailVerifiedAt} 은 NULL 이면 「확인하지 않았다」만 뜻한다 — 값이 있어도 「확인됨」이 아니다(1-E 스펙 7.0). customFields 는 지금
	 * 정의된 회원 항목 중 값이 있는 것만, 정의 순이다(2-G 해석 11).
	 */
	record UserDetail(UUID id, String email, String displayName, boolean isActive, Instant createdAt, List<RoleRef> roles,
			List<RoleRef> assignableRoles, @Schema(nullable = true) Instant emailVerifiedAt, boolean passwordSet,
			boolean canResetPassword, List<UserFieldValue> customFields) {
	}

	record UserRow(UUID id, String email, String displayName, boolean isActive, Instant createdAt, Instant emailVerifiedAt,
			boolean passwordSet, boolean holder, String customFields) {
	}

	private final JdbcClient jdbc;

	private final OperationLog operationLog;

	private final Reauth reauth;

	private final LastAdmin lastAdmin;

	private final ActorQuery actorQuery;

	private final EmailCheck emailCheck;

	private final MailSettings mailSettings;

	private final MailQueue queue;

	private final PasswordReset reset;

	private final JsonMapper json;

	UsersController(JdbcClient jdbc, OperationLog operationLog, Reauth reauth, LastAdmin lastAdmin, ActorQuery actorQuery,
			EmailCheck emailCheck, MailSettings mailSettings, MailQueue queue, PasswordReset reset, JsonMapper json) {
		this.jdbc = jdbc;
		this.operationLog = operationLog;
		this.reauth = reauth;
		this.lastAdmin = lastAdmin;
		this.actorQuery = actorQuery;
		this.emailCheck = emailCheck;
		this.mailSettings = mailSettings;
		this.queue = queue;
		this.reset = reset;
		this.json = json;
	}

	@AdminPermission(Permission.USER_VIEW)
	@GetMapping("/api/admin/users")
	@ApiResponse(responseCode = "200", description = "한 쪽(50행). q 는 이메일·표시 이름의 일부. 끝을 넘으면 빈 items")
	@ApiResponse(responseCode = "400", description = "page 가 정수가 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "user.view 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "page 가 1 미만·q 가 200자 초과이거나 NUL 이 있음. errors.page·errors.q", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	UserPage list(@RequestParam(defaultValue = "1") int page, @RequestParam(required = false) String q) {
		String term = q == null ? "" : q.strip();
		if (page < 1) {
			throw new FieldErrors(Map.of("page", "1 이상"));
		}
		if (term.length() > 200) {
			throw new FieldErrors(Map.of("q", "200자 이하"));
		}
		// PostgreSQL text 는 NUL 을 받지 않아 바인드가 500 이 된다(1-B1 의 사이트 이름과 같은 교훈)
		if (term.indexOf('\0') >= 0) {
			throw new FieldErrors(Map.of("q", "쓸 수 없는 문자가 있습니다"));
		}
		String pattern = term.isEmpty() ? "" : "%" + term.replaceAll("[\\\\%_]", "\\\\$0") + "%";
		List<UserItem> rows = jdbc.sql(LIST).param("pattern", pattern)
			.param("offset", (page - 1L) * PAGE_SIZE) // int 곱은 큰 쪽 번호에서 넘친다
			.query((rs, n) -> new UserItem(rs.getObject("id", UUID.class), rs.getString("email"),
					rs.getString("display_name"), rs.getBoolean("is_active"),
					List.of((String[]) rs.getArray("roles").getArray()),
					rs.getObject("created_at", OffsetDateTime.class).toInstant()))
			.list();
		boolean hasNext = rows.size() > PAGE_SIZE;
		return new UserPage(hasNext ? rows.subList(0, PAGE_SIZE) : rows, page, PAGE_SIZE, hasNext);
	}

	@AdminPermission(Permission.USER_CREATE)
	@PostMapping("/api/admin/users")
	@ApiResponse(responseCode = "201", description = "만듦. 역할 없음, 비밀번호는 비어 있고 이메일은 인증된 것으로 둔다. 비밀번호를 정하는 링크를 그 주소로 보낸다")
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "user.create 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "이미 사용 중인 이메일·메일 설정 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.email·errors.display_name", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Created> create(@RequestBody CreateUser req, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		Map<String, String> errors = new HashMap<>();
		emailCheck.error(req.email()).ifPresent(m -> errors.put("email", m));
		SiteName.error(req.displayName(), SiteName.DISPLAY_NAME_MAX).ifPresent(m -> errors.put("display_name", m));
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		// 링크를 보낼 수 없으면 행도 토큰도 만들지 않는다(6.9.1)
		if (!mailSettings.configured()) {
			throw new Refused(HttpStatus.CONFLICT, NO_MAIL);
		}
		PasswordReset.NewAccount n;
		// 먼저 세지 않는다 — 동시 생성 둘이 다 지나간다. UNIQUE 가 막는다
		try {
			n = reset.create(EmailCheck.normalize(req.email()), SiteName.strip(req.displayName()));
		}
		catch (DuplicateKeyException e) {
			throw new Refused(HttpStatus.CONFLICT, "이미 사용 중인 이메일입니다");
		}
		// 커밋 뒤에 넣는다 — 롤백된 토큰의 메일이 나가지 않는다. 받는 주소는 저장된 값이다
		queue.enqueue(MailQueue.Kind.ACCOUNT_CREATED, n.id(), site -> Optional
			.of(reset.letter(MailQueue.Kind.ACCOUNT_CREATED, n.id(), n.email(), n.token(), site)));
		operationLog.record(actor, Action.USER_CREATE, n.id().toString(), "", ClientIp.of(request));
		return ResponseEntity.status(HttpStatus.CREATED).body(new Created(n.id()));
	}

	@AdminPermission(Permission.USER_UPDATE)
	@GetMapping("/api/admin/users/{id}")
	@ApiResponse(responseCode = "200", description = "사용자와 가진 역할, 줄 수 있는 역할, 인증 시각(email_verified_at, 없으면 null), 비밀번호를 정했는지(password_set), 요청자가 강제 재설정할 수 있는지(can_reset_password), 회원 항목 값(custom_fields — 지금 정의된 항목 중 값이 있는 것, 정의 순, 읽기 전용)")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "user.update 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 사용자·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	UserDetail detail(@PathVariable UUID id, @AuthenticationPrincipal Actor actor) {
		// 비밀번호 설정 여부·superuser 보유·회원 항목 값은 같은 행 질의의 칸이다 — 상세 질의 수가 그대로다(1-E2 계획 해석 16, 2-G 해석 11).
		// 값은 지금 정의된 항목만 잇는다 — 지운 정의의 옛 값은 싣지 않는다(S-26)
		UserRow u = jdbc.sql("SELECT u.id, u.email, u.display_name, u.is_active, u.created_at, u.email_verified_at, "
				+ "u.password_hash <> '' AS password_set, "
				+ ActorQuery.HOLDS_SUPERUSER + " AS holder, "
				+ "COALESCE((SELECT jsonb_agg(jsonb_build_object('key', f.key, 'label', f.label, 'type', f.field_type, "
				+ "'value', u.custom_fields -> f.key) ORDER BY f.sort_order, f.key) FROM user_fields f "
				+ "WHERE u.custom_fields -> f.key IS NOT NULL), '[]')::text AS custom_fields FROM users u WHERE u.id = ?").param(id)
			.query(UserRow.class).optional().orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
		List<RoleRef> roles = jdbc.sql("SELECT " + ROLE_COLUMNS
				+ " FROM roles r JOIN user_roles ur ON ur.role_id = r.id WHERE ur.user_id = ? ORDER BY r.key")
			.param(id).query(RoleRef.class).list();
		// 요청자가 superuser 가 아니면 superuser 역할을 내놓지 않는다 — R3 이 늘 거절한다(1-C1 스펙 9절 M-12)
		List<RoleRef> assignable = jdbc.sql("SELECT " + ROLE_COLUMNS + " FROM roles r WHERE r.is_assignable AND (? OR NOT "
				+ ActorQuery.SUPERUSER_ROLE + ") ORDER BY r.key").param(actor.superuser()).query(RoleRef.class).list();
		// 강제 재설정 처리기의 거절과 같은 함수로 정한다(1-C1 M-12 선례)
		boolean canReset = actor.permissions().contains(Permission.USER_RESET_PASSWORD)
				&& refusal(actor, id, u.holder()).isEmpty();
		return new UserDetail(u.id(), u.email(), u.displayName(), u.isActive(), u.createdAt(), roles, assignable,
				u.emailVerifiedAt(), u.passwordSet(), canReset, List.of(json.readValue(u.customFields(), UserFieldValue[].class)));
	}

	@AdminPermission(Permission.USER_UPDATE)
	@PostMapping("/api/admin/users/{id}/deactivate")
	@ApiResponse(responseCode = "204", description = "비활성화함(이미 비활성이어도). 그 계정의 세션은 모두 끝난다", content = @Content)
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "권한 없음·재인증 필요·자기 계정·superuser 보유자(R6)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 사용자·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "마지막 활성 관리자", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> deactivate(@PathVariable UUID id, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		reauth.require(request);
		refuse(id, actor, Action.USER_DEACTIVATE, SELF, request);
		// 위에서 읽은 보유 여부로 건너뛰지 않는다 — 잠금 아래서 다시 읽는다(스펙 5절). 기록은 커밋·롤백 뒤
		switch (lastAdmin.run(id, actor.superuser(), () -> {
			int n = jdbc.sql(LastAdmin.DEACTIVATE).param(id).update();
			// 같은 트랜잭션에서 재설정 토큰을 지운다 — 재활성화 뒤 옛 링크가 살아나지 않게(1-E 스펙 6.2.4, I-7)
			if (n == 1) {
				reset.revoke(id);
			}
			return n;
		})) {
			case R6 -> deny(actor, Action.USER_DEACTIVATE, id, "r6", DENIED, request);
			case REFUSED -> {
				operationLog.record(actor, Action.USER_DENIED, id.toString(),
						Action.USER_DEACTIVATE.key() + " last_admin", ClientIp.of(request));
				throw new Refused(HttpStatus.CONFLICT, "마지막 관리자는 비활성화·삭제할 수 없습니다");
			}
			case GONE -> throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
			case DONE -> {
			}
		}
		operationLog.record(actor, Action.USER_DEACTIVATE, id.toString(), "", ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.USER_UPDATE)
	@PostMapping("/api/admin/users/{id}/activate")
	@ApiResponse(responseCode = "204", description = "활성화함(이미 활성이어도). 옛 세션은 살아나지 않는다", content = @Content)
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "권한 없음·재인증 필요·자기 계정·superuser 보유자(R6)·요청자가 덮지 못하는 권한을 가진 계정(R2, Q20)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 사용자·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> activate(@PathVariable UUID id, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		reauth.require(request);
		refuse(id, actor, Action.USER_ACTIVATE, SELF, request);
		// R2(Q20): 요청자가 대상의 유효 권한을 모두 덮어야 다시 연다. 비활성 계정이라 활성 여부를 보지 않고 읽는다.
		// 이 판정 뒤 대상이 역할을 받는 경쟁은 「활성화 먼저, 부여 나중」과 끝 상태가 같아 WHERE 에 넣지 않는다
		// 사이트 키도 센다(사이트 확장 스펙 PR2) — 사이트 관리자 권한을 가진 계정을 그 키가 없는 관리자가 다시 열지 못한다
		if (!actor.covers(actorQuery.permissions(id).orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND)))
				|| !actor.coversSite(actorQuery.sitePermissions(id).orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND)))) {
			deny(actor, Action.USER_ACTIVATE, id, "r2", DENIED, request);
		}
		// R6 을 쓰기 문장 안에서 다시 본다 — 위의 판정 뒤에 대상이 보유자가 되는 틈을 닫는다(잠금이 없는 쪽)
		int n = jdbc.sql("UPDATE users u SET is_active = true, updated_at = now() WHERE u.id = ? AND (? OR NOT "
				+ ActorQuery.HOLDS_SUPERUSER + ")").params(id, actor.superuser()).update();
		if (n == 0) {
			if (jdbc.sql("SELECT EXISTS (SELECT 1 FROM users WHERE id = ?)").param(id).query(Boolean.class).single()) {
				deny(actor, Action.USER_ACTIVATE, id, "r6", DENIED, request);
			}
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		operationLog.record(actor, Action.USER_ACTIVATE, id.toString(), "", ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.USER_DELETE)
	@PostMapping("/api/admin/users/{id}/delete")
	@ApiResponse(responseCode = "204", description = "지움. 되돌릴 수 없다. 쓴 글·댓글은 남고 작성자는 비며, 그 계정의 세션은 다음 요청에서 끝난다", content = @Content)
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "user.delete 권한 없음·재인증 필요·자기 계정·superuser 보유자(R6)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 사용자·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "주문 기록이 있음(결제 실패·취소 포함)·마지막 활성 관리자", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> delete(@PathVariable UUID id, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		reauth.require(request);
		refuse(id, actor, Action.USER_DELETE, SELF, request);
		String ip = ClientIp.of(request);
		LastAdmin.Outcome outcome;
		try {
			outcome = lastAdmin.run(id, actor.superuser(), () -> {
				int n = jdbc.sql("DELETE FROM users WHERE id = ?").param(id).update();
				// 이 쓰기만 기록이 같은 트랜잭션이다 — 되돌릴 수 없고, 누가 지웠는지는 이 행 하나뿐이다(3-J PJ-2 ③)
				if (n == 1) {
					operationLog.recordInTx(actor, Action.USER_DELETE, id.toString(), "", ip);
				}
				return n;
			});
		}
		// 주문의 RESTRICT(23001)는 상태를 보지 않는다 — 결제 실패·취소 주문도 막는다. 다른 무결성 오류는 500 그대로
		catch (DataIntegrityViolationException e) {
			if (e.getMostSpecificCause() instanceof PSQLException x && Set.of("23001", "23503").contains(x.getSQLState())
					&& x.getServerErrorMessage() != null && ORDERS_FK.equals(x.getServerErrorMessage().getConstraint())) {
				throw new Refused(HttpStatus.CONFLICT, ORDERED);
			}
			throw e;
		}
		switch (outcome) {
			case R6 -> deny(actor, Action.USER_DELETE, id, "r6", DENIED, request);
			case REFUSED -> {
				operationLog.record(actor, Action.USER_DENIED, id.toString(), Action.USER_DELETE.key() + " last_admin", ip);
				throw new Refused(HttpStatus.CONFLICT, "마지막 관리자는 비활성화·삭제할 수 없습니다");
			}
			case GONE -> throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
			case DONE -> {
			}
		}
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.USER_RESET_PASSWORD)
	@PostMapping("/api/admin/users/{id}/reset-password")
	@ApiResponse(responseCode = "204", description = "비밀번호를 비우고 그 계정의 세션과 소셜 연결을 모두 끝냄. 활성이면 재설정 메일을 저장된 주소로 보낸다", content = @Content)
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "권한 없음·재인증 필요·자기 계정·superuser 보유자(R6)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 사용자·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "메일 설정 없음·그 계정의 주소로 메일을 보낼 수 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> resetPassword(@PathVariable UUID id, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		reauth.require(request);
		refuse(id, actor, Action.USER_RESET_PASSWORD, RESET_SELF, request);
		// 주인이 돌아올 길이 메일뿐이다 — 보낼 수 없으면 비우지 않는다(비활성 대상도, 6.8·1-E2 계획 해석 4). 남기지 않는다
		if (!mailSettings.configured()) {
			throw new Refused(HttpStatus.CONFLICT, RESET_NO_MAIL);
		}
		String stored = jdbc.sql("SELECT email FROM users WHERE id = ?").param(id).query(String.class).optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
		if (!EmailCheck.envelopeSafe(stored)) {
			throw new Refused(HttpStatus.CONFLICT, RESET_BAD_ADDRESS);
		}
		// R2 는 걸지 않는다(내리는 쪽, 1-B Q20 선례). R6 은 쓰기 문장에서 다시 본다
		PasswordReset.Forced forced = reset.force(id, actor.superuser()).orElse(null);
		if (forced == null) {
			if (jdbc.sql("SELECT EXISTS (SELECT 1 FROM users WHERE id = ?)").param(id).query(Boolean.class).single()) {
				deny(actor, Action.USER_RESET_PASSWORD, id, "r6", DENIED, request);
			}
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		// 커밋 뒤에 넣는다. 받는 주소는 저장된 값이다(6.9.2 전제 3)
		if (forced.active()) {
			queue.enqueue(MailQueue.Kind.PASSWORD_RESET_FORCED, id, site -> Optional
				.of(reset.letter(MailQueue.Kind.PASSWORD_RESET_FORCED, id, forced.email(), forced.token(), site)));
		}
		operationLog.record(actor, Action.USER_RESET_PASSWORD, id.toString(),
				forced.active() ? "mail_queued" : "inactive_no_mail", ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.USER_UPDATE)
	@PostMapping("/api/admin/users/{id}/display-name")
	@ApiResponse(responseCode = "204", description = "고침(같은 값이어도). 재인증 대상이 아니다. 자기 계정·비활성 계정도 된다", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "user.update 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 사용자·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "표시 이름 오류(1~100자). errors.display_name", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> displayName(@PathVariable UUID id, @RequestBody UserDisplayNameInput in,
			@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		SiteName.error(in.displayName(), SiteName.DISPLAY_NAME_MAX)
			.ifPresent(m -> { throw new FieldErrors(Map.of("display_name", m)); });
		int n = jdbc.sql("UPDATE users SET display_name = ?, updated_at = now() WHERE id = ?")
			.params(SiteName.strip(in.displayName()), id).update();
		if (n == 0) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		operationLog.record(actor, Action.USER_UPDATE, id.toString(), "display_name", ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}

	/**
	 * 자기 계정이면 {@code "self"}, 그다음 superuser 보유자를 비-superuser 가 건드리면 {@code "r6"}. 처리기 거절과 상세의 「할 수
	 * 있음」이 이 함수 하나로 정해진다(1-E2 계획 해석 16). 비교는 UUID 값끼리라 대문자 경로도 같은 사람이다.
	 */
	static Optional<String> refusal(Actor actor, UUID target, boolean holder) {
		if (target.equals(actor.id())) {
			return Optional.of("self");
		}
		// R6: 비활성·활성·강제 재설정(Q19, 1-E 스펙 3.7) — 막아 둔 superuser 보유자를 비-superuser 가 건드리지 못하게.
		// 이 판정 뒤에 대상이 보유자가 될 수 있어 쓰기 때 한 번 더 본다(비활성은 LastAdmin 잠금 아래, 나머지는 UPDATE 의 WHERE)
		if (holder && !actor.superuser()) {
			return Optional.of("r6");
		}
		return Optional.empty();
	}

	/** 없음 404(남기지 않음) → 자기 계정 403 → R6 403(둘 다 남김). 자기 계정 거절의 문구만 동작마다 다르다. */
	private void refuse(UUID id, Actor actor, Action action, String selfDetail, HttpServletRequest request) {
		boolean holder = jdbc.sql("SELECT " + ActorQuery.HOLDS_SUPERUSER + " FROM users u WHERE u.id = ?").param(id)
			.query(Boolean.class).optional().orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
		refusal(actor, id, holder)
			.ifPresent(rule -> deny(actor, action, id, rule, rule.equals("self") ? selfDetail : DENIED, request));
	}

	private void deny(Actor actor, Action action, UUID id, String rule, String detail, HttpServletRequest request) {
		operationLog.record(actor, Action.USER_DENIED, id.toString(), action.key() + " " + rule, ClientIp.of(request));
		throw new Refused(HttpStatus.FORBIDDEN, detail);
	}
}
