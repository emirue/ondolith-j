package dev.ondolithj.commerce.payment;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import dev.ondolithj.config.ConfigFile;
import dev.ondolithj.shared.Seal;
import fixture.payment.FakeGateway;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 결제 경로(3-D 스펙 2.1·2.2·2.7, P3D-6~15). 가짜 PG(fixture.payment)가 호출 횟수와 받은 인자를 센다 — 바깥 망을 부르지 않는다. 키는 모두 FAKE 가
 * 든 가짜 값이다. 경쟁 시험은 원시 연결의 잠금과 pg_locks 로 차례를 정한다. 결제·주문 행은 트리거가 지우기를 막아 TRUNCATE 로 정리한다.
 * 이 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다(shop 컨텍스트의 스캔이 닿는다).
 */
class PaymentApiTest {

	static final String CHECKOUT = "/api/shop/checkout";

	static final String ORDERS = "/api/shop/orders";

	static final String CART_ITEMS = "/api/shop/cart/items";

	static final String OFF = "지금은 결제를 받지 않습니다";

	static final String ZERO = "결제 금액이 0원인 주문은 받을 수 없습니다";

	/** CheckoutController·PaymentController 의 ORDER_GRANT 와 같은 글자(둘 다 package-private). */
	static final String GRANT = "ondolithj.order_grant";

	static final String CART_KEY = "ondolithj.cart_key";

	static final String ORDER_BODY = "{\"orderer_email\":\"p3d-guest@ondolith.test\",\"orderer_phone\":\"010-0000-0000\","
			+ "\"receiver_name\":\"시험 손님\",\"receiver_phone\":\"010-0000-0000\",\"postcode\":\"01234\","
			+ "\"address1\":\"시험시 시험로 1\"}";

	static final JsonMapper JSON = JsonMapper.builder().build();

	static final AtomicInteger SEQ = new AtomicInteger();

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 질의 수를 세려고 pg_stat_statements 를 올린다(CheckoutApiTest 와 같다)
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		f.startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		f.sql("CREATE EXTENSION pg_stat_statements");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@BeforeEach
	void configured() throws SQLException {
		f.sql("INSERT INTO settings (key, value) VALUES ('site.type', 'shop') ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value");
		FakeGateway.reset();
		FakeGateway.configure(f);
	}

	@AfterEach
	void clear() throws SQLException {
		f.sql("TRUNCATE orders, order_items, order_agreements, payments, terms, carts, products, categories CASCADE");
		f.sql("DELETE FROM settings WHERE key LIKE 'payment.%' OR key LIKE 'shipping.%'");
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	static long count(String sql, Object... params) throws SQLException {
		return Long.parseLong(one(sql, params));
	}

	/** 이름 name 인 공개 상품의 {} 조합(판매 중)을 단가 basePrice·재고 stock 으로. 조합 id. */
	static UUID sellable(String name, int basePrice, int stock) throws SQLException {
		UUID p = ProductsApiTest.product(f, "p3d-" + SEQ.incrementAndGet(), basePrice, true);
		f.sql("UPDATE products SET name = ? WHERE id = ?", name, p);
		f.sql("UPDATE product_variants SET stock = ? WHERE product_id = ?", stock, p);
		return UUID.fromString(one("SELECT id FROM product_variants WHERE product_id = ?", p));
	}

	static String addBody(UUID variant, int quantity) {
		return "{\"variant_id\":\"" + variant + "\",\"quantity\":" + quantity + "}";
	}

	static void add(TestHttp http, UUID variant, int quantity) throws Exception {
		HttpResponse<String> r = http.post(CART_ITEMS, addBody(variant, quantity));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
	}

	static TestHttp guest(UUID variant, int quantity) throws Exception {
		TestHttp http = f.http();
		add(http, variant, quantity);
		return http;
	}

	record Member(UUID id, String email, TestHttp http) {
	}

	static Member member() throws Exception {
		String email = "p3d-m" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = f.user(email);
		return new Member(id, email, f.loginAs(email));
	}

	static HttpResponse<String> order(TestHttp http) throws Exception {
		return http.post(ORDERS, ORDER_BODY);
	}

	static JsonNode created(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
		return JSON.readTree(r.body());
	}

	static UUID id(JsonNode created) {
		return UUID.fromString(created.get("id").asString());
	}

	static void refused(HttpResponse<String> r, int status, String detail) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
		assertThat(JSON.readTree(r.body()).get("detail").asString()).isEqualTo(detail);
	}

