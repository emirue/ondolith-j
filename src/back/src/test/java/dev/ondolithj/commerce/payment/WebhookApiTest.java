package dev.ondolithj.commerce.payment;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import dev.ondolithj.commerce.payment.PaymentGateway.Outcome;
import dev.ondolithj.commerce.payment.PaymentGateway.PgState;
import dev.ondolithj.commerce.payment.PaymentGateway.WebhookCheck;
import dev.ondolithj.commerce.payment.PaymentGateway.WebhookEvent;
import dev.ondolithj.commerce.payment.PaymentGateway.WebhookKind;
import fixture.payment.FakeGateway;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Base64;
import java.util.Deque;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.util.AopTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 웹훅 수신 P-905·처리 큐(3-E 스펙 2.1·2.2, PE-2~10·25·26, P3E-3·4·16). 가짜 PG(fixture.payment)가 서명 판정·조회 결과를 정하고 횟수를 센다 —
 * 바깥 망을 부르지 않는다. 진짜 서명을 끝까지 보는 시험만 onVerify 에 TossGateway::verify 를 꽂는다. 처리는 큐 스레드라 행의 status 를 상한 있는
 * 폴링(10초·50ms)으로 기다린다. 재시도 간격은 0s 로 띄운다 — 기본(2s,10s,60s)이면 결과 불명 일감 하나가 단일 워커를 72초 붙잡는다. 이 패키지의
 * 시험 클래스에는 스프링 애너테이션을 달지 않는다(shop 컨텍스트의 스캔이 닿는다).
 */
class WebhookApiTest {

	static final String HOOK = "/api/webhooks/payment/toss";

	static final String JSON = "application/json";

	static final String TIME = "tosspayments-webhook-transmission-time";

	static final String SIGNATURE = "tosspayments-webhook-signature";

	static final String ALPHABET = "34679ACDEFGHJKMNPQRTUVWXY";

	static final SecureRandom RANDOM = new SecureRandom();

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper MAPPER = JsonMapper.builder().build();

	static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");

	static AuthFixture f;

	/** 처리기 빈은 @PublicApi(메서드 보안) 프록시다 — 칸은 대상 객체의 것이다. */
	static WebhookController hook;

	static final String[] ARGS = { "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'",
			"--ondolithj.webhook.retry-delays=0s,0s,0s" };

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().startShop(false, ARGS);
		hook = AopTestUtils.getUltimateTargetObject(f.ctx.getBean(WebhookController.class));
		f.ctx.getBean(PaymentExpiry.class).destroy();
		f.ctx.getBean(DepositExpiry.class).destroy();
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@BeforeEach
	void fake() throws SQLException {
		FakeGateway.reset();
		FakeGateway.configure(f);
		FakeGateway.configureWebhookKey(f);
	}

	/** 큐가 빌 때까지 기다린 뒤 지운다 — 앞 시험의 일감이 다음 시험의 가짜 셈을 올리지 않게. */
	@AfterEach
	void clear() throws Exception {
		idle();
		f.sql("TRUNCATE orders, order_items, order_agreements, payments, carts, products, categories CASCADE");
	}

