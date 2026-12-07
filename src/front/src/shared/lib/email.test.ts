import { describe, expect, it } from "vitest";
import { emailSchema } from "./email";

const messages = (v: string) => {
  const r = emailSchema.safeParse(v);
  return r.success ? null : r.error.issues.map((i) => i.message);
};

/** 서버 EmailCheckTest 의 표와 같은 값 — 프런트가 서버보다 느슨하면 서버 422 로만 알게 된다(1-E 스펙 6.12). */
const FORMAT = ["이메일 형식이 아닙니다"];
const address = (n: number) => "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(n - 207) + ".ondolith.test";

describe("공용 이메일 스키마", () => {
  it("JS trim 으로 NBSP·전각 공백·BOM 을 빼고 뺀 값을 낸다", () => {
    for (const v of [" someone@ondolith.test　", "﻿someone@ondolith.test", "　someone@ondolith.test﻿"]) {
      expect(emailSchema.parse(v), JSON.stringify(v)).toBe("someone@ondolith.test");
    }
  });

  it("칸 안의 공백은 그대로 형식 오류", () => {
    expect(messages("a b@ondolith.test")).toEqual(FORMAT);
  });

  it("254자는 통과 255자는 254자 이하", () => {
    expect(address(254)).toHaveLength(254);
    expect(messages(address(254))).toBeNull();
    expect(messages(address(255))).toEqual(["254자 이하"]);
  });

  it("서버가 거르는 값은 프런트도 거른다(제어 문자·봉투에 실을 수 없는 글자·형식)", () => {
    for (const v of [
      "a\r\nb@ondolith.test",
      "a\tb@ondolith.test",
      "a\u0000b@ondolith.test",
      "a\u0085b@ondolith.test",
      "a@ondolith.test\r\nBcc: x@ondolith.test",
      "š@ondolith.test",
      "a@š.test",
      "a b@ondolith.test",
      "a b@ondolith.test",
      "a b@ondolith.test",
      "not-an-email",
      "",
    ]) {
      expect(messages(v), JSON.stringify(v)).toEqual(FORMAT);
    }
  });

  it("서버가 받는 값은 프런트도 받는다", () => {
    for (const v of ["someone@ondolith.test", "a+b@ondolith.test"]) expect(messages(v), v).toBeNull();
  });
});
