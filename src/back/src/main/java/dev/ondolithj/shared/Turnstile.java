package dev.ondolithj.shared;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 공개 폼의 Cloudflare Turnstile 확인(FR-216, 6-G — 원문 60-security 「공개 폼 스팸 방지」). 사이트 키와 봉인된 비밀 키가 둘 다 있을 때만 켜진다 —
 * 위젯(/api/site)과 서버 검사가 같은 판정({@link #siteKey})을 본다. 꺼져 있으면 바깥 호출이 없다. 켜져 있으면 닫힌 쪽으로 실패한다: 토큰 없음·거부는 422,
 * 확인할 수 없음(불통·시한·비밀 키 오류·모르는 응답·열 수 없는 비밀 키)은 502(원문 GAP-35 를 닫는다). 토큰·비밀 키·응답 몸을 로그에 쓰지 않는다.
 */
@Component
public class Turnstile {

	private static final Logger log = LoggerFactory.getLogger(Turnstile.class);

	/** 요청 본문의 토큰 칸 — Cloudflare 위젯이 폼에 넣는 이름 그대로다. */
	public static final String FIELD = "cf-turnstile-response";

	public static final String SITE_KEY = "turnstile.site_key";

	public static final String SECRET_KEY = "turnstile.secret_key";

	/** Cloudflare 문서(server-side-validation, 2026-12-17 확인)의 주소. 설정으로 덮지 않는다(request-core.md 「외부 API 주소는 코드에」). */
	static final URI SITEVERIFY = URI.create("https://challenges.cloudflare.com/turnstile/v0/siteverify");

	public static final String REJECTED = Honeypot.REJECTED;

	public static final String UNAVAILABLE = "지금 확인할 수 없습니다. 잠시 뒤 다시 시도하세요.";

	/** 토큰 최대 길이(같은 문서). 넘으면 묻지 않는다. */
	private static final int MAX_TOKEN = 2048;

	/** 켜짐 판정에 읽는 설정 키. */
	public static final List<String> KEYS = List.of(SITE_KEY, SECRET_KEY);

	/** 방문자 쪽 거부 코드(같은 문서의 오류 코드 표). 그 밖의 코드는 우리 쪽 오류이거나 모르는 응답이라 502 다. */
	private static final Set<String> VISITOR = Set.of("missing-input-response", "invalid-input-response", "timeout-or-duplicate");

	private static final JsonMapper JSON = JsonMapper.builder().build();

	/** 바깥 주소. 본 코드는 위 상수를 쓰고, 시험은 이 빈으로 127.0.0.1 의 가짜를 준다. */
	public interface Endpoint {

		URI uri();
	}

	private final JdbcClient jdbc;

	private final Seal seal;

	private final Endpoint endpoint;

	private final RestClient http;

	Turnstile(JdbcClient jdbc, Seal seal, ObjectProvider<Endpoint> endpoint,
			@Value("${ondolithj.turnstile.connect-timeout:5s}") Duration connect,
			@Value("${ondolithj.turnstile.read-timeout:10s}") Duration read) {
		this.jdbc = jdbc;
		this.seal = seal;
		this.endpoint = endpoint.getIfAvailable(() -> () -> SITEVERIFY);
		SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
		f.setConnectTimeout(connect);
		f.setReadTimeout(read);
		this.http = RestClient.builder().requestFactory(f).build();
	}

	/** 켜져 있으면 공개 사이트 키, 아니면 빈 값. 비밀 키는 행이 있는지만 본다 — 열 수 있는지는 확인 때 본다(못 열면 502). */
	public static Optional<String> siteKey(Map<String, String> settings) {
		String site = settings.getOrDefault(SITE_KEY, "");
		return site.isEmpty() || settings.get(SECRET_KEY) == null ? Optional.empty() : Optional.of(site);
	}

	/** 꺼져 있으면 아무것도 하지 않는다. 켜져 있으면 토큰을 확인하고, 통과하지 못하면 422·502 를 던진다. */
	public void check(String token) {
		Map<String, String> v = new HashMap<>();
		jdbc.sql("SELECT key, value FROM settings WHERE key IN (:keys)").param("keys", KEYS).query(rs -> {
			v.put(rs.getString(1), rs.getString(2));
		});
		check(token, v);
	}

	/** 이미 읽은 설정(KEYS 를 담은)으로 확인한다 — 가입 처리기는 settings 를 한 번만 읽는다(N-25). */
	public void check(String token, Map<String, String> v) {
		if (siteKey(v).isEmpty()) {
			return;
		}
		if (token == null || token.isEmpty() || token.length() > MAX_TOKEN) {
			throw new Refused(HttpStatus.UNPROCESSABLE_ENTITY, REJECTED);
		}
		Optional<String> secret = seal.open(SECRET_KEY, v.get(SECRET_KEY));
		if (secret.isEmpty()) {
			log.error("Turnstile 확인 불가: 저장된 비밀 키를 열 수 없음");
			throw new Refused(HttpStatus.BAD_GATEWAY, UNAVAILABLE);
		}
		MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
		form.add("secret", secret.get());
		form.add("response", token);
		JsonNode result;
		try {
			// 2xx 일 때만 몸을 읽는다 — 그 밖의 상태는 확인 불가(502)다. 판정은 success·error-codes 로만 한다
			String body = http.post().uri(endpoint.uri()).contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form)
				.exchange((req, res) -> res.getStatusCode().is2xxSuccessful()
						? new String(res.getBody().readAllBytes(), StandardCharsets.UTF_8) : null);
			result = body == null ? null : JSON.readTree(body);
		}
		catch (RuntimeException e) {
			log.error("Turnstile 확인 불가: {}", e.getClass().getSimpleName());
			throw new Refused(HttpStatus.BAD_GATEWAY, UNAVAILABLE);
		}
		if (result == null || !result.path("success").isBoolean()) {
			log.error("Turnstile 확인 불가: 알 수 없는 응답");
			throw new Refused(HttpStatus.BAD_GATEWAY, UNAVAILABLE);
		}
		if (result.get("success").asBoolean()) {
			return;
		}
		List<String> codes = result.path("error-codes").valueStream().map(JsonNode::asString).toList();
		if (!codes.isEmpty() && VISITOR.containsAll(codes)) {
			throw new Refused(HttpStatus.UNPROCESSABLE_ENTITY, REJECTED);
		}
		// 코드는 Cloudflare 의 상수다. 그래도 로그 주입을 막으려 영문 소문자·하이픈 밖은 지운다
		log.error("Turnstile 확인 불가: {}", String.join(",", codes).replaceAll("[^a-z,-]", ""));
		throw new Refused(HttpStatus.BAD_GATEWAY, UNAVAILABLE);
	}
}
