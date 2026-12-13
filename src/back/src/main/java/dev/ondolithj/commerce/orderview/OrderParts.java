package dev.ondolithj.commerce.orderview;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 손님 주문 상세(P-502, commerce.order)와 관리 상세(A-505, 이 패키지)가 같은 꼴로 내는 품목·송장 행(3-F 계획 해석 3). springdoc 은 스키마를
 * 단순 이름으로 모으므로 같은 이름의 레코드가 둘이면 하나가 다른 것을 덮는다 — 한 곳에 둔다. 「cms + 주문 있음」에서도 뜨는 패키지라 여기다.
 */
public final class OrderParts {

	/** 같은 키로 다시 보내는 창(3-G 스펙 PG-4) — sent_at 기준. Refunds 와 A-505 가 같은 글자를 쓴다. */
	public static final String REFUND_WINDOW = "14 days";

	/** 명시 거절 뒤 새 키까지 기다리는 시간(PG-5, R-12 임의값). */
	public static final String REFUND_COOL_DOWN = "1 hour";

	private OrderParts() {
	}

	/** 스냅샷 칸만(FR-612). */
	public record OrderLine(String productName, String optionLabel, long unitPrice, int quantity, long lineAmount, long discountAmount) {
	}

	/** 이름·조회 주소는 서버가 Carrier 로 만든다(PF-12). 목록 밖·기타면 주소가 없다. */
	public record ShipmentInfo(String carrier, String carrierName, String trackingNo, @Schema(nullable = true) String trackingUrl,
			OffsetDateTime shippedAt) {
	}

	public static List<OrderLine> lines(JdbcClient jdbc, UUID orderId) {
		return jdbc.sql("SELECT product_name, option_label, unit_price, quantity, line_amount, discount_amount FROM order_items "
				+ "WHERE order_id = ? ORDER BY created_at, id")
			.param(orderId)
			.query((rs, n) -> new OrderLine(rs.getString("product_name"), rs.getString("option_label"), rs.getLong("unit_price"),
					rs.getInt("quantity"), rs.getLong("line_amount"), rs.getLong("discount_amount")))
			.list();
	}

	public static List<ShipmentInfo> shipments(JdbcClient jdbc, UUID orderId) {
		return jdbc.sql("SELECT carrier, tracking_no, shipped_at FROM shipments WHERE order_id = ? ORDER BY created_at, id")
			.param(orderId)
			.query((rs, n) -> {
				String carrier = rs.getString("carrier");
				String no = rs.getString("tracking_no");
				return new ShipmentInfo(carrier, Carrier.label(carrier), no, Carrier.url(carrier, no),
						rs.getObject("shipped_at", OffsetDateTime.class));
			})
			.list();
	}
}
