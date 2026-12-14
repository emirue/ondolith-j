package dev.ondolithj.commerce.orderview;

import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.commerce.order.OrderStatus;
import dev.ondolithj.commerce.order.PolicyController;
import dev.ondolithj.commerce.orderview.OrderParts.AdminRefundView;
import dev.ondolithj.commerce.orderview.OrderParts.OrderLine;
import dev.ondolithj.commerce.orderview.OrderParts.ReturnView;
import dev.ondolithj.commerce.orderview.OrderParts.ShipmentInfo;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.Period;
import dev.ondolithj.shared.Refused;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리 주문 목록 A-504·상세 A-505(3-F 스펙 PF-19·20). GET 만 둔다 — 이 패키지는 「cms + 주문 있음」에서도 뜨고 기동 점검이 GET 만 받는다(PF-22).
 * 코어 빈(JdbcClient)만 받는다 — commerce 의 빈을 받으면 그 모드의 기동이 실패한다. 상태를 바꾸는 A-506·A-510 은 commerce.order 에 있다.
 */
@RestController
class AdminOrdersController {

	private static final String PROBLEM = "application/problem+json";

	/** ApiErrors 의 경로 형식 불량 404 와 같은 글자(PaymentController.NOT_FOUND 와 같다 — 패키지가 달라 상수를 둔다). */
	static final String NOT_FOUND = "찾을 수 없습니다";

	static final int PAGE = 20;

	/** PaymentController.ORDER_NO 와 같은 글자(그쪽은 payment 패키지라 cms + 주문 있음에서 뜨지 않는다). */
	static final Pattern ORDER_NO = Pattern.compile("^[0-9]{8}-[34679ACDEFGHJKMNPQRTUVWXY]{10}$");

	/** 1 이상 정수(아홉 자리까지). 상한은 없다(PF-19) — 넘치는 쪽은 빈 목록이다. */
	private static final Pattern PAGE_NO = Pattern.compile("^[1-9][0-9]{0,8}$");

	private static final Set<String> STATUSES = Arrays.stream(OrderStatus.values()).map(OrderStatus::code)
		.collect(Collectors.toUnmodifiableSet());

	// 열린 환불(requested·sent) — SiteTypeController.OPEN_ORDERS 와 같은 상태 술어. refunds_order_idx(V27)
	private static final String OPEN_REFUND = "EXISTS (SELECT 1 FROM refunds r WHERE r.order_id = o.id AND r.status IN ('requested', 'sent'))";

	// 첫 품목 이름·품목 수는 상관 부질의(한 문장 — N+1 없음). 상태가 있으면 orders_status_created_idx, 없으면 orders_created_idx(V26)
	private static final String LIST = "SELECT o.order_no, o.status, o.created_at, o.total_amount, o.receiver_name, "
			+ "o.user_id IS NOT NULL AS member, "
			+ "(SELECT i.product_name FROM order_items i WHERE i.order_id = o.id ORDER BY i.created_at, i.id LIMIT 1) AS first_item_name, "
			+ "(SELECT count(*) FROM order_items i WHERE i.order_id = o.id) AS item_count, " + OPEN_REFUND + " AS open_refund "
			+ "FROM orders o WHERE (CAST(? AS text) IS NULL OR o.status = ?) AND (?::timestamptz IS NULL OR o.created_at >= ?) "
			+ "AND (?::timestamptz IS NULL OR o.created_at < ?) AND (NOT ?::boolean OR " + OPEN_REFUND + ") "
			+ "ORDER BY o.created_at DESC, o.id DESC LIMIT " + (PAGE + 1) + " OFFSET ?";

	private static final String DETAIL = "SELECT order_no, status, created_at, updated_at, delivered_at, user_id IS NOT NULL AS member, "
			+ "subtotal_amount, discount_amount, shipping_fee, total_amount, orderer_email, orderer_phone, receiver_name, receiver_phone, "
			+ "postcode, address1, address2, delivery_memo FROM orders WHERE id = ?";

