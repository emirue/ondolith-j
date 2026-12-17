package dev.ondolithj.ops;

import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.mail.MailSettings;
import dev.ondolithj.shared.AuthSettings;
import dev.ondolithj.shared.Business;
import dev.ondolithj.shared.HiddenMenus;
import dev.ondolithj.shared.Seal;
import dev.ondolithj.shared.SiteMode;
import dev.ondolithj.shared.ThemeSpec.Colors;
import dev.ondolithj.shared.ThemeSpec.Layout;
import dev.ondolithj.shared.ThemeSpec.Resolved;
import dev.ondolithj.shared.Themes;
import dev.ondolithj.shared.Turnstile;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * GET /api/site — 사이트 이름·유형과 해결된 활성 테마(운영 컨텍스트에만 있다, 1-D 스펙 5.1), 「메일 설정 있음」(1-E 스펙 6.11),
 * 가입 칸 넷(7.6 — 「가입 가능」과 인증·방식·닫힘의 원래 값), 사업자 정보 열 칸(3-A1 스펙 A1-9 — 공개 값), 기본 설명(4-D PD-18 — 메타에 실리는 공개 값),
 * 관리자 메뉴 숨김(6-A FR-720 — 숨긴 키와 고를 수 있는 키. 관리 셸과 A-201 폼이 읽는다. 화면을 막지 않는 편의이고 키는 공개 소스의 화면 주소라 공개 값으로 둔다),
 * 로고·파비콘(6-I FR-310 — 공개 머리글과 A-201 미리보기가 읽는 사진 주소. 사진은 id 를 아는 누구나 이미 본다),
 * Turnstile 사이트 키(6-G FR-216 — 켜져 있을 때만. 위젯에 실리는 공개 값이고, 서버 검사와 같은 판정 Turnstile.siteKey 를 쓴다),
 * GA4 측정 ID(6-G FR-714 — 없으면 null. 공개 화면의 gtag.js 에 실리는 공개 값이다),
 * 카카오맵 JavaScript 키(6-H FR-716 — 없으면 null. 본문 지도와 편집기 「지도 넣기」의 SDK 주소에 실리는 공개 값이다).
 * type 은 DB 가 아니라 이 컨텍스트가 뜬 모드다(3-A1 스펙 A1-7) — 라우트와 화면이 갈리지 않는다.
 * 세션·권한·요청을 읽지 않는다 — 쿠키가 있든 없든 같은 바이트다. 로그를 남기지 않는다.
 */
@RestController
public class SiteController {

	/** orderView: 관리 「주문」(A-504·A-505)이 있다 — shop 과 주문이 남은 cms(3-F 스펙 PF-22 ⑦). */
	record Site(String name, String type, SiteTheme theme, boolean mailAvailable, boolean signupOpen,
			boolean emailVerificationRequired, String signupMethod, boolean signupClosed, Business business, boolean orderView,
			String description, List<String> hiddenMenus, List<String> menuChoices, @Schema(nullable = true) String logo,
			@Schema(nullable = true) String favicon, @Schema(nullable = true) String turnstileSiteKey,
			@Schema(nullable = true) String ga4Id, @Schema(nullable = true) String kakaoMapKey) {
	}

	// 질의 하나로 이름·설명·테마, 메일 판정 키 넷, 가입 키 셋, 사업자 키 열, 로고·파비콘을 읽는다(1-E 스펙 3.4·7.6, 3-A1 스펙 3절).
	// 로고·파비콘은 사진 행이 있을 때만 — 껍데기(ShellController)의 대표 이미지와 같은 거름이다(깨진 값은 캐스트 전에 거른다)
	private static final String SQL = "SELECT key, value FROM settings WHERE key IN ('site.name', 'site.description', 'theme.active', '"
			+ HiddenMenus.KEY + "', "
			+ "'mail.host', 'mail.port', 'mail.from', 'mail.password', "
			+ "'auth.email_verification_required', 'auth.signup_method', 'auth.signup_closed', 'site.logo', 'site.favicon', "
			+ "'" + Turnstile.SITE_KEY + "', '" + Turnstile.SECRET_KEY + "', 'seo.ga4_id', 'map.kakao_key', "
			+ Business.KEYS.stream().map(k -> "'business." + k + "'").collect(Collectors.joining(", ")) + ") "
			+ "AND (key NOT IN ('site.logo', 'site.favicon') OR EXISTS (SELECT 1 FROM media m WHERE m.id = "
			+ "CASE WHEN value ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' THEN value::uuid END))";

	/** 관리 상세(ThemesController)도 같은 모양으로 내보낸다. */
	public record SiteTheme(String key, String base, @Schema(nullable = true) Colors colors, String font, String density,
			String radius, Layout layout) {

		public static SiteTheme of(Resolved r) {
			return new SiteTheme(r.key(), r.base(), r.colors(), r.font(), r.density(), r.radius(), r.layout());
		}
	}

	private final JdbcClient jdbc;

	private final Themes themes;

	private final Seal seal;

	private final SiteMode siteMode;

	SiteController(JdbcClient jdbc, Themes themes, Seal seal, SiteMode siteMode) {
		this.jdbc = jdbc;
		this.themes = themes;
		this.seal = seal;
		this.siteMode = siteMode;
	}

	private static String photo(String id) {
		return id == null ? null : "/api/media/" + id;
	}

	@PublicApi
	@GetMapping("/api/site")
	Site site() {
		// 활성 테마가 사용자 정의일 때만 themes 를 한 번 더 읽는다
		Map<String, String> values = new HashMap<>();
		jdbc.sql(SQL)
			.query(rs -> {
				values.put(rs.getString(1), rs.getString(2));
			});
		boolean mail = MailSettings.state(values, seal) == MailSettings.State.CONFIGURED;
		AuthSettings auth = AuthSettings.of(values);
		return new Site(values.getOrDefault("site.name", ""), siteMode.key(),
				SiteTheme.of(themes.effective(values.get("theme.active"))), mail, auth.signupOpen(mail),
				auth.verificationRequired(), auth.method(), auth.closed(), Business.of(values), siteMode != SiteMode.CMS,
				values.getOrDefault("site.description", ""), HiddenMenus.hidden(values.get(HiddenMenus.KEY), siteMode),
				HiddenMenus.choices(siteMode), photo(values.get("site.logo")), photo(values.get("site.favicon")),
				Turnstile.siteKey(values).orElse(null), values.getOrDefault("seo.ga4_id", "").isEmpty() ? null : values.get("seo.ga4_id"),
				values.getOrDefault("map.kakao_key", "").isEmpty() ? null : values.get("map.kakao_key"));
	}
}
