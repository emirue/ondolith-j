package dev.ondolithj.ops;

import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.shared.ApiErrors;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.ThemeSpec;
import dev.ondolithj.shared.Themes;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * GET /api/theme-screens — 활성 테마가 선언한 화면의 저장값(6-J2, U12 (가)). 코어는 이 값을 HTML·스타일로 그리지 않는다 — 그리기는 React 소스를 고친 설치처 몫이다.
 * 값은 관리자가 A-212 에서 넣은 공개용 글이다(화면이 「공개됩니다」를 알린다). 선언에 있는 칸만, 지금 선언으로 다시 검사한 값만 낸다 — 다른 테마의 값·선언 밖 칸·
 * 검사에 떨어지는 옛 값은 없다. 선언된 칸은 모두 키가 있고 값이 없으면 사진 칸까지 빈 글자다(원문 D41 7절의 글 칸과 같다 — null 을 내면 생성 타입 string 과 어긋난다). 사진은 공개 주소다(행 존재는 저장 때 본다, J1 M-8).
 * /api/site 에 싣지 않는다 — 최대 10화면 × 20칸 × 5,000자라 모든 화면이 읽는 /api/site 를 키우고, /api/site 에는 읽기 한도가 없다.
 * 처리기 맨 앞에서 공개 읽기 IP 한도(4-B PB-3, 검색·목록과 한 키)를 센다. 처리기는 세션·권한을 읽지 않는다. 필터 체인은 /api/site·/api/menus·/api/health 와 같다(로그인 쿠키를 붙이면
 * spring_session.last_access_time 이 바뀐다 — 기존 API 체인 전체의 동작). Cache-Control 은 체인 기본(no-store)이다.
 */
@RestController
class ThemeValuesController {

	record ThemeValues(@Schema(description = "화면 키 → (칸 키 → 값). 활성 테마가 선언한 화면·칸 차례이고 값이 없으면 빈 글자. 사진은 /api/media/{id}") Map<String, Map<String, String>> screens) {
	}

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	private final JdbcClient jdbc;

	private final Themes themes;

	private final RateLimiter limiter;

	private final RateLimitProperties limits;

	ThemeValuesController(JdbcClient jdbc, Themes themes, RateLimiter limiter, RateLimitProperties limits) {
		this.jdbc = jdbc;
		this.themes = themes;
		this.limiter = limiter;
		this.limits = limits;
	}

	@PublicApi
	@GetMapping("/api/theme-screens")
	@ApiResponse(responseCode = "200", description = "활성 테마가 선언한 화면의 공개 값. 화면이 없는 테마(내장·깨진 선언)면 빈 객체")
	@ApiResponse(responseCode = "429", description = "IP 의 분당 공개 읽기 한도(검색·글 목록·상품 목록과 합산). Retry-After", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
	ThemeValues themeScreens(HttpServletRequest request) {
		ApiErrors.within(limiter.hit("read-ip:" + ClientIp.key(request), limits.publicReadIp()));
		Themes.Active active = themes.active();
		Map<String, JsonNode> stored = new HashMap<>();
		// 화면이 없으면 값을 읽지 않는다(원문 D41 7절). 선언에서 빠진 화면의 옛 행도 읽지 않는다
		if (!active.screens().isEmpty()) {
			String[] keys = active.screens().stream().map(ThemeSpec.Screen::key).toArray(String[]::new);
			jdbc.sql("SELECT screen_key, data::text FROM theme_screen_values WHERE theme_key = ? AND screen_key = ANY(?::text[])").params(active.key(), keys)
				.query(rs -> {
					stored.put(rs.getString(1), MAPPER.readTree(rs.getString(2)));
				});
		}
		Map<String, Map<String, String>> screens = new LinkedHashMap<>();
		for (ThemeSpec.Screen s : active.screens()) {
			JsonNode data = stored.getOrDefault(s.key(), MAPPER.createObjectNode());
			Map<String, String> values = new LinkedHashMap<>();
			for (ThemeSpec.Field f : s.fields()) {
				String v = ThemeSpec.value(f.type(), data.get(f.key()));
				values.put(f.key(), v == null || v.isEmpty() ? "" : f.type().equals("image") ? "/api/media/" + v : v);
			}
			screens.put(s.key(), values);
		}
		return new ThemeValues(screens);
	}
}
