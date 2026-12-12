package dev.ondolithj.auth;

import static dev.ondolithj.auth.AuthFixture.PASSWORD;
import static dev.ondolithj.auth.AuthFixture.loginBody;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.TestShop;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import fixture.payment.FakeGateway;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 로그인·관리자 경로 횟수 제한(1-A 스펙 4절). 시험마다 새 컨텍스트라 셈이 섞이지 않는다. */
class RateLimitTest {

	interface Scenario {
		void run() throws Exception;
	}

	/**
	 * 운영 RateLimiter 는 실제 시계의 1분 고정 창을 쓴다. 시나리오 도중 분이 바뀌면 셈이 0 이 되어 429 대신 401 이 나온다 —
	 * 창이 바뀐 실패만 새 컨텍스트로 한 번 다시 돌린다(고정 대기 없이).
	 */
	static void withinOneWindow(Scenario s) throws Exception {
		long window = System.currentTimeMillis() / 60_000;
		try {
			s.run();
		}
		catch (AssertionError | Exception e) {
			if (System.currentTimeMillis() / 60_000 == window) {
				throw e;
			}
			s.run();
		}
	}

	static void problem429(HttpResponse<String> r) {
		assertThat(r.statusCode()).isEqualTo(429);
		assertThat(r.headers().firstValue("Retry-After")).hasValueSatisfying(v -> assertThat(Integer.parseInt(v)).isBetween(1, 60));
		assertThat(r.headers().firstValue("Content-Type")).hasValueSatisfying(v -> assertThat(v).contains("problem+json"));
	}

	@Test
	void 같은_IP_의_로그인은_10번까지이고_11번째는_429() throws Exception {
		withinOneWindow(() -> {
			try (AuthFixture f = new AuthFixture().startWith(false, "--ondolithj.rate-limit.login-account=100000")) {
				TestHttp http = f.http();
				for (int i = 0; i < 10; i++) {
					assertThat(http.post("/api/auth/login", loginBody("n" + i + "@ondolith.test", PASSWORD)).statusCode())
						.as("시도 %d", i + 1).isEqualTo(401);
				}
				problem429(http.post("/api/auth/login", loginBody("n10@ondolith.test", PASSWORD)));
			}
		});
	}

	@Test
	void 같은_계정의_로그인은_5번까지이고_없는_계정도_똑같이_센다() throws Exception {
		withinOneWindow(() -> {
			try (AuthFixture f = new AuthFixture().startWith(false, "--ondolithj.rate-limit.login-ip=100000")) {
				f.user("real@ondolith.test", "admin");
				for (String email : new String[] { "real@ondolith.test", "ghost@ondolith.test" }) {
					for (int i = 0; i < 5; i++) {
						assertThat(f.http().post("/api/auth/login", loginBody(email, "wrong-pass-0000")).statusCode())
							.as("%s 시도 %d", email, i + 1).isEqualTo(401);
					}
					problem429(f.http().post("/api/auth/login", loginBody(email, PASSWORD)));
				}
				// 다른 계정은 영향이 없다
				assertThat(f.http().post("/api/auth/login", loginBody("other@ondolith.test", PASSWORD)).statusCode()).isEqualTo(401);
			}
		});
	}

	@Test
	void 퍼센트_인코딩한_관리자_경로도_센다() throws Exception {
		withinOneWindow(() -> {
			try (AuthFixture f = new AuthFixture().startWith(false)) {
				TestHttp http = f.http();
				for (int i = 0; i < 60; i++) {
					assertThat(http.get("/api/%61dmin").statusCode()).as("요청 %d", i + 1).isEqualTo(401);
				}
				problem429(http.get("/api/%61dmin"));
			}
		});
	}

	@Test
	void 관리자_경로는_IP_당_60번까지이고_한_번만_센다() throws Exception {
		withinOneWindow(() -> {
			try (AuthFixture f = new AuthFixture().startWith(false)) {
				TestHttp http = f.http();
				for (int i = 0; i < 60; i++) {
					// 두 번 세면 31번째에 막힌다
					assertThat(http.get("/api/admin").statusCode()).as("요청 %d", i + 1).isEqualTo(401);
				}
				problem429(http.get("/api/admin"));
				// 관리자 경로 밖은 영향이 없다
				assertThat(http.get("/api/health").statusCode()).isEqualTo(200);
			}
		});
	}

	interface Request {
		HttpResponse<String> send() throws Exception;
	}

	/** shop 사이트를 기본 한도로 띄운다(3-A2 P3A2-26). */
	static AuthFixture shop() throws Exception {
		AuthFixture f = new AuthFixture();
		f.pg.start();
		TestShop.mark(f.pg.getJdbcUrl(), f.pg.getUsername(), f.pg.getPassword());
		return f.startWith(false);
	}

