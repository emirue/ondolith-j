package dev.ondolithj.admin;

import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.Period;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * A-601 작업 로그 목록(1-B1 스펙 5절)과 기간(3-F 스펙 PF-18 — 목록과 합계가 같은 기간 술어다). 질의는 행 수와 관계없이 목록·셈 둘이다(이메일은
 * 스냅샷이라 조인이 없다).
 * ponytail: OFFSET 쪽 나누기 — 깊은 쪽은 표를 훑어 느리고 새 행이 들면 쪽이 밀린다(스펙 「알려진 한계」 3). 기간이 깊은 쪽을 줄인다 — 깊은 쪽이
 * 느려지면 커서로 바꾼다(3-F 12.3 Ruling 4).
 */
@RestController
class OplogController {

	private static final String PROBLEM = "application/problem+json";

	private static final int PAGE_SIZE = 100;

	private static final String IN_PERIOD = "(?::timestamptz IS NULL OR created_at >= ?) AND (?::timestamptz IS NULL OR created_at < ?)";

	record OplogItem(UUID id, Instant createdAt, UUID actorUserId, String actorEmail, String action, String targetType,
			String targetId, String summary, String ip) {
	}

	/** total 은 기간 안의 행 수. from·to 는 받은 기간(없으면 null). */
	record OplogPage(List<OplogItem> items, int page, int pageSize, long total, @Schema(nullable = true) LocalDate from,
			@Schema(nullable = true) LocalDate to) {
	}

	/** 하루 경계의 시간대(서버 — CQ22 (가)). 시험이 고정한다. */
	volatile Clock clock = Clock.systemDefaultZone();

	private final JdbcClient jdbc;

	OplogController(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@AdminPermission(Permission.LOG_VIEW)
	@GetMapping("/api/admin/oplog")
	@ApiResponse(responseCode = "200", description = "한 쪽(100행). 끝을 넘으면 빈 items. 기간은 기록 시각, 서버 시간대의 하루(둘 다 포함), 기본·상한 없음 — total 도 기간 안")
	@ApiResponse(responseCode = "400", description = "page 가 정수가 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "log.view 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "page 가 1 미만(errors.page)·errors.from·errors.to(날짜 꼴·시작이 종료보다 늦음)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	OplogPage list(@RequestParam(defaultValue = "1") int page, @RequestParam(required = false) String from,
			@RequestParam(required = false) String to) {
		Map<String, String> errors = new LinkedHashMap<>();
		if (page < 1) {
			errors.put("page", "1 이상");
		}
		Period p = Period.read(from, to, clock.getZone(), errors);
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		List<OplogItem> items = jdbc.sql("SELECT id, created_at, actor_user_id, actor_email, action, target_type, target_id, summary, "
				+ "host(ip) AS ip FROM operation_logs WHERE " + IN_PERIOD + " ORDER BY created_at DESC, id DESC LIMIT 100 OFFSET ?")
			.params(p.start(), p.start(), p.end(), p.end(), (page - 1L) * PAGE_SIZE) // int 곱은 큰 쪽 번호에서 넘친다
			.query(OplogItem.class)
			.list();
		long total = jdbc.sql("SELECT count(*) FROM operation_logs WHERE " + IN_PERIOD)
			.params(p.start(), p.start(), p.end(), p.end())
			.query(Long.class)
			.single();
		return new OplogPage(items, page, PAGE_SIZE, total, p.from(), p.to());
	}
}
