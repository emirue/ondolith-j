package dev.ondolithj.commerce.payment;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.auth.Reauth;
import dev.ondolithj.commerce.Money;
import dev.ondolithj.commerce.catalog.Options;
import dev.ondolithj.commerce.catalog.Options.OptionGroup;
import dev.ondolithj.commerce.order.OrderStatus;
import dev.ondolithj.commerce.order.PolicyController;
import dev.ondolithj.commerce.payment.RefundController.RejectInput;
import dev.ondolithj.commerce.payment.ReturnController.Locked;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.Refused;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.postgresql.util.PSQLException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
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
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 교환(3-H2 스펙 PX-2~8·21·22, 2.2·2.3). 손님 P-512 는 배송완료 주문의 품목 하나를 같은 상품의 다른 조합으로 바꿔 달라고 요청한다 — 차액은 요청
 * 순간 셈해 한 번 적고(PX-2·3) 새 조합 재고를 잡는다(PX-5). 금액·상태 칸은 실려 와도 읽지 않는다. 관리 셋(수거 확인·거부·완료)은 order.return 이고 거부만
 * 잡은 재고를 푼다. 음수 차액 완료는 order.refund + 재인증을 더 보고 품목 몫까지 3-G 장부로 환불한다(PX-9·10). 잠금 차례는 orders → products(KEY SHARE)
 * → product_variants → order_items → payments → refunds(2.7). 3-H2a 는 더 비싼 옵션(Δ > 0)을 받지 않는다(0.1).
 */
@RestController
class ExchangeController {

	private static final Logger log = LoggerFactory.getLogger(ExchangeController.class);

	private static final String PROBLEM = "application/problem+json";

	static final String NOT_DELIVERED = "배송 완료된 주문만 교환을 요청할 수 있습니다";

	static final String CONFIRMED = "구매확정된 주문은 교환할 수 없습니다";

	static final String EXPIRED = "교환 기간(배송완료 후 %d일)이 지났습니다";

	static final String OPEN = "이미 처리 중인 요청이 있습니다";

	static final String AGAIN = "이미 교환한 품목입니다";

	static final String OTHER_PRODUCT = "교환은 같은 상품의 다른 옵션으로만 됩니다";

	static final String PICK = "교환할 품목·옵션·수량을 고르세요";

	static final String SAME = "지금과 다른 옵션을 고르세요";

	static final String NO_STOCK = "선택하신 옵션의 재고가 부족합니다";

	static final String NOT_YET = "더 비싼 옵션으로의 교환은 아직 받지 않습니다";

	static final String TOO_BIG = "차액이 너무 큽니다";

	static final String CHANGED = "교환 상태가 이미 바뀌었습니다";

	static final String NO_REJECT = "수거한 교환은 거부할 수 없습니다";

	static final String COLLECT_FIRST = "수거 확인 후에 교환을 마칠 수 있습니다";

	static final String NOT_YET_COMPLETE = "더 비싼 옵션으로의 교환은 아직 처리할 수 없습니다";

	private static final TypeReference<Map<String, String>> OPTION_VALUES = new TypeReference<>() {
	};

	// 고를 조합: 품목을 소유권 술어로 읽는다(잠그지 않는다). 품목 조합은 숨겨져도 읽는다(Review Focus 2)
	private static final String OWNED_ITEM = "SELECT i.product_id, i.variant_id, v.price_delta FROM order_items i JOIN orders o ON o.id = i.order_id "
			+ "JOIN product_variants v ON v.id = i.variant_id WHERE o.order_no = ? AND i.id = ? "
			+ "AND (o.user_id = ? OR (o.user_id IS NULL AND o.id = ANY(?::uuid[])))";

	private static final String CHOICES = "SELECT v.id, v.option_values, v.price_delta, v.stock FROM product_variants v JOIN products p "
			+ "ON p.id = v.product_id WHERE v.product_id = ? AND p.is_visible AND v.is_visible AND v.id <> ? ORDER BY v.created_at, v.id";