	/** 사진 한 장씩 있는 상품 n 개를 SQL 로 심고 썸네일 파일만 쓴다(목록과 관리 썸네일만 부른다). 사진 id 들. */
	static List<UUID> photos(AuthFixture f, int n) throws Exception {
		List<UUID> ids = new ArrayList<>();
		try (Connection c = f.db()) {
			for (int i = 0; i < n; i++) {
				UUID id = UUID.randomUUID();
				String stored = "products/2026/12/" + id;
				try (PreparedStatement s = c.prepareStatement("WITH p AS (INSERT INTO products (slug, name, base_price) "
						+ "VALUES (?, '시험 상품', 0) RETURNING id) INSERT INTO product_images (id, product_id, stored_path, mime_type, "
						+ "width, height, byte_size) SELECT ?, id, ?, 'image/png', 1, 1, 1 FROM p")) {
					s.setString(1, "rt-prod" + i);
					s.setObject(2, id);
					s.setString(3, stored);
					s.executeUpdate();
				}
				Path thumb = f.uploads.resolve(stored + "-thumb");
				Files.createDirectories(thumb.getParent());
				Files.write(thumb, new byte[] { 1 });
				ids.add(id);
			}
		}
		return ids;
	}

	/** 목록 한 쪽 = 목록 GET 1 + 관리 썸네일 50(no-store 라 매번). 썸네일 100번은 세지 않고 목록은 센다 — 2 + 58 = 60(3-A2 A2-14). */
	@Test
	void 관리_썸네일_GET_은_관리자_한도를_세지_않아_사진_있는_상품_50개_목록을_두_번_열어도_429_가_없다() throws Exception {
		withinOneWindow(() -> {
			try (AuthFixture f = shop()) {
				photos(f, 50);
				f.user("rl-thumbs@ondolith.test", "operator");
				TestHttp http = f.loginAs("rl-thumbs@ondolith.test");
				for (int round = 0; round < 2; round++) {
					HttpResponse<String> list = http.get("/api/admin/shop/products");
					assertThat(list.statusCode()).as("목록 %d", round + 1).isEqualTo(200);
					JsonNode items = JsonMapper.builder().build().readTree(list.body()).get("items");
					assertThat(items).hasSize(50);
					for (JsonNode item : items) {
						assertThat(http.get("/api/admin/shop/images/" + item.get("image_id").asString() + "/thumb").statusCode())
							.isEqualTo(200);
					}
				}
				for (int i = 0; i < 58; i++) {
					assertThat(http.get("/api/admin/shop/products").statusCode()).as("목록 %d", i + 3).isEqualTo(200);
				}
				problem429(http.get("/api/admin/shop/products"));
			}
		});
	}

	/** 예외는 날 URI 정확 일치·GET 하나다. 형제 경로·끝 /·대문자 UUID·뒤 조각·다른 메서드는 센다(V13). */
	@Test
	void 관리자_한도에서_빠지는_것은_관리_썸네일_GET_하나뿐이다() throws Exception {
		withinOneWindow(() -> {
			try (AuthFixture f = shop()) {
				UUID id = photos(f, 1).get(0);
				f.user("rl-only@ondolith.test", "operator");
				TestHttp http = f.loginAs("rl-only@ondolith.test");
				String image = "/api/admin/shop/images/" + id;
				List<Request> counted = List.of(() -> http.get(image), () -> http.get(image + "/thumb/"),
						() -> http.get("/api/admin/shop/images/" + id.toString().toUpperCase(Locale.ROOT) + "/thumb"),
						() -> http.get(image + "/thumb/x"), () -> http.post(image + "/thumb", ""),
						() -> http.get("/api/admin/shop/products"));
				for (int i = 0; i < 60; i++) {
					assertThat(counted.get(i % counted.size()).send().statusCode()).as("요청 %d", i + 1).isNotEqualTo(429);
				}
				problem429(counted.get(0).send());
				assertThat(http.get(image + "/thumb").statusCode()).isEqualTo(200);
			}
		});
	}

	@Test
	void 시간_창_빈은_분_창_빈과_다른_인스턴스이고_창이_한_시간() throws Exception {
		long hour = 3_600_000;
		try (AuthFixture f = new AuthFixture().start(false)) {
			RateLimiter minute = (RateLimiter) f.ctx.getBean("rateLimiter");
			RateLimiter hourly = (RateLimiter) f.ctx.getBean("hourlyLimiter");
			assertThat(hourly).isNotSameAs(minute);
			assertThat(f.ctx.getBean(RateLimitProperties.class).mailTestPerHour()).isEqualTo(5);
			for (int attempt = 0; attempt < 2; attempt++) {
				long window = System.currentTimeMillis() / hour;
				String key = "hourly-test-" + attempt;
				assertThat(hourly.hit(key, 1).allowed()).isTrue();
				RateLimiter.Decision d = hourly.hit(key, 1);
				long now = System.currentTimeMillis();
				if (now / hour != window) {
					continue; // 시 경계를 걸쳤다 — 새 키로 한 번 다시
				}
				long expected = (window + 1) * hour / 1000 - now / 1000;
				assertThat(d.allowed()).isFalse();
				assertThat(d.retryAfterSeconds()).isBetween(expected - 2, expected + 2);
				return;
			}
			throw new AssertionError("시 경계를 두 번 걸쳤다");
		}
	}

