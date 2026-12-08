package dev.ondolithj.board;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.BoardAccess;
import dev.ondolithj.auth.BoardScope;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.RichText;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 공개 글 목록·보기(Phase 2 스펙 3.3·3.4). 모든 질의가 ACTOR + READABLE(슬러그의 읽을 수 있는 게시판 bd)로 시작하고 글을 bd 와 잇는다 — 게시판
 * 읽기·주소 묶음·공개 모드(postVisible)가 같은 WHERE 다. 읽은 뒤 Java 에서 거르지 않는다(건수로 존재가 샌다). 없음·못 읽음·다른 게시판의 슬러그는
 * 같은 404 이고 403 은 없다.
 */
@RestController
class PostsController {

	static final String NOT_FOUND = "글을 찾을 수 없습니다";

	private static final String PROBLEM = "application/problem+json";

	private static final String HEAD = BoardAccess.ACTOR + BoardAccess.READABLE;

	private static final String VISIBLE = " FROM posts p JOIN bd ON bd.id = p.board_id CROSS JOIN actor a WHERE "
			+ BoardAccess.postVisible("p");

	private static final String PER_PAGE = HEAD + " SELECT bd.per_page FROM bd";

	private static final String COUNT = HEAD + " SELECT count(*)" + VISIBLE;

	// 글쓴이 이름은 표시 이름이 비었거나 글쓴이가 지워졌으면 NULL 이다. 이메일은 읽지 않는다(BQ25)
	private static final String VIEW = HEAD + " SELECT p.id, p.title, p.body_html, NULLIF(u.display_name, '') AS author_name, "
			+ "p.created_at, p.updated_at, p.view_count, p.is_pinned, p.is_secret, COALESCE(p.author_id = a.uid, false) AS can_edit "
			+ "FROM posts p JOIN bd ON bd.id = p.board_id CROSS JOIN actor a LEFT JOIN users u ON u.id = p.author_id "
			+ "WHERE p.id = ? AND " + BoardAccess.postVisible("p");

	private static final Pattern DIGITS = Pattern.compile("[0-9]+");

	/** 정렬 허용 목록. ORDER BY 조각은 이 상수에서만 온다 — 요청 문자열을 SQL 에 넣지 않는다. 고정 글이 맨 앞이다. */
	enum Sort {

		LATEST("p.created_at DESC, p.id DESC"), VIEWS("p.view_count DESC, p.id DESC"), TITLE("p.title, p.id");

		private final String key;

		// 지연 조인(스펙 3.4): 안쪽이 부분 인덱스만 읽어 id 를 고르고, 바깥이 posts·users 를 잇는다. 바인드는 binds(actor, slug, limit, offset)
		private final String sql;

		Sort(String key) {
			this.key = key;
			this.sql = HEAD + " SELECT p.id, p.title, NULLIF(u.display_name, '') AS author_name, p.created_at, p.view_count, "
					+ "p.is_pinned, p.is_secret FROM (SELECT p.id" + VISIBLE + " ORDER BY " + orderBy() + " LIMIT ? OFFSET ?) k "
					+ "JOIN posts p ON p.id = k.id LEFT JOIN users u ON u.id = p.author_id ORDER BY " + orderBy();
		}

		String orderBy() {
			return "p.is_pinned DESC, " + key;
		}

		/** latest·views·title 이 아니면(대소문자 포함) 최신순이다 — 오류가 아니라 고쳐 받는다. */
		static Sort of(String raw) {
			return switch (raw) {
				case "views" -> VIEWS;
				case "title" -> TITLE;
				case null, default -> LATEST;
			};
		}
	}

	/**
	 * 쪽은 고쳐 받는다(S-9): ASCII 숫자만 수로 읽고 [1, lastPage] 로 자른다. 19자리 이상은 long 밖일 수 있어 마지막 쪽이다. 그 밖(빈 값·+2·-1·
	 * 1.5·1e3·전각 숫자)은 1쪽 — Long.parseLong 은 +2 와 전각 숫자를 받아 주므로 먼저 꼴을 본다.
	 */
	static long page(String raw, long lastPage) {
		if (raw == null || !DIGITS.matcher(raw).matches()) {
			return 1;
		}
		return raw.length() > 18 ? lastPage : Math.clamp(Long.parseLong(raw), 1, lastPage);
	}

