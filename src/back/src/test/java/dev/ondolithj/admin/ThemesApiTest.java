package dev.ondolithj.admin;

import static dev.ondolithj.admin.PagesApiTest.fieldError;
import static dev.ondolithj.admin.PagesApiTest.refused;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.shared.ThemeSpec;
import dev.ondolithj.shared.Themes;
import java.io.InputStream;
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
import java.util.function.Supplier;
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

	// ---- 올리기·지우기·상세(1-D3, 스펙 5.2) ----

	static final String BUILTIN = "내장 테마는 덮어쓸 수 없습니다";

	static final String IN_USE_UPLOAD = "사용 중인 테마는 덮어쓸 수 없습니다";

	static final String IN_USE_DELETE = "사용 중인 테마는 지울 수 없습니다";

	static final String LIMIT = "테마는 20개까지 둘 수 있습니다";

	static final String URN = "urn:ondolithj:problem:reauth-required";

	static HttpResponse<String> upload(TestHttp http, String body) throws Exception {
		return http.post("/api/admin/themes", body);
	}

	static HttpResponse<String> delete(TestHttp http, String key) throws Exception {
		return http.post("/api/admin/themes/" + key + "/delete", "");
	}

	static HttpResponse<String> detail(TestHttp http, String key) throws Exception {
		return http.get("/api/admin/themes/" + key);
	}

	/** OCEAN 의 키만 바꾼 선언. */
	static String withKey(String key) {
		return OCEAN.replace("\"ocean\"", "\"" + key + "\"");
	}

	static void created(HttpResponse<String> r, String key) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
		assertThat(r.body()).isEqualTo("{\"key\":\"" + key + "\"}");
	}

	static long count() throws SQLException {
		return Long.parseLong(text("SELECT count(*) FROM themes"));
	}

	/** DB 에 둔 정의를 JSON 으로. */
	static JsonNode stored(String key) throws Exception {
		return json.readTree(text("SELECT definition::text FROM themes WHERE key = ?", key));
	}

	static void reauthRequired(HttpResponse<String> r) {
		assertThat(r.statusCode()).isEqualTo(403);
		assertThat(json.readTree(r.body()).get("type").asString()).isEqualTo(URN);
	}

	@Test
	void 올리기와_지우기와_상세는_권한_표를_따른다() throws Exception {
		TestHttp anon = f.http();
		assertThat(upload(anon, OCEAN).statusCode()).isEqualTo(401);
		assertThat(delete(anon, "ocean").statusCode()).isEqualTo(401);
		assertThat(detail(anon, "ocean").statusCode()).isEqualTo(401);
		Login admin = login("admin");
		assertThat(admin.http().postRaw("/api/admin/themes", OCEAN).statusCode()).as("CSRF 없음").isEqualTo(403);
		assertThat(admin.http().postRaw("/api/admin/themes/ocean/delete", "").statusCode()).as("CSRF 없음").isEqualTo(403);
		theme("ocean", OCEAN);
		// theme.upload 는 어떤 내장 역할에도 없다 — editor·operator 도 403
		for (Login who : List.of(login("editor"), login("operator"), login(role("admin.access", "theme.view", "theme.activate")))) {
			assertThat(upload(who.http(), withKey("other")).statusCode()).isEqualTo(403);
			assertThat(delete(who.http(), "ocean").statusCode()).isEqualTo(403);
			assertThat(logs(who.id())).isEmpty();
		}
		assertThat(count()).isEqualTo(1);
		// 상세는 theme.view
		assertThat(detail(login("operator").http(), "ocean").statusCode()).isEqualTo(200);
		assertThat(detail(login("editor").http(), "ocean").statusCode()).isEqualTo(403);
		assertThat(detail(login(role("admin.access", "theme.activate")).http(), "ocean").statusCode()).isEqualTo(403);
		// theme.upload 만 가진 역할(superuser 가 아니다)은 올리기·지우기가 되고 상세·목록은 403
		Login uploader = login(role("admin.access", "theme.upload"));
		created(upload(uploader.http(), withKey("other")), "other");
		noContent(delete(uploader.http(), "other"));
		assertThat(detail(uploader.http(), "ocean").statusCode()).isEqualTo(403);
		assertThat(logs(uploader.id())).containsExactly("theme.upload|theme|other|", "theme.delete|theme|other|");
	}

	@Test
	void 올리기는_재인증_창이_닫히면_재인증_전용_403_이고_지우기는_창과_무관하다() throws Exception {
		Login admin = login("admin");
		f.reauthAt(admin.http(), null);
		reauthRequired(upload(admin.http(), OCEAN));
		assertThat(count()).isZero();
		assertThat(logs(admin.id())).isEmpty();
		// 재인증하면 201
		assertThat(admin.http().post("/api/admin/reauth", "{\"password\": \"" + AuthFixture.PASSWORD + "\"}").statusCode())
			.isEqualTo(204);
		created(upload(admin.http(), OCEAN), "ocean");
		// 다시 닫아도 지우기는 된다(다시 올릴 수 있다)
		f.reauthAt(admin.http(), null);
		noContent(delete(admin.http(), "ocean"));
		assertThat(logs(admin.id())).containsExactly("theme.upload|theme|ocean|", "theme.delete|theme|ocean|");
	}

	@Test
	void 업로드_정상은_정규화된_정의로_저장되고_기록이_한_줄이고_공개_응답에_그대로_나온다() throws Exception {
		Login admin = login("admin");
		String upper = OCEAN.replace("#0b5cad", "#0B5CAD").replace("#fbfdff", "#FBFDFF");
		created(upload(admin.http(), upper), "ocean");
		// 서버가 정규화한 값이 저장된다 — 대문자가 아니라 소문자, 안 쓴 선택 칸은 기본값으로
		String expected = ThemeSpec.toJson(((ThemeSpec.Ok) ThemeSpec.parse(json.readTree(OCEAN), true)).declaration());
		assertThat(stored("ocean")).isEqualTo(json.readTree(expected));
		assertThat(text("SELECT definition::text FROM themes WHERE key = 'ocean'")).doesNotContain("#0B5CAD").doesNotContain("#FBFDFF");
		assertThat(logs(admin.id())).containsExactly("theme.upload|theme|ocean|");
		// 올린 즉시 켜지 않는다
		assertThat(active()).isNull();
		// 켜면 그 행이 /api/site 에서 그대로 나온다
		noContent(activate(admin.http(), "ocean"));
		JsonNode theme = json.readTree(f.http().get("/api/site").body()).get("theme");
		assertThat(theme.at("/key").asString()).isEqualTo("ocean");
		assertThat(theme.at("/colors/primary").asString()).isEqualTo("#0b5cad");
		assertThat(theme.at("/colors/background").asString()).isEqualTo("#fbfdff");
		assertThat(theme.at("/colors/muted-foreground").asString()).isEqualTo("#3a4d63");
		assertThat(theme.at("/font").asString()).isEqualTo("sans");
	}

	static JsonNode vectors() {
		try (InputStream in = ThemesApiTest.class.getResourceAsStream("/theme/themes.json")) {
			return json.readTree(in);
		}
		catch (java.io.IOException e) {
			throw new IllegalStateException(e);
		}
	}

	@Test
	void 거부_선언은_모두_422_경로별_이고_행과_기록이_그대로() throws Exception {
		Login admin = login("admin");
		int rejected = 0;
		for (JsonNode d : vectors().get("declarations")) {
			if (d.get("ok").asBoolean()) {
				continue;
			}
			String id = d.get("id").asString();
			HttpResponse<String> r = upload(admin.http(), d.get("json").toString());
			assertThat(r.statusCode()).as("%s %s", id, r.body()).isEqualTo(422);
			JsonNode errors = json.readTree(r.body()).get("errors");
			List<String> paths = new ArrayList<>(names(errors));
			java.util.Collections.sort(paths);
			List<String> expected = new ArrayList<>();
			d.get("errors").forEach(e -> expected.add(e.asString()));
			java.util.Collections.sort(expected);
			assertThat(paths).as(id).isEqualTo(expected);
			// 요청 값을 되비추지 않는다(벡터의 evil 은 입력에만 있다)
			assertThat(r.body()).as(id).doesNotContain("evil");
			rejected++;
		}
		assertThat(rejected).isGreaterThanOrEqualTo(80);
		assertThat(count()).isZero();
		assertThat(logs(admin.id())).isEmpty();
	}

	@Test
	void 업로드_본문의_모르는_칸은_거부되고_이름_값을_되비추지_않는다() throws Exception {
		Login admin = login("admin");
		String extra = OCEAN.replace("\"format\": 1,", "\"format\": 1, \"evil-field-xyz\": \"evil-value-xyz\", \"id\": \"x\",");
		HttpResponse<String> r = upload(admin.http(), extra);
		assertThat(r.statusCode()).isEqualTo(422);
		assertThat(names(json.readTree(r.body()).get("errors"))).containsExactly("unknown");
		assertThat(r.body()).doesNotContain("evil");
		assertThat(count()).isZero();
	}

	@Test
	void 같은_키가_활성이면_409_비활성이면_덮어쓴다() throws Exception {
		Login admin = login("admin");
		theme("ocean", OCEAN);
		noContent(activate(admin.http(), "ocean"));
		JsonNode before = stored("ocean");
		refused(upload(admin.http(), OCEAN.replace("오션", "새 이름")), 409, IN_USE_UPLOAD);
		assertThat(stored("ocean")).isEqualTo(before);
		assertThat(logs(admin.id())).containsExactly("theme.activate|theme|ocean|");
		// 다른 테마를 켜면 덮어쓴다
		noContent(activate(admin.http(), "dark"));
		created(upload(admin.http(), OCEAN.replace("오션", "새 이름")), "ocean");
		assertThat(stored("ocean").get("name").asString()).isEqualTo("새 이름");
		assertThat(count()).isEqualTo(1);
		assertThat(logs(admin.id())).containsExactly("theme.activate|theme|ocean|", "theme.activate|theme|dark|",
				"theme.upload|theme|ocean|");
	}

	@Test
	void 내장_키는_409_이고_표에_행이_생기지_않는다() throws Exception {
		Login admin = login("admin");
		for (String key : List.of("default", "dark")) {
			refused(upload(admin.http(), withKey(key)), 409, BUILTIN);
		}
		assertThat(count()).isZero();
		assertThat(logs(admin.id())).isEmpty();
	}

	@Test
	void 새_키_21번째는_422_errors_key_이고_20개에서도_같은_키_덮어쓰기는_허용() throws Exception {
		Login admin = login("admin");
		f.sql("INSERT INTO themes (key, definition) SELECT 't' || g, '{\"format\": 1}'::jsonb FROM generate_series(1, 19) g");
		// 19개 → 20번째는 된다
		created(upload(admin.http(), withKey("t20")), "t20");
		assertThat(count()).isEqualTo(20);
		fieldError(upload(admin.http(), withKey("t21")), "key", LIMIT);
		assertThat(count()).isEqualTo(20);
		assertThat(text("SELECT count(*) FROM themes WHERE key = 't21'")).isEqualTo("0");
		// 이미 있는 키는 20개에서도 덮어쓴다
		created(upload(admin.http(), withKey("t1")), "t1");
		assertThat(stored("t1").get("name").asString()).isEqualTo("오션");
		assertThat(count()).isEqualTo(20);
		assertThat(logs(admin.id())).containsExactly("theme.upload|theme|t20|", "theme.upload|theme|t1|");
	}

	@Test
	void 본문이_1MiB_를_넘으면_413_이고_행이_없다() throws Exception {
		Login admin = login("admin");
		byte[] big = ("{\"format\": 1, \"pad\": \"" + "a".repeat(1_048_576) + "\"}").getBytes(java.nio.charset.StandardCharsets.UTF_8);
		HttpResponse<String> r = admin.http().send("POST", "/api/admin/themes", "application/json", big, false, true);
		assertThat(r.statusCode()).isEqualTo(413);
		assertThat(r.body()).doesNotContain("aaaa");
		assertThat(count()).isZero();
	}

	@Test
	void 본문이_JSON_이_아니면_400_이고_기록이_없다_올리기() throws Exception {
		Login admin = login("admin");
		assertThat(upload(admin.http(), "{").statusCode()).isEqualTo(400);
		assertThat(logs(admin.id())).isEmpty();
	}

	// ---- 지우기 ----

	@Test
	void 지우기는_활성_409_내장과_없는_키와_틀린_형식은_404_정상은_204_와_기록() throws Exception {
		Login admin = login("admin");
		theme("ocean", OCEAN);
		theme("night", withKey("night"));
		noContent(activate(admin.http(), "ocean"));
		refused(delete(admin.http(), "ocean"), 409, IN_USE_DELETE);
		for (String key : List.of("default", "dark", "ghost", "Ocean", "a_b", "a".repeat(33), "1abc")) {
			refused(delete(admin.http(), key), 404, NOT_FOUND);
		}
		assertThat(count()).isEqualTo(2);
		noContent(delete(admin.http(), "night"));
		assertThat(count()).isEqualTo(1);
		assertThat(text("SELECT key FROM themes")).isEqualTo("ocean");
		assertThat(logs(admin.id())).containsExactly("theme.activate|theme|ocean|", "theme.delete|theme|night|");
		// 활성 키만 있고 행이 없는 설치: 지울 것이 없어 404(409 가 아니다)
		f.sql("UPDATE settings SET value = 'ghost' WHERE key = 'theme.active'");
		refused(delete(admin.http(), "ghost"), 404, NOT_FOUND);
		// 활성이 아니게 되면 지워진다
		f.sql("UPDATE settings SET value = 'default' WHERE key = 'theme.active'");
		noContent(delete(admin.http(), "ocean"));
		assertThat(count()).isZero();
	}

	@Test
	void 형식이_틀린_키의_지우기는_DB_에_가지_않는다() throws Exception {
		Login admin = login("admin");
		long locks = queries("%pg_advisory_xact_lock%");
		refused(delete(admin.http(), "Ghost"), 404, NOT_FOUND);
		refused(delete(admin.http(), "dark"), 404, NOT_FOUND);
		assertThat(queries("%pg_advisory_xact_lock%") - locks).isZero();
	}

	// ---- 상세 ----

	@Test
	void 상세는_해결된_테마와_상태를_준다_깨진_것은_theme_null_없는_키는_404() throws Exception {
		TestHttp http = login("operator").http();
		theme("ocean", OCEAN);
		theme("broken", withKey("broken").replace("#0b5cad", "red"));
		theme("future", withKey("future").replace("\"base\"", "\"requires\": \"99.0.0\", \"base\""));
		JsonNode ocean = json.readTree(detail(http, "ocean").body());
		assertThat(names(ocean)).containsExactly("key", "name", "state", "theme");
		assertThat(ocean.get("name").asString()).isEqualTo("오션");
		assertThat(ocean.get("state").asString()).isEqualTo("ok");
		assertThat(names(ocean.get("theme"))).containsExactly("key", "base", "colors", "font", "density", "radius", "layout");
		assertThat(ocean.at("/theme/key").asString()).isEqualTo("ocean");
		assertThat(ocean.at("/theme/colors/primary").asString()).isEqualTo("#0b5cad");
		assertThat(ocean.at("/theme/layout/header").asString()).isEqualTo("bar");
		// 내장도 같은 모양
		JsonNode dark = json.readTree(detail(http, "dark").body());
		assertThat(dark.get("state").asString()).isEqualTo("ok");
		assertThat(dark.at("/theme/base").asString()).isEqualTo("dark");
		assertThat(json.readTree(detail(http, "default").body()).at("/theme/base").asString()).isEqualTo("light");
		// 깨진 선언은 422 가 아니라 200 + state, 값은 null
		HttpResponse<String> broken = detail(http, "broken");
		assertThat(broken.statusCode()).isEqualTo(200);
		JsonNode b = json.readTree(broken.body());
		assertThat(b.get("state").asString()).isEqualTo("invalid");
		assertThat(b.get("name").asString()).isEqualTo("broken");
		assertThat(b.get("theme").isNull()).isTrue();
		// 코어보다 높은 요구는 state 로 알리고 값은 준다(미리보기)
		JsonNode future = json.readTree(detail(http, "future").body());
		assertThat(future.get("state").asString()).isEqualTo("requires");
		assertThat(future.at("/theme/key").asString()).isEqualTo("future");
		for (String key : List.of("ghost", "Ocean", "a_b", "a".repeat(33), "-a")) {
			refused(detail(http, key), 404, NOT_FOUND);
		}
	}

	// ---- 쓰기 경쟁(스펙 5.2) ----

	/** 앱이 보낸 요청 하나가 응답을 낼 때까지의 결과. second 가 풀기 전에 끝났으면 잠금 없이 지나간 것이다. */
	record Raced(HttpResponse<String> first, HttpResponse<String> second, boolean secondEarly) {
	}

	/**
	 * 시험 연결이 table 을 EXCLUSIVE 로 잡는다 — SELECT 는 막지 않고 쓰기는 막는다. first 를 보내 그 표의 쓰기에서 막히게 하고
	 * (THEME_LOCK 을 잡은 채), second 를 보낸다. 잠금이 있으면 second 는 THEME_LOCK 에서 기다리고(기다림 둘), 없으면 second 가
	 * 끝나거나 다른 표에서 막힌다. 둘 중 하나가 되면 푼다. 그러면 first 가 먼저 쓰고 second 가 새 상태를 읽는다.
	 */
	static Raced race(String table, Supplier<CompletableFuture<HttpResponse<String>>> first,
			Supplier<CompletableFuture<HttpResponse<String>>> second) throws Exception {
		CompletableFuture<HttpResponse<String>> a;
		CompletableFuture<HttpResponse<String>> b;
		boolean early;
		try (Connection c = f.db()) {
			c.setAutoCommit(false);
			try {
				try (Statement s = c.createStatement()) {
					s.execute("SET lock_timeout = '5s'");
					s.execute("LOCK TABLE " + table + " IN EXCLUSIVE MODE");
				}
				a = first.get();
				awaitWaiters(1);
				b = second.get();
				long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
				while (!b.isDone() && waiting() < 2 && System.nanoTime() < deadline) {
					Thread.sleep(100);
				}
				early = b.isDone();
			}
			finally {
				c.rollback();
			}
		}
		return new Raced(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS), early);
	}

	static long waiting() throws Exception {
		try (Connection o = f.db(); Statement s = o.createStatement();
				ResultSet r = s.executeQuery("SELECT count(DISTINCT pid) FROM pg_locks WHERE NOT granted")) {
			r.next();
			return r.getLong(1);
		}
	}

	static Supplier<CompletableFuture<HttpResponse<String>>> sending(TestHttp http, String path, String body) {
		return () -> MenusApiTest.async(http, path, body);
	}

	static final String ACTIVATE_OCEAN = "{\"key\": \"ocean\"}";

	/**
	 * 활성 교체가 먼저 서면(settings 쓰기에서 막혀) 삭제는 잠금 아래에서 활성임을 보고 409 다. 잠금이 없으면 삭제가 활성임을 보지
	 * 못하고 지나가 활성 키의 행이 사라진다.
	 */
	@Test
	@Timeout(120)
	void 동시에_활성_교체와_삭제를_보내면_없는_키가_활성이_되지_않는다_활성_교체가_먼저() throws Exception {
		Login admin = login("admin");
		theme("ocean", OCEAN);
		Raced r = race("settings", sending(admin.http(), "/api/admin/themes/active", ACTIVATE_OCEAN),
				sending(admin.http(), "/api/admin/themes/ocean/delete", ""));
		assertThat(r.first().statusCode()).as(r.first().body()).isEqualTo(204);
		refused(r.second(), 409, IN_USE_DELETE);
		assertThat(active()).isEqualTo("ocean");
		assertThat(count()).isEqualTo(1);
		assertThat(r.secondEarly()).as("삭제가 잠금 없이 지나갔다").isFalse();
	}

	/**
	 * 삭제가 먼저 서면(themes 쓰기에서 막혀) 활성 교체는 잠금 아래에서 행이 없음을 보고 404 다. 잠금이 없으면 활성 교체가 행을 본 채
	 * 지나가 없는 키가 활성이 된다.
	 */
	@Test
	@Timeout(120)
	void 동시에_활성_교체와_삭제를_보내면_없는_키가_활성이_되지_않는다_삭제가_먼저() throws Exception {
		Login admin = login("admin");
		theme("ocean", OCEAN);
		Raced r = race("themes", sending(admin.http(), "/api/admin/themes/ocean/delete", ""),
				sending(admin.http(), "/api/admin/themes/active", ACTIVATE_OCEAN));
		assertThat(r.first().statusCode()).as(r.first().body()).isEqualTo(204);
		refused(r.second(), 404, NOT_FOUND);
		assertThat(active()).isNull();
		assertThat(count()).isZero();
		assertThat(r.secondEarly()).as("활성 교체가 잠금 없이 지나갔다").isFalse();
	}

	/**
	 * 업로드가 먼저 서면(themes 쓰기에서 막혀) 활성 교체는 잠금 아래에서 새 정의를 읽는다 — 옛 정의는 코어보다 높은 요구라 켤 수
	 * 없었으니 204 면 새 정의를 본 것이다.
	 */
	@Test
	@Timeout(120)
	void 동시에_활성_교체와_같은_키_업로드를_보내면_활성_테마가_덮어써지지_않는다_업로드가_먼저() throws Exception {
		Login admin = login("admin");
		theme("ocean", OCEAN.replace("\"base\"", "\"requires\": \"99.0.0\", \"base\""));
		Raced r = race("themes", sending(admin.http(), "/api/admin/themes", OCEAN.replace("오션", "새 이름")),
				sending(admin.http(), "/api/admin/themes/active", ACTIVATE_OCEAN));
		created(r.first(), "ocean");
		assertThat(r.second().statusCode()).as(r.second().body()).isEqualTo(204);
		assertThat(active()).isEqualTo("ocean");
		assertThat(stored("ocean").get("name").asString()).isEqualTo("새 이름");
		assertThat(stored("ocean").has("requires")).isFalse();
		assertThat(r.secondEarly()).as("활성 교체가 잠금 없이 지나갔다").isFalse();
	}

	/**
	 * 활성 교체가 먼저 서면(settings 쓰기에서 막혀) 업로드는 잠금 아래에서 활성임을 보고 409 다. 잠금이 없으면 업로드가 활성임을
	 * 보지 못하고 활성 테마를 덮어쓴다.
	 */
	@Test
	@Timeout(120)
	void 동시에_활성_교체와_같은_키_업로드를_보내면_활성_테마가_덮어써지지_않는다_활성_교체가_먼저() throws Exception {
		Login admin = login("admin");
		theme("ocean", OCEAN);
		Raced r = race("settings", sending(admin.http(), "/api/admin/themes/active", ACTIVATE_OCEAN),
				sending(admin.http(), "/api/admin/themes", OCEAN.replace("오션", "새 이름")));
		assertThat(r.first().statusCode()).as(r.first().body()).isEqualTo(204);
		refused(r.second(), 409, IN_USE_UPLOAD);
		assertThat(active()).isEqualTo("ocean");
		assertThat(stored("ocean").get("name").asString()).isEqualTo("오션");
		assertThat(r.secondEarly()).as("업로드가 잠금 없이 지나갔다").isFalse();
	}
}
