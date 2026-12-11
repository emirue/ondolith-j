package dev.ondolithj.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.ondolithj.Launcher;
import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.auth.Reauth;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.Restart;
import dev.ondolithj.shared.SiteMode;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/**
 * 유형 전환 가운데 재기동하지 않는 갈래(3-A1 스펙 2.4, P3A1-6·7). 재기동하는 202 는 같은 포트로 다시 떠야 해서 SwitchTest 에 있다.
 * site.type=cms 행을 넣고 시작한다 — 행이 없으면 같은 유형 요청도 UPSERT 가 행을 만들어 작업 로그가 남는다.
 */
class SiteTypeApiTest {

	static final String SUPERUSER_ONLY = "사이트 유형은 「관리자」 역할만 바꿀 수 있습니다.";

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().start(false);
		f.sql("INSERT INTO settings (key, value) VALUES ('site.type', 'cms')");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	record Login(UUID id, TestHttp http) {
	}

	static Login login(String role) throws Exception {
		String email = "sitetype" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = f.user(email, role);
		return new Login(id, f.loginAs(email));
	}

	static HttpResponse<String> change(TestHttp http, String body) throws Exception {
		return http.post("/api/admin/site-type", body);
	}

	static String siteType() throws SQLException {
		try (Connection c = f.db();
				ResultSet r = c.createStatement().executeQuery("SELECT value FROM settings WHERE key = 'site.type'")) {
			return r.next() ? r.getString(1) : null;
		}
	}

