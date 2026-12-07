package dev.ondolithj.account;

import static dev.ondolithj.auth.AuthFixture.loginBody;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.mail.FakeSmtp;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.AuthenticationManager;
import tools.jackson.databind.json.JsonMapper;

/**
 * P-112 이메일 확인(1-E 스펙 7.5). 시험마다 비밀번호 방식으로 두고 끝나면 auth.% 행을 지운다. 토큰은 가입·로그인 403 재발송으로 받은
 * 메일에서 꺼낸다. 로그인 버킷 공유(T33)는 기본 한도 고정물 SignupLimitTest 에 있다.
 */
@ExtendWith(OutputCaptureExtension.class)
class VerifyApiTest {

	static final String PATH = "/api/account/verify";

	static final String INVALID = "링크가 유효하지 않거나 만료되었습니다";

	static final String WRONG = "비밀번호가 올바르지 않습니다";

	static final String PASS = "signup-pass-3f9a-not-real";

	static final String OTHER = "other-pass-8d2c-not-real";

	static final Duration WAIT = Duration.ofSeconds(10);

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper JSON = JsonMapper.builder().build();

	static AuthFixture f;

	static FakeSmtp smtp;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().start(false, "--ondolithj.rate-limit.signup-ip-per-hour=100000",
				"--ondolithj.mail.retry-delays=50ms,50ms");
		smtp = FakeSmtp.start(new FakeSmtp.Script());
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
	void passwordMethod() throws SQLException {
		f.mail(smtp.port());
		set("auth.signup_method", "password");
	}

	@AfterEach
	void defaults() throws SQLException {
		f.sql("DELETE FROM settings WHERE key LIKE 'auth.%'");
	}

	static void set(String key, String value) throws SQLException {
		f.sql("INSERT INTO settings (key, value) VALUES (?, ?) ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value", key,
				value);
	}

	static String email() {
		return "verify" + SEQ.incrementAndGet() + "@ondolith.test";
	}

	static String token(String link) {
		return link.substring(link.indexOf('#') + 1);
	}

	/** 지금 방식(비밀번호)으로 가입하고 받은 확인 메일의 토큰. */
	static String signedUp(String email) throws Exception {
		assertThat(f.http().post("/api/account/signup", SignupApiTest.body(email, "확인 회원", PASS)).statusCode())
			.isEqualTo(204);
		f.drainMail();
		String link = smtp.await(email, WAIT).firstLink();
		assertThat(link).matches("^http://site\\.ondolith\\.test/verify#[A-Za-z0-9_-]{43}$");
		return token(link);
	}

	/** P-104 로 받은 재설정 메일의 링크. */
	static String forgot(String email) throws Exception {
		assertThat(f.http().post("/api/account/password/forgot", JSON.writeValueAsString(Map.of("email", email)))
			.statusCode()).isEqualTo(204);
		f.drainMail();
		String link = smtp.await(email, WAIT).firstLink();
		assertThat(link).matches("^http://site\\.ondolith\\.test/password/new#[A-Za-z0-9_-]{43}$");
		return link;
	}

	/** 메일 링크의 토큰으로 옮기기 → P-105. */
	static void setPassword(String link, String password) throws Exception {
		TestHttp owner = f.http();
		assertThat(owner.post("/api/account/password/token", JSON.writeValueAsString(Map.of("token", token(link))))
			.statusCode()).isEqualTo(204);
		assertThat(owner.post("/api/account/password/complete", JSON.writeValueAsString(Map.of("password", password)))
			.statusCode()).isEqualTo(204);
	}

	static String body(String token, String password) {
		Map<String, Object> m = new HashMap<>();
		m.put("token", token);
		m.put("password", password);
		return JSON.writeValueAsString(m);
	}

	static HttpResponse<String> verify(String token, String password) throws Exception {
		return f.http().post(PATH, body(token, password));
	}

	static int login(String email, String password) throws Exception {
		return f.http().post("/api/auth/login", loginBody(email, password)).statusCode();
	}

	static void invalid(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(400);
		assertThat(JSON.readTree(r.body()).get("detail").asString()).isEqualTo(INVALID);
	}

	static void wrong(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(422);
		List<String> keys = new ArrayList<>();
		JSON.readTree(r.body()).get("errors").propertyNames().forEach(keys::add);
		assertThat(keys).containsExactly("password");
		assertThat(JSON.readTree(r.body()).at("/errors/password").asString()).isEqualTo(WRONG);
	}

