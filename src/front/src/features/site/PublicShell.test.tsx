import { useQueryClient } from "@tanstack/react-query";
import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { HomePage } from "@/features/home/HomePage";
import { PageView } from "@/features/page/PageView";
import { NotFound } from "@/shared/ui/NotFound";
import { json, LocationProbe, mockApi, renderWithQuery } from "@/test-api";
import { PublicShell } from "./PublicShell";
import type { ReactNode } from "react";
import { Route, Routes } from "react-router";

afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

function renderShell(route: string, extra?: ReactNode) {
  return renderWithQuery(
    <>
      {extra}
      <Routes>
        <Route element={<PublicShell />}>
          <Route path="/" element={<HomePage />} />
          <Route path="/login" element={<h1>로그인</h1>} />
          <Route path="/:slug" element={<PageView />} />
          <Route path="*" element={<NotFound />} />
        </Route>
      </Routes>
    </>,
    route,
  );
}

const ok = (req: Request) => {
  const { pathname } = new URL(req.url);
  if (pathname === "/api/site") return json(200, { name: "내 사이트", type: "cms" });
  if (pathname === "/api/menus") return json(200, { items: [{ title: "소개", url: "/about", children: [] }] });
  if (pathname === "/api/me") return json(200, { user: null, can: {} });
  if (pathname === "/api/pages/about") return json(200, { slug: "about", title: "소개", body_html: "<p>a</p>" });
  return json(404, { status: 404, detail: "x" });
};

