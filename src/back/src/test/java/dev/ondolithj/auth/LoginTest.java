package dev.ondolithj.auth;

import static dev.ondolithj.auth.AuthFixture.PASSWORD;
import static dev.ondolithj.auth.AuthFixture.loginBody;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.mail.FakeSmtp;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;

/** 로그인·로그아웃·DB 세션(1-A 스펙 3절). */
@ExtendWith(OutputCaptureExtension.class)
class LoginTest {

	static final String ADMIN = "admin@ondolith.test";

	static final String UNVERIFIED = "이메일 확인이 끝나지 않았습니다. 받은 메일의 링크를 열고 비밀번호를 넣어 확인하세요. "
			+ "확인 메일은 로그인을 시도할 때 다시 보냅니다(한 시간에 세 번까지). 메일이 오지 않으면 비밀번호 찾기를 쓰거나 사이트 관리자에게 문의하세요.";

	static final Duration WAIT = Duration.ofSeconds(10);

	static final AtomicInteger SEQ = new AtomicInteger();

	static AuthFixture f;

	static FakeSmtp smtp;

	interface Scenario {

		void run() throws Exception;
	}

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().start(false);
		f.user(ADMIN, "admin");
		f.user("inactive@ondolith.test", "admin");
		f.sql("UPDATE users SET is_active = false WHERE email = 'inactive@ondolith.test'");
		smtp = FakeSmtp.start(new FakeSmtp.Script());
		f.mail(smtp.port());
	}

	@AfterAll
	static void stop() throws InterruptedException {
		try {
			smtp.close();
		}
		finally {
			f.close();
		}
	}

	@BeforeEach
	void clean() throws Exception {
		f.sql("DELETE FROM spring_session");
	}

	static HttpResponse<String> login(TestHttp http, String email, String password) throws Exception {
		return http.post("/api/auth/login", loginBody(email, password));
	}

	static String email() {
		return "login" + SEQ.incrementAndGet() + "@ondolith.test";
	}

	/** 인증 시각이 NULL 인 계정(1-E3 — 고정물 기본은 인증됨). */
	static UUID unverified(String email, String... roles) throws Exception {
		UUID id = f.user(email, roles);
		f.sql("UPDATE users SET email_verified_at = NULL WHERE id = ?", id);
		return id;
	}

	static long logins(UUID id) throws Exception {
		try (Connection c = f.db();
				java.sql.PreparedStatement s = c.prepareStatement(
						"SELECT count(*) FROM operation_logs WHERE action = 'auth.login' AND actor_user_id = ?")) {
			s.setObject(1, id);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getLong(1);
			}
		}
	}

	static long rcpts(String to) {
		return smtp.commands().stream()
			.filter(c -> c.toUpperCase(Locale.ROOT).startsWith("RCPT") && c.contains("<" + to + ">")).count();
	}

	static void unverified403(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(403);
		assertThat(ReauthApiTest.JSON.readTree(r.body()).get("type").asString())
			.isEqualTo("urn:ondolithj:problem:email-unverified");
		assertThat(ReauthApiTest.JSON.readTree(r.body()).get("detail").asString()).isEqualTo(UNVERIFIED);
		assertThat(r.headers().allValues("Set-Cookie")).noneMatch(v -> v.startsWith("SESSION="));
	}

	/** 시간 창(한 시간)이 바뀐 실패만 한 번 다시 돈다(MailApiTest.withinOneHour 꼴). 시나리오가 계정을 스스로 새로 만든다. */
	static void withinOneHour(Scenario s) throws Exception {
		long window = System.currentTimeMillis() / 3_600_000;
		try {
			s.run();
		}
		catch (AssertionError | Exception e) {
			if (System.currentTimeMillis() / 3_600_000 == window) {
				throw e;
			}
			s.run();
		}
	}

	@Test
	void 올바른_로그인은_204_이고_관리자_API_가_열린다() throws Exception {
		TestHttp http = f.http();
		assertThat(login(http, ADMIN, PASSWORD).statusCode()).isEqualTo(204);
		assertThat(http.get("/api/admin").statusCode()).isEqualTo(200);
	}

	@Test
	void 이메일은_대소문자와_앞뒤_공백을_무시한다() throws Exception {
		assertThat(login(f.http(), "  Admin@Ondolith.test ", PASSWORD).statusCode()).isEqualTo(204);
	}

	@Test
	void 실패는_원인과_관계없이_같은_401_이다() throws Exception {
		String tooLong = "가".repeat(30); // 90바이트 — BCrypt 72바이트 상한을 넘는다
		List<HttpResponse<String>> rs = List.of(login(f.http(), "nobody@ondolith.test", PASSWORD),
				login(f.http(), ADMIN, "wrong-pass-0000"), login(f.http(), "inactive@ondolith.test", PASSWORD),
				login(f.http(), ADMIN, tooLong));
		for (HttpResponse<String> r : rs) {
			assertThat(r.statusCode()).isEqualTo(401);
			assertThat(r.headers().firstValue("Content-Type")).hasValueSatisfying(v -> assertThat(v).contains("problem+json"));
			assertThat(r.body()).isEqualTo(rs.get(0).body()).contains("이메일 또는 비밀번호가 맞지 않습니다");
		}
	}

	@Test
	void 입력이_너무_길면_422() throws Exception {
		assertThat(login(f.http(), ADMIN, "x".repeat(1001)).statusCode()).isEqualTo(422);
		assertThat(login(f.http(), "a".repeat(250) + "@ondolith.test", PASSWORD).statusCode()).isEqualTo(422);
	}

	@Test
	void 로그인_성공_전에는_세션_행이_생기지_않는다() throws Exception {
		TestHttp http = f.http();
		http.get("/api/admin", "application/json");
		http.get("/api/admin", "text/html");
		http.get("/api/health");
		login(http, ADMIN, "wrong-pass-0000");
		http.postRaw("/api/auth/login", loginBody(ADMIN, PASSWORD)); // CSRF 없음 → 403
		assertThat(f.sessions()).isZero();
	}

	@Test
	void 미리_심은_세션_쿠키로_로그인해도_새_세션이다() throws Exception {
		TestHttp http = f.http();
		String planted = Base64.getEncoder().encodeToString(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));
		http.plant("SESSION", planted);
		HttpResponse<String> r = login(http, ADMIN, PASSWORD);
		assertThat(r.statusCode()).isEqualTo(204);
		// 서버가 새 세션 ID 를 낸다
		String issued = r.headers().allValues("Set-Cookie").stream().filter(v -> v.startsWith("SESSION="))
			.map(v -> v.substring("SESSION=".length(), v.indexOf(';'))).findFirst().orElseThrow();
		assertThat(issued).isNotEqualTo(planted);
		// 공격자가 정한 ID 는 로그인 상태가 아니다
		TestHttp attacker = f.http();
		attacker.plant("SESSION", planted);
		assertThat(attacker.get("/api/admin").statusCode()).isEqualTo(401);
		TestHttp victim = f.http();
		victim.plant("SESSION", issued);
		assertThat(victim.get("/api/admin").statusCode()).isEqualTo(200);
	}

	@Test
	void 다시_로그인하면_세션_ID_와_CSRF_토큰이_바뀌고_옛_ID_는_무효다() throws Exception {
		TestHttp http = f.http();
		login(http, ADMIN, PASSWORD);
		String first = http.cookie("SESSION");
		http.get("/api/health");
		String xsrf = http.xsrf();
		assertThat(login(http, ADMIN, PASSWORD).statusCode()).isEqualTo(204);
		assertThat(http.cookie("SESSION")).isNotEqualTo(first);
		http.get("/api/health");
		assertThat(http.xsrf()).isNotEqualTo(xsrf);
		TestHttp old = f.http();
		old.plant("SESSION", first);
		assertThat(old.get("/api/admin").statusCode()).isEqualTo(401);
	}

	@Test
	void 세션에는_사용자_ID_기준_시각_재인증_시각만_담긴다() throws Exception {
		TestHttp http = f.http();
		Instant before = Instant.now();
		login(http, ADMIN, PASSWORD);
		Instant after = Instant.now();
		String id = new String(Base64.getDecoder().decode(http.cookie("SESSION")), StandardCharsets.UTF_8);
		@SuppressWarnings("unchecked")
		SessionRepository<Session> repo = f.ctx.getBean(SessionRepository.class);
		Session s = repo.findById(id);
		Instant validFrom;
		UUID userId;
		try (Connection c = f.db();
				ResultSet r = c.createStatement()
					.executeQuery("SELECT id, sessions_valid_from FROM users WHERE email = '" + ADMIN + "'")) {
			r.next();
			userId = r.getObject(1, UUID.class);
			validFrom = r.getObject(2, OffsetDateTime.class).toInstant();
		}
		assertThat(s.getAttributeNames()).contains("ondolithj.user_id", "ondolithj.auth_at", "ondolithj.reauth_at")
			.noneMatch(n -> n.contains("SPRING_SECURITY_CONTEXT"));
		// 재인증 창은 로그인 때 앱 시계로 연다(1-B2 스펙 3.1)
		assertThat((Object) s.getAttribute("ondolithj.reauth_at")).isInstanceOfSatisfying(Instant.class,
				t -> assertThat(t).isBetween(before, after));
		assertThat((Object) s.getAttribute("ondolithj.user_id")).isEqualTo(userId.toString());
		assertThat((Object) s.getAttribute("ondolithj.auth_at")).isEqualTo(validFrom);
		// 수명 12시간(D60 NFR-204, server.servlet.session.timeout)이 DB 세션에 닿는다
		assertThat(s.getMaxInactiveInterval()).isEqualTo(java.time.Duration.ofHours(12));
	}

	@Test
	void 로그아웃하면_세션_행이_지워지고_관리자_API_가_닫힌다() throws Exception {
		TestHttp http = f.http();
		login(http, ADMIN, PASSWORD);
		assertThat(f.sessions()).isEqualTo(1);
		assertThat(http.post("/api/auth/logout", "{}").statusCode()).isEqualTo(204);
		assertThat(f.sessions()).isZero();
		assertThat(http.get("/api/admin").statusCode()).isEqualTo(401);
	}

	@Test
	void 세션_쿠키는_HttpOnly_SameSite_Lax_이다() throws Exception {
		HttpResponse<String> r = login(f.http(), ADMIN, PASSWORD);
		String cookie = r.headers().allValues("Set-Cookie").stream().filter(v -> v.startsWith("SESSION=")).findFirst()
			.orElseThrow();
		assertThat(cookie).contains("HttpOnly").contains("SameSite=Lax").doesNotContain("Secure");
	}

	@Test
	void 설정이_secure_면_세션_쿠키에_Secure_가_붙는다() throws Exception {
		try (AuthFixture secure = new AuthFixture().start(true)) {
			secure.user(ADMIN, "admin");
			HttpResponse<String> r = login(secure.http(), ADMIN, PASSWORD);
			assertThat(r.headers().allValues("Set-Cookie")).anyMatch(v -> v.startsWith("SESSION=") && v.contains("Secure"));
			// 아이디 저장 쿠키도 세션 쿠키와 같다(FR-218, 6-A R6)
			assertThat(remembered(rememberLogin(secure.http(), ADMIN, true))).contains("Secure");
		}
	}

	static final String REMEMBER = "ondolithj_remember";

	/** 아이디 저장 칸을 실은 로그인(null 이면 칸을 싣지 않는다). */
	static HttpResponse<String> rememberLogin(TestHttp http, String email, Boolean remember) throws Exception {
		Map<String, Object> body = new java.util.LinkedHashMap<>(Map.of("email", email, "password", PASSWORD));
		if (remember != null) {
			body.put("remember", remember);
		}
		return http.post("/api/auth/login", ReauthApiTest.JSON.writeValueAsString(body));
	}

	/** 아이디 저장 쿠키의 Set-Cookie 줄(없으면 null). */
	static String remembered(HttpResponse<String> r) {
		List<String> lines = r.headers().allValues("Set-Cookie").stream().filter(v -> v.startsWith(REMEMBER + "=")).toList();
		assertThat(lines).hasSizeLessThanOrEqualTo(1);
		return lines.isEmpty() ? null : lines.get(0);
	}

	/** GET /api/auth/remembered 의 email(null 이면 null). */
	static String rememberedEmail(TestHttp http) throws Exception {
		HttpResponse<String> r = http.get("/api/auth/remembered");
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(200);
		var email = ReauthApiTest.JSON.readTree(r.body()).get("email");
		return email == null || email.isNull() ? null : email.asString();
	}

	static String b64(String s) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(s.getBytes(StandardCharsets.UTF_8));
	}

	@Test
	void 아이디_저장을_켜고_로그인하면_이메일만_담은_HttpOnly_SameSite_Lax_30일_쿠키를_auth_API_경로에_쓰고_조회가_돌려준다() throws Exception {
		TestHttp http = f.http();
		assertThat(rememberedEmail(http)).isNull();
		HttpResponse<String> r = rememberLogin(http, "  Admin@Ondolith.test ", true);
		assertThat(r.statusCode()).isEqualTo(204);
		String line = remembered(r);
		assertThat(line).isNotNull().contains("HttpOnly", "SameSite=Lax", "Path=/api/auth;", "Max-Age=2592000")
			.doesNotContain("Secure").doesNotContain(PASSWORD).doesNotContain(b64(PASSWORD));
		// 값은 정규화한 이메일 하나다(비밀번호·세션 값이 섞이지 않는다)
		assertThat(line.substring(REMEMBER.length() + 1, line.indexOf(';'))).isEqualTo(b64(ADMIN));
		assertThat(rememberedEmail(http)).isEqualTo(ADMIN);
		// 로그아웃해도 남는다 — 인증·세션 수명에 쓰지 않는다
		assertThat(http.post("/api/auth/logout", "").statusCode()).isEqualTo(204);
		assertThat(rememberedEmail(http)).isEqualTo(ADMIN);
	}

	@Test
	void 아이디_저장을_끄거나_칸_없이_로그인하면_같은_경로로_지운다() throws Exception {
		for (Boolean off : new Boolean[] { false, null }) {
			TestHttp http = f.http();
			assertThat(remembered(rememberLogin(http, ADMIN, true))).isNotNull();
			String line = remembered(rememberLogin(http, ADMIN, off));
			assertThat(line).as("%s", off).startsWith(REMEMBER + "=;").contains("Max-Age=0", "Path=/api/auth;");
			assertThat(rememberedEmail(http)).isNull();
		}
	}

	@Test
	void 실패한_로그인은_아이디_저장_쿠키를_쓰지도_지우지도_않는다() throws Exception {
		String unverified = email();
		unverified(unverified, "admin");
		TestHttp http = f.http();
		assertThat(remembered(rememberLogin(http, ADMIN, true))).isNotNull();
		HttpResponse<String> wrong = http.post("/api/auth/login",
				ReauthApiTest.JSON.writeValueAsString(Map.of("email", ADMIN, "password", "wrong-pass-7c1d", "remember", true)));
		assertThat(wrong.statusCode()).isEqualTo(401);
		assertThat(remembered(wrong)).isNull();
		HttpResponse<String> blocked = rememberLogin(http, unverified, true);
		unverified403(blocked);
		assertThat(remembered(blocked)).isNull();
		HttpResponse<String> invalid = http.post("/api/auth/login",
				ReauthApiTest.JSON.writeValueAsString(Map.of("email", "", "password", PASSWORD, "remember", false)));
		assertThat(invalid.statusCode()).isEqualTo(422);
		assertThat(remembered(invalid)).isNull();
		assertThat(rememberedEmail(http)).isEqualTo(ADMIN);
	}

	@Test
	void 손댄_아이디_저장_쿠키는_무시한다() throws Exception {
		String tooLong = "a".repeat(243) + "@ondolith.test";
		for (String forged : List.of("%%%", "not base64!", b64(tooLong), b64("admin@ondolith.test\u0007"), b64("no-at-sign"),
				b64("Admin@Ondolith.test"), b64(" admin@ondolith.test"), b64("a b@ondolith.test"), "_-_-", "")) {
			TestHttp http = f.http();
			http.plant(REMEMBER, forged);
			assertThat(rememberedEmail(http)).as(forged).isNull();
		}
		// 바이트가 UTF-8 이 아니어도
		TestHttp http = f.http();
		http.plant(REMEMBER, Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[] { (byte) 0xff, '@', 'a' }));
		assertThat(rememberedEmail(http)).isNull();
		// 254자는 받는다(로그인 칸 상한과 같다)
		TestHttp edge = f.http();
		edge.plant(REMEMBER, b64("a".repeat(240) + "@ondolith.test"));
		assertThat(rememberedEmail(edge)).hasSize(254);
	}

	@Test
	void 쿠키에_쓸_수_없는_글자가_든_이메일도_로그인되고_저장된다() throws Exception {
		String odd = "quo\"te,semi;colon" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(odd, "admin");
		TestHttp http = f.http();
		HttpResponse<String> r = rememberLogin(http, odd, true);
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(204);
		assertThat(rememberedEmail(http)).isEqualTo(odd);
	}

	/**
	 * 1-E 스펙 6.10(T3)·계획 해석 14·15: 살아 있는 세션을 둔 채 해시를 비운다(기준 시각은 그대로). 빈 문자열은 처리기마다 다르다 —
	 * 로그인은 대조에 닿아 401, 재인증·P-109 는 칸 검사 422(버킷 앞). 버킷 reauth:id 는 재인증 둘 + P-109 둘 = 4회로 한도(5) 안이다.
	 */
	@Test
	void 빈_해시_계정은_빈_문자열_userNotFoundPassword_아무_10자로_로그인_재인증_P109_가_모두_실패하고_BCrypt_경고가_없다(
			CapturedOutput out) throws Exception {
		String email = "emptyhash@ondolith.test";
		UUID id = f.user(email, "operator");
		TestHttp http = f.loginAs(email);
		f.sql("UPDATE users SET password_hash = '' WHERE id = ?", id);

		for (String pw : List.of("", "userNotFoundPassword", "any-ten-chars-1")) {
			assertThat(login(f.http(), email, pw).statusCode()).as(pw).isEqualTo(401);
		}
		ReauthApiTest.reauthRequired(ReauthApiTest.reauth(http, "userNotFoundPassword"));
		ReauthApiTest.reauthRequired(ReauthApiTest.reauth(http, "any-ten-chars-1"));
		HttpResponse<String> blank = ReauthApiTest.reauth(http, "");
		assertThat(blank.statusCode()).isEqualTo(422);
		assertThat(ReauthApiTest.JSON.readTree(blank.body()).at("/errors/password").asString()).isEqualTo("필수입니다");
		for (String pw : List.of("userNotFoundPassword", "any-ten-chars-1")) {
			MeApiTest.fieldError(MeApiTest.change(http, pw, MeApiTest.NEW), "current_password", "현재 비밀번호가 올바르지 않습니다");
		}
		MeApiTest.fieldError(MeApiTest.change(http, "", MeApiTest.NEW), "current_password", "필수입니다");

		assertThat(out.getAll()).doesNotContain("Encoded password does not look like BCrypt");
	}

	@Test
	void 로그에_이메일과_비밀번호가_남지_않는다(CapturedOutput out) throws Exception {
		login(f.http(), ADMIN, PASSWORD);
		login(f.http(), ADMIN, "wrong-pass-0000");
		assertThat(out.getAll()).doesNotContain(ADMIN).doesNotContain(PASSWORD).doesNotContain("wrong-pass-0000");
	}

	// --- 1-E3 로그인 미인증 403(스펙 7.3)·로그인 기록 범위(7.7) ---

	/** E3-6: 대조가 맞은 뒤에만 403 이다. 세션 전략·saveContext·재인증 창·auth.login 이 없다. */
	@Test
	void 미확인_계정이_맞는_비밀번호로_로그인하면_403_email_unverified_세션_행_세션_쿠키_auth_login_없음() throws Exception {
		String e = email();
		UUID id = unverified(e, "admin");
		unverified403(login(f.http(), e, PASSWORD));
		assertThat(f.sessions()).isZero();
		assertThat(logins(id)).isZero();
		f.drainMail();
	}

	@Test
	void 미확인_계정에_틀린_비밀번호면_401_이고_403_이_아니다() throws Exception {
		String e = email();
		unverified(e);
		HttpResponse<String> r = login(f.http(), e, "wrong-pass-0000");
		assertThat(r.statusCode()).isEqualTo(401);
		assertThat(r.body()).isEqualTo(login(f.http(), "nobody@ondolith.test", PASSWORD).body());
	}

	/** E3-4: 링크 방식 미완료(빈 해시)는 T3 가 대조에서 401 을 낸다 — 403 에 닿지 않는다. */
	@Test
	void 빈_해시_미확인_계정은_어떤_비밀번호로도_401_이고_403_이_아니다() throws Exception {
		String e = email();
		UUID id = unverified(e);
		f.sql("UPDATE users SET password_hash = '' WHERE id = ?", id);
		for (String pw : List.of("", "userNotFoundPassword", "any-ten-chars-1", PASSWORD)) {
			assertThat(login(f.http(), e, pw).statusCode()).as(pw).isEqualTo(401);
		}
	}

	/** E3-6: 계정 시간당 3 — 넷째는 장벽 뒤에도 메일이 없다. 네 응답은 같다(보냈다고 단정하지 않는다). */
	@Test
	void 로그인_403_은_확인_메일_일감을_넣고_넷째는_넣지_않는다_응답은_같다() throws Exception {
		withinOneHour(() -> {
			String e = email();
			unverified(e);
			List<HttpResponse<String>> rs = new ArrayList<>();
			for (int i = 0; i < 4; i++) {
				rs.add(login(f.http(), e, PASSWORD));
				f.drainMail();
				if (i < 3) {
					assertThat(smtp.await(e, WAIT).firstLink())
						.matches("^http://site\\.ondolith\\.test/verify#[A-Za-z0-9_-]{43}$");
				}
			}
			assertThat(rcpts(e)).isEqualTo(3);
			for (HttpResponse<String> r : rs) {
				unverified403(r);
				assertThat(r.body()).isEqualTo(rs.get(0).body());
			}
		});
	}

	/** E3-6·계획 R-2: 메일이 없어도 403 이다 — 메일 상태로 C-1 이 다시 열리지 않는다. */
	@Test
	void 메일이_없어도_403_응답이_같다() throws Exception {
		String a = email();
		unverified(a);
		HttpResponse<String> withMail = login(f.http(), a, PASSWORD);
		f.drainMail();
		String b = email();
		unverified(b);
		f.sql("DELETE FROM settings WHERE key LIKE 'mail.%'");
		try {
			HttpResponse<String> without = login(f.http(), b, PASSWORD);
			unverified403(without);
			assertThat(without.body()).isEqualTo(withMail.body());
		}
		finally {
			f.mail(smtp.port());
		}
	}

	@Test
	void 인증이_꺼져_있으면_미확인_계정도_로그인_204() throws Exception {
		String e = email();
		unverified(e);
		f.sql("INSERT INTO settings (key, value) VALUES ('auth.email_verification_required', 'false')");
		try {
			assertThat(login(f.http(), e, PASSWORD).statusCode()).isEqualTo(204);
		}
		finally {
			f.sql("DELETE FROM settings WHERE key LIKE 'auth.%'");
		}
	}

	/** 7.3: 403 은 공유 관리자 밖이다 — 확인 API·재인증·P-109 가 같은 관리자로 대조한다. */
	@Test
	void 공유_인증_관리자는_미확인_계정의_맞는_비밀번호를_통과시킨다() throws Exception {
		String e = email();
		unverified(e);
		Authentication a = f.ctx.getBean(AuthenticationManager.class)
			.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(e, PASSWORD));
		assertThat(a.isAuthenticated()).isTrue();
		assertThat(((LoginUser) a.getPrincipal()).verified()).isFalse();
	}

	/** E3-9(EQ25): 로그인 시점 권한에 admin.access 가 있는 계정만 남긴다. admin 은 superuser 라 역할 권한 행이 없다. */
	@Test
	void 회원_로그인은_auth_login_을_남기지_않고_admin_access_보유자는_남긴다_superuser_포함() throws Exception {
		Map<String, Long> expected = Map.of("", 0L, "operator", 1L, "admin", 1L);
		for (Map.Entry<String, Long> x : expected.entrySet()) {
			String e = email();
			UUID id = x.getKey().isEmpty() ? f.user(e) : f.user(e, x.getKey());
			f.loginAs(e);
			assertThat(logins(id)).as(x.getKey()).isEqualTo(x.getValue());
		}
	}
}
