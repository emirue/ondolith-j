package dev.ondolithj.admin;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.mail.MailLinks;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.SiteName;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * A-211 검색 노출 조회·저장(6-B, FR-718). 값은 모두 공개 문서·robots.txt 에 실리는 공개 값이라 재인증 없이 settings.update 로 연다(원문 A-211, A-201 과
 * 같다). 저장 차례는 SettingsController 와 같다: 칸 검사 → 한 트랜잭션에서 키마다 UPSERT → 커밋 뒤 바뀐 키 이름을 기록. 보내지 않은 칸(null)은 그대로다.
 */
@RestController
class SeoController {

	private static final String PROBLEM = "application/problem+json";

	/** 기본 설명(4-D PD-18). 키와 규칙은 A-201 저장과 같다 — 화면만 A-211 로 옮겼다(6-B). */
	private static final String DESCRIPTION = "site.description";

	private static final String NOINDEX = "seo.noindex";

	private static final String ROBOTS = "seo.robots_extra";

	private static final String GOOGLE = "seo.google_verification";

	private static final String NAVER = "seo.naver_verification";

	private static final String BING = "seo.bing_verification";

	private static final String IMAGE = "seo.og_image";

	/** GA4 측정 ID(6-G, FR-714). 공개 /api/site 가 같은 키로 낸다(SiteController). */
	private static final String GA4 = "seo.ga4_id";

	private static final List<String> KEYS = List.of(DESCRIPTION, NOINDEX, ROBOTS, GOOGLE, NAVER, BING, IMAGE, GA4);

	/** 원문 19-screen-io A-211: 공백 제거·대문자화 뒤 이 꼴이다. */
	private static final Pattern GA4_ID = Pattern.compile("G-[A-Z0-9]{1,30}");

	static final String BAD_GA4 = "G- 로 시작하는 측정 ID 를 넣으세요 (영문·숫자 30자 이하)";

	private static final Pattern UUID_FORMAT = Pattern
		.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

	static final String BAD_IMAGE = "올린 사진이 아닙니다";

	private static final int ROBOTS_MAX = 2000;

	/**
	 * 받는 줄: RFC 9309 의 User-agent·Disallow 와 Sitemap·Crawl-delay, 그리고 # 주석. 원문 목록에서 Allow 를 뺐다 — 가장 긴 일치가 이기고 길이가 같으면 Allow 가
	 * 이겨(2.2.2) 기본 Disallow 를 덮을 수 있고, *·$·퍼센트 인코딩까지 따지면 어느 Allow 가 덮는지 가를 수 없다.
	 */
	private static final Pattern DIRECTIVE = Pattern.compile("(?i)(user-agent|disallow|crawl-delay|sitemap)\\s*:\\s*(.*)");

	/** RFC 9309 2.2.1 의 product-token. robots.txt 는 User-agent 줄 묶음 뒤마다 기본 규칙을 되풀이한다(SitemapController). */
	private static final Pattern AGENT = Pattern.compile("\\*|[A-Za-z_-]+");

	/**
	 * 줄을 나눈 뒤 남은 제어 문자(탭은 공백이다)와 줄·문단 구분 문자(U+2028·U+2029). 줄 끝은 CR·LF 만이지만(RFC 9309) 다른 줄 끝도 줄로 나누는 파서가 있어(파이썬
	 * splitlines 는 U+0085·U+2028·U+2029·FS·GS·RS 도) 한 줄 안에 지시어를 숨길 수 있다(6-B 검토 I-1). U+0085·FS 등은 Cc 다.
	 */
	private static final Pattern CONTROL = Pattern.compile("[[\\p{Cc}\\p{Zl}\\p{Zp}]&&[^\\t]]");

