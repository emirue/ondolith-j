package dev.ondolithj.siteext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * SENS 문자 발송(사이트 확장 스펙 3.4, 원문 internal/sms). 실제 SENS 에는 보내지 않는다 — 127.0.0.1 의 가짜 서버가 SENS 처럼 받은 경로로 서명을 다시
 * 계산한다. 서명한 경로와 실제로 나간 경로가 다르면(서비스 ID 의 : 가 인코딩되는 등) 여기서 걸린다.
 */
class SensSmsTest {

	static final String SERVICE = "ncp:sms:kr:123456789012:ondo-test";

	static final SensSms.Config CONFIG = new SensSms.Config("AKEYEXAMPLE", "SECRETEXAMPLE", SERVICE, "0212345678");

	static final Clock FIXED = Clock.fixed(Instant.ofEpochMilli(1700000000000L), ZoneOffset.UTC);

	static final JsonMapper JSON = JsonMapper.builder().build();

	HttpServer server;

	final List<Received> got = new CopyOnWriteArrayList<>();

	final AtomicInteger hits = new AtomicInteger();

	record Received(String method, String rawPath, Map<String, List<String>> headers, JsonNode body) {
	}

	@AfterEach
	void stop() {
		if (server != null) {
			server.stop(0);
		}
	}

