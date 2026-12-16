package dev.ondolithj.board;

import static dev.ondolithj.admin.MediaApiTest.auth;
import static dev.ondolithj.admin.MediaApiTest.count;
import static dev.ondolithj.admin.MediaApiTest.png;
import static dev.ondolithj.admin.MediaApiTest.refused;
import static dev.ondolithj.admin.MediaApiTest.with;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.admin.MediaApiTest;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.board.BoardMediaApiTest.Login;
import dev.ondolithj.shared.Unverified;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.ContentDisposition;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 첨부 올리기(2-E2 스펙 6.3·6.5 ①~⑪, P2E-10·11·12·14·16). 게시판은 SQL(공개 프리셋 + allow_attachments), 글은 HTTP 로 쓴다. 시험이 만든
 * 게시판은 finally 에서 지운다(글·첨부 행은 CASCADE, 업로드 파일은 픽스처가 지운다).
 */
class AttachmentsApiTest {

	static final JsonMapper json = JsonMapper.builder().build();

	static final List<String> PUBLIC = PostsApiTest.PUBLIC;

	static final String NO_POST = "글을 찾을 수 없습니다";

	static final String BAD_TYPE = "허용되지 않는 파일 형식입니다";

	static final String LEN_20MIB = "Content-Length: 20971520";

	static final String NO_ATTACHMENT = "첨부를 찾을 수 없습니다";

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().start(false);
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	static Login login(AuthFixture fx, String... roles) throws Exception {
		return BoardMediaApiTest.login(fx, roles);
	}

	/** 공개 프리셋 게시판 + 첨부 허용. */
	static UUID board(AuthFixture fx, String slug, List<String> grants) throws SQLException {
		UUID id = BoardMediaApiTest.board(fx, slug, grants);
		fx.sql("UPDATE boards SET allow_attachments = true WHERE id = ?", id);
		return id;
	}

	static UUID board(String slug) throws SQLException {
		return board(f, slug, PUBLIC);
	}

	static UUID post(TestHttp http, String slug) throws Exception {
		HttpResponse<String> r = http.post("/api/boards/" + slug + "/posts",
				json.writeValueAsString(Map.of("title", "첨부 글", "body_html", "<p>본문</p>")));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
		return UUID.fromString(json.readTree(r.body()).get("id").asString());
	}

	static String path(String slug, UUID post) {
		return "/api/boards/" + slug + "/posts/" + post + "/attachments";
	}

	/** 프런트의 encodeURIComponent 와 같은 꼴(공백은 %20). */
	static String enc(String name) {
		return URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20");
	}

	static HttpResponse<String> upload(TestHttp http, String slug, UUID post, String type, String name, byte[] body)
			throws Exception {
		return http.send("POST", path(slug, post), type, body, false, true, "X-File-Name: " + enc(name));
	}