describe("PublicShell", () => {
  it("공개_화면마다_사이트_메뉴와_바닥글이_있다", async () => {
    for (const route of ["/", "/login", "/about", "/없는/주소"]) {
      mockApi(ok);
      const { unmount } = renderShell(route);
      expect(await screen.findByRole("navigation", { name: "사이트 메뉴" }), route).toBeInTheDocument();
      expect(screen.getByRole("contentinfo"), route).toBeInTheDocument();
      unmount();
    }
  });

  it("공개_머리글의_회원가입_링크는_signup_open_이_true_일_때만", async () => {
    for (const [site, shows] of [[{ name: "내 사이트", signup_open: true }, true], [{ name: "내 사이트", signup_open: false }, false], [{ name: "내 사이트" }, false]] as const) {
      mockApi((req) => (new URL(req.url).pathname === "/api/site" ? json(200, site) : ok(req)));
      const { unmount } = renderShell("/login");
      const header = await screen.findByRole("banner");
      expect(await within(header).findByRole("link", { name: "로그인" })).toHaveAttribute("href", "/login");
      if (shows) expect(await within(header).findByRole("link", { name: "회원가입" })).toHaveAttribute("href", "/signup");
      else {
        await act(() => new Promise((r) => setTimeout(r, 30)));
        expect(within(header).queryByRole("link", { name: "회원가입" })).toBeNull();
      }
      unmount();
    }
  });

  it("로그인했으면_머리글에_내_정보_링크와_로그아웃", async () => {
    mockApi((req) =>
      new URL(req.url).pathname === "/api/me" ? json(200, { user: { email: "u@ondolith.test", display_name: "이름" }, can: {} }) : ok(req),
    );
    renderShell("/login");
    const header = await screen.findByRole("banner");
    expect(await within(header).findByRole("link", { name: "내 정보" })).toHaveAttribute("href", "/me");
    expect(within(header).getByRole("button", { name: "로그아웃" })).toBeInTheDocument();
  });

  it("관리자_접근_권한이_있으면_머리글에_관리자_링크가_보인다", async () => {
    mockApi((req) =>
      new URL(req.url).pathname === "/api/me" ? json(200, { user: { email: "a@ondolith.test", display_name: "관리" }, can: { "admin.access": true } }) : ok(req),
    );
    renderShell("/login");
    const header = await screen.findByRole("banner");
    expect(await within(header).findByRole("link", { name: "관리자" })).toHaveAttribute("href", "/admin");
  });

  it("관리자_접근_권한이_없는_회원과_익명에게는_관리자_링크가_없다", async () => {
    mockApi((req) =>
      new URL(req.url).pathname === "/api/me" ? json(200, { user: { email: "u@ondolith.test", display_name: "이름" }, can: { "admin.access": false } }) : ok(req),
    );
    renderShell("/login");
    const header = await screen.findByRole("banner");
    await within(header).findByRole("link", { name: "내 정보" });
    expect(within(header).queryByRole("link", { name: "관리자" })).toBeNull();
  });

  it("로그아웃하면_머리글_메뉴에서_앞_사람의_게시판_링크가_사라진다", async () => {
    // 해석 16·Review Focus 1: 공개 메뉴는 요청자마다 다르다(BQ7) — 같은 탭의 다음 방문자에게 앞 사람의 링크 제목이 남지 않는다
    let signedIn = true;
    mockApi((req) => {
      const { pathname } = new URL(req.url);
      if (pathname === "/api/auth/logout") {
        signedIn = false;
        return new Response(null, { status: 204 });
      }
      if (pathname === "/api/me") return json(200, signedIn ? { user: { email: "u@ondolith.test", display_name: "이름" }, can: {} } : { user: null, can: {} });
      if (pathname === "/api/menus") return json(200, { items: signedIn ? [{ title: "편집자 전용", url: "/board/priv", children: [] }] : [] });
      return ok(req);
    });
    renderShell("/login");
    expect(await screen.findByText("편집자 전용")).toBeInTheDocument();
    fireEvent.click(await within(await screen.findByRole("banner")).findByRole("button", { name: "로그아웃" }));
    await waitFor(() => expect(screen.queryByText("편집자 전용")).toBeNull());
  });

  it("로그아웃하면_게시판_캐시가_지워진다", async () => {
    // 해석 19·Review Focus 1: 편집자가 본 비공개 게시판·비밀글 제목이 같은 탭의 다음 방문자에게 캐시로 남지 않는다
    let client!: ReturnType<typeof useQueryClient>;
    function Probe() {
      client = useQueryClient();
      return null;
    }
    mockApi((req) => {
      const { pathname } = new URL(req.url);
      if (pathname === "/api/auth/logout") return new Response(null, { status: 204 });
      if (pathname === "/api/me") return json(200, { user: { email: "u@ondolith.test", display_name: "이름" }, can: {} });
      return ok(req);
    });
    renderShell("/login", <Probe />);
    client.setQueryData(["boards", "priv"], { slug: "priv", name: "편집자 전용" });
    client.setQueryData(["boards", "priv", "post", "x"], { title: "비밀 제목" });
    fireEvent.click(await within(await screen.findByRole("banner")).findByRole("button", { name: "로그아웃" }));
    await waitFor(() => expect(client.getQueryData(["boards", "priv"])).toBeUndefined());
    expect(client.getQueryData(["boards", "priv", "post", "x"])).toBeUndefined();
  });

  it("사이트_이름_링크는_슬래시", async () => {
    mockApi(ok);
    renderShell("/login");
    expect(await within(await screen.findByRole("banner")).findByRole("link", { name: "내 사이트" })).toHaveAttribute("href", "/");
  });

  it("6I_사이트_정보에_로고가_있으면_머리글_홈_링크가_로고_그림이다", async () => {
    mockApi((req) => (new URL(req.url).pathname === "/api/site" ? json(200, { name: "내 사이트", type: "cms", logo: "/api/media/p-1", favicon: null }) : ok(req)));
    renderShell("/login");
    const link = await within(await screen.findByRole("banner")).findByRole("link", { name: "내 사이트" });
    expect(within(link).getByRole("img", { name: "내 사이트" })).toHaveAttribute("src", "/api/media/p-1");
  });

  it("바닥글_p_에_사이트_이름이_글자로_있다", async () => {
    mockApi(ok);
    renderShell("/login");
    const footer = await screen.findByRole("contentinfo");
    await waitFor(() => expect(footer.querySelectorAll("p")).toHaveLength(1));
    expect(footer.querySelector("p")?.textContent).toBe("내 사이트");
  });

  it("사이트_정보가_실패하면_바닥글에_빈_p_가_없다", async () => {
    const f = mockApi((req) => (new URL(req.url).pathname === "/api/site" ? json(500, { status: 500 }) : ok(req)));
    renderShell("/login");
    const footer = await screen.findByRole("contentinfo");
    await waitFor(() => expect(f.mock.calls.some(([r]) => new URL(r.url).pathname === "/api/site")).toBe(true));
    await new Promise((r) => setTimeout(r, 20));
    expect(footer.querySelectorAll("p")).toHaveLength(0);
  });

  it("P3A1_11_유형이_cms_여도_사업자_줄을_그리고_site_실패면_그리지_않는다", async () => {
    mockApi((req) => (new URL(req.url).pathname === "/api/site" ? json(200, { name: "내 사이트", type: "cms", business: { name: "시험 상호", owner: "" } }) : ok(req)));
    const { unmount } = renderShell("/login");
    const footer = await screen.findByRole("contentinfo");
    await waitFor(() => expect(footer.querySelector("dl")?.textContent).toBe("상호시험 상호"));
    unmount();
    const f = mockApi((req) => (new URL(req.url).pathname === "/api/site" ? json(500, { status: 500 }) : ok(req)));
    renderShell("/login");
    const failed = await screen.findByRole("contentinfo");
    await waitFor(() => expect(f.mock.calls.some(([r]) => new URL(r.url).pathname === "/api/site")).toBe(true));
    await new Promise((r) => setTimeout(r, 20));
    expect(failed.querySelector("dl")).toBeNull();
  });

  it("P3F_18_바닥글의_비회원_주문_조회_링크는_shop_사이트에만", async () => {
    mockApi((req) => (new URL(req.url).pathname === "/api/site" ? json(200, { name: "내 가게", type: "shop" }) : ok(req)));
    const { unmount } = renderShell("/login");
    expect(await within(await screen.findByRole("contentinfo")).findByRole("link", { name: "비회원 주문 조회" })).toHaveAttribute("href", "/orders/guest");
    unmount();
    mockApi(ok);
    renderShell("/login");
    const footer = await screen.findByRole("contentinfo");
    await waitFor(() => expect(footer.querySelector("p")?.textContent).toBe("내 사이트"));
    expect(within(footer).queryByRole("link")).toBeNull();
  });

  it("사이트_정보를_기다리는_동안에도_바닥글에_p_가_없다", async () => {
    mockApi((req) => (new URL(req.url).pathname === "/api/site" ? new Promise<Response>(() => {}) : ok(req)));
    renderShell("/login");
    const footer = await screen.findByRole("contentinfo");
    await screen.findByRole("navigation", { name: "사이트 메뉴" });
    expect(footer.querySelectorAll("p")).toHaveLength(0);
  });

  it("형식이_틀린_주소에서_요청은_site_menus_me_뿐", async () => {
    // 스펙 13.3 은 site·menus 만 적었다 — 머리글의 UserMenu 가 me 를 부르는 것은 1-C 이전부터다(Ruling 후보)
    const f = mockApi(ok);
    renderShell("/Bad_Slug");
    expect(await screen.findByRole("heading", { name: "찾을 수 없습니다" })).toBeInTheDocument();
    await screen.findByRole("navigation", { name: "사이트 메뉴" });
    const paths = new Set(f.mock.calls.map(([r]) => new URL(r.url).pathname));
    expect([...paths].sort()).toEqual(["/api/me", "/api/menus", "/api/site"]);
  });

  it("메뉴_응답을_기다리는_동안에도_본문_h1_이_보이고_초점이_h1_에_있다", async () => {
    let release!: () => void;
    const gate = new Promise<void>((r) => (release = r));
    mockApi(async (req) => {
      if (new URL(req.url).pathname === "/api/menus") await gate;
      return ok(req);
    });
    renderShell("/");
    const h1 = await screen.findByRole("heading", { level: 1, name: "내 사이트" });
    await waitFor(() => expect(h1).toHaveFocus());
    expect(screen.queryByRole("navigation")).toBeNull();
    await act(async () => release());
    await screen.findByRole("navigation", { name: "사이트 메뉴" });
    expect(h1).toHaveFocus();
  });
});

