package dev.ondolithj.commerce.order;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.TestShop;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import dev.ondolithj.commerce.payment.RefundFixture;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.test.util.AopTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 손님 주문 — 내 주문 P-501·주문 상세 P-502·비회원 조회 P-504·구매확정 P-510(3-F 스펙 PF-2~8·15·24, 2.2·2.7, P3F-2~5·8·10·17). 주문은 SQL
 * 행이고 비회원 grant 는 비회원 조회 성공으로 얻는다. 처리기의 제한기 둘은 시험마다 새 인스턴스로 바꾼다 — 한 시험의 셈·키 상한이 뒤 시험으로 새지
 * 않게(스펙 7.4). 이 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다.
 */
class OrdersApiTest {

	static final String ORDERS = "/api/shop/orders";

	static final String GUEST = ORDERS + "/guest";

	static final String A505 = "/api/admin/shop/orders/";

	static final String NOT_FOUND = "찾을 수 없습니다";

	static final String LOOKUP_FAILED = "주문 정보를 찾을 수 없습니다. 주문번호와 연락처를 확인해 주세요";

	static final String ALREADY = "이미 구매확정된 주문입니다";

	static final String NOT_DELIVERED = "배송이 완료된 주문만 확정할 수 있습니다";

	/** CheckoutController.ORDER_GRANT 와 같은 글자. */
	static final String GRANT = "ondolithj.order_grant";

	static final String PHONE = "01012345678";

	static final String EMAIL = "p3f-guest@ondolith.test";

	static final String ALPHABET = "34679ACDEFGHJKMNPQRTUVWXY";

	/** 꼴은 맞고 없는 번호(order 가 만들지 않는 글자). */
	static final String GHOST = "20261213-P3FYYYYYYY";

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper JSON = JsonMapper.builder().build();

	static AuthFixture f;

	static OrdersController controller;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 질의 수를 세려고 pg_stat_statements 를 올린다(OrderApiTest 와 같다)
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		f.startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		f.sql("CREATE EXTENSION pg_stat_statements");
		controller = AopTestUtils.getUltimateTargetObject(f.ctx.getBean(OrdersController.class));
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@BeforeEach
	void limiters() {
		fresh(controller);
	}

	@AfterEach
	void clear() throws SQLException {
		f.sql("TRUNCATE orders, products CASCADE");
		f.sql("DELETE FROM settings WHERE key LIKE 'order.return_%'");
	}

	/** 처리기와 같은 창·키 상한의 새 인스턴스. 한도 값은 설정(AuthFixture 는 100000)에서 온다. */
	static void fresh(OrdersController c) {
		c.lookupIp = new RateLimiter(Clock.systemUTC(), Duration.ofMinutes(1), 10_000);
		c.lookupOrder = new RateLimiter(Clock.systemUTC(), Duration.ofHours(1), 10_000);
	}

	record Row(UUID id, String no) {
	}

	record Member(UUID id, String email, TestHttp http) {
	}

	static Member member() throws Exception {
		String email = "p3f-o" + SEQ.incrementAndGet() + "@ondolith.test";
		return new Member(f.user(email), email, f.loginAs(email));
	}

	static TestHttp operator() throws Exception {
		String email = "p3f-op" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, "operator");
		return f.loginAs(email);
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	/** 글자가 든 주문번호 꼴의 SQL 주문(user 가 null 이면 비회원, 연락처 PHONE·EMAIL), minutesAgo 분 전에 만든 행. */
	static Row order(UUID user, String status, int minutesAgo) throws SQLException {
		StringBuilder no = new StringBuilder("20261213-P3F");
		long n = SEQ.incrementAndGet();
		for (int i = 0; i < 7; i++) {
			no.append(ALPHABET.charAt((int) (n % 25)));
			n /= 25;
		}
		UUID id = UUID.fromString(one("INSERT INTO orders (order_no, user_id, status, subtotal_amount, discount_amount, shipping_fee, "
				+ "total_amount, orderer_email, orderer_phone, receiver_name, receiver_phone, postcode, address1, created_at) VALUES "
				+ "(?, ?::uuid, ?, 1000, 0, 0, 1000, ?, ?, '시험 손님', ?, '01234', '시험시 시험로 1', now() - make_interval(mins => ?)) "
				+ "RETURNING id", no.toString(), user == null ? null : user.toString(), status, EMAIL, PHONE, PHONE, minutesAgo));
		return new Row(id, no.toString());
	}

	static Row order(UUID user, String status) throws SQLException {
		return order(user, status, 0);
	}

	/** 그 주문에 품목 한 줄. */
	static void item(Row r, String name) throws SQLException {
		UUID p = ProductsApiTest.product(f, "p3f-o-" + SEQ.incrementAndGet(), 1000, true);
		f.sql("INSERT INTO order_items (order_id, product_id, variant_id, product_name, option_label, unit_price, quantity, "
				+ "discount_amount) SELECT ?, ?, v.id, ?, '', 1000, 1, 0 FROM product_variants v WHERE v.product_id = ?", r.id(), p, name, p);
	}

	static String status(Row r) throws SQLException {
		return one("SELECT status FROM orders WHERE id = ?", r.id());
	}

	static HttpResponse<String> lookup(TestHttp http, String no, String contact) throws Exception {
		return http.post(GUEST, JSON.writeValueAsString(Map.of("order_no", no, "contact", contact)));
	}

	static HttpResponse<String> confirm(TestHttp http, Row r) throws Exception {
		return http.post(ORDERS + "/" + r.no() + "/confirm", "");
	}

	static JsonNode ok(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return JSON.readTree(r.body());
	}

