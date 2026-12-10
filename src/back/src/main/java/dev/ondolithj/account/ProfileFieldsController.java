package dev.ondolithj.account;

import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.shared.CustomFields;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 회원 프로필 항목의 공개 정의(Phase 2 스펙 8.3, 2-G 계획 해석 6). 공개 정의 처리기는 users 를 읽지 않는다 — 응답에 회원 값이 들어갈 길이
 * 없다. Actor 를 받지 않는다(받으면 로그인 요청자마다 세션 복원 질의가 붙는다).
 */
@RestController
class ProfileFieldsController {

	/** 정의 순. 선택지는 넣은 순서 그대로 배열로 읽는다 — 가입 처리기에 JsonMapper 를 넣지 않는다. */
	static final String DEFS = "SELECT key, label, field_type, is_required, "
			+ "ARRAY(SELECT e FROM jsonb_array_elements_text(options) WITH ORDINALITY AS t(e, n) ORDER BY n) AS options "
			+ "FROM user_fields ORDER BY sort_order, key";

	/** 이름이 2-C PublicField(show_in_list 가 있다)와 달라야 OpenAPI 스키마가 합쳐지지 않는다. */
	record ProfileField(String key, String label, String type, boolean required, List<String> options) {
	}

	record ProfileFieldList(List<ProfileField> items) {
	}

	private final JdbcClient jdbc;

	ProfileFieldsController(JdbcClient jdbc) {
		this.jdbc = jdbc;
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

	@PublicApi
	@GetMapping("/api/user-fields")
	@ApiResponse(responseCode = "200", description = "회원 항목 정의(가입·내 정보 폼), 순서·키 순. 회원 값은 싣지 않는다")
	ProfileFieldList list() {
		return new ProfileFieldList(fields(jdbc));
	}
}
