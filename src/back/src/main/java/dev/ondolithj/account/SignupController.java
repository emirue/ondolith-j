package dev.ondolithj.account;

import com.fasterxml.jackson.annotation.JsonProperty;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.mail.MailLinks;
import dev.ondolithj.mail.MailQueue;
import dev.ondolithj.mail.MailSettings;
import dev.ondolithj.mail.MailTexts;
import dev.ondolithj.shared.ApiErrors;
import dev.ondolithj.shared.AuthSettings;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.CustomFields;
import dev.ondolithj.shared.EmailCheck;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.Honeypot;
import dev.ondolithj.shared.Password;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.Seal;
import dev.ondolithj.shared.SiteName;
import dev.ondolithj.shared.Turnstile;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * P-103 회원가입 세 갈래(1-E 스펙 7.4). 응답은 갈래마다 새 주소·중복(활성·비활성)이 같고(상태·본문·쿠키 이름) 세션을 만들지 않는다.
 * 같은 갈래 안에서 새 주소·중복의 일 양이 같다(T2) — 토큰 발급과 계정 조회는 발송 스레드가 한다. 작업 로그에 남기지 않는다(3.6).
 */
@RestController
class SignupController {

	private static final Logger log = LoggerFactory.getLogger(SignupController.class);

	private static final String PROBLEM = "application/problem+json";

	static final String CLOSED = "지금은 회원가입을 받지 않습니다.";

	// 기존 주소면 아무것도 쓰지 않는다 — 회원 항목 값도 저장하지 않는다(Phase 2 스펙 8.4)
	private static final String INSERT = "INSERT INTO users (email, display_name, password_hash, custom_fields) "
			+ "VALUES (?, ?, ?, CAST(? AS jsonb)) ON CONFLICT (email) DO NOTHING RETURNING id";

	// 가입 시도 알림은 활성·비활성 모두 저장된 주소로 보낸다(6.3)
	private static final String FIND = "SELECT id, email FROM users WHERE email = ?";

	/**
	 * 고정 레코드 — 역할·is_active·인증 시각·id 는 받지 않는다(T19). customFields 는 회원 항목 값이다(Phase 2 스펙 8.3). websiteUrl 은 숨은
	 * 칸이다(6-C). turnstile 은 위젯 토큰이다(6-G). {@code toString} 은 비밀번호를 가린다.
	 */
	record SignupInput(String email, String displayName, String password,
			@Schema(implementation = Map.class) JsonNode customFields,
			@JsonProperty(Honeypot.FIELD) @Schema(description = "숨은 칸 — 사람은 비워 둔다. 채우면 저장하지 않고 정상과 같은 204") String websiteUrl,
			@JsonProperty(Turnstile.FIELD) @Schema(description = "Turnstile 위젯 토큰(켜져 있을 때만 본다)") String turnstile) {

		@Override
		public String toString() {
			return "SignupInput[]";
		}
	}

	private record Account(UUID id, String email) {
	}

	private final JdbcClient jdbc;

	private final Seal seal;

	private final MailQueue queue;

	private final MailLinks links;

	private final PasswordReset reset;

	private final EmailVerification verification;

	private final EmailCheck emails;

	private final RateLimiter hourly;

	private final RateLimitProperties limits;

	private final PasswordEncoder encoder;

	private final Turnstile turnstile;

	SignupController(JdbcClient jdbc, Seal seal, MailQueue queue, MailLinks links, PasswordReset reset,
			EmailVerification verification, EmailCheck emails, @Qualifier("hourlyLimiter") RateLimiter hourly,
			RateLimitProperties limits, PasswordEncoder encoder, Turnstile turnstile) {
		this.jdbc = jdbc;
		this.seal = seal;
		this.queue = queue;
		this.links = links;
		this.reset = reset;
		this.verification = verification;
		this.emails = emails;
		this.hourly = hourly;
		this.limits = limits;
		this.encoder = encoder;
		this.turnstile = turnstile;
	}

