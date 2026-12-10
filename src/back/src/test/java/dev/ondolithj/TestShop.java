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
}
