package dev.ondolithj.commerce.catalog;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.commerce.catalog.Options.OptionGroup;
import dev.ondolithj.shared.Refused;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * 재고 작업(3-I 스펙 PI-1). A-513 QR 라벨: 서버는 조합 id 를 담은 QR 의 좌표를, 화면은 그 좌표를 감싼 &lt;svg&gt; 를 맡는다(PI-3).
 */
@RestController
class StockController {

	private static final String PROBLEM = "application/problem+json";

	/** 한 조합의 라벨. size 는 여백을 포함한 모듈 수, path 는 검은 모듈의 가로 연속을 M{x} {y}h{w}v1h-{w}z 로 이은 글자다. */
	record Label(UUID variantId, String optionLabel, @Schema(nullable = true) String sku, int size, String path) {
	}

	record LabelSheet(String productName, List<Label> labels) {
	}

	private final JdbcClient jdbc;

	private final JsonMapper json;

	StockController(JdbcClient jdbc, JsonMapper json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	@AdminPermission(Permission.PRODUCT_VIEW)
	@GetMapping("/api/admin/shop/products/{id}/labels")
	@ApiResponse(responseCode = "200", description = "그 상품의 조합 전부(숨김·품절 포함), 만든 차례. QR 내용은 조합 id, ECC M")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "product.view 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 상품·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	LabelSheet labels(@PathVariable UUID id) {
		String name = jdbc.sql("SELECT name FROM products WHERE id = ?")
			.param(id)
			.query(String.class)
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, ProductsController.NOT_FOUND));
		List<OptionGroup> groups = jdbc.sql(ProductsController.OPTIONS).param(id)
			.query((rs, n) -> new OptionGroup(rs.getString("name"), List.of(json.readValue(rs.getString("values"), String[].class))))
			.list();
		record Row(UUID id, String optionValues, String sku) {
		}
		// 인코딩은 행을 다 읽은 뒤에 한다 — 조합 2,000 개를 그리는 동안 연결을 쥐지 않게
		List<Row> rows = jdbc.sql("SELECT id, option_values, sku FROM product_variants WHERE product_id = ? ORDER BY created_at, id")
			.param(id)
			.query((rs, n) -> new Row(rs.getObject("id", UUID.class), rs.getString("option_values"), rs.getString("sku")))
			.list();
		return new LabelSheet(name, rows.stream().map(r -> {
			BitMatrix qr = qr(r.id());
			return new Label(r.id(), Options.label(groups, json.readValue(r.optionValues(), ProductsController.OPTION_VALUES)), r.sku(),
					qr.getWidth(), path(qr));
		}).toList());
	}

	/** 너비·높이 0 이면 모듈당 1, 여백 4(37×37 — 3판 29 + 8). ECC 힌트가 없으면 L 이라 M 을 적는다(PI-2). */
	private static BitMatrix qr(UUID id) {
		try {
			return new QRCodeWriter().encode(id.toString(), BarcodeFormat.QR_CODE, 0, 0,
					Map.of(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M));
		}
		// UUID 36자는 늘 3판에 든다 — 여기에 오면 라이브러리 쪽 고장이다
		catch (WriterException e) {
			throw new IllegalStateException(e);
		}
	}

	private static String path(BitMatrix m) {
		StringBuilder out = new StringBuilder();
		for (int y = 0; y < m.getHeight(); y++) {
			for (int x = 0; x < m.getWidth(); x++) {
				if (!m.get(x, y)) {
					continue;
				}
				int start = x;
				while (x < m.getWidth() && m.get(x, y)) {
					x++;
				}
				int w = x - start;
				out.append('M').append(start).append(' ').append(y).append('h').append(w).append("v1h-").append(w).append('z');
			}
		}
		return out.toString();
	}
}
