package dev.ondolithj.siteext;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.shared.Seal;
import dev.ondolithj.site.Phones;
import dev.ondolithj.site.SiteExtension;
import dev.ondolithj.siteext.AppApiSettingsTest.Who;
import example.site.ExamplePhones;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * A-215 문자(SMS) 설정(사이트 확장 스펙 3.4·4절 PR3, 원문 19-screen-io A-215). 보기는 settings.update, 저장은 재확인 → 최고 관리자, 시험 발송은 최고 관리자에
 * 계정당 시간 5번. AppApiTest 와 같은 예제 사이트 컨텍스트를 쓴다 — 예제 사이트는 발송 함수를 주므로 시험 발송은 ExamplePhones 가 붙잡는다(SENS 로 가지 않는다).
 * 표의 SENS 값은 누가 봐도 가짜다.
 */
@ExtendWith(OutputCaptureExtension.class)
class SmsSettingsTest {

	static final String SUPERUSER_ONLY = "문자(SMS) 설정은 최고 관리자만 바꿀 수 있습니다";

	static final String SECRET = "fake-sens-secret-0000";

	static AuthFixture f;

	/** 도우미(as·rows)는 AppApiSettingsTest 의 것을 쓴다 — 같은 공유 컨텍스트다. */
	@BeforeAll
	static void up() throws Exception {
		f = SiteFixture.app();
		AppApiSettingsTest.f = f;
	}

	static Who as(String email, String role, String ip) throws Exception {
		return AppApiSettingsTest.as(email, role, ip);
	}

	static List<List<String>> rows(String sql, Object... params) throws Exception {
		return AppApiSettingsTest.rows(sql, params);
	}

	static String body(String access, String secret, String service, String from) {
		return "{\"access_key\":\"" + access + "\",\"secret_key\":\"" + secret + "\",\"service_id\":\"" + service + "\",\"from\":\"" + from + "\"}";
	}

	@Test
	void 보기는_settings_update_이고_시크릿은_내보내지_않는다() throws Exception {
		Who admin = as("a215-view@ondolith.test", "admin", "198.51.100.31");
		f.reauthAt(admin.http(), Instant.now());
		assertThat(admin.post("/api/admin/sms", body("FAKEACCESSKEY0000", SECRET, "ncp:sms:kr:000000000000:fake", "01000000000")).statusCode())
			.isEqualTo(204);
		HttpResponse<String> r = admin.get("/api/admin/sms");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		assertThat(r.body()).contains("\"access_key\":\"FAKEACCESSKEY0000\"").contains("\"secret_set\":true")
			.contains("\"service_id\":\"ncp:sms:kr:000000000000:fake\"").contains("\"from\":\"01000000000\"")
			.contains("\"phone_login\":true").contains("\"custom_sender\":true").contains("\"can_manage\":true")
			.doesNotContain(SECRET);
		HttpResponse<String> op = as("a215-op-view@ondolith.test", "operator", "198.51.100.32").get("/api/admin/sms");
		assertThat(op.statusCode()).isEqualTo(200);
		assertThat(op.body()).contains("\"can_manage\":false").doesNotContain(SECRET);
		assertThat(as("a215-editor@ondolith.test", "editor", "198.51.100.33").get("/api/admin/sms").statusCode()).isEqualTo(403);
	}

	@Test
	void 저장은_재확인_다음_최고_관리자다() throws Exception {
		Who admin = as("a215-reauth@ondolith.test", "admin", "198.51.100.34");
		f.reauthAt(admin.http(), null);
		HttpResponse<String> r = admin.post("/api/admin/sms", body("NOPE", "", "", ""));
		assertThat(r.statusCode()).isEqualTo(403);
		assertThat(r.body()).doesNotContain(SUPERUSER_ONLY);
		Who op = as("a215-op@ondolith.test", "operator", "198.51.100.35");
		f.reauthAt(op.http(), Instant.now());
		for (HttpResponse<String> x : List.of(op.post("/api/admin/sms", body("NOPE", "", "", "")),
				op.post("/api/admin/sms/test", "{\"phone\":\"01000009001\"}"))) {
			assertThat(x.statusCode()).as(x.body()).isEqualTo(403);
			assertThat(x.body()).contains(SUPERUSER_ONLY);
		}
		assertThat(rows("SELECT value FROM settings WHERE value = 'NOPE'")).isEmpty();
		assertThat(rows("SELECT action FROM operation_logs WHERE actor_user_id IN (?, ?) AND action NOT LIKE 'auth.%'", admin.id(), op.id())).isEmpty();
	}

