package dev.ondolithj.commerce.order;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.commerce.Money;
import dev.ondolithj.commerce.cart.CartLines;
import dev.ondolithj.commerce.cart.CartLines.CartLine;
import dev.ondolithj.commerce.order.PolicyController.Shipping;
import dev.ondolithj.commerce.order.TermsController.TermsChoice;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * P-405 주문서(3-C 스펙 2.1). 줄은 장바구니 보기와 같은 줄 읽기·판정이다(C-1). 금액은 화면 안내일 뿐이고 주문 생성이 다시 셈한다(R-5).
 */
@RestController
class CheckoutController {

	/** subtotal 은 ok 줄의 합(장바구니 total 과 같다), over_limit 은 상품 합계 + 배송비가 한 주문의 상한(20억 원)을 넘음. */
	record CheckoutView(List<CartLine> items, long subtotalAmount, long shippingFee, long totalAmount, boolean overLimit,
			List<TermsChoice> terms) {
	}

	private final JdbcClient jdbc;

	private final JsonMapper json;

	CheckoutController(JdbcClient jdbc, JsonMapper json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	@PublicApi
	@GetMapping("/api/shop/checkout")
	@ApiResponse(responseCode = "200", description = "주문서: 장바구니 줄(보기와 같은 status)·상품 합계·배송비·합계·20억 초과·시행 중 약관(종류마다 하나). 주인이 없으면 빈 응답(세션을 만들지 않는다)")
	CheckoutView view(@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		CartLines.Owner owner = CartLines.owner(actor, request);
		if (owner == null) {
			return new CheckoutView(List.of(), 0, 0, 0, false, List.of());
		}
		long subtotal = 0;
		List<CartLine> items = new ArrayList<>();
		for (CartLines.Line l : CartLines.read(jdbc, json, owner.column(), owner.key())) {
			CartLine line = l.view();
			if (line.lineAmount() != null) {
				subtotal = Math.addExact(subtotal, line.lineAmount());
			}
			items.add(line);
		}
		Shipping shipping = PolicyController.shipping(jdbc);
		long fee = Money.shippingFee(subtotal, shipping.flatFee(), shipping.freeThreshold());
		long total = Math.addExact(subtotal, fee);
		return new CheckoutView(items, subtotal, fee, total, total > Money.MAX_AMOUNT, TermsController.inForce(jdbc));
	}
}
