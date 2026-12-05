package dev.ondolithj.auth;

import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.SiteName;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 본인 API. GET /api/me — 화면 표시용 로그인 상태(1-A 스펙 6절). can 은 UX 일 뿐 보안 판정은 서버가 메서드마다 한다(D15 4.3).
 * POST /api/me/display-name — 본인 표시 이름 수정(1-E4 스펙 4.2). 로그인만 요구한다.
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

	private final JdbcClient jdbc;

	MeController(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@PublicApi
	@GetMapping("/api/me")
	Me me() {
		Authentication auth = SecurityContextHolder.getContext().getAuthentication();
		Actor actor = auth != null && auth.getPrincipal() instanceof Actor a ? a : null;
		Map<String, Boolean> can = new LinkedHashMap<>();
		Arrays.stream(Permission.values()).forEach(p -> can.put(p.key(), actor != null && actor.permissions().contains(p)));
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

	/** 읽은 뒤에 계정이 꺼졌다. 세션을 버리고 진입점과 같은 401 을 낸다. */
	private ResponseEntity<ProblemDetail> signedOut(HttpServletRequest request) {
		HttpSession session = request.getSession(false);
		if (session != null) {
			session.invalidate();
		}
		return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
			.body(ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다"));
	}
}
