package dev.ondolithj.ops;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.BoardAccess;
import dev.ondolithj.auth.BoardScope;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.shared.LinkCheck;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 공개 메뉴 GET /api/menus(1-C4 스펙 4.5·5.3, Phase 2 스펙 2.3 BQ7). 게시판 링크(/board/<slug>) 항목은 요청자가 그 게시판을 읽을 수
 * 있을 때만 남는다(없는 게시판도 뺀다) — 같은 권한이면 같은 바이트다. 판정은 질의 하나의 술어(BoardAccess.canOn)이고, 익명은 세션이 없어
 * ActorQuery 를 부르지 않는다. 절대 주소의 게시판 링크는 판정 밖이다(S-27). 로그를 남기지 않는다(익명 요청이 로그를 키우지 않게).
 */
@RestController
class MenuController {

	/** 깊이 10(뿌리 = 1단계). admin 패키지의 MenusController 와 같은 값이다(그쪽 상수는 패키지 전용). */
	private static final int MAX_DEPTH = 10;

	record MenuNode(String title, @Schema(nullable = true) String url, List<MenuNode> children) {
	}

	record Menus(List<MenuNode> items) {
	}

	private record Row(UUID id, UUID parentId, String title, String url, boolean hidden) {
	}

	/** 링크의 게시판 슬러그(게시판 링크가 아니면 NULL). 첫 묶음이 캡처라 substring 이 슬러그를 돌려준다. */
	private static final String SLUG = "substring(lower(m.url) FROM '^/board/([a-z0-9][a-z0-9-]*)(?:[/?#]|$)')";

	/**
	 * 모든 항목을 가져오고, 게시판 링크인데 없는 게시판이거나 요청자가 읽을 수 없으면 hidden. hidden 항목은 응답에 내보내지 않고(이름·
	 * 존재가 새지 않는다) 그 자식은 부모 자리로 올라온다(원문 A-305 「하위 메뉴를 올림」과 같은 취급).
	 */
	private static final String MENUS = BoardAccess.ACTOR
			+ " SELECT m.id, m.parent_id, m.title, m.url, (" + SLUG + " IS NOT NULL AND NOT (b.id IS NOT NULL AND "
			+ BoardAccess.canOn(Permission.POST_READ, "b.id") + ")) AS hidden"
			+ " FROM menus m CROSS JOIN actor a LEFT JOIN boards b ON b.slug = " + SLUG
			+ " ORDER BY m.sort_order, m.created_at, m.id";

	private final JdbcClient jdbc;

	MenuController(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@PublicApi
	@BoardScope(Permission.POST_READ)
	@GetMapping("/api/menus")
	@ApiResponse(responseCode = "200", description = "중첩 트리. 메뉴가 없으면 빈 items. url 은 내보낼 때 다시 검사해 어긋나면 null")
	Menus menus(@AuthenticationPrincipal Actor actor) {
		// 질의 하나 — 행 수·게시판 링크 수가 늘어도 질의는 늘지 않는다
		List<Row> rows = jdbc.sql(MENUS)
			.params(BoardAccess.binds(actor))
			.query((rs, n) -> new Row(rs.getObject("id", UUID.class), rs.getObject("parent_id", UUID.class),
					rs.getString("title"), rs.getString("url"), rs.getBoolean("hidden")))
			.list();
		Map<UUID, List<Row>> children = new HashMap<>(); // 부모 id(뿌리는 null 키) → 응답 순서의 자식
		for (Row r : rows) {
			children.computeIfAbsent(r.parentId(), k -> new ArrayList<>()).add(r);
		}
		return new Menus(nodes(children, null, 1));
	}

	/**
	 * 뿌리에서 아래로만 내려가므로 뿌리에 닿지 않는 행(DB 를 직접 고쳐 만든 순환과 그 자손)은 저절로 빠진다. 깊이 10 에서 멈춰 끝이
	 * 보장된다. ponytail: 방문 집합은 두지 않는다 — 부모가 하나뿐이라 순환은 뿌리에서 닿을 수 없다(시험이 고정).
	 */
	private static List<MenuNode> nodes(Map<UUID, List<Row>> children, UUID parent, int depth) {
		List<MenuNode> out = new ArrayList<>();
		if (depth > MAX_DEPTH) {
			return out;
		}
		for (Row r : children.getOrDefault(parent, List.of())) {
			if (r.hidden()) {
				out.addAll(nodes(children, r.id(), depth)); // 숨긴 항목은 깊이를 더하지 않고 자식을 그 자리에 올린다
			}
			else {
				out.add(new MenuNode(r.title(), LinkCheck.ok(r.url()) ? r.url() : null, nodes(children, r.id(), depth + 1)));
			}
		}
		return out;
	}
}
