package dev.ondolithj.commerce.order;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.commerce.catalog.Options;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.SiteName;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.postgresql.util.PSQLException;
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

/**
 * A-207 약관 추가·목록, P-411 약관 보기(3-C 스펙 C-20·C-23, 2.6). 약관은 추가만 한다 — 고치기·지우기는 V23 트리거가 막고, 잘못 넣은 버전은
 * retired_at 폐기 표시(SQL 로만, R-11)로 시행 중에서 뺀다. 기록기를 부르므로 @Transactional 을 달지 않는다.
 */
@RestController
class TermsController {

	private static final String PROBLEM = "application/problem+json";

	/** ApiErrors 의 경로 형식 불량 404 와 같은 글자 — 시행 전·없음·UUID 아님이 같은 몸이다. */
	static final String NOT_FOUND = "찾을 수 없습니다";

	/**
	 * 시행 중: 폐기 아닌 행 가운데 종류마다 시행 시각이 가장 늦은 하나(폐기 조건은 DISTINCT ON 앞이다). now() 는 트랜잭션 시작 시각이라 잠금을
	 * 기다린 주문이 그사이 시행된 버전을 놓친다 — clock_timestamp() 다(독립 검토 M-4, 3-C 실측 10).
	 */
	static final String IN_FORCE = "SELECT DISTINCT ON (kind) id, kind, version, is_required FROM terms "
			+ "WHERE effective_at <= clock_timestamp() AND retired_at IS NULL ORDER BY kind, effective_at DESC";

	static final int BODY_MAX = 20_000;

	/** 본문은 평문이다. 탭·줄바꿈 밖의 제어 문자(NUL 등)만 막는다. */
	private static final Pattern BODY_CONTROL = Pattern.compile("[\\p{Cc}&&[^\\t\\n\\r]]");

	record TermsView(UUID id, String kind, String version, String body, Instant effectiveAt, boolean isRequired) {
	}

	record TermsItem(UUID id, String kind, String version, String body, Instant effectiveAt, boolean isRequired,
			boolean inForce, @Schema(nullable = true) Instant retiredAt) {
	}

	/** 추가 본문. 시행 시각이 없거나 null 이면 저장 시각이다. */
	record TermsInput(String kind, String version, String body, @Schema(nullable = true) Instant effectiveAt, Boolean isRequired) {
	}

	record TermsCreated(UUID id) {
	}

	/** 시행 중 한 행(주문서·주문 생성이 쓴다). */
	record TermsChoice(UUID id, String kind, String version, boolean isRequired) {
	}

	private final JdbcClient jdbc;

	private final OperationLog operationLog;

	TermsController(JdbcClient jdbc, OperationLog operationLog) {
		this.jdbc = jdbc;
		this.operationLog = operationLog;
	}

	static List<TermsChoice> inForce(JdbcClient jdbc) {
		return jdbc.sql(IN_FORCE).query(TermsChoice.class).list();
	}

	private static Instant instant(ResultSet rs, String column) throws SQLException {
		OffsetDateTime t = rs.getObject(column, OffsetDateTime.class);
		return t == null ? null : t.toInstant();
	}

