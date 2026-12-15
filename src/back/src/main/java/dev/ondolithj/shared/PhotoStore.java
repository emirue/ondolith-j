package dev.ondolithj.shared;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import javax.imageio.ImageIO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 사진 처리 자리(Phase 2 스펙 6.5, 1-C3 스펙 2·3·4·5절). A-310·P-214·상품 사진 처리기가 권한·관문·한도를 본 뒤 부른다 — 자리가 하나라 두 장이
 * 동시에 펼쳐지지 않는다(512MB 전제). 파일 만들기는 여기, 행 넣기는 부르는 쪽의 콜백이다(3-A2 스펙 A2-6) — 서빙 규칙이 표마다 다르다. 본문은 형식·디스크·자리 검사 뒤 여기서만 읽는다(1-C3 2.3). 원본은 메모리에만 두고 디스크에는 다시
 * 인코딩한 결과만 쓴다. 작업 로그를 남기지 않는다(1-C3 12절, Phase 2 스펙 1.8).
 * <p>
 * ponytail: 클라이언트가 중간에 끊으면 ClientAbortException 이 ApiErrors 의 500 로그 한 줄로 남는다(응답은 어차피 닿지 않는다) —
 * 잡음이 문제가 되면 그 예외만 조용히 넘긴다.
 * <p>
 * 본문 읽기에는 전체 시한(ondolithj.media.read-limit, 기본 60초)이 있다 — 2-E1 부터 아무 회원이 자리에 닿으므로 느린 요청 하나가 모든 올리기를
 * 503 으로 만들지 않게(2-E1 계획 해석 8). 읽을 때마다 보고 넘으면 408 이다. 대가: 60초 안에 10 MiB 를 못 보내는 느린 망의 큰 사진은 408.
 * <p>
 * ponytail: 판정은 읽기가 돌아온 뒤라 상한은 「시한 + 소켓 읽기 대기 한 번」이다. 아무것도 보내지 않는 연결은 커넥터 connectionTimeout(20초,
 * BoardMediaApiTest 가 고정 — 4-B 스펙 PB-1 이 본문 읽기 대기에도 걸린다고 바이트코드로 봤다)까지 자리를 쥘 수 있다. 문제가 되면 감시 스레드로 끊는다.
 * <p>
 * ponytail: POSIX 가 아닌 파일시스템(Windows)에서는 권한 속성이 UnsupportedOperationException 으로 500 이다 — 배포 대상은 Linux.
 */
@Component
public final class PhotoStore {

	private static final Logger log = LoggerFactory.getLogger(PhotoStore.class);

	private static final String UNREADABLE = "사진을 읽을 수 없습니다";

	/** 서빙 404 의 고정 문구(/api/media·상품 사진이 함께 쓴다). */
	public static final String GONE = "사진을 찾을 수 없습니다";

	private static final FileAttribute<Set<PosixFilePermission>> DIR = PosixFilePermissions
		.asFileAttribute(PosixFilePermissions.fromString("rwx------"));

	private static final FileAttribute<Set<PosixFilePermission>> FILE = PosixFilePermissions
		.asFileAttribute(PosixFilePermissions.fromString("rw-------"));

	/** 지금 더 잡을 수 있는 힙(최대 힙 − 쓰는 중). Photo 가 모자라면 gc 뒤 한 번 더 부른다. */
	private static final LongSupplier AVAILABLE = () -> {
		Runtime r = Runtime.getRuntime();
		return r.maxMemory() - (r.totalMemory() - r.freeMemory());
	};

	/** 201 몸. url 은 본문 img 의 src 다. */
	public record MediaCreated(UUID id, String url) {
	}

	/** 처리를 마치고 자리에 옮긴 사진. storedPath 는 업로드 폴더 기준이고 썸네일은 그 옆 -thumb(형식은 본 사진과 같다). */
	public record Stored(UUID id, String storedPath, String mime, int width, int height, long bytes) {
	}

	private final JdbcClient jdbc;

	private final Path uploadDir;

	private final long minFree;

	private final Duration wait;

	private final Duration readLimit;

	/** 처리는 한 번에 하나(1-C3 스펙 4.3). 공정 — 먼저 온 요청이 먼저 얻는다. A-310 과 P-214 가 함께 쓴다. */
	private final Semaphore slot = new Semaphore(1, true);