	static void expect(HttpResponse<String> r, int code, String detail) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(code);
		assertThat(JSON.readTree(r.body()).get("detail").asString()).isEqualTo(detail);
	}

	/** 비회원 조회 실패의 한 몸: 404·문구·errors 칸 없음·세션 쿠키 없음. */
	static void failed(HttpResponse<String> r) {
		expect(r, 404, LOOKUP_FAILED);
		assertThat(JSON.readTree(r.body()).has("errors")).isFalse();
		assertThat(r.headers().allValues("Set-Cookie")).noneMatch(c -> c.startsWith("SESSION="));
	}

	static void tooMany(HttpResponse<String> r, long maxSeconds) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(429);
		assertThat(r.headers().firstValue("Retry-After")).hasValueSatisfying(v -> assertThat(Long.parseLong(v)).isBetween(1L, maxSeconds));
		assertThat(r.headers().allValues("Set-Cookie")).noneMatch(c -> c.startsWith("SESSION="));
	}

	/** 404·「찾을 수 없습니다」를 단언하고, 몸에서 경로의 번호를 {no} 로 바꾼다(몸의 instance 가 요청 경로를 싣는다). */
	static String refused(HttpResponse<String> r, String no) {
		expect(r, 404, NOT_FOUND);
		return r.body().replace(no, "{no}");
	}

	static List<String> numbers(JsonNode list) {
		List<String> out = new ArrayList<>();
		list.get("items").forEach(i -> out.add(i.get("order_no").asString()));
		return out;
	}

	static String sessionId(TestHttp http) {
		String c = http.cookie("SESSION");
		return c == null ? null : new String(Base64.getDecoder().decode(c), StandardCharsets.UTF_8);
	}

	/** 그 응답이 내준 SESSION 쿠키의 세션 ID. 없으면 null. */
	static String newSession(HttpResponse<String> r) {
		return r.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith("SESSION=")).findFirst()
			.map(c -> c.substring("SESSION=".length(), c.indexOf(';') < 0 ? c.length() : c.indexOf(';')))
			.filter(v -> !v.isEmpty())
			.map(v -> new String(Base64.getDecoder().decode(v), StandardCharsets.UTF_8))
			.orElse(null);
	}

	@SuppressWarnings("unchecked")
	static Object grant(String sessionId) {
		Session s = ((SessionRepository<Session>) f.ctx.getBean(SessionRepository.class)).findById(sessionId);
		return s == null ? null : s.getAttribute(GRANT);
	}

	static boolean exists(String sessionId) throws SQLException {
		return !one("SELECT count(*) FROM spring_session WHERE session_id = ?", sessionId).equals("0");
	}

	/** 앱이 보낸 질의 중 like 에 맞는 것의 호출 수(OrderApiTest.reads 와 같은 몸). */
	static long reads(String like) throws SQLException {
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT coalesce(sum(calls), 0) FROM pg_stat_statements "
						+ "WHERE query ILIKE ? AND query NOT ILIKE '%pg_stat_statements%'")) {
			s.setString(1, like);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getLong(1);
			}
		}
	}

	static void run(Connection c, String sql, Object... params) throws SQLException {
		try (PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			s.execute();
		}
	}

	// ── P3F-2 소유권 ─────────────────────────────────────────────────────────────────

	@Test
	void P3F_2_남의_없는_꼴_불량_grant_없는_주문은_P502_와_P510_이_같은_404() throws Exception {
		Member a = member();
		Row mine = order(a.id(), "delivered");
		Row hidden = order(null, "delivered");
		Row granted = order(null, "delivered");
		TestHttp withGrant = f.http();
		ok(lookup(withGrant, granted.no(), PHONE));
		assertThat(ok(withGrant.get(ORDERS + "/" + granted.no())).get("order_no").asString()).isEqualTo(granted.no());
		TestHttp b = member().http();
		for (String suffix : List.of("", "/confirm")) {
			boolean post = !suffix.isEmpty();
			TestHttp anon = f.http();
			String ref = refused(post ? anon.post(ORDERS + "/" + GHOST + suffix, "") : anon.get(ORDERS + "/" + GHOST + suffix), GHOST);
			List<List<Object>> cases = new ArrayList<>();
			// 남의 회원 주문(회원 B·익명·다른 grant 만 든 세션), grant 없는 비회원 주문
			for (TestHttp who : List.of(b, f.http(), withGrant)) {
				cases.add(List.of(who, mine.no()));
				cases.add(List.of(who, hidden.no()));
			}
			// 꼴 불량: 쓰지 않는 글자 O·소문자·아홉 자리
			for (String no : List.of("20261213-OOOOOOOOOO", hidden.no().toLowerCase(Locale.ROOT), "20261213-P3FYYYYYY")) {
				cases.add(List.of(f.http(), no));
			}
			for (List<Object> c : cases) {
				TestHttp who = (TestHttp) c.get(0);
				String no = (String) c.get(1);
				HttpResponse<String> r = post ? who.post(ORDERS + "/" + no + suffix, "") : who.get(ORDERS + "/" + no + suffix);
				assertThat(refused(r, no)).as(suffix + " " + no).isEqualTo(ref);
			}
		}
		assertThat(List.of(status(mine), status(hidden), status(granted))).containsExactly("delivered", "delivered", "delivered");
	}

	// ── P3F-3 grant 의 범위·내 주문 ──────────────────────────────────────────────────

	@Test
	void P3F_3_grant_는_그_주문만이고_P501_에_닿지_않는다() throws Exception {
		Row x = order(null, "paid");
		Row y = order(null, "paid");
		Member m = member();
		Row own = order(m.id(), "paid");
		ok(lookup(m.http(), x.no(), PHONE));
		ok(m.http().get(ORDERS + "/" + x.no()));
		expect(m.http().get(ORDERS + "/" + y.no()), 404, NOT_FOUND);
		// 같은 세션의 회원 목록에 grant 주문(X)이 없다
		assertThat(numbers(ok(m.http().get(ORDERS)))).containsExactly(own.no());
		Member c = member();
		Row cOwn = order(c.id(), "delivered");
		assertThat(numbers(ok(c.http().get(ORDERS)))).containsExactly(cOwn.no());
	}

	@Test
	void P3F_3_익명_P501_은_401() throws Exception {
		assertThat(f.http().get(ORDERS).statusCode()).isEqualTo(401);
		Row x = order(null, "paid");
		TestHttp anon = f.http();
		ok(lookup(anon, x.no(), PHONE));
		assertThat(anon.get(ORDERS).statusCode()).isEqualTo(401);
	}

	@Test
	void P3F_3_회원_목록_21번째는_2쪽() throws Exception {
		Member m = member();
		List<String> nos = new ArrayList<>();
		for (int i = 0; i < 21; i++) {
			nos.add(order(m.id(), "paid", 30 - i).no());
		}
		Row newest = new Row(UUID.fromString(one("SELECT id FROM orders WHERE order_no = ?", nos.get(20))), nos.get(20));
		item(newest, "시험 셔츠");
		item(newest, "시험 모자");
		order(null, "paid", 1);
		order(member().id(), "paid", 1);
		JsonNode p1 = ok(m.http().get(ORDERS));
		assertThat(List.of(p1.get("page").asInt(), p1.get("has_next").asBoolean())).containsExactly(1, true);
		assertThat(numbers(p1)).containsExactlyElementsOf(nos.subList(1, 21).reversed());
		JsonNode first = p1.get("items").get(0);
		assertThat(List.of(first.get("status").asString(), first.get("total_amount").asLong(), first.get("first_item_name").asString(),
				first.get("item_count").asLong())).containsExactly("paid", 1000L, "시험 셔츠", 2L);
		assertThat(first.has("created_at")).isTrue();
		JsonNode p2 = ok(m.http().get(ORDERS + "?page=2"));
		assertThat(List.of(p2.get("page").asInt(), p2.get("has_next").asBoolean())).containsExactly(2, false);
		assertThat(numbers(p2)).containsExactly(nos.get(0));
		assertThat(ok(m.http().get(ORDERS + "?page=100")).get("items")).isEmpty();
		for (String bad : List.of("0", "a", "101", "-1", "1.5", "01")) {
			HttpResponse<String> r = m.http().get(ORDERS + "?page=" + bad);
			assertThat(r.statusCode()).as(bad).isEqualTo(422);
			assertThat(JSON.readTree(r.body()).at("/errors/page").asString()).as(bad).isEqualTo("1 이상 100 이하의 정수");
		}
	}

	// ── P3F-4 비회원 조회 ────────────────────────────────────────────────────────────

	@Test
	void P3F_4_비회원_조회_성공은_새_세션_id_와_grant() throws Exception {
		Row g1 = order(null, "paid");
		Row g2 = order(null, "paid");
		TestHttp anon = f.http();
		HttpResponse<String> r1 = lookup(anon, g1.no().toLowerCase(Locale.ROOT), PHONE);
		assertThat(ok(r1).get("order_no").asString()).isEqualTo(g1.no());
		String s1 = newSession(r1);
		assertThat(s1).isNotNull().isEqualTo(sessionId(anon));
		ok(anon.get(ORDERS + "/" + g1.no()));
		// 세션을 들고 다른 주문을 조회하면 새 id 로 옮기고 옛 id 는 지운다 — 심어 둔 세션에 grant 가 붙지 않는다(2.7 #11)
		HttpResponse<String> r2 = lookup(anon, g2.no(), EMAIL.toUpperCase(Locale.ROOT));
		assertThat(ok(r2).get("order_no").asString()).isEqualTo(g2.no());
		String s2 = newSession(r2);
		assertThat(s2).isNotNull().isNotEqualTo(s1).isEqualTo(sessionId(anon));
		assertThat(exists(s1)).isFalse();
		assertThat(grant(s2)).isEqualTo(List.of(g1.id(), g2.id()));
		ok(anon.get(ORDERS + "/" + g1.no()));
		ok(anon.get(ORDERS + "/" + g2.no()));
	}

	@Test
	void P3F_4_실패_다섯은_상태와_몸이_같고_세션_쿠키가_없다() throws Exception {
		Row guest = order(null, "paid");
		Member m = member();
		Row memberOrder = order(m.id(), "paid");
		long sessions = f.sessions();
		TestHttp anon = f.http();
		List<HttpResponse<String>> rs = new ArrayList<>();
		rs.add(lookup(anon, GHOST, PHONE));
		rs.add(lookup(anon, guest.no(), "01099999999"));
		rs.add(lookup(anon, guest.no(), "other@ondolith.test"));
		// 회원 주문은 로그인으로만 연다(2.7 #10)
		rs.add(lookup(anon, memberOrder.no(), PHONE));
		rs.add(lookup(anon, "20261213-OOOOOOOOOO", PHONE));
		rs.add(lookup(anon, guest.no(), ""));
		rs.add(anon.post(GUEST, "{}"));
		rs.add(anon.post(GUEST, "{\"order_no\":null,\"contact\":null}"));
		for (HttpResponse<String> r : rs) {
			failed(r);
			assertThat(r.body()).isEqualTo(rs.get(0).body());
		}
		assertThat(anon.cookie("SESSION")).isNull();
		assertThat(f.sessions()).isEqualTo(sessions);
	}

	@Test
	void P3F_4_같은_주문_두_번이면_grant_에_하나() throws Exception {
		Row g = order(null, "paid");
		TestHttp anon = f.http();
		ok(lookup(anon, g.no(), PHONE));
		ok(lookup(anon, g.no(), EMAIL));
		assertThat(grant(sessionId(anon))).isEqualTo(List.of(g.id()));
	}

	@Test
	void P3F_4_grant_10개가_차면_가장_오래된_것이_빠진다() throws Exception {
		List<Row> rows = new ArrayList<>();
		for (int i = 0; i < 11; i++) {
			rows.add(order(null, "paid"));
		}
		TestHttp anon = f.http();
		for (Row r : rows.subList(0, 10)) {
			ok(lookup(anon, r.no(), PHONE));
		}
		// 다시 조회한 주문은 맨 뒤로 옮겨 밀려나지 않는다(PF-4)
		ok(lookup(anon, rows.get(0).no(), PHONE));
		ok(lookup(anon, rows.get(10).no(), PHONE));
		List<UUID> want = new ArrayList<>(rows.subList(2, 10).stream().map(Row::id).toList());
		want.add(rows.get(0).id());
		want.add(rows.get(10).id());
		assertThat(grant(sessionId(anon))).isEqualTo(want);
		expect(anon.get(ORDERS + "/" + rows.get(1).no()), 404, NOT_FOUND);
		ok(anon.get(ORDERS + "/" + rows.get(0).no()));
	}

	@Test
	void P3F_4_꼴_불량은_번호_한도_키를_쓰지_않는다() throws Exception {
		controller.lookupOrder = new RateLimiter(Clock.systemUTC(), Duration.ofHours(1), 1);
		failed(lookup(f.http(), "20261213-OOOOOOOOOO", PHONE));
		failed(lookup(f.http(), "x", PHONE));
		// 꼴 맞는 번호가 하나뿐인 키를 쓴다 — 429 가 아니다
		failed(lookup(f.http(), GHOST, PHONE));
		// 키 상한이 정말 1 이다: 다른 꼴 맞는 번호는 429
		tooMany(lookup(f.http(), "20261213-P3FXXXXXXX", PHONE), 3600);
	}

	@Test
	void P3F_4_한도_IP_분당_5_번호_시간당_3() throws Exception {
		try (AuthFixture g = new AuthFixture()) {
			g.pg.start();
			TestShop.mark(g.pg.getJdbcUrl(), g.pg.getUsername(), g.pg.getPassword());
			g.startWith(false, "--ondolithj.rate-limit.guest-lookup-ip=5", "--ondolithj.rate-limit.guest-lookup-order-per-hour=3");
			long window = System.currentTimeMillis() / 60_000;
			try {
				limited(g);
			}
			catch (AssertionError e) {
				// 분 창(고정)이 바뀐 실패만 한 번 다시 돈다(ReconcileApiTest 꼴)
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
			OrdersController c = AopTestUtils.getUltimateTargetObject(g.ctx.getBean(OrdersController.class));
			fresh(c);
			TestHttp anon = g.http();
			for (int i = 0; i < 5; i++) {
				failed(lookup(anon, "20261213-P3FYYYYYY" + ALPHABET.charAt(i), PHONE));
			}
			tooMany(lookup(anon, GHOST, PHONE), 60);
			// 번호 한도는 IP 셈과 따로 본다 — 제한기 둘을 새로(셈만 비운다, 한도 값은 설정 그대로)
			fresh(c);
			Row r = order(null, "paid");
			for (int i = 0; i < 3; i++) {
				failed(lookup(anon, r.no(), "01099999999"));
			}
			// 넷째는 맞는 연락처여도 429(셈은 성공·실패를 가리지 않는다). IP 셈은 4 — 분당 5 안이다
			tooMany(lookup(anon, r.no(), PHONE), 3600);
			failed(lookup(anon, GHOST, PHONE));
		}
		finally {
			f = saved;
		}
	}

	// ── P3F-5 가림 ───────────────────────────────────────────────────────────────────

	static final String PERSON = "UPDATE orders SET orderer_email = 'guest@ondolith.test', receiver_name = '홍길동', "
			+ "orderer_phone = '01012345678', receiver_phone = '12345678', address1 = '시험시 시험구 시험로 1', address2 = '101동 202호', "
			+ "delivery_memo = '공동현관 1234', postcode = '04524' WHERE id = ?";

	@Test
	void P3F_5_비회원_주문은_가리고_회원과_A505_는_원값() throws Exception {
		Row g = order(null, "in_transit");
		f.sql(PERSON, g.id());
		item(g, "시험 셔츠");
		f.sql("INSERT INTO shipments (order_id, carrier, tracking_no) VALUES (?, 'cj', '1234-5678-9012')", g.id());
		TestHttp anon = f.http();
		ok(lookup(anon, g.no(), "guest@ondolith.test"));
		HttpResponse<String> raw = anon.get(ORDERS + "/" + g.no());
		JsonNode d = ok(raw);
		assertThat(List.of(d.get("receiver_name").asString(), d.get("orderer_phone").asString(), d.get("receiver_phone").asString(),
				d.get("orderer_email").asString(), d.get("address1").asString()))
			.containsExactly("홍**", "010****5678", "123*5678", "g***@ondolith.test", "시험시 시험구 ***");
		for (String k : List.of("postcode", "address2", "delivery_memo")) {
			assertThat(d.get(k).isNull()).as(k).isTrue();
		}
		// 송장번호는 가리지 않는다(링크가 쓴다). 품목은 스냅샷 칸
		assertThat(d.at("/shipments/0/tracking_no").asString()).isEqualTo("1234-5678-9012");
		assertThat(List.of(d.at("/items/0/product_name").asString(), d.at("/items/0/line_amount").asLong())).containsExactly("시험 셔츠",
				1000L);
		assertThat(raw.body()).doesNotContain("홍길동", "01012345678", "guest@", "시험로", "04524", "101동", "공동현관");
		// A-505 는 비회원 주문도 원값
		JsonNode admin = ok(operator().get(A505 + g.no()));
		assertThat(List.of(admin.get("receiver_name").asString(), admin.get("orderer_phone").asString(), admin.get("address2").asString(),
				admin.get("delivery_memo").asString())).containsExactly("홍길동", "01012345678", "101동 202호", "공동현관 1234");
		// 회원 본인 주문은 원값
		Member m = member();
		Row own = order(m.id(), "paid");
		f.sql(PERSON, own.id());
		JsonNode o = ok(m.http().get(ORDERS + "/" + own.no()));
		assertThat(List.of(o.get("receiver_name").asString(), o.get("orderer_phone").asString(), o.get("receiver_phone").asString(),
				o.get("orderer_email").asString(), o.get("address1").asString(), o.get("postcode").asString(), o.get("address2").asString(),
				o.get("delivery_memo").asString()))
			.containsExactly("홍길동", "01012345678", "12345678", "guest@ondolith.test", "시험시 시험구 시험로 1", "04524", "101동 202호",
					"공동현관 1234");
		// 두 낱말 이하 주소는 가리지 않는다(R-2)
		f.sql("UPDATE orders SET address1 = '세종시 한누리대로' WHERE id = ?", g.id());
		assertThat(ok(anon.get(ORDERS + "/" + g.no())).get("address1").asString()).isEqualTo("세종시 한누리대로");
	}

	@Test
	void 가림_넷은_코드_포인트로_센다() {
		assertThat(List.of(OrdersController.maskName("홍"), OrdersController.maskName("홍길동"), OrdersController.maskName("😀가나"),
				OrdersController.maskName("가😀"))).containsExactly("*", "홍**", "😀**", "가*");
		assertThat(List.of(OrdersController.maskPhone("12345678"), OrdersController.maskPhone("01012345678"),
				OrdersController.maskPhone("010123456789012"))).containsExactly("123*5678", "010****5678", "010********9012");
		assertThat(List.of(OrdersController.maskEmail("guest@ondolith.test"), OrdersController.maskEmail("😀x@ondolith.test")))
			.containsExactly("g***@ondolith.test", "😀***@ondolith.test");
		assertThat(List.of(OrdersController.maskAddress("시험시"), OrdersController.maskAddress("세종시 한누리대로"),
				OrdersController.maskAddress("시험시 시험구 시험로 1"), OrdersController.maskAddress("😀시 😀구 😀로")))
			.containsExactly("시험시", "세종시 한누리대로", "시험시 시험구 ***", "😀시 😀구 ***");
	}

	// ── P3F-8 손님 쪽 배송 칸 ────────────────────────────────────────────────────────

	@Test
	void P3F_8_P502_배송_칸은_A505_와_같다() throws Exception {
		Member m = member();
		TestHttp operator = operator();
		Row r = order(m.id(), "in_transit");
		f.sql("INSERT INTO shipments (order_id, carrier, tracking_no) VALUES (?, 'cj', '1234-5678-9012')", r.id());
		JsonNode mine = ok(m.http().get(ORDERS + "/" + r.no())).get("shipments");
		assertThat(mine).isEqualTo(ok(operator.get(A505 + r.no())).get("shipments"));
		assertThat(mine).hasSize(1);
		assertThat(List.of(mine.get(0).get("carrier").asString(), mine.get(0).get("carrier_name").asString(),
				mine.get(0).get("tracking_no").asString(), mine.get(0).get("tracking_url").asString())).containsExactly("cj", "CJ대한통운",
						"1234-5678-9012", "https://trace.cjlogistics.com/next/tracking.html?wblNo=1234-5678-9012");
		// 목록 밖 코드(DB 꼴만 맞음)는 이름이 코드 글자, 링크가 없다
		Row z = order(m.id(), "in_transit");
		f.sql("INSERT INTO shipments (order_id, carrier, tracking_no) VALUES (?, 'zz', 'Z-1')", z.id());
		JsonNode s = ok(m.http().get(ORDERS + "/" + z.no())).at("/shipments/0");
		assertThat(List.of(s.get("carrier").asString(), s.get("carrier_name").asString())).containsExactly("zz", "zz");
		assertThat(s.get("tracking_url").isNull()).isTrue();
	}

	// ── P3F-10 구매확정 ──────────────────────────────────────────────────────────────

	@Test
	void P3F_10_delivered_만_확정() throws Exception {
		Member m = member();
		Row r = order(m.id(), "delivered");
		f.sql("UPDATE orders SET delivered_at = now() - interval '1 day' WHERE id = ?", r.id());
		String delivered = one("SELECT delivered_at::text FROM orders WHERE id = ?", r.id());
		assertThat(confirm(m.http(), r).statusCode()).isEqualTo(204);
		assertThat(status(r)).isEqualTo("confirmed");
		// 구매확정은 배송완료 시각을 건드리지 않는다(P3F-9)
		assertThat(one("SELECT delivered_at::text FROM orders WHERE id = ?", r.id())).isEqualTo(delivered);
		assertThat(ok(m.http().get(ORDERS + "/" + r.no())).get("status").asString()).isEqualTo("confirmed");
	}

	@Test
	void P3F_10_이미_확정이면_409_ALREADY_다른_상태는_NOT_DELIVERED() throws Exception {
		Member m = member();
		Row done = order(m.id(), "confirmed");
		expect(confirm(m.http(), done), 409, ALREADY);
		for (String s : List.of("paid", "preparing", "in_transit", "payment_failed")) {
			Row r = order(m.id(), s);
			expect(confirm(m.http(), r), 409, NOT_DELIVERED);
			assertThat(status(r)).isEqualTo(s);
		}
		assertThat(status(done)).isEqualTo("confirmed");
	}

	@Test
	void P3F_10_grant_로_비회원_확정_204() throws Exception {
		Row g = order(null, "delivered");
		TestHttp anon = f.http();
		expect(confirm(anon, g), 404, NOT_FOUND);
		ok(lookup(anon, g.no(), PHONE));
		assertThat(confirm(anon, g).statusCode()).isEqualTo(204);
		assertThat(status(g)).isEqualTo("confirmed");
		expect(confirm(anon, g), 409, ALREADY);
	}

	@Test
	void P3F_10_토큰_없으면_403() throws Exception {
		Member m = member();
		Row r = order(m.id(), "delivered");
		assertThat(m.http().postRaw(ORDERS + "/" + r.no() + "/confirm", "").statusCode()).isEqualTo(403);
		assertThat(status(r)).isEqualTo("delivered");
	}

	@Test
	@Timeout(60)
	void P3F_10_원시_연결이_confirmed_로_바꿔_두면_기다린_뒤_409() throws Exception {
		Member m = member();
		Row r = order(m.id(), "delivered");
		CompletableFuture<HttpResponse<String>> a;
		try (Connection h = f.db()) {
			h.createStatement().execute("SET lock_timeout = '20s'");
			h.setAutoCommit(false);
			run(h, "SELECT 1 FROM orders WHERE id = ? FOR NO KEY UPDATE", r.id());
			a = m.http().postAsync(ORDERS + "/" + r.no() + "/confirm", "", Duration.ofSeconds(40));
			f.awaitLockWaiters(1);
			run(h, "UPDATE orders SET status = 'confirmed', updated_at = now() WHERE id = ?", r.id());
			h.commit();
		}
		expect(a.get(30, TimeUnit.SECONDS), 409, ALREADY);
		assertThat(status(r)).isEqualTo("confirmed");
	}

	// ── P3G-18 열린 환불(3-G Ruling 1) ─────────────────────────────────────────────────

	static final String REFUND_OPEN = "처리 중인 취소·환불이 있어 확정할 수 없습니다";

	/** 회원의 배송완료 주문(품목 하나·승인 결제 1000). */
	static RefundFixture.Placed delivered(Member m) throws SQLException {
		return RefundFixture.placed(f, "delivered", m.id(), false, 0, new RefundFixture.Line(1000, 1, 0));
	}

	@Test
	void P3G_18_열린_환불이_있는_delivered_는_P510_409_REFUND_OPEN_상태_그대로() throws Exception {
		Member m = member();
		for (String open : List.of("requested", "sent")) {
			RefundFixture.Placed p = delivered(m);
			RefundFixture.refund(f, p.orderId(), p.paymentId(), open, null, 500);
			Row r = new Row(p.orderId(), p.orderNo());
			expect(confirm(m.http(), r), 409, REFUND_OPEN);
			assertThat(status(r)).as(open).isEqualTo("delivered");
		}
	}

	@Test
	void P3G_18_done_rejected_면_확정() throws Exception {
		Member m = member();
		RefundFixture.Placed p = delivered(m);
		RefundFixture.refund(f, p.orderId(), p.paymentId(), "done", "pg", 300);
		RefundFixture.refund(f, p.orderId(), p.paymentId(), "rejected", null, 500);
		Row r = new Row(p.orderId(), p.orderNo());
		assertThat(confirm(m.http(), r).statusCode()).isEqualTo(204);
		assertThat(status(r)).isEqualTo("confirmed");
	}

	/** 환불 접수가 주문을 쥔 채 행을 넣으면 확정은 기다린 뒤 그 행을 본다 — 열린 환불 검사는 잠금 뒤 문장이다. */
	@Test
	@Timeout(60)
	void P3G_18_환불_접수가_주문을_쥔_동안_확정은_기다린_뒤_409() throws Exception {
		Member m = member();
		RefundFixture.Placed p = delivered(m);
		Row r = new Row(p.orderId(), p.orderNo());
		CompletableFuture<HttpResponse<String>> a;
		try (Connection h = f.db()) {
			h.createStatement().execute("SET lock_timeout = '20s'");
			h.setAutoCommit(false);
			run(h, "SELECT 1 FROM orders WHERE id = ? FOR NO KEY UPDATE", r.id());
			run(h, "INSERT INTO refunds (order_id, payment_id, kind, requester, amount, request_key) VALUES (?, ?, 'cancel', 'customer', 500, "
					+ "gen_random_uuid()::text)", p.orderId(), p.paymentId());
			run(h, "UPDATE payments SET refunded_amount = 500 WHERE id = ?", p.paymentId());
			a = m.http().postAsync(ORDERS + "/" + r.no() + "/confirm", "", Duration.ofSeconds(40));
			f.awaitLockWaiters(1);
			h.commit();
		}
		expect(a.get(30, TimeUnit.SECONDS), 409, REFUND_OPEN);
		assertThat(status(r)).isEqualTo("delivered");
	}

	// ── P3G-21 취소·환불 내역(P-508 흡수 — 3-G PG-25) ───────────────────────────────────

	static final List<String> REFUND_VIEW = List.of("id", "kind", "status", "done_via", "requester", "amount", "reason", "reject_reason",
			"created_at", "done_at", "items");

	static List<String> names(JsonNode n) {
		List<String> out = new ArrayList<>();
		n.propertyNames().forEach(out::add);
		return out;
	}

	/** null 이면 빈 글자. */
	static String text(JsonNode n) {
		return n.isNull() ? "" : n.asString();
	}

	/** 손님 부분 환불 접수(품목 하나·수량 1) → 201, 환불 id. 손님 접수는 보내지 않아 requested 로 남는다. */
	static UUID requestRefund(TestHttp http, RefundFixture.Placed p, UUID item) throws Exception {
		HttpResponse<String> r = http.post(ORDERS + "/" + p.orderNo() + "/refunds", JSON.writeValueAsString(Map.of("request_key",
				UUID.randomUUID().toString(), "items", List.of(Map.of("order_item_id", item.toString(), "quantity", 1)))));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
		return UUID.fromString(JSON.readTree(r.body()).get("refund_id").asString());
	}

	static void reject(TestHttp operator, RefundFixture.Placed p, UUID refund, String reason) throws Exception {
		HttpResponse<String> r = operator.post(A505 + p.orderNo() + "/refunds/" + refund + "/reject",
				JSON.writeValueAsString(Map.of("reason", reason)));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
	}

	@Test
	void P3G_21_P502_의_refunds_와_품목_id_settled_quantity() throws Exception {
		Member m = member();
		RefundFixture.Placed p = RefundFixture.placed(f, "delivered", m.id(), false, 0, new RefundFixture.Line(3000, 2, 0),
				new RefundFixture.Line(1000, 1, 0), new RefundFixture.Line(0, 1, 0));
		UUID manual = requestRefund(m.http(), p, p.items().get(0));
		UUID rejected = requestRefund(m.http(), p, p.items().get(1));
		UUID zero = requestRefund(m.http(), p, p.items().get(2));
		TestHttp op = operator();
		reject(op, p, rejected, "재고가 없습니다");
		// 손님 접수는 보내지 않는다 — 0원도 관리 실행이 닫는다(PG 없이 zero)
		HttpResponse<String> x = op.post(A505 + p.orderNo() + "/refunds/" + zero + "/execute", "");
		assertThat(ok(x).get("result").asString()).isEqualTo("done");
		f.sql("UPDATE refunds SET status = 'done', done_via = 'manual', done_at = now() WHERE id = ?", manual);
		JsonNode d = ok(m.http().get(ORDERS + "/" + p.orderNo()));
		JsonNode lines = d.get("items");
		assertThat(names(lines.get(0))).containsExactlyInAnyOrder("id", "product_name", "option_label", "unit_price", "quantity", "line_amount",
				"discount_amount", "settled_quantity", "exchanged_left", "exchanged_option_label");
		List<String> got = new ArrayList<>();
		lines.forEach(l -> got.add(l.get("id").asString() + "=" + l.get("settled_quantity").asInt()));
		assertThat(got).containsExactly(p.items().get(0) + "=1", p.items().get(1) + "=0", p.items().get(2) + "=1");
		JsonNode refunds = d.get("refunds");
		assertThat(refunds).hasSize(3);
		List<String> rows = new ArrayList<>();
		refunds.forEach(r -> {
			assertThat(names(r)).containsExactlyInAnyOrderElementsOf(REFUND_VIEW);
			rows.add(r.get("id").asString() + "|" + r.get("kind").asString() + "|" + r.get("status").asString() + "|"
					+ text(r.get("done_via")) + "|" + r.get("requester").asString() + "|" + r.get("amount").asLong() + "|"
					+ r.get("reason").asString() + "|" + text(r.get("reject_reason")) + "|" + r.get("done_at").isNull());
		});
		assertThat(rows).containsExactly(manual + "|partial|done|manual|customer|3000|||false",
				rejected + "|partial|rejected||customer|1000||재고가 없습니다|true", zero + "|partial|done|zero|customer|0|||false");
		JsonNode item = refunds.get(0).get("items").get(0);
		assertThat(names(item)).containsExactlyInAnyOrder("product_name", "option_label", "quantity", "amount");
		assertThat(List.of(item.get("product_name").asString(), item.get("option_label").asString(), item.get("quantity").asString(),
				item.get("amount").asString())).containsExactly("시험 상품", "", "1", "3000");
		OffsetDateTime.parse(refunds.get(0).get("created_at").asString());
		OffsetDateTime.parse(refunds.get(0).get("done_at").asString());
		RefundFixture.ledgerHolds(f, p.orderId());
	}

	/** 손님에게는 시도·PG 코드·원문·보낸 시각을 싣지 않는다(관리 A-505 만). */
	@Test
	void P3G_21_P502_에_pg_code_attempt_pg_response_가_없다() throws Exception {
		Member m = member();
		RefundFixture.Placed p = delivered(m);
		UUID sent = RefundFixture.refund(f, p.orderId(), p.paymentId(), "sent", null, 500);
		f.sql("UPDATE refunds SET attempt = 2, pg_code = 'FAKE_CODE_P3G', pg_response = '{\"m\":\"FAKE-RESP-P3G\"}'::jsonb WHERE id = ?", sent);
		HttpResponse<String> r = m.http().get(ORDERS + "/" + p.orderNo());
		JsonNode refund = ok(r).get("refunds").get(0);
		assertThat(names(refund)).containsExactlyInAnyOrderElementsOf(REFUND_VIEW);
		assertThat(r.body()).doesNotContain("FAKE_CODE_P3G").doesNotContain("FAKE-RESP-P3G").doesNotContain("pg_code")
			.doesNotContain("pg_response").doesNotContain("attempt").doesNotContain("sent_at");
		RefundFixture.ledgerHolds(f, p.orderId());
	}

	/** 비회원 주문도 grant 로 열면 refunds 가 실리고, 3-F 가림은 그대로다(PF-8). */
	@Test
	void P3G_21_비회원_가림은_그대로() throws Exception {
		RefundFixture.Placed p = RefundFixture.placed(f, "delivered", null, false, 0, new RefundFixture.Line(1000, 1, 0));
		RefundFixture.refund(f, p.orderId(), p.paymentId(), "requested", null, 500);
		TestHttp anon = f.http();
		assertThat(lookup(anon, p.orderNo(), RefundFixture.PHONE).statusCode()).isEqualTo(200);
		JsonNode d = ok(anon.get(ORDERS + "/" + p.orderNo()));
		assertThat(List.of(d.get("orderer_phone").asString(), d.get("receiver_phone").asString(), d.get("orderer_email").asString()))
			.containsExactly("010****5678", "010****5678", "p***@ondolith.test");
		assertThat(List.of(d.get("postcode").isNull(), d.get("address2").isNull(), d.get("delivery_memo").isNull())).containsOnly(true);
		assertThat(d.get("refunds")).singleElement().satisfies(x -> assertThat(x.get("status").asString()).isEqualTo("requested"));
		RefundFixture.ledgerHolds(f, p.orderId());
	}

	/** FR-612: 영수증 화면의 출처는 주문 스냅샷이다 — 상품 이름·가격을 바꿔도 P-502 몸이 같다. */
	@Test
	void P3G_21_상품_이름_가격을_바꿔도_P502_가_같다() throws Exception {
		Member m = member();
		RefundFixture.Placed p = delivered(m);
		requestRefund(m.http(), p, p.items().get(0));
		String before = ok(m.http().get(ORDERS + "/" + p.orderNo())).toString();
		f.sql("UPDATE products SET name = '바뀐 이름', base_price = 9999");
		assertThat(ok(m.http().get(ORDERS + "/" + p.orderNo())).toString()).isEqualTo(before).doesNotContain("바뀐 이름");
		RefundFixture.ledgerHolds(f, p.orderId());
	}

	@Test
	void P3G_16_손님이_거부_사유를_읽는다() throws Exception {
		Member m = member();
		RefundFixture.Placed p = delivered(m);
		UUID refund = requestRefund(m.http(), p, p.items().get(0));
		reject(operator(), p, refund, "사용한 흔적이 있습니다");
		JsonNode r = ok(m.http().get(ORDERS + "/" + p.orderNo())).get("refunds").get(0);
		assertThat(List.of(r.get("status").asString(), r.get("reject_reason").asString())).containsExactly("rejected", "사용한 흔적이 있습니다");
		RefundFixture.ledgerHolds(f, p.orderId());
	}

	// ── P3H-13 반품 내역(P-513·A-511 흡수 — 3-H PH-17) ───────────────────────────────

	static final List<String> RETURN_VIEW = List.of("id", "status", "reason", "reject_reason", "fault", "fee_policy", "fee_amount",
			"refund_amount", "refund_id", "created_at", "items", "kind", "new_option_label", "price_difference", "diff_payment", "unpaid_days");

	/** 손님 반품 요청(P-511) → 201, 반품 id. itemQty 는 품목 id·수량 짝. */
	static UUID requestReturn(TestHttp http, RefundFixture.Placed p, Object... itemQty) throws Exception {
		List<Map<String, Object>> items = new ArrayList<>();
		for (int i = 0; i < itemQty.length; i += 2) {
			items.add(Map.of("order_item_id", itemQty[i].toString(), "quantity", itemQty[i + 1]));
		}
		HttpResponse<String> r = http.post(ORDERS + "/" + p.orderNo() + "/returns",
				JSON.writeValueAsString(Map.of("items", items, "reason", "사이즈가 맞지 않음")));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
		return UUID.fromString(JSON.readTree(r.body()).get("return_id").asString());
	}

	/** 반품 관리 동작(수거 확인·거부·정산) → 2xx. 본문이 있으면 그 JSON. */
	static JsonNode returnAction(TestHttp op, RefundFixture.Placed p, UUID ret, String action, String body) throws Exception {
		HttpResponse<String> r = op.post(A505 + p.orderNo() + "/returns/" + ret + "/" + action, body);
		assertThat(r.statusCode()).as(r.body()).isBetween(200, 204);
		return r.body().isEmpty() ? null : JSON.readTree(r.body());
	}

	@Test
	void P3H_13_P502_와_A505_returns_칸_집합_비회원_가림_PF8_그대로() throws Exception {
		RefundFixture.Placed p = RefundFixture.placed(f, "delivered", null, false, 0, new RefundFixture.Line(1000, 2, 0));
		TestHttp anon = f.http();
		assertThat(lookup(anon, p.orderNo(), RefundFixture.PHONE).statusCode()).isEqualTo(200);
		assertThat(ok(anon.get(ORDERS + "/" + p.orderNo())).get("returns")).isEmpty();
		UUID ret = requestReturn(anon, p, p.items().get(0), 2);
		JsonNode d = ok(anon.get(ORDERS + "/" + p.orderNo()));
		assertThat(List.of(d.get("orderer_phone").asString(), d.get("receiver_phone").asString(), d.get("orderer_email").asString()))
			.containsExactly("010****5678", "010****5678", "p***@ondolith.test");
		assertThat(List.of(d.get("postcode").isNull(), d.get("address2").isNull(), d.get("delivery_memo").isNull())).containsOnly(true);
		assertThat(d.get("returns")).hasSize(1);
		JsonNode r = d.get("returns").get(0);
		assertThat(names(r)).containsExactlyInAnyOrderElementsOf(RETURN_VIEW);
		assertThat(List.of(r.get("id").asString(), r.get("status").asString(), r.get("reason").asString())).containsExactly(ret.toString(),
				"requested", "사이즈가 맞지 않음");
		for (String n : List.of("reject_reason", "fault", "fee_policy", "fee_amount", "refund_amount", "refund_id")) {
			assertThat(r.get(n).isNull()).as(n).isTrue();
		}
		OffsetDateTime.parse(r.get("created_at").asString());
		assertThat(r.get("items")).hasSize(1);
		JsonNode item = r.get("items").get(0);
		assertThat(names(item)).containsExactlyInAnyOrder("product_name", "option_label", "quantity", "exchanged_quantity",
				"exchanged_option_label");
		assertThat(List.of(item.get("product_name").asString(), item.get("option_label").asString(), item.get("quantity").asString()))
			.containsExactly("시험 상품", "", "2");
		// A-505 도 같은 칸·같은 값(PH-17 — 같은 레코드)
		assertThat(ok(operator().get(A505 + p.orderNo())).get("returns").toString()).isEqualTo(d.get("returns").toString());
		RefundFixture.ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H_13_collected_의_refund_amount_는_이어서_정산한_환불액() throws Exception {
		Member m = member();
		TestHttp op = operator();
		// 3-H P3H-7 ⓐ: net 10,000·n 3, P-507 1개(3,333 requested) 뒤 반품 2개 — 결제 설정이 없어 정산 환불은 requested(disabled)
		Map<String, Long> want = new LinkedHashMap<>();
		want.put("deduct|buyer", 3667L);
		want.put("separate|buyer", 6667L);
		want.put("deduct|seller", 6667L);
		for (Map.Entry<String, Long> e : want.entrySet()) {
			String[] k = e.getKey().split("\\|");
			f.sql("INSERT INTO settings (key, value) VALUES ('order.return_fee_policy', ?), ('order.return_fee_amount', '3000') "
					+ "ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value", k[0]);
			RefundFixture.Placed p = RefundFixture.placed(f, "delivered", m.id(), false, 0, new RefundFixture.Line(3334, 3, 2));
			requestRefund(m.http(), p, p.items().get(0));
			UUID ret = requestReturn(m.http(), p, p.items().get(0), 2);
			returnAction(op, p, ret, "collect", "{\"fault\":\"" + k[1] + "\"}");
			long mine = ok(m.http().get(ORDERS + "/" + p.orderNo())).get("returns").get(0).get("refund_amount").asLong();
			long admin = ok(op.get(A505 + p.orderNo())).get("returns").get(0).get("refund_amount").asLong();
			JsonNode s = returnAction(op, p, ret, "settle", "");
			assertThat(List.of(mine, admin, s.get("refund").get("amount").asLong())).as(e.getKey()).containsOnly(e.getValue());
			RefundFixture.ledgerHolds(f, p.orderId());
		}
	}

	@Test
	void P3H_13_requested_settled_rejected_는_refund_amount_null() throws Exception {
		Member m = member();
		TestHttp op = operator();
		RefundFixture.Placed p = RefundFixture.placed(f, "delivered", m.id(), false, 0, new RefundFixture.Line(1000, 3, 0));
		UUID item = p.items().get(0);
		UUID rejected = requestReturn(m.http(), p, item, 1);
		returnAction(op, p, rejected, "reject", "{\"reason\":\"사진과 다름\"}");
		UUID settled = requestReturn(m.http(), p, item, 1);
		returnAction(op, p, settled, "collect", "{\"fault\":\"seller\"}");
		UUID refund = UUID.fromString(returnAction(op, p, settled, "settle", "").get("refund").get("id").asString());
		UUID open = requestReturn(m.http(), p, item, 1);
		List<String> rows = new ArrayList<>();
		ok(m.http().get(ORDERS + "/" + p.orderNo())).get("returns").forEach(r -> rows.add(r.get("id").asString() + "|"
				+ r.get("status").asString() + "|" + text(r.get("reject_reason")) + "|" + text(r.get("fault")) + "|" + text(r.get("fee_policy"))
				+ "|" + text(r.get("fee_amount")) + "|" + text(r.get("refund_amount")) + "|" + text(r.get("refund_id"))));
		assertThat(rows).containsExactly(rejected + "|rejected|사진과 다름|||||", settled + "|settled||seller|deduct|0||" + refund,
				open + "|requested||||||");
		RefundFixture.ledgerHolds(f, p.orderId());
	}

	@Test
	void P3H_13_다른_주문의_반품은_없다_refunds_kind_return_의_items_는_반품_품목() throws Exception {
		Member m = member();
		TestHttp op = operator();
		RefundFixture.Placed p = RefundFixture.placed(f, "delivered", m.id(), false, 0, new RefundFixture.Line(2000, 2, 0),
				new RefundFixture.Line(500, 1, 0));
		RefundFixture.Placed other = RefundFixture.placed(f, "delivered", m.id(), false, 0, new RefundFixture.Line(1000, 1, 0));
		UUID elsewhere = requestReturn(m.http(), other, other.items().get(0), 1);
		UUID ret = requestReturn(m.http(), p, p.items().get(0), 1, p.items().get(1), 1);
		returnAction(op, p, ret, "collect", "{\"fault\":\"buyer\"}");
		String refund = returnAction(op, p, ret, "settle", "").get("refund").get("id").asString();
		JsonNode d = ok(m.http().get(ORDERS + "/" + p.orderNo()));
		assertThat(d.get("returns")).hasSize(1);
		assertThat(d.get("returns").get(0).get("id").asString()).isEqualTo(ret.toString());
		assertThat(d.toString()).doesNotContain(elsewhere.toString());
		assertThat(d.get("refunds")).hasSize(1);
		JsonNode r = d.get("refunds").get(0);
		assertThat(List.of(r.get("id").asString(), r.get("kind").asString(), r.get("amount").asString())).containsExactly(refund, "return",
				"2500");
		List<String> refunded = new ArrayList<>();
		r.get("items").forEach(i -> refunded.add(i.get("product_name").asString() + "|" + i.get("quantity").asInt() + "|" + i.get("amount").asLong()));
		List<String> returned = new ArrayList<>();
		d.get("returns").get(0).get("items").forEach(i -> returned.add(i.get("product_name").asString() + "|" + i.get("quantity").asInt()));
		assertThat(refunded).containsExactly("시험 상품|1|2000", "시험 상품|1|500");
		assertThat(returned).containsExactly("시험 상품|1", "시험 상품|1");
		assertThat(ok(op.get(A505 + other.orderNo())).get("returns")).singleElement()
			.satisfies(x -> assertThat(x.get("id").asString()).isEqualTo(elsewhere.toString()));
		RefundFixture.ledgerHolds(f, p.orderId());
		RefundFixture.ledgerHolds(f, other.orderId());
	}

	/**
	 * 3-H2 P3H2-11(a)·V16: 교환 칸 셋(반품 행은 kind return·나머지 둘 null). 교환은 도착까지 collected 라 환불 예정액을 셈하지 않는다 — 셈하면
	 * 스냅샷 없는 교환 행에서 500 이다(3-H2a 계획 해석 3).
	 */
	@Test
	void P3H2_11_교환_칸_셋과_collected_교환_행의_refund_amount_는_null() throws Exception {
		Member m = member();
		TestHttp op = operator();
		RefundFixture.Placed p = RefundFixture.placed(f, "delivered", m.id(), false, 0, new RefundFixture.Line(10000, 2, 0));
		UUID item = p.items().get(0);
		UUID rejected = requestReturn(m.http(), p, item, 1);
		returnAction(op, p, rejected, "reject", "{\"reason\":\"사진과 다름\"}");
		UUID exchange = RefundFixture.exchangeRow(f, p.orderId(), "collected", item, 1, RefundFixture.variant(f, item, 0, 1), -2000);
		JsonNode d = ok(m.http().get(ORDERS + "/" + p.orderNo()));
		assertThat(d.get("status").asString()).isEqualTo("exchange_collected");
		List<String> rows = new ArrayList<>();
		d.get("returns").forEach(r -> {
			assertThat(names(r)).containsExactlyInAnyOrderElementsOf(RETURN_VIEW);
			rows.add(r.get("id").asString() + "|" + r.get("kind").asString() + "|" + r.get("status").asString() + "|"
					+ text(r.get("new_option_label")) + "|" + text(r.get("price_difference")) + "|" + r.get("refund_amount").isNull());
		});
		assertThat(rows).containsExactly(rejected + "|return|rejected|||true", exchange + "|exchange|collected|시험 옵션|-2000|true");
		// A-505 도 같은 칸·같은 값(PH-17 — 같은 레코드)
		assertThat(ok(op.get(A505 + p.orderNo())).get("returns").toString()).isEqualTo(d.get("returns").toString());
		RefundFixture.ledgerHolds(f, p.orderId());
	}

	/** SQL 로 교환 차액 환불 한 행(requested)과 수량 0 품목 행(금액 = 환불액), 결제 선점(교환 완료 경로는 ExchangeCompleteApiTest). */
	static void exchangeRefund(RefundFixture.Placed p, UUID exchange, UUID item, long amount) throws SQLException {
		UUID id = UUID.fromString(one("INSERT INTO refunds (order_id, payment_id, kind, requester, amount, request_key, return_id) "
				+ "VALUES (?, ?, 'exchange', 'admin', ?, ?, ?) RETURNING id", p.orderId(), p.paymentId(), amount, exchange.toString(), exchange));
		f.sql("INSERT INTO refund_items (refund_id, order_item_id, quantity, amount) VALUES (?, ?, 0, ?)", id, item, amount);
		f.sql("UPDATE payments SET refunded_amount = refunded_amount + ? WHERE id = ?", amount, p.paymentId());
	}

	/** 3-H2 P3H2-11(a): 송장 행의 kind(최초·교환)와 교환 차액 환불(kind exchange)의 품목 행 수량 0. A-505 도 같은 송장·같은 품목 행. */
	@Test
	void P3H2_11_shipments_kind_와_refunds_exchange_의_items_수량_0() throws Exception {
		Member m = member();
		RefundFixture.Placed p = RefundFixture.placed(f, "delivered", m.id(), false, 0, new RefundFixture.Line(5000, 2, 0));
		UUID item = p.items().get(0);
		UUID x = RefundFixture.exchangeRow(f, p.orderId(), "settled", item, 1, RefundFixture.variant(f, item, -3000, 1), -3000);
		exchangeRefund(p, x, item, 3000);
		f.sql("INSERT INTO shipments (order_id, carrier, tracking_no, created_at) VALUES (?, 'cj', 'P-FIRST-1', now() - interval '1 minute')",
				p.orderId());
		f.sql("INSERT INTO shipments (order_id, kind, return_id, carrier, tracking_no) VALUES (?, 'exchange', ?, 'hanjin', 'P-SWAP-2')", p.orderId(), x);
		JsonNode d = ok(m.http().get(ORDERS + "/" + p.orderNo()));
		List<String> shipped = new ArrayList<>();
		d.get("shipments").forEach(s -> shipped.add(s.get("kind").asString() + "|" + s.get("carrier").asString() + "|" + s.get("tracking_no").asString()));
		assertThat(shipped).containsExactly("initial|cj|P-FIRST-1", "exchange|hanjin|P-SWAP-2");
		assertThat(d.get("refunds")).hasSize(1);
		JsonNode r = d.get("refunds").get(0);
		assertThat(List.of(r.get("kind").asString(), r.get("amount").asLong())).containsExactly("exchange", 3000L);
		assertThat(r.get("items")).singleElement().satisfies(i -> assertThat(List.of(i.get("product_name").asString(), i.get("quantity").asInt(),
				i.get("amount").asLong())).containsExactly("시험 상품", 0, 3000L));
		JsonNode a = ok(operator().get(A505 + p.orderNo()));
		assertThat(a.get("shipments").toString()).isEqualTo(d.get("shipments").toString());
		assertThat(a.get("refunds").get(0).get("items").toString()).isEqualTo(r.get("items").toString());
		RefundFixture.ledgerHolds(f, p.orderId());
	}

	/** P3H2-11(a): 다른 주문의 교환·교환 송장·차액 환불은 실리지 않고, 비회원 가림은 PF-8 그대로다. */
	@Test
	void P3H2_11_다른_주문의_교환은_없다_비회원_가림_그대로() throws Exception {
		RefundFixture.Placed p = RefundFixture.placed(f, "delivered", null, false, 0, new RefundFixture.Line(5000, 2, 0));
		RefundFixture.Placed other = RefundFixture.placed(f, "delivered", null, false, 0, new RefundFixture.Line(5000, 2, 0));
		UUID item = p.items().get(0);
		UUID x = RefundFixture.exchangeRow(f, p.orderId(), "settled", item, 1, RefundFixture.variant(f, item, 0, 1), 0);
		f.sql("INSERT INTO shipments (order_id, kind, return_id, carrier, tracking_no) VALUES (?, 'exchange', ?, 'cj', 'P-MINE-1')", p.orderId(), x);
		UUID otherItem = other.items().get(0);
		UUID y = RefundFixture.exchangeRow(f, other.orderId(), "settled", otherItem, 1, RefundFixture.variant(f, otherItem, -3000, 1), -3000);
		exchangeRefund(other, y, otherItem, 3000);
		f.sql("INSERT INTO shipments (order_id, kind, return_id, carrier, tracking_no) VALUES (?, 'exchange', ?, 'hanjin', 'P-OTHER-9')",
				other.orderId(), y);
		TestHttp anon = f.http();
		assertThat(lookup(anon, p.orderNo(), RefundFixture.PHONE).statusCode()).isEqualTo(200);
		JsonNode d = ok(anon.get(ORDERS + "/" + p.orderNo()));
		assertThat(List.of(d.get("orderer_phone").asString(), d.get("receiver_phone").asString(), d.get("orderer_email").asString()))
			.containsExactly("010****5678", "010****5678", "p***@ondolith.test");
		assertThat(List.of(d.get("postcode").isNull(), d.get("address2").isNull(), d.get("delivery_memo").isNull())).containsOnly(true);
		assertThat(d.get("returns")).singleElement()
			.satisfies(r -> assertThat(r.get("id").asString() + "|" + r.get("kind").asString()).isEqualTo(x + "|exchange"));
		assertThat(d.get("shipments")).singleElement()
			.satisfies(s -> assertThat(s.get("kind").asString() + "|" + s.get("tracking_no").asString()).isEqualTo("exchange|P-MINE-1"));
		assertThat(d.get("refunds")).isEmpty();
		assertThat(d.toString()).doesNotContain(y.toString()).doesNotContain("P-OTHER-9");
		JsonNode a = ok(operator().get(A505 + other.orderNo()));
		assertThat(a.get("returns")).singleElement().satisfies(r -> assertThat(r.get("id").asString()).isEqualTo(y.toString()));
		assertThat(a.toString()).doesNotContain(x.toString()).doesNotContain("P-MINE-1");
		RefundFixture.ledgerHolds(f, p.orderId());
		RefundFixture.ledgerHolds(f, other.orderId());
	}

	/** 차액 결제 한 행 — 시각은 ago 전(created_at 은 고칠 수 없는 칸이라 INSERT 때 정한다), 금액으로 어느 행이 골렸는지 본다. */
	static void diffRow(UUID exchange, String status, long amount, String ago) throws SQLException {
		f.sql("INSERT INTO payments (order_id, kind, status, pg, payment_key, amount, return_id, created_at) SELECT order_id, 'exchange_diff', ?, "
				+ "'toss', ?, ?, id, now() - ?::interval FROM returns WHERE id = ?", status, "tpay-FAKE-p3h2o" + SEQ.incrementAndGet(), amount, ago,
				exchange);
	}

	/** 「상태|금액」, null 이면 null, 칸이 없으면 missing. */
	static String diffPayment(JsonNode d) {
		JsonNode x = d.get("returns").get(0).get("diff_payment");
		return x == null ? "missing" : x.isNull() ? null : x.get("status").asString() + "|" + x.get("amount").asLong();
	}

	/**
	 * 3-H2b P3H2-11(b)·Review Focus 3(해석 4): 살아 있는 차액 결제가 더 오래돼도 먼저, 없으면 가장 최근 failed, 그것도 없으면 null. failed 면 손님이
	 * 다시 낼 수 있다(「차액 결제하기」). P-502·A-505 가 같은 값이다.
	 */
	@Test
	void P3H2_11_diff_payment_는_살아_있는_결제_먼저_없으면_가장_최근_failed_없으면_null() throws Exception {
		Member m = member();
		TestHttp op = operator();
		RefundFixture.DiffPending d = RefundFixture.diffPending(f, m.id(), 2000);
		String path = d.placed().orderNo();
		List<String> seen = new ArrayList<>();
		seen.add(diffPayment(ok(m.http().get(ORDERS + "/" + path))) + "/" + diffPayment(ok(op.get(A505 + path))));
		diffRow(d.returnId(), "failed", 1000, "40 minutes");
		diffRow(d.returnId(), "failed", 1500, "30 minutes");
		seen.add(diffPayment(ok(m.http().get(ORDERS + "/" + path))) + "/" + diffPayment(ok(op.get(A505 + path))));
		diffRow(d.returnId(), "pending", 2000, "20 minutes");
		diffRow(d.returnId(), "failed", 3000, "10 minutes");
		seen.add(diffPayment(ok(m.http().get(ORDERS + "/" + path))) + "/" + diffPayment(ok(op.get(A505 + path))));
		assertThat(seen).containsExactly("null/null", "failed|1500/failed|1500", "pending|2000/pending|2000");
		JsonNode r =ok(m.http().get(ORDERS + "/" + path)).get("returns").get(0);
		assertThat(names(r.get("diff_payment"))).containsExactlyInAnyOrder("status", "amount");
		RefundFixture.ledgerHolds(f, d.placed().orderId());
	}

	/** 해석 2: unpaid_days 는 공용 ReturnView 칸이지만 P-502 는 늘 null 이다 — 기한을 넘긴 차액결제대기여도. A-505 만 날수를 싣는다. */
	@Test
	void P3H2_11_P502_의_unpaid_days_는_늘_null() throws Exception {
		Member m = member();
		RefundFixture.DiffPending d = RefundFixture.diffPending(f, m.id(), 2000);
		f.sql("UPDATE orders SET updated_at = now() - interval '30 days 1 minute' WHERE id = ?", d.placed().orderId());
		JsonNode mine = ok(m.http().get(ORDERS + "/" + d.placed().orderNo())).get("returns").get(0);
		assertThat(names(mine)).containsExactlyInAnyOrderElementsOf(RETURN_VIEW);
		assertThat(mine.get("unpaid_days").isNull()).isTrue();
		assertThat(ok(operator().get(A505 + d.placed().orderNo())).get("returns").get(0).get("unpaid_days").asInt()).isEqualTo(30);
		RefundFixture.ledgerHolds(f, d.placed().orderId());
	}

	// ── P3F-17 N+1 ───────────────────────────────────────────────────────────────────

	/**
	 * 목록 문장에만 있는 조각과 품목 표를 읽는 모든 문장. 「FROM orders」 는 쓰지 않는다 — shop 컨텍스트의 배경 회차(결제대기 만료)가 1분마다 같은 조각의
	 * 문장을 보내 차이에 섞일 수 있고, 행마다 품목을 읽는 N+1 은 그 조각에 걸리지 않는다.
	 */
	static final List<String> LIST_QUERIES = List.of("%first_item_name%", "%FROM order_items%");

	static List<Long> listReads(TestHttp member, TestHttp operator) throws Exception {
		List<Long> out = new ArrayList<>();
		for (TestHttp http : List.of(member, operator)) {
			String path = http == member ? ORDERS : "/api/admin/shop/orders";
			List<Long> before = new ArrayList<>();
			for (String q : LIST_QUERIES) {
				before.add(reads(q));
			}
			ok(http.get(path));
			for (int i = 0; i < LIST_QUERIES.size(); i++) {
				out.add(reads(LIST_QUERIES.get(i)) - before.get(i));
			}
		}
		return out;
	}

	@Test
	void P3F_17_P501_과_A504_의_질의_수는_1행과_20행이_같다() throws Exception {
		Member m = member();
		TestHttp operator = operator();
		item(order(m.id(), "paid", 30), "시험 상품");
		List<Long> once = listReads(m.http(), operator);
		assertThat(once).containsExactly(1L, 1L, 1L, 1L);
		for (int i = 0; i < 19; i++) {
			item(order(m.id(), "paid", i), "시험 상품 " + i);
		}
		assertThat(ok(m.http().get(ORDERS)).get("items")).hasSize(20);
		assertThat(listReads(m.http(), operator)).isEqualTo(once);
	}

	// ── Review Focus 1·2·5 ───────────────────────────────────────────────────────────

	@Test
	void 비회원_조회는_소문자와_앞뒤_공백을_맞추고_하이픈이_없으면_같은_404() throws Exception {
		Row g = order(null, "paid");
		assertThat(ok(lookup(f.http(), g.no().toLowerCase(Locale.ROOT), PHONE)).get("order_no").asString()).isEqualTo(g.no());
		assertThat(ok(lookup(f.http(), " " + g.no() + " \n", PHONE)).get("order_no").asString()).isEqualTo(g.no());
		HttpResponse<String> noHyphen = lookup(f.http(), g.no().replace("-", ""), PHONE);
		failed(noHyphen);
		assertThat(noHyphen.body()).isEqualTo(lookup(f.http(), GHOST, PHONE).body());
	}

	@Test
	void 비회원_조회의_전화는_하이픈을_떼고_공백은_꼴_불량() throws Exception {
		Row g = order(null, "paid");
		ok(lookup(f.http(), g.no(), "010-1234-5678"));
		ok(lookup(f.http(), g.no(), " 010-1234-5678 "));
		failed(lookup(f.http(), g.no(), "010 1234 5678"));
		failed(lookup(f.http(), g.no(), "+821012345678"));
	}

	@Test
	void 회원이_비회원_조회에_성공해도_로그인이_남고_목록에는_없다() throws Exception {
		Row x = order(null, "paid");
		Member m = member();
		Row own = order(m.id(), "paid");
		String before = sessionId(m.http());
		ok(lookup(m.http(), x.no(), PHONE));
		assertThat(sessionId(m.http())).isNotEqualTo(before);
		assertThat(ok(m.http().get("/api/me")).at("/user/email").asString()).isEqualTo(m.email());
		ok(m.http().get(ORDERS + "/" + x.no()));
		assertThat(numbers(ok(m.http().get(ORDERS)))).containsExactly(own.no());
	}
}
