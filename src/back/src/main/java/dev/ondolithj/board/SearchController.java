package dev.ondolithj.board;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.BoardAccess;
import dev.ondolithj.auth.BoardScope;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.shared.ApiErrors;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 통합 검색 P-212(Phase 2 스펙 7.2·7.3). 「모든 게시판 가운데 읽을 수 있는 것」 bd 를 게시판마다 한 번 판정하고(글 행마다 canOn 을 돌리지 않는다),
 * 건수·쪽 두 문장이 같은 bd JOIN·공개 모드 술어·검색 술어를 쓴다 — 읽은 뒤 Java 에서 거르지 않으므로 숨긴 글·읽을 수 없는 비밀글·읽을 수 없는
 * 게시판의 글은 결과·건수·요약 어디에도 없다(BQ2 (라)·BQ28). 최신순이고 고정 글을 앞에 두지 않는다. 요약은 평문 앞 150자이고 하이라이트는 없다.
 * <p>
 * 한도는 IP 마다 분당 public-read-ip 이고 글 목록·상품 목록과 한 키다(4-B 스펙 PB-3). 입력 검사보다 앞이라 422 도 센다.
 * ponytail: 흔한 낱말의 비용은 IP 를 여럿 쓰면 그대로다 — 앞단 WAF(4-F)가 잇는다.
 */
@RestController
class SearchController {

	/** 쪽 크기(원문 handler_search.go 의 기본값). 요청에서 받지 않는다. */
	static final int PER_PAGE = 20;

	private static final String PROBLEM = "application/problem+json";

	private static final String HEAD = BoardAccess.ACTOR + BoardAccess.readable("TRUE");

	private static final String MATCHED = " FROM posts p JOIN bd ON bd.id = p.board_id CROSS JOIN actor a ";

	private static final String WHERE = "WHERE " + BoardAccess.postVisible("p") + " AND " + SearchTerms.MATCH;

	/** 상한 + 1 에서 멈추는 건수. 바인드는 binds(actor, tsquery). */
	static final String COUNT = HEAD + " SELECT count(*) FROM (SELECT 1" + MATCHED + WHERE + " LIMIT " + (SearchTerms.CAP + 1)
			+ ") k";

	/** 한 쪽. 글쓴이 이름은 표시 이름이 비었거나 지워졌으면 NULL 이고 이메일은 읽지 않는다. 바인드는 binds(actor, tsquery, limit, offset). */
	static final String PAGE = HEAD + " SELECT bd.slug, bd.name, p.id, p.title, left(p.body, 150) AS snippet, "
			+ "NULLIF(u.display_name, '') AS author_name, p.created_at" + MATCHED + "LEFT JOIN users u ON u.id = p.author_id " + WHERE
			+ " ORDER BY p.created_at DESC, p.id DESC LIMIT ? OFFSET ?";

	record SearchItem(String boardSlug, String boardName, UUID id, String title, String snippet,
			@Schema(nullable = true) String authorName, Instant createdAt) {
	}

	/** capped 는 맞는 글이 10,000 을 넘어 total 이 상한일 때 참이다. */
	record SearchList(List<SearchItem> items, long total, boolean capped, long page, long lastPage) {
	}

	private final JdbcClient jdbc;

	// 상한이 없는 분당 제한기(@Primary, 4-B 스펙 PB-7)
	private final RateLimiter limiter;

	private final RateLimitProperties limits;

	SearchController(JdbcClient jdbc, RateLimiter limiter, RateLimitProperties limits) {
		this.jdbc = jdbc;
		this.limiter = limiter;
		this.limits = limits;
	}

	@PublicApi
	@BoardScope({ Permission.POST_READ, Permission.POST_READ_SECRET })
	@GetMapping("/api/search")
	@ApiResponse(responseCode = "200", description = "읽을 수 있는 게시판의 공개 모드 글 가운데 제목·본문에 낱말이 모두 든 것(접두), 최신순 20개씩. 건수는 10,000 에서 멈춘다(capped). page 는 고쳐 받는다")
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.q(글자·숫자 낱말이 없음 — 빈 값·공백·연산자만)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "IP 의 분당 공개 읽기 한도(검색·글 목록·상품 목록 합산, 입력 검사보다 앞). Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	SearchList search(@RequestParam(required = false) String q, @RequestParam(required = false) String page,
			@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		ApiErrors.within(limiter.hit("read-ip:" + ClientIp.key(request), limits.publicReadIp()));
		// 낱말이 없으면 질의를 보내지 않는다. 질의는 둘(건수·쪽)이고 결과 수와 무관하다(NFR-105)
		String terms = SearchTerms.tsquery(q).orElseThrow(() -> new FieldErrors(Map.of("q", "검색어를 입력하세요")));
		long n = jdbc.sql(COUNT).params(BoardAccess.binds(actor, terms)).query(Long.class).single();
		long total = Math.min(n, SearchTerms.CAP);
		long lastPage = Math.max(1, (total + PER_PAGE - 1) / PER_PAGE);
		long current = PostsController.page(page, lastPage);
		List<SearchItem> items = jdbc.sql(PAGE).params(BoardAccess.binds(actor, terms, PER_PAGE, (current - 1) * PER_PAGE))
			.query((rs, i) -> new SearchItem(rs.getString("slug"), rs.getString("name"), rs.getObject("id", UUID.class),
					rs.getString("title"), rs.getString("snippet"), rs.getString("author_name"),
					rs.getObject("created_at", OffsetDateTime.class).toInstant()))
			.list();
		return new SearchList(items, total, n > SearchTerms.CAP, current, lastPage);
	}
}
