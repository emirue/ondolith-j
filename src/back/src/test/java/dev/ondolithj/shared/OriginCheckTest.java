package dev.ondolithj.shared;

import static dev.ondolithj.auth.AuthFixture.PASSWORD;
import static dev.ondolithj.auth.AuthFixture.loginBody;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.ondolithj.Launcher;
import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.catalina.Context;
import org.apache.tomcat.util.descriptor.web.FilterMap;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/**
 * 믿을 프록시·원본 확인(4-A 스펙 PA-1~7, P4A-1~14). 시험의 비밀 값은 가짜 글자다. CloudFront 가 붙일 헤더는 시험이 직접 붙인다.
 * 설정이 있는 컨텍스트 하나를 나눠 쓰고, 한도를 세는 시험은 시험마다 다른 XFF IP 를 쓴다(버킷이 섞이지 않게). 기본 한도(login-ip 10, admin-ip 60).
 */
class OriginCheckTest {

	static final String SECRET = "not-a-real-origin-secret-0000000000";

	static final String FORBIDDEN = "CloudFront 를 거친 요청만 받습니다";

	static final String BAD_XFF = "요청의 X-Forwarded-For 를 읽을 수 없습니다";

	static final String JSON = "application/json";

	static final String WRONG = "wrong-pass-0000";

	static final JsonMapper json = JsonMapper.builder().build();

	static final AtomicInteger SEQ = new AtomicInteger();

	static AuthFixture on;

	@BeforeAll
	static void start() throws Exception {
		on = new AuthFixture().startWith(false, "--ondolithj.origin-secret=" + SECRET);
	}

	@AfterAll
	static void stop() {
		on.close();
	}

	static String email() {
		return "origin" + SEQ.incrementAndGet() + "@ondolith.test";
	}

	/** 바른 헤더와 XFF 한 줄. */
	static Map<String, String> via(String xff) {
		return Map.of(OriginCheck.HEADER, SECRET, "X-Forwarded-For", xff);
	}

	static HttpResponse<String> failedLogin(AuthFixture f, Map<String, String> headers) throws Exception {
		return f.http().post("/api/auth/login", loginBody(email(), WRONG), headers);
	}

	/** 관리자를 만들어 headers 로 로그인하고(204) 그 로그인 작업 로그의 host(ip) — ClientIp.of 의 값이다. */
	static String adminLoginIp(AuthFixture f, Map<String, String> headers) throws Exception {
		String email = email();
		UUID id = f.user(email, "admin");
		HttpResponse<String> r = f.http().post("/api/auth/login", loginBody(email, PASSWORD), headers);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
		try (Connection c = f.db();
				PreparedStatement s = c
					.prepareStatement("SELECT host(ip) FROM operation_logs WHERE action = 'auth.login' AND actor_user_id = ?")) {
			s.setObject(1, id);
			try (ResultSet rs = s.executeQuery()) {
				assertThat(rs.next()).isTrue();
				return rs.getString(1);
			}
		}
	}

	static long oplogs(AuthFixture f) throws Exception {
		try (Connection c = f.db(); ResultSet r = c.createStatement().executeQuery("SELECT count(*) FROM operation_logs")) {
			r.next();
			return r.getLong(1);
		}
	}

	/** 보안 체인 앞의 거부(PA-3): Problem Details, 413 과 같은 헤더 넷, 세션 쿠키 없음. */
	static void refused(HttpResponse<String> r, int status, String detail) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
		assertThat(r.headers().firstValue("Content-Type")).hasValueSatisfying(v -> assertThat(v).startsWith("application/problem+json"));
		assertThat(json.readTree(r.body()).path("detail").asString()).isEqualTo(detail);
		assertThat(r.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
		assertThat(r.headers().firstValue("Content-Security-Policy")).hasValue(SecurityConfig.API_CSP);
		assertThat(r.headers().firstValue("X-Frame-Options")).hasValue("DENY");
		assertThat(r.headers().firstValue("Cache-Control")).hasValue("no-cache, no-store, max-age=0, must-revalidate");
		assertThat(r.headers().allValues("Set-Cookie")).isEmpty();
	}

