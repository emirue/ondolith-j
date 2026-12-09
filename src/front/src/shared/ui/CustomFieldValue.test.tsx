import { cleanup, render } from "@testing-library/react";
import { afterEach, describe, expect, it } from "vitest";
import { CustomFieldValue, fieldValue } from "./CustomFieldValue";

afterEach(cleanup);

const shown = (type: string, value: unknown) => {
  cleanup();
  return render(<p data-testid="v"><CustomFieldValue type={type} value={value} /></p>).getByTestId("v");
};

describe("필드 값 표시", () => {
  it("P2C_9_값은_글자로만_그리고_url_은_linkHref_를_지난_것만_링크", () => {
    const xss = "<img src=x onerror=alert(1)>";
    for (const type of ["text", "textarea", "select", "url"]) {
      const v = shown(type, xss);
      expect(v.textContent, type).toBe(xss);
      expect(v.querySelector("img"), type).toBeNull();
      expect(v.querySelector("a"), type).toBeNull();
    }
    expect(shown("multiselect", [xss, "b"]).querySelector("img")).toBeNull();
    for (const bad of ["javascript:x", "javascript:alert(1)", "//evil.test/", "data:text/html,x"]) {
      const v = shown("url", bad);
      expect(v.querySelector("a"), bad).toBeNull();
      expect(v.textContent, bad).toBe(bad);
    }
    const link = shown("url", "https://x.test/").querySelector("a")!;
    expect(link).toHaveAttribute("href", "https://x.test/");
    expect(link).toHaveTextContent("https://x.test/");
    expect(shown("url", "/board/free").querySelector("a")).toHaveAttribute("href", "/board/free");
    // url 타입이 아니면 주소 꼴이어도 글자다
    expect(shown("text", "https://x.test/").querySelector("a")).toBeNull();
  });

  it("실제_모양으로_그린다_배열이_아닌_값에_join_하지_않고_날짜는_글자_그대로", () => {
    // 타입이 바뀐 뒤의 옛 값(해석 13): 선언된 타입이 아니라 값의 모양으로 가른다
    expect(shown("multiselect", "가").textContent).toBe("가");
    expect(shown("text", ["a", "b"]).textContent).toBe("a, b");
    expect(shown("number", 12.5).textContent).toBe("12.5");
    expect(shown("checkbox", true).textContent).toBe("예");
    expect(shown("checkbox", false).textContent).toBe("아니요");
    expect(shown("text", { a: 1 }).textContent).toBe("");
    expect(shown("text", null).textContent).toBe("");
    expect(shown("multiselect", [{ a: 1 }]).textContent).toBe("");
    // 음수 시간대에서 하루 앞이 되지 않게 Date 로 바꾸지 않는다
    expect(shown("date", "2026-02-28").textContent).toBe("2026-02-28");
  });

  it("fieldValue_는_자기_칸만_읽는다", () => {
    expect(fieldValue({}, "constructor")).toBeUndefined();
    expect(fieldValue({}, "toString")).toBeUndefined();
    expect(fieldValue(undefined, "a")).toBeUndefined();
    expect(fieldValue({ constructor: "c" }, "constructor")).toBe("c");
  });
});
