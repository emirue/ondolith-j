package dev.ondolithj;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.CommerceModule;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import dev.ondolithj.commerce.payment.RefundFixture;
import dev.ondolithj.commerce.orderview.OrderViewModule;
import dev.ondolithj.shared.SiteMode;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 「cms + 주문 있음」 모드(3-F 스펙 PF-22·2.6, P3F-15). 주문이 남은 DB 를 cms 로 띄우면 A-504·A-505 의 GET 만 남고, 상태를 바꾸는 경로·쇼핑몰
 * 경로·웹훅 수신은 지어낸 경로와 같은 404 다. 기동 로그는 cms 와 같은 INFO 한 줄(order.view 는 A-504 가 써서 그 줄에 없다).
 */
@ExtendWith(OutputCaptureExtension.class)
class CmsOrdersModeTest {

	static final JsonMapper JSON = JsonMapper.builder().build();

	static final Pattern UNUSED = Pattern.compile("어느 API 도 쓰지 않는 권한: ([a-z._]+)");

	static AuthFixture g;

	static String no;

	/** 기동까지의 출력. */
	static String startLog;

	@BeforeAll
	static void start(CapturedOutput out) throws Exception {
		g = new AuthFixture();
		g.pg.start();
		no = TestShop.markOrders(g.pg.getJdbcUrl(), g.pg.getUsername(), g.pg.getPassword());
		g.start(false);
		startLog = out.getAll();
	}

	@AfterAll
	static void stop() {
		g.close();
	}

	static TestHttp login(AuthFixture f, String role) throws Exception {
		String email = "p3f-mode-" + role + "@ondolith.test";
		f.user(email, role);
		return f.loginAs(email);
	}

	static JsonNode ok(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return JSON.readTree(r.body());
	}

	@Test
	void P3F_15_주문_있는_cms_는_CMS_ORDERS_로_뜨고_orderview_만_더하며_기동_로그는_INFO_한_줄() {
		assertThat(g.ctx.getBean(SiteMode.class)).isEqualTo(SiteMode.CMS_ORDERS);
		assertThat(g.ctx.getBeanNamesForType(CommerceModule.class)).isEmpty();
		assertThat(g.ctx.getBeanNamesForType(OrderViewModule.class)).hasSize(1);
		assertThat(startLog).contains("Started");
		assertThat(UNUSED.matcher(startLog).results()).isEmpty();
		assertThat(startLog.lines().filter(l -> l.contains(LauncherTest.SHOP_INFO))).singleElement().asString()
			.endsWith(LauncherTest.SHOP_INFO + "product.manage, product.view, payment.view, order.update, order.cancel, order.refund, order.return").contains("INFO");
	}

	@Test
	void P3F_15_A504_A505_는_order_view_로_200() throws Exception {
		TestHttp operator = login(g, "operator");
		JsonNode list = ok(operator.get("/api/admin/shop/orders"));
		assertThat(list.get("items")).singleElement().satisfies(i -> assertThat(i.get("order_no").asString()).isEqualTo(no));
		JsonNode detail = ok(operator.get("/api/admin/shop/orders/" + no));
		assertThat(detail.get("status").asString()).isEqualTo("confirmed");
	}

	/** 3-G PG-25: 「cms + 주문 있음」에서도 A-505 가 취소·환불 내역을 읽는다(OrderParts 는 orderview 에 있다). */
	@Test
	void CMS_ORDERS_에서도_A505_refunds_가_읽힌다() throws Exception {
		UUID order = UUID.fromString(ProductsApiTest.one(g, "SELECT id FROM orders WHERE order_no = ?", no));
		UUID payment = UUID.fromString(ProductsApiTest.one(g, "INSERT INTO payments (order_id, kind, status, pg, payment_key, amount, approved_at) "
				+ "VALUES (?, 'order', 'approved', 'toss', 'tpay-FAKE-cms-orders', 1000, now()) RETURNING id", order));
		UUID refund = RefundFixture.refund(g, order, payment, "done", "pg", 400);
		// login(g, "operator") 는 다른 시험이 같은 메일로 만든다 — 따로 만든다
		g.user("p3g-cms-orders@ondolith.test", "operator");
		JsonNode refunds = ok(g.loginAs("p3g-cms-orders@ondolith.test").get("/api/admin/shop/orders/" + no)).get("refunds");
		assertThat(refunds).singleElement().satisfies(r -> assertThat(List.of(r.get("id").asString(), r.get("status").asString(),
				r.get("done_via").asString(), r.get("amount").asString())).containsExactly(refund.toString(), "done", "pg", "400"));
		RefundFixture.ledgerHolds(g, order);
	}

