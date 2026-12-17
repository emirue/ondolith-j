package dev.ondolithj.site;

import java.util.regex.Pattern;

/**
 * 사이트 관리자 권한 하나(사이트 확장 스펙 2.3 — 약속). 기동 때 권한 표에 들어가고(이름만 고친다, 지우지 않는다) 역할 편집기(A-403)가 이름과 함께 준다.
 * key 는 site. 다음 소문자로 시작하는 마디 하나다 — DB 가 두 마디만 받는다. name 은 1~60자다. 어기면 만들 때 던진다 — 사이트 모듈의 빈이 만들어질 때라
 * 기동이 멈춘다.
 */
public record SitePermission(String key, String name) {

	/** 사이트 권한 키의 꼴. 코어도 이것으로 사이트 키를 가린다. */
	public static final Pattern KEY = Pattern.compile("^site\\.[a-z][a-z0-9_]*$");

	public SitePermission {
		if (key == null || !KEY.matcher(key).matches()) {
			throw new IllegalArgumentException("사이트 권한 키는 site. 다음 소문자로 시작하는 마디 하나다: " + key);
		}
		if (name == null || name.isBlank() || name.codePointCount(0, name.length()) > 60) {
			throw new IllegalArgumentException("사이트 권한 " + key + " 의 이름은 1~60자다");
		}
	}
}
