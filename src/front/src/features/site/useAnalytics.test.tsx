import { act, waitFor } from "@testing-library/react";
import { useNavigate } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { useAnalytics } from "./useAnalytics";

const ID = "G-TEST1";
const SRC = `https://www.googletagmanager.com/gtag/js?id=${ID}`;
const OFF = `ga-disable-${ID}`;

afterEach(() => {
  vi.unstubAllGlobals();
  document.head.querySelectorAll("script").forEach((s) => s.remove());
  for (const k of ["dataLayer", "gtag", OFF]) Reflect.deleteProperty(window, k);
});

let go: (to: string) => void;
function Probe() {
  useAnalytics();
  go = useNavigate();
  return null;
}

function renderAt(route: string, site: Record<string, unknown>) {
  const f = mockApi((req) => (new URL(req.url).pathname === "/api/site" ? json(200, site) : json(404, {})));
  renderWithQuery(<Probe />, route);
  return f;
}

const scripts = () => document.head.querySelectorAll(`script[src^="https://www.googletagmanager.com/"]`);
/** dataLayer 의 항목은 gtag 의 arguments 다 — 배열로 본다 */
const layer = () => ((Reflect.get(window, "dataLayer") as IArguments[] | undefined) ?? []).map((a) => Array.from(a));
const views = () => layer().filter((a) => a[0] === "event" && a[1] === "page_view").map((a) => (a[2] as { page_location: string }).page_location);
const settle = () => act(() => new Promise((r) => setTimeout(r, 30)));
const at = (path: string) => `${location.origin}${path}`;

describe("GA4(6-G, FR-714)", () => {
  it("측정_ID_가_없으면_스크립트도_dataLayer_도_없다", async () => {
    const f = renderAt("/", { name: "사이트", ga4_id: null });
    await waitFor(() => expect(f).toHaveBeenCalled());
    await settle();
    expect(scripts()).toHaveLength(0);
    expect(Reflect.get(window, "dataLayer")).toBeUndefined();
    expect(Reflect.get(window, "gtag")).toBeUndefined();
  });

  it("공개_화면에서만_한_번_싣고_자동_page_view_없이_경로만_보낸다", async () => {
    renderAt("/board/free?q=secret#frag", { name: "사이트", ga4_id: ID });
    await waitFor(() => expect(scripts()).toHaveLength(1));
    expect(scripts()[0]).toHaveAttribute("src", SRC);
    const first = layer();
    expect(first[0]![0]).toBe("js");
    expect(first[1]).toEqual(["config", ID, { send_page_view: false }]);
    expect(first[2]).toEqual(["set", { page_location: at("/board/free") }]);
    expect(views()).toEqual([at("/board/free")]);
    expect(Reflect.get(window, OFF)).toBe(false);
    act(() => go("/checkout/success?paymentKey=fake-key&orderId=1"));
    await waitFor(() => expect(views()).toEqual([at("/board/free"), at("/checkout/success")]));
    expect(scripts()).toHaveLength(1);
    expect(JSON.stringify(layer())).not.toMatch(/secret|frag|paymentKey|fake-key/);
  });

  it("관리자_내_정보_계정_토큰_화면이면_싣지_않고_이미_실렸으면_끈다", async () => {
    renderAt("/me", { name: "사이트", ga4_id: ID });
    await waitFor(() => expect(Reflect.get(window, OFF)).toBe(true));
    await settle();
    expect(scripts()).toHaveLength(0);
    act(() => go("/meetup"));
    await waitFor(() => expect(views()).toEqual([at("/meetup")]));
    expect(Reflect.get(window, OFF)).toBe(false);
    // 라우터는 대소문자를 가리지 않고 퍼센트 부호를 풀어 맞춘다 — 같은 화면이면 같이 막는다
    for (const blocked of ["/admin", "/admin/settings", "/Admin/users", "/me/password", "/m%65/connections", "/password/new", "/verify", "/verify/"]) {
      act(() => go(blocked));
      await waitFor(() => expect(Reflect.get(window, OFF)).toBe(true));
    }
    expect(views()).toEqual([at("/meetup")]);
    act(() => go("/password/reset"));
    await waitFor(() => expect(views()).toEqual([at("/meetup"), at("/password/reset")]));
    expect(Reflect.get(window, OFF)).toBe(false);
  });
});
