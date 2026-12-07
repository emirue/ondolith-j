package dev.ondolithj.admin;

import static dev.ondolithj.auth.AuthFixture.PASSWORD;
import static dev.ondolithj.auth.AuthFixture.loginBody;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.account.PasswordReset;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.mail.FakeSmtp;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-402 비밀번호 재설정 강제(1-E 스펙 6.8·6.2.4, 1-E2 계획 해석 4). 받는 주소는 시험마다 고유하고 「안 왔다」는 장벽 뒤 RCPT 로 본다.
 * resetter 는 user.reset_password 를 가진 비-superuser 역할이다.
 */
class ResetPasswordApiTest {

	static final String SELF = "자기 계정은 여기서 재설정할 수 없습니다. 「내 정보」의 「비밀번호 변경」을 쓰세요.";

	static final String NO_MAIL = "메일 설정이 없어 비밀번호를 재설정할 수 없습니다. 주인이 돌아올 길이 메일뿐이라 막았습니다. "
			+ "관리자 메뉴 「메일 설정」에서 먼저 설정하세요.";

	static final String BAD_ADDRESS = "이 계정의 이메일 주소로는 메일을 보낼 수 없어 재설정할 수 없습니다";

	static final String DENIED = "권한이 없습니다";

	static final String NEW_PASSWORD = "reset-pass-7c1d-not-real";

	static final Duration WAIT = Duration.ofSeconds(10);

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper JSON = JsonMapper.builder().build();

	static AuthFixture f;

	static FakeSmtp smtp;

	static PasswordReset reset;

	record Login(UUID id, TestHttp http) {
	}

	interface Change {

