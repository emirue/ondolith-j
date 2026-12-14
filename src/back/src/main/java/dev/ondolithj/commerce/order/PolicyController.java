package dev.ondolithj.commerce.order;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.commerce.Money;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * A-512 커머스 정책의 배송 칸 둘(3-C 스펙 C-19·C-23, 2.6), 자동 구매확정 일수(3-F 스펙 PF-17), 반품 칸 셋(3-H 스펙 PH-15), 차액 미납 표시
 * 일수(3-H2 PX-20). 저장과 기록은 한 트랜잭션이다 — 주문 금액의 입력이라 가격과 같은 부류(CQ13). 재인증하지 않는다(R-13). 반품 읽기 둘은 payment
 * 패키지의 반품이, 반품 배송비·미납 일수 읽기는 A-505(orderview)가 부른다(public).
 */
@RestController
public class PolicyController {

	private static final String PROBLEM = "application/problem+json";

	static final String FLAT = "shipping.flat_fee";

	static final String THRESHOLD = "shipping.free_threshold";

	static final String AUTO_CONFIRM = "order.auto_confirm_days";

	static final String RETURN_DAYS = "order.return_days";

	static final String RETURN_FEE_POLICY = "order.return_fee_policy";

	static final String RETURN_FEE_AMOUNT = "order.return_fee_amount";

	static final String EXCHANGE_UNPAID_DAYS = "order.exchange_unpaid_days";

	/** 차액 미납 표시 기한의 행이 없을 때(3-H2 PX-20 — 임의값). 상한 365. */
	static final int DEFAULT_UNPAID_DAYS = 14;

	static final int MAX_UNPAID_DAYS = 365;

	/** 일수 하한 1(PH-15 — 교차 검사가 반품 기간 아래를 막는다). 상한 90 은 임의값(PF-17), 반품 기간은 교차 검사로 89 까지. */
	static final int MIN_DAYS = 1;

	/** 자동 확정 일수의 행이 없을 때(검토 I-1 — 하한과 가른다). */
	static final int DEFAULT_DAYS = 8;

	static final int MAX_DAYS = 90;

	static final int MAX_RETURN_DAYS = 89;

	/** 반품 기간의 행이 없을 때. */
	static final int DEFAULT_RETURN_DAYS = 7;

	static final String CROSS = "구매확정 기간은 반품 기간보다 길어야 합니다";

	/** SettingsController.UPSERT 와 같은 글자 — 값이 실제로 바뀐 키만 돌려준다(그쪽은 admin 패키지의 package-private). */
	private static final String UPSERT = """
			INSERT INTO settings (key, value) VALUES (?, ?)
			ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_at = now()
			WHERE settings.value IS DISTINCT FROM EXCLUDED.value
			RETURNING key
			""";

	record PolicyView(long shippingFlatFee, long shippingFreeThreshold, int orderAutoConfirmDays, int orderReturnDays,
			String orderReturnFeePolicy, long orderReturnFeeAmount, int orderExchangeUnpaidDays) {
	}

	/**
	 * 금액·일수는 숫자 꼴로 받아 정수만 통과시킨다(3-A2 A2-1 — Integer 면 1.5 가 1 로 잘린다). 배송 칸 둘은 필수, 나머지 다섯은 빠지면(null)
	 * 그대로다(PF-17 — 기존 호출이 깨지지 않게).
	 */
	record PolicyInput(@Schema(implementation = Integer.class) BigDecimal shippingFlatFee,
			@Schema(implementation = Integer.class) BigDecimal shippingFreeThreshold,
			@Schema(implementation = Integer.class) BigDecimal orderAutoConfirmDays,
			@Schema(implementation = Integer.class) BigDecimal orderReturnDays, String orderReturnFeePolicy,
			@Schema(implementation = Integer.class) BigDecimal orderReturnFeeAmount,
			@Schema(implementation = Integer.class) BigDecimal orderExchangeUnpaidDays) {
	}

	/** 반품 배송비 정책(PH-15). policy 는 deduct(환불에서 뺌)·separate(따로 받음). */
	public record ReturnFee(String policy, long amount) {
	}

	/** 배송 설정. 행이 없으면 0(기준액 0 = 늘 유료). */
	record Shipping(long flatFee, long freeThreshold) {
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final OperationLog operationLog;

	PolicyController(JdbcClient jdbc, TransactionTemplate tx, OperationLog operationLog) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.operationLog = operationLog;
	}

