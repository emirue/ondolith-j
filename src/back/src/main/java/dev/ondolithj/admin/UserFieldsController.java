package dev.ondolithj.admin;

import dev.ondolithj.admin.UsersController.Created;
import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.CustomFields;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.SiteName;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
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
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-406 회원 프로필 항목 정의(Phase 2 스펙 8.3·8.4, 2-G 계획 해석 7·8·9). 기록기를 부르므로 @Transactional 을 달지 않는다 — 쓰기는 문장
 * 하나이고 기록은 그 뒤. 작업 로그 summary 는 DB 의 키뿐이다(스펙 1.8) — 라벨·선택지·값은 남기지 않는다. 재인증 대상이 아니다(1.9).
 * 키는 전역 유일이다. 정의를 고치거나 지워도 회원 값은 건드리지 않는다 — 같은 키로 다시 만들면 옛 값이 되살아난다(해석 9).
 * ponytail: 항목 개수 상한·목록 쪽 나누기가 없다(해석 7) — 수백 개가 되면 나눈다.
 */
@RestController
class UserFieldsController {

	static final String NOT_FOUND = "회원 항목을 찾을 수 없습니다";

	/** 원문 19 A-406 「계정 기본 항목」(스펙 8.4 글자 그대로 — users 에 is_admin 칸은 없다). DB 로 막지 않는다(V19 머리 주석). */
	static final Set<String> RESERVED = Set.of("id", "email", "password", "display_name", "is_active", "is_admin",
			"email_verified_at", "custom_fields");

	private static final String PROBLEM = "application/problem+json";

	private static final String SELECT = "SELECT id, key, label, field_type, is_required, options::text, sort_order "
			+ "FROM user_fields ORDER BY sort_order, key";

	record UserFieldItem(UUID id, String key, String label, String type, boolean required, List<String> options,
			int sortOrder) {
	}

	record UserFieldList(List<UserFieldItem> items) {
	}

	/**
	 * 만들기·수정 본문 — 칸 전부를 받는다(null 은 기본값: required 거짓, options [], sortOrder 0). show_in_list 가 없다(S-20).
	 * sortOrder 를 숫자 꼴로 받아 정수만 통과시킨다(BoardFieldsController.FieldInput 과 같다).
	 */
	record UserFieldInput(String key, String label, String type, Boolean required, List<String> options,
			@Schema(implementation = Integer.class) BigDecimal sortOrder) {
	}

	/** 저장된 행의 DB 값(작업 로그 summary). */
	private record Saved(UUID id, String key) {
	}

	private final JdbcClient jdbc;

	private final OperationLog operationLog;

	private final JsonMapper json;

	UserFieldsController(JdbcClient jdbc, OperationLog operationLog, JsonMapper json) {
		this.jdbc = jdbc;
		this.operationLog = operationLog;
		this.json = json;
	}

	private static Map<String, String> errors(UserFieldInput in) {
		return CustomFields.defErrors(in.key(), in.label(), in.type(), in.options(), in.sortOrder(), RESERVED);
	}

	/** 검사를 지난 입력의 저장값 — 바인드 순서는 key, label, field_type, is_required, options, sort_order. */
	private Object[] values(UserFieldInput in) {
		List<String> options = in.options() == null ? List.of() : in.options();
		return new Object[] { in.key(), SiteName.strip(in.label()), in.type(), Boolean.TRUE.equals(in.required()),
				json.writeValueAsString(options.stream().map(SiteName::strip).toList()),
				in.sortOrder() == null ? 0 : in.sortOrder().intValueExact() };
	}

	/** 저장 문장의 무결성 위반을 응답으로: 키 중복 409, 선택지 총량 422. 그 밖은 그대로 500. */
	private static RuntimeException refusal(DataIntegrityViolationException e) {
		if (e instanceof DuplicateKeyException) {
			return new Refused(HttpStatus.CONFLICT, "같은 이름의 항목이 있습니다");
		}
		if (CustomFields.violates(e, "user_fields_options_shape")) {
			return new FieldErrors(Map.of("options", "선택지가 너무 깁니다(4,096바이트 이하)"));
		}
		return e;
	}

