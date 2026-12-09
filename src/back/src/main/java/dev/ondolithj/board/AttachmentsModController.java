package dev.ondolithj.board;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.BoardAccess;
import dev.ondolithj.auth.BoardScope;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.RequiresPermission;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.Refused;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * A-309 첨부 관리(2-E2 스펙 6.5, A-308 꼴). 처리기 첫 줄이 「어디에서든 post.moderate」를 보고, 게시판마다의 판정은 술어가 한다 — 목록은 조정
 * 가능 게시판 CTE mb, 삭제는 대상의 조정 술어(ⓐ)와 공개 모드 술어(ⓑ)를 함께 읽는다(1.7). 보이지 않는 대상(ⓒ)은 없는 첨부와 같은 404, 보이는
 * 대상의 범위 밖(ⓑ)은 403 이고 둘 다 attachment.denied 를 남긴다. 요청에 저장 경로를 싣지 않는다 — 경로는 DB 에서만 얻는다. 기록기를
 * 부르므로 @Transactional 을 달지 않는다. 재인증 대상이 아니다(스펙 1.9). 파일 이름은 작업 로그에 남기지 않는다.
 */
@RestController
class AttachmentsModController {

	private static final String PROBLEM = "application/problem+json";

	private static final String DENIED = "권한이 없습니다";

	private static final String HEAD = BoardAccess.ACTOR + BoardAccess.moderatable(Permission.POST_MODERATE);

	private static final String BOARDS = HEAD + " SELECT mb.id, mb.name FROM mb ORDER BY mb.name, mb.id";

	// 조정 모드(스펙 1.2 ②): 상태는 거르지 않고 비밀 조건만 본다. 커서 행도 같은 mb·비밀 조건으로 찾는다 — 아니면 조정할 수 없는 첨부의 id 가
	// 「있으면 더 오래된 행, 없으면 빈 목록」으로 존재를 알린다(A-308 과 같다). 바인드는 binds(actor, board, board, before, before)
	private static final String ITEMS = HEAD + " SELECT t.id, t.post_id, p.title AS post_title, t.original_name, t.byte_size, t.created_at "
			+ "FROM attachments t JOIN posts p ON p.id = t.post_id JOIN mb ON mb.id = p.board_id CROSS JOIN actor a WHERE "
			+ BoardAccess.secretOk("p", "mb.read_secret") + " AND (?::uuid IS NULL OR mb.id = ?::uuid) "
			+ "AND (?::uuid IS NULL OR (t.created_at, t.id) < (SELECT k.created_at, k.id FROM attachments k "
			+ "JOIN posts kp ON kp.id = k.post_id JOIN mb km ON km.id = kp.board_id WHERE k.id = ?::uuid AND "
			+ BoardAccess.secretOk("kp", "km.read_secret") + ")) ORDER BY t.created_at DESC, t.id DESC LIMIT 201";

	// 대상의 ⓐ 조정 술어와 ⓑ 공개 모드 술어. 바인드는 binds(actor, id)
	private static final String CLASSIFY = BoardAccess.ACTOR + " SELECT "
			+ BoardAccess.postModeratable(Permission.POST_MODERATE, "p", "p.board_id") + " AS moderatable, "
			+ BoardAccess.postVisibleOn("p", "p.board_id") + " AS visible "
			+ "FROM attachments t JOIN posts p ON p.id = t.post_id CROSS JOIN actor a WHERE t.id = ?";

	// ⓐ 를 같은 술어로 다시 보며 지운다 — 판정 뒤 그사이 범위 밖이 됐거나 지워졌으면 0행
	private static final String DELETE = BoardAccess.ACTOR + " DELETE FROM attachments t USING posts p, actor a WHERE t.id = ? "
			+ "AND p.id = t.post_id AND " + BoardAccess.postModeratable(Permission.POST_MODERATE, "p", "p.board_id")
			+ " RETURNING t.stored_path, t.post_id";

	/** A-308 의 ModItem 과 스키마 이름이 겹치지 않게 따로 둔다. */
	record AttachmentModItem(UUID id, UUID postId, String postTitle, String name, long size, Instant createdAt) {
	}

	/** boards 는 요청자가 조정할 수 있는 게시판(이름 순). next 는 다음 쪽의 before(이 쪽 마지막 id), 마지막 쪽이면 null. */
	record AttachmentModList(List<CommentsModController.ModBoard> boards, List<AttachmentModItem> items,
			@Schema(nullable = true) UUID next) {
	}

