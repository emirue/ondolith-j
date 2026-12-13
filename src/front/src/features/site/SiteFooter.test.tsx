import { render, screen } from "@testing-library/react";
import { MemoryRouter } from "react-router";
import { describe, expect, it } from "vitest";
import { SiteFooter } from "./SiteFooter";

const footer = (layout?: string, name?: string) => {
  render(<SiteFooter name={name} layout={layout} />);
  return screen.getByRole("contentinfo");
};

describe("SiteFooter", () => {
  it("bar_는_지금_모양이고_이름은_글자", () => {
    const f = footer("bar", "내 사이트");
    expect(f).toHaveClass("site-footer", "p-4");
    expect(f).not.toHaveClass("text-center");
    expect(f.querySelector("p")?.textContent).toBe("내 사이트");
  });

  it("centered_는_가운데", () => {
    expect(footer("centered", "x")).toHaveClass("site-footer", "text-center");
  });

  it("모르는_값과_없는_값은_bar", () => {
    for (const v of ["left", "", "constructor", undefined]) {
      expect(footer(v), String(v)).not.toHaveClass("text-center");
      document.body.replaceChildren();
    }
  });

  it("P3A1_11_값이_있는_칸만_원문_순서로_글자로_그리고_모두_비면_dl_이_없다", () => {
    const evil = "<img src=x onerror=alert(1)>";
    render(<SiteFooter name="내 사이트" business={{ hours: "9-18", email: "b@ondolith.test", name: evil, owner: "", phone: "010-0000-0000" }} />);
    const dl = screen.getByRole("contentinfo").querySelector("dl")!;
    expect(dl).toHaveClass("site-business");
    expect([...dl.children].map((e) => [e.tagName, e.textContent])).toEqual([
      ["DT", "상호"], ["DD", evil],
      ["DT", "전화번호"], ["DD", "010-0000-0000"],
      ["DT", "이메일"], ["DD", "b@ondolith.test"],
      ["DT", "업무시간"], ["DD", "9-18"],
    ]);
    expect(document.querySelector("img")).toBeNull();
    expect(document.querySelector("a")).toBeNull();
    document.body.replaceChildren();
    for (const business of [{ name: "", owner: "", email: "" }, {}, undefined]) {
      render(<SiteFooter name="내 사이트" business={business} />);
      expect(screen.getByRole("contentinfo").querySelector("dl"), JSON.stringify(business)).toBeNull();
      document.body.replaceChildren();
    }
  });

  it("P3F_18_shop_이면_비회원_주문_조회_링크", () => {
    render(<MemoryRouter><SiteFooter name="내 가게" shop /></MemoryRouter>);
    expect(screen.getByRole("link", { name: "비회원 주문 조회" })).toHaveAttribute("href", "/orders/guest");
  });

  it("P3F_18_cms_면_링크가_없다", () => {
    for (const shop of [false, undefined]) {
      render(<MemoryRouter><SiteFooter name="내 사이트" shop={shop} /></MemoryRouter>);
      expect(screen.queryByRole("link"), String(shop)).toBeNull();
      document.body.replaceChildren();
    }
  });

  it("이름이_없으면_p_가_없다", () => {
    expect(footer("bar", undefined).querySelectorAll("p")).toHaveLength(0);
  });
});
