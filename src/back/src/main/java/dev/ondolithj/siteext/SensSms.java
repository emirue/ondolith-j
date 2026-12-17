package dev.ondolithj.siteext;

import dev.ondolithj.shared.Seal;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 네이버 클라우드 SENS 문자 발송(사이트 확장 스펙 3.4, 원문 internal/sms — 공식 문서 sens-sms-send·sens-overview·common-ncpapi, 2026-12-17 확인). 접수(202)까지만
 * 본다 — 실제 도착은 비동기다. 호스트는 고정이다: 관리자가 넣는 것은 키·서비스 ID·발신번호뿐이라 저장된 키를 남의 서버로 보낼 길이 없다. 시크릿은 어떤 오류 문구에도
 * 넣지 않는다.
 */
@Component
class SensSms {

	static final URI HOST = URI.create("https://sens.apigw.ntruss.com");

	static final String ACCESS_KEY = "sms.sens.access_key";

	/** 봉인한다(Seal, AAD = 이 키 이름). */
	static final String SECRET_KEY = "sms.sens.secret_key";

	static final String SERVICE_ID = "sms.sens.service_id";

	static final String FROM = "sms.sens.from";

	static final List<String> KEYS = List.of(ACCESS_KEY, SECRET_KEY, SERVICE_ID, FROM);

	/** 서비스 ID 는 경로에 들어간다 — / ? # . 를 받으면 다른 API 를 부르게 된다. */
	static final Pattern SERVICE = Pattern.compile("^[A-Za-z0-9:_-]+$");

	/** SENS 의 from·to 는 숫자만이다. */
	static final Pattern NUMBER = Pattern.compile("^[0-9]{3,16}$");

	private static final JsonMapper JSON = JsonMapper.builder().build();

	record Config(String accessKey, String secretKey, String serviceId, String from) {

		@Override
		public String toString() {
			return "Config[accessKey=" + accessKey + ", serviceId=" + serviceId + ", from=" + from + "]";
		}
	}

	/** 네 칸 중 하나라도 비었다 — 발송 실패로 작업 로그에 남기지 않는다(기동 경고·A-215 가 말한다, 원문 smsFailureEntry). */
	static final class NotConfigured extends IllegalStateException {

		NotConfigured() {
			super("SENS 설정이 비어 있습니다 — 액세스 키·시크릿 키·서비스 ID·발신번호");
		}
	}

	private final URI host;

	private final RestClient http;

	private final Clock clock;

	SensSms() {
		this(HOST, Duration.ofSeconds(5), Duration.ofSeconds(10), Clock.systemUTC());
	}

	/**
	 * 시험이 127.0.0.1 의 가짜 서버·짧은 시한·고정 시계를 준다. 연결·읽기 시한은 Turnstile 과 같은 RestClient 모양이되 JDK HttpClient 로 보낸다 —
	 * HttpURLConnection(Turnstile 의 팩토리)은 본문을 흘려 보낸 POST 의 401 에서 오류 본문을 내주지 않아 SENS 의 까닭(Authentication Failed)을 잃는다(시험으로 확인).
	 */
	SensSms(URI host, Duration connect, Duration read, Clock clock) {
		this.host = host;
		this.clock = clock;
		JdkClientHttpRequestFactory f = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(connect).build());
		f.setReadTimeout(read);
		this.http = RestClient.builder().requestFactory(f).build();
	}

	/** A-215 의 저장값. 행이 없는 칸은 빠진다. */
	static Map<String, String> read(JdbcClient jdbc) {
		Map<String, String> v = new HashMap<>();
		jdbc.sql("SELECT key, value FROM settings WHERE key IN (:keys)").param("keys", KEYS).query(rs -> {
			v.put(rs.getString(1), rs.getString(2));
		});
		return v;
	}

	/** 저장값으로 만든 설정. 빈 칸은 빈 글자다(보낼 때 NotConfigured). 시크릿이 있는데 열 수 없으면 던진다 — 봉인 키가 바뀐 설치다. */
	static Config config(Map<String, String> v, Seal seal) {
		String sealed = v.get(SECRET_KEY);
		String secret = sealed == null ? "" : seal.open(SECRET_KEY, sealed)
			.orElseThrow(() -> new IllegalStateException("저장된 SENS 시크릿 키를 열 수 없습니다 — A-215 에서 다시 넣으세요"));
		return new Config(v.getOrDefault(ACCESS_KEY, ""), secret, v.getOrDefault(SERVICE_ID, ""), v.getOrDefault(FROM, ""));
	}

	static boolean configured(Map<String, String> v) {
		return KEYS.stream().allMatch(k -> !v.getOrDefault(k, "").isBlank());
	}

	/** 한 번호로 한 통. 접수가 아니면 SENS 가 돌려준 상태·본문(1 KiB 까지)을 담아 던진다. */
	void send(Config c, String to, String text) {
		if (c.accessKey().isBlank() || c.secretKey().isBlank() || c.serviceId().isBlank() || c.from().isBlank()) {
			throw new NotConfigured();
		}
		if (!SERVICE.matcher(c.serviceId()).matches()) {
			throw new IllegalStateException("서비스 ID 의 모양이 아닙니다(ncp:sms:kr:…:…)");
		}
		if (!NUMBER.matcher(c.from()).matches() || !NUMBER.matcher(to).matches()) {
			throw new IllegalStateException("발신·수신 번호는 숫자만입니다");
		}
		// 템플릿 변수로 넣지 않는다 — 인코딩되면 서명한 경로와 나가는 경로가 달라진다. 서명은 실제로 나가는 raw 경로로 한다
		URI uri = URI.create(host + "/sms/v2/services/" + c.serviceId() + "/messages");
		String ts = Long.toString(clock.millis());
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("type", "SMS");
		body.put("from", c.from());
		body.put("content", text);
		body.put("messages", List.of(Map.of("to", to)));
		record Answer(int status, String body) {
		}
		Answer a;
		try {
			a = http.post()
				.uri(uri)
				.contentType(new MediaType(MediaType.APPLICATION_JSON, StandardCharsets.UTF_8))
				.header("x-ncp-apigw-timestamp", ts)
				.header("x-ncp-iam-access-key", c.accessKey())
				.header("x-ncp-apigw-signature-v2", signature(c.secretKey(), "POST", uri.getRawPath(), ts, c.accessKey()))
				.body(JSON.writeValueAsString(body))
				.exchange((req, res) -> new Answer(res.getStatusCode().value(),
						new String(res.getBody().readNBytes(1024), StandardCharsets.UTF_8).strip()));
		}
		catch (RestClientException e) {
			throw new IllegalStateException("SENS 에 닿지 못했습니다: " + e.getMostSpecificCause().getClass().getSimpleName());
		}
		if (a.status() != 202 || !"202".equals(statusCode(a.body()))) {
			throw new IllegalStateException("SENS 가 접수하지 않았습니다 — HTTP " + a.status() + " " + a.body());
		}
	}

	private static String statusCode(String body) {
		try {
			return JSON.readTree(body).path("statusCode").asString("");
		}
		catch (RuntimeException e) {
			return "";
		}
	}

	/** x-ncp-apigw-signature-v2: Base64(HmacSHA256(시크릿, "METHOD URI\nTIMESTAMP\nACCESSKEY")) — common-ncpapi 「Create signature」. */
	static String signature(String secret, String method, String uri, String ts, String accessKey) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			return Base64.getEncoder()
				.encodeToString(mac.doFinal((method + " " + uri + "\n" + ts + "\n" + accessKey).getBytes(StandardCharsets.UTF_8)));
		}
		catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}
}
