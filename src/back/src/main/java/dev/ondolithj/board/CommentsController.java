package dev.ondolithj.board;

import com.fasterxml.jackson.annotation.JsonProperty;
import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.BoardAccess;
import dev.ondolithj.auth.BoardScope;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.auth.SignedIn;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.Honeypot;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.SiteName;
import dev.ondolithj.shared.Turnstile;
import dev.ondolithj.shared.Unverified;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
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
 * 공개 댓글 P-208~210(Phase 2 스펙 5.3·5.4). 글 경로의 질의는 ACTOR + READABLE(슬러그의 bd)로, 댓글 id 경로의 질의는 ACTOR + readable(댓글의
 * 글의 게시판)으로 시작하고 부모 글을 bd 와 잇는다 — 게시판 읽기·주소 묶음·공개 모드(postVisible)·소유가 같은 WHERE 다. 못 읽는 글·없는 글·
 * 다른 게시판의 슬러그는 글과 같은 404 다(원문 19 P-208 「같은 응답」). 자기 댓글의 쓰기는 작업 로그를 남기지 않는다(스펙 1.8).
 * ponytail: 작성 확인(WRITABLE)과 INSERT 사이에 글이 숨겨지는 경쟁은 받아들인다(2-B M-2 와 같은 창) — 지워지는 것은 글 FK 가 404 로 막는다.
 */
@RestController
class CommentsController {

	static final String NOT_FOUND = "댓글을 찾을 수 없습니다";

	/** 본문 상한(comments.body CHECK). 코드 포인트로 센다 — DB 의 length(body) 와 같은 단위다. */
	static final int BODY_MAX = 2000;

	private static final String PROBLEM = "application/problem+json";

	private static final String CLOSED = "댓글을 받지 않는 게시판입니다";

	// 공백·보이지 않는 문자(줄바꿈·영폭 공백 포함)만 남으면 비어 있다
	private static final Pattern INVISIBLE = Pattern.compile("[\\p{Z}\\p{C}]*");

	// 줄바꿈·탭 밖의 제어 문자와 짝 없는 서로게이트. NUL 은 PostgreSQL text 가 받지 않아 저장이 500 이 된다(SiteName 의 NUL 사고)
	private static final Pattern BAD = Pattern.compile("[\\p{Cc}&&[^\\t\\n\\r]]|\\p{Cs}");

	private static final String HEAD = BoardAccess.ACTOR + BoardAccess.READABLE;

	// 글이 보이면 댓글 수와 무관하게 한 문장이다(P2D-8). 댓글이 없으면 c 가 NULL 인 한 행, 글이 안 보이면 0행이다. 최상위는 작성 순, 답글은
	// 부모 아래 작성 순. 툼스톤은 작성자 이름을 내지 않고(본문은 DB 가 '') 고칠 수도 없다. 이메일은 읽지 않는다(BQ25).
	// ponytail: 쪽을 나누지 않는다(스펙 5.4) — 글 하나에 댓글이 수천이면 나눈다
	private static final String LIST = HEAD + " SELECT c.id, c.parent_id, "
			+ "CASE WHEN c.deleted_at IS NULL THEN NULLIF(u.display_name, '') END AS author_name, c.body, c.created_at, c.updated_at, "
			+ "c.deleted_at IS NOT NULL AS deleted, COALESCE(c.author_id = a.uid AND c.deleted_at IS NULL, false) AS can_edit "
			+ "FROM posts p JOIN bd ON bd.id = p.board_id CROSS JOIN actor a LEFT JOIN comments c ON c.post_id = p.id "
			+ "LEFT JOIN comments pc ON pc.id = c.parent_id LEFT JOIN users u ON u.id = c.author_id WHERE p.id = ? AND "
			+ BoardAccess.postVisible("p")
			+ " ORDER BY COALESCE(pc.created_at, c.created_at), COALESCE(pc.id, c.id), c.parent_id IS NOT NULL, c.created_at, c.id";

