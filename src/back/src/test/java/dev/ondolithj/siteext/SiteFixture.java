package dev.ondolithj.siteext;

import dev.ondolithj.TestPostgres;
import dev.ondolithj.auth.AuthFixture;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * 사이트 시험이 함께 쓰는 컨테이너 하나. 시험마다 그 안에 database 를 따로 만들어, 사이트가 만드는 site_* 표와 site_flyway_schema_history 가 서로·다른 시험에
 * 보이지 않게 한다. 컨테이너와 공유 컨텍스트는 JVM 이 끝날 때 함께 끝난다(Testcontainers 가 컨테이너를 치운다).
 */
public final class SiteFixture {

	/** 원본 확인 값(가짜). 공유 컨텍스트가 켜 두어 시험이 X-Forwarded-For 로 IP 를 바꾼다. */
	public static final String ORIGIN_SECRET = "not-a-real-origin-secret-site0000000";

	// 기본 계정·비밀번호 test 는 시험 이메일에 들어 있어 쓰지 않는다(AuthFixture 와 같은 까닭)
	public static final PostgreSQLContainer PG = new TestPostgres("postgres:18-alpine").withUsername("fixture_owner")
		.withPassword("pg-pass-2b7e");

	private static final AtomicInteger SEQ = new AtomicInteger();

	private static AuthFixture app;

	private SiteFixture() {
	}

	/** 새 database 이름. 처음 부르면 컨테이너를 띄운다. */
	public static synchronized String newDatabase() throws SQLException {
		PG.start();
		String db = "site" + SEQ.incrementAndGet();
		try (Connection c = DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword())) {
			c.createStatement().execute("CREATE DATABASE " + db);
		}
		return db;
	}

	public static String url(String db) {
		return PG.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + db + "$1");
	}

	/**
	 * 예제 사이트로 띄운 운영 컨텍스트 하나(AppApiTest·AppApiSettingsTest 가 함께 쓴다 — 새 컨텍스트를 줄인다). 설정이 같아야 하므로 인자는 여기서만 정한다.
	 * 시험끼리 상태를 나누므로 각 시험은 켜기·키·IP 를 스스로 정한다. 닫혀 있으면 새로 띄운다 — startRunning 이 Launcher.current 를 이것으로 바꾸므로,
	 * 다음 클래스의 @AfterEach 가 자기 컨텍스트를 못 띄운 채 Launcher.current().close() 를 부르면 닫힌다(SwitchTest 「마이그레이션이 실패하면」).
	 */
	public static synchronized AuthFixture app() throws Exception {
		if (app == null || !app.ctx.isActive()) {
			AuthFixture f = new AuthFixture(PG, newDatabase());
			f.site = example.site.ExampleSite.class;
			app = f.start(false, "--ondolithj.origin-secret=" + ORIGIN_SECRET);
		}
		return app;
	}
}