	/** 공식 문서 「common-ncpapi」의 규칙: Base64(HmacSHA256(시크릿, "METHOD URI\nTIMESTAMP\nACCESSKEY")). */
	static String sign(String secret, String message) throws Exception {
		Mac mac = Mac.getInstance("HmacSHA256");
		mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
		return java.util.Base64.getEncoder().encodeToString(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
	}

	/** SENS 처럼 받는다: 받은 raw 경로로 서명을 다시 계산하고, 맞으면 status·body 로 답한다. */
	SensSms fake(int status, String body) throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", ex -> {
			hits.incrementAndGet();
			byte[] in = ex.getRequestBody().readAllBytes();
			String rawPath = ex.getRequestURI().getRawPath();
			var h = ex.getRequestHeaders();
			String expected;
			try {
				expected = sign("SECRETEXAMPLE", ex.getRequestMethod() + " " + ex.getRequestURI().getRawPath() + "\n"
						+ h.getFirst("x-ncp-apigw-timestamp") + "\n" + h.getFirst("x-ncp-iam-access-key"));
			}
			catch (Exception e) {
				throw new IOException(e);
			}
			int code = status;
			byte[] out = body.getBytes(StandardCharsets.UTF_8);
			if (!expected.equals(h.getFirst("x-ncp-apigw-signature-v2"))) {
				code = 401;
				out = "{\"errorMessage\":\"signature\"}".getBytes(StandardCharsets.UTF_8);
			}
			else {
				got.add(new Received(ex.getRequestMethod(), rawPath, Map.copyOf(h), JSON.readTree(in)));
			}
			ex.sendResponseHeaders(code, out.length);
			ex.getResponseBody().write(out);
			ex.close();
		});
		server.start();
		return new SensSms(URI.create("http://127.0.0.1:" + server.getAddress().getPort()), Duration.ofSeconds(2),
				Duration.ofSeconds(2), FIXED);
	}

	/** 기대값은 이 코드가 아니라 openssl 로 구했다(원문 sens_test.go 와 같은 입력·같은 값): printf 'POST /sms/v2/services/ncp:sms:kr:123456789012:ondo-test/messages\n1700000000000\nAKEYEXAMPLE' | openssl dgst -sha256 -hmac 'SECRETEXAMPLE' -binary | openssl base64 */
	@Test
	void 서명은_문서_규칙대로_openssl_로_계산한_값과_같다() {
		assertThat(SensSms.signature("SECRETEXAMPLE", "POST", "/sms/v2/services/" + SERVICE + "/messages", "1700000000000", "AKEYEXAMPLE"))
			.isEqualTo("4jcRNK97GRICsrAsSdJQMNYIQdcCCYFhotIfZ/fGI84=");
	}

	@Test
	void 문서의_요청_모양으로_보내고_202_면_접수다() throws Exception {
		SensSms sens = fake(202, "{\"requestId\":\"r1\",\"statusCode\":\"202\",\"statusName\":\"success\"}");
		sens.send(CONFIG, "01000000001", "[사이트] 인증번호 123456 (5분)");
		assertThat(got).hasSize(1);
		Received r = got.get(0);
		assertThat(r.method()).isEqualTo("POST");
		// 서비스 ID 의 : 는 인코딩되지 않은 채 나가고, 그 경로로 서명했다(가짜 서버가 다시 계산해 받았다)
		assertThat(r.rawPath()).isEqualTo("/sms/v2/services/" + SERVICE + "/messages");
		assertThat(header(r, "x-ncp-apigw-timestamp")).isEqualTo("1700000000000");
		assertThat(header(r, "x-ncp-iam-access-key")).isEqualTo("AKEYEXAMPLE");
		assertThat(header(r, "x-ncp-apigw-signature-v2")).isEqualTo("4jcRNK97GRICsrAsSdJQMNYIQdcCCYFhotIfZ/fGI84=");
		assertThat(header(r, "Content-Type")).startsWith("application/json");
		assertThat(r.body().get("type").asString()).isEqualTo("SMS");
		assertThat(r.body().get("from").asString()).isEqualTo("0212345678");
		assertThat(r.body().get("content").asString()).isEqualTo("[사이트] 인증번호 123456 (5분)");
		assertThat(r.body().get("messages")).hasSize(1);
		assertThat(r.body().get("messages").get(0).get("to").asString()).isEqualTo("01000000001");
	}

	static String header(Received r, String name) {
		return r.headers().entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name)).findFirst()
			.map(e -> e.getValue().get(0)).orElse(null);
	}

	@Test
	void 접수하지_않으면_SENS_의_답을_그대로_말하고_시크릿은_없다() throws Exception {
		for (Map.Entry<Integer, String> c : Map.of(401, "{\"errorMessage\":\"Authentication Failed\"}", 500, "oops", 400,
				"{\"error\":\"bad\"}").entrySet()) {
			stop();
			SensSms sens = fake(c.getKey(), c.getValue());
			assertThatThrownBy(() -> sens.send(CONFIG, "01000000001", "x")).hasMessageContaining(Integer.toString(c.getKey()))
				.hasMessageContaining(c.getValue())
				.hasMessageNotContaining("SECRETEXAMPLE");
		}
		// HTTP 202 인데 본문의 statusCode 가 202 가 아니면 접수가 아니다
		stop();
		SensSms partial = fake(202, "{\"statusCode\":\"400\",\"statusName\":\"fail\"}");
		assertThatThrownBy(() -> partial.send(CONFIG, "01000000001", "x")).hasMessageContaining("\"statusCode\":\"400\"");
	}

	@Test
	void 가짜_서버는_틀린_서명을_거절한다() throws Exception {
		SensSms sens = fake(202, "{\"statusCode\":\"202\"}");
		SensSms.Config other = new SensSms.Config("AKEYEXAMPLE", "OTHER", SERVICE, "0212345678");
		assertThatThrownBy(() -> sens.send(other, "01000000001", "x")).hasMessageContaining("401");
		assertThat(got).isEmpty();
	}

	@Test
	void 답이_없으면_읽기_시한에서_끊는다() throws Exception {
		CountDownLatch release = new CountDownLatch(1);
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", ex -> {
			ex.getRequestBody().readAllBytes();
			try {
				release.await(10, TimeUnit.SECONDS);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			ex.close();
		});
		server.setExecutor(java.util.concurrent.Executors.newSingleThreadExecutor());
		server.start();
		SensSms slow = new SensSms(URI.create("http://127.0.0.1:" + server.getAddress().getPort()), Duration.ofSeconds(2),
				Duration.ofMillis(300), FIXED);
		long started = System.nanoTime();
		try {
			assertThatThrownBy(() -> slow.send(CONFIG, "01000000001", "x")).hasMessageContaining("SENS 에 닿지 못했습니다");
			assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
		}
		finally {
			release.countDown();
		}
	}

	/** 호스트는 고정이지만 서비스 ID 는 경로에 들어간다 — / ? # . 로 다른 API 를 부르게 두지 않는다. 설정이 비면 보내지 않는다. */
	@Test
	void 비었거나_경로를_바꿀_수_있는_설정이면_보내지_않는다() throws Exception {
		SensSms sens = fake(202, "{\"statusCode\":\"202\"}");
		Map<String, UnaryOperator<SensSms.Config>> bad = Map.of(
				"액세스 키 없음", c -> new SensSms.Config("", c.secretKey(), c.serviceId(), c.from()),
				"시크릿 없음", c -> new SensSms.Config(c.accessKey(), "", c.serviceId(), c.from()),
				"서비스 ID 없음", c -> new SensSms.Config(c.accessKey(), c.secretKey(), "", c.from()),
				"발신번호 없음", c -> new SensSms.Config(c.accessKey(), c.secretKey(), c.serviceId(), ""),
				"서비스 ID 에 /", c -> new SensSms.Config(c.accessKey(), c.secretKey(), "ncp:sms:kr:1:a/../../x", c.from()),
				"서비스 ID 에 ?", c -> new SensSms.Config(c.accessKey(), c.secretKey(), "ncp:sms:kr:1:a?x=1", c.from()),
				"서비스 ID 에 #", c -> new SensSms.Config(c.accessKey(), c.secretKey(), "ncp:sms:kr:1:a#x", c.from()),
				"서비스 ID 에 .", c -> new SensSms.Config(c.accessKey(), c.secretKey(), "ncp:sms:kr:1:..", c.from()),
				"발신번호에 글자", c -> new SensSms.Config(c.accessKey(), c.secretKey(), c.serviceId(), "02-1234-5678"));
		bad.forEach((name, edit) -> assertThatThrownBy(() -> sens.send(edit.apply(CONFIG), "01000000001", "x")).as(name)
			.isInstanceOf(IllegalStateException.class));
		assertThatThrownBy(() -> sens.send(CONFIG, "010-0000-0001", "x")).as("받는 번호에 글자").isInstanceOf(IllegalStateException.class);
		assertThat(hits.get()).as("거절해야 할 설정으로 SENS 에 닿았다").isZero();
		assertThatThrownBy(() -> sens.send(new SensSms.Config("", "", "", ""), "01000000001", "x"))
			.isInstanceOf(SensSms.NotConfigured.class);
	}

	@Test
	void 설정_record_의_글자에는_시크릿이_없다() {
		assertThat(CONFIG.toString()).doesNotContain("SECRETEXAMPLE").contains("AKEYEXAMPLE");
	}
}
