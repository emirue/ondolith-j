package dev.ondolithj.commerce.order;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.commerce.Money;
import dev.ondolithj.commerce.cart.CartLines;
import dev.ondolithj.commerce.cart.CartLines.CartLine;
import dev.ondolithj.commerce.cart.CartLines.Line;
import dev.ondolithj.commerce.catalog.Options;
import dev.ondolithj.commerce.order.PolicyController.Shipping;
import dev.ondolithj.commerce.order.TermsController.TermsChoice;
import dev.ondolithj.commerce.payment.PaymentSettings;
import dev.ondolithj.shared.ApiErrors;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.EmailCheck;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.SiteName;
import dev.ondolithj.shared.Unverified;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.postgresql.util.PSQLException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * P-405 주문서(3-C 스펙 2.1)와 P-406 주문 생성(2.2). 줄은 장바구니 보기와 같은 줄 읽기·판정이다(C-1). 주문서의 금액은 안내일 뿐이고 주문 생성이
 * 한 트랜잭션에서 다시 셈한다(R-5). 금액·상태·주문번호·주인 칸은 요청에서 받지 않는다(C-10). 쓰기는 TransactionTemplate 안이다.
 * 제한기는 전용 인스턴스다 — 담기와 버킷·키 상한을 함께 세지 않는다(C-15).
 * ponytail: 비회원 IP 키는 ClientIp.key 다. origin.secret 이 없으면 CloudFront 뒤에서 사이트 전체가 한 버킷이다(D86 1.12, R-6, 4-A RA-2) — 배포에서 켠다.
 */
@RestController
class CheckoutController {

	private static final Logger log = LoggerFactory.getLogger(CheckoutController.class);

	private static final String PROBLEM = "application/problem+json";

	static final String EMPTY = "장바구니가 비었습니다";

	static final String TERMS_CHANGED = "약관이 바뀌었습니다. 다시 확인해 주세요";

	static final String CLOSED = "쇼핑몰이 닫혀 주문할 수 없습니다";

	/** 판정은 Unverified.blocks 이고 문구는 주문의 글자다(스펙 C-11 — Unverified.MESSAGE 와 다르다). */
	static final String UNVERIFIED = "이메일을 확인한 뒤 주문할 수 있습니다";

	static final String OVER_LIMIT = "한 번에 주문할 수 있는 금액(20억 원)을 넘습니다. 수량을 줄이세요";

	/** 결제할 길이 없는 주문이 재고를 잡지 않게(3-D R-4). */
	static final String ZERO = "결제 금액이 0원인 주문은 받을 수 없습니다";

	/** 비회원 주문 접근(3-D PD-12) — 주문 id 최근 10개(UUID 의 ArrayList). 결제 처리기(다른 패키지)도 같은 글자를 둔다. */
	static final String ORDER_GRANT = "ondolithj.order_grant";

	static final int MAX_GRANTS = 10;

	/** 조합 잠금이 있으면 닿지 않는 둑(재고 CHECK)의 문구 — 어느 줄인지 모르므로 줄 이름을 싣지 않는다(C-16). */
	static final String STOCK_RACE = "재고가 부족한 상품이 있습니다. 장바구니를 다시 확인해 주세요";

	static final int MAX_TERMS = 50;

	/** 헷갈리는 글자(0·O·1·I·L·2·Z·5·S·8·B)를 뺀 25자(원문 orderno.go). */
	static final String ORDER_NO_ALPHABET = "34679ACDEFGHJKMNPQRTUVWXY";

	private static final String PHONE = "숫자와 - 만 쓸 수 있습니다(숫자 8~15개)";

	private static final String POSTCODE = "숫자 5자리로 입력하세요";

	private static final Pattern PHONE_FORM = Pattern.compile("^[0-9-]{1,20}$");

	private static final Pattern POSTCODE_FORM = Pattern.compile("^[0-9]{5}$");

	private static final SecureRandom RANDOM = new SecureRandom();

	// 잠금 차례(C-9): 장바구니 → 사이트 유형(공유) → 상품(id 순, KEY SHARE) → 조합(id 순, NO KEY UPDATE). 유형 행의 공유 잠금은 전환(FOR UPDATE)과
	// 서로 기다리고(C-21), 처리기 안 유형 검사의 유일한 예외다(R-16)
	private static final String SHOP_OPEN = "SELECT value FROM settings WHERE key = 'site.type' FOR SHARE";

