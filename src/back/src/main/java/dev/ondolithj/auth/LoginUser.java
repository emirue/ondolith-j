package dev.ondolithj.auth;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.userdetails.User;

/** 비밀번호 대조용 계정. 같은 질의로 읽은 sessions_valid_from 이 로그인 세션의 authAt 이 된다(D15 5.4). */
class LoginUser extends User {

	private final UUID id;

	private final Instant validFrom;

	private final boolean verified;

	private LoginUser(UUID id, String email, String passwordHash, Instant validFrom, boolean verified,
			boolean credentialsNonExpired) {
		super(email, passwordHash, true, true, credentialsNonExpired, true, List.of());
		this.id = id;
		this.validFrom = validFrom;
		this.verified = verified;
	}

	/**
	 * 빈 해시(강제 재설정·링크 방식 생성 뒤 아직 정하지 않은 계정)는 기동 난수 해시로 바꿔 BCrypt 를 한 번 돌리고(없는 계정과 같은 일
	 * 양), 자격증명 만료로 표시해 대조 뒤 검사가 거절한다 — 대조가 맞아도 실패한다(1-E 스펙 6.10, 두 겹).
	 */
	static LoginUser of(UUID id, String email, String passwordHash, Instant validFrom, boolean verified,
			String standIn) {
		boolean empty = passwordHash.isEmpty();
		return new LoginUser(id, email, empty ? standIn : passwordHash, validFrom, verified, !empty);
	}

	UUID id() {
		return id;
	}

	Instant validFrom() {
		return validFrom;
	}

	/** 인증 시각이 있다(1-E 스펙 7.3). 403 은 공유 관리자 밖(LoginController)에서 이것으로 가른다. */
	boolean verified() {
		return verified;
	}
}
