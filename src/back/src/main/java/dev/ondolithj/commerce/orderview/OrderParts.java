package dev.ondolithj.commerce.orderview;

import dev.ondolithj.commerce.payment.ReturnController;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 손님 주문 상세(P-502, commerce.order)와 관리 상세(A-505, 이 패키지)가 같은 꼴로 내는 품목·송장 행(3-F 계획 해석 3). springdoc 은 스키마를
 * 단순 이름으로 모으므로 같은 이름의 레코드가 둘이면 하나가 다른 것을 덮는다 — 한 곳에 둔다. 「cms + 주문 있음」에서도 뜨는 패키지라 여기다.
 */
public final class OrderParts {

	/** 같은 키로 다시 보내는 창(3-G 스펙 PG-4) — sent_at 기준. Refunds 와 A-505 가 같은 글자를 쓴다. */
	public static final String REFUND_WINDOW = "14 days";

	/** 새 키까지 기다리는 시간(PG-5, R-12 임의값) — 가장 최근 보냄·응답 기록(updated_at)부터(최종 검토 I-2). */
	public static final String REFUND_COOL_DOWN = "1 hour";

	// 다시 확인 기한은 보낸 적이 있으면, 새 키 가능 시각은 보내는 중일 때만(3-G 계획 해석 6)
	private static final String REFUNDS = "SELECT id, kind, status, done_via, requester, amount, reason, reject_reason, created_at, done_at, "
			+ "attempt, pg_code, sent_at, sent_at + ?::interval AS recheck_until, "
			+ "CASE WHEN status = 'sent' THEN updated_at + ?::interval END AS retry_after FROM refunds WHERE order_id = ? ORDER BY created_at, id";

	// 이름·옵션은 주문 품목 스냅샷(FR-612)
	private static final String REFUND_ITEMS = "SELECT ri.refund_id, i.product_name, i.option_label, ri.quantity, ri.amount "
			+ "FROM refund_items ri JOIN order_items i ON i.id = ri.order_item_id WHERE ri.refund_id = ANY(?) ORDER BY i.created_at, i.id";

	// 반품 내역(3-H PH-17). refund_id 는 그 반품의 환불 행(정산 뒤에만 — refunds_return_key 로 하나).
	// 3-H2b: unpaid_days 는 기한(인자 일, null 이면 늘 null)을 넘긴 차액결제대기 교환의 updated_at 부터 지난 날수(내림 — 계획 해석 3),
	// 차액 결제는 살아 있는 것 먼저, 없으면 가장 최근 failed(해석 4)
	private static final String RETURNS = "SELECT t.id, t.status, t.reason, t.reject_reason, t.fault, t.fee_policy, t.fee_amount, t.created_at, "
			+ "r.id AS refund_id, t.kind, t.new_option_label, t.price_difference, d.status AS diff_status, d.amount AS diff_amount, "
			+ "CASE WHEN t.kind = 'exchange' AND t.status = 'collected' AND o.status = 'exchange_payment_pending' "
			+ "AND o.updated_at + make_interval(days => ?) < clock_timestamp() "
			+ "THEN floor(extract(epoch FROM clock_timestamp() - o.updated_at) / 86400)::int END AS unpaid_days "
			+ "FROM returns t JOIN orders o ON o.id = t.order_id LEFT JOIN refunds r ON r.return_id = t.id "
			+ "LEFT JOIN LATERAL (SELECT p.status, p.amount FROM payments p WHERE p.return_id = t.id AND p.kind = 'exchange_diff' "
			+ "ORDER BY (p.status <> 'failed') DESC, p.created_at DESC, p.id DESC LIMIT 1) d ON true "
			+ "WHERE t.order_id = ? ORDER BY t.created_at, t.id";

