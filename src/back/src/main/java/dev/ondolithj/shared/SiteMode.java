package dev.ondolithj.shared;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * 운영 컨텍스트가 뜬 사이트 유형(3-A1 스펙 A1-2). Launcher 가 컨텍스트를 띄우기 전에 DB 에서 읽고 단일 빈 siteMode 로 둔다.
 * 처리기는 이 값을 보지 않는다 — 커머스는 패키지째 등록된다(A1-1·A1-4). CMS_ORDERS 는 주문이 남은 cms 다(3-F 스펙 PF-22) — 유형 글자는 cms 그대로.
 */
public enum SiteMode {
	CMS("cms"), CMS_ORDERS("cms"), SHOP("shop");

	private final String key;

	SiteMode(String key) {
		this.key = key;
	}

	public String key() {
		return key;
	}

	/**
	 * 'shop' 만 SHOP. 아니면 주문이 한 행이라도 있으면 CMS_ORDERS, 없으면 CMS. 표 없음(42P01 — Flyway 전 DB)은 어느 질의든 CMS 쪽이다(fail-closed).
	 * 두 질의를 한 문장으로 합치지 않는다 — 모드 읽기는 Flyway 보다 먼저라 orders 가 없는 shop DB(V20~V22)의 42P01 이 SHOP 을 CMS 로 떨어뜨린다.
	 * 그 밖의 SQL 오류는 던진다.
	 */
	public static SiteMode read(Connection c) throws SQLException {
		try (Statement s = c.createStatement();
				ResultSet r = s.executeQuery("SELECT value FROM settings WHERE key = 'site.type'")) {
			if (r.next() && "shop".equals(r.getString(1))) {
				return SHOP;
			}
		}
		catch (SQLException e) {
			if ("42P01".equals(e.getSQLState())) {
				return CMS;
			}
			throw e;
		}
		try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("SELECT EXISTS (SELECT 1 FROM orders)")) {
			r.next();
			return r.getBoolean(1) ? CMS_ORDERS : CMS;
		}
		catch (SQLException e) {
			if ("42P01".equals(e.getSQLState())) {
				return CMS;
			}
			throw e;
		}
	}
}
