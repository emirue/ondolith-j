package dev.ondolithj.admin;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.shared.PhotoStore;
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
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-310 사진 올리기(1-C3 스펙 2·3·5절, 13.2 올리기 몫). 처리 자리 대기는 0 — 바쁨 시험이 10초를 기다리지 않게. DB·업로드 폴더를
 * 시험끼리 나눠 쓰므로 행·파일은 증분으로 센다.
 */
public class MediaApiTest {

	public static final String MEDIA = "/api/admin/pages/media";

	static final String TOO_BIG = "사진이 너무 큽니다 (한 장에 10MB 까지)";

	static final String ONLY = "jpg·png 사진만 올릴 수 있습니다";

	static final String UNREADABLE = "사진을 읽을 수 없습니다";

	public static final String LEN_10MIB = "Content-Length: 10485760";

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
	public static String[] auth(TestHttp http, boolean csrf) throws Exception {
		if (http.xsrf() == null) {
			http.get("/api/health");
		}
		String session = http.cookie("SESSION");
		String cookie = "Cookie: XSRF-TOKEN=" + http.xsrf() + (session == null ? "" : "; SESSION=" + session);
		return csrf ? new String[] { cookie, "X-XSRF-TOKEN: " + http.xsrf() } : new String[] { cookie };
	}

	public static String[] with(String[] a, String... b) {
		return Stream.concat(Arrays.stream(a), Arrays.stream(b)).toArray(String[]::new);
	}

	public static long count(AuthFixture fx, String sql) throws SQLException {
		try (Connection c = fx.db(); ResultSet r = c.createStatement().executeQuery(sql)) {
			r.next();
			return r.getLong(1);
		}
	}

	public static long rows(AuthFixture fx) throws SQLException {
		return count(fx, "SELECT count(*) FROM media");
	}

	/** 업로드 폴더 아래 보통 파일 수(임시 파일 포함). 폴더가 아직 없으면 0. */
	public static long files(Path dir) throws IOException {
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

	public static byte[] encode(BufferedImage img, String format) throws IOException {
		ByteArrayOutputStream bo = new ByteArrayOutputStream();
		assertThat(ImageIO.write(img, format, bo)).as(format).isTrue();
		return bo.toByteArray();
	}

	public static byte[] jpeg(int w, int h) throws IOException {
		return encode(new BufferedImage(w, h, BufferedImage.TYPE_3BYTE_BGR), "jpg");
	}

	public static byte[] png(int w, int h) throws IOException {
		return encode(new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB), "png");
	}

	public static byte[] noise(int n) {
		byte[] b = new byte[n];
		Arrays.fill(b, (byte) 'a');
		return b;
	}

	public static HttpResponse<String> upload(TestHttp http, String type, byte[] body) throws Exception {
		return http.send("POST", MEDIA, type, body, false, true);
	}

