package dev.ondolithj.commerce.catalog;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.commerce.Money;
import dev.ondolithj.commerce.catalog.CategoriesController.CategoryItem;
import dev.ondolithj.commerce.catalog.CategoriesController.Created;
import dev.ondolithj.commerce.catalog.Options.OptionGroup;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.PhotoStore;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.SiteName;
import dev.ondolithj.shared.Slug;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.postgresql.util.PSQLException;
import org.springframework.dao.DataIntegrityViolationException;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-501 상품 목록·A-502 상품 상세(3-A2 스펙 A2-11·A2-12, 3절). 읽기는 product.view, 쓰기는 product.manage 하나다(A2-10).
 * 기록기를 부르므로 @Transactional 을 달지 않는다 — 쓰기는 TransactionTemplate 안이다(스펙 2절).
 */
@RestController
class ProductsController {

	private static final String PROBLEM = "application/problem+json";

	static final String NOT_FOUND = "상품을 찾을 수 없습니다";

	/** 주문 품목이 가리키는 상품·조합은 RESTRICT 라 지울 수 없다(3-C 스펙 C-4, R-23). */
	static final String ORDERED = "주문된 상품은 지울 수 없습니다. 숨기세요";

	static final int PAGE_SIZE = 50;

	record ProductRow(UUID id, String name, String slug, int basePrice, boolean isVisible, UUID imageId, int variantCount,
			long stockTotal) {
	}

	record ProductList(List<ProductRow> items, int page, int pageSize, boolean hasNext) {
	}

	record VariantItem(UUID id, Map<String, String> optionValues, String sku, String barcode, int priceDelta, int stock,
			boolean isVisible, boolean inOptions) {
	}

	record ImageItem(UUID id, int width, int height) {
	}

	/** 편집 화면 전부. categories 는 체크박스를 그릴 전체 카테고리다 — 카테고리 GET 은 product.manage 라 product.view 역할이 부를 수 없다. */
	record ProductDetail(UUID id, String name, String slug, String description, int basePrice, boolean isVisible,
			List<UUID> categoryIds, List<CategoryItem> categories, List<OptionGroup> options, List<VariantItem> variants,
			List<ImageItem> images) {
	}

	/** 만들기 본문. is_visible 칸이 없다 — 새 상품은 늘 숨김이다(R-8). 금액은 숫자 꼴로 받아 정수만 통과시킨다(A2-1). */
	record ProductInput(String name, String slug, String description,
			@Schema(implementation = Integer.class) BigDecimal basePrice, List<UUID> categoryIds) {
	}

	/** 고치기 본문. is_visible 이 빠지면 숨김이다(닫히는 쪽, R-19). 주소는 바꿀 수 있다(R-9). */
	record ProductUpdate(String name, String slug, String description,
			@Schema(implementation = Integer.class) BigDecimal basePrice, Boolean isVisible, List<UUID> categoryIds) {
	}

	// 설명은 평문이다(R-18). 댓글 본문과 같은 규칙: 탭·줄바꿈 밖의 제어 문자와 짝 잃은 대리 문자
	private static final Pattern BAD = Pattern.compile("[\\p{Cc}&&[^\\t\\n\\r]]|\\p{Cs}");

	private static final int DESCRIPTION_MAX = 20_000;

	// 질의 하나(N+1 없음, D86 7.3). 대표 사진은 첫 장, 조합 수·재고 합은 판매 중 조합만. 1-B2 사용자 목록과 같이 한 행 더 읽는다
	private static final String LIST = "SELECT p.id, p.name, p.slug, p.base_price, p.is_visible, "
			+ "(SELECT i.id FROM product_images i WHERE i.product_id = p.id ORDER BY i.created_at, i.id LIMIT 1) AS image_id, "
			+ "(SELECT count(*) FROM product_variants v WHERE v.product_id = p.id AND v.is_visible) AS variant_count, "
			+ "(SELECT coalesce(sum(v.stock), 0) FROM product_variants v WHERE v.product_id = p.id AND v.is_visible) AS stock_total "
			+ "FROM products p WHERE (:pattern = '' OR p.name ILIKE :pattern OR p.slug ILIKE :pattern) "
			+ "AND (CAST(:visible AS boolean) IS NULL OR p.is_visible = CAST(:visible AS boolean)) "
			+ "ORDER BY p.created_at DESC, p.id LIMIT 51 OFFSET :offset";

