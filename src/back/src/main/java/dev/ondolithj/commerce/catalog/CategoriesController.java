package dev.ondolithj.commerce.catalog;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.SiteName;
import dev.ondolithj.shared.Slug;
import dev.ondolithj.shared.Tree;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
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
 * A-509 카테고리 관리(3-A1 스펙 3절·A1-10~A1-13). 판정 순서·잠금은 A-204 메뉴와 같고 트리 판정은 shared/Tree 다.
 * 기록기를 부르므로 @Transactional 을 달지 않는다 — 쓰기는 TransactionTemplate 안, 기록은 커밋 뒤. 재인증 대상이 아니다(스펙 6절).
 * ponytail: 쓰기마다 전체 id, parent_id 를 읽는다(개수 상한 없음, R-9) — 수천 개가 되면 부모 사슬만 읽는 질의로 바꾼다.
 */
@RestController
class CategoriesController {

	private static final String PROBLEM = "application/problem+json";

	static final String NOT_FOUND = "카테고리를 찾을 수 없습니다";

	private static final String CYCLE = "자기 자신이나 하위 카테고리를 상위 카테고리로 지정할 수 없습니다";

	private static final String DEPTH = "카테고리는 10단계까지 둘 수 있습니다";

	/**
	 * 트리 쓰기 전역 잠금 키(스펙 A1-10). 메뉴의 TREE_LOCK(4160283911507)·테마의 THEME_LOCK(5310146273921)·Flyway 의 advisory
	 * 키(77431708279161 + int)와 다르다.
	 */
	static final long CATEGORY_LOCK = 6_734_812_590_143L;

	record CategoryItem(UUID id, String name, String slug, UUID parentId, int sortOrder) {
	}

	record CategoryList(List<CategoryItem> items) {
	}

	/** 만들기 본문. sortOrder 는 숫자 꼴로 받아 정수만 통과시킨다(메뉴와 같다 — Integer 면 1.5 가 1 로 잘린다). */
	record CategoryInput(String name, String slug, UUID parentId,
			@Schema(implementation = Integer.class) BigDecimal sortOrder) {
	}

	/** 고치기 본문. slug 칸이 없다 — 주소는 공개 URL 이라 만든 뒤 바꾸지 않는다(A1-11). */
	record CategoryUpdate(String name, UUID parentId, @Schema(implementation = Integer.class) BigDecimal sortOrder) {
	}

	/** UsersController.Created 와 같은 이름·칸이라 OpenAPI 스키마 하나로 합쳐진다(그쪽은 admin 패키지 밖에서 쓸 수 없다). */
	record Created(UUID id) {
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final OperationLog operationLog;

	CategoriesController(JdbcClient jdbc, TransactionTemplate tx, OperationLog operationLog) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.operationLog = operationLog;
	}

	/** 이름·순서 칸 검사. 슬러그는 만들기만 본다. */
	private static Map<String, String> errors(String name, BigDecimal sortOrder) {
		Map<String, String> errors = new HashMap<>();
		SiteName.error(name, 100).ifPresent(m -> errors.put("name", m));
		if (sortOrder != null) {
			try {
				sortOrder.intValueExact(); // 소수부가 있거나 int 밖이면 던진다
			}
			catch (ArithmeticException e) {
				errors.put("sort_order", "정수로 입력하세요");
			}
		}
		return errors;
	}

	private static int sortOrder(BigDecimal v) {
		return v == null ? 0 : v.intValueExact();
	}

	/** 트랜잭션이 끝날 때 풀리는 전역 잠금. 쓰기 트랜잭션의 첫 문장이다(칸 검사는 그 앞, 422 는 잠금 전에 낸다). */
	private void lock() {
		jdbc.sql("SELECT pg_advisory_xact_lock(?)").param(CATEGORY_LOCK).query().singleRow();
	}

	private Map<UUID, UUID> parents() {
		Map<UUID, UUID> parentOf = new HashMap<>();
		jdbc.sql("SELECT id, parent_id FROM categories")
			.query(rs -> {
				parentOf.put(rs.getObject("id", UUID.class), rs.getObject("parent_id", UUID.class));
			});
		return parentOf;
	}

	private static void parentOk(Map<UUID, UUID> parentOf, UUID id, UUID parentId) {
		if (parentId != null && !parentOf.containsKey(parentId)) {
			throw new FieldErrors(Map.of("parent_id", "없는 상위 카테고리입니다"));
		}
		Tree.Problem problem = Tree.parentError(parentOf, id, parentId);
		if (problem != null) {
			throw new FieldErrors(Map.of("parent_id", problem == Tree.Problem.CYCLE ? CYCLE : DEPTH));
		}
	}

