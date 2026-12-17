package dev.ondolithj.admin;

import static dev.ondolithj.admin.PagesApiTest.fieldError;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.ops.FakeS3;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-212 테마 화면 값 읽기·저장과 화면 범위 권한(6-J1, U12 (가)+(다) 설정형만). 시험마다 테마·값·활성 키를 비운다.
 * operation_logs 는 비울 수 없으니 시험마다 새 계정으로 센다.
 */
class ThemeScreensApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static final String COLORS = """
			"colors": {"background": "#fbfdff", "foreground": "#0b1b2b", "muted": "#e6eef7", "muted-foreground": "#3a4d63",
			           "primary": "#0b5cad", "primary-foreground": "#ffffff", "border": "#b8c7d9"}""";

	/** 화면 둘(hero: 칸 종류 넷, links: 링크 하나). */
	static final String OCEAN = """
			{"format": 1, "key": "ocean", "name": "오션", "base": "light", %s,
			 "screens": [
			   {"key": "hero", "title": "메인 배너", "fields": [
			     {"key": "headline", "label": "큰 제목", "type": "text"},
			     {"key": "intro", "label": "소개", "type": "textarea"},
			     {"key": "more", "label": "더 보기", "type": "url"},
			     {"key": "photo", "label": "배경 사진", "type": "image"}]},
			   {"key": "links", "title": "링크", "fields": [{"key": "home", "label": "누리집", "type": "url"}]}]}"""
		.formatted(COLORS);

	static AuthFixture f;

	static FakeS3 s3;

	/** 껍데기를 켠다 — 값이 껍데기 HTML 에 실리지 않는 것을 503 이 아닌 실제 껍데기로 본다 */
	@BeforeAll
	static void start() throws Exception {
		s3 = new FakeS3();
		f = new AuthFixture().start(false, "--ondolithj.shell-url=" + s3.base());
	}

	@AfterAll
	static void stop() {
		f.close();
		s3.close();
	}

	@BeforeEach
	void clear() throws SQLException {
		f.sql("DELETE FROM themes");
		f.sql("DELETE FROM theme_screen_values");
		f.sql("DELETE FROM settings WHERE key = 'theme.active'");
	}

	record Login(UUID id, TestHttp http) {
	}

	static Login login(String... roles) throws Exception {
		String email = "screens" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = f.user(email, roles);
		return new Login(id, f.loginAs(email));
	}

	/** 시험 역할에 admin.access 와 theme.edit_content(화면 범위 (theme, screen), 둘 다 null 이면 전역)를 준다. 역할 키를 돌려준다. */
	static String scopedRole(String theme, String screen) throws SQLException {
		String key = "probe_ts" + SEQ.incrementAndGet();
		f.sql("INSERT INTO roles (key, name) VALUES (?, '시험')", key);
		f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
				+ "WHERE r.key = ? AND p.key = 'admin.access'", key);
		f.sql("INSERT INTO role_permissions (role_id, permission_id, theme_key, theme_screen) SELECT r.id, p.id, ?, ? FROM roles r, permissions p "
				+ "WHERE r.key = ? AND p.key = 'theme.edit_content'", theme, screen, key);
		return key;
	}

	static void theme(String key, String definition) throws SQLException {
		f.sql("INSERT INTO themes (key, definition) VALUES (?, ?::jsonb)", key, definition);
	}

	static void activeTheme(String key) throws SQLException {
		f.sql("INSERT INTO settings (key, value) VALUES ('theme.active', ?) ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value",
				key);
	}

	/** 저장한 선언(ThemeSpec 을 지나 정규화한 꼴)을 둔다 — 올리기 API 를 거친다. */
	static void uploaded(String definition) throws Exception {
		HttpResponse<String> r = login("admin").http().post("/api/admin/themes", definition);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
	}

	static UUID media() throws SQLException {
		UUID id = UUID.randomUUID();
		f.sql("INSERT INTO media (id, stored_path, mime_type, width, height, byte_size) VALUES (?, ?, 'image/png', 1, 1, 1)", id,
				"media/2026/12/" + id);
		return id;
	}

	static HttpResponse<String> get(TestHttp http, String screen) throws Exception {
		return http.get("/api/admin/theme-screens/" + screen);
	}

	/** 새로 연 폼의 저장 — 폼이 연 테마는 지금 켜진 테마다. 낡은 폼은 아래 것으로 테마 키를 정해 보낸다. */
	static HttpResponse<String> save(TestHttp http, String screen, Map<String, ?> values) throws Exception {
		return save(http, screen, text("SELECT coalesce((SELECT value FROM settings WHERE key = 'theme.active'), 'default')"), values);
	}

	/** theme 은 폼이 연 때의 테마 키(6-J3). null 이면 칸을 null 로 보낸다. */
	static HttpResponse<String> save(TestHttp http, String screen, String theme, Map<String, ?> values) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("theme_key", theme);
		body.put("values", values);
		return http.post("/api/admin/theme-screens/" + screen, json.writeValueAsString(body));
	}

	static JsonNode ok(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return json.readTree(r.body());
	}

	static void noContent(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
	}

	static Map<String, String> values(HttpResponse<String> r) {
		Map<String, String> out = new LinkedHashMap<>();
		ok(r).get("values").properties().forEach(e -> out.put(e.getKey(), e.getValue().asString()));
		return out;
	}

	static String stored(String theme, String screen) throws SQLException {
		return text("SELECT data::text FROM theme_screen_values WHERE theme_key = ? AND screen_key = ?", theme, screen);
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

	/** 그 계정의 작업 로그(로그인 빼고) `action|target_type|target_id|summary`, 남긴 순서. */
	static List<String> logs(UUID actor) throws SQLException {
		List<String> out = new ArrayList<>();
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT action || '|' || target_type || '|' || coalesce(target_id, '') || '|' || summary "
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

	// ---- 읽기·저장 ----

	@Test
	void 활성_테마가_선언한_화면을_읽고_값을_저장한다() throws Exception {
		uploaded(OCEAN);
		activeTheme("ocean");
		Login op = login("operator");
		JsonNode view = ok(get(op.http(), "hero"));
		assertThat(view.get("theme_key").asString()).isEqualTo("ocean");
		assertThat(view.get("key").asString()).isEqualTo("hero");
		assertThat(view.get("title").asString()).isEqualTo("메인 배너");
		assertThat(view.get("fields").toString()).isEqualTo("[{\"key\":\"headline\",\"label\":\"큰 제목\",\"type\":\"text\"},"
				+ "{\"key\":\"intro\",\"label\":\"소개\",\"type\":\"textarea\"},{\"key\":\"more\",\"label\":\"더 보기\",\"type\":\"url\"},"
				+ "{\"key\":\"photo\",\"label\":\"배경 사진\",\"type\":\"image\"}]");
		assertThat(view.get("values").isEmpty()).isTrue();

		UUID photo = media();
		noContent(save(op.http(), "hero", Map.of("headline", "  환영합니다 ", "intro", "첫 줄\n둘째 줄", "more", "https://example.test/about",
				"photo", photo.toString().toUpperCase())));
		assertThat(values(get(op.http(), "hero"))).containsExactly(Map.entry("headline", "환영합니다"), Map.entry("intro", "첫 줄\n둘째 줄"),
				Map.entry("more", "https://example.test/about"), Map.entry("photo", photo.toString()));
		// 작업 로그에는 화면 키와 칸 이름만 — 값은 남기지 않는다
		assertThat(logs(op.id())).containsExactly("theme.edit_content|theme_screen|hero|ocean: headline,intro,more,photo");
		assertThat(String.join("", logs(op.id()))).doesNotContain("환영").doesNotContain("example.test").doesNotContain(photo.toString());
	}

	@Test
	void 보낸_칸만_바꾸고_빈_글자는_그_칸을_지운다() throws Exception {
		uploaded(OCEAN);
		activeTheme("ocean");
		Login op = login("operator");
		noContent(save(op.http(), "hero", Map.of("headline", "가", "intro", "나")));
		noContent(save(op.http(), "hero", Map.of("more", "/about")));
		assertThat(values(get(op.http(), "hero"))).containsOnly(Map.entry("headline", "가"), Map.entry("intro", "나"),
				Map.entry("more", "/about"));
		noContent(save(op.http(), "hero", Map.of("headline", "", "intro", " ​ ")));
		assertThat(values(get(op.http(), "hero"))).containsOnly(Map.entry("more", "/about"));
		assertThat(json.readTree(stored("ocean", "hero")).propertyNames()).containsExactly("more");
	}

	@Test
	void 칸_키가_null_이라는_낱말이어도_빈_글자로_지운다() throws Exception {
		// 칸 키 규칙은 null 같은 낱말도 받는다 — 지울 칸 목록에서 SQL NULL 이 되면 지워지지 않고 204 만 온다(검토 I-2)
		uploaded(OCEAN.replace("{\"key\": \"headline\"", "{\"key\": \"null\""));
		activeTheme("ocean");
		Login op = login("operator");
		noContent(save(op.http(), "hero", Map.of("null", "가", "intro", "나")));
		noContent(save(op.http(), "hero", Map.of("null", "")));
		assertThat(values(get(op.http(), "hero"))).containsOnly(Map.entry("intro", "나"));
		assertThat(json.readTree(stored("ocean", "hero")).propertyNames()).containsExactly("intro");
	}

	@Test
	void 칸_값이_틀리면_422_이고_저장도_기록도_없다() throws Exception {
		uploaded(OCEAN);
		activeTheme("ocean");
		Login op = login("operator");
		noContent(save(op.http(), "hero", Map.of("headline", "그대로")));
		List<String> before = logs(op.id());
		String saved = stored("ocean", "hero");
		UUID missing = UUID.randomUUID();
		Map<String, Object> bad = new LinkedHashMap<>();
		bad.put("headline", "줄\n바꿈");
		bad.put("intro", "가".repeat(5001));
		bad.put("more", "javascript:alert(1)");
		bad.put("photo", missing.toString());
		HttpResponse<String> r = save(op.http(), "hero", bad);
		for (String k : List.of("headline", "intro", "more", "photo")) {
			fieldError(r, "values." + k);
		}
		// 종류가 글자가 아님·제어 문자·긴 글
		fieldError(save(op.http(), "hero", Map.of("headline", 1)), "values.headline");
		fieldError(save(op.http(), "hero", Map.of("headline", List.of("a"))), "values.headline");
		fieldError(save(op.http(), "hero", Map.of("headline", "a\u0000b")), "values.headline");
		fieldError(save(op.http(), "hero", Map.of("headline", "\u001b[31m빨강")), "values.headline");
		fieldError(save(op.http(), "hero", Map.of("headline", "가".repeat(501))), "values.headline");
		fieldError(save(op.http(), "hero", Map.of("photo", "../media/x")), "values.photo");
		// 방향 덮어쓰기·격리 문자(6-J2, J1 검토 M-3)
		fieldError(save(op.http(), "hero", Map.of("headline", "배너\u202egpj.exe")), "values.headline");
		fieldError(save(op.http(), "hero", Map.of("intro", "첫 줄\n\u2066둘째\u2069")), "values.intro");
		// 선언에 없는 칸은 이름을 되비추지 않고 values 하나다
		HttpResponse<String> unknown = save(op.http(), "hero", Map.of("evil_key", "x", "headline", "새 값"));
		fieldError(unknown, "values");
		assertThat(unknown.body()).doesNotContain("evil");
		HttpResponse<String> notObject = op.http().post("/api/admin/theme-screens/hero", "{\"theme_key\": \"ocean\", \"values\": [\"evil\"]}");
		fieldError(notObject, "values");
		fieldError(op.http().post("/api/admin/theme-screens/hero", "{\"theme_key\": \"ocean\"}"), "values");
		assertThat(stored("ocean", "hero")).isEqualTo(saved);
		assertThat(logs(op.id())).isEqualTo(before);
	}

	@Test
	void 테마를_바꿨다_되돌려도_값이_남고_테마마다_따로다() throws Exception {
		uploaded(OCEAN);
		uploaded(OCEAN.replace("\"ocean\"", "\"dusk\"").replace("오션", "황혼"));
		activeTheme("ocean");
		Login op = login("operator");
		noContent(save(op.http(), "hero", Map.of("headline", "오션의 값")));
		noContent(ThemesApiTest.activate(op.http(), "dusk"));
		assertThat(ok(get(op.http(), "hero")).get("theme_key").asString()).isEqualTo("dusk");
		assertThat(values(get(op.http(), "hero"))).isEmpty();
		noContent(save(op.http(), "hero", Map.of("headline", "황혼의 값")));
		noContent(ThemesApiTest.activate(op.http(), "dark"));
		assertThat(get(op.http(), "hero").statusCode()).isEqualTo(404);
		noContent(ThemesApiTest.activate(op.http(), "ocean"));
		assertThat(values(get(op.http(), "hero"))).containsExactly(Map.entry("headline", "오션의 값"));
	}

	@Test
	void 테마를_지워도_값은_남고_같은_키로_다시_올리면_돌아온다() throws Exception {
		uploaded(OCEAN);
		activeTheme("ocean");
		Login op = login("operator");
		noContent(save(op.http(), "hero", Map.of("headline", "남는 값")));
		Login admin = login("admin");
		noContent(ThemesApiTest.activate(admin.http(), "default"));
		noContent(ThemesApiTest.delete(admin.http(), "ocean"));
		assertThat(stored("ocean", "hero")).isEqualTo("{\"headline\": \"남는 값\"}");
		uploaded(OCEAN);
		noContent(ThemesApiTest.activate(admin.http(), "ocean"));
		assertThat(values(get(op.http(), "hero"))).containsExactly(Map.entry("headline", "남는 값"));
	}

	@Test
	void 선언이_바뀌면_맞지_않는_옛_값과_선언_밖_칸은_읽기에서_빠지고_저장값에는_남는다() throws Exception {
		uploaded(OCEAN);
		activeTheme("ocean");
		Login op = login("operator");
		noContent(save(op.http(), "hero", Map.of("headline", "javascript:alert(1)", "intro", "소개")));
		// 같은 키를 다시 올린다: headline 이 링크로 바뀌고 intro 가 빠진다(활성은 덮어쓸 수 없어 잠시 다른 테마를 켠다)
		Login admin = login("admin");
		noContent(ThemesApiTest.activate(admin.http(), "default"));
		uploaded(OCEAN.replace("\"headline\", \"label\": \"큰 제목\", \"type\": \"text\"", "\"headline\", \"label\": \"큰 제목\", \"type\": \"url\"")
			.replace("{\"key\": \"intro\", \"label\": \"소개\", \"type\": \"textarea\"},", ""));
		noContent(ThemesApiTest.activate(admin.http(), "ocean"));
		assertThat(values(get(op.http(), "hero"))).isEmpty();
		noContent(save(op.http(), "hero", Map.of("more", "/a")));
		assertThat(json.readTree(stored("ocean", "hero")).propertyNames()).containsExactlyInAnyOrder("headline", "intro", "more");
	}

	// ---- 권한과 없는 화면 ----

	@Test
	void 로그인_관리자_진입_theme_edit_content_순서로_막는다() throws Exception {
		uploaded(OCEAN);
		activeTheme("ocean");
		TestHttp anon = f.http();
		assertThat(get(anon, "hero").statusCode()).isEqualTo(401);
		assertThat(save(anon, "hero", Map.of("headline", "x")).statusCode()).isEqualTo(401);
		Login member = login();
		assertThat(get(member.http(), "hero").statusCode()).isEqualTo(403);
		// editor 는 관리자 진입은 있지만 theme.edit_content 가 없다
		Login editor = login("editor");
		assertThat(get(editor.http(), "hero").statusCode()).isEqualTo(403);
		assertThat(save(editor.http(), "hero", Map.of("headline", "x")).statusCode()).isEqualTo(403);
		ok(get(login("admin").http(), "hero"));
		ok(get(login("operator").http(), "hero"));
		// CSRF 토큰 없는 저장은 403
		assertThat(login("operator").http().postRaw("/api/admin/theme-screens/hero", "{\"values\": {\"headline\": \"x\"}}").statusCode())
			.isEqualTo(403);
		assertThat(stored("ocean", "hero")).isNull();
	}

	@Test
	void 화면_범위_부여는_그_화면만_열고_다른_화면은_403() throws Exception {
		uploaded(OCEAN);
		activeTheme("ocean");
		Login hero = login(scopedRole("ocean", "hero"));
		ok(get(hero.http(), "hero"));
		noContent(save(hero.http(), "hero", Map.of("headline", "범위 안")));
		assertThat(get(hero.http(), "links").statusCode()).isEqualTo(403);
		assertThat(save(hero.http(), "links", Map.of("home", "/x")).statusCode()).isEqualTo(403);
		// 권한을 먼저 본다 — 선언에 없는 화면도 범위 밖이면 403 이라 있는지 새지 않는다
		assertThat(get(hero.http(), "nope").statusCode()).isEqualTo(403);
		assertThat(stored("ocean", "links")).isNull();
		// 전역 부여면 모든 화면
		Login global = login(scopedRole(null, null));
		ok(get(global.http(), "links"));
		assertThat(get(global.http(), "nope").statusCode()).isEqualTo(404);
	}

	/**
	 * 6-J1 검토 I-1(사용자 확정 — 부여에 테마 키): ocean 의 hero 범위만 받은 역할은 같은 키 hero 를 선언한 dusk 를 켜면 읽지도 쓰지도
	 * 못한다. 부여 행은 남아 ocean 으로 되돌리면 다시 연다. 전역 부여는 테마와 상관없다.
	 */
	@Test
	void 화면_범위_부여는_그_테마에서만_열고_테마를_바꾸면_403_이고_되돌리면_다시_연다() throws Exception {
		uploaded(OCEAN);
		uploaded(OCEAN.replace("\"ocean\"", "\"dusk\"").replace("오션", "황혼"));
		activeTheme("ocean");
		String role = scopedRole("ocean", "hero");
		Login hero = login(role);
		Login global = login(scopedRole(null, null));
		ok(get(hero.http(), "hero"));
		assertThat(listed(hero.http())).containsExactly("hero 메인 배너");

		activeTheme("dusk");
		assertThat(get(hero.http(), "hero").statusCode()).isEqualTo(403);
		assertThat(save(hero.http(), "hero", Map.of("headline", "황혼에 쓰기")).statusCode()).isEqualTo(403);
		assertThat(listed(hero.http())).isEmpty();
		assertThat(stored("dusk", "hero")).isNull();
		ok(get(global.http(), "hero"));
		assertThat(listed(global.http())).containsExactly("hero 메인 배너", "links 링크");
		assertThat(grants(role)).containsExactly("admin.access -", "theme.edit_content ocean/hero");

		activeTheme("ocean");
		ok(get(hero.http(), "hero"));
		noContent(save(hero.http(), "hero", Map.of("headline", "오션에 쓰기")));
		assertThat(listed(hero.http())).containsExactly("hero 메인 배너");
	}

	/**
	 * 6-J3 독립 검토 I-1: 테마를 지우면 그 테마 키의 화면 범위 부여도 지운다 — 같은 키로 다른 내용을 올려 켜도 옛 부여가 되살아나지 않는다.
	 * 전역 부여·다른 테마의 부여와 저장값(J1 값 보존)은 남는다. 덮어쓰기 올리기는 테마 갱신이라 부여를 남긴다.
	 */
	@Test
	void 테마를_지우면_그_테마의_화면_범위_부여도_지워_같은_키로_다시_올려도_열리지_않는다() throws Exception {
		uploaded(OCEAN);
		uploaded(OCEAN.replace("\"ocean\"", "\"dusk\"").replace("오션", "황혼"));
		activeTheme("ocean");
		String role = scopedRole("ocean", "hero");
		f.sql("INSERT INTO role_permissions (role_id, permission_id, theme_key, theme_screen) SELECT r.id, p.id, 'dusk', 'hero' "
				+ "FROM roles r, permissions p WHERE r.key = ? AND p.key = 'theme.edit_content'", role);
		String global = scopedRole(null, null);
		Login hero = login(role);
		noContent(save(hero.http(), "hero", Map.of("headline", "남는 값")));
		Login admin = login("admin");
		noContent(ThemesApiTest.activate(admin.http(), "dusk"));
		// 덮어쓰기(비활성일 때만 된다)는 부여를 남긴다
		uploaded(OCEAN.replace("메인 배너", "고친 배너"));
		assertThat(grants(role)).containsExactly("admin.access -", "theme.edit_content dusk/hero", "theme.edit_content ocean/hero");
		noContent(ThemesApiTest.delete(admin.http(), "ocean"));
		assertThat(grants(role)).containsExactly("admin.access -", "theme.edit_content dusk/hero");
		assertThat(grants(global)).containsExactly("admin.access -", "theme.edit_content -");
		// 같은 키로 다른 내용을 올려 켜도 옛 범위 역할은 403. 값은 남는다
		uploaded(OCEAN.replace("메인 배너", "다른 테마의 배너"));
		noContent(ThemesApiTest.activate(admin.http(), "ocean"));
		assertThat(get(hero.http(), "hero").statusCode()).isEqualTo(403);
		assertThat(save(hero.http(), "hero", Map.of("headline", "x")).statusCode()).isEqualTo(403);
		assertThat(stored("ocean", "hero")).isEqualTo("{\"headline\": \"남는 값\"}");
		ok(get(login(global).http(), "hero"));
	}

	/**
	 * 6-J3: 폼이 연 테마(theme_key)가 지금 켜진 테마와 다르면 409 이고 저장·기록이 없다. 권한(403) 뒤, 선언(404) 앞이다 — 새 테마가 그 화면을
	 * 선언하지 않아도 409 다. 테마 키가 없으면 422 다.
	 */
	@Test
	void 폼이_연_테마가_지금_테마가_아니면_409_이고_저장도_기록도_없다() throws Exception {
		uploaded(OCEAN);
		uploaded(OCEAN.replace("\"ocean\"", "\"dusk\"").replace("오션", "황혼"));
		activeTheme("ocean");
		Login op = login("operator");
		String opened = ok(get(op.http(), "hero")).get("theme_key").asString();
		assertThat(opened).isEqualTo("ocean");
		activeTheme("dusk");
		HttpResponse<String> stale = save(op.http(), "hero", opened, Map.of("headline", "오션 폼의 값"));
		assertThat(stale.statusCode()).as(stale.body()).isEqualTo(409);
		assertThat(json.readTree(stale.body()).get("detail").asString()).isEqualTo("테마가 바뀌었습니다. 새로 고침해 주세요");
		assertThat(save(op.http(), "nope", opened, Map.of("headline", "x")).statusCode()).isEqualTo(409);
		fieldError(save(op.http(), "hero", null, Map.of("headline", "x")), "theme_key");
		assertThat(text("SELECT count(*) FROM theme_screen_values")).isEqualTo("0");
		assertThat(logs(op.id())).isEmpty();
		// 권한을 먼저 본다 — 화면 권한이 없으면 낡은 폼이어도 403
		assertThat(save(login("editor").http(), "hero", opened, Map.of("headline", "x")).statusCode()).isEqualTo(403);
		// 다시 읽은 폼(dusk)은 저장된다
		noContent(save(op.http(), "hero", "dusk", Map.of("headline", "황혼 값")));
		assertThat(stored("dusk", "hero")).isEqualTo("{\"headline\": \"황혼 값\"}");
		assertThat(stored("ocean", "hero")).isNull();
	}

	/** 사이드바 목록(6-J2) `키 제목`, 응답 차례. 항목은 key·title 두 칸뿐이다. */
	static List<String> listed(TestHttp http) throws Exception {
		List<String> out = new ArrayList<>();
		for (JsonNode s : ok(http.get("/api/admin/theme-screens")).get("screens")) {
			assertThat(s.propertyNames()).containsExactly("key", "title");
			out.add(s.get("key").asString() + " " + s.get("title").asString());
		}
		return out;
	}

	@Test
	void 고칠_수_있는_화면_목록은_GET_이_여는_화면과_같고_선언_차례다() throws Exception {
		uploaded(OCEAN);
		activeTheme("ocean");
		Map<String, TestHttp> who = new LinkedHashMap<>();
		who.put("admin", login("admin").http());
		who.put("operator", login("operator").http());
		who.put("전역 부여", login(scopedRole(null, null)).http());
		who.put("hero 범위", login(scopedRole("ocean", "hero")).http());
		who.put("없는 화면 범위", login(scopedRole("ocean", "nope")).http());
		who.put("다른 테마의 hero 범위", login(scopedRole("dusk", "hero")).http());
		who.put("editor", login("editor").http());
		for (Map.Entry<String, TestHttp> e : who.entrySet()) {
			List<String> open = new ArrayList<>();
			for (String key : List.of("hero", "links")) {
				if (get(e.getValue(), key).statusCode() == 200) {
					open.add(key);
				}
			}
			assertThat(listed(e.getValue()).stream().map(s -> s.split(" ")[0]).toList()).as(e.getKey()).isEqualTo(open);
		}
		assertThat(listed(who.get("admin"))).containsExactly("hero 메인 배너", "links 링크");
		assertThat(listed(who.get("전역 부여"))).containsExactly("hero 메인 배너", "links 링크");
		assertThat(listed(who.get("hero 범위"))).containsExactly("hero 메인 배너");
		// 관리자 진입은 있고 테마 화면 권한이 없으면 403 이 아니라 빈 목록이다(사이드바가 부른다)
		assertThat(listed(who.get("없는 화면 범위"))).isEmpty();
		assertThat(listed(who.get("다른 테마의 hero 범위"))).isEmpty();
		assertThat(listed(who.get("editor"))).isEmpty();
		// 화면이 없는 테마가 활성이면 모두 빈 목록
		activeTheme("dark");
		assertThat(listed(who.get("admin"))).isEmpty();
		assertThat(listed(who.get("hero 범위"))).isEmpty();
		// 로그인 없음 401, 관리자 진입 없음 403
		assertThat(f.http().get("/api/admin/theme-screens").statusCode()).isEqualTo(401);
		assertThat(login().http().get("/api/admin/theme-screens").statusCode()).isEqualTo(403);
	}

	@Test
	void 없는_화면과_틀린_꼴의_키와_화면이_없는_테마는_404() throws Exception {
		Login op = login("operator");
		// 내장 테마(행 없음)에는 화면이 없다
		assertThat(get(op.http(), "hero").statusCode()).isEqualTo(404);
		uploaded(OCEAN);
		activeTheme("ocean");
		for (String key : List.of("nope", "Hero", "a-b", "a.b", "_a", "1a", "a".repeat(33))) {
			assertThat(get(op.http(), key).statusCode()).as(key).isEqualTo(404);
			assertThat(save(op.http(), key, Map.of("headline", "x")).statusCode()).as(key).isEqualTo(404);
		}
		// 깨진 선언이 활성이면 기본 테마로 대체되므로 화면이 없다
		f.sql("UPDATE themes SET definition = jsonb_set(definition, '{format}', '2') WHERE key = 'ocean'");
		assertThat(get(op.http(), "hero").statusCode()).isEqualTo(404);
		assertThat(text("SELECT count(*) FROM theme_screen_values")).isEqualTo("0");
	}

	// ---- 선언의 크기와 공개 출력 ----

	@Test
	void 상한을_모두_채운_선언도_올라가고_화면을_읽는다() throws Exception {
		List<String> screens = new ArrayList<>();
		for (int i = 0; i < 10; i++) {
			List<String> fields = new ArrayList<>();
			for (int j = 0; j < 20; j++) {
				// 3바이트 글자 50자, 칸마다 달라 압축되지 않는다
				StringBuilder label = new StringBuilder();
				for (int k = 0; k < 50; k++) {
					label.append((char) ('가' + i * 1000 + j * 50 + k));
				}
				fields.add("{\"key\": \"" + "f".repeat(30) + String.format("%02d", j) + "\", \"label\": \"" + label
						+ "\", \"type\": \"textarea\"}");
			}
			screens.add("{\"key\": \"" + "s".repeat(30) + String.format("%02d", i) + "\", \"title\": \"" + "제".repeat(50)
					+ "\", \"fields\": [" + String.join(", ", fields) + "]}");
		}
		String big = "{\"format\": 1, \"key\": \"big\", \"name\": \"큰 선언\", \"base\": \"light\", " + COLORS + ", \"screens\": ["
				+ String.join(", ", screens) + "]}";
		uploaded(big);
		assertThat(Long.parseLong(text("SELECT pg_column_size(definition) FROM themes WHERE key = 'big'"))).isGreaterThan(4096);
		activeTheme("big");
		JsonNode view = ok(get(login("operator").http(), "s".repeat(30) + "09"));
		assertThat(view.get("fields")).hasSize(20);
	}

	@Test
	void 라벨과_값의_태그는_글자로만_다루고_공개_화면에_나가지_않는다() throws Exception {
		uploaded(OCEAN.replace("메인 배너", "<script>alert('evil')</script>").replace("큰 제목", "<img src=x onerror=alert(1)>"));
		activeTheme("ocean");
		Login op = login("operator");
		noContent(save(op.http(), "hero", Map.of("headline", "<script>alert('evil')</script>")));
		JsonNode view = ok(get(op.http(), "hero"));
		assertThat(view.get("title").asString()).isEqualTo("<script>alert('evil')</script>");
		assertThat(values(get(op.http(), "hero"))).containsExactly(Map.entry("headline", "<script>alert('evil')</script>"));
		// 값은 공개 값 API(6-J2)로만 나간다 — /api/site 와 껍데기 HTML 에 없다
		// 껍데기는 가짜 S3 가 준다 — 껍데기가 없을 때의 503 본문을 보지 않게 200 을 먼저 본다
		for (String path : List.of("/api/site", "/")) {
			HttpResponse<String> r = f.http().get(path);
			assertThat(r.statusCode()).as(path).isEqualTo(200);
			assertThat(r.body()).as(path).doesNotContain("evil").doesNotContain("onerror").doesNotContain("메인 배너");
		}
		// 공개 값 API 에서는 JSON 글자 그대로이고 브라우저가 HTML 로 읽지 않는다. 제목·라벨은 싣지 않는다
		HttpResponse<String> pub = f.http().get(PUBLIC);
		assertThat(json.readTree(pub.body()).at("/screens/hero/headline").asString()).isEqualTo("<script>alert('evil')</script>");
		assertThat(pub.headers().firstValue("Content-Type")).hasValueSatisfying(v -> assertThat(v).startsWith("application/json"));
		assertThat(pub.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
		assertThat(pub.body()).doesNotContain("onerror").doesNotContain("메인 배너");
	}

	// ---- 공개 값(6-J2, U12 (가) — 그리기는 설치처 몫) ----

	static final String PUBLIC = "/api/theme-screens";

	@Test
	void 공개_값은_익명에게_활성_테마가_선언한_칸만_다시_검사해_내고_값이_없으면_빈_글자다() throws Exception {
		uploaded(OCEAN);
		uploaded(OCEAN.replace("\"ocean\"", "\"dusk\"").replace("오션", "황혼"));
		activeTheme("dusk");
		Login op = login("operator");
		noContent(save(op.http(), "hero", Map.of("headline", "황혼의 값")));
		activeTheme("ocean");
		UUID photo = media();
		noContent(save(op.http(), "hero", Map.of("headline", " 환영합니다 ", "intro", "첫 줄\n둘째 줄", "photo", photo.toString())));
		// 다른 테마의 값은 내지 않는다 — ocean 에 행이 없는 화면에만 dusk 값이 있어도(같은 화면 키를 ocean 행이 덮어 가리지 않는 경우)
		f.sql("INSERT INTO theme_screen_values (theme_key, screen_key, data) VALUES ('dusk', 'links', '{\"home\": \"/dusk\"}')");
		assertThat(json.readTree(f.http().get(PUBLIC).body()).at("/screens/links/home").asString()).isEmpty();
		// 저장 API 를 거치지 않은 값: 선언 밖 칸, 링크 검사에 떨어지는 값, 글자가 아닌 값, 다른 화면 키
		f.sql("UPDATE theme_screen_values SET data = data || '{\"secret\": \"숨은 값\", \"more\": \"javascript:alert(1)\"}'::jsonb "
				+ "WHERE theme_key = 'ocean' AND screen_key = 'hero'");
		f.sql("INSERT INTO theme_screen_values (theme_key, screen_key, data) VALUES ('ocean', 'links', '{\"home\": 1}'), "
				+ "('ocean', 'gone', '{\"x\": \"사라진 화면\"}')");
		HttpResponse<String> r = f.http().get(PUBLIC);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		// 선언 차례, 선언된 칸은 모두 키가 있고 값이 없으면 빈 글자다(원문 D41 7절 — 생성 타입 string 과 맞다). 사진은 공개 주소
		assertThat(r.body()).isEqualTo("{\"screens\":{\"hero\":{\"headline\":\"환영합니다\",\"intro\":\"첫 줄\\n둘째 줄\",\"more\":\"\","
				+ "\"photo\":\"/api/media/" + photo + "\"},\"links\":{\"home\":\"\"}}}");
		// 처리기는 세션·권한을 읽지 않는다 — 로그인한 관리자에게도 같은 바이트. 필터 체인은 /api/site·/api/menus·/api/health 와 같다
		// (로그인 쿠키를 붙이면 spring_session.last_access_time 이 바뀐다 — 기존 API 체인 전체의 동작). 캐시에 남기지 않는다
		HttpResponse<String> signedIn = op.http().get(PUBLIC);
		assertThat(signedIn.body()).isEqualTo(r.body());
		assertThat(r.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
		// 사진 칸도 값이 없으면 빈 글자다(null 이 아니다)
		f.sql("UPDATE theme_screen_values SET data = data - 'photo' WHERE theme_key = 'ocean' AND screen_key = 'hero'");
		JsonNode photoless = json.readTree(f.http().get(PUBLIC).body()).at("/screens/hero/photo");
		assertThat(photoless.isString()).isTrue();
		assertThat(photoless.asString()).isEmpty();
	}

	@Test
	void 공개_값은_선언에서_빠진_화면의_행을_읽지_않는다() throws Exception {
		uploaded(OCEAN);
		activeTheme("ocean");
		noContent(save(login("operator").http(), "hero", Map.of("headline", "값")));
		// 테마를 고쳐 올려 빠진 화면의 옛 행. 읽어 파싱하면 JSON 깊이 한도에 걸린다 — 응답이 깨지지 않으면 읽지 않은 것이다
		String deep = "[".repeat(2000) + "]".repeat(2000);
		f.sql("INSERT INTO theme_screen_values (theme_key, screen_key, data) VALUES ('ocean', 'gone', '{\"x\": " + deep + "}')");
		HttpResponse<String> r = f.http().get(PUBLIC);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		assertThat(json.readTree(r.body()).at("/screens/hero/headline").asString()).isEqualTo("값");
		assertThat(json.readTree(r.body()).get("screens").propertyNames()).containsExactly("hero", "links");
	}

	@Test
	void 공개_값은_화면이_없는_테마면_빈_객체이고_깨진_선언도_같다() throws Exception {
		assertThat(f.http().get(PUBLIC).body()).isEqualTo("{\"screens\":{}}");
		uploaded(OCEAN);
		activeTheme("ocean");
		noContent(save(login("operator").http(), "hero", Map.of("headline", "값")));
		activeTheme("dark");
		assertThat(f.http().get(PUBLIC).body()).isEqualTo("{\"screens\":{}}");
		activeTheme("ocean");
		f.sql("UPDATE themes SET definition = jsonb_set(definition, '{format}', '2') WHERE key = 'ocean'");
		assertThat(f.http().get(PUBLIC).body()).isEqualTo("{\"screens\":{}}");
	}

	// ---- 화면 범위 부여 API(A-404) ----

	static String roleId(String key) throws SQLException {
		return text("SELECT id FROM roles WHERE key = ?", key);
	}

	static HttpResponse<String> grant(TestHttp http, String roleId, String body) throws Exception {
		return http.post("/api/admin/roles/" + roleId + "/permissions", body);
	}

	static HttpResponse<String> revoke(TestHttp http, String roleId, String body) throws Exception {
		return http.post("/api/admin/roles/" + roleId + "/permissions/revoke", body);
	}

	/** 역할의 부여 `키 테마/화면`(전역은 `키 -`), 글자 차례. */
	static List<String> grants(String roleKey) throws SQLException {
		List<String> out = new ArrayList<>();
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT p.key || ' ' || coalesce(rp.theme_key || '/' || rp.theme_screen, '-') FROM role_permissions rp "
						+ "JOIN roles r ON r.id = rp.role_id JOIN permissions p ON p.id = rp.permission_id WHERE r.key = ? ORDER BY 1")) {
			s.setString(1, roleKey);
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					out.add(r.getString(1));
				}
			}
		}
		return out;
	}

	/** 부여 본문: theme.edit_content 를 (테마, 화면)으로. */
	static String screenGrant(String theme, String screen) {
		return "{\"permission\": \"theme.edit_content\", \"theme_key\": \"" + theme + "\", \"theme_screen\": \"" + screen + "\"}";
	}

	@Test
	void 화면_범위로_부여하고_목록에_보이고_그_범위만_뺀다() throws Exception {
		uploaded(OCEAN);
		uploaded(OCEAN.replace("\"ocean\"", "\"dusk\"").replace("오션", "황혼"));
		activeTheme("ocean");
		String role = "probe_ts" + SEQ.incrementAndGet();
		f.sql("INSERT INTO roles (key, name) VALUES (?, '시험')", role);
		Login admin = login("admin");
		String id = roleId(role);
		noContent(grant(admin.http(), id, screenGrant("ocean", "hero")));
		noContent(grant(admin.http(), id, screenGrant("ocean", "links")));
		noContent(grant(admin.http(), id, "{\"permission\": \"theme.edit_content\"}"));
		// 같은 화면 키라도 다른 테마에서 준 것은 다른 부여다
		activeTheme("dusk");
		noContent(grant(admin.http(), id, screenGrant("dusk", "hero")));
		assertThat(grants(role)).containsExactly("theme.edit_content -", "theme.edit_content dusk/hero", "theme.edit_content ocean/hero",
				"theme.edit_content ocean/links");
		JsonNode listed = ok(admin.http().get("/api/admin/roles"));
		List<String> shown = new ArrayList<>();
		for (JsonNode r : listed.get("roles")) {
			if (r.get("key").asString().equals(role)) {
				r.get("permissions").forEach(g -> shown.add(g.get("key").asString() + " "
						+ (g.get("theme_key").isNull() ? "-" : g.get("theme_key").asString() + "/" + g.get("theme_screen").asString())));
			}
		}
		assertThat(shown).containsExactly("theme.edit_content -", "theme.edit_content dusk/hero", "theme.edit_content ocean/hero",
				"theme.edit_content ocean/links");
		// A-404 의 화면 고르기: 지금 켜진 테마와 그 테마가 선언한 화면(선언 차례)
		assertThat(listed.get("theme").toString())
			.isEqualTo("{\"key\":\"dusk\",\"screens\":[{\"key\":\"hero\",\"title\":\"메인 배너\"},{\"key\":\"links\",\"title\":\"링크\"}]}");
		// 전역 빼기는 전역 행만, 화면 빼기는 그 (테마, 화면)만 — 켜진 테마가 아니어도 뺄 수 있다
		noContent(revoke(admin.http(), id, "{\"permission\": \"theme.edit_content\"}"));
		assertThat(grants(role)).containsExactly("theme.edit_content dusk/hero", "theme.edit_content ocean/hero", "theme.edit_content ocean/links");
		noContent(revoke(admin.http(), id, screenGrant("ocean", "hero")));
		assertThat(grants(role)).containsExactly("theme.edit_content dusk/hero", "theme.edit_content ocean/links");
		assertThat(revoke(admin.http(), id, screenGrant("ocean", "hero")).statusCode()).isEqualTo(404);
		// 짝이 없는 빼기는 어떤 행도 지우지 않는다
		assertThat(revoke(admin.http(), id, "{\"permission\": \"theme.edit_content\", \"theme_screen\": \"hero\"}").statusCode())
			.isEqualTo(404);
		assertThat(grants(role)).containsExactly("theme.edit_content dusk/hero", "theme.edit_content ocean/links");
		String log = "role.grant_permission|role|" + id + "|theme.edit_content";
		String unlog = "role.revoke_permission|role|" + id + "|theme.edit_content";
		assertThat(logs(admin.id())).containsExactly(log + " theme=ocean screen=hero", log + " theme=ocean screen=links", log,
				log + " theme=dusk screen=hero", unlog, unlog + " theme=ocean screen=hero");
		activeTheme("dark");
		assertThat(ok(admin.http().get("/api/admin/roles")).get("theme").toString()).isEqualTo("{\"key\":\"dark\",\"screens\":[]}");
	}

	@Test
	void 화면_범위는_theme_edit_content_에만_활성_테마가_선언한_화면에만_게시판과_함께는_안_된다() throws Exception {
		uploaded(OCEAN);
		activeTheme("ocean");
		String role = "probe_ts" + SEQ.incrementAndGet();
		f.sql("INSERT INTO roles (key, name) VALUES (?, '시험')", role);
		UUID board = UUID.randomUUID();
		f.sql("INSERT INTO boards (id, slug, name) VALUES (?, ?, '시험')", board, "ts-board-" + SEQ.incrementAndGet());
		Login admin = login("admin");
		String id = roleId(role);
		fieldError(grant(admin.http(), id, "{\"permission\": \"post.read\", \"theme_screen\": \"hero\"}"), "theme_screen");
		fieldError(grant(admin.http(), id, "{\"permission\": \"post.read\", \"theme_key\": \"ocean\", \"theme_screen\": \"hero\"}"), "theme_screen");
		fieldError(grant(admin.http(), id, screenGrant("ocean", "nope")), "theme_screen");
		fieldError(grant(admin.http(), id, screenGrant("ocean", "../evil")), "theme_screen");
		fieldError(grant(admin.http(), id, "{\"permission\": \"theme.edit_content\", \"theme_key\": \"ocean\", \"theme_screen\": \"hero\", \"board_id\": \""
				+ board + "\"}"), "theme_screen");
		// 테마 키와 화면은 짝이다. 테마 키는 지금 켜진 테마여야 한다(다른 테마에서 고른 화면을 지금 테마에 붙이지 않는다)
		fieldError(grant(admin.http(), id, "{\"permission\": \"theme.edit_content\", \"theme_screen\": \"hero\"}"), "theme_key");
		fieldError(grant(admin.http(), id, "{\"permission\": \"theme.edit_content\", \"theme_key\": \"ocean\"}"), "theme_screen");
		fieldError(grant(admin.http(), id, screenGrant("dusk", "hero")), "theme_key");
		assertThat(grants(role)).isEmpty();
		// 화면이 없는 테마가 활성이면 어떤 화면도 줄 수 없다
		noContent(ThemesApiTest.activate(admin.http(), "default"));
		fieldError(grant(admin.http(), id, screenGrant("ocean", "hero")), "theme_key");
		fieldError(grant(admin.http(), id, screenGrant("default", "hero")), "theme_screen");
		assertThat(grants(role)).isEmpty();
	}

	/** 6-J3 독립 검토 M-1: 빼기의 테마·화면 키가 꼴에 맞지 않으면(NUL 등) DB 에 보내지 않고 404 다(그런 부여는 있을 수 없다). */
	@Test
	void 빼기의_테마_키나_화면_키가_꼴에_맞지_않으면_404() throws Exception {
		String role = scopedRole("ocean", "hero");
		Login admin = login("admin");
		String id = roleId(role);
		for (List<String> bad : List.of(List.of("oc\u0000ean", "hero"), List.of("ocean", "he\u0000ro"), List.of("Ocean", "hero"), List.of("ocean", "../x"))) {
			HttpResponse<String> r = revoke(admin.http(), id,
					json.writeValueAsString(Map.of("permission", "theme.edit_content", "theme_key", bad.get(0), "theme_screen", bad.get(1))));
			assertThat(r.statusCode()).as(bad + " " + r.body()).isEqualTo(404);
		}
		assertThat(grants(role)).containsExactly("admin.access -", "theme.edit_content ocean/hero");
	}

	@Test
	void 화면_범위만_가진_역할은_전역_부여를_할_수_없다() throws Exception {
		uploaded(OCEAN);
		activeTheme("ocean");
		// role.manage 와 화면 hero 범위의 theme.edit_content 를 가진 관리자: R4 는 전역 보유만 센다
		String mine = scopedRole("ocean", "hero");
		f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
				+ "WHERE r.key = ? AND p.key IN ('role.manage', 'role.view')", mine);
		Login lead = login(mine);
		String target = "probe_ts" + SEQ.incrementAndGet();
		f.sql("INSERT INTO roles (key, name) VALUES (?, '시험')", target);
		assertThat(grant(lead.http(), roleId(target), "{\"permission\": \"theme.edit_content\"}").statusCode()).isEqualTo(403);
		assertThat(grant(lead.http(), roleId(target), screenGrant("ocean", "hero")).statusCode()).isEqualTo(403);
		assertThat(grants(target)).isEmpty();
		// /api/me 는 범위 부여도 「어딘가에서 가진다」로 보인다(게시판 범위와 같은 표시)
		assertThat(json.readTree(lead.http().get("/api/me").body()).at("/can/theme.edit_content").asBoolean()).isTrue();
	}
}