	@PublicApi
	@GetMapping("/api/shop/terms/{id}")
	@ApiResponse(responseCode = "200", description = "시행된 버전(지난 버전·폐기된 버전 포함 — 동의 이력이 가리킨다). 본문은 평문")
	@ApiResponse(responseCode = "404", description = "시행 전·없는 약관·UUID 가 아닌 경로(같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	TermsView view(@PathVariable UUID id) {
		return jdbc.sql("SELECT id, kind, version, body, effective_at, is_required FROM terms WHERE id = ? "
				+ "AND effective_at <= clock_timestamp()")
			.param(id)
			.query((rs, n) -> new TermsView(rs.getObject("id", UUID.class), rs.getString("kind"), rs.getString("version"),
					rs.getString("body"), instant(rs, "effective_at"), rs.getBoolean("is_required")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@GetMapping("/api/admin/shop/terms")
	@ApiResponse(responseCode = "200", description = "모든 버전(본문 포함), 종류·시행 시각 내림차순. in_force 는 종류마다 하나, retired_at 은 폐기 시각")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	List<TermsItem> list() {
		Set<UUID> live = inForce(jdbc).stream().map(TermsChoice::id).collect(Collectors.toSet());
		return jdbc.sql("SELECT id, kind, version, body, effective_at, is_required, retired_at FROM terms ORDER BY kind, effective_at DESC")
			.query((rs, n) -> {
				UUID id = rs.getObject("id", UUID.class);
				return new TermsItem(id, rs.getString("kind"), rs.getString("version"), rs.getString("body"),
						instant(rs, "effective_at"), rs.getBoolean("is_required"), live.contains(id), instant(rs, "retired_at"));
			})
			.list();
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@PostMapping("/api/admin/shop/terms")
	@ApiResponse(responseCode = "201", description = "추가함(고치기·지우기 없음)")
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름(시행 시각이 ISO-8601 이 아님 등)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "같은 종류·버전이 있음, 또는 같은 종류에 시행 시각이 같은 버전이 있음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.kind(50자)·errors.version(20자)·errors.body(20,000자, 탭·줄바꿈 밖 제어 문자)·errors.effective_at(지금 이전)·errors.is_required(필수)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<TermsCreated> create(@RequestBody TermsInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		// 「이용약관」과 「이용약관 」·NFD 가 두 종류가 되지 않게 맞춘 값으로 판정·저장한다(독립 검토 I-5)
		String kind = Options.nfc(in.kind());
		String version = Options.nfc(in.version());
		Map<String, String> errors = new HashMap<>();
		SiteName.error(kind, 50).ifPresent(m -> errors.put("kind", m));
		SiteName.error(version, 20).ifPresent(m -> errors.put("version", m));
		bodyError(in.body()).ifPresent(m -> errors.put("body", m));
		if (in.isRequired() == null) {
			errors.put("is_required", "필수입니다");
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		UUID id;
		try {
			// 소급은 DB CHECK(terms_no_backdate)가 막는다 — 앱 시계와 DB 시계를 견주지 않는다
			id = jdbc.sql("INSERT INTO terms (kind, version, body, effective_at, is_required) "
					+ "VALUES (?, ?, ?, COALESCE(?::timestamptz, now()), ?) RETURNING id")
				.params(kind, version, in.body(),
						in.effectiveAt() == null ? null : OffsetDateTime.ofInstant(in.effectiveAt(), ZoneOffset.UTC), in.isRequired())
				.query(UUID.class)
				.single();
		}
		catch (DataIntegrityViolationException e) {
			if (violates(e, "23505", "terms_kind_version_key")) {
				throw new Refused(HttpStatus.CONFLICT, "같은 버전이 이미 있습니다");
			}
			if (violates(e, "23505", "terms_kind_effective_key")) {
				throw new Refused(HttpStatus.CONFLICT, "같은 종류에 시행 시각이 같은 버전이 있습니다");
			}
			if (violates(e, "23514", "terms_no_backdate")) {
				throw new FieldErrors(Map.of("effective_at", "시행 시각은 지금 이후여야 합니다"));
			}
			throw e;
		}
		operationLog.record(actor, Action.TERMS_CREATE, id.toString(), kind + " " + version, ClientIp.of(request));
		return ResponseEntity.status(HttpStatus.CREATED).body(new TermsCreated(id));
	}

	/** 평문 1~20,000 코드 포인트(DB length 와 같은 셈). 앞뒤를 떼어 저장하지 않지만, 공백·탭·줄바꿈만이면 빈 본문이다. */
	private static Optional<String> bodyError(String body) {
		if (body == null || body.trim().isEmpty()) {
			return Optional.of("필수입니다");
		}
		if (BODY_CONTROL.matcher(body).find()) {
			return Optional.of("쓸 수 없는 문자가 있습니다");
		}
		return body.codePointCount(0, body.length()) > BODY_MAX ? Optional.of("20,000자 이하") : Optional.empty();
	}

	/** ProductsController.violates 와 같은 몸(다른 패키지의 package-private 이라 부를 수 없다). */
	private static boolean violates(DataIntegrityViolationException e, String state, String constraint) {
		return e.getMostSpecificCause() instanceof PSQLException x && state.equals(x.getSQLState())
				&& x.getServerErrorMessage() != null && constraint.equals(x.getServerErrorMessage().getConstraint());
	}
}
