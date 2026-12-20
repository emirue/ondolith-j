package dev.ondolithj.commerce.catalog;

import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.board.SearchTerms;
import dev.ondolithj.commerce.catalog.CategoriesController.CategoryItem;
import dev.ondolithj.commerce.catalog.Options.OptionGroup;
import dev.ondolithj.commerce.catalog.ProductsController.ImageItem;
import dev.ondolithj.shared.ApiErrors;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.Slug;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * 공개 상품 목록·상세·카테고리(3-B 스펙 B-2~B-5, P-301~P-305). Actor 를 받지 않는다 — 세션을 읽지 않는다(B-4).
 * 숨긴 상품·판매 중지 조합은 SQL 술어가 거른다 — DB 밖으로 나오지 않는다(SC-1).
 */
@RestController
class StorefrontController {

	private static final String PROBLEM = "application/problem+json";

	static final int PAGE_SIZE = 20;

	static final int MAX_PAGE = 100;

	/** price 는 판매 중 조합의 최저 단가(없으면 null), price_varies 는 단가가 둘 이상, sold_out 은 판매 중이면서 재고가 있는 조합이 없음. */
	record ProductCard(UUID id, String slug, String name, Long price, boolean priceVaries, boolean soldOut, UUID imageId) {
	}

	record CategoryRef(UUID id, String name, String slug) {
	}

	record ProductPage(List<ProductCard> items, int page, boolean hasNext, CategoryRef category) {
	}

	/** 판매 중 조합 하나. price 는 기본가 + 차액, stock 은 재고 수(R-1). */
	record VariantView(UUID id, Map<String, String> optionValues, long price, int stock) {
	}

	record ProductView(UUID id, String slug, String name, String description, List<OptionGroup> options,
			List<VariantView> variants, List<ImageItem> images) {
	}

	private static final Pattern PAGE = Pattern.compile("^[1-9][0-9]{0,2}$");

	// 허용 목록의 상수 조각(D86 4.1). 칸 이름은 안쪽 SELECT 의 출력 이름이라 안쪽·바깥 두 ORDER BY 가 같은 조각을 쓴다. id 가 같은 값의 차례를 정한다
	private static final Map<String, String> SORTS = Map.of("new", "created_at DESC, id", "price", "price ASC NULLS LAST, id",
			"price_desc", "price DESC NULLS LAST, id", "name", "name, id");

	// 자손까지(CQ16). UNION 은 같은 행을 버려 순환이 끼어도 끝난다
	private static final String TREE = "WITH RECURSIVE tree AS (SELECT ?::uuid AS id UNION "
			+ "SELECT c.id FROM categories c JOIN tree t ON c.parent_id = t.id) ";

	private static final String IN_TREE = " AND EXISTS (SELECT 1 FROM product_categories pc WHERE pc.product_id = p.id "
			+ "AND pc.category_id IN (SELECT id FROM tree))";

	// 생성 열 그대로라 GIN 을 쓴다. SearchTerms.MATCH 는 게시판 질의의 별칭에 묶인 글자라 따로 둔다(B-3)
	private static final String MATCH = " AND p.search_vector @@ to_tsquery('simple', ?)";

	// 질의 하나(B-2, NFR-105): 안쪽이 공개 술어·판매 중 조합 요약·정렬·자르기를 하고, 바깥이 고른 21행에만 대표 사진을 붙인다.
	// 단가는 bigint 로 더한다 — integer 끼리면 판매 중지 조합에서 넘칠 수 있다
	private static final String CARDS = "SELECT id, slug, name, price, price_varies, sold_out, "
			+ "(SELECT i.id FROM product_images i WHERE i.product_id = s.id ORDER BY i.created_at, i.id LIMIT 1) AS image_id "
			+ "FROM (SELECT p.id, p.slug, p.name, p.created_at, x.price, x.price_varies, x.sold_out FROM products p "
			+ "CROSS JOIN LATERAL (SELECT min(p.base_price::bigint + v.price_delta) AS price, "
			+ "count(DISTINCT p.base_price::bigint + v.price_delta) > 1 AS price_varies, "
			+ "NOT coalesce(bool_or(v.stock > 0), false) AS sold_out "
			+ "FROM product_variants v WHERE v.product_id = p.id AND v.is_visible) x WHERE p.is_visible";

	// ProductsController 의 IMAGES 와 같은 글자(그쪽은 private) — 올린 차례, 첫 장이 대표
	private static final String IMAGES = "SELECT id, width, height FROM product_images WHERE product_id = ? ORDER BY created_at, id";

	private final JdbcClient jdbc;

	private final JsonMapper json;

	// 상한이 없는 분당 제한기(@Primary) — 목록 read-ip 는 검색·글 목록과 한 키다(4-B 스펙 PB-3·7)
	private final RateLimiter limiter;

	private final RateLimitProperties limits;

	StorefrontController(JdbcClient jdbc, JsonMapper json, RateLimiter limiter, RateLimitProperties limits) {
		this.jdbc = jdbc;
		this.json = json;
		this.limiter = limiter;
		this.limits = limits;
	}