	/** 쓴 것의 지문: 주문·품목·결제 수, 조합마다 재고, 장바구니 줄마다 수량. */
	static String state() throws SQLException {
		return one("SELECT (SELECT count(*) FROM orders) || '|' || (SELECT count(*) FROM order_items) || '|' "
				+ "|| (SELECT count(*) FROM payments) || '|' "
				+ "|| coalesce((SELECT string_agg(id || ':' || stock, ',' ORDER BY id) FROM product_variants), '') || '|' "
				+ "|| coalesce((SELECT string_agg(variant_id || ':' || quantity, ',' ORDER BY variant_id) FROM cart_items), '')");
	}

	static String sessionId(TestHttp http) {
		String c = http.cookie("SESSION");
		return c == null ? null : new String(Base64.getDecoder().decode(c), StandardCharsets.UTF_8);
	}

	/** 그 응답이 내준 SESSION 쿠키의 세션 ID(동시에 보낸 다른 요청이 클라이언트 쿠키를 덮을 수 있어 응답에서 직접 읽는다). 없으면 null. */
	static String newSession(HttpResponse<String> r) {
		return r.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith("SESSION=")).findFirst()
			.map(c -> c.substring("SESSION=".length(), c.indexOf(';') < 0 ? c.length() : c.indexOf(';')))
			.filter(v -> !v.isEmpty())
			.map(v -> new String(Base64.getDecoder().decode(v), StandardCharsets.UTF_8))
			.orElse(null);
	}

	/** 세션 ID 로 찾은 spring_session 행의 PRIMARY_ID(행이 없으면 null). */
	static String primaryId(String sessionId) throws SQLException {
		return one("SELECT (SELECT primary_id FROM spring_session WHERE session_id = ?)", sessionId);
	}

	/** 세션 ID 로 찾은 행에 달린 속성 이름들(이름만으로 찾지 않는다 — 새 쿠키의 세션 행에서 본다). */
	static List<String> attributes(String sessionId) throws SQLException {
		List<String> out = new ArrayList<>();
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT a.attribute_name FROM spring_session s JOIN spring_session_attributes a "
						+ "ON a.session_primary_id = s.primary_id WHERE s.session_id = ? ORDER BY a.attribute_name")) {
			s.setString(1, sessionId);
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					out.add(r.getString(1));
				}
			}
		}
		return out;
	}

	@SuppressWarnings("unchecked")
	static Object attribute(String sessionId, String name) {
		Session s = ((SessionRepository<Session>) f.ctx.getBean(SessionRepository.class)).findById(sessionId);
		return s == null ? null : s.getAttribute(name);
	}

	static String settingsState() {
		return f.ctx.getBean(PaymentSettings.class).state().code();
	}

	static long reads(String like) throws SQLException {
		return count("SELECT coalesce(sum(calls), 0) FROM pg_stat_statements WHERE query ILIKE ? AND query NOT ILIKE '%pg_stat_statements%'",
				like);
	}

	/** 사용 안 함·키 없음·열 수 없음(봉인 키를 바꾼 값)을 SQL 로 — 이름 → 문장. */
	static Map<String, Runnable> offStates() {
		Map<String, Runnable> m = new LinkedHashMap<>();
		m.put("disabled", () -> run("DELETE FROM settings WHERE key = 'payment.provider'"));
		m.put("missing", () -> run("DELETE FROM settings WHERE key = 'payment.client_key'"));
		m.put("unreadable", () -> run("UPDATE settings SET value = ? WHERE key = 'payment.secret_key'",
				new Seal(ConfigFile.newSealKey()).seal("payment.secret_key", FakeGateway.SECRET_KEY)));
		return m;
	}

	static void run(String sql, Object... params) {
		try {
			f.sql(sql, params);
		}
		catch (SQLException e) {
			throw new IllegalStateException(e);
		}
	}

	@Test
	void P3D_6_사용_안_함_키_없음_열_수_없음이면_주인_있는_주문서와_주문_생성이_503_이고_쓴_것이_없다() throws Exception {
		UUID v = sellable("시험 상품", 1000, 5);
		TestHttp anon = guest(v, 1);
		Member m = member();
		add(m.http(), v, 1);
		String guestSession = sessionId(anon);
		String before = state();
		for (Map.Entry<String, Runnable> off : offStates().entrySet()) {
			FakeGateway.configure(f);
			off.getValue().run();
			assertThat(settingsState()).isEqualTo(off.getKey());
			for (TestHttp http : List.of(anon, m.http())) {
				refused(http.get(CHECKOUT), 503, OFF);
				refused(order(http), 503, OFF);
			}
			assertThat(state()).as(off.getKey()).isEqualTo(before);
		}
		assertThat(sessionId(anon)).isEqualTo(guestSession);
		assertThat(FakeGateway.CONFIRMS.get() + FakeGateway.LOOKUPS.get()).isZero();
	}

	@Test
	void P3D_6_키_없는_익명의_주문서는_여전히_질의_없는_빈_응답() throws Exception {
		JsonNode empty = JSON.readTree(
				"{\"items\":[],\"subtotal_amount\":0,\"shipping_fee\":0,\"total_amount\":0,\"over_limit\":false,\"terms\":[]}");
		for (String s : List.of("configured", "disabled")) {
			if (s.equals("disabled")) {
				f.sql("DELETE FROM settings WHERE key = 'payment.provider'");
			}
			assertThat(settingsState()).isEqualTo(s);
			long settings = reads("%FROM settings WHERE key IN%");
			long lines = reads("%FROM cart_items ci%");
			TestHttp anon = f.http();
			HttpResponse<String> r = anon.get(CHECKOUT);
			assertThat(r.statusCode()).as(s).isEqualTo(200);
			assertThat(JSON.readTree(r.body())).as(s).isEqualTo(empty);
			assertThat(reads("%FROM settings WHERE key IN%") - settings).as(s).isZero();
			assertThat(reads("%FROM cart_items ci%") - lines).as(s).isZero();
			assertThat(r.headers().allValues("Set-Cookie")).as(s).noneMatch(c -> c.startsWith("SESSION="));
		}
	}

	@Test
	void P3D_6_저장_뒤_다음_요청부터_200_과_201() throws Exception {
		f.sql("DELETE FROM settings WHERE key LIKE 'payment.%'");
		TestHttp anon = guest(sellable("시험 상품", 1000, 5), 1);
		refused(anon.get(CHECKOUT), 503, OFF);
		refused(order(anon), 503, OFF);
		String email = "p3d-a" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, "admin");
		HttpResponse<String> saved = f.loginAs(email).post("/api/admin/shop/payment", JSON.writeValueAsString(
				Map.of("provider", "toss", "client_key", FakeGateway.CLIENT_KEY, "secret_key", FakeGateway.SECRET_KEY)));
		assertThat(saved.statusCode()).as(saved.body()).isEqualTo(204);
		assertThat(anon.get(CHECKOUT).statusCode()).isEqualTo(200);
		created(order(anon));
	}

	/**
	 * PD-12: 비회원 주문의 커밋 뒤 새 세션으로 옮긴다. 새 응답 쿠키의 세션 행(PRIMARY_ID 가 다르다)에 장바구니 키와 grant 가 있고, 옛 ID·옛
	 * PRIMARY_ID 행은 없다. changeSessionId 는 PRIMARY_ID 를 그대로 두므로 이 시험이 그 되돌림(V12)을 결정적으로 잡는다.
	 */
	@Test
	void P3D_15_비회원_201_뒤_새_SESSION_에_장바구니_키와_grant_가_있고_옛_ID_로는_못_읽는다() throws Exception {
		TestHttp anon = guest(sellable("시험 상품", 1000, 5), 1);
		String old = sessionId(anon);
		String oldPrimary = primaryId(old);
		Object key = attribute(old, CART_KEY);
		HttpResponse<String> r = order(anon);
		UUID order = id(created(r));
		String now = newSession(r);
		assertThat(now).isNotNull().isNotEqualTo(old).isEqualTo(sessionId(anon));
		assertThat(attributes(now)).contains(CART_KEY, GRANT);
		assertThat(primaryId(now)).isNotNull().isNotEqualTo(oldPrimary);
		assertThat(attribute(now, CART_KEY)).isNotNull().isEqualTo(key);
		assertThat(attribute(now, GRANT)).isInstanceOf(ArrayList.class).isEqualTo(List.of(order));
		assertThat(attribute(old, CART_KEY)).isNull();
		assertThat(count("SELECT count(*) FROM spring_session WHERE session_id = ? OR primary_id = ?", old, oldPrimary)).isZero();
	}

	/**
	 * 3-C 실측 8(R-26)의 꼴 — 같은 세션으로 주문 생성과 담기를 함께 보낸다. 단언은 회마다 주문 응답 쿠키의 세션 행에 grant·장바구니 키가 있고 옛 ID
	 * 행이 되살아나지 않음(20/20)이다. 함께 보낸 담기의 결과와 담은 줄의 행방, 클라이언트의 마지막 쿠키가 grant 세션인지는 세어 출력만 한다(M-3).
	 */
	@Test
	@Timeout(180)
	void P3D_15_같은_세션으로_주문_생성과_담기를_함께_보내기_20회() throws Exception {
		UUID a = sellable("시험 상품", 1000, 100);
		UUID b = sellable("함께 담는 상품", 1000, 100);
		List<String> failures = new ArrayList<>();
		Map<String, Integer> adds = new TreeMap<>();
		Map<String, Integer> lines = new TreeMap<>();
		int otherCookie = 0;
		for (int i = 1; i <= 20; i++) {
			TestHttp anon = guest(a, 1);
			String old = sessionId(anon);
			Object key = attribute(old, CART_KEY);
			CompletableFuture<HttpResponse<String>> o = anon.postAsync(ORDERS, ORDER_BODY, Duration.ofSeconds(30));
			CompletableFuture<HttpResponse<String>> c = anon.postAsync(CART_ITEMS, addBody(b, 1), Duration.ofSeconds(30));
			HttpResponse<String> or = o.get();
			HttpResponse<String> cr = c.get();
			adds.merge(Integer.toString(cr.statusCode()), 1, Integer::sum);
			if (or.statusCode() != 201) {
				failures.add(i + "회 주문 " + or.statusCode());
				continue;
			}
			UUID order = id(JSON.readTree(or.body()));
			String now = newSession(or);
			if (now == null) {
				failures.add(i + "회 새 쿠키 없음");
				continue;
			}
			List<String> problems = new ArrayList<>();
			List<String> names = attributes(now);
			if (!names.contains(GRANT) || !names.contains(CART_KEY)) {
				problems.add("새 세션 행의 속성 " + names);
			}
			else if (!List.of(order).equals(attribute(now, GRANT)) || !key.equals(attribute(now, CART_KEY))) {
				problems.add("속성 값이 다름");
			}
			if (count("SELECT count(*) FROM spring_session WHERE session_id = ?", old) != 0) {
				problems.add("옛 ID 행이 되살아남");
			}
			if (!problems.isEmpty()) {
				failures.add(i + "회 " + problems);
			}
			String where;
			if (count("SELECT count(*) FROM order_items WHERE order_id = ? AND variant_id = ?", order, b) == 1) {
				where = "주문에 듦";
			}
			else if (count("SELECT count(*) FROM cart_items ci JOIN carts c ON c.id = ci.cart_id WHERE c.guest_key = ? "
					+ "AND ci.variant_id = ?", key, b) == 1) {
				where = "같은 키 장바구니";
			}
			else if (newSession(cr) != null) {
				where = "새 세션의 새 장바구니";
			}
			else {
				where = "없음";
			}
			lines.merge(where, 1, Integer::sum);
			if (!now.equals(sessionId(anon))) {
				otherCookie++;
			}
		}
		System.out.println("P3D_15 20회 — 담기 응답 " + adds + ", 담은 줄 " + lines + ", 마지막 쿠키가 grant 세션이 아님 " + otherCookie
				+ "/20, 실패 " + failures.size() + "/20 " + failures);
		assertThat(failures).isEmpty();
	}

	@Test
	void P3D_15_합계_0원_주문은_422_이고_쓴_것이_없다() throws Exception {
		TestHttp anon = guest(sellable("무료 상품", 0, 5), 1);
		String session = sessionId(anon);
		String before = state();
		HttpResponse<String> r = order(anon);
		refused(r, 422, ZERO);
		assertThat(state()).isEqualTo(before);
		assertThat(newSession(r)).isNull();
		assertThat(sessionId(anon)).isEqualTo(session);
		// 판정은 합계다 — 배송비가 붙으면 상품 합계가 0원이어도 받는다
		f.sql("INSERT INTO settings (key, value) VALUES ('shipping.flat_fee', '3000'), ('shipping.free_threshold', '0')");
		assertThat(created(order(anon)).get("total_amount").asLong()).isEqualTo(3000);
	}

	@Test
	void P3D_15_회원_주문은_세션을_바꾸지_않는다() throws Exception {
		Member m = member();
		add(m.http(), sellable("시험 상품", 1000, 5), 1);
		String session = sessionId(m.http());
		String primary = primaryId(session);
		HttpResponse<String> r = order(m.http());
		created(r);
		assertThat(newSession(r)).isNull();
		assertThat(sessionId(m.http())).isEqualTo(session);
		assertThat(primaryId(session)).isEqualTo(primary);
		assertThat(attributes(session)).doesNotContain(GRANT);
	}

	@Test
	void P3D_15_grant_는_최근_10개다() throws Exception {
		UUID v = sellable("시험 상품", 1000, 100);
		TestHttp anon = f.http();
		List<UUID> orders = new ArrayList<>();
		for (int i = 0; i < 11; i++) {
			add(anon, v, 1);
			orders.add(id(created(order(anon))));
		}
		assertThat(attribute(sessionId(anon), GRANT)).isEqualTo(orders.subList(1, 11));
	}
}
