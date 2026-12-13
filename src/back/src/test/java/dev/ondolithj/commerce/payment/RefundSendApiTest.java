package dev.ondolithj.commerce.payment;

import static dev.ondolithj.commerce.payment.RefundFixture.ledgerHolds;
import static dev.ondolithj.commerce.payment.RefundFixture.placed;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.ADMIN;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.CANCEL_PATH;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.JSON;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.SHOP;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.expect;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.id;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.json;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.key;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.reauthRequired;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.refundBody;
import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import dev.ondolithj.commerce.payment.PaymentGateway.Outcome;
import dev.ondolithj.commerce.payment.PaymentGateway.PgState;
import dev.ondolithj.commerce.payment.RefundFixture.Line;
import dev.ondolithj.commerce.payment.RefundFixture.Placed;
import fixture.payment.FakeGateway;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import tools.jackson.databind.JsonNode;

/**
 * 보내기 send(3-G 스펙 2.2, PG-2·4·5·6·15·16·18·19·20) — 관리 접수·전체 취소 뒤와 실행·다시 확인. 가짜 PG 는 결제마다 「PG 가 취소한 합」을 들고
 * 조회는 남은 금액 = 총액 − 그 합을, 취소는 그 합에 더한 뒤 같은 꼴을 돌려준다(적용됨). 바깥 취소·뒤늦은 적용은 시험이 그 합을 늘려 만든다. 시각은
 * SQL 로 sent_at·updated_at(고칠 수 있는 칸)을 함께 옮긴다(실제 시간이 흐른 것과 같다 — 14일은 sent_at, 냉각은 updated_at 기준). 돈을 쓰는
 * 시험은 끝마다 ledgerHolds.
 */
class RefundSendApiTest {

	static final String BUSY = "다른 환불을 보내고 있습니다";

	static final String CHANGED = "환불 상태가 이미 바뀌었습니다. 새로 고친 뒤 다시 확인하세요";

	static final String DISABLED = "결제 설정을 확인하세요";

	static final String RECORD_FAILED = "결제사 결과를 기록하지 못했습니다 — 「다시 확인」을 누르세요";

	static final AtomicInteger SEQ = new AtomicInteger();

	/** 결제 키 → 주문, 결제 키 → 가짜 PG 가 취소한 합. */
	static final Map<String, Placed> ORDERS = new ConcurrentHashMap<>();

	static final Map<String, Long> CANCELLED = new ConcurrentHashMap<>();

	static AuthFixture f;

	static TestHttp operator;

	static TestHttp refundOnly;

