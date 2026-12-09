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
import dev.ondolithj.shared.SiteName;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * A-308 댓글 관리(Phase 2 스펙 5.3·5.4). 처리기 첫 줄이 「어디에서든 comment.moderate」를 보고(S-4), 게시판마다의 판정은 술어가 한다 — 목록은
 * 조정 가능 게시판 CTE mb, 동작은 대상마다 조정 술어(ⓐ)와 공개 모드 술어(ⓑ)를 함께 읽는다(1.7). 보이지 않는 대상(ⓒ)은 없는 댓글과 같은
 * 404, 보이는 대상의 범위 밖(ⓑ)은 403 이고 둘 다 comment.denied 를 남긴다. 기록기를 부르므로 @Transactional 을 달지 않는다 — 일괄 삭제는
 * TransactionTemplate 하나, 기록은 커밋 뒤. 재인증 대상이 아니다(스펙 1.9).
 */
@RestController
class CommentsModController {

	private static final String PROBLEM = "application/problem+json";

	private static final String DENIED = "권한이 없습니다";

	private static final String IDS = "댓글을 1~100개 고르세요";

	private static final String HEAD = BoardAccess.ACTOR + BoardAccess.moderatable(Permission.COMMENT_MODERATE);

	private static final String BOARDS = HEAD + " SELECT mb.id, mb.name FROM mb ORDER BY mb.name, mb.id";

	// 조정 모드(스펙 1.2 ②): 상태는 거르지 않고 비밀 조건만 본다. 툼스톤에도 작성자 이름을 보인다(해석 14 — 분쟁 근거), 이메일은 읽지 않는다.
	// 커서 행도 같은 mb·비밀 조건으로 찾는다 — 아니면 조정할 수 없는 댓글의 id 가 「있으면 더 오래된 행, 없으면 빈 목록」으로 존재를 알린다.
	// 바인드는 binds(actor, board, board, before, before).
	// ponytail: (created_at, id) 정렬 인덱스가 없다(원문 30 의 인덱스 셋 그대로) — Phase 끝 측정에서 본다. 커서 행이 그사이 지워지면 그 쪽은
	// 빈 목록이다(화면은 처음으로 돌아가면 된다). 잦으면 (created_at, id) 두 값을 커서로 싣는다
	private static final String ITEMS = HEAD + " SELECT c.id, c.post_id, p.title AS post_title, NULLIF(u.display_name, '') AS author_name, "
			+ "c.body, c.created_at, c.deleted_at IS NOT NULL AS deleted FROM comments c JOIN posts p ON p.id = c.post_id "
			+ "JOIN mb ON mb.id = p.board_id CROSS JOIN actor a LEFT JOIN users u ON u.id = c.author_id WHERE "
			+ BoardAccess.secretOk("p", "mb.read_secret") + " AND (?::uuid IS NULL OR mb.id = ?::uuid) "
			+ "AND (?::uuid IS NULL OR (c.created_at, c.id) < (SELECT k.created_at, k.id FROM comments k "
			+ "JOIN posts kp ON kp.id = k.post_id JOIN mb km ON km.id = kp.board_id WHERE k.id = ?::uuid AND "
			+ BoardAccess.secretOk("kp", "km.read_secret") + ")) ORDER BY c.created_at DESC, c.id DESC LIMIT 101";

	// 대상마다 ⓐ 조정 술어(스펙 1.2 ②)와 ⓑ 공개 모드 술어(①)를 칸으로 읽는다. 「보인다」 = 둘 중 하나. 바인드는 binds(actor, ids)
	static final String CLASSIFY = BoardAccess.ACTOR + " SELECT c.id, c.post_id, c.deleted_at IS NOT NULL AS deleted, "
			+ BoardAccess.postModeratable(Permission.COMMENT_MODERATE, "p", "p.board_id") + " AS moderatable, "
			+ BoardAccess.postVisibleOn("p", "p.board_id") + " AS visible "
			+ "FROM comments c JOIN posts p ON p.id = c.post_id CROSS JOIN actor a WHERE c.id = ANY(?::uuid[]) ORDER BY c.id";

	// 일괄 삭제 1단계(스펙 5.4): 대상 댓글 행만 id 순으로 잠그고(OF c — 글 행은 잠그지 않는다) 같은 결과로 판정한다. id 순이라 A-308 끼리는 고리가
	// 생기지 않는다
	static final String LOCK = CLASSIFY + " FOR UPDATE OF c";

	// 2~4단계는 1단계와 다른 문장이라 새 스냅숏으로 본다 — 1단계가 기다리는 동안 커밋된 답글까지 자식으로 본다. 답글을 먼저 지우므로 같은 요청에
	// 부모와 그 답글 전부가 있으면 부모도 행 삭제다(S-33). 마지막 문장에 남는 행은 자식이 있는 최상위뿐이다. 바인드는 ids 하나
	static final String DELETE_REPLIES = "DELETE FROM comments WHERE id = ANY(?::uuid[]) AND parent_id IS NOT NULL";