	/** 주문서·주문 생성·GET 이 같은 읽기를 쓴다. 값이 깨졌으면 0(무료)으로 떨어지지 않고 500 이다(독립 검토 M-13). */
	static Shipping shipping(JdbcClient jdbc) {
		Map<String, String> values = new HashMap<>();
		jdbc.sql("SELECT key, value FROM settings WHERE key IN ('shipping.flat_fee', 'shipping.free_threshold')")
			.query(rs -> {
				values.put(rs.getString("key"), rs.getString("value"));
			});
		return new Shipping(amount(values, FLAT), amount(values, THRESHOLD));
	}

	private static long amount(Map<String, String> values, String key) {
		String v = values.get(key);
		if (v == null) {
			return 0;
		}
		try {
			long n = Long.parseLong(v);
			if (n >= 0 && n <= Money.MAX_AMOUNT) {
				return n;
			}
		}
		catch (NumberFormatException e) {
			// 아래에서 던진다
		}
		throw new IllegalStateException("배송 설정 값이 올바르지 않습니다: " + key);
	}

	/** 자동 구매확정 일수. 행이 없으면 8. 깨졌으면 던진다 — GET 은 500, 자동 확정은 그 회차를 건너뛴다(PF-16·17). 교차 검사는 하지 않는다(검토 M-3). */
	static int autoConfirmDays(JdbcClient jdbc) {
		return days(jdbc, AUTO_CONFIRM, DEFAULT_DAYS, MAX_DAYS);
	}

	/** 반품 기간(배송완료 뒤 일수). 행이 없으면 7. 깨졌으면 던진다 — GET·반품 요청은 500. */
	public static int returnDays(JdbcClient jdbc) {
		return days(jdbc, RETURN_DAYS, DEFAULT_RETURN_DAYS, MAX_RETURN_DAYS);
	}

	/** 차액 미납 표시 기한(차액결제대기 뒤 일수 — 3-H2 PX-20). 행이 없으면 14. 깨졌으면 던진다 — GET·A-505 는 500(returnFee 꼴). */
	public static int exchangeUnpaidDays(JdbcClient jdbc) {
		return days(jdbc, EXCHANGE_UNPAID_DAYS, DEFAULT_UNPAID_DAYS, MAX_UNPAID_DAYS);
	}

	/** 반품 배송비 정책. 행이 없으면 deduct·0. 깨졌으면 던진다 — GET·수거 확인은 500(shipping 꼴). */
	public static ReturnFee returnFee(JdbcClient jdbc) {
		Map<String, String> values = new HashMap<>();
		jdbc.sql("SELECT key, value FROM settings WHERE key IN ('order.return_fee_policy', 'order.return_fee_amount')")
			.query(rs -> {
				values.put(rs.getString("key"), rs.getString("value"));
			});
		String policy = values.getOrDefault(RETURN_FEE_POLICY, "deduct");
		if (!policy.equals("deduct") && !policy.equals("separate")) {
			throw new IllegalStateException("반품 배송비 설정 값이 올바르지 않습니다");
		}
		return new ReturnFee(policy, amount(values, RETURN_FEE_AMOUNT));
	}

	private static String value(JdbcClient jdbc, String key) {
		return jdbc.sql("SELECT value FROM settings WHERE key = ?").param(key).query(String.class).optional().orElse(null);
	}

