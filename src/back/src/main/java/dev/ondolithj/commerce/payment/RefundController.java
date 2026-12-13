package dev.ondolithj.commerce.payment;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.auth.Reauth;
import dev.ondolithj.shared.ClientIp;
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

	record RefundAccepted(UUID refundId, long amount, String status, @Schema(nullable = true) String result) {
	}

	record RefundBrief(UUID id, String status, long amount) {
	}

	record CancelResult(String orderStatus, @Schema(nullable = true) RefundBrief refund, @Schema(nullable = true) String result) {
	}

	private final Refunds refunds;

	private final Reauth reauth;

	RefundController(Refunds refunds, Reauth reauth) {
		this.refunds = refunds;
		this.reauth = reauth;
	}

	@PublicApi
	@PostMapping("/api/shop/orders/{orderNo}/cancel")
	@ApiResponse(responseCode = "200", description = "주문을 취소했다(재고 전부 복원). 남은 결제액이 있으면 취소 환불 행(refund). 같은 키의 두 번째 요청은 처리하지 않고 첫 건", content = @Content(schema = @Schema(implementation = CancelResult.class)))
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "주문이 없음(남의 주문·grant 없는 비회원 주문·없는 번호·꼴이 아닌 번호가 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "이미 취소된 주문·결제가 끝나지 않은 주문·배송이 시작된 주문", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "칸 오류(errors.request_key·errors.reason), 또는 detail 문구: 환불할 결제가 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	CancelResult customerCancel(@PathVariable String orderNo, @RequestBody CancelInput in, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		return cancelled(refunds.cancel(orderNo, owner(actor, request), null, ClientIp.of(request), in));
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
		return accepted(refunds.request(orderNo, owner(actor, request), null, ClientIp.of(request), in));
	}

	@AdminPermission(Permission.ORDER_CANCEL)
	@PostMapping("/api/admin/shop/orders/{orderNo}/cancel")
	@ApiResponse(responseCode = "200", description = "주문을 취소했다(재고 전부 복원). 남은 결제액이 있으면 취소 환불 행(refund). 같은 트랜잭션에 작업 로그. 같은 키의 두 번째 요청은 처리하지 않고 첫 건", content = @Content(schema = @Schema(implementation = CancelResult.class)))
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
		return cancelled(refunds.cancel(orderNo, null, actor, ClientIp.of(request), in));
	}

	@AdminPermission(Permission.ORDER_REFUND)
	@PostMapping("/api/admin/shop/orders/{orderNo}/refunds")
	@ApiResponse(responseCode = "201", description = "부분 환불을 접수했다. 같은 트랜잭션에 작업 로그", content = @Content(schema = @Schema(implementation = RefundAccepted.class)))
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
		return accepted(refunds.request(orderNo, null, actor, ClientIp.of(request), in));
	}

	private static Refunds.Owner owner(Actor actor, HttpServletRequest request) {
		return new Refunds.Owner(PaymentController.me(actor), PaymentController.grant(request));
	}

	private static CancelResult cancelled(Refunds.Cancelled c) {
		return new CancelResult(c.orderStatus(), c.refundId() == null ? null : new RefundBrief(c.refundId(), c.status(), c.amount()), null);
	}

	private static ResponseEntity<RefundAccepted> accepted(Refunds.Accepted a) {
		return ResponseEntity.status(a.created() ? HttpStatus.CREATED : HttpStatus.OK)
			.body(new RefundAccepted(a.refundId(), a.amount(), a.status(), null));
	}
}
