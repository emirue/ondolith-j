import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { LocationProbe, renderWithQuery } from "@/test-api";
import { themeVectors } from "@/test-vectors";
import { ThemePreview } from "./ThemePreview";

const COLORS = {
  background: "#fbfdff", foreground: "#0b1b2b", muted: "#e6eef7", "muted-foreground": "#3a4d63",
  primary: "#0b5cad", "primary-foreground": "#ffffff", border: "#b8c7d9",
};
const theme = (t: Record<string, unknown> = {}) => ({
  key: "ocean", base: "light", colors: COLORS, font: "serif", density: "compact", radius: "large",
  layout: { header: "bar", menu: "inline" }, ...t,
});
const box = () => screen.getByRole("group", { name: "테마 미리보기" });

describe("ThemePreview", () => {
  it("상자에_data_와_색_변수가_쓰이고_html_에는_없다", () => {
    renderWithQuery(<ThemePreview theme={theme()} />);
    const b = box();
    expect(b).toHaveAttribute("data-font", "serif");
    expect(b).toHaveAttribute("data-density", "compact");
    expect(b).toHaveAttribute("data-radius", "large");
    expect(b.style.getPropertyValue("--primary")).toBe("#0b5cad");
    const html = document.documentElement;
    expect(html.hasAttribute("style")).toBe(false);
    expect(Object.keys(html.dataset)).toEqual([]);
    expect(html.classList.contains("dark")).toBe(false);
  });

  it("상자_자신이_배경과_글자색을_가진다", () => {
    renderWithQuery(<ThemePreview theme={theme()} />);
    expect(box()).toHaveClass("bg-background", "text-foreground");
  });

  it("가짜_데이터를_그린다_이름_메뉴_하위_하나_단추", () => {
    renderWithQuery(<ThemePreview theme={theme()} />);
    const b = box();
    expect(b.querySelector("header")).toHaveTextContent("미리보기");
    const nav = b.querySelector("nav")!;
    expect(nav.querySelectorAll("ul > li")).toHaveLength(4);
    expect(nav.querySelectorAll("ul ul > li")).toHaveLength(1);
    expect(b.querySelector("button")).not.toBeNull();
    expect(b.querySelector("footer")).not.toBeNull();
  });

  it("어두운_base_는_상자에만_dark_를_준다", () => {
    renderWithQuery(<ThemePreview theme={theme({ base: "dark", colors: null })} />);
    expect(box()).toHaveClass("dark");
    expect(document.documentElement.classList.contains("dark")).toBe(false);
  });

  it("레이아웃_변형이_표시_부품에_반영된다", () => {
    renderWithQuery(<ThemePreview theme={theme({ layout: { header: "centered", menu: "stacked" } })} />);
    const b = box();
    expect(b.querySelector("header")).toHaveClass("flex-col", "items-center", "text-center");
    expect(b.querySelector("footer")).toHaveClass("text-center");
    expect(b.querySelector("nav > ul")).toHaveClass("flex-col");
  });

  it("정리하면_상자의_흔적이_지워진다", () => {
    const { unmount } = renderWithQuery(<ThemePreview theme={theme({ base: "dark" })} />);
    const b = box();
    expect(b.hasAttribute("style")).toBe(true);
    unmount();
    expect(b.hasAttribute("style")).toBe(false);
    expect(Object.keys(b.dataset)).toEqual([]);
    expect(b.classList.contains("dark")).toBe(false);
  });

  it("주입_값은_상자에_들어가지_않는다", () => {
    for (const v of ["#fff;}", ...themeVectors.hex.reject]) {
      const { unmount } = renderWithQuery(<ThemePreview theme={theme({ colors: { ...COLORS, primary: v } })} />);
      expect(box().style.getPropertyValue("--primary"), JSON.stringify(v)).toBe("");
      unmount();
    }
  });

  it("상자_안_링크를_눌러도_화면이_이동하지_않는다", async () => {
    renderWithQuery(<><LocationProbe /><ThemePreview theme={theme()} /></>, "/admin/themes");
    await userEvent.setup().click(box().querySelector("header a")!);
    expect(screen.getByTestId("location")).toHaveTextContent("/admin/themes");
  });
});
