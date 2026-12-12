package dev.ondolithj.commerce.cart;

import static dev.ondolithj.auth.AuthFixture.PASSWORD;
import static dev.ondolithj.auth.AuthFixture.loginBody;
import static dev.ondolithj.commerce.catalog.ProductsApiTest.one;
import static dev.ondolithj.commerce.catalog.ProductsApiTest.product;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;

/**
 * 로그인 병합(3-B 스펙 B-12, 2.4, P3B-15). 비회원 담기 뒤 같은 TestHttp 로 로그인한다. 회원 쪽 줄은 SQL 로 심는다.
 * 이 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다 — shop 컨텍스트의 CommerceModule 이 시험 클래스패스까지 스캔한다.
 * 비회원 키는 앱이 만든 값만 쓰고 출력하지 않는다.
 */
@ExtendWith(OutputCaptureExtension.class)
class CartMergeTest {

	static final String ITEMS = "/api/shop/cart/items";

	static final String WARN = "장바구니를 합치지 못했습니다";

	static final AtomicInteger SEQ = new AtomicInteger();

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 시험 연결의 잠금 대기 상한(3-A2 꼴). 병합은 자기 트랜잭션에서 SET LOCAL lock_timeout = '3s' 로 덮는다
		f.startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@AfterEach
	void clear() throws SQLException {
		f.sql("TRUNCATE carts, products, categories CASCADE");
	}

	static UUID sellable(int stock) throws SQLException {
		UUID p = product(f, "p3b-m" + SEQ.incrementAndGet(), 1000, true);
		f.sql("UPDATE product_variants SET stock = ? WHERE product_id = ?", stock, p);
		return UUID.fromString(one(f, "SELECT id FROM product_variants WHERE product_id = ?", p));
	}

	static void add(TestHttp http, Object variant, int quantity) throws Exception {
		HttpResponse<String> r = http.post(ITEMS, "{\"variant_id\":\"" + variant + "\",\"quantity\":" + quantity + "}");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
	}

	record Member(String email, UUID cart) {
	}

	/** 회원과 그 장바구니 행(SQL). */
	static Member member() throws SQLException {
		String email = "p3b-m" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID user = f.user(email);
		return new Member(email, UUID.fromString(one(f, "INSERT INTO carts (user_id) VALUES (?) RETURNING id", user)));
	}

	static void line(UUID cart, Object variant, int quantity) throws SQLException {
		f.sql("INSERT INTO cart_items (cart_id, variant_id, quantity) VALUES (?, ?::uuid, ?)", cart, variant.toString(), quantity);
	}

