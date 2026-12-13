package dev.ondolithj.commerce.order;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.commerce.orderview.Carrier;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.Refused;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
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
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리 주문 전이 A-506·송장 A-510(3-F 스펙 PF-9~11·14·21, 2.1·2.5, 3-H2 PX-14·15). 짝은 서버 표의 셋뿐이고, 모든 쓰기는 주문 행 잠금 → 지금 상태 = from 확인 →
 * OrderStatus.move 차례다 — 진 쪽은 409 이고 앞사람 값을 덮지 않는다. 기록은 같은 트랜잭션(recordInTx)이라 실패하면 전이·송장도 되돌린다.
 * 배송중 전이는 송장 첫 입력만 일으킨다(PF-10). orders.delivered_at 을 적는 곳은 여기 하나다(PF-14). 재인증 없음(원문 15 5.3-1).
 */
@RestController
class OrderAdminController {

	private static final String PROBLEM = "application/problem+json";

	/** ApiErrors 의 경로 형식 불량 404 와 같은 글자(PaymentController.NOT_FOUND 와 같다 — 패키지가 달라 상수를 둔다). */
	static final String NOT_FOUND = "찾을 수 없습니다";

	static final String CHANGED = "주문 상태가 이미 바뀌었습니다. 새로 고친 뒤 다시 확인하세요";

	/** PaymentController.ORDER_NO 와 같은 글자. */
	static final Pattern ORDER_NO = Pattern.compile("^[0-9]{8}-[34679ACDEFGHJKMNPQRTUVWXY]{10}$");

	/** V26 shipments_tracking_no_check 와 같은 글자. */
	static final Pattern TRACKING_NO = Pattern.compile("^[0-9A-Za-z-]{1,64}$");

	/** A-506 이 일으키는 짝(PF-9). 배송준비 → 배송중은 A-510 만(PF-10), 취소·환불·반품은 3-G·3-H. 교환품 도착은 교환 송장이 있어야 한다(3-H2 PX-15). */
	private static final Set<List<String>> PAIRS = Set.of(List.of("paid", "preparing"), List.of("in_transit", "delivered"),
			List.of("exchange_shipped", "delivered"));

	static final String NO_EXCHANGE_SHIPMENT = "교환품 송장을 먼저 넣으세요";

	private static final String LOCK = "SELECT id, status FROM orders WHERE order_no = ? FOR NO KEY UPDATE";

	record TransitionInput(String from, String to) {
	}

	/** status 는 받으려는 칸이 아니라 실리면 422 로 거절하려는 칸이다(원문 19 A-510 「무시가 아니라 거부」). */
	record ShipmentInput(String from, String carrier, String trackingNo, @Schema(hidden = true) String status) {
	}

	private record Locked(UUID id, String status) {
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final OperationLog operationLog;

	OrderAdminController(JdbcClient jdbc, TransactionTemplate tx, OperationLog operationLog) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.operationLog = operationLog;
	}

