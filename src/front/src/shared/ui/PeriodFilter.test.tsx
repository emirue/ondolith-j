import { fireEvent, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { PeriodFilter } from "./PeriodFilter";

afterEach(() => vi.useRealTimers());

function renderFilter(props: { from?: string; to?: string } = {}) {
  const onChange = vi.fn();
  const view = render(<PeriodFilter {...props} onChange={onChange} />);
  return { onChange, ...view };
}

const from = () => screen.getByLabelText("시작일");
const to = () => screen.getByLabelText("종료일");

describe("기간 칸(FR-712, 3-F PF-27)", () => {
  it("P3F_18_빠른_단추_셋은_브라우저_날짜로_7_30_90일_전부터_오늘까지", async () => {
    // Date 만 가짜로 — 타이머까지 바꾸면 userEvent 가 멈춘다
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(new Date(2026, 11, 13, 0, 30));
    const { onChange } = renderFilter();
    const u = userEvent.setup();
    for (const [name, start] of [["1주", "2026-12-06"], ["1개월", "2026-11-13"], ["3개월", "2026-09-14"]] as const) {
      await u.click(screen.getByRole("button", { name }));
      expect(from(), name).toHaveValue(start);
      expect(to(), name).toHaveValue("2026-12-13");
      await u.click(screen.getByRole("button", { name: "조회" }));
      expect(onChange).toHaveBeenLastCalledWith({ from: start, to: "2026-12-13" });
    }
  });

  it("P3F_18_빈_칸은_onChange_에_싣지_않는다", async () => {
    const { onChange } = renderFilter({ from: "2026-12-01", to: "2026-12-13" });
    expect(from()).toHaveValue("2026-12-01");
    expect(to()).toHaveValue("2026-12-13");
    fireEvent.change(to(), { target: { value: "" } });
    const u = userEvent.setup();
    await u.click(screen.getByRole("button", { name: "조회" }));
    expect(onChange).toHaveBeenLastCalledWith({ from: "2026-12-01" });
    fireEvent.change(from(), { target: { value: "" } });
    await u.click(screen.getByRole("button", { name: "조회" }));
    expect(onChange).toHaveBeenLastCalledWith({});
  });

  it("시작일이_종료일보다_늦으면_보내지_않고_서버와_같은_문구", async () => {
    const { onChange } = renderFilter();
    fireEvent.change(from(), { target: { value: "2026-12-14" } });
    fireEvent.change(to(), { target: { value: "2026-12-13" } });
    await userEvent.setup().click(screen.getByRole("button", { name: "조회" }));
    expect(onChange).not.toHaveBeenCalled();
    expect(from()).toHaveAccessibleDescription("시작일이 종료일보다 늦습니다");
    expect(from()).toHaveFocus();
  });

  it("밖에서_기간이_바뀌면_칸도_따른다", () => {
    const { rerender, onChange } = renderFilter({ from: "2026-12-01" });
    rerender(<PeriodFilter onChange={onChange} />);
    expect(from()).toHaveValue("");
    rerender(<PeriodFilter from="2026-11-01" to="2026-11-30" onChange={onChange} />);
    expect(from()).toHaveValue("2026-11-01");
    expect(to()).toHaveValue("2026-11-30");
  });
});
