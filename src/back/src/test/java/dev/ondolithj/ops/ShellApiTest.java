package dev.ondolithj.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.ondolithj.Launcher;
import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.mail.MailLinks;
import dev.ondolithj.shared.SecurityConfig;
import dev.ondolithj.shared.SiteMode;
import java.io.ByteArrayInputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilderFactory;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.info.BuildProperties;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.HtmlUtils;
import org.w3c.dom.NodeList;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 공개 HTML 껍데기(4-D 스펙 P4D-1·4·5·7). 실제 운영 컨텍스트 + 루프백 가짜 S3 로 본다. */
@ExtendWith(OutputCaptureExtension.class)
class ShellApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper JSON = JsonMapper.builder().build();

	static final String SITE = "껍데기 사이트";

	/** 제목·이름·설명에 넣는 공격 글자(P4D-3). 끝의 U+0001 은 제어 문자다 — 공백이 되어야 한다. */
	static final String ATTACK = "</title><script>x()</script>\"><img src=x onerror=x()>'&amp;&gt;</script><script>x()</script>"
			+ "<!--$1$\\\u2028\u2029\u0001끝";

	static FakeS3 s3;

	/** cms 사이트. site-url 은 AuthFixture 의 http://site.ondolith.test 다. */
	static AuthFixture f;

	/** shop 사이트. site-url 에 userinfo·경로·쿼리·조각을 넣는다(P4D-4) — 기준은 https://ex.test:8443 이어야 한다. */
	static AuthFixture shop;

	static UUID visible, hidden, secret, members, cover, cut, emoji, counted, productImage;

	@BeforeAll
	static void start() throws Exception {
		s3 = new FakeS3();
		f = new AuthFixture();
		// 질의 수를 세려고 pg_stat_statements 를 올린다(StorefrontApiTest 와 같다)
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		f.start(false, "--ondolithj.shell-url=" + s3.base());
		f.sql("CREATE EXTENSION pg_stat_statements");
		shop = new AuthFixture().startShop(false, "--ondolithj.shell-url=" + s3.base(),
				"--ondolithj.site-url=https://u:p@ex.test:8443/x?y#z");
		for (AuthFixture x : List.of(f, shop)) {
			x.sql("INSERT INTO settings (key, value) VALUES ('site.name', ?) ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value", SITE);
		}
		page("about", "소개", "<p>소개 본문 글자</p>", "published");
		page("p-draft", "초안표지", "<p>초안본문표지</p>", "draft");
		page("evil", ATTACK, "<p>" + HtmlUtils.htmlEscape(ATTACK.replace("\u0001", "")) + "</p>", "published");
		UUID pub = board("b-pub", "공개게시판", "anonymous", "member");
		UUID mem = board("b-mem", "회원게시판표지", "member");
		// 익명이 읽는 다른 게시판 — 글은 자기 게시판의 슬러그로만 열린다(주소 묶음, BoardReadMatrixTest 「다른 슬러그」)
		board("b-pub2", "공개게시판둘", "anonymous");
		cover = UUID.randomUUID();
		f.sql("INSERT INTO media (id, stored_path, mime_type, width, height, byte_size) VALUES (?, ?, 'image/png', 1, 1, 1)", cover,
				"media/2026/12/" + cover);
		visible = post(pub, "보이는글", "보이는 본문 글자", "published", false);
		f.sql("UPDATE posts SET cover_media_id = ? WHERE id = ?", cover, visible);
		hidden = post(pub, "숨긴글표지", "숨긴본문표지", "hidden", false);
		secret = post(pub, "비밀글표지", "비밀본문표지", "published", true);
		members = post(mem, "회원글표지", "회원본문표지", "published", false);
		// 158~161째 자리의 & · <, 160째 자리에 걸친 이모지(P4D-3)
		cut = post(pub, "자르기", "a".repeat(158) + "&<z" + "b".repeat(10), "published", false);
		emoji = post(pub, "이모지", "a".repeat(159) + "😀zz", "published", false);
		counted = post(pub, "조회수", "조회수 본문", "published", false);
		// cms 에 남은 상품 행 — cms 에는 상점 경로가 없다
		f.sql("INSERT INTO products (slug, name, base_price, is_visible) VALUES ('cms-prod', 'cms상품표지', 100, true)");

		UUID ok = product("pr-ok", "보이는 상품", "상품 설명 글자", 10000, true);
		variant(ok, "{\"c\":\"a\"}", 0, 0, true);
		variant(ok, "{\"c\":\"b\"}", 500, 3, true);
		// 판매 중지 조합이 더 싸다 — 최저가에 들면 안 된다
		variant(ok, "{\"c\":\"z\"}", -9000, 5, false);
		productImage = UUID.randomUUID();
		shop.sql("INSERT INTO product_images (id, product_id, stored_path, mime_type, width, height, byte_size) "
				+ "VALUES (?, ?, ?, 'image/png', 1, 1, 1)", productImage, ok, "products/2026/12/" + productImage);
		UUID stopped = product("pr-stopped", "중지 상품", "중지 설명", 7777, true);
		variant(stopped, "{}", 0, 5, false);
		UUID gone = product("pr-hidden", "숨긴상품표지", "숨긴상품설명표지", 100, false);
		variant(gone, "{}", 0, 5, true);
		UUID evil = product("pr-evil", ATTACK, ATTACK, 100, true);
		variant(evil, "{}", 0, 1, true);
		shop.sql("INSERT INTO categories (name, slug) VALUES ('분류 하나', 'c-one')");
	}

	@AfterAll
	static void stop() {
		f.close();
		shop.close();
		s3.close();
	}

	static void page(String slug, String title, String html, String status) throws Exception {
		f.sql("INSERT INTO pages (slug, title, body_html, status) VALUES (?, ?, ?, ?)", slug, title, html, status);
	}

	/** 게시판과 post.read 범위 행(역할 키). */
	static UUID board(String slug, String name, String... readers) throws Exception {
		UUID id = one(f, "INSERT INTO boards (slug, name) VALUES (?, ?) RETURNING id", slug, name);
		for (String role : readers) {
			f.sql("INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT r.id, p.id, ? FROM roles r, permissions p "
					+ "WHERE r.key = ? AND p.key = 'post.read'", id, role);
		}
		return id;
	}

	static UUID post(UUID board, String title, String body, String status, boolean secret) throws Exception {
		return one(f, "INSERT INTO posts (board_id, title, body, body_html, status, is_secret) VALUES (?, ?, ?, ?, ?, ?) RETURNING id", board,
				title, body, "<p>" + HtmlUtils.htmlEscape(body) + "</p>", status, secret);
	}

	static UUID product(String slug, String name, String description, int price, boolean visible) throws Exception {
		return one(shop, "INSERT INTO products (slug, name, description, base_price, is_visible) VALUES (?, ?, ?, ?, ?) RETURNING id", slug,
				name, description, price, visible);
	}

	static void variant(UUID product, String options, int delta, int stock, boolean visible) throws Exception {
		shop.sql("INSERT INTO product_variants (product_id, option_values, price_delta, stock, is_visible) VALUES (?, ?::jsonb, ?, ?, ?)",
				product, options, delta, stock, visible);
	}

	static UUID one(AuthFixture x, String sql, Object... params) throws Exception {
		try (var c = x.db(); var s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getObject(1, UUID.class);
			}
		}
	}

	static TestHttp admin() throws Exception {
		String email = "shell" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, "operator");
		return f.loginAs(email);
	}

	static HttpResponse<byte[]> get(TestHttp http, String path) throws Exception {
		return http.bytes("GET", path);
	}

	static String body(HttpResponse<byte[]> r) {
		return new String(r.body(), StandardCharsets.UTF_8);
	}

	/** Date 를 뺀 머리(이름 소문자). 「몸이 같다」는 상태·이 머리·몸 바이트 비교다(스펙 2절). */
	static Map<String, List<String>> headers(HttpResponse<?> r) {
		Map<String, List<String>> m = new TreeMap<>();
		r.headers().map().forEach((k, v) -> {
			if (!k.equalsIgnoreCase("date")) {
				m.put(k.toLowerCase(java.util.Locale.ROOT), v);
			}
		});
		return m;
	}

	static void same(HttpResponse<byte[]> a, HttpResponse<byte[]> b) {
		assertThat(b.statusCode()).isEqualTo(a.statusCode());
		assertThat(headers(b)).isEqualTo(headers(a));
		assertThat(b.body()).isEqualTo(a.body());
	}

	/** vite.config.ts 의 `const CSP =` 문장의 따옴표 조각을 이어 붙인 값 + frame-ancestors(PD-9). 시험이 그 파일을 읽는다. */
	static String viteCsp() throws Exception {
		String src = Files.readString(Path.of("../front/vite.config.ts"));
		int at = src.indexOf("const CSP =");
		String stmt = src.substring(at, src.indexOf(";\n", at));
		StringBuilder csp = new StringBuilder();
		Matcher m = Pattern.compile("\"([^\"]*)\"").matcher(stmt);
		while (m.find()) {
			csp.append(m.group(1));
		}
		assertThat(csp.toString()).startsWith("default-src 'self'").contains("style-src-attr 'none'");
		return csp + "; frame-ancestors 'none'";
	}

	static String version() {
		BuildProperties b = f.ctx.getBeanProvider(BuildProperties.class).getIfAvailable();
		return b == null ? "dev" : b.getVersion();
	}

	static long[] sessions() throws Exception {
		try (var c = f.db(); ResultSet r = c.createStatement()
			.executeQuery("SELECT count(*), coalesce(sum(last_access_time), 0), coalesce(sum(expiry_time), 0) FROM spring_session")) {
			r.next();
			return new long[] { r.getLong(1), r.getLong(2), r.getLong(3) };
		}
	}

	// ---- P4D-1 체인

	@Test
	void P4D_1_껍데기_응답의_머리와_쿠키() throws Exception {
		HttpResponse<byte[]> r = get(f.http(), "/login");
		assertThat(r.statusCode()).isEqualTo(200);
		assertThat(r.headers().firstValue("Content-Type")).hasValue("text/html;charset=UTF-8");
		assertThat(r.headers().firstValue("Content-Security-Policy")).hasValue(viteCsp());
		assertThat(r.headers().firstValue("X-Frame-Options")).hasValue("DENY");
		assertThat(r.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
		assertThat(r.headers().firstValue("Referrer-Policy")).hasValue("strict-origin-when-cross-origin");
		assertThat(r.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
		assertThat(r.headers().allValues("Set-Cookie")).isEmpty();
		HttpResponse<byte[]> missing = get(f.http(), "/a/b");
		assertThat(missing.statusCode()).isEqualTo(404);
		assertThat(missing.headers().firstValue("Content-Security-Policy")).hasValue(viteCsp());
		assertThat(missing.headers().allValues("Set-Cookie")).isEmpty();
	}

	@Test
	void P4D_1_깨진_SESSION_쿠키와_만료된_SESSION_쿠키에도_Set_Cookie_가_없다() throws Exception {
		TestHttp broken = f.http();
		broken.plant("SESSION", "not-a-session");
		HttpResponse<byte[]> r = get(broken, "/login");
		assertThat(r.statusCode()).isEqualTo(200);
		assertThat(r.headers().allValues("Set-Cookie")).isEmpty();

		TestHttp expired = admin();
		f.sql("UPDATE spring_session SET expiry_time = 0 WHERE session_id = ?",
				new String(java.util.Base64.getDecoder().decode(expired.cookie("SESSION")), StandardCharsets.UTF_8));
		HttpResponse<byte[]> e = get(expired, "/login");
		assertThat(e.statusCode()).isEqualTo(200);
		assertThat(e.headers().allValues("Set-Cookie")).isEmpty();
	}

	/** 관리자 쿠키를 붙여도 응답이 익명과 같고 세션 표(행 수·last_access_time·expiry_time)가 그대로다 — 껍데기는 세션을 읽지 않는다. */
	@Test
	void P4D_1_관리자_세션_쿠키를_붙여도_익명과_같고_세션_표가_그대로다() throws Exception {
		TestHttp admin = admin();
		Thread.sleep(50);
		long[] before = sessions();
		for (String path : List.of("/login", "/admin/users", "/a/b")) {
			same(get(f.http(), path), get(admin, path));
		}
		assertThat(sessions()).containsExactly(before);
	}

	/** 세션 표를 읽는 SELECT 의 호출 수(pg_stat_statements). */
	static long sessionSelects() throws Exception {
		try (var c = f.db(); var s = c.prepareStatement("SELECT coalesce(sum(calls), 0) FROM pg_stat_statements "
				+ "WHERE query ILIKE 'select%spring_session%' AND query NOT ILIKE '%pg_stat_statements%'");
				ResultSet r = s.executeQuery()) {
			r.next();
			return r.getLong(1);
		}
	}

	/** 최종 검토 I-1: SESSION 쿠키(깨진 값·관리자)를 붙여도 껍데기 요청은 세션 표를 읽지 않는다 — 쿠키만으로 DB 질의를 일으키지 못한다. */
	@Test
	void P4D_1_SESSION_쿠키를_붙여도_세션_표를_읽지_않는다() throws Exception {
		TestHttp broken = f.http();
		broken.plant("SESSION", "bm90LWEtc2Vzc2lvbg==");
		TestHttp admin = admin();
		long before = sessionSelects();
		for (TestHttp http : List.of(broken, admin)) {
			for (String path : List.of("/a/b/c", "/about", "/login")) {
				for (int i = 0; i < 3; i++) {
					get(http, path);
				}
			}
		}
		assertThat(sessionSelects() - before).isZero();
	}

	@Test
	void P4D_1_API_는_지금_체인_그대로다() throws Exception {
		HttpResponse<String> health = f.http().get("/api/health");
		assertThat(health.headers().firstValue("Content-Security-Policy")).hasValue(SecurityConfig.API_CSP);
		TestHttp http = f.http();
		for (HttpResponse<String> r : List.of(http.get("/api/nothing"), http.post("/api/nothing", "{}"))) {
			assertThat(r.statusCode()).isEqualTo(404);
			assertThat(r.headers().firstValue("Content-Type")).hasValueSatisfying(v -> assertThat(v).contains("problem+json"));
			assertThat(r.headers().firstValue("Content-Security-Policy")).hasValue(SecurityConfig.API_CSP);
		}
	}

	@Test
	void P4D_1_껍데기_경로의_POST_는_지금_체인을_탄다() throws Exception {
		HttpResponse<String> r = f.http().postRaw("/login", "{}");
		assertThat(r.statusCode()).isEqualTo(403);
		assertThat(r.headers().firstValue("Content-Type")).hasValueSatisfying(v -> assertThat(v).contains("problem+json"));
		assertThat(r.headers().firstValue("Content-Security-Policy")).hasValue(SecurityConfig.API_CSP);
	}

	// ---- P4D-5 404·경계

	@Test
	void P4D_5_404_껍데기는_noindex_이고_몸이_서로_같고_요청_경로가_없다() throws Exception {
		List<String> paths = List.of("/no-such", "/favicon.ico", "/a/b/c", "/board/none", "/board/x/not-uuid", "/shop/p/x", "/static",
				"/shop", "/shop/c/x");
		HttpResponse<byte[]> first = get(f.http(), paths.get(0));
		assertThat(first.statusCode()).isEqualTo(404);
		assertThat(first.headers().firstValue("Content-Type")).hasValue("text/html;charset=UTF-8");
		assertThat(body(first)).contains("<title>찾을 수 없습니다</title>").contains("<meta name=\"robots\" content=\"noindex\">");
		for (String p : paths) {
			HttpResponse<byte[]> r = get(f.http(), p);
			same(first, r);
			assertThat(body(r)).as(p).doesNotContain(p);
		}
	}

	@Test
	void P4D_5_API_의_404_는_Problem_Details_그대로다() throws Exception {
		for (String p : List.of("/api", "/api/nothing", "/api/admin/nothing", "/%61pi/nothing")) {
			HttpResponse<String> r = f.http().get(p);
			assertThat(r.statusCode()).as(p).isEqualTo(404);
			assertThat(r.headers().firstValue("Content-Type")).as(p).hasValueSatisfying(v -> assertThat(v).contains("problem+json"));
		}
	}

	@Test
	void P4D_5_API_한_마디는_리소스_처리기와_같은_Problem_Details() throws Exception {
		HttpResponse<String> r = f.http().get("/api");
		assertThat(r.statusCode()).isEqualTo(404);
		JsonNode p = JSON.readTree(r.body());
		assertThat(p.get("detail").asString()).isEqualTo("No static resource api.");
		assertThat(p.get("instance").asString()).isEqualTo("/api");
		assertThat(r.headers().firstValue("Content-Security-Policy")).hasValue(SecurityConfig.API_CSP);
	}

	@Test
	void P4D_5_앱_경로는_200_에_noindex_와_사이트_이름_제목() throws Exception {
		for (String p : List.of("/login", "/admin/users", "/admin", "/orders/x", "/exchange/success", "/board/free/write", "/me/password")) {
			HttpResponse<byte[]> r = get(f.http(), p);
			assertThat(r.statusCode()).as(p).isEqualTo(200);
			assertThat(body(r)).as(p).contains("<title>껍데기 사이트</title>").contains("<meta name=\"robots\" content=\"noindex\">")
				.doesNotContain("rel=\"canonical\"").doesNotContain("og:url").doesNotContain("name=\"description\"");
		}
	}

	@Test
	void P4D_5_설치_컨텍스트의_문서_경로는_Problem_Details_404_그대로다(@TempDir Path dir) throws Exception {
		try (ConfigurableApplicationContext install = Launcher.startInstall(dir.resolve("ondolith-j.properties"), "--server.port=0")) {
			TestHttp http = TestHttp.of(install);
			for (String p : List.of("/", "/a/b", "/login")) {
				HttpResponse<String> r = http.get(p);
				assertThat(r.statusCode()).as(p).isEqualTo(404);
				assertThat(r.headers().firstValue("Content-Type")).as(p).hasValueSatisfying(v -> assertThat(v).contains("problem+json"));
			}
		}
	}

	// ---- P4D-7 가져오기(컨텍스트)

	@Test
	void P4D_7_a_가져오는_주소는_요청과_관계없이_판별_경로다() throws Exception {
		try (FakeS3 other = new FakeS3()) {
			String to = "http://127.0.0.1:" + other.port() + "/";
			for (String p : List.of("/login?next=" + to, "/orders/x?u=" + to, "/a/b?u=" + to, "/board/b-pub/" + visible + "?u=" + to,
					"/about?next=" + to)) {
				assertThat(get(f.http(), p).statusCode()).as(p).isIn(200, 404);
			}
			assertThat(other.seen).isEmpty();
		}
		assertThat(s3.seen).isNotEmpty().extracting(FakeS3.Seen::path).containsOnly("/assets/t/" + version() + "/index.html");
	}

	@Test
	void P4D_7_k_주소가_없으면_WARN_한_줄이고_문서는_503(CapturedOutput out) throws Exception {
		try (ConfigurableApplicationContext ctx = Launcher.startRunning(f.config, "--server.port=0", "--server.address=127.0.0.1")) {
			TestHttp http = TestHttp.of(ctx);
			for (String p : List.of("/", "/login", "/a/b")) {
				assertThat(http.get(p).statusCode()).as(p).isEqualTo(503);
			}
		}
		assertThat(out.getAll().split("ondolithj.shell-url 이 없어", -1)).hasSize(2);
	}

	@Test
	void P4D_7_j_나쁜_주소면_기동이_멈추고_예외와_로그에_값이_없다(CapturedOutput out) {
		String bad = "http://bad-host.example.test/assets/t/";
		assertThatThrownBy(() -> Launcher.startRunning(f.config, "--server.port=0", "--server.address=127.0.0.1",
				"--ondolithj.shell-url=" + bad).close())
			.satisfies(e -> {
				List<String> chain = new ArrayList<>();
				for (Throwable t = e; t != null; t = t.getCause()) {
					chain.add(String.valueOf(t.getMessage()));
				}
				assertThat(String.join("\n", chain)).contains("ondolithj.shell-url").doesNotContain("bad-host");
			});
		assertThat(out.getAll()).contains("ondolithj.shell-url").doesNotContain("bad-host");
	}

	// ---- P4D-2 공개 판정

	static Document doc(HttpResponse<byte[]> r) {
		return Jsoup.parse(body(r));
	}

	static String metaContent(Document d, String selector) {
		Element e = d.selectFirst(selector);
		return e == null ? null : e.attr("content");
	}

	static JsonNode ld(HttpResponse<byte[]> r) {
		Element e = doc(r).selectFirst("script[type=application/ld+json]");
		return e == null ? null : JSON.readTree(e.data());
	}

	/** 비공개 대상은 익명·관리자 모두 한 번도 없던 대상과 상태·머리·몸이 같고, 몸에 그 대상의 표지 글자가 없다. */
	@Test
	void P4D_2_비공개_대상은_없던_대상과_바이트까지_같은_404() throws Exception {
		TestHttp admin = admin();
		HttpResponse<byte[]> never = get(f.http(), "/never-page");
		assertThat(never.statusCode()).isEqualTo(404);
		Map<String, String> targets = new java.util.LinkedHashMap<>();
		targets.put("/p-draft", "초안");
		targets.put("/board/b-pub/" + hidden, "숨긴");
		targets.put("/board/b-pub/" + secret, "비밀");
		targets.put("/board/b-mem", "회원게시판");
		targets.put("/board/b-mem/" + members, "회원");
		targets.put("/board/b-pub2/" + visible, "보이는");
		targets.put("/board/never-board/" + UUID.randomUUID(), "never");
		targets.put("/board/b-pub/" + UUID.randomUUID(), "never");
		targets.put("/shop/p/cms-prod", "cms상품");
		targets.put("/shop", "상품");
		targets.put("/About", "About");
		targets.put("/" + "a".repeat(101), "aaaa");
		targets.put("/board/b-pub/not-a-uuid", "not-a-uuid");
		targets.put("/board/b-pub/" + visible.toString().substring(1), "never");
		for (var t : targets.entrySet()) {
			for (TestHttp who : List.of(f.http(), admin)) {
				HttpResponse<byte[]> r = get(who, t.getKey());
				same(never, r);
				assertThat(body(r)).as(t.getKey()).doesNotContain(t.getValue());
			}
		}
		TestHttp shopAdmin = shopAdmin();
		HttpResponse<byte[]> noProduct = get(shop.http(), "/shop/p/never");
		for (TestHttp who : List.of(shop.http(), shopAdmin)) {
			HttpResponse<byte[]> r = get(who, "/shop/p/pr-hidden");
			same(noProduct, r);
			assertThat(body(r)).doesNotContain("숨긴상품");
		}
		// 판매 중지 조합만 있는 상품은 보이지만 가격·재고가 없다
		HttpResponse<byte[]> stopped = get(shop.http(), "/shop/p/pr-stopped");
		assertThat(stopped.statusCode()).isEqualTo(200);
		assertThat(body(stopped)).doesNotContain("7777").doesNotContain("Offer");
	}

	static TestHttp shopAdmin() throws Exception {
		String email = "shell-shop" + SEQ.incrementAndGet() + "@ondolith.test";
		shop.user(email, "operator");
		return shop.loginAs(email);
	}

	/** 같은 대상의 익명 API 와 대조한다: 상태가 같고, 200 이면 제목·설명·최저가·재고 상태가 API 값과 같다. */
	@Test
	void P4D_2_같은_대상의_익명_API_와_상태와_값이_같다() throws Exception {
		record Pair(AuthFixture x, String shell, String api) {
		}
		List<Pair> pairs = List.of(new Pair(f, "/about", "/api/pages/about"), new Pair(f, "/p-draft", "/api/pages/p-draft"),
				new Pair(f, "/board/b-pub", "/api/boards/b-pub"), new Pair(f, "/board/b-mem", "/api/boards/b-mem"),
				new Pair(f, "/board/b-pub/" + visible, "/api/boards/b-pub/posts/" + visible),
				new Pair(f, "/board/b-pub/" + hidden, "/api/boards/b-pub/posts/" + hidden),
				new Pair(f, "/board/b-pub/" + secret, "/api/boards/b-pub/posts/" + secret),
				new Pair(f, "/board/b-mem/" + members, "/api/boards/b-mem/posts/" + members),
				new Pair(shop, "/shop/p/pr-ok", "/api/shop/products/pr-ok"), new Pair(shop, "/shop/p/pr-stopped", "/api/shop/products/pr-stopped"),
				new Pair(shop, "/shop/p/pr-hidden", "/api/shop/products/pr-hidden"),
				new Pair(shop, "/shop/c/c-one", "/api/shop/products?category=c-one"),
				new Pair(shop, "/shop/c/never", "/api/shop/products?category=never"));
		for (Pair p : pairs) {
			HttpResponse<byte[]> shell = get(p.x().http(), p.shell());
			HttpResponse<String> api = p.x().http().get(p.api());
			assertThat(shell.statusCode()).as(p.shell()).isEqualTo(api.statusCode()).isIn(200, 404);
			if (api.statusCode() != 200) {
				continue;
			}
			JsonNode a = JSON.readTree(api.body());
			String title = a.has("title") ? a.get("title").asString()
					: a.has("items") ? a.at("/category/name").asString() : a.get("name").asString();
			Document d = doc(shell);
			assertThat(d.selectFirst("title").wholeText()).as(p.shell()).isEqualTo(title + " – " + SITE);
			assertThat(metaContent(d, "meta[property=og:title]")).as(p.shell()).isEqualTo(title);
			if (a.has("body_html")) {
				assertThat(metaContent(d, "meta[name=description]")).isEqualTo(Jsoup.parse(a.get("body_html").asString()).text());
			}
			if (a.has("variants")) {
				assertThat(metaContent(d, "meta[name=description]")).isEqualTo(a.get("description").asString());
				JsonNode offers = ld(shell).get("offers");
				List<Long> prices = new ArrayList<>();
				boolean inStock = false;
				for (JsonNode v : a.get("variants")) {
					prices.add(v.get("price").asLong());
					inStock |= v.get("stock").asInt() > 0;
				}
				if (prices.isEmpty()) {
					assertThat(offers).as(p.shell()).isNull();
				}
				else {
					assertThat(offers.get("price").asLong()).isEqualTo(prices.stream().mapToLong(Long::longValue).min().orElseThrow());
					assertThat(offers.get("availability").asString())
						.isEqualTo(inStock ? "https://schema.org/InStock" : "https://schema.org/OutOfStock");
					assertThat(offers.get("priceCurrency").asString()).isEqualTo("KRW");
				}
			}
		}
	}

	/** 껍데기 처리기는 요청자를 보지 않는다 — 매개변수는 경로 변수 String 뿐이다(Actor·Principal·세션·요청 없음). */
	@Test
	void P4D_2_껍데기_처리기의_매개변수는_경로_변수_String_뿐이다() {
		List<Method> handlers = Arrays.stream(ShellController.class.getDeclaredMethods())
			.filter(m -> m.isAnnotationPresent(GetMapping.class)).toList();
		assertThat(handlers).hasSizeGreaterThanOrEqualTo(8);
		for (Method m : handlers) {
			for (Parameter p : m.getParameters()) {
				assertThat(p.getType()).as(m.getName()).isEqualTo(String.class);
				assertThat(p.isAnnotationPresent(PathVariable.class)).as(m.getName()).isTrue();
			}
		}
	}

	// ---- P4D-3 이스케이프·끼워 넣기

	static void outsideIsShell(String html) {
		String s = FakeS3.SHELL;
		assertThat(html).startsWith(s.substring(0, s.indexOf("<title>") + "<title>".length()));
		assertThat(html.substring(html.indexOf("</title>"))).startsWith(s.substring(s.indexOf("</title>"), s.indexOf("</head>")));
		assertThat(html).endsWith(s.substring(s.indexOf("</head>")));
	}

	@Test
	void P4D_3_제목과_속성은_원래_값으로_읽히고_태그가_생기지_않는다() throws Exception {
		String expected = ATTACK.replace("\u0001", " ");
		HttpResponse<byte[]> r = get(f.http(), "/evil");
		assertThat(r.statusCode()).isEqualTo(200);
		Document d = doc(r);
		assertThat(d.select("title")).hasSize(1);
		assertThat(d.selectFirst("title").wholeText()).isEqualTo(expected + " – " + SITE);
		assertThat(metaContent(d, "meta[property=og:title]")).isEqualTo(expected);
		assertThat(metaContent(d, "meta[name=description]")).isEqualTo(ATTACK.replace("\u0001", ""));
		assertThat(d.select("script")).hasSize(1);
		assertThat(d.select("img")).isEmpty();
		outsideIsShell(body(r));
	}

	@Test
	void P4D_3_JSON_LD_에는_다섯_글자가_없고_읽으면_원래_값이다() throws Exception {
		String expected = ATTACK.replace("\u0001", " ");
		HttpResponse<byte[]> r = get(shop.http(), "/shop/p/pr-evil");
		assertThat(r.statusCode()).isEqualTo(200);
		Document d = doc(r);
		assertThat(d.select("script")).hasSize(2);
		assertThat(d.select("script[type=application/ld+json]")).hasSize(1);
		assertThat(d.select("img")).isEmpty();
		assertThat(d.selectFirst("title").wholeText()).isEqualTo(expected + " – " + SITE);
		String raw = d.selectFirst("script[type=application/ld+json]").data();
		for (String c : List.of("<", ">", "&", "\u2028", "\u2029")) {
			assertThat(raw).as(c).doesNotContain(c);
		}
		JsonNode ld = JSON.readTree(raw);
		assertThat(ld.get("name").asString()).isEqualTo(expected);
		assertThat(ld.get("description").asString()).isEqualTo(expected);
		outsideIsShell(body(r));
	}

	@Test
	void P4D_3_설명은_코드_포인트로_자른_뒤_이스케이프한다() throws Exception {
		Document c = doc(get(f.http(), "/board/b-pub/" + cut));
		assertThat(metaContent(c, "meta[name=description]")).isEqualTo("a".repeat(158) + "&<");
		assertThat(metaContent(c, "meta[property=og:description]")).isEqualTo("a".repeat(158) + "&<");
		String e = metaContent(doc(get(f.http(), "/board/b-pub/" + emoji)), "meta[name=description]");
		assertThat(e).isEqualTo("a".repeat(159) + "😀");
		assertThat(e.chars().filter(ch -> Character.isSurrogate((char) ch)).count()).isEqualTo(2);
	}

	// ---- P4D-4 주소

	@Test
	void P4D_4_주소는_site_url_의_origin_과_DB_경로이고_요청_머리를_읽지_않는다() throws Exception {
		Map<String, String> evil = Map.of("Host", "evil.example", "X-Forwarded-Host", "evil.example", "X-Forwarded-Proto", "http",
				"Forwarded", "host=evil.example;proto=https");
		HttpResponse<String> post = f.http().get("/board/b-pub/" + visible, evil);
		Document d = Jsoup.parse(post.body());
		String url = "http://site.ondolith.test/board/b-pub/" + visible;
		assertThat(d.selectFirst("link[rel=canonical]").attr("href")).isEqualTo(url);
		assertThat(metaContent(d, "meta[property=og:url]")).isEqualTo(url);
		assertThat(metaContent(d, "meta[property=og:image]")).isEqualTo("http://site.ondolith.test/api/media/" + cover);
		assertThat(metaContent(d, "meta[property=og:type]")).isEqualTo("article");
		assertThat(post.body()).doesNotContain("evil.example");
		Document about = Jsoup.parse(f.http().get("/%61bout").body());
		assertThat(about.selectFirst("link[rel=canonical]").attr("href")).isEqualTo("http://site.ondolith.test/about");

		HttpResponse<String> product = shop.http().get("/shop/p/pr-ok", evil);
		Document p = Jsoup.parse(product.body());
		String purl = "https://ex.test:8443/shop/p/pr-ok";
		assertThat(p.selectFirst("link[rel=canonical]").attr("href")).isEqualTo(purl);
		assertThat(metaContent(p, "meta[property=og:image]")).isEqualTo("https://ex.test:8443/api/shop/images/" + productImage);
		JsonNode ld = JSON.readTree(p.selectFirst("script[type=application/ld+json]").data());
		assertThat(ld.get("url").asString()).isEqualTo(purl);
		assertThat(ld.at("/image/0").asString()).isEqualTo("https://ex.test:8443/api/shop/images/" + productImage);
		assertThat(product.body()).doesNotContain("evil.example").doesNotContain("u:p").doesNotContain("/x?y");
	}

	@Test
	void 홈은_사이트_이름과_WebSite_JSON_LD_상호가_있으면_Organization() throws Exception {
		shop.sql("INSERT INTO settings (key, value) VALUES ('business.name', '상호 표지') ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value");
		for (String path : List.of("/", "/index.html")) {
			HttpResponse<byte[]> r = get(shop.http(), path);
			assertThat(r.statusCode()).isEqualTo(200);
			Document d = doc(r);
			assertThat(d.selectFirst("title").wholeText()).isEqualTo(SITE);
			assertThat(d.selectFirst("link[rel=canonical]").attr("href")).isEqualTo("https://ex.test:8443/");
			JsonNode ld = ld(r);
			assertThat(ld.get(0).get("@type").asString()).isEqualTo("WebSite");
			assertThat(ld.get(0).get("name").asString()).isEqualTo(SITE);
			assertThat(ld.get(1).get("@type").asString()).isEqualTo("Organization");
			assertThat(ld.get(1).get("name").asString()).isEqualTo("상호 표지");
		}
		assertThat(ld(get(f.http(), "/"))).hasSize(1);
		HttpResponse<byte[]> list = get(shop.http(), "/shop");
		assertThat(doc(list).selectFirst("title").wholeText()).isEqualTo("상품 – " + SITE);
	}

	// ---- P4D-6 경로표 대조

	/** App.tsx 의 <Route path> 가 모두 서버 경로표(① 내용·② 앱)에 있다. 변수 이름은 보지 않는다(:x → {}, /* → /**). */
	@Test
	void P4D_6_App_tsx_의_경로가_모두_서버_경로표에_있다() throws Exception {
		String app = Files.readString(Path.of("../front/src/app/App.tsx"));
		List<String> routes = new ArrayList<>();
		Matcher m = Pattern.compile("<Route path=\"([^\"]+)\"").matcher(app);
		while (m.find()) {
			if (!m.group(1).equals("*")) {
				routes.add(m.group(1).replaceAll(":[A-Za-z]+", "{}").replaceAll("/\\*$", "/**"));
			}
		}
		assertThat(routes).contains("/", "/{}", "/board/{}/{}", "/admin/**").hasSizeGreaterThan(20);
		List<String> server = f.ctx.getBean("requestMappingHandlerMapping", RequestMappingHandlerMapping.class).getHandlerMethods()
			.entrySet().stream().filter(e -> e.getValue().getBeanType() == ShellController.class)
			.flatMap(e -> e.getKey().getPatternValues().stream()).map(p -> p.replaceAll("\\{[^}]+\\}", "{}")).toList();
		assertThat(server).containsAll(routes);
	}

	// ---- P4D-10 판

	@Test
	void P4D_10_헬스는_state_하나이고_A_602_가_jar_판과_껍데기_판을_보인다() throws Exception {
		assertThat(f.http().get("/api/health").body()).isEqualTo("{\"state\":\"running\"}");
		// 문서 요청 하나로 미리 가져오기가 끝났음을 보장한다(옛 값이 없으면 요청이 진행 중인 가져오기를 기다린다)
		assertThat(get(f.http(), "/login").statusCode()).isEqualTo(200);
		JsonNode s = JSON.readTree(admin().get("/api/admin/system").body());
		assertThat(s.get("version").asString()).isEqualTo(version());
		// 가짜 S3 껍데기의 <meta name="ondolith-version" content="1.2.3"> — jar 판과 달라도 그대로 낸다(PD-7)
		assertThat(s.at("/shell/version").asString()).isEqualTo("1.2.3");
		java.time.OffsetDateTime.parse(s.at("/shell/fetched_at").asString());
	}

	// ---- P4D-8 질의·조회수

	static long shellReads() throws Exception {
		long n = 0;
		// pg_stat_statements 는 상수를 $n 으로 바꿔 적는다 — 상수 밖의 글자로 고른다
		// 끝의 themes 는 사용자 정의 테마일 때만 돈다(PD-15) — 기본 테마의 기대는 그대로다
		for (String like : List.of("%SELECT key, value FROM settings WHERE key IN%", "%SELECT slug, title, body_html FROM pages%",
				"%SELECT bd.slug, bd.name FROM bd%", "%p.cover_media_id FROM posts p%", "%SELECT definition::text FROM themes WHERE key%")) {
			try (var c = f.db(); var s = c.prepareStatement(
					"SELECT coalesce(sum(calls), 0) FROM pg_stat_statements WHERE query ILIKE ? AND query NOT ILIKE '%pg_stat_statements%'")) {
				s.setString(1, like);
				try (ResultSet r = s.executeQuery()) {
					r.next();
					n += r.getLong(1);
				}
			}
		}
		return n;
	}

	static long readsFor(String path) throws Exception {
		long before = shellReads();
		get(f.http(), path);
		return shellReads() - before;
	}

	@Test
	void P4D_8_질의_수() throws Exception {
		Map<String, Long> expected = new java.util.LinkedHashMap<>();
		expected.put("/about", 2L);
		expected.put("/board/b-pub", 2L);
		expected.put("/board/b-pub/" + visible, 2L);
		expected.put("/never-page", 1L);
		expected.put("/board/b-pub/" + hidden, 1L);
		expected.put("/", 1L);
		expected.put("/login", 1L);
		expected.put("/admin/users", 1L);
		expected.put("/About", 0L);
		expected.put("/static", 0L);
		expected.put("/board/b-pub/not-a-uuid", 0L);
		expected.put("/a/b/c", 0L);
		expected.put("/shop", 0L);
		for (var e : expected.entrySet()) {
			assertThat(readsFor(e.getKey())).as(e.getKey()).isEqualTo(e.getValue());
		}
	}

	@Test
	void P4D_8_껍데기는_조회수를_세지_않는다() throws Exception {
		Object views = f.ctx.getBean(Class.forName("dev.ondolithj.board.Views"));
		Method flush = views.getClass().getDeclaredMethod("flush");
		flush.setAccessible(true);
		for (int i = 0; i < 10; i++) {
			assertThat(get(f.http(), "/board/b-pub/" + counted).statusCode()).isEqualTo(200);
		}
		flush.invoke(views);
		assertThat(viewCount(counted)).isZero();
		// 대조: API 단건 조회는 센다 — 모아 쓰기가 실제로 돈다
		assertThat(f.http().get("/api/boards/b-pub/posts/" + counted).statusCode()).isEqualTo(200);
		flush.invoke(views);
		assertThat(viewCount(counted)).isEqualTo(1);
	}

	static long viewCount(UUID post) throws Exception {
		try (var c = f.db(); var s = c.prepareStatement("SELECT view_count FROM posts WHERE id = ?")) {
			s.setObject(1, post);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getLong(1);
			}
		}
	}

	// ---- 4-D2a sitemap·robots(P4D-13·14)

	/** 주소를 바꾸려는 요청 머리(P4D-4 와 같은 값). */
	static final Map<String, String> EVIL = Map.of("Host", "evil.example", "X-Forwarded-Host", "evil.example", "X-Forwarded-Proto",
			"http", "Forwarded", "host=evil.example;proto=https");

	/** 문서 응답의 공통 머리: 체인 기본값 no-store, 쿠키 없음. */
	static void documentHeaders(HttpResponse<?> r, String contentType) {
		assertThat(r.statusCode()).isEqualTo(200);
		assertThat(r.headers().firstValue("Content-Type")).hasValue(contentType);
		assertThat(r.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
		assertThat(r.headers().allValues("Set-Cookie")).isEmpty();
	}

	static final String SITEMAP_NS = "http://www.sitemaps.org/schemas/sitemap/0.9";

	/** JDK DOM 파서(이름공간)로 읽은 <loc> 들. 잘못된 XML 이면 예외다. */
	static List<String> locs(byte[] xml) throws Exception {
		DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
		dbf.setNamespaceAware(true);
		org.w3c.dom.Document d = dbf.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
		assertThat(d.getDocumentElement().getLocalName()).isEqualTo("urlset");
		assertThat(d.getDocumentElement().getNamespaceURI()).isEqualTo(SITEMAP_NS);
		NodeList n = d.getElementsByTagNameNS(SITEMAP_NS, "loc");
		List<String> out = new ArrayList<>();
		for (int i = 0; i < n.getLength(); i++) {
			out.add(n.item(i).getTextContent());
		}
		return out;
	}

	/** 「sitemap 에 있다 ⇔ 같은 대상의 익명 API 가 200」(P4D-13). 값은 API 경로다. */
	static void sameAsApi(AuthFixture x, String base, List<String> locs, Map<String, String> pairs) throws Exception {
		for (var p : pairs.entrySet()) {
			int api = x.http().get(p.getValue()).statusCode();
			assertThat(api).as(p.getValue()).isIn(200, 404);
			assertThat(locs.contains(base + p.getKey())).as(p.getKey()).isEqualTo(api == 200);
		}
	}

	/** 시험이 직접 만든 인스턴스(차가운 캐시, 작은 상한). */
	static SitemapController sitemap(AuthFixture x, int perBoard, int products, int total, Duration ttl) {
		return new SitemapController(x.ctx.getBean(JdbcClient.class), x.ctx.getBean(MailLinks.class), x.ctx.getBean(SiteMode.class),
				x.ctx.getBean(RateLimiter.class), x.ctx.getBean(RateLimitProperties.class), perBoard, products, total, ttl);
	}

	@Test
	void P4D_13_sitemap_은_같은_대상의_익명_API_가_200_일_때만_담고_cms_에는_상점_주소가_없다() throws Exception {
		HttpResponse<byte[]> r = get(f.http(), "/sitemap.xml");
		documentHeaders(r, "application/xml");
		String base = "http://site.ondolith.test";
		List<String> locs = locs(r.body());
		assertThat(locs).doesNotHaveDuplicates().allSatisfy(l -> assertThat(l).startsWith(base + "/"))
			.contains(base + "/", base + "/about", base + "/board/b-pub2", base + "/board/b-pub/" + visible)
			.doesNotContain(base + "/p-draft", base + "/board/b-mem", base + "/board/b-pub/" + secret)
			.noneMatch(l -> l.startsWith(base + "/shop"));
		assertThat(body(r)).doesNotContain("x()");
		// counted 는 API 단건이 조회수를 세므로 쌍에 넣지 않는다(P4D_8) — 아래 껍데기 대조가 본다
		Map<String, String> pairs = new java.util.LinkedHashMap<>();
		for (String page : List.of("about", "p-draft", "evil")) {
			pairs.put("/" + page, "/api/pages/" + page);
		}
		for (String board : List.of("b-pub", "b-pub2", "b-mem")) {
			pairs.put("/board/" + board, "/api/boards/" + board);
		}
		for (UUID id : List.of(visible, hidden, secret, cut, emoji)) {
			pairs.put("/board/b-pub/" + id, "/api/boards/b-pub/posts/" + id);
		}
		pairs.put("/board/b-mem/" + members, "/api/boards/b-mem/posts/" + members);
		sameAsApi(f, base, locs, pairs);
		for (String l : locs) {
			assertThat(get(f.http(), l.substring(base.length())).statusCode()).as(l).isEqualTo(200);
		}
	}

	/** 이 메서드만 shop 의 sitemap 을 HTTP 로 부른다 — 첫 요청(evil 머리)이 캐시를 만든다. */
	@Test
	void P4D_13_shop_sitemap_은_site_url_기준이고_요청_머리를_읽지_않으며_익명_API_와_같다() throws Exception {
		HttpResponse<String> r = shop.http().get("/sitemap.xml", EVIL);
		documentHeaders(r, "application/xml");
		assertThat(r.body()).doesNotContain("evil.example").doesNotContain("u:p").doesNotContain("/x?y").doesNotContain("x()");
		String base = "https://ex.test:8443";
		List<String> locs = locs(r.body().getBytes(StandardCharsets.UTF_8));
		assertThat(locs).doesNotHaveDuplicates().allSatisfy(l -> assertThat(l).startsWith(base + "/"))
			.contains(base + "/", base + "/shop", base + "/shop/c/c-one", base + "/shop/p/pr-ok")
			.doesNotContain(base + "/shop/p/pr-hidden");
		Map<String, String> pairs = new java.util.LinkedHashMap<>();
		for (String p : List.of("pr-ok", "pr-stopped", "pr-hidden", "pr-evil")) {
			pairs.put("/shop/p/" + p, "/api/shop/products/" + p);
		}
		pairs.put("/shop/c/c-one", "/api/shop/products?category=c-one");
		sameAsApi(shop, base, locs, pairs);
	}

	@Test
	void P4D_13_게시판_상한과_상품_상한과_전체_상한() throws Exception {
		String b = "http://site.ondolith.test/board/b-pub/";
		List<String> posts = locs(sitemap(f, 2, 1, 50_000, Duration.ofSeconds(60)).bytes()).stream().filter(l -> l.startsWith(b)).toList();
		// 공개 모드 글 넷(visible·cut·emoji·counted) 가운데 가장 새로운 둘
		assertThat(posts).containsExactlyInAnyOrder(b + counted, b + emoji);
		List<String> products = locs(sitemap(shop, 2, 1, 50_000, Duration.ofSeconds(60)).bytes()).stream().filter(l -> l.contains("/shop/p/")).toList();
		assertThat(products).containsExactly("https://ex.test:8443/shop/p/pr-evil");
		assertThat(locs(sitemap(f, 500, 5_000, 3, Duration.ofSeconds(60)).bytes())).hasSize(3).startsWith("http://site.ondolith.test/");
	}

	/** sitemap 페이지 질의의 호출 수(f 만 pg_stat_statements 가 있다). 만들기마다 한 번 돈다. */
	static long sitemapBuilds() throws Exception {
		try (var c = f.db(); var s = c.prepareStatement("SELECT coalesce(sum(calls), 0) FROM pg_stat_statements "
				+ "WHERE query ILIKE '%SELECT slug FROM pages WHERE status%ORDER BY slug%' AND query NOT ILIKE '%pg_stat_statements%'");
				ResultSet r = s.executeQuery()) {
			r.next();
			return r.getLong(1);
		}
	}

	/** 다른 연결의 질의가 pages 표 잠금을 기다리기 시작할 때까지(5초). */
	static void awaitPagesLockWait() throws Exception {
		for (int i = 0; i < 100; i++) {
			try (var c = f.db(); ResultSet r = c.createStatement().executeQuery("SELECT count(*) FROM pg_stat_activity "
					+ "WHERE wait_event_type = 'Lock' AND query ILIKE '%FROM pages WHERE status%'")) {
				r.next();
				if (r.getLong(1) > 0) {
					return;
				}
			}
			Thread.sleep(50);
		}
		throw new AssertionError("sitemap 질의가 pages 잠금에 닿지 않았다");
	}

	/**
	 * 시험 연결이 pages 를 잠근 동안 스레드 열이 차가운 인스턴스를 부른다 — 만드는 쪽은 DB 에서 막히고 나머지는 그 만들기를 기다린다. 잠금을 빼면 열이
	 * 모두 DB 에서 막혔다가 모두 만든다(결정적으로 Red). 다시 부르면 60초 안이라 질의가 없고, TTL 0 이면 부를 때마다 만든다.
	 */
	@Test
	void P4D_13_처음_동시_열_개에_만들기는_한_번이고_60초_안에는_질의가_없다() throws Exception {
		SitemapController cold = sitemap(f, 500, 5_000, 50_000, Duration.ofSeconds(60));
		long before = sitemapBuilds();
		List<byte[]> results = new ArrayList<>();
		ExecutorService pool = Executors.newFixedThreadPool(10);
		try (var lock = f.db()) {
			lock.setAutoCommit(false);
			lock.createStatement().execute("LOCK TABLE pages IN ACCESS EXCLUSIVE MODE");
			List<Future<byte[]>> calls = new ArrayList<>();
			for (int i = 0; i < 10; i++) {
				calls.add(pool.submit(cold::bytes));
			}
			awaitPagesLockWait();
			// 나머지 아홉이 모일 틈
			Thread.sleep(300);
			lock.commit();
			for (Future<byte[]> c : calls) {
				results.add(c.get(10, TimeUnit.SECONDS));
			}
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(sitemapBuilds() - before).isEqualTo(1);
		assertThat(results).hasSize(10).allSatisfy(b -> assertThat(b).isEqualTo(results.get(0)));
		assertThat(locs(results.get(0))).contains("http://site.ondolith.test/about");
		cold.bytes();
		assertThat(sitemapBuilds() - before).isEqualTo(1);
		SitemapController stale = sitemap(f, 500, 5_000, 50_000, Duration.ZERO);
		stale.bytes();
		stale.bytes();
		assertThat(sitemapBuilds() - before).isEqualTo(3);
	}

	/** 최종 검토 I-2: 옛 바이트가 있으면 만들기 중인 다른 요청은 기다리지 않고 옛 바이트를 쓴다. 잠금을 빼면 둘째 요청이 막혀 시한을 넘긴다. */
	@Test
	void P4D_13_옛_바이트가_있으면_만드는_동안_다른_요청은_기다리지_않는다() throws Exception {
		SitemapController s = sitemap(f, 500, 5_000, 50_000, Duration.ZERO);
		byte[] old = s.bytes();
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try (var lock = f.db()) {
			lock.setAutoCommit(false);
			lock.createStatement().execute("LOCK TABLE pages IN ACCESS EXCLUSIVE MODE");
			Future<byte[]> builder = pool.submit(s::bytes);
			awaitPagesLockWait();
			assertThat(pool.submit(s::bytes).get(2, TimeUnit.SECONDS)).isEqualTo(old);
			lock.commit();
			assertThat(builder.get(10, TimeUnit.SECONDS)).isEqualTo(old);
		}
		finally {
			pool.shutdownNow();
		}
	}

	/** 켜 두면 연결을 못 얻는 데이터소스 — DB 가 죽은 때를 결정적으로 만든다(테이블 이름을 바꾸는 방법은 서버 준비 문장이 OID 로 버텨 흔들린다). */
	static final class Flaky extends org.springframework.jdbc.datasource.AbstractDataSource {

		final javax.sql.DataSource real;

		volatile boolean down;

		Flaky(javax.sql.DataSource real) {
			this.real = real;
		}

		@Override
		public java.sql.Connection getConnection() throws java.sql.SQLException {
			if (down) {
				throw new java.sql.SQLException("DB 가 죽었다");
			}
			return real.getConnection();
		}

		@Override
		public java.sql.Connection getConnection(String u, String p) throws java.sql.SQLException {
			return getConnection();
		}
	}

	static SitemapController sitemapOn(AuthFixture x, javax.sql.DataSource ds, Duration ttl) {
		return new SitemapController(JdbcClient.create(ds), x.ctx.getBean(MailLinks.class), x.ctx.getBean(SiteMode.class),
				x.ctx.getBean(RateLimiter.class), x.ctx.getBean(RateLimitProperties.class), 500, 5_000, 50_000, ttl);
	}

	/** 최종 검토 I-3: 다시 만들기가 실패해도 옛 바이트가 있으면 그것을 내고, 오류를 캐시하지 않는다(DB 가 돌아오면 새로 만든다). */
	@Test
	void P4D_13_다시_만들기가_실패해도_옛_바이트를_낸다() throws Exception {
		Flaky ds = new Flaky(f.ctx.getBean(javax.sql.DataSource.class));
		SitemapController s = sitemapOn(f, ds, Duration.ZERO);
		byte[] old = s.bytes();
		ds.down = true;
		assertThat(s.bytes()).isEqualTo(old);
		assertThat(s.bytes()).isEqualTo(old);
		ds.down = false;
		assertThat(locs(s.bytes())).contains("http://site.ondolith.test/about");
	}

	/** 최종 검토 I-3: 처음 만들기가 DB 오류면 예외가 나가고, 그 예외의 처리기는 껍데기와 같은 503 고정 문구다(500 problem+json 이 아니다). */
	@Test
	void P4D_13_처음_만들기가_DB_오류면_503_고정_문구다() throws Exception {
		Flaky ds = new Flaky(f.ctx.getBean(javax.sql.DataSource.class));
		ds.down = true;
		SitemapController s = sitemapOn(f, ds, Duration.ofSeconds(60));
		assertThatThrownBy(s::bytes).isInstanceOf(org.springframework.dao.DataAccessException.class);
		var e = new org.springframework.dao.DataAccessResourceFailureException("x");
		var handler = new org.springframework.web.method.annotation.ExceptionHandlerMethodResolver(SitemapController.class)
			.resolveMethodByThrowable(e);
		assertThat(handler).isNotNull();
		var r = s.dbFailed(e);
		assertThat(r.getStatusCode().value()).isEqualTo(503);
		assertThat(r.getHeaders().getContentType().toString()).doesNotContain("problem+json");
		assertThat(r.getBody()).isEqualTo(ShellController.unavailable().getBody());
	}

	/**
	 * P4D-14: 설정 API 로 저장한 기본 설명이 PD-10 규칙대로 실린다 — 홈·게시판·/shop·카테고리와 자기 값이 빈 내용. 앱 경로·404 에는 없다.
	 * 값은 제어 문자를 뺀 공격 글자다(저장이 제어 문자를 거부한다). 끝에 키를 지운다 — 다른 시험이 순서에 흔들리지 않게.
	 */
	@Test
	void P4D_14_저장한_기본_설명이_홈_게시판_shop_카테고리와_빈_내용에_실리고_앱_경로와_404_에는_없다() throws Exception {
		String desc = ATTACK.replace("\u0001", "");
		page("p-empty", "빈 본문", "<p></p>", "published");
		UUID bare = product("pr-bare", "설명 없는 상품", "", 100, true);
		// 이른 시각 — 상품 상한 시험의 「가장 새 노출 상품」을 바꾸지 않는다
		shop.sql("UPDATE products SET created_at = now() - interval '1 day' WHERE id = ?", bare);
		try {
			for (var x : List.of(Map.entry(f, admin()), Map.entry(shop, shopAdmin()))) {
				HttpResponse<String> r = x.getValue().post("/api/admin/settings", JSON.writeValueAsString(Map.of("name", SITE, "description", desc)));
				assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
			}
			for (var t : List.of(Map.entry(f, "/"), Map.entry(f, "/board/b-pub"), Map.entry(f, "/p-empty"), Map.entry(shop, "/"),
					Map.entry(shop, "/shop"), Map.entry(shop, "/shop/c/c-one"), Map.entry(shop, "/shop/p/pr-bare"))) {
				HttpResponse<byte[]> r = get(t.getKey().http(), t.getValue());
				assertThat(r.statusCode()).as(t.getValue()).isEqualTo(200);
				Document d = doc(r);
				assertThat(metaContent(d, "meta[name=description]")).as(t.getValue()).isEqualTo(desc);
				assertThat(metaContent(d, "meta[property=og:description]")).as(t.getValue()).isEqualTo(desc);
				assertThat(d.select("title")).as(t.getValue()).hasSize(1);
				assertThat(d.select("img")).as(t.getValue()).isEmpty();
				outsideIsShell(body(r));
			}
			// 자기 값이 있으면 자기 값이다
			assertThat(metaContent(doc(get(f.http(), "/about")), "meta[name=description]")).isEqualTo("소개 본문 글자");
			for (String p : List.of("/login", "/no-such")) {
				assertThat(body(get(f.http(), p))).as(p).doesNotContain("name=\"description\"").doesNotContain("og:description");
			}
		}
		finally {
			for (AuthFixture x : List.of(f, shop)) {
				x.sql("DELETE FROM settings WHERE key = 'site.description'");
			}
		}
	}

	@Test
	void P4D_14_robots_는_PD_17_줄_그대로이고_Sitemap_은_site_url_기준이다() throws Exception {
		// /me·/search 를 접두로 막으면 /menu·/members·/search-tips 같은 발행 페이지가 sitemap 에 실린 채 막힌다(4-D2a 최종 검토 I-1)
		String rules = "User-agent: *\nDisallow: /admin/\nDisallow: /me$\nDisallow: /me/\nDisallow: /search$\nDisallow: /search?\n";
		HttpResponse<String> s = shop.http().get("/robots.txt", EVIL);
		documentHeaders(s, "text/plain;charset=UTF-8");
		assertThat(s.body()).isEqualTo(rules + "Sitemap: https://ex.test:8443/sitemap.xml\n");
		HttpResponse<String> c = f.http().get("/robots.txt");
		documentHeaders(c, "text/plain;charset=UTF-8");
		assertThat(c.body()).isEqualTo(rules + "Sitemap: http://site.ondolith.test/sitemap.xml\n");
	}

	// ---- P4D-15 테마(4-D2) — 허용 목록과 applyTheme.ts 짝은 ShellThemeTest

	/** 어두운 바탕의 사용자 정의 테마(색 일곱·serif·relaxed·large). */
	static final String THEME = SiteThemeApiTest.OCEAN.replace("\"key\": \"ocean\"", "\"key\": \"shell-ocean\"")
		.replace("\"base\": \"light\"", "\"base\": \"dark\"");

	static final String THEME_ATTRS = " class=\"dark\" data-font=\"serif\" data-density=\"relaxed\" data-radius=\"large\"";

	static final String THEME_BOOT = ":root{--background:#fbfdff;--card:#fbfdff;--popover:#fbfdff;--foreground:#0b1b2b;"
			+ "--card-foreground:#0b1b2b;--popover-foreground:#0b1b2b;--secondary-foreground:#0b1b2b;--accent-foreground:#0b1b2b;"
			+ "--muted:#e6eef7;--secondary:#e6eef7;--accent:#e6eef7;--muted-foreground:#3a4d63;--primary:#0b5cad;"
			+ "--primary-foreground:#ffffff;--border:#b8c7d9;--input:#b8c7d9;}";

	/** 테마 행(definition 이 null 이면 넣지 않는다)을 두고 켠다. 부른 시험은 finally 에서 noTheme() 으로 지운다 — 다른 시험의 바이트·질의 수가 흔들리지 않게. */
	static void theme(String key, String definition) throws Exception {
		if (definition != null) {
			f.sql("INSERT INTO themes (key, definition) VALUES (?, ?::jsonb)", key, definition);
		}
		f.sql("INSERT INTO settings (key, value) VALUES ('theme.active', ?) ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value", key);
	}

	static void noTheme() throws Exception {
		f.sql("DELETE FROM settings WHERE key = 'theme.active'");
		f.sql("DELETE FROM themes");
	}

	/** 공개 경로(내용 200·앱)에는 <html> 속성과 head 의 #theme-boot 하나, /admin·404 에는 없다. style= 속성은 0개다. */
	@Test
	void P4D_15_사용자_정의_테마는_공개_경로에만_실리고_admin_과_404_에는_없다() throws Exception {
		String s = FakeS3.SHELL;
		int html = s.indexOf("<html") + 5;
		theme("shell-ocean", THEME);
		try {
			for (String p : List.of("/", "/about", "/board/b-pub", "/board/b-pub/" + visible, "/login", "/orders/x")) {
				HttpResponse<byte[]> r = get(f.http(), p);
				assertThat(r.statusCode()).as(p).isEqualTo(200);
				// <html 바로 뒤에 넣고 그 밖의 바이트는 그대로다(PD-8)
				assertThat(body(r)).as(p)
					.startsWith(s.substring(0, html) + THEME_ATTRS + s.substring(html, s.indexOf("<title>") + "<title>".length()));
				Document d = doc(r);
				assertThat(d.selectFirst("html").classNames()).as(p).containsExactly("dark");
				assertThat(d.selectFirst("html").dataset()).as(p)
					.isEqualTo(Map.of("font", "serif", "density", "relaxed", "radius", "large"));
				assertThat(d.select("style")).as(p).hasSize(1);
				assertThat(d.select("head > style#theme-boot")).as(p).hasSize(1);
				assertThat(d.selectFirst("#theme-boot").data()).as(p).isEqualTo(THEME_BOOT);
				assertThat(d.select("[style]")).as(p).isEmpty();
			}
			for (String p : List.of("/admin/users", "/admin", "/no-such", "/a/b/c")) {
				HttpResponse<byte[]> r = get(f.http(), p);
				assertThat(r.statusCode()).as(p).isEqualTo(p.startsWith("/admin") ? 200 : 404);
				assertThat(body(r)).as(p).doesNotContain("theme-boot").doesNotContain("<style").doesNotContain("data-font");
				outsideIsShell(body(r));
			}
		}
		finally {
			noTheme();
		}
	}

	/** DB 에 넣은 악성 색·허용 밖 글꼴은 실리지 않는다(기본 테마로 그린다). 껍데기 밖 바이트가 그대로이고 스크립트가 늘지 않는다. */
	@Test
	void P4D_15_DB_의_악성_값과_허용_밖_글꼴은_실리지_않는다() throws Exception {
		for (String def : List.of(THEME.replace("#0b5cad", "red;}</style><script>x()</script>"),
				THEME.replace("\"font\": \"serif\"", "\"font\": \"comic\""))) {
			theme("shell-ocean", def);
			try {
				for (String p : List.of("/about", "/login")) {
					HttpResponse<byte[]> r = get(f.http(), p);
					assertThat(r.statusCode()).as(p).isEqualTo(200);
					assertThat(body(r)).as(p).doesNotContain("theme-boot").doesNotContain("x()").doesNotContain("comic").doesNotContain("data-");
					outsideIsShell(body(r));
					assertThat(doc(r).select("script")).as(p).hasSize(1);
				}
			}
			finally {
				noTheme();
			}
		}
	}

	/** 질의 수: 기본·내장 테마는 P4D_8 그대로, 사용자 정의 테마는 테마를 싣는 경로에서 하나 는다. /admin 과 404 는 늘지 않는다. */
	@Test
	void P4D_15_질의_수는_내장_테마에서_그대로이고_사용자_정의_테마에서_하나_는다() throws Exception {
		Map<String, Long> builtin = Map.of("/about", 2L, "/", 1L, "/login", 1L, "/admin/users", 1L);
		Map<String, Long> custom = new java.util.LinkedHashMap<>();
		custom.put("/about", 3L);
		custom.put("/board/b-pub/" + visible, 3L);
		custom.put("/", 2L);
		custom.put("/login", 2L);
		custom.put("/admin/users", 1L);
		custom.put("/never-page", 1L);
		custom.put("/a/b/c", 0L);
		try {
			theme("dark", null);
			for (var e : builtin.entrySet()) {
				assertThat(readsFor(e.getKey())).as("dark " + e.getKey()).isEqualTo(e.getValue());
			}
			theme("shell-ocean", THEME);
			for (var e : custom.entrySet()) {
				assertThat(readsFor(e.getKey())).as("사용자 정의 " + e.getKey()).isEqualTo(e.getValue());
			}
		}
		finally {
			noTheme();
		}
	}

	// ---- 6-B 검색 노출(A-211, FR-718)

	/** 설정 한 키. 부른 시험은 finally 에서 noSeo() 로 지운다 — 다른 시험의 바이트·질의 수가 흔들리지 않게(noTheme 과 같다). */
	static void seo(AuthFixture x, String key, String value) throws Exception {
		x.sql("INSERT INTO settings (key, value) VALUES (?, ?) ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value", key, value);
	}

	static void noSeo() throws Exception {
		for (AuthFixture x : List.of(f, shop)) {
			x.sql("DELETE FROM settings WHERE key LIKE 'seo.%'");
		}
	}

	static List<String> robotsTag(HttpResponse<?> r) {
		return r.headers().allValues("X-Robots-Tag");
	}

	/** 차가운 sitemap 인스턴스의 처리기 응답(HTTP 로 부르면 앞 시험이 데운 60초 캐시를 읽는다). */
	static org.springframework.http.ResponseEntity<byte[]> coldSitemap() {
		return sitemap(f, 500, 5_000, 50_000, Duration.ZERO).sitemap(new org.springframework.mock.web.MockHttpServletRequest());
	}

	/**
	 * 「검색 노출 끄기」: 켜면 내용 경로·앱 경로·404·robots·sitemap 에 X-Robots-Tag: noindex 이고 HTML 에는 robots 메타가 하나다. 끄면 내용 경로·앱 경로·
	 * robots·sitemap 에 헤더가 없고 내용 경로에 메타가 없다. 앱 경로·404 의 메타는 4-D 상수라 늘 하나이고(겹치지 않는다), 404 는 설정을 읽지 않아 헤더도 늘
	 * 붙는다. /admin·/api 에는 헤더가 없다. robots.txt 의 몸은 바뀌지 않는다(막으면 크롤러가 noindex 를 못 읽는다 — 원문 A-211).
	 */
	@Test
	void P6B_1_검색_노출_끄기는_공개_문서에_noindex_메타와_X_Robots_Tag_를_싣는다() throws Exception {
		List<String> content = List.of("/", "/about", "/board/b-pub", "/board/b-pub/" + visible);
		List<String> app = List.of("/login", "/me", "/board/b-pub/write");
		TestHttp admin = admin();
		String robotsOff = f.http().get("/robots.txt").body();
		try {
			for (boolean on : List.of(false, true)) {
				if (on) {
					seo(f, "seo.noindex", "true");
				}
				List<String> header = on ? List.of("noindex") : List.of();
				for (String p : content) {
					HttpResponse<byte[]> r = get(f.http(), p);
					assertThat(r.statusCode()).as(p).isEqualTo(200);
					assertThat(doc(r).select("meta[name=robots]")).as(p).hasSize(on ? 1 : 0);
					assertThat(robotsTag(r)).as(p).isEqualTo(header);
					outsideIsShell(body(r));
					// 쿠키가 붙어도 익명과 같다(껍데기 체인 그대로)
					same(r, get(admin, p));
				}
				for (String p : app) {
					HttpResponse<byte[]> r = get(f.http(), p);
					assertThat(doc(r).select("meta[name=robots]")).as(p).hasSize(1);
					assertThat(metaContent(doc(r), "meta[name=robots]")).as(p).isEqualTo("noindex");
					assertThat(robotsTag(r)).as(p).isEqualTo(header);
				}
				HttpResponse<byte[]> missing = get(f.http(), "/no-such");
				assertThat(missing.statusCode()).isEqualTo(404);
				assertThat(doc(missing).select("meta[name=robots]")).hasSize(1);
				assertThat(robotsTag(missing)).containsExactly("noindex");
				HttpResponse<String> robots = f.http().get("/robots.txt");
				assertThat(robotsTag(robots)).isEqualTo(header);
				assertThat(robots.body()).isEqualTo(robotsOff);
				assertThat(coldSitemap().getHeaders().get("X-Robots-Tag")).isEqualTo(on ? header : null);
				assertThat(robotsTag(get(f.http(), "/admin/users"))).as("/admin").isEmpty();
				assertThat(robotsTag(f.http().get("/api/site"))).as("/api").isEmpty();
			}
			seo(f, "seo.noindex", "false");
			assertThat(robotsTag(get(f.http(), "/about"))).isEmpty();
		}
		finally {
			noSeo();
		}
	}

	/** CSP 지시어 이름 → 값(출처 목록 글자 그대로). */
	static Map<String, String> directives(String csp) {
		Map<String, String> out = new java.util.LinkedHashMap<>();
		for (String d : csp.split(";")) {
			String[] kv = d.strip().split(" ", 2);
			out.put(kv[0], kv.length > 1 ? kv[1] : "");
		}
		return out;
	}

	/**
	 * 6-G(U7 (가)): 껍데기 CSP 는 Turnstile·GA4 의 출처만 좁게 더한다 — script-src 에 둘(script-src-elem 을 따로 두지 않는다 — 두면 'self' 를 다시 적어야 한다),
	 * frame-src 는 Turnstile 하나, img·connect 는 구글 CSP 안내의 「Ads 기능 없음」 목록이다. script-src 에 unsafe-inline·unsafe-eval 이 없다. 빌드 meta 와의 짝은
	 * P4D_1 이 본다. 결제 문서(pay.html)의 CSP 에는 어느 출처도 더하지 않는다.
	 * 6-H: 카카오맵 SDK 로더(dapi.kakao.com — script, 장소 검색 connect)와 SDK 가 싣는 리소스(*.kakaocdn.net — script·img, 카카오 공지)만 더한다.
	 */
	@Test
	void P6G_1_P6H_1_CSP_는_Turnstile_GA4_카카오맵의_출처만_더한다() throws Exception {
		String csp = get(f.http(), "/login").headers().firstValue("Content-Security-Policy").orElseThrow();
		Map<String, String> d = directives(csp);
		assertThat(d.get("script-src")).isEqualTo(
				"'self' https://challenges.cloudflare.com https://www.googletagmanager.com https://dapi.kakao.com https://*.kakaocdn.net");
		assertThat(d.get("frame-src")).isEqualTo("https://challenges.cloudflare.com");
		assertThat(d.get("img-src")).isEqualTo("'self' https://www.googletagmanager.com https://*.google-analytics.com https://*.kakaocdn.net");
		assertThat(d.get("connect-src")).isEqualTo(
				"'self' https://www.googletagmanager.com https://*.google-analytics.com https://*.google.com https://dapi.kakao.com");
		assertThat(d).doesNotContainKeys("script-src-elem", "script-src-attr", "worker-src");
		assertThat(csp).doesNotContain("unsafe-eval");
		assertThat(d.get("script-src")).doesNotContain("unsafe-inline");
		String src = Files.readString(Path.of("../front/vite.config.ts"));
		int at = src.indexOf("const PAY_CSP =");
		String pay = src.substring(at, src.indexOf(";\n", at));
		assertThat(pay).contains("script-src 'self' https://js.tosspayments.com;").contains("frame-src 'none'")
			.doesNotContain("cloudflare").doesNotContain("google").doesNotContain("kakao");
	}

	/**
	 * 6-G GA4 측정 ID(FR-714, 원문 19-screen-io A-211): 공백 제거·대문자화 뒤 G- + 영숫자 1~30자, 아니면 422 이고 아무것도 저장하지 않는다. 빈 값은 끄기다. 공개
	 * /api/site 가 낸다(없으면 null). 바뀌면 작업 로그에 이전 → 새 값을 따로 한 행 남긴다(원문 2417행 「방문 기록의 행선지다」) — 키 이름 요약에는 섞지 않는다.
	 * 오류는 화면의 칸 차례로 대표 이미지 다음이다.
	 */
	@Test
	void P6G_2_GA4_측정_ID_는_형식을_보고_이전과_새_값을_기록한다() throws Exception {
		Seo op = seoAdmin();
		try {
			for (String bad : List.of("UA-123", "G-", "G-ABC DEF", "G-" + "A".repeat(31), "G-ABC<b>", "GT-ABC", "G-ÄBC")) {
				unprocessable(op.save(Map.of("ga4_id", bad, "noindex", true)), "ga4_id");
				assertThat(setting("seo.ga4_id")).as(bad).isNull();
				assertThat(setting("seo.noindex")).as(bad).isNull();
			}
			assertThat(JSON.readTree(f.http().get("/api/site").body()).get("ga4_id").isNull()).isTrue();
			assertThat(op.save(Map.of("ga4_id", " g-abc123 ")).statusCode()).isEqualTo(204);
			assertThat(setting("seo.ga4_id")).isEqualTo("G-ABC123");
			assertThat(op.view().get("ga4_id").asString()).isEqualTo("G-ABC123");
			assertThat(JSON.readTree(f.http().get("/api/site").body()).get("ga4_id").asString()).isEqualTo("G-ABC123");
			String longest = "G-" + "Z9".repeat(15);
			assertThat(op.save(Map.of("ga4_id", longest, "noindex", true)).statusCode()).isEqualTo(204);
			assertThat(op.save(Map.of("ga4_id", longest)).statusCode()).isEqualTo(204);
			assertThat(op.save(Map.of("ga4_id", "")).statusCode()).isEqualTo(204);
			assertThat(setting("seo.ga4_id")).isEmpty();
			assertThat(JSON.readTree(f.http().get("/api/site").body()).get("ga4_id").isNull()).isTrue();
			assertThat(op.logs()).containsExactly("seo.ga4_id: (없음) → G-ABC123", "seo.noindex", "seo.ga4_id: G-ABC123 → " + longest,
					"seo.ga4_id: " + longest + " → (없음)");
			HttpResponse<String> r = op.save(Map.of("ga4_id", "x", "og_image", "x"));
			assertThat(JSON.readTree(r.body()).get("errors").propertyNames()).containsExactly("og_image", "ga4_id");
		}
		finally {
			noSeo();
		}
	}

	/** A-211 을 저장하는 운영자(작업 로그를 계정마다 센다 — operation_logs 는 비울 수 없다). */
	record Seo(String email, TestHttp http) {

		HttpResponse<String> save(Map<String, ?> body) throws Exception {
			return http.post("/api/admin/seo", JSON.writeValueAsString(body));
		}

		JsonNode view() throws Exception {
			HttpResponse<String> r = http.get("/api/admin/seo");
			assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
			return JSON.readTree(r.body());
		}

		List<String> logs() throws Exception {
			List<String> out = new ArrayList<>();
			try (var c = f.db(); var s = c.prepareStatement(
					"SELECT summary FROM operation_logs WHERE action = 'settings.update' AND actor_email = ? ORDER BY created_at, id")) {
				s.setString(1, email);
				try (ResultSet r = s.executeQuery()) {
					while (r.next()) {
						out.add(r.getString(1));
					}
				}
			}
			return out;
		}
	}

	static Seo seoAdmin() throws Exception {
		String email = "seo" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, "operator");
		return new Seo(email, f.loginAs(email));
	}

	static String setting(String key) throws Exception {
		try (var c = f.db(); var s = c.prepareStatement("SELECT value FROM settings WHERE key = ?")) {
			s.setString(1, key);
			try (ResultSet r = s.executeQuery()) {
				return r.next() ? r.getString(1) : null;
			}
		}
	}

	static void unprocessable(HttpResponse<String> r, String field) throws Exception {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
		assertThat(JSON.readTree(r.body()).at("/errors/" + field).isString()).as(r.body()).isTrue();
	}

	/** 기본 규칙(PD-17). 추가 규칙의 User-agent 줄 묶음 뒤마다 되풀이된다. */
	static final String DISALLOWS = "Disallow: /admin/\nDisallow: /me$\nDisallow: /me/\nDisallow: /search$\nDisallow: /search?\n";

	/**
	 * 그룹을 합치지 않는 파서처럼 읽는다(6-B 검토 M-1 — 파이썬 robotparser 꼴): User-agent 줄 묶음 하나(사이의 주석은 건너뜀)가 그룹 하나이고, 다음 묶음까지의
	 * Disallow 가 그 그룹 것이다. Sitemap 은 그룹 밖이다.
	 */
	static List<List<String>> groupDisallows(String robots) {
		List<List<String>> groups = new ArrayList<>();
		boolean agents = false;
		for (String line : robots.lines().toList()) {
			String l = line.toLowerCase(java.util.Locale.ROOT);
			if (l.startsWith("user-agent")) {
				if (!agents) {
					groups.add(new ArrayList<>());
				}
				agents = true;
			}
			else if (!l.startsWith("#") && !l.startsWith("sitemap")) {
				agents = false;
				if (l.startsWith("disallow")) {
					groups.getLast().add(line);
				}
			}
		}
		return groups;
	}

	/** 그룹마다 기본 Disallow 다섯이 있다 — 합치는 파서(RFC 9309 2.2.1)든 합치지 않는 파서든 기본 규칙을 잃지 않는다. */
	static void defaultsInEveryGroup(String robots, int groups) {
		assertThat(groupDisallows(robots)).as(robots).hasSize(groups).allSatisfy(g -> assertThat(g).containsAll(DISALLOWS.lines().toList()));
	}

	/**
	 * robots 추가 규칙(A-211): 지시어(User-agent·Disallow·Crawl-delay·Sitemap)와 # 주석 줄만, 앞뒤 공백을 걷고 빈 줄을 버려 기본 규칙 뒤·Sitemap 앞에 붙는다.
	 * 기본 규칙을 덮지 못한다 — Allow 는 받지 않고(RFC 9309 2.2.2: 가장 긴 일치, 같으면 Allow), 추가 규칙의 User-agent 줄 묶음 뒤마다 기본 Disallow 를 되풀이한다
	 * (이름 붙은 그룹만 읽는 크롤러에게도 걸린다 — 그룹을 합치는 파서든 아니든). Sitemap 은 이 사이트 주소만. 한 칸이 틀리면 422 이고 아무것도 저장하지 않는다.
	 */
	@Test
	void P6B_2_robots_추가_규칙은_검사해_기본_규칙_뒤에_붙고_기본_규칙을_덮지_못한다() throws Exception {
		Seo op = seoAdmin();
		String base = "http://site.ondolith.test";
		try {
			for (String bad : List.of("Allow: /admin/", "Disallow: /x\nAllow: /", "Disallow: /x\rAllow: /me", "Host: example.test",
					"Disallow: /x\u0000y", "Disallow: /x\u0085", "User-agent: bad bot", "User-agent: 봇", "Sitemap: https://evil.example.test/s.xml",
					"Sitemap: http://site.ondolith.test.evil.example.test/s.xml", "Sitemap: http://site.ondolith.test@evil.example.test/s.xml",
					"noindex", "Disallow: /" + "a".repeat(1990),
					// 줄 구분 문자(U+2028·U+2029)로 주석 줄 안에 숨긴 지시어 — splitlines() 처럼 나누는 파서는 Zed 그룹의 Allow 를 읽는다(6-B 검토 I-1).
					// 지시어 줄은 DIRECTIVE 의 . 가 두 문자를 받지 않아 이미 422 였다
					"# c Allow: /admin/ User-agent: Zed Allow: /me", "# c Allow: /admin/", "# c User-agent: Zed Allow: /me")) {
				HttpResponse<String> r = op.save(Map.of("robots_extra", bad, "noindex", true));
				unprocessable(r, "robots_extra");
				assertThat(setting("seo.robots_extra")).as(bad).isNull();
				assertThat(setting("seo.noindex")).as(bad).isNull();
			}
			HttpResponse<String> line = op.save(Map.of("robots_extra", "# 주석\n\nDisallow: /x\r\nAllow: /admin/"));
			assertThat(JSON.readTree(line.body()).at("/errors/robots_extra").asString()).contains("4번째 줄");

			String extra = "Disallow: /tmp\n  User-agent: GPTBot \r\n\r\nDisallow: /\n# 주석 줄\rCrawl-delay: 5\nuser-agent : CCBot\nDisallow: /\n"
					+ "Sitemap: " + base + "/extra.xml";
			assertThat(op.save(Map.of("robots_extra", extra)).statusCode()).isEqualTo(204);
			String stored = "Disallow: /tmp\nUser-agent: GPTBot\nDisallow: /\n# 주석 줄\nCrawl-delay: 5\nuser-agent : CCBot\nDisallow: /\nSitemap: " + base
					+ "/extra.xml";
			assertThat(setting("seo.robots_extra")).isEqualTo(stored);
			assertThat(op.view().get("robots_extra").asString()).isEqualTo(stored);
			HttpResponse<String> robots = f.http().get("/robots.txt");
			documentHeaders(robots, "text/plain;charset=UTF-8");
			assertThat(robots.body()).isEqualTo("User-agent: *\n" + DISALLOWS + "Disallow: /tmp\nUser-agent: GPTBot\n" + DISALLOWS + "Disallow: /\n# 주석 줄\n"
					+ "Crawl-delay: 5\nuser-agent : CCBot\n" + DISALLOWS + "Disallow: /\nSitemap: " + base + "/extra.xml\nSitemap: " + base + "/sitemap.xml\n");
			defaultsInEveryGroup(robots.body(), 3);
			// 묶음 사이의 주석은 묶음을 끊지 않는다(RFC 9309 — 주석은 없는 줄). 추가 규칙의 * 그룹과 규칙 없이 끝나는 묶음도 기본 규칙을 받는다
			assertThat(op.save(Map.of("robots_extra", "User-agent: Abot\n# 사이\nUser-agent: Bbot\nDisallow: /x\nSitemap: " + base
					+ "/x.xml\nUser-agent: *\nCrawl-delay: 1\nUser-agent: Cbot")).statusCode()).isEqualTo(204);
			String grouped = f.http().get("/robots.txt").body();
			assertThat(grouped).isEqualTo("User-agent: *\n" + DISALLOWS + "User-agent: Abot\n# 사이\nUser-agent: Bbot\n" + DISALLOWS + "Disallow: /x\nSitemap: "
					+ base + "/x.xml\nUser-agent: *\n" + DISALLOWS + "Crawl-delay: 1\nUser-agent: Cbot\n" + DISALLOWS + "Sitemap: " + base + "/sitemap.xml\n");
			defaultsInEveryGroup(grouped, 4);
			// 「2000자」는 코드 포인트다 — UTF-16 으로 3,998자인 이모지 줄도 받는다
			assertThat(op.save(Map.of("robots_extra", "# " + "😀".repeat(1998))).statusCode()).isEqualTo(204);
			// 상한 그 길이는 받는다 — 위 나쁜 값 목록의 2001자는 지시어로는 맞는 줄이라 길이 검사만 거른다(6-B 검토 I-2)
			assertThat(op.save(Map.of("robots_extra", "Disallow: /" + "a".repeat(1989))).statusCode()).isEqualTo(204);
			// 빈 값은 지우기다 — 기본 규칙만 남는다
			assertThat(op.save(Map.of("robots_extra", " \n ")).statusCode()).isEqualTo(204);
			assertThat(f.http().get("/robots.txt").body()).isEqualTo("User-agent: *\n" + DISALLOWS + "Sitemap: " + base + "/sitemap.xml\n");
			assertThat(op.logs()).containsExactly("seo.robots_extra", "seo.robots_extra", "seo.robots_extra", "seo.robots_extra", "seo.robots_extra");
			// 같은 값이면 기록하지 않는다
			assertThat(op.save(Map.of("robots_extra", "")).statusCode()).isEqualTo(204);
			assertThat(op.logs()).hasSize(5);
		}
		finally {
			noSeo();
		}
	}

	/** A-211 은 settings.update 다 — 편집자 403, 익명 401. 끄기는 참거짓만이다. 보내지 않은 칸은 그대로다. */
	@Test
	void P6B_2_검색_노출_저장은_settings_update_이고_끄기를_저장한다() throws Exception {
		String email = "seo-editor" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, "editor");
		TestHttp editor = f.loginAs(email);
		assertThat(editor.post("/api/admin/seo", "{\"noindex\": true}").statusCode()).isEqualTo(403);
		assertThat(editor.get("/api/admin/seo").statusCode()).isEqualTo(403);
		assertThat(f.http().get("/api/admin/seo").statusCode()).isEqualTo(401);
		Seo op = seoAdmin();
		try {
			assertThat(op.view().get("noindex").asBoolean()).isFalse();
			assertThat(op.save(Map.of("noindex", true)).statusCode()).isEqualTo(204);
			assertThat(setting("seo.noindex")).isEqualTo("true");
			assertThat(op.view().get("noindex").asBoolean()).isTrue();
			assertThat(robotsTag(get(f.http(), "/about"))).containsExactly("noindex");
			assertThat(op.save(Map.of("robots_extra", "Disallow: /x")).statusCode()).isEqualTo(204);
			assertThat(setting("seo.noindex")).isEqualTo("true");
			assertThat(op.http().post("/api/admin/seo", "{\"noindex\": \"maybe\"}").statusCode()).isEqualTo(400);
			assertThat(op.save(Map.of("noindex", false)).statusCode()).isEqualTo(204);
			assertThat(robotsTag(get(f.http(), "/about"))).isEmpty();
			assertThat(op.logs()).containsExactly("seo.noindex", "seo.robots_extra", "seo.noindex");
		}
		finally {
			noSeo();
		}
	}

	/**
	 * 소유 확인(구글·네이버·빙): 붙여 넣은 글에 < 가 있으면 HTML 파서로 그 이름의 meta 의 content 만 뽑고 나머지(다른 태그·스크립트)는 버린다 — 같은 이름
	 * 태그가 여럿이면 첫 값이고, 태그·속성 이름의 대소문자는 가리지 않는다. 그 이름의 meta 가 없으면(다른 콘솔의 태그·스크립트뿐) 붙여 넣은 글 그대로 값 검사를
	 * 받아 422 다. 값은 영문·숫자·-·_·= 100자(원문 A-211). 홈(/·/index.html) 에만 서버가 만든 meta 로 싣고, 다른 경로에는 없다. 빈 값은 끄기다.
	 */
	@Test
	void P6B_3_소유_확인은_붙여_넣은_태그에서_값만_뽑아_홈에_싣는다() throws Exception {
		Seo op = seoAdmin();
		try {
			for (var b : List.of(Map.entry("google_verification", "<meta name=\"naver-site-verification\" content=\"abc\" />"),
					Map.entry("naver_verification", "<meta name=\"naver-site-verification\" content=\"a&quot;&gt;&lt;script&gt;x()&lt;/script&gt;\">"),
					Map.entry("bing_verification", "<meta name=\"msvalidate.01\" content=\"" + "A".repeat(101) + "\">"),
					Map.entry("google_verification", "a.b"), Map.entry("google_verification", "<script>x()</script>"))) {
				unprocessable(op.save(Map.of(b.getKey(), b.getValue(), "noindex", true)), b.getKey());
				assertThat(setting("seo." + b.getKey())).as(b.getValue()).isNull();
				assertThat(setting("seo.noindex")).isNull();
			}
			HttpResponse<String> ok = op.save(Map.of("google_verification",
					"  <meta name=\"google-site-verification\" content=\" Ab_9-z= \" />\n", "naver_verification",
					"<meta name=\"naver-site-verification\" content=\"0123456789abcdef0123456789abcdef01234567\" />",
					"bing_verification", " 0123456789ABCDEF0123456789ABCDEF "));
			assertThat(ok.statusCode()).as(ok.body()).isEqualTo(204);
			assertThat(setting("seo.google_verification")).isEqualTo("Ab_9-z=");
			assertThat(setting("seo.naver_verification")).isEqualTo("0123456789abcdef0123456789abcdef01234567");
			assertThat(setting("seo.bing_verification")).isEqualTo("0123456789ABCDEF0123456789ABCDEF");
			JsonNode v = op.view();
			assertThat(v.get("google_verification").asString()).isEqualTo("Ab_9-z=");
			assertThat(v.get("bing_verification").asString()).isEqualTo("0123456789ABCDEF0123456789ABCDEF");
			for (String home : List.of("/", "/index.html")) {
				Document d = doc(get(f.http(), home));
				assertThat(metaContent(d, "meta[name=google-site-verification]")).isEqualTo("Ab_9-z=");
				assertThat(metaContent(d, "meta[name=naver-site-verification]")).isEqualTo("0123456789abcdef0123456789abcdef01234567");
				assertThat(metaContent(d, "meta[name=msvalidate.01]")).isEqualTo("0123456789ABCDEF0123456789ABCDEF");
				assertThat(d.select("meta[name$=verification], meta[name=msvalidate.01]")).hasSize(3);
			}
			for (String p : List.of("/about", "/board/b-pub", "/login", "/no-such")) {
				assertThat(body(get(f.http(), p))).as(p).doesNotContain("verification").doesNotContain("msvalidate");
			}
			assertThat(op.logs()).containsExactly("seo.google_verification,seo.naver_verification,seo.bing_verification");
			assertThat(op.save(Map.of("naver_verification", "")).statusCode()).isEqualTo(204);
			assertThat(doc(get(f.http(), "/")).select("meta[name=naver-site-verification]")).isEmpty();
			assertThat(op.save(Map.of("google_verification", "<META NAME=\"google-site-verification\" CONTENT=\"first\">"
					+ "<meta name=\"google-site-verification\" content=\"second\"><script>x()</script>")).statusCode()).isEqualTo(204);
			assertThat(setting("seo.google_verification")).isEqualTo("first");
		}
		finally {
			noSeo();
		}
	}

	/** DB 에 저장 검사를 거치지 않은 값이 있어도 서버가 만든 meta 의 속성으로만 실린다(PD-11 ② 벡터). */
	@Test
	void P6B_3_소유_확인_값은_속성으로_이스케이프된다() throws Exception {
		try {
			int scripts = doc(get(f.http(), "/")).select("script").size();
			seo(f, "seo.google_verification", ATTACK);
			HttpResponse<byte[]> r = get(f.http(), "/");
			Document d = doc(r);
			assertThat(metaContent(d, "meta[name=google-site-verification]")).isEqualTo(ATTACK.replace("\u0001", " "));
			assertThat(d.select("script")).hasSize(scripts);
			assertThat(d.select("img")).isEmpty();
			outsideIsShell(body(r));
		}
		finally {
			noSeo();
		}
	}

	static UUID media() throws Exception {
		UUID id = UUID.randomUUID();
		f.sql("INSERT INTO media (id, stored_path, mime_type, width, height, byte_size) VALUES (?, ?, 'image/jpeg', 1, 1, 1)", id,
				"media/2026/12/" + id);
		return id;
	}

	/**
	 * 대표 이미지: A-310 사진(media 행)의 id 만 받고(아니면 422), 자기 사진이 없는 내용 경로의 og:image·twitter:image 가 site-url 기준 절대 주소가 된다. 글의
	 * 표지처럼 자기 사진이 있으면 그것이 먼저다(PD-10). 앱 경로·404 에는 없다. 사진 행이 없어지거나 DB 값이 깨져도 싣지 않고 503 이 아니다.
	 */
	@Test
	void P6B_4_대표_이미지는_사진_id_이고_자기_사진이_없는_내용의_og_image_다() throws Exception {
		Seo op = seoAdmin();
		UUID photo = media();
		String url = "http://site.ondolith.test/api/media/" + photo;
		try {
			for (String bad : List.of("not-a-uuid", UUID.randomUUID().toString(), "../" + photo, photo + " x")) {
				unprocessable(op.save(Map.of("og_image", bad, "noindex", true)), "og_image");
				assertThat(setting("seo.og_image")).as(bad).isNull();
				assertThat(setting("seo.noindex")).isNull();
			}
			assertThat(op.save(Map.of("og_image", " " + photo.toString().toUpperCase(java.util.Locale.ROOT) + " ")).statusCode()).isEqualTo(204);
			assertThat(setting("seo.og_image")).isEqualTo(photo.toString());
			assertThat(op.view().get("og_image").asString()).isEqualTo(photo.toString());
			for (String p : List.of("/", "/about", "/board/b-pub")) {
				Document d = doc(get(f.http(), p));
				assertThat(metaContent(d, "meta[property=og:image]")).as(p).isEqualTo(url);
				assertThat(metaContent(d, "meta[name=twitter:image]")).as(p).isEqualTo(url);
			}
			Document post = doc(get(f.http(), "/board/b-pub/" + visible));
			assertThat(metaContent(post, "meta[property=og:image]")).isEqualTo("http://site.ondolith.test/api/media/" + cover);
			assertThat(metaContent(post, "meta[name=twitter:image]")).isEqualTo("http://site.ondolith.test/api/media/" + cover);
			for (String p : List.of("/login", "/no-such", "/admin")) {
				assertThat(body(get(f.http(), p))).as(p).doesNotContain(photo.toString());
			}
			assertThat(op.logs()).containsExactly("seo.og_image");
			f.sql("DELETE FROM media WHERE id = ?", photo);
			assertThat(doc(get(f.http(), "/")).select("meta[property=og:image]")).isEmpty();
			for (String broken : List.of("x')::uuid", "00000000-0000-0000-0000-00000000000g", "")) {
				seo(f, "seo.og_image", broken);
				HttpResponse<byte[]> r = get(f.http(), "/");
				assertThat(r.statusCode()).as(broken).isEqualTo(200);
				assertThat(doc(r).select("meta[property=og:image], meta[name=twitter:image]")).as(broken).isEmpty();
			}
			assertThat(op.save(Map.of("og_image", "")).statusCode()).isEqualTo(204);
			assertThat(op.view().get("og_image").asString()).isEmpty();
		}
		finally {
			noSeo();
		}
	}

	/** 기본 설명은 A-211 화면으로 옮겼다 — 키(site.description)와 규칙(300자·제어 문자, SettingsController 와 같은 SiteName)이 같다. A-201 저장도 그대로 받는다. */
	@Test
	void P6B_5_기본_설명을_A_211_로_저장한다() throws Exception {
		Seo op = seoAdmin();
		try {
			unprocessable(op.save(Map.of("description", "가".repeat(301), "noindex", true)), "description");
			unprocessable(op.save(Map.of("description", "a\u0001b")), "description");
			assertThat(setting("site.description")).isNull();
			assertThat(setting("seo.noindex")).isNull();
			assertThat(op.save(Map.of("description", " " + "가".repeat(300) + " ")).statusCode()).isEqualTo(204);
			assertThat(setting("site.description")).isEqualTo("가".repeat(300));
			assertThat(op.view().get("description").asString()).isEqualTo("가".repeat(300));
			assertThat(metaContent(doc(get(f.http(), "/")), "meta[name=description]")).isEqualTo("가".repeat(160));
			assertThat(op.logs()).containsExactly("site.description");
			assertThat(op.save(Map.of("noindex", false)).statusCode()).isEqualTo(204);
			assertThat(setting("site.description")).isEqualTo("가".repeat(300));
		}
		finally {
			noSeo();
			f.sql("DELETE FROM settings WHERE key = 'site.description'");
		}
	}

	/** robots.txt 가 설정을 못 읽으면 기본 규칙을 낸다 — 5xx 면 크롤러가 사이트 전체를 읽지 않는다(원문 handler_seo.go robots). */
	/** 422 의 errors 는 화면(SeoPage)의 칸 차례다 — 화면은 첫 오류 칸에 초점을 준다(6-B 검토 M-8). 한 칸이라도 틀리면 아무것도 저장하지 않는다. */
	@Test
	void P6B_5_오류는_화면의_칸_차례로_온다() throws Exception {
		Seo op = seoAdmin();
		try {
			HttpResponse<String> r = op.save(Map.of("og_image", "x", "robots_extra", "Allow: /", "bing_verification", "a.b", "naver_verification", "a.b",
					"google_verification", "a.b", "description", "가".repeat(301), "noindex", true));
			assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
			assertThat(JSON.readTree(r.body()).get("errors").propertyNames()).containsExactly("description", "google_verification", "naver_verification",
					"bing_verification", "robots_extra", "og_image");
			assertThat(setting("seo.noindex")).isNull();
		}
		finally {
			noSeo();
		}
	}

	@Test
	void P6B_1_robots_는_DB_가_죽어도_기본_규칙이다() throws Exception {
		Flaky ds = new Flaky(f.ctx.getBean(javax.sql.DataSource.class));
		SitemapController s = sitemapOn(f, ds, Duration.ZERO);
		String base = s.robots().getBody();
		ds.down = true;
		var r = s.robots();
		assertThat(r.getStatusCode().value()).isEqualTo(200);
		assertThat(r.getBody()).isEqualTo(base);
	}

	// ---- 6-I 로고·파비콘(A-201 사진, FR-310·FR-719)

	/**
	 * 파비콘: 404 밖 모든 껍데기(내용·앱·관리)의 head 에 상대 주소(/api/media/{id})의 <link rel="icon"> 가 하나다 — 접속 출처가 site-url 과 달라도 CSP
	 * img-src 'self' 에 막히지 않게(6-I 검토 I-1, /api/site 와 같다). 지정이 없으면 없다(브라우저 기본). 404 는 설정을
	 * 읽지 않아(P4D-8) 늘 없다. 쿠키가 붙어도 익명과 같다. 사진 행이 없어지거나 DB 값이 깨져도 싣지 않고 503 이 아니다. 빌드 index.html 에는 기본 아이콘이
	 * 없어 둘이 나가지 않는다.
	 */
	@Test
	void P6I_2_파비콘은_404_밖_모든_껍데기에_상대_주소_link_하나다() throws Exception {
		List<String> paths = List.of("/", "/about", "/board/b-pub", "/board/b-pub/" + visible, "/login", "/me", "/admin", "/admin/users");
		assertThat(Files.readString(Path.of("../front/index.html"))).doesNotContainPattern("(?i)rel=[\"']?[^\"'>]*icon");
		UUID photo = media();
		String url = "/api/media/" + photo;
		TestHttp admin = admin();
		try {
			for (String p : paths) {
				assertThat(doc(get(f.http(), p)).select("link[rel~=icon]")).as(p).isEmpty();
			}
			seo(f, "site.favicon", photo.toString());
			for (String p : paths) {
				HttpResponse<byte[]> r = get(f.http(), p);
				assertThat(r.statusCode()).as(p).isEqualTo(200);
				assertThat(doc(r).select("link[rel~=icon]")).as(p).hasSize(1);
				assertThat(doc(r).selectFirst("link[rel~=icon]").attr("rel")).as(p).isEqualTo("icon");
				assertThat(doc(r).selectFirst("link[rel~=icon]").attr("href")).as(p).isEqualTo(url);
				outsideIsShell(body(r));
				same(r, get(admin, p));
			}
			HttpResponse<byte[]> missing = get(f.http(), "/no-such");
			assertThat(missing.statusCode()).isEqualTo(404);
			assertThat(doc(missing).select("link[rel~=icon]")).isEmpty();
			f.sql("DELETE FROM media WHERE id = ?", photo);
			for (String broken : List.of(photo.toString(), "x')::uuid", "00000000-0000-0000-0000-00000000000g", "")) {
				seo(f, "site.favicon", broken);
				for (String p : List.of("/", "/login", "/admin")) {
					HttpResponse<byte[]> r = get(f.http(), p);
					assertThat(r.statusCode()).as(broken + " " + p).isEqualTo(200);
					assertThat(doc(r).select("link[rel~=icon]")).as(broken + " " + p).isEmpty();
				}
			}
		}
		finally {
			f.sql("DELETE FROM settings WHERE key = 'site.favicon'");
		}
	}

	/**
	 * 로고: 홈 JSON-LD Organization 의 logo 가 site-url 기준 절대 주소다(FR-719). Organization 은 상호가 있을 때만이라(PD-10) 상호가 없으면 로고도 싣지 않는다.
	 * 로고가 없거나 사진 행이 없으면 logo 칸 자체가 없다. WebSite 에는 없다. 홈 밖(페이지·게시판·글·상품·앱 경로)의 JSON-LD 에는 없다 — 같은 사진을 파비콘
	 * link 로는 모든 껍데기가 싣는다(6-I 검토 M-3).
	 */
	@Test
	void P6I_3_로고는_홈_Organization_의_절대_주소_logo_다() throws Exception {
		UUID photo = UUID.randomUUID();
		shop.sql("INSERT INTO media (id, stored_path, mime_type, width, height, byte_size) VALUES (?, ?, 'image/png', 1, 1, 1)", photo,
				"media/2026/12/" + photo);
		shop.sql("INSERT INTO settings (key, value) VALUES ('business.name', '상호 표지') ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value");
		UUID cmsPhoto = media();
		try {
			assertThat(ld(get(shop.http(), "/")).get(1).has("logo")).isFalse();
			seo(shop, "site.logo", photo.toString());
			HttpResponse<byte[]> r = get(shop.http(), "/");
			JsonNode ld = ld(r);
			assertThat(ld.get(0).get("@type").asString()).isEqualTo("WebSite");
			assertThat(ld.get(0).has("logo")).isFalse();
			assertThat(ld.get(1).get("@type").asString()).isEqualTo("Organization");
			assertThat(ld.get(1).get("name").asString()).isEqualTo("상호 표지");
			assertThat(ld.get(1).path("logo").asString()).isEqualTo("https://ex.test:8443/api/media/" + photo);
			assertThat(body(get(shop.http(), "/shop"))).doesNotContain(photo.toString());
			assertThat(doc(get(shop.http(), "/shop/p/pr-ok")).select("script[type=application/ld+json]").html()).contains("Product")
				.doesNotContain(photo.toString());
			// 상호가 없는 사이트(cms 픽스처)는 Organization 이 없어 로고도 없다
			seo(f, "site.logo", cmsPhoto.toString());
			assertThat(ld(get(f.http(), "/"))).hasSize(1);
			assertThat(body(get(f.http(), "/"))).doesNotContain(cmsPhoto.toString());
			// 상호를 넣으면 홈 Organization 에만 실린다. 같은 사진을 파비콘으로도 지정해 link 와 JSON-LD 를 가른다
			seo(f, "business.name", "cms 상호");
			seo(f, "site.favicon", cmsPhoto.toString());
			assertThat(ld(get(f.http(), "/")).get(1).path("logo").asString()).isEqualTo("http://site.ondolith.test/api/media/" + cmsPhoto);
			for (String p : List.of("/about", "/board/b-pub", "/board/b-pub/" + visible, "/login", "/admin")) {
				Document d = doc(get(f.http(), p));
				assertThat(d.selectFirst("link[rel~=icon]").attr("href")).as(p).isEqualTo("/api/media/" + cmsPhoto);
				assertThat(d.select("script[type=application/ld+json]").html()).as(p).doesNotContain(cmsPhoto.toString());
			}
			shop.sql("DELETE FROM media WHERE id = ?", photo);
			assertThat(ld(get(shop.http(), "/")).get(1).has("logo")).isFalse();
		}
		finally {
			for (AuthFixture x : List.of(f, shop)) {
				x.sql("DELETE FROM settings WHERE key = 'site.logo'");
			}
			f.sql("DELETE FROM settings WHERE key IN ('business.name', 'site.favicon')");
		}
	}
}
