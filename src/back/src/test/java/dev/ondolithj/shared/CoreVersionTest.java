package dev.ondolithj.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Properties;
import org.junit.jupiter.api.Test;

/** 사이트 확장 스펙 2.6: 판은 (코어 jar 의 pom.properties, build-info) 를 받는 순수 함수 하나로 정한다. */
class CoreVersionTest {

	static Properties pom(String version) {
		Properties p = new Properties();
		p.setProperty("groupId", "dev.ondolithj");
		p.setProperty("artifactId", "ondolith-j");
		p.setProperty("version", version);
		return p;
	}

	static Properties build(String artifact, String version) {
		Properties p = new Properties();
		p.setProperty("build.artifact", artifact);
		p.setProperty("build.version", version);
		return p;
	}

	@Test
	void pom_판이_있으면_그것이_코어_판이다() {
		CoreVersion v = CoreVersion.of(pom("1.4.0"), build("ondolith-j", "1.4.0"));
		assertThat(v.core()).isEqualTo("1.4.0");
		assertThat(v.siteName()).isNull();
		assertThat(v.line()).isEqualTo("ondolith-j 1.4.0");
	}

	@Test
	void pom_이_없고_build_info_가_코어면_그_판이다() {
		CoreVersion v = CoreVersion.of(new Properties(), build("ondolith-j", "0.0.1-SNAPSHOT"));
		assertThat(v.core()).isEqualTo("0.0.1-SNAPSHOT");
		assertThat(v.siteName()).isNull();
	}

	@Test
	void build_info_가_사이트면_코어는_pom_없을_때_dev_이고_사이트는_이름과_판이다() {
		CoreVersion v = CoreVersion.of(new Properties(), build("workers", "2.1.0"));
		assertThat(v.core()).isEqualTo("dev");
		assertThat(v.siteName()).isEqualTo("workers");
		assertThat(v.siteVersion()).isEqualTo("2.1.0");
		assertThat(v.line()).isEqualTo("ondolith-j dev · 사이트 workers 2.1.0");
	}

	@Test
	void 사이트_jar_는_코어_pom_판과_사이트_줄을_함께_낸다() {
		assertThat(CoreVersion.of(pom("1.4.0"), build("workers", "2.1.0")).line())
			.isEqualTo("ondolith-j 1.4.0 · 사이트 workers 2.1.0");
	}

	@Test
	void 아무것도_없으면_dev() {
		CoreVersion v = CoreVersion.of(new Properties(), new Properties());
		assertThat(v.line()).isEqualTo("ondolith-j dev");
	}
}