	// 품목 i 의 거부되지 않은 교환 수량 합과 가장 최근 교환 옵션 글자(3-H3 SP-10) — 같은 품목의 교환이 둘이어도 집계라 한 행
	private static final String EXCHANGED = "LEFT JOIN LATERAL (SELECT coalesce(sum(xi.quantity), 0) AS exchanged, "
			+ "(array_agg(t.new_option_label ORDER BY t.created_at DESC, t.id DESC))[1] AS label FROM returns t "
			+ "JOIN return_items xi ON xi.return_id = t.id WHERE xi.order_item_id = i.id AND t.kind = 'exchange' AND t.status <> 'rejected') ex ON true ";

	private static final String RETURN_ITEMS = "SELECT x.return_id, i.product_name, i.option_label, x.quantity, x.exchanged_quantity, "
			+ "ex.label AS exchanged_option_label FROM return_items x JOIN order_items i ON i.id = x.order_item_id " + EXCHANGED
			+ "WHERE x.return_id = ANY(?) ORDER BY i.created_at, i.id";

	private OrderParts() {
	}

	/**
	 * 스냅샷 칸만(FR-612). id·settled_quantity 는 부분 환불 고르기의 남은 수량(3-G PG-25). exchanged_left 는 교환 옵션 남은 수(x − sx — 교환 도착
	 * 전에도 0 보다 클 수 있다), 원래 옵션 남은 수는 화면이 quantity − settled_quantity − exchanged_left 로 셈한다(3-H3 SP-10).
	 */
	public record OrderLine(UUID id, String productName, String optionLabel, long unitPrice, int quantity, long lineAmount,
			long discountAmount, int settledQuantity, int exchangedLeft, @Schema(nullable = true) String exchangedOptionLabel) {
	}

	/**
	 * 이름·조회 주소는 서버가 Carrier 로 만든다(PF-12). 목록 밖·기타면 주소가 없다. kind 는 initial(최초)·exchange(교환품 — 3-H2 PX-14), return_id 는
	 * 교환 송장의 교환 행(최초는 null — 관리 화면이 열린 교환의 송장을 고른다).
	 */
	public record ShipmentInfo(String carrier, String carrierName, String trackingNo, @Schema(nullable = true) String trackingUrl,
			OffsetDateTime shippedAt, String kind, @Schema(nullable = true) UUID returnId) {
	}

	public record RefundItemView(String productName, String optionLabel, int quantity, long amount) {
	}

	/** 취소·환불 내역(P-508 흡수 — 3-G PG-25). 손님에게는 시도·PG 코드·원문을 싣지 않는다. */
	public record RefundView(UUID id, String kind, String status, @Schema(nullable = true) String doneVia, String requester, long amount,
			String reason, @Schema(nullable = true) String rejectReason, OffsetDateTime createdAt, @Schema(nullable = true) OffsetDateTime doneAt,
			List<RefundItemView> items) {
	}

	/** RefundView 칸에 시도·마지막 PG 코드·보낸 시각·다시 확인 기한·새 키 가능 시각(명시 거절 코드일 때만 뜻이 있다 — 화면이 설명한다). */
	public record AdminRefundView(UUID id, String kind, String status, @Schema(nullable = true) String doneVia, String requester, long amount,
			String reason, @Schema(nullable = true) String rejectReason, OffsetDateTime createdAt, @Schema(nullable = true) OffsetDateTime doneAt,
			List<RefundItemView> items, int attempt, @Schema(nullable = true) String pgCode, @Schema(nullable = true) OffsetDateTime sentAt,
			@Schema(nullable = true) OffsetDateTime recheckUntil, @Schema(nullable = true) OffsetDateTime retryAfter) {
	}

	/** exchanged_quantity 는 그중 교환 옵션 수, exchanged_option_label 은 그 품목의 교환 글자(교환 행의 품목에도 실린다 — 3-H3 해석 6). */
	public record ReturnItemView(String productName, String optionLabel, int quantity, int exchangedQuantity,
			@Schema(nullable = true) String exchangedOptionLabel) {
	}

	/** 교환 차액 결제(3-H2b Minor 5). status 는 pending·approved·failed. */
	public record DiffPayment(String status, long amount) {
	}