	// 작성이 찾는 글: 주소의 게시판(bd)에서 공개 모드로 보이고 그 게시판의 comment.write 가 있는 글(스펙 5.4). allow_comments 도 글의 게시판
	// 것이다. 0행이면 없는 글과 같은 404. 바인드는 binds(actor, slug, id)
	private static final String WRITABLE = HEAD + " SELECT bd.allow_comments FROM posts p JOIN bd ON bd.id = p.board_id "
			+ "CROSS JOIN actor a WHERE p.id = ? AND " + BoardAccess.postVisible("p") + " AND "
			+ BoardAccess.canOn(Permission.COMMENT_WRITE, "bd.id");

	// 확인과 넣기가 한 문장이다: 부모는 같은 글의 최상위·툼스톤 아닌 댓글이어야 한다(깊이는 이 조건이 막는다). posts 를 잇지 않으므로 0행은
	// 「부모가 틀렸다」뿐이다. 바인드는 post, parent, author, body, parent, parent, post
	private static final String INSERT = "INSERT INTO comments (post_id, parent_id, author_id, body) SELECT ?::uuid, ?::uuid, ?::uuid, ? "
			+ "WHERE ?::uuid IS NULL OR EXISTS (SELECT 1 FROM comments k WHERE k.id = ?::uuid AND k.post_id = ?::uuid "
			+ "AND k.parent_id IS NULL AND k.deleted_at IS NULL) RETURNING id";

	// 댓글 id 경로의 bd: 그 댓글의 글의 게시판(주소에 슬러그가 없다 — 묶음은 댓글 → 글 → 게시판의 FK 그대로, 2-D 계획 해석 4)
	private static final String BY_ID = BoardAccess.ACTOR
			+ BoardAccess.readable("b.id = (SELECT p.board_id FROM comments c JOIN posts p ON p.id = c.post_id WHERE c.id = ?)");

	// 본인의 살아 있는 댓글이고 부모 글이 공개 모드로 보인다(스펙 5.4, 1.7 소유는 SQL 술어). 숨긴 글·못 읽게 된 게시판의 자기 댓글은 행이 없다
	// (S-3). 네 문장이 이 꼬리 하나를 쓴다. 바인드는 binds(actor, id, …, id)
	private static final String OWN = "c.id = ? AND c.author_id = a.uid AND c.deleted_at IS NULL AND p.id = c.post_id "
			+ "AND p.board_id = bd.id AND " + BoardAccess.postVisible("p");

	private static final String FIND_OWN = BY_ID + " SELECT 1 FROM comments c, posts p, bd, actor a WHERE " + OWN;

	private static final String UPDATE_OWN = BY_ID + " UPDATE comments c SET body = ?, updated_at = now() FROM posts p, bd, actor a WHERE "
			+ OWN;

	private static final String DELETE_OWN = BY_ID + " DELETE FROM comments c USING posts p, bd, actor a WHERE " + OWN;

	private static final String TOMBSTONE_OWN = BY_ID
			+ " UPDATE comments c SET deleted_at = now(), body = '' FROM posts p, bd, actor a WHERE " + OWN;

	/** 작성자만 참이다 — superuser 도 남의 댓글은 공개 화면에서 고치지 않는다(A-308 몫). 툼스톤은 거짓이다. */
	record CommentCan(boolean edit) {
	}

	/** 툼스톤은 deleted 참·body ""·authorName null 이다. */
	record CommentItem(UUID id, @Schema(nullable = true) UUID parentId, @Schema(nullable = true) String authorName, String body,
			Instant createdAt, Instant updatedAt, boolean deleted, CommentCan can) {
	}

	record CommentList(List<CommentItem> items) {
	}

	/** 작성 본문 — 받을 칸만(스펙 1.7). post_id·author_id·deleted_at 은 보내도 읽지 않는다. parentId 가 null 이면 최상위다. websiteUrl 은 숨은 칸(6-C), turnstile 은 위젯 토큰(6-G)이다. */
	record CommentInput(String body, @Schema(nullable = true) UUID parentId,
			@JsonProperty(Honeypot.FIELD) @Schema(description = "숨은 칸 — 사람은 비워 둔다. 채우면 422") String websiteUrl,
			@JsonProperty(Turnstile.FIELD) @Schema(description = "Turnstile 위젯 토큰(켜져 있을 때만 본다)") String turnstile) {
	}