	/** 차례는 16절 N-8: 설정 한 번 → 가입 가능(403) → 버킷(429) → 칸 검사(422, 회원 항목 포함) → 갈래별 일 → 204. */
	@PublicApi
	@PostMapping("/api/account/signup")
	@ApiResponse(responseCode = "204", description = "받았음(갈래마다 새 주소·중복이 같다)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "가입 불가(닫힘·메일 없음)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.email·errors.display_name·errors.password(비밀번호·끔 갈래)·errors.custom_fields(객체가 아님·16,384바이트 초과)·errors['custom_fields.<키>'](회원 항목 필수·형 — 정의에 없는 키는 조용히 버린다)·Turnstile 토큰 없음·거부(detail 만, errors 없음 — 칸 검사 뒤)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "502", description = "Turnstile 을 확인할 수 없음(Cloudflare 불통·비밀 키 오류) — 저장하지 않는다", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "요청이 너무 많음(IP 시간당). Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> signup(@RequestBody SignupInput in, HttpServletRequest request) {
		// 한 값으로 가입 가능·갈래를 정한다(N-25) — 두 번 읽으면 그 사이 바뀐 설정으로 갈래가 엇갈린다
		Map<String, String> values = settings();
		boolean mail = MailSettings.state(values, seal) == MailSettings.State.CONFIGURED;
		AuthSettings auth = AuthSettings.of(values);
		if (!auth.signupOpen(mail)) {
			throw new Refused(HttpStatus.FORBIDDEN, CLOSED);
		}
		// 계정 조회·BCrypt·INSERT 앞이다(3.5)
		RateLimiter.Decision d = hourly.hit("signup-ip:" + ClientIp.key(request), limits.signupIpPerHour());
		if (!d.allowed()) {
			return ApiErrors.tooMany(d.retryAfterSeconds());
		}
		AuthSettings.Branch branch = auth.branch();
		Map<String, String> errors = new HashMap<>();
		emails.error(in.email()).ifPresent(e -> errors.put("email", e));
		SiteName.error(in.displayName(), SiteName.DISPLAY_NAME_MAX).ifPresent(e -> errors.put("display_name", e));
		// 링크 갈래는 password 를 읽지도 검사하지도 않는다(C-1)
		if (branch != AuthSettings.Branch.LINK) {
			Password.error(in.password()).ifPresent(e -> errors.put("password", e));
		}
		// 회원 항목도 같은 422 맵에 모은다 — 세 갈래 모두 BCrypt·INSERT 보다 앞이라 새 주소·중복이 같다(2-G 해석 4)
		String customFields = null;
		try {
			customFields = CustomFields.merge(ProfileFieldsController.defs(jdbc), in.customFields(),
					JsonNodeFactory.instance.objectNode(), true).toString();
		}
		catch (FieldErrors e) {
			errors.putAll(e.errors());
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		// 숨은 칸(6-C): 버킷 뒤라 한도를 쓰고, BCrypt·INSERT·메일 앞이다(원문 「해시 전에」). 응답은 정상과 같다 — 걸린 것을 알리지 않는다
		if (Honeypot.filled(in.websiteUrl())) {
			log.info("가입 요청 — 숨은 칸이 채워져 저장하지 않음");
			return ResponseEntity.noContent().build();
		}
		// Turnstile(6-G): 숨은 칸 뒤라 봇의 제출에 바깥 호출을 쓰지 않고, BCrypt 앞이다(원문 「해시 전에」). 숨은 칸과 달리 422·502 를 알린다 — 사람이 다시 푼다
		turnstile.check(in.turnstile(), values);
		String email = EmailCheck.normalize(in.email());
		// 비밀번호·끔 갈래는 새 주소·중복 모두 BCrypt 한 번(T2). 트랜잭션 밖에서 먼저 한다
		String hash = branch == AuthSettings.Branch.LINK ? "" : encoder.encode(in.password());
		Optional<UUID> created;
		// 총량 CHECK 는 INSERT 에서 난다 — PG 는 CHECK 를 ON CONFLICT 판정보다 먼저 보아 중복 주소도 같은 422 다(Task 2 시험으로 확인)
		try {
			created = jdbc.sql(INSERT).params(email, SiteName.strip(in.displayName()), hash, customFields).query(UUID.class)
				.optional();
		}
		catch (DataIntegrityViolationException e) {
			throw ProfileFieldsController.refusal(e);
		}
		if (created.isPresent()) {
			UUID id = created.get();
			switch (branch) {
				// 익명 일감은 target 이 없다(1-E3 계획 R-3)
				case LINK -> queue.enqueue(MailQueue.Kind.SIGNUP_LINK, null, site -> reset.issueForSignup(id)
					.map(i -> reset.letter(MailQueue.Kind.SIGNUP_LINK, i.userId(), i.email(), i.token(), site)));
				case PASSWORD -> verification.send(id);
				case OFF -> {
				}
			}
		}
		else if (branch != AuthSettings.Branch.OFF || mail) {
			queue.enqueue(MailQueue.Kind.SIGNUP_EXISTS, null, site -> exists(email, site));
		}
		log.info("가입 요청");
		return ResponseEntity.noContent().build();
	}

	private Map<String, String> settings() {
		List<String> keys = new ArrayList<>(MailSettings.KEYS);
		keys.addAll(AuthSettings.KEYS);
		keys.addAll(Turnstile.KEYS);
		Map<String, String> values = new HashMap<>();
		jdbc.sql("SELECT key, value FROM settings WHERE key IN (:keys)").param("keys", keys).query(rs -> {
			values.put(rs.getString(1), rs.getString(2));
		});
		return values;
	}

	/** 발송 스레드: 그 주소의 계정(활성·비활성)을 찾아 저장된 주소로 8절 2번을 만든다. */
	private Optional<MailQueue.Letter> exists(String email, String site) {
		return jdbc.sql(FIND).param(email).query(Account.class).optional().map(a -> {
			MailTexts.Text t = MailTexts.signupExists(site, links.link("/login", null), links.link("/password/reset", null));
			return new MailQueue.Letter(a.id(), a.email(), t.subject(), t.body());
		});
	}
}
