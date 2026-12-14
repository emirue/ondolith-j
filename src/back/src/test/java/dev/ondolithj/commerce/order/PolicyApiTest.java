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
		f.sql("DELETE FROM settings WHERE key LIKE 'shipping.%' OR key = 'order.auto_confirm_days' OR key LIKE 'order.return_%' "
				+ "OR key = 'order.exchange_unpaid_days'");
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
			.containsExactlyInAnyOrder("shipping_flat_fee", "shipping_free_threshold", "order_auto_confirm_days", "order_return_days",
					"order_return_fee_policy", "order_return_fee_amount", "order_exchange_unpaid_days");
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

	static final String AUTO_RANGE = "1 이상 90 이하의 정수";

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
			// 3-H PH-15: 하한이 1 이 되어 7 은 범위 안이고, 반품 기간 기본 7 과의 교차 검사가 막는다
			assertThat(errors.get("order_auto_confirm_days").asString()).as(bad).isEqualTo(bad.equals("7") ? CROSS : AUTO_RANGE);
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
		// 3-H PH-15: 하한이 1 이라 범위 밖 아래 값은 0 이다(7 은 범위 안 — GET 은 교차 검사를 하지 않는다, P3H-12)
		for (String broken : List.of("x", "0", "91", "", "8.0")) {
			f.sql("INSERT INTO settings (key, value) VALUES ('order.auto_confirm_days', ?) ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value",
					broken);
			HttpResponse<String> r = admin.get(PATH);
			assertThat(r.statusCode()).as(broken + " " + r.body()).isEqualTo(500);
		}
	}

	// ── 3-H A-512 반품 칸 셋과 교차 검사(스펙 PH-15, P3H-12) ──────────────────────────

	static final String CROSS = "구매확정 기간은 반품 기간보다 길어야 합니다";

	static final String RETURN_RANGE = "1 이상 89 이하의 정수";

	static final String POLICY = "차감·별도 중 하나를 고르세요";

	/** 배송 칸 둘(0·0)에 칸 이름·값 글자(JSON 값 그대로) 짝을 붙인 본문. */
	static String with(String... nameValue) {
		StringBuilder b = new StringBuilder("{\"shipping_flat_fee\":0,\"shipping_free_threshold\":0");
		for (int i = 0; i < nameValue.length; i += 2) {
			b.append(",\"").append(nameValue[i]).append("\":").append(nameValue[i + 1]);
		}
		return b.append("}").toString();
	}

	/** GET 의 새 칸 넷 「자동 확정|반품 기간|방식|금액」. */
	static String returns() throws Exception {
		view();
		JsonNode n = json.readTree(admin.get(PATH).body());
		return n.get("order_auto_confirm_days").asInt() + "|" + n.get("order_return_days").asInt() + "|"
				+ n.get("order_return_fee_policy").asString() + "|" + n.get("order_return_fee_amount").asLong();
	}

	static String stored() throws SQLException {
		return ProductsApiTest.one(f, "SELECT coalesce(string_agg(key || '=' || value, ',' ORDER BY key), '') FROM settings "
				+ "WHERE key LIKE 'order.%'");
	}

	static JsonNode errors(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
		return json.readTree(r.body()).get("errors");
	}

	@Test
	void P3H_12_설정이_없으면_GET_은_8_7_deduct_0() throws Exception {
		assertThat(returns()).isEqualTo("8|7|deduct|0");
		assertThat(stored()).isEmpty();
	}

	@Test
	void P3H_12_반품_기간_0_90_소수_방식_x_금액_음수_소수는_422() throws Exception {
		for (String bad : List.of("0", "90", "1.5", "-1", "1e400")) {
			JsonNode e = errors(admin.post(PATH, with("order_return_days", bad, "order_auto_confirm_days", "90")));
			assertThat(e.get("order_return_days").asString()).as(bad).isEqualTo(RETURN_RANGE);
			assertThat(e.properties()).as(bad).hasSize(1);
		}
		for (String bad : List.of("\"x\"", "\"\"", "\"DEDUCT\"", "null")) {
			HttpResponse<String> r = admin.post(PATH, with("order_return_fee_policy", bad));
			if (bad.equals("null")) {
				// 빠진 칸과 같다 — 그대로
				noContent(r);
				continue;
			}
			JsonNode e = errors(r);
			assertThat(e.get("order_return_fee_policy").asString()).as(bad).isEqualTo(POLICY);
			assertThat(e.properties()).as(bad).hasSize(1);
		}
		for (String[] bad : List.of(new String[] { "-1", RANGE }, new String[] { "1.5", "정수로 입력하세요" },
				new String[] { "2000000001", RANGE })) {
			JsonNode e = errors(admin.post(PATH, with("order_return_fee_amount", bad[0])));
			assertThat(e.get("order_return_fee_amount").asString()).as(bad[0]).isEqualTo(bad[1]);
			assertThat(e.properties()).as(bad[0]).hasSize(1);
		}
		assertThat(stored()).isEmpty();
		// 경계: 반품 기간 1·89(자동 확정 90), 금액 0·20억, 방식 둘
		noContent(admin.post(PATH, with("order_return_days", "89", "order_auto_confirm_days", "90", "order_return_fee_policy", "\"separate\"",
				"order_return_fee_amount", "2000000000")));
		assertThat(returns()).isEqualTo("90|89|separate|2000000000");
		noContent(admin.post(PATH, with("order_return_days", "1", "order_return_fee_policy", "\"deduct\"", "order_return_fee_amount", "0")));
		assertThat(returns()).isEqualTo("90|1|deduct|0");
	}

	@Test
	void P3H_12_교차_검사는_저장될_값끼리_오류는_보낸_칸에() throws Exception {
		// 자동 확정 7 만(반품 기간은 기본 7) → 자동 확정 칸
		JsonNode a = errors(admin.post(PATH, with("order_auto_confirm_days", "7")));
		assertThat(a.get("order_auto_confirm_days").asString()).isEqualTo(CROSS);
		assertThat(a.properties()).hasSize(1);
		// 반품 기간 10 만(자동 확정은 기본 8) → 반품 기간 칸
		JsonNode b = errors(admin.post(PATH, with("order_return_days", "10")));
		assertThat(b.get("order_return_days").asString()).isEqualTo(CROSS);
		assertThat(b.properties()).hasSize(1);
		// 둘 다 보내면 자동 확정 칸
		JsonNode c = errors(admin.post(PATH, with("order_return_days", "6", "order_auto_confirm_days", "6")));
		assertThat(c.get("order_auto_confirm_days").asString()).isEqualTo(CROSS);
		assertThat(c.properties()).hasSize(1);
		assertThat(stored()).isEmpty();
		// 하한 1: 반품 5·자동 확정 6 은 받는다
		noContent(admin.post(PATH, with("order_return_days", "5", "order_auto_confirm_days", "6")));
		assertThat(returns()).isEqualTo("6|5|deduct|0");
		// 저장된 값과 견준다: 반품 기간만 6(저장된 자동 확정 6) → 422, 자동 확정만 5(저장된 반품 기간 5) → 422, 행 그대로
		assertThat(errors(admin.post(PATH, with("order_return_days", "6"))).get("order_return_days").asString()).isEqualTo(CROSS);
		assertThat(errors(admin.post(PATH, with("order_auto_confirm_days", "5"))).get("order_auto_confirm_days").asString()).isEqualTo(CROSS);
		assertThat(stored()).isEqualTo("order.auto_confirm_days=6,order.return_days=5");
		// 범위 오류가 있으면 교차 검사를 하지 않는다(칸 오류만)
		JsonNode d = errors(admin.post(PATH, with("order_return_days", "0", "order_auto_confirm_days", "91")));
		assertThat(d.get("order_return_days").asString()).isEqualTo(RETURN_RANGE);
		assertThat(d.get("order_auto_confirm_days").asString()).isEqualTo(AUTO_RANGE);
		assertThat(d.properties()).hasSize(2);
		assertThat(stored()).isEqualTo("order.auto_confirm_days=6,order.return_days=5");
	}

	@Test
	void P3H_12_칸이_빠지면_그대로_바뀐_키만_기록() throws Exception {
		noContent(admin.post(PATH, with("order_return_days", "3", "order_return_fee_policy", "\"separate\"", "order_return_fee_amount", "3000")));
		int base = returnLogs().size();
		noContent(admin.post(PATH, with("order_return_fee_amount", "3500")));
		noContent(admin.post(PATH, policy("0", "0")));
		noContent(admin.post(PATH, with("order_return_days", "3", "order_return_fee_policy", "\"separate\"", "order_return_fee_amount", "3500")));
		assertThat(returns()).isEqualTo("8|3|separate|3500");
		assertThat(returnLogs().subList(base, returnLogs().size())).containsExactly("order.return_fee_amount=3500");
		noContent(admin.post(PATH, with("order_return_days", "4", "order_return_fee_policy", "\"deduct\"")));
		assertThat(returnLogs().subList(base, returnLogs().size())).containsExactly("order.return_fee_amount=3500",
				"order.return_days=4,order.return_fee_policy=deduct");
		assertThat(returns()).isEqualTo("8|4|deduct|3500");
	}

	static List<String> returnLogs() throws SQLException {
		String all = ProductsApiTest.one(f, "SELECT coalesce(string_agg(summary, ';' ORDER BY created_at, id), '') FROM operation_logs "
				+ "WHERE action = 'settings.update' AND summary LIKE '%order.return_%'");
		return all.isEmpty() ? List.of() : List.of(all.split(";"));
	}

	// ── 3-H2b A-512 차액 미납 일수(스펙 PX-20, P3H2-13) ─────────────────────────────────

	static int unpaidDays() throws Exception {
		view();
		return json.readTree(admin.get(PATH).body()).get("order_exchange_unpaid_days").asInt();
	}

	static List<String> unpaidLogs() throws SQLException {
		String all = ProductsApiTest.one(f, "SELECT coalesce(string_agg(summary, ';' ORDER BY created_at, id), '') FROM operation_logs "
				+ "WHERE action = 'settings.update' AND summary LIKE '%order.exchange_unpaid_days%'");
		return all.isEmpty() ? List.of() : List.of(all.split(";"));
	}

	/** 정수 1~365(기본 14 — 행이 없을 때). 빠지면 그대로, 교차 검사 없음. 같은 값은 기록하지 않는다. SQL 로 깨진 값은 GET 500. */
	@Test
	void P3H2_13_차액_미납_일수는_설정_없음_14_0_366_소수_422_바뀐_키만_기록() throws Exception {
		assertThat(unpaidDays()).isEqualTo(14);
		assertThat(stored()).isEmpty();
		for (String bad : List.of("0", "366", "1.5", "-1", "1e400")) {
			JsonNode e = errors(admin.post(PATH, with("order_exchange_unpaid_days", bad)));
			assertThat(e.get("order_exchange_unpaid_days").asString()).as(bad).isEqualTo("1 이상 365 이하의 정수");
			assertThat(e.properties()).as(bad).hasSize(1);
		}
		assertThat(stored()).isEmpty();
		// 배송 칸 행을 먼저 — 첫 저장의 요약에 배송 칸이 섞이지 않게(P3F_12 꼴)
		noContent(admin.post(PATH, policy("0", "0")));
		int base = unpaidLogs().size();
		for (String v : List.of("1", "365", "365")) {
			noContent(admin.post(PATH, with("order_exchange_unpaid_days", v)));
			assertThat(unpaidDays()).as(v).isEqualTo(Integer.parseInt(v));
		}
		noContent(admin.post(PATH, with("order_exchange_unpaid_days", "null")));
		noContent(admin.post(PATH, with("order_return_days", "3")));
		assertThat(unpaidDays()).isEqualTo(365);
		assertThat(stored()).isEqualTo("order.exchange_unpaid_days=365,order.return_days=3");
		assertThat(unpaidLogs().subList(base, unpaidLogs().size())).containsExactly("order.exchange_unpaid_days=1",
				"order.exchange_unpaid_days=365");
		for (String broken : List.of("0", "366", "x")) {
			f.sql("UPDATE settings SET value = ? WHERE key = 'order.exchange_unpaid_days'", broken);
			assertThat(admin.get(PATH).statusCode()).as(broken).isEqualTo(500);
		}
	}

	/** 검토 M-3: GET 은 교차 검사 없는 읽기다 — SQL 로 자동 확정 5·반품 7 을 넣어도 200. 범위가 깨진 반품 칸은 500. */
	@Test
	void P3H_12_SQL_로_교차_검사를_어긴_값도_GET_은_200() throws Exception {
		f.sql("INSERT INTO settings (key, value) VALUES ('order.auto_confirm_days', '5'), ('order.return_days', '7')");
		assertThat(returns()).isEqualTo("5|7|deduct|0");
		for (String[] broken : List.of(new String[] { "order.return_days", "0" }, new String[] { "order.return_days", "90" },
				new String[] { "order.return_days", "x" }, new String[] { "order.return_fee_policy", "free" },
				new String[] { "order.return_fee_amount", "-1" }, new String[] { "order.return_fee_amount", "2000000001" })) {
			f.sql("DELETE FROM settings WHERE key LIKE 'order.return_%'");
			f.sql("INSERT INTO settings (key, value) VALUES (?, ?)", broken[0], broken[1]);
			HttpResponse<String> r = admin.get(PATH);
			assertThat(r.statusCode()).as(broken[0] + "=" + broken[1] + " " + r.body()).isEqualTo(500);
		}
	}
}
