package dev.ondolithj.commerce.cart;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.commerce.Money;
import dev.ondolithj.commerce.catalog.Options;
import dev.ondolithj.commerce.catalog.Options.OptionGroup;
import dev.ondolithj.shared.ApiErrors;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.Refused;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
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
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 장바구니(3-B 스펙 B-7~B-11, 2절). 공개 처리기이고 주인은 SQL 술어가 가른다: 회원은 user_id, 비회원은 세션 속성의 별도 난수 키다.
 * 세션은 성공한 비회원 담기의 커밋 뒤 한 자리에서만 만든다(CQ3). 거절과 비회원 키는 로그에 남기지 않는다. 쓰기는 TransactionTemplate 안이다.
 * 제한기는 전용 인스턴스다(Views 꼴, S-10) — 다른 버킷과 키 상한을 함께 세지 않는다.
 * ponytail: IP 는 ClientIp 한 곳이고 프록시 뒤에서는 사이트 전체가 한 버킷이다(D86 1.12, R-4) — Phase 4 배포 전에 믿을 프록시를 정한다.
 */
@RestController
class CartController {

	private static final String PROBLEM = "application/problem+json";

	static final int MAX_LINES = 100;

	static final int MAX_QUANTITY = 999;

	static final String CART_KEY = "ondolithj.cart_key";

	/** 남의 줄·없는 줄·UUID 아님이 같은 몸이다 — ApiErrors 의 경로 형식 불량 404 와 같은 글자. */
	static final String GONE = "찾을 수 없습니다";

	/** 없음·숨김·판매 중지가 같은 몸이다. */
	static final String NOT_SELLING = "판매하지 않는 상품입니다";

	private static final String QUANTITY = "1~999 사이의 정수로 입력하세요";

	private static final String SOLD_OUT = "품절된 상품입니다";

	private static final SecureRandom RANDOM = new SecureRandom();

	private static final TypeReference<Map<String, String>> OPTION_VALUES = new TypeReference<>() {
	};

	// 판매하지 않는 줄도 읽는다 — 이름·라벨·수량은 보인다. 단가는 bigint 로 더한다(판매 중지 조합은 단가 불변식 밖이라 integer 면 넘친다)
	private static final String LINES = "SELECT ci.id, ci.variant_id, ci.quantity, v.option_values, v.stock, "
			+ "v.is_visible AS variant_visible, p.id AS product_id, p.name, p.slug, p.is_visible AS product_visible, "
			+ "p.base_price::bigint + v.price_delta AS unit_price, "
			+ "(SELECT i.id FROM product_images i WHERE i.product_id = p.id ORDER BY i.created_at, i.id LIMIT 1) AS image_id "
			+ "FROM cart_items ci JOIN carts c ON c.id = ci.cart_id JOIN product_variants v ON v.id = ci.variant_id "
			+ "JOIN products p ON p.id = v.product_id WHERE c.";

	/** 상태는 셋 가운데 하나다. unavailable 줄은 단가·재고·소계·slug·사진이 null, line_amount 는 ok 줄에만 있다. */
	record CartLine(UUID id, UUID variantId, String productName, String productSlug, UUID imageId, String optionLabel,
			int quantity, @Schema(allowableValues = { "ok", "short", "unavailable" }) String status, Long unitPrice,
			Integer stock, Long lineAmount) {
	}

	/** total 은 ok 줄의 합, over_limit 은 total 이 한 주문의 상한(20억 원)을 넘음. */
	record CartView(List<CartLine> items, long total, boolean overLimit) {
	}

	/** 담기 본문 — 받을 칸만 있다. 금액·장바구니 id 칸이 없다(D86 2.5). 수량은 숫자 꼴로 받아 정수만 통과시킨다. */
	record AddInput(UUID variantId, @Schema(implementation = Integer.class) BigDecimal quantity) {
	}

	/** 수량 변경 본문 — 절대값(R-22). 받을 칸만 있다. */
	record QuantityInput(@Schema(implementation = Integer.class) BigDecimal quantity) {
	}

	/** column 은 상수 둘 가운데 하나다 — 입력을 SQL 에 잇지 않는다. */
	private record Owner(String column, Object key) {
	}

	final RateLimiter limiter = new RateLimiter(Clock.systemUTC(), Duration.ofMinutes(1), 10_000);

	private final JdbcClient jdbc;

	private final JsonMapper json;

	private final TransactionTemplate tx;

	private final RateLimitProperties limits;