	// 원문(raw_response)·secret·결제 키 전체는 싣지 않는다(PF-20 — 원문은 payment.view 의 A-508·A-603 에서 본다)
	private static final String PAYMENTS = "SELECT kind, status, amount, left(payment_key, 4) AS key_head, approved_at, created_at "
			+ "FROM payments WHERE order_id = ? ORDER BY created_at, id";

	/** 연락처·주소는 싣지 않는다(PF-19). member 는 회원 주문인가. openRefund 는 처리 중인 취소·환불(requested·sent)이 있는가(3-G 최종 검토 I-1). */
	record AdminOrderRow(String orderNo, String status, OffsetDateTime createdAt, long totalAmount, String receiverName, boolean member,
			String firstItemName, long itemCount, boolean openRefund) {
	}

	/** from·to·status 는 받은 거르기(없으면 null). 합계 없이 다음 쪽이 있는지만 알린다. */
	record AdminOrderList(@Schema(nullable = true) LocalDate from, @Schema(nullable = true) LocalDate to,
			@Schema(nullable = true) String status, int page, boolean hasNext, List<AdminOrderRow> items) {
	}

	/** keyHead 는 결제 키 앞 네 글자. */
	record AdminOrderPayment(String kind, String status, long amount, String keyHead, @Schema(nullable = true) OffsetDateTime approvedAt,
			OffsetDateTime createdAt) {
	}

	/** A-510 택배사 고르기의 선택지(Carrier 차례 그대로 — 화면은 목록을 따로 두지 않는다). */
	record CarrierOption(String code, String name) {
	}

	/** 가리지 않는다(PF-20). return_fee 는 A-512 의 지금 반품 배송비 — 수거 확인 대화가 보인다(3-H PH-6·I-3). */
	record AdminOrder(String orderNo, String status, OffsetDateTime createdAt, OffsetDateTime updatedAt,
			@Schema(nullable = true) OffsetDateTime deliveredAt, boolean member, long subtotalAmount, long discountAmount, long shippingFee,
			long totalAmount, String ordererEmail, String ordererPhone, String receiverName, String receiverPhone, String postcode,
			String address1, String address2, String deliveryMemo, List<OrderLine> items, List<AdminOrderPayment> payments,
			List<ShipmentInfo> shipments, List<CarrierOption> carriers, List<AdminRefundView> refunds, List<ReturnView> returns,
			PolicyController.ReturnFee returnFee) {
	}

	private static final List<CarrierOption> CARRIERS = Arrays.stream(Carrier.values()).map(c -> new CarrierOption(c.code(), c.label()))
		.toList();

	/** 하루 경계의 시간대(서버 — CQ22 (가)). 시험이 고정한다. */
	volatile Clock clock = Clock.systemDefaultZone();

	private final JdbcClient jdbc;

