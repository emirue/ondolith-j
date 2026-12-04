package dev.ondolithj.admin;

import static dev.ondolithj.admin.PagesApiTest.fieldError;
import static dev.ondolithj.admin.PagesApiTest.refused;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.shared.Themes;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-202 테마 목록·활성 교체(1-D 스펙 5.2 1-D1 둘). operation_logs 는 비울 수 없으니 시험마다 새 계정으로 센다.
 * 시험마다 themes 와 theme.active 를 비운다.
 */
class ThemesApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static final String NOT_FOUND = "테마를 찾을 수 없습니다";

	static final String UNUSABLE = "사용할 수 없는 테마입니다";

	static final String OCEAN = """
			{"format": 1, "key": "ocean", "name": "오션", "author": "예시 제작자", "version": "1.0.0", "base": "light",
			 "colors": {"background": "#fbfdff", "foreground": "#0b1b2b", "muted": "#e6eef7", "muted-foreground": "#3a4d63",
			            "primary": "#0b5cad", "primary-foreground": "#ffffff", "border": "#b8c7d9"}}""";

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 질의 수를 세려고 pg_stat_statements 를 올린다(MenusApiTest 와 같다)
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		// 앱 연결의 잠금 대기에 상한을 둔다 — 잠금이 잘못되면 멈추지 않고 실패한다(MenusApiTest 와 같다)
		f.start(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
		f.sql("CREATE EXTENSION pg_stat_statements");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@BeforeEach
	void clear() throws SQLException {
		f.sql("DELETE FROM themes");
		f.sql("DELETE FROM settings WHERE key = 'theme.active'");
	}

	record Login(UUID id, TestHttp http) {
	}

	static Login login(String... roles) throws Exception {
		String email = "themes" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = f.user(email, roles);
		return new Login(id, f.loginAs(email));
	}

	/** 시험 역할을 새로 만들고 권한 키들을 준다. 역할 키를 돌려준다. */
	static String role(String... perms) throws SQLException {
		String key = "probe_th" + SEQ.incrementAndGet();
		f.sql("INSERT INTO roles (key, name) VALUES (?, '시험')", key);
		for (String p : perms) {
			f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
					+ "WHERE r.key = ? AND p.key = ?", key, p);
		}
		return key;
	}

	static void theme(String key, String definition) throws SQLException {
		f.sql("INSERT INTO themes (key, definition) VALUES (?, ?::jsonb)", key, definition);
	}

	static HttpResponse<String> list(TestHttp http) throws Exception {
		return http.get("/api/admin/themes");
	}

	static HttpResponse<String> activate(TestHttp http, String key) throws Exception {
		return http.post("/api/admin/themes/active", json.writeValueAsString(java.util.Collections.singletonMap("key", key)));
	}

	static void noContent(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
	}

	static JsonNode listed(TestHttp http) throws Exception {
		HttpResponse<String> r = list(http);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return json.readTree(r.body());
	}

	static String active() throws SQLException {
		return text("SELECT value FROM settings WHERE key = 'theme.active'");
	}

	static String siteThemeKey() throws Exception {
		return json.readTree(f.http().get("/api/site").body()).at("/theme/key").asString();
	}

	/** 그 계정의 작업 로그(로그인 빼고) `action|target_type|target_id|summary`, 남긴 순서. */
	static List<String> logs(UUID actor) throws SQLException {
		List<String> out = new ArrayList<>();
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT action || '|' || target_type || '|' || target_id || '|' || summary "
						+ "FROM operation_logs WHERE actor_user_id = ? AND action <> 'auth.login' ORDER BY created_at, id")) {
			s.setObject(1, actor);
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					out.add(r.getString(1));
				}
			}
		}
		return out;
	}

	static String text(String sql, Object... params) throws SQLException {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			try (ResultSet r = s.executeQuery()) {
				return r.next() ? r.getString(1) : null;
			}
		}
	}

	/** 앱이 보낸 질의 중 like 에 맞는 것의 수(이 시험의 통계 질의는 뺀다). */
	static long queries(String like) throws SQLException {
		return Long.parseLong(text("SELECT coalesce(sum(calls), 0) FROM pg_stat_statements WHERE query ILIKE ? "
				+ "AND query NOT ILIKE '%pg_stat_statements%'", like));
	}

	// ---- 권한 표 ----

	@Test
	void 익명은_401_CSRF_없으면_403() throws Exception {
		TestHttp anon = f.http();
		assertThat(list(anon).statusCode()).isEqualTo(401);
		assertThat(activate(anon, "dark").statusCode()).isEqualTo(401);
		Login op = login("operator");
		assertThat(op.http().postRaw("/api/admin/themes/active", "{\"key\": \"dark\"}").statusCode()).isEqualTo(403);
		assertThat(active()).isNull();
		assertThat(logs(op.id())).isEmpty();
	}

	@Test
	void editor_와_admin_access_만인_역할은_403_이고_설정과_기록이_그대로() throws Exception {
		for (Login who : List.of(login("editor"), login(role("admin.access")))) {
			assertThat(list(who.http()).statusCode()).isEqualTo(403);
			assertThat(activate(who.http(), "dark").statusCode()).isEqualTo(403);
			assertThat(logs(who.id())).isEmpty();
		}
		assertThat(active()).isNull();
	}

	@Test
	void 보기_권한만으로는_목록만_되고_켜기는_403() throws Exception {
		Login viewer = login(role("admin.access", "theme.view"));
		assertThat(list(viewer.http()).statusCode()).isEqualTo(200);
		assertThat(activate(viewer.http(), "dark").statusCode()).isEqualTo(403);
		assertThat(active()).isNull();
		assertThat(logs(viewer.id())).isEmpty();
	}

	@Test
	void 켜기_권한만으로는_켜기만_되고_목록은_403() throws Exception {
		Login activator = login(role("admin.access", "theme.activate"));
		assertThat(list(activator.http()).statusCode()).isEqualTo(403);
		noContent(activate(activator.http(), "dark"));
		assertThat(active()).isEqualTo("dark");
	}

	@Test
	void operator_와_admin_은_목록과_켜기가_된다() throws Exception {
		for (String role : List.of("operator", "admin")) {
			TestHttp http = login(role).http();
			assertThat(list(http).statusCode()).as(role).isEqualTo(200);
			noContent(activate(http, "dark"));
			noContent(activate(http, "default"));
		}
	}

	// ---- 목록 ----

	@Test
	void 목록은_내장_둘과_사용자_정의를_보인다_상태_열이_맞다() throws Exception {
		theme("zeta", OCEAN.replace("\"ocean\"", "\"zeta\"").replace("오션", "제타"));
		theme("ocean", OCEAN);
		theme("broken", OCEAN.replace("\"ocean\"", "\"broken\"").replace("#0b5cad", "#fff;}body{display:none}"));
		theme("future", OCEAN.replace("\"ocean\"", "\"future\"").replace("\"base\"", "\"requires\": \"99.0.0\", \"base\""));
		JsonNode body = listed(login("operator").http());
		assertThat(names(body)).containsExactly("items", "active_key", "effective_key", "dev_build");
		JsonNode items = body.get("items");
		List<String> keys = new ArrayList<>();
		items.forEach(i -> keys.add(i.get("key").asString()));
		// 내장 먼저, 사용자 정의는 키 순
		assertThat(keys).containsExactly("default", "dark", "broken", "future", "ocean", "zeta");
		assertThat(names(items.get(0))).containsExactly("key", "name", "author", "version", "builtin", "state");
		assertThat(items.get(0).get("builtin").asBoolean()).isTrue();
		assertThat(items.get(1).get("builtin").asBoolean()).isTrue();
		assertThat(items.get(0).get("state").asString()).isEqualTo("ok");
		assertThat(items.get(1).get("state").asString()).isEqualTo("ok");
		JsonNode ocean = items.get(4);
		assertThat(ocean.get("builtin").asBoolean()).isFalse();
		assertThat(ocean.get("name").asString()).isEqualTo("오션");
		assertThat(ocean.get("author").asString()).isEqualTo("예시 제작자");
		assertThat(ocean.get("version").asString()).isEqualTo("1.0.0");
		assertThat(ocean.get("state").asString()).isEqualTo("ok");
		// 깨진 선언의 이름·저자·버전은 믿지 않는다 — 이름은 키, 나머지는 null
		JsonNode broken = items.get(2);
		assertThat(broken.get("state").asString()).isEqualTo("invalid");
		assertThat(broken.get("name").asString()).isEqualTo("broken");
		assertThat(broken.get("author").isNull()).isTrue();
		assertThat(broken.get("version").isNull()).isTrue();
		assertThat(items.get(3).get("state").asString()).isEqualTo("requires");
		assertThat(items.get(5).get("state").asString()).isEqualTo("ok");
		assertThat(body.get("active_key").asString()).isEqualTo("default");
		assertThat(body.get("effective_key").asString()).isEqualTo("default");
		assertThat(body.get("dev_build").asBoolean()).isFalse();
	}

	static List<String> names(JsonNode n) {
		List<String> out = new ArrayList<>();
		n.propertyNames().forEach(out::add);
		return out;
	}

	@Test
	void 테마가_없으면_내장_둘만() throws Exception {
		JsonNode items = listed(login("operator").http()).get("items");
		assertThat(items).hasSize(2);
	}

	@Test
	void 활성이_깨졌으면_active_key_와_effective_key_가_다르다() throws Exception {
		theme("ocean", OCEAN.replace("#0b5cad", "red"));
		f.sql("INSERT INTO settings (key, value) VALUES ('theme.active', 'ocean')");
		JsonNode body = listed(login("operator").http());
		assertThat(body.get("active_key").asString()).isEqualTo("ocean");
		assertThat(body.get("effective_key").asString()).isEqualTo("default");
		// 행이 없는 활성 키도 같다
		f.sql("UPDATE settings SET value = 'ghost' WHERE key = 'theme.active'");
		body = listed(login("operator").http());
		assertThat(body.get("active_key").asString()).isEqualTo("ghost");
		assertThat(body.get("effective_key").asString()).isEqualTo("default");
	}

	@Test
	void 정상_활성이면_effective_key_가_같다() throws Exception {
		theme("ocean", OCEAN);
		f.sql("INSERT INTO settings (key, value) VALUES ('theme.active', 'ocean')");
		JsonNode body = listed(login("operator").http());
		assertThat(body.get("effective_key").asString()).isEqualTo("ocean");
	}

	// ---- 켜기 ----

	@Test
	void dark_로_바꾸면_204_이고_theme_active_가_바뀌고_기록이_한_줄() throws Exception {
		Login op = login("operator");
		noContent(activate(op.http(), "dark"));
		assertThat(active()).isEqualTo("dark");
		assertThat(logs(op.id())).containsExactly("theme.activate|theme|dark|");
		// 재시작 없이 같은 흐름에서 공개 응답이 바뀐다(FR-303)
		assertThat(siteThemeKey()).isEqualTo("dark");
		noContent(activate(op.http(), "default"));
		assertThat(siteThemeKey()).isEqualTo("default");
	}

	@Test
	void 사용자_정의_테마도_켠다_기록에_값이_없다() throws Exception {
		theme("ocean", OCEAN);
		Login op = login("operator");
		noContent(activate(op.http(), "ocean"));
		assertThat(active()).isEqualTo("ocean");
		assertThat(siteThemeKey()).isEqualTo("ocean");
		assertThat(logs(op.id())).containsExactly("theme.activate|theme|ocean|");
	}

	@Test
	void 같은_값으로_다시_켜면_204_이고_기록이_늘지_않는다() throws Exception {
		Login op = login("operator");
		noContent(activate(op.http(), "dark"));
		noContent(activate(op.http(), "dark"));
		assertThat(logs(op.id())).containsExactly("theme.activate|theme|dark|");
	}

	@Test
	void 없는_키는_404_깨진_테마는_422_errors_key_이고_설정과_기록이_그대로() throws Exception {
		theme("broken", OCEAN.replace("\"ocean\"", "\"broken\"").replace("#0b5cad", "red"));
		theme("future", OCEAN.replace("\"ocean\"", "\"future\"").replace("\"base\"", "\"requires\": \"99.0.0\", \"base\""));
		Login op = login("operator");
		noContent(activate(op.http(), "dark"));
		refused(activate(op.http(), "ghost"), 404, NOT_FOUND);
		fieldError(activate(op.http(), "broken"), "key", UNUSABLE);
		fieldError(activate(op.http(), "future"), "key", UNUSABLE);
		assertThat(active()).isEqualTo("dark");
		assertThat(logs(op.id())).containsExactly("theme.activate|theme|dark|");
	}

	@Test
	void 형식이_틀린_키는_DB_에_가지_않고_404() throws Exception {
		Login op = login("operator");
		long themes = queries("%themes%");
		long locks = queries("%pg_advisory_xact_lock%");
		for (String bad : new String[] { "", "Dark", "a_b", "1abc", "-a", "a".repeat(33), "dark ", "dark\n", null }) {
			refused(activate(op.http(), bad), 404, NOT_FOUND);
		}
		refused(op.http().post("/api/admin/themes/active", "{}"), 404, NOT_FOUND);
		assertThat(queries("%themes%") - themes).isZero();
		assertThat(queries("%pg_advisory_xact_lock%") - locks).isZero();
		assertThat(active()).isNull();
		assertThat(logs(op.id())).isEmpty();
	}

	@Test
	void 본문이_JSON_이_아니면_400_이고_기록이_없다() throws Exception {
		Login op = login("operator");
		assertThat(op.http().post("/api/admin/themes/active", "{").statusCode()).isEqualTo(400);
		assertThat(logs(op.id())).isEmpty();
	}

	@Test
	void 설정_API_로는_테마를_못_바꾼다() throws Exception {
		Login op = login("operator");
		noContent(activate(op.http(), "dark"));
		HttpResponse<String> r = op.http().post("/api/admin/settings", "{\"name\": \"설정 시험 이름\", \"theme\": \"default\", \"theme_active\": \"default\"}");
		noContent(r);
		assertThat(active()).isEqualTo("dark");
		assertThat(siteThemeKey()).isEqualTo("dark");
	}

	// ---- 쓰기 잠금(스펙 5.2) ----

	/** 잠금을 기다리는 연결이 n 개 이상이 될 때까지 100ms 마다 본다. 10초를 넘기면 실패 — 헛통과가 아니다. */
	static void awaitWaiters(int n) throws Exception {
		try (Connection o = f.db(); Statement s = o.createStatement()) {
			s.execute("SET statement_timeout = '5s'");
			long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
			while (true) {
				try (ResultSet r = s.executeQuery("SELECT count(DISTINCT pid) FROM pg_locks WHERE NOT granted")) {
					r.next();
					if (r.getLong(1) >= n) {
						return;
					}
				}
				if (System.nanoTime() > deadline) {
					throw new AssertionError("앱 연결 " + n + "개가 10초 안에 잠금을 기다리지 않았다");
				}
				Thread.sleep(100);
			}
		}
	}

	/**
	 * 시험 연결이 THEME_LOCK 을 잡은 동안 켜기 요청을 보내면 그 잠금에서 기다린다. 기다리는 사이 시험 연결이 그 테마 행을 지우고
	 * 커밋하면, 풀린 요청은 잠금 아래에서 새로 읽어 404 여야 한다 — 잠금이 없으면 요청이 행을 본 채 지나가 지워진 키가 활성이 된다.
	 */
	@Test
	@Timeout(90)
	void 켜기는_잠금_아래에서_읽어_지워진_키는_404_이고_활성이_바뀌지_않는다() throws Exception {
		theme("ocean", OCEAN);
		Login op = login("operator");
		CompletableFuture<HttpResponse<String>> sent;
		try (Connection c = f.db()) {
			c.setAutoCommit(false);
			try {
				try (Statement s = c.createStatement()) {
					s.execute("SET lock_timeout = '5s'");
				}
				try (PreparedStatement s = c.prepareStatement("SELECT pg_advisory_xact_lock(?)")) {
					s.setLong(1, Themes.THEME_LOCK);
					s.executeQuery().close();
				}
				sent = op.http().postAsync("/api/admin/themes/active", "{\"key\": \"ocean\"}", Duration.ofSeconds(30));
				awaitWaiters(1);
				assertThat(sent).as("잠금이 잡힌 동안 요청이 끝나지 않는다").isNotDone();
				try (Statement s = c.createStatement()) {
					s.execute("DELETE FROM themes WHERE key = 'ocean'");
				}
				c.commit();
			}
			finally {
				c.rollback();
			}
		}
		refused(sent.get(30, TimeUnit.SECONDS), 404, NOT_FOUND);
		assertThat(active()).isNull();
		assertThat(logs(op.id())).isEmpty();
	}
}
