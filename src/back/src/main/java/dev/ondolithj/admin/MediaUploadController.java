package dev.ondolithj.admin;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.shared.PhotoStore;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.io.IOException;
import java.io.InputStream;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * A-310 사진 올리기(1-C3 스펙 2·3·5절). 권한을 본 뒤 공용 처리 자리 {@link PhotoStore} 를 부른다(Phase 2 스펙 6.5) — 형식·디스크·자리·
 * 본문 읽기·처리·저장은 거기에 있다. 재인증 대상이 아니다(D15:545 일상 편집). 올리기 한도를 세지 않는다(Phase 2 스펙 1.10).
 */
@RestController
class MediaUploadController {

	private static final String PROBLEM = "application/problem+json";

	private final PhotoStore photos;

	MediaUploadController(PhotoStore photos) {
		this.photos = photos;
	}

	@AdminPermission(Permission.PAGE_UPDATE)
	@PostMapping("/api/admin/pages/media")
	@io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, description = "파일 바이트 그대로. 이름·크기·화질은 받지 않는다", content = {
			@Content(mediaType = "image/jpeg", schema = @Schema(type = "string", format = "binary")),
			@Content(mediaType = "image/png", schema = @Schema(type = "string", format = "binary")) })
	@ApiResponse(responseCode = "201", description = "긴 변 1920 이하로 다시 인코딩해 저장함. url 은 본문 img 의 src")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "page.update 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "408", description = "사진을 받는 데 시간이 너무 걸림(본문 읽기 시한)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "413", description = "본문이 10 MiB 를 넘음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "415", description = "Content-Type 이 정확히 image/jpeg·image/png 가 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "형식이 선언과 다름·화소가 너무 많음·메모리가 모자람·읽을 수 없음(detail 만, 칸 오류 없음)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "503", description = "처리 중인 사진이 있음·서버 저장 공간이 모자람", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<PhotoStore.MediaCreated> upload(
			// 문서에 머리 매개변수로 내지 않는다 — 형식은 requestBody 의 두 미디어 형이 말한다(OpenAPI 3 은 이 이름의 머리 매개변수를 무시한다)
			@Parameter(hidden = true) @RequestHeader(value = "Content-Type", required = false) String type,
			@Parameter(hidden = true) InputStream body, @AuthenticationPrincipal Actor actor)
			throws IOException, InterruptedException {
		// consumes 를 쓰지 않는다 — 그러면 핸들러 고르기에서 415 가 나 권한 검사보다 앞이 된다(스펙 2.3)
		return ResponseEntity.status(HttpStatus.CREATED).body(photos.store(type, body, actor.id()));
	}
}
