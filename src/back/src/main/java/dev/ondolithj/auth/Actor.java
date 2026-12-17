package dev.ondolithj.auth;

import java.time.Instant;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * 요청마다 DB 에서 만드는 인증 주체. 세션에는 id·authAt 만 남는다(1-A 스펙 3.3).
 * authAt 은 로그인 때 그 계정의 sessions_valid_from 값이다 — 앱 시계가 아니다.
 * permissions 는 전역 부여(board_id·theme_screen 모두 NULL)만이다 — authority·R2·R4 가 이것을 본다. anyBoard 는 전역 ∪ 범위 부여의 키로 /api/me 표시용이다
 * (범위 가능 키는 「어느 게시판에서든」, Phase 2 스펙 1.3). superuser 면 둘 다 코드의 권한 전부다.
 * sitePermissions 는 이 실행 파일에 등록된 사이트 키(site.*) 가운데 가진 것이다(사이트 확장 스펙 PR2). superuser 면 등록된 키 전부다.
 */
public record Actor(UUID id, String email, String displayName, Instant authAt, boolean superuser,
		Set<Permission> permissions, Set<Permission> anyBoard, Set<String> sitePermissions) {

	/** R2·R4·Q20 활성화·프리셋 R4: 요청자가 needed 를 모두 갖는가. 요청자 쪽은 늘 전역 permissions 다(BQ13·BQ14). */
	public boolean covers(Set<Permission> needed) {
		return superuser || permissions.containsAll(needed);
	}

	/** covers 의 사이트 키 쪽(사이트 확장 스펙 PR2). 등록되지 않은 키는 superuser 만 덮는다. */
	public boolean coversSite(Collection<String> needed) {
		return superuser || sitePermissions.containsAll(needed);
	}
}
