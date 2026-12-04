import { render, screen } from "@testing-library/react";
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

  it("이름이_없으면_p_가_없다", () => {
    expect(footer("bar", undefined).querySelectorAll("p")).toHaveLength(0);
  });
});
