package dev.ondolithj.board;

import static dev.ondolithj.admin.MediaApiTest.auth;
import static dev.ondolithj.admin.MediaApiTest.count;
import static dev.ondolithj.admin.MediaApiTest.png;
import static dev.ondolithj.admin.MediaApiTest.with;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.TestShop;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.board.BoardMediaApiTest.Login;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;

/** 4-B IP 단위 한도와 첨부 동시 수(스펙 PB-3·4·5·7·9). 한도는 startWith 로 작게 준다. 시험 비밀 값은 가짜다. */
class IpLimitTest {

	static final String SECRET = "not-a-real-origin-secret-4b000000000";

	static final String POST = "{\"title\":\"제목\",\"body_html\":\"<p>본문</p>\"}";

	interface Scenario {
		void run() throws Exception;
	}

	/** RateLimitTest.withinOneWindow 와 같은 꼴(그쪽은 auth 패키지 전용): 분이 바뀌어 실패하면 새 컨텍스트로 한 번 다시 돈다. */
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

	/** 사이트 유형 shop 으로 표시한 DB 로 띄운다(상품 목록 처리기가 생긴다). */
	static AuthFixture shop(String... args) throws Exception {
		AuthFixture f = new AuthFixture();
		f.pg.start();
		TestShop.mark(f.pg.getJdbcUrl(), f.pg.getUsername(), f.pg.getPassword());
		return f.startWith(false, args);
	}

	/** 원본 확인을 지나는 방문자 xff. */
	static Map<String, String> via(String xff) {
		return Map.of("X-Origin-Verify", SECRET, "X-Forwarded-For", xff);
	}

	static void tooMany(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(429);
		assertThat(r.headers().firstValue("Retry-After")).hasValueSatisfying(v -> assertThat(Long.parseLong(v)).isPositive());
		assertThat(r.headers().firstValue("Content-Type")).hasValueSatisfying(v -> assertThat(v).contains("problem+json"));
	}

	@Test
	void P4B_3_검색_글_목록_상품_목록은_방문자마다_한_키이고_다른_경로는_세지_않는다_P4B_7_기본_제한기() throws Exception {
		withinOneWindow(() -> {
			try (AuthFixture fx = shop("--ondolithj.origin-secret=" + SECRET, "--ondolithj.rate-limit.public-read-ip=3")) {
				BoardMediaApiTest.board(fx, "ip-read", BoardMediaApiTest.PUBLIC);
				TestHttp http = fx.http();
				List<String> reads = List.of("/api/search?q=word", "/api/boards/ip-read/posts", "/api/shop/products");
				Map<String, String> a = via("203.0.113.10");
				for (String p : reads) {
					assertThat(http.get(p, a).statusCode()).as(p).isEqualTo(200);
				}
				for (int i = 0; i < 10; i++) {
					assertThat(http.get("/api/site", a).statusCode()).isEqualTo(200);
					assertThat(http.get("/api/boards/ip-read/posts/" + UUID.randomUUID(), a).statusCode()).isEqualTo(404);
					assertThat(http.get("/api/admin/users", a).statusCode()).isEqualTo(401);
				}
				for (String p : reads) {
					tooMany(http.get(p, a));
				}
				// 입력 오류·없는 게시판도 센다(처리기 맨 앞)
				Map<String, String> b = via("203.0.113.11");
				assertThat(http.get("/api/search", b).statusCode()).isEqualTo(422);
				assertThat(http.get("/api/boards/no-such/posts", b).statusCode()).isEqualTo(404);
				assertThat(http.get("/api/shop/products?page=0", b).statusCode()).isEqualTo(422);
				tooMany(http.get("/api/search?q=word", b));
				assertThat(http.get("/api/search?q=word", via("203.0.113.12")).statusCode()).isEqualTo(200);
				// P4B-7: 분당 키는 상한이 없는 @Primary 제한기에 센다
				RateLimiter primary = fx.ctx.getBean(RateLimiter.class);
				for (Class<?> c : List.of(SearchController.class, PostsController.class,
						Class.forName("dev.ondolithj.commerce.catalog.StorefrontController"))) {
					Object target = AopTestUtils.getUltimateTargetObject(fx.ctx.getBean(c));
					assertThat(ReflectionTestUtils.getField(target, "limiter")).as(c.getSimpleName()).isSameAs(primary);
				}
			}
		});
	}

