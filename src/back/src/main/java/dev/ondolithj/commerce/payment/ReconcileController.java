package dev.ondolithj.commerce.payment;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.commerce.payment.PaymentGateway.Outcome;
import dev.ondolithj.commerce.payment.PaymentGateway.PgPayment;
import dev.ondolithj.commerce.payment.PaymentGateway.PgState;
import dev.ondolithj.shared.ApiErrors;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.Period;
import dev.ondolithj.shared.Refused;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * 결제 목록 A-508·PG 결과로 반영·웹훅 이력 A-603(3-E 스펙 PE-17~22, 2.5). 목록은 쪽의 행마다 차례로 조회한다 — 예산·키 거부·결제 사용 안 함이면 남은
 * 행은 not_checked(조회하지 않은 행을 일치로 그리지 않는다). 반영은 결제 id 만 받고 결과는 PG 조회가 정한다(PaymentLedger.settle). 목록·반영은 관리자마다
 * 같은 분당 한도에 센다. A-603 은 PG 를 부르지 않아 세지 않는다.
 * 목록의 조회는 하나에 {@link #LOOKUP_LIMIT} 이라 쪽 하나는 예산 + 5초다 — CloudFront 기본 응답 시한 30초 안이다(4-B 스펙 PB-6, 원문 8.9).
 * ponytail: 반영(POST)의 조회는 어댑터 시한(30초) 그대로다 — CloudFront 는 POST 를 다시 보내지 않고 504 만 낸다(4-B 스펙 RB-9).
 */
@RestController
class ReconcileController {

	private static final String PROBLEM = "application/problem+json";

	static final String NOTHING = "반영할 것이 없습니다";

	static final String LOOKUP_FAILED = "결제사 조회에 실패했습니다";

	/** SecurityConfig 거부 처리기와 같은 글자. */
	static final String DENIED = "권한이 없습니다";

	static final int PAGE = 20;

	static final int WEBHOOK_PAGE = 100;

	/** A-603 원문 앞부분(글자 수 — 원문 86 5.8). */
	static final int HEAD = 4096;

	static final int DEFAULT_DAYS = 7;

	static final int MAX_DAYS = 31;

	private static final Pattern PAGE_NO = Pattern.compile("^[0-9]{1,9}$");

	private static final Pattern DATE = Pattern.compile("^[0-9]{4}-[0-9]{2}-[0-9]{2}$");

	private static final Set<String> STATUSES = Set.of("pending", "approved", "failed");

	/** 반영 가능한 차이(pg_not_found 는 조건부 — resolvable). */
	private static final Set<String> CLOSABLE = Set.of("paid_not_recorded", "pg_failed", "pg_waiting", "pg_cancelled", "other_order");

	// 2.5 3 — 결과 불명은 기간과 무관하게 맨 앞. 상태 거르기가 없으면 null
	private static final String LIST = "SELECT p.id, p.kind, p.status, p.amount, p.payment_key, p.created_at, "
			+ "p.raw_response ->> 'status' AS recorded, p.created_at <= clock_timestamp() - interval '40 minutes' AS aged, "
			+ "EXISTS (SELECT 1 FROM webhook_events w WHERE w.payment_id = p.id AND w.status = 'failed') AS webhook_failed, "
			// 3-H2b I-3 — PG orderId 와 견줄 값. 차액 결제는 교환 id 로 승인했다(화면의 주문번호 칸은 그대로 order_no)
			+ "o.order_no, coalesce(p.return_id::text, o.order_no) AS pg_order_id, o.status AS order_status, o.total_amount, "
			// 3-G PG-23 — d(PG 를 지난 done 합, direct 제외)와 보내는 중 합. 행마다 읽지 않는다
			+ "(SELECT coalesce(sum(r.amount), 0) FROM refunds r WHERE r.payment_id = p.id AND r.status = 'done' AND r.done_via <> 'direct') "
			+ "AS refund_done, (SELECT coalesce(sum(r.amount), 0) FROM refunds r WHERE r.payment_id = p.id AND r.status = 'sent') AS refund_sent "
			+ "FROM payments p JOIN orders o ON o.id = p.order_id "
			+ "WHERE (p.status = 'pending' OR (p.created_at >= ? AND p.created_at < ?)) AND (CAST(? AS text) IS NULL OR p.status = ?) "
			+ "ORDER BY (p.status = 'pending') DESC, p.created_at DESC, p.id DESC LIMIT " + (PAGE + 1) + " OFFSET ?";

	// PE-22 — received 먼저(실패는 앞으로 올리지 않는다 — 지울 수 없는 이력이라 늘 위에 남는다)
	private static final String WEBHOOKS = "SELECT w.id, w.pg, w.event_type, o.order_no, w.status, w.outcome, w.created_at, "
			+ "left(w.payload::text, " + HEAD + ") AS head, length(w.payload::text) > " + HEAD + " AS cut "
			+ "FROM webhook_events w JOIN orders o ON o.id = w.order_id "
			+ "WHERE (?::timestamptz IS NULL OR w.created_at >= ?) AND (?::timestamptz IS NULL OR w.created_at < ?) "
			+ "ORDER BY (w.status = 'received') DESC, w.created_at DESC, w.id DESC LIMIT " + (WEBHOOK_PAGE + 1) + " OFFSET ?";

	/** recordedStatus 는 저장 원문의 status, pgStatus 는 조회 원문의 status 글자(표시만 — 판정은 중립 PgState). keyHead 는 결제 키 앞 네 글자. */
	record PaymentRow(UUID paymentId, String orderNo, String kind, OffsetDateTime createdAt, String status, String orderStatus,
			long amount, String keyHead, @Schema(nullable = true) String recordedStatus, @Schema(nullable = true) String pgStatus,
			@Schema(nullable = true) Long pgAmount, String diff, boolean resolvable, boolean webhookFailed) {
	}

	record PaymentList(LocalDate from, LocalDate to, int page, boolean hasNext, List<PaymentRow> items) {
	}

	/** result 는 paid·awaiting_deposit·failed. */
	record ResolveResult(String result) {
	}

	record WebhookRow(UUID id, String pg, String eventType, String orderNo, String status, @Schema(nullable = true) String outcome,
			OffsetDateTime createdAt, String payloadHead, boolean payloadCut) {
	}

	/** from·to 는 받은 기간(없으면 null — 3-F PF-18). */
	record WebhookList(int page, boolean hasNext, List<WebhookRow> items, @Schema(nullable = true) LocalDate from,
			@Schema(nullable = true) LocalDate to) {
	}

	private record Found(UUID id, String kind, String status, long amount, String paymentKey, OffsetDateTime createdAt, String recorded,
			boolean aged, boolean webhookFailed, String orderNo, String pgOrderId, String orderStatus, long refundDone, long refundSent) {
	}

	private record Target(String kind, String status) {
	}

	final RateLimiter limiter = new RateLimiter(Clock.systemUTC(), Duration.ofMinutes(1), 10_000);

	/** 쪽의 조회 예산(원문 ReconcileBudget). 시험이 줄인다. */
	volatile Duration budget = Duration.ofSeconds(20);

	/** 목록의 조회 하나의 시한(4-B 스펙 PB-6). */
	static final Duration LOOKUP_LIMIT = Duration.ofSeconds(5);

	/** 「오늘」과 하루 경계의 시간대(서버 — CQ22 (가)). 시험이 고정한다. */
	volatile Clock clock = Clock.systemDefaultZone();

	private final JdbcClient jdbc;

	private final JsonMapper json;

	private final PaymentSettings settings;

	private final PaymentLedger ledger;

	private final OperationLog operationLog;

	private final RateLimitProperties limits;

	ReconcileController(JdbcClient jdbc, JsonMapper json, PaymentSettings settings, PaymentLedger ledger, OperationLog operationLog,
			RateLimitProperties limits) {
		this.jdbc = jdbc;
		this.json = json;
		this.settings = settings;
		this.ledger = ledger;
		this.operationLog = operationLog;
		this.limits = limits;
	}

	@AdminPermission(Permission.PAYMENT_VIEW)
	@GetMapping("/api/admin/shop/payments")
	@ApiResponse(responseCode = "200", description = "결과 불명(pending)이 기간과 무관하게 맨 앞, 쪽 20. 행마다 PG 조회 — 조회하지 않은 행은 diff not_checked", content = @Content(schema = @Schema(implementation = PaymentList.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "payment.view 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.from·errors.to(날짜 꼴·시작이 종료보다 늦음·31일 초과)·errors.status·errors.page", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음·결제 대사 한도(관리자마다 분당). Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> payments(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
			@RequestParam(required = false) String status, @RequestParam(required = false) String page,
			@AuthenticationPrincipal Actor actor) {
		long started = System.nanoTime();
		Map<String, String> errors = new LinkedHashMap<>();
		LocalDate f = date(from, "from", errors);
		LocalDate t = date(to, "to", errors);
		if (status != null && !STATUSES.contains(status)) {
			errors.put("status", "상태가 올바르지 않습니다");
		}
		int p = page(page, errors);
		if (errors.isEmpty()) {
			// 한쪽만 오면 빈 쪽을 채운다(to = 오늘, from = to − 7일)
			t = t != null ? t : LocalDate.now(clock);
			f = f != null ? f : t.minusDays(DEFAULT_DAYS);
			if (f.isAfter(t)) {
				errors.put("from", "시작일이 종료일보다 늦습니다");
			}
			else if (ChronoUnit.DAYS.between(f, t) > MAX_DAYS) {
				errors.put("to", "기간은 31일까지입니다");
			}
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		RateLimiter.Decision d = limiter.hit("payment-reconcile:" + actor.id(), limits.paymentReconcile());
		if (!d.allowed()) {
			return ApiErrors.tooMany(d.retryAfterSeconds());
		}
		ZoneId zone = clock.getZone();
		List<Found> found = jdbc.sql(LIST)
			.params(f.atStartOfDay(zone).toOffsetDateTime(), t.plusDays(1).atStartOfDay(zone).toOffsetDateTime(), status, status,
					(long) p * PAGE)
			.query((rs, n) -> new Found(rs.getObject("id", UUID.class), rs.getString("kind"), rs.getString("status"), rs.getLong("amount"),
					rs.getString("payment_key"), rs.getObject("created_at", OffsetDateTime.class), rs.getString("recorded"),
					rs.getBoolean("aged"), rs.getBoolean("webhook_failed"), rs.getString("order_no"), rs.getString("pg_order_id"),
					rs.getString("order_status"), rs.getLong("refund_done"), rs.getLong("refund_sent")))
			.list();
		PaymentGateway gateway = settings.active().map(PaymentSettings.Active::gateway).orElse(null);
		boolean stop = gateway == null;
		List<PaymentRow> items = new ArrayList<>();
		for (Found r : found.subList(0, Math.min(PAGE, found.size()))) {
			Outcome lookup = null;
			// 시작 전 경과가 예산을 넘었거나 키 거부 뒤면 남은 행은 조회하지 않는다
			stop = stop || Duration.ofNanos(System.nanoTime() - started).compareTo(budget) > 0;
			if (!stop) {
				lookup = gateway.lookup(r.paymentKey(), LOOKUP_LIMIT);
				stop = lookup instanceof Outcome.BadKey;
			}
			String diff = diff(r.status(), r.orderStatus(), r.pgOrderId(), r.paymentKey(), r.amount(), r.refundDone(), r.refundSent(), lookup);
			items.add(new PaymentRow(r.id(), r.orderNo(), r.kind(), r.createdAt(), r.status(), r.orderStatus(), r.amount(),
					PaymentGateway.head(r.paymentKey()), r.recorded(), PaymentLedger.pgStatus(json, lookup),
					lookup instanceof Outcome.Done x ? x.payment().totalAmount() : null, diff,
					resolvable(r.kind(), r.status(), diff, r.orderStatus(), r.recorded(), r.aged()), r.webhookFailed()));
		}
		return ResponseEntity.ok(new PaymentList(f, t, p, found.size() > PAGE, items));
	}

	@AdminPermission(Permission.ORDER_UPDATE)
	@PostMapping("/api/admin/shop/payments/{paymentId}/resolve")
	@ApiResponse(responseCode = "200", description = "PG 조회 결과로 반영했다(paid·awaiting_deposit·failed). 같은 트랜잭션에 작업 로그", content = @Content(schema = @Schema(implementation = ResolveResult.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "order.update·payment.view 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 결제·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "반영할 것이 없음(결과 불명 주문결제가 아님·PG 가 입금 대기·정하지 못함·조건 밖의 없음·다른 경로가 먼저 닫음)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음·결제 대사 한도(관리자마다 분당). Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "500", description = "기록하지 못함(되돌렸다)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "502", description = "결제사 조회에 실패함·금액이 주문과 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "503", description = "결제를 받지 않음(결제 설정)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> resolve(@PathVariable UUID paymentId, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		RateLimiter.Decision d = limiter.hit("payment-reconcile:" + actor.id(), limits.paymentReconcile());
		if (!d.allowed()) {
			return ApiErrors.tooMany(d.retryAfterSeconds());
		}
		// 애너테이션은 권한 하나다 — payment.view 는 여기서(PE-19)
		if (!actor.covers(Set.of(Permission.PAYMENT_VIEW))) {
			throw new Refused(HttpStatus.FORBIDDEN, DENIED);
		}
		Target target = jdbc.sql("SELECT kind, status FROM payments WHERE id = ?")
			.param(paymentId)
			.query((rs, n) -> new Target(rs.getString("kind"), rs.getString("status")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND));
		if (!"order".equals(target.kind()) || !"pending".equals(target.status())) {
			throw new Refused(HttpStatus.CONFLICT, NOTHING);
		}
		String ip = ClientIp.of(request);
		PaymentLedger.Settled s = ledger.settle(paymentId, true, (pg, result) -> operationLog.recordInTx(actor,
				OperationLog.Action.PAYMENT_RESOLVE, paymentId.toString(), (pg == null ? "NOT_FOUND" : pg) + " → " + result, ip));
		return switch (s.outcome()) {
			case "paid", "awaiting_deposit", "failed" -> ResponseEntity.ok(new ResolveResult(s.outcome()));
			case "unknown" -> throw s.lookup() instanceof Outcome.Unknown || s.lookup() instanceof Outcome.BadKey
					|| s.lookup() instanceof Outcome.Declined ? new Refused(HttpStatus.BAD_GATEWAY, LOOKUP_FAILED)
							: new Refused(HttpStatus.CONFLICT, NOTHING);
			case "mismatch" -> throw new Refused(HttpStatus.BAD_GATEWAY, LOOKUP_FAILED);
			case "disabled" -> throw new Refused(HttpStatus.SERVICE_UNAVAILABLE, PaymentSettings.OFF);
			// 관리자 화면은 일반 오류 문구(계획 해석 9)
			case "error" -> throw new IllegalStateException("결제 결과를 반영하지 못했습니다");
			default -> throw new Refused(HttpStatus.CONFLICT, NOTHING);
		};
	}

	@AdminPermission(Permission.PAYMENT_VIEW)
	@GetMapping("/api/admin/shop/webhooks")
	@ApiResponse(responseCode = "200", description = "received 가 먼저, 수신 시각 내림차순, 쪽 100. 원문은 앞 4,096자. 기간은 수신 시각, 서버 시간대의 하루(둘 다 포함), 기본·상한 없음")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "payment.view 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "errors.page(0 이상 정수가 아님)·errors.from·errors.to(날짜 꼴·시작이 종료보다 늦음)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	WebhookList webhooks(@RequestParam(required = false) String page, @RequestParam(required = false) String from,
			@RequestParam(required = false) String to) {
		Map<String, String> errors = new LinkedHashMap<>();
		int p = page(page, errors);
		Period period = Period.read(from, to, clock.getZone(), errors);
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		List<WebhookRow> rows = jdbc.sql(WEBHOOKS)
			.params(period.start(), period.start(), period.end(), period.end(), (long) p * WEBHOOK_PAGE)
			.query((rs, n) -> new WebhookRow(rs.getObject("id", UUID.class), rs.getString("pg"), rs.getString("event_type"),
					rs.getString("order_no"), rs.getString("status"), rs.getString("outcome"), rs.getObject("created_at", OffsetDateTime.class),
					rs.getString("head"), rs.getBoolean("cut")))
			.list();
		return new WebhookList(p, rows.size() > WEBHOOK_PAGE, rows.subList(0, Math.min(WEBHOOK_PAGE, rows.size())), period.from(),
				period.to());
	}

	/**
	 * 차이 분류(PE-18, 2.5 표). 조회하지 않았으면 not_checked. 주문번호가 다르면 결제 키가 같을 때만 other_order(M-1 조건 — 우리 pending 의 반영이
	 * failed 로 닫힌다)이고 키까지 다르면 판정이 정하지 못함이라 lookup_failed(계획 해석 7).
	 */
	static String diff(String status, String orderStatus, String orderNo, String paymentKey, long total, long refundDone, long refundSent,
			Outcome lookup) {
		if (lookup == null) {
			return "not_checked";
		}
		return switch (lookup) {
			case Outcome.Unknown u -> "lookup_failed";
			case Outcome.Declined x -> "lookup_failed";
			case Outcome.BadKey b -> "bad_key";
			case Outcome.NotFound n -> switch (status) {
				case "pending" -> "pg_not_found";
				case "approved" -> "approved_not_done";
				default -> "match";
			};
			case Outcome.Done d -> done(status, orderStatus, orderNo, paymentKey, total, refundDone, refundSent, d.payment());
		};
	}

	private static String done(String status, String orderStatus, String orderNo, String paymentKey, long total, long refundDone,
			long refundSent, PgPayment p) {
		if (!orderNo.equals(p.orderNo())) {
			return paymentKey.equals(p.paymentKey()) ? "other_order" : "lookup_failed";
		}
		// 3-G PG-23: 승인 결제의 PG 부분·전액 취소는 우리 환불의 결과다 — PG 상태보다 먼저 취소 합 c = 총액 − 잔액을 우리 합과 맞춘다
		Long balance = p.balance();
		if ("approved".equals(status) && balance != null && balance >= 0 && balance <= p.totalAmount() && p.totalAmount() == total
				&& p.state() != PgState.FAILED) {
			long c = total - balance;
			if (c == refundDone) {
				return refundSent == 0 ? "match" : "refund_sent";
			}
			return c == refundDone + refundSent ? "refund_unrecorded" : "refund_mismatch";
		}
		if ((p.state() == PgState.APPROVED || p.state() == PgState.WAITING) && p.totalAmount() != total) {
			return "amount_mismatch";
		}
		if (p.state() == PgState.PENDING) {
			return "pg_pending";
		}
		return switch (status) {
			case "pending" -> switch (p.state()) {
				case APPROVED -> "paid_not_recorded";
				case WAITING -> "awaiting_deposit".equals(orderStatus) ? "match" : "pg_waiting";
				case FAILED -> "pg_failed";
				default -> "pg_cancelled";
			};
			case "approved" -> p.state() == PgState.APPROVED ? "match" : "approved_not_done";
			default -> p.state() == PgState.APPROVED ? "failed_but_done" : "match";
		};
	}

	/** 우리 pending 주문결제만. 「없음」은 주문 payment_pending·저장 원문 상태 없음·결제 행 40분 초과일 때만(R-18·14절 I-1). */
	static boolean resolvable(String kind, String status, String diff, String orderStatus, String recorded, boolean aged) {
		if (!"order".equals(kind) || !"pending".equals(status)) {
			return false;
		}
		return CLOSABLE.contains(diff)
				|| ("pg_not_found".equals(diff) && "payment_pending".equals(orderStatus) && recorded == null && aged);
	}

	private static LocalDate date(String value, String field, Map<String, String> errors) {
		if (value == null) {
			return null;
		}
		try {
			if (DATE.matcher(value).matches()) {
				return LocalDate.parse(value);
			}
		}
		catch (DateTimeParseException e) {
			// 2026-13-45 같은 없는 날 — 아래와 같은 칸 오류
		}
		errors.put(field, "날짜를 YYYY-MM-DD 로 넣으세요");
		return null;
	}

	/** 0 이상 정수(아홉 자리까지). 없으면 0. 넘치는 쪽은 빈 목록이다(Review Focus 4). */
	private static int page(String value, Map<String, String> errors) {
		if (value == null) {
			return 0;
		}
		if (!PAGE_NO.matcher(value).matches()) {
			errors.put("page", "쪽 번호가 올바르지 않습니다");
			return 0;
		}
		return Integer.parseInt(value);
	}
}
