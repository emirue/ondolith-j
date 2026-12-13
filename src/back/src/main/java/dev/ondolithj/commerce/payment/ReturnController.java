package dev.ondolithj.commerce.payment;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.commerce.order.OrderStatus;
import dev.ondolithj.commerce.order.PolicyController;
import dev.ondolithj.commerce.payment.RefundController.RefundItemInput;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.Refused;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
 * 반품(3-H 스펙 PH-1~17, 2.2~2.4). 손님 요청 P-511 은 배송완료 주문의 품목·수량과 사유만 받는다 — 금액·배송비·귀책·상태 칸은 실려 와도 읽지 않는다
 * (PH-3). 모든 쓰기는 주문 행을 먼저 잡는다(잠금 순서 orders → returns → order_items → payments → refunds, 2.5). 재고는 건드리지 않는다(PH-13).
 * public 인 까닭: orderview 의 주문 상세가 정산과 같은 금액 함수를 부른다(3-H 계획 해석 2).
 */
@RestController
public class ReturnController {

	private static final Logger log = LoggerFactory.getLogger(ReturnController.class);

	private static final String PROBLEM = "application/problem+json";

	static final String NOT_DELIVERED = "배송 완료된 주문만 반품을 요청할 수 있습니다";

	static final String CONFIRMED = "구매확정된 주문은 반품할 수 없습니다";

	static final String EXPIRED = "반품 기간(배송완료 후 %d일)이 지났습니다";

	static final String OPEN = "이미 처리 중인 반품이 있습니다";

	// PH-4: DB 시계로 배송완료 + 반품 기간을 넘었나. 배송완료 시각이 없으면(SQL 로만 생긴다) 받는다
	private static final String EXPIRED_SQL = "SELECT coalesce(clock_timestamp() > delivered_at + make_interval(days => ?), false) "
			+ "FROM orders WHERE id = ?";

	record ReturnInput(List<RefundItemInput> items, String reason) {
	}

	record ReturnAccepted(UUID returnId) {
	}

	private record Locked(UUID id, String status) {
	}

	private record Line(UUID id, int quantity, int settled) {
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	ReturnController(JdbcClient jdbc, TransactionTemplate tx) {
		this.jdbc = jdbc;
		this.tx = tx;
	}

	@PublicApi
	@PostMapping("/api/shop/orders/{orderNo}/returns")
	@ApiResponse(responseCode = "201", description = "반품 요청을 접수했다(주문은 반품접수). 환불은 관리자가 수거를 확인한 뒤 정산할 때 서버가 셈한다", content = @Content(schema = @Schema(implementation = ReturnAccepted.class)))
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름(품목 id 가 UUID 꼴이 아님 등)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "주문이 없음(남의 주문·grant 없는 비회원 주문·없는 번호·꼴이 아닌 번호·다른 주문의 품목이 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "배송 완료된 주문이 아님(구매확정은 다른 문구)·반품 기간이 지남·이미 처리 중인 반품이 있음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "칸 오류(errors.items — 남은 수량을 넘음 포함, errors.reason — 앞뒤 공백을 뗀 뒤 1~500자)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<ReturnAccepted> request(@PathVariable String orderNo, @RequestBody ReturnInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		Map<String, String> errors = new LinkedHashMap<>();
		if (Refunds.badItems(in.items())) {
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
		Map<UUID, Integer> wanted = new LinkedHashMap<>();
		in.items().forEach(i -> wanted.put(i.orderItemId(), i.quantity()));
		Refunds.Owner owner = RefundController.owner(actor, request);
		UUID id;
		try {
			id = tx.execute(s -> {
				// ① 주문 잠금(소유권 술어) ② 상태·기간
				Locked o = lock(orderNo, owner);
				if (!o.status().equals("delivered")) {
					throw new Refused(HttpStatus.CONFLICT, o.status().equals("confirmed") ? CONFIRMED : NOT_DELIVERED);
				}
				int days = PolicyController.returnDays(jdbc);
				if (jdbc.sql(EXPIRED_SQL).params(days, o.id()).query(Boolean.class).single()) {
					throw new Refused(HttpStatus.CONFLICT, EXPIRED.formatted(days));
				}
				// ③ 이 주문 소속만, id 순으로 잠근다 — 하나라도 빠지면 없는 주문과 같은 404 ④ 남은 수량
				UUID[] ids = wanted.keySet().stream().sorted().toArray(UUID[]::new);
				List<Line> lines = jdbc.sql("SELECT id, quantity, settled_quantity FROM order_items WHERE order_id = ? AND id = ANY(?::uuid[]) "
						+ "ORDER BY id FOR NO KEY UPDATE")
					.params(o.id(), ids)
					.query((rs, k) -> new Line(rs.getObject("id", UUID.class), rs.getInt("quantity"), rs.getInt("settled_quantity")))
					.list();
				if (lines.size() != ids.length) {
					throw new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND);
				}
				for (Line l : lines) {
					if (wanted.get(l.id()) > l.quantity() - l.settled()) {
						throw new FieldErrors(Map.of("items", Refunds.REMAINING));
					}
				}
				// ⑤ 행 둘 ⑥ 전이
				UUID created = jdbc.sql("INSERT INTO returns (order_id, reason) VALUES (?, ?) RETURNING id")
					.params(o.id(), reason)
					.query(UUID.class)
					.single();
				for (Line l : lines) {
					jdbc.sql("INSERT INTO return_items (return_id, order_item_id, quantity) VALUES (?, ?, ?)")
						.params(created, l.id(), wanted.get(l.id()))
						.update();
				}
				if (!OrderStatus.move(jdbc, o.id(), OrderStatus.DELIVERED, OrderStatus.RETURN_REQUESTED)) {
					throw new IllegalStateException("잠근 주문의 전이가 실패했습니다");
				}
				return created;
			});
		}
		catch (DataAccessException e) {
			throw refused(e, "반품을 접수하지 못했습니다");
		}
		return ResponseEntity.status(HttpStatus.CREATED).body(new ReturnAccepted(id));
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
	private Locked lock(String orderNo, Refunds.Owner owner) {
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
