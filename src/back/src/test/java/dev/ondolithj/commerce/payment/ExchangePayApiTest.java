package dev.ondolithj.commerce.payment;

import static dev.ondolithj.commerce.payment.RefundFixture.diffPayment;
import static dev.ondolithj.commerce.payment.RefundFixture.diffPending;
import static dev.ondolithj.commerce.payment.RefundFixture.ledgerHolds;
import static dev.ondolithj.commerce.payment.RefundFixture.placed;
import static dev.ondolithj.commerce.payment.RefundFixture.variant;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.SHOP;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.expect;
import static dev.ondolithj.commerce.payment.RefundRequestApiTest.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.ondolithj.TestHttp;
import dev.ondolithj.TestShop;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import dev.ondolithj.commerce.payment.PaymentGateway.Outcome;
import dev.ondolithj.commerce.payment.PaymentGateway.PgState;
import dev.ondolithj.commerce.payment.RefundFixture.DiffPending;
import dev.ondolithj.commerce.payment.RefundFixture.Line;
import dev.ondolithj.commerce.payment.RefundFixture.Placed;
import fixture.payment.FakeGateway;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 교환 차액 결제 P-514 준비·승인(3-H2 스펙 PX-12·13, 2.4, 2.8 #5·7·8·10, P3H2-8·14(b 승인)). 차액결제대기 교환은 SQL 도우미(diffPending, Δ 2,000)로
 * 만들고 API 로 만드는 것은 「API_로_만든」 시험뿐이다. 가짜 PG 승인은 받은 주문번호 자리(교환 id)·금액으로 DONE 이다. 돈을 쓰는 시험은 끝마다
 * ledgerHolds.
 */
class ExchangePayApiTest {

	static final String CONFIRM = "/api/shop/exchange-payments/confirm";

	static final String NOTHING_TO_PAY = "결제할 차액이 없습니다";

	static final String OFF = "지금은 결제를 받지 않습니다";

	static final String BUSY = "결제를 확인하고 있습니다";

	static final String OTHER = "다른 결제를 확인하고 있습니다";

	static final String NO_PAYMENT = "확인할 결제가 없습니다. 결제를 다시 진행해 주세요";

	static final String USED_KEY = "이미 쓴 결제 정보입니다. 다시 결제해 주세요";

	static final String MISMATCH = "결제 정보가 주문과 맞지 않습니다";

	static final String DECLINED = "결제가 승인되지 않았습니다. 다른 카드로 다시 시도해 주세요";

	static final String UNKNOWN = "결제 결과를 확인하지 못했습니다. 잠시 뒤 「다시 확인」을 누르세요";

	static final String NOT_FOUND = "찾을 수 없습니다";

	static final String SITE = "http://site.ondolith.test";

	static final long DIFF = 2000;

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper JSON = JsonMapper.builder().build();

	static AuthFixture f;

	static TestHttp operator;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		f.startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		String email = "p3h2-pay-op@ondolith.test";
		f.user(email, "operator");
		operator = f.loginAs(email);
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@BeforeEach
	void configured() throws SQLException {
		FakeGateway.reset();
		FakeGateway.configure(f);
	}

	@AfterEach
	void clear() throws SQLException {
		FakeGateway.reset();
		f.sql("TRUNCATE orders, products CASCADE");
	}

	record Member(UUID id, TestHttp http) {
	}

	static Member member() throws Exception {
		String email = "p3h2-pay" + SEQ.incrementAndGet() + "@ondolith.test";
		return new Member(f.user(email), f.loginAs(email));
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	static String key() {
		return "tpay-FAKE-x" + SEQ.incrementAndGet();
	}

	static HttpResponse<String> start(TestHttp http, Placed p, UUID exchange) throws Exception {
		return http.get(SHOP + p.orderNo() + "/exchanges/" + exchange + "/payment");
	}

	/** 승인 본문 — 교환 id 는 글자 그대로(null 이면 JSON null), 키·금액은 null 이면 뺀다. */
	static String body(String returnId, String paymentKey, String amount) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("return_id", returnId);
		if (paymentKey != null) {
			m.put("payment_key", paymentKey);
		}
		if (amount != null) {
			m.put("amount", amount);
		}
		return JSON.writeValueAsString(m);
	}

	static HttpResponse<String> confirm(TestHttp http, UUID exchange, String paymentKey, String amount) throws Exception {
		return http.post(CONFIRM, body(exchange.toString(), paymentKey, amount));
	}

	/** 금액 2,000 으로 승인. */
	static HttpResponse<String> pay(TestHttp http, DiffPending d, String paymentKey) throws Exception {
		return confirm(http, d.returnId(), paymentKey, Long.toString(DIFF));
	}

	/** 키 없는 확인(손님 「다시 확인」 — PX-12). */
	static HttpResponse<String> check(TestHttp http, UUID exchange) throws Exception {
		return confirm(http, exchange, null, null);
	}

	/** 200 이고 몸이 {order_no, status: approved, amount: 2000} 셋뿐이다. */
	static void approved(HttpResponse<String> r, Placed p) {
		JsonNode b = json(r, 200);
		assertThat(b.propertyNames()).as(r.body()).containsExactlyInAnyOrder("order_no", "status", "amount");
		assertThat(List.of(b.get("order_no").asString(), b.get("status").asString(), b.get("amount").asLong())).containsExactly(p.orderNo(),
				"approved", DIFF);
	}

	static String status(Placed p) throws SQLException {
		return one("SELECT status FROM orders WHERE id = ?", p.orderId());
	}

	/** 그 교환의 차액 결제들 「상태:키」(만든 차례). */
	static String diffPayments(UUID exchange) throws SQLException {
		return one("SELECT coalesce(string_agg(status || ':' || payment_key, ',' ORDER BY created_at, id), '') FROM payments WHERE return_id = ?",
				exchange);
	}

	static int calls() {
		return FakeGateway.CONFIRMS.get() + FakeGateway.LOOKUPS.get();
	}

	static Outcome done(DiffPending d, String paymentKey, PgState state) {
		return FakeGateway.done(paymentKey, d.returnId().toString(), DIFF, state);
	}

	// ── 준비 ─────────────────────────────────────────────────────────────────────────

	@Test
	void P3H2_8_준비는_설정_꺼짐_503_상태_다름_409_응답_order_id_는_교환_id_amount_는_Δ() throws Exception {
		Member m = member();
		DiffPending d = diffPending(f, m.id(), DIFF);
		HttpResponse<String> r = start(m.http(), d.placed(), d.returnId());
		JsonNode b = json(r, 200);
		assertThat(b.propertyNames()).containsExactlyInAnyOrder("order_id", "order_name", "amount", "client_key", "success_url", "fail_url");
		assertThat(List.of(b.get("order_id").asString(), b.get("order_name").asString(), b.get("amount").asLong(), b.get("client_key").asString(),
				b.get("success_url").asString(), b.get("fail_url").asString())).containsExactly(d.returnId().toString(), "시험 상품 교환 차액", DIFF,
						FakeGateway.CLIENT_KEY, SITE + "/exchange/success", SITE + "/exchange/fail");
		assertThat(r.body()).doesNotContain("_sk_");
		f.sql("DELETE FROM settings WHERE key = 'payment.provider'");
		expect(start(m.http(), d.placed(), d.returnId()), 503, OFF);
		FakeGateway.configure(f);
		for (String s : List.of("exchange_collected", "exchange_shipped")) {
			f.sql("UPDATE orders SET status = ? WHERE id = ?", s, d.placed().orderId());
			expect(start(m.http(), d.placed(), d.returnId()), 409, NOTHING_TO_PAY);
		}
		// SQL 로만 생기는 차액 0 의 차액결제대기도 낼 것이 없다
		DiffPending zero = diffPending(f, m.id(), 0);
		expect(start(m.http(), zero.placed(), zero.returnId()), 409, NOTHING_TO_PAY);
		assertThat(calls()).isZero();
		assertThat(diffPayments(d.returnId())).isEmpty();
		ledgerHolds(f, d.placed().orderId());
	}

	/** 둘째 품목을 교환한다. order_items.product_name 은 고칠 수 없는 칸이라(V23 트리거) 둘째 품목을 「둘째 상품」으로 넣는다. */
	@Test
	void P3H2_8_준비의_order_name_은_교환한_품목의_이름() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 1, 0));
		UUID second = UUID.fromString(one("INSERT INTO order_items (order_id, product_id, variant_id, product_name, option_label, unit_price, "
				+ "quantity, discount_amount) SELECT order_id, product_id, variant_id, '둘째 상품', '', 5000, 1, 0 FROM order_items WHERE id = ? "
				+ "RETURNING id", p.items().get(0)));
		UUID x = RefundFixture.exchangeRow(f, p.orderId(), "collected", second, 1, variant(f, second, (int) DIFF, 10), DIFF);
		f.sql("UPDATE orders SET status = 'exchange_payment_pending', updated_at = now() WHERE id = ?", p.orderId());
		assertThat(json(start(m.http(), p, x), 200).get("order_name").asString()).isEqualTo("둘째 상품 교환 차액");
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H2_8_준비는_pending_차액_결제가_있으면_409() throws Exception {
		Member m = member();
		DiffPending d = diffPending(f, m.id(), DIFF);
		// failed 만 있으면 다시 낼 수 있다
		diffPayment(f, d.returnId(), "failed", DIFF);
		assertThat(start(m.http(), d.placed(), d.returnId()).statusCode()).isEqualTo(200);
		diffPayment(f, d.returnId(), "pending", DIFF);
		expect(start(m.http(), d.placed(), d.returnId()), 409, BUSY);
		assertThat(calls()).isZero();
		ledgerHolds(f, d.placed().orderId());
	}

	// ── 승인 ─────────────────────────────────────────────────────────────────────────

	@Test
	void P3H2_8_승인_Done_이면_결제_approved_주문_exchange_shipped_가짜가_받은_orderId_는_교환_id_멱등키는_결제_행_id() throws Exception {
		Member m = member();
		DiffPending d = diffPending(f, m.id(), DIFF);
		String k = key();
		approved(pay(m.http(), d, k), d.placed());
		String payment = one("SELECT id FROM payments WHERE return_id = ?", d.returnId());
		assertThat(FakeGateway.CONFIRM_ARGS).containsExactly(List.of(k, d.returnId().toString(), DIFF, payment));
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
		assertThat(one("SELECT order_id || '|' || kind || '|' || status || '|' || amount || '|' || (approved_at IS NOT NULL) || '|' || secret "
				+ "|| '|' || payment_key FROM payments WHERE id = ?::uuid", payment))
			.isEqualTo(d.placed().orderId() + "|exchange_diff|approved|2000|true|fake-secret-0001|" + k);
		assertThat(one("SELECT raw_response::text FROM payments WHERE id = ?::uuid", payment)).contains("[가림]")
			.doesNotContain("4330000000000000", "fake-secret-0001");
		assertThat(List.of(status(d.placed()), one("SELECT status FROM returns WHERE id = ?", d.returnId()))).containsExactly("exchange_shipped",
				"collected");
		ledgerHolds(f, d.placed().orderId());
		// 자체 검사 — 승인된 차액 결제가 있는데 주문이 차액결제대기면 여덟째 질의가 깨진다
		f.sql("UPDATE orders SET status = 'exchange_payment_pending' WHERE id = ?", d.placed().orderId());
		assertThatThrownBy(() -> ledgerHolds(f, d.placed().orderId())).hasMessageContaining("차액결제대기가 아니다");
	}

	@Test
	void P3H2_8_금액이_다르면_422_PG_0_결제_행_없음() throws Exception {
		Member m = member();
		DiffPending d = diffPending(f, m.id(), DIFF);
		for (long amount : List.of(DIFF + 1, DIFF - 1)) {
			expect(confirm(m.http(), d.returnId(), key(), Long.toString(amount)), 422, MISMATCH);
		}
		assertThat(calls()).isZero();
		assertThat(diffPayments(d.returnId())).isEmpty();
		assertThat(status(d.placed())).isEqualTo("exchange_payment_pending");
		ledgerHolds(f, d.placed().orderId());
	}

	@Test
	void P3H2_8_거절은_failed_새_키_승인_200() throws Exception {
		Member m = member();
		DiffPending d = diffPending(f, m.id(), DIFF);
		FakeGateway.onConfirm = (k, amount) -> new Outcome.Declined("REJECT_CARD_PAYMENT");
		String first = key();
		expect(pay(m.http(), d, first), 422, DECLINED);
		assertThat(List.of(diffPayments(d.returnId()), status(d.placed()))).containsExactly("failed:" + first, "exchange_payment_pending");
		ledgerHolds(f, d.placed().orderId());
		FakeGateway.onConfirm = null;
		String second = key();
		approved(pay(m.http(), d, second), d.placed());
		assertThat(List.of(diffPayments(d.returnId()), status(d.placed()))).containsExactly("failed:" + first + ",approved:" + second,
				"exchange_shipped");
		ledgerHolds(f, d.placed().orderId());
	}

	@Test
	void P3H2_8_실패로_닫힌_키를_다시_보내면_409_USED_KEY() throws Exception {
		Member m = member();
		DiffPending d = diffPending(f, m.id(), DIFF);
		FakeGateway.onConfirm = (k, amount) -> new Outcome.Declined("REJECT_CARD_COMPANY");
		String k = key();
		expect(pay(m.http(), d, k), 422, DECLINED);
		int before = calls();
		expect(pay(m.http(), d, k), 409, USED_KEY);
		assertThat(calls()).isEqualTo(before);
		assertThat(diffPayments(d.returnId())).isEqualTo("failed:" + k);
		ledgerHolds(f, d.placed().orderId());
	}

	/** V9: 결과 불명을 실패로 내리면 새 키가 선점되어 이중 청구가 된다 — pending 으로 남고 새 키는 409, 키 없는 확인이 조회로 닫는다(2.8 #7). */
	@Test
	void P3H2_8_불명은_pending_502_키_없는_확인은_조회로_승인() throws Exception {
		Member m = member();
		DiffPending d = diffPending(f, m.id(), DIFF);
		FakeGateway.onConfirm = (k, amount) -> new Outcome.Unknown("timeout");
		String k = key();
		expect(pay(m.http(), d, k), 502, UNKNOWN);
		assertThat(List.of(diffPayments(d.returnId()), status(d.placed()))).containsExactly("pending:" + k, "exchange_payment_pending");
		expect(start(m.http(), d.placed(), d.returnId()), 409, BUSY);
		expect(pay(m.http(), d, key()), 409, OTHER);
		assertThat(diffPayments(d.returnId())).isEqualTo("pending:" + k);
		ledgerHolds(f, d.placed().orderId());
		FakeGateway.onLookup = x -> done(d, x, PgState.APPROVED);
		approved(check(m.http(), d.returnId()), d.placed());
		assertThat(FakeGateway.CONFIRMS.get()).isEqualTo(1);
		assertThat(FakeGateway.LOOKUP_KEYS).last().isEqualTo(k);
		assertThat(List.of(diffPayments(d.returnId()), status(d.placed()))).containsExactly("approved:" + k, "exchange_shipped");
		ledgerHolds(f, d.placed().orderId());
	}

	/** V10: 입금 대기는 결과 불명처럼 pending·502(PX-12 — 카드만이라 나올 일이 없고, 승인으로 보면 돈 없이 발송한다). */
	@Test
	void P3H2_8_입금_대기는_pending_502() throws Exception {
		Member m = member();
		DiffPending d = diffPending(f, m.id(), DIFF);
		FakeGateway.onConfirm = (k, amount) -> done(d, k, PgState.WAITING);
		expect(pay(m.http(), d, key()), 502, UNKNOWN);
		assertThat(one("SELECT status || '|' || (approved_at IS NULL) || '|' || (raw_response->>'status') FROM payments WHERE return_id = ?",
				d.returnId())).isEqualTo("pending|true|WAITING_FOR_DEPOSIT");
		assertThat(status(d.placed())).isEqualTo("exchange_payment_pending");
		ledgerHolds(f, d.placed().orderId());
	}

	/** V14(2.8 #5): 첫 승인을 PG 호출 안에 세운 동안(선점은 커밋됨) 다른 키는 409 이고 차액 결제 행은 하나다. */
	@Test
	@Timeout(60)
	void P3H2_8_pending_중_다른_키는_409_선점은_하나() throws Exception {
		Member m = member();
		DiffPending d = diffPending(f, m.id(), DIFF);
		String k = key();
		FakeGateway.hold = new CountDownLatch(1);
		CompletableFuture<HttpResponse<String>> first;
		HttpResponse<String> second;
		try {
			first = m.http().postAsync(CONFIRM, body(d.returnId().toString(), k, "2000"), Duration.ofSeconds(40));
			assertThat(FakeGateway.ENTERED.await(10, TimeUnit.SECONDS)).isTrue();
			second = m.http().postAsync(CONFIRM, body(d.returnId().toString(), key(), "2000"), Duration.ofSeconds(40)).get(10, TimeUnit.SECONDS);
		}
		finally {
			FakeGateway.hold.countDown();
		}
		approved(first.get(30, TimeUnit.SECONDS), d.placed());
		expect(second, 409, OTHER);
		assertThat(FakeGateway.CONFIRMS.get()).isEqualTo(1);
		assertThat(one("SELECT count(*) FROM payments WHERE return_id = ?", d.returnId())).isEqualTo("1");
		ledgerHolds(f, d.placed().orderId());
	}

	/** Review Focus 1: 승인된 차액 결제 확인이 주문 상태 검사보다 먼저다 — 발송·도착 뒤 새로고침·응답 유실도 200. */
	@Test
	void P3H2_8_승인_뒤_주문이_발송_도착으로_가도_같은_요청은_200_PG_늘지_않음() throws Exception {
		Member m = member();
		DiffPending d = diffPending(f, m.id(), DIFF);
		String k = key();
		approved(pay(m.http(), d, k), d.placed());
		f.sql("UPDATE orders SET status = 'delivered' WHERE id = ?", d.placed().orderId());
		approved(pay(m.http(), d, k), d.placed());
		approved(check(m.http(), d.returnId()), d.placed());
		assertThat(calls()).isEqualTo(1);
		assertThat(diffPayments(d.returnId())).isEqualTo("approved:" + k);
		ledgerHolds(f, d.placed().orderId());
	}

	@Test
	void P3H2_8_키_없는_확인은_pending_없으면_409_NO_PAYMENT() throws Exception {
		Member m = member();
		DiffPending d = diffPending(f, m.id(), DIFF);
		expect(check(m.http(), d.returnId()), 409, NO_PAYMENT);
		diffPayment(f, d.returnId(), "failed", DIFF);
		expect(check(m.http(), d.returnId()), 409, NO_PAYMENT);
		assertThat(calls()).isZero();
		ledgerHolds(f, d.placed().orderId());
	}

	/** 2.8 #10: 남의 교환·다른 주문의 교환·반품 id·꼴이 아닌 id 는 한 몸 404. 주인은 된다(양성 대조). */
	@Test
	void P3H2_8_남의_교환_다른_주문의_교환_반품_id_는_404() throws Exception {
		Member m = member();
		DiffPending mine = diffPending(f, m.id(), DIFF);
		Member other = member();
		DiffPending theirs = diffPending(f, other.id(), DIFF);
		Placed returned = placed(f, "delivered", m.id(), false, 0, new Line(10000, 1, 0));
		UUID ret = RefundFixture.returnRow(f, returned.orderId(), "requested", null, null, null, returned.items().get(0), 1);
		List<HttpResponse<String>> refused = List.of(start(m.http(), theirs.placed(), theirs.returnId()),
				start(m.http(), mine.placed(), theirs.returnId()), start(m.http(), returned, ret), start(m.http(), mine.placed(), ret),
				m.http().get(SHOP + mine.placed().orderNo() + "/exchanges/abc/payment"), pay(m.http(), theirs, key()),
				check(m.http(), theirs.returnId()), confirm(m.http(), ret, key(), "2000"), m.http().post(CONFIRM, body("abc", key(), "2000")),
				m.http().post(CONFIRM, body(null, key(), "2000")));
		for (HttpResponse<String> r : refused) {
			expect(r, 404, NOT_FOUND);
		}
		assertThat(calls()).isZero();
		assertThat(one("SELECT count(*) FROM payments WHERE kind = 'exchange_diff'")).isEqualTo("0");
		assertThat(start(m.http(), mine.placed(), mine.returnId()).statusCode()).isEqualTo(200);
		approved(pay(other.http(), theirs, key()), theirs.placed());
		for (Placed p : List.of(mine.placed(), theirs.placed(), returned)) {
			ledgerHolds(f, p.orderId());
		}
	}

	/**
	 * 같은 주문에 거부된 교환(차액 100)이 남은 채 다른 교환이 차액결제대기면, 거부된 교환 id 로는 준비·승인 모두 409 — 100원만 내고 발송으로 가지
	 * 않는다(계획 「고정 문구」의 collected 조건).
	 */
	@Test
	void P3H2_8_같은_주문의_거부된_교환_id_로는_준비_승인_모두_409_PG_0() throws Exception {
		Member m = member();
		DiffPending d = diffPending(f, m.id(), DIFF);
		UUID item = d.placed().items().get(0);
		UUID rejected = RefundFixture.exchangeRow(f, d.placed().orderId(), "rejected", item, 1, variant(f, item, 100, 10), 100);
		expect(start(m.http(), d.placed(), rejected), 409, NOTHING_TO_PAY);
		expect(confirm(m.http(), rejected, key(), "100"), 409, NOTHING_TO_PAY);
		expect(check(m.http(), rejected), 409, NOTHING_TO_PAY);
		assertThat(calls()).isZero();
		assertThat(one("SELECT count(*) FROM payments WHERE kind = 'exchange_diff'")).isEqualTo("0");
		assertThat(status(d.placed())).isEqualTo("exchange_payment_pending");
		ledgerHolds(f, d.placed().orderId());
	}

	/** Review Focus 4: grant 가 없으면 준비·승인 모두 한 몸 404 이고 세션을 만들지 않는다. 주문 조회로 grant 를 받으면 된다. */
	@Test
	void P3H2_8_비회원_grant_는_200_없으면_준비_승인_모두_404() throws Exception {
		DiffPending d = diffPending(f, null, DIFF);
		long sessions = f.sessions();
		TestHttp none = f.http();
		for (HttpResponse<String> r : List.of(start(none, d.placed(), d.returnId()), pay(none, d, key()), check(none, d.returnId()))) {
			expect(r, 404, NOT_FOUND);
			assertThat(r.headers().allValues("Set-Cookie")).noneMatch(c -> c.startsWith("SESSION="));
		}
		assertThat(f.sessions()).isEqualTo(sessions);
		TestHttp other = member().http();
		expect(start(other, d.placed(), d.returnId()), 404, NOT_FOUND);
		expect(pay(other, d, key()), 404, NOT_FOUND);
		assertThat(calls()).isZero();
		assertThat(diffPayments(d.returnId())).isEmpty();
		TestHttp withGrant = f.http();
		json(withGrant.post(SHOP + "guest", JSON.writeValueAsString(Map.of("order_no", d.placed().orderNo(), "contact", RefundFixture.PHONE))),
				200);
		assertThat(start(withGrant, d.placed(), d.returnId()).statusCode()).isEqualTo(200);
		approved(pay(withGrant, d, key()), d.placed());
		assertThat(status(d.placed())).isEqualTo("exchange_shipped");
		ledgerHolds(f, d.placed().orderId());
	}

	/** 기본 한도(분당 5)로 따로 띄운다 — 공용 fixture 는 결제 한도를 크게 준다(PaymentApiTest.P3D_18 꼴). 분 창이 바뀌면 한 번 다시 돈다. */
	@Test
	void P3H2_8_같은_교환의_여섯째_승인은_429_Retry_After() throws Exception {
		try (AuthFixture g = new AuthFixture()) {
			g.pg.start();
			TestShop.mark(g.pg.getJdbcUrl(), g.pg.getUsername(), g.pg.getPassword());
			g.startWith(false);
			FakeGateway.configure(g);
			AuthFixture saved = f;
			f = g;
			try {
				long window = System.currentTimeMillis() / 60_000;
				try {
					limited();
				}
				catch (AssertionError e) {
					if (System.currentTimeMillis() / 60_000 == window) {
						throw e;
					}
					limited();
				}
			}
			finally {
				f = saved;
			}
		}
	}

	/** 새 교환으로 키 없는 확인 다섯(409) 뒤 여섯째·키를 실은 승인이 429. */
	static void limited() throws Exception {
		Member m = member();
		DiffPending d = diffPending(f, m.id(), DIFF);
		for (int i = 0; i < 5; i++) {
			expect(check(m.http(), d.returnId()), 409, NO_PAYMENT);
		}
		HttpResponse<String> sixth = check(m.http(), d.returnId());
		assertThat(sixth.statusCode()).as(sixth.body()).isEqualTo(429);
		assertThat(sixth.headers().firstValue("Retry-After")).hasValueSatisfying(v -> assertThat(Long.parseLong(v)).isBetween(1L, 60L));
		assertThat(pay(m.http(), d, key()).statusCode()).isEqualTo(429);
		assertThat(calls()).isZero();
		assertThat(diffPayments(d.returnId())).isEmpty();
		ledgerHolds(f, d.placed().orderId());
	}

	@Test
	void P3H2_8_P514_API_로_만든_차액결제대기도_승인된다() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 1, 0));
		UUID item = p.items().get(0);
		UUID x = ExchangeRequestApiTest.created(ExchangeRequestApiTest.ask(m.http(), p, item, 1, variant(f, item, (int) DIFF, 5), "색을 바꿔 주세요"),
				DIFF);
		assertThat(ExchangeRequestApiTest.collect(operator, p, x).statusCode()).isEqualTo(204);
		assertThat(json(operator.post(ExchangeRequestApiTest.path(p, x, "complete"), ""), 200).get("order_status").asString())
			.isEqualTo("exchange_payment_pending");
		JsonNode s = json(start(m.http(), p, x), 200);
		assertThat(List.of(s.get("order_id").asString(), s.get("amount").asLong())).containsExactly(x.toString(), DIFF);
		approved(confirm(m.http(), x, key(), "2000"), p);
		assertThat(status(p)).isEqualTo("exchange_shipped");
		ledgerHolds(f, p.orderId());
	}

	/** P3H2-14(b): CSRF 없으면 403·상태 그대로. 같은 본문에 CSRF 를 실으면 된다(양성 대조). */
	@Test
	void P3H2_14_P514_승인은_CSRF_없으면_403_상태_그대로() throws Exception {
		Member m = member();
		DiffPending d = diffPending(f, m.id(), DIFF);
		String b = body(d.returnId().toString(), key(), "2000");
		assertThat(m.http().postRaw(CONFIRM, b).statusCode()).isEqualTo(403);
		assertThat(calls()).isZero();
		assertThat(diffPayments(d.returnId())).isEmpty();
		assertThat(status(d.placed())).isEqualTo("exchange_payment_pending");
		approved(m.http().post(CONFIRM, b), d.placed());
		ledgerHolds(f, d.placed().orderId());
	}
}