	/** 3-B P3B-10: shop 을 주어진 한도로 띄운다. 장바구니 한도 밖의 인자는 기본값이다. */
	static AuthFixture cartShop(String... args) throws Exception {
		AuthFixture f = new AuthFixture();
		f.pg.start();
		TestShop.mark(f.pg.getJdbcUrl(), f.pg.getUsername(), f.pg.getPassword());
		f.startWith(false, args);
		FakeGateway.configure(f);
		return f;
	}

	/** 재고 1,000 인 공개 상품의 {} 조합 id. */
	static String cartVariant(AuthFixture f) throws Exception {
		UUID p = ProductsApiTest.product(f, "p3b-rate", 1000, true);
		f.sql("UPDATE product_variants SET stock = 1000 WHERE product_id = ?", p);
		return ProductsApiTest.one(f, "SELECT id FROM product_variants WHERE product_id = ?", p);
	}

	static HttpResponse<String> cartAdd(TestHttp http, String variant) throws Exception {
		return http.post("/api/shop/cart/items", "{\"variant_id\":\"" + variant + "\",\"quantity\":1}");
	}

	@Test
	void P3B_10_새_세션_담기는_IP_분당_10_이고_키를_가진_세션은_세지_않는다() throws Exception {
		withinOneWindow(() -> {
			try (AuthFixture f = cartShop("--ondolithj.rate-limit.cart-guest-ip=10", "--ondolithj.rate-limit.cart-anon-ip=100000")) {
				String v = cartVariant(f);
				long sessions = f.sessions();
				List<TestHttp> guests = new ArrayList<>();
				for (int i = 0; i < 10; i++) {
					TestHttp g = f.http();
					assertThat(cartAdd(g, v).statusCode()).as("새 세션 %d", i + 1).isEqualTo(204);
					guests.add(g);
				}
				TestHttp eleventh = f.http();
				problem429(cartAdd(eleventh, v));
				assertThat(eleventh.cookie("SESSION")).isNull();
				assertThat(f.sessions()).isEqualTo(sessions + 10);
				for (int i = 0; i < 12; i++) {
					assertThat(cartAdd(guests.getFirst(), v).statusCode()).as("키를 가진 담기 %d", i + 1).isEqualTo(204);
				}
				f.user("p3b-rate@ondolith.test");
				assertThat(cartAdd(f.loginAs("p3b-rate@ondolith.test"), v).statusCode()).isEqualTo(204);
			}
		});
	}

	@Test
	void P3B_10_익명_담기_전체는_키를_가진_세션과_쿠키_없는_담기가_나눠_쓰고_회원은_세지_않는다() throws Exception {
		withinOneWindow(() -> {
			try (AuthFixture f = cartShop("--ondolithj.rate-limit.cart-guest-ip=100000", "--ondolithj.rate-limit.cart-anon-ip=5")) {
				String v = cartVariant(f);
				TestHttp guest = f.http();
				for (int i = 0; i < 5; i++) {
					assertThat(cartAdd(guest, v).statusCode()).as("익명 담기 %d", i + 1).isEqualTo(204);
				}
				problem429(cartAdd(guest, v));
				assertThat(ProductsApiTest.one(f, "SELECT quantity FROM cart_items")).isEqualTo("5");
				problem429(cartAdd(f.http(), v));
				f.user("p3b-rate2@ondolith.test");
				assertThat(cartAdd(f.loginAs("p3b-rate2@ondolith.test"), v).statusCode()).isEqualTo(204);
			}
		});
	}

	/** 3-C P3C-13: 주문 본문(아홉 칸 — 동의 없음). 비회원 이메일은 시험 주소다. */
	static final String ORDER = "{\"orderer_email\":\"p3c-rate@ondolith.test\",\"orderer_phone\":\"010-0000-0000\","
			+ "\"receiver_name\":\"시험 손님\",\"receiver_phone\":\"010-0000-0000\",\"postcode\":\"01234\","
			+ "\"address1\":\"시험시 시험로 1\"}";

	static HttpResponse<String> order(TestHttp http) throws Exception {
		return http.post("/api/shop/orders", ORDER);
	}

