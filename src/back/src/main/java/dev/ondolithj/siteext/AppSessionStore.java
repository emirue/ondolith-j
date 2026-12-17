package dev.ondolithj.siteext;

import dev.ondolithj.site.AppSessions;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 앱 토큰(사이트 확장 스펙 3.3, 원문 internal/applogin). JDK SecureRandom 32바이트(base64url)를 주고 SHA-256 만 저장한다. 유휴 180일 — 쓰는 동안 「지금 +
 * 180일」로 1분에 한 번 늘리고, 끝난 토큰은 늘리지 않는다. 절대 상한은 두지 않는다(원문 운영자 요구). 시한은 DB 의 now() 로 잰다.
 */
@Component
class AppSessionStore implements AppSessions {

	/** verify 의 200 본문. 토큰은 이 응답에만 있다(no-store). expires_at 은 첫 만료다 — 쓰는 동안 늘어난다. */
	record AppToken(String token, OffsetDateTime expiresAt) {

		@Override
		public String toString() {
			return "AppToken[expiresAt=" + expiresAt + "]";
		}
	}

	private static final SecureRandom RANDOM = new SecureRandom();

	private final JdbcClient jdbc;

	AppSessionStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** subject(PhoneLookup 이 돌려준 값)의 새 토큰. 지난 행은 여기서 치운다. */
	AppToken start(String subject) {
		if (subject == null || subject.isEmpty() || subject.codePointCount(0, subject.length()) > 200) {
			throw new IllegalStateException("PhoneLookup 이 돌려준 대상은 1~200자여야 합니다");
		}
		byte[] raw = new byte[32];
		RANDOM.nextBytes(raw);
		String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
		jdbc.sql("DELETE FROM app_sessions WHERE expires_at <= now()").update();
		OffsetDateTime expires = jdbc.sql("INSERT INTO app_sessions (token_hash, subject, expires_at) VALUES (?, ?, now() + interval '180 days') RETURNING expires_at")
			.params(AppKeys.hash(token), subject)
			.query(OffsetDateTime.class)
			.single();
		return new AppToken(token, expires);
	}

	/** 살아 있는 토큰의 대상. 마지막 사용과 만료는 1분에 한 번만 고친다 — 요청마다 쓰면 화면 하나가 쓰기 하나를 더 한다. */
	Optional<String> subject(String token) {
		record Row(String subject, boolean stale) {
		}
		byte[] hash = AppKeys.hash(token);
		Optional<Row> row = jdbc.sql("""
				SELECT subject, (last_used_at IS NULL OR last_used_at < now() - interval '1 minute') AS stale
				FROM app_sessions WHERE token_hash = ? AND expires_at > now()
				""").param(hash).query(Row.class).optional();
		row.filter(Row::stale).ifPresent(r -> touch(hash));
		return row.map(Row::subject);
	}

	/** 늘린다. 끝난 행은 건드리지 않는다 — 조회가 「살아 있다」를 본 직후 끝났어도 되살리지 않는다. */
	int touch(byte[] hash) {
		return jdbc.sql("UPDATE app_sessions SET last_used_at = now(), expires_at = now() + interval '180 days' WHERE token_hash = ? AND expires_at > now()")
			.param(hash)
			.update();
	}

	/** 앱의 로그아웃. 없는 토큰도 조용히 지나간다. */
	void end(String token) {
		jdbc.sql("DELETE FROM app_sessions WHERE token_hash = ?").param(AppKeys.hash(token)).update();
	}

	@Override
	public int endAll(String subject) {
		return jdbc.sql("DELETE FROM app_sessions WHERE subject = ?").param(subject).update();
	}
}
