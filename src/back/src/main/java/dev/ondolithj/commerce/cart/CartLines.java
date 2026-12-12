package dev.ondolithj.commerce.cart;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.commerce.Money;
import dev.ondolithj.commerce.catalog.Options;
import dev.ondolithj.commerce.catalog.Options.OptionGroup;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 장바구니 줄 읽기·판정 하나(3-C 스펙 C-1). 장바구니 보기·주문서·주문 생성이 같은 코드를 쓴다 — 판매 = 상품 공개 ∧ 조합 공개 ∧ 단가 불변식 안.
 * 불변식 밖 공개 줄이 장바구니·주문서에서 ok 였다가 주문에서 422 가 되지 않게 셋을 맞춘다(독립 검토 M-5).
 */
public final class CartLines {

	private static final TypeReference<Map<String, String>> OPTION_VALUES = new TypeReference<>() {
	};

	/** 주인 칸은 이 셋 가운데 하나다 — 입력을 SQL 에 잇지 않는다. id 는 주문 생성이 잠근 장바구니 행이다. */
	private static final Set<String> COLUMNS = Set.of("user_id", "guest_key", "id");

	// 판매하지 않는 줄도 읽는다 — 이름·라벨·수량은 보인다. 단가는 bigint 로 더한다(판매 중지 조합은 단가 불변식 밖이라 integer 면 넘친다)
	private static final String LINES = "SELECT ci.id, ci.variant_id, ci.quantity, v.option_values, v.sku, v.stock, "
			+ "v.is_visible AS variant_visible, p.id AS product_id, p.name, p.slug, p.is_visible AS product_visible, "
			+ "p.base_price::bigint + v.price_delta AS unit_price, "
			+ "(SELECT i.id FROM product_images i WHERE i.product_id = p.id ORDER BY i.created_at, i.id LIMIT 1) AS image_id "
			+ "FROM cart_items ci JOIN carts c ON c.id = ci.cart_id JOIN product_variants v ON v.id = ci.variant_id "
			+ "JOIN products p ON p.id = v.product_id WHERE c.";

	/** column 은 상수 둘(user_id·guest_key) 가운데 하나다 — 입력을 SQL 에 잇지 않는다. */
	public record Owner(String column, Object key) {
	}

	/** 상태는 셋 가운데 하나다. unavailable 줄은 단가·재고·소계·slug·사진이 null, line_amount 는 ok 줄에만 있다. */
	public record CartLine(UUID id, UUID variantId, String productName, String productSlug, UUID imageId, String optionLabel,
			int quantity, @Schema(allowableValues = { "ok", "short", "unavailable" }) String status, Long unitPrice,
			Integer stock, Long lineAmount) {
	}

	/** 읽은 줄 하나와 판정. unitPrice 는 기본가 + 차액(bigint 셈)이다 — 판매하지 않는 줄은 범위 밖일 수 있다. */
	public record Line(UUID id, UUID variantId, UUID productId, String productName, String productSlug, UUID imageId,
			Map<String, String> optionValues, String optionLabel, String sku, int quantity, int stock, long unitPrice,
			String status) {

		/** 화면 칸. unavailable 이면 slug·사진·단가·재고·소계가 null, short 면 소계만 null 이다(3-B 보기와 같다). */
		public CartLine view() {
			return switch (status) {
				case "unavailable" -> new CartLine(id, variantId, productName, null, null, optionLabel, quantity, status, null, null,
						null);
				case "short" -> new CartLine(id, variantId, productName, productSlug, imageId, optionLabel, quantity, status, unitPrice,
						stock, null);
				default -> new CartLine(id, variantId, productName, productSlug, imageId, optionLabel, quantity, status, unitPrice,
						stock, Math.multiplyExact(unitPrice, quantity));
			};
		}
	}

	private CartLines() {
	}

	/** 회원이면 user_id, 아니면 세션의 키(16~128자 String). 둘 다 없으면 null — 세션을 만들지 않는다. */
	public static Owner owner(Actor actor, HttpServletRequest request) {
		if (actor != null) {
			return new Owner("user_id", actor.id());
		}
		HttpSession session = request.getSession(false);
		if (session != null && session.getAttribute(CartController.CART_KEY) instanceof String key && key.length() >= 16
				&& key.length() <= 128) {
			return new Owner("guest_key", key);
		}
		return null;
	}

	/** 줄 판정: 판매하지 않음(숨김·판매 중지·단가 불변식 밖) → 재고 부족 → 살 수 있음. */
	static String status(boolean visible, long unitPrice, int stock, int quantity) {
		if (!visible || Money.unitPriceError(unitPrice, 0).isPresent()) {
			return "unavailable";
		}
		return stock < quantity ? "short" : "ok";
	}

	/** 장바구니 줄(담은 차례 ci.created_at, ci.id)과 라벨용 옵션 — 질의 둘, 줄 수와 무관하다. 줄이 없으면 옵션 질의를 하지 않는다. */
	public static List<Line> read(JdbcClient jdbc, JsonMapper json, String column, Object key) {
		if (!COLUMNS.contains(column)) {
			throw new IllegalArgumentException("주인 칸이 아닙니다: " + column);
		}
		record Row(UUID id, UUID variantId, int quantity, Map<String, String> optionValues, String sku, int stock,
				boolean visible, UUID productId, String name, String slug, long unitPrice, UUID imageId) {
		}
		List<Row> rows = jdbc.sql(LINES + column + " = ? ORDER BY ci.created_at, ci.id").param(key)
			.query((rs, n) -> new Row(rs.getObject("id", UUID.class), rs.getObject("variant_id", UUID.class),
					rs.getInt("quantity"), json.readValue(rs.getString("option_values"), OPTION_VALUES), rs.getString("sku"),
					rs.getInt("stock"), rs.getBoolean("product_visible") && rs.getBoolean("variant_visible"),
					rs.getObject("product_id", UUID.class), rs.getString("name"), rs.getString("slug"), rs.getLong("unit_price"),
					rs.getObject("image_id", UUID.class)))
			.list();
		if (rows.isEmpty()) {
			return List.of();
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
		List<Line> lines = new ArrayList<>();
		for (Row r : rows) {
			String label = Options.label(groups.getOrDefault(r.productId(), List.of()), r.optionValues());
			lines.add(new Line(r.id(), r.variantId(), r.productId(), r.name(), r.slug(), r.imageId(), r.optionValues(), label,
					r.sku(), r.quantity(), r.stock(), r.unitPrice(), status(r.visible(), r.unitPrice(), r.stock(), r.quantity())));
		}
		return lines;
	}
}
