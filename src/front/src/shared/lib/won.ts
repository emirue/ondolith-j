const KO = new Intl.NumberFormat("ko-KR");

/** 「12,000원」 꼴(3-A2 스펙 5.2). 관리자 커머스 화면과 공개 쇼핑몰이 함께 쓴다(3-B). */
export function won(n: number): string {
  return `${KO.format(n)}원`;
}
