import { describe, expect, it } from "vitest";
import { BUSINESS, missingRequired } from "./business";

describe("사업자 정보 표", () => {
  it("키와_라벨은_원문_순서이고_앞_여덟이_의무다", () => {
    expect(BUSINESS.map((f) => f.key)).toEqual(["name", "owner", "reg_no", "sales_no", "address", "phone", "email", "privacy_on", "fax", "hours"]);
    expect(BUSINESS.map((f) => f.label)).toEqual(["상호", "대표자명", "사업자등록번호", "통신판매업신고번호", "주소", "전화번호", "이메일", "개인정보관리책임자", "팩스", "업무시간"]);
    expect(BUSINESS.filter((f) => f.required).map((f) => f.key)).toEqual(["name", "owner", "reg_no", "sales_no", "address", "phone", "email", "privacy_on"]);
  });

  it("의무_여덟_가운데_빈_칸의_라벨을_표_순서로", () => {
    const full = { name: "시험 상호", owner: "대표", reg_no: "1", sales_no: "2", address: "주소", phone: "010", email: "b@ondolith.test", privacy_on: "책임자" };
    expect(missingRequired(full)).toEqual([]);
    // 팩스·업무시간은 세지 않는다
    expect(missingRequired({ ...full, fax: "", hours: "" })).toEqual([]);
    expect(missingRequired({ ...full, email: "", name: "", owner: undefined })).toEqual(["상호", "대표자명", "이메일"]);
    expect(missingRequired({})).toEqual(["상호", "대표자명", "사업자등록번호", "통신판매업신고번호", "주소", "전화번호", "이메일", "개인정보관리책임자"]);
    expect(missingRequired(undefined)).toHaveLength(8);
  });
});
