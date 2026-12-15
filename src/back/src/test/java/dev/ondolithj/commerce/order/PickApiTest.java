package dev.ondolithj.commerce.order;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import dev.ondolithj.commerce.payment.RefundFixture;
import dev.ondolithj.commerce.payment.RefundFixture.Line;
import dev.ondolithj.commerce.payment.RefundFixture.Placed;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-516 피킹 대조(3-I 스펙 PI-8·9, P3I-3·6·7·8·10). 서버는 아무 행도 바꾸지 않는다 — 센 수량은 화면이 들고 다닌다. 주문은 RefundFixture.placed(품목마다
 * 상품 하나·조합 하나), SKU·바코드는 SQL. 이 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다.
 */
class PickApiTest {

	static final String PICK = "/api/admin/shop/orders/%s/pick";

	static final String NOT_PICKABLE = "피킹할 수 있는 주문이 아닙니다";

	static final String NOT_IN_ORDER = "이 주문에 없는 상품입니다";

	static final String AMBIGUOUS = "여러 상품에 해당하는 코드입니다. QR로 다시 스캔하세요";

	static final String RECOUNT = "주문 품목이 바뀌었습니다. 처음부터 다시 세세요";

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static AuthFixture f;

	/** superuser·editor(order.* 없음)·order.view 만 받은 역할. */
	static TestHttp admin;

	static TestHttp editor;