	/** 4-D P4D-13: sitemap 은 껍데기 체인이지만 검색·목록과 한 read-ip 키에 센다. 캐시 적중도 센다(한도가 캐시보다 앞). */
	@Test
	void P4D_13_sitemap_은_검색과_한_read_ip_키에_세고_캐시_적중도_센다() throws Exception {
		withinOneWindow(() -> {
			try (AuthFixture fx = new AuthFixture().startWith(false, "--ondolithj.origin-secret=" + SECRET,
					"--ondolithj.rate-limit.public-read-ip=3")) {
				TestHttp http = fx.http();
				Map<String, String> a = via("203.0.113.20");
				for (int i = 0; i < 3; i++) {
					assertThat(http.get("/api/search?q=word", a).statusCode()).isEqualTo(200);
				}
				tooMany(http.get("/sitemap.xml", a));
				Map<String, String> b = via("203.0.113.21");
				for (int i = 0; i < 3; i++) {
					assertThat(http.get("/sitemap.xml", b).statusCode()).isEqualTo(200);
				}
				tooMany(http.get("/sitemap.xml", b));
				assertThat(http.get("/sitemap.xml", via("203.0.113.22")).statusCode()).isEqualTo(200);
			}
		});
	}

	/** 6-J2: 공개 테마 값(/api/theme-screens)은 검색·목록과 한 read-ip 키에 센다(처리기 맨 앞). */
	@Test
	void P6J2_공개_테마_값은_검색과_한_read_ip_키에_센다() throws Exception {
		withinOneWindow(() -> {
			try (AuthFixture fx = new AuthFixture().startWith(false, "--ondolithj.origin-secret=" + SECRET,
					"--ondolithj.rate-limit.public-read-ip=3")) {
				TestHttp http = fx.http();
				Map<String, String> a = via("203.0.113.30");
				for (int i = 0; i < 3; i++) {
					assertThat(http.get("/api/search?q=word", a).statusCode()).isEqualTo(200);
				}
				tooMany(http.get("/api/theme-screens", a));
				Map<String, String> b = via("203.0.113.31");
				for (int i = 0; i < 3; i++) {
					assertThat(http.get("/api/theme-screens", b).statusCode()).isEqualTo(200);
				}
				tooMany(http.get("/api/search?q=word", b));
				assertThat(http.get("/api/theme-screens", via("203.0.113.32")).statusCode()).isEqualTo(200);
			}
		});
	}

	/** 홈(/api/home)은 같은 「읽을 수 있는 공개 글」 질의를 돌리므로 검색·목록과 한 read-ip 키에 센다(처리기 맨 앞). */
	@Test
	void 홈은_검색과_한_read_ip_키에_센다() throws Exception {
		withinOneWindow(() -> {
			try (AuthFixture fx = new AuthFixture().startWith(false, "--ondolithj.origin-secret=" + SECRET,
					"--ondolithj.rate-limit.public-read-ip=3")) {
				TestHttp http = fx.http();
				Map<String, String> a = via("203.0.113.40");
				for (int i = 0; i < 3; i++) {
					assertThat(http.get("/api/search?q=word", a).statusCode()).isEqualTo(200);
				}
				tooMany(http.get("/api/home", a));
				Map<String, String> b = via("203.0.113.41");
				for (int i = 0; i < 3; i++) {
					assertThat(http.get("/api/home", b).statusCode()).isEqualTo(200);
				}
				tooMany(http.get("/api/home", b));
				tooMany(http.get("/api/search?q=word", b));
				assertThat(http.get("/api/home", via("203.0.113.42")).statusCode()).isEqualTo(200);
			}
		});
	}

