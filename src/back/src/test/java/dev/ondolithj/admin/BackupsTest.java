package dev.ondolithj.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * 백업 실행기(6-D) — DB 없이 가짜 pg_dump(셸 스크립트)로 본다. 진짜 pg_dump·DB 는 BackupApiTest.
 * 비밀번호는 누가 봐도 가짜이고, 비밀번호 파일의 이스케이프를 보려고 : 와 \ 를 넣었다.
 */
class BackupsTest {

	static final String PASSWORD = "fake:pass\\word-7c1d";

	static final String URL = "jdbc:postgresql://127.0.0.1:5432/ondolithj?sslmode=disable";

	static final AtomicInteger SEQ = new AtomicInteger();

	@TempDir
	Path tmp;

	Path dir;

	Path uploads;

	/** 설정 파일 자리(없으면 모르는 배치 — 시험·설정 파일 없이 띄운 앱). */
	Path config;

	String password = PASSWORD;

	@BeforeEach
	void dirs() {
		dir = tmp.resolve("backups");
		uploads = tmp.resolve("uploads");
	}

	/** 실행할 수 있는 가짜 pg_dump. body 는 sh 본문이다. */
	Path script(String body) throws IOException {
		Path p = tmp.resolve("pg_dump-" + SEQ.incrementAndGet());
		Files.writeString(p, "#!/bin/sh\n" + body + "\n");
		Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwx------"));
		return p;
	}

	Backups backups(Path pgDump) {
		return backups(pgDump.toString(), 0);
	}

	Backups backups(String pgDump, long minFree) {
		return new Backups(dir, uploads, config == null ? "" : config.toString(), pgDump, URL, "fixture_owner", password, minFree);
	}