	private static int days(JdbcClient jdbc, String key, int fallback, int max) {
		String v = value(jdbc, key);
		if (v == null) {
			return fallback;
		}
		try {
			int n = Integer.parseInt(v);
			if (n >= MIN_DAYS && n <= max) {
				return n;
			}
		}
		catch (NumberFormatException e) {
			// 아래에서 던진다
		}
		throw new IllegalStateException("일수 설정 값이 올바르지 않습니다: " + key);
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@GetMapping("/api/admin/shop/policy")
	@ApiResponse(responseCode = "200", description = "배송 칸 둘(행이 없으면 0)·자동 구매확정 일수(행이 없으면 8)·반품 기간(행이 없으면 7)·반품 배송비 방식(deduct·separate, 행이 없으면 deduct)·금액(행이 없으면 0)·차액 미납 표시 일수(행이 없으면 14). 교차 검사는 하지 않는다(저장에서만)")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	PolicyView view() {
		Shipping s = shipping(jdbc);
		ReturnFee fee = returnFee(jdbc);
		return new PolicyView(s.flatFee(), s.freeThreshold(), autoConfirmDays(jdbc), returnDays(jdbc), fee.policy(), fee.amount(),
				exchangeUnpaidDays(jdbc));
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@PostMapping("/api/admin/shop/policy")
	@ApiResponse(responseCode = "204", description = "저장함. 바뀐 키가 있으면 같은 트랜잭션에서 settings.update 기록(요약에 키=값)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.shipping_flat_fee·errors.shipping_free_threshold(필수, 정수 0~2,000,000,000)·errors.order_auto_confirm_days(정수 1~90)·errors.order_return_days(정수 1~89)·errors.order_return_fee_policy(deduct·separate)·errors.order_return_fee_amount(정수 0~2,000,000,000)·errors.order_exchange_unpaid_days(정수 1~365) — 다섯은 빠지면 그대로. 교차 검사(저장될 자동 확정 > 반품 기간)는 자동 확정 칸을 보냈으면 그 칸, 아니면 errors.order_return_days", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> save(@RequestBody PolicyInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		Map<String, String> errors = new HashMap<>();
		Money.priceError(in.shippingFlatFee(), 0, Money.MAX_AMOUNT).ifPresent(m -> errors.put("shipping_flat_fee", m));
		Money.priceError(in.shippingFreeThreshold(), 0, Money.MAX_AMOUNT).ifPresent(m -> errors.put("shipping_free_threshold", m));
		if (in.orderAutoConfirmDays() != null) {
			Money.priceError(in.orderAutoConfirmDays(), MIN_DAYS, MAX_DAYS).ifPresent(m -> errors.put("order_auto_confirm_days", "1 이상 90 이하의 정수"));
		}
		if (in.orderReturnDays() != null) {
			Money.priceError(in.orderReturnDays(), MIN_DAYS, MAX_RETURN_DAYS).ifPresent(m -> errors.put("order_return_days", "1 이상 89 이하의 정수"));
		}
		if (in.orderReturnFeePolicy() != null && !in.orderReturnFeePolicy().equals("deduct") && !in.orderReturnFeePolicy().equals("separate")) {
			errors.put("order_return_fee_policy", "차감·별도 중 하나를 고르세요");
		}
		if (in.orderReturnFeeAmount() != null) {
			Money.priceError(in.orderReturnFeeAmount(), 0, Money.MAX_AMOUNT).ifPresent(m -> errors.put("order_return_fee_amount", m));
		}
		if (in.orderExchangeUnpaidDays() != null) {
			Money.priceError(in.orderExchangeUnpaidDays(), MIN_DAYS, MAX_UNPAID_DAYS)
				.ifPresent(m -> errors.put("order_exchange_unpaid_days", "1 이상 365 이하의 정수"));
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		// 교차 검사(PH-15) — 저장될 값끼리: 보낸 칸, 없으면 저장된 칸, 그것도 없으면 기본값
		int auto = in.orderAutoConfirmDays() != null ? in.orderAutoConfirmDays().intValueExact() : autoConfirmDays(jdbc);
		int ret = in.orderReturnDays() != null ? in.orderReturnDays().intValueExact() : returnDays(jdbc);
		if (auto <= ret) {
			throw new FieldErrors(Map.of(in.orderAutoConfirmDays() != null ? "order_auto_confirm_days" : "order_return_days", CROSS));
		}
		Map<String, String> values = new LinkedHashMap<>();
		values.put(FLAT, Integer.toString(in.shippingFlatFee().intValueExact()));
		values.put(THRESHOLD, Integer.toString(in.shippingFreeThreshold().intValueExact()));
		if (in.orderAutoConfirmDays() != null) {
			values.put(AUTO_CONFIRM, Integer.toString(auto));
		}
		if (in.orderReturnDays() != null) {
			values.put(RETURN_DAYS, Integer.toString(ret));
		}
		if (in.orderReturnFeePolicy() != null) {
			values.put(RETURN_FEE_POLICY, in.orderReturnFeePolicy());
		}
		if (in.orderReturnFeeAmount() != null) {
			values.put(RETURN_FEE_AMOUNT, Integer.toString(in.orderReturnFeeAmount().intValueExact()));
		}
		if (in.orderExchangeUnpaidDays() != null) {
			values.put(EXCHANGE_UNPAID_DAYS, Integer.toString(in.orderExchangeUnpaidDays().intValueExact()));
		}
		String ip = ClientIp.of(request);
		tx.executeWithoutResult(status -> {
			List<String> changed = new ArrayList<>();
			values.forEach((key, value) -> {
				if (jdbc.sql(UPSERT).params(key, value).query(String.class).optional().isPresent()) {
					changed.add(key + "=" + value);
				}
			});
			if (!changed.isEmpty()) {
				operationLog.recordInTx(actor, Action.SETTINGS_UPDATE, null, String.join(",", changed), ip);
			}
		});
		return ResponseEntity.noContent().build();
	}
}
