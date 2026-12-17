package dev.ondolithj.auth;

import dev.ondolithj.shared.ApiErrors;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.Refused;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 소셜 로그인과 연결(docs/superpowers/specs/2026-12-17-social-login.md, 원문 P-106·107·111). 계정을 만들지 않는다 — 로그인한 사람이 연결한 소셜
 * 계정으로만 들어온다. 같은 이메일이어도 자동으로 연결하지 않는다(이메일을 받지도 않는다).
 * 시작은 state 를 세션에 두고 인가 주소를 준다. 콜백은 GET 이라 CSRF 가 지나간다 — 방어는 state 대조(1회용·프로바이더 일치)다. 콜백은 302 만 하고
 * 결과는 화면 주소의 짧은 코드로만 넘긴다. 목적지는 상수다(받은 next·redirect_uri 를 따르지 않는다).
 */
@RestController
class SocialController {

	private static final Logger log = LoggerFactory.getLogger(SocialController.class);

	private static final String PROBLEM = "application/problem+json";

	/** 대기 중인 시작 하나: 「login 프로바이더 state 만든초」 또는 「connect 프로바이더 state 만든초 사용자id」(세션에는 JDK 타입만 둔다). */
	static final String PENDING = "ondolithj.social";

	static final String NOT_FOUND = "지원하지 않거나 꺼진 프로바이더입니다";

	static final String NO_LINK = "연결이 없습니다";

	static final String LAST = "비밀번호를 먼저 설정한 뒤 해제할 수 있습니다";

	private static final SecureRandom RANDOM = new SecureRandom();

	/** 대기 state 의 수명. 인가 화면에서 머무는 시간이다. */
	static final Duration PENDING_TTL = Duration.ofMinutes(10);

	/** 대기 state 의 나이를 재는 시계. 시험이 바꿔 끼운다. */
	volatile Clock clock = Clock.systemUTC();

	record Providers(List<String> providers) {
	}

	record Authorize(String authorizeUrl) {
	}

	record Connection(String provider, OffsetDateTime connectedAt) {
	}

	/** has_password 가 거짓이면 마지막 연결은 해제할 수 없다(화면이 미리 알린다). provider_uid 는 싣지 않는다. */
	record Connections(boolean hasPassword, List<Connection> connections) {
	}

	/** 소셜 로그인 질의 한 번 — sessions_valid_from 이 세션의 authAt 이 된다. */
	private record Linked(UUID id, OffsetDateTime sessionsValidFrom, boolean verified, boolean passwordless, boolean isActive) {
	}

	private static final String FIND = """
			SELECT u.id, u.sessions_valid_from, u.email_verified_at IS NOT NULL AS verified, u.password_hash = '' AS passwordless, u.is_active
			FROM social_accounts s JOIN users u ON u.id = s.user_id
			WHERE s.provider = ? AND s.provider_uid = ?""";

	// 회수(기준 시각)·비활성을 쓰는 문장에서 다시 본다. FOR SHARE — 회수·탈퇴가 먼저 쥐면 기다렸다가 바뀐 행으로 다시 본다(그 쪽은 연결을 지운다)
	private static final String LINK = """
			INSERT INTO social_accounts (user_id, provider, provider_uid)
			SELECT u.id, ?, ? FROM users u WHERE u.id = ? AND u.is_active AND u.sessions_valid_from <= ? FOR SHARE
			ON CONFLICT DO NOTHING RETURNING user_id""";

	private final SocialClient client;

	private final SignIn signIn;

	private final Reauth reauth;

	private final RateLimiter limiter;

	private final RateLimitProperties limits;

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	SocialController(SocialClient client, SignIn signIn, Reauth reauth, RateLimiter limiter, RateLimitProperties limits,
			JdbcClient jdbc, TransactionTemplate tx) {
		this.client = client;
		this.signIn = signIn;
		this.reauth = reauth;
		this.limiter = limiter;
		this.limits = limits;
		this.jdbc = jdbc;
		this.tx = tx;
	}

	@PublicApi
	@GetMapping("/api/auth/social/providers")
	@ApiResponse(responseCode = "200", description = "로그인 단추를 낼 프로바이더(켜져 있고 키가 있는 것, google·kakao·naver 차례)")
	Providers providers() {
		return new Providers(client.active().stream().map(SocialProvider::key).toList());
	}