	/** 만들기가 끝날 때까지(running 이 아닐 때까지) 기다린다. */
	static Backups.Status await(Backups b) throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
		while (b.status().state().equals("running")) {
			if (System.nanoTime() > deadline) {
				throw new AssertionError("백업이 30초 안에 끝나지 않았다");
			}
			Thread.sleep(20);
		}
		return b.status();
	}

	static String sha256(byte[] b) throws Exception {
		return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
	}

	/** zip 항목 이름 → 내용의 sha256. */
	static Map<String, String> entries(Path zip) throws Exception {
		Map<String, String> out = new TreeMap<>();
		try (ZipInputStream in = new ZipInputStream(Files.newInputStream(zip))) {
			for (ZipEntry e; (e = in.getNextEntry()) != null;) {
				out.put(e.getName(), sha256(in.readAllBytes()));
			}
		}
		return out;
	}

	byte[] put(String relative, int size) throws IOException {
		byte[] b = new byte[size];
		new Random(relative.hashCode()).nextBytes(b);
		Path p = uploads.resolve(relative);
		Files.createDirectories(p.getParent());
		Files.write(p, b);
		return b;
	}

	List<String> names(Path d) throws IOException {
		try (Stream<Path> s = Files.list(d)) {
			return s.map(p -> p.getFileName().toString()).sorted().toList();
		}
	}

	@Test
	void 묶음은_덤프와_업로드_세_뿌리뿐이고_해시가_같고_링크는_따라가지_않는다() throws Exception {
		Map<String, String> expected = new TreeMap<>();
		expected.put("db.dump", sha256("PGDMP-fake".getBytes(StandardCharsets.UTF_8)));
		for (String rel : List.of("media/2026/12/00000000-0000-4000-8000-000000000001",
				"products/2026/12/00000000-0000-4000-8000-000000000002", "attachments/2026/12/00000000-0000-4000-8000-000000000003")) {
			expected.put("uploads/" + rel, sha256(put(rel, 70_000)));
		}
		// 업로드 폴더 밖을 가리키는 파일 링크·폴더 링크 — 따라가면 묶음에 바깥 파일이 든다
		Path outside = Files.createDirectories(tmp.resolve("outside"));
		Files.writeString(outside.resolve("seal.key"), "outside-secret");
		Files.createSymbolicLink(uploads.resolve("media/link"), outside.resolve("seal.key"));
		Files.createSymbolicLink(uploads.resolve("linkdir"), outside);

		// 설정 파일이 업로드 폴더 밖이면(기본 배치 — 둘 다 같은 폴더 아래 형제) 그대로 만든다
		config = Files.writeString(tmp.resolve("ondolith-j.properties"), "seal.key=fake-seal");
		// 첫 기동: 설치는 backup.dir 경로만 적는다 — 폴더가 없어도 뜨고 목록은 비며, 만들 때 0700 으로 생긴다
		Backups b = backups(script("printf 'PGDMP-fake'"));
		assertThat(dir).doesNotExist();
		assertThat(b.list()).isEmpty();
		String id = b.start().orElseThrow();
		Backups.Status s = await(b);
		assertThat(s.state()).as(s.error()).isEqualTo("done");
		assertThat(s.id()).isEqualTo(id).matches("\\d{8}-\\d{6}-\\d{3}");
		Path zip = b.file(id).orElseThrow();
		assertThat(zip.getFileName().toString()).isEqualTo("ondolith-j-backup-" + id + ".zip");
		assertThat(entries(zip)).isEqualTo(expected);
		assertThat(Files.readString(zip, StandardCharsets.ISO_8859_1)).doesNotContain("outside-secret");
		// 만드는 중 파일은 남지 않고, 폴더·묶음은 주인만 읽는다
		assertThat(names(dir)).containsExactly(zip.getFileName().toString());
		assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(dir))).isEqualTo("rwx------");
		assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(zip))).isEqualTo("rw-------");
		assertThat(b.list()).singleElement().satisfies(i -> {
			assertThat(i.id()).isEqualTo(id);
			assertThat(i.size()).isEqualTo(Files.size(zip));
			assertThat(i.createdAt()).isNotNull();
		});
		b.destroy();
	}

	@Test
	void 업로드_폴더가_없으면_덤프만_넣는다() throws Exception {
		Backups b = backups(script("printf 'PGDMP-fake'"));
		String id = b.start().orElseThrow();
		assertThat(await(b).state()).isEqualTo("done");
		assertThat(entries(b.file(id).orElseThrow())).containsOnlyKeys("db.dump");
		b.destroy();
	}

	@Test
	void 인자에_비밀번호와_접속_값이_없고_비밀번호는_0600_비밀번호_파일로_넘긴다() throws Exception {
		Path out = tmp.resolve("seen");
		Backups b = backups(script("printf '%s\\n' \"$@\" > '" + out + ".args'\n" + "env > '" + out + ".env'\n"
				+ "cat \"$PGPASSFILE\" > '" + out + ".pass'\n" + "ls -l \"$PGPASSFILE\" | cut -c1-10 > '" + out + ".perm'\n"
				+ "printf x"));
		b.start().orElseThrow();
		assertThat(await(b).state()).isEqualTo("done");
		String args = Files.readString(Path.of(out + ".args"));
		assertThat(args.lines()).containsExactly("--format=custom", "--no-password", "--exclude-table-data=spring_session",
				"--exclude-table-data=spring_session_attributes", "--exclude-table-data=app_login_codes");
		assertThat(args).doesNotContain(PASSWORD).doesNotContain("fake").doesNotContain("127.0.0.1").doesNotContain("ondolithj");
		List<String> env = Files.readString(Path.of(out + ".env")).lines().toList();
		assertThat(env).contains("PGHOST=127.0.0.1", "PGPORT=5432", "PGDATABASE=ondolithj", "PGUSER=fixture_owner",
				"PGSSLMODE=disable");
		assertThat(env).noneMatch(l -> l.startsWith("PGPASSWORD=")).noneMatch(l -> l.contains("fake:pass"));
		assertThat(env.stream().filter(l -> l.startsWith("PG")).map(l -> l.substring(0, l.indexOf('='))))
			.containsExactlyInAnyOrder("PGHOST", "PGPORT", "PGDATABASE", "PGUSER", "PGSSLMODE", "PGPASSFILE");
		// .pgpass 꼴: 모든 호스트·포트·DB·계정에 이 비밀번호, : 와 \ 는 \ 로 이스케이프(libpq 문서)
		assertThat(Files.readString(Path.of(out + ".pass"))).isEqualTo("*:*:*:*:fake\\:pass\\\\word-7c1d");
		assertThat(Files.readString(Path.of(out + ".perm")).strip()).isEqualTo("-rw-------");
		assertThat(names(dir)).hasSize(1);
		b.destroy();
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void pg_dump_가_없으면_원인_문구로_실패하고_남는_파일이_없다(CapturedOutput log) throws Exception {
		Backups b = backups(tmp.resolve("no-such-pg_dump").toString(), 0);
		b.start().orElseThrow();
		Backups.Status s = await(b);
		assertThat(s.state()).isEqualTo("failed");
		// 응답(목록의 error)에는 요약만 — 서버 경로는 로그에(6-D 독립 검토 m-6)
		assertThat(s.error()).startsWith("pg_dump 를 실행하지 못했습니다").contains("ondolithj.backup.pg-dump")
			.doesNotContain("no-such-pg_dump")
			.doesNotContain(tmp.toString());
		assertThat(log.getOut()).contains("no-such-pg_dump");
		assertThat(names(dir)).isEmpty();
		assertThat(b.list()).isEmpty();
		b.destroy();
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void 판이_낮으면_원인_문구만_응답에_있고_stderr_끝줄은_비밀번호를_가려_로그에_남는다(CapturedOutput log) throws Exception {
		StringBuilder noise = new StringBuilder();
		for (int i = 0; i < 50; i++) {
			noise.append("echo 'pg_dump: noise ").append(i).append("' >&2\n");
		}
		Backups b = backups(script(noise + "echo 'pg_dump: error: aborting because of server version mismatch' >&2\n"
				+ "echo 'pg_dump: detail: server version: 18.1; pg_dump version: 16.4 " + PASSWORD + "' >&2\n"
				+ "printf partial\nexit 1"));
		b.start().orElseThrow();
		Backups.Status s = await(b);
		assertThat(s.state()).isEqualTo("failed");
		assertThat(s.error()).isEqualTo("pg_dump 판이 DB 서버보다 낮습니다. DB 와 같은 판 이상의 PostgreSQL 클라이언트를 설치하세요. "
				+ "자세한 내용은 서버 로그를 보세요");
		assertThat(log.getOut()).contains("종료 1")
			.contains("server version mismatch")
			.contains("server version: 18.1; pg_dump version: 16.4")
			.doesNotContain("noise 10")
			.doesNotContain("fake:pass")
			.doesNotContain("word-7c1d");
		assertThat(names(dir)).isEmpty();
		b.destroy();
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void 실패해도_이전_묶음은_남는다(CapturedOutput log) throws Exception {
		Backups ok = backups(script("printf 'PGDMP-fake'"));
		String first = ok.start().orElseThrow();
		assertThat(await(ok).state()).isEqualTo("done");
		ok.destroy();
		Backups bad = backups(script("echo boom >&2\nexit 2"));
		bad.start().orElseThrow();
		Backups.Status s = await(bad);
		assertThat(s.state()).isEqualTo("failed");
		assertThat(s.error()).isEqualTo("pg_dump 가 실패했습니다(종료 2). 자세한 내용은 서버 로그를 보세요");
		assertThat(log.getOut()).contains("종료 2: boom");
		assertThat(bad.list()).extracting(Backups.BackupFile::id).containsExactly(first);
		assertThat(names(dir)).containsExactly("ondolith-j-backup-" + first + ".zip");
		bad.destroy();
	}

	@Test
	void 만드는_중에는_두_번째가_겹치지_않고_끝나면_다시_만든다() throws Exception {
		Path gate = Files.createFile(tmp.resolve("gate"));
		Path calls = tmp.resolve("calls");
		Backups b = backups(script("echo call >> '" + calls + "'\nwhile [ -f '" + gate + "' ]; do sleep 0.05; done\nprintf x"));
		String first = b.start().orElseThrow();
		assertThat(b.start()).isEmpty();
		assertThat(b.status()).isEqualTo(new Backups.Status("running", first, null));
		Files.delete(gate);
		assertThat(await(b).state()).isEqualTo("done");
		assertThat(Files.readAllLines(calls)).hasSize(1);
		String second = b.start().orElseThrow();
		assertThat(second).isNotEqualTo(first);
		assertThat(await(b).state()).isEqualTo("done");
		assertThat(b.list()).extracting(Backups.BackupFile::id).containsExactly(second, first);
		b.destroy();
	}

	@Test
	void 앱이_멈추면_pg_dump_를_끝내고_만드는_중_파일을_지운다() throws Exception {
		Path gate = Files.createFile(tmp.resolve("gate"));
		Path started = tmp.resolve("started");
		Backups b = backups(script("touch '" + started + "'\nwhile [ -f '" + gate + "' ]; do sleep 0.05; done\nprintf x"));
		b.start().orElseThrow();
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
		while (!Files.exists(started)) {
			assertThat(System.nanoTime()).isLessThan(deadline);
			Thread.sleep(20);
		}
		assertThat(names(dir)).isNotEmpty();
		b.destroy();
		Backups.Status s = b.status();
		assertThat(s.state()).isEqualTo("failed");
		assertThat(s.error()).isEqualTo("앱이 멈춰 백업을 그만두었습니다");
		assertThat(names(dir)).isEmpty();
	}

	@Test
	void 기동하면_남은_만드는_중_파일만_지운다() throws Exception {
		Files.createDirectories(dir);
		for (String n : List.of(".ondolith-j-backup-20261216-010203-004.zip.part", ".ondolith-j-backup-20261216-010203-004.dump.part",
				".ondolith-j-backup-20261216-010203-004.err.part", ".ondolith-j-backup-20261216-010203-004.pgpass.part",
				// 자동 묶음(6-E)의 만드는 중 파일도 같은 꼴이다
				".ondolith-j-backup-20261216-030000-000-auto.zip.part", ".ondolith-j-backup-20261216-030000-000-auto.pgpass.part",
				"ondolith-j-backup-20261216-010203-004.zip", "keep.part", ".ondolith-j-backup-x.zip.part")) {
			Files.writeString(dir.resolve(n), "x");
		}
		backups(script("printf x")).destroy();
		assertThat(names(dir)).containsExactly(".ondolith-j-backup-x.zip.part", "keep.part", "ondolith-j-backup-20261216-010203-004.zip");
	}

	@Test
	void 디스크_여유가_min_free_보다_작으면_pg_dump_를_부르지_않고_실패한다() throws Exception {
		Path called = tmp.resolve("called");
		Backups b = backups(script("touch '" + called + "'\nprintf x").toString(), Long.MAX_VALUE);
		b.start().orElseThrow();
		Backups.Status s = await(b);
		assertThat(s.state()).isEqualTo("failed");
		assertThat(s.error()).startsWith("서버 저장 공간이 모자랍니다").contains("ondolithj.media.min-free");
		assertThat(called).doesNotExist();
		b.destroy();
	}

	@Test
	void 목록과_파일은_꼴에_맞는_정규_파일만이고_새것부터다() throws Exception {
		Files.createDirectories(dir);
		Path older = Files.writeString(dir.resolve("ondolith-j-backup-20261215-010203-004.zip"), "a");
		Path newer = Files.writeString(dir.resolve("ondolith-j-backup-20261216-010203-004.zip"), "bb");
		Path outside = Files.writeString(tmp.resolve("outside.zip"), "secret");
		Files.createSymbolicLink(dir.resolve("ondolith-j-backup-20261217-010203-004.zip"), outside);
		Files.writeString(dir.resolve("other.zip"), "c");
		Files.createDirectories(dir.resolve("ondolith-j-backup-20261218-010203-004.zip"));
		Backups b = backups(script("printf x"));
		assertThat(b.list()).extracting(Backups.BackupFile::id, Backups.BackupFile::size)
			.containsExactly(org.assertj.core.groups.Tuple.tuple("20261216-010203-004", 2L),
					org.assertj.core.groups.Tuple.tuple("20261215-010203-004", 1L));
		assertThat(b.file("20261216-010203-004")).contains(newer);
		assertThat(b.file("20261215-010203-004")).contains(older);
		for (String bad : List.of("20261217-010203-004", "20261218-010203-004", "20261219-010203-004", "../outside",
				"20261216-010203-004.zip", "ondolith-j-backup-20261216-010203-004", "2026121-010203-004", "", "..")) {
			assertThat(b.file(bad)).as(bad).isEqualTo(Optional.empty());
		}
		assertThat(Files.isSymbolicLink(dir.resolve("ondolith-j-backup-20261217-010203-004.zip"))).isTrue();
		// 꼴 검사를 빼면 이 id 는 백업 폴더 밖의 진짜 파일에 닿는다(6-D 독립 검토 m-3)
		Files.createDirectories(dir.resolve("ondolith-j-backup-x"));
		Files.writeString(tmp.resolve("evil.zip"), "outside");
		assertThat(Files.isRegularFile(dir.resolve("ondolith-j-backup-x/../../evil.zip"))).isTrue();
		assertThat(b.file("x/../../evil")).isEmpty();
		b.destroy();
	}

	@Test
	void db_url_은_호스트_포트_DB_sslmode_로_나눈다() {
		assertThat(Backups.connection(URL, "u")).isEqualTo(Map.of("PGHOST", "127.0.0.1", "PGPORT", "5432", "PGDATABASE",
				"ondolithj", "PGUSER", "u", "PGSSLMODE", "disable"));
		// 설치가 만드는 꼴: IPv6 는 대괄호, DB 이름은 퍼센트 인코딩(InstallService.jdbcUrl)
		assertThat(Backups.connection("jdbc:postgresql://[::1]:5433/my%20db?sslmode=verify-full", "u")).isEqualTo(Map.of(
				"PGHOST", "::1", "PGPORT", "5433", "PGDATABASE", "my db", "PGUSER", "u", "PGSSLMODE", "verify-full"));
		// 포트·sslmode 가 없으면 넘기지 않는다(libpq 기본). loggerLevel 은 pgJDBC 의 로그 설정이라 버린다(Testcontainers 가 붙인다)
		assertThat(Backups.connection("jdbc:postgresql://db.example.com/ondolithj?loggerLevel=OFF", "u"))
			.isEqualTo(Map.of("PGHOST", "db.example.com", "PGDATABASE", "ondolithj", "PGUSER", "u"));
		// 설치는 밑줄 호스트를 받는다(InstallRequest db_host) — java.net.URI 는 이 꼴의 호스트를 못 읽는다(6-D 독립 검토 I-3)
		assertThat(Backups.connection("jdbc:postgresql://my_db:5432/ondolithj?sslmode=disable", "u")).isEqualTo(Map.of("PGHOST",
				"my_db", "PGPORT", "5432", "PGDATABASE", "ondolithj", "PGUSER", "u", "PGSSLMODE", "disable"));
		// DB 이름은 pgJDBC 처럼 푼다(URLDecoder): / 는 %2F, 한글은 UTF-8 바이트
		assertThat(Backups.connection("jdbc:postgresql://[fe80::1]/a%2Fb%ED%95%9C", "u"))
			.isEqualTo(Map.of("PGHOST", "fe80::1", "PGDATABASE", "a/b한", "PGUSER", "u"));
	}

	@Test
	void 나눌_수_없는_db_url_은_분명한_오류이고_값을_싣지_않는다() {
		for (String url : List.of("jdbc:postgresql://h1:5432,h2:5432/db", "jdbc:postgresql://h/db?password=hunter-fake",
				"jdbc:postgresql://h/db?sslmode=disable&user=other-fake", "jdbc:postgresql://h/db?ssl=true", "jdbc:postgresql:db",
				"jdbc:postgresql://h/", "jdbc:postgresql:///db", "jdbc:postgresql://h:x/db", "jdbc:postgresql://h/a/b",
				"jdbc:postgresql://other-fake@h/db", "jdbc:postgresql://h/a%2", "jdbc:postgresql://[::1/db", "jdbc:postgresql://h:/db")) {
			assertThatThrownBy(() -> Backups.connection(url, "u")).as(url)
				.hasMessageStartingWith("db.url 을 pg_dump 접속 값으로 바꿀 수 없습니다")
				.message()
				.doesNotContain("hunter-fake")
				.doesNotContain("other-fake");
		}
		assertThatThrownBy(() -> Backups.connection("jdbc:postgresql://h/db?password=hunter-fake", "u"))
			.hasMessageContaining("password");
	}

	@Test
	void 나눌_수_없는_db_url_이면_pg_dump_를_부르지_않고_실패한다() throws Exception {
		Path called = tmp.resolve("called");
		Backups b = new Backups(dir, uploads, "", script("touch '" + called + "'").toString(), "jdbc:postgresql://h1,h2/db",
				"u", PASSWORD, 0);
		b.start().orElseThrow();
		Backups.Status s = await(b);
		assertThat(s.state()).isEqualTo("failed");
		assertThat(s.error()).startsWith("db.url 을 pg_dump 접속 값으로 바꿀 수 없습니다");
		assertThat(called).doesNotExist();
		b.destroy();
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void pg_dump_가_접속하지_못하면_접속_문구만_응답에_있다(CapturedOutput log) throws Exception {
		Backups b = backups(script("echo 'pg_dump: error: connection to server at \"127.0.0.1\", port 5432 failed: FATAL:  password "
				+ "authentication failed for user \"fixture_owner\"' >&2\nexit 1"));
		b.start().orElseThrow();
		Backups.Status s = await(b);
		assertThat(s.state()).isEqualTo("failed");
		assertThat(s.error()).startsWith("pg_dump 가 DB 에 접속하지 못했습니다").contains("db.url").doesNotContain("127.0.0.1")
			.doesNotContain("fixture_owner");
		assertThat(log.getOut()).contains("password authentication failed");
		b.destroy();
	}

	@Test
	void 묶음을_쓰다_실패하면_응답에_서버_경로가_없다() throws Exception {
		put("media/2026/12/a", 10);
		Path locked = uploads.resolve("media/2026");
		Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("---------"));
		try {
			Backups b = backups(script("printf x"));
			b.start().orElseThrow();
			Backups.Status s = await(b);
			assertThat(s.state()).isEqualTo("failed");
			assertThat(s.error()).contains("AccessDeniedException").doesNotContain(tmp.toString()).doesNotContain("/");
			b.destroy();
		}
		finally {
			Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("rwx------"));
		}
	}

	/** 업로드 폴더가 설정 파일 폴더이거나 그 위면 설정 파일(seal.key·DB 비밀번호)이 묶음에 든다 — 거르지 않고 거절한다(6-D 독립 검토 I-2). */
	@Test
	void 업로드_폴더가_설정_파일을_품으면_pg_dump_를_부르지_않고_실패한다() throws Exception {
		Path called = tmp.resolve("called");
		Path app = Files.createDirectories(tmp.resolve("app"));
		config = Files.writeString(app.resolve("ondolith-j.properties"), "seal.key=fake-seal");
		for (Path root : List.of(app, tmp)) {
			uploads = root;
			Backups b = backups(script("touch '" + called + "'\nprintf x"));
			b.start().orElseThrow();
			Backups.Status s = await(b);
			assertThat(s.state()).as(root.toString()).isEqualTo("failed");
			assertThat(s.error()).isEqualTo(Backups.CONFIG_INSIDE);
			b.destroy();
		}
		assertThat(called).doesNotExist();
		assertThat(names(dir)).isEmpty();
		// 링크로 들어간 업로드 폴더도 실제 경로로 본다
		uploads = Files.createSymbolicLink(tmp.resolve("uploads-link"), app);
		Backups b = backups(script("printf x"));
		b.start().orElseThrow();
		assertThat(await(b).error()).isEqualTo(Backups.CONFIG_INSIDE);
		b.destroy();
	}

	@Test
	void 백업_폴더와_업로드_폴더가_같으면_실패한다() throws Exception {
		put("media/2026/12/a", 10);
		dir = uploads;
		Backups b = backups(script("printf x"));
		b.start().orElseThrow();
		Backups.Status s = await(b);
		assertThat(s.state()).isEqualTo("failed");
		assertThat(s.error()).isEqualTo(Backups.SAME_DIR);
		b.destroy();
	}

	@Test
	void DB_비밀번호에_줄바꿈이_있으면_pg_dump_를_부르지_않고_실패한다() throws Exception {
		Path called = tmp.resolve("called");
		for (String bad : List.of("line-fake\nsecond-fake", "line-fake\rsecond-fake")) {
			password = bad;
			Backups b = backups(script("touch '" + called + "'\nprintf x"));
			b.start().orElseThrow();
			Backups.Status s = await(b);
			assertThat(s.state()).isEqualTo("failed");
			assertThat(s.error()).startsWith("DB 비밀번호에 줄바꿈이 있어").doesNotContain("fake");
			b.destroy();
		}
		assertThat(called).doesNotExist();
	}

	@Test
	void pg_dump_환경은_물려받은_PG_변수를_지우고_접속_값과_비밀번호_파일만_넣는다() {
		Map<String, String> env = new java.util.HashMap<>(Map.of("PATH", "/usr/bin", "PGSERVICE", "fake-service",
				"PGPASSWORD", "fake-inherited", "PGHOSTADDR", "192.0.2.1", "HOME", "/home/fake"));
		Backups.libpq(env, Map.of("PGHOST", "h", "PGUSER", "u"), Path.of("/tmp/fake.pgpass"));
		assertThat(env).isEqualTo(Map.of("PATH", "/usr/bin", "HOME", "/home/fake", "PGHOST", "h", "PGUSER", "u", "PGPASSFILE",
				"/tmp/fake.pgpass"));
	}

	static final LocalDateTime AT = LocalDateTime.of(2026, 12, 16, 3, 0);

	static final String NEW_AUTO = "20261216-030000-000-auto";

	/** 자동 묶음(6-E) 셋 — 이름(id) 차례와 반대로 수정 시각을 준다(오래된 이름이 가장 새 수정 시각). 지우는 차례가 수정 시각이 아니라 id 임을 본다. */
	List<String> oldAutos() throws IOException {
		Files.createDirectories(dir);
		List<String> ids = List.of("20251201-030000-000-auto", "20251202-030000-000-auto", "20251203-030000-000-auto");
		for (int i = 0; i < ids.size(); i++) {
			Path p = Files.writeString(dir.resolve("ondolith-j-backup-" + ids.get(i) + ".zip"), "old-" + i);
			Files.setLastModifiedTime(p, java.nio.file.attribute.FileTime.from(java.time.Instant.parse("2026-01-0" + (9 - i) + "T00:00:00Z")));
		}
		return ids;
	}

	/** 자동 묶음에 딸린 것: 끝난 상태와, 그때 실행기의 상태(끝 처리가 상태를 바꾸기 전에 불리는지). */
	record Finished(Backups.Status result, String stateThen) {
	}

	@Test
	void 자동_묶음은_시작_시각에_auto_를_붙이고_다_만든_뒤에만_오래된_자동_묶음부터_보관_개수만큼_남긴다() throws Exception {
		List<String> old = oldAutos();
		// 지우지 않는 것: 수동 묶음, 자동 꼴 이름의 링크(바깥 파일을 가리킴)·폴더, 꼴이 아닌 파일(원문 이름 포함)
		Files.writeString(dir.resolve("ondolith-j-backup-20251130-010000-000.zip"), "manual");
		Path outside = Files.writeString(tmp.resolve("outside.zip"), "outside");
		Files.createSymbolicLink(dir.resolve("ondolith-j-backup-20251101-030000-000-auto.zip"), outside);
		Files.createDirectories(dir.resolve("ondolith-j-backup-20251102-030000-000-auto.zip"));
		Files.writeString(dir.resolve("note.txt"), "n");
		Files.writeString(dir.resolve("auto-20251201-0300.zip"), "o");
		// pg_dump 가 도는 때(새 묶음 완성 전)의 폴더 — 이때 지우면 실패한 날 이전 묶음도 사라진다
		Path seen = tmp.resolve("seen");
		Backups b = backups(script("ls '" + dir + "' > '" + seen + "'\nprintf 'PGDMP-fake'"));
		List<Finished> done = new java.util.concurrent.CopyOnWriteArrayList<>();
		String id = b.startAuto(AT, 2, z -> Optional.empty(), s -> done.add(new Finished(s, b.status().state()))).orElseThrow();
		assertThat(id).isEqualTo(NEW_AUTO);
		Backups.Status s = await(b);
		assertThat(s).isEqualTo(new Backups.Status("done", NEW_AUTO, null));
		assertThat(done).containsExactly(new Finished(s, "running"));
		assertThat(Files.readAllLines(seen)).contains("ondolith-j-backup-" + old.get(0) + ".zip", "ondolith-j-backup-" + old.get(1) + ".zip");
		assertThat(names(dir)).containsExactly("auto-20251201-0300.zip", "note.txt", "ondolith-j-backup-20251101-030000-000-auto.zip",
				"ondolith-j-backup-20251102-030000-000-auto.zip", "ondolith-j-backup-20251130-010000-000.zip",
				"ondolith-j-backup-" + old.get(2) + ".zip", "ondolith-j-backup-" + NEW_AUTO + ".zip");
		assertThat(Files.isSymbolicLink(dir.resolve("ondolith-j-backup-20251101-030000-000-auto.zip"))).isTrue();
		assertThat(Files.readString(outside)).isEqualTo("outside");
		assertThat(b.list()).extracting(Backups.BackupFile::id, Backups.BackupFile::auto)
			.containsExactly(org.assertj.core.groups.Tuple.tuple(NEW_AUTO, true), org.assertj.core.groups.Tuple.tuple(old.get(2), true),
					org.assertj.core.groups.Tuple.tuple("20251130-010000-000", false));
		assertThat(b.file(NEW_AUTO)).contains(dir.resolve("ondolith-j-backup-" + NEW_AUTO + ".zip"));
		for (String bad : List.of(NEW_AUTO + "x", "20261216-030000-000-AUTO", "20261216-030000-000-", "20261216-030000-000auto")) {
			assertThat(b.file(bad)).as(bad).isEmpty();
		}
		// 수동 만들기는 지우지 않는다 — 보관 개수는 자동 묶음에만 건다
		b.start().orElseThrow();
		assertThat(await(b).state()).isEqualTo("done");
		assertThat(b.list().stream().filter(f -> !f.auto())).hasSize(2);
		assertThat(b.list().stream().filter(Backups.BackupFile::auto)).hasSize(2);
		b.destroy();
	}

	@Test
	void 자동_백업이_실패하면_보관_정리를_하지_않고_이전_자동_묶음이_그대로다() throws Exception {
		List<String> old = oldAutos();
		Map<String, String> before = new TreeMap<>();
		for (String id : old) {
			before.put(id, Files.readString(dir.resolve("ondolith-j-backup-" + id + ".zip")));
		}
		Backups b = backups(script("echo boom >&2\nexit 2"));
		List<Backups.Status> done = new java.util.concurrent.CopyOnWriteArrayList<>();
		b.startAuto(AT, 1, z -> Optional.empty(), done::add).orElseThrow();
		Backups.Status s = await(b);
		assertThat(s.state()).isEqualTo("failed");
		assertThat(done).containsExactly(s);
		Map<String, String> after = new TreeMap<>();
		for (String id : old) {
			after.put(id, Files.readString(dir.resolve("ondolith-j-backup-" + id + ".zip")));
		}
		assertThat(after).isEqualTo(before);
		assertThat(names(dir)).hasSize(3).noneMatch(n -> n.endsWith(".part"));
		b.destroy();
	}

	@Test
	void 수동과_자동은_한_번에_하나다() throws Exception {
		Path gate = Files.createFile(tmp.resolve("gate"));
		Backups b = backups(script("while [ -f '" + gate + "' ]; do sleep 0.05; done\nprintf x"));
		List<Backups.Status> done = new java.util.concurrent.CopyOnWriteArrayList<>();
		String manual = b.start().orElseThrow();
		assertThat(b.startAuto(AT, 1, z -> Optional.empty(), done::add)).isEmpty();
		Files.delete(gate);
		assertThat(await(b)).isEqualTo(new Backups.Status("done", manual, null));
		assertThat(done).isEmpty();
		Files.createFile(gate);
		b.startAuto(AT, 1, z -> Optional.empty(), done::add).orElseThrow();
		assertThat(b.start()).isEmpty();
		Files.delete(gate);
		assertThat(await(b)).isEqualTo(new Backups.Status("done", NEW_AUTO, null));
		assertThat(done).hasSize(1);
		b.destroy();
	}

	@Test
	void 자동도_업로드_폴더가_설정_파일을_품거나_백업_폴더와_같으면_실패하고_이전_자동_묶음을_지우지_않는다() throws Exception {
		List<String> old = oldAutos();
		Path called = tmp.resolve("called");
		config = Files.writeString(tmp.resolve("ondolith-j.properties"), "seal.key=fake-seal");
		uploads = tmp;
		Backups b = backups(script("touch '" + called + "'\nprintf x"));
		List<Backups.Status> done = new java.util.concurrent.CopyOnWriteArrayList<>();
		b.startAuto(AT, 1, z -> Optional.empty(), done::add).orElseThrow();
		assertThat(await(b).error()).isEqualTo(Backups.CONFIG_INSIDE);
		b.destroy();
		uploads = dir;
		b = backups(script("touch '" + called + "'\nprintf x"));
		b.startAuto(AT, 1, z -> Optional.empty(), done::add).orElseThrow();
		assertThat(await(b).error()).isEqualTo(Backups.SAME_DIR);
		b.destroy();
		assertThat(done).extracting(Backups.Status::state).containsExactly("failed", "failed");
		assertThat(called).doesNotExist();
		assertThat(b.list()).extracting(Backups.BackupFile::id).containsExactlyElementsOf(old.reversed());
	}

	@Test
	void 폴더에_더_미래_id_의_자동_묶음이_있어도_방금_만든_묶음은_지우지_않는다() throws Exception {
		// 서버 시계가 뒤로 갔거나 다른 서버의 묶음을 복사해 넣은 경우(6-E 독립 검토 C-1). 보관 2 는 방금 것 + 나머지 중 id 가 가장 큰 것, 보관 1 은 방금 것만
		oldAutos();
		Files.writeString(dir.resolve("ondolith-j-backup-20270101-030000-000-auto.zip"), "future-1");
		Files.writeString(dir.resolve("ondolith-j-backup-20270102-030000-000-auto.zip"), "future-2");
		Backups b = backups(script("printf x"));
		b.startAuto(AT, 2, z -> Optional.empty(), s -> {
		}).orElseThrow();
		assertThat(await(b)).isEqualTo(new Backups.Status("done", NEW_AUTO, null));
		assertThat(b.list()).extracting(Backups.BackupFile::id).containsExactly("20270102-030000-000-auto", NEW_AUTO);
		b.startAuto(AT.plusDays(1), 1, z -> Optional.empty(), s -> {
		}).orElseThrow();
		assertThat(await(b)).isEqualTo(new Backups.Status("done", "20261217-030000-000-auto", null));
		assertThat(b.list()).extracting(Backups.BackupFile::id).containsExactly("20261217-030000-000-auto");
		b.destroy();
	}

	@Test
	void 보관_정리에서_폴더를_읽지_못해도_새_묶음은_성공이고_이전_자동_묶음은_그대로다() throws Exception {
		// 6-E 독립 검토 m-3. pg_dump 가 도는 동안 폴더의 읽기 권한만 뺀다 — 묶음 쓰기·옮기기(쓰기·찾기 권한)는 되고 정리의 목록 읽기만 실패한다
		List<String> old = oldAutos();
		Backups b = backups(script("chmod 300 '" + dir + "'\nprintf x"));
		try {
			b.startAuto(AT, 1, z -> Optional.empty(), s -> {
			}).orElseThrow();
			assertThat(await(b)).isEqualTo(new Backups.Status("done", NEW_AUTO, null));
		}
		finally {
			Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"));
		}
		assertThat(b.list()).extracting(Backups.BackupFile::id).containsExactly(NEW_AUTO, old.get(2), old.get(1), old.get(0));
		b.destroy();
	}
}
