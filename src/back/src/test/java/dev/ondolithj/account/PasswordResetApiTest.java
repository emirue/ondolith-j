package dev.ondolithj.account;

import static dev.ondolithj.auth.AuthFixture.PASSWORD;
import static dev.ondolithj.auth.AuthFixture.loginBody;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.mail.FakeSmtp;
import dev.ondolithj.mail.MailQueue;
import dev.ondolithj.mail.MailSettings;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.EmailCheck;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.Seal;
import dev.ondolithj.shared.Turnstile;
import fixture.turnstile.FakeTurnstile;
import jakarta.mail.Multipart;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import tools.jackson.databind.json.JsonMapper;

/**
 * P-104 비밀번호 찾기(1-E 스펙 6.4·6.5)와 토큰 옮기기·P-105 재설정 수행(6.6·6.7). 버킷은 크게 준다 — 한도·넘침은 PasswordResetLimitTest. 받는 주소는 시험마다 고유하고,
 * 「안 왔다」는 장벽(drainMail) 뒤 가짜가 받은 RCPT 명령으로 본다.
 */
@ExtendWith(OutputCaptureExtension.class)
class PasswordResetApiTest {

	static final String PATH = "/api/account/password/forgot";

	static final String NO_MAIL = "이 사이트는 아직 메일을 보낼 수 없어 비밀번호를 재설정할 수 없습니다. 사이트 관리자에게 문의하세요.";

	static final String TOKEN = "/api/account/password/token";

	static final String COMPLETE = "/api/account/password/complete";

	static final String COOKIE = "ondolithj_reset";

	static final String INVALID = "링크가 유효하지 않거나 만료되었습니다";

	static final String NEW_PASSWORD = "reset-pass-7c1d-not-real";

	static final String LINK = "^http://site\\.ondolith\\.test/password/new#([A-Za-z0-9_-]{43})$";

	static final Duration WAIT = Duration.ofSeconds(10);

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper JSON = JsonMapper.builder().build();

	static AuthFixture f;

	static FakeSmtp smtp;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 요청 스레드가 계정 질의를 보내지 않는지 세려고 pg_stat_statements 를 올린다(SiteThemeApiTest 와 같다)
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		f.start(false, "--ondolithj.rate-limit.reset-ip-per-hour=100000", "--ondolithj.mail.retry-delays=50ms,50ms",
				"--ondolithj.mail.io-timeout=10s", "--ondolithj.mail.exchange-timeout=10s");
		f.sql("CREATE EXTENSION pg_stat_statements");
		f.sql("INSERT INTO settings (key, value) VALUES ('site.name', '재설정 사이트')"
				+ " ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value");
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
	void receiving() throws SQLException {
		f.mail(smtp.port());
	}

	static String email() {
		return "forgot" + SEQ.incrementAndGet() + "@ondolith.test";
	}

	static String body(String email) {
		return JSON.writeValueAsString(Map.of("email", email));
	}

	/** 새 클라이언트로 보낸다 — 응답 쿠키를 견줄 수 있게. */
	static HttpResponse<String> forgot(String email) throws Exception {
		return f.http().post(PATH, body(email));
	}

	/** P-104 → 장벽 → 받은 메일의 첫 링크. */
	static String mailedLink(String email) throws Exception {
		assertThat(forgot(email).statusCode()).isEqualTo(204);
		f.drainMail();
		return smtp.await(email, WAIT).firstLink();
	}

	static String mailedToken(String email) throws Exception {
		String link = mailedLink(email);
		return link.substring(link.indexOf('#') + 1);
	}

	/** 옮기기. token 이 null 이면 {"token": null}. */
	static HttpResponse<String> transfer(TestHttp http, String token) throws Exception {
		Map<String, Object> b = new HashMap<>();
		b.put("token", token);
		return http.post(TOKEN, JSON.writeValueAsString(b));
	}

	static String password(String p) {
		return JSON.writeValueAsString(Map.of("password", p));
	}

	/** 재설정 쿠키의 Set-Cookie 줄. */
	static List<String> resetCookies(HttpResponse<String> r) {
		return r.headers().allValues("set-cookie").stream().filter(c -> c.startsWith(COOKIE + "=")).toList();
	}

	static List<String> attrs(String setCookie) {
		return Arrays.stream(setCookie.split(";")).map(String::strip).toList();
	}

