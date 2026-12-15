package dev.ondolithj.commerce.order;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.auth.SignedIn;
import dev.ondolithj.commerce.orderview.OrderParts;
import dev.ondolithj.commerce.orderview.OrderParts.OrderLine;
import dev.ondolithj.commerce.orderview.OrderParts.RefundView;
import dev.ondolithj.commerce.orderview.OrderParts.ReturnView;
import dev.ondolithj.commerce.orderview.OrderParts.ShipmentInfo;
import dev.ondolithj.shared.ApiErrors;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.EmailCheck;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.Refused;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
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

/**
 * 손님 주문 — 내 주문 P-501·주문 상세 P-502(배송 칸이 P-505)·비회원 조회 P-504·구매확정 P-510(3-F 스펙 PF-2~8·15·24, 2.2). 소유권은 SQL 술어다 —
 * 남의 주문·없는 주문·grant 없는 비회원 주문·꼴이 아닌 번호가 같은 404 다(3-D 결제 준비와 같은 글자). grant 는 getSession(false) 로만 읽는다.
 * 비회원 조회의 실패는 모두 errors 칸 없는 한 몸 404 이고 세션을 만들지 않으며 로그 줄을 쓰지 않는다(PF-3). 성공 때만 세션을 옮기고 grant 에 더한다(PF-4).
 * ponytail: IP 키는 ClientIp.key 이고 origin.secret 이 없으면 CloudFront 뒤에서 사이트 전체가 분당 5 다(D86 1.12, R-16, 4-A RA-2). 번호 한도의 시간 창 키 1만 개는 꼴
 * 맞는 무작위 번호로 채울 수 있고 차면 창이 끝날 때까지 모든 비회원 조회가 429 다(R-15) — 보이면 키 상한을 올리거나 번호 한도를 DB 로 옮긴다.
 */
@RestController
class OrdersController {

	private static final String PROBLEM = "application/problem+json";

	/** ApiErrors 의 경로 형식 불량 404 와 같은 글자(PaymentController.NOT_FOUND 와 같다 — 패키지가 달라 상수를 둔다). */
	static final String NOT_FOUND = "찾을 수 없습니다";

	static final String LOOKUP_FAILED = "주문 정보를 찾을 수 없습니다. 주문번호와 연락처를 확인해 주세요";

	static final String ALREADY = "이미 구매확정된 주문입니다";

	static final String NOT_DELIVERED = "배송이 완료된 주문만 확정할 수 있습니다";

	static final String REFUND_OPEN = "처리 중인 취소·환불이 있어 확정할 수 없습니다";

	/** 열린 환불(requested·sent) — 확정·자동 확정이 기다린다(3-G Ruling 1). */
	static final String OPEN_REFUND = "SELECT EXISTS (SELECT 1 FROM refunds WHERE order_id = ? AND status IN ('requested', 'sent'))";

	static final int PAGE = 20;

	static final int MAX_PAGE = 100;

	/** PaymentController.ORDER_NO 와 같은 글자. */
	static final Pattern ORDER_NO = Pattern.compile("^[0-9]{8}-[34679ACDEFGHJKMNPQRTUVWXY]{10}$");

	/** StorefrontController 의 쪽 꼴과 같다(1~100). */
	private static final Pattern PAGE_NO = Pattern.compile("^[1-9][0-9]{0,2}$");

	// 3-D 결제 준비와 같은 글자(PF-5) — 회원 본인 주문이거나 이 세션의 grant 에 든 비회원 주문
	private static final String OWNED = "o.order_no = ? AND (o.user_id = ? OR (o.user_id IS NULL AND o.id = ANY(?::uuid[])))";

	// 내 주문만(grant 주문은 닿지 않는다 — PF-5). 첫 품목 이름·품목 수는 상관 부질의(한 문장 — N+1 없음)
	private static final String MINE = "SELECT o.order_no, o.status, o.created_at, o.total_amount, "
			+ "(SELECT i.product_name FROM order_items i WHERE i.order_id = o.id ORDER BY i.created_at, i.id LIMIT 1) AS first_item_name, "
			+ "(SELECT count(*) FROM order_items i WHERE i.order_id = o.id) AS item_count "
			+ "FROM orders o WHERE o.user_id = ? ORDER BY o.created_at DESC, o.id DESC LIMIT " + (PAGE + 1) + " OFFSET ?";

