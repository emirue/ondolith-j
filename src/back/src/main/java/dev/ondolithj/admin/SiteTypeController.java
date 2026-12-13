package dev.ondolithj.admin;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.Reauth;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.Restart;
import dev.ondolithj.shared.SiteMode;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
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
 * A-201 사이트 유형 전환(3-A1 스펙 2.4·A1-6·A1-8). 늘 재인증하고(R-4) 최고 관리자만 한다(R-16 — 전환은 사이트 전체를 내린다).
 * 같은 유형이면 204, 다르면 202 를 다 보낸 뒤 운영 컨텍스트를 다시 띄운다 — 새 컨텍스트가 DB 의 유형을 다시 읽는다.
 * 기록기를 부르므로 @Transactional 을 달지 않는다 — 쓰기는 TransactionTemplate 한 번(유형 행 잠금 → 미완결 주문 세기 → UPSERT, 3-C C-21),
 * 기록은 그 뒤.
 */
@RestController
class SiteTypeController {

	private static final String PROBLEM = "application/problem+json";

	static final String SUPERUSER_ONLY = "사이트 유형은 「관리자」 역할만 바꿀 수 있습니다.";

	/** 주문의 종료 상태 넷(3-C 스펙 C-21). 코어는 commerce 의 OrderStatus 를 import 하지 못한다 — 시험이 그 종료 집합과 대조한다. */
	static final List<String> TERMINAL = List.of("payment_failed", "confirmed", "cancelled", "refunded");

	/** 미완결 = 종료 상태가 아닌 모든 주문(배송완료도). 상태가 늘어도 이 문장은 그대로다. 종료 상태여도 열린 환불이 있으면 미완결(3-G Ruling 2). */
	static final String OPEN_ORDERS = "SELECT count(*) FROM orders o WHERE o.status <> ALL(?::text[]) "
			+ "OR EXISTS (SELECT 1 FROM refunds r WHERE r.order_id = o.id AND r.status IN ('requested', 'sent'))";

	/** 받을 칸은 이것 하나다(D86 2.5). */
	record SiteTypeInput(String type) {
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final OperationLog operationLog;

	private final Reauth reauth;

	private final SiteMode siteMode;

	private final Restart restart;

	SiteTypeController(JdbcClient jdbc, TransactionTemplate tx, OperationLog operationLog, Reauth reauth, SiteMode siteMode,
			Restart restart) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.operationLog = operationLog;
		this.reauth = reauth;
		this.siteMode = siteMode;
		this.restart = restart;
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@PostMapping("/api/admin/site-type")
	@ApiResponse(responseCode = "202", description = "재기동 시작. 본문 없음 — 새 컨텍스트가 뜨면 GET /api/site 의 type 이 바뀐다", content = @Content)
	@ApiResponse(responseCode = "204", description = "이미 그 유형(재기동 없음)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·CSRF 토큰 없음·재인증 필요(type urn:ondolithj:problem:reauth-required)·최고 관리자 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "cms 로 바꾸려는데 완결되지 않은 주문이 있음(종료 상태 넷 밖 — 건수를 싣는다). 재기동 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "errors.type(cms 또는 shop)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> change(@RequestBody SiteTypeInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request, HttpServletResponse response) throws IOException {
		reauth.require(request);
		if (!actor.superuser()) {
			operationLog.record(actor, Action.SETTINGS_DENIED, null, "site.type superuser_only", ClientIp.of(request));
			throw new Refused(HttpStatus.FORBIDDEN, SUPERUSER_ONLY);
		}
		String type = in.type();
		if (!"cms".equals(type) && !"shop".equals(type)) {
			throw new FieldErrors(Map.of("type", "cms 또는 shop"));
		}
		// 유형 행을 잠그고 → cms 로 갈 때 미완결 주문을 세고 → 쓴다. 주문 생성의 공유 잠금과 서로 기다린다 — 그사이 생긴 주문도 센다(3-C C-21)
		record Outcome(long open, boolean changed) {
		}
		Outcome done = tx.execute(status -> {
			jdbc.sql("SELECT value FROM settings WHERE key = 'site.type' FOR UPDATE").query(String.class).optional();
			long open = "cms".equals(type)
					? jdbc.sql(OPEN_ORDERS).param(TERMINAL.toArray(String[]::new)).query(Long.class).single() : 0;
			// 세기만 했으니 되돌릴 쓰기가 없다 — 커밋이 잠금을 놓는다
			return open > 0 ? new Outcome(open, false)
					: new Outcome(0, jdbc.sql(SettingsController.UPSERT).params("site.type", type).query(String.class).optional().isPresent());
		});
		if (done.open() > 0) {
			operationLog.record(actor, Action.SETTINGS_DENIED, null, "site.type open_orders=" + done.open(), ClientIp.of(request));
			throw new Refused(HttpStatus.CONFLICT, "완결되지 않은 주문이 " + done.open() + "건 있습니다. 완결된 뒤 다시 시도하세요");
		}
		if (done.changed()) {
			operationLog.record(actor, Action.SETTINGS_UPDATE, null, "site.type=" + type, ClientIp.of(request));
		}
		if (type.equals(siteMode.key())) {
			return ResponseEntity.noContent().build();
		}
		// 202 를 다 보낸 뒤에 다시 띄운다(InstallController 와 같다). 이미 걸려 있으면 거짓이지만 그 재기동이 이 커밋 뒤의 DB 를 읽는다
		response.setStatus(HttpStatus.ACCEPTED.value());
		response.setContentLength(0);
		response.setHeader(HttpHeaders.CONNECTION, "close");
		// 상대가 먼저 끊어 flush 가 던져도 재기동한다 — DB 는 이미 바뀌었다(뜬 모드와 어긋나지 않게)
		try {
			response.flushBuffer();
		}
		finally {
			restart.request();
		}
		return null;
	}
}