	static void tooMany(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(429);
		assertThat(r.headers().firstValue("Retry-After")).isPresent();
	}

	interface Scenario {
		void run(int round) throws Exception;
	}

	/**
	 * 운영 한도는 실제 시계의 1분 고정 창이다(RateLimitTest.withinOneWindow 꼴). 창이 바뀐 실패만 한 번 다시 돈다 — 나눠 쓰는 컨텍스트에서는
	 * round 로 다른 IP 를, 시험마다 띄우는 컨텍스트에서는 새 컨텍스트를 쓴다.
	 */
	static void withinOneWindow(Scenario s) throws Exception {
		long window = System.currentTimeMillis() / 60_000;
		try {
			s.run(0);
		}
		catch (AssertionError | Exception e) {
			if (System.currentTimeMillis() / 60_000 == window) {
				throw e;
			}
			s.run(1);
		}
	}

	/**
	 * P4A-4: 시도마다 다른 출처 헤더 넷(varyXff 면 XFF 도)을 바꿔 보내도 작업 로그 ip 는 expected 이고, 로그인 한도 버킷은 하나다(11번째 429).
	 * fixed 는 매번 붙이는 머리다.
	 */
	static void othersIgnored(AuthFixture f, Map<String, String> fixed, boolean varyXff, String expected) throws Exception {
		for (int i = 1; i <= 11; i++) {
			Map<String, String> h = new HashMap<>(fixed);
			h.put("X-Real-IP", "203.0.113." + i);
			h.put("Forwarded", "for=203.0.113." + i);
			h.put("CloudFront-Viewer-Address", "203.0.113." + i + ":443");
			h.put("True-Client-IP", "203.0.113." + i);
			if (varyXff) {
				h.put("X-Forwarded-For", "203.0.113." + i);
			}
			if (i == 1) {
				assertThat(adminLoginIp(f, h)).isEqualTo(expected);
			}
			else if (i <= 10) {
				assertThat(failedLogin(f, h).statusCode()).as("시도 %d", i).isEqualTo(401);
			}
			else {
				tooMany(failedLogin(f, h));
			}
		}
	}

	// ── 단위: ClientIp(PA-5·6) ──

	static MockHttpServletRequest xff(String... lines) {
		MockHttpServletRequest r = new MockHttpServletRequest("GET", "/api/me");
		r.setRemoteAddr("192.0.2.200");
		for (String l : lines) {
			r.addHeader("X-Forwarded-For", l);
		}
		return r;
	}

	@Test
	void PA_5_XFF_한_줄의_마지막_조각을_믿고_속성에_단다() {
		for (String[] c : new String[][] { { "198.51.100.7", "198.51.100.7" }, { "203.0.113.66, 198.51.100.7", "198.51.100.7" },
				{ "203.0.113.66,198.51.100.7 ", "198.51.100.7" }, { "::ffff:192.0.2.2", "192.0.2.2" },
				{ "2001:db8:1:2::a", "2001:db8:1:2:0:0:0:a" } }) {
			MockHttpServletRequest r = xff(c[0]);
			assertThat(ClientIp.trust(r)).as(c[0]).isTrue();
			assertThat(ClientIp.of(r)).as(c[0]).isEqualTo(c[1]);
		}
	}

	@Test
	void PA_5_두_줄이거나_마지막_조각을_읽지_못하면_믿지_않고_속성도_없다() {
		for (MockHttpServletRequest r : List.of(xff(), xff("198.51.100.7", "203.0.113.5"), xff("203.0.113.5, localhost"),
				xff("unknown"), xff("198.51.100.7:443"), xff("198.51.100.7,"), xff(""))) {
			assertThat(ClientIp.trust(r)).as("%s", Collections.list(r.getHeaders("X-Forwarded-For"))).isFalse();
			assertThat(ClientIp.of(r)).isEqualTo("192.0.2.200");
		}
	}