	private static final String DETAIL = "SELECT user_id IS NULL AS guest, order_no, status, created_at, delivered_at, subtotal_amount, "
			+ "discount_amount, shipping_fee, total_amount, orderer_email, orderer_phone, receiver_name, receiver_phone, postcode, address1, "
			+ "address2, delivery_memo FROM orders WHERE id = ?";

	private static final String LOCK = "SELECT o.id, o.status FROM orders o WHERE " + OWNED + " FOR NO KEY UPDATE";

	// 대조는 한 문장(PF-2). 쓰지 않는 쪽은 NULL 로 넣는다(= NULL 은 참이 아니다). 회원 주문은 로그인으로만 연다
	private static final String MATCH = "SELECT id FROM orders WHERE order_no = ? AND user_id IS NULL "
			+ "AND (orderer_phone = ? OR orderer_email = ?)";

	/** 개인정보 칸이 없다(PF-6). */
	record MyOrderRow(String orderNo, String status, OffsetDateTime createdAt, long totalAmount, String firstItemName, long itemCount) {
	}

	/** 합계 없이 다음 쪽이 있는지만 알린다. */
	record MyOrderList(int page, boolean hasNext, List<MyOrderRow> items) {
	}

	/**
	 * 비회원 주문은 가린다(PF-8 — postcode·address2·delivery_memo 는 null). 결제 행·PG 원문은 싣지 않는다. refunds 는 취소·환불 내역(3-G PG-25),
	 * returns 는 반품 내역(3-H PH-17).
	 */
	record MyOrder(String orderNo, String status, OffsetDateTime createdAt, @Schema(nullable = true) OffsetDateTime deliveredAt,
			long subtotalAmount, long discountAmount, long shippingFee, long totalAmount, String ordererEmail, String ordererPhone,
			String receiverName, String receiverPhone, @Schema(nullable = true) String postcode, String address1,
			@Schema(nullable = true) String address2, @Schema(nullable = true) String deliveryMemo, List<OrderLine> items,
			List<ShipmentInfo> shipments, List<RefundView> refunds, List<ReturnView> returns) {
	}

	/** 연락처는 한 칸 — @ 가 있으면 이메일, 없으면 전화(PF-2). */
	record GuestLookup(String orderNo, String contact) {

		/** 번호·연락처를 로그에 싣지 않는다. */
		@Override
		public String toString() {
			return "GuestLookup[가림]";
		}
	}

	/** 정규화한(대문자) 번호. 화면이 P-502 로 간다. */
	record GuestFound(String orderNo) {
	}

	private record Locked(UUID id, String status) {
	}

	/** 비회원 조회 전용(PF-3) — 분 창 IP·시간 창 번호. 시험이 새 인스턴스로 바꾼다. */
	volatile RateLimiter lookupIp = new RateLimiter(Clock.systemUTC(), Duration.ofMinutes(1), 10_000);

	volatile RateLimiter lookupOrder = new RateLimiter(Clock.systemUTC(), Duration.ofHours(1), 10_000);

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final RateLimitProperties limits;

