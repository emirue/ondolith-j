package dev.ondolithj.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.ondolithj.Launcher;
import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.shared.SecurityConfig;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.info.BuildProperties;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;

/** 공개 HTML 껍데기(4-D 스펙 P4D-1·4·5·7). 실제 운영 컨텍스트 + 루프백 가짜 S3 로 본다. */
@ExtendWith(OutputCaptureExtension.class)
class ShellApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static FakeS3 s3;

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		s3 = new FakeS3();
		f = new AuthFixture().start(false, "--ondolithj.shell-url=" + s3.base());
	}

	@AfterAll
	static void stop() {
		f.close();
		s3.close();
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
	void P4D_5_앱_경로는_200_에_noindex_와_사이트_이름_제목() throws Exception {
		f.sql("INSERT INTO settings (key, value) VALUES ('site.name', '껍데기 사이트') ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value");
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
			for (String p : List.of("/login?next=" + to, "/orders/x?u=" + to, "/a/b?u=" + to)) {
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
}
