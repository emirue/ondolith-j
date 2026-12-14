package dev.ondolithj.commerce.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.ResultMetadataType;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-513 QR 라벨(3-I 스펙 PI-2·3, P3I-5·10). shop 으로 띄운다.
 * 이 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다 — shop 컨텍스트의 CommerceModule 이 시험 클래스패스까지 스캔한다.
 */
public class StockApiTest {

	static final String LABELS = "/api/admin/shop/products/%s/labels";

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

	/** CASCADE 가 조합·옵션 행을 함께 지운다. */
	@AfterEach
	void clear() throws SQLException {
		f.sql("TRUNCATE products CASCADE");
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
	 * 좌표 밖의 글자가 섞이면 실패한다. 여백 모듈은 path 에 없으니 흰 바탕이 그대로 여백이다.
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
		return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(side, side, pixels))));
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
}