	@PublicApi
	@PostMapping("/api/auth/social/{provider}")
	@ApiResponse(responseCode = "200", description = "로그인 시작. state 를 세션에 두고(없으면 만든다) 인가 주소를 준다. 본문은 읽지 않는다", content = @Content(schema = @Schema(implementation = Authorize.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "모르거나 꺼졌거나 키가 없는 프로바이더", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "시도가 너무 많음(IP 당, 콜백과 함께 센다). Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> begin(@PathVariable String provider, HttpServletRequest request) {
		// 세션 행을 만들기 전에 센다 — 익명이 만든다
		RateLimiter.Decision d = limiter.hit("social-ip:" + ClientIp.key(request), limits.socialIp());
		if (!d.allowed()) {
			return ApiErrors.tooMany(d.retryAfterSeconds());
		}
		Started s = start(provider);
		request.getSession(true).setAttribute(PENDING, "login " + s.provider().key() + " " + s.state() + " " + clock.instant().getEpochSecond());
		return ResponseEntity.ok(new Authorize(s.url()));
	}

	@SignedIn
	@PostMapping("/api/me/connections/{provider}")
	@ApiResponse(responseCode = "200", description = "연결 시작. state 와 시작한 사용자를 세션에 두고 인가 주소를 준다")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "재인증 필요(type urn:ondolithj:problem:reauth-required)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "모르거나 꺼졌거나 키가 없는 프로바이더", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	Authorize connect(@PathVariable String provider, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		reauth.require(request);
		Started s = start(provider);
		request.getSession(false).setAttribute(PENDING,
				"connect " + s.provider().key() + " " + s.state() + " " + clock.instant().getEpochSecond() + " " + actor.id());
		return new Authorize(s.url());
	}

	private record Started(SocialProvider provider, String state, String url) {
	}

	private Started start(String key) {
		SocialProvider p = SocialProvider.of(key).orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
		ClientRegistration r = client.registration(p).orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
		byte[] b = new byte[32];
		RANDOM.nextBytes(b);
		String state = Base64.getUrlEncoder().withoutPadding().encodeToString(b);
		return new Started(p, state, SocialClient.authorizeUrl(r, state));
	}

	@PublicApi
	@GetMapping("/api/auth/social/{provider}/callback")
	@ApiResponse(responseCode = "302", description = "늘 302. 로그인 성공은 /, 실패는 /login?social=failed·none(연결된 계정 없음)·unverified·limited, "
			+ "연결은 /me/connections?social=connected·taken·failed", content = @Content)
	ResponseEntity<Void> callback(@PathVariable String provider, @RequestParam(required = false) String code,
			@RequestParam(required = false) String state, @RequestParam(required = false) String error, HttpServletRequest request,
			HttpServletResponse response) {
		if (!limiter.hit("social-ip:" + ClientIp.key(request), limits.socialIp()).allowed()) {
			return to("/login?social=limited");
		}
		// 맞든 틀리든 먼저 버린다 — 한 번만 쓰인다
		HttpSession session = request.getSession(false);
		String pending = session == null ? null : session.getAttribute(PENDING) instanceof String v ? v : null;
		if (session != null) {
			session.removeAttribute(PENDING);
		}
		String[] p = pending == null ? new String[0] : pending.split(" ");
		boolean connecting = p.length == 5 && p[0].equals("connect");
		String fail = connecting ? "/me/connections?social=failed" : "/login?social=failed";
		boolean shaped = p.length == 4 && p[0].equals("login") || connecting;
		if (!shaped || !p[1].equals(provider) || state == null
				|| !MessageDigest.isEqual(p[2].getBytes(StandardCharsets.UTF_8), state.getBytes(StandardCharsets.UTF_8))) {
			log.info("소셜 콜백 state 불일치");
			return to(fail);
		}
		if (!clock.instant().isBefore(Instant.ofEpochSecond(Long.parseLong(p[3])).plus(PENDING_TTL))) {
			log.info("소셜 콜백 state 만료");
			return to(fail);
		}
		SocialProvider sp = SocialProvider.of(provider).orElseThrow();
		Optional<ClientRegistration> r = client.registration(sp);
		if (error != null || code == null || code.isEmpty() || code.length() > 2048 || r.isEmpty()) {
			log.info("소셜 콜백 거부: {}", sp.key());
			return to(fail);
		}
		Optional<String> uid = client.uid(sp, r.get(), code, state);
		if (uid.isEmpty()) {
			return to(fail);
		}
		return connecting ? link(sp, uid.get(), UUID.fromString(p[4])) : login(sp, uid.get(), request, response);
	}

	private ResponseEntity<Void> login(SocialProvider p, String uid, HttpServletRequest request, HttpServletResponse response) {
		Optional<Linked> linked = jdbc.sql(FIND).params(p.key(), uid).query(Linked.class).optional();
		if (linked.isEmpty()) {
			// 계정이 있는지 말하지 않는다 — 소셜 쪽 이메일을 받지 않으므로 알 수도 없다
			log.info("연결 없는 소셜 로그인: {}", p.key());
			return to("/login?social=none");
		}
		Linked u = linked.get();
		// SignIn 앞에서 거른다 — 비밀번호 로그인도 조회에서 비활성을 빼서, 비활성 계정에 확인 메일(미인증 갈래)을 보내지 않는다
		if (!u.isActive()) {
			log.info("비활성 계정의 소셜 로그인: 사용자 {}", u.id());
			return to("/login?social=failed");
		}
		// 재인증 창은 비밀번호 없는 계정에만 연다 — 프로바이더 계정 탈취가 파괴적 작업까지 가지 않게
		return switch (signIn.complete(u.id(), u.sessionsValidFrom().toInstant(), u.verified(), u.passwordless(), request, response)) {
			case DONE -> to("/");
			case UNVERIFIED -> to("/login?social=unverified");
			case FAILED -> to("/login?social=failed");
		};
	}

	private ResponseEntity<Void> link(SocialProvider p, String uid, UUID starter) {
		Authentication auth = SecurityContextHolder.getContext().getAuthentication();
		if (!(auth != null && auth.getPrincipal() instanceof Actor actor) || !actor.id().equals(starter)) {
			log.info("소셜 연결: 시작한 사용자와 세션 사용자가 다름");
			return to(auth != null && auth.getPrincipal() instanceof Actor ? "/me/connections?social=failed" : "/login?social=failed");
		}
		OffsetDateTime at = actor.authAt().atOffset(ZoneOffset.UTC);
		if (jdbc.sql(LINK).params(p.key(), uid, actor.id(), at).query(UUID.class).optional().isPresent()) {
			log.info("소셜 연결: 사용자 {} {}", actor.id(), p.key());
			return to("/me/connections?social=connected");
		}
		boolean taken = jdbc.sql("SELECT EXISTS (SELECT 1 FROM social_accounts WHERE provider = ? AND (provider_uid = ? OR user_id = ?))")
			.params(p.key(), uid, actor.id()).query(Boolean.class).single();
		return to(taken ? "/me/connections?social=taken" : "/me/connections?social=failed");
	}

	private static ResponseEntity<Void> to(String path) {
		return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(path)).build();
	}

