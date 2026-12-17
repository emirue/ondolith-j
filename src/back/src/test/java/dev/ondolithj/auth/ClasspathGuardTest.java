package dev.ondolithj.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 사이트 jar 의 classpath 자원 검사(사이트 확장 스펙 2.3). 같은 이름의 자원은 먼저 잡힌 한 벌만 읽혀 코어의 보안 설정이나 마이그레이션이 소리 없이
 * 바뀔 수 있다 — application.properties·db/migration 이 코어(코드 출처) 밖에서도 나오면 거부한다.
 */
class ClasspathGuardTest {

	@TempDir
	Path dir;

	URL root(String name, String... files) throws Exception {
		Path root = dir.resolve(name);
		for (String f : files) {
			Path p = root.resolve(f);
			Files.createDirectories(p.getParent());
			Files.writeString(p, "x");
		}
		Files.createDirectories(root);
		return root.toUri().toURL();
	}

	@Test
	void 코어에만_있으면_통과한다() throws Exception {
		URL core = root("core", "application.properties", "db/migration/V1__init.sql");
		URL site = root("site", "db/site/V1__site_x.sql", "example/Site.class");
		try (URLClassLoader loader = new URLClassLoader(new URL[] { site, core }, null)) {
			assertThat(GuardCheck.classpathProblems(loader, core)).isEmpty();
		}
	}

	@Test
	void application_properties_두_벌을_가진_클래스_로더면_거부한다() throws Exception {
		URL core = root("core", "application.properties", "db/migration/V1__init.sql");
		URL site = root("site", "application.properties");
		try (URLClassLoader loader = new URLClassLoader(new URL[] { site, core }, null)) {
			assertThat(GuardCheck.classpathProblems(loader, core)).singleElement().asString().contains("application.properties")
				.contains(site.toString());
		}
	}

	@Test
	void 코어_밖의_db_migration_자원은_거부한다() throws Exception {
		URL core = root("core", "application.properties", "db/migration/V1__init.sql");
		URL site = root("site", "db/migration/V99__site.sql");
		try (URLClassLoader loader = new URLClassLoader(new URL[] { core, site }, null)) {
			assertThat(GuardCheck.classpathProblems(loader, core)).singleElement().asString().contains("db/migration")
				.contains(site.toString());
		}
	}

	/** Boot 는 이 네 폴더를 /** 로 표시 점검 없이 공개한다. 코어는 쓰지 않는다. */
	@Test
	void 코어_밖의_정적_자원_폴더는_거부한다() throws Exception {
		URL core = root("core", "application.properties", "db/migration/V1__init.sql");
		URL site = root("site", "static/a.css", "public/b.html", "resources/c.js", "META-INF/resources/d.js");
		try (URLClassLoader loader = new URLClassLoader(new URL[] { core, site }, null)) {
			assertThat(GuardCheck.classpathProblems(loader, core)).hasSize(4)
				.anySatisfy(p -> assertThat(p).startsWith("static ").contains(site.toString()))
				.anySatisfy(p -> assertThat(p).startsWith("public "))
				.anySatisfy(p -> assertThat(p).startsWith("resources "))
				.anySatisfy(p -> assertThat(p).startsWith("META-INF/resources "));
		}
	}
}
