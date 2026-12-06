package dev.ondolithj.mail;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.auth.Reauth;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.Seal;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Email;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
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
 * A-205 메일 설정 조회·저장·시험 발송(1-E 스펙 5.3). 기록기를 부르므로 @Transactional 을 달지 않는다 — 쓰기는 TransactionTemplate 안, 기록은 커밋 뒤.
 * 저장은 재인증 대상이고 superuser 만 한다(R7). 칸 검사는 본문에서 한다 — @Valid 면 재인증·superuser 앞에 422 가 난다(N-8).
 * 저장은 호스트 이름을 해석하지 않는다 — 169.254 판정은 보낼 때 접속 직전에 한다(5.1).
 * 시험 발송은 요청 안에서 동기로 한 통, 받는 주소는 요청자 본인뿐이고 저장된 설정으로 보낸다. 작업 로그를 남기지 않는다.
 */
@RestController
class MailController {

	private static final Logger log = LoggerFactory.getLogger(MailController.class);

	private static final String PROBLEM = "application/problem+json";

	static final String SUPERUSER_ONLY = "저장과 시험 발송은 「관리자」 역할만 할 수 있습니다.";

	private static final String NO_MAIL = "메일 설정이 없습니다. 설정을 저장한 뒤 시험하세요.";

	private static final String PASSWORD_AGAIN = "호스트·포트·보안 연결·SMTP 사용자를 바꾸면 비밀번호를 다시 입력하세요";

	private static final String PASSWORD = "mail.password";

	private static final String INVALID_CHARS = "쓸 수 없는 문자가 있습니다";

	private static final Set<String> TLS = Set.of("starttls", "tls", "none");

	private static final Pattern HOST = Pattern.compile("[A-Za-z0-9.\\-:\\[\\]]*");

	private static final Pattern CONTROL = Pattern.compile("\\p{Cc}");

	/** 시험 발송 내용: 줄바꿈(LF·CR)과 탭 밖의 제어 문자. */
	private static final Pattern BODY_CONTROL = Pattern.compile("[\\p{Cc}&&[^\\n\\r\\t]]");

	// SettingsController 의 UPSERT 에 키를 매개변수로 — 값이 실제로 바뀐 행만 돌려준다
	private static final String UPSERT = """
			INSERT INTO settings (key, value) VALUES (?, ?)
			ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_at = now()
			WHERE settings.value IS DISTINCT FROM EXCLUDED.value
			RETURNING key
			""";

	/** 저장한 비밀번호는 싣지 않는다 — 행이 있는지만 password_set 으로 준다. */
	record MailView(String host, @Schema(nullable = true) Integer port, String tls, String username, boolean passwordSet,
			String from, String fromName, String state, String baseUrl, boolean canManage) {
	}

	/** 고정 레코드(D86 2.5). 발신 주소는 검사 전에 앞뒤 공백을 뺀다. */
	record MailInput(String host, @Schema(nullable = true) Integer port, String tls, String username, String password,
			@Email(message = "이메일 형식이 아닙니다") String from, String fromName) {

		MailInput {
			from = from == null ? null : from.strip();
		}

		/** 비밀번호가 로그(DEBUG 의 요청 본문 등)에 새지 않게 가린다. */
		@Override
		public String toString() {
			return "MailInput[host=" + host + ", port=" + port + ", tls=" + tls + ", username=" + username + ", from=" + from
					+ ", fromName=" + fromName + "]";
		}
	}

	/** 시험 발송 요청. 받는 주소·호스트 칸은 없다 — 본문에 있어도 읽지 않는다(D86 2.5). */
	record MailTestInput(String subject, String body) {
	}

	/** 실패도 200 이다. 분류 낱말과 세 자리 코드뿐 — 서버 문장은 싣지 않는다(5.3). */
	record MailTestResult(boolean sent, @Schema(nullable = true) String category, @Schema(nullable = true) String code) {
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final OperationLog operationLog;

	private final Reauth reauth;

	private final Seal seal;

	private final MailSettings settings;

	private final MailLinks links;

	private final Validator validator;

	private final SmtpTransport transport;

	private final RateLimiter hourly;

	private final RateLimitProperties limits;

