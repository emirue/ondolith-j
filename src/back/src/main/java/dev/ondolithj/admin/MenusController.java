package dev.ondolithj.admin;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.LinkCheck;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.SiteName;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
import org.springframework.web.bind.annotation.RestController;

/**
 * A-204 메뉴 관리(1-C4 스펙 4·5절). 기록기를 부르므로 @Transactional 을 달지 않는다 — 쓰기는 TransactionTemplate 안, 기록은 커밋 뒤.
 * 재인증 대상이 아니다(D15:545 일상 편집). 작업 로그에는 제목·링크를 넣지 않는다 — id 만(5.4).
 */
@RestController
class MenusController {

	private static final String PROBLEM = "application/problem+json";

	static final String NOT_FOUND = "메뉴를 찾을 수 없습니다";

	private static final String DEPTH = "메뉴는 10단계까지 둘 수 있습니다";

	// ponytail: 메뉴 전체 100개(1-C4 스펙 4.6) — 큰 사이트에서 모자란다는 보고가 생기면 값을 올린다. 설정으로 빼지 않는다
	static final int MAX_MENUS = 100;

	/**
	 * 고정 레코드 — id·시각 칸이 없다(D86 2.5). 모르는 칸은 읽지 않는다. sortOrder 가 Integer 면 Jackson 3 이 1.5 를 1 로
	 * 말없이 잘랐다(2026-11-25 탐침) — 숫자 꼴로 받아 validate 가 정수만 통과시킨다(스펙 5.2).
	 */
	/**
	 * 트리 쓰기 전역 잠금 키(스펙 4.2). Flyway 의 advisory 키(77431708279161 + int, 12.4.0 바이트코드 확인)와 다르게 골랐다.
	 * ponytail: 전역 잠금 — 메뉴 쓰기가 잦아지면 트리 단위 키로 나눈다
	 */
	static final long TREE_LOCK = 4_160_283_911_507L;

	/** 깊이 10(뿌리 = 1단계, 스펙 4.1). */
	static final int MAX_DEPTH = 10;

	record MenuInput(String title, String url, UUID parentId,
			@Schema(implementation = Integer.class) BigDecimal sortOrder) {
	}

	record MenuItem(UUID id, String title, String url, UUID parentId, int sortOrder) {
	}

	record MenuList(List<MenuItem> items) {
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final OperationLog operationLog;

	MenusController(JdbcClient jdbc, TransactionTemplate tx, OperationLog operationLog) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.operationLog = operationLog;
	}

	/** 칸을 한 번에 모아 검사한다. 틀리면 FieldErrors(422). 링크는 고치지 않는다 — 앞뒤 공백도 문자 집합이 거부한다(5.2). */
	static void validate(MenuInput in) {
		Map<String, String> errors = new HashMap<>();
		SiteName.error(in.title(), 50).ifPresent(m -> errors.put("title", m));
		if (in.url() == null || in.url().isEmpty()) {
			errors.put("url", "필수입니다");
		}
		else if (!LinkCheck.ok(in.url())) {
			errors.put("url", "사용할 수 없는 링크입니다");
		}
		if (in.sortOrder() != null) {
			try {
				in.sortOrder().intValueExact(); // 소수부가 있거나 int 밖이면 던진다 — 값이 바뀌는 변환만 막는다(1.0·1e2 는 받는다)
			}
			catch (ArithmeticException e) {
				errors.put("sort_order", "정수로 입력하세요");
			}
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
	}

	/** 트랜잭션이 끝날 때 풀리는 전역 잠금. 쓰기 트랜잭션의 첫 문장이다(칸 검사는 그 앞, 422 는 잠금 전에 낸다). */
	private void lockTree() {
		jdbc.sql("SELECT pg_advisory_xact_lock(?)").param(TREE_LOCK).query().singleRow();
	}

	/** 전체 행의 id → parent_id(뿌리는 null). 행은 많아야 100개 남짓이다(4.3·4.6). */
	private Map<UUID, UUID> parents() {
		Map<UUID, UUID> parentOf = new HashMap<>();
		jdbc.sql("SELECT id, parent_id FROM menus")
			.query(rs -> {
				parentOf.put(rs.getObject("id", UUID.class), rs.getObject("parent_id", UUID.class));
			});
		return parentOf;
	}

	private static void parentExists(Map<UUID, UUID> parentOf, UUID parentId) {
		if (parentId != null && !parentOf.containsKey(parentId)) {
			throw new FieldErrors(Map.of("parent_id", "없는 상위 메뉴입니다"));
		}
	}

	/**
	 * 새 부모 아래로 두어도 되는지 본다(스펙 4.3 의 4~6). 오류 문구 또는 null. id 는 추가면 null. 바꾸는 항목 주변만 본다 — DB 를
	 * 직접 고쳐 생긴 순환이 다른 항목의 쓰기를 막지 않게 방문 집합으로 끊는다.
	 */
	static String parentError(Map<UUID, UUID> parentOf, UUID id, UUID parentId) {
		int d = 0; // 새 부모의 깊이(부모가 없으면 0)
		Set<UUID> seen = new HashSet<>();
		for (UUID p = parentId; p != null; p = parentOf.get(p)) {
			if (p.equals(id)) {
				return "자기 자신이나 하위 메뉴를 상위 메뉴로 지정할 수 없습니다";
			}
			if (!seen.add(p) || ++d > MAX_DEPTH) {
				return DEPTH;
			}
		}
		int h = 1; // 대상의 서브트리 높이 — 추가는 새 잎 하나
		if (id != null) {
			Map<UUID, List<UUID>> kids = new HashMap<>();
			parentOf.forEach((c, p) -> {
				if (p != null) {
					kids.computeIfAbsent(p, k -> new ArrayList<>()).add(c);
				}
			});
			h = 0;
			Set<UUID> below = new HashSet<>(Set.of(id));
			for (List<UUID> level = List.of(id); !level.isEmpty(); h++) {
				List<UUID> next = new ArrayList<>();
				for (UUID n : level) {
					for (UUID k : kids.getOrDefault(n, List.of())) {
						if (below.add(k)) {
							next.add(k);
						}
					}
				}
				level = next;
			}
		}
		return d + h > MAX_DEPTH ? DEPTH : null;
	}

	private static void parentOk(Map<UUID, UUID> parentOf, UUID id, UUID parentId) {
		parentExists(parentOf, parentId);
		String error = parentError(parentOf, id, parentId);
		if (error != null) {
			throw new FieldErrors(Map.of("parent_id", error));
		}
	}

	private static int sortOrder(MenuInput in) {
		return in.sortOrder() == null ? 0 : in.sortOrder().intValueExact();
	}

	@AdminPermission(Permission.MENU_MANAGE)
	@GetMapping("/api/admin/menus")
	@ApiResponse(responseCode = "200", description = "전체 행, 평면. sort_order, created_at, id 순. 트리 모양은 화면이 만든다")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "menu.manage 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	MenuList list() {
		return new MenuList(jdbc.sql("SELECT id, title, url, parent_id, sort_order FROM menus ORDER BY sort_order, created_at, id")
			.query(MenuItem.class)
			.list());
	}

