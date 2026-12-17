package dev.ondolithj.siteext;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * 사이트 마이그레이션(사이트 확장 스펙 2.5). 두 번째 Flyway 가 자기 기록 표로 classpath:db/site 를 돌려 사이트 V1 이 코어 V1 과 부딪히지 않는다.
 * 기준 판 0: 코어 표가 있는 스키마에 기록 표가 없으면 baselineOnMigrate 가 기준 행을 넣고 그보다 위만 돈다 — 기본 "1" 이면 사이트 V1 을 건너뛴다.
 * 돌기 전에 사이트 SQL 을 본다: 표를 만들고·고치고·지우는 대상이 site_ 로 시작하고(원문 지배 원칙 3) SQL 마이그레이션만 받는다. 둘 다 코어보다 먼저 본다.
 * 실패는 예외로 컨텍스트 기동을 멈춘다. PostgreSQL DDL 은 트랜잭션 안이라 실패한 마이그레이션은 되돌려진다.
 * ponytail: 검사는 실수를 막는 글자 검사다(사이트 코드는 운영자가 빌드한 신뢰된 코드). 표 DDL 만 본다 — 인덱스·트리거·TRUNCATE·RENAME TO·DML·
 * 동적 SQL(EXECUTE) 은 보지 않는다. 중첩 주석은 처음 닫는 기호까지만 지워 남는 글자를 검사한다(오탐 쪽). 이 밖의 우회가 문제가 되면 SQL 파서를 쓴다.
 */
final class SiteMigrations {

	static final String LOCATION = "classpath:db/site";

	static final String TABLE = "site_flyway_schema_history";

	/** 따옴표 이름이나 낱말, 스키마 하나까지. */
	private static final String NAME = "(?:\"[^\"]+\"|\\w+)(?:\\.(?:\"[^\"]+\"|\\w+))?";

	private static final Pattern DDL = Pattern.compile("\\b(?:CREATE|ALTER|DROP)\\s+(?:(?:GLOBAL|LOCAL)\\s+)?"
			+ "(?:(?:TEMPORARY|TEMP|UNLOGGED)\\s+)?TABLE\\s+(?:IF\\s+(?:NOT\\s+)?EXISTS\\s+)?(?:ONLY\\s+)?(" + NAME
			+ "(?:\\s*,\\s*" + NAME + ")*)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);

	private static final Pattern SITE_TABLE = Pattern.compile("(?:public\\.)?site_\\w*", Pattern.UNICODE_CHARACTER_CLASS);

	/** 이름의 마디 하나: 따옴표 이름(대소문자 그대로) 또는 낱말(PostgreSQL 이 소문자로 접는다). */
	private static final Pattern PART = Pattern.compile("\"([^\"]+)\"|([^.\"]+)");

	/**
	 * 왼쪽부터 한 번 훑는 낱말: 따옴표 이름(그대로 둔다)·E 문자열·문자열·달러 인용(2번 묶음이 본문)·주석. 먼저 시작한 것이 이겨 문자열 속 -- 는 주석이 아니다.
	 */
	private static final Pattern LEXEME = Pattern.compile("\"(?:[^\"]|\"\")*\"|\\b[Ee]'(?:[^'\\\\]|\\\\.|'')*'|'(?:[^']|'')*'"
			+ "|(?<![\\w$])\\$([A-Za-z_]\\w*|)\\$(.*?)\\$\\1\\$|--[^\\n]*|/\\*.*?\\*/", Pattern.DOTALL);

	private SiteMigrations() {
	}

	/** 코어 → 사이트. location 은 시험만 바꾼다. */
	static void migrate(Flyway core, String location) {
		Configuration c = core.getConfiguration();
		Flyway site = Flyway.configure(c.getClassLoader()).dataSource(c.getDataSource()).locations(location).table(TABLE)
			.baselineOnMigrate(true).baselineVersion("0").load();
		List<String> problems = new ArrayList<>();
		Arrays.stream(site.info().pending()).filter(m -> !m.getScript().endsWith(".sql"))
			.forEach(m -> problems.add(m.getScript() + ": SQL 마이그레이션만 받는다"));
		try {
			for (Resource r : new PathMatchingResourcePatternResolver(c.getClassLoader())
				.getResources("classpath*:" + location.substring("classpath:".length()) + "/**/*.sql")) {
				problems.addAll(problems(r.getFilename(), r.getContentAsString(StandardCharsets.UTF_8)));
			}
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		if (!problems.isEmpty()) {
			throw new IllegalStateException("사이트 마이그레이션 검사 실패:\n- " + String.join("\n- ", problems));
		}
		core.migrate();
		site.migrate();
	}

	/**
	 * 표 DDL 의 대상 이름마다 site_ 로 시작하는지(스키마는 public 만). 문자열·주석은 비운다. 달러 인용은 DO·함수 본문일 수 있어 본문을 따로 한 번 더
	 * 본다.
	 */
	static List<String> problems(String name, String sql) {
		List<String> bodies = new ArrayList<>();
		String text = LEXEME.matcher(sql).replaceAll(r -> {
			if (r.group(2) != null) {
				bodies.add(r.group(2));
			}
			return r.group().startsWith("\"") ? Matcher.quoteReplacement(r.group()) : " ";
		});
		List<String> problems = new ArrayList<>();
		Matcher m = DDL.matcher(text);
		while (m.find()) {
			for (String table : m.group(1).split("\\s*,\\s*")) {
				String bare = PART.matcher(table).results()
					.map(p -> p.group(1) != null ? p.group(1) : p.group(2).toLowerCase(Locale.ROOT)).collect(Collectors.joining("."));
				if (!SITE_TABLE.matcher(bare).matches()) {
					problems.add(name + ": 표 " + bare + " 는 site_ 로 시작하지 않는다");
				}
			}
		}
		bodies.forEach(b -> problems.addAll(problems(name, b)));
		return problems;
	}
}