	static final String DELETE_LEAVES = "DELETE FROM comments c WHERE c.id = ANY(?::uuid[]) AND c.parent_id IS NULL "
			+ "AND NOT EXISTS (SELECT 1 FROM comments k WHERE k.parent_id = c.id)";

	static final String TOMBSTONE = "UPDATE comments SET deleted_at = now(), body = '' WHERE id = ANY(?::uuid[]) AND deleted_at IS NULL";

	// 툼스톤이 아니고 그사이 범위 밖이 되지 않았을 때만 고친다. body·updated_at 만 바뀐다. 바인드는 binds(actor, body, id)
	private static final String UPDATE = BoardAccess.ACTOR + " UPDATE comments c SET body = ?, updated_at = now() FROM posts p, actor a "
			+ "WHERE c.id = ? AND p.id = c.post_id AND c.deleted_at IS NULL AND "
			+ BoardAccess.postModeratable(Permission.COMMENT_MODERATE, "p", "p.board_id");

	record ModBoard(UUID id, String name) {
	}

	/** 툼스톤은 deleted 참·body "" 이고 작성자 이름은 남는다(해석 14). */
	record ModItem(UUID id, UUID postId, String postTitle, @Schema(nullable = true) String authorName, String body,
			Instant createdAt, boolean deleted) {
	}

	/** boards 는 요청자가 조정할 수 있는 게시판(이름 순). next 는 다음 쪽의 before(이 쪽 마지막 id), 마지막 쪽이면 null. */
	record ModList(List<ModBoard> boards, List<ModItem> items, @Schema(nullable = true) UUID next) {
	}

	/** 일괄 삭제 — 받을 칸만. 1~100개, null 원소·중복 없음. */
	record CommentIds(List<UUID> ids) {
	}

	/** 판정에 쓰는 대상 한 행. */
	private record Target(UUID id, UUID postId, boolean deleted, boolean moderatable, boolean visible) {
	}

	/** 판정(스펙 1.7): 없는 id·ⓒ 가 하나라도 있으면 404, 아니면 ⓑ 가 하나라도 있으면 403. 404 가 403 보다 앞이다(S-29). */
	private record Verdict(HttpStatus refusal, List<Target> targets) {
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final OperationLog operationLog;

	CommentsModController(JdbcClient jdbc, TransactionTemplate tx, OperationLog operationLog) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.operationLog = operationLog;
	}

	/** 처리기 첫 줄(스펙 1.5·S-4): 어디에서도 조정하지 못하는 사람은 대상과 무관하게 403 이고 기록하지 않는다(원문 19 A-308). */
	private static void moderator(Actor actor) {
		if (!actor.anyBoard().contains(Permission.COMMENT_MODERATE)) {
			throw new Refused(HttpStatus.FORBIDDEN, DENIED);
		}
	}

	private static Verdict judge(List<Target> targets, int asked) {
		if (targets.size() < asked || targets.stream().anyMatch(t -> !t.moderatable() && !t.visible())) {
			return new Verdict(HttpStatus.NOT_FOUND, targets);
		}
		return new Verdict(targets.stream().anyMatch(t -> !t.moderatable()) ? HttpStatus.FORBIDDEN : null, targets);
	}

	private List<Target> classify(String sql, Actor actor, UUID[] ids) {
		return jdbc.sql(sql).params(BoardAccess.binds(actor, (Object) ids))
			.query((rs, n) -> new Target(rs.getObject("id", UUID.class), rs.getObject("post_id", UUID.class),
					rs.getBoolean("deleted"), rs.getBoolean("moderatable"), rs.getBoolean("visible")))
			.list();
	}

	/** 거절이면 커밋 밖에서 범위 밖 대상(ⓑ·ⓒ)마다 comment.denied 한 행을 남기고 던진다. 없는 id 는 행이 없다. */
	private void refuse(Verdict v, Actor actor, String what, HttpServletRequest request) {
		if (v.refusal() == null) {
			return;
		}
		v.targets().stream().filter(t -> !t.moderatable()).forEach(t -> operationLog.record(actor, Action.COMMENT_DENIED,
				t.id().toString(), what + " scope", ClientIp.of(request)));
		throw new Refused(v.refusal(), v.refusal() == HttpStatus.FORBIDDEN ? DENIED : CommentsController.NOT_FOUND);
	}