const COLORS = {
  background: "#fbfdff", foreground: "#0b1b2b", muted: "#e6eef7", "muted-foreground": "#3a4d63",
  primary: "#0b5cad", "primary-foreground": "#ffffff", border: "#b8c7d9",
};
const OCEAN = {
  key: "ocean", base: "dark", colors: COLORS, font: "serif", density: "compact", radius: "large",
  layout: { header: "bar", menu: "inline" },
};
const withTheme = (theme: unknown) => (req: Request) =>
  new URL(req.url).pathname === "/api/site" ? json(200, { name: "내 사이트", type: "cms", theme }) : ok(req);
const html = () => document.documentElement;
const pending = () => html().hasAttribute("data-theme-pending");

describe("PublicShell 테마(1-D 스펙 6.3·6.4)", () => {
  it("사이트_정보가_오면_html_에_테마가_적용된다", async () => {
    mockApi(withTheme(OCEAN));
    renderShell("/login");
    await waitFor(() => expect(html()).toHaveClass("dark"));
    expect(html().style.getPropertyValue("--primary")).toBe("#0b5cad");
    expect(html().dataset).toMatchObject({ font: "serif", density: "compact", radius: "large" });
  });

  it("테마가_바뀌면_이전_값이_지워지고_새_값이_쓰인다", async () => {
    let theme: unknown = OCEAN;
    mockApi((req) => withTheme(theme)(req));
    function Refresh() {
      const qc = useQueryClient();
      return <button onClick={() => qc.invalidateQueries({ queryKey: ["site"] })}>갱신</button>;
    }
    renderShell("/login", <Refresh />);
    await waitFor(() => expect(html()).toHaveClass("dark"));
    theme = { key: "default", base: "light", colors: null, font: "sans", density: "normal", radius: "medium", layout: { header: "bar", menu: "inline" } };
    fireEvent.click(screen.getByRole("button", { name: "갱신" }));
    await waitFor(() => expect(html()).not.toHaveClass("dark"));
    expect(html().hasAttribute("style")).toBe(false);
    expect(html().dataset).toMatchObject({ font: "sans", density: "normal", radius: "medium" });
  });

  it("theme_칸이_없는_응답도_기본으로_그린다", async () => {
    mockApi(ok);
    renderShell("/login");
    await screen.findByRole("navigation", { name: "사이트 메뉴" });
    await waitFor(() => expect(pending()).toBe(false));
    expect(html()).not.toHaveClass("dark");
    expect(html().hasAttribute("style")).toBe(false);
    expect(Object.keys(html().dataset)).toEqual([]);
  });

  it("언마운트하면_html_에서_테마가_모두_사라진다", async () => {
    mockApi(withTheme(OCEAN));
    const { unmount } = renderShell("/login");
    await waitFor(() => expect(html()).toHaveClass("dark"));
    unmount();
    expect(html()).not.toHaveClass("dark");
    expect(html().hasAttribute("style")).toBe(false);
    expect(Object.keys(html().dataset)).toEqual([]);
  });

  it("언마운트하면_표지도_사라진다", () => {
    mockApi((req) => (new URL(req.url).pathname === "/api/site" ? new Promise<Response>(() => {}) : ok(req)));
    const { unmount } = renderShell("/login");
    expect(pending()).toBe(true);
    unmount();
    expect(pending()).toBe(false);
  });

  it("site_응답을_기다리는_동안_표지가_있고_오면_사라진다", async () => {
    let release!: () => void;
    const gate = new Promise<void>((r) => (release = r));
    mockApi(async (req) => {
      if (new URL(req.url).pathname === "/api/site") await gate;
      return withTheme(OCEAN)(req);
    });
    renderShell("/login");
    expect(pending()).toBe(true);
    await act(async () => release());
    await waitFor(() => expect(pending()).toBe(false));
    expect(html()).toHaveClass("dark");
  });

  it("site_가_실패해도_표지가_사라진다", async () => {
    mockApi((req) => (new URL(req.url).pathname === "/api/site" ? json(500, { status: 500 }) : ok(req)));
    renderShell("/login");
    expect(pending()).toBe(true);
    await waitFor(() => expect(pending()).toBe(false));
    expect(html()).not.toHaveClass("dark");
  });

  it("2초가_지나면_표지가_사라지고_늦게_온_테마는_그때_적용된다", async () => {
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
    let release!: () => void;
    const gate = new Promise<void>((r) => (release = r));
    mockApi(async (req) => {
      if (new URL(req.url).pathname === "/api/site") await gate;
      return withTheme(OCEAN)(req);
    });
    renderShell("/login");
    expect(pending()).toBe(true);
    await act(async () => { await vi.advanceTimersByTimeAsync(1999); });
    expect(pending()).toBe(true);
    await act(async () => { await vi.advanceTimersByTimeAsync(1); });
    expect(pending()).toBe(false);
    expect(html()).not.toHaveClass("dark");
    await act(async () => { release(); await vi.advanceTimersByTimeAsync(50); });
    expect(html()).toHaveClass("dark");
    expect(pending()).toBe(false);
  });

  it("표지_동안에도_본문_h1_이_DOM_에_있다", async () => {
    mockApi((req) => (new URL(req.url).pathname === "/api/site" ? new Promise<Response>(() => {}) : ok(req)));
    renderShell("/login");
    expect(await screen.findByRole("heading", { level: 1, name: "로그인" })).toBeInTheDocument();
    expect(pending()).toBe(true);
  });
});

