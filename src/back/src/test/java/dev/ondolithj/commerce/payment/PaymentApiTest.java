package dev.ondolithj.commerce.payment;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.TestShop;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import dev.ondolithj.commerce.payment.PaymentGateway.Outcome;
import dev.ondolithj.commerce.payment.PaymentGateway.PgState;
import dev.ondolithj.config.ConfigFile;
import dev.ondolithj.shared.Seal;
import fixture.payment.FakeGateway;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.regex.Pattern;
import javax.sql.DataSource;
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

	static final String CONFIRM = "/api/shop/payments/confirm";

	static final String DONE = "이미 처리된 주문입니다";

	static final String LATE = "결제 시간이 지났습니다. 장바구니에서 다시 주문해 주세요";

	static final String BUSY = "결제를 확인하고 있습니다";

	static final String OTHER = "다른 결제를 확인하고 있습니다";

	static final String NO_PAYMENT = "확인할 결제가 없습니다. 결제를 다시 진행해 주세요";

	static final String USED_KEY = "이미 쓴 결제 정보입니다. 다시 결제해 주세요";

	static final String MISMATCH = "결제 정보가 주문과 맞지 않습니다";

	static final String DECLINED = "결제가 승인되지 않았습니다. 다른 카드로 다시 시도해 주세요";

	static final String UNKNOWN = "결제 결과를 확인하지 못했습니다. 잠시 뒤 「다시 확인」을 누르세요";

	static final String BAD_KEY = "지금은 결제를 처리할 수 없습니다. 잠시 뒤 다시 시도해 주세요";

	static final String RECORD = "결제는 완료되었으나 처리 중 오류가 발생했습니다. 고객센터로 문의해 주세요";

	static final String SITE = "http://site.ondolith.test";

	static final String ALPHABET = "34679ACDEFGHJKMNPQRTUVWXY";

	static final SecureRandom RANDOM = new SecureRandom();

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

	record Order(UUID id, String no, long total) {
	}

	/** 그 클라이언트로 새 상품 하나를 담고 주문한다(비회원이면 grant 가 생긴다). */
	static Order apiOrder(TestHttp http, int price) throws Exception {
		add(http, sellable("시험 상품", price, 5), 1);
		JsonNode c = created(order(http));
		return new Order(id(c), c.get("order_no").asString(), c.get("total_amount").asLong());
	}

	static String newNo() {
		StringBuilder no = new StringBuilder("20261212-");
		for (int i = 0; i < 10; i++) {
			no.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
		}
		return no.toString();
	}

	/** SQL 로 주문 한 행과 품목 하나(created_at 은 지금 − age — 고칠 수 없는 칸이라 넣을 때 정한다). user 가 null 이면 비회원 주문. */
	static Order sqlOrder(UUID user, int total, String status, String age) throws SQLException {
		UUID v = sellable("시험 상품", total, 5);
		String no = newNo();
		UUID id = UUID.fromString(one("INSERT INTO orders (order_no, user_id, status, subtotal_amount, discount_amount, shipping_fee, "
				+ "total_amount, orderer_email, orderer_phone, receiver_name, receiver_phone, postcode, address1, created_at) VALUES "
				+ "(?, ?, ?, ?, 0, 0, ?, 'p3d-order@ondolith.test', '01000000000', '시험 손님', '01000000000', '01234', '시험시 시험로 1', "
				+ "clock_timestamp() - ?::interval) RETURNING id", no, user, status, total, total, age));
		f.sql("INSERT INTO order_items (order_id, product_id, variant_id, product_name, option_label, unit_price, quantity, "
				+ "discount_amount) SELECT ?, product_id, id, '시험 상품', '', ?, 1, 0 FROM product_variants WHERE id = ?", id, total, v);
		return new Order(id, no, total);
	}

	static Order pendingOrder(UUID user, int total, String age) throws SQLException {
		return sqlOrder(user, total, "payment_pending", age);
	}

	/** SQL 로 그 주문의 pending 주문결제(금액은 주문 합계). */
	static void pendingPayment(Order o, String paymentKey) throws SQLException {
		f.sql("INSERT INTO payments (order_id, kind, status, pg, payment_key, amount) VALUES (?, 'order', 'pending', 'toss', ?, ?)", o.id(),
				paymentKey, (int) o.total());
	}

	static String key() {
		return "tpay-FAKE-" + SEQ.incrementAndGet();
	}

	static HttpResponse<String> prepare(TestHttp http, String orderNo) throws Exception {
		return http.get("/api/shop/orders/" + orderNo + "/payment");
	}

	static String confirmBody(String orderNo, String paymentKey, String amount) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("order_no", orderNo);
		if (paymentKey != null) {
			m.put("payment_key", paymentKey);
		}
		if (amount != null) {
			m.put("amount", amount);
		}
		return JSON.writeValueAsString(m);
	}

	static HttpResponse<String> confirm(TestHttp http, String orderNo, String paymentKey, String amount) throws Exception {
		return http.post(CONFIRM, confirmBody(orderNo, paymentKey, amount));
	}

	static HttpResponse<String> confirm(TestHttp http, Order o, String paymentKey) throws Exception {
		return confirm(http, o.no(), paymentKey, Long.toString(o.total()));
	}

	/** 키 없는 확인(「다시 확인」 — 6.3). */
	static HttpResponse<String> check(TestHttp http, Order o) throws Exception {
		return confirm(http, o.no(), null, null);
	}

	/** 200 이고 몸이 {order_no, status, total_amount} 셋뿐이다. */
	static void result(HttpResponse<String> r, Order o, String status) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		JsonNode n = JSON.readTree(r.body());
		assertThat(n.propertyStream().map(Map.Entry::getKey).toList()).containsExactlyInAnyOrder("order_no", "status", "total_amount");
		assertThat(n.get("order_no").asString()).isEqualTo(o.no());
		assertThat(n.get("status").asString()).isEqualTo(status);
		assertThat(n.get("total_amount").asLong()).isEqualTo(o.total());
	}

	static String orderStatus(Order o) throws SQLException {
		return one("SELECT status FROM orders WHERE id = ?", o.id());
	}

	/** 그 주문의 결제들 「상태:키」(만든 차례). */
	static String payments(Order o) throws SQLException {
		return one("SELECT coalesce(string_agg(status || ':' || payment_key, ',' ORDER BY created_at, id), '') FROM payments WHERE order_id = ?",
				o.id());
	}

	static String stock(UUID order) throws SQLException {
		return one("SELECT string_agg(v.stock::text, ',' ORDER BY v.id) FROM product_variants v JOIN order_items i ON i.variant_id = v.id "
				+ "WHERE i.order_id = ?", order);
	}

	static int calls() {
		return FakeGateway.CONFIRMS.get() + FakeGateway.LOOKUPS.get();
	}

	/** 원시 연결이 문장 하나를 돌리고 커밋하지 않은 채 돌려준다(잠금을 쥔다). */
	static Connection hold(String sql, Object... params) throws SQLException {
		Connection c = f.db();
		c.createStatement().execute("SET lock_timeout = '20s'");
		c.setAutoCommit(false);
		try (PreparedStatement st = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				st.setObject(i + 1, params[i]);
			}
			st.execute();
		}
		return c;
	}

	static Outcome done(Order o, String paymentKey, PgState state) {
		return FakeGateway.done(paymentKey, o.no(), o.total(), state);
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

	// ---- Task 5: 결제 준비(2.1)·승인(2.2) ----

	@Test
	void P3D_6_세_상태에서_준비와_승인도_503_이고_결제_행이_없다() throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		for (Map.Entry<String, Runnable> off : offStates().entrySet()) {
			FakeGateway.configure(f);
			off.getValue().run();
			assertThat(settingsState()).isEqualTo(off.getKey());
			refused(prepare(m.http(), o.no()), 503, OFF);
			refused(confirm(m.http(), o, key()), 503, OFF);
			refused(check(m.http(), o), 503, OFF);
		}
		assertThat(payments(o)).isEmpty();
		assertThat(calls()).isZero();
	}

	@Test
	void P3D_7_회원_비회원_준비는_200_이고_금액은_합계_주소는_site_url() throws Exception {
		f.sql("INSERT INTO settings (key, value) VALUES ('shipping.flat_fee', '3000'), ('shipping.free_threshold', '0')");
		Member m = member();
		TestHttp anon = f.http();
		for (TestHttp http : List.of(m.http(), anon)) {
			Order o = apiOrder(http, 1000);
			HttpResponse<String> r = prepare(http, o.no());
			assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
			JsonNode n = JSON.readTree(r.body());
			assertThat(n.propertyStream().map(Map.Entry::getKey).toList()).containsExactlyInAnyOrder("order_no", "order_name", "amount",
					"client_key", "success_url", "fail_url");
			assertThat(n.get("order_no").asString()).isEqualTo(o.no());
			assertThat(n.get("order_name").asString()).isEqualTo("시험 상품");
			assertThat(n.get("amount").asLong()).isEqualTo(o.total()).isEqualTo(4000);
			assertThat(n.get("client_key").asString()).isEqualTo(FakeGateway.CLIENT_KEY);
			assertThat(n.get("success_url").asString()).isEqualTo(SITE + "/checkout/success");
			assertThat(n.get("fail_url").asString()).isEqualTo(SITE + "/checkout/fail");
			assertThat(r.body()).doesNotContain("_sk_", "p3d-guest@", "p3d-m");
		}
		assertThat(calls()).isZero();
	}

	@Test
	void P3D_7_order_name_은_첫_이름_외_N건이고_100자에서_자른다() throws Exception {
		Member m = member();
		for (String name : List.of("가 상품", "나 상품", "다 상품")) {
			add(m.http(), sellable(name, 1000, 5), 1);
		}
		Order three = new Order(id(created(order(m.http()))), null, 0);
		String no = one("SELECT order_no FROM orders WHERE id = ?", three.id());
		String first = one("SELECT product_name FROM order_items WHERE order_id = ? ORDER BY created_at, id LIMIT 1", three.id());
		assertThat(JSON.readTree(prepare(m.http(), no).body()).get("order_name").asString()).isEqualTo(first + " 외 2건");
		// 200자 이름은 100자에서 자른다(「외 N건」도 잘린다)
		String longName = "가".repeat(150) + "나".repeat(50);
		add(m.http(), sellable(longName, 1000, 5), 1);
		add(m.http(), sellable("둘째", 1000, 5), 1);
		JsonNode two = created(order(m.http()));
		String firstOfTwo = one("SELECT product_name FROM order_items WHERE order_id = ? ORDER BY created_at, id LIMIT 1", id(two));
		String want = (firstOfTwo + " 외 1건").length() > 100 ? (firstOfTwo + " 외 1건").substring(0, 100) : firstOfTwo + " 외 1건";
		assertThat(JSON.readTree(prepare(m.http(), two.get("order_no").asString()).body()).get("order_name").asString()).isEqualTo(want);
		Order big = apiOrderNamed(m.http(), longName);
		assertThat(JSON.readTree(prepare(m.http(), big.no()).body()).get("order_name").asString()).isEqualTo("가".repeat(100));
		// 100번째 UTF-16 글자가 짝의 앞쪽이면 99자에서 자른다(반쪽 글자를 보내지 않는다)
		Order surrogate = apiOrderNamed(m.http(), "가".repeat(99) + "😀" + "나".repeat(10));
		assertThat(JSON.readTree(prepare(m.http(), surrogate.no()).body()).get("order_name").asString()).isEqualTo("가".repeat(99));
	}

	static Order apiOrderNamed(TestHttp http, String name) throws Exception {
		add(http, sellable(name, 1000, 5), 1);
		JsonNode c = created(order(http));
		return new Order(id(c), c.get("order_no").asString(), c.get("total_amount").asLong());
	}

	@Test
	void P3D_7_남의_주문_grant_없는_비회원_주문_없는_번호_꼴_아닌_번호는_같은_404_몸() throws Exception {
		Member a = member();
		Order mine = apiOrder(a.http(), 1000);
		TestHttp g = f.http();
		Order guestOrder = apiOrder(g, 1000);
		TestHttp b = f.http();
		apiOrder(b, 1000);
		Member c = member();
		String made = prepare(f.http(), "20261212-3467934679").body().replace("20261212-3467934679", "{n}");
		assertThat(made).contains("찾을 수 없습니다");
		List<String> bodies = new ArrayList<>();
		for (TestHttp who : List.of(c.http(), b, f.http(), g)) {
			for (Order o : List.of(mine, guestOrder)) {
				if (who == g && o == guestOrder) {
					continue;
				}
				HttpResponse<String> r = prepare(who, o.no());
				assertThat(r.statusCode()).as(r.body()).isEqualTo(404);
				bodies.add(r.body().replace(o.no(), "{n}"));
			}
		}
		for (String bad : List.of("abc", "20261212-346793467", "20261212-34679346790", "20261212-0000000000", "2026121A-3467934679")) {
			HttpResponse<String> r = prepare(c.http(), bad);
			assertThat(r.statusCode()).as(bad).isEqualTo(404);
			bodies.add(r.body().replace(bad, "{n}"));
		}
		assertThat(bodies).allSatisfy(x -> assertThat(x).isEqualTo(made));
		assertThat(calls()).isZero();
	}

	@Test
	@Timeout(60)
	void P3D_7_paid_는_409_창_지남은_409() throws Exception {
		Member m = member();
		refused(prepare(m.http(), sqlOrder(m.id(), 1000, "paid", "0 seconds").no()), 409, DONE);
		refused(prepare(m.http(), sqlOrder(m.id(), 1000, "awaiting_deposit", "0 seconds").no()), 409, DONE);
		refused(prepare(m.http(), sqlOrder(m.id(), 1000, "payment_failed", "11 minutes").no()), 409, DONE);
		Order late = pendingOrder(m.id(), 1000, "10 minutes 1 second");
		// 1분 주기 만료가 먼저 닫지 못하게 그 주문 행을 FOR SHARE 로 쥔다(준비는 잠그지 않는 읽기라 지난다)
		try (Connection c = hold("SELECT 1 FROM orders WHERE id = ? FOR SHARE", late.id())) {
			refused(prepare(m.http(), late.no()), 409, LATE);
			c.rollback();
		}
		assertThat(prepare(m.http(), pendingOrder(m.id(), 1000, "9 minutes 59 seconds").no()).statusCode()).isEqualTo(200);
	}

	@Test
	void P3D_7_pending_결제가_있으면_10분이_지나도_결제를_확인하고_있습니다() throws Exception {
		Member m = member();
		for (String age : List.of("1 minute", "10 minutes 1 second", "30 minutes")) {
			Order o = pendingOrder(m.id(), 1000, age);
			pendingPayment(o, key());
			refused(prepare(m.http(), o.no()), 409, BUSY);
		}
		// failed 결제만 있으면 준비가 열린다
		Order o = pendingOrder(m.id(), 1000, "1 minute");
		f.sql("INSERT INTO payments (order_id, kind, status, pg, payment_key, amount) VALUES (?, 'order', 'failed', 'toss', ?, 1000)",
				o.id(), key());
		assertThat(prepare(m.http(), o.no()).statusCode()).isEqualTo(200);
	}

	@Test
	void P3D_7_응답에_SESSION_쿠키가_없고_질의_수가_상수다() throws Exception {
		Member m = member();
		TestHttp anon = f.http();
		Order guestOrder = apiOrder(anon, 1000);
		long sessions = f.sessions();
		for (TestHttp http : List.of(m.http(), anon)) {
			Order o = http == anon ? guestOrder : apiOrder(http, 1000);
			HttpResponse<String> r = prepare(http, o.no());
			assertThat(r.statusCode()).isEqualTo(200);
			assertThat(r.headers().allValues("Set-Cookie")).noneMatch(c -> c.startsWith("SESSION="));
		}
		// 쿠키 없는 익명은 404 이고 세션을 만들지 않는다
		TestHttp none = f.http();
		HttpResponse<String> r = prepare(none, guestOrder.no());
		assertThat(r.statusCode()).isEqualTo(404);
		assertThat(r.headers().allValues("Set-Cookie")).noneMatch(c -> c.startsWith("SESSION="));
		assertThat(f.sessions()).isEqualTo(sessions);
		// 질의는 설정 하나·주문 하나이고 품목 수와 무관하다
		List<String> like = List.of("%FROM settings WHERE key IN%", "%FROM orders o WHERE o.order_no%");
		Order one = apiOrder(m.http(), 1000);
		for (int i = 0; i < 20; i++) {
			add(m.http(), sellable("여럿 " + i, 1000, 5), 1);
		}
		JsonNode many = created(order(m.http()));
		for (String no : List.of(one.no(), many.get("order_no").asString())) {
			List<Long> before = new ArrayList<>();
			for (String q : like) {
				before.add(reads(q));
			}
			assertThat(prepare(m.http(), no).statusCode()).isEqualTo(200);
			List<Long> delta = new ArrayList<>();
			for (int i = 0; i < like.size(); i++) {
				delta.add(reads(like.get(i)) - before.get(i));
			}
			assertThat(delta).as(no).containsExactly(1L, 1L);
		}
	}

	@Test
	void P3D_8_콜백_금액이_합계_더하기_1_빼기_1_이면_422_이고_호출_0_행_0() throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		for (long amount : List.of(o.total() + 1, o.total() - 1)) {
			refused(confirm(m.http(), o.no(), key(), Long.toString(amount)), 422, MISMATCH);
		}
		assertThat(calls()).isZero();
		assertThat(payments(o)).isEmpty();
		assertThat(orderStatus(o)).isEqualTo("payment_pending");
	}

	@Test
	void P3D_8_금액_글자_1000_0_더하기1000_1e3_은_422() throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		for (String amount : List.of("1000.0", "+1000", "1e3", "01000", " 1000", "1000 ", "-1000", "", "１０００", "12345678901")) {
			HttpResponse<String> r = confirm(m.http(), o.no(), key(), amount);
			assertThat(r.statusCode()).as(amount).isEqualTo(422);
			assertThat(JSON.readTree(r.body()).at("/errors/amount").asString()).as(amount).isEqualTo("금액이 올바르지 않습니다");
		}
		assertThat(calls()).isZero();
		assertThat(payments(o)).isEmpty();
	}

	/** Task 1 실측 6: Jackson 3 은 String 칸에 JSON 숫자 토큰을 글자로 바꿔 받는다 — 1000.0·1e3 은 정규식이 막고, 합계와 같은 정수는 대조를 지난다. */
	@Test
	void P3D_8_JSON_숫자_토큰_1000_0_과_1e3_은_글자로_받아_422_이고_합계와_같은_정수는_대조를_지난다() throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		for (String token : List.of("1000.0", "1e3", "true")) {
			HttpResponse<String> r = m.http().post(CONFIRM, "{\"order_no\":\"" + o.no() + "\",\"payment_key\":\"" + key() + "\",\"amount\":" + token + "}");
			assertThat(r.statusCode()).as(token + " " + r.body()).isEqualTo(422);
			assertThat(JSON.readTree(r.body()).at("/errors/amount").asString()).as(token).isEqualTo("금액이 올바르지 않습니다");
		}
		assertThat(calls()).isZero();
		String k = key();
		result(m.http().post(CONFIRM, "{\"order_no\":\"" + o.no() + "\",\"payment_key\":\"" + k + "\",\"amount\":" + o.total() + "}"), o,
				"paid");
		assertThat(FakeGateway.CONFIRM_ARGS).singleElement().satisfies(a -> assertThat(a.subList(0, 3)).containsExactly(k, o.no(), o.total()));
	}

	@Test
	void P3D_8_키만_금액만_보내면_422_이고_호출_0() throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		HttpResponse<String> keyOnly = confirm(m.http(), o.no(), key(), null);
		assertThat(keyOnly.statusCode()).isEqualTo(422);
		assertThat(JSON.readTree(keyOnly.body()).get("errors").toString()).isEqualTo("{\"amount\":\"필수입니다\"}");
		HttpResponse<String> amountOnly = confirm(m.http(), o.no(), null, "1000");
		assertThat(amountOnly.statusCode()).isEqualTo(422);
		assertThat(JSON.readTree(amountOnly.body()).get("errors").toString()).isEqualTo("{\"payment_key\":\"필수입니다\"}");
		// 키 꼴: 1~200자 [!-~], / ? # % \ 없음
		for (String bad : List.of("", "tpay FAKE", "tpay/FAKE", "tpay?FAKE", "tpay#FAKE", "tpay%2FFAKE", "tpay\\FAKE", "tpay-FAKE-가",
				"tpay-FAKE\t", "x".repeat(201))) {
			HttpResponse<String> r = confirm(m.http(), o.no(), bad, "1000");
			assertThat(r.statusCode()).as(bad).isEqualTo(422);
			assertThat(JSON.readTree(r.body()).at("/errors/payment_key").asString()).as(bad).isEqualTo("결제 정보가 올바르지 않습니다");
		}
		assertThat(calls()).isZero();
		assertThat(payments(o)).isEmpty();
		// 200자는 받는다
		result(confirm(m.http(), o.no(), "x".repeat(200), "1000"), o, "paid");
	}

	@Test
	void P3D_8_본문의_status_total_amount_는_무시() throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		String k = key();
		HttpResponse<String> r = m.http().post(CONFIRM, "{\"order_no\":\"" + o.no() + "\",\"payment_key\":\"" + k + "\",\"amount\":\"1000\","
				+ "\"status\":\"paid\",\"total_amount\":1,\"order_id\":\"" + UUID.randomUUID() + "\"}");
		result(r, o, "paid");
		assertThat(FakeGateway.CONFIRM_ARGS).singleElement().satisfies(a -> assertThat(a.get(2)).isEqualTo(1000L));
		assertThat(one("SELECT amount FROM payments WHERE order_id = ?", o.id())).isEqualTo("1000");
	}

	@Test
	void P3D_9_생성_9분_59초_주문은_호출_1회_10분_1초는_409_호출_0_행_0() throws Exception {
		Member m = member();
		Order inside = pendingOrder(m.id(), 1000, "9 minutes 59 seconds");
		result(confirm(m.http(), inside, key()), inside, "paid");
		assertThat(FakeGateway.CONFIRMS.get()).isEqualTo(1);
		// 1분 주기 만료가 먼저 닫아 payment_failed 여도 같은 409 LATE·호출 0·행 0 이라 잡지 않는다(계획 Task 5 불안정 위험)
		Order late = pendingOrder(m.id(), 1000, "10 minutes 1 second");
		refused(confirm(m.http(), late, key()), 409, LATE);
		assertThat(FakeGateway.CONFIRMS.get()).isEqualTo(1);
		assertThat(payments(late)).isEmpty();
		// 만료된 주문(payment_failed)도 같은 문구·호출 0
		Order expired = sqlOrder(m.id(), 1000, "payment_failed", "11 minutes");
		refused(confirm(m.http(), expired, key()), 409, LATE);
		refused(confirm(m.http(), sqlOrder(m.id(), 1000, "cancelled", "1 minute"), key()), 409, DONE);
		assertThat(calls()).isEqualTo(1);
	}

	@Test
	void P3D_9_발송_단계로_넘어간_주문의_다시_확인은_200_이고_PG_호출_0_회() throws Exception {
		Member m = member();
		for (String status : List.of("preparing", "in_transit", "delivered", "confirmed")) {
			Order o = sqlOrder(m.id(), 1000, status, "1 hour");
			result(check(m.http(), o), o, status);
		}
		assertThat(calls()).isZero();
	}

	@Test
	void P3D_10_DONE_이면_paid_approved_approved_at_secret_원문_가림() throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		String k = "tpay-FAKE-1234567890123456";
		result(confirm(m.http(), o, k), o, "paid");
		String paymentId = one("SELECT id FROM payments WHERE order_id = ?", o.id());
		assertThat(FakeGateway.CONFIRM_ARGS).containsExactly(List.of(k, o.no(), o.total(), paymentId));
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
		assertThat(one("SELECT status || '|' || amount || '|' || (approved_at IS NOT NULL) || '|' || secret || '|' || payment_key FROM payments "
				+ "WHERE order_id = ?", o.id())).isEqualTo("approved|1000|true|fake-secret-0001|" + k);
		JsonNode raw = JSON.readTree(one("SELECT raw_response::text FROM payments WHERE order_id = ?", o.id()));
		assertThat(raw.at("/card/number").asString()).isEqualTo("[가림]");
		assertThat(raw.get("secret").asString()).isEqualTo("[가림]");
		assertThat(raw.get("orderId").asString()).isEqualTo(o.no());
		assertThat(raw.get("paymentKey").asString()).isEqualTo(k);
		assertThat(raw.toString()).doesNotContain("4330000000000000", "fake-secret-0001");
		assertThat(orderStatus(o)).isEqualTo("paid");
	}

	@Test
	void P3D_10_WAITING_FOR_DEPOSIT_이면_awaiting_deposit_결제_pending() throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		FakeGateway.onConfirm = (k, amount) -> done(o, k, PgState.WAITING);
		result(confirm(m.http(), o, key()), o, "awaiting_deposit");
		assertThat(one("SELECT status || '|' || (approved_at IS NULL) || '|' || secret || '|' || (raw_response->>'status') FROM payments "
				+ "WHERE order_id = ?", o.id())).isEqualTo("pending|true|fake-secret-0001|WAITING_FOR_DEPOSIT");
		assertThat(orderStatus(o)).isEqualTo("awaiting_deposit");
		// 다시 보내면 쓰지 않고 같은 결과
		result(confirm(m.http(), o, key()), o, "awaiting_deposit");
		assertThat(FakeGateway.CONFIRMS.get()).isEqualTo(1);
	}

	@Test
	void P3D_10_ABORTED_는_failed_422() throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		String before = stock(o.id());
		FakeGateway.onConfirm = (k, amount) -> done(o, k, PgState.FAILED);
		refused(confirm(m.http(), o, key()), 422, DECLINED);
		assertThat(one("SELECT status || '|' || (raw_response->>'status') || '|' || (secret IS NULL) FROM payments WHERE order_id = ?", o.id()))
			.isEqualTo("failed|ABORTED|true");
		assertThat(orderStatus(o)).isEqualTo("payment_pending");
		assertThat(stock(o.id())).isEqualTo(before);
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
	}

	@Test
	void P3D_10_승인인데_주문번호나_금액이_다르면_502_pending() throws Exception {
		Member m = member();
		Order otherNo = apiOrder(m.http(), 1000);
		FakeGateway.onConfirm = (k, amount) -> FakeGateway.done(k, "20261212-3467934679", amount, PgState.APPROVED);
		refused(confirm(m.http(), otherNo, key()), 502, UNKNOWN);
		Order otherAmount = apiOrder(m.http(), 1000);
		FakeGateway.onConfirm = (k, amount) -> FakeGateway.done(k, otherAmount.no(), amount + 1, PgState.APPROVED);
		refused(confirm(m.http(), otherAmount, key()), 502, UNKNOWN);
		Order waitingOther = apiOrder(m.http(), 1000);
		FakeGateway.onConfirm = (k, amount) -> FakeGateway.done(k, waitingOther.no(), amount - 1, PgState.WAITING);
		refused(confirm(m.http(), waitingOther, key()), 502, UNKNOWN);
		for (Order o : List.of(otherNo, otherAmount, waitingOther)) {
			assertThat(one("SELECT status || '|' || (raw_response IS NOT NULL) || '|' || (approved_at IS NULL) FROM payments WHERE order_id = ?",
					o.id())).isEqualTo("pending|true|true");
			assertThat(orderStatus(o)).isEqualTo("payment_pending");
		}
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
	}

	@Test
	void P3D_10_승인_뒤_같은_요청은_200_같은_결과_호출_늘지_않음() throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		String k = key();
		result(confirm(m.http(), o, k), o, "paid");
		result(confirm(m.http(), o, k), o, "paid");
		result(check(m.http(), o), o, "paid");
		assertThat(calls()).isEqualTo(1);
		assertThat(payments(o)).isEqualTo("approved:" + k);
	}

	@Test
	void P3D_10_Declined_는_조회를_한_번_부르고_NotFound_ABORTED_IN_PROGRESS_면_failed_422_재고_그대로() throws Exception {
		Member m = member();
		FakeGateway.onConfirm = (k, amount) -> new Outcome.Declined("REJECT_CARD_PAYMENT");
		List<Order> orders = new ArrayList<>();
		for (PgState lookup : new PgState[] { null, PgState.FAILED, PgState.PENDING, PgState.CANCELLED }) {
			Order o = apiOrder(m.http(), 1000);
			orders.add(o);
			String before = stock(o.id());
			FakeGateway.onLookup = k -> lookup == null ? new Outcome.NotFound() : done(o, k, lookup);
			int confirms = FakeGateway.CONFIRMS.get();
			int lookups = FakeGateway.LOOKUPS.get();
			String k = key();
			refused(confirm(m.http(), o, k), 422, DECLINED);
			assertThat(FakeGateway.CONFIRMS.get() - confirms).isEqualTo(1);
			assertThat(FakeGateway.LOOKUPS.get() - lookups).isEqualTo(1);
			assertThat(FakeGateway.LOOKUP_KEYS).last().isEqualTo(k);
			assertThat(payments(o)).isEqualTo("failed:" + k);
			assertThat(orderStatus(o)).isEqualTo("payment_pending");
			assertThat(stock(o.id())).isEqualTo(before);
		}
		assertThat(one("SELECT raw_response::text FROM payments WHERE order_id = ?", orders.get(0).id()))
			.isEqualTo("{\"code\": \"REJECT_CARD_PAYMENT\"}");
	}

	@Test
	void P3D_10_Declined_뒤_새_키로_다시_승인하면_paid() throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		FakeGateway.onConfirm = (k, amount) -> new Outcome.Declined("INVALID_STOPPED_CARD");
		String first = key();
		refused(confirm(m.http(), o, first), 422, DECLINED);
		FakeGateway.onConfirm = null;
		String second = key();
		result(confirm(m.http(), o, second), o, "paid");
		assertThat(payments(o)).isEqualTo("failed:" + first + ",approved:" + second);
	}

	@Test
	void P3D_10_Declined_인데_조회가_DONE_이면_paid() throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		FakeGateway.onConfirm = (k, amount) -> new Outcome.Declined("FORBIDDEN_REQUEST");
		FakeGateway.onLookup = k -> done(o, k, PgState.APPROVED);
		result(confirm(m.http(), o, key()), o, "paid");
		assertThat(one("SELECT status FROM payments WHERE order_id = ?", o.id())).isEqualTo("approved");
		assertThat(orderStatus(o)).isEqualTo("paid");
	}

	@Test
	void P3D_10_Declined_인데_조회가_WAITING_이면_awaiting_deposit() throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		FakeGateway.onConfirm = (k, amount) -> new Outcome.Declined("NOT_FOUND_PAYMENT");
		FakeGateway.onLookup = k -> done(o, k, PgState.WAITING);
		result(confirm(m.http(), o, key()), o, "awaiting_deposit");
		assertThat(one("SELECT status FROM payments WHERE order_id = ?", o.id())).isEqualTo("pending");
	}

	@Test
	void P3D_10_Declined_인데_조회가_Unknown_이면_502_pending() throws Exception {
		Member m = member();
		FakeGateway.onConfirm = (k, amount) -> new Outcome.Declined("INVALID_REQUEST");
		for (Outcome lookup : List.of(new Outcome.Unknown("timeout"), new Outcome.BadKey("UNAUTHORIZED_KEY"))) {
			Order o = apiOrder(m.http(), 1000);
			FakeGateway.onLookup = k -> lookup;
			refused(confirm(m.http(), o, key()), 502, UNKNOWN);
			assertThat(one("SELECT status FROM payments WHERE order_id = ?", o.id())).isEqualTo("pending");
			assertThat(orderStatus(o)).isEqualTo("payment_pending");
		}
		// 조회가 다른 결제 키·다른 주문번호의 DONE 이어도 정하지 못한다(같은 키는 3-E M-1 — P3E_11_…)
		Order o = apiOrder(m.http(), 1000);
		FakeGateway.onLookup = k -> FakeGateway.done(k + "-other", "20261212-3467934679", o.total(), PgState.APPROVED);
		refused(confirm(m.http(), o, key()), 502, UNKNOWN);
		assertThat(one("SELECT status FROM payments WHERE order_id = ?", o.id())).isEqualTo("pending");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void P3D_10_BadKey_는_조회_없이_failed_503_ERROR_한_줄(CapturedOutput out) throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		FakeGateway.onConfirm = (k, amount) -> new Outcome.BadKey("INVALID_API_KEY");
		String k = "tpay-FAKE-badkey-0123456789";
		refused(confirm(m.http(), o, k), 503, BAD_KEY);
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
		assertThat(one("SELECT status || '|' || raw_response::text FROM payments WHERE order_id = ?", o.id()))
			.isEqualTo("failed|{\"code\": \"INVALID_API_KEY\"}");
		assertThat(orderStatus(o)).isEqualTo("payment_pending");
		assertThat(out.getAll().lines().filter(l -> l.contains("ERROR") && l.contains("INVALID_API_KEY")).toList()).singleElement()
			.asString().contains(o.id().toString()).doesNotContain(k);
	}

	@Test
	@Timeout(60)
	void P3D_11_주문_행을_쥔_동안_같은_키_승인_둘은_confirm_1회() throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		FakeGateway.onLookup = k -> done(o, k, PgState.APPROVED);
		String k = key();
		List<HttpResponse<String>> rs = race(o, m.http(), confirmBody(o.no(), k, "1000"), confirmBody(o.no(), k, "1000"));
		assertThat(rs).allSatisfy(r -> assertThat(r.statusCode()).as(r.body()).isIn(200, 409));
		assertThat(rs).anySatisfy(r -> assertThat(r.statusCode()).isEqualTo(200));
		assertThat(FakeGateway.CONFIRMS.get()).isEqualTo(1);
		assertThat(payments(o)).isEqualTo("approved:" + k);
		assertThat(orderStatus(o)).isEqualTo("paid");
	}

	@Test
	@Timeout(60)
	void P3D_11_다른_키_승인_둘은_confirm_1회_하나는_409() throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		List<HttpResponse<String>> rs = race(o, m.http(), confirmBody(o.no(), key(), "1000"), confirmBody(o.no(), key(), "1000"));
		assertThat(rs.stream().map(HttpResponse::statusCode).sorted().toList()).as(rs.toString()).containsExactly(200, 409);
		assertThat(rs).anySatisfy(r -> assertThat(r.body()).contains(OTHER));
		assertThat(FakeGateway.CONFIRMS.get()).isEqualTo(1);
		assertThat(one("SELECT count(*) FROM payments WHERE order_id = ?", o.id())).isEqualTo("1");
	}

	/** 원시 연결이 주문 행을 쥔 채 두 요청을 보내고, 둘 다 그 행에서 기다림을 본 뒤 놓는다. */
	static List<HttpResponse<String>> race(Order o, TestHttp http, String first, String second) throws Exception {
		CompletableFuture<HttpResponse<String>> a;
		CompletableFuture<HttpResponse<String>> b;
		try (Connection c = hold("SELECT 1 FROM orders WHERE id = ? FOR NO KEY UPDATE", o.id())) {
			a = http.postAsync(CONFIRM, first, Duration.ofSeconds(30));
			b = http.postAsync(CONFIRM, second, Duration.ofSeconds(30));
			f.awaitLockWaiters(2);
			c.commit();
		}
		return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
	}

	@Test
	void P3D_11_실패한_결제_키를_다시_보내면_409_호출_0() throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		FakeGateway.onConfirm = (k, amount) -> new Outcome.Declined("REJECT_CARD_COMPANY");
		String k = key();
		refused(confirm(m.http(), o, k), 422, DECLINED);
		int before = calls();
		refused(confirm(m.http(), o, k), 409, USED_KEY);
		assertThat(calls()).isEqualTo(before);
		assertThat(payments(o)).isEqualTo("failed:" + k);
		// 다른 주문에 그 키를 보내도 같다(키는 PG 전체에서 하나)
		Order other = apiOrder(m.http(), 1000);
		refused(confirm(m.http(), other, k), 409, USED_KEY);
		assertThat(payments(other)).isEmpty();
	}

	/**
	 * ③ 색인 겹(I-5): 첫 요청의 confirm 을 래치로 붙잡은 동안(선점은 커밋됨) 같은 키 둘째는 조회만, 다른 키 둘째는 409 다. 주문 행 잠금이 없어도(V2a)
	 * 같은 단언이 돈다 — 둘째·셋째는 시한을 두고 기다려, 잠금·색인을 모두 뺀 변이(V2b)에서 confirm 안에 붙잡혀도 시험이 멈추지 않는다.
	 */
	@Test
	@Timeout(60)
	void P3D_11_첫_confirm_을_붙잡은_동안_둘째_요청은_confirm_을_부르지_않는다() throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		String k = key();
		FakeGateway.hold = new CountDownLatch(1);
		CompletableFuture<HttpResponse<String>> first = null;
		List<String> seconds = new ArrayList<>();
		try {
			first = m.http().postAsync(CONFIRM, confirmBody(o.no(), k, "1000"), Duration.ofSeconds(40));
			assertThat(FakeGateway.ENTERED.await(10, TimeUnit.SECONDS)).isTrue();
			for (String second : List.of(k, key())) {
				CompletableFuture<HttpResponse<String>> r = m.http().postAsync(CONFIRM, confirmBody(o.no(), second, "1000"),
						Duration.ofSeconds(40));
				try {
					HttpResponse<String> got = r.get(10, TimeUnit.SECONDS);
					seconds.add(got.statusCode() + " " + JSON.readTree(got.body()).path("detail").asString());
				}
				catch (TimeoutException e) {
					seconds.add("confirm 안에서 붙잡힘");
				}
			}
		}
		finally {
			FakeGateway.hold.countDown();
		}
		result(first.get(30, TimeUnit.SECONDS), o, "paid");
		assertThat(seconds).containsExactly("502 " + UNKNOWN, "409 " + OTHER);
		assertThat(FakeGateway.CONFIRMS.get()).isEqualTo(1);
		assertThat(FakeGateway.LOOKUP_KEYS).containsExactly(k);
		assertThat(payments(o)).isEqualTo("approved:" + k);
	}

	@Test
	void P3D_12_Unknown_뒤_조회가_DONE_이면_paid() throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		FakeGateway.onConfirm = (k, amount) -> new Outcome.Unknown("500 FAILED_INTERNAL_SYSTEM_PROCESSING");
		FakeGateway.onLookup = k -> done(o, k, PgState.APPROVED);
		String k = key();
		result(confirm(m.http(), o, k), o, "paid");
		assertThat(FakeGateway.CONFIRMS.get()).isEqualTo(1);
		assertThat(FakeGateway.LOOKUP_KEYS).containsExactly(k);
		assertThat(payments(o)).isEqualTo("approved:" + k);
	}

	@Test
	void P3D_12_Unknown_뒤_조회가_IN_PROGRESS_NotFound_Unknown_이면_502_pending_준비_409() throws Exception {
		Member m = member();
		FakeGateway.onConfirm = (k, amount) -> new Outcome.Unknown("timeout");
		// 같은 결제 키·다른 주문번호는 3-E M-1 로 failed 다(P3E_11_… 이 본다)
		List<Function<Order, Function<String, Outcome>>> lookups = List.of(o -> k -> done(o, k, PgState.PENDING),
				o -> k -> new Outcome.NotFound(), o -> k -> new Outcome.Unknown("io"), o -> k -> new Outcome.BadKey("UNAUTHORIZED_KEY"),
				o -> k -> done(o, k, PgState.CANCELLED));
		for (Function<Order, Function<String, Outcome>> lookup : lookups) {
			Order o = apiOrder(m.http(), 1000);
			FakeGateway.onLookup = lookup.apply(o);
			String k = key();
			refused(confirm(m.http(), o, k), 502, UNKNOWN);
			assertThat(payments(o)).isEqualTo("pending:" + k);
			assertThat(orderStatus(o)).isEqualTo("payment_pending");
			refused(prepare(m.http(), o.no()), 409, BUSY);
		}
		assertThat(FakeGateway.CONFIRMS.get()).isEqualTo(lookups.size());
		assertThat(FakeGateway.LOOKUPS.get()).isEqualTo(lookups.size());
	}

	/** 결제 행의 「상태|원문 code|원문 칸 수」. */
	static String failedRaw(String paymentKey) throws SQLException {
		return one("SELECT status || '|' || coalesce(raw_response->>'code', '-') || '|' || "
				+ "(SELECT count(*) FROM jsonb_object_keys(raw_response)) FROM payments WHERE payment_key = ?", paymentKey);
	}

	/** 3-E PE-12(M-1): 조회가 같은 결제 키·다른 주문번호를 답하면 failed·원문 {"code":"OTHER_ORDER"}·422 — 거절 뒤 조회와 키 없는 확인 두 갈래. */
	@Test
	void P3E_11_조회가_같은_키_다른_주문번호면_failed_OTHER_ORDER_422_이고_새_키로_다시_승인하면_200() throws Exception {
		Member m = member();
		// 거절 뒤 조회 갈래
		Order a = apiOrder(m.http(), 1000);
		FakeGateway.onConfirm = (k, amount) -> new Outcome.Declined("REJECT_CARD_PAYMENT");
		FakeGateway.onLookup = k -> FakeGateway.done(k, "20261212-3467934679", a.total(), PgState.APPROVED);
		String first = key();
		refused(confirm(m.http(), a, first), 422, DECLINED);
		assertThat(failedRaw(first)).isEqualTo("failed|OTHER_ORDER|1");
		assertThat(orderStatus(a)).isEqualTo("payment_pending");
		FakeGateway.onConfirm = null;
		String second = key();
		result(confirm(m.http(), a, second), a, "paid");
		assertThat(payments(a)).isEqualTo("failed:" + first + ",approved:" + second);

		// 키 없는 확인 갈래: 승인이 결과 불명 → 「다시 확인」의 조회가 같은 키·다른 주문번호
		Order b = apiOrder(m.http(), 1000);
		FakeGateway.onConfirm = (k, amount) -> new Outcome.Unknown("timeout");
		FakeGateway.onLookup = k -> new Outcome.Unknown("io");
		String third = key();
		refused(confirm(m.http(), b, third), 502, UNKNOWN);
		FakeGateway.onLookup = k -> FakeGateway.done(k, "20261212-3467934679", b.total(), PgState.APPROVED);
		refused(check(m.http(), b), 422, DECLINED);
		assertThat(failedRaw(third)).isEqualTo("failed|OTHER_ORDER|1");
		assertThat(orderStatus(b)).isEqualTo("payment_pending");
		FakeGateway.onConfirm = null;
		String fourth = key();
		result(confirm(m.http(), b, fourth), b, "paid");
		assertThat(payments(b)).isEqualTo("failed:" + third + ",approved:" + fourth);
	}

	/** M-1 은 결제 키가 같을 때만이다 — 조회가 다른 키(다른 주문번호)를 답하면 3-D 그대로 결과 불명이다. */
	@Test
	void P3E_11_조회가_다른_키를_답하면_그대로_502_pending() throws Exception {
		Member m = member();
		for (Outcome first : List.of(new Outcome.Declined("REJECT_CARD_PAYMENT"), new Outcome.Unknown("timeout"))) {
			Order o = apiOrder(m.http(), 1000);
			FakeGateway.onConfirm = (k, amount) -> first;
			FakeGateway.onLookup = k -> FakeGateway.done(k + "-other", "20261212-3467934679", o.total(), PgState.APPROVED);
			String k = key();
			refused(confirm(m.http(), o, k), 502, UNKNOWN);
			refused(check(m.http(), o), 502, UNKNOWN);
			assertThat(payments(o)).isEqualTo("pending:" + k);
			assertThat(orderStatus(o)).isEqualTo("payment_pending");
		}
	}

	/**
	 * 3-E PE-13(M-2): 승인 뒤 기록 트랜잭션이 연결을 얻지 못한다(CannotCreateTransactionException — TransactionException). Task 1 실측 5 에서
	 * 지연 제약 트리거의 커밋 실패는 JpaSystemException(DataAccessException)이라 풀 고갈 꼴로 본다. 이 클래스만 풀 둘·연결 시한 250ms 로 띄운다.
	 * 밖의 시험 도우미가 정적 f 를 쓰므로 이 클래스 동안만 f 를 바꿔 둔다.
	 */
	@Nested
	class 기록_연결_실패 {

		static AuthFixture outer;

		@BeforeAll
		static void small() throws Exception {
			outer = f;
			f = new AuthFixture().startShop(false, "--spring.datasource.hikari.maximum-pool-size=2",
					"--spring.datasource.hikari.connection-timeout=250");
		}

		@AfterAll
		static void back() {
			f.close();
			f = outer;
		}

		@Test
		@ExtendWith(OutputCaptureExtension.class)
		void P3E_11_승인_기록이_TransactionException_이면_500_RECORD_이고_pending_과_ERROR_한_줄(CapturedOutput out) throws Exception {
			Member m = member();
			Order o = apiOrder(m.http(), 1000);
			String k = key();
			FakeGateway.hold = new CountDownLatch(1);
			List<Connection> held = new ArrayList<>();
			CompletableFuture<HttpResponse<String>> r;
			try {
				r = m.http().postAsync(CONFIRM, confirmBody(o.no(), k, Long.toString(o.total())), Duration.ofSeconds(60));
				assertThat(FakeGateway.ENTERED.await(30, TimeUnit.SECONDS)).isTrue();
				// 승인이 PG 에 머무는 동안(트랜잭션·연결 밖) 풀을 더 얻지 못할 때까지 쥔다
				DataSource ds = f.ctx.getBean(DataSource.class);
				while (true) {
					try {
						held.add(ds.getConnection());
					}
					catch (SQLException e) {
						break;
					}
				}
				FakeGateway.hold.countDown();
				// ERROR 줄이 찍히면 곧바로 놓는다 — 응답 끝의 세션 저장이 같은 풀을 쓴다
				long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
				while (System.nanoTime() < deadline
						&& out.getAll().lines().noneMatch(l -> l.contains("ERROR") && l.contains(o.id().toString()))) {
					Thread.sleep(5);
				}
			}
			finally {
				FakeGateway.hold.countDown();
				for (Connection c : held) {
					c.close();
				}
			}
			assertThat(held).hasSize(2);
			refused(r.get(30, TimeUnit.SECONDS), 500, RECORD);
			assertThat(payments(o)).isEqualTo("pending:" + k);
			assertThat(orderStatus(o)).isEqualTo("payment_pending");
			assertThat(FakeGateway.CONFIRMS.get()).isEqualTo(1);
			assertThat(out.getAll().lines().filter(l -> l.contains("ERROR") && l.contains(o.id().toString())).toList()).singleElement()
				.asString().contains("SQLState=");
		}
	}

	@Test
	void P3D_12_같은_키로_다시_보내면_confirm_은_그대로이고_조회만_한_번_더() throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		FakeGateway.onConfirm = (k, amount) -> new Outcome.Unknown("timeout");
		String k = key();
		refused(confirm(m.http(), o, k), 502, UNKNOWN);
		refused(confirm(m.http(), o, k), 502, UNKNOWN);
		assertThat(FakeGateway.CONFIRMS.get()).isEqualTo(1);
		assertThat(FakeGateway.LOOKUPS.get()).isEqualTo(2);
		FakeGateway.onLookup = x -> done(o, x, PgState.APPROVED);
		result(confirm(m.http(), o, k), o, "paid");
		assertThat(FakeGateway.CONFIRMS.get()).isEqualTo(1);
		assertThat(FakeGateway.LOOKUP_KEYS).containsExactly(k, k, k);
		assertThat(payments(o)).isEqualTo("approved:" + k);
	}

	@Test
	void P3D_12_다른_키는_409() throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		FakeGateway.onConfirm = (k, amount) -> new Outcome.Unknown("timeout");
		String k = key();
		refused(confirm(m.http(), o, k), 502, UNKNOWN);
		int before = calls();
		refused(confirm(m.http(), o, key()), 409, OTHER);
		assertThat(calls()).isEqualTo(before);
		assertThat(payments(o)).isEqualTo("pending:" + k);
	}

	@Test
	void P3D_12_10분이_지난_뒤_같은_키로_다시_보내면_조회_1회로_paid() throws Exception {
		Member m = member();
		Order o = pendingOrder(m.id(), 1000, "10 minutes 1 second");
		String k = key();
		pendingPayment(o, k);
		FakeGateway.onLookup = x -> done(o, x, PgState.APPROVED);
		result(confirm(m.http(), o, k), o, "paid");
		assertThat(FakeGateway.CONFIRMS.get()).isZero();
		assertThat(FakeGateway.LOOKUP_KEYS).containsExactly(k);
		assertThat(payments(o)).isEqualTo("approved:" + k);
		assertThat(orderStatus(o)).isEqualTo("paid");
	}

	@Test
	void P3D_12_키_없는_확인은_저장된_키로_조회해_paid_이고_10분이_지나도_같다() throws Exception {
		Member m = member();
		for (String age : List.of("1 minute", "10 minutes 1 second")) {
			Order o = pendingOrder(m.id(), 1000, age);
			String k = key();
			pendingPayment(o, k);
			FakeGateway.reset();
			FakeGateway.configure(f);
			FakeGateway.onLookup = x -> done(o, x, PgState.APPROVED);
			result(check(m.http(), o), o, "paid");
			assertThat(FakeGateway.CONFIRMS.get()).as(age).isZero();
			assertThat(FakeGateway.LOOKUP_KEYS).as(age).containsExactly(k);
			assertThat(payments(o)).as(age).isEqualTo("approved:" + k);
		}
	}

	@Test
	void P3D_12_키_없는_확인에_살아_있는_결제가_없으면_409_호출_0() throws Exception {
		Member m = member();
		Order none = pendingOrder(m.id(), 1000, "1 minute");
		refused(check(m.http(), none), 409, NO_PAYMENT);
		Order failedOnly = pendingOrder(m.id(), 1000, "1 minute");
		f.sql("INSERT INTO payments (order_id, kind, status, pg, payment_key, amount) VALUES (?, 'order', 'failed', 'toss', ?, 1000)",
				failedOnly.id(), key());
		refused(check(m.http(), failedOnly), 409, NO_PAYMENT);
		assertThat(calls()).isZero();
		assertThat(payments(none)).isEmpty();
	}

	@Test
	void P3D_12_키_없는_확인은_paid_면_호출_없이_200_이고_남의_주문은_404() throws Exception {
		Member m = member();
		Order o = sqlOrder(m.id(), 1000, "paid", "1 minute");
		result(check(m.http(), o), o, "paid");
		refused(check(member().http(), o), 404, "찾을 수 없습니다");
		refused(check(f.http(), o), 404, "찾을 수 없습니다");
		assertThat(calls()).isZero();
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void P3D_13_기록이_실패하면_500_문구이고_결제는_pending_원문이_남으며_출력에_키_전체_이메일_카드_값이_없다(CapturedOutput out)
			throws Exception {
		String email = "p3d-leak" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email);
		TestHttp http = f.loginAs(email);
		Order o = apiOrder(http, 1000);
		String k = "tpay-FAKE-leak-9876543210";
		f.sql("CREATE FUNCTION p3d_refuse() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'p3d'; END $$");
		HttpResponse<String> r;
		try {
			f.sql("CREATE TRIGGER p3d_refuse BEFORE UPDATE ON payments FOR EACH ROW WHEN (NEW.status = 'approved') "
					+ "EXECUTE FUNCTION p3d_refuse()");
			r = confirm(http, o, k);
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS p3d_refuse ON payments");
			f.sql("DROP FUNCTION IF EXISTS p3d_refuse()");
		}
		refused(r, 500, RECORD);
		assertThat(one("SELECT status || '|' || (raw_response->'card'->>'number') || '|' || (raw_response->>'status') FROM payments "
				+ "WHERE order_id = ?", o.id())).isEqualTo("pending|[가림]|DONE");
		assertThat(orderStatus(o)).isEqualTo("payment_pending");
		for (String leak : List.of(k, email, "4330000000000000", "fake-secret-0001")) {
			assertThat(out.getAll()).as(leak).doesNotContain(leak);
			assertThat(r.body()).as(leak).doesNotContain(leak);
		}
		assertThat(out.getAll().lines().filter(l -> l.contains("ERROR") && l.contains(o.id().toString())).toList()).singleElement()
			.asString().contains("SQLState=P0001");
		// 다시 보내면(키 같음) 조회로 닫는다 — 결과 불명 결제처럼
		FakeGateway.onLookup = x -> done(o, x, PgState.APPROVED);
		result(confirm(http, o, k), o, "paid");
		assertThat(FakeGateway.CONFIRMS.get()).isEqualTo(1);
	}

	@Test
	void P3D_14_비회원_A_의_주문을_B_세션_익명_회원_C_가_준비_승인하면_404_호출_0() throws Exception {
		TestHttp a = f.http();
		Order o = apiOrder(a, 1000);
		TestHttp b = f.http();
		apiOrder(b, 1000);
		Member c = member();
		for (TestHttp who : List.of(b, f.http(), c.http())) {
			refused(prepare(who, o.no()), 404, "찾을 수 없습니다");
			refused(confirm(who, o, key()), 404, "찾을 수 없습니다");
			refused(check(who, o), 404, "찾을 수 없습니다");
		}
		assertThat(calls()).isZero();
		assertThat(payments(o)).isEmpty();
		// 주인(grant)은 된다
		result(confirm(a, o, key()), o, "paid");
	}

	@Test
	void P3D_14_비회원으로_주문한_뒤_같은_세션에서_로그인해도_grant_로_200() throws Exception {
		TestHttp g = f.http();
		Order o = apiOrder(g, 1000);
		String email = "p3d-later" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email);
		assertThat(g.post("/api/auth/login", AuthFixture.loginBody(email, AuthFixture.PASSWORD)).statusCode()).isEqualTo(204);
		assertThat(prepare(g, o.no()).statusCode()).isEqualTo(200);
		result(confirm(g, o, key()), o, "paid");
	}

	@Test
	void P3D_14_CSRF_없는_승인은_403() throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		assertThat(m.http().postRaw(CONFIRM, confirmBody(o.no(), key(), "1000")).statusCode()).isEqualTo(403);
		assertThat(calls()).isZero();
		assertThat(payments(o)).isEmpty();
	}

	@Test
	void P3D_14_주문_생성의_grant_로_준비가_200() throws Exception {
		TestHttp g = f.http();
		add(g, sellable("시험 상품", 1000, 5), 1);
		HttpResponse<String> made = order(g);
		JsonNode c = created(made);
		String now = newSession(made);
		assertThat(attribute(now, GRANT)).isEqualTo(List.of(id(c)));
		HttpResponse<String> r = prepare(g, c.get("order_no").asString());
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
	}

	/** PD-22: 같은 주문의 셋째 승인은 429·Retry-After 이고 행이 없다. 다른 주문은 따로, 404 는 세지 않고, 키 없는 확인도 센다. */
	@Test
	void P3D_18_한도_2_면_같은_주문의_셋째_승인은_429_행_없음_다른_주문은_따로_404_는_세지_않음() throws Exception {
		try (AuthFixture g = new AuthFixture()) {
			g.pg.start();
			TestShop.mark(g.pg.getJdbcUrl(), g.pg.getUsername(), g.pg.getPassword());
			g.startWith(false, "--ondolithj.rate-limit.payment-order=2");
			FakeGateway.configure(g);
			long window = System.currentTimeMillis() / 60_000;
			try {
				limited(g);
			}
			catch (AssertionError e) {
				// 분 창(고정)이 바뀐 실패만 새 주문으로 한 번 다시 돈다(RateLimitTest.withinOneWindow 꼴)
				if (System.currentTimeMillis() / 60_000 == window) {
					throw e;
				}
				limited(g);
			}
		}
	}

	static void limited(AuthFixture g) throws Exception {
		AuthFixture saved = f;
		f = g;
		try {
			FakeGateway.reset();
			FakeGateway.onConfirm = (k, amount) -> new Outcome.Declined("REJECT_CARD_PAYMENT");
			Member m = member();
			Order o = pendingOrder(m.id(), 1000, "1 minute");
			refused(confirm(m.http(), o, key()), 422, DECLINED);
			refused(confirm(m.http(), o, key()), 422, DECLINED);
			HttpResponse<String> third = confirm(m.http(), o, key());
			assertThat(third.statusCode()).as(third.body()).isEqualTo(429);
			assertThat(third.headers().firstValue("Retry-After")).hasValueSatisfying(v -> assertThat(Long.parseLong(v)).isBetween(1L, 60L));
			assertThat(check(m.http(), o).statusCode()).isEqualTo(429);
			assertThat(one("SELECT count(*) FROM payments WHERE order_id = ?", o.id())).isEqualTo("2");
			assertThat(FakeGateway.CONFIRMS.get()).isEqualTo(2);
			// 다른 주문은 따로 센다
			Order other = pendingOrder(m.id(), 1000, "1 minute");
			refused(confirm(m.http(), other, key()), 422, DECLINED);
			// 남의 주문(404)은 세지 않는다 — 주인은 두 번 그대로 쓴다
			Member owner = member();
			Order theirs = pendingOrder(owner.id(), 1000, "1 minute");
			for (int i = 0; i < 3; i++) {
				refused(confirm(m.http(), theirs, key()), 404, "찾을 수 없습니다");
			}
			refused(confirm(owner.http(), theirs, key()), 422, DECLINED);
			refused(confirm(owner.http(), theirs, key()), 422, DECLINED);
			// 키 없는 확인도 센다(살아 있는 결제가 없어 409 여도)
			Order quiet = pendingOrder(m.id(), 1000, "1 minute");
			refused(check(m.http(), quiet), 409, NO_PAYMENT);
			refused(check(m.http(), quiet), 409, NO_PAYMENT);
			assertThat(check(m.http(), quiet).statusCode()).isEqualTo(429);
		}
		finally {
			f = saved;
		}
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void P3D_19_고유한_가짜_시크릿이_출력_응답_작업_로그_openapi_에_0회(CapturedOutput out) throws Exception {
		byte[] b = new byte[8];
		RANDOM.nextBytes(b);
		String secret = "test_sk_FAKE" + HexFormat.of().formatHex(b);
		List<String> bodies = new ArrayList<>();
		String email = "p3d-sec" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, "admin");
		TestHttp admin = f.loginAs(email);
		HttpResponse<String> saved = admin.post("/api/admin/shop/payment",
				JSON.writeValueAsString(Map.of("provider", "toss", "client_key", FakeGateway.CLIENT_KEY, "secret_key", secret)));
		assertThat(saved.statusCode()).isEqualTo(204);
		bodies.add(saved.body());
		bodies.add(admin.get("/api/admin/shop/payment").body());
		bodies.add(admin.post("/api/admin/shop/payment/verify", "").body());
		Member m = member();
		Order paid = apiOrder(m.http(), 1000);
		bodies.add(prepare(m.http(), paid.no()).body());
		bodies.add(confirm(m.http(), paid, key()).body());
		FakeGateway.onConfirm = (k, amount) -> new Outcome.Unknown("timeout");
		Order unknown = apiOrder(m.http(), 1000);
		bodies.add(confirm(m.http(), unknown, key()).body());
		FakeGateway.onConfirm = null;
		Order broken = apiOrder(m.http(), 1000);
		f.sql("CREATE FUNCTION p3d_refuse19() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'p3d'; END $$");
		try {
			f.sql("CREATE TRIGGER p3d_refuse19 BEFORE UPDATE ON payments FOR EACH ROW WHEN (NEW.status = 'approved') "
					+ "EXECUTE FUNCTION p3d_refuse19()");
			bodies.add(confirm(m.http(), broken, key()).body());
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS p3d_refuse19 ON payments");
			f.sql("DROP FUNCTION IF EXISTS p3d_refuse19()");
		}
		// 저장한 시크릿으로 어댑터를 만들었다(그 시크릿이 이 경로들을 지났다)
		assertThat(FakeGateway.SECRETS).contains(secret);
		assertThat(bodies).hasSize(7).allSatisfy(x -> assertThat(x).doesNotContain(secret));
		assertThat(out.getAll()).doesNotContain(secret);
		assertThat(one("SELECT coalesce(string_agg(coalesce(summary, ''), ' '), '') FROM operation_logs")).doesNotContain(secret);
		assertThat(one("SELECT coalesce(string_agg(coalesce(raw_response::text, '') || coalesce(secret, ''), ' '), '') FROM payments"))
			.doesNotContain(secret);
		String openapi = Files.readString(Path.of("../front/openapi.json"));
		assertThat(openapi).doesNotContain(secret);
		assertThat(Pattern.compile("_(ck|sk)_[0-9A-Za-z]{8,}").matcher(openapi).find()).isFalse();
	}

	@Test
	void paid_주문에_다른_키로_승인하면_호출_없이_200_paid() throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		String k = key();
		result(confirm(m.http(), o, k), o, "paid");
		result(confirm(m.http(), o, key()), o, "paid");
		assertThat(calls()).isEqualTo(1);
		assertThat(payments(o)).isEqualTo("approved:" + k);
	}

	/** Review Focus 2: 결제창 거절 뒤 실패 화면의 「다시 결제하기」 — failed 결제만 있는 주문의 준비는 200 이고 새 키로 승인된다. */
	@Test
	void failed_결제만_있으면_준비는_200_이고_새_키로_승인된다() throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		FakeGateway.onConfirm = (k, amount) -> new Outcome.Declined("REJECT_CARD_PAYMENT");
		String first = key();
		refused(confirm(m.http(), o, first), 422, DECLINED);
		assertThat(prepare(m.http(), o.no()).statusCode()).isEqualTo(200);
		FakeGateway.onConfirm = null;
		String second = key();
		result(confirm(m.http(), o, second), o, "paid");
		assertThat(payments(o)).isEqualTo("failed:" + first + ",approved:" + second);
	}

	@Test
	void 합계_20억_주문의_승인은_금액_글자_열_자리를_받는다() throws Exception {
		Member m = member();
		Order o = pendingOrder(m.id(), 2_000_000_000, "1 minute");
		String k = key();
		result(confirm(m.http(), o.no(), k, "2000000000"), o, "paid");
		assertThat(FakeGateway.CONFIRM_ARGS).singleElement().satisfies(a -> assertThat(a.get(2)).isEqualTo(2_000_000_000L));
		assertThat(one("SELECT amount FROM payments WHERE order_id = ?", o.id())).isEqualTo("2000000000");
	}

	@Test
	void 결제_키에_등호_밑줄_하이픈이_있어도_지난다() throws Exception {
		Member m = member();
		Order o = apiOrder(m.http(), 1000);
		String k = "tpay-FAKE_a=b-c==";
		result(confirm(m.http(), o, k), o, "paid");
		assertThat(FakeGateway.CONFIRM_ARGS).singleElement().satisfies(a -> assertThat(a.get(0)).isEqualTo(k));
	}
}
