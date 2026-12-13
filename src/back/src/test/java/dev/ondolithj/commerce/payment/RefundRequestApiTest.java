package dev.ondolithj.commerce.payment;

import static dev.ondolithj.commerce.payment.RefundFixture.ledgerHolds;
import static dev.ondolithj.commerce.payment.RefundFixture.placed;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import dev.ondolithj.commerce.payment.RefundFixture.Line;
import dev.ondolithj.commerce.payment.RefundFixture.Placed;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 부분 환불 접수 P-507·A-507 `/refunds` 와 전체 취소 P-506·A-507 `/cancel`(3-G 스펙 2.3·2.4, PG-3·7~12·14·17, P3G-3~7·14·15·22·27).
 * 결제 설정이 꺼진 스택이라 PG 를 부르지 않는다(보내기는 Task 2). 주문은 SQL 행이고, 경쟁은 원시 연결이 주문 행을 쥐고 pg_locks 로 기다림을 확인한
 * 뒤 놓는다. 돈을 쓰는 시험은 끝마다 ledgerHolds 를 단언한다(P3G-5 ⓑ·ⓒ 는 환불 행 없이 SQL 로 선점액만 만든다 — 예외). 응답의 result 는
 * Task 2 가 보내기를 붙이면 바뀌므로 단언하지 않는다.
 */
class RefundRequestApiTest {

	static final String SHOP = "/api/shop/orders/";

	static final String ADMIN = "/api/admin/shop/orders/";

	static final String NOT_FOUND = "찾을 수 없습니다";

	static final String NOT_CANCELLABLE = "배송이 시작된 주문은 취소할 수 없습니다 — 부분 환불을 요청하세요";

	static final String ALREADY_CANCELLED = "이미 취소된 주문입니다";

	static final String NOT_PAID = "결제가 끝나지 않은 주문입니다 — 기한이 지나면 자동으로 취소됩니다";

	static final String OVER = "환불 가능 금액을 넘었습니다";

	static final String NO_PAYMENT = "환불할 결제가 없습니다";

	static final String CANCEL_PATH = "배송 전·취소된 주문의 환불에는 주문 취소 권한도 필요합니다";

	static final String MERGED = "전체 취소에 합쳤습니다";

	static final String GHOST = "20261215-P3GYYYYYYY";

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper JSON = JsonMapper.builder().build();

	static AuthFixture f;

	/** 최고 관리자·시드 operator(둘 다)·order.refund 만·order.cancel 만. */
	static TestHttp admin;

	static TestHttp operator;

	static TestHttp refundOnly;

