package dev.ondolithj.account;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 회원 프로필 항목(Phase 2 스펙 8절, FR-215): A-406 정의 API, 공개 정의, A-402 상세의 값, 내 정보 항목(/api/me/fields). user_fields 는 전역 표라 시험마다 지우고 회원 값도 되돌린다
 * (계획 Global Constraints). 작업 로그는 지울 수 없어 요청자를 시험마다 새로 만든다.
 */
class UserFieldsApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static final String PATH = "/api/admin/user-fields";

	static final String NOT_FOUND = "회원 항목을 찾을 수 없습니다";

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		f.pg.withCommand("postgres", "-c", "fsync=off");
		// 앱 연결의 잠금 대기에 상한을 둔다 — 잠금이 잘못되면 멈추지 않고 실패한다(BoardFieldsApiTest 와 같다)
		f.start(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@AfterEach
	void clean() throws SQLException {
		f.sql("DELETE FROM user_fields");
		f.sql("UPDATE users SET custom_fields = '{}' WHERE custom_fields <> '{}'");
	}

	/** 정의 행을 SQL 로 넣는다(다른 시험 클래스도 쓴다 — 클래스마다 컨테이너가 따로라 fixture 를 받는다). */
	static UUID field(AuthFixture f, String key, String type, boolean required, int sortOrder, String... options)
			throws SQLException {
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("INSERT INTO user_fields (key, label, field_type, is_required, options, "
						+ "sort_order) VALUES (?, ?, ?, ?, CAST(? AS jsonb), ?) RETURNING id")) {
			s.setString(1, key);
			s.setString(2, "항목 " + key);
			s.setString(3, type);
			s.setBoolean(4, required);
			s.setString(5, json.writeValueAsString(List.of(options)));
			s.setInt(6, sortOrder);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getObject(1, UUID.class);
			}
		}
	}

	static void values(AuthFixture f, UUID user, String values) throws SQLException {
		f.sql("UPDATE users SET custom_fields = CAST(? AS jsonb) WHERE id = ?", values, user);
	}

	record Login(UUID id, TestHttp http) {
	}

	static Login login(String... roles) throws Exception {
		String email = "uf" + SEQ.incrementAndGet() + "@ondolith.test";
		UUID id = f.user(email, roles);
		return new Login(id, f.loginAs(email));
	}

	static List<String> strings(String sql, Object... params) throws SQLException {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			List<String> out = new ArrayList<>();
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					out.add(r.getString(1));
				}
			}
			return out;
		}
	}

	static long count() throws SQLException {
		return Long.parseLong(strings("SELECT count(*) FROM user_fields").getFirst());
	}

	/** 맞는 정의 본문. 칸을 바꾸려면 with 로 덮는다(null 도 넣을 수 있다). */
	static Map<String, Object> def(String key, String type, String... options) {
		Map<String, Object> b = new LinkedHashMap<>();
		b.put("key", key);
		b.put("label", "지역");
		b.put("type", type);
		b.put("required", false);
		b.put("options", List.of(options));
		b.put("sort_order", 0);
		return b;
	}

	static Map<String, Object> with(Map<String, Object> base, String key, Object value) {
		Map<String, Object> b = new LinkedHashMap<>(base);
		b.put(key, value);
		return b;
	}

	static HttpResponse<String> create(TestHttp http, Map<String, Object> body) throws Exception {
		return http.post(PATH, json.writeValueAsString(body));
	}

	static HttpResponse<String> update(TestHttp http, Object id, Map<String, Object> body) throws Exception {
		return http.post(PATH + "/" + id, json.writeValueAsString(body));
	}

	static HttpResponse<String> delete(TestHttp http, Object id) throws Exception {
		return http.post(PATH + "/" + id + "/delete", "");
	}

	static UUID created(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(201);
		return UUID.fromString(json.readTree(r.body()).get("id").asString());
	}

	static void refused(HttpResponse<String> r, int status, String detail) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(status);
		assertThat(json.readTree(r.body()).get("detail").asString()).isEqualTo(detail);
	}

	static void fieldError(HttpResponse<String> r, String field, String message) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(422);
		assertThat(json.readTree(r.body()).at("/errors/" + field).asString()).as("%s", r.body()).isEqualTo(message);
	}

	static List<String> names(JsonNode node) {
		List<String> out = new ArrayList<>();
		node.properties().forEach(e -> out.add(e.getKey()));
		return out;
	}

	/** 요청자의 작업 로그 행 `action|target_type|target_id|summary`, 시각 순(로그인은 뺀다). */
	static List<String> logs(UUID actor) throws SQLException {
		return strings("SELECT action || '|' || target_type || '|' || coalesce(target_id, '') || '|' || summary FROM operation_logs "
				+ "WHERE actor_user_id = ? AND action <> 'auth.login' ORDER BY created_at, id", actor);
	}

	// --- A-406 정의 ---

	@Test
	void P2G_2_예약_키_여덟과_키_꼴_타입_라벨_선택지_순서_검사는_422_이고_행이_없다() throws Exception {
		TestHttp h = login("admin").http();
		Map<String, Object> ok = def("region", "select", "서울");
		for (String key : List.of("id", "email", "password", "display_name", "is_active", "is_admin", "email_verified_at",
				"custom_fields")) {
			fieldError(create(h, with(ok, "key", key)), "key", "쓸 수 없는 키입니다");
		}
		fieldError(create(h, with(ok, "key", "a-b")), "key", "소문자로 시작하는 소문자·숫자·밑줄 32자 이하");
		Map<String, Object> missing = def("region", "text");
		missing.remove("type");
		fieldError(create(h, missing), "type", "알 수 없는 타입입니다");
		fieldError(create(h, with(ok, "type", "color")), "type", "알 수 없는 타입입니다");
		fieldError(create(h, with(ok, "options", List.of())), "options", "선택지를 1~50개 넣으세요");
		fieldError(create(h, def("region", "text", "서울")), "options", "이 타입은 선택지를 받지 않습니다");
		List<String> many = new ArrayList<>();
		for (int i = 0; i < 51; i++) {
			many.add("선택" + i);
		}
		fieldError(create(h, with(ok, "options", many)), "options", "선택지를 1~50개 넣으세요");
		fieldError(create(h, def("region", "select", "가".repeat(101))), "options", "선택지는 1~100자 글자입니다");
		fieldError(create(h, with(ok, "sort_order", 1.5)), "sort_order", "정수로 입력하세요");
		fieldError(create(h, with(ok, "label", "   ")), "label", "필수입니다");
		fieldError(create(h, with(ok, "label", "a\u0000")), "label", "쓸 수 없는 문자가 있습니다");
		assertThat(count()).isZero();
		// 글의 예약 키는 회원 항목에서는 예약이 아니다
		created(create(h, def("title", "text")));
		created(create(h, def("body", "text")));
		assertThat(count()).isEqualTo(2);
	}

	@Test
	void P2G_2_같은_키는_409_이고_수정으로_다른_항목의_키로_바꿔도_409_동시에_만들면_하나만_201() throws Exception {
		TestHttp one = login("admin").http();
		TestHttp two = login("admin").http();
		created(create(one, def("region", "text")));
		refused(create(one, def("region", "number")), 409, "같은 이름의 항목이 있습니다");
		UUID note = created(create(one, def("note", "text")));
		refused(update(one, note, def("region", "text")), 409, "같은 이름의 항목이 있습니다");
		assertThat(strings("SELECT key FROM user_fields WHERE id = ?", note)).containsExactly("note");
		f.sql("DELETE FROM user_fields");
		String body = json.writeValueAsString(def("region", "text"));
		List<HttpResponse<String>> rs = new ArrayList<>();
		try (Connection c = f.db()) {
			c.setAutoCommit(false);
			c.createStatement().execute("LOCK TABLE user_fields IN SHARE MODE");
			CompletableFuture<HttpResponse<String>> a = one.postAsync(PATH, body, Duration.ofSeconds(30));
			CompletableFuture<HttpResponse<String>> z = two.postAsync(PATH, body, Duration.ofSeconds(30));
			f.awaitLockWaiters(2);
			c.commit();
			rs.add(a.get(30, TimeUnit.SECONDS));
			rs.add(z.get(30, TimeUnit.SECONDS));
		}
		assertThat(rs).extracting(HttpResponse::statusCode).containsExactlyInAnyOrder(201, 409);
		for (HttpResponse<String> r : rs) {
			if (r.statusCode() == 409) {
				refused(r, 409, "같은 이름의 항목이 있습니다");
			}
		}
		assertThat(count()).isEqualTo(1);
	}

	/** 스펙 규칙(1~50개 × 1~100자)을 지킨 값도 CHECK 4,096바이트를 넘는다 — DB 위반을 422 로 바꾼다(2-C 해석 5 와 같다). */
	@Test
	void 선택지_50개_한글_100자는_500_이_아니라_422() throws Exception {
		TestHttp h = login("admin").http();
		String[] options = new String[50];
		for (int i = 0; i < 50; i++) {
			options[i] = String.valueOf((char) ('가' + i)).repeat(100);
		}
		fieldError(create(h, def("region", "multiselect", options)), "options", "선택지가 너무 깁니다(4,096바이트 이하)");
		assertThat(count()).isZero();
		UUID id = created(create(h, def("region", "multiselect", "가")));
		fieldError(update(h, id, def("region", "multiselect", options)), "options", "선택지가 너무 깁니다(4,096바이트 이하)");
		assertThat(strings("SELECT options::text FROM user_fields WHERE id = ?", id)).containsExactly("[\"가\"]");
	}

	@Test
	void P2G_4_정의를_지워도_회원_값이_남고_없는_id_의_수정_삭제는_404() throws Exception {
		TestHttp h = login("admin").http();
		UUID id = created(create(h, def("region", "select", "서울", "부산")));
		Login member = login();
		values(f, member.id(), "{\"region\":\"서울\"}");
		assertThat(delete(h, id).statusCode()).isEqualTo(204);
		assertThat(count()).isZero();
		assertThat(strings("SELECT custom_fields::text FROM users WHERE id = ?", member.id()))
			.containsExactly("{\"region\": \"서울\"}");
		refused(update(h, UUID.randomUUID(), def("region", "text")), 404, NOT_FOUND);
		refused(delete(h, UUID.randomUUID()), 404, NOT_FOUND);
		refused(delete(h, id), 404, NOT_FOUND);
		// 없는 항목이 먼저다: 틀린 본문도 404
		refused(update(h, id, def("id", "color")), 404, NOT_FOUND);
		assertThat(update(h, "abc", def("region", "text")).statusCode()).isEqualTo(404);
		assertThat(delete(h, "abc").statusCode()).isEqualTo(404);
	}

	@Test
	void P2G_6_정의_변경_셋이_user_field_행으로_남고_요약은_키뿐이며_라벨_선택지_값이_없다() throws Exception {
		Login admin = login("admin");
		TestHttp h = admin.http();
		Map<String, Object> select = with(def("region", "select", "비밀 선택지"), "label", "비밀 라벨");
		UUID id = created(create(h, select));
		values(f, login().id(), "{\"region\":\"비밀 값\"}");
		assertThat(update(h, id, with(select, "type", "multiselect")).statusCode()).isEqualTo(204);
		assertThat(delete(h, id).statusCode()).isEqualTo(204);
		String t = "|user_field|" + id + "|";
		List<String> logs = logs(admin.id());
		assertThat(logs).containsExactly("user.field_create" + t + "region", "user.field_update" + t + "region",
				"user.field_delete" + t + "region");
		assertThat(String.join("\n", logs)).doesNotContain("비밀");
	}

	@Test
	void A406_은_user_update_가_없으면_403_이고_익명은_401() throws Exception {
		UUID id = created(create(login("admin").http(), def("region", "text")));
		String row = "SELECT row_to_json(f)::text FROM user_fields f WHERE id = ?";
		String before = strings(row, id).getFirst();
		String logCount = "SELECT count(*) FROM operation_logs WHERE action LIKE 'user.field%'";
		String logsBefore = strings(logCount).getFirst();
		// operator 는 user.view 만, editor 는 사용자 권한이 없다
		for (String role : List.of("operator", "editor")) {
			TestHttp h = login(role).http();
			assertThat(h.get(PATH).statusCode()).as(role).isEqualTo(403);
			assertThat(create(h, def("other", "text")).statusCode()).as(role).isEqualTo(403);
			assertThat(update(h, id, def("colour", "number")).statusCode()).as(role).isEqualTo(403);
			assertThat(delete(h, id).statusCode()).as(role).isEqualTo(403);
		}
		TestHttp anon = f.http();
		assertThat(anon.get(PATH).statusCode()).isEqualTo(401);
		assertThat(create(anon, def("other", "text")).statusCode()).isEqualTo(401);
		assertThat(update(anon, id, def("colour", "number")).statusCode()).isEqualTo(401);
		assertThat(delete(anon, id).statusCode()).isEqualTo(401);
		assertThat(count()).isEqualTo(1);
		assertThat(strings(row, id)).containsExactly(before);
		assertThat(strings(logCount)).containsExactly(logsBefore);
	}

	@Test
	void A406_목록은_순서_키_순이고_칸이_정확하다() throws Exception {
		TestHttp h = login("admin").http();
		created(create(h, with(def("b", "text"), "sort_order", 2)));
		created(create(h, with(def("c", "select", "가", "나"), "sort_order", 1)));
		created(create(h, with(with(def("a", "checkbox"), "sort_order", 1), "required", true)));
		HttpResponse<String> r = h.get(PATH);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		JsonNode items = json.readTree(r.body()).get("items");
		List<String> keys = new ArrayList<>();
		items.forEach(i -> keys.add(i.get("key").asString()));
		assertThat(keys).containsExactly("a", "c", "b");
		for (JsonNode i : items) {
			assertThat(names(i)).containsExactlyInAnyOrder("id", "key", "label", "type", "required", "options", "sort_order");
		}
		assertThat(items.get(0).get("required").asBoolean()).isTrue();
		assertThat(items.get(1).get("options").toString()).isEqualTo("[\"가\",\"나\"]");
		assertThat(items.get(2).get("sort_order").asInt()).isEqualTo(2);
	}

	// --- 공개 정의 ---

	/** Review Focus 2: 칸은 정확히 다섯이고 id·sort_order·회원 값이 없다. 로그인 회원에게도 같은 몸이다. */
	@Test
	void P2G_7_익명_GET_api_user_fields_는_정의만_주고_회원_값이_없다() throws Exception {
		field(f, "b", "text", false, 2);
		field(f, "a", "select", true, 1, "나", "가");
		field(f, "c", "checkbox", false, 1);
		Login member = login();
		values(f, member.id(), "{\"a\":\"p2g-mark\"}");
		HttpResponse<String> r = f.http().get("/api/user-fields");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		JsonNode items = json.readTree(r.body()).get("items");
		List<String> keys = new ArrayList<>();
		items.forEach(i -> keys.add(i.get("key").asString()));
		assertThat(keys).containsExactly("a", "c", "b");
		for (JsonNode i : items) {
			assertThat(names(i)).containsExactlyInAnyOrder("key", "label", "type", "required", "options");
		}
		JsonNode a = items.get(0);
		assertThat(a.get("options").toString()).isEqualTo("[\"나\",\"가\"]");
		assertThat(a.get("required").asBoolean()).isTrue();
		assertThat(a.get("type").asString()).isEqualTo("select");
		assertThat(a.get("label").asString()).isEqualTo("항목 a");
		assertThat(r.body()).doesNotContain("p2g-mark").doesNotContain("@ondolith.test").doesNotContain("sort_order")
			.doesNotContain("\"id\"");
		HttpResponse<String> signedIn = member.http().get("/api/user-fields");
		assertThat(signedIn.statusCode()).isEqualTo(200);
		assertThat(signedIn.body()).isEqualTo(r.body());
	}

	// --- A-402 상세의 값(읽기 전용) ---

	static JsonNode detail(TestHttp admin, UUID user) throws Exception {
		HttpResponse<String> r = admin.get("/api/admin/users/" + user);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return json.readTree(r.body());
	}

	/** 지운 정의(c)·정의 없는 키(x)의 값은 없고, 값 없는 정의(d)는 칸이 없다. JSON 형(수·배열)이 그대로다. */
	@Test
	void P2G_9_A402_상세는_지금_정의된_항목의_값만_정의_순으로_싣고_지운_정의의_값은_없다() throws Exception {
		field(f, "a", "number", false, 2);
		field(f, "b", "multiselect", false, 1, "x", "y");
		field(f, "c", "text", false, 3);
		field(f, "d", "checkbox", false, 4);
		f.sql("DELETE FROM user_fields WHERE key = 'c'");
		Login m = login();
		values(f, m.id(), "{\"a\":3,\"b\":[\"x\"],\"c\":\"gone\",\"x\":\"stray\"}");
		JsonNode got = detail(login("admin").http(), m.id()).get("custom_fields");
		assertThat(got).isEqualTo(json.readTree("[{\"key\":\"b\",\"label\":\"항목 b\",\"type\":\"multiselect\",\"value\":[\"x\"]},"
				+ "{\"key\":\"a\",\"label\":\"항목 a\",\"type\":\"number\",\"value\":3}]"));
	}

	@Test
	void 값이_없는_회원의_상세는_custom_fields_가_빈_배열() throws Exception {
		field(f, "a", "text", false, 1);
		Login m = login();
		assertThat(detail(login("admin").http(), m.id()).get("custom_fields").toString()).isEqualTo("[]");
	}

	@Test
	void P2G_9_A402_상세는_user_update_가_없으면_403_이고_A401_목록에는_값이_없다() throws Exception {
		field(f, "region", "text", false, 1);
		Login m = login();
		values(f, m.id(), "{\"region\":\"p2g-mark\"}");
		String email = strings("SELECT email FROM users WHERE id = ?", m.id()).getFirst();
		TestHttp admin = login("admin").http();
		assertThat(detail(admin, m.id()).get("custom_fields").toString()).contains("p2g-mark");
		assertThat(login("operator").http().get("/api/admin/users/" + m.id()).statusCode()).isEqualTo(403);
		HttpResponse<String> list = admin.get("/api/admin/users?q=" + email);
		assertThat(list.statusCode()).as(list.body()).isEqualTo(200);
		assertThat(list.body()).doesNotContain("p2g-mark");
		JsonNode items = json.readTree(list.body()).get("items");
		assertThat(items).hasSize(1);
		assertThat(names(items.get(0))).containsExactlyInAnyOrder("id", "email", "display_name", "is_active", "roles", "created_at");
	}

	// --- 내 정보 항목(P-108) ---

	static final String ME = "/api/me/fields";

	/** 정의 region(select 필수, 서울·부산)·note(text). */
	static void meDefs() throws SQLException {
		field(f, "region", "select", true, 1, "서울", "부산");
		field(f, "note", "text", false, 2);
	}

	static JsonNode stored(UUID user) throws SQLException {
		return json.readTree(strings("SELECT custom_fields::text FROM users WHERE id = ?", user).getFirst());
	}

	static String mine(Map<String, Object> values) {
		return json.writeValueAsString(Map.of("custom_fields", values));
	}

	@Test
	void 내_정보_GET_은_정의와_지금_정의된_키의_값만() throws Exception {
		meDefs();
		Login m = login();
		values(f, m.id(), "{\"region\":\"서울\",\"gone\":\"x\"}");
		HttpResponse<String> r = m.http().get(ME);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		JsonNode body = json.readTree(r.body());
		assertThat(names(body)).containsExactlyInAnyOrder("fields", "values");
		List<String> keys = new ArrayList<>();
		body.get("fields").forEach(i -> keys.add(i.get("key").asString()));
		assertThat(keys).containsExactly("region", "note");
		for (JsonNode i : body.get("fields")) {
			assertThat(names(i)).containsExactlyInAnyOrder("key", "label", "type", "required", "options");
		}
		assertThat(body.get("values")).isEqualTo(json.readTree("{\"region\":\"서울\"}"));
		HttpResponse<String> none = login().http().get(ME);
		assertThat(json.readTree(none.body()).get("values").toString()).isEqualTo("{}");
	}

	@Test
	void P2G_2_내_정보_저장의_모르는_키와_꼴이_아닌_키는_204_이고_저장되지_않는다() throws Exception {
		meDefs();
		Login m = login();
		Map<String, Object> values = new LinkedHashMap<>();
		values.put("region", "부산");
		values.put("nope", "x");
		values.put("a-b", 1);
		values.put("email", "x@ondolith.test");
		HttpResponse<String> r = m.http().post(ME, mine(values));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
		assertThat(stored(m.id())).isEqualTo(json.readTree("{\"region\":\"부산\"}"));
	}

	@Test
	void P2G_4_정의를_지워도_값이_남고_내_정보_저장이_그_키를_보내지_않아도_남는다() throws Exception {
		meDefs();
		Login m = login();
		values(f, m.id(), "{\"region\":\"서울\",\"note\":\"옛 값\"}");
		f.sql("DELETE FROM user_fields WHERE key = 'note'");
		assertThat(m.http().post(ME, mine(Map.of("region", "부산"))).statusCode()).isEqualTo(204);
		assertThat(stored(m.id())).isEqualTo(json.readTree("{\"region\":\"부산\",\"note\":\"옛 값\"}"));
		assertThat(m.http().post(ME, mine(Map.of("note", "새 값"))).statusCode()).isEqualTo(204);
		assertThat(stored(m.id())).isEqualTo(json.readTree("{\"region\":\"부산\",\"note\":\"옛 값\"}"));
	}

	/** Review Focus 3: 본문의 다른 칸은 읽지 않는다. 바꾸는 행은 늘 요청자 행이다. */
	@Test
	void P2G_5_내_정보_저장_본문의_id_email_역할_칸은_읽지_않고_남의_값은_그대로다() throws Exception {
		meDefs();
		Login me = login();
		Login other = login();
		values(f, other.id(), "{\"region\":\"부산\"}");
		String account = "SELECT email || '|' || is_active || '|' || password_hash || '|' || "
				+ "(SELECT count(*) FROM user_roles WHERE user_id = u.id) FROM users u WHERE id = ?";
		String before = strings(account, me.id()).getFirst();
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("id", other.id().toString());
		body.put("user_id", other.id().toString());
		body.put("email", "other@ondolith.test");
		body.put("roles", List.of("admin"));
		body.put("is_active", false);
		body.put("password_hash", "x");
		body.put("custom_fields", Map.of("region", "서울"));
		HttpResponse<String> r = me.http().post(ME, json.writeValueAsString(body));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
		assertThat(stored(me.id())).isEqualTo(json.readTree("{\"region\":\"서울\"}"));
		assertThat(stored(other.id())).isEqualTo(json.readTree("{\"region\":\"부산\"}"));
		assertThat(strings(account, me.id())).containsExactly(before);
		assertThat(strings("SELECT count(*) FROM users WHERE email = 'other@ondolith.test'")).containsExactly("0");
	}

	@Test
	void 내_정보_필수는_병합_결과로_보고_형_위반은_422() throws Exception {
		meDefs();
		Login m = login();
		fieldError(m.http().post(ME, mine(Map.of())), "custom_fields.region", "입력해 주세요");
		fieldError(m.http().post(ME, mine(Map.of("region", "대구"))), "custom_fields.region", "올바른 값이 아닙니다");
		assertThat(stored(m.id()).toString()).isEqualTo("{}");
		values(f, m.id(), "{\"region\":\"서울\"}");
		assertThat(m.http().post(ME, mine(Map.of())).statusCode()).isEqualTo(204);
		// custom_fields 가 빠지면 빈 입력이다(2-C 해석 3)
		assertThat(m.http().post(ME, "{}").statusCode()).isEqualTo(204);
		assertThat(stored(m.id())).isEqualTo(json.readTree("{\"region\":\"서울\"}"));
	}

	/** Review Focus 4: PG jsonb 텍스트 {"note": "…"} 는 값 + 12바이트다. 16,373자는 압축 JSON 으로 16,384 이지만 PG 로 16,385 다. */
	@Test
	void 내_정보_저장_16385바이트는_422_이고_16384는_204() throws Exception {
		field(f, "note", "text", false, 1);
		Login m = login();
		fieldError(m.http().post(ME, mine(Map.of("note", "a".repeat(16_373)))), "custom_fields", "16,384바이트 이하");
		assertThat(stored(m.id()).toString()).isEqualTo("{}");
		assertThat(m.http().post(ME, mine(Map.of("note", "a".repeat(16_372)))).statusCode()).isEqualTo(204);
		assertThat(strings("SELECT octet_length(custom_fields::text) FROM users WHERE id = ?", m.id())).containsExactly("16384");
	}

	@Test
	void 익명은_내_정보_항목_GET_POST_가_401_이고_CSRF_없으면_403() throws Exception {
		meDefs();
		assertThat(f.http().get(ME).statusCode()).isEqualTo(401);
		assertThat(f.http().post(ME, mine(Map.of("region", "서울"))).statusCode()).isEqualTo(401);
		Login m = login();
		assertThat(m.http().postRaw(ME, mine(Map.of("region", "서울"))).statusCode()).isEqualTo(403);
		assertThat(stored(m.id()).toString()).isEqualTo("{}");
	}

	/** 요청이 값 읽기를 지난 뒤, 쓰기 직전에 계정이 꺼진다(MeApiTest 「요청_중에_비활성화되면…」 꼴). */
	@Test
	@Timeout(90)
	void 요청_중에_비활성화되면_0행이고_401() throws Exception {
		meDefs();
		Login m = login();
		CompletableFuture<HttpResponse<String>> sent;
		try (Connection c = f.db()) {
			c.setAutoCommit(false);
			try {
				try (Statement s = c.createStatement()) {
					s.execute("SET lock_timeout = '5s'");
					s.execute("SET statement_timeout = '30s'");
					s.execute("LOCK TABLE users IN SHARE MODE");
				}
				sent = m.http().postAsync(ME, mine(Map.of("region", "서울")), Duration.ofSeconds(30));
				f.awaitLockWaiters(1);
				try (PreparedStatement g = c.prepareStatement("UPDATE users SET is_active = false WHERE id = ?")) {
					g.setObject(1, m.id());
					g.executeUpdate();
				}
				c.commit();
			}
			finally {
				c.rollback();
			}
		}
		HttpResponse<String> r = sent.get(30, TimeUnit.SECONDS);
		refused(r, 401, "로그인이 필요합니다");
		assertThat(stored(m.id()).toString()).isEqualTo("{}");
	}
}
