package dev.ondolithj.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 테마 선언 검증기(1-D 스펙 3·8.1·9절). 벡터는 {@code theme/themes.json} 이고 프런트 시험도 같은 파일을 읽는다.
 * 벡터는 JsonNode 로 읽는다 — 레코드로 바인딩하면 Jackson 이 숫자·null 을 문자열로 바꿔 「숫자」 벡터가 사라진다.
 */
class ThemeSpecTest {

	static final JsonMapper MAPPER = JsonMapper.builder().build();

	static final JsonNode VECTORS = load();

	static JsonNode load() {
		try (InputStream in = ThemeSpecTest.class.getResourceAsStream("/theme/themes.json")) {
			return MAPPER.readTree(in);
		}
		catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	static final String OCEAN_COLORS = """
			{"background":"#fbfdff","foreground":"#0b1b2b","muted":"#e6eef7","muted-foreground":"#3a4d63",
			 "primary":"#0b5cad","primary-foreground":"#ffffff","border":"#b8c7d9"}""";

	static final String OCEAN = """
			{"format":1,"key":"ocean","name":"오션","author":"예시 제작자","version":"1.0.0","requires":"0.1.0","base":"light",
			 "colors":%s,"font":"sans","density":"normal","radius":"medium","layout":{"header":"bar","menu":"inline"}}"""
		.formatted(OCEAN_COLORS);

	static JsonNode json(String text) {
		return MAPPER.readTree(text);
	}

	static ThemeSpec.Ok ok(ThemeSpec.Result r) {
		assertThat(r).as("%s", r).isInstanceOf(ThemeSpec.Ok.class);
		return (ThemeSpec.Ok) r;
	}

	static Set<String> paths(ThemeSpec.Result r) {
		assertThat(r).as("%s", r).isInstanceOf(ThemeSpec.Err.class);
		return new TreeSet<>(((ThemeSpec.Err) r).errors().keySet());
	}

	static Set<String> strings(JsonNode array) {
		Set<String> out = new TreeSet<>();
		array.forEach(v -> {
			if (v.isString()) {
				out.add(v.asString());
			}
		});
		return out;
	}

	/** 색이 일곱 한 벌인 유효 선언에서 border(대비 짝이 없는 칸) 한 칸만 vector 로 바꾼다. */
	static JsonNode withBorder(JsonNode vector) {
		ObjectNode decl = (ObjectNode) json(OCEAN);
		((ObjectNode) decl.get("colors")).set("border", vector);
		return decl;
	}

	// ---- hex 벡터(CSS 로 흘러가는 유일한 문자열) ----

	@Test
	void hex_허용_벡터는_모두_Ok_이고_값이_그대로다() {
		JsonNode allow = VECTORS.at("/hex/allow");
		assertThat(allow).hasSize(5);
		for (JsonNode v : allow) {
			for (boolean upload : new boolean[] { false, true }) {
				ThemeSpec.Ok ok = ok(ThemeSpec.parse(withBorder(v), upload));
				assertThat(ok.declaration().resolved().colors().border()).as("[%s]", v).isEqualTo(v.asString());
			}
		}
	}

	@Test
	void hex_거부_벡터는_내보낼_때_모드에서_모두_colors_border_하나만_틀린다() {
		JsonNode reject = VECTORS.at("/hex/reject");
		assertThat(reject.size()).isGreaterThanOrEqualTo(50);
		for (JsonNode v : reject) {
			assertThat(paths(ThemeSpec.parse(withBorder(v), false))).as("[%s]", v).containsExactly("colors.border");
		}
	}

	@Test
	void hex_거부_벡터는_업로드_모드에서도_대문자_셋만_빼고_거부된다() {
		JsonNode upload = VECTORS.at("/hex/upload_only");
		Set<String> uploadIns = new TreeSet<>();
		upload.forEach(u -> uploadIns.add(u.get("in").asString()));
		assertThat(uploadIns).hasSize(3);
		for (JsonNode v : VECTORS.at("/hex/reject")) {
			if (v.isString() && uploadIns.contains(v.asString())) {
				continue;
			}
			assertThat(paths(ThemeSpec.parse(withBorder(v), true))).as("[%s]", v).containsExactly("colors.border");
		}
		// 대문자 셋은 거부 목록에도 들어 있다(프런트·내보낼 때는 거부하므로)
		for (JsonNode u : upload) {
			assertThat(strings(VECTORS.at("/hex/reject"))).as(u.get("in").asString()).contains(u.get("in").asString());
			ThemeSpec.Ok ok = ok(ThemeSpec.parse(withBorder(u.get("in")), true));
			assertThat(ok.declaration().resolved().colors().border()).isEqualTo(u.get("out").asString());
		}
	}

	@Test
	void 색_하나라도_틀리면_대비는_계산하지_않는다() {
		// 같은 회색이라 대비 짝이 모두 실패하지만 border 가 틀렸으므로 border 오류만 나온다
		ObjectNode decl = (ObjectNode) json("{\"format\":1,\"key\":\"ocean\",\"name\":\"오션\",\"base\":\"light\"}");
		ObjectNode colors = decl.putObject("colors");
		for (String k : List.of("background", "foreground", "muted", "muted-foreground", "primary", "primary-foreground")) {
			colors.put(k, "#808080");
		}
		colors.put("border", "red");
		assertThat(paths(ThemeSpec.parse(decl, true))).containsExactly("colors.border");
		colors.put("border", "#808080");
		assertThat(paths(ThemeSpec.parse(decl, true))).containsExactly("colors.foreground", "colors.muted-foreground",
				"colors.primary", "colors.primary-foreground");
	}

	// ---- 선언 벡터 ----

	@Test
	void 선언_벡터는_업로드와_내보낼_때_두_모드_모두_기대대로다() {
		JsonNode declarations = VECTORS.get("declarations");
		assertThat(declarations.size()).isGreaterThanOrEqualTo(100);
		int oks = 0;
		for (JsonNode d : declarations) {
			String id = d.get("id").asString();
			for (boolean upload : new boolean[] { true, false }) {
				ThemeSpec.Result r = ThemeSpec.parse(d.get("json"), upload);
				if (d.get("ok").asBoolean()) {
					assertThat(r).as("%s upload=%s", id, upload).isInstanceOf(ThemeSpec.Ok.class);
				}
				else {
					assertThat(paths(r)).as("%s upload=%s", id, upload).isEqualTo(strings(d.get("errors")));
				}
			}
			oks += d.get("ok").asBoolean() ? 1 : 0;
		}
		assertThat(oks).isEqualTo(20);
	}

	@Test
	void 오류_경로와_문구는_입력을_되비추지_않는_상수다() {
		for (JsonNode d : VECTORS.get("declarations")) {
			ThemeSpec.Result r = ThemeSpec.parse(d.get("json"), true);
			if (r instanceof ThemeSpec.Err err) {
				assertThat(err.errors()).as(d.get("id").asString()).isNotEmpty().hasSizeLessThanOrEqualTo(12);
				err.errors().forEach((path, message) -> {
					assertThat(path).matches("declaration|[a-z]+(\\.[a-z-]+)?");
					assertThat(message).isNotBlank().doesNotContain("evil").doesNotContain("\u0000");
				});
			}
		}
		// 모르는 키 이름은 경로에 실리지 않는다(알려진 지원 안 함 칸 다섯만 이름이 경로다)
		ThemeSpec.Err err = (ThemeSpec.Err) ThemeSpec.parse(json("{\"evil.example/a\":1}"), true);
		assertThat(err.errors()).containsKey("unknown").doesNotContainKey("evil.example/a");
	}

	@Test
	void 오류는_한꺼번에_경로별로_나온다() {
		JsonNode in = json("""
				{"format":2,"key":"Bad","name":"","base":"blue","font":"comic","density":"huge","radius":"round",
				 "layout":{"header":"left","menu":"grid"},"screens":[],"version":"v1","requires":"1.2"}""");
		Map<String, String> errors = ((ThemeSpec.Err) ThemeSpec.parse(in, true)).errors();
		assertThat(errors.keySet()).containsExactlyInAnyOrder("format", "key", "name", "base", "font", "density", "radius",
				"layout.header", "layout.menu", "screens", "version", "requires");
		assertThat(errors.values()).allSatisfy(m -> assertThat(m).isNotBlank());
	}

	@Test
	void 정상_선언은_모두_toJson_을_거쳐_내보낼_때_모드로_다시_읽어도_같다() {
		for (JsonNode d : VECTORS.get("declarations")) {
			if (!d.get("ok").asBoolean()) {
				continue;
			}
			String id = d.get("id").asString();
			ThemeSpec.Declaration first = ok(ThemeSpec.parse(d.get("json"), true)).declaration();
			String stored = ThemeSpec.toJson(first);
			assertThat(stored.getBytes(StandardCharsets.UTF_8).length).as(id).isLessThanOrEqualTo(4096);
			assertThat(ThemeSpec.toJson(first)).as(id).isEqualTo(stored);
			ThemeSpec.Declaration again = ok(ThemeSpec.parse(json(stored), false)).declaration();
			assertThat(again).as(id).isEqualTo(first);
			assertThat(ThemeSpec.toJson(again)).as(id).isEqualTo(stored);
		}
	}

	@Test
	void 대문자로_올린_색은_소문자로_저장되고_같은_값을_내보낼_때_모드로_읽으면_거부된다() {
		ObjectNode upperDecl = (ObjectNode) json(OCEAN);
		ObjectNode upperColors = (ObjectNode) upperDecl.get("colors");
		for (String k : new ArrayList<>(upperColors.propertyNames())) {
			upperColors.put(k, upperColors.get(k).asString().toUpperCase());
		}
		String upper = upperDecl.toString();
		assertThat(upper).contains("#0B5CAD").contains("\"muted-foreground\"");
		ThemeSpec.Declaration d = ok(ThemeSpec.parse(json(upper), true)).declaration();
		assertThat(d.resolved().colors().primary()).isEqualTo("#0b5cad");
		assertThat(d.resolved().colors().background()).isEqualTo("#fbfdff");
		String stored = ThemeSpec.toJson(d);
		assertThat(stored).contains("\"primary\":\"#0b5cad\"").doesNotContain("#0B5CAD");
		assertThat(ThemeSpec.parse(json(upper), false)).isInstanceOf(ThemeSpec.Err.class);
		assertThat(paths(ThemeSpec.parse(json(upper), false))).containsExactlyInAnyOrder("colors.background",
				"colors.foreground", "colors.muted", "colors.muted-foreground", "colors.primary",
				"colors.primary-foreground", "colors.border");
		assertThat(ok(ThemeSpec.parse(json(stored), false)).declaration()).isEqualTo(d);
	}

	@Test
	void 선택_칸은_기본값으로_채워지고_이름은_앞뒤_공백이_빠진다() {
		ThemeSpec.Declaration d = ok(ThemeSpec.parse(json("{\"format\":1,\"key\":\"ocean\",\"name\":\"  오션\\u00a0\",\"base\":\"dark\"}"), true))
			.declaration();
		assertThat(d.name()).isEqualTo("오션");
		assertThat(d.author()).isNull();
		assertThat(d.version()).isNull();
		assertThat(d.requires()).isNull();
		ThemeSpec.Resolved r = d.resolved();
		assertThat(r.key()).isEqualTo("ocean");
		assertThat(r.base()).isEqualTo("dark");
		assertThat(r.colors()).isNull();
		assertThat(r.font()).isEqualTo("sans");
		assertThat(r.density()).isEqualTo("normal");
		assertThat(r.radius()).isEqualTo("medium");
		assertThat(r.layout()).isEqualTo(new ThemeSpec.Layout("bar", "inline"));
	}

	@Test
	void 열거형_목록() {
		assertThat(ThemeSpec.BASES).containsExactly("light", "dark");
		assertThat(ThemeSpec.FONTS).containsExactly("sans", "system", "serif", "mono");
		assertThat(ThemeSpec.DENSITIES).containsExactly("compact", "normal", "relaxed");
		assertThat(ThemeSpec.RADII).containsExactly("none", "small", "medium", "large");
		assertThat(ThemeSpec.HEADERS).containsExactly("bar", "centered");
		assertThat(ThemeSpec.MENUS).containsExactly("inline", "stacked");
	}

	@Test
	void 입력이_바뀌지_않고_키_순서가_달라도_toJson_이_같고_고정_꼴이다() {
		JsonNode in = json(OCEAN);
		String before = in.toString();
		String stored = ThemeSpec.toJson(ok(ThemeSpec.parse(in, true)).declaration());
		assertThat(in.toString()).isEqualTo(before);
		assertThat(stored).isEqualTo("{\"format\":1,\"key\":\"ocean\",\"name\":\"오션\",\"author\":\"예시 제작자\",\"version\":\"1.0.0\","
				+ "\"requires\":\"0.1.0\",\"base\":\"light\",\"colors\":{\"background\":\"#fbfdff\",\"foreground\":\"#0b1b2b\","
				+ "\"muted\":\"#e6eef7\",\"muted-foreground\":\"#3a4d63\",\"primary\":\"#0b5cad\",\"primary-foreground\":\"#ffffff\","
				+ "\"border\":\"#b8c7d9\"},\"font\":\"sans\",\"density\":\"normal\",\"radius\":\"medium\","
				+ "\"layout\":{\"header\":\"bar\",\"menu\":\"inline\"}}");
		// 같은 선언을 키 순서만 뒤집어(색·최상위 모두) 읽어도 같다
		List<String> names = new ArrayList<>(in.propertyNames());
		java.util.Collections.reverse(names);
		ObjectNode reversed = MAPPER.createObjectNode();
		for (String n : names) {
			reversed.set(n, in.get(n));
		}
		assertThat(ThemeSpec.toJson(ok(ThemeSpec.parse(reversed, true)).declaration())).isEqualTo(stored);
		assertThat(ThemeSpec.toJson(ok(ThemeSpec.parse(json("{\"format\":1,\"key\":\"default\",\"name\":\"기본\",\"base\":\"light\"}"), true)).declaration()))
			.isEqualTo("{\"format\":1,\"key\":\"default\",\"name\":\"기본\",\"base\":\"light\",\"font\":\"sans\",\"density\":\"normal\","
					+ "\"radius\":\"medium\",\"layout\":{\"header\":\"bar\",\"menu\":\"inline\"}}");
	}

	// ---- 대비(WCAG 2.x 상대 휘도) ----

	/** 서버 코드를 부르지 않는 독립 구현. */
	static double independentRatio(String a, String b) {
		double la = luminance(a);
		double lb = luminance(b);
		return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
	}

	static double luminance(String hex) {
		double[] c = new double[3];
		for (int i = 0; i < 3; i++) {
			double s = Integer.parseInt(hex.substring(1 + 2 * i, 3 + 2 * i), 16) / 255.0;
			c[i] = s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
		}
		return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
	}

	@Test
	void 대비_벡터는_독립_계산과_파일의_값과_일치하고_경계에서_반올림하지_않는다() {
		JsonNode contrast = VECTORS.get("contrast");
		assertThat(contrast.size()).isEqualTo(13);
		for (JsonNode c : contrast) {
			String a = c.get("a").asString();
			String b = c.get("b").asString();
			double min = c.get("ratio_min").asDouble();
			String label = a + " / " + b;
			double ratio = ThemeSpec.contrast(a, b);
			assertThat(ratio).as(label).isCloseTo(independentRatio(a, b), org.assertj.core.data.Offset.offset(1e-9));
			assertThat(ratio).as(label).isCloseTo(c.get("ratio").asDouble(), org.assertj.core.data.Offset.offset(1e-9));
			assertThat(ThemeSpec.contrast(b, a)).as(label).isEqualTo(ratio);
			assertThat(independentRatio(a, b) >= min).as(label + " 파일의 ok").isEqualTo(c.get("ok").asBoolean());
			assertThat(ratio >= min).as(label).isEqualTo(c.get("ok").asBoolean());
		}
		assertThat(ThemeSpec.contrast("#ffffff", "#000000")).isCloseTo(21.0, org.assertj.core.data.Offset.offset(1e-9));
		assertThat(ThemeSpec.contrast("#ffffff", "#ffffff")).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-9));
		assertThat(ThemeSpec.contrast("#FFFFFF", "#000000")).isCloseTo(21.0, org.assertj.core.data.Offset.offset(1e-9));
	}

	// ---- requires ----

	@Test
	void requiresMet_은_마디를_숫자로_비교한다() {
		assertThat(ThemeSpec.requiresMet("0.1.0", "0.1.0")).isTrue();
		assertThat(ThemeSpec.requiresMet("0.2.0", "0.1.0")).isFalse();
		assertThat(ThemeSpec.requiresMet("0.1.0", "0.2.0")).isTrue();
		assertThat(ThemeSpec.requiresMet("0.1.1", "0.1.0")).isFalse();
		assertThat(ThemeSpec.requiresMet("1.0.0", "0.99.99")).isFalse();
		// 사전순으로 비교하면 뒤집힌다
		assertThat(ThemeSpec.requiresMet("0.10.0", "0.9.0")).isFalse();
		assertThat(ThemeSpec.requiresMet("0.9.0", "0.10.0")).isTrue();
		// 빌드 접미(A-602 가 BuildProperties 의 0.0.1-SNAPSHOT 꼴을 낸다)는 마디 비교에서 뗀다
		assertThat(ThemeSpec.requiresMet("0.0.1", "0.0.1-SNAPSHOT")).isTrue();
		assertThat(ThemeSpec.requiresMet("0.1.0", "0.0.1-SNAPSHOT")).isFalse();
		assertThat(ThemeSpec.requiresMet(null, "0.0.1")).isTrue();
	}

	@Test
	void requiresMet_개발_빌드는_비교를_건너뛰고_형식이_틀린_요구와_코어는_false() {
		assertThat(ThemeSpec.requiresMet("99.0.0", "dev")).isTrue();
		assertThat(ThemeSpec.requiresMet("99.0.0", "dev-local")).isTrue();
		assertThat(ThemeSpec.requiresMet("1.2", "0.1.0")).isFalse();
		assertThat(ThemeSpec.requiresMet("1.2", "dev")).isFalse();
		assertThat(ThemeSpec.requiresMet("", "dev")).isFalse();
		assertThat(ThemeSpec.requiresMet("0.1.0", "garbage")).isFalse();
		assertThat(ThemeSpec.requiresMet("0.1.0", null)).isFalse();
		// 자릿수 넘침이 예외(공개 /api/site 500)가 되지 않는다
		assertThat(ThemeSpec.requiresMet("99999999999999999999.0.0", "0.1.0")).isFalse();
		assertThat(ThemeSpec.requiresMet("0.1.0", "99999999999999999999.0.0")).isFalse();
	}

	@Test
	void 어떤_입력도_예외를_던지지_않는다() {
		Collection<JsonNode> odd = List.of(json("null"), json("[]"), json("\"x\""), json("1"), json("{\"colors\":{\"border\":null}}"),
				json("{\"format\":1,\"key\":\"a\",\"name\":\"n\",\"base\":\"light\",\"layout\":{\"header\":null}}"),
				json("{\"format\":99999999999999999999,\"key\":null,\"name\":[],\"base\":{}}"));
		for (JsonNode n : odd) {
			assertThat(ThemeSpec.parse(n, true)).isInstanceOf(ThemeSpec.Err.class);
		}
		assertThat(ThemeSpec.parse(null, true)).isInstanceOf(ThemeSpec.Err.class);
	}

}
