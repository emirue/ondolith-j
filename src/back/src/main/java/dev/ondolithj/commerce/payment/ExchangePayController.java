package dev.ondolithj.commerce.payment;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.auth.Reauth;
import dev.ondolithj.commerce.order.OrderStatus;
import dev.ondolithj.commerce.payment.PaymentController.Kind;
import dev.ondolithj.commerce.payment.PaymentController.Verdict;
import dev.ondolithj.commerce.payment.PaymentGateway.Outcome;
import dev.ondolithj.commerce.payment.PaymentGateway.PgState;
import dev.ondolithj.commerce.payment.ReconcileController.ResolveResult;
import dev.ondolithj.commerce.payment.RefundController.RejectInput;
import dev.ondolithj.mail.MailLinks;
import dev.ondolithj.shared.ApiErrors;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.Refused;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.postgresql.util.PSQLException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedRuntimeException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * 교환 차액 결제 P-514 준비·승인(3-H2 스펙 PX-12·13, 2.4)과 관리 「차액 결제 다시 확인」·「차액 직접 받음」(PX-12·19). 3-D 승인 기계(PaymentController)의
 * 교환판이다 — 다른 곳만: 토스 orderId 는 교환 id, 금액은 교환 행의 차액(트리거로 고정), 결제 행은 kind exchange_diff·return_id 이고 교환당 살아 있는
 * 하나(payments_exchange_live_key). 판정은 afterConfirm·afterLookup 그대로이고, 입금 대기도 결과 불명처럼 pending·502 다. 승인된 차액 결제 확인이
 * 주문 상태 검사보다 먼저다(발송·도착 뒤의 새로고침도 200). PG 호출은 트랜잭션·DB 연결 밖. 준비·승인은 손님 동작이라 작업 로그가 없고 세션을 만들지
 * 않는다(grant 는 읽기만). 관리 둘은 같은 트랜잭션에 작업 로그를 쓴다.
 */
@RestController
class ExchangePayController {

	private static final Logger log = LoggerFactory.getLogger(ExchangePayController.class);

	private static final String PROBLEM = "application/problem+json";

	static final String NOTHING_TO_PAY = "결제할 차액이 없습니다";

	static final String NO_DIRECT = "차액 확인 권한이 없습니다";

	static final String CHECK_FIRST = "차액 결제 결과를 먼저 확인하세요";

	// 준비: 한 질의(잠그지 않음, 소유권 술어). 이름은 교환한 품목의 것(교환 품목은 하나 — PX-4)
	private static final String PREPARE = "SELECT o.status, t.status AS exchange_status, t.price_difference, "
			+ "EXISTS (SELECT 1 FROM payments p WHERE p.return_id = t.id AND p.kind = 'exchange_diff' AND p.status = 'pending') AS busy, "
			+ "(SELECT i.product_name FROM return_items x JOIN order_items i ON i.id = x.order_item_id WHERE x.return_id = t.id) AS name "
			+ "FROM orders o JOIN returns t ON t.order_id = o.id WHERE o.order_no = ? AND t.id = ? AND t.kind = 'exchange' "
			+ "AND (o.user_id = ? OR (o.user_id IS NULL AND o.id = ANY(?::uuid[])))";

	// 승인 트랜잭션 1 — 교환 id 와 주인 술어로 주문 행을 잠근다. 교환 상태도 읽는다(같은 주문의 거부·도착한 교환 id 로는 내지 못한다)
	private static final String LOCK = "SELECT o.id, o.status, o.order_no, t.status AS exchange_status, t.price_difference FROM orders o "
			+ "JOIN returns t ON t.order_id = o.id WHERE t.id = ? AND t.kind = 'exchange' "
			+ "AND (o.user_id = ? OR (o.user_id IS NULL AND o.id = ANY(?::uuid[]))) FOR NO KEY UPDATE OF o";

	private static final String APPROVED = "SELECT amount FROM payments WHERE return_id = ? AND kind = 'exchange_diff' AND status = 'approved'";

	private static final String LIVE = "SELECT id, payment_key FROM payments WHERE return_id = ? AND kind = 'exchange_diff' AND status = 'pending'";

