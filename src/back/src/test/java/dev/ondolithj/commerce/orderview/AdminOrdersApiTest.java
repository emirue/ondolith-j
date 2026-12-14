package dev.ondolithj.commerce.orderview;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import dev.ondolithj.commerce.payment.RefundFixture;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.AopTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 관리 주문 목록 A-504·상세 A-505(3-F 스펙 PF-19·20·23, P3F-14(쪽)·16). 주문은 SQL 행이고 번호는 주문번호 꼴이다(상세가 꼴을 본다).
 * 이 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다 — OrderViewModule·CommerceModule 이 시험 클래스패스까지 스캔한다.
 */
class AdminOrdersApiTest {

	static final String LIST = "/api/admin/shop/orders";

	static final String ALPHABET = "34679ACDEFGHJKMNPQRTUVWXY";

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper JSON = JsonMapper.builder().build();

	static AuthFixture f;

	/** 시드 operator·editor(order.* 없음)·order.update 만(order.view 없음). */
	static TestHttp operator;

	static TestHttp editor;

	static TestHttp updater;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().startShop(false);
		// @AdminPermission 은 admin.access 와 그 권한을 함께 요구한다
		f.sql("INSERT INTO roles (key, name) VALUES ('p3f_updater', '시험')");
		f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
				+ "WHERE r.key = 'p3f_updater' AND p.key IN ('admin.access', 'order.update')");
		operator = login("operator");
		editor = login("editor");
		updater = login("p3f_updater");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	/** 주문 행은 DELETE 트리거가 막는다 — TRUNCATE 는 행 트리거를 부르지 않는다. */
	@AfterEach
	void clear() throws SQLException {
		f.sql("TRUNCATE orders, order_items, payments, products, categories CASCADE");
	}

	static TestHttp login(String role) throws Exception {
		String email = "p3f-ao" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, role);
		return f.loginAs(email);
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	/** 주문번호 꼴의 번호(차례로 다르다). 글자를 넣어 둔다 — 숫자뿐이면 소문자 꼴이 원래 번호와 같다. */
	static String orderNo() {
		StringBuilder no = new StringBuilder("20261213-P3F");
		long n = SEQ.incrementAndGet();
		for (int i = 0; i < 7; i++) {
			no.append(ALPHABET.charAt((int) (n % 25)));
			n /= 25;
		}
		return no.toString();
	}

	/** SQL 비회원 주문(1,000원, 받는 사람 「시험 손님」). 번호를 돌려준다. */
	static String order(String status, OffsetDateTime created) throws SQLException {
		String no = orderNo();
		f.sql("INSERT INTO orders (order_no, status, subtotal_amount, discount_amount, shipping_fee, total_amount, orderer_email, "
				+ "orderer_phone, receiver_name, receiver_phone, postcode, address1, created_at) VALUES (?, ?, 1000, 0, 0, 1000, "
				+ "'p3f-order@ondolith.test', '01000000000', '시험 손님', '01000000000', '01234', '시험시 시험로 1', ?)", no, status, created);
		return no;
	}

	static JsonNode ok(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return JSON.readTree(r.body());
	}

	static List<String> names(JsonNode n) {
		List<String> out = new ArrayList<>();
		n.propertyNames().forEach(out::add);
		return out;
	}

	static List<String> nos(JsonNode list) {
		List<String> out = new ArrayList<>();
		list.get("items").forEach(i -> out.add(i.get("order_no").asString()));
		return out;
	}

	@Test
	void P3F_14_주문_21개면_1쪽_20_다음_참_2쪽에_21번째() throws Exception {
		OffsetDateTime base = OffsetDateTime.now().minusDays(1);
		List<String> made = new ArrayList<>();
		for (int i = 0; i < 21; i++) {
			made.add(order("paid", base.plusMinutes(i)));
		}
		JsonNode first = ok(operator.get(LIST));
		assertThat(names(first)).containsExactlyInAnyOrder("from", "to", "status", "page", "has_next", "items");
		assertThat(first.get("page").asInt()).isEqualTo(1);
		assertThat(first.get("status").isNull()).isTrue();
		assertThat(first.get("has_next").asBoolean()).isTrue();
		// 새것부터 — 가장 오래된 것(made[0])이 둘째 쪽이다
		assertThat(nos(first)).containsExactlyElementsOf(made.subList(1, 21).reversed());
		assertThat(names(first.get("items").get(0))).containsExactlyInAnyOrder("order_no", "status", "created_at", "total_amount",
				"receiver_name", "member", "first_item_name", "item_count", "open_refund");
		JsonNode second = ok(operator.get(LIST + "?page=2"));
		assertThat(second.get("page").asInt()).isEqualTo(2);
		assertThat(second.get("has_next").asBoolean()).isFalse();
		assertThat(nos(second)).containsExactly(made.get(0));
		JsonNode third = ok(operator.get(LIST + "?page=3"));
		assertThat(third.get("has_next").asBoolean()).isFalse();
		assertThat(third.get("items")).isEmpty();
	}

	@Test
	void 상태_필터와_꼴_불량_status_page_는_422() throws Exception {
		OffsetDateTime now = OffsetDateTime.now();
		String paid1 = order("paid", now.minusMinutes(4));
		String paid2 = order("paid", now.minusMinutes(3));
		String preparing = order("preparing", now.minusMinutes(2));
		String failed = order("payment_failed", now.minusMinutes(1));
		JsonNode paid = ok(operator.get(LIST + "?status=paid"));
		assertThat(paid.get("status").asString()).isEqualTo("paid");
		assertThat(nos(paid)).containsExactly(paid2, paid1);
		assertThat(nos(ok(operator.get(LIST + "?status=preparing")))).containsExactly(preparing);
		JsonNode all = ok(operator.get(LIST + "?status="));
		assertThat(all.get("status").isNull()).isTrue();
		assertThat(nos(all)).containsExactly(failed, preparing, paid2, paid1);
		for (String bad : List.of("PAID", "x", "paid%20")) {
			HttpResponse<String> r = operator.get(LIST + "?status=" + bad);
			assertThat(r.statusCode()).as(bad).isEqualTo(422);
			assertThat(JSON.readTree(r.body()).at("/errors/status").asString()).as(bad).isEqualTo("상태가 올바르지 않습니다");
		}
		for (String bad : List.of("0", "a", "-1", "1.5", "01")) {
			HttpResponse<String> r = operator.get(LIST + "?page=" + bad);
			assertThat(r.statusCode()).as(bad).isEqualTo(422);
			assertThat(JSON.readTree(r.body()).at("/errors/page").asString()).as(bad).isEqualTo("1 이상의 정수");
		}
	}

	/** 3-G 최종 검토 I-1: 열린 환불(requested·sent)이 있는 주문을 목록에서 찾는다 — 끝난·거부된 환불은 열린 것이 아니다. */
	@Test
	void I1_open_refund_칸과_refund_open_거르기() throws Exception {
		OffsetDateTime now = OffsetDateTime.now();
		String none = order("delivered", now.minusMinutes(5));
		String requested = refunded(order("delivered", now.minusMinutes(4)), "requested");
		String sent = refunded(order("paid", now.minusMinutes(3)), "sent");
		String done = refunded(order("delivered", now.minusMinutes(2)), "done");
		String rejected = refunded(order("delivered", now.minusMinutes(1)), "rejected");
		JsonNode all = ok(operator.get(LIST));
		List<String> open = new ArrayList<>();
		all.get("items").forEach(i -> open.add(i.get("order_no").asString() + "|" + i.get("open_refund").asBoolean()));
		assertThat(open).containsExactly(rejected + "|false", done + "|false", sent + "|true", requested + "|true", none + "|false");
		assertThat(nos(ok(operator.get(LIST + "?refund=open")))).containsExactly(sent, requested);
		// 다른 거르기와 함께 건다. 빈 값은 거르지 않는다
		assertThat(nos(ok(operator.get(LIST + "?refund=open&status=delivered")))).containsExactly(requested);
		assertThat(nos(ok(operator.get(LIST + "?refund=")))).hasSize(5);
		for (String bad : List.of("OPEN", "x", "closed", "open%20")) {
			HttpResponse<String> r = operator.get(LIST + "?refund=" + bad);
			assertThat(r.statusCode()).as(bad).isEqualTo(422);
			assertThat(JSON.readTree(r.body()).at("/errors/refund").asString()).as(bad).isEqualTo("환불 거르기가 올바르지 않습니다");
		}
	}

	/** 주문에 승인 결제와 환불 행 하나(1,000원 중 100원). 번호를 그대로 돌려준다. */
	static String refunded(String no, String status) throws SQLException {
		UUID order = UUID.fromString(one("SELECT id FROM orders WHERE order_no = ?", no));
		UUID payment = UUID.fromString(one("INSERT INTO payments (order_id, kind, status, pg, payment_key, amount, approved_at) "
				+ "VALUES (?, 'order', 'approved', 'toss', ?, 1000, now()) RETURNING id", order, "tpay-FAKE-" + no));
		RefundFixture.refund(f, order, payment, status, status.equals("done") ? "pg" : null, 100);
		RefundFixture.ledgerHolds(f, order);
		return no;
	}

	@Test
	void A505_는_전체_칸과_결제_행_앞_네_글자와_송장과_carriers() throws Exception {
		UUID member = f.user("p3f-member@ondolith.test");
		UUID product = ProductsApiTest.product(f, "p3f-ao-prod", 1000, true);
		String no = orderNo();
		UUID id = UUID.fromString(one("INSERT INTO orders (order_no, user_id, status, subtotal_amount, discount_amount, shipping_fee, "
				+ "total_amount, orderer_email, orderer_phone, receiver_name, receiver_phone, postcode, address1, address2, delivery_memo) "
				+ "VALUES (?, ?, 'in_transit', 3000, 500, 2500, 5000, 'p3f-member@ondolith.test', '01012345678', '홍길동', "
				+ "'01098765432', '04524', '시험시 시험구 시험로 1', '101동 202호', '문 앞에 두세요') RETURNING id", no, member));
		f.sql("INSERT INTO order_items (order_id, product_id, variant_id, product_name, option_label, unit_price, quantity, "
				+ "discount_amount, created_at) SELECT ?, product_id, id, '시험 상품 가', '색: 빨강', 1000, 2, 500, now() - interval '2 minutes' "
				+ "FROM product_variants WHERE product_id = ?", id, product);
		f.sql("INSERT INTO order_items (order_id, product_id, variant_id, product_name, option_label, unit_price, quantity, "
				+ "discount_amount, created_at) SELECT ?, product_id, id, '시험 상품 나', '', 1000, 1, 0, now() - interval '1 minute' "
				+ "FROM product_variants WHERE product_id = ?", id, product);
		f.sql("INSERT INTO payments (order_id, kind, status, pg, payment_key, amount, secret, raw_response, created_at) VALUES "
				+ "(?, 'order', 'failed', 'toss', 'tpay-FAKE-p3f-0', 5000, 'fake-secret-p3f', '{\"status\":\"ABORTED\"}'::jsonb, "
				+ "now() - interval '3 minutes')", id);
		f.sql("INSERT INTO payments (order_id, kind, status, pg, payment_key, amount, secret, raw_response, approved_at, created_at) "
				+ "VALUES (?, 'order', 'approved', 'toss', 'Xy9-FAKE-p3f-1', 5000, 'fake-secret-p3f', '{\"status\":\"DONE\"}'::jsonb, "
				+ "now(), now() - interval '2 minutes')", id);
		// 교환 송장은 교환 건당 하나(V29 짝 CHECK·shipments_return_key) — 도착한 교환 둘
		UUID item = UUID.fromString(one("SELECT id FROM order_items WHERE order_id = ? ORDER BY created_at LIMIT 1", id));
		UUID variant = UUID.fromString(one("SELECT id FROM product_variants WHERE product_id = ?", product));
		UUID x1 = RefundFixture.exchangeRow(f, id, "settled", item, 1, variant, 0);
		UUID x2 = RefundFixture.exchangeRow(f, id, "settled", item, 1, variant, 0);
		f.sql("INSERT INTO shipments (order_id, kind, carrier, tracking_no, created_at, return_id) VALUES "
				+ "(?, 'initial', 'cj', '1234-5678-9012', now() - interval '3 minutes', NULL), "
				+ "(?, 'exchange', 'zz', 'Z9', now() - interval '2 minutes', ?), (?, 'exchange', 'etc', 'QUICK-1', now() - interval '1 minute', ?)",
				id, id, x1, id, x2);

		JsonNode o = ok(operator.get(LIST + "/" + no));
		assertThat(names(o)).containsExactlyInAnyOrder("order_no", "status", "created_at", "updated_at", "delivered_at", "member",
				"subtotal_amount", "discount_amount", "shipping_fee", "total_amount", "orderer_email", "orderer_phone", "receiver_name",
				"receiver_phone", "postcode", "address1", "address2", "delivery_memo", "items", "payments", "shipments", "carriers", "refunds",
				"returns", "return_fee");
		assertThat(o.get("order_no").asString()).isEqualTo(no);
		assertThat(o.get("status").asString()).isEqualTo("in_transit");
		OffsetDateTime.parse(o.get("created_at").asString());
		OffsetDateTime.parse(o.get("updated_at").asString());
		assertThat(o.get("delivered_at").isNull()).isTrue();
		assertThat(o.get("member").asBoolean()).isTrue();
		assertThat(List.of(o.get("subtotal_amount").asLong(), o.get("discount_amount").asLong(), o.get("shipping_fee").asLong(),
				o.get("total_amount").asLong())).containsExactly(3000L, 500L, 2500L, 5000L);
		// 가리지 않는다(PF-20) — 원값 그대로
		assertThat(List.of(o.get("orderer_email").asString(), o.get("orderer_phone").asString(), o.get("receiver_name").asString(),
				o.get("receiver_phone").asString(), o.get("postcode").asString(), o.get("address1").asString(),
				o.get("address2").asString(), o.get("delivery_memo").asString())).containsExactly("p3f-member@ondolith.test",
						"01012345678", "홍길동", "01098765432", "04524", "시험시 시험구 시험로 1", "101동 202호", "문 앞에 두세요");
		assertThat(o.get("items")).hasSize(2);
		JsonNode line = o.get("items").get(0);
		assertThat(names(line)).containsExactlyInAnyOrder("id", "product_name", "option_label", "unit_price", "quantity", "line_amount",
				"discount_amount", "settled_quantity", "exchanged_left", "exchanged_option_label");
		// 3-H3 SP-10: 같은 품목의 교환 둘을 집계로 읽는다(스칼라 부질의면 500) — 교환 없는 줄은 0·null
		assertThat(List.of(line.get("exchanged_left").asInt(), line.get("exchanged_option_label").asString())).containsExactly(2, "시험 옵션");
		assertThat(o.get("items").get(1).get("exchanged_left").asInt()).isZero();
		assertThat(o.get("items").get(1).get("exchanged_option_label").isNull()).isTrue();
		assertThat(List.of(line.get("product_name").asString(), line.get("option_label").asString())).containsExactly("시험 상품 가",
				"색: 빨강");
		assertThat(List.of(line.get("unit_price").asLong(), line.get("quantity").asLong(), line.get("line_amount").asLong(),
				line.get("discount_amount").asLong())).containsExactly(1000L, 2L, 2000L, 500L);
		assertThat(o.get("items").get(1).get("product_name").asString()).isEqualTo("시험 상품 나");
		// 결제 행: 앞 네 글자만, 원문·secret 없음(PF-20 — 원문은 A-508·A-603 에서)
		assertThat(o.get("payments")).hasSize(2);
		JsonNode p0 = o.get("payments").get(0);
		JsonNode p1 = o.get("payments").get(1);
		assertThat(names(p0)).containsExactlyInAnyOrder("kind", "status", "amount", "key_head", "approved_at", "created_at");
		assertThat(List.of(p0.get("kind").asString(), p0.get("status").asString(), p0.get("key_head").asString()))
			.containsExactly("order", "failed", "tpay");
		assertThat(p0.get("approved_at").isNull()).isTrue();
		assertThat(List.of(p1.get("status").asString(), p1.get("key_head").asString())).containsExactly("approved", "Xy9-");
		assertThat(p1.get("amount").asLong()).isEqualTo(5000L);
		OffsetDateTime.parse(p1.get("approved_at").asString());
		assertThat(o.toString()).doesNotContain("FAKE-p3f").doesNotContain("fake-secret").doesNotContain("ABORTED").doesNotContain("DONE");
		// 송장: 이름·링크는 서버가 만든다. 목록 밖 코드는 코드 글자·링크 없음, etc 는 링크 없음
		JsonNode s = o.get("shipments");
		assertThat(s).hasSize(3);
		assertThat(names(s.get(0))).containsExactlyInAnyOrder("carrier", "carrier_name", "tracking_no", "tracking_url", "shipped_at", "kind",
				"return_id");
		assertThat(List.of(s.get(0).get("kind").asString(), s.get(1).get("kind").asString(), s.get(2).get("kind").asString()))
			.containsExactly("initial", "exchange", "exchange");
		// 교환 송장은 그 교환 행 id 를 싣는다 — 화면이 열린 교환의 송장을 고른다(3-H2a 최종 검토 I-1). 최초 송장은 null
		assertThat(s.get(0).get("return_id").isNull()).isTrue();
		assertThat(List.of(s.get(1).get("return_id").asString(), s.get(2).get("return_id").asString())).containsExactly(x1.toString(),
				x2.toString());
		assertThat(List.of(s.get(0).get("carrier").asString(), s.get(0).get("carrier_name").asString(),
				s.get(0).get("tracking_no").asString(), s.get(0).get("tracking_url").asString())).containsExactly("cj", "CJ대한통운",
						"1234-5678-9012", "https://trace.cjlogistics.com/next/tracking.html?wblNo=1234-5678-9012");
		OffsetDateTime.parse(s.get(0).get("shipped_at").asString());
		assertThat(List.of(s.get(1).get("carrier").asString(), s.get(1).get("carrier_name").asString())).containsExactly("zz", "zz");
		assertThat(s.get(1).get("tracking_url").isNull()).isTrue();
		assertThat(List.of(s.get(2).get("carrier_name").asString(), s.get(2).get("tracking_no").asString())).containsExactly("기타",
				"QUICK-1");
		assertThat(s.get(2).get("tracking_url").isNull()).isTrue();
		// 택배사 선택지는 Carrier 목록 그대로(화면이 목록을 따로 두지 않는다)
		List<String> carriers = new ArrayList<>();
		o.get("carriers").forEach(c -> carriers.add(c.get("code").asString() + "=" + c.get("name").asString()));
		assertThat(carriers).containsExactly("cj=CJ대한통운", "epost=우체국택배", "hanjin=한진택배", "lotte=롯데택배", "logen=로젠택배", "etc=기타")
			.isEqualTo(Arrays.stream(Carrier.values()).map(c -> c.code() + "=" + c.label()).toList());

		// 목록 행: 첫 품목 이름·품목 수·회원 여부
		JsonNode row = ok(operator.get(LIST)).get("items").get(0);
		assertThat(List.of(row.get("order_no").asString(), row.get("first_item_name").asString(), row.get("receiver_name").asString()))
			.containsExactly(no, "시험 상품 가", "홍길동");
		assertThat(row.get("item_count").asLong()).isEqualTo(2L);
		assertThat(row.get("member").asBoolean()).isTrue();
		assertThat(row.get("total_amount").asLong()).isEqualTo(5000L);

		// 꼴 불량(허용 밖 글자·소문자·9자리)·없는 번호는 같은 404
		for (String bad : List.of("20261213-OOOOOOOOOO", no.toLowerCase(), no.substring(0, no.length() - 1), orderNo())) {
			HttpResponse<String> r = operator.get(LIST + "/" + bad);
			assertThat(r.statusCode()).as(bad).isEqualTo(404);
			assertThat(JSON.readTree(r.body()).get("detail").asString()).as(bad).isEqualTo("찾을 수 없습니다");
		}
	}

	@Test
	void P3F_16_order_view_없는_관리자와_editor_는_403_operator_200() throws Exception {
		String no = order("paid", OffsetDateTime.now());
		for (TestHttp denied : List.of(updater, editor)) {
			assertThat(denied.get(LIST).statusCode()).isEqualTo(403);
			assertThat(denied.get(LIST + "/" + no).statusCode()).isEqualTo(403);
		}
		assertThat(f.http().get(LIST).statusCode()).isEqualTo(401);
		ok(operator.get(LIST));
		ok(operator.get(LIST + "/" + no));
	}

	/**
	 * 3-G 해석 6: 관리 환불 행은 손님 칸 열하나 + 시도·마지막 PG 코드·보낸 시각·다시 확인 기한(sent_at + 14일)·새 키 가능 시각(sent 일 때만
	 * 가장 최근 보냄·응답(updated_at) + 1시간 — 최종 검토 I-2, 서버의 냉각과 같은 기준). PG 원문은 싣지 않는다.
	 */
	@Test
	void A505_refunds_에_attempt_pg_code_sent_at_recheck_until_retry_after() throws Exception {
		RefundFixture.Placed p = RefundFixture.placed(f, "delivered", null, false, 0, new RefundFixture.Line(1000, 3, 0));
		UUID requested = RefundFixture.refund(f, p.orderId(), p.paymentId(), "requested", null, 100);
		UUID sent = RefundFixture.refund(f, p.orderId(), p.paymentId(), "sent", null, 200);
		UUID done = RefundFixture.refund(f, p.orderId(), p.paymentId(), "requested", null, 300);
		// 처음 보낸 지 2시간, 마지막으로 다시 보낸 지 30분
		f.sql("UPDATE refunds SET attempt = 2, pg_code = 'FAKE_DECLINE_P3G', sent_at = now() - interval '2 hours', "
				+ "updated_at = now() - interval '30 minutes', pg_response = '{\"m\":\"FAKE-RESP-P3G\"}'::jsonb WHERE id = ?", sent);
		OffsetDateTime touched = OffsetDateTime.parse(one("SELECT to_char(updated_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.US\"Z\"') "
				+ "FROM refunds WHERE id = ?", sent));
		// 끝난 행은 고치지 못한다(refunds_final) — 보낸 시각과 함께 한 번에 닫는다
		f.sql("UPDATE refunds SET status = 'done', done_via = 'pg', done_at = now(), sent_at = now() - interval '3 days' WHERE id = ?", done);
		HttpResponse<String> r = operator.get(LIST + "/" + p.orderNo());
		JsonNode list = ok(r).get("refunds");
		assertThat(list).hasSize(3);
		assertThat(names(list.get(0))).containsExactlyInAnyOrder("id", "kind", "status", "done_via", "requester", "amount", "reason",
				"reject_reason", "created_at", "done_at", "items", "attempt", "pg_code", "sent_at", "recheck_until", "retry_after");
		List<String> ids = new ArrayList<>();
		list.forEach(x -> ids.add(x.get("id").asString()));
		assertThat(ids).containsExactly(requested.toString(), sent.toString(), done.toString());
		JsonNode q = list.get(0);
		assertThat(q.get("attempt").asInt()).isEqualTo(1);
		assertThat(List.of(q.get("pg_code").isNull(), q.get("sent_at").isNull(), q.get("recheck_until").isNull(), q.get("retry_after").isNull()))
			.containsOnly(true);
		JsonNode s = list.get(1);
		OffsetDateTime sentAt = OffsetDateTime.parse(s.get("sent_at").asString());
		assertThat(List.of(s.get("attempt").asInt(), s.get("pg_code").asString())).containsExactly(2, "FAKE_DECLINE_P3G");
		assertThat(OffsetDateTime.parse(s.get("recheck_until").asString()).toInstant()).isEqualTo(sentAt.plusDays(14).toInstant());
		assertThat(OffsetDateTime.parse(s.get("retry_after").asString()).toInstant()).isEqualTo(touched.plusHours(1).toInstant());
		JsonNode d = list.get(2);
		OffsetDateTime doneSent = OffsetDateTime.parse(d.get("sent_at").asString());
		assertThat(OffsetDateTime.parse(d.get("recheck_until").asString()).toInstant()).isEqualTo(doneSent.plusDays(14).toInstant());
		assertThat(d.get("retry_after").isNull()).isTrue();
		assertThat(r.body()).doesNotContain("FAKE-RESP-P3G").doesNotContain("pg_response");
		RefundFixture.ledgerHolds(f, p.orderId());
	}

	/** P3F-15 의 shop 쪽: /api/site 의 order_view 가 참이다(관리자 셸이 「주문」 메뉴를 연다). */
	@Test
	void shop_의_api_site_는_order_view_참() throws Exception {
		JsonNode site = ok(f.http().get("/api/site"));
		assertThat(site.get("type").asString()).isEqualTo("shop");
		assertThat(site.get("order_view").asBoolean(false)).isTrue();
	}

	// ── 기간(3-F 스펙 PF-18, P3F-13·14) ─────────────────────────────────────────────

	static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

	static OffsetDateTime kst(String local) {
		return OffsetDateTime.parse(local + "+09:00");
	}

	/** 메서드 보안 프록시 안의 처리기(시계는 대상 객체의 칸이다). */
	static AdminOrdersController controller() {
		return AopTestUtils.getUltimateTargetObject(f.ctx.getBean(AdminOrdersController.class));
	}

	@Test
	void GAP_34_기본_시계의_zone_은_시스템_시간대() {
		assertThat(controller().clock.getZone()).isEqualTo(ZoneId.systemDefault());
	}

	@Test
	void P3F_13_서울_시계면_하루는_그날_0시부터_다음_날_0시_전까지() throws Exception {
		AdminOrdersController c = controller();
		Clock saved = c.clock;
		c.clock = Clock.fixed(Instant.parse("2026-12-20T03:00:00Z"), SEOUL);
		try {
			order("paid", kst("2026-12-12T23:59:59"));
			String start = order("paid", kst("2026-12-13T00:00:00"));
			String end = order("paid", kst("2026-12-13T23:59:59"));
			order("paid", kst("2026-12-14T00:00:00"));
			JsonNode day = ok(operator.get(LIST + "?from=2026-12-13&to=2026-12-13"));
			assertThat(nos(day)).containsExactly(end, start);
			assertThat(List.of(day.get("from").asString(), day.get("to").asString())).containsExactly("2026-12-13", "2026-12-13");
			// 한쪽만 — 다른 쪽은 열림
			assertThat(nos(ok(operator.get(LIST + "?from=2026-12-14")))).hasSize(1);
			assertThat(nos(ok(operator.get(LIST + "?to=2026-12-12")))).hasSize(1);
			JsonNode open = ok(operator.get(LIST));
			assertThat(List.of(open.get("from").isNull(), open.get("to").isNull())).containsExactly(true, true);
			assertThat(nos(open)).hasSize(4);
		}
		finally {
			c.clock = saved;
		}
	}

	@Test
	void P3F_14_상태와_기간을_함께_걸면_다른_상태와_기간_밖이_빠진다() throws Exception {
		String in = order("paid", kst("2026-12-01T10:00:00"));
		order("preparing", kst("2026-12-01T11:00:00"));
		order("paid", kst("2026-12-03T10:00:00"));
		AdminOrdersController c = controller();
		Clock saved = c.clock;
		c.clock = Clock.fixed(Instant.parse("2026-12-20T03:00:00Z"), SEOUL);
		try {
			JsonNode r = ok(operator.get(LIST + "?status=paid&from=2026-12-01&to=2026-12-02"));
			assertThat(nos(r)).containsExactly(in);
			assertThat(r.get("status").asString()).isEqualTo("paid");
		}
		finally {
			c.clock = saved;
		}
		// 꼴 불량·시작 > 종료는 다른 칸 오류와 함께 422
		HttpResponse<String> bad = operator.get(LIST + "?status=x&from=2026-13-01&to=20261213&page=0");
		assertThat(bad.statusCode()).isEqualTo(422);
		assertThat(names(JSON.readTree(bad.body()).get("errors"))).containsExactlyInAnyOrder("status", "from", "to", "page");
		assertThat(JSON.readTree(bad.body()).at("/errors/from").asString()).isEqualTo("날짜 꼴이 아닙니다");
		HttpResponse<String> reversed = operator.get(LIST + "?from=2026-12-02&to=2026-12-01");
		assertThat(reversed.statusCode()).isEqualTo(422);
		assertThat(JSON.readTree(reversed.body()).at("/errors/from").asString()).isEqualTo("시작일이 종료일보다 늦습니다");
	}

	/** 3-H PH-17·I-3: 수거 확인 대화가 보일 반품 배송비 — A-512 의 지금 값(행이 없으면 deduct 0). 반품이 없으면 returns 는 빈 배열. */
	@Test
	void P3H_13_A505_return_fee_는_A512_지금_값() throws Exception {
		String no = order("delivered", OffsetDateTime.now());
		JsonNode o = ok(operator.get(LIST + "/" + no));
		assertThat(o.get("returns")).isEmpty();
		assertThat(names(o.get("return_fee"))).containsExactlyInAnyOrder("policy", "amount");
		assertThat(List.of(o.at("/return_fee/policy").asString(), o.at("/return_fee/amount").asString())).containsExactly("deduct", "0");
		TestHttp admin = login("admin");
		try {
			HttpResponse<String> saved = admin.post("/api/admin/shop/policy",
					"{\"shipping_flat_fee\":0,\"shipping_free_threshold\":0,\"order_return_fee_policy\":\"separate\","
							+ "\"order_return_fee_amount\":2500}");
			assertThat(saved.statusCode()).as(saved.body()).isEqualTo(204);
			JsonNode again = ok(operator.get(LIST + "/" + no));
			assertThat(List.of(again.at("/return_fee/policy").asString(), again.at("/return_fee/amount").asString()))
				.containsExactly("separate", "2500");
		}
		finally {
			f.sql("DELETE FROM settings WHERE key LIKE 'order.%' OR key LIKE 'shipping.%'");
		}
	}

	/** 차액결제대기 교환 하나를 만들고 주문 updated_at 을 ago 전으로 옮긴 뒤 A-505 교환 행의 unpaid_days(null 이면 null). */
	static Integer unpaid(String ago) throws Exception {
		RefundFixture.DiffPending d = RefundFixture.diffPending(f, null, 2000);
		f.sql("UPDATE orders SET updated_at = now() - ?::interval WHERE id = ?", ago, d.placed().orderId());
		JsonNode r = ok(operator.get(LIST + "/" + d.placed().orderNo())).get("returns").get(0);
		RefundFixture.ledgerHolds(f, d.placed().orderId());
		return r.get("unpaid_days").isNull() ? null : r.get("unpaid_days").asInt();
	}

	/** 3-H2b P3H2-7(PX-20·해석 3): updated_at 부터 지난 날수(내림) — 기한(A-512, 기본 14)을 넘긴 차액결제대기만. 기한 전·다른 상태는 null. */
	@Test
	void P3H2_7_unpaid_days_는_14일_1분_전_14_1분_모자라면_null_설정_3_이면_4일_전_4() throws Exception {
		assertThat(unpaid("14 days 1 minute")).isEqualTo(14);
		assertThat(unpaid("14 days -1 minute")).isNull();
		RefundFixture.DiffPending shipped = RefundFixture.diffPending(f, null, 2000);
		f.sql("UPDATE orders SET status = 'exchange_shipped', updated_at = now() - interval '30 days' WHERE id = ?", shipped.placed().orderId());
		assertThat(ok(operator.get(LIST + "/" + shipped.placed().orderNo())).at("/returns/0/unpaid_days").isNull()).isTrue();
		try {
			f.sql("INSERT INTO settings (key, value) VALUES ('order.exchange_unpaid_days', '3')");
			assertThat(unpaid("4 days")).isEqualTo(4);
			assertThat(unpaid("3 days -1 minute")).isNull();
		}
		finally {
			f.sql("DELETE FROM settings WHERE key = 'order.exchange_unpaid_days'");
		}
	}
}
