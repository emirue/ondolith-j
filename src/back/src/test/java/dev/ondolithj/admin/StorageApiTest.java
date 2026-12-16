package dev.ondolithj.admin;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import dev.ondolithj.mail.TestResolver;
import dev.ondolithj.shared.FakeBucket;
import java.net.InetAddress;
import java.net.ServerSocket;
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
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-210 파일 저장소(6-F2): 설정 화면과, S3 로 둔 업로드가 같은 주소·같은 권한 검사로 내려받히는지. 버킷은 루프백의 엄격한 가짜(FakeBucket)다 — 시험은 실제
 * AWS 로 나가지 않는다(AWS 이름은 TestResolver 가 늘 못 푼다).
 */
@ExtendWith(OutputCaptureExtension.class)
class StorageApiTest {

	static final String API = "/api/admin/storage";

	static final String BUCKET = "uploads-6f2";

	static final String KEY_ID = "fake-access-key-6f2";

	static final String SECRET = "fake-secret-key-6f2-not-real";

	static final String REGION = "ap-northeast-2";

	static final String SUPERUSER_ONLY = "파일 저장소 설정은 최고 관리자만 바꿀 수 있습니다";

	static final String UNREACHABLE = "저장소에 닿지 못했습니다. 엔드포인트 주소와 네트워크를 확인하세요. 저장하지 않았습니다.";

	static final List<String> PUBLIC = List.of("anonymous post.read", "member post.read", "member post.write");

	static final List<String> MEMBERS = List.of("member post.read", "member post.write");

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static AuthFixture f;

	static FakeBucket bucket;

	static TestHttp admin;

	@BeforeAll
	static void start() throws Exception {
		// 지우기 묶음 시한(운영 30초)을 줄인다 — 가짜 버킷의 보통 지우기는 몇 밀리초다
		f = new AuthFixture().startShop(false, "--ondolithj.storage.remove-budget=2s");
		bucket = new FakeBucket(BUCKET, KEY_ID, REGION);
		admin = login("admin");
	}

	@AfterAll
	static void stop() {
		bucket.close();
		f.close();
	}

	static int mark;

	@BeforeEach
	void mark() throws SQLException {
		mark = allLogs().size();
	}

	@AfterEach
	void reset() throws SQLException {
		f.sql("DELETE FROM settings WHERE key LIKE 'storage.%'");
		bucket.rejectCode = null;
		bucket.rejectOnly = null;
		bucket.missingDenied = false;
		bucket.redirectTo = null;
		bucket.hold = null;
	}

	/** from 번째 뒤로 버킷이 받은 이 메서드의 요청 수. */
	static long requests(int from, String method) {
		return bucket.seen.subList(from, bucket.seen.size()).stream().filter(s -> s.method().equals(method)).count();
	}

	static void until(BooleanSupplier done, String what) throws InterruptedException {
		long end = System.nanoTime() + 5_000_000_000L;
		while (!done.getAsBoolean()) {
			assertThat(System.nanoTime() - end).as("5초 안에: " + what).isNegative();
			Thread.sleep(10);
		}
	}

	static HttpResponse<String> uploadPhoto() {
		try {
			return MediaApiTest.upload(admin, "image/png", MediaApiTest.png(40, 30));
		}
		catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	static List<String> warns(CapturedOutput out, String text) {
		return out.getAll().lines().filter(l -> l.contains(text)).toList();
	}

	static TestHttp login(String... roles) throws Exception {
		String email = "storage" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, roles);
		return f.loginAs(email);
	}

	/** 가짜 버킷을 가리키는 S3 설정 칸(경로 방식). */
	static Map<String, Object> s3() {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("backend", "s3");
		m.put("endpoint", bucket.endpoint());
		m.put("region", REGION);
		m.put("bucket", BUCKET);
		m.put("access_key", KEY_ID);
		m.put("secret_key", SECRET);
		m.put("path_style", true);
		return m;
	}

	static Map<String, Object> with(Map<String, Object> m, Object... kv) {
		Map<String, Object> out = new LinkedHashMap<>(m);
		for (int i = 0; i < kv.length; i += 2) {
			out.put((String) kv[i], kv[i + 1]);
		}
		return out;
	}

	static HttpResponse<String> save(TestHttp http, Map<String, Object> body) throws Exception {
		return http.post(API, json.writeValueAsString(body));
	}

	static HttpResponse<String> verify(TestHttp http, Map<String, Object> body) throws Exception {
		return http.post(API + "/verify", json.writeValueAsString(body));
	}

