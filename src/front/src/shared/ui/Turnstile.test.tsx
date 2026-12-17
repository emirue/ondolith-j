import { act, screen, waitFor } from "@testing-library/react";
import { createRef } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { Turnstile, verified, type Human } from "./Turnstile";

const SITE_KEY = "0x-fake-site-key";
const SRC = "https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit";
const script = () => document.querySelector<HTMLScriptElement>(`script[src="${SRC}"]`);

afterEach(() => {
  vi.unstubAllGlobals();
  document.querySelectorAll("script").forEach((s) => s.remove());
  Reflect.deleteProperty(window, "turnstile");
});

function site(key: string | null) {
  return mockApi((req) => (new URL(req.url).pathname === "/api/site" ? json(200, { name: "사이트", turnstile_site_key: key }) : json(404, {})));
}

/** 가짜 Cloudflare 위젯(명시 렌더 API: render·reset·remove — Cloudflare client-side-rendering 문서). */
function fakeWidget() {
  const w = { render: vi.fn((_el: HTMLElement, _o: Record<string, unknown>) => "w1"), reset: vi.fn(), remove: vi.fn() };
  vi.stubGlobal("turnstile", w);
  return w;
}

describe("Turnstile 위젯(6-G)", () => {
  it("사이트_키가_없으면_아무것도_그리지_않고_스크립트도_싣지_않는다", async () => {
    const f = site(null);
    const handle = createRef<Human>();
    const { container } = renderWithQuery(<Turnstile handle={handle} />);
    await waitFor(() => expect(f).toHaveBeenCalled());
    await act(() => new Promise((r) => setTimeout(r, 30)));
    expect(container).toBeEmptyDOMElement();
    expect(document.querySelectorAll("script")).toHaveLength(0);
    expect(verified(handle)).toEqual({});
  });

  it("사이트_키가_있으면_명시_렌더로_그리고_받은_토큰을_본문에_싣고_다시_고치면_비운다", async () => {
    site(SITE_KEY);
    const handle = createRef<Human>();
    const { unmount } = renderWithQuery(<Turnstile handle={handle} />);
    await waitFor(() => expect(script()).not.toBeNull());
    const w = fakeWidget();
    act(() => script()!.dispatchEvent(new Event("load")));
    await waitFor(() => expect(w.render).toHaveBeenCalledTimes(1));
    const [el, options] = w.render.mock.calls[0]!;
    expect(el).toBeInstanceOf(HTMLDivElement);
    expect(options.sitekey).toBe(SITE_KEY);
    expect(verified(handle)).toEqual({});
    (options.callback as (t: string) => void)("tok-1");
    expect(verified(handle)).toEqual({ "cf-turnstile-response": "tok-1" });
    // 토큰은 1회용이다 — 제출 뒤 위젯을 새로 고치고 본문에서 뺀다
    handle.current!.reset();
    expect(w.reset).toHaveBeenCalledWith("w1");
    expect(verified(handle)).toEqual({});
    (options.callback as (t: string) => void)("tok-2");
    (options["expired-callback"] as () => void)();
    expect(verified(handle)).toEqual({});
    unmount();
    expect(w.remove).toHaveBeenCalledWith("w1");
    expect(handle.current).toBeNull();
  });

  it("스크립트를_받지_못하면_알린다", async () => {
    site(SITE_KEY);
    renderWithQuery(<Turnstile handle={createRef<Human>()} />);
    await waitFor(() => expect(script()).not.toBeNull());
    act(() => script()!.dispatchEvent(new Event("error")));
    expect(await screen.findByRole("alert")).toHaveTextContent("자동 입력 방지 확인을 불러오지 못했습니다");
  });
});
