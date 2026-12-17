package dev.ondolithj.site;

import dev.ondolithj.Launcher;
import java.util.Objects;

/**
 * 사이트 main 의 한 줄: {@code SiteLauncher.main(args, MySite.class)}(사이트 확장 스펙 2.3 — 사이트가 기댈 수 있는 약속).
 * 코어 Launcher 와 같은 일을 하고 운영 컨텍스트 소스에 사이트 모듈을 더한다. 모듈은 사이트의 {@code @Configuration} + 자기 패키지
 * {@code @ComponentScan} 이고 dev.ondolithj 밖이어야 한다.
 */
public final class SiteLauncher {

	private SiteLauncher() {
	}

	public static void main(String[] args, Class<?> siteModule) {
		Launcher.start(args, Objects.requireNonNull(siteModule, "siteModule"));
	}
}
