package dev.ondolithj.admin;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.shared.Photo;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.RequestSizeLimit;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import javax.imageio.ImageIO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * A-310 사진 올리기(1-C3 스펙 2·3·5절). 본문은 권한·형식·디스크·처리 자리 검사 뒤 이 처리기에서만 읽는다(2.3). 원본은 메모리에만 두고
 * 디스크에는 다시 인코딩한 결과만 쓴다. 재인증 대상이 아니다(D15:545 일상 편집). 작업 로그를 남기지 않는다(스펙 12절).
 * <p>
 * ponytail: 클라이언트가 중간에 끊으면 ClientAbortException 이 ApiErrors 의 500 로그 한 줄로 남는다(응답은 어차피 닿지 않는다) —
 * 잡음이 문제가 되면 그 예외만 조용히 넘긴다.
 * <p>
 * ponytail: 본문을 천천히 보내는 편집자가 처리 자리를 쥔다(다른 올리기는 대기 뒤 503, 앱은 산다) — 문제가 되면 읽기 전체에 시한을 둔다.
 * <p>
 * ponytail: POSIX 가 아닌 파일시스템(Windows)에서는 권한 속성이 UnsupportedOperationException 으로 500 이다 — 배포 대상은 Linux.
 */
@RestController
class MediaUploadController {

	private static final Logger log = LoggerFactory.getLogger(MediaUploadController.class);

	private static final String PROBLEM = "application/problem+json";

	private static final String UNREADABLE = "사진을 읽을 수 없습니다";

	private static final FileAttribute<Set<PosixFilePermission>> DIR = PosixFilePermissions
		.asFileAttribute(PosixFilePermissions.fromString("rwx------"));

	private static final FileAttribute<Set<PosixFilePermission>> FILE = PosixFilePermissions
		.asFileAttribute(PosixFilePermissions.fromString("rw-------"));

	/** 지금 더 잡을 수 있는 힙(최대 힙 − 쓰는 중). Photo 가 모자라면 gc 뒤 한 번 더 부른다. */
	private static final LongSupplier AVAILABLE = () -> {
		Runtime r = Runtime.getRuntime();
		return r.maxMemory() - (r.totalMemory() - r.freeMemory());
	};

	record MediaCreated(UUID id, String url) {
	}

	private final JdbcClient jdbc;

	private final Path uploadDir;

	private final long minFree;

	private final Duration wait;

	/** 처리는 한 번에 하나(스펙 4.3). 공정 — 먼저 온 요청이 먼저 얻는다. */
	private final Semaphore slot = new Semaphore(1, true);

	MediaUploadController(JdbcClient jdbc, @Value("${ondolithj.upload-dir}") Path uploadDir,
			@Value("${ondolithj.media.min-free:1073741824}") long minFree,
			@Value("${ondolithj.media.wait:10s}") Duration wait) {
		this.jdbc = jdbc;
		this.uploadDir = uploadDir;
		this.minFree = minFree;
		this.wait = wait;
		// 원본(EXIF)이 ImageIO 캐시로 임시 폴더에 써지지 않게(스펙 4.1). 실행 jar 안의 TwelveMonkeys 를 찾게 한다(4.2)
		ImageIO.setUseCache(false);
		ImageIO.scanForPlugins();
		log.info("JPEG 리더: {}", Photo.jpegReaderName());
	}

	@AdminPermission(Permission.PAGE_UPDATE)
	@PostMapping("/api/admin/pages/media")
	@io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, description = "파일 바이트 그대로. 이름·크기·화질은 받지 않는다", content = {
			@Content(mediaType = "image/jpeg", schema = @Schema(type = "string", format = "binary")),
			@Content(mediaType = "image/png", schema = @Schema(type = "string", format = "binary")) })
	@ApiResponse(responseCode = "201", description = "긴 변 1920 이하로 다시 인코딩해 저장함. url 은 본문 img 의 src")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "page.update 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "413", description = "본문이 10 MiB 를 넘음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "415", description = "Content-Type 이 정확히 image/jpeg·image/png 가 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "형식이 선언과 다름·화소가 너무 많음·메모리가 모자람·읽을 수 없음(detail 만, 칸 오류 없음)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "503", description = "처리 중인 사진이 있음·서버 저장 공간이 모자람", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<MediaCreated> upload(
			// 문서에 머리 매개변수로 내지 않는다 — 형식은 requestBody 의 두 미디어 형이 말한다(OpenAPI 3 은 이 이름의 머리 매개변수를 무시한다)
			@Parameter(hidden = true) @RequestHeader(value = "Content-Type", required = false) String type,
			@Parameter(hidden = true) InputStream body, @AuthenticationPrincipal Actor actor)
			throws IOException, InterruptedException {
		// consumes 를 쓰지 않는다 — 그러면 핸들러 고르기에서 415 가 나 권한 검사보다 앞이 된다(스펙 2.3)
		if (!"image/jpeg".equals(type) && !"image/png".equals(type)) {
			throw new Refused(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "jpg·png 사진만 올릴 수 있습니다");
		}
		LocalDate today = LocalDate.now(ZoneOffset.UTC);
		String month = String.format("media/%04d/%02d", today.getYear(), today.getMonthValue());
		// 없던 단계(uploads 루트 포함)는 0700 으로 생긴다. 이미 있는 폴더의 권한은 바꾸지 않는다(스펙 5.2)
		Path dir = Files.createDirectories(uploadDir.resolve(month), DIR);
		if (Files.getFileStore(dir).getUsableSpace() < minFree) {
			throw new Refused(HttpStatus.SERVICE_UNAVAILABLE, "서버 저장 공간이 모자랍니다. 관리자에게 알리세요");
		}
		// 본문을 읽기 전에 자리를 잡는다 — 자리를 못 얻은 요청은 본문을 메모리에 올리지 않는다
		if (!slot.tryAcquire(wait.toNanos(), TimeUnit.NANOSECONDS)) {
			throw new Refused(HttpStatus.SERVICE_UNAVAILABLE, "잠시 뒤 다시 시도하세요");
		}
		Path tmp = null;
		try {
			byte[] bytes;
			try {
				bytes = body.readAllBytes();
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
			Photo.Ok ok = switch (Photo.process(bytes, type, AVAILABLE, tmp)) {
				case Photo.Ok o -> o;
				case Photo.Bad b -> throw refused(b);
			};
			UUID id = UUID.randomUUID();
			String stored = month + "/" + id;
			Path file = uploadDir.resolve(stored);
			Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE);
			try {
				jdbc.sql("INSERT INTO media (id, uploader_id, stored_path, mime_type, width, height, byte_size) VALUES (?, ?, ?, ?, ?, ?, ?)")
					.params(id, actor.id(), stored, ok.mime(), ok.width(), ok.height(), ok.bytes())
					.update();
			}
			catch (RuntimeException e) {
				// 고아 파일이 고아 행보다 낫다(결정 4.5) — 지우기도 실패하면 파일만 남는다
				try {
					Files.deleteIfExists(file);
				}
				catch (IOException d) {
					e.addSuppressed(d);
				}
				throw e;
			}
			return ResponseEntity.status(HttpStatus.CREATED).body(new MediaCreated(id, "/api/media/" + id));
		}
		finally {
			// 지우기가 던져도 자리는 돌려준다 — 자리가 하나라 새면 재시작까지 모든 올리기가 503 이다
			try {
				if (tmp != null) {
					Files.deleteIfExists(tmp);
				}
			}
			finally {
				slot.release();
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