	/** 콘솔이 주는 소유 확인 값의 모양(원문 A-211: 구글은 base64url, 네이버는 16진 40자, 빙은 16진 32자). 100자는 원문 상한이다. */
	private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_=-]{1,100}");

	static final String BAD_TOKEN = "콘솔이 준 태그나 그 content 값을 넣으세요 (영문·숫자·-·_·= 100자 이하)";

	static final String BAD_ROBOTS = "User-agent(영문·-·_ 이름 또는 *)·Disallow·Crawl-delay·Sitemap(이 사이트 주소) 줄과 # 주석만 적을 수 있습니다 (%d번째 줄)";

	/** ogImage 는 사진(media) id, 없으면 빈 글자. ga4Id 도 없으면 빈 글자. */
	record SeoView(String description, boolean noindex, String robotsExtra, String googleVerification, String naverVerification, String bingVerification,
			String ogImage, String ga4Id) {
	}

	/** 고정 레코드(D86 2.5). 빠지거나 null 인 칸은 그대로다. */
	record SeoRequest(String description, Boolean noindex, String robotsExtra, String googleVerification, String naverVerification, String bingVerification,
			String ogImage, String ga4Id) {
	}

	private final JdbcClient jdbc;

	private final OperationLog operationLog;

	private final TransactionTemplate tx;

	private final MailLinks links;

	SeoController(JdbcClient jdbc, OperationLog operationLog, TransactionTemplate tx, MailLinks links) {
		this.jdbc = jdbc;
		this.operationLog = operationLog;
		this.tx = tx;
		this.links = links;
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@GetMapping("/api/admin/seo")
	@ApiResponse(responseCode = "200", description = "저장된 값. 없으면 끔·빈 글자")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	SeoView view() {
		Map<String, String> v = new HashMap<>();
		jdbc.sql("SELECT key, value FROM settings WHERE key IN (:keys)").param("keys", KEYS).query(rs -> {
			v.put(rs.getString(1), rs.getString(2));
		});
		return new SeoView(v.getOrDefault(DESCRIPTION, ""), "true".equals(v.get(NOINDEX)), v.getOrDefault(ROBOTS, ""), v.getOrDefault(GOOGLE, ""), v.getOrDefault(NAVER, ""),
				v.getOrDefault(BING, ""), v.getOrDefault(IMAGE, ""), v.getOrDefault(GA4, ""));
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@PostMapping("/api/admin/seo")
	@ApiResponse(responseCode = "204", description = "저장됨(값이 같아도)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·noindex 가 참거짓이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.description(300자 초과·제어 문자)·errors.robots_extra(2000자 초과·받지 않는 줄 — 몇째 줄인지)·errors.google_verification·naver_verification·bing_verification(값 모양이 아님·다른 콘솔의 태그)·errors.og_image(올린 사진 id 가 아님)·errors.ga4_id(공백 제거·대문자화 뒤 G- + 영숫자 1~30자가 아님)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> save(@RequestBody SeoRequest req, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		// 화면(SeoPage)의 칸 차례로 검사한다 — 화면은 첫 오류 칸에 초점을 준다
		Map<String, String> errors = new LinkedHashMap<>();
		Map<String, String> values = new LinkedHashMap<>();
		if (req.description() != null) {
			SiteName.optionalError(req.description(), 300).ifPresentOrElse(m -> errors.put("description", m),
					() -> values.put(DESCRIPTION, SiteName.optional(req.description())));
		}
		if (req.noindex() != null) {
			values.put(NOINDEX, req.noindex().toString());
		}
		// 메타 이름은 ShellController.home 과 같다
		verification(req.googleVerification(), GOOGLE, "google-site-verification", errors, values);
		verification(req.naverVerification(), NAVER, "naver-site-verification", errors, values);
		verification(req.bingVerification(), BING, "msvalidate.01", errors, values);
		if (req.robotsExtra() != null) {
			robots(req.robotsExtra(), errors, values);
		}
		// 대표 이미지는 media 행이 있는 사진의 id 다. 화면은 A-310 으로 올리지만 회원이 게시판에 올린 사진(P-214)도 같은 표라 받는다 — 사진은 id 를 아는
		// 누구나 이미 본다(MediaController, 1-C3)라 볼 수 있는 범위가 넓어지지 않는다. 빈 값은 빼기다
		if (req.ogImage() != null) {
			String id = req.ogImage().strip();
			if (id.isEmpty()) {
				values.put(IMAGE, "");
			}
			else if (UUID_FORMAT.matcher(id).matches() && jdbc.sql("SELECT EXISTS (SELECT 1 FROM media WHERE id = ?)")
				.param(UUID.fromString(id)).query(Boolean.class).single()) {
				values.put(IMAGE, UUID.fromString(id).toString());
			}
			else {
				errors.put("og_image", BAD_IMAGE);
			}
		}
		String ga4 = req.ga4Id() == null ? null : req.ga4Id().strip().toUpperCase(Locale.ROOT);
		if (ga4 != null && !ga4.isEmpty() && !GA4_ID.matcher(ga4).matches()) {
			errors.put("ga4_id", BAD_GA4);
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		// GA4 의 이전 값은 같은 트랜잭션에서 잠가 읽는다 — 기록에 이전 → 새 값을 남긴다(메뉴 숨김과 같은 꼴)
		String[] analytics = new String[2];
		List<String> changed = tx.execute(s -> {
			List<String> keys = new ArrayList<>();
			values.forEach((k, v) -> jdbc.sql(SettingsController.UPSERT).params(k, v).query(String.class).optional().ifPresent(keys::add));
			if (ga4 != null) {
				String before = jdbc.sql("SELECT value FROM settings WHERE key = ? FOR UPDATE").param(GA4).query(String.class).optional().orElse("");
				if (jdbc.sql(SettingsController.UPSERT).params(GA4, ga4).query(String.class).optional().isPresent() && !before.equals(ga4)) {
					analytics[0] = before;
					analytics[1] = ga4;
				}
			}
			return keys;
		});
		// 기록기는 커밋 뒤 트랜잭션 밖이다 — 기록 실패가 저장을 되돌리지 않게. 요약은 키 이름뿐이다(원문 A-211)
		if (!changed.isEmpty()) {
			operationLog.record(actor, OperationLog.Action.SETTINGS_UPDATE, null, String.join(",", changed), ClientIp.of(request));
		}
		// GA4 는 값까지 남긴다 — 방문 기록의 행선지다(원문 19-screen-io A-211). 키 이름 요약과 섞이지 않게 따로 한 행
		if (analytics[1] != null) {
			operationLog.record(actor, OperationLog.Action.SETTINGS_UPDATE, null,
					GA4 + ": " + shown(analytics[0]) + " → " + shown(analytics[1]), ClientIp.of(request));
		}
		return ResponseEntity.noContent().build();
	}

	private static String shown(String id) {
		return id.isEmpty() ? "(없음)" : id;
	}

	/**
	 * 소유 확인 값. 붙여 넣은 태그면 그 이름의 meta 의 content 만 HTML 파서로 뽑는다(정규식으로 태그를 읽지 않는다). 다른 콘솔의 태그·태그가 아닌 HTML 은 원래
	 * 글자가 남아 값 모양 검사에서 422 다. 빈 값은 끄기다.
	 */
	private static void verification(String raw, String key, String meta, Map<String, String> errors, Map<String, String> values) {
		if (raw == null) {
			return;
		}
		String v = raw.strip();
		if (v.contains("<")) {
			Element e = Jsoup.parse(v).selectFirst("meta[name=\"" + meta + "\"][content]");
			v = e == null ? v : e.attr("content").strip();
		}
		String field = key.substring("seo.".length());
		if (!v.isEmpty() && !TOKEN.matcher(v).matches()) {
			errors.put(field, BAD_TOKEN);
			return;
		}
		values.put(key, v);
	}

	/** 줄 끝(CRLF·CR·LF — RFC 9309)을 \n 으로 맞추고 줄마다 앞뒤 공백을 걷어 빈 줄을 버린다. 받지 않는 줄이 있으면 몇째 줄인지 알린다(원문 A-211). */
	private void robots(String raw, Map<String, String> errors, Map<String, String> values) {
		if (raw.codePointCount(0, raw.length()) > ROBOTS_MAX) {
			errors.put("robots_extra", ROBOTS_MAX + "자 이하");
			return;
		}
		String[] lines = raw.split("\r\n|\r|\n", -1);
		List<String> out = new ArrayList<>();
		for (int i = 0; i < lines.length; i++) {
			String line = lines[i].strip();
			if (line.isEmpty()) {
				continue;
			}
			if (!rule(line)) {
				errors.put("robots_extra", BAD_ROBOTS.formatted(i + 1));
				return;
			}
			out.add(line);
		}
		values.put(ROBOTS, String.join("\n", out));
	}

	private boolean rule(String line) {
		if (CONTROL.matcher(line).find()) {
			return false;
		}
		if (line.startsWith("#")) {
			return true;
		}
		Matcher m = DIRECTIVE.matcher(line);
		if (!m.matches()) {
			return false;
		}
		return switch (m.group(1).toLowerCase(Locale.ROOT)) {
			case "user-agent" -> AGENT.matcher(m.group(2)).matches();
			// 다른 주소의 사이트맵을 이 사이트 이름으로 알리지 않는다 — site-url 의 origin 아래만(PD-12·17)
			case "sitemap" -> m.group(2).startsWith(links.base() + "/");
			default -> true;
		};
	}
}
