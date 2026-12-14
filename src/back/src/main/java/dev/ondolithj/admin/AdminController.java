package dev.ondolithj.admin;

import org.springframework.http.ProblemDetail;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Content;
import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.BoardAccess;
import dev.ondolithj.auth.BoardScope;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.RequiresPermission;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 관리자 트리의 문(스펙 6절). 1-B 가 셸 내용을 채운다. /api/admin/** 는 모두 admin.access 를 요구한다. */
@RestController
@RequiresPermission(Permission.ADMIN_ACCESS)
class AdminController {

	private static final String PROBLEM = "application/problem+json";

	/**
	 * A-101 최근 글(3-J 스펙 PJ-5): 통합 검색과 같은 머리·술어 — 읽을 수 있는 게시판의 공개 모드 글만, 최신 다섯. 바인드는 binds(actor).
	 * ponytail: 게시판을 건너는 created_at 색인이 없어 읽을 수 있는 발행 글을 모두 정렬한다 — 글이 많아 느려지면 색인(새 번호)
	 */
	private static final String DASHBOARD = BoardAccess.ACTOR + BoardAccess.readable("TRUE")
			+ " SELECT bd.slug AS board_slug, p.id, p.title, NULLIF(u.display_name, '') AS author_name, p.created_at "
			+ "FROM posts p JOIN bd ON bd.id = p.board_id CROSS JOIN actor a LEFT JOIN users u ON u.id = p.author_id WHERE "
			+ BoardAccess.postVisible("p") + " ORDER BY p.created_at DESC, p.id DESC LIMIT 5";

	/** 작성자 이름은 표시 이름이 비었거나 계정이 지워졌으면 NULL 이다. 이메일은 읽지 않는다. */
	record DashboardPost(String boardSlug, UUID id, String title, @Schema(nullable = true) String authorName,
			Instant createdAt) {
	}

	record Dashboard(List<DashboardPost> posts) {
	}

	private final JdbcClient jdbc;

	AdminController(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@GetMapping("/api/admin")
	@ApiResponse(responseCode = "200", description = "관리자 셸(1-B 가 채운다)")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "admin.access 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	Map<String, Object> shell() {
		return Map.of();
	}

	@BoardScope({ Permission.POST_READ, Permission.POST_READ_SECRET })
	@GetMapping("/api/admin/dashboard")
	@ApiResponse(responseCode = "200", description = "대시보드 최근 글: 요청자가 읽을 수 있는 게시판의 공개 모드 글(숨김·남의 비밀글 제외 — 비밀글은 작성자·post.read_secret 에게 보인다) 최신 다섯")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "admin.access 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	Dashboard dashboard(@AuthenticationPrincipal Actor actor) {
		return new Dashboard(jdbc.sql(DASHBOARD).params(BoardAccess.binds(actor))
			.query((rs, i) -> new DashboardPost(rs.getString("board_slug"), rs.getObject("id", UUID.class), rs.getString("title"),
					rs.getString("author_name"), rs.getObject("created_at", OffsetDateTime.class).toInstant()))
			.list());
	}
}