	@Test
	void P4B_4_글_작성은_IP_분당_한도이고_404_403_은_세지_않고_422_와_201_은_센다() throws Exception {
		withinOneWindow(() -> {
			try (AuthFixture fx = new AuthFixture().startWith(false, "--ondolithj.rate-limit.post-ip=2")) {
				BoardMediaApiTest.board(fx, "ip-post", BoardMediaApiTest.PUBLIC);
				Login a = BoardMediaApiTest.login(fx);
				Login b = BoardMediaApiTest.login(fx);
				assertThat(a.http().post("/api/boards/no-such/posts", POST).statusCode()).isEqualTo(404);
				fx.sql("DELETE FROM settings WHERE key = ?", BoardMediaApiTest.VERIFY);
				fx.sql("UPDATE users SET email_verified_at = NULL WHERE id = ?", b.id());
				assertThat(b.http().post("/api/boards/ip-post/posts", POST).statusCode()).isEqualTo(403);
				fx.sql("UPDATE users SET email_verified_at = now() WHERE id = ?", b.id());
				assertThat(a.http().post("/api/boards/ip-post/posts", "{\"title\":\"\",\"body_html\":\"<p>본문</p>\"}").statusCode())
					.isEqualTo(422);
				assertThat(a.http().post("/api/boards/ip-post/posts", POST).statusCode()).isEqualTo(201);
				long rows = count(fx, "SELECT count(*) FROM posts");
				// 다른 계정이라도 같은 IP 다
				tooMany(b.http().post("/api/boards/ip-post/posts", POST));
				assertThat(count(fx, "SELECT count(*) FROM posts")).isEqualTo(rows);
			}
		});
	}

	/** 6-C: 숨은 칸을 채운 글(422)도 post-ip 를 쓴다 — 검사가 한도 뒤다. 두 번 뒤의 정상 글은 429 이고 행이 없다. */
	@Test
	void P6C_숨은_칸을_채운_글도_IP_분당_한도를_쓴다() throws Exception {
		withinOneWindow(() -> {
			try (AuthFixture fx = new AuthFixture().startWith(false, "--ondolithj.rate-limit.post-ip=2")) {
				BoardMediaApiTest.board(fx, "ip-trap", BoardMediaApiTest.PUBLIC);
				Login a = BoardMediaApiTest.login(fx);
				long rows = count(fx, "SELECT count(*) FROM posts");
				String trap = "{\"title\":\"제목\",\"body_html\":\"<p>본문</p>\",\"website-url\":\"http://spam.example/\"}";
				for (int i = 0; i < 2; i++) {
					assertThat(a.http().post("/api/boards/ip-trap/posts", trap).statusCode()).isEqualTo(422);
				}
				tooMany(a.http().post("/api/boards/ip-trap/posts", POST));
				assertThat(count(fx, "SELECT count(*) FROM posts")).isEqualTo(rows);
			}
		});
	}

	/** 1바이트씩 끝없이 보내다 읽기 시한(1초)의 408 로 끝나는 올리기. 201 이 아니다(408 이거나, 아직 보내는 중이라 연결 끊김). */
	static void timesOut(CompletableFuture<HttpResponse<String>> pending, AtomicBoolean stop) throws Exception {
		try {
			assertThat(pending.get(15, TimeUnit.SECONDS).statusCode()).isEqualTo(408);
		}
		catch (ExecutionException e) {
			// 보내는 중에 서버가 408 을 내고 닫았다
		}
		finally {
			stop.set(true);
		}
	}