	PhotoStore(JdbcClient jdbc, @Value("${ondolithj.upload-dir}") Path uploadDir,
			@Value("${ondolithj.media.min-free:1073741824}") long minFree,
			@Value("${ondolithj.media.wait:10s}") Duration wait,
			@Value("${ondolithj.media.read-limit:60s}") Duration readLimit) {
		this.jdbc = jdbc;
		// 서빙의 「폴더 밖이면 404」가 정규화한 폴더로 본다. 저장 쪽 경로도 같은 폴더다(3-A2 A2-6 ③)
		this.uploadDir = uploadDir.normalize();
		this.minFree = minFree;
		this.wait = wait;
		this.readLimit = readLimit;
		// 원본(EXIF)이 ImageIO 캐시로 임시 폴더에 써지지 않게(1-C3 스펙 4.1). 실행 jar 안의 TwelveMonkeys 를 찾게 한다(4.2)
		ImageIO.setUseCache(false);
		ImageIO.scanForPlugins();
		log.info("JPEG 리더: {}", Photo.jpegReaderName());
	}

	/** A-310·P-214: media 행을 넣고 /api/media 주소를 돌려준다. */
	public MediaCreated store(String type, InputStream body, UUID uploaderId) throws IOException, InterruptedException {
		Stored s = store(type, body, "media", ok -> jdbc
			.sql("INSERT INTO media (id, uploader_id, stored_path, mime_type, width, height, byte_size, thumb_mime) "
					+ "VALUES (?, ?, ?, ?, ?, ?, ?, ?)")
			.params(ok.id(), uploaderId, ok.storedPath(), ok.mime(), ok.width(), ok.height(), ok.bytes(), ok.mime())
			.update());
		return new MediaCreated(s.id(), "/api/media/" + s.id());
	}

