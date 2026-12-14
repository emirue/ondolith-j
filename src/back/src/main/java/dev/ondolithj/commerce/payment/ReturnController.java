package dev.ondolithj.commerce.payment;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.auth.Reauth;
import dev.ondolithj.commerce.order.OrderStatus;
import dev.ondolithj.commerce.order.PolicyController;
import dev.ondolithj.commerce.payment.RefundController.RefundItemInput;
import dev.ondolithj.commerce.payment.RefundController.RejectInput;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 반품(3-H 스펙 PH-1~17, 2.2~2.4). 손님 요청 P-511 은 배송완료 주문의 품목·수량(그중 교환 옵션 수량 — 3-H3 SP-1)과 사유만 받는다 — 금액·배송비·귀책·상태 칸은 실려 와도 읽지 않는다
 * (PH-3). 관리 셋(수거 확인·거부·정산)은 order.return, 정산만 order.refund + 재인증을 더 본다(PH-8). 모든 쓰기는 주문 행을 먼저 잡는다(잠금 순서
 * orders → returns → order_items → payments → refunds, 2.5). 재고는 건드리지 않는다(PH-13). 정산은 주문을 늘 delivered 로 옮긴다 — refunded 는
 * 3-G 종료 판정만 만든다(PH-10). public 인 까닭: orderview 의 주문 상세가 정산과 같은 금액 함수를 부른다(3-H 계획 해석 2).
 */
@RestController
public class ReturnController {

	private static final Logger log = LoggerFactory.getLogger(ReturnController.class);

	private static final String PROBLEM = "application/problem+json";

	static final String NOT_DELIVERED = "배송 완료된 주문만 반품을 요청할 수 있습니다";

	static final String CONFIRMED = "구매확정된 주문은 반품할 수 없습니다";

	static final String EXPIRED = "반품 기간(배송완료 후 %d일)이 지났습니다";

	static final String OPEN = "이미 처리 중인 반품이 있습니다";

	static final String FAULT = "구매자·판매자 중 하나를 고르세요";

	static final String FEE_OVER = "반품 배송비가 환불 금액 이상입니다 — 귀책과 반품 배송비 정책을 확인하세요";

	static final String CHANGED = "반품 상태가 이미 바뀌었습니다";

	static final String NO_REJECT = "수거한 반품은 거부할 수 없습니다";

	static final String SETTLE_FIRST = "수거 확인 후에 환불할 수 있습니다";

	static final String NO_REFUND = "환불 확정 권한이 없습니다";

	// PH-4: DB 시계로 배송완료 + 반품 기간을 넘었나. 배송완료 시각이 없으면(SQL 로만 생긴다) 받는다
	static final String EXPIRED_SQL = "SELECT coalesce(clock_timestamp() > delivered_at + make_interval(days => ?), false) "
			+ "FROM orders WHERE id = ?";

	/** 3-H3 SP-1: exchangedQuantity 는 quantity 가운데 교환 옵션 단위 수 — 생략하면 품목 잠금 뒤 교환 단위 먼저(min(q, x − sx))로 정한다. */
	record ReturnItemInput(UUID orderItemId, Integer quantity, @Schema(nullable = true) Integer exchangedQuantity) {
	}

	record ReturnInput(List<ReturnItemInput> items, String reason) {
	}

	record ReturnAccepted(UUID returnId) {
	}

	record CollectInput(String fault) {
	}

	record ReturnCollected(UUID returnId, String status, String feePolicy, long feeAmount) {
	}

	record ReturnRefund(UUID id, String status, long amount, @Schema(nullable = true) String result) {
	}

	record ReturnSettled(UUID returnId, String status, ReturnRefund refund) {
	}

	/** 반품 품목 하나의 환불 몫(배송비를 빼기 전 — refund_items.amount)과 그중 교환 옵션 단위 수(refund_items 에 옮겨 적는다, SP-6). */
	public record SettleLine(UUID orderItemId, int quantity, int exchangedQuantity, long amount) {
	}

	/** gross = 몫의 합, amount = 환불액(deduct 이고 gross > 0 이면 배송비를 뺀다). */
	public record Settlement(List<SettleLine> lines, long gross, long amount) {
	}

	record Locked(UUID id, String status) {
	}

