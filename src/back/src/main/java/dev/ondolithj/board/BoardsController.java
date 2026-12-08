package dev.ondolithj.board;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.PageTemplates;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.SiteName;
import dev.ondolithj.shared.Slug;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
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

/**
 * A-304 게시판 목록·상세, A-305 만들기(Phase 2 스펙 2.3). 기록기를 부르므로 @Transactional 을 달지 않는다 — 쓰기는 TransactionTemplate
 * 안, 기록은 커밋 뒤. 작업 로그 summary 는 DB 의 슬러그만 넣는다.
 */
@RestController
class BoardsController {

	private static final String PROBLEM = "application/problem+json";

	private static final String REQUIRED = "필수입니다";

	// 부여 행 수는 그 게시판의 범위 행이다(전역 행은 세지 않는다). 게시판 수와 관계없이 문장 하나
	private static final String SELECT = "SELECT b.id, b.slug, b.name, b.skin, b.per_page, "
			+ "(SELECT count(*) FROM role_permissions rp WHERE rp.board_id = b.id) AS grant_count FROM boards b ";

	record BoardItem(UUID id, String slug, String name, long grantCount) {
	}

	record BoardList(List<BoardItem> items) {
	}

	/** skin 은 저장값 그대로다(편집 폼이 읽는다). */
	record BoardDetail(UUID id, String slug, String name, String skin, int perPage, long grantCount) {
	}

	/**
	 * 고정 레코드 — 받을 칸만. perPage 가 Integer 면 Jackson 3 이 20.5 를 20 으로 말없이 자른다 — 숫자 꼴로 받아 errors 가 정수만
	 * 통과시킨다(A-204 sort_order 와 같다).
	 */
	record CreateBoard(String name, String slug, String skin, @Schema(implementation = Integer.class) BigDecimal perPage,
			String preset) {
	}

	/** 201 몸. UsersController.Created 는 admin 패키지 전용이다. */
	record BoardCreated(UUID id) {
	}

	/** 넣은 행의 DB 값(작업 로그 summary 는 DB 의 슬러그). */
	private record Made(UUID id, String slug) {
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final OperationLog operationLog;

	BoardsController(JdbcClient jdbc, TransactionTemplate tx, OperationLog operationLog) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.operationLog = operationLog;
	}

	/**
	 * 만들기·수정이 함께 쓰는 칸 검사(바꿀 수 있는 맵). 슬러그는 고치지 않고(소문자화 없음) 거부하며 페이지 예약어는 보지 않는다 — /board/
	 * 아래라 이름 공간이 따로다(S-8).
	 */
	static Map<String, String> errors(String name, String slug, String skin, BigDecimal perPage) {
		Map<String, String> errors = new HashMap<>();
		SiteName.error(name, 100).ifPresent(m -> errors.put("name", m));
		if (slug == null || slug.isEmpty()) {
			errors.put("slug", REQUIRED);
		}
		else if (slug.length() > BoardController.SLUG_MAX) {
			errors.put("slug", BoardController.SLUG_MAX + "자 이하");
		}
		else if (!Slug.FORMAT.matcher(slug).matches()) {
			errors.put("slug", "소문자·숫자·하이픈만 쓸 수 있습니다");
		}
		if (!PageTemplates.valid(skin)) {
			errors.put("skin", "사용할 수 없는 모양입니다");
		}
		if (perPage == null) {
			errors.put("per_page", REQUIRED);
		}
		else {
			try {
				int n = perPage.intValueExact(); // 소수부가 있거나 int 밖이면 던진다 — 값이 바뀌는 변환만 막는다(20.0·1e1 은 받는다)
				if (n < 1 || n > 100) {
					errors.put("per_page", "1 이상 100 이하");
				}
			}
			catch (ArithmeticException e) {
				errors.put("per_page", "정수로 입력하세요");
			}
		}
		return errors;
	}

