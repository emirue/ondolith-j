package dev.ondolithj;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.flywaydb.core.Flyway;

/**
 * 시험이 운영 컨텍스트를 shop 으로 띄우는 길(3-A1 스펙 A1-15). 운영과 같다 — DB 를 먼저 마이그레이션하고 settings 에 site.type=shop 을
 * 넣은 뒤 평소의 Launcher.startRunning 으로 띄운다. 운영 코드에 시험 전용 모드 인자는 없다.
 */
public final class TestShop {

	private TestShop() {
	}

	public static void mark(String url, String user, String password) throws SQLException {
		Flyway.configure().dataSource(url, user, password).locations("classpath:db/migration").load().migrate();
		try (Connection c = DriverManager.getConnection(url, user, password)) {
			c.createStatement().execute("INSERT INTO settings (key, value) VALUES ('site.type', 'shop') "
					+ "ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value");
		}
	}

	/**
	 * 「cms + 주문 있음」으로 띄우는 길(3-F 스펙 PF-22): 마이그레이션하고 구매확정(종료 상태)된 비회원 주문 한 행을 넣는다. site.type 은 넣지 않는다 —
	 * 행이 없으면 cms 다. 주문번호(상세 경로가 보는 꼴)를 돌려준다.
	 */
	public static String markOrders(String url, String user, String password) throws SQLException {
		String no = "20261213-P3FCAAAAAA";
		Flyway.configure().dataSource(url, user, password).locations("classpath:db/migration").load().migrate();
		try (Connection c = DriverManager.getConnection(url, user, password)) {
			c.createStatement().execute("INSERT INTO orders (order_no, user_id, status, subtotal_amount, discount_amount, shipping_fee, "
					+ "total_amount, orderer_email, orderer_phone, receiver_name, receiver_phone, postcode, address1, address2, delivery_memo) "
					+ "VALUES ('" + no + "', NULL, 'confirmed', 1000, 0, 0, 1000, 'orders@ondolith.test', '01000000000', '시험 손님', "
					+ "'01000000000', '01234', '시험시 시험로 1', '', '')");
		}
		return no;
	}
}
