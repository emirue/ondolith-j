package dev.ondolithj.admin;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.Reauth;
import dev.ondolithj.shared.AuthSettings;
import dev.ondolithj.shared.Business;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.HiddenMenus;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.SiteMode;
import dev.ondolithj.shared.SiteName;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * A-201 사이트 설정 저장(1-B1 스펙 5절, 1-E 스펙 7.6·7.8). 기록기를 부르므로 @Transactional 을 달지 않는다 — 쓰기만
 * TransactionTemplate 으로 감싸고 기록은 커밋 뒤에 한다(기록 실패가 저장을 되돌리지 않게).
 * ponytail: A-201 의 칸은 모두 공개라 조회 API 를 따로 두지 않는다(폼은 GET /api/site 를 읽는다). 사업자 정보도 공개라
 * /api/site 가 낸다(3-A1 스펙 A1-9). 비공개 칸(Turnstile 등)이 생기면 그때 GET /api/admin/settings(settings.update, D19)를 더한다.
 */
@RestController
class SettingsController {

	private static final String PROBLEM = "application/problem+json";

	static final String UNVERIFIED_SELF = "이 계정의 이메일 확인이 끝나지 않아 이메일 인증을 켤 수 없습니다. 비밀번호 찾기로 먼저 확인하세요.";

	static final String BAD_METHOD = "고를 수 있는 값이 아닙니다";

	static final String BAD_MENU = "고를 수 없는 메뉴가 있습니다";

	private static final Pattern UUID_FORMAT = Pattern
		.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

	/** 카카오맵 JavaScript 키(6-H, FR-716). 원문 19-screen-io A-201 의 지도 키 꼴. 프런트 KakaoMap 이 주소에 싣기 전에 같은 꼴을 다시 본다. */
	private static final Pattern MAP_KEY = Pattern.compile("[A-Za-z0-9_-]{0,100}");

	static final String BAD_HOME = "발행된 페이지의 주소를 고르세요";

	static final String BAD_MAP_KEY = "영문·숫자·_·- 로 된 100자 이하의 JavaScript 키를 넣으세요";

	// 값이 실제로 바뀌었을 때만 행을 돌려준다 — 문장 하나라 동시 저장에도 기록 수가 맞다. 유형 전환(SiteTypeController)도 쓴다
	static final String UPSERT = """
			INSERT INTO settings (key, value) VALUES (?, ?)
			ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_at = now()
			WHERE settings.value IS DISTINCT FROM EXCLUDED.value
			RETURNING key
			""";

	// 끔 → 켬: 403 은 로그인 순간에만 걸리므로 이미 열린 미확인 계정의 세션을 끊는다(1-E 스펙 7.6)
	private static final String CUT_UNVERIFIED = "UPDATE users SET sessions_valid_from = "
			+ "GREATEST(now(), sessions_valid_from + interval '1 microsecond') WHERE email_verified_at IS NULL";

	/**
	 * 고정 레코드 — 다른 칸(type·mail.* 등)은 읽지 않는다(D86 2.5). 새 칸 셋은 빠지거나 null 이면 그대로다(N-21).
	 * business 도 빠지거나 칸이 null 이면 그 키를 건드리지 않는다(3-A1 스펙 3절). description(기본 설명, 4-D PD-18)도 같다.
	 * hiddenMenus(메뉴 숨김, 6-A)도 같다 — 보내면 이 모드에서 고를 수 있는 키만 받는다(HiddenMenus).
	 * logo·favicon(6-I)도 같다 — 보내면 사진(media) id 이거나 빈 글자(빼기)다.
	 * kakaoMapKey(6-H)도 같다 — 빈 글자는 끄기. 페이지에 실리는 공개 값이라 봉인하지 않는다(방어는 카카오 콘솔의 도메인 등록).
	 */
	record SettingsRequest(String name, Boolean emailVerificationRequired, String signupMethod, Boolean signupClosed,
			Business business, String description, List<String> hiddenMenus, String logo, String favicon, String kakaoMapKey, String homePage) {
	}

	private final JdbcClient jdbc;

	private final OperationLog operationLog;

	private final Reauth reauth;

	private final TransactionTemplate tx;

	private final SiteMode siteMode;

