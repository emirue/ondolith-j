import { render, screen, within } from "@testing-library/react";
import { MemoryRouter } from "react-router";
import { describe, expect, it } from "vitest";
import { Pagination } from "./Pagination";

const href = (p: number) => `/b?page=${p}`;
const draw = (page: number, lastPage: number) =>
  render(<MemoryRouter><Pagination page={page} lastPage={lastPage} href={href} /></MemoryRouter>);
const nav = () => screen.getByRole("navigation", { name: "쪽 이동" });
const numbers = () => within(nav()).getAllByRole("link").map((a) => a.textContent ?? "").filter((t) => /^\d+$/.test(t));
const range = (from: number, to: number) => Array.from({ length: to - from + 1 }, (_, i) => String(from + i));

describe("쪽 이동", () => {
  it("번호는_열_개씩_묶음이고_현재_쪽은_aria_current", () => {
    const { unmount } = draw(15, 37);
    expect(numbers()).toEqual(range(11, 20));
    const current = within(nav()).getAllByRole("link").filter((a) => a.hasAttribute("aria-current"));
    expect(current).toHaveLength(1);
    expect(current[0]).toHaveTextContent("15");
    expect(current[0]).toHaveAttribute("aria-current", "page");
    for (const [name, p] of [["처음", 1], ["이전", 14], ["다음", 16], ["마지막", 37], ["11", 11], ["20", 20]] as const) {
      expect(within(nav()).getByRole("link", { name }), name).toHaveAttribute("href", href(p));
    }
    unmount();
    // 묶음 경계: 10 은 1~10, 11 은 11~20
    draw(10, 37);
    expect(numbers()).toEqual(range(1, 10));
  });

  it("첫_쪽과_마지막_쪽에서는_닿을_수_없는_단추를_그리지_않는다", () => {
    const { unmount } = draw(1, 37);
    expect(within(nav()).queryByRole("link", { name: "처음" })).toBeNull();
    expect(within(nav()).queryByRole("link", { name: "이전" })).toBeNull();
    expect(within(nav()).getByRole("link", { name: "다음" })).toHaveAttribute("href", href(2));
    expect(within(nav()).getByRole("link", { name: "마지막" })).toHaveAttribute("href", href(37));
    unmount();
    draw(37, 37);
    expect(numbers()).toEqual(range(31, 37));
    expect(within(nav()).getByRole("link", { name: "처음" })).toHaveAttribute("href", href(1));
    expect(within(nav()).getByRole("link", { name: "이전" })).toHaveAttribute("href", href(36));
    expect(within(nav()).queryByRole("link", { name: "다음" })).toBeNull();
    expect(within(nav()).queryByRole("link", { name: "마지막" })).toBeNull();
  });

  it("한_쪽뿐이면_쪽_이동이_없다", () => {
    draw(1, 1);
    expect(screen.queryByRole("navigation")).toBeNull();
  });

  it("목록은_줄바꿈된다", () => {
    // 2-A2 CI 교훈: Linux 글꼴의 320px 에서 넘친다. macOS 글꼴은 가리므로 클래스로 고정한다
    draw(15, 37);
    expect(within(nav()).getByRole("list")).toHaveClass("flex", "flex-wrap");
  });
});
