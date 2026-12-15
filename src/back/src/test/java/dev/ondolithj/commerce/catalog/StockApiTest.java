package dev.ondolithj.commerce.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.ResultMetadataType;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.payment.RefundFixture;
import dev.ondolithj.commerce.payment.RefundFixture.DiffPending;
import dev.ondolithj.commerce.payment.RefundFixture.Line;
import dev.ondolithj.commerce.payment.RefundFixture.Placed;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-513 QR 라벨·A-517 재고 목록·A-514 입고·A-515 조사(3-I 스펙 PI-2~7·9·11, P3I-1·2·4·5·6·9·10·12). shop 으로 띄운다.
 * 이 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다 — shop 컨텍스트의 CommerceModule 이 시험 클래스패스까지 스캔한다.
 */
public class StockApiTest {

	static final String LABELS = "/api/admin/shop/products/%s/labels";

	static final String STOCK = "/api/admin/shop/stock";

	static final String RECEIVE = STOCK + "/receive";

	static final String COUNT = STOCK + "/count";

	static final String CHANGED = "재고가 방금 바뀌었습니다. 다시 세어 실측을 넣으세요";

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	/** 라벨 path 의 한 조각: 검은 모듈의 가로 연속 하나(스펙 PI-3). */
	static final Pattern RUN = Pattern.compile("M(\\d+) (\\d+)h(\\d+)v1h-\\3z");

	static AuthFixture f;

	/** superuser·editor(product.* 없음)·product.view 만 받은 역할. */
	static TestHttp admin;

	static TestHttp editor;

