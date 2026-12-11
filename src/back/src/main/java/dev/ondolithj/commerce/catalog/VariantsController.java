package dev.ondolithj.commerce.catalog;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.commerce.Money;
import dev.ondolithj.commerce.catalog.Options.OptionGroup;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.SiteName;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-503 옵션 저장·조합 저장(3-A2 스펙 2.2·2.3). 둘 다 트랜잭션 첫 문장으로 상품 행을 잡는다 — 같은 상품의 관리 쓰기는 상품 행에서 줄을 서고,
 * 조합은 그다음 id 순으로 잡는다(A2-8: products → product_variants). 조합 저장은 가격·재고를 바꾸므로 기록이 같은 트랜잭션이다(A2-9).
 */
@RestController
class VariantsController {

	private static final String PROBLEM = "application/problem+json";

	private static final int MAX_EDITS = 500;

	record OptionsInput(List<OptionGroup> options) {
	}

	record VariantsInput(List<VariantEdit> variants) {
	}

	/**
	 * 조합 한 행. 재고는 증감 stock_delta 로만 바꾼다. stock 은 받으려는 칸이 아니라 실리면 422 로 거절하려는 칸이다 — JsonNode 라 명시
	 * null(NullNode)과 빠짐(null)이 갈린다(A2-3, R-6). hidden 은 필수다 — 빠진 칸이 판매 중지한 조합을 다시 열지 않게(R-19).
	 */
	record VariantEdit(UUID id, String sku, String barcode, @Schema(implementation = Integer.class) BigDecimal priceDelta,
			@Schema(implementation = Integer.class) BigDecimal stockDelta, Boolean hidden, @Schema(hidden = true) JsonNode stock) {
	}

	private final JdbcClient jdbc;

	private final JsonMapper json;

	private final TransactionTemplate tx;

	private final OperationLog operationLog;

	VariantsController(JdbcClient jdbc, JsonMapper json, TransactionTemplate tx, OperationLog operationLog) {
		this.jdbc = jdbc;
		this.json = json;
		this.tx = tx;
		this.operationLog = operationLog;
	}

	private List<OptionGroup> groups(UUID product) {
		return jdbc.sql(ProductsController.OPTIONS).param(product)
			.query((rs, n) -> new OptionGroup(rs.getString("name"), List.of(json.readValue(rs.getString("values"), String[].class))))
			.list();
	}

	private Map<String, String> values(String optionValues) {
		return json.readValue(optionValues, ProductsController.OPTION_VALUES);
	}

	private static String code(String raw) {
		String v = SiteName.optional(raw);
		return v.isEmpty() ? null : v;
	}

