package dev.ondolithj.commerce.catalog;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.postgresql.util.PSQLException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * 재고 작업(3-I 스펙 PI-1). A-513 QR 라벨: 서버는 조합 id 를 담은 QR 의 좌표를, 화면은 그 좌표를 감싼 &lt;svg&gt; 를 맡는다(PI-3).
 * A-517 재고 목록·A-514 입고·A-515 조사(PI-4~7·11): 재고는 증감 한 문장으로만 쓰고, 기록은 같은 트랜잭션이다(PI-9, CQ13).
 * 식별 {@link #exact} 는 피킹(commerce.order)이 부르므로 클래스가 public 이다.
 */
@RestController
public class StockController {

	private static final String PROBLEM = "application/problem+json";

	/** 한 조합의 라벨. size 는 여백을 포함한 모듈 수, path 는 검은 모듈의 가로 연속을 M{x} {y}h{w}v1h-{w}z 로 이은 글자다. */
	record Label(UUID variantId, String optionLabel, @Schema(nullable = true) String sku, int size, String path) {
	}

	record LabelSheet(String productName, List<Label> labels) {
	}

	/** outbound = 재고에서는 빠졌지만 아직 선반을 떠나지 않은 수(PI-11). visible = 상품·조합 둘 다 노출. */
	record StockRow(UUID variantId, UUID productId, String productName, String optionLabel, @Schema(nullable = true) String sku,
			@Schema(nullable = true) String barcode, int stock, long outbound, boolean visible) {
	}

	/** exact = 정확 일치(조합 id·SKU·바코드) 갈래였는지. */
	record StockList(List<StockRow> items, int page, int pageSize, boolean hasNext, boolean exact) {
	}

	record ReceiveInput(UUID variantId, @Schema(implementation = Integer.class) BigDecimal quantity) {
	}

	/** ledger 는 화면이 그 행을 그릴 때 읽은 재고다. 조정 = counted − ledger 는 서버가 셈한다 — 본문의 delta·stock 은 읽지 않는다. */
	record CountInput(UUID variantId, @Schema(implementation = Integer.class) BigDecimal counted,
			@Schema(implementation = Integer.class) BigDecimal ledger, @Schema(nullable = true) String memo) {
	}

	record StockResult(int stock) {
	}

	private static final Pattern UUID_FORM = Pattern
		.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

	private static final String EXACT = "SELECT v.id FROM product_variants v WHERE v.id = ? OR v.sku = ? OR v.barcode = ? ORDER BY v.id";

	// ponytail: returns.new_variant_id 색인이 없어 행마다 returns 를 훑는다 — 교환이 많아 목록이 느려지면 부분 색인(V32)
	/** 별칭 v 의 조합의 출고 대기(PI-11): 열린 주문 품목의 원래 수량 + 송장 전 교환 예약 수량. 집계 부질의 둘의 합이라 늘 한 값이다. */
	private static final String OUTBOUND = "((SELECT coalesce(sum(i.quantity), 0) FROM order_items i JOIN orders o ON o.id = i.order_id "
			+ "WHERE i.variant_id = v.id AND o.status IN ('payment_pending', 'awaiting_deposit', 'paid', 'preparing')) + "
			+ "(SELECT coalesce(sum(ri.quantity), 0) FROM returns t JOIN return_items ri ON ri.return_id = t.id WHERE t.new_variant_id = v.id "
			+ "AND t.kind = 'exchange' AND t.status IN ('requested', 'collected') AND NOT EXISTS (SELECT 1 FROM shipments s WHERE s.return_id = t.id)))";

	// ponytail: 이름 일치는 순차 탐색 — 상품 수만 개에서 느려지면 pg_trgm
	/** 정확 일치가 있으면 그 조합만(product 밖이면 0행 — 이름으로 내려가지 않는다), 없으면 이름 일부(빈 패턴이면 전부). */
	private static final String ROWS = "SELECT v.id, v.product_id, p.name, v.option_values, v.sku, v.barcode, v.stock, "
			+ "p.is_visible AND v.is_visible AS visible, " + OUTBOUND + " AS outbound FROM product_variants v JOIN products p ON p.id = v.product_id "
			+ "WHERE (?::uuid IS NULL OR v.product_id = ?::uuid) AND CASE WHEN cardinality(?::uuid[]) > 0 THEN v.id = ANY(?::uuid[]) "
			+ "ELSE (? = '' OR p.name ILIKE ?) END ORDER BY p.name, p.id, v.created_at, v.id LIMIT 51 OFFSET ?";

	private static final String RECEIVE = "UPDATE product_variants SET stock = stock + ?, updated_at = now() WHERE id = ? "
			+ "RETURNING product_id, option_values, stock";

	// ponytail: 값 비교라 10 → 9 → 10(ABA)을 잡지 못한다 — 판 칸(V32)이 필요해지면 올린다
	private static final String COUNT = "UPDATE product_variants SET stock = stock + ?, updated_at = now() WHERE id = ? AND stock = ? "
			+ "RETURNING product_id, option_values, stock";

	private static final String CHANGED = "재고가 방금 바뀌었습니다. 다시 세어 실측을 넣으세요";

	private final JdbcClient jdbc;

	private final JsonMapper json;

	private final TransactionTemplate tx;

	private final OperationLog operationLog;

	StockController(JdbcClient jdbc, JsonMapper json, TransactionTemplate tx, OperationLog operationLog) {
		this.jdbc = jdbc;
		this.json = json;
		this.tx = tx;
		this.operationLog = operationLog;
	}

	/**
	 * 식별 함수 하나 = 정확 일치(PI-4): 조합 id·SKU·바코드. q 는 부르는 쪽이 SiteName.strip 으로 자르고 1~200자·NUL 없음을 본 값이다.
	 * UUID 꼴이 아니면 id 갈래에 null 을 묶는다 — ::uuid 변환은 22P02(500)이고, UUID.fromString 은 「1-1-1-1-1」도 받는다.
	 */
	public static List<UUID> exact(JdbcClient jdbc, String q) {
		UUID id = UUID_FORM.matcher(q).matches() ? UUID.fromString(q) : null;
		return jdbc.sql(EXACT).params(id, q, q).query(UUID.class).list();
	}

	@AdminPermission(Permission.PRODUCT_VIEW)
	@GetMapping("/api/admin/shop/stock")
	@ApiResponse(responseCode = "200", description = "한 쪽(50행), 상품 이름·만든 차례. q 는 정확 일치(조합 id·SKU·바코드)가 먼저이고 없으면 상품 이름 일부, product 는 그 상품만. 숨김 포함")
	@ApiResponse(responseCode = "400", description = "product 가 UUID 가 아님·page 가 정수가 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "product.view 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "page 가 1 미만·q 가 200자 초과이거나 NUL 이 있음. errors.page·errors.q", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	StockList list(@RequestParam(defaultValue = "1") int page, @RequestParam(required = false) String q,
			@RequestParam(required = false) UUID product) {
		String term = SiteName.strip(q);
		if (page < 1) {
			throw new FieldErrors(Map.of("page", "1 이상"));
		}
		if (term.length() > 200) {
			throw new FieldErrors(Map.of("q", "200자 이하"));
		}
		// PostgreSQL text 는 NUL 을 받지 않아 바인드가 500 이 된다(ProductsController 와 같다)
		if (term.indexOf('\0') >= 0) {
			throw new FieldErrors(Map.of("q", "쓸 수 없는 문자가 있습니다"));
		}
		UUID[] ids = term.isEmpty() ? new UUID[0] : exact(jdbc, term).toArray(UUID[]::new);
		String pattern = term.isEmpty() ? "" : "%" + term.replaceAll("[\\\\%_]", "\\\\$0") + "%";
		record Row(UUID variantId, UUID productId, String name, String optionValues, String sku, String barcode, int stock, long outbound,
				boolean visible) {
		}
		List<Row> rows = jdbc.sql(ROWS)
			.params(product, product, ids, ids, pattern, pattern, (page - 1L) * ProductsController.PAGE_SIZE)
			.query((rs, n) -> new Row(rs.getObject("id", UUID.class), rs.getObject("product_id", UUID.class), rs.getString("name"),
					rs.getString("option_values"), rs.getString("sku"), rs.getString("barcode"), rs.getInt("stock"), rs.getLong("outbound"),
					rs.getBoolean("visible")))
			.list();
		boolean hasNext = rows.size() > ProductsController.PAGE_SIZE;
		List<Row> shown = hasNext ? rows.subList(0, ProductsController.PAGE_SIZE) : rows;
		// 옵션 그룹은 쪽의 상품 전부를 한 번에(CartLines 와 같은 글자) — 행마다 읽지 않는다(NFR-105)
		Map<UUID, List<OptionGroup>> groups = new HashMap<>();
		if (!shown.isEmpty()) {
			jdbc.sql("SELECT product_id, name, values FROM product_options WHERE product_id = ANY(?::uuid[]) ORDER BY product_id, sort_order")
				.param(shown.stream().map(Row::productId).collect(Collectors.toCollection(LinkedHashSet::new))
					.toArray(UUID[]::new))
				.query(rs -> {
					groups.computeIfAbsent(rs.getObject("product_id", UUID.class), k -> new ArrayList<>())
						.add(new OptionGroup(rs.getString("name"), List.of(json.readValue(rs.getString("values"), String[].class))));
				});
		}
		List<StockRow> items = shown.stream()
			.map(r -> new StockRow(r.variantId(), r.productId(), r.name(),
					Options.label(groups.getOrDefault(r.productId(), List.of()), json.readValue(r.optionValues(), ProductsController.OPTION_VALUES)),
					r.sku(), r.barcode(), r.stock(), r.outbound(), r.visible()))
			.toList();
		return new StockList(items, page, ProductsController.PAGE_SIZE, hasNext, ids.length > 0);
	}

	@AdminPermission(Permission.PRODUCT_MANAGE)
	@PostMapping("/api/admin/shop/stock/receive")
	@ApiResponse(responseCode = "200", description = "입고. 재고에 quantity 를 더한 한 문장이라 동시 입고는 모두 반영된다. 숨긴 조합도 받는다")
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·variant_id 가 UUID 가 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "product.manage 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 조합", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.variant_id(필수), errors.quantity(정수 1~10,000·재고가 너무 큼)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	StockResult receive(@RequestBody ReceiveInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		Map<String, String> errors = new HashMap<>();
		if (in.variantId() == null) {
			errors.put("variant_id", "필수입니다");
		}
		Money.priceError(in.quantity(), 1, 10_000).ifPresent(m -> errors.put("quantity", m));
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		int quantity = in.quantity().intValueExact();
		String ip = ClientIp.of(request);
		try {
			return tx.execute(status -> {
				Changed c = changed(jdbc.sql(RECEIVE).params(quantity, in.variantId()));
				if (c == null) {
					throw new Refused(HttpStatus.NOT_FOUND, ProductsController.NOT_FOUND);
				}
				operationLog.recordInTx(actor, Action.PRODUCT_VARIANT_UPDATE, in.variantId().toString(),
						head(c) + " 입고 +" + quantity + "→" + c.stock(), ip);
				return new StockResult(c.stock());
			});
		}
		// int 넘침(22003)만 입력 오류다 — 다른 DB 오류는 500 그대로
		catch (DataAccessException e) {
			if (e.getMostSpecificCause() instanceof PSQLException x && "22003".equals(x.getSQLState())) {
				throw new FieldErrors(Map.of("quantity", "재고가 너무 큽니다"));
			}
			throw e;
		}
	}

	@AdminPermission(Permission.PRODUCT_MANAGE)
	@PostMapping("/api/admin/shop/stock/count")
	@ApiResponse(responseCode = "200", description = "조사 반영. 재고에 실측 − 장부를 더하되 재고가 아직 장부와 같을 때만(같은 한 문장). 차이 0 도 기록한다")
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·variant_id 가 UUID 가 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "product.manage 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 조합", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "장부를 읽은 뒤 재고가 바뀜(판매·복원·입고 등). 재고 값은 싣지 않는다 — 그 조합을 다시 읽는다", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.variant_id(필수), errors.counted(정수 0~1,000,000), errors.ledger(정수 0~2,147,483,647), errors.memo(200자·제어 문자)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	StockResult count(@RequestBody CountInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		Map<String, String> errors = new HashMap<>();
		if (in.variantId() == null) {
			errors.put("variant_id", "필수입니다");
		}
		Money.priceError(in.counted(), 0, 1_000_000).ifPresent(m -> errors.put("counted", m));
		Money.priceError(in.ledger(), 0, Integer.MAX_VALUE).ifPresent(m -> errors.put("ledger", m));
		SiteName.optionalError(in.memo(), 200).ifPresent(m -> errors.put("memo", m));
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		int counted = in.counted().intValueExact();
		int ledger = in.ledger().intValueExact();
		String memo = SiteName.optional(in.memo());
		String ip = ClientIp.of(request);
		// 실측 ≤ 10⁶, 장부 ≥ 0 이라 조정은 int 안이고, 결과가 곧 실측 ≥ 0 이라 CHECK(23514)도 생기지 않는다
		int delta = counted - ledger;
		return tx.execute(status -> {
			Changed c = changed(jdbc.sql(COUNT).params(delta, in.variantId(), ledger));
			if (c == null) {
				boolean exists = jdbc.sql("SELECT EXISTS (SELECT 1 FROM product_variants WHERE id = ?)").param(in.variantId())
					.query(Boolean.class).single();
				throw new Refused(exists ? HttpStatus.CONFLICT : HttpStatus.NOT_FOUND, exists ? CHANGED : ProductsController.NOT_FOUND);
			}
			// 참고값이라 잠그지 않고 읽는다(PI-11)
			long outbound = jdbc.sql("SELECT " + OUTBOUND + " FROM product_variants v WHERE v.id = ?").param(in.variantId())
				.query(Long.class).single();
			operationLog.recordInTx(actor, Action.PRODUCT_VARIANT_UPDATE, in.variantId().toString(), head(c) + " 조사 장부 " + ledger
					+ "·실측 " + counted + "·조정 " + delta + "·출고 대기 " + outbound + (memo.isEmpty() ? "" : "·메모 " + memo), ip);
			return new StockResult(c.stock());
		});
	}

	/** 재고를 바꾼 문장의 RETURNING 한 행. */
	private record Changed(UUID productId, String optionValues, int stock) {
	}

	private static Changed changed(JdbcClient.StatementSpec update) {
		return update.query((rs, n) -> new Changed(rs.getObject("product_id", UUID.class), rs.getString("option_values"), rs.getInt("stock")))
			.optional()
			.orElse(null);
	}

	/** 기록 머리 「{slug} {조합}」(A-503 요약 꼴 — VariantsController). */
	private String head(Changed c) {
		String slug = jdbc.sql("SELECT slug FROM products WHERE id = ?").param(c.productId()).query(String.class).single();
		List<OptionGroup> groups = jdbc.sql(ProductsController.OPTIONS).param(c.productId())
			.query((rs, n) -> new OptionGroup(rs.getString("name"), List.of(json.readValue(rs.getString("values"), String[].class))))
			.list();
		return slug + " " + Options.label(groups, json.readValue(c.optionValues(), ProductsController.OPTION_VALUES));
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