	record PostItem(UUID id, String title, @Schema(nullable = true) String authorName, Instant createdAt, int viewCount,
			boolean pinned, boolean secret) {
	}

	record PostList(List<PostItem> items, long total, long page, long lastPage) {
	}

	/** 작성자만 참이다 — superuser 도 남의 글은 공개 화면에서 고치지 않는다(A-307 몫). */
	record PostCan(boolean edit) {
	}

	record PostDetail(UUID id, String title, String bodyHtml, @Schema(nullable = true) String authorName, Instant createdAt,
			Instant updatedAt, int viewCount, boolean pinned, boolean secret, PostCan can) {
	}

	private final JdbcClient jdbc;

	PostsController(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	private static Instant instant(ResultSet rs, String column) throws SQLException {
		return rs.getObject(column, OffsetDateTime.class).toInstant();
	}

	@PublicApi
	@BoardScope({ Permission.POST_READ, Permission.POST_READ_SECRET })
	@GetMapping("/api/boards/{slug}/posts")
	@ApiResponse(responseCode = "200", description = "공개 모드 글 한 쪽. 고정 글이 먼저다. sort 는 latest·views·title(밖이면 latest), page 는 고쳐 받는다(1 미만·정수가 아니면 1, 마지막 너머면 마지막)")
	@ApiResponse(responseCode = "404", description = "없는 게시판·읽을 수 없는 게시판·형식이 틀린 슬러그(모두 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	PostList list(@PathVariable String slug, @RequestParam(required = false) String page,
			@RequestParam(required = false) String sort, @AuthenticationPrincipal Actor actor) {
		if (BoardController.badSlug(slug)) {
			throw new Refused(HttpStatus.NOT_FOUND, BoardController.NOT_FOUND);
		}
		// 질의 셋(게시판·건수·쪽)이고 글 수와 무관하다(NFR-105). ponytail: 건수는 요청마다 센다(BQ20) — 큰 게시판에서 느리면 게시판별로 기억한다
		int perPage = jdbc.sql(PER_PAGE).params(BoardAccess.binds(actor, slug)).query(Integer.class).optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, BoardController.NOT_FOUND));
		long total = jdbc.sql(COUNT).params(BoardAccess.binds(actor, slug)).query(Long.class).single();
		long lastPage = Math.max(1, (total + perPage - 1) / perPage);
		long current = page(page, lastPage);
		List<PostItem> items = jdbc.sql(Sort.of(sort).sql)
			.params(BoardAccess.binds(actor, slug, perPage, (current - 1) * perPage))
			.query((rs, n) -> new PostItem(rs.getObject("id", UUID.class), rs.getString("title"), rs.getString("author_name"),
					instant(rs, "created_at"), rs.getInt("view_count"), rs.getBoolean("is_pinned"), rs.getBoolean("is_secret")))
			.list();
		return new PostList(items, total, current, lastPage);
	}

	@PublicApi
	@BoardScope({ Permission.POST_READ, Permission.POST_READ_SECRET })
	@GetMapping("/api/boards/{slug}/posts/{id}")
	@ApiResponse(responseCode = "200", description = "글 하나. body_html 은 내보낼 때 다시 정화한다. can.edit 은 작성자만")
	@ApiResponse(responseCode = "404", description = "없는 글·숨긴 글·읽을 수 없는 비밀글·다른 게시판의 슬러그·읽을 수 없는 게시판·UUID 가 아닌 경로(존재를 가르지 않는다)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	PostDetail view(@PathVariable String slug, @PathVariable UUID id, @AuthenticationPrincipal Actor actor) {
		if (BoardController.badSlug(slug)) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		return jdbc.sql(VIEW).params(BoardAccess.binds(actor, slug, id))
			.query((rs, n) -> new PostDetail(rs.getObject("id", UUID.class), rs.getString("title"),
					RichText.clean(rs.getString("body_html")), rs.getString("author_name"), instant(rs, "created_at"),
					instant(rs, "updated_at"), rs.getInt("view_count"), rs.getBoolean("is_pinned"), rs.getBoolean("is_secret"),
					new PostCan(rs.getBoolean("can_edit"))))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
	}
}
