package dev.ondolithj.commerce.payment;

import dev.ondolithj.commerce.payment.PaymentController.Kind;
import dev.ondolithj.commerce.payment.PaymentController.Verdict;
import dev.ondolithj.commerce.payment.PaymentGateway.Outcome;
import dev.ondolithj.commerce.payment.PaymentGateway.PgState;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * 가상계좌 입금 기한(3-E 스펙 PE-14·15, 2.4). 1분마다 기한 = min(결제 행 + 상한, 저장 원문의 PG 기한)이 지난 입금 대기를 확인 시각 차례로 20건 고른다
 * (PaymentExpiry 꼴 — 데몬 스레드 하나). 행마다 트랜잭션 밖에서 조회 → (입금 대기·취소됨이면) 우리 취소 → 불명·거절이면 재조회. 로컬 만료(결제실패·
 * 재고)는 PG 가 실패를 답했거나 우리 취소 뒤의 PG 답이 취소됨·계좌 만료일 때만이다. DONE 이면 paid 로 적는다. 그 밖은 확인 시각만 민다.
 * ponytail: 한 회차 20건 × 호출 셋 × 30초 — PG 가 멈추면 회차가 길어지고 다음 회차가 밀린다(고정 지연). 분 단위 정밀도는 필요 없다.
 */
@Component
class DepositExpiry implements DisposableBean {

	private static final Logger log = LoggerFactory.getLogger(DepositExpiry.class);

	/** ponytail: CQ24 — 코어 상한(결제 행 생성부터) 24시간은 사용자 확인 전 임의값이다. 바꾸는 곳은 여기 하나. 가상계좌를 켜는 때 다시 본다. */
	static final int CAP_HOURS = 24;

	static final String REASON = "입금 기한 만료";

	// 2.4 — 잠금 없음. PG 기한 글자는 정규식과 pg_input_is_valid 뒤에만 캐스트한다(한 행이 질의를 깨면 아무 계좌도 만료되지 않는다)
	static final String PICK = "SELECT p.id, p.order_id, p.payment_key, o.order_no, o.total_amount "
			+ "FROM payments p JOIN orders o ON o.id = p.order_id "
			+ "WHERE p.status = 'pending' AND p.kind = 'order' AND o.status = 'awaiting_deposit' "
			+ "AND clock_timestamp() >= LEAST(p.created_at + make_interval(hours => ?), "
			+ "CASE WHEN p.raw_response -> 'virtualAccount' ->> 'dueDate' "
			+ "~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}([.][0-9]{1,6})?(Z|[+-][0-9]{2}:[0-9]{2})$' "
			+ "AND pg_input_is_valid(p.raw_response -> 'virtualAccount' ->> 'dueDate', 'timestamptz') "
			+ "THEN (p.raw_response -> 'virtualAccount' ->> 'dueDate')::timestamptz END) "
			+ "ORDER BY p.updated_at, p.id LIMIT 20";

	// 2.4 3 — 확인 시각 밀기. 상태를 바꾸지 않는다(V24 트리거 목록 밖의 칸)
	private static final String TOUCH = "UPDATE payments SET updated_at = now() WHERE id = ? AND status = 'pending'";

	/** 날짜 멱등키의 「오늘」(서버 시간대 — CQ22 (가)). 시험이 고정한다. */
	volatile Clock clock = Clock.systemDefaultZone();

	private record Due(UUID id, UUID orderId, String paymentKey, String orderNo, long total) {
	}

	private final JdbcClient jdbc;

	private final JsonMapper json;

	private final PaymentSettings settings;

	private final PaymentLedger ledger;

