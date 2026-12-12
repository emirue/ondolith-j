package dev.ondolithj.commerce.payment;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import fixture.payment.FakeGateway;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 웹훅 수신 P-905(3-E 스펙 2.1, PE-26, P3E-3). 가짜 PG(fixture.payment)를 쓰고 바깥 망을 부르지 않는다. CSRF 제외·64 KiB·쿠키 없음처럼 처리기와
 * 무관하게 참인 것부터 본다. 이 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다(shop 컨텍스트의 스캔이 닿는다).
 */
class WebhookApiTest {

	static final String HOOK = "/api/webhooks/payment/toss";

	static final String JSON = "application/json";

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().startShop(false);
		FakeGateway.configure(f);
		FakeGateway.configureWebhookKey(f);
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@BeforeEach
	void fake() {
		FakeGateway.reset();
	}

	static byte[] bytes(int n) {
		byte[] b = new byte[n];
		Arrays.fill(b, (byte) 'a');
		return b;
	}

	/** P3E-3 ④: 토큰 없는 웹훅 POST 는 CSRF 에 막히지 않고, 같은 순간 다른 공개 POST 와 뒤에 조각이 붙은 변형은 막힌다(CSRF 가 먼저). */
	@Test
	void P3E_3_4_토큰_없는_웹훅_POST_는_CSRF_403_이_아니다_다른_공개_POST_와_변형은_403() throws Exception {
		TestHttp anon = f.http();
		HttpResponse<String> hook = anon.postRaw(HOOK, "{}");
		assertThat(hook.statusCode()).as(hook.body()).isNotEqualTo(403);
		for (String p : List.of("/api/shop/payments/confirm", "/api/shop/cart/items", HOOK + "/x")) {
			assertThat(anon.postRaw(p, "{}").statusCode()).as(p).isEqualTo(403);
		}
	}

	/** 개요 4.5-5: 제외는 그 경로 하나 — 접두로 넓히지 않는다. */
	@Test
	void P3E_3_4_CSRF_제외는_SecurityConfig_에_정확히_하나() throws Exception {
		String src = Files.readString(Path.of("src/main/java/dev/ondolithj/shared/SecurityConfig.java"));
		assertThat(src.split("ignoringRequestMatchers", -1)).hasSize(2);
		assertThat(src).contains("PathPatternRequestMatcher.pathPattern(HttpMethod.POST, \"/api/webhooks/payment/{pg}\")");
	}

	@Test
	void P3E_3_5_Content_Length_64KiB_더하기_1_은_413() throws Exception {
		HttpResponse<String> r = f.http().send("POST", HOOK, JSON, bytes(65_537), false, false);
		assertThat(r.statusCode()).isEqualTo(413);
		assertThat(r.body()).doesNotContain("aaaa");
	}

	@Test
	void P3E_3_5_끝_슬래시_변형도_Content_Length_64KiB_더하기_1_에서_413() throws Exception {
		assertThat(f.http().send("POST", HOOK + "/", JSON, bytes(65_537), false, false).statusCode()).isEqualTo(413);
	}

	@Test
	void P3E_3_5_정확히_64KiB_는_413_이_아니다() throws Exception {
		assertThat(f.http().send("POST", HOOK, JSON, bytes(65_536), false, false).statusCode()).isNotEqualTo(413);
	}

	/**
	 * 세션을 읽지도 만들지도 않는다(PE-26). XSRF-TOKEN 쿠키는 실릴 수 있다 — CsrfFilter 가 제외 검사보다 먼저 토큰을 읽는다(스펙 9절 1 결과,
	 * 주 세션 결정 (가)). 경로 제외 자체는 403 없이 동작한다.
	 */
	@Test
	void P3E_3_응답에_SESSION_쿠키가_없고_세션_행이_그대로다() throws Exception {
		long sessions = f.sessions();
		TestHttp anon = f.http();
		for (byte[] body : List.of("{}".getBytes(StandardCharsets.UTF_8), bytes(65_537))) {
			HttpResponse<String> r = anon.send("POST", HOOK, JSON, body, false, false);
			assertThat(r.statusCode()).as(r.body()).isNotEqualTo(403);
			assertThat(r.headers().allValues("Set-Cookie")).as(r.statusCode() + " " + r.body())
				.noneMatch(c -> c.startsWith("SESSION="));
		}
		assertThat(anon.cookie("SESSION")).isNull();
		assertThat(f.sessions()).isEqualTo(sessions);
	}
}
