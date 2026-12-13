import { describe, expect, it } from "vitest";
import { ORDER_STATUS, orderStatusLabel } from "./orderStatus";

describe("주문 상태 이름(스펙 5절)", () => {
  it("열여섯_코드가_서버_OrderStatus_차례대로_원문_이름이다", () => {
    expect(Object.entries(ORDER_STATUS)).toEqual([
      ["payment_pending", "결제대기"],
      ["awaiting_deposit", "입금대기"],
      ["paid", "결제완료"],
      ["payment_failed", "결제실패"],
      ["preparing", "배송준비"],
      ["in_transit", "배송중"],
      ["delivered", "배송완료"],
      ["confirmed", "구매확정"],
      ["cancelled", "취소"],
      ["refunded", "환불"],
      ["return_requested", "반품접수"],
      ["return_collected", "반품수거"],
      ["exchange_requested", "교환접수"],
      ["exchange_collected", "교환수거"],
      ["exchange_payment_pending", "차액결제대기"],
      ["exchange_shipped", "교환발송"],
    ]);
    expect(orderStatusLabel("in_transit")).toBe("배송중");
  });

  it("모르는_코드는_그대로", () => {
    for (const code of ["zz", "PAID", "", "constructor", "__proto__", "toString"]) expect(orderStatusLabel(code), code).toBe(code);
  });
});
