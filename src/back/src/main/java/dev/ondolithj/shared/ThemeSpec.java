package dev.ondolithj.shared;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 테마 선언 v1 의 검증·정규화·대비(1-D 스펙 3·8.1·9절). 순수 함수 — DB·Spring 이 없다.
 * 선언에서 CSS 로 흘러가는 문자열은 {@code #rrggbb} 일곱 개뿐이고 나머지는 이름(열거형)이다. 이 검증기가 그 일곱 개의 마지막 둑이다.
 * 오류 경로와 문구는 코드 상수다(요청 값을 되비추지 않는다, 스펙 8.1 T10).
 */
public final class ThemeSpec {

	public static final List<String> BASES = List.of("light", "dark");

	public static final List<String> FONTS = List.of("sans", "system", "serif", "mono");

	public static final List<String> DENSITIES = List.of("compact", "normal", "relaxed");

	public static final List<String> RADII = List.of("none", "small", "medium", "large");

	public static final List<String> HEADERS = List.of("bar", "centered");

	public static final List<String> MENUS = List.of("inline", "stacked");

	/** 색 일곱 키(선언의 이름 그대로, 하이픈). */
	private static final List<String> COLOR_KEYS = List.of("background", "foreground", "muted", "muted-foreground", "primary",
			"primary-foreground", "border");

	private static final Set<String> TOP_KEYS = Set.of("format", "key", "name", "author", "version", "requires", "base", "colors",
			"font", "density", "radius", "layout");

	/** 스펙 3절이 「지원하지 않는 칸」으로 이름 붙인 것만 그 이름을 경로로 쓴다. 그 밖의 모르는 키는 이름을 싣지 않고 `unknown` 하나로 모은다. */
	private static final Set<String> UNSUPPORTED_KEYS = Set.of("screens", "logo", "favicon", "css", "js");

	// 모두 matches()(전체 일치)로 본다. find() 의 $ 는 끝 개행 앞에서도 맞는다(1-C1 LinkCheck 와 같다)
	private static final Pattern HEX_UPLOAD = Pattern.compile("#[0-9A-Fa-f]{6}");

	private static final Pattern HEX_STRICT = Pattern.compile("#[0-9a-f]{6}");

	private static final Pattern KEY = Pattern.compile("[a-z][a-z0-9-]{0,31}");

	// 마디 9자리 상한: long 으로 비교해도 넘치지 않는다(공개 /api/site 가 숫자 넘침으로 500 이 되지 않게)
	private static final Pattern SEMVER = Pattern.compile("([0-9]{1,9})\\.([0-9]{1,9})\\.([0-9]{1,9})");

	// 코어 버전은 BuildProperties 의 0.0.1-SNAPSHOT 꼴이거나 `dev`(빌드 정보 없음, SystemController)
	private static final Pattern CORE_VERSION = Pattern.compile("([0-9]{1,9})\\.([0-9]{1,9})\\.([0-9]{1,9})(?:[-+].*)?");

	/** 대비 짝(스펙 9절 표). 경로는 앞의 색이다 — 같은 경로의 두 짝이 같이 틀리면 문구를 이어 붙인다. */
	private record Pair(String fg, String bg, double min) {
	}

	private static final List<Pair> PAIRS = List.of(new Pair("foreground", "background", 4.5),
			new Pair("foreground", "muted", 4.5), new Pair("muted-foreground", "background", 4.5),
			new Pair("muted-foreground", "muted", 4.5), new Pair("primary-foreground", "primary", 4.5),
			new Pair("primary", "background", 3.0));

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	/**
	 * 응답에서는 선언과 같은 하이픈 이름으로 나간다(프런트 표의 키와 같다, 스펙 6.2). 앱의 SNAKE_CASE 가 아니라 명시 이름이다 —
	 * 프런트가 선언 그대로의 키 일곱 개로 읽는다.
	 */
	public record Colors(String background, String foreground, String muted,
			@JsonProperty("muted-foreground") String mutedForeground, String primary,
			@JsonProperty("primary-foreground") String primaryForeground, String border) {
	}

	public record Layout(String header, String menu) {
	}

	/** 선택 칸을 기본값으로 채운 완전한 값. 색이 없으면 {@code colors} 가 null 이다. */
	public record Resolved(String key, String base, Colors colors, String font, String density, String radius, Layout layout) {
	}

	/** 정규화한 선언. 쓰지 않은 선택 칸(author·version·requires)은 null. */
	public record Declaration(String name, String author, String version, String requires, Resolved resolved) {
	}

	public sealed interface Result permits Ok, Err {
	}

	public record Ok(Declaration declaration) implements Result {
	}

	/** 경로 → 고정 문구. */
	public record Err(Map<String, String> errors) implements Result {
	}

	private ThemeSpec() {
	}

	/**
	 * 선언 하나를 읽는다. 틀린 곳을 모두 모아 경로별 오류로 돌려준다.
	 *
	 * @param upload true 면 색의 대소문자를 받아 소문자로 정규화한다(업로드). false 는 저장값을 내보낼 때·프런트와 같은 소문자만
	 */
	public static Result parse(JsonNode in, boolean upload) {
		Map<String, String> e = new LinkedHashMap<>();
		if (in == null || !in.isObject()) {
			e.put("declaration", "선언은 JSON 객체여야 합니다");
			return new Err(Collections.unmodifiableMap(e));
		}
		for (String name : in.propertyNames()) {
			if (!TOP_KEYS.contains(name)) {
				e.put(UNSUPPORTED_KEYS.contains(name) ? name : "unknown", "지원하지 않는 칸입니다");
			}
		}

		JsonNode format = in.get("format");
		if (format == null) {
			e.put("format", "필수입니다");
		}
		else if (!(format.isInt() && format.intValue() == 1)) {
			e.put("format", "지원하지 않는 형식 버전입니다");
		}

		String key = string(in, "key", true, e);
		if (key != null && !KEY.matcher(key).matches()) {
			e.put("key", "소문자로 시작하는 소문자·숫자·하이픈 32자 이하");
			key = null;
		}

		String name = string(in, "name", true, e);
		if (name != null) {
			String err = SiteName.error(name, 50).orElse(null);
			if (err != null) {
				e.put("name", err);
			}
			name = SiteName.strip(name);
		}

		String author = string(in, "author", false, e);
		if (author != null) {
			author = SiteName.strip(author);
			if (author.isEmpty()) {
				author = null;
			}
			else {
				String err = SiteName.error(author, 50).orElse(null);
				if (err != null) {
					e.put("author", err);
				}
			}
		}

		String version = semver(in, "version", e);
		String requires = semver(in, "requires", e);
		String base = choice(in, "base", BASES, null, e);
		String font = choice(in, "font", FONTS, "sans", e);
		String density = choice(in, "density", DENSITIES, "normal", e);
		String radius = choice(in, "radius", RADII, "medium", e);
		Layout layout = layout(in.get("layout"), e);
		Colors colors = colors(in.get("colors"), upload, e);

		if (!e.isEmpty()) {
			return new Err(Collections.unmodifiableMap(e));
		}
		return new Ok(new Declaration(name, author, version, requires,
				new Resolved(key, base, colors, font, density, radius, layout)));
	}

	/** 테마 키 형식(`^[a-z][a-z0-9-]{0,31}$`). 처리기가 DB 에 가기 전에 거른다. */
	public static boolean validKey(String key) {
		return key != null && KEY.matcher(key).matches();
	}

	/** 정규화한 선언을 DB 에 둘 JSON 으로. 키 순서가 고정이라 같은 입력이면 같은 문자열이다. Spring 의 mapper(snake_case)를 쓰지 않는다. */
	public static String toJson(Declaration d) {
		Resolved r = d.resolved();
		ObjectNode o = MAPPER.createObjectNode();
		o.put("format", 1);
		o.put("key", r.key());
		o.put("name", d.name());
		putIfPresent(o, "author", d.author());
		putIfPresent(o, "version", d.version());
		putIfPresent(o, "requires", d.requires());
		o.put("base", r.base());
		Colors c = r.colors();
		if (c != null) {
			ObjectNode co = o.putObject("colors");
			co.put("background", c.background());
			co.put("foreground", c.foreground());
			co.put("muted", c.muted());
			co.put("muted-foreground", c.mutedForeground());
			co.put("primary", c.primary());
			co.put("primary-foreground", c.primaryForeground());
			co.put("border", c.border());
		}
		o.put("font", r.font());
		o.put("density", r.density());
		o.put("radius", r.radius());
		o.putObject("layout").put("header", r.layout().header()).put("menu", r.layout().menu());
		return MAPPER.writeValueAsString(o);
	}

	/** WCAG 2.x 대비 비율 {@code (L1+0.05)/(L2+0.05)}. 입력은 검증을 통과한 {@code #rrggbb} 다. */
	public static double contrast(String hexA, String hexB) {
		double a = luminance(hexA);
		double b = luminance(hexB);
		return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
	}

	/**
	 * 코어 버전이 요구를 채우는지. 요구가 없으면 true, 형식이 틀린 요구는 false, 코어가 {@code dev} 로 시작하면 비교하지 않고 true
	 * (A-202 가 경고한다), 코어 버전을 읽지 못하면 false.
	 */
	public static boolean requiresMet(String requires, String coreVersion) {
		if (requires == null) {
			return true;
		}
		Matcher need = SEMVER.matcher(requires);
		if (!need.matches() || coreVersion == null) {
			return false;
		}
		if (coreVersion.startsWith("dev")) {
			return true;
		}
		Matcher have = CORE_VERSION.matcher(coreVersion);
		if (!have.matches()) {
			return false;
		}
		for (int i = 1; i <= 3; i++) {
			long n = Long.parseLong(need.group(i));
			long h = Long.parseLong(have.group(i));
			if (n != h) {
				return n < h;
			}
		}
		return true;
	}

	private static double luminance(String hex) {
		int rgb = Integer.parseInt(hex.substring(1), 16);
		return 0.2126 * linear((rgb >> 16) & 0xff) + 0.7152 * linear((rgb >> 8) & 0xff) + 0.0722 * linear(rgb & 0xff);
	}

	private static double linear(int channel) {
		double s = channel / 255.0;
		return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
	}

	private static void putIfPresent(ObjectNode o, String key, String value) {
		if (value != null) {
			o.put(key, value);
		}
	}

	/** 문자열 칸. 없으면(필수일 때만) 오류, 문자열이 아니면 오류 — null 은 asString 이 강제 변환하지 않게 isString 으로만 본다. */
	private static String string(JsonNode o, String field, boolean required, Map<String, String> e) {
		JsonNode n = o.get(field);
		if (n == null) {
			if (required) {
				e.put(field, "필수입니다");
			}
			return null;
		}
		if (!n.isString()) {
			e.put(field, "글자여야 합니다");
			return null;
		}
		return n.stringValue();
	}

	private static String semver(JsonNode o, String field, Map<String, String> e) {
		String v = string(o, field, false, e);
		if (v != null && !SEMVER.matcher(v).matches()) {
			e.put(field, "major.minor.patch 꼴이어야 합니다");
			return null;
		}
		return v;
	}

	private static String choice(JsonNode o, String field, List<String> allowed, String fallback, Map<String, String> e) {
		return choice(o, field, field, allowed, fallback, e);
	}

	private static String choice(JsonNode o, String field, String path, List<String> allowed, String fallback,
			Map<String, String> e) {
		JsonNode n = o.get(field);
		if (n == null) {
			if (fallback == null) {
				e.put(path, "필수입니다");
			}
			return fallback;
		}
		if (!n.isString() || !allowed.contains(n.stringValue())) {
			e.put(path, "허용되지 않는 값입니다");
			return null;
		}
		return n.stringValue();
	}

	private static Layout layout(JsonNode n, Map<String, String> e) {
		if (n == null) {
			return new Layout("bar", "inline");
		}
		if (!n.isObject()) {
			e.put("layout", "객체여야 합니다");
			return null;
		}
		for (String name : n.propertyNames()) {
			if (!name.equals("header") && !name.equals("menu")) {
				e.put("layout.unknown", "지원하지 않는 칸입니다");
			}
		}
		return new Layout(choice(n, "header", "layout.header", HEADERS, "bar", e),
				choice(n, "menu", "layout.menu", MENUS, "inline", e));
	}

	/** 색 일곱 한 벌 또는 없음. 하나라도 틀리면 대비는 계산하지 않는다. */
	private static Colors colors(JsonNode n, boolean upload, Map<String, String> e) {
		if (n == null) {
			return null;
		}
		if (!n.isObject()) {
			e.put("colors", "객체여야 합니다");
			return null;
		}
		for (String name : n.propertyNames()) {
			if (!COLOR_KEYS.contains(name)) {
				e.put("colors.unknown", "지원하지 않는 칸입니다");
			}
		}
		Pattern pattern = upload ? HEX_UPLOAD : HEX_STRICT;
		Map<String, String> v = new LinkedHashMap<>();
		boolean valid = !e.containsKey("colors.unknown");
		for (String k : COLOR_KEYS) {
			JsonNode c = n.get(k);
			if (c == null) {
				e.put("colors." + k, "일곱 색을 모두 적어야 합니다");
				valid = false;
			}
			else if (!c.isString() || !pattern.matcher(c.stringValue()).matches()) {
				e.put("colors." + k, "#rrggbb 꼴이어야 합니다");
				valid = false;
			}
			else {
				v.put(k, c.stringValue().toLowerCase(Locale.ROOT));
			}
		}
		if (!valid) {
			return null;
		}
		for (Pair p : PAIRS) {
			if (contrast(v.get(p.fg()), v.get(p.bg())) < p.min()) {
				e.merge("colors." + p.fg(), "대비가 부족합니다(" + p.fg() + "·" + p.bg() + " " + p.min() + " 이상)",
						(a, b) -> a + ", " + b);
			}
		}
		return new Colors(v.get("background"), v.get("foreground"), v.get("muted"), v.get("muted-foreground"),
				v.get("primary"), v.get("primary-foreground"), v.get("border"));
	}

}
