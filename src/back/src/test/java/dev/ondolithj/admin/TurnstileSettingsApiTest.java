package dev.ondolithj.admin;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-201 의 Turnstile 키(6-G, 원문 19-screen-io A-201 「Turnstile 사이트 키·비밀 키」). 저장은 재인증 → 최고 관리자 → 칸 → 한 트랜잭션(설정과 작업 로그, 요약은
 * 키 이름뿐) — 소셜 설정과 같은 차례다. 비밀 키는 봉인하고 다시 내보내지 않으며 빈 칸은 그대로다. 키는 누가 봐도 가짜다.
 */
class TurnstileSettingsApiTest {

	static final String REAUTH = "urn:ondolithj:problem:reauth-required";

	static final String SITE_KEY = "0x-fake-site-key-a1";

	static final String SECRET = "fake-turnstile-secret-9e0";

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper JSON = JsonMapper.builder().build();

	static AuthFixture f;

	record Who(UUID id, TestHttp http) {
	}

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().start(false);
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@AfterEach
	void clean() throws SQLException {
		f.sql("DELETE FROM settings WHERE key LIKE 'turnstile.%'");
	}

	static Who as(String role) throws Exception {
		String email = "turnstileset" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = f.user(email, role);
		return new Who(id, f.loginAs(email));
	}

	static HttpResponse<String> save(TestHttp http, Object... kv) throws Exception {
		Map<String, Object> body = new HashMap<>();
		for (int i = 0; i < kv.length; i += 2) {
			body.put((String) kv[i], kv[i + 1]);
		}
		return http.post("/api/admin/turnstile", JSON.writeValueAsString(body));
	}

	static JsonNode view(TestHttp http) throws Exception {
		HttpResponse<String> r = http.get("/api/admin/turnstile");
		assertThat(r.statusCode()).isEqualTo(200);
		return JSON.readTree(r.body());
	}

	/** 공개 /api/site 의 사이트 키(꺼져 있으면 null). */
	static JsonNode published() throws Exception {
		return JSON.readTree(f.http().get("/api/site").body()).get("turnstile_site_key");
	}

	static Map<String, String> stored() throws SQLException {
		Map<String, String> out = new HashMap<>();
		try (Connection c = f.db(); ResultSet r = c.createStatement().executeQuery("SELECT key, value FROM settings WHERE key LIKE 'turnstile.%'")) {
			while (r.next()) {
				out.put(r.getString(1), r.getString(2));
			}
		}
		return out;
	}