	static String key(String remote) {
		MockHttpServletRequest r = new MockHttpServletRequest();
		r.setRemoteAddr(remote);
		return ClientIp.key(r);
	}

	@Test
	void P4A_7_key_는_IPv6_를_64_로_묶고_IPv4_는_그대로이며_못_읽으면_원래_글자다() {
		assertThat(key("2001:db8:1:2::a")).isEqualTo(key("2001:db8:1:2:ffff::1")).endsWith("/64");
		assertThat(key("2001:db8:1:3::1")).isNotEqualTo(key("2001:db8:1:2::a"));
		assertThat(key("::ffff:192.0.2.2")).isEqualTo("192.0.2.2");
		assertThat(key("192.0.2.2")).isEqualTo("192.0.2.2");
		assertThat(key("not-an-ip")).isEqualTo("not-an-ip");
	}

	// ── 단위: OriginCheck 생성자와 대조(PA-1·2, P4A-6) ──

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void PA_2_P4A_6_빈_값이면_끄고_WARN_한_줄_꼴이_틀리면_값_없이_멈춘다(CapturedOutput out) {
		new OriginCheck("", json);
		assertThat(out.getAll().lines().filter(l -> l.contains("origin.secret 이 없어 원본 확인이 꺼져 있습니다")))
			.singleElement().asString().contains("WARN");
		String short31 = SECRET.substring(0, 31);
		assertThatThrownBy(() -> new OriginCheck(short31, json)).isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("origin.secret").hasMessageNotContaining(short31);
		int before = out.getAll().length();
		new OriginCheck(SECRET, json);
		assertThat(out.getAll().substring(before)).doesNotContain("원본 확인이 꺼져");
		assertThat(out.getAll()).doesNotContain(SECRET);
	}

	/** 앞뒤 공백 붙은 값은 틀린 값이다 — Tomcat 은 헤더 값의 앞뒤 공백을 필터 앞에서 뗄 수 있어 HTTP 대신 여기서 본다. */
	@Test
	void PA_1_대조는_헤더_값을_strip_하지_않는다() throws Exception {
		OriginCheck filter = new OriginCheck(SECRET, json);
		for (String v : List.of(" " + SECRET, SECRET + " ", SECRET)) {
			MockHttpServletRequest req = xff("198.51.100.7");
			req.addHeader(OriginCheck.HEADER, v);
			MockHttpServletResponse res = new MockHttpServletResponse();
			MockFilterChain chain = new MockFilterChain();
			filter.doFilter(req, res, chain);
			boolean right = v.equals(SECRET);
			assertThat(res.getStatus()).as("[%s]", v).isEqualTo(right ? 200 : 403);
			assertThat(chain.getRequest() != null).as("[%s]", v).isEqualTo(right);
		}
	}

	// ── 통합: 설정 있음 ──

