package dev.ondolithj.shared;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Properties;

/**
 * 코어 판과 사이트 판(사이트 확장 스펙 2.6). classpath 에서는 실행 jar 를 만든 쪽의 build-info 가 먼저 잡혀 사이트 jar 에서는 사이트의 것이다.
 * 그래서 코어 판은 코어 jar 의 pom.properties(maven-archiver 가 -Drevision 값으로 찍는다)에서 읽고, 없으면(IDE·시험의 target/classes) build-info 가
 * 코어일 때만 그 판이다. siteName 이 null 이면 사이트가 없다.
 */
public record CoreVersion(String core, String siteName, String siteVersion) {

	static final String ARTIFACT = "ondolith-j";

	private static final CoreVersion CURRENT = of(load("/META-INF/maven/dev.ondolithj/ondolith-j/pom.properties"),
			load("/META-INF/build-info.properties"));

	public static CoreVersion of(Properties pom, Properties build) {
		String artifact = build.getProperty("build.artifact");
		String core = pom.getProperty("version",
				ARTIFACT.equals(artifact) ? build.getProperty("build.version", "dev") : "dev");
		boolean site = artifact != null && !ARTIFACT.equals(artifact);
		return new CoreVersion(core, site ? artifact : null, site ? build.getProperty("build.version", "dev") : null);
	}

	/** 이 실행 파일의 판. 컨텍스트 없이 읽는다(--version). */
	public static CoreVersion current() {
		return CURRENT;
	}

	/** --version 한 줄. 코어 jar 는 지금처럼 「ondolith-j 판」이다(release.sh 가 정확히 대조한다). */
	public String line() {
		return "ondolith-j " + core + (siteName == null ? "" : " · 사이트 " + siteName + " " + siteVersion);
	}

	private static Properties load(String path) {
		Properties p = new Properties();
		try (InputStream in = CoreVersion.class.getResourceAsStream(path)) {
			if (in != null) {
				p.load(in);
			}
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		return p;
	}
}