	static UUID created(HttpResponse<String> r, String name, long size) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(201);
		JsonNode body = json.readTree(r.body());
		assertThat(body.properties()).hasSize(3);
		assertThat(body.get("name").asString()).isEqualTo(name);
		assertThat(body.get("size").asLong()).isEqualTo(size);
		return UUID.fromString(body.get("id").asString());
	}

	static byte[] text(String s) {
		return s.getBytes(StandardCharsets.UTF_8);
	}

	static Path month(AuthFixture fx) {
		LocalDate today = LocalDate.now(ZoneOffset.UTC);
		return fx.uploads.resolve(String.format("attachments/%04d/%02d", today.getYear(), today.getMonthValue()));
	}

	/** 달 폴더의 보통 파일 수(임시 파일 포함). */
	static long files(AuthFixture fx) throws IOException {
		return MediaApiTest.files(month(fx));
	}

	/** 달 폴더의 임시 파일(.up-*) 수. */
	static long ups(AuthFixture fx) throws IOException {
		if (!Files.exists(month(fx))) {
			return 0;
		}
		try (Stream<Path> s = Files.list(month(fx))) {
			return s.filter(p -> p.getFileName().toString().startsWith(".up-")).count();
		}
	}

	static long attachments(AuthFixture fx) throws SQLException {
		return count(fx, "SELECT count(*) FROM attachments");
	}

	/** 첨부 행 한 줄(칸 이름 → 글자). */
	static Map<String, String> row(AuthFixture fx, UUID id) throws SQLException {
		try (Connection c = fx.db();
				PreparedStatement s = c.prepareStatement(
						"SELECT post_id, stored_path, original_name, mime_type, byte_size FROM attachments WHERE id = ?")) {
			s.setObject(1, id);
			try (ResultSet r = s.executeQuery()) {
				assertThat(r.next()).as("첨부 행 " + id).isTrue();
				Map<String, String> out = new HashMap<>();
				for (String c2 : List.of("post_id", "stored_path", "original_name", "mime_type", "byte_size")) {
					out.put(c2, r.getString(c2));
				}
				return out;
			}
		}
	}

	/** 404 몸에서 경로가 든 instance 만 뺀 것. */
	static ObjectNode noPost(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(404);
		ObjectNode body = (ObjectNode) json.readTree(r.body());
		assertThat(body.get("detail").asString()).isEqualTo(NO_POST);
		body.remove("instance");
		return body;
	}

	/** 첨부 404 몸에서 경로가 든 instance 만 뺀 것. */
	static ObjectNode gone(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(404);
		ObjectNode body = (ObjectNode) json.readTree(r.body());
		assertThat(body.get("detail").asString()).isEqualTo(NO_ATTACHMENT);
		body.remove("instance");
		return body;
	}

	static String download(UUID id) {
		return "/api/attachments/" + id;
	}

	static HttpResponse<String> deleteOwn(TestHttp http, UUID id) throws Exception {
		return http.post("/api/attachments/" + id + "/delete", "");
	}

	static Path file(AuthFixture fx, UUID id) throws SQLException {
		return fx.uploads.resolve(row(fx, id).get("stored_path"));
	}

	static void await(BooleanSupplier ok, String what) throws InterruptedException {
		for (int t = 0; t < 1000 && !ok.getAsBoolean(); t++) {
			Thread.sleep(10);
		}
		assertThat(ok.getAsBoolean()).as(what).isTrue();
	}

	static BooleanSupplier upsAtLeastOne(AuthFixture fx) {
		return () -> {
			try {
				return ups(fx) > 0;
			}
			catch (IOException e) {
				throw new IllegalStateException(e);
			}
		};
	}

	static void unverify(UUID user) throws SQLException {
		f.sql("DELETE FROM settings WHERE key = ?", BoardMediaApiTest.VERIFY);
		f.sql("UPDATE users SET email_verified_at = NULL WHERE id = ?", user);
	}

	static void reverify(UUID user) throws SQLException {
		f.sql("UPDATE users SET email_verified_at = now() WHERE id = ?", user);
	}

	/** 1바이트를 200ms 마다 보내다 stop 이 서면 끝나는 본문. */
	static InputStream drip(AtomicBoolean stop) {
		return new InputStream() {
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
				buf[off] = 'a';
				return 1;
			}
		};
	}

	/** 앞 조각을 보내고 go 가 열릴 때까지 기다린 뒤 나머지를 보내는 본문. */
	static InputStream paused(byte[] first, byte[] rest, CountDownLatch go) {
		return new InputStream() {
			int step;

			@Override
			public int read() throws IOException {
				byte[] one = new byte[1];
				return read(one, 0, 1) < 0 ? -1 : one[0] & 255;
			}

			@Override
			public int read(byte[] buf, int off, int len) throws IOException {
				byte[] part = switch (step++) {
					case 0 -> first;
					case 1 -> {
						try {
							if (!go.await(20, TimeUnit.SECONDS)) {
								throw new IOException("래치 시한");
							}
						}
						catch (InterruptedException e) {
							throw new InterruptedIOException();
						}
						yield rest;
					}
					default -> null;
				};
				if (part == null) {
					return -1;
				}
				System.arraycopy(part, 0, buf, off, part.length);
				return part.length;
			}
		};
	}

	@Test
	void P2E_10_정상_첨부는_201_이고_행_파일_권한이_맞으며_작업_로그가_없다() throws Exception {
		UUID b = board("at-ok");
		Login m = login(f);
		try {
			UUID p = post(m.http(), "at-ok");
			long logs = count(f, "SELECT count(*) FROM operation_logs");
			byte[] body = text("첨부 메모\n둘째 줄\n");
			UUID id = created(upload(m.http(), "at-ok", p, "text/plain", "메모 1.txt", body), "메모 1.txt", body.length);
			Map<String, String> r = row(f, id);
			assertThat(r).containsEntry("post_id", p.toString()).containsEntry("mime_type", "text/plain")
				.containsEntry("original_name", "메모 1.txt").containsEntry("byte_size", Integer.toString(body.length));
			assertThat(r.get("stored_path")).matches("^attachments/[0-9]{4}/[0-9]{2}/[0-9a-f-]{36}$");
			Path file = f.uploads.resolve(r.get("stored_path"));
			assertThat(Files.readAllBytes(file)).isEqualTo(body);
			assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file))).isEqualTo("rw-------");
			assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(month(f)))).isEqualTo("rwx------");
			assertThat(ups(f)).isZero();
			assertThat(count(f, "SELECT count(*) FROM operation_logs")).isEqualTo(logs);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/**
	 * 4중 검증(스펙 6.5 ⑦⑧⑨, P2E-10): 확장자·선언·내용이 각각 같은 422 문구다(어느 검사인지 말하지 않는다). WARN 은 내용 판별 거절에만 한 줄씩이고
	 * 확장자와 판별 결과만 담는다 — 확장자·선언은 본문 앞에서 거절해 판별 결과가 없다(해석 5).
	 */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void P2E_10_네_겹_검증은_각각_422_이고_문구가_같다(CapturedOutput out) throws Exception {
		UUID b = board("at-four");
		Login m = login(f);
		try {
			UUID p = post(m.http(), "at-four");
			long rows = attachments(f), files = files(f);
			byte[] png = png(4, 4), zip = AttachmentTypesTest.zip();
			List<Object[]> cases = List.of(new Object[] { "a.exe", "application/octet-stream", text("MZ") },
					new Object[] { "a.png", "application/pdf", png }, new Object[] { "a.png", "image/png", zip },
					new Object[] { "a.csv", "text/csv", png });
			for (Object[] c : cases) {
				HttpResponse<String> r = upload(m.http(), "at-four", p, (String) c[1], (String) c[0], (byte[]) c[2]);
				refused(r, 422, BAD_TYPE);
				assertThat(json.readTree(r.body()).has("errors")).as(c[0] + " " + c[1]).isFalse();
			}
			assertThat(attachments(f)).isEqualTo(rows);
			assertThat(files(f)).isEqualTo(files);
			assertThat(ups(f)).isZero();
			List<String> warns = out.getAll().lines().filter(l -> l.contains("첨부 거부(형식)")).toList();
			assertThat(warns).hasSize(2);
			assertThat(warns.get(0)).contains("ext=png detected=application/zip").doesNotContain("a.png");
			assertThat(warns.get(1)).contains("ext=csv detected=image/png").doesNotContain("a.csv");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	@Test
	void P2E_10_비표준_선언은_지나고_저장_MIME_은_표_값이다() throws Exception {
		UUID b = board("at-zip");
		Login m = login(f);
		try {
			UUID p = post(m.http(), "at-zip");
			byte[] zip = AttachmentTypesTest.zip();
			UUID id = created(upload(m.http(), "at-zip", p, "application/x-zip-compressed", "묶음.zip", zip), "묶음.zip", zip.length);
			assertThat(row(f, id)).containsEntry("mime_type", "application/zip");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** Review Focus 5·해석 23: 0바이트는 byte_size CHECK 의 500 이 아니라 같은 422 다. 대문자 확장자는 소문자로 본다. */
	@Test
	void 빈_파일은_500_이_아니라_422_이고_대문자_확장자는_받는다() throws Exception {
		UUID b = board("at-edge");
		Login m = login(f);
		try {
			UUID p = post(m.http(), "at-edge");
			long rows = attachments(f);
			refused(upload(m.http(), "at-edge", p, "text/plain", "a.txt", new byte[0]), 422, BAD_TYPE);
			assertThat(attachments(f)).isEqualTo(rows);
			assertThat(ups(f)).isZero();
			UUID id = created(upload(m.http(), "at-edge", p, "application/pdf", "REPORT.PDF", AttachmentTypesTest.PDF), "REPORT.PDF",
					AttachmentTypesTest.PDF.length);
			assertThat(row(f, id)).containsEntry("mime_type", "application/pdf");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	@Test
	void P2E_11_20MiB_는_201_이고_한_바이트_넘으면_413_이며_chunked_도_413_이고_임시_파일이_없다() throws Exception {
		UUID b = board("at-big");
		Login m = login(f);
		try {
			UUID p = post(m.http(), "at-big");
			long rows = attachments(f);
			byte[] big = new byte[20_971_520];
			Arrays.fill(big, (byte) 'a');
			created(upload(m.http(), "at-big", p, "text/plain", "big.txt", big), "big.txt", big.length);
			byte[] over = Arrays.copyOf(big, big.length + 1);
			over[big.length] = 'a';
			HttpResponse<String> filtered = upload(m.http(), "at-big", p, "text/plain", "big.txt", over);
			refused(filtered, 413, "요청 본문이 너무 큽니다");
			HttpResponse<String> chunked = m.http().send("POST", path("at-big", p), "text/plain", over, true, true,
					"X-File-Name: big.txt");
			refused(chunked, 413, "파일이 너무 큽니다 (한 파일에 20MB 까지)");
			assertThat(attachments(f)).isEqualTo(rows + 1);
			assertThat(ups(f)).isZero();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	@Test
	void P2E_11_열한_번째는_409_이고_옮긴_파일이_남지_않는다() throws Exception {
		UUID b = board("at-ten");
		Login m = login(f);
		try {
			UUID p = post(m.http(), "at-ten");
			long files = files(f);
			for (int i = 0; i < 10; i++) {
				created(upload(m.http(), "at-ten", p, "text/plain", "a" + i + ".txt", text("메모 " + i)), "a" + i + ".txt",
						text("메모 " + i).length);
			}
			refused(upload(m.http(), "at-ten", p, "text/plain", "b.txt", text("열한 번째")), 409, "첨부는 글마다 10개까지입니다");
			assertThat(count(f, "SELECT count(*) FROM attachments WHERE post_id = '" + p + "'")).isEqualTo(10);
			assertThat(files(f)).isEqualTo(files + 10);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 스펙 6.5 ⑪·P2E-11: 10개 판정은 글 행 잠금 안의 count 다. 원시 연결이 글 행을 쥔 동안 두 올리기가 잠금을 기다리고, 놓으면 하나만 201 이다. */
	@Test
	void P2E_11_아홉_개일_때_동시_두_요청은_하나만_201_이고_열_개를_넘지_않는다() throws Exception {
		UUID b = board("at-race");
		Login m = login(f);
		try {
			UUID p = post(m.http(), "at-race");
			long files = files(f);
			for (int i = 0; i < 9; i++) {
				created(upload(m.http(), "at-race", p, "text/plain", "a" + i + ".txt", text("메모")), "a" + i + ".txt", text("메모").length);
			}
			List<CompletableFuture<HttpResponse<String>>> pending = new ArrayList<>();
			try (Connection c = f.db()) {
				c.setAutoCommit(false);
				try (PreparedStatement s = c.prepareStatement("SELECT id FROM posts WHERE id = ? FOR UPDATE")) {
					s.setObject(1, p);
					s.executeQuery().close();
				}
				for (int i = 0; i < 2; i++) {
					pending.add(m.http().sendStream("POST", path("at-race", p), "text/plain",
							() -> new ByteArrayInputStream(text("동시")), true, "X-File-Name: c.txt"));
				}
				f.awaitLockWaiters(2);
				c.commit();
			}
			List<Integer> codes = new ArrayList<>();
			for (CompletableFuture<HttpResponse<String>> r : pending) {
				codes.add(r.get(20, TimeUnit.SECONDS).statusCode());
			}
			assertThat(codes).containsExactlyInAnyOrder(201, 409);
			assertThat(count(f, "SELECT count(*) FROM attachments WHERE post_id = '" + p + "'")).isEqualTo(10);
			assertThat(files(f)).isEqualTo(files + 10);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/**
	 * 스펙 1.10·6.5 ①~⑤, P2E-12: 본문을 한 바이트도 보내지 않아도 5초 안에 401·404·403·409 이고, 머리만 보낸 .exe 도 422 다(해석 5). 404
	 * 는 남의 글·숨긴 자기 글·쓰기 부여를 뺀 게시판의 자기 글·쓸 수 있는 다른 게시판 슬러그·옮긴 자기 글의 옛 슬러그·없는 글이고, 몸이 모두 없는
	 * 글의 몸과 같다(Review Focus 2). 존재가 관문 앞이라 미인증이어도 쓸 수 없는 글은 404, 관문이 끔 앞이라 끔 + 미인증은 403 이다.
	 */
	@Test
	void P2E_12_익명_401_남의_글_못_읽는_글_다른_슬러그_404_미인증_403_끔_409_이고_모두_본문_전() throws Exception {
		UUID gate = board("at-gate");
		UUID ro = board(f, "at-gate-ro", List.of("anonymous post.read", "member post.read"));
		UUID other = board("at-gate-other");
		UUID off = BoardMediaApiTest.board(f, "at-gate-off", PUBLIC);
		Login m = login(f);
		Login o = login(f);
		try {
			UUID mine = post(m.http(), "at-gate");
			UUID theirs = post(o.http(), "at-gate");
			UUID hidden = post(m.http(), "at-gate");
			f.sql("UPDATE posts SET status = 'hidden' WHERE id = ?", hidden);
			UUID moved = post(m.http(), "at-gate");
			f.sql("UPDATE posts SET board_id = ? WHERE id = ?", other, moved);
			UUID offPost = post(m.http(), "at-gate-off");
			UUID roPost = UUID.randomUUID();
			f.sql("INSERT INTO posts (id, board_id, author_id, title, body, body_html) VALUES (?, ?, ?, '글', 'a', '<p>a</p>')", roPost,
					ro, m.id());
			long rows = attachments(f), files = files(f);
			List<String> notFound = List.of(path("at-gate", theirs), path("at-gate", hidden), path("at-gate-ro", roPost),
					path("at-gate-other", mine), path("at-gate", moved), path("at-gate", UUID.randomUUID()));

			TestHttp anon = f.http();
			String[] text = { "Content-Type: text/plain", "X-File-Name: a.txt", LEN_20MIB };
			assertThat(anon.headersOnly("POST", path("at-gate", mine), with(auth(anon, true), text))).as("익명").isEqualTo(401);
			for (String p : notFound) {
				assertThat(m.http().headersOnly("POST", p, with(auth(m.http(), true), text))).as(p).isEqualTo(404);
			}
			ObjectNode missing = noPost(m.http().send("POST", notFound.getLast(), "text/plain", text("a"), false, true,
					"X-File-Name: a.txt"));
			for (String p : notFound) {
				assertThat(noPost(m.http().send("POST", p, "text/plain", text("a"), false, true, "X-File-Name: a.txt"))).as(p)
					.isEqualTo(missing);
			}
			assertThat(m.http().headersOnly("POST", path("at-gate-off", offPost), with(auth(m.http(), true), text))).as("끔")
				.isEqualTo(409);
			refused(m.http().send("POST", path("at-gate-off", offPost), "text/plain", text("a"), false, true, "X-File-Name: a.txt"),
					409, "이 게시판에는 파일을 첨부할 수 없습니다");
			String[] exe = { "Content-Type: application/octet-stream", "X-File-Name: a.exe", LEN_20MIB };
			assertThat(m.http().headersOnly("POST", path("at-gate", mine), with(auth(m.http(), true), exe))).as(".exe 머리만")
				.isEqualTo(422);
			unverify(m.id());
			assertThat(m.http().headersOnly("POST", path("at-gate", mine), with(auth(m.http(), true), text))).as("미인증")
				.isEqualTo(403);
			refused(m.http().send("POST", path("at-gate", mine), "text/plain", text("a"), false, true, "X-File-Name: a.txt"), 403,
					Unverified.MESSAGE);
			assertThat(m.http().headersOnly("POST", path("at-gate-ro", roPost), with(auth(m.http(), true), text)))
				.as("미인증 + 쓸 수 없음").isEqualTo(404);
			assertThat(m.http().headersOnly("POST", path("at-gate-off", offPost), with(auth(m.http(), true), text)))
				.as("미인증 + 끔").isEqualTo(403);
			assertThat(attachments(f)).isEqualTo(rows);
			assertThat(files(f)).isEqualTo(files);
		}
		finally {
			reverify(m.id());
			f.sql("DELETE FROM boards WHERE id IN (?, ?, ?, ?)", gate, ro, other, off);
		}
	}

	/**
	 * 스펙 6.5 ⑤⑥: 한도와 디스크는 본문 앞이다. 한 문맥(한도 2, 디스크 여유 최대)에서 머리만 보낸 두 요청은 503(한도에 센다), 셋째는 429 이다 —
	 * 한도가 디스크보다 앞이라는 것도 함께 보인다.
	 */
	@Test
	void P2E_12_한도_429_와_디스크_503_은_본문_전이다() throws Exception {
		try (AuthFixture fx = new AuthFixture().start(false, "--ondolithj.rate-limit.upload-per-hour=2",
				"--ondolithj.media.min-free=9223372036854775807")) {
			board(fx, "at-lim", PUBLIC);
			Login m = login(fx);
			UUID p = post(m.http(), "at-lim");
			String[] head = with(auth(m.http(), true), "Content-Type: text/plain", "X-File-Name: a.txt", LEN_20MIB);
			assertThat(m.http().headersOnly("POST", path("at-lim", p), head)).as("디스크 1").isEqualTo(503);
			assertThat(m.http().headersOnly("POST", path("at-lim", p), head)).as("디스크 2").isEqualTo(503);
			assertThat(m.http().headersOnly("POST", path("at-lim", p), head)).as("한도").isEqualTo(429);
			HttpResponse<String> limited = upload(m.http(), "at-lim", p, "text/plain", "a.txt", text("a"));
			refused(limited, 429, "잠시 뒤 다시 시도하세요");
			assertThat(limited.headers().firstValue("Retry-After")).hasValueSatisfying(v -> assertThat(Long.parseLong(v)).isPositive());
		}
	}

	/** 스펙 6.5 ⑪·P2E-12: ②와 ⑪ 사이(임시 파일이 생긴 뒤)에 글을 다른 게시판으로 옮기면 잠금 안의 다시 보기가 404 이고 옮긴 파일까지 지운다. */
	@Test
	void P2E_12_올리는_중_글을_다른_게시판으로_옮기면_404_이고_행도_파일도_남지_않는다() throws Exception {
		midway("at-mv", "UPDATE posts SET board_id = (SELECT id FROM boards WHERE slug = 'at-mv-to') WHERE id = ?");
	}

	/** Review Focus 4: 올리는 중 글이 지워지면 404 이고 행도 파일도 남지 않는다. */
	@Test
	void 올리는_중_글이_지워지면_404_이고_행도_파일도_남지_않는다() throws Exception {
		midway("at-del", "DELETE FROM posts WHERE id = ?");
	}

	private void midway(String slug, String sql) throws Exception {
		UUID b = board(slug);
		UUID to = board(slug + "-to");
		Login m = login(f);
		try {
			UUID p = post(m.http(), slug);
			long files = files(f);
			CountDownLatch go = new CountDownLatch(1);
			CompletableFuture<HttpResponse<String>> pending;
			try {
				pending = m.http().sendStream("POST", path(slug, p), "text/plain",
						() -> paused(text("첫 조각\n"), text("나머지\n"), go), true, "X-File-Name: a.txt");
				await(upsAtLeastOne(f), "임시 파일이 생김(②~⑦ 지남)");
				f.sql(sql, p);
			}
			finally {
				go.countDown();
			}
			assertThat(noPost(pending.get(20, TimeUnit.SECONDS)).get("detail").asString()).isEqualTo(NO_POST);
			assertThat(count(f, "SELECT count(*) FROM attachments WHERE post_id = '" + p + "'")).isZero();
			assertThat(files(f)).isEqualTo(files);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", b, to);
		}
	}

	/** 해석 25·P2E-14: 이름 규칙은 422 errors.name 이다. 한글·따옴표·이모지는 그대로 저장한다. */
	@Test
	void P2E_14_이름의_CR_LF_제어_문자_슬래시는_422_errors_name_이고_한글_따옴표_이모지는_그대로_저장() throws Exception {
		UUID b = board("at-name");
		Login m = login(f);
		try {
			UUID p = post(m.http(), "at-name");
			long rows = attachments(f);
			String control = "쓸 수 없는 문자가 있습니다", slash = "파일 이름에 / 와 \\ 를 쓸 수 없습니다";
			Map<String, String> cases = new java.util.LinkedHashMap<>();
			cases.put("a%0D%0Ab.txt", control);
			cases.put("a%00.txt", control);
			cases.put("a%2Fb.txt", slash);
			cases.put("a%5Cb.txt", slash);
			cases.put("%E0%A4%A", "파일 이름을 읽을 수 없습니다");
			cases.put("a".repeat(252) + ".txt", "255자 이하");
			for (Map.Entry<String, String> c : cases.entrySet()) {
				HttpResponse<String> r = m.http().send("POST", path("at-name", p), "text/plain", text("a"), false, true,
						"X-File-Name: " + c.getKey());
				assertThat(r.statusCode()).as(c.getKey()).isEqualTo(422);
				assertThat(json.readTree(r.body()).get("errors").toString()).as(c.getKey())
					.isEqualTo(json.writeValueAsString(Map.of("name", c.getValue())));
			}
			HttpResponse<String> none = m.http().send("POST", path("at-name", p), "text/plain", text("a"), false, true);
			assertThat(none.statusCode()).isEqualTo(422);
			assertThat(json.readTree(none.body()).get("errors").toString()).isEqualTo(json.writeValueAsString(Map.of("name", "필수입니다")));
			assertThat(attachments(f)).isEqualTo(rows);
			String name = "\"따옴표\" 문서 😀.txt";
			UUID id = created(upload(m.http(), "at-name", p, "text/plain", name, text("a")), name, 1);
			assertThat(row(f, id)).containsEntry("original_name", name);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 최종 검토 I-1: macOS 는 파일 이름을 NFD(자모 분해)로 준다. NFC 로 저장하고, 분해형으로 255자를 넘는 한글 이름도 받는다. */
	@Test
	void 분해형_한글_이름은_조합형으로_저장하고_분해형으로_255자를_넘어도_받는다() throws Exception {
		UUID b = board("at-nfc");
		Login m = login(f);
		try {
			UUID p = post(m.http(), "at-nfc");
			String nfc = "회의록.txt";
			String nfd = java.text.Normalizer.normalize(nfc, java.text.Normalizer.Form.NFD);
			assertThat(nfd).isNotEqualTo(nfc);
			UUID id = created(upload(m.http(), "at-nfc", p, "text/plain", nfd, text("a")), nfc, 1);
			assertThat(row(f, id)).containsEntry("original_name", nfc);
			String longNfc = "가".repeat(130) + ".txt";
			String longNfd = java.text.Normalizer.normalize(longNfc, java.text.Normalizer.Form.NFD);
			assertThat(longNfd.length()).isGreaterThan(255);
			created(upload(m.http(), "at-nfc", p, "text/plain", longNfd, text("a")), longNfc, 1);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** P2E-16: 사진(P-214)과 첨부는 같은 시간당 한도(키 upload:<회원>)를 함께 센다. */
	@Test
	void P2E_16_사진과_첨부를_합쳐_61번째는_429() throws Exception {
		UUID b = board("at-sum");
		Login m = login(f);
		try {
			// 첨부는 글마다 10개라 글 넷에 나눠 올린다
			List<UUID> posts = List.of(post(m.http(), "at-sum"), post(m.http(), "at-sum"), post(m.http(), "at-sum"),
					post(m.http(), "at-sum"));
			byte[] img = png(4, 4);
			for (int i = 0; i < 30; i++) {
				BoardMediaApiTest.created(BoardMediaApiTest.photo(m.http(), "at-sum", "image/png", img));
			}
			for (int i = 0; i < 30; i++) {
				created(upload(m.http(), "at-sum", posts.get(i / 10), "text/plain", "a.txt", text("a")), "a.txt", 1);
			}
			HttpResponse<String> limited = upload(m.http(), "at-sum", posts.get(3), "text/plain", "a.txt", text("a"));
			refused(limited, 429, "잠시 뒤 다시 시도하세요");
			assertThat(limited.headers().firstValue("Retry-After")).hasValueSatisfying(v -> assertThat(Long.parseLong(v)).isPositive());
			assertThat(BoardMediaApiTest.photo(m.http(), "at-sum", "image/png", img).statusCode()).isEqualTo(429);
		}
		finally {
			f.sql("DELETE FROM media WHERE uploader_id = ?", m.id());
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/**
	 * Review Focus 1·해석 4: 첨부 본문 읽기에 전체 시한(시험은 1초)이 있다. 1바이트씩 끝없이 보내는 첨부는 시한 뒤 임시 파일이 사라지고 201 이 아니다
	 * (408 이거나 연결 끊김). 그 시도는 시간당 한도에서 열 번으로 센다 — 한도 20 에서 두 번 뒤 다음 시도는 429 다.
	 */
	@Test
	void 본문을_조금씩_끝없이_보내는_첨부는_시한_뒤_임시_파일이_사라지고_열_번으로_센다() throws Exception {
		try (AuthFixture fx = new AuthFixture().start(false, "--ondolithj.attachments.read-limit=PT1S",
				"--ondolithj.rate-limit.upload-per-hour=20")) {
			board(fx, "at-slow", PUBLIC);
			Login m = login(fx);
			UUID p = post(m.http(), "at-slow");
			for (int round = 0; round < 2; round++) {
				AtomicBoolean stop = new AtomicBoolean();
				CompletableFuture<HttpResponse<String>> pending = m.http().sendStream("POST", path("at-slow", p), "text/plain",
						() -> drip(stop), true, "X-File-Name: a.txt");
				try {
					await(upsAtLeastOne(fx), "임시 파일이 생김");
					long t0 = System.nanoTime();
					while (ups(fx) > 0 && System.nanoTime() - t0 < TimeUnit.SECONDS.toNanos(5)) {
						Thread.sleep(10);
					}
					assertThat(ups(fx)).as("5초 안에 임시 파일이 사라짐").isZero();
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
				Thread.sleep(200);
			}
			refused(upload(m.http(), "at-slow", p, "text/plain", "a.txt", text("a")), 429, "잠시 뒤 다시 시도하세요");
		}
	}

	/** Review Focus 1: 첨부는 사진 처리 자리를 쓰지 않는다 — 느린 첨부가 임시 파일을 쥔 동안 자리는 비어 있고 같은 회원의 사진이 201 이다. */
	@Test
	void 첨부를_올리는_동안에도_사진_처리_자리는_비어_있다() throws Exception {
		UUID b = board("at-slot");
		Login m = login(f);
		try {
			UUID p = post(m.http(), "at-slot");
			AtomicBoolean stop = new AtomicBoolean();
			CompletableFuture<HttpResponse<String>> pending = m.http().sendStream("POST", path("at-slot", p), "text/plain",
					() -> drip(stop), true, "X-File-Name: a.txt");
			try {
				await(upsAtLeastOne(f), "임시 파일이 생김");
				assertThat(BoardMediaApiTest.slot(f).availablePermits()).isOne();
				BoardMediaApiTest.created(BoardMediaApiTest.photo(m.http(), "at-slot", "image/png", png(4, 4)));
				assertThat(ups(f)).as("첨부는 아직 받는 중").isPositive();
			}
			finally {
				stop.set(true);
			}
			assertThat(pending.get(20, TimeUnit.SECONDS).statusCode()).isEqualTo(201);
		}
		finally {
			f.sql("DELETE FROM media WHERE uploader_id = ?", m.id());
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	// ---- Task 3: 내려받기·자기 지우기·파일 실물 삭제 ----

	/**
	 * 스펙 6.5 P-211·P2E-14·해석 8: 내려받기는 attachment + filename*(UTF-8) 이고 머리 값은 ASCII 뿐이다(Spring ContentDisposition 의
	 * 대체 꼴). nosniff·no-store 는 체인 기본, CORP 는 사진 서빙과 같다. 몸 바이트가 올린 것과 같고 익명 응답에 세션 쿠키가 없다.
	 */
	@Test
	void P2E_14_내려받기는_attachment_filename_star_nosniff_no_store_이고_바이트가_같다() throws Exception {
		UUID b = board("at-down");
		Login m = login(f);
		try {
			UUID p = post(m.http(), "at-down");
			Map<String, byte[]> sent = new java.util.LinkedHashMap<>();
			sent.put("\"따옴표\" 문서 😀.txt", text("따옴표 메모"));
			sent.put("보고서.pdf", AttachmentTypesTest.PDF);
			for (Map.Entry<String, byte[]> e : sent.entrySet()) {
				String type = e.getKey().endsWith(".pdf") ? "application/pdf" : "text/plain";
				UUID id = created(upload(m.http(), "at-down", p, type, e.getKey(), e.getValue()), e.getKey(), e.getValue().length);
				HttpResponse<byte[]> r = f.http().bytes("GET", download(id));
				assertThat(r.statusCode()).as(e.getKey()).isEqualTo(200);
				assertThat(r.headers().firstValue("Content-Type")).hasValue(type);
				String cd = r.headers().firstValue("Content-Disposition").orElseThrow();
				assertThat(cd).startsWith("attachment").contains("filename*=UTF-8''");
				assertThat(ContentDisposition.parse(cd).getFilename()).isEqualTo(e.getKey());
				assertThat(cd.chars().allMatch(c -> c >= 0x20 && c <= 0x7E)).as(cd).isTrue();
				assertThat(r.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
				assertThat(r.headers().firstValue("Cache-Control")).hasValue("no-cache, no-store, max-age=0, must-revalidate");
				assertThat(r.headers().firstValue("Cross-Origin-Resource-Policy")).hasValue("same-origin");
				assertThat(r.body()).isEqualTo(e.getValue());
				assertThat(r.headers().allValues("Set-Cookie")).noneMatch(c -> c.startsWith("SESSION="));
			}
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** 6-F1 특성 시험: 내려받기 Range 는 206 이고 헤더는 200 과 같다. */
	@Test
	void 내려받기_Range_는_206_이고_Content_Range_와_헤더가_그대로다() throws Exception {
		UUID b = board("at-range");
		Login m = login(f);
		try {
			UUID p = post(m.http(), "at-range");
			byte[] body = text("0123456789abcdefghij");
			UUID id = created(upload(m.http(), "at-range", p, "text/plain", "범위.txt", body), "범위.txt", body.length);
			HttpResponse<String> r = f.http().get(download(id), Map.of("Range", "bytes=0-9"));
			assertThat(r.statusCode()).isEqualTo(206);
			assertThat(r.headers().firstValue("Content-Range")).hasValue("bytes 0-9/" + body.length);
			assertThat(r.body()).isEqualTo("0123456789");
			assertThat(r.headers().firstValue("Content-Type")).hasValue("text/plain");
			assertThat(r.headers().firstValue("Content-Disposition").orElseThrow()).startsWith("attachment").contains("filename*=UTF-8''");
			assertThat(r.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
			assertThat(r.headers().firstValue("Cache-Control")).hasValue("no-cache, no-store, max-age=0, must-revalidate");
			assertThat(r.headers().firstValue("Cross-Origin-Resource-Policy")).hasValue("same-origin");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	@Test
	void P2E_10_비표준_선언_zip_의_내려받기_Content_Type_은_application_zip() throws Exception {
		UUID b = board("at-down-zip");
		Login m = login(f);
		try {
			UUID p = post(m.http(), "at-down-zip");
			byte[] zip = AttachmentTypesTest.zip();
			UUID id = created(upload(m.http(), "at-down-zip", p, "application/x-zip-compressed", "a.zip", zip), "a.zip", zip.length);
			HttpResponse<byte[]> r = f.http().bytes("GET", download(id));
			assertThat(r.statusCode()).isEqualTo(200);
			assertThat(r.headers().firstValue("Content-Type")).hasValue("application/zip");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void 내려받기는_디스크에_파일이_없으면_404_이고_WARN_한_줄(CapturedOutput out) throws Exception {
		UUID b = board("at-lost");
		Login m = login(f);
		try {
			UUID p = post(m.http(), "at-lost");
			UUID id = created(upload(m.http(), "at-lost", p, "text/plain", "사라질 메모.txt", text("a")), "사라질 메모.txt", 1);
			Files.delete(file(f, id));
			ObjectNode missing = gone(f.http().get(download(UUID.randomUUID())));
			assertThat(gone(f.http().get(download(id)))).isEqualTo(missing);
			List<String> warns = out.getAll().lines().filter(l -> l.contains("첨부 파일 없음")).toList();
			assertThat(warns).singleElement().satisfies(l -> assertThat(l).contains(id.toString()).doesNotContain("사라질"));
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** Review Focus 3: 글을 숨기거나 비밀로 바꾸면 이미 알려진 첨부 주소가 곧바로 막힌다(캐시 없음). 작성자는 비밀글의 첨부를 받는다. */
	@Test
	void 글을_숨기거나_비밀로_바꾸면_같은_첨부_주소가_곧바로_404_이고_응답은_no_store() throws Exception {
		UUID b = board("at-vis");
		Login w = login(f);
		Login other = login(f);
		try {
			f.sql("UPDATE boards SET allow_secret = true WHERE id = ?", b);
			UUID p = post(w.http(), "at-vis");
			UUID id = created(upload(w.http(), "at-vis", p, "text/plain", "a.txt", text("a")), "a.txt", 1);
			assertThat(f.http().get(download(id)).statusCode()).isEqualTo(200);
			f.sql("UPDATE posts SET status = 'hidden' WHERE id = ?", p);
			gone(f.http().get(download(id)));
			gone(w.http().get(download(id)));
			f.sql("UPDATE posts SET status = 'published', is_secret = true WHERE id = ?", p);
			gone(f.http().get(download(id)));
			gone(other.http().get(download(id)));
			HttpResponse<String> mine = w.http().get(download(id));
			assertThat(mine.statusCode()).isEqualTo(200);
			assertThat(mine.headers().firstValue("Cache-Control")).hasValue("no-cache, no-store, max-age=0, must-revalidate");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	@Test
	void 자기_첨부_지우기는_204_이고_파일이_사라지며_작업_로그가_없다() throws Exception {
		UUID b = board("at-own");
		Login w = login(f);
		try {
			UUID p = post(w.http(), "at-own");
			UUID id = created(upload(w.http(), "at-own", p, "text/plain", "a.txt", text("a")), "a.txt", 1);
			Path file = file(f, id);
			long logs = count(f, "SELECT count(*) FROM operation_logs");
			assertThat(deleteOwn(w.http(), id).statusCode()).isEqualTo(204);
			assertThat(count(f, "SELECT count(*) FROM attachments WHERE id = '" + id + "'")).isZero();
			assertThat(file).doesNotExist();
			assertThat(count(f, "SELECT count(*) FROM operation_logs")).isEqualTo(logs);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** Review Focus 2: 남의 글의 첨부·숨긴 자기 글의 첨부·없는 id 는 같은 404 이고 행·파일이 그대로다. 익명은 401. */
	@Test
	void 자기_첨부_지우기는_남의_것_못_읽는_것_없는_것이_같은_404_이고_행이_그대로() throws Exception {
		UUID b = board("at-own-no");
		Login w = login(f);
		Login o = login(f);
		try {
			UUID theirs = created(upload(o.http(), "at-own-no", post(o.http(), "at-own-no"), "text/plain", "a.txt", text("a")), "a.txt",
					1);
			UUID hiddenPost = post(w.http(), "at-own-no");
			UUID hidden = created(upload(w.http(), "at-own-no", hiddenPost, "text/plain", "a.txt", text("a")), "a.txt", 1);
			f.sql("UPDATE posts SET status = 'hidden' WHERE id = ?", hiddenPost);
			long rows = attachments(f);
			ObjectNode missing = gone(deleteOwn(w.http(), UUID.randomUUID()));
			for (UUID id : List.of(theirs, hidden)) {
				assertThat(gone(deleteOwn(w.http(), id))).isEqualTo(missing);
				assertThat(file(f, id)).exists();
			}
			assertThat(deleteOwn(f.http(), theirs).statusCode()).as("익명").isEqualTo(401);
			assertThat(attachments(f)).isEqualTo(rows);
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/** P2E-15: P-207 글 삭제·A-305 게시판 삭제·자기 지우기가 파일 실물까지 지운다(커밋 뒤). */
	@Test
	void P2E_15_글_삭제_게시판_삭제_자기_지우기가_파일_실물을_지운다() throws Exception {
		UUID b = board("at-rm");
		UUID whole = board("at-rm-board");
		Login w = login(f);
		Login admin = login(f, "admin");
		try {
			UUID p = post(w.http(), "at-rm");
			List<Path> postFiles = new ArrayList<>();
			for (int i = 0; i < 2; i++) {
				postFiles.add(file(f, created(upload(w.http(), "at-rm", p, "text/plain", "a.txt", text("a")), "a.txt", 1)));
			}
			assertThat(w.http().post("/api/boards/at-rm/posts/" + p + "/delete", "").statusCode()).isEqualTo(204);
			assertThat(postFiles).allSatisfy(file -> assertThat(file).doesNotExist());

			List<Path> boardFiles = new ArrayList<>();
			for (int i = 0; i < 2; i++) {
				UUID q = post(w.http(), "at-rm-board");
				boardFiles.add(file(f, created(upload(w.http(), "at-rm-board", q, "text/plain", "a.txt", text("a")), "a.txt", 1)));
			}
			HttpResponse<String> r = admin.http().post("/api/admin/boards/" + whole + "/delete", "");
			assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
			assertThat(boardFiles).allSatisfy(file -> assertThat(file).doesNotExist());

			UUID own = created(upload(w.http(), "at-rm", post(w.http(), "at-rm"), "text/plain", "a.txt", text("a")), "a.txt", 1);
			Path ownFile = file(f, own);
			assertThat(deleteOwn(w.http(), own).statusCode()).isEqualTo(204);
			assertThat(ownFile).doesNotExist();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id IN (?, ?)", b, whole);
		}
	}

	/** P2E-15·S-18: 디스크 삭제가 실패해도 DB 삭제는 커밋되고, WARN 한 줄에 stored_path 만 있다(이름 없음). */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void P2E_15_폴더_권한을_없애_파일_삭제가_실패해도_DB_삭제는_커밋되고_WARN_한_줄(CapturedOutput out) throws Exception {
		UUID b = board("at-perm");
		Login w = login(f);
		Path dir = month(f);
		try {
			UUID own = created(upload(w.http(), "at-perm", post(w.http(), "at-perm"), "text/plain", "지울 메모.txt", text("a")),
					"지울 메모.txt", 1);
			UUID p = post(w.http(), "at-perm");
			UUID inPost = created(upload(w.http(), "at-perm", p, "text/plain", "글 메모.txt", text("a")), "글 메모.txt", 1);
			String ownPath = row(f, own).get("stored_path"), postPath = row(f, inPost).get("stored_path");
			Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("r-x------"));
			assertThat(deleteOwn(w.http(), own).statusCode()).isEqualTo(204);
			assertThat(w.http().post("/api/boards/at-perm/posts/" + p + "/delete", "").statusCode()).isEqualTo(204);
			assertThat(count(f, "SELECT count(*) FROM attachments WHERE id IN ('" + own + "', '" + inPost + "')")).isZero();
			assertThat(f.uploads.resolve(ownPath)).exists();
			assertThat(f.uploads.resolve(postPath)).exists();
			List<String> warns = out.getAll().lines().filter(l -> l.contains("첨부 파일을 지우지 못했습니다")).toList();
			for (String stored : List.of(ownPath, postPath)) {
				assertThat(warns.stream().filter(l -> l.contains(stored))).as(stored).hasSize(1);
			}
			assertThat(warns).hasSize(2).noneMatch(l -> l.contains("메모"));
		}
		finally {
			Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"));
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	/**
	 * Review Focus 4·해석 10: 글 삭제는 글 행을 먼저 잠그고 그 뒤 경로를 모은다 — 그 글에 올리는 중인 첨부(⑪ 이 글 행을 쥔 채 INSERT·파일
	 * 이동)를 원시 연결로 흉내 내면 글 삭제가 기다리고, 커밋 뒤 그 파일까지 지운다.
	 */
	@Test
	void 글_삭제는_진행_중인_올리기의_첨부_파일도_지운다() throws Exception {
		UUID b = board("at-race-del");
		Login w = login(f);
		try {
			UUID p = post(w.http(), "at-race-del");
			UUID id = UUID.randomUUID();
			Files.createDirectories(month(f));
			Path file = month(f).resolve(id.toString());
			CompletableFuture<HttpResponse<String>> pending;
			try (Connection c = f.db()) {
				c.setAutoCommit(false);
				try (PreparedStatement s = c.prepareStatement("SELECT id FROM posts WHERE id = ? FOR UPDATE")) {
					s.setObject(1, p);
					s.executeQuery().close();
				}
				try (PreparedStatement s = c.prepareStatement("INSERT INTO attachments (id, post_id, stored_path, original_name, mime_type, "
						+ "byte_size) VALUES (?, ?, ?, 'a.txt', 'text/plain', 1)")) {
					s.setObject(1, id);
					s.setObject(2, p);
					s.setString(3, f.uploads.relativize(file).toString());
					s.executeUpdate();
				}
				Files.writeString(file, "a");
				pending = w.http().postAsync("/api/boards/at-race-del/posts/" + p + "/delete", "", Duration.ofSeconds(20));
				f.awaitLockWaiters(1);
				c.commit();
			}
			assertThat(pending.get(20, TimeUnit.SECONDS).statusCode()).isEqualTo(204);
			assertThat(count(f, "SELECT count(*) FROM attachments WHERE id = '" + id + "'")).isZero();
			assertThat(file).doesNotExist();
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}
}
