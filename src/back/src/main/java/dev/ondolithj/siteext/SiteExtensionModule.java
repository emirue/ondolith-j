package dev.ondolithj.siteext;

import dev.ondolithj.auth.Reauth;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.site.SiteAdminTools;
import dev.ondolithj.site.SiteExtension;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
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

	/**
	 * 코어 Flyway → 사이트 Flyway(2.5) → 사이트 권한 넣기(2.4 3번). 이 빈이 없으면(코어만) Boot 가 코어 Flyway 만 그대로 돌린다.
	 * SiteExtension 빈이 둘이면 getIfAvailable 이 던져 기동이 멈춘다(0개 또는 1개).
	 */
	@Bean
	FlywayMigrationStrategy siteMigrations(ObjectProvider<SiteExtension> site) {
		return core -> {
			SiteMigrations.migrate(core, SiteMigrations.LOCATION);
			SiteExtension ext = site.getIfAvailable();
			SitePermissionsSync.sync(core.getConfiguration().getDataSource(), ext == null ? List.of() : ext.permissions());
		};
	}

	/** 사이트 관리자 처리기의 재확인·작업 로그(2.3). 공개 패키지 dev.ondolithj.site 는 스캔하지 않으므로 여기서 만든다 — 코어만이면 없다. */
	@Bean
	SiteAdminTools siteAdminTools(Reauth reauth, OperationLog operationLog) {
		return new SiteAdminTools(reauth, operationLog);
	}
}