	MailController(JdbcClient jdbc, TransactionTemplate tx, OperationLog operationLog, Reauth reauth, Seal seal,
			MailSettings settings, MailLinks links, Validator validator, SmtpTransport transport,
			@Qualifier("hourlyLimiter") RateLimiter hourly, RateLimitProperties limits) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.operationLog = operationLog;
		this.reauth = reauth;
		this.seal = seal;
		this.settings = settings;
		this.links = links;
		this.validator = validator;
		this.transport = transport;
		this.hourly = hourly;
		this.limits = limits;
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@GetMapping("/api/admin/mail")
	@ApiResponse(responseCode = "200", description = "저장된 값과 상태(configured·missing·unreadable). 행이 없어도 200. 비밀번호는 password_set 뿐. base_url 은 설정 파일 site.url. can_manage 는 저장·시험 발송을 할 수 있는가(superuser)")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	MailView view(@AuthenticationPrincipal Actor actor) {
		Map<String, String> v = settings.read();
		// can_manage 는 저장이 거절에 쓰는 것과 같은 식이다(M-12)
		return new MailView(v.getOrDefault("mail.host", ""), MailSettings.port(v).orElse(null), MailSettings.tls(v),
				v.getOrDefault("mail.username", ""), v.containsKey(PASSWORD), v.getOrDefault("mail.from", ""),
				v.getOrDefault("mail.from_name", ""), MailSettings.state(v, seal).key(), links.base().toString(),
				actor.superuser());
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@PostMapping("/api/admin/mail")
	@ApiResponse(responseCode = "204", description = "저장됨(값이 같아도). 값이 바뀔 때만 작업 로그를 남긴다", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·재인증 필요·superuser 아님·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.host·errors.port·errors.tls·errors.username·errors.password·errors.from·errors.from_name", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> save(@RequestBody MailInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		reauth.require(request);
		if (!actor.superuser()) {
			operationLog.record(actor, Action.SETTINGS_DENIED, null, Action.SETTINGS_UPDATE.key() + " superuser_only",
					ClientIp.of(request));
			throw new Refused(HttpStatus.FORBIDDEN, SUPERUSER_ONLY);
		}
		// 저장할 때와 같은 기본값으로 맞춘다: 빠진 칸은 빈 값, tls 는 starttls
		String host = orEmpty(in.host());
		String port = in.port() == null ? "" : in.port().toString();
		String tls = in.tls() == null ? "starttls" : in.tls();
		String username = orEmpty(in.username());
		String password = orEmpty(in.password());
		String from = orEmpty(in.from());
		String fromName = orEmpty(in.fromName());
		Map<String, String> errors = new HashMap<>();
		if (host.length() > 253) {
			errors.put("host", "253자 이하");
		}
		else if (!HOST.matcher(host).matches()) {
			errors.put("host", INVALID_CHARS);
		}
		// 기본 포트를 채우지 않는다(N-16)
		if (in.port() == null) {
			if (!host.isEmpty()) {
				errors.put("port", "필수입니다");
			}
		}
		else if (host.isEmpty()) {
			errors.put("port", "호스트가 없으면 비워 두세요");
		}
		else if (in.port() < 1 || in.port() > 65535) {
			errors.put("port", "1~65535");
		}
		if (!TLS.contains(tls)) {
			errors.put("tls", "고를 수 있는 값이 아닙니다");
		}
		if (username.length() > 254) {
			errors.put("username", "254자 이하");
		}
		else if (CONTROL.matcher(username).find()) {
			errors.put("username", INVALID_CHARS);
		}
		if (password.length() > 1000) {
			errors.put("password", "1000자 이하");
		}
		// @Email 은 로컬 부분의 U+0080 이상을 통과시킨다 — 봉투에 실을 수 없는 주소는 형식 오류다
		if (!from.isEmpty()
				&& (!SmtpTransport.envelopeSafe(from) || !validator.validateProperty(in, "from").isEmpty())) {
			errors.put("from", "이메일 형식이 아닙니다");
		}
		else if (from.length() > 254) {
			errors.put("from", "254자 이하");
		}
		if (fromName.length() > 100) {
			errors.put("from_name", "100자 이하");
		}
		else if (CONTROL.matcher(fromName).find()) {
			errors.put("from_name", INVALID_CHARS);
		}
		// I-3: 비밀번호는 (호스트, 포트, 보안 연결, 사용자)에 묶인다 — 목적지를 바꾸면 다시 받는다. 사용자를 비우면 행을 지우므로 걸지 않는다.
		// 두 superuser 의 동시 저장 경쟁은 받아들인다(스펙 5.3)
		Map<String, String> stored = settings.read();
		boolean moved = !host.equals(stored.getOrDefault("mail.host", ""))
				|| !port.equals(stored.getOrDefault("mail.port", "")) || !tls.equals(MailSettings.tls(stored))
				|| !username.equals(stored.getOrDefault("mail.username", ""));
		if (moved && password.isEmpty() && stored.containsKey(PASSWORD) && !username.isEmpty()) {
			errors.putIfAbsent("password", PASSWORD_AGAIN);
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		Map<String, String> values = Map.of("mail.host", host, "mail.port", port, "mail.tls", tls, "mail.username",
				username, "mail.from", from, "mail.from_name", fromName);
		Set<String> changed = tx.execute(status -> {
			Set<String> keys = new HashSet<>();
			values.forEach((k, v) -> upsert(k, v).ifPresent(keys::add));
			if (username.isEmpty()) {
				// N-7: 사용자가 없으면 비밀번호는 쓰이지 않는다 — 열 수 없는 비밀번호의 출구다. 함께 넣은 비밀번호는 버린다(해석 8)
				jdbc.sql("DELETE FROM settings WHERE key = 'mail.password' RETURNING key").query(String.class).optional()
					.ifPresent(keys::add);
			}
			else if (!password.isEmpty()) {
				// 봉인 값은 매번 달라 늘 바뀐 것으로 센다
				upsert(PASSWORD, seal.seal(PASSWORD, password)).ifPresent(keys::add);
			}
			return keys;
		});
		if (!changed.isEmpty()) {
			// 요약은 키 이름뿐이다 — 값·길이가 없다(3.6)
			operationLog.record(actor, Action.SETTINGS_UPDATE, null,
					MailSettings.KEYS.stream().filter(changed::contains).collect(Collectors.joining(",")),
					ClientIp.of(request));
		}
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@PostMapping("/api/admin/mail/test")
	@ApiResponse(responseCode = "200", description = "보냈거나 못 보냄(실패도 200). 받는 주소는 요청자 본인. 실패면 category(refused·timeout·tls·auth·rejected·blocked·other)와 code(rejected 일 때 세 자리)", content = @Content(schema = @Schema(implementation = MailTestResult.class)))
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·superuser 아님·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "메일 설정 없음(configured 아님)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.subject·errors.body", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "시험 발송이 너무 많음(사용자마다 시간당)·관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> test(@RequestBody MailTestInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		// 차례(N-8): superuser → 칸 → 버킷 → 메일 없음 → 발송. 칸 오류는 셈을 태우지 않고, 409 는 셈에 든다
		if (!actor.superuser()) {
			operationLog.record(actor, Action.SETTINGS_DENIED, null, "mail.test superuser_only", ClientIp.of(request));
			throw new Refused(HttpStatus.FORBIDDEN, SUPERUSER_ONLY);
		}
		String subject = orEmpty(in.subject());
		String body = orEmpty(in.body());
		Map<String, String> errors = new HashMap<>();
		// 제목은 헤더로 간다 — CR·LF 도 거부한다(N-6)
		if (subject.length() > 200) {
			errors.put("subject", "200자 이하");
		}
		else if (CONTROL.matcher(subject).find()) {
			errors.put("subject", INVALID_CHARS);
		}
		if (body.length() > 5000) {
			errors.put("body", "5000자 이하");
		}
		else if (BODY_CONTROL.matcher(body).find()) {
			errors.put("body", INVALID_CHARS);
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		RateLimiter.Decision d = hourly.hit("mail-test:" + actor.id(), limits.mailTestPerHour());
		if (!d.allowed()) {
			return tooMany(d);
		}
		Map<String, String> values = settings.read();
		SmtpTransport.Config config = MailSettings.config(values, seal)
			.orElseThrow(() -> new Refused(HttpStatus.CONFLICT, NO_MAIL));
		SmtpTransport.Result r = transport.send(config, actor.email(),
				MailTexts.subject(values.get("site.name"), subject.isEmpty() ? MailTexts.TEST_TITLE : subject),
				body.isEmpty() ? MailTexts.TEST_BODY : body);
		// 주소·서버 문장 없이 분류만(12절)
		log.info("시험 발송: 사용자 {} 결과 {}", actor.id(), r.sent() ? "성공" : r.category());
		return ResponseEntity.ok(new MailTestResult(r.sent(), r.category(), r.code()));
	}

	/**
	 * LoginController.tooMany 와 같은 꼴(해석 9) — 그쪽은 auth 패키지 전용이다.
	 * ponytail: 셋째 패키지(1-E2 의 account)가 같은 꼴을 쓰면 shared 로 모은다.
	 */
	private static ResponseEntity<ProblemDetail> tooMany(RateLimiter.Decision d) {
		return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
			.header("Retry-After", Long.toString(d.retryAfterSeconds()))
			.body(ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, "잠시 뒤 다시 시도하세요"));
	}

	private Optional<String> upsert(String key, String value) {
		return jdbc.sql(UPSERT).params(key, value).query(String.class).optional();
	}

	private static String orEmpty(String v) {
		return v == null ? "" : v;
	}
}
