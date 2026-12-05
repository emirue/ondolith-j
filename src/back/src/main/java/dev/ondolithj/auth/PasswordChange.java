package dev.ondolithj.auth;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * P-109 의 쓰기 한 문장(1-E 스펙 4.3 7번). 같은 문장에서 세션이 아직 유효한지 본다 — 대조와 쓰기 사이에 회수(비활성화·기준 시각 이동)가
 * 끼면 0행이다(D86 1.19). 기준 시각은 앞으로만 옮긴다. 1-E2 가 이 문장을 CTE 로 넓혀 재설정 토큰을 함께 지운다(6.2.4, I-7).
 */
@Component
class PasswordChange {

	private static final String SQL = """
			UPDATE users SET password_hash = ?,
			    sessions_valid_from = GREATEST(now(), sessions_valid_from + interval '1 microsecond'), updated_at = now()
			WHERE id = ? AND is_active AND sessions_valid_from <= ?
			RETURNING sessions_valid_from""";

	private final JdbcClient jdbc;

	PasswordChange(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** 옮긴 기준 시각 — 이 세션의 새 authAt 이다. 0행이면 빈 값. */
	Optional<Instant> write(UUID id, String hash, Instant authAt) {
		return jdbc.sql(SQL).params(hash, id, OffsetDateTime.ofInstant(authAt, ZoneOffset.UTC))
			.query((rs, n) -> rs.getObject(1, OffsetDateTime.class).toInstant())
			.optional();
	}
}