	// 금액은 교환 행에서 옮긴다(Java 값이 아니다). 살아 있는 차액 결제가 있으면 0행(색인 payments_exchange_live_key)
	private static final String CLAIM = "INSERT INTO payments (order_id, kind, status, pg, payment_key, amount, return_id) "
			+ "SELECT t.order_id, 'exchange_diff', 'pending', 'toss', ?, t.price_difference, t.id FROM returns t WHERE t.id = ? "
			+ "ON CONFLICT (return_id) WHERE kind = 'exchange_diff' AND status <> 'failed' DO NOTHING RETURNING id";

	private static final String LOCK_STATUS = "SELECT status FROM orders WHERE id = ? FOR NO KEY UPDATE";

	// 트랜잭션 3 — 기록이 실패하면 원문만 pending 행에 남긴다(PaymentController 와 같은 꼴)
	private static final String RAW_ONLY = "UPDATE payments SET raw_response = coalesce(?::jsonb, raw_response), updated_at = now() "
			+ "WHERE id = ? AND status = 'pending'";

	// 관리 다시 확인: 잠그지 않고 교환(주문번호로)과 그 pending 차액 결제를 한 질의로. aged·recorded 는 「없음」 닫기만 쓴다(3-E R-18 꼴)
	private static final String RECHECK = "SELECT o.id AS order_id, p.id, p.payment_key, p.amount, "
			+ "p.created_at <= clock_timestamp() - interval '40 minutes' AS aged, p.raw_response ->> 'status' AS recorded "
			+ "FROM returns t JOIN orders o ON o.id = t.order_id LEFT JOIN payments p ON p.return_id = t.id AND p.kind = 'exchange_diff' "
			+ "AND p.status = 'pending' WHERE t.id = ? AND o.order_no = ? AND t.kind = 'exchange'";

	// 직접 받음: 잠근 주문의 교환 — 반품 id·다른 주문의 교환 id 는 없는 것과 같은 404
	private static final String EXCHANGE = "SELECT status, price_difference FROM returns WHERE id = ? AND order_id = ? AND kind = 'exchange'";

	private static final String UNSETTLED = "SELECT EXISTS (SELECT 1 FROM payments WHERE return_id = ? AND kind = 'exchange_diff' "
			+ "AND status IN ('pending', 'approved'))";

	/** order_id 는 교환 id(토스 orderId), amount 는 차액. */
	record ExchangePaymentStart(UUID orderId, String orderName, long amount, String clientKey, String successUrl, String failUrl) {
	}

	/** 받을 칸 셋뿐이다. 결제 키·금액은 함께 있거나 함께 없다(없으면 「다시 확인」 — 저장된 키로 조회). 금액은 정수 글자다. */
	record ExchangeConfirmInput(String returnId, @Schema(nullable = true) String paymentKey, @Schema(nullable = true) String amount) {

		/** 결제 키는 앞 네 글자까지. */
		@Override
		public String toString() {
			return "ExchangeConfirmInput[returnId=" + returnId + ", paymentKey=" + PaymentGateway.head(paymentKey) + "…, amount=" + amount + "]";
		}
	}

	/** status 는 늘 approved(차액 결제 상태 — 주문은 이미 발송·도착일 수 있다). */
	record ExchangeConfirmResult(String orderNo, String status, long amount) {
	}

	/** 트랜잭션 1 의 결과 — 이미 승인됨, 한도 초과, 조회만(살아 있는 결제), 새 선점. */
	private sealed interface Claim {
	}

	private record Finished(String orderNo, long amount) implements Claim {
	}

	private record Limited(long retryAfter) implements Claim {
	}

	private record LookupOnly(UUID payment, UUID order, String orderNo, String paymentKey, long amount) implements Claim {
	}

	private record Call(UUID payment, UUID order, String orderNo, long amount) implements Claim {
	}

	private record Locked(UUID id, String status, String orderNo, String exchangeStatus, long diff) {
	}

	private record Live(UUID id, String paymentKey) {
	}

	final RateLimiter limiter = new RateLimiter(Clock.systemUTC(), Duration.ofMinutes(1), 10_000);

	private final JdbcClient jdbc;

	private final JsonMapper json;

	private final TransactionTemplate tx;

	private final PaymentSettings settings;

	private final MailLinks links;

	private final RateLimitProperties limits;

	private final OperationLog operationLog;

	private final Reauth reauth;