	public static void refused(HttpResponse<String> r, int status, String detail) throws Exception {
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

	/** Phase 2 스펙 6.5·P2E-1: A-310 도 썸네일을 만든다 — 행에 thumb_mime, stored_path 옆 -thumb 파일(0600), 긴 변 480. */
	@Test
	void A310_도_썸네일을_만들어_thumb_mime_과_0600_파일을_남긴다() throws Exception {
		Stored s = stored("image/jpeg", jpeg(4000, 3000));
		assertThat(count(f, "SELECT count(*) FROM media WHERE id = '" + s.id() + "' AND thumb_mime = 'image/jpeg'")).isOne();
		Path thumb = Path.of(s.file() + "-thumb");
		assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(thumb))).isEqualTo("rw-------");
		BufferedImage back = ImageIO.read(thumb.toFile());
		assertThat(new int[] { back.getWidth(), back.getHeight() }).containsExactly(480, 360);
		try (Stream<Path> l = Files.list(thumb.getParent())) {
			assertThat(l.map(p -> p.getFileName().toString())).noneMatch(n -> n.startsWith(".up-"));
		}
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
	 * 처리 자리는 하나다. 첫 요청이 본문을 반쯤 보내고 멈춘 사이(자리를 쥔 채 읽는 중) 둘째는 503. 서버가 첫 요청의 자리를 쥔 것을 보고 나서
	 * 둘째를 보낸다 — 이 시험의 서버는 대기 0(PT0S)이라 둘째가 먼저 자리를 쥐면 첫 요청이 503 으로 끝난다(최종 검토 m: 전체 실행에서 1회
	 * 「503 기대, 422 수신」). 클라이언트 쪽 스트림이 반쯤 읽혔다는 사실은 서버가 요청을 받았다는 뜻이 아니라 신호가 못 된다(래치로 시험해
	 * 같은 실패가 났다).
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
			Object store = AopTestUtils.getUltimateTargetObject(f.ctx.getBean(PhotoStore.class));
			Semaphore slot = (Semaphore) ReflectionTestUtils.getField(store, "slot");
			for (int t = 0; t < 2000 && slot.availablePermits() > 0; t++) {
				Thread.sleep(10);
			}
			assertThat(slot.availablePermits()).as("첫 요청이 자리를 쥠").isZero();
			refused(upload(second, "image/jpeg", noise(100)), 503, "잠시 뒤 다시 시도하세요");
		}
		finally {
			go.countDown();
		}
		HttpResponse<String> done = pending.get(20, TimeUnit.SECONDS);
		assertThat(done.statusCode()).as(done.body()).isEqualTo(201);
	}

	// --- 서빙 GET /api/media/{id}(스펙 6절, 13.2 서빙 몫) ---

	static final String GONE = "사진을 찾을 수 없습니다";

	static final String CACHE = "no-cache, no-store, max-age=0, must-revalidate";

	record Stored(UUID id, Path file) {
	}

	/** 편집자가 올린 사진 하나. 파일 경로는 행의 stored_path 에서 만든다. */
	static Stored stored(String type, byte[] img) throws Exception {
		HttpResponse<String> r = upload(login(f, "editor").http(), type, img);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
		UUID id = UUID.fromString(json.readTree(r.body()).get("id").asString());
		try (Connection c = f.db(); var s = c.prepareStatement("SELECT stored_path FROM media WHERE id = ?")) {
			s.setObject(1, id);
			try (ResultSet rs = s.executeQuery()) {
				assertThat(rs.next()).isTrue();
				return new Stored(id, f.uploads.resolve(rs.getString(1)));
			}
		}
	}

	static String header(HttpResponse<?> r, String name) {
		return r.headers().firstValue(name).orElse(null);
	}

	static void gone(HttpResponse<byte[]> r, String detail) throws Exception {
		assertThat(r.statusCode()).as(new String(r.body())).isEqualTo(404);
		assertThat(json.readTree(r.body()).path("detail").asString()).isEqualTo(detail);
	}

	@Test
	void 서빙은_200_이고_바이트가_파일과_같고_헤더가_스펙_6절과_같다() throws Exception {
		for (String type : List.of("image/jpeg", "image/png")) {
			Stored s = stored(type, type.equals("image/png") ? png(40, 30) : jpeg(400, 300));
			HttpResponse<byte[]> r = f.http().bytes("GET", "/api/media/" + s.id());
			assertThat(r.statusCode()).as(type).isEqualTo(200);
			assertThat(r.body()).isEqualTo(Files.readAllBytes(s.file()));
			assertThat(header(r, "Content-Type")).isEqualTo(type);
			assertThat(header(r, "Content-Length")).isEqualTo(String.valueOf(Files.size(s.file())));
			assertThat(header(r, "Content-Disposition")).isEqualTo("inline");
			assertThat(header(r, "Cross-Origin-Resource-Policy")).isEqualTo("same-origin");
			assertThat(header(r, "X-Content-Type-Options")).isEqualTo("nosniff");
			assertThat(header(r, "Content-Security-Policy")).isEqualTo(dev.ondolithj.shared.SecurityConfig.API_CSP);
			assertThat(header(r, "X-Frame-Options")).isEqualTo("DENY");
			assertThat(header(r, "Referrer-Policy")).isEqualTo("strict-origin-when-cross-origin");
			// 덮어쓰지 않는다 — 사용자 답 Q22(스펙 18절 1)
			assertThat(header(r, "Cache-Control")).isEqualTo(CACHE);
		}
	}

	/** 6-F1 특성 시험: Range 는 206 이고 헤더는 200 과 같다(F2a 「사진 Range 206」의 안전망). */
	@Test
	void Range_는_206_이고_Content_Range_와_헤더가_그대로다() throws Exception {
		Stored s = stored("image/jpeg", jpeg(400, 300));
		HttpResponse<String> r = f.http().get("/api/media/" + s.id(), Map.of("Range", "bytes=0-9"));
		assertThat(r.statusCode()).isEqualTo(206);
		assertThat(header(r, "Content-Range")).isEqualTo("bytes 0-9/" + Files.size(s.file()));
		assertThat(header(r, "Content-Length")).isEqualTo("10");
		assertThat(header(r, "Content-Type")).isEqualTo("image/jpeg");
		assertThat(header(r, "Content-Disposition")).isEqualTo("inline");
		assertThat(header(r, "Cross-Origin-Resource-Policy")).isEqualTo("same-origin");
		assertThat(header(r, "Cache-Control")).isEqualTo(CACHE);
	}

	/** 2-E1 계획 해석 7: 썸네일 응답의 헤더는 본 사진과 같다(형식은 thumb_mime). 익명 응답에 세션 쿠키가 생기지 않는다. */
	@Test
	void 썸네일_서빙은_200_이고_헤더가_본_사진과_같다() throws Exception {
		for (String type : List.of("image/jpeg", "image/png")) {
			Stored s = stored(type, type.equals("image/png") ? png(1000, 800) : jpeg(1000, 800));
			Path thumb = Path.of(s.file() + "-thumb");
			HttpResponse<byte[]> r = f.http().bytes("GET", "/api/media/" + s.id() + "/thumb");
			assertThat(r.statusCode()).as(type).isEqualTo(200);
			assertThat(r.body()).isEqualTo(Files.readAllBytes(thumb));
			assertThat(header(r, "Content-Type")).isEqualTo(type);
			assertThat(header(r, "Content-Length")).isEqualTo(String.valueOf(Files.size(thumb)));
			assertThat(header(r, "Content-Disposition")).isEqualTo("inline");
			assertThat(header(r, "Cross-Origin-Resource-Policy")).isEqualTo("same-origin");
			assertThat(header(r, "X-Content-Type-Options")).isEqualTo("nosniff");
			assertThat(header(r, "Content-Security-Policy")).isEqualTo(dev.ondolithj.shared.SecurityConfig.API_CSP);
			assertThat(header(r, "X-Frame-Options")).isEqualTo("DENY");
			assertThat(header(r, "Cache-Control")).isEqualTo(CACHE);
			assertThat(r.headers().allValues("Set-Cookie")).noneMatch(v -> v.startsWith("SESSION="));
		}
	}

	/**
	 * 공개 응답은 세션·권한을 읽지 않는다(스펙 6절). 익명 쪽도 토큰 쿠키를 먼저 받아 둔다 — 체인이 토큰 쿠키 없는 요청에는 XSRF-TOKEN 을
	 * 심기 때문이다(모든 경로 공통). 세션 쿠키는 어느 쪽에도 생기지 않는다.
	 */
	@Test
	void 로그인_쿠키가_있어도_없어도_상태_헤더_이름_집합_바이트가_같고_Set_Cookie_가_없다() throws Exception {
		Stored s = stored("image/jpeg", jpeg(40, 30));
		String path = "/api/media/" + s.id();
		TestHttp anon = f.http();
		anon.get("/api/health");
		TestHttp editor = login(f, "editor").http();
		editor.get("/api/health");
		HttpResponse<byte[]> a = anon.bytes("GET", path), e = editor.bytes("GET", path);
		assertThat(a.statusCode()).isEqualTo(200);
		assertThat(e.statusCode()).isEqualTo(a.statusCode());
		assertThat(e.headers().map().keySet()).isEqualTo(a.headers().map().keySet());
		assertThat(e.body()).isEqualTo(a.body());
		assertThat(a.headers().allValues("Set-Cookie")).isEmpty();
		assertThat(e.headers().allValues("Set-Cookie")).isEmpty();
		HttpResponse<byte[]> fresh = f.http().bytes("GET", path);
		assertThat(fresh.statusCode()).isEqualTo(200);
		assertThat(fresh.headers().allValues("Set-Cookie")).noneMatch(v -> v.startsWith("SESSION="))
			.anyMatch(v -> v.startsWith("XSRF-TOKEN="));
	}

	@Test
	void HEAD_는_200_이고_본문이_없다() throws Exception {
		Stored s = stored("image/jpeg", jpeg(40, 30));
		HttpResponse<byte[]> r = f.http().bytes("HEAD", "/api/media/" + s.id());
		assertThat(r.statusCode()).isEqualTo(200);
		assertThat(header(r, "Content-Type")).isEqualTo("image/jpeg");
		assertThat(r.body()).isEmpty();
	}

	/**
	 * 2-E1 계획 해석 7: 썸네일은 thumb_mime 이 판정한다 — 옛 사진(thumb_mime NULL)은 그 이름의 파일이 디스크에 있어도 404 다. 본 사진의
	 * 404 둘은 1-C3 그대로다.
	 */
	@Test
	void 썸네일은_없는_id_UUID_아님_옛_사진_파일_없음이면_404() throws Exception {
		Stored s = stored("image/jpeg", jpeg(40, 30));
		TestHttp anon = f.http();
		gone(anon.bytes("GET", "/api/media/" + UUID.randomUUID()), GONE);
		// 형식이 틀린 경로 변수는 ApiErrors 의 기존 404(계획 「다르게 정한 것」 12)
		gone(anon.bytes("GET", "/api/media/x"), "찾을 수 없습니다");
		gone(anon.bytes("GET", "/api/media/" + UUID.randomUUID() + "/thumb"), GONE);
		gone(anon.bytes("GET", "/api/media/x/thumb"), "찾을 수 없습니다");
		// V17 전에 올린 꼴의 행 — 본 사진과 -thumb 파일을 심어 두어도 썸네일은 없다
		UUID old = UUID.randomUUID();
		String stored = "media/2026/12/" + old;
		Path file = f.uploads.resolve(stored), thumb = f.uploads.resolve(stored + "-thumb");
		Files.createDirectories(file.getParent());
		Files.copy(s.file(), file);
		Files.copy(s.file(), thumb);
		f.sql("INSERT INTO media (id, stored_path, mime_type, width, height, byte_size) VALUES (?, ?, 'image/jpeg', 40, 30, 1)", old,
				stored);
		try {
			assertThat(anon.bytes("GET", "/api/media/" + old).statusCode()).isEqualTo(200);
			gone(anon.bytes("GET", "/api/media/" + old + "/thumb"), GONE);
		}
		finally {
			f.sql("DELETE FROM media WHERE id = ?", old);
			Files.delete(file);
			Files.delete(thumb);
		}
		assertThat(anon.bytes("GET", "/api/media/" + s.id() + "/thumb").statusCode()).isEqualTo(200);
		Files.delete(Path.of(s.file() + "-thumb"));
		gone(anon.bytes("GET", "/api/media/" + s.id() + "/thumb"), GONE);
	}

	@Test
	void 대문자_uuid_도_같은_사진() throws Exception {
		Stored s = stored("image/jpeg", jpeg(40, 30));
		HttpResponse<byte[]> r = f.http().bytes("GET", "/api/media/" + s.id().toString().toUpperCase(java.util.Locale.ROOT));
		assertThat(r.statusCode()).isEqualTo(200);
		assertThat(r.body()).isEqualTo(Files.readAllBytes(s.file()));
	}

	@Test
	void 행은_있고_파일이_없으면_404() throws Exception {
		Stored s = stored("image/jpeg", jpeg(40, 30));
		Files.delete(s.file());
		gone(f.http().bytes("GET", "/api/media/" + s.id()), GONE);
	}

	/** 요청 id 는 SQL 인자로만 쓴다 — 경로는 행의 stored_path 로만 만든다. 행 없이 놓인 파일은 보이지 않는다. */
	@Test
	void 행이_없으면_그_이름의_파일이_있어도_404() throws Exception {
		Stored s = stored("image/jpeg", jpeg(40, 30));
		UUID stray = UUID.randomUUID();
		Path file = s.file().resolveSibling(stray.toString());
		Files.copy(s.file(), file);
		try {
			gone(f.http().bytes("GET", "/api/media/" + stray), GONE);
		}
		finally {
			Files.delete(file);
		}
	}

	/** 원시 소켓 — 클라이언트가 경로를 정리하지 않는다. 어느 것도 처리기에 닿지 않는다(본 값). */
	@Test
	void 경로_조작은_파일_시스템_경로가_되지_않는다() throws Exception {
		TestHttp anon = f.http();
		assertThat(anon.headersOnly("GET", "/api/media/..%2F..%2Fetc%2Fpasswd")).isEqualTo(400);
		assertThat(anon.headersOnly("GET", "/api/media/%2e%2e%2f%2e%2e%2fetc%2fpasswd")).isEqualTo(400);
		assertThat(anon.headersOnly("GET", "/api/media/../../etc/passwd")).isEqualTo(400);
		assertThat(anon.headersOnly("GET", "/api/media/..;/..;/etc/passwd")).isEqualTo(400);
	}

	@Test
	void GET_이_아닌_메서드는_막히고_파일과_행이_그대로다() throws Exception {
		Stored s = stored("image/jpeg", jpeg(40, 30));
		String path = "/api/media/" + s.id();
		long rows = rows(f);
		TestHttp anon = f.http();
		for (String method : List.of("POST", "PUT", "PATCH", "DELETE")) {
			assertThat(anon.send(method, path, "image/jpeg", jpeg(40, 30), false, false).statusCode()).as(method + " CSRF 없음")
				.isEqualTo(403);
			assertThat(anon.send(method, path, "image/jpeg", jpeg(40, 30), false, true).statusCode()).as(method + " CSRF 있음")
				.isEqualTo(405);
		}
		assertThat(rows(f)).isEqualTo(rows);
		assertThat(f.http().bytes("GET", path).body()).isEqualTo(Files.readAllBytes(s.file()));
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