	private record Line(UUID id, int quantity, int settled) {
	}

	private record Snapshot(String status, String feePolicy, long feeAmount) {
	}

	private record Share(UUID id, int n, int settled, long net, int q, int e) {
	}

	private record Made(UUID refundId, long amount) {
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final Refunds refunds;

	private final Reauth reauth;

	private final OperationLog operationLog;

	ReturnController(JdbcClient jdbc, TransactionTemplate tx, Refunds refunds, Reauth reauth, OperationLog operationLog) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.refunds = refunds;
		this.reauth = reauth;
		this.operationLog = operationLog;
	}

	/**
	 * 반품 몫(PH-8, 3-H3 SP-3 — 교환 단위 e 를 넣은 Refunds.amount): 품목마다 aᵢ, gross = Σaᵢ, amount = gross − (deduct 이고 gross > 0 이면
	 * feeAmount). 부르는 곳은 셋뿐이다 — 수거 확인의 422 판정, 정산(품목 잠금 뒤), 주문 상세의 collected 환불 예정액. 수거 뒤에는 장부가 얼어
	 * (PH-11) 셋이 같은 값을 본다.
	 */
	public static Settlement settlement(JdbcClient jdbc, UUID returnId, String feePolicy, long feeAmount) {
		List<Share> shares = jdbc.sql("SELECT i.id, i.quantity, i.settled_quantity, i.line_amount - i.discount_amount AS net, ri.quantity AS q, "
				+ "ri.exchanged_quantity AS e FROM return_items ri JOIN order_items i ON i.id = ri.order_item_id WHERE ri.return_id = ? ORDER BY i.id")
			.param(returnId)
			.query((rs, k) -> new Share(rs.getObject("id", UUID.class), rs.getInt("quantity"), rs.getInt("settled_quantity"), rs.getLong("net"),
					rs.getInt("q"), rs.getInt("e")))
			.list();
		List<SettleLine> lines = new ArrayList<>();
		long gross = 0;
		for (Share s : shares) {
			long a = Refunds.amount(s.net(), s.n(), s.settled(), s.q(), s.e(), Refunds.ledger(jdbc, s.id()));
			lines.add(new SettleLine(s.id(), s.q(), s.e(), a));
			gross += a;
		}
		return new Settlement(List.copyOf(lines), gross, gross - ("deduct".equals(feePolicy) && gross > 0 ? feeAmount : 0));
	}

