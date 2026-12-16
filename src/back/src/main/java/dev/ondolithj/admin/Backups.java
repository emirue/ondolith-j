package dev.ondolithj.admin;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 백업 묶음 만들기(6-D, FR-713, 개요 U2·U3·R1). 요청 안에서 만들지 않는다 — 이 실행기(스레드 하나)가 뒤에서 만들고, 한 번에 하나다(두 번째 start 는 빈 값).
 * 묶음은 zip 하나: db.dump(pg_dump --format=custom, 세션 두 표의 데이터 뺌 — 살아 있는 세션 ID 가 평문이다)와 uploads/(업로드 폴더 전부, 링크는 따라가지
 * 않는다). 설정 파일·seal.key 는 넣지 않는다. 압축하지 않는다 — 덤프는 이미 압축돼 있고 사진은 JPEG·PNG 다(원문과 같다).
 * pg_dump 는 셸 없이 인자 배열로 부른다. 접속 값은 libpq 환경 변수로, 비밀번호는 0600 비밀번호 파일(PGPASSFILE)로 넘긴다 — 인자는 ps 에 보이고,
 * PGPASSWORD 는 libpq 문서가 권하지 않는다(일부 OS 는 남의 환경 변수를 ps 로 보인다). 실행 경로는 설정(ondolithj.backup.pg-dump)으로만 바꾼다.
 * 만드는 중 파일(.part)은 백업 폴더 안에 0600 으로 두고 끝나면 지운다. 완성본은 임시 이름에 다 쓴 뒤 원자적으로 옮긴다 — 실패해도 이전 묶음은 그대로다.
 * 상태는 메모리에만 있다. 재시작하면 idle 이고, 기동 때 남은 .part 를 지운다.
 * ponytail: 프로세스 하나 기준이다(원문 backup.Mu 와 같다). 6-E 자동 백업도 이 실행기에 얹는다.
 */
@Component
class Backups implements DisposableBean {

	private static final Logger log = LoggerFactory.getLogger(Backups.class);

	/** 묶음 id(서버 시계의 만든 시각, 밀리초까지 — 앞 묶음이 1초 안에 끝나도 이름이 겹치지 않게). 내려받기는 이 꼴의 id 로만 고른다. */
	static final Pattern ID = Pattern.compile("\\d{8}-\\d{6}-\\d{3}");

	private static final Pattern NAME = Pattern.compile("ondolith-j-backup-(" + ID.pattern() + ")\\.zip");

	private static final Pattern PART = Pattern.compile("\\.ondolith-j-backup-" + ID.pattern() + "\\.(dump|err|pgpass|zip)\\.part");

	private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss-SSS");

	/** ponytail: pg_dump 시한 60분은 원문에 없는 값이다. 큰 DB 에서 걸리면 설정으로 뺀다. */
	private static final long TIMEOUT_MINUTES = 60;

	/** 실패 문구에 싣는 stderr 의 끝(바이트·줄). */
	private static final int TAIL_BYTES = 4096;

	private static final int TAIL_LINES = 5;

	private static final long MIB = 1024 * 1024;

	/** pgJDBC 에만 있는 로그 설정이라 버리는 매개변수(Testcontainers 가 붙인다). 그 밖에는 sslmode 만 받는다 — 접속을 바꾸는 값을 조용히 잃지 않게. */
	private static final Set<String> IGNORED = Set.of("loggerLevel");

	private static final FileAttribute<Set<PosixFilePermission>> DIR = PosixFilePermissions
		.asFileAttribute(PosixFilePermissions.fromString("rwx------"));

	private static final FileAttribute<Set<PosixFilePermission>> FILE = PosixFilePermissions
		.asFileAttribute(PosixFilePermissions.fromString("rw-------"));

	/** state 는 idle·running·done·failed. id·error 는 마지막(또는 지금) 만들기의 것이다. */
	record Status(String state, String id, String error) {
	}

	record BackupFile(String id, long size, Instant createdAt) {
	}

	/** 화면에 그대로 보이는 실패 문구(코드 상수 + 설정 값·pg_dump stderr 끝). 비밀번호를 싣지 않는다. */
	static final class Failed extends RuntimeException {

