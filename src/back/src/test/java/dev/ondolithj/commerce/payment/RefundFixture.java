package dev.ondolithj.commerce.payment;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 3-G 시험 공통: SQL 로 만든 주문(품목·조합 재고 10·승인 주문결제)과 돈 장부 단언(스펙 4절 불변식 넷 + 품목마다 살아 있는 금액 합 ≤ net,
 * 3-H 반품 환불 둘). 비회원
 * 주문의 연락처는 {@link #PHONE}·{@link #EMAIL} 이다. 값은 누가 봐도 가짜다.
 */
public final class RefundFixture {

	public static final String PHONE = "01012345678";

	public static final String EMAIL = "p3g-guest@ondolith.test";

	public static final int STOCK = 10;

	static final String ALPHABET = "34679ACDEFGHJKMNPQRTUVWXY";

	static final AtomicInteger SEQ = new AtomicInteger();

	private RefundFixture() {
	}

	/** 품목 한 줄: 단가·수량·배분 할인. */
	public record Line(long unitPrice, int quantity, long discount) {
	}

	/** items 는 줄 차례의 order_items.id, total 은 주문 합계 = 결제 금액. */
	public record Placed(UUID orderId, String orderNo, UUID paymentId, String paymentKey, List<UUID> items, long total) {
	}

	/** 주문번호 꼴(20261215-P3G + 일곱 자)의 주문을 상태 status 로 넣는다. userId 가 null 이면 비회원. 결제 원문은 가상계좌면 virtualAccount 객체다. */
	public static Placed placed(AuthFixture f, String status, UUID userId, boolean virtualAccount, long shippingFee, Line... lines)
			throws SQLException {
		StringBuilder no = new StringBuilder("20261215-P3G");
		long n = SEQ.incrementAndGet();
		for (int i = 0; i < 7; i++) {
			no.append(ALPHABET.charAt((int) (n % 25)));
			n /= 25;
		}
		long subtotal = 0;
		long discount = 0;
		for (Line l : lines) {
			subtotal += l.unitPrice() * l.quantity();
			discount += l.discount();
		}
		long total = subtotal - discount + shippingFee;
		UUID order = UUID.fromString(ProductsApiTest.one(f, "INSERT INTO orders (order_no, user_id, status, subtotal_amount, discount_amount, "
				+ "shipping_fee, total_amount, orderer_email, orderer_phone, receiver_name, receiver_phone, postcode, address1) VALUES "
				+ "(?, ?::uuid, ?, ?, ?, ?, ?, ?, ?, '시험 손님', ?, '01234', '시험시 시험로 1') RETURNING id", no.toString(),
				userId == null ? null : userId.toString(), status, subtotal, discount, shippingFee, total, EMAIL, PHONE, PHONE));
		List<UUID> items = new ArrayList<>();
		for (Line l : lines) {
			UUID p = ProductsApiTest.product(f, "p3g-" + SEQ.incrementAndGet(), (int) l.unitPrice(), true);
			f.sql("UPDATE product_variants SET stock = ? WHERE product_id = ?", STOCK, p);
			items.add(UUID.fromString(ProductsApiTest.one(f, "INSERT INTO order_items (order_id, product_id, variant_id, product_name, "
					+ "option_label, unit_price, quantity, discount_amount) SELECT ?, ?, v.id, '시험 상품', '', ?, ?, ? FROM product_variants v "
					+ "WHERE v.product_id = ? RETURNING id", order, p, l.unitPrice(), l.quantity(), l.discount(), p)));
		}
		String key = "tpay-FAKE-p3g" + SEQ.incrementAndGet();
		String raw = virtualAccount ? "{\"virtualAccount\":{\"accountNumber\":\"X0000000000\"}}" : "{\"method\":\"카드\"}";
		UUID payment = UUID.fromString(ProductsApiTest.one(f, "INSERT INTO payments (order_id, kind, status, pg, payment_key, amount, "
				+ "raw_response, approved_at) VALUES (?, 'order', 'approved', 'toss', ?, ?, ?::jsonb, now()) RETURNING id", order, key, total, raw));
		return new Placed(order, no.toString(), payment, key, List.copyOf(items), total);
	}

	/**
	 * 환불 한 행을 SQL 로 — 종류 cancel(품목 행 없음), 상태 status, 닫힌 길 via(done 일 때만, 아니면 null). 거부가 아니면 결제 선점에 더해 첫 불변식을
	 * 지킨다. 열린 환불 술어·A-508 잔액 판정 시험용(3-G Task 4).
	 */
	public static UUID refund(AuthFixture f, UUID orderId, UUID paymentId, String status, String via, long amount) throws SQLException {
		UUID id = UUID.fromString(ProductsApiTest.one(f, "INSERT INTO refunds (order_id, payment_id, kind, status, requester, amount, "
				+ "reject_reason, request_key, sent_at, done_via, done_at) VALUES (?, ?, 'cancel', ?, 'admin', ?, "
				+ "CASE WHEN ? = 'rejected' THEN '시험' END, gen_random_uuid()::text, CASE WHEN ? = 'sent' THEN now() END, ?, "
				+ "CASE WHEN ? = 'done' THEN now() END) RETURNING id", orderId, paymentId, status, amount, status, status, via, status));
		if (!status.equals("rejected")) {
			f.sql("UPDATE payments SET refunded_amount = refunded_amount + ? WHERE id = ?", amount, paymentId);
		}
		return id;
	}

	/**
	 * 스펙 4절 애플리케이션 불변식: 결제 refunded_amount = 살아 있는(requested·sent·done) 환불 합, 취소되지 않은 주문의 settled_quantity = 살아 있는
	 * 품목 수량 합, 취소된 주문의 settled_quantity = quantity, 부분 환불 금액 = 품목 금액 합. 그리고 품목마다 살아 있는 금액 합 ≤ net.
	 * 3-H 반품 환불 둘, 3-H2 교환 차액 환불 둘(3-H2a 계획 해석 4), 3-H2b 차액 결제 하나, 3-H3 교환 단위 둘(반품 품목 비교에 e 도).
	 */
	public static void ledgerHolds(AuthFixture f, UUID orderId) throws SQLException {
		try (Connection c = f.db()) {
			for (List<Object> r : rows(c, "SELECT p.refunded_amount, coalesce((SELECT sum(r.amount) FROM refunds r WHERE r.payment_id = p.id "
					+ "AND r.status <> 'rejected'), 0), p.amount FROM payments p WHERE p.order_id = ? AND p.kind = 'order' AND p.status = 'approved'",
					orderId)) {
				assertThat(((Number) r.get(0)).longValue()).as("refunded_amount = 살아 있는 환불 합").isEqualTo(((Number) r.get(1)).longValue());
				assertThat(((Number) r.get(0)).longValue()).as("refunded_amount ≤ amount").isLessThanOrEqualTo(((Number) r.get(2)).longValue());
			}
			for (List<Object> r : rows(c, "SELECT i.id, i.settled_quantity, i.quantity, o.status = 'cancelled', "
					+ "coalesce((SELECT sum(ri.quantity) FROM refund_items ri JOIN refunds x ON x.id = ri.refund_id WHERE ri.order_item_id = i.id "
					+ "AND x.status <> 'rejected'), 0), coalesce((SELECT sum(ri.amount) FROM refund_items ri JOIN refunds x ON x.id = ri.refund_id "
					+ "WHERE ri.order_item_id = i.id AND x.status <> 'rejected'), 0), i.line_amount - i.discount_amount "
					+ "FROM order_items i JOIN orders o ON o.id = i.order_id WHERE i.order_id = ?", orderId)) {
				long settled = ((Number) r.get(1)).longValue();
				if ((Boolean) r.get(3)) {
					assertThat(settled).as("취소된 주문 settled = quantity " + r.get(0)).isEqualTo(((Number) r.get(2)).longValue());
				}
				else {
					assertThat(settled).as("settled = 살아 있는 수량 합 " + r.get(0)).isEqualTo(((Number) r.get(4)).longValue());
				}
				assertThat(((Number) r.get(5)).longValue()).as("살아 있는 금액 합 ≤ net " + r.get(0)).isLessThanOrEqualTo(((Number) r.get(6)).longValue());
			}
			for (List<Object> r : rows(c, "SELECT r.id, r.amount, coalesce(sum(ri.amount), 0) FROM refunds r LEFT JOIN refund_items ri "
					+ "ON ri.refund_id = r.id WHERE r.order_id = ? AND r.kind = 'partial' GROUP BY r.id, r.amount", orderId)) {
				assertThat(((Number) r.get(1)).longValue()).as("부분 환불 금액 = 품목 금액 합 " + r.get(0)).isEqualTo(((Number) r.get(2)).longValue());
			}
			// 3-H 4절: 반품 환불 금액 = 품목 금액 합 − (deduct 이고 합 > 0 이면 배송비), 품목·수량은 그 반품의 품목과 같다
			for (List<Object> r : rows(c, "SELECT r.id, r.amount, coalesce(sum(ri.amount), 0), t.fee_policy, t.fee_amount FROM refunds r "
					+ "JOIN returns t ON t.id = r.return_id LEFT JOIN refund_items ri ON ri.refund_id = r.id WHERE r.order_id = ? AND r.kind = 'return' "
					+ "GROUP BY r.id, r.amount, t.fee_policy, t.fee_amount", orderId)) {
				long sum = ((Number) r.get(2)).longValue();
				long fee = "deduct".equals(r.get(3)) && sum > 0 ? ((Number) r.get(4)).longValue() : 0;
				assertThat(((Number) r.get(1)).longValue()).as("반품 환불 금액 = 품목 금액 합 − 차감 배송비 " + r.get(0)).isEqualTo(sum - fee);
			}
			for (List<Object> r : rows(c, "SELECT r.id, (SELECT coalesce(string_agg(ri.order_item_id || ':' || ri.quantity || ':' || "
					+ "ri.exchanged_quantity, ',' ORDER BY ri.order_item_id), '') FROM refund_items ri WHERE ri.refund_id = r.id), "
					+ "(SELECT coalesce(string_agg(x.order_item_id || ':' || x.quantity || ':' || x.exchanged_quantity, ',' ORDER BY x.order_item_id), '') "
					+ "FROM return_items x WHERE x.return_id = r.return_id) FROM refunds r WHERE r.order_id = ? AND r.kind = 'return'", orderId)) {
				assertThat(r.get(1)).as("반품 환불 품목 = 반품 품목 " + r.get(0)).isEqualTo(r.get(2));
			}
			// 3-H2 4절: 교환 차액 환불은 품목 행 하나(수량 0, 금액 = 환불액)이고 환불액 ≤ −Δ. LEFT JOIN — 품목 행이 없는 환불도 한 줄로 나온다
			for (List<Object> r : rows(c, "SELECT r.id, r.amount, -t.price_difference, count(ri.refund_id), coalesce(sum(ri.quantity), 0), "
					+ "coalesce(sum(ri.amount), 0) FROM refunds r JOIN returns t ON t.id = r.return_id LEFT JOIN refund_items ri ON ri.refund_id = r.id "
					+ "WHERE r.order_id = ? AND r.kind = 'exchange' GROUP BY r.id, r.amount, t.price_difference", orderId)) {
				long amount = ((Number) r.get(1)).longValue();
				assertThat(List.of(((Number) r.get(3)).longValue(), ((Number) r.get(4)).longValue(), ((Number) r.get(5)).longValue()))
					.as("교환 차액 환불 품목 행 하나·수량 0·금액 = 환불액 " + r.get(0)).containsExactly(1L, 0L, amount);
				assertThat(amount).as("교환 차액 환불 ≤ −Δ " + r.get(0)).isLessThanOrEqualTo(((Number) r.get(2)).longValue());
			}
			// 수량 0 품목 행은 교환 차액 환불만
			assertThat(rows(c, "SELECT ri.refund_id FROM refund_items ri JOIN refunds r ON r.id = ri.refund_id WHERE r.order_id = ? "
					+ "AND r.kind <> 'exchange' AND ri.quantity < 1", orderId)).as("교환 밖 환불의 품목 수량 ≥ 1").isEmpty();
			// 3-H2b 4.2: approved 차액 결제가 있는 교환의 주문은 차액결제대기가 아니다
			assertThat(rows(c, "SELECT p.id FROM payments p JOIN returns t ON t.id = p.return_id JOIN orders o ON o.id = t.order_id "
					+ "WHERE t.order_id = ? AND p.kind = 'exchange_diff' AND p.status = 'approved' AND o.status = 'exchange_payment_pending'",
					orderId)).as("승인된 차액 결제가 있는 교환의 주문은 차액결제대기가 아니다").isEmpty();
			// 3-H3 5절: 품목마다 살아 있는 Σe(sx) ≤ 거부되지 않은 교환 수량(x), settled − sx ≤ quantity − x
			for (List<Object> r : rows(c, "SELECT i.id, i.settled_quantity, i.quantity, coalesce((SELECT sum(ri.exchanged_quantity) FROM refund_items ri "
					+ "JOIN refunds x ON x.id = ri.refund_id WHERE ri.order_item_id = i.id AND x.status <> 'rejected'), 0), coalesce((SELECT "
					+ "sum(xi.quantity) FROM returns t JOIN return_items xi ON xi.return_id = t.id WHERE xi.order_item_id = i.id "
					+ "AND t.kind = 'exchange' AND t.status <> 'rejected'), 0) FROM order_items i WHERE i.order_id = ?", orderId)) {
				long sx = ((Number) r.get(3)).longValue();
				long x = ((Number) r.get(4)).longValue();
				assertThat(sx).as("살아 있는 Σe ≤ x " + r.get(0)).isLessThanOrEqualTo(x);
				assertThat(((Number) r.get(1)).longValue() - sx).as("settled − Σe ≤ quantity − x " + r.get(0))
					.isLessThanOrEqualTo(((Number) r.get(2)).longValue() - x);
			}
		}
	}

	/**
	 * SQL 로 반품 한 행(품목 하나)과 주문 상태를 함께 만든다 — requested 면 주문 return_requested, collected 면 return_collected(스냅샷 셋을
	 * 넘긴다). API 가 만들지 못하는 반품(배송비 ≥ 몫인 collected)과 반품 중 3-G 거부 시험만 쓴다(3-H 계획 Task 2).
	 */
	public static UUID returnRow(AuthFixture f, UUID orderId, String status, String fault, String feePolicy, Long feeAmount, UUID itemId,
			int quantity) throws SQLException {
		UUID id = UUID.fromString(ProductsApiTest.one(f, "INSERT INTO returns (order_id, status, reason, fault, fee_policy, fee_amount) "
				+ "VALUES (?, ?, '시험 반품', ?, ?, ?::integer) RETURNING id", orderId, status, fault, feePolicy, feeAmount));
		f.sql("INSERT INTO return_items (return_id, order_item_id, quantity) VALUES (?, ?, ?)", id, itemId, quantity);
		f.sql("UPDATE orders SET status = ? WHERE id = ?", "return_" + status, orderId);
		return id;
	}

	/**
	 * SQL 로 교환 한 행(품목 하나, 옵션 글자 「시험 옵션」·사유 「시험 교환」)을 만든다 — requested·collected 면 주문을 exchange_<status> 로 옮기고,
	 * settled·rejected(거부 사유 「시험 거부」)면 주문을 건드리지 않는다. 재고는 건드리지 않는다(3-H2a 계획 「타입」).
	 */
	public static UUID exchangeRow(AuthFixture f, UUID orderId, String status, UUID itemId, int quantity, UUID newVariantId,
			long priceDifference) throws SQLException {
		UUID id = UUID.fromString(ProductsApiTest.one(f, "INSERT INTO returns (order_id, kind, status, reason, reject_reason, new_variant_id, "
				+ "new_option_label, price_difference) VALUES (?, 'exchange', ?, '시험 교환', CASE WHEN ? = 'rejected' THEN '시험 거부' END, ?, "
				+ "'시험 옵션', ?) RETURNING id", orderId, status, status, newVariantId, priceDifference));
		f.sql("INSERT INTO return_items (return_id, order_item_id, quantity) VALUES (?, ?, ?)", id, itemId, quantity);
		if (status.equals("requested") || status.equals("collected")) {
			f.sql("UPDATE orders SET status = ? WHERE id = ?", "exchange_" + status, orderId);
		}
		return id;
	}

	/** 차액결제대기 교환: 주문(카드·배송비 0·10,000 × 1)과 교환 id·새 조합. */
	public record DiffPending(Placed placed, UUID returnId, UUID variantId) {
	}

	/**
	 * SQL 로 차액결제대기 교환을 만든다 — 배송완료 주문 → 차액 priceDifference 조합 → collected 교환 → 주문 exchange_payment_pending(updated_at
	 * 지금). 재고는 건드리지 않는다(3-H2b 계획 「타입」).
	 */
	public static DiffPending diffPending(AuthFixture f, UUID userId, long priceDifference) throws SQLException {
		Placed p = placed(f, "delivered", userId, false, 0, new Line(10000, 1, 0));
		UUID item = p.items().get(0);
		UUID v = variant(f, item, (int) priceDifference, 10);
		UUID x = exchangeRow(f, p.orderId(), "collected", item, 1, v, priceDifference);
		f.sql("UPDATE orders SET status = 'exchange_payment_pending', updated_at = now() WHERE id = ?", p.orderId());
		return new DiffPending(p, x, v);
	}

	/** 그 교환의 주문에 차액 결제 한 행(키 tpay-FAKE-diff<seq>, approved 면 승인 시각 지금)을 넣는다. 결제 id. */
	public static UUID diffPayment(AuthFixture f, UUID returnId, String status, long amount) throws SQLException {
		return UUID.fromString(ProductsApiTest.one(f, "INSERT INTO payments (order_id, kind, status, pg, payment_key, amount, return_id, approved_at) "
				+ "SELECT order_id, 'exchange_diff', ?, 'toss', ?, ?, id, CASE WHEN ? = 'approved' THEN now() END FROM returns WHERE id = ? "
				+ "RETURNING id", status, "tpay-FAKE-diff" + SEQ.incrementAndGet(), amount, status, returnId));
	}

	/** 그 품목의 상품에 노출된 조합 하나(옵션 {"색상":"시험-<seq>"})를 더한다. */
	public static UUID variant(AuthFixture f, UUID itemId, int priceDelta, int stock) throws SQLException {
		return UUID.fromString(ProductsApiTest.one(f, "INSERT INTO product_variants (product_id, option_values, stock, price_delta, is_visible, "
				+ "created_at) SELECT product_id, jsonb_build_object('색상', ?::text), ?, ?, true, clock_timestamp() FROM order_items WHERE id = ? "
				+ "RETURNING id", "시험-" + SEQ.incrementAndGet(), stock, priceDelta, itemId));
	}

	private static List<List<Object>> rows(Connection c, String sql, Object... params) throws SQLException {
		try (PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			List<List<Object>> out = new ArrayList<>();
			try (ResultSet r = s.executeQuery()) {
				int n = r.getMetaData().getColumnCount();
				while (r.next()) {
					List<Object> row = new ArrayList<>();
					for (int i = 1; i <= n; i++) {
						row.add(r.getObject(i));
					}
					out.add(row);
				}
			}
			return out;
		}
	}
}
