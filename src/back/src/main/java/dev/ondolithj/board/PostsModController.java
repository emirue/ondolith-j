package dev.ondolithj.board;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.BoardAccess;
import dev.ondolithj.auth.BoardScope;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.RequiresPermission;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.Refused;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * A-307 글 관리(Phase 2 스펙 7.2·7.3, A-308·A-309 꼴). 처리기 첫 줄이 「어디에서든 post.moderate」를 보고(S-4), 게시판마다의 판정은 술어가 한다
 * — 목록은 조정 가능 게시판 CTE mb, 동작은 대상 글 행을 id 순으로 잠그며 조정 술어(ⓐ)와 공개 모드 술어(ⓑ)를 함께 읽는다(1.7). 보이지 않는
 * 대상(ⓒ)은 없는 글과 같은 404, 보이는 대상의 범위 밖(ⓑ)은 403 이고 둘 다 post.denied 를 남긴다. 하나라도 걸리면 아무것도 바꾸지 않는다(원문 19
 * A-307 「복수 선택 중 일부만 권한 → 전체 거부」). 기록기를 부르므로 @Transactional 을 달지 않는다 — 동작은 TransactionTemplate 하나, 기록은
 * 커밋 뒤. 재인증 대상이 아니다(스펙 1.9). 제목·본문은 어떤 로그에도 남기지 않는다.
 * <p>
 * 조정 동작은 가리킨 칸만 바꾼다 — updated_at·비밀·고정·상태는 동작의 칸이 아니면 그대로이고, 이미 그 상태인 글도 204 + 기록이다(해석 9).
 * <p>
 * 이동(move)은 원래·대상 양쪽 범위가 있어야 한다(스코프 빠져나가기 방지, R2-13). 원래 쪽은 글의 ⓐ, 대상 게시판은 canOn(post.moderate)이다 — 읽을 수
 * 있지만 조정할 수 없으면 403, 읽지도 못하면 없는 게시판과 같은 404 이고 둘 다 글마다 post.denied(move target_scope)를 남긴다(S-32). 판정 순서는 글
 * 404 → 대상 404 → 글 403 → 대상 403 이고, 범위 밖 사실은 이긴 거절과 무관하게 모두 기록한다. 비밀·커스텀 필드 값·댓글·첨부는 그대로 따라간다(S-12·
 * S-14·S-26). 잠금 차례는 글 행(id 순) → 대상 게시판(UPDATE 의 FK 검사 FOR KEY SHARE)이라 글을 먼저 잠그는 게시판 삭제와 고리가 없다.
 * <p>
 * ponytail: delete 의 CASCADE 는 댓글을 id 순이 아닌 순서로 잠근다 — 같은 댓글을 A-308 이 쥐고 있거나 답글 INSERT 의 FK 검사와 엇갈리면 40P01·500
 * 이다(R2-27 과 같은 부류, 일괄 100개가 창을 넓힌다). 재시도는 없다. 잦아지면 삭제 앞에 그 글들의 댓글을 id 순으로 잠근다.
 */
@RestController
class PostsModController {

	private static final String PROBLEM = "application/problem+json";

	private static final String DENIED = "권한이 없습니다";

	private static final String IDS = "글을 1~100개 고르세요";

	private static final String HEAD = BoardAccess.ACTOR + BoardAccess.moderatable(Permission.POST_MODERATE);

	private static final String BOARDS = HEAD + " SELECT mb.id, mb.name FROM mb ORDER BY mb.name, mb.id";

	// 조정 모드(스펙 1.2 ②): 상태는 거르지 않고(숨긴 글이 보인다) 비밀 조건만 본다. 커서 행도 같은 mb·비밀 조건으로 찾는다 — 아니면 조정할 수
	// 없는 글의 id 가 「있으면 더 오래된 행, 없으면 빈 목록」으로 존재를 알린다(A-308 과 같다). 바인드는 binds(actor, board, board, before, before).
	// ponytail: 「모든 게시판」 쪽은 (created_at, id) 전역 인덱스가 없다(A-308 과 같다) — Phase 끝 측정에서 본다
	private static final String ITEMS = HEAD + " SELECT p.id, p.board_id, p.title, NULLIF(u.display_name, '') AS author_name, "
			+ "p.status, p.is_pinned, p.is_secret, p.created_at FROM posts p JOIN mb ON mb.id = p.board_id CROSS JOIN actor a "
			+ "LEFT JOIN users u ON u.id = p.author_id WHERE " + BoardAccess.secretOk("p", "mb.read_secret")
			+ " AND (?::uuid IS NULL OR mb.id = ?::uuid) AND (?::uuid IS NULL OR (p.created_at, p.id) < (SELECT k.created_at, k.id "
			+ "FROM posts k JOIN mb km ON km.id = k.board_id WHERE k.id = ?::uuid AND " + BoardAccess.secretOk("k", "km.read_secret")
			+ ")) ORDER BY p.created_at DESC, p.id DESC LIMIT 101";

