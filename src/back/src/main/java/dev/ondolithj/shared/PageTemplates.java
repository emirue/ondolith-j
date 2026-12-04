package dev.ondolithj.shared;

import java.util.Set;

/** 페이지 모양 허용 목록(1-D 스펙 5.3). 저장 때는 거부하고(PagesController), 내보낼 때는 허용 밖이면 default 로 바꾼다(PageController). */
public final class PageTemplates {

	public static final String DEFAULT = "default";

	private static final Set<String> ALLOWED = Set.of(DEFAULT, "wide", "centered");

	private PageTemplates() {
	}

	public static boolean valid(String s) {
		return s != null && ALLOWED.contains(s);
	}

	public static String orDefault(String s) {
		return valid(s) ? s : DEFAULT;
	}
}
