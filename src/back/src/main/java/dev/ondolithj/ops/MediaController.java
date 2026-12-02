package dev.ondolithj.ops;

import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.shared.Refused;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * 사진 서빙 GET /api/media/{id}(1-C3 스펙 6절). uuid 를 아는 누구에게나다. 세션·권한을 읽지 않는다. 요청 id 는 SQL 인자로만 쓰고,
 * 파일 경로는 행의 stored_path(V6 CHECK)로만 만든다. 파일은 Resource 로 흘려 보낸다(메모리에 올리지 않는다).
 * Cache-Control 은 체인 기본(no-store) 그대로다 — 사용자 답 Q22(스펙 18절 1).
 */
@RestController
class MediaController {

	private static final Logger log = LoggerFactory.getLogger(MediaController.class);

	private static final String GONE = "사진을 찾을 수 없습니다";

	record Row(String storedPath, String mimeType) {
	}

	private final JdbcClient jdbc;

	private final Path uploadDir;

	MediaController(JdbcClient jdbc, @Value("${ondolithj.upload-dir}") Path uploadDir) {
		this.jdbc = jdbc;
		this.uploadDir = uploadDir.normalize();
	}

	@PublicApi
	@GetMapping("/api/media/{id}")
	@ApiResponse(responseCode = "200", description = "다시 인코딩한 사진 바이트. inline, Cross-Origin-Resource-Policy: same-origin", content = {
			@Content(mediaType = "image/jpeg", schema = @Schema(type = "string", format = "binary")),
			@Content(mediaType = "image/png", schema = @Schema(type = "string", format = "binary")) })
	@ApiResponse(responseCode = "404", description = "없는 id·UUID 가 아님·파일이 없음", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Resource> media(@PathVariable UUID id) {
		Row row = jdbc.sql("SELECT stored_path, mime_type FROM media WHERE id = ?").param(id)
			.query((rs, n) -> new Row(rs.getString("stored_path"), rs.getString("mime_type")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, GONE));
		// CHECK 와 겹 둘 — 열 값이 어떻게든 바뀌어도 업로드 폴더 밖은 열지 않는다
		Path file = uploadDir.resolve(row.storedPath()).normalize();
		if (!file.startsWith(uploadDir)) {
			throw new Refused(HttpStatus.NOT_FOUND, GONE);
		}
		if (!Files.isRegularFile(file)) {
			log.warn("사진 파일 없음: id={}", id);
			throw new Refused(HttpStatus.NOT_FOUND, GONE);
		}
		return ResponseEntity.ok()
			.contentType(MediaType.parseMediaType(row.mimeType()))
			.header("Content-Disposition", ContentDisposition.inline().build().toString())
			.header("Cross-Origin-Resource-Policy", "same-origin")
			.body(new FileSystemResource(file));
	}
}
