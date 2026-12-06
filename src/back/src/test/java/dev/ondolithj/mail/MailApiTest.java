package dev.ondolithj.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.config.ConfigFile;
import dev.ondolithj.shared.Seal;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayInputStream;
import java.net.InetAddress;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-205 조회·저장·시험 발송(1-E 스펙 5.3). 컨텍스트 하나를 나눠 쓰므로 시험마다 mail.* 행을 지우고(보내는 시험은 첫 줄에서
 * f.mail 로 다시 넣는다), 작업 로그·버킷은 새 계정으로 센다.
 */
@ExtendWith(OutputCaptureExtension.class)
class MailApiTest {

	static final String PASS = "smtp-pass-9f3a";

	static final String SUPERUSER_ONLY = "저장과 시험 발송은 「관리자」 역할만 할 수 있습니다.";

	static final String PASSWORD_AGAIN = "호스트·포트·보안 연결·SMTP 사용자를 바꾸면 비밀번호를 다시 입력하세요";

	static final String NO_MAIL = "메일 설정이 없습니다. 설정을 저장한 뒤 시험하세요.";

	static final String REJECT = "550 5.1.1 <someone@example.test>: Recipient address rejected";

	static final Duration WAIT = Duration.ofSeconds(5);

	static final String ALL_KEYS = "mail.host,mail.port,mail.tls,mail.username,mail.password,mail.from,mail.from_name";

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper JSON = JsonMapper.builder().build();

	static AuthFixture f;

	/** 클래스의 받기 가짜. 각본이 필요한 시험은 자기 가짜를 연다. */
	static FakeSmtp smtp;

	record Who(UUID id, String email, TestHttp http) {
	}

	interface Scenario {

		void run() throws Exception;
	}

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().start(false, "--ondolithj.mail.connect-timeout=2s", "--ondolithj.mail.io-timeout=2s",
				"--ondolithj.mail.exchange-timeout=3s");
		smtp = FakeSmtp.start(new FakeSmtp.Script().auth("smtp-user", PASS));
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

	/**
	 * 시간 창(한 시간)이 바뀐 실패만 한 번 다시 돈다(RateLimitTest.withinOneWindow 꼴). @BeforeEach 는 다시 돌지 않으므로
	 * 시나리오가 설정 행과 계정을 스스로 만든다.
	 */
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

	@BeforeEach
	void clean() throws SQLException {
		f.sql("DELETE FROM settings WHERE key LIKE 'mail.%'");
	}

	/** 새 계정을 만들어 로그인한다(로그인 직후라 재인증 창이 열려 있다). */
	static Who as(String role) throws Exception {
		String email = "mail" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = f.user(email, role);
		return new Who(id, email, f.loginAs(email));
	}

	/** 일곱 칸을 모두 채운 본문. null 값을 넣을 수 있게 HashMap 이다. */
	static Map<String, Object> full() {
		Map<String, Object> m = new HashMap<>();
		m.put("host", "127.0.0.1");
		m.put("port", 2525);
		m.put("tls", "none");
		m.put("username", "smtp-user");
		m.put("password", PASS);
		m.put("from", "noreply@ondolith.test");
		m.put("from_name", "시험 발신");
		return m;
	}

	static Map<String, Object> with(Map<String, Object> m, Object... keyValues) {
		for (int i = 0; i < keyValues.length; i += 2) {
			m.put((String) keyValues[i], keyValues[i + 1]);
		}
		return m;
	}

	static HttpResponse<String> save(TestHttp http, Map<String, Object> body) throws Exception {
		return http.post("/api/admin/mail", JSON.writeValueAsString(body));
	}

	static void saved(TestHttp http, Map<String, Object> body) throws Exception {
		HttpResponse<String> r = save(http, body);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
	}

	static JsonNode view(TestHttp http) throws Exception {
		HttpResponse<String> r = http.get("/api/admin/mail");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return JSON.readTree(r.body());
	}

	static void fieldError(HttpResponse<String> r, String key, String message) {
		assertThat(r.statusCode()).as(key + " " + r.body()).isEqualTo(422);
		assertThat(JSON.readTree(r.body()).at("/errors/" + key).asString()).as(key).isEqualTo(message);
	}

	static void superuserOnly(HttpResponse<String> r) {
		assertThat(r.statusCode()).isEqualTo(403);
		assertThat(JSON.readTree(r.body()).get("detail").asString()).isEqualTo(SUPERUSER_ONLY);
	}

