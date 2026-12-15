package dev.ondolithj.commerce.order;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.commerce.Money;
import dev.ondolithj.commerce.catalog.StockController;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.SiteName;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * A-516 피킹 대조(3-I 스펙 PI-8·9). 서버는 아무 행도 바꾸지 않는다 — 센 수량은 화면이 들고 다닌다(서버에 두면 두 사람이 서로 덮어쓴다).
 * 쓰는 행이 없어 잠그지 않고 트랜잭션도 열지 않는다. 식별은 StockController.exact(정확 일치)만 쓴다. 거부(④~⑦)와 완료만 기록하고, 기록은 따로다
 * — 상태를 바꾸지 않는 동작이라 CQ13 의 「돈·재고 동작」 밖이다.
 */
@RestController
class PickController {

	private static final String PROBLEM = "application/problem+json";

	static final String NOT_PICKABLE = "피킹할 수 있는 주문이 아닙니다";

	static final String NOT_IN_ORDER = "이 주문에 없는 상품입니다";

	static final String AMBIGUOUS = "여러 상품에 해당하는 코드입니다. QR로 다시 스캔하세요";

	static final String RECOUNT = "주문 품목이 바뀌었습니다. 처음부터 다시 세세요";

	/** quantity = 남은 수량(주문 수량 − 환불·반품으로 정산한 수량). */
	record PickLine(UUID variantId, String productName, String optionLabel, int quantity) {
	}

	record PickList(List<PickLine> lines) {
	}

	/** counted 는 화면이 들고 다니는 센 수량. 수는 숫자 꼴로 받아 정수만 통과시킨다(Jackson 3 이 1.5 를 1 로 자른다 — MenusController). */
	record PickInput(String code, @Schema(implementation = Integer.class, nullable = true) BigDecimal quantity,
			@Schema(additionalPropertiesSchema = Integer.class) Map<UUID, BigDecimal> counted) {
	}

	record PickResult(Map<UUID, Integer> counted, boolean complete) {
	}

	/** 조합마다 남은 수량이 0 보다 큰 줄, 주문에 담긴 차례. 한 주문에 같은 조합 행이 둘일 수 있어(DB 제약 없음) 묶는다. */
	private static final String LINES = "SELECT i.variant_id, min(i.product_name) AS product_name, min(i.option_label) AS option_label, "
			+ "sum(i.quantity - i.settled_quantity)::int AS quantity FROM order_items i WHERE i.order_id = ? GROUP BY i.variant_id "
			+ "HAVING sum(i.quantity - i.settled_quantity) > 0 ORDER BY min(i.created_at), i.variant_id";

	private final JdbcClient jdbc;

	private final OperationLog operationLog;

	PickController(JdbcClient jdbc, OperationLog operationLog) {
		this.jdbc = jdbc;
		this.operationLog = operationLog;
	}

