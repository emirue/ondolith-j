import { readFileSync } from "node:fs";
import { cleanup, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useForm, type UseFormReturn } from "react-hook-form";
import { afterEach, describe, expect, it } from "vitest";
import { initialValues, toPayload, type FieldDef, type FieldValue } from "@/shared/lib/customFields";
import { CustomFieldsForm } from "./CustomFieldsForm";

afterEach(cleanup);

type Values = { cf: Record<string, FieldValue> };
const def = (key: string, type: string, over: Partial<FieldDef> = {}): FieldDef => ({ key, label: key, type, required: false, show_in_list: false, options: [], ...over });

let form: UseFormReturn<Values>;
function Harness({ defs, errors = {}, changed }: { defs: FieldDef[]; errors?: Record<string, string>; changed?: string }) {
  form = useForm<Values>({ defaultValues: { cf: initialValues(defs) } });
  return <CustomFieldsForm defs={defs} form={form} errors={errors} changed={changed} />;
}

describe("동적 폼", () => {
  it("타입_여덟을_제_입력으로_그리고_필수는_글자로_표시", () => {
    render(<Harness defs={[
      def("t", "text", { label: "한줄", required: true }), def("a", "textarea", { label: "여러줄" }), def("n", "number", { label: "수" }),
      def("s", "select", { label: "고르기", options: ["빨강", "파랑"] }), def("c", "checkbox", { label: "동의" }),
      def("m", "multiselect", { label: "여럿", options: ["가", "나"] }), def("d", "date", { label: "날" }), def("u", "url", { label: "주소" }),
    ]} />);
    expect(screen.getByLabelText("한줄 (필수)")).toHaveAttribute("type", "text");
    expect(screen.getByText("한줄 (필수)")).toHaveTextContent(/^한줄 \(필수\)$/);
    expect(screen.getByLabelText("여러줄").tagName).toBe("TEXTAREA");
    expect(screen.getByRole("spinbutton", { name: "수" })).toHaveAttribute("type", "number");
    const select = screen.getByRole("combobox", { name: "고르기" });
    expect(within(select).getAllByRole("option").map((o) => [o.textContent, (o as HTMLOptionElement).value])).toEqual([["선택 안 함", ""], ["빨강", "빨강"], ["파랑", "파랑"]]);
    expect(screen.getByRole("checkbox", { name: "동의" })).not.toBeChecked();
    const group = screen.getByRole("group", { name: "여럿" });
    expect(within(group).getAllByRole("checkbox").map((c) => (c as HTMLInputElement).value)).toEqual(["가", "나"]);
    expect(screen.getByLabelText("날")).toHaveAttribute("type", "date");
    expect(screen.getByRole("textbox", { name: "주소" })).toHaveAttribute("type", "url");
    // 순번 id — 키를 id 로 쓰지 않는다(해석 10)
    expect(screen.getByLabelText("한줄 (필수)")).toHaveAttribute("id", "cf-0");
  });

  it("선택지가_하나인_여러_개_고르기도_배열이다", async () => {
    const defs = [def("m", "multiselect", { options: ["가"] })];
    render(<Harness defs={defs} />);
    await userEvent.setup().click(screen.getByRole("checkbox", { name: "가" }));
    expect(form.getValues().cf).toEqual({ f0: ["가"] });
  });

  it("키가_constructor_prototype_secret_인_필드도_채워지고_오류가_제_칸에_붙는다", async () => {
    // RHF 7.92 는 경로 마디 constructor·prototype 을 버리고, 키 secret 을 id 로 쓰면 비밀글 칸과 부딪힌다 — 이름·id 는 순번이다
    const defs = [def("constructor", "text", { required: true }), def("prototype", "text"), def("secret", "text")];
    render(<Harness defs={defs} errors={{ "custom_fields.secret": "올바른 값이 아닙니다" }} />);
    const u = userEvent.setup();
    await u.type(screen.getByLabelText("constructor (필수)"), "a");
    await u.type(screen.getByLabelText("prototype"), "b");
    await u.type(screen.getByLabelText("secret"), "c");
    expect(toPayload(defs, form.getValues().cf, initialValues(defs))).toEqual({ constructor: "a", prototype: "b", secret: "c" });
    const secret = screen.getByLabelText("secret");
    expect(secret).toHaveAccessibleDescription("올바른 값이 아닙니다");
    expect(secret).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByLabelText("prototype")).not.toHaveAttribute("aria-invalid");
    expect(document.getElementById("secret")).toBeNull();
  });

  it("짝_없는_서버_오류는_머리_줄_글자로_보인다", () => {
    // 폼을 연 사이 필드가 지워졌다 — 오류 키가 폼에 없어도 말없이 지나가지 않는다(Review Focus 5). 정의가 없어도 그린다
    const { rerender } = render(<Harness defs={[]} errors={{ "custom_fields.gone": "알 수 없는 항목입니다" }} />);
    expect(document.getElementById("cf-error")).toHaveTextContent(/^게시판 항목이 바뀌었습니다\. 새로 고침하세요$/);
    expect(document.getElementById("cf-error")).toHaveAttribute("tabindex", "-1");
    rerender(<Harness defs={[]} errors={{ custom_fields: "16,384바이트 이하" }} />);
    expect(document.getElementById("cf-error")).toHaveTextContent(/^16,384바이트 이하$/);
    // 짝이 있는 키는 칸 옆이고 머리 줄이 없다
    cleanup();
    render(<Harness defs={[def("color", "text")]} errors={{ "custom_fields.color": "올바른 값이 아닙니다" }} />);
    expect(document.getElementById("cf-error")).toBeNull();
    expect(screen.getByLabelText("color")).toHaveAccessibleDescription("올바른 값이 아닙니다");
  });

  it("라벨과_선택지는_줄바꿈된다", () => {
    // 2-A2 CI 교훈: Linux 320px 에서 공백 없는 긴 라벨·선택지가 넘치지 않게
    render(<Harness defs={[def("t", "text", { label: "긴라벨" }), def("s", "select", { label: "고르기", options: ["하나"] }), def("m", "multiselect", { label: "여럿", options: ["가", "나"] })]} />);
    expect(screen.getByText("긴라벨")).toHaveClass("[overflow-wrap:anywhere]");
    expect(screen.getByRole("combobox", { name: "고르기" })).toHaveClass("w-full");
    const group = screen.getByRole("group", { name: "여럿" });
    expect(group.querySelector("legend")).toHaveClass("[overflow-wrap:anywhere]");
    expect(within(group).getByRole("checkbox", { name: "가" }).parentElement!.parentElement).toHaveClass("flex", "flex-wrap");
    expect(within(group).getByRole("checkbox", { name: "가" }).parentElement).toHaveClass("[overflow-wrap:anywhere]");
  });

  it("머리_줄_문구는_changed_로_바꿀_수_있고_없으면_게시판_문구", () => {
    const { rerender } = render(<Harness defs={[]} errors={{ "custom_fields.gone": "알 수 없는 항목입니다" }} changed="회원 항목이 바뀌었습니다. 새로 고침하세요" />);
    expect(document.getElementById("cf-error")).toHaveTextContent(/^회원 항목이 바뀌었습니다\. 새로 고침하세요$/);
    rerender(<Harness defs={[]} errors={{ "custom_fields.gone": "알 수 없는 항목입니다" }} />);
    expect(document.getElementById("cf-error")).toHaveTextContent(/^게시판 항목이 바뀌었습니다\. 새로 고침하세요$/);
    // 칸 하나를 가리키지 않는 서버 문구는 changed 와 상관없이 그대로다
    rerender(<Harness defs={[]} errors={{ custom_fields: "16,384바이트 이하" }} changed="회원 항목이 바뀌었습니다. 새로 고침하세요" />);
    expect(document.getElementById("cf-error")).toHaveTextContent(/^16,384바이트 이하$/);
  });

  it("P2G_8_가입과_내_정보는_같은_부품을_쓰고_타입_분기를_새로_만들지_않는다", () => {
    // 2-G 스펙 P2G-8 — 동적 폼은 2-C 부품 하나다. 값 표시도 2-C 부품이고 HTML 로 넣지 않는다
    for (const f of ["src/features/account/SignupPage.tsx", "src/features/auth/MePage.tsx"]) {
      const src = readFileSync(f, "utf-8");
      expect(src, f).toMatch(/from\s+["']@\/shared\/ui\/CustomFieldsForm["']/);
      expect(src, f).toMatch(/from\s+["']@\/shared\/lib\/customFields["']/);
      expect(src, f).not.toMatch(/case\s+["']multiselect["']/);
      expect(src, f).not.toMatch(/case\s+["']checkbox["']/);
      expect(src, f).not.toMatch(/type=["']checkbox["']/);
    }
    const detail = readFileSync("src/features/admin/UserDetailPage.tsx", "utf-8");
    expect(detail).toMatch(/from\s+["']@\/shared\/ui\/CustomFieldValue["']/);
    expect(detail).not.toMatch(/dangerouslySetInnerHTML/);
  });
});