	/** 그 계정의 작업 로그(로그인 빼고) `action|target_type|target_id|summary`. */
	static List<String> logs(UUID actor) throws SQLException {
		List<String> out = new ArrayList<>();
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT action || '|' || target_type || '|' || coalesce(target_id, 'null') "
						+ "|| '|' || summary FROM operation_logs WHERE actor_user_id = ? AND action <> 'auth.login' ORDER BY created_at, id")) {
			s.setObject(1, actor);
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					out.add(r.getString(1));
				}
			}
		}
		return out;
	}

	static void stillRunning() {
		assertThat(f.ctx.isActive()).isTrue();
		assertThat(Launcher.current()).isSameAs(f.ctx);
	}

	@Test
	void P3A1_6_재인증_창_밖은_403_이고_DB_와_컨텍스트가_그대로다() throws Exception {
		Login admin = login("admin");
		f.reauthAt(admin.http(), null);
		HttpResponse<String> r = change(admin.http(), "{\"type\":\"shop\"}");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(403);
		assertThat(json.readTree(r.body()).get("type").asString()).isEqualTo("urn:ondolithj:problem:reauth-required");
		assertThat(siteType()).isEqualTo("cms");
		assertThat(logs(admin.id())).isEmpty();
		stillRunning();
	}

	@Test
	void P3A1_6_operator_는_창이_열려도_403_이고_settings_denied_한_행이며_재기동이_없다() throws Exception {
		Login op = login("operator");
		HttpResponse<String> r = change(op.http(), "{\"type\":\"shop\"}");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(403);
		assertThat(json.readTree(r.body()).get("detail").asString()).isEqualTo(SUPERUSER_ONLY);
		assertThat(logs(op.id())).containsExactly("settings.denied|settings|null|site.type superuser_only");
		assertThat(siteType()).isEqualTo("cms");
		Thread.sleep(1000);
		stillRunning();
	}

	@Test
	void P3A1_6_익명은_401_이고_DB_와_컨텍스트가_그대로다() throws Exception {
		HttpResponse<String> r = change(f.http(), "{\"type\":\"shop\"}");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(401);
		assertThat(siteType()).isEqualTo("cms");
		stillRunning();
	}

	@Test
	void P3A1_6_settings_update_없는_editor_는_본문_전에_403_이고_DB_와_컨텍스트가_그대로다() throws Exception {
		Login ed = login("editor");
		HttpResponse<String> r = change(ed.http(), "{\"type\":\"shop\"}");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(403);
		// 메서드 보안의 거부다 — 본문의 최고 관리자 판정(SUPERUSER_ONLY·settings.denied)까지 가지 않는다
		assertThat(json.readTree(r.body()).get("detail").asString()).isEqualTo("권한이 없습니다");
		assertThat(logs(ed.id())).isEmpty();
		assertThat(siteType()).isEqualTo("cms");
		Thread.sleep(1000);
		stillRunning();
	}

	@Test
	void P3A1_6_CSRF_토큰이_없으면_관리자도_403() throws Exception {
		Login admin = login("admin");
		// 같은 유형을 보낸다 — CSRF 를 빼는 변이에서도 실제 재기동이 걸리지 않고 204 로 Red 가 된다
		HttpResponse<String> r = admin.http().postRaw("/api/admin/site-type", "{\"type\":\"cms\"}");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(403);
		assertThat(logs(admin.id())).isEmpty();
		stillRunning();
	}

	/** 202 를 다 보내기 전에 상대가 끊으면 Tomcat 의 flushBuffer 가 IOException 을 던진다. DB 는 이미 바뀌었으니 재기동은 늘 요청한다. */
	@Test
	void P3A1_6_응답을_보내다_연결이_끊겨도_재기동을_요청한다() throws Exception {
		String email = "sitetype" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = f.user(email, "admin");
		Actor actor = new Actor(id, email, "관리자", Instant.now(), true, Set.of(), Set.of());
		CountDownLatch restarted = new CountDownLatch(1);
		SiteTypeController c = new SiteTypeController(f.ctx.getBean(JdbcClient.class), f.ctx.getBean(OperationLog.class),
				f.ctx.getBean(Reauth.class), SiteMode.CMS, new Restart(restarted::countDown));
		MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/admin/site-type");
		req.getSession(true).setAttribute(Reauth.AT, Instant.now());
		HttpServletResponseWrapper res = new HttpServletResponseWrapper(new MockHttpServletResponse()) {
			@Override
			public void flushBuffer() throws IOException {
				throw new IOException("상대가 연결을 끊었다");
			}
		};
		try {
			assertThatThrownBy(() -> c.change(new SiteTypeController.SiteTypeInput("shop"), actor, req, res))
				.isInstanceOf(IOException.class);
			assertThat(siteType()).isEqualTo("shop");
			assertThat(restarted.await(5, TimeUnit.SECONDS)).as("재기동 요청").isTrue();
		}
		finally {
			f.sql("UPDATE settings SET value = 'cms' WHERE key = 'site.type'");
		}
	}

	@Test
	void P3A1_6_같은_유형은_204_이고_작업_로그와_재기동이_없다() throws Exception {
		Login admin = login("admin");
		HttpResponse<String> r = change(admin.http(), "{\"type\":\"cms\"}");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
		assertThat(logs(admin.id())).isEmpty();
		Thread.sleep(1000);
		stillRunning();
	}

	@Test
	void P3A1_6_type_이_cms_shop_밖이면_422() throws Exception {
		Login admin = login("admin");
		for (String body : List.of("{\"type\":\"x\"}", "{\"type\":\"SHOP\"}", "{\"type\":null}", "{}")) {
			HttpResponse<String> r = change(admin.http(), body);
			assertThat(r.statusCode()).as(body + " " + r.body()).isEqualTo(422);
			assertThat(json.readTree(r.body()).at("/errors/type").asString()).isEqualTo("cms 또는 shop");
		}
		assertThat(siteType()).isEqualTo("cms");
		assertThat(logs(admin.id())).isEmpty();
		stillRunning();
	}

	@Test
	void P3A1_7_api_site_type_은_뜬_모드이고_SQL_로_바꿔도_그대로다() throws Exception {
		try {
			f.sql("UPDATE settings SET value = 'shop' WHERE key = 'site.type'");
			assertThat(json.readTree(f.http().get("/api/site").body()).get("type").asString()).isEqualTo("cms");
		}
		finally {
			f.sql("UPDATE settings SET value = 'cms' WHERE key = 'site.type'");
		}
	}
}
