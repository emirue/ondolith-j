package dev.ondolithj.commerce.payment;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.TestShop;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import dev.ondolithj.commerce.payment.PaymentGateway.Outcome;
import dev.ondolithj.commerce.payment.PaymentGateway.PgState;
import fixture.payment.FakeGateway;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.test.util.AopTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 결제 목록 A-508·PG 결과로 반영·웹훅 이력 A-603(3-E 스펙 PE-17~22, 2.5, P3E-7·8·9). 가짜 PG 가 조회 결과를 정하고 횟수를 센다 — 바깥 망을 부르지
 * 않는다. 행은 SQL 이고, 「오늘」은 처리기 시계를 고정해 정한다(행 시각은 DB 시계). 두 만료의 1분 타이머는 기동 뒤 멈춘다. 경쟁은 원시 연결의
 * 잠금과 pg_locks 로 차례를 정한다. 이 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다.
 */
class ReconcileApiTest {

	static final String PAYMENTS = "/api/admin/shop/payments";

	static final String WEBHOOKS = "/api/admin/shop/webhooks";

	static final String NOTHING = "반영할 것이 없습니다";

	static final String LOOKUP_FAILED = "결제사 조회에 실패했습니다";

	static final String ALPHABET = "34679ACDEFGHJKMNPQRTUVWXY";

	static final SecureRandom RANDOM = new SecureRandom();

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper JSON = JsonMapper.builder().build();

	/** 2026-12-12 12:00 서울 — 「오늘」. */
	static final Instant DAY = Instant.parse("2026-12-12T03:00:00Z");

	static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

	static AuthFixture f;

	static ReconcileController controller;

	/** 기동 직후 처리기 시계의 zone. */
	static ZoneId wired;

	/** superuser·시드 operator·editor(payment.* 없음)·payment.view 만·order.update 만. */
	static TestHttp admin;

	static TestHttp operator;

	static TestHttp editor;

	static TestHttp viewer;

	static TestHttp updater;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 질의 수를 세려고 pg_stat_statements 를 올린다(OrdersApiTest 와 같다)
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		f.startShop(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		f.sql("CREATE EXTENSION pg_stat_statements");
		// 자동 구매확정 회차의 고르기도 refunds 를 읽는다 — 질의 수 셈에 섞이지 않게 멈춘다(commerce.order 의 package-private 이라 이름으로)
		f.ctx.getBean("autoConfirm", DisposableBean.class).destroy();
		// 메서드 보안(@AdminPermission)이 프록시를 씌운다 — 시계·예산은 대상 객체의 칸이다
		controller = AopTestUtils.getUltimateTargetObject(f.ctx.getBean(ReconcileController.class));
		// 시험마다 고정 시계로 바꾸기 전, 운영 배선의 시간대(GAP_34)
		wired = controller.clock.getZone();
		f.ctx.getBean(PaymentExpiry.class).destroy();
		f.ctx.getBean(DepositExpiry.class).destroy();
		// @AdminPermission 은 admin.access 와 그 권한을 함께 요구한다
		for (String[] role : List.of(new String[] { "p3e_viewer", "payment.view" }, new String[] { "p3e_updater", "order.update" })) {
			f.sql("INSERT INTO roles (key, name) VALUES (?, '시험')", role[0]);
			f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
					+ "WHERE r.key = ? AND p.key IN ('admin.access', ?)", role[0], role[1]);
		}
		admin = login("admin");
		operator = login("operator");
		editor = login("editor");
		viewer = login("p3e_viewer");
		updater = login("p3e_updater");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@BeforeEach
	void configured() throws SQLException {
		FakeGateway.reset();
		FakeGateway.configure(f);
		controller.clock = Clock.fixed(DAY, SEOUL);
	}

	@AfterEach
	void clear() throws SQLException {
		controller.budget = Duration.ofSeconds(20);
		f.sql("TRUNCATE orders, order_items, order_agreements, payments, carts, products, categories CASCADE");
	}

	static TestHttp login(String role) throws Exception {
		String email = "p3e-r" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, role);
		return f.loginAs(email);
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	record Row(UUID order, String no, long total, UUID payment, String key) {
	}

	static OffsetDateTime kst(String local) {
		return OffsetDateTime.parse(local + "+09:00");
	}

	static OffsetDateTime ago(int minutes) {
		return OffsetDateTime.now().minusMinutes(minutes);
	}

	static UUID variant(int stock) throws SQLException {
		UUID p = ProductsApiTest.product(f, "p3e-r" + SEQ.incrementAndGet(), 1000, true);
		f.sql("UPDATE product_variants SET stock = ? WHERE product_id = ?", stock, p);
		return UUID.fromString(one("SELECT id FROM product_variants WHERE product_id = ?", p));
	}

	/** SQL 로 주문(상태 orderStatus, 품목은 조합·수량 짝)과 결제 하나. 시각은 둘 다 created, 원문은 raw(null 가능). */
	static Row row(String orderStatus, String status, String kind, OffsetDateTime created, String raw, Object... variantQuantity)
			throws SQLException {
		StringBuilder no = new StringBuilder("20261212-");
		for (int i = 0; i < 10; i++) {
			no.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
		}
		int total = variantQuantity.length == 0 ? 1000 : 0;
		for (int i = 1; i < variantQuantity.length; i += 2) {
			total += 1000 * (Integer) variantQuantity[i];
		}
		UUID id = UUID.fromString(one("INSERT INTO orders (order_no, status, subtotal_amount, discount_amount, shipping_fee, total_amount, "
				+ "orderer_email, orderer_phone, receiver_name, receiver_phone, postcode, address1, created_at) VALUES "
				+ "(?, ?, ?, 0, 0, ?, 'p3e-order@ondolith.test', '01000000000', '시험 손님', '01000000000', '01234', '시험시 시험로 1', ?) "
				+ "RETURNING id", no.toString(), orderStatus, total, total, created));
		for (int i = 0; i < variantQuantity.length; i += 2) {
			f.sql("INSERT INTO order_items (order_id, product_id, variant_id, product_name, option_label, unit_price, quantity, "
					+ "discount_amount) SELECT ?, product_id, id, '시험 상품', '', 1000, ?, 0 FROM product_variants WHERE id = ?", id,
					variantQuantity[i + 1], variantQuantity[i]);
		}
		String key = "tpay-FAKE-r" + SEQ.incrementAndGet();
		UUID pay = UUID.fromString(one("INSERT INTO payments (order_id, kind, status, pg, payment_key, amount, raw_response, approved_at, "
				+ "secret, created_at) VALUES (?, ?, ?, 'toss', ?, ?, ?::jsonb, CASE WHEN ? = 'approved' THEN ?::timestamptz END, "
				+ "'fake-secret-0001', ?) RETURNING id", id, kind, status, key, total, raw, status, created, created));
		return new Row(id, no.toString(), total, pay, key);
	}

	/** 결과 불명(payment_pending + pending, 41분). */
	static Row pending(String raw, Object... variantQuantity) throws SQLException {
		return row("payment_pending", "pending", "order", ago(41), raw, variantQuantity);
	}

	static Outcome.Done done(Row r, PgState state) {
		return FakeGateway.done(r.key(), r.no(), r.total(), state);
	}

