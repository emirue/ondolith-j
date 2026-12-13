package dev.ondolithj.commerce.payment;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.commerce.order.OrderStatus;
import dev.ondolithj.commerce.payment.PaymentGateway.Outcome;
import dev.ondolithj.commerce.payment.PaymentGateway.PgPayment;
import dev.ondolithj.commerce.payment.PaymentGateway.PgState;
import dev.ondolithj.mail.MailLinks;
import dev.ondolithj.shared.ApiErrors;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.Refused;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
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
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

/**
 * 결제 준비(P-407, 3-D 스펙 2.1)·승인(P-408, 2.2)과 저장 전 원문 가림(PD-20). 금액은 서버 값(orders.total_amount)이고 콜백 금액은 대조에만 쓴다.
 * 승인은 주문 행 잠금 → 상태 → 금액 → 주문별 한도 → 살아 있는 결제(창보다 먼저) → 창 → 선점을 한 트랜잭션에서 커밋한 뒤, 트랜잭션·DB 연결
 * 밖에서 PG 를 부른다. 승인 API 는 다시 부르지 않는다 — 모르면 조회 한 번이다. 결제 준비·승인은 세션을 만들지 않는다(grant 는 읽기만).
 */
@RestController
class PaymentController {

	private static final Logger log = LoggerFactory.getLogger(PaymentController.class);

	private static final String PROBLEM = "application/problem+json";

	static final String MASKED = "[가림]";

	static final String UNPARSED = "{\"masked\":\"파싱 실패로 원문을 버렸습니다\"}";

	/** CheckoutController.ORDER_GRANT 와 같은 글자(그쪽은 order 패키지의 package-private) — 비회원 주문 id 목록. */
	static final String ORDER_GRANT = "ondolithj.order_grant";

	static final String DONE = "이미 처리된 주문입니다";

	static final String LATE = "결제 시간이 지났습니다. 장바구니에서 다시 주문해 주세요";

	static final String BUSY = "결제를 확인하고 있습니다";

	static final String OTHER = "다른 결제를 확인하고 있습니다";

	static final String NO_PAYMENT = "확인할 결제가 없습니다. 결제를 다시 진행해 주세요";

	static final String USED_KEY = "이미 쓴 결제 정보입니다. 다시 결제해 주세요";

	static final String MISMATCH = "결제 정보가 주문과 맞지 않습니다";

	static final String DECLINED = "결제가 승인되지 않았습니다. 다른 카드로 다시 시도해 주세요";

	static final String UNKNOWN = "결제 결과를 확인하지 못했습니다. 잠시 뒤 「다시 확인」을 누르세요";

	static final String BAD_KEY = "지금은 결제를 처리할 수 없습니다. 잠시 뒤 다시 시도해 주세요";

	/** 원문 19 #6 — 손님이 문의할 근거라 응답에 실린다(500 이어도 Refused). */
	static final String RECORD = "결제는 완료되었으나 처리 중 오류가 발생했습니다. 고객센터로 문의해 주세요";

	/** ApiErrors 의 경로 형식 불량 404 와 같은 글자 — 남의 주문·없는 주문·꼴이 아닌 번호가 같은 몸이다. */
	static final String NOT_FOUND = "찾을 수 없습니다";

	static final Pattern ORDER_NO = Pattern.compile("^[0-9]{8}-[34679ACDEFGHJKMNPQRTUVWXY]{10}$");

	/** 1~200자 [!-~] 이고 / ? # % 역슬래시가 없다(경로 한 조각으로 보낸다). */
	static final Pattern PAYMENT_KEY = Pattern.compile("^[!-~&&[^/?#%\\\\]]{1,200}$");

	static final Pattern AMOUNT = Pattern.compile("^(0|[1-9][0-9]{0,9})$");

	static final int ORDER_NAME_MAX = 100;

	/** 값을 통째로 가리는 키 이름(소문자 비교). */
	private static final Set<String> CARD_KEYS = Set.of("cardnumber", "number", "pan", "cvc", "cvv", "expirydate", "expyear",
			"expmonth", "secret", "accountnumber", "customername");

