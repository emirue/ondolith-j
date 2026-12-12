package dev.ondolithj.commerce.order;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
 * A-207 약관 추가·목록과 P-411 약관 보기(3-C 스펙 C-20·C-23, 2.6, P3C-19). shop 으로 띄운다.
 * 이 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다 — shop 컨텍스트의 CommerceModule 이 시험 클래스패스까지 스캔한다.
 */
public class TermsApiTest {

	static final String ADMIN = "/api/admin/shop/terms";

	static final String FUTURE = "2999-01-01T00:00:00Z";

	static final JsonMapper json = JsonMapper.builder().build();

	static final AtomicInteger SEQ = new AtomicInteger();

	static AuthFixture f;

	static TestHttp admin;

	static TestHttp editor;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		f.startShop(false);
		admin = login("admin");
		editor = login("editor");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	/** 약관 행은 DELETE 트리거가 막는다 — TRUNCATE 는 행 트리거를 부르지 않는다(스펙 C-5). */
	@AfterEach
	void clear() throws SQLException {
		f.sql("TRUNCATE order_agreements, terms CASCADE");
	}

	static TestHttp login(String role) throws Exception {
		String email = "p3c-terms-" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, role);
		return f.loginAs(email);
	}

	/** 이름·값 짝(null 값은 JSON null). */
	static String body(Object... kv) {
		Map<String, Object> m = new LinkedHashMap<>();
		for (int i = 0; i < kv.length; i += 2) {
			m.put((String) kv[i], kv[i + 1]);
		}
		return json.writeValueAsString(m);
	}

	static String terms(String kind, String version, Object effectiveAt, Object required) {
		return body("kind", kind, "version", version, "body", "시험 본문", "effective_at", effectiveAt, "is_required", required);
	}

	static UUID created(HttpResponse<String> r) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
		return UUID.fromString(json.readTree(r.body()).get("id").asString());
	}

	static void refused(HttpResponse<String> r, int status, String detail) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
		assertThat(json.readTree(r.body()).get("detail").asString()).isEqualTo(detail);
	}

	static void fieldError(HttpResponse<String> r, String field, String message) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
		assertThat(json.readTree(r.body()).at("/errors/" + field).asString()).as(r.body()).isEqualTo(message);
	}

	static String one(String sql, Object... params) throws SQLException {
		return ProductsApiTest.one(f, sql, params);
	}

	static long rows() throws SQLException {
		return Long.parseLong(one("SELECT count(*) FROM terms"));
	}

	@Test
	void P3C_19_시행_시각을_비우면_저장_시각이고_미래면_그_값이며_과거면_422() throws Exception {
		UUID now = created(admin.post(ADMIN, body("kind", "시험 약관", "version", "v1", "body", "본문", "is_required", true)));
		assertThat(one("SELECT effective_at = created_at FROM terms WHERE id = ?", now)).isEqualTo("t");
		UUID nul = created(admin.post(ADMIN, terms("시험 약관 둘", "v1", null, false)));
		assertThat(one("SELECT effective_at = created_at FROM terms WHERE id = ?", nul)).isEqualTo("t");
		UUID future = created(admin.post(ADMIN, terms("시험 약관", "v2", FUTURE, true)));
		assertThat(one("SELECT effective_at = ?::timestamptz FROM terms WHERE id = ?", FUTURE, future)).isEqualTo("t");
		long before = rows();
		fieldError(admin.post(ADMIN, terms("시험 약관", "v3", "2000-01-01T00:00:00Z", true)), "effective_at",
				"시행 시각은 지금 이후여야 합니다");
		assertThat(rows()).isEqualTo(before);
	}

	@Test
	void P3C_19_중복_409_둘의_문구가_다르다() throws Exception {
		created(admin.post(ADMIN, terms("시험 약관", "v1", FUTURE, true)));
		refused(admin.post(ADMIN, terms("시험 약관", "v1", "2998-01-01T00:00:00Z", true)), 409, "같은 버전이 이미 있습니다");
		refused(admin.post(ADMIN, terms("시험 약관", "v2", FUTURE, true)), 409, "같은 종류에 시행 시각이 같은 버전이 있습니다");
		assertThat(rows()).isEqualTo(1);
	}

	@Test
	void P3C_19_종류_버전은_앞뒤를_떼고_NFC_로_저장되고_정규화_뒤_같으면_409() throws Exception {
		UUID id = created(admin.post(ADMIN, terms(" 시험 약관 ", " v1 ", FUTURE, true)));
		assertThat(one("SELECT kind || '|' || version || '|' || length(kind) FROM terms WHERE id = ?", id)).isEqualTo("시험 약관|v1|5");
		String nfd = Normalizer.normalize("시험 약관", Normalizer.Form.NFD);
		assertThat(nfd).isNotEqualTo("시험 약관");
		refused(admin.post(ADMIN, terms(nfd, "v1", "2998-01-01T00:00:00Z", true)), 409, "같은 버전이 이미 있습니다");
		assertThat(rows()).isEqualTo(1);
	}

	@Test
	void P3C_19_칸_상한과_제어_문자는_422_본문의_탭_줄바꿈은_통과() throws Exception {
		fieldError(admin.post(ADMIN, terms("가".repeat(51), "v1", FUTURE, true)), "kind", "50자 이하");
		fieldError(admin.post(ADMIN, terms("시험\u0000약관", "v1", FUTURE, true)), "kind", "쓸 수 없는 문자가 있습니다");
		fieldError(admin.post(ADMIN, terms(" ", "v1", FUTURE, true)), "kind", "필수입니다");
		fieldError(admin.post(ADMIN, terms("시험 약관", "v".repeat(21), FUTURE, true)), "version", "20자 이하");
		fieldError(admin.post(ADMIN, terms("시험 약관", null, FUTURE, true)), "version", "필수입니다");
		String base = "시험 약관";
		fieldError(admin.post(ADMIN, body("kind", base, "version", "v1", "body", "가".repeat(20_001), "is_required", true)), "body",
				"20,000자 이하");
		fieldError(admin.post(ADMIN, body("kind", base, "version", "v1", "body", "본문\u0000", "is_required", true)), "body",
				"쓸 수 없는 문자가 있습니다");
		fieldError(admin.post(ADMIN, body("kind", base, "version", "v1", "body", "", "is_required", true)), "body", "필수입니다");
		fieldError(admin.post(ADMIN, body("kind", base, "version", "v1", "body", "본문")), "is_required", "필수입니다");
		assertThat(rows()).isZero();
		// 본문은 앞뒤를 떼지 않고 탭·줄바꿈을 그대로 둔다. 상한은 코드 포인트다(DB length 와 같다)
		String text = " 제1조\t목적\r\n제2조 ";
		UUID id = created(admin.post(ADMIN, body("kind", base, "version", "v1", "body", text, "is_required", true)));
		assertThat(one("SELECT body FROM terms WHERE id = ?", id)).isEqualTo(text);
		created(admin.post(ADMIN, body("kind", base, "version", "v2", "body", "😀".repeat(20_000), "effective_at", FUTURE,
				"is_required", true)));
	}

	/** 공백·탭·줄바꿈만인 본문은 빈 본문이다(주 세션 지시 — trim 이 비면 422). 앞뒤를 떼어 저장하지는 않는다. */
	@Test
	void P3C_19_공백만_있는_본문은_422() throws Exception {
		fieldError(admin.post(ADMIN, body("kind", "시험 약관", "version", "v1", "body", " \t\r\n ", "is_required", true)), "body",
				"필수입니다");
		assertThat(rows()).isZero();
	}

	@Test
	void P3C_19_추가는_terms_create_기록을_남긴다() throws Exception {
		UUID id = created(admin.post(ADMIN, terms("시험 약관", "v1", FUTURE, true)));
		assertThat(one("SELECT action || '|' || target_type || '|' || summary FROM operation_logs WHERE target_id = ?", id.toString()))
			.isEqualTo("terms.create|terms|시험 약관 v1");
	}

	static List<String> listed() throws Exception {
		HttpResponse<String> r = admin.get(ADMIN);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		List<String> out = new ArrayList<>();
		for (JsonNode t : json.readTree(r.body())) {
			out.add(t.get("kind").asString() + " " + t.get("version").asString() + " " + t.get("in_force").asBoolean() + " "
					+ !t.get("retired_at").isNull());
		}
		return out;
	}

	@Test
	void P3C_19_목록_차례와_in_force_와_retired_at() throws Exception {
		created(admin.post(ADMIN, terms("가 약관", "v1", null, true)));
		created(admin.post(ADMIN, terms("가 약관", "v2", null, true)));
		created(admin.post(ADMIN, terms("가 약관", "v3", FUTURE, true)));
		created(admin.post(ADMIN, terms("나 약관", "v1", null, false)));
		assertThat(listed()).containsExactly("가 약관 v3 false false", "가 약관 v2 true false", "가 약관 v1 false false",
				"나 약관 v1 true false");
		JsonNode first = json.readTree(admin.get(ADMIN).body()).get(0);
		assertThat(first.get("body").asString()).isEqualTo("시험 본문");
		assertThat(first.get("is_required").asBoolean()).isTrue();
		assertThat(first.get("effective_at").asString()).isEqualTo(FUTURE);
		// 폐기(SQL 로만): 가장 늦은 시행 버전을 폐기하면 앞 버전이 시행 중이다. 종류의 버전을 모두 폐기하면 그 종류가 빠진다
		f.sql("UPDATE terms SET retired_at = now() WHERE kind = '가 약관' AND version = 'v2'");
		f.sql("UPDATE terms SET retired_at = now() WHERE kind = '나 약관'");
		assertThat(listed()).containsExactly("가 약관 v3 false false", "가 약관 v2 false true", "가 약관 v1 true false",
				"나 약관 v1 false true");
	}

	@Test
	void P3C_19_P_411_은_시행_중_지난_폐기된_버전이_200_이고_시행_전_없음_abc_는_같은_404_몸() throws Exception {
		UUID old = created(admin.post(ADMIN, terms("시험 약관", "v1", null, true)));
		UUID current = created(admin.post(ADMIN, terms("시험 약관", "v2", null, false)));
		UUID retired = created(admin.post(ADMIN, terms("다른 약관", "v1", null, true)));
		UUID later = created(admin.post(ADMIN, terms("시험 약관", "v3", FUTURE, true)));
		f.sql("UPDATE terms SET retired_at = now() WHERE id = ?", retired);
		TestHttp anon = f.http();
		for (UUID id : List.of(old, current, retired)) {
			HttpResponse<String> r = anon.get("/api/shop/terms/" + id);
			assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
			JsonNode t = json.readTree(r.body());
			assertThat(t.get("id").asString()).isEqualTo(id.toString());
			assertThat(t.get("body").asString()).isEqualTo("시험 본문");
		}
		JsonNode v2 = json.readTree(anon.get("/api/shop/terms/" + current).body());
		assertThat(v2.properties().stream().map(Map.Entry::getKey).toList()).containsExactlyInAnyOrder("id", "kind", "version",
				"body", "effective_at", "is_required");
		assertThat(v2.get("kind").asString() + " " + v2.get("version").asString() + " " + v2.get("is_required").asBoolean())
			.isEqualTo("시험 약관 v2 false");
		List<String> bodies = new ArrayList<>();
		for (String id : List.of(later.toString(), UUID.randomUUID().toString(), "abc")) {
			HttpResponse<String> r = anon.get("/api/shop/terms/" + id);
			assertThat(r.statusCode()).as(id).isEqualTo(404);
			bodies.add(r.body().replace(id, "{p}"));
		}
		assertThat(bodies).containsOnly(bodies.get(0));
		assertThat(json.readTree(bodies.get(0)).get("detail").asString()).isEqualTo("찾을 수 없습니다");
		assertThat(anon.cookie("SESSION")).isNull();
	}

	@Test
	void P3C_19_editor_는_403_CSRF_없으면_403() throws Exception {
		assertThat(editor.get(ADMIN).statusCode()).isEqualTo(403);
		assertThat(editor.post(ADMIN, terms("시험 약관", "v1", FUTURE, true)).statusCode()).isEqualTo(403);
		assertThat(admin.postRaw(ADMIN, terms("시험 약관", "v1", FUTURE, true)).statusCode()).isEqualTo(403);
		assertThat(f.http().get(ADMIN).statusCode()).isEqualTo(401);
		assertThat(rows()).isZero();
	}
}
