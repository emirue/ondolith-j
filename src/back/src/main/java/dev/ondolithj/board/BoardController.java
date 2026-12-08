package dev.ondolithj.board;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.BoardAccess;
import dev.ondolithj.auth.BoardScope;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.shared.PageTemplates;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.Slug;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * 공개 게시판 정의 GET /api/boards/{slug}(Phase 2 스펙 2.3). 읽을 수 있는 요청자에게만 200 이고, 없음·못 읽음·형식이 틀린 슬러그는 같은
 * 404 다(403 은 존재를 알려 준다). 판정은 질의 하나의 술어(BoardAccess.canOn)다. 익명은 세션이 없어 ActorQuery 를 부르지 않고, 로그인
 * 요청자는 세션 복원의 ActorQuery 한 번이 더해진다(uid·superuser·비활성 세션 거르기 — 스펙 0.2).
 */
@RestController
class BoardController {

	static final String NOT_FOUND = "게시판을 찾을 수 없습니다";

	/** boards.slug CHECK 와 같다. 페이지 슬러그(Slug.valid, 100자)보다 짧다. */
	static final int SLUG_MAX = 64;

	// can_write: 비회원 쓰기는 범위 밖이라 로그인일 때만이다 — 익명에게 post.write 를 줘도 거짓(S-25)
	private static final String BOARD = BoardAccess.ACTOR
			+ " SELECT b.slug, b.name, b.skin, b.per_page, b.allow_secret, (a.uid IS NOT NULL AND "
			+ BoardAccess.canOn(Permission.POST_WRITE, "b.id") + ") AS can_write FROM boards b CROSS JOIN actor a WHERE b.slug = ? AND "
			+ BoardAccess.canOn(Permission.POST_READ, "b.id");

	/** 이 게시판에서 요청자가 할 수 있는 것(공개 화면의 단추). /api/me 의 can 은 「어느 게시판에서든」이라 쓰지 않는다. */
	record BoardCan(boolean write) {
	}

	record PublicBoard(String slug, String name, String skin, int perPage, boolean allowSecret, BoardCan can) {
	}

	private final JdbcClient jdbc;

	BoardController(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** boards.slug CHECK 밖의 슬러그 — DB 에 가지 않고 없는 게시판과 같은 404 를 낸다. */
	static boolean badSlug(String slug) {
		return slug.length() > SLUG_MAX || !Slug.FORMAT.matcher(slug).matches();
	}

	@PublicApi
	@BoardScope({ Permission.POST_READ, Permission.POST_WRITE })
	@GetMapping("/api/boards/{slug}")
	@ApiResponse(responseCode = "200", description = "게시판 정의. skin 은 허용 목록 밖이면 default. can.write 는 로그인 ∧ 이 게시판의 post.write")
	@ApiResponse(responseCode = "404", description = "없는 게시판·읽을 수 없는 게시판·형식이 틀린 슬러그(모두 같은 몸)", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
	PublicBoard board(@PathVariable String slug, @AuthenticationPrincipal Actor actor) {
		// 형식이 틀리면 DB 에 가지 않는다
		if (badSlug(slug)) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		return jdbc.sql(BOARD).params(BoardAccess.binds(actor, slug))
			.query((rs, n) -> new PublicBoard(rs.getString("slug"), rs.getString("name"),
					PageTemplates.orDefault(rs.getString("skin")), rs.getInt("per_page"), rs.getBoolean("allow_secret"),
					new BoardCan(rs.getBoolean("can_write"))))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
	}
}
