package dev.ondolithj.shared;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.Launcher;
import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.ResultSet;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import org.apache.catalina.Context;
import org.apache.catalina.connector.Connector;
import org.apache.tomcat.util.descriptor.web.FilterMap;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.multipart.MultipartResolver;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 모든 요청 본문 1 MiB(1-C1 스펙 17절 2). 두 컨텍스트, 보안 체인보다 앞. */
class RequestSizeLimitTest {

	static final int MAX = 1_048_576;

	static final String JSON = "application/json";

	static final String FORM = "application/x-www-form-urlencoded";

	static final String MEDIA = "/api/admin/pages/media";

	/** 2 MiB — 1 MiB 상한은 넘고 사진 상한(10 MiB)은 넘지 않는다. */
	static final String LEN_2MIB = "Content-Length: 2097152";

	static final JsonMapper json = JsonMapper.builder().build();

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().start(false, "--spring.main.sources=fixture.size.FormProbeConfig");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	static byte[] bytes(int n) {
		byte[] b = new byte[n];
		Arrays.fill(b, (byte) 'a');
		return b;
	}

	/** {"name":"aaa…"} 가 정확히 n 바이트. */
	static byte[] nameJson(int n) {
		return ("{\"name\":\"" + "a".repeat(n - 11) + "\"}").getBytes(StandardCharsets.UTF_8);
	}

	/** x=aaa… 가 정확히 n 바이트. */
	static byte[] form(int n) {
		return ("x=" + "a".repeat(n - 2)).getBytes(StandardCharsets.US_ASCII);
	}

	static long oplogs() throws Exception {
		try (Connection c = f.db(); ResultSet r = c.createStatement().executeQuery("SELECT count(*) FROM operation_logs")) {
			r.next();
			return r.getLong(1);
		}
	}

	static void tooLarge(HttpResponse<String> r) throws Exception {
		assertThat(r.statusCode()).isEqualTo(413);
		assertThat(r.headers().firstValue("Content-Type")).hasValueSatisfying(v -> assertThat(v).startsWith("application/problem+json"));
		JsonNode body = json.readTree(r.body());
		assertThat(body.path("detail").asString()).isEqualTo("요청 본문이 너무 큽니다");
		assertThat(body.path("title").asString()).isEqualTo("Content Too Large");
		assertThat(body.path("status").asInt()).isEqualTo(413);
		// 요청 값(경로·본문)을 되비추지 않는다
		assertThat(r.body()).doesNotContain("/api/").doesNotContain("aaaa");
	}

	/** chunked 초과의 실제 값(instance 의 경로는 다른 400 과 같다 — 본문 값은 되비추지 않는다): Jackson 이 세는 스트림의 예외를 읽기 실패로 감싸 ApiErrors 의 400 이 된다(계획 「다르게 정한 것」 2). */
	static void chunkedRejected(HttpResponse<String> r) throws Exception {
		assertThat(r.statusCode()).isEqualTo(400);
		assertThat(r.headers().firstValue("Content-Type")).hasValueSatisfying(v -> assertThat(v).startsWith("application/problem+json"));
		assertThat(r.body()).doesNotContain("aaaa");
	}

	/**
	 * 4-B C-1: chunked 본문이 1 MiB 를 크게 넘으면 서버는 400 을 낸 뒤 남은 본문을 읽지 않고 닫는다(max-swallow-size=0). 손님이 400 을 다 읽기
	 * 전에 연결이 끊길 수 있다(경쟁 — macOS 에서 세 번 중 두세 번 끊김). 받으면 chunkedRejected 그대로이고, 어느 쪽이든 500 경로(ApiErrors 의
	 * 「처리하지 못한 예외」)로 가지 않는다.
	 */
	static void chunkedCut(Callable<HttpResponse<String>> send, CapturedOutput out) throws Exception {
		try {
			chunkedRejected(send.call());
		}
		catch (IOException e) {
			// 응답을 다 읽기 전에 서버가 닫았다 — 4-B 스펙이 받아들인 대가
		}
		assertThat(out.getAll()).doesNotContain("처리하지 못한 예외");
	}

