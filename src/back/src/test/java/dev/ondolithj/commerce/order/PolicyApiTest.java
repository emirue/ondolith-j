package dev.ondolithj.commerce.order;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-512 커머스 정책의 배송 칸 둘(3-C 스펙 C-19·C-23, 2.6, P3C-18). shop 으로 띄운다.
 * 이 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다 — shop 컨텍스트의 CommerceModule 이 시험 클래스패스까지 스캔한다.
 */
public class PolicyApiTest {

	static final String PATH = "/api/admin/shop/policy";

	static final String RANGE = "0 이상 2,000,000,000 이하";

	static final JsonMapper json = JsonMapper.builder().build();

	static AuthFixture f;

	static TestHttp admin;

	static TestHttp editor;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		f.startShop(false);
		f.user("p3c-policy-admin@ondolith.test", "admin");
		admin = f.loginAs("p3c-policy-admin@ondolith.test");
		f.user("p3c-policy-editor@ondolith.test", "editor");
		editor = f.loginAs("p3c-policy-editor@ondolith.test");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@AfterEach
	void clear() throws SQLException {
		f.sql("DELETE FROM settings WHERE key LIKE 'shipping.%' OR key = 'order.auto_confirm_days'");
	}

	static String policy(String flat, String threshold) {
		StringBuilder b = new StringBuilder("{");
		if (flat != null) {
			b.append("\"shipping_flat_fee\":").append(flat);
		}
		if (threshold != null) {
			b.append(flat != null ? "," : "").append("\"shipping_free_threshold\":").append(threshold);
		}
		return b.append("}").toString();
	}

	static String view() throws Exception {
		HttpResponse<String> r = admin.get(PATH);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		JsonNode n = json.readTree(r.body());
		assertThat(n.properties().stream().map(java.util.Map.Entry::getKey).toList())
			.containsExactlyInAnyOrder("shipping_flat_fee", "shipping_free_threshold", "order_auto_confirm_days");
		return n.get("shipping_flat_fee").asLong() + "|" + n.get("shipping_free_threshold").asLong();
	}

	static void noContent(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
	}

	static List<String> logs() throws SQLException {
		String all = ProductsApiTest.one(f, "SELECT coalesce(string_agg(summary, ';' ORDER BY created_at, id), '') FROM operation_logs "
				+ "WHERE action = 'settings.update' AND summary LIKE 'shipping.%'");
		return all.isEmpty() ? List.of() : List.of(all.split(";"));
	}

	static String settings() throws SQLException {
		return ProductsApiTest.one(f,
				"SELECT coalesce(string_agg(key || '=' || value, ',' ORDER BY key), '') FROM settings WHERE key LIKE 'shipping.%'");
	}

	@Test
	void P3C_18_기본값은_0_0() throws Exception {
		assertThat(view()).isEqualTo("0|0");
	}

	@Test
	void P3C_18_저장하면_값이_바뀌고_바뀐_키만_기록_한_행() throws Exception {
		// 작업 로그는 지울 수 없어 다른 시험의 행이 남는다 — 이 시험이 더한 행만 본다
		int base = logs().size();
		noContent(admin.post(PATH, policy("3000", "50000")));
		assertThat(view()).isEqualTo("3000|50000");
		assertThat(logs().subList(base, logs().size())).containsExactly("shipping.flat_fee=3000,shipping.free_threshold=50000");
		assertThat(ProductsApiTest.one(f, "SELECT target_type || '|' || coalesce(target_id, 'NULL') FROM operation_logs "
				+ "WHERE action = 'settings.update' AND summary LIKE 'shipping.%' ORDER BY created_at DESC, id LIMIT 1"))
			.isEqualTo("settings|NULL");
		noContent(admin.post(PATH, policy("3000", "50000")));
		assertThat(logs()).hasSize(base + 1);
		noContent(admin.post(PATH, policy("3000.0", "60000")));
		assertThat(view()).isEqualTo("3000|60000");
		assertThat(settings()).isEqualTo("shipping.flat_fee=3000,shipping.free_threshold=60000");
		assertThat(logs().subList(base, logs().size())).containsExactly("shipping.flat_fee=3000,shipping.free_threshold=50000",
				"shipping.free_threshold=60000");
	}