	@AdminPermission(Permission.MENU_MANAGE)
	@PostMapping("/api/admin/menus")
	@ApiResponse(responseCode = "201", description = "만듦")
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "menu.manage 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.title·errors.url·errors.sort_order(정수가 아니거나 int 밖), 없는 상위 메뉴는 errors.parent_id, 100개 상한은 errors.title", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<UsersController.Created> create(@RequestBody MenuInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		validate(in);
		UUID id = tx.execute(status -> {
			lockTree();
			Map<UUID, UUID> parentOf = parents();
			// 추가에만 건다 — DB 를 직접 고쳐 넘긴 상태에서도 수정·삭제로 줄일 수 있게(4.6)
			if (parentOf.size() >= MAX_MENUS) {
				throw new FieldErrors(Map.of("title", "메뉴는 100개까지 둘 수 있습니다"));
			}
			parentOk(parentOf, null, in.parentId());
			return jdbc.sql("INSERT INTO menus (title, url, parent_id, sort_order) VALUES (?, ?, ?, ?) RETURNING id")
				.params(SiteName.strip(in.title()), in.url(), in.parentId(), sortOrder(in))
				.query(UUID.class)
				.single();
		});
		operationLog.record(actor, Action.MENU_CREATE, id.toString(), "", ClientIp.of(request));
		return ResponseEntity.status(HttpStatus.CREATED).body(new UsersController.Created(id));
	}

	@AdminPermission(Permission.MENU_MANAGE)
	@PostMapping("/api/admin/menus/{id}")
	@ApiResponse(responseCode = "204", description = "고침. 같은 항목을 둘이 고치면 나중 저장이 이긴다", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "menu.manage 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 메뉴·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류(대상 조회보다 앞). errors.title·errors.url·errors.sort_order(정수가 아니거나 int 밖), 없는 상위 메뉴는 errors.parent_id", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> update(@PathVariable UUID id, @RequestBody MenuInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		validate(in);
		tx.executeWithoutResult(status -> {
			lockTree();
			Map<UUID, UUID> parentOf = parents();
			if (!parentOf.containsKey(id)) {
				throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
			}
			parentOk(parentOf, id, in.parentId());
			jdbc.sql("UPDATE menus SET title = ?, url = ?, parent_id = ?, sort_order = ?, updated_at = now() WHERE id = ?")
				.params(SiteName.strip(in.title()), in.url(), in.parentId(), sortOrder(in), id)
				.update();
		});
		operationLog.record(actor, Action.MENU_UPDATE, id.toString(), "", ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.MENU_MANAGE)
	@PostMapping("/api/admin/menus/{id}/delete")
	@ApiResponse(responseCode = "204", description = "지움. 하위 메뉴도 함께 지운다", content = @Content)
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "menu.manage 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 메뉴·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> delete(@PathVariable UUID id, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		// 트랜잭션 안에 둔다 — 트리 잠금(4.2)이 이 트랜잭션에 붙는다. 하위는 FK CASCADE 가 지운다. 기록은 지운 부모 한 줄
		tx.executeWithoutResult(status -> {
			lockTree();
			if (jdbc.sql("DELETE FROM menus WHERE id = ?").param(id).update() == 0) {
				throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
			}
		});
		operationLog.record(actor, Action.MENU_DELETE, id.toString(), "", ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}
}
