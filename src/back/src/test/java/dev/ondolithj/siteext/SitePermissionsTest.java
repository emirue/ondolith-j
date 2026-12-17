package dev.ondolithj.siteext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.ondolithj.site.SiteExtension;
import dev.ondolithj.site.SitePermission;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * 사이트 권한(사이트 확장 스펙 4절 PR2). 기동 때 권한 표에 넣고 이름만 고친다. 꼴 검사는 레코드가 한다 — 사이트 모듈의 빈이 만들어질 때 던져 기동이 멈춘다.
 * 컨텍스트 없이 SiteFixture 컨테이너 안의 새 database 에 코어 Flyway 를 돌리고 부른다.
 */
@ExtendWith(OutputCaptureExtension.class)
class SitePermissionsTest {

	static DriverManagerDataSource core() throws Exception {
		String db = SiteFixture.newDatabase();
		SiteMigrationsTest.core(db).migrate();
		return new DriverManagerDataSource(SiteFixture.url(db), SiteFixture.PG.getUsername(), SiteFixture.PG.getPassword());
	}

	static List<String> siteRows(DriverManagerDataSource ds) {
		return new JdbcTemplate(ds)
			.queryForList("SELECT key || '=' || description FROM permissions WHERE key LIKE 'site.%' ORDER BY key", String.class);
	}

	@Test
	void 넣고_다시_돌면_이름만_고친다() throws Exception {
		DriverManagerDataSource ds = core();
		SitePermissionsSync.sync(ds, List.of(new SitePermission("site.a", "가"), new SitePermission("site.b", "나")));
		String id = new JdbcTemplate(ds).queryForObject("SELECT id::text FROM permissions WHERE key = 'site.a'",
				String.class);
		SitePermissionsSync.sync(ds, List.of(new SitePermission("site.a", "가나"), new SitePermission("site.b", "나")));
		assertThat(siteRows(ds)).containsExactly("site.a=가나", "site.b=나");
		assertThat(new JdbcTemplate(ds).queryForObject("SELECT id::text FROM permissions WHERE key = 'site.a'",
				String.class)).isEqualTo(id);
	}

	@Test
	void 코드에서_빠진_키는_지우지_않고_WARN_한_줄(CapturedOutput out) throws Exception {
		DriverManagerDataSource ds = core();
		SitePermissionsSync.sync(ds, List.of(new SitePermission("site.gone", "옛 권한"), new SitePermission("site.kept", "남는 권한")));
		SitePermissionsSync.sync(ds, List.of(new SitePermission("site.kept", "남는 권한")));
		assertThat(siteRows(ds)).containsExactly("site.gone=옛 권한", "site.kept=남는 권한");
		assertThat(out.getAll().lines().filter(l -> l.contains("WARN") && l.contains("site.gone"))).singleElement().asString()
			.contains("같은 키를 다시 등록하면 남은 부여가 살아난다");
		assertThat(out.getAll().lines().filter(l -> l.contains("WARN") && l.contains("site.kept"))).isEmpty();
	}

	@Test
	void 키_꼴과_이름_길이가_틀리면_던진다() {
		for (String key : List.of("site.A", "site.", "site.1a", "site.a.b", "admin.access", "sites.a", "site.a-b", "site.a\n", " site.a")) {
			assertThatThrownBy(() -> new SitePermission(key, "이름")).as(key).isInstanceOf(IllegalArgumentException.class);
		}
		assertThatThrownBy(() -> new SitePermission(null, "이름")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SitePermission("site.a", "")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SitePermission("site.a", " ")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SitePermission("site.a", null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SitePermission("site.a", "가".repeat(61))).isInstanceOf(IllegalArgumentException.class);
		assertThat(new SitePermission("site.a_1", "가".repeat(60)).key()).isEqualTo("site.a_1");
		// 키가 겹치면 어느 이름인지 정할 수 없다
		assertThatThrownBy(() -> new SiteExtension(List.of(new SitePermission("site.a", "가"), new SitePermission("site.a", "나"))))
			.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("site.a");
		assertThat(new SiteExtension(null).permissions()).isEmpty();
	}
}
