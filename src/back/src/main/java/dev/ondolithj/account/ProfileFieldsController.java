package dev.ondolithj.account;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.auth.SignedIn;
import dev.ondolithj.shared.CustomFields;
import dev.ondolithj.shared.FieldErrors;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 회원 프로필 항목(Phase 2 스펙 8.3·8.4, 2-G 계획 해석 5·6). 공개 정의 처리기는 users 를 읽지 않는다 — 응답에 회원 값이 들어갈 길이 없고,
 * Actor 를 받지 않는다(받으면 로그인 요청자마다 세션 복원 질의가 붙는다). 내 정보 항목은 본인 행만 고치고(WHERE id = actor.id) 작업 로그를
 * 남기지 않는다(1-E4 3.6 — 본인 수정). 값을 쓰는 길은 CustomFields.merge 하나이고 모르는 키는 조용히 버린다.
 * ponytail: 같은 회원의 동시 저장은 나중에 쓴 쪽이 이긴다(2-C 해석 9 와 같다) — 겹쳐 잃는 일이 문제가 되면 판 번호로 막는다.
 */
@RestController
class ProfileFieldsController {

	private static final String PROBLEM = "application/problem+json";

	/** 정의 순. 선택지는 넣은 순서 그대로 배열로 읽는다 — 가입 처리기에 JsonMapper 를 넣지 않는다. */
	static final String DEFS = "SELECT key, label, field_type, is_required, "
			+ "ARRAY(SELECT e FROM jsonb_array_elements_text(options) WITH ORDINALITY AS t(e, n) ORDER BY n) AS options "
			+ "FROM user_fields ORDER BY sort_order, key";

	/** 이름이 2-C PublicField(show_in_list 가 있다)와 달라야 OpenAPI 스키마가 합쳐지지 않는다. */
	record ProfileField(String key, String label, String type, boolean required, List<String> options) {
	}

	record ProfileFieldList(List<ProfileField> items) {
	}

	/** values 는 지금 정의된 키의 값만이다(해석 5 — 지운 정의의 옛 값은 싣지 않는다). */
	record MyFields(List<ProfileField> fields, @Schema(implementation = Map.class) Map<String, Object> values) {
	}

	/** 받을 칸은 이것 하나다 — 본문의 id·email·역할 등은 읽지 않는다(P2G-5). */
	record MyFieldsInput(@Schema(implementation = Map.class) JsonNode customFields) {
	}

	private final JdbcClient jdbc;

	private final JsonMapper json;

	ProfileFieldsController(JdbcClient jdbc, JsonMapper json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	private static List<ProfileField> fields(JdbcClient jdbc) {
		return jdbc.sql(DEFS)
			.query((rs, n) -> new ProfileField(rs.getString("key"), rs.getString("label"), rs.getString("field_type"),
					rs.getBoolean("is_required"), List.of((String[]) rs.getArray("options").getArray())))
			.list();
	}

	/** 가입·내 정보가 값을 검증할 정의. */
	static List<CustomFields.Def> defs(JdbcClient jdbc) {
		return fields(jdbc).stream().map(f -> new CustomFields.Def(f.key(), f.type(), f.required(), f.options())).toList();
	}

	/** 총량 CHECK(users_custom_fields_shape)는 PG 가 잰 jsonb 텍스트 바이트다 — 그 위반만 422 로 바꾸고 다른 무결성 오류는 그대로다. */
	static RuntimeException refusal(DataIntegrityViolationException e) {
		return CustomFields.violates(e, "users_custom_fields_shape") ? new FieldErrors(Map.of("custom_fields", "16,384바이트 이하"))
				: e;
	}

	@PublicApi
	@GetMapping("/api/user-fields")
	@ApiResponse(responseCode = "200", description = "회원 항목 정의(가입·내 정보 폼), 순서·키 순. 회원 값은 싣지 않는다")
	ProfileFieldList list() {
		return new ProfileFieldList(fields(jdbc));
	}

	@SignedIn
	@GetMapping("/api/me/fields")
	@ApiResponse(responseCode = "200", description = "회원 항목 정의와 내 값(지금 정의된 키만)")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@SuppressWarnings("unchecked")
	MyFields mine(@AuthenticationPrincipal Actor actor) {
		String values = jdbc.sql("SELECT COALESCE((SELECT jsonb_object_agg(f.key, u.custom_fields -> f.key) FROM user_fields f "
				+ "WHERE u.custom_fields -> f.key IS NOT NULL), '{}')::text FROM users u WHERE u.id = ?").param(actor.id())
			.query(String.class).single();
		return new MyFields(fields(jdbc), json.readValue(values, Map.class));
	}

	/**
	 * 필수는 병합 결과로 본다 — 지운 정의의 옛 값은 남는다(P2G-4). 쓰기가 0행이면 읽은 뒤에 계정이 꺼진 것이다(401). 칸 검사를 본문 안에서
	 * 하는 까닭은 MeController.displayName 과 같다.
	 */
	@SignedIn
	@PostMapping("/api/me/fields")
	@ApiResponse(responseCode = "204", description = "저장됨. 정의에 없는 키는 조용히 버린다", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문을 읽을 수 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함·쓰는 사이 계정이 꺼짐", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.custom_fields(객체가 아님·16,384바이트 초과)·errors['custom_fields.<키>'](필수·형)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> save(@RequestBody MyFieldsInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		Optional<String> existing = jdbc.sql("SELECT custom_fields::text FROM users WHERE id = ? AND is_active")
			.param(actor.id()).query(String.class).optional();
		if (existing.isEmpty()) {
			return signedOut(request);
		}
		String merged = CustomFields.merge(defs(jdbc), in.customFields(), (ObjectNode) json.readTree(existing.get()), true)
			.toString();
		int rows;
		try {
			rows = jdbc.sql("UPDATE users SET custom_fields = CAST(? AS jsonb), updated_at = now() WHERE id = ? AND is_active")
				.params(merged, actor.id()).update();
		}
		catch (DataIntegrityViolationException e) {
			throw refusal(e);
		}
		if (rows == 0) {
			return signedOut(request);
		}
		return ResponseEntity.noContent().build();
	}

	/** MeController.signedOut 과 같은 몸(다른 패키지라 따로 둔다). */
	private static ResponseEntity<ProblemDetail> signedOut(HttpServletRequest request) {
		HttpSession session = request.getSession(false);
		if (session != null) {
			session.invalidate();
		}
		return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
			.body(ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다"));
	}
}