	@Test
	void 시크릿은_봉인하고_빈_시크릿은_그대로_빈_칸은_지우며_로그는_바뀐_키_이름만(CapturedOutput output) throws Exception {
		Who admin = as("a215-save@ondolith.test", "admin", "198.51.100.36");
		f.reauthAt(admin.http(), Instant.now());
		assertThat(admin.post("/api/admin/sms", body("FAKEACCESSKEY0001", SECRET, "ncp:sms:kr:000000000001:fake", "01000000001")).statusCode())
			.isEqualTo(204);
		String sealed = rows("SELECT value FROM settings WHERE key = 'sms.sens.secret_key'").get(0).get(0);
		assertThat(sealed).doesNotContain(SECRET);
		assertThat(f.ctx.getBean(Seal.class).open(SensSms.SECRET_KEY, sealed)).hasValue(SECRET);
		// 빈 시크릿은 그대로, 같은 값은 로그가 없다, 빈 칸은 행을 지운다
		assertThat(admin.post("/api/admin/sms", body("FAKEACCESSKEY0001", "", "ncp:sms:kr:000000000001:fake", "01000000001")).statusCode())
			.isEqualTo(204);
		assertThat(admin.post("/api/admin/sms", body("", "", "ncp:sms:kr:000000000001:fake", "01000000002")).statusCode()).isEqualTo(204);
		assertThat(rows("SELECT key, value FROM settings WHERE key IN ('sms.sens.access_key', 'sms.sens.from') ORDER BY key"))
			.containsExactly(List.of("sms.sens.from", "01000000002"));
		assertThat(rows("SELECT value FROM settings WHERE key = 'sms.sens.secret_key'")).containsExactly(List.of(sealed));
		assertThat(rows("SELECT action, coalesce(target_id, ''), summary FROM operation_logs WHERE actor_user_id = ? AND action NOT LIKE 'auth.%' ORDER BY created_at, id", admin.id()))
			.containsExactly(List.of("settings.update", "", "sms.sens.access_key,sms.sens.secret_key,sms.sens.service_id,sms.sens.from"),
					List.of("settings.update", "", "sms.sens.access_key,sms.sens.from"));
		assertThat(output.getAll()).doesNotContain(SECRET);
	}