	@AdminPermission(Permission.ORDER_UPDATE)
	@GetMapping("/api/admin/shop/orders/{orderNo}/pick")
	@ApiResponse(responseCode = "200", description = "남은 수량이 있는 품목(조합마다 한 줄). 아무 행도 바꾸지 않는다")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "order.update 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 주문·주문번호 꼴이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "결제 완료·배송 준비가 아닌 주문", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	PickList list(@PathVariable String orderNo) {
		return new PickList(lines(order(orderNo)));
	}

	@AdminPermission(Permission.ORDER_UPDATE)
	@PostMapping("/api/admin/shop/orders/{orderNo}/pick")
	@ApiResponse(responseCode = "200", description = "스캔 한 번. 코드가 조합 하나에 정확히 맞고 남은 수량 안이면 센 수량에 더해 돌려준다. 모두 세면 complete 이고 그때만 작업 로그 한 줄. 아무 행도 바꾸지 않는다")
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름·counted 키가 UUID 가 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "order.update 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 주문·주문번호 꼴이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "결제 완료·배송 준비가 아닌 주문(칸 검사보다 먼저)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "칸 오류 errors.code(1~200자·NUL 없음)·errors.quantity(정수 1~999)·errors.counted(목록 밖 조합·0~남은 수량 밖 — 처음부터 다시 센다)는 기록하지 않는다. 맞는 조합 없음·여러 조합·주문 밖 조합·남은 수량 초과는 detail 이고 작업 로그를 남긴다", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	PickResult scan(@PathVariable String orderNo, @RequestBody PickInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		List<PickLine> lines = lines(order(orderNo));
		Map<UUID, Integer> left = new HashMap<>();
		lines.forEach(l -> left.put(l.variantId(), l.quantity()));
		Map<String, String> errors = new HashMap<>();
		String code = SiteName.strip(in.code());
		if (code.isEmpty()) {
			errors.put("code", "코드를 넣으세요");
		}
		else if (code.length() > 200) {
			errors.put("code", "200자 이하");
		}
		// PostgreSQL text 는 NUL 을 받지 않아 바인드가 500 이 된다
		else if (code.indexOf('\0') >= 0) {
			errors.put("code", "쓸 수 없는 문자가 있습니다");
		}
		BigDecimal q = in.quantity() == null ? BigDecimal.ONE : in.quantity();
		Money.priceError(q, 1, 999).ifPresent(m -> errors.put("quantity", m));
		Map<UUID, BigDecimal> raw = in.counted() == null ? Map.of() : in.counted();
		// 꾸민 입력이거나 그 사이 환불로 남은 수량이 줄었다 — 화면은 처음부터 다시 센다
		if (raw.entrySet().stream().anyMatch(e -> !left.containsKey(e.getKey())
				|| Money.priceError(e.getValue(), 0, left.get(e.getKey())).isPresent())) {
			errors.put("counted", RECOUNT);
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		Map<UUID, Integer> counted = new LinkedHashMap<>();
		raw.forEach((k, v) -> counted.put(k, v.intValueExact()));
		int quantity = q.intValueExact();
		String ip = ClientIp.of(request);
		List<UUID> found = StockController.exact(jdbc, code);
		if (found.isEmpty()) {
			throw refuse(actor, orderNo, NOT_IN_ORDER, code, ip);
		}
		if (found.size() > 1) {
			throw refuse(actor, orderNo, AMBIGUOUS, code, ip);
		}
		UUID variant = found.get(0);
		Integer remaining = left.get(variant);
		if (remaining == null) {
			String name = jdbc.sql("SELECT p.name FROM product_variants v JOIN products p ON p.id = v.product_id WHERE v.id = ?")
				.param(variant)
				.query(String.class)
				.single();
			throw refuse(actor, orderNo, NOT_IN_ORDER + ": " + name, code, ip);
		}
		int already = counted.getOrDefault(variant, 0);
		// 뺄셈 꼴로 견준다(86 5.18 — 덧셈 넘침)
		if (quantity > remaining - already) {
			throw refuse(actor, orderNo, "주문 수량(" + remaining + "개)을 넘었습니다", code, ip);
		}
		counted.put(variant, already + quantity);
		boolean complete = lines.stream().allMatch(l -> counted.getOrDefault(l.variantId(), 0) == l.quantity());
		if (complete) {
			operationLog.record(actor, Action.ORDER_PICK, orderNo, "피킹 대조 완료", ip);
		}
		return new PickResult(counted, complete);
	}

	/** 주문 id. 번호 꼴이 아니거나 없으면 404, 결제 완료·배송 준비가 아니면 409. 쓰는 행이 없어 잠그지 않는다. */
	private UUID order(String orderNo) {
		if (!OrderAdminController.ORDER_NO.matcher(orderNo).matches()) {
			throw new Refused(HttpStatus.NOT_FOUND, OrderAdminController.NOT_FOUND);
		}
		record Row(UUID id, String status) {
		}
		Row o = jdbc.sql("SELECT id, status FROM orders WHERE order_no = ?")
			.param(orderNo)
			.query((rs, n) -> new Row(rs.getObject("id", UUID.class), rs.getString("status")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, OrderAdminController.NOT_FOUND));
		if (!List.of("paid", "preparing").contains(o.status())) {
			throw new Refused(HttpStatus.CONFLICT, NOT_PICKABLE);
		}
		return o.id();
	}

	private List<PickLine> lines(UUID orderId) {
		return jdbc.sql(LINES)
			.param(orderId)
			.query((rs, n) -> new PickLine(rs.getObject("variant_id", UUID.class), rs.getString("product_name"),
					rs.getString("option_label"), rs.getInt("quantity")))
			.list();
	}

	/** ④~⑦: 거부를 기록하고(따로 — 실패해도 거부는 그대로) 422 detail 을 돌려준다. */
	private Refused refuse(Actor actor, String orderNo, String message, String code, String ip) {
		operationLog.record(actor, Action.ORDER_PICK, orderNo, "피킹 거부 · " + message + " · " + code, ip);
		return new Refused(HttpStatus.UNPROCESSABLE_ENTITY, message);
	}
}
