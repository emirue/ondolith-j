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
 * A-512 커머스 정책의 배송 칸 둘(3-C 스펙 C-19·C-23, 2.6)과 자동 구매확정 일수(3-F 스펙 PF-17). 저장과 기록은 한 트랜잭션이다 — 주문 금액의
 * 입력이라 가격과 같은 부류(CQ13). 재인증하지 않는다(R-13). 3-H 가 같은 화면·API 에 칸을 더한다.
 */
@RestController
class PolicyController {

	private static final String PROBLEM = "application/problem+json";

	static final String FLAT = "shipping.flat_fee";

	static final String THRESHOLD = "shipping.free_threshold";

	static final String AUTO_CONFIRM = "order.auto_confirm_days";

	/** 하한 8 은 3-H 전의 반품 기간 기본값(7일)보다 크게 — 교차 검사는 반품 기간 칸을 더하는 3-H 가 한다. 상한 90 은 임의값(PF-17). */
	static final int MIN_DAYS = 8;

	static final int MAX_DAYS = 90;

	/** SettingsController.UPSERT 와 같은 글자 — 값이 실제로 바뀐 키만 돌려준다(그쪽은 admin 패키지의 package-private). */
	private static final String UPSERT = """
			INSERT INTO settings (key, value) VALUES (?, ?)
			ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_at = now()
			WHERE settings.value IS DISTINCT FROM EXCLUDED.value
			RETURNING key
			""";

	record PolicyView(long shippingFlatFee, long shippingFreeThreshold, int orderAutoConfirmDays) {
	}

	/**
	 * 금액·일수는 숫자 꼴로 받아 정수만 통과시킨다(3-A2 A2-1 — Integer 면 1.5 가 1 로 잘린다). 배송 칸 둘은 필수, 자동 확정 일수는 빠지면(null)
	 * 그대로다(PF-17 — 기존 호출이 깨지지 않게).
	 */
	record PolicyInput(@Schema(implementation = Integer.class) BigDecimal shippingFlatFee,
			@Schema(implementation = Integer.class) BigDecimal shippingFreeThreshold,
			@Schema(implementation = Integer.class) BigDecimal orderAutoConfirmDays) {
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

	/** 자동 구매확정 일수. 행이 없으면 8. 깨졌으면 던진다 — GET 은 500, 자동 확정은 그 회차를 건너뛴다(PF-16·17). */
	static int autoConfirmDays(JdbcClient jdbc) {
		String v = jdbc.sql("SELECT value FROM settings WHERE key = ?").param(AUTO_CONFIRM).query(String.class).optional().orElse(null);
		if (v == null) {
			return MIN_DAYS;
		}
		try {
			int n = Integer.parseInt(v);
			if (n >= MIN_DAYS && n <= MAX_DAYS) {
				return n;
			}
		}
		catch (NumberFormatException e) {
			// 아래에서 던진다
		}
		throw new IllegalStateException("자동 구매확정 설정 값이 올바르지 않습니다");
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@GetMapping("/api/admin/shop/policy")
	@ApiResponse(responseCode = "200", description = "배송 칸 둘(행이 없으면 0)·자동 구매확정 일수(행이 없으면 8)")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	PolicyView view() {
		Shipping s = shipping(jdbc);
		return new PolicyView(s.flatFee(), s.freeThreshold(), autoConfirmDays(jdbc));
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@PostMapping("/api/admin/shop/policy")
	@ApiResponse(responseCode = "204", description = "저장함. 바뀐 키가 있으면 같은 트랜잭션에서 settings.update 기록(요약에 키=값)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.shipping_flat_fee·errors.shipping_free_threshold(필수, 정수 0~2,000,000,000)·errors.order_auto_confirm_days(정수 8~90, 빠지면 그대로)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> save(@RequestBody PolicyInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		Map<String, String> errors = new HashMap<>();
		Money.priceError(in.shippingFlatFee(), 0, Money.MAX_AMOUNT).ifPresent(m -> errors.put("shipping_flat_fee", m));
		Money.priceError(in.shippingFreeThreshold(), 0, Money.MAX_AMOUNT).ifPresent(m -> errors.put("shipping_free_threshold", m));
		if (in.orderAutoConfirmDays() != null) {
			Money.priceError(in.orderAutoConfirmDays(), MIN_DAYS, MAX_DAYS).ifPresent(m -> errors.put("order_auto_confirm_days", "8 이상 90 이하의 정수"));
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		Map<String, String> values = new LinkedHashMap<>();
		values.put(FLAT, Integer.toString(in.shippingFlatFee().intValueExact()));
		values.put(THRESHOLD, Integer.toString(in.shippingFreeThreshold().intValueExact()));
		if (in.orderAutoConfirmDays() != null) {
			values.put(AUTO_CONFIRM, Integer.toString(in.orderAutoConfirmDays().intValueExact()));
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
