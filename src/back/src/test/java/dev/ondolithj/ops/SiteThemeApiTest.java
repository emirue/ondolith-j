package dev.ondolithj.ops;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.config.ConfigFile;
import dev.ondolithj.shared.Seal;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 공개 GET /api/site 의 테마(1-D 스펙 5.1). 세션을 읽지 않고, 깨진 선언은 200 + default, 질의 수는 내장 1·사용자 정의 2. */
@ExtendWith(OutputCaptureExtension.class)
class SiteThemeApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static final String COLORS = """
			"colors": {"background": "#fbfdff", "foreground": "#0b1b2b", "muted": "#e6eef7", "muted-foreground": "#3a4d63",
			           "primary": "#0b5cad", "primary-foreground": "#ffffff", "border": "#b8c7d9"}""";

	static final String OCEAN = """
			{"format": 1, "key": "ocean", "name": "오션", "author": "예시 제작자", "version": "1.0.0", "requires": "0.0.1",
			 "base": "light", %s, "font": "serif", "density": "relaxed", "radius": "large",
			 "layout": {"header": "centered", "menu": "stacked"}}""".formatted(COLORS);

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 질의 수를 세려고 pg_stat_statements 를 올린다(MenusApiTest 와 같다)
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		f.start(false);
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

	static void activate(String key) throws SQLException {
		f.sql("INSERT INTO settings (key, value) VALUES ('theme.active', ?) "
				+ "ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value", key);
	}

	static void theme(String key, String definition) throws SQLException {
		f.sql("INSERT INTO themes (key, definition) VALUES (?, ?::jsonb)", key, definition);
	}

	static HttpResponse<String> get(TestHttp http) throws Exception {
		return http.get("/api/site");
	}

	static JsonNode theme(TestHttp http) throws Exception {
		HttpResponse<String> r = get(http);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return json.readTree(r.body()).get("theme");
	}

	static List<String> names(JsonNode n) {
		List<String> out = new ArrayList<>();
		n.propertyNames().forEach(out::add);
		return out;
	}

	/** 앱이 보낸 질의 중 like 에 맞는 것의 수(이 시험의 통계 질의는 뺀다). */
	static long queries(String like) throws SQLException {
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT coalesce(sum(calls), 0) FROM pg_stat_statements "
						+ "WHERE query ILIKE ? AND query NOT ILIKE '%pg_stat_statements%'")) {
			s.setString(1, like);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getLong(1);
			}
		}
	}

	static final String DEFAULT_THEME = """
			{"key": "default", "base": "light", "colors": null, "font": "sans", "density": "normal", "radius": "medium",
			 "layout": {"header": "bar", "menu": "inline"}}""";

	@Test
	void 테마_설정이_없으면_default() throws Exception {
		HttpResponse<String> r = get(f.http());
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		JsonNode site = json.readTree(r.body());
		assertThat(names(site)).containsExactly("name", "type", "theme", "mail_available", "signup_open",
				"email_verification_required", "signup_method", "signup_closed", "business", "order_view", "description",
				"hidden_menus", "menu_choices", "logo", "favicon", "turnstile_site_key", "ga4_id", "kakao_map_key");
		assertThat(site.get("theme")).isEqualTo(json.readTree(DEFAULT_THEME));
		// 키 순서가 고정이고 colors 는 빠지지 않고 null 로 나간다
		assertThat(names(site.get("theme"))).containsExactly("key", "base", "colors", "font", "density", "radius", "layout");
		assertThat(names(site.get("theme").get("layout"))).containsExactly("header", "menu");
	}

	@Test
	void 내장_dark_를_켜면_base_dark_이고_색은_null() throws Exception {
		activate("dark");
		JsonNode t = theme(f.http());
		assertThat(t.get("key").asString()).isEqualTo("dark");
		assertThat(t.get("base").asString()).isEqualTo("dark");
		assertThat(t.get("colors").isNull()).isTrue();
		assertThat(t.get("font").asString()).isEqualTo("sans");
	}

	@Test
	void 내장_default_를_명시해서_켜도_같다() throws Exception {
		activate("default");
		assertThat(theme(f.http())).isEqualTo(json.readTree(DEFAULT_THEME));
	}

	@Test
	void 사용자_정의_테마는_해결된_값으로_나간다() throws Exception {
		theme("ocean", OCEAN);
		activate("ocean");
		JsonNode t = theme(f.http());
		assertThat(names(t)).containsExactly("key", "base", "colors", "font", "density", "radius", "layout");
		assertThat(t.get("key").asString()).isEqualTo("ocean");
		assertThat(t.get("base").asString()).isEqualTo("light");
		assertThat(t.get("font").asString()).isEqualTo("serif");
		assertThat(t.get("density").asString()).isEqualTo("relaxed");
		assertThat(t.get("radius").asString()).isEqualTo("large");
		assertThat(t.at("/layout/header").asString()).isEqualTo("centered");
		assertThat(t.at("/layout/menu").asString()).isEqualTo("stacked");
		// 색 키는 선언 그대로 하이픈이다(프런트 표의 키와 같다, 스펙 6.2)
		assertThat(names(t.get("colors"))).containsExactly("background", "foreground", "muted", "muted-foreground", "primary",
				"primary-foreground", "border");
		assertThat(t.at("/colors/muted-foreground").asString()).isEqualTo("#3a4d63");
		assertThat(t.at("/colors/primary").asString()).isEqualTo("#0b5cad");
	}

	@Test
	void 선택_칸이_없는_선언은_기본값으로_채운다() throws Exception {
		theme("plain", "{\"format\": 1, \"key\": \"plain\", \"name\": \"평범\", \"base\": \"dark\"}");
		activate("plain");
		JsonNode t = theme(f.http());
		assertThat(t.get("key").asString()).isEqualTo("plain");
		assertThat(t.get("base").asString()).isEqualTo("dark");
		assertThat(t.get("colors").isNull()).isTrue();
		assertThat(t.get("font").asString()).isEqualTo("sans");
		assertThat(t.at("/layout/header").asString()).isEqualTo("bar");
	}

	static List<Arguments> broken() {
		String ok = OCEAN;
		return List.of(
				Arguments.of("screens 가 배열이 아님(6-J1 전에는 모르는 키)", ok.replace("\"format\": 1,", "\"format\": 1, \"screens\": {},")),
				Arguments.of("색에 CSS 주입", ok.replace("#0b5cad", "#fff;}body{display:none}")),
				Arguments.of("대비 4.5 미만", ok.replace("#0b1b2b", "#777777").replace("#fbfdff", "#ffffff")),
				Arguments.of("requires 가 코어보다 높음", ok.replace("\"requires\": \"0.0.1\"", "\"requires\": \"99.0.0\"")),
				Arguments.of("format 2", ok.replace("\"format\": 1", "\"format\": 2")),
				Arguments.of("정의의 key 가 행의 key 와 다름", ok.replace("\"key\": \"ocean\"", "\"key\": \"other\"")),
				Arguments.of("대문자 색(내보낼 때는 소문자만)", ok.replace("#0b5cad", "#0B5CAD")),
				Arguments.of("행이 없는 활성 키", null));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("broken")
	void 깨진_선언은_모두_default_이고_200_이고_로그가_늘지_않는다(String why, String definition, CapturedOutput out)
			throws Exception {
		if (definition != null) {
			theme("ocean", definition);
		}
		activate("ocean");
		assertThat(get(f.http()).statusCode()).isEqualTo(200); // 데운다
		int before = out.getAll().length();
		HttpResponse<String> r = get(f.http());
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		assertThat(json.readTree(r.body()).get("theme")).as(why).isEqualTo(json.readTree(DEFAULT_THEME));
		assertThat(out.getAll().substring(before)).as("요청이 로그를 남기지 않는다").isEmpty();
	}

	@Test
	void DB_CHECK_는_객체가_아닌_정의를_막는다() {
		// 배열 정의는 DB 에 들어가지 못하므로 내보낼 때 만날 일이 없다 — 깨진 선언 시험에서 뺀 까닭
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> theme("arr", "[]")).isInstanceOf(SQLException.class);
	}

	@Test
	void 쿠키가_있어도_없어도_본문이_바이트까지_같다() throws Exception {
		theme("ocean", OCEAN);
		activate("ocean");
		TestHttp editor = login("editor");
		TestHttp operator = login("operator");
		TestHttp admin = login("admin");
		HttpResponse<String> anon = get(f.http());
		assertThat(anon.statusCode()).isEqualTo(200);
		for (TestHttp http : List.of(editor, operator, admin)) {
			HttpResponse<String> r = get(http);
			assertThat(r.statusCode()).isEqualTo(200);
			assertThat(r.body()).isEqualTo(anon.body());
		}
	}

	static TestHttp login(String role) throws Exception {
		String email = "sitetheme" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, role);
		return f.loginAs(email);
	}

	@Test
	void Cache_Control_에_no_store() throws Exception {
		for (TestHttp http : List.of(f.http(), login("operator"))) {
			HttpResponse<String> r = get(http);
			assertThat(r.statusCode()).isEqualTo(200); // 404 의 no-store 로 헛통과하지 않는다
			assertThat(r.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
		}
	}

	@Test
	void 질의_수는_내장_1_사용자_정의_2_테마_수와_무관() throws Exception {
		TestHttp anon = f.http();
		// 내장: settings 한 번, themes 는 읽지 않는다
		activate("dark");
		assertThat(get(anon).statusCode()).isEqualTo(200); // 연결이 데워진 뒤에 센다
		long s = queries("%settings%");
		long t = queries("%themes%");
		assertThat(get(anon).statusCode()).isEqualTo(200);
		assertThat(queries("%settings%") - s).as("내장 settings").isEqualTo(1);
		assertThat(queries("%themes%") - t).as("내장 themes").isEqualTo(0);

		// 사용자 정의: 테마가 하나여도 스무 개여도 settings 1 + themes 1
		for (int rows : new int[] { 1, 20 }) {
			f.sql("DELETE FROM themes");
			theme("ocean", OCEAN);
			for (int i = 1; i < rows; i++) {
				theme("t" + i, OCEAN.replace("\"key\": \"ocean\"", "\"key\": \"t" + i + "\""));
			}
			activate("ocean");
			assertThat(get(anon).statusCode()).isEqualTo(200);
			s = queries("%settings%");
			t = queries("%themes%");
			assertThat(get(anon).statusCode()).isEqualTo(200);
			assertThat(queries("%settings%") - s).as("사용자 정의 %d개 settings", rows).isEqualTo(1);
			assertThat(queries("%themes%") - t).as("사용자 정의 %d개 themes", rows).isEqualTo(1);
		}
	}

	static boolean mailAvailable() throws Exception {
		HttpResponse<String> r = get(f.http());
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		JsonNode v = json.readTree(r.body()).path("mail_available");
		assertThat(v.isBoolean()).as(r.body()).isTrue();
		return v.asBoolean();
	}

	/** 「메일 설정 있음」(1-E 스펙 3.4·6.11)과 같다. 열리지 않는 비밀번호는 unreadable 이라 거짓이다. */
	@Test
	void mail_available_은_메일_설정_있음과_같다() throws Exception {
		try {
			f.sql("DELETE FROM settings WHERE key LIKE 'mail.%'");
			assertThat(mailAvailable()).isFalse();
			f.mail(2525);
			assertThat(mailAvailable()).isTrue();
			f.sql("INSERT INTO settings (key, value) VALUES ('mail.password', ?)",
					new Seal(ConfigFile.newSealKey()).seal("mail.password", "not-a-real-pass"));
			assertThat(mailAvailable()).isFalse();
		}
		finally {
			f.sql("DELETE FROM settings WHERE key LIKE 'mail.%'");
		}
	}

	/** 메일 설정 있음(봉인을 여는 길)에서도 settings 질의 하나이고 쿠키별 바이트가 같다(E2-13). */
	@Test
	void 메일_설정이_있어도_질의_수와_쿠키별_바이트가_같다() throws Exception {
		try {
			f.mail(2525);
			f.sql("INSERT INTO settings (key, value) VALUES ('mail.password', ?)",
					f.ctx.getBean(Seal.class).seal("mail.password", "not-a-real-pass"));
			TestHttp anon = f.http();
			HttpResponse<String> first = get(anon); // 연결이 데워진 뒤에 센다
			assertThat(first.body()).contains("\"mail_available\":true");
			long s = queries("%settings%");
			HttpResponse<String> again = get(anon);
			assertThat(queries("%settings%") - s).isEqualTo(1);
			assertThat(again.body()).isEqualTo(first.body());
			for (TestHttp http : List.of(login("editor"), login("admin"))) {
				assertThat(get(http).body()).isEqualTo(first.body());
			}
		}
		finally {
			f.sql("DELETE FROM settings WHERE key LIKE 'mail.%'");
		}
	}
	static JsonNode site() throws Exception {
		HttpResponse<String> r = get(f.http());
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return json.readTree(r.body());
	}

	static void auth(String key, String value) throws SQLException {
		f.sql("INSERT INTO settings (key, value) VALUES (?, ?) ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value", key,
				value);
	}

	/** 「가입 가능」(1-E 스펙 3.4) = 닫히지 않음 ∧ (인증 끔 ∨ 메일 설정 있음). */
	@Test
	void signup_open_은_닫히지_않았고_인증_끔_또는_메일_있음() throws Exception {
		try {
			f.sql("DELETE FROM settings WHERE key LIKE 'mail.%' OR key LIKE 'auth.%'");
			assertThat(site().get("signup_open").asBoolean()).as("켬·메일 없음").isFalse();
			f.mail(2525);
			assertThat(site().get("signup_open").asBoolean()).as("켬·메일 있음").isTrue();
			auth("auth.signup_closed", "true");
			JsonNode closed = site();
			assertThat(closed.get("signup_open").asBoolean()).as("닫힘·메일 있음").isFalse();
			assertThat(closed.get("signup_closed").asBoolean()).isTrue();
			auth("auth.signup_closed", "false");
			f.sql("DELETE FROM settings WHERE key LIKE 'mail.%'");
			auth("auth.email_verification_required", "false");
			JsonNode off = site();
			assertThat(off.get("signup_open").asBoolean()).as("끔·메일 없음").isTrue();
			assertThat(off.get("email_verification_required").asBoolean()).isFalse();
			auth("auth.signup_closed", "yes");
			assertThat(site().get("signup_open").asBoolean()).as("모르는 닫힘 값·끔").isFalse();
		}
		finally {
			f.sql("DELETE FROM settings WHERE key LIKE 'mail.%' OR key LIKE 'auth.%'");
		}
	}

	/** 3.1 규칙의 원래 값(7.6): 행이 없으면 켬·link·받음, 모르는 값은 켬·link. */
	@Test
	void 가입_칸은_키가_없으면_켬_link_닫히지_않음() throws Exception {
		try {
			f.sql("DELETE FROM settings WHERE key LIKE 'auth.%'");
			JsonNode none = site();
			assertThat(none.get("email_verification_required").isBoolean()).isTrue();
			assertThat(none.get("email_verification_required").asBoolean()).isTrue();
			assertThat(none.get("signup_method").asString()).isEqualTo("link");
			assertThat(none.get("signup_closed").isBoolean()).isTrue();
			assertThat(none.get("signup_closed").asBoolean()).isFalse();
			auth("auth.email_verification_required", "FALSE");
			auth("auth.signup_method", "PASSWORD");
			JsonNode odd = site();
			assertThat(odd.get("email_verification_required").asBoolean()).isTrue();
			assertThat(odd.get("signup_method").asString()).isEqualTo("link");
			auth("auth.signup_method", "password");
			assertThat(site().get("signup_method").asString()).isEqualTo("password");
		}
		finally {
			f.sql("DELETE FROM settings WHERE key LIKE 'auth.%'");
		}
	}
}