	// 재교환 금지(PX-4) — order_items.variant_id 는 교환 뒤에도 옛 조합이라 거부되지 않은 교환이 있으면 막는다
	private static final String AGAIN_SQL = "SELECT EXISTS (SELECT 1 FROM returns t JOIN return_items x ON x.return_id = t.id "
			+ "WHERE x.order_item_id = ? AND t.kind = 'exchange' AND t.status <> 'rejected')";

	// 주문을 잠근 뒤 이 주문의 교환을 읽는다 — 반품 id·다른 주문의 교환 id 는 없는 것과 같은 404(PX-24)
	private static final String FIND = "SELECT t.status, t.new_variant_id, t.price_difference, x.order_item_id, x.quantity FROM returns t "
			+ "JOIN return_items x ON x.return_id = t.id WHERE t.id = ? AND t.order_id = ? AND t.kind = 'exchange'";

	// 완료의 Δ — 트리거로 고정된 칸이라 트랜잭션 전에 읽어 권한을 정한다. 없으면 권한보다 먼저 404(3-H2a 계획 해석 7)
	private static final String DIFF = "SELECT t.price_difference FROM returns t JOIN orders o ON o.id = t.order_id WHERE t.id = ? "
			+ "AND o.order_no = ? AND t.kind = 'exchange'";

	record ExchangeOption(UUID variantId, String optionLabel, long unitDifference, boolean inStock) {
	}

	record ExchangeInput(UUID orderItemId, Integer quantity, UUID variantId, String reason) {
	}

	record ExchangeAccepted(UUID returnId, long priceDifference) {
	}

	record ExchangeCompleted(UUID returnId, String orderStatus, @Schema(nullable = true) ReturnController.ReturnRefund refund) {
	}

	private record Item(UUID productId, UUID variantId, long priceDelta) {
	}

	private record Exchange(String status, UUID newVariantId, long priceDifference, UUID orderItemId, int quantity) {
	}

	private record Share(int n, int settled, long net) {
	}

	/** refundId 는 환불 행이 없으면(c = 0) null. */
	private record Made(UUID refundId, long amount) {
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final OperationLog operationLog;

	private final JsonMapper json;

	private final Refunds refunds;

	private final Reauth reauth;

	ExchangeController(JdbcClient jdbc, TransactionTemplate tx, OperationLog operationLog, JsonMapper json, Refunds refunds, Reauth reauth) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.operationLog = operationLog;
		this.json = json;
		this.refunds = refunds;
		this.reauth = reauth;
	}

