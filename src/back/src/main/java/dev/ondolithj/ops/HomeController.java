package dev.ondolithj.ops;

import dev.ondolithj.auth.BoardAccess;
import dev.ondolithj.auth.BoardScope;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.shared.ApiErrors;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.PageTemplates;
import dev.ondolithj.shared.RichText;
import dev.ondolithj.shared.SiteMode;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * P-201 GET /api/home — 홈에 그릴 것(홈 스펙 3절): 관리자가 고른 소개 페이지와, cms 면 최근 글 6개. shop 의 신상품은 코어가 commerce 를
 * import 하지 않으므로(GatingTest) 프런트가 공개 상품 목록(/api/shop/products)의 앞쪽을 쓴다.
 * 세션·권한을 읽지 않는다 — 글은 익명 요청자 기준이라 로그인 쿠키가 있든 없든 응답이 같다. 못 읽는 게시판·숨긴 글·초안·읽을 수 없는 비밀글은
 * 검색(SearchController)과 같은 술어로 질의에서 거르므로 제목도 건수도 새지 않는다.
 * 한도는 IP 마다 분당 public-read-ip 이고 검색·글 목록·상품 목록과 한 키다 — 같은 공개 글 질의를 돌리는 익명 경로라서다.
 */
@RestController
class HomeController {

	/** 원문 homeItems. */
	static final int ITEMS = 6;

	/** 소개 페이지는 /api/pages/{slug} 와 같은 칸이다. 지정이 없거나 발행 페이지가 아니면 null. */
	record Intro(String slug, String title, String bodyHtml, String template) {
	}

	record HomePost(String boardSlug, String boardName, UUID id, String title, Instant createdAt) {
	}

	record Home(@Schema(nullable = true) Intro page, List<HomePost> posts) {
	}

	// 읽을 수 있는 게시판 가운데 익명 기준으로 공개 모드인 글(검색과 같은 조각). 바인드는 binds(null)
	private static final String POSTS = BoardAccess.ACTOR + BoardAccess.readable("TRUE")
			+ " SELECT bd.slug AS board_slug, bd.name AS board_name, p.id, p.title, p.created_at FROM posts p "
			+ "JOIN bd ON bd.id = p.board_id CROSS JOIN actor a WHERE " + BoardAccess.postVisible("p")
			+ " ORDER BY p.created_at DESC, p.id DESC LIMIT " + ITEMS;

	private final JdbcClient jdbc;

	private final SiteMode siteMode;

	private final RateLimiter limiter;

	private final RateLimitProperties limits;

	HomeController(JdbcClient jdbc, SiteMode siteMode, RateLimiter limiter, RateLimitProperties limits) {
		this.jdbc = jdbc;
		this.siteMode = siteMode;
		this.limiter = limiter;
		this.limits = limits;
	}

	@PublicApi
	@BoardScope({ Permission.POST_READ, Permission.POST_READ_SECRET })
	@GetMapping("/api/home")
	@ApiResponse(responseCode = "429", description = "IP 의 분당 공개 읽기 한도(검색·글 목록·상품 목록 합산, 처리기 맨 앞). Retry-After")
	@ApiResponse(responseCode = "200", description = "홈 구성. page 는 지정한 발행 페이지(없으면 null), posts 는 cms 의 익명이 읽을 수 있는 최근 글(6개 이하, shop 은 빈 배열)")
	Home home(HttpServletRequest request) {
		ApiErrors.within(limiter.hit("read-ip:" + ClientIp.key(request), limits.publicReadIp()));
		Intro page = jdbc.sql("SELECT slug, title, body_html, template FROM pages WHERE status = 'published' "
				+ "AND slug = (SELECT value FROM settings WHERE key = 'site.home_page')")
			.query((rs, n) -> new Intro(rs.getString("slug"), rs.getString("title"), RichText.clean(rs.getString("body_html")),
					PageTemplates.orDefault(rs.getString("template"))))
			.optional()
			.orElse(null);
		boolean shop = siteMode == SiteMode.SHOP;
		List<HomePost> posts = shop ? List.of()
				: jdbc.sql(POSTS).params(BoardAccess.binds(null))
					.query((rs, n) -> new HomePost(rs.getString("board_slug"), rs.getString("board_name"),
							rs.getObject("id", UUID.class), rs.getString("title"),
							rs.getObject("created_at", OffsetDateTime.class).toInstant()))
					.list();
		return new Home(page, posts);
	}
}