	/**
	 * 반품 내역(P-513·A-511 흡수 — 3-H PH-17). 손님·관리가 같은 레코드. refund_amount 는 collected 일 때만 정산과 같은 함수로 셈한 환불 예정액이고
	 * (수거 뒤 장부가 얼어 정산까지 변하지 않는다 — PH-11) 그 밖은 null. 돈의 결과는 refund_id 의 환불 행이다. 교환 행(kind exchange — 3-H2)은
	 * 새 옵션 글자·차액을 싣고 환불 예정액이 없다. 반품 행의 둘은 null. diff_payment 는 그 교환의 차액 결제(살아 있는 것, 없으면 가장 최근 failed,
	 * 없으면 null), unpaid_days 는 차액 미납 일수(A-505 만 — P-502 는 늘 null, 3-H2b 계획 해석 2).
	 */
	public record ReturnView(UUID id, String status, String reason, @Schema(nullable = true) String rejectReason,
			@Schema(nullable = true) String fault, @Schema(nullable = true) String feePolicy, @Schema(nullable = true) Long feeAmount,
			@Schema(nullable = true) Long refundAmount, @Schema(nullable = true) UUID refundId, OffsetDateTime createdAt,
			List<ReturnItemView> items, String kind, @Schema(nullable = true) String newOptionLabel,
			@Schema(nullable = true) Long priceDifference, @Schema(nullable = true) DiffPayment diffPayment,
			@Schema(nullable = true) Integer unpaidDays) {
	}

	public static List<OrderLine> lines(JdbcClient jdbc, UUID orderId) {
		return jdbc.sql("SELECT i.id, i.product_name, i.option_label, i.unit_price, i.quantity, i.line_amount, i.discount_amount, "
				+ "i.settled_quantity, ex.exchanged - sp.sx AS exchanged_left, ex.label AS exchanged_option_label FROM order_items i " + EXCHANGED
				+ "LEFT JOIN LATERAL (SELECT coalesce(sum(ri.exchanged_quantity), 0) AS sx FROM refund_items ri JOIN refunds r ON r.id = ri.refund_id "
				+ "WHERE ri.order_item_id = i.id AND r.status <> 'rejected') sp ON true WHERE i.order_id = ? ORDER BY i.created_at, i.id")
			.param(orderId)
			.query((rs, n) -> new OrderLine(rs.getObject("id", UUID.class), rs.getString("product_name"), rs.getString("option_label"),
					rs.getLong("unit_price"), rs.getInt("quantity"), rs.getLong("line_amount"), rs.getLong("discount_amount"),
					rs.getInt("settled_quantity"), rs.getInt("exchanged_left"), rs.getString("exchanged_option_label")))
			.list();
	}

	public static List<ShipmentInfo> shipments(JdbcClient jdbc, UUID orderId) {
		return jdbc.sql("SELECT carrier, tracking_no, shipped_at, kind, return_id FROM shipments WHERE order_id = ? ORDER BY created_at, id")
			.param(orderId)
			.query((rs, n) -> {
				String carrier = rs.getString("carrier");
				String no = rs.getString("tracking_no");
				return new ShipmentInfo(carrier, Carrier.label(carrier), no, Carrier.url(carrier, no),
						rs.getObject("shipped_at", OffsetDateTime.class), rs.getString("kind"), rs.getObject("return_id", UUID.class));
			})
			.list();
	}

	public static List<RefundView> refunds(JdbcClient jdbc, UUID orderId) {
		return adminRefunds(jdbc, orderId).stream()
			.map(r -> new RefundView(r.id(), r.kind(), r.status(), r.doneVia(), r.requester(), r.amount(), r.reason(), r.rejectReason(),
					r.createdAt(), r.doneAt(), r.items()))
			.toList();
	}