	@AdminPermission(Permission.ORDER_UPDATE)
	@PostMapping("/api/admin/shop/orders/{orderNo}/transition")
	@ApiResponse(responseCode = "204", description = "전이했다(배송완료면 delivered_at 도, 교환품 도착이면 교환 행도 정산). 같은 트랜잭션에 작업 로그", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "order.update 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 주문·주문번호 꼴이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "지금 상태가 from 과 다름(다른 관리자가 먼저 바꿈)·교환품 도착인데 교환 송장이 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "errors.to — 짝이 paid → preparing·in_transit → delivered·exchange_shipped → delivered 가 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> transition(@PathVariable String orderNo, @RequestBody TransitionInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		// 짝은 질의 전에 본다(없는 번호여도 422)
		if (!PAIRS.contains(Arrays.asList(in.from(), in.to()))) {
			throw new FieldErrors(Map.of("to", "이 화면에서 바꿀 수 없는 상태입니다"));
		}
		OrderStatus from = status(in.from());
		OrderStatus to = status(in.to());
		String ip = ClientIp.of(request);
		tx.executeWithoutResult(s -> {
			Locked o = lock(orderNo, in.from());
			if (from == OrderStatus.EXCHANGE_SHIPPED) {
				// PX-15: 교환 행 → 그 송장 → 교환 행 settled(교환의 settled = 교환품 도착 — PX-6)
				UUID x = exchange(o);
				if (!jdbc.sql("SELECT EXISTS (SELECT 1 FROM shipments WHERE return_id = ?)").param(x).query(Boolean.class).single()) {
					throw new Refused(HttpStatus.CONFLICT, NO_EXCHANGE_SHIPMENT);
				}
				if (jdbc.sql("UPDATE returns SET status = 'settled', updated_at = now() WHERE id = ? AND status = 'collected'").param(x).update() != 1) {
					throw new IllegalStateException("잠근 주문의 교환 행이 수거 상태가 아닙니다");
				}
			}
			move(o, from, to);
			if (to == OrderStatus.DELIVERED) {
				// move 와 같은 트랜잭션의 now() — updated_at 과 같은 시각이다
				jdbc.sql("UPDATE orders SET delivered_at = now() WHERE id = ?").param(o.id()).update();
			}
			operationLog.recordInTx(actor, OperationLog.Action.ORDER_TRANSITION, orderNo, in.from() + " → " + in.to(), ip);
		});
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.ORDER_UPDATE)
	@PostMapping("/api/admin/shop/orders/{orderNo}/shipment")
	@ApiResponse(responseCode = "204", description = "from = preparing 이면 송장을 넣고 배송중으로, from = in_transit 이면 송장을 고친다(발송 시각 그대로), from = exchange_shipped 면 교환 송장을 넣거나 고친다(주문 상태 그대로). 같은 트랜잭션에 작업 로그(송장은 끝 4자만)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "order.update 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 주문·주문번호 꼴이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "지금 상태가 from 과 다름(다른 관리자가 먼저 바꿈 — 앞사람 송장을 덮지 않는다)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.from(preparing·in_transit·exchange_shipped 만)·errors.carrier(목록 밖)·errors.tracking_no(앞뒤 공백을 뗀 뒤 영문·숫자·- 1~64자)·errors.status(상태 칸이 실림)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> shipment(@PathVariable String orderNo, @RequestBody ShipmentInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		Map<String, String> errors = new LinkedHashMap<>();
		if (in.status() != null) {
			errors.put("status", "상태는 이 화면에서 정하지 않습니다");
		}
		boolean first = "preparing".equals(in.from());
		boolean swap = "exchange_shipped".equals(in.from());
		if (!first && !swap && !"in_transit".equals(in.from())) {
			errors.put("from", "첫 입력은 배송 준비, 수정은 배송 중, 교환 송장은 교환 발송에서만 됩니다");
		}
		if (Carrier.of(in.carrier()).isEmpty()) {
			errors.put("carrier", "지원하지 않는 택배사입니다");
		}
		String no = in.trackingNo() == null ? "" : in.trackingNo().strip();
		if (!TRACKING_NO.matcher(no).matches()) {
			errors.put("tracking_no", "영문·숫자·- 만 64자까지 쓸 수 있습니다");
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		// 송장 전체는 기록에 싣지 않는다 — log.view 는 order.view 가 없는 사람에게도 줄 수 있다(원문 13 「송장번호는 개인정보 조회 열쇠」)
		String masked = in.carrier() + " ****" + no.substring(Math.max(0, no.length() - 4));
		String ip = ClientIp.of(request);
		tx.executeWithoutResult(s -> {
			Locked o = lock(orderNo, in.from());
			if (first) {
				jdbc.sql("INSERT INTO shipments (order_id, carrier, tracking_no) VALUES (?, ?, ?)").params(o.id(), in.carrier(), no).update();
				move(o, OrderStatus.PREPARING, OrderStatus.IN_TRANSIT);
				operationLog.recordInTx(actor, OperationLog.Action.ORDER_SHIPMENT, orderNo, masked + " (preparing → in_transit)", ip);
			}
			else if (swap) {
				// PX-14: 교환 건당 송장 하나 — 있으면 고치고 없으면 넣는다. 주문 상태는 그대로
				UUID x = exchange(o);
				boolean fix = jdbc.sql("UPDATE shipments SET carrier = ?, tracking_no = ?, updated_at = now() WHERE return_id = ?")
					.params(in.carrier(), no, x)
					.update() == 1;
				if (!fix) {
					jdbc.sql("INSERT INTO shipments (order_id, kind, return_id, carrier, tracking_no) VALUES (?, 'exchange', ?, ?, ?)")
						.params(o.id(), x, in.carrier(), no)
						.update();
				}
				operationLog.recordInTx(actor, OperationLog.Action.ORDER_SHIPMENT, orderNo, "교환 " + masked + (fix ? " 수정" : ""), ip);
			}
			else {
				int n = jdbc.sql("UPDATE shipments SET carrier = ?, tracking_no = ?, updated_at = now() WHERE order_id = ? AND kind = 'initial'")
					.params(in.carrier(), no, o.id())
					.update();
				// 배송중인데 송장이 없는 행은 SQL 로만 생긴다
				if (n != 1) {
					throw new IllegalStateException("배송중 주문의 최초 송장이 " + n + "행입니다");
				}
				operationLog.recordInTx(actor, OperationLog.Action.ORDER_SHIPMENT, orderNo, masked + " 수정", ip);
			}
		});
		return ResponseEntity.noContent().build();
	}

	/** 주문 행을 잠그고(없거나 꼴 불량이면 404) 지금 상태가 from 인지 본다(아니면 409). */
	private Locked lock(String orderNo, String from) {
		if (!ORDER_NO.matcher(orderNo).matches()) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		Locked o = jdbc.sql(LOCK)
			.param(orderNo)
			.query((rs, n) -> new Locked(rs.getObject("id", UUID.class), rs.getString("status")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
		if (!o.status().equals(from)) {
			throw new Refused(HttpStatus.CONFLICT, CHANGED);
		}
		return o;
	}

	/** 교환발송 주문의 수거한 교환 행(열린 색인 returns_order_open_key 로 하나). 없는 것은 SQL 로만 생긴다. */
	private UUID exchange(Locked o) {
		return jdbc.sql("SELECT id FROM returns WHERE order_id = ? AND kind = 'exchange' AND status = 'collected'")
			.param(o.id())
			.query(UUID.class)
			.optional()
			.orElseThrow(() -> new IllegalStateException("교환발송 주문에 수거한 교환 행이 없습니다"));
	}

	/** 잠근 행의 상태가 from 이므로 비교-교환은 늘 한 행이다 — 아니면 코드 결함이다. */
	private void move(Locked o, OrderStatus from, OrderStatus to) {
		if (!OrderStatus.move(jdbc, o.id(), from, to)) {
			throw new IllegalStateException(from + " → " + to + " 가 잠근 행에서 0행입니다");
		}
	}

	private static OrderStatus status(String code) {
		return Arrays.stream(OrderStatus.values()).filter(x -> x.code().equals(code)).findFirst().orElseThrow();
	}
}
