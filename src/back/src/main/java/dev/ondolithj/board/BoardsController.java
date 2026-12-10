package dev.ondolithj.board;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.Reauth;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
 * A-304 게시판 목록·상세, A-305 만들기·수정·삭제(Phase 2 스펙 2.3). 기록기를 부르므로 @Transactional 을 달지 않는다 — 쓰기는
 * TransactionTemplate 안, 기록은 커밋 뒤. 작업 로그 summary 는 DB 의 슬러그나 바뀐 칸 이름만 넣는다. 삭제만 재인증 대상이다(스펙 1.9).
 */
@RestController
class BoardsController {

	private static final String PROBLEM = "application/problem+json";

	private static final String REQUIRED = "필수입니다";

	/** boards.list_style CHECK 와 같다(V17). */
	static final Set<String> LIST_STYLES = Set.of("list", "gallery");

	// 부여 행 수는 그 게시판의 범위 행이다(전역 행은 세지 않는다). 글 수는 상태·비밀을 거르지 않는다 — 삭제 대화상자의 「함께 지워질
	// 글」이다(해석 16). 게시판 수와 관계없이 문장 하나
	private static final String SELECT = "SELECT b.id, b.slug, b.name, b.skin, b.per_page, b.allow_secret, b.allow_comments, b.list_style, b.allow_attachments, "
			+ "(SELECT count(*) FROM role_permissions rp WHERE rp.board_id = b.id) AS grant_count, "
			+ "(SELECT count(*) FROM posts p WHERE p.board_id = b.id) AS post_count FROM boards b ";

	record BoardItem(UUID id, String slug, String name, long grantCount, long postCount) {
	}

	record BoardList(List<BoardItem> items) {
	}

	/** skin 은 저장값 그대로다(편집 폼이 읽는다). */
	record BoardDetail(UUID id, String slug, String name, String skin, int perPage, long grantCount, boolean allowSecret,
			boolean allowComments, String listStyle, boolean allowAttachments, long postCount) {
	}

	/**
	 * 고정 레코드 — 받을 칸만. perPage 가 Integer 면 Jackson 3 이 20.5 를 20 으로 말없이 자른다 — 숫자 꼴로 받아 errors 가 정수만
	 * 통과시킨다(A-204 sort_order 와 같다). allowSecret 의 null 은 거짓, allowComments 의 null 은 참, listStyle 의 null 은 list 다(DB
	 * 기본값, 스펙 5.2·6.2). allowAttachments 의 null 은 거짓이다(2-E2 해석 13).
	 */
	record CreateBoard(String name, String slug, String skin, @Schema(implementation = Integer.class) BigDecimal perPage,
			String preset, Boolean allowSecret, Boolean allowComments, String listStyle, Boolean allowAttachments) {
	}

	/** 201 몸. UsersController.Created 는 admin 패키지 전용이다. */
	record BoardCreated(UUID id) {
	}

	/** 수정 본문 — 만들기에서 preset 을 뺀 칸(프리셋은 생성 시점의 출발점일 뿐이다). allowSecret·allowComments·listStyle·allowAttachments 의 null 은 그대로 둔다(해석 12). */
	record BoardInput(String name, String slug, String skin, @Schema(implementation = Integer.class) BigDecimal perPage,
			Boolean allowSecret, Boolean allowComments, String listStyle, Boolean allowAttachments) {
	}

	/** 넣은 행의 DB 값(작업 로그 summary 는 DB 의 슬러그). */
	private record Made(UUID id, String slug) {
	}

	/** 지운 게시판의 슬러그와 그 게시판 글들의 첨부 경로. */
	private record Gone(String slug, List<String> stored) {
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final OperationLog operationLog;

	private final Reauth reauth;

	private final AttachmentFiles files;