	// 상품 지우기(상품 FOR UPDATE → CASCADE)와의 교착을 막는다 — 조합을 쥔 채 품목 FK 검사에서 상품을 기다리지 않게 먼저 잡는다(C-9 ③)
	private static final String LOCK_PRODUCTS = "SELECT p.id FROM products p WHERE p.id IN (SELECT v.product_id FROM cart_items ci "
			+ "JOIN product_variants v ON v.id = ci.variant_id WHERE ci.cart_id = ?) ORDER BY p.id FOR KEY SHARE";

	private static final String LOCK_VARIANTS = "SELECT v.id FROM product_variants v WHERE v.id IN "
			+ "(SELECT variant_id FROM cart_items WHERE cart_id = ?) ORDER BY v.id FOR NO KEY UPDATE";

	private static final String INSERT_ORDER = "INSERT INTO orders (order_no, user_id, status, subtotal_amount, discount_amount, "
			+ "shipping_fee, total_amount, orderer_email, orderer_phone, receiver_name, receiver_phone, postcode, address1, address2, "
			+ "delivery_memo) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id";

	private static final String INSERT_ITEMS = "INSERT INTO order_items (order_id, product_id, variant_id, product_name, option_label, "
			+ "sku, unit_price, quantity, discount_amount) SELECT ?, * FROM unnest(?::uuid[], ?::uuid[], ?::text[], ?::text[], "
			+ "?::text[], ?::int[], ?::int[], ?::int[])";

	private static final String INSERT_AGREEMENTS = "INSERT INTO order_agreements (order_id, terms_id) SELECT ?, unnest(?::uuid[])";

	// 증감 한 문장 — 읽은 값을 쓰지 않는다. 음수는 CHECK(stock >= 0)가 막는다. 조합은 장바구니에 한 줄뿐이라 같은 id 가 없다
	private static final String TAKE_STOCK = "UPDATE product_variants v SET stock = v.stock - d.q FROM unnest(?::uuid[], ?::int[]) "
			+ "AS d(id, q) WHERE v.id = d.id";

	private static final String CLEAR_BOUGHT = "DELETE FROM cart_items WHERE id = ANY(?::uuid[])";

	/** subtotal 은 ok 줄의 합(장바구니 total 과 같다), over_limit 은 상품 합계 + 배송비가 한 주문의 상한(20억 원)을 넘음. */
	record CheckoutView(List<CartLine> items, long subtotalAmount, long shippingFee, long totalAmount, boolean overLimit,
			List<TermsChoice> terms) {
	}

	/** 받을 칸 아홉뿐이다(C-10). orderer_email 은 비회원만 본다 — 회원은 계정 주소다. agreed_terms 가 빠지거나 null 이면 빈 목록이다. */
	record OrderInput(String ordererEmail, String ordererPhone, String receiverName, String receiverPhone, String postcode,
			String address1, String address2, String deliveryMemo, List<UUID> agreedTerms) {
	}

	/** 번호와 금액뿐이다 — 개인정보를 싣지 않는다(화면은 자기가 보낸 값을 안다). */
	record OrderCreated(UUID id, String orderNo, long subtotalAmount, long discountAmount, long shippingFee, long totalAmount) {
	}

	/** 판정을 지난 저장 값. 전화는 숫자만, 동의는 중복을 뺀 제출 집합이다. */
	private record Clean(String ordererEmail, String ordererPhone, String receiverName, String receiverPhone, String postcode,
			String address1, String address2, String deliveryMemo, Set<UUID> agreedTerms) {
	}

	final RateLimiter limiter = new RateLimiter(Clock.systemUTC(), Duration.ofMinutes(1), 10_000);

	private final JdbcClient jdbc;

	private final JsonMapper json;

	private final TransactionTemplate tx;

	private final EmailCheck emailCheck;

	private final RateLimitProperties limits;

	private final PaymentSettings paymentSettings;

	CheckoutController(JdbcClient jdbc, JsonMapper json, TransactionTemplate tx, EmailCheck emailCheck,
			RateLimitProperties limits, PaymentSettings paymentSettings) {
		this.jdbc = jdbc;
		this.json = json;
		this.tx = tx;
		this.emailCheck = emailCheck;
		this.limits = limits;
		this.paymentSettings = paymentSettings;
	}

