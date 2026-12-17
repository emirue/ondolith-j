package dev.ondolithj.siteext;

import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * 사이트 확장의 코어 쪽 등록 단위(사이트 확장 스펙 2.4). 사이트 모듈이 있을 때만 Launcher 가 소스로 더한다 — 없으면 앱 체인·A-213·사이트 Flyway 가
 * 모두 없다(2.8). RunningApplication 의 스캔은 이 패키지를 뺀다(CommerceModule 과 같은 방법).
 */
@Configuration
@ComponentScan("dev.ondolithj.siteext")
public class SiteExtensionModule {

	/** 코어 Flyway 다음에 사이트 Flyway(2.5). 이 빈이 없으면(코어만) Boot 가 코어 Flyway 만 그대로 돌린다. */
	@Bean
	FlywayMigrationStrategy siteMigrations() {
		return core -> SiteMigrations.migrate(core, SiteMigrations.LOCATION);
	}
}