	static String text(String sql, Object... params) throws SQLException {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getString(1);
			}
		}
	}

	static long count(String sql, Object... params) throws SQLException {
		return Long.parseLong(text(sql, params));
	}

	/** 그 계정의 확인 토큰이 하나 있고 쓰이지 않았다. */
	static boolean unused(String email) throws SQLException {
		return count("SELECT count(*) FROM email_verification_tokens t JOIN users u ON u.id = t.user_id "
				+ "WHERE u.email = ? AND t.used_at IS NULL", email) == 1;
	}

	static boolean verified(String email) throws SQLException {
		return count("SELECT count(*) FROM users WHERE email = ? AND email_verified_at IS NOT NULL", email) == 1;
	}

	static boolean noSessionCookie(HttpResponse<String> r) {
		return r.headers().allValues("Set-Cookie").stream().noneMatch(v -> v.startsWith("SESSION="));
	}

	// --- C-1·흐름 ---

	/** E3-5(C-1): 남의 주소로 가입한 사람의 비밀번호를 모르는 메일함 주인·검사기는 토큰을 소모하지 못한다. */
	@Test
	void 비밀번호_방식_남의_주소로_가입한_뒤_링크를_연_사람이_빈_값_userNotFoundPassword_아무_10자를_넣으면_모두_422_토큰_그대로_인증_시각_NULL()
			throws Exception {
		String victim = email();
		String t = signedUp(victim);
		for (String pw : List.of("", "userNotFoundPassword", "any-ten-chars-1")) {
			wrong(verify(t, pw));
		}
		wrong(f.http().post(PATH, JSON.writeValueAsString(Map.of("token", t))));
		assertThat(unused(victim)).isTrue();
		assertThat(verified(victim)).isFalse();
	}

	/** E3-5: 세션·쿠키를 만들지 않고 기준 시각·해시를 옮기지 않는다(6.2.4 P-112 행). */
	@Test
	void 확인_링크에_맞는_비밀번호면_204_인증_시각이_채워지고_같은_토큰_두_번째는_400_그_뒤_로그인_204() throws Exception {
		String e = email();
		String t = signedUp(e);
		String before = text("SELECT sessions_valid_from::text || password_hash FROM users WHERE email = ?", e);
		long sessions = count("SELECT count(*) FROM spring_session");
		HttpResponse<String> r = verify(t, PASS);
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(204);
		assertThat(noSessionCookie(r)).isTrue();
		assertThat(count("SELECT count(*) FROM spring_session")).isEqualTo(sessions);
		assertThat(verified(e)).isTrue();
		assertThat(text("SELECT sessions_valid_from::text || password_hash FROM users WHERE email = ?", e)).isEqualTo(before);
		invalid(verify(t, PASS));
		assertThat(login(e, PASS)).isEqualTo(204);
	}

	@Test
	void 주인이_P104_P105_로_정하면_인증_시각이_채워지고_가입자_비밀번호는_401() throws Exception {
		String e = email();
		signedUp(e);
		setPassword(forgot(e), OTHER);
		assertThat(verified(e)).isTrue();
		assertThat(login(e, PASS)).isEqualTo(401);
		assertThat(login(e, OTHER)).isEqualTo(204);
	}

	// --- 표 나눔·무효 토큰 ---

	/** E3-7(N-27): 확인 토큰은 비밀번호를 정하는 링크가 아니고, 재설정 토큰은 확인 링크가 아니다. */
	@Test
	void 확인_토큰으로_옮기기_POST_는_400_재설정_토큰으로_확인_POST_는_400() throws Exception {
		String e = email();
		String t = signedUp(e);
		invalid(f.http().post("/api/account/password/token", JSON.writeValueAsString(Map.of("token", t))));
		invalid(verify(token(forgot(e)), PASS));
		assertThat(unused(e)).isTrue();
		assertThat(verified(e)).isFalse();
	}

	/** E3-7(계획 해석 4): 읽기 검사가 대조 앞이다 — 무효 토큰은 BCrypt 에 닿지 않는다. 처리기를 세는 관리자로 직접 만든다. */
	@Test
	void 확인_토큰이_무효면_인증_관리자를_부르지_않는다() throws Exception {
		AtomicInteger calls = new AtomicInteger();
		AuthenticationManager real = f.ctx.getBean(AuthenticationManager.class);
		VerifyController c = new VerifyController(f.ctx.getBean(EmailVerification.class), f.ctx.getBean(RateLimiter.class),
				f.ctx.getBean(RateLimitProperties.class), a -> {
					calls.incrementAndGet();
					return real.authenticate(a);
				});
		String used = email();
		String ut = signedUp(used);
		assertThat(c.verify(new VerifyController.VerifyInput(ut, PASS), new MockHttpServletRequest()).getStatusCode()
			.value()).isEqualTo(204);
		String expired = email();
		String et = signedUp(expired);
		f.sql("UPDATE email_verification_tokens t SET expires_at = now() - interval '1 second' FROM users u "
				+ "WHERE u.id = t.user_id AND u.email = ?", expired);
		calls.set(0);
		for (String bad : Arrays.asList(et.substring(1), "A".repeat(43), ut, et, null)) {
			assertThat(c.verify(new VerifyController.VerifyInput(bad, PASS), new MockHttpServletRequest()).getStatusCode()
				.value()).as("%s", bad).isEqualTo(400);
		}
		assertThat(calls.get()).isZero();
	}

	@Test
	void 형식이_틀린_토큰은_같은_400_같은_문구() throws Exception {
		String e = email();
		String t = signedUp(e);
		String rest = t.substring(1);
		List<HttpResponse<String>> rs = new ArrayList<>();
		for (String bad : Arrays.asList(rest, t + "A", "+" + rest, "/" + rest, rest + "=", "A".repeat(10_000), null)) {
			rs.add(verify(bad, PASS));
		}
		rs.add(f.http().post(PATH, "{}"));
		for (HttpResponse<String> r : rs) {
			invalid(r);
			assertThat(r.body()).isEqualTo(rs.get(0).body());
		}
		assertThat(unused(e)).isTrue();
	}

	/** 계획 해석 20: 읽기 검사가 활성 계정만 본다. */
	@Test
	void 비활성_계정의_확인_링크는_400_이다() throws Exception {
		String e = email();
		String t = signedUp(e);
		f.sql("UPDATE users SET is_active = false WHERE email = ?", e);
		invalid(verify(t, PASS));
		assertThat(unused(e)).isTrue();
	}

	// --- 설정이 바뀐 뒤 ---

	/** E3-7(N-31): 확인은 지금 방식·인증·닫힘을 보지 않는다. */
	@Test
	void 방식을_링크로_바꾼_뒤_인증을_끈_뒤_가입을_닫은_뒤에도_받아_둔_확인_링크로_확인된다() throws Exception {
		String a = email();
		String b = email();
		String c = email();
		String ta = signedUp(a);
		String tb = signedUp(b);
		String tc = signedUp(c);
		f.sql("DELETE FROM settings WHERE key = 'auth.signup_method'");
		assertThat(verify(ta, PASS).statusCode()).isEqualTo(204);
		set("auth.email_verification_required", "false");
		assertThat(verify(tb, PASS).statusCode()).isEqualTo(204);
		set("auth.signup_closed", "true");
		assertThat(verify(tc, PASS).statusCode()).isEqualTo(204);
		for (String e : List.of(a, b, c)) {
			assertThat(verified(e)).as(e).isTrue();
		}
	}

	/** E3-12 서버 절반(7.8): 닫기는 새 가입만 막는다. */
	@Test
	void 가입을_닫아도_가입_링크_P105_P104_로그인_403_재발송은_된다() throws Exception {
		f.sql("DELETE FROM settings WHERE key LIKE 'auth.%'");
		String linked = email();
		assertThat(f.http().post("/api/account/signup", SignupApiTest.body(linked, "링크 회원", PASS)).statusCode())
			.isEqualTo(204);
		f.drainMail();
		String signupLink = smtp.await(linked, WAIT).firstLink();
		String forgotten = email();
		f.user(forgotten);
		String pending = email();
		UUID id = f.user(pending);
		f.sql("UPDATE users SET email_verified_at = NULL WHERE id = ?", id);
		set("auth.signup_closed", "true");

		setPassword(signupLink, OTHER);
		assertThat(login(linked, OTHER)).isEqualTo(204);
		forgot(forgotten);
		assertThat(login(pending, AuthFixture.PASSWORD)).isEqualTo(403);
		f.drainMail();
		assertThat(smtp.await(pending, WAIT).firstLink()).matches("^http://site\\.ondolith\\.test/verify#[A-Za-z0-9_-]{43}$");
	}

	// --- Review Focus 2·로그·CSRF ---

	@Test
	void 본문의_token_이나_password_가_null_이면_500_이_아니라_400_또는_422() throws Exception {
		String e = email();
		String t = signedUp(e);
		invalid(verify(null, PASS));
		invalid(f.http().post(PATH, JSON.writeValueAsString(Map.of("password", PASS))));
		wrong(verify(t, null));
		wrong(f.http().post(PATH, JSON.writeValueAsString(Map.of("token", t))));
		assertThat(unused(e)).isTrue();
	}

	@Test
	void CSRF_헤더_없이_보내면_403_이고_토큰은_소모되지_않는다() throws Exception {
		String e = email();
		String t = signedUp(e);
		assertThat(f.http().postRaw(PATH, body(t, PASS)).statusCode()).isEqualTo(403);
		assertThat(unused(e)).isTrue();
		assertThat(verified(e)).isFalse();
	}

	/** T23·T24: 이메일 확인 INFO 한 줄. 토큰·비밀번호·주소가 없고 작업 로그에 남기지 않는다(3.6). */
	@Test
	void 확인_흐름_뒤_앱_로그에_토큰과_비밀번호가_없고_작업_로그_행이_늘지_않는다(CapturedOutput out) throws Exception {
		assertThat(new VerifyController.VerifyInput("x", PASS).toString()).isEqualTo("VerifyInput[]");
		long logs = count("SELECT count(*) FROM operation_logs");
		String e = email();
		String t = signedUp(e);
		wrong(verify(t, OTHER));
		assertThat(verify(t, PASS).statusCode()).isEqualTo(204);
		assertThat(out.getAll().lines().filter(l -> l.contains("이메일 확인")).toList()).hasSize(1)
			.allMatch(l -> l.contains("INFO"));
		assertThat(out.getAll()).doesNotContain(t).doesNotContain(PASS).doesNotContain(OTHER).doesNotContain(e);
		assertThat(count("SELECT count(*) FROM operation_logs")).isEqualTo(logs);
	}
}