	SettingsController(JdbcClient jdbc, OperationLog operationLog, Reauth reauth, TransactionTemplate tx, SiteMode siteMode) {
		this.jdbc = jdbc;
		this.operationLog = operationLog;
		this.reauth = reauth;
		this.tx = tx;
		this.siteMode = siteMode;
	}

	/**
	 * 차례는 16절 N-8: 칸 검사 → 저장된 값(3.1 한 함수) → 켬 → 끔이면 재인증 → 끔 → 켬이면 요청자 미확인 409 → 한 트랜잭션에서 키마다
	 * UPSERT(+ 끔 → 켬이면 세션 끊기) → 커밋 뒤 바뀐 키를 기록. 「바뀜」은 요청이 아니라 저장된 값과 견준다.
	 * ponytail: 인증 끄기만 조건부 재인증 — ReauthTargetsTest 밖, 전용 시험 둘(SettingsApiTest)이 지킨다
	 */
	@AdminPermission(Permission.SETTINGS_UPDATE)
	@PostMapping("/api/admin/settings")
	@ApiResponse(responseCode = "204", description = "저장됨(값이 같아도)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·참거짓 칸이 참거짓이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·CSRF 토큰 없음·이메일 인증을 끄는데 재인증 필요(type urn:ondolithj:problem:reauth-required)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "이메일 인증을 켜는데 요청자 본인의 이메일 확인이 끝나지 않음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.name·errors.signup_method·errors[\"business.<키>\"](200자 초과·제어 문자)·errors.description(300자 초과·제어 문자)·errors.hidden_menus(이 모드에서 고를 수 없는 메뉴 — 고정 화면·모르는 키·cms 의 커머스 키·null)·errors.logo·errors.favicon(올린 사진 id 가 아님)·errors.kakao_map_key(공백 제거 뒤 영문·숫자·_·- 100자 이하가 아님)·errors.home_page(발행된 페이지의 슬러그가 아님)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> save(@RequestBody SettingsRequest req, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		Map<String, String> errors = new HashMap<>();
		SiteName.error(req.name(), 100).ifPresent(m -> errors.put("name", m));
		if (req.signupMethod() != null && !List.of("link", "password").contains(req.signupMethod())) {
			errors.put("signup_method", BAD_METHOD);
		}
		if (req.description() != null) {
			SiteName.optionalError(req.description(), 300).ifPresent(m -> errors.put("description", m));
		}
		Map<String, String> business = req.business() == null ? Map.of() : req.business().byKey();
		business.forEach((k, v) -> {
			if (v != null) {
				SiteName.optionalError(v, 200).ifPresent(m -> errors.put("business." + k, m));
			}
		});
		List<String> choices = HiddenMenus.choices(siteMode);
		if (req.hiddenMenus() != null && !req.hiddenMenus().stream().allMatch(k -> k != null && choices.contains(k))) {
			errors.put("hidden_menus", BAD_MENU);
		}
		String logo = photo(req.logo(), "logo", errors);
		String favicon = photo(req.favicon(), "favicon", errors);
		String mapKey = req.kakaoMapKey() == null ? null : req.kakaoMapKey().strip();
		if (mapKey != null && !MAP_KEY.matcher(mapKey).matches()) {
			errors.put("kakao_map_key", BAD_MAP_KEY);
		}
		// 홈 페이지(홈 스펙 3절): 빈 글자는 지움, 아니면 발행된 페이지의 슬러그. 보내지 않으면(null) 그대로
		String homePage = req.homePage() == null ? null : req.homePage().strip();
		if (homePage != null && !homePage.isEmpty() && !jdbc.sql("SELECT EXISTS (SELECT 1 FROM pages WHERE slug = ? AND status = 'published')")
			.param(homePage).query(Boolean.class).single()) {
			errors.put("home_page", BAD_HOME);
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		AuthSettings saved = AuthSettings.read(jdbc);
		if (saved.verificationRequired() && Boolean.FALSE.equals(req.emailVerificationRequired())) {
			reauth.require(request);
		}
		boolean turningOn = !saved.verificationRequired() && Boolean.TRUE.equals(req.emailVerificationRequired());
		if (turningOn && jdbc.sql("SELECT email_verified_at IS NULL FROM users WHERE id = ?").param(actor.id())
			.query(Boolean.class).single()) {
			throw new Refused(HttpStatus.CONFLICT, UNVERIFIED_SELF);
		}
		// 요약 차례: site.name 다음 3.1 표 차례(AuthSettings.KEYS)
		Map<String, String> values = new LinkedHashMap<>();
		values.put("site.name", SiteName.strip(req.name()));
		if (req.description() != null) {
			values.put("site.description", SiteName.optional(req.description()));
		}
		if (req.emailVerificationRequired() != null) {
			values.put("auth.email_verification_required", req.emailVerificationRequired().toString());
		}
		if (req.signupMethod() != null) {
			values.put("auth.signup_method", req.signupMethod());
		}
		if (req.signupClosed() != null) {
			values.put("auth.signup_closed", req.signupClosed().toString());
		}
		// 그다음 사업자 키(Business.KEYS 차례). 보내지 않은 칸(null)은 건너뛴다 — optional(null) 은 "" 라 넣으면 지워진다.
		// 요약은 키 이름뿐이다 — 대표자명·전화는 개인정보다(값을 어떤 로그에도 남기지 않는다)
		business.forEach((k, v) -> {
			if (v != null) {
				values.put("business." + k, SiteName.optional(v));
			}
		});
		if (logo != null) {
			values.put("site.logo", logo);
		}
		if (favicon != null) {
			values.put("site.favicon", favicon);
		}
		if (mapKey != null) {
			values.put("map.kakao_key", mapKey);
		}
		if (homePage != null) {
			values.put("site.home_page", homePage);
		}
		// 메뉴 숨김의 이전 값은 같은 트랜잭션에서 읽는다 — 기록에 이전 → 새 값을 남기고 cms 저장이 커머스 키를 남긴다
		String[] menus = new String[2];
		List<String> changed = tx.execute(s -> {
			List<String> keys = new ArrayList<>();
			values.forEach((k, v) -> jdbc.sql(UPSERT).params(k, v).query(String.class).optional().ifPresent(keys::add));
			if (req.hiddenMenus() != null) {
				String before = jdbc.sql("SELECT value FROM settings WHERE key = ? FOR UPDATE").param(HiddenMenus.KEY)
					.query(String.class).optional().orElse("");
				String after = HiddenMenus.merge(before, req.hiddenMenus(), siteMode);
				if (jdbc.sql(UPSERT).params(HiddenMenus.KEY, after).query(String.class).optional().isPresent()
						&& !before.equals(after)) {
					menus[0] = before;
					menus[1] = after;
				}
			}
			if (turningOn) {
				jdbc.sql(CUT_UNVERIFIED).update();
			}
			return keys;
		});
		// 기록기는 커밋 뒤 트랜잭션 밖이다 — 기록 실패가 저장을 되돌리지 않게
		if (!changed.isEmpty()) {
			operationLog.record(actor, OperationLog.Action.SETTINGS_UPDATE, null, String.join(",", changed),
					ClientIp.of(request));
		}
		// 메뉴 키는 개인정보가 아니라 값을 남긴다(FR-720 「이전·새 값」). 키 목록 요약과 섞이지 않게 따로 한 행
		if (menus[1] != null) {
			operationLog.record(actor, OperationLog.Action.SETTINGS_UPDATE, null,
					HiddenMenus.KEY + ": " + shown(menus[0]) + " → " + shown(menus[1]), ClientIp.of(request));
		}
		return ResponseEntity.noContent().build();
	}

	/**
	 * 로고·파비콘(6-I, U13 (가)). 6-B 대표 이미지(SeoController)와 같은 규칙: media 행이 있는 사진 id 만 받는다. A-310 이 jpg·png 로만 다시 인코딩하고
	 * media.mime_type 이 둘뿐이라 이것이 형식 검사다 — SVG·ICO 는 들어올 길이 없다. 빈 값은 빼기(기본 마크). 보내지 않았거나 틀리면 null.
	 */
	private String photo(String raw, String field, Map<String, String> errors) {
		if (raw == null) {
			return null;
		}
		String id = raw.strip();
		if (id.isEmpty()) {
			return "";
		}
		if (UUID_FORMAT.matcher(id).matches()
				&& jdbc.sql("SELECT EXISTS (SELECT 1 FROM media WHERE id = ?)").param(UUID.fromString(id)).query(Boolean.class).single()) {
			return UUID.fromString(id).toString();
		}
		errors.put(field, SeoController.BAD_IMAGE);
		return null;
	}

	private static String shown(String menus) {
		return menus.isEmpty() ? "(없음)" : menus;
	}
}