	// 상세 질의 여섯(D86 7.1). 카테고리는 CategoriesController.list 와 같은 글자 — 같은 칸·같은 차례(화면의 tree 가 차례에 기댄다)
	private static final String PRODUCT = "SELECT id, name, slug, description, base_price, is_visible FROM products WHERE id = ?";

	private static final String CATEGORY_IDS = "SELECT category_id FROM product_categories WHERE product_id = ? ORDER BY category_id";

	static final String OPTIONS = "SELECT name, values FROM product_options WHERE product_id = ? ORDER BY sort_order";

	private static final String VARIANTS = "SELECT id, option_values, sku, barcode, price_delta, stock, is_visible "
			+ "FROM product_variants WHERE product_id = ? ORDER BY created_at, id";

	private static final String IMAGES = "SELECT id, width, height FROM product_images WHERE product_id = ? ORDER BY created_at, id";

	private static final String CATEGORIES = "SELECT id, name, slug, parent_id, sort_order FROM categories ORDER BY sort_order, created_at, id";

	static final TypeReference<Map<String, String>> OPTION_VALUES = new TypeReference<>() {
	};

	private final JdbcClient jdbc;

	private final JsonMapper json;

	private final TransactionTemplate tx;

	private final OperationLog operationLog;

	private final PhotoStore photos;

	ProductsController(JdbcClient jdbc, JsonMapper json, TransactionTemplate tx, OperationLog operationLog, PhotoStore photos) {
		this.jdbc = jdbc;
		this.json = json;
		this.tx = tx;
		this.operationLog = operationLog;
		this.photos = photos;
	}