	@AdminPermission(Permission.BOARD_VIEW)
	@GetMapping("/api/admin/boards")
	@ApiResponse(responseCode = "200", description = "모든 게시판(이름 순)과 범위 부여 행 수. 0 이면 관리자만 본다")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "board.view 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	BoardList list() {
		return new BoardList(jdbc.sql(SELECT + "ORDER BY b.name, b.slug")
			.query((rs, n) -> new BoardItem(rs.getObject("id", UUID.class), rs.getString("slug"), rs.getString("name"),
					rs.getLong("grant_count")))
			.list());
	}

	@AdminPermission(Permission.BOARD_VIEW)
	@GetMapping("/api/admin/boards/{id}")
	@ApiResponse(responseCode = "200", description = "편집 폼에 넣을 게시판. skin 은 저장값 그대로")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "board.view 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 게시판·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	BoardDetail detail(@PathVariable UUID id) {
		return jdbc.sql(SELECT + "WHERE b.id = ?").param(id)
			.query((rs, n) -> new BoardDetail(rs.getObject("id", UUID.class), rs.getString("slug"), rs.getString("name"),
					rs.getString("skin"), rs.getInt("per_page"), rs.getLong("grant_count")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, BoardController.NOT_FOUND));
	}

	@AdminPermission(Permission.BOARD_MANAGE)
	@PostMapping("/api/admin/boards")
	@ApiResponse(responseCode = "201", description = "만듦. 프리셋의 범위 부여 행을 같은 트랜잭션에서 넣었다")
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "board.manage 권한 없음·CSRF 토큰 없음·프리셋이 넣는 권한을 전역으로 갖지 않음(R4, 칸 검사보다 앞)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "이미 사용 중인 주소", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.name·errors.slug·errors.skin·errors.per_page·errors.preset", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<BoardCreated> create(@RequestBody CreateBoard in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		// R4(BQ14): 프리셋 셋은 같은 다섯 키를 넣는다 — 입력과 무관하므로 칸 검사보다 먼저. 게시판이 아직 없어 target 은 null
		if (!actor.covers(Preset.KEYS)) {
			operationLog.record(actor, Action.BOARD_DENIED, null, "preset r4", ClientIp.of(request));
			throw new Refused(HttpStatus.FORBIDDEN, "잘못된 요청입니다");
		}
		Map<String, String> errors = errors(in.name(), in.slug(), in.skin(), in.perPage());
		Optional<Preset> preset = Preset.ofKey(in.preset());
		if (in.preset() == null) {
			errors.put("preset", REQUIRED);
		}
		else if (preset.isEmpty()) {
			errors.put("preset", "알 수 없는 프리셋입니다");
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		List<Preset.Row> rows = preset.get().rows();
		Made made;
		// 먼저 세지 않는다 — 동시 생성 둘이 다 지나간다. UNIQUE 가 막고, 위반은 롤백된 뒤 여기서 409 로 바꾼다
		try {
			made = tx.execute(s -> {
				Made b = jdbc.sql("INSERT INTO boards (slug, name, skin, per_page) VALUES (?, ?, ?, ?) RETURNING id, slug")
					.params(in.slug(), SiteName.strip(in.name()), in.skin(), in.perPage().intValueExact())
					.query(Made.class)
					.single();
				int n = 0;
				for (Preset.Row r : rows) {
					n += jdbc.sql("INSERT INTO role_permissions (role_id, permission_id, board_id) "
							+ "SELECT r.id, p.id, ? FROM roles r, permissions p WHERE r.key = ? AND p.key = ?")
						.params(b.id(), r.role(), r.permission().key())
						.update();
				}
				// 역할 key 가 바뀐 설치에서 INSERT … SELECT 가 조용히 덜 넣는다 — 게시판째 되돌린다(스펙 2.3 ④, 500)
				if (n != rows.size()) {
					throw new IllegalStateException("프리셋 행 " + rows.size() + "개 중 " + n + "개만 들어갔다");
				}
				return b;
			});
		}
		catch (DuplicateKeyException e) {
			throw new Refused(HttpStatus.CONFLICT, "이미 사용 중인 주소입니다");
		}
		operationLog.record(actor, Action.BOARD_CREATE, made.id().toString(), made.slug(), ClientIp.of(request));
		return ResponseEntity.status(HttpStatus.CREATED).body(new BoardCreated(made.id()));
	}
}
