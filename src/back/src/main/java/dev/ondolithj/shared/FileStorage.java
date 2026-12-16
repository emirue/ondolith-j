package dev.ondolithj.shared;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.ApiCallTimeoutException;

/**
 * 업로드 저장소(6-F2, A-210·FR-717): 업로드 폴더와, 설정이 있으면 버킷 하나. 설정은 요청마다 읽는다 — A-210 이 바꾸면 다음 요청부터다.
 * <ul>
 * <li>두기는 저장 위치 하나다. S3 면 로컬에 남기지 않고, 버킷이 실패하면 올리기가 실패한다(조용히 로컬로 쓰지 않는다).</li>
 * <li>읽기는 로컬 먼저, 없으면 버킷 — 버킷의 거부·불통이 로컬 파일을 깨뜨리지 않고, 자격증명이 있는 동안은 로컬로 되돌려도 버킷 파일이 보인다.</li>
 * <li>지우기는 양쪽이다. 행에 위치 표지가 없다 — 키(stored_path)만으로 찾는다.</li>
 * <li>열리지 않는 시크릿(설정 파일의 봉인 키가 바뀜)은 저장 위치로 가른다: 로컬이면 버킷이 없는 것처럼 계속하고, S3 면 오류다.</li>
 * </ul>
 * 버킷 클라이언트는 설정이 같은 동안 하나를 쓴다(요청마다 만들면 연결을 다시 맺는다).
 * ponytail: 설정이 바뀌면 옛 클라이언트를 바로 닫아, 그 클라이언트로 흐르던 내려받기·올리기가 끊긴다. 관리자가 저장소를 바꾸는 순간뿐이라 받아들인다 — 잦아지면
 * 쓰는 수를 세어 마지막이 닫는다.
 */
@Component
public final class FileStorage implements Storage, DisposableBean {

	private static final Logger log = LoggerFactory.getLogger(FileStorage.class);

	public static final String BACKEND = "storage.backend";

	public static final String ENDPOINT = "storage.s3.endpoint";

	public static final String REGION = "storage.s3.region";

	public static final String BUCKET = "storage.s3.bucket";

	public static final String ACCESS_KEY = "storage.s3.access_key";

	public static final String SECRET_KEY = "storage.s3.secret_key";

	public static final String PATH_STYLE = "storage.s3.path_style";

	private static final String UNUSABLE = "저장 위치가 S3 인데 버킷 설정을 쓸 수 없습니다(빈 칸·열리지 않는 시크릿 키) — A-210 에서 다시 저장하세요";

	/**
	 * 앱이 쓰는 저장 키 꼴 — stored_path CHECK(V6·V18·V21)와 사진의 -thumb. 옮기기는 이 꼴의 파일만 보내고, 읽기는 이 꼴이 아니면 열지 않는다(겹 방어 — 버킷에는
	 * 자동 백업·연결 확인 객체도 있다).
	 */
	static final Pattern KEY = Pattern
		.compile("(?:media|products)/[0-9]{4}/[0-9]{2}/[0-9a-f-]{36}(?:-thumb)?|attachments/[0-9]{4}/[0-9]{2}/[0-9a-f-]{36}");

	/** 옮기기가 한꺼번에 보내는 수(원문 migrateWorkers). 더 늘리면 작은 서버의 업로드 대역과 파일 핸들을 다툰다. */
	private static final int WORKERS = 4;

	/** 옮기기 한 번의 결과. unreadable 은 읽지 못한 폴더 수 — 그 안의 파일은 세지 않았다. */
	public record Migrated(int moved, int failed, int left, int unreadable) {
	}

	private final Path root;

	private final LocalStorage local;

	private final JdbcClient jdbc;

	private final Seal seal;

	private final Duration removeBudget;

	private final Duration migrateBudget;

	private final Duration migrateGrace;

	private final AtomicBoolean migrating = new AtomicBoolean();

	private S3Storage.Config config;

	private S3Storage bucket;