	// 대상 글 행을 id 순으로 잠그며(LockRows 가 Sort 위) ⓐ 조정 술어와 ⓑ 공개 모드 술어를 칸으로 읽는다. id 순이라 A-307 끼리는 고리가 생기지
	// 않고, 그 글에 올리는 중인 첨부(⑪ 이 글 행을 쥠)도 뒤의 경로 모으기가 본다(해석 11·12). 바인드는 binds(actor, ids)
	static final String LOCK = BoardAccess.ACTOR + " SELECT p.id, p.board_id, "
			+ BoardAccess.postModeratable(Permission.POST_MODERATE, "p", "p.board_id") + " AS moderatable, "
			+ BoardAccess.postVisibleOn("p", "p.board_id") + " AS visible FROM posts p CROSS JOIN actor a "
			+ "WHERE p.id = ANY(?::uuid[]) ORDER BY p.id FOR UPDATE OF p";

	// 이동 대상 게시판: 조정(ⓐ)과 읽기(「보인다」)를 칸으로 읽는다. 잠그지 않는다 — 게시판 행은 UPDATE 의 FK 검사만 잡는다(글 행 다음).
	// 바인드는 binds(actor, target)
	private static final String TARGET = BoardAccess.ACTOR + " SELECT "
			+ BoardAccess.canOn(Permission.POST_MODERATE, "b.id") + " AS moderatable, " + BoardAccess.canOn(Permission.POST_READ, "b.id")
			+ " AS visible FROM boards b CROSS JOIN actor a WHERE b.id = ?";

	/** 동작 허용 목록(대소문자 정확히). 원문의 「수정」(edit)은 없다(S-13). */
	private static final Map<String, Action> ACTIONS = Map.of("hide", Action.POST_HIDE, "show", Action.POST_SHOW, "pin",
			Action.POST_PIN, "unpin", Action.POST_UNPIN, "delete", Action.POST_DELETE, "move", Action.POST_MOVE);

	// 적용 문장 — 잠근 행이라 술어를 다시 보지 않는다(A-308 과 같다). 바인드는 ids 하나
	private static final Map<String, String> APPLY = Map.of("hide", "UPDATE posts SET status = 'hidden' WHERE id = ANY(?::uuid[])",
			"show", "UPDATE posts SET status = 'published' WHERE id = ANY(?::uuid[])", "pin",
			"UPDATE posts SET is_pinned = true WHERE id = ANY(?::uuid[])", "unpin",
			"UPDATE posts SET is_pinned = false WHERE id = ANY(?::uuid[])");

	record PostModItem(UUID id, UUID boardId, String title, @Schema(nullable = true) String authorName, String status,
			boolean pinned, boolean secret, Instant createdAt) {
	}

	/** boards 는 요청자가 조정할 수 있는 게시판(이름 순). next 는 다음 쪽의 before(이 쪽 마지막 id), 마지막 쪽이면 null. */
	record PostModList(List<CommentsModController.ModBoard> boards, List<PostModItem> items, @Schema(nullable = true) UUID next) {
	}

	/** 일괄 동작 — 받을 칸만. ids 는 1~100개, null 원소·중복 없음. targetBoardId 는 move 만 읽는다. */
	record PostAction(List<UUID> ids, String action, UUID targetBoardId) {
	}

	/** 판정에 쓰는 대상 한 행(잠근 행). boardId 는 그 글의 지금 게시판이다. */
	private record Target(UUID id, UUID boardId, boolean moderatable, boolean visible) {
	}

	/** 이동 대상 게시판의 판정 칸. */
	private record Dest(boolean moderatable, boolean visible) {
	}

	/**
	 * 트랜잭션의 결과: 거절(null 이면 통과)과 그 몸, 대상, 대상 게시판이 있고 범위 밖인가(move target_scope 를 남긴다), 지운 글의 첨부 경로.
	 */
	private record Done(HttpStatus refusal, String detail, List<Target> targets, boolean destOut, List<String> stored) {
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final OperationLog operationLog;

