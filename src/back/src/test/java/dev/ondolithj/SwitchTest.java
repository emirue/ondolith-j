package dev.ondolithj;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.CommerceModule;
import dev.ondolithj.config.ConfigFile;
import dev.ondolithj.shared.SiteMode;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

@Testcontainers
class SwitchTest {

	static final String DB_PASS = "pg-pass-switch";

	static final AtomicInteger SEQ = new AtomicInteger();

	@Container
	static PostgreSQLContainer pg = new TestPostgres("postgres:18-alpine");

	@TempDir
	Path dir;

	@BeforeAll
	static void role() throws SQLException {
		admin("CREATE ROLE app LOGIN PASSWORD '" + DB_PASS + "'");
	}

	@AfterEach
	void stop() {
		var c = Launcher.current();
		if (c != null) {
			c.close();
		}
		Launcher.exitHandler = System::exit;
	}

	static void admin(String sql) throws SQLException {
		try (Connection c = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())) {
			c.createStatement().execute(sql);
		}
	}

	String newDb() throws SQLException {
		String db = "s" + SEQ.incrementAndGet();
		admin("CREATE DATABASE " + db + " OWNER app");
		return db;
	}

	String jdbc(String db) {
		return "jdbc:postgresql://" + pg.getHost() + ":" + pg.getMappedPort(5432) + "/" + db;
	}

	/** 루프백에서 빈 포트. 와일드카드로 고르면 다른 프로세스가 127.0.0.1 에 쥔 포트를 고를 수 있다(SO_REUSEADDR). */
	static int freePort() throws IOException {
		try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			return s.getLocalPort();
		}
	}

	String body(String db) {
		return JsonMapper.builder().build().writeValueAsString(Map.ofEntries(Map.entry("db_host", pg.getHost()),
				Map.entry("db_port", pg.getMappedPort(5432)), Map.entry("db_user", "app"),
				Map.entry("db_password", DB_PASS), Map.entry("db_name", db), Map.entry("db_sslmode", "disable"),
				Map.entry("site_name", "전환 사이트"), Map.entry("site_type", "shop"),
				Map.entry("site_url", "http://site.ondolith.test"), Map.entry("admin_email", "admin@ondolith.test"),
				Map.entry("admin_password", "admin-pass-switch"), Map.entry("admin_password_confirm", "admin-pass-switch")));
	}

	/** 1초 간격으로 health 가 running 이 될 때까지. 연결 실패는 전환 중이라 다시 본다. */
	static boolean waitRunning(TestHttp http, int seconds) throws InterruptedException {
		for (int i = 0; i < seconds; i++) {
			try {
				if (http.get("/api/health").body().contains("\"state\":\"running\"")) {
					return true;
				}
			} catch (IOException e) {
				// 전환 중
			}
			Thread.sleep(1000);
		}
		return false;
	}

	/** 1초 간격으로 /api/site 의 type 이 그 값이 될 때까지. 연결 실패·5xx 는 재기동 중이라 다시 본다. */
	static boolean waitType(TestHttp http, String type, int seconds) throws InterruptedException {
		for (int i = 0; i < seconds; i++) {
			try {
				HttpResponse<String> r = http.get("/api/site");
				if (r.statusCode() == 200 && r.body().contains("\"type\":\"" + type + "\"")) {
					return true;
				}
			} catch (IOException e) {
				// 재기동 중
			}
			Thread.sleep(1000);
		}
		return false;
	}

	long count(String db, String sql) throws SQLException {
		try (Connection c = DriverManager.getConnection(jdbc(db), "app", DB_PASS); ResultSet r = c.createStatement().executeQuery(sql)) {
			r.next();
			return r.getLong(1);
		}
	}

	Path install(int port, String db) throws Exception {
		Path config = dir.resolve("ondolith-j.properties");
		Launcher.startInstall(config, "--server.port=" + port, "--server.address=127.0.0.1");
		TestHttp http = new TestHttp("http://127.0.0.1:" + port);
		assertThat(http.post("/api/install", body(db)).statusCode()).isEqualTo(202);
		assertThat(waitRunning(http, 30)).isTrue();
		return config;
	}

	@Test
	void 설치_뒤_같은_포트에서_운영으로_바뀐다() throws Exception {
		int port = freePort();
		install(port, newDb());
		TestHttp http = new TestHttp("http://127.0.0.1:" + port);
		assertThat(http.post("/api/install", "{}").statusCode()).isEqualTo(404);
		HttpResponse<String> site = http.get("/api/site");
		assertThat(site.statusCode()).isEqualTo(200);
		assertThat(site.body()).contains("\"name\":\"전환 사이트\"").contains("\"type\":\"shop\"");
	}

	@Test
	void 설정_파일이_있으면_운영으로_뜬다() throws Exception {
		Path config = install(freePort(), newDb());
		Launcher.current().close();
		assertThat(Launcher.run(new String[] { "--config=" + config, "--server.port=0" })).isZero();
		TestHttp http = TestHttp.of(Launcher.current());
		assertThat(http.get("/api/site").body()).contains("\"name\":\"전환 사이트\"");
		assertThat(http.get("/api/health").body()).contains("\"state\":\"running\"");
		// 사이트 모듈 없이 뜨면 앱 API·A-213 이 없다(사이트 확장 스펙 4절 PR1 — 확장이 없으면 404)
		assertThat(http.get("/api/app/v1/notes").statusCode()).isEqualTo(404);
		assertThat(http.get("/api/admin/app-api").statusCode()).isEqualTo(404);
	}

	@Test
	void 운영_컨텍스트가_못_뜨면_종료_1() throws Exception {
		AtomicInteger code = new AtomicInteger(-1);
		Launcher.exitHandler = code::set;
		ConfigFile bad = new ConfigFile("jdbc:postgresql://127.0.0.1:" + freePort() + "/none", "app", "x",
				URI.create("http://site.ondolith.test"), false, ConfigFile.newSealKey(), dir.resolve("u"), dir.resolve("b"),
				Instant.now());
		var installCtx = Launcher.startInstall(dir.resolve("ondolith-j.properties"), "--server.port=0");
		Launcher.switchToRunning(installCtx, bad, null, new String[] { "--server.port=0",
				"--spring.datasource.hikari.initialization-fail-timeout=1" });
		assertThat(code.get()).isEqualTo(1);
		assertThat(installCtx.isActive()).isFalse();
	}

	@Test
	void 마이그레이션이_실패하면_운영으로_뜨지_않는다() throws Exception {
		String db = newDb();
		ConfigFile config = new ConfigFile(jdbc(db), "app", DB_PASS, URI.create("http://site.ondolith.test"), false,
				ConfigFile.newSealKey(), dir.resolve("u"), dir.resolve("b"), Instant.now());
		assertThatThrownBy(() -> Launcher.startRunning(config, "--server.port=0",
				"--spring.flyway.locations=classpath:db/migration,classpath:db/failing"))
			// 접속 실패 같은 다른 이유로 못 뜬 것이 아님을 확인한다
			.hasStackTraceContaining("V9999__fails.sql")
			.hasStackTraceContaining("division by zero");
		try (Connection c = DriverManager.getConnection(jdbc(db), "app", DB_PASS);
				ResultSet r = c.createStatement().executeQuery("SELECT to_regclass('public.half_done')::text")) {
			r.next();
			assertThat(r.getString(1)).isNull();
		}
	}

	@Test
	void P3A1_4_설치에서_shop_을_고르면_첫_운영_컨텍스트가_shop_이다() throws Exception {
		install(freePort(), newDb());
		var ctx = Launcher.current();
		assertThat(ctx.getBean(SiteMode.class)).isEqualTo(SiteMode.SHOP);
		assertThat(ctx.getBeanNamesForType(CommerceModule.class)).isNotEmpty();
	}

	/**
	 * 3-A1 스펙 2.4·P3A1-6: 설치 사이트(shop)를 cms 로, 다시 shop 으로 바꾼다. 같은 포트에 새 컨텍스트가 뜨고, 세션(DB)과 CSRF(쿠키)가 남아
	 * 같은 클라이언트로 이어서 부른다. 로그인 직후라 재인증 창이 열려 있다.
	 */
	@Test
	@Timeout(180)
	void P3A1_6_유형을_바꾸면_같은_포트에_새_컨텍스트가_뜨고_세션과_카테고리가_남는다() throws Exception {
		AtomicInteger code = new AtomicInteger(-1);
		Launcher.exitHandler = code::set;
		int port = freePort();
		String db = newDb();
		install(port, db);
		TestHttp http = new TestHttp("http://127.0.0.1:" + port);
		assertThat(http.post("/api/auth/login", AuthFixture.loginBody("admin@ondolith.test", "admin-pass-switch")).statusCode())
			.isEqualTo(204);
		try (Connection c = DriverManager.getConnection(jdbc(db), "app", DB_PASS)) {
			c.createStatement().execute("INSERT INTO categories (name, slug) VALUES ('시험', 'switch-cat')");
		}
		var first = Launcher.current();
		assertThat(http.post("/api/admin/site-type", "{\"type\":\"cms\"}").statusCode()).isEqualTo(202);
		assertThat(waitType(http, "cms", 60)).isTrue();
		assertThat(http.get("/api/admin/shop/categories").statusCode()).isEqualTo(404);
		assertThat(count(db, "SELECT count(*) FROM categories")).isEqualTo(1);
		assertThat(count(db, "SELECT count(*) FROM operation_logs WHERE action = 'settings.update' AND summary = 'site.type=cms'"))
			.isEqualTo(1);
		assertThat(first.isActive()).isFalse();
		// run() 이 돌아와야 current 가 바뀐다 — 웹 서버는 그보다 먼저 받는다
		for (int i = 0; i < 100 && Launcher.current() == first; i++) {
			Thread.sleep(100);
		}
		assertThat(Launcher.current()).isNotSameAs(first);
		assertThat(http.post("/api/admin/site-type", "{\"type\":\"shop\"}").statusCode()).isEqualTo(202);
		assertThat(waitType(http, "shop", 60)).isTrue();
		HttpResponse<String> list = http.get("/api/admin/shop/categories");
		assertThat(list.statusCode()).as(list.body()).isEqualTo(200);
		assertThat(list.body()).contains("\"slug\":\"switch-cat\"");
		assertThat(code.get()).isEqualTo(-1);
	}
}
