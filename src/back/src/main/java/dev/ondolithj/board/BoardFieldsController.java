package dev.ondolithj.board;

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
import java.sql.SQLException;
import java.util.HashMap;
import java.util.HashSet;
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
 * A-306 게시판 필드 정의(Phase 2 스펙 4.3·4.4, 2-C 계획 해석 5·6·7). 기록기를 부르므로 @Transactional 을 달지 않는다 — 쓰기는 문장 하나이고
 * 기록은 그 뒤. 작업 로그 summary 는 DB 의 키(타입이 바뀌면 뒤에 type_changed)만 넣는다 — 라벨·선택지·값은 남기지 않는다(스펙 1.8).
 * 재인증 대상이 아니다(스펙 1.9). 필드 수정·삭제는 경로의 게시판에 묶인다(WHERE id = ? AND board_id = ?). 키·타입을 바꾸거나 필드를 지워도
 * 글의 값은 건드리지 않는다 — 옛 키의 값은 남고 화면에만 보이지 않는다(해석 6).
 */
@RestController
class BoardFieldsController {

	static final String NOT_FOUND = "필드를 찾을 수 없습니다";

	/** 원문 19 A-306 의 예약 키. DB 로 막지 않는다(V15 머리 주석). */
	static final Set<String> RESERVED = Set.of("id", "title", "body", "author_id", "board_id");

	private static final String PROBLEM = "application/problem+json";

	private static final String REQUIRED = "필수입니다";

	private static final String OPTIONS_COUNT = "선택지를 1~50개 넣으세요";

	private static final String OPTION_TEXT = "선택지는 1~100자 글자입니다";

	private static final String SELECT = "SELECT id, key, label, field_type, is_required, show_in_list, options::text, sort_order "
			+ "FROM board_fields WHERE board_id = ? ORDER BY sort_order, key";

	record FieldItem(UUID id, String key, String label, String type, boolean required, boolean showInList, List<String> options,
			int sortOrder) {
	}

	record FieldList(List<FieldItem> items) {
	}

	/**
	 * 만들기·수정 본문 — 칸 전부를 받는다(되돌릴 수 있는 설정이라 null 은 기본값이다: required·showInList 거짓, options [], sortOrder 0).
	 * sortOrder 가 Integer 면 Jackson 3 이 1.5 를 1 로 자른다 — 숫자 꼴로 받아 errors 가 정수만 통과시킨다(A-204 와 같다).
	 */
	record FieldInput(String key, String label, String type, Boolean required, Boolean showInList, List<String> options,
			@Schema(implementation = Integer.class) BigDecimal sortOrder) {
	}

	record FieldCreated(UUID id) {
	}

	/** 저장된 행의 DB 값(작업 로그 summary). */
	private record Saved(UUID id, String key) {
	}

	private final JdbcClient jdbc;

	private final OperationLog operationLog;

	private final JsonMapper json;

	BoardFieldsController(JdbcClient jdbc, OperationLog operationLog, JsonMapper json) {
		this.jdbc = jdbc;
		this.operationLog = operationLog;
		this.json = json;
	}

	/** 만들기·수정이 함께 쓰는 칸 검사(해석 6, 바꿀 수 있는 맵). */
	static Map<String, String> errors(FieldInput in) {
		Map<String, String> errors = new HashMap<>();
		String key = in.key();
		if (key == null || key.isEmpty()) {
			errors.put("key", REQUIRED);
		}
		else if (!CustomFields.KEY.matcher(key).matches()) {
			errors.put("key", "소문자로 시작하는 소문자·숫자·밑줄 32자 이하");
		}
		else if (RESERVED.contains(key)) {
			errors.put("key", "쓸 수 없는 키입니다");
		}
		SiteName.error(in.label(), 100).ifPresent(m -> errors.put("label", m));
		// null 을 먼저 본다 — 불변 Set 의 contains(null) 은 NPE(500)다(2-C 최종 검토 M-1)
		if (in.type() == null || !CustomFields.TYPES.contains(in.type())) {
			errors.put("type", "알 수 없는 타입입니다");
		}
		List<String> options = options(in);
		boolean choice = "select".equals(in.type()) || "multiselect".equals(in.type());
		if (choice && (options.isEmpty() || options.size() > 50)) {
			errors.put("options", OPTIONS_COUNT);
		}
		else if (!choice && !options.isEmpty()) {
			errors.put("options", "이 타입은 선택지를 받지 않습니다");
		}
		else {
			Set<String> seen = new HashSet<>();
			for (String o : options) {
				if (SiteName.error(o, 100).isPresent()) {
					errors.put("options", OPTION_TEXT);
					break;
				}
				if (!seen.add(SiteName.strip(o))) {
					errors.put("options", "같은 선택지가 있습니다");
					break;
				}
			}
		}
		if (in.sortOrder() != null) {
			try {
				in.sortOrder().intValueExact(); // 소수부가 있거나 int 밖이면 던진다(1.0·1e2 는 받는다)
			}
			catch (ArithmeticException e) {
				errors.put("sort_order", "정수로 입력하세요");
			}
		}
		return errors;
	}

	private static List<String> options(FieldInput in) {
		return in.options() == null ? List.of() : in.options();
	}

	/** 검사를 지난 입력의 저장값 — 바인드 순서는 key, label, field_type, is_required, show_in_list, options, sort_order. */
	private Object[] values(FieldInput in) {
		return new Object[] { in.key(), SiteName.strip(in.label()), in.type(), Boolean.TRUE.equals(in.required()),
				Boolean.TRUE.equals(in.showInList()), json.writeValueAsString(options(in).stream().map(SiteName::strip).toList()),
				in.sortOrder() == null ? 0 : in.sortOrder().intValueExact() };
	}

