package dev.ondolithj.commerce.catalog;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.commerce.catalog.CategoriesController.Created;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.PhotoStore;
import dev.ondolithj.shared.Refused;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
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
 * 상품 사진(3-A2 스펙 A2-6, 2.4). 처리는 1-C3 의 PhotoStore 를 함께 쓰고(자리 하나·재인코딩·썸네일), 행은 product_images 에 넣는다.
 * 공개 둘은 부모 상품이 공개일 때만 200 이고 세션·권한을 읽지 않는다(MediaController 와 같다). 숨긴 상품의 미리보기는 관리 썸네일이다(R-13).
 */
@RestController
class ProductImagesController {

	private static final String PROBLEM = "application/problem+json";

	static final int MAX_IMAGES = 10;

	private static final String FULL = "사진은 상품마다 10장까지입니다";

	record Image(String storedPath, String mimeType) {
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final PhotoStore photos;

	private final OperationLog operationLog;

	ProductImagesController(JdbcClient jdbc, TransactionTemplate tx, PhotoStore photos, OperationLog operationLog) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.photos = photos;
		this.operationLog = operationLog;
	}

	private Image find(String sql, UUID id) {
		return jdbc.sql(sql).param(id)
			.query((rs, n) -> new Image(rs.getString("stored_path"), rs.getString("mime_type")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, PhotoStore.GONE));
	}

