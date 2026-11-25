package dev.ondolithj.admin;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-310 사진 올리기(1-C3 스펙 2·3·5절, 13.2 올리기 몫). 처리 자리 대기는 0 — 바쁨 시험이 10초를 기다리지 않게. DB·업로드 폴더를
 * 시험끼리 나눠 쓰므로 행·파일은 증분으로 센다.
 */
class MediaApiTest {

	static final String MEDIA = "/api/admin/pages/media";

	static final String TOO_BIG = "사진이 너무 큽니다 (한 장에 10MB 까지)";

	static final String ONLY = "jpg·png 사진만 올릴 수 있습니다";

	static final String UNREADABLE = "사진을 읽을 수 없습니다";

	static final String LEN_10MIB = "Content-Length: 10485760";

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().start(false, "--ondolithj.media.wait=PT0S");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	record Login(UUID id, TestHttp http) {
	}

	static Login login(AuthFixture fx, String... roles) throws Exception {
		String email = "media" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = fx.user(email, roles);
		return new Login(id, fx.loginAs(email));
	}

	/** 시험 역할을 새로 만들고 권한 키들을 준다(PagesApiTest 와 같은 꼴). */
	static String role(String... perms) throws SQLException {
		String key = "probe_media" + SEQ.incrementAndGet();
		f.sql("INSERT INTO roles (key, name) VALUES (?, '시험')", key);
		for (String p : perms) {
			f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
					+ "WHERE r.key = ? AND p.key = ?", key, p);
		}
		return key;
	}

	/** headersOnly 에 실을 로그인 쿠키(+ csrf 면 X-XSRF-TOKEN). 토큰 쿠키가 없으면 먼저 받는다. */
	static String[] auth(TestHttp http, boolean csrf) throws Exception {
		if (http.xsrf() == null) {
			http.get("/api/health");
		}
		String session = http.cookie("SESSION");
		String cookie = "Cookie: XSRF-TOKEN=" + http.xsrf() + (session == null ? "" : "; SESSION=" + session);
		return csrf ? new String[] { cookie, "X-XSRF-TOKEN: " + http.xsrf() } : new String[] { cookie };
	}

	static String[] with(String[] a, String... b) {
		return Stream.concat(Arrays.stream(a), Arrays.stream(b)).toArray(String[]::new);
	}

	static long count(AuthFixture fx, String sql) throws SQLException {
		try (Connection c = fx.db(); ResultSet r = c.createStatement().executeQuery(sql)) {
			r.next();
			return r.getLong(1);
		}
	}

	static long rows(AuthFixture fx) throws SQLException {
		return count(fx, "SELECT count(*) FROM media");
	}

	/** 업로드 폴더 아래 보통 파일 수(임시 파일 포함). 폴더가 아직 없으면 0. */
	static long files(Path dir) throws IOException {
		if (!Files.exists(dir)) {
			return 0;
		}
		try (Stream<Path> s = Files.walk(dir)) {
			return s.filter(Files::isRegularFile).count();
		}
	}

	static long tmpFiles() throws IOException {
		try (Stream<Path> s = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
			return s.count();
		}
	}

	static byte[] encode(BufferedImage img, String format) throws IOException {
		ByteArrayOutputStream bo = new ByteArrayOutputStream();
		assertThat(ImageIO.write(img, format, bo)).as(format).isTrue();
		return bo.toByteArray();
	}

	static byte[] jpeg(int w, int h) throws IOException {
		return encode(new BufferedImage(w, h, BufferedImage.TYPE_3BYTE_BGR), "jpg");
	}

	static byte[] png(int w, int h) throws IOException {
		return encode(new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB), "png");
	}

	static byte[] noise(int n) {
		byte[] b = new byte[n];
		Arrays.fill(b, (byte) 'a');
		return b;
	}

	static HttpResponse<String> upload(TestHttp http, String type, byte[] body) throws Exception {
		return http.send("POST", MEDIA, type, body, false, true);
	}

	static void refused(HttpResponse<String> r, int status, String detail) throws Exception {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
		assertThat(r.headers().firstValue("Content-Type")).hasValueSatisfying(v -> assertThat(v).startsWith("application/problem+json"));
		JsonNode body = json.readTree(r.body());
		assertThat(body.path("detail").asString()).isEqualTo(detail);
		assertThat(body.has("errors")).isFalse();
	}

	@Test
	void 편집자가_JPEG_를_올리면_201_과_행과_0600_파일() throws Exception {
		Login editor = login(f, "editor");
		long logs = count(f, "SELECT count(*) FROM operation_logs");
		HttpResponse<String> r = upload(editor.http(), "image/jpeg", jpeg(4000, 3000));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
		JsonNode body = json.readTree(r.body());
		UUID id = UUID.fromString(body.get("id").asString());
		assertThat(body.get("url").asString()).isEqualTo("/api/media/" + id);
		assertThat(body.properties()).hasSize(2);

		Map<String, Object> row;
		try (Connection c = f.db();
				var s = c.prepareStatement("SELECT uploader_id, stored_path, mime_type, width, height, byte_size FROM media WHERE id = ?")) {
			s.setObject(1, id);
			try (ResultSet rs = s.executeQuery()) {
				assertThat(rs.next()).isTrue();
				row = Map.of("uploader_id", rs.getObject(1), "stored_path", rs.getString(2), "mime_type", rs.getString(3),
						"width", rs.getInt(4), "height", rs.getInt(5), "byte_size", rs.getLong(6));
			}
		}
		assertThat(row.get("uploader_id")).isEqualTo(editor.id());
		String stored = (String) row.get("stored_path");
		assertThat(stored).matches("media/[0-9]{4}/[0-9]{2}/" + id);
		assertThat(row).containsEntry("mime_type", "image/jpeg").containsEntry("width", 1920).containsEntry("height", 1440);
		Path file = f.uploads.resolve(stored);
		assertThat(row.get("byte_size")).isEqualTo(Files.size(file));
		assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file))).isEqualTo("rw-------");
		Path month = file.getParent();
		for (Path d : List.of(month, month.getParent(), month.getParent().getParent())) {
			assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(d))).as(d.getFileName().toString())
				.isEqualTo("rwx------");
		}
		assertThat(month.getParent().getParent().getFileName().toString()).isEqualTo("media");
		try (Stream<Path> s = Files.list(month)) {
			assertThat(s.map(p -> p.getFileName().toString())).noneMatch(n -> n.startsWith(".up-"));
		}
		// 작업 로그를 남기지 않는다(스펙 3.1·12절)
		assertThat(count(f, "SELECT count(*) FROM operation_logs")).isEqualTo(logs);
	}

	/** 스펙 2.3: 권한 검사가 본문 읽기보다 먼저다. 본문을 보내지 않아도 5초 안에 응답이 온다 — 서버가 본문을 기다렸다면 -1. */
	@Test
	void 권한이_먼저_본문을_보내지_않아도_5초_안에_401_403() throws Exception {
		long rows = rows(f), files = files(f.uploads);
		String[] head = { "Content-Type: image/jpeg", LEN_10MIB };
		TestHttp anon = f.http();
		assertThat(anon.headersOnly("POST", MEDIA, with(head, auth(anon, true)))).as("익명").isEqualTo(401);
		TestHttp creator = login(f, role("admin.access", "page.create")).http();
		assertThat(creator.headersOnly("POST", MEDIA, with(head, auth(creator, true)))).as("page.create 만").isEqualTo(403);
		TestHttp noAdmin = login(f, role("page.update")).http();
		assertThat(noAdmin.headersOnly("POST", MEDIA, with(head, auth(noAdmin, true)))).as("admin.access 없음").isEqualTo(403);
		TestHttp editor = login(f, "editor").http();
		assertThat(editor.headersOnly("POST", MEDIA, with(head, auth(editor, false)))).as("CSRF 없음").isEqualTo(403);
		assertThat(rows(f)).isEqualTo(rows);
		assertThat(files(f.uploads)).isEqualTo(files);
	}

	/** consumes 로 415 를 MVC 에 맡기면 핸들러 고르기에서 415 가 나 권한보다 앞이 된다(스펙 2.3). */
	@Test
	void 익명_multipart_는_415_가_아니라_401() throws Exception {
		HttpResponse<String> r = f.http().send("POST", MEDIA, "multipart/form-data; boundary=x", "--x--\r\n".getBytes(), false, true);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(401);
	}

	/** multipart 는 해석되지 않는다 — 머리만 보내도 바로 415, 업로드 폴더·임시 폴더에 새 파일이 없다. */
	@Test
	void 편집자_multipart_10MiB_는_415_이고_파일이_생기지_않는다() throws Exception {
		TestHttp editor = login(f, "editor").http();
		long files = files(f.uploads), tmp = tmpFiles();
		assertThat(editor.headersOnly("POST", MEDIA,
				with(auth(editor, true), "Content-Type: multipart/form-data; boundary=x", LEN_10MIB))).isEqualTo(415);
		assertThat(files(f.uploads)).isEqualTo(files);
		assertThat(tmpFiles()).isEqualTo(tmp);
	}

	@Test
	void text_plain_과_매개변수가_붙은_image_jpeg_는_415() throws Exception {
		TestHttp editor = login(f, "editor").http();
		byte[] img = jpeg(40, 30);
		for (String type : List.of("text/plain", "image/jpeg;charset=x", "image/gif", "IMAGE/JPEG")) {
			refused(upload(editor, type, img), 415, ONLY);
		}
	}

	/** 스펙 2.2: 처리기가 읽다가 넘치면 세는 스트림의 TooLarge 를 413 으로 바꾼다(바꾸지 않으면 ApiErrors 의 500). */
	@Test
	void chunked_10MiB_초과는_413_이고_500_이_아니다() throws Exception {
		TestHttp editor = login(f, "editor").http();
		long rows = rows(f), files = files(f.uploads);
		refused(editor.send("POST", MEDIA, "image/jpeg", noise(10_485_761), true, true), 413, TOO_BIG);
		assertThat(rows(f)).isEqualTo(rows);
		assertThat(files(f.uploads)).isEqualTo(files);
	}

	/** 상한이 정상 최대를 막지 않는다 — 정확히 10 MiB 는 끝까지 읽혀 「읽을 수 없음」. */
	@Test
	void 정확히_10MiB_잡음은_422_읽을_수_없음() throws Exception {
		TestHttp editor = login(f, "editor").http();
		long files = files(f.uploads);
		for (boolean chunked : List.of(false, true)) {
			refused(editor.send("POST", MEDIA, "image/jpeg", noise(10_485_760), chunked, true), 422, UNREADABLE);
		}
		refused(upload(editor, "image/png", new byte[0]), 422, UNREADABLE);
		assertThat(files(f.uploads)).isEqualTo(files);
	}

	/** 스펙 2.3 의 2: CSRF 헤더가 없으면 CsrfFilter 가 폼을 해석하려다 Tomcat 1 MB 폼 상한에 걸리고, 있으면 해석되지 않는다. */
	@Test
	void 폼_10MiB_는_CSRF_헤더가_없으면_413_있으면_415() throws Exception {
		TestHttp editor = login(f, "editor").http();
		String[] head = { "Content-Type: application/x-www-form-urlencoded", LEN_10MIB };
		assertThat(editor.headersOnly("POST", MEDIA, with(head, auth(editor, false)))).isEqualTo(413);
		assertThat(editor.headersOnly("POST", MEDIA, with(head, auth(editor, true)))).isEqualTo(415);
	}

	@Test
	void 형식이_다르면_422_화소가_많으면_422() throws Exception {
		TestHttp editor = login(f, "editor").http();
		long rows = rows(f), files = files(f.uploads);
		refused(upload(editor, "image/jpeg", png(40, 30)), 422, "사진 형식이 맞지 않습니다");
		refused(upload(editor, "image/png", jpeg(40, 30)), 422, "사진 형식이 맞지 않습니다");
		// 8000×6000 = 4,800만 화소(상한 4,000만). 1비트라 파일은 작다
		refused(upload(editor, "image/png", encode(new BufferedImage(8000, 6000, BufferedImage.TYPE_BYTE_BINARY), "png")), 422,
				"사진의 화소가 너무 많습니다");
		assertThat(rows(f)).isEqualTo(rows);
		assertThat(files(f.uploads)).isEqualTo(files);
	}

	/**
	 * 처리 자리는 하나다. 첫 요청이 본문을 반쯤 보내고 멈춘 사이(자리를 쥔 채 읽는 중) 둘째는 503. 둘째 본문은 잡음이라 첫 요청이 자리를
	 * 잡기 전이면 422 다 — 503 이 올 때까지 다시 보낸다.
	 */
	@Test
	void 바쁘면_503_이고_첫_요청은_마저_보내면_201() throws Exception {
		TestHttp first = login(f, "editor").http();
		TestHttp second = login(f, "editor").http();
		byte[] img = jpeg(400, 300);
		int half = img.length / 2;
		CountDownLatch go = new CountDownLatch(1);
		InputStream slow = new InputStream() {
			int i;

			@Override
			public int read() throws IOException {
				byte[] b = new byte[1];
				return read(b, 0, 1) < 0 ? -1 : b[0] & 255;
			}

			@Override
			public int read(byte[] b, int off, int len) throws IOException {
				if (i == half) {
					try {
						if (!go.await(20, TimeUnit.SECONDS)) {
							throw new IOException("래치 시한");
						}
					}
					catch (InterruptedException e) {
						throw new InterruptedIOException();
					}
				}
				if (i >= img.length) {
					return -1;
				}
				int n = Math.min(len, (i < half ? half : img.length) - i);
				System.arraycopy(img, i, b, off, n);
				i += n;
				return n;
			}
		};
		CompletableFuture<HttpResponse<String>> pending = first.sendStream("POST", MEDIA, "image/jpeg", () -> slow, true);
		try {
			HttpResponse<String> busy = null;
			for (int t = 0; t < 50 && (busy == null || busy.statusCode() != 503); t++) {
				busy = upload(second, "image/jpeg", noise(100));
				assertThat(busy.statusCode()).as(busy.body()).isIn(422, 503);
				if (busy.statusCode() != 503) {
					Thread.sleep(100);
				}
			}
			refused(busy, 503, "잠시 뒤 다시 시도하세요");
		}
		finally {
			go.countDown();
		}
		HttpResponse<String> done = pending.get(20, TimeUnit.SECONDS);
		assertThat(done.statusCode()).as(done.body()).isEqualTo(201);
	}

	/** 남은 디스크가 min-free 보다 적으면 읽기 전에 503 — min-free 를 Long.MAX_VALUE 로 띄운 문맥. */
	@Test
	void 남은_공간이_모자라면_503_이고_행도_파일도_없다() throws Exception {
		try (AuthFixture disk = new AuthFixture().start(false, "--ondolithj.media.min-free=9223372036854775807")) {
			TestHttp editor = login(disk, "editor").http();
			refused(upload(editor, "image/jpeg", jpeg(40, 30)), 503, "서버 저장 공간이 모자랍니다. 관리자에게 알리세요");
			assertThat(rows(disk)).isZero();
			assertThat(files(disk.uploads)).isZero();
		}
	}
}