	@AdminPermission(Permission.PRODUCT_MANAGE)
	@GetMapping("/api/admin/shop/categories")
	@ApiResponse(responseCode = "200", description = "전체 행, 평면. sort_order, created_at, id 순. 트리 모양은 화면이 만든다")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "product.manage 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	CategoryList list() {
		return new CategoryList(jdbc
			.sql("SELECT id, name, slug, parent_id, sort_order FROM categories ORDER BY sort_order, created_at, id")
			.query(CategoryItem.class)
			.list());
	}

	@AdminPermission(Permission.PRODUCT_MANAGE)
	@PostMapping("/api/admin/shop/categories")
	@ApiResponse(responseCode = "201", description = "만듦")
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "product.manage 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "이미 사용 중인 주소", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.name·errors.slug·errors.sort_order(정수가 아니거나 int 밖)·errors.parent_id(없는 상위·순환·10단계 초과)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Created> create(@RequestBody CategoryInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		Map<String, String> errors = errors(in.name(), in.sortOrder());
		Slug.error(in.slug()).ifPresent(m -> errors.put("slug", m));
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		UUID id;
		try {
			id = tx.execute(status -> {
				lock();
				parentOk(parents(), null, in.parentId());
				return jdbc.sql("INSERT INTO categories (name, slug, parent_id, sort_order) VALUES (?, ?, ?, ?) RETURNING id")
					.params(SiteName.strip(in.name()), in.slug(), in.parentId(), sortOrder(in.sortOrder()))
					.query(UUID.class)
					.single();
			});
		}
		catch (DuplicateKeyException e) {
			throw new Refused(HttpStatus.CONFLICT, "이미 사용 중인 주소입니다");
		}
		operationLog.record(actor, Action.CATEGORY_CREATE, id.toString(), in.slug(), ClientIp.of(request));
		return ResponseEntity.status(HttpStatus.CREATED).body(new Created(id));
	}

	@AdminPermission(Permission.PRODUCT_MANAGE)
	@PostMapping("/api/admin/shop/categories/{id}")
	@ApiResponse(responseCode = "204", description = "고침. 주소(slug)는 바꾸지 않는다", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "product.manage 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 카테고리·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류(대상 조회보다 앞). errors.name·errors.sort_order·errors.parent_id(없는 상위·순환·10단계 초과)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> update(@PathVariable UUID id, @RequestBody CategoryUpdate in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		Map<String, String> errors = errors(in.name(), in.sortOrder());
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		String slug = tx.execute(status -> {
			lock();
			Map<UUID, UUID> parentOf = parents();
			if (!parentOf.containsKey(id)) {
				throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
			}
			parentOk(parentOf, id, in.parentId());
			return jdbc.sql("UPDATE categories SET name = ?, parent_id = ?, sort_order = ?, updated_at = now() WHERE id = ? "
					+ "RETURNING slug")
				.params(SiteName.strip(in.name()), in.parentId(), sortOrder(in.sortOrder()), id)
				.query(String.class)
				.single();
		});
		operationLog.record(actor, Action.CATEGORY_UPDATE, id.toString(), slug, ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.PRODUCT_MANAGE)
	@PostMapping("/api/admin/shop/categories/{id}/delete")
	@ApiResponse(responseCode = "204", description = "지움", content = @Content)
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "product.manage 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 카테고리·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "하위 카테고리(3-A2 부터 상품 연결도)가 있음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> delete(@PathVariable UUID id, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		String slug;
		try {
			slug = tx.execute(status -> {
				lock();
				return jdbc.sql("DELETE FROM categories WHERE id = ? RETURNING slug")
					.param(id)
					.query(String.class)
					.optional()
					.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
			});
		}
		// RESTRICT 위반(23503·23001 — 원문 store.go 도 둘 다 받는다). 다른 무결성 오류는 500 그대로
		catch (DataIntegrityViolationException e) {
			if (e.getMostSpecificCause() instanceof SQLException x && Set.of("23503", "23001").contains(x.getSQLState())) {
				throw new Refused(HttpStatus.CONFLICT, "상품이나 하위 카테고리가 있는 카테고리는 삭제할 수 없습니다");
			}
			throw e;
		}
		operationLog.record(actor, Action.CATEGORY_DELETE, id.toString(), slug, ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}
}
