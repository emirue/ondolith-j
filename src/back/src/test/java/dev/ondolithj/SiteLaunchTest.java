package dev.ondolithj;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.siteext.SiteFixture;
import example.site.ExampleSite;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

/**
 * 사이트 모듈이 설치 → 운영 전환 → 유형 바꾸기 재기동을 지나도 이어진다(사이트 확장 스펙 4절 PR1). 재기동은 한 번만 한다(CI 시간). SwitchTest 와 같은 꼴이고
 * DB 는 사이트 시험 컨테이너의 새 database 다.
 */
class SiteLaunchTest {

	@TempDir
	Path dir;

	@AfterEach
	void stop() {
		var c = Launcher.current();
		if (c != null) {
			c.close();
		}
		Launcher.exitHandler = System::exit;
	}

	@Test
	@Timeout(180)
	void 설치_운영_전환_유형_바꾸기_재기동에도_사이트_모듈이_남는다() throws Exception {
		AtomicInteger code = new AtomicInteger(-1);
		Launcher.exitHandler = code::set;
		String db = SiteFixture.newDatabase();
		int port = SwitchTest.freePort();
		Launcher.startInstall(dir.resolve("ondolith-j.properties"), ExampleSite.class, "--server.port=" + port, "--server.address=127.0.0.1");
		TestHttp http = new TestHttp("http://127.0.0.1:" + port);
		String body = JsonMapper.builder().build().writeValueAsString(Map.ofEntries(Map.entry("db_host", SiteFixture.PG.getHost()),
				Map.entry("db_port", SiteFixture.PG.getMappedPort(5432)), Map.entry("db_user", SiteFixture.PG.getUsername()),
				Map.entry("db_password", SiteFixture.PG.getPassword()), Map.entry("db_name", db), Map.entry("db_sslmode", "disable"),
				Map.entry("site_name", "사이트 확장"), Map.entry("site_type", "shop"), Map.entry("site_url", "http://site.ondolith.test"),
				Map.entry("admin_email", "admin@ondolith.test"), Map.entry("admin_password", "admin-pass-site0"),
				Map.entry("admin_password_confirm", "admin-pass-site0")));
		assertThat(http.post("/api/install", body).statusCode()).isEqualTo(202);
		assertThat(SwitchTest.waitRunning(http, 30)).isTrue();
		assertThat(http.post("/api/auth/login", AuthFixture.loginBody("admin@ondolith.test", "admin-pass-site0")).statusCode()).isEqualTo(204);
		assertSiteModule(http, db);
		var first = Launcher.current();
		assertThat(http.post("/api/admin/site-type", "{\"type\":\"cms\"}").statusCode()).isEqualTo(202);
		assertThat(SwitchTest.waitType(http, "cms", 60)).isTrue();
		for (int i = 0; i < 100 && Launcher.current() == first; i++) {
			Thread.sleep(100);
		}
		assertThat(Launcher.current()).isNotSameAs(first);
		assertSiteModule(http, db);
		roundTrip(http, port);
		assertThat(code.get()).isEqualTo(-1);
	}

	/**
	 * 원문 §13 한 바퀴(사이트 확장 스펙 PR3 SiteRoundTripTest) — 새 컨텍스트를 띄우지 않으려고 이 시험의 설치·재기동 끝에 붙인다(decisions PR3). 관리자 사이트 API →
	 * A-213 켜기·키 → code(붙잡은 문자에서 번호를 읽음) → verify → PERSON API → 토큰 끊기 401·키 폐기 401·끄기 404. 앱 요청은 Flutter 앱과 같은 모양이다(JSON,
	 * 머리글 둘, Origin·쿠키 없음).
	 */
	static void roundTrip(TestHttp admin, int port) throws Exception {
		JsonMapper json = JsonMapper.builder().build();
		assertThat(admin.get("/api/admin/site/notes").statusCode()).isEqualTo(200);
		assertThat(admin.post("/api/admin/app-api", "{\"enabled\":true}").statusCode()).isEqualTo(204);
		HttpResponse<String> issued = admin.post("/api/admin/app-api/keys", "{\"name\":\"round-trip\"}");
		assertThat(issued.statusCode()).as(issued.body()).isEqualTo(200);
		var key = json.readTree(issued.body());
		example.site.ExamplePhones phones = Launcher.current().getBean(example.site.ExamplePhones.class);
		phones.subjects.put("01000007777", "member-round-trip");
		TestHttp app = new TestHttp("http://127.0.0.1:" + port);
		String[] lines = { "X-Ondolith-App-Key: " + key.get("key").asString() };
		java.util.function.BiFunction<String, String, HttpResponse<String>> send = (path, body) -> {
			try {
				return app.send("POST", path, "application/json", body.getBytes(java.nio.charset.StandardCharsets.UTF_8), false, false, lines);
			}
			catch (Exception e) {
				throw new IllegalStateException(e);
			}
		};
		assertThat(send.apply("/api/app/auth/code", "{\"phone\":\"010-0000-7777\"}").statusCode()).isEqualTo(202);
		String text = phones.next("01000007777", 10);
		assertThat(text).startsWith("[사이트 확장] 인증번호 ");
		String code = text.replaceAll(".*인증번호 (\\d{6}).*", "$1");
		HttpResponse<String> verified = send.apply("/api/app/auth/verify", "{\"phone\":\"01000007777\",\"code\":\"" + code + "\"}");
		assertThat(verified.statusCode()).as(verified.body()).isEqualTo(200);
		String token = json.readTree(verified.body()).get("token").asString();
		Map<String, String> person = Map.of("X-Ondolith-App-Key", key.get("key").asString(), "X-Ondolith-Session", token);
		HttpResponse<String> me = app.get("/api/app/v1/me", person);
		assertThat(me.statusCode()).as(me.body()).isEqualTo(200);
		assertThat(me.body()).contains("\"subject\":\"member-round-trip\"");
		assertThat(Launcher.current().getBean(dev.ondolithj.site.AppSessions.class).endAll("member-round-trip")).isEqualTo(1);
		assertThat(app.get("/api/app/v1/me", person).statusCode()).isEqualTo(401);
		assertThat(admin.post("/api/admin/app-api/keys/" + key.get("id").asString() + "/revoke", "{}").statusCode()).isEqualTo(204);
		HttpResponse<String> revoked = app.get("/api/app/v1/notes", person);
		assertThat(revoked.statusCode()).isEqualTo(401);
		assertThat(revoked.body()).contains("앱 키가 없거나 맞지 않습니다");
		assertThat(admin.post("/api/admin/app-api", "{\"enabled\":false}").statusCode()).isEqualTo(204);
		assertThat(app.get("/api/app/v1/notes", person).statusCode()).isEqualTo(404);
	}

	/** A-213 이 사이트 API 를 보이고(siteext 와 사이트 처리기가 다 있다), 사이트 마이그레이션이 한 번 돌았다. */
	static void assertSiteModule(TestHttp http, String db) throws Exception {
		HttpResponse<String> r = http.get("/api/admin/app-api");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		assertThat(r.body()).contains("\"path\":\"/api/app/v1/notes\"");
		try (Connection c = DriverManager.getConnection(SiteFixture.url(db), SiteFixture.PG.getUsername(), SiteFixture.PG.getPassword());
				ResultSet rs = c.createStatement().executeQuery("SELECT count(*) FROM site_notes")) {
			rs.next();
			assertThat(rs.getLong(1)).isEqualTo(1);
		}
	}
}
