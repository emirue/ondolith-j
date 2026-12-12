package dev.ondolithj.commerce.payment;

import dev.ondolithj.commerce.order.OrderStatus;
import dev.ondolithj.commerce.payment.PaymentController.Kind;
import dev.ondolithj.commerce.payment.PaymentController.Verdict;
import dev.ondolithj.commerce.payment.PaymentGateway.Outcome;
import dev.ondolithj.commerce.payment.PaymentGateway.PgState;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import org.postgresql.util.PSQLException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 조회 결과를 장부에 적는 한 곳(3-E 스펙 PE-11, 2.3). 웹훅 처리·A-508 반영이 settle 을, 입금 기한이 record·release 를 쓴다. PG 호출은 트랜잭션·DB
 * 연결 밖이고, 결제 상태를 바꾸는 문장은 모두 주문 행 FOR NO KEY UPDATE 뒤의 비교-교환이다(2.7) — 늦은 쪽은 0행이라 되돌리고 unchanged.
 */
@Component
class PaymentLedger {

	private static final Logger log = LoggerFactory.getLogger(PaymentLedger.class);

	// 2.3 1 — 잠금 없음. recorded·aged 는 반영의 「없음」 닫기(②)만 쓴다
	private static final String READ = "SELECT p.status, p.kind, p.payment_key, p.order_id, p.raw_response ->> 'status' AS recorded, "
			+ "p.created_at <= clock_timestamp() - interval '40 minutes' AS aged, o.status AS order_status, o.order_no, o.total_amount "
			+ "FROM payments p JOIN orders o ON o.id = p.order_id WHERE p.id = ?";

	private static final String LOCK = "SELECT status FROM orders WHERE id = ? FOR NO KEY UPDATE";

	// 2.4 4 — 0행이면 다른 경로가 먼저 바꿨다
	private static final String LOCK_DEPOSIT = "SELECT id FROM orders WHERE id = ? AND status = 'awaiting_deposit' FOR NO KEY UPDATE";

	private static final String PENDING = "SELECT status = 'pending' FROM payments WHERE id = ?";

	/** outcome ∈ paid·awaiting_deposit·failed·unchanged·unknown·mismatch·disabled·error. lookup 은 부른 조회의 결과(부르지 않았으면 null). */
	record Settled(String outcome, Outcome lookup) {
	}

	private record Row(String status, String kind, String paymentKey, UUID orderId, String recorded, boolean aged, String orderStatus,
			String orderNo, long total) {
	}

	private final JdbcClient jdbc;

	private final JsonMapper json;

	private final TransactionTemplate tx;

	private final PaymentSettings settings;

	PaymentLedger(JdbcClient jdbc, JsonMapper json, TransactionTemplate tx, PaymentSettings settings) {
		this.jdbc = jdbc;
		this.json = json;
		this.tx = tx;
		this.settings = settings;
	}

	/**
	 * 조회 한 번 → 3-D 판정(+ M-1) → 기록. byAdmin(반영)만 둘을 더 닫는다: ① 같은 주문번호의 PG 전액 취소됨 ② 「없음」이고 주문이 payment_pending·저장
	 * 원문에 상태 없음·결제 행 40분 초과(R-18·14절 I-1·I-3). inTx(PG 상태 글자, 결과)는 쓴 트랜잭션 안에서 부른다.
	 */
	Settled settle(UUID paymentId, boolean byAdmin, BiConsumer<String, String> inTx) {
		Row r = jdbc.sql(READ)
			.param(paymentId)
			.query((rs, n) -> new Row(rs.getString("status"), rs.getString("kind"), rs.getString("payment_key"),
					rs.getObject("order_id", UUID.class), rs.getString("recorded"), rs.getBoolean("aged"), rs.getString("order_status"),
					rs.getString("order_no"), rs.getLong("total_amount")))
			.optional()
			.orElse(null);
		if (r == null || !"pending".equals(r.status()) || !"order".equals(r.kind())) {
			return new Settled("unchanged", null);
		}
		PaymentSettings.Active active = settings.active().orElse(null);
		if (active == null) {
			return new Settled("disabled", null);
		}
		Outcome lookup = active.gateway().lookup(r.paymentKey());
		Verdict v = PaymentController.afterLookup(lookup, r.paymentKey(), r.orderNo(), r.total());
		if (byAdmin && v.kind() == Kind.UNKNOWN) {
			if (lookup instanceof Outcome.Done d && r.orderNo().equals(d.payment().orderNo()) && d.payment().state() == PgState.CANCELLED) {
				v = new Verdict(Kind.FAILED, d.payment(), null);
			}
			else if (lookup instanceof Outcome.NotFound && OrderStatus.PAYMENT_PENDING.code().equals(r.orderStatus()) && r.recorded() == null
					&& r.aged()) {
				v = new Verdict(Kind.FAILED, null, "NOT_FOUND");
			}
		}
		if (v.kind() == Kind.MISMATCH) {
			log.error("조회 금액이 주문과 다름: 주문 {} 합계 {} 조회 금액 {} 결제 키 {}…", r.orderId(), r.total(), v.payment().totalAmount(),
					PaymentGateway.head(r.paymentKey()));
		}
		return new Settled(record(paymentId, r.orderId(), v, pgStatus(json, lookup), inTx), lookup);
	}