	@Test
	void 익명_1MiB_넘는_Content_Length_는_처리기_전에_413() throws Exception {
		long before = oplogs();
		TestHttp anon = f.http();
		tooLarge(anon.send("POST", "/api/admin/settings", JSON, nameJson(MAX + 1), false, false));
		tooLarge(anon.send("POST", "/api/auth/login", JSON, nameJson(MAX + 1), false, false));
		tooLarge(anon.send("PUT", "/api/no-such-path", JSON, bytes(MAX + 1), false, false));
		assertThat(oplogs()).isEqualTo(before);
	}

	@Test
	void 정확히_1MiB_는_막지_않는다() throws Exception {
		f.user("size-admin@ondolith.test", "admin");
		TestHttp admin = f.loginAs("size-admin@ondolith.test");
		for (boolean chunked : List.of(false, true)) {
			HttpResponse<String> r = admin.send("POST", "/api/admin/settings", JSON, nameJson(MAX), chunked, true);
			assertThat(r.statusCode()).as("chunked=%s", chunked).isEqualTo(422);
			assertThat(json.readTree(r.body()).path("errors").has("name")).isTrue();
		}
		// 한 바이트 더: 길이가 있으면 413, chunked 면 세는 스트림이 끊는다
		tooLarge(admin.send("POST", "/api/admin/settings", JSON, nameJson(MAX + 1), false, true));
		chunkedRejected(admin.send("POST", "/api/admin/settings", JSON, nameJson(MAX + 1), true, true));
	}

