package dev.ondolithj.board;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.BoardAccess;
import dev.ondolithj.auth.BoardScope;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.shared.Refused;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * 공개 댓글 P-208(Phase 2 스펙 5.3·5.4). 댓글을 찾는 질의는 ACTOR + READABLE 로 시작하고 부모 글을 bd 와 잇는다 — 게시판 읽기·주소 묶음·
 * 공개 모드(postVisible)가 같은 WHERE 다. 못 읽는 글·없는 글·다른 게시판의 슬러그는 글과 같은 404 다(원문 19 P-208 「같은 응답」).
 */
@RestController
class CommentsController {

	static final String NOT_FOUND = "댓글을 찾을 수 없습니다";

	private static final String PROBLEM = "application/problem+json";

	// 글이 보이면 댓글 수와 무관하게 한 문장이다(P2D-8). 댓글이 없으면 c 가 NULL 인 한 행, 글이 안 보이면 0행이다. 최상위는 작성 순, 답글은
	// 부모 아래 작성 순. 툼스톤은 작성자 이름을 내지 않고(본문은 DB 가 '') 고칠 수도 없다. 이메일은 읽지 않는다(BQ25).
	// ponytail: 쪽을 나누지 않는다(스펙 5.4) — 글 하나에 댓글이 수천이면 나눈다
	private static final String LIST = BoardAccess.ACTOR + BoardAccess.READABLE + " SELECT c.id, c.parent_id, "
			+ "CASE WHEN c.deleted_at IS NULL THEN NULLIF(u.display_name, '') END AS author_name, c.body, c.created_at, c.updated_at, "
			+ "c.deleted_at IS NOT NULL AS deleted, COALESCE(c.author_id = a.uid AND c.deleted_at IS NULL, false) AS can_edit "
			+ "FROM posts p JOIN bd ON bd.id = p.board_id CROSS JOIN actor a LEFT JOIN comments c ON c.post_id = p.id "
			+ "LEFT JOIN comments pc ON pc.id = c.parent_id LEFT JOIN users u ON u.id = c.author_id WHERE p.id = ? AND "
			+ BoardAccess.postVisible("p")
			+ " ORDER BY COALESCE(pc.created_at, c.created_at), COALESCE(pc.id, c.id), c.parent_id IS NOT NULL, c.created_at, c.id";

	/** 작성자만 참이다 — superuser 도 남의 댓글은 공개 화면에서 고치지 않는다(A-308 몫). 툼스톤은 거짓이다. */
	record CommentCan(boolean edit) {
	}

	/** 툼스톤은 deleted 참·body ""·authorName null 이다. */
	record CommentItem(UUID id, @Schema(nullable = true) UUID parentId, @Schema(nullable = true) String authorName, String body,
			Instant createdAt, Instant updatedAt, boolean deleted, CommentCan can) {
	}

	record CommentList(List<CommentItem> items) {
	}

	private final JdbcClient jdbc;

	CommentsController(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@PublicApi
	@BoardScope({ Permission.POST_READ, Permission.POST_READ_SECRET })
	@GetMapping("/api/boards/{slug}/posts/{id}/comments")
	@ApiResponse(responseCode = "200", description = "글의 댓글 전부. 최상위는 작성 순, 답글은 부모 아래 작성 순. 툼스톤은 deleted·빈 본문·이름 null")
	@ApiResponse(responseCode = "404", description = "없는 글·숨긴 글·읽을 수 없는 비밀글·다른 게시판의 슬러그·읽을 수 없는 게시판·UUID 가 아닌 경로(글과 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	CommentList list(@PathVariable String slug, @PathVariable UUID id, @AuthenticationPrincipal Actor actor) {
		if (BoardController.badSlug(slug)) {
			throw new Refused(HttpStatus.NOT_FOUND, PostsController.NOT_FOUND);
		}
		List<CommentItem> rows = jdbc.sql(LIST).params(BoardAccess.binds(actor, slug, id))
			.query((rs, n) -> rs.getObject("id") == null ? null
					: new CommentItem(rs.getObject("id", UUID.class), rs.getObject("parent_id", UUID.class),
							rs.getString("author_name"), rs.getString("body"),
							rs.getObject("created_at", OffsetDateTime.class).toInstant(),
							rs.getObject("updated_at", OffsetDateTime.class).toInstant(), rs.getBoolean("deleted"),
							new CommentCan(rs.getBoolean("can_edit"))))
			.list();
		if (rows.isEmpty()) {
			throw new Refused(HttpStatus.NOT_FOUND, PostsController.NOT_FOUND);
		}
		return new CommentList(rows.stream().filter(Objects::nonNull).toList());
	}
}
