package dev.ondolithj.account;

import static dev.ondolithj.auth.AuthFixture.PASSWORD;
import static dev.ondolithj.auth.AuthFixture.loginBody;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import dev.ondolithj.commerce.payment.RefundFixture;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * P-110 탈퇴(3-J 스펙 PJ-1, P3J-4). 비활성화만 한다. 재인증 버킷은 기본 한도(5/분)라 계정은 시험마다 새로 만든다. 주문은 SQL 행으로만
 * 만든다(돈을 쓰지 않는다).
 */
class WithdrawApiTest {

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

	static String email() {
		return "wd" + SEQ.incrementAndGet() + "@ondolith.test";
	}

	static Login login(String... roles) throws Exception {
		String email = email();
		UUID id = f.user(email, roles);
		return new Login(id, f.loginAs(email));
	}

	static String body(String password) {
		return json.writeValueAsString(Map.of("password", password));
	}

	static HttpResponse<String> withdraw(TestHttp http, String password) throws Exception {
		return http.post("/api/me/withdraw", body(password));
	}

	/** 다음 요청이 살아 있는 세션인지 본다(@SignedIn POST — GET /api/me 는 익명에도 200). */
	static int next(TestHttp http) throws Exception {
		return http.post("/api/me/display-name", json.writeValueAsString(Map.of("display_name", "새 이름"))).statusCode();
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	static String active(UUID id) throws SQLException {
		return one("SELECT is_active::text FROM users WHERE id = ?", id);
	}

	static String total() throws SQLException {
		return one("SELECT count(*) FROM operation_logs");
	}

	/** 422 이고 errors 가 password 하나, 문구가 같다. */
	static void passwordError(HttpResponse<String> r, String message) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
		JsonNode errors = json.readTree(r.body()).get("errors");
		assertThat(errors.propertyNames()).as(r.body()).containsExactly("password");
		assertThat(errors.get("password").asString()).isEqualTo(message);
	}

	/** 창이 열려 있어도 매번 대조한다(원문 15:379·530, 19:531). */
	@Test
	void P3J_4_재인증_창이_열려_있어도_비밀번호를_받고_빈_값_1001자_틀린_값은_422() throws Exception {
		Login a = login();
		f.reauthAt(a.http(), Instant.now());
		passwordError(a.http().post("/api/me/withdraw", "{}"), "필수입니다");
		passwordError(withdraw(a.http(), ""), "필수입니다");
		passwordError(withdraw(a.http(), "a".repeat(1001)), "1000자 이하");
		HttpResponse<String> wrong = withdraw(a.http(), WRONG);
		passwordError(wrong, "비밀번호가 올바르지 않습니다");
		assertThat(wrong.body()).doesNotContain(WRONG);
		assertThat(active(a.id())).isEqualTo("true");
	}

	/** 관리자 재인증·P-109 와 같은 키 reauth:<id> 다(원문 86:54). 재인증 API 는 admin.access 보유자만 부른다. */
	@Test
	void P3J_4_재인증을_다섯_번_틀린_뒤_맞는_탈퇴는_429() throws Exception {
		SignupLimitTest.withinOneWindow(() -> {
			Login a = login("operator");
			String wrong = json.writeValueAsString(Map.of("password", WRONG));
			for (int i = 0; i < 5; i++) {
				HttpResponse<String> r = a.http().post("/api/admin/reauth", wrong);
				assertThat(r.statusCode()).as(r.body()).isEqualTo(403);
				assertThat(json.readTree(r.body()).get("detail").asString()).isEqualTo("비밀번호를 다시 입력하세요");
			}
			HttpResponse<String> r = withdraw(a.http(), PASSWORD);
			assertThat(r.statusCode()).as(r.body()).isEqualTo(429);
			assertThat(r.headers().firstValue("Retry-After"))
				.hasValueSatisfying(v -> assertThat(Integer.parseInt(v)).isBetween(1, 60));
			assertThat(r.headers().firstValue("Content-Type")).hasValueSatisfying(v -> assertThat(v).contains("problem+json"));
			assertThat(active(a.id())).isEqualTo("true");
		});
	}

