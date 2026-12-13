package dev.ondolithj.commerce.payment;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.commerce.order.OrderStatus;
import dev.ondolithj.commerce.payment.RefundController.CancelInput;
import dev.ondolithj.commerce.payment.RefundController.RefundInput;
import dev.ondolithj.commerce.payment.RefundController.RefundItemInput;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.Refused;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.postgresql.util.PSQLException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 취소·환불(3-G 스펙 2.3·2.4, PG-3·7~11·14·17). 모든 쓰기는 주문 행을 먼저 잡는다 — 잠금 순서 orders → products → product_variants →
 * order_items → payments → refunds(2.6). 선점 두 칸(refunded_amount·settled_quantity)은 더하고 빼기만 하고, 넘침은 DB CHECK 가 둑이다(PG-8).
 * PG 를 부르는 send 는 Task 2 가 붙인다 — 여기 쓰기는 모두 PG 호출 전에 커밋된다.
 */
@Component
class Refunds {

	private static final Logger log = LoggerFactory.getLogger(Refunds.class);

	static final String NOT_CANCELLABLE = "배송이 시작된 주문은 취소할 수 없습니다 — 부분 환불을 요청하세요";

	static final String ALREADY_CANCELLED = "이미 취소된 주문입니다";

	static final String NOT_PAID = "결제가 끝나지 않은 주문입니다 — 기한이 지나면 자동으로 취소됩니다";

	// 스펙이 정하지 않은 글자(해석 7) — 확정·환불 끝·결제 실패 주문의 접수
	static final String NOT_REFUNDABLE = "환불을 요청할 수 없는 주문입니다";

	static final String OVER = "환불 가능 금액을 넘었습니다";

	static final String NO_PAYMENT = "환불할 결제가 없습니다";

	static final String CANCEL_PATH = "배송 전·취소된 주문의 환불에는 주문 취소 권한도 필요합니다";

	static final String MERGED = "전체 취소에 합쳤습니다";

	static final String REMAINING = "남은 수량을 넘습니다";

	static final String PICK = "환불할 품목을 고르세요";

	static final String BAD_KEY = "요청 키가 올바르지 않습니다 — 화면을 새로 고쳐 주세요";

	static final String LONG_REASON = "사유는 500자까지";

	static final Pattern KEY = Pattern.compile("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");

	/** 관리 경로의 잠금 — 손님은 PaymentController.LOCK_ORDER(소유권 술어, 해석 5). */
	static final String LOCK_ADMIN = "SELECT o.id, o.status, o.total_amount, o.order_no FROM orders o WHERE o.order_no = ? FOR NO KEY UPDATE";

	// PG-7 의 L — 그 품목의 살아 있는(requested·sent·done) 금액 합
	static final String LIVE = "SELECT coalesce(sum(ri.amount), 0) FROM refund_items ri JOIN refunds r ON r.id = ri.refund_id "
			+ "WHERE ri.order_item_id = ? AND r.status <> 'rejected'";

	static final String LOCK_PAYMENT = "SELECT id, amount, refunded_amount FROM payments WHERE order_id = ? AND kind = 'order' "
			+ "AND status = 'approved' FOR NO KEY UPDATE";

	private static final Set<String> REQUESTABLE = Set.of("paid", "preparing", "in_transit", "delivered");

	private static final Set<String> CANCELLABLE = Set.of("paid", "preparing");

	/** 취소 경로 — 배송 전·취소된 주문(PG-14). */
	private static final Set<String> CANCEL_PATH_STATES = Set.of("paid", "preparing", "cancelled");

	record Owner(UUID userId, UUID[] grant) {
	}

	record Accepted(UUID refundId, long amount, String status, boolean created) {
	}

	/** refundId·status 는 환불 행이 없으면(남은 금액 0) null. */
	record Cancelled(String orderStatus, UUID refundId, String status, long amount, boolean created) {
	}

	private record Locked(UUID id, String status) {
	}

	private record Line(UUID id, int quantity, int settled, long net) {
	}

	private record Payment(UUID id, long amount, long refunded) {
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	// json·settings 는 send(Task 2)가 쓴다 — 결제 원문 가림·설정 확인
	private final JsonMapper json;

