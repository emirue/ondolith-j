package dev.ondolithj.board;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.BoardAccess;
import dev.ondolithj.auth.BoardScope;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.auth.SignedIn;
import dev.ondolithj.shared.ApiErrors;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.RequestSizeLimit;
import dev.ondolithj.shared.SiteName;
import dev.ondolithj.shared.Unverified;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * 첨부 올리기·내려받기·자기 첨부 지우기(2-E2 스펙 6.3·6.5). 올리기(①~⑪)는 사진 처리 자리(PhotoStore)를 쓰지 않는다 — 본문을 힙에 싣지 않고 임시 파일로 흘려 쓴다(⑧). 시간당
 * 한도는 사진과 같은 uploadLimiter·키 upload:&lt;회원&gt;·upload-ip:&lt;IP&gt; 다(합산, P2E-16, 4-B 스펙 PB-5). 회원 자기 쓰기라 작업 로그가 없고, 파일 이름은 어떤 로그에도 남기지
 * 않는다(스펙 1.8).
 * <p>
 * 본문 읽기에는 전체 시한(ondolithj.attachments.read-limit, 기본 300초)이 있다 — 바이트를 조금씩 보내는 요청이 작업 스레드와 임시 파일을
 * 끝없이 쥐지 않게(2-E2 계획 해석 4, 사용자 확인 전). 넘으면 408 이고 시간당 한도에서 열 번으로 센다. 대가: 5분 안에 20 MiB 를 못 보내는(약
 * 0.56 Mbps 미만) 망은 408.
 * <p>
 * 본문을 읽는 첨부는 사이트 전체에서 동시에 {@link #READERS} 개까지다(4-B 스펙 PB-9) — 넘으면 본문 전에 503 이다. 한도는 요청을 시작할 때 세므로
 * 이것이 없으면 창 경계에서 (계정, IP) 짝 둘이 작업 스레드 200개를 모두 쥔다. 503 뒤 남은 본문은 Tomcat 이 읽지 않는다(max-swallow-size=0).
 * ponytail: 판정은 읽기가 돌아온 뒤라 상한은 「시한 + 소켓 읽기 대기 한 번」이다(사진과 같다).
 */
@RestController
class AttachmentsController {

	private static final Logger log = LoggerFactory.getLogger(AttachmentsController.class);

	/** 올리기 201 몸·글 보기 attachments 항목. */
	record AttachmentItem(UUID id, String name, long size) {
	}

	static final String NOT_FOUND = "첨부를 찾을 수 없습니다";

	static final String BAD_TYPE = "허용되지 않는 파일 형식입니다";

	/** 글마다 첨부 수 상한(원문 GAP-41). */
	static final int PER_POST = 10;

	/** 본문을 읽는 첨부의 사이트 전체 동시 수(4-B 스펙 PB-9). 작업 스레드(200)보다 작게. */
	static final int READERS = 8;

	private static final String PROBLEM = "application/problem+json";

	// ② 슬러그의 읽을 수 있는 게시판(bd)에 있는 공개 모드 자기 글 ∧ 그 게시판의 쓰기. 글을 bd 와 잇는 것이 주소 묶음이다(스펙 1.2)
	private static final String MINE = BoardAccess.ACTOR + BoardAccess.READABLE
			+ " %s FROM posts p JOIN bd ON bd.id = p.board_id CROSS JOIN actor a WHERE p.id = ? AND p.author_id = a.uid AND "
			+ BoardAccess.postVisible("p") + " AND " + BoardAccess.canOn(Permission.POST_WRITE, "bd.id");

	private static final String WRITABLE = MINE.formatted("SELECT bd.allow_attachments");

	// ⑪ ②를 글 행 잠금으로 다시 본다(주소 묶음 포함 — 그사이 옮기거나 지우면 0행). allow_attachments 는 다시 보지 않는다(스펙 그대로)
	private static final String LOCK = MINE.formatted("SELECT p.id") + " FOR UPDATE OF p";

	// 첨부 id 경로: 첨부 → 글 → 게시판을 잇고 그 게시판의 bd 를 만든다(댓글 id 경로와 같은 꼴). 바인드는 binds(actor, id, id)
	private static final String BY_ID = BoardAccess.ACTOR
			+ BoardAccess.readable("b.id = (SELECT p.board_id FROM attachments t JOIN posts p ON p.id = t.post_id WHERE t.id = ?)");

	// P-211: 부모 글의 공개 모드 술어를 다시 본다(원문 15 8절 1순위). 없음·못 읽음은 같은 404
	private static final String DOWNLOAD = BY_ID + " SELECT t.stored_path, t.original_name, t.mime_type FROM attachments t "
			+ "JOIN posts p ON p.id = t.post_id JOIN bd ON bd.id = p.board_id CROSS JOIN actor a WHERE t.id = ? AND "
			+ BoardAccess.postVisible("p");

	// 자기 첨부 지우기: 글이 공개 모드 ∧ 글 작성자 = 나. 문장 하나(자동 커밋)
	private static final String DELETE_OWN = BY_ID + " DELETE FROM attachments t USING posts p, bd, actor a WHERE t.id = ? "
			+ "AND p.id = t.post_id AND p.board_id = bd.id AND p.author_id = a.uid AND " + BoardAccess.postVisible("p")
			+ " RETURNING t.stored_path";

	private record Stored(String path, String name, String mime) {
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final AttachmentFiles files;

	private final RateLimiter uploads;

	private final RateLimiter uploadIps;

	private final RateLimitProperties limits;

	private final Duration readLimit;

	// 인스턴스 칸 — static 이면 한 JVM 의 컨텍스트들이 자리를 나눠 쓴다
	private final Semaphore reading = new Semaphore(READERS);

	AttachmentsController(JdbcClient jdbc, TransactionTemplate tx, AttachmentFiles files,
			@Qualifier("uploadLimiter") RateLimiter uploads, @Qualifier("uploadIpLimiter") RateLimiter uploadIps, RateLimitProperties limits,
			@Value("${ondolithj.attachments.read-limit:300s}") Duration readLimit) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.files = files;
		this.uploads = uploads;
		this.uploadIps = uploadIps;
		this.limits = limits;
		this.readLimit = readLimit;
	}

	/** ⑦ X-File-Name: 퍼센트 인코딩 UTF-8 을 풀고 SiteName 규칙(255자)과 / \ 를 본다(해석 25). 저장은 앞뒤 공백을 뗀 값이다. */
	private static String name(String raw) {
		String decoded = null;
		if (raw != null) {
			try {
				// macOS 는 이름을 NFD(자모 분해)로 준다 — 저장·응답은 NFC 로, 길이도 NFC 로 센다(2-E2 최종 검토 I-1)
				decoded = Normalizer.normalize(URLDecoder.decode(raw, StandardCharsets.UTF_8), Normalizer.Form.NFC);
			}
			catch (IllegalArgumentException e) {
				throw new FieldErrors(Map.of("name", "파일 이름을 읽을 수 없습니다"));
			}
		}
		SiteName.error(decoded, 255).ifPresent(m -> {
			throw new FieldErrors(Map.of("name", m));
		});
		if (decoded.indexOf('/') >= 0 || decoded.indexOf('\\') >= 0) {
			throw new FieldErrors(Map.of("name", "파일 이름에 / 와 \\ 를 쓸 수 없습니다"));
		}
		return SiteName.strip(decoded);
	}

	@SignedIn
	@BoardScope({ Permission.POST_READ, Permission.POST_READ_SECRET, Permission.POST_WRITE })
	@PostMapping("/api/boards/{slug}/posts/{id}/attachments")
	@io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, description = "파일 바이트 그대로. Content-Type 은 선언 MIME, 원본 이름은 X-File-Name", content = @Content(mediaType = "application/octet-stream", schema = @Schema(type = "string", format = "binary")))
	@ApiResponse(responseCode = "201", description = "첨부함. 확장자·선언 MIME·내용 판별이 모두 대조표에 맞았다", content = @Content(mediaType = "*/*", schema = @Schema(implementation = AttachmentItem.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "이메일 인증 전 계정(인증 필수 켬)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "남의 글·없는 글·숨긴 글·쓸 수 없는 게시판·다른 게시판의 슬러그·UUID 가 아닌 경로(모두 같은 몸, 본문 읽기보다 앞). 올리는 사이 글이 옮겨지거나 지워져도 같다", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "408", description = "파일을 받는 데 시간이 너무 걸림(본문 읽기 시한)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "첨부를 받지 않는 게시판(관문 뒤)·글마다 10개를 넘음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "413", description = "본문이 20 MiB 를 넘음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "errors.name(이름 규칙) 또는 detail 만(허용되지 않는 형식·빈 파일 — 어느 검사인지 말하지 않는다)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "계정·IP 의 시간당 올리기 한도(사진과 합산, 형식 검사보다 앞이라 거절된 시도도 센다). Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "503", description = "서버 저장 공간이 모자람·본문을 받는 첨부가 사이트 전체에서 8개(본문 전)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> upload(@PathVariable String slug, @PathVariable UUID id,
			// 문서에 머리 매개변수로 내지 않는다 — 형식은 requestBody 가 말한다. consumes 를 쓰지 않는다(415 가 권한 앞이 된다, 1-C3 2.3)
			@Parameter(hidden = true) @RequestHeader(value = "Content-Type", required = false) String type,
			// 필수 머리로 받으면 Spring 400 이 404 보다 앞이 된다 — 없으면 422 「필수입니다」(해석 25)
			@Parameter(description = "퍼센트 인코딩 UTF-8 원본 이름") @RequestHeader(value = "X-File-Name", required = false) String fileName,
			@Parameter(hidden = true) InputStream body, @AuthenticationPrincipal Actor actor, HttpServletRequest request)
			throws IOException {
		// 판정 순서(스펙 1.10·6.5, 해석 3): 404 → 관문 403 → 끔 409 → 한도 429 → 디스크 503 → 이름·형식 422 → 동시 수 503 → 본문 413·408 →
		// 내용 422 → 잠금 안 404·409. 본문은 형식 검사 뒤에만 읽는다
		if (BoardController.badSlug(slug)) {
			throw new Refused(HttpStatus.NOT_FOUND, PostsController.NOT_FOUND);
		}
		boolean allowed = jdbc.sql(WRITABLE).params(BoardAccess.binds(actor, slug, id)).query(Boolean.class).optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, PostsController.NOT_FOUND));
		if (Unverified.blocks(jdbc, actor.id())) {
			throw new Refused(HttpStatus.FORBIDDEN, Unverified.MESSAGE);
		}
		if (!allowed) {
			throw new Refused(HttpStatus.CONFLICT, "이 게시판에는 파일을 첨부할 수 없습니다");
		}
		String key = "upload:" + actor.id();
		RateLimiter.Decision d = uploads.hit(key, limits.uploadPerHour());
		if (!d.allowed()) {
			return ApiErrors.tooMany(d.retryAfterSeconds());
		}
		String ip = "upload-ip:" + ClientIp.key(request);
		ApiErrors.within(uploadIps.hit(ip, limits.uploadIpPerHour()));
		Path dir = files.monthDir();
		if (files.lowOnSpace(dir)) {
			throw new Refused(HttpStatus.SERVICE_UNAVAILABLE, "서버 저장 공간이 모자랍니다. 관리자에게 알리세요");
		}
		String name = name(fileName);
		// 확장자·선언은 머리만으로 된다 — 본문을 받기 전에 거절한다(해석 5, 사용자 확인 전). 내용 판별만 본문 뒤다
		AttachmentTypes.Type kind = AttachmentTypes.of(name, type)
			.orElseThrow(() -> new Refused(HttpStatus.UNPROCESSABLE_CONTENT, BAD_TYPE));
		Path tmp = files.temp(dir);
		try {
			if (!reading.tryAcquire()) {
				throw new Refused(HttpStatus.SERVICE_UNAVAILABLE, "파일을 올리는 사람이 많습니다. 잠시 뒤 다시 시도하세요");
			}
			long size = 0;
			long deadline = System.nanoTime() + readLimit.toNanos();
			try (OutputStream out = Files.newOutputStream(tmp)) {
				byte[] buf = new byte[65_536];
				for (int n; (n = body.read(buf)) >= 0;) {
					if (System.nanoTime() - deadline > 0) {
						// 시한을 넘긴 시도는 계정·IP 모두 열 번으로 센다(2-E1 최종 검토 I-1 과 같은 몫)
						for (int i = 1; i < PostsController.SLOW_WEIGHT; i++) {
							uploads.hit(key, limits.uploadPerHour());
							uploadIps.hit(ip, limits.uploadIpPerHour());
						}
						throw new Refused(HttpStatus.REQUEST_TIMEOUT, "파일을 받는 데 시간이 너무 걸립니다. 다시 시도하세요");
					}
					out.write(buf, 0, n);
					size += n;
				}
			}
			catch (RequestSizeLimit.TooLarge e) {
				// chunked 본문이 요청 크기 필터의 상한(이 경로는 20 MiB)을 넘었다 — 그대로 두면 ApiErrors 의 500 이다
				throw new Refused(HttpStatus.CONTENT_TOO_LARGE, "파일이 너무 큽니다 (한 파일에 20MB 까지)");
			}
			finally {
				reading.release();
			}
			// 빈 파일은 판별 전에 거절한다 — byte_size CHECK 의 500 이 되지 않게(해석 23, 사용자 확인 전)
			if (size == 0) {
				throw new Refused(HttpStatus.UNPROCESSABLE_CONTENT, BAD_TYPE);
			}
			byte[] prefix;
			try (InputStream in = Files.newInputStream(tmp)) {
				prefix = in.readNBytes(AttachmentTypes.PREFIX);
			}
			String detected = AttachmentTypes.detect(prefix);
			if (!kind.accepts(detected)) {
				log.warn("첨부 거부(형식): ext={} detected={}", name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT),
						detected);
				throw new Refused(HttpStatus.UNPROCESSABLE_CONTENT, BAD_TYPE);
			}
			UUID attachment = UUID.randomUUID();
			Path file = dir.resolve(attachment.toString());
			Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE);
			long bytes = size;
			try {
				tx.executeWithoutResult(s -> {
					jdbc.sql(LOCK).params(BoardAccess.binds(actor, slug, id)).query(UUID.class).optional()
						.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, PostsController.NOT_FOUND));
					if (jdbc.sql("SELECT count(*) FROM attachments WHERE post_id = ?").param(id).query(Long.class).single() >= PER_POST) {
						throw new Refused(HttpStatus.CONFLICT, "첨부는 글마다 10개까지입니다");
					}
					jdbc.sql("INSERT INTO attachments (id, post_id, stored_path, original_name, mime_type, byte_size) VALUES (?, ?, ?, ?, ?, ?)")
						.params(attachment, id, files.stored(file), name, kind.stored(), bytes)
						.update();
				});
			}
			catch (RuntimeException e) {
				// 고아 파일이 고아 행보다 낫다 — 지우기도 실패하면 파일만 남는다
				try {
					Files.deleteIfExists(file);
				}
				catch (IOException d2) {
					e.addSuppressed(d2);
				}
				throw e;
			}
			return ResponseEntity.status(HttpStatus.CREATED).body(new AttachmentItem(attachment, name, size));
		}
		finally {
			Files.deleteIfExists(tmp);
		}
	}

	@PublicApi
	@BoardScope({ Permission.POST_READ, Permission.POST_READ_SECRET })
	@GetMapping("/api/attachments/{id}")
	@ApiResponse(responseCode = "200", description = "파일 바이트. Content-Type 은 대조표의 저장 MIME, Content-Disposition: attachment(filename*=UTF-8''…), nosniff·no-store, Cross-Origin-Resource-Policy: same-origin. 부모 글을 읽을 수 있을 때만", content = @Content(mediaType = "application/octet-stream", schema = @Schema(type = "string", format = "binary")))
	@ApiResponse(responseCode = "404", description = "없는 첨부·못 읽는 글(비공개 게시판·남의 비밀글·숨긴 글)의 첨부·디스크에 파일이 없음·UUID 가 아님(모두 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Resource> download(@PathVariable UUID id, @AuthenticationPrincipal Actor actor) {
		Stored s = jdbc.sql(DOWNLOAD).params(BoardAccess.binds(actor, id, id))
			.query((rs, n) -> new Stored(rs.getString("stored_path"), rs.getString("original_name"), rs.getString("mime_type")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
		Path file = files.resolve(s.path()).filter(Files::isRegularFile).orElse(null);
		if (file == null) {
			log.warn("첨부 파일 없음: id={}", id);
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		// nosniff·no-store 는 보안 체인 기본이다. 이름은 filename*(UTF-8)과 Spring 의 ASCII 대체 꼴로만 나간다 — 머리 주입이 없다
		return ResponseEntity.ok()
			.contentType(MediaType.parseMediaType(s.mime()))
			.header(HttpHeaders.CONTENT_DISPOSITION,
					ContentDisposition.attachment().filename(s.name(), StandardCharsets.UTF_8).build().toString())
			.header("Cross-Origin-Resource-Policy", "same-origin")
			.body(new FileSystemResource(file));
	}

	@SignedIn
	@BoardScope({ Permission.POST_READ, Permission.POST_READ_SECRET })
	@PostMapping("/api/attachments/{id}/delete")
	@ApiResponse(responseCode = "204", description = "지움. 파일 실물은 커밋 뒤 지운다(실패하면 WARN 만)", content = @Content)
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "남의 글의 첨부·숨긴 글의 첨부·없는 첨부·UUID 가 아님(모두 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> deleteOwn(@PathVariable UUID id, @AuthenticationPrincipal Actor actor) {
		String stored = jdbc.sql(DELETE_OWN).params(BoardAccess.binds(actor, id, id)).query(String.class).optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
		files.remove(List.of(stored));
		return ResponseEntity.noContent().build();
	}
}
