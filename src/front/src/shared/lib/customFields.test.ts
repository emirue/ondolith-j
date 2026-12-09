import { describe, expect, it } from "vitest";
import { customFieldsSchema, errorSlot, initialValues, toPayload, type FieldDef } from "./customFields";

const def = (key: string, type: string, over: Partial<FieldDef> = {}): FieldDef => ({ key, label: key, type, required: false, show_in_list: false, options: [], ...over });

describe("커스텀 필드 폼 값", () => {
  it("처음_값은_지금_타입과_맞는_값만이고_나머지는_빈_칸", () => {
    const defs = [
      def("t", "text"), def("a", "textarea"), def("n", "number"), def("s", "select", { options: ["빨강", "파랑"] }),
      def("c", "checkbox"), def("m", "multiselect", { options: ["가", "나"] }), def("d", "date"), def("u", "url"),
    ];
    // 맞는 값
    expect(initialValues(defs, { t: "글", a: "줄\n둘", n: 12, s: "파랑", c: true, m: ["나"], d: "2026-02-28", u: "https://x.test/" })).toEqual({
      f0: "글", f1: "줄\n둘", f2: "12", f3: "파랑", f4: true, f5: ["나"], f6: "2026-02-28", f7: "https://x.test/",
    });
    // 맞지 않는 옛 값(해석 12) — 선택지에서 빠진 값, text 였다가 number 가 된 "abc", 배열이 아닌 multiselect, 글자 checkbox
    expect(initialValues(defs, { t: 1, a: ["x"], n: "abc", s: "노랑", c: "true", m: "가", d: 20260228, u: false })).toEqual({
      f0: "", f1: "", f2: "", f3: "", f4: false, f5: [], f6: "", f7: "",
    });
    expect(initialValues([def("m", "multiselect", { options: ["가"] })], { m: ["가", "다"] })).toEqual({ f0: [] });
    // 없는 글(쓰기)
    expect(initialValues(defs)).toEqual({ f0: "", f1: "", f2: "", f3: "", f4: false, f5: [], f6: "", f7: "" });
    // 프로토타입 이름의 키는 자기 칸만 읽는다 — {}["constructor"] 는 Object 함수다
    expect(initialValues([def("constructor", "text"), def("prototype", "text"), def("constructor", "checkbox")], {})).toEqual({ f0: "", f1: "", f2: false });
  });

  it("보내는_값은_고친_칸만이고_빈_값은_null_수는_수", () => {
    const defs = [def("site", "url"), def("n", "number"), def("tags", "multiselect", { options: ["가", "나"] }), def("ok", "checkbox"), def("t", "text")];
    const initial = { f0: "https://x.test/", f1: "", f2: ["가"], f3: false, f4: "그대로" };
    expect(toPayload(defs, { ...initial }, initial)).toEqual({});
    expect(toPayload(defs, { ...initial, f0: "", f1: "12", f2: [], f3: true }, initial)).toEqual({ site: null, n: 12, tags: null, ok: true });
    // 순서만 바뀐 배열은 고친 것이 아니다
    expect(toPayload(defs, { ...initial, f2: ["나", "가"] }, { ...initial, f2: ["가", "나"] })).toEqual({});
    expect(toPayload(defs, { ...initial, f2: ["나"] }, initial)).toEqual({ tags: ["나"] });
    expect(toPayload(defs, { ...initial, f4: "" }, initial)).toEqual({ t: null });
  });

  it("스키마는_필수와_수_꼴만_본다", () => {
    const defs = [
      def("t", "text", { required: true }), def("n", "number"), def("c", "checkbox", { required: true }),
      def("m", "multiselect", { required: true, options: ["가"] }), def("u", "url"), def("r", "number", { required: true }),
    ];
    const schema = customFieldsSchema(defs);
    const errors = (v: unknown) => {
      const r = schema.safeParse(v);
      return r.success ? {} : Object.fromEntries(r.error.issues.map((i) => [i.path.join("."), i.message]));
    };
    // 서버처럼 앞뒤 공백을 뗀 뒤 비면 필수 위반. false·빈 배열도 비었다
    expect(errors({ f0: "   ", f1: "", f2: false, f3: [], f4: "", f5: "" })).toEqual({
      f0: "입력해 주세요", f2: "입력해 주세요", f3: "입력해 주세요", f5: "입력해 주세요",
    });
    // 비지 않은 수는 유한해야 한다. 주소 꼴은 서버가 본다
    expect(errors({ f0: "글", f1: "1e400", f2: true, f3: ["가"], f4: "javascript:x", f5: "abc" })).toEqual({ f1: "올바른 값이 아닙니다", f5: "올바른 값이 아닙니다" });
    expect(errors({ f0: "글", f1: "-1.5", f2: true, f3: ["가"], f4: "", f5: "0" })).toEqual({});
  });

  it("서버_오류_키는_정의_순번으로_짝이_없으면_null", () => {
    const defs = [def("color", "text"), def("constructor", "text")];
    expect(errorSlot(defs, "custom_fields.color")).toBe(0);
    expect(errorSlot(defs, "custom_fields.constructor")).toBe(1);
    expect(errorSlot(defs, "custom_fields.gone")).toBeNull();
    expect(errorSlot(defs, "custom_fields")).toBeNull();
    expect(errorSlot(defs, "title")).toBeNull();
  });
});
