package dev.ondolithj.shared;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 인증 전 계정의 쓰기 관문(Phase 2 스펙 1.10, BQ26). 쓰기 지점(글·댓글·사진·첨부 작성)이 이 함수 하나를 부르고, 수정은 부르지 않는다.
 * 인증 필수가 켜져 있으면 미인증 계정은 로그인부터 403 이라 정상 흐름으로는 닿지 않는 겹이다 — 설정·인증 상태가 바뀐 뒤 남은 세션을 막는다.
 */
public final class Unverified {

	public static final String MESSAGE = "이메일을 확인한 뒤 쓸 수 있습니다";

	private Unverified() {
	}

	/** 인증 필수 켬 ∧ 그 계정이 인증 전. 계정 행이 없으면(그사이 지워짐) 막는다. */
	public static boolean blocks(JdbcClient jdbc, UUID userId) {
		return AuthSettings.read(jdbc).verificationRequired() && jdbc
			.sql("SELECT NOT EXISTS (SELECT 1 FROM users WHERE id = ? AND email_verified_at IS NOT NULL)")
			.param(userId)
			.query(Boolean.class)
			.single();
	}
}