	/** 토스 status 글자를 어댑터의 접기(TossGateway.state)로 — 그 접기의 변이가 이 시험까지 닿는다. */
	static Outcome.Done status(Row r, String status) {
		return FakeGateway.done(r.key(), r.no(), r.total(), TossGateway.state(status), status, false);
	}

	static JsonNode ok(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return JSON.readTree(r.body());
	}

	static JsonNode list(TestHttp http, String query) throws Exception {
		return ok(http.get(PAYMENTS + query));
	}

	static void refused(HttpResponse<String> r, int status, String detail) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
		assertThat(JSON.readTree(r.body()).get("detail").asString()).isEqualTo(detail);
	}

	static void fieldError(HttpResponse<String> r, String field) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
		assertThat(JSON.readTree(r.body()).get("errors").propertyNames()).as(r.body()).containsExactly(field);
	}

	static JsonNode item(JsonNode list, Row r) {
		for (JsonNode n : list.get("items")) {
			if (n.get("payment_id").asString().equals(r.payment().toString())) {
				return n;
			}
		}
		throw new AssertionError("행 없음: " + r.payment());
	}

	static List<String> ids(JsonNode list) {
		List<String> out = new ArrayList<>();
		list.get("items").forEach(n -> out.add(n.get("payment_id").asString()));
		return out;
	}

	static HttpResponse<String> resolve(TestHttp http, Row r) throws Exception {
		return http.post(PAYMENTS + "/" + r.payment() + "/resolve", "");
	}

	static String result(HttpResponse<String> r) {
		return ok(r).get("result").asString();
	}

	static String state(Row r) throws SQLException {
		return one("SELECT o.status || '|' || p.status FROM orders o JOIN payments p ON p.order_id = o.id WHERE p.id = ?", r.payment());
	}

	static long logs(Row r) throws SQLException {
		return Long.parseLong(one("SELECT count(*) FROM operation_logs WHERE action = 'payment.resolve' AND target_id = ?",
				r.payment().toString()));
	}

	static int stock(UUID variant) throws SQLException {
		return Integer.parseInt(one("SELECT stock FROM product_variants WHERE id = ?", variant));
	}

	static void webhook(Row r, String eventId, String status, String outcome, String payload, OffsetDateTime created)
			throws SQLException {
		f.sql("INSERT INTO webhook_events (pg, event_id, event_type, order_id, payment_id, status, outcome, payload, created_at) "
				+ "VALUES ('toss', ?, 'PAYMENT_STATUS_CHANGED', ?, ?, ?, ?, ?::jsonb, ?)", eventId, r.order(), r.payment(), status,
				outcome, payload, created);
	}

	static Connection hold() throws SQLException {
		Connection c = f.db();
		c.createStatement().execute("SET lock_timeout = '20s'");
		c.setAutoCommit(false);
		return c;
	}

	static void run(Connection c, String sql, Object... params) throws SQLException {
		try (PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			s.execute();
		}
	}

	// ── P3E-7 결제 목록 ────────────────────────────────────────────────────────────────────

	@Test
	void P3E_7_기본은_오늘까지_7일_31일_통과_32일_from_뒤집힘_422_to_만이면_7일_전() throws Exception {
		Row first = row("paid", "approved", "order", kst("2026-12-05T00:00:00"), null);
		Row last = row("paid", "approved", "order", kst("2026-12-12T23:59:59"), null);
		row("paid", "approved", "order", kst("2026-12-04T23:59:59"), null);
		JsonNode d = list(admin, "");
		assertThat(List.of(d.get("from").asString(), d.get("to").asString(), d.get("page").asString(), d.get("has_next").asString()))
			.containsExactly("2026-12-05", "2026-12-12", "0", "false");
		assertThat(ids(d)).containsExactly(last.payment().toString(), first.payment().toString());
		assertThat(list(admin, "?from=2026-11-01&to=2026-12-02").get("to").asString()).isEqualTo("2026-12-02");
		fieldError(admin.get(PAYMENTS + "?from=2026-11-01&to=2026-12-03"), "to");
		fieldError(admin.get(PAYMENTS + "?from=2026-12-10&to=2026-12-01"), "from");
		JsonNode toOnly = list(admin, "?to=2026-12-05");
		assertThat(List.of(toOnly.get("from").asString(), toOnly.get("to").asString())).containsExactly("2026-11-28", "2026-12-05");
		JsonNode fromOnly = list(admin, "?from=2026-12-01");
		assertThat(List.of(fromOnly.get("from").asString(), fromOnly.get("to").asString())).containsExactly("2026-12-01", "2026-12-12");
		fieldError(admin.get(PAYMENTS + "?from=2026-1-1"), "from");
		fieldError(admin.get(PAYMENTS + "?to=12/05/2026"), "to");
		fieldError(admin.get(PAYMENTS + "?status=done"), "status");
		assertThat(ids(list(admin, "?status=pending"))).isEmpty();
	}

	@Test
	void P3E_7_기간_밖_pending_이_맨_앞() throws Exception {
		Row old = row("payment_pending", "pending", "order", kst("2026-11-01T10:00:00"), null);
		Row approved = row("paid", "approved", "order", kst("2026-12-10T10:00:00"), null);
		Row failed = row("payment_failed", "failed", "order", kst("2026-12-11T10:00:00"), null);
		assertThat(ids(list(admin, ""))).containsExactly(old.payment().toString(), failed.payment().toString(),
				approved.payment().toString());
		assertThat(ids(list(admin, "?status=pending"))).containsExactly(old.payment().toString());
	}

	@Test
	void P3E_7_45행은_20_20_5_이고_다음_쪽_표지() throws Exception {
		for (int i = 0; i < 45; i++) {
			row("paid", "approved", "order", kst("2026-12-10T10:00:00").plusMinutes(i), null);
		}
		List<String> seen = new ArrayList<>();
		List<Integer> sizes = new ArrayList<>();
		List<Boolean> next = new ArrayList<>();
		for (int page = 0; page < 3; page++) {
			JsonNode d = list(admin, "?page=" + page);
			assertThat(d.get("page").asInt()).isEqualTo(page);
			sizes.add(d.get("items").size());
			next.add(d.get("has_next").asBoolean());
			seen.addAll(ids(d));
		}
		assertThat(sizes).containsExactly(20, 20, 5);
		assertThat(next).containsExactly(true, true, false);
		assertThat(seen).hasSize(45).doesNotHaveDuplicates();
		assertThat(FakeGateway.LOOKUPS.get()).isEqualTo(45);
	}

	/** 3-D 트랜잭션 3 이 남긴 꼴: 결제 pending + 저장 원문 DONE. PG 가 닿지 않아도 recorded_status 가 그 흔적을 보인다. */
	@Test
	void P3E_7_기록_실패_꼴은_paid_not_recorded_resolvable() throws Exception {
		Row r = row("payment_pending", "pending", "order", ago(5), "{\"status\":\"DONE\",\"totalAmount\":1000}");
		FakeGateway.onLookup = k -> done(r, PgState.APPROVED);
		JsonNode n = item(list(admin, ""), r);
		assertThat(List.of(n.get("diff").asString(), n.get("resolvable").asString(), n.get("recorded_status").asString(),
				n.get("pg_status").asString(), n.get("pg_amount").asString(), n.get("status").asString(), n.get("order_status").asString(),
				n.get("kind").asString(), n.get("amount").asString(), n.get("order_no").asString()))
			.containsExactly("paid_not_recorded", "true", "DONE", "DONE", "1000", "pending", "payment_pending", "order", "1000", r.no());
		FakeGateway.onLookup = k -> new Outcome.Unknown("fake");
		JsonNode failed = item(list(admin, ""), r);
		assertThat(List.of(failed.get("diff").asString(), failed.get("recorded_status").asString())).containsExactly("lookup_failed",
				"DONE");
		assertThat(failed.get("pg_status").isNull()).isTrue();
		assertThat(failed.get("pg_amount").isNull()).isTrue();
	}

	static final String KEY = "tpay-FAKE-cell";

	static final String NO = "20261212-3467934679";

	static Outcome.Done cell(PgState state) {
		return FakeGateway.done(KEY, NO, 1000, state);
	}

	static Arguments a(String name, String status, String orderStatus, Outcome lookup, String diff, boolean resolvable) {
		return Arguments.of(name, status, orderStatus, lookup, "order", null, true, diff, resolvable);
	}

	/** 2.5 차이 표 스물넷 칸 + 표 밖 낱말. ⓡ 는 kind order·우리 pending 에서만. */
	static Stream<Arguments> cells() {
		Outcome notFound = new Outcome.NotFound();
		return Stream.of(a("pp 승인", "pending", "payment_pending", cell(PgState.APPROVED), "paid_not_recorded", true),
				a("pp 입금 대기", "pending", "payment_pending", cell(PgState.WAITING), "pg_waiting", true),
				a("pp 실패", "pending", "payment_pending", cell(PgState.FAILED), "pg_failed", true),
				a("pp 전액 취소", "pending", "payment_pending", cell(PgState.CANCELLED), "pg_cancelled", true),
				a("pp 정하지 못함", "pending", "payment_pending", cell(PgState.PENDING), "pg_pending", false),
				a("pp 없음", "pending", "payment_pending", notFound, "pg_not_found", true),
				a("ad 승인", "pending", "awaiting_deposit", cell(PgState.APPROVED), "paid_not_recorded", true),
				a("ad 입금 대기", "pending", "awaiting_deposit", cell(PgState.WAITING), "match", false),
				a("ad 실패", "pending", "awaiting_deposit", cell(PgState.FAILED), "pg_failed", true),
				a("ad 전액 취소", "pending", "awaiting_deposit", cell(PgState.CANCELLED), "pg_cancelled", true),
				a("ad 정하지 못함", "pending", "awaiting_deposit", cell(PgState.PENDING), "pg_pending", false),
				a("ad 없음", "pending", "awaiting_deposit", notFound, "pg_not_found", false),
				a("approved 승인", "approved", "paid", cell(PgState.APPROVED), "match", false),
				a("approved 입금 대기", "approved", "paid", cell(PgState.WAITING), "approved_not_done", false),
				a("approved 실패", "approved", "paid", cell(PgState.FAILED), "approved_not_done", false),
				a("approved 전액 취소", "approved", "paid", cell(PgState.CANCELLED), "approved_not_done", false),
				a("approved 정하지 못함", "approved", "paid", cell(PgState.PENDING), "pg_pending", false),
				a("approved 없음", "approved", "paid", notFound, "approved_not_done", false),
				a("failed 승인", "failed", "payment_failed", cell(PgState.APPROVED), "failed_but_done", false),
				a("failed 입금 대기", "failed", "payment_failed", cell(PgState.WAITING), "match", false),
				a("failed 실패", "failed", "payment_failed", cell(PgState.FAILED), "match", false),
				a("failed 전액 취소", "failed", "payment_failed", cell(PgState.CANCELLED), "match", false),
				a("failed 정하지 못함", "failed", "payment_failed", cell(PgState.PENDING), "pg_pending", false),
				a("failed 없음", "failed", "payment_failed", notFound, "match", false),
				a("pending 같은 키 다른 주문번호", "pending", "payment_pending",
						FakeGateway.done(KEY, "20261212-AAAAAAAAAA", 1000, PgState.APPROVED), "other_order", true),
				a("failed 같은 키 다른 주문번호", "failed", "payment_failed",
						FakeGateway.done(KEY, "20261212-AAAAAAAAAA", 1000, PgState.APPROVED), "other_order", false),
				a("다른 키 다른 주문번호", "pending", "payment_pending",
						FakeGateway.done("tpay-FAKE-other", "20261212-AAAAAAAAAA", 1000, PgState.APPROVED), "lookup_failed", false),
				a("승인 금액 다름", "pending", "payment_pending", FakeGateway.done(KEY, NO, 999, PgState.APPROVED), "amount_mismatch", false),
				a("입금 대기 금액 다름", "pending", "awaiting_deposit", FakeGateway.done(KEY, NO, 999, PgState.WAITING), "amount_mismatch",
						false),
				a("조회 불명", "pending", "payment_pending", new Outcome.Unknown("fake"), "lookup_failed", false),
				a("조회 거절", "pending", "payment_pending", new Outcome.Declined("FAKE"), "lookup_failed", false),
				a("키 거부", "pending", "payment_pending", new Outcome.BadKey("FAKE"), "bad_key", false),
				a("조회하지 않음", "pending", "payment_pending", null, "not_checked", false),
				Arguments.of("교환차액은 반영 밖", "pending", "payment_pending", cell(PgState.APPROVED), "exchange_diff", null, true,
						"paid_not_recorded", false),
				Arguments.of("없음 + 저장 원문 상태", "pending", "payment_pending", notFound, "order", "DONE", true, "pg_not_found", false),
				Arguments.of("없음 + 40분 전", "pending", "payment_pending", notFound, "order", null, false, "pg_not_found", false));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("cells")
	void P3E_7_차이_표의_칸마다(String name, String status, String orderStatus, Outcome lookup, String kind, String recorded, boolean aged,
			String diff, boolean resolvable) {
		String got = ReconcileController.diff(status, orderStatus, NO, KEY, 1000, 0, 0, lookup);
		assertThat(got).isEqualTo(diff);
		assertThat(ReconcileController.resolvable(kind, status, got, orderStatus, recorded, aged)).isEqualTo(resolvable);
	}

	// ── P3G-20 승인 결제의 잔액 판정(3-G Ruling 3, PG-23) ─────────────────────────────────

	/** d(PG 를 지난 done 합)·sent·PG 잔액 → 차이. 잔액이 총액·0·그 사이면 가짜 상태는 DONE·CANCELED·PARTIAL_CANCELED 다. */
	static Stream<Arguments> balances() {
		return Stream.of(Arguments.of(0L, 0L, 1000L, "match"), Arguments.of(300L, 0L, 700L, "match"), Arguments.of(0L, 300L, 1000L, "refund_sent"),
				Arguments.of(0L, 300L, 700L, "refund_unrecorded"), Arguments.of(0L, 0L, 600L, "refund_mismatch"),
				Arguments.of(1000L, 0L, 0L, "match"));
	}

	@ParameterizedTest(name = "d {0} sent {1} 잔액 {2} → {3}")
	@MethodSource("balances")
	void P3G_20_승인_결제_잔액_판정(long d, long sent, long balance, String diff) {
		assertThat(ReconcileController.diff("approved", "paid", NO, KEY, 1000, d, sent, FakeGateway.balance(KEY, NO, 1000, balance)))
			.isEqualTo(diff);
	}

	@Test
	void PG_FAILED_는_approved_not_done_그대로() {
		Outcome failed = new Outcome.Done(new PaymentGateway.PgPayment(KEY, NO, PgState.FAILED, 1000, null, "{}", false, 1000L));
		assertThat(ReconcileController.diff("approved", "paid", NO, KEY, 1000, 0, 0, failed)).isEqualTo("approved_not_done");
	}

	/** 목록 경로: d 는 direct 를 뺀 done 합, sent 는 보내는 중 합(부질의 둘). */
	@Test
	void P3G_20_direct_로_닫힌_건이_있어도_match() throws Exception {
		Row closed = row("paid", "approved", "order", kst("2026-12-10T10:00:00"), null);
		Row sent = row("paid", "approved", "order", kst("2026-12-10T11:00:00"), null);
		Row unrecorded = row("paid", "approved", "order", kst("2026-12-10T12:00:00"), null);
		RefundFixture.refund(f, closed.order(), closed.payment(), "done", "pg", 200);
		RefundFixture.refund(f, closed.order(), closed.payment(), "done", "direct", 300);
		RefundFixture.refund(f, closed.order(), closed.payment(), "rejected", null, 100);
		RefundFixture.refund(f, sent.order(), sent.payment(), "sent", null, 400);
		RefundFixture.refund(f, unrecorded.order(), unrecorded.payment(), "sent", null, 400);
		Map<String, Outcome> pg = Map.of(closed.key(), FakeGateway.balance(closed.key(), closed.no(), 1000, 800), sent.key(),
				FakeGateway.balance(sent.key(), sent.no(), 1000, 1000), unrecorded.key(),
				FakeGateway.balance(unrecorded.key(), unrecorded.no(), 1000, 600));
		FakeGateway.onLookup = pg::get;
		JsonNode d = list(admin, "");
		assertThat(List.of(item(d, closed).get("diff").asString(), item(d, sent).get("diff").asString(),
				item(d, unrecorded).get("diff").asString())).containsExactly("match", "refund_sent", "refund_unrecorded");
		assertThat(List.of(item(d, closed).get("resolvable").asBoolean(), item(d, sent).get("resolvable").asBoolean())).containsOnly(false);
	}

	/** 앱이 보낸 질의 중 like 에 맞는 것의 호출 수(OrdersApiTest.reads 와 같은 몸). */
	static long reads(String like) throws SQLException {
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT coalesce(sum(calls), 0) FROM pg_stat_statements "
						+ "WHERE query ILIKE ? AND query NOT ILIKE '%pg_stat_statements%'")) {
			s.setString(1, like);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getLong(1);
			}
		}
	}

	/** 목록 한 번이 refunds 를 읽는 문장 수. */
	static long refundReads() throws Exception {
		long before = reads("%FROM refunds%");
		list(admin, "");
		return reads("%FROM refunds%") - before;
	}

	@Test
	void P3G_20_목록_질의_수는_1행과_20행이_같다() throws Exception {
		Row first = row("paid", "approved", "order", kst("2026-12-10T10:00:00"), null);
		RefundFixture.refund(f, first.order(), first.payment(), "done", "pg", 100);
		long once = refundReads();
		assertThat(once).isEqualTo(1);
		for (int i = 0; i < 19; i++) {
			Row r = row("paid", "approved", "order", kst("2026-12-10T11:00:00").plusMinutes(i), null);
			RefundFixture.refund(f, r.order(), r.payment(), "sent", null, 100);
		}
		assertThat(list(admin, "").get("items")).hasSize(20);
		assertThat(refundReads()).isEqualTo(once);
	}

	/** 14절 I-1: 주문 payment_pending·저장 원문 상태 없음·결제 행 41분이 모두 참일 때만. */
	@Test
	void P3E_7_pg_not_found_의_resolvable_은_payment_pending_원문_상태_없음_41분만() throws Exception {
		Row yes = row("payment_pending", "pending", "order", ago(41), null);
		Row young = row("payment_pending", "pending", "order", ago(39), null);
		Row waiting = row("awaiting_deposit", "pending", "order", ago(41), null);
		Row recorded = row("payment_pending", "pending", "order", ago(41), "{\"status\":\"DONE\"}");
		JsonNode d = list(admin, "");
		for (Row r : List.of(yes, young, waiting, recorded)) {
			assertThat(item(d, r).get("diff").asString()).isEqualTo("pg_not_found");
		}
		assertThat(List.of(yes, young, waiting, recorded).stream().map(r -> item(d, r).get("resolvable").asBoolean()).toList())
			.containsExactly(true, false, false, false);
	}

	@Test
	void P3E_7_pg_pending_의_pg_status_는_조회_원문_글자() throws Exception {
		Row partial = pending(null);
		Row progress = pending(null);
		FakeGateway.onLookup = k -> k.equals(partial.key()) ? status(partial, "PARTIAL_CANCELED") : status(progress, "IN_PROGRESS");
		JsonNode d = list(admin, "");
		assertThat(List.of(item(d, partial).get("diff").asString(), item(d, partial).get("pg_status").asString(),
				item(d, progress).get("diff").asString(), item(d, progress).get("pg_status").asString()))
			.containsExactly("pg_pending", "PARTIAL_CANCELED", "pg_pending", "IN_PROGRESS");
		assertThat(item(d, partial).get("resolvable").asBoolean()).isFalse();
	}

	@Test
	void P3E_7_BadKey_뒤_행은_not_checked_이고_조회_0() throws Exception {
		Row newest = row("paid", "approved", "order", kst("2026-12-11T10:00:00"), null);
		Row bad = row("paid", "approved", "order", kst("2026-12-10T10:00:00"), null);
		Row oldest = row("paid", "approved", "order", kst("2026-12-09T10:00:00"), null);
		FakeGateway.onLookup = k -> k.equals(bad.key()) ? new Outcome.BadKey("FAKE_KEY") : done(newest, PgState.APPROVED);
		JsonNode d = list(admin, "");
		assertThat(List.of(item(d, newest).get("diff").asString(), item(d, bad).get("diff").asString(),
				item(d, oldest).get("diff").asString())).containsExactly("match", "bad_key", "not_checked");
		assertThat(FakeGateway.LOOKUP_KEYS).containsExactly(newest.key(), bad.key());
	}

	/** 4-B PB-6: 목록의 조회는 하나에 5초다 — 예산 20초와 합쳐 CloudFront 기본 응답 시한 30초 안이다(원문 8.9). */
	@Test
	void P4B_6_목록의_조회_시한은_5초이고_예산과_합쳐_25초_이하() throws Exception {
		row("paid", "approved", "order", kst("2026-12-11T10:00:00"), null);
		row("paid", "approved", "order", kst("2026-12-10T10:00:00"), null);
		list(admin, "");
		assertThat(FakeGateway.LOOKUP_LIMITS).hasSize(2).containsOnly(Duration.ofSeconds(5));
		assertThat(controller.budget.plus(FakeGateway.LOOKUP_LIMITS.getFirst())).isLessThanOrEqualTo(Duration.ofSeconds(25));
	}

	@Test
	void P3E_7_예산을_넘으면_뒤_행은_not_checked() throws Exception {
		Row newest = row("paid", "approved", "order", kst("2026-12-11T10:00:00"), null);
		Row middle = row("paid", "approved", "order", kst("2026-12-10T10:00:00"), null);
		Row oldest = row("paid", "approved", "order", kst("2026-12-09T10:00:00"), null);
		controller.budget = Duration.ofMillis(100);
		// 가짜 조회 지연(예산을 넘기는 것이 목적 — 차례를 sleep 에 기대지 않는다)
		FakeGateway.onLookup = k -> {
			try {
				Thread.sleep(300);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			return done(newest, PgState.APPROVED);
		};
		JsonNode d = list(admin, "");
		assertThat(List.of(item(d, newest).get("diff").asString(), item(d, middle).get("diff").asString(),
				item(d, oldest).get("diff").asString())).containsExactly("match", "not_checked", "not_checked");
		assertThat(FakeGateway.LOOKUPS.get()).isEqualTo(1);
	}

	@Test
	void P3E_7_결제_사용_안_함이면_조회_0_모두_not_checked() throws Exception {
		Row a = pending(null);
		Row b = row("paid", "approved", "order", kst("2026-12-10T10:00:00"), null);
		f.sql("DELETE FROM settings WHERE key = 'payment.provider'");
		JsonNode d = list(admin, "");
		assertThat(List.of(item(d, a).get("diff").asString(), item(d, b).get("diff").asString())).containsExactly("not_checked",
				"not_checked");
		assertThat(item(d, a).get("resolvable").asBoolean()).isFalse();
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
	}

	/** PE-17: 관리자마다 분당. 넘으면 429·조회 0, 다른 관리자는 따로 센다. 반영도 같은 한도에 센다. */
	@Test
	void P3E_7_한도_2_면_셋째_GET_은_429_조회_0_다른_관리자는_따로() throws Exception {
		try (AuthFixture g = new AuthFixture()) {
			g.pg.start();
			TestShop.mark(g.pg.getJdbcUrl(), g.pg.getUsername(), g.pg.getPassword());
			g.startWith(false, "--ondolithj.rate-limit.payment-reconcile=2");
			long window = System.currentTimeMillis() / 60_000;
			try {
				limited(g);
			}
			catch (AssertionError e) {
				// 분 창(고정)이 바뀐 실패만 한 번 다시 돈다(RateLimitTest.withinOneWindow 꼴)
				if (System.currentTimeMillis() / 60_000 == window) {
					throw e;
				}
				limited(g);
			}
		}
	}

	static void limited(AuthFixture g) throws Exception {
		AuthFixture saved = f;
		f = g;
		try {
			FakeGateway.reset();
			FakeGateway.configure(g);
			Row r = pending(null);
			TestHttp a = login("admin");
			TestHttp b = login("admin");
			ok(a.get(PAYMENTS));
			ok(a.get(PAYMENTS));
			HttpResponse<String> third = a.get(PAYMENTS);
			assertThat(third.statusCode()).as(third.body()).isEqualTo(429);
			assertThat(third.headers().firstValue("Retry-After")).hasValueSatisfying(v -> assertThat(Long.parseLong(v)).isBetween(1L, 60L));
			assertThat(FakeGateway.LOOKUPS.get()).isEqualTo(2);
			// 다른 관리자는 따로 센다. 반영도 같은 한도다 — 셋째는 429·조회 0
			ok(b.get(PAYMENTS));
			ok(b.get(PAYMENTS));
			assertThat(b.post(PAYMENTS + "/" + r.payment() + "/resolve", "").statusCode()).isEqualTo(429);
			assertThat(FakeGateway.LOOKUPS.get()).isEqualTo(4);
			assertThat(state(r)).isEqualTo("payment_pending|pending");
		}
		finally {
			f = saved;
		}
	}

	@Test
	void P3E_7_재시도까지_실패한_웹훅이_있으면_webhook_failed() throws Exception {
		Row failed = pending(null);
		Row fine = pending(null);
		webhook(failed, "p3e-w1", "failed", "unknown", "{}", ago(10));
		webhook(fine, "p3e-w2", "done", "unchanged", "{}", ago(10));
		webhook(fine, "p3e-w3", "received", null, "{}", ago(10));
		JsonNode d = list(admin, "");
		assertThat(List.of(item(d, failed).get("webhook_failed").asBoolean(), item(d, fine).get("webhook_failed").asBoolean()))
			.containsExactly(true, false);
	}

	@Test
	void P3E_7_응답에_결제_키_전체_secret_원문이_없다() throws Exception {
		Row r = row("payment_pending", "pending", "order", ago(5),
				"{\"status\":\"DONE\",\"secret\":\"p3e-stored-secret-1\",\"card\":{\"number\":\"[가림]\"}}");
		FakeGateway.onLookup = k -> done(r, PgState.APPROVED);
		HttpResponse<String> res = admin.get(PAYMENTS);
		assertThat(res.statusCode()).isEqualTo(200);
		assertThat(res.body()).doesNotContain(r.key(), "fake-secret-0001", "p3e-stored-secret-1", "4330000000000000", "9f1c0e2a7b3d4c5e8a6b",
				"virtualAccount", "lastTransactionKey");
		assertThat(item(JSON.readTree(res.body()), r).get("key_head").asString()).isEqualTo("tpay");
		assertThat(item(JSON.readTree(res.body()), r).propertyNames()).containsExactlyInAnyOrder("payment_id", "order_no", "kind",
				"created_at", "status", "order_status", "amount", "key_head", "recorded_status", "pg_status", "pg_amount", "diff",
				"resolvable", "webhook_failed");
	}

	@Test
	void P3E_7_payment_view_없으면_403() throws Exception {
		assertThat(editor.get(PAYMENTS).statusCode()).isEqualTo(403);
		assertThat(updater.get(PAYMENTS).statusCode()).isEqualTo(403);
		ok(operator.get(PAYMENTS));
		ok(viewer.get(PAYMENTS));
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
	}

	// ── P3E-8 PG 결과로 반영 ──────────────────────────────────────────────────────────────

	@Test
	void P3E_8_pending_DONE_반영은_200_paid_와_작업_로그_한_행이고_기록이_실패하면_되돌린다() throws Exception {
		Row r = pending(null);
		FakeGateway.onLookup = k -> done(r, PgState.APPROVED);
		assertThat(result(resolve(admin, r))).isEqualTo("paid");
		assertThat(state(r)).isEqualTo("paid|approved");
		assertThat(logs(r)).isEqualTo(1);
		assertThat(one("SELECT target_type || '|' || summary FROM operation_logs WHERE action = 'payment.resolve' AND target_id = ?",
				r.payment().toString())).isEqualTo("payment|DONE → paid");
		Row again = pending(null);
		FakeGateway.onLookup = k -> done(again, PgState.APPROVED);
		f.sql("CREATE FUNCTION p3e_oplog_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'p3e'; END $$");
		try {
			f.sql("CREATE TRIGGER p3e_oplog_fail BEFORE INSERT ON operation_logs FOR EACH ROW WHEN (NEW.action = 'payment.resolve') "
					+ "EXECUTE FUNCTION p3e_oplog_fail()");
			assertThat(resolve(admin, again).statusCode()).isEqualTo(500);
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS p3e_oplog_fail ON operation_logs");
			f.sql("DROP FUNCTION IF EXISTS p3e_oplog_fail()");
		}
		assertThat(state(again)).isEqualTo("payment_pending|pending");
		assertThat(logs(again)).isZero();
	}

	@Test
	void P3E_8_awaiting_ABORTED_는_failed_와_재고() throws Exception {
		UUID v = variant(10);
		Row r = row("awaiting_deposit", "pending", "order", ago(60), null, v, 3);
		FakeGateway.onLookup = k -> status(r, "ABORTED");
		assertThat(result(resolve(operator, r))).isEqualTo("failed");
		assertThat(state(r)).isEqualTo("payment_failed|failed");
		assertThat(stock(v)).isEqualTo(13);
		assertThat(logs(r)).isEqualTo(1);
	}

	/** R-18: 「없음」은 반영에서만, 40분 뒤부터 닫는다. 결제만 내리고 재고는 결제대기 만료가 다음 회차에 푼다. */
	@Test
	void P3E_8_NotFound_41분_payment_pending_은_failed_NOT_FOUND_뒤_만료가_재고를_39분은_409() throws Exception {
		UUID v = variant(10);
		Row old = pending(null, v, 2);
		Row young = row("payment_pending", "pending", "order", ago(39), null, v, 1);
		assertThat(result(resolve(admin, old))).isEqualTo("failed");
		assertThat(state(old)).isEqualTo("payment_pending|failed");
		assertThat(one("SELECT raw_response::text FROM payments WHERE id = ?", old.payment())).isEqualTo("{\"code\": \"NOT_FOUND\"}");
		assertThat(one("SELECT summary FROM operation_logs WHERE action = 'payment.resolve' AND target_id = ?", old.payment().toString()))
			.isEqualTo("NOT_FOUND → failed");
		f.ctx.getBean(PaymentExpiry.class).sweep();
		assertThat(state(old)).isEqualTo("payment_failed|failed");
		assertThat(stock(v)).isEqualTo(12);
		refused(resolve(admin, young), 409, NOTHING);
		assertThat(state(young)).isEqualTo("payment_pending|pending");
		assertThat(logs(young)).isZero();
		// 같은 「없음」을 웹훅 처리(settle false)가 받으면 닫지 않는다
		Row hook = pending(null);
		assertThat(f.ctx.getBean(PaymentLedger.class).settle(hook.payment(), false, (a, b) -> {
		}).outcome()).isEqualTo("unknown");
		assertThat(state(hook)).isEqualTo("payment_pending|pending");
	}

	/** 14절 I-1: PG 가 한 번 답한 결제(awaiting_deposit·저장 원문에 상태)의 「없음」은 닫지 않는다. */
	@Test
	void P3E_8_awaiting_deposit_과_원문_DONE_의_NotFound_41분은_409_그대로() throws Exception {
		UUID v = variant(10);
		Row waiting = row("awaiting_deposit", "pending", "order", ago(41), null, v, 2);
		Row recorded = pending("{\"status\":\"DONE\"}", v, 1);
		refused(resolve(admin, waiting), 409, NOTHING);
		refused(resolve(admin, recorded), 409, NOTHING);
		assertThat(List.of(state(waiting), state(recorded))).containsExactly("awaiting_deposit|pending", "payment_pending|pending");
		assertThat(stock(v)).isEqualTo(10);
		assertThat(logs(waiting) + logs(recorded)).isZero();
	}

	/** 14절 I-3: 전액 취소됨은 반영으로 닫고(입금대기는 같은 트랜잭션 재고), 부분 취소·진행 중은 사람 몫이다. */
	@Test
	void P3E_8_전액_CANCELED_는_200_failed_부분_취소와_IN_PROGRESS_는_409() throws Exception {
		UUID v = variant(10);
		Row card = pending(null);
		Row deposit = row("awaiting_deposit", "pending", "order", ago(60), null, v, 4);
		Row partial = pending(null);
		Row progress = pending(null);
		Map<String, Outcome> plan = Map.of(card.key(), status(card, "CANCELED"), deposit.key(), status(deposit, "CANCELED"),
				partial.key(), status(partial, "PARTIAL_CANCELED"), progress.key(), status(progress, "IN_PROGRESS"));
		FakeGateway.onLookup = plan::get;
		assertThat(result(resolve(admin, card))).isEqualTo("failed");
		assertThat(result(resolve(admin, deposit))).isEqualTo("failed");
		refused(resolve(admin, partial), 409, NOTHING);
		refused(resolve(admin, progress), 409, NOTHING);
		assertThat(List.of(state(card), state(deposit), state(partial), state(progress))).containsExactly("payment_pending|failed",
				"payment_failed|failed", "payment_pending|pending", "payment_pending|pending");
		assertThat(stock(v)).isEqualTo(14);
		assertThat(List.of(logs(card), logs(deposit), logs(partial), logs(progress))).containsExactly(1L, 1L, 0L, 0L);
	}

	/** 14절 I-2: 계좌 만료 칸은 반영에서 WAITING 그대로다 — 입금 기한만 우리 취소 뒤에 그 칸으로 닫는다. */
	@Test
	void P3E_8_WAITING_더하기_만료_칸은_409_재고_그대로() throws Exception {
		UUID v = variant(10);
		Row r = row("awaiting_deposit", "pending", "order", ago(60 * 30), null, v, 2);
		FakeGateway.onLookup = k -> FakeGateway.done(k, r.no(), r.total(), PgState.WAITING, "WAITING_FOR_DEPOSIT", true);
		refused(resolve(admin, r), 409, NOTHING);
		assertThat(state(r)).isEqualTo("awaiting_deposit|pending");
		assertThat(stock(v)).isEqualTo(10);
		assertThat(logs(r)).isZero();
	}

	@Test
	void P3E_8_Unknown_502_같은_키_다른_번호는_200_failed() throws Exception {
		Row unknown = pending(null);
		Row other = pending(null);
		FakeGateway.onLookup = k -> k.equals(unknown.key()) ? new Outcome.Unknown("fake")
				: FakeGateway.done(k, "20261212-AAAAAAAAAA", other.total(), PgState.APPROVED);
		refused(resolve(admin, unknown), 502, LOOKUP_FAILED);
		assertThat(state(unknown)).isEqualTo("payment_pending|pending");
		assertThat(result(resolve(admin, other))).isEqualTo("failed");
		assertThat(one("SELECT raw_response::text FROM payments WHERE id = ?", other.payment())).isEqualTo("{\"code\": \"OTHER_ORDER\"}");
		assertThat(List.of(logs(unknown), logs(other))).containsExactly(0L, 1L);
	}

	@Test
	void P3E_8_order_update_없으면_403_조회_0() throws Exception {
		Row r = pending(null);
		FakeGateway.onLookup = k -> done(r, PgState.APPROVED);
		assertThat(resolve(viewer, r).statusCode()).isEqualTo(403);
		assertThat(resolve(editor, r).statusCode()).isEqualTo(403);
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
		assertThat(state(r)).isEqualTo("payment_pending|pending");
		assertThat(logs(r)).isZero();
	}

	@Test
	void P3E_8_payment_view_없으면_403() throws Exception {
		Row r = pending(null);
		FakeGateway.onLookup = k -> done(r, PgState.APPROVED);
		refused(resolve(updater, r), 403, "권한이 없습니다");
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
		assertThat(state(r)).isEqualTo("payment_pending|pending");
	}

	@Test
	void P3E_8_끝난_결제_교환차액_409_없는_결제_꼴_아닌_id_404() throws Exception {
		Row approved = row("paid", "approved", "order", ago(60), null);
		// 차액 결제는 교환 짝이 있어야 한다(V30) — 차액결제대기 교환의 pending 차액 결제
		UUID diff = RefundFixture.diffPayment(f, RefundFixture.diffPending(f, null, 2000).returnId(), "pending", 2000);
		refused(resolve(admin, approved), 409, NOTHING);
		refused(admin.post(PAYMENTS + "/" + diff + "/resolve", ""), 409, NOTHING);
		refused(admin.post(PAYMENTS + "/" + UUID.randomUUID() + "/resolve", ""), 404, "찾을 수 없습니다");
		refused(admin.post(PAYMENTS + "/abc/resolve", ""), 404, "찾을 수 없습니다");
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
	}

	/**
	 * 3-H2b P3H2-16(I-3·V19): 차액 결제 행은 PG orderId 를 교환 id 와 견준다 — 같은 키·금액이면 match, 주문번호로 답하면 other_order. 행의 주문번호
	 * 칸은 주문번호 그대로이고 반영(resolvable)은 없다. 결제 행 created_at 은 오늘(고칠 수 없는 칸)이라 기간을 오늘로 준다.
	 */
	@Test
	void P3H2_16_차액_결제_행은_반품_id_로_견준다_주문번호면_other_order_반영_없음() throws Exception {
		RefundFixture.DiffPending d = RefundFixture.diffPending(f, null, 2000);
		UUID pay = RefundFixture.diffPayment(f, d.returnId(), "approved", 2000);
		// 승인과 발송 전이는 한 트랜잭션이다(4.2 불변식)
		f.sql("UPDATE orders SET status = 'exchange_shipped', updated_at = now() WHERE id = ?", d.placed().orderId());
		String key = one("SELECT payment_key FROM payments WHERE id = ?", pay);
		Row r = new Row(d.placed().orderId(), d.placed().orderNo(), 2000, pay, key);
		LocalDate today = LocalDate.now(SEOUL);
		String period = "?from=" + today.minusDays(1) + "&to=" + today;
		List<String> got = new ArrayList<>();
		for (String pgOrderId : List.of(d.returnId().toString(), d.placed().orderNo())) {
			FakeGateway.onLookup = k -> k.equals(key) ? FakeGateway.done(key, pgOrderId, 2000, PgState.APPROVED) : new Outcome.NotFound();
			JsonNode n = item(list(admin, period), r);
			got.add(n.get("kind").asString() + "|" + n.get("order_no").asString() + "|" + n.get("diff").asString() + "|"
					+ n.get("resolvable").asBoolean());
		}
		String no = d.placed().orderNo();
		assertThat(got).containsExactly("exchange_diff|" + no + "|match|false", "exchange_diff|" + no + "|other_order|false");
		RefundFixture.ledgerHolds(f, d.placed().orderId());
	}

	@Test
	void P3E_8_결제_사용_안_함_503_조회_0() throws Exception {
		Row r = pending(null);
		f.sql("DELETE FROM settings WHERE key = 'payment.provider'");
		refused(resolve(admin, r), 503, PaymentSettings.OFF);
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
		assertThat(state(r)).isEqualTo("payment_pending|pending");
	}

	@Test
	void P3E_8_CSRF_없으면_403() throws Exception {
		Row r = pending(null);
		FakeGateway.onLookup = k -> done(r, PgState.APPROVED);
		assertThat(admin.postRaw(PAYMENTS + "/" + r.payment() + "/resolve", "").statusCode()).isEqualTo(403);
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
		assertThat(state(r)).isEqualTo("payment_pending|pending");
	}

	/** 2.8 #13: 두 관리자가 함께 — 주문 행에서 줄을 서고 진 쪽은 비교-교환 0행이라 409. 전이·작업 로그 한 번. */
	@Test
	@Timeout(60)
	void P3E_8_두_관리자_동시는_하나만_전이와_작업_로그() throws Exception {
		Row r = pending(null);
		FakeGateway.onLookup = k -> done(r, PgState.APPROVED);
		CompletableFuture<HttpResponse<String>> a;
		CompletableFuture<HttpResponse<String>> b;
		try (Connection h = hold()) {
			run(h, "SELECT 1 FROM orders WHERE id = ? FOR NO KEY UPDATE", r.order());
			a = admin.postAsync(PAYMENTS + "/" + r.payment() + "/resolve", "", Duration.ofSeconds(40));
			b = operator.postAsync(PAYMENTS + "/" + r.payment() + "/resolve", "", Duration.ofSeconds(40));
			f.awaitLockWaiters(2);
			h.commit();
		}
		List<Integer> codes = List.of(a.get(30, TimeUnit.SECONDS).statusCode(), b.get(30, TimeUnit.SECONDS).statusCode());
		assertThat(codes).containsExactlyInAnyOrder(200, 409);
		assertThat(state(r)).isEqualTo("paid|approved");
		assertThat(logs(r)).isEqualTo(1);
	}

	// ── P3E-9 웹훅 이력 ───────────────────────────────────────────────────────────────────

	@Test
	void P3E_9_received_가_먼저_failed_는_강조만_쪽_100_다음_쪽() throws Exception {
		Row r = pending(null);
		// 101 행: 가장 오래된 하나가 received, 다섯째로 새로운 것이 failed, 나머지는 done
		f.sql("INSERT INTO webhook_events (pg, event_id, event_type, order_id, payment_id, status, outcome, payload, created_at) "
				+ "SELECT 'toss', 'p3e-e' || g, 'PAYMENT_STATUS_CHANGED', ?, ?, CASE WHEN g = 101 THEN 'received' WHEN g = 5 THEN 'failed' "
				+ "ELSE 'done' END, CASE WHEN g = 101 THEN NULL WHEN g = 5 THEN 'unknown' ELSE 'unchanged' END, '{}'::jsonb, "
				+ "now() - g * interval '1 minute' FROM generate_series(1, 101) g", r.order(), r.payment());
		JsonNode first = ok(admin.get(WEBHOOKS));
		assertThat(first.get("items").size()).isEqualTo(100);
		assertThat(first.get("has_next").asBoolean()).isTrue();
		assertThat(first.get("page").asInt()).isZero();
		JsonNode top = first.get("items").get(0);
		assertThat(List.of(top.get("status").asString(), top.get("outcome").isNull())).containsExactly("received", true);
		assertThat(List.of(first.get("items").get(5).get("status").asString(), first.get("items").get(5).get("outcome").asString()))
			.containsExactly("failed", "unknown");
		assertThat(List.of(top.get("pg").asString(), top.get("event_type").asString(), top.get("order_no").asString()))
			.containsExactly("toss", "PAYMENT_STATUS_CHANGED", r.no());
		assertThat(top.propertyNames()).containsExactlyInAnyOrder("id", "pg", "event_type", "order_no", "status", "outcome", "created_at",
				"payload_head", "payload_cut");
		JsonNode second = ok(admin.get(WEBHOOKS + "?page=1"));
		assertThat(second.get("items").size()).isEqualTo(1);
		assertThat(second.get("has_next").asBoolean()).isFalse();
		assertThat(FakeGateway.LOOKUPS.get()).isZero();
	}

	@Test
	void P3E_9_원문_5000자는_앞_4096자와_payload_cut() throws Exception {
		Row r = pending(null);
		webhook(r, "p3e-long", "done", "paid", "{\"data\":\"" + "가".repeat(5000) + "\"}", ago(2));
		webhook(r, "p3e-short", "done", "paid", "{\"data\":\"짧음\"}", ago(1));
		JsonNode items = ok(admin.get(WEBHOOKS)).get("items");
		JsonNode shortRow = items.get(0);
		JsonNode longRow = items.get(1);
		assertThat(List.of(shortRow.get("payload_head").asString(), shortRow.get("payload_cut").asString()))
			.containsExactly("{\"data\": \"짧음\"}", "false");
		assertThat(longRow.get("payload_head").asString()).hasSize(4096).startsWith("{\"data\": \"가가");
		assertThat(longRow.get("payload_cut").asBoolean()).isTrue();
	}

	@Test
	void P3E_9_저장된_secret_은_가림() throws Exception {
		Row r = pending(null);
		// 수신이 저장 전에 거치는 가림(PaymentController.mask)과 같은 것으로 넣는다
		String raw = "{\"eventType\":\"PAYMENT_STATUS_CHANGED\",\"data\":{\"secret\":\"p3e-webhook-secret-9\",\"card\":{\"number\":"
				+ "\"4330000000000000\"}}}";
		webhook(r, "p3e-secret", "done", "paid", PaymentController.mask(JSON, raw), ago(1));
		HttpResponse<String> res = admin.get(WEBHOOKS);
		assertThat(res.statusCode()).isEqualTo(200);
		assertThat(res.body()).doesNotContain("p3e-webhook-secret-9", "4330000000000000").contains("[가림]");
	}

	@Test
	void P3E_9_payment_view_없으면_403() throws Exception {
		assertThat(editor.get(WEBHOOKS).statusCode()).isEqualTo(403);
		assertThat(updater.get(WEBHOOKS).statusCode()).isEqualTo(403);
		ok(viewer.get(WEBHOOKS));
	}

	// ── Review Focus ──────────────────────────────────────────────────────────────────────

	@Test
	void 같은_날_from_to_는_그날_하루이고_미래_날짜도_200() throws Exception {
		Row start = row("paid", "approved", "order", kst("2026-12-10T00:00:00"), null);
		Row end = row("paid", "approved", "order", kst("2026-12-10T23:59:59"), null);
		row("paid", "approved", "order", kst("2026-12-09T23:59:59"), null);
		row("paid", "approved", "order", kst("2026-12-11T00:00:00"), null);
		assertThat(ids(list(admin, "?from=2026-12-10&to=2026-12-10"))).containsExactly(end.payment().toString(),
				start.payment().toString());
		JsonNode future = list(admin, "?from=2027-01-01&to=2027-01-01");
		assertThat(future.get("items")).isEmpty();
		assertThat(future.get("has_next").asBoolean()).isFalse();
	}

	@Test
	void 쪽_번호가_넘치면_빈_목록이고_음수와_글자는_422() throws Exception {
		Row r = pending(null);
		webhook(r, "p3e-page", "done", "paid", "{}", ago(1));
		for (String path : List.of(PAYMENTS, WEBHOOKS)) {
			JsonNode far = ok(admin.get(path + "?page=999"));
			assertThat(far.get("items")).as(path).isEmpty();
			assertThat(far.get("has_next").asBoolean()).as(path).isFalse();
			for (String bad : List.of("-1", "abc", "1.5", "99999999999")) {
				fieldError(admin.get(path + "?page=" + bad), "page");
			}
		}
	}

	// ── A-603 기간(3-F 스펙 PF-18, P3F-13·14). 시계는 @BeforeEach 의 서울 고정 ───────────────

	@Test
	void GAP_34_기본_시계의_zone_은_시스템_시간대() {
		assertThat(wired).isEqualTo(ZoneId.systemDefault());
	}

	static List<OffsetDateTime> times(JsonNode list) {
		List<OffsetDateTime> out = new ArrayList<>();
		list.get("items").forEach(i -> out.add(OffsetDateTime.parse(i.get("created_at").asString())));
		return out;
	}

	@Test
	void P3F_13_A603_서울_하루_경계는_가운데_둘() throws Exception {
		Row r = pending(null);
		webhook(r, "p3f-b1", "done", "paid", "{}", kst("2026-12-12T23:59:59"));
		webhook(r, "p3f-b2", "done", "paid", "{}", kst("2026-12-13T00:00:00"));
		webhook(r, "p3f-b3", "done", "paid", "{}", kst("2026-12-13T23:59:59"));
		webhook(r, "p3f-b4", "done", "paid", "{}", kst("2026-12-14T00:00:00"));
		JsonNode day = ok(admin.get(WEBHOOKS + "?from=2026-12-13&to=2026-12-13"));
		assertThat(times(day).stream().map(OffsetDateTime::toInstant).toList())
			.containsExactly(kst("2026-12-13T23:59:59").toInstant(), kst("2026-12-13T00:00:00").toInstant());
		assertThat(List.of(day.get("from").asString(), day.get("to").asString())).containsExactly("2026-12-13", "2026-12-13");
		JsonNode open = ok(admin.get(WEBHOOKS));
		assertThat(open.get("items").size()).isEqualTo(4);
		assertThat(List.of(open.get("from").isNull(), open.get("to").isNull())).containsExactly(true, true);
		HttpResponse<String> bad = admin.get(WEBHOOKS + "?from=2026-12-14&to=2026-12-13");
		assertThat(bad.statusCode()).isEqualTo(422);
		assertThat(JSON.readTree(bad.body()).at("/errors/from").asString()).isEqualTo("시작일이 종료일보다 늦습니다");
	}

	@Test
	void P3F_14_A603_기간과_쪽이_함께_돈다() throws Exception {
		Row r = pending(null);
		f.sql("INSERT INTO webhook_events (pg, event_id, event_type, order_id, payment_id, status, outcome, payload, created_at) "
				+ "SELECT 'toss', 'p3f-p' || g, 'PAYMENT_STATUS_CHANGED', ?, ?, 'done', 'unchanged', '{}'::jsonb, "
				+ "'2026-12-01T00:00:00+09:00'::timestamptz + g * interval '1 minute' FROM generate_series(1, 101) g", r.order(), r.payment());
		webhook(r, "p3f-before", "done", "paid", "{}", kst("2026-11-30T23:59:59"));
		webhook(r, "p3f-after", "done", "paid", "{}", kst("2026-12-02T00:00:00"));
		JsonNode first = ok(admin.get(WEBHOOKS + "?from=2026-12-01&to=2026-12-01"));
		assertThat(List.of(first.get("items").size(), first.get("has_next").asBoolean())).containsExactly(100, true);
		JsonNode second = ok(admin.get(WEBHOOKS + "?from=2026-12-01&to=2026-12-01&page=1"));
		assertThat(List.of(second.get("items").size(), second.get("has_next").asBoolean())).containsExactly(1, false);
		assertThat(times(second).getFirst().toInstant()).isEqualTo(kst("2026-12-01T00:01:00").toInstant());
		assertThat(ok(admin.get(WEBHOOKS + "?page=1")).get("items").size()).isEqualTo(3);
	}
}