	/** 그 클라이언트로 한 줄 담고 주문한다(담기는 204 를 단언). */
	static HttpResponse<String> buy(TestHttp http, String variant) throws Exception {
		assertThat(cartAdd(http, variant).statusCode()).isEqualTo(204);
		return order(http);
	}

	static long orders(AuthFixture f) throws Exception {
		return Long.parseLong(ProductsApiTest.one(f, "SELECT count(*) FROM orders"));
	}

	@Test
	void P3C_13_비회원_주문은_IP_분당_한도이고_넘으면_429_이며_쓴_것이_없다() throws Exception {
		withinOneWindow(() -> {
			try (AuthFixture f = cartShop("--ondolithj.rate-limit.order-guest-ip=3", "--ondolithj.rate-limit.order-member=100000",
					"--ondolithj.rate-limit.cart-guest-ip=100000", "--ondolithj.rate-limit.cart-anon-ip=100000")) {
				String v = cartVariant(f);
				// 칸 검사 422 와 키 없는 익명의 409 는 세지 않는다(M-6)
				TestHttp early = f.http();
				assertThat(cartAdd(early, v).statusCode()).isEqualTo(204);
				for (int i = 0; i < 5; i++) {
					assertThat(early.post("/api/shop/orders", ORDER.replace("01234", "1")).statusCode()).as("칸 오류 %d", i + 1)
						.isEqualTo(422);
					assertThat(order(f.http()).statusCode()).as("키 없음 %d", i + 1).isEqualTo(409);
				}
				// 트랜잭션 안의 거절(재고 422)도 센다
				assertThat(order(early).statusCode()).isEqualTo(201);
				UUID last = ProductsApiTest.product(f, "p3c-rate-last", 1000, true);
				f.sql("UPDATE product_variants SET stock = 1 WHERE product_id = ?", last);
				TestHttp late = f.http();
				assertThat(cartAdd(late, ProductsApiTest.one(f, "SELECT id FROM product_variants WHERE product_id = ?", last)).statusCode())
					.isEqualTo(204);
				f.sql("UPDATE product_variants SET stock = 0 WHERE product_id = ?", last);
				assertThat(order(late).statusCode()).isEqualTo(422);
				assertThat(buy(f.http(), v).statusCode()).isEqualTo(201);
				TestHttp fourth = f.http();
				assertThat(cartAdd(fourth, v).statusCode()).isEqualTo(204);
				String lines = ProductsApiTest.one(f, "SELECT count(*) FROM cart_items");
				problem429(order(fourth));
				assertThat(orders(f)).isEqualTo(2);
				assertThat(ProductsApiTest.one(f, "SELECT count(*) FROM cart_items")).isEqualTo(lines);
			}
		});
	}

	@Test
	void P3C_13_회원_주문은_계정_분당_한도이고_다른_회원과_비회원_버킷은_따로다() throws Exception {
		withinOneWindow(() -> {
			// 비회원 IP 한도를 1 로 둔다 — 회원 주문이 IP 버킷을 썼다면 마지막 비회원 주문이 429 다(I-4)
			try (AuthFixture f = cartShop("--ondolithj.rate-limit.order-member=2", "--ondolithj.rate-limit.order-guest-ip=1",
					"--ondolithj.rate-limit.cart-guest-ip=100000", "--ondolithj.rate-limit.cart-anon-ip=100000")) {
				String v = cartVariant(f);
				f.user("p3c-rate-a@ondolith.test");
				f.user("p3c-rate-b@ondolith.test");
				TestHttp a = f.loginAs("p3c-rate-a@ondolith.test");
				TestHttp b = f.loginAs("p3c-rate-b@ondolith.test");
				assertThat(buy(a, v).statusCode()).isEqualTo(201);
				assertThat(buy(a, v).statusCode()).isEqualTo(201);
				problem429(buy(a, v));
				assertThat(orders(f)).isEqualTo(2);
				assertThat(buy(b, v).statusCode()).isEqualTo(201);
				// 회원 주문은 비회원 IP 버킷을 쓰지 않고, 비회원은 회원 버킷과 무관하다
				assertThat(buy(f.http(), v).statusCode()).isEqualTo(201);
				assertThat(orders(f)).isEqualTo(4);
			}
		});
	}

	@Test
	void P3C_13_담기_한도를_다_써도_주문은_막히지_않는다() throws Exception {
		withinOneWindow(() -> {
			try (AuthFixture f = cartShop("--ondolithj.rate-limit.cart-anon-ip=1", "--ondolithj.rate-limit.order-guest-ip=100000")) {
				String v = cartVariant(f);
				TestHttp guest = f.http();
				assertThat(cartAdd(guest, v).statusCode()).isEqualTo(204);
				problem429(cartAdd(guest, v));
				// 담기와 다른 제한기다(C-15)
				assertThat(order(guest).statusCode()).isEqualTo(201);
			}
		});
	}
}
