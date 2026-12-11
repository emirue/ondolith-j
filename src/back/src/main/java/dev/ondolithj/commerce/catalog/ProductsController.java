package dev.ondolithj.commerce.catalog;

import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.commerce.catalog.CategoriesController.CategoryItem;
import dev.ondolithj.commerce.catalog.Options.OptionGroup;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.Refused;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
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

	private static final String OPTIONS = "SELECT name, values FROM product_options WHERE product_id = ? ORDER BY sort_order";

	private static final String VARIANTS = "SELECT id, option_values, sku, barcode, price_delta, stock, is_visible "
			+ "FROM product_variants WHERE product_id = ? ORDER BY created_at, id";

	private static final String IMAGES = "SELECT id, width, height FROM product_images WHERE product_id = ? ORDER BY created_at, id";

	private static final String CATEGORIES = "SELECT id, name, slug, parent_id, sort_order FROM categories ORDER BY sort_order, created_at, id";

	private static final TypeReference<Map<String, String>> OPTION_VALUES = new TypeReference<>() {
	};

	private final JdbcClient jdbc;

	private final JsonMapper json;

	ProductsController(JdbcClient jdbc, JsonMapper json) {
		this.jdbc = jdbc;
		this.json = json;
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
}
