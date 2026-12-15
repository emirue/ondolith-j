package dev.ondolithj.commerce.payment;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.commerce.order.OrderStatus;
import dev.ondolithj.commerce.orderview.OrderParts;
import dev.ondolithj.commerce.payment.PaymentGateway.Outcome;
import dev.ondolithj.commerce.payment.PaymentGateway.PgPayment;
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
 * PG 를 부르는 곳은 send 하나다(PG-2) — 조회·취소는 트랜잭션 밖이고, 결과는 주문 잠금 뒤 비교-교환으로 적는다(2.2 T).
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

	static final String BUSY = "다른 환불을 보내고 있습니다";

	static final String CHANGED = "환불 상태가 이미 바뀌었습니다. 새로 고친 뒤 다시 확인하세요";

	static final String DISABLED = "결제 설정을 확인하세요";

	static final String RECORD_FAILED = "결제사 결과를 기록하지 못했습니다 — 「다시 확인」을 누르세요";

	static final String NO_REJECT = "취소된 주문의 환불은 거부할 수 없습니다 — 다시 실행하거나, PG 밖에서 돌려줬으면 「직접 돌려줌」으로 닫으세요";

	static final String NO_TRACE = "결제사에 이 환불의 흔적이 없습니다 — 돌려주지 않았으면 거부하세요";

	static final String DIRECT_ONLY = "앱에서 결제사로 돌려줄 수 있는 결제입니다 — 돌려주지 않았으면 거부하세요";

	static final String IN_FLIGHT = "결제사에 보낸 지 14일이 지나지 않았습니다 — 다시 확인하세요";

	static final String CLOSE_REASON = "사유를 1~500자로 적어 주세요";

	// 3-H PH-11: 반품이 열린 동안은 장부(s·L)를 얼린다 — 수거 확인이 본 몫과 정산의 몫이 같아야 한다
	static final String RETURN_OPEN = "반품을 처리하는 동안에는 환불을 거부할 수 없습니다 — 반품을 정산·거부한 뒤 다시 하세요";

	static final String NO_REJECT_RETURN = "반품 환불은 거부할 수 없습니다 — 물건을 받았습니다. 다시 실행하거나, PG 밖에서 돌려줬으면 「직접 돌려줌」으로 닫으세요";

	// 3-H2 PX-23: 물건이 이미 바뀌었다
	static final String NO_REJECT_EXCHANGE = "교환 차액 환불은 거부할 수 없습니다 — 교환을 마쳤습니다. 다시 실행하거나, PG 밖에서 돌려줬으면 「직접 돌려줌」으로 닫으세요";

	static final Pattern KEY = Pattern.compile("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");

	/** 관리 경로의 잠금 — 손님은 PaymentController.LOCK_ORDER(소유권 술어, 해석 5). */
	static final String LOCK_ADMIN = "SELECT o.id, o.status, o.total_amount, o.order_no FROM orders o WHERE o.order_no = ? FOR NO KEY UPDATE";

	// PG-7 의 L — 그 품목의 살아 있는(requested·sent·done) 금액 합
	static final String LIVE = "SELECT coalesce(sum(ri.amount), 0) FROM refund_items ri JOIN refunds r ON r.id = ri.refund_id "
			+ "WHERE ri.order_item_id = ? AND r.status <> 'rejected'";

	// 3-H3 스펙 3.1: L·c·sx 와 거부되지 않은 교환 수량 x 를 한 번에(인자는 품목 id 둘). 교환이 품목당 하나여도 합으로 읽는다
	static final String LEDGER = "SELECT coalesce(sum(ri.amount), 0) AS live, coalesce(sum(ri.amount) FILTER (WHERE r.kind = 'exchange'), 0) AS c, "
			+ "coalesce(sum(ri.exchanged_quantity), 0) AS sx, (SELECT coalesce(sum(xi.quantity), 0) FROM returns t JOIN return_items xi "
			+ "ON xi.return_id = t.id WHERE xi.order_item_id = ? AND t.kind = 'exchange' AND t.status <> 'rejected') AS exchanged "
			+ "FROM refund_items ri JOIN refunds r ON r.id = ri.refund_id WHERE ri.order_item_id = ? AND r.status <> 'rejected'";

	static final String LOCK_PAYMENT = "SELECT id, amount, refunded_amount FROM payments WHERE order_id = ? AND kind = 'order' "
			+ "AND status = 'approved' FOR NO KEY UPDATE";

	// 0 단계 읽기(잠금 없음). 14일·냉각은 DB 시계(Global 「SQL 글자」). 14일(키 유효)은 처음 보낸 sent_at, 냉각은 가장 최근 보냄·응답 기록
	// updated_at 부터(최종 검토 I-2 — 같은 키 재전송은 sent_at 을 바꾸지 않아 sent_at 냉각은 첫 1시간 뒤로 아무것도 막지 못한다)
	private static final String READ = "SELECT r.id, r.order_id, r.payment_id, r.kind, r.status, r.amount, r.attempt, r.pg_code, "
			+ "coalesce(clock_timestamp() >= r.sent_at + ?::interval, false) AS expired, "
			+ "clock_timestamp() >= r.updated_at + ?::interval AS cooled, o.status AS order_status, p.payment_key, "
			+ "p.amount AS paid, coalesce(jsonb_typeof(p.raw_response -> 'virtualAccount') = 'object', false) AS va "
			+ "FROM refunds r JOIN orders o ON o.id = r.order_id JOIN payments p ON p.id = r.payment_id WHERE o.order_no = ? AND r.id = ?";

	// 우리 합 d — PG 를 지난 done(direct 는 PG 밖 돈)
	private static final String OURS = "SELECT coalesce(sum(amount), 0) FROM refunds WHERE payment_id = ? AND status = 'done' "
			+ "AND done_via <> 'direct'";

	private static final String BUSY_SQL = "SELECT EXISTS (SELECT 1 FROM refunds WHERE payment_id = ? AND status = 'sent' AND id <> ?)";

	// PG-15: 배송 뒤 · 열린 환불 없음 · 모든 품목 정산
	private static final String CLOSABLE = "SELECT o.status FROM orders o WHERE o.id = ? AND o.status IN ('in_transit', 'delivered') "
			+ "AND NOT EXISTS (SELECT 1 FROM refunds r WHERE r.order_id = o.id AND r.status IN ('requested', 'sent')) "
			+ "AND NOT EXISTS (SELECT 1 FROM order_items i WHERE i.order_id = o.id AND i.settled_quantity < i.quantity)";

	// sent 그대로의 쓰기(잠금 없는 한 줄). 원문이 없으면(결과 불명) 앞의 원문을 둔다
	private static final String STAY = "UPDATE refunds SET pg_code = ?, pg_response = coalesce(?::jsonb, pg_response), updated_at = now() "
			+ "WHERE id = ? AND status = 'sent' AND attempt = ?";

	// 같은 키 재전송 앞(최종 검토 I-2) — pg_code 는 가장 최근에 보낸 요청의 응답이거나 비어 있다. 앞 응답의 거절 코드가 남으면
	// 이 요청이 나가 있는 동안(또는 응답을 잃은 뒤) 냉각이 지나 새 키가 열린다
	private static final String RESEND = "UPDATE refunds SET pg_code = NULL, updated_at = now() WHERE id = ? AND status = 'sent' AND attempt = ?";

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

	/** 보내기의 끝(2.2). result 는 done·sent·declined·requeued·mismatch·virtual_account·disabled·lookup_failed·busy·changed·record_failed. */
	record Result(UUID refundId, String status, String result, String pgCode, String doneVia) {
	}

	private record Locked(UUID id, String status) {
	}

	/** 0 단계에서 읽은 행. */
	private record Row(UUID id, UUID orderId, UUID paymentId, String kind, String status, long amount, int attempt, String pgCode,
			boolean expired, boolean cooled, String orderStatus, String paymentKey, long paid, boolean va) {

		Result result(String status, String result, String pgCode, String doneVia) {
			return new Result(id, status, result, pgCode, doneVia);
		}

		Result as(String result) {
			return result(status, result, pgCode, null);
		}
	}

	private record Line(UUID id, int quantity, int settled, long net) {
	}

	private record Payment(UUID id, long amount, long refunded) {
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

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

	/** PG-7: max(0, floor(net × (s+q) / n) − L). 교환 없는 몫 — 교환 완료 상한(ExchangeController)이 부른다(3-H3 SP-7). */
	static long amount(long net, int n, int settled, int q, long live) {
		return amount(net, n, settled, q, 0, new Ledger(live, 0, 0, 0));
	}

	/** 3-H3 스펙 3.1 의 L·c·x·sx — 품목의 살아 있는 금액 합, 그중 교환 차액 환불, 거부되지 않은 교환 수량, 살아 있는 교환 단위 수. */
	record Ledger(long live, long c, int exchanged, int sx) {
	}

	/**
	 * 3-H3 SP-3: max(0, min(N, floor(N(s+q)/n) + c − floor(c(sx+e)/x)) − L). 교환 차액 환불 c 는 교환 단위에만 c/x 씩 나눠 빼고(x = 0 이면 c 항 0),
	 * min 은 교환 상한의 반올림 1원 넘침을 막는다(3.2). 곱은 long(최대 2×10⁹ × 999).
	 */
	static long amount(long net, int n, int settled, int q, int e, Ledger l) {
		long unused = l.exchanged() == 0 ? 0 : l.c() - Math.floorDiv(l.c() * (l.sx() + e), l.exchanged());
		return Math.max(0, Math.min(net, Math.floorDiv(net * (settled + q), n) + unused) - l.live());
	}

	/** 품목 하나의 장부를 한 번에 읽는다(스펙 3.1 SQL). 품목을 잠근 뒤 부른다. */
	static Ledger ledger(JdbcClient jdbc, UUID itemId) {
		return jdbc.sql(LEDGER)
			.params(itemId, itemId)
			.query((rs, k) -> new Ledger(rs.getLong("live"), rs.getLong("c"), rs.getInt("exchanged"), rs.getInt("sx")))
			.single();
	}

	/** 부분 환불 접수(2.4 ①~⑩). admin 이 null 이면 손님(owner 술어), 아니면 관리(기록). */
	Accepted request(String orderNo, Owner owner, Actor admin, String ip, RefundInput in) {
		Map<String, String> errors = new LinkedHashMap<>();
		String key = key(in.requestKey(), errors);
		List<RefundItemInput> items = in.items();
		if (badItems(items)) {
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
				// ⑤ 남은 수량·장부·식(교환 단위 먼저 — 3-H3 SP-4, 본문의 나눔 칸은 읽지 않는다) ⑥ settled_quantity += q
				Map<UUID, Long> amounts = new LinkedHashMap<>();
				Map<UUID, Integer> split = new LinkedHashMap<>();
				long total = 0;
				for (Line l : lines) {
					int q = wanted.get(l.id());
					if (q > l.quantity() - l.settled()) {
						throw new FieldErrors(Map.of("items", REMAINING));
					}
					Ledger x = ledger(jdbc, l.id());
					int e = Math.min(q, x.exchanged() - x.sx());
					long a = amount(l.net(), l.quantity(), l.settled(), q, e, x);
					amounts.put(l.id(), a);
					split.put(l.id(), e);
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
					jdbc.sql("INSERT INTO refund_items (refund_id, order_item_id, quantity, exchanged_quantity, amount) VALUES (?, ?, ?, ?, ?)")
						.params(id, e.getKey(), wanted.get(e.getKey()), split.get(e.getKey()), e.getValue())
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

	/** 품목 칸(P-507·P-511 이 같은 검사·글자) — 비었거나, id·수량이 없거나, 수량이 1~999 밖이거나, 같은 id 가 둘이면 참. */
	static boolean badItems(List<RefundItemInput> items) {
		return items == null || items.isEmpty() || items.stream().anyMatch(i -> i == null || i.orderItemId() == null
				|| i.quantity() == null || i.quantity() < 1 || i.quantity() > 999)
				|| new HashSet<>(items.stream().map(RefundItemInput::orderItemId).toList()).size() != items.size();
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

	/**
	 * 보내기(2.2) — 0 읽기 → 1 설정 → 2 조회 → 3 판정 → 4 취소. expected 는 requested(실행·입구 셋) 또는 sent(다시 확인). admin 이 null 이면
	 * 입구 셋이다 — PG-14 와 기록은 입구가 이미 했다. 아니면 이 호출의 첫 쓰기에 기록 한 줄(PG-26).
	 */
	Result send(String orderNo, UUID refundId, String expected, Actor admin, String ip) {
		Row r = read(orderNo, refundId);
		cancelPath(admin, r.orderStatus());
		if (!r.status().equals(expected)) {
			return r.as("changed");
		}
		String note = admin == null ? null
				: (expected.equals("requested") ? "실행 #" + r.attempt() : "다시 확인") + " · " + r.id().toString().substring(0, 8);
		// 0원(PG-30) — 조회·PG·설정·busy 없이 곧바로 닫는다. 돈이 움직이지 않아 PG 합 d 에도 닿지 않는다
		if (r.amount() == 0) {
			return new Write(r, 0, false, admin, note, ip, orderNo).done("zero", null);
		}
		long d = ours(r.paymentId());
		if (busy(r)) {
			return r.as("busy");
		}
		PaymentGateway gateway = settings.active().map(PaymentSettings.Active::gateway).orElse(null);
		if (gateway == null) {
			return r.as("disabled");
		}
		Long c = cancelled(gateway.lookup(r.paymentKey()), orderNo, r.paid());
		if (c == null) {
			return r.as("lookup_failed");
		}
		Write w = new Write(r, d, true, admin, note, ip, orderNo);
		if (c == d + r.amount()) {
			return w.done("lookup", null);
		}
		if (c != d) {
			return r.as("mismatch");
		}
		if (r.status().equals("requested")) {
			if (r.va()) {
				return r.as("virtual_account");
			}
			Result taken = w.commit("UPDATE refunds SET status = 'sent', sent_at = now(), pg_code = NULL, updated_at = now()", "sent");
			if (taken != null) {
				return taken;
			}
		}
		else if (r.expired() && !r.cooled()) {
			// 14일 지난 키로 다시 보내면 새 요청이다 — 냉각이 찰 때까지 보내지도 쓰지도 않는다
			return r.as("sent");
		}
		else if (r.expired() || (declined(r.pgCode()) && r.cooled())) {
			Result requeued = w.commit("UPDATE refunds SET status = 'requested', attempt = attempt + 1, pg_code = 'NOT_APPLIED', "
					+ "updated_at = now()", "requested");
			return requeued != null ? requeued : r.result("requested", "requeued", "NOT_APPLIED", null);
		}
		else if (jdbc.sql(RESEND).params(r.id(), r.attempt()).update() != 1) {
			return r.as("changed");
		}
		// 4 — 트랜잭션 밖. 키는 행·시도마다 하나(14일 안 다시 확인은 같은 키)
		Outcome o = gateway.cancel(r.paymentKey(), switch (r.kind()) {
			case "cancel" -> "주문 취소";
			case "return" -> "반품 환불";
			case "exchange" -> "교환 차액 환불";
			default -> "부분 환불";
		}, r.amount(),
				"refund-" + r.id() + "-" + r.attempt());
		if (o instanceof Outcome.Done x && orderNo.equals(x.payment().orderNo()) && r.paymentKey().equals(x.payment().paymentKey())) {
			PgPayment p = x.payment();
			String raw = PaymentController.mask(json, p.raw());
			Long after = p.balance() == null ? null : p.totalAmount() - p.balance();
			if (after != null && after == d) {
				return w.stay("NO_TRACE", raw, "sent");
			}
			if (after == null || after != d + r.amount()) {
				log.error("결제사 취소 응답의 남은 금액이 기록과 맞지 않습니다(done 으로 적음): 환불={}", r.id());
			}
			return w.done("pg", raw);
		}
		return switch (o) {
			case Outcome.Declined x when declined(x.code()) -> w.stay(x.code(), null, "declined");
			case Outcome.Declined x -> w.stay(x.code(), null, "sent");
			case Outcome.BadKey x -> w.stay(x.code(), null, "sent");
			case Outcome.Unknown x -> w.stay(x.reason(), null, "sent");
			case Outcome.NotFound x -> w.stay("NOT_FOUND", null, "sent");
			case Outcome.Done x -> w.stay("OTHER_ORDER", null, "sent");
		};
	}

	/**
	 * 거부(2.5) — 선점을 같은 트랜잭션에서 푼다. 잠금은 2.6 차례(품목 → 결제 → 환불, 13.4 미룸 1). 취소된 주문·반품이 열린 주문·반품 환불·교환
	 * 차액 환불은 409(PG-13, 3-H PH-11, 3-H2 PX-23).
	 */
	void reject(String orderNo, UUID refundId, String reason, Actor admin, String ip) {
		String why = closing(reason);
		tx.executeWithoutResult(s -> {
			Locked o = lock(orderNo, null);
			String[] row = jdbc.sql("SELECT status, kind FROM refunds WHERE id = ? AND order_id = ?")
				.params(refundId, o.id())
				.query((rs, n) -> new String[] { rs.getString("status"), rs.getString("kind") })
				.optional()
				.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND));
			String status = row[0];
			cancelPath(admin, o.status());
			if (o.status().equals("cancelled")) {
				throw new Refused(HttpStatus.CONFLICT, NO_REJECT);
			}
			if (o.status().equals("return_requested") || o.status().equals("return_collected")) {
				throw new Refused(HttpStatus.CONFLICT, RETURN_OPEN);
			}
			if (row[1].equals("return")) {
				throw new Refused(HttpStatus.CONFLICT, NO_REJECT_RETURN);
			}
			if (row[1].equals("exchange")) {
				throw new Refused(HttpStatus.CONFLICT, NO_REJECT_EXCHANGE);
			}
			if (!status.equals("requested")) {
				throw new Refused(HttpStatus.CONFLICT, CHANGED);
			}
			jdbc.sql("SELECT i.id FROM order_items i JOIN refund_items ri ON ri.order_item_id = i.id WHERE ri.refund_id = ? ORDER BY i.id "
					+ "FOR NO KEY UPDATE OF i").param(refundId).query(UUID.class).list();
			jdbc.sql("UPDATE order_items i SET settled_quantity = i.settled_quantity - ri.quantity FROM refund_items ri "
					+ "WHERE ri.refund_id = ? AND ri.order_item_id = i.id").param(refundId).update();
			jdbc.sql("UPDATE payments p SET refunded_amount = p.refunded_amount - r.amount FROM refunds r WHERE r.id = ? AND p.id = r.payment_id")
				.param(refundId)
				.update();
			if (jdbc.sql("UPDATE refunds SET status = 'rejected', reject_reason = ?, updated_at = now() WHERE id = ? AND status = 'requested'")
				.params(why, refundId)
				.update() != 1) {
				throw new IllegalStateException("잠근 주문의 환불을 거부하지 못했습니다");
			}
			operationLog.recordInTx(admin, OperationLog.Action.ORDER_REFUND, orderNo, "거부 · " + refundId.toString().substring(0, 8), ip);
		});
	}

	/**
	 * 사람이 닫는 길(PG-31). ⓐ 결제사 확인: 조회에 우리 밖 취소의 흔적(c ≠ d)이 있을 때만 done·manual — busy·d 를 send 처럼 두 번 본다. ⓑ 직접
	 * 확인: 앱이 PG 로 돌려줄 수 없는 결제(가상계좌)·거부가 막힌 환불(cancelled 주문·반품 환불·교환 차액 환불 — 3-H PH-11, 3-H2 PX-23)만, 행이 requested 이거나 14일 지난
	 * sent. 0 단계 값으로 판정해도 되는 까닭: 가상계좌·cancelled·kind 는 되돌아가지 않고, 그사이의 선점·새 시도는 쓰기의 비교-교환(status·attempt)이
	 * 막는다.
	 */
	Result resolve(String orderNo, UUID refundId, String reason, boolean direct, Actor admin, String ip) {
		String why = closing(reason);
		Row r = read(orderNo, refundId);
		cancelPath(admin, r.orderStatus());
		if (!r.status().equals("requested") && !r.status().equals("sent")) {
			throw new Refused(HttpStatus.CONFLICT, CHANGED);
		}
		String note = (direct ? "직접 환불 확인: " : "결제사 확인: ") + why + " · " + r.id().toString().substring(0, 8);
		if (direct) {
			if (!r.va() && !r.orderStatus().equals("cancelled") && !Set.of("return", "exchange").contains(r.kind())) {
				throw new Refused(HttpStatus.CONFLICT, DIRECT_ONLY);
			}
			if (r.status().equals("sent") && !r.expired()) {
				throw new Refused(HttpStatus.CONFLICT, IN_FLIGHT);
			}
			return closed(new Write(r, 0, false, admin, note, ip, orderNo), r, "direct");
		}
		long d = ours(r.paymentId());
		if (busy(r)) {
			return r.as("busy");
		}
		PaymentGateway gateway = settings.active().map(PaymentSettings.Active::gateway).orElse(null);
		if (gateway == null) {
			return r.as("disabled");
		}
		Long c = cancelled(gateway.lookup(r.paymentKey()), orderNo, r.paid());
		if (c == null) {
			return r.as("lookup_failed");
		}
		if (c == d) {
			throw new Refused(HttpStatus.CONFLICT, NO_TRACE);
		}
		return closed(new Write(r, d, true, admin, note, ip, orderNo), r, "manual");
	}

	/** T(done·via) — PG 에 보내지 않은 닫기라 기록 실패는 그대로 예외(PG-16 의 원문 지키기가 없다). */
	private static Result closed(Write w, Row r, String via) {
		Result failed = w.commit("UPDATE refunds SET status = 'done', done_via = '" + via + "', done_at = now(), updated_at = now()", "done");
		return failed != null ? failed : r.result("done", "done", r.pgCode(), via);
	}

	/** 0 단계 읽기(잠금 없음). 꼴이 아닌 번호·없는 환불·다른 주문의 환불은 같은 404. */
	private Row read(String orderNo, UUID refundId) {
		if (orderNo == null || !PaymentController.ORDER_NO.matcher(orderNo).matches()) {
			throw new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND);
		}
		return jdbc.sql(READ)
			.params(OrderParts.REFUND_WINDOW, OrderParts.REFUND_COOL_DOWN, orderNo, refundId)
			.query((rs, n) -> new Row(rs.getObject("id", UUID.class), rs.getObject("order_id", UUID.class),
					rs.getObject("payment_id", UUID.class), rs.getString("kind"), rs.getString("status"), rs.getLong("amount"), rs.getInt("attempt"),
					rs.getString("pg_code"), rs.getBoolean("expired"), rs.getBoolean("cooled"), rs.getString("order_status"),
					rs.getString("payment_key"), rs.getLong("paid"), rs.getBoolean("va")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, PaymentController.NOT_FOUND));
	}

	/** 명시 거절 표(5절) 안의 코드인가 — Set.of 는 null 을 묻지 못한다(pg_code 없는 sent). */
	private static boolean declined(String code) {
		return code != null && TossGateway.CANCEL_DECLINED.contains(code);
	}

	/** 2: Done·같은 주문번호·총액 = 결제 금액·0 ≤ balance ≤ 총액이면 PG 가 취소한 합 c, 아니면 null(lookup_failed). */
	private static Long cancelled(Outcome o, String orderNo, long paid) {
		if (o instanceof Outcome.Done x && orderNo.equals(x.payment().orderNo()) && x.payment().totalAmount() == paid
				&& x.payment().balance() != null && x.payment().balance() >= 0 && x.payment().balance() <= paid) {
			return paid - x.payment().balance();
		}
		return null;
	}

	private long ours(UUID paymentId) {
		return jdbc.sql(OURS).param(paymentId).query(Long.class).single();
	}

	private boolean busy(Row r) {
		return jdbc.sql(BUSY_SQL).params(r.paymentId(), r.id()).query(Boolean.class).single();
	}

	/** 한 번의 send 가 적는 쓰기들. 기록(note)은 처음 커밋된 쓰기에만 싣는다. */
	private final class Write {

		private final Row r;

		private final long d;

		// PG 합 대조 길(보내기·조회·결제사 확인)이면 잠금 뒤 busy·d 를 다시 본다. 0원·직접 확인은 PG 합에 닿지 않는다(PG-6·30·31)
		private final boolean matched;

		private final Actor admin;

		private final String ip;

		private final String orderNo;

		private String note;

		// 선점 뒤에는 sent — 이후 비교-교환은 sent 를 본다
		private String status;

		Write(Row r, long d, boolean matched, Actor admin, String note, String ip, String orderNo) {
			this.r = r;
			this.d = d;
			this.matched = matched;
			this.admin = admin;
			this.note = note;
			this.ip = ip;
			this.orderNo = orderNo;
			this.status = r.status();
		}

		/**
		 * T(…) — 주문 잠금 → busy → d 다시 읽기 → 행 비교-교환(status·attempt) → (done) 종료 → 기록. null 이면 커밋했고 행은 to 다. busy·d 를
		 * 비교-교환 앞에 둔다(같은 잠금 안이라 결과는 같다 — 선점 UPDATE 가 refunds_payment_sent_key 위반으로 먼저 터지지 않게).
		 */
		Result commit(String set, String to, Object... params) {
			Result failed = tx.execute(s -> {
				jdbc.sql("SELECT id FROM orders WHERE id = ? FOR NO KEY UPDATE").param(r.orderId()).query(UUID.class).single();
				if (matched && busy(r)) {
					return r.result(status, "busy", r.pgCode(), null);
				}
				Object[] args = new Object[params.length + 3];
				System.arraycopy(params, 0, args, 0, params.length);
				args[params.length] = r.id();
				args[params.length + 1] = status;
				args[params.length + 2] = r.attempt();
				if ((matched && ours(r.paymentId()) != d)
						|| jdbc.sql(set + " WHERE id = ? AND status = ? AND attempt = ?").params(args).update() != 1) {
					s.setRollbackOnly();
					return r.result(status, "changed", r.pgCode(), null);
				}
				if (to.equals("done")) {
					close(r.orderId());
				}
				if (note != null) {
					operationLog.recordInTx(admin, OperationLog.Action.ORDER_REFUND, orderNo, note, ip);
				}
				return null;
			});
			if (failed == null) {
				note = null;
				status = to;
			}
			return failed;
		}

		/** T(done·via). PG 에 보낸 뒤(sent 행)에 적지 못하면 원문만 남기고 record_failed(PG-16). */
		Result done(String via, String raw) {
			Result failed;
			try {
				failed = commit("UPDATE refunds SET status = 'done', done_via = ?, done_at = now(), "
						+ "pg_response = coalesce(?::jsonb, pg_response), updated_at = now()", "done", via, raw);
			}
			catch (RuntimeException e) {
				if (!status.equals("sent")) {
					throw e;
				}
				log.error("환불 결과를 기록하지 못했습니다: 환불={} SQLState={}", r.id(), state(e));
				try {
					jdbc.sql("UPDATE refunds SET pg_response = coalesce(?::jsonb, pg_response), updated_at = now() "
							+ "WHERE id = ? AND status = 'sent' AND attempt = ?").params(raw, r.id(), r.attempt()).update();
				}
				catch (DataAccessException again) {
					log.error("환불 결제사 원문도 남기지 못했습니다: 환불={} SQLState={}", r.id(), state(again));
				}
				return r.result("sent", "record_failed", r.pgCode(), null);
			}
			return failed != null ? failed : r.result("done", "done", r.pgCode(), via);
		}

		/** sent 그대로 — pg_code 를 적는다(빈 사유는 null, 100자까지). 기록이 아직이면 같은 트랜잭션에. */
		Result stay(String code, String raw, String result) {
			String c = code == null || code.isBlank() ? null : code.length() > 100 ? code.substring(0, 100) : code;
			boolean wrote;
			try {
				wrote = tx.execute(s -> {
					// 그새 다른 호출이 행을 닫았으면 이 결과는 쓰지 않는다(2.7 #7)
					if (jdbc.sql(STAY).params(c, raw, r.id(), r.attempt()).update() != 1) {
						return false;
					}
					if (note != null) {
						operationLog.recordInTx(admin, OperationLog.Action.ORDER_REFUND, orderNo, note, ip);
					}
					return true;
				});
			}
			catch (RuntimeException e) {
				log.error("환불 결과를 기록하지 못했습니다: 환불={} SQLState={}", r.id(), state(e));
				return r.result("sent", "record_failed", r.pgCode(), null);
			}
			if (!wrote) {
				return r.result("sent", "changed", r.pgCode(), null);
			}
			note = null;
			return r.result("sent", result, c, null);
		}
	}

	/** PG-15 — 잠근 주문이 배송 뒤이고 열린 환불이 없고 모든 품목이 정산됐으면 refunded. 배송 전은 닫지 않는다. */
	private void close(UUID orderId) {
		jdbc.sql(CLOSABLE).param(orderId).query(String.class).optional().ifPresent(s -> {
			if (!OrderStatus.move(jdbc, orderId, OrderStatus.valueOf(s.toUpperCase(Locale.ROOT)), OrderStatus.REFUNDED)) {
				throw new IllegalStateException("잠근 주문의 전이가 실패했습니다");
			}
		});
	}

	private static String state(RuntimeException e) {
		return e instanceof DataAccessException x && x.getMostSpecificCause() instanceof PSQLException p ? p.getSQLState() : null;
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

	/** 거부·확인 사유는 strip() 뒤 1~500자(PG-13·31, Review Focus 2). */
	static String closing(String reason) {
		String r = reason == null ? "" : reason.strip();
		int n = r.codePointCount(0, r.length());
		if (n < 1 || n > 500) {
			throw new FieldErrors(Map.of("reason", CLOSE_REASON));
		}
		return r;
	}
}