	@SignedIn
	@GetMapping("/api/me/connections")
	@ApiResponse(responseCode = "200", description = "본인의 연결(프로바이더·연결 시각). has_password 가 거짓이면 마지막 연결은 해제할 수 없다")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	Connections connections(@AuthenticationPrincipal Actor actor) {
		boolean hasPassword = jdbc.sql("SELECT password_hash <> '' FROM users WHERE id = ?").param(actor.id()).query(Boolean.class)
			.optional().orElse(false);
		List<Connection> list = jdbc.sql("SELECT provider, created_at FROM social_accounts WHERE user_id = ? ORDER BY created_at, provider")
			.param(actor.id()).query((rs, n) -> new Connection(rs.getString(1), rs.getObject(2, OffsetDateTime.class))).list();
		return new Connections(hasPassword, list);
	}

	@SignedIn
	@DeleteMapping("/api/me/connections/{provider}")
	@ApiResponse(responseCode = "204", description = "해제함", content = @Content)
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "재인증 필요(type urn:ondolithj:problem:reauth-required)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "그 프로바이더의 연결이 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "비밀번호 없는 계정의 마지막 연결(마지막 로그인 수단)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> unlink(@PathVariable String provider, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		reauth.require(request);
		SocialProvider p = SocialProvider.of(provider).orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NO_LINK));
		String refused = tx.execute(s -> {
			// 사용자 행을 쥐고 센다 — 다른 프로바이더 둘을 동시에 풀어도 하나는 남는다
			Optional<Boolean> passwordless = jdbc.sql("SELECT password_hash = '' FROM users WHERE id = ? FOR UPDATE").param(actor.id())
				.query(Boolean.class).optional();
			if (jdbc.sql("DELETE FROM social_accounts WHERE user_id = ? AND provider = ?").params(actor.id(), p.key()).update() == 0) {
				return NO_LINK;
			}
			if (passwordless.orElse(true)
					&& jdbc.sql("SELECT count(*) FROM social_accounts WHERE user_id = ?").param(actor.id()).query(Long.class).single() == 0) {
				s.setRollbackOnly();
				return LAST;
			}
			return null;
		});
		if (NO_LINK.equals(refused)) {
			throw new Refused(HttpStatus.NOT_FOUND, NO_LINK);
		}
		if (LAST.equals(refused)) {
			throw new Refused(HttpStatus.UNPROCESSABLE_ENTITY, LAST);
		}
		log.info("소셜 연결 해제: 사용자 {} {}", actor.id(), p.key());
		return ResponseEntity.noContent().build();
	}
}