	/** 앞뒤가 숫자가 아닌 숫자 13~19자(14절 M-4 — 주문번호·16진 키의 숫자 줄을 건드리지 않게 좁혔다). */
	private static final Pattern DIGITS = Pattern.compile("(?<![0-9])[0-9]{13,19}(?![0-9])");

	// 2.1 2 — 읽기 하나(잠금 없음). 첫 품목 이름·품목 수는 부질의다
	private static final String PREPARE = "SELECT o.id, o.status, o.total_amount, "
			+ "o.created_at > clock_timestamp() - interval '10 minutes' AS open, "
			+ "EXISTS (SELECT 1 FROM payments p WHERE p.order_id = o.id AND p.kind = 'order' AND p.status = 'pending') AS busy, "
			+ "(SELECT i.product_name FROM order_items i WHERE i.order_id = o.id ORDER BY i.created_at, i.id LIMIT 1) AS first_name, "
			+ "(SELECT count(*) FROM order_items i WHERE i.order_id = o.id) AS items "
			+ "FROM orders o WHERE o.order_no = ? AND (o.user_id = ? OR (o.user_id IS NULL AND o.id = ANY(?::uuid[])))";

	// 2.2 1 — 주인 술어로만 찾고 그 행을 잠근다(승인·만료·다른 승인이 여기서 줄을 선다)
	private static final String LOCK_ORDER = "SELECT o.id, o.status, o.total_amount, o.order_no FROM orders o WHERE o.order_no = ? "
			+ "AND (o.user_id = ? OR (o.user_id IS NULL AND o.id = ANY(?::uuid[]))) FOR NO KEY UPDATE";

	private static final String LIVE = "SELECT id, payment_key FROM payments WHERE order_id = ? AND kind = 'order' AND status = 'pending'";

	// 2.2 6 — 잠금 뒤 별도 문장. 잠금 문장 안의 clock_timestamp() 는 기다리기 전 시각일 수 있다(14절 M-2). 만료의 <= 와 짝이다
	private static final String OPEN = "SELECT created_at > clock_timestamp() - interval '10 minutes' FROM orders WHERE id = ?";

	// 2.2 7 — 금액은 주문 행에서 옮긴다(Java 값이 아니다). 살아 있는 결제가 있으면 0행(색인 payments_order_live_key)
	private static final String CLAIM = "INSERT INTO payments (order_id, kind, status, pg, payment_key, amount) "
			+ "SELECT o.id, 'order', 'pending', 'toss', ?, o.total_amount FROM orders o WHERE o.id = ? "
			+ "ON CONFLICT (order_id) WHERE kind = 'order' AND status <> 'failed' DO NOTHING RETURNING id";

	private static final String LOCK_STATUS = "SELECT status FROM orders WHERE id = ? FOR NO KEY UPDATE";

	// 2.2 9 — 비교-교환. 원문·secret 은 새 값이 없으면 그대로 둔다(앞서 남긴 원문을 지우지 않는다)
	static final String FINISH = "UPDATE payments SET status = ?, raw_response = coalesce(?::jsonb, raw_response), "
			+ "secret = coalesce(?, secret), approved_at = CASE WHEN ? = 'approved' THEN now() END, updated_at = now() "
			+ "WHERE id = ? AND status = 'pending'";

	// 트랜잭션 3 — 기록이 실패하면 원문만 pending 행에 남긴다(3-E 대사가 띄운다)
	private static final String RAW_ONLY = "UPDATE payments SET raw_response = coalesce(?::jsonb, raw_response), updated_at = now() "
			+ "WHERE id = ? AND status = 'pending'";

	record PaymentStart(String orderNo, String orderName, long amount, String clientKey, String successUrl, String failUrl) {
	}

	/** 받을 칸 셋뿐이다. 결제 키·금액은 함께 있거나 함께 없다(없으면 「다시 확인」 — 저장된 키로 조회). 금액은 정수 글자다. */
	record ConfirmInput(String orderNo, @Schema(nullable = true) String paymentKey, @Schema(nullable = true) String amount) {