	AdminOrdersController(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@AdminPermission(Permission.ORDER_VIEW)
	@GetMapping("/api/admin/shop/orders")
	@ApiResponse(responseCode = "200", description = "주문 시각 내림차순, 쪽 20. 다음 쪽이 있는지만 알린다(합계 없음). 기간은 주문 시각, 서버 시간대의 하루(둘 다 포함), 기본·상한 없음. refund=open 이면 처리 중인 취소·환불이 있는 주문만")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "order.view 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.status(16 코드가 아님)·errors.from·errors.to(날짜 꼴·시작이 종료보다 늦음)·errors.page(1 이상 정수가 아님)·errors.refund(open 이 아님)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	AdminOrderList list(@RequestParam(required = false) String status, @RequestParam(required = false) String from,
			@RequestParam(required = false) String to, @RequestParam(required = false) String page,
			@RequestParam(required = false) String refund) {
		Map<String, String> errors = new LinkedHashMap<>();
		String s = status == null || status.isEmpty() ? null : status;
		if (s != null && !STATUSES.contains(s)) {
			errors.put("status", "상태가 올바르지 않습니다");
		}
		boolean open = "open".equals(refund);
		if (!open && refund != null && !refund.isEmpty()) {
			errors.put("refund", "환불 거르기가 올바르지 않습니다");
		}
		Period period = Period.read(from, to, clock.getZone(), errors);
		int p = 1;
		if (page != null) {
			if (PAGE_NO.matcher(page).matches()) {
				p = Integer.parseInt(page);
			}
			else {
				errors.put("page", "1 이상의 정수");
			}
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		List<AdminOrderRow> rows = jdbc.sql(LIST)
			.params(s, s, period.start(), period.start(), period.end(), period.end(), open, (p - 1L) * PAGE) // int 곱은 큰 쪽 번호에서 넘친다
			.query((rs, n) -> new AdminOrderRow(rs.getString("order_no"), rs.getString("status"),
					rs.getObject("created_at", OffsetDateTime.class), rs.getLong("total_amount"), rs.getString("receiver_name"),
					rs.getBoolean("member"), rs.getString("first_item_name"), rs.getLong("item_count"), rs.getBoolean("open_refund")))
			.list();
		return new AdminOrderList(period.from(), period.to(), s, p, rows.size() > PAGE, rows.subList(0, Math.min(PAGE, rows.size())));
	}

	@AdminPermission(Permission.ORDER_VIEW)
	@GetMapping("/api/admin/shop/orders/{orderNo}")
	@ApiResponse(responseCode = "200", description = "주문 전체 칸(가리지 않음)·품목·결제 행(키 앞 네 글자, 원문 없음)·송장·택배사 선택지·취소·환불 내역(시도·PG 코드·다시 확인 기한, PG 원문 없음)·반품 내역·지금의 반품 배송비 정책")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "order.view 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 주문·주문번호 꼴이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	AdminOrder detail(@PathVariable String orderNo) {
		if (!ORDER_NO.matcher(orderNo).matches()) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		UUID id = jdbc.sql("SELECT id FROM orders WHERE order_no = ?")
			.param(orderNo)
			.query(UUID.class)
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
		List<OrderLine> items = OrderParts.lines(jdbc, id);
		List<AdminOrderPayment> payments = jdbc.sql(PAYMENTS)
			.param(id)
			.query((rs, n) -> new AdminOrderPayment(rs.getString("kind"), rs.getString("status"), rs.getLong("amount"),
					rs.getString("key_head"), rs.getObject("approved_at", OffsetDateTime.class),
					rs.getObject("created_at", OffsetDateTime.class)))
			.list();
		List<ShipmentInfo> shipments = OrderParts.shipments(jdbc, id);
		List<AdminRefundView> refunds = OrderParts.adminRefunds(jdbc, id);
		List<ReturnView> returns = OrderParts.returns(jdbc, id, PolicyController.exchangeUnpaidDays(jdbc));
		PolicyController.ReturnFee returnFee = PolicyController.returnFee(jdbc);
		return jdbc.sql(DETAIL)
			.param(id)
			.query((rs, n) -> new AdminOrder(rs.getString("order_no"), rs.getString("status"),
					rs.getObject("created_at", OffsetDateTime.class), rs.getObject("updated_at", OffsetDateTime.class),
					rs.getObject("delivered_at", OffsetDateTime.class), rs.getBoolean("member"), rs.getLong("subtotal_amount"),
					rs.getLong("discount_amount"), rs.getLong("shipping_fee"), rs.getLong("total_amount"), rs.getString("orderer_email"),
					rs.getString("orderer_phone"), rs.getString("receiver_name"), rs.getString("receiver_phone"), rs.getString("postcode"),
					rs.getString("address1"), rs.getString("address2"), rs.getString("delivery_memo"), items, payments, shipments,
					CARRIERS, refunds, returns, returnFee))
			.single();
	}
}