	@Test
	void P3C_18_음수_소수_1e400_20억_초과_빠짐은_422() throws Exception {
		for (String field : List.of("shipping_flat_fee", "shipping_free_threshold")) {
			boolean flat = field.equals("shipping_flat_fee");
			for (String[] bad : List.of(new String[] { "-1", RANGE }, new String[] { "1.5", "정수로 입력하세요" },
					new String[] { "1e400", "정수로 입력하세요" }, new String[] { "2000000001", RANGE }, new String[] { null, "필수입니다" })) {
				HttpResponse<String> r = admin.post(PATH, flat ? policy(bad[0], "0") : policy("0", bad[0]));
				assertThat(r.statusCode()).as(field + " " + bad[0] + " " + r.body()).isEqualTo(422);
				JsonNode errors = json.readTree(r.body()).get("errors");
				assertThat(errors.get(field).asString()).as(field + " " + bad[0]).isEqualTo(bad[1]);
				assertThat(errors.properties()).hasSize(1);
			}
		}
		noContent(admin.post(PATH, policy("2000000000", "0")));
		assertThat(view()).isEqualTo("2000000000|0");
		assertThat(admin.post(PATH, "[1]").statusCode()).isEqualTo(400);
	}

	@Test
	void P3C_18_SQL_로_깨진_값은_GET_이_500() throws Exception {
		for (String broken : List.of("abc", "-1", "3000000000", "")) {
			f.sql("INSERT INTO settings (key, value) VALUES ('shipping.flat_fee', ?) ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value",
					broken);
			HttpResponse<String> r = admin.get(PATH);
			assertThat(r.statusCode()).as(broken + " " + r.body()).isEqualTo(500);
		}
	}

	@Test
	void P3C_18_기록이_실패하면_저장도_되돌린다() throws Exception {
		f.sql("CREATE FUNCTION p3c_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'p3c'; END $$");
		try {
			f.sql("CREATE TRIGGER p3c_fail BEFORE INSERT ON operation_logs FOR EACH ROW WHEN (NEW.action = 'settings.update') "
					+ "EXECUTE FUNCTION p3c_fail()");
			HttpResponse<String> r = admin.post(PATH, policy("3000", "50000"));
			assertThat(r.statusCode()).as(r.body()).isEqualTo(500);
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS p3c_fail ON operation_logs");
			f.sql("DROP FUNCTION IF EXISTS p3c_fail()");
		}
		assertThat(settings()).isEmpty();
		assertThat(view()).isEqualTo("0|0");
	}

	@Test
	void P3C_18_editor_는_403_CSRF_없으면_403() throws Exception {
		assertThat(editor.get(PATH).statusCode()).isEqualTo(403);
		assertThat(editor.post(PATH, policy("3000", "50000")).statusCode()).isEqualTo(403);
		assertThat(admin.postRaw(PATH, policy("3000", "50000")).statusCode()).isEqualTo(403);
		assertThat(f.http().get(PATH).statusCode()).isEqualTo(401);
		assertThat(settings()).isEmpty();
	}

	// ── 3-F A-512 자동 확정 칸(스펙 PF-17, P3F-12) ─────────────────────────────────────

	static final String AUTO_RANGE = "8 이상 90 이하의 정수";

	/** 배송 칸 둘(0·0)에 자동 확정 칸 값 글자(JSON 값 그대로)를 붙인 본문. */
	static String withDays(String days) {
		return "{\"shipping_flat_fee\":0,\"shipping_free_threshold\":0,\"order_auto_confirm_days\":" + days + "}";
	}

	static int days() throws Exception {
		view();
		return json.readTree(admin.get(PATH).body()).get("order_auto_confirm_days").asInt();
	}