	@RequiresPermission(Permission.ADMIN_ACCESS)
	@BoardScope({ Permission.COMMENT_MODERATE, Permission.POST_READ_SECRET })
	@GetMapping("/api/admin/comments")
	@ApiResponse(responseCode = "200", description = "조정할 수 있는 게시판의 댓글 최신순 100행(숨긴 글 포함, 비밀글은 post.read_secret 이 있을 때). 조정할 수 없는·없는 board 는 빈 목록")
	@ApiResponse(responseCode = "400", description = "board·before 가 UUID 가 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "admin.access 권한 없음·어느 게시판에서도 comment.moderate 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ModList list(@RequestParam(required = false) UUID board, @RequestParam(required = false) UUID before,
			@AuthenticationPrincipal Actor actor) {
		moderator(actor);
		List<ModBoard> boards = jdbc.sql(BOARDS).params(BoardAccess.binds(actor))
			.query((rs, n) -> new ModBoard(rs.getObject("id", UUID.class), rs.getString("name")))
			.list();
		List<ModItem> items = jdbc.sql(ITEMS).params(BoardAccess.binds(actor, board, board, before, before))
			.query((rs, n) -> new ModItem(rs.getObject("id", UUID.class), rs.getObject("post_id", UUID.class),
					rs.getString("post_title"), rs.getString("author_name"), rs.getString("body"),
					rs.getObject("created_at", OffsetDateTime.class).toInstant(), rs.getBoolean("deleted")))
			.list();
		if (items.size() > 100) {
			return new ModList(boards, items.subList(0, 100), items.get(99).id());
		}
		return new ModList(boards, items, null);
	}

	@RequiresPermission(Permission.ADMIN_ACCESS)
	@BoardScope({ Permission.COMMENT_MODERATE, Permission.POST_READ_SECRET, Permission.POST_READ })
	@PostMapping("/api/admin/comments/delete")
	@ApiResponse(responseCode = "204", description = "지움. 답글과 자식 없는 최상위는 행 삭제, 자식 있는 최상위는 툼스톤. 하나라도 걸리면 아무것도 지우지 않는다", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·ids 원소가 UUID 가 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "admin.access 권한 없음·어느 게시판에서도 comment.moderate 없음·CSRF 토큰 없음·보이는 댓글이 범위 밖", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 댓글·보이지 않는 댓글이 하나라도 있음(403 보다 앞)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.ids(1~100개, null·중복 없음)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> delete(@RequestBody CommentIds in, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		moderator(actor);
		// 봉투(스펙 1.10 예외 ②)는 대상을 찾기 전에 본다. Set.copyOf 는 null 원소에서 NPE 다
		List<UUID> ids = in.ids();
		if (ids == null || ids.isEmpty() || ids.size() > 100 || ids.contains(null) || new HashSet<>(ids).size() != ids.size()) {
			throw new FieldErrors(Map.of("ids", IDS));
		}
		UUID[] arr = ids.toArray(UUID[]::new);
		Verdict v = tx.execute(s -> {
			Verdict judged = judge(classify(LOCK, actor, arr), arr.length);
			if (judged.refusal() != null) {
				s.setRollbackOnly();
				return judged;
			}
			jdbc.sql(DELETE_REPLIES).param(arr).update();
			jdbc.sql(DELETE_LEAVES).param(arr).update();
			jdbc.sql(TOMBSTONE).param(arr).update();
			return judged;
		});
		refuse(v, actor, "delete", request);
		// 조정 경로라 이미 툼스톤이던 것·요청자 자신의 댓글도 남긴다
		v.targets().forEach(t -> operationLog.record(actor, Action.COMMENT_DELETE, t.id().toString(), t.postId().toString(),
				ClientIp.of(request)));
		return ResponseEntity.noContent().build();
	}

	@RequiresPermission(Permission.ADMIN_ACCESS)
	@BoardScope({ Permission.COMMENT_MODERATE, Permission.POST_READ_SECRET, Permission.POST_READ })
	@PostMapping("/api/admin/comments/{id}")
	@ApiResponse(responseCode = "204", description = "고침. body·updated_at 만 바뀌고 작성자는 그대로다. 성공은 작업 로그에 남기지 않는다", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "admin.access 권한 없음·어느 게시판에서도 comment.moderate 없음·CSRF 토큰 없음·보이는 댓글이 범위 밖", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 댓글·보이지 않는 댓글·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "툼스톤(입력 검사보다 앞)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.body(빈 값·쓸 수 없는 문자·2,000자 초과)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> update(@PathVariable UUID id, @RequestBody CommentsController.CommentBody in,
			@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		// 판정 순서(스펙 1.10, 해석 15): 첫 줄 403 → 존재 404·범위 403 → 툼스톤 409 → 입력 422
		moderator(actor);
		UUID[] arr = { id };
		Verdict v = judge(classify(CLASSIFY, actor, arr), 1);
		refuse(v, actor, "update", request);
		if (v.targets().getFirst().deleted()) {
			throw new Refused(HttpStatus.CONFLICT, "삭제된 댓글은 고칠 수 없습니다");
		}
		CommentsController.bodyError(in.body()).ifPresent(m -> {
			throw new FieldErrors(Map.of("body", m));
		});
		// 0행이면 판정 뒤 그사이 지워졌거나 툼스톤·범위 밖이 됐다 — 없는 댓글의 404
		if (jdbc.sql(UPDATE).params(BoardAccess.binds(actor, SiteName.strip(in.body()), id)).update() == 0) {
			throw new Refused(HttpStatus.NOT_FOUND, CommentsController.NOT_FOUND);
		}
		return ResponseEntity.noContent().build();
	}
}
