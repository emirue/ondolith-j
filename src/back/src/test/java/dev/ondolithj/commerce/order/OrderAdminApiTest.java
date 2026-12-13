package dev.ondolithj.commerce.order;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import dev.ondolithj.commerce.payment.RefundFixture;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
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
 * 관리 주문 전이 A-506·송장 A-510(3-F 스펙 PF-9~11·14·21, 2.1·2.5·2.7, P3F-6~9). 주문은 SQL 행(주문번호 꼴)이고, 경쟁은 원시 연결이 주문 행을
 * 쥐고 pg_locks 로 기다림을 확인한 뒤 놓는다(시간에 기대지 않는다). 이 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다.
 */
class OrderAdminApiTest {

	static final String ORDERS = "/api/admin/shop/orders/";

	static final String CHANGED = "주문 상태가 이미 바뀌었습니다. 새로 고친 뒤 다시 확인하세요";

	static final String ALPHABET = "34679ACDEFGHJKMNPQRTUVWXY";

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper JSON = JsonMapper.builder().build();

	static AuthFixture f;

	/** superuser·시드 operator·editor(order.* 없음)·order.view 만. */
	static TestHttp admin;

	static TestHttp operator;

	static TestHttp editor;

	static TestHttp viewer;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 앱 연결의 잠금 대기에 상한을 둔다 — 잠금이 잘못되면 멈추지 않고 실패한다
		f.startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		f.sql("INSERT INTO roles (key, name) VALUES ('p3f_viewer', '시험')");
		f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
				+ "WHERE r.key = 'p3f_viewer' AND p.key IN ('admin.access', 'order.view')");
		admin = login("admin");
		operator = login("operator");
		editor = login("editor");
		viewer = login("p3f_viewer");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	/** 작업 로그는 TRUNCATE 도 막혀 있다(V3) — 기록은 주문번호(시험마다 새로)로 가려 센다. */
	@AfterEach
	void clear() throws SQLException {
		f.sql("TRUNCATE orders, order_items, payments CASCADE");
	}

	static TestHttp login(String role) throws Exception {
		String email = "p3f-oa" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, role);
		return f.loginAs(email);
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	record Row(UUID id, String no) {
	}

	/** 주문번호 꼴의 SQL 비회원 주문. */
	static Row order(String status) throws SQLException {
		StringBuilder no = new StringBuilder("20261213-P3F");
		long n = SEQ.incrementAndGet();
		for (int i = 0; i < 7; i++) {
			no.append(ALPHABET.charAt((int) (n % 25)));
			n /= 25;
		}
		UUID id = UUID.fromString(one("INSERT INTO orders (order_no, status, subtotal_amount, discount_amount, shipping_fee, total_amount, "
				+ "orderer_email, orderer_phone, receiver_name, receiver_phone, postcode, address1) VALUES (?, ?, 1000, 0, 0, 1000, "
				+ "'p3f-order@ondolith.test', '01000000000', '시험 손님', '01000000000', '01234', '시험시 시험로 1') RETURNING id",
				no.toString(), status));
		return new Row(id, no.toString());
	}

	static String body(Map<String, Object> m) {
		return JSON.writeValueAsString(m);
	}

	static HttpResponse<String> transition(TestHttp http, Row r, String from, String to) throws Exception {
		return http.post(ORDERS + r.no() + "/transition", body(Map.of("from", from, "to", to)));
	}

	static HttpResponse<String> ship(TestHttp http, Row r, String from, String carrier, String trackingNo) throws Exception {
		return http.post(ORDERS + r.no() + "/shipment", body(Map.of("from", from, "carrier", carrier, "tracking_no", trackingNo)));
	}

	static String status(Row r) throws SQLException {
		return one("SELECT status FROM orders WHERE id = ?", r.id());
	}

	static long logs(Row r, String action) throws SQLException {
		return Long.parseLong(one("SELECT count(*) FROM operation_logs WHERE action = ? AND target_id = ?", action, r.no()));
	}

	static String summary(Row r, String action) throws SQLException {
		return one("SELECT target_type || '|' || summary FROM operation_logs WHERE action = ? AND target_id = ? ORDER BY created_at DESC, "
				+ "id DESC LIMIT 1", action, r.no());
	}

	/** 송장 행(order_id 의 initial)을 「택배사|번호」로. 없으면 null. */
	static String shipment(Row r) throws SQLException {
		return one("SELECT (SELECT carrier || '|' || tracking_no FROM shipments WHERE order_id = ? AND kind = 'initial')", r.id());
	}

	static long shipments(Row r) throws SQLException {
		return Long.parseLong(one("SELECT count(*) FROM shipments WHERE order_id = ?", r.id()));
	}

	static void expect(HttpResponse<String> r, int code, String detail) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(code);
		assertThat(JSON.readTree(r.body()).get("detail").asString()).isEqualTo(detail);
	}

	static void field(HttpResponse<String> r, String field, String message) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
		assertThat(JSON.readTree(r.body()).at("/errors/" + field).asString()).as(r.body()).isEqualTo(message);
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

	static CompletableFuture<HttpResponse<String>> async(TestHttp http, String path, Map<String, Object> m) throws Exception {
		return http.postAsync(path, body(m), Duration.ofSeconds(40));
	}

	// ── P3F-6 경쟁 ───────────────────────────────────────────────────────────────────

	@Test
	@Timeout(60)
	void P3F_6_원시_연결이_paid_행을_쥔_동안_preparing_으로_바뀌면_409_기록_0() throws Exception {
		Row r = order("paid");
		CompletableFuture<HttpResponse<String>> a;
		try (Connection h = hold()) {
			run(h, "SELECT 1 FROM orders WHERE id = ? FOR NO KEY UPDATE", r.id());
			a = async(operator, ORDERS + r.no() + "/transition", Map.of("from", "paid", "to", "preparing"));
			f.awaitLockWaiters(1);
			run(h, "UPDATE orders SET status = 'preparing', updated_at = now() WHERE id = ?", r.id());
			h.commit();
		}
		expect(a.get(30, TimeUnit.SECONDS), 409, CHANGED);
		assertThat(status(r)).isEqualTo("preparing");
		assertThat(logs(r, "order.transition")).isZero();
	}

	@Test
	@Timeout(60)
	void P3F_6_동시_둘은_204_하나_409_하나_기록_하나() throws Exception {
		Row r = order("paid");
		CompletableFuture<HttpResponse<String>> a;
		CompletableFuture<HttpResponse<String>> b;
		try (Connection h = hold()) {
			run(h, "SELECT 1 FROM orders WHERE id = ? FOR NO KEY UPDATE", r.id());
			a = async(admin, ORDERS + r.no() + "/transition", Map.of("from", "paid", "to", "preparing"));
			b = async(operator, ORDERS + r.no() + "/transition", Map.of("from", "paid", "to", "preparing"));
			f.awaitLockWaiters(2);
			h.commit();
		}
		List<HttpResponse<String>> done = List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
		assertThat(done.stream().map(HttpResponse::statusCode)).containsExactlyInAnyOrder(204, 409);
		expect(done.stream().filter(x -> x.statusCode() == 409).findFirst().orElseThrow(), 409, CHANGED);
		assertThat(status(r)).isEqualTo("preparing");
		assertThat(logs(r, "order.transition")).isEqualTo(1);
	}

	// ── P3F-7 A-506 표 ───────────────────────────────────────────────────────────────

	@Test
	void P3F_7_허용_짝_둘은_204_와_기록() throws Exception {
		Row paid = order("paid");
		assertThat(transition(operator, paid, "paid", "preparing").statusCode()).isEqualTo(204);
		assertThat(status(paid)).isEqualTo("preparing");
		assertThat(summary(paid, "order.transition")).isEqualTo("order|paid → preparing");
		Row moving = order("in_transit");
		assertThat(transition(operator, moving, "in_transit", "delivered").statusCode()).isEqualTo(204);
		assertThat(status(moving)).isEqualTo("delivered");
		assertThat(summary(moving, "order.transition")).isEqualTo("order|in_transit → delivered");
		assertThat(one("SELECT actor_email FROM operation_logs WHERE target_id = ?", moving.no())).startsWith("p3f-oa");
	}

	@Test
	void P3F_7_짝_밖_일곱은_질의_전_422() throws Exception {
		Row paid = order("paid");
		Row ghost = new Row(UUID.randomUUID(), "20261213-P3FYYYYYYY");
		for (List<String> pair : List.of(List.of("preparing", "in_transit"), List.of("delivered", "confirmed"), List.of("paid", "cancelled"),
				List.of("in_transit", "refunded"), List.of("in_transit", "preparing"), List.of("paid", "PAID"), List.of("paid", "x"))) {
			for (Row r : List.of(paid, ghost)) {
				field(transition(operator, r, pair.get(0), pair.get(1)), "to", "이 화면에서 바꿀 수 없는 상태입니다");
			}
		}
		field(operator.post(ORDERS + paid.no() + "/transition", "{}"), "to", "이 화면에서 바꿀 수 없는 상태입니다");
		assertThat(status(paid)).isEqualTo("paid");
		assertThat(logs(paid, "order.transition")).isZero();
	}

	@Test
	void P3F_7_from_불일치_409_없는_번호_404() throws Exception {
		Row moving = order("in_transit");
		expect(transition(operator, moving, "paid", "preparing"), 409, CHANGED);
		assertThat(status(moving)).isEqualTo("in_transit");
		assertThat(logs(moving, "order.transition")).isZero();
		for (String no : List.of("20261213-P3FYYYYYYY", "20261213-OOOOOOOOOO", moving.no().toLowerCase())) {
			expect(operator.post(ORDERS + no + "/transition", body(Map.of("from", "paid", "to", "preparing"))), 404, "찾을 수 없습니다");
		}
	}

	@Test
	void P3F_7_기록_실패면_상태_그대로_500() throws Exception {
		Row paid = order("paid");
		f.sql("CREATE FUNCTION p3f_oplog_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'p3f'; END $$");
		try {
			f.sql("CREATE TRIGGER p3f_oplog_fail BEFORE INSERT ON operation_logs FOR EACH ROW WHEN (NEW.action LIKE 'order.%') "
					+ "EXECUTE FUNCTION p3f_oplog_fail()");
			assertThat(transition(operator, paid, "paid", "preparing").statusCode()).isEqualTo(500);
			Row preparing = order("preparing");
			assertThat(ship(operator, preparing, "preparing", "cj", "1234").statusCode()).isEqualTo(500);
			assertThat(status(preparing)).isEqualTo("preparing");
			assertThat(shipments(preparing)).isZero();
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS p3f_oplog_fail ON operation_logs");
			f.sql("DROP FUNCTION IF EXISTS p3f_oplog_fail()");
		}
		assertThat(status(paid)).isEqualTo("paid");
		assertThat(logs(paid, "order.transition")).isZero();
	}

	@Test
	void P3F_7_order_update_없거나_order_view_만_있으면_403() throws Exception {
		Row paid = order("paid");
		Row preparing = order("preparing");
		for (TestHttp denied : List.of(editor, viewer)) {
			assertThat(transition(denied, paid, "paid", "preparing").statusCode()).isEqualTo(403);
			assertThat(ship(denied, preparing, "preparing", "cj", "1234").statusCode()).isEqualTo(403);
		}
		assertThat(transition(f.http(), paid, "paid", "preparing").statusCode()).isEqualTo(401);
		assertThat(status(paid)).isEqualTo("paid");
		assertThat(status(preparing)).isEqualTo("preparing");
		assertThat(shipments(preparing)).isZero();
	}

	// ── P3F-8 A-510 ─────────────────────────────────────────────────────────────────

	@Test
	void P3F_8_preparing_에_첫_송장이면_in_transit_과_송장_행과_끝_4자_기록() throws Exception {
		Row r = order("preparing");
		assertThat(ship(operator, r, "preparing", "cj", "1234-5678-9012").statusCode()).isEqualTo(204);
		assertThat(status(r)).isEqualTo("in_transit");
		assertThat(one("SELECT count(*) || '|' || min(kind) || '|' || min(carrier) || '|' || min(tracking_no) || '|' "
				+ "|| bool_and(shipped_at > now() - interval '1 minute' AND shipped_at = created_at) FROM shipments WHERE order_id = ?", r.id()))
			.isEqualTo("1|initial|cj|1234-5678-9012|true");
		assertThat(summary(r, "order.shipment")).isEqualTo("order|cj ****9012 (preparing → in_transit)");
		// 송장 전체는 기록 어디에도 없다(log.view 는 order.view 가 없는 사람에게도 줄 수 있다)
		assertThat(one("SELECT count(*) FROM operation_logs o WHERE o::text LIKE '%5678-9012%' OR o::text LIKE '%1234-5678%'"))
			.isEqualTo("0");
		// A-505 배송 칸: 이름·친 그대로의 번호·틀 + 인코딩한 번호
		JsonNode s = JSON.readTree(operator.get(ORDERS + r.no()).body()).get("shipments");
		assertThat(s).hasSize(1);
		assertThat(List.of(s.get(0).get("carrier_name").asString(), s.get(0).get("tracking_no").asString(),
				s.get(0).get("tracking_url").asString())).containsExactly("CJ대한통운", "1234-5678-9012",
						"https://trace.cjlogistics.com/next/tracking.html?wblNo=1234-5678-9012");
	}

	@Test
	void P3F_8_in_transit_수정은_같은_행을_바꾸고_shipped_at_그대로() throws Exception {
		Row r = order("preparing");
		assertThat(ship(operator, r, "preparing", "cj", "1234-5678-9012").statusCode()).isEqualTo(204);
		String before = one("SELECT id || '|' || shipped_at FROM shipments WHERE order_id = ?", r.id());
		assertThat(ship(operator, r, "in_transit", "hanjin", "999").statusCode()).isEqualTo(204);
		assertThat(one("SELECT id || '|' || shipped_at FROM shipments WHERE order_id = ?", r.id())).isEqualTo(before);
		assertThat(shipment(r)).isEqualTo("hanjin|999");
		assertThat(one("SELECT '' || (updated_at > shipped_at) FROM shipments WHERE order_id = ?", r.id())).isEqualTo("true");
		assertThat(status(r)).isEqualTo("in_transit");
		assertThat(summary(r, "order.shipment")).isEqualTo("order|hanjin ****999 수정");
		assertThat(logs(r, "order.shipment")).isEqualTo(2);
		// 기타는 링크가 없다
		assertThat(ship(operator, r, "in_transit", "etc", "QUICK-1").statusCode()).isEqualTo(204);
		JsonNode s = JSON.readTree(operator.get(ORDERS + r.no()).body()).get("shipments").get(0);
		assertThat(List.of(s.get("carrier_name").asString(), s.get("tracking_no").asString())).containsExactly("기타", "QUICK-1");
		assertThat(s.get("tracking_url").isNull()).isTrue();
	}

	@Test
	void P3F_8_거부들() throws Exception {
		Row paid = order("paid");
		expect(ship(operator, paid, "preparing", "cj", "1234"), 409, CHANGED);
		Row delivered = order("delivered");
		expect(ship(operator, delivered, "in_transit", "cj", "1234"), 409, CHANGED);
		Row r = order("preparing");
		for (String from : List.of("paid", "delivered", "x")) {
			field(ship(operator, r, from, "cj", "1234"), "from", "첫 입력은 배송 준비, 수정은 배송 중, 교환 송장은 교환 발송에서만 됩니다");
		}
		for (String carrier : List.of("fedex", "CJ", "")) {
			field(ship(operator, r, "preparing", carrier, "1234"), "carrier", "지원하지 않는 택배사입니다");
		}
		for (String no : List.of("", "1".repeat(65), "12 34", "<b>", "\"><script>", "12/34")) {
			field(ship(operator, r, "preparing", "cj", no), "tracking_no", "영문·숫자·- 만 64자까지 쓸 수 있습니다");
		}
		// 상태 칸은 값과 무관하게 거부(무시가 아니다 — 원문 19 A-510)
		field(operator.post(ORDERS + r.no() + "/shipment", body(Map.of("from", "preparing", "carrier", "cj", "tracking_no", "1234",
				"status", "in_transit"))), "status", "상태는 이 화면에서 정하지 않습니다");
		field(operator.post(ORDERS + r.no() + "/shipment", body(Map.of("from", "preparing", "carrier", "cj", "tracking_no", "1234",
				"status", "preparing"))), "status", "상태는 이 화면에서 정하지 않습니다");
		expect(ship(operator, new Row(UUID.randomUUID(), "20261213-P3FYYYYYYY"), "preparing", "cj", "1234"), 404, "찾을 수 없습니다");
		for (Row x : List.of(paid, delivered, r)) {
			assertThat(shipments(x)).isZero();
			assertThat(logs(x, "order.shipment")).isZero();
		}
		assertThat(List.of(status(paid), status(delivered), status(r))).containsExactly("paid", "delivered", "preparing");
	}

	@Test
	@Timeout(60)
	void P3F_8_동시_첫_입력은_204_하나_409_하나_송장_한_행() throws Exception {
		Row r = order("preparing");
		CompletableFuture<HttpResponse<String>> a;
		CompletableFuture<HttpResponse<String>> b;
		try (Connection h = hold()) {
			run(h, "SELECT 1 FROM orders WHERE id = ? FOR NO KEY UPDATE", r.id());
			a = async(admin, ORDERS + r.no() + "/shipment", Map.of("from", "preparing", "carrier", "cj", "tracking_no", "1111"));
			b = async(operator, ORDERS + r.no() + "/shipment", Map.of("from", "preparing", "carrier", "hanjin", "tracking_no", "2222"));
			f.awaitLockWaiters(2);
			h.commit();
		}
		HttpResponse<String> ra = a.get(30, TimeUnit.SECONDS);
		HttpResponse<String> rb = b.get(30, TimeUnit.SECONDS);
		assertThat(List.of(ra.statusCode(), rb.statusCode())).containsExactlyInAnyOrder(204, 409);
		expect(ra.statusCode() == 409 ? ra : rb, 409, CHANGED);
		// 진 쪽이 앞사람 송장을 덮지 않는다
		assertThat(shipments(r)).isEqualTo(1);
		assertThat(shipment(r)).isEqualTo(ra.statusCode() == 204 ? "cj|1111" : "hanjin|2222");
		assertThat(status(r)).isEqualTo("in_transit");
		assertThat(logs(r, "order.shipment")).isEqualTo(1);
	}

	/** 2.7 #2': 수정끼리는 주문 행에서 줄을 서고 둘 다 204 — 뒤에 커밋한 값이 남는다(먼저 기다린 쪽이 먼저 잠근다). */
	@Test
	@Timeout(60)
	void P3F_8_동시_수정은_둘_다_204_뒤엣것() throws Exception {
		Row r = order("preparing");
		assertThat(ship(operator, r, "preparing", "cj", "1234").statusCode()).isEqualTo(204);
		CompletableFuture<HttpResponse<String>> a;
		CompletableFuture<HttpResponse<String>> b;
		try (Connection h = hold()) {
			run(h, "SELECT 1 FROM orders WHERE id = ? FOR NO KEY UPDATE", r.id());
			a = async(admin, ORDERS + r.no() + "/shipment", Map.of("from", "in_transit", "carrier", "lotte", "tracking_no", "1111"));
			f.awaitLockWaiters(1);
			b = async(operator, ORDERS + r.no() + "/shipment", Map.of("from", "in_transit", "carrier", "logen", "tracking_no", "2222"));
			f.awaitLockWaiters(2);
			h.commit();
		}
		assertThat(List.of(a.get(30, TimeUnit.SECONDS).statusCode(), b.get(30, TimeUnit.SECONDS).statusCode())).containsExactly(204, 204);
		assertThat(shipments(r)).isEqualTo(1);
		assertThat(shipment(r)).isEqualTo("logen|2222");
		assertThat(logs(r, "order.shipment")).isEqualTo(3);
	}

	/**
	 * 3-H2 P3H2-10(PX-14): from = exchange_shipped 는 교환발송 주문만 — 다른 상태는 409 이고 송장·기록이 없다. 교환발송 주문에는 교환 송장
	 * 한 행(kind exchange·return_id)이 생기고 상태는 그대로다(넣고 고치기·도착은 ExchangeCompleteApiTest).
	 */
	@Test
	void P3H2_10_A510_from_exchange_shipped_는_교환_발송_주문만_다른_상태는_409() throws Exception {
		for (String s : List.of("preparing", "in_transit", "delivered", "exchange_collected")) {
			Row r = order(s);
			expect(ship(operator, r, "exchange_shipped", "cj", "1234"), 409, CHANGED);
			assertThat(status(r)).isEqualTo(s);
			assertThat(shipments(r)).isZero();
			assertThat(logs(r, "order.shipment")).isZero();
		}
		RefundFixture.Placed p = RefundFixture.placed(f, "delivered", null, false, 0, new RefundFixture.Line(1000, 1, 0));
		UUID item = p.items().get(0);
		UUID x = RefundFixture.exchangeRow(f, p.orderId(), "collected", item, 1, RefundFixture.variant(f, item, 0, 1), 0);
		f.sql("UPDATE orders SET status = 'exchange_shipped' WHERE id = ?", p.orderId());
		Row r = new Row(p.orderId(), p.orderNo());
		assertThat(ship(operator, r, "exchange_shipped", "cj", "1234").statusCode()).isEqualTo(204);
		assertThat(one("SELECT count(*) || '|' || min(kind) || '|' || min(return_id::text) FROM shipments WHERE order_id = ?", r.id()))
			.isEqualTo("1|exchange|" + x);
		assertThat(status(r)).isEqualTo("exchange_shipped");
		assertThat(summary(r, "order.shipment")).isEqualTo("order|교환 cj ****1234");
	}

	/** Review Focus 3: 붙여 넣은 송장의 앞뒤 공백·줄바꿈은 떼고, 가운데 공백은 422 다. */
	@Test
	void 송장의_앞뒤_공백은_떼고_가운데_공백은_422() throws Exception {
		Row r = order("preparing");
		field(ship(operator, r, "preparing", "cj", "1234 5678"), "tracking_no", "영문·숫자·- 만 64자까지 쓸 수 있습니다");
		assertThat(ship(operator, r, "preparing", "cj", "  1234-5678\n").statusCode()).isEqualTo(204);
		assertThat(shipment(r)).isEqualTo("cj|1234-5678");
		assertThat(ship(operator, r, "in_transit", "cj", "\t9999 ").statusCode()).isEqualTo(204);
		assertThat(shipment(r)).isEqualTo("cj|9999");
	}

	// ── P3F-9 배송완료 시각 ───────────────────────────────────────────────────────────

	@Test
	void P3F_9_in_transit_에서_delivered_면_delivered_at_이_updated_at_과_같고_다른_전이는_건드리지_않는다() throws Exception {
		Row r = order("paid");
		assertThat(transition(operator, r, "paid", "preparing").statusCode()).isEqualTo(204);
		assertThat(one("SELECT '' || (delivered_at IS NULL) FROM orders WHERE id = ?", r.id())).isEqualTo("true");
		assertThat(ship(operator, r, "preparing", "cj", "1234").statusCode()).isEqualTo(204);
		assertThat(ship(operator, r, "in_transit", "hanjin", "5678").statusCode()).isEqualTo(204);
		assertThat(one("SELECT '' || (delivered_at IS NULL) FROM orders WHERE id = ?", r.id())).isEqualTo("true");
		assertThat(transition(operator, r, "in_transit", "delivered").statusCode()).isEqualTo(204);
		assertThat(one("SELECT status || '|' || (delivered_at = updated_at) FROM orders WHERE id = ?", r.id())).isEqualTo("delivered|true");
	}
}