	private final ScheduledExecutorService timer = Executors
		.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("deposit-expiry").factory());

	DepositExpiry(JdbcClient jdbc, JsonMapper json, PaymentSettings settings, PaymentLedger ledger) {
		this.jdbc = jdbc;
		this.json = json;
		this.settings = settings;
		this.ledger = ledger;
		timer.scheduleWithFixedDelay(this::sweep, 1, 1, TimeUnit.MINUTES);
	}

	void sweep() {
		PaymentGateway gateway;
		List<Due> due;
		try {
			// 결제 설정이 configured 가 아니면 고르지도 않는다(로컬 만료도 없다)
			PaymentSettings.Active active = settings.active().orElse(null);
			if (active == null) {
				return;
			}
			gateway = active.gateway();
			due = jdbc.sql(PICK)
				.param(CAP_HOURS)
				.query((rs, n) -> new Due(rs.getObject("id", UUID.class), rs.getObject("order_id", UUID.class), rs.getString("payment_key"),
						rs.getString("order_no"), rs.getLong("total_amount")))
				.list();
		}
		catch (RuntimeException e) {
			// 던지면 타이머가 멈추므로 삼킨다
			log.warn("입금 기한 만료 실패: {}", e.getClass().getSimpleName());
			return;
		}
		for (Due d : due) {
			try {
				expire(gateway, d);
			}
			catch (RuntimeException e) {
				log.warn("입금 기한 만료 실패: {}", e.getClass().getSimpleName());
			}
		}
	}

	private void expire(PaymentGateway gateway, Due d) {
		Outcome first = gateway.lookup(d.paymentKey());
		Verdict v = PaymentController.afterLookup(first, d.paymentKey(), d.orderNo(), d.total());
		// 1 — DONE 은 놓지 않고 paid. 실패·만료 상태와 다른 주문번호(M-1)는 PG 가 실패를 답한 것이다
		if (v.kind() == Kind.PAID) {
			ledger.record(d.id(), d.orderId(), v, PaymentLedger.pgStatus(json, first), (pg, outcome) -> {
			});
			return;
		}
		if (v.kind() == Kind.FAILED) {
			ledger.release(d.orderId(), d.id(), PaymentLedger.raw(json, v));
			return;
		}
		// 입금 대기(계좌 만료 칸과 무관)·같은 주문번호의 취소됨만 2 로. 정하지 못함(부분 취소 포함)·불명·금액 다름은 3
		if (v.kind() != Kind.WAITING && !cancelled(first, d)) {
			hold(d, first, "lookup");
			return;
		}
		// 2 — 전액(금액 없음)·환불 계좌 없음. 멱등키는 결제와 날짜마다 하나(14절 M-3)
		Outcome c = gateway.cancel(d.paymentKey(), REASON, null,
				"deposit-expire-" + d.id() + "-" + DateTimeFormatter.BASIC_ISO_DATE.format(LocalDate.now(clock)));
		if (cancelled(c, d)) {
			ledger.release(d.orderId(), d.id(), PaymentController.mask(json, ((Outcome.Done) c).payment().raw()));
			return;
		}
		Outcome again = gateway.lookup(d.paymentKey());
		Verdict w = PaymentController.afterLookup(again, d.paymentKey(), d.orderNo(), d.total());
		if (w.kind() == Kind.PAID) {
			ledger.record(d.id(), d.orderId(), w, PaymentLedger.pgStatus(json, again), (pg, outcome) -> {
			});
		}
		// 우리 취소 뒤의 계좌 만료 칸만 로컬 만료의 근거다(14절 I-2 — 이 칸을 판정에 쓰는 유일한 곳)
		else if (w.kind() == Kind.FAILED || cancelled(again, d) || (w.kind() == Kind.WAITING && w.payment().depositExpired())) {
			ledger.release(d.orderId(), d.id(), PaymentLedger.raw(json, w));
		}
		else {
			hold(d, again, "cancel");
		}
	}

	private static boolean cancelled(Outcome o, Due d) {
		return o instanceof Outcome.Done x && d.orderNo().equals(x.payment().orderNo()) && x.payment().state() == PgState.CANCELLED;
	}

	/** 3 — 아무것도 바꾸지 않고 확인 시각만 민다. 낱말: lookup(조회가 정하지 못함)·cancel(취소 뒤에도)·pending(PG 가 진행 중·부분 취소). */
	private void hold(Due d, Outcome last, String step) {
		jdbc.sql(TOUCH).param(d.id()).update();
		boolean pending = last instanceof Outcome.Done x && x.payment().state() == PgState.PENDING;
		log.warn("입금 기한 확인 보류: 주문 {} {}", d.orderId(), pending ? "pending" : step);
	}

	@Override
	public void destroy() throws InterruptedException {
		timer.shutdown();
		timer.awaitTermination(5, TimeUnit.SECONDS);
	}
}
