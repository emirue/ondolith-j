export type BusinessKey = "name" | "owner" | "reg_no" | "sales_no" | "address" | "phone" | "email" | "privacy_on" | "fax" | "hours";

/** 사업자 정보 칸(3-A1 스펙 5.1 — 원문 terms.go 의 키·라벨 순서). 앞 여덟이 전자상거래법 표시 의무 칸이다. 공개 바닥글과 A-201 이 함께 쓴다. */
export const BUSINESS: readonly { key: BusinessKey; label: string; required: boolean }[] = [
  { key: "name", label: "상호", required: true },
  { key: "owner", label: "대표자명", required: true },
  { key: "reg_no", label: "사업자등록번호", required: true },
  { key: "sales_no", label: "통신판매업신고번호", required: true },
  { key: "address", label: "주소", required: true },
  { key: "phone", label: "전화번호", required: true },
  { key: "email", label: "이메일", required: true },
  { key: "privacy_on", label: "개인정보관리책임자", required: true },
  { key: "fax", label: "팩스", required: false },
  { key: "hours", label: "업무시간", required: false },
];

/** 의무 칸 가운데 빈(""·없음) 칸의 라벨, 표 순서. */
export function missingRequired(b: Partial<Record<BusinessKey, string>> | undefined): string[] {
  return BUSINESS.filter((f) => f.required && !b?.[f.key]).map((f) => f.label);
}
