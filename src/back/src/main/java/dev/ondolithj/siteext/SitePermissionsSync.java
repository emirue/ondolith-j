package dev.ondolithj.siteext;

import dev.ondolithj.site.SitePermission;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 사이트 권한을 권한 표에 넣는다(사이트 확장 스펙 2.4 3번). 사이트 Flyway 뒤, GuardCheck 의 권한 표 대조 전이다 — 전략 빈 안에서 부른다.
 * 없으면 넣고 이름(description)이 바뀌었으면 고친다. 지우지 않는다 — 그 권한을 준 역할이 있을 수 있다. 코드에서 빠진 site.* 는 WARN 한 줄씩.
 */
final class SitePermissionsSync {

	private static final Logger log = LoggerFactory.getLogger(SitePermissionsSync.class);

	private SitePermissionsSync() {
	}

	static void sync(DataSource ds, List<SitePermission> permissions) {
		JdbcClient jdbc = JdbcClient.create(ds);
		for (SitePermission p : permissions) {
			jdbc.sql("INSERT INTO permissions (key, description) VALUES (?, ?) ON CONFLICT (key) DO UPDATE SET description = EXCLUDED.description")
				.params(p.key(), p.name())
				.update();
		}
		Set<String> code = permissions.stream().map(SitePermission::key).collect(Collectors.toSet());
		jdbc.sql("SELECT key FROM permissions WHERE key LIKE 'site.%' ORDER BY key").query(String.class).list().stream()
			.filter(k -> !code.contains(k))
			.forEach(k -> log.warn("코드에서 빠진 사이트 권한 {} — 지우지 않는다(준 역할이 있을 수 있다). 효력은 없지만 같은 키를 다시 등록하면 남은 부여가 살아난다. "
					+ "뺄 때는 역할의 부여도 A-404 에서 뺀다", k));
	}
}
