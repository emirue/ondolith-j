package dev.ondolithj.auth;

import static dev.ondolithj.auth.AuthFixture.PASSWORD;
import static dev.ondolithj.auth.AuthFixture.loginBody;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.account.PasswordReset;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 본인 전용 API(1-E4 스펙 4절). P-108·P-109 는 로그인만 요구한다 — 역할이 없어도 된다.
 * P-109 의 재인증 버킷은 기본 한도(5/분)다 — 계정은 시험마다 새로 만든다.
 */
@ExtendWith(OutputCaptureExtension.class)
class MeApiTest {

	static final String NEW = "me-new-pass-7c1d";

	static final String WRONG = "wrong-pass-0000";

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().start(false);
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	record Login(UUID id, TestHttp http) {
	}

	static Login login(String... roles) throws Exception {
		String email = "me" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = f.user(email, roles);
		return new Login(id, f.loginAs(email));
	}

	static String body(String displayName) {
		return json.writeValueAsString(Map.of("display_name", displayName));
	}

	static String name(UUID id) throws SQLException {
		return text("SELECT display_name FROM users WHERE id = ?", id);
	}

	static String hash(UUID id) throws SQLException {
		return text("SELECT password_hash FROM users WHERE id = ?", id);
	}

	static String text(String sql, UUID id) throws SQLException {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement(sql)) {
			s.setObject(1, id);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getString(1);
			}
		}
	}

	static String pw(String current, String fresh) {
		return json.writeValueAsString(Map.of("current_password", current, "new_password", fresh));
	}

	static HttpResponse<String> change(TestHttp http, String current, String fresh) throws Exception {
		return http.post("/api/me/password", pw(current, fresh));
	}

	/** 422 이고 errors 가 그 칸 하나, 문구가 같다. */
	static void fieldError(HttpResponse<String> r, String field, String message) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
		JsonNode errors = json.readTree(r.body()).get("errors");
		assertThat(errors.propertyNames()).as(r.body()).containsExactly(field);
		assertThat(errors.get(field).asString()).isEqualTo(message);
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

	@Test
	void 익명은_401_problem() throws Exception {
		String[][] cases = { { "/api/me/display-name", body("새 이름") }, { "/api/me/display-name", "{}" },
				{ "/api/me/password", pw(PASSWORD, NEW) }, { "/api/me/password", "{}" } };
		for (String[] c : cases) {
			HttpResponse<String> r = f.http().post(c[0], c[1]);
			assertThat(r.statusCode()).as(c[0] + " " + r.body()).isEqualTo(401);
			assertThat(r.headers().firstValue("Content-Type").orElse("")).contains("problem+json");
			assertThat(json.readTree(r.body()).get("detail").asString()).isEqualTo("로그인이 필요합니다");
		}
	}

	@Test
	void 역할_없는_회원은_204_이고_api_me_의_display_name_이_바뀐다() throws Exception {
		Login a = login();
		assertThat(a.http().post("/api/me/display-name", body(" 새 이름 ")).statusCode()).isEqualTo(204);
		JsonNode me = json.readTree(a.http().get("/api/me").body());
		assertThat(me.at("/user/display_name").asString()).isEqualTo("새 이름");
		assertThat(name(a.id())).isEqualTo("새 이름");
	}

	@Test
	void 회수된_세션은_401() throws Exception {
		Login a = login();
		f.sql("UPDATE users SET sessions_valid_from = sessions_valid_from + interval '1 second' WHERE id = ?", a.id());
		assertThat(a.http().post("/api/me/display-name", body("새 이름")).statusCode()).isEqualTo(401);
		assertThat(name(a.id())).isEmpty();
	}

	@Test
	void CSRF_없으면_403() throws Exception {
		Login a = login();
		assertThat(a.http().postRaw("/api/me/display-name", body("새 이름")).statusCode()).isEqualTo(403);
		assertThat(name(a.id())).isEmpty();
	}

	@Test
	void 표시_이름은_1자에서_100자() throws Exception {
		Login a = login();
		String[] bad = { "가".repeat(101), "   ", " ", "​", "a\u0000b", "a\nb" };
		for (String v : bad) {
			HttpResponse<String> r = a.http().post("/api/me/display-name", body(v));
			assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
			assertThat(json.readTree(r.body()).at("/errors/display_name").isString()).as(r.body()).isTrue();
		}
		HttpResponse<String> none = a.http().post("/api/me/display-name", "{}");
		assertThat(none.statusCode()).as(none.body()).isEqualTo(422);
		assertThat(json.readTree(none.body()).at("/errors/display_name").isString()).isTrue();
		assertThat(name(a.id())).isEmpty();
		assertThat(a.http().post("/api/me/display-name", body("가".repeat(100))).statusCode()).isEqualTo(204);
		assertThat(name(a.id())).isEqualTo("가".repeat(100));
	}

	@Test
	void 본문의_id_email_은_읽지_않는다() throws Exception {
		Login a = login();
		Login other = login();
		String otherEmail = "other-of-" + SEQ.incrementAndGet() + "@ondolith.test";
		String b = json.writeValueAsString(Map.of("display_name", "내 이름", "id", other.id().toString(), "email", otherEmail));
		assertThat(a.http().post("/api/me/display-name", b).statusCode()).isEqualTo(204);
		assertThat(name(a.id())).isEqualTo("내 이름");
		assertThat(name(other.id())).isEmpty();
		assertThat(one("SELECT count(*) FROM users WHERE email = ?", otherEmail)).isZero();
	}

	/** 요청이 사용자 읽기를 지난 뒤, 쓰기 직전에 계정이 꺼진다. LastAdminTest 의 활성화 경쟁 꼴이다. */
	@Test
	@Timeout(90)
	void 요청_중에_비활성화되면_0행이고_401() throws Exception {
		Login a = login();
		CompletableFuture<HttpResponse<String>> sent;
		try (Connection c = f.db()) {
			c.setAutoCommit(false);
			try {
				try (Statement s = c.createStatement()) {
					s.execute("SET lock_timeout = '5s'");
					s.execute("SET statement_timeout = '30s'");
					s.execute("LOCK TABLE users IN SHARE MODE");
				}
				sent = a.http().postAsync("/api/me/display-name", body("새 이름"), Duration.ofSeconds(30));
				f.awaitLockWaiters(1);
				try (PreparedStatement g = c.prepareStatement("UPDATE users SET is_active = false WHERE id = ?")) {
					g.setObject(1, a.id());
					g.executeUpdate();
				}
				c.commit();
			}
			finally {
				c.rollback();
			}
		}
		HttpResponse<String> r = sent.get(30, TimeUnit.SECONDS);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(401);
		assertThat(name(a.id())).isEmpty();
	}

	@Test
	void 표시_이름_수정은_작업_로그를_남기지_않는다() throws Exception {
		Login a = login();
		assertThat(a.http().post("/api/me/display-name", body("새 이름")).statusCode()).isEqualTo(204);
		assertThat(one("SELECT count(*) FROM operation_logs WHERE actor_user_id = ? AND action <> 'auth.login'", a.id()))
			.isZero();
	}

	// ---- P-109 비밀번호 변경(1-E4 스펙 4.3) ----

	@Test
	void CSRF_없으면_403_해시가_그대로다() throws Exception {
		Login a = login();
		String before = hash(a.id());
		assertThat(a.http().postRaw("/api/me/password", pw(PASSWORD, NEW)).statusCode()).isEqualTo(403);
		assertThat(hash(a.id())).isEqualTo(before);
	}

	/** 로그인이 재인증 창을 연다. 창이 열려 있어도 매번 현재 비밀번호를 대조한다(E4-2, D86 1.17). */
	@Test
	void 로그인_직후에도_현재_비밀번호_없이는_422() throws Exception {
		Login a = login();
		String before = hash(a.id());
		fieldError(a.http().post("/api/me/password", json.writeValueAsString(Map.of("new_password", NEW))),
				"current_password", "필수입니다");
		fieldError(change(a.http(), "", NEW), "current_password", "필수입니다");
		fieldError(change(a.http(), "a".repeat(1001), NEW), "current_password", "1000자 이하");
		fieldError(change(a.http(), WRONG, NEW), "current_password", "현재 비밀번호가 올바르지 않습니다");
		assertThat(hash(a.id())).isEqualTo(before);
	}

	@Test
	void 현재_비밀번호가_틀리면_422_이고_행도_새_비밀번호_오류도_없다() throws Exception {
		Login a = login();
		String before = hash(a.id());
		String nine = "short-9ch";
		HttpResponse<String> r = change(a.http(), WRONG, nine);
		fieldError(r, "current_password", "현재 비밀번호가 올바르지 않습니다");
		assertThat(r.body()).doesNotContain(WRONG).doesNotContain(nine);
		assertThat(one("SELECT count(*) FROM operation_logs WHERE actor_user_id = ? AND action <> 'auth.login'", a.id()))
			.isZero();
		assertThat(hash(a.id())).isEqualTo(before);
	}

	@Test
	void 새_비밀번호는_Password_규칙이고_현재와_같으면_422() throws Exception {
		Login a = login();
		String before = hash(a.id());
		fieldError(change(a.http(), PASSWORD, "short-9ch"), "new_password", "10자 이상");
		fieldError(change(a.http(), PASSWORD, "a".repeat(73)), "new_password", "72바이트 이하(한글은 약 24자)");
		fieldError(change(a.http(), PASSWORD, PASSWORD), "new_password", "현재 비밀번호와 다르게 정하세요");
		assertThat(hash(a.id())).isEqualTo(before);
	}

	/** 칸 검사는 대조 전이라 셈을 태우지 않는다(16절 N-8). 계정은 람다 안에서 만든다 — 분이 바뀌어 다시 돌면 새 버킷이다. */
	@Test
	void 칸_검사는_버킷을_쓰지_않는다() throws Exception {
		RateLimitTest.withinOneWindow(() -> {
			Login a = login();
			String noCurrent = json.writeValueAsString(Map.of("new_password", NEW));
			for (int i = 0; i < 6; i++) {
				fieldError(a.http().post("/api/me/password", noCurrent), "current_password", "필수입니다");
			}
			assertThat(change(a.http(), PASSWORD, NEW).statusCode()).isEqualTo(204);
		});
	}

	/** 재인증 API 와 같은 키 reauth:<id> 다(E4-3, D86 1.11·1.17). 재인증 API 는 admin.access 보유자만 부른다. */
	@Test
	void 재인증을_틀린_비밀번호로_5번_보낸_뒤_맞는_P109_는_429() throws Exception {
		RateLimitTest.withinOneWindow(() -> {
			Login a = login("operator");
			String before = hash(a.id());
			String wrong = json.writeValueAsString(Map.of("password", WRONG));
			for (int i = 0; i < 5; i++) {
				ReauthApiTest.reauthRequired(a.http().post("/api/admin/reauth", wrong));
			}
			RateLimitTest.problem429(change(a.http(), PASSWORD, NEW));
			assertThat(hash(a.id())).isEqualTo(before);
		});
	}

	/** E4-4, D86 1.2·1.19. 다음 요청은 @SignedIn POST 로 본다 — GET /api/me 는 익명에도 200 이다(해석 6). */
	@Test
	void 성공하면_다른_세션은_401_이_세션은_새_ID_로_이어지고_새_CSRF_토큰() throws Exception {
		String email = "me" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = f.user(email);
		TestHttp a = f.loginAs(email);
		TestHttp b = f.loginAs(email);
		a.get("/api/health");
		String session = a.cookie("SESSION");
		String xsrf = a.xsrf();
		HttpResponse<String> r = change(a, PASSWORD, NEW);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
		assertThat(r.headers().allValues("Set-Cookie"))
			.anyMatch(v -> v.startsWith("XSRF-TOKEN=") && !v.startsWith("XSRF-TOKEN=;"));
		assertThat(a.cookie("SESSION")).isNotNull().isNotEqualTo(session);
		assertThat(a.xsrf()).isNotNull().isNotEqualTo(xsrf);
		// 이 세션은 새 ID·새 CSRF 토큰으로 이어진다
		assertThat(a.post("/api/me/display-name", body("새 이름")).statusCode()).isEqualTo(204);
		// 같은 계정의 다른 세션은 끊겼다
		assertThat(b.post("/api/me/display-name", body("다른 이름")).statusCode()).isEqualTo(401);
		// 옛 ID 는 살아 있지 않다(세션 고정)
		TestHttp old = f.http();
		old.plant("SESSION", session);
		assertThat(old.post("/api/me/display-name", body("옛 이름")).statusCode()).isEqualTo(401);
		assertThat(name(id)).isEqualTo("새 이름");
		assertThat(f.http().post("/api/auth/login", loginBody(email, NEW)).statusCode()).isEqualTo(204);
		assertThat(f.http().post("/api/auth/login", loginBody(email, PASSWORD)).statusCode()).isEqualTo(401);
	}

	@Test
	void P109_성공은_auth_password_change_한_행_요약_비움() throws Exception {
		Login a = login();
		assertThat(change(a.http(), PASSWORD, NEW).statusCode()).isEqualTo(204);
		assertThat(one("SELECT count(*) FROM operation_logs WHERE actor_user_id = ? AND action = 'auth.password_change' "
				+ "AND target_type = 'user' AND target_id = ? AND summary = ''", a.id(), a.id().toString())).isOne();
		assertThat(one("SELECT count(*) FROM operation_logs WHERE actor_user_id = ? AND action <> 'auth.login'", a.id()))
			.isOne();
	}

	/** 요청 레코드는 고정이다(D86 2.5). */
	@Test
	void 본문의_id_email_역할은_읽지_않는다() throws Exception {
		Login a = login();
		String otherEmail = "me" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID other = f.user(otherEmail);
		Map<String, Object> b = Map.of("current_password", PASSWORD, "new_password", NEW, "id", other.toString(), "email",
				otherEmail, "roles", List.of("admin"), "is_active", false, "sessions_valid_from", "2000-01-01T00:00:00Z");
		assertThat(a.http().post("/api/me/password", json.writeValueAsString(b)).statusCode()).isEqualTo(204);
		assertThat(f.http().post("/api/auth/login", loginBody(otherEmail, PASSWORD)).statusCode()).isEqualTo(204);
		assertThat(one("SELECT count(*) FROM user_roles WHERE user_id = ?", a.id())).isZero();
		assertThat(one("SELECT count(*) FROM users WHERE id = ? AND is_active", a.id())).isOne();
	}

	/** 처리 함수를 대조 때의 authAt 으로 직접 부른다(E4-5, D86 1.19, 해석 3). 그 사이 기준 시각이 올랐다. */
	@Test
	void 대조_뒤_쓰기_전에_기준_시각이_오르면_쓰기는_빈_값이고_해시가_그대로다() throws Exception {
		Login a = login();
		Instant authAt;
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT sessions_valid_from FROM users WHERE id = ?")) {
			s.setObject(1, a.id());
			try (ResultSet r = s.executeQuery()) {
				r.next();
				authAt = r.getObject(1, OffsetDateTime.class).toInstant();
			}
		}
		String before = hash(a.id());
		f.sql("UPDATE users SET sessions_valid_from = sessions_valid_from + interval '1 second' WHERE id = ?", a.id());
		assertThat(f.ctx.getBean(PasswordChange.class).write(a.id(), "$2a$10$" + "x".repeat(53), authAt)).isEmpty();
		assertThat(hash(a.id())).isEqualTo(before);
	}

	/** 대조를 지난 요청이 쓰기 직전에 멈춘 사이 기준 시각이 오른다(E4-5, 해석 3). LastAdminTest 의 활성화 경쟁 꼴이다. */
	@Test
	@Timeout(90)
	void 대조_뒤_쓰기_전에_기준_시각이_오르면_응답은_401_이고_해시가_그대로다() throws Exception {
		Login a = login();
		String before = hash(a.id());
		CompletableFuture<HttpResponse<String>> sent;
		try (Connection c = f.db()) {
			c.setAutoCommit(false);
			try {
				try (Statement s = c.createStatement()) {
					s.execute("SET lock_timeout = '5s'");
					s.execute("SET statement_timeout = '30s'");
					s.execute("LOCK TABLE users IN SHARE MODE");
				}
				sent = a.http().postAsync("/api/me/password", pw(PASSWORD, NEW), Duration.ofSeconds(30));
				f.awaitLockWaiters(1);
				try (PreparedStatement g = c.prepareStatement(
						"UPDATE users SET sessions_valid_from = sessions_valid_from + interval '1 second' WHERE id = ?")) {
					g.setObject(1, a.id());
					g.executeUpdate();
				}
				c.commit();
			}
			finally {
				c.rollback();
			}
		}
		HttpResponse<String> r = sent.get(30, TimeUnit.SECONDS);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(401);
		assertThat(json.readTree(r.body()).get("detail").asString()).isEqualTo("로그인이 필요합니다");
		assertThat(hash(a.id())).isEqualTo(before);
		assertThat(one("SELECT count(*) FROM operation_logs WHERE actor_user_id = ? AND action = 'auth.password_change'",
				a.id())).isZero();
	}

	/** I-7(1-E 스펙 6.2.4 P-109 행): 바꾸기 전에 받은 재설정 링크가 바꾼 비밀번호를 덮지 못한다. */
	@Test
	void P109_성공_뒤_그_전에_받은_재설정_링크는_무효() throws Exception {
		Login a = login();
		PasswordReset reset = f.ctx.getBean(PasswordReset.class);
		String token = reset.issue(a.id());
		assertThat(change(a.http(), PASSWORD, NEW).statusCode()).isEqualTo(204);
		assertThat(one("SELECT count(*) FROM password_reset_tokens WHERE user_id = ?", a.id())).isZero();
		assertThat(reset.check(token)).isEmpty();
	}

	/** 쓰기가 0행이면 지우지 않는다 — 대조 뒤 강제 재설정이 끼었다는 뜻이라 그 링크가 주인의 돌아올 길이다(4.3 7번). */
	@Test
	void P109_쓰기가_0행이면_재설정_토큰은_남는다() throws Exception {
		Login a = login();
		Instant authAt;
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT sessions_valid_from FROM users WHERE id = ?")) {
			s.setObject(1, a.id());
			try (ResultSet r = s.executeQuery()) {
				r.next();
				authAt = r.getObject(1, OffsetDateTime.class).toInstant();
			}
		}
		PasswordReset reset = f.ctx.getBean(PasswordReset.class);
		String token = reset.issue(a.id());
		f.sql("UPDATE users SET sessions_valid_from = sessions_valid_from + interval '1 second' WHERE id = ?", a.id());
		assertThat(f.ctx.getBean(PasswordChange.class).write(a.id(), "$2a$10$" + "x".repeat(53), authAt)).isEmpty();
		assertThat(one("SELECT count(*) FROM password_reset_tokens WHERE user_id = ?", a.id())).isOne();
		assertThat(reset.check(token)).contains(a.id());
	}

	/** 재인증 시각은 새로 찍지 않고, 세션 ID 를 바꿔도 남는다(4.3 11번). */
	@Test
	void 성공해도_재인증_창은_열려_있던_대로다() throws Exception {
		Login open = login("admin");
		UUID first = f.user("me" + SEQ.incrementAndGet() + "@ondolith.test");
		assertThat(change(open.http(), PASSWORD, NEW).statusCode()).isEqualTo(204);
		assertThat(open.http().post("/api/admin/users/" + first + "/deactivate", "").statusCode()).isEqualTo(204);

		Login closed = login("admin");
		UUID second = f.user("me" + SEQ.incrementAndGet() + "@ondolith.test");
		f.reauthAt(closed.http(), null);
		assertThat(change(closed.http(), PASSWORD, NEW).statusCode()).isEqualTo(204);
		ReauthApiTest.reauthRequired(closed.http().post("/api/admin/users/" + second + "/deactivate", ""));
	}

	@Test
	void 요청_레코드의_toString_은_비밀번호를_가린다() {
		assertThat(new MeController.PasswordInput(PASSWORD, NEW).toString()).isEqualTo("PasswordInput[]");
	}

	@Test
	void 비밀번호가_앱_로그와_응답에_없다(CapturedOutput out) throws Exception {
		String email = "me" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = f.user(email);
		TestHttp http = f.loginAs(email);
		HttpResponse<String> wrong = change(http, WRONG, NEW);
		fieldError(wrong, "current_password", "현재 비밀번호가 올바르지 않습니다");
		HttpResponse<String> ok = change(http, PASSWORD, NEW);
		assertThat(ok.statusCode()).isEqualTo(204);
		assertThat(out.getAll()).contains("비밀번호 변경 실패: 사용자 " + id).doesNotContain(WRONG).doesNotContain(PASSWORD)
			.doesNotContain(NEW).doesNotContain(email);
		for (HttpResponse<String> r : List.of(wrong, ok)) {
			assertThat(r.body()).doesNotContain(WRONG).doesNotContain(PASSWORD).doesNotContain(NEW);
		}
	}
}