	OrdersController(JdbcClient jdbc, TransactionTemplate tx, RateLimitProperties limits) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.limits = limits;
	}

	@SignedIn
	@GetMapping("/api/shop/orders")
	@ApiResponse(responseCode = "200", description = "내 주문(회원 본인 것만 — 비회원 조회로 연 주문은 없다), 주문 시각 내림차순, 쪽 20. 다음 쪽이 있는지만 알린다")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.page(1~100 정수가 아님)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	MyOrderList mine(@RequestParam(required = false) String page, @AuthenticationPrincipal Actor actor) {
		int p = 1;
		if (page != null) {
			if (!PAGE_NO.matcher(page).matches() || Integer.parseInt(page) > MAX_PAGE) {
				throw new FieldErrors(Map.of("page", "1 이상 100 이하의 정수"));
			}
			p = Integer.parseInt(page);
		}
		List<MyOrderRow> rows = jdbc.sql(MINE)
			.params(actor.id(), (p - 1) * PAGE)
			.query((rs, n) -> new MyOrderRow(rs.getString("order_no"), rs.getString("status"),
					rs.getObject("created_at", OffsetDateTime.class), rs.getLong("total_amount"), rs.getString("first_item_name"),
					rs.getLong("item_count")))
			.list();
		return new MyOrderList(p, rows.size() > PAGE, rows.subList(0, Math.min(PAGE, rows.size())));
	}

	@PublicApi
	@GetMapping("/api/shop/orders/{orderNo}")
	@ApiResponse(responseCode = "200", description = "주문 상세(품목 스냅샷·배송 — P-505, 취소·환불 내역 — P-508, 반품 내역 — P-513). 비회원 주문은 이름·연락처·주소를 가린다. 세션을 만들지 않는다")
	@ApiResponse(responseCode = "404", description = "주문이 없음(남의 주문·grant 없는 비회원 주문·없는 번호·꼴이 아닌 번호가 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	MyOrder detail(@PathVariable String orderNo, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		if (!ORDER_NO.matcher(orderNo).matches()) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		// id 를 먼저 — 행 읽기(RowMapper) 안에서 다른 질의를 열지 않는다(A-505 와 같은 차례)
		UUID id = jdbc.sql("SELECT o.id FROM orders o WHERE " + OWNED)
			.params(orderNo, me(actor), grant(request))
			.query(UUID.class)
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
		List<OrderLine> items = OrderParts.lines(jdbc, id);
		List<ShipmentInfo> shipments = OrderParts.shipments(jdbc, id);
		List<RefundView> refunds = OrderParts.refunds(jdbc, id);
		List<ReturnView> returns = OrderParts.returns(jdbc, id, null);
		return jdbc.sql(DETAIL).param(id).query((rs, n) -> {
			boolean g = rs.getBoolean("guest");
			return new MyOrder(rs.getString("order_no"), rs.getString("status"), rs.getObject("created_at", OffsetDateTime.class),
					rs.getObject("delivered_at", OffsetDateTime.class), rs.getLong("subtotal_amount"), rs.getLong("discount_amount"),
					rs.getLong("shipping_fee"), rs.getLong("total_amount"), g ? maskEmail(rs.getString("orderer_email")) : rs.getString("orderer_email"),
					g ? maskPhone(rs.getString("orderer_phone")) : rs.getString("orderer_phone"),
					g ? maskName(rs.getString("receiver_name")) : rs.getString("receiver_name"),
					g ? maskPhone(rs.getString("receiver_phone")) : rs.getString("receiver_phone"), g ? null : rs.getString("postcode"),
					g ? maskAddress(rs.getString("address1")) : rs.getString("address1"), g ? null : rs.getString("address2"),
					g ? null : rs.getString("delivery_memo"), items, shipments, refunds, returns);
		}).single();
	}

	@PublicApi
	@PostMapping("/api/shop/orders/guest")
	@ApiResponse(responseCode = "200", description = "찾았다. 새 세션으로 옮기고 그 주문을 grant 에 더했다(최근 10개). 번호는 대문자로 맞춘 것", content = @Content(schema = @Schema(implementation = GuestFound.class)))
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "찾지 못함 — 없는 주문·연락처 다름·회원 주문·꼴이 아님·빈 칸이 같은 몸(errors 칸 없음). 세션을 만들지 않는다", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "조회가 너무 많음(IP 분당·주문번호 시간당). Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> lookup(@RequestBody GuestLookup in, HttpServletRequest request) {
		// ① IP 한도 — 세션을 읽지도 만들지도 않는다
		RateLimiter.Decision ip = lookupIp.hit("guest-lookup-ip:" + ClientIp.key(request), limits.guestLookupIp());
		if (!ip.allowed()) {
			return ApiErrors.tooMany(ip.retryAfterSeconds());
		}
		// ② 꼴 — 번호는 앞뒤 공백을 떼고 대문자로, 연락처는 주문 생성이 저장한 꼴로(이메일 소문자·전화 숫자만)
		String no = in.orderNo() == null ? "" : in.orderNo().strip().toUpperCase(Locale.ROOT);
		String contact = in.contact() == null ? "" : in.contact();
		String email = contact.contains("@") ? EmailCheck.normalize(contact) : null;
		String phone = email == null ? CheckoutController.phone(contact, "contact", new HashMap<>()) : null;
		if (!ORDER_NO.matcher(no).matches() || (email == null && phone == null)) {
			throw new Refused(HttpStatus.NOT_FOUND, LOOKUP_FAILED);
		}
		// ③ 꼴이 맞을 때만 번호 한도 — 지어낸 글자가 시간 창의 키를 채우지 못하게(PF-3)
		RateLimiter.Decision byNo = lookupOrder.hit("guest-lookup:" + no, limits.guestLookupOrderPerHour());
		if (!byNo.allowed()) {
			return ApiErrors.tooMany(byNo.retryAfterSeconds());
		}
		// ④ 대조 한 문장
		UUID id = jdbc.sql(MATCH)
			.params(no, phone, email)
			.query(UUID.class)
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, LOOKUP_FAILED));
		CheckoutController.moveSession(request, id);
		return ResponseEntity.ok(new GuestFound(no));
	}

	@PublicApi
	@PostMapping("/api/shop/orders/{orderNo}/confirm")
	@ApiResponse(responseCode = "204", description = "구매확정했다(배송완료 → 구매확정). 되돌릴 수 없다", content = @Content)
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "주문이 없음(남의 주문·grant 없는 비회원 주문·없는 번호·꼴이 아닌 번호가 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "이미 구매확정된 주문·배송완료가 아닌 주문·처리 중인 취소·환불이 있음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> confirm(@PathVariable String orderNo, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		if (!ORDER_NO.matcher(orderNo).matches()) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		UUID me = me(actor);
		UUID[] grant = grant(request);
		// 주문 행 잠금 뒤 지금 상태를 본다 — 자동 확정·다른 요청과 겹치면 늦은 쪽이 새 상태로 409(2.7 #4)
		tx.executeWithoutResult(s -> {
			Locked o = jdbc.sql(LOCK)
				.params(orderNo, me, grant)
				.query((rs, n) -> new Locked(rs.getObject("id", UUID.class), rs.getString("status")))
				.optional()
				.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
			// 확정은 종료 상태라 열린 환불의 종료(PG-15)가 오지 않는다 — 잠금 뒤의 새 문장이라 그새 커밋된 접수도 본다
			if (jdbc.sql(OPEN_REFUND).param(o.id()).query(Boolean.class).single()) {
				throw new Refused(HttpStatus.CONFLICT, REFUND_OPEN);
			}
			if (OrderStatus.CONFIRMED.code().equals(o.status())) {
				throw new Refused(HttpStatus.CONFLICT, ALREADY);
			}
			if (!OrderStatus.DELIVERED.code().equals(o.status())) {
				throw new Refused(HttpStatus.CONFLICT, NOT_DELIVERED);
			}
			if (!OrderStatus.move(jdbc, o.id(), OrderStatus.DELIVERED, OrderStatus.CONFIRMED)) {
				throw new IllegalStateException("delivered → confirmed 가 잠근 행에서 0행입니다");
			}
		});
		return ResponseEntity.noContent().build();
	}

	private static UUID me(Actor actor) {
		return actor == null ? null : actor.id();
	}

	/** 세션을 만들지 않고 읽는다(getSession(false)). 없으면 빈 배열. PaymentController.grant 와 같은 몸(그쪽은 payment 패키지). */
	private static UUID[] grant(HttpServletRequest request) {
		HttpSession session = request.getSession(false);
		if (session != null && session.getAttribute(CheckoutController.ORDER_GRANT) instanceof List<?> ids) {
			return ids.stream().filter(UUID.class::isInstance).map(UUID.class::cast).toArray(UUID[]::new);
		}
		return new UUID[0];
	}

	/** 첫 글자 + 나머지 글자 수만큼 *(한 글자면 *). 글자는 코드 포인트다. */
	static String maskName(String v) {
		int n = v.codePointCount(0, v.length());
		return n <= 1 ? "*" : v.substring(0, v.offsetByCodePoints(0, 1)) + "*".repeat(n - 1);
	}

	/** 숫자 8~15개(저장 꼴) — 앞 3 + *(길이 − 7) + 뒤 4. */
	static String maskPhone(String v) {
		return v.substring(0, 3) + "*".repeat(v.length() - 7) + v.substring(v.length() - 4);
	}

	/** 로컬의 첫 글자 + ***@ + 도메인. */
	static String maskEmail(String v) {
		int at = v.lastIndexOf('@');
		return at < 1 ? "***" : v.substring(0, v.offsetByCodePoints(0, 1)) + "***" + v.substring(at);
	}

	/** 공백으로 나눈 앞 두 낱말 + ***(두 낱말 이하면 그대로). */
	static String maskAddress(String v) {
		String[] words = v.strip().split("\\s+");
		return words.length <= 2 ? v : words[0] + " " + words[1] + " ***";
	}
}