	@Test
	void P4B_5_같은_IP_의_두_계정이_첨부_사진_408_을_한_번씩_받으면_셋째_계정의_올리기는_429() throws Exception {
		try (AuthFixture fx = new AuthFixture().startWith(false, "--ondolithj.rate-limit.upload-ip-per-hour=20",
				"--ondolithj.attachments.read-limit=PT1S", "--ondolithj.media.read-limit=PT1S", "--ondolithj.media.wait=PT0S")) {
			AttachmentsApiTest.board(fx, "ip-up", BoardMediaApiTest.PUBLIC);
			Login a = BoardMediaApiTest.login(fx);
			Login b = BoardMediaApiTest.login(fx);
			Login c = BoardMediaApiTest.login(fx);
			UUID p = AttachmentsApiTest.post(a.http(), "ip-up");
			// IP 키: A 의 첨부 408 = 1 + 9, B 의 사진 408 = 1 + 9 — 한도 20 에 닿는다
			AtomicBoolean stopA = new AtomicBoolean();
			timesOut(a.http().sendStream("POST", AttachmentsApiTest.path("ip-up", p), "text/plain",
					() -> AttachmentsApiTest.drip(stopA), true, "X-File-Name: a.txt"), stopA);
			AtomicBoolean stopB = new AtomicBoolean();
			timesOut(b.http().sendStream("POST", BoardMediaApiTest.path("ip-up"), "image/png", () -> AttachmentsApiTest.drip(stopB),
					true), stopB);
			tooMany(BoardMediaApiTest.photo(c.http(), "ip-up", "image/png", png(4, 4)));
		}
	}

	@Test
	void P4B_5_올리기_IP_키는_계정_키의_상한_1만을_먹지_않는다() throws Exception {
		try (AuthFixture fx = new AuthFixture().start(false)) {
			AttachmentsApiTest.board(fx, "ip-cap", BoardMediaApiTest.PUBLIC);
			Login a = BoardMediaApiTest.login(fx);
			RateLimiter uploads = fx.ctx.getBean("uploadLimiter", RateLimiter.class);
			for (int i = 0; i < 9_999; i++) {
				uploads.hit("fill:" + i, 1);
			}
			// 남은 자리 하나는 이 계정의 키 몫이다 — IP 키가 같은 지도에 들면 429
			HttpResponse<String> r = BoardMediaApiTest.photo(a.http(), "ip-cap", "image/png", png(4, 4));
			assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
		}
	}

	@Test
	void P4B_9_첨부_본문_읽기는_동시에_8개까지이고_아홉째는_본문_전에_503() throws Exception {
		try (AuthFixture fx = new AuthFixture().start(false)) {
			AttachmentsApiTest.board(fx, "ip-many", BoardMediaApiTest.PUBLIC);
			Login m = BoardMediaApiTest.login(fx);
			UUID p = AttachmentsApiTest.post(m.http(), "ip-many");
			String path = AttachmentsApiTest.path("ip-many", p);
			AtomicBoolean stop = new AtomicBoolean();
			List<CompletableFuture<HttpResponse<String>>> slow = new ArrayList<>();
			try {
				for (int i = 0; i < 8; i++) {
					slow.add(m.http().sendStream("POST", path, "text/plain", () -> AttachmentsApiTest.drip(stop), true,
							"X-File-Name: a.txt"));
				}
				AttachmentsApiTest.await(() -> {
					try {
						return AttachmentsApiTest.ups(fx) == 8;
					}
					catch (IOException e) {
						throw new UncheckedIOException(e);
					}
				}, "느린 첨부 8개가 본문을 읽는 중");
				String[] head = with(auth(m.http(), true), "Content-Type: text/plain", "X-File-Name: b.txt", "Content-Length: 10");
				assertThat(m.http().headersOnly("POST", path, head)).isEqualTo(503);
			}
			finally {
				stop.set(true);
			}
			for (CompletableFuture<HttpResponse<String>> f : slow) {
				assertThat(f.get(20, TimeUnit.SECONDS).statusCode()).isEqualTo(201);
			}
			assertThat(AttachmentsApiTest.upload(m.http(), "ip-many", p, "text/plain", "c.txt", AttachmentsApiTest.text("c"))
				.statusCode()).isEqualTo(201);
			Object controller = AopTestUtils.getUltimateTargetObject(fx.ctx.getBean(AttachmentsController.class));
			assertThat(((Semaphore) ReflectionTestUtils.getField(controller, "reading")).availablePermits()).isEqualTo(8);
		}
	}
}
