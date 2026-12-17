package dev.ondolithj.siteext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.ondolithj.Launcher;
import dev.ondolithj.config.ConfigFile;
import java.net.URI;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 사이트 Flyway(사이트 확장 스펙 2.5). 컨텍스트 없이 Flyway 를 직접 돌리고, 「실패하면 뜨지 않는다」 한 건만 운영 컨텍스트로 본다.
 * 시험마다 SiteFixture 컨테이너 안의 새 database 다.
 */
class SiteMigrationsTest {

	@TempDir
	Path dir;

	/** Boot 의 Flyway 빈과 같은 위치·기록 표(기본값). */
	static Flyway core(String db) {
		return Flyway.configure().dataSource(SiteFixture.url(db), SiteFixture.PG.getUsername(), SiteFixture.PG.getPassword())
			.locations("classpath:db/migration").load();
	}

	static List<String> rows(String db, String sql) throws SQLException {
		try (Connection c = DriverManager.getConnection(SiteFixture.url(db), SiteFixture.PG.getUsername(),
				SiteFixture.PG.getPassword()); ResultSet r = c.createStatement().executeQuery(sql)) {
			List<String> out = new ArrayList<>();
			while (r.next()) {
				out.add(r.getString(1));
			}
			return out;
		}
	}

	static List<String> tables(String db) throws SQLException {
		return rows(db, "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public' ORDER BY 1");
	}

	@Test
	void 사이트_SQL_은_site_로_시작하는_표만_만들고_고치고_지운다() {
		assertThat(SiteMigrations.problems("V1__ok.sql", """
				-- CREATE TABLE users 는 주석이라 보지 않는다
				CREATE TABLE site_a (id int);
				create unlogged table if not exists public.site_b();
				ALTER TABLE IF EXISTS ONLY site_a ADD COLUMN x int;
				/* DROP TABLE users */
				DROP TABLE site_a, "site_b" CASCADE;
				""")).isEmpty();
		assertThat(SiteMigrations.problems("V1__x.sql", "CREATE TABLE notes (id int);")).singleElement().asString()
			.contains("V1__x.sql").contains("notes");
		assertThat(SiteMigrations.problems("V1__x.sql", "ALTER TABLE users ADD COLUMN x int;")).singleElement().asString()
			.contains("users");
		assertThat(SiteMigrations.problems("V1__x.sql", "DROP TABLE site_a, users;")).singleElement().asString()
			.contains("users");
		assertThat(SiteMigrations.problems("V1__x.sql", "CREATE TEMP TABLE other.site_x (id int);")).hasSize(1);
		assertThat(SiteMigrations.problems("V1__x.sql", "CREATE TABLE \"Site_X\" (id int);")).hasSize(1);
	}

	/** 문자열 안의 -- 와 /* 는 주석이 아니다 — 주석으로 지우면 뒤 문장이 검사에서 사라진다. */
	@Test
	void 문자열_속_주석_기호로_뒤_문장을_숨기지_못한다() {
		for (String sql : List.of("INSERT INTO site_a VALUES ('a--b'); DROP TABLE users;",
				"INSERT INTO site_a VALUES ('/*'); DROP TABLE users; SELECT '*/';",
				"INSERT INTO site_a VALUES (E'a\\'--'); DROP TABLE users;",
				"INSERT INTO site_a VALUES ('it''s --'); DROP TABLE users;",
				"INSERT INTO site_a VALUES ($$a--b$$); DROP TABLE users;",
				"INSERT INTO site_a VALUES ($q$it's$q$); DROP TABLE users; SELECT 'x';",
				"DO $body$ BEGIN DROP TABLE users; END $body$;")) {
			assertThat(SiteMigrations.problems("V1__x.sql", sql)).as(sql).singleElement().asString().contains("users");
		}
		assertThat(SiteMigrations.problems("V1__ok.sql", "INSERT INTO site_a VALUES ('DROP TABLE users'), (\"x--y\");")).isEmpty();
	}

