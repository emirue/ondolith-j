package dev.ondolithj.auth;

import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.Password;
import dev.ondolithj.shared.SiteName;
import dev.ondolithj.site.SiteExtension;
import dev.ondolithj.site.SitePermission;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 본인 API. GET /api/me — 화면 표시용 로그인 상태(1-A 스펙 6절). can 은 UX 일 뿐 보안 판정은 서버가 메서드마다 한다(D15 4.3).
 * POST /api/me/display-name — 본인 표시 이름 수정(1-E4 스펙 4.2). POST /api/me/password — 비밀번호 변경(4.3). 로그인만 요구한다.
 */
@RestController
class MeController {

	private static final Logger log = LoggerFactory.getLogger(MeController.class);

	private static final String PROBLEM = "application/problem+json";

	record User(String email, String displayName) {
	}

	record Me(User user, Map<String, Boolean> can) {
	}

	/** 본문의 다른 칸(id·email 등)은 읽지 않는다. */
	record DisplayNameInput(String displayName) {
	}

	/** 본문의 다른 칸(id·email·역할 등)은 읽지 않는다. 확인 칸은 프런트에만 있다. */
	record PasswordInput(String currentPassword, String newPassword) {

		/** 비밀번호가 로그(DEBUG 의 요청 본문 등)에 새지 않게 가린다. */
		@Override
		public String toString() {
			return "PasswordInput[]";
		}
	}

	private final JdbcClient jdbc;

	private final AuthenticationManager authentication;

	private final SessionAuthenticationStrategy sessionStrategy;

	private final SecurityContextRepository contexts;

	private final RateLimiter limiter;

	private final RateLimitProperties limits;

	private final OperationLog operationLog;

	private final PasswordChange passwordChange;

	private final PasswordEncoder encoder;

	/** 이 실행 파일에 등록된 사이트 키(사이트 확장 스펙 PR2). can 에 더한다 — 코어만이면 비어 can 이 지금과 같다. */
	private final List<String> siteKeys;

	MeController(JdbcClient jdbc, AuthenticationManager authentication, SessionAuthenticationStrategy sessionStrategy,
			SecurityContextRepository contexts, RateLimiter limiter, RateLimitProperties limits, OperationLog operationLog,
			PasswordChange passwordChange, PasswordEncoder encoder, ObjectProvider<SiteExtension> site) {
		this.jdbc = jdbc;
		this.authentication = authentication;
		this.sessionStrategy = sessionStrategy;
		this.contexts = contexts;
		this.limiter = limiter;
		this.limits = limits;
		this.operationLog = operationLog;
		this.passwordChange = passwordChange;
		this.encoder = encoder;
		this.siteKeys = site.stream().flatMap(e -> e.permissions().stream()).map(SitePermission::key).toList();
	}

	@PublicApi
	@GetMapping("/api/me")
	@ApiResponse(responseCode = "200", description = "로그인 상태와 화면 표시용 can(익명은 모두 false). 게시판 범위 가능 키(post.*·comment.*)는 전역 또는 어느 게시판에서든 가졌으면 true 다. 공개 화면의 단추는 이 값이 아니라 게시판 응답의 can(그 게시판에서)을 쓴다. 사이트 확장 실행 파일이면 등록된 사이트 키(site.*)도 있다")
	Me me() {
		Authentication auth = SecurityContextHolder.getContext().getAuthentication();
		Actor actor = auth != null && auth.getPrincipal() instanceof Actor a ? a : null;
		Map<String, Boolean> can = new LinkedHashMap<>();
		Arrays.stream(Permission.values()).forEach(p -> can.put(p.key(), actor != null && actor.anyBoard().contains(p)));
		siteKeys.forEach(k -> can.put(k, actor != null && actor.sitePermissions().contains(k)));
		return new Me(actor == null ? null : new User(actor.email(), actor.displayName()), can);
	}