	static TestHttp cancelOnly;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		f.startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		for (String[] role : List.of(new String[] { "p3g_refund", "order.refund" }, new String[] { "p3g_cancel", "order.cancel" })) {
			f.sql("INSERT INTO roles (key, name) VALUES (?, '시험')", role[0]);
			f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
					+ "WHERE r.key = ? AND p.key IN ('admin.access', 'order.view', ?)", role[0], role[1]);
		}
		operator = login("operator");
		refundOnly = login("p3g_refund");
		cancelOnly = login("p3g_cancel");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@BeforeEach
	void configured() throws SQLException {
		FakeGateway.reset();
		FakeGateway.configure(f);
		ORDERS.clear();
		CANCELLED.clear();
	}

	@AfterEach
	void clear() throws SQLException {
		FakeGateway.reset();
		f.sql("TRUNCATE orders, products CASCADE");
	}

	static TestHttp login(String role) throws Exception {
		String email = "p3g-s" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, role);
		return f.loginAs(email);
	}

	record Member(UUID id, TestHttp http) {
	}

	static Member member() throws Exception {
		String email = "p3g-n" + SEQ.incrementAndGet() + "@ondolith.test";
		return new Member(f.user(email), f.loginAs(email));
	}

	/** 이 주문의 결제를 가짜 PG 에 올린다: 조회·취소가 「PG 가 취소한 합」을 따른다. */
	static void pg(Placed p) {
		ORDERS.put(p.paymentKey(), p);
		FakeGateway.onLookup = RefundSendApiTest::looked;
		FakeGateway.onCancel = RefundSendApiTest::applied;
	}

	static Outcome looked(String k) {
		Placed p = ORDERS.get(k);
		return FakeGateway.balance(k, p.orderNo(), p.total(), p.total() - CANCELLED.getOrDefault(k, 0L));
	}

	/** 취소가 적용됨 — 받은 cancelAmount 만큼 PG 의 취소 합이 는다. */
	static Outcome applied(String k) {
		CANCELLED.merge(k, (Long) FakeGateway.CANCEL_ARGS.getLast().get(2), Long::sum);
		return looked(k);
	}

	/** 우리 앱 밖(상점관리자·늦은 적용)에서 PG 가 취소한 돈. */
	static void outside(Placed p, long amount) {
		CANCELLED.merge(p.paymentKey(), amount, Long::sum);
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	static long num(String sql, Object... params) throws SQLException {
		return Long.parseLong(one(sql, params));
	}

	static HttpResponse<String> refund(TestHttp http, String base, Placed p, String key, Object... itemQty) throws Exception {
		return http.post(base + p.orderNo() + "/refunds", refundBody(key, itemQty));
	}

	static HttpResponse<String> cancel(TestHttp http, String base, Placed p, String key) throws Exception {
		return http.post(base + p.orderNo() + "/cancel", JSON.writeValueAsString(Map.of("request_key", key)));
	}

	static String path(Placed p, UUID id, String action) {
		return ADMIN + p.orderNo() + "/refunds/" + id + "/" + action;
	}

	static HttpResponse<String> act(TestHttp http, Placed p, UUID id, String action) throws Exception {
		return http.post(path(p, id, action), "");
	}

	/** 손님 접수(보내지 않는다 — 관리자가 실행한다). */
	static UUID requested(Member m, Placed p, Object... itemQty) throws Exception {
		return id(json(refund(m.http(), SHOP, p, key(), itemQty), 201));
	}

	/** 「상태|attempt|pg_code|done_via」. */
	static String row(UUID id) throws SQLException {
		return one("SELECT status || '|' || attempt || '|' || coalesce(pg_code, '') || '|' || coalesce(done_via, '') FROM refunds WHERE id = ?",
				id);
	}

	static String idem(UUID id, int attempt) {
		return "refund-" + id + "-" + attempt;
	}

	static String status(Placed p) throws SQLException {
		return one("SELECT status FROM orders WHERE id = ?", p.orderId());
	}

	static long logs(Placed p, String action) throws SQLException {
		return num("SELECT count(*) FROM operation_logs WHERE action = ? AND target_id = ?", action, p.orderNo());
	}

	/** sent_at·updated_at 을 지금보다 ago 앞으로(고칠 수 있는 칸 — 그동안 아무것도 보내지 않고 시간이 흐른 것과 같다). */
	static void sentAgo(UUID id, String ago) throws SQLException {
		f.sql("UPDATE refunds SET sent_at = now() - ?::interval, updated_at = now() - ?::interval WHERE id = ?", ago, ago, id);
	}

	/** SQL 로 만든 sent 부분 환불(created_at·sent_at 을 지난 시각으로 — created_at 은 고칠 수 없는 칸이라 INSERT 때 정한다). 장부도 맞춘다. */
	static UUID sentRow(Placed p, int qty, long amount, String createdAgo, String sentAgo) throws SQLException {
		UUID id = UUID.fromString(one("INSERT INTO refunds (order_id, payment_id, kind, status, requester, amount, request_key, sent_at, "
				+ "updated_at, created_at) VALUES (?, ?, 'partial', 'sent', 'admin', ?, ?, now() - ?::interval, now() - ?::interval, "
				+ "now() - ?::interval) RETURNING id", p.orderId(), p.paymentId(), amount, key(), sentAgo, sentAgo, createdAgo));
		f.sql("INSERT INTO refund_items (refund_id, order_item_id, quantity, amount) VALUES (?, ?, ?, ?)", id, p.items().get(0), qty, amount);
		f.sql("UPDATE order_items SET settled_quantity = settled_quantity + ? WHERE id = ?", qty, p.items().get(0));
		f.sql("UPDATE payments SET refunded_amount = refunded_amount + ? WHERE id = ?", amount, p.paymentId());
		return id;
	}

	static int active() throws Exception {
		return f.ctx.getBean(DataSource.class).unwrap(HikariDataSource.class).getHikariPoolMXBean().getActiveConnections();
	}

	static void result(JsonNode r, String status, String result) {
		assertThat(r.get("status").asString()).as(r.toString()).isEqualTo(status);
		assertThat(r.get("result").asString()).as(r.toString()).isEqualTo(result);
	}

	/** 취소 응답: 환불 행의 상태와 보내기 결과. */
	static void cancelled(JsonNode c, String status, String result) {
		assertThat(c.get("order_status").asString()).as(c.toString()).isEqualTo("cancelled");
		assertThat(c.get("refund").get("status").asString()).as(c.toString()).isEqualTo(status);
		assertThat(c.get("result").asString()).as(c.toString()).isEqualTo(result);
	}

	// ── P3G-4·6(PG) ────────────────────────────────────────────────────────────────

	@Test
	void P3G_4_같은_키_둘째는_보내지_않는다_PG_취소_1회() throws Exception {
		Member m = member();
		Placed a = placed(f, "delivered", m.id(), false, 0, new Line(10000, 2, 0));
		pg(a);
		String k = key();
		JsonNode first = json(refund(operator, ADMIN, a, k, a.items().get(0), 1), 201);
		result(first, "done", "done");
		JsonNode second = json(refund(operator, ADMIN, a, k, a.items().get(0), 1), 200);
		assertThat(second.get("refund_id").asString()).isEqualTo(first.get("refund_id").asString());
		assertThat(second.get("status").asString()).isEqualTo("done");
		assertThat(second.get("result").isNull()).isTrue();
		assertThat(List.of(FakeGateway.LOOKUPS.get(), FakeGateway.CANCELS.get())).containsExactly(1, 1);
		// 관리 접수 한 번은 기록 한 줄 — 보내기의 결과는 환불 행이 기록이다(PG-26)
		assertThat(logs(a, "order.refund")).isEqualTo(1);
		ledgerHolds(f, a.orderId());
		for (TestHttp who : List.of(m.http(), operator)) {
			FakeGateway.reset();
			Placed p = placed(f, "paid", m.id(), false, 2500, new Line(10000, 1, 0));
			pg(p);
			String base = who == operator ? ADMIN : SHOP;
			String ck = key();
			JsonNode c1 = json(cancel(who, base, p, ck), 200);
			cancelled(c1, "done", "done");
			JsonNode c2 = json(cancel(who, base, p, ck), 200);
			assertThat(c2.get("refund").get("id").asString()).isEqualTo(c1.get("refund").get("id").asString());
			assertThat(c2.get("refund").get("status").asString()).isEqualTo("done");
			assertThat(c2.get("result").isNull()).isTrue();
			assertThat(List.of(FakeGateway.LOOKUPS.get(), FakeGateway.CANCELS.get())).containsExactly(1, 1);
			assertThat(logs(p, "order.cancel")).isEqualTo(who == operator ? 1 : 0);
			assertThat(logs(p, "order.refund")).isZero();
			ledgerHolds(f, p.orderId());
		}
		// 손님 접수는 보내지 않는다(2.4 ⑪ 관리만)
		FakeGateway.reset();
		Placed c = placed(f, "delivered", m.id(), false, 0, new Line(10000, 2, 0));
		pg(c);
		JsonNode r = json(refund(m.http(), SHOP, c, key(), c.items().get(0), 1), 201);
		assertThat(r.get("status").asString()).isEqualTo("requested");
		assertThat(List.of(FakeGateway.LOOKUPS.get(), FakeGateway.CANCELS.get())).containsExactly(0, 0);
		ledgerHolds(f, c.orderId());
	}

	@Test
	void P3G_6_취소_PG_는_1회_cancelAmount_남은_금액_사유_주문_취소() throws Exception {
		Member m = member();
		Placed p = placed(f, "paid", m.id(), false, 3000, new Line(10000, 2, 0));
		pg(p);
		// 앞선 배송 전 부분 환불(관리 접수가 곧바로 보낸다 — 사유 「부분 환불」)
		UUID partial = id(json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201));
		assertThat(FakeGateway.CANCEL_ARGS.getLast()).containsExactly(p.paymentKey(), "부분 환불", 10000L, idem(partial, 1));
		JsonNode c = json(cancel(m.http(), SHOP, p, key()), 200);
		UUID row = UUID.fromString(c.get("refund").get("id").asString());
		cancelled(c, "done", "done");
		assertThat(c.get("refund").get("amount").asLong()).isEqualTo(13000);
		// 취소는 남은 금액을 명시하고 사유는 고정 글자(PG-20)
		assertThat(FakeGateway.CANCELS.get()).isEqualTo(2);
		assertThat(FakeGateway.CANCEL_ARGS.getLast()).containsExactly(p.paymentKey(), "주문 취소", 13000L, idem(row, 1));
		assertThat(List.of(row(partial), row(row))).containsExactly("done|1||pg", "done|1||pg");
		assertThat(status(p)).isEqualTo("cancelled");
		assertThat(num("SELECT v.stock FROM product_variants v JOIN order_items i ON i.variant_id = v.id WHERE i.id = ?", p.items().get(0)))
			.isEqualTo(RefundFixture.STOCK + 2);
		// PG 응답 원문은 카드 칸·secret 을 가린 뒤 환불 행에
		assertThat(one("SELECT pg_response::text FROM refunds WHERE id = ?", row)).doesNotContain("4330000000000000")
			.doesNotContain("fake-secret-0001");
		ledgerHolds(f, p.orderId());
	}

	@Test
	@Timeout(60)
	void P3G_6_PG_취소를_붙잡은_동안_주문_행은_곧바로_잠기고_이미_cancelled() throws Exception {
		Member m = member();
		Placed p = placed(f, "paid", m.id(), false, 0, new Line(10000, 1, 0));
		pg(p);
		CountDownLatch release = new CountDownLatch(1);
		FakeGateway.cancelHold = release;
		CompletableFuture<HttpResponse<String>> r;
		try {
			r = m.http().postAsync(SHOP + p.orderNo() + "/cancel", JSON.writeValueAsString(Map.of("request_key", key())),
					Duration.ofSeconds(40));
			assertThat(FakeGateway.CANCEL_ENTERED.await(30, TimeUnit.SECONDS)).isTrue();
			// PG 를 기다리는 동안 트랜잭션도 연결도 쥐지 않는다 — NOWAIT 가 곧바로 지나고(잠겨 있으면 55P03) 풀의 활성 연결이 0
			try (Connection c = f.db()) {
				c.setAutoCommit(false);
				try (PreparedStatement s = c.prepareStatement("SELECT status FROM orders WHERE id = ? FOR NO KEY UPDATE NOWAIT")) {
					s.setObject(1, p.orderId());
					try (ResultSet rs = s.executeQuery()) {
						rs.next();
						assertThat(rs.getString(1)).isEqualTo("cancelled");
					}
				}
				c.rollback();
			}
			assertThat(active()).isZero();
		}
		finally {
			release.countDown();
		}
		cancelled(json(r.get(30, TimeUnit.SECONDS), 200), "done", "done");
		ledgerHolds(f, p.orderId());
	}

	// ── P3G-8 결과 불명·14일 ─────────────────────────────────────────────────────────

	@Test
	void P3G_8_Unknown_이면_sent_와_pg_code() throws Exception {
		Placed p = placed(f, "delivered", null, false, 0, new Line(10000, 2, 0));
		pg(p);
		FakeGateway.onCancel = k -> new Outcome.Unknown("500 -");
		UUID id = id(json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201));
		assertThat(row(id)).isEqualTo("sent|1|500 -|");
		assertThat(num("SELECT count(*) FROM refunds WHERE id = ? AND sent_at IS NOT NULL", id)).isEqualTo(1);
		result(json(act(operator, p, id, "recheck"), 200), "sent", "sent");
		ledgerHolds(f, p.orderId());
		// 빈 사유는 pg_code 없이(CHECK 1~100자)
		Placed q = placed(f, "delivered", null, false, 0, new Line(10000, 2, 0));
		pg(q);
		FakeGateway.onCancel = k -> new Outcome.Unknown("");
		JsonNode r = json(refund(operator, ADMIN, q, key(), q.items().get(0), 1), 201);
		result(r, "sent", "sent");
		assertThat(row(id(r))).isEqualTo("sent|1||");
		ledgerHolds(f, q.orderId());
	}

	@Test
	void P3G_8_다시_확인_미적용이면_같은_키_refund_id_1() throws Exception {
		Placed p = placed(f, "delivered", null, false, 0, new Line(10000, 2, 0));
		pg(p);
		FakeGateway.onCancel = k -> new Outcome.Unknown("timeout");
		UUID id = id(json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201));
		FakeGateway.onCancel = RefundSendApiTest::applied;
		JsonNode r = json(act(operator, p, id, "recheck"), 200);
		result(r, "done", "done");
		assertThat(r.get("done_via").asString()).isEqualTo("pg");
		assertThat(FakeGateway.CANCEL_ARGS.stream().map(a -> a.get(3))).containsExactly(idem(id, 1), idem(id, 1));
		assertThat(FakeGateway.LOOKUPS.get()).isEqualTo(2);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_8_created_at_20일_전_sent_at_1일_전은_같은_키() throws Exception {
		Placed p = placed(f, "delivered", null, false, 0, new Line(10000, 2, 0));
		pg(p);
		UUID id = sentRow(p, 1, 10000, "20 days", "1 day");
		result(json(act(operator, p, id, "recheck"), 200), "done", "done");
		assertThat(FakeGateway.CANCEL_ARGS.stream().map(a -> a.get(3))).containsExactly(idem(id, 1));
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_8_sent_at_14일_빼기_1분은_같은_키_14일_더하기_1분은_requeued_attempt_2_NOT_APPLIED() throws Exception {
		Placed in = placed(f, "delivered", null, false, 0, new Line(10000, 2, 0));
		Placed out = placed(f, "delivered", null, false, 0, new Line(10000, 2, 0));
		pg(in);
		pg(out);
		FakeGateway.onCancel = k -> new Outcome.Unknown("timeout");
		UUID a = id(json(refund(operator, ADMIN, in, key(), in.items().get(0), 1), 201));
		UUID b = id(json(refund(operator, ADMIN, out, key(), out.items().get(0), 1), 201));
		FakeGateway.onCancel = RefundSendApiTest::applied;
		sentAgo(a, "13 days 23 hours 59 minutes");
		sentAgo(b, "14 days 1 minute");
		result(json(act(operator, in, a, "recheck"), 200), "done", "done");
		assertThat(FakeGateway.CANCEL_ARGS.getLast().get(3)).isEqualTo(idem(a, 1));
		int cancels = FakeGateway.CANCELS.get();
		JsonNode r = json(act(operator, out, b, "recheck"), 200);
		result(r, "requested", "requeued");
		assertThat(r.get("pg_code").asString()).isEqualTo("NOT_APPLIED");
		assertThat(row(b)).isEqualTo("requested|2|NOT_APPLIED|");
		assertThat(FakeGateway.CANCELS.get()).isEqualTo(cancels);
		// 다음 실행은 새 키
		result(json(act(operator, out, b, "execute"), 200), "done", "done");
		assertThat(FakeGateway.CANCEL_ARGS.getLast().get(3)).isEqualTo(idem(b, 2));
		ledgerHolds(f, in.orderId());
		ledgerHolds(f, out.orderId());
	}

	@Test
	@Timeout(60)
	void 다시_확인이_겹쳐_행이_먼저_닫히면_늦은_결과는_쓰지_않고_changed() throws Exception {
		Placed p = placed(f, "delivered", null, false, 0, new Line(10000, 2, 0));
		pg(p);
		FakeGateway.onCancel = k -> new Outcome.Unknown("timeout");
		UUID id = id(json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201));
		long logs = logs(p, "order.refund");
		CountDownLatch release = new CountDownLatch(1);
		FakeGateway.cancelHold = release;
		CompletableFuture<HttpResponse<String>> r;
		try {
			r = operator.postAsync(path(p, id, "recheck"), "", Duration.ofSeconds(40));
			assertThat(FakeGateway.CANCEL_ENTERED.await(30, TimeUnit.SECONDS)).isTrue();
			// 다른 관리자의 다시 확인이 먼저 닫았다(2.7 #7 — 기록은 비교-교환이라 하나)
			outside(p, 10000);
			f.sql("UPDATE refunds SET status = 'done', done_via = 'lookup', done_at = now() WHERE id = ?", id);
		}
		finally {
			release.countDown();
		}
		expect(r.get(30, TimeUnit.SECONDS), 409, CHANGED);
		// 같은 키 재전송 앞에 지난 코드를 지웠다(최종 검토 I-2 — pg_code 는 가장 최근에 보낸 요청의 응답이거나 비어 있다)
		assertThat(row(id)).isEqualTo("done|1||lookup");
		assertThat(logs(p, "order.refund")).isEqualTo(logs);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_8_다시_확인_적용됨이면_보내지_않고_done_lookup() throws Exception {
		Placed p = placed(f, "delivered", null, false, 0, new Line(10000, 2, 0));
		pg(p);
		FakeGateway.onCancel = k -> new Outcome.Unknown("timeout");
		UUID id = id(json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201));
		outside(p, 10000);
		JsonNode r = json(act(operator, p, id, "recheck"), 200);
		result(r, "done", "done");
		// pg_code 는 지난 시도의 기록으로 남는다
		assertThat(row(id)).isEqualTo("done|1|timeout|lookup");
		assertThat(FakeGateway.CANCELS.get()).isEqualTo(1);
		ledgerHolds(f, p.orderId());
	}

	// ── P3G-9 새 키 조건 ─────────────────────────────────────────────────────────────

	@Test
	void P3G_9_명시_거절은_sent_pg_code_declined_조회_0회() throws Exception {
		Placed p = placed(f, "delivered", null, false, 0, new Line(10000, 2, 0));
		pg(p);
		FakeGateway.onCancel = k -> new Outcome.Declined("NOT_CANCELABLE_PAYMENT");
		JsonNode r = json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201);
		result(r, "sent", "declined");
		assertThat(row(id(r))).isEqualTo("sent|1|NOT_CANCELABLE_PAYMENT|");
		// 보내기 전 조회 한 번뿐 — 거절 뒤에 조회하지 않는다
		assertThat(List.of(FakeGateway.LOOKUPS.get(), FakeGateway.CANCELS.get())).containsExactly(1, 1);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_9_냉각_전_c_eq_d_는_같은_키() throws Exception {
		Placed p = placed(f, "delivered", null, false, 0, new Line(10000, 2, 0));
		pg(p);
		FakeGateway.onCancel = k -> new Outcome.Declined("NOT_CANCELABLE_PAYMENT");
		UUID id = id(json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201));
		result(json(act(operator, p, id, "recheck"), 200), "sent", "declined");
		assertThat(FakeGateway.CANCEL_ARGS.stream().map(a -> a.get(3))).containsExactly(idem(id, 1), idem(id, 1));
		assertThat(row(id)).isEqualTo("sent|1|NOT_CANCELABLE_PAYMENT|");
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_9_냉각_뒤_c_eq_d_는_requested_attempt_더하기_1() throws Exception {
		Placed p = placed(f, "delivered", null, false, 0, new Line(10000, 2, 0));
		pg(p);
		FakeGateway.onCancel = k -> new Outcome.Declined("NOT_CANCELABLE_PAYMENT");
		UUID id = id(json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201));
		sentAgo(id, "1 hour 1 minute");
		result(json(act(operator, p, id, "recheck"), 200), "requested", "requeued");
		assertThat(row(id)).isEqualTo("requested|2|NOT_APPLIED|");
		assertThat(FakeGateway.CANCELS.get()).isEqualTo(1);
		FakeGateway.onCancel = RefundSendApiTest::applied;
		result(json(act(operator, p, id, "execute"), 200), "done", "done");
		assertThat(FakeGateway.CANCEL_ARGS.getLast().get(3)).isEqualTo(idem(id, 2));
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_9_냉각_뒤_c_eq_d_더하기_이_건은_done() throws Exception {
		Placed p = placed(f, "delivered", null, false, 0, new Line(10000, 2, 0));
		pg(p);
		FakeGateway.onCancel = k -> new Outcome.Declined("NOT_CANCELABLE_PAYMENT");
		UUID id = id(json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201));
		sentAgo(id, "1 hour 1 minute");
		outside(p, 10000);
		result(json(act(operator, p, id, "recheck"), 200), "done", "done");
		assertThat(row(id)).isEqualTo("done|1|NOT_CANCELABLE_PAYMENT|lookup");
		assertThat(FakeGateway.CANCELS.get()).isEqualTo(1);
		ledgerHolds(f, p.orderId());
	}

	/** 최종 검토 I-2 ①: 같은 키 재전송이 PG 에 나가 있는 동안 냉각이 지나도, 다른 다시 확인이 앞 응답의 거절 코드로 새 키를 열지 않는다. */
	@Test
	@Timeout(60)
	void I2_같은_키_재전송이_나가_있는_동안_냉각이_지나도_새_키를_열지_않는다() throws Exception {
		Placed p = placed(f, "delivered", null, false, 0, new Line(10000, 2, 0));
		pg(p);
		FakeGateway.onCancel = k -> new Outcome.Declined("NOT_CANCELABLE_PAYMENT");
		UUID id = id(json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201));
		CountDownLatch release = new CountDownLatch(1);
		FakeGateway.cancelHold = release;
		CompletableFuture<HttpResponse<String>> held;
		JsonNode second;
		try {
			// 냉각 전 다시 확인 — 같은 키로 다시 보내고 PG 에서 붙잡힌다
			held = operator.postAsync(path(p, id, "recheck"), "", Duration.ofSeconds(40));
			assertThat(FakeGateway.CANCEL_ENTERED.await(30, TimeUnit.SECONDS)).isTrue();
			sentAgo(id, "1 hour 1 minute");
			FakeGateway.cancelHold = null;
			second = json(act(operator, p, id, "recheck"), 200);
		}
		finally {
			release.countDown();
		}
		result(second, "sent", "declined");
		result(json(held.get(30, TimeUnit.SECONDS), 200), "sent", "declined");
		assertThat(FakeGateway.CANCEL_ARGS.stream().map(a -> a.get(3))).containsOnly(idem(id, 1));
		assertThat(row(id)).isEqualTo("sent|1|NOT_CANCELABLE_PAYMENT|");
		ledgerHolds(f, p.orderId());
	}

	/**
	 * 최종 검토 I-2 남은 창: 같은 키 요청 둘이 겹쳐 뒤 요청의 거절 코드가 먼저 기록돼도, 냉각은 가장 최근 보냄·응답(updated_at)부터라 셋째 다시
	 * 확인은 앞 요청이 나가 있는 채로 새 키를 열지 않는다(같은 키). 처음 보낸 지는 1시간이 넘었다.
	 */
	@Test
	@Timeout(60)
	void I2_같은_키_요청_둘이_겹친_뒤_셋째_다시_확인도_새_키를_열지_않는다() throws Exception {
		Placed p = placed(f, "delivered", null, false, 0, new Line(10000, 2, 0));
		pg(p);
		FakeGateway.onCancel = k -> new Outcome.Declined("NOT_CANCELABLE_PAYMENT");
		UUID id = id(json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201));
		CountDownLatch release = new CountDownLatch(1);
		FakeGateway.cancelHold = release;
		CompletableFuture<HttpResponse<String>> held;
		JsonNode third;
		try {
			held = operator.postAsync(path(p, id, "recheck"), "", Duration.ofSeconds(40));
			assertThat(FakeGateway.CANCEL_ENTERED.await(30, TimeUnit.SECONDS)).isTrue();
			// 처음 보낸 지 1시간 1분 — 방금 다시 보낸 요청(updated_at)은 그대로 둔다
			f.sql("UPDATE refunds SET sent_at = now() - interval '1 hour 1 minute' WHERE id = ?", id);
			FakeGateway.cancelHold = null;
			result(json(act(operator, p, id, "recheck"), 200), "sent", "declined");
			third = json(act(operator, p, id, "recheck"), 200);
		}
		finally {
			release.countDown();
		}
		result(third, "sent", "declined");
		result(json(held.get(30, TimeUnit.SECONDS), 200), "sent", "declined");
		assertThat(FakeGateway.CANCEL_ARGS.stream().map(a -> a.get(3))).containsOnly(idem(id, 1));
		assertThat(row(id)).isEqualTo("sent|1|NOT_CANCELABLE_PAYMENT|");
		ledgerHolds(f, p.orderId());
	}

	/** 14일이 지난 키는 다시 보내면 새 요청이다 — 방금 다시 보낸(또는 응답을 적은) 행은 냉각이 찰 때까지 보내지도 쓰지도 않는다. */
	@Test
	void I2_14일이_지났어도_방금_보낸_행은_냉각_전에_PG_취소_0_requeue_없음() throws Exception {
		Placed p = placed(f, "delivered", null, false, 0, new Line(10000, 2, 0));
		pg(p);
		FakeGateway.onCancel = k -> new Outcome.Unknown("timeout");
		UUID id = id(json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201));
		FakeGateway.onCancel = RefundSendApiTest::applied;
		f.sql("UPDATE refunds SET sent_at = now() - interval '14 days 1 minute', updated_at = now() - interval '10 minutes' WHERE id = ?", id);
		String touched = one("SELECT updated_at::text FROM refunds WHERE id = ?", id);
		result(json(act(operator, p, id, "recheck"), 200), "sent", "sent");
		assertThat(FakeGateway.CANCELS.get()).isEqualTo(1);
		assertThat(row(id)).isEqualTo("sent|1|timeout|");
		assertThat(one("SELECT updated_at::text FROM refunds WHERE id = ?", id)).isEqualTo(touched);
		// 냉각이 차면 새 키 길
		f.sql("UPDATE refunds SET updated_at = now() - interval '1 hour 1 minute' WHERE id = ?", id);
		result(json(act(operator, p, id, "recheck"), 200), "requested", "requeued");
		assertThat(FakeGateway.CANCELS.get()).isEqualTo(1);
		ledgerHolds(f, p.orderId());
	}

	/** 최종 검토 I-2 ②: 새 시도의 선점 뒤 응답 없이 끝나면(프로세스가 죽은 것과 같다) 앞 시도의 거절 코드로 냉각 뒤 새 키가 열리지 않는다. */
	@Test
	void I2_새_시도의_선점_뒤_응답이_없으면_앞_시도의_코드로_새_키를_열지_않는다() throws Exception {
		Placed p = placed(f, "delivered", null, false, 0, new Line(10000, 2, 0));
		pg(p);
		FakeGateway.onCancel = k -> new Outcome.Declined("NOT_CANCELABLE_PAYMENT");
		UUID id = id(json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201));
		sentAgo(id, "1 hour 1 minute");
		result(json(act(operator, p, id, "recheck"), 200), "requested", "requeued");
		// 지금의 재대기는 코드를 NOT_APPLIED 로 덮는다 — 앞 시도의 거절 코드가 남은 requested 행을 SQL 로 만든다
		f.sql("UPDATE refunds SET pg_code = 'NOT_CANCELABLE_PAYMENT' WHERE id = ?", id);
		FakeGateway.onCancel = k -> {
			throw new IllegalStateException("응답 없음(시험)");
		};
		assertThat(act(operator, p, id, "execute").statusCode()).isEqualTo(500);
		assertThat(row(id)).isEqualTo("sent|2||");
		sentAgo(id, "1 hour 1 minute");
		FakeGateway.onCancel = RefundSendApiTest::applied;
		result(json(act(operator, p, id, "recheck"), 200), "done", "done");
		// 같은 키(attempt 2)로 다시 보냈다 — 새 키(attempt 3)를 열지 않는다
		assertThat(FakeGateway.CANCEL_ARGS.getLast().get(3)).isEqualTo(idem(id, 2));
		assertThat(row(id)).isEqualTo("done|2||pg");
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_9_표_밖_4xx_는_냉각이_지나도_같은_키() throws Exception {
		// 어댑터는 표 밖 코드를 Unknown 으로 낸다. 어댑터가 Declined 로 잘못 내도 앱이 표를 다시 본다
		for (Outcome o : List.<Outcome>of(new Outcome.Unknown("403 FORBIDDEN_CONSECUTIVE_REQUEST"), new Outcome.Unknown("400 INVALID_REQUEST"),
				new Outcome.Declined("INVALID_REQUEST"))) {
			Placed p = placed(f, "delivered", null, false, 0, new Line(10000, 2, 0));
			pg(p);
			FakeGateway.onCancel = k -> o;
			UUID id = id(json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201));
			sentAgo(id, "1 hour 1 minute");
			JsonNode r = json(act(operator, p, id, "recheck"), 200);
			assertThat(r.get("status").asString()).as(o.toString()).isEqualTo("sent");
			assertThat(FakeGateway.CANCEL_ARGS.getLast().get(3)).as(o.toString()).isEqualTo(idem(id, 1));
			assertThat(row(id)).as(o.toString()).startsWith("sent|1|");
			ledgerHolds(f, p.orderId());
		}
	}

	@Test
	void P3G_9_Done_인데_c_프라임_eq_d_면_sent_NO_TRACE_다시_확인이_닫는다() throws Exception {
		Placed p = placed(f, "delivered", null, false, 0, new Line(10000, 2, 0));
		pg(p);
		// 200 인데 남은 금액이 그대로 — 우리 취소의 흔적이 없다
		FakeGateway.onCancel = RefundSendApiTest::looked;
		JsonNode r = json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201);
		result(r, "sent", "sent");
		UUID id = id(r);
		assertThat(row(id)).isEqualTo("sent|1|NO_TRACE|");
		assertThat(one("SELECT pg_response::text FROM refunds WHERE id = ?", id)).contains("balanceAmount").doesNotContain("4330000000000000");
		outside(p, 10000);
		result(json(act(operator, p, id, "recheck"), 200), "done", "done");
		assertThat(row(id)).isEqualTo("done|1|NO_TRACE|lookup");
		assertThat(FakeGateway.CANCELS.get()).isEqualTo(1);
		ledgerHolds(f, p.orderId());
	}

	// ── P3G-10 조회 먼저 ─────────────────────────────────────────────────────────────

	@Test
	void P3G_10_바깥_취소가_있으면_PG_취소_0회_mismatch_행_그대로() throws Exception {
		Placed p = placed(f, "delivered", null, false, 0, new Line(10000, 2, 0));
		pg(p);
		outside(p, 777);
		JsonNode r = json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201);
		result(r, "requested", "mismatch");
		UUID id = id(r);
		result(json(act(operator, p, id, "execute"), 200), "requested", "mismatch");
		expect(act(operator, p, id, "recheck"), 409, CHANGED);
		assertThat(row(id)).isEqualTo("requested|1||");
		assertThat(List.of(FakeGateway.LOOKUPS.get(), FakeGateway.CANCELS.get())).containsExactly(2, 0);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_10_c_eq_d_더하기_이_건이면_취소_0회_done() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 2, 0));
		pg(p);
		UUID id = requested(m, p, p.items().get(0), 1);
		outside(p, 10000);
		result(json(act(operator, p, id, "execute"), 200), "done", "done");
		assertThat(row(id)).isEqualTo("done|1||lookup");
		assertThat(FakeGateway.CANCELS.get()).isZero();
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_10_조회가_다른_주문번호_총액_다름_balance_없음_범위_밖이면_lookup_failed_0회() throws Exception {
		Member m = member();
		List<Function<Placed, Outcome>> bad = List.of(
				p -> FakeGateway.balance(p.paymentKey(), "20261215-P3GXXXXXXX", p.total(), p.total()),
				p -> FakeGateway.balance(p.paymentKey(), p.orderNo(), p.total() + 1, p.total() + 1),
				p -> FakeGateway.done(p.paymentKey(), p.orderNo(), p.total(), PgState.APPROVED),
				p -> FakeGateway.balance(p.paymentKey(), p.orderNo(), p.total(), p.total() + 1),
				p -> FakeGateway.balance(p.paymentKey(), p.orderNo(), p.total(), -1), p -> new Outcome.Unknown("timeout"),
				p -> new Outcome.NotFound());
		for (int i = 0; i < bad.size(); i++) {
			Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 2, 0));
			UUID id = requested(m, p, p.items().get(0), 1);
			Function<Placed, Outcome> lookup = bad.get(i);
			FakeGateway.onLookup = k -> lookup.apply(p);
			result(json(act(operator, p, id, "execute"), 200), "requested", "lookup_failed");
			assertThat(row(id)).as("경우 " + i).isEqualTo("requested|1||");
			assertThat(FakeGateway.CANCELS.get()).as("경우 " + i).isZero();
			ledgerHolds(f, p.orderId());
		}
	}

	@Test
	@Timeout(90)
	void P3G_10_같은_금액_requested_둘_동시_실행은_done_하나_changed_409_하나() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 2, 0));
		pg(p);
		UUID a = requested(m, p, p.items().get(0), 1);
		UUID b = requested(m, p, p.items().get(0), 1);
		// PG 에는 한 건(10,000)이 적용돼 있다 — 둘 다 조회에서 c = d + 이 건
		outside(p, 10000);
		CountDownLatch release = new CountDownLatch(1);
		FakeGateway.LOOKUP_ENTERED = new CountDownLatch(2);
		FakeGateway.lookupHold = release;
		CompletableFuture<HttpResponse<String>> fa;
		CompletableFuture<HttpResponse<String>> fb;
		try {
			fa = operator.postAsync(path(p, a, "execute"), "", Duration.ofSeconds(40));
			fb = operator.postAsync(path(p, b, "execute"), "", Duration.ofSeconds(40));
			assertThat(FakeGateway.LOOKUP_ENTERED.await(30, TimeUnit.SECONDS)).isTrue();
		}
		finally {
			release.countDown();
		}
		List<HttpResponse<String>> done = List.of(fa.get(30, TimeUnit.SECONDS), fb.get(30, TimeUnit.SECONDS));
		assertThat(done.stream().map(HttpResponse::statusCode)).containsExactlyInAnyOrder(200, 409);
		expect(done.stream().filter(x -> x.statusCode() == 409).findFirst().orElseThrow(), 409, CHANGED);
		assertThat(List.of(row(a), row(b))).containsExactlyInAnyOrder("done|1||lookup", "requested|1||");
		assertThat(FakeGateway.CANCELS.get()).isZero();
		ledgerHolds(f, p.orderId());
	}

	// ── P3G-11 결제당 보내는 중 하나 ──────────────────────────────────────────────────

	@Test
	@Timeout(90)
	void P3G_11_같은_결제_두_환불_동시_실행은_sent_하나_busy_하나_취소_1회() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 2, 0));
		pg(p);
		UUID a = requested(m, p, p.items().get(0), 1);
		UUID b = requested(m, p, p.items().get(0), 1);
		CountDownLatch lookups = new CountDownLatch(1);
		CountDownLatch cancels = new CountDownLatch(1);
		FakeGateway.LOOKUP_ENTERED = new CountDownLatch(2);
		FakeGateway.lookupHold = lookups;
		FakeGateway.cancelHold = cancels;
		CompletableFuture<HttpResponse<String>> fa;
		CompletableFuture<HttpResponse<String>> fb;
		try {
			fa = operator.postAsync(path(p, a, "execute"), "", Duration.ofSeconds(40));
			fb = operator.postAsync(path(p, b, "execute"), "", Duration.ofSeconds(40));
			assertThat(FakeGateway.LOOKUP_ENTERED.await(30, TimeUnit.SECONDS)).isTrue();
			lookups.countDown();
			// 이긴 쪽은 선점을 커밋하고 PG 취소에서 붙잡혀 있다 — 먼저 끝나는 것이 진 쪽
			assertThat(FakeGateway.CANCEL_ENTERED.await(30, TimeUnit.SECONDS)).isTrue();
			@SuppressWarnings("unchecked")
			HttpResponse<String> loser = (HttpResponse<String>) CompletableFuture.anyOf(fa, fb).get(30, TimeUnit.SECONDS);
			expect(loser, 409, BUSY);
		}
		finally {
			lookups.countDown();
			cancels.countDown();
		}
		List<HttpResponse<String>> all = List.of(fa.get(30, TimeUnit.SECONDS), fb.get(30, TimeUnit.SECONDS));
		assertThat(all.stream().map(HttpResponse::statusCode)).containsExactlyInAnyOrder(200, 409);
		assertThat(List.of(row(a), row(b))).containsExactlyInAnyOrder("done|1||pg", "requested|1||");
		assertThat(FakeGateway.CANCELS.get()).isEqualTo(1);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_11_A_가_sent_면_같은_금액_B_는_조회_취소_0회_busy() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 2, 0));
		pg(p);
		FakeGateway.onCancel = k -> new Outcome.Unknown("timeout");
		UUID a = id(json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201));
		// PG 는 A 를 적용했다 — B 가 조회하면 c = d + 금액으로 A 의 돈을 제 것으로 읽는다
		outside(p, 10000);
		UUID b = requested(m, p, p.items().get(0), 1);
		int lookups = FakeGateway.LOOKUPS.get();
		int cancels = FakeGateway.CANCELS.get();
		expect(act(operator, p, b, "execute"), 409, BUSY);
		assertThat(List.of(FakeGateway.LOOKUPS.get(), FakeGateway.CANCELS.get())).containsExactly(lookups, cancels);
		assertThat(List.of(row(a), row(b))).containsExactly("sent|1|timeout|", "requested|1||");
		ledgerHolds(f, p.orderId());
	}

	// ── P3G-13 종료(배송 뒤) ─────────────────────────────────────────────────────────

	@Test
	void P3G_13_배송_뒤_전_품목_done_이고_열린_환불이_없으면_refunded() throws Exception {
		for (String s : List.of("in_transit", "delivered")) {
			Placed p = placed(f, s, null, false, 3000, new Line(10000, 2, 0), new Line(5000, 1, 0));
			pg(p);
			JsonNode r = json(refund(operator, ADMIN, p, key(), p.items().get(0), 2, p.items().get(1), 1), 201);
			result(r, "done", "done");
			// 배송비는 돌려주지 않는다(배송 뒤)
			assertThat(r.get("amount").asLong()).isEqualTo(25000);
			assertThat(status(p)).as(s).isEqualTo("refunded");
			ledgerHolds(f, p.orderId());
		}
	}

	@Test
	void P3G_13_하나라도_requested_sent_면_열림() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 2, 0));
		pg(p);
		UUID open = requested(m, p, p.items().get(0), 1);
		result(json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201), "done", "done");
		assertThat(status(p)).isEqualTo("delivered");
		result(json(act(operator, p, open, "execute"), 200), "done", "done");
		assertThat(status(p)).isEqualTo("refunded");
		ledgerHolds(f, p.orderId());
		// sent 도 열림
		Placed q = placed(f, "delivered", null, false, 0, new Line(10000, 2, 0));
		pg(q);
		result(json(refund(operator, ADMIN, q, key(), q.items().get(0), 1), 201), "done", "done");
		FakeGateway.onCancel = k -> new Outcome.Unknown("timeout");
		UUID sent = id(json(refund(operator, ADMIN, q, key(), q.items().get(0), 1), 201));
		assertThat(status(q)).isEqualTo("delivered");
		outside(q, 10000);
		result(json(act(operator, q, sent, "recheck"), 200), "done", "done");
		assertThat(status(q)).isEqualTo("refunded");
		ledgerHolds(f, q.orderId());
	}

	// ── P3G-15 권한·재인증(실행·다시 확인) ─────────────────────────────────────────────

	@Test
	void P3G_15_실행_다시_확인은_order_refund_와_재인증() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 3, 0));
		pg(p);
		UUID a = requested(m, p, p.items().get(0), 1);
		FakeGateway.onCancel = k -> new Outcome.Unknown("timeout");
		UUID s = id(json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201));
		int lookups = FakeGateway.LOOKUPS.get();
		int cancels = FakeGateway.CANCELS.get();
		long logs = logs(p, "order.refund");
		assertThat(act(cancelOnly, p, a, "execute").statusCode()).isEqualTo(403);
		assertThat(act(cancelOnly, p, s, "recheck").statusCode()).isEqualTo(403);
		TestHttp op = login("operator");
		f.reauthAt(op, null);
		reauthRequired(act(op, p, a, "execute"));
		reauthRequired(act(op, p, s, "recheck"));
		assertThat(List.of(FakeGateway.LOOKUPS.get(), FakeGateway.CANCELS.get())).containsExactly(lookups, cancels);
		assertThat(List.of(row(a), row(s))).containsExactly("requested|1||", "sent|1|timeout|");
		assertThat(logs(p, "order.refund")).isEqualTo(logs);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_15_order_refund_만이면_취소된_주문의_execute_403() throws Exception {
		Member m = member();
		Placed p = placed(f, "paid", m.id(), false, 0, new Line(10000, 1, 0));
		pg(p);
		// 취소 뒤 보내기가 조회에서 멈춘다 — 취소 행은 requested
		FakeGateway.onLookup = k -> new Outcome.NotFound();
		JsonNode c = json(cancel(m.http(), SHOP, p, key()), 200);
		cancelled(c, "requested", "lookup_failed");
		UUID id = UUID.fromString(c.get("refund").get("id").asString());
		int lookups = FakeGateway.LOOKUPS.get();
		// 취소 경로 검사는 조회보다 먼저(아무것도 부르지 않는다)
		expect(act(refundOnly, p, id, "execute"), 403, CANCEL_PATH);
		assertThat(FakeGateway.LOOKUPS.get()).isEqualTo(lookups);
		assertThat(row(id)).isEqualTo("requested|1||");
		pg(p);
		result(json(act(operator, p, id, "execute"), 200), "done", "done");
		ledgerHolds(f, p.orderId());
	}

	// ── P3G-17 가상계좌 ──────────────────────────────────────────────────────────────

	@Test
	void P3G_17_가상계좌는_PG_취소_0회_virtual_account_requested() throws Exception {
		Placed p = placed(f, "delivered", null, true, 0, new Line(10000, 2, 0));
		pg(p);
		JsonNode r = json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201);
		result(r, "requested", "virtual_account");
		result(json(act(operator, p, id(r), "execute"), 200), "requested", "virtual_account");
		assertThat(List.of(FakeGateway.LOOKUPS.get(), FakeGateway.CANCELS.get())).containsExactly(2, 0);
		assertThat(row(id(r))).isEqualTo("requested|1||");
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_17_가상계좌도_조회가_c_eq_d_더하기_이_건이면_done() throws Exception {
		Placed p = placed(f, "delivered", null, true, 0, new Line(10000, 2, 0));
		pg(p);
		UUID id = id(json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201));
		// 상점관리자에서 환불했다
		outside(p, 10000);
		result(json(act(operator, p, id, "execute"), 200), "done", "done");
		assertThat(row(id)).isEqualTo("done|1||lookup");
		assertThat(FakeGateway.CANCELS.get()).isZero();
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_17_OpenAPI_와_refunds_에_계좌_칸이_없다() throws Exception {
		JsonNode docs = JSON.readTree(f.http().get("/v3/api-docs").body());
		for (String schema : List.of("RefundInput", "RefundItemInput", "CancelInput", "RefundAccepted", "CancelResult", "RefundBrief",
				"RefundResult")) {
			JsonNode s = docs.at("/components/schemas/" + schema);
			assertThat(s.isMissingNode()).as(schema).isFalse();
			assertThat(s.toString().toLowerCase()).as(schema).doesNotContain("account").doesNotContain("bank").doesNotContain("holder");
		}
		assertThat(one("SELECT string_agg(column_name, ',') FROM information_schema.columns WHERE table_name IN ('refunds', 'refund_items')"))
			.doesNotContain("account")
			.doesNotContain("bank")
			.doesNotContain("holder");
	}

	// ── PG-19 설정 꺼짐 ──────────────────────────────────────────────────────────────

	@Test
	void 설정_꺼짐이면_실행_다시_확인_503_행_그대로_손님_취소는_200_disabled() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 3, 0));
		Placed r = placed(f, "delivered", m.id(), false, 0, new Line(10000, 3, 0));
		pg(p);
		FakeGateway.onCancel = k -> new Outcome.Unknown("timeout");
		UUID s = id(json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201));
		// 같은 결제에 sent 가 있으면 busy 가 먼저다(0 단계) — requested 는 다른 주문에
		UUID a = requested(m, r, r.items().get(0), 1);
		f.sql("DELETE FROM settings WHERE key LIKE 'payment.%'");
		int lookups = FakeGateway.LOOKUPS.get();
		int cancels = FakeGateway.CANCELS.get();
		expect(act(operator, r, a, "execute"), 503, DISABLED);
		expect(act(operator, p, s, "recheck"), 503, DISABLED);
		assertThat(List.of(row(a), row(s))).containsExactly("requested|1||", "sent|1|timeout|");
		Placed q = placed(f, "paid", m.id(), false, 0, new Line(10000, 1, 0));
		cancelled(json(cancel(m.http(), SHOP, q, key()), 200), "requested", "disabled");
		assertThat(List.of(FakeGateway.LOOKUPS.get(), FakeGateway.CANCELS.get())).containsExactly(lookups, cancels);
		ledgerHolds(f, p.orderId());
		ledgerHolds(f, q.orderId());
		ledgerHolds(f, r.orderId());
	}

	// ── P3G-23 기록 실패 ─────────────────────────────────────────────────────────────

	@Test
	void P3G_23_done_쓰기가_실패하면_pg_response_만_남고_sent_관리_500_record_failed_다시_확인이_done() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", null, false, 0, new Line(10000, 2, 0));
		Placed q = placed(f, "paid", m.id(), false, 0, new Line(10000, 1, 0));
		pg(p);
		pg(q);
		UUID a;
		UUID b;
		f.sql("CREATE FUNCTION p3g_done_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'p3g'; END $$");
		try {
			f.sql("CREATE TRIGGER p3g_done_fail BEFORE UPDATE ON refunds FOR EACH ROW WHEN (NEW.status = 'done') "
					+ "EXECUTE FUNCTION p3g_done_fail()");
			expect(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 500, RECORD_FAILED);
			a = UUID.fromString(one("SELECT id FROM refunds WHERE order_id = ?", p.orderId()));
			// 손님 P-506 은 200 — 취소는 커밋됐고 환불은 sent
			JsonNode c = json(cancel(m.http(), SHOP, q, key()), 200);
			cancelled(c, "sent", "record_failed");
			b = UUID.fromString(c.get("refund").get("id").asString());
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS p3g_done_fail ON refunds");
			f.sql("DROP FUNCTION IF EXISTS p3g_done_fail()");
		}
		for (UUID id : List.of(a, b)) {
			assertThat(row(id)).isEqualTo("sent|1||");
			assertThat(one("SELECT pg_response::text FROM refunds WHERE id = ?", id)).contains("balanceAmount").doesNotContain("4330000000000000");
		}
		int cancels = FakeGateway.CANCELS.get();
		result(json(act(operator, p, a, "recheck"), 200), "done", "done");
		result(json(act(operator, q, b, "recheck"), 200), "done", "done");
		assertThat(List.of(row(a), row(b))).containsExactly("done|1||lookup", "done|1||lookup");
		assertThat(FakeGateway.CANCELS.get()).isEqualTo(cancels);
		ledgerHolds(f, p.orderId());
		ledgerHolds(f, q.orderId());
	}

	// ── P3G-22 작업 로그(실행·다시 확인) ──────────────────────────────────────────────

	@Test
	void P3G_22_실행_다시_확인_작업_로그와_기록_실패면_되돌림() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 3, 0));
		pg(p);
		UUID a = requested(m, p, p.items().get(0), 1);
		FakeGateway.onCancel = k -> new Outcome.Unknown("timeout");
		result(json(act(operator, p, a, "execute"), 200), "sent", "sent");
		FakeGateway.onCancel = RefundSendApiTest::applied;
		result(json(act(operator, p, a, "recheck"), 200), "done", "done");
		String id8 = a.toString().substring(0, 8);
		assertThat(one("SELECT string_agg(target_type || '|' || summary, ',' ORDER BY created_at) FROM operation_logs WHERE action = 'order.refund' "
				+ "AND target_id = ?", p.orderNo())).isEqualTo("order|실행 #1 · " + id8 + ",order|다시 확인 · " + id8);
		// 기록이 실패하면 선점도 되돌린다 — PG 를 부르지 않는다
		UUID b = requested(m, p, p.items().get(0), 1);
		int cancels = FakeGateway.CANCELS.get();
		f.sql("CREATE FUNCTION p3g_oplog_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'p3g'; END $$");
		try {
			f.sql("CREATE TRIGGER p3g_oplog_fail BEFORE INSERT ON operation_logs FOR EACH ROW WHEN (NEW.action = 'order.refund') "
					+ "EXECUTE FUNCTION p3g_oplog_fail()");
			assertThat(act(operator, p, b, "execute").statusCode()).isEqualTo(500);
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS p3g_oplog_fail ON operation_logs");
			f.sql("DROP FUNCTION IF EXISTS p3g_oplog_fail()");
		}
		assertThat(row(b)).isEqualTo("requested|1||");
		assertThat(FakeGateway.CANCELS.get()).isEqualTo(cancels);
		assertThat(logs(p, "order.refund")).isEqualTo(2);
		ledgerHolds(f, p.orderId());
	}
}