	static void invalid(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(400);
		assertThat(JSON.readTree(r.body()).get("detail").asString()).isEqualTo(INVALID);
	}

	static String hash(UUID id) throws SQLException {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement("SELECT password_hash FROM users WHERE id = ?")) {
			s.setObject(1, id);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getString(1);
			}
		}
	}

	/** 쓰지 않은 토큰 행 수. */
	static long unused(UUID id) throws SQLException {
		return one("SELECT count(*) FROM password_reset_tokens WHERE user_id = ? AND used_at IS NULL", id);
	}

	static List<String> cookieNames(HttpResponse<String> r) {
		return r.headers().allValues("set-cookie").stream().map(c -> c.substring(0, c.indexOf('='))).sorted().toList();
	}

	static long one(String sql, Object... params) throws SQLException {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getLong(1);
			}
		}
	}

	static long tokens(UUID id) throws SQLException {
		return one("SELECT count(*) FROM password_reset_tokens WHERE user_id = ?", id);
	}

	/** 사용자를 이메일로 찾는 질의의 호출 수(이 시험의 통계 질의는 뺀다). */
	static long lookups() throws SQLException {
		return one("SELECT coalesce(sum(calls), 0) FROM pg_stat_statements "
				+ "WHERE query ILIKE '%from users%where%email%' AND query NOT ILIKE '%pg_stat_statements%'");
	}

	static boolean rcpt(FakeSmtp s, String to) {
		return s.commands().stream().anyMatch(c -> c.toUpperCase(Locale.ROOT).startsWith("RCPT") && c.contains("<" + to + ">"));
	}

	static void awaitConnections(FakeSmtp s, int n) throws InterruptedException {
		long end = System.nanoTime() + WAIT.toNanos();
		while (s.connections() < n) {
			if (System.nanoTime() > end) {
				throw new AssertionError("가짜 SMTP 연결이 " + n + "개가 되지 않았습니다");
			}
			Thread.sleep(20);
		}
	}

	static void same204(List<HttpResponse<String>> rs) {
		for (HttpResponse<String> r : rs) {
			assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(204);
			assertThat(r.body()).isEmpty();
			assertThat(cookieNames(r)).isEqualTo(cookieNames(rs.get(0)));
		}
	}

	@Test
	void 있는_주소_없는_주소_비활성_주소에_같은_204() throws Exception {
		String active = email();
		String inactive = email();
		String none = email();
		f.user(active);
		UUID off = f.user(inactive);
		f.sql("UPDATE users SET is_active = false WHERE id = ?", off);

		same204(List.of(forgot(active), forgot(none), forgot(inactive)));
		f.drainMail();
		assertThat(smtp.await(active, WAIT).rcpts()).containsExactly(active);
		assertThat(rcpt(smtp, none)).isFalse();
		assertThat(rcpt(smtp, inactive)).isFalse();
		assertThat(tokens(off)).isZero();
	}

	/** 6-C: 숨은 칸(website-url)을 채운 요청은 있는 주소·없는 주소 모두 정상과 같은 204 이고 토큰·메일이 없다. 정상 요청은 그대로 메일이 간다. */
	@Test
	void 숨은_칸을_채운_요청은_있는_주소_없는_주소_모두_정상과_같은_204_이고_토큰과_메일이_없다() throws Exception {
		String normal = email();
		String active = email();
		String none = email();
		f.user(normal);
		UUID id = f.user(active);
		String trapped = "http://spam.example/";
		same204(List.of(forgot(normal), f.http().post(PATH, JSON.writeValueAsString(Map.of("email", active, "website-url", trapped))),
				f.http().post(PATH, JSON.writeValueAsString(Map.of("email", none, "website-url", trapped)))));
		f.drainMail();
		assertThat(smtp.await(normal, WAIT).rcpts()).containsExactly(normal);
		assertThat(rcpt(smtp, active)).isFalse();
		assertThat(rcpt(smtp, none)).isFalse();
		assertThat(tokens(id)).isZero();
	}

	/**
	 * 6-G(FR-216): Turnstile 이 켜지면 토큰 없는 요청은 있는 주소·없는 주소 모두 같은 422(원문 P-104 「계정 유무와 무관한 같은 답」)이고 토큰·메일이 없다.
	 * 숨은 칸과 달리 204 로 숨기지 않는다 — 사람이 위젯을 다시 풀 수 있게. 통과한 토큰이면 메일이 간다.
	 */
	@Test
	void Turnstile_이_켜지면_토큰_없는_요청은_같은_422_이고_통과하면_메일이_간다() throws Exception {
		String active = email();
		UUID id = f.user(active);
		f.sql("INSERT INTO settings (key, value) VALUES ('turnstile.site_key', '0x-fake-site-key'), ('turnstile.secret_key', ?)",
				f.ctx.getBean(Seal.class).seal("turnstile.secret_key", "fake-turnstile-secret-31c"));
		try {
			HttpResponse<String> a = forgot(active);
			HttpResponse<String> b = forgot(email());
			for (HttpResponse<String> r : List.of(a, b)) {
				assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(422);
				assertThat(JSON.readTree(r.body()).get("detail").asString()).isEqualTo("자동 입력 방지 확인을 통과하지 못했습니다. 다시 시도하세요.");
				assertThat(JSON.readTree(r.body()).has("errors")).isFalse();
			}
			assertThat(a.body()).isEqualTo(b.body());
			f.drainMail();
			assertThat(tokens(id)).isZero();
			assertThat(f.http().post(PATH, JSON.writeValueAsString(Map.of("email", active, "cf-turnstile-response", "pass-reset")))
				.statusCode()).isEqualTo(204);
			f.drainMail();
			assertThat(smtp.await(active, WAIT).rcpts()).containsExactly(active);
			assertThat(tokens(id)).isEqualTo(1);
		}
		finally {
			f.sql("DELETE FROM settings WHERE key LIKE 'turnstile.%'");
			FakeTurnstile.REQUESTS.clear();
		}
	}

	/** 6-C: 숨은 칸은 이메일 검사 뒤다(원문 차례) — 주소가 틀리면 채워 있어도 errors.email 의 422 다. */
	@Test
	void 숨은_칸을_채워도_주소가_틀리면_주소의_422_다() throws Exception {
		HttpResponse<String> r = f.http().post(PATH, JSON.writeValueAsString(Map.of("email", "not-an-email", "website-url", "x")));
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(422);
		assertThat(JSON.readTree(r.body()).get("errors").propertyNames()).containsExactly("email");
	}

	/** 6-C: 숨은 칸 검사는 reset-ip 버킷 뒤라 걸러진 요청도 한도를 하나씩 쓴다(SignupApiTest 와 같은 꼴 — 새 제한기로 처리기를 직접 부른다). */
	@Test
	void 숨은_칸을_채운_요청도_reset_ip_한도를_쓴다() throws Exception {
		// 고정 시계 — hit 사이에 시간 창이 바뀌지 않게
		RateLimiter hourly = new RateLimiter(Clock.fixed(Instant.now(), ZoneOffset.UTC), Duration.ofHours(1), 10);
		PasswordResetController c = new PasswordResetController(f.ctx.getBean(MailSettings.class), f.ctx.getBean(MailQueue.class),
				f.ctx.getBean(PasswordReset.class), f.ctx.getBean(EmailCheck.class), hourly, f.ctx.getBean(RateLimitProperties.class),
				f.ctx.getBean(PasswordEncoder.class), f.ctx.getBean(OperationLog.class), false, f.ctx.getBean(Turnstile.class));
		MockHttpServletRequest request = new MockHttpServletRequest();
		String active = email();
		UUID id = f.user(active);
		for (int i = 0; i < 2; i++) {
			assertThat(c.forgot(new PasswordResetController.ForgotInput(active, "http://spam.example/", null), request).getStatusCode().value())
				.isEqualTo(204);
		}
		// 둘을 이미 썼으면 한도 2 인 셋째 요청(정상)은 막힌다
		assertThat(hourly.hit("reset-ip:" + ClientIp.key(request), 2).allowed()).isFalse();
		f.drainMail();
		assertThat(tokens(id)).isZero();
		assertThat(rcpt(smtp, active)).isFalse();
	}

	@Test
	void 재설정_메일은_text_plain_한_파트_첫_주소가_토큰_링크이고_그_줄_전체가_링크() throws Exception {
		String to = email();
		UUID id = f.user(to);
		assertThat(forgot(to).statusCode()).isEqualTo(204);
		f.drainMail();
		FakeSmtp.Received got = smtp.await(to, WAIT);
		assertThat(got.message().getContentType().toLowerCase(Locale.ROOT)).startsWith("text/plain; charset=utf-8");
		assertThat(got.message().getContent()).isNotInstanceOf(Multipart.class);
		assertThat(got.message().getSubject()).isEqualTo("[재설정 사이트] 비밀번호 재설정");
		String link = got.firstLink();
		assertThat(link).matches(LINK);
		assertThat(got.text().lines().filter(l -> l.contains("password/new")).toList()).containsExactly(link);
		assertThat(f.ctx.getBean(PasswordReset.class).check(link.substring(link.indexOf('#') + 1))).contains(id);
	}

	@Test
	void Host_와_X_Forwarded_를_바꿔도_링크는_site_url_로_시작한다() throws Exception {
		String to = email();
		f.user(to);
		HttpResponse<String> r = f.http().post(PATH, body(to), Map.of("Host", "evil.test", "X-Forwarded-Host",
				"evil.test", "X-Forwarded-Proto", "http", "Origin", "https://evil.test"));
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(204);
		f.drainMail();
		String link = smtp.await(to, WAIT).firstLink();
		assertThat(link).startsWith("http://site.ondolith.test/").doesNotContain("evil");
	}

	@Test
	void 요청_스레드는_계정을_보지_않는다() throws Exception {
		String a = email();
		String b = email();
		String none = email();
		f.user(a);
		UUID bid = f.user(b);
		try (FakeSmtp held = FakeSmtp.start(new FakeSmtp.Script().holdGreeting())) {
			try {
				f.mail(held.port());
				assertThat(forgot(a).statusCode()).isEqualTo(204);
				// A 의 조회·발급이 끝나고 발송 스레드가 인사에서 멈췄다 — 그 뒤의 셈은 요청 스레드 몫만이다
				awaitConnections(held, 1);
				long q0 = lookups();
				same204(List.of(forgot(b), forgot(none)));
				assertThat(lookups()).isEqualTo(q0);
				assertThat(tokens(bid)).isZero();

				held.release();
				held.await(a, WAIT);
				held.await(b, WAIT);
				f.drainMail();
				// 패턴이 맞는 질의를 센다는 증거: 발송 스레드가 B·없는 주소를 찾았다
				assertThat(lookups()).isEqualTo(q0 + 2);
				assertThat(tokens(bid)).isEqualTo(1);
			}
			finally {
				held.release();
				f.mail(smtp.port());
			}
		}
	}

	@Test
	void 대소문자와_앞뒤_공백이_섞인_주소도_그_계정에_간다() throws Exception {
		f.user("reset-case@ondolith.test");
		assertThat(f.http().post(PATH, body("  Reset-Case@Ondolith.test ")).statusCode()).isEqualTo(204);
		f.drainMail();
		assertThat(smtp.await("reset-case@ondolith.test", WAIT).rcpts()).containsExactly("reset-case@ondolith.test");
	}

	@Test
	void 메일_설정이_없으면_409_이고_토큰도_일감도_없다() throws Exception {
		String active = email();
		String none = email();
		UUID id = f.user(active);
		try {
			f.sql("DELETE FROM settings WHERE key LIKE 'mail.%'");
			HttpResponse<String> one = forgot(active);
			HttpResponse<String> two = forgot(none);
			for (HttpResponse<String> r : List.of(one, two)) {
				assertThat(r.statusCode()).isEqualTo(409);
				assertThat(JSON.readTree(r.body()).get("detail").asString()).isEqualTo(NO_MAIL);
			}
			assertThat(one.body()).isEqualTo(two.body());
			assertThat(tokens(id)).isZero();
		}
		finally {
			f.mail(smtp.port());
		}
		f.drainMail();
		assertThat(rcpt(smtp, active)).isFalse();
		assertThat(rcpt(smtp, none)).isFalse();
		assertThat(tokens(id)).isZero();
	}

	@Test
	void P104_와_관리자_생성의_이메일에_CR_LF_탭이_있으면_422_이고_일감이_없다() throws Exception {
		String admin = email();
		f.user(admin, "admin");
		TestHttp http = f.loginAs(admin);
		long users = one("SELECT count(*) FROM users");
		int commands = smtp.commands().size();
		for (String bad : List.of("a\r\nb@ondolith.test", "a\tb@ondolith.test",
				"a@ondolith.test\r\nBcc: someone@example.test")) {
			HttpResponse<String> r = f.http().post(PATH, body(bad));
			assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(422);
			assertThat(JSON.readTree(r.body()).at("/errors/email").isString()).isTrue();

			HttpResponse<String> c = http.post("/api/admin/users",
					JSON.writeValueAsString(Map.of("email", bad, "display_name", "이름", "password", "create-pass-5e1f-not-real")));
			assertThat(c.statusCode()).as("%s", c.body()).isEqualTo(422);
			assertThat(JSON.readTree(c.body()).at("/errors/email").isString()).isTrue();
		}
		f.drainMail();
		assertThat(smtp.commands()).hasSize(commands);
		assertThat(one("SELECT count(*) FROM users")).isEqualTo(users);
	}

	@Test
	void P104_를_되풀이해도_작업_로그_행이_늘지_않는다() throws Exception {
		// 앞 시험의 일감이 남긴 행이 기준값 뒤에 끼지 않게 먼저 비운다
		f.drainMail();
		long before = one("SELECT count(*) FROM operation_logs");
		String active = email();
		f.user(active);
		String none = email();
		for (int i = 0; i < 5; i++) {
			assertThat(forgot(active).statusCode()).isEqualTo(204);
			assertThat(forgot(none).statusCode()).isEqualTo(204);
		}
		f.drainMail();
		assertThat(one("SELECT count(*) FROM operation_logs")).isEqualTo(before);
	}

	@Test
	void 흐름_뒤_앱_로그에_토큰과_받는_주소가_없다(CapturedOutput out) throws Exception {
		String to = email();
		f.user(to);
		String none = email();
		assertThat(forgot(to).statusCode()).isEqualTo(204);
		assertThat(forgot(none).statusCode()).isEqualTo(204);
		f.drainMail();
		String link = smtp.await(to, WAIT).firstLink();
		String token = link.substring(link.indexOf('#') + 1);
		assertThat(out.getAll()).doesNotContain(token).doesNotContain(to).doesNotContain(none).contains("재설정 요청");
	}

	@Test
	void 옮기기는_토큰을_쓰지_않는다_두_번_204() throws Exception {
		String to = email();
		UUID id = f.user(to);
		String t = mailedToken(to);
		assertThat(transfer(f.http(), t).statusCode()).isEqualTo(204);
		assertThat(transfer(f.http(), t).statusCode()).isEqualTo(204);
		assertThat(unused(id)).isEqualTo(1);
		assertThat(tokens(id)).isEqualTo(1);
	}

	@Test
	void 쿠키는_HttpOnly_SameSite_Strict_Path_하나_Max_Age_1800_이하() throws Exception {
		String to = email();
		f.user(to);
		String t = mailedToken(to);
		HttpResponse<String> ok = transfer(f.http(), t);
		assertThat(ok.statusCode()).isEqualTo(204);
		assertThat(resetCookies(ok)).hasSize(1);
		List<String> a = attrs(resetCookies(ok).get(0));
		assertThat(a.get(0)).isEqualTo(COOKIE + "=" + t);
		assertThat(a).contains("HttpOnly", "SameSite=Strict").noneMatch(x -> x.equalsIgnoreCase("Secure"));
		assertThat(a.stream().filter(x -> x.startsWith("Path="))).containsExactly("Path=" + COMPLETE);
		assertThat(a.stream().filter(x -> x.startsWith("Max-Age=")).map(x -> Long.parseLong(x.substring(8))))
			.singleElement().satisfies(m -> assertThat(m).isBetween(1L, 1800L));

		HttpResponse<String> bad = transfer(f.http(), "A".repeat(43));
		invalid(bad);
		assertThat(resetCookies(bad)).hasSize(1);
		List<String> b = attrs(resetCookies(bad).get(0));
		assertThat(b.get(0)).isEqualTo(COOKIE + "=");
		assertThat(b).contains("HttpOnly", "SameSite=Strict", "Path=" + COMPLETE, "Max-Age=0");
	}

	@Test
	void 재설정_수행은_쿠키에서만_토큰을_읽는다_본문만이면_400() throws Exception {
		String to = email();
		UUID id = f.user(to);
		String t = mailedToken(to);
		String before = hash(id);
		invalid(f.http().post(COMPLETE, JSON.writeValueAsString(Map.of("token", t, "password", NEW_PASSWORD))));
		assertThat(hash(id)).isEqualTo(before);
		assertThat(unused(id)).isEqualTo(1);
	}

	@Test
	void 본문의_email_user_id_는_읽지_않는다() throws Exception {
		String a = email();
		String b = email();
		UUID aid = f.user(a);
		UUID bid = f.user(b);
		String t = mailedToken(a);
		String bHash = hash(bid);
		TestHttp http = f.http();
		assertThat(transfer(http, t).statusCode()).isEqualTo(204);
		HttpResponse<String> r = http.post(COMPLETE,
				JSON.writeValueAsString(Map.of("password", NEW_PASSWORD, "email", b, "user_id", bid.toString())));
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(204);
		assertThat(hash(bid)).isEqualTo(bHash);
		assertThat(hash(aid)).isNotEqualTo(bHash);
		assertThat(f.http().post("/api/auth/login", loginBody(a, NEW_PASSWORD)).statusCode()).isEqualTo(204);
	}

	@Test
	void 비밀번호_칸_오류_422_뒤에는_쿠키가_남고_고치면_204() throws Exception {
		String to = email();
		UUID id = f.user(to);
		String t = mailedToken(to);
		TestHttp http = f.http();
		assertThat(transfer(http, t).statusCode()).isEqualTo(204);
		HttpResponse<String> r = http.post(COMPLETE, password("short"));
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(422);
		assertThat(JSON.readTree(r.body()).at("/errors/password").isString()).isTrue();
		assertThat(resetCookies(r)).isEmpty();
		assertThat(http.cookie(COOKIE)).isEqualTo(t);
		assertThat(unused(id)).isEqualTo(1);

		HttpResponse<String> ok = http.post(COMPLETE, password(NEW_PASSWORD));
		assertThat(ok.statusCode()).as("%s", ok.body()).isEqualTo(204);
		assertThat(resetCookies(ok)).singleElement().satisfies(c -> assertThat(attrs(c)).contains("Max-Age=0"));
		assertThat(http.cookie(COOKIE)).isNull();
	}

	@Test
	void CSRF_헤더_없이_보내면_세_경로_모두_403_이고_토큰은_소모되지_않는다() throws Exception {
		String to = email();
		UUID id = f.user(to);
		String t = mailedToken(to);
		String before = hash(id);
		String other = email();
		f.user(other);
		TestHttp http = f.http();
		assertThat(transfer(http, t).statusCode()).isEqualTo(204);

		assertThat(http.postRaw(PATH, body(other)).statusCode()).isEqualTo(403);
		assertThat(http.postRaw(TOKEN, JSON.writeValueAsString(Map.of("token", t))).statusCode()).isEqualTo(403);
		assertThat(http.postRaw(COMPLETE, password(NEW_PASSWORD)).statusCode()).isEqualTo(403);
		assertThat(unused(id)).isEqualTo(1);
		assertThat(hash(id)).isEqualTo(before);
		f.drainMail();
		assertThat(rcpt(smtp, other)).isFalse();

		assertThat(http.post(COMPLETE, password(NEW_PASSWORD)).statusCode()).isEqualTo(204);
	}

	@Test
	void 같은_토큰으로_동시에_두_번_보내면_204_는_하나() throws Exception {
		String to = email();
		f.user(to);
		String t = mailedToken(to);
		TestHttp one = f.http();
		TestHttp two = f.http();
		one.plant(COOKIE, t);
		two.plant(COOKIE, t);
		CompletableFuture<HttpResponse<String>> a = one.postAsync(COMPLETE, password(NEW_PASSWORD), WAIT);
		CompletableFuture<HttpResponse<String>> b = two.postAsync(COMPLETE, password(NEW_PASSWORD), WAIT);
		assertThat(Stream.of(a.get(), b.get()).map(HttpResponse::statusCode).sorted()).containsExactly(204, 400);
	}

	@Test
	void 형식이_틀린_토큰은_같은_400_같은_문구() throws Exception {
		String to = email();
		UUID id = f.user(to);
		String t = mailedToken(to);
		String rest = t.substring(1);
		for (String bad : Arrays.asList(rest, t + "A", "+" + rest, "/" + rest, rest + "=", "A".repeat(10_000), null)) {
			invalid(transfer(f.http(), bad));
		}
		invalid(f.http().post(TOKEN, "{}"));
		for (String bad : List.of(rest, t + "A", "+" + rest, rest + "=")) {
			TestHttp http = f.http();
			http.plant(COOKIE, bad);
			invalid(http.post(COMPLETE, password(NEW_PASSWORD)));
		}
		assertThat(unused(id)).isEqualTo(1);
	}

	@Test
	void 비활성_계정의_토큰은_무효이고_소모되지_않는다() throws Exception {
		String to = email();
		UUID id = f.user(to);
		String t = mailedToken(to);
		f.sql("UPDATE users SET is_active = false WHERE id = ?", id);
		invalid(transfer(f.http(), t));
		TestHttp http = f.http();
		http.plant(COOKIE, t);
		invalid(http.post(COMPLETE, password(NEW_PASSWORD)));
		assertThat(unused(id)).isEqualTo(1);
	}

	@Test
	void 사용자_갱신이_0행이면_400_이고_토큰은_남는다() throws Exception {
		String to = email();
		UUID id = f.user(to);
		String t = mailedToken(to);
		String before = hash(id);
		f.sql("CREATE FUNCTION reset_skip() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RETURN NULL; END $$");
		f.sql("CREATE TRIGGER reset_skip BEFORE UPDATE ON users FOR EACH ROW WHEN (OLD.id = '" + id
				+ "') EXECUTE FUNCTION reset_skip()");
		try {
			TestHttp http = f.http();
			assertThat(transfer(http, t).statusCode()).isEqualTo(204);
			invalid(http.post(COMPLETE, password(NEW_PASSWORD)));
			assertThat(unused(id)).isEqualTo(1);
			assertThat(hash(id)).isEqualTo(before);
		}
		finally {
			f.sql("DROP TRIGGER reset_skip ON users");
			f.sql("DROP FUNCTION reset_skip()");
		}
	}

	@Test
	void 성공하면_그_계정의_세션은_401_새_비밀번호로_로그인_204_옛_비밀번호_401_세션을_만들지_않는다() throws Exception {
		String to = email();
		UUID id = f.user(to);
		TestHttp old = f.loginAs(to);
		String t = mailedToken(to);
		long sessions = one("SELECT count(*) FROM spring_session");
		TestHttp http = f.http();
		assertThat(transfer(http, t).statusCode()).isEqualTo(204);
		HttpResponse<String> r = http.post(COMPLETE, password(NEW_PASSWORD));
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(204);
		assertThat(r.headers().allValues("set-cookie")).noneMatch(c -> c.startsWith("SESSION="));
		assertThat(http.cookie("SESSION")).isNull();
		assertThat(one("SELECT count(*) FROM spring_session")).isEqualTo(sessions);
		// 소모한 행과 형제 토큰이 함께 지워진다(1-E2 계획 해석 27)
		assertThat(tokens(id)).isZero();

		assertThat(old.post("/api/me/display-name", JSON.writeValueAsString(Map.of("display_name", "새 이름"))).statusCode())
			.isEqualTo(401);
		assertThat(JSON.readTree(old.get("/api/me").body()).get("user").isNull()).isTrue();
		assertThat(f.http().post("/api/auth/login", loginBody(to, NEW_PASSWORD)).statusCode()).isEqualTo(204);
		assertThat(f.http().post("/api/auth/login", loginBody(to, PASSWORD)).statusCode()).isEqualTo(401);

		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT actor_user_id, actor_email, target_type, summary "
						+ "FROM operation_logs WHERE action = 'auth.password_reset' AND target_id = ?")) {
			s.setString(1, id.toString());
			try (ResultSet rs = s.executeQuery()) {
				assertThat(rs.next()).isTrue();
				assertThat(rs.getObject(1, UUID.class)).isEqualTo(id);
				assertThat(rs.getString(2)).isEqualTo(to);
				assertThat(rs.getString(3)).isEqualTo("user");
				assertThat(rs.getString(4)).isEmpty();
				assertThat(rs.next()).isFalse();
			}
		}
	}

	@Test
	void 흐름_뒤_앱_로그에_토큰_링크_비밀번호가_없다(CapturedOutput out) throws Exception {
		String to = email();
		f.user(to);
		String link = mailedLink(to);
		String t = link.substring(link.indexOf('#') + 1);
		TestHttp http = f.http();
		assertThat(transfer(http, t).statusCode()).isEqualTo(204);
		assertThat(http.post(COMPLETE, password("short")).statusCode()).isEqualTo(422);
		assertThat(http.post(COMPLETE, password(NEW_PASSWORD)).statusCode()).isEqualTo(204);
		assertThat(out.getAll()).doesNotContain(t).doesNotContain(link).doesNotContain(NEW_PASSWORD);
	}
}