	/**
	 * 칸 검사는 본문 안에서 한다 — @Valid 는 보안 검사보다 먼저 돌아 익명의 빈 본문이 401 이 아니라 422 가 된다.
	 * 쓰기가 0행이면 읽은 뒤에 계정이 꺼진 것이다(401). 작업 로그를 남기지 않는다(3.6).
	 */
	@SignedIn
	@PostMapping("/api/me/display-name")
	@ApiResponse(responseCode = "204", description = "저장됨", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문을 읽을 수 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함·쓰는 사이 계정이 꺼짐", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.display_name", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> displayName(@RequestBody DisplayNameInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		SiteName.error(in.displayName(), SiteName.DISPLAY_NAME_MAX).ifPresent(m -> {
			throw new FieldErrors(Map.of("display_name", m));
		});
		int rows = jdbc.sql("UPDATE users SET display_name = ?, updated_at = now() WHERE id = ? AND is_active")
			.params(SiteName.strip(in.displayName()), actor.id()).update();
		if (rows == 0) {
			return signedOut(request);
		}
		log.info("표시 이름 수정: 사용자 {}", actor.id());
		return ResponseEntity.noContent().build();
	}

	/**
	 * 순서는 스펙 4.3 의 1~13 이다(칸 → 버킷 → 대조 → 새 비밀번호 → 쓰기, 16절 N-8). 재인증 대상 표 밖이다 — 창이 열려 있어도 매번 현재
	 * 비밀번호를 대조한다(D86 1.17). 성공하면 다른 기기의 세션은 기준 시각 이동으로 끊기고, 이 세션은 새 ID·새 CSRF 토큰으로 이어진다.
	 * 칸 검사를 본문 안에서 하는 까닭은 displayName 과 같다. 작업 로그 기록이 있으니 @Transactional 을 달지 않는다.
	 */
	@SignedIn
	@PostMapping("/api/me/password")
	@ApiResponse(responseCode = "204", description = "바뀜. 새 세션 ID 와 새 CSRF 토큰. 다른 기기의 로그인은 끊긴다", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문을 읽을 수 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함·쓰는 사이 세션이 회수됨", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류·현재 비밀번호 불일치. errors.current_password·errors.new_password", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "시도가 너무 많음(재인증과 같은 계정당 셈). Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> password(@RequestBody PasswordInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request, HttpServletResponse response) {
		String current = in.currentPassword();
		if (current == null || current.isEmpty()) {
			throw new FieldErrors(Map.of("current_password", "필수입니다"));
		}
		if (current.length() > 1000) {
			throw new FieldErrors(Map.of("current_password", "1000자 이하"));
		}
		// 관리자 재인증과 같은 키다 — 한쪽에서 틀린 횟수가 다른 쪽을 막는다(D86 1.11)
		RateLimiter.Decision d = limiter.hit("reauth:" + actor.id(), limits.reauth());
		if (!d.allowed()) {
			log.info("비밀번호 변경 횟수 제한: 사용자 {}", actor.id());
			return LoginController.tooMany(d);
		}
		try {
			authentication.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(actor.email(), current));
		}
		// 계정을 읽지 못한 것(DB 장애 등)은 비밀번호 실패가 아니다 — 로그인과 같게 500 으로 낸다
		catch (InternalAuthenticationServiceException e) {
			throw new IllegalStateException("비밀번호 변경 중 계정을 읽지 못했습니다", e);
		}
		// spring-security-crypto 7.1.2 의 BCrypt.checkpw 는 73바이트 비밀번호에 false 를 낸다. catch 는 판이 바뀌어 다시 던질 때를 위해 둔다
		catch (AuthenticationException | IllegalArgumentException e) {
			log.info("비밀번호 변경 실패: 사용자 {}", actor.id());
			throw new FieldErrors(Map.of("current_password", "현재 비밀번호가 올바르지 않습니다"));
		}
		String fresh = in.newPassword();
		Optional<String> bad = Password.error(fresh);
		if (bad.isEmpty() && fresh.equals(current)) {
			bad = Optional.of("현재 비밀번호와 다르게 정하세요");
		}
		bad.ifPresent(m -> {
			throw new FieldErrors(Map.of("new_password", m));
		});
		String hash = encoder.encode(fresh);
		Optional<Instant> validFrom = passwordChange.write(actor.id(), hash, actor.authAt());
		if (validFrom.isEmpty()) {
			return signedOut(request);
		}
		// 아래는 LoginController 와 같은 순서다. authAt 은 쓰기가 돌려준 기준 시각이다 — 앱 시계로 찍으면 시계 차이로 이 세션이 다음 요청에서 끊긴다
		Actor renewed = new Actor(actor.id(), actor.email(), actor.displayName(), validFrom.get(), actor.superuser(),
				actor.permissions(), actor.anyBoard(), actor.sitePermissions());
		Authentication token = SessionContextRepository.token(renewed);
		sessionStrategy.onAuthentication(token, request, response);
		SecurityContext context = SecurityContextHolder.createEmptyContext();
		context.setAuthentication(token);
		SecurityContextHolder.setContext(context);
		contexts.saveContext(context, request, response);
		// 재인증 시각은 새로 찍지 않는다 — 세션 ID 를 바꿔도 속성은 남는다(4.3 11번)
		if (request.getAttribute(CsrfToken.class.getName()) instanceof CsrfToken csrf) {
			csrf.getToken();
		}
		operationLog.record(actor, OperationLog.Action.AUTH_PASSWORD_CHANGE, actor.id().toString(), "",
				ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}

	/** 읽은 뒤에 계정이 꺼졌거나 세션이 회수됐다(쓰기 0행). 세션을 버리고 진입점과 같은 401 을 낸다. */
	private ResponseEntity<ProblemDetail> signedOut(HttpServletRequest request) {
		HttpSession session = request.getSession(false);
		if (session != null) {
			session.invalidate();
		}
		return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
			.body(ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다"));
	}
}
