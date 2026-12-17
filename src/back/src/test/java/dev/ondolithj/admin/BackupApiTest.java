package dev.ondolithj.admin;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-604 백업(6-D, FR-713). 앱이 부르는 pg_dump 는 시험 DB 컨테이너 안의 pg_dump 다 — 설정 ondolithj.backup.pg-dump 를 래퍼 스크립트로 준다.
 * 래퍼는 받은 인자를 적고, 문 파일이 있는 동안 기다린 뒤(겹침 시험) docker exec 로 넘긴다. 컨테이너 안에서는 소켓으로 붙는다(비밀번호 파일은 호스트 경로라 넘기지
 * 않는다 — 비밀번호 파일 전달은 BackupsTest 가 본다). 호스트(맥·CI 러너)에 pg_dump 18 이 없어도 docker 만 있으면 돈다.
 */
class BackupApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper JSON = JsonMapper.builder().build();

	static final String REAUTH = "urn:ondolithj:problem:reauth-required";

	static AuthFixture f;

	static Path work;

	static Path calls;

	static Path gate;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		f.pg.start();
		work = Files.createTempDirectory("backup-api");
		calls = work.resolve("calls");
		gate = work.resolve("gate");
		Path wrapper = work.resolve("pg_dump");
		Files.writeString(wrapper, "#!/bin/sh\n" + "printf '%s\\n' \"$*\" >> '" + calls + "'\n" + "while [ -f '" + gate
				+ "' ]; do sleep 0.05; done\n" + "exec docker exec -e PGUSER -e PGDATABASE -e PGHOST=/var/run/postgresql -e PGPORT=5432 "
				+ f.pg.getContainerId() + " pg_dump \"$@\"\n");
		Files.setPosixFilePermissions(wrapper, PosixFilePermissions.fromString("rwx------"));
		f.start(false, "--ondolithj.backup.pg-dump=" + wrapper);
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	static TestHttp as(String role) throws Exception {
		String email = "backup" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, role);
		return f.loginAs(email);
	}

	/** 목록을 읽는다(200 을 단언). */
	static JsonNode list(TestHttp http) throws Exception {
		HttpResponse<String> r = http.get("/api/admin/backups");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return JSON.readTree(r.body());
	}

	/** 만드는 중이 아닐 때까지 목록을 다시 읽는다. */
	static JsonNode awaitIdle(TestHttp http) throws Exception {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
		while (true) {
			JsonNode l = list(http);
			if (!l.get("state").asString().equals("running")) {
				return l;
			}
			assertThat(System.nanoTime()).as("백업이 60초 안에 끝나지 않았다").isLessThan(deadline);
			Thread.sleep(100);
		}
	}

	static long logs(String action, String target) throws Exception {
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT count(*) FROM operation_logs WHERE action = ? AND target_type = 'backup' "
						+ "AND target_id = ? AND actor_user_id IS NOT NULL")) {
			s.setString(1, action);
			s.setString(2, target);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getLong(1);
			}
		}
	}

	static void reauthRequired(HttpResponse<String> r) throws Exception {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(403);
		assertThat(JSON.readTree(r.body()).get("type").asString()).isEqualTo(REAUTH);
	}

	static void refused(HttpResponse<String> r, int status, String detail) throws Exception {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
		assertThat(JSON.readTree(r.body()).get("detail").asString()).isEqualTo(detail);
	}

	static String sha256(byte[] b) throws Exception {
		return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(b));
	}

	@Test
	void 만들고_내려받은_묶음의_덤프는_pg_restore_로_읽히고_세션_데이터가_없고_업로드가_같다() throws Exception {
		SecureRandom random = new SecureRandom();
		List<String> roots = new ArrayList<>();
		for (String root : List.of("media", "products", "attachments")) {
			String rel = root + "/2026/12/" + UUID.randomUUID();
			byte[] b = new byte[50_000];
			random.nextBytes(b);
			Files.createDirectories(f.uploads.resolve(rel).getParent());
			Files.write(f.uploads.resolve(rel), b);
			roots.add("uploads/" + rel);
		}
		// 업로드 폴더의 정규 파일 전부가 묶음에 같은 내용으로 든다
		Map<String, String> expected = new TreeMap<>();
		try (Stream<Path> s = Files.walk(f.uploads)) {
			for (Path p : s.filter(Files::isRegularFile).toList()) {
				expected.put("uploads/" + f.uploads.relativize(p), sha256(Files.readAllBytes(p)));
			}
		}
		assertThat(expected).containsKeys(roots.toArray(String[]::new));
		TestHttp http = as("admin");
		awaitIdle(http);
		// 로그인한 세션이 표에 있다 — 덤프에서 빠졌는지 보려면 먼저 있어야 한다
		assertThat(f.sessions()).isPositive();

		HttpResponse<String> created = http.post("/api/admin/backups", "");
		assertThat(created.statusCode()).as(created.body()).isEqualTo(202);
		String id = JSON.readTree(created.body()).get("id").asString();
		assertThat(logs("backup.create", id)).isEqualTo(1);
		JsonNode l = awaitIdle(http);
		assertThat(l.get("state").asString()).as(l.toString()).isEqualTo("done");
		assertThat(l.get("error").isNull()).isTrue();
		JsonNode item = l.get("files").get(0);
		assertThat(item.get("id").asString()).isEqualTo(id);
		assertThat(item.get("size").asLong()).isPositive();
		java.time.Instant.parse(item.get("created_at").asString());

		// 내려받기 허락(POST) 없이 GET 은 403, 허락 뒤에는 읽기만 — 다시 보내도 기록이 늘지 않는다(CloudFront 재시도)
		assertThat(http.bytes("GET", "/api/admin/backups/" + id).statusCode()).isEqualTo(403);
		assertThat(logs("backup.download", id)).isZero();
		HttpResponse<String> allowed = http.post("/api/admin/backups/" + id + "/download", "");
		assertThat(allowed.statusCode()).as(allowed.body()).isEqualTo(204);
		assertThat(logs("backup.download", id)).isEqualTo(1);
		HttpResponse<byte[]> d = http.bytes("GET", "/api/admin/backups/" + id);
		assertThat(d.statusCode()).isEqualTo(200);
		assertThat(d.headers().firstValue("Content-Type")).hasValue("application/zip");
		assertThat(d.headers().firstValue("Content-Disposition")).hasValue("attachment; filename=\"ondolith-j-backup-" + id + ".zip\"");
		assertThat(d.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
		assertThat(d.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
		assertThat(http.bytes("GET", "/api/admin/backups/" + id).body()).isEqualTo(d.body());
		assertThat(logs("backup.download", id)).isEqualTo(1);

		// 묶음: db.dump 와 업로드뿐(설정 파일·seal.key 없음), 해시가 같다
		Map<String, String> got = new TreeMap<>();
		byte[] dump = null;
		try (ZipInputStream in = new ZipInputStream(new java.io.ByteArrayInputStream(d.body()))) {
			for (ZipEntry e; (e = in.getNextEntry()) != null;) {
				byte[] b = in.readAllBytes();
				if (e.getName().equals("db.dump")) {
					dump = b;
				}
				else {
					got.put(e.getName(), sha256(b));
				}
			}
		}
		assertThat(got).isEqualTo(expected);
		assertThat(dump).isNotNull();
		String raw = new String(d.body(), StandardCharsets.ISO_8859_1);
		assertThat(raw).doesNotContain(f.config.sealKey()).doesNotContain(f.pg.getPassword());

		// 덤프는 DB 컨테이너 안의 pg_restore 가 읽는다. 세션 두 표와 인증번호 표는 구조만 있고 데이터 항목이 없다
		Path local = work.resolve(id + ".dump");
		Files.write(local, dump);
		f.pg.copyFileToContainer(MountableFile.forHostPath(local), "/tmp/" + id + ".dump");
		ExecResult toc = f.pg.execInContainer("pg_restore", "--list", "/tmp/" + id + ".dump");
		assertThat(toc.getExitCode()).as(toc.getStderr()).isZero();
		assertThat(toc.getStdout()).contains("TABLE public spring_session ", "TABLE public spring_session_attributes ",
				"TABLE public app_login_codes ", "TABLE DATA public users ")
			.doesNotContain("TABLE DATA public spring_session ")
			.doesNotContain("TABLE DATA public spring_session_attributes ")
			// 앱 문자 로그인의 인증번호(5분짜리)도 구조만 있다. 앱 토큰(app_sessions)은 남는다 — 복원하면 백업 뒤에 끊은 토큰이 되살아난다(deploy 9절)
			.doesNotContain("TABLE DATA public app_login_codes ");
		// 새 DB 로 되살리면 세션은 0행, 계정은 그대로다
		ExecResult restored = f.pg.execInContainer("sh", "-c", "createdb -U " + f.pg.getUsername() + " restored && pg_restore -U "
				+ f.pg.getUsername() + " --no-owner --exit-on-error -d restored /tmp/" + id + ".dump && psql -U " + f.pg.getUsername()
				+ " -d restored -tAc \"SELECT (SELECT count(*) FROM spring_session) || ' ' || (SELECT count(*) FROM users)\"");
		assertThat(restored.getExitCode()).as(restored.getStderr()).isZero();
		long users;
		try (Connection c = f.db(); ResultSet r = c.createStatement().executeQuery("SELECT count(*) FROM users")) {
			r.next();
			users = r.getLong(1);
		}
		assertThat(restored.getStdout().strip()).isEqualTo("0 " + users);

		// pg_dump 의 인자·목록 응답에 비밀번호·접속 값이 없다
		assertThat(Files.readString(calls)).doesNotContain(f.pg.getPassword())
			.doesNotContain(f.pg.getUsername())
			.doesNotContain(Integer.toString(f.pg.getMappedPort(5432)))
			.doesNotContain("jdbc:");
		assertThat(http.get("/api/admin/backups").body()).doesNotContain(f.pg.getPassword());
	}

	/**
	 * 허락은 그때의 사용자와 재인증 시각에 묶인다(6-D 독립 검토 I-1). 창 안의 같은 허락은 다시 받아도(CloudFront 재전송)·이어 받아도(Range) 된다.
	 * 다른 일로 다시 재인증하거나, 같은 쿠키 통에서 다른 superuser 로 로그인하면(세션 속성은 로그인 뒤에도 남는다) 새 허락 없이 받지 못한다.
	 */
	@Test
	void 내려받기_허락은_그_사용자와_재인증_시각에만_묶이고_같은_허락의_재전송과_Range_는_된다() throws Exception {
		TestHttp http = as("admin");
		awaitIdle(http);
		HttpResponse<String> created = http.post("/api/admin/backups", "");
		assertThat(created.statusCode()).as(created.body()).isEqualTo(202);
		String id = JSON.readTree(created.body()).get("id").asString();
		assertThat(awaitIdle(http).get("state").asString()).isEqualTo("done");
		String path = "/api/admin/backups/" + id;
		java.time.Instant at = java.time.Instant.now().minusSeconds(60);
		f.reauthAt(http, at);
		assertThat(http.post(path + "/download", "").statusCode()).isEqualTo(204);
		HttpResponse<byte[]> whole = http.bytes("GET", path);
		assertThat(whole.statusCode()).isEqualTo(200);
		assertThat(http.bytes("GET", path).body()).isEqualTo(whole.body());
		HttpResponse<String> part = http.get(path, Map.of("Range", "bytes=0-9"));
		assertThat(part.statusCode()).isEqualTo(206);
		assertThat(part.headers().firstValue("Content-Range")).hasValue("bytes 0-9/" + whole.body().length);

		// 창이 닫힌 뒤 다른 일로 다시 재인증했다 — 그 재인증으로는 앞 허락을 쓸 수 없다
		f.reauthAt(http, java.time.Instant.now());
		refused(http.get(path), 403, BackupController.NOT_ALLOWED);
		f.reauthAt(http, at);
		assertThat(http.post(path + "/download", "").statusCode()).isEqualTo(204);
		assertThat(http.bytes("GET", path).statusCode()).isEqualTo(200);

		// 같은 쿠키 통에서 다른 superuser 로 로그인 — 재인증 시각을 앞 허락과 같게 맞춰도 넘어가지 않는다
		String other = "backup" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(other, "admin");
		assertThat(http.post("/api/auth/login", AuthFixture.loginBody(other, AuthFixture.PASSWORD)).statusCode()).isEqualTo(204);
		f.reauthAt(http, at);
		refused(http.get(path), 403, BackupController.NOT_ALLOWED);
		assertThat(logs("backup.download", id)).isEqualTo(2);
	}

	@Test
	void 기동은_설정_파일_경로를_백업_실행기에_넘긴다() {
		// 업로드 폴더가 설정 파일을 품으면 만들기를 거절하려고 쓴다(6-D 독립 검토 I-2). 시험은 --config 를 주지 않아 기본 자리다
		assertThat(f.ctx.getEnvironment().getProperty("ondolithj.config-file"))
			.isEqualTo(Path.of("./ondolith-j.properties").toAbsolutePath().normalize().toString());
	}

	@Test
	void 만드는_중의_두_번째_만들기는_409_이고_pg_dump_가_한_번만_돈다() throws Exception {
		TestHttp http = as("admin");
		awaitIdle(http);
		long before = Files.exists(calls) ? Files.readAllLines(calls).size() : 0;
		Files.createFile(gate);
		try {
			HttpResponse<String> first = http.post("/api/admin/backups", "");
			assertThat(first.statusCode()).as(first.body()).isEqualTo(202);
			String id = JSON.readTree(first.body()).get("id").asString();
			assertThat(list(http).get("state").asString()).isEqualTo("running");
			refused(http.post("/api/admin/backups", ""), 409, BackupController.BUSY);
			assertThat(logs("backup.create", id)).isEqualTo(1);
		}
		finally {
			Files.delete(gate);
		}
		assertThat(awaitIdle(http).get("state").asString()).isEqualTo("done");
		assertThat(Files.readAllLines(calls)).hasSize((int) before + 1);
	}

	@Test
	void superuser_가_아니면_목록_만들기_내려받기_모두_403() throws Exception {
		TestHttp op = as("operator");
		refused(op.get("/api/admin/backups"), 403, BackupController.SUPERUSER_ONLY);
		refused(op.post("/api/admin/backups", ""), 403, BackupController.SUPERUSER_ONLY);
		refused(op.post("/api/admin/backups/20261216-000000-000/download", ""), 403, BackupController.SUPERUSER_ONLY);
		assertThat(op.bytes("GET", "/api/admin/backups/20261216-000000-000").statusCode()).isEqualTo(403);
		// settings.update 가 없으면 권한 403
		TestHttp editor = as("editor");
		assertThat(editor.get("/api/admin/backups").statusCode()).isEqualTo(403);
	}

	@Test
	void 재인증_창이_닫히면_만들기_내려받기_허락_내려받기는_재인증_403_이고_목록은_열린다() throws Exception {
		TestHttp http = as("admin");
		f.reauthAt(http, null);
		reauthRequired(http.post("/api/admin/backups", ""));
		reauthRequired(http.post("/api/admin/backups/20261216-000000-000/download", ""));
		reauthRequired(http.get("/api/admin/backups/20261216-000000-000"));
		assertThat(list(http).get("state").isString()).isTrue();
	}

	@Test
	void 꼴이_아니거나_없거나_링크인_id_는_404() throws Exception {
		TestHttp http = as("admin");
		Files.createDirectories(f.config.backupDir());
		Path outside = Files.writeString(work.resolve("outside.zip"), "outside");
		Files.createSymbolicLink(f.config.backupDir().resolve("ondolith-j-backup-29991231-235959-998.zip"), outside);
		for (String bad : List.of("abc", "20261216-000000-00", "20261216-000000-000.zip", "ondolith-j-backup-20261216-000000-000",
				"29991231-235959-999", "29991231-235959-998")) {
			refused(http.post("/api/admin/backups/" + bad + "/download", ""), 404, BackupController.GONE);
			refused(http.get("/api/admin/backups/" + bad), 404, BackupController.GONE);
		}
		assertThat(list(http).get("files").findValuesAsString("id")).doesNotContain("29991231-235959-998");
	}
}
