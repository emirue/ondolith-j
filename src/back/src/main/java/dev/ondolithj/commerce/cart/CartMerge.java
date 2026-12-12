package dev.ondolithj.commerce.cart;

import dev.ondolithj.auth.LoginSucceeded;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 로그인 병합(3-B 스펙 B-12, 2.4). 코어 로그인이 내는 이벤트를 듣는다 — shop 컨텍스트에만 있다(CommerceModule 스캔). 세션에 비회원 키가 있으면
 * 한 트랜잭션에서 비회원 장바구니를 회원 장바구니에 합치고 비회원 장바구니를 지운다. 잠금 순서는 비회원 장바구니 행 → 회원 장바구니 행 → 줄(B-17).
 * 실패(잠금 시한 55P03·교착 40P01 포함)는 예외 이름만 남기고 삼킨다 — 장바구니가 로그인을 막지 않는다. 그때 비회원 줄은 잃고 행은 CartSweep 이
 * 지운다. 키 속성은 늘 지운다.
 */
@Component
class CartMerge {

	private static final Logger log = LoggerFactory.getLogger(CartMerge.class);

	// 자르기는 합 → 재고 → 999(원문 MergeQuantity). 재고 0 으로 버려지는 줄은 그 조합의 회원 줄을 건드리지 않는다(M-8).
	// 새 줄(회원 쪽에 없는 조합)은 남은 자리까지, 비회원 쪽에서 먼저 담은 줄부터다 — 번호는 거르기 뒤 새 줄끼리만 센다(I-1).
	// 회원 줄 수는 회원 장바구니 행 잠금 뒤의 스냅숏이다 — 같은 회원의 담기가 그사이 줄을 늘리지 못한다
	private static final String MERGE = "INSERT INTO cart_items (cart_id, variant_id, quantity) "
			+ "SELECT :member, s.variant_id, s.quantity FROM ("
			+ "SELECT g.variant_id, LEAST(g.quantity + COALESCE(m.quantity, 0), v.stock, 999) AS quantity, m.id IS NULL AS fresh, "
			+ "row_number() OVER (PARTITION BY m.id IS NULL ORDER BY g.created_at, g.id) AS n "
			+ "FROM cart_items g JOIN product_variants v ON v.id = g.variant_id "
			+ "LEFT JOIN cart_items m ON m.cart_id = :member AND m.variant_id = g.variant_id "
			+ "WHERE g.cart_id = :guest AND LEAST(g.quantity + COALESCE(m.quantity, 0), v.stock, 999) >= 1) s "
			+ "WHERE NOT s.fresh OR s.n <= :max - (SELECT count(*) FROM cart_items WHERE cart_id = :member) "
			+ "ON CONFLICT (cart_id, variant_id) DO UPDATE SET quantity = EXCLUDED.quantity, updated_at = now()";

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	CartMerge(JdbcClient jdbc, TransactionTemplate tx) {
		this.jdbc = jdbc;
		this.tx = tx;
	}

	@EventListener
	void merge(LoginSucceeded e) {
		if (!(e.session().getAttribute(CartController.CART_KEY) instanceof String key)) {
			return;
		}
		try {
			tx.executeWithoutResult(status -> {
				// 이 트랜잭션에만 건다 — 잠금을 오래 기다리며 로그인을 붙잡지 않는다(M-9)
				jdbc.sql("SET LOCAL lock_timeout = '3s'").update();
				// 동시에 도는 둘째 병합은 여기서 기다렸다가 0행을 본다
				UUID guest = jdbc.sql("SELECT id FROM carts WHERE guest_key = ? FOR UPDATE").param(key).query(UUID.class)
					.optional().orElse(null);
				if (guest == null) {
					return; // 정리됨
				}
				UUID member = jdbc.sql("INSERT INTO carts (user_id) VALUES (?) ON CONFLICT (user_id) DO UPDATE SET updated_at = now() "
						+ "RETURNING id")
					.param(e.userId())
					.query(UUID.class)
					.single();
				jdbc.sql(MERGE).param("member", member).param("guest", guest).param("max", CartController.MAX_LINES).update();
				// 줄은 CASCADE 로 간다 — 상한에 걸려 들어가지 않은 줄도 함께
				jdbc.sql("DELETE FROM carts WHERE id = ?").param(guest).update();
			});
		}
		catch (RuntimeException x) {
			log.warn("장바구니를 합치지 못했습니다: {}", x.getClass().getSimpleName());
		}
		finally {
			e.session().removeAttribute(CartController.CART_KEY);
		}
	}
}