	FileStorage(@Value("${ondolithj.upload-dir}") Path root, JdbcClient jdbc, Seal seal,
			@Value("${ondolithj.storage.remove-budget:30s}") Duration removeBudget,
			@Value("${ondolithj.storage.migrate-budget:40s}") Duration migrateBudget,
			@Value("${ondolithj.storage.migrate-grace:15s}") Duration migrateGrace) {
		this.root = root;
		this.local = new LocalStorage(root);
		this.jdbc = jdbc;
		this.seal = seal;
		this.removeBudget = removeBudget;
		this.migrateBudget = migrateBudget;
		this.migrateGrace = migrateGrace;
	}

	/** storage.* 행(없는 키는 지도에 없다). A-210 조회·저장도 이것으로 읽는다. */
	public Map<String, String> read() {
		Map<String, String> v = new HashMap<>();
		jdbc.sql("SELECT key, value FROM settings WHERE key LIKE 'storage.%'").query(rs -> {
			v.put(rs.getString(1), rs.getString(2));
		});
		return v;
	}

	@Override
	public void put(String key, Path file) throws IOException {
		Map<String, String> v = read();
		if (!s3(v)) {
			local.put(key, file);
			return;
		}
		bucket(v).orElseThrow(() -> new IOException(UNUSABLE)).put(key, file);
	}

	@Override
	public Optional<Resource> get(String key) {
		if (!KEY.matcher(key).matches()) {
			return Optional.empty();
		}
		Optional<Resource> file = local.get(key);
		if (file.isPresent()) {
			return file;
		}
		Map<String, String> v = read();
		if (s3(v)) {
			return bucket(v).orElseThrow(() -> new UncheckedIOException(new IOException(UNUSABLE))).get(key);
		}
		// 저장 위치가 로컬이면 버킷은 옛 파일을 찾는 덤이다. A-210 은 로컬 저장에 연결 확인을 하지 않으므로 닿지 않는 주소·거부는 「없음」이다
		try {
			return bucket(v).flatMap(s -> s.get(key));
		}
		catch (RuntimeException e) {
			log.warn("저장 위치가 로컬이라 버킷을 읽지 못한 파일은 없는 것으로 봅니다: {} ({})", key, S3Storage.causes(e));
			return Optional.empty();
		}
	}

	/** 양쪽을 다 해 본 뒤 실패를 던진다(둘 다 실패면 둘째를 덧붙인다). */
	@Override
	public void delete(String key) throws IOException {
		delete(key, S3Storage.CALL);
	}

	/**
	 * 행을 지운 뒤의 실물 지우기 묶음(원문 RemoveAll). 앞에서 실패해도 끝까지 해 보고, 묶음 전체에 시한이 하나다(ondolithj.storage.remove-budget, 30초) —
	 * 버킷 호출은 남은 시간만 기다리고, 시한을 넘기면 남은 키는 손대지 않는다. 지우지 못한 키와 그 까닭을 돌려준다. 행은 이미 갔으므로 부르는 쪽은 WARN 만 남긴다.
	 */
	public Map<String, Exception> deleteAll(List<String> keys) {
		long end = System.nanoTime() + removeBudget.toNanos();
		Map<String, Exception> left = new LinkedHashMap<>();
		for (String key : keys) {
			long rest = end - System.nanoTime();
			if (rest <= 0) {
				left.put(key, new TimeoutException("지우기 시한을 넘겨 손대지 않았습니다"));
				continue;
			}
			try {
				delete(key, Duration.ofNanos(rest));
			}
			catch (IOException | RuntimeException e) {
				// 버킷 클라이언트는 SdkException 밖의 것도 던진다(설정이 바뀌는 순간 닫힌 클라이언트)
				left.put(key, e);
			}
		}
		return left;
	}