	private final PaymentSettings settings;

	private final OperationLog operationLog;

	Refunds(JdbcClient jdbc, TransactionTemplate tx, JsonMapper json, PaymentSettings settings, OperationLog operationLog) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.json = json;
		this.settings = settings;
		this.operationLog = operationLog;
	}

	/** PG-7: max(0, floor(net × (s+q) / n) − L). 곱은 long(최대 2×10⁹ × 999). */
	static long amount(long net, int n, int settled, int q, long live) {
		return Math.max(0, Math.floorDiv(net * (settled + q), n) - live);
	}

	/** 부분 환불 접수(2.4 ①~⑩). admin 이 null 이면 손님(owner 술어), 아니면 관리(기록). */
	Accepted request(String orderNo, Owner owner, Actor admin, String ip, RefundInput in) {
		Map<String, String> errors = new LinkedHashMap<>();
		String key = key(in.requestKey(), errors);
		List<RefundItemInput> items = in.items();
		if (items == null || items.isEmpty() || items.stream().anyMatch(i -> i == null || i.orderItemId() == null
				|| i.quantity() == null || i.quantity() < 1 || i.quantity() > 999)
				|| new HashSet<>(items.stream().map(RefundItemInput::orderItemId).toList()).size() != items.size()) {
			errors.put("items", PICK);
		}
		String reason = reason(in.reason(), errors);
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		Map<UUID, Integer> wanted = new LinkedHashMap<>();
		items.forEach(i -> wanted.put(i.orderItemId(), i.quantity()));
		try {
			return tx.execute(s -> {
				Locked o = lock(orderNo, owner);
				Accepted same = jdbc.sql("SELECT id, amount, status FROM refunds WHERE order_id = ? AND kind = 'partial' AND request_key = ?")
					.params(o.id(), key)
					.query((rs, n) -> new Accepted(rs.getObject("id", UUID.class), rs.getLong("amount"), rs.getString("status"), false))
					.optional()
					.orElse(null);
				if (same != null) {
					return same;
				}
				if (!REQUESTABLE.contains(o.status())) {
					throw new Refused(HttpStatus.CONFLICT, closed(o.status(), NOT_REFUNDABLE));
				}
				cancelPath(admin, o.status());
				// ④ 이 주문 소속만, id 순으로 잠근다 — 하나라도 빠지면 없는 주문과 같은 404
				UUID[] ids = wanted.keySet().stream().sorted().toArray(UUID[]::new);
				List<Line> lines = jdbc.sql("SELECT id, quantity, settled_quantity, line_amount - discount_amount AS net FROM order_items "
						+ "WHERE order_id = ? AND id = ANY(?::uuid[]) ORDER BY id FOR NO KEY UPDATE")
					.params(o.id(), ids)
					.query((rs, n) -> new Line(rs.getObject("id", UUID.class), rs.getInt("quantity"), rs.getInt("settled_quantity"),
							rs.getLong("net")))
					.list();
				if (lines.size() != ids.length) {
					throw new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND);
				}
				// ⑤ 남은 수량·L·식 ⑥ settled_quantity += q
				Map<UUID, Long> amounts = new LinkedHashMap<>();
				long total = 0;
				for (Line l : lines) {
					int q = wanted.get(l.id());
					if (q > l.quantity() - l.settled()) {
						throw new FieldErrors(Map.of("items", REMAINING));
					}
					long live = jdbc.sql(LIVE).param(l.id()).query(Long.class).single();
					long a = amount(l.net(), l.quantity(), l.settled(), q, live);
					amounts.put(l.id(), a);
					total += a;
					jdbc.sql("UPDATE order_items SET settled_quantity = settled_quantity + ? WHERE id = ?").params(q, l.id()).update();
				}
				// ⑦ 결제 선점 — 넘치면 CHECK(23514)·int 넘침(22003)이 막는다
				Payment p = payment(o.id());
				jdbc.sql("UPDATE payments SET refunded_amount = refunded_amount + ? WHERE id = ?").params(total, p.id()).update();
				// ⑧ 행 둘
				UUID id = jdbc.sql("INSERT INTO refunds (order_id, payment_id, kind, requester, amount, reason, request_key) "
						+ "VALUES (?, ?, 'partial', ?, ?, ?, ?) RETURNING id")
					.params(o.id(), p.id(), admin == null ? "customer" : "admin", total, reason, key)
					.query(UUID.class)
					.single();
				for (Map.Entry<UUID, Long> e : amounts.entrySet()) {
					jdbc.sql("INSERT INTO refund_items (refund_id, order_item_id, quantity, amount) VALUES (?, ?, ?, ?)")
						.params(id, e.getKey(), wanted.get(e.getKey()), e.getValue())
						.update();
				}
				// ⑨ 관리만 기록
				if (admin != null) {
					operationLog.recordInTx(admin, OperationLog.Action.ORDER_REFUND, orderNo, "접수 " + total, ip);
				}
				return new Accepted(id, total, "requested", true);
			});
		}
		catch (DataAccessException e) {
			PSQLException x = e.getMostSpecificCause() instanceof PSQLException p ? p : null;
			String state = x == null ? null : x.getSQLState();
			String constraint = x == null || x.getServerErrorMessage() == null ? null : x.getServerErrorMessage().getConstraint();
			// PG-8: 선점 CHECK 와 integer 넘침은 둘 다 「넘었다」
			if ("22003".equals(state) || ("23514".equals(state)
					&& ("payments_refunded_check".equals(constraint) || "order_items_settled_check".equals(constraint)))) {
				throw new Refused(HttpStatus.UNPROCESSABLE_ENTITY, OVER);
			}
			// CHECK 위반 메시지(Failing row contains …)에 사유 글자가 든다 — SQLState·제약 이름만 남긴다
			log.error("환불을 접수하지 못했습니다: SQLState={} 제약={}", state, constraint);
			throw new IllegalStateException("환불을 접수하지 못했습니다");
		}
	}

	/** 전체 취소(2.3 ①~⑪). 남은 금액이 0 이면 환불 행 없이 옮기고 재고만(PG-10). */
	Cancelled cancel(String orderNo, Owner owner, Actor admin, String ip, CancelInput in) {
		Map<String, String> errors = new LinkedHashMap<>();
		String key = key(in.requestKey(), errors);
		String reason = reason(in.reason(), errors);
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		return tx.execute(s -> {
			Locked o = lock(orderNo, owner);
			Cancelled same = jdbc.sql("SELECT id, status, amount FROM refunds WHERE order_id = ? AND kind = 'cancel' AND request_key = ?")
				.params(o.id(), key)
				.query((rs, n) -> new Cancelled(o.status(), rs.getObject("id", UUID.class), rs.getString("status"), rs.getLong("amount"), false))
				.optional()
				.orElse(null);
			if (same != null) {
				return same;
			}
			if (!CANCELLABLE.contains(o.status())) {
				throw new Refused(HttpStatus.CONFLICT, closed(o.status(), NOT_CANCELLABLE));
			}
			if (!OrderStatus.move(jdbc, o.id(), OrderStatus.valueOf(o.status().toUpperCase(Locale.ROOT)), OrderStatus.CANCELLED)) {
				throw new IllegalStateException("잠근 주문의 전이가 실패했습니다");
			}
			// ⑤ 원래 수량 전부(PG-17) — move 가 이긴 이 트랜잭션에서만
			jdbc.sql(PaymentExpiry.LOCK_PRODUCTS).param(o.id()).query(UUID.class).list();
			jdbc.sql(PaymentExpiry.LOCK_VARIANTS).param(o.id()).query(UUID.class).list();
			jdbc.sql(PaymentExpiry.RESTORE).param(o.id()).update();
			// ⑥ 품목 잠금 → 수량 전부 정산(최댓값 대입 — CHECK 를 지우지 않는다)
			jdbc.sql("SELECT id FROM order_items WHERE order_id = ? ORDER BY id FOR NO KEY UPDATE").param(o.id()).query(UUID.class).list();
			jdbc.sql("UPDATE order_items SET settled_quantity = quantity WHERE order_id = ?").param(o.id()).update();
			// ⑦ 결제 ⑧ 열린 requested 부분 환불은 닫고 그 선점을 뺀다 — 돈은 ⑨ 의 취소 행으로 옮겨 간다(수량은 ⑥ 이 이미 전부)
			Payment p = payment(o.id());
			long merged = jdbc.sql("UPDATE refunds SET status = 'rejected', reject_reason = ?, updated_at = now() "
					+ "WHERE payment_id = ? AND kind = 'partial' AND status = 'requested' RETURNING amount")
				.params(MERGED, p.id())
				.query(Long.class)
				.list()
				.stream()
				.mapToLong(Long::longValue)
				.sum();
			if (merged > 0) {
				jdbc.sql("UPDATE payments SET refunded_amount = refunded_amount - ? WHERE id = ?").params(merged, p.id()).update();
			}
			// ⑨ 남은 금액만큼 선점하고 취소 행
			long remaining = p.amount() - (p.refunded() - merged);
			UUID id = null;
			if (remaining > 0) {
				jdbc.sql("UPDATE payments SET refunded_amount = refunded_amount + ? WHERE id = ?").params(remaining, p.id()).update();
				id = jdbc.sql("INSERT INTO refunds (order_id, payment_id, kind, requester, amount, reason, request_key) "
						+ "VALUES (?, ?, 'cancel', ?, ?, ?, ?) RETURNING id")
					.params(o.id(), p.id(), admin == null ? "customer" : "admin", remaining, reason, key)
					.query(UUID.class)
					.single();
			}
			// ⑩ 관리만 기록
			if (admin != null) {
				operationLog.recordInTx(admin, OperationLog.Action.ORDER_CANCEL, orderNo,
						"전체 취소 " + remaining + " (" + o.status() + " → cancelled)", ip);
			}
			return new Cancelled(OrderStatus.CANCELLED.code(), id, id == null ? null : "requested", remaining, true);
		});
	}

	/** ① 주문 행 잠금. 손님은 소유권 술어, 관리는 번호만. 꼴이 아니거나 없으면 같은 404. */
	private Locked lock(String orderNo, Owner owner) {
		if (orderNo == null || !PaymentController.ORDER_NO.matcher(orderNo).matches()) {
			throw new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND);
		}
		var sql = owner == null ? jdbc.sql(LOCK_ADMIN).param(orderNo)
				: jdbc.sql(PaymentController.LOCK_ORDER).params(orderNo, owner.userId(), owner.grant());
		return sql.query((rs, n) -> new Locked(rs.getObject("id", UUID.class), rs.getString("status")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND));
	}

	private Payment payment(UUID orderId) {
		return jdbc.sql(LOCK_PAYMENT)
			.param(orderId)
			.query((rs, n) -> new Payment(rs.getObject("id", UUID.class), rs.getLong("amount"), rs.getLong("refunded_amount")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.UNPROCESSABLE_ENTITY, NO_PAYMENT));
	}

	/** PG-14: 관리자가 취소 경로(배송 전·취소된 주문)를 다루면 order.cancel 도 본다. 손님(admin null)은 소유권 술어가 이미 봤다. */
	private static void cancelPath(Actor admin, String status) {
		if (admin != null && CANCEL_PATH_STATES.contains(status) && !admin.covers(Set.of(Permission.ORDER_CANCEL))) {
			throw new Refused(HttpStatus.FORBIDDEN, CANCEL_PATH);
		}
	}

	/** Review Focus 1: 취소된 주문·결제 전 주문은 그에 맞는 글자, 그 밖은 fallback. */
	private static String closed(String status, String fallback) {
		return switch (status) {
			case "cancelled" -> ALREADY_CANCELLED;
			case "payment_pending", "awaiting_deposit" -> NOT_PAID;
			default -> fallback;
		};
	}

	private static String key(String key, Map<String, String> errors) {
		if (key == null || !KEY.matcher(key).matches()) {
			errors.put("request_key", BAD_KEY);
		}
		return key;
	}

	/** 요청 사유는 strip() 뒤 0~500자(Review Focus 2). 길이는 DB length() 와 같은 글자 수. */
	private static String reason(String reason, Map<String, String> errors) {
		String r = reason == null ? "" : reason.strip();
		if (r.codePointCount(0, r.length()) > 500) {
			errors.put("reason", LONG_REASON);
		}
		return r;
	}
}
