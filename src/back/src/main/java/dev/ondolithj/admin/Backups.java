package dev.ondolithj.admin;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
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
import java.util.function.Consumer;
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
 * 묶음은 zip 하나: db.dump(pg_dump --format=custom, 세션 두 표와 인증번호 표의 데이터 뺌 — 살아 있는 세션 ID 가 평문이고, 인증번호는 5분짜리다)와 uploads/(업로드 폴더 전부, 링크는 따라가지
 * 않는다). 설정 파일·seal.key 는 넣지 않는다. 압축하지 않는다 — 덤프는 이미 압축돼 있고 사진은 JPEG·PNG 다(원문과 같다).
 * pg_dump 는 셸 없이 인자 배열로 부른다. 접속 값은 libpq 환경 변수로, 비밀번호는 0600 비밀번호 파일(PGPASSFILE)로 넘긴다 — 인자는 ps 에 보이고,
 * PGPASSWORD 는 libpq 문서가 권하지 않는다(일부 OS 는 남의 환경 변수를 ps 로 보인다). 실행 경로는 설정(ondolithj.backup.pg-dump)으로만 바꾼다.
 * 만드는 중 파일(.part)은 백업 폴더 안에 0600 으로 두고 끝나면 지운다. 완성본은 임시 이름에 다 쓴 뒤 원자적으로 옮긴다 — 실패해도 이전 묶음은 그대로다.
 * 상태는 메모리에만 있다. 재시작하면 idle 이고, 기동 때 남은 .part 를 지운다.
 * ponytail: 프로세스 하나 기준이다(원문 backup.Mu 와 같다). 6-E 자동 백업(AutoBackup)도 이 실행기에 얹는다 — 한 번에 하나는 수동·자동을 함께 센다.
 */
@Component
class Backups implements DisposableBean {

	private static final Logger log = LoggerFactory.getLogger(Backups.class);

	/** 자동 묶음(6-E) id 의 끝. 보관 개수는 이것으로 가른 자동 묶음에만 건다. */
	static final String AUTO = "-auto";

	/** 묶음 id(서버 시계의 만든 시각, 밀리초까지 — 앞 묶음이 1초 안에 끝나도 이름이 겹치지 않게. 자동이면 끝에 -auto). 내려받기는 이 꼴의 id 로만 고른다. */
	static final Pattern ID = Pattern.compile("\\d{8}-\\d{6}-\\d{3}(?:" + AUTO + ")?");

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

	/** jdbc:postgresql://(호스트 | [IPv6])[:포트]/DB[?매개변수]. 호스트 글자는 설치 규칙(InstallRequest db_host)에서 대괄호·콜론을 뺀 것이다. */
	private static final Pattern JDBC = Pattern
		.compile("jdbc:postgresql://(\\[[A-Za-z0-9.:]+\\]|[A-Za-z0-9._-]+)(?::(\\d{1,5}))?/([^/?]+)(?:\\?(.*))?");

	private static final FileAttribute<Set<PosixFilePermission>> DIR = PosixFilePermissions
		.asFileAttribute(PosixFilePermissions.fromString("rwx------"));

	private static final FileAttribute<Set<PosixFilePermission>> FILE = PosixFilePermissions
		.asFileAttribute(PosixFilePermissions.fromString("rw-------"));

	/** state 는 idle·running·done·failed. id·error 는 마지막(또는 지금) 만들기의 것이다. sent 는 자동 묶음을 둔 버킷 키(6-F4) — 서버에 남겼으면 null. */
	record Status(String state, String id, String error, String sent) {

		Status(String state, String id, String error) {
			this(state, id, error, null);
		}
	}

	/** 자동 묶음을 서버 밖(버킷)에 둔다. 두지 않으면(저장 위치 로컬) 빈 값, 두지 못하면 예외. 돌려주는 값은 둔 자리다. */
	interface Offsite {

		Optional<String> put(Path zip) throws IOException;
	}

	record BackupFile(String id, long size, Instant createdAt, boolean auto) {
	}

	static final String CONFIG_INSIDE = "업로드 폴더(upload.dir)가 설정 파일을 품고 있어 백업하지 않습니다 — 묶음에 seal.key·DB 비밀번호가 "
			+ "들어갑니다. upload.dir 을 설정 파일 폴더 밖으로 옮기세요";

	static final String SAME_DIR = "백업 폴더(backup.dir)와 업로드 폴더(upload.dir)가 같아 백업하지 않습니다. 둘을 다른 폴더로 두세요";

