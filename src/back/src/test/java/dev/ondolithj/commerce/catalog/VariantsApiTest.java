package dev.ondolithj.commerce.catalog;

import static dev.ondolithj.commerce.catalog.ProductsApiTest.LIST;
import static dev.ondolithj.commerce.catalog.ProductsApiTest.NOT_FOUND;
import static dev.ondolithj.commerce.catalog.ProductsApiTest.UNIT;
import static dev.ondolithj.commerce.catalog.ProductsApiTest.fieldError;
import static dev.ondolithj.commerce.catalog.ProductsApiTest.input;
import static dev.ondolithj.commerce.catalog.ProductsApiTest.json;
import static dev.ondolithj.commerce.catalog.ProductsApiTest.noContent;
import static dev.ondolithj.commerce.catalog.ProductsApiTest.refused;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.text.Normalizer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * A-503 옵션 저장·조합 저장(3-A2 스펙 2.2·2.3, P3A2-7~13). shop 으로 띄운다. 스프링 애너테이션을 달지 않는다(ProductsApiTest 와 같다).
 */
class VariantsApiTest {

	static final String ROWS = "조합이 상품마다 2,000개를 넘습니다. 옵션을 줄이거나 새 상품으로 만드세요";

	static final AtomicInteger SEQ = new AtomicInteger();

	static AuthFixture f;

	static TestHttp admin;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 앱 연결의 잠금 대기에 상한을 둔다 — 잠금이 잘못되면 멈추지 않고 실패한다
		f.startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		admin = login("admin");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@AfterEach
	void clear() throws SQLException {
		f.sql("TRUNCATE products, categories CASCADE");
	}

	static TestHttp login(String role) throws Exception {
		String email = "p3a2-v" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, role);
		return f.loginAs(email);
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	static long count(String sql, Object... params) throws SQLException {
		return Long.parseLong(one(sql, params));
	}

	static UUID product(String slug, int basePrice) throws SQLException {
		return ProductsApiTest.product(f, slug, basePrice, false);
	}

	/** 그 상품의 조합 하나(option_values 가 같은 것). */
	static UUID variant(UUID product, String optionValuesJson) throws SQLException {
		return UUID.fromString(one("SELECT id FROM product_variants WHERE product_id = ? AND option_values = ?::jsonb", product,
				optionValuesJson));
	}

	/** {"options":[{name, values}…]} — 이름·값 짝을 차례대로. */
	@SafeVarargs
	static String options(Map.Entry<String, List<String>>... groups) {
		List<Map<String, Object>> list = new ArrayList<>();
		for (Map.Entry<String, List<String>> g : groups) {
			list.add(Map.of("name", g.getKey(), "values", g.getValue()));
		}
		return json.writeValueAsString(Map.of("options", list));
	}

	static Map.Entry<String, List<String>> group(String name, String... values) {
		return Map.entry(name, List.of(values));
	}

	static HttpResponse<String> saveOptions(TestHttp http, UUID product, String body) throws Exception {
		return http.post(LIST + "/" + product + "/options", body);
	}

