package dev.ondolithj.shared;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.auth.AuthFixture;
import fixture.turnstile.FakeTurnstile;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 6-G Turnstile 판정(FR-216, 원문 60-security 「공개 폼 스팸 방지」·19-screen-io P-103). 가입(인증 끔 갈래 — 메일 없이 저장까지 간다)으로 본다.
 * siteverify 는 127.0.0.1 의 가짜(FakeTurnstile)다. 키는 누가 봐도 가짜다.
 */
class TurnstileTest {

	static final String SITE_KEY = "0x-fake-site-key";

	static final String SECRET = "fake-turnstile-secret-31c";

	static final String REJECTED = "자동 입력 방지 확인을 통과하지 못했습니다. 다시 시도하세요.";

	static final String UNAVAILABLE = "지금 확인할 수 없습니다. 잠시 뒤 다시 시도하세요.";

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper JSON = JsonMapper.builder().build();

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().start(false, "--ondolithj.rate-limit.signup-ip-per-hour=100000",
				"--ondolithj.turnstile.read-timeout=1s");
		f.sql("INSERT INTO settings (key, value) VALUES ('auth.email_verification_required', 'false')");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@AfterEach
	void clean() throws SQLException {
		f.sql("DELETE FROM settings WHERE key LIKE 'turnstile.%'");
		FakeTurnstile.REQUESTS.clear();
		FakeTurnstile.down = false;
	}

	static void on() throws SQLException {
		f.sql("INSERT INTO settings (key, value) VALUES ('turnstile.site_key', ?), ('turnstile.secret_key', ?)", SITE_KEY,
				f.ctx.getBean(Seal.class).seal("turnstile.secret_key", SECRET));
	}

	static String email() {
		return "turnstile" + SEQ.incrementAndGet() + "@ondolith.test";
	}

	/** 가입 본문. extra 는 이름·값 짝이다(토큰·숨은 칸). */
	static HttpResponse<String> signup(String email, Object... extra) throws Exception {
		Map<String, Object> m = new HashMap<>();
		m.put("email", email);
		m.put("display_name", "튼튼");
		m.put("password", "turnstile-pass-8d1e");
		for (int i = 0; i < extra.length; i += 2) {
			m.put((String) extra[i], extra[i + 1]);
		}
		return f.http().post("/api/account/signup", JSON.writeValueAsString(m));
	}

	static boolean exists(String email) throws SQLException {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement("SELECT count(*) FROM users WHERE email = ?")) {
			s.setString(1, email);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getLong(1) == 1;
			}
		}
	}

	static String detail(HttpResponse<String> r) {
		JsonNode body = JSON.readTree(r.body());
		assertThat(body.get("errors")).as("errors 없음").isNull();
		return body.get("detail").asString();
	}

	@Test
	void 키가_둘_다_없으면_꺼져_있고_바깥_호출이_없다() throws Exception {
		String e = email();
		assertThat(signup(e).statusCode()).isEqualTo(204);
		assertThat(exists(e)).isTrue();
		// 사이트 키만·비밀 키만은 꺼짐이다 — 위젯과 서버가 같은 판정을 본다(원문 60-security)
		f.sql("INSERT INTO settings (key, value) VALUES ('turnstile.site_key', ?)", SITE_KEY);
		e = email();
		assertThat(signup(e).statusCode()).isEqualTo(204);
		assertThat(exists(e)).isTrue();
		f.sql("DELETE FROM settings WHERE key LIKE 'turnstile.%'");
		f.sql("INSERT INTO settings (key, value) VALUES ('turnstile.secret_key', ?)", f.ctx.getBean(Seal.class).seal("turnstile.secret_key", SECRET));
		e = email();
		assertThat(signup(e).statusCode()).isEqualTo(204);
		assertThat(exists(e)).isTrue();
		assertThat(FakeTurnstile.REQUESTS).isEmpty();
	}

	@Test
	void 켜져_있으면_토큰이_없거나_비거나_2048자를_넘으면_묻지_않고_422() throws Exception {
		on();
		String e = email();
		for (HttpResponse<String> r : List.of(signup(e), signup(e, "cf-turnstile-response", ""),
				signup(e, "cf-turnstile-response", "pass" + "x".repeat(2045)))) {
			assertThat(r.statusCode()).isEqualTo(422);
			assertThat(detail(r)).isEqualTo(REJECTED);
		}
		assertThat(exists(e)).isFalse();
		assertThat(FakeTurnstile.REQUESTS).isEmpty();
	}

	@Test
	void 통과한_토큰이면_가입되고_비밀_키와_토큰을_보낸다() throws Exception {
		on();
		String e = email();
		String token = "pass" + "x".repeat(2044);
		assertThat(signup(e, "cf-turnstile-response", token).statusCode()).isEqualTo(204);
		assertThat(exists(e)).isTrue();
		assertThat(FakeTurnstile.REQUESTS).hasSize(1);
		assertThat(FakeTurnstile.REQUESTS.get(0)).containsEntry("secret", SECRET).containsEntry("response", token);
	}

	@Test
	void 거부된_토큰은_422_이고_저장하지_않는다() throws Exception {
		on();
		for (String token : List.of("reject", "dup")) {
			String e = email();
			HttpResponse<String> r = signup(e, "cf-turnstile-response", token);
			assertThat(r.statusCode()).as(token).isEqualTo(422);
			assertThat(detail(r)).isEqualTo(REJECTED);
			assertThat(exists(e)).as(token).isFalse();
		}
	}

	@Test
	void 확인할_수_없으면_502_이고_저장하지_않는다() throws Exception {
		on();
		for (String token : List.of("badsecret", "newcode", "http500", "junk", "slow")) {
			String e = email();
			HttpResponse<String> r = signup(e, "cf-turnstile-response", token);
			assertThat(r.statusCode()).as(token).isEqualTo(502);
			assertThat(detail(r)).isEqualTo(UNAVAILABLE);
			assertThat(exists(e)).as(token).isFalse();
		}
		FakeTurnstile.down = true;
		String e = email();
		HttpResponse<String> r = signup(e, "cf-turnstile-response", "pass-down");
		assertThat(r.statusCode()).isEqualTo(502);
		assertThat(exists(e)).isFalse();
	}

	@Test
	void 저장된_비밀_키를_열_수_없으면_묻지_않고_502() throws Exception {
		f.sql("INSERT INTO settings (key, value) VALUES ('turnstile.site_key', ?), ('turnstile.secret_key', 'v1:broken')", SITE_KEY);
		String e = email();
		HttpResponse<String> r = signup(e, "cf-turnstile-response", "pass-1");
		assertThat(r.statusCode()).isEqualTo(502);
		assertThat(detail(r)).isEqualTo(UNAVAILABLE);
		assertThat(exists(e)).isFalse();
		assertThat(FakeTurnstile.REQUESTS).isEmpty();
	}

	@Test
	void 숨은_칸이_채워지면_묻지_않고_정상과_같은_204() throws Exception {
		on();
		String e = email();
		assertThat(signup(e, "website-url", "http://spam.example/").statusCode()).isEqualTo(204);
		assertThat(exists(e)).isFalse();
		assertThat(FakeTurnstile.REQUESTS).isEmpty();
	}

	@Test
	void 칸_검사가_먼저다() throws Exception {
		on();
		HttpResponse<String> r = signup("not-an-email", "cf-turnstile-response", "pass-2");
		assertThat(r.statusCode()).isEqualTo(422);
		assertThat(JSON.readTree(r.body()).at("/errors/email").isString()).isTrue();
		assertThat(FakeTurnstile.REQUESTS).isEmpty();
	}
}