	@AdminPermission(Permission.USER_UPDATE)
	@GetMapping("/api/admin/user-fields")
	@ApiResponse(responseCode = "200", description = "회원 항목 정의, 순서·키 순")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "user.update 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	UserFieldList list() {
		return new UserFieldList(jdbc.sql(SELECT)
			.query((rs, n) -> new UserFieldItem(rs.getObject("id", UUID.class), rs.getString("key"), rs.getString("label"),
					rs.getString("field_type"), rs.getBoolean("is_required"),
					List.of(json.readValue(rs.getString("options"), String[].class)), rs.getInt("sort_order")))
			.list());
	}

	@AdminPermission(Permission.USER_UPDATE)
	@PostMapping("/api/admin/user-fields")
	@ApiResponse(responseCode = "201", description = "만듦")
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "user.update 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "같은 키가 있음(전역 유일)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.key(예약 키 포함)·errors.label·errors.type·errors.options·errors.sort_order", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Created> create(@RequestBody UserFieldInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		// 판정 순서(해석 8): 422 → 409 → 총량 422. 먼저 세지 않는다 — UNIQUE 가 막는다
		Map<String, String> errors = errors(in);
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		Saved saved;
		try {
			saved = jdbc.sql("INSERT INTO user_fields (key, label, field_type, is_required, options, sort_order) "
					+ "VALUES (?, ?, ?, ?, CAST(? AS jsonb), ?) RETURNING id, key")
				.params(values(in))
				.query(Saved.class)
				.single();
		}
		catch (DataIntegrityViolationException e) {
			throw refusal(e);
		}
		operationLog.record(actor, Action.USER_FIELD_CREATE, saved.id().toString(), saved.key(), ClientIp.of(request));
		return ResponseEntity.status(HttpStatus.CREATED).body(new Created(saved.id()));
	}

	@AdminPermission(Permission.USER_UPDATE)
	@PostMapping("/api/admin/user-fields/{id}")
	@ApiResponse(responseCode = "204", description = "고침. 키·타입을 바꿔도 회원의 값은 그대로다(옛 키의 값은 화면에만 보이지 않는다)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "user.update 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 항목(입력 검사보다 앞)·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "같은 키가 있음(전역 유일)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.key(예약 키 포함)·errors.label·errors.type·errors.options·errors.sort_order", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> update(@PathVariable UUID id, @RequestBody UserFieldInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		if (!jdbc.sql("SELECT EXISTS (SELECT 1 FROM user_fields WHERE id = ?)").param(id).query(Boolean.class).single()) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		Map<String, String> errors = errors(in);
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		String key;
		// 0행이면 그사이 지워졌다. 요약은 키뿐이다 — 타입이 바뀌어도 꼬리를 붙이지 않는다(해석 8)
		try {
			key = jdbc.sql("UPDATE user_fields SET key = ?, label = ?, field_type = ?, is_required = ?, options = CAST(? AS jsonb), "
					+ "sort_order = ?, updated_at = now() WHERE id = ? RETURNING key")
				.params(values(in))
				.param(id)
				.query(String.class)
				.optional()
				.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
		}
		catch (DataIntegrityViolationException e) {
			throw refusal(e);
		}
		operationLog.record(actor, Action.USER_FIELD_UPDATE, id.toString(), key, ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.USER_UPDATE)
	@PostMapping("/api/admin/user-fields/{id}/delete")
	@ApiResponse(responseCode = "204", description = "지움. 회원이 넣은 값은 남고 화면에만 보이지 않는다", content = @Content)
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "user.update 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 항목·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> delete(@PathVariable UUID id, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		String key = jdbc.sql("DELETE FROM user_fields WHERE id = ? RETURNING key").param(id).query(String.class).optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
		operationLog.record(actor, Action.USER_FIELD_DELETE, id.toString(), key, ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}
}
