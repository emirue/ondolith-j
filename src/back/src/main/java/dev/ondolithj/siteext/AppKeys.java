package dev.ondolithj.siteext;

import dev.ondolithj.site.AppCaller;
import dev.ondolithj.site.Auth;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Component;

/**
 * 앱 키(사이트 확장 스펙 3.1, 원문 A-213): JDK SecureRandom 32바이트를 base64url 로 주고 SHA-256 만 저장한다. 직접 만드는 것은 표 조회뿐이다.
 * AuthenticationProvider 빈으로 두지 않는다 — 빈이 하나뿐이면 Spring Security 가 전역 인증 관리자에 넣어 코어 구성을 바꾼다. 앱 체인이 authenticate 를 부른다.
 */
@Component
class AppKeys {

	record IssuedAppKey(UUID id, String name, String key) {
	}

	private static final SecureRandom RANDOM = new SecureRandom();

	private final JdbcClient jdbc;

	AppKeys(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** 원문은 돌려줄 뿐 저장하지 않는다 — 발급 응답에서 한 번만 보인다. */
	IssuedAppKey issue(String name, UUID by) {
		byte[] raw = new byte[32];
		RANDOM.nextBytes(raw);
		String key = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
		UUID id = jdbc.sql("INSERT INTO api_keys (name, key_hash, created_by) VALUES (?, ?, ?) RETURNING id")
			.params(name, hash(key), by)
			.query(UUID.class)
			.single();
		return new IssuedAppKey(id, name, key);
	}

	static byte[] hash(String key) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	/** 폐기되지 않은 키면 APP 권한의 인증 결과(details 는 키 ID — (키, IP) 상한). 마지막 사용은 1분에 한 번만 고친다(3.1). */
	Authentication authenticate(Authentication request) {
		record Row(UUID id, String name) {
		}
		Row row = jdbc.sql("SELECT id, name FROM api_keys WHERE key_hash = ? AND revoked_at IS NULL")
			.param(hash((String) request.getCredentials()))
			.query(Row.class)
			.optional()
			.orElseThrow(() -> new BadCredentialsException("앱 키가 맞지 않습니다"));
		jdbc.sql("UPDATE api_keys SET last_used_at = now() WHERE id = ? AND (last_used_at IS NULL OR last_used_at < now() - interval '1 minute')")
			.param(row.id())
			.update();
		UsernamePasswordAuthenticationToken done = UsernamePasswordAuthenticationToken.authenticated(new AppCaller(row.name(), null),
				null, List.of(new SimpleGrantedAuthority(Auth.APP.name())));
		done.setDetails(row.id());
		return done;
	}
}