	/** 쿠키 세션의 관리자 체인이다 — CSRF 토큰 없는 저장·시험 발송은 403 이고 아무것도 바뀌거나 나가지 않는다. */
	@Test
	void CSRF_토큰이_없으면_저장도_시험_발송도_403() throws Exception {
		Who admin = as("a215-csrf@ondolith.test", "admin", "198.51.100.39");
		f.reauthAt(admin.http(), Instant.now());
		String[] lines = { "X-Origin-Verify: " + SiteFixture.ORIGIN_SECRET, "X-Forwarded-For: 198.51.100.39" };
		HttpResponse<String> save = admin.http().send("POST", "/api/admin/sms", "application/json",
				body("CSRFACCESSKEY", "", "", "").getBytes(java.nio.charset.StandardCharsets.UTF_8), false, false, lines);
		assertThat(save.statusCode()).as(save.body()).isEqualTo(403);
		HttpResponse<String> test = admin.http().send("POST", "/api/admin/sms/test", "application/json",
				"{\"phone\":\"01000009004\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8), false, false, lines);
		assertThat(test.statusCode()).as(test.body()).isEqualTo(403);
		assertThat(rows("SELECT key FROM settings WHERE value = 'CSRFACCESSKEY'")).isEmpty();
		assertThat(f.ctx.getBean(ExamplePhones.class).waiting("01000009004")).isZero();
		// 같은 요청에 CSRF 토큰만 더하면 통한다 — 403 의 까닭이 CSRF 다
		assertThat(admin.http().send("POST", "/api/admin/sms/test", "application/json",
				"{\"phone\":\"01000009004\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8), false, true, lines).statusCode()).isEqualTo(200);
		assertThat(f.ctx.getBean(ExamplePhones.class).next("01000009004", 5)).isEqualTo(SmsSettingsController.TEST_TEXT);
	}

	@Test
	void 칸_검사는_422() throws Exception {
		Who admin = as("a215-fields@ondolith.test", "admin", "198.51.100.37");
		f.reauthAt(admin.http(), Instant.now());
		HttpResponse<String> r = admin.post("/api/admin/sms", body("A".repeat(201), "B".repeat(201), "ncp:sms:kr:0.fake", "010-0000-0000"));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
		assertThat(r.body()).contains("\"access_key\"").contains("\"secret_key\"").contains("SENS 콘솔의 값 그대로").contains("발신번호는 숫자만");
		assertThat(admin.post("/api/admin/sms", body("has space", "", "", "")).statusCode()).isEqualTo(422);
		assertThat(rows("SELECT action FROM operation_logs WHERE actor_user_id = ? AND action NOT LIKE 'auth.%'", admin.id())).isEmpty();
	}

	@Test
	void 시험_발송은_넣은_번호로_보내고_실패도_200_이며_계정당_시간_5번() throws Exception {
		ExamplePhones phones = f.ctx.getBean(ExamplePhones.class);
		Who admin = as("a215-test@ondolith.test", "admin", "198.51.100.38");
		HttpResponse<String> bad = admin.post("/api/admin/sms/test", "{\"phone\":\"02-000-0000\"}");
		assertThat(bad.statusCode()).isEqualTo(422);
		assertThat(bad.body()).contains("\"phone\"");
		String to = "01000009002";
		HttpResponse<String> ok = admin.post("/api/admin/sms/test", "{\"phone\":\"010-0000-9002\"}");
		assertThat(ok.statusCode()).as(ok.body()).isEqualTo(200);
		assertThat(ok.body()).contains("\"sent\":true").contains(Phones.mask(to) + " 로 시험 문자를 보냈습니다").doesNotContain(to);
		assertThat(phones.next(to, 5)).isEqualTo(SmsSettingsController.TEST_TEXT);
		String failing = "01000009003";
		phones.sendFails.add(failing);
		HttpResponse<String> fail = admin.post("/api/admin/sms/test", "{\"phone\":\"" + failing + "\"}");
		assertThat(fail.statusCode()).isEqualTo(200);
		assertThat(fail.body()).contains("\"sent\":false").contains("발송에 실패했습니다: ").doesNotContain(failing);
		for (int i = 0; i < 3; i++) {
			assertThat(admin.post("/api/admin/sms/test", "{\"phone\":\"" + to + "\"}").statusCode()).isEqualTo(200);
		}
		HttpResponse<String> six = admin.post("/api/admin/sms/test", "{\"phone\":\"" + to + "\"}");
		assertThat(six.statusCode()).isEqualTo(429);
		assertThat(six.headers().firstValue("Retry-After")).isPresent();
		assertThat(rows("SELECT action FROM operation_logs WHERE actor_user_id = ? AND action NOT LIKE 'auth.%'", admin.id())).as("시험 발송은 로그를 남기지 않는다").isEmpty();
	}

	/** 문자 로그인이 켜졌는데 발송 함수도 SENS 설정도 없으면 화면이 경고한다(원문 §8). */
	@Test
	void 보낼_길이_없을_때만_경고한다() {
		SiteExtension login = new SiteExtension(List.of(), p -> java.util.Optional.empty(), null);
		Map<String, String> full = Map.of(SensSms.ACCESS_KEY, "a", SensSms.SECRET_KEY, "s", SensSms.SERVICE_ID, "x", SensSms.FROM, "010");
		assertThat(SmsQueue.noSender(login, Map.of())).isTrue();
		assertThat(SmsQueue.noSender(login, full)).isFalse();
		assertThat(SmsQueue.noSender(new SiteExtension(List.of(), p -> java.util.Optional.empty(), (to, text) -> {
		}), Map.of())).isFalse();
		assertThat(SmsQueue.noSender(new SiteExtension(List.of()), Map.of())).isFalse();
		assertThat(SmsQueue.noSender(null, Map.of())).isFalse();
	}
}