	/** 그 장바구니의 줄 수량(없으면 null). */
	static String quantity(UUID cart, Object variant) throws SQLException {
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT quantity FROM cart_items WHERE cart_id = ? AND variant_id = ?::uuid")) {
			s.setObject(1, cart);
			s.setString(2, variant.toString());
			try (var r = s.executeQuery()) {
				return r.next() ? r.getString(1) : null;
			}
		}
	}

	static long count(String sql, Object... params) throws SQLException {
		return Long.parseLong(one(f, sql, params));
	}

	static String sessionId(TestHttp http) {
		return new String(Base64.getDecoder().decode(http.cookie("SESSION")), StandardCharsets.UTF_8);
	}

	@SuppressWarnings("unchecked")
	static Session sessionOf(String id) {
		return ((SessionRepository<Session>) f.ctx.getBean(SessionRepository.class)).findById(id);
	}

	static void login(TestHttp http, String email) throws Exception {
		HttpResponse<String> r = http.post("/api/auth/login", loginBody(email, PASSWORD));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
	}

	static long occurrences(String text, String part) {
		return text.split(java.util.regex.Pattern.quote(part), -1).length - 1L;
	}

	@Test
	void P3B_15_로그인하면_비회원_장바구니가_합쳐지고_사라지며_속성이_지워지고_세션_ID_가_바뀐다() throws Exception {
		UUID a = sellable(10);
		UUID b = sellable(10);
		UUID c = sellable(10);
		Member m = member();
		line(m.cart(), a, 1);
		line(m.cart(), c, 1);
		TestHttp guest = f.http();
		add(guest, a, 2);
		add(guest, b, 1);
		String before = sessionId(guest);
		login(guest, m.email());
		assertThat(quantity(m.cart(), a)).isEqualTo("3");
		assertThat(quantity(m.cart(), b)).isEqualTo("1");
		assertThat(quantity(m.cart(), c)).isEqualTo("1");
		assertThat(count("SELECT count(*) FROM cart_items WHERE cart_id = ?", m.cart())).isEqualTo(3);
		assertThat(count("SELECT count(*) FROM carts WHERE guest_key IS NOT NULL")).isZero();
		assertThat(count("SELECT count(*) FROM cart_items")).isEqualTo(3);
		String after = sessionId(guest);
		assertThat(after).isNotEqualTo(before);
		assertThat(sessionOf(after).getAttributeNames()).doesNotContain("ondolithj.cart_key");
		HttpResponse<String> view = guest.get("/api/shop/cart");
		assertThat(view.statusCode()).isEqualTo(200);
		assertThat(view.body()).contains(a.toString()).contains(b.toString()).contains(c.toString());
	}

	@Test
	void P3B_15_자르기는_재고와_999_이고_재고_0_이면_회원_줄은_그대로() throws Exception {
		UUID a = sellable(2);
		UUID b = sellable(2000);
		UUID c = sellable(5);
		Member m = member();
		line(m.cart(), a, 5);
		line(m.cart(), b, 998);
		line(m.cart(), c, 5);
		TestHttp guest = f.http();
		add(guest, a, 1);
		add(guest, b, 5);
		add(guest, c, 1);
		f.sql("UPDATE product_variants SET stock = 0 WHERE id = ?", c);
		login(guest, m.email());
		assertThat(quantity(m.cart(), a)).isEqualTo("2");
		assertThat(quantity(m.cart(), b)).isEqualTo("999");
		assertThat(quantity(m.cart(), c)).isEqualTo("5");
		assertThat(count("SELECT count(*) FROM carts WHERE guest_key IS NOT NULL")).isZero();
	}

	/** 조합 101개(n = 1~101)인 공개 상품. */
	static UUID wide() throws SQLException {
		UUID p = product(f, "p3b-m" + SEQ.incrementAndGet(), 100, true);
		f.sql("INSERT INTO product_variants (product_id, option_values, stock) SELECT ?, jsonb_build_object('n', g::text), 10 "
				+ "FROM generate_series(1, 101) g", p);
		return p;
	}

	static String nth(UUID product, int n) throws SQLException {
		return one(f, "SELECT id FROM product_variants WHERE product_id = ? AND option_values->>'n' = ?", product, Integer.toString(n));
	}

	static void fill(UUID cart, UUID product, int lines) throws SQLException {
		f.sql("INSERT INTO cart_items (cart_id, variant_id, quantity) SELECT ?, id, 1 FROM product_variants "
				+ "WHERE product_id = ? AND (option_values->>'n')::int <= ?", cart, product, lines);
	}

	@Test
	void P3B_15_회원_100줄이면_새_줄은_버려지고_있는_조합은_합쳐진다() throws Exception {
		UUID p = wide();
		Member m = member();
		fill(m.cart(), p, 100);
		TestHttp guest = f.http();
		add(guest, nth(p, 101), 1);
		add(guest, nth(p, 1), 2);
		login(guest, m.email());
		assertThat(count("SELECT count(*) FROM cart_items WHERE cart_id = ?", m.cart())).isEqualTo(100);
		assertThat(quantity(m.cart(), nth(p, 1))).isEqualTo("3");
		assertThat(quantity(m.cart(), nth(p, 101))).isNull();
		assertThat(count("SELECT count(*) FROM carts WHERE guest_key IS NOT NULL")).isZero();
	}

	@Test
	void P3B_15_회원_99줄에_새_줄_둘이면_먼저_담은_줄만() throws Exception {
		UUID p = wide();
		Member m = member();
		fill(m.cart(), p, 99);
		TestHttp guest = f.http();
		add(guest, nth(p, 100), 1);
		add(guest, nth(p, 101), 1);
		login(guest, m.email());
		assertThat(count("SELECT count(*) FROM cart_items WHERE cart_id = ?", m.cart())).isEqualTo(100);
		assertThat(quantity(m.cart(), nth(p, 100))).isEqualTo("1");
		assertThat(quantity(m.cart(), nth(p, 101))).isNull();
	}

	/** 병합이 회원 장바구니 행에서 기다린 뒤, 그 뒤의 문장이 원시 연결이 넣은 회원 줄을 본다(V10, 스펙 8절 6). */
	@Test
	@Timeout(60)
	void P3B_15_회원_장바구니_행을_쥔_동안_넣은_회원_줄을_덮지_않는다() throws Exception {
		UUID a = sellable(10);
		UUID c = sellable(10);
		Member m = member();
		line(m.cart(), c, 1);
		TestHttp guest = f.http();
		add(guest, a, 2);
		CompletableFuture<HttpResponse<String>> login;
		try (Connection raw = f.db()) {
			raw.createStatement().execute("SET lock_timeout = '20s'");
			raw.setAutoCommit(false);
			try (PreparedStatement s = raw.prepareStatement("SELECT 1 FROM carts WHERE id = ? FOR UPDATE")) {
				s.setObject(1, m.cart());
				s.executeQuery().close();
			}
			try (PreparedStatement s = raw.prepareStatement("INSERT INTO cart_items (cart_id, variant_id, quantity) VALUES (?, ?, 1)")) {
				s.setObject(1, m.cart());
				s.setObject(2, a);
				s.executeUpdate();
			}
			login = guest.postAsync("/api/auth/login", loginBody(m.email(), PASSWORD), Duration.ofSeconds(30));
			f.awaitLockWaiters(1);
			raw.commit();
		}
		HttpResponse<String> r = login.get();
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
		assertThat(quantity(m.cart(), a)).isEqualTo("3");
		assertThat(count("SELECT count(*) FROM carts WHERE guest_key IS NOT NULL")).isZero();
	}

	@Test
	void P3B_15_병합_질의가_실패해도_로그인은_204_이고_출력에_키와_이메일이_없으며_속성이_지워진다(CapturedOutput output) throws Exception {
		UUID a = sellable(10);
		Member m = member();
		TestHttp guest = f.http();
		add(guest, a, 1);
		String key = one(f, "SELECT guest_key FROM carts WHERE guest_key IS NOT NULL");
		f.sql("CREATE FUNCTION p3b_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'p3b 시험 실패'; END $$");
		f.sql("CREATE TRIGGER p3b_fail BEFORE INSERT ON cart_items FOR EACH ROW WHEN (NEW.cart_id = '" + m.cart()
				+ "'::uuid) EXECUTE FUNCTION p3b_fail()");
		try {
			login(guest, m.email());
		}
		finally {
			f.sql("DROP TRIGGER p3b_fail ON cart_items");
			f.sql("DROP FUNCTION p3b_fail()");
		}
		assertThat(occurrences(output.getAll(), WARN)).isEqualTo(1);
		assertThat(output.getAll().contains(key)).isFalse();
		assertThat(output.getAll()).doesNotContain(m.email());
		assertThat(sessionOf(sessionId(guest)).getAttributeNames()).doesNotContain("ondolithj.cart_key");
		assertThat(count("SELECT count(*) FROM cart_items WHERE cart_id = ?", m.cart())).isZero();
	}

	@Test
	@Timeout(60)
	void P3B_15_회원_장바구니_행이_잠긴_채면_로그인은_시한_뒤_204_이고_속성이_지워진다(CapturedOutput output) throws Exception {
		UUID a = sellable(10);
		Member m = member();
		TestHttp guest = f.http();
		add(guest, a, 1);
		HttpResponse<String> r;
		long elapsed;
		try (Connection raw = f.db()) {
			raw.setAutoCommit(false);
			try (PreparedStatement s = raw.prepareStatement("SELECT 1 FROM carts WHERE id = ? FOR UPDATE")) {
				s.setObject(1, m.cart());
				s.executeQuery().close();
			}
			long start = System.nanoTime();
			r = guest.postAsync("/api/auth/login", loginBody(m.email(), PASSWORD), Duration.ofSeconds(30)).get();
			elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
			raw.rollback();
		}
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
		assertThat(elapsed).isBetween(3_000L, 14_999L);
		assertThat(count("SELECT count(*) FROM cart_items WHERE cart_id = ?", m.cart())).isZero();
		assertThat(sessionOf(sessionId(guest)).getAttributeNames()).doesNotContain("ondolithj.cart_key");
		assertThat(output.getAll()).containsPattern(WARN + ": \\w+");
	}
}
