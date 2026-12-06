package dev.ondolithj.mail;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.config.ConfigFile;
import dev.ondolithj.shared.Seal;
import java.net.InetAddress;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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

/** A-205 조회·저장(1-E 스펙 5.3). 컨텍스트 하나를 나눠 쓰므로 시험마다 mail.* 행을 지우고, 작업 로그는 새 계정으로 센다. */
@ExtendWith(OutputCaptureExtension.class)
class MailApiTest {

	static final String PASS = "smtp-pass-9f3a";

	static final String SUPERUSER_ONLY = "저장과 시험 발송은 「관리자」 역할만 할 수 있습니다.";

	static final String PASSWORD_AGAIN = "호스트·포트·보안 연결·SMTP 사용자를 바꾸면 비밀번호를 다시 입력하세요";

	static final String ALL_KEYS = "mail.host,mail.port,mail.tls,mail.username,mail.password,mail.from,mail.from_name";

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper JSON = JsonMapper.builder().build();

	static AuthFixture f;

	record Who(UUID id, TestHttp http) {
	}

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().start(false);
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@BeforeEach
	void clean() throws SQLException {
		f.sql("DELETE FROM settings WHERE key LIKE 'mail.%'");
	}

	/** 새 계정을 만들어 로그인한다(로그인 직후라 재인증 창이 열려 있다). */
	static Who as(String role) throws Exception {
		String email = "mail" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = f.user(email, role);
		return new Who(id, f.loginAs(email));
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
}
