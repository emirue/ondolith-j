import { describe, expect, it } from "vitest";
import { exchangeLabel, ORDER_STATUS, orderStatusLabel, REFUND_KIND, REFUND_STATUS, refundLabel, RETURN_STATUS, returnItemLines } from "./orderStatus";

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

describe("환불 이름표(3-G 계획 해석 7, PG-25)", () => {
  it("상태_넷과_종류_넷", () => {
    expect(Object.entries(REFUND_STATUS)).toEqual([["requested", "접수"], ["sent", "처리 중"], ["done", "환불 완료"], ["rejected", "거부"]]);
    expect(Object.entries(REFUND_KIND)).toEqual([["cancel", "주문 취소"], ["partial", "부분 환불"], ["return", "반품 환불"], ["exchange", "교환 차액 환불"]]);
  });

  // settled 는 환불 행을 만들었다는 뜻이지 돈이 나갔다는 뜻이 아니다(3-H1 PH-5)
  it("반품_상태_넷", () => {
    expect(Object.entries(RETURN_STATUS)).toEqual([["requested", "접수"], ["collected", "수거 확인"], ["settled", "환불로 넘김"], ["rejected", "거부"]]);
  });

  it("done_이면_done_via_다섯이_글자_넷이고_pg_와_lookup_은_같다", () => {
    expect(["pg", "lookup", "manual", "direct", "zero"].map((via) => refundLabel("done", via))).toEqual([
      "환불 완료", "환불 완료", "환불 완료(결제사 화면에서 처리)", "직접 송금으로 환불됨", "정산 완료(0원)",
    ]);
  });

  it("done_이_아니면_상태_글자이고_done_via_를_보지_않는다", () => {
    expect(refundLabel("requested", null)).toBe("접수");
    expect(refundLabel("sent", "direct")).toBe("처리 중");
    expect(refundLabel("rejected", null)).toBe("거부");
  });

  it("모르는_코드는_그대로", () => {
    for (const code of ["zz", "", "constructor", "__proto__", "toString"]) {
      expect(refundLabel(code, null), code).toBe(code);
      expect(refundLabel("done", code), code).toBe(code);
    }
  });
});

describe("교환 이름표(3-H2 스펙 5절)", () => {
  // collected 는 주문 상태로 더 나눈다 — 교환 발송·차액 결제 대기는 주문 상태에만 있다
  it("일곱_갈래", () => {
    expect([
      exchangeLabel("requested", "exchange_requested"),
      exchangeLabel("collected", "exchange_collected"),
      exchangeLabel("collected", "exchange_payment_pending"),
      exchangeLabel("collected", "exchange_shipped"),
      exchangeLabel("settled", "delivered"),
      exchangeLabel("rejected", "delivered"),
      exchangeLabel("zz", "delivered"),
    ]).toEqual(["접수", "수거 확인", "차액 결제 대기", "발송", "완료", "거부", "zz"]);
  });

  it("모르는_코드는_그대로", () => {
    for (const code of ["", "constructor", "__proto__", "toString"]) {
      expect(exchangeLabel(code, "delivered"), code).toBe(code);
      expect(exchangeLabel("collected", code), code).toBe("수거 확인");
    }
  });
});

describe("반품 품목 줄(3-H3 스펙 6절)", () => {
  it("returnItemLines_교환품_0_이면_지금_글자_하나_a_0_이면_교환품_줄만", () => {
    const mug = { product_name: "머그", option_label: "빨강 / S", quantity: 3, exchanged_option_label: "파랑 / S" };
    // b = 0·칸 없음은 3-H1 글자 그대로(E2E 「× 1개」)
    expect(returnItemLines({ ...mug, exchanged_quantity: 0 })).toEqual(["머그 빨강 / S × 3개"]);
    expect(returnItemLines({ product_name: "머그", option_label: "빨강 / S", quantity: 1 })).toEqual(["머그 빨강 / S × 1개"]);
    expect(returnItemLines({ ...mug, exchanged_quantity: 1 })).toEqual(["머그 빨강 / S × 2개", "머그 파랑 / S (교환품) × 1개"]);
    expect(returnItemLines({ ...mug, exchanged_quantity: 3 })).toEqual(["머그 파랑 / S (교환품) × 3개"]);
    // 빈 옵션 글자는 빠진다
    expect(returnItemLines({ product_name: "컵", option_label: "", quantity: 2, exchanged_quantity: 1, exchanged_option_label: null })).toEqual(["컵 × 1개", "컵 (교환품) × 1개"]);
  });
});