	/** 수정 본문 — 본문 하나(parent_id 는 넣은 뒤 바뀌지 않는다). A-308 수정도 쓴다. */
	record CommentBody(String body) {
	}

	record CommentCreated(UUID id) {
	}

	private final JdbcClient jdbc;

	private final Turnstile turnstile;

	CommentsController(JdbcClient jdbc, Turnstile turnstile) {
		this.jdbc = jdbc;
		this.turnstile = turnstile;
	}

	/**
	 * 본문 규칙(스펙 5.4, 2-D 계획 해석 6): 앞뒤 공백을 떼고(저장도 뗀 값), 보이지 않는 문자만이면 「필수입니다」(null 도), 줄바꿈·탭 밖의 제어
	 * 문자·짝 없는 서로게이트는 거부, 코드 포인트로 2,000 이하. SiteName.error 는 줄바꿈을 막고 UTF-16 으로 세서 쓰지 않는다.
	 */
	static Optional<String> bodyError(String raw) {
		String v = SiteName.strip(raw);
		if (INVISIBLE.matcher(v).matches()) {
			return Optional.of("필수입니다");
		}
		if (BAD.matcher(v).find()) {
			return Optional.of("쓸 수 없는 문자가 있습니다");
		}
		return v.codePointCount(0, v.length()) > BODY_MAX ? Optional.of("2,000자 이하") : Optional.empty();
	}

	private static void checkBody(String raw) {
		bodyError(raw).ifPresent(m -> {
			throw new FieldErrors(Map.of("body", m));
		});
	}

	/** 23503 의 제약 이름(V16 이 FK 에 이름을 단다 — 2-D 계획 해석 7). CustomFields.violates 와 같은 꼴이다. */
	private static boolean violates(DataIntegrityViolationException e, String constraint) {
		return e.getMostSpecificCause() instanceof PSQLException x && "23503".equals(x.getSQLState())
				&& x.getServerErrorMessage() != null && constraint.equals(x.getServerErrorMessage().getConstraint());
	}

