package dev.ondolithj.commerce.catalog;

import static dev.ondolithj.commerce.catalog.ProductsApiTest.LIST;
import static dev.ondolithj.commerce.catalog.ProductsApiTest.NOT_FOUND;
import static dev.ondolithj.commerce.catalog.ProductsApiTest.created;
import static dev.ondolithj.commerce.catalog.ProductsApiTest.json;
import static dev.ondolithj.commerce.catalog.ProductsApiTest.noContent;
import static dev.ondolithj.commerce.catalog.ProductsApiTest.ok;
import static dev.ondolithj.commerce.catalog.ProductsApiTest.refused;
import static dev.ondolithj.commerce.catalog.ProductsApiTest.row;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * 상품 사진 올리기·지우기·서빙(3-A2 스펙 2.4·2.5, P3A2-6·7·13~17). shop 으로 띄운다. 스프링 애너테이션을 달지 않는다(ProductsApiTest 와 같다).
 */
class ProductImagesApiTest {

	static final String GONE = "사진을 찾을 수 없습니다";

	static final String FULL = "사진은 상품마다 10장까지입니다";

	static final AtomicInteger SEQ = new AtomicInteger();

	static AuthFixture f;

	static TestHttp admin;

	static TestHttp editor;

	static TestHttp viewer;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 앱 연결의 잠금 대기에 상한을 둔다 — 잠금이 잘못되면 멈추지 않고 실패한다
		f.startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		// @AdminPermission 은 admin.access 와 그 권한을 함께 요구한다
		f.sql("INSERT INTO roles (key, name) VALUES ('p3a2_img_viewer', '시험')");
		f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
				+ "WHERE r.key = 'p3a2_img_viewer' AND p.key IN ('admin.access', 'product.view')");
		admin = login("admin");
		editor = login("editor");
		viewer = login("p3a2_img_viewer");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	/** 파일 수 단언이 앞 시험의 파일을 세지 않게 products 폴더째 지운다. */
	@AfterEach
	void clear() throws Exception {
		f.sql("TRUNCATE products, categories CASCADE");
		Path root = f.uploads.resolve("products");
		if (Files.exists(root)) {
			try (Stream<Path> s = Files.walk(root)) {
				for (Path p : s.sorted(Comparator.reverseOrder()).toList()) {
					Files.delete(p);
				}
			}
		}
	}

	static TestHttp login(String role) throws Exception {
		String email = "p3a2-i" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, role);
		return f.loginAs(email);
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	static long count(String sql, Object... params) throws SQLException {
		return Long.parseLong(one(sql, params));
	}

	static UUID product(String slug, boolean visible) throws SQLException {
		return ProductsApiTest.product(f, slug, 0, visible);
	}

	static byte[] png(int width, int height) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB), "png", out);
		return out.toByteArray();
	}

	static byte[] png() throws IOException {
		return png(4, 3);
	}

	/** JPEG 는 알파가 없는 형으로 만든다 — ARGB 면 ImageIO 가 쓰지 못한다. */
	static byte[] jpg() throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(new BufferedImage(4, 3, BufferedImage.TYPE_INT_RGB), "jpg", out);
		return out.toByteArray();
	}

	/** SQL 행 + 그 fixture 의 업로드 폴더 아래 파일 둘(본 사진 4×3, 썸네일 2×1 png, 0600). */
	static UUID photo(AuthFixture f, UUID product) throws Exception {
		UUID id = UUID.randomUUID();
		String stored = "products/2026/12/" + id;
		byte[] body = png();
		f.sql("INSERT INTO product_images (id, product_id, stored_path, mime_type, width, height, byte_size, created_at) "
				+ "VALUES (?, ?, ?, 'image/png', 4, 3, ?, clock_timestamp())", id, product, stored, (long) body.length);
		Path file = f.uploads.resolve(stored);
		Files.createDirectories(file.getParent());
		Files.write(file, body);
		Files.write(f.uploads.resolve(stored + "-thumb"), png(2, 1));
		for (Path p : List.of(file, f.uploads.resolve(stored + "-thumb"))) {
			Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rw-------"));
		}
		return id;
	}

	static long files() throws IOException {
		Path root = f.uploads.resolve("products");
		if (!Files.exists(root)) {
			return 0;
		}
		try (Stream<Path> s = Files.walk(root)) {
			return s.filter(Files::isRegularFile).count();
		}
	}

	static String path(UUID product) {
		return LIST + "/" + product + "/images";
	}

	static HttpResponse<String> upload(TestHttp http, UUID product, String type, byte[] body) throws Exception {
		return http.send("POST", path(product), type, body, false, true);
	}

	static CompletableFuture<HttpResponse<String>> uploadAsync(TestHttp http, UUID product) throws Exception {
		byte[] body = png();
		return http.sendStream("POST", path(product), "image/png", () -> new ByteArrayInputStream(body), true);
	}

	/** 머리만 보내는 요청에 붙일 그 클라이언트의 세션·CSRF 줄. */
	static String[] auth(TestHttp http, String... more) throws Exception {
		if (http.xsrf() == null) {
			http.get("/api/health");
		}
		List<String> lines = new ArrayList<>(List.of("Cookie: SESSION=" + http.cookie("SESSION") + "; XSRF-TOKEN=" + http.xsrf(),
				"X-XSRF-TOKEN: " + http.xsrf()));
		lines.addAll(List.of(more));
		return lines.toArray(String[]::new);
	}

	static String stored(UUID image) throws SQLException {
		return one("SELECT stored_path FROM product_images WHERE id = ?", image);
	}

	static List<String> logs(UUID target) throws SQLException {
		List<String> out = new ArrayList<>();
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT action || '|' || target_type || '|' || summary "
						+ "FROM operation_logs WHERE target_id = ? ORDER BY created_at, id")) {
			s.setString(1, target.toString());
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

	// ---- 올리기 ----

	@Test
	void P3A2_14_jpg_png_는_201_이고_행_하나와_0600_파일_둘() throws Exception {
		UUID p = product("p3a2-i14", false);
		for (String type : List.of("image/png", "image/jpeg")) {
			byte[] body = type.equals("image/png") ? png() : jpg();
			assertThat(body).isNotEmpty();
			UUID id = created(upload(admin, p, type, body));
			LocalDate today = LocalDate.now(ZoneOffset.UTC);
			String stored = stored(id);
			assertThat(stored).isEqualTo("products/%04d/%02d/%s".formatted(today.getYear(), today.getMonthValue(), id));
			assertThat(one("SELECT product_id || '|' || mime_type || '|' || width || '|' || height FROM product_images WHERE id = ?", id))
				.isEqualTo(p + "|" + type + "|4|3");
			for (String file : List.of(stored, stored + "-thumb")) {
				assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(f.uploads.resolve(file)))).as(file)
					.isEqualTo("rw-------");
			}
		}
		assertThat(count("SELECT count(*) FROM product_images WHERE product_id = ?", p)).isEqualTo(2);
		assertThat(files()).isEqualTo(4);
	}

	@Test
	void P3A2_14_gif_선언은_415_이고_10MiB_넘으면_413() throws Exception {
		UUID p = product("p3a2-i14g", false);
		refused(upload(admin, p, "image/gif", png()), 415, "jpg·png 사진만 올릴 수 있습니다");
		assertThat(admin.headersOnly("POST", path(p), auth(admin, "Content-Type: image/png", "Content-Length: 10485761")))
			.isEqualTo(413);
		assertThat(upload(editor, p, "image/png", png()).statusCode()).isEqualTo(403);
		assertThat(count("SELECT count(*) FROM product_images")).isZero();
		assertThat(files()).isZero();
	}

	/** 존재·개수 판정이 본문 읽기 앞이다 — 머리만 보낸 요청이 본문을 기다리지 않고 404 다. */
	@Test
	void P3A2_14_없는_상품은_404_이고_본문을_읽지_않는다() throws Exception {
		assertThat(admin.headersOnly("POST", path(UUID.randomUUID()), auth(admin, "Content-Type: image/png", "Content-Length: 2097152")))
			.isEqualTo(404);
		refused(upload(admin, UUID.randomUUID(), "image/png", png()), 404, NOT_FOUND);
		assertThat(files()).isZero();
	}

	@Test
	void P3A2_14_10장_뒤_11번째는_409_이고_행과_파일이_늘지_않는다() throws Exception {
		UUID p = product("p3a2-i14m", false);
		for (int i = 0; i < 9; i++) {
			photo(f, p);
		}
		created(upload(admin, p, "image/png", png()));
		assertThat(admin.headersOnly("POST", path(p), auth(admin, "Content-Type: image/png", "Content-Length: 2097152"))).isEqualTo(409);
		refused(upload(admin, p, "image/png", png()), 409, FULL);
		assertThat(count("SELECT count(*) FROM product_images WHERE product_id = ?", p)).isEqualTo(10);
		assertThat(files()).isEqualTo(20);
	}

	/** 넣기 콜백이 상품 행을 잡으므로 지우기 뒤에 줄을 서고, 지우기가 커밋되면 0행이라 404·파일 정리다(스펙 2.5, V4). */
	@Test
	@Timeout(90)
	void P3A2_14_상품_행을_쥔_동안_올리고_상품을_지우면_404_이고_남는_파일이_없다() throws Exception {
		UUID p = product("p3a2-i14r", false);
		CompletableFuture<HttpResponse<String>> sent;
		try (Connection raw = f.db()) {
			VariantsApiTest.holdProduct(raw, p);
			sent = uploadAsync(admin, p);
			f.awaitLockWaiters(1);
			try (PreparedStatement s = raw.prepareStatement("DELETE FROM products WHERE id = ?")) {
				s.setObject(1, p);
				s.executeUpdate();
			}
			raw.commit();
		}
		refused(sent.get(60, TimeUnit.SECONDS), 404, NOT_FOUND);
		assertThat(files()).isZero();
		assertThat(count("SELECT count(*) FROM product_images")).isZero();
	}

	/** 처리 자리가 하나라 둘은 자리에서 줄을 선다 — 상품 행 잠금을 빼도 Green 이다(잠금의 몫은 위의 지우기 경쟁). */
	@Test
	@Timeout(90)
	void P3A2_15_9장에_동시_둘이면_201_하나_409_하나이고_행_10_파일_20() throws Exception {
		UUID p = product("p3a2-i15", false);
		for (int i = 0; i < 9; i++) {
			photo(f, p);
		}
		List<CompletableFuture<HttpResponse<String>>> sent = List.of(uploadAsync(admin, p), uploadAsync(admin, p));
		List<Integer> codes = new ArrayList<>();
		for (CompletableFuture<HttpResponse<String>> r : sent) {
			codes.add(r.get(60, TimeUnit.SECONDS).statusCode());
		}
		codes.sort(null);
		assertThat(codes).containsExactly(201, 409);
		assertThat(count("SELECT count(*) FROM product_images WHERE product_id = ?", p)).isEqualTo(10);
		assertThat(files()).isEqualTo(20);
	}

	@Test
	@Timeout(90)
	void P3A2_13_상품_행을_쥔_동안_사진_넣기도_상품_행에서_기다린다() throws Exception {
		UUID p = product("p3a2-i13", false);
		CompletableFuture<HttpResponse<String>> sent;
		try (Connection raw = f.db()) {
			String xid = VariantsApiTest.holdProduct(raw, p);
			sent = uploadAsync(admin, p);
			f.awaitLockWaiters(1);
			assertThat(count("SELECT count(DISTINCT pid) FROM pg_locks WHERE NOT granted AND ((locktype = 'tuple' "
					+ "AND relation = 'products'::regclass) OR (locktype = 'transactionid' AND transactionid::text = ?))", xid))
				.isEqualTo(1);
			raw.commit();
		}
		created(sent.get(60, TimeUnit.SECONDS));
		assertThat(files()).isEqualTo(2);
	}

	// ---- 서빙 ----

	@Test
	void P3A2_16_공개_상품의_사진과_썸네일은_200_이고_헤더가_media_와_같다() throws Exception {
		UUID p = product("p3a2-i16", true);
		UUID id = photo(f, p);
		String stored = stored(id);
		for (String tail : List.of("", "/thumb")) {
			HttpResponse<byte[]> r = f.http().bytes("GET", "/api/shop/images/" + id + tail);
			assertThat(r.statusCode()).as(tail).isEqualTo(200);
			assertThat(r.body()).as(tail).isEqualTo(Files.readAllBytes(f.uploads.resolve(stored + (tail.isEmpty() ? "" : "-thumb"))));
			assertThat(r.headers().firstValue("Content-Type")).hasValue("image/png");
			assertThat(r.headers().firstValue("Content-Disposition")).hasValue("inline");
			assertThat(r.headers().firstValue("Cross-Origin-Resource-Policy")).hasValue("same-origin");
			assertThat(r.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
		}
	}

	@Test
	void P3A2_16_숨긴_상품은_공개_본_사진과_썸네일_둘_다_404_이고_없는_id_와_같은_바이트() throws Exception {
		UUID p = product("p3a2-i16h", false);
		UUID id = photo(f, p);
		UUID ghost = UUID.randomUUID();
		for (String tail : List.of("", "/thumb")) {
			HttpResponse<String> hidden = f.http().get("/api/shop/images/" + id + tail);
			HttpResponse<String> none = f.http().get("/api/shop/images/" + ghost + tail);
			assertThat(hidden.statusCode()).as(tail).isEqualTo(404);
			assertThat(none.statusCode()).as(tail).isEqualTo(404);
			assertThat(hidden.body().replace(id.toString(), "{id}")).as(tail).isEqualTo(none.body().replace(ghost.toString(), "{id}"));
			assertThat(json.readTree(hidden.body()).get("detail").asString()).as(tail).isEqualTo(GONE);
		}
		assertThat(f.http().get("/api/shop/images/abc").statusCode()).isEqualTo(404);
		// 같은 사진이 숨김 때문에만 404 였다
		f.sql("UPDATE products SET is_visible = true WHERE id = ?", p);
		for (String tail : List.of("", "/thumb")) {
			assertThat(f.http().bytes("GET", "/api/shop/images/" + id + tail).statusCode()).as(tail).isEqualTo(200);
		}
	}

	@Test
	void P3A2_16_관리_썸네일은_숨긴_상품도_200_익명_401_editor_403() throws Exception {
		UUID p = product("p3a2-i16a", false);
		UUID id = photo(f, p);
		String thumb = "/api/admin/shop/images/" + id + "/thumb";
		byte[] file = Files.readAllBytes(f.uploads.resolve(stored(id) + "-thumb"));
		for (TestHttp http : List.of(admin, viewer)) {
			HttpResponse<byte[]> r = http.bytes("GET", thumb);
			assertThat(r.statusCode()).isEqualTo(200);
			assertThat(r.body()).isEqualTo(file);
			assertThat(r.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
		}
		assertThat(f.http().get(thumb).statusCode()).isEqualTo(401);
		assertThat(editor.get(thumb).statusCode()).isEqualTo(403);
		refused(admin.get("/api/admin/shop/images/" + UUID.randomUUID() + "/thumb"), 404, GONE);
	}

	@Test
	void P3A2_16_상품_사진_id_로_api_media_는_404() throws Exception {
		UUID p = product("p3a2-i16m", true);
		UUID id = photo(f, p);
		assertThat(f.http().bytes("GET", "/api/shop/images/" + id).statusCode()).isEqualTo(200);
		for (String tail : List.of("", "/thumb")) {
			assertThat(f.http().get("/api/media/" + id + tail).statusCode()).as(tail).isEqualTo(404);
		}
	}

	// ---- 지우기 ----

	@Test
	void P3A2_17_사진을_지우면_파일_둘이_사라지고_다시_지우면_404_남은_첫_장이_대표() throws Exception {
		UUID p = product("p3a2-i17", false);
		UUID first = photo(f, p);
		UUID second = photo(f, p);
		String gone = stored(first);
		assertThat(row(ok(admin.get(LIST)).get("items"), p).get("image_id").asString()).isEqualTo(first.toString());
		noContent(admin.post("/api/admin/shop/images/" + first + "/delete", ""));
		assertThat(Files.exists(f.uploads.resolve(gone))).isFalse();
		assertThat(Files.exists(f.uploads.resolve(gone + "-thumb"))).isFalse();
		assertThat(files()).isEqualTo(2);
		refused(admin.post("/api/admin/shop/images/" + first + "/delete", ""), 404, GONE);
		assertThat(row(ok(admin.get(LIST)).get("items"), p).get("image_id").asString()).isEqualTo(second.toString());
	}

	/** 6-F1 특성 시험: 파일 삭제가 실패해도 행 삭제는 커밋되고, 파일마다 WARN 한 줄에 예외 이름만 있다(경로 없음). */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void 폴더_권한을_없애_사진_파일_삭제가_실패해도_행은_지워지고_WARN_두_줄(CapturedOutput out) throws Exception {
		UUID p = product("p3a2-i17p", false);
		UUID id = photo(f, p);
		String stored = stored(id);
		Path dir = f.uploads.resolve(stored).getParent();
		Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("r-x------"));
		try {
			noContent(admin.post("/api/admin/shop/images/" + id + "/delete", ""));
			assertThat(count("SELECT count(*) FROM product_images WHERE id = ?", id)).isZero();
			assertThat(f.uploads.resolve(stored)).exists();
			assertThat(f.uploads.resolve(stored + "-thumb")).exists();
			List<String> warns = out.getAll().lines().filter(l -> l.contains("사진 파일을 지우지 못했습니다")).toList();
			assertThat(warns).hasSize(2).allMatch(l -> l.contains("AccessDeniedException")).noneMatch(l -> l.contains("products/"));
		}
		finally {
			Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"));
		}
	}

	@Test
	void P3A2_6_상품을_지우면_사진_파일도_사라진다() throws Exception {
		UUID p = product("p3a2-i6", false);
		photo(f, p);
		photo(f, p);
		UUID kept = product("p3a2-i6k", false);
		UUID keptImage = photo(f, kept);
		assertThat(files()).isEqualTo(6);
		noContent(admin.post(LIST + "/" + p + "/delete", ""));
		assertThat(files()).isEqualTo(2);
		assertThat(Files.exists(f.uploads.resolve(stored(keptImage)))).isTrue();
	}

	@Test
	void P3A2_7_성공마다_6절의_행이_남고_거절은_행이_없다() throws Exception {
		TestHttp operator = login("operator");
		UUID p = product("p3a2-ilog", false);
		UUID id = created(upload(operator, p, "image/png", png()));
		noContent(operator.post("/api/admin/shop/images/" + id + "/delete", ""));
		assertThat(logs(p)).containsExactly("product.image_add|product|p3a2-ilog", "product.image_delete|product|p3a2-ilog");
		long before = productLogs();
		refused(upload(operator, p, "image/gif", png()), 415, "jpg·png 사진만 올릴 수 있습니다");
		assertThat(operator.headersOnly("POST", path(p), auth(operator, "Content-Type: image/png", "Content-Length: 10485761")))
			.isEqualTo(413);
		for (int i = 0; i < 10; i++) {
			photo(f, p);
		}
		refused(upload(operator, p, "image/png", png()), 409, FULL);
		refused(upload(operator, UUID.randomUUID(), "image/png", png()), 404, NOT_FOUND);
		refused(operator.post("/api/admin/shop/images/" + UUID.randomUUID() + "/delete", ""), 404, GONE);
		assertThat(productLogs()).isEqualTo(before);
	}
}