	@Test
	void P4A_1_헤더가_없거나_틀리면_어느_경로든_403_이고_거부는_한도에_닿지_않는다() throws Exception {
		long before = oplogs(on);
		TestHttp anon = on.http();
		refused(anon.get("/api/me"), 403, FORBIDDEN);
		refused(anon.postRaw("/api/auth/login", loginBody(email(), PASSWORD)), 403, FORBIDDEN);
		refused(anon.get("/api/admin/pages"), 403, FORBIDDEN);
		refused(anon.postRaw("/api/webhooks/payment/x", "{}"), 403, FORBIDDEN);
		refused(anon.get("/api/no-such-path"), 403, FORBIDDEN);
		refused(anon.postRaw("/api/health", "{}"), 403, FORBIDDEN);
		for (String p : List.of("/api/health/", "/api/health;x", "/API/health")) {
			refused(anon.get(p), 403, FORBIDDEN);
		}
		// 틀린 꼴: 한 글자 다름, 앞 31자, 빈 값, 대소문자, 두 줄 중 첫 줄이 틀림
		for (String bad : List.of(SECRET.substring(0, SECRET.length() - 1) + "1", SECRET.substring(0, 31), "",
				SECRET.toUpperCase(Locale.ROOT))) {
			refused(anon.get("/api/me", Map.of(OriginCheck.HEADER, bad, "X-Forwarded-For", "198.51.100.50")), 403, FORBIDDEN);
		}
		refused(anon.send("GET", "/api/me", JSON, new byte[0], false, false, OriginCheck.HEADER + ": " + SECRET + "x",
				OriginCheck.HEADER + ": " + SECRET, "X-Forwarded-For: 198.51.100.50"), 403, FORBIDDEN);
		// 거부된 로그인 20번(같은 XFF) 뒤에도 바른 헤더의 로그인은 된다 — 그 XFF 의 버킷과 TCP 피어(127.0.0.1)의 버킷 모두
		for (int i = 0; i < 20; i++) {
			Map<String, String> h = i % 2 == 0 ? Map.of("X-Forwarded-For", "198.51.100.51")
					: Map.of(OriginCheck.HEADER, SECRET.substring(1), "X-Forwarded-For", "198.51.100.51");
			refused(anon.post("/api/auth/login", loginBody(email(), WRONG), h), 403, FORBIDDEN);
		}
		assertThat(adminLoginIp(on, via("198.51.100.51"))).isEqualTo("198.51.100.51");
		assertThat(adminLoginIp(on, via("127.0.0.1"))).isEqualTo("127.0.0.1");
		assertThat(oplogs(on)).isEqualTo(before + 2);
	}

	/**
	 * 스펙 P4A-1 의 「앞뒤 공백 붙임」은 HTTP 로 만들 수 없다(실측): Tomcat 이 필터 앞에서 헤더 값의 앞뒤 공백·탭(OWS)을 떼어 맞는 값과 같은 결과다.
	 * 값을 아는 요청이라 위조 길은 아니다. 필터가 strip 하지 않음은 PA_1_대조는_헤더_값을_strip_하지_않는다 가 본다.
	 */
	@Test
	void P4A_1_앞뒤_공백을_붙여_HTTP_로_보내면_Tomcat_이_떼어_맞는_값과_같다() throws Exception {
		TestHttp anon = on.http();
		int plain = anon.headersOnly("GET", "/api/me", OriginCheck.HEADER + ": " + SECRET, "X-Forwarded-For: 198.51.100.52");
		int spaced = anon.headersOnly("GET", "/api/me", OriginCheck.HEADER + ":  " + SECRET + " \t", "X-Forwarded-For: 198.51.100.52");
		assertThat(plain).isNotEqualTo(403);
		assertThat(spaced).isEqualTo(plain);
		assertThat(anon.headersOnly("GET", "/api/me", OriginCheck.HEADER + ":  " + SECRET + "x ", "X-Forwarded-For: 198.51.100.52"))
			.isEqualTo(403);
	}

	@Test
	void P4A_2_XFF_의_마지막_값이_방문자이고_앞_조각을_바꿔도_한_버킷이다() throws Exception {
		assertThat(adminLoginIp(on, via("203.0.113.66, 198.51.100.7"))).isEqualTo("198.51.100.7");
		withinOneWindow(round -> {
			String v = "198.51.100." + (90 + round);
			for (int i = 0; i < 10; i++) {
				assertThat(failedLogin(on, via("203.0.113." + i + ", " + v)).statusCode()).as("시도 %d", i + 1).isEqualTo(401);
			}
			tooMany(failedLogin(on, via("203.0.113.99, " + v)));
		});
	}

	@Test
	void P4A_3_헤더가_맞아도_XFF_를_믿을_수_없으면_400_이고_한도와_기록에_닿지_않는다() throws Exception {
		long before = oplogs(on);
		String admin = email();
		on.user(admin, "admin");
		String body = loginBody(admin, PASSWORD);
		TestHttp http = on.http();
		refused(http.send("POST", "/api/auth/login", JSON, body.getBytes(StandardCharsets.UTF_8), false, true,
				OriginCheck.HEADER + ": " + SECRET, "X-Forwarded-For: 198.51.100.60", "X-Forwarded-For: 203.0.113.60"), 400, BAD_XFF);
		for (String xff : List.of("203.0.113.60, localhost", "unknown", "198.51.100.7:443", "203.0.113.60,")) {
			refused(http.post("/api/auth/login", body, via(xff)), 400, BAD_XFF);
		}
		refused(http.post("/api/auth/login", body, Map.of(OriginCheck.HEADER, SECRET)), 400, BAD_XFF);
		assertThat(oplogs(on)).isEqualTo(before);
		// 같은 계정으로 6번 거부됐다 — 계정 한도(5)에 닿았다면 429 다
		assertThat(http.post("/api/auth/login", body, via("198.51.100.61")).statusCode()).isEqualTo(204);
		assertThat(oplogs(on)).isEqualTo(before + 1);
	}