describe("PublicShell 서버 테마(4-D 스펙 PD-15)", () => {
  const boot = () => document.getElementById("theme-boot");
  /** 서버 껍데기가 쓴 것을 흉내 낸다: <html> 의 class·data-* 와 head 의 #theme-boot */
  function serverTheme() {
    html().classList.add("dark");
    Object.assign(html().dataset, { font: "serif", density: "compact", radius: "large" });
    const style = document.createElement("style");
    style.id = "theme-boot";
    style.textContent = ":root{--primary:#0b5cad;}";
    document.head.append(style);
  }

  afterEach(() => {
    boot()?.remove();
    html().classList.remove("dark");
    for (const k of Object.keys(html().dataset)) delete html().dataset[k];
  });

  it("P4D_15_첫_응답_전에는_서버가_쓴_테마가_남고_셸이_사라지면_없다", async () => {
    serverTheme();
    mockApi((req) => (new URL(req.url).pathname === "/api/site" ? new Promise<Response>(() => {}) : ok(req)));
    const { unmount } = renderShell("/login");
    await screen.findByRole("navigation", { name: "사이트 메뉴" });
    expect(html()).toHaveClass("dark");
    expect(html().dataset).toMatchObject({ font: "serif", density: "compact", radius: "large" });
    expect(boot()).not.toBeNull();
    unmount();
    expect(boot()).toBeNull();
    expect(html()).not.toHaveClass("dark");
    expect(Object.keys(html().dataset)).toEqual([]);
  });

  it("P4D_15_테마를_받으면_theme_boot_가_없고_받은_테마로_바뀐다", async () => {
    serverTheme();
    let release!: () => void;
    const gate = new Promise<void>((r) => (release = r));
    mockApi(async (req) => {
      if (new URL(req.url).pathname === "/api/site") await gate;
      return withTheme({ ...OCEAN, base: "light", font: "mono", density: "relaxed", radius: "small" })(req);
    });
    renderShell("/login");
    expect(boot()).not.toBeNull();
    expect(html()).toHaveClass("dark");
    await act(async () => release());
    await waitFor(() => expect(boot()).toBeNull());
    expect(html()).not.toHaveClass("dark");
    expect(html().dataset).toMatchObject({ font: "mono", density: "relaxed", radius: "small" });
    expect(html().style.getPropertyValue("--primary")).toBe("#0b5cad");
  });

  it("P4D_15_site_가_실패하면_서버가_쓴_테마가_남고_셸이_사라지면_없다", async () => {
    serverTheme();
    mockApi((req) => (new URL(req.url).pathname === "/api/site" ? json(500, { status: 500 }) : ok(req)));
    const { unmount } = renderShell("/login");
    await waitFor(() => expect(pending()).toBe(false));
    expect(boot()).not.toBeNull();
    expect(html()).toHaveClass("dark");
    expect(html().dataset).toMatchObject({ font: "serif" });
    unmount();
    expect(boot()).toBeNull();
    expect(html()).not.toHaveClass("dark");
  });
});

