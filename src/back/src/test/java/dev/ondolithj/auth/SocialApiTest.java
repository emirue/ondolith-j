package dev.ondolithj.auth;

import static dev.ondolithj.auth.AuthFixture.PASSWORD;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.account.PasswordReset;
import dev.ondolithj.shared.Seal;
import fixture.social.FakeSocial;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.test.util.AopTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 소셜 로그인(docs/superpowers/specs/2026-12-17-social-login.md)의 시작·콜백·연결·해제. 프로바이더는 127.0.0.1 의 가짜 인가 서버(FakeSocial)다 —
 * 시험이 브라우저 대신 인가 주소의 state 를 읽어 콜백을 부른다. 계정·식별자는 시험마다 새로 만든다.
 */
@ExtendWith(OutputCaptureExtension.class)
class SocialApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper JSON = JsonMapper.builder().build();

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().start(false, "--ondolithj.social.read-timeout=1s");
		for (SocialProvider p : SocialProvider.values()) {
			configure(p, true);
		}
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	/** 키 둘(가짜)을 넣고 켜거나 끈다. 시크릿은 앱의 봉인으로 넣는다. */
	static void configure(SocialProvider p, boolean enabled) throws Exception {
		f.sql("DELETE FROM settings WHERE key LIKE ?", "social." + p.key() + ".%");
		f.sql("INSERT INTO settings (key, value) VALUES (?, ?), (?, ?)", p.clientIdKey(), "fake-client-" + p.key(),
				p.secretKey(), f.ctx.getBean(Seal.class).seal(p.secretKey(), "fake-secret-" + p.key()));
		if (enabled) {
			f.sql("INSERT INTO settings (key, value) VALUES (?, 'true')", p.enabledKey());
		}
	}

	static String uid() {
		return Integer.toString(900_000 + SEQ.incrementAndGet());
	}

	static String email() {
		return "social" + SEQ.incrementAndGet() + "@ondolith.test";
	}

	static void link(UUID user, String provider, String uid) throws Exception {
		f.sql("INSERT INTO social_accounts (user_id, provider, provider_uid) VALUES (?, ?, ?)", user, provider, uid);
	}

	static List<String> links(UUID user) throws Exception {
		List<String> out = new ArrayList<>();
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT provider || ':' || provider_uid FROM social_accounts WHERE user_id = ? ORDER BY 1")) {
			s.setObject(1, user);
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					out.add(r.getString(1));
				}
			}
		}
		return out;
	}

	static Map<String, String> query(String url) {
		Map<String, String> q = new HashMap<>();
		for (String pair : URI.create(url).getRawQuery().split("&")) {
			int i = pair.indexOf('=');
			q.put(pair.substring(0, i), URLDecoder.decode(pair.substring(i + 1), StandardCharsets.UTF_8));
		}
		return q;
	}

	/** 로그인 시작 → 인가 주소(200 을 단언). */
	static String begin(TestHttp http, String provider) throws Exception {
		HttpResponse<String> r = http.post("/api/auth/social/" + provider, "{}");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return JSON.readTree(r.body()).get("authorize_url").asString();
	}

	/** 연결 시작 → 인가 주소(200 을 단언). */
	static String connect(TestHttp http, String provider) throws Exception {
		HttpResponse<String> r = http.post("/api/me/connections/" + provider, "{}");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return JSON.readTree(r.body()).get("authorize_url").asString();
	}

	static HttpResponse<String> callback(TestHttp http, String provider, String code, String state) throws Exception {
		return http.get("/api/auth/social/" + provider + "/callback?code=" + enc(code) + "&state=" + enc(state));
	}

	static String enc(String v) {
		return URLEncoder.encode(v, StandardCharsets.UTF_8);
	}

	/** 302 와 Location(그 밖의 몸은 보지 않는다). */
	static String location(HttpResponse<String> r) {
		assertThat(r.statusCode()).isEqualTo(302);
		return r.headers().firstValue("Location").orElseThrow();
	}

	static Session session(TestHttp http) {
		@SuppressWarnings("unchecked")
		SessionRepository<Session> repo = f.ctx.getBean(SessionRepository.class);
		return repo.findById(new String(Base64.getDecoder().decode(http.cookie("SESSION")), StandardCharsets.UTF_8));
	}

	/** 로그인한 계정의 이메일. 익명이면 null(/api/me 는 공개다). */
	static String me(TestHttp http) throws Exception {
		JsonNode user = JSON.readTree(http.get("/api/me").body()).get("user");
		return user == null || user.isNull() ? null : user.get("email").asString();
	}

	// ── 목록·시작 ──

	@Test
	void 켜지고_키가_있는_프로바이더만_목록에_나온다() throws Exception {
		try {
			configure(SocialProvider.KAKAO, false);
			f.sql("DELETE FROM settings WHERE key = ?", SocialProvider.NAVER.clientIdKey());
			JsonNode body = JSON.readTree(f.http().get("/api/auth/social/providers").body());
			assertThat(body.get("providers").toString()).isEqualTo("[\"google\"]");
			assertThat(f.http().post("/api/auth/social/kakao", "{}").statusCode()).isEqualTo(404);
			assertThat(f.http().post("/api/auth/social/naver", "{}").statusCode()).isEqualTo(404);
		}
		finally {
			configure(SocialProvider.KAKAO, true);
			configure(SocialProvider.NAVER, true);
		}
	}

	@Test
	void 시작은_코드가_아는_프로바이더만_받고_CSRF_가_필요하다() throws Exception {
		assertThat(f.http().post("/api/auth/social/github", "{}").statusCode()).isEqualTo(404);
		assertThat(f.http().post("/api/auth/social/Google", "{}").statusCode()).isEqualTo(404);
		assertThat(f.http().postRaw("/api/auth/social/google", "{}").statusCode()).isEqualTo(403);
	}

	@Test
	void 인가_주소의_콜백은_설정의_사이트_주소이고_Host_와_본문을_따르지_않는다() throws Exception {
		TestHttp http = f.http();
		HttpResponse<String> r = http.post("/api/auth/social/google",
				"{\"redirect_uri\":\"https://evil.example/cb\",\"next\":\"https://evil.example/\",\"state\":\"chosen\"}",
				Map.of("Host", "evil.example", "X-Forwarded-Host", "evil.example"));
		assertThat(r.statusCode()).isEqualTo(200);
		String url = JSON.readTree(r.body()).get("authorize_url").asString();
		assertThat(url).startsWith(FakeSocial.base() + "/google/authorize?");
		Map<String, String> q = query(url);
		assertThat(q.get("redirect_uri")).isEqualTo("http://site.ondolith.test/api/auth/social/google/callback");
		assertThat(q.get("client_id")).isEqualTo("fake-client-google");
		assertThat(q.get("response_type")).isEqualTo("code");
		// 구글은 openid 다음에 profile 이 있어야 한다 — 이메일 범위는 없다
		assertThat(q.get("scope")).isEqualTo("openid profile");
		assertThat(q.get("state")).matches("[A-Za-z0-9_-]{43}").isNotEqualTo("chosen");
		assertThat(url).doesNotContain("evil").doesNotContain("fake-secret");
		assertThat(query(begin(f.http(), "kakao"))).doesNotContainKey("scope");
	}

	// ── 콜백: 로그인 ──

	@Test
	void 연결되지_않은_소셜_계정은_세션_없이_none_이다() throws Exception {
		TestHttp http = f.http();
		String state = query(begin(http, "google")).get("state");
		assertThat(location(callback(http, "google", "uid-" + uid(), state))).isEqualTo("/login?social=none");
		assertThat(me(http)).isNull();
	}

	@Test
	void 연결된_계정은_세션_ID_를_바꿔_로그인하고_비밀번호_계정은_재인증_창을_열지_않는다() throws Exception {
		String email = email();
		UUID id = f.user(email);
		String uid = uid();
		link(id, "google", uid);
		TestHttp http = f.http();
		String state = query(begin(http, "google")).get("state");
		String before = http.cookie("SESSION");
		HttpResponse<String> r = callback(http, "google", "uid-" + uid, state);
		assertThat(location(r)).isEqualTo("/");
		assertThat(http.cookie("SESSION")).isNotEqualTo(before);
		assertThat(me(http)).isEqualTo(email);
		assertThat((Object) session(http).getAttribute(Reauth.AT)).isNull();
		// 회수가 듣는다 — 세션의 authAt 은 연결과 함께 읽은 sessions_valid_from 이다
		f.sql("UPDATE users SET sessions_valid_from = now() + interval '1 second' WHERE id = ?", id);
		assertThat(me(http)).isNull();
	}

	@Test
	void 대기_state_는_10분이_지나면_쓸_수_없다() throws Exception {
		UUID id = f.user(email());
		String uid = uid();
		link(id, "google", uid);
		SocialController c = AopTestUtils.getUltimateTargetObject(f.ctx.getBean(SocialController.class));
		try {
			TestHttp http = f.http();
			String state = query(begin(http, "google")).get("state");
			c.clock = Clock.offset(Clock.systemUTC(), Duration.ofMinutes(9));
			assertThat(location(callback(http, "google", "uid-" + uid, state))).isEqualTo("/");
			c.clock = Clock.systemUTC();
			http = f.http();
			state = query(begin(http, "google")).get("state");
			c.clock = Clock.offset(Clock.systemUTC(), Duration.ofMinutes(10).plusSeconds(1));
			assertThat(location(callback(http, "google", "uid-" + uid, state))).isEqualTo("/login?social=failed");
			assertThat(me(http)).isNull();
			// 연결 대기도 같다
			c.clock = Clock.systemUTC();
			TestHttp member = f.loginAs(email(f.user(email())));
			f.reauthAt(member, Instant.now());
			state = query(connect(member, "kakao")).get("state");
			c.clock = Clock.offset(Clock.systemUTC(), Duration.ofMinutes(10).plusSeconds(1));
			assertThat(location(callback(member, "kakao", "uid-" + uid(), state))).isEqualTo("/me/connections?social=failed");
		}
		finally {
			c.clock = Clock.systemUTC();
		}
	}

	@Test
	void 같은_세션의_앞_계정이_연_재인증_창은_소셜로_들어온_다른_계정에게_남지_않는다() throws Exception {
		String x = email();
		f.user(x);
		UUID v = f.user(email());
		String uid = uid();
		link(v, "google", uid);
		TestHttp http = f.http();
		assertThat(http.post("/api/auth/login", AuthFixture.loginBody(x, AuthFixture.PASSWORD)).statusCode()).isEqualTo(204);
		assertThat((Object) session(http).getAttribute(Reauth.AT)).isInstanceOf(Instant.class);
		String state = query(begin(http, "google")).get("state");
		assertThat(location(callback(http, "google", "uid-" + uid, state))).isEqualTo("/");
		assertThat(me(http)).isNotEqualTo(x).isNotNull();
		assertThat((Object) session(http).getAttribute(Reauth.AT)).isNull();
		HttpResponse<String> r = http.post("/api/me/connections/kakao", "{}");
		assertThat(r.statusCode()).isEqualTo(403);
		assertThat(JSON.readTree(r.body()).get("type").asString()).isEqualTo("urn:ondolithj:problem:reauth-required");
	}

	@Test
	void 비밀번호_없는_계정은_소셜_로그인으로_재인증_창이_열린다() throws Exception {
		UUID id = f.user(email());
		f.sql("UPDATE users SET password_hash = '' WHERE id = ?", id);
		String uid = uid();
		link(id, "kakao", uid);
		TestHttp http = f.http();
		String state = query(begin(http, "kakao")).get("state");
		assertThat(location(callback(http, "kakao", "uid-" + uid, state))).isEqualTo("/");
		assertThat((Object) session(http).getAttribute(Reauth.AT)).isInstanceOf(Instant.class);
	}

	@Test
	void 네이버는_토큰_요청에_state_와_본문_시크릿을_싣고_response_id_로_찾는다() throws Exception {
		UUID id = f.user(email());
		String uid = "naver-" + uid();
		link(id, "naver", uid);
		TestHttp http = f.http();
		String state = query(begin(http, "naver")).get("state");
		FakeSocial.TOKEN_REQUESTS.clear();
		assertThat(location(callback(http, "naver", "uid-" + uid, state))).isEqualTo("/");
		Map<String, String> form = FakeSocial.TOKEN_REQUESTS.getLast().form();
		assertThat(form).containsEntry("state", state).containsEntry("client_secret", "fake-secret-naver")
			.containsEntry("client_id", "fake-client-naver").containsEntry("grant_type", "authorization_code")
			.containsEntry("redirect_uri", "http://site.ondolith.test/api/auth/social/naver/callback");
	}

	@Test
	void 비활성_계정은_소셜로도_거부된다() throws Exception {
		UUID id = f.user(email());
		String uid = uid();
		link(id, "google", uid);
		// 미인증이기도 하다 — 비활성 판정이 미인증 갈래(확인 메일)보다 앞이어야 한다
		f.sql("UPDATE users SET is_active = false, email_verified_at = NULL WHERE id = ?", id);
		TestHttp http = f.http();
		String state = query(begin(http, "google")).get("state");
		assertThat(location(callback(http, "google", "uid-" + uid, state))).isEqualTo("/login?social=failed");
		assertThat(me(http)).isNull();
	}

	@Test
	void 이메일_미인증은_비밀번호_로그인과_같이_막힌다() throws Exception {
		UUID id = f.user(email());
		f.sql("UPDATE users SET email_verified_at = NULL WHERE id = ?", id);
		String uid = uid();
		link(id, "google", uid);
		TestHttp http = f.http();
		String state = query(begin(http, "google")).get("state");
		assertThat(location(callback(http, "google", "uid-" + uid, state))).isEqualTo("/login?social=unverified");
		assertThat(me(http)).isNull();
	}

	@Test
	void 관리자의_소셜_로그인은_작업_로그에_남는다() throws Exception {
		UUID id = f.user(email(), "admin");
		String uid = uid();
		link(id, "google", uid);
		TestHttp http = f.http();
		String state = query(begin(http, "google")).get("state");
		assertThat(location(callback(http, "google", "uid-" + uid, state))).isEqualTo("/");
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT count(*) FROM operation_logs WHERE actor_user_id = ? AND action = 'auth.login'")) {
			s.setObject(1, id);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				assertThat(r.getInt(1)).isEqualTo(1);
			}
		}
	}

	@Test
	void state_는_한_번만_쓰인다() throws Exception {
		UUID id = f.user(email());
		String uid = uid();
		link(id, "google", uid);
		TestHttp http = f.http();
		String state = query(begin(http, "google")).get("state");
		assertThat(location(callback(http, "google", "uid-" + uid, state))).isEqualTo("/");
		// 같은 세션으로 다시 — 로그인은 속성을 옮기므로 버리지 않았다면 다시 지난다
		String after = http.cookie("SESSION");
		assertThat(location(callback(http, "google", "uid-" + uid, state))).isEqualTo("/login?social=failed");
		assertThat(http.cookie("SESSION")).isEqualTo(after);
	}

	@Test
	void 틀린_state_는_실패하고_대기중인_state_도_버린다() throws Exception {
		UUID id = f.user(email());
		String uid = uid();
		link(id, "google", uid);
		TestHttp http = f.http();
		String state = query(begin(http, "google")).get("state");
		assertThat(location(callback(http, "google", "uid-" + uid, state.substring(1) + "x"))).isEqualTo("/login?social=failed");
		assertThat(location(callback(http, "google", "uid-" + uid, state))).isEqualTo("/login?social=failed");
		assertThat(me(http)).isNull();
	}

	@Test
	void 다른_프로바이더의_콜백으로는_state_가_맞아도_실패한다() throws Exception {
		UUID id = f.user(email());
		String uid = uid();
		link(id, "kakao", uid);
		TestHttp http = f.http();
		String state = query(begin(http, "google")).get("state");
		assertThat(location(callback(http, "kakao", "uid-" + uid, state))).isEqualTo("/login?social=failed");
		assertThat(me(http)).isNull();
	}

	@Test
	void 세션이_없는_콜백은_세션을_만들지_않고_실패한다() throws Exception {
		TestHttp http = f.http();
		HttpResponse<String> r = callback(http, "google", "uid-" + uid(), "x".repeat(43));
		assertThat(location(r)).isEqualTo("/login?social=failed");
		assertThat(r.headers().allValues("Set-Cookie")).noneMatch(v -> v.startsWith("SESSION="));
	}

	@Test
	void 프로바이더_오류와_교환_실패는_실패이고_프로바이더의_글과_코드는_로그에_없다(CapturedOutput out) throws Exception {
		TestHttp http = f.http();
		String state = query(begin(http, "google")).get("state");
		HttpResponse<String> r = http.get("/api/auth/social/google/callback?error=access_denied&error_description=" + enc(FakeSocial.LEAK)
				+ "&state=" + enc(state));
		assertThat(location(r)).isEqualTo("/login?social=failed");
		state = query(begin(http, "google")).get("state");
		assertThat(location(callback(http, "google", "bad", state))).isEqualTo("/login?social=failed");
		assertThat(out.getAll()).contains("소셜 로그인 교환 실패: google").doesNotContain(FakeSocial.LEAK).doesNotContain(state)
			.doesNotContain("fake-secret");
	}

	@Test
	void 바깥_호출에는_읽기_시한이_있다() throws Exception {
		TestHttp http = f.http();
		String state = query(begin(http, "google")).get("state");
		long t = System.nanoTime();
		assertThat(location(callback(http, "google", "slow", state))).isEqualTo("/login?social=failed");
		assertThat((System.nanoTime() - t) / 1_000_000).isLessThan(1900);
	}

	@Test
	void 콜백의_목적지는_고정이다() throws Exception {
		UUID id = f.user(email());
		String uid = uid();
		link(id, "google", uid);
		TestHttp http = f.http();
		String state = query(begin(http, "google")).get("state");
		HttpResponse<String> r = http.get("/api/auth/social/google/callback?code=uid-" + uid + "&state=" + enc(state)
				+ "&next=" + enc("https://evil.example/") + "&redirect_uri=" + enc("https://evil.example/"));
		assertThat(location(r)).isEqualTo("/");
	}

	@Test
	void 로그인_시작과_콜백은_IP_분당_한도가_있다() throws Exception {
		RateLimitTest.withinOneWindow(() -> {
			try (AuthFixture g = new AuthFixture().startWith(false, "--ondolithj.rate-limit.social-ip=3")) {
				TestHttp http = g.http();
				// 한도는 프로바이더를 보기 전이다 — 설정이 없어도 센다
				assertThat(http.post("/api/auth/social/google", "{}").statusCode()).isEqualTo(404);
				assertThat(location(http.get("/api/auth/social/google/callback?code=x&state=y"))).isEqualTo("/login?social=failed");
				assertThat(http.post("/api/auth/social/google", "{}").statusCode()).isEqualTo(404);
				RateLimitTest.problem429(http.post("/api/auth/social/google", "{}"));
				assertThat(location(http.get("/api/auth/social/google/callback?code=x&state=y"))).isEqualTo("/login?social=limited");
			}
		});
	}

	/** 로그아웃(쿠키의 세션을 버린다). */
	record SecurityContextLogout(TestHttp http) {

		void run() throws Exception {
			assertThat(http.post("/api/auth/logout", "{}").statusCode()).isEqualTo(204);
		}
	}

	// ── 연결 ──

	@Test
	void 연결_시작은_로그인과_재인증이_필요하다() throws Exception {
		assertThat(f.http().post("/api/me/connections/google", "{}").statusCode()).isEqualTo(401);
		TestHttp http = f.loginAs(email(f.user(email())));
		f.reauthAt(http, null);
		HttpResponse<String> r = http.post("/api/me/connections/google", "{}");
		assertThat(r.statusCode()).isEqualTo(403);
		assertThat(JSON.readTree(r.body()).get("type").asString()).isEqualTo("urn:ondolithj:problem:reauth-required");
		f.reauthAt(http, Instant.now());
		assertThat(http.post("/api/me/connections/github", "{}").statusCode()).isEqualTo(404);
	}

	/** 만든 계정의 이메일(user 가 돌려주는 id 로 읽는다). */
	static String email(UUID id) throws Exception {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement("SELECT email FROM users WHERE id = ?")) {
			s.setObject(1, id);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getString(1);
			}
		}
	}

	@Test
	void 연결하면_목록에_프로바이더와_시각만_나오고_그_계정으로_로그인된다() throws Exception {
		UUID id = f.user(email());
		TestHttp http = f.loginAs(email(id));
		String uid = uid();
		String state = query(connect(http, "kakao")).get("state");
		assertThat(location(callback(http, "kakao", "uid-" + uid, state))).isEqualTo("/me/connections?social=connected");
		assertThat(links(id)).containsExactly("kakao:" + uid);
		HttpResponse<String> list = http.get("/api/me/connections");
		assertThat(list.statusCode()).isEqualTo(200);
		JsonNode body = JSON.readTree(list.body());
		assertThat(body.get("has_password").asBoolean()).isTrue();
		assertThat(body.get("connections")).hasSize(1);
		assertThat(body.at("/connections/0/provider").asString()).isEqualTo("kakao");
		assertThat(body.at("/connections/0/connected_at").isString()).isTrue();
		assertThat(list.body()).doesNotContain(uid);
		TestHttp other = f.http();
		String s2 = query(begin(other, "kakao")).get("state");
		assertThat(location(callback(other, "kakao", "uid-" + uid, s2))).isEqualTo("/");
		assertThat(me(other)).isEqualTo(email(id));
	}

	@Test
	void 같은_이메일이어도_자동으로_연결하지_않는다() throws Exception {
		// 소셜 쪽 이메일을 받지 않는다 — 연결은 로그인한 사람의 시작으로만 생긴다
		UUID id = f.user(email());
		TestHttp http = f.http();
		String state = query(begin(http, "google")).get("state");
		assertThat(location(callback(http, "google", "uid-" + uid(), state))).isEqualTo("/login?social=none");
		assertThat(links(id)).isEmpty();
	}

	@Test
	void 이미_다른_계정에_연결된_소셜_계정과_같은_프로바이더의_두번째_연결은_taken() throws Exception {
		UUID a = f.user(email());
		String uid = uid();
		link(a, "google", uid);
		UUID b = f.user(email());
		TestHttp http = f.loginAs(email(b));
		String state = query(connect(http, "google")).get("state");
		assertThat(location(callback(http, "google", "uid-" + uid, state))).isEqualTo("/me/connections?social=taken");
		link(b, "google", uid());
		state = query(connect(http, "google")).get("state");
		assertThat(location(callback(http, "google", "uid-" + uid(), state))).isEqualTo("/me/connections?social=taken");
		assertThat(links(a)).containsExactly("google:" + uid);
		assertThat(links(b)).hasSize(1);
	}

	@Test
	void 연결_시작과_콜백의_세션_사용자가_다르면_연결하지_않는다() throws Exception {
		UUID a = f.user(email());
		UUID b = f.user(email());
		TestHttp http = f.loginAs(email(a));
		String state = query(connect(http, "google")).get("state");
		// 같은 브라우저에서 다른 계정으로 로그인 — 세션 ID 는 바뀌어도 속성(대기 중인 state)은 남는다
		assertThat(http.post("/api/auth/login", AuthFixture.loginBody(email(b), PASSWORD)).statusCode()).isEqualTo(204);
		assertThat(location(callback(http, "google", "uid-" + uid(), state))).isEqualTo("/me/connections?social=failed");
		assertThat(links(a)).isEmpty();
		assertThat(links(b)).isEmpty();
	}

	@Test
	void 연결_시작_뒤_로그아웃하면_연결하지_않는다() throws Exception {
		UUID a = f.user(email());
		TestHttp http = f.loginAs(email(a));
		String state = query(connect(http, "google")).get("state");
		new SecurityContextLogout(http).run();
		assertThat(location(callback(http, "google", "uid-" + uid(), state))).isEqualTo("/login?social=failed");
		assertThat(links(a)).isEmpty();
	}

	@Test
	void 읽은_뒤_쓰기_전에_회수된_세션은_연결하지_못한다() throws Exception {
		UUID a = f.user(email());
		TestHttp http = f.loginAs(email(a));
		String state = query(connect(http, "google")).get("state");
		// 회수하는 트랜잭션이 행을 쥔 채로 콜백을 보낸다 — 세션 읽기는 지나고 연결 쓰기가 기다린다
		try (Connection c = f.db()) {
			c.setAutoCommit(false);
			try (PreparedStatement s = c.prepareStatement("UPDATE users SET sessions_valid_from = now() + interval '1 second' WHERE id = ?")) {
				s.setObject(1, a);
				s.executeUpdate();
			}
			var pending = http.getAsync("/api/auth/social/google/callback?code=uid-" + uid() + "&state=" + enc(state));
			f.awaitLockWaiters(1);
			c.commit();
			assertThat(location(pending.get())).isEqualTo("/me/connections?social=failed");
		}
		assertThat(links(a)).isEmpty();
	}

	// ── 해제 ──

	static HttpResponse<String> unlink(TestHttp http, String provider) throws Exception {
		return http.send("DELETE", "/api/me/connections/" + provider, "application/json", new byte[0], false, true);
	}

	@Test
	void 해제는_재인증이_필요하고_없는_연결은_404() throws Exception {
		UUID id = f.user(email());
		link(id, "google", uid());
		TestHttp http = f.loginAs(email(id));
		assertThat(unlink(http, "kakao").statusCode()).isEqualTo(404);
		assertThat(unlink(http, "github").statusCode()).isEqualTo(404);
		f.reauthAt(http, null);
		assertThat(unlink(http, "google").statusCode()).isEqualTo(403);
		assertThat(links(id)).hasSize(1);
		f.reauthAt(http, Instant.now());
		assertThat(unlink(http, "google").statusCode()).isEqualTo(204);
		assertThat(links(id)).isEmpty();
		assertThat(f.http().send("DELETE", "/api/me/connections/google", "application/json", new byte[0], false, true).statusCode())
			.isEqualTo(401);
	}

	@Test
	void 비밀번호_없는_계정의_마지막_연결은_해제할_수_없다() throws Exception {
		UUID id = f.user(email());
		link(id, "google", uid());
		link(id, "kakao", uid());
		TestHttp http = f.loginAs(email(id));
		f.sql("UPDATE users SET password_hash = '' WHERE id = ?", id);
		// 비밀번호 대조 뒤 비웠다 — 세션은 그대로다(기준 시각을 옮기지 않았다)
		assertThat(unlink(http, "google").statusCode()).isEqualTo(204);
		HttpResponse<String> r = unlink(http, "kakao");
		assertThat(r.statusCode()).isEqualTo(422);
		assertThat(JSON.readTree(r.body()).get("detail").asString()).isEqualTo("비밀번호를 먼저 설정한 뒤 해제할 수 있습니다");
		assertThat(links(id)).hasSize(1);
		assertThat(JSON.readTree(http.get("/api/me/connections").body()).get("has_password").asBoolean()).isFalse();
	}

	@Test
	void 비밀번호_없는_계정의_동시_해제_둘_중_하나만_지난다() throws Exception {
		UUID id = f.user(email());
		link(id, "google", uid());
		link(id, "naver", uid());
		TestHttp one = f.loginAs(email(id));
		TestHttp two = f.loginAs(email(id));
		f.sql("UPDATE users SET password_hash = '' WHERE id = ?", id);
		try (Connection c = f.db()) {
			c.setAutoCommit(false);
			try (PreparedStatement s = c.prepareStatement("SELECT 1 FROM users WHERE id = ? FOR UPDATE")) {
				s.setObject(1, id);
				s.executeQuery().close();
			}
			var a = one.sendAsync("DELETE", "/api/me/connections/google");
			var b = two.sendAsync("DELETE", "/api/me/connections/naver");
			f.awaitLockWaiters(2);
			c.commit();
			assertThat(List.of(a.get().statusCode(), b.get().statusCode())).containsExactlyInAnyOrder(204, 422);
		}
		assertThat(links(id)).hasSize(1);
	}

	@Test
	void 비밀번호가_있으면_마지막_연결도_해제한다() throws Exception {
		UUID id = f.user(email());
		link(id, "naver", uid());
		TestHttp http = f.loginAs(email(id));
		assertThat(unlink(http, "naver").statusCode()).isEqualTo(204);
		assertThat(links(id)).isEmpty();
	}

	// ── 회수·탈퇴 ──

	@Test
	void 강제_재설정은_연결을_함께_지운다() throws Exception {
		// A-402 처리기는 메일 설정이 있어야 지난다 — 회수 자체(PasswordReset.force)를 부른다
		UUID target = f.user(email());
		link(target, "google", uid());
		assertThat(f.ctx.getBean(PasswordReset.class).force(target, true)).isPresent();
		assertThat(links(target)).isEmpty();
	}

	@Test
	void 탈퇴는_연결을_함께_지운다() throws Exception {
		UUID id = f.user(email());
		link(id, "kakao", uid());
		TestHttp http = f.loginAs(email(id));
		assertThat(http.post("/api/me/withdraw", JSON.writeValueAsString(Map.of("password", PASSWORD))).statusCode()).isEqualTo(204);
		assertThat(links(id)).isEmpty();
	}
}