	ExchangePayController(JdbcClient jdbc, JsonMapper json, TransactionTemplate tx, PaymentSettings settings, MailLinks links,
			RateLimitProperties limits, OperationLog operationLog, Reauth reauth) {
		this.jdbc = jdbc;
		this.json = json;
		this.tx = tx;
		this.settings = settings;
		this.links = links;
		this.limits = limits;
		this.operationLog = operationLog;
		this.reauth = reauth;
	}

	@PublicApi
	@GetMapping("/api/shop/orders/{orderNo}/exchanges/{returnId}/payment")
	@ApiResponse(responseCode = "200", description = "결제창에 넘길 값. order_id 는 교환 id, 금액은 교환 차액, 주소는 설정 site-url 로 서버가 만든다. 세션을 만들지 않는다")
	@ApiResponse(responseCode = "404", description = "교환이 없음(남의 주문·grant 없는 비회원 주문·다른 주문의 교환·반품 id·없는 번호·꼴이 아닌 번호가 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "결제할 차액이 없음(주문이 차액결제대기가 아님·교환이 수거 상태가 아님·차액이 양수가 아님)·결제를 확인하고 있음(결과를 모르는 차액 결제가 있음)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "503", description = "결제를 받지 않음(결제 설정이 사용 안 함·키 없음·열 수 없음)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ExchangePaymentStart start(@PathVariable String orderNo, @PathVariable UUID returnId, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		PaymentSettings.Active active = settings.active().orElseThrow(() -> new Refused(HttpStatus.SERVICE_UNAVAILABLE, PaymentSettings.OFF));
		if (!PaymentController.ORDER_NO.matcher(orderNo).matches()) {
			throw new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND);
		}
		record Prepared(String status, String exchangeStatus, long diff, boolean busy, String name) {
		}
		Prepared p = jdbc.sql(PREPARE)
			.params(orderNo, returnId, PaymentController.me(actor), PaymentController.grant(request))
			.query((rs, n) -> new Prepared(rs.getString("status"), rs.getString("exchange_status"), rs.getLong("price_difference"),
					rs.getBoolean("busy"), rs.getString("name")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND));
		if (!payable(p.status(), p.exchangeStatus(), p.diff())) {
			throw new Refused(HttpStatus.CONFLICT, NOTHING_TO_PAY);
		}
		if (p.busy()) {
			throw new Refused(HttpStatus.CONFLICT, PaymentController.BUSY);
		}
		return new ExchangePaymentStart(returnId, PaymentController.orderName(p.name() + " 교환 차액", 1), p.diff(), active.clientKey(),
				links.link("/exchange/success", null).toString(), links.link("/exchange/fail", null).toString());
	}

	/** 낼 차액이 있는 교환: 주문 차액결제대기·교환 수거·차액 양수. */
	private static boolean payable(String orderStatus, String exchangeStatus, long diff) {
		return OrderStatus.EXCHANGE_PAYMENT_PENDING.code().equals(orderStatus) && "collected".equals(exchangeStatus) && diff > 0;
	}

	@PublicApi
	@PostMapping("/api/shop/exchange-payments/confirm")
	@ApiResponse(responseCode = "200", description = "차액 결제 승인(status 는 늘 approved — 승인 뒤 같은 요청은 주문이 발송·도착이어도 쓰지 않고 200)", content = @Content(schema = @Schema(implementation = ExchangeConfirmResult.class)))
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "교환이 없음(남의 주문·grant 없는 비회원 주문·반품 id·없는 id·꼴이 아닌 id 가 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "결제할 차액이 없음·다른 결제를 확인하고 있음·확인할 결제가 없음·이미 쓴 결제 정보", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "칸 오류(errors.payment_key·errors.amount — 함께 있거나 함께 없다), 또는 detail 문구: 결제 정보가 주문과 맞지 않음(금액)·결제가 승인되지 않음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "이 교환의 승인 요청이 너무 많음(교환마다 분당). Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "500", description = "결제는 완료되었으나 기록하지 못함(차액 결제는 결과 불명으로 남는다)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "502", description = "결제 결과를 확인하지 못함·입금 대기(차액 결제는 결과 불명으로 남고 「다시 확인」으로 다시 조회한다)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "503", description = "결제를 받지 않음(결제 설정)·결제 키를 PG 가 거부함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> confirm(@RequestBody ExchangeConfirmInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		PaymentSettings.Active active = settings.active().orElseThrow(() -> new Refused(HttpStatus.SERVICE_UNAVAILABLE, PaymentSettings.OFF));
		String paymentKey = in.paymentKey();
		Map<String, String> errors = new HashMap<>();
		if ((paymentKey == null) != (in.amount() == null)) {
			errors.put(paymentKey == null ? "payment_key" : "amount", "필수입니다");
		}
		if (paymentKey != null && !PaymentController.PAYMENT_KEY.matcher(paymentKey).matches()) {
			errors.put("payment_key", "결제 정보가 올바르지 않습니다");
		}
		if (in.amount() != null && !PaymentController.AMOUNT.matcher(in.amount()).matches()) {
			errors.put("amount", "금액이 올바르지 않습니다");
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		if (in.returnId() == null || !Refunds.KEY.matcher(in.returnId()).matches()) {
			throw new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND);
		}
		UUID returnId = UUID.fromString(in.returnId());
		Long amount = in.amount() == null ? null : Long.valueOf(in.amount());
		UUID me = PaymentController.me(actor);
		UUID[] grant = PaymentController.grant(request);
		Claim claim;
		try {
			claim = tx.execute(status -> claim(status, returnId, me, grant, paymentKey, amount));
		}
		catch (DataAccessException | TransactionException e) {
			PSQLException x = e.getMostSpecificCause() instanceof PSQLException p ? p : null;
			// 실패로 내린 결제의 키를 다시 보냈다 — 그 키는 다시 선점되지 않는다
			if (x != null && "23505".equals(x.getSQLState()) && x.getServerErrorMessage() != null
					&& "payments_pg_key_key".equals(x.getServerErrorMessage().getConstraint())) {
				throw new Refused(HttpStatus.CONFLICT, PaymentController.USED_KEY);
			}
			// 위반 메시지(Key (…)=(…))에 결제 키가 든다 — SQLState·제약 이름만 남긴다
			log.error("차액 결제를 시작하지 못했습니다: SQLState={} 제약={}", x == null ? null : x.getSQLState(),
					x == null || x.getServerErrorMessage() == null ? null : x.getServerErrorMessage().getConstraint());
			throw new IllegalStateException("차액 결제를 시작하지 못했습니다");
		}
		PaymentGateway gateway = active.gateway();
		// PG 의 주문번호 자리에는 교환 id 를 넘긴다(PX-13). 판정의 글자 비교도 그 값이다
		String pgOrderId = returnId.toString();
		return switch (claim) {
			case Finished f -> ResponseEntity.ok(new ExchangeConfirmResult(f.orderNo(), "approved", f.amount()));
			case Limited l -> ApiErrors.tooMany(l.retryAfter());
			// 같은 키·키 없음 — 승인이 아니라 저장된 키로 조회 한 번
			case LookupOnly l -> record(PaymentController.afterLookup(gateway.lookup(l.paymentKey()), l.paymentKey(), pgOrderId, l.amount()),
					l.payment(), l.order(), returnId, l.orderNo(), l.amount(), l.paymentKey());
			// 트랜잭션·DB 연결 밖. 멱등키는 결제 행 id 다. 다시 부르지 않는다
			case Call c -> record(PaymentController.afterConfirm(gateway.confirm(paymentKey, pgOrderId, c.amount(), c.payment().toString()),
					() -> gateway.lookup(paymentKey), paymentKey, pgOrderId, c.amount()), c.payment(), c.order(), returnId, c.orderNo(), c.amount(),
					paymentKey);
		};
	}

	/** 트랜잭션 1(2.4): 잠금 → 승인된 차액 결제 → 상태 → 금액 → 한도 → 살아 있는 결제 → 선점. 거절은 던져 되돌린다. */
	private Claim claim(TransactionStatus status, UUID returnId, UUID me, UUID[] grant, String paymentKey, Long amount) {
		Locked o = jdbc.sql(LOCK)
			.params(returnId, me, grant)
			.query((rs, n) -> new Locked(rs.getObject("id", UUID.class), rs.getString("status"), rs.getString("order_no"),
					rs.getString("exchange_status"), rs.getLong("price_difference")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND));
		// 주문 상태보다 먼저 — 승인 뒤 주문이 발송·도착으로 가도 새로고침·응답 유실은 200(Review Focus 1)
		Long paid = approved(returnId);
		if (paid != null) {
			return new Finished(o.orderNo(), paid);
		}
		if (!payable(o.status(), o.exchangeStatus(), o.diff())) {
			throw new Refused(HttpStatus.CONFLICT, NOTHING_TO_PAY);
		}
		// 차이를 말하지 않는다. PG 호출 0회·결제 행 없음
		if (amount != null && amount != o.diff()) {
			log.warn("차액 결제 금액 불일치: 교환 {} 요청 {} 차액 {}", returnId, amount, o.diff());
			throw new Refused(HttpStatus.UNPROCESSABLE_ENTITY, PaymentController.MISMATCH);
		}
		// 주인 술어·상태·금액을 지난 뒤. 키 없는 확인도 센다(바깥 호출이 하나다)
		RateLimiter.Decision d = limiter.hit("pay|" + returnId, limits.paymentOrder());
		if (!d.allowed()) {
			status.setRollbackOnly();
			return new Limited(d.retryAfterSeconds());
		}
		Live live = live(returnId);
		if (live != null) {
			return sameOrNone(live, paymentKey, o);
		}
		if (paymentKey == null) {
			throw new Refused(HttpStatus.CONFLICT, PaymentController.NO_PAYMENT);
		}
		UUID id = jdbc.sql(CLAIM).params(paymentKey, returnId).query(UUID.class).optional().orElse(null);
		if (id != null) {
			return new Call(id, o.id(), o.orderNo(), o.diff());
		}
		// 주문 행 잠금이 있어 닿지 않는 겹이다 — 닿으면 살아 있는 결제를 다시 읽어 같은 판정
		Live again = live(returnId);
		if (again == null) {
			throw new Refused(HttpStatus.CONFLICT, NOTHING_TO_PAY);
		}
		return sameOrNone(again, paymentKey, o);
	}

	private Long approved(UUID returnId) {
		return jdbc.sql(APPROVED).param(returnId).query(Long.class).optional().orElse(null);
	}

	private Live live(UUID returnId) {
		return jdbc.sql(LIVE).param(returnId).query((rs, n) -> new Live(rs.getObject("id", UUID.class), rs.getString("payment_key")))
			.optional().orElse(null);
	}

	private static Claim sameOrNone(Live live, String paymentKey, Locked o) {
		if (paymentKey == null || paymentKey.equals(live.paymentKey())) {
			return new LookupOnly(live.id(), o.id(), o.orderNo(), live.paymentKey(), o.diff());
		}
		throw new Refused(HttpStatus.CONFLICT, PaymentController.OTHER);
	}

	/**
	 * 트랜잭션 2: 주문 행 잠금 → 이 교환의 승인된 차액 결제가 있으면 쓰지 않고 그 결과 → 결제 비교-교환 → 승인이면 교환발송으로. 승인의 0행·거짓·DB
	 * 오류와 다른 판정의 DB 오류는 되돌리고 트랜잭션 3(원문만) 뒤 500 이다. 입금 대기·불일치·불명은 pending·502(PX-12).
	 */
	private ResponseEntity<?> record(Verdict v, UUID payment, UUID order, UUID returnId, String orderNo, long amount, String paymentKey) {
		String raw = v.payment() != null ? PaymentController.mask(json, v.payment().raw())
				: v.code() != null ? json.writeValueAsString(Map.of("code", v.code())) : null;
		String secret = v.kind() == Kind.PAID ? v.payment().secret() : null;
		String to = switch (v.kind()) {
			case PAID -> "approved";
			case FAILED, BAD_KEY -> "failed";
			default -> "pending";
		};
		Boolean done;
		try {
			done = tx.execute(status -> {
				jdbc.sql(LOCK_STATUS).param(order).query(String.class).single();
				// 다른 요청이 먼저 승인했다 — 쓰지 않고 그 결과
				if (approved(returnId) != null) {
					return true;
				}
				int rows = jdbc.sql(PaymentController.FINISH).params(to, raw, secret, to, payment).update();
				if (rows == 1 && (v.kind() != Kind.PAID
						|| OrderStatus.move(jdbc, order, OrderStatus.EXCHANGE_PAYMENT_PENDING, OrderStatus.EXCHANGE_SHIPPED))) {
					return false;
				}
				status.setRollbackOnly();
				// 돈이 움직이지 않은 판정은 다른 요청이 결제를 먼저 닫은 것이다 — 그 판정의 응답
				return v.kind() != Kind.PAID && rows == 0 ? false : null;
			});
		}
		catch (DataAccessException | TransactionException e) {
			return failed(e, raw, payment, returnId);
		}
		if (done == null) {
			return failed(null, raw, payment, returnId);
		}
		if (done || v.kind() == Kind.PAID) {
			return ResponseEntity.ok(new ExchangeConfirmResult(orderNo, "approved", amount));
		}
		String head = PaymentGateway.head(paymentKey);
		switch (v.kind()) {
			case FAILED -> throw new Refused(HttpStatus.UNPROCESSABLE_ENTITY, PaymentController.DECLINED);
			case BAD_KEY -> {
				log.error("결제 키 거부: 코드 {} 결제 키 {}… 교환 {}", v.code(), head, returnId);
				throw new Refused(HttpStatus.SERVICE_UNAVAILABLE, PaymentController.BAD_KEY);
			}
			case MISMATCH -> log.error("차액 승인 응답이 교환과 다름: 교환 {} 차액 {} 응답 금액 {} 결제 키 {}…", returnId, amount,
					v.payment().totalAmount(), head);
			default -> log.warn("차액 결제 결과 불명: 교환 {} 판정 {} 상태 {} 사유 {} 결제 키 {}…", returnId, v.kind(),
					v.payment() == null ? "-" : v.payment().state(), v.code() == null ? "-" : v.code(), head);
		}
		// 불일치·불명·입금 대기 — 결제는 pending 으로 남고 「다시 확인」이 닫는다
		throw new Refused(HttpStatus.BAD_GATEWAY, PaymentController.UNKNOWN);
	}

	/** 트랜잭션 3 — 원문만 pending 행에 남기고 ERROR 한 줄(교환 id·SQLState) 뒤 500. 차액 결제는 pending 이라 「다시 확인」이 닫는다. */
	private ResponseEntity<?> failed(NestedRuntimeException e, String raw, UUID payment, UUID returnId) {
		String state = e != null && e.getMostSpecificCause() instanceof PSQLException x ? x.getSQLState() : "-";
		try {
			jdbc.sql(RAW_ONLY).params(raw, payment).update();
		}
		catch (DataAccessException again) {
			state = state + "/" + (again.getMostSpecificCause() instanceof PSQLException x ? x.getSQLState() : "-");
		}
		log.error("차액 결제 결과를 기록하지 못했습니다: 교환 {} SQLState={}", returnId, state);
		throw new Refused(HttpStatus.INTERNAL_SERVER_ERROR, PaymentController.RECORD);
	}

	@AdminPermission(Permission.ORDER_RETURN)
	@PostMapping("/api/admin/shop/orders/{orderNo}/exchanges/{returnId}/payment/recheck")
	@ApiResponse(responseCode = "200", description = "결과를 모르는 차액 결제를 PG 조회 한 번으로 닫았다(paid 면 교환발송, failed 면 손님이 다시 낼 수 있다). 「없음」은 PG 가 답한 적 없는(원문에 상태 없음) 40분 넘은 결제만 failed. 재인증 없음(결과는 PG 가 정한다). 같은 트랜잭션에 작업 로그", content = @Content(schema = @Schema(implementation = ResolveResult.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "order.return 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 주문·없는 교환·다른 주문의 교환·반품 id", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "반영할 것이 없음(결과를 모르는 차액 결제가 없음·다른 경로가 먼저 닫음)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "500", description = "기록하지 못함(되돌렸다)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "502", description = "결제사 조회에 실패함·정하지 못함(입금 대기·금액 다름·조건 밖의 없음 — 쓰지 않았다)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "503", description = "결제를 받지 않음(결제 설정)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResolveResult recheck(@PathVariable String orderNo, @PathVariable UUID returnId, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		record Pending(UUID order, UUID id, String paymentKey, long amount, boolean aged, String recorded) {
		}
		Pending p = jdbc.sql(RECHECK)
			.params(returnId, orderNo)
			.query((rs, n) -> new Pending(rs.getObject("order_id", UUID.class), rs.getObject("id", UUID.class), rs.getString("payment_key"),
					rs.getLong("amount"), rs.getBoolean("aged"), rs.getString("recorded")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND));
		if (p.id() == null) {
			throw new Refused(HttpStatus.CONFLICT, ReconcileController.NOTHING);
		}
		PaymentSettings.Active active = settings.active().orElseThrow(() -> new Refused(HttpStatus.SERVICE_UNAVAILABLE, PaymentSettings.OFF));
		// 트랜잭션·DB 연결 밖. PG 의 주문번호 자리는 교환 id 다(PX-13)
		Outcome lookup = active.gateway().lookup(p.paymentKey());
		Verdict found = PaymentController.afterLookup(lookup, p.paymentKey(), returnId.toString(), p.amount());
		// 「없음」은 PG 가 한 번도 답하지 않은 40분 넘은 결제만 실패로 — 원문에 상태가 있으면 돈이 움직였을 수 있다(3-E R-18·I-1)
		Verdict judged = found.kind() == Kind.UNKNOWN && lookup instanceof Outcome.NotFound && p.aged() && p.recorded() == null
				? new Verdict(Kind.FAILED, null, "NOT_FOUND") : found;
		// PG 에서 전액 취소된 결제도 실패다(3-E resolve 꼴) — 돈은 손님에게 돌아갔고, 안 닫으면 직접 받음도 막혀 주문이 남는다
		Verdict v = judged.kind() == Kind.UNKNOWN && lookup instanceof Outcome.Done d && returnId.toString().equals(d.payment().orderNo())
				&& d.payment().state() == PgState.CANCELLED ? new Verdict(Kind.FAILED, d.payment(), null) : judged;
		if (v.kind() != Kind.PAID && v.kind() != Kind.FAILED) {
			log.warn("차액 결제 다시 확인 — 정하지 못함: 교환 {} 판정 {} 결제 키 {}…", returnId, v.kind(), PaymentGateway.head(p.paymentKey()));
			throw new Refused(HttpStatus.BAD_GATEWAY, ReconcileController.LOOKUP_FAILED);
		}
		String result = v.kind() == Kind.PAID ? "paid" : "failed";
		String to = v.kind() == Kind.PAID ? "approved" : "failed";
		String raw = PaymentLedger.raw(json, v);
		String secret = v.kind() == Kind.PAID ? v.payment().secret() : null;
		String ip = ClientIp.of(request);
		Boolean wrote;
		try {
			// 트랜잭션 2 꼴: 주문 행 잠금 → 결제 비교-교환 → 승인이면 교환발송으로 → 기록. 0행·전이 거짓이면 되돌린다
			wrote = tx.execute(status -> {
				jdbc.sql(LOCK_STATUS).param(p.order()).query(String.class).single();
				if (jdbc.sql(PaymentController.FINISH).params(to, raw, secret, to, p.id()).update() == 1 && (v.kind() == Kind.FAILED
						|| OrderStatus.move(jdbc, p.order(), OrderStatus.EXCHANGE_PAYMENT_PENDING, OrderStatus.EXCHANGE_SHIPPED))) {
					operationLog.recordInTx(actor, OperationLog.Action.ORDER_RETURN, orderNo,
							"차액 결제 다시 확인 → " + result + " · " + ReturnController.id8(returnId), ip);
					return true;
				}
				status.setRollbackOnly();
				return false;
			});
		}
		catch (DataAccessException | TransactionException e) {
			log.error("차액 결제 다시 확인을 적지 못했습니다: 교환 {} SQLState={}", returnId,
					e.getMostSpecificCause() instanceof PSQLException x ? x.getSQLState() : "-");
			throw new IllegalStateException("차액 결제 결과를 반영하지 못했습니다");
		}
		if (!Boolean.TRUE.equals(wrote)) {
			throw new Refused(HttpStatus.CONFLICT, ReconcileController.NOTHING);
		}
		return new ResolveResult(result);
	}

	@AdminPermission(Permission.ORDER_RETURN)
	@PostMapping("/api/admin/shop/orders/{orderNo}/exchanges/{returnId}/paid-directly")
	@ApiResponse(responseCode = "204", description = "차액을 PG 밖에서 받았다고 적었다(주문은 교환발송, 교환 행은 수거 그대로). 같은 트랜잭션에 작업 로그(금액·사유)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "order.return 권한 없음·order.refund 권한 없음(차액 확인 권한이 없습니다)·재인증 필요(type urn:ondolithj:problem:reauth-required)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 주문·없는 교환·다른 주문의 교환·반품 id", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "교환 상태가 이미 바뀜(주문이 차액결제대기가 아님·교환이 수거 상태가 아님)·차액 결제 결과를 먼저 확인해야 함(결과를 모르거나 승인된 차액 결제가 있음)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "칸 오류 errors.reason(앞뒤 공백을 뗀 뒤 1~500자)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> paidDirectly(@PathVariable String orderNo, @PathVariable UUID returnId, @RequestBody RejectInput in,
			@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		return shipUnpaid("차액 직접 받음", orderNo, returnId, in, actor, request);
	}

	/** 손님이 차액을 끝내 안 낼 때의 출구(최종 검토 I-1) — 받지 않은 돈을 받았다고 적지 않고 면제로 남긴다. 문은 직접 받음과 같다. */
	@AdminPermission(Permission.ORDER_RETURN)
	@PostMapping("/api/admin/shop/orders/{orderNo}/exchanges/{returnId}/waive-difference")
	@ApiResponse(responseCode = "204", description = "차액을 면제했다(주문은 교환발송, 교환 행은 수거 그대로). 같은 트랜잭션에 작업 로그(금액·사유)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "order.return 권한 없음·order.refund 권한 없음(차액 확인 권한이 없습니다)·재인증 필요(type urn:ondolithj:problem:reauth-required)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 주문·없는 교환·다른 주문의 교환·반품 id", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "교환 상태가 이미 바뀜·차액 결제 결과를 먼저 확인해야 함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "칸 오류 errors.reason(앞뒤 공백을 뗀 뒤 1~500자)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> waive(@PathVariable String orderNo, @PathVariable UUID returnId, @RequestBody RejectInput in,
			@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		return shipUnpaid("차액 면제", orderNo, returnId, in, actor, request);
	}

	/** PG 로 받지 않은 차액의 교환을 발송으로 넘긴다. label 은 작업 로그에 남는 까닭(받음·면제)이다. */
	private ResponseEntity<Void> shipUnpaid(String label, String orderNo, UUID returnId, RejectInput in, Actor actor,
			HttpServletRequest request) {
		// 돈을 받았다고(또는 안 받겠다고) 적는 일이라 3-G 「직접 돌려줌」과 같은 권한·재인증(PX-19, I-4)
		if (!actor.covers(Set.of(Permission.ORDER_REFUND))) {
			throw new Refused(HttpStatus.FORBIDDEN, NO_DIRECT);
		}
		reauth.require(request);
		String why = Refunds.closing(in.reason());
		String ip = ClientIp.of(request);
		record Exchange(String status, long diff) {
		}
		try {
			tx.executeWithoutResult(s -> {
				var o = ReturnController.lock(jdbc, orderNo, null);
				Exchange x = jdbc.sql(EXCHANGE)
					.params(returnId, o.id())
					.query((rs, n) -> new Exchange(rs.getString("status"), rs.getLong("price_difference")))
					.optional()
					.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND));
				// 같은 주문의 거부·도착한 교환 id 로는 닫지 못한다 — 살아 있는 교환의 차액 결제 검사를 건너뛴다(승인 잠금과 같은 조건)
				if (!payable(o.status(), x.status(), x.diff())) {
					throw new Refused(HttpStatus.CONFLICT, ExchangeController.CHANGED);
				}
				// 결과를 모르는 차액 결제가 있으면 손님 돈이 기록 없이 남는다
				if (jdbc.sql(UNSETTLED).param(returnId).query(Boolean.class).single()) {
					throw new Refused(HttpStatus.CONFLICT, CHECK_FIRST);
				}
				ReturnController.move(jdbc, o.id(), OrderStatus.EXCHANGE_PAYMENT_PENDING, OrderStatus.EXCHANGE_SHIPPED);
				operationLog.recordInTx(actor, OperationLog.Action.ORDER_RETURN, orderNo,
						label + " " + x.diff() + " · " + why + " · " + ReturnController.id8(returnId), ip);
			});
		}
		catch (DataAccessException e) {
			// 위반 메시지에 사유 글자가 든다 — SQLState 만 남긴다
			log.error("{} 기록 실패: 교환 {} SQLState={}", label, returnId,
					e.getMostSpecificCause() instanceof PSQLException x ? x.getSQLState() : "-");
			throw new IllegalStateException(label + " 기록 실패");
		}
		return ResponseEntity.noContent().build();
	}
}
