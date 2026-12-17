package dev.ondolithj;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.ondolithj.auth.AuthFixture;
import java.io.InputStream;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Testcontainers
class MigrationTest {

	@Container
	static PostgreSQLContainer pg = new TestPostgres("postgres:18-alpine");

	Flyway flyway(String... locations) {
		return Flyway.configure().dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword()).locations(locations)
			.cleanDisabled(false).load();
	}

	List<String> rows(String sql) throws SQLException {
		try (Connection c = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
				ResultSet r = c.createStatement().executeQuery(sql)) {
			List<String> out = new ArrayList<>();
			while (r.next()) {
				out.add(r.getString(1));
			}
			return out;
		}
	}

	void exec(String sql, Object... params) throws SQLException {
		try (Connection c = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
				PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			s.execute();
		}
	}

	@Test
	void V1_이_네_표와_내장_역할을_만든다() throws SQLException {
		Flyway f = Flyway.configure().dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())
			.locations("classpath:db/migration").target("1").cleanDisabled(false).load();
		f.clean();
		f.migrate();
		assertThat(rows("SELECT table_name FROM information_schema.tables WHERE table_schema = 'public' AND table_name <> 'flyway_schema_history'"))
			.containsExactlyInAnyOrder("users", "roles", "user_roles", "settings");
		assertThat(rows("SELECT key FROM roles ORDER BY key")).containsExactly("admin", "anonymous", "editor", "member", "operator");
		assertThat(rows("SELECT key FROM roles WHERE is_superuser")).containsExactly("admin");
	}

	@Test
	void 실패한_마이그레이션은_원복된다() throws SQLException {
		Flyway f = flyway("classpath:db/migration", "classpath:db/failing");
		f.clean();
		assertThatThrownBy(f::migrate).isInstanceOf(FlywayException.class);
		assertThat(rows("SELECT table_name FROM information_schema.tables WHERE table_name = 'half_done'")).isEmpty();
		assertThat(rows("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank")).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13", "14", "15", "16", "17", "18", "19", "20", "21", "22", "23", "24", "25", "26", "27", "28", "29", "30", "31", "32", "33", "34", "35", "36", "37");
	}

	@Test
	void V2_가_권한과_세션_표를_만들고_admin_access_를_심는다() throws SQLException {
		Flyway f = Flyway.configure().dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())
			.locations("classpath:db/migration").target("2").cleanDisabled(false).load();
		f.clean();
		f.migrate();
		assertThat(rows("SELECT key FROM permissions")).containsExactly("admin.access");
		assertThat(rows("SELECT r.key FROM role_permissions rp JOIN roles r ON r.id = rp.role_id "
				+ "JOIN permissions p ON p.id = rp.permission_id WHERE p.key = 'admin.access' ORDER BY r.key"))
			.containsExactly("editor", "operator");
		assertThat(rows("SELECT table_name FROM information_schema.tables WHERE table_schema = 'public' "
				+ "AND table_name IN ('spring_session', 'spring_session_attributes') ORDER BY table_name"))
			.containsExactly("spring_session", "spring_session_attributes");
		assertThatThrownBy(() -> rows("INSERT INTO permissions (key) VALUES ('Admin') RETURNING key"))
			.isInstanceOf(SQLException.class);
		assertThatThrownBy(() -> rows("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id "
				+ "FROM roles r, permissions p WHERE r.key = 'editor' AND p.key = 'admin.access' RETURNING id"))
			.isInstanceOf(SQLException.class);
	}

	String permsOf(String role) {
		return "SELECT p.key FROM role_permissions rp JOIN roles r ON r.id = rp.role_id "
				+ "JOIN permissions p ON p.id = rp.permission_id WHERE r.key = '" + role + "'";
	}

	@Test
	void V3_가_관리자_권한_셋을_심고_operator_에만_준다() throws SQLException {
		Flyway f = Flyway.configure().dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())
			.locations("classpath:db/migration").target("3").cleanDisabled(false).load();
		f.clean();
		f.migrate();
		assertThat(rows("SELECT key FROM permissions"))
			.containsExactlyInAnyOrder("admin.access", "settings.view", "settings.update", "log.view");
		assertThat(rows(permsOf("operator")))
			.containsExactlyInAnyOrder("admin.access", "settings.view", "settings.update", "log.view");
		assertThat(rows(permsOf("editor"))).containsExactly("admin.access");
		for (String role : List.of("admin", "member", "anonymous")) {
			assertThat(rows(permsOf(role))).as(role).isEmpty();
		}
	}

	@Test
	void V4_가_사용자_역할_권한_여섯을_심고_operator_에는_보기_둘만_준다() throws SQLException {
		Flyway f = Flyway.configure().dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())
			.locations("classpath:db/migration").target("4").cleanDisabled(false).load();
		f.clean();
		f.migrate();
		assertThat(rows("SELECT key FROM permissions")).containsExactlyInAnyOrder("admin.access", "settings.view",
				"settings.update", "log.view", "user.view", "user.create", "user.update", "role.view", "role.assign",
				"role.manage");
		assertThat(rows(permsOf("operator"))).containsExactlyInAnyOrder("admin.access", "settings.view",
				"settings.update", "log.view", "user.view", "role.view");
		assertThat(rows(permsOf("editor"))).containsExactly("admin.access");
		for (String role : List.of("admin", "member", "anonymous")) {
			assertThat(rows(permsOf(role))).as(role).isEmpty();
		}
	}

	@Test
	void V5_가_pages_표와_권한_다섯을_심고_editor_operator_에만_준다() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		List<String> pagePerms = List.of("page.view", "page.create", "page.update", "page.delete", "page.publish");
		assertThat(rows("SELECT key FROM permissions WHERE key LIKE 'page.%'")).containsExactlyInAnyOrderElementsOf(pagePerms);
		// V7 의 menu.manage, V8 의 theme.view·theme.activate, V10 의 theme.upload, V11 의 user.reset_password, V13 의 게시판 여덟까지 28
		assertThat(rows("SELECT count(*) FROM permissions")).containsExactly("38");
		for (String role : List.of("editor", "operator")) {
			assertThat(rows(permsOf(role) + " AND p.key LIKE 'page.%'")).as(role).containsExactlyInAnyOrderElementsOf(pagePerms);
		}
		assertThat(rows(permsOf("editor"))).hasSize(13);
		for (String role : List.of("admin", "member", "anonymous")) {
			assertThat(rows(permsOf(role))).as(role).isEmpty();
		}
		exec("INSERT INTO pages (slug, title, body_html) VALUES ('ok-1', 't', '')");
		assertThat(rows("SELECT status FROM pages WHERE slug = 'ok-1'")).containsExactly("draft");
		exec("INSERT INTO pages (slug, title, body_html) VALUES (?, ?, ?)", "a".repeat(100), "가".repeat(200), "b".repeat(200_000));
		// 형식·길이·중복, 제목 길이, 본문 길이, 상태
		for (Object[] bad : List.of(new Object[] { "Foo", "t", "", "draft" }, new Object[] { "-a", "t", "", "draft" },
				new Object[] { "a/b", "t", "", "draft" }, new Object[] { "about\n", "t", "", "draft" },
				new Object[] { "a".repeat(101), "t", "", "draft" }, new Object[] { "ok-1", "t", "", "draft" },
				new Object[] { "ok-2", "", "", "draft" }, new Object[] { "ok-3", "가".repeat(201), "", "draft" },
				new Object[] { "ok-4", "t", "b".repeat(200_001), "draft" }, new Object[] { "ok-5", "t", "", "Published" })) {
			assertThatThrownBy(() -> exec("INSERT INTO pages (slug, title, body_html, status) VALUES (?, ?, ?, ?)", bad))
				.as("%s", bad[0]).isInstanceOf(SQLException.class);
		}
		assertThat(rows("SELECT count(*) FROM pages")).containsExactly("2");
	}

	/** 1-C4 스펙 6.2: DB CHECK 가 못 막는 값(점 마디 다섯·포트 둘). 앱(LinkCheck)만 막는다. */
	static final List<String> APP_ONLY = List.of("/.//evil.example", "/a/..//evil.example", "/%2e//evil.example",
			"/%2E%2E//evil.example", "/a/./b", "http://a.example:99999/", "http://a.example:0/");

	@Test
	void V7_이_menus_표와_CHECK_둑을_만든다() throws Exception {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		JsonNode links;
		try (InputStream in = MigrationTest.class.getResourceAsStream("/richtext/links.json")) {
			links = JsonMapper.builder().build().readTree(in);
		}
		List<String> allow = new ArrayList<>();
		links.get("allow").forEach(v -> allow.add(v.asString()));
		List<String> reject = new ArrayList<>();
		links.get("reject").forEach(v -> reject.add(v.asString()));
		assertThat(allow).hasSize(9);
		for (String url : allow) {
			exec("INSERT INTO menus (title, url) VALUES ('t', ?)", url);
		}
		assertThat(reject).containsAll(APP_ONLY);
		List<String> dbRejects = reject.stream().filter(v -> !APP_ONLY.contains(v)).toList();
		assertThat(dbRejects).hasSize(33);
		for (String url : dbRejects) {
			assertThatThrownBy(() -> exec("INSERT INTO menus (title, url) VALUES ('t', ?)", url)).as("[%s]", url)
				.isInstanceOf(SQLException.class);
		}
		for (String url : APP_ONLY) {
			exec("INSERT INTO menus (title, url) VALUES ('t', ?)", url);
		}
		assertThat(rows("SELECT count(*) FROM menus")).containsExactly("16");

		UUID parent = UUID.fromString(rows("INSERT INTO menus (title, url) VALUES ('p', '/') RETURNING id").get(0));
		assertThatThrownBy(() -> exec("UPDATE menus SET parent_id = id WHERE id = ?", parent)).isInstanceOf(SQLException.class);
		for (String title : List.of("", "가".repeat(51))) {
			assertThatThrownBy(() -> exec("INSERT INTO menus (title, url) VALUES (?, '/')", title)).as("[%s]", title)
				.isInstanceOf(SQLException.class);
		}
		exec("INSERT INTO menus (title, url) VALUES (?, '/')", "가".repeat(50));
		exec("INSERT INTO menus (title, url, parent_id) VALUES ('c', '/c', ?)", parent);
		exec("DELETE FROM menus WHERE id = ?", parent);
		assertThat(rows("SELECT count(*) FROM menus WHERE title IN ('p', 'c')")).containsExactly("0");

		assertThat(rows("SELECT r.key FROM role_permissions rp JOIN roles r ON r.id = rp.role_id "
				+ "JOIN permissions p ON p.id = rp.permission_id WHERE p.key = 'menu.manage'")).containsExactly("operator");
		assertThat(rows("SELECT count(*) FROM permissions")).containsExactly("38");
	}

	/** 1-D 스펙 4절: definition 은 객체·4096 B 이하, 키는 소문자 형식. 선언의 의미는 DB 가 아니라 ThemeSpec 이 검사한다. */
	@Test
	void V8_이_themes_표와_CHECK_를_만든다() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		for (String key : List.of("Ocean", "a".repeat(33), "o_cean", "", "1ocean", "-ocean")) {
			assertThatThrownBy(() -> exec("INSERT INTO themes (key, definition) VALUES (?, '{}'::jsonb)", key)).as("[%s]", key)
				.isInstanceOf(SQLException.class);
		}
		// 크기 상한은 V33 이 4096 → 131072 로 올렸다(6-J1 — screens 가 든 선언). 최신 판의 상한을 넘는 값으로 본다
		for (String definition : List.of("[]", "\"x\"", "1", "null", "{\"a\":\"" + "x".repeat(131100) + "\"}")) {
			assertThatThrownBy(() -> exec("INSERT INTO themes (key, definition) VALUES ('ocean', ?::jsonb)", definition))
				.as("[%.20s]", definition).isInstanceOf(SQLException.class);
		}
		assertThatThrownBy(() -> exec("INSERT INTO themes (key, definition) VALUES ('ocean', NULL)")).isInstanceOf(SQLException.class);
		exec("INSERT INTO themes (key, definition) VALUES (?, '{\"format\":1}'::jsonb)", "a".repeat(32));
		exec("INSERT INTO themes (key, definition) VALUES ('ocean', '{\"format\":1}'::jsonb)");
		assertThatThrownBy(() -> exec("INSERT INTO themes (key, definition) VALUES ('ocean', '{}'::jsonb)"))
			.isInstanceOf(SQLException.class);
		assertThat(rows("SELECT count(*) FROM themes")).containsExactly("2");

		for (String perm : List.of("theme.view", "theme.activate")) {
			assertThat(rows("SELECT r.key FROM role_permissions rp JOIN roles r ON r.id = rp.role_id "
					+ "JOIN permissions p ON p.id = rp.permission_id WHERE p.key = '" + perm + "'")).as(perm).containsExactly("operator");
		}
		assertThat(rows("SELECT count(*) FROM permissions")).containsExactly("38");
	}

	/** 1-D 스펙 4절: theme.upload 는 어떤 내장 역할에도 없다(admin 은 superuser 라 행이 없다). 내장 키는 표에 둘 수 없다(M-2). */
	@Test
	void V10_이_theme_upload_를_심고_어떤_역할에도_주지_않고_내장_키를_막는다() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		assertThat(rows("SELECT key FROM permissions WHERE key = 'theme.upload'")).containsExactly("theme.upload");
		assertThat(rows("SELECT count(*) FROM role_permissions rp JOIN permissions p ON p.id = rp.permission_id "
				+ "WHERE p.key = 'theme.upload'")).containsExactly("0");
		assertThat(rows("SELECT count(*) FROM permissions")).containsExactly("38");
		for (String key : List.of("default", "dark")) {
			assertThatThrownBy(() -> exec("INSERT INTO themes (key, definition) VALUES (?, '{}'::jsonb)", key)).as(key)
				.isInstanceOf(SQLException.class);
		}
		exec("INSERT INTO themes (key, definition) VALUES ('darkish', '{}'::jsonb)");
		assertThat(rows("SELECT count(*) FROM themes")).containsExactly("1");
	}

	/** 직접 DB 를 고쳐 이미 내장 키 행이 든 설치(M-2)에서도 V10 이 멈추지 않는다 — 기존 행은 두고 새 행만 막는다. */
	@Test
	void V10_은_내장_키_행이_이미_있는_DB_도_올라가고_새_내장_키_행만_막는다() throws SQLException {
		Flyway to9 = Flyway.configure().dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())
			.locations("classpath:db/migration").target("9").cleanDisabled(false).load();
		to9.clean();
		to9.migrate();
		exec("INSERT INTO themes (key, definition) VALUES ('dark', '{}'::jsonb)");
		flyway("classpath:db/migration").migrate();
		assertThat(rows("SELECT key FROM themes")).containsExactly("dark");
		assertThat(rows("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank").getLast()).isEqualTo("37");
		assertThatThrownBy(() -> exec("INSERT INTO themes (key, definition) VALUES ('default', '{}'::jsonb)"))
			.isInstanceOf(SQLException.class);
	}

	/** 1-E 스펙 6.1: 토큰은 SHA-256(32바이트)만 저장하고 같은 해시는 하나뿐, 사용자를 지우면 함께 사라진다. 권한은 어떤 내장 역할에도 없다. */
	@Test
	void V11_이_재설정_토큰_표와_user_reset_password_를_만들고_어느_역할에도_주지_않는다() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		UUID user = UUID.fromString(rows("INSERT INTO users (email, password_hash) VALUES ('reset@ondolith.test', 'x') RETURNING id").get(0));
		String insert = "INSERT INTO password_reset_tokens (user_id, token_hash, expires_at) VALUES (?, ?, now())";
		assertThatThrownBy(() -> exec(insert, user, new byte[31]))
			.isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
		exec(insert, user, new byte[32]);
		assertThatThrownBy(() -> exec(insert, user, new byte[32]))
			.isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23505"));
		assertThat(rows("SELECT count(*) FROM password_reset_tokens")).containsExactly("1");
		exec("DELETE FROM users WHERE id = ?", user);
		assertThat(rows("SELECT count(*) FROM password_reset_tokens")).containsExactly("0");
		assertThat(rows("SELECT indexname FROM pg_indexes WHERE tablename = 'password_reset_tokens' AND indexname LIKE '%user_id%'"))
			.containsExactly("password_reset_tokens_user_id_idx");

		assertThat(rows("SELECT key FROM permissions WHERE key = 'user.reset_password'")).containsExactly("user.reset_password");
		assertThat(rows("SELECT count(*) FROM role_permissions rp JOIN permissions p ON p.id = rp.permission_id "
				+ "WHERE p.key = 'user.reset_password'")).containsExactly("0");
		assertThat(rows("SELECT count(*) FROM permissions")).containsExactly("38");
	}

	/** 1-E 스펙 7.1: 확인 표는 재설정 표와 모양이 같다. 백필은 인증 시각이 빈 행(비활성 포함)만 채운다 — 업그레이드 로그인이 403 으로 잠기지 않게. */
	@Test
	void V12_가_확인_표와_목록_인덱스를_만들고_인증_시각이_빈_행만_채운다() throws SQLException {
		Flyway to11 = Flyway.configure().dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())
			.locations("classpath:db/migration").target("11").cleanDisabled(false).load();
		to11.clean();
		to11.migrate();
		exec("INSERT INTO users (email, password_hash) VALUES ('v12-active@ondolith.test', 'x')");
		exec("INSERT INTO users (email, password_hash, is_active) VALUES ('v12-inactive@ondolith.test', 'x', false)");
		exec("INSERT INTO users (email, password_hash, email_verified_at) VALUES ('v12-kept@ondolith.test', 'x', '2026-01-02T03:04:05Z')");
		flyway("classpath:db/migration").migrate();
		assertThat(rows("SELECT count(*) FROM users WHERE email IN ('v12-active@ondolith.test', 'v12-inactive@ondolith.test') "
				+ "AND email_verified_at IS NOT NULL")).containsExactly("2");
		assertThat(rows("SELECT email_verified_at = timestamptz '2026-01-02T03:04:05Z' FROM users WHERE email = 'v12-kept@ondolith.test'"))
			.containsExactly("t");

		UUID user = UUID.fromString(rows("SELECT id FROM users WHERE email = 'v12-active@ondolith.test'").get(0));
		String insert = "INSERT INTO email_verification_tokens (user_id, token_hash, expires_at) VALUES (?, ?, now())";
		assertThatThrownBy(() -> exec(insert, user, new byte[31]))
			.isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
		exec(insert, user, new byte[32]);
		assertThatThrownBy(() -> exec(insert, user, new byte[32]))
			.isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23505"));
		assertThat(rows("SELECT count(*) FROM email_verification_tokens")).containsExactly("1");
		exec("DELETE FROM users WHERE id = ?", user);
		assertThat(rows("SELECT count(*) FROM email_verification_tokens")).containsExactly("0");
		assertThat(rows("SELECT indexname FROM pg_indexes WHERE indexname IN "
				+ "('email_verification_tokens_user_id_idx', 'users_created_at_id_idx') ORDER BY indexname"))
			.containsExactly("email_verification_tokens_user_id_idx", "users_created_at_id_idx");
		assertThat(rows("SELECT count(*) FROM permissions")).containsExactly("38");
	}

	/**
	 * 1-E 스펙 7.1·13.2(E3-1, T25): V11 에서 인증 시각이 NULL 인 설치 관리자가 업그레이드 뒤 403 없이 로그인한다. 운영 컨텍스트가
	 * V12 를 올린다(계획 해석 17 — 컨테이너를 먼저 띄우고 V11 까지 올린 뒤 앱을 띄운다).
	 */
	@Test
	void 업그레이드_뒤_설치_관리자가_403_없이_로그인_204() throws Exception {
		String email = "upgrade-admin@ondolith.test";
		try (AuthFixture f = new AuthFixture()) {
			f.pg.start();
			Flyway.configure().dataSource(f.pg.getJdbcUrl(), f.pg.getUsername(), f.pg.getPassword())
				.locations("classpath:db/migration").target("11").load().migrate();
			UUID id = f.user(email, "admin");
			f.sql("UPDATE users SET email_verified_at = NULL WHERE id = ?", id);
			f.start(false);
			assertThat(f.http().post("/api/auth/login", AuthFixture.loginBody(email, AuthFixture.PASSWORD)).statusCode())
				.isEqualTo(204);
			try (Connection c = f.db();
					PreparedStatement s = c.prepareStatement("SELECT email_verified_at IS NOT NULL FROM users WHERE id = ?")) {
				s.setObject(1, id);
				try (ResultSet r = s.executeQuery()) {
					r.next();
					assertThat(r.getBoolean(1)).isTrue();
				}
			}
		}
	}

	/**
	 * Phase 2 스펙 2.2: 기존 부여는 전역(board_id NULL)으로 남고, 유일성은 (역할, 권한, 게시판)에서 NULL 을 같은 값으로 본다. 게시판을 지우면
	 * 범위 부여만 간다. 시드는 원문 D15 2.5 의 ● 칸이다.
	 */
	@Test
	void V13_이_boards_와_범위_부여를_만들고_기존_부여는_전역으로_남는다() throws SQLException {
		Flyway to12 = Flyway.configure().dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())
			.locations("classpath:db/migration").target("12").cleanDisabled(false).load();
		to12.clean();
		to12.migrate();
		exec("INSERT INTO roles (key, name) VALUES ('mig_probe', '시험')");
		String global = "INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
				+ "WHERE r.key = 'mig_probe' AND p.key = 'log.view'";
		exec(global);
		flyway("classpath:db/migration").migrate();
		String probeGlobal = "SELECT count(*) FROM role_permissions rp JOIN roles r ON r.id = rp.role_id "
				+ "WHERE r.key = 'mig_probe' AND rp.board_id IS NULL";
		assertThat(rows(probeGlobal)).containsExactly("1");
		assertThatThrownBy(() -> exec(global))
			.isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23505"));
		assertThat(rows("SELECT conname || ' ' || pg_get_constraintdef(oid) FROM pg_constraint "
				+ "WHERE conrelid = 'role_permissions'::regclass AND contype = 'u'"))
			// 최신 판: V33(6-J1)이 화면 범위 칸을, V34(6-J3)가 그 테마 키를 유일성에 더했다
			.containsExactly("role_permissions_uniq UNIQUE NULLS NOT DISTINCT (role_id, permission_id, board_id, theme_key, theme_screen)");

		UUID board = UUID.fromString(rows("INSERT INTO boards (slug, name) VALUES ('mig-board', '시험') RETURNING id").get(0));
		String scoped = "INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT r.id, p.id, ? "
				+ "FROM roles r, permissions p WHERE r.key = 'mig_probe' AND p.key = 'log.view'";
		exec(scoped, board);
		assertThatThrownBy(() -> exec(scoped, board))
			.isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23505"));
		exec("DELETE FROM boards WHERE id = ?", board);
		assertThat(rows("SELECT count(*) FROM role_permissions WHERE board_id IS NOT NULL")).containsExactly("0");
		assertThat(rows(probeGlobal)).containsExactly("1");

		String insertBoard = "INSERT INTO boards (slug, name, skin, per_page) VALUES (?, ?, ?, ?)";
		exec(insertBoard, "b".repeat(64), "가".repeat(100), "default", 100);
		// 슬러그 65자·대문자·하이픈 시작·빈 값, 이름 빈 값·101자, 모양 대문자, 쪽당 0·101
		for (Object[] bad : List.of(new Object[] { "a".repeat(65), "n", "default", 20 }, new Object[] { "Ab", "n", "default", 20 },
				new Object[] { "-a", "n", "default", 20 }, new Object[] { "", "n", "default", 20 },
				new Object[] { "ok-1", "", "default", 20 }, new Object[] { "ok-2", "가".repeat(101), "default", 20 },
				new Object[] { "ok-3", "n", "Wide", 20 }, new Object[] { "ok-4", "n", "default", 0 },
				new Object[] { "ok-5", "n", "default", 101 })) {
			assertThatThrownBy(() -> exec(insertBoard, bad)).as("%s %s %s %s", bad)
				.isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
		}
		assertThatThrownBy(() -> exec(insertBoard, "b".repeat(64), "n", "default", 1))
			.isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23505"));
		assertThat(rows("SELECT indexdef FROM pg_indexes WHERE indexname = 'role_permissions_board_id_idx'")).singleElement()
			.asString().endsWith("WHERE (board_id IS NOT NULL)");

		assertThat(rows("SELECT count(*) FROM permissions")).containsExactly("38");
		assertThat(rows(permsOf("editor"))).containsExactlyInAnyOrder("admin.access", "page.view", "page.create",
				"page.update", "page.delete", "page.publish", "board.view", "post.read", "post.write", "post.moderate",
				"post.read_secret", "comment.write", "comment.moderate");
		assertThat(rows(permsOf("operator") + " AND rp.board_id IS NULL AND p.key ~ '^(board|post|comment)\\.'"))
			.containsExactlyInAnyOrder("board.view", "board.manage", "post.read", "post.write", "post.moderate",
					"post.read_secret", "comment.write", "comment.moderate");
		for (String role : List.of("anonymous", "member", "admin")) {
			assertThat(rows(permsOf(role))).as(role).isEmpty();
		}
	}

	/**
	 * Phase 2 스펙 3.2·P2B-14: 공개 목록 부분 인덱스 셋은 비밀글 술어 칸을 INCLUDE 하고 발행 글만 담는다. 2인자 simple 사전은 조사를 떼지
	 * 않아 접두 질의만 「게시판을」을 찾는다(원문 30 실측 재확인, 스펙 13절).
	 */
	@Test
	void P2B_14_공개_목록_부분_인덱스_셋은_INCLUDE_를_갖고_게시판_접두_질의가_조사_붙은_글을_찾는다() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		for (String idx : List.of("posts_board_pub_created_idx", "posts_board_pub_views_idx", "posts_board_pub_title_idx")) {
			assertThat(rows("SELECT pg_get_indexdef('" + idx + "'::regclass)")).as(idx).singleElement().asString()
				.contains("INCLUDE (is_secret, author_id)").endsWith("WHERE (status = 'published'::text)");
		}
		UUID board = UUID.fromString(rows("INSERT INTO boards (slug, name) VALUES ('mig-posts', '시험') RETURNING id").get(0));
		exec("INSERT INTO posts (board_id, title, body, body_html) VALUES (?, '공지', '게시판을 새로 열었습니다', "
				+ "'<p>게시판을 새로 열었습니다</p>')", board);
		assertThat(rows("SELECT count(*) FROM posts WHERE search_vector @@ to_tsquery('simple', '게시판:*')")).containsExactly("1");
		assertThat(rows("SELECT count(*) FROM posts WHERE search_vector @@ to_tsquery('simple', '게시판')")).containsExactly("0");
	}

	/** 시험 글 하나(V16 시험). */
	UUID commentPost() throws SQLException {
		UUID board = UUID.fromString(rows("INSERT INTO boards (slug, name) VALUES ('mig-cm', '시험') RETURNING id").get(0));
		return UUID.fromString(rows("INSERT INTO posts (board_id, title, body, body_html) VALUES ('" + board
				+ "', '글', 'a', '<p>a</p>') RETURNING id").get(0));
	}

	UUID comment(UUID post, UUID parent) throws SQLException {
		try (Connection c = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
				PreparedStatement s = c.prepareStatement("INSERT INTO comments (post_id, parent_id, body) VALUES (?, ?, 'a') RETURNING id")) {
			s.setObject(1, post);
			s.setObject(2, parent);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getObject(1, UUID.class);
			}
		}
	}

	/**
	 * Phase 2 스펙 5.2·P2D-2(원문 30 3-1 실측 재확인): parent_id 는 NO ACTION 이라 자식 있는 댓글의 DELETE 는 이름 단 FK 의 23503 이고,
	 * 글 DELETE 의 CASCADE 는 부모·자식을 한 문장에서 지워 통과한다.
	 */
	@Test
	void P2D_2_자식_있는_댓글의_DELETE_는_23503_이고_글_DELETE_는_부모와_자식을_한_문장에서_지운다() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		UUID post = commentPost();
		UUID parent = comment(post, null);
		comment(post, parent);
		assertThatThrownBy(() -> exec("DELETE FROM comments WHERE id = ?", parent))
			.isInstanceOfSatisfying(PSQLException.class, e -> {
				assertThat(e.getSQLState()).isEqualTo("23503");
				assertThat(e.getServerErrorMessage().getConstraint()).isEqualTo("comments_parent_fk");
			});
		assertThat(rows("SELECT count(*) FROM comments")).containsExactly("2");
		try (Connection c = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
				PreparedStatement s = c.prepareStatement("DELETE FROM posts WHERE id = ?")) {
			s.setObject(1, post);
			assertThat(s.executeUpdate()).isEqualTo(1);
		}
		assertThat(rows("SELECT count(*) FROM comments")).containsExactly("0");
	}

	/** 원문 30 「comments」의 CHECK 둘 + 본문 상한(원문 3-2): 2,001자, 툼스톤의 본문, 자기 자신을 부모로. */
	@Test
	void 댓글_CHECK_셋은_23514() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		UUID post = commentPost();
		exec("INSERT INTO comments (post_id, body) VALUES (?, ?)", post, "가".repeat(2000));
		UUID self = UUID.randomUUID();
		for (Object[] bad : List.of(new Object[] { "INSERT INTO comments (post_id, body) VALUES (?, ?)", post, "가".repeat(2001) },
				new Object[] { "INSERT INTO comments (post_id, body, deleted_at) VALUES (?, ?, now())", post, "x" },
				new Object[] { "INSERT INTO comments (id, post_id, parent_id, body) VALUES (?, ?, ?, 'a')", self, post, self })) {
			assertThatThrownBy(() -> exec((String) bad[0], Arrays.copyOfRange(bad, 1, bad.length))).as("%s", bad[0])
				.isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
		}
		exec("INSERT INTO comments (post_id, body, deleted_at) VALUES (?, '', now())", post);
		assertThat(rows("SELECT count(*) FROM comments")).containsExactly("2");
	}

	/** Phase 2 스펙 5.2: 기존 게시판도 새 게시판도 댓글을 받는다. */
	@Test
	void boards_allow_comments_는_기본_참() throws SQLException {
		Flyway to15 = Flyway.configure().dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())
			.locations("classpath:db/migration").target("15").cleanDisabled(false).load();
		to15.clean();
		to15.migrate();
		exec("INSERT INTO boards (slug, name) VALUES ('mig-old', '시험')");
		flyway("classpath:db/migration").migrate();
		exec("INSERT INTO boards (slug, name) VALUES ('mig-new', '시험')");
		assertThat(rows("SELECT slug || ' ' || allow_comments FROM boards ORDER BY slug")).containsExactly("mig-new true",
				"mig-old true");
	}

	/**
	 * Phase 2 스펙 6.2(V17): 목록 모양과 썸네일 형식은 CHECK 다. 칸 없이 넣은(V17 전 꼴) 사진 행은 thumb_mime 이 NULL 이다(썸네일 없는 옛
	 * 사진). 표지는 media FK 이고 사진을 지우면 NULL 이 되며 글은 남는다.
	 */
	@Test
	void V17_목록_모양과_썸네일_형식은_CHECK_이고_표지는_사진을_지우면_NULL_이며_옛_사진은_썸네일이_없다() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		UUID board = UUID.fromString(rows("INSERT INTO boards (slug, name) VALUES ('mig-gl', '시험') RETURNING id").get(0));
		assertThat(rows("SELECT list_style FROM boards WHERE id = '" + board + "'")).containsExactly("list");
		assertThatThrownBy(() -> exec("INSERT INTO boards (slug, name, list_style) VALUES ('mig-gl2', '시험', 'grid')"))
			.isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
		String media = "INSERT INTO media (id, stored_path, mime_type, width, height, byte_size) VALUES (?, ?, 'image/jpeg', 1, 1, 1)";
		UUID old = UUID.randomUUID();
		exec(media, old, "media/2026/12/" + old);
		assertThat(rows("SELECT thumb_mime FROM media WHERE id = '" + old + "'")).singleElement().isNull();
		UUID gif = UUID.randomUUID();
		assertThatThrownBy(() -> exec("INSERT INTO media (id, stored_path, mime_type, width, height, byte_size, thumb_mime) "
				+ "VALUES (?, ?, 'image/jpeg', 1, 1, 1, 'image/gif')", gif, "media/2026/12/" + gif))
			.isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
		String post = "INSERT INTO posts (board_id, title, body, body_html, cover_media_id) VALUES (?, '글', 'a', '<p>a</p>', ?)";
		assertThatThrownBy(() -> exec(post, board, UUID.randomUUID()))
			.isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23503"));
		exec(post, board, old);
		assertThat(rows("SELECT cover_media_id FROM posts")).containsExactly(old.toString());
		exec("DELETE FROM media WHERE id = ?", old);
		assertThat(rows("SELECT count(*) FROM posts")).containsExactly("1");
		assertThat(rows("SELECT cover_media_id FROM posts")).singleElement().isNull();
		assertThat(rows("SELECT indexname FROM pg_indexes WHERE indexname = 'posts_cover_media_id_idx'"))
			.containsExactly("posts_cover_media_id_idx");
	}

	/**
	 * Phase 2 스펙 6.2(V18): 첨부 허용은 기본 끔이다. 저장 경로는 머리 attachments/YYYY/MM/ 와 서버 uuid 꼴만 받는다 — 확장자·../·다른 갈래는
	 * CHECK 23514, 같은 경로 두 번은 23505. 빈 파일·빈 이름도 CHECK 다. 글을 지우면 첨부 행이 함께 간다.
	 */
	@Test
	void V18_첨부는_글을_지우면_함께_가고_저장_경로는_머리와_uuid_꼴만_받는다() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		UUID board = UUID.fromString(rows("INSERT INTO boards (slug, name) VALUES ('mig-at', '시험') RETURNING id").get(0));
		assertThat(rows("SELECT allow_attachments FROM boards WHERE id = '" + board + "'")).containsExactly("f");
		UUID post = UUID.fromString(rows("INSERT INTO posts (board_id, title, body, body_html) VALUES ('" + board
				+ "', '글', 'a', '<p>a</p>') RETURNING id").get(0));
		String att = "INSERT INTO attachments (post_id, stored_path, original_name, mime_type, byte_size) VALUES (?, ?, ?, 'text/plain', ?)";
		UUID u = UUID.randomUUID();
		for (String bad : List.of("attachments/2026/12/" + u + ".png", "attachments/../x", "media/2026/12/" + u)) {
			assertThatThrownBy(() -> exec(att, post, bad, "a.txt", 1)).as(bad)
				.isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
		}
		String ok = "attachments/2026/12/" + u;
		assertThatThrownBy(() -> exec(att, post, ok, "a.txt", 0))
			.isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
		assertThatThrownBy(() -> exec(att, post, ok, "", 1))
			.isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
		exec(att, post, ok, "a.txt", 1);
		assertThatThrownBy(() -> exec(att, post, ok, "b.txt", 1))
			.isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23505"));
		assertThat(rows("SELECT count(*) FROM attachments")).containsExactly("1");
		exec("DELETE FROM posts WHERE id = ?", post);
		assertThat(rows("SELECT count(*) FROM attachments")).containsExactly("0");
		assertThat(rows("SELECT indexname FROM pg_indexes WHERE indexname = 'attachments_post_id_idx'"))
			.containsExactly("attachments_post_id_idx");
	}

	/** 1-D 스펙 4절: 열 형식만 CHECK 한다(열거는 코드). 기존 행은 default. */
	@Test
	void V9_가_pages_template_열을_만든다() throws SQLException {
		Flyway f = Flyway.configure().dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())
			.locations("classpath:db/migration").target("8").cleanDisabled(false).load();
		f.clean();
		f.migrate();
		exec("INSERT INTO pages (slug, title, body_html) VALUES ('old', 't', 'b')");
		flyway("classpath:db/migration").migrate();
		assertThat(rows("SELECT template FROM pages WHERE slug = 'old'")).containsExactly("default");
		exec("INSERT INTO pages (slug, title, body_html) VALUES ('new', 't', 'b')");
		assertThat(rows("SELECT template FROM pages WHERE slug = 'new'")).containsExactly("default");
		for (String bad : List.of("Wide", "", "1wide", "w-ide", "w".repeat(33))) {
			assertThatThrownBy(() -> exec("INSERT INTO pages (slug, title, body_html, template) VALUES ('bad', 't', 'b', ?)", bad))
				.as("[%s]", bad).isInstanceOf(SQLException.class);
		}
		assertThatThrownBy(() -> exec("INSERT INTO pages (slug, title, body_html, template) VALUES ('bad', 't', 'b', NULL)"))
			.isInstanceOf(SQLException.class);
		exec("INSERT INTO pages (slug, title, body_html, template) VALUES ('ok', 't', 'b', ?)", "w".repeat(32));
		exec("INSERT INTO pages (slug, title, body_html, template) VALUES ('ok2', 't', 'b', 'future_2')");
		assertThat(rows("SELECT count(*) FROM pages")).containsExactly("4");
	}

	@Test
	void V6_이_media_표와_CHECK_둑을_만든다() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		String insert = "INSERT INTO media (id, stored_path, mime_type, width, height, byte_size) VALUES (?, ?, ?, 1, 1, 1)";
		UUID ok = UUID.randomUUID();
		exec(insert, ok, "media/2026/11/" + ok, "image/jpeg");
		// stored_path CHECK 가 서빙 경로 조작의 마지막 둑이다(1-C3 스펙 5.4)
		for (String bad : List.of("media/../../etc/passwd", "/abs", "media/2026/11/X")) {
			assertThatThrownBy(() -> exec(insert, UUID.randomUUID(), bad, "image/jpeg")).as(bad).isInstanceOf(SQLException.class);
		}
		UUID svg = UUID.randomUUID();
		assertThatThrownBy(() -> exec(insert, svg, "media/2026/11/" + svg, "image/svg+xml")).isInstanceOf(SQLException.class);
		assertThat(rows("SELECT count(*) FROM media")).containsExactly("1");
	}

	@Test
	void V3_의_작업_로그는_고치거나_지울_수_없다_actor_만_NULL_로_바꾸는_UPDATE_는_사용자가_있어도_통과한다_원문과_같은_한계()
			throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		UUID user = UUID.fromString(rows("INSERT INTO users (email, password_hash) VALUES ('oplog@ondolith.test', 'x') RETURNING id").get(0));
		exec("INSERT INTO operation_logs (actor_user_id, actor_email, action, target_type, target_id) "
				+ "VALUES (?, 'oplog@ondolith.test', 'auth.login', 'user', ?)", user, user.toString());
		exec("INSERT INTO operation_logs (actor_user_id, actor_email, action, target_type, target_id) "
				+ "VALUES (?, 'oplog@ondolith.test', 'auth.login', 'user', 'limit')", user);
		assertThatThrownBy(() -> exec("UPDATE operation_logs SET summary = 'x'")).isInstanceOf(SQLException.class);
		assertThatThrownBy(() -> exec("DELETE FROM operation_logs")).isInstanceOf(SQLException.class);
		assertThatThrownBy(() -> exec("TRUNCATE operation_logs")).isInstanceOf(SQLException.class);
		assertThatThrownBy(() -> exec("UPDATE operation_logs SET actor_user_id = NULL, summary = 'x'"))
			.isInstanceOf(SQLException.class);
		// 사용자가 남아 있는데도 actor 만 비우는 문장은 WHEN 을 지난다(M-5). 이메일 스냅샷은 그대로다
		exec("UPDATE operation_logs SET actor_user_id = NULL WHERE target_id = 'limit'");
		assertThat(rows("SELECT actor_user_id FROM operation_logs WHERE target_id = 'limit'")).singleElement().isNull();
		assertThat(rows("SELECT actor_email FROM operation_logs WHERE target_id = 'limit'"))
			.containsExactly("oplog@ondolith.test");

		exec("DELETE FROM users WHERE id = ?", user);
		assertThat(rows("SELECT actor_user_id FROM operation_logs WHERE target_id <> 'limit'")).singleElement().isNull();
		assertThat(rows("SELECT actor_email FROM operation_logs WHERE target_id <> 'limit'"))
			.containsExactly("oplog@ondolith.test");
		assertThatThrownBy(() -> exec("UPDATE operation_logs SET summary = 'x'")).isInstanceOf(SQLException.class);
		assertThatThrownBy(() -> exec("UPDATE operation_logs SET actor_user_id = NULL")).isInstanceOf(SQLException.class);
	}

	@Test
	void V3_의_동작과_대상_이름은_소문자_형식만_받는다() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		exec("INSERT INTO operation_logs (action, target_type) VALUES ('auth.login', 'user')");
		assertThatThrownBy(() -> exec("INSERT INTO operation_logs (action, target_type) VALUES ('Auth.Login', 'user')"))
			.isInstanceOf(SQLException.class);
		assertThatThrownBy(() -> exec("INSERT INTO operation_logs (action, target_type) VALUES ('auth.login', 'User')"))
			.isInstanceOf(SQLException.class);
	}

	/** 3-A1 스펙 4절(V20): 카테고리 표와 product.manage(operator 전역). 자기 자신을 상위로·대문자 슬러그는 CHECK 23514. */
	@Test
	void V20_이_categories_와_product_manage_를_심고_operator_에만_준다() throws SQLException {
		Flyway f = Flyway.configure().dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())
			.locations("classpath:db/migration").target("20").cleanDisabled(false).load();
		f.clean();
		f.migrate();
		assertThat(rows("SELECT r.key FROM role_permissions rp JOIN roles r ON r.id = rp.role_id JOIN permissions p "
				+ "ON p.id = rp.permission_id WHERE p.key = 'product.manage'")).containsExactly("operator");
		assertThat(rows(permsOf("editor") + " AND p.key = 'product.manage'")).isEmpty();
		UUID self = UUID.randomUUID();
		for (Object[] bad : List.of(
				new Object[] { "INSERT INTO categories (id, parent_id, name, slug) VALUES (?, ?, '시험', 'mig-self')", self, self },
				new Object[] { "INSERT INTO categories (name, slug) VALUES ('시험', 'A')" })) {
			assertThatThrownBy(() -> exec((String) bad[0], Arrays.copyOfRange(bad, 1, bad.length))).as("%s", bad[0])
				.isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
		}
		exec("INSERT INTO categories (name, slug) VALUES ('시험', 'mig-ok')");
		assertThat(rows("SELECT count(*) FROM categories")).containsExactly("1");
	}

	/** 위반 문장의 SQLState 와(이름이 있으면) 제약 이름. */
	void violates(String state, String constraint, String sql, Object... params) {
		assertThatThrownBy(() -> exec(sql, params)).as("%s %s", sql, Arrays.toString(params))
			.isInstanceOfSatisfying(PSQLException.class, e -> {
				assertThat(e.getSQLState()).isEqualTo(state);
				if (constraint != null) {
					assertThat(e.getServerErrorMessage().getConstraint()).isEqualTo(constraint);
				}
			});
	}

	/**
	 * 3-A2 스펙 4절(V21), P3A2-1: 상품 표 다섯의 둑과 product.view(operator 전역). jsonb UNIQUE 는 키 순서와 무관하고, 보통 UNIQUE 는 NULL 을
	 * 여럿 받으며, CASE 로 감싼 배열 CHECK 는 객체 값에 오류가 아니라 23514 다(스펙 13절 추정 ①②④를 여기서 고정한다).
	 */
	@Test
	void V21_이_상품_표의_제약과_product_view_를_심는다() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		assertThat(rows("SELECT r.key FROM role_permissions rp JOIN roles r ON r.id = rp.role_id JOIN permissions p "
				+ "ON p.id = rp.permission_id WHERE p.key = 'product.view'")).containsExactly("operator");

		String product = "INSERT INTO products (slug, name, description, base_price) VALUES (?, ?, ?, ?)";
		for (Object[] bad : List.of(new Object[] { "Abc", "시험", "", 0 }, new Object[] { "a".repeat(101), "시험", "", 0 },
				new Object[] { "mig-x", "", "", 0 }, new Object[] { "mig-x", "가".repeat(201), "", 0 },
				new Object[] { "mig-x", "시험", "a".repeat(20_001), 0 }, new Object[] { "mig-x", "시험", "", -1 },
				new Object[] { "mig-x", "시험", "", 2_000_000_001 })) {
			violates("23514", null, product, bad);
		}
		exec(product, "mig-p", "시험", "", 2_000_000_000);
		violates("23505", "products_slug_key", product, "mig-p", "시험", "", 0);
		UUID p = UUID.fromString(rows("SELECT id FROM products WHERE slug = 'mig-p'").get(0));
		assertThat(rows("SELECT is_visible FROM products WHERE id = '" + p + "'")).containsExactly("f");

		String option = "INSERT INTO product_options (product_id, name, values) VALUES (?, ?, ?::jsonb)";
		String fiftyOne = "[" + String.join(",", java.util.Collections.nCopies(51, "\"v\"")) + "]";
		for (String bad : List.of("[]", fiftyOne, "{\"a\": 1}")) {
			violates("23514", "product_options_values_shape", option, p, "색상", bad);
		}
		exec(option, p, "색상", "[\"빨강\"]");
		violates("23505", "product_options_name_key", option, p, "색상", "[\"파랑\"]");

		String variant = "INSERT INTO product_variants (product_id, option_values, sku, barcode, price_delta, stock) "
				+ "VALUES (?, ?::jsonb, ?, ?, ?, ?)";
		violates("23514", "product_variants_stock_check", variant, p, "{}", null, null, 0, -1);
		violates("23514", "product_variants_option_values_shape", variant, p, "[]", null, null, 0, 0);
		violates("23514", "product_variants_option_values_shape", variant, p, "{\"a\": \"" + "x".repeat(4_088) + "\"}", null,
				null, 0, 0);
		exec(variant, p, "{\"a\": \"" + "x".repeat(4_087) + "\"}", null, null, 0, 0); // 4,096바이트는 들어간다
		for (Object[] bad : List.of(new Object[] { "", null }, new Object[] { "s".repeat(65), null }, new Object[] { null, "" },
				new Object[] { null, "b".repeat(65) })) {
			violates("23514", null, variant, p, "{\"k\": \"" + UUID.randomUUID() + "\"}", bad[0], bad[1], 0, 0);
		}
		violates("23514", null, variant, p, "{\"k\": \"d1\"}", null, null, -2_000_000_001, 0);
		violates("23514", null, variant, p, "{\"k\": \"d2\"}", null, null, 2_000_000_001, 0);
		exec(variant, p, "{\"색상\": \"빨강\", \"사이즈\": \"L\"}", "SKU-T1", "880-T1", -2_000_000_000, 0);
		violates("23505", "product_variants_option_values_key", variant, p, "{\"사이즈\": \"L\", \"색상\": \"빨강\"}", null, null, 0,
				0);
		violates("23505", "product_variants_sku_key", variant, p, "{\"k\": \"s\"}", "SKU-T1", null, 0, 0);
		violates("23505", "product_variants_barcode_key", variant, p, "{\"k\": \"b\"}", null, "880-T1", 0, 0);
		exec(variant, p, "{\"k\": \"n1\"}", null, null, 0, 0);
		exec(variant, p, "{\"k\": \"n2\"}", null, null, 0, 0); // NULL SKU·바코드 둘
		assertThat(rows("SELECT is_visible || '|' || stock || '|' || price_delta FROM product_variants WHERE option_values = '{\"k\": \"n2\"}'"))
			.containsExactly("true|0|0");

		UUID category = UUID.fromString(rows("INSERT INTO categories (name, slug) VALUES ('시험', 'mig-c') RETURNING id").get(0));
		String link = "INSERT INTO product_categories (product_id, category_id) VALUES (?, ?)";
		violates("23503", "product_categories_category_fkey", link, p, UUID.randomUUID());
		exec(link, p, category);
		// 상품이 연결된 카테고리 DELETE 의 실측 SQLState(RESTRICT — 스펙 13절 ③)
		violates("23001", "product_categories_category_fkey", "DELETE FROM categories WHERE id = ?", category);

		String image = "INSERT INTO product_images (id, product_id, stored_path, mime_type, width, height, byte_size) "
				+ "VALUES (?, ?, ?, ?, 1, 1, 1)";
		UUID i = UUID.randomUUID();
		for (Object[] bad : List.of(new Object[] { "media/2026/12/" + i, "image/jpeg" },
				new Object[] { "products/../" + i, "image/jpeg" }, new Object[] { "products/2026/12/" + i, "image/gif" })) {
			violates("23514", null, image, i, p, bad[0], bad[1]);
		}
		exec(image, i, p, "products/2026/12/" + i, "image/png");

		exec("DELETE FROM products WHERE id = ?", p);
		assertThat(rows("SELECT (SELECT count(*) FROM product_options) + (SELECT count(*) FROM product_variants) "
				+ "+ (SELECT count(*) FROM product_categories) + (SELECT count(*) FROM product_images)")).containsExactly("0");
		assertThat(rows("SELECT count(*) FROM categories")).containsExactly("1");
	}

	/** 3-B 스펙 4절(V22), P3B-1: 주인은 정확히 하나, 보통 UNIQUE 둘, 키 16~128자, 같은 조합 한 행, 수량 1~999, CASCADE 셋, 가격 칼럼 없음. */
	@Test
	void V22_가_장바구니_표의_제약을_건다() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		assertThat(rows("SELECT table_name || '.' || column_name FROM information_schema.columns WHERE table_schema = 'public' "
				+ "AND table_name IN ('carts', 'cart_items')")).containsExactlyInAnyOrder("carts.id", "carts.user_id",
						"carts.guest_key", "carts.created_at", "carts.updated_at", "cart_items.id", "cart_items.cart_id",
						"cart_items.variant_id", "cart_items.quantity", "cart_items.created_at", "cart_items.updated_at");

		UUID user = UUID.fromString(rows("INSERT INTO users (email, password_hash) VALUES ('cart@ondolith.test', 'x') RETURNING id").get(0));
		String cart = "INSERT INTO carts (user_id, guest_key) VALUES (?, ?)";
		violates("23514", "carts_owner_check", cart, null, null);
		violates("23514", "carts_owner_check", cart, user, "k".repeat(43));
		violates("23514", null, cart, null, "k".repeat(15));
		violates("23514", null, cart, null, "k".repeat(129));
		exec(cart, user, null);
		violates("23505", "carts_user_id_key", cart, user, null);
		exec(cart, null, "g".repeat(16));
		exec(cart, null, "h".repeat(128));
		violates("23505", "carts_guest_key_key", cart, null, "g".repeat(16));
		UUID member = UUID.fromString(rows("SELECT id FROM carts WHERE user_id = '" + user + "'").get(0));
		UUID guest = UUID.fromString(rows("SELECT id FROM carts WHERE guest_key = '" + "g".repeat(16) + "'").get(0));

		UUID p = UUID.fromString(rows("INSERT INTO products (slug, name, base_price) VALUES ('mig-cart', '시험', 0) RETURNING id").get(0));
		String variant = "INSERT INTO product_variants (product_id, option_values) VALUES ('" + p + "', ?::jsonb) RETURNING id";
		UUID v1 = UUID.fromString(rows(variant.replace("?", "'{\"k\": \"1\"}'")).get(0));
		UUID v2 = UUID.fromString(rows(variant.replace("?", "'{\"k\": \"2\"}'")).get(0));
		String item = "INSERT INTO cart_items (cart_id, variant_id, quantity) VALUES (?, ?, ?)";
		violates("23514", "cart_items_quantity_check", item, member, v1, 0);
		violates("23514", "cart_items_quantity_check", item, member, v1, 1000);
		violates("23503", "cart_items_variant_fkey", item, member, UUID.randomUUID(), 1);
		exec(item, member, v1, 999);
		violates("23505", "cart_items_variant_key", item, member, v1, 1);
		exec(item, member, v2, 1);
		exec(item, guest, v1, 1);

		// 조합을 지우면 그 줄이, 장바구니를 지우면 그 줄이, 사용자를 지우면 장바구니와 줄이 간다
		exec("DELETE FROM product_variants WHERE id = ?", v2);
		assertThat(rows("SELECT count(*) FROM cart_items")).containsExactly("2");
		exec("DELETE FROM carts WHERE id = ?", guest);
		assertThat(rows("SELECT count(*) FROM cart_items")).containsExactly("1");
		exec("DELETE FROM users WHERE id = ?", user);
		assertThat(rows("SELECT count(*) FROM carts WHERE user_id IS NOT NULL")).containsExactly("0");
		assertThat(rows("SELECT count(*) FROM cart_items")).containsExactly("0");
		assertThat(rows("SELECT count(*) FROM carts")).containsExactly("1");
	}

	static final String ORDER = "INSERT INTO orders (order_no, user_id, status, subtotal_amount, discount_amount, shipping_fee, "
			+ "total_amount, orderer_email, orderer_phone, receiver_name, receiver_phone, postcode, address1, address2, delivery_memo) "
			+ "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

	/** 칸 열다섯을 모두 채운 비회원 주문(상품 3,000 + 배송비 2,500 = 5,500). */
	static Object[] order(String orderNo) {
		return new Object[] { orderNo, null, "payment_pending", 3000, 0, 2500, 5500, "order@ondolith.test", "01000000000",
				"시험 손님", "01000000000", "01234", "시험시 시험로 1", "", "" };
	}

	/** i 번째 칸만 바꾼 사본. */
	static Object[] with(Object[] row, Object... iv) {
		Object[] c = row.clone();
		for (int k = 0; k < iv.length; k += 2) {
			c[(int) iv[k]] = iv[k + 1];
		}
		return c;
	}

	/**
	 * 3-C 스펙 4절(V23), P3C-1: 금액 CHECK·합계 식(bigint)·상태 16개·전화 숫자만, RESTRICT, 지우기·고칠 수 없는 칸·동의·약관 거부 트리거,
	 * 약관 폐기는 NULL → 값 한 번만. TRUNCATE 는 막지 않는다(C-5).
	 */
	@Test
	void V23_이_주문_표의_제약과_고치기_거부_트리거를_건다() throws SQLException {
		Flyway to22 = Flyway.configure().dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())
			.locations("classpath:db/migration").target("22").cleanDisabled(false).load();
		to22.clean();
		to22.migrate();
		List<String> permissions = rows("SELECT count(*) FROM permissions");
		// V23 은 권한을 심지 않는다(V25 가 둘을 심으므로 23판에서 견준다)
		Flyway.configure().dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword()).locations("classpath:db/migration")
			.target("23").load().migrate();
		assertThat(rows("SELECT count(*) FROM permissions")).isEqualTo(permissions);
		flyway("classpath:db/migration").migrate();
		assertThat(rows("SELECT table_name || '.' || column_name FROM information_schema.columns WHERE table_schema = 'public' "
				+ "AND table_name IN ('orders', 'order_items', 'terms', 'order_agreements')")).containsExactlyInAnyOrder("orders.id",
						"orders.order_no", "orders.user_id", "orders.status", "orders.subtotal_amount", "orders.discount_amount",
						"orders.shipping_fee", "orders.total_amount", "orders.orderer_email", "orders.orderer_phone",
						"orders.receiver_name", "orders.receiver_phone", "orders.postcode", "orders.address1", "orders.address2",
						"orders.delivery_memo", "orders.created_at", "orders.updated_at", "orders.delivered_at", "order_items.id", "order_items.order_id",
						"order_items.product_id", "order_items.variant_id", "order_items.product_name", "order_items.option_label",
						"order_items.sku", "order_items.unit_price", "order_items.quantity", "order_items.line_amount",
						"order_items.discount_amount", "order_items.created_at", "order_items.settled_quantity", "terms.id", "terms.kind", "terms.version",
						"terms.body", "terms.effective_at", "terms.is_required", "terms.retired_at", "terms.created_at",
						"order_agreements.order_id", "order_agreements.terms_id", "order_agreements.agreed_at");

		// 주문: 상태 16개 밖, 금액 범위, 할인 > 상품 합계, 합계 식(20억 + 20억도 22003 이 아니라 23514), 번호 꼴, 전화 꼴(숫자만), 칸 길이
		violates("23514", "orders_status_check", ORDER, with(order("MIG-B1"), 2, "unknown"));
		violates("23514", "orders_order_no_check", ORDER, with(order("abc"), 0, "abc"));
		violates("23514", "orders_order_no_check", ORDER, with(order("x"), 0, "MIG B1"));
		violates("23514", "orders_order_no_check", ORDER, with(order("x"), 0, "M".repeat(33)));
		violates("23514", "orders_discount_check", ORDER, with(order("MIG-B2"), 4, 3001, 6, 2499));
		violates("23514", "orders_shipping_fee_check", ORDER, with(order("MIG-B3"), 5, -1, 6, 2999));
		violates("23514", "orders_total_check", ORDER, with(order("MIG-B4"), 6, 5501));
		violates("23514", "orders_total_check", ORDER, with(order("MIG-B5"), 3, 0, 5, 0, 6, -1));
		violates("23514", "orders_total_check", ORDER, with(order("MIG-B6"), 3, 2_000_000_000, 5, 2_000_000_000, 6, 2_000_000_000));
		violates("23514", null, ORDER, with(order("MIG-B7"), 3, -1, 6, 2499));
		violates("23514", null, ORDER, with(order("MIG-B8"), 3, 2_000_000_001, 5, 0, 6, 2_000_000_001));
		for (int phone : List.of(8, 10)) {
			for (String bad : List.of("010-0000-0000", "+821000000000", "0100000", "0".repeat(16), "")) {
				violates("23514", null, ORDER, with(order("MIG-P" + phone), phone, bad));
			}
		}
		for (Object[] bad : List.of(new Object[] { 7, "a@" }, new Object[] { 7, "a".repeat(243) + "@ondolith.test" },
				new Object[] { 9, "" }, new Object[] { 9, "가".repeat(101) }, new Object[] { 11, "" },
				new Object[] { 11, "1".repeat(11) }, new Object[] { 12, "" }, new Object[] { 12, "가".repeat(201) },
				new Object[] { 13, "가".repeat(201) }, new Object[] { 14, "가".repeat(201) })) {
			violates("23514", null, ORDER, with(order("MIG-L" + bad[0]), bad));
		}
		violates("23503", "orders_user_fkey", ORDER, with(order("MIG-U1"), 1, UUID.randomUUID()));
		exec(ORDER, with(order("MIG-OK1"), 3, 2_000_000_000, 5, 0, 6, 2_000_000_000));
		exec(ORDER, order("MIG-ITEMS"));
		violates("23505", "orders_order_no_key", ORDER, order("MIG-ITEMS"));
		UUID member = UUID.fromString(rows("INSERT INTO users (email, password_hash) VALUES ('order@ondolith.test', 'x') RETURNING id").get(0));
		exec(ORDER, with(order("MIG-MEMBER"), 1, member));
		exec(ORDER, order("MIG-EMPTY"));
		UUID withItems = UUID.fromString(rows("SELECT id FROM orders WHERE order_no = 'MIG-ITEMS'").get(0));
		UUID empty = UUID.fromString(rows("SELECT id FROM orders WHERE order_no = 'MIG-EMPTY'").get(0));
		violates("23001", "orders_user_fkey", "DELETE FROM users WHERE id = ?", member);

		// 품목: 수량 1~999, 단가 범위, 할인 ≤ 단가 × 수량(bigint), 스냅샷 길이, 생성 열이 넘치면 22003(fail closed), RESTRICT FK
		UUID p = UUID.fromString(rows("INSERT INTO products (slug, name, base_price) VALUES ('mig-order', '시험 상품', 1000) RETURNING id").get(0));
		UUID v = UUID.fromString(rows("INSERT INTO product_variants (product_id, option_values, sku) VALUES ('" + p
				+ "', '{\"색상\": \"빨강\"}', 'SKU-O1') RETURNING id").get(0));
		String item = "INSERT INTO order_items (order_id, product_id, variant_id, product_name, option_label, sku, unit_price, "
				+ "quantity, discount_amount) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";
		Object[] line = { withItems, p, v, "시험 상품", "빨강", "SKU-O1", 1000, 2, 0 };
		violates("23514", "order_items_quantity_check", item, with(line, 7, 0));
		violates("23514", "order_items_quantity_check", item, with(line, 7, 1000));
		violates("23514", "order_items_discount_check", item, with(line, 8, 2001));
		violates("23514", "order_items_discount_check", item, with(line, 8, -1));
		violates("23514", null, item, with(line, 6, -1)); // 할인 ≤ 단가 × 수량도 함께 어긋난다
		violates("23514", "order_items_unit_price_check", item, with(line, 6, 2_000_000_001, 7, 1));
		violates("22003", null, item, with(line, 6, 2_000_000_000, 7, 2));
		for (Object[] bad : List.of(new Object[] { 3, "" }, new Object[] { 3, "가".repeat(201) }, new Object[] { 4, "가".repeat(201) },
				new Object[] { 5, "" }, new Object[] { 5, "s".repeat(65) })) {
			violates("23514", null, item, with(line, bad));
		}
		violates("23503", "order_items_order_fkey", item, with(line, 0, UUID.randomUUID()));
		violates("23503", "order_items_product_fkey", item, with(line, 1, UUID.randomUUID()));
		violates("23503", "order_items_variant_fkey", item, with(line, 2, UUID.randomUUID()));
		exec(item, line);
		exec(item, with(line, 4, "", 5, null, 7, 1, 8, 1000));
		assertThat(rows("SELECT unit_price || '×' || quantity || '=' || line_amount || '|' || coalesce(sku, 'NULL') FROM order_items "
				+ "ORDER BY quantity DESC")).containsExactly("1000×2=2000|SKU-O1", "1000×1=1000|NULL");
		violates("23001", "order_items_variant_fkey", "DELETE FROM product_variants WHERE id = ?", v);
		violates("23001", "order_items_product_fkey", "DELETE FROM products WHERE id = ?", p); // 실측 2: 상품 FK 가 먼저

		// 약관: 길이, (종류, 버전)·(종류, 시행 시각) 중복, 소급 금지. 동의: PK·FK
		String terms = "INSERT INTO terms (kind, version, body, effective_at, is_required) VALUES (?, ?, ?, ?::timestamptz, ?)";
		String future = "2999-01-01 00:00:00+00";
		for (Object[] bad : List.of(new Object[] { "", "v1", "본문" }, new Object[] { "가".repeat(51), "v1", "본문" },
				new Object[] { "시험 약관", "", "본문" }, new Object[] { "시험 약관", "v".repeat(21), "본문" },
				new Object[] { "시험 약관", "v1", "" }, new Object[] { "시험 약관", "v1", "가".repeat(20_001) })) {
			violates("23514", null, terms, bad[0], bad[1], bad[2], future, true);
		}
		violates("23514", "terms_no_backdate", "INSERT INTO terms (kind, version, body, effective_at, is_required) "
				+ "VALUES ('시험 약관', 'v0', '본문', now() - interval '1 second', true)");
		exec("INSERT INTO terms (kind, version, body, effective_at, is_required) VALUES ('시험 약관', 'v1', '본문', now(), true)");
		exec(terms, "시험 약관", "v2", "본문", future, false);
		violates("23505", "terms_kind_version_key", terms, "시험 약관", "v1", "본문", "2998-01-01 00:00:00+00", true);
		violates("23505", "terms_kind_effective_key", terms, "시험 약관", "v3", "본문", future, true);
		UUID t1 = UUID.fromString(rows("SELECT id FROM terms WHERE version = 'v1'").get(0));
		UUID t2 = UUID.fromString(rows("SELECT id FROM terms WHERE version = 'v2'").get(0));
		String agree = "INSERT INTO order_agreements (order_id, terms_id) VALUES (?, ?)";
		exec(agree, withItems, t1);
		violates("23505", "order_agreements_pkey", agree, withItems, t1);
		violates("23503", "order_agreements_terms_fkey", agree, withItems, UUID.randomUUID());
		violates("23503", "order_agreements_order_fkey", agree, UUID.randomUUID(), t1);

		// 트리거: 자식 없는 주문·품목·동의·약관(동의 유무와 무관) DELETE, 동의 UPDATE
		violates("P0001", null, "DELETE FROM orders WHERE id = ?", empty);
		assertThatThrownBy(() -> exec("DELETE FROM orders WHERE id = ?", empty))
			.hasMessageContaining("orders 행은 DELETE 할 수 없습니다");
		violates("P0001", null, "DELETE FROM orders WHERE id = ?", withItems);
		violates("P0001", null, "DELETE FROM order_items WHERE order_id = ?", withItems);
		violates("P0001", null, "UPDATE order_agreements SET agreed_at = agreed_at WHERE order_id = ?", withItems);
		violates("P0001", null, "UPDATE order_agreements SET terms_id = ? WHERE order_id = ?", t2, withItems);
		violates("P0001", null, "DELETE FROM order_agreements WHERE order_id = ?", withItems);
		violates("P0001", null, "DELETE FROM terms WHERE id = ?", t1);
		violates("P0001", null, "DELETE FROM terms WHERE id = ?", t2);

		// 고칠 수 없는 칸: 목록 칸을 같은 값으로 SET 해도 거부(id 는 3-D·3-G 의 FK 가 가리킨다). 상태·updated_at·연락처 칸은 지난다
		for (String col : List.of("id", "order_no", "user_id", "subtotal_amount", "discount_amount", "shipping_fee", "total_amount",
				"created_at")) {
			violates("P0001", null, "UPDATE orders SET " + col + " = " + col + " WHERE id = ?", withItems);
		}
		for (String col : List.of("id", "order_id", "product_id", "variant_id", "product_name", "option_label", "sku", "unit_price",
				"quantity", "discount_amount", "created_at")) {
			violates("P0001", null, "UPDATE order_items SET " + col + " = " + col + " WHERE order_id = ?", withItems);
		}
		exec("UPDATE orders SET status = 'paid', updated_at = now() WHERE id = ?", withItems);
		exec("UPDATE orders SET receiver_name = '다른 손님', address2 = '2층' WHERE id = ?", withItems);
		assertThat(rows("SELECT status || '|' || receiver_name || '|' || total_amount FROM orders WHERE order_no = 'MIG-ITEMS'"))
			.containsExactly("paid|다른 손님|5500");

		// 약관: retired_at 밖 칸은 같은 값도 거부(폐기와 함께 SET 해도), 폐기는 NULL → 값 한 번만
		for (String col : List.of("id", "kind", "version", "body", "effective_at", "is_required", "created_at")) {
			violates("P0001", null, "UPDATE terms SET " + col + " = " + col + " WHERE id = ?", t1);
			violates("P0001", null, "UPDATE terms SET retired_at = now(), " + col + " = " + col + " WHERE id = ?", t1);
		}
		violates("P0001", null, "UPDATE terms SET retired_at = NULL WHERE id = ?", t1);
		exec("UPDATE terms SET retired_at = now() WHERE id = ?", t1);
		violates("P0001", null, "UPDATE terms SET retired_at = NULL WHERE id = ?", t1);
		violates("P0001", null, "UPDATE terms SET retired_at = retired_at + interval '1 second' WHERE id = ?", t1);
		violates("P0001", null, "UPDATE terms SET retired_at = retired_at WHERE id = ?", t1);
		assertThat(rows("SELECT version FROM terms WHERE retired_at IS NOT NULL")).containsExactly("v1");

		// 시험 정리 길: TRUNCATE 는 행 트리거를 부르지 않고 CASCADE 가 품목을 비운다(주문·동의·약관은 남는다)
		exec("TRUNCATE products, categories CASCADE");
		assertThat(rows("SELECT (SELECT count(*) FROM order_items) || '|' || (SELECT count(*) FROM orders) || '|' "
				+ "|| (SELECT count(*) FROM order_agreements) || '|' || (SELECT count(*) FROM terms)")).containsExactly("0|4|1|2");
		exec("TRUNCATE orders, order_items, order_agreements, terms CASCADE");
		assertThat(rows("SELECT (SELECT count(*) FROM orders) + (SELECT count(*) FROM terms)")).containsExactly("0");
	}

	static final String PAY = "INSERT INTO payments (order_id, kind, status, pg, payment_key, amount, secret, approved_at) "
			+ "VALUES (?, ?, ?, ?, ?, ?, ?, ?::timestamptz)";

	/** 칸 여덟을 채운 살아 있는 주문결제(pending, 5,500). */
	static Object[] pay(UUID orderId, String key) {
		return new Object[] { orderId, "order", "pending", "toss", key, 5500, null, null };
	}

	UUID orderId(String orderNo) throws SQLException {
		exec(ORDER, order(orderNo));
		return UUID.fromString(rows("SELECT id FROM orders WHERE order_no = '" + orderNo + "'").get(0));
	}

	/**
	 * 3-D 스펙 4절(V24), P3D-1: 칸 집합(카드 칸 없음), CHECK 일곱, 살아 있는 주문결제 하나·결제 키 하나(실패 행도 센다), 결제 있는 주문 지우기는
	 * V23 트리거가 먼저 막는다. 결제 지우기·정해진 칸 일곱(같은 값도)·끝난 결제의 상태·원문·secret·승인 시각 고치기는 거부, pending 의 고치기와
	 * 끝난 결제의 updated_at 은 지난다. 색인 넷과 부분 유니크 술어. TRUNCATE CASCADE 가 시험 정리 길이다.
	 */
	@Test
	void V24_결제_표의_제약과_트리거와_색인이_스펙_그대로다() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		assertThat(rows("SELECT table_name || '.' || column_name FROM information_schema.columns WHERE table_schema = 'public' "
				+ "AND table_name = 'payments'")).containsExactlyInAnyOrder("payments.id", "payments.order_id", "payments.kind",
						"payments.status", "payments.pg", "payments.payment_key", "payments.amount", "payments.secret",
						"payments.raw_response", "payments.approved_at", "payments.created_at", "payments.updated_at", "payments.refunded_amount",
						"payments.return_id");
		assertThat(rows("SELECT indexdef FROM pg_indexes WHERE indexname IN ('payments_order_live_key', 'payments_pg_key_key', "
				+ "'payments_order_idx', 'order_items_order_idx', 'orders_status_created_idx', 'orders_user_idx')"))
			.containsExactlyInAnyOrder(
					"CREATE UNIQUE INDEX payments_order_live_key ON public.payments USING btree (order_id) "
							+ "WHERE ((kind = 'order'::text) AND (status <> 'failed'::text))",
					"CREATE UNIQUE INDEX payments_pg_key_key ON public.payments USING btree (pg, payment_key)",
					"CREATE INDEX payments_order_idx ON public.payments USING btree (order_id)",
					"CREATE INDEX order_items_order_idx ON public.order_items USING btree (order_id)",
					"CREATE INDEX orders_status_created_idx ON public.orders USING btree (status, created_at)",
					"CREATE INDEX orders_user_idx ON public.orders USING btree (user_id)");

		UUID o1 = orderId("MIG-PAY1");
		// CHECK 일곱(칸마다 제약 이름까지)과 FK
		violates("23514", "payments_kind_check", PAY, with(pay(o1, "k-kind"), 1, "refund"));
		violates("23514", "payments_status_check", PAY, with(pay(o1, "k-status"), 2, "done"));
		for (String pg : List.of("Toss", "", "1toss", "t".repeat(33), "to-ss")) {
			violates("23514", "payments_pg_check", PAY, with(pay(o1, "k-pg"), 3, pg));
		}
		violates("23514", "payments_payment_key_check", PAY, with(pay(o1, ""), 4, ""));
		violates("23514", "payments_payment_key_check", PAY, with(pay(o1, "k"), 4, "k".repeat(201)));
		violates("23514", "payments_amount_check", PAY, with(pay(o1, "k-a0"), 5, 0));
		violates("23514", "payments_amount_check", PAY, with(pay(o1, "k-a1"), 5, 2_000_000_001));
		violates("23514", "payments_secret_check", PAY, with(pay(o1, "k-s"), 6, "s".repeat(201)));
		violates("23514", "payments_approved_at_check", PAY, with(pay(o1, "k-ap1"), 2, "approved"));
		violates("23514", "payments_approved_at_check", PAY, with(pay(o1, "k-ap2"), 7, "2026-12-12 00:00:00+00"));
		violates("23514", "payments_approved_at_check", PAY, with(pay(o1, "k-ap3"), 2, "failed", 7, "2026-12-12 00:00:00+00"));
		violates("23503", "payments_order_fkey", PAY, pay(UUID.randomUUID(), "k-fk"));
		exec(PAY, with(pay(o1, "k-ok"), 4, "k".repeat(200), 5, 2_000_000_000, 6, "s".repeat(200)));
		exec(PAY, with(pay(orderId("MIG-PAY1B"), "k-min"), 5, 1));

		// 살아 있는 주문결제 하나: pending+pending·pending+approved 는 23505, failed 둘·failed+pending 은 지난다. 같은 (pg, 결제 키)는 실패 행도 센다
		violates("23505", "payments_order_live_key", PAY, pay(o1, "k-second"));
		UUID o2 = orderId("MIG-PAY2");
		exec(PAY, with(pay(o2, "k-o2a"), 2, "approved", 7, "2026-12-12 00:00:00+00"));
		violates("23505", "payments_order_live_key", PAY, pay(o2, "k-o2b"));
		UUID o3 = orderId("MIG-PAY3");
		exec(PAY, with(pay(o3, "k-o3a"), 2, "failed"));
		exec(PAY, with(pay(o3, "k-o3b"), 2, "failed"));
		exec(PAY, pay(o3, "k-o3c"));
		violates("23505", "payments_pg_key_key", PAY, with(pay(orderId("MIG-PAY4"), "k-o3a"), 2, "failed"));
		violates("23505", "payments_pg_key_key", PAY, pay(orderId("MIG-PAY5"), "k-o3a"));
		exec(PAY, with(pay(orderId("MIG-PAY6"), "k-o3a"), 3, "other_pg"));
		// 교환차액은 return_id 짝이 있어야 한다(V30 — 짝 CHECK·자기 부분 유니크는 「V30_…」)
		violates("23514", "payments_return_pair_check", PAY, with(pay(o1, "k-diff"), 1, "exchange_diff"));

		// 결제 있는 주문 지우기는 V23 트리거가 먼저(P0001 — RESTRICT 23001 이 아니다)
		violates("P0001", null, "DELETE FROM orders WHERE id = ?", o1);

		// 트리거: 결제 지우기, 정해진 칸 일곱을 같은 값으로 SET(pending 행이어도)
		UUID live = UUID.fromString(rows("SELECT id FROM payments WHERE payment_key = 'k-o3c'").get(0));
		violates("P0001", null, "DELETE FROM payments WHERE id = ?", live);
		assertThatThrownBy(() -> exec("DELETE FROM payments WHERE id = ?", live))
			.hasMessageContaining("payments 행은 DELETE 할 수 없습니다");
		for (String col : List.of("id", "order_id", "kind", "pg", "payment_key", "amount", "created_at")) {
			violates("P0001", null, "UPDATE payments SET " + col + " = " + col + " WHERE id = ?", live);
		}
		// 지나는 것: pending 의 원문·secret, pending → approved(+승인 시각), pending → failed
		exec("UPDATE payments SET raw_response = '{\"status\":\"IN_PROGRESS\"}'::jsonb, secret = 's-1', updated_at = now() WHERE id = ?",
				live);
		exec("UPDATE payments SET status = 'approved', approved_at = now(), raw_response = '{\"status\":\"DONE\"}'::jsonb, "
				+ "updated_at = now() WHERE id = ?", live);
		UUID toFail = UUID.fromString(rows("SELECT id FROM payments WHERE order_id = '" + o1 + "' AND kind = 'order'").get(0));
		exec("UPDATE payments SET status = 'failed', raw_response = '{\"code\":\"REJECT_CARD_PAYMENT\"}'::jsonb WHERE id = ?", toFail);
		// 끝난 결제(approved·failed)의 상태·원문·secret·승인 시각은 같은 값이어도 거부, updated_at 만은 지난다
		violates("P0001", null, "UPDATE payments SET status = 'failed', approved_at = NULL WHERE id = ?", live);
		violates("P0001", null, "UPDATE payments SET status = 'pending' WHERE id = ?", toFail);
		violates("P0001", null, "UPDATE payments SET status = 'approved', approved_at = now() WHERE id = ?", toFail);
		for (UUID done : List.of(live, toFail)) {
			for (String col : List.of("status", "raw_response", "secret", "approved_at")) {
				violates("P0001", null, "UPDATE payments SET " + col + " = " + col + " WHERE id = ?", done);
			}
			exec("UPDATE payments SET updated_at = now() WHERE id = ?", done);
		}
		assertThat(rows("SELECT payment_key || '|' || status || '|' || (approved_at IS NOT NULL) || '|' || coalesce(secret, '') || '|' "
				+ "|| (raw_response->>'status') FROM payments WHERE id = '" + live + "'")).containsExactly("k-o3c|approved|true|s-1|DONE");
		assertThat(rows("SELECT status || '|' || (raw_response->>'code') FROM payments WHERE id = '" + toFail + "'"))
			.containsExactly("failed|REJECT_CARD_PAYMENT");

		// 시험 정리 길: TRUNCATE orders CASCADE 가 결제도 비운다(행 트리거를 부르지 않는다)
		exec("TRUNCATE orders, order_items, order_agreements, terms CASCADE");
		assertThat(rows("SELECT count(*) FROM payments")).containsExactly("0");
	}

	static final String HOOK = "INSERT INTO webhook_events (pg, event_id, event_type, order_id, payment_id, status, outcome, payload) "
			+ "VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb)";

	/** 칸 여덟을 채운 처리 전 수신 행. */
	static Object[] hook(UUID orderId, UUID paymentId, String eventId) {
		return new Object[] { "toss", eventId, "PAYMENT_STATUS_CHANGED", orderId, paymentId, "received", null, "{\"status\":\"DONE\"}" };
	}

	UUID hookId(String eventId) throws SQLException {
		return UUID.fromString(rows("SELECT id FROM webhook_events WHERE event_id = '" + eventId + "'").get(0));
	}

	/**
	 * 3-E 스펙 4절(V25), P3E-1: 칸 집합, CHECK 일곱(제약 이름까지)·같은 (pg, 이벤트 키) 하나·FK 둘, 지우기·정해진 칸 여덟(같은 값도)·끝난 행의
	 * 상태와 결과 고치기는 거부, received 에서 한 번 바뀌는 것과 끝난 행의 updated_at 은 지난다. 색인 다섯과 부분 색인 술어. TRUNCATE CASCADE 가
	 * 시험 정리 길이다.
	 */
	@Test
	void V25_웹훅_표의_제약과_트리거와_색인과_권한이_스펙_그대로다() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		assertThat(rows("SELECT column_name FROM information_schema.columns WHERE table_schema = 'public' "
				+ "AND table_name = 'webhook_events'")).containsExactlyInAnyOrder("id", "pg", "event_id", "event_type", "order_id",
						"payment_id", "status", "outcome", "payload", "created_at", "updated_at");
		assertThat(rows("SELECT indexdef FROM pg_indexes WHERE indexname IN ('webhook_events_pg_event_key', "
				+ "'webhook_events_received_idx', 'webhook_events_created_idx', 'webhook_events_failed_idx', 'payments_pending_idx')"))
			.containsExactlyInAnyOrder(
					"CREATE UNIQUE INDEX webhook_events_pg_event_key ON public.webhook_events USING btree (pg, event_id)",
					"CREATE INDEX webhook_events_received_idx ON public.webhook_events USING btree (created_at) "
							+ "WHERE (status = 'received'::text)",
					"CREATE INDEX webhook_events_created_idx ON public.webhook_events USING btree (created_at)",
					"CREATE INDEX webhook_events_failed_idx ON public.webhook_events USING btree (payment_id) "
							+ "WHERE (status = 'failed'::text)",
					"CREATE INDEX payments_pending_idx ON public.payments USING btree (status, created_at) "
							+ "WHERE (status = 'pending'::text)");

		UUID o = orderId("MIG-HOOK1");
		exec(PAY, pay(o, "k-hook1"));
		UUID p = UUID.fromString(rows("SELECT id FROM payments WHERE payment_key = 'k-hook1'").get(0));
		// CHECK 일곱(칸마다 제약 이름까지)
		for (String pg : List.of("Toss", "", "1toss", "t".repeat(33), "to-ss")) {
			violates("23514", "webhook_events_pg_check", HOOK, with(hook(o, p, "e-pg"), 0, pg));
		}
		violates("23514", "webhook_events_event_id_check", HOOK, hook(o, p, ""));
		violates("23514", "webhook_events_event_id_check", HOOK, hook(o, p, "e".repeat(301)));
		violates("23514", "webhook_events_event_type_check", HOOK, with(hook(o, p, "e-t0"), 2, ""));
		violates("23514", "webhook_events_event_type_check", HOOK, with(hook(o, p, "e-t65"), 2, "t".repeat(65)));
		violates("23514", "webhook_events_status_check", HOOK, with(hook(o, p, "e-st"), 5, "processing", 6, "paid"));
		violates("23514", "webhook_events_outcome_check", HOOK, with(hook(o, p, "e-oc1"), 5, "done", 6, "Paid"));
		violates("23514", "webhook_events_outcome_check", HOOK, with(hook(o, p, "e-oc2"), 5, "done", 6, "a".repeat(33)));
		violates("23514", "webhook_events_outcome_status_check", HOOK, with(hook(o, p, "e-os1"), 6, "paid"));
		violates("23514", "webhook_events_outcome_status_check", HOOK, with(hook(o, p, "e-os2"), 5, "done"));
		// FK 둘
		violates("23503", "webhook_events_order_fkey", HOOK, hook(UUID.randomUUID(), p, "e-fk1"));
		violates("23503", "webhook_events_payment_fkey", HOOK, hook(o, UUID.randomUUID(), "e-fk2"));
		// 경계는 지난다: pg 32자·이벤트 키 300자·종류 64자·결과 32자
		exec(HOOK, with(hook(o, p, "e".repeat(300)), 0, "t".repeat(32), 2, "t".repeat(64)));
		exec(HOOK, with(hook(o, p, "e-ok32"), 5, "done", 6, "a".repeat(32)));
		// 같은 (pg, 이벤트 키) 둘은 23505, 다른 pg 면 지난다
		exec(HOOK, hook(o, p, "e-dup"));
		violates("23505", "webhook_events_pg_event_key", HOOK, hook(o, p, "e-dup"));
		exec(HOOK, with(hook(o, p, "e-dup"), 0, "other_pg"));
		assertThat(rows("SELECT status FROM webhook_events WHERE event_id = 'e-dup' AND pg = 'other_pg'")).containsExactly("received");

		// 트리거: 지우기, 정해진 칸 여덟을 같은 값으로 SET(received 행이어도)
		UUID live = hookId("e-dup");
		violates("P0001", null, "DELETE FROM webhook_events WHERE id = ?", live);
		assertThatThrownBy(() -> exec("DELETE FROM webhook_events WHERE id = ?", live))
			.hasMessageContaining("webhook_events 행은 DELETE 할 수 없습니다");
		for (String col : List.of("id", "pg", "event_id", "event_type", "order_id", "payment_id", "payload", "created_at")) {
			violates("P0001", null, "UPDATE webhook_events SET " + col + " = " + col + " WHERE id = ?", live);
		}
		// 지나는 것: received → done(+결과), received → failed(+결과)
		exec("UPDATE webhook_events SET status = 'done', outcome = 'paid', updated_at = now() WHERE id = ?", live);
		exec(HOOK, hook(o, p, "e-fail"));
		UUID failed = hookId("e-fail");
		exec("UPDATE webhook_events SET status = 'failed', outcome = 'error' WHERE id = ?", failed);
		// 끝난 행: done → received·failed → done·결과 고치기(같은 값도)는 거부, updated_at 만은 지난다
		violates("P0001", null, "UPDATE webhook_events SET status = 'received', outcome = NULL WHERE id = ?", live);
		violates("P0001", null, "UPDATE webhook_events SET status = 'done', outcome = 'paid' WHERE id = ?", failed);
		for (UUID done : List.of(live, failed)) {
			violates("P0001", null, "UPDATE webhook_events SET outcome = 'unchanged' WHERE id = ?", done);
			violates("P0001", null, "UPDATE webhook_events SET outcome = outcome WHERE id = ?", done);
			violates("P0001", null, "UPDATE webhook_events SET status = status WHERE id = ?", done);
			exec("UPDATE webhook_events SET updated_at = now() WHERE id = ?", done);
		}
		assertThat(rows("SELECT status || '|' || outcome FROM webhook_events WHERE id IN ('" + live + "', '" + failed
				+ "') ORDER BY status")).containsExactly("done|paid", "failed|error");

		// 권한 둘은 operator 에만(원문 D15 2.5, CQ15 (가))
		for (String perm : List.of("payment.view", "order.update")) {
			assertThat(rows("SELECT r.key FROM role_permissions rp JOIN roles r ON r.id = rp.role_id "
					+ "JOIN permissions p ON p.id = rp.permission_id WHERE p.key = '" + perm + "'")).as(perm).containsExactly("operator");
		}

		// 시험 정리 길: TRUNCATE orders CASCADE 가 결제와 수신 이력도 비운다(행 트리거를 부르지 않는다)
		exec("TRUNCATE orders, order_items, order_agreements, terms CASCADE");
		assertThat(rows("SELECT count(*) FROM webhook_events")).containsExactly("0");
	}

	static final String SHIP = "INSERT INTO shipments (order_id, kind, carrier, tracking_no) VALUES (?, ?, ?, ?)";

	/**
	 * 3-F 스펙 4절(V26), P3F-1: orders.delivered_at(트리거 목록 밖)·색인 둘, shipments 의 CHECK 셋(제약 이름까지)·최초 발송 하나(교환은 V29 짝 CHECK)·FK,
	 * 지우기·정해진 칸 다섯(같은 값도) 거부, 택배사·송장번호·updated_at 고치기는 지남. 색인 넷과 부분 술어. order.view 는 operator 에만,
	 * order.update 는 한 행이고 설명이 바뀌었다. TRUNCATE CASCADE 가 시험 정리 길이다.
	 */
	@Test
	void V26_송장_표와_배송완료_칸과_색인과_권한이_스펙_그대로다() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		assertThat(rows("SELECT column_name FROM information_schema.columns WHERE table_schema = 'public' "
				+ "AND table_name = 'shipments'")).containsExactlyInAnyOrder("id", "order_id", "kind", "carrier", "tracking_no",
						"shipped_at", "created_at", "updated_at", "return_id");
		assertThat(rows("SELECT data_type || '|' || is_nullable FROM information_schema.columns WHERE table_schema = 'public' "
				+ "AND table_name = 'orders' AND column_name = 'delivered_at'")).containsExactly("timestamp with time zone|YES");
		assertThat(rows("SELECT indexdef FROM pg_indexes WHERE indexname IN ('orders_delivered_idx', 'orders_created_idx', "
				+ "'shipments_order_initial_key', 'shipments_order_idx')"))
			.containsExactlyInAnyOrder(
					"CREATE INDEX orders_delivered_idx ON public.orders USING btree (delivered_at) WHERE (status = 'delivered'::text)",
					"CREATE INDEX orders_created_idx ON public.orders USING btree (created_at, id)",
					"CREATE UNIQUE INDEX shipments_order_initial_key ON public.shipments USING btree (order_id) "
							+ "WHERE (kind = 'initial'::text)",
					"CREATE INDEX shipments_order_idx ON public.shipments USING btree (order_id)");

		// 배송완료 시각은 orders_no_update_cols 목록 밖이다
		UUID o = orderId("MIG-SHIP1");
		exec("UPDATE orders SET delivered_at = now() WHERE id = ?", o);
		assertThat(rows("SELECT count(*) FROM orders WHERE delivered_at IS NOT NULL AND id = '" + o + "'")).containsExactly("1");

		// CHECK 셋(칸마다 제약 이름까지)과 FK
		violates("23514", "shipments_kind_check", SHIP, o, "return", "cj", "1");
		for (String carrier : List.of("CJ", "c".repeat(33), "", "1cj", "c-j")) {
			violates("23514", "shipments_carrier_check", SHIP, o, "initial", carrier, "1");
		}
		for (String no : List.of("", "1".repeat(65), "12 34", "12/34", "<b>")) {
			violates("23514", "shipments_tracking_no_check", SHIP, o, "initial", "cj", no);
		}
		violates("23503", "shipments_order_fkey", SHIP, UUID.randomUUID(), "initial", "cj", "1");
		// 경계는 지난다: 택배사 32자·송장 64자
		exec(SHIP, orderId("MIG-SHIP2"), "initial", "c".repeat(32), "1".repeat(64));

		// 최초 발송은 주문당 하나. 교환 발송은 V29 부터 교환 id 가 있어야 한다(짝 CHECK — 교환 건당 하나는 V29 시험)
		exec(SHIP, o, "initial", "cj", "1234-5678-9012");
		violates("23505", "shipments_order_initial_key", SHIP, o, "initial", "hanjin", "1");
		violates("23514", "shipments_return_pair_check", SHIP, o, "exchange", "hanjin", "1");
		violates("23514", "shipments_return_pair_check", SHIP, o, "exchange", "hanjin", "2");

		// 트리거: 지우기, 정해진 칸 다섯을 같은 값으로 SET
		UUID s = UUID.fromString(rows("SELECT id FROM shipments WHERE order_id = '" + o + "' AND kind = 'initial'").get(0));
		violates("P0001", null, "DELETE FROM shipments WHERE id = ?", s);
		assertThatThrownBy(() -> exec("DELETE FROM shipments WHERE id = ?", s)).hasMessageContaining("shipments 행은 DELETE 할 수 없습니다");
		for (String col : List.of("id", "order_id", "kind", "shipped_at", "created_at")) {
			violates("P0001", null, "UPDATE shipments SET " + col + " = " + col + " WHERE id = ?", s);
		}
		// 지나는 것: 택배사·송장번호·updated_at
		exec("UPDATE shipments SET carrier = 'hanjin', tracking_no = '999', updated_at = now() WHERE id = ?", s);
		assertThat(rows("SELECT carrier || '|' || tracking_no || '|' || kind FROM shipments WHERE id = '" + s + "'"))
			.containsExactly("hanjin|999|initial");

		// 권한: order.view 는 operator 에만(원문 D15 2.5), order.update 는 V25 의 한 행 그대로이고 설명만 바뀌었다
		assertThat(rows("SELECT r.key FROM role_permissions rp JOIN roles r ON r.id = rp.role_id "
				+ "JOIN permissions p ON p.id = rp.permission_id WHERE p.key = 'order.view'")).containsExactly("operator");
		assertThat(rows("SELECT description FROM permissions WHERE key = 'order.view'")).containsExactly("주문 목록·상세를 본다");
		assertThat(rows("SELECT description FROM permissions WHERE key = 'order.update'"))
			.containsExactly("주문 상태를 바꾸고 송장을 입력한다(결제 목록의 PG 결과로 반영 포함)");
		assertThat(rows("SELECT r.key FROM role_permissions rp JOIN roles r ON r.id = rp.role_id "
				+ "JOIN permissions p ON p.id = rp.permission_id WHERE p.key = 'order.update'")).containsExactly("operator");

		// 시험 정리 길: TRUNCATE orders CASCADE 가 송장도 비운다(행 트리거를 부르지 않는다)
		exec("TRUNCATE orders, order_items, order_agreements, terms CASCADE");
		assertThat(rows("SELECT count(*) FROM shipments")).containsExactly("0");
	}

	static final String REFUND = "INSERT INTO refunds (order_id, payment_id, kind, status, requester, amount, request_key, sent_at, "
			+ "done_via, done_at, reject_reason, attempt, pg_code) VALUES (?, ?, ?, ?, ?, ?, ?, ?::timestamptz, ?, ?::timestamptz, ?, ?, ?)";

	/** 칸 열셋을 채운 접수 행(부분 환불 1,000). */
	static Object[] refund(UUID orderId, UUID paymentId, String key) {
		return new Object[] { orderId, paymentId, "partial", "requested", "customer", 1000, key, null, null, null, null, 1, null };
	}

	static String key(int n) {
		return String.format("00000000-0000-4000-8000-%012d", n);
	}

	/**
	 * 3-G 스펙 4절(V27), P3G-1: 선점 두 칸과 CHECK, refunds·refund_items 의 CHECK(제약 이름까지)·주문·종류·키 하나·결제당 sent 하나·FK,
	 * 지우기·정해진 칸(같은 값도)·끝난 행 고치기·품목 행 고치기는 거부, requested → sent → done·선점 칸 고치기·0원 partial 은 지난다. 색인 셋.
	 * order.cancel·order.refund 는 operator 에만. TRUNCATE CASCADE 가 시험 정리 길이다.
	 */
	@Test
	void V27_환불_표와_선점_칸과_트리거와_권한이_스펙_그대로다() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		assertThat(rows("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank").getLast()).isEqualTo("37");
		assertThat(rows("SELECT column_name FROM information_schema.columns WHERE table_schema = 'public' AND table_name = 'refunds'"))
			.containsExactlyInAnyOrder("id", "order_id", "payment_id", "kind", "status", "requester", "amount", "reason", "reject_reason",
					"request_key", "attempt", "sent_at", "pg_code", "pg_response", "done_via", "done_at", "created_at", "updated_at", "return_id");
		assertThat(rows("SELECT column_name FROM information_schema.columns WHERE table_schema = 'public' "
				+ "AND table_name = 'refund_items'")).containsExactlyInAnyOrder("refund_id", "order_item_id", "quantity", "amount", "created_at",
						"exchanged_quantity");
		assertThat(rows("SELECT indexdef FROM pg_indexes WHERE indexname IN ('refunds_payment_sent_key', 'refunds_order_idx', "
				+ "'refunds_payment_idx')"))
			.containsExactlyInAnyOrder(
					"CREATE UNIQUE INDEX refunds_payment_sent_key ON public.refunds USING btree (payment_id) WHERE (status = 'sent'::text)",
					"CREATE INDEX refunds_order_idx ON public.refunds USING btree (order_id)",
					"CREATE INDEX refunds_payment_idx ON public.refunds USING btree (payment_id)");

		// 선점 두 칸: 결제액 넘음·음수, pending 결제의 선점, 수량 넘음
		UUID o = orderId("MIG-REF1");
		exec(PAY, with(pay(o, "k-ref1"), 2, "approved", 7, "2026-12-13 00:00:00+00"));
		UUID p = UUID.fromString(rows("SELECT id FROM payments WHERE payment_key = 'k-ref1'").get(0));
		violates("23514", "payments_refunded_check", "UPDATE payments SET refunded_amount = 5501 WHERE id = ?", p);
		violates("23514", "payments_refunded_check", "UPDATE payments SET refunded_amount = -1 WHERE id = ?", p);
		UUID pendingOrder = orderId("MIG-REF2");
		exec(PAY, pay(pendingOrder, "k-ref2"));
		violates("23514", "payments_refund_approved_check", "UPDATE payments SET refunded_amount = 1 WHERE payment_key = 'k-ref2'");
		UUID prod = UUID.fromString(rows("INSERT INTO products (slug, name, base_price) VALUES ('mig-ref', '시험 상품', 1000) RETURNING id").get(0));
		UUID variant = UUID.fromString(rows("INSERT INTO product_variants (product_id, option_values) VALUES ('" + prod
				+ "', '{}') RETURNING id").get(0));
		UUID item = UUID.fromString(rows("INSERT INTO order_items (order_id, product_id, variant_id, product_name, option_label, unit_price, "
				+ "quantity, discount_amount) VALUES ('" + o + "', '" + prod + "', '" + variant + "', '시험 상품', '', 1000, 2, 0) RETURNING id").get(0));
		violates("23514", "order_items_settled_check", "UPDATE order_items SET settled_quantity = 3 WHERE id = ?", item);
		violates("23514", "order_items_settled_check", "UPDATE order_items SET settled_quantity = -1 WHERE id = ?", item);
		// 지나는 것: 선점 칸 고치기(트리거 목록 밖 — approved 결제여도)
		exec("UPDATE payments SET refunded_amount = 5500 WHERE id = ?", p);
		exec("UPDATE payments SET refunded_amount = 0 WHERE id = ?", p);
		exec("UPDATE order_items SET settled_quantity = 2 WHERE id = ?", item);
		exec("UPDATE order_items SET settled_quantity = 0 WHERE id = ?", item);

		// refunds CHECK(칸마다 제약 이름까지)
		Object[] r = refund(o, p, key(1));
		// return·exchange 는 V28·V29 가 받는다(return_id 짝 CHECK 는 V28·V29 시험) — 목록 밖 값으로 종류 CHECK 를 본다
		violates("23514", "refunds_kind_check", REFUND, with(r, 2, "swap"));
		violates("23514", "refunds_status_check", REFUND, with(r, 3, "approved"));
		violates("23514", "refunds_requester_check", REFUND, with(r, 4, "system"));
		violates("23514", "refunds_amount_check", REFUND, with(r, 5, -1));
		violates("23514", "refunds_amount_check", REFUND, with(r, 5, 2_000_000_001));
		violates("23514", "refunds_cancel_amount_check", REFUND, with(r, 2, "cancel", 5, 0));
		violates("23514", "refunds_request_key_check", REFUND, with(r, 6, key(1).toUpperCase().replace('0', 'A')));
		violates("23514", "refunds_request_key_check", REFUND, with(r, 6, key(1).substring(1)));
		violates("23514", "refunds_sent_at_check", REFUND, with(r, 3, "sent"));
		violates("23514", "refunds_done_at_check", REFUND, with(r, 3, "done", 8, "pg"));
		violates("23514", "refunds_done_via_pair_check", REFUND, with(r, 3, "done", 9, "2026-12-13 00:00:00+00"));
		violates("23514", "refunds_done_via_check", REFUND, with(r, 3, "done", 8, "card", 9, "2026-12-13 00:00:00+00"));
		violates("23514", "refunds_zero_check", REFUND, with(r, 3, "done", 8, "zero", 9, "2026-12-13 00:00:00+00"));
		violates("23514", "refunds_rejected_check", REFUND, with(r, 3, "rejected"));
		violates("23514", "refunds_rejected_check", REFUND, with(r, 10, "사유"));
		violates("23514", "refunds_reject_reason_check", REFUND, with(r, 3, "rejected", 10, ""));
		violates("23514", "refunds_attempt_check", REFUND, with(r, 11, 0));
		violates("23514", "refunds_pg_code_check", REFUND, with(r, 12, ""));
		violates("23514", "refunds_reason_check", "INSERT INTO refunds (order_id, payment_id, kind, requester, amount, request_key, reason) "
				+ "VALUES (?, ?, 'partial', 'customer', 0, ?, ?)", o, p, key(2), "가".repeat(501));
		violates("23503", "refunds_order_fkey", REFUND, with(r, 0, UUID.randomUUID()));
		violates("23503", "refunds_payment_fkey", REFUND, with(r, 1, UUID.randomUUID()));

		// 주문·종류·키 하나(종류가 다르면 지난다), 결제당 sent 하나
		exec(REFUND, r);
		violates("23505", "refunds_order_kind_request_key", REFUND, r);
		exec(REFUND, with(r, 2, "cancel"));
		exec(REFUND, with(r, 0, orderId("MIG-REF3")));
		exec(REFUND, with(r, 6, key(3), 3, "sent", 7, "2026-12-13 00:00:00+00"));
		violates("23505", "refunds_payment_sent_key", REFUND, with(r, 6, key(4), 3, "sent", 7, "2026-12-13 00:00:00+00"));
		// 지나는 것: 0원 partial, 거부 사유 500자, 사유 500자
		exec(REFUND, with(r, 6, key(5), 5, 0));
		exec(REFUND, with(r, 6, key(6), 3, "rejected", 10, "가".repeat(500)));

		// refund_items: 수량 0~999(0 은 V29 교환 차액 환불), 금액 범위, FK, PK
		UUID first = UUID.fromString(rows("SELECT id FROM refunds WHERE request_key = '" + key(1) + "' AND kind = 'partial' AND order_id = '"
				+ o + "'").get(0));
		String ri = "INSERT INTO refund_items (refund_id, order_item_id, quantity, amount) VALUES (?, ?, ?, ?)";
		// 하한은 V31 refund_items_exchanged_check 가 먼저 막는다(e 기본 0 > −1, CHECK 는 이름 차례) — 상한은 1000 줄이 본다
		violates("23514", "refund_items_exchanged_check", ri, first, item, -1, 1000);
		violates("23514", "refund_items_quantity_check", ri, first, item, 1000, 1000);
		violates("23514", "refund_items_amount_check", ri, first, item, 1, -1);
		violates("23514", "refund_items_amount_check", ri, first, item, 1, 2_000_000_001);
		violates("23503", "refund_items_refund_fkey", ri, UUID.randomUUID(), item, 1, 1000);
		violates("23503", "refund_items_item_fkey", ri, first, UUID.randomUUID(), 1, 1000);
		exec(ri, first, item, 1, 1000);
		violates("23505", "refund_items_pkey", ri, first, item, 1, 1000);

		// 트리거: 환불·품목 지우기, 정해진 칸 아홉(같은 값도), 품목 고치기
		violates("P0001", null, "DELETE FROM refunds WHERE id = ?", first);
		assertThatThrownBy(() -> exec("DELETE FROM refunds WHERE id = ?", first)).hasMessageContaining("refunds 행은 DELETE 할 수 없습니다");
		for (String col : List.of("id", "order_id", "payment_id", "kind", "requester", "amount", "reason", "request_key", "created_at")) {
			violates("P0001", null, "UPDATE refunds SET " + col + " = " + col + " WHERE id = ?", first);
		}
		violates("P0001", null, "DELETE FROM refund_items WHERE refund_id = ?", first);
		violates("P0001", null, "UPDATE refund_items SET amount = amount WHERE refund_id = ?", first);
		// 지나는 것: sent → requested, requested → sent(+시각·코드·원문·시도) → done(+길·시각). 같은 결제의 둘째 sent 는 UPDATE 도 23505
		exec("UPDATE refunds SET status = 'requested' WHERE request_key = ?", key(3));
		exec("UPDATE refunds SET status = 'sent', sent_at = now(), pg_code = 'X', pg_response = '{}'::jsonb, attempt = 2, "
				+ "updated_at = now() WHERE id = ?", first);
		violates("23505", "refunds_payment_sent_key", "UPDATE refunds SET status = 'sent' WHERE request_key = ?", key(3));
		exec("UPDATE refunds SET status = 'done', done_via = 'pg', done_at = now() WHERE id = ?", first);
		// 끝난 행(done·rejected)은 같은 값도 거부
		UUID rejected = UUID.fromString(rows("SELECT id FROM refunds WHERE request_key = '" + key(6) + "'").get(0));
		for (UUID done : List.of(first, rejected)) {
			violates("P0001", null, "UPDATE refunds SET updated_at = updated_at WHERE id = ?", done);
			violates("P0001", null, "UPDATE refunds SET status = status WHERE id = ?", done);
		}
		assertThat(rows("SELECT status || '|' || done_via || '|' || attempt || '|' || pg_code FROM refunds WHERE id = '" + first + "'"))
			.containsExactly("done|pg|2|X");

		// 권한 둘은 operator 에만(원문 D15 2.5, CQ15 (가))
		for (String perm : List.of("order.cancel", "order.refund")) {
			assertThat(rows("SELECT r.key FROM role_permissions rp JOIN roles r ON r.id = rp.role_id "
					+ "JOIN permissions p ON p.id = rp.permission_id WHERE p.key = '" + perm + "'")).as(perm).containsExactly("operator");
		}
		assertThat(rows("SELECT description FROM permissions WHERE key IN ('order.cancel', 'order.refund') ORDER BY key"))
			.containsExactly("배송 전 주문을 전체 취소하고 취소 경로의 환불을 다룬다", "환불을 접수·실행·거부한다");

		// 시험 정리 길: TRUNCATE orders CASCADE 가 환불·품목도 비운다(행 트리거를 부르지 않는다)
		exec("TRUNCATE orders, order_items, order_agreements, terms CASCADE");
		assertThat(rows("SELECT (SELECT count(*) FROM refunds) + (SELECT count(*) FROM refund_items)")).containsExactly("0");
	}

	static final String RETURN = "INSERT INTO returns (order_id, kind, status, reason, reject_reason, fault, fee_policy, fee_amount) "
			+ "VALUES (?, ?, ?, ?, ?, ?, ?, ?)";

	/** 칸 여덟을 채운 접수 반품(스냅샷 없음). */
	static Object[] ret(UUID orderId) {
		return new Object[] { orderId, "return", "requested", "사이즈가 맞지 않음", null, null, null, null };
	}

	/** 수거 확인한 반품(구매자 귀책·deduct 3,000). */
	static Object[] collected(UUID orderId) {
		return with(ret(orderId), 2, "collected", 5, "buyer", 6, "deduct", 7, 3000);
	}

	static final String REFUND_RET = "INSERT INTO refunds (order_id, payment_id, kind, requester, amount, request_key, return_id) "
			+ "VALUES (?, ?, ?, 'admin', ?, ?, ?)";

	UUID returned(Object[] row) throws SQLException {
		try (Connection c = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
				PreparedStatement s = c.prepareStatement(RETURN + " RETURNING id")) {
			for (int i = 0; i < row.length; i++) {
				s.setObject(i + 1, row[i]);
			}
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getObject(1, UUID.class);
			}
		}
	}

	/**
	 * 3-H 스펙 4절(V28), P3H-1: returns·return_items 의 CHECK(제약 이름까지)·주문당 열린 반품 하나·반품당 환불 하나, refunds 의 return 종류·짝·0원,
	 * 지우기·정해진 칸(같은 값도)·수거 뒤 스냅샷·끝난 반품 고치기·반품 품목 고치기·refunds.return_id 고치기는 거부. order.return 은 operator 에만.
	 */
	@Test
	void V28_반품_표_CHECK_트리거_권한() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		assertThat(rows("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank").getLast()).isEqualTo("37");
		assertThat(rows("SELECT column_name FROM information_schema.columns WHERE table_schema = 'public' AND table_name = 'returns'"))
			.containsExactlyInAnyOrder("id", "order_id", "kind", "status", "reason", "reject_reason", "fault", "fee_policy", "fee_amount",
					"created_at", "updated_at", "new_variant_id", "new_option_label", "price_difference");
		assertThat(rows("SELECT column_name FROM information_schema.columns WHERE table_schema = 'public' AND table_name = 'return_items'"))
			.containsExactlyInAnyOrder("return_id", "order_item_id", "quantity", "exchanged_quantity");
		assertThat(rows("SELECT indexdef FROM pg_indexes WHERE indexname IN ('returns_order_open_key', 'returns_order_idx', "
				+ "'refunds_return_key')"))
			.containsExactlyInAnyOrder(
					"CREATE UNIQUE INDEX returns_order_open_key ON public.returns USING btree (order_id) "
							+ "WHERE (status = ANY (ARRAY['requested'::text, 'collected'::text]))",
					"CREATE INDEX returns_order_idx ON public.returns USING btree (order_id)",
					"CREATE UNIQUE INDEX refunds_return_key ON public.refunds USING btree (return_id) WHERE (return_id IS NOT NULL)");

		UUID o = orderId("MIG-RET1");
		exec(PAY, with(pay(o, "k-ret1"), 2, "approved", 7, "2026-12-13 00:00:00+00"));
		UUID p = UUID.fromString(rows("SELECT id FROM payments WHERE payment_key = 'k-ret1'").get(0));
		UUID prod = UUID.fromString(rows("INSERT INTO products (slug, name, base_price) VALUES ('mig-ret', '시험 상품', 1000) RETURNING id").get(0));
		UUID variant = UUID.fromString(rows("INSERT INTO product_variants (product_id, option_values) VALUES ('" + prod
				+ "', '{}') RETURNING id").get(0));
		UUID item = UUID.fromString(rows("INSERT INTO order_items (order_id, product_id, variant_id, product_name, option_label, unit_price, "
				+ "quantity, discount_amount) VALUES ('" + o + "', '" + prod + "', '" + variant + "', '시험 상품', '', 1000, 2, 0) RETURNING id").get(0));

		// 23514 열넷(제약 이름까지) — 줄마다 어기는 CHECK 는 하나다
		Object[] r = ret(o);
		violates("23514", "returns_kind_check", RETURN, with(r, 1, "swap"));
		violates("23514", "returns_status_check", RETURN, with(r, 2, "done"));
		violates("23514", "returns_fault_check", RETURN, with(collected(o), 5, "both"));
		violates("23514", "returns_fee_policy_check", RETURN, with(collected(o), 6, "free"));
		violates("23514", "returns_reason_check", RETURN, with(r, 3, ""));
		violates("23514", "returns_reason_check", RETURN, with(r, 3, "가".repeat(501)));
		violates("23514", "returns_snapshot_check", RETURN, with(r, 2, "collected"));
		violates("23514", "returns_snapshot_check", RETURN, with(r, 5, "buyer", 6, "deduct", 7, 3000));
		violates("23514", "returns_seller_fee_check", RETURN, with(collected(o), 5, "seller"));
		violates("23514", "returns_rejected_check", RETURN, with(r, 2, "rejected"));
		UUID open = returned(r);
		violates("23514", "return_items_quantity_check", "INSERT INTO return_items (return_id, order_item_id, quantity) VALUES (?, ?, 0)",
				open, item);
		violates("23514", "refunds_return_pair_check", REFUND_RET, o, p, "return", 1000, key(1), null);
		violates("23514", "refunds_return_pair_check", REFUND_RET, o, p, "partial", 1000, key(2), open);
		violates("23514", "refunds_cancel_amount_check", REFUND_RET, o, p, "cancel", 0, key(3), null);
		// 지나는 것: return 0원·partial 0원
		exec(REFUND_RET, o, p, "return", 0, key(4), open);
		exec(REFUND_RET, o, p, "partial", 0, key(5), null);

		// 23505: 같은 주문의 열린 반품 둘(requested·collected), 같은 반품의 환불 둘. 끝난 반품(settled·rejected)은 몇이든 지난다(판매자 귀책
		// 0원 스냅샷·사유 500자도)
		violates("23505", "returns_order_open_key", RETURN, r);
		violates("23505", "returns_order_open_key", RETURN, collected(o));
		violates("23505", "refunds_return_key", REFUND_RET, o, p, "return", 100, key(6), open);
		for (int i = 0; i < 2; i++) {
			exec(RETURN, with(r, 2, "rejected", 4, "수거 기사가 빈 상자를 받음"));
			exec(RETURN, with(collected(o), 2, "settled", 5, "seller", 7, 0, 3, "가".repeat(500)));
		}
		exec("INSERT INTO return_items (return_id, order_item_id, quantity) VALUES (?, ?, 2)", open, item);
		violates("23505", "return_items_pkey", "INSERT INTO return_items (return_id, order_item_id, quantity) VALUES (?, ?, 1)", open, item);
		violates("23503", "return_items_item_fkey", "INSERT INTO return_items (return_id, order_item_id, quantity) VALUES (?, ?, 1)", open,
				UUID.randomUUID());
		violates("23503", "returns_order_fkey", RETURN, with(r, 0, UUID.randomUUID()));

		// 트리거: 지우기, 정해진 칸 다섯(같은 값도), 반품 품목 고치기, refunds.return_id 고치기
		violates("P0001", null, "DELETE FROM returns WHERE id = ?", open);
		violates("P0001", null, "DELETE FROM return_items WHERE return_id = ?", open);
		violates("P0001", null, "UPDATE return_items SET quantity = quantity WHERE return_id = ?", open);
		for (String col : List.of("id", "order_id", "kind", "reason", "created_at")) {
			violates("P0001", null, "UPDATE returns SET " + col + " = " + col + " WHERE id = ?", open);
		}
		violates("P0001", null, "UPDATE refunds SET return_id = return_id WHERE request_key = ?", key(4));
		// 지나는 것: requested → collected(스냅샷 한 번에) → 스냅샷 칸 밖 SET(status)는 되고 스냅샷 칸은 같은 값도 거부 → settled
		exec("UPDATE returns SET status = 'collected', fault = 'buyer', fee_policy = 'deduct', fee_amount = 3000, updated_at = now() "
				+ "WHERE id = ?", open);
		for (String col : List.of("fault", "fee_policy", "fee_amount")) {
			violates("P0001", null, "UPDATE returns SET " + col + " = " + col + " WHERE id = ?", open);
		}
		exec("UPDATE returns SET status = 'settled', updated_at = now() WHERE id = ?", open);
		// 끝난 반품(settled·rejected)은 같은 값도 거부
		for (String status : List.of("settled", "rejected")) {
			UUID done = UUID.fromString(rows("SELECT id FROM returns WHERE status = '" + status + "' LIMIT 1").get(0));
			violates("P0001", null, "UPDATE returns SET updated_at = updated_at WHERE id = ?", done);
			violates("P0001", null, "UPDATE returns SET status = status WHERE id = ?", done);
		}
		// requested → rejected(사유와 함께)는 지난다
		UUID again = returned(r);
		exec("UPDATE returns SET status = 'rejected', reject_reason = '사진과 다른 물건', updated_at = now() WHERE id = ?", again);
		assertThat(rows("SELECT status || '|' || reject_reason FROM returns WHERE id = '" + again + "'")).containsExactly("rejected|사진과 다른 물건");

		// order.return 은 operator 에만(원문 D15 2.5, CQ15 (가))
		assertThat(rows("SELECT r.key FROM role_permissions rp JOIN roles r ON r.id = rp.role_id "
				+ "JOIN permissions p ON p.id = rp.permission_id WHERE p.key = 'order.return'")).containsExactly("operator");
		assertThat(rows("SELECT description FROM permissions WHERE key = 'order.return'")).containsExactly("반품을 수거 확인·거부·정산한다");

		// 시험 정리 길: TRUNCATE orders CASCADE 가 반품·반품 품목·환불도 비운다(행 트리거를 부르지 않는다)
		exec("TRUNCATE orders, order_items, order_agreements, terms CASCADE");
		assertThat(rows("SELECT (SELECT count(*) FROM returns) + (SELECT count(*) FROM return_items) + (SELECT count(*) FROM refunds)"))
			.containsExactly("0");
	}

	static final String EXCHANGE = "INSERT INTO returns (order_id, kind, status, reason, reject_reason, fault, fee_policy, fee_amount, "
			+ "new_variant_id, new_option_label, price_difference) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

	static final String SHIP_RET = "INSERT INTO shipments (order_id, kind, carrier, tracking_no, return_id) VALUES (?, ?, ?, ?, ?)";

	/**
	 * 3-H2 스펙 4.1(V29), P3H2-1(a): 교환 칸 셋의 짝 CHECK, 종류로 가른 스냅샷 CHECK, refunds 의 exchange 종류·짝·0원, refund_items 수량 0,
	 * shipments.return_id 짝·교환 건당 송장 하나, 새 칸 고치기 거부. 줄마다 어기는 CHECK 는 하나다.
	 */
	@Test
	void V29_교환_칸_CHECK_트리거() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		assertThat(rows("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank").getLast()).isEqualTo("37");
		UUID o = orderId("MIG-EXC1");
		exec(PAY, with(pay(o, "k-exc1"), 2, "approved", 7, "2026-12-13 00:00:00+00"));
		UUID p = UUID.fromString(rows("SELECT id FROM payments WHERE payment_key = 'k-exc1'").get(0));
		UUID prod = UUID.fromString(rows("INSERT INTO products (slug, name, base_price) VALUES ('mig-exc', '시험 상품', 1000) RETURNING id").get(0));
		UUID variant = UUID.fromString(rows("INSERT INTO product_variants (product_id, option_values) VALUES ('" + prod
				+ "', '{}') RETURNING id").get(0));
		UUID item = UUID.fromString(rows("INSERT INTO order_items (order_id, product_id, variant_id, product_name, option_label, unit_price, "
				+ "quantity, discount_amount) VALUES ('" + o + "', '" + prod + "', '" + variant + "', '시험 상품', '', 1000, 2, 0) RETURNING id").get(0));
		Object[] x = { o, "exchange", "requested", "사이즈 교환", null, null, null, null, variant, "색상: 파랑", -2000 };

		// 23514: 교환인데 새 조합·글자·Δ 중 하나 없음, 반품인데 하나 있음, 교환 collected 에 배송비 스냅샷, 반품 collected 에 스냅샷 없음(그대로)
		for (int col : new int[] { 8, 9, 10 }) {
			violates("23514", "returns_exchange_check", EXCHANGE, with(x, col, null));
			violates("23514", "returns_exchange_check", EXCHANGE, with(x, 1, "return", 8, col == 8 ? variant : null, 9, col == 9 ? "색상: 파랑" : null,
					10, col == 10 ? -2000 : null));
		}
		violates("23514", "returns_snapshot_check", EXCHANGE, with(x, 2, "collected", 5, "buyer", 6, "deduct", 7, 3000));
		violates("23514", "returns_snapshot_check", RETURN, with(ret(o), 2, "collected"));
		// 지나는 것: 교환 collected 스냅샷 없음(접수 행을 옮긴다)
		exec(EXCHANGE, x);
		UUID open = UUID.fromString(rows("SELECT id FROM returns WHERE kind = 'exchange' AND order_id = '" + o + "'").get(0));
		exec("UPDATE returns SET status = 'collected', updated_at = now() WHERE id = ?", open);
		// refunds: 다섯째 종류, exchange 0원, exchange 인데 return_id 없음
		violates("23514", "refunds_kind_check", REFUND_RET, o, p, "swap", 1000, key(1), null);
		violates("23514", "refunds_cancel_amount_check", REFUND_RET, o, p, "exchange", 0, key(2), open);
		violates("23514", "refunds_return_pair_check", REFUND_RET, o, p, "exchange", 1000, key(3), null);
		exec(REFUND_RET, o, p, "exchange", 3000, key(4), open);
		UUID refund = UUID.fromString(rows("SELECT id FROM refunds WHERE request_key = '" + key(4) + "'").get(0));
		// refund_items: 수량 −1 은 거부, 0 은 지난다
		String ri = "INSERT INTO refund_items (refund_id, order_item_id, quantity, amount) VALUES (?, ?, ?, ?)";
		// 하한은 V31 refund_items_exchanged_check 가 먼저 막는다(e 기본 0 > −1, CHECK 는 이름 차례)
		violates("23514", "refund_items_exchanged_check", ri, refund, item, -1, 3000);
		exec(ri, refund, item, 0, 3000);
		// shipments: exchange 송장인데 return_id 없음, 같은 교환의 송장 둘
		violates("23514", "shipments_return_pair_check", SHIP_RET, o, "exchange", "cj", "1", null);
		exec(SHIP_RET, o, "exchange", "cj", "1", open);
		violates("23505", "shipments_return_key", SHIP_RET, o, "exchange", "hanjin", "2", open);

		// P0001: 새 칸 셋·shipments.return_id 를 같은 값으로 SET(collected — 끝난 행 트리거 밖)
		for (String col : List.of("new_variant_id", "new_option_label", "price_difference")) {
			violates("P0001", null, "UPDATE returns SET " + col + " = " + col + " WHERE id = ?", open);
		}
		violates("P0001", null, "UPDATE shipments SET return_id = return_id WHERE return_id = ?", open);
		assertThat(rows("SELECT status || '|' || new_option_label || '|' || price_difference FROM returns WHERE id = '" + open + "'"))
			.containsExactly("collected|색상: 파랑|-2000");
	}

	/**
	 * 3-H2 스펙 8절 1(실측): 행이 있는 returns·refunds·refund_items·shipments 에 V29 를 올려도 표를 다시 쓰지 않는다(filenode 그대로).
	 * 기존 행이 새 CHECK 를 지나 그대로 남고 새 칸은 NULL 이다.
	 */
	@Test
	void V29_행이_있는_표에_V29_는_다시_쓰지_않는다() throws SQLException {
		Flyway to28 = Flyway.configure().dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())
			.locations("classpath:db/migration").target("28").cleanDisabled(false).load();
		to28.clean();
		to28.migrate();
		UUID o = orderId("MIG-EXC2");
		exec(PAY, with(pay(o, "k-exc2"), 2, "approved", 7, "2026-12-13 00:00:00+00"));
		UUID p = UUID.fromString(rows("SELECT id FROM payments WHERE payment_key = 'k-exc2'").get(0));
		UUID prod = UUID.fromString(rows("INSERT INTO products (slug, name, base_price) VALUES ('mig-exc2', '시험 상품', 1000) RETURNING id").get(0));
		UUID variant = UUID.fromString(rows("INSERT INTO product_variants (product_id, option_values) VALUES ('" + prod
				+ "', '{}') RETURNING id").get(0));
		UUID item = UUID.fromString(rows("INSERT INTO order_items (order_id, product_id, variant_id, product_name, option_label, unit_price, "
				+ "quantity, discount_amount) VALUES ('" + o + "', '" + prod + "', '" + variant + "', '시험 상품', '', 1000, 2, 0) RETURNING id").get(0));
		UUID ret = returned(collected(o));
		exec("INSERT INTO return_items (return_id, order_item_id, quantity) VALUES (?, ?, 1)", ret, item);
		exec(REFUND_RET, o, p, "return", 1000, key(1), ret);
		exec(REFUND_RET, o, p, "partial", 1000, key(2), null);
		exec("INSERT INTO refund_items (refund_id, order_item_id, quantity, amount) SELECT id, ?, 1, 1000 FROM refunds WHERE order_id = ?", item, o);
		exec(SHIP, o, "initial", "cj", "1234-5678-9012");
		String nodes = "SELECT relname || '=' || pg_relation_filenode(oid) FROM pg_class WHERE relkind = 'r' "
				+ "AND relname IN ('returns', 'refunds', 'refund_items', 'shipments') ORDER BY relname";
		String data = "SELECT 'returns|' || id || '|' || kind || '|' || status || '|' || fault || '|' || fee_policy || '|' || fee_amount FROM returns "
				+ "UNION ALL SELECT 'refunds|' || id || '|' || kind || '|' || amount || '|' || coalesce(return_id::text, '-') FROM refunds "
				+ "UNION ALL SELECT 'refund_items|' || refund_id || '|' || quantity || '|' || amount FROM refund_items "
				+ "UNION ALL SELECT 'shipments|' || id || '|' || kind || '|' || tracking_no FROM shipments ORDER BY 1";
		List<String> nodesBefore = rows(nodes);
		List<String> dataBefore = rows(data);
		assertThat(nodesBefore).hasSize(4);
		assertThat(dataBefore).hasSize(6);

		flyway("classpath:db/migration").migrate();
		assertThat(rows("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank").getLast()).isEqualTo("37");
		assertThat(rows(nodes)).isEqualTo(nodesBefore);
		assertThat(rows(data)).isEqualTo(dataBefore);
		assertThat(rows("SELECT count(*) FROM returns WHERE new_variant_id IS NULL AND new_option_label IS NULL AND price_difference IS NULL"))
			.containsExactly("1");
		assertThat(rows("SELECT count(*) FROM shipments WHERE return_id IS NULL")).containsExactly("1");
	}

	static final String PAY_RET = "INSERT INTO payments (order_id, kind, status, pg, payment_key, amount, return_id) VALUES (?, ?, ?, 'toss', ?, ?, ?)";

	/** 3-H2b 계획 「SQL 글자」의 선점 문장 그대로. 금액은 교환 행에서 옮긴다. */
	static final String CLAIM = "INSERT INTO payments (order_id, kind, status, pg, payment_key, amount, return_id) SELECT t.order_id, 'exchange_diff', "
			+ "'pending', 'toss', ?, t.price_difference, t.id FROM returns t WHERE t.id = ? "
			+ "ON CONFLICT (return_id) WHERE kind = 'exchange_diff' AND status <> 'failed' DO NOTHING RETURNING id";

	/** 수거한 교환(차액 +2,000) 하나를 주문 orderNo 에 넣고 교환 id. */
	UUID diffExchange(String orderNo) throws SQLException {
		UUID o = orderId(orderNo);
		UUID prod = UUID.fromString(rows("INSERT INTO products (slug, name, base_price) VALUES ('" + orderNo.toLowerCase() + "', '시험 상품', 1000) "
				+ "RETURNING id").get(0));
		UUID variant = UUID.fromString(rows("INSERT INTO product_variants (product_id, option_values) VALUES ('" + prod
				+ "', '{}') RETURNING id").get(0));
		UUID item = UUID.fromString(rows("INSERT INTO order_items (order_id, product_id, variant_id, product_name, option_label, unit_price, "
				+ "quantity, discount_amount) VALUES ('" + o + "', '" + prod + "', '" + variant + "', '시험 상품', '', 1000, 1, 0) RETURNING id").get(0));
		exec(EXCHANGE, o, "exchange", "collected", "색 교환", null, null, null, null, variant, "색상: 검정", 2000);
		UUID x = UUID.fromString(rows("SELECT id FROM returns WHERE order_id = '" + o + "'").get(0));
		exec("INSERT INTO return_items (return_id, order_item_id, quantity) VALUES (?, ?, 1)", x, item);
		return x;
	}

	/** 선점 문장이 돌려준 행 수 — 0 이면 DO NOTHING(42P10 이면 예외). */
	int claim(String key, UUID exchange) throws SQLException {
		try (Connection c = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
				PreparedStatement s = c.prepareStatement(CLAIM)) {
			s.setString(1, key);
			s.setObject(2, exchange);
			try (ResultSet r = s.executeQuery()) {
				int n = 0;
				while (r.next()) {
					n++;
				}
				return n;
			}
		}
	}

	/**
	 * 3-H2 스펙 4.2(V30), P3H2-1(b): payments.return_id 짝 CHECK, 교환당 살아 있는 차액 결제 하나(failed 는 밖), return_id 고치기 거부. 줄마다
	 * 어기는 제약은 하나다.
	 */
	@Test
	void V30_차액_결제_짝_CHECK_살아_있는_하나_트리거() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		assertThat(rows("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank").getLast()).isEqualTo("37");
		assertThat(rows("SELECT indexdef FROM pg_indexes WHERE indexname = 'payments_exchange_live_key'")).containsExactly(
				"CREATE UNIQUE INDEX payments_exchange_live_key ON public.payments USING btree (return_id) "
						+ "WHERE ((kind = 'exchange_diff'::text) AND (status <> 'failed'::text))");
		UUID x = diffExchange("MIG-DIFF1");
		UUID o = UUID.fromString(rows("SELECT order_id FROM returns WHERE id = '" + x + "'").get(0));

		// 23514: exchange_diff 인데 return_id 없음, order 인데 있음
		violates("23514", "payments_return_pair_check", PAY_RET, o, "exchange_diff", "pending", "k-d1", 2000, null);
		violates("23514", "payments_return_pair_check", PAY_RET, o, "order", "pending", "k-d2", 5500, x);
		// 23505: 같은 교환의 살아 있는 둘(pending 둘, pending 뒤 approved)
		exec(PAY_RET, o, "exchange_diff", "pending", "k-d3", 2000, x);
		violates("23505", "payments_exchange_live_key", PAY_RET, o, "exchange_diff", "pending", "k-d4", 2000, x);
		violates("23505", "payments_exchange_live_key", "INSERT INTO payments (order_id, kind, status, pg, payment_key, amount, return_id, "
				+ "approved_at) VALUES (?, 'exchange_diff', 'approved', 'toss', 'k-d5', 2000, ?, now())", o, x);
		// 지나는 것: failed 하나 + 새 하나, 주문결제는 차액 결제와 따로 산다
		exec("UPDATE payments SET status = 'failed', updated_at = now() WHERE payment_key = 'k-d3'");
		exec(PAY_RET, o, "exchange_diff", "pending", "k-d6", 2000, x);
		exec(PAY_RET, o, "order", "pending", "k-d7", 5500, null);
		// P0001: return_id 를 같은 값으로 SET(pending 행이어도)
		violates("P0001", null, "UPDATE payments SET return_id = return_id WHERE payment_key = ?", "k-d6");
		assertThat(rows("SELECT payment_key || '|' || kind || '|' || status || '|' || coalesce(return_id::text, '-') FROM payments ORDER BY payment_key"))
			.containsExactly("k-d3|exchange_diff|failed|" + x, "k-d6|exchange_diff|pending|" + x, "k-d7|order|pending|-");
	}

	/** 3-H2 스펙 8절 3(실측): 선점의 ON CONFLICT 술어가 부분 색인 payments_exchange_live_key 를 고른다 — 둘째는 0행(42P10 이 아니다). */
	@Test
	void V30_선점_ON_CONFLICT_는_부분_색인을_고른다() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		UUID x = diffExchange("MIG-DIFF2");
		assertThat(claim("k-c1", x)).isEqualTo(1);
		assertThat(claim("k-c2", x)).isZero();
		assertThat(rows("SELECT payment_key || '|' || amount || '|' || status FROM payments WHERE return_id = '" + x + "'"))
			.containsExactly("k-c1|2000|pending");
		exec("UPDATE payments SET status = 'failed', updated_at = now() WHERE payment_key = 'k-c1'");
		assertThat(claim("k-c3", x)).isEqualTo(1);
		assertThat(rows("SELECT payment_key || '|' || status FROM payments WHERE return_id = '" + x + "' ORDER BY payment_key"))
			.containsExactly("k-c1|failed", "k-c3|pending");
	}

	/**
	 * 3-H2 스펙 8절 1(실측, V30 몫): 주문결제 행(approved·pending)이 있는 payments 에 V30 을 올려도 표를 다시 쓰지 않는다(filenode 그대로).
	 * 행은 그대로 새 CHECK 를 지나고 return_id 는 NULL 이다.
	 */
	@Test
	void V30_행이_있는_표에_V30_는_다시_쓰지_않는다() throws SQLException {
		Flyway to29 = Flyway.configure().dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())
			.locations("classpath:db/migration").target("29").cleanDisabled(false).load();
		to29.clean();
		to29.migrate();
		exec(PAY, with(pay(orderId("MIG-DIFF3"), "k-v30a"), 2, "approved", 7, "2026-12-14 00:00:00+00"));
		exec(PAY, pay(orderId("MIG-DIFF4"), "k-v30b"));
		String node = "SELECT pg_relation_filenode('payments')::text";
		String data = "SELECT id || '|' || payment_key || '|' || kind || '|' || status || '|' || amount || '|' || coalesce(approved_at::text, '-') "
				+ "FROM payments ORDER BY payment_key";
		List<String> nodeBefore = rows(node);
		List<String> dataBefore = rows(data);
		assertThat(dataBefore).hasSize(2);

		flyway("classpath:db/migration").migrate();
		assertThat(rows("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank").getLast()).isEqualTo("37");
		assertThat(rows(node)).isEqualTo(nodeBefore);
		assertThat(rows(data)).isEqualTo(dataBefore);
		assertThat(rows("SELECT count(*) FROM payments WHERE return_id IS NULL")).containsExactly("2");
	}

	/**
	 * 3-H3 스펙 5절(V31), 7.3: 반품·환불 품목의 교환 옵션 수량. V30 까지 넣은 행(반품 품목·부분 환불 품목·교환 차액 환불 품목 수량 0)은 0 으로 읽히고,
	 * CHECK 둘은 0~quantity 밖(교환 차액 환불 행은 수량 0 이라 0 만)을 막는다. 새 칸도 고칠 수 없다(트리거 그대로). 줄마다 어기는 CHECK 는 하나다.
	 */
	@Test
	void V31_나눔_칸_CHECK_둘_기본값_0() throws SQLException {
		Flyway to30 = Flyway.configure().dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())
			.locations("classpath:db/migration").target("30").cleanDisabled(false).load();
		to30.clean();
		to30.migrate();
		UUID o = orderId("MIG-SPLIT1");
		exec(PAY, with(pay(o, "k-split1"), 2, "approved", 7, "2026-12-14 00:00:00+00"));
		UUID p = UUID.fromString(rows("SELECT id FROM payments WHERE payment_key = 'k-split1'").get(0));
		UUID prod = UUID.fromString(rows("INSERT INTO products (slug, name, base_price) VALUES ('mig-split', '시험 상품', 1000) RETURNING id").get(0));
		UUID variant = UUID.fromString(rows("INSERT INTO product_variants (product_id, option_values) VALUES ('" + prod
				+ "', '{}') RETURNING id").get(0));
		UUID item = UUID.fromString(rows("INSERT INTO order_items (order_id, product_id, variant_id, product_name, option_label, unit_price, "
				+ "quantity, discount_amount) VALUES ('" + o + "', '" + prod + "', '" + variant + "', '시험 상품', '', 1000, 2, 0) RETURNING id").get(0));
		UUID ret = returned(collected(o));
		exec("INSERT INTO return_items (return_id, order_item_id, quantity) VALUES (?, ?, 2)", ret, item);
		exec(REFUND_RET, o, p, "partial", 1000, key(1), null);
		exec(EXCHANGE, o, "exchange", "settled", "색 교환", null, null, null, null, variant, "색상: 파랑", -2000);
		UUID x = UUID.fromString(rows("SELECT id FROM returns WHERE kind = 'exchange' AND order_id = '" + o + "'").get(0));
		exec(REFUND_RET, o, p, "exchange", 2000, key(2), x);
		String ri = "INSERT INTO refund_items (refund_id, order_item_id, quantity, amount) SELECT id, ?, ?, ? FROM refunds WHERE request_key = ?";
		exec(ri, item, 1, 1000, key(1));
		exec(ri, item, 0, 2000, key(2));

		flyway("classpath:db/migration").migrate();
		assertThat(rows("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank").getLast()).isEqualTo("37");
		assertThat(rows("SELECT table_name || '|' || column_default || '|' || is_nullable || '|' || data_type FROM information_schema.columns "
				+ "WHERE table_schema = 'public' AND column_name = 'exchanged_quantity' ORDER BY table_name"))
			.containsExactly("refund_items|0|NO|integer", "return_items|0|NO|integer");
		assertThat(rows("SELECT 'return|' || quantity || '|' || exchanged_quantity FROM return_items UNION ALL "
				+ "SELECT 'refund|' || quantity || '|' || exchanged_quantity FROM refund_items ORDER BY 1"))
			.containsExactly("refund|0|0", "refund|1|0", "return|2|0");

		// 23514: 반품 품목 −1·quantity + 1, 환불 품목 −1·quantity + 1, 교환 차액 환불 품목(수량 0)에 1
		UUID done = returned(with(collected(o), 2, "settled"));
		String rti = "INSERT INTO return_items (return_id, order_item_id, quantity, exchanged_quantity) VALUES (?, ?, ?, ?)";
		violates("23514", "return_items_exchanged_check", rti, done, item, 2, -1);
		violates("23514", "return_items_exchanged_check", rti, done, item, 2, 3);
		exec(REFUND_RET, o, p, "partial", 1000, key(3), null);
		exec(EXCHANGE, o, "exchange", "settled", "색 교환", null, null, null, null, variant, "색상: 빨강", -1000);
		UUID y = UUID.fromString(rows("SELECT id FROM returns WHERE kind = 'exchange' AND new_option_label = '색상: 빨강'").get(0));
		exec(REFUND_RET, o, p, "exchange", 1000, key(4), y);
		String rfi = "INSERT INTO refund_items (refund_id, order_item_id, quantity, exchanged_quantity, amount) SELECT id, ?, ?, ?, ? FROM refunds "
				+ "WHERE request_key = ?";
		violates("23514", "refund_items_exchanged_check", rfi, item, 1, -1, 1000, key(3));
		violates("23514", "refund_items_exchanged_check", rfi, item, 1, 2, 1000, key(3));
		violates("23514", "refund_items_exchanged_check", rfi, item, 0, 1, 1000, key(4));
		// 지나는 것: 양 끝(quantity 와 같음)
		exec(rti, done, item, 2, 2);
		exec(rfi, item, 1, 1, 1000, key(3));
		exec(rfi, item, 0, 0, 1000, key(4));

		// P0001: 새 칸을 같은 값으로 SET(두 표 — 트리거 그대로)
		violates("P0001", null, "UPDATE return_items SET exchanged_quantity = exchanged_quantity WHERE return_id = ?", ret);
		violates("P0001", null, "UPDATE refund_items SET exchanged_quantity = exchanged_quantity WHERE order_item_id = ?", item);
	}

	/** 3-J 스펙 PJ-3(V32): user.delete 한 행. 어느 역할에도 주지 않는다 — superuser 만 행 없이 통과한다. */
	@Test
	void V32_user_delete_를_심고_어느_역할에도_주지_않는다() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		assertThat(rows("SELECT key FROM permissions WHERE key = 'user.delete'")).containsExactly("user.delete");
		assertThat(rows("SELECT count(*) FROM role_permissions rp JOIN permissions p ON p.id = rp.permission_id "
				+ "WHERE p.key = 'user.delete'")).containsExactly("0");
	}

	/**
	 * 6-J1(V33): theme.edit_content 는 operator 전역 하나. 화면 범위 칸(theme_screen)은 키 꼴·게시판 범위와 함께 불가이고 유일성에 들어간다.
	 * 값 표는 (테마, 화면) 하나에 객체 하나이고 themes 에 외래 키가 없다(테마를 지워도 값이 남는다). themes 의 크기 상한은 131072 다.
	 */
	@Test
	void V33_테마_화면_값_표와_화면_범위_부여() throws SQLException {
		// V33 의 모양을 본다 — V34 가 화면 범위 행에 테마 키 짝을 요구한다(그 시험은 아래)
		Flyway f = Flyway.configure().dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())
			.locations("classpath:db/migration").target("33").cleanDisabled(false).load();
		f.clean();
		f.migrate();
		assertThat(rows("SELECT r.key || ' ' || coalesce(rp.theme_screen, '-') FROM role_permissions rp JOIN roles r ON r.id = rp.role_id "
				+ "JOIN permissions p ON p.id = rp.permission_id WHERE p.key = 'theme.edit_content'")).containsExactly("operator -");

		// 값 표
		for (String[] keys : List.of(new String[] { "Ocean", "hero" }, new String[] { "../x", "hero" }, new String[] { "ocean", "a-b" },
				new String[] { "ocean", "../x" }, new String[] { "ocean", "" }, new String[] { "ocean", "Hero" })) {
			violates("23514", null, "INSERT INTO theme_screen_values (theme_key, screen_key, data) VALUES (?, ?, '{}'::jsonb)", keys[0],
					keys[1]);
		}
		violates("23514", null, "INSERT INTO theme_screen_values (theme_key, screen_key, data) VALUES ('ocean', 'hero', '[]'::jsonb)");
		exec("INSERT INTO theme_screen_values (theme_key, screen_key, data) VALUES ('ocean', 'hero', '{\"a\":\"b\"}'::jsonb)");
		violates("23505", null, "INSERT INTO theme_screen_values (theme_key, screen_key, data) VALUES ('ocean', 'hero', '{}'::jsonb)");
		exec("INSERT INTO theme_screen_values (theme_key, screen_key, data) VALUES ('dusk', 'hero', '{}'::jsonb)");

		// 화면 범위 칸
		String role = rows("SELECT id FROM roles WHERE key = 'editor'").get(0);
		String perm = rows("SELECT id FROM permissions WHERE key = 'theme.edit_content'").get(0);
		String grant = "INSERT INTO role_permissions (role_id, permission_id, board_id, theme_screen) VALUES (?::uuid, ?::uuid, ?::uuid, ?)";
		for (String bad : List.of("Hero", "../x", "a-b", "")) {
			violates("23514", null, grant, role, perm, null, bad);
		}
		UUID board = UUID.fromString(rows("INSERT INTO boards (slug, name) VALUES ('mig-screen', '시험') RETURNING id").get(0));
		violates("23514", "role_permissions_one_scope", grant, role, perm, board.toString(), "hero");
		exec(grant, role, perm, null, "hero");
		exec(grant, role, perm, null, "footer");
		exec(grant, role, perm, null, null);
		violates("23505", "role_permissions_uniq", grant, role, perm, null, "hero");
		violates("23505", "role_permissions_uniq", grant, role, perm, null, null);

		// themes 크기 상한: 4096 을 넘는 선언이 들어가고 131072 를 넘으면 거부
		exec("INSERT INTO themes (key, definition) VALUES ('ocean', ?::jsonb)", "{\"a\":\"" + "x".repeat(8000) + "\"}");
		violates("23514", "themes_definition_check", "INSERT INTO themes (key, definition) VALUES ('big', ?::jsonb)",
				"{\"a\":\"" + "x".repeat(131100) + "\"}");
	}

	/**
	 * 6-J3(V34, J1 검토 I-1 사용자 확정): 화면 범위 부여는 (테마 키, 화면 키) 쌍이다. 둘은 함께 NULL(전역·게시판 범위)이거나 함께 값이 있다.
	 * V33 에서 들어간 테마 키 없는 화면 범위 행은 지운다 — 어느 테마의 부여였는지 행에도 작업 로그에도 없다(fail-closed). 다른 행은 그대로다.
	 */
	@Test
	void V34_화면_범위_부여에_테마_키를_짝으로_달고_테마_키_없는_옛_행은_지운다() throws SQLException {
		Flyway to33 = Flyway.configure().dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())
			.locations("classpath:db/migration").target("33").cleanDisabled(false).load();
		to33.clean();
		to33.migrate();
		String role = rows("SELECT id FROM roles WHERE key = 'editor'").get(0);
		String perm = rows("SELECT id FROM permissions WHERE key = 'theme.edit_content'").get(0);
		String old = "INSERT INTO role_permissions (role_id, permission_id, theme_screen) VALUES (?::uuid, ?::uuid, ?)";
		exec(old, role, perm, "hero");
		exec(old, role, perm, null);
		// 게시판 범위 행과 다른 권한의 전역 행(심은 부여)은 그대로다(6-J3 독립 검토 M-5)
		UUID kept = UUID.fromString(rows("INSERT INTO boards (slug, name) VALUES ('mig-kept', '시험') RETURNING id").get(0));
		exec("INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT ?::uuid, id, ?::uuid FROM permissions WHERE key = 'post.read'",
				role, kept.toString());
		String others = "SELECT count(*) FILTER (WHERE board_id IS NOT NULL) || ' ' || count(*) FILTER (WHERE board_id IS NULL "
				+ "AND theme_screen IS NULL) FROM role_permissions";
		List<String> before = rows(others);
		flyway("classpath:db/migration").migrate();
		assertThat(rows(others)).isEqualTo(before);
		assertThat(rows("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank").getLast()).isEqualTo("37");
		assertThat(rows("SELECT r.key || ' ' || coalesce(rp.theme_key, '-') || ' ' || coalesce(rp.theme_screen, '-') FROM role_permissions rp "
				+ "JOIN roles r ON r.id = rp.role_id JOIN permissions p ON p.id = rp.permission_id WHERE p.key = 'theme.edit_content' ORDER BY 1"))
			.containsExactly("editor - -", "operator - -");

		String grant = "INSERT INTO role_permissions (role_id, permission_id, board_id, theme_key, theme_screen) "
				+ "VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?)";
		// 짝: 한쪽만 있으면 거부
		violates("23514", "role_permissions_theme_pair", grant, role, perm, null, null, "hero");
		violates("23514", "role_permissions_theme_pair", grant, role, perm, null, "ocean", null);
		// 테마 키 꼴은 themes·theme_screen_values 와 같다
		for (String bad : List.of("Ocean", "../x", "o_cean", "", "1ocean", "a".repeat(33))) {
			violates("23514", null, grant, role, perm, null, bad, "hero");
		}
		UUID board = UUID.fromString(rows("INSERT INTO boards (slug, name) VALUES ('mig-pair', '시험') RETURNING id").get(0));
		violates("23514", "role_permissions_one_scope", grant, role, perm, board.toString(), "ocean", "hero");
		// 같은 화면 키라도 테마가 다르면 다른 부여다. 같은 쌍은 한 번
		exec(grant, role, perm, null, "ocean", "hero");
		exec(grant, role, perm, null, "dusk", "hero");
		violates("23505", "role_permissions_uniq", grant, role, perm, null, "ocean", "hero");
		violates("23505", "role_permissions_uniq", grant, role, perm, null, null, null);
		assertThat(rows("SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'role_permissions_uniq'"))
			.containsExactly("UNIQUE NULLS NOT DISTINCT (role_id, permission_id, board_id, theme_key, theme_screen)");
	}

	/** 소셜 로그인 스펙: 소셜 계정 하나는 한 사용자에게만, 사용자는 프로바이더마다 하나, 사용자를 지우면 함께 지운다. */
	@Test
	void V35_소셜_연결은_양쪽으로_하나씩이고_사용자와_함께_지워진다() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		String a = rows("INSERT INTO users (email, password_hash) VALUES ('mig-sa@ondolith.test', '') RETURNING id").get(0);
		String b = rows("INSERT INTO users (email, password_hash) VALUES ('mig-sb@ondolith.test', '') RETURNING id").get(0);
		String link = "INSERT INTO social_accounts (user_id, provider, provider_uid) VALUES (?::uuid, ?, ?)";
		exec(link, a, "google", "g-1");
		exec(link, a, "kakao", "g-1");
		violates("23505", "social_accounts_uid_uniq", link, b, "google", "g-1");
		violates("23505", "social_accounts_user_provider_uniq", link, a, "google", "g-2");
		violates("23514", null, link, b, "github", "x");
		violates("23514", null, link, b, "naver", "");
		violates("23514", null, link, b, "naver", "x".repeat(256));
		exec(link, b, "naver", "x".repeat(255));
		exec("DELETE FROM users WHERE id = ?::uuid", a);
		assertThat(rows("SELECT provider FROM social_accounts ORDER BY provider")).containsExactly("naver");
	}

	/** 사이트 확장 스펙 2.5(원문 30 「Phase 6 — 사이트 확장의 앱 키」): 키 해시는 32바이트·유일, 이름 1~60자, 발급자가 지워져도 키는 남는다. */
	@Test
	void V36_앱_키는_32바이트_해시가_유일하고_발급자가_지워져도_남는다() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		String admin = rows("INSERT INTO users (email, password_hash) VALUES ('mig-ak@ondolith.test', '') RETURNING id").get(0);
		String key = "INSERT INTO api_keys (name, key_hash, created_by) VALUES (?, decode(?, 'hex'), ?::uuid)";
		String h1 = "11".repeat(32);
		exec(key, "flutter-android", h1, admin);
		violates("23505", "api_keys_key_hash_key", key, "other", h1, admin);
		violates("23514", null, key, "short", "11".repeat(31), admin);
		violates("23514", null, key, "", "22".repeat(32), admin);
		violates("23514", null, key, "x".repeat(61), "22".repeat(32), admin);
		exec(key, "x".repeat(60), "22".repeat(32), admin);
		exec("DELETE FROM users WHERE id = ?::uuid", admin);
		assertThat(rows("SELECT count(*) FROM api_keys WHERE created_by IS NULL AND revoked_at IS NULL AND last_used_at IS NULL"))
			.containsExactly("2");
	}

	/** 사이트 확장 스펙 3.3(원문 00033_app_login.sql): 번호는 정규화한 휴대폰 꼴·번호마다 하나, 해시는 32바이트, 틀린 횟수는 음수가 아니고, 대상은 1~200자다. */
	@Test
	void V37_문자_로그인_표는_번호_꼴과_32바이트_해시만_받는다() throws SQLException {
		Flyway f = flyway("classpath:db/migration");
		f.clean();
		f.migrate();
		String code = "INSERT INTO app_login_codes (phone, code_hash, expires_at, attempts) VALUES (?, decode(?, 'hex'), now(), ?)";
		exec(code, "01000000001", "11".repeat(32), 0);
		violates("23505", "app_login_codes_pkey", code, "01000000001", "22".repeat(32), 0);
		violates("23514", null, code, "010-0000-0002", "11".repeat(32), 0);
		violates("23514", null, code, "0212345678", "11".repeat(32), 0);
		violates("23514", null, code, "01000000002", "11".repeat(31), 0);
		violates("23514", null, code, "01000000002", "11".repeat(32), -1);
		String session = "INSERT INTO app_sessions (token_hash, subject, expires_at) VALUES (decode(?, 'hex'), ?, now())";
		exec(session, "11".repeat(32), "w-1");
		violates("23505", "app_sessions_pkey", session, "11".repeat(32), "w-2");
		violates("23514", null, session, "22".repeat(31), "w-2");
		violates("23514", null, session, "22".repeat(32), "");
		violates("23514", null, session, "22".repeat(32), "가".repeat(201));
		exec(session, "22".repeat(32), "가".repeat(200));
	}
}