	BoardsController(JdbcClient jdbc, TransactionTemplate tx, OperationLog operationLog, Reauth reauth, AttachmentFiles files) {
		this.jdbc = jdbc;
		this.files = files;
		this.tx = tx;
		this.operationLog = operationLog;
		this.reauth = reauth;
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

	/** null 은 기본값·그대로라 통과한다. 그 밖은 허용 목록 안이어야 한다(대소문자 그대로, 해석 14). */
	private static void badListStyle(String listStyle, Map<String, String> errors) {
		if (listStyle != null && !LIST_STYLES.contains(listStyle)) {
			errors.put("list_style", "사용할 수 없는 목록 모양입니다");
		}
	}

	@AdminPermission(Permission.BOARD_VIEW)
	@GetMapping("/api/admin/boards")
	@ApiResponse(responseCode = "200", description = "모든 게시판(이름 순)과 범위 부여 행 수(0 이면 관리자만 본다)·글 수(숨긴 글·비밀글 포함)")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "board.view 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	BoardList list() {
		return new BoardList(jdbc.sql(SELECT + "ORDER BY b.name, b.slug")
			.query((rs, n) -> new BoardItem(rs.getObject("id", UUID.class), rs.getString("slug"), rs.getString("name"),
					rs.getLong("grant_count"), rs.getLong("post_count")))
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
					rs.getString("skin"), rs.getInt("per_page"), rs.getLong("grant_count"), rs.getBoolean("allow_secret"),
					rs.getBoolean("allow_comments"), rs.getString("list_style"), rs.getBoolean("allow_attachments"),
					rs.getLong("post_count")))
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
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.name·errors.slug·errors.skin·errors.per_page·errors.preset·errors.list_style", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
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
		badListStyle(in.listStyle(), errors);
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		List<Preset.Row> rows = preset.get().rows();
		Made made;
		// 먼저 세지 않는다 — 동시 생성 둘이 다 지나간다. UNIQUE 가 막고, 위반은 롤백된 뒤 여기서 409 로 바꾼다
		try {
			made = tx.execute(s -> {
				Made b = jdbc.sql("INSERT INTO boards (slug, name, skin, per_page, allow_secret, allow_comments, list_style, allow_attachments) "
						+ "VALUES (?, ?, ?, ?, ?, ?, ?, ?) RETURNING id, slug")
					.params(in.slug(), SiteName.strip(in.name()), in.skin(), in.perPage().intValueExact(),
							Boolean.TRUE.equals(in.allowSecret()), !Boolean.FALSE.equals(in.allowComments()),
							in.listStyle() == null ? "list" : in.listStyle(), Boolean.TRUE.equals(in.allowAttachments()))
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

	@AdminPermission(Permission.BOARD_MANAGE)
	@PostMapping("/api/admin/boards/{id}")
	@ApiResponse(responseCode = "204", description = "고침. 범위 부여·메뉴는 그대로다(옛 주소 메뉴는 공개 메뉴에서 빠진다)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "board.manage 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 게시판(입력 검사보다 앞)·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "이미 사용 중인 주소", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.name·errors.slug·errors.skin·errors.per_page·errors.list_style", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> update(@PathVariable UUID id, @RequestBody BoardInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		// 판정 순서(스펙 1.10): 존재 404 → 입력 422 → 409. 페이지 수정과 달리 존재가 먼저다
		if (!jdbc.sql("SELECT EXISTS (SELECT 1 FROM boards WHERE id = ?)").param(id).query(Boolean.class).single()) {
			throw new Refused(HttpStatus.NOT_FOUND, BoardController.NOT_FOUND);
		}
		Map<String, String> errors = errors(in.name(), in.slug(), in.skin(), in.perPage());
		badListStyle(in.listStyle(), errors);
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		String name = SiteName.strip(in.name());
		int perPage = in.perPage().intValueExact();
		Optional<String> changed;
		// 옛 값은 같은 문장의 자기 조인으로 읽는다(FROM 의 o 는 고치기 전 행). 0행이면 그사이 지워졌다. allow_secret·allow_comments·list_style·allow_attachments 가 null 이면 그대로
		try {
			changed = jdbc.sql("UPDATE boards b SET name = ?, slug = ?, skin = ?, per_page = ?, "
					+ "allow_secret = COALESCE(?::boolean, o.allow_secret), allow_comments = COALESCE(?::boolean, o.allow_comments), "
					+ "list_style = COALESCE(?, o.list_style), allow_attachments = COALESCE(?::boolean, o.allow_attachments), updated_at = now() "
					+ "FROM boards o WHERE b.id = ? AND o.id = b.id "
					+ "RETURNING o.name, o.slug, o.skin, o.per_page, o.allow_secret, o.allow_comments, o.list_style, o.allow_attachments")
				.params(name, in.slug(), in.skin(), perPage, in.allowSecret(), in.allowComments(), in.listStyle(), in.allowAttachments(), id)
				.query((rs, n) -> {
					List<String> c = new ArrayList<>();
					if (!rs.getString("name").equals(name)) {
						c.add("name");
					}
					if (!rs.getString("slug").equals(in.slug())) {
						c.add("slug");
					}
					if (!rs.getString("skin").equals(in.skin())) {
						c.add("skin");
					}
					if (rs.getInt("per_page") != perPage) {
						c.add("per_page");
					}
					if (in.allowSecret() != null && rs.getBoolean("allow_secret") != in.allowSecret()) {
						c.add("allow_secret");
					}
					if (in.allowComments() != null && rs.getBoolean("allow_comments") != in.allowComments()) {
						c.add("allow_comments");
					}
					if (in.listStyle() != null && !rs.getString("list_style").equals(in.listStyle())) {
						c.add("list_style");
					}
					if (in.allowAttachments() != null && rs.getBoolean("allow_attachments") != in.allowAttachments()) {
						c.add("allow_attachments");
					}
					return String.join(",", c);
				})
				.optional();
		}
		catch (DuplicateKeyException e) {
			throw new Refused(HttpStatus.CONFLICT, "이미 사용 중인 주소입니다");
		}
		String summary = changed.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, BoardController.NOT_FOUND));
		operationLog.record(actor, Action.BOARD_UPDATE, id.toString(), summary, ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.BOARD_MANAGE)
	@PostMapping("/api/admin/boards/{id}/delete")
	@ApiResponse(responseCode = "204", description = "지움. 범위 부여·글·첨부는 CASCADE 로 함께 가고 첨부 파일 실물은 커밋 뒤 지운다. 메뉴는 건드리지 않는다(BQ24)", content = @Content)
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "board.manage 권한 없음·재인증 필요·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 게시판·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> delete(@PathVariable UUID id, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		reauth.require(request);
		// 메뉴는 읽지도 쓰지도 않는다 — 지운 게시판의 항목은 공개 메뉴 술어(BQ7)가 뺀다. 건수 확인은 화면 대화상자(BQ24)다. 첨부 경로를 같은
		// 트랜잭션에서 모으고 파일 실물은 커밋 뒤 지운다(2-E2 스펙 6.5).
		// 그 게시판 글을 id 순으로 먼저 잠근다(2-F 주 세션 Ruling (나)) — A-307 이 그 글을 다른 게시판으로 옮기는 중이면 커밋을 기다렸다가 옮겨 간
		// 행을 건너뛰고(다시 본 board_id 가 다르다), 뒤의 경로 모으기도 새 스냅숏이라 옮긴 글의 파일을 지우지 않는다. A-307 도 글 행(id 순) → 게시판
		// 차례라 고리가 없고, 올리는 중인 첨부(⑪ 이 글 행을 쥠)도 기다린 뒤 경로 모으기가 본다.
		// ponytail: 잠근 뒤 그 게시판으로 새로 들어온 글(작성·이동)의 첨부 파일은 CASCADE 로 행만 지워지고 파일이 남는다(R2-16 과 같은 고아 파일)
		Gone gone = tx.execute(s -> {
			jdbc.sql("SELECT p.id FROM posts p WHERE p.board_id = ? ORDER BY p.id FOR UPDATE").param(id).query(UUID.class).list();
			List<String> stored = jdbc.sql("SELECT t.stored_path FROM attachments t JOIN posts p ON p.id = t.post_id WHERE p.board_id = ?")
				.param(id).query(String.class).list();
			return jdbc.sql("DELETE FROM boards WHERE id = ? RETURNING slug").param(id).query(String.class).optional()
				.map(slug -> new Gone(slug, stored)).orElse(null);
		});
		if (gone == null) {
			throw new Refused(HttpStatus.NOT_FOUND, BoardController.NOT_FOUND);
		}
		operationLog.record(actor, Action.BOARD_DELETE, id.toString(), gone.slug(), ClientIp.of(request));
		files.remove(gone.stored());
		return ResponseEntity.noContent().build();
	}
}