	static void idle() throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
		while (hook.executor.getActiveCount() > 0 || !hook.executor.getQueue().isEmpty()) {
			if (System.nanoTime() > deadline) {
				throw new AssertionError("웹훅 큐가 10초 안에 비지 않았다");
			}
			Thread.sleep(50);
		}
	}

	static byte[] bytes(int n) {
		byte[] b = new byte[n];
		Arrays.fill(b, (byte) 'a');
		return b;
	}

	/** P3E-3 ④: 토큰 없는 웹훅 POST 는 CSRF 에 막히지 않고, 같은 순간 다른 공개 POST 와 뒤에 조각이 붙은 변형은 막힌다(CSRF 가 먼저). */
	@Test
	void P3E_3_4_토큰_없는_웹훅_POST_는_CSRF_403_이_아니다_다른_공개_POST_와_변형은_403() throws Exception {
		TestHttp anon = f.http();
		HttpResponse<String> hook = anon.postRaw(HOOK, "{}");
		assertThat(hook.statusCode()).as(hook.body()).isNotEqualTo(403);
		for (String p : List.of("/api/shop/payments/confirm", "/api/shop/cart/items", HOOK + "/x")) {
			assertThat(anon.postRaw(p, "{}").statusCode()).as(p).isEqualTo(403);
		}
	}

	/** 개요 4.5-5: 제외는 그 경로 하나 — 접두로 넓히지 않는다. */
	@Test
	void P3E_3_4_CSRF_제외는_SecurityConfig_에_정확히_하나() throws Exception {
		String src = Files.readString(Path.of("src/main/java/dev/ondolithj/shared/SecurityConfig.java"));
		assertThat(src.split("ignoringRequestMatchers", -1)).hasSize(2);
		assertThat(src).contains("PathPatternRequestMatcher.pathPattern(HttpMethod.POST, \"/api/webhooks/payment/{pg}\")");
	}

	@Test
	void P3E_3_5_Content_Length_64KiB_더하기_1_은_413() throws Exception {
		HttpResponse<String> r = f.http().send("POST", HOOK, JSON, bytes(65_537), false, false);
		assertThat(r.statusCode()).isEqualTo(413);
		assertThat(r.body()).doesNotContain("aaaa");
	}

	@Test
	void P3E_3_5_끝_슬래시_변형도_Content_Length_64KiB_더하기_1_에서_413() throws Exception {
		assertThat(f.http().send("POST", HOOK + "/", JSON, bytes(65_537), false, false).statusCode()).isEqualTo(413);
	}

	@Test
	void P3E_3_5_정확히_64KiB_는_413_이_아니다() throws Exception {
		assertThat(f.http().send("POST", HOOK, JSON, bytes(65_536), false, false).statusCode()).isNotEqualTo(413);
	}

	/**
	 * 세션을 읽지도 만들지도 않는다(PE-26). XSRF-TOKEN 쿠키는 실릴 수 있다 — CsrfFilter 가 제외 검사보다 먼저 토큰을 읽는다(스펙 9절 1 결과,
	 * 주 세션 결정 (가)). 경로 제외 자체는 403 없이 동작한다.
	 */
	@Test
	void P3E_3_응답에_SESSION_쿠키가_없고_세션_행이_그대로다() throws Exception {
		long sessions = f.sessions();
		TestHttp anon = f.http();
		for (byte[] body : List.of("{}".getBytes(StandardCharsets.UTF_8), bytes(65_537))) {
			HttpResponse<String> r = anon.send("POST", HOOK, JSON, body, false, false);
			assertThat(r.statusCode()).as(r.body()).isNotEqualTo(403);
			assertThat(r.headers().allValues("Set-Cookie")).as(r.statusCode() + " " + r.body())
				.noneMatch(c -> c.startsWith("SESSION="));
		}
		assertThat(anon.cookie("SESSION")).isNull();
		assertThat(f.sessions()).isEqualTo(sessions);
	}

	// ── 도우미 ─────────────────────────────────────────────────────────────────────────

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	record Row(UUID order, String no, long total, UUID payment, String key) {
	}

	static UUID variant(int stock) throws SQLException {
		UUID p = ProductsApiTest.product(f, "p3e-w" + SEQ.incrementAndGet(), 1000, true);
		f.sql("UPDATE product_variants SET stock = ? WHERE product_id = ?", stock, p);
		return UUID.fromString(one("SELECT id FROM product_variants WHERE product_id = ?", p));
	}

	/** SQL 로 주문(상태 orderStatus, 품목은 조합·수량 짝)과 주문결제 하나(상태 status, secret 은 null 가능). */
	static Row row(String orderStatus, String status, String secret, Object... variantQuantity) throws SQLException {
		StringBuilder no = new StringBuilder("20261212-");
		for (int i = 0; i < 10; i++) {
			no.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
		}
		int total = variantQuantity.length == 0 ? 1000 : 0;
		for (int i = 1; i < variantQuantity.length; i += 2) {
			total += 1000 * (Integer) variantQuantity[i];
		}
		UUID id = UUID.fromString(one("INSERT INTO orders (order_no, status, subtotal_amount, discount_amount, shipping_fee, total_amount, "
				+ "orderer_email, orderer_phone, receiver_name, receiver_phone, postcode, address1) VALUES "
				+ "(?, ?, ?, 0, 0, ?, 'p3e-order@ondolith.test', '01000000000', '시험 손님', '01000000000', '01234', '시험시 시험로 1') "
				+ "RETURNING id", no.toString(), orderStatus, total, total));
		for (int i = 0; i < variantQuantity.length; i += 2) {
			f.sql("INSERT INTO order_items (order_id, product_id, variant_id, product_name, option_label, unit_price, quantity, "
					+ "discount_amount) SELECT ?, product_id, id, '시험 상품', '', 1000, ?, 0 FROM product_variants WHERE id = ?", id,
					variantQuantity[i + 1], variantQuantity[i]);
		}
		String key = "tpay-FAKE-w" + SEQ.incrementAndGet();
		UUID pay = UUID.fromString(one("INSERT INTO payments (order_id, kind, status, pg, payment_key, amount, secret, approved_at) VALUES "
				+ "(?, 'order', ?, 'toss', ?, ?, ?, CASE WHEN ? = 'approved' THEN now() END) RETURNING id", id, status, key, total, secret,
				status));
		return new Row(id, no.toString(), total, pay, key);
	}

	static Row pending() throws SQLException {
		return row("payment_pending", "pending", null);
	}

	/** 결제 상태 알림(토스 꼴 원문 — 저장 전에 가린다). 이벤트 키는 어댑터가 만드는 꼴 그대로다. */
	static WebhookEvent payment(Row r, String status) {
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("paymentKey", r.key());
		data.put("orderId", r.no());
		data.put("status", status);
		data.put("totalAmount", 999_999);
		data.put("card", Map.of("number", "4330000000000000"));
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("eventType", "PAYMENT_STATUS_CHANGED");
		body.put("createdAt", "2026-12-12T12:00:00.000000");
		body.put("data", data);
		return new WebhookEvent("PAYMENT_STATUS_CHANGED:" + r.key() + ":" + status, "PAYMENT_STATUS_CHANGED", WebhookKind.PAYMENT,
				r.no(), r.key(), null, MAPPER.writeValueAsString(body));
	}

	/** 입금 알림(본문에 status·secret — status 는 판정에 쓰지 않는다). */
	static WebhookEvent deposit(Row r, String secret, String status) {
		String tx = "tx-FAKE-" + SEQ.incrementAndGet();
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("createdAt", "2026-12-12T12:00:00.000000");
		body.put("secret", secret);
		body.put("status", status);
		body.put("transactionKey", tx);
		body.put("orderId", r.no());
		return new WebhookEvent("DEPOSIT_CALLBACK:" + r.no() + ":" + tx + ":" + status, "DEPOSIT_CALLBACK", WebhookKind.DEPOSIT, r.no(),
				null, secret, MAPPER.writeValueAsString(body));
	}

	/** 가짜 판정이 이 알림을 Verified 로 내고, 원문 바이트를 토큰 없이 보낸다. */
	static HttpResponse<String> send(WebhookEvent e) throws Exception {
		FakeGateway.onVerify = (k, h, b, n) -> new WebhookCheck.Verified(e);
		return f.http().send("POST", HOOK, JSON, e.raw().getBytes(StandardCharsets.UTF_8), false, false);
	}

	static void empty(HttpResponse<String> r, int status) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
		assertThat(r.body()).isEmpty();
	}

	/** 행의 status|outcome 이 received 를 벗어날 때까지(10초·50ms). */
	static String settled(WebhookEvent e) throws Exception {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
		while (true) {
			String s = one("SELECT (SELECT status || '|' || coalesce(outcome, '') FROM webhook_events WHERE event_id = ?)", e.eventKey());
			if (s != null && !s.startsWith("received")) {
				return s;
			}
			if (System.nanoTime() > deadline) {
				throw new AssertionError("행이 10초 안에 처리되지 않았다: " + s);
			}
			Thread.sleep(50);
		}
	}

	/** 거부 로그 창을 지난 것으로 당긴다(처리기의 시각·셈 두 칸 — 처리기와 같은 잠금 안에서). reset 이면 삼킨 수도 비운다. */
	static void expire(boolean reset) {
		synchronized (hook) {
			hook.rejectFrom = System.nanoTime() - TimeUnit.SECONDS.toNanos(11);
			if (reset) {
				hook.rejected = 0;
			}
		}
	}

	static long rows() throws SQLException {
		return Long.parseLong(one("SELECT count(*) FROM webhook_events"));
	}

	static String state(Row r) throws SQLException {
		return one("SELECT o.status || '|' || p.status FROM orders o JOIN payments p ON p.order_id = o.id WHERE p.id = ?", r.payment());
	}

	static int stock(UUID v) throws SQLException {
		return Integer.parseInt(one("SELECT stock FROM product_variants WHERE id = ?", v));
	}

	/** 결제 키마다 조회 결과를 차례로 — 마지막 것은 되풀이한다. */
	static void lookups(String key, Outcome... plan) {
		Deque<Outcome> q = new ArrayDeque<>(List.of(plan));
		FakeGateway.onLookup = k -> {
			synchronized (q) {
				return q.size() > 1 ? q.poll() : q.peek();
			}
		};
	}

	static Outcome.Done done(Row r, PgState state) {
		return FakeGateway.done(r.key(), r.no(), r.total(), state);
	}

	/** "v1:" + base64(HMAC-SHA256(key, 본문 ‖ ":" ‖ 시각)) — 시험이 만든 서명(공식 예제 값은 없다). */
	static String sign(byte[] key, byte[] body, String time) throws Exception {
		Mac mac = Mac.getInstance("HmacSHA256");
		mac.init(new SecretKeySpec(key, "HmacSHA256"));
		mac.update(body);
		mac.update((":" + time).getBytes(StandardCharsets.UTF_8));
		return "v1:" + Base64.getEncoder().encodeToString(mac.doFinal());
	}

	static HttpResponse<String> signed(byte[] body, String signature, String time) throws Exception {
		return f.http().send("POST", HOOK, JSON, body, false, false, TIME + ": " + time, SIGNATURE + ": " + signature);
	}

	// ── P3E-3 수신 ─────────────────────────────────────────────────────────────────────

	@Test
	void P3E_3_1_같은_본문_두_번은_둘_다_200_행_하나_조회_한_번() throws Exception {
		Row r = pending();
		FakeGateway.onLookup = k -> done(r, PgState.APPROVED);
		WebhookEvent e = payment(r, "DONE");
		empty(send(e), 200);
		empty(send(e), 200);
		assertThat(settled(e)).isEqualTo("done|paid");
		idle();
		assertThat(rows()).isEqualTo(1);
		assertThat(FakeGateway.LOOKUPS.get()).isEqualTo(1);
	}

	/** 2.8 #6: 같은 이벤트 두 건이 함께 — UNIQUE 가 하나만, 진 쪽은 기다린 뒤 200 중복. */
	@Test
	@Timeout(60)
	void P3E_3_1_원시_연결이_INSERT_를_쥔_동안_같은_이벤트는_기다린_뒤_200_중복() throws Exception {
		Row r = pending();
		WebhookEvent e = payment(r, "DONE");
		FakeGateway.onVerify = (k, h, b, n) -> new WebhookCheck.Verified(e);
		CompletableFuture<HttpResponse<String>> second;
		try (Connection c = f.db()) {
			c.createStatement().execute("SET lock_timeout = '20s'");
			c.setAutoCommit(false);
			try (PreparedStatement s = c.prepareStatement("INSERT INTO webhook_events (pg, event_id, event_type, order_id, payment_id, payload) "
					+ "VALUES ('toss', ?, 'PAYMENT_STATUS_CHANGED', ?, ?, '{}'::jsonb)")) {
				s.setString(1, e.eventKey());
				s.setObject(2, r.order());
				s.setObject(3, r.payment());
				s.execute();
			}
			second = f.http().postAsync(HOOK, e.raw(), Duration.ofSeconds(40));
			f.awaitLockWaiters(1);
			c.commit();
		}
		empty(second.get(30, TimeUnit.SECONDS), 200);
		assertThat(rows()).isEqualTo(1);
		assertThat(one("SELECT payload::text FROM webhook_events")).isEqualTo("{}");
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
	}

	@Test
	void P3E_3_2_Rejected_는_400_빈_본문_행_0_조회_0() throws Exception {
		pending();
		for (String reason : List.of("signature", "time", "no_header", "shape")) {
			FakeGateway.onVerify = (k, h, b, n) -> new WebhookCheck.Rejected(reason);
			empty(f.http().send("POST", HOOK, JSON, "{}".getBytes(StandardCharsets.UTF_8), false, false), 400);
		}
		assertThat(rows()).isZero();
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
		assertThat(FakeGateway.VERIFY_KEYS).containsOnly(FakeGateway.WEBHOOK_KEY).hasSize(4);
	}

	@Test
	void P3E_3_2_보안_키_없음_400() throws Exception {
		Row r = pending();
		f.sql("DELETE FROM settings WHERE key = 'payment.webhook_key'");
		empty(send(payment(r, "DONE")), 400);
		// 열 수 없는 보안 키(다른 봉인 키로 봉인한 값)도 같다
		f.sql("INSERT INTO settings (key, value) VALUES ('payment.webhook_key', ?)",
				new dev.ondolithj.shared.Seal(dev.ondolithj.config.ConfigFile.newSealKey()).seal("payment.webhook_key", FakeGateway.WEBHOOK_KEY));
		empty(send(payment(r, "DONE")), 400);
		assertThat(FakeGateway.WEBHOOKS.get()).isZero();
		assertThat(rows()).isZero();
	}

	/** 서명이 맞은 진짜 알림인데 우리 주문이 없다 = 설정 어긋남 — 재전송·실패 메일이 운영자에게 알린다(PE-6). */
	@Test
	void P3E_3_2_서명이_맞고_주문번호가_없으면_400_행_0() throws Exception {
		Row r = pending();
		WebhookEvent ghost = new WebhookEvent("PAYMENT_STATUS_CHANGED:" + r.key() + ":DONE", "PAYMENT_STATUS_CHANGED", WebhookKind.PAYMENT,
				"20261212-AAAAAAAAAA", r.key(), null, "{}");
		empty(send(ghost), 400);
		WebhookEvent shape = new WebhookEvent("PAYMENT_STATUS_CHANGED:" + r.key() + ":DONE", "PAYMENT_STATUS_CHANGED", WebhookKind.PAYMENT,
				"order-FAKE-1", r.key(), null, "{}");
		empty(send(shape), 400);
		assertThat(rows()).isZero();
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
	}

	/** 3-H2 PX-12·P3H2-14(b): 차액 결제의 orderId 는 교환 id(UUID 꼴) — 서명이 맞으면 기록 없이 200. 둘 다 아닌 꼴의 400 은 위 시험 그대로. */
	@Test
	void P3H2_14_서명이_맞은_웹훅의_orderId_가_UUID_꼴이면_200_webhook_events_0행() throws Exception {
		Row r = pending();
		WebhookEvent diff = new WebhookEvent("PAYMENT_STATUS_CHANGED:" + r.key() + ":DONE", "PAYMENT_STATUS_CHANGED", WebhookKind.PAYMENT,
				UUID.randomUUID().toString(), r.key(), null, "{}");
		empty(send(diff), 200);
		idle();
		assertThat(rows()).isZero();
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
	}

	/** PE-8: 입금 알림은 그 주문의 secret 과 상수 시간 비교로 맞아야 한다 — 아직 없거나 다르면 400(재전송이 다시 가져온다). */
	@Test
	void P3E_3_2_입금_알림의_secret_다름_아직_없음은_400() throws Exception {
		Row none = row("payment_pending", "pending", null);
		empty(send(deposit(none, "fake-secret-0001", "DONE")), 400);
		Row other = row("awaiting_deposit", "pending", "fake-secret-0001");
		empty(send(deposit(other, "fake-secret-9999", "DONE")), 400);
		assertThat(rows()).isZero();
		FakeGateway.onLookup = k -> done(other, PgState.WAITING);
		WebhookEvent ok = deposit(other, "fake-secret-0001", "DONE");
		empty(send(ok), 200);
		assertThat(settled(ok)).isEqualTo("done|unchanged");
		assertThat(one("SELECT payment_id FROM webhook_events")).isEqualTo(other.payment().toString());
	}

	@Test
	void P3E_3_2_우리_주문의_모르는_결제_키와_Ignored_는_200_행_0() throws Exception {
		Row r = pending();
		WebhookEvent abandoned = new WebhookEvent("PAYMENT_STATUS_CHANGED:tpay-FAKE-gone:EXPIRED", "PAYMENT_STATUS_CHANGED",
				WebhookKind.PAYMENT, r.no(), "tpay-FAKE-gone", null, "{}");
		empty(send(abandoned), 200);
		FakeGateway.onVerify = (k, h, b, n) -> new WebhookCheck.Ignored("CANCEL_STATUS_CHANGED");
		empty(f.http().send("POST", HOOK, JSON, "{}".getBytes(StandardCharsets.UTF_8), false, false), 200);
		idle();
		assertThat(rows()).isZero();
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
	}

	@Test
	void P3E_3_5_정확히_64KiB_는_200() throws Exception {
		FakeGateway.onVerify = (k, h, b, n) -> new WebhookCheck.Ignored(String.valueOf(b.length));
		empty(f.http().send("POST", HOOK, JSON, bytes(65_536), false, false), 200);
		empty(f.http().send("POST", HOOK, JSON, bytes(65_536), true, false), 200);
		assertThat(FakeGateway.WEBHOOKS.get()).isEqualTo(2);
	}

	/** 길이 없는 본문은 처리기가 byte[] 를 읽을 때 필터의 셈이 64 KiB + 1 바이트째에 끊는다. */
	@Test
	void P3E_3_5_chunked_64KiB_더하기_1_은_413() throws Exception {
		HttpResponse<String> r = f.http().send("POST", HOOK, JSON, bytes(65_537), true, false);
		assertThat(r.statusCode()).isEqualTo(413);
		assertThat(r.body()).doesNotContain("aaaa");
		assertThat(FakeGateway.WEBHOOKS.get()).isZero();
	}

	/** 14절 M-1·9절 9 결과: 퍼센트 인코딩 경로는 필터 접두에 걸리지 않아 1 MiB 를 받지만 처리기에 닿고, 처리기 첫 줄이 413 이다. */
	@Test
	void P3E_3_5_인코딩_경로의_64KiB_더하기_1_은_413_행_0_verify_0() throws Exception {
		pending();
		FakeGateway.onVerify = (k, h, b, n) -> new WebhookCheck.Ignored("x");
		empty(f.http().send("POST", "/api/webhook%73/payment/toss", JSON, bytes(2), false, false), 200);
		assertThat(FakeGateway.WEBHOOKS.get()).isEqualTo(1);
		HttpResponse<String> r = f.http().send("POST", "/api/webhook%73/payment/toss", JSON, bytes(65_537), false, false);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(413);
		assertThat(FakeGateway.WEBHOOKS.get()).isEqualTo(1);
		assertThat(rows()).isZero();
	}

	@Test
	void P3E_3_404_는_pg_paypal_과_결제_사용_안_함() throws Exception {
		FakeGateway.onVerify = (k, h, b, n) -> new WebhookCheck.Ignored("x");
		assertThat(f.http().send("POST", "/api/webhooks/payment/paypal", JSON, bytes(2), false, false).statusCode()).isEqualTo(404);
		f.sql("DELETE FROM settings WHERE key = 'payment.secret_key'");
		assertThat(f.http().send("POST", HOOK, JSON, bytes(2), false, false).statusCode()).isEqualTo(404);
		f.sql("DELETE FROM settings WHERE key = 'payment.provider'");
		assertThat(f.http().send("POST", HOOK, JSON, bytes(2), false, false).statusCode()).isEqualTo(404);
		assertThat(FakeGateway.WEBHOOKS.get()).isZero();
	}

	/** 세션을 읽지도 만들지도 않는다 — 처리기가 내는 200·400·404·413 모두. XSRF-TOKEN 은 실릴 수 있다(9절 1 결과, 주 세션 결정 (가)). */
	@Test
	void P3E_3_응답에_SESSION_쿠키_없고_세션_행_수_그대로() throws Exception {
		Row r = pending();
		FakeGateway.onLookup = k -> done(r, PgState.APPROVED);
		long sessions = f.sessions();
		TestHttp anon = f.http();
		List<Integer> codes = new java.util.ArrayList<>();
		WebhookEvent e = payment(r, "DONE");
		FakeGateway.onVerify = (k, h, b, n) -> b.length == 1 ? new WebhookCheck.Rejected("signature") : new WebhookCheck.Verified(e);
		for (String[] call : List.of(new String[] { HOOK, e.raw() }, new String[] { HOOK, "x" },
				new String[] { "/api/webhooks/payment/paypal", "{}" })) {
			HttpResponse<String> res = anon.send("POST", call[0], JSON, call[1].getBytes(StandardCharsets.UTF_8), false, false);
			codes.add(res.statusCode());
			assertThat(res.headers().allValues("Set-Cookie")).as(call[0]).noneMatch(c -> c.startsWith("SESSION="));
		}
		assertThat(codes).containsExactly(200, 400, 404);
		assertThat(anon.cookie("SESSION")).isNull();
		assertThat(f.sessions()).isEqualTo(sessions);
		settled(e);
	}

	/** PE-25: 거부는 10초에 한 줄(사유·pg·크기), 창이 지난 뒤 첫 줄 앞에 삼킨 수. 본문·헤더 값·결제 키를 싣지 않는다. */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void P3E_3_거부_30번은_WARN_한_줄과_삼킨_수_한_줄이고_본문_헤더_결제_키가_없다(CapturedOutput out) throws Exception {
		expire(true);
		FakeGateway.onVerify = (k, h, b, n) -> new WebhookCheck.Rejected("signature");
		byte[] body = "{\"data\":{\"paymentKey\":\"tpay-FAKE-leak-77\",\"orderId\":\"20261212-AAAAAAAAAA\",\"m\":\"p3e-body-mark\"}}"
			.getBytes(StandardCharsets.UTF_8);
		for (int i = 0; i < 30; i++) {
			empty(f.http().send("POST", HOOK, JSON, body, false, false, TIME + ": p3e-time-mark", SIGNATURE + ": v1:p3e-sig-mark"), 400);
		}
		assertThat(out.getAll().lines().filter(l -> l.contains("웹훅 거부: ")).toList()).singleElement().asString().contains("WARN")
			.contains("사유 signature").contains("pg toss").contains("크기 " + body.length);
		expire(false);
		empty(f.http().send("POST", HOOK, JSON, body, false, false), 400);
		assertThat(out.getAll().lines().filter(l -> l.contains("웹훅 거부: ")).toList()).hasSize(2);
		assertThat(out.getAll().lines().filter(l -> l.contains("건을 줄였습니다")).toList()).singleElement().asString()
			.contains("웹훅 거부 29건을 줄였습니다").contains("WARN");
		assertThat(out.getAll()).doesNotContain("tpay-FAKE-leak-77", "p3e-body-mark", "p3e-time-mark", "p3e-sig-mark", "20261212-AAAAAAAAAA");
	}

	/** PE-5 ③: 서명 대상은 받은 바이트 그대로다 — 한글·é·줄바꿈·탭·빈칸 둘이 그대로 통과하고, 빈칸 하나만 지워도 서명이 틀린다. */
	@Test
	void P3E_3_6_진짜_서명은_한글_é_줄바꿈_탭_빈칸_둘_본문을_200_행_하나로_빈칸_하나를_지우면_400() throws Exception {
		Row r = pending();
		FakeGateway.onLookup = k -> done(r, PgState.APPROVED);
		FakeGateway.onVerify = TossGateway::verify;
		String text = "{\n\t\"eventType\":  \"PAYMENT_STATUS_CHANGED\",\n\t\"createdAt\": \"2026-12-12T12:00:00.000000\",\n\t\"data\": {"
				+ "\"paymentKey\": \"" + r.key() + "\",  \"orderId\": \"" + r.no() + "\", \"status\": \"DONE\", \"memo\": \"한글 é\"}\n}";
		byte[] body = text.getBytes(StandardCharsets.UTF_8);
		String time = STAMP.format(OffsetDateTime.now(ZoneOffset.ofHours(9)));
		String signature = sign(HexFormat.of().parseHex(FakeGateway.WEBHOOK_KEY), body, time);
		empty(signed(body, signature, time), 200);
		assertThat(rows()).isEqualTo(1);
		assertThat(one("SELECT payload -> 'data' ->> 'memo' FROM webhook_events")).isEqualTo("한글 é");
		byte[] trimmed = text.replaceFirst("\"eventType\":  ", "\"eventType\": ").getBytes(StandardCharsets.UTF_8);
		assertThat(trimmed).hasSize(body.length - 1);
		empty(signed(trimmed, signature, time), 400);
		assertThat(rows()).isEqualTo(1);
		assertThat(settled(payment(r, "DONE"))).isEqualTo("done|paid");
	}

	// ── P3E-4 처리 ─────────────────────────────────────────────────────────────────────

	@Test
	void P3E_4_pending_결제의_DONE_은_paid_approved_행_done_paid() throws Exception {
		Row r = pending();
		FakeGateway.onLookup = k -> done(r, PgState.APPROVED);
		WebhookEvent e = payment(r, "DONE");
		empty(send(e), 200);
		assertThat(settled(e)).isEqualTo("done|paid");
		assertThat(state(r)).isEqualTo("paid|approved");
		assertThat(FakeGateway.LOOKUP_KEYS).containsExactly(r.key());
		// 저장 원문은 가린 본문이다
		JsonNode payload = MAPPER.readTree(one("SELECT payload::text FROM webhook_events"));
		assertThat(payload.at("/data/card/number").asString()).isEqualTo(PaymentController.MASKED);
	}

	@Test
	void P3E_4_WAITING_은_awaiting_deposit() throws Exception {
		Row r = pending();
		FakeGateway.onLookup = k -> done(r, PgState.WAITING);
		WebhookEvent e = payment(r, "WAITING_FOR_DEPOSIT");
		empty(send(e), 200);
		assertThat(settled(e)).isEqualTo("done|awaiting_deposit");
		assertThat(state(r)).isEqualTo("awaiting_deposit|pending");
	}

	/** 개요 3-E: 입금 확인은 조회가 DONE 을 답할 때만 — 본문의 status 는 읽지 않는다(V4). */
	@Test
	void P3E_4_본문_status_DONE_인_입금_알림인데_조회_WAITING_이면_paid_가_아니다() throws Exception {
		Row r = row("awaiting_deposit", "pending", "fake-secret-0001");
		FakeGateway.onLookup = k -> done(r, PgState.WAITING);
		WebhookEvent e = deposit(r, "fake-secret-0001", "DONE");
		empty(send(e), 200);
		assertThat(settled(e)).isEqualTo("done|unchanged");
		assertThat(state(r)).isEqualTo("awaiting_deposit|pending");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void P3E_4_금액이_다르면_그대로_mismatch_ERROR_다시_시도_없음(CapturedOutput out) throws Exception {
		Row r = pending();
		FakeGateway.onLookup = k -> FakeGateway.done(k, r.no(), r.total() + 1, PgState.APPROVED);
		WebhookEvent e = payment(r, "DONE");
		empty(send(e), 200);
		assertThat(settled(e)).isEqualTo("failed|mismatch");
		assertThat(state(r)).isEqualTo("payment_pending|pending");
		assertThat(FakeGateway.LOOKUPS.get()).isEqualTo(1);
		assertThat(out.getAll().lines().filter(l -> l.contains("조회 금액이 주문과 다름")).toList()).singleElement().asString()
			.contains("ERROR").contains(r.order().toString()).doesNotContain(r.key());
	}

	@Test
	void P3E_4_이미_approved_면_조회_0_unchanged() throws Exception {
		Row r = row("paid", "approved", null);
		FakeGateway.onLookup = k -> done(r, PgState.APPROVED);
		WebhookEvent e = payment(r, "DONE");
		empty(send(e), 200);
		assertThat(settled(e)).isEqualTo("done|unchanged");
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
	}

	/** 3-G PG-24: 승인 결제의 부분 취소 알림은 우리 환불의 결과일 수 있다 — 반영하지 않고 조회도 하지 않는다(현 동작 고정). */
	@Test
	void PG_24_승인_결제의_부분_취소_알림은_unchanged_조회_0회() throws Exception {
		Row r = row("paid", "approved", null);
		WebhookEvent e = payment(r, "PARTIAL_CANCELED");
		empty(send(e), 200);
		assertThat(settled(e)).isEqualTo("done|unchanged");
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
		assertThat(state(r)).isEqualTo("paid|approved");
	}

	/** 공식 「두 번 전송」: 상태 알림과 입금 알림은 이벤트 키가 달라 행 둘, 처리는 한 스레드 차례 — 둘째는 pending 이 아니라 조회 0. */
	@Test
	void P3E_4_상태_알림과_입금_알림은_행_둘_조회_한_번() throws Exception {
		Row r = row("awaiting_deposit", "pending", "fake-secret-0001");
		FakeGateway.onLookup = k -> done(r, PgState.APPROVED);
		WebhookEvent status = payment(r, "DONE");
		WebhookEvent deposited = deposit(r, "fake-secret-0001", "DONE");
		empty(send(status), 200);
		empty(send(deposited), 200);
		List<String> both = List.of(settled(status), settled(deposited));
		assertThat(both).containsExactlyInAnyOrder("done|paid", "done|unchanged");
		assertThat(rows()).isEqualTo(2);
		assertThat(FakeGateway.LOOKUPS.get()).isEqualTo(1);
		assertThat(state(r)).isEqualTo("paid|approved");
	}

	@Test
	void P3E_4_처리_예외는_응답_200_이고_행_failed_error() throws Exception {
		Row r = pending();
		FakeGateway.onLookup = k -> done(r, PgState.APPROVED);
		f.sql("CREATE FUNCTION p3e_hook_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'p3e'; END $$");
		WebhookEvent e = payment(r, "DONE");
		try {
			f.sql("CREATE TRIGGER p3e_hook_fail BEFORE UPDATE ON payments FOR EACH ROW WHEN (NEW.status = 'approved') "
					+ "EXECUTE FUNCTION p3e_hook_fail()");
			empty(send(e), 200);
			assertThat(settled(e)).isEqualTo("failed|error");
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS p3e_hook_fail ON payments");
			f.sql("DROP FUNCTION IF EXISTS p3e_hook_fail()");
		}
		assertThat(state(r)).isEqualTo("payment_pending|pending");
		// 결과 불명·오류는 세 번까지 다시(간격 0s) — 조회 넷
		assertThat(FakeGateway.LOOKUPS.get()).isEqualTo(4);
	}

	/** 14절 I-2: 계좌 만료 칸은 웹훅에서 WAITING 그대로다 — 재고를 풀지 않는다. */
	@Test
	void P3E_4_WAITING_더하기_만료_칸은_awaiting_deposit_재고_그대로() throws Exception {
		UUID v = variant(10);
		Row r = row("awaiting_deposit", "pending", "fake-secret-0001", v, 2);
		FakeGateway.onLookup = k -> FakeGateway.done(k, r.no(), r.total(), PgState.WAITING, "WAITING_FOR_DEPOSIT", true);
		WebhookEvent e = payment(r, "WAITING_FOR_DEPOSIT");
		empty(send(e), 200);
		assertThat(settled(e)).isEqualTo("done|unchanged");
		assertThat(state(r)).isEqualTo("awaiting_deposit|pending");
		assertThat(stock(v)).isEqualTo(10);
	}

	/** PE-11·14절 I-3: 전액 취소됨을 웹훅은 닫지 않는다(A-508 반영만). */
	@Test
	void P3E_4_전액_CANCELED_는_그대로_unknown() throws Exception {
		Row r = pending();
		FakeGateway.onLookup = k -> done(r, PgState.CANCELLED);
		WebhookEvent e = payment(r, "CANCELED");
		empty(send(e), 200);
		assertThat(settled(e)).isEqualTo("failed|unknown");
		assertThat(state(r)).isEqualTo("payment_pending|pending");
	}

	/** R-19: 결과 불명은 같은 스레드에서 세 번까지 다시 시도한 뒤에만 끝 상태를 적는다. */
	@Test
	void P3E_4_Unknown_둘_뒤_DONE_은_paid_조회_셋() throws Exception {
		Row r = pending();
		lookups(r.key(), new Outcome.Unknown("fake"), new Outcome.Unknown("fake"), done(r, PgState.APPROVED));
		WebhookEvent e = payment(r, "DONE");
		empty(send(e), 200);
		assertThat(settled(e)).isEqualTo("done|paid");
		assertThat(FakeGateway.LOOKUPS.get()).isEqualTo(3);
		assertThat(state(r)).isEqualTo("paid|approved");
	}

	@Test
	void P3E_4_늘_Unknown_이면_조회_넷_행_failed_unknown_A508_webhook_failed() throws Exception {
		Row r = pending();
		FakeGateway.onLookup = k -> new Outcome.Unknown("fake");
		WebhookEvent e = payment(r, "DONE");
		empty(send(e), 200);
		assertThat(settled(e)).isEqualTo("failed|unknown");
		assertThat(FakeGateway.LOOKUPS.get()).isEqualTo(4);
		String email = "p3e-w" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, "operator");
		HttpResponse<String> list = f.loginAs(email).get("/api/admin/shop/payments");
		assertThat(list.statusCode()).as(list.body()).isEqualTo(200);
		JsonNode item = MAPPER.readTree(list.body()).get("items").get(0);
		assertThat(List.of(item.get("payment_id").asString(), item.get("webhook_failed").asString())).containsExactly(r.payment().toString(),
				"true");
	}

	/** 기동 재투입: 생성 1분 지난 received 만 — 방금 받은 행은 그 요청의 일감이 처리한다. */
	@Test
	void P3E_4_requeue_는_2분_묵은_received_만_처리한다() throws Exception {
		Row r = pending();
		FakeGateway.onLookup = k -> done(r, PgState.APPROVED);
		for (String[] row : List.of(new String[] { "p3e-old", "2 minutes" }, new String[] { "p3e-new", "30 seconds" })) {
			f.sql("INSERT INTO webhook_events (pg, event_id, event_type, order_id, payment_id, payload, created_at) VALUES ('toss', ?, "
					+ "'PAYMENT_STATUS_CHANGED', ?, ?, '{}'::jsonb, clock_timestamp() - ?::interval)", row[0], r.order(), r.payment(), row[1]);
		}
		hook.requeue();
		idle();
		assertThat(one("SELECT string_agg(event_id || '=' || status || '|' || coalesce(outcome, ''), ',' ORDER BY event_id) "
				+ "FROM webhook_events")).isEqualTo("p3e-new=received|,p3e-old=done|paid");
		assertThat(state(r)).isEqualTo("paid|approved");
	}

	/** 큐 용량 1 로 띄운다: 처리를 붙잡은 채 둘을 더하면 하나는 큐에, 셋째는 넘쳐 received 로 남고 WARN 한 줄. */
	@Nested
	class 용량_1 {

		static AuthFixture outer;

		static WebhookController outerHook;

		@BeforeAll
		static void small() throws Exception {
			outer = f;
			outerHook = hook;
			f = new AuthFixture().startShop(false, ARGS[0], ARGS[1], "--ondolithj.webhook.queue-capacity=1");
			hook = AopTestUtils.getUltimateTargetObject(f.ctx.getBean(WebhookController.class));
		}

		@AfterAll
		static void back() {
			f.close();
			f = outer;
			hook = outerHook;
		}

		@Test
		@Timeout(60)
		@ExtendWith(OutputCaptureExtension.class)
		void P3E_4_처리를_붙잡은_채_둘을_더하면_셋째는_received_와_WARN(CapturedOutput out) throws Exception {
			Row a = pending();
			Row b = pending();
			Row c = pending();
			FakeGateway.onLookup = k -> k.equals(a.key()) ? done(a, PgState.APPROVED) : k.equals(b.key()) ? done(b, PgState.APPROVED)
					: done(c, PgState.APPROVED);
			WebhookEvent first = payment(a, "DONE");
			WebhookEvent second = payment(b, "DONE");
			WebhookEvent third = payment(c, "DONE");
			FakeGateway.lookupHold = new CountDownLatch(1);
			try {
				empty(send(first), 200);
				assertThat(FakeGateway.LOOKUP_ENTERED.await(10, TimeUnit.SECONDS)).isTrue();
				empty(send(second), 200);
				empty(send(third), 200);
			}
			finally {
				FakeGateway.lookupHold.countDown();
			}
			assertThat(List.of(settled(first), settled(second))).containsExactly("done|paid", "done|paid");
			idle();
			assertThat(one("SELECT status FROM webhook_events WHERE event_id = ?", third.eventKey())).isEqualTo("received");
			String id = one("SELECT id FROM webhook_events WHERE event_id = ?", third.eventKey());
			assertThat(out.getAll().lines().filter(l -> l.contains("웹훅 큐가 넘쳤습니다")).toList()).singleElement().asString()
				.contains("WARN").contains(id);
		}
	}

	// ── P3E-16 누설 ───────────────────────────────────────────────────────────────────

	/** 고유한 가짜 보안 키를 A-209 로 저장하고 서명 맞음·틀림·처리를 지나는 동안 어디에도 그 글자가 없다(진짜 판정). */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void P3E_16_고유한_가짜_보안_키가_출력_응답_작업_로그_openapi_webhook_events_에_0회(CapturedOutput out) throws Exception {
		String key = "0b".repeat(32);
		String email = "p3e-w" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, "admin");
		TestHttp admin = f.loginAs(email);
		HttpResponse<String> saved = admin.post("/api/admin/shop/payment", MAPPER.writeValueAsString(Map.of("provider", "toss",
				"client_key", FakeGateway.CLIENT_KEY, "secret_key", FakeGateway.SECRET_KEY, "webhook_key", key)));
		assertThat(saved.statusCode()).as(saved.body()).isEqualTo(204);
		Row r = pending();
		FakeGateway.onLookup = k -> done(r, PgState.APPROVED);
		FakeGateway.onVerify = TossGateway::verify;
		byte[] body = MAPPER.writeValueAsString(Map.of("eventType", "PAYMENT_STATUS_CHANGED", "createdAt", "2026-12-12T12:00:00.000000",
				"data", Map.of("paymentKey", r.key(), "orderId", r.no(), "status", "DONE"))).getBytes(StandardCharsets.UTF_8);
		String time = STAMP.format(OffsetDateTime.now(ZoneOffset.ofHours(9)));
		List<HttpResponse<String>> responses = List.of(signed(body, sign(HexFormat.of().parseHex(key), body, time), time),
				signed(body, sign("wrong".getBytes(StandardCharsets.UTF_8), body, time), time), admin.get("/api/admin/shop/payment"),
				admin.get("/api/admin/shop/webhooks"));
		assertThat(responses.stream().map(HttpResponse::statusCode).toList()).containsExactly(200, 400, 200, 200);
		assertThat(settled(payment(r, "DONE"))).isEqualTo("done|paid");
		assertThat(responses).allSatisfy(res -> assertThat(res.body() + res.headers().map()).doesNotContain(key));
		assertThat(out.getAll()).doesNotContain(key);
		assertThat(one("SELECT count(*) FROM operation_logs WHERE concat_ws('|', action, target_id, summary, actor_email) LIKE ?",
				"%" + key + "%")).isEqualTo("0");
		assertThat(one("SELECT count(*) FROM webhook_events WHERE payload::text LIKE ?", "%" + key + "%")).isEqualTo("0");
		assertThat(Files.readString(Path.of("../front/openapi.json"))).doesNotContain(key);
		assertThat(one("SELECT summary FROM operation_logs WHERE action = 'settings.update' ORDER BY created_at DESC LIMIT 1"))
			.contains("payment.webhook_key");
	}
}