	/** 따옴표 없는 이름은 PostgreSQL 이 소문자로 접는다. 글자가 아닌 이름도 놓치지 않는다. */
	@Test
	void 따옴표_없는_표_이름은_대소문자를_가리지_않는다() {
		assertThat(SiteMigrations.problems("V1__ok.sql", "CREATE TABLE SITE_X (id int); ALTER TABLE PUBLIC.Site_Y ADD c int;")).isEmpty();
		assertThat(SiteMigrations.problems("V1__x.sql", "CREATE TABLE \"public\".\"Site_Z\" (id int);")).hasSize(1);
		assertThat(SiteMigrations.problems("V1__x.sql", "CREATE TABLE 사용자 (id int);")).hasSize(1);
	}

	@Test
	void 코어_표가_있는_DB_에서_사이트_V1_이_돌고_코어_기록표에는_사이트_행이_없다() throws Exception {
		String db = SiteFixture.newDatabase();
		SiteMigrations.migrate(core(db), SiteMigrations.LOCATION);
		assertThat(rows(db, "SELECT body FROM site_notes")).containsExactly("첫 메모");
		assertThat(rows(db, "SELECT version FROM site_flyway_schema_history WHERE success AND version <> '0' ORDER BY installed_rank"))
			.containsExactly("1");
		assertThat(rows(db, "SELECT count(*) FROM flyway_schema_history WHERE script LIKE '%site%'")).containsExactly("0");
		assertThat(rows(db, "SELECT to_regclass('public.users')::text")).containsExactly("users");
	}

	@Test
	void site_밖_표는_마이그레이션_전에_거부한다() throws Exception {
		String db = SiteFixture.newDatabase();
		assertThatThrownBy(() -> SiteMigrations.migrate(core(db), "classpath:db/site-bad"))
			.hasMessageContaining("V1__touch_core.sql").hasMessageContaining("notes");
		// 코어도 돌지 않았다 — 검사가 둘보다 먼저다
		assertThat(tables(db)).isEmpty();
	}

	@Test
	void Java_마이그레이션은_받지_않는다() throws Exception {
		String db = SiteFixture.newDatabase();
		assertThatThrownBy(() -> SiteMigrations.migrate(core(db), "classpath:db/sitejava"))
			.hasMessageContaining("V1__java_fixture");
		assertThat(tables(db)).isEmpty();
	}

	@Test
	void 사이트_마이그레이션이_실패하면_운영_컨텍스트가_뜨지_않는다() throws Exception {
		String db = SiteFixture.newDatabase();
		// 코어를 먼저 돌리고 사이트 V1 이 만들 표를 둔다 — 컨텍스트에서 코어는 할 일이 없고 사이트 V1 의 CREATE TABLE 이 실패한다
		core(db).migrate();
		try (Connection c = DriverManager.getConnection(SiteFixture.url(db), SiteFixture.PG.getUsername(),
				SiteFixture.PG.getPassword())) {
			c.createStatement().execute("CREATE TABLE site_notes (x int)");
		}
		ConfigFile config = new ConfigFile(SiteFixture.url(db), SiteFixture.PG.getUsername(), SiteFixture.PG.getPassword(),
				URI.create("http://site.ondolith.test"), false, ConfigFile.newSealKey(), dir.resolve("u"), dir.resolve("b"),
				Instant.now());
		assertThatThrownBy(() -> Launcher.startRunning(config, example.site.ExampleSite.class, "--server.port=0",
				"--server.address=127.0.0.1").close())
			.hasStackTraceContaining("V1__site_notes.sql").hasStackTraceContaining("already exists");
		assertThat(rows(db, "SELECT count(*) FROM site_flyway_schema_history WHERE version = '1' AND success"))
			.containsExactly("0");
	}

	@Test
	void 사이트_모듈은_dev_ondolithj_밖이어야_한다() {
		ConfigFile config = new ConfigFile("jdbc:postgresql://127.0.0.1:1/none", "x", "x", URI.create("http://site.ondolith.test"),
				false, ConfigFile.newSealKey(), dir.resolve("u"), dir.resolve("b"), Instant.now());
		assertThatThrownBy(() -> Launcher.startRunning(config, SiteExtensionModule.class))
			.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("dev.ondolithj 밖");
	}
}