	@PublicApi
	@PostMapping("/api/shop/orders/{orderNo}/returns")
	@ApiResponse(responseCode = "201", description = "반품 요청을 접수했다(주문은 반품접수). 환불은 관리자가 수거를 확인한 뒤 정산할 때 서버가 셈한다", content = @Content(schema = @Schema(implementation = ReturnAccepted.class)))
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름(품목 id 가 UUID 꼴이 아님 등)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "주문이 없음(남의 주문·grant 없는 비회원 주문·없는 번호·꼴이 아닌 번호·다른 주문의 품목이 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "배송 완료된 주문이 아님(구매확정은 다른 문구)·반품 기간이 지남·이미 처리 중인 반품이 있음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "칸 오류(errors.items — 교환 옵션 수량이 0~수량 밖·교환 옵션 또는 원래 옵션의 남은 수량을 넘음 포함, errors.reason — 앞뒤 공백을 뗀 뒤 1~500자)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<ReturnAccepted> request(@PathVariable String orderNo, @RequestBody ReturnInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		Map<String, String> errors = new LinkedHashMap<>();
		// 품목 칸은 P-507 과 같은 검사·글자(null 원소는 null 그대로 — badItems 가 PICK). 그 뒤에만 보낸 교환 옵션 수량 0~quantity
		if (Refunds.badItems(in.items() == null ? null
				: in.items().stream().map(i -> i == null ? null : new RefundItemInput(i.orderItemId(), i.quantity())).toList())) {
			errors.put("items", Refunds.PICK);
		}
		else if (in.items().stream()
			.anyMatch(i -> i.exchangedQuantity() != null && (i.exchangedQuantity() < 0 || i.exchangedQuantity() > i.quantity()))) {
			errors.put("items", Refunds.PICK);
		}
		String reason = in.reason() == null ? "" : in.reason().strip();
		int n = reason.codePointCount(0, reason.length());
		if (n < 1 || n > 500) {
			errors.put("reason", Refunds.CLOSE_REASON);
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		Map<UUID, ReturnItemInput> wanted = new LinkedHashMap<>();
		in.items().forEach(i -> wanted.put(i.orderItemId(), i));
		Refunds.Owner owner = RefundController.owner(actor, request);
		UUID id;
		try {
			id = tx.execute(s -> {
				// ① 주문 잠금(소유권 술어) ② 상태·기간
				Locked o = lock(jdbc, orderNo, owner);
				if (!o.status().equals("delivered")) {
					throw new Refused(HttpStatus.CONFLICT, o.status().equals("confirmed") ? CONFIRMED : NOT_DELIVERED);
				}
				int days = PolicyController.returnDays(jdbc);
				if (jdbc.sql(EXPIRED_SQL).params(days, o.id()).query(Boolean.class).single()) {
					throw new Refused(HttpStatus.CONFLICT, EXPIRED.formatted(days));
				}
				// ③ 이 주문 소속만, id 순으로 잠근다 — 하나라도 빠지면 없는 주문과 같은 404
				// ④ 교환 옵션·원래 옵션의 남은 수량(3-H3 SP-5 — 둘의 합이 q ≤ n − s). 생략한 e 는 교환 단위 먼저(SP-1)
				UUID[] ids = wanted.keySet().stream().sorted().toArray(UUID[]::new);
				List<Line> lines = jdbc.sql("SELECT id, quantity, settled_quantity FROM order_items WHERE order_id = ? AND id = ANY(?::uuid[]) "
						+ "ORDER BY id FOR NO KEY UPDATE")
					.params(o.id(), ids)
					.query((rs, k) -> new Line(rs.getObject("id", UUID.class), rs.getInt("quantity"), rs.getInt("settled_quantity")))
					.list();
				if (lines.size() != ids.length) {
					throw new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND);
				}
				Map<UUID, Integer> split = new LinkedHashMap<>();
				for (Line l : lines) {
					ReturnItemInput w = wanted.get(l.id());
					int q = w.quantity();
					Refunds.Ledger x = Refunds.ledger(jdbc, l.id());
					int left = x.exchanged() - x.sx();
					int e = w.exchangedQuantity() != null ? w.exchangedQuantity() : Math.min(q, left);
					if (e > left || q - e > (l.quantity() - x.exchanged()) - (l.settled() - x.sx())) {
						throw new FieldErrors(Map.of("items", Refunds.REMAINING));
					}
					split.put(l.id(), e);
				}
				// ⑤ 행 둘 ⑥ 전이
				UUID created = jdbc.sql("INSERT INTO returns (order_id, reason) VALUES (?, ?) RETURNING id")
					.params(o.id(), reason)
					.query(UUID.class)
					.single();
				for (Line l : lines) {
					jdbc.sql("INSERT INTO return_items (return_id, order_item_id, quantity, exchanged_quantity) VALUES (?, ?, ?, ?)")
						.params(created, l.id(), wanted.get(l.id()).quantity(), split.get(l.id()))
						.update();
				}
				move(jdbc, o.id(), OrderStatus.DELIVERED, OrderStatus.RETURN_REQUESTED);
				return created;
			});
		}
		catch (DataAccessException e) {
			throw refused(e, "반품을 접수하지 못했습니다");
		}
		return ResponseEntity.status(HttpStatus.CREATED).body(new ReturnAccepted(id));
	}

	@AdminPermission(Permission.ORDER_RETURN)
	@PostMapping("/api/admin/shop/orders/{orderNo}/returns/{returnId}/collect")
	@ApiResponse(responseCode = "200", description = "수거를 확인했다(주문은 반품수거). 귀책과 지금의 반품 배송비 정책(판매자 귀책이면 0)을 반품에 옮겨 적는다 — 정산은 이 값만 읽는다. 같은 트랜잭션에 작업 로그", content = @Content(schema = @Schema(implementation = ReturnCollected.class)))
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "order.return 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 주문·없는 반품·다른 주문의 반품", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "반품 상태가 이미 바뀜(requested 가 아님)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "칸 오류 errors.fault(buyer·seller), 또는 detail 문구: 차감할 반품 배송비가 환불 몫 이상", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ReturnCollected collect(@PathVariable String orderNo, @PathVariable UUID returnId, @RequestBody CollectInput in,
			@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		String fault = in.fault();
		if (!"buyer".equals(fault) && !"seller".equals(fault)) {
			throw new FieldErrors(Map.of("fault", FAULT));
		}
		try {
			return tx.execute(s -> {
				Locked o = lock(jdbc, orderNo, null);
				if (!snapshot(returnId, o.id()).status().equals("requested")) {
					throw new Refused(HttpStatus.CONFLICT, CHANGED);
				}
				PolicyController.ReturnFee fee = PolicyController.returnFee(jdbc);
				long amount = fault.equals("seller") ? 0 : fee.amount();
				// 수거 뒤에는 정산 말고 나갈 길이 없다 — 환불액이 0 이하가 될 반품은 여기서 막는다(PH-6). 품목은 잠그지 않는다(해석 6)
				long gross = settlement(jdbc, returnId, fee.policy(), amount).gross();
				if (fee.policy().equals("deduct") && gross > 0 && amount >= gross) {
					throw new Refused(HttpStatus.UNPROCESSABLE_ENTITY, FEE_OVER);
				}
				if (jdbc.sql("UPDATE returns SET status = 'collected', fault = ?, fee_policy = ?, fee_amount = ?, updated_at = now() "
						+ "WHERE id = ? AND status = 'requested'").params(fault, fee.policy(), amount, returnId).update() != 1) {
					throw new Refused(HttpStatus.CONFLICT, CHANGED);
				}
				move(jdbc, o.id(), OrderStatus.RETURN_REQUESTED, OrderStatus.RETURN_COLLECTED);
				operationLog.recordInTx(actor, OperationLog.Action.ORDER_RETURN, orderNo,
						"수거 확인 " + fault + " · " + fee.policy() + " " + amount + " · " + id8(returnId), ClientIp.of(request));
				return new ReturnCollected(returnId, "collected", fee.policy(), amount);
			});
		}
		catch (DataAccessException e) {
			throw refused(e, "수거 확인을 적지 못했습니다");
		}
	}

	@AdminPermission(Permission.ORDER_RETURN)
	@PostMapping("/api/admin/shop/orders/{orderNo}/returns/{returnId}/reject")
	@ApiResponse(responseCode = "204", description = "반품을 거부했다(주문은 배송완료로, 배송완료 시각 그대로). 같은 트랜잭션에 작업 로그", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "order.return 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 주문·없는 반품·다른 주문의 반품", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "수거한 반품(거부할 수 없음)·반품 상태가 이미 바뀜", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "칸 오류 errors.reason(앞뒤 공백을 뗀 뒤 1~500자)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> reject(@PathVariable String orderNo, @PathVariable UUID returnId, @RequestBody RejectInput in,
			@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		String why = Refunds.closing(in.reason());
		try {
			tx.executeWithoutResult(s -> {
				Locked o = lock(jdbc, orderNo, null);
				String status = snapshot(returnId, o.id()).status();
				if (status.equals("collected")) {
					throw new Refused(HttpStatus.CONFLICT, NO_REJECT);
				}
				if (jdbc.sql("UPDATE returns SET status = 'rejected', reject_reason = ?, updated_at = now() WHERE id = ? AND status = 'requested'")
					.params(why, returnId)
					.update() != 1) {
					throw new Refused(HttpStatus.CONFLICT, CHANGED);
				}
				move(jdbc, o.id(), OrderStatus.RETURN_REQUESTED, OrderStatus.DELIVERED);
				operationLog.recordInTx(actor, OperationLog.Action.ORDER_RETURN, orderNo, "거부 · " + id8(returnId), ClientIp.of(request));
			});
		}
		catch (DataAccessException e) {
			throw refused(e, "반품 거부를 적지 못했습니다");
		}
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.ORDER_RETURN)
	@PostMapping("/api/admin/shop/orders/{orderNo}/returns/{returnId}/settle")
	@ApiResponse(responseCode = "200", description = "정산했다 — 반품 환불 행을 만들고(주문은 배송완료로, 금액은 수거 때 옮겨 적은 배송비로 서버가 셈) 커밋 뒤 결제사로 보낸다(결과는 refund.result). 같은 트랜잭션에 작업 로그. 다 반품한 주문의 「환불」은 돈이 나간 기록(done)이 정한다", content = @Content(schema = @Schema(implementation = ReturnSettled.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "order.return 권한 없음·order.refund 권한 없음(환불 확정 권한이 없습니다)·재인증 필요(type urn:ondolithj:problem:reauth-required)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 주문·없는 반품·다른 주문의 반품", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "수거 확인 전(requested)·반품 상태가 이미 바뀜", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "detail 문구: 환불할 결제가 없음·환불 가능 금액을 넘음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "500", description = "결제사 결과를 기록하지 못함(정산은 커밋됨, 환불은 sent — 「다시 확인」)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ReturnSettled settle(@PathVariable String orderNo, @PathVariable UUID returnId, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		if (!actor.covers(Set.of(Permission.ORDER_REFUND))) {
			throw new Refused(HttpStatus.FORBIDDEN, NO_REFUND);
		}
		reauth.require(request);
		String ip = ClientIp.of(request);
		Made made;
		try {
			made = tx.execute(s -> {
				// ① 주문 잠금 ② 비교-교환 collected → settled
				Locked o = lock(jdbc, orderNo, null);
				Snapshot t = snapshot(returnId, o.id());
				if (t.status().equals("requested")) {
					throw new Refused(HttpStatus.CONFLICT, SETTLE_FIRST);
				}
				if (jdbc.sql("UPDATE returns SET status = 'settled', updated_at = now() WHERE id = ? AND status = 'collected'").param(returnId)
					.update() != 1) {
					throw new Refused(HttpStatus.CONFLICT, CHANGED);
				}
				// ③ 품목 잠금 ④ 몫(스냅샷만 — A-512 를 다시 읽지 않는다, PH-6) ⑤ settled_quantity
				jdbc.sql("SELECT i.id FROM order_items i JOIN return_items ri ON ri.order_item_id = i.id WHERE ri.return_id = ? ORDER BY i.id "
						+ "FOR NO KEY UPDATE OF i").param(returnId).query(UUID.class).list();
				Settlement st = settlement(jdbc, returnId, t.feePolicy(), t.feeAmount());
				for (SettleLine l : st.lines()) {
					jdbc.sql("UPDATE order_items SET settled_quantity = settled_quantity + ? WHERE id = ?").params(l.quantity(), l.orderItemId())
						.update();
				}
				// ⑥ 수거 확인이 막았고 그 뒤 장부가 얼어 있다 — 그래도 오면 되돌린다(검토 M-4)
				if (st.gross() > 0 && st.amount() <= 0) {
					throw new IllegalStateException("반품 환불액이 0 이하입니다: 반품=" + returnId);
				}
				// ⑦ 결제 ⑧ 선점 — 넘치면 CHECK(23514)·int 넘침(22003)
				UUID payment = jdbc.sql(Refunds.LOCK_PAYMENT)
					.param(o.id())
					.query((rs, k) -> rs.getObject("id", UUID.class))
					.optional()
					.orElseThrow(() -> new Refused(HttpStatus.UNPROCESSABLE_ENTITY, Refunds.NO_PAYMENT));
				jdbc.sql("UPDATE payments SET refunded_amount = refunded_amount + ? WHERE id = ?").params(st.amount(), payment).update();
				// ⑨ 환불 행 — 품목 몫은 배송비를 빼기 전(PH-9), 요청 키는 반품 id
				UUID refund = jdbc.sql("INSERT INTO refunds (order_id, payment_id, kind, requester, amount, reason, request_key, return_id) "
						+ "VALUES (?, ?, 'return', 'admin', ?, '', ?, ?) RETURNING id")
					.params(o.id(), payment, st.amount(), returnId.toString(), returnId)
					.query(UUID.class)
					.single();
				for (SettleLine l : st.lines()) {
					jdbc.sql("INSERT INTO refund_items (refund_id, order_item_id, quantity, exchanged_quantity, amount) VALUES (?, ?, ?, ?, ?)")
						.params(refund, l.orderItemId(), l.quantity(), l.exchangedQuantity(), l.amount())
						.update();
				}
				// ⑩ 늘 delivered(PH-10) ⑪ 기록
				move(jdbc, o.id(), OrderStatus.RETURN_COLLECTED, OrderStatus.DELIVERED);
				long deducted = st.gross() - st.amount();
				String fee = deducted > 0 ? " (배송비 " + deducted + " 차감)"
						: t.feePolicy().equals("separate") && t.feeAmount() > 0 ? " (배송비 " + t.feeAmount() + " 별도)" : "";
				operationLog.recordInTx(actor, OperationLog.Action.ORDER_RETURN, orderNo,
						"정산 " + st.amount() + fee + " → 환불 #" + id8(refund) + " · " + id8(returnId), ip);
				return new Made(refund, st.amount());
			});
		}
		catch (DataAccessException e) {
			PSQLException x = e.getMostSpecificCause() instanceof PSQLException p ? p : null;
			String state = x == null ? null : x.getSQLState();
			String constraint = x == null || x.getServerErrorMessage() == null ? null : x.getServerErrorMessage().getConstraint();
			if ("22003".equals(state) || ("23514".equals(state)
					&& ("payments_refunded_check".equals(constraint) || "order_items_settled_check".equals(constraint)))) {
				throw new Refused(HttpStatus.UNPROCESSABLE_ENTITY, Refunds.OVER);
			}
			throw refused(e, "반품을 정산하지 못했습니다");
		}
		// ⑬ 커밋 뒤 보내기 — 기록(order.refund 「실행 #1」)과 PG-14 는 send 가 한다(해석 5)
		Refunds.Result r = RefundController.recorded(refunds.send(orderNo, made.refundId(), "requested", actor, ip));
		return new ReturnSettled(returnId, "settled", new ReturnRefund(made.refundId(), r.status(), made.amount(), r.result()));
	}

	/** 주문을 잠근 뒤 이 주문의 반품을 읽는다. 없거나 다른 주문의 반품·교환(3-H2 PX-24)이면 같은 404. */
	private Snapshot snapshot(UUID returnId, UUID orderId) {
		return jdbc.sql("SELECT status, fee_policy, coalesce(fee_amount, 0) AS fee_amount FROM returns WHERE id = ? AND order_id = ? "
				+ "AND kind = 'return'")
			.params(returnId, orderId)
			.query((rs, k) -> new Snapshot(rs.getString("status"), rs.getString("fee_policy"), rs.getLong("fee_amount")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND));
	}

	/** 잠근 뒤 본 상태라 false 는 생기지 않는다. */
	static void move(JdbcClient jdbc, UUID orderId, OrderStatus from, OrderStatus to) {
		if (!OrderStatus.move(jdbc, orderId, from, to)) {
			throw new IllegalStateException("잠근 주문의 전이가 실패했습니다");
		}
	}

	static String id8(UUID id) {
		return id.toString().substring(0, 8);
	}

	/** 주문당 열린 반품 하나의 둑(23505)은 409, 그 밖은 SQLState·제약 이름만 남기고 500 — 위반 메시지에 사유 글자가 든다. */
	private static RuntimeException refused(DataAccessException e, String what) {
		PSQLException x = e.getMostSpecificCause() instanceof PSQLException p ? p : null;
		String state = x == null ? null : x.getSQLState();
		String constraint = x == null || x.getServerErrorMessage() == null ? null : x.getServerErrorMessage().getConstraint();
		if ("23505".equals(state) && "returns_order_open_key".equals(constraint)) {
			return new Refused(HttpStatus.CONFLICT, OPEN);
		}
		log.error("{}: SQLState={} 제약={}", what, state, constraint);
		return new IllegalStateException(what);
	}

	/** 주문 행 잠금. 손님은 소유권 술어, 관리(owner null)는 번호만. 꼴이 아니거나 없으면 같은 404. */
	static Locked lock(JdbcClient jdbc, String orderNo, Refunds.Owner owner) {
		if (orderNo == null || !PaymentController.ORDER_NO.matcher(orderNo).matches()) {
			throw new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND);
		}
		var sql = owner == null ? jdbc.sql(Refunds.LOCK_ADMIN).param(orderNo)
				: jdbc.sql(PaymentController.LOCK_ORDER).params(orderNo, owner.userId(), owner.grant());
		return sql.query((rs, k) -> new Locked(rs.getObject("id", UUID.class), rs.getString("status")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND));
	}
}
