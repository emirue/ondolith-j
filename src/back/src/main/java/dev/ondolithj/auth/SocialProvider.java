package dev.ondolithj.auth;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * 소셜 로그인 프로바이더 셋과 그 주소(소셜 로그인 스펙 「구조」 — 코드 상수다. 관리자 화면에서 더하거나 바꾸지 못한다).
 * 주소·인증 방식·식별자 위치는 각 공식 문서(2026-12-17 확인)다: 토큰 요청은 셋 다 본문에 client_secret, 사용자 정보는 Bearer.
 * 이메일 범위를 요청하지 않는다 — 구글은 openid 다음에 profile·email 중 하나가 있어야 해서 profile 을 둔다.
 */
public enum SocialProvider {

	GOOGLE("구글", new Endpoints("https://accounts.google.com/o/oauth2/v2/auth", "https://oauth2.googleapis.com/token",
			"https://openidconnect.googleapis.com/v1/userinfo"), "sub", List.of("openid", "profile")),
	KAKAO("카카오", new Endpoints("https://kauth.kakao.com/oauth/authorize", "https://kauth.kakao.com/oauth/token",
			"https://kapi.kakao.com/v2/user/me"), "id", List.of()),
	// 사용자 정보는 {"resultcode", "message", "response": {"id"}} 이다 — 식별자가 response 안에 있다
	NAVER("네이버", new Endpoints("https://nid.naver.com/oauth2.0/authorize", "https://nid.naver.com/oauth2.0/token",
			"https://openapi.naver.com/v1/nid/me"), "response", List.of());

	public record Endpoints(String authorize, String token, String userInfo) {
	}

	/** 프로바이더의 바깥 주소. 본 코드는 위 상수({@link #REAL})를 쓰고, 시험은 이 빈으로 127.0.0.1 의 가짜 인가 서버를 준다. */
	public interface Addresses {

		Endpoints of(SocialProvider provider);
	}

	static final Addresses REAL = p -> p.endpoints;

	private final String label;

	private final Endpoints endpoints;

	private final String userNameAttribute;

	private final List<String> scopes;

	SocialProvider(String label, Endpoints endpoints, String userNameAttribute, List<String> scopes) {
		this.label = label;
		this.endpoints = endpoints;
		this.userNameAttribute = userNameAttribute;
		this.scopes = scopes;
	}

	/** 경로·설정 키·표의 provider 값(google·kakao·naver). */
	public String key() {
		return name().toLowerCase(Locale.ROOT);
	}

	public String label() {
		return label;
	}

	String userNameAttribute() {
		return userNameAttribute;
	}

	List<String> scopes() {
		return scopes;
	}

	/** 소문자 키가 정확히 같을 때만. 대소문자·공백이 다르면 없다. */
	public static Optional<SocialProvider> of(String key) {
		return Arrays.stream(values()).filter(p -> p.key().equals(key)).findFirst();
	}

	public String clientIdKey() {
		return "social." + key() + ".client_id";
	}

	/** 봉인 AAD 도 이 이름이다. */
	public String secretKey() {
		return "social." + key() + ".client_secret";
	}

	public String enabledKey() {
		return "social." + key() + ".enabled";
	}

	/** 사용자 정보에서 프로바이더 안의 식별자. 없거나 꼴이 다르면 빈 값(표의 CHECK 와 같은 1~255자). */
	Optional<String> uid(Map<String, Object> attributes) {
		Object v = attributes.get(userNameAttribute);
		if (this == NAVER) {
			v = v instanceof Map<?, ?> response ? response.get("id") : null;
		}
		String uid = v instanceof String || v instanceof Number ? v.toString() : "";
		return uid.isEmpty() || uid.length() > 255 ? Optional.empty() : Optional.of(uid);
	}
}
