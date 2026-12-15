package dev.ondolithj.board;

import static dev.ondolithj.admin.MediaApiTest.LEN_10MIB;
import static dev.ondolithj.admin.MediaApiTest.auth;
import static dev.ondolithj.admin.MediaApiTest.count;
import static dev.ondolithj.admin.MediaApiTest.files;
import static dev.ondolithj.admin.MediaApiTest.jpeg;
import static dev.ondolithj.admin.MediaApiTest.noise;
import static dev.ondolithj.admin.MediaApiTest.png;
import static dev.ondolithj.admin.MediaApiTest.refused;
import static dev.ondolithj.admin.MediaApiTest.rows;
import static dev.ondolithj.admin.MediaApiTest.with;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.admin.MediaApiTest;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.shared.PhotoStore;
import dev.ondolithj.shared.Unverified;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import org.apache.catalina.connector.Connector;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * P-214 회원 사진 올리기(Phase 2 스펙 6.3·6.5·1.10, P2E-1·2). 처리 자리 대기는 0 — 바쁨 시험이 10초를 기다리지 않게(MediaApiTest 와 같다).
 * 시험이 SQL 로 넣은 게시판과 그 시험의 계정이 올린 사진 행은 finally 에서 지운다(업로드 파일은 픽스처가 지운다).
 */
class BoardMediaApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static final String NO_BOARD = "게시판을 찾을 수 없습니다";

	static final String VERIFY = "auth.email_verification_required";

	/** 공개 프리셋의 범위 행(PostsApiTest.PUBLIC 과 같다). */
	static final List<String> PUBLIC = PostsApiTest.PUBLIC;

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
		String email = "boardmedia" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = fx.user(email, roles);
		return new Login(id, fx.loginAs(email));
	}

	static Login login(String... roles) throws Exception {
		return login(f, roles);
	}

	/** SQL 게시판과 범위 행(「역할 키 권한 키」 글자). */
	static UUID board(AuthFixture fx, String slug, List<String> grants) throws SQLException {
		UUID id;
		try (Connection c = fx.db();
				PreparedStatement s = c.prepareStatement("INSERT INTO boards (slug, name) VALUES (?, '시험') RETURNING id")) {
			s.setString(1, slug);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				id = r.getObject(1, UUID.class);
			}
		}
		for (String g : grants) {
			String[] rk = g.split(" ");
			fx.sql("INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT r.id, p.id, ? FROM roles r, permissions p "
					+ "WHERE r.key = ? AND p.key = ?", id, rk[0], rk[1]);
		}
		return id;
	}

	static UUID board(String slug, List<String> grants) throws SQLException {
		return board(f, slug, grants);
	}

	static String path(String slug) {
		return "/api/boards/" + slug + "/media";
	}

	static HttpResponse<String> photo(TestHttp http, String slug, String type, byte[] body) throws Exception {
		return http.send("POST", path(slug), type, body, false, true);
	}

	static UUID created(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(201);
		JsonNode body = json.readTree(r.body());
		UUID id = UUID.fromString(body.get("id").asString());
		assertThat(body.get("url").asString()).isEqualTo("/api/media/" + id);
		assertThat(body.properties()).hasSize(2);
		return id;
	}

	/** 404 몸에서 경로가 든 instance 만 뺀 것. */
	static ObjectNode noBoard(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(404);
		ObjectNode body = (ObjectNode) json.readTree(r.body());
		assertThat(body.get("detail").asString()).isEqualTo(NO_BOARD);
		body.remove("instance");
		return body;
	}

	static String storedPath(AuthFixture fx, UUID media) throws SQLException {
		try (Connection c = fx.db(); PreparedStatement s = c.prepareStatement("SELECT stored_path FROM media WHERE id = ?")) {
			s.setObject(1, media);
			try (ResultSet r = s.executeQuery()) {
				assertThat(r.next()).isTrue();
				return r.getString(1);
			}
		}
	}

	static void unverify(UUID user) throws SQLException {
		f.sql("DELETE FROM settings WHERE key = ?", VERIFY);
		f.sql("UPDATE users SET email_verified_at = NULL WHERE id = ?", user);
	}

	static void reverify(UUID user) throws SQLException {
		f.sql("UPDATE users SET email_verified_at = now() WHERE id = ?", user);
	}

	/** SOI 뒤에 COM 표지 하나를 끼우고 EOI 뒤에 같은 글자를 붙인 JPEG(폴리글랏). */
	static byte[] polyglot(byte[] jpeg, String text) {
		byte[] t = text.getBytes(StandardCharsets.US_ASCII);
		int len = t.length + 2;
		byte[] out = new byte[jpeg.length + 4 + t.length + t.length];
		out[0] = jpeg[0];
		out[1] = jpeg[1];
		out[2] = (byte) 0xFF;
		out[3] = (byte) 0xFE;
		out[4] = (byte) (len >> 8);
		out[5] = (byte) len;
		System.arraycopy(t, 0, out, 6, t.length);
		System.arraycopy(jpeg, 2, out, 6 + t.length, jpeg.length - 2);
		System.arraycopy(t, 0, out, 4 + t.length + jpeg.length, t.length);
		return out;
	}

	static Semaphore slot(AuthFixture fx) {
		Object store = AopTestUtils.getUltimateTargetObject(fx.ctx.getBean(PhotoStore.class));
		return (Semaphore) ReflectionTestUtils.getField(store, "slot");
	}

	@Test
	void P2E_1_회원이_쓸_수_있는_게시판에_올리면_201_이고_행_파일_썸네일이_있으며_작업_로그가_없다() throws Exception {
		UUID b = board("bm-ok", PUBLIC);
		Login m = login();
		try {
			long logs = count(f, "SELECT count(*) FROM operation_logs");
			UUID id = created(photo(m.http(), "bm-ok", "image/jpeg", jpeg(1000, 800)));
			assertThat(count(f, "SELECT count(*) FROM media WHERE id = '" + id + "' AND uploader_id = '" + m.id()
					+ "' AND mime_type = 'image/jpeg' AND thumb_mime = 'image/jpeg' AND width = 1000 AND height = 800")).isOne();
			Path file = f.uploads.resolve(storedPath(f, id)), thumb = Path.of(file + "-thumb");
			for (Path p : List.of(file, thumb)) {
				assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(p))).as(p.getFileName().toString())
					.isEqualTo("rw-------");
			}
			BufferedImage t = ImageIO.read(thumb.toFile());
			assertThat(new int[] { t.getWidth(), t.getHeight() }).containsExactly(480, 384);
			// 회원 자기 쓰기는 작업 로그를 남기지 않는다(스펙 1.8)
			assertThat(count(f, "SELECT count(*) FROM operation_logs")).isEqualTo(logs);
		}
		finally {
			f.sql("DELETE FROM media WHERE uploader_id = ?", m.id());
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/**
	 * 스펙 1.10·6.5: 형식이 틀린 슬러그·없는 게시판·읽기만 되는 게시판·부여 없는 게시판은 같은 404 다. 존재(404)가 관문(403)보다 앞이라 미인증
	 * 계정에게도 쓸 수 없는 게시판은 404 이고, 쓸 수 있는 게시판에서만 관문 403 이다. 익명은 401.
	 */
	@Test
	void P2E_1_쓸_수_없는_없는_형식이_틀린_게시판은_같은_404_이고_미인증은_403_익명은_401() throws Exception {
		UUID pub = board("bm-pub", PUBLIC);
		UUID ro = board("bm-ro", List.of("member post.read"));
		UUID none = board("bm-none", List.of());
		Login m = login();
		try {
			long rows = rows(f), files = files(f.uploads);
			byte[] img = jpeg(40, 30);
			ObjectNode missing = noBoard(photo(m.http(), "bm-nope", "image/jpeg", img));
			for (String slug : List.of("bm-ro", "bm-none", "BM-PUB", "MX")) {
				assertThat(noBoard(photo(m.http(), slug, "image/jpeg", img))).as(slug).isEqualTo(missing);
			}
			unverify(m.id());
			for (String slug : List.of("bm-ro", "bm-none", "bm-nope")) {
				assertThat(noBoard(photo(m.http(), slug, "image/jpeg", img))).as("미인증 " + slug).isEqualTo(missing);
			}
			refused(photo(m.http(), "bm-pub", "image/jpeg", img), 403, Unverified.MESSAGE);
			assertThat(photo(f.http(), "bm-pub", "image/jpeg", img).statusCode()).as("익명").isEqualTo(401);
			assertThat(rows(f)).isEqualTo(rows);
			assertThat(files(f.uploads)).isEqualTo(files);
		}
		finally {
			reverify(m.id());
			f.sql("DELETE FROM boards WHERE id IN (?, ?, ?)", pub, ro, none);
		}
	}

	/** 1-C3 2.3 과 같은 겹: 권한·존재·관문이 본문 읽기보다 먼저다. 본문을 보내지 않아도 5초 안에 응답이 온다 — 서버가 본문을 기다렸다면 -1. */
	@Test
	void 권한이_먼저_본문을_보내지_않아도_5초_안에_401_404_403_이고_CSRF_없으면_403() throws Exception {
		UUID pub = board("bm-head", PUBLIC);
		UUID ro = board("bm-head-ro", List.of("member post.read"));
		Login unverified = login();
		try {
			long rows = rows(f), files = files(f.uploads);
			String[] head = { "Content-Type: image/jpeg", LEN_10MIB };
			TestHttp anon = f.http();
			assertThat(anon.headersOnly("POST", path("bm-head"), with(head, auth(anon, true)))).as("익명").isEqualTo(401);
			TestHttp member = login().http();
			assertThat(member.headersOnly("POST", path("bm-head-ro"), with(head, auth(member, true)))).as("읽기만").isEqualTo(404);
			assertThat(member.headersOnly("POST", path("bm-head"), with(head, auth(member, false)))).as("CSRF 없음").isEqualTo(403);
			unverify(unverified.id());
			assertThat(unverified.http().headersOnly("POST", path("bm-head"), with(head, auth(unverified.http(), true))))
				.as("미인증").isEqualTo(403);
			assertThat(rows(f)).isEqualTo(rows);
			assertThat(files(f.uploads)).isEqualTo(files);
		}
		finally {
			reverify(unverified.id());
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", pub, ro);
		}
	}

	/**
	 * P2E-1·해석 24: 자리는 A-310 과 P-214 가 함께 쓰는 하나다. A-310 이 본문을 반쯤 보내고 멈춘 사이(자리를 쥔 채 읽는 중) P-214 는 503 이고,
	 * A-310 은 마저 보내면 201 이다. 자리를 쥔 것은 서버 쪽 세마포어로 본다(MediaApiTest 「바쁘면_503…」 과 같은 까닭).
	 */
	@Test
	void P2E_1_A310_이_자리를_쥔_동안_P214_는_503_이고_A310_은_마저_201() throws Exception {
		UUID b = board("bm-busy", PUBLIC);
		Login editor = login("editor");
		Login member = login();
		try {
			byte[] img = jpeg(400, 300);
			int half = img.length / 2;
			CountDownLatch go = new CountDownLatch(1);
			InputStream slow = new InputStream() {
				int i;

				@Override
				public int read() throws IOException {
					byte[] one = new byte[1];
					return read(one, 0, 1) < 0 ? -1 : one[0] & 255;
				}

				@Override
				public int read(byte[] buf, int off, int len) throws IOException {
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
					System.arraycopy(img, i, buf, off, n);
					i += n;
					return n;
				}
			};
			CompletableFuture<HttpResponse<String>> pending = editor.http().sendStream("POST", MediaApiTest.MEDIA, "image/jpeg",
					() -> slow, true);
			try {
				Semaphore slot = slot(f);
				for (int t = 0; t < 2000 && slot.availablePermits() > 0; t++) {
					Thread.sleep(10);
				}
				assertThat(slot.availablePermits()).as("A-310 이 자리를 쥠").isZero();
				refused(photo(member.http(), "bm-busy", "image/jpeg", noise(100)), 503, "잠시 뒤 다시 시도하세요");
			}
			finally {
				go.countDown();
			}
			HttpResponse<String> done = pending.get(20, TimeUnit.SECONDS);
			assertThat(done.statusCode()).as(done.body()).isEqualTo(201);
		}
		finally {
			f.sql("DELETE FROM media WHERE uploader_id IN (?, ?)", editor.id(), member.id());
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/**
	 * P2E-2·스펙 1.10·해석 4: 회원마다 시간당 60장. 한도는 형식 검사보다 앞이라 61번째는 text/plain 이어도 415 가 아니라 429 이고, 본문을
	 * 보내지 않아도 바로 429 다. A-310 은 세지도 막히지도 않는다. 다른 회원은 같은 때 201.
	 */
	@Test
	void P2E_2_61번째_올리기는_429_이고_다른_회원은_201_이며_A310_은_세지도_막히지도_않는다() throws Exception {
		UUID b = board("bm-lim", PUBLIC);
		Login r = login("editor");
		Login other = login();
		try {
			byte[] img = png(4, 4);
			assertThat(MediaApiTest.upload(r.http(), "image/png", img).statusCode()).as("A-310 먼저").isEqualTo(201);
			for (int i = 0; i < 60; i++) {
				created(photo(r.http(), "bm-lim", "image/png", img));
			}
			HttpResponse<String> limited = photo(r.http(), "bm-lim", "text/plain", img);
			refused(limited, 429, "잠시 뒤 다시 시도하세요");
			assertThat(limited.headers().firstValue("Retry-After")).hasValueSatisfying(v -> assertThat(Long.parseLong(v)).isPositive());
			assertThat(r.http().headersOnly("POST", path("bm-lim"),
					with(new String[] { "Content-Type: image/jpeg", LEN_10MIB }, auth(r.http(), true)))).as("머리만").isEqualTo(429);
			assertThat(MediaApiTest.upload(r.http(), "image/png", img).statusCode()).as("A-310 나중").isEqualTo(201);
			created(photo(other.http(), "bm-lim", "image/png", img));
		}
		finally {
			f.sql("DELETE FROM media WHERE uploader_id IN (?, ?)", r.id(), other.id());
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 해석 4(S-10 과 같은 까닭): 같은 인스턴스면 키 상한을 함께 세서 올리기가 가입·재설정을 막는다. */
	@Test
	void 올리기_제한기는_가입_재설정의_hourlyLimiter_와_다른_인스턴스() {
		Object uploads = f.ctx.getBean("uploadLimiter");
		assertThat(uploads).isNotSameAs(f.ctx.getBean("hourlyLimiter")).isNotSameAs(f.ctx.getBean("rateLimiter"));
		Object controller = AopTestUtils.getUltimateTargetObject(f.ctx.getBean(PostsController.class));
		assertThat(ReflectionTestUtils.getField(controller, "uploads")).isSameAs(uploads);
	}

	/** 업로드 검증을 새로 만들지 않는다 — 1-C3 경로(형식 판별·재인코딩)를 그대로 지난다. 폴리글랏의 글자는 저장된 바이트에 남지 않는다. */
	@Test
	void 형식_위장과_폴리글랏은_1C3_검증으로_막히고_다시_인코딩된다() throws Exception {
		UUID b = board("bm-fmt", PUBLIC);
		Login m = login();
		try {
			TestHttp http = m.http();
			long rows = rows(f), files = files(f.uploads);
			refused(photo(http, "bm-fmt", "image/png", jpeg(40, 30)), 422, "사진 형식이 맞지 않습니다");
			byte[] html = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.US_ASCII);
			byte[] svg = "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>".getBytes(StandardCharsets.US_ASCII);
			refused(photo(http, "bm-fmt", "image/jpeg", html), 422, "사진을 읽을 수 없습니다");
			refused(photo(http, "bm-fmt", "image/png", svg), 422, "사진을 읽을 수 없습니다");
			for (String type : List.of("image/gif", "image/jpeg; charset=utf-8")) {
				refused(photo(http, "bm-fmt", type, jpeg(40, 30)), 415, "jpg·png 사진만 올릴 수 있습니다");
			}
			assertThat(rows(f)).isEqualTo(rows);
			assertThat(files(f.uploads)).isEqualTo(files);

			String mark = "<html><script>alert(1)</script>";
			byte[] in = polyglot(jpeg(600, 400), mark);
			assertThat(new String(in, StandardCharsets.ISO_8859_1)).contains("<script").contains("<html");
			UUID id = created(photo(http, "bm-fmt", "image/jpeg", in));
			Path file = f.uploads.resolve(storedPath(f, id));
			for (Path p : List.of(file, Path.of(file + "-thumb"))) {
				String stored = new String(Files.readAllBytes(p), StandardCharsets.ISO_8859_1);
				assertThat(stored).as(p.getFileName().toString()).doesNotContain("<script").doesNotContain("<html");
			}
			for (String suffix : List.of("", "/thumb")) {
				HttpResponse<byte[]> served = f.http().bytes("GET", "/api/media/" + id + suffix);
				assertThat(served.statusCode()).isEqualTo(200);
				assertThat(served.headers().firstValue("Content-Type")).hasValue("image/jpeg");
				assertThat(served.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
			}
		}
		finally {
			f.sql("DELETE FROM media WHERE uploader_id = ?", m.id());
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/**
	 * 사용자 승인 결정 「주소를 아는 누구나」(1-C 「사진 공개 범위」, 원문 GAP-33, 스펙 11절)를 고정한다. 비공개 게시판 비밀글 본문의 사진과
	 * 썸네일은 익명도 주소로 200 이다. 같은 익명에게 그 글은 404 이고 목록도 404 다. 이 시험이 바뀌면 사용자 결정이 바뀐 것이다.
	 */
	@Test
	void GAP_33_비공개_게시판_비밀글_본문의_사진과_썸네일은_익명도_주소로_200_이고_그_글은_404() throws Exception {
		UUID b = board("bm-gap", List.of("editor post.read", "editor post.write", "editor post.read_secret"));
		Login editor = login("editor");
		try {
			f.sql("UPDATE boards SET allow_secret = true WHERE id = ?", b);
			UUID media = created(photo(editor.http(), "bm-gap", "image/jpeg", jpeg(800, 600)));
			Map<String, Object> post = new LinkedHashMap<>();
			post.put("title", "사진 글");
			post.put("body_html", "<p><img src=\"/api/media/" + media + "\"></p>");
			post.put("secret", true);
			HttpResponse<String> w = editor.http().post("/api/boards/bm-gap/posts", json.writeValueAsString(post));
			assertThat(w.statusCode()).as(w.body()).isEqualTo(201);
			String postId = json.readTree(w.body()).get("id").asString();
			TestHttp anon = f.http();
			assertThat(anon.get("/api/boards/bm-gap/posts/" + postId).statusCode()).isEqualTo(404);
			HttpResponse<String> list = anon.get("/api/boards/bm-gap/posts");
			assertThat(list.statusCode()).isEqualTo(404);
			assertThat(list.body()).doesNotContain(postId).doesNotContain(media.toString());
			assertThat(anon.bytes("GET", "/api/media/" + media).statusCode()).isEqualTo(200);
			assertThat(anon.bytes("GET", "/api/media/" + media + "/thumb").statusCode()).isEqualTo(200);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
			f.sql("DELETE FROM media WHERE uploader_id = ?", editor.id());
		}
	}

	/**
	 * 해석 8: 자리 안의 본문 읽기에 전체 시한이 있다(시험은 1초). 본문을 200ms 마다 1바이트씩 끝없이 보내는 회원은 시한 뒤 자리를 놓고, 그
	 * 요청은 201 이 아니다(408 이거나 — 아직 보내는 중이라 — 연결 끊김). 이어 관리자 올리기는 201 이다. 시한을 넘긴 뒤 다음 바이트가 올 때
	 * 판정하므로 상한은 「시한 + 소켓 읽기 대기 한 번」이고, 아무것도 보내지 않는 연결은 커넥터의 connectionTimeout 에서 끊긴다(그 값을 고정한다).
	 */
	@Test
	void 본문을_조금씩_끝없이_보내는_회원은_시한_뒤_자리를_놓고_관리자_올리기는_201() throws Exception {
		try (AuthFixture slowFx = new AuthFixture().start(false, "--ondolithj.media.wait=PT0S", "--ondolithj.media.read-limit=PT1S")) {
			Connector connector = ((TomcatWebServer) ((WebServerApplicationContext) slowFx.ctx).getWebServer()).getTomcat()
				.getConnector();
			// 4-B P4B-1: 유휴 시한 20초가 요청 줄·본문 읽기·쓰기·keep-alive 에 함께 걸린다
			assertThat(connector.getProperty("connectionTimeout")).isEqualTo(20000);
			assertThat(connector.getProperty("keepAliveTimeout")).isEqualTo(20000);
			board(slowFx, "bm-slow", PUBLIC);
			Login member = login(slowFx);
			Login editor = login(slowFx, "editor");
			long rows = rows(slowFx);
			AtomicBoolean stop = new AtomicBoolean();
			InputStream drip = new InputStream() {
				@Override
				public int read() throws IOException {
					byte[] one = new byte[1];
					return read(one, 0, 1) < 0 ? -1 : one[0] & 255;
				}

				@Override
				public int read(byte[] buf, int off, int len) throws IOException {
					if (stop.get()) {
						return -1;
					}
					try {
						Thread.sleep(200);
					}
					catch (InterruptedException e) {
						throw new InterruptedIOException();
					}
					buf[off] = (byte) 0xFF;
					return 1;
				}
			};
			CompletableFuture<HttpResponse<String>> pending = member.http().sendStream("POST", path("bm-slow"), "image/jpeg",
					() -> drip, true);
			try {
				Semaphore slot = slot(slowFx);
				for (int t = 0; t < 2000 && slot.availablePermits() > 0; t++) {
					Thread.sleep(10);
				}
				assertThat(slot.availablePermits()).as("회원이 자리를 쥠").isZero();
				long held = System.nanoTime();
				while (slot.availablePermits() == 0 && System.nanoTime() - held < TimeUnit.SECONDS.toNanos(3)) {
					Thread.sleep(10);
				}
				assertThat(slot.availablePermits()).as("3초 안에 자리를 놓음").isOne();
			}
			finally {
				stop.set(true);
			}
			try {
				assertThat(pending.get(10, TimeUnit.SECONDS).statusCode()).isNotEqualTo(201);
			}
			catch (ExecutionException | TimeoutException e) {
				// 아직 보내는 중에 서버가 응답·종료 — 201 이 아니다
				pending.cancel(true);
			}
			assertThat(MediaApiTest.upload(editor.http(), "image/jpeg", jpeg(40, 30)).statusCode()).isEqualTo(201);
			assertThat(rows(slowFx)).isEqualTo(rows + 1);
		}
	}

	/**
	 * 최종 검토 I-1: 본문을 느리게 보내 자리를 60초씩 쥐는 회원이 시간당 60번이면 한 시간 내내 올리기를 막는다. 본문 읽기 시한(408)을
	 * 넘긴 시도는 10번으로 센다(한도 20 → 두 번째 408 뒤 다음 시도는 429).
	 */
	@Test
	void 시한을_넘긴_올리기는_열_번으로_세어_자리_점유를_줄인다() throws Exception {
		try (AuthFixture fx2 = new AuthFixture().start(false, "--ondolithj.media.wait=PT0S", "--ondolithj.media.read-limit=PT1S",
				"--ondolithj.rate-limit.upload-per-hour=20")) {
			board(fx2, "bm-weight", PUBLIC);
			Login member = login(fx2);
			byte[] img = png(4, 4);
			for (int round = 0; round < 2; round++) {
				AtomicBoolean stop = new AtomicBoolean();
				InputStream drip = new InputStream() {
					@Override
					public int read() throws IOException {
						byte[] one = new byte[1];
						return read(one, 0, 1) < 0 ? -1 : one[0] & 255;
					}

					@Override
					public int read(byte[] buf, int off, int len) throws IOException {
						if (stop.get()) {
							return -1;
						}
						try {
							Thread.sleep(200);
						}
						catch (InterruptedException e) {
							throw new InterruptedIOException();
						}
						buf[off] = (byte) 0xFF;
						return 1;
					}
				};
				CompletableFuture<HttpResponse<String>> pending = member.http().sendStream("POST", path("bm-weight"), "image/jpeg",
						() -> drip, true);
				Semaphore slot = slot(fx2);
				for (int t = 0; t < 2000 && slot.availablePermits() > 0; t++) {
					Thread.sleep(10);
				}
				long held = System.nanoTime();
				while (slot.availablePermits() == 0 && System.nanoTime() - held < TimeUnit.SECONDS.toNanos(5)) {
					Thread.sleep(10);
				}
				stop.set(true);
				try {
					pending.get(10, TimeUnit.SECONDS);
				}
				catch (ExecutionException | TimeoutException e) {
					pending.cancel(true);
				}
				// 한도 20 에서 408 한 번 = 10 — 둘째 408 직후 합이 20 이라 그다음은 429
				Thread.sleep(200);
			}
			assertThat(photo(member.http(), "bm-weight", "image/png", img).statusCode()).isEqualTo(429);
		}
	}
}
