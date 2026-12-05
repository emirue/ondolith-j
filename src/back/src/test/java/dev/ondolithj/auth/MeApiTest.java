package dev.ondolithj.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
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

/** 본인 전용 API(1-E4 스펙 4절). P-108 은 로그인만 요구한다 — 역할이 없어도 된다. */
class MeApiTest {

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
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement("SELECT display_name FROM users WHERE id = ?")) {
			s.setObject(1, id);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getString(1);
			}
		}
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
		for (String b : new String[] { body("새 이름"), "{}" }) {
			HttpResponse<String> r = f.http().post("/api/me/display-name", b);
			assertThat(r.statusCode()).as(r.body()).isEqualTo(401);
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
}