	/** 저장 문장의 무결성 위반을 응답으로: 키 중복 409, 그사이 게시판이 지워짐 404, 선택지 총량 422(해석 5). 그 밖은 그대로 500. */
	private static RuntimeException refusal(DataIntegrityViolationException e) {
		if (e instanceof DuplicateKeyException) {
			return new Refused(HttpStatus.CONFLICT, "같은 이름의 필드가 있습니다");
		}
		if (e.getMostSpecificCause() instanceof SQLException x && "23503".equals(x.getSQLState())) {
			return new Refused(HttpStatus.NOT_FOUND, BoardController.NOT_FOUND);
		}
		if (CustomFields.violates(e, "board_fields_options_shape")) {
			return new FieldErrors(Map.of("options", "선택지가 너무 깁니다(4,096바이트 이하)"));
		}
		return e;
	}

	private void boardExists(UUID board) {
		if (!jdbc.sql("SELECT EXISTS (SELECT 1 FROM boards WHERE id = ?)").param(board).query(Boolean.class).single()) {
			throw new Refused(HttpStatus.NOT_FOUND, BoardController.NOT_FOUND);
		}
	}

	@AdminPermission(Permission.BOARD_MANAGE)
	@GetMapping("/api/admin/boards/{id}/fields")
	@ApiResponse(responseCode = "200", description = "그 게시판의 필드 정의, 순서·키 순")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "board.manage 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 게시판·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	FieldList list(@PathVariable UUID id) {
		boardExists(id);
		return new FieldList(jdbc.sql(SELECT).param(id)
			.query((rs, n) -> new FieldItem(rs.getObject("id", UUID.class), rs.getString("key"), rs.getString("label"),
					rs.getString("field_type"), rs.getBoolean("is_required"), rs.getBoolean("show_in_list"),
					List.of(json.readValue(rs.getString("options"), String[].class)), rs.getInt("sort_order")))
			.list());
	}

	@AdminPermission(Permission.BOARD_MANAGE)
	@PostMapping("/api/admin/boards/{id}/fields")
	@ApiResponse(responseCode = "201", description = "만듦")
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "board.manage 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 게시판(입력 검사보다 앞)·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "그 게시판에 같은 키가 있음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.key·errors.label·errors.type·errors.options·errors.sort_order", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<FieldCreated> create(@PathVariable UUID id, @RequestBody FieldInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		// 판정 순서(해석 6): 존재 404 → 422 → 409 → 경쟁 404 → 총량 422. 먼저 세지 않는다 — UNIQUE 가 막는다
		boardExists(id);
		Map<String, String> errors = errors(in);
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		Saved saved;
		try {
			saved = jdbc.sql("INSERT INTO board_fields (board_id, key, label, field_type, is_required, show_in_list, options, sort_order) "
					+ "VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?) RETURNING id, key")
				.param(id)
				.params(values(in))
				.query(Saved.class)
				.single();
		}
		catch (DataIntegrityViolationException e) {
			throw refusal(e);
		}
		operationLog.record(actor, Action.BOARD_FIELD_CREATE, saved.id().toString(), saved.key(), ClientIp.of(request));
		return ResponseEntity.status(HttpStatus.CREATED).body(new FieldCreated(saved.id()));
	}

	@AdminPermission(Permission.BOARD_MANAGE)
	@PostMapping("/api/admin/boards/{id}/fields/{fieldId}")
	@ApiResponse(responseCode = "204", description = "고침. 키·타입을 바꿔도 글의 값은 그대로다(옛 키의 값은 화면에만 보이지 않는다)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "board.manage 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 필드·다른 게시판의 필드·없는 게시판(입력 검사보다 앞)·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "그 게시판에 같은 키가 있음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.key·errors.label·errors.type·errors.options·errors.sort_order", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> update(@PathVariable UUID id, @PathVariable UUID fieldId, @RequestBody FieldInput in,
			@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		if (!jdbc.sql("SELECT EXISTS (SELECT 1 FROM board_fields WHERE id = ? AND board_id = ?)").params(fieldId, id)
			.query(Boolean.class).single()) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		Map<String, String> errors = errors(in);
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		String summary;
		// 옛 타입은 같은 문장의 자기 조인으로 읽는다(FROM 의 o 는 고치기 전 행). 0행이면 그사이 지워졌다
		try {
			summary = jdbc.sql("UPDATE board_fields f SET key = ?, label = ?, field_type = ?, is_required = ?, show_in_list = ?, "
					+ "options = CAST(? AS jsonb), sort_order = ?, updated_at = now() FROM board_fields o "
					+ "WHERE f.id = ? AND f.board_id = ? AND o.id = f.id RETURNING f.key, o.field_type <> f.field_type AS type_changed")
				.params(values(in))
				.param(fieldId)
				.param(id)
				.query((rs, n) -> rs.getString("key") + (rs.getBoolean("type_changed") ? " type_changed" : ""))
				.optional()
				.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
		}
		catch (DataIntegrityViolationException e) {
			throw refusal(e);
		}
		operationLog.record(actor, Action.BOARD_FIELD_UPDATE, fieldId.toString(), summary, ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.BOARD_MANAGE)
	@PostMapping("/api/admin/boards/{id}/fields/{fieldId}/delete")
	@ApiResponse(responseCode = "204", description = "지움. 글의 값은 남고 화면에만 보이지 않는다", content = @Content)
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "board.manage 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 필드·다른 게시판의 필드·없는 게시판·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> delete(@PathVariable UUID id, @PathVariable UUID fieldId, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		String key = jdbc.sql("DELETE FROM board_fields WHERE id = ? AND board_id = ? RETURNING key").params(fieldId, id)
			.query(String.class).optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
		operationLog.record(actor, Action.BOARD_FIELD_DELETE, fieldId.toString(), key, ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}
}