	/**
	 * 1-C3 차례 그대로: 415(Content-Type 이 정확히 image/jpeg·image/png 아님) → 디스크 503 → 자리 503 → 본문 읽기(413·408) → Photo
	 * 422 → 저장. 거절은 {@link Refused} 다. 폴더는 root/YYYY/MM 이다. 행은 insert 가 자리를 쥔 채 넣고, 그것이 던지면 파일 둘을 지우고 그대로
	 * 던진다.
	 */
	public Stored store(String type, InputStream body, String root, Consumer<Stored> insert)
			throws IOException, InterruptedException {
		if (!"image/jpeg".equals(type) && !"image/png".equals(type)) {
			throw new Refused(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "jpg·png 사진만 올릴 수 있습니다");
		}
		LocalDate today = LocalDate.now(ZoneOffset.UTC);
		String month = String.format("%s/%04d/%02d", root, today.getYear(), today.getMonthValue());
		// 없던 단계(uploads 루트 포함)는 0700 으로 생긴다. 이미 있는 폴더의 권한은 바꾸지 않는다(스펙 5.2)
		Path dir = Files.createDirectories(uploadDir.resolve(month), DIR);
		if (Files.getFileStore(dir).getUsableSpace() < minFree) {
			throw new Refused(HttpStatus.SERVICE_UNAVAILABLE, "서버 저장 공간이 모자랍니다. 관리자에게 알리세요");
		}
		// 본문을 읽기 전에 자리를 잡는다 — 자리를 못 얻은 요청은 본문을 메모리에 올리지 않는다
		if (!slot.tryAcquire(wait.toNanos(), TimeUnit.NANOSECONDS)) {
			throw new Refused(HttpStatus.SERVICE_UNAVAILABLE, "잠시 뒤 다시 시도하세요");
		}
		Path tmp = null, thumbTmp = null;
		try {
			byte[] bytes;
			long deadline = System.nanoTime() + readLimit.toNanos();
			try {
				bytes = new FilterInputStream(body) {

					@Override
					public int read() throws IOException {
						return inTime(super.read());
					}

					@Override
					public int read(byte[] b, int off, int len) throws IOException {
						return inTime(super.read(b, off, len));
					}

					private int inTime(int n) {
						if (System.nanoTime() - deadline > 0) {
							throw new Refused(HttpStatus.REQUEST_TIMEOUT, "사진을 받는 데 시간이 너무 걸립니다. 다시 시도하세요");
						}
						return n;
					}
				}.readAllBytes();
			}
			catch (RequestSizeLimit.TooLarge e) {
				// MVC 안이라 그대로 두면 ApiErrors 의 500 이다(스펙 2.2)
				throw new Refused(HttpStatus.CONTENT_TOO_LARGE, "사진이 너무 큽니다 (한 장에 10MB 까지)");
			}
			if (bytes.length == 0) {
				throw new Refused(HttpStatus.UNPROCESSABLE_CONTENT, UNREADABLE);
			}
			// 같은 폴더라 원자적으로 옮길 수 있다. 거부(Bad)면 쓰다 만 바이트째 finally 가 지운다
			tmp = Files.createTempFile(dir, ".up-", ".tmp", FILE);
			thumbTmp = Files.createTempFile(dir, ".up-", ".tmp", FILE);
			Photo.Ok ok = switch (Photo.process(bytes, type, AVAILABLE, tmp, thumbTmp)) {
				case Photo.Ok o -> o;
				case Photo.Bad b -> throw refused(b);
			};
			UUID id = UUID.randomUUID();
			String stored = month + "/" + id;
			// 썸네일은 stored_path 옆 -thumb(원문 30), 형식은 본문용과 같다
			Path file = uploadDir.resolve(stored), thumb = uploadDir.resolve(stored + "-thumb");
			Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE);
			Stored result = new Stored(id, stored, ok.mime(), ok.width(), ok.height(), ok.bytes());
			try {
				Files.move(thumbTmp, thumb, StandardCopyOption.ATOMIC_MOVE);
				insert.accept(result);
			}
			catch (IOException | RuntimeException e) {
				// 고아 파일이 고아 행보다 낫다(결정 4.5) — 지우기도 실패하면 파일만 남는다
				for (Path p : new Path[] { file, thumb }) {
					try {
						Files.deleteIfExists(p);
					}
					catch (IOException d) {
						e.addSuppressed(d);
					}
				}
				throw e;
			}
			return result;
		}
		finally {
			// 지우기가 던져도 자리는 돌려준다 — 자리가 하나라 새면 재시작까지 모든 올리기가 503 이다
			try {
				for (Path p : new Path[] { tmp, thumbTmp }) {
					if (p != null) {
						Files.deleteIfExists(p);
					}
				}
			}
			finally {
				slot.release();
			}
		}
	}

	/**
	 * 사진 한 장을 흘려 보낸다(메모리에 올리지 않는다). 파일 경로는 행의 stored_path 로만 만든다. Cache-Control 은 체인 기본(no-store) 그대로다
	 * (Q22). /api/media 와 상품 사진이 같은 헤더를 쓴다.
	 */
	public ResponseEntity<Resource> serve(UUID id, String storedPath, String mimeType) {
		// CHECK 와 겹 둘 — 열 값이 어떻게든 바뀌어도 업로드 폴더 밖은 열지 않는다
		Path file = uploadDir.resolve(storedPath).normalize();
		if (!file.startsWith(uploadDir)) {
			throw new Refused(HttpStatus.NOT_FOUND, GONE);
		}
		if (!Files.isRegularFile(file)) {
			log.warn("사진 파일 없음: id={}", id);
			throw new Refused(HttpStatus.NOT_FOUND, GONE);
		}
		return ResponseEntity.ok()
			.contentType(MediaType.parseMediaType(mimeType))
			.header("Content-Disposition", ContentDisposition.inline().build().toString())
			.header("Cross-Origin-Resource-Policy", "same-origin")
			.body(new FileSystemResource(file));
	}

	/** 본 파일과 -thumb 을 지운다. 실패는 WARN 한 줄 — 예외 메시지에 경로가 들어 있어 예외 이름만 남긴다. 행이 먼저 사라져도 고아 파일만 남는다. */
	public void remove(List<String> storedPaths) {
		for (String stored : storedPaths) {
			for (Path p : new Path[] { uploadDir.resolve(stored), uploadDir.resolve(stored + "-thumb") }) {
				try {
					Files.deleteIfExists(p);
				}
				catch (IOException e) {
					log.warn("사진 파일을 지우지 못했습니다: {}", e.getClass().getSimpleName());
				}
			}
		}
	}

	/** 스펙 3.1 의 422 네 문구. 메모리 거부만 WARN 한 줄 — 바이트 숫자만(요청 값 없음), 측정이 거부의 크기를 읽는다(11.5). */
	private static Refused refused(Photo.Bad b) {
		if (b.reason() == Photo.Reason.MEMORY) {
			log.warn("사진 거부(메모리): need={} before={} after={} maxMemory={}", b.need(), b.before(), b.after(),
					Runtime.getRuntime().maxMemory());
		}
		return new Refused(HttpStatus.UNPROCESSABLE_CONTENT, switch (b.reason()) {
			case MISMATCH -> "사진 형식이 맞지 않습니다";
			case PIXELS -> "사진의 화소가 너무 많습니다";
			case MEMORY -> "사진이 너무 큽니다. 줄여서 올려 주세요";
			case UNREADABLE -> UNREADABLE;
		});
	}
}