	/** 행 질의 하나 + 품목 질의 하나(환불이 없으면 품목은 읽지 않는다). */
	public static List<AdminRefundView> adminRefunds(JdbcClient jdbc, UUID orderId) {
		Map<UUID, List<RefundItemView>> items = new LinkedHashMap<>();
		List<AdminRefundView> rows = jdbc.sql(REFUNDS).params(REFUND_WINDOW, REFUND_COOL_DOWN, orderId).query((rs, n) -> {
			List<RefundItemView> mine = new ArrayList<>();
			items.put(rs.getObject("id", UUID.class), mine);
			return new AdminRefundView(rs.getObject("id", UUID.class), rs.getString("kind"), rs.getString("status"), rs.getString("done_via"),
					rs.getString("requester"), rs.getLong("amount"), rs.getString("reason"), rs.getString("reject_reason"),
					rs.getObject("created_at", OffsetDateTime.class), rs.getObject("done_at", OffsetDateTime.class), mine, rs.getInt("attempt"),
					rs.getString("pg_code"), rs.getObject("sent_at", OffsetDateTime.class), rs.getObject("recheck_until", OffsetDateTime.class),
					rs.getObject("retry_after", OffsetDateTime.class));
		}).list();
		if (!items.isEmpty()) {
			jdbc.sql(REFUND_ITEMS).param(items.keySet().toArray(UUID[]::new)).query(rs -> {
				items.get(rs.getObject("refund_id", UUID.class))
					.add(new RefundItemView(rs.getString("product_name"), rs.getString("option_label"), rs.getInt("quantity"), rs.getLong("amount")));
			});
		}
		return rows;
	}

	/**
	 * 행 질의 하나 + 품목 질의 하나(반품이 없으면 품목은 읽지 않는다). 행 읽기 안에서 다른 질의를 열지 않는다 — 예정액은 읽은 뒤에 셈한다.
	 * unpaidAfterDays 는 차액 미납 기한(A-512) — null 이면 unpaid_days 가 늘 null 이다(P-502).
	 */
	public static List<ReturnView> returns(JdbcClient jdbc, UUID orderId, Integer unpaidAfterDays) {
		Map<UUID, List<ReturnItemView>> items = new LinkedHashMap<>();
		List<ReturnView> rows = jdbc.sql(RETURNS).params(unpaidAfterDays, orderId).query((rs, n) -> {
			List<ReturnItemView> mine = new ArrayList<>();
			items.put(rs.getObject("id", UUID.class), mine);
			return new ReturnView(rs.getObject("id", UUID.class), rs.getString("status"), rs.getString("reason"), rs.getString("reject_reason"),
					rs.getString("fault"), rs.getString("fee_policy"), rs.getObject("fee_amount") == null ? null : rs.getLong("fee_amount"), null,
					rs.getObject("refund_id", UUID.class), rs.getObject("created_at", OffsetDateTime.class), mine, rs.getString("kind"),
					rs.getString("new_option_label"), rs.getObject("price_difference") == null ? null : rs.getLong("price_difference"),
					rs.getString("diff_status") == null ? null : new DiffPayment(rs.getString("diff_status"), rs.getLong("diff_amount")),
					rs.getObject("unpaid_days") == null ? null : rs.getInt("unpaid_days"));
		}).list();
		if (!items.isEmpty()) {
			jdbc.sql(RETURN_ITEMS).param(items.keySet().toArray(UUID[]::new)).query(rs -> {
				items.get(rs.getObject("return_id", UUID.class))
					.add(new ReturnItemView(rs.getString("product_name"), rs.getString("option_label"), rs.getInt("quantity"),
							rs.getInt("exchanged_quantity"), rs.getString("exchanged_option_label")));
			});
		}
		return rows.stream()
			// 교환은 도착까지 collected 이고 스냅샷이 없다 — 반품만 셈한다(3-H2 PX-24)
			.map(r -> !r.status().equals("collected") || !r.kind().equals("return") ? r
					: new ReturnView(r.id(), r.status(), r.reason(), r.rejectReason(), r.fault(), r.feePolicy(), r.feeAmount(),
							ReturnController.settlement(jdbc, r.id(), r.feePolicy(), r.feeAmount()).amount(), r.refundId(), r.createdAt(), r.items(),
						r.kind(), r.newOptionLabel(), r.priceDifference(), r.diffPayment(), r.unpaidDays()))
			.toList();
	}
}