		Failed(String message) {
			super(message, null, false, false);
		}
	}

	private final Path dir;

	private final Path uploads;

	private final String pgDump;

	private final String url;

	private final String user;

	private final String password;

	private final long minFree;

	private final ExecutorService worker = Executors
		.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("backup").factory());

	/** this 로 잠근다. */
	private Status status = new Status("idle", null, null);

	Backups(@Value("${ondolithj.backup-dir}") Path dir, @Value("${ondolithj.upload-dir}") Path uploads,
			@Value("${ondolithj.backup.pg-dump:pg_dump}") String pgDump, @Value("${spring.datasource.url}") String url,
			@Value("${spring.datasource.username}") String user, @Value("${spring.datasource.password}") String password,
			@Value("${ondolithj.media.min-free:1073741824}") long minFree) {
		this.dir = dir.toAbsolutePath().normalize();
		this.uploads = uploads.toAbsolutePath().normalize();
		this.pgDump = pgDump;
		this.url = url;
		this.user = user;
		this.password = password;
		this.minFree = minFree;
		sweep();
	}

	/** 만들기를 맡기고 id 를 돌려준다. 이미 만드는 중이면 빈 값. */
	synchronized Optional<String> start() {
		if (status.state().equals("running")) {
			return Optional.empty();
		}
		String id = STAMP.format(LocalDateTime.now());
		status = new Status("running", id, null);
		worker.execute(() -> run(id));
		return Optional.of(id);
	}

	synchronized Status status() {
		return status;
	}

	/** 다 만든 묶음(이름 꼴에 맞는 정규 파일 — 링크 아님), 새것부터. */
	List<BackupFile> list() {
		if (!Files.isDirectory(dir)) {
			return List.of();
		}
		List<BackupFile> out = new ArrayList<>();
		try (DirectoryStream<Path> s = Files.newDirectoryStream(dir)) {
			for (Path p : s) {
				Matcher m = NAME.matcher(p.getFileName().toString());
				if (!m.matches()) {
					continue;
				}
				BasicFileAttributes a;
				try {
					a = Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
				}
				catch (NoSuchFileException e) {
					continue;
				}
				if (a.isRegularFile()) {
					out.add(new BackupFile(m.group(1), a.size(), a.lastModifiedTime().toInstant()));
				}
			}
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		out.sort(Comparator.comparing(BackupFile::id).reversed());
		return out;
	}

	/** id 의 묶음. 경로는 id 꼴을 지난 값으로만 만든다 — 요청 글자를 파일 이름에 넣지 않는다. */
	Optional<Path> file(String id) {
		if (!ID.matcher(id).matches()) {
			return Optional.empty();
		}
		Path p = dir.resolve("ondolith-j-backup-" + id + ".zip");
		return Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS) ? Optional.of(p) : Optional.empty();
	}

	/**
	 * JDBC 주소를 libpq 환경 변수로 나눈다. 받는 꼴은 jdbc:postgresql://호스트[:포트]/DB[?sslmode=…] 하나다(설치가 만드는 꼴, IPv6 는 대괄호).
	 * 다중 호스트·사용자 정보·sslmode 밖의 매개변수는 실패다. 문구에는 매개변수 이름만 싣는다 — 값에 비밀번호가 있을 수 있다.
	 */
	static Map<String, String> connection(String url, String user) {
		URI u;
		try {
			u = new URI(url.startsWith("jdbc:") ? url.substring("jdbc:".length()) : url);
		}
		catch (URISyntaxException e) {
			throw unusable("주소 꼴이 아님");
		}
		// 호스트가 없으면 URI 가 서버 주소로 풀지 못한 꼴이다(다중 호스트·빈 호스트·숫자 아닌 포트)
		String path = u.getPath();
		if (!"postgresql".equals(u.getScheme()) || u.getHost() == null || u.getUserInfo() != null || path == null
				|| !path.matches("/[^/]+")) {
			throw unusable("jdbc:postgresql://호스트:포트/DB 꼴이 아님");
		}
		String host = u.getHost();
		Map<String, String> env = new HashMap<>();
		env.put("PGHOST", host.startsWith("[") ? host.substring(1, host.length() - 1) : host);
		if (u.getPort() != -1) {
			env.put("PGPORT", Integer.toString(u.getPort()));
		}
		env.put("PGDATABASE", path.substring(1));
		env.put("PGUSER", user);
		if (u.getRawQuery() != null) {
			for (String pair : u.getRawQuery().split("&")) {
				int eq = pair.indexOf('=');
				String key = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8);
				if (key.equals("sslmode")) {
					env.put("PGSSLMODE", URLDecoder.decode(eq < 0 ? "" : pair.substring(eq + 1), StandardCharsets.UTF_8));
				}
				else if (!IGNORED.contains(key)) {
					throw unusable("지원하지 않는 매개변수 " + key);
				}
			}
		}
		return env;
	}

	private static Failed unusable(String why) {
		return new Failed("db.url 을 pg_dump 접속 값으로 바꿀 수 없습니다: " + why);
	}

	private void run(String id) {
		String error = null;
		try {
			make(id);
		}
		catch (Failed e) {
			error = e.getMessage();
		}
		catch (InterruptedException e) {
			error = "앱이 멈춰 백업을 그만두었습니다";
		}
		catch (IOException | RuntimeException e) {
			error = "백업을 만들지 못했습니다: " + e;
		}
		finally {
			for (String kind : List.of("dump", "err", "pgpass", "zip")) {
				try {
					Files.deleteIfExists(part(id, kind));
				}
				catch (IOException e) {
					log.warn("백업 임시 파일을 지우지 못했습니다: {}", e.getClass().getSimpleName());
				}
			}
		}
		if (error == null) {
			log.info("백업을 만들었습니다: {}", id);
		}
		else {
			log.warn("백업 실패 {}: {}", id, error);
		}
		synchronized (this) {
			status = new Status(error == null ? "done" : "failed", id, error);
		}
	}

	private void make(String id) throws IOException, InterruptedException {
		Map<String, String> env = connection(url, user);
		Files.createDirectories(dir, DIR);
		long free = Files.getFileStore(dir).getUsableSpace();
		if (free < minFree) {
			throw new Failed("서버 저장 공간이 모자랍니다(남은 " + free / MIB + " MiB, 최소 " + minFree / MIB
					+ " MiB — ondolithj.media.min-free)");
		}
		Path dump = create(id, "dump");
		Path err = create(id, "err");
		Path pass = create(id, "pgpass");
		// .pgpass 꼴: 모든 호스트·포트·DB·계정에 이 비밀번호. : 와 \ 는 \ 로 이스케이프한다(libpq 문서)
		Files.writeString(pass, "*:*:*:*:" + password.replace("\\", "\\\\").replace(":", "\\:"));
		ProcessBuilder pb = new ProcessBuilder(pgDump, "--format=custom", "--no-password", "--exclude-table-data=spring_session",
				"--exclude-table-data=spring_session_attributes")
			.redirectOutput(dump.toFile())
			.redirectError(err.toFile());
		// 서버 계정에 남은 libpq 변수(PGPASSWORD·PGSERVICE 등)가 섞이지 않게 비우고 넣는다
		pb.environment().keySet().removeIf(k -> k.startsWith("PG"));
		pb.environment().putAll(env);
		pb.environment().put("PGPASSFILE", pass.toString());
		Process p;
		try {
			p = pb.start();
		}
		catch (IOException e) {
			throw new Failed("pg_dump 를 실행하지 못했습니다(" + pgDump + "). 서버에 DB 와 같은 판 이상의 PostgreSQL 클라이언트를 설치하거나 "
					+ "설정 ondolithj.backup.pg-dump 를 고치세요");
		}
		try {
			if (!p.waitFor(TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
				throw new Failed("pg_dump 가 " + TIMEOUT_MINUTES + "분 안에 끝나지 않았습니다");
			}
		}
		finally {
			p.destroyForcibly();
		}
		if (p.exitValue() != 0) {
			throw new Failed(failure(p.exitValue(), err));
		}
		Path zip = create(id, "zip");
		try (ZipOutputStream out = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(zip), 1 << 16))) {
			out.setLevel(Deflater.NO_COMPRESSION);
			add(out, "db.dump", dump, Files.getLastModifiedTime(dump));
			if (Files.isDirectory(uploads)) {
				addUploads(out);
			}
		}
		Files.move(zip, dir.resolve("ondolith-j-backup-" + id + ".zip"), StandardCopyOption.ATOMIC_MOVE);
	}

	/** 실패 문구: stderr 끝 몇 줄(비밀번호 가림). 판이 낮아 거절했으면 원인을 앞에 둔다. */
	private String failure(int code, Path err) throws IOException {
		String text;
		try (SeekableByteChannel ch = Files.newByteChannel(err)) {
			ByteBuffer b = ByteBuffer.allocate((int) Math.min(ch.size(), TAIL_BYTES));
			ch.position(ch.size() - b.capacity());
			while (b.hasRemaining() && ch.read(b) >= 0) {
				// 끝까지 읽는다
			}
			text = new String(b.array(), 0, b.position(), StandardCharsets.UTF_8);
		}
		if (!password.isEmpty()) {
			text = text.replace(password, "***");
		}
		List<String> lines = text.strip().lines().toList();
		String tail = String.join(" / ", lines.subList(Math.max(0, lines.size() - TAIL_LINES), lines.size()));
		String cause = text.contains("server version mismatch")
				? "pg_dump 판이 DB 서버보다 낮습니다. DB 와 같은 판 이상의 PostgreSQL 클라이언트를 설치하세요. " : "";
		return cause + "pg_dump 가 실패했습니다(종료 " + code + "): " + tail;
	}

	/** 업로드 폴더를 걷는다. 링크는 따라가지 않고(FOLLOW_LINKS 없이 링크 자체의 속성), 백업 폴더가 그 안에 있으면 건너뛴다. */
	private void addUploads(ZipOutputStream out) throws IOException {
		Path root = uploads.toRealPath();
		Path self = dir.toRealPath();
		Files.walkFileTree(root, new SimpleFileVisitor<>() {

			@Override
			public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes a) {
				return d.equals(self) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
				if (a.isRegularFile()) {
					add(out, "uploads/" + root.relativize(f), f, a.lastModifiedTime());
				}
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFileFailed(Path f, IOException e) throws IOException {
				// 걷는 동안 지워진 사진·첨부는 건너뛴다
				if (e instanceof NoSuchFileException) {
					return FileVisitResult.CONTINUE;
				}
				throw e;
			}
		});
	}

	/** 파일 하나를 흘려 넣는다(메모리에 모으지 않는다). 열 때도 링크를 따라가지 않는다 — 걸은 뒤 링크로 바뀐 파일은 실패다. */
	private static void add(ZipOutputStream out, String name, Path file, FileTime modified) throws IOException {
		InputStream in;
		try {
			in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS);
		}
		catch (NoSuchFileException e) {
			return;
		}
		try (in) {
			ZipEntry entry = new ZipEntry(name);
			entry.setLastModifiedTime(modified);
			out.putNextEntry(entry);
			in.transferTo(out);
			out.closeEntry();
		}
	}

	private Path part(String id, String kind) {
		return dir.resolve(".ondolith-j-backup-" + id + "." + kind + ".part");
	}

	private Path create(String id, String kind) throws IOException {
		return Files.createFile(part(id, kind), FILE);
	}

	/** 앞 프로세스가 죽으며 남긴 만드는 중 파일을 지운다. 이름 꼴이 정확히 맞는 것만. */
	private void sweep() {
		if (!Files.isDirectory(dir)) {
			return;
		}
		try (DirectoryStream<Path> s = Files.newDirectoryStream(dir)) {
			for (Path p : s) {
				if (PART.matcher(p.getFileName().toString()).matches()) {
					Files.deleteIfExists(p);
				}
			}
		}
		catch (IOException e) {
			log.warn("남은 백업 임시 파일을 지우지 못했습니다: {}", e.getClass().getSimpleName());
		}
	}

	/** 만드는 중이면 pg_dump 를 끝내고(인터럽트 → destroyForcibly) 만드는 중 파일을 지운 뒤 돌아온다. 사이트 유형 전환의 컨텍스트 닫기도 여기로 온다. */
	@Override
	public void destroy() throws InterruptedException {
		worker.shutdownNow();
		worker.awaitTermination(10, TimeUnit.SECONDS);
	}
}
