package dev.ondolithj.commerce.payment;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.TestShop;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.payment.PaymentGateway.Outcome;
import dev.ondolithj.config.ConfigFile;
import dev.ondolithj.shared.Seal;
import fixture.payment.FakeGateway;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-209 결제 설정(3-D 스펙 PD-8~10·23, 2.6, P3D-4·5). 가짜 PG 공장(fixture.payment)이 받은 시크릿과 조회 키를 센다 — 바깥 망을 부르지 않는다.
 * 키는 모두 FAKE 가 든 가짜 값이다. 이 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다(shop 컨텍스트의 스캔이 닿는다).
 */
class PaymentSettingsApiTest {

	static final String PATH = "/api/admin/shop/payment";

	static final String VERIFY = "/api/admin/shop/payment/verify";

	static final String SUPERUSER_ONLY = "저장과 시험 발송은 「관리자」 역할만 할 수 있습니다.";

	static final String NOT_CONFIGURED = "결제 설정을 먼저 저장하세요";

	static final String PROVIDER = "사용 안 함 또는 토스페이먼츠만 고를 수 있습니다";

	static final String WIDGET = "결제창(구버전)·API 개별 연동 키(…_ck_…/…_sk_…)를 넣으세요";

	static final String CK = "test_ck_ 또는 live_ck_ 로 시작하는 198자 이하 키를 넣으세요";

	static final String SK = "test_sk_ 또는 live_sk_ 로 시작하는 198자 이하 키를 넣으세요";

	static final String MIXED = "클라이언트 키와 시크릿 키의 test/live 가 다릅니다";

	static final String UNREADABLE = "저장된 시크릿 키를 열 수 없습니다. 다시 입력하세요";

	static final String REAUTH = "urn:ondolithj:problem:reauth-required";

	static final String CLIENT = FakeGateway.CLIENT_KEY;

	static final String SECRET = FakeGateway.SECRET_KEY;

	static final String LIVE_CLIENT = "live_ck_FAKE00000000000000";

	static final String LIVE_SECRET = "live_sk_FAKE00000000000000";

	/** 웹훅 보안 키(64자 hex — 가짜 반복 무늬). */
	static final String HOOK_KEY = FakeGateway.WEBHOOK_KEY;

	static final String HOOK_ERROR = "보안 키는 64자 16진수입니다";

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper JSON = JsonMapper.builder().build();

	static AuthFixture f;

	record Who(UUID id, TestHttp http) {
	}

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().startShop(false);
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@BeforeEach
	void fake() {
		FakeGateway.reset();
	}

	@AfterEach
	void clean() throws SQLException {
		f.sql("DELETE FROM settings WHERE key LIKE 'payment.%'");
	}

	/** 새 계정으로 로그인한다(로그인 직후라 재인증 창이 열려 있다). */
	static Who as(AuthFixture fx, String role) throws Exception {
		String email = "p3d-pay" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = fx.user(email, role);
		return new Who(id, fx.loginAs(email));
	}

	static String body(String provider, String client, String secret) {
		Map<String, Object> m = new HashMap<>();
		m.put("provider", provider);
		m.put("client_key", client);
		m.put("secret_key", secret);
		return JSON.writeValueAsString(m);
	}

	/** 보안 키 칸까지(3-E PE-3). */
	static HttpResponse<String> save(TestHttp http, String provider, String client, String secret, String webhook) throws Exception {
		Map<String, Object> m = new HashMap<>();
		m.put("provider", provider);
		m.put("client_key", client);
		m.put("secret_key", secret);
		m.put("webhook_key", webhook);
		return http.post(PATH, JSON.writeValueAsString(m));
	}

	static void saved(TestHttp http, String provider, String client, String secret, String webhook) throws Exception {
		HttpResponse<String> r = save(http, provider, client, secret, webhook);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
	}

	static HttpResponse<String> save(TestHttp http, String provider, String client, String secret) throws Exception {
		return http.post(PATH, body(provider, client, secret));
	}

	static void saved(TestHttp http, String provider, String client, String secret) throws Exception {
		HttpResponse<String> r = save(http, provider, client, secret);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
	}

	static JsonNode view(TestHttp http) throws Exception {
		HttpResponse<String> r = http.get(PATH);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return JSON.readTree(r.body());
	}

