package dev.ondolithj.shared;

import dev.ondolithj.shared.ThemeSpec.Layout;
import dev.ondolithj.shared.ThemeSpec.Resolved;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 내장 테마 둘과 활성 테마 해결(1-D 스펙 4·5절). 저장값을 믿지 않는다 — 읽을 때마다 {@link ThemeSpec} 으로 다시 검증하고, 깨졌으면
 * 기본 테마로 대체한다. 로그를 남기지 않는다(익명 요청이 로그를 키우지 않게, 스펙 5.1).
 */
@Component
public class Themes {

	public static final Resolved DEFAULT = new Resolved("default", "light", null, "sans", "normal", "medium",
			new Layout("bar", "inline"));

	public static final Resolved DARK = new Resolved("dark", "dark", null, "sans", "normal", "medium",
			new Layout("bar", "inline"));

	private static final String DEFAULT_NAME = "기본";

	private static final String DARK_NAME = "어두운 테마";

	/** 코드 상수라 `themes` 표에 이 키의 행을 두지 않는다(업로드가 409 로 막는다). */
	public static final Set<String> BUILTIN_KEYS = Set.of("default", "dark");

	/**
	 * 테마 쓰기(활성 교체·업로드·삭제)가 `pg_advisory_xact_lock` 에 쓰는 전역 상수 키(스펙 5.2). 메뉴의 TREE_LOCK(4160283911507)·
	 * Flyway 의 advisory 키(77431708279161 + int)와 다르게 골랐다.
	 * ponytail: 전역 잠금 — 테마 쓰기는 드물고 20개 상한이라 키를 나누지 않는다
	 */
	public static final long THEME_LOCK = 5_310_146_273_921L;

	public static final String OK = "ok";

	public static final String INVALID = "invalid";

	public static final String REQUIRES = "requires";

	/** 상세 하나. 선언이 깨졌으면 theme 이 null(이름은 키, 값은 믿지 않는다). requires 는 theme 을 준다 — 미리보기가 쓴다. */
	public record Detail(String key, String name, String state, Resolved theme) {
	}

	/** 관리 목록의 한 행. 깨진 선언의 이름·저자·버전은 믿지 않으므로 이름은 키, 나머지는 null 이다. */
	public record ThemeRow(String key, String name, String author, String version, boolean builtin, String state) {
	}

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	/** 읽은 선언의 판정. 선언은 검증을 통과했을 때(ok·requires)만 있고 invalid 면 null 이다. */
	private record Checked(String state, ThemeSpec.Declaration declaration) {
	}

	private final JdbcClient jdbc;

	private final String coreVersion;

	Themes(JdbcClient jdbc, ObjectProvider<BuildProperties> build) {
		this.jdbc = jdbc;
		BuildProperties b = build.getIfAvailable();
		this.coreVersion = b == null ? "dev" : b.getVersion();
	}

	/** 활성 키로 내보낼 테마. 내장이면 질의가 없고, 아니면 행 하나를 읽는다. 읽을 수 없거나 깨졌으면 기본. */
	public Resolved effective(String activeKey) {
		if (activeKey == null || activeKey.equals(DEFAULT.key())) {
			return DEFAULT;
		}
		if (activeKey.equals(DARK.key())) {
			return DARK;
		}
		Checked c = definition(activeKey).map(d -> check(activeKey, d)).orElse(null);
		return c != null && c.state().equals(OK) ? c.declaration().resolved() : DEFAULT;
	}

	/** 활성 키와 그 테마가 선언한 화면(6-J1). */
	public record Active(String key, List<ThemeSpec.Screen> screens) {
	}

	/**
	 * 활성 테마의 화면. effective 와 같은 판정이다 — 내장·행 없음·깨짐·요구 미달(기본으로 대체되는 경우)이면 화면이 없다. 질의 둘(설정·선언).
	 */
	public Active active() {
		String key = jdbc.sql("SELECT value FROM settings WHERE key = 'theme.active'").query(String.class).optional()
			.orElse(DEFAULT.key());
		if (BUILTIN_KEYS.contains(key)) {
			return new Active(key, List.of());
		}
		Checked c = definition(key).map(d -> check(key, d)).orElse(null);
		return new Active(key, c != null && c.state().equals(OK) ? c.declaration().screens() : List.of());
	}

	/** 키 하나의 상태. 내장은 ok, 행이 없으면 null. */
	public String state(String key) {
		if (BUILTIN_KEYS.contains(key)) {
			return OK;
		}
		return definition(key).map(d -> check(key, d).state()).orElse(null);
	}

	/** 내장 둘 먼저, 사용자 정의는 키 순. 질의 하나(정의를 같이 읽어 state 를 계산한다). */
	public List<ThemeRow> list() {
		List<ThemeRow> rows = new ArrayList<>();
		rows.add(new ThemeRow(DEFAULT.key(), DEFAULT_NAME, null, null, true, OK));
		rows.add(new ThemeRow(DARK.key(), DARK_NAME, null, null, true, OK));
		jdbc.sql("SELECT key, definition::text FROM themes ORDER BY key").query(rs -> {
			String key = rs.getString(1);
			Checked c = check(key, rs.getString(2));
			ThemeSpec.Declaration d = c.declaration();
			rows.add(d == null ? new ThemeRow(key, key, null, null, false, c.state())
					: new ThemeRow(key, d.name(), d.author(), d.version(), false, c.state()));
		});
		return rows;
	}

	/** 키 하나의 상세. 내장이면 질의가 없고, 행이 없으면 빈 값. */
	public Optional<Detail> detail(String key) {
		if (key.equals(DEFAULT.key())) {
			return Optional.of(new Detail(key, DEFAULT_NAME, OK, DEFAULT));
		}
		if (key.equals(DARK.key())) {
			return Optional.of(new Detail(key, DARK_NAME, OK, DARK));
		}
		return definition(key).map(def -> {
			Checked c = check(key, def);
			ThemeSpec.Declaration d = c.declaration();
			return d == null ? new Detail(key, key, c.state(), null) : new Detail(key, d.name(), c.state(), d.resolved());
		});
	}

	/** 개발 빌드는 requires 를 비교하지 않는다(A-202 가 경고한다). */
	public boolean devBuild() {
		return coreVersion.startsWith("dev");
	}

	private Optional<String> definition(String key) {
		return jdbc.sql("SELECT definition::text FROM themes WHERE key = ?").param(key).query(String.class).optional();
	}

	/** 저장 때와 같은 검증기로 다시 읽는다(소문자 색만). 정의의 key 가 행의 key 와 다르면 깨진 것이다. */
	private Checked check(String key, String definition) {
		JsonNode node;
		try {
			node = MAPPER.readTree(definition);
		}
		catch (JacksonException e) {
			return new Checked(INVALID, null);
		}
		if (!(ThemeSpec.parse(node, false) instanceof ThemeSpec.Ok ok) || !ok.declaration().resolved().key().equals(key)) {
			return new Checked(INVALID, null);
		}
		ThemeSpec.Declaration d = ok.declaration();
		return new Checked(ThemeSpec.requiresMet(d.requires(), coreVersion) ? OK : REQUIRES, d);
	}
}
