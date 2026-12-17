package dev.ondolithj.auth;

import dev.ondolithj.mail.MailLinks;
import dev.ondolithj.shared.Seal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.client.endpoint.RestClientAuthorizationCodeTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationExchange;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationResponse;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestTemplate;

/**
 * 소셜 로그인의 바깥 쪽(소셜 로그인 스펙 「구조」). 설정(A-206)은 요청마다 읽고, Spring Security 의 부품으로 인가 주소를 만들고 코드를 교환한다.
 * 프로바이더가 보낸 글(오류 설명·토큰·사용자 정보)은 로그에 남기지 않는다 — Spring 의 예외 메시지에 섞여 오므로 예외도 남기지 않는다.
 */
@Component
public class SocialClient {

	private static final Logger log = LoggerFactory.getLogger(SocialClient.class);

	/** 한 프로바이더의 저장된 설정. secret 은 열린 값이고, 저장돼 있는데 열 수 없으면 unreadable 이다. */
	public record Stored(String clientId, boolean secretSet, boolean unreadable, Optional<String> secret, boolean enabled) {

		/** 켜져 있고 키 둘이 쓸 수 있다 — 로그인 단추가 나온다. */
		public boolean active() {
			return enabled && !clientId.isEmpty() && secret.isPresent();
		}

		@Override
		public String toString() {
			return "Stored[clientId=" + clientId + ", secretSet=" + secretSet + ", enabled=" + enabled + "]";
		}
	}

	private final JdbcClient jdbc;

	private final Seal seal;

	private final MailLinks links;

	private final SocialProvider.Addresses addresses;

	private final RestClientAuthorizationCodeTokenResponseClient tokens = new RestClientAuthorizationCodeTokenResponseClient();

	private final DefaultOAuth2UserService users = new DefaultOAuth2UserService();

	SocialClient(JdbcClient jdbc, Seal seal, MailLinks links, ObjectProvider<SocialProvider.Addresses> addresses,
			@Value("${ondolithj.social.connect-timeout:5s}") Duration connect,
			@Value("${ondolithj.social.read-timeout:10s}") Duration read) {
		this.jdbc = jdbc;
		this.seal = seal;
		this.links = links;
		this.addresses = addresses.getIfAvailable(() -> SocialProvider.REAL);
		SimpleClientHttpRequestFactory http = new SimpleClientHttpRequestFactory();
		http.setConnectTimeout(connect);
		http.setReadTimeout(read);
		// 바꾸는 것은 시한뿐이다 — 변환기·오류 처리기는 Spring 기본값(7.1.2 소스)과 같다
		tokens.setRestClient(RestClient.builder().requestFactory(http).configureMessageConverters(c -> {
			c.addCustomConverter(new FormHttpMessageConverter());
			c.addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter());
		}).defaultStatusHandler(new OAuth2ErrorResponseErrorHandler()).build());
		// 네이버 토큰 발급은 state 를 함께 받는다(네이버 로그인 API 명세의 예)
		tokens.addParametersConverter(this::naverState);
		RestTemplate template = new RestTemplate(http);
		template.setErrorHandler(new OAuth2ErrorResponseErrorHandler());
		users.setRestOperations(template);
	}

	private MultiValueMap<String, String> naverState(OAuth2AuthorizationCodeGrantRequest grant) {
		MultiValueMap<String, String> p = new LinkedMultiValueMap<>();
		if (SocialProvider.NAVER.key().equals(grant.getClientRegistration().getRegistrationId())) {
			p.add("state", grant.getAuthorizationExchange().getAuthorizationRequest().getState());
		}
		return p;
	}

	/** 세 프로바이더의 설정을 질의 하나로 읽는다. */
	public Map<SocialProvider, Stored> read() {
		List<String> keys = new ArrayList<>();
		for (SocialProvider p : SocialProvider.values()) {
			keys.addAll(List.of(p.clientIdKey(), p.secretKey(), p.enabledKey()));
		}
		Map<String, String> v = new HashMap<>();
		jdbc.sql("SELECT key, value FROM settings WHERE key IN (:keys)").param("keys", keys).query(rs -> {
			v.put(rs.getString(1), rs.getString(2));
		});
		Map<SocialProvider, Stored> out = new HashMap<>();
		for (SocialProvider p : SocialProvider.values()) {
			String sealed = v.get(p.secretKey());
			Optional<String> secret = sealed == null ? Optional.empty() : seal.open(p.secretKey(), sealed);
			out.put(p, new Stored(v.getOrDefault(p.clientIdKey(), ""), sealed != null, sealed != null && secret.isEmpty(), secret,
					"true".equals(v.get(p.enabledKey()))));
		}
		return out;
	}

	/** 로그인 단추가 나오는 프로바이더(코드의 차례). */
	public List<SocialProvider> active() {
		Map<SocialProvider, Stored> stored = read();
		return Arrays.stream(SocialProvider.values()).filter(p -> stored.get(p).active()).toList();
	}

	/** 콜백 주소 — 설정 파일의 사이트 주소 + 경로다. 요청의 Host 를 쓰지 않는다(메일 링크와 같은 규칙). */
	public String callback(SocialProvider p) {
		return links.link("/api/auth/social/" + p.key() + "/callback", null).toString();
	}

	/** 켜져 있고 키가 쓸 수 있을 때만. */
	Optional<ClientRegistration> registration(SocialProvider p) {
		Stored s = read().get(p);
		if (!s.active()) {
			return Optional.empty();
		}
		SocialProvider.Endpoints e = addresses.of(p);
		return Optional.of(ClientRegistration.withRegistrationId(p.key()).clientId(s.clientId()).clientSecret(s.secret().get())
			.clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_POST)
			.authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).redirectUri(callback(p))
			.scope(p.scopes()).authorizationUri(e.authorize()).tokenUri(e.token()).userInfoUri(e.userInfo())
			.userNameAttributeName(p.userNameAttribute()).build());
	}

	/** 프로바이더로 보낼 인가 주소. state 는 부르는 쪽이 만들어 세션에 둔 값이다. */
	static String authorizeUrl(ClientRegistration r, String state) {
		return request(r, state).getAuthorizationRequestUri();
	}

	private static OAuth2AuthorizationRequest request(ClientRegistration r, String state) {
		return OAuth2AuthorizationRequest.authorizationCode().authorizationUri(r.getProviderDetails().getAuthorizationUri())
			.clientId(r.getClientId()).redirectUri(r.getRedirectUri()).scopes(r.getScopes()).state(state).build();
	}

	/** 코드를 교환하고 사용자 정보에서 식별자를 읽는다. 어느 단계든 실패하면 빈 값이다. 프로바이더의 글은 남기지 않는다. */
	Optional<String> uid(SocialProvider p, ClientRegistration r, String code, String state) {
		try {
			OAuth2AuthorizationExchange exchange = new OAuth2AuthorizationExchange(request(r, state),
					OAuth2AuthorizationResponse.success(code).redirectUri(r.getRedirectUri()).state(state).build());
			var token = tokens.getTokenResponse(new OAuth2AuthorizationCodeGrantRequest(r, exchange)).getAccessToken();
			return p.uid(users.loadUser(new OAuth2UserRequest(r, token)).getAttributes());
		}
		catch (RuntimeException e) {
			log.warn("소셜 로그인 교환 실패: {} ({})", p.key(), e.getClass().getSimpleName());
			return Optional.empty();
		}
	}
}