	static String verify(TestHttp http) throws Exception {
		HttpResponse<String> r = http.post(VERIFY, "");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		JsonNode n = JSON.readTree(r.body());
		assertThat(n.propertyStream().map(Map.Entry::getKey).toList()).containsExactly("result");
		return n.get("result").asString();
	}

	static void fieldError(HttpResponse<String> r, String key, String message) {
		assertThat(r.statusCode()).as(key + " " + r.body()).isEqualTo(422);
		assertThat(JSON.readTree(r.body()).at("/errors/" + key).asString()).as(key + " " + r.body()).isEqualTo(message);
	}

	static Map<String, String> rows(AuthFixture fx) throws SQLException {
		Map<String, String> m = new TreeMap<>();
		try (Connection c = fx.db();
				ResultSet r = c.createStatement().executeQuery("SELECT key, value FROM settings WHERE key LIKE 'payment.%'")) {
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
						+ "WHERE actor_user_id = ? AND action LIKE 'settings.%' ORDER BY created_at, id")) {
			s.setObject(1, actor);
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					out.add(r.getString(1) + " " + r.getString(2) + " " + r.getString(3) + " " + r.getString(4));
				}
			}
		}
		return out;
	}

	static String opened(String sealed) {
		return f.ctx.getBean(Seal.class).open("payment.secret_key", sealed).orElse(null);
	}

	@Test
	void P3D_4_기본은_disabled_이고_시크릿이_없다() throws Exception {
		JsonNode v = view(as(f, "admin").http());
		assertThat(v.propertyStream().map(Map.Entry::getKey).toList()).containsExactlyInAnyOrder("provider", "client_key",
				"secret_key_set", "mode", "state", "can_manage", "webhook_key_set");
		assertThat(v.get("provider").asString()).isEmpty();
		assertThat(v.get("client_key").asString()).isEmpty();
		assertThat(v.get("secret_key_set").asBoolean()).isFalse();
		assertThat(v.get("mode").isNull()).isTrue();
		assertThat(v.get("state").asString()).isEqualTo("disabled");
		assertThat(v.get("can_manage").asBoolean()).isTrue();
	}

	@Test
	void P3D_4_최고_관리자가_재인증_뒤_저장하면_204_이고_시크릿은_봉인되며_다시_보이지_않는다() throws Exception {
		TestHttp admin = as(f, "admin").http();
		saved(admin, "toss", CLIENT, SECRET);
		Map<String, String> rows = rows(f);
		assertThat(rows.keySet()).containsExactly("payment.client_key", "payment.provider", "payment.secret_key");
		assertThat(rows.get("payment.provider")).isEqualTo("toss");
		assertThat(rows.get("payment.client_key")).isEqualTo(CLIENT);
		assertThat(rows.get("payment.secret_key")).startsWith("v1:").doesNotContain(SECRET);
		assertThat(opened(rows.get("payment.secret_key"))).isEqualTo(SECRET);
		HttpResponse<String> r = admin.get(PATH);
		assertThat(r.body()).doesNotContain(SECRET, "_sk_", rows.get("payment.secret_key"));
		JsonNode v = JSON.readTree(r.body());
		assertThat(v.get("provider").asString()).isEqualTo("toss");
		assertThat(v.get("client_key").asString()).isEqualTo(CLIENT);
		assertThat(v.get("secret_key_set").asBoolean()).isTrue();
		assertThat(v.get("mode").asString()).isEqualTo("test");
		assertThat(v.get("state").asString()).isEqualTo("configured");
		saved(admin, "toss", LIVE_CLIENT, LIVE_SECRET);
		assertThat(view(admin).get("mode").asString()).isEqualTo("live");
		assertThat(opened(rows(f).get("payment.secret_key"))).isEqualTo(LIVE_SECRET);
	}

	@Test
	void P3D_4_시크릿_빈_칸은_봉인_값을_그대로_둔다() throws Exception {
		TestHttp admin = as(f, "admin").http();
		saved(admin, "toss", CLIENT, SECRET);
		String sealed = rows(f).get("payment.secret_key");
		saved(admin, "toss", CLIENT, "");
		saved(admin, "toss", CLIENT, null);
		assertThat(rows(f).get("payment.secret_key")).isEqualTo(sealed);
		assertThat(view(admin).get("state").asString()).isEqualTo("configured");
	}

	@Test
	void P3D_4_사용_안_함으로_바꿔도_키_행이_남는다() throws Exception {
		TestHttp admin = as(f, "admin").http();
		saved(admin, "toss", CLIENT, SECRET);
		String sealed = rows(f).get("payment.secret_key");
		saved(admin, "", CLIENT, "");
		assertThat(rows(f)).containsOnlyKeys("payment.client_key", "payment.secret_key").containsEntry("payment.secret_key", sealed);
		JsonNode v = view(admin);
		assertThat(v.get("state").asString()).isEqualTo("disabled");
		assertThat(v.get("provider").asString()).isEmpty();
		assertThat(v.get("secret_key_set").asBoolean()).isTrue();
		assertThat(v.get("client_key").asString()).isEqualTo(CLIENT);
	}

	@Test
	void P3D_4_클라이언트_키_빈_칸은_행을_지우고_missing() throws Exception {
		TestHttp admin = as(f, "admin").http();
		saved(admin, "toss", CLIENT, SECRET);
		saved(admin, "toss", "", "");
		assertThat(rows(f)).containsOnlyKeys("payment.provider", "payment.secret_key");
		JsonNode v = view(admin);
		assertThat(v.get("state").asString()).isEqualTo("missing");
		assertThat(v.get("mode").isNull()).isTrue();
		// 시크릿 없이 클라이언트 키만이어도 missing
		f.sql("DELETE FROM settings WHERE key = 'payment.secret_key'");
		saved(admin, "toss", CLIENT, "");
		assertThat(view(admin).get("state").asString()).isEqualTo("missing");
	}

	@Test
	void P3D_4_운영자는_403_이고_settings_denied_한_행() throws Exception {
		Who op = as(f, "operator");
		HttpResponse<String> r = save(op.http(), "toss", CLIENT, SECRET);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(403);
		assertThat(JSON.readTree(r.body()).get("detail").asString()).isEqualTo(SUPERUSER_ONLY);
		assertThat(logs(op.id())).containsExactly("settings.denied settings null settings.update superuser_only");
		assertThat(rows(f)).isEmpty();
		// 칸 오류 본문이어도 최고 관리자 거절이 먼저다
		assertThat(save(op.http(), "paypal", "x", "y").statusCode()).isEqualTo(403);
		JsonNode v = view(op.http());
		assertThat(v.get("can_manage").asBoolean()).isFalse();
	}

	@Test
	void P3D_4_재인증이_없으면_403_재인증_형식() throws Exception {
		for (String role : List.of("admin", "operator")) {
			Who w = as(f, role);
			f.reauthAt(w.http(), null);
			HttpResponse<String> r = save(w.http(), "toss", CLIENT, SECRET);
			assertThat(r.statusCode()).as(role + " " + r.body()).isEqualTo(403);
			assertThat(JSON.readTree(r.body()).get("type").asString()).as(role).isEqualTo(REAUTH);
			// 재인증이 최고 관리자 판정보다 먼저다 — 거절 기록도 없다
			assertThat(logs(w.id())).as(role).isEmpty();
		}
		assertThat(rows(f)).isEmpty();
	}

	@Test
	void P3D_4_CSRF_없으면_403() throws Exception {
		TestHttp admin = as(f, "admin").http();
		assertThat(admin.postRaw(PATH, body("toss", CLIENT, SECRET)).statusCode()).isEqualTo(403);
		assertThat(rows(f)).isEmpty();
		FakeGateway.configure(f);
		assertThat(admin.postRaw(VERIFY, "").statusCode()).isEqualTo(403);
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
	}

	@Test
	void P3D_4_422_칸들() throws Exception {
		TestHttp admin = as(f, "admin").http();
		// 위젯 키(gck·gsk)는 해당 칸에 위젯 문구
		fieldError(save(admin, "toss", "test_gck_FAKE0000000000", SECRET), "client_key", WIDGET);
		fieldError(save(admin, "toss", CLIENT, "test_gsk_FAKE0000000000"), "secret_key", WIDGET);
		fieldError(save(admin, "toss", "live_gck_FAKE0000000000", "live_gsk_FAKE0000000000"), "client_key", WIDGET);
		fieldError(save(admin, "toss", "live_gck_FAKE0000000000", "live_gsk_FAKE0000000000"), "secret_key", WIDGET);
		// 접두사 없음·공백·제어 문자·201자
		for (String bad : List.of("FAKE0000000000", "ck_FAKE0000", "test_sk_FAKE0000", "test_ck_", "test_ck_FAKE 0000",
				"test_ck_FAKE\u00000000", "test_ck_FAKE\t0000", "test_ck_FAKE가0000", "TEST_ck_FAKE0000",
				"test_ck_FAKE" + "0".repeat(189))) {
			fieldError(save(admin, "toss", bad, SECRET), "client_key", CK);
		}
		for (String bad : List.of("FAKE0000000000", "test_ck_FAKE0000", "test_sk_", "test_sk_FAKE 0000", "test_sk_FAKE\u00000000",
				"test_sk_FAKE" + "0".repeat(189))) {
			fieldError(save(admin, "toss", CLIENT, bad), "secret_key", SK);
		}
		// 테스트·라이브 섞음(입력끼리)
		fieldError(save(admin, "toss", CLIENT, LIVE_SECRET), "secret_key", MIXED);
		fieldError(save(admin, "toss", LIVE_CLIENT, SECRET), "secret_key", MIXED);
		// 결제사
		fieldError(save(admin, "paypal", CLIENT, SECRET), "provider", PROVIDER);
		fieldError(save(admin, "TOSS", CLIENT, SECRET), "provider", PROVIDER);
		assertThat(rows(f)).isEmpty();
		// 칸 오류는 한 번에 모은다
		JsonNode errors = JSON.readTree(save(admin, "paypal", "x", "y").body()).get("errors");
		assertThat(errors.propertyStream().map(Map.Entry::getKey).toList()).containsExactlyInAnyOrder("provider", "client_key",
				"secret_key");
		// 198자는 받는다
		saved(admin, "toss", "test_ck_FAKE" + "0".repeat(186), "test_sk_FAKE" + "0".repeat(186));
		saved(admin, "toss", CLIENT, SECRET);
		Map<String, String> before = rows(f);
		// 저장된 시크릿과 섞음
		fieldError(save(admin, "toss", LIVE_CLIENT, ""), "secret_key", MIXED);
		// 열 수 없는 시크릿 + 빈 칸으로 사용하려면 422(사용 안 함 저장은 「P3D_4_저장된_시크릿을_열_수_없어도…」)
		f.sql("UPDATE settings SET value = ? WHERE key = 'payment.secret_key'",
				new Seal(ConfigFile.newSealKey()).seal("payment.secret_key", SECRET));
		Map<String, String> unreadable = rows(f);
		assertThat(view(admin).get("state").asString()).isEqualTo("unreadable");
		fieldError(save(admin, "toss", CLIENT, ""), "secret_key", UNREADABLE);
		assertThat(rows(f)).isEqualTo(unreadable).isNotEqualTo(before);
		// 새 시크릿을 넣으면 지난다
		saved(admin, "toss", CLIENT, SECRET);
		assertThat(view(admin).get("state").asString()).isEqualTo("configured");
		// JSON 이 아니면 400
		assertThat(admin.post(PATH, "[1]").statusCode()).isEqualTo(400);
	}

	/** 주 세션 Ruling(A1 Ruling 2): 끄는 동작은 늘 안전하다 — 저장된 시크릿을 열지 못해도 사용 안 함 저장은 지나고, 사용은 여전히 막힌다. */
	@Test
	void P3D_4_저장된_시크릿을_열_수_없어도_사용_안_함_저장은_204_이고_사용은_여전히_422() throws Exception {
		Who admin = as(f, "admin");
		saved(admin.http(), "toss", CLIENT, SECRET);
		String foreign = new Seal(ConfigFile.newSealKey()).seal("payment.secret_key", SECRET);
		f.sql("UPDATE settings SET value = ? WHERE key = 'payment.secret_key'", foreign);
		assertThat(view(admin.http()).get("state").asString()).isEqualTo("unreadable");
		fieldError(save(admin.http(), "toss", CLIENT, ""), "secret_key", UNREADABLE);
		saved(admin.http(), "", CLIENT, "");
		// 결제사 행만 빠지고 열 수 없는 봉인 값은 그대로 남는다
		assertThat(rows(f)).containsOnlyKeys("payment.client_key", "payment.secret_key").containsEntry("payment.secret_key", foreign);
		JsonNode v = view(admin.http());
		assertThat(v.get("state").asString()).isEqualTo("disabled");
		assertThat(v.toString()).doesNotContain(SECRET, "_sk_", foreign);
		assertThat(logs(admin.id())).last().isEqualTo("settings.update settings null payment.provider");
		// 다시 켜려면 여전히 새 시크릿이 있어야 한다
		fieldError(save(admin.http(), "toss", CLIENT, ""), "secret_key", UNREADABLE);
		assertThat(rows(f)).doesNotContainKey("payment.provider");
		saved(admin.http(), "toss", CLIENT, SECRET);
		assertThat(view(admin.http()).get("state").asString()).isEqualTo("configured");
		assertThat(String.join("\n", logs(admin.id()))).doesNotContain(SECRET, "_sk_", CLIENT);
	}

	@Test
	void P3D_4_기록은_같은_트랜잭션이고_요약은_바뀐_키_이름뿐이며_기록이_실패하면_저장도_되돌린다() throws Exception {
		Who admin = as(f, "admin");
		saved(admin.http(), "toss", CLIENT, SECRET);
		saved(admin.http(), "toss", CLIENT, "");
		saved(admin.http(), "toss", CLIENT, SECRET);
		saved(admin.http(), "", CLIENT, "");
		saved(admin.http(), "", "", "");
		assertThat(logs(admin.id())).containsExactly(
				"settings.update settings null payment.provider,payment.client_key,payment.secret_key",
				"settings.update settings null payment.secret_key", "settings.update settings null payment.provider",
				"settings.update settings null payment.client_key");
		saved(admin.http(), "toss", CLIENT, SECRET);
		Map<String, String> before = rows(f);
		f.sql("CREATE FUNCTION p3d_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'p3d'; END $$");
		try {
			f.sql("CREATE TRIGGER p3d_fail BEFORE INSERT ON operation_logs FOR EACH ROW WHEN (NEW.action = 'settings.update') "
					+ "EXECUTE FUNCTION p3d_fail()");
			HttpResponse<String> r = save(admin.http(), "", LIVE_CLIENT, LIVE_SECRET);
			assertThat(r.statusCode()).as(r.body()).isEqualTo(500);
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS p3d_fail ON operation_logs");
			f.sql("DROP FUNCTION IF EXISTS p3d_fail()");
		}
		assertThat(rows(f)).isEqualTo(before);
		assertThat(String.join("\n", logs(admin.id()))).doesNotContain(SECRET, LIVE_SECRET, CLIENT, "_sk_", "toss");
	}

	/** 3-E PE-3·P3E-10: 보안 키는 시크릿과 같은 장치(봉인·다시 보이지 않음·같은 트랜잭션 기록)다. */
	@Test
	void P3E_10_보안_키_저장은_봉인되고_GET_은_webhook_key_set_뿐이다() throws Exception {
		Who admin = as(f, "admin");
		assertThat(view(admin.http()).get("webhook_key_set").asBoolean()).isFalse();
		saved(admin.http(), "toss", CLIENT, SECRET, HOOK_KEY);
		String sealed = rows(f).get("payment.webhook_key");
		assertThat(sealed).startsWith("v1:").doesNotContain(HOOK_KEY);
		assertThat(f.ctx.getBean(Seal.class).open("payment.webhook_key", sealed)).hasValue(HOOK_KEY);
		PaymentSettings settings = f.ctx.getBean(PaymentSettings.class);
		assertThat(settings.webhookKey(settings.read())).hasValue(HOOK_KEY);
		HttpResponse<String> r = admin.http().get(PATH);
		assertThat(r.body()).doesNotContain(HOOK_KEY, "fa4e", sealed);
		assertThat(JSON.readTree(r.body()).get("webhook_key_set").asBoolean()).isTrue();
		// 요약은 바뀐 키 이름뿐이다
		assertThat(logs(admin.id())).containsExactly(
				"settings.update settings null payment.provider,payment.client_key,payment.secret_key,payment.webhook_key");
		saved(admin.http(), "toss", CLIENT, "", "0b".repeat(32));
		assertThat(logs(admin.id())).last().isEqualTo("settings.update settings null payment.webhook_key");
		assertThat(String.join("\n", logs(admin.id()))).doesNotContain(HOOK_KEY, "0b0b");
	}

	@Test
	void P3E_10_보안_키_빈_칸은_그대로() throws Exception {
		TestHttp admin = as(f, "admin").http();
		saved(admin, "toss", CLIENT, SECRET, HOOK_KEY);
		String sealed = rows(f).get("payment.webhook_key");
		saved(admin, "toss", CLIENT, "", "");
		saved(admin, "toss", CLIENT, "", null);
		saved(admin, "toss", CLIENT, "");
		assertThat(rows(f).get("payment.webhook_key")).isEqualTo(sealed);
		assertThat(view(admin).get("webhook_key_set").asBoolean()).isTrue();
	}

	@Test
	void P3E_10_63자_65자_hex_아닌_글자는_422_webhook_key() throws Exception {
		TestHttp admin = as(f, "admin").http();
		for (String bad : List.of("a".repeat(63), "a".repeat(65), "g".repeat(64), "0x" + "a".repeat(62), " " + "a".repeat(63),
				"a".repeat(64) + "\n", "가".repeat(64))) {
			fieldError(save(admin, "toss", CLIENT, SECRET, bad), "webhook_key", HOOK_ERROR);
		}
		assertThat(rows(f)).isEmpty();
	}

	/** Review Focus 5(서버 쪽): 대문자로 붙여 넣어도 저장된다(서명의 hex 해석은 대소문자가 같다 — TossGatewayTest). */
	@Test
	void 보안_키는_대문자_16진수도_저장된다() throws Exception {
		TestHttp admin = as(f, "admin").http();
		String upper = HOOK_KEY.toUpperCase(Locale.ROOT);
		saved(admin, "toss", CLIENT, SECRET, upper);
		assertThat(f.ctx.getBean(Seal.class).open("payment.webhook_key", rows(f).get("payment.webhook_key"))).hasValue(upper);
	}

	/** R-5: 보안 키는 결제 판정 밖이다 — 없어도 configured 이고 결제가 열린다(웹훅 경로만 막는다). */
	@Test
	void P3E_10_보안_키가_없어도_state_는_configured() throws Exception {
		TestHttp admin = as(f, "admin").http();
		saved(admin, "toss", CLIENT, SECRET);
		assertThat(rows(f)).doesNotContainKey("payment.webhook_key");
		JsonNode v = view(admin);
		assertThat(v.get("state").asString()).isEqualTo("configured");
		assertThat(v.get("webhook_key_set").asBoolean()).isFalse();
		assertThat(f.ctx.getBean(PaymentSettings.class).active()).isPresent();
	}

	@Test
	void P3E_10_운영자는_403_settings_denied() throws Exception {
		Who op = as(f, "operator");
		HttpResponse<String> r = save(op.http(), "toss", CLIENT, SECRET, HOOK_KEY);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(403);
		assertThat(JSON.readTree(r.body()).get("detail").asString()).isEqualTo(SUPERUSER_ONLY);
		assertThat(logs(op.id())).containsExactly("settings.denied settings null settings.update superuser_only");
		assertThat(rows(f)).isEmpty();
	}

	@Test
	void P3D_5_연결_확인은_저장된_시크릿으로_탐침_키를_조회한다() throws Exception {
		TestHttp admin = as(f, "admin").http();
		saved(admin, "toss", LIVE_CLIENT, LIVE_SECRET);
		FakeGateway.reset();
		// 본문에 다른 키를 실어도 읽지 않는다 — 저장된 설정으로만 한다
		HttpResponse<String> r = admin.post(VERIFY, body("toss", CLIENT, SECRET));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		assertThat(JSON.readTree(r.body()).get("result").asString()).isEqualTo("accepted");
		assertThat(FakeGateway.SECRETS).containsExactly(LIVE_SECRET);
		assertThat(FakeGateway.LOOKUP_KEYS).singleElement().asString().matches("ondolithj-probe-[0-9a-f]{16}");
		assertThat(verify(admin)).isEqualTo("accepted");
		assertThat(FakeGateway.LOOKUP_KEYS).hasSize(2).doesNotHaveDuplicates();
		assertThat(FakeGateway.CONFIRMS.get() + FakeGateway.CANCELS.get()).isZero();
	}

	@Test
	void P3D_5_조회_결과가_NotFound_BadKey_Unknown_이면_accepted_rejected_unreachable() throws Exception {
		TestHttp admin = as(f, "admin").http();
		FakeGateway.configure(f);
		Map<Outcome, String> cases = Map.of(new Outcome.NotFound(), "accepted", new Outcome.BadKey("UNAUTHORIZED_KEY"), "rejected",
				new Outcome.Unknown("timeout"), "unreachable",
				FakeGateway.done("ondolithj-probe-0", "20261212-3467934679", 1000, PaymentGateway.PgState.APPROVED), "unreachable");
		for (Map.Entry<Outcome, String> c : cases.entrySet()) {
			FakeGateway.onLookup = k -> c.getKey();
			assertThat(verify(admin)).as(c.getKey().getClass().getSimpleName()).isEqualTo(c.getValue());
		}
		assertThat(FakeGateway.LOOKUPS.get()).isEqualTo(4);
	}

	@Test
	void P3D_5_미설정은_409() throws Exception {
		TestHttp admin = as(f, "admin").http();
		HttpResponse<String> r = admin.post(VERIFY, "");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(409);
		assertThat(JSON.readTree(r.body()).get("detail").asString()).isEqualTo(NOT_CONFIGURED);
		// 사용 안 함·키 없음·열 수 없음
		FakeGateway.configure(f);
		f.sql("DELETE FROM settings WHERE key = 'payment.provider'");
		assertThat(admin.post(VERIFY, "").statusCode()).isEqualTo(409);
		FakeGateway.configure(f);
		f.sql("DELETE FROM settings WHERE key = 'payment.client_key'");
		assertThat(admin.post(VERIFY, "").statusCode()).isEqualTo(409);
		FakeGateway.configure(f);
		f.sql("UPDATE settings SET value = ? WHERE key = 'payment.secret_key'",
				new Seal(ConfigFile.newSealKey()).seal("payment.secret_key", SECRET));
		assertThat(admin.post(VERIFY, "").statusCode()).isEqualTo(409);
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
		assertThat(FakeGateway.SECRETS).isEmpty();
	}

	@Test
	void P3D_5_운영자도_200() throws Exception {
		Who op = as(f, "operator");
		FakeGateway.configure(f);
		assertThat(verify(op.http())).isEqualTo("accepted");
		assertThat(logs(op.id())).isEmpty();
	}

	@Test
	void P3D_5_같은_관리자의_셋째_확인은_429_이고_다른_관리자는_따로다() throws Exception {
		try (AuthFixture g = new AuthFixture()) {
			g.pg.start();
			TestShop.mark(g.pg.getJdbcUrl(), g.pg.getUsername(), g.pg.getPassword());
			g.startWith(false, "--ondolithj.rate-limit.payment-verify-per-hour=2");
			FakeGateway.configure(g);
			long window = System.currentTimeMillis() / 3_600_000;
			try {
				threeVerifies(g);
			}
			catch (AssertionError e) {
				// 시간 창(정시)이 바뀐 실패만 새 계정으로 한 번 다시 돈다(MailApiTest.withinOneHour 꼴)
				if (System.currentTimeMillis() / 3_600_000 == window) {
					throw e;
				}
				threeVerifies(g);
			}
		}
	}

	static void threeVerifies(AuthFixture g) throws Exception {
		FakeGateway.reset();
		TestHttp a = as(g, "admin").http();
		assertThat(verify(a)).isEqualTo("accepted");
		assertThat(verify(a)).isEqualTo("accepted");
		HttpResponse<String> r = a.post(VERIFY, "");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(429);
		assertThat(r.headers().firstValue("Retry-After"))
			.hasValueSatisfying(v -> assertThat(Long.parseLong(v)).isBetween(1L, 3600L));
		assertThat(FakeGateway.LOOKUPS.get()).isEqualTo(2);
		assertThat(verify(as(g, "admin").http())).isEqualTo("accepted");
		assertThat(FakeGateway.LOOKUPS.get()).isEqualTo(3);
	}
}
