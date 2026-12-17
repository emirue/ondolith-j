package dev.ondolithj.account;

import static dev.ondolithj.auth.AuthFixture.loginBody;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.auth.CountingEncoder;
import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.mail.FakeSmtp;
import dev.ondolithj.mail.MailLinks;
import dev.ondolithj.mail.MailQueue;
import dev.ondolithj.shared.AuthSettings.Branch;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.EmailCheck;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.Seal;
import dev.ondolithj.shared.Turnstile;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.json.JsonMapper;

/**
 * P-103 회원가입 세 갈래(1-E 스펙 7.4). 갈래는 SQL 로 키를 넣어 바꾸고 시험 뒤에 지운다. {@code signup-ip} 는 크게 준다 — 기본 한도는
 * SignupLimitTest. 「안 왔다」는 장벽(drainMail) 뒤 가짜가 받은 RCPT 명령으로 본다.
 */
@ExtendWith(OutputCaptureExtension.class)
class SignupApiTest {

	static final String PATH = "/api/account/signup";

	static final String CLOSED = "지금은 회원가입을 받지 않습니다.";

	static final String PASS = "signup-pass-3f9a-not-real";

	static final String NAME = "새 회원";

	static final Duration WAIT = Duration.ofSeconds(10);

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper JSON = JsonMapper.builder().build();

	static AuthFixture f;

