package dev.ondolithj.ops;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.shared.ThemeSpec;
import dev.ondolithj.shared.ThemeSpec.Colors;
import dev.ondolithj.shared.ThemeSpec.Layout;
import dev.ondolithj.shared.ThemeSpec.Resolved;
import dev.ondolithj.shared.Themes;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * 껍데기 테마(4-D 스펙 PD-15·P4D-15) 중 DB 없이 보는 것: 허용 목록과 applyTheme.ts 와의 짝. DB 의 값은 Themes 가 먼저 거르므로, 허용 목록은
 * 손으로 만든 값으로만 Red 를 낼 수 있다. 공개 경로의 실제 응답은 ShellApiTest 의 P4D_15.
 */
class ShellThemeTest {

	static final Layout LAYOUT = new Layout("bar", "inline");

	static final String EVIL = "red;}</style><script>x()</script>";

	@Test
	void P4D_15_허용_목록_밖의_값은_싣지_않는다() {
		Resolved t = new Resolved("x", "dark\" onload=\"x()", new Colors(EVIL, "#ABCDEF", "#12345", "#1234567", "#0b5cad\n", "#ffffff",
				"#b8c7d9"), "comic", "\"><script>x()</script>", "large", LAYOUT);
		assertThat(ShellController.htmlAttrs(t)).isEqualTo(" data-radius=\"large\"");
		assertThat(ShellController.bootStyle(t))
			.isEqualTo("<style id=\"theme-boot\">:root{--primary-foreground:#ffffff;--border:#b8c7d9;--input:#b8c7d9;}</style>");
		// 통과한 색이 없으면 빈 <style> 도 싣지 않는다
		Resolved none = new Resolved("x", "light", new Colors(EVIL, EVIL, EVIL, EVIL, EVIL, EVIL, EVIL), "sans", "normal", "medium",
				LAYOUT);
		assertThat(ShellController.bootStyle(none)).isEmpty();
	}

	@Test
	void P4D_15_기본값은_싣지_않아_기본_테마는_껍데기_바이트_그대로다() {
		assertThat(ShellController.htmlAttrs(Themes.DEFAULT)).isEmpty();
		assertThat(ShellController.bootStyle(Themes.DEFAULT)).isEmpty();
		assertThat(ShellController.htmlAttrs(Themes.DARK)).isEqualTo(" class=\"dark\"");
		assertThat(ShellController.bootStyle(Themes.DARK)).isEmpty();
		Resolved all = new Resolved("x", "dark", null, "mono", "compact", "none", LAYOUT);
		assertThat(ShellController.htmlAttrs(all)).isEqualTo(" class=\"dark\" data-font=\"mono\" data-density=\"compact\" data-radius=\"none\"");
	}

	/** 키마다 다른 색을 넣고, 백엔드가 쓴 「변수:색」이 applyTheme.ts 의 COLOR_VARS 표로 만든 것과 차례까지 같은지 본다. 글꼴·밀도·반경 목록도 대조한다. */
	@Test
	void P4D_15_색_변수_표와_글꼴_밀도_반경_목록이_applyTheme_ts_와_같다() throws Exception {
		String src = Files.readString(Path.of("../front/src/features/site/applyTheme.ts"));
		for (var e : Map.of("FONTS", ThemeSpec.FONTS, "DENSITIES", ThemeSpec.DENSITIES, "RADII", ThemeSpec.RADII).entrySet()) {
			Matcher m = Pattern.compile("const " + e.getKey() + " = \\[([^\\]]*)\\]").matcher(src);
			assertThat(m.find()).as(e.getKey()).isTrue();
			assertThat(quoted(m.group(1))).as(e.getKey()).isEqualTo(e.getValue());
		}
		int at = src.indexOf("export const COLOR_VARS");
		String table = src.substring(at, src.indexOf("};", at));
		List<String> keys = List.of("background", "foreground", "muted", "muted-foreground", "primary", "primary-foreground", "border");
		List<String> seen = new ArrayList<>();
		StringBuilder css = new StringBuilder();
		Matcher row = Pattern.compile("\"?([a-z-]+)\"?: \\[([^\\]]*)\\]").matcher(table);
		int vars = 0;
		while (row.find()) {
			seen.add(row.group(1));
			String hex = "#00000" + (keys.indexOf(row.group(1)) + 1);
			for (String name : quoted(row.group(2))) {
				css.append(name).append(':').append(hex).append(';');
				vars++;
			}
		}
		assertThat(seen).isEqualTo(keys);
		assertThat(vars).isEqualTo(16);
		Colors c = new Colors("#000001", "#000002", "#000003", "#000004", "#000005", "#000006", "#000007");
		assertThat(ShellController.bootStyle(new Resolved("x", "light", c, "sans", "normal", "medium", LAYOUT)))
			.isEqualTo("<style id=\"theme-boot\">:root{" + css + "}</style>");
	}

	static List<String> quoted(String s) {
		List<String> out = new ArrayList<>();
		Matcher m = Pattern.compile("\"([^\"]*)\"").matcher(s);
		while (m.find()) {
			out.add(m.group(1));
		}
		return out;
	}
}
