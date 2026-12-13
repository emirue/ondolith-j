package dev.ondolithj.commerce.payment;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.auth.Reauth;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.Refused;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 취소·환불 처리기(3-G 스펙 PG-1·9~13, 3절). 일은 모두 Refunds 가 한다 — 여기는 주체·재인증·응답 꼴뿐이다. 손님 둘은 소유권 술어(회원 id·비회원
 * grant)로, 관리 둘은 권한 + 재인증(첫 줄)으로 들어온다. 금액·상태·가격 칸은 받지 않는다(실려 와도 읽지 않는다 — PG-7).
 */
@RestController
class RefundController {

	private static final String PROBLEM = "application/problem+json";

	record RefundItemInput(UUID orderItemId, Integer quantity) {
	}

	record RefundInput(String requestKey, List<RefundItemInput> items, String reason) {
	}

	record CancelInput(String requestKey, String reason) {
	}

	record RejectInput(String reason) {
	}

	/** direct 가 참이면 「PG 밖에서 직접 돌려줌」(PG-31 ⓑ), 아니면 결제사 확인(ⓐ). */
	record ResolveInput(String reason, Boolean direct) {
	}

	record RefundAccepted(UUID refundId, long amount, String status, @Schema(nullable = true) String result) {
	}

	record RefundBrief(UUID id, String status, long amount) {
	}

	record CancelResult(String orderStatus, @Schema(nullable = true) RefundBrief refund, @Schema(nullable = true) String result) {
	}

	record RefundResult(UUID refundId, String status, String result, @Schema(nullable = true) String pgCode,
			@Schema(nullable = true) String doneVia) {
	}

	private final Refunds refunds;

	private final Reauth reauth;

	RefundController(Refunds refunds, Reauth reauth) {
		this.refunds = refunds;
		this.reauth = reauth;
	}

	@PublicApi
	@PostMapping("/api/shop/orders/{orderNo}/cancel")
	@ApiResponse(responseCode = "200", description = "주문을 취소했다(재고 전부 복원). 남은 결제액이 있으면 취소 환불 행(refund)을 커밋 뒤 결제사로 보낸다(결과는 result — 기록 실패도 200). 같은 키의 두 번째 요청은 처리하지 않고 첫 건(result 없음)", content = @Content(schema = @Schema(implementation = CancelResult.class)))
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "주문이 없음(남의 주문·grant 없는 비회원 주문·없는 번호·꼴이 아닌 번호가 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "이미 취소된 주문·결제가 끝나지 않은 주문·배송이 시작된 주문", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "칸 오류(errors.request_key·errors.reason), 또는 detail 문구: 환불할 결제가 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	CancelResult customerCancel(@PathVariable String orderNo, @RequestBody CancelInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		Refunds.Cancelled c = refunds.cancel(orderNo, owner(actor, request), null, ClientIp.of(request), in);
		// 손님은 기록 실패도 200 — 취소는 커밋됐고 환불은 sent(PG-16)
		return cancelled(c, sent(orderNo, c.created() ? c.refundId() : null, request));
	}

	@PublicApi
	@PostMapping("/api/shop/orders/{orderNo}/refunds")
	@ApiResponse(responseCode = "201", description = "부분 환불 요청을 접수했다(행만 — 관리자가 실행한다). 금액은 서버가 셈한다", content = @Content(schema = @Schema(implementation = RefundAccepted.class)))
	@ApiResponse(responseCode = "200", description = "같은 키의 두 번째 요청 — 처리하지 않고 첫 건", content = @Content(schema = @Schema(implementation = RefundAccepted.class)))
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름(품목 id 가 UUID 꼴이 아님 등)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "주문이 없음(남의 주문·grant 없는 비회원 주문·없는 번호·꼴이 아닌 번호·다른 주문의 품목이 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "환불을 요청할 수 없는 주문 상태", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "칸 오류(errors.request_key·errors.items·errors.reason), 또는 detail 문구: 환불 가능 금액을 넘음·환불할 결제가 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<RefundAccepted> customerRefund(@PathVariable String orderNo, @RequestBody RefundInput in,
			@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		return accepted(refunds.request(orderNo, owner(actor, request), null, ClientIp.of(request), in), null);
	}

