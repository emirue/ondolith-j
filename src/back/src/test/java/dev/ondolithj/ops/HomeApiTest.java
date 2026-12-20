package dev.ondolithj.ops;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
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

/** 홈 P-201(홈 스펙 3·5절, cms). 글은 익명 기준이다 — 숨긴 글·초안·비공개 게시판·못 읽는 비밀글은 나오지 않는다. */
class HomeApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		f.start(false);
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@BeforeEach
	void clean() throws SQLException {
		f.sql("DELETE FROM posts");
		f.sql("DELETE FROM role_permissions WHERE board_id IS NOT NULL");
		f.sql("DELETE FROM boards");
		f.sql("DELETE FROM pages");
		f.sql("DELETE FROM settings WHERE key = 'site.home_page'");
	}

	static UUID uuid(String sql, Object... params) throws SQLException {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			try (ResultSet r = s.executeQuery()) {
				assertThat(r.next()).as(sql).isTrue();
				return r.getObject(1, UUID.class);
			}
		}
	}

	/** 익명이 읽을 수 있는 게시판(public 이 거짓이면 아무 권한도 주지 않는다). */
	static UUID board(String slug, boolean anonymousRead) throws SQLException {
		UUID id = uuid("INSERT INTO boards (slug, name) VALUES (?, ?) RETURNING id", slug, "게시판 " + slug);
		if (anonymousRead) {
			f.sql("INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT r.id, p.id, ? FROM roles r, permissions p "
					+ "WHERE r.key = 'anonymous' AND p.key = 'post.read'", id);
		}
		return id;
	}

	static UUID post(UUID board, String title, String status, boolean secret, int minutesAgo) throws SQLException {
		UUID author = f.user("home" + SEQ.incrementAndGet() + "@ondolith.test");
		return uuid("INSERT INTO posts (board_id, author_id, title, body, body_html, status, is_secret, created_at) "
				+ "VALUES (?, ?, ?, 'b', '<p>b</p>', ?, ?, now() - ? * interval '1 minute') RETURNING id", board, author, title,
				status, secret, minutesAgo);
	}

	static JsonNode home(TestHttp http) throws Exception {
		HttpResponse<String> r = http.get("/api/home");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return json.readTree(r.body());
	}

	static List<String> titles(JsonNode home) {
		List<String> out = new ArrayList<>();
		home.get("posts").forEach(p -> out.add(p.get("title").asString()));
		return out;
	}

	static HttpResponse<String> saveHome(TestHttp http, String homePage) throws Exception {
		return http.post("/api/admin/settings", json.writeValueAsString(Map.of("name", "홈 시험", "home_page", homePage)));
	}

	static TestHttp operator() throws Exception {
		String email = "homeop" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, "operator");
		return f.loginAs(email);
	}

	@Test
	void 아무것도_없으면_빈_응답이다() throws Exception {
		JsonNode h = home(f.http());
		assertThat(h.get("page").isNull()).isTrue();
		assertThat(h.get("posts")).isEmpty();
		assertThat(h.get("products")).isEmpty();
	}

	@Test
	void 발행한_페이지를_지정하면_소개로_온다() throws Exception {
		f.sql("INSERT INTO pages (slug, title, body_html, status) VALUES ('intro', '소개글', '<p>안녕</p><script>x()</script>', 'published')");
		f.sql("INSERT INTO settings (key, value) VALUES ('site.home_page', 'intro')");
		JsonNode page = home(f.http()).get("page");
		assertThat(page.get("slug").asString()).isEqualTo("intro");
		assertThat(page.get("title").asString()).isEqualTo("소개글");
		assertThat(page.get("body_html").asString()).contains("안녕").doesNotContain("<script");
		assertThat(page.get("template").asString()).isEqualTo("default");
	}

	@Test
	void 지정한_페이지가_초안이_되거나_지워지면_소개만_사라진다() throws Exception {
		f.sql("INSERT INTO pages (slug, title, body_html, status) VALUES ('intro', '소개글', '<p>안녕</p>', 'draft')");
		f.sql("INSERT INTO settings (key, value) VALUES ('site.home_page', 'intro')");
		assertThat(home(f.http()).get("page").isNull()).isTrue();
		f.sql("DELETE FROM pages");
		assertThat(home(f.http()).get("page").isNull()).isTrue();
	}

	@Test
	void 글은_익명이_읽을_수_있는_공개_글만_최신순_여섯_개다() throws Exception {
		UUID open = board("home-open", true);
		UUID closed = board("home-closed", false);
		for (int i = 1; i <= 7; i++) {
			post(open, "공개" + i, "published", false, i);
		}
		post(open, "숨김글", "hidden", false, 0);
		post(open, "비밀글", "published", true, 0);
		post(closed, "비공개게시판글", "published", false, 0);
		JsonNode h = home(f.http());
		assertThat(titles(h)).containsExactly("공개1", "공개2", "공개3", "공개4", "공개5", "공개6");
		JsonNode first = h.get("posts").get(0);
		assertThat(first.get("board_slug").asString()).isEqualTo("home-open");
		assertThat(first.get("board_name").asString()).isEqualTo("게시판 home-open");
		assertThat(first.get("id").asString()).isNotBlank();
		assertThat(first.get("created_at").asString()).isNotBlank();
		assertThat(h.get("products")).isEmpty();
	}

	@Test
	void 로그인한_사람에게도_같은_본문이다() throws Exception {
		UUID open = board("home-open", true);
		UUID closed = board("home-closed", false);
		post(open, "공개", "published", false, 1);
		post(closed, "비공개게시판글", "published", false, 0);
		HttpResponse<String> anon = f.http().get("/api/home");
		HttpResponse<String> admin = operator().get("/api/home");
		assertThat(admin.body()).isEqualTo(anon.body());
	}

	@Test
	void 설정은_발행한_페이지의_슬러그만_받고_빈_글자는_지운다() throws Exception {
		f.sql("INSERT INTO pages (slug, title, body_html, status) VALUES ('intro', '소개글', '<p>a</p>', 'published')");
		f.sql("INSERT INTO pages (slug, title, body_html, status) VALUES ('draft-one', '초안', '<p>a</p>', 'draft')");
		TestHttp op = operator();
		assertThat(saveHome(op, "intro").statusCode()).isEqualTo(204);
		assertThat(home(f.http()).get("page").get("slug").asString()).isEqualTo("intro");
		for (String bad : List.of("draft-one", "nope", "Bad Slug", "../x")) {
			HttpResponse<String> r = saveHome(op, bad);
			assertThat(r.statusCode()).as(bad + " " + r.body()).isEqualTo(422);
			assertThat(json.readTree(r.body()).get("errors").get("home_page").asString()).isNotBlank();
		}
		assertThat(home(f.http()).get("page").get("slug").asString()).isEqualTo("intro");
		assertThat(saveHome(op, "").statusCode()).isEqualTo(204);
		assertThat(home(f.http()).get("page").isNull()).isTrue();
	}

	@Test
	void 설정을_보내지_않으면_홈_지정이_그대로다() throws Exception {
		f.sql("INSERT INTO pages (slug, title, body_html, status) VALUES ('intro', '소개글', '<p>a</p>', 'published')");
		f.sql("INSERT INTO settings (key, value) VALUES ('site.home_page', 'intro')");
		HttpResponse<String> r = operator().post("/api/admin/settings", json.writeValueAsString(Map.of("name", "홈 시험")));
		assertThat(r.statusCode()).isEqualTo(204);
		assertThat(home(f.http()).get("page").get("slug").asString()).isEqualTo("intro");
	}

	@Test
	void 권한이_없으면_홈_지정을_못_한다() throws Exception {
		f.sql("INSERT INTO pages (slug, title, body_html, status) VALUES ('intro', '소개글', '<p>a</p>', 'published')");
		String email = "homemember" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email);
		assertThat(saveHome(f.loginAs(email), "intro").statusCode()).isEqualTo(403);
		assertThat(home(f.http()).get("page").isNull()).isTrue();
	}
}