	/** 조합 한 행: 기본은 차액 0·판매 중, more 로 칸을 더하거나 바꾼다(null 값은 JSON null). */
	static Map<String, Object> edit(UUID id, Object... more) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("id", id);
		m.put("price_delta", 0);
		m.put("hidden", false);
		for (int i = 0; i < more.length; i += 2) {
			m.put((String) more[i], more[i + 1]);
		}
		return m;
	}

	@SafeVarargs
	static String edits(Map<String, Object>... rows) {
		return json.writeValueAsString(Map.of("variants", List.of(rows)));
	}

	static HttpResponse<String> saveVariants(TestHttp http, UUID product, String body) throws Exception {
		return http.post(LIST + "/" + product + "/variants", body);
	}

	/** 그 상품의 옵션과 조합 전부(id 순) — 「아무것도 바뀌지 않았다」를 본다. */
	static String state(UUID product) throws SQLException {
		return one("SELECT (SELECT coalesce(string_agg(name || '=' || values::text, ';' ORDER BY sort_order), '') FROM product_options "
				+ "WHERE product_id = ?) || '#' || (SELECT string_agg(id || '|' || option_values::text || '|' || stock || '|' || price_delta "
				+ "|| '|' || is_visible || '|' || coalesce(sku, '-') || '|' || coalesce(barcode, '-'), ',' ORDER BY id) FROM product_variants "
				+ "WHERE product_id = ?)", product, product);
	}

	/** 조합 하나의 `stock|price_delta|is_visible|sku|barcode`. */
	static String row(UUID variant) throws SQLException {
		return one("SELECT stock || '|' || price_delta || '|' || is_visible || '|' || coalesce(sku, '-') || '|' || coalesce(barcode, '-') "
				+ "FROM product_variants WHERE id = ?", variant);
	}

	/** 그 대상의 작업 로그 요약, 남긴 순서. */
	static List<String> logs(UUID target, String action) throws SQLException {
		List<String> out = new ArrayList<>();
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT target_type || '|' || summary FROM operation_logs "
						+ "WHERE target_id = ? AND action = ? ORDER BY created_at, id")) {
			s.setString(1, target.toString());
			s.setString(2, action);
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					out.add(r.getString(1));
				}
			}
		}
		return out;
	}

	static long productLogs() throws SQLException {
		return count("SELECT count(*) FROM operation_logs WHERE action LIKE 'product.%'");
	}

	static void conflict(HttpResponse<String> r, String field, String detail) {
		refused(r, 409, detail);
		assertThat(json.readTree(r.body()).at("/errors/" + field).asString()).as(r.body()).isEqualTo(detail);
	}

	// ---- 옵션 ----

	@Test
	void P3A2_8_옵션_칸_검사는_422_이고_아무것도_쓰지_않는다() throws Exception {
		UUID p = product("p3a2-o8", 0);
		String before = state(p);
		fieldError(saveOptions(admin, p, options(group("a", "1"), group("b", "1"), group("c", "1"), group("d", "1"))), "options",
				"옵션 그룹은 3개까지입니다");
		String[] twelve = IntStream.range(0, 12).mapToObj(i -> "v" + i).toArray(String[]::new);
		String[] fortyTwo = IntStream.range(0, 42).mapToObj(i -> "w" + i).toArray(String[]::new);
		fieldError(saveOptions(admin, p, options(group("색상", twelve), group("사이즈", fortyTwo))), "options", "조합이 500개를 넘습니다");
		String nfd = Normalizer.normalize("빨강", Normalizer.Form.NFD);
		assertThat(nfd).isNotEqualTo("빨강");
		fieldError(saveOptions(admin, p, options(group("색상", "빨강", nfd))), "options", "한 그룹에 같은 값이 있습니다");
		assertThat(state(p)).isEqualTo(before);
		noContent(saveOptions(admin, p, options(group("색상", "빨강"))));
		String saved = state(p);
		fieldError(saveOptions(admin, p, options()), "options", "옵션 그룹이 있는 상품은 옵션을 비울 수 없습니다");
		assertThat(state(p)).isEqualTo(saved);
		refused(saveOptions(admin, UUID.randomUUID(), options()), 404, NOT_FOUND);
	}

	@Test
	void P3A2_9_2x2_를_넣으면_판매_중_넷이_생기고_빈_조합은_판매_중지() throws Exception {
		UUID p = product("p3a2-o9", 0);
		noContent(saveOptions(admin, p, options(group(" 색상 ", "빨강", " 파랑"), group("사이즈", "S", "M"))));
		assertThat(one("SELECT string_agg(name || '=' || values::text, ';' ORDER BY sort_order) FROM product_options WHERE product_id = ?", p))
			.isEqualTo("색상=[\"빨강\", \"파랑\"];사이즈=[\"S\", \"M\"]");
		assertThat(one("SELECT is_visible FROM product_variants WHERE product_id = ? AND option_values = '{}'", p)).isEqualTo("f");
		for (String color : List.of("빨강", "파랑")) {
			for (String size : List.of("S", "M")) {
				assertThat(row(variant(p, "{\"색상\": \"" + color + "\", \"사이즈\": \"" + size + "\"}"))).isEqualTo("0|0|true|-|-");
			}
		}
		assertThat(count("SELECT count(*) FROM product_variants WHERE product_id = ?", p)).isEqualTo(5);
	}

	@Test
	void P3A2_9_같은_저장을_다시_해도_id_와_재고가_같다() throws Exception {
		UUID p = product("p3a2-o9b", 0);
		String body = options(group("색상", "빨강", "파랑"), group("사이즈", "S", "M"));
		noContent(saveOptions(admin, p, body));
		f.sql("UPDATE product_variants SET stock = 7 WHERE product_id = ? AND option_values <> '{}'", p);
		String before = state(p);
		noContent(saveOptions(admin, p, body));
		assertThat(state(p)).isEqualTo(before);
	}

	@Test
	void P3A2_9_값을_빼면_그_조합이_판매_중지되고_다시_넣어도_그대로() throws Exception {
		UUID p = product("p3a2-o9c", 0);
		noContent(saveOptions(admin, p, options(group("색상", "빨강", "파랑"), group("사이즈", "S", "M"))));
		UUID blueS = variant(p, "{\"색상\": \"파랑\", \"사이즈\": \"S\"}");
		f.sql("UPDATE product_variants SET stock = 3 WHERE id = ?", blueS);
		noContent(saveOptions(admin, p, options(group("색상", "빨강"), group("사이즈", "S", "M"))));
		assertThat(row(blueS)).isEqualTo("3|0|false|-|-");
		assertThat(row(variant(p, "{\"색상\": \"파랑\", \"사이즈\": \"M\"}"))).isEqualTo("0|0|false|-|-");
		assertThat(count("SELECT count(*) FROM product_variants WHERE product_id = ? AND is_visible", p)).isEqualTo(2);
		noContent(saveOptions(admin, p, options(group("색상", "빨강", "파랑"), group("사이즈", "S", "M"))));
		assertThat(row(blueS)).isEqualTo("3|0|false|-|-");
		assertThat(count("SELECT count(*) FROM product_variants WHERE product_id = ? AND is_visible", p)).isEqualTo(2);
		assertThat(count("SELECT count(*) FROM product_variants WHERE product_id = ?", p)).isEqualTo(5);
	}

	@Test
	void P3A2_9_그룹_이름을_바꾸면_옛_조합은_판매_중지_새_조합은_재고_0() throws Exception {
		UUID p = product("p3a2-o9d", 0);
		noContent(saveOptions(admin, p, options(group("색상", "빨강", "파랑"), group("사이즈", "S", "M"))));
		f.sql("UPDATE product_variants SET stock = 5 WHERE product_id = ? AND is_visible", p);
		noContent(saveOptions(admin, p, options(group("컬러", "빨강", "파랑"), group("사이즈", "S", "M"))));
		assertThat(count("SELECT count(*) FROM product_variants WHERE product_id = ? AND option_values ->> '색상' IS NOT NULL AND NOT is_visible "
				+ "AND stock = 5", p)).isEqualTo(4);
		assertThat(count("SELECT count(*) FROM product_variants WHERE product_id = ? AND option_values ->> '컬러' IS NOT NULL AND is_visible "
				+ "AND stock = 0", p)).isEqualTo(4);
		assertThat(count("SELECT count(*) FROM product_variants WHERE product_id = ?", p)).isEqualTo(9);
	}

	@Test
	void P3A2_9_조합_행이_2000_을_넘는_옵션_저장은_422_이고_아무것도_바뀌지_않는다() throws Exception {
		String[] colors = IntStream.range(0, 50).mapToObj(i -> "c" + i).toArray(String[]::new);
		String[] sizes = IntStream.range(0, 10).mapToObj(i -> "s" + i).toArray(String[]::new);
		String body = options(group("색상", colors), group("사이즈", sizes));
		// 행 수는 {} 를 포함한 총수다
		UUID p = product("p3a2-o9e", 0);
		f.sql("INSERT INTO product_variants (product_id, option_values) SELECT ?, jsonb_build_object('x', g::text) "
				+ "FROM generate_series(1, 1499) g", p);
		assertThat(count("SELECT count(*) FROM product_variants WHERE product_id = ?", p)).isEqualTo(1500);
		noContent(saveOptions(admin, p, body));
		assertThat(count("SELECT count(*) FROM product_variants WHERE product_id = ?", p)).isEqualTo(2000);

		UUID q = product("p3a2-o9f", 0);
		f.sql("INSERT INTO product_variants (product_id, option_values) SELECT ?, jsonb_build_object('x', g::text) "
				+ "FROM generate_series(1, 1500) g", q);
		String before = state(q);
		fieldError(saveOptions(admin, q, body), "options", ROWS);
		assertThat(state(q)).isEqualTo(before);
		assertThat(count("SELECT count(*) FROM product_variants WHERE product_id = ? AND is_visible", q)).isEqualTo(1501);
	}

	// ---- 조합 ----

	@Test
	void P3A2_10_재고는_증감이고_모자라면_422_이며_같은_요청의_다른_행도_그대로() throws Exception {
		UUID p = product("p3a2-v10", 0);
		noContent(saveOptions(admin, p, options(group("색상", "빨강", "파랑"))));
		UUID red = variant(p, "{\"색상\": \"빨강\"}");
		UUID blue = variant(p, "{\"색상\": \"파랑\"}");
		noContent(saveVariants(admin, p, edits(edit(red, "stock_delta", 5), edit(blue, "stock_delta", 5))));
		assertThat(row(red)).isEqualTo("5|0|true|-|-");
		HttpResponse<String> r = saveVariants(admin, p, edits(edit(red, "stock_delta", 1), edit(blue, "stock_delta", -6)));
		fieldError(r, "variants." + blue + ".stock_delta", "재고가 부족합니다. 현재 재고: 5");
		assertThat(json.readTree(r.body()).get("errors").size()).isEqualTo(1);
		assertThat(row(red)).isEqualTo("5|0|true|-|-");
		assertThat(row(blue)).isEqualTo("5|0|true|-|-");
		fieldError(saveVariants(admin, p, edits(edit(red, "stock_delta", Integer.MAX_VALUE))), "variants." + red + ".stock_delta",
				"재고가 너무 큽니다");
		noContent(saveVariants(admin, p, edits(edit(red, "stock_delta", -5))));
		assertThat(row(red)).isEqualTo("0|0|true|-|-");
	}

	@Test
	void P3A2_10_stock_칸이_실리면_null_이어도_422() throws Exception {
		UUID p = product("p3a2-v10s", 0);
		UUID v = variant(p, "{}");
		String message = "재고는 조정값으로만 바꿀 수 있습니다";
		fieldError(saveVariants(admin, p, edits(edit(v, "stock", 5))), "variants." + v + ".stock", message);
		fieldError(saveVariants(admin, p, edits(edit(v, "stock", null))), "variants." + v + ".stock", message);
		assertThat(row(v)).isEqualTo("0|0|true|-|-");
		// 빠진 칸은 실린 것이 아니다
		noContent(saveVariants(admin, p, edits(edit(v, "stock_delta", 2))));
		assertThat(row(v)).isEqualTo("2|0|true|-|-");
	}

	@Test
	void P3A2_10_stock_delta_의_소수와_1e400_은_422_이고_null_은_0() throws Exception {
		UUID p = product("p3a2-v10d", 0);
		UUID v = variant(p, "{}");
		f.sql("UPDATE product_variants SET stock = 3 WHERE id = ?", v);
		String raw = "{\"variants\":[{\"id\":\"" + v + "\",\"price_delta\":0,\"hidden\":false,\"stock_delta\":%s}]}";
		for (String bad : List.of("1.5", "1e400")) {
			fieldError(saveVariants(admin, p, raw.formatted(bad)), "variants." + v + ".stock_delta", "정수로 입력하세요");
		}
		assertThat(row(v)).isEqualTo("3|0|true|-|-");
		noContent(saveVariants(admin, p, raw.formatted("null")));
		assertThat(row(v)).isEqualTo("3|0|true|-|-");
	}

	@Test
	void P3A2_10_SKU_바코드는_앞뒤_공백을_떼고_빈_값은_NULL_이며_겹치면_409() throws Exception {
		UUID p = product("p3a2-v10k", 0);
		UUID v = variant(p, "{}");
		UUID q = product("p3a2-v10k2", 0);
		f.sql("UPDATE product_variants SET sku = 'SKU-T9', barcode = '880-T9' WHERE product_id = ?", q);
		noContent(saveVariants(admin, p, edits(edit(v, "sku", " SKU-T1 ", "barcode", "   "))));
		assertThat(row(v)).isEqualTo("0|0|true|SKU-T1|-");
		fieldError(saveVariants(admin, p, edits(edit(v, "sku", "a".repeat(65)))), "variants." + v + ".sku", "64자 이하");
		fieldError(saveVariants(admin, p, edits(edit(v, "barcode", "a\u0001"))), "variants." + v + ".barcode", "쓸 수 없는 문자가 있습니다");
		conflict(saveVariants(admin, p, edits(edit(v, "sku", "SKU-T1", "barcode", "880-T9"))), "variants." + v + ".barcode",
				"이미 쓰이는 바코드입니다");
		conflict(saveVariants(admin, p, edits(edit(v, "sku", "SKU-T9"))), "variants." + v + ".sku", "이미 쓰이는 SKU 입니다");
		assertThat(row(v)).isEqualTo("0|0|true|SKU-T1|-");
		noContent(saveVariants(admin, p, edits(edit(v, "sku", ""))));
		assertThat(row(v)).isEqualTo("0|0|true|-|-");
	}

	@Test
	void P3A2_10_SKU_를_맞바꾸면_409_이고_두_행이_그대로() throws Exception {
		UUID p = product("p3a2-v10w", 0);
		noContent(saveOptions(admin, p, options(group("색상", "빨강", "파랑"))));
		UUID red = variant(p, "{\"색상\": \"빨강\"}");
		UUID blue = variant(p, "{\"색상\": \"파랑\"}");
		noContent(saveVariants(admin, p, edits(edit(red, "sku", "SKU-TA"), edit(blue, "sku", "SKU-TB"))));
		HttpResponse<String> r = saveVariants(admin, p, edits(edit(red, "sku", "SKU-TB"), edit(blue, "sku", "SKU-TA")));
		refused(r, 409, "이미 쓰이는 SKU 입니다");
		assertThat(row(red)).isEqualTo("0|0|true|SKU-TA|-");
		assertThat(row(blue)).isEqualTo("0|0|true|SKU-TB|-");
	}

	@Test
	void P3A2_10_다른_상품의_조합_id_는_404() throws Exception {
		UUID p = product("p3a2-v10o", 0);
		UUID mine = variant(p, "{}");
		UUID q = product("p3a2-v10o2", 0);
		UUID theirs = variant(q, "{}");
		refused(saveVariants(admin, p, edits(edit(theirs, "stock_delta", 4))), 404, NOT_FOUND);
		refused(saveVariants(admin, p, edits(edit(mine, "stock_delta", 4), edit(theirs, "stock_delta", 4))), 404, NOT_FOUND);
		refused(saveVariants(admin, UUID.randomUUID(), edits(edit(mine, "stock_delta", 4))), 404, NOT_FOUND);
		assertThat(row(mine)).isEqualTo("0|0|true|-|-");
		assertThat(row(theirs)).isEqualTo("0|0|true|-|-");
	}

	@Test
	void P3A2_10_판매_중_단가가_0_아래면_422() throws Exception {
		UUID p = product("p3a2-v10u", 1000);
		UUID v = variant(p, "{}");
		fieldError(saveVariants(admin, p, edits(edit(v, "price_delta", -1001))), "variants." + v + ".price_delta", UNIT);
		fieldError(saveVariants(admin, p, edits(edit(v, "price_delta", 1_999_999_001))), "variants." + v + ".price_delta", UNIT);
		assertThat(row(v)).isEqualTo("0|0|true|-|-");
		noContent(saveVariants(admin, p, edits(edit(v, "price_delta", -1001, "hidden", true))));
		assertThat(row(v)).isEqualTo("0|-1001|false|-|-");
		noContent(saveVariants(admin, p, edits(edit(v, "price_delta", -1000))));
		assertThat(row(v)).isEqualTo("0|-1000|true|-|-");
		fieldError(saveVariants(admin, p, edits(edit(v, "price_delta", 2_000_000_001))), "variants." + v + ".price_delta");
		fieldError(saveVariants(admin, p, edits(edit(v, "price_delta", 1.5))), "variants." + v + ".price_delta", "정수로 입력하세요");
	}

	@Test
	void P3A2_10_옵션에서_빠진_조합을_판매_중으로_되돌리면_422_재고와_SKU_는_고칠_수_있다() throws Exception {
		UUID p = product("p3a2-v10r", 0);
		UUID empty = variant(p, "{}");
		noContent(saveOptions(admin, p, options(group("색상", "빨강"))));
		fieldError(saveVariants(admin, p, edits(edit(empty))), "variants." + empty + ".hidden",
				"옵션에서 빠진 조합은 판매를 다시 열 수 없습니다");
		assertThat(row(empty)).isEqualTo("0|0|false|-|-");
		noContent(saveVariants(admin, p, edits(edit(empty, "hidden", true, "stock_delta", 2, "sku", "SKU-T3"))));
		assertThat(row(empty)).isEqualTo("2|0|false|SKU-T3|-");
	}

	@Test
	void P3A2_10_행_501개_같은_id_두_번_hidden_빠짐은_422() throws Exception {
		UUID p = product("p3a2-v10n", 0);
		UUID v = variant(p, "{}");
		List<Map<String, Object>> many = new ArrayList<>();
		for (int i = 0; i < 501; i++) {
			many.add(edit(UUID.randomUUID()));
		}
		fieldError(saveVariants(admin, p, json.writeValueAsString(Map.of("variants", many))), "variants", "조합은 한 번에 1~500개입니다");
		fieldError(saveVariants(admin, p, "{\"variants\":[]}"), "variants", "조합은 한 번에 1~500개입니다");
		fieldError(saveVariants(admin, p, "{}"), "variants", "조합은 한 번에 1~500개입니다");
		fieldError(saveVariants(admin, p, edits(edit(v), edit(v, "stock_delta", 1))), "variants", "같은 조합이 두 번 있습니다");
		fieldError(saveVariants(admin, p, edits(edit(v, "hidden", null))), "variants." + v + ".hidden", "필수입니다");
		fieldError(saveVariants(admin, p, edits(edit(v, "price_delta", null))), "variants." + v + ".price_delta", "필수입니다");
		// 스펙이 말하지 않는 꼴 — 500 이 아니라 422 다
		fieldError(saveVariants(admin, p, "{\"variants\":[null]}"), "variants", "조합 id 가 없는 행이 있습니다");
		fieldError(saveVariants(admin, p, edits(edit(null))), "variants", "조합 id 가 없는 행이 있습니다");
		assertThat(row(v)).isEqualTo("0|0|true|-|-");
	}

	// ---- 경쟁·잠금 ----

	/** 판매 흉내: 원시 연결이 조합을 쥔 채 −3 한다. 두 +5 는 그 행에서 기다렸다가 커밋된 값 위에 더한다(10 − 3 + 10). */
	@Test
	@Timeout(90)
	void P3A2_11_원시_연결이_조합을_쥔_동안_더하기_둘과_판매_차감이_모두_반영된다() throws Exception {
		UUID p = product("p3a2-race", 0);
		UUID v = variant(p, "{}");
		f.sql("UPDATE product_variants SET stock = 10 WHERE id = ?", v);
		String plus = edits(edit(v, "stock_delta", 5));
		List<CompletableFuture<HttpResponse<String>>> sent;
		try (Connection raw = f.db()) {
			raw.setAutoCommit(false);
			try (Statement s = raw.createStatement()) {
				s.execute("SET lock_timeout = '20s'");
			}
			try (PreparedStatement s = raw.prepareStatement("SELECT 1 FROM product_variants WHERE id = ? FOR NO KEY UPDATE")) {
				s.setObject(1, v);
				s.executeQuery().close();
			}
			sent = List.of(admin.postAsync(LIST + "/" + p + "/variants", plus, Duration.ofSeconds(60)),
					admin.postAsync(LIST + "/" + p + "/variants", plus, Duration.ofSeconds(60)));
			f.awaitLockWaiters(2);
			try (PreparedStatement s = raw.prepareStatement("UPDATE product_variants SET stock = stock - 3 WHERE id = ?")) {
				s.setObject(1, v);
				s.executeUpdate();
			}
			raw.commit();
		}
		for (CompletableFuture<HttpResponse<String>> r : sent) {
			noContent(r.get(60, TimeUnit.SECONDS));
		}
		assertThat(one("SELECT stock FROM product_variants WHERE id = ?", v)).isEqualTo("17");
	}

	/** 원시 연결이 상품 행을 FOR UPDATE 로 쥐고 그 트랜잭션 id 를 돌려준다. */
	static String holdProduct(Connection raw, UUID product) throws SQLException {
		raw.setAutoCommit(false);
		try (PreparedStatement s = raw.prepareStatement("SELECT 1 FROM products WHERE id = ? FOR UPDATE")) {
			s.setObject(1, product);
			s.executeQuery().close();
		}
		try (Statement s = raw.createStatement(); ResultSet r = s.executeQuery("SELECT pg_current_xact_id()::text")) {
			r.next();
			return r.getString(1);
		}
	}

	/** products 의 튜플 잠금이나 그 트랜잭션 id 를 기다리는 연결 수. 첫 대기자는 쥔 트랜잭션 id 를, 나머지는 튜플을 기다린다. */
	static long productWaiters(String xid) throws SQLException {
		return count("SELECT count(DISTINCT pid) FROM pg_locks WHERE NOT granted AND ((locktype = 'tuple' "
				+ "AND relation = 'products'::regclass) OR (locktype = 'transactionid' AND transactionid::text = ?))", xid);
	}

	@Test
	@Timeout(90)
	void P3A2_13_상품_행을_쥔_동안_고치기_옵션_조합_저장이_상품_행에서_기다린다() throws Exception {
		UUID p = product("p3a2-lock", 0);
		UUID v = variant(p, "{}");
		List<CompletableFuture<HttpResponse<String>>> sent;
		try (Connection raw = f.db()) {
			String xid = holdProduct(raw, p);
			sent = List.of(admin.postAsync(LIST + "/" + p, input("p3a2-lock"), Duration.ofSeconds(60)),
					admin.postAsync(LIST + "/" + p + "/options", options(), Duration.ofSeconds(60)),
					admin.postAsync(LIST + "/" + p + "/variants", edits(edit(v, "stock_delta", 1)), Duration.ofSeconds(60)));
			f.awaitLockWaiters(3);
			assertThat(productWaiters(xid)).isEqualTo(3);
			assertThat(count("SELECT count(DISTINCT pid) FROM pg_locks WHERE NOT granted")).isEqualTo(3);
			raw.commit();
		}
		for (CompletableFuture<HttpResponse<String>> r : sent) {
			noContent(r.get(60, TimeUnit.SECONDS));
		}
		assertThat(row(v)).isEqualTo("1|0|true|-|-");
	}

	/** 고치기가 잠금 앞에서 차액을 읽으면 둘 다 지나 단가가 −100 이 된다(V11). */
	@Test
	@Timeout(90)
	void P3A2_13_조합_저장이_먼저_기다리고_고치기가_둘째면_고치기는_422_이고_단가가_0_이상이다() throws Exception {
		UUID p = product("p3a2-unit-race", 1000);
		UUID v = variant(p, "{}");
		CompletableFuture<HttpResponse<String>> variants;
		CompletableFuture<HttpResponse<String>> update;
		try (Connection raw = f.db()) {
			holdProduct(raw, p);
			variants = admin.postAsync(LIST + "/" + p + "/variants", edits(edit(v, "price_delta", -500)), Duration.ofSeconds(60));
			f.awaitLockWaiters(1);
			update = admin.postAsync(LIST + "/" + p, input("p3a2-unit-race", "base_price", 400), Duration.ofSeconds(60));
			f.awaitLockWaiters(2);
			raw.commit();
		}
		noContent(variants.get(60, TimeUnit.SECONDS));
		fieldError(update.get(60, TimeUnit.SECONDS), "base_price", UNIT);
		assertThat(one("SELECT base_price FROM products WHERE id = ?", p)).isEqualTo("1000");
		assertThat(row(v)).isEqualTo("0|-500|true|-|-");
	}

	// ---- 기록 ----

	@Test
	void P3A2_7_옵션_조합_성공마다_행이_남고_거절은_행이_없다() throws Exception {
		TestHttp operator = login("operator");
		UUID p = product("p3a2-vlog", 0);
		noContent(saveOptions(operator, p, options(group("색상", "빨강"), group("사이즈", "S"))));
		assertThat(logs(p, "product.options")).containsExactly("product|p3a2-vlog 색상,사이즈");
		UUID v = variant(p, "{\"색상\": \"빨강\", \"사이즈\": \"S\"}");
		long before = productLogs();
		fieldError(saveOptions(operator, p, options(group("a", "1"), group("b", "1"), group("c", "1"), group("d", "1"))), "options");
		fieldError(saveOptions(operator, p, options()), "options");
		refused(saveOptions(operator, UUID.randomUUID(), options()), 404, NOT_FOUND);
		fieldError(saveVariants(operator, p, edits(edit(v, "stock_delta", -1))), "variants." + v + ".stock_delta");
		refused(saveVariants(operator, p, edits(edit(UUID.randomUUID()))), 404, NOT_FOUND);
		f.sql("UPDATE product_variants SET sku = 'SKU-TX' WHERE product_id = ? AND option_values = '{}'", p);
		refused(saveVariants(operator, p, edits(edit(v, "sku", "SKU-TX"))), 409, "이미 쓰이는 SKU 입니다");
		assertThat(productLogs()).isEqualTo(before);
	}

	@Test
	void P3A2_12_재고_조정_요약에_증감과_결과가_있고_SKU_값은_없다() throws Exception {
		UUID p = product("p3a2-sum", 0);
		UUID v = variant(p, "{}");
		noContent(saveVariants(admin, p, edits(edit(v, "stock_delta", 5))));
		noContent(saveVariants(admin, p, edits(edit(v, "sku", "SKU-T7"))));
		long before = productLogs();
		noContent(saveVariants(admin, p, edits(edit(v, "sku", "SKU-T7", "stock_delta", 0))));
		assertThat(productLogs()).isEqualTo(before);
		noContent(saveVariants(admin, p, edits(edit(v, "sku", "SKU-T7", "price_delta", 100, "stock_delta", -2, "hidden", true))));
		assertThat(logs(v, "product.variant_update")).containsExactly("product_variant|p3a2-sum 옵션 없음 stock=+5→5",
				"product_variant|p3a2-sum 옵션 없음 sku", "product_variant|p3a2-sum 옵션 없음 price_delta=0→100,stock=-2→3,hidden=false→true");

		UUID q = product("p3a2-sum2", 0);
		noContent(saveOptions(admin, q, options(group("색상", "빨강"), group("사이즈", "S"))));
		UUID redS = variant(q, "{\"색상\": \"빨강\", \"사이즈\": \"S\"}");
		noContent(saveVariants(admin, q, edits(edit(redS, "stock_delta", 1, "barcode", "880-T7"))));
		assertThat(logs(redS, "product.variant_update")).containsExactly("product_variant|p3a2-sum2 빨강 / S barcode,stock=+1→1");
		assertThat(count("SELECT count(*) FROM operation_logs WHERE summary LIKE '%SKU-T7%' OR summary LIKE '%880-T7%'")).isZero();
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void P3A2_12_조합_기록이_실패하면_500_이고_재고와_차액이_그대로이며_출력에_이메일이_없다(CapturedOutput out) throws Exception {
		String email = "p3a2-vtrigger@ondolith.test";
		f.user(email, "operator");
		TestHttp http = f.loginAs(email);
		UUID p = product("p3a2-vfail", 0);
		UUID v = variant(p, "{}");
		String body = edits(edit(v, "stock_delta", 5, "price_delta", 100));
		f.sql("CREATE FUNCTION p3a2_vfail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION '%', NEW.actor_email; END $$");
		try {
			f.sql("CREATE TRIGGER p3a2_vfail BEFORE INSERT ON operation_logs FOR EACH ROW WHEN (NEW.action = 'product.variant_update') "
					+ "EXECUTE FUNCTION p3a2_vfail()");
			HttpResponse<String> r = saveVariants(http, p, body);
			assertThat(r.statusCode()).as(r.body()).isEqualTo(500);
			assertThat(r.body()).doesNotContain(email);
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS p3a2_vfail ON operation_logs");
			f.sql("DROP FUNCTION IF EXISTS p3a2_vfail()");
		}
		assertThat(row(v)).isEqualTo("0|0|true|-|-");
		assertThat(out.getAll()).contains("작업 로그를 남기지 못했습니다: 동작=product.variant_update SQLState=P0001");
		assertThat(out.getAll()).doesNotContain(email);
		noContent(saveVariants(http, p, body));
		assertThat(row(v)).isEqualTo("5|100|true|-|-");
	}

	@Test
	void P3A2_12_옵션_기록이_실패해도_204_이고_조합이_바뀐다() throws Exception {
		UUID p = product("p3a2-ofail", 0);
		f.sql("CREATE FUNCTION p3a2_ofail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION '%', NEW.actor_email; END $$");
		try {
			f.sql("CREATE TRIGGER p3a2_ofail BEFORE INSERT ON operation_logs FOR EACH ROW WHEN (NEW.action = 'product.options') "
					+ "EXECUTE FUNCTION p3a2_ofail()");
			noContent(saveOptions(admin, p, options(group("색상", "빨강"))));
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS p3a2_ofail ON operation_logs");
			f.sql("DROP FUNCTION IF EXISTS p3a2_ofail()");
		}
		assertThat(row(variant(p, "{\"색상\": \"빨강\"}"))).isEqualTo("0|0|true|-|-");
		assertThat(one("SELECT is_visible FROM product_variants WHERE product_id = ? AND option_values = '{}'", p)).isEqualTo("f");
		assertThat(logs(p, "product.options")).isEmpty();
	}
}