	CartController(JdbcClient jdbc, JsonMapper json, TransactionTemplate tx, RateLimitProperties limits) {
		this.jdbc = jdbc;
		this.json = json;
		this.tx = tx;
		this.limits = limits;
	}

	/** 회원이면 user_id, 아니면 세션의 키(16~128자 String). 둘 다 없으면 null — 세션을 만들지 않는다. */
	private static Owner owner(Actor actor, HttpServletRequest request) {
		if (actor != null) {
			return new Owner("user_id", actor.id());
		}
		HttpSession session = request.getSession(false);
		if (session != null && session.getAttribute(CART_KEY) instanceof String key && key.length() >= 16
				&& key.length() <= 128) {
			return new Owner("guest_key", key);
		}
		return null;
	}

	/** null·소수부·int 밖·1~999 밖이면 422 errors.quantity. */
	static int quantity(BigDecimal raw) {
		try {
			int q = raw == null ? 0 : raw.intValueExact();
			if (q >= 1 && q <= MAX_QUANTITY) {
				return q;
			}
		}
		catch (ArithmeticException e) {
			// 아래 422
		}
		throw new FieldErrors(Map.of("quantity", QUANTITY));
	}

	/** 내 장바구니 id 부질의. 바인드는 주인 키 하나다. */
	private static String mine(Owner owner) {
		return "(SELECT id FROM carts WHERE " + owner.column() + " = ?)";
	}

	private static boolean violates(DataIntegrityViolationException e, String state, String constraint) {
		return e.getMostSpecificCause() instanceof PSQLException x && state.equals(x.getSQLState())
				&& x.getServerErrorMessage() != null && constraint.equals(x.getServerErrorMessage().getConstraint());
	}

	@PublicApi
	@GetMapping("/api/shop/cart")
	@ApiResponse(responseCode = "200", description = "내 장바구니(담은 차례). 늘 현재 단가로 셈한다. 비회원 키가 없으면 빈 장바구니(세션을 만들지 않는다)")
	CartView view(@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		Owner owner = owner(actor, request);
		if (owner == null) {
			return new CartView(List.of(), 0, false);
		}
		record Row(UUID id, UUID variantId, int quantity, Map<String, String> optionValues, int stock, boolean sellable,
				UUID productId, String name, String slug, long unitPrice, UUID imageId) {
		}
		List<Row> rows = jdbc.sql(LINES + owner.column() + " = ? ORDER BY ci.created_at, ci.id").param(owner.key())
			.query((rs, n) -> new Row(rs.getObject("id", UUID.class), rs.getObject("variant_id", UUID.class),
					rs.getInt("quantity"), json.readValue(rs.getString("option_values"), OPTION_VALUES), rs.getInt("stock"),
					rs.getBoolean("product_visible") && rs.getBoolean("variant_visible"),
					rs.getObject("product_id", UUID.class), rs.getString("name"), rs.getString("slug"), rs.getLong("unit_price"),
					rs.getObject("image_id", UUID.class)))
			.list();
		if (rows.isEmpty()) {
			return new CartView(List.of(), 0, false);
		}
		Map<UUID, List<OptionGroup>> groups = new HashMap<>();
		UUID[] products = rows.stream().map(Row::productId).collect(Collectors.toCollection(LinkedHashSet::new))
			.toArray(UUID[]::new);
		jdbc.sql("SELECT product_id, name, values FROM product_options WHERE product_id = ANY(?::uuid[]) "
				+ "ORDER BY product_id, sort_order")
			.param(products)
			.query(rs -> {
				groups.computeIfAbsent(rs.getObject("product_id", UUID.class), k -> new ArrayList<>())
					.add(new OptionGroup(rs.getString("name"), List.of(json.readValue(rs.getString("values"), String[].class))));
			});
		long total = 0;
		List<CartLine> lines = new ArrayList<>();
		for (Row r : rows) {
			String label = Options.label(groups.getOrDefault(r.productId(), List.of()), r.optionValues());
			if (!r.sellable()) {
				lines.add(new CartLine(r.id(), r.variantId(), r.name(), null, null, label, r.quantity(), "unavailable", null,
						null, null));
			}
			else if (r.stock() < r.quantity()) {
				lines.add(new CartLine(r.id(), r.variantId(), r.name(), r.slug(), r.imageId(), label, r.quantity(), "short",
						r.unitPrice(), r.stock(), null));
			}
			else {
				long amount = Math.multiplyExact(r.unitPrice(), r.quantity());
				total = Math.addExact(total, amount);
				lines.add(new CartLine(r.id(), r.variantId(), r.name(), r.slug(), r.imageId(), label, r.quantity(), "ok",
						r.unitPrice(), r.stock(), amount));
			}
		}
		return new CartView(lines, total, total > Money.MAX_AMOUNT);
	}

