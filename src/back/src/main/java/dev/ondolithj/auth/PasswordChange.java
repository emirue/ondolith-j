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
 * 끼면 0행이다(D86 1.19). 기준 시각은 앞으로만 옮긴다. 같은 문장(CTE)이 그 사용자의 재설정 토큰을 지운다(6.2.4, I-7) — 쓰기가 0행이면
 * 지우지 않는다. 그때는 대조 뒤 강제 재설정이 끼었다는 뜻이라 방금 보낸 링크가 주인의 돌아올 길이다.
 */
@Component
class PasswordChange {

	private static final String SQL = """
			WITH u AS (
			    UPDATE users SET password_hash = ?,
			        sessions_valid_from = GREATEST(now(), sessions_valid_from + interval '1 microsecond'), updated_at = now()
			    WHERE id = ? AND is_active AND sessions_valid_from <= ?
			    RETURNING id, sessions_valid_from),
			d AS (DELETE FROM password_reset_tokens t USING u WHERE t.user_id = u.id)
			SELECT sessions_valid_from FROM u""";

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
