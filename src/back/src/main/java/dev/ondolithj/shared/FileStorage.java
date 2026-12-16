package dev.ondolithj.shared;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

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

	private final LocalStorage local;

	private final JdbcClient jdbc;

	private final Seal seal;

	private final Duration removeBudget;

	private S3Storage.Config config;

	private S3Storage bucket;

	FileStorage(@Value("${ondolithj.upload-dir}") Path root, JdbcClient jdbc, Seal seal,
			@Value("${ondolithj.storage.remove-budget:30s}") Duration removeBudget) {
		this.local = new LocalStorage(root);
		this.jdbc = jdbc;
		this.seal = seal;
		this.removeBudget = removeBudget;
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
			if (bucket != null) {
				bucket.close();
			}
			bucket = new S3Storage(c);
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