	static void saved(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
	}

	static void useBucket() throws Exception {
		saved(save(admin, s3()));
	}

	static void useLocal() throws Exception {
		saved(save(admin, with(s3(), "backend", "local", "secret_key", "")));
	}

	static Map<String, String> settings() throws SQLException {
		Map<String, String> m = new TreeMap<>();
		try (Connection c = f.db();
				ResultSet r = c.createStatement().executeQuery("SELECT key, value FROM settings WHERE key LIKE 'storage.%'")) {
			while (r.next()) {
				m.put(r.getString(1), r.getString(2));
			}
		}
		return m;
	}

	/** 이 시험이 남긴 A-210 작업 로그 요약(작업 로그는 지울 수 없어 시험 시작 때의 수 뒤만). */
	static List<String> logs() throws SQLException {
		List<String> all = allLogs();
		return all.subList(mark, all.size());
	}

	static List<String> allLogs() throws SQLException {
		List<String> out = new ArrayList<>();
		try (Connection c = f.db();
				ResultSet r = c.createStatement().executeQuery(
						"SELECT summary FROM operation_logs WHERE target_id = 'storage' ORDER BY created_at, id")) {
			while (r.next()) {
				out.add(r.getString(1));
			}
		}
		return out;
	}

	static long count(String sql) throws SQLException {
		return MediaApiTest.count(f, sql);
	}