	/**
	 * 옮기기(A-210 「옮기기」, 원문 Files.Migrate). 서버가 업로드 폴더를 걷는다 — 요청의 경로를 받지 않는다. 앱 키 꼴({@link #KEY})의 정규 파일(링크 아님, 열 때도
	 * 링크를 따라가지 않는다)만 버킷에 넷씩 올리고, 올라간 뒤에만 로컬을 지운다 — 실패한 파일은 로컬에 남아 그대로 보인다.
	 * 새 파일은 migrate-budget(40초)까지만 시작하고, 보내는 중인 것은 migrate-grace(15초)를 더 기다린다 — 합이 CloudFront 응답 시한(60초) 안이다.
	 * 시한이 끊은 파일은 실패가 아니라 남은 것이다(다시 누르면 보낸다).
	 * 한 번에 하나다(이미 도는 중이면 빈 값). 올린 뒤 로컬이 이미 없으면 그 사이 글이 지워진 것이다(지우기는 로컬 다음 버킷 차례) — 올린 사본을 지워 되살리지 않는다.
	 * 이 판정은 옮기기가 하나일 때만 맞다: 둘이면 남이 옮기고 지운 로컬을 「지워졌다」로 읽어 버킷 원본을 지운다.
	 * 저장 위치가 S3 가 아니거나 버킷 설정을 쓸 수 없거나 업로드 폴더를 열지 못하면 IOException 이다.
	 * ponytail: 프로세스 하나 기준이다(Backups 와 같다). 원문의 「1분 안에 쓰인 파일은 미룬다」는 없다 — 최종 이름은 다 쓴 임시 파일의 원자 이동으로만 생긴다.
	 */
	public Optional<Migrated> migrate() throws IOException {
		if (!migrating.compareAndSet(false, true)) {
			return Optional.empty();
		}
		try {
			return Optional.of(migrateOnce());
		}
		finally {
			migrating.set(false);
		}
	}