	static TestHttp cancelOnly;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 앱 연결의 잠금 대기에 상한을 둔다 — 잠금이 잘못되면 멈추지 않고 실패한다. 결제 설정은 넣지 않는다(PG 없음)
		f.startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		for (String[] role : List.of(new String[] { "p3g_refund", "order.refund" }, new String[] { "p3g_cancel", "order.cancel" })) {
			f.sql("INSERT INTO roles (key, name) VALUES (?, '시험')", role[0]);
			f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
					+ "WHERE r.key = ? AND p.key IN ('admin.access', 'order.view', ?)", role[0], role[1]);
		}
		admin = login("admin");
		operator = login("operator");
		refundOnly = login("p3g_refund");
		cancelOnly = login("p3g_cancel");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	/** 작업 로그는 TRUNCATE 도 막혀 있다(V3) — 기록은 주문번호(시험마다 새로)로 가려 센다. */
	@AfterEach
	void clear() throws SQLException {
		f.sql("TRUNCATE orders, products CASCADE");
	}

	static TestHttp login(String role) throws Exception {
		String email = "p3g-r" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, role);
		return f.loginAs(email);
	}

	record Member(UUID id, TestHttp http) {
	}

	static Member member() throws Exception {
		String email = "p3g-m" + SEQ.incrementAndGet() + "@ondolith.test";
		return new Member(f.user(email), f.loginAs(email));
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	static long num(String sql, Object... params) throws SQLException {
		return Long.parseLong(one(sql, params));
	}

	static String key() {
		return UUID.randomUUID().toString();
	}

	/** 품목 id·수량 짝을 실은 접수 본문. */
	static String refundBody(String key, Object... itemQty) {
		List<Map<String, Object>> items = new ArrayList<>();
		for (int i = 0; i < itemQty.length; i += 2) {
			items.add(Map.of("order_item_id", itemQty[i].toString(), "quantity", itemQty[i + 1]));
		}
		return JSON.writeValueAsString(Map.of("request_key", key, "items", items));
	}

	static HttpResponse<String> refund(TestHttp http, String base, Placed p, String key, Object... itemQty) throws Exception {
		return http.post(base + p.orderNo() + "/refunds", refundBody(key, itemQty));
	}

	static HttpResponse<String> cancel(TestHttp http, String base, Placed p, String key) throws Exception {
		return http.post(base + p.orderNo() + "/cancel", JSON.writeValueAsString(Map.of("request_key", key)));
	}

	static JsonNode json(HttpResponse<String> r, int code) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(code);
		return JSON.readTree(r.body());
	}

	static void expect(HttpResponse<String> r, int code, String detail) {
		assertThat(json(r, code).get("detail").asString()).as(r.body()).isEqualTo(detail);
	}

	static void field(HttpResponse<String> r, String field, String message) {
		assertThat(json(r, 422).at("/errors/" + field).asString()).as(r.body()).isEqualTo(message);
	}

	/** 404·「찾을 수 없습니다」를 단언하고, 몸에서 요청 경로를 {path} 로 바꾼다(몸의 instance 가 요청 경로를 싣는다). */
	static String refused(HttpResponse<String> r, String path) {
		expect(r, 404, NOT_FOUND);
		return r.body().replace(path, "{path}");
	}

	static String status(Placed p) throws SQLException {
		return one("SELECT status FROM orders WHERE id = ?", p.orderId());
	}

	static long refunds(Placed p) throws SQLException {
		return num("SELECT count(*) FROM refunds WHERE order_id = ?", p.orderId());
	}

	static long refunded(Placed p) throws SQLException {
		return num("SELECT refunded_amount FROM payments WHERE id = ?", p.paymentId());
	}

	static long settled(UUID item) throws SQLException {
		return num("SELECT settled_quantity FROM order_items WHERE id = ?", item);
	}

	static long stock(UUID item) throws SQLException {
		return num("SELECT v.stock FROM product_variants v JOIN order_items i ON i.variant_id = v.id WHERE i.id = ?", item);
	}

	/** 환불 행 하나를 「종류|상태|요청자|금액|사유|거부 사유」로. */
	static String row(UUID id) throws SQLException {
		return one("SELECT kind || '|' || status || '|' || requester || '|' || amount || '|' || reason || '|' || coalesce(reject_reason, '') "
				+ "FROM refunds WHERE id = ?", id);
	}

	static long logs(Placed p, String action) throws SQLException {
		return num("SELECT count(*) FROM operation_logs WHERE action = ? AND target_id = ?", action, p.orderNo());
	}

	/** 앞선 환불을 끝난 것으로(보내기는 Task 2 — SQL 로 done). */
	static void done(UUID refund) throws SQLException {
		f.sql("UPDATE refunds SET status = 'done', done_via = 'pg', done_at = now(), updated_at = now() WHERE id = ?", refund);
	}

	static UUID id(JsonNode body) {
		return UUID.fromString(body.get("refund_id").asString());
	}

	static Connection hold() throws SQLException {
		Connection c = f.db();
		c.createStatement().execute("SET lock_timeout = '20s'");
		c.setAutoCommit(false);
		return c;
	}

	static void run(Connection c, String sql, Object... params) throws SQLException {
		try (PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			s.execute();
		}
	}

	static void reauthRequired(HttpResponse<String> r) {
		JsonNode body = json(r, 403);
		assertThat(body.get("type").asString()).isEqualTo("urn:ondolithj:problem:reauth-required");
	}

	// ── P3G-3 받지 않는 칸 ────────────────────────────────────────────────────────────

	@Test
	void P3G_3_금액_상태_가격_칸을_실어도_같은_행() throws Exception {
		Member m = member();
		List<String> rows = new ArrayList<>();
		for (TestHttp who : List.of(m.http(), operator)) {
			String base = who == operator ? ADMIN : SHOP;
			for (boolean junk : List.of(false, true)) {
				Placed p = placed(f, "delivered", m.id(), false, 3000, new Line(10000, 2, 1000));
				Map<String, Object> body = new LinkedHashMap<>();
				body.put("request_key", key());
				body.put("items", List.of(junk ? Map.of("order_item_id", p.items().get(0).toString(), "quantity", 1, "amount", 1, "price", 1)
						: Map.of("order_item_id", p.items().get(0).toString(), "quantity", 1)));
				if (junk) {
					body.put("amount", 1);
					body.put("refunded_amount", 0);
					body.put("status", "done");
					body.put("price", 1);
				}
				JsonNode r = json(who.post(base + p.orderNo() + "/refunds", JSON.writeValueAsString(body)), 201);
				assertThat(r.get("amount").asLong()).isEqualTo(9500);
				rows.add(row(id(r)).replace("customer", "admin") + "|" + refunded(p) + "|" + settled(p.items().get(0)));
				ledgerHolds(f, p.orderId());
			}
		}
		assertThat(rows).containsOnly("partial|requested|admin|9500|||9500|1");
	}

	// ── P3G-4 같은 키 ───────────────────────────────────────────────────────────────

	@Test
	void P3G_4_같은_키_두_번이면_행_하나_둘째_200_같은_id() throws Exception {
		Member m = member();
		for (TestHttp who : List.of(m.http(), operator)) {
			String base = who == operator ? ADMIN : SHOP;
			Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 3, 0));
			String k = key();
			JsonNode first = json(refund(who, base, p, k, p.items().get(0), 1), 201);
			JsonNode second = json(refund(who, base, p, k, p.items().get(0), 2), 200);
			assertThat(second.get("refund_id").asString()).isEqualTo(first.get("refund_id").asString());
			assertThat(second.get("amount").asLong()).isEqualTo(first.get("amount").asLong()).isEqualTo(10000);
			assertThat(second.get("status").asString()).isEqualTo("requested");
			assertThat(refunds(p)).isEqualTo(1);
			assertThat(settled(p.items().get(0))).isEqualTo(1);
			ledgerHolds(f, p.orderId());
		}
	}

	@Test
	void P3G_4_P506_같은_키는_같은_결과() throws Exception {
		Member m = member();
		Placed p = placed(f, "paid", m.id(), false, 2500, new Line(10000, 2, 0));
		String k = key();
		JsonNode first = json(cancel(m.http(), SHOP, p, k), 200);
		JsonNode second = json(cancel(m.http(), SHOP, p, k), 200);
		assertThat(first.get("order_status").asString()).isEqualTo("cancelled");
		assertThat(second.get("order_status").asString()).isEqualTo("cancelled");
		assertThat(second.get("refund").get("id").asString()).isEqualTo(first.get("refund").get("id").asString());
		assertThat(second.get("refund").get("amount").asLong()).isEqualTo(first.get("refund").get("amount").asLong()).isEqualTo(22500);
		assertThat(refunds(p)).isEqualTo(1);
		assertThat(stock(p.items().get(0))).isEqualTo(RefundFixture.STOCK + 2);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_4_남은_금액_0_인_취소의_둘째는_409_ALREADY_CANCELLED() throws Exception {
		Member m = member();
		Placed p = placed(f, "paid", m.id(), false, 0, new Line(5000, 1, 0));
		done(id(json(refund(m.http(), SHOP, p, key(), p.items().get(0), 1), 201)));
		String k = key();
		JsonNode first = json(cancel(m.http(), SHOP, p, k), 200);
		assertThat(first.get("order_status").asString()).isEqualTo("cancelled");
		assertThat(first.get("refund").isNull()).isTrue();
		expect(cancel(m.http(), SHOP, p, k), 409, ALREADY_CANCELLED);
		assertThat(refunds(p)).isEqualTo(1);
		assertThat(stock(p.items().get(0))).isEqualTo(RefundFixture.STOCK + 1);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_4_P507_키로_P506_을_보내면_취소된다() throws Exception {
		Member m = member();
		Placed p = placed(f, "paid", m.id(), false, 2500, new Line(10000, 2, 0));
		String k = key();
		UUID partial = id(json(refund(m.http(), SHOP, p, k, p.items().get(0), 1), 201));
		JsonNode c = json(cancel(m.http(), SHOP, p, k), 200);
		assertThat(c.get("order_status").asString()).isEqualTo("cancelled");
		UUID cancelRow = UUID.fromString(c.get("refund").get("id").asString());
		assertThat(cancelRow).isNotEqualTo(partial);
		assertThat(row(cancelRow)).isEqualTo("cancel|requested|customer|22500||");
		assertThat(num("SELECT count(*) FROM refunds WHERE order_id = ? AND request_key = ?", p.orderId(), k)).isEqualTo(2);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_4_다른_주문의_같은_키는_따로() throws Exception {
		Member m = member();
		Placed a = placed(f, "delivered", m.id(), false, 0, new Line(10000, 1, 0));
		Placed b = placed(f, "delivered", m.id(), false, 0, new Line(10000, 1, 0));
		String k = key();
		UUID first = id(json(refund(m.http(), SHOP, a, k, a.items().get(0), 1), 201));
		UUID second = id(json(refund(m.http(), SHOP, b, k, b.items().get(0), 1), 201));
		assertThat(first).isNotEqualTo(second);
		Placed c = placed(f, "paid", m.id(), false, 0, new Line(10000, 1, 0));
		Placed d = placed(f, "paid", m.id(), false, 0, new Line(10000, 1, 0));
		json(cancel(m.http(), SHOP, c, k), 200);
		json(cancel(m.http(), SHOP, d, k), 200);
		for (Placed p : List.of(a, b, c, d)) {
			assertThat(refunds(p)).isEqualTo(1);
			ledgerHolds(f, p.orderId());
		}
	}

	// ── P3G-5 ① 누적 상한 ────────────────────────────────────────────────────────────

	@Test
	@Timeout(60)
	void P3G_5_a_남은_1개에_동시_둘은_201_하나_422_하나() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 1, 0));
		CompletableFuture<HttpResponse<String>> a;
		CompletableFuture<HttpResponse<String>> b;
		try (Connection h = hold()) {
			run(h, "SELECT 1 FROM orders WHERE id = ? FOR NO KEY UPDATE", p.orderId());
			a = m.http().postAsync(SHOP + p.orderNo() + "/refunds", refundBody(key(), p.items().get(0), 1), Duration.ofSeconds(40));
			b = operator.postAsync(ADMIN + p.orderNo() + "/refunds", refundBody(key(), p.items().get(0), 1), Duration.ofSeconds(40));
			f.awaitLockWaiters(2);
			h.commit();
		}
		// 앱 수량 검사를 지워도(V3) DB CHECK 가 같은 422 를 낸다 — 문구는 단언하지 않는다
		assertThat(List.of(a.get(30, TimeUnit.SECONDS).statusCode(), b.get(30, TimeUnit.SECONDS).statusCode())).containsExactlyInAnyOrder(201, 422);
		assertThat(refunds(p)).isEqualTo(1);
		assertThat(refunded(p)).isEqualTo(10000);
		ledgerHolds(f, p.orderId());
	}

	@Test
	@Timeout(120)
	void P3G_5_b_상한_근처_동시_더하기_25회차는_하나만() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 1, 0));
		String add = "UPDATE payments SET refunded_amount = refunded_amount + 1 WHERE id = ?";
		for (int round = 0; round < 25; round++) {
			f.sql("UPDATE payments SET refunded_amount = amount - 1 WHERE id = ?", p.paymentId());
			try (Connection a = hold(); Connection b = hold()) {
				run(a, add, p.paymentId());
				CompletableFuture<String> later = CompletableFuture.supplyAsync(() -> {
					try {
						run(b, add, p.paymentId());
						b.commit();
						return "committed";
					}
					catch (SQLException e) {
						return e.getSQLState();
					}
				});
				f.awaitLockWaiters(1);
				a.commit();
				assertThat(later.get(30, TimeUnit.SECONDS)).as("회차 " + round).isEqualTo("23514");
				b.rollback();
			}
			assertThat(refunded(p)).as("회차 " + round).isEqualTo(p.total());
		}
		assertThat(refunds(p)).isZero();
	}

	@Test
	void P3G_5_c_20억_결제에_15억_선점이면_7억_품목은_422_OVER() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(700_000_000, 1, 0), new Line(1_300_000_000, 1, 0));
		f.sql("UPDATE payments SET refunded_amount = 1500000000 WHERE id = ?", p.paymentId());
		expect(refund(m.http(), SHOP, p, key(), p.items().get(0), 1), 422, OVER);
		expect(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 422, OVER);
		assertThat(refunded(p)).isEqualTo(1_500_000_000L);
		assertThat(settled(p.items().get(0))).isZero();
		assertThat(refunds(p)).isZero();
	}

	// ── P3G-6 전체 취소(행·재고) ─────────────────────────────────────────────────────

	@Test
	void P3G_6_paid_와_preparing_은_cancelled_재고_원래_수량_취소_행_남은_금액() throws Exception {
		Member m = member();
		for (String from : List.of("paid", "preparing")) {
			Placed p = placed(f, from, m.id(), false, 3000, new Line(10000, 2, 0), new Line(5000, 1, 1000));
			// 앞선 배송 전 부분 환불 몫(끝남)도 재고는 원래 수량 전부가 돌아온다
			done(id(json(refund(m.http(), SHOP, p, key(), p.items().get(0), 1), 201)));
			JsonNode c = json(cancel(m.http(), SHOP, p, key()), 200);
			assertThat(c.get("order_status").asString()).isEqualTo("cancelled");
			assertThat(c.get("refund").get("status").asString()).isEqualTo("requested");
			// 결제 27,000 − 앞선 부분 환불(1개 몫 10,000)
			assertThat(c.get("refund").get("amount").asLong()).isEqualTo(17000);
			assertThat(row(UUID.fromString(c.get("refund").get("id").asString()))).isEqualTo("cancel|requested|customer|17000||");
			assertThat(status(p)).isEqualTo("cancelled");
			assertThat(List.of(stock(p.items().get(0)), stock(p.items().get(1)))).containsExactly(RefundFixture.STOCK + 2L, RefundFixture.STOCK + 1L);
			assertThat(List.of(settled(p.items().get(0)), settled(p.items().get(1)))).containsExactly(2L, 1L);
			assertThat(refunded(p)).isEqualTo(27000);
			ledgerHolds(f, p.orderId());
		}
	}

	@Test
	void P3G_6_in_transit_delivered_awaiting_deposit_는_409_그대로() throws Exception {
		Member m = member();
		for (String from : List.of("in_transit", "delivered", "awaiting_deposit")) {
			Placed p = placed(f, from, m.id(), false, 0, new Line(10000, 1, 0));
			for (TestHttp who : List.of(m.http(), operator)) {
				expect(cancel(who, who == operator ? ADMIN : SHOP, p, key()), 409, from.equals("awaiting_deposit") ? NOT_PAID : NOT_CANCELLABLE);
			}
			assertThat(status(p)).isEqualTo(from);
			assertThat(stock(p.items().get(0))).isEqualTo(RefundFixture.STOCK);
			assertThat(refunds(p)).isZero();
			ledgerHolds(f, p.orderId());
		}
	}

	@Test
	@Timeout(60)
	void P3G_6_동시_P506_둘은_재고_한_번() throws Exception {
		Member m = member();
		Placed p = placed(f, "paid", m.id(), false, 0, new Line(10000, 2, 0));
		CompletableFuture<HttpResponse<String>> a;
		CompletableFuture<HttpResponse<String>> b;
		try (Connection h = hold()) {
			run(h, "SELECT 1 FROM orders WHERE id = ? FOR NO KEY UPDATE", p.orderId());
			a = m.http().postAsync(SHOP + p.orderNo() + "/cancel", JSON.writeValueAsString(Map.of("request_key", key())), Duration.ofSeconds(40));
			b = operator.postAsync(ADMIN + p.orderNo() + "/cancel", JSON.writeValueAsString(Map.of("request_key", key())), Duration.ofSeconds(40));
			f.awaitLockWaiters(2);
			h.commit();
		}
		List<HttpResponse<String>> done = List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
		assertThat(done.stream().map(HttpResponse::statusCode)).containsExactlyInAnyOrder(200, 409);
		expect(done.stream().filter(x -> x.statusCode() == 409).findFirst().orElseThrow(), 409, ALREADY_CANCELLED);
		assertThat(stock(p.items().get(0))).isEqualTo(RefundFixture.STOCK + 2);
		assertThat(refunds(p)).isEqualTo(1);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_6_열린_requested_부분_환불은_rejected_합치기_사유와_금액이_취소_행에() throws Exception {
		Member m = member();
		Placed p = placed(f, "preparing", m.id(), false, 0, new Line(10000, 2, 0));
		UUID partial = id(json(refund(m.http(), SHOP, p, key(), p.items().get(0), 1), 201));
		JsonNode c = json(cancel(operator, ADMIN, p, key()), 200);
		// 합친 10,000 은 취소 행으로 옮겨 간다 — 취소 행 = 결제 20,000 전부
		assertThat(row(partial)).isEqualTo("partial|rejected|customer|10000||" + MERGED);
		assertThat(row(UUID.fromString(c.get("refund").get("id").asString()))).isEqualTo("cancel|requested|admin|20000||");
		assertThat(refunded(p)).isEqualTo(20000);
		assertThat(settled(p.items().get(0))).isEqualTo(2);
		ledgerHolds(f, p.orderId());
	}

	// ── P3G-7 재고 ───────────────────────────────────────────────────────────────────

	@Test
	void P3G_7_배송_전_부분_환불_접수는_재고를_바꾸지_않는다() throws Exception {
		Member m = member();
		Placed p = placed(f, "paid", m.id(), false, 0, new Line(10000, 3, 0));
		json(refund(m.http(), SHOP, p, key(), p.items().get(0), 1), 201);
		json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201);
		assertThat(stock(p.items().get(0))).isEqualTo(RefundFixture.STOCK);
		assertThat(status(p)).isEqualTo("paid");
		ledgerHolds(f, p.orderId());
	}

	// ── P3G-14 소유권 ────────────────────────────────────────────────────────────────

	@Test
	void P3G_14_남의_없는_grant_없는_주문의_P506_P507_은_P502_와_같은_404() throws Exception {
		Member a = member();
		Placed mine = placed(f, "paid", a.id(), false, 0, new Line(10000, 2, 0));
		Placed hidden = placed(f, "paid", null, false, 0, new Line(10000, 2, 0));
		Placed granted = placed(f, "paid", null, false, 0, new Line(10000, 2, 0));
		TestHttp withGrant = f.http();
		json(withGrant.post(SHOP + "guest", JSON.writeValueAsString(Map.of("order_no", granted.orderNo(), "contact", RefundFixture.PHONE))), 200);
		String ref = refused(f.http().get(SHOP + GHOST), SHOP + GHOST);
		TestHttp b = member().http();
		for (String suffix : List.of("/cancel", "/refunds")) {
			List<Object[]> cases = new ArrayList<>();
			cases.add(new Object[] { f.http(), GHOST, UUID.randomUUID() });
			// 남의 회원 주문(회원 B·익명·다른 grant 만 든 세션), grant 없는 비회원 주문
			for (TestHttp who : List.of(b, f.http(), withGrant)) {
				cases.add(new Object[] { who, mine.orderNo(), mine.items().get(0) });
				cases.add(new Object[] { who, hidden.orderNo(), hidden.items().get(0) });
			}
			// 꼴 불량: 쓰지 않는 글자 O·소문자·아홉 자리
			for (String no : List.of("20261215-OOOOOOOOOO", hidden.orderNo().toLowerCase(), "20261215-P3GYYYYYY")) {
				cases.add(new Object[] { f.http(), no, hidden.items().get(0) });
			}
			for (Object[] c : cases) {
				String path = SHOP + c[1] + suffix;
				String body = suffix.equals("/cancel") ? JSON.writeValueAsString(Map.of("request_key", key())) : refundBody(key(), c[2], 1);
				assertThat(refused(((TestHttp) c[0]).post(path, body), path)).as(path).isEqualTo(ref);
			}
		}
		for (Placed p : List.of(mine, hidden, granted)) {
			assertThat(status(p)).isEqualTo("paid");
			assertThat(refunds(p)).isZero();
		}
		// 주인과 grant 는 지난다(소유권 술어의 두 갈래)
		json(refund(a.http(), SHOP, mine, key(), mine.items().get(0), 1), 201);
		json(refund(withGrant, SHOP, granted, key(), granted.items().get(0), 1), 201);
		assertThat(json(cancel(withGrant, SHOP, granted, key()), 200).get("order_status").asString()).isEqualTo("cancelled");
		assertThat(json(cancel(a.http(), SHOP, mine, key()), 200).get("order_status").asString()).isEqualTo("cancelled");
		for (Placed p : List.of(mine, hidden, granted)) {
			ledgerHolds(f, p.orderId());
		}
	}

	@Test
	void P3G_14_다른_주문의_order_item_id_는_404() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 2, 0));
		Placed other = placed(f, "delivered", m.id(), false, 0, new Line(10000, 2, 0));
		String ref = refused(f.http().get(SHOP + GHOST), SHOP + GHOST);
		String path = SHOP + p.orderNo() + "/refunds";
		assertThat(refused(m.http().post(path, refundBody(key(), other.items().get(0), 1)), path)).isEqualTo(ref);
		assertThat(refused(m.http().post(path, refundBody(key(), p.items().get(0), 1, other.items().get(0), 1)), path)).isEqualTo(ref);
		expect(refund(operator, ADMIN, p, key(), other.items().get(0), 1), 404, NOT_FOUND);
		for (Placed x : List.of(p, other)) {
			assertThat(refunds(x)).isZero();
			assertThat(settled(x.items().get(0))).isZero();
			ledgerHolds(f, x.orderId());
		}
	}

	// ── P3G-15 권한·재인증(입구) ──────────────────────────────────────────────────────

	@Test
	void P3G_15_관리_cancel_은_order_cancel_없으면_403() throws Exception {
		Placed p = placed(f, "paid", null, false, 0, new Line(10000, 1, 0));
		assertThat(cancel(refundOnly, ADMIN, p, key()).statusCode()).isEqualTo(403);
		assertThat(status(p)).isEqualTo("paid");
		assertThat(refunds(p)).isZero();
		assertThat(stock(p.items().get(0))).isEqualTo(RefundFixture.STOCK);
		assertThat(json(cancel(cancelOnly, ADMIN, p, key()), 200).get("order_status").asString()).isEqualTo("cancelled");
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_15_관리_refunds_는_order_refund_없으면_403() throws Exception {
		Placed p = placed(f, "delivered", null, false, 0, new Line(10000, 1, 0));
		assertThat(refund(cancelOnly, ADMIN, p, key(), p.items().get(0), 1).statusCode()).isEqualTo(403);
		assertThat(refunds(p)).isZero();
		assertThat(settled(p.items().get(0))).isZero();
		json(refund(refundOnly, ADMIN, p, key(), p.items().get(0), 1), 201);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_15_order_refund_만이면_paid_preparing_의_refunds_403_쓰기_없음_delivered_는_201() throws Exception {
		for (String s : List.of("paid", "preparing")) {
			Placed p = placed(f, s, null, false, 0, new Line(10000, 1, 0));
			expect(refund(refundOnly, ADMIN, p, key(), p.items().get(0), 1), 403, CANCEL_PATH);
			assertThat(refunds(p)).isZero();
			assertThat(settled(p.items().get(0))).isZero();
			assertThat(refunded(p)).isZero();
			assertThat(logs(p, "order.refund")).isZero();
			// 두 권한을 가진 operator 는 같은 주문에 접수한다
			json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201);
			ledgerHolds(f, p.orderId());
		}
		Placed delivered = placed(f, "delivered", null, false, 0, new Line(10000, 1, 0));
		json(refund(refundOnly, ADMIN, delivered, key(), delivered.items().get(0), 1), 201);
		ledgerHolds(f, delivered.orderId());
	}

	@Test
	void P3G_15_재인증_창이_닫히면_관리_cancel_refunds_403() throws Exception {
		TestHttp op = login("operator");
		f.reauthAt(op, null);
		Placed p = placed(f, "paid", null, false, 0, new Line(10000, 2, 0));
		reauthRequired(cancel(op, ADMIN, p, key()));
		reauthRequired(refund(op, ADMIN, p, key(), p.items().get(0), 1));
		assertThat(status(p)).isEqualTo("paid");
		assertThat(refunds(p)).isZero();
		assertThat(logs(p, "order.cancel") + logs(p, "order.refund")).isZero();
		ledgerHolds(f, p.orderId());
	}

	// ── P3G-27 0원(접수) ─────────────────────────────────────────────────────────────

	@Test
	void P3G_27_0원_상품_품목의_P507_은_201_금액_0() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 2500, new Line(0, 2, 0), new Line(1000, 1, 0));
		JsonNode r = json(refund(m.http(), SHOP, p, key(), p.items().get(0), 1), 201);
		assertThat(r.get("amount").asLong()).isZero();
		assertThat(row(id(r))).isEqualTo("partial|requested|customer|0||");
		assertThat(num("SELECT amount FROM refund_items WHERE refund_id = ?", id(r))).isZero();
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_27_0원_요청도_수량은_정산된다() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 2500, new Line(0, 2, 0), new Line(1000, 1, 0));
		json(refund(m.http(), SHOP, p, key(), p.items().get(0), 1), 201);
		json(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 201);
		assertThat(settled(p.items().get(0))).isEqualTo(2);
		assertThat(refunded(p)).isZero();
		field(refund(m.http(), SHOP, p, key(), p.items().get(0), 1), "items", "남은 수량을 넘습니다");
		ledgerHolds(f, p.orderId());
	}

	// ── 그 밖(PG-11·P3G-22) ──────────────────────────────────────────────────────────

	@Test
	void PG_11_승인_결제가_없으면_422_NO_PAYMENT() throws Exception {
		Member m = member();
		Placed p = placed(f, "paid", m.id(), false, 0, new Line(10000, 2, 0));
		// 승인 결제 행을 없앤다(지우기는 트리거가 막는다 — 시험 정리 길)
		f.sql("TRUNCATE payments CASCADE");
		expect(refund(m.http(), SHOP, p, key(), p.items().get(0), 1), 422, NO_PAYMENT);
		expect(refund(operator, ADMIN, p, key(), p.items().get(0), 1), 422, NO_PAYMENT);
		expect(cancel(m.http(), SHOP, p, key()), 422, NO_PAYMENT);
		assertThat(status(p)).isEqualTo("paid");
		assertThat(settled(p.items().get(0))).isZero();
		assertThat(stock(p.items().get(0))).isEqualTo(RefundFixture.STOCK);
		assertThat(refunds(p)).isZero();
		ledgerHolds(f, p.orderId());
	}

	@Test
	void PG_11_수량이_남은_것을_넘으면_422_items() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 2, 0));
		field(refund(m.http(), SHOP, p, key(), p.items().get(0), 3), "items", "남은 수량을 넘습니다");
		json(refund(m.http(), SHOP, p, key(), p.items().get(0), 1), 201);
		field(refund(operator, ADMIN, p, key(), p.items().get(0), 2), "items", "남은 수량을 넘습니다");
		assertThat(refunds(p)).isEqualTo(1);
		assertThat(settled(p.items().get(0))).isEqualTo(1);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void PG_11_같은_id_두_번_422() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 2, 0));
		field(refund(m.http(), SHOP, p, key(), p.items().get(0), 1, p.items().get(0), 1), "items", "환불할 품목을 고르세요");
		assertThat(refunds(p)).isZero();
		ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_22_접수와_취소의_작업_로그_한_줄_손님은_0줄() throws Exception {
		Member m = member();
		Placed refunded = placed(f, "delivered", m.id(), false, 0, new Line(12000, 2, 0));
		String k = key();
		json(refund(operator, ADMIN, refunded, k, refunded.items().get(0), 1), 201);
		json(refund(operator, ADMIN, refunded, k, refunded.items().get(0), 1), 200);
		assertThat(logs(refunded, "order.refund")).isEqualTo(1);
		assertThat(one("SELECT target_type || '|' || summary FROM operation_logs WHERE action = 'order.refund' AND target_id = ?",
				refunded.orderNo())).isEqualTo("order|접수 12000");
		Placed cancelled = placed(f, "paid", m.id(), false, 3000, new Line(12000, 1, 0));
		json(cancel(operator, ADMIN, cancelled, key()), 200);
		assertThat(one("SELECT target_type || '|' || summary FROM operation_logs WHERE action = 'order.cancel' AND target_id = ?",
				cancelled.orderNo())).isEqualTo("order|전체 취소 15000 (paid → cancelled)");
		Placed customer = placed(f, "paid", m.id(), false, 0, new Line(12000, 2, 0));
		json(refund(m.http(), SHOP, customer, key(), customer.items().get(0), 1), 201);
		json(cancel(m.http(), SHOP, customer, key()), 200);
		assertThat(logs(customer, "order.refund") + logs(customer, "order.cancel")).isZero();
		for (Placed p : List.of(refunded, cancelled, customer)) {
			ledgerHolds(f, p.orderId());
		}
	}

	// ── Review Focus 1~3 ────────────────────────────────────────────────────────────

	@Test
	void P506_상태마다_맞는_409_문구() throws Exception {
		Member m = member();
		Map<String, String> want = Map.of("cancelled", ALREADY_CANCELLED, "payment_pending", NOT_PAID, "awaiting_deposit", NOT_PAID,
				"in_transit", NOT_CANCELLABLE, "delivered", NOT_CANCELLABLE);
		for (Map.Entry<String, String> e : want.entrySet()) {
			Placed p = placed(f, e.getKey(), m.id(), false, 0, new Line(10000, 1, 0));
			HttpResponse<String> r = cancel(m.http(), SHOP, p, key());
			expect(r, 409, e.getValue());
			if (!e.getValue().equals(NOT_CANCELLABLE)) {
				assertThat(r.body()).doesNotContain("배송이 시작된");
			}
			assertThat(status(p)).isEqualTo(e.getKey());
			assertThat(refunds(p)).isZero();
		}
		// 접수도 결제 전·취소된 주문에는 같은 문구, 그 밖의 닫힌 상태는 접수할 수 없다는 문구
		Map<String, String> request = Map.of("cancelled", ALREADY_CANCELLED, "payment_pending", NOT_PAID, "awaiting_deposit", NOT_PAID,
				"confirmed", "환불을 요청할 수 없는 주문입니다", "refunded", "환불을 요청할 수 없는 주문입니다");
		for (Map.Entry<String, String> e : request.entrySet()) {
			Placed p = placed(f, e.getKey(), m.id(), false, 0, new Line(10000, 1, 0));
			expect(refund(m.http(), SHOP, p, key(), p.items().get(0), 1), 409, e.getValue());
			assertThat(refunds(p)).isZero();
			assertThat(settled(p.items().get(0))).isZero();
		}
	}

	@Test
	void 요청_사유는_앞뒤를_떼고_501자면_422() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 3, 0));
		String reason = "가".repeat(500);
		for (String sent : List.of(" \n\t ", "  " + reason + "\n")) {
			JsonNode r = json(m.http().post(SHOP + p.orderNo() + "/refunds", JSON.writeValueAsString(Map.of("request_key", key(), "items",
					List.of(Map.of("order_item_id", p.items().get(0).toString(), "quantity", 1)), "reason", sent))), 201);
			assertThat(one("SELECT reason FROM refunds WHERE id = ?", id(r))).isEqualTo(sent.strip());
		}
		for (String path : List.of(SHOP + p.orderNo() + "/refunds", SHOP + p.orderNo() + "/cancel")) {
			field(m.http().post(path, JSON.writeValueAsString(Map.of("request_key", key(), "items",
					List.of(Map.of("order_item_id", p.items().get(0).toString(), "quantity", 1)), "reason", " " + reason + "가 "))), "reason",
					"사유는 500자까지");
		}
		assertThat(refunds(p)).isEqualTo(2);
		ledgerHolds(f, p.orderId());
	}

	@Test
	void 품목_입력이_비거나_0이거나_겹치거나_꼴이_틀리면_4xx_행_없음() throws Exception {
		Member m = member();
		Placed p = placed(f, "delivered", m.id(), false, 0, new Line(10000, 3, 0));
		String item = p.items().get(0).toString();
		String path = SHOP + p.orderNo() + "/refunds";
		for (TestHttp who : List.of(m.http(), operator)) {
			String to = who == operator ? ADMIN + p.orderNo() + "/refunds" : path;
			for (String body : List.of("{\"request_key\":\"" + key() + "\",\"items\":[]}", "{\"request_key\":\"" + key() + "\"}",
					"{\"request_key\":\"" + key() + "\",\"items\":[{\"order_item_id\":\"" + item + "\",\"quantity\":0}]}",
					"{\"request_key\":\"" + key() + "\",\"items\":[{\"order_item_id\":\"" + item + "\"}]}",
					"{\"request_key\":\"" + key() + "\",\"items\":[{\"order_item_id\":\"" + item + "\",\"quantity\":1000}]}",
					"{\"request_key\":\"" + key() + "\",\"items\":[{\"quantity\":1}]}",
					"{\"request_key\":\"" + key() + "\",\"items\":[{\"order_item_id\":\"" + item + "\",\"quantity\":1},{\"order_item_id\":\""
							+ item + "\",\"quantity\":1}]}")) {
				field(who.post(to, body), "items", "환불할 품목을 고르세요");
			}
			HttpResponse<String> bad = who.post(to, "{\"request_key\":\"" + key() + "\",\"items\":[{\"order_item_id\":\"x\",\"quantity\":1}]}");
			assertThat(bad.statusCode()).as(bad.body()).isEqualTo(400);
			for (String k : List.of("", key().toUpperCase(), key().substring(1), "not-a-key")) {
				field(who.post(to, refundBody(k, item, 1)), "request_key", "요청 키가 올바르지 않습니다 — 화면을 새로 고쳐 주세요");
			}
			field(who.post(to, "{\"items\":[{\"order_item_id\":\"" + item + "\",\"quantity\":1}]}"), "request_key",
					"요청 키가 올바르지 않습니다 — 화면을 새로 고쳐 주세요");
		}
		field(m.http().post(SHOP + p.orderNo() + "/cancel", "{\"request_key\":\"NOT\"}"), "request_key",
				"요청 키가 올바르지 않습니다 — 화면을 새로 고쳐 주세요");
		assertThat(refunds(p)).isZero();
		assertThat(settled(p.items().get(0))).isZero();
		assertThat(status(p)).isEqualTo("delivered");
		ledgerHolds(f, p.orderId());
	}
}