	static String one(String sql, Object id) throws SQLException {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement(sql)) {
			s.setObject(1, id);
			try (ResultSet r = s.executeQuery()) {
				assertThat(r.next()).as(sql).isTrue();
				return r.getString(1);
			}
		}
	}

	static JsonNode body(HttpResponse<String> r) {
		return json.readTree(r.body());
	}

	/** 문제 응답에 서버 문장·주소·키가 없다. */
	static void clean(HttpResponse<String> r) {
		assertThat(r.body()).doesNotContain(FakeBucket.MESSAGE, "127.0.0.1", Integer.toString(bucket.port()), SECRET, KEY_ID,
				"169.254", "amazonaws");
	}

	static UUID media() throws Exception {
		HttpResponse<String> r = MediaApiTest.upload(admin, "image/png", MediaApiTest.png(40, 30));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
		return UUID.fromString(body(r).get("id").asString());
	}

	static String mediaKey(UUID id) throws SQLException {
		return one("SELECT stored_path FROM media WHERE id = ?", id);
	}

	/** 첨부를 받는 게시판(SQL, 범위 행 「역할 키 권한 키」)과 그 글 하나. [게시판 slug, 글 id]. */
	static String[] post(TestHttp member, List<String> grants) throws Exception {
		String slug = "st-" + SEQ.incrementAndGet();
		UUID board;
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement(
						"INSERT INTO boards (slug, name, allow_attachments) VALUES (?, '시험', true) RETURNING id")) {
			s.setString(1, slug);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				board = r.getObject(1, UUID.class);
			}
		}
		for (String g : grants) {
			String[] rk = g.split(" ");
			f.sql("INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT r.id, p.id, ? FROM roles r, permissions p "
					+ "WHERE r.key = ? AND p.key = ?", board, rk[0], rk[1]);
		}
		HttpResponse<String> r = member.post("/api/boards/" + slug + "/posts",
				json.writeValueAsString(Map.of("title", "첨부 글", "body_html", "<p>본문</p>")));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
		return new String[] { slug, body(r).get("id").asString() };
	}

	static HttpResponse<String> attach(TestHttp member, String[] post, byte[] bytes) throws Exception {
		return member.send("POST", "/api/boards/" + post[0] + "/posts/" + post[1] + "/attachments", "text/plain", bytes, false, true,
				"X-File-Name: a.txt");
	}

	static UUID attachment(TestHttp member, String[] post, byte[] bytes) throws Exception {
		HttpResponse<String> r = attach(member, post, bytes);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
		return UUID.fromString(body(r).get("id").asString());
	}

	static String attachmentKey(UUID id) throws SQLException {
		return one("SELECT stored_path FROM attachments WHERE id = ?", id);
	}

	static boolean local(String key) {
		return Files.exists(f.uploads.resolve(key));
	}

	/** 내려받기 응답 머리(날짜·길이·새 CSRF 토큰 밖). 로컬과 버킷이 같아야 한다. */
	static Map<String, List<String>> headers(HttpResponse<?> r) {
		Map<String, List<String>> h = new TreeMap<>(r.headers().map());
		h.keySet().removeAll(Set.of("date", "content-length", "set-cookie", ":status"));
		return h;
	}

	static byte[] text(String s) {
		return s.getBytes(StandardCharsets.UTF_8);
	}

	static int closedPort() throws Exception {
		try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
			return s.getLocalPort();
		}
	}

	// --- 서빙 ---

	@Test
	void S3_면_사진_첨부_상품_사진이_로컬에_없고_같은_주소_같은_머리로_내려받힌다() throws Exception {
		UUID before = media();
		HttpResponse<byte[]> localServed = f.http().bytes("GET", "/api/media/" + before);
		assertThat(localServed.statusCode()).isEqualTo(200);

		useBucket();
		UUID photo = media();
		String key = mediaKey(photo);
		assertThat(local(key)).isFalse();
		assertThat(local(key + "-thumb")).isFalse();
		assertThat(bucket.object(key)).isPresent();
		assertThat(bucket.object(key + "-thumb")).isPresent();
		HttpResponse<byte[]> served = f.http().bytes("GET", "/api/media/" + photo);
		assertThat(served.statusCode()).isEqualTo(200);
		assertThat(served.body()).isEqualTo(bucket.object(key).orElseThrow());
		assertThat(served.headers().firstValueAsLong("Content-Length")).hasValue(served.body().length);
		// 6-F1 특성: 로컬도 Last-Modified·ETag 를 내지 않는다(Spring 은 Resource 에서 만들지 않는다) — 버킷도 같은 머리다
		assertThat(headers(served)).isEqualTo(headers(localServed)).doesNotContainKeys("last-modified", "etag");
		assertThat(f.http().bytes("GET", "/api/media/" + photo + "/thumb").body()).isEqualTo(bucket.object(key + "-thumb").orElseThrow());
		// Range 는 객체 길이(HEAD 메타데이터)로 만든다
		HttpResponse<String> part = f.http().get("/api/media/" + photo, Map.of("Range", "bytes=0-9"));
		assertThat(part.statusCode()).isEqualTo(206);
		assertThat(part.headers().firstValue("Content-Range")).hasValue("bytes 0-9/" + served.body().length);

		TestHttp member = login("member");
		String[] post = post(member, PUBLIC);
		byte[] text = text("버킷에 둔 첨부 " + UUID.randomUUID());
		UUID att = attachment(member, post, text);
		assertThat(local(attachmentKey(att))).isFalse();
		HttpResponse<byte[]> download = f.http().bytes("GET", "/api/attachments/" + att);
		assertThat(download.statusCode()).isEqualTo(200);
		assertThat(download.body()).isEqualTo(text);
		assertThat(download.headers().firstValue("Content-Disposition")).hasValueSatisfying(v -> assertThat(v).startsWith("attachment"));

		UUID product = ProductsApiTest.product(f, "st-prod-" + SEQ.incrementAndGet(), 1000, true);
		HttpResponse<String> up = admin.send("POST", "/api/admin/shop/products/" + product + "/images", "image/png",
				MediaApiTest.png(40, 30), false, true);
		assertThat(up.statusCode()).as(up.body()).isEqualTo(201);
		UUID image = UUID.fromString(body(up).get("id").asString());
		String imageKey = one("SELECT stored_path FROM product_images WHERE id = ?", image);
		assertThat(local(imageKey)).isFalse();
		HttpResponse<byte[]> shop = f.http().bytes("GET", "/api/shop/images/" + image);
		assertThat(shop.statusCode()).isEqualTo(200);
		assertThat(shop.body()).isEqualTo(bucket.object(imageKey).orElseThrow());
	}

	@Test
	void 비공개_게시판_첨부는_버킷에_있어도_404_이고_버킷에_묻지도_않는다() throws Exception {
		useBucket();
		TestHttp member = login("member");
		String[] post = post(member, MEMBERS);
		UUID att = attachment(member, post, text("회원만"));
		String key = attachmentKey(att);
		assertThat(bucket.object(key)).isPresent();
		int seen = bucket.seen.size();
		assertThat(f.http().get("/api/attachments/" + att).statusCode()).isEqualTo(404);
		assertThat(bucket.seen).hasSize(seen);
		assertThat(member.bytes("GET", "/api/attachments/" + att).body()).isEqualTo(text("회원만"));
	}

	@Test
	void 바꾸기_전_로컬_파일은_계속_보이고_로컬로_되돌려도_버킷_파일이_보인다() throws Exception {
		UUID old = media();
		assertThat(local(mediaKey(old))).isTrue();
		useBucket();
		int seen = bucket.seen.size();
		assertThat(f.http().bytes("GET", "/api/media/" + old).statusCode()).isEqualTo(200);
		// 로컬을 먼저 읽는다 — 버킷에 묻지 않는다
		assertThat(bucket.seen).hasSize(seen);

		UUID inBucket = media();
		useLocal();
		assertThat(settings()).containsKey("storage.s3.secret_key");
		HttpResponse<byte[]> r = f.http().bytes("GET", "/api/media/" + inBucket);
		assertThat(r.statusCode()).isEqualTo(200);
		assertThat(r.body()).isEqualTo(bucket.object(mediaKey(inBucket)).orElseThrow());
		UUID after = media();
		assertThat(local(mediaKey(after))).isTrue();
		assertThat(bucket.object(mediaKey(after))).isEmpty();
	}

	@Test
	void 버킷_설정을_바꾸면_다음_올리기부터_새_버킷에_둔다() throws Exception {
		try (FakeBucket other = new FakeBucket(BUCKET, KEY_ID, REGION)) {
			useBucket();
			UUID first = media();
			saved(save(admin, with(s3(), "endpoint", other.endpoint())));
			UUID second = media();
			assertThat(bucket.object(mediaKey(first))).isPresent();
			assertThat(other.object(mediaKey(second))).isPresent();
			assertThat(bucket.object(mediaKey(second))).isEmpty();
		}
	}

	@Test
	void 지우기는_로컬과_버킷_양쪽이다() throws Exception {
		TestHttp member = login("member");
		String[] post = post(member, PUBLIC);
		UUID att = attachment(member, post, text("양쪽"));
		String key = attachmentKey(att);
		assertThat(local(key)).isTrue();
		useBucket();
		bucket.put(key, text("버킷 사본"));
		assertThat(member.post("/api/attachments/" + att + "/delete", "").statusCode()).isEqualTo(204);
		assertThat(local(key)).isFalse();
		assertThat(bucket.object(key)).isEmpty();
	}

	/** 익명 경로라 버킷 GET 은 요청당 많아야 하나다: HEAD 는 몸을 열지 않고, 여러 구간 Range 는 구간마다 객체를 처음부터 받으므로 무시하고 전체 200(RFC 9110 14.2). */
	@Test
	void 버킷_객체의_HEAD_는_몸을_받지_않고_여러_구간_Range_는_전체_200_이다() throws Exception {
		TestHttp member = login("member");
		String[] post = post(member, PUBLIC);
		String body = "0123456789".repeat(10);
		UUID localAtt = attachment(member, post, text(body));
		useBucket();
		UUID att = attachment(member, post, text(body));
		String path = "/api/attachments/" + att;

		int from = bucket.seen.size();
		assertThat(f.http().headersOnly("HEAD", path)).isEqualTo(200);
		// HEAD 에도 Spring 은 Range 를 적용해 구간 앞을 건너뛴다(copyRange 는 덜 건너뛰면 던진다)
		assertThat(f.http().headersOnly("HEAD", path, "Range: bytes=10-19")).isEqualTo(206);
		assertThat(requests(from, "GET")).isZero();

		from = bucket.seen.size();
		HttpResponse<String> many = f.http().get(path, Map.of("Range", "bytes=0-0,50-50,99-99"));
		assertThat(many.statusCode()).isEqualTo(200);
		assertThat(many.body()).isEqualTo(body);
		assertThat(requests(from, "GET")).isEqualTo(1);

		HttpResponse<String> one = f.http().get(path, Map.of("Range", "bytes=10-19"));
		assertThat(one.statusCode()).isEqualTo(206);
		assertThat(one.body()).isEqualTo("0123456789");
		// 로컬 파일은 그대로 — 여러 구간도 206
		assertThat(f.http().get("/api/attachments/" + localAtt, Map.of("Range", "bytes=0-0,50-50")).statusCode()).isEqualTo(206);
	}

	@Test
	void 지우기_묶음은_시한_하나이고_넘기면_남은_키는_WARN_만_남기고_성공한다(CapturedOutput out) throws Exception {
		useBucket();
		TestHttp member = login("member");
		String[] post = post(member, PUBLIC);
		String first = attachmentKey(attachment(member, post, text("하나")));
		String second = attachmentKey(attachment(member, post, text("둘")));
		bucket.hold = "DELETE";
		long t = System.nanoTime();
		assertThat(member.post("/api/boards/" + post[0] + "/posts/" + post[1] + "/delete", "").statusCode()).isEqualTo(204);
		// 시한(이 시험은 2초)이 붙잡힌 버킷 호출도 끊는다 — 소켓 시한(30초)까지 기다리지 않는다
		assertThat(Duration.ofNanos(System.nanoTime() - t)).isLessThan(Duration.ofSeconds(10));
		assertThat(count("SELECT count(*) FROM attachments WHERE stored_path IN ('" + first + "', '" + second + "')")).isZero();
		List<String> warns = warns(out, "첨부 파일을 지우지 못했습니다");
		for (String key : List.of(first, second)) {
			assertThat(warns).as(key).anyMatch(l -> l.contains(key));
		}
	}

	@Test
	void 버킷에_올리는_동안에도_다른_사진의_처리_자리가_잡힌다() throws Exception {
		useBucket();
		int from = bucket.seen.size();
		bucket.hold = "PUT";
		CompletableFuture<HttpResponse<String>> a, b;
		try {
			a = CompletableFuture.supplyAsync(StorageApiTest::uploadPhoto);
			until(() -> requests(from, "PUT") == 1, "첫 사진이 버킷에 닿는다");
			// 처리 자리를 쥔 채 올리면 둘째는 자리를 기다린다(ondolithj.media.wait 10초) — 버킷에 닿지 못한다
			b = CompletableFuture.supplyAsync(StorageApiTest::uploadPhoto);
			until(() -> requests(from, "PUT") == 2, "첫 사진이 버킷에 붙잡힌 동안 둘째가 처리를 마치고 버킷에 닿는다");
		}
		finally {
			bucket.hold = null;
		}
		assertThat(a.get().statusCode()).as(a.get().body()).isEqualTo(201);
		assertThat(b.get().statusCode()).as(b.get().body()).isEqualTo(201);
	}

	@Test
	void 저장_위치가_로컬이면_닿지_않는_버킷은_없는_파일로_본다(CapturedOutput out) throws Exception {
		UUID photo = media();
		Files.delete(f.uploads.resolve(mediaKey(photo)));
		// 로컬 저장은 연결 확인을 하지 않는다 — 닿지 않는 주소도 저장된다
		saved(save(admin, with(s3(), "backend", "local", "endpoint", "http://127.0.0.1:" + closedPort())));
		assertThat(f.http().get("/api/media/" + photo).statusCode()).isEqualTo(404);
		assertThat(warns(out, "버킷을 읽지 못한 파일은 없는 것으로 봅니다")).hasSize(1);
	}

	@Test
	void S3_인데_시크릿이_열리지_않으면_로컬에_없는_파일_읽기와_버킷_지우기가_오류다(CapturedOutput out) throws Exception {
		TestHttp member = login("member");
		String[] post = post(member, PUBLIC);
		UUID att = attachment(member, post, text("로컬에 둔 첨부"));
		String key = attachmentKey(att);
		UUID photo = media();
		Files.delete(f.uploads.resolve(mediaKey(photo)));
		useBucket();
		f.sql("UPDATE settings SET value = 'v1.AAAA' WHERE key = 'storage.s3.secret_key'");
		assertThat(f.http().get("/api/media/" + photo).statusCode()).isEqualTo(500);
		assertThat(member.post("/api/attachments/" + att + "/delete", "").statusCode()).isEqualTo(204);
		assertThat(local(key)).isFalse();
		assertThat(warns(out, "첨부 파일을 지우지 못했습니다")).anyMatch(l -> l.contains(key));
	}

	/** 버킷 클라이언트가 SdkException 이 아닌 예외를 던져도(전환 순간 닫힌 클라이언트·깨진 설정) 행을 지운 뒤라 WARN 이다 — 500 이 아니다. */
	@Test
	void 버킷_클라이언트를_만들지_못해도_지우기는_WARN_이고_로컬_저장의_읽기는_404(CapturedOutput out) throws Exception {
		TestHttp member = login("member");
		String[] post = post(member, PUBLIC);
		UUID att = attachment(member, post, text("깨진 설정"));
		String key = attachmentKey(att);
		UUID photo = media();
		Files.delete(f.uploads.resolve(mediaKey(photo)));
		saved(save(admin, with(s3(), "backend", "local")));
		f.sql("UPDATE settings SET value = 'http://bad host' WHERE key = 'storage.s3.endpoint'");
		assertThat(member.post("/api/attachments/" + att + "/delete", "").statusCode()).isEqualTo(204);
		assertThat(local(key)).isFalse();
		assertThat(warns(out, "첨부 파일을 지우지 못했습니다")).anyMatch(l -> l.contains(key));
		assertThat(f.http().get("/api/media/" + photo).statusCode()).isEqualTo(404);
	}

	@Test
	void 버킷이_거부하면_올리기가_실패하고_로컬에도_행에도_남지_않는다() throws Exception {
		useBucket();
		bucket.rejectCode = "AccessDenied";
		long media = count("SELECT count(*) FROM media");
		long files = MediaApiTest.files(f.uploads);
		Set<String> keys = bucket.keys();
		HttpResponse<String> r = MediaApiTest.upload(admin, "image/png", MediaApiTest.png(40, 30));
		assertThat(r.statusCode()).isEqualTo(500);
		clean(r);

		TestHttp member = login("member");
		bucket.rejectCode = null;
		String[] post = post(member, PUBLIC);
		bucket.rejectCode = "AccessDenied";
		long attachments = count("SELECT count(*) FROM attachments");
		HttpResponse<String> a = attach(member, post, text("실패"));
		assertThat(a.statusCode()).isEqualTo(500);
		clean(a);

		assertThat(count("SELECT count(*) FROM media")).isEqualTo(media);
		assertThat(count("SELECT count(*) FROM attachments")).isEqualTo(attachments);
		assertThat(MediaApiTest.files(f.uploads)).isEqualTo(files);
		assertThat(bucket.keys()).isEqualTo(keys);
	}

	/** 열리지 않는 시크릿(설정 파일의 봉인 키가 바뀜): 저장 위치가 로컬이면 버킷이 없는 것처럼, S3 면 오류 — 조용히 로컬로 쓰지 않는다. */
	@Test
	void 열리지_않는_시크릿은_로컬이면_로컬로_계속하고_S3_면_올리기가_실패한다() throws Exception {
		useBucket();
		f.sql("UPDATE settings SET value = 'v1.AAAA' WHERE key = 'storage.s3.secret_key'");
		JsonNode view = body(admin.get(API));
		assertThat(view.get("secret_key_set").asBoolean()).isTrue();
		assertThat(view.get("secret_key_unreadable").asBoolean()).isTrue();
		long files = MediaApiTest.files(f.uploads);
		assertThat(MediaApiTest.upload(admin, "image/png", MediaApiTest.png(40, 30)).statusCode()).isEqualTo(500);
		assertThat(MediaApiTest.files(f.uploads)).isEqualTo(files);

		f.sql("DELETE FROM settings WHERE key = 'storage.backend'");
		int seen = bucket.seen.size();
		UUID photo = media();
		assertThat(local(mediaKey(photo))).isTrue();
		assertThat(bucket.seen).hasSize(seen);
	}

	// --- 설정 화면 ---

	@Test
	void 조회는_시크릿을_싣지_않고_superuser_가_아니면_can_manage_가_거짓이다() throws Exception {
		JsonNode empty = body(admin.get(API));
		assertThat(empty.get("backend").asString()).isEqualTo("local");
		assertThat(empty.get("secret_key_set").asBoolean()).isFalse();
		assertThat(empty.get("can_manage").asBoolean()).isTrue();

		useBucket();
		HttpResponse<String> r = admin.get(API);
		assertThat(r.statusCode()).isEqualTo(200);
		assertThat(r.body()).doesNotContain(SECRET);
		JsonNode v = body(r);
		assertThat(v.get("backend").asString()).isEqualTo("s3");
		assertThat(v.get("endpoint").asString()).isEqualTo(bucket.endpoint());
		assertThat(v.get("region").asString()).isEqualTo(REGION);
		assertThat(v.get("bucket").asString()).isEqualTo(BUCKET);
		assertThat(v.get("access_key").asString()).isEqualTo(KEY_ID);
		assertThat(v.get("secret_key_set").asBoolean()).isTrue();
		assertThat(v.get("secret_key_unreadable").asBoolean()).isFalse();
		assertThat(v.get("path_style").asBoolean()).isTrue();

		TestHttp operator = login("operator");
		assertThat(body(operator.get(API)).get("can_manage").asBoolean()).isFalse();
		assertThat(login("member").get(API).statusCode()).isEqualTo(403);
	}

	@Test
	void superuser_가_아니면_저장도_연결_확인도_403_이고_기록하지_않는다() throws Exception {
		TestHttp operator = login("operator");
		long logs = count("SELECT count(*) FROM operation_logs");
		int seen = bucket.seen.size();
		for (HttpResponse<String> r : List.of(save(operator, s3()), verify(operator, s3()))) {
			MediaApiTest.refused(r, 403, SUPERUSER_ONLY);
		}
		assertThat(settings()).isEmpty();
		assertThat(count("SELECT count(*) FROM operation_logs")).isEqualTo(logs);
		assertThat(bucket.seen).hasSize(seen);
	}

	@Test
	void 재인증_창이_닫혔으면_저장도_연결_확인도_403_이고_버킷에_가지_않는다() throws Exception {
		TestHttp http = login("admin");
		f.reauthAt(http, null);
		int seen = bucket.seen.size();
		for (HttpResponse<String> r : List.of(save(http, s3()), verify(http, s3()))) {
			assertThat(r.statusCode()).isEqualTo(403);
			assertThat(body(r).get("type").asString()).isEqualTo("urn:ondolithj:problem:reauth-required");
		}
		assertThat(settings()).isEmpty();
		assertThat(bucket.seen).hasSize(seen);
	}

	@Test
	void 칸_형식이_틀리면_422_errors() throws Exception {
		Map<String, Object> bad = with(s3(), "backend", "ftp", "endpoint", "http://h.test/path", "region", "AP-NE",
				"bucket", "Up_6f2", "access_key", "a b", "secret_key", "x".repeat(201));
		HttpResponse<String> r = save(admin, bad);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
		assertThat(body(r).get("errors").propertyNames()).containsExactlyInAnyOrder("backend", "endpoint", "region", "bucket",
				"access_key", "secret_key");
		for (String endpoint : List.of("ftp://h.test", "http://user@h.test", "http://h.test?x=1", "http://h.test#f", "h.test",
				"http://", "http://h.test/" + "a".repeat(200))) {
			HttpResponse<String> e = verify(admin, with(s3(), "endpoint", endpoint));
			assertThat(e.statusCode()).as(endpoint).isEqualTo(422);
			assertThat(body(e).get("errors").propertyNames()).as(endpoint).containsExactly("endpoint");
		}
		// 끝 / 하나는 받고 떼어 저장한다
		saved(save(admin, with(s3(), "endpoint", bucket.endpoint() + "/")));
		assertThat(settings()).containsEntry("storage.s3.endpoint", bucket.endpoint());
		assertThat(bucket.seen).isNotEmpty();
	}

	@Test
	void S3_인데_빈_칸이면_422_이고_저장된_시크릿이_있으면_시크릿_칸은_비어도_된다() throws Exception {
		HttpResponse<String> r = save(admin, with(s3(), "region", "", "bucket", "", "access_key", "", "secret_key", ""));
		assertThat(r.statusCode()).isEqualTo(422);
		assertThat(body(r).get("errors").propertyNames()).containsExactlyInAnyOrder("region", "bucket", "access_key", "secret_key");
		assertThat(settings()).isEmpty();
		// 로컬이면 S3 칸은 비어도 된다
		saved(save(admin, with(s3(), "backend", "local", "endpoint", "", "region", "", "bucket", "", "access_key", "",
				"secret_key", "", "path_style", false)));
		assertThat(settings()).isEmpty();

		useBucket();
		String sealed = settings().get("storage.s3.secret_key");
		assertThat(sealed).isNotBlank().doesNotContain(SECRET);
		saved(save(admin, with(s3(), "secret_key", "")));
		assertThat(settings().get("storage.s3.secret_key")).isEqualTo(sealed);
		saved(verify(admin, with(s3(), "secret_key", "")));
	}

	@Test
	void 연결_확인_거부는_422_와_오류_코드뿐이고_설정은_그대로다() throws Exception {
		Map<String, String> before = settings();
		bucket.rejectCode = "NoSuchBucket";
		for (HttpResponse<String> r : List.of(save(admin, s3()), verify(admin, s3()))) {
			assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
			JsonNode p = body(r);
			assertThat(p.get("code").asString()).isEqualTo("NoSuchBucket");
			assertThat(p.get("detail").asString()).isEqualTo(
					"저장소가 거부했습니다 (NoSuchBucket). 버킷이 없습니다 — 이름과 리전을 확인하세요. 저장하지 않았습니다.");
			clean(r);
		}
		assertThat(settings()).isEqualTo(before);
		assertThat(logs()).containsExactly("파일 저장소 연결 확인: 거부 NoSuchBucket", "파일 저장소 연결 확인: 거부 NoSuchBucket");
	}

	@Test
	void 없는_키를_거부로_답하면_ListBucket_안내다() throws Exception {
		bucket.missingDenied = true;
		HttpResponse<String> r = save(admin, s3());
		assertThat(r.statusCode()).isEqualTo(422);
		assertThat(body(r).get("code").asString()).isEqualTo("s3:ListBucket");
		assertThat(body(r).get("detail").asString()).contains("s3:ListBucket", "404", "500", "저장하지 않았습니다");
		assertThat(settings()).isEmpty();
	}

	@Test
	void 닿지_못하면_502_이고_주소를_싣지_않는다(CapturedOutput out) throws Exception {
		int port = closedPort();
		HttpResponse<String> r = save(admin, with(s3(), "endpoint", "http://127.0.0.1:" + port));
		MediaApiTest.refused(r, 502, UNREACHABLE);
		assertThat(r.body()).doesNotContain(Integer.toString(port));
		assertThat(settings()).isEmpty();
		assertThat(logs()).containsExactly("파일 저장소 연결 확인: 닿지 못함");
		assertThat(out.getAll()).contains("파일 저장소 연결 확인: 닿지 못함").doesNotContain(":" + port);
	}

	@Test
	void 이름이_메타데이터_대역으로_풀리면_502_이고_버킷에_가지_않는다() throws Exception {
		TestResolver.answer("meta.storage.test", InetAddress.getByName("169.254.169.254"));
		int seen = bucket.seen.size();
		HttpResponse<String> r = verify(admin, with(s3(), "endpoint", "http://meta.storage.test:" + bucket.port()));
		MediaApiTest.refused(r, 502, UNREACHABLE);
		assertThat(TestResolver.lookups("meta.storage.test")).isPositive();
		assertThat(bucket.seen).hasSize(seen);
	}

	@Test
	void 엔드포인트가_비면_리전의_AWS_주소다_시험에서는_풀리지_않아_502() throws Exception {
		String aws = BUCKET + ".s3." + REGION + ".amazonaws.com";
		int lookups = TestResolver.lookups(aws);
		HttpResponse<String> r = verify(admin, with(s3(), "endpoint", "", "path_style", false));
		MediaApiTest.refused(r, 502, UNREACHABLE);
		assertThat(TestResolver.lookups(aws)).isGreaterThan(lookups);
	}

	@Test
	void 저장은_연결_확인을_지난_뒤이고_작업_로그에_키_값이_없다(CapturedOutput out) throws Exception {
		useBucket();
		// 연결 확인의 시험 객체는 지우고 간다(버킷은 시험끼리 나눠 쓴다 — 다른 시험의 업로드가 있다)
		assertThat(bucket.keys()).noneMatch(k -> k.startsWith("ondolith-j-check/"));
		assertThat(settings()).containsEntry("storage.backend", "s3").containsEntry("storage.s3.bucket", BUCKET)
			.containsEntry("storage.s3.region", REGION).containsEntry("storage.s3.access_key", KEY_ID)
			.containsEntry("storage.s3.endpoint", bucket.endpoint()).containsEntry("storage.s3.path_style", "1")
			.containsKey("storage.s3.secret_key");
		useLocal();
		assertThat(settings()).doesNotContainKey("storage.backend").containsKey("storage.s3.secret_key");
		assertThat(logs()).containsExactly("파일 저장소 연결 확인: 성공",
				"파일 저장소 설정 변경: 저장 위치 로컬 → S3, 버킷 (없음) → " + BUCKET + ", 엔드포인트 (없음) → " + bucket.endpoint(),
				"파일 저장소 설정 변경: 저장 위치 S3 → 로컬");
		assertThat(String.join("\n", logs())).doesNotContain(SECRET, KEY_ID);
		assertThat(out.getAll()).doesNotContain(SECRET, "Signature=", "AWS4-HMAC-SHA256");
		// 연결 확인 단독도 기록한다
		saved(verify(admin, s3()));
		assertThat(logs()).last().isEqualTo("파일 저장소 연결 확인: 성공");
		Map<String, Object> pathOff = with(s3(), "backend", "local", "path_style", false, "secret_key", "");
		saved(save(admin, pathOff));
		assertThat(settings()).doesNotContainKey("storage.s3.path_style");
		assertThat(new HashMap<>(settings())).doesNotContainValue(SECRET);
	}
}
