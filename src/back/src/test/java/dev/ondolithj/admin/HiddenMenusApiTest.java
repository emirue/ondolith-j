package dev.ondolithj.admin;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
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

/** 관리자 메뉴 숨김(FR-720, 6-A): A-201 저장의 hidden_menus 와 GET /api/site 의 hidden_menus·menu_choices. cms 와 shop 두 컨텍스트. */
class HiddenMenusApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static final List<String> CORE = List.of("seo", "mail", "oplog", "system", "backup", "storage", "social", "users", "user-fields", "pages", "boards", "posts",
			"comments", "attachments", "menus", "themes");

	static final List<String> COMMERCE = List.of("shop/orders", "shop/payments", "shop/webhooks", "shop/policy",
			"shop/products", "shop/stock", "shop/categories");

	static AuthFixture cms;

	static AuthFixture shop;

	@BeforeAll
	static void start() throws Exception {
		cms = new AuthFixture().start(false);
		cms.sql("INSERT INTO settings (key, value) VALUES ('site.type', 'cms')");
		shop = new AuthFixture().startShop(false);
	}

	@AfterAll
	static void stop() {
		try {
			cms.close();
		}
		finally {
			shop.close();
		}
	}

	@AfterEach
	void clear() throws SQLException {
		cms.sql("DELETE FROM settings WHERE key = 'admin.hidden_menus'");
		shop.sql("DELETE FROM settings WHERE key = 'admin.hidden_menus'");
	}

	record Login(UUID id, TestHttp http) {
	}

	static Login operator(AuthFixture f) throws Exception {
		String email = "hidden" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = f.user(email, "operator");
		return new Login(id, f.loginAs(email));
	}

	static HttpResponse<String> save(TestHttp http, Object hidden) throws Exception {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("name", "숨김 시험");
		m.put("hidden_menus", hidden);
		return http.post("/api/admin/settings", json.writeValueAsString(m));
	}

	static JsonNode site(AuthFixture f) throws Exception {
		return json.readTree(f.http().get("/api/site").body());
	}

	static List<String> strings(JsonNode array) {
		List<String> out = new ArrayList<>();
		array.forEach(n -> out.add(n.asString()));
		return out;
	}

	static String stored(AuthFixture f) throws SQLException {
		try (Connection c = f.db();
				ResultSet r = c.createStatement().executeQuery("SELECT value FROM settings WHERE key = 'admin.hidden_menus'")) {
			return r.next() ? r.getString(1) : null;
		}
	}

	/** 그 계정의 숨김 기록(이름 등 다른 칸의 기록은 빼고 본다). */
	static List<String> summaries(AuthFixture f, UUID actor) throws SQLException {
		List<String> out = new ArrayList<>();
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement("SELECT summary FROM operation_logs "
				+ "WHERE action = 'settings.update' AND actor_user_id = ? AND summary LIKE 'admin.hidden_menus%' ORDER BY created_at, id")) {
			s.setObject(1, actor);
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					out.add(r.getString(1));
				}
			}
		}
		return out;
	}

	@Test
	void 고른_메뉴를_저장하면_사이트_응답에_실리고_작업_로그에_이전과_새_값이_남는다() throws Exception {
		Login op = operator(cms);
		assertThat(save(op.http(), List.of("users", "mail", "users")).statusCode()).isEqualTo(204);
		// 고를 수 있는 차례(코어 표)로 저장한다 — 겹친 키는 하나다
		assertThat(stored(cms)).isEqualTo("mail,users");
		assertThat(strings(site(cms).get("hidden_menus"))).containsExactly("mail", "users");
		assertThat(save(op.http(), List.of("users")).statusCode()).isEqualTo(204);
		// 같은 값을 다시 저장하면 행이 늘지 않는다
		assertThat(save(op.http(), List.of("users")).statusCode()).isEqualTo(204);
		assertThat(save(op.http(), List.of()).statusCode()).isEqualTo(204);
		assertThat(summaries(cms, op.id())).containsExactly("admin.hidden_menus: (없음) → mail,users",
				"admin.hidden_menus: mail,users → users", "admin.hidden_menus: users → (없음)");
		assertThat(strings(site(cms).get("hidden_menus"))).isEmpty();
	}

	@Test
	void 보내지_않으면_그대로다() throws Exception {
		cms.sql("INSERT INTO settings (key, value) VALUES ('admin.hidden_menus', 'mail')");
		Login op = operator(cms);
		assertThat(op.http().post("/api/admin/settings", json.writeValueAsString(Map.of("name", "숨김 시험"))).statusCode())
			.isEqualTo(204);
		assertThat(stored(cms)).isEqualTo("mail");
	}

	@Test
	void 고정_화면과_모르는_키와_cms_의_커머스_키는_422_이고_저장하지_않는다() throws Exception {
		Login op = operator(cms);
		for (String key : List.of("settings", "roles", "shop/terms", "shop/payment", "dashboard", "nope", "shop/products",
				"shop/orders")) {
			HttpResponse<String> r = save(op.http(), List.of("mail", key));
			assertThat(r.statusCode()).as(key).isEqualTo(422);
			assertThat(json.readTree(r.body()).get("errors").get("hidden_menus").asString()).isEqualTo("고를 수 없는 메뉴가 있습니다");
		}
		HttpResponse<String> nul = save(op.http(), Arrays.asList("mail", null));
		assertThat(nul.statusCode()).isEqualTo(422);
		assertThat(stored(cms)).isNull();
		assertThat(summaries(cms, op.id())).isEmpty();
	}

	@Test
	void cms_로_저장해도_숨긴_커머스_항목은_남고_cms_응답에는_싣지_않는다() throws Exception {
		cms.sql("INSERT INTO settings (key, value) VALUES ('admin.hidden_menus', 'shop/products,mail,shop/orders')");
		assertThat(strings(site(cms).get("hidden_menus"))).containsExactly("mail");
		Login op = operator(cms);
		assertThat(save(op.http(), List.of("users")).statusCode()).isEqualTo(204);
		assertThat(stored(cms)).isEqualTo("users,shop/orders,shop/products");
		assertThat(strings(site(cms).get("hidden_menus"))).containsExactly("users");
		assertThat(summaries(cms, op.id())).contains("admin.hidden_menus: shop/products,mail,shop/orders → users,shop/orders,shop/products");
	}

	@Test
	void 저장값에_고정_키나_모르는_키가_있어도_응답에_싣지_않는다() throws Exception {
		cms.sql("INSERT INTO settings (key, value) VALUES ('admin.hidden_menus', 'settings,roles,,nope,themes,shop/terms')");
		assertThat(strings(site(cms).get("hidden_menus"))).containsExactly("themes");
	}

	@Test
	void 고를_수_있는_메뉴는_cms_면_코어만_shop_이면_커머스도다() throws Exception {
		assertThat(strings(site(cms).get("menu_choices"))).containsExactlyElementsOf(CORE);
		List<String> all = new ArrayList<>(CORE);
		all.addAll(COMMERCE);
		assertThat(strings(site(shop).get("menu_choices"))).containsExactlyElementsOf(all);
	}

	@Test
	void shop_에서는_커머스_항목을_숨기고_약관과_결제_설정은_422() throws Exception {
		Login op = operator(shop);
		assertThat(save(op.http(), List.of("shop/products", "mail", "shop/orders")).statusCode()).isEqualTo(204);
		assertThat(strings(site(shop).get("hidden_menus"))).containsExactly("mail", "shop/orders", "shop/products");
		for (String key : List.of("shop/terms", "shop/payment")) {
			assertThat(save(op.http(), List.of(key)).statusCode()).as(key).isEqualTo(422);
		}
		assertThat(stored(shop)).isEqualTo("mail,shop/orders,shop/products");
	}
}
