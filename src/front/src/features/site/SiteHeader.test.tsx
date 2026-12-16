import { screen, within } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { renderWithQuery } from "@/test-api";
import { SiteHeader } from "./SiteHeader";

const header = (layout?: string) => {
  renderWithQuery(<SiteHeader name="내 사이트" layout={layout} menu={<nav aria-label="가짜 메뉴" />} user={<button>사용자</button>} />);
  return screen.getByRole("banner");
};

describe("SiteHeader", () => {
  it("bar_는_지금_모양", () => {
    const h = header("bar");
    expect(h).toHaveClass("site-header", "flex", "flex-wrap", "items-center", "justify-between", "gap-4", "p-4");
    expect(h).not.toHaveClass("flex-col");
  });

  it("centered_는_세로로_가운데", () => {
    const h = header("centered");
    expect(h).toHaveClass("site-header", "flex", "flex-col", "items-center", "text-center");
    expect(h).not.toHaveClass("justify-between");
  });

  it("모르는_값과_없는_값은_bar", () => {
    for (const v of ["left", "", "constructor", "__proto__", undefined]) {
      const h = header(v);
      expect(h, String(v)).toHaveClass("justify-between");
      expect(h, String(v)).not.toHaveClass("flex-col");
      document.body.replaceChildren();
    }
  });

  it("이름은_홈_링크이고_메뉴와_사용자_노드를_그대로_그린다", () => {
    const h = header("bar");
    expect(screen.getByRole("link", { name: "내 사이트" })).toHaveAttribute("href", "/");
    expect(h).toContainElement(screen.getByRole("navigation", { name: "가짜 메뉴" }));
    expect(h).toContainElement(screen.getByRole("button", { name: "사용자" }));
  });

  it("로고가_없으면_홈_링크는_이름_글자이고_그림이_없다", () => {
    header("bar");
    expect(screen.getByRole("link", { name: "내 사이트" })).toHaveTextContent("내 사이트");
    expect(screen.queryByRole("img")).toBeNull();
  });

  it("6I_로고가_있으면_홈_링크는_사이트_이름을_alt_로_한_로고_그림이다", () => {
    renderWithQuery(<SiteHeader name="내 사이트" logo="/api/media/p-1" layout="bar" menu={null} user={null} />);
    const link = screen.getByRole("link", { name: "내 사이트" });
    expect(link).toHaveAttribute("href", "/");
    expect(within(link).getByRole("img", { name: "내 사이트" })).toHaveAttribute("src", "/api/media/p-1");
    expect(link).toHaveTextContent(/^$/);
  });

  it("이름이_없으면_링크도_없다", () => {
    renderWithQuery(<SiteHeader name={undefined} layout="bar" menu={null} user={null} />);
    expect(screen.queryByRole("link")).toBeNull();
  });
});