		/** 결제 키는 앞 네 글자까지(5절). */
		@Override
		public String toString() {
			return "ConfirmInput[orderNo=" + orderNo + ", paymentKey=" + PaymentGateway.head(paymentKey) + "…, amount=" + amount + "]";
		}
	}

	/** status 는 paid·awaiting_deposit. PG 원문·결제 키·카드 값을 싣지 않는다. */
	record ConfirmResult(String orderNo, String status, long totalAmount) {
	}

	enum Kind {
		PAID, WAITING, FAILED, BAD_KEY, MISMATCH, UNKNOWN
	}

	/** 판정. payment 는 저장할 원문이 있는 PG 결과(없으면 null), code 는 200 이 아닌 응답의 코드·사유. */
	record Verdict(Kind kind, PgPayment payment, String code) {
	}

	/** 트랜잭션 1 의 결과 — 이미 끝난 주문, 한도 초과, 조회만(살아 있는 결제), 새 선점. */
	private sealed interface Claim {
	}

	private record Finished(String status, long total) implements Claim {
	}

	private record Limited(long retryAfter) implements Claim {
	}

	private record LookupOnly(UUID payment, UUID order, String paymentKey, long total) implements Claim {
	}

	private record Call(UUID payment, UUID order, long total) implements Claim {
	}

	private record Locked(UUID id, String status, long total) {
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

	PaymentController(JdbcClient jdbc, JsonMapper json, TransactionTemplate tx, PaymentSettings settings, MailLinks links,
			RateLimitProperties limits) {
		this.jdbc = jdbc;
		this.json = json;
		this.tx = tx;
		this.settings = settings;
		this.links = links;
		this.limits = limits;
	}