	@AdminPermission(Permission.PRODUCT_MANAGE)
	@PostMapping("/api/admin/shop/products/{id}/images")
	@io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, description = "파일 바이트 그대로. 이름·크기·화질은 받지 않는다", content = {
			@Content(mediaType = "image/jpeg", schema = @Schema(type = "string", format = "binary")),
			@Content(mediaType = "image/png", schema = @Schema(type = "string", format = "binary")) })
	@ApiResponse(responseCode = "201", description = "긴 변 1920 이하로 다시 인코딩해 저장함(480 썸네일 함께). 올린 순서이고 첫 장이 대표")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "product.manage 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 상품(본문을 읽기 전, 또는 넣는 사이 지워짐)·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "408", description = "사진을 받는 데 시간이 너무 걸림(본문 읽기 시한)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "상품마다 10장까지", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "413", description = "본문이 10 MiB 를 넘음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "415", description = "Content-Type 이 정확히 image/jpeg·image/png 가 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "형식이 선언과 다름·화소가 너무 많음·메모리가 모자람·읽을 수 없음(detail 만, 칸 오류 없음)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "503", description = "처리 중인 사진이 있음·서버 저장 공간이 모자람", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Created> upload(@PathVariable UUID id,
			// consumes 를 쓰지 않는다 — 그러면 핸들러 고르기에서 415 가 나 권한 검사보다 앞이 된다(MediaUploadController 와 같다)
			@Parameter(hidden = true) @RequestHeader(value = "Content-Type", required = false) String type,
			@Parameter(hidden = true) InputStream body, @AuthenticationPrincipal Actor actor, HttpServletRequest request)
			throws IOException, InterruptedException {
		// 본문을 읽기 전에 존재·개수를 본다 — 없는 상품·꽉 찬 상품은 자리를 쥐지 않는다(2.4 3)
		long count = jdbc
			.sql("SELECT count(i.id) FROM products p LEFT JOIN product_images i ON i.product_id = p.id WHERE p.id = ? GROUP BY p.id")
			.param(id)
			.query(Long.class)
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, ProductsController.NOT_FOUND));
		if (count >= MAX_IMAGES) {
			throw new Refused(HttpStatus.CONFLICT, FULL);
		}
		AtomicReference<String> slug = new AtomicReference<>();
		PhotoStore.Stored stored = photos.store(type, body, "products", s -> tx.executeWithoutResult(status -> {
			// 상품 행을 잡고 다시 센다 — 상품 지우기(FOR UPDATE)와 줄을 서서 지워진 상품에 행을 넣지 않고, 자리가 넓어져도 개수가 맞다(2.4 5, 2.5).
			// 던지면 PhotoStore 가 파일 둘을 지운다
			slug.set(jdbc.sql("SELECT slug FROM products WHERE id = ? FOR NO KEY UPDATE")
				.param(id)
				.query(String.class)
				.optional()
				.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, ProductsController.NOT_FOUND)));
			if (jdbc.sql("SELECT count(*) FROM product_images WHERE product_id = ?").param(id).query(Long.class).single() >= MAX_IMAGES) {
				throw new Refused(HttpStatus.CONFLICT, FULL);
			}
			jdbc.sql("INSERT INTO product_images (id, product_id, stored_path, mime_type, width, height, byte_size) "
					+ "VALUES (?, ?, ?, ?, ?, ?, ?)")
				.params(s.id(), id, s.storedPath(), s.mime(), s.width(), s.height(), s.bytes())
				.update();
		}));
		operationLog.record(actor, Action.PRODUCT_IMAGE_ADD, id.toString(), slug.get(), ClientIp.of(request));
		return ResponseEntity.status(HttpStatus.CREATED).body(new Created(stored.id()));
	}

	@AdminPermission(Permission.PRODUCT_MANAGE)
	@PostMapping("/api/admin/shop/images/{id}/delete")
	@ApiResponse(responseCode = "204", description = "지움(행과 파일 둘). 남은 사진의 첫 장이 대표가 된다", content = @Content)
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "product.manage 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 사진·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> delete(@PathVariable UUID id, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		record Gone(String storedPath, UUID product, String slug) {
		}
		// 한 문장(자동 커밋). 상품 행을 잠그지 않는다 — 개수를 줄이는 쪽은 상한과 다투지 않는다(2.4)
		Gone gone = jdbc.sql("DELETE FROM product_images i USING products p WHERE i.id = ? AND p.id = i.product_id "
				+ "RETURNING i.stored_path, p.id, p.slug")
			.param(id)
			.query((rs, n) -> new Gone(rs.getString("stored_path"), rs.getObject("id", UUID.class), rs.getString("slug")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, PhotoStore.GONE));
		photos.remove(List.of(gone.storedPath()));
		operationLog.record(actor, Action.PRODUCT_IMAGE_DELETE, gone.product().toString(), gone.slug(), ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.PRODUCT_VIEW)
	@GetMapping("/api/admin/shop/images/{id}/thumb")
	@ApiResponse(responseCode = "200", description = "썸네일 바이트 — 숨긴 상품의 것도(관리 미리보기). 관리자 IP 한도에서 빠진다(목록 한 쪽이 50번 부른다). inline, Cross-Origin-Resource-Policy: same-origin", content = {
			@Content(mediaType = "image/jpeg", schema = @Schema(type = "string", format = "binary")),
			@Content(mediaType = "image/png", schema = @Schema(type = "string", format = "binary")) })
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "product.view 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 사진·UUID 가 아님·파일이 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Resource> adminThumb(@PathVariable UUID id) {
		Image row = find("SELECT i.stored_path, i.mime_type FROM product_images i JOIN products p ON p.id = i.product_id WHERE i.id = ?", id);
		return photos.serve(id, row.storedPath() + "-thumb", row.mimeType());
	}

	// 공개 둘은 질의를 따로 내고 둘 다 부모 상품의 공개를 본다 — 숨김·없음·UUID 아님은 같은 404(P-306)

	@PublicApi
	@GetMapping("/api/shop/images/{id}")
	@ApiResponse(responseCode = "200", description = "다시 인코딩한 사진 바이트 — 공개 상품의 것만. inline, Cross-Origin-Resource-Policy: same-origin", content = {
			@Content(mediaType = "image/jpeg", schema = @Schema(type = "string", format = "binary")),
			@Content(mediaType = "image/png", schema = @Schema(type = "string", format = "binary")) })
	@ApiResponse(responseCode = "404", description = "없는 id·숨긴 상품·UUID 가 아님·파일이 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Resource> image(@PathVariable UUID id) {
		Image row = find("SELECT i.stored_path, i.mime_type FROM product_images i JOIN products p ON p.id = i.product_id "
				+ "WHERE i.id = ? AND p.is_visible", id);
		return photos.serve(id, row.storedPath(), row.mimeType());
	}

	@PublicApi
	@GetMapping("/api/shop/images/{id}/thumb")
	@ApiResponse(responseCode = "200", description = "긴 변 480 이하 썸네일 바이트(형식은 본 사진과 같다) — 공개 상품의 것만. inline, Cross-Origin-Resource-Policy: same-origin", content = {
			@Content(mediaType = "image/jpeg", schema = @Schema(type = "string", format = "binary")),
			@Content(mediaType = "image/png", schema = @Schema(type = "string", format = "binary")) })
	@ApiResponse(responseCode = "404", description = "없는 id·숨긴 상품·UUID 가 아님·파일이 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Resource> thumb(@PathVariable UUID id) {
		Image row = find("SELECT i.stored_path, i.mime_type FROM product_images i JOIN products p ON p.id = i.product_id "
				+ "WHERE i.id = ? AND p.is_visible", id);
		return photos.serve(id, row.storedPath() + "-thumb", row.mimeType());
	}
}