	/** ponytail: 순번이 아닌 25^10 가지다. 충돌(23505 orders_order_no_key)은 재시도 없이 500 이다(R-22) — 하루 1만 건에서 약 5×10⁻⁷. */
	static String orderNo(LocalDate day) {
		StringBuilder no = new StringBuilder(day.format(DateTimeFormatter.BASIC_ISO_DATE)).append('-');
		for (int i = 0; i < 10; i++) {
			no.append(ORDER_NO_ALPHABET.charAt(RANDOM.nextInt(ORDER_NO_ALPHABET.length())));
		}
		return no.toString();
	}

	@PublicApi
	@GetMapping("/api/shop/checkout")
	@ApiResponse(responseCode = "200", description = "주문서: 장바구니 줄(보기와 같은 status)·상품 합계·배송비·합계·20억 초과·시행 중 약관(종류마다 하나). 주인이 없으면 빈 응답(세션을 만들지 않는다)")
	@ApiResponse(responseCode = "503", description = "결제를 받지 않음(결제 설정이 사용 안 함·키 없음·열 수 없음 — 주인이 있을 때)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	CheckoutView view(@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		CartLines.Owner owner = CartLines.owner(actor, request);
		if (owner == null) {
			return new CheckoutView(List.of(), 0, 0, 0, false, List.of());
		}
		// 결제를 받지 않으면 주문서도 열지 않는다 — 결제 못 할 주문이 재고를 잡지 않게(3-D PD-9, R-13)
		if (paymentSettings.state() != PaymentSettings.State.CONFIGURED) {
			throw new Refused(HttpStatus.SERVICE_UNAVAILABLE, PaymentSettings.OFF);
		}
		long subtotal = 0;
		List<CartLine> items = new ArrayList<>();
		for (CartLines.Line l : CartLines.read(jdbc, json, owner.column(), owner.key())) {
			CartLine line = l.view();
			if (line.lineAmount() != null) {
				subtotal = Math.addExact(subtotal, line.lineAmount());
			}
			items.add(line);
		}
		Shipping shipping = PolicyController.shipping(jdbc);
		long fee = Money.shippingFee(subtotal, shipping.flatFee(), shipping.freeThreshold());
		long total = Math.addExact(subtotal, fee);
		return new CheckoutView(items, subtotal, fee, total, total > Money.MAX_AMOUNT, TermsController.inForce(jdbc));
	}