	static TestHttp viewer;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		f.startShop(false);
		f.sql("INSERT INTO roles (key, name) VALUES ('p3i_order_viewer', '시험')");
		f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
				+ "WHERE r.key = 'p3i_order_viewer' AND p.key IN ('admin.access', 'order.view')");
		admin = login("admin");
		editor = login("editor");
		viewer = login("p3i_order_viewer");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	/** 작업 로그는 TRUNCATE 가 막혀 있어(V3) 주문번호(시험마다 새로)로 가려 센다. */
	@AfterEach
	void clear() throws SQLException {
		f.sql("TRUNCATE orders, products CASCADE");
	}

	static TestHttp login(String role) throws Exception {
		String email = "p3i-pick-" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, role);
		return f.loginAs(email);
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	static Placed placed(String status, Line... lines) throws SQLException {
		return RefundFixture.placed(f, status, null, false, 0, lines);
	}

	static UUID variantOf(UUID item) throws SQLException {
		return UUID.fromString(one("SELECT variant_id FROM order_items WHERE id = ?", item));
	}

	/** quantity 가 null 이면 칸을 싣지 않는다(기본 1). counted 키는 글자 그대로 싣는다(꼴 틀린 키 시험). */
	static HttpResponse<String> scan(TestHttp http, String orderNo, String code, Integer quantity, Map<?, ?> counted) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("code", code);
		if (quantity != null) {
			body.put("quantity", quantity);
		}
		body.put("counted", counted);
		return http.post(PICK.formatted(orderNo), json.writeValueAsString(body));
	}

	static JsonNode ok(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return json.readTree(r.body());
	}

	static void refused(HttpResponse<String> r, int status, String detail) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
		assertThat(json.readTree(r.body()).get("detail").asString()).isEqualTo(detail);
	}

	static void fieldError(HttpResponse<String> r, String field, String message) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
		assertThat(json.readTree(r.body()).at("/errors/" + field).asString()).as(r.body()).isEqualTo(message);
	}

	/** 통과 응답의 센 수량(조합 id 글자 → 수). */
	@SuppressWarnings("unchecked")
	static Map<String, Integer> counted(JsonNode result) {
		return json.treeToValue(result.get("counted"), Map.class);
	}

	/** 그 주문의 피킹 기록 요약(남긴 차례). */
	static List<String> logs(String orderNo) throws SQLException {
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT summary FROM operation_logs WHERE action = 'order.pick' AND target_id = ? "
						+ "ORDER BY created_at, id")) {
			s.setString(1, orderNo);
			List<String> out = new ArrayList<>();
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					out.add(r.getString(1));
				}
			}
			return out;
		}
	}

	/** 모든 조합의 재고·고친 시각과 그 주문 행 전부. */
	static String snapshot(UUID orderId) throws SQLException {
		return one("SELECT (SELECT json_agg(json_build_array(id, stock, updated_at) ORDER BY id) FROM product_variants)::text || "
				+ "(SELECT row_to_json(o)::text FROM orders o WHERE o.id = ?)", orderId);
	}

	// ── P3I-3 아무 행도 바꾸지 않는다 ───────────────────────────────────────────────────────

	@Test
	void P3I_3_거부는_주문_상태_updated_at_재고_그대로_기록_한_줄_칸_거부는_0줄() throws Exception {
		Placed o = placed("paid", new Line(1000, 2, 0), new Line(1000, 1, 0));
		UUID a = variantOf(o.items().get(0));
		UUID b = variantOf(o.items().get(1));
		UUID other = ProductsApiTest.product(f, "p3i-p1", 0, true);
		f.sql("UPDATE products SET name = '다른 상품' WHERE id = ?", other);
		f.sql("UPDATE product_variants SET sku = 'p3i-p1-sku', barcode = 'p3i-p1-dup' WHERE product_id = ?", other);
		f.sql("UPDATE product_variants SET sku = 'p3i-p1-dup' WHERE id = ?", b);
		String before = snapshot(o.orderId());

		refused(scan(admin, o.orderNo(), "p3i-p1-sku", null, Map.of()), 422, NOT_IN_ORDER + ": 다른 상품");
		refused(scan(admin, o.orderNo(), a.toString(), 3, Map.of()), 422, "주문 수량(2개)을 넘었습니다");
		refused(scan(admin, o.orderNo(), "p3i-p1-dup", null, Map.of()), 422, AMBIGUOUS);
		refused(scan(admin, o.orderNo(), "p3i-p1-none", null, Map.of()), 422, NOT_IN_ORDER);
		fieldError(scan(admin, o.orderNo(), a.toString(), 0, Map.of()), "quantity", "1 이상 999 이하");

		assertThat(snapshot(o.orderId())).isEqualTo(before);
		assertThat(logs(o.orderNo())).containsExactly("피킹 거부 · " + NOT_IN_ORDER + ": 다른 상품 · p3i-p1-sku",
				"피킹 거부 · 주문 수량(2개)을 넘었습니다 · " + a, "피킹 거부 · " + AMBIGUOUS + " · p3i-p1-dup",
				"피킹 거부 · " + NOT_IN_ORDER + " · p3i-p1-none");
	}

	@Test
	void P3I_3_완료는_기록_한_줄_완료가_아닌_통과는_0줄_주문_재고_그대로() throws Exception {
		Placed o = placed("preparing", new Line(1000, 2, 0), new Line(1000, 1, 0));
		UUID a = variantOf(o.items().get(0));
		UUID b = variantOf(o.items().get(1));
		String before = snapshot(o.orderId());

		JsonNode lines = ok(admin.get(PICK.formatted(o.orderNo()))).get("lines");
		assertThat(lines).hasSize(2);
		for (int i = 0; i < 2; i++) {
			assertThat(lines.get(i).get("variant_id").asString()).isEqualTo(List.of(a, b).get(i).toString());
			assertThat(lines.get(i).get("product_name").asString()).isEqualTo("시험 상품");
			assertThat(lines.get(i).get("option_label").asString()).isEmpty();
			assertThat(lines.get(i).get("quantity").asInt()).isEqualTo(List.of(2, 1).get(i));
		}

		JsonNode first = ok(scan(admin, o.orderNo(), a.toString(), null, Map.of()));
		assertThat(counted(first)).isEqualTo(Map.of(a.toString(), 1));
		assertThat(first.get("complete").asBoolean()).isFalse();
		JsonNode second = ok(scan(admin, o.orderNo(), b.toString(), 1, Map.of(a, 1)));
		assertThat(counted(second)).isEqualTo(Map.of(a.toString(), 1, b.toString(), 1));
		assertThat(second.get("complete").asBoolean()).isFalse();
		assertThat(logs(o.orderNo())).isEmpty();

		JsonNode last = ok(scan(admin, o.orderNo(), a.toString(), 1, Map.of(a, 1, b, 1)));
		assertThat(counted(last)).isEqualTo(Map.of(a.toString(), 2, b.toString(), 1));
		assertThat(last.get("complete").asBoolean()).isTrue();
		assertThat(logs(o.orderNo())).containsExactly("피킹 대조 완료");
		assertThat(snapshot(o.orderId())).isEqualTo(before);
	}

	// ── P3I-6 정확 일치만 ────────────────────────────────────────────────────────────────

	@Test
	void P3I_6_SKU_와_바코드가_겹치는_코드는_모호_422() throws Exception {
		// 둘 다 이 주문의 품목이다 — 하나를 골라도 목록 안이라 ⑥ 으로 새지 않는다
		Placed o = placed("paid", new Line(1000, 1, 0), new Line(1000, 1, 0));
		f.sql("UPDATE product_variants SET sku = 'p3i-p2' WHERE id = ?", variantOf(o.items().get(0)));
		f.sql("UPDATE product_variants SET barcode = 'p3i-p2' WHERE id = ?", variantOf(o.items().get(1)));
		refused(scan(admin, o.orderNo(), "p3i-p2", null, Map.of()), 422, AMBIGUOUS);
		assertThat(logs(o.orderNo())).containsExactly("피킹 거부 · " + AMBIGUOUS + " · p3i-p2");
	}

	@Test
	void P3I_6_이름_일부만_맞는_코드는_이_주문에_없는_상품_422() throws Exception {
		Placed o = placed("paid", new Line(1000, 1, 0));
		f.sql("UPDATE products SET name = '장갑 p3i-p3 묶음' WHERE id = (SELECT product_id FROM order_items WHERE id = ?)", o.items().get(0));
		refused(scan(admin, o.orderNo(), "p3i-p3", null, Map.of()), 422, NOT_IN_ORDER);
	}

	@Test
	void P3I_6_QR_SKU_바코드_셋_모두로_대조된다() throws Exception {
		Placed o = placed("paid", new Line(1000, 3, 0));
		UUID a = variantOf(o.items().get(0));
		f.sql("UPDATE product_variants SET sku = 'p3i-p4-sku', barcode = 'p3i-p4-bar' WHERE id = ?", a);
		// QR 내용은 조합 id 다(Task 1 복호 시험). 스캐너가 붙인 가장자리 공백은 자른다
		JsonNode byQr = ok(scan(admin, o.orderNo(), a.toString(), null, Map.of()));
		assertThat(counted(byQr)).isEqualTo(Map.of(a.toString(), 1));
		JsonNode bySku = ok(scan(admin, o.orderNo(), " p3i-p4-sku ", null, Map.of(a, 1)));
		assertThat(counted(bySku)).isEqualTo(Map.of(a.toString(), 2));
		JsonNode byBarcode = ok(scan(admin, o.orderNo(), "p3i-p4-bar", null, Map.of(a, 2)));
		assertThat(counted(byBarcode)).isEqualTo(Map.of(a.toString(), 3));
		assertThat(byBarcode.get("complete").asBoolean()).isTrue();
	}

	// ── P3I-7 남은 수량 ─────────────────────────────────────────────────────────────────

	@Test
	void P3I_7_부분_환불한_품목은_남은_수량만_센다() throws Exception {
		Placed o = placed("paid", new Line(1000, 2, 0), new Line(1000, 1, 0));
		UUID a = variantOf(o.items().get(0));
		f.sql("UPDATE order_items SET settled_quantity = 1 WHERE id = ?", o.items().get(0));
		// 다 환불한 줄은 목록에서 빠진다
		f.sql("UPDATE order_items SET settled_quantity = 1 WHERE id = ?", o.items().get(1));
		JsonNode lines = ok(admin.get(PICK.formatted(o.orderNo()))).get("lines");
		assertThat(lines).hasSize(1);
		assertThat(lines.get(0).get("variant_id").asString()).isEqualTo(a.toString());
		assertThat(lines.get(0).get("quantity").asInt()).isEqualTo(1);

		assertThat(ok(scan(admin, o.orderNo(), a.toString(), null, Map.of())).get("complete").asBoolean()).isTrue();
		refused(scan(admin, o.orderNo(), a.toString(), null, Map.of(a, 1)), 422, "주문 수량(1개)을 넘었습니다");
	}

	@Test
	void P3I_7_남은_999_센_998_에서_수량_2_는_422_1_은_complete() throws Exception {
		Placed o = placed("paid", new Line(1, 999, 0));
		UUID a = variantOf(o.items().get(0));
		refused(scan(admin, o.orderNo(), a.toString(), 2, Map.of(a, 998)), 422, "주문 수량(999개)을 넘었습니다");
		JsonNode r = ok(scan(admin, o.orderNo(), a.toString(), 1, Map.of(a, 998)));
		assertThat(counted(r)).isEqualTo(Map.of(a.toString(), 999));
		assertThat(r.get("complete").asBoolean()).isTrue();
	}

	// ── P3I-8 상태·칸 ───────────────────────────────────────────────────────────────────

	@Test
	void P3I_8_paid_preparing_만_200_나머지_409() throws Exception {
		for (String status : List.of("paid", "preparing")) {
			Placed o = placed(status, new Line(1000, 1, 0));
			ok(admin.get(PICK.formatted(o.orderNo())));
			ok(scan(admin, o.orderNo(), variantOf(o.items().get(0)).toString(), null, Map.of()));
		}
		for (String status : List.of("in_transit", "delivered", "payment_pending", "cancelled")) {
			Placed o = placed(status, new Line(1000, 1, 0));
			refused(admin.get(PICK.formatted(o.orderNo())), 409, NOT_PICKABLE);
			refused(scan(admin, o.orderNo(), variantOf(o.items().get(0)).toString(), null, Map.of()), 409, NOT_PICKABLE);
			// 주문 409 가 칸 검사보다 먼저다(계획 해석 6)
			refused(scan(admin, o.orderNo(), "", 0, Map.of()), 409, NOT_PICKABLE);
			assertThat(logs(o.orderNo())).as(status).isEmpty();
		}
	}

	@Test
	void P3I_8_counted_가_목록_밖이거나_남은_수량을_넘으면_422_counted() throws Exception {
		Placed o = placed("paid", new Line(1000, 2, 0));
		UUID a = variantOf(o.items().get(0));
		String code = a.toString();
		fieldError(scan(admin, o.orderNo(), code, null, Map.of(UUID.randomUUID(), 1)), "counted", RECOUNT);
		fieldError(scan(admin, o.orderNo(), code, null, Map.of(a, 3)), "counted", RECOUNT);
		fieldError(scan(admin, o.orderNo(), code, null, Map.of(a, -1)), "counted", RECOUNT);
		Map<String, Object> nullValue = new LinkedHashMap<>();
		nullValue.put(code, null);
		fieldError(scan(admin, o.orderNo(), code, null, nullValue), "counted", RECOUNT);
		assertThat(scan(admin, o.orderNo(), code, null, Map.of("zz", 1)).statusCode()).isEqualTo(400);
		assertThat(logs(o.orderNo())).isEmpty();
	}

	@Test
	void P3I_8_code_와_quantity_칸_오류는_422_기록_0줄() throws Exception {
		Placed o = placed("paid", new Line(1000, 2, 0));
		String code = variantOf(o.items().get(0)).toString();
		fieldError(scan(admin, o.orderNo(), " ", null, Map.of()), "code", "코드를 넣으세요");
		fieldError(scan(admin, o.orderNo(), null, null, Map.of()), "code", "코드를 넣으세요");
		fieldError(scan(admin, o.orderNo(), "a".repeat(201), null, Map.of()), "code", "200자 이하");
		fieldError(scan(admin, o.orderNo(), "a\0b", null, Map.of()), "code", "쓸 수 없는 문자가 있습니다");
		fieldError(scan(admin, o.orderNo(), code, 1000, Map.of()), "quantity", "1 이상 999 이하");
		HttpResponse<String> half = admin.post(PICK.formatted(o.orderNo()), "{\"code\":\"" + code + "\",\"quantity\":1.5,\"counted\":{}}");
		fieldError(half, "quantity", "정수로 입력하세요");
		// counted 가 없으면 빈 맵이다
		assertThat(counted(ok(admin.post(PICK.formatted(o.orderNo()), "{\"code\":\"" + code + "\"}")))).isEqualTo(Map.of(code, 1));
		assertThat(logs(o.orderNo())).isEmpty();
	}

	@Test
	void P3I_8_없는_주문과_꼴_틀린_번호는_404() throws Exception {
		// 처리기가 없을 때의 404 는 「No static resource …」다 — 처리기의 글자로 가른다
		for (String no : List.of("20261215-P3G3333333", "zz")) {
			refused(admin.get(PICK.formatted(no)), 404, OrderAdminController.NOT_FOUND);
			refused(scan(admin, no, "p3i-p5", null, Map.of()), 404, OrderAdminController.NOT_FOUND);
		}
	}

	// ── P3I-10 권한 ────────────────────────────────────────────────────────────────────

	@Test
	void P3I_10_피킹은_order_update_없으면_403() throws Exception {
		Placed o = placed("paid", new Line(1000, 1, 0));
		String code = variantOf(o.items().get(0)).toString();
		assertThat(f.http().get(PICK.formatted(o.orderNo())).statusCode()).as("익명").isEqualTo(401);
		for (TestHttp denied : List.of(editor, viewer)) {
			assertThat(denied.get(PICK.formatted(o.orderNo())).statusCode()).isEqualTo(403);
			assertThat(scan(denied, o.orderNo(), code, null, Map.of()).statusCode()).isEqualTo(403);
		}
		assertThat(logs(o.orderNo())).isEmpty();
	}
}