	static List<String> autoLogs() throws SQLException {
		String all = ProductsApiTest.one(f, "SELECT coalesce(string_agg(summary, ';' ORDER BY created_at, id), '') FROM operation_logs "
				+ "WHERE action = 'settings.update' AND summary LIKE '%order.auto_confirm_days%'");
		return all.isEmpty() ? List.of() : List.of(all.split(";"));
	}

	@Test
	void P3F_12_GET_은_칸_셋이고_기본_8() throws Exception {
		assertThat(days()).isEqualTo(8);
		assertThat(ProductsApiTest.one(f, "SELECT count(*) FROM settings WHERE key = 'order.auto_confirm_days'")).isEqualTo("0");
	}

	@Test
	void P3F_12_8_과_90_은_저장하고_바뀐_키만_기록() throws Exception {
		noContent(admin.post(PATH, policy("0", "0")));
		int base = autoLogs().size();
		for (String v : List.of("9", "8", "90", "90")) {
			noContent(admin.post(PATH, withDays(v)));
			assertThat(days()).as(v).isEqualTo(Integer.parseInt(v));
		}
		// 같은 값(90 두 번)은 기록하지 않는다. 배송 칸은 그대로라 요약에 없다
		assertThat(autoLogs().subList(base, autoLogs().size())).containsExactly("order.auto_confirm_days=9", "order.auto_confirm_days=8",
				"order.auto_confirm_days=90");
		assertThat(view()).isEqualTo("0|0");
	}

	/**
	 * 범위 밖·소수는 422. 문자열 숫자는 배송 칸과 같이 숫자로 받는다 — 칸이 BigDecimal 이고 Jackson 3 기본값이 JSON 문자열 숫자를 받는다(3-A2 R-1,
	 * ProductsApiTest). 스펙 P3F-12 의 「"8"(문자열) → 422」 대신 PF-17 「배송 칸과 같은 숫자 꼴 규칙」을 따랐다(Ruling).
	 */
	@Test
	void P3F_12_범위_밖_소수는_422_문자열_숫자는_배송_칸처럼_받는다() throws Exception {
		for (String bad : List.of("7", "91", "0", "-8", "1.5", "8.5", "1e400")) {
			HttpResponse<String> r = admin.post(PATH, withDays(bad));
			assertThat(r.statusCode()).as(bad + " " + r.body()).isEqualTo(422);
			JsonNode errors = json.readTree(r.body()).get("errors");
			assertThat(errors.get("order_auto_confirm_days").asString()).as(bad).isEqualTo(AUTO_RANGE);
			assertThat(errors.properties()).as(bad).hasSize(1);
		}
		assertThat(settings()).isEmpty();
		assertThat(days()).isEqualTo(8);
		noContent(admin.post(PATH, withDays("\"9\"")));
		assertThat(days()).isEqualTo(9);
		assertThat(admin.post(PATH, withDays("\"x\"")).statusCode()).isEqualTo(400);
		assertThat(days()).isEqualTo(9);
	}

	@Test
	void P3F_12_칸이_빠지거나_null_이면_그대로() throws Exception {
		noContent(admin.post(PATH, withDays("30")));
		noContent(admin.post(PATH, policy("3000", "50000")));
		assertThat(days()).isEqualTo(30);
		assertThat(view()).isEqualTo("3000|50000");
		noContent(admin.post(PATH, withDays("null")));
		assertThat(days()).isEqualTo(30);
		assertThat(view()).isEqualTo("0|0");
	}

	@Test
	void P3F_12_깨진_값이면_GET_500() throws Exception {
		for (String broken : List.of("x", "7", "91", "", "8.0")) {
			f.sql("INSERT INTO settings (key, value) VALUES ('order.auto_confirm_days', ?) ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value",
					broken);
			HttpResponse<String> r = admin.get(PATH);
			assertThat(r.statusCode()).as(broken + " " + r.body()).isEqualTo(500);
		}
	}
}