	/** 404 하나로는 부재가 증명되지 않는다 — 몸은 경로를 실으므로 각자의 경로를 바꾼 뒤 지어낸 경로의 몸과 견준다(GatingTest P3A1_2 꼴). */
	@Test
	void P3F_15_상태를_바꾸는_경로와_쇼핑몰_경로와_웹훅은_지어낸_경로와_같은_404() throws Exception {
		TestHttp admin = login(g, "admin");
		String madeAdmin = "/api/admin/shop/nope-3f";
		String madeShop = "/api/shop/nope-3f";
		for (List<String> c : List.of(List.of("POST", "/api/admin/shop/orders/" + no + "/transition", madeAdmin),
				List.of("POST", "/api/admin/shop/orders/" + no + "/shipment", madeAdmin), List.of("GET", "/api/admin/shop/policy", madeAdmin),
				List.of("POST", "/api/admin/shop/policy", madeAdmin), List.of("GET", "/api/admin/shop/payments", madeAdmin),
				List.of("GET", "/api/shop/orders", madeShop), List.of("GET", "/api/shop/orders/" + no, madeShop),
				List.of("POST", "/api/shop/orders/guest", madeShop), List.of("POST", "/api/shop/orders/" + no + "/confirm", madeShop),
				List.of("GET", "/api/shop/cart", madeShop),
				List.of("POST", "/api/webhooks/payment/toss", "/api/webhooks/payment/nope-3f"),
				// 3-I P3I-10: 재고·입고·조사·라벨·피킹 — 주문 있는 cms 도 A-504·A-505 의 GET 만 남긴다
				List.of("GET", "/api/admin/shop/stock", madeAdmin), List.of("POST", "/api/admin/shop/stock/receive", madeAdmin),
				List.of("POST", "/api/admin/shop/stock/count", madeAdmin),
				List.of("GET", "/api/admin/shop/products/" + UUID.randomUUID() + "/labels", madeAdmin),
				List.of("GET", "/api/admin/shop/orders/" + no + "/pick", madeAdmin),
				List.of("POST", "/api/admin/shop/orders/" + no + "/pick", madeAdmin))) {
			boolean post = c.get(0).equals("POST");
			HttpResponse<String> real = post ? admin.post(c.get(1), "{}") : admin.get(c.get(1));
			HttpResponse<String> made = post ? admin.post(c.get(2), "{}") : admin.get(c.get(2));
			assertThat(real.statusCode()).as(c.toString()).isEqualTo(404);
			assertThat(made.statusCode()).as(c.toString()).isEqualTo(404);
			// 몸의 instance 는 「/api/…」, detail 은 「api/…」 꼴로 경로를 싣는다
			assertThat(real.body().replace(c.get(1).substring(1), "{p}")).as(c.toString())
				.isEqualTo(made.body().replace(c.get(2).substring(1), "{p}"));
		}
	}

	@Test
	void P3F_15_api_site_는_type_cms_와_order_view_참() throws Exception {
		JsonNode site = ok(g.http().get("/api/site"));
		assertThat(site.get("type").asString()).isEqualTo("cms");
		assertThat(site.get("order_view").asBoolean(false)).isTrue();
	}

	@Test
	void P3F_15_주문_없는_cms_는_order_view_거짓이고_A504_는_404() throws Exception {
		try (AuthFixture cms = new AuthFixture().start(false)) {
			assertThat(cms.ctx.getBean(SiteMode.class)).isEqualTo(SiteMode.CMS);
			JsonNode site = ok(cms.http().get("/api/site"));
			assertThat(site.get("type").asString()).isEqualTo("cms");
			assertThat(site.get("order_view").isBoolean()).isTrue();
			assertThat(site.get("order_view").asBoolean()).isFalse();
			assertThat(login(cms, "admin").get("/api/admin/shop/orders").statusCode()).isEqualTo(404);
			assertThat(cms.ctx.getBeanNamesForType(OrderViewModule.class)).isEmpty();
		}
	}
}