describe("PublicShell 레이아웃(1-D2 스펙 6.5)", () => {
  const layoutOf = (layout: unknown) => withTheme({ ...OCEAN, layout });

  it("서버가_centered_stacked_를_주면_머리글_메뉴_바닥글에_반영된다", async () => {
    mockApi(layoutOf({ header: "centered", menu: "stacked" }));
    renderShell("/login");
    const nav = await screen.findByRole("navigation", { name: "사이트 메뉴" });
    expect(screen.getByRole("banner")).toHaveClass("flex-col", "items-center", "text-center");
    expect(nav.querySelector("ul")).toHaveClass("flex-col");
    expect(screen.getByRole("contentinfo")).toHaveClass("text-center");
  });

  it("bar_inline_은_지금_모양", async () => {
    mockApi(layoutOf({ header: "bar", menu: "inline" }));
    renderShell("/login");
    const nav = await screen.findByRole("navigation", { name: "사이트 메뉴" });
    expect(screen.getByRole("banner")).toHaveClass("justify-between");
    expect(nav.querySelector("ul")).toHaveClass("flex-wrap");
    expect(screen.getByRole("contentinfo")).not.toHaveClass("text-center");
  });

  it("모르는_값과_없는_layout_은_기본", async () => {
    for (const layout of [{ header: "left", menu: "grid" }, {}, undefined]) {
      mockApi(layoutOf(layout));
      const { unmount } = renderShell("/login");
      const nav = await screen.findByRole("navigation", { name: "사이트 메뉴" });
      expect(screen.getByRole("banner")).toHaveClass("justify-between");
      expect(nav.querySelector("ul")).toHaveClass("flex-wrap");
      expect(screen.getByRole("contentinfo")).not.toHaveClass("text-center");
      unmount();
    }
  });

  it("레이아웃이_바뀌어도_링크_요소는_그대로이고_h1_초점도_유지된다", async () => {
    let layout: unknown = { header: "bar", menu: "inline" };
    mockApi((req) => withTheme({ ...OCEAN, layout })(req));
    function Refresh() {
      const qc = useQueryClient();
      return <button onClick={() => qc.invalidateQueries({ queryKey: ["site"] })}>갱신</button>;
    }
    renderShell("/", <Refresh />);
    const h1 = await screen.findByRole("heading", { level: 1, name: "내 사이트" });
    const nav = await screen.findByRole("navigation", { name: "사이트 메뉴" });
    await waitFor(() => expect(h1).toHaveFocus());
    const home = within(screen.getByRole("banner")).getByRole("link", { name: "내 사이트" });
    const about = within(nav).getByRole("link", { name: "소개" });
    layout = { header: "centered", menu: "stacked" };
    fireEvent.click(screen.getByRole("button", { name: "갱신" }));
    await waitFor(() => expect(screen.getByRole("banner")).toHaveClass("flex-col"));
    expect(within(screen.getByRole("banner")).getByRole("link", { name: "내 사이트" })).toBe(home);
    expect(within(screen.getByRole("navigation", { name: "사이트 메뉴" })).getByRole("link", { name: "소개" })).toBe(about);
    expect(screen.getByRole("heading", { level: 1, name: "내 사이트" })).toBe(h1);
    expect(h1).toHaveFocus();
  });
});

