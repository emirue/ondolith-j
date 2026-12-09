package dev.ondolithj.board;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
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
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-306 게시판 필드 정의 API(Phase 2 스펙 4.3·4.4, P2C-4·6, 2-C 계획 해석 5·6·7). 시험이 SQL 로 넣은 게시판은 그 시험의 finally 에서
 * 지운다(필드·글은 CASCADE). 작업 로그는 지울 수 없어 요청자를 시험마다 새로 만든다.
 */
class BoardFieldsApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static final String KEY_FORMAT = "소문자로 시작하는 소문자·숫자·밑줄 32자 이하";

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		f.pg.withCommand("postgres", "-c", "fsync=off");
		// 앱 연결의 잠금 대기에 상한을 둔다 — 잠금이 잘못되면 멈추지 않고 실패한다(BoardsApiTest 와 같다)
		f.start(false, "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	record Login(UUID id, TestHttp http) {
	}

	static Login login(String... roles) throws Exception {
		String email = "fields" + SEQ.incrementAndGet() + "@ondolith.test";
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

	static UUID board(String slug) throws SQLException {
		return UUID.fromString(strings("INSERT INTO boards (slug, name) VALUES (?, '시험') RETURNING id::text", slug).getFirst());
	}

	static long fields(UUID board) throws SQLException {
		return Long.parseLong(strings("SELECT count(*) FROM board_fields WHERE board_id = ?", board).getFirst());
	}

	/** 맞는 정의 본문. 칸을 바꾸려면 with 로 덮는다(null 도 넣을 수 있다). */
	static Map<String, Object> field(String key, String type, String... options) {
		Map<String, Object> b = new LinkedHashMap<>();
		b.put("key", key);
		b.put("label", "색");
		b.put("type", type);
		b.put("required", false);
		b.put("show_in_list", false);
		b.put("options", List.of(options));
		b.put("sort_order", 0);
		return b;
	}

	static Map<String, Object> with(Map<String, Object> base, String key, Object value) {
		Map<String, Object> b = new LinkedHashMap<>(base);
		b.put(key, value);
		return b;
	}

	static String path(Object board) {
		return "/api/admin/boards/" + board + "/fields";
	}

	static HttpResponse<String> create(TestHttp http, Object board, Map<String, Object> body) throws Exception {
		return http.post(path(board), json.writeValueAsString(body));
	}

	static HttpResponse<String> update(TestHttp http, Object board, Object field, Map<String, Object> body) throws Exception {
		return http.post(path(board) + "/" + field, json.writeValueAsString(body));
	}

	static HttpResponse<String> delete(TestHttp http, Object board, Object field) throws Exception {
		return http.post(path(board) + "/" + field + "/delete", "");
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

	/** 요청자의 작업 로그 행 `action|target_type|target_id|summary`, 시각 순(로그인은 뺀다). */
	static List<String> logs(UUID actor) throws SQLException {
		return strings("SELECT action || '|' || target_type || '|' || coalesce(target_id, '') || '|' || summary FROM operation_logs "
				+ "WHERE actor_user_id = ? AND action <> 'auth.login' ORDER BY created_at, id", actor);
	}

	static List<String> names(JsonNode node) {
		List<String> out = new ArrayList<>();
		node.properties().forEach(e -> out.add(e.getKey()));
		return out;
	}

	@Test
	void P2C_4_예약_키_키_꼴_타입_라벨_선택지_순서_검사는_422_이고_행이_없다() throws Exception {
		UUID b = board("cf-f4");
		try {
			TestHttp h = login("admin").http();
			Map<String, Object> ok = field("color", "select", "빨강");
			for (String key : List.of("id", "title", "body", "author_id", "board_id")) {
				fieldError(create(h, b, with(ok, "key", key)), "key", "쓸 수 없는 키입니다");
			}
			for (String key : List.of("__proto__", "A1", "1a", "a-b", "a".repeat(33))) {
				fieldError(create(h, b, with(ok, "key", key)), "key", KEY_FORMAT);
			}
			fieldError(create(h, b, with(ok, "key", "")), "key", "필수입니다");
			fieldError(create(h, b, with(ok, "key", null)), "key", "필수입니다");
			fieldError(create(h, b, with(ok, "type", "color")), "type", "알 수 없는 타입입니다");
			fieldError(create(h, b, with(ok, "label", "")), "label", "필수입니다");
			fieldError(create(h, b, with(ok, "label", "가".repeat(101))), "label", "100자 이하");
			fieldError(create(h, b, with(ok, "options", List.of())), "options", "선택지를 1~50개 넣으세요");
			fieldError(create(h, b, field("color", "text", "가")), "options", "이 타입은 선택지를 받지 않습니다");
			List<String> many = new ArrayList<>();
			for (int i = 0; i < 51; i++) {
				many.add("선택" + i);
			}
			fieldError(create(h, b, with(ok, "options", many)), "options", "선택지를 1~50개 넣으세요");
			fieldError(create(h, b, field("color", "multiselect", "가".repeat(101))), "options", "선택지는 1~100자 글자입니다");
			fieldError(create(h, b, field("color", "select", " ")), "options", "선택지는 1~100자 글자입니다");
			fieldError(create(h, b, field("color", "select", "가", " 가 ")), "options", "같은 선택지가 있습니다");
			fieldError(create(h, b, with(ok, "sort_order", 1.5)), "sort_order", "정수로 입력하세요");
			fieldError(create(h, b, with(ok, "sort_order", 2147483648L)), "sort_order", "정수로 입력하세요");
			assertThat(fields(b)).isZero();
			// 같은 본문의 맞는 값은 201 이다(위 거절이 다른 칸 때문이 아니다)
			created(create(h, b, ok));
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug = 'cf-f4'");
		}
	}

	@Test
	void P2C_4_같은_키를_동시에_만들면_하나만_201_나머지는_409() throws Exception {
		UUID b = board("cf-race");
		String body = json.writeValueAsString(field("color", "text"));
		TestHttp one = login("admin").http();
		TestHttp two = login("admin").http();
		try {
			List<HttpResponse<String>> rs = new ArrayList<>();
			try (Connection c = f.db()) {
				c.setAutoCommit(false);
				c.createStatement().execute("LOCK TABLE board_fields IN SHARE MODE");
				CompletableFuture<HttpResponse<String>> a = one.postAsync(path(b), body, Duration.ofSeconds(30));
				CompletableFuture<HttpResponse<String>> z = two.postAsync(path(b), body, Duration.ofSeconds(30));
				f.awaitLockWaiters(2);
				c.commit();
				rs.add(a.get(30, TimeUnit.SECONDS));
				rs.add(z.get(30, TimeUnit.SECONDS));
			}
			assertThat(rs).extracting(HttpResponse::statusCode).containsExactlyInAnyOrder(201, 409);
			for (HttpResponse<String> r : rs) {
				if (r.statusCode() == 409) {
					refused(r, 409, "같은 이름의 필드가 있습니다");
				}
			}
			assertThat(fields(b)).isEqualTo(1);
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug = 'cf-race'");
		}
	}

	/** 해석 5: 스펙 규칙(1~50개 × 1~100자)을 지킨 값도 원문 CHECK 4,096바이트를 넘는다 — DB 위반을 422 로 바꾼다. */
	@Test
	void 선택지_50개_한글_100자는_500_이_아니라_422() throws Exception {
		UUID b = board("cf-opts");
		try {
			TestHttp h = login("admin").http();
			String[] options = new String[50];
			for (int i = 0; i < 50; i++) {
				options[i] = String.valueOf((char) ('가' + i)).repeat(100);
			}
			HttpResponse<String> r = create(h, b, field("color", "multiselect", options));
			fieldError(r, "options", "선택지가 너무 깁니다(4,096바이트 이하)");
			assertThat(fields(b)).isZero();
			UUID id = created(create(h, b, field("color", "multiselect", "가")));
			fieldError(update(h, b, id, field("color", "multiselect", options)), "options", "선택지가 너무 깁니다(4,096바이트 이하)");
			assertThat(strings("SELECT options::text FROM board_fields WHERE id = ?", id)).containsExactly("[\"가\"]");
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug = 'cf-opts'");
		}
	}

	/** 2-C 최종 검토 M-1(2-D 계획 해석 2): type 이 빠지거나 null 이면 TYPES.contains(null) 이 NPE 로 500 이었다 — 같은 422 다. */
	@Test
	void type_이_빠지거나_null_이면_만들기_수정_모두_422_errors_type_이고_행이_그대로() throws Exception {
		UUID b = board("cf-type-null");
		try {
			TestHttp h = login("admin").http();
			Map<String, Object> missing = field("color", "text");
			missing.remove("type");
			fieldError(create(h, b, missing), "type", "알 수 없는 타입입니다");
			fieldError(create(h, b, with(field("color", "text"), "type", null)), "type", "알 수 없는 타입입니다");
			assertThat(fields(b)).isZero();
			UUID id = created(create(h, b, field("color", "text")));
			fieldError(update(h, b, id, with(field("color", "text"), "type", null)), "type", "알 수 없는 타입입니다");
			assertThat(strings("SELECT field_type FROM board_fields WHERE id = ?", id)).containsExactly("text");
		}
		finally {
			f.sql("DELETE FROM boards WHERE id = ?", b);
		}
	}

	@Test
	void 라벨과_선택지의_NUL_은_422() throws Exception {
		UUID b = board("cf-nul");
		try {
			TestHttp h = login("admin").http();
			fieldError(create(h, b, with(field("color", "text"), "label", "a\u0000")), "label", "쓸 수 없는 문자가 있습니다");
			fieldError(create(h, b, field("color", "select", "a\u0000")), "options", "선택지는 1~100자 글자입니다");
			assertThat(fields(b)).isZero();
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug = 'cf-nul'");
		}
	}

	@Test
	void P2C_6_타입_변경은_204_이고_요약이_key_type_changed_이며_정의_변경_셋이_남고_값은_남지_않는다() throws Exception {
		UUID b = board("cf-log");
		try {
			Login admin = login("admin");
			TestHttp h = admin.http();
			Map<String, Object> select = with(field("color", "select", "비밀 선택지"), "label", "비밀 라벨");
			UUID id = created(create(h, b, select));
			assertThat(update(h, b, id, with(select, "required", true)).statusCode()).isEqualTo(204);
			assertThat(update(h, b, id, with(select, "type", "multiselect")).statusCode()).isEqualTo(204);
			assertThat(delete(h, b, id).statusCode()).isEqualTo(204);
			String t = "|board_field|" + id + "|";
			List<String> logs = logs(admin.id());
			assertThat(logs).containsExactly("board.field_create" + t + "color", "board.field_update" + t + "color",
					"board.field_update" + t + "color type_changed", "board.field_delete" + t + "color");
			assertThat(String.join("\n", logs)).doesNotContain("비밀");
			assertThat(fields(b)).isZero();
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug = 'cf-log'");
		}
	}

	@Test
	void 목록은_순서_키_순이고_칸이_정확하다() throws Exception {
		UUID b = board("cf-list");
		UUID empty = board("cf-list-empty");
		try {
			TestHttp h = login("admin").http();
			created(create(h, b, with(field("b", "text"), "sort_order", 2)));
			created(create(h, b, with(with(field("c", "select", "가", "나"), "sort_order", 1), "show_in_list", true)));
			created(create(h, b, with(with(field("a", "checkbox"), "sort_order", 1), "required", true)));
			HttpResponse<String> r = h.get(path(b));
			assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
			JsonNode items = json.readTree(r.body()).get("items");
			List<String> keys = new ArrayList<>();
			items.forEach(i -> keys.add(i.get("key").asString()));
			assertThat(keys).containsExactly("a", "c", "b");
			for (JsonNode i : items) {
				assertThat(names(i)).containsExactlyInAnyOrder("id", "key", "label", "type", "required", "show_in_list", "options",
						"sort_order");
			}
			JsonNode a = items.get(0);
			assertThat(a.get("type").asString()).isEqualTo("checkbox");
			assertThat(a.get("required").asBoolean()).isTrue();
			assertThat(a.get("show_in_list").asBoolean()).isFalse();
			assertThat(a.get("sort_order").asInt()).isEqualTo(1);
			JsonNode c = items.get(1);
			assertThat(c.get("show_in_list").asBoolean()).isTrue();
			assertThat(c.get("options").toString()).isEqualTo("[\"가\",\"나\"]");
			assertThat(c.get("label").asString()).isEqualTo("색");
			HttpResponse<String> none = h.get(path(empty));
			assertThat(none.statusCode()).isEqualTo(200);
			assertThat(json.readTree(none.body()).get("items").toString()).isEqualTo("[]");
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug LIKE 'cf-list%'");
		}
	}

	/** 해석 7: 필드 수정·삭제는 경로의 게시판에 묶인다. */
	@Test
	void 다른_게시판의_필드_id_는_수정_삭제가_404_이고_행이_그대로() throws Exception {
		UUID a = board("cf-addr-a");
		UUID b = board("cf-addr-b");
		try {
			TestHttp h = login("admin").http();
			UUID inB = created(create(h, b, field("color", "text")));
			String before = strings("SELECT row_to_json(f)::text FROM board_fields f WHERE id = ?", inB).getFirst();
			refused(update(h, a, inB, field("colour", "number")), 404, "필드를 찾을 수 없습니다");
			refused(delete(h, a, inB), 404, "필드를 찾을 수 없습니다");
			assertThat(strings("SELECT row_to_json(f)::text FROM board_fields f WHERE id = ?", inB)).containsExactly(before);
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug LIKE 'cf-addr-%'");
		}
	}

	@Test
	void 없는_게시판과_UUID_가_아닌_경로는_404() throws Exception {
		TestHttp h = login("admin").http();
		UUID nope = UUID.randomUUID();
		refused(h.get(path(nope)), 404, "게시판을 찾을 수 없습니다");
		refused(create(h, nope, field("color", "text")), 404, "게시판을 찾을 수 없습니다");
		// 없는 게시판이 먼저다: 틀린 본문도 404
		refused(create(h, nope, field("id", "color")), 404, "게시판을 찾을 수 없습니다");
		refused(update(h, nope, UUID.randomUUID(), field("id", "color")), 404, "필드를 찾을 수 없습니다");
		refused(delete(h, nope, UUID.randomUUID()), 404, "필드를 찾을 수 없습니다");
		assertThat(h.get(path("x")).statusCode()).isEqualTo(404);
		assertThat(create(h, "x", field("color", "text")).statusCode()).isEqualTo(404);
		assertThat(update(h, nope, "x", field("color", "text")).statusCode()).isEqualTo(404);
		assertThat(delete(h, "x", nope).statusCode()).isEqualTo(404);
	}

	@Test
	void board_view_만_가진_editor_는_조회와_쓰기_모두_403_익명은_401() throws Exception {
		UUID b = board("cf-ed");
		try {
			UUID id = created(create(login("admin").http(), b, field("color", "text")));
			String before = strings("SELECT row_to_json(f)::text FROM board_fields f WHERE id = ?", id).getFirst();
			TestHttp ed = login("editor").http();
			assertThat(ed.get(path(b)).statusCode()).isEqualTo(403);
			assertThat(create(ed, b, field("other", "text")).statusCode()).isEqualTo(403);
			assertThat(update(ed, b, id, field("colour", "number")).statusCode()).isEqualTo(403);
			assertThat(delete(ed, b, id).statusCode()).isEqualTo(403);
			assertThat(f.http().get(path(b)).statusCode()).isEqualTo(401);
			assertThat(create(f.http(), b, field("other", "text")).statusCode()).isEqualTo(401);
			assertThat(fields(b)).isEqualTo(1);
			assertThat(strings("SELECT row_to_json(f)::text FROM board_fields f WHERE id = ?", id)).containsExactly(before);
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug = 'cf-ed'");
		}
	}

	/** Review Focus 4: 키를 바꾸든 타입을 바꾸든 지우든 글의 값은 그대로다(값을 옮기거나 지우지 않는다). */
	@Test
	void 키_타입_바꿈과_삭제는_기존_글의_값을_바꾸지_않는다() throws Exception {
		UUID b = board("cf-keep");
		try {
			TestHttp h = login("admin").http();
			UUID color = created(create(h, b, field("color", "select", "빨강")));
			UUID n = created(create(h, b, field("n", "text")));
			UUID post = UUID.fromString(strings("INSERT INTO posts (board_id, title, body, body_html, custom_fields) "
					+ "VALUES (?, '시험', 'a', '<p>a</p>', '{\"color\": \"빨강\", \"n\": \"3\"}'::jsonb) RETURNING id::text", b).getFirst());
			String value = "SELECT custom_fields::text FROM posts WHERE id = ?";
			String before = strings(value, post).getFirst();
			assertThat(update(h, b, color, field("colour", "select", "빨강")).statusCode()).isEqualTo(204);
			assertThat(strings(value, post)).containsExactly(before);
			assertThat(update(h, b, n, field("n", "number")).statusCode()).isEqualTo(204);
			assertThat(strings(value, post)).containsExactly(before);
			assertThat(delete(h, b, color).statusCode()).isEqualTo(204);
			assertThat(delete(h, b, n).statusCode()).isEqualTo(204);
			assertThat(strings(value, post)).containsExactly(before);
		}
		finally {
			f.sql("DELETE FROM boards WHERE slug = 'cf-keep'");
		}
	}
}