		void apply(Connection c) throws SQLException;
	}

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().start(false, "--ondolithj.mail.retry-delays=50ms,50ms");
		smtp = FakeSmtp.start(new FakeSmtp.Script());
		f.mail(smtp.port());
		reset = f.ctx.getBean(PasswordReset.class);
		f.sql("INSERT INTO roles (key, name) VALUES ('resetter', '시험')");
		f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
				+ "WHERE r.key = 'resetter' AND p.key IN ('admin.access', 'user.view', 'user.update', 'user.reset_password')");
		// 상세는 읽지만 강제 재설정 권한은 없는 역할 — operator 는 user.update 가 없어 상세가 403 이다
		f.sql("INSERT INTO roles (key, name) VALUES ('updater', '시험')");
		f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
				+ "WHERE r.key = 'updater' AND p.key IN ('admin.access', 'user.view', 'user.update')");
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

	static String email() {
		return "forced" + SEQ.incrementAndGet() + "@ondolith.test";
	}

	static Login login(String... roles) throws Exception {
		String email = email();
		UUID id = f.user(email, roles);
		return new Login(id, f.loginAs(email));
	}

	static String path(UUID id) {
		return "/api/admin/users/" + id + "/reset-password";
	}

	static HttpResponse<String> force(TestHttp http, UUID id) throws Exception {
		return http.post(path(id), "");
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

	static long one(String sql, Object... params) throws SQLException {
		return Long.parseLong(text(sql, params));
	}

	/** 해시와 기준 시각 — 강제 재설정이 바꾸는 둘. */
	static String credentials(UUID id) throws SQLException {
		return text("SELECT password_hash || '|' || sessions_valid_from::text FROM users WHERE id = ?", id);
	}

	static long tokens(UUID id) throws SQLException {
		return one("SELECT count(*) FROM password_reset_tokens WHERE user_id = ?", id);
	}

	static long rows(String where, Object... params) throws SQLException {
		return one("SELECT count(*) FROM operation_logs WHERE " + where, params);
	}

	static boolean rcpt(String to) {
		return smtp.commands().stream()
			.anyMatch(c -> c.toUpperCase(Locale.ROOT).startsWith("RCPT") && c.contains("<" + to + ">"));
	}

	static void problem(HttpResponse<String> r, int status, String detail) {
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(status);
		assertThat(JSON.readTree(r.body()).get("detail").asString()).isEqualTo(detail);
	}

	/**
	 * 시험 연결이 users 표를 SHARE 로 잡고, 요청이 처리기의 읽기(R6·주소)를 지나 쓰기 문장에서 멈춘 것을 본 뒤 같은 트랜잭션에서 바꾸고
	 * 커밋한다(LastAdminTest 의 활성화 경쟁 꼴).
	 */
	static HttpResponse<String> afterCheck(TestHttp http, UUID x, Change change) throws Exception {
		CompletableFuture<HttpResponse<String>> sent;
		try (Connection c = f.db()) {
			c.setAutoCommit(false);
			try {
				try (Statement s = c.createStatement()) {
					s.execute("SET lock_timeout = '5s'");
					s.execute("SET statement_timeout = '30s'");
					s.execute("LOCK TABLE users IN SHARE MODE");
				}
				sent = http.postAsync(path(x), "", Duration.ofSeconds(30));
				f.awaitLockWaiters(1);
				change.apply(c);
				c.commit();
			}
			finally {
				c.rollback();
			}
		}
		return sent.get(30, TimeUnit.SECONDS);
	}

	@Test
	void 활성_대상은_204_해시가_비고_세션이_끊기고_재설정_메일이_간다_요약_mail_queued() throws Exception {
		Login admin = login("admin");
		String to = email();
		UUID x = f.user(to);
		TestHttp owner = f.loginAs(to);
		HttpResponse<String> r = force(admin.http(), x);
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(204);
		assertThat(text("SELECT password_hash FROM users WHERE id = ?", x)).isEmpty();
		assertThat(owner.post("/api/me/display-name", JSON.writeValueAsString(Map.of("display_name", "새 이름"))).statusCode())
			.isEqualTo(401);
		assertThat(f.http().post("/api/auth/login", loginBody(to, PASSWORD)).statusCode()).isEqualTo(401);
		assertThat(rows("action = 'user.reset_password' AND target_id = ? AND actor_user_id = ? AND summary = 'mail_queued'",
				x.toString(), admin.id())).isEqualTo(1);

		f.drainMail();
		FakeSmtp.Received got = smtp.await(to, WAIT);
		assertThat(got.rcpts()).containsExactly(to);
		assertThat(got.message().getSubject()).endsWith("비밀번호를 다시 정하세요");
		String link = got.firstLink();
		assertThat(link).matches("^http://site\\.ondolith\\.test/password/new#[A-Za-z0-9_-]{43}$");

		TestHttp back = f.http();
		assertThat(back.post("/api/account/password/token",
				JSON.writeValueAsString(Map.of("token", link.substring(link.indexOf('#') + 1)))).statusCode()).isEqualTo(204);
		assertThat(back.post("/api/account/password/complete", JSON.writeValueAsString(Map.of("password", NEW_PASSWORD)))
			.statusCode()).isEqualTo(204);
		assertThat(f.http().post("/api/auth/login", loginBody(to, NEW_PASSWORD)).statusCode()).isEqualTo(204);
	}

	@Test
	void 비활성_대상은_204_이고_큐가_비어_있다_재활성화_뒤_옛_링크는_무효() throws Exception {
		Login admin = login("admin");
		String to = email();
		UUID x = f.user(to);
		String old = reset.issue(x);
		// Task 13 의 비활성화 토큰 지우기와 구별하려고 SQL 로 내린다
		f.sql("UPDATE users SET is_active = false WHERE id = ?", x);
		HttpResponse<String> r = force(admin.http(), x);
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(204);
		assertThat(text("SELECT password_hash FROM users WHERE id = ?", x)).isEmpty();
		assertThat(tokens(x)).isZero();
		assertThat(rows("action = 'user.reset_password' AND target_id = ? AND summary = 'inactive_no_mail'", x.toString()))
			.isEqualTo(1);
		f.drainMail();
		assertThat(rcpt(to)).isFalse();

		f.sql("UPDATE users SET is_active = true WHERE id = ?", x);
		HttpResponse<String> t = f.http().post("/api/account/password/token", JSON.writeValueAsString(Map.of("token", old)));
		assertThat(t.statusCode()).isEqualTo(400);
	}

	@Test
	void 강제_재설정_비superuser_가_superuser_보유자를_하면_403_r6_해시_기준_시각_그대로() throws Exception {
		Login resetter = login("resetter");
		UUID x = f.user(email(), "admin");
		String before = credentials(x);
		problem(force(resetter.http(), x), 403, DENIED);
		assertThat(credentials(x)).isEqualTo(before);
		assertThat(rows("actor_user_id = ? AND action = 'user.denied' AND target_id = ? AND summary = 'user.reset_password r6'",
				resetter.id(), x.toString())).isEqualTo(1);
		assertThat(rows("actor_user_id = ? AND action = 'user.reset_password'", resetter.id())).isZero();
	}

	@Test
	void 강제_재설정_쓰기는_보유자가_된_대상에_0행이고_해시가_그대로() throws Exception {
		UUID x = f.user(email());
		String token = reset.issue(x);
		f.sql("INSERT INTO user_roles (user_id, role_id) SELECT ?, id FROM roles WHERE key = 'admin'", x);
		String before = credentials(x);
		assertThat(reset.force(x, false)).isEmpty();
		assertThat(credentials(x)).isEqualTo(before);
		assertThat(tokens(x)).isEqualTo(1);
		assertThat(reset.check(token)).contains(x);
	}

	@Test
	@Timeout(90)
	void 처리기의_R6_판정_뒤_쓰기_전에_admin_을_받으면_403_r6_이고_user_denied_행() throws Exception {
		Login resetter = login("resetter");
		UUID x = f.user(email());
		String before = credentials(x);
		HttpResponse<String> r = afterCheck(resetter.http(), x, c -> {
			try (PreparedStatement g = c.prepareStatement(
					"INSERT INTO user_roles (user_id, role_id) SELECT ?, id FROM roles WHERE key = 'admin'")) {
				g.setObject(1, x);
				g.executeUpdate();
			}
		});
		problem(r, 403, DENIED);
		assertThat(credentials(x)).isEqualTo(before);
		assertThat(rows("actor_user_id = ? AND action = 'user.denied' AND target_id = ? AND summary = 'user.reset_password r6'",
				resetter.id(), x.toString())).isEqualTo(1);
		assertThat(rows("actor_user_id = ? AND action = 'user.reset_password'", resetter.id())).isZero();
	}

	@Test
	@Timeout(90)
	void 처리기_판정_뒤_대상이_지워지면_404_이고_행이_없다() throws Exception {
		Login resetter = login("resetter");
		// 역할·토큰·로그가 없는 새 계정 — 지우기가 외래 키에 걸리지 않는다
		UUID x = f.user(email());
		HttpResponse<String> r = afterCheck(resetter.http(), x, c -> {
			try (PreparedStatement d = c.prepareStatement("DELETE FROM users WHERE id = ?")) {
				d.setObject(1, x);
				d.executeUpdate();
			}
		});
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(404);
		assertThat(rows("actor_user_id = ? AND action <> 'auth.login'", resetter.id())).isZero();
	}

	@Test
	void 봉투에_실을_수_없는_주소의_계정은_409_이고_DB_그대로() throws Exception {
		Login admin = login("admin");
		String onAddress = "a b" + SEQ.incrementAndGet() + "@ondolith.test";
		String offAddress = "a b" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID on = f.user(onAddress);
		UUID off = f.user(offAddress);
		f.sql("UPDATE users SET is_active = false WHERE id = ?", off);
		reset.issue(on);
		reset.issue(off);
		for (UUID x : List.of(on, off)) {
			String before = credentials(x);
			problem(force(admin.http(), x), 409, BAD_ADDRESS);
			assertThat(credentials(x)).isEqualTo(before);
			assertThat(tokens(x)).isEqualTo(1);
			assertThat(rows("target_id = ?", x.toString())).isZero();
		}
		f.drainMail();
		assertThat(rcpt(onAddress)).isFalse();
		assertThat(rcpt(offAddress)).isFalse();
	}

	@Test
	void 자기_계정이면_403_self_DB_그대로() throws Exception {
		Login admin = login("admin");
		String before = credentials(admin.id());
		problem(force(admin.http(), admin.id()), 403, SELF);
		assertThat(credentials(admin.id())).isEqualTo(before);
		assertThat(rows("actor_user_id = ? AND action = 'user.denied' AND target_id = ? AND summary = 'user.reset_password self'",
				admin.id(), admin.id().toString())).isEqualTo(1);
	}

	@Test
	void 재인증_창이_닫히면_404_self_R6_보다_재인증_403_이_먼저() throws Exception {
		Login resetter = login("resetter");
		UUID holder = f.user(email(), "admin");
		f.reauthAt(resetter.http(), null);
		for (UUID id : List.of(UUID.randomUUID(), resetter.id(), holder)) {
			HttpResponse<String> r = force(resetter.http(), id);
			assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(403);
			JsonNode body = JSON.readTree(r.body());
			assertThat(body.get("type").asString()).isEqualTo("urn:ondolithj:problem:reauth-required");
		}
		assertThat(rows("actor_user_id = ? AND action <> 'auth.login'", resetter.id())).isZero();
	}

	@Test
	void 메일_설정이_없으면_409_이고_DB_그대로_비활성_대상도() throws Exception {
		Login admin = login("admin");
		UUID on = f.user(email());
		UUID off = f.user(email());
		f.sql("UPDATE users SET is_active = false WHERE id = ?", off);
		reset.issue(on);
		reset.issue(off);
		try {
			f.sql("DELETE FROM settings WHERE key LIKE 'mail.%'");
			for (UUID x : List.of(on, off)) {
				String before = credentials(x);
				problem(force(admin.http(), x), 409, NO_MAIL);
				assertThat(credentials(x)).isEqualTo(before);
				assertThat(tokens(x)).isEqualTo(1);
				assertThat(rows("target_id = ?", x.toString())).isZero();
			}
		}
		finally {
			f.mail(smtp.port());
		}
	}

	@Test
	void 토큰_넣기를_실패시키면_해시가_비워지지_않는다() throws Exception {
		Login admin = login("admin");
		String to = email();
		UUID x = f.user(to);
		String before = credentials(x);
		f.sql("CREATE FUNCTION forced_reject() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'forced rejected'; END $$");
		f.sql("CREATE TRIGGER forced_reject BEFORE INSERT ON password_reset_tokens FOR EACH ROW EXECUTE FUNCTION forced_reject()");
		try {
			assertThat(force(admin.http(), x).statusCode()).isEqualTo(500);
		}
		finally {
			f.sql("DROP TRIGGER forced_reject ON password_reset_tokens");
			f.sql("DROP FUNCTION forced_reject()");
		}
		assertThat(credentials(x)).isEqualTo(before);
		f.drainMail();
		assertThat(rcpt(to)).isFalse();
	}

	/** A-402 상세의 참·거짓 칸(1-E 스펙 6.8 끝 두 항목). 칸이 없으면 이름과 본문으로 실패한다. */
	static boolean flag(TestHttp http, UUID id, String name) throws Exception {
		HttpResponse<String> r = http.get("/api/admin/users/" + id);
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(200);
		JsonNode v = JSON.readTree(r.body()).path(name);
		assertThat(v.isBoolean()).as("%s %s", name, r.body()).isTrue();
		return v.asBoolean();
	}

	@Test
	void 상세의_password_set_은_생성_직후_거짓_P105_뒤_참_강제_재설정_뒤_거짓() throws Exception {
		Login admin = login("admin");
		String to = email();
		HttpResponse<String> c = admin.http().post("/api/admin/users",
				JSON.writeValueAsString(Map.of("email", to, "display_name", "새 사용자")));
		assertThat(c.statusCode()).as("%s", c.body()).isEqualTo(201);
		UUID x = UUID.fromString(JSON.readTree(c.body()).get("id").asString());
		assertThat(flag(admin.http(), x, "password_set")).isFalse();

		f.drainMail();
		String link = smtp.await(to, WAIT).firstLink();
		TestHttp owner = f.http();
		assertThat(owner.post("/api/account/password/token",
				JSON.writeValueAsString(Map.of("token", link.substring(link.indexOf('#') + 1)))).statusCode()).isEqualTo(204);
		assertThat(owner.post("/api/account/password/complete", JSON.writeValueAsString(Map.of("password", NEW_PASSWORD)))
			.statusCode()).isEqualTo(204);
		assertThat(flag(admin.http(), x, "password_set")).isTrue();

		assertThat(force(admin.http(), x).statusCode()).isEqualTo(204);
		assertThat(flag(admin.http(), x, "password_set")).isFalse();
	}

	/** 상세의 「할 수 있음」과 같은 요청자·대상의 POST 가 짝이다 — 참이면 204, 거짓이면 403(1-C1 M-12 선례). */
	static void same(Login who, UUID target, boolean can) throws Exception {
		assertThat(flag(who.http(), target, "can_reset_password")).as("%s", target).isEqualTo(can);
		HttpResponse<String> r = force(who.http(), target);
		assertThat(r.statusCode()).as("%s %s", target, r.body()).isEqualTo(can ? 204 : 403);
	}

	@Test
	void 상세의_can_reset_password_는_처리기_거절과_같다() throws Exception {
		Login admin = login("admin");
		same(admin, f.user(email()), true);
		same(admin, admin.id(), false);

		same(login("updater"), f.user(email()), false);

		Login resetter = login("resetter");
		same(resetter, f.user(email()), true);
		same(resetter, f.user(email(), "admin"), false);
	}

	@Test
	void 운영자는_403_이고_행이_없다() throws Exception {
		Login op = login("operator");
		UUID x = f.user(email());
		String before = credentials(x);
		assertThat(force(op.http(), x).statusCode()).isEqualTo(403);
		assertThat(credentials(x)).isEqualTo(before);
		assertThat(rows("actor_user_id = ? AND action <> 'auth.login'", op.id())).isZero();
	}
}
