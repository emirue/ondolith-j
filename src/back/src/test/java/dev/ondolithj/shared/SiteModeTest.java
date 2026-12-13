package dev.ondolithj.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.ondolithj.TestPostgres;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** 모드 읽기(3-A1 스펙 A1-2, P3A1-4). 시험마다 새 DB 라 순서에 기대지 않는다. */
@Testcontainers
class SiteModeTest {

	@Container
	static PostgreSQLContainer pg = new TestPostgres("postgres:18-alpine");

	static final AtomicInteger SEQ = new AtomicInteger();

	static Connection connect(String url) throws SQLException {
		return DriverManager.getConnection(url, pg.getUsername(), pg.getPassword());
	}

	static String newDb() throws SQLException {
		String name = "mode" + SEQ.incrementAndGet();
		try (Connection c = connect(pg.getJdbcUrl())) {
			c.createStatement().execute("CREATE DATABASE " + name);
		}
		return pg.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + name + "$1");
	}

	static void migrate(String url) {
		Flyway.configure().dataSource(url, pg.getUsername(), pg.getPassword()).load().migrate();
	}

	@Test
	void P3A1_4_표가_없으면_CMS_이고_행이_없어도_CMS() throws Exception {
		String url = newDb();
		try (Connection c = connect(url)) {
			assertThat(SiteMode.read(c)).isEqualTo(SiteMode.CMS);
		}
		migrate(url);
		try (Connection c = connect(url)) {
			assertThat(SiteMode.read(c)).isEqualTo(SiteMode.CMS);
		}
	}

	@Test
	void P3A1_4_shop_만_SHOP_이고_대소문자_공백_빈_값은_CMS() throws Exception {
		String url = newDb();
		migrate(url);
		Map<String, SiteMode> cases = Map.of("shop", SiteMode.SHOP, "SHOP", SiteMode.CMS, "shop ", SiteMode.CMS, "",
				SiteMode.CMS, "cms", SiteMode.CMS);
		try (Connection c = connect(url); PreparedStatement s = c.prepareStatement(
				"INSERT INTO settings (key, value) VALUES ('site.type', ?) ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value")) {
			for (var e : cases.entrySet()) {
				s.setString(1, e.getKey());
				s.executeUpdate();
				assertThat(SiteMode.read(c)).as("[%s]", e.getKey()).isEqualTo(e.getValue());
			}
		}
	}

	@Test
	void 표_없음이_아닌_SQL_오류는_던진다() throws Exception {
		Connection c = connect(pg.getJdbcUrl());
		c.close();
		assertThatThrownBy(() -> SiteMode.read(c)).isInstanceOf(SQLException.class);
	}

	/** 3-F 스펙 PF-22 ②, P3F-15 ①: 모드 읽기는 Flyway 보다 먼저다 — V22 까지의 shop DB 에는 orders 가 없어도 SHOP 이다. */
	@Test
	void P3F_15_shop_이고_orders_표가_없으면_SHOP() throws Exception {
		String url = newDb();
		Flyway.configure().dataSource(url, pg.getUsername(), pg.getPassword()).target("22").load().migrate();
		try (Connection c = connect(url)) {
			c.createStatement().execute("INSERT INTO settings (key, value) VALUES ('site.type', 'shop')");
			assertThat(SiteMode.read(c)).isEqualTo(SiteMode.SHOP);
		}
	}

	/** P3F-15 ②③④: cms 는 orders 표가 없거나 비면 CMS, 한 행이라도 있으면(결제실패뿐이어도 — PF-22 ⑧) CMS_ORDERS. */
	@Test
	void P3F_15_cms_에서_orders_가_없으면_CMS_빈_표도_CMS_행이_있으면_CMS_ORDERS() throws Exception {
		String url = newDb();
		Flyway.configure().dataSource(url, pg.getUsername(), pg.getPassword()).target("22").load().migrate();
		try (Connection c = connect(url)) {
			assertThat(SiteMode.read(c)).isEqualTo(SiteMode.CMS);
		}
		migrate(url);
		try (Connection c = connect(url)) {
			assertThat(SiteMode.read(c)).isEqualTo(SiteMode.CMS);
			c.createStatement().execute("INSERT INTO settings (key, value) VALUES ('site.type', 'cms')");
			c.createStatement().execute("INSERT INTO orders (order_no, status, subtotal_amount, discount_amount, shipping_fee, "
					+ "total_amount, orderer_email, orderer_phone, receiver_name, receiver_phone, postcode, address1) VALUES "
					+ "('20261213-P3FAAAAAAA', 'payment_failed', 1000, 0, 0, 1000, 'mode@ondolith.test', '01000000000', '시험 손님', "
					+ "'01000000000', '01234', '시험시 시험로 1')");
			assertThat(SiteMode.read(c)).isEqualTo(SiteMode.CMS_ORDERS);
		}
	}

	/** P3F-15 ⑤: 유형 글자는 그대로 cms 다(/api/site 의 type·전환의 「같은 유형」 판정). */
	@Test
	void P3F_15_CMS_ORDERS_의_key_는_cms() {
		assertThat(SiteMode.CMS_ORDERS.key()).isEqualTo("cms");
		assertThat(SiteMode.CMS.key()).isEqualTo("cms");
		assertThat(SiteMode.SHOP.key()).isEqualTo("shop");
	}
}