	private record Target(boolean moderatable, boolean visible) {
	}

	private record Gone(String storedPath, UUID postId) {
	}

	private final JdbcClient jdbc;

	private final OperationLog operationLog;

	private final AttachmentFiles files;

	AttachmentsModController(JdbcClient jdbc, OperationLog operationLog, AttachmentFiles files) {
		this.jdbc = jdbc;
		this.operationLog = operationLog;
		this.files = files;
	}

	/** 처리기 첫 줄(스펙 1.5·S-4): 어디에서도 조정하지 못하는 사람은 대상과 무관하게 403 이고 기록하지 않는다. */
	private static void moderator(Actor actor) {
		if (!actor.anyBoard().contains(Permission.POST_MODERATE)) {
			throw new Refused(HttpStatus.FORBIDDEN, DENIED);
		}
	}

	@RequiresPermission(Permission.ADMIN_ACCESS)
	@BoardScope({ Permission.POST_MODERATE, Permission.POST_READ_SECRET })
	@GetMapping("/api/admin/attachments")
	@ApiResponse(responseCode = "200", description = "조정할 수 있는 게시판의 첨부 최신순 200행(숨긴 글 포함, 비밀글은 post.read_secret 이 있을 때). 조정할 수 없는·없는 board 는 빈 목록")
	@ApiResponse(responseCode = "400", description = "board·before 가 UUID 가 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "admin.access 권한 없음·어느 게시판에서도 post.moderate 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	AttachmentModList list(@RequestParam(required = false) UUID board, @RequestParam(required = false) UUID before,
			@AuthenticationPrincipal Actor actor) {
		moderator(actor);
		List<CommentsModController.ModBoard> boards = jdbc.sql(BOARDS).params(BoardAccess.binds(actor))
			.query((rs, n) -> new CommentsModController.ModBoard(rs.getObject("id", UUID.class), rs.getString("name")))
			.list();
		List<AttachmentModItem> items = jdbc.sql(ITEMS).params(BoardAccess.binds(actor, board, board, before, before))
			.query((rs, n) -> new AttachmentModItem(rs.getObject("id", UUID.class), rs.getObject("post_id", UUID.class),
					rs.getString("post_title"), rs.getString("original_name"), rs.getLong("byte_size"),
					rs.getObject("created_at", OffsetDateTime.class).toInstant()))
			.list();
		if (items.size() > 200) {
			return new AttachmentModList(boards, items.subList(0, 200), items.get(199).id());
		}
		return new AttachmentModList(boards, items, null);
	}

	@RequiresPermission(Permission.ADMIN_ACCESS)
	@BoardScope({ Permission.POST_MODERATE, Permission.POST_READ_SECRET, Permission.POST_READ })
	@PostMapping("/api/admin/attachments/{id}/delete")
	@ApiResponse(responseCode = "204", description = "지움. 파일 실물은 커밋 뒤 지운다(실패하면 WARN 만)", content = @Content)
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "admin.access 권한 없음·어느 게시판에서도 post.moderate 없음·CSRF 토큰 없음·보이는 첨부가 범위 밖", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 첨부·보이지 않는 첨부·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> delete(@PathVariable UUID id, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		// 판정 순서(스펙 1.10): 첫 줄 403 → 존재 404 → ⓒ 404·ⓑ 403(+ attachment.denied) → 삭제
		moderator(actor);
		Target t = jdbc.sql(CLASSIFY).params(BoardAccess.binds(actor, id))
			.query((rs, n) -> new Target(rs.getBoolean("moderatable"), rs.getBoolean("visible")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, AttachmentsController.NOT_FOUND));
		if (!t.moderatable()) {
			operationLog.record(actor, Action.ATTACHMENT_DENIED, id.toString(), "scope", ClientIp.of(request));
			throw t.visible() ? new Refused(HttpStatus.FORBIDDEN, DENIED)
					: new Refused(HttpStatus.NOT_FOUND, AttachmentsController.NOT_FOUND);
		}
		Gone gone = jdbc.sql(DELETE).params(BoardAccess.binds(actor, id))
			.query((rs, n) -> new Gone(rs.getString("stored_path"), rs.getObject("post_id", UUID.class)))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, AttachmentsController.NOT_FOUND));
		operationLog.record(actor, Action.ATTACHMENT_DELETE, id.toString(), gone.postId().toString(), ClientIp.of(request));
		files.remove(List.of(gone.storedPath()));
		return ResponseEntity.noContent().build();
	}
}