	@PublicApi
	@GetMapping("/api/shop/orders/{orderNo}/payment")
	@ApiResponse(responseCode = "200", description = "결제창에 넘길 값. 금액은 주문 합계, 주소는 설정 site-url 로 서버가 만든다. 세션을 만들지 않는다")
	@ApiResponse(responseCode = "404", description = "주문이 없음(남의 주문·grant 없는 비회원 주문·없는 번호·꼴이 아닌 번호가 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "이미 처리된 주문·결제를 확인하고 있음(결과를 모르는 결제가 있음)·결제 시간(10분)이 지남", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "503", description = "결제를 받지 않음(결제 설정이 사용 안 함·키 없음·열 수 없음)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	PaymentStart start(@PathVariable String orderNo, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		PaymentSettings.Active active = settings.active().orElseThrow(() -> new Refused(HttpStatus.SERVICE_UNAVAILABLE, PaymentSettings.OFF));
		if (!ORDER_NO.matcher(orderNo).matches()) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		record Prepared(String status, long total, boolean open, boolean busy, String firstName, long items) {
		}
		Prepared p = jdbc.sql(PREPARE)
			.params(orderNo, me(actor), grant(request))
			.query((rs, n) -> new Prepared(rs.getString("status"), rs.getLong("total_amount"), rs.getBoolean("open"), rs.getBoolean("busy"),
					rs.getString("first_name"), rs.getLong("items")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
		if (!OrderStatus.PAYMENT_PENDING.code().equals(p.status())) {
			throw new Refused(HttpStatus.CONFLICT, DONE);
		}
		// 결과를 모르는 결제가 있으면 10분이 지나도 「확인하고 있습니다」 — 승인의 차례와 같다(14절 I-1)
		if (p.busy()) {
			throw new Refused(HttpStatus.CONFLICT, BUSY);
		}
		if (!p.open()) {
			throw new Refused(HttpStatus.CONFLICT, LATE);
		}
		return new PaymentStart(orderNo, orderName(p.firstName(), p.items()), p.total(), active.clientKey(),
				links.link("/checkout/success", null).toString(), links.link("/checkout/fail", null).toString());
	}

	/** 첫 이름(+「 외 N건」)을 UTF-16 100자 이하로 — 100번째가 짝의 앞쪽이면 99자에서 자른다. */
	static String orderName(String first, long items) {
		String name = (first == null ? "" : first) + (items > 1 ? " 외 " + (items - 1) + "건" : "");
		if (name.length() <= ORDER_NAME_MAX) {
			return name;
		}
		return name.substring(0, Character.isHighSurrogate(name.charAt(ORDER_NAME_MAX - 1)) ? ORDER_NAME_MAX - 1 : ORDER_NAME_MAX);
	}

	@PublicApi
	@PostMapping("/api/shop/payments/confirm")
	@ApiResponse(responseCode = "200", description = "paid·awaiting_deposit(같은 결과의 두 번째 요청도 쓰지 않고 200)", content = @Content(schema = @Schema(implementation = ConfirmResult.class)))
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "주문이 없음(남의 주문·grant 없는 비회원 주문·없는 번호·꼴이 아닌 번호가 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "이미 처리된 주문·결제 시간이 지남·다른 결제를 확인하고 있음·확인할 결제가 없음·이미 쓴 결제 정보", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "칸 오류(errors.payment_key·errors.amount — 함께 있거나 함께 없다), 또는 detail 문구: 결제 정보가 주문과 맞지 않음(금액)·결제가 승인되지 않음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "이 주문의 승인 요청이 너무 많음(주문마다 분당). Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "500", description = "결제는 완료되었으나 기록하지 못함(결제는 결과 불명으로 남는다)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "502", description = "결제 결과를 확인하지 못함(결제는 결과 불명으로 남고 「다시 확인」으로 다시 조회한다)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "503", description = "결제를 받지 않음(결제 설정)·결제 키를 PG 가 거부함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> confirm(@RequestBody ConfirmInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		PaymentSettings.Active active = settings.active().orElseThrow(() -> new Refused(HttpStatus.SERVICE_UNAVAILABLE, PaymentSettings.OFF));
		String paymentKey = in.paymentKey();
		Map<String, String> errors = new HashMap<>();
		if ((paymentKey == null) != (in.amount() == null)) {
			errors.put(paymentKey == null ? "payment_key" : "amount", "필수입니다");
		}
		if (paymentKey != null && !PAYMENT_KEY.matcher(paymentKey).matches()) {
			errors.put("payment_key", "결제 정보가 올바르지 않습니다");
		}
		if (in.amount() != null && !AMOUNT.matcher(in.amount()).matches()) {
			errors.put("amount", "금액이 올바르지 않습니다");
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		String orderNo = in.orderNo();
		if (orderNo == null || !ORDER_NO.matcher(orderNo).matches()) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		Long amount = in.amount() == null ? null : Long.valueOf(in.amount());
		UUID me = me(actor);
		UUID[] grant = grant(request);
		Claim claim;
		try {
			claim = tx.execute(status -> claim(status, orderNo, me, grant, paymentKey, amount));
		}
		catch (DataAccessException | TransactionException e) {
			PSQLException x = e.getMostSpecificCause() instanceof PSQLException p ? p : null;
			// 실패로 내린 결제의 키를 다시 보냈다 — 그 키는 다시 선점되지 않는다(PD-15)
			if (x != null && "23505".equals(x.getSQLState()) && x.getServerErrorMessage() != null
					&& "payments_pg_key_key".equals(x.getServerErrorMessage().getConstraint())) {
				throw new Refused(HttpStatus.CONFLICT, USED_KEY);
			}
			// 위반 메시지(Key (…)=(…))에 결제 키가 든다 — SQLState·제약 이름만 남긴다
			log.error("결제를 시작하지 못했습니다: SQLState={} 제약={}", x == null ? null : x.getSQLState(),
					x == null || x.getServerErrorMessage() == null ? null : x.getServerErrorMessage().getConstraint());
			throw new IllegalStateException("결제를 시작하지 못했습니다");
		}
		PaymentGateway gateway = active.gateway();
		return switch (claim) {
			case Finished f -> ResponseEntity.ok(new ConfirmResult(orderNo, f.status(), f.total()));
			case Limited l -> ApiErrors.tooMany(l.retryAfter());
			// 같은 키·키 없음 — 승인이 아니라 저장된 키로 조회 한 번(새로고침·응답 유실·첫 요청의 결과 불명)
			case LookupOnly l -> record(afterLookup(gateway.lookup(l.paymentKey()), l.paymentKey(), orderNo, l.total()), l.payment(),
					l.order(), orderNo, l.total(), l.paymentKey());
			// 트랜잭션·DB 연결 밖. 멱등키는 결제 행 id 다. 다시 부르지 않는다(R-8)
			case Call c -> record(afterConfirm(gateway.confirm(paymentKey, orderNo, c.total(), c.payment().toString()),
					() -> gateway.lookup(paymentKey), paymentKey, orderNo, c.total()), c.payment(), c.order(), orderNo, c.total(), paymentKey);
		};
	}

	/** 트랜잭션 1(2.2 1~7). 거절은 던져 되돌린다. 한도 초과는 되돌리고 Limited. */
	private Claim claim(TransactionStatus status, String orderNo, UUID me, UUID[] grant,
			String paymentKey, Long amount) {
		Locked o = jdbc.sql(LOCK_ORDER)
			.params(orderNo, me, grant)
			.query((rs, n) -> new Locked(rs.getObject("id", UUID.class), rs.getString("status"), rs.getLong("total_amount")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
		if (accepted(o.status())) {
			return new Finished(o.status(), o.total());
		}
		if (o.status().equals(OrderStatus.PAYMENT_FAILED.code())) {
			throw new Refused(HttpStatus.CONFLICT, LATE);
		}
		if (!o.status().equals(OrderStatus.PAYMENT_PENDING.code())) {
			throw new Refused(HttpStatus.CONFLICT, DONE);
		}
		// 차이를 말하지 않는다. PG 호출 0회·결제 행 없음
		if (amount != null && amount != o.total()) {
			log.warn("결제 금액 불일치: 주문 {} 요청 {} 합계 {}", o.id(), amount, o.total());
			throw new Refused(HttpStatus.UNPROCESSABLE_ENTITY, MISMATCH);
		}
		// 주인 술어·상태·금액을 지난 뒤 — 주문번호만 아는 남이 주인의 몫을 쓰지 못한다. 키 없는 확인도 센다(바깥 호출이 하나다)
		RateLimiter.Decision d = limiter.hit("pay|" + o.id(), limits.paymentOrder());
		if (!d.allowed()) {
			status.setRollbackOnly();
			return new Limited(d.retryAfterSeconds());
		}
		// 살아 있는 결제를 창보다 먼저 본다 — 결과 불명 뒤의 「다시 확인」은 10분이 지나도 조회로 닫혀야 한다(14절 I-1)
		Live live = live(o.id());
		if (live != null) {
			return sameOrNone(live, paymentKey, o);
		}
		if (paymentKey == null) {
			throw new Refused(HttpStatus.CONFLICT, NO_PAYMENT);
		}
		if (!Boolean.TRUE.equals(jdbc.sql(OPEN).param(o.id()).query(Boolean.class).single())) {
			throw new Refused(HttpStatus.CONFLICT, LATE);
		}
		UUID id = jdbc.sql(CLAIM).params(paymentKey, o.id()).query(UUID.class).optional().orElse(null);
		if (id != null) {
			return new Call(id, o.id(), o.total());
		}
		// 주문 행 잠금이 있어 닿지 않는 겹이다 — 닿으면 살아 있는 결제를 다시 읽어 같은 판정(8.2 V2a)
		Live again = live(o.id());
		if (again == null) {
			// 살아 있는 결제가 pending 이 아니다(승인됨) — 새 결제를 열지 않는다
			throw new Refused(HttpStatus.CONFLICT, DONE);
		}
		return sameOrNone(again, paymentKey, o);
	}

	private Live live(UUID order) {
		return jdbc.sql(LIVE).param(order).query((rs, n) -> new Live(rs.getObject("id", UUID.class), rs.getString("payment_key")))
			.optional().orElse(null);
	}

	private static Claim sameOrNone(Live live, String paymentKey, Locked o) {
		if (paymentKey == null || paymentKey.equals(live.paymentKey())) {
			return new LookupOnly(live.id(), o.id(), live.paymentKey(), o.total());
		}
		throw new Refused(HttpStatus.CONFLICT, OTHER);
	}

	/**
	 * 승인 결과의 판정(2.2 8). Declined 도 조회 한 번 — DONE·입금 대기가 아닐 때만 실패다(I-3). BadKey 는 조회 없이(인증 단계 거부). Unknown 은
	 * 조회가 정한다. 승인 API 를 다시 부르지 않는다.
	 */
	static Verdict afterConfirm(Outcome confirm, Supplier<Outcome> lookup, String paymentKey, String orderNo, long total) {
		return switch (confirm) {
			// 승인 응답의 주문번호가 다르면 「승인인데 다름」(502, ERROR)이다
			case Outcome.Done d -> orderNo.equals(d.payment().orderNo()) ? judge(d.payment(), total)
					: new Verdict(Kind.MISMATCH, d.payment(), null);
			case Outcome.BadKey b -> new Verdict(Kind.BAD_KEY, null, b.code());
			case Outcome.Declined x -> switch (lookup.get()) {
				case Outcome.Done d when orderNo.equals(d.payment().orderNo()) -> d.payment().state() == PgState.APPROVED
						|| d.payment().state() == PgState.WAITING ? judge(d.payment(), total) : new Verdict(Kind.FAILED, d.payment(), x.code());
				case Outcome.Done d when paymentKey.equals(d.payment().paymentKey()) -> new Verdict(Kind.FAILED, null, "OTHER_ORDER");
				case Outcome.Done d -> new Verdict(Kind.UNKNOWN, d.payment(), x.code());
				case Outcome.NotFound n -> new Verdict(Kind.FAILED, null, x.code());
				case Outcome.Unknown u -> new Verdict(Kind.UNKNOWN, null, x.code());
				case Outcome.BadKey b -> new Verdict(Kind.UNKNOWN, null, x.code());
				case Outcome.Declined y -> new Verdict(Kind.UNKNOWN, null, x.code());
			};
			// confirm 이 NotFound 를 줄 일은 없다(조회 전용) — 모르는 것으로 같이 다룬다
			case Outcome.Unknown u -> withCode(afterLookup(lookup.get(), paymentKey, orderNo, total), u.reason());
			case Outcome.NotFound n -> afterLookup(lookup.get(), paymentKey, orderNo, total);
		};
	}

	/**
	 * 조회 결과의 판정. Done 은 주문번호가 같을 때만 쓴다. 물은 결제 키가 다른 주문번호의 결제면 그 키는 이 주문의 결제가 될 수 없어 실패다 — 원문에
	 * 남의 주문의 것을 싣지 않는다(3-E PE-12, M-1). 그 밖(다른 키·NotFound·Unknown·BadKey)은 정하지 못함이다.
	 */
	static Verdict afterLookup(Outcome lookup, String paymentKey, String orderNo, long total) {
		return switch (lookup) {
			case Outcome.Done d -> orderNo.equals(d.payment().orderNo()) ? judge(d.payment(), total)
					: paymentKey.equals(d.payment().paymentKey()) ? new Verdict(Kind.FAILED, null, "OTHER_ORDER")
							: new Verdict(Kind.UNKNOWN, d.payment(), null);
			case Outcome.BadKey b -> new Verdict(Kind.UNKNOWN, null, b.code());
			case Outcome.Unknown u -> new Verdict(Kind.UNKNOWN, null, u.reason());
			case Outcome.NotFound n -> new Verdict(Kind.UNKNOWN, null, null);
			case Outcome.Declined x -> new Verdict(Kind.UNKNOWN, null, x.code());
		};
	}

	/** 주문번호가 같은 PG 결제의 판정. 승인·입금 대기는 금액도 같아야 한다(다르면 pending·502). 대기·취소됨은 정하지 못함이다. */
	private static Verdict judge(PgPayment p, long total) {
		return switch (p.state()) {
			case APPROVED -> new Verdict(p.totalAmount() == total ? Kind.PAID : Kind.MISMATCH, p, null);
			case WAITING -> new Verdict(p.totalAmount() == total ? Kind.WAITING : Kind.MISMATCH, p, null);
			case FAILED -> new Verdict(Kind.FAILED, p, null);
			case PENDING, CANCELLED -> new Verdict(Kind.UNKNOWN, p, null);
		};
	}

	private static Verdict withCode(Verdict v, String code) {
		return v.payment() == null && v.code() == null ? new Verdict(v.kind(), null, code) : v;
	}

	/** 결제가 받아들여진 뒤의 상태 — 발송 단계로 넘어가도 다시 확인은 200 이다. */
	private static boolean accepted(String status) {
		return Set.of(OrderStatus.PAID.code(), OrderStatus.AWAITING_DEPOSIT.code(), OrderStatus.PREPARING.code(),
				OrderStatus.IN_TRANSIT.code(), OrderStatus.DELIVERED.code(), OrderStatus.CONFIRMED.code()).contains(status);
	}

	/**
	 * 트랜잭션 2(PD-16): 주문 행 잠금 → 이미 끝난 주문이면 쓰지 않고 그 결과 → 결제 비교-교환 → 주문 전이. 돈이 움직인 판정(승인·입금 대기)의 0행·거짓·DB
	 * 오류와 다른 판정의 DB 오류는 되돌리고 트랜잭션 3(원문만) 뒤 500 이다.
	 */
	private ResponseEntity<?> record(Verdict v, UUID payment, UUID order, String orderNo, long total, String paymentKey) {
		String raw = v.payment() != null ? mask(json, v.payment().raw())
				: v.code() != null ? json.writeValueAsString(Map.of("code", v.code())) : null;
		String secret = v.kind() == Kind.PAID || v.kind() == Kind.WAITING ? v.payment().secret() : null;
		String to = switch (v.kind()) {
			case PAID -> "approved";
			case FAILED, BAD_KEY -> "failed";
			default -> "pending";
		};
		OrderStatus target = v.kind() == Kind.PAID ? OrderStatus.PAID : v.kind() == Kind.WAITING ? OrderStatus.AWAITING_DEPOSIT : null;
		String done;
		try {
			done = tx.execute(status -> {
				String now = jdbc.sql(LOCK_STATUS).param(order).query(String.class).single();
				// 다른 요청이 먼저 끝냈다 — 쓰지 않고 그 결과(같은 결과의 두 번째 기록)
				if (accepted(now)) {
					return now;
				}
				int rows = jdbc.sql(FINISH).params(to, raw, secret, to, payment).update();
				if (rows == 1 && (target == null || OrderStatus.move(jdbc, order, OrderStatus.PAYMENT_PENDING, target))) {
					return "";
				}
				status.setRollbackOnly();
				// 돈이 움직이지 않은 판정은 다른 요청이 결제를 먼저 닫은 것이다 — 그 판정의 응답
				return target == null && rows == 0 ? "" : null;
			});
		}
		catch (DataAccessException | TransactionException e) {
			// 연결을 얻지 못함·커밋 실패도 같다(3-E PE-13, M-2)
			return failed(e, raw, payment, order);
		}
		if (done == null) {
			return failed(null, raw, payment, order);
		}
		if (!done.isEmpty()) {
			return ResponseEntity.ok(new ConfirmResult(orderNo, done, total));
		}
		String head = PaymentGateway.head(paymentKey);
		return switch (v.kind()) {
			case PAID -> ResponseEntity.ok(new ConfirmResult(orderNo, OrderStatus.PAID.code(), total));
			case WAITING -> ResponseEntity.ok(new ConfirmResult(orderNo, OrderStatus.AWAITING_DEPOSIT.code(), total));
			case FAILED -> throw new Refused(HttpStatus.UNPROCESSABLE_ENTITY, DECLINED);
			case BAD_KEY -> {
				log.error("결제 키 거부: 코드 {} 결제 키 {}… 주문 {}", v.code(), head, order);
				throw new Refused(HttpStatus.SERVICE_UNAVAILABLE, BAD_KEY);
			}
			case MISMATCH -> {
				log.error("승인 응답이 주문과 다름: 주문 {} 합계 {} 응답 금액 {} 결제 키 {}…", order, total, v.payment().totalAmount(), head);
				throw new Refused(HttpStatus.BAD_GATEWAY, UNKNOWN);
			}
			case UNKNOWN -> {
				log.warn("결제 결과 불명: 주문 {} 상태 {} 사유 {} 결제 키 {}…", order, v.payment() == null ? "-" : v.payment().state(),
						v.code() == null ? "-" : v.code(), head);
				throw new Refused(HttpStatus.BAD_GATEWAY, UNKNOWN);
			}
		};
	}

	/** 트랜잭션 3 — 원문만 pending 행에 남기고 ERROR 한 줄(주문 id·SQLState) 뒤 500. 결제는 pending 이라 3-E 대사가 띄운다. */
	private ResponseEntity<?> failed(NestedRuntimeException e, String raw, UUID payment, UUID order) {
		String state = e != null && e.getMostSpecificCause() instanceof PSQLException x ? x.getSQLState() : "-";
		try {
			jdbc.sql(RAW_ONLY).params(raw, payment).update();
		}
		catch (DataAccessException again) {
			state = state + "/" + (again.getMostSpecificCause() instanceof PSQLException x ? x.getSQLState() : "-");
		}
		log.error("결제 결과를 기록하지 못했습니다: 주문 {} SQLState={}", order, state);
		throw new Refused(HttpStatus.INTERNAL_SERVER_ERROR, RECORD);
	}

	private static UUID me(Actor actor) {
		return actor == null ? null : actor.id();
	}

	/** 세션을 만들지 않고 읽는다(getSession(false)). 없으면 빈 배열. */
	private static UUID[] grant(HttpServletRequest request) {
		HttpSession session = request.getSession(false);
		if (session != null && session.getAttribute(ORDER_GRANT) instanceof List<?> ids) {
			return ids.stream().filter(UUID.class::isInstance).map(UUID.class::cast).toArray(UUID[]::new);
		}
		return new UUID[0];
	}

	/** PG 200 원문을 raw_response 에 넣기 전에 가린다. 파싱이 실패하면 원문을 버리고 {@link #UNPARSED}. */
	static String mask(JsonMapper json, String raw) {
		JsonNode root;
		try {
			root = raw == null ? null : json.readTree(raw);
		}
		catch (JacksonException e) {
			return UNPARSED;
		}
		if (root == null || root.isMissingNode()) {
			return UNPARSED;
		}
		return json.writeValueAsString(walk(root, ""));
	}

	/** key 는 이 값이 달린 칸 이름(배열 원소는 배열의 칸 이름). 문자열이 아닌 값은 키로만 가린다. */
	private static JsonNode walk(JsonNode node, String key) {
		if (node instanceof ObjectNode o) {
			for (Map.Entry<String, JsonNode> e : List.copyOf(o.properties())) {
				String k = e.getKey().toLowerCase(Locale.ROOT);
				o.set(e.getKey(), CARD_KEYS.contains(k) ? StringNode.valueOf(MASKED) : walk(e.getValue(), k));
			}
			return o;
		}
		if (node instanceof ArrayNode a) {
			for (int i = 0; i < a.size(); i++) {
				a.set(i, walk(a.get(i), key));
			}
			return a;
		}
		if (node.isString() && !(key.equals("orderid") || key.equals("paymentkey") || key.endsWith("key"))) {
			return StringNode.valueOf(DIGITS.matcher(node.stringValue()).replaceAll(MASKED));
		}
		return node;
	}
}
