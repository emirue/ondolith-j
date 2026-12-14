package dev.ondolithj.admin;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-101 대시보드 최근 글(3-J 스펙 PJ-5, P3J-5·6 API 몫). 요청자 열 대조는 BoardReadMatrixTest 가 하고, 여기서는 「최신 다섯」의 차례와
 * 질의 수를 이 클래스만의 고정 데이터로 본다.
 */
class DashboardApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	/** 다른 시험의 글(now())보다 늦게 둔다 — 「최신」이 이 시험의 글로만 정해진다. */
	static final OffsetDateTime BASE = OffsetDateTime.parse("2030-01-01T00:00:00Z");

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 질의 수를 세려고 pg_stat_statements 를 올린다(ProductsApiTest 와 같다)
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		f.start(false);
		f.sql("CREATE EXTENSION pg_stat_statements");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	static TestHttp login(String... roles) throws Exception {
		String email = "dash" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, roles);
		return f.loginAs(email);
	}

	static UUID board() throws SQLException {
		return UUID.fromString(one("INSERT INTO boards (slug, name) VALUES (?, '시험') RETURNING id", "p3j-dash-" + SEQ.incrementAndGet()));
	}

	/** 글 하나. 시각은 BASE + minutes 분. */
	static UUID post(UUID board, UUID author, String status, boolean secret, int minutes) throws SQLException {
		return UUID.fromString(one("INSERT INTO posts (board_id, author_id, title, body, body_html, status, is_secret, created_at) "
				+ "VALUES (?, ?, ?, 'a', '<p>a</p>', ?, ?, ?) RETURNING id", board, author, "대시보드 " + SEQ.incrementAndGet(), status,
				secret, BASE.plusMinutes(minutes)));
	}

	static JsonNode posts(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return json.readTree(r.body()).get("posts");
	}

	/** 앱이 보낸 질의 중 like 에 맞는 것의 수(ProductsApiTest.reads 와 같다). */
	static long reads(String like) throws SQLException {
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

	/**
	 * 요청자는 admin.access(전역)와 게시판 a 의 post.read 만 가진 시험 역할이다 — 편집자는 시드가 post.read·post.read_secret 을 전역으로
	 * 준다(Expect.java:45-48). 빠져야 할 글(숨김·지움·못 읽는 게시판·남의 비밀글)은 최신 다섯 안쪽 시각에 두고, 남의 비밀글이 가장 늦다.
	 */
	@Test
	void P3J_5_일곱_글_가운데_최신_다섯이_created_at_id_내림차순_숨김_지움_남의_비밀_못_읽는_게시판은_빠진다() throws Exception {
		UUID a = board();
		UUID b = board();
		f.sql("INSERT INTO roles (key, name) VALUES ('probe_dash', '시험')");
		f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
				+ "WHERE r.key = 'probe_dash' AND p.key = 'admin.access'");
		f.sql("INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT r.id, p.id, ? FROM roles r, permissions p "
				+ "WHERE r.key = 'probe_dash' AND p.key = 'post.read'", a);
		TestHttp requester = login("probe_dash");
		UUID writer = f.user("dash-writer" + SEQ.incrementAndGet() + "@ondolith.test");
		f.sql("UPDATE users SET display_name = '글쓴이' WHERE id = ?", writer);
		UUID gone = f.user("dash-gone" + SEQ.incrementAndGet() + "@ondolith.test");
		post(a, writer, "published", false, 1);
		post(a, writer, "published", false, 2);
		UUID v3 = post(a, gone, "published", false, 3);
		UUID v4 = post(a, writer, "published", false, 4);
		post(a, writer, "hidden", false, 5);
		UUID v5 = post(a, writer, "published", false, 6);
		post(b, writer, "published", false, 7);
		UUID v6 = post(a, writer, "published", false, 8);
		UUID v7 = post(a, writer, "published", false, 8);
		UUID deleted = post(a, writer, "published", false, 9);
		post(a, writer, "published", true, 10);
		f.sql("DELETE FROM posts WHERE id = ?", deleted);
		f.sql("DELETE FROM users WHERE id = ?", gone);
		// 같은 시각은 id 내림차순이다. uuid 의 차례는 바이트 차례 = 소문자 16진 글자 차례다
		String first = v6.toString().compareTo(v7.toString()) > 0 ? v6.toString() : v7.toString();
		String second = first.equals(v6.toString()) ? v7.toString() : v6.toString();
		JsonNode posts = posts(requester.get("/api/admin/dashboard"));
		List<String> ids = new ArrayList<>();
		posts.forEach(p -> ids.add(p.get("id").asString()));
		assertThat(ids).containsExactly(first, second, v5.toString(), v4.toString(), v3.toString());
		JsonNode top = posts.get(0);
		assertThat(top.get("board_slug").asString()).isEqualTo(one("SELECT slug FROM boards WHERE id = ?", a));
		assertThat(top.get("title").asString()).isEqualTo(one("SELECT title FROM posts WHERE id = ?::uuid", first));
		assertThat(top.get("author_name").asString()).isEqualTo("글쓴이");
		assertThat(OffsetDateTime.parse(top.get("created_at").asString()).toInstant()).isEqualTo(BASE.plusMinutes(8).toInstant());
		assertThat(posts.get(4).get("author_name").isNull()).as(posts.toString()).isTrue();
	}

	@Test
	void P3J_5_질의는_글_게시판_수와_무관하게_하나() throws Exception {
		TestHttp admin = login("admin");
		UUID b = board();
		for (int i = 0; i < 2; i++) {
			post(b, null, "published", false, 100 + i);
		}
		long before = reads("%FROM posts p JOIN bd%");
		assertThat(posts(admin.get("/api/admin/dashboard")).size()).isLessThanOrEqualTo(5);
		assertThat(reads("%FROM posts p JOIN bd%") - before).isEqualTo(1);
		for (int i = 0; i < 28; i++) {
			post(i % 2 == 0 ? board() : b, null, "published", false, 200 + i);
		}
		before = reads("%FROM posts p JOIN bd%");
		assertThat(posts(admin.get("/api/admin/dashboard")).size()).isEqualTo(5);
		assertThat(reads("%FROM posts p JOIN bd%") - before).isEqualTo(1);
	}

	@Test
	void P3J_5_admin_access_없으면_403_익명_401() throws Exception {
		assertThat(f.http().get("/api/admin/dashboard").statusCode()).isEqualTo(401);
		assertThat(login().get("/api/admin/dashboard").statusCode()).isEqualTo(403);
	}

	/** 주문 위젯은 화면이 기존 주문 목록을 부른다(PJ-6) — 대시보드 API 는 주문을 읽지 않는다. 소스 경로는 BoardReadMatrixTest 와 같은 꼴. */
	@Test
	void P3J_6_대시보드_API_소스에_orders_가_없다() throws Exception {
		assertThat(Files.readString(Path.of("src/main/java/dev/ondolithj/admin/AdminController.java"))).doesNotContain("orders");
	}
}