	@PublicApi
	@GetMapping("/api/shop/products")
	@ApiResponse(responseCode = "200", description = "공개 상품 한 쪽(20개). category 는 그 카테고리와 자손, q 는 이름·설명의 낱말 접두, sort 는 new(기본)·price·price_desc·name. 총수는 세지 않는다 — has_next 로 다음 쪽을 안다")
	@ApiResponse(responseCode = "404", description = "없는 카테고리", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.page(1~100 정수가 아님)·errors.sort(허용 목록 밖)·errors.q(낱말이 없음)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "IP 의 분당 공개 읽기 한도(검색·글 목록·상품 목록 합산, 입력 검사보다 앞). Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ProductPage list(@RequestParam(required = false) String category, @RequestParam(required = false) String q,
			@RequestParam(required = false) String sort, @RequestParam(required = false) String page,
			HttpServletRequest request) {
		ApiErrors.within(limiter.hit("read-ip:" + ClientIp.key(request), limits.publicReadIp()));
		Map<String, String> errors = new HashMap<>();
		int n = 1;
		if (page != null) {
			if (PAGE.matcher(page).matches() && Integer.parseInt(page) <= MAX_PAGE) {
				n = Integer.parseInt(page);
			}
			else {
				errors.put("page", "1 이상 100 이하의 정수");
			}
		}
		String order = SORTS.get(sort == null || sort.isEmpty() ? "new" : sort);
		if (order == null) {
			errors.put("sort", "허용하지 않는 정렬입니다");
		}
		Optional<String> term = q == null ? Optional.empty() : SearchTerms.tsquery(q);
		if (q != null && term.isEmpty()) {
			errors.put("q", "검색어를 입력하세요");
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		List<Object> params = new ArrayList<>();
		CategoryRef ref = null;
		if (category != null) {
			// 주소 꼴이 아니면 질의 없이 404 다 — NUL 은 바인드에서 500 이 된다
			if (Slug.FORMAT.matcher(category).matches()) {
				ref = jdbc.sql("SELECT id, name, slug FROM categories WHERE slug = ?").param(category).query(CategoryRef.class)
					.optional().orElse(null);
			}
			if (ref == null) {
				throw new Refused(HttpStatus.NOT_FOUND, CategoriesController.NOT_FOUND);
			}
			params.add(ref.id());
		}
		term.ifPresent(params::add);
		params.add((n - 1) * PAGE_SIZE);
		String sql = (ref == null ? "" : TREE) + CARDS + (ref == null ? "" : IN_TREE) + (term.isEmpty() ? "" : MATCH)
				+ " ORDER BY " + order + " LIMIT " + (PAGE_SIZE + 1) + " OFFSET ?) s ORDER BY " + order;
		List<ProductCard> rows = jdbc.sql(sql).params(params)
			.query((rs, i) -> new ProductCard(rs.getObject("id", UUID.class), rs.getString("slug"), rs.getString("name"),
					rs.getObject("price", Long.class), rs.getBoolean("price_varies"), rs.getBoolean("sold_out"),
					rs.getObject("image_id", UUID.class)))
			.list();
		boolean hasNext = rows.size() > PAGE_SIZE;
		return new ProductPage(hasNext ? rows.subList(0, PAGE_SIZE) : rows, n, hasNext, ref);
	}

	@PublicApi
	@GetMapping("/api/shop/products/{slug}")
	@ApiResponse(responseCode = "200", description = "공개 상품 상세: 옵션(그룹 차례), 판매 중 조합만(단가·재고 수), 사진(올린 차례, 첫 장이 대표)")
	@ApiResponse(responseCode = "404", description = "없는 상품·숨긴 상품(같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ProductView detail(@PathVariable String slug) {
		record Head(UUID id, String name, String description, int basePrice) {
		}
		Head head = jdbc.sql("SELECT id, name, description, base_price FROM products WHERE slug = ? AND is_visible")
			.param(slug)
			.query((rs, n) -> new Head(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("description"),
					rs.getInt("base_price")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, ProductsController.NOT_FOUND));
		List<OptionGroup> options = jdbc.sql(ProductsController.OPTIONS).param(head.id())
			.query((rs, n) -> new OptionGroup(rs.getString("name"), List.of(json.readValue(rs.getString("values"), String[].class))))
			.list();
		List<VariantView> variants = jdbc
			.sql("SELECT id, option_values, price_delta, stock FROM product_variants WHERE product_id = ? AND is_visible "
					+ "ORDER BY created_at, id")
			.param(head.id())
			.query((rs, n) -> new VariantView(rs.getObject("id", UUID.class),
					json.readValue(rs.getString("option_values"), ProductsController.OPTION_VALUES),
					(long) head.basePrice() + rs.getInt("price_delta"), rs.getInt("stock")))
			.list();
		List<ImageItem> images = jdbc.sql(IMAGES).param(head.id())
			.query((rs, n) -> new ImageItem(rs.getObject("id", UUID.class), rs.getInt("width"), rs.getInt("height")))
			.list();
		return new ProductView(head.id(), slug, head.name(), head.description(), options, variants, images);
	}

	@PublicApi
	@GetMapping("/api/shop/categories")
	@ApiResponse(responseCode = "200", description = "전체 카테고리, 평면(관리 목록과 같은 칸·차례 — sort_order, created_at, id). 트리는 화면이 만든다")
	List<CategoryItem> categories() {
		return jdbc.sql("SELECT id, name, slug, parent_id, sort_order FROM categories ORDER BY sort_order, created_at, id")
			.query(CategoryItem.class)
			.list();
	}
}