	@AdminPermission(Permission.ORDER_CANCEL)
	@PostMapping("/api/admin/shop/orders/{orderNo}/cancel")
	@ApiResponse(responseCode = "200", description = "주문을 취소했다(재고 전부 복원). 남은 결제액이 있으면 취소 환불 행(refund)을 커밋 뒤 결제사로 보낸다(결과는 result). 같은 트랜잭션에 작업 로그. 같은 키의 두 번째 요청은 처리하지 않고 첫 건(result 없음)", content = @Content(schema = @Schema(implementation = CancelResult.class)))
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "order.cancel 권한 없음·재인증 필요(type urn:ondolithj:problem:reauth-required)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 주문·주문번호 꼴이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "이미 취소된 주문·결제가 끝나지 않은 주문·배송이 시작된 주문", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "칸 오류(errors.request_key·errors.reason), 또는 detail 문구: 환불할 결제가 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "500", description = "결제사 결과를 기록하지 못함(취소는 커밋됨, 환불은 sent — 「다시 확인」)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	CancelResult adminCancel(@PathVariable String orderNo, @RequestBody CancelInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		reauth.require(request);
		Refunds.Cancelled c = refunds.cancel(orderNo, null, actor, ClientIp.of(request), in);
		return cancelled(c, recorded(sent(orderNo, c.created() ? c.refundId() : null, request)));
	}

	@AdminPermission(Permission.ORDER_REFUND)
	@PostMapping("/api/admin/shop/orders/{orderNo}/refunds")
	@ApiResponse(responseCode = "201", description = "부분 환불을 접수했다. 같은 트랜잭션에 작업 로그. 커밋 뒤 결제사로 보낸다(결과는 result)", content = @Content(schema = @Schema(implementation = RefundAccepted.class)))
	@ApiResponse(responseCode = "200", description = "같은 키의 두 번째 요청 — 처리하지 않고 첫 건", content = @Content(schema = @Schema(implementation = RefundAccepted.class)))
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름(품목 id 가 UUID 꼴이 아님 등)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "order.refund 권한 없음·배송 전 주문인데 order.cancel 권한 없음·재인증 필요(type urn:ondolithj:problem:reauth-required)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 주문·주문번호 꼴이 아님·다른 주문의 품목", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "환불을 받을 수 없는 주문 상태", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "칸 오류(errors.request_key·errors.items·errors.reason), 또는 detail 문구: 환불 가능 금액을 넘음·환불할 결제가 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "500", description = "결제사 결과를 기록하지 못함(접수는 커밋됨, 환불은 sent — 「다시 확인」)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<RefundAccepted> adminRefund(@PathVariable String orderNo, @RequestBody RefundInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		reauth.require(request);
		Refunds.Accepted a = refunds.request(orderNo, null, actor, ClientIp.of(request), in);
		return accepted(a, recorded(sent(orderNo, a.created() ? a.refundId() : null, request)));
	}

	@AdminPermission(Permission.ORDER_REFUND)
	@PostMapping("/api/admin/shop/orders/{orderNo}/refunds/{refundId}/execute")
	@ApiResponse(responseCode = "200", description = "조회 뒤 보냈거나(결과는 result) 보내지 않고 닫았다(done)·멈췄다(mismatch·virtual_account·lookup_failed). 같은 트랜잭션에 작업 로그", content = @Content(schema = @Schema(implementation = RefundResult.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "order.refund 권한 없음·배송 전·취소된 주문인데 order.cancel 권한 없음·재인증 필요(type urn:ondolithj:problem:reauth-required)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 주문·없는 환불·다른 주문의 환불", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "환불 상태가 이미 바뀜(requested 가 아님)·같은 결제의 다른 환불을 보내는 중", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "500", description = "결제사 결과를 기록하지 못함(환불은 sent — 「다시 확인」)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "503", description = "결제 설정이 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	RefundResult execute(@PathVariable String orderNo, @PathVariable UUID refundId, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		reauth.require(request);
		return result(refunds.send(orderNo, refundId, "requested", actor, ClientIp.of(request)));
	}

	@AdminPermission(Permission.ORDER_REFUND)
	@PostMapping("/api/admin/shop/orders/{orderNo}/refunds/{refundId}/recheck")
	@ApiResponse(responseCode = "200", description = "조회 뒤 닫았거나(done)·새 키로 되돌렸거나(requeued)·같은 키로 다시 보냈다(결과는 result). 쓴 것이 있으면 같은 트랜잭션에 작업 로그", content = @Content(schema = @Schema(implementation = RefundResult.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "order.refund 권한 없음·배송 전·취소된 주문인데 order.cancel 권한 없음·재인증 필요(type urn:ondolithj:problem:reauth-required)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 주문·없는 환불·다른 주문의 환불", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "환불 상태가 이미 바뀜(sent 가 아님)·같은 결제의 다른 환불을 보내는 중", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "500", description = "결제사 결과를 기록하지 못함(환불은 sent — 「다시 확인」)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "503", description = "결제 설정이 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	RefundResult recheck(@PathVariable String orderNo, @PathVariable UUID refundId, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		reauth.require(request);
		return result(refunds.send(orderNo, refundId, "sent", actor, ClientIp.of(request)));
	}

	@AdminPermission(Permission.ORDER_REFUND)
	@PostMapping("/api/admin/shop/orders/{orderNo}/refunds/{refundId}/reject")
	@ApiResponse(responseCode = "204", description = "거부했다(선점 금액·수량을 같은 트랜잭션에서 되돌림). 같은 트랜잭션에 작업 로그. 돈이 나가지 않아 재인증이 없다", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "order.refund 권한 없음·배송 전·취소된 주문인데 order.cancel 권한 없음·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 주문·없는 환불·다른 주문의 환불", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "취소된 주문의 환불(거부할 수 없음)·환불 상태가 이미 바뀜(requested 가 아님)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "칸 오류 errors.reason(앞뒤 공백을 뗀 뒤 1~500자)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> reject(@PathVariable String orderNo, @PathVariable UUID refundId, @RequestBody RejectInput in,
			@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		refunds.reject(orderNo, refundId, in.reason(), actor, ClientIp.of(request));
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.ORDER_REFUND)
	@PostMapping("/api/admin/shop/orders/{orderNo}/refunds/{refundId}/resolve")
	@ApiResponse(responseCode = "200", description = "사람이 닫았다(done — 결제사 확인은 manual, 직접 돌려줌은 direct). 결제사 확인의 조회가 실패하면 쓰지 않고 result lookup_failed. 같은 트랜잭션에 작업 로그", content = @Content(schema = @Schema(implementation = RefundResult.class)))
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "order.refund 권한 없음·배송 전·취소된 주문인데 order.cancel 권한 없음·재인증 필요(type urn:ondolithj:problem:reauth-required)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 주문·없는 환불·다른 주문의 환불", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "환불 상태가 이미 바뀜(requested·sent 가 아님)·결제사에 흔적 없음·같은 결제의 다른 환불을 보내는 중·직접 돌려줌은 가상계좌·취소된 주문만·보낸 지 14일 전", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "칸 오류 errors.reason(앞뒤 공백을 뗀 뒤 1~500자)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "503", description = "결제 설정이 없음(결제사 확인만 — 직접 돌려줌은 설정과 무관)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	RefundResult resolve(@PathVariable String orderNo, @PathVariable UUID refundId, @RequestBody ResolveInput in,
			@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		reauth.require(request);
		return result(refunds.resolve(orderNo, refundId, in.reason(), Boolean.TRUE.equals(in.direct()), actor, ClientIp.of(request)));
	}

	private static Refunds.Owner owner(Actor actor, HttpServletRequest request) {
		return new Refunds.Owner(PaymentController.me(actor), PaymentController.grant(request));
	}

	/** 입구 셋: 커밋 뒤 새로 만든 행만 보낸다(같은 키의 두 번째는 보내지 않는다). PG-14·기록은 입구가 했다 — admin 없이. */
	private Refunds.Result sent(String orderNo, UUID created, HttpServletRequest request) {
		return created == null ? null : refunds.send(orderNo, created, "requested", null, ClientIp.of(request));
	}

	/** 관리 입구는 기록 실패만 500(해석 4). */
	private static Refunds.Result recorded(Refunds.Result r) {
		if (r != null && r.result().equals("record_failed")) {
			throw new Refused(HttpStatus.INTERNAL_SERVER_ERROR, Refunds.RECORD_FAILED);
		}
		return r;
	}

	/** 실행·다시 확인은 이 요청에서 커밋한 것이 없을 때 4xx·5xx(해석 4). */
	private static RefundResult result(Refunds.Result r) {
		switch (r.result()) {
			case "busy" -> throw new Refused(HttpStatus.CONFLICT, Refunds.BUSY);
			case "changed" -> throw new Refused(HttpStatus.CONFLICT, Refunds.CHANGED);
			case "disabled" -> throw new Refused(HttpStatus.SERVICE_UNAVAILABLE, Refunds.DISABLED);
			case "record_failed" -> throw new Refused(HttpStatus.INTERNAL_SERVER_ERROR, Refunds.RECORD_FAILED);
			default -> {
			}
		}
		return new RefundResult(r.refundId(), r.status(), r.result(), r.pgCode(), r.doneVia());
	}

	private static CancelResult cancelled(Refunds.Cancelled c, Refunds.Result r) {
		return new CancelResult(c.orderStatus(),
				c.refundId() == null ? null : new RefundBrief(c.refundId(), r == null ? c.status() : r.status(), c.amount()),
				r == null ? null : r.result());
	}

	private static ResponseEntity<RefundAccepted> accepted(Refunds.Accepted a, Refunds.Result r) {
		return ResponseEntity.status(a.created() ? HttpStatus.CREATED : HttpStatus.OK)
			.body(new RefundAccepted(a.refundId(), a.amount(), r == null ? a.status() : r.status(), r == null ? null : r.result()));
	}
}