	/**
	 * 실패. message 는 목록 응답에 그대로 보이는 요약이라 서버 경로·pg_dump stderr 를 싣지 않는다(6-D 독립 검토 m-6). detail 은 서버 로그에만 남긴다.
	 * 둘 다 비밀번호를 싣지 않는다.
	 */
	static final class Failed extends RuntimeException {

		final String detail;

		Failed(String message) {
			this(message, "");
		}

		Failed(String message, String detail) {
			super(message, null, false, false);
			this.detail = detail;
		}
	}

	private final Path dir;

	private final Path uploads;

	/** 설정 파일(ondolith-j.properties) 자리. 모르면 null(시험·설정 파일 없는 배치). */
	private final Path config;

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
			@Value("${ondolithj.config-file:}") String config, @Value("${ondolithj.backup.pg-dump:pg_dump}") String pgDump, @Value("${spring.datasource.url}") String url,
			@Value("${spring.datasource.username}") String user, @Value("${spring.datasource.password}") String password,
			@Value("${ondolithj.media.min-free:1073741824}") long minFree) {
		this.dir = dir.toAbsolutePath().normalize();
		this.uploads = uploads.toAbsolutePath().normalize();
		this.config = config.isEmpty() ? null : Path.of(config).toAbsolutePath().normalize();
		this.pgDump = pgDump;
		this.url = url;
		this.user = user;
		this.password = password;
		this.minFree = minFree;
		sweep();
	}

	/** 만들기를 맡기고 id 를 돌려준다. 이미 만드는 중이면 빈 값. */
	synchronized Optional<String> start() {
		return start(STAMP.format(LocalDateTime.now()), 0, zip -> Optional.empty(), s -> {
		});
	}

	/**
	 * 자동 백업(6-E). id 는 at(서버 시계의 시작 시각)에 -auto 를 붙인다. 다 만든 뒤 offsite 에 넘긴다(6-F4) — 두었으면 서버의 새 묶음을 지우고 정리하지 않는다(원문
	 * FR-722: 보관 개수는 서버에 남긴 묶음에만 센다). 두지 않았거나 두지 못했으면 자동 묶음을 새것부터 keep 개 남기고 지운다(수동 묶음은 세지도 지우지도 않는다) —
	 * 두지 못했으면 실패다. 끝나면(성공·실패·멈춤) 실행기 스레드에서 done 을 부른다 — 상태가 running 을 벗어나기 전이라, 그 사이 다른 만들기가 끼지 못한다.
	 */
	synchronized Optional<String> startAuto(LocalDateTime at, int keep, Offsite offsite, Consumer<Status> done) {
		return start(STAMP.format(at) + AUTO, keep, offsite, done);
	}

	private synchronized Optional<String> start(String id, int keep, Offsite offsite, Consumer<Status> done) {
		if (status.state().equals("running")) {
			return Optional.empty();
		}
		status = new Status("running", id, null);
		worker.execute(() -> run(id, keep, offsite, done));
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
					out.add(new BackupFile(m.group(1), a.size(), a.lastModifiedTime().toInstant(), m.group(1).endsWith(AUTO)));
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
	 * JDBC 주소를 libpq 환경 변수로 나눈다. 받는 꼴은 jdbc:postgresql://호스트[:포트]/DB[?sslmode=…] 하나다 — 설치가 만드는 꼴(InstallService.jdbcUrl:
	 * 호스트는 InstallRequest 의 글자, IPv6 는 대괄호, DB 이름은 퍼센트 인코딩)을 직접 푼다. java.net.URI 는 밑줄 호스트(my_db)를 읽지 못한다(6-D 독립 검토 I-3).
	 * DB 이름은 pgJDBC 처럼 URLDecoder 로 푼다(같은 DB 에 붙게). 다중 호스트·사용자 정보·sslmode 밖의 매개변수는 실패다.
	 * 문구에는 매개변수 이름만 싣는다 — 값에 비밀번호가 있을 수 있다.
	 */
	static Map<String, String> connection(String url, String user) {
		Matcher m = JDBC.matcher(url);
		if (!m.matches()) {
			throw unusable("jdbc:postgresql://호스트:포트/DB 꼴이 아님");
		}
		String host = m.group(1);
		Map<String, String> env = new HashMap<>();
		env.put("PGHOST", host.startsWith("[") ? host.substring(1, host.length() - 1) : host);
		if (m.group(2) != null) {
			env.put("PGPORT", m.group(2));
		}
		try {
			env.put("PGDATABASE", URLDecoder.decode(m.group(3), StandardCharsets.UTF_8));
		}
		catch (IllegalArgumentException e) {
			throw unusable("DB 이름의 퍼센트 인코딩이 잘못됨");
		}
		env.put("PGUSER", user);
		if (m.group(4) != null) {
			for (String pair : m.group(4).split("&")) {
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

	/** 서버 계정에 남은 libpq 변수(PGPASSWORD·PGSERVICE 등)가 섞이지 않게 비우고 접속 값과 비밀번호 파일만 넣는다. */
	static void libpq(Map<String, String> target, Map<String, String> connection, Path pass) {
		target.keySet().removeIf(k -> k.startsWith("PG"));
		target.putAll(connection);
		target.put("PGPASSFILE", pass.toString());
	}

	private static Failed unusable(String why) {
		return new Failed("db.url 을 pg_dump 접속 값으로 바꿀 수 없습니다: " + why);
	}

	private void run(String id, int keep, Offsite offsite, Consumer<Status> done) {
		String error = null;
		String detail = "";
		String sent = null;
		try {
			make(id);
			if (keep > 0) {
				sent = offsite(id, keep, offsite);
			}
		}
		catch (Failed e) {
			error = e.getMessage();
			detail = e.detail;
		}
		catch (InterruptedException e) {
			error = "앱이 멈춰 백업을 그만두었습니다";
		}
		catch (IOException | RuntimeException e) {
			// 예외 문구에는 서버 절대 경로가 실린다 — 응답에는 종류만, 문구는 로그에
			error = "묶음을 만들지 못했습니다(" + e.getClass().getSimpleName() + "). 자세한 내용은 서버 로그를 보세요";
			detail = String.valueOf(e.getMessage());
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
			log.warn("백업 실패 {}: {}{}", id, error, detail.isEmpty() ? "" : " — " + mask(detail));
		}
		Status result = new Status(error == null ? "done" : "failed", id, error, sent);
		try {
			done.accept(result);
		}
		catch (RuntimeException e) {
			// 던지면 상태가 running 에 갇힌다
			log.warn("백업 끝 처리 실패 {}: {}", id, e.getClass().getSimpleName());
		}
		synchronized (this) {
			status = result;
		}
	}

	/** 자동 묶음을 offsite 에 넘기고 둔 자리를 돌려준다(두지 않았으면 null). 두지 못한 날은 서버에 남기고 정리한 뒤 실패다 — 문구에 서버의 말(버킷 응답)은 싣지 않는다. */
	private String offsite(String id, int keep, Offsite offsite) {
		Path zip = dir.resolve("ondolith-j-backup-" + id + ".zip");
		Optional<String> sent;
		try {
			sent = offsite.put(zip);
		}
		catch (IOException | RuntimeException e) {
			prune(id, keep);
			throw new Failed("버킷에 올리지 못해 이 서버에 남겼습니다(" + e.getClass().getSimpleName() + "). 자세한 내용은 서버 로그를 보세요",
					e.getMessage() + (e.getCause() == null ? "" : " — " + e.getCause().getMessage()));
		}
		if (sent.isEmpty()) {
			prune(id, keep);
			return null;
		}
		try {
			Files.delete(zip);
		}
		catch (IOException e) {
			// 버킷에는 있다 — 남은 서버 묶음은 서버에 남기는 날(로컬·버킷 거부)의 정리가 센다
			log.warn("버킷에 올린 자동 묶음을 서버에서 지우지 못했습니다: {} ({})", id, e.getClass().getSimpleName());
		}
		return sent.get();
	}

	/**
	 * 방금 만든 자동 묶음(made)은 두고, 나머지 자동 묶음은 새것(id)부터 keep - 1 개 남기고 지운다(6-E). 폴더에 made 보다 id 가 큰 묶음이 있어도
	 * (시계가 뒤로 감·복사해 넣음) made 를 지우지 않는다(6-E 독립 검토 C-1). list() 가 이름 꼴에 맞는 정규 파일(링크 아님)만 주므로 수동 묶음·링크·다른 파일은 건드리지 않는다.
	 * 정리가 실패해도(폴더 읽기·지우기) 새 묶음은 다 만들었으니 성공으로 두고 로그만 남긴다 — 다음 자동 백업이 다시 지운다(m-3).
	 */
	private void prune(String made, int keep) {
		try {
			List<BackupFile> others = list().stream().filter(f -> f.auto() && !f.id().equals(made)).toList();
			for (BackupFile f : others.subList(Math.min(keep - 1, others.size()), others.size())) {
				try {
					Files.deleteIfExists(dir.resolve("ondolith-j-backup-" + f.id() + ".zip"));
				}
				catch (IOException e) {
					log.warn("오래된 자동 백업을 지우지 못했습니다 {}: {}", f.id(), e.getClass().getSimpleName());
				}
			}
		}
		catch (RuntimeException e) {
			log.warn("오래된 자동 백업을 정리하지 못했습니다: {}", e.getClass().getSimpleName());
		}
	}

	private void make(String id) throws IOException, InterruptedException {
		Map<String, String> env = connection(url, user);
		Files.createDirectories(dir, DIR);
		if (Files.isDirectory(uploads)) {
			Path root = uploads.toRealPath();
			// 같으면 업로드를 걷다 백업 폴더라 통째로 건너뛰어, 업로드 없는 묶음이 done 이 된다(6-D 독립 검토 m-1)
			if (root.equals(dir.toRealPath())) {
				throw new Failed(SAME_DIR);
			}
			// 설정 파일을 걸러 넣지 않고 거절한다 — 묶음에 무엇이 빠졌는지 운영자가 알아야 한다(6-D 독립 검토 I-2)
			if (config != null && Files.exists(config) && config.toRealPath().startsWith(root)) {
				throw new Failed(CONFIG_INSIDE);
			}
		}
		// 비밀번호 파일은 한 줄에 한 항목이다 — 줄바꿈이 있으면 뒤 줄이 다른 항목이 된다(6-D 독립 검토 m-5)
		if (password.contains("\n") || password.contains("\r")) {
			throw new Failed("DB 비밀번호에 줄바꿈이 있어 pg_dump 비밀번호 파일에 쓸 수 없습니다. DB 비밀번호를 바꾸세요");
		}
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
				"--exclude-table-data=spring_session_attributes", "--exclude-table-data=app_login_codes")
			.redirectOutput(dump.toFile())
			.redirectError(err.toFile());
		libpq(pb.environment(), env, pass);
		Process p;
		try {
			p = pb.start();
		}
		catch (IOException e) {
			throw new Failed("pg_dump 를 실행하지 못했습니다. 서버에 DB 와 같은 판 이상의 PostgreSQL 클라이언트를 설치하거나 "
					+ "설정 ondolithj.backup.pg-dump 를 고치세요", "경로 " + pgDump + ": " + e.getMessage());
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
			throw failure(p.exitValue(), err);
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

	/** 요약은 원인 종류만(판·접속·그 밖), stderr 끝 몇 줄은 상세(로그)로. */
	private Failed failure(int code, Path err) throws IOException {
		String text;
		try (SeekableByteChannel ch = Files.newByteChannel(err)) {
			ByteBuffer b = ByteBuffer.allocate((int) Math.min(ch.size(), TAIL_BYTES));
			ch.position(ch.size() - b.capacity());
			while (b.hasRemaining() && ch.read(b) >= 0) {
				// 끝까지 읽는다
			}
			text = new String(b.array(), 0, b.position(), StandardCharsets.UTF_8);
		}
		List<String> lines = text.strip().lines().toList();
		String tail = String.join(" / ", lines.subList(Math.max(0, lines.size() - TAIL_LINES), lines.size()));
		String summary;
		if (text.contains("server version mismatch")) {
			summary = "pg_dump 판이 DB 서버보다 낮습니다. DB 와 같은 판 이상의 PostgreSQL 클라이언트를 설치하세요";
		}
		else if (text.contains("connection to server") || text.contains("could not connect")) {
			summary = "pg_dump 가 DB 에 접속하지 못했습니다. 설정 파일의 db.url·db.user·db.password 와 DB 의 접속 허용(pg_hba.conf)을 확인하세요";
		}
		else {
			summary = "pg_dump 가 실패했습니다(종료 " + code + ")";
		}
		return new Failed(summary + ". 자세한 내용은 서버 로그를 보세요", "종료 " + code + ": " + tail);
	}

	/** 로그에 남기기 전에 비밀번호를 가린다. */
	private String mask(String text) {
		return password.isEmpty() ? text : text.replace(password, "***");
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
