package dev.ondolithj.site;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 사이트 모듈이 빈으로 0개 또는 1개 두는 확장 목록(사이트 확장 스펙 2.3 — 약속). 없거나 permissions 가 null 이면 사이트 권한이 없다.
 * 키가 겹치면 만들 때 던진다(어느 이름인지 정할 수 없다). 문자 로그인(phone·sms)은 PR3 에서 더한다.
 */
public record SiteExtension(List<SitePermission> permissions) {

	public SiteExtension {
		permissions = permissions == null ? List.of() : List.copyOf(permissions);
		Set<String> seen = new HashSet<>();
		for (SitePermission p : permissions) {
			if (!seen.add(p.key())) {
				throw new IllegalArgumentException("사이트 권한 키가 겹친다: " + p.key());
			}
		}
	}
}
