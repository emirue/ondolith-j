const KO = new Intl.NumberFormat("ko-KR");

/** 「12,000원」 꼴(3-A2 스펙 5.2). 관리자 커머스 화면과 공개 쇼핑몰이 함께 쓴다(3-B). */
export function won(n: number): string {
  return `${KO.format(n)}원`;
}

/** 교환 차액 「+1,000원」·「−2,000원」(U+2212)·「차액 없음」. 쇼핑몰 교환 폼과 관리 주문 상세가 함께 쓴다(3-H2). */
export const difference = (n: number) => (n > 0 ? `+${won(n)}` : n < 0 ? `−${won(-n)}` : "차액 없음");
