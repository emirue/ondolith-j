import { render, screen } from "@testing-library/react";
import { createRef } from "react";
import { describe, expect, it } from "vitest";
import { Honeypot, trapped } from "./Honeypot";

describe("숨은 칸(6-C)", () => {
  it("화면_밖_클래스이고_탭_순서와_보조기기_밖이며_자동_완성을_끄고_style_속성이_없다", () => {
    const ref = createRef<HTMLInputElement>();
    const { container } = render(
      <>
        <input aria-label="보이는 칸" />
        <Honeypot inputRef={ref} />
      </>,
    );
    const input = container.querySelector<HTMLInputElement>('input[name="website-url"]')!;
    expect(input).toBe(ref.current);
    expect(input).toHaveAttribute("type", "text");
    expect(input).toHaveAttribute("tabindex", "-1");
    expect(input).toHaveAttribute("autocomplete", "off");
    // display:none 이 아니라 화면 밖 위치(jsdom 은 Tailwind 를 적용하지 않아 클래스로 본다)
    expect(input.closest('[aria-hidden="true"]')).toHaveClass("absolute", "-left-[10000px]", "h-px", "w-px", "overflow-hidden");
    expect(container.querySelector("[style]")).toBeNull();
    // 보조기기 나무에 없다 — 보이는 칸 하나만 textbox 다
    expect(screen.getAllByRole("textbox")).toEqual([screen.getByLabelText("보이는 칸")]);
  });

  it("비면_본문에_싣지_않고_채우면_website_url_로_싣는다", () => {
    const ref = createRef<HTMLInputElement>();
    render(<Honeypot inputRef={ref} />);
    expect(trapped(ref)).toEqual({});
    ref.current!.value = "x";
    expect(trapped(ref)).toEqual({ "website-url": "x" });
  });
});