	@Test
	void P3J_4_성공하면_비활성_같은_쿠키와_다른_기기_401_토큰_둘_0행_로그인은_틀린_비밀번호와_같다_기록_한_줄() throws Exception {
		String email = email();
		UUID id = f.user(email);
		TestHttp a = f.loginAs(email);
		TestHttp b = f.loginAs(email);
		for (String table : List.of("password_reset_tokens", "email_verification_tokens")) {
			f.sql("INSERT INTO " + table + " (user_id, token_hash, expires_at) "
					+ "VALUES (?, sha256(gen_random_uuid()::text::bytea), now() + interval '1 hour')", id);
		}
		String tokens = "SELECT concat_ws('|', (SELECT count(*) FROM password_reset_tokens WHERE user_id = ?), "
				+ "(SELECT count(*) FROM email_verification_tokens WHERE user_id = ?))";
		assertThat(one(tokens, id, id)).isEqualTo("1|1");
		HttpResponse<String> r = withdraw(a, PASSWORD);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
		assertThat(active(id)).isEqualTo("false");
		assertThat(next(a)).isEqualTo(401);
		assertThat(next(b)).isEqualTo(401);
		assertThat(one(tokens, id, id)).isEqualTo("0|0");
		HttpResponse<String> right = f.http().post("/api/auth/login", loginBody(email, PASSWORD));
		HttpResponse<String> wrong = f.http().post("/api/auth/login", loginBody(email, WRONG));
		assertThat(right.statusCode()).isEqualTo(401);
		assertThat(right.body()).isEqualTo(wrong.body());
		// 주체 = 대상 = 본인, 요약 withdraw(PJ-4). 그 계정을 가리키는 기록은 이 한 줄뿐이다
		assertThat(one("SELECT string_agg(action || '|' || actor_user_id || '|' || summary, ',') FROM operation_logs "
				+ "WHERE target_id = ?", id.toString())).isEqualTo("user.deactivate|" + id + "|withdraw");
	}

	@Test
	void P3J_4_본문의_user_id_is_active_hard_delete_는_효과가_없다() throws Exception {
		Login a = login();
		Login other = login();
		String b = json.writeValueAsString(Map.of("password", PASSWORD, "user_id", other.id().toString(), "is_active", true,
				"hard_delete", true));
		assertThat(a.http().post("/api/me/withdraw", b).statusCode()).isEqualTo(204);
		assertThat(active(a.id())).isEqualTo("false");
		assertThat(active(other.id())).isEqualTo("true");
		assertThat(one("SELECT count(*) FROM users WHERE id = ?", a.id())).isEqualTo("1");
	}

	/** 활성 superuser 보유자는 DB 전체로 센다 — 다른 시험이 만든 계정을 먼저 끈다(LastAdminTest 의 @BeforeEach 꼴). */
	@Test
	void P3J_4_마지막_활성_관리자는_409_그대로_기록_없음_보유자가_둘이면_하나는_탈퇴된다() throws Exception {
		Login admin = login("admin");
		f.sql("UPDATE users SET is_active = false WHERE id <> ?", admin.id());
		String logs = total();
		HttpResponse<String> r = withdraw(admin.http(), PASSWORD);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(409);
		assertThat(json.readTree(r.body()).get("detail").asString()).isEqualTo("마지막 관리자 계정은 탈퇴할 수 없습니다");
		assertThat(active(admin.id())).isEqualTo("true");
		assertThat(total()).isEqualTo(logs);
		Login second = login("admin");
		assertThat(withdraw(admin.http(), PASSWORD).statusCode()).isEqualTo(204);
		assertThat(active(admin.id())).isEqualTo("false");
		assertThat(active(second.id())).isEqualTo("true");
	}

	/** 주문 이력 보호는 A-402 의 RESTRICT 가 진다 — 탈퇴는 주문 행을 건드리지 않는다(P3J-1 탈퇴 몫). */
	@Test
	void P3J_4_주문이_있는_회원의_탈퇴는_204_이고_주문_행이_그대로() throws Exception {
		Login a = login();
		RefundFixture.Placed o = RefundFixture.placed(f, "paid", a.id(), false, 0, new RefundFixture.Line(1000, 1, 0));
		String row = "SELECT row(o.*)::text FROM orders o WHERE id = ?";
		String before = one(row, o.orderId());
		assertThat(withdraw(a.http(), PASSWORD).statusCode()).isEqualTo(204);
		assertThat(active(a.id())).isEqualTo("false");
		assertThat(one(row, o.orderId())).isEqualTo(before);
	}

	/** 다른 기기 세션은 탈퇴 전에 잡는다 — 활성화 뒤 첫 요청이어야 「살아나지 않는다」를 본다. */
	@Test
	void P3J_4_A_402_활성화로_열면_다시_로그인되고_옛_세션은_살아나지_않는다() throws Exception {
		String email = email();
		UUID id = f.user(email);
		TestHttp a = f.loginAs(email);
		TestHttp old = f.loginAs(email);
		assertThat(withdraw(a, PASSWORD).statusCode()).isEqualTo(204);
		Login admin = login("admin");
		assertThat(admin.http().post("/api/admin/users/" + id + "/activate", "").statusCode()).isEqualTo(204);
		assertThat(active(id)).isEqualTo("true");
		assertThat(next(old)).isEqualTo(401);
		assertThat(next(f.loginAs(email))).isEqualTo(204);
	}

	@Test
	void P3J_4_로그인_전은_401_CSRF_없으면_403() throws Exception {
		HttpResponse<String> anonymous = f.http().post("/api/me/withdraw", body(PASSWORD));
		assertThat(anonymous.statusCode()).as(anonymous.body()).isEqualTo(401);
		Login a = login();
		assertThat(a.http().postRaw("/api/me/withdraw", body(PASSWORD)).statusCode()).isEqualTo(403);
		assertThat(active(a.id())).isEqualTo("true");
	}
}