	/** 구멍 시험: 엣지 IP(TCP 피어)로 돌아가는 설계라면 127.0.0.1 의 새 버킷으로 로그인 처리기에 닿아 401 이다. */
	@Test
	void P4A_3_버킷을_다_쓴_방문자가_XFF_를_두_줄로_보내도_새_버킷을_얻지_못한다() throws Exception {
		withinOneWindow(round -> {
			String v = "198.51.100." + (70 + round);
			for (int i = 0; i < 10; i++) {
				assertThat(failedLogin(on, via(v)).statusCode()).as("시도 %d", i + 1).isEqualTo(401);
			}
			tooMany(failedLogin(on, via(v)));
			refused(on.http().send("POST", "/api/auth/login", JSON, loginBody(email(), WRONG).getBytes(StandardCharsets.UTF_8),
					false, true, OriginCheck.HEADER + ": " + SECRET, "X-Forwarded-For: 203.0.113.70", "X-Forwarded-For: " + v), 400,
					BAD_XFF);
		});
	}

	@Test
	void P4A_4_설정이_있으면_다른_출처_헤더를_무시하고_XFF_마지막_값만_본다() throws Exception {
		withinOneWindow(round -> {
			String v = "198.51.100." + (130 + round);
			othersIgnored(on, via(v), false, v);
		});
	}

	@Test
	void P4A_7_같은_64_의_두_주소는_한_버킷이고_작업_로그에는_전체_주소가_남는다() throws Exception {
		assertThat(adminLoginIp(on, via("2001:db8:1:2::a"))).isEqualTo("2001:db8:1:2::a");
		withinOneWindow(round -> {
			String net = "2001:db8:7:" + (round + 1) + ":";
			for (int i = 0; i < 10; i++) {
				String ip = net + (i % 2 == 0 ? ":a" : "ffff::1");
				assertThat(failedLogin(on, via(ip)).statusCode()).as("%s", ip).isEqualTo(401);
			}
			tooMany(failedLogin(on, via(net + ":b")));
			assertThat(failedLogin(on, via("2001:db8:7:" + (round + 11) + "::1")).statusCode()).isEqualTo(401);
		});
	}

	@Test
	void P4A_9_헤더가_맞으면_로그인_me_CSRF_를_붙인_관리_쓰기가_모두_정상이다() throws Exception {
		String admin = email();
		on.user(admin, "admin");
		TestHttp http = on.http();
		Map<String, String> h = via("198.51.100.100");
		assertThat(http.post("/api/auth/login", loginBody(admin, PASSWORD), h).statusCode()).isEqualTo(204);
		HttpResponse<String> me = http.get("/api/me", h);
		assertThat(me.statusCode()).as(me.body()).isEqualTo(200);
		assertThat(me.body()).contains(admin);
		HttpResponse<String> page = http.post("/api/admin/pages",
				json.writeValueAsString(Map.of("slug", "origin-page", "title", "제목", "body_html", "<p>본문</p>")), h);
		assertThat(page.statusCode()).as(page.body()).isEqualTo(201);
	}

