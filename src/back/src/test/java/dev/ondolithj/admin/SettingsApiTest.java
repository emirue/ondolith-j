package dev.ondolithj.admin;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.mail.FakeSmtp;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A-201 POST /api/admin/settings(1-B1 스펙 5절·8절). operation_logs 는 비울 수 없으니 시험마다 새 계정으로 센다. */
@ExtendWith(OutputCaptureExtension.class)
class SettingsApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static final String UNVERIFIED_SELF = "이 계정의 이메일 확인이 끝나지 않아 이메일 인증을 켤 수 없습니다. 비밀번호 찾기로 먼저 확인하세요.";

	static final String BAD_METHOD = "고를 수 있는 값이 아닙니다";

	static final String MEMBER_PASS = "signup-pass-3f9a-not-real";

	static AuthFixture f;

	static FakeSmtp smtp;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().start(false);
		f.sql("INSERT INTO settings (key, value) VALUES ('site.type', 'cms')");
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

	/** auth.% 를 바꾼 시험 뒤에 지운다 — 남으면 같은 클래스의 뒤 시험이 끔·닫힘 사이트에서 돈다(계획 Global Constraints). */
	@AfterEach
	void defaults() throws SQLException {
		f.sql("DELETE FROM settings WHERE key LIKE 'auth.%'");
	}

	static String email() {
		return "settings" + SEQ.incrementAndGet() + "@ondolith.test";
	}

	/** 새 계정을 만들고 로그인한 클라이언트. */
	static TestHttp as(String email, String... roles) throws Exception {
		f.user(email, roles);
		return f.loginAs(email);
	}

	static HttpResponse<String> save(TestHttp http, String name) throws Exception {
		return http.post("/api/admin/settings", json.writeValueAsString(Map.of("name", name)));
	}

	/** 이름에 칸을 더해 저장한다(빠진 칸은 보내지 않는다). */
	static HttpResponse<String> save(TestHttp http, String name, Object... kv) throws Exception {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("name", name);
		for (int i = 0; i < kv.length; i += 2) {
			m.put((String) kv[i], kv[i + 1]);
		}
		return http.post("/api/admin/settings", json.writeValueAsString(m));
	}

	static void auth(String key, String value) throws SQLException {
		f.sql("INSERT INTO settings (key, value) VALUES (?, ?) ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value", key,
				value);
	}

	/** 저장된 값(행이 없으면 null). */
	static String value(String key) throws SQLException {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement("SELECT value FROM settings WHERE key = ?")) {
			s.setString(1, key);
			try (ResultSet r = s.executeQuery()) {
				return r.next() ? r.getString(1) : null;
			}
		}
	}

	static List<String> summaries(UUID actor) throws SQLException {
		List<String> out = new ArrayList<>();
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT summary FROM operation_logs "
						+ "WHERE action = 'settings.update' AND actor_user_id = ? ORDER BY created_at, id")) {
			s.setObject(1, actor);
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					out.add(r.getString(1));
				}
			}
		}
		return out;
	}

	static UUID unverified(String email, String... roles) throws SQLException {
		UUID id = f.user(email, roles);
		f.sql("UPDATE users SET email_verified_at = NULL WHERE id = ?", id);
		return id;
	}

	static void reauthRequired(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(403);
		assertThat(json.readTree(r.body()).get("type").asString()).isEqualTo("urn:ondolithj:problem:reauth-required");
	}

	static boolean signedIn(TestHttp http) throws Exception {
		return !json.readTree(http.get("/api/me").body()).get("user").isNull();
	}

	static String name() {
		return "가입 설정-" + SEQ.incrementAndGet();
	}

	static JsonNode site() throws Exception {
		return json.readTree(f.http().get("/api/site").body());
	}

	static long settingsRows(UUID actor) throws SQLException {
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement(
						"SELECT count(*) FROM operation_logs WHERE action = 'settings.update' AND actor_user_id = ?")) {
			s.setObject(1, actor);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getLong(1);
			}
		}
	}

	@Test
	void 운영자와_관리자는_204_편집자는_403_익명은_401_CSRF_없으면_403() throws Exception {
		assertThat(save(as(email(), "operator"), "운영자 이름").statusCode()).isEqualTo(204);
		assertThat(save(as(email(), "admin"), "관리자 이름").statusCode()).isEqualTo(204);
		assertThat(save(as(email(), "editor"), "편집자 이름").statusCode()).isEqualTo(403);
		assertThat(save(f.http(), "익명 이름").statusCode()).isEqualTo(401);
		TestHttp op = as(email(), "operator");
		assertThat(op.postRaw("/api/admin/settings", json.writeValueAsString(Map.of("name", "x"))).statusCode())
			.isEqualTo(403);
	}

	@Test
	void 길이는_1자에서_100자까지_앞뒤_공백은_빼고_잰다() throws Exception {
		TestHttp http = as(email(), "operator");
		for (String ok : new String[] { "가", "가".repeat(100), "  " + "가".repeat(100) + "  " }) {
			assertThat(save(http, ok).statusCode()).as("[%s]", ok).isEqualTo(204);
		}
		for (String bad : new String[] { "가".repeat(101), "", "   ", " ", "​" }) {
			HttpResponse<String> r = save(http, bad);
			assertThat(r.statusCode()).as("[%s]", bad).isEqualTo(422);
			assertThat(json.readTree(r.body()).at("/errors/name").isString()).as("[%s]", bad).isTrue();
		}
	}

	@Test
	void 제어_문자가_든_이름은_500_이_아니라_422() throws Exception {
		HttpResponse<String> r = save(as(email(), "operator"), "a\u0000b");
		assertThat(r.statusCode()).isEqualTo(422);
		assertThat(json.readTree(r.body()).at("/errors/name").asString()).isEqualTo("쓸 수 없는 문자가 있습니다");
	}

	@Test
	void JSON_이_아니면_400() throws Exception {
		assertThat(as(email(), "operator").post("/api/admin/settings", "not json").statusCode()).isEqualTo(400);
	}

	@Test
	void 앞뒤_공백을_뺀_값이_공개_사이트_정보에_보인다() throws Exception {
		assertThat(save(as(email(), "operator"), "  새 이름 ").statusCode()).isEqualTo(204);
		assertThat(site().get("name").asString()).isEqualTo("새 이름");
	}

	@Test
	void 바뀌면_행_하나_같은_값이면_행이_늘지_않는다() throws Exception {
		String email = email();
		UUID id = f.user(email, "operator");
		TestHttp http = f.loginAs(email);
		String name = "이름-" + SEQ.incrementAndGet();
		assertThat(save(http, name).statusCode()).isEqualTo(204);
		assertThat(settingsRows(id)).isEqualTo(1);
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT summary, target_type, target_id IS NULL, actor_email "
						+ "FROM operation_logs WHERE action = 'settings.update' AND actor_user_id = ?")) {
			s.setObject(1, id);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				assertThat(r.getString(1)).isEqualTo("site.name");
				assertThat(r.getString(2)).isEqualTo("settings");
				assertThat(r.getBoolean(3)).isTrue();
				assertThat(r.getString(4)).isEqualTo(email);
			}
		}
		assertThat(save(http, name).statusCode()).isEqualTo(204);
		assertThat(settingsRows(id)).isEqualTo(1);
	}

	@Test
	void 본문의_다른_칸은_읽지_않는다() throws Exception {
		TestHttp http = as(email(), "operator");
		HttpResponse<String> r = http.post("/api/admin/settings",
				json.writeValueAsString(Map.of("name", "x", "type", "shop")));
		assertThat(r.statusCode()).isEqualTo(204);
		assertThat(site().get("type").asString()).isEqualTo("cms");
	}

	@Test
	void 작업_로그_행에_비밀번호_세션_토큰_DB_비밀번호가_없다() throws Exception {
		String email = email();
		UUID id = f.user(email, "operator");
		TestHttp http = f.loginAs(email);
		assertThat(save(http, "비밀 검사-" + SEQ.incrementAndGet()).statusCode()).isEqualTo(204);
		List<String> rows = new ArrayList<>();
		try (Connection c = f.db();
				PreparedStatement s = c
					.prepareStatement("SELECT row_to_json(o)::text FROM operation_logs o WHERE actor_user_id = ?")) {
			s.setObject(1, id);
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					rows.add(r.getString(1));
				}
			}
		}
		assertThat(rows).hasSize(2); // auth.login, settings.update
		String session = http.cookie("SESSION");
		String xsrf = http.xsrf();
		assertThat(session).isNotBlank();
		assertThat(xsrf).isNotBlank();
		assertThat(rows).allSatisfy(row -> assertThat(row).doesNotContain(AuthFixture.PASSWORD).doesNotContain(session)
			.doesNotContain(xsrf).doesNotContain(f.pg.getPassword()));
	}

	@Test
	void 기록이_실패해도_저장은_204_이고_ERROR_줄에_이메일과_IP_가_없다(CapturedOutput out) throws Exception {
		String email = email();
		TestHttp http = as(email, "operator");
		String name = "기록 실패-" + SEQ.incrementAndGet();
		// 행 값이 메시지에 들어간다 — PostgreSQL 제약 위반의 「Failing row contains (…)」와 같은 위험을 재현한다
		f.sql("""
				CREATE FUNCTION oplog_reject() RETURNS trigger LANGUAGE plpgsql AS $$
				BEGIN RAISE EXCEPTION 'rejected: %', row_to_json(NEW); END $$""");
		f.sql("CREATE TRIGGER oplog_reject BEFORE INSERT ON operation_logs FOR EACH ROW EXECUTE FUNCTION oplog_reject()");
		try {
			assertThat(save(http, name).statusCode()).isEqualTo(204);
		} finally {
			f.sql("DROP TRIGGER oplog_reject ON operation_logs");
			f.sql("DROP FUNCTION oplog_reject()");
		}
		assertThat(site().get("name").asString()).isEqualTo(name);
		// 예외 메시지는 여러 줄(SQL 본문)이라 행 값이 다음 줄로 밀린다 — 이메일·rejected 는 출력 전체에서 본다
		assertThat(out.getAll()).doesNotContain(email).doesNotContain("rejected");
		// 127.0.0.1 은 다른 줄(기동 로그 등)에도 나오므로 기록 실패 줄만 본다
		List<String> lines = out.getAll().lines().filter(l -> l.contains("작업 로그를 남기지 못했습니다")).toList();
		assertThat(lines).isNotEmpty();
		assertThat(lines).allSatisfy(l -> assertThat(l).contains("settings.update").doesNotContain(email)
			.doesNotContain("127.0.0.1").doesNotContain("rejected"));
	}

	// --- 1-E3 A-201 이메일 인증·가입 방식·가입 닫기(스펙 7.6·7.8) ---

	/** E3-10: 요약은 바뀐 키 이름을 site.name 다음 3.1 표 차례로 잇는다. 빠진 칸은 그대로다(N-21). */
	@Test
	void 키_셋을_저장하면_바뀐_키_이름이_요약이고_빠지면_그대로() throws Exception {
		String email = email();
		UUID id = f.user(email, "operator");
		TestHttp http = f.loginAs(email);
		String name = name();
		assertThat(save(http, name, "email_verification_required", true, "signup_method", "password", "signup_closed", true)
			.statusCode()).isEqualTo(204);
		assertThat(summaries(id))
			.containsExactly("site.name,auth.email_verification_required,auth.signup_method,auth.signup_closed");
		assertThat(save(http, name).statusCode()).isEqualTo(204);
		assertThat(value("auth.email_verification_required")).isEqualTo("true");
		assertThat(value("auth.signup_method")).isEqualTo("password");
		assertThat(value("auth.signup_closed")).isEqualTo("true");
		assertThat(summaries(id)).hasSize(1);
		Map<String, Object> nulls = new HashMap<>();
		nulls.put("name", name);
		nulls.put("email_verification_required", null);
		nulls.put("signup_method", null);
		nulls.put("signup_closed", null);
		assertThat(http.post("/api/admin/settings", json.writeValueAsString(nulls)).statusCode()).isEqualTo(204);
		assertThat(value("auth.signup_method")).isEqualTo("password");
		assertThat(summaries(id)).hasSize(1);
		assertThat(save(http, name, "signup_closed", false).statusCode()).isEqualTo(204);
		assertThat(summaries(id)).last().isEqualTo("auth.signup_closed");
	}

	@Test
	void signup_method_가_틀리면_422_이고_값이_그대로() throws Exception {
		TestHttp http = as(email(), "operator");
		for (String bad : List.of("", "closed", "LINK", "Password")) {
			HttpResponse<String> r = save(http, name(), "signup_method", bad);
			assertThat(r.statusCode()).as("[%s] %s", bad, r.body()).isEqualTo(422);
			assertThat(json.readTree(r.body()).at("/errors/signup_method").asString()).isEqualTo(BAD_METHOD);
			assertThat(value("auth.signup_method")).isNull();
		}
	}

	/** 계획 해석 14·R-6: "maybe"·객체는 400 이다. "true"·1 은 Jackson 3 이 참으로 바꿔 204 로 받는다(사용자 승인 2026-12-07). */
	@Test
	void 참거짓_칸에_maybe_나_객체면_400_이고_true_와_1_은_참으로_204() throws Exception {
		TestHttp http = as(email(), "operator");
		for (String field : List.of("email_verification_required", "signup_closed")) {
			for (Object bad : List.of("maybe", Map.of("a", 1))) {
				assertThat(save(http, name(), field, bad).statusCode()).as("%s %s", field, bad).isEqualTo(400);
				assertThat(value("auth." + field)).isNull();
			}
			for (Object loose : List.of("true", 1)) {
				// 사용자 승인(2026-12-07, R-6): Jackson 3 이 "true"·1 을 참으로 바꿔 받는다 — 스펙 7.6 「아니면 400」보다 약하지만 그대로 둔다
				assertThat(save(http, name(), field, loose).statusCode()).as("%s %s", field, loose).isEqualTo(204);
				assertThat(value("auth." + field)).as("%s %s 의 저장값", field, loose).isEqualTo("true");
				f.sql("DELETE FROM settings WHERE key LIKE 'auth.%'");
			}
		}
	}

	@Test
	void 가입_닫기와_열기는_재인증_없이_204() throws Exception {
		TestHttp http = as(email(), "operator");
		f.reauthAt(http, null);
		assertThat(save(http, name(), "signup_closed", true).statusCode()).isEqualTo(204);
		assertThat(value("auth.signup_closed")).isEqualTo("true");
		assertThat(save(http, name(), "signup_closed", false).statusCode()).isEqualTo(204);
		assertThat(value("auth.signup_closed")).isEqualTo("false");
	}

	/** T34: 인증 켬 → 끔만 처리기 안에서 조건부로 재인증한다(N-29). */
	@Test
	void 인증을_끄는_저장은_재인증_창이_닫혀_있으면_403_reauth_required_이고_값이_그대로() throws Exception {
		TestHttp http = as(email(), "operator");
		f.reauthAt(http, null);
		reauthRequired(save(http, name(), "email_verification_required", false));
		assertThat(value("auth.email_verification_required")).isNull();
		f.reauthAt(http, Instant.now());
		assertThat(save(http, name(), "email_verification_required", false).statusCode()).isEqualTo(204);
		assertThat(value("auth.email_verification_required")).isEqualTo("false");
	}

	@Test
	void 이름만_저장은_창이_닫혀도_204() throws Exception {
		TestHttp http = as(email(), "operator");
		f.reauthAt(http, null);
		assertThat(save(http, name()).statusCode()).isEqualTo(204);
	}

	/** 「바뀜」은 저장된 값과 견준다 — 요청이 false 를 실었다는 것만으로 묻지 않는다. */
	@Test
	void 이미_끈_사이트에서_끔을_다시_실어_보내도_재인증_없이_204() throws Exception {
		auth("auth.email_verification_required", "false");
		TestHttp http = as(email(), "operator");
		f.reauthAt(http, null);
		assertThat(save(http, name(), "email_verification_required", false).statusCode()).isEqualTo(204);
	}

	@Test
	void 방식만_바꾸는_저장은_재인증_없이_204_요약은_auth_signup_method() throws Exception {
		String email = email();
		UUID id = f.user(email, "operator");
		TestHttp http = f.loginAs(email);
		String name = name();
		assertThat(save(http, name).statusCode()).isEqualTo(204);
		f.reauthAt(http, null);
		assertThat(save(http, name, "signup_method", "password").statusCode()).isEqualTo(204);
		assertThat(summaries(id)).containsExactly("site.name", "auth.signup_method");
	}

	/** T35: 같은 트랜잭션에서 인증 시각 NULL 계정의 기준 시각을 옮긴다(N-30). */
	@Test
	void 켜는_저장은_인증_시각_없는_계정의_세션을_끊고_확인된_계정의_세션은_둔다() throws Exception {
		auth("auth.email_verification_required", "false");
		String u = email();
		unverified(u);
		TestHttp pending = f.loginAs(u);
		String v = email();
		f.user(v);
		TestHttp verified = f.loginAs(v);
		TestHttp admin = as(email(), "operator");
		assertThat(signedIn(pending)).isTrue();
		assertThat(save(admin, name(), "email_verification_required", true).statusCode()).isEqualTo(204);
		assertThat(value("auth.email_verification_required")).isEqualTo("true");
		assertThat(signedIn(pending)).isFalse();
		assertThat(signedIn(verified)).isTrue();
		assertThat(signedIn(admin)).isTrue();
	}

	@Test
	void 요청자_본인의_인증_시각이_NULL_이면_켜는_저장은_409_이고_값이_그대로() throws Exception {
		auth("auth.email_verification_required", "false");
		String email = email();
		unverified(email, "operator");
		HttpResponse<String> r = save(f.loginAs(email), name(), "email_verification_required", true);
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(409);
		assertThat(json.readTree(r.body()).get("detail").asString()).isEqualTo(UNVERIFIED_SELF);
		assertThat(value("auth.email_verification_required")).isEqualTo("false");
	}

	@Test
	void 재인증_403_과_409_는_작업_로그를_남기지_않는다() throws Exception {
		String a = email();
		UUID ida = f.user(a, "operator");
		TestHttp http = f.loginAs(a);
		f.reauthAt(http, null);
		reauthRequired(save(http, name(), "email_verification_required", false));
		assertThat(summaries(ida)).isEmpty();

		auth("auth.email_verification_required", "false");
		String b = email();
		UUID idb = unverified(b, "operator");
		assertThat(save(f.loginAs(b), name(), "email_verification_required", true).statusCode()).isEqualTo(409);
		assertThat(summaries(idb)).isEmpty();
	}

	/** E3-11(계획 해석 2): 손으로 넣은 값은 읽는 곳 넷 모두에서 강한 쪽(켬·link·닫힘)이다. */
	@Test
	void 알_수_없는_설정_값은_켬_링크_닫힘으로_읽는다() throws Exception {
		auth("auth.email_verification_required", "yes");
		auth("auth.signup_method", "PASSWORD");
		auth("auth.signup_closed", "1");
		JsonNode s = site();
		assertThat(s.get("email_verification_required").asBoolean()).isTrue();
		assertThat(s.get("signup_method").asString()).isEqualTo("link");
		assertThat(s.get("signup_closed").asBoolean()).isTrue();
		assertThat(s.get("signup_open").asBoolean()).isFalse();
		assertThat(f.http().post("/api/account/signup", json.writeValueAsString(
				Map.of("email", email(), "display_name", "회원", "password", MEMBER_PASS))).statusCode()).isEqualTo(403);
		String u = email();
		unverified(u);
		assertThat(f.http().post("/api/auth/login", AuthFixture.loginBody(u, AuthFixture.PASSWORD)).statusCode())
			.isEqualTo(403);
		TestHttp http = as(email(), "operator");
		f.reauthAt(http, null);
		reauthRequired(save(http, name(), "email_verification_required", false));
		f.drainMail();
	}

	/** Review Focus 5(7.6 전환 표 마지막 행): 끔 동안 가입 → 켬 → 세션 끊김 → 403 재발송 → 확인 → 로그인. */
	@Test
	void 끔_동안_가입한_계정은_켜면_세션이_끊기고_로그인_403_재발송_메일의_링크와_지금_비밀번호로_확인한_뒤_로그인_204()
			throws Exception {
		auth("auth.email_verification_required", "false");
		String m = email();
		assertThat(f.http().post("/api/account/signup",
				json.writeValueAsString(Map.of("email", m, "display_name", "끔 회원", "password", MEMBER_PASS))).statusCode())
			.isEqualTo(204);
		TestHttp member = f.http();
		assertThat(member.post("/api/auth/login", AuthFixture.loginBody(m, MEMBER_PASS)).statusCode()).isEqualTo(204);
		assertThat(signedIn(member)).isTrue();

		assertThat(save(as(email(), "operator"), name(), "email_verification_required", true).statusCode()).isEqualTo(204);
		assertThat(signedIn(member)).isFalse();
		assertThat(f.http().post("/api/auth/login", AuthFixture.loginBody(m, MEMBER_PASS)).statusCode()).isEqualTo(403);
		f.drainMail();
		String link = smtp.await(m, Duration.ofSeconds(10)).firstLink();
		assertThat(link).matches("^http://site\\.ondolith\\.test/verify#[A-Za-z0-9_-]{43}$");
		assertThat(f.http().post("/api/account/verify",
				json.writeValueAsString(Map.of("token", link.substring(link.indexOf('#') + 1), "password", MEMBER_PASS)))
			.statusCode()).isEqualTo(204);
		assertThat(f.http().post("/api/auth/login", AuthFixture.loginBody(m, MEMBER_PASS)).statusCode()).isEqualTo(204);
	}

	/** 사업자 칸(3-A1 스펙 3절, P3A1-10). 행은 시험마다 지운다. 값은 누가 봐도 시험 값이다. */
	@AfterEach
	void business() throws SQLException {
		f.sql("DELETE FROM settings WHERE key LIKE 'business.%'");
	}

	static Map<String, String> businessAll() {
		Map<String, String> m = new LinkedHashMap<>();
		m.put("name", "시험 상호");
		m.put("owner", "시험 대표");
		m.put("reg_no", "000-00-00000");
		m.put("sales_no", "제0000-시험-0000호");
		m.put("address", "시험시 시험로 1");
		m.put("phone", "000-0000-0000");
		m.put("email", "shop@ondolith.test");
		m.put("privacy_on", "시험 책임자");
		m.put("fax", "000-0000-0001");
		m.put("hours", "평일 9-18시");
		return m;
	}

	@Test
	void P3A1_10_사업자_칸을_저장하고_지우고_빠지면_그대로이며_api_site_에_나온다() throws Exception {
		TestHttp http = as(email(), "operator");
		String name = name();
		assertThat(save(http, name, "business", businessAll()).statusCode()).isEqualTo(204);
		assertThat(site().get("business")).isEqualTo(json.valueToTree(businessAll()));
		assertThat(save(http, name, "business", Map.of("phone", "")).statusCode()).isEqualTo(204);
		Map<String, String> phoneless = businessAll();
		phoneless.put("phone", "");
		assertThat(site().get("business")).isEqualTo(json.valueToTree(phoneless));
		assertThat(save(http, name).statusCode()).isEqualTo(204);
		assertThat(site().get("business")).isEqualTo(json.valueToTree(phoneless));
		f.sql("DELETE FROM settings WHERE key = 'business.fax'");
		assertThat(site().get("business").get("fax").asString()).isEmpty();
	}

	@Test
	void P3A1_10_201자와_글자_사이_제어_문자는_422_이고_아무_키도_저장되지_않는다() throws Exception {
		TestHttp http = as(email(), "operator");
		String before = value("site.name");
		HttpResponse<String> r = save(http, name(), "business", Map.of("reg_no", "가".repeat(201), "owner", "시험 대표"));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
		assertThat(json.readTree(r.body()).at("/errors/business.reg_no").asString()).isEqualTo("200자 이하");
		for (String v : List.of("a\u0000b", "a\nb")) {
			r = save(http, name(), "business", Map.of("name", v, "owner", "시험 대표"));
			assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
			assertThat(json.readTree(r.body()).at("/errors/business.name").asString()).isEqualTo("쓸 수 없는 문자가 있습니다");
		}
		assertThat(value("business.owner")).isNull();
		assertThat(value("site.name")).isEqualTo(before);
		assertThat(save(http, name(), "business", Map.of("reg_no", "가".repeat(200))).statusCode()).isEqualTo(204);
		assertThat(value("business.reg_no")).isEqualTo("가".repeat(200));
	}

	/** Review Focus 1: 보이지 않는 글자로 미입력 경고를 비켜 갈 수 없다(R-12). 글자와 섞인 영폭 문자는 그대로(R-18). */
	@Test
	void P3A1_10_보이지_않는_문자만이면_지움이고_섞인_영폭_문자는_그대로다() throws Exception {
		TestHttp http = as(email(), "operator");
		for (String v : List.of("\u200B", "\u0000", "   ", " \u00A0 ")) {
			auth("business.name", "시험 상호");
			assertThat(save(http, name(), "business", Map.of("name", v)).statusCode()).as("[%s]", v).isEqualTo(204);
			assertThat(value("business.name")).as("[%s]", v).isEmpty();
		}
		assertThat(save(http, name(), "business", Map.of("name", "\u00A0a\u200Bb ")).statusCode()).isEqualTo(204);
		assertThat(value("business.name")).isEqualTo("a\u200Bb");
	}

	@Test
	void P3A1_10_작업_로그_요약은_바뀐_키_이름뿐이고_값이_없으며_같은_값은_행이_없다(CapturedOutput out) throws Exception {
		String email = email();
		UUID id = f.user(email, "operator");
		TestHttp http = f.loginAs(email);
		String name = site().get("name").asString();
		Map<String, String> body = Map.of("phone", "000-1111-2222", "name", "시험 상호 기록");
		assertThat(save(http, name, "business", body).statusCode()).isEqualTo(204);
		assertThat(summaries(id)).containsExactly("business.name,business.phone");
		assertThat(save(http, name, "business", body).statusCode()).isEqualTo(204);
		assertThat(summaries(id)).hasSize(1);
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT coalesce(string_agg(o::text, ','), '') FROM operation_logs o")) {
			try (ResultSet r = s.executeQuery()) {
				r.next();
				assertThat(r.getString(1)).doesNotContain("000-1111-2222").doesNotContain("시험 상호 기록");
			}
		}
		assertThat(out.getAll()).doesNotContain("000-1111-2222").doesNotContain("시험 상호 기록");
	}

	/** 4-D PD-18·P4D-14: 기본 설명(site.description). 사업자 칸과 같은 규칙이다 — 300자, 글자 사이 제어 문자 거부, 빠지면 그대로, "" 면 지움. */
	@Test
	void P4D_14_기본_설명은_300자까지이고_301자와_제어_문자는_422_이며_api_site_에_나온다() throws Exception {
		TestHttp http = as(email(), "operator");
		try {
			HttpResponse<String> r = save(http, name(), "description", "가".repeat(301));
			assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
			assertThat(json.readTree(r.body()).at("/errors/description").asString()).isEqualTo("300자 이하");
			for (String v : List.of("a\u0000b", "a\nb")) {
				r = save(http, name(), "description", v);
				assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
				assertThat(json.readTree(r.body()).at("/errors/description").asString()).isEqualTo("쓸 수 없는 문자가 있습니다");
			}
			assertThat(value("site.description")).isNull();
			assertThat(save(http, name(), "description", " " + "가".repeat(300) + " ").statusCode()).isEqualTo(204);
			assertThat(value("site.description")).isEqualTo("가".repeat(300));
			assertThat(site().get("description").asString()).isEqualTo("가".repeat(300));
			assertThat(save(http, name()).statusCode()).isEqualTo(204);
			assertThat(value("site.description")).isEqualTo("가".repeat(300));
			assertThat(save(http, name(), "description", "").statusCode()).isEqualTo(204);
			assertThat(site().get("description").asString()).isEmpty();
		}
		finally {
			f.sql("DELETE FROM settings WHERE key = 'site.description'");
		}
	}

	// --- 6-I 로고·파비콘(FR-310, U13 (가)) ---

	/** ICO 파일: ICONDIR(6바이트) + 항목 하나(16바이트) 뒤에 PNG 한 장. */
	static byte[] ico() throws Exception {
		byte[] png = MediaApiTest.png(16, 16);
		java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(22 + png.length).order(java.nio.ByteOrder.LITTLE_ENDIAN);
		b.putShort((short) 0).putShort((short) 1).putShort((short) 1);
		b.put((byte) 16).put((byte) 16).put((byte) 0).put((byte) 0).putShort((short) 1).putShort((short) 32).putInt(png.length).putInt(22);
		return b.put(png).array();
	}

	/**
	 * 로고·파비콘은 A-310 사진만 가리킨다. 그 올리기는 jpg·png 선언만 받고(415) 바이트를 다시 읽어 jpg·png 가 아니면 422 다 — SVG·ICO 는 media 행이 될 수
	 * 없다(media.mime_type CHECK 도 둘뿐). 그래서 로고 칸의 「사진 id」 검사가 형식 검사다.
	 */
	@Test
	void P6I_1_로고_파비콘이_가리키는_A_310_은_SVG_와_ICO_를_받지_않는다() throws Exception {
		TestHttp http = as(email(), "operator");
		byte[] svg = "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
		byte[] ico = ico();
		long rows = MediaApiTest.rows(f);
		for (String type : List.of("image/svg+xml", "image/x-icon", "image/vnd.microsoft.icon")) {
			MediaApiTest.refused(MediaApiTest.upload(http, type, type.contains("svg") ? svg : ico), 415, MediaApiTest.ONLY);
		}
		for (byte[] body : List.of(svg, ico)) {
			for (String type : List.of("image/png", "image/jpeg")) {
				assertThat(MediaApiTest.upload(http, type, body).statusCode()).as(type).isEqualTo(422);
			}
		}
		assertThat(MediaApiTest.rows(f)).isEqualTo(rows);
	}

	/**
	 * 로고·파비콘(A-201): 6-B 대표 이미지와 같은 규칙 — media 행이 있는 사진 id 만 받고(다른 표의 SVG 첨부 id 도 422), 한 칸이라도 틀리면 아무 키도 저장하지
	 * 않는다. 빈 값은 빼기(기본 마크), 빠지면 그대로. /api/site 는 사진 행이 있을 때만 /api/media/{id}, 아니면 null(지웠거나 DB 값이 깨졌어도 200).
	 * 작업 로그 요약은 바뀐 키 이름뿐이다.
	 */
	@Test
	void P6I_1_로고와_파비콘은_올린_사진_id_만_받고_api_site_에_주소로_나온다() throws Exception {
		String email = email();
		UUID actor = f.user(email, "operator");
		TestHttp http = f.loginAs(email);
		HttpResponse<String> up = MediaApiTest.upload(http, "image/png", MediaApiTest.png(32, 32));
		assertThat(up.statusCode()).as(up.body()).isEqualTo(201);
		UUID photo = UUID.fromString(json.readTree(up.body()).get("id").asString());
		UUID board = UUID.randomUUID(), post = UUID.randomUUID(), svg = UUID.randomUUID();
		f.sql("INSERT INTO boards (id, slug, name) VALUES (?, 'p6i-board', '로고 시험')", board);
		f.sql("INSERT INTO posts (id, board_id, title, body, body_html, status) VALUES (?, ?, 't', 'b', '<p>b</p>', 'published')", post, board);
		f.sql("INSERT INTO attachments (id, post_id, stored_path, original_name, mime_type, byte_size) VALUES (?, ?, ?, 'a.svg', 'image/svg+xml', 1)", svg,
				post, "attachments/2026/12/" + svg);
		try {
			for (String field : List.of("logo", "favicon")) {
				for (String bad : List.of("not-a-uuid", UUID.randomUUID().toString(), svg.toString(), "../" + photo, photo + " x")) {
					HttpResponse<String> r = save(http, name(), field, bad, "signup_closed", true);
					assertThat(r.statusCode()).as(bad).isEqualTo(422);
					assertThat(json.readTree(r.body()).at("/errors/" + field).asString()).as(bad).isEqualTo("올린 사진이 아닙니다");
				}
			}
			assertThat(value("site.logo")).isNull();
			assertThat(value("site.favicon")).isNull();
			assertThat(value("auth.signup_closed")).isNull();
			assertThat(site().get("logo").isNull()).isTrue();
			assertThat(site().get("favicon").isNull()).isTrue();

			assertThat(save(http, name(), "logo", " " + photo.toString().toUpperCase(java.util.Locale.ROOT) + " ", "favicon", photo.toString())
				.statusCode()).isEqualTo(204);
			assertThat(value("site.logo")).isEqualTo(photo.toString());
			assertThat(value("site.favicon")).isEqualTo(photo.toString());
			assertThat(site().get("logo").asString()).isEqualTo("/api/media/" + photo);
			assertThat(site().get("favicon").asString()).isEqualTo("/api/media/" + photo);
			assertThat(summaries(actor)).containsExactly("site.name,site.logo,site.favicon");

			assertThat(save(http, name()).statusCode()).isEqualTo(204);
			assertThat(value("site.logo")).isEqualTo(photo.toString());
			assertThat(save(http, name(), "logo", "").statusCode()).isEqualTo(204);
			assertThat(value("site.logo")).isEmpty();
			assertThat(site().get("logo").isNull()).isTrue();
			assertThat(site().get("favicon").asString()).isEqualTo("/api/media/" + photo);
			assertThat(summaries(actor)).last().isEqualTo("site.name,site.logo");

			f.sql("DELETE FROM media WHERE id = ?", photo);
			assertThat(site().get("favicon").isNull()).isTrue();
			for (String broken : List.of("x')::uuid", "00000000-0000-0000-0000-00000000000g")) {
				auth("site.favicon", broken);
				HttpResponse<String> r = f.http().get("/api/site");
				assertThat(r.statusCode()).as(broken).isEqualTo(200);
				assertThat(json.readTree(r.body()).get("favicon").isNull()).as(broken).isTrue();
			}
		}
		finally {
			f.sql("DELETE FROM settings WHERE key IN ('site.logo', 'site.favicon')");
			f.sql("DELETE FROM boards WHERE id = ?", board);
		}
	}

	/**
	 * 6-H 카카오맵 JavaScript 키(FR-716, 원문 19-screen-io A-201): 공백 제거 뒤 영문·숫자·_·- 100자 이하, 아니면 422 이고 아무것도 저장하지 않는다. 빈 값은
	 * 끄기, 빠지면 그대로다. 페이지에 실리는 공개 값이라 봉인하지 않고 /api/site 가 낸다(없으면 null). 작업 로그는 키 이름 요약이다.
	 */
	@Test
	void P6H_1_카카오맵_키는_꼴을_보고_공개_값으로_나오며_작업_로그에_키_이름이_남는다() throws Exception {
		String email = email();
		UUID id = f.user(email, "operator");
		TestHttp http = f.loginAs(email);
		String n = name();
		// 이름을 먼저 맞춰 둔다 — 아래 요약에 site.name 이 섞이지 않게
		assertThat(save(http, n).statusCode()).isEqualTo(204);
		try {
			for (String bad : List.of("a b", "키값", "a".repeat(101), "<script>", "a/b", "a.b", "a\u0000b")) {
				HttpResponse<String> r = save(http, n, "kakao_map_key", bad);
				assertThat(r.statusCode()).as(bad).isEqualTo(422);
				assertThat(json.readTree(r.body()).at("/errors/kakao_map_key").asString()).as(bad)
					.isEqualTo("영문·숫자·_·- 로 된 100자 이하의 JavaScript 키를 넣으세요");
			}
			assertThat(value("map.kakao_key")).isNull();
			assertThat(site().get("kakao_map_key").isNull()).isTrue();
			String key = "0123456789abcdef_ABC-" + "a".repeat(79);
			assertThat(save(http, n, "kakao_map_key", " " + key + " ").statusCode()).isEqualTo(204);
			assertThat(value("map.kakao_key")).isEqualTo(key);
			assertThat(site().get("kakao_map_key").asString()).isEqualTo(key);
			assertThat(summaries(id)).containsExactly("site.name", "map.kakao_key");
			assertThat(save(http, n).statusCode()).isEqualTo(204);
			assertThat(value("map.kakao_key")).isEqualTo(key);
			assertThat(save(http, n, "kakao_map_key", "").statusCode()).isEqualTo(204);
			assertThat(site().get("kakao_map_key").isNull()).isTrue();
			assertThat(summaries(id)).containsExactly("site.name", "map.kakao_key", "map.kakao_key");
		}
		finally {
			f.sql("DELETE FROM settings WHERE key = 'map.kakao_key'");
		}
	}
}