	private final AttachmentFiles files;

	PostsModController(JdbcClient jdbc, TransactionTemplate tx, OperationLog operationLog, AttachmentFiles files) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.operationLog = operationLog;
		this.files = files;
	}

	/** 처리기 첫 줄(스펙 1.5·S-4): 어디에서도 조정하지 못하는 사람은 대상과 무관하게 403 이고 기록하지 않는다(원문 19 A-307). */
	private static void moderator(Actor actor) {
		if (!actor.anyBoard().contains(Permission.POST_MODERATE)) {
			throw new Refused(HttpStatus.FORBIDDEN, DENIED);
		}
	}

	@RequiresPermission(Permission.ADMIN_ACCESS)
	@BoardScope({ Permission.POST_MODERATE, Permission.POST_READ_SECRET })
	@GetMapping("/api/admin/posts")
	@ApiResponse(responseCode = "200", description = "조정할 수 있는 게시판의 글 최신순 100행(숨긴 글 포함, 비밀글은 post.read_secret 이 있거나 작성자일 때). 조정할 수 없는·없는 board 는 빈 목록")
	@ApiResponse(responseCode = "400", description = "board·before 가 UUID 가 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "admin.access 권한 없음·어느 게시판에서도 post.moderate 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	PostModList list(@RequestParam(required = false) UUID board, @RequestParam(required = false) UUID before,
			@AuthenticationPrincipal Actor actor) {
		moderator(actor);
		// 질의 둘(게시판·글)이고 행 수와 무관하다(P2F-8)
		List<CommentsModController.ModBoard> boards = jdbc.sql(BOARDS).params(BoardAccess.binds(actor))
			.query((rs, n) -> new CommentsModController.ModBoard(rs.getObject("id", UUID.class), rs.getString("name")))
			.list();
		List<PostModItem> items = jdbc.sql(ITEMS).params(BoardAccess.binds(actor, board, board, before, before))
			.query((rs, n) -> new PostModItem(rs.getObject("id", UUID.class), rs.getObject("board_id", UUID.class),
					rs.getString("title"), rs.getString("author_name"), rs.getString("status"), rs.getBoolean("is_pinned"),
					rs.getBoolean("is_secret"), rs.getObject("created_at", OffsetDateTime.class).toInstant()))
			.list();
		if (items.size() > 100) {
			return new PostModList(boards, items.subList(0, 100), items.get(99).id());
		}
		return new PostModList(boards, items, null);
	}

	@RequiresPermission(Permission.ADMIN_ACCESS)
	@BoardScope({ Permission.POST_MODERATE, Permission.POST_READ_SECRET, Permission.POST_READ })
	@PostMapping("/api/admin/posts/action")
	@ApiResponse(responseCode = "204", description = "바꿈. hide·show 는 상태, pin·unpin 은 고정, move 는 게시판만 바꾸고 updated_at 은 그대로다. delete 는 댓글·첨부와 함께 지우고 첨부 파일 실물은 커밋 뒤 지운다. 하나라도 걸리면 아무것도 바꾸지 않는다", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·ids 원소가 UUID 가 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "admin.access 권한 없음·어느 게시판에서도 post.moderate 없음·CSRF 토큰 없음·보이는 글이 범위 밖·이동 대상 게시판을 읽을 수 있지만 조정할 수 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 글·보이지 않는 글이 하나라도 있음, 이동 대상 게시판이 없거나 읽지도 조정하지도 못함·그사이 지워짐(403 보다 앞)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.ids(1~100개, null·중복 없음)·errors.action(hide·show·pin·unpin·delete·move 밖)·errors.target_board_id(move 인데 없음)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> act(@RequestBody PostAction in, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		moderator(actor);
		// 봉투(스펙 1.10 예외 ②)는 대상을 찾기 전에 본다. Map.of 의 get(null) 은 NPE 라 null 을 먼저 거른다
		List<UUID> ids = in.ids();
		String action = in.action();
		Map<String, String> errors = new HashMap<>();
		if (ids == null || ids.isEmpty() || ids.size() > 100 || ids.contains(null) || new HashSet<>(ids).size() != ids.size()) {
			errors.put("ids", IDS);
		}
		if (action == null || !ACTIONS.containsKey(action)) {
			errors.put("action", "알 수 없는 동작입니다");
		}
		// move 가 아닌 동작의 target_board_id 는 읽지 않는다(해석 9)
		UUID dest = in.targetBoardId();
		if ("move".equals(action) && dest == null) {
			errors.put("target_board_id", "옮길 게시판을 고르세요");
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		UUID[] arr = ids.toArray(UUID[]::new);
		boolean moving = action.equals("move");
		Done done;
		try {
			done = tx.execute(s -> {
				List<Target> targets = jdbc.sql(LOCK).params(BoardAccess.binds(actor, (Object) arr))
					.query((rs, n) -> new Target(rs.getObject("id", UUID.class), rs.getObject("board_id", UUID.class),
							rs.getBoolean("moderatable"), rs.getBoolean("visible")))
					.list();
				Dest to = moving ? jdbc.sql(TARGET).params(BoardAccess.binds(actor, dest))
					.query((rs, n) -> new Dest(rs.getBoolean("moderatable"), rs.getBoolean("visible")))
					.optional()
					.orElse(null) : null;
				// 판정(스펙 1.7, S-29·S-32): 글 404(없는 id·ⓒ) → 대상 404(없음·ⓒ) → 글 403(ⓑ) → 대상 403(ⓑ)
				boolean destOut = to != null && !to.moderatable();
				Done judged;
				if (targets.size() < arr.length || targets.stream().anyMatch(t -> !t.moderatable() && !t.visible())) {
					judged = new Done(HttpStatus.NOT_FOUND, PostsController.NOT_FOUND, targets, destOut, List.of());
				}
				else if (moving && (to == null || !to.moderatable() && !to.visible())) {
					judged = new Done(HttpStatus.NOT_FOUND, BoardController.NOT_FOUND, targets, destOut, List.of());
				}
				else if (targets.stream().anyMatch(t -> !t.moderatable()) || destOut) {
					judged = new Done(HttpStatus.FORBIDDEN, DENIED, targets, destOut, List.of());
				}
				else {
					judged = null;
				}
				if (judged != null) {
					s.setRollbackOnly();
					return judged;
				}
				if (action.equals("delete")) {
					// 잠근 뒤에 모으므로 진행 중이던 올리기의 첨부도 본다. 댓글·첨부 행은 CASCADE
					List<String> stored = jdbc.sql("SELECT stored_path FROM attachments WHERE post_id = ANY(?::uuid[])").param(arr)
						.query(String.class).list();
					jdbc.sql("DELETE FROM posts WHERE id = ANY(?::uuid[])").param(arr).update();
					return new Done(null, null, targets, false, stored);
				}
				if (moving) {
					jdbc.sql("UPDATE posts SET board_id = ? WHERE id = ANY(?::uuid[])").params(dest, arr).update();
				}
				else {
					jdbc.sql(APPLY.get(action)).param(arr).update();
				}
				return new Done(null, null, targets, false, List.of());
			});
		}
		catch (DataIntegrityViolationException e) {
			// 판정 뒤 대상 게시판이 지워졌다(FK 검사 23503, 해석 10) — 롤백됐고 없는 게시판의 404. 다른 무결성 오류는 500 그대로
			if (moving && e.getMostSpecificCause() instanceof SQLException x && "23503".equals(x.getSQLState())) {
				throw new Refused(HttpStatus.NOT_FOUND, BoardController.NOT_FOUND);
			}
			throw e;
		}
		if (done.refusal() != null) {
			// 커밋 밖에서 범위 밖 사실마다 한 행: 글(ⓑ·ⓒ)마다 「<동작> scope」, 대상 게시판이 있고 범위 밖이면 있는 글마다 「move target_scope」.
			// 없는 글·없는 게시판은 행이 없다
			done.targets().stream().filter(t -> !t.moderatable()).forEach(t -> operationLog.record(actor, Action.POST_DENIED,
					t.id().toString(), action + " scope", ClientIp.of(request)));
			if (done.destOut()) {
				done.targets().forEach(t -> operationLog.record(actor, Action.POST_DENIED, t.id().toString(), "move target_scope",
						ClientIp.of(request)));
			}
			throw new Refused(done.refusal(), done.detail());
		}
		// 기록이 파일 삭제보다 앞이다(A-309 와 같다). 디스크 실패는 WARN 한 줄이고 DB 를 되돌리지 않는다(S-18)
		done.targets().forEach(t -> operationLog.record(actor, ACTIONS.get(action), t.id().toString(),
				moving ? "from=" + t.boardId() + " to=" + dest : "board=" + t.boardId(), ClientIp.of(request)));
		files.remove(done.stored());
		return ResponseEntity.noContent().build();
	}
}