	/** D86 1.12 회귀(원문 TestLoginRateLimitIsPerVisitorBehindTheProxy 꼴): 같은 루프백 피어에서 방문자마다 버킷이 따로다. */
	@Test
	void P4A_10_방문자_A_가_로그인과_관리_한도를_다_써도_방문자_B_는_통과한다() throws Exception {
		withinOneWindow(round -> {
			String a = "198.51.100." + (110 + round);
			String b = "198.51.100." + (120 + round);
			for (int i = 0; i < 10; i++) {
				assertThat(failedLogin(on, via(a)).statusCode()).as("로그인 %d", i + 1).isEqualTo(401);
			}
			tooMany(failedLogin(on, via(a)));
			TestHttp anonA = on.http();
			for (int i = 0; i < 60; i++) {
				assertThat(anonA.get("/api/admin/pages", via(a)).statusCode()).as("관리 %d", i + 1).isIn(401, 403);
			}
			tooMany(anonA.get("/api/admin/pages", via(a)));
			String admin = email();
			on.user(admin, "admin");
			TestHttp userB = on.http();
			assertThat(userB.post("/api/auth/login", loginBody(admin, PASSWORD), via(b)).statusCode()).isEqualTo(204);
			HttpResponse<String> list = userB.get("/api/admin/pages", via(b));
			assertThat(list.statusCode()).as(list.body()).isEqualTo(200);
		});
	}

	@Test
	void P4A_11_헤더가_없어도_GET_api_health_는_200() throws Exception {
		HttpResponse<String> r = on.http().get("/api/health");
		assertThat(r.statusCode()).isEqualTo(200);
		assertThat(r.body()).contains("\"state\"");
	}

	@Test
	void P4A_14_Tomcat_이_필터_앞에서_거부하는_헤더_없는_요청은_200_이_아니고_앱_데이터가_없다() throws Exception {
		HttpResponse<String> r = on.http().get("/api/health%2Fx");
		assertThat(r.statusCode()).isNotEqualTo(200);
		assertThat(r.body()).doesNotContain("\"state\"");
	}

	/** 실제 Tomcat 필터 순서(PA-3): RequestSizeLimit 다음이고 세션·보안 체인보다 앞. */
	@Test
	void PA_3_필터는_크기_제한_다음이고_세션과_보안_체인보다_앞이다() {
		Context web = (Context) ((TomcatWebServer) ((WebServerApplicationContext) on.ctx).getWebServer()).getTomcat()
			.getHost().findChildren()[0];
		List<String> names = Arrays.stream(web.findFilterMaps()).map(FilterMap::getFilterName).toList();
		assertThat(names).contains("requestSizeLimit", "originCheck", "springSessionRepositoryFilter", "springSecurityFilterChain");
		assertThat(names.indexOf("requestSizeLimit")).isLessThan(names.indexOf("originCheck"));
		assertThat(names.indexOf("originCheck")).isLessThan(names.indexOf("springSessionRepositoryFilter"))
			.isLessThan(names.indexOf("springSecurityFilterChain"));
	}

	// ── 통합: 시험마다 띄우는 컨텍스트 ──

	@Test
	void P4A_4_설정이_없으면_XFF_와_다른_출처_헤더를_모두_무시한다() throws Exception {
		withinOneWindow(round -> {
			try (AuthFixture f = new AuthFixture().startWith(false)) {
				othersIgnored(f, Map.of(), true, "127.0.0.1");
			}
		});
	}

	/** PA-7: 클라우드 플랫폼을 감지해도 forwarded 처리가 켜지지 않는다. 설정 없음과 있음을 한 pg 에서 차례로 띄운다. */
	@Test
	void P4A_5_kubernetes_로_띄워도_P4A_4_그대로다() throws Exception {
		withinOneWindow(round -> {
			try (AuthFixture f = new AuthFixture().startWith(false, "--spring.main.cloud-platform=kubernetes")) {
				othersIgnored(f, Map.of(), true, "127.0.0.1");
				f.ctx.close();
				f.ctx = Launcher.startRunning(f.config, "--server.port=0", "--server.address=127.0.0.1",
						"--spring.main.cloud-platform=kubernetes", "--ondolithj.origin-secret=" + SECRET);
				othersIgnored(f, via("203.0.113.66, 198.51.100.7"), false, "198.51.100.7");
			}
		});
	}
}