	/** 상한이 정상 최대 입력을 깨지 않는다 — 한글 200,000자는 약 600 KB 다(스펙 17절 2). */
	@Test
	void 한글_200000자_본문은_상한_안에서_201() throws Exception {
		f.user("size-editor@ondolith.test", "editor");
		TestHttp editor = f.loginAs("size-editor@ondolith.test");
		String body = "<p>" + "가".repeat(199_993) + "</p>";
		byte[] req = json.writeValueAsBytes(java.util.Map.of("slug", "size-max", "title", "제목", "body_html", body));
		assertThat(req.length).isBetween(600_000, MAX);
		HttpResponse<String> r = editor.send("POST", "/api/admin/pages", JSON, req, false, true);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void chunked_1MiB_초과도_끊기고_500_이_아니다(CapturedOutput out) throws Exception {
		chunkedCut(() -> f.http().send("POST", "/api/admin/settings", JSON, nameJson(2 * MAX), true, true), out);
	}

	@Test
	void 폼_Content_Length_초과는_413() throws Exception {
		tooLarge(f.http().send("POST", "/api/admin/settings", FORM, form(MAX + 1), false, false));
		tooLarge(f.http().send("POST", "/api/form-probe", FORM, form(MAX + 1), false, false));
	}

	@Test
	void 폼_chunked_초과는_1MiB_넘게_해석되지_않는다() throws Exception {
		// 탐침이 실제로 chunked 를 받고 매개변수를 읽는다
		HttpResponse<String> small = f.http().send("POST", "/api/form-probe", FORM, form(512 * 1024), true, true);
		assertThat(small.statusCode()).isEqualTo(200);
		assertThat(json.readTree(small.body()).path("length").asInt()).isEqualTo(524_286);
		assertThat(json.readTree(small.body()).path("content_length").asLong()).isEqualTo(-1);

		// Tomcat 11 은 폼 상한을 넘으면 getParameter 에서 던진다 — 탐침이 잡아 -2
		HttpResponse<String> big = f.http().send("POST", "/api/form-probe", FORM, form(1_500_000), true, true);
		assertThat(big.statusCode()).isEqualTo(200);
		assertThat(json.readTree(big.body()).path("length").asInt()).isEqualTo(-2);
		assertThat(json.readTree(big.body()).path("content_length").asLong()).isEqualTo(-1);
		// CSRF 헤더가 없으면 CsrfFilter 가 _csrf 매개변수를 찾느라 폼을 해석한다 — 컨테이너 오류 본문(path)이 아니라 413
		tooLarge(f.http().send("POST", "/api/form-probe", FORM, form(1_500_000), true, false));
	}

	/** PUT·PATCH·DELETE 폼은 FormContentFilter(보안 체인보다 앞)가 MVC 밖에서 읽는다. */
	@Test
	void POST_가_아닌_chunked_폼_초과도_500_이_아니라_413() throws Exception {
		for (boolean csrf : List.of(true, false)) {
			tooLarge(f.http().send("PUT", "/api/admin/settings", FORM, form(2 * MAX), true, csrf));
		}
	}

	/** 크기 필터는 보안 체인보다 앞이라 체인의 헤더 필터를 지나지 않는다(1-C2 스펙 6.4). 두 갈래 모두 본다. */
	@Test
	void _413_에도_API_보안_헤더가_붙는다() throws Exception {
		HttpResponse<String> normal = f.http().get("/api/health");
		assertThat(normal.statusCode()).isEqualTo(200);
		String cache = normal.headers().firstValue("Cache-Control").orElseThrow();
		assertThat(cache).contains("no-store");
		List<HttpResponse<String>> refused = List.of(
				f.http().send("POST", "/api/admin/settings", JSON, nameJson(MAX + 1), false, false),
				f.http().send("PUT", "/api/admin/settings", FORM, form(2 * MAX), true, true));
		for (HttpResponse<String> r : refused) {
			tooLarge(r);
			assertThat(r.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
			assertThat(r.headers().firstValue("Content-Security-Policy")).hasValue("default-src 'none'; frame-ancestors 'none'");
			assertThat(r.headers().firstValue("X-Frame-Options")).hasValue("DENY");
			assertThat(r.headers().firstValue("Cache-Control")).hasValue(cache);
		}
	}

	@Test
	void multipart_해석기가_없다() {
		assertThat(f.ctx.getBeanNamesForType(MultipartResolver.class)).isEmpty();
	}

	/** 실제 Tomcat 필터 순서: 세션·폼·보안 필터보다 앞. */
	@Test
	void 필터가_세션과_보안_체인보다_앞이다() {
		Context web = (Context) ((TomcatWebServer) ((WebServerApplicationContext) f.ctx).getWebServer()).getTomcat()
			.getHost().findChildren()[0];
		List<String> names = Arrays.stream(web.findFilterMaps()).map(FilterMap::getFilterName).toList();
		assertThat(names).contains("requestSizeLimit", "springSessionRepositoryFilter", "springSecurityFilterChain");
		assertThat(names.indexOf("requestSizeLimit")).isLessThan(names.indexOf("springSessionRepositoryFilter"))
			.isLessThan(names.indexOf("springSecurityFilterChain"))
			.isLessThan(names.indexOf("formContentFilter"));
	}

	/** 1-C3 스펙 2.1: POST 이고 경로가 정확히 사진 경로일 때만 10 MiB. 본문은 보내지 않는다(머리만 — 연결 끊김 흔들림을 피한다). */
	@Test
	void 사진_경로만_10MiB_까지_받는다() throws Exception {
		TestHttp anon = f.http();
		// 1 MiB 를 넘어도 413 이 아니다 — CSRF 403(익명). 본문을 기다리지 않는다
		assertThat(anon.headersOnly("POST", MEDIA, "Content-Type: image/jpeg", LEN_2MIB)).isIn(401, 403);
		// 10 MiB + 1 은 필터가 읽기 전에 413 — 보안 헤더 넷(_413_에도_API_보안_헤더가_붙는다 와 같은 값)
		HttpResponse<String> r = anon.send("POST", MEDIA, "image/jpeg", bytes(10_485_761), false, false);
		tooLarge(r);
		assertThat(r.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
		assertThat(r.headers().firstValue("Content-Security-Policy")).hasValue("default-src 'none'; frame-ancestors 'none'");
		assertThat(r.headers().firstValue("X-Frame-Options")).hasValue("DENY");
		assertThat(r.headers().firstValue("Cache-Control")).hasValue("no-cache, no-store, max-age=0, must-revalidate");
	}

	@Test
	void 사진_경로의_변형과_다른_경로는_1MiB_그대로() throws Exception {
		TestHttp anon = f.http();
		assertThat(anon.headersOnly("POST", "/api/admin/pages", "Content-Type: application/json", LEN_2MIB)).isEqualTo(413);
		// 정확히 같지 않으면 1 MiB(fail-closed). ; 와 // 는 방화벽이 400 으로 먼저 막을 수 있다 — 처리기에는 닿지 않는다
		for (String p : List.of(MEDIA + "/", MEDIA + ";x", "/" + MEDIA, "/api/admin/pages/MEDIA", "/api/admin/pages/%6Dedia")) {
			assertThat(anon.headersOnly("POST", p, "Content-Type: image/jpeg", LEN_2MIB)).as(p).isIn(413, 400);
		}
		assertThat(anon.headersOnly("GET", MEDIA, "Content-Type: image/jpeg", LEN_2MIB)).isEqualTo(413);
	}

	/**
	 * Phase 2 스펙 6.5·P2E-4: POST 이고 경로가 정확히 /api/boards/{슬러그 꼴}/media 일 때만 10 MiB. 끝 /·;x·//·대문자(슬러그·경로)·65자
	 * 슬러그·GET 은 1 MiB 에서 413 이다. 인코딩된 / 는 Tomcat 이 필터 앞에서 400 으로 막는다(처리기에 닿지 않고 10 MiB 로 받지 않는다).
	 */
	@Test
	void 게시판_사진_경로의_정확한_꼴만_10MiB_이고_변형은_1MiB() throws Exception {
		TestHttp anon = f.http();
		String ok = "/api/boards/mx/media";
		// 1 MiB 를 넘어도 413 이 아니다 — CSRF 403(익명). 본문을 기다리지 않는다
		assertThat(anon.headersOnly("POST", ok, "Content-Type: image/jpeg", LEN_2MIB)).isIn(401, 403);
		assertThat(anon.headersOnly("POST", "/api/boards/" + "a".repeat(64) + "/media", "Content-Type: image/jpeg", LEN_2MIB))
			.isIn(401, 403);
		for (String p : List.of(ok + "/", ok + ";x", "/" + ok, "/api/boards/MX/media", "/api/boards/mx/MEDIA",
				"/api/boards/" + "a".repeat(65) + "/media", "/api/boards/-mx/media")) {
			assertThat(anon.headersOnly("POST", p, "Content-Type: image/jpeg", LEN_2MIB)).as(p).isEqualTo(413);
		}
		assertThat(anon.headersOnly("GET", ok, "Content-Type: image/jpeg", LEN_2MIB)).isEqualTo(413);
		assertThat(anon.headersOnly("POST", "/api/boards/mx%2Fy/media", "Content-Type: image/jpeg", LEN_2MIB)).isEqualTo(400);
	}

	static final String ATTACH = "/api/boards/mx/posts/0b1c2d3e-4f50-4a6b-8c7d-9e0f1a2b3c4d/attachments";

	/**
	 * Phase 2 스펙 6.5·P2E-13: POST 이고 경로가 정확히 첨부 경로(슬러그 꼴·소문자 UUID)일 때만 20 MiB. 끝 /·;x·//·대문자 UUID·대문자
	 * 경로·65자 슬러그·UUID 아님·GET 은 1 MiB 에서 413 이다. 인코딩된 / 는 Tomcat 이 필터 앞에서 400 으로 막는다. 사진 경로는 10 MiB 그대로다.
	 */
	@Test
	void 첨부_경로의_정확한_꼴만_20MiB_이고_변형은_1MiB() throws Exception {
		TestHttp anon = f.http();
		String len20 = "Content-Length: 20971520";
		assertThat(anon.headersOnly("POST", ATTACH, "Content-Type: text/plain", len20)).isIn(401, 403);
		assertThat(anon.headersOnly("POST", ATTACH, "Content-Type: text/plain", "Content-Length: 20971521")).isEqualTo(413);
		String upper = "/api/boards/mx/posts/0B1C2D3E-4F50-4A6B-8C7D-9E0F1A2B3C4D/attachments";
		for (String p : List.of(ATTACH + "/", ATTACH + ";x", "/" + ATTACH, upper, ATTACH.replace("attachments", "ATTACHMENTS"),
				ATTACH.replace("/mx/", "/" + "a".repeat(65) + "/"), "/api/boards/mx/posts/not-a-uuid/attachments")) {
			assertThat(anon.headersOnly("POST", p, "Content-Type: text/plain", LEN_2MIB)).as(p).isEqualTo(413);
		}
		assertThat(anon.headersOnly("GET", ATTACH, "Content-Type: text/plain", LEN_2MIB)).isEqualTo(413);
		assertThat(anon.headersOnly("POST", ATTACH.replace("/mx/", "/mx%2Fy/"), "Content-Type: text/plain", LEN_2MIB))
			.isEqualTo(400);
		assertThat(anon.headersOnly("POST", "/api/boards/mx/media", "Content-Type: image/jpeg", "Content-Length: 11534336"))
			.isEqualTo(413);
	}

	static final String PRODUCT_IMAGES = "/api/admin/shop/products/0b1c2d3e-4f50-4a6b-8c7d-9e0f1a2b3c4d/images";

	/**
	 * 3-A2 스펙 A2-7·P3A2-18: POST 이고 경로가 정확히 상품 사진 경로(소문자 UUID)일 때만 10 MiB. 끝 /·;x·대문자 UUID·UUID 아님·뒤에 붙은
	 * 조각·GET 은 1 MiB 에서 413 이다. 이 컨텍스트는 cms 라 처리기가 없지만 필터는 코어다.
	 */
	@Test
	void P3A2_18_상품_사진_경로의_정확한_꼴만_10MiB_이고_변형은_1MiB() throws Exception {
		TestHttp anon = f.http();
		assertThat(anon.headersOnly("POST", PRODUCT_IMAGES, "Content-Type: image/png", LEN_2MIB)).isIn(401, 403);
		assertThat(anon.headersOnly("POST", PRODUCT_IMAGES, "Content-Type: image/png", "Content-Length: 10485761")).isEqualTo(413);
		String upper = "/api/admin/shop/products/0B1C2D3E-4F50-4A6B-8C7D-9E0F1A2B3C4D/images";
		for (String p : List.of(PRODUCT_IMAGES + "/", PRODUCT_IMAGES + ";x", upper, "/api/admin/shop/products/x/images",
				PRODUCT_IMAGES + "/1")) {
			assertThat(anon.headersOnly("POST", p, "Content-Type: image/png", LEN_2MIB)).as(p).isEqualTo(413);
		}
		assertThat(anon.headersOnly("GET", PRODUCT_IMAGES, "Content-Type: image/png", LEN_2MIB)).isEqualTo(413);
	}

	/**
	 * 3-E PE-26: /api/webhooks/payment/ 로 시작하는 POST 는 64 KiB 다 — 내리는 쪽이라 접두로 넓힌다(끝 / 변형도 64 KiB). 원본 getRequestURI() 로
	 * 가르므로 퍼센트 인코딩 변형은 1 MiB 다(Task 1 실측 9 — 처리기 첫 줄이 64 KiB 를 다시 본다).
	 */
	@Test
	void P3E_3_웹훅_접두_POST_는_64KiB_이고_인코딩_변형은_1MiB() {
		for (String p : List.of("/api/webhooks/payment/toss", "/api/webhooks/payment/toss/", "/api/webhooks/payment/paypal")) {
			assertThat(RequestSizeLimit.limit(new MockHttpServletRequest("POST", p))).as(p).isEqualTo(65_536);
		}
		assertThat(RequestSizeLimit.limit(new MockHttpServletRequest("GET", "/api/webhooks/payment/toss"))).isEqualTo(MAX);
		MockHttpServletRequest encoded = new MockHttpServletRequest("POST", "/api/webhook%73/payment/toss");
		encoded.setServletPath("/api/webhooks/payment/toss");
		assertThat(RequestSizeLimit.limit(encoded)).isEqualTo(MAX);
		assertThat(RequestSizeLimit.limit(new MockHttpServletRequest("POST", "/api/webhooks/payments/toss"))).isEqualTo(MAX);
	}

	@Test
	void 설치_컨텍스트의_첨부_경로_2MiB_는_404_이고_본문을_읽지_않는다() throws Exception {
		ConfigurableApplicationContext install = Launcher.startInstall(
				Files.createTempDirectory("size").resolve("conf/ondolith-j.properties"), cfg -> {
				}, "--server.port=0", "--server.address=127.0.0.1");
		try {
			TestHttp http = TestHttp.of(install);
			http.get("/api/health");
			String token = http.xsrf();
			assertThat(http.headersOnly("POST", ATTACH, "Content-Type: text/plain", LEN_2MIB, "Cookie: XSRF-TOKEN=" + token,
					"X-XSRF-TOKEN: " + token)).isEqualTo(404);
		}
		finally {
			install.close();
		}
	}

	@Test
	void 설치_컨텍스트의_사진_경로_2MiB_는_404_이고_본문을_읽지_않는다() throws Exception {
		ConfigurableApplicationContext install = Launcher.startInstall(
				Files.createTempDirectory("size").resolve("conf/ondolith-j.properties"), cfg -> {
				}, "--server.port=0", "--server.address=127.0.0.1");
		try {
			TestHttp http = TestHttp.of(install);
			http.get("/api/health");
			String token = http.xsrf();
			assertThat(http.headersOnly("POST", MEDIA, "Content-Type: image/jpeg", LEN_2MIB, "Cookie: XSRF-TOKEN=" + token,
					"X-XSRF-TOKEN: " + token)).isEqualTo(404);
		}
		finally {
			install.close();
		}
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void 설치_컨텍스트에도_걸린다(CapturedOutput out) throws Exception {
		ConfigurableApplicationContext install = Launcher.startInstall(
				Files.createTempDirectory("size").resolve("conf/ondolith-j.properties"), cfg -> {
				}, "--server.port=0", "--server.address=127.0.0.1");
		try {
			TestHttp http = TestHttp.of(install);
			tooLarge(http.send("POST", "/api/install", JSON, bytes(MAX + 1), false, false));
			chunkedCut(() -> http.send("POST", "/api/install", JSON, nameJson(2 * MAX), true, true), out);
		}
		finally {
			install.close();
		}
	}

	/**
	 * 4-B C-1: 본문을 읽지 않고 낸 응답(여기서는 CSRF 403) 뒤에 Tomcat 이 남은 본문을 손님 속도로 읽어 버리며 작업 스레드를 쥐지 않는다
	 * (max-swallow-size=0). 작업 스레드 하나·연결 시한 3초로 띄우고, 1초마다 1바이트를 6번 보내는 동안 health 가 곧바로 답하는지 본다.
	 * JSON 이라 CSRF 필터의 getParameter 가 본문을 읽지 않는다.
	 */
	@Test
	void 본문을_읽지_않고_낸_응답_뒤에_남은_본문을_읽느라_작업_스레드를_쥐지_않는다() throws Exception {
		try (AuthFixture fx = new AuthFixture().start(false, "--server.tomcat.threads.max=1", "--server.tomcat.threads.min-spare=1",
				"--server.tomcat.connection-timeout=3s")) {
			Connector connector = ((TomcatWebServer) ((WebServerApplicationContext) fx.ctx).getWebServer()).getTomcat()
				.getConnector();
			int port = connector.getLocalPort();
			try (Socket slow = new Socket("127.0.0.1", port)) {
				slow.setSoTimeout(5000);
				OutputStream out = slow.getOutputStream();
				out.write(("POST /api/auth/login HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: " + JSON
						+ "\r\nContent-Length: 100000\r\n\r\n0123456789").getBytes(StandardCharsets.US_ASCII));
				out.flush();
				assertThat(new BufferedReader(new InputStreamReader(slow.getInputStream(), StandardCharsets.US_ASCII)).readLine())
					.contains(" 403 ");
				Thread drip = Thread.ofVirtual().start(() -> {
					try {
						for (int i = 0; i < 6; i++) {
							Thread.sleep(1000);
							out.write('x');
							out.flush();
						}
					}
					catch (IOException | InterruptedException e) {
						// 서버가 닫았다
					}
				});
				long t = System.nanoTime();
				try (Socket ok = new Socket("127.0.0.1", port)) {
					ok.setSoTimeout(30000);
					ok.getOutputStream().write("GET /api/health HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n"
						.getBytes(StandardCharsets.US_ASCII));
					assertThat(ok.getInputStream().read()).isNotNegative();
				}
				assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t)).as("health 응답까지 ms").isLessThan(1500);
				drip.join();
			}
			assertThat(connector.getProperty("maxSwallowSize")).isEqualTo(0);
		}
	}
}