	static FakeSmtp smtp;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 처리기의 settings 읽기를 세려고 pg_stat_statements 를 올린다(SiteThemeApiTest 와 같다)
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		f.start(false, "--ondolithj.rate-limit.signup-ip-per-hour=100000", "--ondolithj.mail.retry-delays=50ms,50ms");
		f.sql("CREATE EXTENSION pg_stat_statements");
		f.sql("INSERT INTO settings (key, value) VALUES ('site.name', '가입 사이트')"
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

	/** 갈래·닫힘 행은 시험마다 지운다 — 남으면 같은 클래스의 뒤 시험이 다른 갈래에서 돈다. */
	@AfterEach
	void defaults() throws SQLException {
		f.sql("DELETE FROM settings WHERE key LIKE 'auth.%'");
	}

	static void branch(Branch b) throws SQLException {
		f.sql("DELETE FROM settings WHERE key LIKE 'auth.%'");
		switch (b) {
			case PASSWORD -> f.sql("INSERT INTO settings (key, value) VALUES ('auth.signup_method', 'password')");
			case OFF -> f.sql("INSERT INTO settings (key, value) VALUES ('auth.email_verification_required', 'false')");
			case LINK -> {
			}
		}
	}

	static void close() throws SQLException {
		f.sql("INSERT INTO settings (key, value) VALUES ('auth.signup_closed', 'true') "
				+ "ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value");
	}

	static String email() {
		return "signup" + SEQ.incrementAndGet() + "@ondolith.test";
	}

	static String body(String email, String name, String password) {
		Map<String, Object> m = new HashMap<>();
		m.put("email", email);
		m.put("display_name", name);
		m.put("password", password);
		return JSON.writeValueAsString(m);
	}

	/** 새 클라이언트로 보낸다 — 응답 쿠키를 견줄 수 있게. */
	static HttpResponse<String> post(String json) throws Exception {
		return f.http().post(PATH, json);
	}

	static HttpResponse<String> signup(String email) throws Exception {
		return post(body(email, NAME, PASS));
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

	static long users() throws SQLException {
		return one("SELECT count(*) FROM users");
	}

	static UUID id(String email) {
		return f.ctx.getBean(JdbcClient.class).sql("SELECT id FROM users WHERE email = ?").param(email).query(UUID.class)
			.single();
	}

	static List<String> cookieNames(HttpResponse<String> r) {
		return r.headers().allValues("set-cookie").stream().map(c -> c.substring(0, c.indexOf('='))).sorted().toList();
	}

	static void same204(List<HttpResponse<String>> rs) {
		for (HttpResponse<String> r : rs) {
			assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(204);
			assertThat(r.body()).isEmpty();
			assertThat(cookieNames(r)).isEqualTo(cookieNames(rs.get(0))).doesNotContain("SESSION");
		}
	}

	static void forbidden(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(403);
		assertThat(JSON.readTree(r.body()).get("detail").asString()).isEqualTo(CLOSED);
	}

	static List<String> errorKeys(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(422);
		List<String> out = new ArrayList<>();
		JSON.readTree(r.body()).get("errors").propertyNames().forEach(out::add);
		return out;
	}

	static boolean rcpt(String to) {
		return smtp.commands().stream().anyMatch(c -> c.toUpperCase(Locale.ROOT).startsWith("RCPT") && c.contains("<" + to + ">"));
	}

	static String token(String link) {
		return link.substring(link.indexOf('#') + 1);
	}

	/** 메일 링크의 토큰으로 옮기기 → P-105. */
	static void setPassword(String link, String password) throws Exception {
		TestHttp owner = f.http();
		assertThat(owner.post("/api/account/password/token", JSON.writeValueAsString(Map.of("token", token(link))))
			.statusCode()).isEqualTo(204);
		assertThat(owner.post("/api/account/password/complete", JSON.writeValueAsString(Map.of("password", password)))
			.statusCode()).isEqualTo(204);
	}

	static int login(String email, String password) throws Exception {
		return f.http().post("/api/auth/login", loginBody(email, password)).statusCode();
	}

	/** 처리기를 컨텍스트 빈과 주어진 인코더로 직접 만든다(1-E3 계획 해석 4 — 셈은 0 에서 시작한다). */
	static SignupController handler(AuthFixture f, CountingEncoder encoder) {
		return new SignupController(f.ctx.getBean(JdbcClient.class), f.ctx.getBean(Seal.class),
				f.ctx.getBean(MailQueue.class), f.ctx.getBean(MailLinks.class), f.ctx.getBean(PasswordReset.class),
				f.ctx.getBean(EmailVerification.class), f.ctx.getBean(EmailCheck.class),
				f.ctx.getBean("hourlyLimiter", RateLimiter.class), f.ctx.getBean(RateLimitProperties.class), encoder, f.ctx.getBean(Turnstile.class));
	}

	/** 원격 주소 127.0.0.1(MockHttpServletRequest 기본값)에서 보낸 것과 같다. */
	static ResponseEntity<?> direct(SignupController c, String email) {
		return c.signup(new SignupController.SignupInput(email, NAME, PASS, null, null, null), new MockHttpServletRequest());
	}

	/** 발송 스레드를 래치로 멈춘다(설정을 읽은 뒤 편지 함수에서 기다린다). 돌려준 래치를 내리면 풀린다. */
	static CountDownLatch holdSender() throws InterruptedException {
		CountDownLatch entered = new CountDownLatch(1);
		CountDownLatch hold = new CountDownLatch(1);
		f.ctx.getBean(MailQueue.class).enqueue(MailQueue.Kind.PASSWORD_RESET, null, site -> {
			entered.countDown();
			try {
				hold.await(60, TimeUnit.SECONDS);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			return Optional.empty();
		});
		assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
		return hold;
	}

	/** 앱이 settings 를 SELECT 한 수(이 시험의 통계 질의·쓰기는 뺀다). */
	static long settingsReads() throws SQLException {
		return one("SELECT coalesce(sum(calls), 0) FROM pg_stat_statements "
				+ "WHERE query ILIKE 'select%from settings%' AND query NOT ILIKE '%pg_stat_statements%'");
	}

	static void awaitLog(CapturedOutput out, String line) throws InterruptedException {
		long end = System.nanoTime() + WAIT.toNanos();
		while (!out.getAll().contains(line)) {
			if (System.nanoTime() > end) {
				throw new AssertionError("로그 줄이 없습니다: " + line);
			}
			Thread.sleep(20);
		}
	}

	// --- 서버 흐름 ---

	/** E3-3·T1·EQ14·T24: 갈래마다 새 주소·중복(활성)·중복(비활성)의 응답이 같고 세션·작업 로그가 늘지 않는다. */
	@Test
	void 세_갈래_각각_새_중복_비활성_중복의_상태_본문_Set_Cookie_이름이_같고_세션_행이_늘지_않는다() throws Exception {
		for (Branch b : Branch.values()) {
			branch(b);
			String active = email();
			f.user(active);
			String inactive = email();
			UUID off = f.user(inactive);
			f.sql("UPDATE users SET is_active = false WHERE id = ?", off);
			long sessions = one("SELECT count(*) FROM spring_session");
			long logs = one("SELECT count(*) FROM operation_logs");
			long before = users();
			same204(List.of(signup(email()), signup(active), signup(inactive)));
			assertThat(one("SELECT count(*) FROM spring_session")).as("%s", b).isEqualTo(sessions);
			assertThat(users()).as("%s", b).isEqualTo(before + 1);
			f.drainMail();
			assertThat(one("SELECT count(*) FROM operation_logs")).as("%s", b).isEqualTo(logs);
		}
	}

	/** T2: 같은 갈래 안에서 새 주소·중복의 BCrypt 수가 같다. 링크 갈래는 password 를 실어도 0 이다. */
	@Test
	void BCrypt_인코딩은_링크_0_비밀번호_1_끔_1_새_중복_모두() throws Exception {
		CountingEncoder encoder = new CountingEncoder();
		SignupController c = handler(f, encoder);
		String dup = email();
		f.user(dup);
		Map<Branch, Integer> expected = Map.of(Branch.LINK, 0, Branch.PASSWORD, 1, Branch.OFF, 1);
		for (Branch b : Branch.values()) {
			branch(b);
			for (String e : List.of(email(), dup)) {
				encoder.reset();
				assertThat(direct(c, e).getStatusCode().value()).isEqualTo(204);
				assertThat(encoder.encodes()).as("%s %s", b, e).isEqualTo(expected.get(b));
			}
		}
		f.drainMail();
	}

	/** E3-3: 토큰 발급은 발송 스레드가 한다 — 요청 스레드는 INSERT 한 문장과 일감 하나(T2). */
	@Test
	void 링크_갈래의_요청_스레드는_토큰을_발급하지_않는다() throws Exception {
		String e = email();
		CountDownLatch hold = holdSender();
		UUID id;
		try {
			assertThat(signup(e).statusCode()).isEqualTo(204);
			id = id(e);
			assertThat(one("SELECT count(*) FROM password_reset_tokens WHERE user_id = ?", id)).isZero();
		}
		finally {
			hold.countDown();
		}
		f.drainMail();
		assertThat(one("SELECT count(*) FROM password_reset_tokens WHERE user_id = ?", id)).isEqualTo(1);
	}

	@Test
	void 새_주소는_링크면_가입_링크_비밀번호면_확인_메일_중복은_가입_시도_알림() throws Exception {
		String linked = email();
		assertThat(signup(linked).statusCode()).isEqualTo(204);
		f.drainMail();
		FakeSmtp.Received got = smtp.await(linked, WAIT);
		assertThat(got.message().getContentType().toLowerCase(Locale.ROOT)).startsWith("text/plain; charset=utf-8");
		assertThat(got.message().getContent()).isNotInstanceOf(Multipart.class);
		assertThat(got.message().getSubject()).isEqualTo("[가입 사이트] 가입을 마치려면 비밀번호를 정하세요");
		assertThat(got.firstLink()).matches("^http://site\\.ondolith\\.test/password/new#[A-Za-z0-9_-]{43}$");

		branch(Branch.PASSWORD);
		String verifying = email();
		assertThat(signup(verifying).statusCode()).isEqualTo(204);
		f.drainMail();
		got = smtp.await(verifying, WAIT);
		assertThat(got.message().getSubject()).isEqualTo("[가입 사이트] 이메일 주소를 확인하세요");
		assertThat(got.firstLink()).matches("^http://site\\.ondolith\\.test/verify#[A-Za-z0-9_-]{43}$");

		branch(Branch.OFF);
		String plain = email();
		assertThat(signup(plain).statusCode()).isEqualTo(204);

		String dup = email();
		f.user(dup);
		for (Branch b : Branch.values()) {
			branch(b);
			assertThat(signup(dup).statusCode()).isEqualTo(204);
			f.drainMail();
			got = smtp.await(dup, WAIT);
			assertThat(got.rcpts()).as("%s", b).containsExactly(dup);
			assertThat(got.message().getSubject()).as("%s", b).isEqualTo("[가입 사이트] 가입 시도 알림");
			assertThat(got.firstLink()).isEqualTo("http://site.ondolith.test/login");
			assertThat(got.text()).doesNotContain("#");
		}
		assertThat(rcpt(plain)).isFalse();
	}

	/** N-25·계획 R-5: 갈래 셋 × 새/중복 모두 settings 를 한 번 읽는다. 발송 스레드는 래치로 멈춰 두고 센다. */
	@Test
	void 가입_처리기는_settings_를_한_번_읽는다() throws Exception {
		SignupController c = handler(f, new CountingEncoder());
		String dup = email();
		f.user(dup);
		f.drainMail();
		CountDownLatch hold = holdSender();
		try {
			for (Branch b : Branch.values()) {
				branch(b);
				for (String e : List.of(email(), dup)) {
					long before = settingsReads();
					assertThat(direct(c, e).getStatusCode().value()).isEqualTo(204);
					assertThat(settingsReads() - before).as("%s %s", b, e).isEqualTo(1);
				}
			}
		}
		finally {
			hold.countDown();
		}
		f.drainMail();
	}

	/** E3-3: 메일이 없으면 켬 갈래는 닫힌다(3.4). 끔 갈래는 받고, 중복에도 일감을 넣지 않는다. */
	@Test
	void 메일이_없고_인증_필수면_403_이고_행이_늘지_않는다() throws Exception {
		String dup = email();
		f.user(dup);
		CountDownLatch hold = holdSender();
		try {
			f.sql("DELETE FROM settings WHERE key LIKE 'mail.%'");
			for (Branch b : List.of(Branch.LINK, Branch.PASSWORD)) {
				branch(b);
				long before = users();
				forbidden(signup(email()));
				forbidden(signup(dup));
				assertThat(users()).as("%s", b).isEqualTo(before);
			}
			branch(Branch.OFF);
			long before = users();
			same204(List.of(signup(email()), signup(dup)));
			assertThat(users()).isEqualTo(before + 1);
			// 일감이 있었다면 메일을 되살린 뒤 발송 스레드가 보낸다
			f.mail(smtp.port());
		}
		finally {
			hold.countDown();
		}
		f.drainMail();
		assertThat(rcpt(dup)).isFalse();
	}

	/** E3-12: 닫힘은 다른 검사보다 먼저다 — 틀린 이메일·빈 표시 이름을 실어도 422 가 아니라 403. */
	@Test
	void 가입을_닫으면_세_갈래_모두_403_이고_행이_늘지_않으며_다른_검사보다_먼저() throws Exception {
		String dup = email();
		f.user(dup);
		for (Branch b : Branch.values()) {
			branch(b);
			close();
			long before = users();
			forbidden(signup(email()));
			forbidden(signup(dup));
			forbidden(post(body("not-an-email", " ", "x")));
			forbidden(post("{}"));
			assertThat(users()).as("%s", b).isEqualTo(before);
		}
		f.drainMail();
		assertThat(rcpt(dup)).isFalse();
	}

	@Test
	void 표시_이름에_링크와_줄바꿈을_넣어도_받은_메일에_없다() throws Exception {
		String name = "https://evil.example/x 이름";
		String dup = email();
		f.user(dup);
		for (Branch b : List.of(Branch.LINK, Branch.PASSWORD)) {
			branch(b);
			for (String e : List.of(email(), dup)) {
				assertThat(post(body(e, name, PASS)).statusCode()).isEqualTo(204);
				f.drainMail();
				FakeSmtp.Received got = smtp.await(e, WAIT);
				assertThat(got.message().getSubject()).as("%s %s", b, e).doesNotContain("evil");
				assertThat(got.text()).as("%s %s", b, e).doesNotContain("evil").doesNotContain("이름");
			}
		}
		String broken = email();
		HttpResponse<String> r = post(body(broken, "이름\nhttps://evil.example/y", PASS));
		assertThat(errorKeys(r)).containsExactly("display_name");
		f.drainMail();
		assertThat(rcpt(broken)).isFalse();
	}

	/** T19: 고정 레코드 — 역할·활성 상태·인증 시각·id·해시는 받지 않는다. member 는 암묵 역할이라 행이 없다. */
	@Test
	void 본문의_역할_is_active_인증_시각_id_는_무시된다() throws Exception {
		for (Branch b : Branch.values()) {
			branch(b);
			String e = email();
			UUID given = UUID.randomUUID();
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("email", e);
			m.put("display_name", NAME);
			m.put("password", PASS);
			m.put("roles", List.of("admin"));
			m.put("is_active", false);
			m.put("email_verified_at", "2020-01-01T00:00:00Z");
			m.put("id", given.toString());
			m.put("password_hash", "x");
			assertThat(post(JSON.writeValueAsString(m)).statusCode()).as("%s", b).isEqualTo(204);
			assertThat(one("SELECT count(*) FROM users WHERE email = ? AND is_active AND email_verified_at IS NULL "
					+ "AND id <> ? AND password_hash <> 'x'", e, given)).as("%s", b).isEqualTo(1);
			assertThat(one("SELECT count(*) FROM user_roles ur JOIN users u ON u.id = ur.user_id WHERE u.email = ?", e))
				.as("%s", b).isZero();
		}
		f.drainMail();
	}

	// --- C-1(링크) ---

	/** E3-4: 링크 갈래는 password 를 읽지 않는다 — 가입자가 정한 값으로는 아무것도 되지 않는다(C-1). */
	@Test
	void 링크_방식_가입은_password_를_실어_보내도_그_값으로_로그인_재인증이_되지_않는다() throws Exception {
		String e = email();
		assertThat(signup(e).statusCode()).isEqualTo(204);
		assertThat(one("SELECT count(*) FROM users WHERE email = ? AND password_hash = ''", e)).isEqualTo(1);
		// 세션이 없으니 재인증·P-109 에 닿지 않는다. 그 값으로 세션을 얻는 길(로그인)이 401 이다
		assertThat(login(e, PASS)).isEqualTo(401);
		f.drainMail();
	}

	@Test
	void 링크_방식_남의_주소로_가입한_계정은_빈_문자열_userNotFoundPassword_아무_10자로_로그인이_모두_401() throws Exception {
		String e = email();
		assertThat(signup(e).statusCode()).isEqualTo(204);
		for (String pw : List.of("", "userNotFoundPassword", "any-ten-chars-1")) {
			assertThat(login(e, pw)).as(pw).isEqualTo(401);
		}
		f.drainMail();
	}

	@Test
	void 링크_방식_가입_링크로_정한_비밀번호로_로그인_204_이고_인증_시각이_채워진다() throws Exception {
		String e = email();
		assertThat(signup(e).statusCode()).isEqualTo(204);
		assertThat(one("SELECT count(*) FROM users WHERE email = ? AND email_verified_at IS NULL", e)).isEqualTo(1);
		f.drainMail();
		setPassword(smtp.await(e, WAIT).firstLink(), "owner-pass-5e1b-not-real");
		assertThat(one("SELECT count(*) FROM users WHERE email = ? AND email_verified_at IS NOT NULL", e)).isEqualTo(1);
		assertThat(login(e, "owner-pass-5e1b-not-real")).isEqualTo(204);
	}

	// --- 회원 항목(Phase 2 스펙 8.4, 2-G 계획 해석 4). 정의는 시험마다 넣고 finally 에서 지운다 — 남으면 위 1-E3 시험이 422 로 깨진다 ---

	static String withFields(String email, Map<String, Object> customFields) {
		Map<String, Object> m = new HashMap<>();
		m.put("email", email);
		m.put("display_name", NAME);
		m.put("password", PASS);
		m.put("custom_fields", customFields);
		return JSON.writeValueAsString(m);
	}

	static String stored(String email) {
		return f.ctx.getBean(JdbcClient.class).sql("SELECT custom_fields::text FROM users WHERE email = ?").param(email)
			.query(String.class).single();
	}

	/** Review Focus 1: 항목 422 는 새 주소·기존 활성·기존 비활성이 같은 몸이고 행·메일·BCrypt 가 없다. */
	@Test
	void P2G_3_세_갈래_모두_필수_항목이_빠지면_새_주소와_기존_주소가_같은_422_이고_행_메일_BCrypt_가_없다() throws Exception {
		UserFieldsApiTest.field(f, "region", "select", true, 1, "서울", "부산");
		CountingEncoder encoder = new CountingEncoder();
		SignupController c = handler(f, encoder);
		try {
			for (Branch b : Branch.values()) {
				branch(b);
				String fresh = email();
				String active = email();
				f.user(active);
				String inactive = email();
				UUID off = f.user(inactive);
				f.sql("UPDATE users SET is_active = false WHERE id = ?", off);
				long before = users();
				List<HttpResponse<String>> rs = List.of(signup(fresh), signup(active), signup(inactive));
				for (HttpResponse<String> r : rs) {
					assertThat(errorKeys(r)).as("%s", b).containsExactly("custom_fields.region");
					assertThat(r.body()).as("%s", b).isEqualTo(rs.get(0).body());
				}
				assertThat(users()).as("%s", b).isEqualTo(before);
				f.drainMail();
				assertThat(List.of(rcpt(fresh), rcpt(active), rcpt(inactive))).as("%s", b).containsOnly(false);
				for (String e : List.of(email(), active)) {
					encoder.reset();
					assertThat(catchThrowableOfType(FieldErrors.class, () -> direct(c, e))).as("%s %s", b, e).isNotNull();
					assertThat(encoder.encodes()).as("%s %s", b, e).isZero();
				}
			}
		}
		finally {
			f.sql("DELETE FROM user_fields");
		}
	}

	@Test
	void P2G_2_가입의_모르는_키와_꼴이_아닌_키는_204_이고_저장되지_않으며_정의된_값은_저장된다() throws Exception {
		UserFieldsApiTest.field(f, "region", "select", false, 1, "서울", "부산");
		try {
			for (Branch b : List.of(Branch.OFF, Branch.LINK, Branch.PASSWORD)) {
				branch(b);
				String e = email();
				Map<String, Object> values = new LinkedHashMap<>();
				values.put("region", "서울");
				values.put("nope", "x");
				values.put("a-b", 1);
				HttpResponse<String> r = post(withFields(e, values));
				assertThat(r.statusCode()).as("%s %s", b, r.body()).isEqualTo(204);
				assertThat(stored(e)).as("%s", b).isEqualTo("{\"region\": \"서울\"}");
			}
			f.drainMail();
		}
		finally {
			f.sql("DELETE FROM user_fields");
		}
	}

	/** 새 주소는 값을 싣고, 기존 주소(가입 시도 알림 갈래)는 ON CONFLICT DO NOTHING 이라 값을 바꾸지 않는다. */
	@Test
	void 기존_주소로의_가입은_값을_저장하지_않는다() throws Exception {
		UserFieldsApiTest.field(f, "region", "select", false, 1, "서울", "부산");
		try {
			branch(Branch.OFF);
			String fresh = email();
			assertThat(post(withFields(fresh, Map.of("region", "서울"))).statusCode()).isEqualTo(204);
			assertThat(stored(fresh)).isEqualTo("{\"region\": \"서울\"}");
			String existing = email();
			UserFieldsApiTest.values(f, f.user(existing), "{\"region\":\"부산\"}");
			assertThat(post(withFields(existing, Map.of("region", "서울"))).statusCode()).isEqualTo(204);
			assertThat(stored(existing)).isEqualTo("{\"region\": \"부산\"}");
			f.drainMail();
		}
		finally {
			f.sql("DELETE FROM user_fields");
		}
	}

	@Test
	void 가입의_칸_오류와_항목_오류는_한_422_에_모인다() throws Exception {
		UserFieldsApiTest.field(f, "region", "select", true, 1, "서울", "부산");
		try {
			assertThat(errorKeys(post(body("not-an-email", NAME, PASS)))).containsExactlyInAnyOrder("email", "custom_fields.region");
		}
		finally {
			f.sql("DELETE FROM user_fields");
		}
	}

	/**
	 * Review Focus 1·4: PG jsonb 텍스트 {"note": "…"} 는 값 + 12바이트다(16,373자는 압축 JSON 으로 16,384). 총량 CHECK 는 INSERT 에서 나므로
	 * 기존 주소(ON CONFLICT)도 같은 422 여야 계정 유무가 갈리지 않는다(해석 4).
	 */
	@Test
	void 가입_값_16385바이트는_새_주소와_기존_주소_모두_같은_422_이고_16384는_204() throws Exception {
		UserFieldsApiTest.field(f, "note", "text", false, 1);
		try {
			branch(Branch.OFF);
			String active = email();
			f.user(active);
			String inactive = email();
			UUID off = f.user(inactive);
			f.sql("UPDATE users SET is_active = false WHERE id = ?", off);
			long before = users();
			Map<String, Object> big = Map.of("note", "a".repeat(16_373));
			List<HttpResponse<String>> rs = List.of(post(withFields(email(), big)), post(withFields(active, big)),
					post(withFields(inactive, big)));
			for (HttpResponse<String> r : rs) {
				assertThat(errorKeys(r)).containsExactly("custom_fields");
				assertThat(JSON.readTree(r.body()).at("/errors/custom_fields").asString()).isEqualTo("16,384바이트 이하");
				assertThat(r.body()).isEqualTo(rs.get(0).body());
			}
			assertThat(users()).isEqualTo(before);
			String fits = email();
			assertThat(post(withFields(fits, Map.of("note", "a".repeat(16_372)))).statusCode()).isEqualTo(204);
			assertThat(one("SELECT octet_length(custom_fields::text) FROM users WHERE email = ?", fits)).isEqualTo(16_384);
			f.drainMail();
		}
		finally {
			f.sql("DELETE FROM user_fields");
		}
	}

	// --- 6-C 숨은 칸(FR-216) ---

	/** 정상 본문에 숨은 칸(website-url)을 채워 보낸다. */
	static HttpResponse<String> trapped(String email) throws Exception {
		Map<String, Object> m = new HashMap<>();
		m.put("email", email);
		m.put("display_name", NAME);
		m.put("password", PASS);
		m.put("website-url", "http://spam.example/");
		return post(JSON.writeValueAsString(m));
	}

	/** 상태·몸·헤더 전체. Date 는 빼고, Set-Cookie 는 값만 가린다(토큰 값은 요청마다 다르다) — 속성은 견준다. */
	static String shape(HttpResponse<String> r) {
		Map<String, List<String>> h = new TreeMap<>();
		r.headers().map().forEach((k, v) -> {
			String name = k.toLowerCase(Locale.ROOT);
			if (!name.equals("date")) {
				h.put(name, name.equals("set-cookie") ? v.stream().map(c -> c.replaceFirst("=[^;]*", "=…")).sorted().toList() : v);
			}
		});
		return r.statusCode() + " " + h + " [" + r.body() + "]";
	}

	/** 6-C: 숨은 칸을 채운 가입은 정상과 같은 204(상태·몸·Date 밖의 헤더 전체)이고 행·메일이 없다 — 새 주소·기존 주소, 세 갈래 모두. 정상 가입은 그대로 저장된다. */
	@Test
	void 숨은_칸을_채운_가입은_세_갈래_모두_정상과_같은_204_이고_행과_메일이_없다() throws Exception {
		for (Branch b : Branch.values()) {
			branch(b);
			String fresh = email();
			String dup = email();
			f.user(dup);
			long before = users();
			List<HttpResponse<String>> rs = List.of(signup(email()), trapped(fresh), trapped(dup));
			same204(rs);
			for (HttpResponse<String> r : rs) {
				assertThat(shape(r)).as("%s", b).isEqualTo(shape(rs.get(0)));
			}
			assertThat(users()).as("%s", b).isEqualTo(before + 1);
			assertThat(one("SELECT count(*) FROM users WHERE email = ?", fresh)).as("%s", b).isZero();
			f.drainMail();
			assertThat(List.of(rcpt(fresh), rcpt(dup))).as("%s", b).containsOnly(false);
		}
	}

	/** 6-C: 숨은 칸을 빈 글자로 보내면 보내지 않은 것과 같다 — 정상 가입이고 행이 생긴다. */
	@Test
	void 숨은_칸이_빈_글자면_정상_가입이다() throws Exception {
		String e = email();
		Map<String, Object> m = new HashMap<>();
		m.put("email", e);
		m.put("display_name", NAME);
		m.put("password", PASS);
		m.put("website-url", "");
		assertThat(post(JSON.writeValueAsString(m)).statusCode()).isEqualTo(204);
		assertThat(one("SELECT count(*) FROM users WHERE email = ?", e)).isEqualTo(1);
		f.drainMail();
	}

	/** 6-C: 숨은 칸은 칸 검사 뒤다(원문 차례) — 주소가 틀리면 채워 있어도 errors.email 의 422 이고 행이 없다. */
	@Test
	void 숨은_칸을_채워도_주소가_틀리면_주소의_422_다() throws Exception {
		long before = users();
		assertThat(errorKeys(trapped("not-an-email"))).containsExactly("email");
		assertThat(users()).isEqualTo(before);
	}

	/** 6-C: 숨은 칸 검사는 signup-ip 버킷 뒤라 걸러진 제출도 한도를 하나 쓰고(봇이 한도 없이 두드리지 못한다), BCrypt 앞이다(원문 「해시 전에」). */
	@Test
	void 숨은_칸을_채운_가입은_IP_한도를_하나_쓰고_BCrypt_를_치르지_않는다() throws Exception {
		branch(Branch.PASSWORD);
		CountingEncoder encoder = new CountingEncoder();
		// 고정 시계 — 두 hit 사이에 시간 창이 바뀌지 않게
		RateLimiter hourly = new RateLimiter(Clock.fixed(Instant.now(), ZoneOffset.UTC), Duration.ofHours(1), 10);
		SignupController c = new SignupController(f.ctx.getBean(JdbcClient.class), f.ctx.getBean(Seal.class),
				f.ctx.getBean(MailQueue.class), f.ctx.getBean(MailLinks.class), f.ctx.getBean(PasswordReset.class),
				f.ctx.getBean(EmailVerification.class), f.ctx.getBean(EmailCheck.class), hourly,
				f.ctx.getBean(RateLimitProperties.class), encoder, f.ctx.getBean(Turnstile.class));
		long before = users();
		MockHttpServletRequest request = new MockHttpServletRequest();
		ResponseEntity<?> r = c.signup(new SignupController.SignupInput(email(), NAME, PASS, null, " ", null), request);
		assertThat(r.getStatusCode().value()).isEqualTo(204);
		assertThat(r.getBody()).isNull();
		assertThat(encoder.encodes()).isZero();
		assertThat(users()).isEqualTo(before);
		// 이미 하나를 썼으면 한도 1 은 막힌다
		assertThat(hourly.hit("signup-ip:" + ClientIp.key(request), 1).allowed()).isFalse();
	}

	// --- 로그·CSRF ---

	/** T23: 가입 요청 INFO 한 줄. 주소·비밀번호가 없다. */
	@Test
	void 요청_레코드의_toString_은_비밀번호를_가리고_앱_로그에_주소와_비밀번호가_없다(CapturedOutput out) throws Exception {
		assertThat(new SignupController.SignupInput("x@ondolith.test", NAME, PASS, null, null, null).toString()).isEqualTo("SignupInput[]");
		String a = email();
		String b = email();
		branch(Branch.OFF);
		assertThat(signup(a).statusCode()).isEqualTo(204);
		branch(Branch.LINK);
		assertThat(signup(b).statusCode()).isEqualTo(204);
		f.drainMail();
		assertThat(out.getAll().lines().filter(l -> l.contains("가입 요청")).toList()).hasSize(2)
			.allMatch(l -> l.contains("INFO"));
		assertThat(out.getAll()).doesNotContain(a).doesNotContain(b).doesNotContain(PASS);
	}

	@Test
	void CSRF_헤더_없이_보내면_403_이고_행이_늘지_않는다() throws Exception {
		long before = users();
		HttpResponse<String> r = f.http().postRaw(PATH, body(email(), NAME, PASS));
		assertThat(r.statusCode()).isEqualTo(403);
		assertThat(users()).isEqualTo(before);
	}

	/** 계획 R-3: 익명 일감은 target 이 없다 — 보낼 때 설정이 사라져도 「설정 없음」 갈래가 행을 남기지 않는다(T24). */
	@Test
	void 익명_가입_일감은_보낼_때_메일_설정이_없어도_작업_로그_행이_없다(CapturedOutput out) throws Exception {
		String dup = email();
		f.user(dup);
		long logs = one("SELECT count(*) FROM operation_logs");
		CountDownLatch hold = holdSender();
		try {
			assertThat(signup(email()).statusCode()).isEqualTo(204);
			assertThat(signup(dup).statusCode()).isEqualTo(204);
			branch(Branch.PASSWORD);
			assertThat(signup(email()).statusCode()).isEqualTo(204);
			f.sql("DELETE FROM settings WHERE key LIKE 'mail.%'");
		}
		finally {
			hold.countDown();
		}
		for (String kind : List.of("signup_link", "signup_exists", "signup_verify")) {
			awaitLog(out, "메일 발송 실패: 종류 " + kind + " 시도 0 분류 other");
		}
		assertThat(one("SELECT count(*) FROM operation_logs")).isEqualTo(logs);
	}

	// --- Review Focus 1~4 ---

	@Test
	void 대소문자와_앞뒤_공백이_섞인_기존_주소로_가입하면_행이_늘지_않고_저장된_주소로_가입_시도_알림() throws Exception {
		int n = SEQ.incrementAndGet();
		String stored = "signup" + n + "@ondolith.test";
		f.user(stored);
		long before = users();
		assertThat(post(body("  Signup" + n + "@Ondolith.test ", NAME, PASS)).statusCode()).isEqualTo(204);
		assertThat(users()).isEqualTo(before);
		f.drainMail();
		FakeSmtp.Received got = smtp.await(stored, WAIT);
		assertThat(got.rcpts()).containsExactly(stored);
		assertThat(got.message().getSubject()).isEqualTo("[가입 사이트] 가입 시도 알림");
	}

	@Test
	void 본문_칸이_빠지거나_null_이면_500_이_아니라_422() throws Exception {
		for (Branch b : Branch.values()) {
			branch(b);
			long before = users();
			List<String> expected = b == Branch.LINK ? List.of("email", "display_name")
					: List.of("email", "display_name", "password");
			assertThat(errorKeys(post("{}"))).as("%s", b).containsExactlyInAnyOrderElementsOf(expected);
			assertThat(errorKeys(post(body(null, null, null)))).as("%s", b).containsExactlyInAnyOrderElementsOf(expected);
			if (b != Branch.LINK) {
				assertThat(errorKeys(post(body(email(), NAME, null)))).as("%s", b).containsExactly("password");
			}
			assertThat(users()).as("%s", b).isEqualTo(before);
		}
	}

	@Test
	void 표시_이름은_앞뒤_공백과_NBSP_를_빼고_저장하고_공백만이면_422() throws Exception {
		String e = email();
		assertThat(post(body(e, "  " + NAME + "  ", PASS)).statusCode()).isEqualTo(204);
		assertThat(one("SELECT count(*) FROM users WHERE email = ? AND display_name = ?", e, NAME)).isEqualTo(1);
		long before = users();
		HttpResponse<String> r = post(body(email(), "  ​ ", PASS));
		assertThat(errorKeys(r)).containsExactly("display_name");
		assertThat(JSON.readTree(r.body()).at("/errors/display_name").asString()).isEqualTo("필수입니다");
		assertThat(users()).isEqualTo(before);
		f.drainMail();
	}

	@Test
	void 끝내지_못한_링크_가입은_다시_가입하면_알림이_가고_P104_로_새_링크를_받아_정한다() throws Exception {
		String e = email();
		assertThat(signup(e).statusCode()).isEqualTo(204);
		f.drainMail();
		smtp.await(e, WAIT); // 놓친 가입 링크
		assertThat(signup(e).statusCode()).isEqualTo(204);
		f.drainMail();
		assertThat(smtp.await(e, WAIT).message().getSubject()).isEqualTo("[가입 사이트] 가입 시도 알림");
		assertThat(f.http().post("/api/account/password/forgot", JSON.writeValueAsString(Map.of("email", e))).statusCode())
			.isEqualTo(204);
		f.drainMail();
		String link = smtp.await(e, WAIT).firstLink();
		assertThat(link).matches("^http://site\\.ondolith\\.test/password/new#[A-Za-z0-9_-]{43}$");
		setPassword(link, "owner-pass-9a3c-not-real");
		assertThat(login(e, "owner-pass-9a3c-not-real")).isEqualTo(204);
	}
}
