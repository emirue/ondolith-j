import { act, screen, waitFor, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { HomePage } from "@/features/home/HomePage";
import { PageView } from "@/features/page/PageView";
import { NotFound } from "@/shared/ui/NotFound";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { PublicShell } from "./PublicShell";
import { Route, Routes } from "react-router";

afterEach(() => vi.unstubAllGlobals());

function renderShell(route: string) {
  return renderWithQuery(
    <Routes>
      <Route element={<PublicShell />}>
        <Route path="/" element={<HomePage />} />
        <Route path="/login" element={<h1>로그인</h1>} />
        <Route path="/:slug" element={<PageView />} />
        <Route path="*" element={<NotFound />} />
      </Route>
    </Routes>,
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

  it("사이트_이름_링크는_슬래시", async () => {
    mockApi(ok);
    renderShell("/login");
    expect(await within(await screen.findByRole("banner")).findByRole("link", { name: "내 사이트" })).toHaveAttribute("href", "/");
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
