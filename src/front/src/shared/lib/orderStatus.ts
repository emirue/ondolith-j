/** 주문 상태 16개의 이름(원문 14 그대로, 3-F 스펙 5절). 차례는 서버 OrderStatus 와 같다. 공개 쇼핑몰과 관리 화면이 함께 쓴다. */
export const ORDER_STATUS: Record<string, string> = {
  payment_pending: "결제대기",
  awaiting_deposit: "입금대기",
  paid: "결제완료",
  payment_failed: "결제실패",
  preparing: "배송준비",
  in_transit: "배송중",
  delivered: "배송완료",
  confirmed: "구매확정",
  cancelled: "취소",
  refunded: "환불",
  return_requested: "반품접수",
  return_collected: "반품수거",
  exchange_requested: "교환접수",
  exchange_collected: "교환수거",
  exchange_payment_pending: "차액결제대기",
  exchange_shipped: "교환발송",
};

/** 모르는 코드는 그대로 보인다. 제 키만 본다 — constructor 같은 상속 키가 함수를 돌려주지 않게. */
export function orderStatusLabel(code: string): string {
  return Object.hasOwn(ORDER_STATUS, code) ? ORDER_STATUS[code] : code;
}