	static TestHttp viewer;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 질의 수를 세려고 pg_stat_statements 를 올린다(ProductsApiTest 와 같다)
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		// 앱 연결의 잠금 대기에 상한을 둔다 — 잠금이 잘못되면 멈추지 않고 실패한다
		f.startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		f.sql("CREATE EXTENSION pg_stat_statements");
		// @AdminPermission 은 admin.access 와 그 권한을 함께 요구한다
		f.sql("INSERT INTO roles (key, name) VALUES ('p3i_viewer', '시험')");
		f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
				+ "WHERE r.key = 'p3i_viewer' AND p.key IN ('admin.access', 'product.view')");
		admin = login("admin");
		editor = login("editor");
		viewer = login("p3i_viewer");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	/** CASCADE 가 조합·옵션·주문·교환·송장 행을 함께 지운다. 작업 로그는 TRUNCATE 가 막혀 있어(V3) 조합 id 로 가려 센다. */
	@AfterEach
	void clear() throws SQLException {
		f.sql("TRUNCATE orders, products CASCADE");
	}

	static TestHttp login(String role) throws Exception {
		String email = "p3i-" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, role);
		return f.loginAs(email);
	}

	/** SQL 로 조합 한 행. 옵션 값은 SEQ 로 겹치지 않게 만든다(UNIQUE (product_id, option_values)). */
	static UUID variant(AuthFixture f, UUID productId, String sku, String barcode, int stock, boolean visible)
			throws SQLException {
		return UUID.fromString(ProductsApiTest.one(f,
				"INSERT INTO product_variants (product_id, option_values, sku, barcode, stock, is_visible, created_at) "
						+ "VALUES (?, jsonb_build_object('번호', ?), ?, ?, ?, ?, clock_timestamp()) RETURNING id",
				productId, "v" + SEQ.incrementAndGet(), sku, barcode, stock, visible));
	}

	/**
	 * 라벨의 size·path 만으로 격자를 되돌려 모듈당 4픽셀로 키우고 ZXing 으로 복호한다. path 는 RUN 의 빈틈 없는 반복이어야 한다 — 정수
	 * 좌표 밖의 글자가 섞이면 실패한다. 여백 모듈은 path 에 없으니 흰 바탕이 그대로 여백이다. 그린 그림이라 PURE_BARCODE 로 읽는다 — 힌트가
	 * 없으면 검출기가 무작위 UUID 5,000개 중 78개를 찾지 못했다(3-I Task 2 실측, TRY_HARDER 도 78).
	 */
	static Result decoded(JsonNode label) throws Exception {
		int size = label.get("size").asInt();
		String path = label.get("path").asString();
		boolean[][] dark = new boolean[size][size];
		Matcher m = RUN.matcher(path);
		int end = 0;
		while (m.find()) {
			assertThat(m.start()).as(path).isEqualTo(end);
			int x = Integer.parseInt(m.group(1));
			int y = Integer.parseInt(m.group(2));
			for (int i = 0; i < Integer.parseInt(m.group(3)); i++) {
				dark[y][x + i] = true;
			}
			end = m.end();
		}
		assertThat(end).as("path 가 끝까지 M{x} {y}h{w}v1h-{w}z 의 반복이다").isEqualTo(path.length());
		int scale = 4;
		int side = size * scale;
		int[] pixels = new int[side * side];
		for (int py = 0; py < side; py++) {
			for (int px = 0; px < side; px++) {
				pixels[py * side + px] = dark[py / scale][px / scale] ? 0xFF000000 : 0xFFFFFFFF;
			}
		}
		return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(side, side, pixels))),
				Map.of(DecodeHintType.PURE_BARCODE, Boolean.TRUE));
	}

	static JsonNode ok(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return json.readTree(r.body());
	}

	static List<String> texts(JsonNode items, String field) {
		List<String> out = new ArrayList<>();
		items.forEach(i -> out.add(i.get(field).asString()));
		return out;
	}

	static void fieldError(HttpResponse<String> r, String field) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
		assertThat(json.readTree(r.body()).at("/errors/" + field).isString()).as(r.body()).isTrue();
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	static UUID product(String slug) throws SQLException {
		return ProductsApiTest.product(f, slug, 0, true);
	}

	static int stock(UUID variant) throws SQLException {
		return Integer.parseInt(one("SELECT stock FROM product_variants WHERE id = ?", variant));
	}

	static String enc(String q) {
		return URLEncoder.encode(q, StandardCharsets.UTF_8);
	}

	static JsonNode list(String query) throws Exception {
		return ok(admin.get(STOCK + query));
	}

	/** 조합 id 로 찾은 한 행(정확 일치). */
	static JsonNode row(UUID variant) throws Exception {
		JsonNode items = list("?q=" + variant).get("items");
		assertThat(items).hasSize(1);
		return items.get(0);
	}

	static long outbound(UUID variant) throws Exception {
		return row(variant).get("outbound").asLong();
	}

	/** null 값을 싣는 본문(Map.of 는 null 을 받지 않는다). */
	static String body(Object... kv) {
		Map<String, Object> m = new LinkedHashMap<>();
		for (int i = 0; i < kv.length; i += 2) {
			m.put((String) kv[i], kv[i + 1]);
		}
		return json.writeValueAsString(m);
	}

	static HttpResponse<String> receive(TestHttp http, Object variant, Object quantity) throws Exception {
		return http.post(RECEIVE, body("variant_id", variant, "quantity", quantity));
	}

	static HttpResponse<String> count(TestHttp http, Object variant, Object counted, Object ledger, String memo) throws Exception {
		return http.post(COUNT, body("variant_id", variant, "counted", counted, "ledger", ledger, "memo", memo));
	}

	/** 그 조합의 재고 기록 요약(남긴 차례). */
	static List<String> logs(UUID variant) throws SQLException {
		return strings("SELECT summary FROM operation_logs WHERE action = 'product.variant_update' AND target_id = ? "
				+ "ORDER BY created_at, id", variant.toString());
	}

	static List<String> strings(String sql, Object... params) throws SQLException {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			List<String> out = new ArrayList<>();
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					out.add(r.getString(1));
				}
			}
			return out;
		}
	}

	/** 그 주문에 조합 variant 의 품목 한 줄을 SQL 로 더한다 — order_items.variant_id 는 UPDATE 로 바꿀 수 없다(V23 order_items_no_update_cols). */
	static UUID item(UUID orderId, UUID variant, int quantity) throws SQLException {
		return UUID.fromString(one("INSERT INTO order_items (order_id, product_id, variant_id, product_name, option_label, unit_price, "
				+ "quantity, discount_amount) SELECT ?, v.product_id, v.id, '시험 상품', '', 1000, ?, 0 FROM product_variants v WHERE v.id = ? "
				+ "RETURNING id", orderId, quantity, variant));
	}

	/** 원시 연결이 문장 하나를 돌리고 커밋하지 않은 채 돌려준다(잠금을 쥔다). OrderApiTest.hold 와 같다. */
	static Connection hold(String sql, Object... params) throws SQLException {
		Connection c = f.db();
		c.createStatement().execute("SET lock_timeout = '20s'");
		c.setAutoCommit(false);
		try (PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			s.execute();
		}
		return c;
	}

	/** 앱이 보낸 질의 중 like 에 맞는 것의 수(ProductsApiTest.reads 와 같은 몸 — 그쪽은 자기 fixture 를 본다). */
	static long reads(String like) throws SQLException {
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT coalesce(sum(calls), 0) FROM pg_stat_statements "
						+ "WHERE query ILIKE ? AND query NOT ILIKE '%pg_stat_statements%'")) {
			s.setString(1, like);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getLong(1);
			}
		}
	}

	/** 식별(EXACT)·행(ROWS)·옵션 그룹 — 목록 한 번이 보낸 질의 수. 옵션 패턴은 = ANY 와 = ? 둘 다에 맞는다. */
	static final List<String> LIST_QUERIES = List.of("%OR v.sku =%", "%cardinality(%", "%FROM product_options%");

	static Map<String, Long> listReads(String query) throws Exception {
		Map<String, Long> before = new HashMap<>();
		for (String q : LIST_QUERIES) {
			before.put(q, reads(q));
		}
		list(query);
		Map<String, Long> delta = new HashMap<>();
		for (String q : LIST_QUERIES) {
			delta.put(q, reads(q) - before.get(q));
		}
		return delta;
	}

	@Test
	void P3I_5_라벨을_복호하면_조합_id_ECC_M_size_37() throws Exception {
		UUID p = ProductsApiTest.product(f, "p3i-l1", 0, true);
		UUID first = UUID.fromString(ProductsApiTest.one(f, "SELECT id FROM product_variants WHERE product_id = ?", p));
		UUID second = variant(f, p, "p3i-l1-sku", "p3i-l1-bar", 3, true);
		JsonNode sheet = ok(admin.get(LABELS.formatted(p)));
		assertThat(sheet.get("product_name").asString()).isEqualTo("시험 상품");
		JsonNode labels = sheet.get("labels");
		assertThat(texts(labels, "variant_id")).containsExactly(first.toString(), second.toString());
		assertThat(labels.get(0).get("option_label").asString()).isEqualTo("옵션 없음");
		for (JsonNode label : labels) {
			assertThat(label.get("size").asInt()).isEqualTo(37);
			Result r = decoded(label);
			assertThat(r.getText()).isEqualTo(label.get("variant_id").asString());
			assertThat(r.getResultMetadata()).isNotNull();
			assertThat(r.getResultMetadata().get(ResultMetadataType.ERROR_CORRECTION_LEVEL)).isEqualTo("M");
		}
	}

	@Test
	void P3I_5_SKU_를_바꿔도_같은_QR_SKU_NULL_숨긴_조합_재고_0_도_라벨() throws Exception {
		// 숨긴 상품, 그 {} 조합은 SKU NULL·재고 0. 둘째 조합은 숨김·재고 0
		UUID p = ProductsApiTest.product(f, "p3i-l2", 0, false);
		UUID bare = UUID.fromString(ProductsApiTest.one(f, "SELECT id FROM product_variants WHERE product_id = ?", p));
		UUID hidden = variant(f, p, "p3i-l2-old", null, 0, false);
		JsonNode before = ok(admin.get(LABELS.formatted(p))).get("labels");
		assertThat(texts(before, "variant_id")).containsExactly(bare.toString(), hidden.toString());
		assertThat(before.get(0).get("sku").isNull()).as(before.toString()).isTrue();
		assertThat(decoded(before.get(0)).getText()).isEqualTo(bare.toString());
		JsonNode was = before.get(1);
		assertThat(was.get("sku").asString()).isEqualTo("p3i-l2-old");

		f.sql("UPDATE product_variants SET sku = 'p3i-l2-new' WHERE id = ?", hidden);
		JsonNode now = ok(admin.get(LABELS.formatted(p))).get("labels").get(1);
		assertThat(now.get("sku").asString()).isEqualTo("p3i-l2-new");
		assertThat(now.get("path").asString()).isEqualTo(was.get("path").asString());
		assertThat(decoded(now).getText()).isEqualTo(hidden.toString());
	}

	@Test
	void P3I_10_라벨_권한_product_view_없으면_403_없는_상품과_꼴_틀린_id_는_404() throws Exception {
		String path = LABELS.formatted(ProductsApiTest.product(f, "p3i-l3", 0, false));
		assertThat(f.http().get(path).statusCode()).as("익명").isEqualTo(401);
		assertThat(editor.get(path).statusCode()).as("editor").isEqualTo(403);
		ok(viewer.get(path));
		ok(admin.get(path));
		assertThat(admin.get(LABELS.formatted(UUID.randomUUID())).statusCode()).isEqualTo(404);
		assertThat(admin.get(LABELS.formatted("zz")).statusCode()).isEqualTo(404);
	}

	@Test
	void P3I_5_조합_2000_라벨이_모두_나온다() throws Exception {
		// product 가 넣은 {} 하나에 더해 상한(Options.MAX_ROWS)까지 채운다
		UUID p = ProductsApiTest.product(f, "p3i-l4", 0, true);
		f.sql("INSERT INTO product_variants (product_id, option_values) SELECT ?, jsonb_build_object('x', g::text) "
				+ "FROM generate_series(2, ?) g", p, Options.MAX_ROWS);
		long started = System.nanoTime();
		HttpResponse<String> r = admin.get(LABELS.formatted(p));
		long ms = (System.nanoTime() - started) / 1_000_000;
		JsonNode labels = ok(r).get("labels");
		assertThat(labels).hasSize(Options.MAX_ROWS);
		// 재기만 한다(스펙 5절 3)
		System.out.printf("P3I 라벨 2000: %d chars, %d ms%n", r.body().length(), ms);
	}

	// ── P3I-6 식별 ───────────────────────────────────────────────────────────────────

	@Test
	void P3I_6_SKU_가_다른_상품_이름의_일부여도_그_조합만_exact() throws Exception {
		UUID v = variant(f, product("p3i-e1a"), "p3i-x1", null, 0, true);
		f.sql("UPDATE products SET name = '장갑 p3i-x1 묶음' WHERE id = ?", product("p3i-e1b"));
		JsonNode r = list("?q=p3i-x1");
		assertThat(texts(r.get("items"), "variant_id")).containsExactly(v.toString());
		assertThat(r.get("exact").asBoolean()).isTrue();
	}

	@Test
	void P3I_6_SKU_와_다른_조합의_바코드가_같으면_둘_다_exact() throws Exception {
		UUID bySku = variant(f, product("p3i-e2a"), "8801234567", null, 0, true);
		UUID byBarcode = variant(f, product("p3i-e2b"), null, "8801234567", 0, true);
		JsonNode r = list("?q=8801234567");
		assertThat(texts(r.get("items"), "variant_id")).containsExactlyInAnyOrder(bySku.toString(), byBarcode.toString());
		assertThat(r.get("exact").asBoolean()).isTrue();
	}

	@Test
	void P3I_6_UUID_꼴이_아닌_값은_500_이_아니고_대문자_UUID_는_그_조합() throws Exception {
		UUID v = variant(f, product("p3i-e3"), null, null, 0, true);
		for (String q : List.of("zz", "1-1-1-1-1")) {
			JsonNode r = list("?q=" + q);
			assertThat(r.get("items")).as(q).isEmpty();
			assertThat(r.get("exact").asBoolean()).as(q).isFalse();
		}
		JsonNode r = list("?q=" + v.toString().toUpperCase());
		assertThat(texts(r.get("items"), "variant_id")).containsExactly(v.toString());
		assertThat(r.get("exact").asBoolean()).isTrue();
	}

	@Test
	void P3I_6_퍼센트와_밑줄은_글자다() throws Exception {
		f.sql("UPDATE products SET name = '50%_할인' WHERE id = ?", product("p3i-e4a"));
		f.sql("UPDATE products SET name = '500 할인' WHERE id = ?", product("p3i-e4b"));
		JsonNode r = list("?q=%25_");
		assertThat(texts(r.get("items"), "product_name")).containsExactly("50%_할인");
		assertThat(r.get("exact").asBoolean()).isFalse();
	}

	@Test
	void P3I_6_q_200자_초과와_NUL_은_422() throws Exception {
		fieldError(admin.get(STOCK + "?q=" + "a".repeat(201)), "q");
		fieldError(admin.get(STOCK + "?q=a%00"), "q");
		fieldError(admin.get(STOCK + "?page=0"), "page");
		assertThat(admin.get(STOCK + "?page=x").statusCode()).isEqualTo(400);
		ok(admin.get(STOCK + "?q=" + enc("가".repeat(200))));
	}

	@Test
	void P3I_5_복호한_글자로_찾으면_그_한_행이고_exact() throws Exception {
		UUID p = product("p3i-e5");
		UUID v = variant(f, p, "p3i-e5-sku", null, 0, false);
		String text = decoded(ok(admin.get(LABELS.formatted(p))).get("labels").get(1)).getText();
		JsonNode r = list("?q=" + text);
		assertThat(texts(r.get("items"), "variant_id")).containsExactly(v.toString());
		assertThat(r.get("exact").asBoolean()).isTrue();
	}

	// ── P3I-4 좁히기·흐름 ─────────────────────────────────────────────────────────────

	@Test
	void P3I_4_product_로_좁히면_그_상품의_조합만_꼴이_틀리면_400() throws Exception {
		UUID a = product("p3i-n1a");
		UUID av = variant(f, a, "p3i-n1a-sku", null, 0, true);
		UUID b = product("p3i-n1b");
		variant(f, b, "p3i-n1b-sku", null, 0, true);
		JsonNode all = list("?product=" + a).get("items");
		assertThat(texts(all, "product_id")).containsOnly(a.toString()).hasSize(2);
		assertThat(texts(all, "variant_id")).contains(av.toString());
		assertThat(texts(list("?product=" + a + "&q=" + enc("시험")).get("items"), "product_id")).containsOnly(a.toString()).hasSize(2);
		JsonNode other = list("?product=" + a + "&q=p3i-n1b-sku");
		assertThat(other.get("items")).isEmpty();
		assertThat(other.get("exact").asBoolean()).isTrue();
		assertThat(admin.get(STOCK + "?product=zz").statusCode()).isEqualTo(400);
	}

	@Test
	void P3I_4_이름_일부와_SKU_로_찾아_입고와_조사를_마친다() throws Exception {
		UUID p = product("p3i-n2");
		f.sql("UPDATE products SET name = 'p3i 겨울 장갑' WHERE id = ?", p);
		UUID v = variant(f, p, "P3I-GLOVE-1", null, 4, true);
		JsonNode byName = list("?q=" + enc("겨울"));
		assertThat(byName.get("exact").asBoolean()).isFalse();
		assertThat(texts(byName.get("items"), "variant_id")).contains(v.toString()).hasSize(2);
		assertThat(ok(receive(admin, v, 3)).get("stock").asInt()).isEqualTo(7);
		JsonNode bySku = list("?q=P3I-GLOVE-1");
		assertThat(bySku.get("exact").asBoolean()).isTrue();
		JsonNode row = bySku.get("items").get(0);
		assertThat(bySku.get("items")).hasSize(1);
		assertThat(row.get("stock").asInt()).isEqualTo(7);
		assertThat(ok(count(admin, v, 6, row.get("stock").asInt(), "선반 하나 파손")).get("stock").asInt()).isEqualTo(6);
		assertThat(stock(v)).isEqualTo(6);
		String label = row.get("option_label").asString();
		assertThat(logs(v)).containsExactly("p3i-n2 " + label + " 입고 +3→7",
				"p3i-n2 " + label + " 조사 장부 7·실측 6·조정 -1·출고 대기 0·메모 선반 하나 파손");
	}

	// ── P3I-9 질의 수 ─────────────────────────────────────────────────────────────────

	@Test
	void P3I_9_질의_수는_q_있으면_셋_없으면_둘_조합_수와_무관() throws Exception {
		UUID small = product("p3i-q1");
		f.sql("INSERT INTO product_variants (product_id, option_values) SELECT ?, jsonb_build_object('x', g::text) "
				+ "FROM generate_series(2, 3) g", small);
		UUID big = product("p3i-q2");
		f.sql("INSERT INTO product_variants (product_id, option_values) SELECT ?, jsonb_build_object('x', g::text) "
				+ "FROM generate_series(2, 60) g", big);
		for (UUID p : List.of(small, big)) {
			assertThat(listReads("?product=" + p)).as("q 없음 " + p)
				.containsExactlyInAnyOrderEntriesOf(Map.of(LIST_QUERIES.get(0), 0L, LIST_QUERIES.get(1), 1L, LIST_QUERIES.get(2), 1L));
			assertThat(listReads("?product=" + p + "&q=" + enc("시험"))).as("q 있음 " + p)
				.containsExactlyInAnyOrderEntriesOf(Map.of(LIST_QUERIES.get(0), 1L, LIST_QUERIES.get(1), 1L, LIST_QUERIES.get(2), 1L));
		}
		assertThat(list("?product=" + big).get("items")).hasSize(50);
		assertThat(list("?product=" + big).get("has_next").asBoolean()).isTrue();
	}

	// ── P3I-12 출고 대기 ──────────────────────────────────────────────────────────────

	@Test
	void P3I_12_출고_대기_주문_네_상태는_들고_배송중_취소_결제실패는_빠진다() throws Exception {
		UUID v = variant(f, product("p3i-o1"), null, null, 0, true);
		Map<String, Integer> statuses = new LinkedHashMap<>();
		statuses.put("payment_pending", 1);
		statuses.put("awaiting_deposit", 2);
		statuses.put("paid", 3);
		statuses.put("preparing", 4);
		statuses.put("in_transit", 100);
		statuses.put("cancelled", 200);
		statuses.put("payment_failed", 300);
		for (Map.Entry<String, Integer> e : statuses.entrySet()) {
			Placed o = RefundFixture.placed(f, e.getKey(), null, e.getKey().equals("awaiting_deposit"), 0, new Line(1000, 1, 0));
			item(o.orderId(), v, e.getValue());
		}
		assertThat(outbound(v)).isEqualTo(1 + 2 + 3 + 4);
	}

	@Test
	void P3I_12_부분_환불한_paid_품목은_원래_수량으로_센다() throws Exception {
		Placed o = RefundFixture.placed(f, "paid", null, false, 0, new Line(1000, 2, 0));
		UUID item = o.items().get(0);
		f.sql("UPDATE order_items SET settled_quantity = 1 WHERE id = ?", item);
		assertThat(outbound(UUID.fromString(one("SELECT variant_id FROM order_items WHERE id = ?", item)))).isEqualTo(2);
	}

	@Test
	void P3I_12_교환_예약_차액결제대기_1_송장_전_교환발송_1_송장_뒤_0_거부_0() throws Exception {
		DiffPending pending = RefundFixture.diffPending(f, null, 1000);
		List<UUID> shipped = new ArrayList<>();
		List<UUID> returns = new ArrayList<>();
		for (int i = 0; i < 2; i++) {
			Placed o = RefundFixture.placed(f, "delivered", null, false, 0, new Line(1000, 1, 0));
			UUID v = RefundFixture.variant(f, o.items().get(0), 0, 10);
			returns.add(RefundFixture.exchangeRow(f, o.orderId(), "collected", o.items().get(0), 1, v, 0));
			f.sql("UPDATE orders SET status = 'exchange_shipped' WHERE id = ?", o.orderId());
			shipped.add(v);
		}
		// 둘째 교환만 송장이 들어갔다
		f.sql("INSERT INTO shipments (order_id, kind, return_id, carrier, tracking_no) SELECT order_id, 'exchange', id, 'cj', 'P3I-0001' "
				+ "FROM returns WHERE id = ?", returns.get(1));
		Placed r = RefundFixture.placed(f, "delivered", null, false, 0, new Line(1000, 1, 0));
		UUID rejected = RefundFixture.variant(f, r.items().get(0), 0, 10);
		RefundFixture.exchangeRow(f, r.orderId(), "rejected", r.items().get(0), 1, rejected, 0);
		assertThat(List.of(outbound(pending.variantId()), outbound(shipped.get(0)), outbound(shipped.get(1)), outbound(rejected)))
			.containsExactly(1L, 1L, 0L, 0L);
	}

	@Test
	void P3I_12_목록_outbound_와_조사_기록의_출고_대기가_같다() throws Exception {
		UUID v = variant(f, product("p3i-o4"), null, null, 5, true);
		item(RefundFixture.placed(f, "paid", null, false, 0, new Line(1000, 1, 0)).orderId(), v, 3);
		JsonNode row = row(v);
		assertThat(row.get("outbound").asLong()).isEqualTo(3);
		ok(count(admin, v, 2, 5, null));
		assertThat(logs(v)).containsExactly("p3i-o4 " + row.get("option_label").asString() + " 조사 장부 5·실측 2·조정 -3·출고 대기 3");
	}

	// ── P3I-1 입고 ───────────────────────────────────────────────────────────────────

	@Test
	@Timeout(60)
	void P3I_1_동시_입고_둘은_합산된다() throws Exception {
		UUID v = variant(f, product("p3i-r1"), null, null, 0, true);
		CompletableFuture<HttpResponse<String>> a;
		CompletableFuture<HttpResponse<String>> b;
		try (Connection c = hold("SELECT 1 FROM product_variants WHERE id = ? FOR UPDATE", v)) {
			a = admin.postAsync(RECEIVE, body("variant_id", v, "quantity", 5), Duration.ofSeconds(40));
			b = admin.postAsync(RECEIVE, body("variant_id", v, "quantity", 5), Duration.ofSeconds(40));
			f.awaitLockWaiters(2);
			c.commit();
		}
		ok(a.get());
		ok(b.get());
		assertThat(stock(v)).isEqualTo(10);
		assertThat(logs(v)).hasSize(2);
	}

	@Test
	void P3I_1_수량_0_10001_1_5_는_422_꼴_오류_400_없는_조합_404_숨긴_조합은_받는다() throws Exception {
		UUID v = variant(f, ProductsApiTest.product(f, "p3i-r2", 0, false), null, null, 0, false);
		for (Object q : List.of(0, 10_001, new BigDecimal("1.5"))) {
			fieldError(receive(admin, v, q), "quantity");
		}
		fieldError(receive(admin, null, 1), "variant_id");
		assertThat(receive(admin, "zz", 1).statusCode()).isEqualTo(400);
		assertThat(receive(admin, UUID.randomUUID(), 1).statusCode()).isEqualTo(404);
		assertThat(stock(v)).isZero();
		assertThat(logs(v)).isEmpty();
		assertThat(ok(receive(admin, v, 10_000)).get("stock").asInt()).isEqualTo(10_000);
	}

	@Test
	void P3I_1_int_넘침은_422_재고가_너무_큽니다() throws Exception {
		UUID v = variant(f, product("p3i-r3"), null, null, Integer.MAX_VALUE - 1, true);
		HttpResponse<String> r = receive(admin, v, 2);
		fieldError(r, "quantity");
		assertThat(json.readTree(r.body()).at("/errors/quantity").asString()).isEqualTo("재고가 너무 큽니다");
		assertThat(stock(v)).isEqualTo(Integer.MAX_VALUE - 1);
		assertThat(logs(v)).isEmpty();
	}

	@Test
	void P3I_1_기록이_실패하면_재고도_그대로() throws Exception {
		UUID v = variant(f, product("p3i-r4"), null, null, 3, true);
		f.sql("CREATE FUNCTION p3i_rfail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'p3i'; END $$");
		try {
			f.sql("CREATE TRIGGER p3i_rfail BEFORE INSERT ON operation_logs FOR EACH ROW WHEN (NEW.action = 'product.variant_update') "
					+ "EXECUTE FUNCTION p3i_rfail()");
			assertThat(receive(admin, v, 5).statusCode()).isEqualTo(500);
			assertThat(count(admin, v, 9, 3, null).statusCode()).isEqualTo(500);
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS p3i_rfail ON operation_logs");
			f.sql("DROP FUNCTION IF EXISTS p3i_rfail()");
		}
		assertThat(stock(v)).isEqualTo(3);
		assertThat(ok(receive(admin, v, 5)).get("stock").asInt()).isEqualTo(8);
	}

	@Test
	void P3I_1_StockController_에_재고_절대값_대입이_없다() throws Exception {
		String src = Files.readString(Path.of("src/main/java/dev/ondolithj/commerce/catalog/StockController.java"));
		// SET 목록의 대입만 본다 — COUNT 의 WHERE … AND stock = ? 는 비교다
		Matcher m = Pattern.compile("(SET|,)\\s*stock\\s*=(?!\\s*stock\\b)").matcher(src);
		List<String> found = new ArrayList<>();
		while (m.find()) {
			found.add(src.substring(m.start(), Math.min(src.length(), m.end() + 20)));
		}
		assertThat(found).isEmpty();
		assertThat(src).contains("SET stock = stock + ?");
	}

	// ── P3I-2 조사 ───────────────────────────────────────────────────────────────────

	@Test
	void P3I_2_본문의_delta_stock_은_읽지_않는다() throws Exception {
		UUID v = variant(f, product("p3i-c1"), null, null, 10, true);
		HttpResponse<String> r = admin.post(COUNT, body("variant_id", v, "counted", 7, "ledger", 10, "delta", 100, "stock", 999));
		assertThat(ok(r).get("stock").asInt()).isEqualTo(7);
		assertThat(stock(v)).isEqualTo(7);
	}

	@Test
	void P3I_2_장부를_읽은_뒤_주문이_가져가면_409_재고_그대로() throws Exception {
		UUID v = variant(f, product("p3i-c2"), null, null, 10, true);
		int ledger = row(v).get("stock").asInt();
		f.sql("UPDATE product_variants SET stock = stock - 1 WHERE id = ?", v);
		HttpResponse<String> r = count(admin, v, 10, ledger, null);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(409);
		assertThat(json.readTree(r.body()).get("detail").asString()).isEqualTo(CHANGED);
		assertThat(stock(v)).isEqualTo(9);
		assertThat(logs(v)).isEmpty();
	}

	@Test
	void P3I_2_장부를_읽은_뒤_전체_취소_복원이_끼어들면_409_재고는_복원된_값() throws Exception {
		Placed o = RefundFixture.placed(f, "paid", null, false, 0, new Line(10000, 2, 0));
		UUID v = UUID.fromString(one("SELECT variant_id FROM order_items WHERE id = ?", o.items().get(0)));
		int ledger = row(v).get("stock").asInt();
		assertThat(ledger).isEqualTo(RefundFixture.STOCK);
		HttpResponse<String> cancelled = admin.post("/api/admin/shop/orders/" + o.orderNo() + "/cancel",
				body("request_key", UUID.randomUUID().toString()));
		assertThat(ok(cancelled).get("order_status").asString()).isEqualTo("cancelled");
		assertThat(stock(v)).isEqualTo(RefundFixture.STOCK + 2);
		HttpResponse<String> r = count(admin, v, ledger, ledger, null);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(409);
		assertThat(stock(v)).isEqualTo(RefundFixture.STOCK + 2);
		assertThat(logs(v)).isEmpty();
		RefundFixture.ledgerHolds(f, o.orderId());
	}

	@Test
	void P3I_2_Δ_0_은_200_기록_한_줄_재고_그대로() throws Exception {
		UUID v = variant(f, product("p3i-c3"), null, null, 5, true);
		assertThat(ok(count(admin, v, 5, 5, null)).get("stock").asInt()).isEqualTo(5);
		assertThat(stock(v)).isEqualTo(5);
		assertThat(logs(v)).containsExactly("p3i-c3 " + row(v).get("option_label").asString() + " 조사 장부 5·실측 5·조정 0·출고 대기 0");
	}

	@Test
	void P3I_2_칸_경계_422() throws Exception {
		UUID v = variant(f, product("p3i-c4"), null, null, 5, true);
		fieldError(count(admin, v, -1, 5, null), "counted");
		fieldError(count(admin, v, 1_000_001, 5, null), "counted");
		fieldError(count(admin, v, 5, -1, null), "ledger");
		fieldError(count(admin, v, 5, 2_147_483_648L, null), "ledger");
		fieldError(count(admin, v, 5, 5, "가".repeat(201)), "memo");
		fieldError(count(admin, null, 5, 5, null), "variant_id");
		assertThat(count(admin, "zz", 5, 5, null).statusCode()).isEqualTo(400);
		assertThat(count(admin, UUID.randomUUID(), 5, 5, null).statusCode()).isEqualTo(404);
		assertThat(stock(v)).isEqualTo(5);
		assertThat(logs(v)).isEmpty();
		assertThat(ok(count(admin, v, 1_000_000, 5, "가".repeat(200))).get("stock").asInt()).isEqualTo(1_000_000);
	}

	// ── P3I-10 권한 ──────────────────────────────────────────────────────────────────

	@Test
	void P3I_10_목록은_product_view_입고_조사는_product_manage() throws Exception {
		UUID v = variant(f, product("p3i-g1"), null, null, 0, true);
		assertThat(f.http().get(STOCK).statusCode()).as("익명 목록").isEqualTo(401);
		assertThat(receive(f.http(), v, 1).statusCode()).as("익명 입고").isEqualTo(401);
		assertThat(count(f.http(), v, 0, 0, null).statusCode()).as("익명 조사").isEqualTo(401);
		assertThat(editor.get(STOCK).statusCode()).as("editor 목록").isEqualTo(403);
		assertThat(receive(editor, v, 1).statusCode()).as("editor 입고").isEqualTo(403);
		assertThat(count(editor, v, 0, 0, null).statusCode()).as("editor 조사").isEqualTo(403);
		ok(viewer.get(STOCK));
		assertThat(receive(viewer, v, 1).statusCode()).as("viewer 입고").isEqualTo(403);
		assertThat(count(viewer, v, 0, 0, null).statusCode()).as("viewer 조사").isEqualTo(403);
		assertThat(stock(v)).isZero();
		ok(receive(admin, v, 1));
		ok(count(admin, v, 0, 1, null));
	}
}