	private static FieldErrors badParent() {
		return new FieldErrors(Map.of("parent_id", "답글을 달 수 없는 댓글입니다"));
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

	@SignedIn
	@BoardScope({ Permission.POST_READ, Permission.POST_READ_SECRET, Permission.COMMENT_WRITE })
	@PostMapping("/api/boards/{slug}/posts/{id}/comments")
	@ApiResponse(responseCode = "201", description = "씀. 본문은 앞뒤 공백을 떼고 저장한다")
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "이메일 인증 전 계정(인증 필수 켬)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 글·숨긴 글·읽을 수 없는 비밀글·댓글을 쓸 수 없는 게시판·다른 게시판의 슬러그·UUID 가 아닌 경로(글과 같은 몸, 관문보다 앞)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "댓글을 받지 않는 게시판(입력 검사보다 앞)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.body(빈 값·쓸 수 없는 문자·2,000자 초과)·errors.parent_id(같은 글의 살아 있는 최상위 댓글이 아님)·숨은 칸을 채움·Turnstile 토큰 없음·거부(detail 만, errors 없음 — 본문 검사 뒤)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "502", description = "Turnstile 을 확인할 수 없음(Cloudflare 불통·비밀 키 오류) — 저장하지 않는다", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<CommentCreated> create(@PathVariable String slug, @PathVariable UUID id, @RequestBody CommentInput in,
			@AuthenticationPrincipal Actor actor) {
		// 판정 순서(스펙 1.10): 존재 404 → 관문 403 → 상태 409 → 입력 422
		if (BoardController.badSlug(slug)) {
			throw new Refused(HttpStatus.NOT_FOUND, PostsController.NOT_FOUND);
		}
		boolean allowComments = jdbc.sql(WRITABLE).params(BoardAccess.binds(actor, slug, id)).query(Boolean.class).optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, PostsController.NOT_FOUND));
		if (Unverified.blocks(jdbc, actor.id())) {
			throw new Refused(HttpStatus.FORBIDDEN, Unverified.MESSAGE);
		}
		if (!allowComments) {
			throw new Refused(HttpStatus.CONFLICT, CLOSED);
		}
		checkBody(in.body());
		// 숨은 칸(6-C): 본문 검사 뒤, INSERT 앞(원문 P-208). 원문대로 422 다
		if (Honeypot.filled(in.websiteUrl())) {
			throw new Refused(HttpStatus.UNPROCESSABLE_ENTITY, Honeypot.REJECTED);
		}
		// Turnstile(6-G): 숨은 칸 뒤, INSERT 앞(원문 P-208)
		turnstile.check(in.turnstile());
		UUID parent = in.parentId();
		try {
			UUID made = jdbc.sql(INSERT).params(id, parent, actor.id(), SiteName.strip(in.body()), parent, parent, id)
				.query(UUID.class)
				.optional()
				.orElseThrow(CommentsController::badParent);
			return ResponseEntity.status(HttpStatus.CREATED).body(new CommentCreated(made));
		}
		catch (DataIntegrityViolationException e) {
			// 확인 뒤 부모가 지워졌다(A-308 잠금, P2D-13) — 같은 422. 글이 지워졌다 — 없는 글의 404. 다른 무결성 오류는 500 그대로
			if (violates(e, "comments_parent_fk")) {
				throw badParent();
			}
			if (violates(e, "comments_post_fk")) {
				throw new Refused(HttpStatus.NOT_FOUND, PostsController.NOT_FOUND);
			}
			throw e;
		}
	}

	@SignedIn
	@BoardScope({ Permission.POST_READ, Permission.POST_READ_SECRET })
	@PostMapping("/api/comments/{id}")
	@ApiResponse(responseCode = "204", description = "고침. body·updated_at 만 바뀐다", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "남의 댓글·없는 댓글·툼스톤·숨긴 글이나 읽을 수 없는 게시판의 댓글·UUID 가 아닌 경로(모두 같은 몸, 입력 검사보다 앞)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.body", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> update(@PathVariable UUID id, @RequestBody CommentBody in, @AuthenticationPrincipal Actor actor) {
		// 존재 404 → 입력 422. 관문은 부르지 않는다(BQ26 — 작성만)
		if (jdbc.sql(FIND_OWN).params(BoardAccess.binds(actor, id, id)).query(Integer.class).optional().isEmpty()) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		checkBody(in.body());
		// 0행이면 읽은 뒤 그사이 지워지거나 숨겨졌다 — 같은 404
		if (jdbc.sql(UPDATE_OWN).params(BoardAccess.binds(actor, id, SiteName.strip(in.body()), id)).update() == 0) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		return ResponseEntity.noContent().build();
	}

	@SignedIn
	@BoardScope({ Permission.POST_READ, Permission.POST_READ_SECRET })
	@PostMapping("/api/comments/{id}/delete")
	@ApiResponse(responseCode = "204", description = "지움. 답글이 있으면 툼스톤(빈 본문)으로 남고, 없으면 행을 지운다", content = @Content)
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "남의 댓글·없는 댓글·툼스톤·숨긴 글이나 읽을 수 없는 게시판의 댓글·UUID 가 아닌 경로(모두 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> delete(@PathVariable UUID id, @AuthenticationPrincipal Actor actor) {
		// DELETE 를 먼저 하고 자식이 있으면(부모 FK 의 23503) 툼스톤으로 바꾼다 — 확인과 지우기 사이에 답글이 생겨도 500 이 아니다(S-15). 자동 커밋
		// 문장 둘이다: 한 트랜잭션이면 실패한 DELETE 가 뒤 문장을 25P02 로 만든다
		int n;
		try {
			n = jdbc.sql(DELETE_OWN).params(BoardAccess.binds(actor, id, id)).update();
		}
		catch (DataIntegrityViolationException e) {
			if (!violates(e, "comments_parent_fk")) {
				throw e;
			}
			n = jdbc.sql(TOMBSTONE_OWN).params(BoardAccess.binds(actor, id, id)).update();
		}
		if (n == 0) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		return ResponseEntity.noContent().build();
	}
}
