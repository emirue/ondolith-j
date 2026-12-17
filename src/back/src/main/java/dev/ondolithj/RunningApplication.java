package dev.ondolithj;

import dev.ondolithj.shared.AppState;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;

/**
 * 운영 컨텍스트. 설치 패키지는 스캔하지 않는다 — 설치 API 가 운영에 남지 않는다.
 * 커머스 패키지도 빼고, shop 일 때만 Launcher 가 CommerceModule 을 소스로 더해 그쪽이 스캔한다(3-A1 스펙 A1-1).
 * 사이트 확장(siteext)도 같다 — 사이트 모듈이 있을 때만 SiteExtensionModule 이 스캔한다(사이트 확장 스펙 2.4).
 */
@SpringBootConfiguration
@EnableAutoConfiguration(exclude = UserDetailsServiceAutoConfiguration.class)
@ComponentScan(excludeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
		pattern = { "dev\\.ondolithj\\.install\\..*", "dev\\.ondolithj\\.commerce\\..*", "dev\\.ondolithj\\.siteext\\..*" }))
public class RunningApplication {

	@Bean
	AppState appState() {
		return new AppState("running");
	}
}
