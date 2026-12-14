const KO = new Intl.NumberFormat("ko-KR");

/** 「12,000원」 꼴(3-A2 스펙 5.2). 관리자 커머스 화면과 공개 쇼핑몰이 함께 쓴다(3-B). */
export function won(n: number): string {
  return `${KO.format(n)}원`;
}

/** 교환 차액 「+1,000원」·「−2,000원」(U+2212)·「차액 없음」. 쇼핑몰 교환 폼과 관리 주문 상세가 함께 쓴다(3-H2). */
export const difference = (n: number) => (n > 0 ? `+${won(n)}` : n < 0 ? `−${won(-n)}` : "차액 없음");

/** I-5(RX-2) — 승인된 교환 차액 결제 합 n 이 있으면 「차액 결제 n원은 앱이 환불하지 않습니다」, 없으면 null. 쇼핑몰 주문 상세와 관리 주문 상세가 함께 쓴다(3-H2b). */
export function diffNotice(returns: { diff_payment?: { status?: string; amount?: number } | null }[]): string | null {
  const n = returns.reduce((sum, t) => sum + (t.diff_payment?.status === "approved" ? (t.diff_payment.amount ?? 0) : 0), 0);
  return n > 0 ? `차액 결제 ${won(n)}은 앱이 환불하지 않습니다` : null;
}