	private Migrated migrateOnce() throws IOException {
		long until = System.nanoTime() + migrateBudget.toNanos();
		long end = until + migrateGrace.toNanos();
		Map<String, String> v = read();
		if (!s3(v)) {
			throw new IOException("저장 위치가 S3 가 아닙니다");
		}
		S3Storage b = bucket(v).orElseThrow(() -> new IOException(UNUSABLE));
		// 업로드 폴더는 첫 올리기가 만든다 — 아직 없으면 옮길 것이 없다(읽지 못한 것과 다르다)
		if (Files.notExists(root)) {
			return new Migrated(0, 0, 0, 0);
		}
		// 실제 경로에서 걷는다 — 업로드 폴더 자체가 링크면 링크를 따라가지 않는 걷기가 그것을 파일 하나로 본다
		Path top = root.toRealPath();
		List<String> keys = new ArrayList<>();
		AtomicInteger unreadable = new AtomicInteger();
		Files.walkFileTree(top, new SimpleFileVisitor<>() {

			@Override
			public FileVisitResult visitFile(Path f, BasicFileAttributes a) {
				String key = top.relativize(f).toString();
				if (a.isRegularFile() && KEY.matcher(key).matches()) {
					keys.add(key);
				}
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFileFailed(Path f, IOException e) throws IOException {
				if (f.equals(top)) {
					throw e;
				}
				// 걷는 사이 지워진 것은 건너뛴다. 읽지 못한 폴더는 세고 나머지를 계속 옮긴다
				if (!(e instanceof NoSuchFileException)) {
					unreadable.incrementAndGet();
					log.warn("업로드 폴더를 읽지 못해 그 안을 옮기지 않았습니다: {} ({})", top.relativize(f), e.getClass().getSimpleName());
				}
				return FileVisitResult.CONTINUE;
			}
		});
		AtomicInteger moved = new AtomicInteger();
		AtomicInteger failed = new AtomicInteger();
		AtomicInteger left = new AtomicInteger();
		// close 가 보내는 중인 것까지 기다린다 — 끝나기 전에 잠금을 풀지 않는다
		try (ExecutorService pool = Executors.newFixedThreadPool(WORKERS)) {
			for (String key : keys) {
				pool.execute(() -> {
					if (System.nanoTime() - until >= 0) {
						left.incrementAndGet();
						return;
					}
					Path file = top.resolve(key);
					try (FileChannel ch = FileChannel.open(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
						b.put(key, Channels.newInputStream(ch), ch.size(), Duration.ofNanos(Math.max(1, end - System.nanoTime())));
					}
					catch (NoSuchFileException e) {
						return;
					}
					catch (IOException | RuntimeException e) {
						if (e.getCause() instanceof ApiCallTimeoutException) {
							left.incrementAndGet();
						}
						else {
							failed.incrementAndGet();
							log.warn("버킷으로 옮기지 못했습니다: {} ({})", key, S3Storage.causes(e));
						}
						return;
					}
					try {
						if (Files.deleteIfExists(file)) {
							moved.incrementAndGet();
							return;
						}
					}
					catch (IOException e) {
						// 버킷에도 있고 로컬에도 남았다 — 읽기는 로컬을 먼저 보므로 그대로 보이고, 다음 번에 다시 보낸다
						failed.incrementAndGet();
						log.warn("버킷에 올린 뒤 로컬 파일을 지우지 못했습니다: {} ({})", key, e.getClass().getSimpleName());
						return;
					}
					try {
						b.delete(key, Duration.ofNanos(Math.max(1, end - System.nanoTime())));
					}
					catch (IOException | RuntimeException e) {
						log.warn("옮기는 사이 지워진 파일을 버킷에서 지우지 못했습니다: {} ({})", key, S3Storage.causes(e));
					}
				});
			}
		}
		return new Migrated(moved.get(), failed.get(), left.get(), unreadable.get());
	}

	/**
	 * 자동 백업 묶음을 버킷의 backups/ 아래에 둔다(6-F4, 원문 FR-722). 저장 위치가 로컬이면 빈 값 — 서버에 남긴다. 키는 backups/ + 묶음 파일 이름이라 앱 키 꼴이
	 * 아니다 — 서빙({@link #get})으로 나올 길이 없다. 앱은 이 객체를 지우지 않는다(버킷 수명 주기 규칙이 지운다).
	 * 시한은 백업 만들기와 같은 60분이다.
	 * ponytail: 한 번의 PutObject 라 5 GiB 까지다(멀티파트 없음) — 넘으면 실패로 서버에 남는다. 넘는 설치가 나오면 멀티파트로 올린다.
	 */
	public Optional<String> putBackup(Path zip) throws IOException {
		Map<String, String> v = read();
		if (!s3(v)) {
			return Optional.empty();
		}
		S3Storage b = bucket(v).orElseThrow(() -> new IOException(UNUSABLE));
		try (FileChannel ch = FileChannel.open(zip, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
			if (ch.size() > 5L << 30) {
				throw new IOException("한 번에 올릴 수 있는 5 GiB 를 넘습니다(" + ch.size() + " 바이트)");
			}
			String key = "backups/" + zip.getFileName();
			b.put(key, Channels.newInputStream(ch), ch.size(), Duration.ofMinutes(60));
			return Optional.of(key);
		}
	}

	private void delete(String key, Duration timeout) throws IOException {
		IOException failed = null;
		try {
			local.delete(key);
		}
		catch (IOException e) {
			failed = e;
		}
		Map<String, String> v = read();
		Optional<S3Storage> b = bucket(v);
		try {
			if (b.isPresent()) {
				b.get().delete(key, timeout);
			}
			else if (s3(v)) {
				throw new IOException(UNUSABLE);
			}
		}
		catch (IOException e) {
			if (failed == null) {
				failed = e;
			}
			else {
				failed.addSuppressed(e);
			}
		}
		if (failed != null) {
			throw failed;
		}
	}

	private static boolean s3(Map<String, String> v) {
		return "s3".equals(v.get(BACKEND));
	}

	/** 칸이 다 있고 시크릿이 열리면 그 설정의 클라이언트. */
	private Optional<S3Storage> bucket(Map<String, String> v) {
		String secret = Optional.ofNullable(v.get(SECRET_KEY)).flatMap(s -> seal.open(SECRET_KEY, s)).orElse("");
		S3Storage.Config c = new S3Storage.Config(v.getOrDefault(ENDPOINT, ""), v.getOrDefault(REGION, ""),
				v.getOrDefault(BUCKET, ""), v.getOrDefault(ACCESS_KEY, ""), secret, v.containsKey(PATH_STYLE));
		return c.complete() ? Optional.of(client(c)) : Optional.empty();
	}

	private synchronized S3Storage client(S3Storage.Config c) {
		if (!c.equals(config)) {
			// 새것을 먼저 만든다 — 만들지 못하면(깨진 엔드포인트 행) 쓰던 것을 닫지 않고 그대로 둔다
			S3Storage next = new S3Storage(c);
			if (bucket != null) {
				bucket.close();
			}
			bucket = next;
			config = c;
		}
		return bucket;
	}

	@Override
	public synchronized void destroy() {
		if (bucket != null) {
			bucket.close();
		}
	}
}