	/** 만들기·고치기의 칸 검사(스펙 2.1 1). 잠금 전이다. */
	private static void check(String name, String slug, String description, BigDecimal basePrice, List<UUID> categoryIds) {
		Map<String, String> errors = new HashMap<>();
		SiteName.error(name, 200).ifPresent(m -> errors.put("name", m));
		Slug.error(slug).ifPresent(m -> errors.put("slug", m));
		String d = description(description);
		if (d.codePointCount(0, d.length()) > DESCRIPTION_MAX) { // PostgreSQL length() 와 같은 코드 포인트 수
			errors.put("description", "20,000자 이하");
		}
		else if (BAD.matcher(d).find()) {
			errors.put("description", "쓸 수 없는 문자가 있습니다");
		}
		Money.priceError(basePrice, 0, Money.MAX_AMOUNT).ifPresent(m -> errors.put("base_price", m));
		// 빠진 칸이 집합을 조용히 비우지 않게 필수다. 빈 배열이 미분류다(R-19)
		if (categoryIds == null) {
			errors.put("category_ids", "필수입니다");
		}
		else if (categoryIds.contains(null)) {
			errors.put("category_ids", "없는 카테고리입니다");
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
	}

	private static String description(String raw) {
		return raw == null ? "" : raw;
	}

	/**
	 * 카테고리 연결을 보낸 집합으로 바꾼다(A2-5): 빠진 것만 지우고 새 것만 넣는다. 그대로인 연결 행은 건드리지 않아, 그 행의 RESTRICT 검사를
	 * 기다리는 카테고리 지우기와 엇갈려 잠그지 않는다. 바뀐 행이 있으면 참.
	 */
	private boolean replaceCategories(UUID product, List<UUID> categoryIds) {
		UUID[] ids = new LinkedHashSet<>(categoryIds).toArray(UUID[]::new);
		int removed = jdbc.sql("DELETE FROM product_categories WHERE product_id = ? AND category_id <> ALL(?::uuid[])")
			.params(product, ids)
			.update();
		int added = jdbc.sql("INSERT INTO product_categories (product_id, category_id) SELECT ?, unnest(?::uuid[]) "
				+ "ON CONFLICT DO NOTHING")
			.params(product, ids)
			.update();
		return removed + added > 0;
	}

	/** 23505 주소 → 409, 23503 카테고리 → 422. 다른 무결성 오류는 500 그대로다(스펙 2.1 4). */
	private static RuntimeException refusal(DataIntegrityViolationException e) {
		if (violates(e, "23505", "products_slug_key")) {
			return new Refused(HttpStatus.CONFLICT, "이미 사용 중인 주소입니다");
		}
		if (violates(e, "23503", "product_categories_category_fkey")) {
			return new FieldErrors(Map.of("category_ids", "없는 카테고리입니다"));
		}
		return e;
	}

	static boolean violates(DataIntegrityViolationException e, String state, String constraint) {
		return e.getMostSpecificCause() instanceof PSQLException x && state.equals(x.getSQLState())
				&& x.getServerErrorMessage() != null && constraint.equals(x.getServerErrorMessage().getConstraint());
	}

	@AdminPermission(Permission.PRODUCT_VIEW)
	@GetMapping("/api/admin/shop/products")
	@ApiResponse(responseCode = "200", description = "한 쪽(50행), 만든 시각 내림차순. q 는 이름·주소의 일부, visible 은 공개 여부 거르기. 끝을 넘으면 빈 items")
	@ApiResponse(responseCode = "400", description = "page 가 정수가 아님·visible 이 불리언이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "product.view 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "page 가 1 미만·q 가 200자 초과이거나 NUL 이 있음. errors.page·errors.q", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ProductList list(@RequestParam(defaultValue = "1") int page, @RequestParam(required = false) String q,
			@RequestParam(required = false) Boolean visible) {
		String term = q == null ? "" : q.strip();
		if (page < 1) {
			throw new FieldErrors(Map.of("page", "1 이상"));
		}
		if (term.length() > 200) {
			throw new FieldErrors(Map.of("q", "200자 이하"));
		}
		// PostgreSQL text 는 NUL 을 받지 않아 바인드가 500 이 된다(UsersController 와 같다)
		if (term.indexOf('\0') >= 0) {
			throw new FieldErrors(Map.of("q", "쓸 수 없는 문자가 있습니다"));
		}
		String pattern = term.isEmpty() ? "" : "%" + term.replaceAll("[\\\\%_]", "\\\\$0") + "%";
		List<ProductRow> rows = jdbc.sql(LIST).param("pattern", pattern).param("visible", visible)
			.param("offset", (page - 1L) * PAGE_SIZE) // int 곱은 큰 쪽 번호에서 넘친다
			.query((rs, n) -> new ProductRow(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("slug"),
					rs.getInt("base_price"), rs.getBoolean("is_visible"), rs.getObject("image_id", UUID.class),
					rs.getInt("variant_count"), rs.getLong("stock_total")))
			.list();
		boolean hasNext = rows.size() > PAGE_SIZE;
		return new ProductList(hasNext ? rows.subList(0, PAGE_SIZE) : rows, page, PAGE_SIZE, hasNext);
	}

	@AdminPermission(Permission.PRODUCT_VIEW)
	@GetMapping("/api/admin/shop/products/{id}")
	@ApiResponse(responseCode = "200", description = "편집 화면 전부(A-502·A-503): 상품 칸, 연결된 카테고리 id, 전체 카테고리(카테고리 목록과 같은 칸·차례), 옵션, 조합(in_options = 지금 옵션의 곱에 드는가), 사진(올린 순서, 첫 장이 대표)")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "product.view 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 상품·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ProductDetail detail(@PathVariable UUID id) {
		record Head(String name, String slug, String description, int basePrice, boolean isVisible) {
		}
		Head head = jdbc.sql(PRODUCT).param(id)
			.query((rs, n) -> new Head(rs.getString("name"), rs.getString("slug"), rs.getString("description"),
					rs.getInt("base_price"), rs.getBoolean("is_visible")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
		List<UUID> categoryIds = jdbc.sql(CATEGORY_IDS).param(id).query(UUID.class).list();
		List<OptionGroup> options = jdbc.sql(OPTIONS).param(id)
			.query((rs, n) -> new OptionGroup(rs.getString("name"),
					List.of(json.readValue(rs.getString("values"), String[].class))))
			.list();
		List<VariantItem> variants = jdbc.sql(VARIANTS).param(id).query((rs, n) -> {
			Map<String, String> values = json.readValue(rs.getString("option_values"), OPTION_VALUES);
			return new VariantItem(rs.getObject("id", UUID.class), values, rs.getString("sku"), rs.getString("barcode"),
					rs.getInt("price_delta"), rs.getInt("stock"), rs.getBoolean("is_visible"), Options.contains(options, values));
		}).list();
		List<ImageItem> images = jdbc.sql(IMAGES).param(id)
			.query((rs, n) -> new ImageItem(rs.getObject("id", UUID.class), rs.getInt("width"), rs.getInt("height")))
			.list();
		List<CategoryItem> categories = jdbc.sql(CATEGORIES).query(CategoryItem.class).list();
		return new ProductDetail(id, head.name(), head.slug(), head.description(), head.basePrice(), head.isVisible(),
				categoryIds, categories, options, variants, images);
	}

	@AdminPermission(Permission.PRODUCT_MANAGE)
	@PostMapping("/api/admin/shop/products")
	@ApiResponse(responseCode = "201", description = "만듦. 숨김이고 조합 {} 하나(재고 0·차액 0·판매 중)가 있다")
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "product.manage 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "이미 사용 중인 주소", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.name·errors.slug·errors.description·errors.base_price(필수·정수·0~2,000,000,000)·errors.category_ids(필수·없는 카테고리)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Created> create(@RequestBody ProductInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		check(in.name(), in.slug(), in.description(), in.basePrice(), in.categoryIds());
		int basePrice = in.basePrice().intValueExact();
		String ip = ClientIp.of(request);
		UUID id;
		try {
			id = tx.execute(status -> {
				UUID created = jdbc
					.sql("INSERT INTO products (name, slug, description, base_price) VALUES (?, ?, ?, ?) RETURNING id")
					.params(SiteName.strip(in.name()), in.slug(), description(in.description()), basePrice)
					.query(UUID.class)
					.single();
				// 옵션 없는 상품의 조합(R-7) — 상품은 늘 조합이 하나 이상이다
				jdbc.sql("INSERT INTO product_variants (product_id, option_values) VALUES (?, '{}')").param(created).update();
				replaceCategories(created, in.categoryIds());
				operationLog.recordInTx(actor, Action.PRODUCT_CREATE, created.toString(), in.slug() + " base_price=" + basePrice, ip);
				return created;
			});
		}
		catch (DataIntegrityViolationException e) {
			throw refusal(e);
		}
		return ResponseEntity.status(HttpStatus.CREATED).body(new Created(id));
	}

	@AdminPermission(Permission.PRODUCT_MANAGE)
	@PostMapping("/api/admin/shop/products/{id}")
	@ApiResponse(responseCode = "204", description = "고침. 카테고리는 보낸 집합이 저장되는 집합이다", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "product.manage 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 상품·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "이미 사용 중인 주소", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류(대상 조회보다 앞). 만들기의 칸과 같고, errors.base_price 는 판매 중 조합의 단가(기본가 + 차액)가 0~2,000,000,000 밖일 때도", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> update(@PathVariable UUID id, @RequestBody ProductUpdate in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		check(in.name(), in.slug(), in.description(), in.basePrice(), in.categoryIds());
		String name = SiteName.strip(in.name());
		String description = description(in.description());
		int basePrice = in.basePrice().intValueExact();
		boolean visible = Boolean.TRUE.equals(in.isVisible());
		String ip = ClientIp.of(request);
		try {
			tx.executeWithoutResult(status -> {
				record Old(String name, String slug, String description, int basePrice, boolean isVisible) {
				}
				Old old = jdbc
					.sql("SELECT name, slug, description, base_price, is_visible FROM products WHERE id = ? FOR NO KEY UPDATE")
					.param(id)
					.query((rs, n) -> new Old(rs.getString("name"), rs.getString("slug"), rs.getString("description"),
							rs.getInt("base_price"), rs.getBoolean("is_visible")))
					.optional()
					.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
				// 잠금 뒤에 읽는다 — 조합 저장도 이 행을 먼저 잡으므로 둘이 서로 옛 차액·옛 기본가를 보고 함께 통과하지 않는다(A2-1 ③)
				Map<String, Object> range = jdbc
					.sql("SELECT min(price_delta) AS lo, max(price_delta) AS hi FROM product_variants WHERE product_id = ? AND is_visible")
					.param(id)
					.query()
					.singleRow();
				if (range.get("lo") instanceof Integer lo && range.get("hi") instanceof Integer hi) {
					Money.unitPriceError(basePrice, lo).or(() -> Money.unitPriceError(basePrice, hi)).ifPresent(m -> {
						throw new FieldErrors(Map.of("base_price", m));
					});
				}
				jdbc.sql("UPDATE products SET name = ?, slug = ?, description = ?, base_price = ?, is_visible = ?, updated_at = now() "
						+ "WHERE id = ?")
					.params(name, in.slug(), description, basePrice, visible, id)
					.update();
				boolean categories = replaceCategories(id, in.categoryIds());
				// 설명 글은 남기지 않는다 — 칸 이름만. 가격은 옛값과 새값(R-10)
				List<String> changed = new ArrayList<>();
				if (!old.name().equals(name)) {
					changed.add("name");
				}
				if (!old.slug().equals(in.slug())) {
					changed.add("slug");
				}
				if (!old.description().equals(description)) {
					changed.add("description");
				}
				if (old.basePrice() != basePrice) {
					changed.add("base_price=" + old.basePrice() + "→" + basePrice);
				}
				if (old.isVisible() != visible) {
					changed.add("is_visible");
				}
				if (categories) {
					changed.add("categories");
				}
				if (!changed.isEmpty()) {
					operationLog.recordInTx(actor, Action.PRODUCT_UPDATE, id.toString(), in.slug() + " " + String.join(",", changed), ip);
				}
			});
		}
		catch (DataIntegrityViolationException e) {
			throw refusal(e);
		}
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.PRODUCT_MANAGE)
	@PostMapping("/api/admin/shop/products/{id}/delete")
	@ApiResponse(responseCode = "204", description = "지움(물리 삭제). 옵션·조합·카테고리 연결·사진 행이 함께 가고, 사진 파일은 커밋 뒤 지운다", content = @Content)
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "product.manage 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 상품·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "주문된 상품(주문 품목이 상품·조합을 가리킴) — 숨기기만 된다", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> delete(@PathVariable UUID id, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		record Deleted(String slug, List<String> paths) {
		}
		// 사진 넣기는 상품 행을 FOR NO KEY UPDATE 로 잡으므로 이 FOR UPDATE 뒤에 줄을 선다. 행이 사라진 뒤에는 어느 파일이 이 상품의 것이었는지
		// 알 수 없어 경로를 먼저 읽는다(스펙 2.5). 파일은 커밋 뒤에 지운다
		Deleted deleted;
		try {
			deleted = tx.execute(status -> {
				String slug = jdbc.sql("SELECT slug FROM products WHERE id = ? FOR UPDATE")
					.param(id)
					.query(String.class)
					.optional()
					.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
				List<String> paths = jdbc.sql("SELECT stored_path FROM product_images WHERE product_id = ?").param(id).query(String.class).list();
				jdbc.sql("DELETE FROM products WHERE id = ?").param(id).update();
				return new Deleted(slug, paths);
			});
		}
		// 주문 품목의 RESTRICT(23001 — 상품 FK 가 먼저 온다, 3-C 실측 2). 다른 무결성 오류는 500 그대로
		catch (DataIntegrityViolationException e) {
			if (e.getMostSpecificCause() instanceof PSQLException x && Set.of("23001", "23503").contains(x.getSQLState())
					&& x.getServerErrorMessage() != null
					&& Set.of("order_items_product_fkey", "order_items_variant_fkey").contains(x.getServerErrorMessage().getConstraint())) {
				throw new Refused(HttpStatus.CONFLICT, ORDERED);
			}
			throw e;
		}
		photos.remove(deleted.paths());
		operationLog.record(actor, Action.PRODUCT_DELETE, id.toString(), deleted.slug(), ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}
}