	@PublicApi
	@PostMapping("/api/shop/cart/items")
	@ApiResponse(responseCode = "204", description = "담음. 같은 조합이면 수량을 더한다. 비회원의 첫 담기면 세션 쿠키가 생긴다", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름(variant_id 가 UUID 가 아님 등)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "판매하지 않는 상품(없음·숨김·판매 중지 — 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.variant_id(필수)·errors.quantity(1~999 정수·품절·재고 부족·한 상품 999개·장바구니 100가지)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "비회원 담기가 너무 많음(IP 당 새 세션 분당 10·전체 분당 60). Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> add(@RequestBody AddInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		if (in.variantId() == null) {
			throw new FieldErrors(Map.of("variant_id", "필수입니다"));
		}
		int quantity = quantity(in.quantity());
		Owner owner = owner(actor, request);
		// 새 키는 메모리에만 — 세션은 커밋 뒤에 만든다(B-7 ②)
		String newKey = null;
		if (owner == null) {
			byte[] bytes = new byte[32];
			RANDOM.nextBytes(bytes);
			newKey = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
			owner = new Owner("guest_key", newKey);
		}
		// 칸 검사 뒤·조합 판정 앞에 센다 — 실패할 시도도 세어 그 질의를 묶는다. 새 세션 담기가 막히면 익명 셈은 하지 않는다(B-8 ①)
		if (actor == null) {
			String ip = ClientIp.of(request);
			if (newKey != null) {
				RateLimiter.Decision d = limiter.hit("new|" + ip, limits.cartGuestIp());
				if (!d.allowed()) {
					return ApiErrors.tooMany(d.retryAfterSeconds());
				}
			}
			RateLimiter.Decision d = limiter.hit("anon|" + ip, limits.cartAnonIp());
			if (!d.allowed()) {
				return ApiErrors.tooMany(d.retryAfterSeconds());
			}
		}
		// 판정은 잠그지 않은 읽기다 — 안내용이고 담기는 재고를 잡지 않는다(B-9 ②). 3-C 주문이 잠그고 다시 본다
		record Variant(int stock, boolean sellable) {
		}
		Variant v = jdbc.sql("SELECT v.stock, (p.is_visible AND v.is_visible) AS sellable FROM product_variants v "
				+ "JOIN products p ON p.id = v.product_id WHERE v.id = ?")
			.param(in.variantId())
			.query((rs, n) -> new Variant(rs.getInt("stock"), rs.getBoolean("sellable")))
			.optional()
			.orElse(null);
		if (v == null || !v.sellable()) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_SELLING);
		}
		if (v.stock() == 0) {
			throw new FieldErrors(Map.of("quantity", SOLD_OUT));
		}
		String column = owner.column();
		Object key = owner.key();
		Integer[] held = new Integer[1];
		try {
			tx.executeWithoutResult(status -> {
				// 충돌한 행을 잠근다 — 같은 장바구니의 담기·병합이 여기서 줄을 선다
				UUID cart = jdbc.sql("INSERT INTO carts (" + column + ") VALUES (?) ON CONFLICT (" + column
						+ ") DO UPDATE SET updated_at = now() RETURNING id")
					.param(key)
					.query(UUID.class)
					.single();
				// 이미 담긴 수는 여기서 읽어 둔다 — 23514 뒤의 트랜잭션은 깨져(25P02) 다시 읽을 수 없다(M-3)
				Map<String, Object> seen = jdbc
					.sql("SELECT count(*) AS lines, max(quantity) FILTER (WHERE variant_id = ?) AS held FROM cart_items WHERE cart_id = ?")
					.params(in.variantId(), cart)
					.query()
					.singleRow();
				held[0] = (Integer) seen.get("held");
				if (held[0] == null && ((Number) seen.get("lines")).longValue() >= MAX_LINES) {
					throw new FieldErrors(Map.of("quantity", "장바구니에는 100가지까지 담을 수 있습니다"));
				}
				// 합산 UPSERT 한 문장 — 읽고 더해 쓰는 길이 없다(B-9 ①). 999 초과는 CHECK 가 막는다
				int total = jdbc.sql("INSERT INTO cart_items (cart_id, variant_id, quantity) VALUES (?, ?, ?) "
						+ "ON CONFLICT (cart_id, variant_id) DO UPDATE SET quantity = cart_items.quantity + EXCLUDED.quantity, "
						+ "updated_at = now() RETURNING quantity")
					.params(cart, in.variantId(), quantity)
					.query(Integer.class)
					.single();
				if (total > v.stock()) {
					throw new FieldErrors(Map.of("quantity", "재고가 부족합니다. (남은 수량 " + v.stock() + "개"
							+ (held[0] == null ? "" : ", 장바구니에 이미 " + held[0] + "개") + ")"));
				}
			});
		}
		catch (DataIntegrityViolationException e) {
			if (violates(e, "23514", "cart_items_quantity_check")) {
				throw new FieldErrors(Map.of("quantity", "한 상품은 999개까지 담을 수 있습니다"
						+ (held[0] == null ? "" : ". (장바구니에 이미 " + held[0] + "개)")));
			}
			// 그사이 조합이 지워졌다
			if (violates(e, "23503", "cart_items_variant_fkey")) {
				throw new Refused(HttpStatus.NOT_FOUND, NOT_SELLING);
			}
			throw e;
		}
		// 세션이 생기는 유일한 자리(B-7 ②)
		if (newKey != null) {
			request.getSession(true).setAttribute(CART_KEY, newKey);
		}
		return ResponseEntity.noContent().build();
	}

	@PublicApi
	@PostMapping("/api/shop/cart/items/{id}")
	@ApiResponse(responseCode = "204", description = "수량을 바꿈(절대값)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "내 장바구니의 줄이 아님(남의 줄·없는 줄·UUID 아님 — 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.quantity(1~999 정수·품절·재고 부족·판매하지 않는 상품)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> quantity(@PathVariable UUID id, @RequestBody QuantityInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		int quantity = quantity(in.quantity());
		Owner owner = owner(actor, request);
		if (owner == null) {
			throw new Refused(HttpStatus.NOT_FOUND, GONE);
		}
		// 재고·판매 판정은 주인 술어를 지난 행에만 한다 — 남의 줄은 수량이 무엇이든 404 다(B-10, M-1)
		record Line(int stock, boolean sellable) {
		}
		Line line = jdbc.sql("SELECT v.stock, (p.is_visible AND v.is_visible) AS sellable FROM cart_items ci "
				+ "JOIN product_variants v ON v.id = ci.variant_id JOIN products p ON p.id = v.product_id "
				+ "WHERE ci.id = ? AND ci.cart_id = " + mine(owner))
			.params(id, owner.key())
			.query((rs, n) -> new Line(rs.getInt("stock"), rs.getBoolean("sellable")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, GONE));
		if (!line.sellable()) {
			throw new FieldErrors(Map.of("quantity", "판매하지 않는 상품입니다. 장바구니에서 빼세요"));
		}
		if (quantity > line.stock()) {
			throw new FieldErrors(
					Map.of("quantity", line.stock() == 0 ? SOLD_OUT : "재고가 부족합니다. (남은 수량 " + line.stock() + "개)"));
		}
		// 쓰기에도 주인 술어 — 읽기와 쓰기 사이에 다른 장바구니로 옮겨진 줄은 0행이다(V1b)
		int rows = jdbc.sql("UPDATE cart_items SET quantity = ?, updated_at = now() WHERE id = ? AND cart_id = " + mine(owner))
			.params(quantity, id, owner.key())
			.update();
		if (rows == 0) {
			throw new Refused(HttpStatus.NOT_FOUND, GONE);
		}
		return ResponseEntity.noContent().build();
	}

	@PublicApi
	@PostMapping("/api/shop/cart/items/{id}/delete")
	@ApiResponse(responseCode = "204", description = "뺌", content = @Content)
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "내 장바구니의 줄이 아님(남의 줄·없는 줄·UUID 아님 — 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> remove(@PathVariable UUID id, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		Owner owner = owner(actor, request);
		if (owner == null || jdbc.sql("DELETE FROM cart_items WHERE id = ? AND cart_id = " + mine(owner))
			.params(id, owner.key())
			.update() == 0) {
			throw new Refused(HttpStatus.NOT_FOUND, GONE);
		}
		return ResponseEntity.noContent().build();
	}

	@PublicApi
	@PostMapping("/api/shop/cart/clear")
	@ApiResponse(responseCode = "204", description = "내 장바구니의 줄을 모두 뺌(빈 장바구니·비회원 키 없음도). 장바구니 행은 남긴다", content = @Content)
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> clear(@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		Owner owner = owner(actor, request);
		if (owner != null) {
			jdbc.sql("DELETE FROM cart_items WHERE cart_id = " + mine(owner)).param(owner.key()).update();
		}
		return ResponseEntity.noContent().build();
	}
}