	@PublicApi
	@PostMapping("/api/shop/orders")
	@ApiResponse(responseCode = "201", description = "주문함(payment_pending). 금액은 서버가 이 트랜잭션에서 정했다. 산 줄은 장바구니에서 빠진다", content = @Content(schema = @Schema(implementation = OrderCreated.class)))
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름(agreed_terms 원소가 UUID 가 아님 등)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음·인증 전 회원(인증 필수 켬)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "장바구니가 비었음(주인 없음 포함)·약관이 바뀜(옛 버전·시행 전·없는 id)·쇼핑몰이 닫힘(유형이 shop 이 아님)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "칸 오류(errors.*, 필수 약관 미동의는 errors.agreed_terms), 또는 detail 문구: 살 수 없는 줄(숨김·판매 중지·단가 불변식 밖·재고 부족 — 상품명)·20억 초과·합계 0원·재고 경합", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "주문이 너무 많음(비회원 IP 당·회원 계정 당 분당 10). Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "503", description = "결제를 받지 않음(결제 설정이 사용 안 함·키 없음·열 수 없음)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> create(@RequestBody OrderInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		Clean clean = clean(in, actor);
		CartLines.Owner owner = CartLines.owner(actor, request);
		// 키 없는 익명은 질의도 셈도 없이 — 세션을 만들지 않는다(C-13, M-6)
		if (owner == null) {
			throw new Refused(HttpStatus.CONFLICT, EMPTY);
		}
		// 한도 셈 앞 — 결제를 받지 않아 막힌 주문은 세지 않는다(3-D 2.7)
		if (paymentSettings.state() != PaymentSettings.State.CONFIGURED) {
			throw new Refused(HttpStatus.SERVICE_UNAVAILABLE, PaymentSettings.OFF);
		}
		if (actor != null && Unverified.blocks(jdbc, actor.id())) {
			throw new Refused(HttpStatus.FORBIDDEN, UNVERIFIED);
		}
		// 칸 검사·주인 없음 뒤, 트랜잭션 앞에 센다 — 트랜잭션 안의 거절(422·409)도 센다(C-15). 회원은 계정 키라 프록시와 무관하다
		RateLimiter.Decision d = actor == null ? limiter.hit("order|" + ClientIp.key(request), limits.orderGuestIp())
				: limiter.hit("order|u:" + actor.id(), limits.orderMember());
		if (!d.allowed()) {
			return ApiErrors.tooMany(d.retryAfterSeconds());
		}
		OrderCreated created;
		try {
			created = tx.execute(status -> place(clean, actor, owner));
		}
		catch (DataAccessException e) {
			if (e instanceof DataIntegrityViolationException v && violates(v, "23514", "product_variants_stock_check")) {
				throw new Refused(HttpStatus.UNPROCESSABLE_ENTITY, STOCK_RACE);
			}
			// CHECK 위반 메시지(Failing row contains …)에 주문자 이메일·전화·주소가 든다 — SQLState·제약 이름만 남기고 원인을 싣지 않는다(C-16)
			PSQLException x = e.getMostSpecificCause() instanceof PSQLException p ? p : null;
			log.error("주문을 만들지 못했습니다: SQLState={} 제약={}", x == null ? null : x.getSQLState(),
					x == null || x.getServerErrorMessage() == null ? null : x.getServerErrorMessage().getConstraint());
			throw new IllegalStateException("주문을 만들지 못했습니다");
		}
		// 커밋 뒤, 비회원만 — 심어 둔 세션으로 남의 주문 뒤를 따라가지 못하게(C-13, 3-B R-19). 장바구니 키 속성은 남는다
		if (actor == null) {
			moveSession(request, created.id());
		}
		return ResponseEntity.status(HttpStatus.CREATED).body(created);
	}

	/**
	 * 새 세션으로 옮기고 grant 에 이 주문을 더한다(3-D PD-12). changeSessionId 는 PRIMARY_ID 를 남겨, 같은 세션으로 동시에 돈 요청이 끝나며 옛 ID 를
	 * 되썼다(3-C R-26 — 20회 중 19회). 옛 세션을 지우면 그 요청의 저장은 0행 갱신이라 되살아나지 않는다(3-D 실측 1). 속성은 지우기 전에 복사한다.
	 * 비회원 조회(OrdersController)도 부른다 — 이미 든 id 는 맨 뒤로 옮긴다(3-F PF-4 — 같은 주문을 여러 번 조회해도 다른 주문을 밀어내지 않게).
	 */
	static void moveSession(HttpServletRequest request, UUID orderId) {
		Map<String, Object> copied = new LinkedHashMap<>();
		HttpSession old = request.getSession(false);
		if (old != null) {
			for (String name : Collections.list(old.getAttributeNames())) {
				copied.put(name, old.getAttribute(name));
			}
			old.invalidate();
		}
		HttpSession fresh = request.getSession(true);
		copied.forEach(fresh::setAttribute);
		ArrayList<UUID> grant = new ArrayList<>();
		if (copied.get(ORDER_GRANT) instanceof List<?> before) {
			for (Object o : before) {
				if (o instanceof UUID u) {
					grant.add(u);
				}
			}
		}
		grant.remove(orderId);
		grant.add(orderId);
		fresh.setAttribute(ORDER_GRANT, new ArrayList<>(grant.subList(Math.max(0, grant.size() - MAX_GRANTS), grant.size())));
	}

	/** 스펙 2.2 1~12. 줄은 잠금 뒤 새 문장으로 읽는다 — 잠금 앞에서 읽은 값으로 쓰면 두 번 누름이 주문 둘이 된다(C-12 ⓑ). */
	private OrderCreated place(Clean c, Actor actor, CartLines.Owner owner) {
		// 같은 장바구니의 담기·병합·둘째 주문이 여기서 줄을 선다 — 줄이 아래 조합 잠금 밖으로 늘지 않는다(C-9 ①). 주인 칸은 Owner 의 상수다
		UUID cart = jdbc.sql("SELECT id FROM carts WHERE " + owner.column() + " = ? FOR UPDATE")
			.param(owner.key())
			.query(UUID.class)
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.CONFLICT, EMPTY));
		if (!"shop".equals(jdbc.sql(SHOP_OPEN).query(String.class).optional().orElse(null))) {
			throw new Refused(HttpStatus.CONFLICT, CLOSED);
		}
		jdbc.sql(LOCK_PRODUCTS).param(cart).query(UUID.class).list();
		jdbc.sql(LOCK_VARIANTS).param(cart).query(UUID.class).list();
		List<Line> lines = CartLines.read(jdbc, json, "id", cart);
		if (lines.isEmpty()) {
			throw new Refused(HttpStatus.CONFLICT, EMPTY);
		}
		List<String> bad = lines.stream().filter(l -> !l.status().equals("ok")).map(CheckoutController::why).toList();
		if (!bad.isEmpty()) {
			throw new Refused(HttpStatus.UNPROCESSABLE_ENTITY, "구매할 수 없는 상품이 있습니다: "
					+ String.join(", ", bad.subList(0, Math.min(3, bad.size()))) + (bad.size() > 3 ? " 외 " + (bad.size() - 3) + "개" : ""));
		}
		List<Long> amounts = new ArrayList<>();
		long subtotal = 0;
		for (Line l : lines) {
			long amount = Math.multiplyExact(l.unitPrice(), l.quantity());
			amounts.add(amount);
			subtotal = Math.addExact(subtotal, amount);
		}
		Shipping shipping = PolicyController.shipping(jdbc);
		long fee = Money.shippingFee(subtotal, shipping.flatFee(), shipping.freeThreshold());
		long total = Math.addExact(subtotal, fee);
		// 상한 검사는 이것 하나다 — 상품 합계·품목 금액·합계가 모두 integer 칸 안에 든다(C-2)
		if (total > Money.MAX_AMOUNT) {
			throw new Refused(HttpStatus.UNPROCESSABLE_ENTITY, OVER_LIMIT);
		}
		// 1~99원은 PG 가 거절하고 만료가 닫는다 — 코어에 PG 최소 금액을 두지 않는다(3-D R-4)
		if (total == 0) {
			throw new Refused(HttpStatus.UNPROCESSABLE_ENTITY, ZERO);
		}
		List<Long> shares = Money.apportion(amounts, 0);
		// 약관(C-20 ⑤): 제출 ⊆ 시행 중(옛 버전·시행 전·없는 id 는 409), 시행 중 필수 ⊆ 제출(422)
		List<TermsChoice> live = TermsController.inForce(jdbc);
		if (!live.stream().map(TermsChoice::id).collect(Collectors.toSet()).containsAll(c.agreedTerms())) {
			throw new Refused(HttpStatus.CONFLICT, TERMS_CHANGED);
		}
		if (!c.agreedTerms().containsAll(live.stream().filter(TermsChoice::isRequired).map(TermsChoice::id).toList())) {
			throw new FieldErrors(Map.of("agreed_terms", "필수 약관에 동의해 주세요"));
		}
		String no = orderNo(LocalDate.now());
		UUID id = jdbc.sql(INSERT_ORDER)
			.params(no, actor == null ? null : actor.id(), OrderStatus.PAYMENT_PENDING.code(), subtotal, 0L, fee, total,
					c.ordererEmail(), c.ordererPhone(), c.receiverName(), c.receiverPhone(), c.postcode(), c.address1(),
					c.address2(), c.deliveryMemo())
			.query(UUID.class)
			.single();
		int n = lines.size();
		UUID[] products = new UUID[n];
		UUID[] variants = new UUID[n];
		UUID[] bought = new UUID[n];
		String[] names = new String[n];
		String[] labels = new String[n];
		String[] skus = new String[n];
		int[] prices = new int[n];
		int[] quantities = new int[n];
		int[] discounts = new int[n];
		for (int i = 0; i < n; i++) {
			Line l = lines.get(i);
			products[i] = l.productId();
			variants[i] = l.variantId();
			bought[i] = l.id();
			names[i] = l.productName();
			// 옵션 없는 조합은 빈 글자다 — 화면의 「옵션 없음」은 스냅샷이 아니다(계획 자리 가정 정정 1)
			labels[i] = l.optionValues().isEmpty() ? "" : l.optionLabel();
			skus[i] = l.sku();
			prices[i] = Math.toIntExact(l.unitPrice());
			quantities[i] = l.quantity();
			discounts[i] = Math.toIntExact(shares.get(i));
		}
		jdbc.sql(INSERT_ITEMS).params(id, products, variants, names, labels, skus, prices, quantities, discounts).update();
		if (!c.agreedTerms().isEmpty()) {
			jdbc.sql(INSERT_AGREEMENTS).params(id, c.agreedTerms().toArray(UUID[]::new)).update();
		}
		jdbc.sql(TAKE_STOCK).params(variants, quantities).update();
		// 읽은 줄만 지우고 장바구니 행은 남긴다
		jdbc.sql(CLEAR_BOUGHT).param(bought).update();
		return new OrderCreated(id, no, subtotal, 0, fee, total);
	}

	/** 「이름」(라벨) 상태 — 옵션 없는 줄은 라벨을 뺀다. 이름·라벨은 DB 값이다(요청 값을 섞지 않는다). */
	private static String why(Line l) {
		String state = l.status().equals("unavailable") ? "판매하지 않음" : l.stock() == 0 ? "품절" : "재고 " + l.stock() + "개";
		return "「" + l.productName() + "」" + (l.optionValues().isEmpty() ? "" : "(" + l.optionLabel() + ")") + " " + state;
	}

	/** 칸 검사(C-10) — 글자 칸은 앞뒤를 떼고 NFC 로 맞춘 값으로 판정·저장한다. 오류는 한 번에 모은다. */
	private Clean clean(OrderInput in, Actor actor) {
		Map<String, String> errors = new HashMap<>();
		String email = actor == null ? null : actor.email();
		if (actor == null) {
			emailCheck.error(in.ordererEmail()).ifPresent(m -> errors.put("orderer_email", m));
			if (!errors.containsKey("orderer_email")) {
				email = EmailCheck.normalize(in.ordererEmail());
			}
		}
		String ordererPhone = phone(in.ordererPhone(), "orderer_phone", errors);
		String receiverPhone = phone(in.receiverPhone(), "receiver_phone", errors);
		String name = Options.nfc(in.receiverName());
		SiteName.error(name, 100).ifPresent(m -> errors.put("receiver_name", m));
		String postcode = Options.nfc(in.postcode());
		// 글자로 둔다 — 앞자리 0 이 남는다(R-7)
		if (!POSTCODE_FORM.matcher(postcode).matches()) {
			errors.put("postcode", POSTCODE);
		}
		String address1 = Options.nfc(in.address1());
		SiteName.error(address1, 200).ifPresent(m -> errors.put("address1", m));
		String address2 = Options.nfc(in.address2());
		SiteName.optionalError(address2, 200).ifPresent(m -> errors.put("address2", m));
		String memo = Options.nfc(in.deliveryMemo());
		SiteName.optionalError(memo, 200).ifPresent(m -> errors.put("delivery_memo", m));
		List<UUID> agreed = in.agreedTerms() == null ? List.of() : in.agreedTerms();
		if (agreed.size() > MAX_TERMS) {
			errors.put("agreed_terms", "약관은 50개까지 보낼 수 있습니다");
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		return new Clean(email, ordererPhone, name, receiverPhone, postcode, address1, SiteName.optional(address2),
				SiteName.optional(memo), new LinkedHashSet<>(agreed));
	}

	/** 숫자와 - 만(국내 배송 — + 없음), 숫자 8~15개, 20자 이하(R-7). 저장은 숫자만이다 — 3-F 비회원 조회가 그대로 견준다(M-1). */
	static String phone(String raw, String field, Map<String, String> errors) {
		String v = Options.nfc(raw);
		long digits = v.chars().filter(ch -> ch != '-').count();
		if (!PHONE_FORM.matcher(v).matches() || digits < 8 || digits > 15) {
			errors.put(field, PHONE);
			return null;
		}
		return v.replace("-", "");
	}

	/** TermsController.violates 와 같은 몸. */
	private static boolean violates(DataIntegrityViolationException e, String state, String constraint) {
		return e.getMostSpecificCause() instanceof PSQLException x && state.equals(x.getSQLState())
				&& x.getServerErrorMessage() != null && constraint.equals(x.getServerErrorMessage().getConstraint());
	}
}