	/**
	 * 2.3 4 의 표. 주문 행 잠금 → 결제가 아직 pending 인지 → 쓰기. 0행·전이 거짓이면 되돌리고 unchanged. DB 오류는 되돌림 뒤 error(PE-13). 판정이
	 * PAID·WAITING·FAILED 가 아니면 쓰지 않는다.
	 */
	String record(UUID paymentId, UUID orderId, Verdict v, String pgStatus, BiConsumer<String, String> inTx) {
		String outcome = switch (v.kind()) {
			case PAID -> "paid";
			case WAITING -> "awaiting_deposit";
			case FAILED -> "failed";
			case MISMATCH -> "mismatch";
			case UNKNOWN, BAD_KEY -> "unknown";
		};
		if (v.kind() != Kind.PAID && v.kind() != Kind.WAITING && v.kind() != Kind.FAILED) {
			return outcome;
		}
		String raw = raw(json, v);
		String secret = v.kind() == Kind.FAILED ? null : v.payment().secret();
		try {
			return tx.execute(status -> {
				String now = jdbc.sql(LOCK).param(orderId).query(String.class).single();
				if (!pending(paymentId)) {
					return "unchanged";
				}
				boolean pp = OrderStatus.PAYMENT_PENDING.code().equals(now);
				boolean ad = OrderStatus.AWAITING_DEPOSIT.code().equals(now);
				boolean wrote = switch (v.kind()) {
					// 출발 상태는 잠근 주문의 상태다 — 입금 확인은 awaiting_deposit → paid
					case PAID -> (pp || ad) && finish("approved", raw, secret, paymentId)
							&& OrderStatus.move(jdbc, orderId, pp ? OrderStatus.PAYMENT_PENDING : OrderStatus.AWAITING_DEPOSIT, OrderStatus.PAID);
					case WAITING -> pp && finish("pending", raw, secret, paymentId)
							&& OrderStatus.move(jdbc, orderId, OrderStatus.PAYMENT_PENDING, OrderStatus.AWAITING_DEPOSIT);
					// payment_pending 은 결제만 — 재고는 결제대기 만료가 다음 회차에 푼다
					default -> ad ? fail(orderId, paymentId, raw) : pp && finish("failed", raw, null, paymentId);
				};
				if (!wrote) {
					status.setRollbackOnly();
					return "unchanged";
				}
				inTx.accept(pgStatus, outcome);
				return outcome;
			});
		}
		catch (DataAccessException | TransactionException e) {
			log.error("결제 결과를 장부에 적지 못했습니다: 결제 {} SQLState={}", paymentId,
					e.getMostSpecificCause() instanceof PSQLException x ? x.getSQLState() : "-");
			return "error";
		}
	}

	/** 입금 기한의 로컬 만료(2.4 4, 자기 트랜잭션). 참 = 풀었다. 0행·이미 닫힌 결제면 되돌리고 거짓. DB 오류는 던진다(부르는 쪽이 행마다 삼킨다). */
	boolean release(UUID orderId, UUID paymentId, String raw) {
		return Boolean.TRUE.equals(tx.execute(status -> {
			if (jdbc.sql(LOCK_DEPOSIT).param(orderId).query(UUID.class).optional().isEmpty()) {
				return false;
			}
			if (pending(paymentId) && fail(orderId, paymentId, raw)) {
				return true;
			}
			status.setRollbackOnly();
			return false;
		}));
	}

	/** 잠근 트랜잭션 안: move(입금대기 → 결제실패) → 상품 → 조합 → 재고 → 결제 비교-교환. 재고 문장은 결제대기 만료와 한 벌이다. */
	private boolean fail(UUID orderId, UUID paymentId, String raw) {
		if (!OrderStatus.move(jdbc, orderId, OrderStatus.AWAITING_DEPOSIT, OrderStatus.PAYMENT_FAILED)) {
			return false;
		}
		jdbc.sql(PaymentExpiry.LOCK_PRODUCTS).param(orderId).query(UUID.class).list();
		jdbc.sql(PaymentExpiry.LOCK_VARIANTS).param(orderId).query(UUID.class).list();
		jdbc.sql(PaymentExpiry.RESTORE).param(orderId).update();
		return finish("failed", raw, null, paymentId);
	}

	private boolean finish(String to, String raw, String secret, UUID paymentId) {
		return jdbc.sql(PaymentController.FINISH).params(to, raw, secret, to, paymentId).update() == 1;
	}

	private boolean pending(UUID paymentId) {
		return Boolean.TRUE.equals(jdbc.sql(PENDING).param(paymentId).query(Boolean.class).single());
	}

	/** 저장할 원문: PG 원문을 가린 것, 없으면 코드 하나(3-D record 와 같은 꼴). */
	static String raw(JsonMapper json, Verdict v) {
		return v.payment() != null ? PaymentController.mask(json, v.payment().raw())
				: v.code() != null ? json.writeValueAsString(Map.of("code", v.code())) : null;
	}

	/** 조회 원문의 status 글자(표시용 — 판정은 중립 PgState). Done 이 아니거나 글자가 없으면 null. */
	static String pgStatus(JsonMapper json, Outcome lookup) {
		if (!(lookup instanceof Outcome.Done d) || d.payment().raw() == null) {
			return null;
		}
		try {
			JsonNode s = json.readTree(d.payment().raw()).path("status");
			return s.isString() ? s.stringValue() : null;
		}
		catch (JacksonException e) {
			return null;
		}
	}
}