describe("PublicShell 검색 칸(2-F 해석 17)", () => {
  it("머리글_검색_칸은_banner_안의_search_역할이다", async () => {
    mockApi(ok);
    renderShell("/login");
    const form = within(await screen.findByRole("banner")).getByRole("search", { name: "사이트 검색" });
    expect(within(form).getByRole("searchbox", { name: "검색어" })).toHaveClass("min-w-0");
    expect(within(form).getByRole("button", { name: "검색" })).toBeInTheDocument();
  });

  it("머리글_검색_칸에서_Enter_면_q_를_싣고_search_로_간다", async () => {
    const f = mockApi(ok);
    renderShell("/", <LocationProbe />);
    const box = within(await screen.findByRole("banner")).getByRole("searchbox", { name: "검색어" });
    await userEvent.setup().type(box, "게시판 소개{Enter}");
    await waitFor(() => expect(screen.getByTestId("location")).toHaveTextContent(`/search?${new URLSearchParams({ q: "게시판 소개" })}`));
    expect(screen.getByTestId("location").textContent).toBe("/search?q=%EA%B2%8C%EC%8B%9C%ED%8C%90+%EC%86%8C%EA%B0%9C");
    // 검색 칸은 요청하지 않는다 — 찾는 것은 /search 화면이다
    expect(f.mock.calls.some(([r]) => new URL(r.url).pathname === "/api/search")).toBe(false);
  });
});
