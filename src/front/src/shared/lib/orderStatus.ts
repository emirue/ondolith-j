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

/** 환불 상태 넷·종류 넷의 이름(3-G 계획 해석 7, 3-H1 「반품 환불」, 3-H2 「교환 차액 환불」). */
export const REFUND_STATUS: Record<string, string> = { requested: "접수", sent: "처리 중", done: "환불 완료", rejected: "거부" };
export const REFUND_KIND: Record<string, string> = { cancel: "주문 취소", partial: "부분 환불", return: "반품 환불", exchange: "교환 차액 환불" };
/** 반품 건 상태 넷(3-H1 PH-5). settled 는 환불 행을 만들었다는 뜻이라 「환불로 넘김」 — 돈의 결과는 그 환불 행이 말한다. */
export const RETURN_STATUS: Record<string, string> = { requested: "접수", collected: "수거 확인", settled: "환불로 넘김", rejected: "거부" };

/** 닫힌 길(PG-25) — pg·lookup 은 손님에게 같은 「환불 완료」다. */
const DONE_VIA: Record<string, string> = {
  pg: "환불 완료",
  lookup: "환불 완료",
  manual: "환불 완료(결제사 화면에서 처리)",
  direct: "직접 송금으로 환불됨",
  zero: "정산 완료(0원)",
};

const label = (names: Record<string, string>, code: string) => (Object.hasOwn(names, code) ? names[code] : code);

/** done 이면 닫힌 길의 글자, 아니면 상태 글자. 모르는 코드는 그대로. */
export function refundLabel(status: string, doneVia: string | null): string {
  return status === "done" && doneVia != null ? label(DONE_VIA, doneVia) : label(REFUND_STATUS, status);
}

/** 교환 건 상태 넷(3-H2 스펙 5절). settled 는 교환품이 도착했다는 뜻이다. */
const EXCHANGE_STATUS: Record<string, string> = { requested: "접수", collected: "수거 확인", settled: "완료", rejected: "거부" };
/** 수거 뒤 단계는 주문 상태에만 있다. 차액 결제 대기는 3-H2b 에서 생긴다(이름표만 — 3-H2a 계획 해석 5). */
const EXCHANGE_COLLECTED: Record<string, string> = { exchange_payment_pending: "차액 결제 대기", exchange_shipped: "발송" };

/** 교환 행의 글자 — collected 는 주문 상태로 더 나눈다. 모르는 코드는 그대로. */
export function exchangeLabel(status: string, orderStatus: string): string {
  return status === "collected" && Object.hasOwn(EXCHANGE_COLLECTED, orderStatus) ? EXCHANGE_COLLECTED[orderStatus] : label(EXCHANGE_STATUS, status);
}

/** 반품 행 품목의 줄(3-H3 스펙 6절). 교환품 수 b 가 0 이면 지금 글자 하나, 아니면 원래 옵션 a = q − b 줄(a > 0 일 때)과 교환품 줄. */
export function returnItemLines(it: { product_name?: string; option_label?: string; quantity?: number; exchanged_quantity?: number; exchanged_option_label?: string | null }): string[] {
  const q = it.quantity ?? 0;
  const b = it.exchanged_quantity ?? 0;
  const original = `${[it.product_name, it.option_label].filter(Boolean).join(" ")} × ${q - b}개`;
  if (b === 0) return [original];
  const swapped = `${[it.product_name, it.exchanged_option_label].filter(Boolean).join(" ")} (교환품) × ${b}개`;
  return q - b > 0 ? [original, swapped] : [swapped];
}
