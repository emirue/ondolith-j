package dev.ondolithj.ops;

import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.shared.ThemeSpec.Colors;
import dev.ondolithj.shared.ThemeSpec.Layout;
import dev.ondolithj.shared.ThemeSpec.Resolved;
import dev.ondolithj.shared.Themes;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.HashMap;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * GET /api/site — 사이트 이름·유형과 해결된 활성 테마(운영 컨텍스트에만 있다, 1-D 스펙 5.1).
 * 세션·권한·요청을 읽지 않는다 — 쿠키가 있든 없든 같은 바이트다. 로그를 남기지 않는다.
 */
@RestController
public class SiteController {

	record Site(String name, String type, SiteTheme theme) {
	}

	/** 관리 상세(ThemesController)도 같은 모양으로 내보낸다. */
	public record SiteTheme(String key, String base, @Schema(nullable = true) Colors colors, String font, String density,
			String radius, Layout layout) {

		public static SiteTheme of(Resolved r) {
			return new SiteTheme(r.key(), r.base(), r.colors(), r.font(), r.density(), r.radius(), r.layout());
		}
	}

	private final JdbcClient jdbc;

	private final Themes themes;

	SiteController(JdbcClient jdbc, Themes themes) {
		this.jdbc = jdbc;
		this.themes = themes;
	}

	@PublicApi
	@GetMapping("/api/site")
	Site site() {
		// 질의 하나로 세 설정을 읽는다. 활성 테마가 사용자 정의일 때만 themes 를 한 번 더 읽는다
		Map<String, String> values = new HashMap<>();
		jdbc.sql("SELECT key, value FROM settings WHERE key IN ('site.name', 'site.type', 'theme.active')")
			.query(rs -> {
				values.put(rs.getString(1), rs.getString(2));
			});
		return new Site(values.getOrDefault("site.name", ""), values.getOrDefault("site.type", ""),
				SiteTheme.of(themes.effective(values.get("theme.active"))));
	}
}