	@AdminPermission(Permission.PRODUCT_MANAGE)
	@PostMapping("/api/admin/shop/products/{id}/options")
	@ApiResponse(responseCode = "204", description = "저장(그룹 목록 통째 교체). 곱에 새로 든 조합은 재고 0·차액 0·판매 중으로 생기고, 곱에서 빠진 조합은 판매 중지된다(행·재고는 남고, 다시 들어와도 되살리지 않는다)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "product.manage 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 상품·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.options(그룹 3개·값 1~50개·이름과 값 50자·중복·곱 500·그룹 있는 상품을 비움·상품당 조합 2,000)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> options(@PathVariable UUID id, @RequestBody OptionsInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		List<OptionGroup> groups = Options.normalize(in.options());
		String combos = json.writeValueAsString(Options.product(groups));
		String slug = tx.execute(status -> {
			String s = jdbc.sql("SELECT slug FROM products WHERE id = ? FOR NO KEY UPDATE")
				.param(id)
				.query(String.class)
				.optional()
				.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, ProductsController.NOT_FOUND));
			if (groups.isEmpty()
					&& jdbc.sql("SELECT count(*) FROM product_options WHERE product_id = ?").param(id).query(Long.class).single() > 0) {
				throw new FieldErrors(Map.of("options", "옵션 그룹이 있는 상품은 옵션을 비울 수 없습니다"));
			}
			jdbc.sql("DELETE FROM product_options WHERE product_id = ?").param(id).update();
			for (int i = 0; i < groups.size(); i++) {
				jdbc.sql("INSERT INTO product_options (product_id, name, values, sort_order) VALUES (?, ?, ?::jsonb, ?)")
					.params(id, groups.get(i).name(), json.writeValueAsString(groups.get(i).values()), i)
					.update();
			}
			// 곱에서 빠진 판매 중 조합은 판매 중지 — 행·재고는 남는다(A2-2 ②). 조합을 id 순으로 잡는다(A2-8)
			List<UUID> dropped = new ArrayList<>();
			jdbc.sql("SELECT id, option_values, is_visible FROM product_variants WHERE product_id = ? ORDER BY id FOR NO KEY UPDATE")
				.param(id)
				.query(rs -> {
					if (rs.getBoolean("is_visible") && !Options.contains(groups, values(rs.getString("option_values")))) {
						dropped.add(rs.getObject("id", UUID.class));
					}
				});
			jdbc.sql("UPDATE product_variants SET is_visible = false, updated_at = now() WHERE id = ANY(?::uuid[])")
				.param(dropped.toArray(UUID[]::new))
				.update();
			// 새로 든 조합만 생긴다 — 이미 있는 조합(판매 중지 포함)은 건드리지 않는다(A2-2 ①③)
			jdbc.sql("INSERT INTO product_variants (product_id, option_values) SELECT ?, e.value FROM jsonb_array_elements(?::jsonb) "
					+ "AS e(value) ON CONFLICT (product_id, option_values) DO NOTHING")
				.params(id, combos)
				.update();
			if (jdbc.sql("SELECT count(*) FROM product_variants WHERE product_id = ?").param(id).query(Long.class).single() > Options.MAX_ROWS) {
				throw new FieldErrors(Map.of("options", "조합이 상품마다 2,000개를 넘습니다. 옵션을 줄이거나 새 상품으로 만드세요"));
			}
			return s;
		});
		// 가격·재고 입력이 없어 같은 트랜잭션 대상이 아니다 — 커밋 뒤에 남긴다(2.2 8)
		String names = String.join(",", groups.stream().map(OptionGroup::name).toList());
		operationLog.record(actor, Action.PRODUCT_OPTIONS, id.toString(), (slug + " " + names).strip(), ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.PRODUCT_MANAGE)
	@PostMapping("/api/admin/shop/products/{id}/variants")
	@ApiResponse(responseCode = "204", description = "저장. 재고는 stock_delta 만큼 더한다(동시 증감은 모두 반영된다)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "product.manage 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 상품·이 상품의 조합이 아닌 id·UUID 가 아닌 경로", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "이미 쓰이는 SKU·바코드(한 요청 안의 맞바꾸기 포함). errors[\"variants.<id>.sku\"]·[\"variants.<id>.barcode\"]", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.variants(행 1~500개·같은 조합 두 번), errors[\"variants.<id>.<칸>\"](price_delta 필수·정수·단가, stock_delta 정수·재고 부족·넘침, stock 이 실림, sku·barcode 64자·제어 문자, hidden 필수·옵션에서 빠진 조합의 판매 재개)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> variants(@PathVariable UUID id, @RequestBody VariantsInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		List<VariantEdit> rows = in.variants() == null ? List.of() : in.variants();
		if (rows.isEmpty() || rows.size() > MAX_EDITS) {
			throw new FieldErrors(Map.of("variants", "조합은 한 번에 1~500개입니다"));
		}
		Map<UUID, VariantEdit> edits = new HashMap<>();
		for (VariantEdit e : rows) {
			if (e == null || e.id() == null) {
				throw new FieldErrors(Map.of("variants", "조합 id 가 없는 행이 있습니다"));
			}
			if (edits.put(e.id(), e) != null) {
				throw new FieldErrors(Map.of("variants", "같은 조합이 두 번 있습니다"));
			}
		}
		Map<String, String> errors = new HashMap<>();
		for (VariantEdit e : rows) {
			String key = "variants." + e.id() + ".";
			if (e.stock() != null) {
				errors.put(key + "stock", "재고는 조정값으로만 바꿀 수 있습니다");
			}
			Money.priceError(e.priceDelta(), -Money.MAX_AMOUNT, Money.MAX_AMOUNT).ifPresent(m -> errors.put(key + "price_delta", m));
			if (e.stockDelta() != null) {
				Money.priceError(e.stockDelta(), Integer.MIN_VALUE, Integer.MAX_VALUE).ifPresent(m -> errors.put(key + "stock_delta", m));
			}
			SiteName.optionalError(e.sku(), 64).ifPresent(m -> errors.put(key + "sku", m));
			SiteName.optionalError(e.barcode(), 64).ifPresent(m -> errors.put(key + "barcode", m));
			if (e.hidden() == null) {
				errors.put(key + "hidden", "필수입니다");
			}
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		String ip = ClientIp.of(request);
		tx.executeWithoutResult(status -> {
			record Head(String slug, int basePrice) {
			}
			Head head = jdbc.sql("SELECT slug, base_price FROM products WHERE id = ? FOR NO KEY UPDATE")
				.param(id)
				.query((rs, n) -> new Head(rs.getString("slug"), rs.getInt("base_price")))
				.optional()
				.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, ProductsController.NOT_FOUND));
			List<OptionGroup> groups = groups(id);
			record Row(UUID id, Map<String, String> values, String sku, String barcode, int priceDelta, int stock, boolean visible) {
			}
			// id 순으로 잡는다 — 요청자가 순서를 정하면 역순 요청 두 건이 엇갈려 잠근다. 소유는 SQL 술어다(다른 상품의 조합은 404)
			List<Row> locked = jdbc
				.sql("SELECT id, option_values, sku, barcode, price_delta, stock, is_visible FROM product_variants "
						+ "WHERE product_id = ? AND id = ANY(?::uuid[]) ORDER BY id FOR NO KEY UPDATE")
				.params(id, edits.keySet().toArray(UUID[]::new))
				.query((rs, n) -> new Row(rs.getObject("id", UUID.class), values(rs.getString("option_values")), rs.getString("sku"),
						rs.getString("barcode"), rs.getInt("price_delta"), rs.getInt("stock"), rs.getBoolean("is_visible")))
				.list();
			if (locked.size() < edits.size()) {
				throw new Refused(HttpStatus.NOT_FOUND, ProductsController.NOT_FOUND);
			}
			// 판정은 잠금 아래에서 읽은 값으로만 한다. 쓰기는 늘 증감 문장이다(A2-3)
			Map<String, String> refused = new HashMap<>();
			for (Row row : locked) {
				VariantEdit e = edits.get(row.id());
				String key = "variants." + row.id() + ".";
				if (!e.hidden()) {
					if (!Options.contains(groups, row.values())) {
						refused.put(key + "hidden", "옵션에서 빠진 조합은 판매를 다시 열 수 없습니다");
					}
					Money.unitPriceError(head.basePrice(), e.priceDelta().intValueExact()).ifPresent(m -> refused.put(key + "price_delta", m));
				}
				long next = (long) row.stock() + delta(e);
				if (next < 0) {
					refused.put(key + "stock_delta", "재고가 부족합니다. 현재 재고: " + row.stock());
				}
				else if (next > Integer.MAX_VALUE) {
					refused.put(key + "stock_delta", "재고가 너무 큽니다");
				}
			}
			if (!refused.isEmpty()) {
				throw new FieldErrors(refused);
			}
			for (Row row : locked) {
				VariantEdit e = edits.get(row.id());
				String key = "variants." + row.id() + ".";
				int delta = delta(e);
				int priceDelta = e.priceDelta().intValueExact();
				String sku = code(e.sku());
				String barcode = code(e.barcode());
				boolean visible = !e.hidden();
				try {
					jdbc.sql("UPDATE product_variants SET stock = stock + ?, price_delta = ?, sku = ?, barcode = ?, is_visible = ?, "
							+ "updated_at = now() WHERE id = ? AND product_id = ?")
						.params(delta, priceDelta, sku, barcode, visible, row.id(), id)
						.update();
				}
				// 행마다 잡는다 — 어느 행인지 알아야 칸 키를 싣는다. 트랜잭션은 이미 깨졌으니 곧바로 던진다
				catch (DataIntegrityViolationException x) {
					throw refusal(x, key, row.stock());
				}
				// SKU·바코드 값은 남기지 않는다 — 칸 이름만. 가격·재고는 숫자(R-10). 칸 차례는 VariantEdit 를 따른다
				List<String> changed = new ArrayList<>();
				if (!Objects.equals(row.sku(), sku)) {
					changed.add("sku");
				}
				if (!Objects.equals(row.barcode(), barcode)) {
					changed.add("barcode");
				}
				if (row.priceDelta() != priceDelta) {
					changed.add("price_delta=" + row.priceDelta() + "→" + priceDelta);
				}
				if (delta != 0) {
					changed.add("stock=%+d→%d".formatted(delta, row.stock() + delta));
				}
				if (row.visible() != visible) {
					changed.add("hidden=" + !row.visible() + "→" + e.hidden());
				}
				if (!changed.isEmpty()) {
					operationLog.recordInTx(actor, Action.PRODUCT_VARIANT_UPDATE, row.id().toString(),
							head.slug() + " " + Options.label(groups, row.values()) + " " + String.join(",", changed), ip);
				}
			}
		});
		return ResponseEntity.noContent().build();
	}

	/** null·빠짐은 0 이다(A2-3). */
	private static int delta(VariantEdit e) {
		return e.stockDelta() == null ? 0 : e.stockDelta().intValueExact();
	}

	/** 23505 SKU·바코드 → 409(칸 키를 싣는다), 23514 재고 → 422. 다른 무결성 오류는 500 그대로다(스펙 2.3 5). */
	private static RuntimeException refusal(DataIntegrityViolationException e, String key, int stock) {
		if (ProductsController.violates(e, "23505", "product_variants_sku_key")) {
			return taken(key + "sku", "이미 쓰이는 SKU 입니다");
		}
		if (ProductsController.violates(e, "23505", "product_variants_barcode_key")) {
			return taken(key + "barcode", "이미 쓰이는 바코드입니다");
		}
		if (ProductsController.violates(e, "23514", "product_variants_stock_check")) {
			return new FieldErrors(Map.of(key + "stock_delta", "재고가 부족합니다. 현재 재고: " + stock));
		}
		return e;
	}

	/** Refused 는 detail 만 싣는다 — 칸 키를 함께 싣는 409 는 ApiErrors(ResponseEntityExceptionHandler)가 그대로 내는 ErrorResponseException 이다. */
	private static ErrorResponseException taken(String field, String message) {
		ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, message);
		p.setProperty("errors", Map.of(field, message));
		return new ErrorResponseException(HttpStatus.CONFLICT, p, null);
	}
}