	@PublicApi
	@GetMapping("/api/shop/orders/{orderNo}/items/{itemId}/exchange-options")
	@ApiResponse(responseCode = "200", description = "바꿀 수 있는 조합 — 같은 상품의 노출 조합(지금 조합 빼고, 상품이 숨김이면 빈 목록). unit_difference = 그 조합 차액 − 지금 조합 차액(지금 조합이 숨겨져도 셈한다), 품절은 in_stock false. 잠그지 않고 세션을 만들지 않는다")
	@ApiResponse(responseCode = "404", description = "주문·품목이 없음(남의 주문·grant 없는 비회원 주문·다른 주문의 품목·없는 번호·꼴이 아닌 번호가 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	List<ExchangeOption> options(@PathVariable String orderNo, @PathVariable UUID itemId, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		if (!PaymentController.ORDER_NO.matcher(orderNo).matches()) {
			throw new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND);
		}
		Item item = jdbc.sql(OWNED_ITEM)
			.params(orderNo, itemId, PaymentController.me(actor), PaymentController.grant(request))
			.query((rs, k) -> new Item(rs.getObject("product_id", UUID.class), rs.getObject("variant_id", UUID.class), rs.getLong("price_delta")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND));
		record Row(UUID id, Map<String, String> values, long priceDelta, int stock) {
		}
		List<Row> rows = jdbc.sql(CHOICES)
			.params(item.productId(), item.variantId())
			.query((rs, k) -> new Row(rs.getObject("id", UUID.class), json.readValue(rs.getString("option_values"), OPTION_VALUES),
					rs.getLong("price_delta"), rs.getInt("stock")))
			.list();
		if (rows.isEmpty()) {
			return List.of();
		}
		List<OptionGroup> groups = groups(item.productId());
		return rows.stream()
			.map(r -> new ExchangeOption(r.id(), Options.label(groups, r.values()), r.priceDelta() - item.priceDelta(), r.stock() > 0))
			.toList();
	}

	@PublicApi
	@PostMapping("/api/shop/orders/{orderNo}/exchanges")
	@ApiResponse(responseCode = "201", description = "교환 요청을 접수했다(주문은 교환접수). 차액(price_difference = (새 조합 차액 − 지금 조합 차액) × 수량, 음수면 수거 뒤 환불)은 지금 셈해 적고 새 조합 재고를 잡는다", content = @Content(schema = @Schema(implementation = ExchangeAccepted.class)))
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름(id 가 UUID 꼴이 아님 등)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "주문이 없음(남의 주문·grant 없는 비회원 주문·없는 번호·꼴이 아닌 번호·다른 주문의 품목·없거나 숨긴 조합·숨긴 상품이 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "배송 완료된 주문이 아님(구매확정은 다른 문구)·교환 기간이 지남·이미 처리 중인 요청이 있음·이미 교환한 품목·다른 상품의 조합", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "칸 오류(errors.items — 품목·조합 id·수량 1~999, errors.reason — 앞뒤 공백을 뗀 뒤 1~500자, errors.quantity — 남은 수량을 넘음, errors.variant_id — 지금 조합·재고 부족·더 비싼 옵션·차액이 너무 큼)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<ExchangeAccepted> request(@PathVariable String orderNo, @RequestBody ExchangeInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		Map<String, String> errors = new LinkedHashMap<>();
		Integer q = in.quantity();
		if (in.orderItemId() == null || in.variantId() == null || q == null || q < 1 || q > 999) {
			errors.put("items", PICK);
		}
		String reason = in.reason() == null ? "" : in.reason().strip();
		int n = reason.codePointCount(0, reason.length());
		if (n < 1 || n > 500) {
			errors.put("reason", Refunds.CLOSE_REASON);
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		Refunds.Owner owner = RefundController.owner(actor, request);
		ExchangeAccepted accepted;
		try {
			accepted = tx.execute(s -> {
				// ① 주문 잠금(소유권 술어) ② 상태·기간(P-511 과 같은 검사)
				Locked o = ReturnController.lock(jdbc, orderNo, owner);
				if (!o.status().equals("delivered")) {
					throw new Refused(HttpStatus.CONFLICT, o.status().equals("confirmed") ? CONFIRMED : NOT_DELIVERED);
				}
				int days = PolicyController.returnDays(jdbc);
				if (jdbc.sql(ReturnController.EXPIRED_SQL).params(days, o.id()).query(Boolean.class).single()) {
					throw new Refused(HttpStatus.CONFLICT, EXPIRED.formatted(days));
				}
				// ③ 품목은 이 주문 소속만 — 상품·조합 칸은 고정이라, 지금 조합 차액은 숨겨져도(⑥) 잠그지 않고 읽는다. 재교환 검사
				Item item = jdbc.sql("SELECT i.product_id, i.variant_id, v.price_delta FROM order_items i JOIN product_variants v ON v.id = i.variant_id "
						+ "WHERE i.id = ? AND i.order_id = ?")
					.params(in.orderItemId(), o.id())
					.query((rs, k) -> new Item(rs.getObject("product_id", UUID.class), rs.getObject("variant_id", UUID.class), rs.getLong("price_delta")))
					.optional()
					.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND));
				if (jdbc.sql(AGAIN_SQL).param(in.orderItemId()).query(Boolean.class).single()) {
					throw new Refused(HttpStatus.CONFLICT, AGAIN);
				}
				// ④ 새 조합: 없으면 404, 다른 상품이면 409, 지금 조합이면 422 → 상품 KEY SHARE → 조합 잠금 뒤 노출(404)
				UUID product = jdbc.sql("SELECT product_id FROM product_variants WHERE id = ?")
					.param(in.variantId())
					.query(UUID.class)
					.optional()
					.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND));
				if (!product.equals(item.productId())) {
					throw new Refused(HttpStatus.CONFLICT, OTHER_PRODUCT);
				}
				if (in.variantId().equals(item.variantId())) {
					throw new FieldErrors(Map.of("variant_id", SAME));
				}
				boolean shown = jdbc.sql("SELECT is_visible FROM products WHERE id = ? FOR KEY SHARE").param(product).query(Boolean.class).single();
				record Picked(boolean visible, long priceDelta, Map<String, String> values) {
				}
				Picked picked = jdbc.sql("SELECT is_visible, price_delta, option_values FROM product_variants WHERE id = ? FOR NO KEY UPDATE")
					.param(in.variantId())
					.query((rs, k) -> new Picked(rs.getBoolean("is_visible"), rs.getLong("price_delta"),
							json.readValue(rs.getString("option_values"), OPTION_VALUES)))
					.single();
				if (!shown || !picked.visible()) {
					throw new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND);
				}
				// ⑤ 품목 잠금, 남은 수량
				int remaining = jdbc.sql("SELECT quantity - settled_quantity FROM order_items WHERE id = ? FOR NO KEY UPDATE")
					.param(in.orderItemId())
					.query(Integer.class)
					.single();
				if (q > remaining) {
					throw new FieldErrors(Map.of("quantity", Refunds.REMAINING));
				}
				// ⑥ Δ = (새 차액 − 지금 차액) × q(PX-3)
				long diff = (picked.priceDelta() - item.priceDelta()) * q;
				if (Math.abs(diff) > Money.MAX_AMOUNT) {
					throw new FieldErrors(Map.of("variant_id", TOO_BIG));
				}
				if (diff > 0) {
					throw new FieldErrors(Map.of("variant_id", NOT_YET));
				}
				// ⑦ 재고 잡기 — 모자라면 CHECK(23514) ⑧ 행 둘 — 열린 건이 있으면 23505 ⑨ 전이
				jdbc.sql("UPDATE product_variants SET stock = stock - ? WHERE id = ?").params(q, in.variantId()).update();
				UUID created = jdbc.sql("INSERT INTO returns (order_id, kind, reason, new_variant_id, new_option_label, price_difference) "
						+ "VALUES (?, 'exchange', ?, ?, ?, ?) RETURNING id")
					.params(o.id(), reason, in.variantId(), Options.label(groups(product), picked.values()), diff)
					.query(UUID.class)
					.single();
				jdbc.sql("INSERT INTO return_items (return_id, order_item_id, quantity) VALUES (?, ?, ?)").params(created, in.orderItemId(), q)
					.update();
				ReturnController.move(jdbc, o.id(), OrderStatus.DELIVERED, OrderStatus.EXCHANGE_REQUESTED);
				return new ExchangeAccepted(created, diff);
			});
		}
		catch (DataAccessException e) {
			throw refused(e, "교환을 접수하지 못했습니다");
		}
		return ResponseEntity.status(HttpStatus.CREATED).body(accepted);
	}

	@AdminPermission(Permission.ORDER_RETURN)
	@PostMapping("/api/admin/shop/orders/{orderNo}/exchanges/{returnId}/collect")
	@ApiResponse(responseCode = "204", description = "수거를 확인했다(주문은 교환수거). 귀책·배송비를 적지 않는다. 같은 트랜잭션에 작업 로그", content = @Content)
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "order.return 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 주문·없는 교환·다른 주문의 교환·반품 id", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "교환 상태가 이미 바뀜(requested 가 아님)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> collect(@PathVariable String orderNo, @PathVariable UUID returnId, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		try {
			tx.executeWithoutResult(s -> {
				Locked o = ReturnController.lock(jdbc, orderNo, null);
				if (!find(returnId, o.id()).status().equals("requested")
						|| jdbc.sql("UPDATE returns SET status = 'collected', updated_at = now() WHERE id = ? AND status = 'requested'")
							.param(returnId)
							.update() != 1) {
					throw new Refused(HttpStatus.CONFLICT, CHANGED);
				}
				ReturnController.move(jdbc, o.id(), OrderStatus.EXCHANGE_REQUESTED, OrderStatus.EXCHANGE_COLLECTED);
				operationLog.recordInTx(actor, OperationLog.Action.ORDER_RETURN, orderNo, "교환 수거 확인 · " + ReturnController.id8(returnId),
						ClientIp.of(request));
			});
		}
		catch (DataAccessException e) {
			throw refused(e, "교환 수거 확인을 적지 못했습니다");
		}
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.ORDER_RETURN)
	@PostMapping("/api/admin/shop/orders/{orderNo}/exchanges/{returnId}/reject")
	@ApiResponse(responseCode = "204", description = "교환을 거부했다(잡은 재고를 풀고 주문은 배송완료로, 배송완료 시각 그대로). 같은 트랜잭션에 작업 로그", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "order.return 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 주문·없는 교환·다른 주문의 교환·반품 id", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "수거한 교환(거부할 수 없음)·교환 상태가 이미 바뀜", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "칸 오류 errors.reason(앞뒤 공백을 뗀 뒤 1~500자)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> reject(@PathVariable String orderNo, @PathVariable UUID returnId, @RequestBody RejectInput in,
			@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		String why = Refunds.closing(in.reason());
		try {
			tx.executeWithoutResult(s -> {
				// 행 비교-교환 → 재고 풀기 → 전이 → 기록(PX-8)
				Locked o = ReturnController.lock(jdbc, orderNo, null);
				Exchange x = find(returnId, o.id());
				if (x.status().equals("collected")) {
					throw new Refused(HttpStatus.CONFLICT, NO_REJECT);
				}
				if (jdbc.sql("UPDATE returns SET status = 'rejected', reject_reason = ?, updated_at = now() WHERE id = ? AND status = 'requested'")
					.params(why, returnId)
					.update() != 1) {
					throw new Refused(HttpStatus.CONFLICT, CHANGED);
				}
				jdbc.sql("UPDATE product_variants SET stock = stock + ? WHERE id = ?").params(x.quantity(), x.newVariantId()).update();
				ReturnController.move(jdbc, o.id(), OrderStatus.EXCHANGE_REQUESTED, OrderStatus.DELIVERED);
				operationLog.recordInTx(actor, OperationLog.Action.ORDER_RETURN, orderNo, "교환 거부 · " + ReturnController.id8(returnId),
						ClientIp.of(request));
			});
		}
		catch (DataAccessException e) {
			throw refused(e, "교환 거부를 적지 못했습니다");
		}
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.ORDER_RETURN)
	@PostMapping("/api/admin/shop/orders/{orderNo}/exchanges/{returnId}/complete")
	@ApiResponse(responseCode = "200", description = "교환을 마쳤다(주문은 교환발송, 교환 행은 수거 그대로). 차액이 음수면 그 품목 몫(할인후 금액 중 남은 몫)까지만 교환 차액 환불 행을 만들고 커밋 뒤 결제사로 보낸다(결과는 refund.result, 몫이 0 이면 refund null). 같은 트랜잭션에 작업 로그", content = @Content(schema = @Schema(implementation = ExchangeCompleted.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "order.return 권한 없음·차액이 음수인데 order.refund 권한 없음(환불 확정 권한이 없습니다)·재인증 필요(type urn:ondolithj:problem:reauth-required)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 주문·없는 교환·다른 주문의 교환·반품 id(권한 검사보다 먼저)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "수거 확인 전(requested)·교환 상태가 이미 바뀜·더 비싼 옵션으로의 교환(아직 처리하지 않음)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "detail 문구: 환불할 결제가 없음·환불 가능 금액을 넘음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "500", description = "결제사 결과를 기록하지 못함(완료는 커밋됨, 환불은 sent — 「다시 확인」)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ExchangeCompleted complete(@PathVariable String orderNo, @PathVariable UUID returnId, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		long diff = jdbc.sql(DIFF)
			.params(returnId, orderNo)
			.query(Long.class)
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND));
		// 음수 차액은 돈이 나간다 — 반품 정산과 같은 권한·재인증(PX-9)
		if (diff < 0) {
			if (!actor.covers(Set.of(Permission.ORDER_REFUND))) {
				throw new Refused(HttpStatus.FORBIDDEN, ReturnController.NO_REFUND);
			}
			reauth.require(request);
		}
		String ip = ClientIp.of(request);
		Made made;
		try {
			made = tx.execute(s -> {
				// ① 주문 잠금 → 상태. 교환 행은 collected 그대로라 같은 교환의 완료 둘은 주문 상태가 가른다(2.8 #4)
				Locked o = ReturnController.lock(jdbc, orderNo, null);
				Exchange x = find(returnId, o.id());
				if (x.status().equals("requested")) {
					throw new Refused(HttpStatus.CONFLICT, COLLECT_FIRST);
				}
				if (!x.status().equals("collected") || !o.status().equals("exchange_collected")) {
					throw new Refused(HttpStatus.CONFLICT, CHANGED);
				}
				// 3-H2a 는 Δ > 0 을 받지 않는다(I-1) — SQL 로 만든 행도 아무것도 쓰지 않고 돌려보낸다
				if (x.priceDifference() > 0) {
					throw new Refused(HttpStatus.CONFLICT, NOT_YET_COMPLETE);
				}
				UUID refund = null;
				long c = 0;
				if (x.priceDifference() < 0) {
					// ② 품목 잠금 → L → 몫 c = min(−Δ, 품목 몫)(PX-9 상한)
					Share sh = jdbc.sql("SELECT quantity, settled_quantity, line_amount - discount_amount AS net FROM order_items WHERE id = ? "
							+ "FOR NO KEY UPDATE")
						.param(x.orderItemId())
						.query((rs, k) -> new Share(rs.getInt("quantity"), rs.getInt("settled_quantity"), rs.getLong("net")))
						.single();
					long live = jdbc.sql(Refunds.LIVE).param(x.orderItemId()).query(Long.class).single();
					c = Math.min(-x.priceDifference(), Refunds.amount(sh.net(), sh.n(), sh.settled(), x.quantity(), live));
				}
				if (c > 0) {
					// ③ 결제 선점(넘치면 CHECK 23514·int 넘침 22003) → 환불 행(요청 키는 교환 id) → 품목 행 수량 0(PX-10)
					UUID payment = jdbc.sql(Refunds.LOCK_PAYMENT)
						.param(o.id())
						.query((rs, k) -> rs.getObject("id", UUID.class))
						.optional()
						.orElseThrow(() -> new Refused(HttpStatus.UNPROCESSABLE_ENTITY, Refunds.NO_PAYMENT));
					jdbc.sql("UPDATE payments SET refunded_amount = refunded_amount + ? WHERE id = ?").params(c, payment).update();
					refund = jdbc.sql("INSERT INTO refunds (order_id, payment_id, kind, requester, amount, reason, request_key, return_id) "
							+ "VALUES (?, ?, 'exchange', 'admin', ?, '', ?, ?) RETURNING id")
						.params(o.id(), payment, c, returnId.toString(), returnId)
						.query(UUID.class)
						.single();
					jdbc.sql("INSERT INTO refund_items (refund_id, order_item_id, quantity, amount) VALUES (?, ?, 0, ?)")
						.params(refund, x.orderItemId(), c)
						.update();
				}
				// ④ 전이 ⑤ 기록
				ReturnController.move(jdbc, o.id(), OrderStatus.EXCHANGE_COLLECTED, OrderStatus.EXCHANGE_SHIPPED);
				operationLog.recordInTx(actor, OperationLog.Action.ORDER_RETURN, orderNo, "교환 완료 Δ " + x.priceDifference() + " → exchange_shipped"
						+ (refund == null ? "" : " (환불 #" + ReturnController.id8(refund) + ")") + " · " + ReturnController.id8(returnId), ip);
				return new Made(refund, c);
			});
		}
		catch (DataAccessException e) {
			PSQLException x = e.getMostSpecificCause() instanceof PSQLException p ? p : null;
			String state = x == null ? null : x.getSQLState();
			String constraint = x == null || x.getServerErrorMessage() == null ? null : x.getServerErrorMessage().getConstraint();
			if ("22003".equals(state) || ("23514".equals(state) && "payments_refunded_check".equals(constraint))) {
				throw new Refused(HttpStatus.UNPROCESSABLE_ENTITY, Refunds.OVER);
			}
			throw refused(e, "교환 완료를 적지 못했습니다");
		}
		if (made.refundId() == null) {
			return new ExchangeCompleted(returnId, "exchange_shipped", null);
		}
		// ⑦ 커밋 뒤 보내기 — 기록(order.refund 「실행 #1」)은 send 가 한다(3-H1 해석 5)
		Refunds.Result r = RefundController.recorded(refunds.send(orderNo, made.refundId(), "requested", actor, ip));
		return new ExchangeCompleted(returnId, "exchange_shipped", new ReturnController.ReturnRefund(made.refundId(), r.status(), made.amount(),
				r.result()));
	}

	private Exchange find(UUID returnId, UUID orderId) {
		return jdbc.sql(FIND)
			.params(returnId, orderId)
			.query((rs, k) -> new Exchange(rs.getString("status"), rs.getObject("new_variant_id", UUID.class), rs.getLong("price_difference"),
					rs.getObject("order_item_id", UUID.class), rs.getInt("quantity")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND));
	}

	/** 상품의 옵션 그룹(sort_order 차례) — 라벨은 CartLines 꼴(Options.label). */
	private List<OptionGroup> groups(UUID productId) {
		List<OptionGroup> groups = new ArrayList<>();
		jdbc.sql("SELECT name, values FROM product_options WHERE product_id = ? ORDER BY sort_order")
			.param(productId)
			.query(rs -> {
				groups.add(new OptionGroup(rs.getString("name"), List.of(json.readValue(rs.getString("values"), String[].class))));
			});
		return groups;
	}

	/**
	 * 열린 건 둑(23505)은 409, 재고 CHECK(23514)는 errors.variant_id, 그 밖은 SQLState·제약 이름만 남기고 500 — 위반 메시지에 사유 글자가 든다.
	 */
	private static RuntimeException refused(DataAccessException e, String what) {
		PSQLException x = e.getMostSpecificCause() instanceof PSQLException p ? p : null;
		String state = x == null ? null : x.getSQLState();
		String constraint = x == null || x.getServerErrorMessage() == null ? null : x.getServerErrorMessage().getConstraint();
		if ("23505".equals(state) && "returns_order_open_key".equals(constraint)) {
			return new Refused(HttpStatus.CONFLICT, OPEN);
		}
		if ("23514".equals(state) && "product_variants_stock_check".equals(constraint)) {
			return new FieldErrors(Map.of("variant_id", NO_STOCK));
		}
		log.error("{}: SQLState={} 제약={}", what, state, constraint);
		return new IllegalStateException(what);
	}
}
