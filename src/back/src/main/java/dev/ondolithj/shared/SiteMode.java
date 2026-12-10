package dev.ondolithj.shared;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;

/**
 * 운영 컨텍스트가 뜬 사이트 유형(3-A1 스펙 A1-2). Launcher 가 컨텍스트를 띄우기 전에 DB 에서 읽고 단일 빈 siteMode 로 둔다.
 * 처리기는 이 값을 보지 않는다 — 커머스는 패키지째 등록된다(A1-1·A1-4).
 */
public enum SiteMode {
	CMS, SHOP;

	public String key() {
		return name().toLowerCase(Locale.ROOT);
	}

	/** 'shop' 만 SHOP. 행 없음·다른 값·표 없음(42P01 — Flyway 전 새 DB)은 CMS 다(fail-closed). 그 밖의 SQL 오류는 던진다. */
	public static SiteMode read(Connection c) throws SQLException {
		try (Statement s = c.createStatement();
				ResultSet r = s.executeQuery("SELECT value FROM settings WHERE key = 'site.type'")) {
			return r.next() && "shop".equals(r.getString(1)) ? SHOP : CMS;
		}
		catch (SQLException e) {
			if ("42P01".equals(e.getSQLState())) {
				return CMS;
			}
			throw e;
		}
	}
}