	static List<String> logs(UUID actor) throws SQLException {
		List<String> out = new ArrayList<>();
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT action || ' ' || coalesce(summary, '') FROM operation_logs "
						+ "WHERE actor_user_id = ? AND action LIKE 'settings.%' ORDER BY created_at, id")) {
			s.setObject(1, actor);
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					out.add(r.getString(1));
				}
			}
		}
		return out;
	}

	@Test
	void 저장하면_비밀_키를_봉인하고_다시_보이지_않으며_작업_로그에는_키_이름만_남는다() throws Exception {
		Who admin = as("admin");
		JsonNode before = view(admin.http());
		assertThat(before.get("site_key").asString()).isEmpty();
		assertThat(before.get("secret_set").asBoolean()).isFalse();
		assertThat(before.get("can_manage").asBoolean()).isTrue();
		assertThat(published().isNull()).isTrue();
		assertThat(save(admin.http(), "site_key", SITE_KEY, "secret_key", SECRET).statusCode()).isEqualTo(204);
		assertThat(stored().get("turnstile.secret_key")).startsWith("v1:").doesNotContain(SECRET);
		assertThat(stored()).containsEntry("turnstile.site_key", SITE_KEY);
		HttpResponse<String> r = admin.http().get("/api/admin/turnstile");
		assertThat(r.body()).doesNotContain(SECRET);
		JsonNode after = JSON.readTree(r.body());
		assertThat(after.get("site_key").asString()).isEqualTo(SITE_KEY);
		assertThat(after.get("secret_set").asBoolean()).isTrue();
		assertThat(after.get("secret_unreadable").asBoolean()).isFalse();
		assertThat(published().asString()).isEqualTo(SITE_KEY);
		assertThat(logs(admin.id())).containsExactly("settings.update turnstile.site_key,turnstile.secret_key");
		assertThat(logs(admin.id()).toString()).doesNotContain(SECRET).doesNotContain(SITE_KEY);
	}

	@Test
	void 빈_비밀_키는_그대로_두고_사이트_키를_비우면_꺼진다() throws Exception {
		Who admin = as("admin");
		save(admin.http(), "site_key", SITE_KEY, "secret_key", SECRET);
		String sealed = stored().get("turnstile.secret_key");
		assertThat(save(admin.http(), "site_key", " " + SITE_KEY + " ", "secret_key", "").statusCode()).isEqualTo(204);
		assertThat(stored()).containsEntry("turnstile.secret_key", sealed).containsEntry("turnstile.site_key", SITE_KEY);
		assertThat(save(admin.http(), "site_key", "").statusCode()).isEqualTo(204);
		assertThat(stored()).containsEntry("turnstile.secret_key", sealed).doesNotContainKey("turnstile.site_key");
		assertThat(published().isNull()).isTrue();
		assertThat(view(admin.http()).get("secret_set").asBoolean()).isTrue();
	}

	@Test
	void 사이트_키만_있으면_꺼져_있어_공개하지_않는다() throws Exception {
		Who admin = as("admin");
		assertThat(save(admin.http(), "site_key", SITE_KEY).statusCode()).isEqualTo(204);
		assertThat(published().isNull()).isTrue();
		assertThat(save(admin.http(), "site_key", SITE_KEY, "secret_key", SECRET).statusCode()).isEqualTo(204);
		assertThat(published().asString()).isEqualTo(SITE_KEY);
	}

	@Test
	void 꼴이_틀린_키는_422_이고_저장하지_않는다() throws Exception {
		Who admin = as("admin");
		for (String bad : List.of("has space", "a".repeat(201), "줄\n바꿈", "<script>")) {
			HttpResponse<String> r = save(admin.http(), "site_key", bad, "secret_key", bad.equals("<script>") ? SECRET : bad);
			assertThat(r.statusCode()).as(bad).isEqualTo(422);
			assertThat(JSON.readTree(r.body()).at("/errors/site_key").isString()).as(bad).isTrue();
			if (!bad.equals("<script>")) {
				assertThat(JSON.readTree(r.body()).at("/errors/secret_key").isString()).as(bad).isTrue();
			}
		}
		assertThat(save(admin.http(), "site_key", "a".repeat(200), "secret_key", "b".repeat(200)).statusCode()).isEqualTo(204);
		f.sql("DELETE FROM settings WHERE key LIKE 'turnstile.%'");
		assertThat(stored()).isEmpty();
	}

	@Test
	void 열_수_없는_비밀_키는_표시하고_켜진_채로_둔다() throws Exception {
		Who admin = as("admin");
		f.sql("INSERT INTO settings (key, value) VALUES ('turnstile.site_key', ?), ('turnstile.secret_key', 'v1:broken')", SITE_KEY);
		JsonNode v = view(admin.http());
		assertThat(v.get("secret_set").asBoolean()).isTrue();
		assertThat(v.get("secret_unreadable").asBoolean()).isTrue();
		// 닫힌 쪽: 위젯은 나오고 서버가 502 로 막는다(원문 GAP-35 — 못 열면 꺼진 채로 돌지 않는다)
		assertThat(published().asString()).isEqualTo(SITE_KEY);
	}

	@Test
	void 저장은_재인증과_최고_관리자가_필요하다() throws Exception {
		Who admin = as("admin");
		f.reauthAt(admin.http(), null);
		HttpResponse<String> r = save(admin.http(), "site_key", SITE_KEY, "secret_key", SECRET);
		assertThat(r.statusCode()).isEqualTo(403);
		assertThat(JSON.readTree(r.body()).get("type").asString()).isEqualTo(REAUTH);
		Who op = as("operator");
		assertThat(view(op.http()).get("can_manage").asBoolean()).isFalse();
		r = save(op.http(), "site_key", SITE_KEY, "secret_key", SECRET);
		assertThat(r.statusCode()).isEqualTo(403);
		assertThat(JSON.readTree(r.body()).get("detail").asString()).isEqualTo("저장은 「관리자」 역할만 할 수 있습니다.");
		assertThat(logs(op.id())).containsExactly("settings.denied settings.update superuser_only");
		Who editor = as("editor");
		assertThat(editor.http().get("/api/admin/turnstile").statusCode()).isEqualTo(403);
		assertThat(stored()).isEmpty();
	}
}