	/** mail.* 행(키 순). */
	static Map<String, String> rows() throws SQLException {
		Map<String, String> m = new TreeMap<>();
		try (Connection c = f.db();
				ResultSet r = c.createStatement().executeQuery("SELECT key, value FROM settings WHERE key LIKE 'mail.%'")) {
			while (r.next()) {
				m.put(r.getString(1), r.getString(2));
			}
		}
		return m;
	}

	/** 그 계정의 settings.* 작업 로그(시각 순) — 「동작 대상_종류 대상_id 요약」. */
	static List<String> logs(UUID actor) throws SQLException {
		List<String> out = new ArrayList<>();
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT action, target_type, target_id, summary FROM operation_logs "
						+ "WHERE actor_user_id = ? AND action LIKE 'settings.%' ORDER BY created_at")) {
			s.setObject(1, actor);
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					out.add(r.getString(1) + " " + r.getString(2) + " " + r.getString(3) + " " + r.getString(4));
				}
			}
		}
		return out;
	}

	static HttpResponse<String> sendTest(TestHttp http, String subject, String body) throws Exception {
		return http.post("/api/admin/mail/test", JSON.writeValueAsString(Map.of("subject", subject, "body", body)));
	}

	static void sent(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		assertThat(JSON.readTree(r.body())).isEqualTo(JSON.readTree("{\"sent\":true,\"category\":null,\"code\":null}"));
	}

	static void noMail(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(409);
		assertThat(JSON.readTree(r.body()).get("detail").asString()).isEqualTo(NO_MAIL);
	}

	/**
	 * 시간 창의 Retry-After 는 창(정시) 끝까지다(1~3600초). 분 창 빈이 잘못 주입되면(1~60) 정시 직전 1분 밖에서는 어긋난다.
	 * 정시를 넘는 경계는 withinOneHour 가 다시 돈다.
	 */
	static void tooMany(HttpResponse<String> r) {
		long untilHour = 3600 - System.currentTimeMillis() / 1000 % 3600;
		assertThat(r.statusCode()).as(r.body()).isEqualTo(429);
		assertThat(r.headers().firstValue("Retry-After"))
			.hasValueSatisfying(v -> assertThat(Long.parseLong(v)).isBetween(1L, 3600L).isCloseTo(untilHour, within(2L)));
		assertThat(r.headers().firstValue("Content-Type")).hasValueSatisfying(v -> assertThat(v).contains("problem+json"));
	}

	static MimeMessage read(FakeSmtp.Received got) throws Exception {
		return new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(got.raw()));
	}

	static String text(MimeMessage m) throws Exception {
		return ((String) m.getContent()).replace("\r\n", "\n");
	}

	/** null 이면 행을 지운다. */
	static void siteName(String name) throws SQLException {
		f.sql("DELETE FROM settings WHERE key = 'site.name'");
		if (name != null) {
			f.sql("INSERT INTO settings (key, value) VALUES ('site.name', ?)", name);
		}
	}

	static void unreadable() throws SQLException {
		f.sql("UPDATE settings SET value = ? WHERE key = 'mail.password'",
				new Seal(ConfigFile.newSealKey()).seal("mail.password", PASS));
	}

	@Test
	void GET_은_값과_상태와_기준_주소를_주고_비밀번호는_password_set_뿐() throws Exception {
		Who admin = as("admin");
		saved(admin.http(), full());
		HttpResponse<String> r = admin.http().get("/api/admin/mail");
		assertThat(r.statusCode()).isEqualTo(200);
		JsonNode v = JSON.readTree(r.body());
		assertThat(v.get("host").asString()).isEqualTo("127.0.0.1");
		assertThat(v.get("port").asInt()).isEqualTo(2525);
		assertThat(v.get("tls").asString()).isEqualTo("none");
		assertThat(v.get("username").asString()).isEqualTo("smtp-user");
		assertThat(v.get("password_set").asBoolean()).isTrue();
		assertThat(v.get("from").asString()).isEqualTo("noreply@ondolith.test");
		assertThat(v.get("from_name").asString()).isEqualTo("시험 발신");
		assertThat(v.get("state").asString()).isEqualTo("configured");
		assertThat(v.get("base_url").asString()).isEqualTo("http://site.ondolith.test");
		assertThat(v.get("can_manage").asBoolean()).isTrue();
		assertThat(v.has("password")).isFalse();
		assertThat(r.body()).doesNotContain(PASS).doesNotContain("v1:");
		assertThat(rows().get("mail.password")).startsWith("v1:").doesNotContain(PASS);
	}

	@Test
	void GET_base_url_은_Host_X_Forwarded_Host_를_무시한다() throws Exception {
		HttpResponse<String> r = as("admin").http().get("/api/admin/mail",
				Map.of("Host", "evil.test", "X-Forwarded-Host", "evil.test", "X-Forwarded-Proto", "https",
						"X-Forwarded-Port", "8443", "Origin", "https://evil.test"));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		assertThat(JSON.readTree(r.body()).get("base_url").asString()).isEqualTo("http://site.ondolith.test");
	}

	@Test
	void GET_은_행이_없어도_200_port_null_tls_starttls_missing() throws Exception {
		JsonNode v = view(as("admin").http());
		assertThat(v.get("host").asString()).isEmpty();
		assertThat(v.get("port").isNull()).isTrue();
		assertThat(v.get("tls").asString()).isEqualTo("starttls");
		assertThat(v.get("username").asString()).isEmpty();
		assertThat(v.get("password_set").asBoolean()).isFalse();
		assertThat(v.get("from").asString()).isEmpty();
		assertThat(v.get("from_name").asString()).isEmpty();
		assertThat(v.get("state").asString()).isEqualTo("missing");
	}

	@Test
	void superuser_아닌_settings_update_보유자는_can_manage_거짓_저장_403_settings_denied_행() throws Exception {
		Who op = as("operator");
		assertThat(view(op.http()).get("can_manage").asBoolean()).isFalse();
		f.sql("INSERT INTO settings (key, value) VALUES ('mail.host', 'keep.ondolith.test')");
		Map<String, String> before = rows();
		superuserOnly(save(op.http(), full()));
		assertThat(logs(op.id())).containsExactly("settings.denied settings null settings.update superuser_only");
		assertThat(rows()).isEqualTo(before);
	}

	@Test
	void 재인증이_superuser_와_칸_검사보다_먼저() throws Exception {
		Map<String, Object> bad = with(full(), "from", "not-mail", "port", 0);
		Who closed = as("operator");
		f.reauthAt(closed.http(), null);
		HttpResponse<String> r = save(closed.http(), bad);
		assertThat(r.statusCode()).isEqualTo(403);
		assertThat(JSON.readTree(r.body()).get("type").asString()).isEqualTo("urn:ondolithj:problem:reauth-required");
		assertThat(logs(closed.id())).isEmpty();
		// 창이 열린 operator 는 칸 오류 본문이어도 superuser 거절이 먼저다
		Who open = as("operator");
		superuserOnly(save(open.http(), bad));
		assertThat(logs(open.id())).containsExactly("settings.denied settings null settings.update superuser_only");
		assertThat(save(as("admin").http(), bad).statusCode()).isEqualTo(422);
		assertThat(rows()).isEmpty();
	}

	@Test
	void 칸마다_422_문구() throws Exception {
		TestHttp http = as("admin").http();
		f.sql("INSERT INTO settings (key, value) VALUES ('mail.host', 'keep.ondolith.test')");
		Map<String, String> before = rows();
		fieldError(save(http, with(full(), "host", "a".repeat(254))), "host", "253자 이하");
		fieldError(save(http, with(full(), "host", "smtp host")), "host", "쓸 수 없는 문자가 있습니다");
		fieldError(save(http, with(full(), "port", null)), "port", "필수입니다");
		fieldError(save(http, with(full(), "port", 0)), "port", "1~65535");
		fieldError(save(http, with(full(), "port", 65536)), "port", "1~65535");
		fieldError(save(http, with(full(), "host", "", "port", 25)), "port", "호스트가 없으면 비워 두세요");
		fieldError(save(http, with(full(), "tls", "ssl")), "tls", "고를 수 있는 값이 아닙니다");
		fieldError(save(http, with(full(), "username", "a".repeat(255))), "username", "254자 이하");
		fieldError(save(http, with(full(), "username", "a\nb")), "username", "쓸 수 없는 문자가 있습니다");
		fieldError(save(http, with(full(), "password", "a".repeat(1001))), "password", "1000자 이하");
		fieldError(save(http, with(full(), "from", "not-mail")), "from", "이메일 형식이 아닙니다");
		// 로컬 64자·라벨 63자 이하 — @Email 의 다른 상한을 피해 길이만 넘긴다
		fieldError(save(http, with(full(), "from", email(255))), "from", "254자 이하");
		fieldError(save(http, with(full(), "from_name", "가".repeat(101))), "from_name", "100자 이하");
		assertThat(rows()).isEqualTo(before);
		// 경계는 지나간다
		saved(http, with(full(), "host", "a".repeat(253), "port", 65535, "username", "a".repeat(254), "password",
				"a".repeat(1000), "from", "  " + email(254) + " ", "from_name", "가".repeat(100)));
		assertThat(rows().get("mail.from")).isEqualTo(email(254));
	}

	/** 길이 n(254 또는 255)의 형식이 맞는 주소. */
	static String email(int n) {
		return "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(n - 198) + ".test";
	}

	@Test
	void 발신_이름에_CRLF_Bcc_를_넣으면_422_이고_아무것도_바뀌지_않는다() throws Exception {
		TestHttp http = as("admin").http();
		saved(http, full());
		Map<String, String> before = rows();
		fieldError(save(http, with(full(), "from_name", "이름\r\nBcc: x@ondolith.test")), "from_name",
				"쓸 수 없는 문자가 있습니다");
		assertThat(rows()).isEqualTo(before);
	}

	@Test
	void 발신_주소의_CR_LF_NUL_은_422() throws Exception {
		TestHttp http = as("admin").http();
		saved(http, full());
		Map<String, String> before = rows();
		for (String bad : List.of("a@ondolith.test\r\nBcc: x@ondolith.test", "a@ondolith.test\nBcc: x@ondolith.test",
				"a\u0000@ondolith.test")) {
			fieldError(save(http, with(full(), "from", bad)), "from", "이메일 형식이 아닙니다");
		}
		assertThat(rows()).isEqualTo(before);
	}

	/**
	 * 1-E1 최종 검토 I-1: {@code @Email} 은 로컬 부분의 U+0080 이상을 통과시키지만 SMTP 봉투에는 하위 바이트만 나간다 — 발신
	 * 주소는 출력 가능한 ASCII 만 받는다. 앞뒤 공백은 저장 전에 빠지므로 글자는 가운데에 넣는다.
	 */
	@Test
	void 발신_주소의_출력_가능한_ASCII_밖_글자는_422() throws Exception {
		TestHttp http = as("admin").http();
		saved(http, full());
		Map<String, String> before = rows();
		for (String bad : List.of("a b@ondolith.test", "a\u0085b@ondolith.test", "ašb@ondolith.test")) {
			fieldError(save(http, with(full(), "from", bad)), "from", "이메일 형식이 아닙니다");
		}
		assertThat(rows()).isEqualTo(before);
	}

	@Test
	void 작업_로그_요약은_키_이름뿐_비밀번호와_길이가_없다(CapturedOutput out) throws Exception {
		Who admin = as("admin");
		String first = "settings.update settings null " + ALL_KEYS;
		saved(admin.http(), full());
		assertThat(logs(admin.id())).containsExactly(first);
		saved(admin.http(), with(full(), "password", ""));
		assertThat(logs(admin.id())).containsExactly(first);
		saved(admin.http(), with(full(), "host", "127.0.0.2", "password", "smtp-pass-7c1d"));
		assertThat(logs(admin.id())).containsExactly(first, "settings.update settings null mail.host,mail.password");
		assertThat(String.join("\n", logs(admin.id()))).doesNotContain("smtp-pass");
		assertThat(out.getAll()).doesNotContain("smtp-pass");
	}

	@Test
	void 호스트_포트_tls_사용자_중_하나만_바꾸고_비밀번호를_비우면_422_이고_아무_키도_바뀌지_않는다() throws Exception {
		Who admin = as("admin");
		saved(admin.http(), full());
		Map<String, String> before = rows();
		List<Object[]> changes = List.of(new Object[] { "host", "127.0.0.2" }, new Object[] { "port", 2526 },
				new Object[] { "tls", "starttls" }, new Object[] { "username", "other-user" });
		// 넷 각각의 결과를 모아 한 번에 견준다 — 규칙이 빠지면 넷이 모두 보인다
		List<String> got = new ArrayList<>();
		List<String> want = new ArrayList<>();
		for (Object[] c : changes) {
			for (String blank : new String[] { "", null }) {
				HttpResponse<String> r = save(admin.http(), with(full(), c[0], c[1], "password", blank));
				String error = r.statusCode() == 422 ? JSON.readTree(r.body()).at("/errors/password").asString() : "";
				got.add(c[0] + " " + blank + " " + r.statusCode() + " " + error + " 행그대로=" + rows().equals(before));
				want.add(c[0] + " " + blank + " 422 " + PASSWORD_AGAIN + " 행그대로=true");
			}
		}
		assertThat(got).isEqualTo(want);
		assertThat(logs(admin.id())).hasSize(1);
	}

	@Test
	void 같은_값으로_다시_저장하면_비밀번호_없이도_204() throws Exception {
		TestHttp http = as("admin").http();
		saved(http, with(full(), "tls", "starttls"));
		Map<String, String> before = rows();
		saved(http, with(full(), "tls", "starttls", "password", ""));
		// 요청의 tls 가 빠지면 starttls 로 견준다
		saved(http, with(full(), "tls", null, "password", null));
		assertThat(rows()).isEqualTo(before);
	}

	@Test
	void 첫_저장은_비밀번호_없이도_204() throws Exception {
		saved(as("admin").http(), with(full(), "password", ""));
		assertThat(rows()).doesNotContainKey("mail.password").containsEntry("mail.username", "smtp-user");
	}

	@Test
	void 발신_주소와_이름만_바꾸면_비밀번호_없이도_204() throws Exception {
		TestHttp http = as("admin").http();
		saved(http, full());
		String sealed = rows().get("mail.password");
		saved(http, with(full(), "password", "", "from", "other@ondolith.test", "from_name", "다른 이름"));
		assertThat(rows()).containsEntry("mail.password", sealed).containsEntry("mail.from", "other@ondolith.test");
	}

	@Test
	void 사용자를_비우면_422_가_아니라_비밀번호_행을_지운다() throws Exception {
		Who admin = as("admin");
		saved(admin.http(), full());
		saved(admin.http(), with(full(), "username", "", "host", "127.0.0.2", "password", ""));
		assertThat(rows()).doesNotContainKey("mail.password").containsEntry("mail.username", "");
		assertThat(logs(admin.id())).last().isEqualTo("settings.update settings null mail.host,mail.username,mail.password");
	}

	@Test
	void 사용자를_비우면서_비밀번호를_넣으면_행을_지운다() throws Exception {
		TestHttp http = as("admin").http();
		saved(http, full());
		saved(http, with(full(), "username", "", "password", "smtp-pass-7c1d"));
		assertThat(rows()).doesNotContainKey("mail.password");
	}

	@Test
	void 열리지_않는_비밀번호도_목적지를_바꾸면_다시_넣어야_하고_출구는_둘() throws Exception {
		TestHttp http = as("admin").http();
		saved(http, full());
		unreadable();
		assertThat(view(http).get("state").asString()).isEqualTo("unreadable");
		fieldError(save(http, with(full(), "host", "127.0.0.2", "password", "")), "password", PASSWORD_AGAIN);
		// 출구 하나: 비밀번호를 다시 넣는다
		saved(http, with(full(), "host", "127.0.0.2"));
		assertThat(view(http).get("state").asString()).isEqualTo("configured");
		// 출구 둘: 사용자를 비운다
		unreadable();
		assertThat(view(http).get("state").asString()).isEqualTo("unreadable");
		saved(http, with(full(), "host", "127.0.0.3", "username", "", "password", ""));
		assertThat(rows()).doesNotContainKey("mail.password");
		assertThat(view(http).get("state").asString()).isEqualTo("configured");
	}

	@Test
	void 요청_레코드의_toString_은_비밀번호를_가린다() {
		String s = new MailController.MailInput("127.0.0.1", 2525, "none", "smtp-user", PASS, "noreply@ondolith.test", "이름")
			.toString();
		assertThat(s).doesNotContain(PASS).contains("smtp-user").contains("noreply@ondolith.test");
	}

	@Test
	void 저장은_호스트_이름을_해석하지_않는다() throws Exception {
		TestResolver.reset();
		TestResolver.answer("smtp.ondolith.test", InetAddress.getByName("127.0.0.1"));
		TestHttp http = as("admin").http();
		saved(http, with(full(), "host", "smtp.ondolith.test"));
		view(http);
		assertThat(TestResolver.lookups("smtp.ondolith.test")).isZero();
	}

	@Test
	void 시험_발송은_요청자_본인_주소_하나로만_간다() throws Exception {
		f.mail(smtp.port());
		Who admin = as("admin");
		sent(sendTest(admin.http(), "", ""));
		FakeSmtp.Received got = smtp.await(admin.email(), WAIT);
		assertThat(got.rcpts()).containsExactly(admin.email());
		assertThat(read(got).getHeader("To")).containsExactly(admin.email());
	}

	@Test
	void 본문의_받는_사람과_호스트는_읽지_않는다() throws Exception {
		f.mail(smtp.port());
		Who admin = as("admin");
		sent(admin.http().post("/api/admin/mail/test",
				"{\"subject\":\"\",\"body\":\"\",\"to\":\"other@ondolith.test\",\"host\":\"127.0.0.2\",\"port\":1}"));
		assertThat(smtp.await(admin.email(), WAIT).rcpts()).containsExactly(admin.email());
	}

	@Test
	void 받은_메일은_text_plain_UTF_8_한_파트이고_제목이_사이트_이름으로_시작한다() throws Exception {
		f.mail(smtp.port());
		siteName("E1 사이트");
		Who admin = as("admin");
		sent(sendTest(admin.http(), "", ""));
		MimeMessage m = read(smtp.await(admin.email(), WAIT));
		assertThat(m.getContentType().toLowerCase(Locale.ROOT)).startsWith("text/plain; charset=utf-8");
		assertThat(m.getContent()).isInstanceOf(String.class);
		assertThat(m.getSubject()).isEqualTo("[E1 사이트] 메일 설정 시험");
		assertThat(text(m)).isEqualTo(MailTexts.TEST_BODY);
		// 입력한 제목·내용은 그대로 간다(N-6)
		sent(sendTest(admin.http(), "안녕 제목", "둘째 줄\n셋째"));
		m = read(smtp.await(admin.email(), WAIT));
		assertThat(m.getSubject()).isEqualTo("[E1 사이트] 안녕 제목");
		assertThat(text(m)).isEqualTo("둘째 줄\n셋째");
	}

	@Test
	void 사이트_이름이_비면_제목_머리말을_뺀다() throws Exception {
		f.mail(smtp.port());
		Who admin = as("admin");
		siteName("");
		sent(sendTest(admin.http(), "", ""));
		assertThat(read(smtp.await(admin.email(), WAIT)).getSubject()).isEqualTo("메일 설정 시험");
		siteName(null);
		sent(sendTest(admin.http(), "제목", ""));
		assertThat(read(smtp.await(admin.email(), WAIT)).getSubject()).isEqualTo("제목");
	}

	@Test
	void 시험_발송_여섯째는_429_이고_다른_관리자는_보낼_수_있다() throws Exception {
		withinOneHour(() -> {
			f.mail(smtp.port());
			Who admin = as("admin");
			int before = smtp.connections();
			for (int i = 0; i < 5; i++) {
				sent(sendTest(admin.http(), "", ""));
			}
			tooMany(sendTest(admin.http(), "", ""));
			for (int i = 0; i < 5; i++) {
				smtp.await(admin.email(), WAIT);
			}
			assertThat(smtp.connections() - before).isEqualTo(5);
			sent(sendTest(as("admin").http(), "", ""));
		});
	}

	@Test
	void 칸_오류는_버킷을_쓰지_않는다() throws Exception {
		f.mail(smtp.port());
		TestHttp http = as("admin").http();
		for (int i = 0; i < 6; i++) {
			fieldError(sendTest(http, "a\nb", ""), "subject", "쓸 수 없는 문자가 있습니다");
		}
		sent(sendTest(http, "", ""));
	}

	@Test
	void 메일_설정이_없으면_409_이고_그_409_도_셈에_든다() throws Exception {
		withinOneHour(() -> {
			try (FakeSmtp own = FakeSmtp.start(new FakeSmtp.Script())) {
				f.sql("DELETE FROM settings WHERE key LIKE 'mail.%'");
				TestHttp http = as("admin").http();
				noMail(sendTest(http, "", ""));
				// 열 수 없는 비밀번호(다른 키로 봉인)도 「메일 설정 있음」이 아니다
				f.mail(own.port());
				f.sql("INSERT INTO settings (key, value) VALUES ('mail.username', 'smtp-user'), ('mail.password', ?)",
						new Seal(ConfigFile.newSealKey()).seal("mail.password", PASS));
				assertThat(view(http).get("state").asString()).isEqualTo("unreadable");
				for (int i = 0; i < 4; i++) {
					noMail(sendTest(http, "", ""));
				}
				// 409 다섯이 셈에 들었다 — 설정이 있어도 여섯째는 429
				f.mail(own.port());
				tooMany(sendTest(http, "", ""));
				assertThat(own.connections()).isZero();
			}
		});
	}

	@Test
	void 시험_제목에_CR_LF_가_있으면_422_본문의_탭_줄바꿈은_된다() throws Exception {
		f.mail(smtp.port());
		Who admin = as("admin");
		fieldError(sendTest(admin.http(), "a\r\nBcc: x@ondolith.test", ""), "subject", "쓸 수 없는 문자가 있습니다");
		fieldError(sendTest(admin.http(), "가".repeat(201), ""), "subject", "200자 이하");
		fieldError(sendTest(admin.http(), "", "가".repeat(5001)), "body", "5000자 이하");
		fieldError(sendTest(admin.http(), "", "a\u0000b"), "body", "쓸 수 없는 문자가 있습니다");
		sent(sendTest(admin.http(), "가".repeat(200), "줄\r\n줄\t탭"));
		assertThat(text(read(smtp.await(admin.email(), WAIT)))).isEqualTo("줄\n줄\t탭");
	}

	@Test
	void superuser_아니면_403_이고_settings_denied_mail_test_superuser_only() throws Exception {
		f.mail(smtp.port());
		Who op = as("operator");
		int before = smtp.connections();
		// 칸 오류 본문이어도 superuser 거절이 먼저다(N-8)
		superuserOnly(sendTest(op.http(), "a\r\nb", ""));
		assertThat(logs(op.id())).containsExactly("settings.denied settings null mail.test superuser_only");
		assertThat(smtp.connections()).isEqualTo(before);
	}

	@Test
	void 시험_발송_실패는_200_분류와_코드뿐_서버_문장과_주소가_없다(CapturedOutput out) throws Exception {
		try (FakeSmtp rejecting = FakeSmtp.start(new FakeSmtp.Script().reply("RCPT", REJECT))) {
			f.mail(rejecting.port());
			Who admin = as("admin");
			HttpResponse<String> r = sendTest(admin.http(), "", "");
			assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
			assertThat(JSON.readTree(r.body()))
				.isEqualTo(JSON.readTree("{\"sent\":false,\"category\":\"rejected\",\"code\":\"550\"}"));
			assertThat(r.body() + out.getAll()).doesNotContain("someone@example.test")
				.doesNotContain("Recipient address rejected");
			assertThat(out.getAll().lines().filter(l -> l.contains("시험 발송: 사용자 " + admin.id() + " 결과 rejected")))
				.hasSize(1);
		}
	}

	/** E1-10. 이름이 숫자로 시작할 수 없어 「흐름_1E1」이다. */
	@Test
	void 흐름_1E1_뒤_앱_로그에_SMTP_비밀번호_받는_주소_서버_문장이_없다(CapturedOutput out) throws Exception {
		Who admin = as("admin");
		saved(admin.http(), with(full(), "port", smtp.port()));
		List<String> sealed = new ArrayList<>(List.of(rows().get("mail.password")));
		view(admin.http());
		long auths = smtp.commands().stream().filter("AUTH"::equals).count();
		sent(sendTest(admin.http(), "", ""));
		smtp.await(admin.email(), WAIT);
		// 평문이어도 사용자·비밀번호가 둘 다 있으면 AUTH 한다(N-11)
		assertThat(smtp.commands().stream().filter("AUTH"::equals).count()).isEqualTo(auths + 1);
		try (FakeSmtp rejecting = FakeSmtp.start(new FakeSmtp.Script().auth("smtp-user", PASS).reply("RCPT", REJECT))) {
			// 목적지를 바꾸므로 비밀번호를 다시 넣는다(I-3)
			saved(admin.http(), with(full(), "port", rejecting.port()));
			sealed.add(rows().get("mail.password"));
			HttpResponse<String> r = sendTest(admin.http(), "", "");
			assertThat(JSON.readTree(r.body()).get("category").asString()).as(r.body()).isEqualTo("rejected");
		}
		String all = out.getAll();
		assertThat(all).doesNotContain(PASS).doesNotContain(admin.email()).doesNotContain("Recipient address rejected")
			.doesNotContain("EHLO");
		assertThat(sealed).allSatisfy(v -> assertThat(all).doesNotContain(v));
	}
}
