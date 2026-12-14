package dev.ondolithj.admin;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import dev.ondolithj.commerce.payment.RefundFixture;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-402 삭제(3-J 스펙 PJ-2, P3J-1~3). operation_logs 는 비울 수 없으니 시험마다 새 계정으로 센다. 주문은 SQL 행으로만 만든다(돈을 쓰지
 * 않는다). 마지막 관리자 갈래는 경쟁에서만 닿아 LastAdminTest 에 있다.
 */
class UserDeleteApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().start(false);
		// superuser 가 아니면서 삭제를 부를 수 있는 시험 역할(R6). 한 번만 넣는다 — key 는 UNIQUE 다
		f.sql("INSERT INTO roles (key, name) VALUES ('probe_delete', '시험')");
		f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
				+ "WHERE r.key = 'probe_delete' AND p.key IN ('admin.access', 'user.delete')");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	static String email() {
		return "del" + SEQ.incrementAndGet() + "@ondolith.test";
	}

	record Login(UUID id, TestHttp http) {
	}

	static Login login(String... roles) throws Exception {
		String email = email();
		UUID id = f.user(email, roles);
		return new Login(id, f.loginAs(email));
	}

	static HttpResponse<String> delete(TestHttp http, Object id) throws Exception {
		return http.post("/api/admin/users/" + id + "/delete", "");
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	/** 회원(역할 member)과 장바구니 줄 하나·재설정 토큰·확인 토큰. */
	static UUID member(String email) throws SQLException {
		UUID m = f.user(email, "member");
		UUID p = ProductsApiTest.product(f, "p3j-" + SEQ.incrementAndGet(), 1000, true);
		f.sql("INSERT INTO carts (user_id) VALUES (?)", m);
		f.sql("INSERT INTO cart_items (cart_id, variant_id, quantity) SELECT c.id, v.id, 1 FROM carts c, product_variants v "
				+ "WHERE c.user_id = ? AND v.product_id = ?", m, p);
		for (String table : List.of("password_reset_tokens", "email_verification_tokens")) {
			f.sql("INSERT INTO " + table + " (user_id, token_hash, expires_at) "
					+ "VALUES (?, sha256(gen_random_uuid()::text::bytea), now() + interval '1 hour')", m);
		}
		return m;
	}

	/** 그 회원의 행 수 `users|user_roles|carts|cart_items|재설정 토큰|확인 토큰|orders`. */
	static String rows(UUID m) throws SQLException {
		return one("SELECT concat_ws('|', (SELECT count(*) FROM users WHERE id = ?), (SELECT count(*) FROM user_roles WHERE user_id = ?), "
				+ "(SELECT count(*) FROM carts WHERE user_id = ?), "
				+ "(SELECT count(*) FROM cart_items i JOIN carts c ON c.id = i.cart_id WHERE c.user_id = ?), "
				+ "(SELECT count(*) FROM password_reset_tokens WHERE user_id = ?), "
				+ "(SELECT count(*) FROM email_verification_tokens WHERE user_id = ?), (SELECT count(*) FROM orders WHERE user_id = ?))",
				m, m, m, m, m, m, m);
	}

	/** 요청자의 작업 로그 `action|target_id|summary`(로그인 행 빼고, 시각 순, 쉼표로 잇는다). */
	static String logs(UUID actor) throws SQLException {
		return one("SELECT coalesce(string_agg(action || '|' || coalesce(target_id, '') || '|' || summary, ',' ORDER BY created_at, id), '') "
				+ "FROM operation_logs WHERE actor_user_id = ? AND action <> 'auth.login'", actor);
	}

	static String total() throws SQLException {
		return one("SELECT count(*) FROM operation_logs");
	}

	@Test
	void P3J_1_payment_failed_주문이_있는_회원_삭제는_409_이고_사용자_주문_역할_장바구니_토큰_둘이_그대로() throws Exception {
		ordered("payment_failed");
	}

	@Test
	void P3J_1_cancelled_주문도_409() throws Exception {
		ordered("cancelled");
	}

	/** 상태와 무관하게 주문 한 건이면 DB 의 RESTRICT 가 막는다 — 문장 통째 롤백이라 CASCADE 자식도 그대로다. 기록하지 않는다. */
	static void ordered(String status) throws Exception {
		Login admin = login("admin");
		UUID m = member(email());
		RefundFixture.placed(f, status, m, false, 0, new RefundFixture.Line(1000, 1, 0));
		String before = rows(m);
		assertThat(before).isEqualTo("1|1|1|1|1|1|1");
		String logs = total();
		UserStatusTest.refused(delete(admin.http(), m), 409, UsersController.ORDERED);
		assertThat(rows(m)).isEqualTo(before);
		assertThat(total()).isEqualTo(logs);
	}

	@Test
	void P3J_2_주문_없는_회원을_지우면_글_댓글은_작성자_NULL_로_남고_자식_행은_0_작업_로그는_actor_NULL_이메일_그대로() throws Exception {
		Login admin = login("admin");
		String email = email();
		UUID m = member(email);
		f.sql("UPDATE users SET display_name = '지울 회원' WHERE id = ?", m);
		String slug = "p3j-del-" + SEQ.incrementAndGet();
		UUID b = UUID.fromString(one("INSERT INTO boards (slug, name) VALUES (?, '시험') RETURNING id", slug));
		f.sql("INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT r.id, p.id, ? FROM roles r, permissions p "
				+ "WHERE r.key = 'anonymous' AND p.key = 'post.read'", b);
		UUID post = UUID.fromString(one("INSERT INTO posts (board_id, author_id, title, body, body_html) "
				+ "VALUES (?, ?, '남는 글', 'a', '<p>a</p>') RETURNING id", b, m));
		f.sql("INSERT INTO comments (post_id, author_id, body) VALUES (?, ?, '남는 댓글')", post, m);
		f.sql("INSERT INTO comments (post_id, author_id, body, deleted_at) VALUES (?, ?, '', now())", post, m);
		UUID media = UUID.randomUUID();
		f.sql("INSERT INTO media (id, stored_path, mime_type, width, height, byte_size, uploader_id) "
				+ "VALUES (?, ?, 'image/jpeg', 1, 1, 1, ?)", media, "media/2026/12/" + media, m);
		String view = "/api/boards/" + slug + "/posts/" + post;
		assertThat(json.readTree(f.http().get(view).body()).get("author_name").asString()).isEqualTo("지울 회원");
		// P-109 작업 로그 행. 이 세션은 새 ID 로 이어지고, 삭제 뒤 401 을 볼 세션이다
		TestHttp mine = f.loginAs(email);
		assertThat(mine.post("/api/me/password", json.writeValueAsString(Map.of("current_password", AuthFixture.PASSWORD,
				"new_password", "p3j-new-pass-5e2a-not-real"))).statusCode()).isEqualTo(204);
		assertThat(json.readTree(mine.get("/api/me").body()).get("user").isObject()).isTrue();
		assertThat(one("SELECT count(*) FROM operation_logs WHERE action = 'auth.password_change' AND actor_user_id = ?", m))
			.isEqualTo("1");

		assertThat(delete(admin.http(), m).statusCode()).isEqualTo(204);

		assertThat(rows(m)).isEqualTo("0|0|0|0|0|0|0");
		assertThat(one("SELECT count(*) FROM posts WHERE id = ? AND author_id IS NULL AND title = '남는 글' AND body = 'a'", post))
			.isEqualTo("1");
		assertThat(one("SELECT count(*) FROM comments WHERE post_id = ? AND author_id IS NULL", post)).isEqualTo("2");
		assertThat(one("SELECT string_agg(body, ',' ORDER BY body) FROM comments WHERE post_id = ?", post)).isEqualTo(",남는 댓글");
		assertThat(json.readTree(f.http().get(view).body()).get("author_name").isNull()).isTrue();
		assertThat(one("SELECT count(*) FROM media WHERE id = ? AND uploader_id IS NULL", media)).isEqualTo("1");
		assertThat(one("SELECT count(*) FROM operation_logs WHERE action = 'auth.password_change' AND target_id = ? "
				+ "AND actor_user_id IS NULL AND actor_email = ?", m.toString(), email)).isEqualTo("1");
		assertThat(logs(admin.id())).isEqualTo("user.delete|" + m + "|");
		assertThat(mine.post("/api/me/display-name", "{\"display_name\": \"되살림\"}").statusCode()).isEqualTo(401);
	}

	/** 검토 I-1: 삭제와 그 기록은 한 트랜잭션이다 — 누가 지웠는지는 그 행 하나뿐이다. */
	@Test
	void P3J_2_작업_로그_기록이_실패하면_500_이고_users_행이_그대로() throws Exception {
		Login admin = login("admin");
		UUID m = f.user(email());
		f.sql("CREATE FUNCTION p3j_dfail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'p3j'; END $$");
		try {
			f.sql("CREATE TRIGGER p3j_dfail BEFORE INSERT ON operation_logs FOR EACH ROW WHEN (NEW.action = 'user.delete') "
					+ "EXECUTE FUNCTION p3j_dfail()");
			HttpResponse<String> r = delete(admin.http(), m);
			assertThat(r.statusCode()).as(r.body()).isEqualTo(500);
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS p3j_dfail ON operation_logs");
			f.sql("DROP FUNCTION IF EXISTS p3j_dfail()");
		}
		assertThat(one("SELECT count(*) FROM users WHERE id = ?", m)).isEqualTo("1");
	}

	@Test
	void P3J_3_권한_재인증_자기_계정_R6_없는_사용자_꼴_틀린_id() throws Exception {
		UUID t = f.user(email());
		// user.delete 가 없으면 처리기 전에 403 — 남기지 않는다
		Login op = login("operator");
		assertThat(delete(op.http(), t).statusCode()).isEqualTo(403);
		assertThat(logs(op.id())).isEmpty();

		// 창이 닫히면 재인증 403 — 바꾸지도 남기지도 않는다
		Login admin = login("admin");
		f.reauthAt(admin.http(), null);
		UserStatusTest.reauthRequired(delete(admin.http(), t));
		assertThat(logs(admin.id())).isEmpty();

		Login self = login("admin");
		UserStatusTest.refused(delete(self.http(), self.id()), 403, "자기 계정에는 이 작업을 할 수 없습니다");
		assertThat(logs(self.id())).isEqualTo("user.denied|" + self.id() + "|user.delete self");

		Login probe = login("probe_delete");
		UUID holder = f.user(email(), "admin");
		UserStatusTest.refused(delete(probe.http(), holder), 403, "권한이 없습니다");
		assertThat(logs(probe.id())).isEqualTo("user.denied|" + holder + "|user.delete r6");

		assertThat(delete(self.http(), UUID.randomUUID()).statusCode()).isEqualTo(404);
		assertThat(delete(self.http(), "not-a-uuid").statusCode()).isEqualTo(404);
		assertThat(one("SELECT count(*) FROM users WHERE id IN (?, ?, ?)", t, self.id(), holder)).isEqualTo("3");
	}
}
