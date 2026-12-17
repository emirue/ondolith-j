import { cleanup, fireEvent, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { readFileSync } from "node:fs";
import path from "node:path";
import { SITE as EXAMPLE } from "@/extension/example";
import type { SiteExtension, SiteScreen } from "@/extension/types";
import { ADMIN_SCREENS, AdminLayout, adminRoutes } from "./AdminLayout";

// 사이트 확장(@site). 기본은 코어만의 빌드와 같은 null — 시험 하나가 잠깐 바꾼다
const site = vi.hoisted(() => ({ SITE: null as SiteExtension | null }));
vi.mock("@site", () => site);

afterEach(() => vi.unstubAllGlobals());

function renderLayout(can: Record<string, boolean>, route = "/admin") {
  mockApi((req) => {
    const path = new URL(req.url).pathname;
    if (path === "/api/admin/oplog") return json(200, { items: [], page: 1, page_size: 100, total: 0 });
    if (path === "/api/admin/system") return json(200, { version: "t", database: { server_version: "18" }, pending_count: 0, migrations: [] });
    if (path === "/api/admin/users") return json(200, { items: [], page: 1, page_size: 50, has_next: false });
    if (path === "/api/admin/dashboard") return json(200, { posts: [] });
    return json(200, { user: { id: "u1", email: "op@ondolith.test", role: "operator" }, can });
  });
  return renderWithQuery(
    <Routes>
      <Route path="/admin" element={<AdminLayout />}>{adminRoutes({ shop: false, orderView: false })}</Route>
    </Routes>,
    route,
    // 새 사용자 화면이 useSave(알림)를 쓴다
    { notice: true },
  );
}

describe("메뉴 숨김 키(FR-720, 6-A 독립 검토 M-5)", () => {
  it("서버_HiddenMenus_의_CORE·COMMERCE_와_고정_화면이_메뉴_화면과_꼭_맞는다", () => {
    const java = readFileSync(path.resolve(import.meta.dirname, "../../../../back/src/main/java/dev/ondolithj/shared/HiddenMenus.java"), "utf8");
    const list = (name: string) => [...(java.match(new RegExp(`List<String> ${name} = List\\.of\\(([^)]*)\\)`))?.[1] ?? "").matchAll(/"([^"]+)"/g)].map((m) => m[1]);
    const core = list("CORE");
    const commerce = list("COMMERCE");
    // 숨길 수 없는 메뉴(대시보드는 표 밖)
    // 커스텀 API(A-213)·문자(A-215)는 사이트 확장이 있을 때만 있는 메뉴라 숨김 목록 밖이다
    const fixed = ["settings", "roles", "shop/payment", "shop/terms", "app-api", "sms"];
    const menu = ADMIN_SCREENS.filter((s) => s.menu).map((s) => s.path as string);
    expect(core.length).toBeGreaterThan(5);
    expect(commerce.every((p) => p.startsWith("shop/")) && !core.some((p) => p.startsWith("shop/"))).toBe(true);
    expect(fixed.every((p) => menu.includes(p))).toBe(true);
    expect(menu.filter((p) => !fixed.includes(p)).sort()).toEqual([...core, ...commerce].sort());
  });
});

describe("파일 끌어 놓기(FR-721, 6-A 독립 검토 I-3)", () => {
  it("파일을_끄는_동안_칸_밖에_놓아도_브라우저가_열지_않고_파일이_아닌_끌기와_칸이_받은_놓기는_건드리지_않는다", async () => {
    renderLayout({ "admin.access": true });
    const heading = await screen.findByRole("heading", { name: "관리자" });
    // 칸 밖: 기본 동작(파일 열기)을 막고 놓을 수 없다고 보인다
    const outside = { types: ["Files"], dropEffect: "copy" };
    expect(fireEvent.dragOver(heading, { dataTransfer: outside })).toBe(false);
    expect(outside.dropEffect).toBe("none");
    expect(fireEvent.drop(heading, { dataTransfer: { types: ["Files"] } })).toBe(false);
    // 파일이 아닌 끌기(글자 등)는 그대로
    expect(fireEvent.dragOver(heading, { dataTransfer: { types: ["text/plain"] } })).toBe(true);
    expect(fireEvent.drop(heading, { dataTransfer: { types: ["text/plain"] } })).toBe(true);
    // 칸이 먼저 받은 끌기는 칸의 몫 — 놓을 수 있다는 표시를 바꾸지 않는다
    const zone = document.createElement("div");
    zone.addEventListener("dragover", (e) => e.preventDefault());
    document.body.append(zone);
    const inside = { types: ["Files"], dropEffect: "copy" };
    fireEvent.dragOver(zone, { dataTransfer: inside });
    expect(inside.dropEffect).toBe("copy");
    zone.remove();
    // 셸이 사라지면 막지 않는다
    cleanup();
    expect(fireEvent.dragOver(document.body, { dataTransfer: { types: ["Files"] } })).toBe(true);
  });
});

describe("관리자 셸 메뉴", () => {
  it("숨긴 메뉴(/api/site 의 hidden_menus)는 최고 관리자에게도 빠지고 주소로는 열린다(FR-720)", async () => {
    mockApi((req) => {
      const path = new URL(req.url).pathname;
      if (path === "/api/site") return json(200, { name: "t", type: "cms", hidden_menus: ["oplog", "mail"] });
      if (path === "/api/admin/oplog") return json(200, { items: [], page: 1, page_size: 100, total: 0 });
      return json(200, { user: { id: "u1", email: "op@ondolith.test", role: "admin" }, can: { "admin.access": true, "settings.update": true, "log.view": true, "settings.view": true } });
    });
    renderWithQuery(
      <Routes>
        <Route path="/admin" element={<AdminLayout />}>{adminRoutes({ shop: false, orderView: false })}</Route>
      </Routes>,
      "/admin/oplog",
      { notice: true },
    );
    expect(await screen.findByRole("heading", { name: "작업 로그" })).toBeInTheDocument();
    const nav = screen.getByRole("navigation", { name: "관리자 메뉴" });
    await within(nav).findByRole("link", { name: "시스템 정보" });
    await vi.waitFor(() => expect(within(nav).getAllByRole("link").map((a) => a.textContent)).toEqual(["사이트 설정", "검색 노출", "시스템 정보", "백업", "파일 저장소", "소셜 로그인"]));
  });

  it("can 이 true 인 항목만 메뉴에 그린다", async () => {
    renderLayout({ "admin.access": true, "settings.update": true, "log.view": false, "settings.view": true });
    const nav = screen.getByRole("navigation", { name: "관리자 메뉴" });
    expect(await within(nav).findByRole("link", { name: "사이트 설정" })).toHaveAttribute("href", "/admin/settings");
    expect(within(nav).getByRole("link", { name: "메일 설정" })).toHaveAttribute("href", "/admin/mail");
    expect(within(nav).getByRole("link", { name: "시스템 정보" })).toHaveAttribute("href", "/admin/system");
    expect(screen.queryByRole("link", { name: "작업 로그" })).toBeNull();
  });

  it("admin.access 만 있으면(editor) 메뉴 링크가 없다", async () => {
    renderLayout({ "admin.access": true, "settings.update": false, "log.view": false, "settings.view": false });
    // /api/me 응답이 반영된 뒤에 본다(오기 전에도 링크 0 이라 헛통과한다)
    await vi.waitFor(() => expect(vi.mocked(fetch)).toHaveBeenCalled());
    await new Promise((r) => setTimeout(r, 0));
    expect(within(screen.getByRole("navigation", { name: "관리자 메뉴" })).queryAllByRole("link")).toHaveLength(0);
  });

  it("/admin/oplog 로 시작하면 표에서 만든 라우트의 화면 제목이 보인다", async () => {
    renderLayout({ "admin.access": true, "log.view": true }, "/admin/oplog");
    expect(await screen.findByRole("heading", { name: "작업 로그" })).toBeInTheDocument();
  });

  it("메뉴를 누르면 현재 항목에 aria-current, 초점은 새 화면 제목", async () => {
    renderLayout({ "admin.access": true, "settings.update": true, "log.view": true, "settings.view": true });
    const link = await screen.findByRole("link", { name: "작업 로그" });
    await userEvent.setup().click(link);
    expect(await screen.findByRole("heading", { name: "작업 로그" })).toHaveFocus();
    expect(link).toHaveAttribute("aria-current", "page");
  });

  it("can['user.view']·can['role.view'] 가 true 면 메뉴에 「사용자」·「역할」, 순서는 표 순서", async () => {
    renderLayout({ "settings.update": true, "log.view": true, "settings.view": true, "user.view": true, "role.view": true });
    const nav = screen.getByRole("navigation", { name: "관리자 메뉴" });
    expect(await within(nav).findByRole("link", { name: "사용자" })).toHaveAttribute("href", "/admin/users");
    expect(within(nav).getByRole("link", { name: "역할" })).toHaveAttribute("href", "/admin/roles");
    expect(within(nav).getAllByRole("link").map((a) => a.textContent)).toEqual(["사이트 설정", "검색 노출", "메일 설정", "작업 로그", "시스템 정보", "백업", "파일 저장소", "소셜 로그인", "사용자", "역할"]);
  });

  it("can['user.view']·can['role.view'] 가 false 면 「사용자」·「역할」이 없다", async () => {
    renderLayout({ "settings.update": true, "user.view": false, "role.view": false });
    const nav = screen.getByRole("navigation", { name: "관리자 메뉴" });
    await within(nav).findByRole("link", { name: "사이트 설정" });
    expect(within(nav).queryByRole("link", { name: "사용자" })).toBeNull();
    expect(within(nav).queryByRole("link", { name: "역할" })).toBeNull();
  });

  it("can['page.view'] 가 true 일 때만 메뉴에 「페이지」, 자리는 「역할」 뒤", async () => {
    renderLayout({ "role.view": true, "page.view": true });
    const nav = screen.getByRole("navigation", { name: "관리자 메뉴" });
    expect(await within(nav).findByRole("link", { name: "페이지" })).toHaveAttribute("href", "/admin/pages");
    expect(within(nav).getAllByRole("link").map((a) => a.textContent)).toEqual(["역할", "페이지"]);
    cleanup();
    vi.unstubAllGlobals();
    renderLayout({ "role.view": true, "page.view": false });
    const after = screen.getByRole("navigation", { name: "관리자 메뉴" });
    await within(after).findByRole("link", { name: "역할" });
    expect(within(after).queryByRole("link", { name: "페이지" })).toBeNull();
  });

  it("can['menu.manage'] 가 true 일 때만 메뉴에 「메뉴」, 자리는 「페이지」 바로 뒤", async () => {
    renderLayout({ "role.view": true, "page.view": true, "menu.manage": true });
    const nav = screen.getByRole("navigation", { name: "관리자 메뉴" });
    expect(await within(nav).findByRole("link", { name: "메뉴" })).toHaveAttribute("href", "/admin/menus");
    expect(within(nav).getAllByRole("link").map((a) => a.textContent)).toEqual(["역할", "페이지", "메뉴"]);
    cleanup();
    vi.unstubAllGlobals();
    renderLayout({ "role.view": true, "page.view": true, "menu.manage": false });
    const after = screen.getByRole("navigation", { name: "관리자 메뉴" });
    await within(after).findByRole("link", { name: "페이지" });
    expect(within(after).queryByRole("link", { name: "메뉴" })).toBeNull();
  });

  it("can['theme.view'] 가 true 일 때만 메뉴에 「테마」, 자리는 「메뉴」 바로 뒤", async () => {
    renderLayout({ "page.view": true, "menu.manage": true, "theme.view": true });
    const nav = screen.getByRole("navigation", { name: "관리자 메뉴" });
    expect(await within(nav).findByRole("link", { name: "테마" })).toHaveAttribute("href", "/admin/themes");
    expect(within(nav).getAllByRole("link").map((a) => a.textContent)).toEqual(["페이지", "메뉴", "테마"]);
    cleanup();
    vi.unstubAllGlobals();
    renderLayout({ "page.view": true, "menu.manage": true, "theme.view": false });
    const after = screen.getByRole("navigation", { name: "관리자 메뉴" });
    await within(after).findByRole("link", { name: "메뉴" });
    expect(within(after).queryByRole("link", { name: "테마" })).toBeNull();
  });

  it("can['board.view'] 가 true 일 때만 메뉴에 「게시판」, 자리는 「페이지」 바로 뒤", async () => {
    renderLayout({ "page.view": true, "board.view": true, "menu.manage": true });
    const nav = screen.getByRole("navigation", { name: "관리자 메뉴" });
    expect(await within(nav).findByRole("link", { name: "게시판" })).toHaveAttribute("href", "/admin/boards");
    expect(within(nav).getAllByRole("link").map((a) => a.textContent)).toEqual(["페이지", "게시판", "메뉴"]);
    cleanup();
    vi.unstubAllGlobals();
    renderLayout({ "page.view": true, "board.view": false, "board.manage": true, "menu.manage": true });
    const after = screen.getByRole("navigation", { name: "관리자 메뉴" });
    await within(after).findByRole("link", { name: "메뉴" });
    expect(within(after).getAllByRole("link").map((a) => a.textContent)).toEqual(["페이지", "메뉴"]);
  });

  // /api/me 의 can 은 전역 ∪ 범위 부여라 범위 조정자(C)에게도 보인다. 막는 것은 서버다
  it("comment_moderate_만_있으면_댓글_관리만_보인다", async () => {
    renderLayout({ "comment.moderate": true });
    const nav = screen.getByRole("navigation", { name: "관리자 메뉴" });
    expect(await within(nav).findByRole("link", { name: "댓글 관리" })).toHaveAttribute("href", "/admin/comments");
    expect(within(nav).getAllByRole("link").map((a) => a.textContent)).toEqual(["댓글 관리"]);
    cleanup();
    vi.unstubAllGlobals();
    renderLayout({ "board.view": true, "comment.moderate": false, "menu.manage": true });
    const after = screen.getByRole("navigation", { name: "관리자 메뉴" });
    await within(after).findByRole("link", { name: "메뉴" });
    expect(within(after).getAllByRole("link").map((a) => a.textContent)).toEqual(["게시판", "메뉴"]);
  });

  // A-309 는 post.moderate 다(P2E-18). 범위 조정자에게도 보인다 — 막는 것은 서버다
  it("post_moderate_만_있으면_글_관리와_첨부_관리만_보인다", async () => {
    renderLayout({ "post.moderate": true });
    const nav = screen.getByRole("navigation", { name: "관리자 메뉴" });
    expect(await within(nav).findByRole("link", { name: "첨부 관리" })).toHaveAttribute("href", "/admin/attachments");
    expect(within(nav).getAllByRole("link").map((a) => a.textContent)).toEqual(["글 관리", "첨부 관리"]);
    cleanup();
    vi.unstubAllGlobals();
    renderLayout({ "comment.moderate": true, "post.moderate": true });
    const both = screen.getByRole("navigation", { name: "관리자 메뉴" });
    await within(both).findByRole("link", { name: "첨부 관리" });
    expect(within(both).getAllByRole("link").map((a) => a.textContent)).toEqual(["글 관리", "댓글 관리", "첨부 관리"]);
  });

  it("권한이 모두 true 면 메뉴는 열", async () => {
    renderLayout({ "settings.update": true, "log.view": true, "settings.view": true, "user.view": true, "role.view": true, "page.view": true, "menu.manage": true, "theme.view": true });
    const nav = screen.getByRole("navigation", { name: "관리자 메뉴" });
    await within(nav).findByRole("link", { name: "테마" });
    expect(within(nav).getAllByRole("link").map((a) => a.textContent)).toEqual(["사이트 설정", "검색 노출", "메일 설정", "작업 로그", "시스템 정보", "백업", "파일 저장소", "소셜 로그인", "사용자", "역할", "페이지", "메뉴", "테마"]);
  });

  // 항목이 열 개가 되자 Linux 글꼴의 320px 에서 8px 넘쳤다(2-A2 CI). 메뉴는 앞으로도 늘어나므로 줄바꿈으로 막는다
  it("메뉴 목록은 줄바꿈된다(좁은 화면에서 가로로 넘치지 않는다)", async () => {
    renderLayout({ "settings.update": true, "log.view": true, "settings.view": true, "user.view": true, "role.view": true, "page.view": true, "board.view": true, "comment.moderate": true, "menu.manage": true, "theme.view": true });
    const nav = screen.getByRole("navigation", { name: "관리자 메뉴" });
    await within(nav).findByRole("link", { name: "테마" });
    expect(within(nav).getAllByRole("link")).toHaveLength(15);
    expect(within(nav).getByRole("list")).toHaveClass("flex", "flex-wrap");
  });

  it("메뉴 아닌 항목(새 사용자·사용자 상세)은 can 이 모두 true 여도 메뉴에 없다", async () => {
    renderLayout({ "settings.update": true, "log.view": true, "settings.view": true, "user.view": true, "role.view": true, "user.create": true, "user.update": true });
    const nav = screen.getByRole("navigation", { name: "관리자 메뉴" });
    await within(nav).findByRole("link", { name: "역할" });
    expect(within(nav).getAllByRole("link").map((a) => a.textContent)).toEqual(["사이트 설정", "검색 노출", "메일 설정", "작업 로그", "시스템 정보", "백업", "파일 저장소", "소셜 로그인", "사용자", "회원 항목", "역할"]);
  });

  it("can_user_update_면_회원_항목이_사용자_바로_뒤", async () => {
    renderLayout({ "user.view": true, "user.update": true, "role.view": true });
    const nav = screen.getByRole("navigation", { name: "관리자 메뉴" });
    expect(await within(nav).findByRole("link", { name: "회원 항목" })).toHaveAttribute("href", "/admin/user-fields");
    expect(within(nav).getAllByRole("link").map((a) => a.textContent)).toEqual(["사용자", "회원 항목", "역할"]);
  });

  it("/admin/users/new 는 사용자 상세가 아니라 「새 사용자」 화면", async () => {
    renderLayout({ "user.create": true }, "/admin/users/new");
    expect(await screen.findByRole("heading", { name: "새 사용자" })).toBeInTheDocument();
    expect(screen.queryByRole("heading", { name: "사용자 상세" })).toBeNull();
  });

  it("shop_이고_product_manage_면_카테고리_메뉴가_테마_뒤에_있다", async () => {
    const can = { "menu.manage": true, "theme.view": true, "product.manage": true };
    const render = (type: string) => {
      mockApi((req) => (new URL(req.url).pathname === "/api/site" ? json(200, { name: "내 사이트", type }) : json(200, { user: { id: "u1", email: "op@ondolith.test", role: "operator" }, can })));
      renderWithQuery(<Routes><Route path="/admin" element={<AdminLayout />}>{adminRoutes({ shop: type === "shop", orderView: type === "shop" })}</Route></Routes>, "/admin", { notice: true });
      return screen.getByRole("navigation", { name: "관리자 메뉴" });
    };
    const nav = render("shop");
    expect(await within(nav).findByRole("link", { name: "카테고리" })).toHaveAttribute("href", "/admin/shop/categories");
    expect(within(nav).getAllByRole("link").map((a) => a.textContent)).toEqual(["메뉴", "테마", "카테고리"]);
    cleanup();
    vi.unstubAllGlobals();
    // cms 면 product.manage 가 있어도(시드 operator) 메뉴가 없다(A1-14)
    const after = render("cms");
    await within(after).findByRole("link", { name: "테마" });
    await new Promise((r) => setTimeout(r, 20));
    expect(within(after).getAllByRole("link").map((a) => a.textContent)).toEqual(["메뉴", "테마"]);
  });

  it("shop_사이트에서_settings_update_면_약관과_커머스_정책_메뉴", async () => {
    const can = { "settings.update": true };
    const render = (type: string) => {
      mockApi((req) => (new URL(req.url).pathname === "/api/site" ? json(200, { name: "내 사이트", type }) : json(200, { user: { id: "u1", email: "op@ondolith.test", role: "admin" }, can })));
      renderWithQuery(<Routes><Route path="/admin" element={<AdminLayout />}>{adminRoutes({ shop: type === "shop", orderView: type === "shop" })}</Route></Routes>, "/admin", { notice: true });
      return screen.getByRole("navigation", { name: "관리자 메뉴" });
    };
    const nav = render("shop");
    expect(await within(nav).findByRole("link", { name: "약관" })).toHaveAttribute("href", "/admin/shop/terms");
    expect(within(nav).getByRole("link", { name: "커머스 정책" })).toHaveAttribute("href", "/admin/shop/policy");
    expect(within(nav).getAllByRole("link").map((a) => a.textContent)).toEqual(["사이트 설정", "검색 노출", "메일 설정", "백업", "파일 저장소", "소셜 로그인", "결제 설정", "약관", "커머스 정책"]);
    cleanup();
    vi.unstubAllGlobals();
    // cms 면 settings.update 가 있어도 메뉴가 없다(A1-14)
    const after = render("cms");
    await within(after).findByRole("link", { name: "메일 설정" });
    await new Promise((r) => setTimeout(r, 20));
    expect(within(after).getAllByRole("link").map((a) => a.textContent)).toEqual(["사이트 설정", "검색 노출", "메일 설정", "백업", "파일 저장소", "소셜 로그인"]);
  });

  it("shop_사이트에서_settings_update_면_결제_설정_메뉴", async () => {
    const can = { "settings.update": true };
    const render = (type: string) => {
      mockApi((req) => (new URL(req.url).pathname === "/api/site" ? json(200, { name: "내 사이트", type }) : json(200, { user: { id: "u1", email: "op@ondolith.test", role: "admin" }, can })));
      renderWithQuery(<Routes><Route path="/admin" element={<AdminLayout />}>{adminRoutes({ shop: type === "shop", orderView: type === "shop" })}</Route></Routes>, "/admin", { notice: true });
      return screen.getByRole("navigation", { name: "관리자 메뉴" });
    };
    const nav = render("shop");
    // 자리는 약관 앞(3-C Ruling 28 — 상품·카테고리가 마지막 둘)
    expect(await within(nav).findByRole("link", { name: "결제 설정" })).toHaveAttribute("href", "/admin/shop/payment");
    expect(within(nav).getAllByRole("link").map((a) => a.textContent).indexOf("결제 설정")).toBe(6);
    cleanup();
    vi.unstubAllGlobals();
    // cms 면 settings.update 가 있어도 메뉴가 없다(A1-14)
    const after = render("cms");
    await within(after).findByRole("link", { name: "메일 설정" });
    await new Promise((r) => setTimeout(r, 20));
    expect(within(after).queryByRole("link", { name: "결제 설정" })).toBeNull();
  });

  it("shop_사이트에서_payment_view_면_결제_목록과_웹훅_이력_메뉴", async () => {
    const can = { "settings.update": true, "payment.view": true, "product.view": true };
    const render = (type: string) => {
      mockApi((req) => (new URL(req.url).pathname === "/api/site" ? json(200, { name: "내 사이트", type }) : json(200, { user: { id: "u1", email: "op@ondolith.test", role: "admin" }, can })));
      renderWithQuery(<Routes><Route path="/admin" element={<AdminLayout />}>{adminRoutes({ shop: type === "shop", orderView: type === "shop" })}</Route></Routes>, "/admin", { notice: true });
      return screen.getByRole("navigation", { name: "관리자 메뉴" });
    };
    const nav = render("shop");
    expect(await within(nav).findByRole("link", { name: "결제 목록" })).toHaveAttribute("href", "/admin/shop/payments");
    expect(within(nav).getByRole("link", { name: "웹훅 이력" })).toHaveAttribute("href", "/admin/shop/webhooks");
    // 자리는 결제 설정 바로 뒤(상품·카테고리가 마지막 둘 — 3-C Ruling 28)
    expect(within(nav).getAllByRole("link").map((a) => a.textContent)).toEqual(["사이트 설정", "검색 노출", "메일 설정", "백업", "파일 저장소", "소셜 로그인", "결제 설정", "결제 목록", "웹훅 이력", "약관", "커머스 정책", "상품", "재고"]);
    cleanup();
    vi.unstubAllGlobals();
    // payment.view 가 없으면 없다
    mockApi((req) => (new URL(req.url).pathname === "/api/site" ? json(200, { name: "내 사이트", type: "shop" }) : json(200, { user: { id: "u1", email: "op@ondolith.test", role: "admin" }, can: { "settings.update": true } })));
    renderWithQuery(<Routes><Route path="/admin" element={<AdminLayout />}>{adminRoutes({ shop: true, orderView: true })}</Route></Routes>, "/admin", { notice: true });
    const without = screen.getByRole("navigation", { name: "관리자 메뉴" });
    await within(without).findByRole("link", { name: "결제 설정" });
    expect(within(without).queryByRole("link", { name: "결제 목록" })).toBeNull();
    expect(within(without).queryByRole("link", { name: "웹훅 이력" })).toBeNull();
    cleanup();
    vi.unstubAllGlobals();
    // cms 면 payment.view 가 있어도 메뉴가 없다(A1-14)
    const after = render("cms");
    await within(after).findByRole("link", { name: "메일 설정" });
    await new Promise((r) => setTimeout(r, 20));
    expect(within(after).getAllByRole("link").map((a) => a.textContent)).toEqual(["사이트 설정", "검색 노출", "메일 설정", "백업", "파일 저장소", "소셜 로그인"]);
  });

  it("P3F_18_주문_메뉴는_order_view_이고_order_view_권한일_때_테마_뒤", async () => {
    const render = (site: Record<string, unknown>, can: Record<string, boolean>, route = "/admin") => {
      mockApi((req) => {
        const path = new URL(req.url).pathname;
        if (path === "/api/site") return json(200, { name: "내 사이트", ...site });
        if (path === "/api/admin/shop/orders") return json(200, { page: 1, has_next: false, items: [] });
        return json(200, { user: { id: "u1", email: "op@ondolith.test", role: "operator" }, can });
      });
      const s = { shop: site.type === "shop", orderView: site.order_view === true };
      renderWithQuery(<Routes><Route path="/admin" element={<AdminLayout />}>{adminRoutes(s)}</Route></Routes>, route, { notice: true });
    };
    const links = () => within(screen.getByRole("navigation", { name: "관리자 메뉴" })).getAllByRole("link").map((a) => a.textContent);
    render({ type: "shop", order_view: true }, { "theme.view": true, "order.view": true, "product.view": true });
    expect(await screen.findByRole("link", { name: "주문" })).toHaveAttribute("href", "/admin/shop/orders");
    expect(links()).toEqual(["테마", "주문", "상품", "재고"]);
    cleanup();
    vi.unstubAllGlobals();
    // cms + 주문 있음: 주문은 있고 다른 커머스 메뉴는 없다(PF-27)
    render({ type: "cms", order_view: true }, { "theme.view": true, "order.view": true, "product.view": true });
    await screen.findByRole("link", { name: "주문" });
    await new Promise((r) => setTimeout(r, 20));
    expect(links()).toEqual(["테마", "주문"]);
    cleanup();
    vi.unstubAllGlobals();
    // order_view 가 거짓이거나 권한이 없으면 없다
    for (const [site, can] of [[{ type: "cms", order_view: false }, { "theme.view": true, "order.view": true }], [{ type: "shop", order_view: true }, { "theme.view": true }]] as const) {
      render(site, can);
      await screen.findByRole("link", { name: "테마" });
      await new Promise((r) => setTimeout(r, 20));
      expect(links(), JSON.stringify(site)).toEqual(["테마"]);
      cleanup();
      vi.unstubAllGlobals();
    }
  });

  it("P3I_4_재고_메뉴는_product_view_와_shop_일_때_상품_뒤", async () => {
    const render = (type: string, can: Record<string, boolean>) => {
      mockApi((req) => (new URL(req.url).pathname === "/api/site" ? json(200, { name: "내 사이트", type }) : json(200, { user: { id: "u1", email: "op@ondolith.test", role: "operator" }, can })));
      renderWithQuery(<Routes><Route path="/admin" element={<AdminLayout />}>{adminRoutes({ shop: type === "shop", orderView: type === "shop" })}</Route></Routes>, "/admin", { notice: true });
    };
    const links = () => within(screen.getByRole("navigation", { name: "관리자 메뉴" })).getAllByRole("link").map((a) => a.textContent);
    render("shop", { "theme.view": true, "product.view": true, "product.manage": true });
    expect(await screen.findByRole("link", { name: "재고" })).toHaveAttribute("href", "/admin/shop/stock");
    expect(links()).toEqual(["테마", "상품", "재고", "카테고리"]);
    cleanup();
    vi.unstubAllGlobals();
    // cms 거나 product.view 가 없으면 없다(라벨·피킹은 메뉴가 아니다)
    for (const [type, can] of [["cms", { "theme.view": true, "product.view": true }], ["shop", { "theme.view": true, "product.manage": true, "order.update": true }]] as const) {
      render(type, can);
      await screen.findByRole("link", { name: "테마" });
      await new Promise((r) => setTimeout(r, 20));
      expect(links(), type).toEqual(type === "cms" ? ["테마"] : ["테마", "카테고리"]);
      cleanup();
      vi.unstubAllGlobals();
    }
  });

  it("P3I_11_셸의_h1_로그아웃_nav_는_print_hidden", async () => {
    renderLayout({ "admin.access": true });
    expect(screen.getByRole("heading", { level: 1, name: "관리자" })).toHaveClass("print:hidden");
    expect(screen.getByRole("button", { name: "로그아웃" })).toHaveClass("print:hidden");
    expect(screen.getByRole("navigation", { name: "관리자 메뉴" })).toHaveClass("print:hidden");
    await vi.waitFor(() => expect(vi.mocked(fetch)).toHaveBeenCalled());
  });

  it("P3F_18_cms_와_order_view_면_주문_라우트는_있고_상품_라우트는_없다", async () => {
    const render = (route: string) => {
      mockApi((req) => {
        const path = new URL(req.url).pathname;
        if (path === "/api/admin/shop/orders") return json(200, { page: 1, has_next: false, items: [] });
        return json(200, { user: { id: "u1", email: "op@ondolith.test", role: "operator" }, can: { "order.view": true, "product.view": true } });
      });
      renderWithQuery(<Routes><Route path="/admin" element={<AdminLayout />}>{adminRoutes({ shop: false, orderView: true })}</Route></Routes>, route, { notice: true });
    };
    render("/admin/shop/orders");
    expect(await screen.findByRole("heading", { level: 2, name: "주문" })).toBeInTheDocument();
    cleanup();
    vi.unstubAllGlobals();
    render("/admin/shop/products");
    await new Promise((r) => setTimeout(r, 20));
    expect(screen.queryByRole("navigation", { name: "관리자 메뉴" })).toBeNull();
  });

  it("/admin 은 경고 없이 대시보드 — 위젯이 없으면 안내 한 줄(M-4, 3-J PJ-8)", async () => {
    const warn = vi.spyOn(console, "warn").mockImplementation(() => {});
    try {
      renderLayout({ "admin.access": true });
      expect(await screen.findByRole("heading", { level: 2, name: "대시보드" })).toBeInTheDocument();
      expect(await screen.findByText("위 메뉴에서 관리할 항목을 고르세요")).toBeInTheDocument();
      expect(warn).not.toHaveBeenCalled();
    } finally {
      warn.mockRestore();
    }
  });
});

describe("테마 설정 메뉴(A-212, 6-J2)", () => {
  const OCEAN = { key: "ocean", name: "오션", author: "저자", version: "1.0.0", builtin: false, state: "ok" };
  const DEFAULT = { key: "default", name: "기본", author: null, version: null, builtin: true, state: "ok" };

  /** 사이드바 목록은 부를 때마다 lists 의 다음 것(끝이면 마지막). /api/me 의 can 은 인자. */
  function renderThemeMenu(can: Record<string, boolean>, lists: { key: string; title: string }[][], route = "/admin") {
    let n = 0;
    const f = mockApi((req) => {
      const path = new URL(req.url).pathname;
      if (path === "/api/admin/theme-screens") return json(200, { screens: lists[Math.min(n++, lists.length - 1)] });
      if (path === "/api/admin/theme-screens/hero") return json(200, { theme_key: "ocean", key: "hero", title: "메인 배너", fields: [{ key: "headline", label: "큰 제목", type: "text" }], values: {} });
      if (path === "/api/admin/themes") return json(200, { items: [DEFAULT, OCEAN], active_key: "default", effective_key: "default", dev_build: false });
      if (path === "/api/admin/themes/active") return new Response(null, { status: 204 });
      if (path === "/api/admin/dashboard") return json(200, { posts: [] });
      return json(200, { user: { id: "u1", email: "op@ondolith.test", role: "operator" }, can: { "admin.access": true, ...can } });
    });
    renderWithQuery(
      <Routes>
        <Route path="/admin" element={<AdminLayout />}>{adminRoutes({ shop: false, orderView: false })}</Route>
      </Routes>,
      route,
      { notice: true },
    );
    return f;
  }

  const listCalls = (f: ReturnType<typeof mockApi>) => f.mock.calls.filter(([req]) => new URL(req.url).pathname === "/api/admin/theme-screens");

  it("목록_API_가_준_화면만_테마_설정_아래에_그리고_누르면_그_화면이_열린다", async () => {
    renderThemeMenu({ "theme.edit_content": true }, [[{ key: "hero", title: "메인 배너" }]]);
    const group = await screen.findByRole("list", { name: "테마 설정" });
    const link = within(group).getByRole("link", { name: "메인 배너" });
    expect(link).toHaveAttribute("href", "/admin/theme-screens/hero");
    await userEvent.setup().click(link);
    expect(await screen.findByRole("heading", { name: "메인 배너", level: 2 })).toHaveFocus();
    expect(link).toHaveAttribute("aria-current", "page");
    // 테마 화면은 메뉴 숨김(FR-720) 대상이 아니다(원문 D41 4절) — 메뉴 표에 없어 위 HiddenMenus 연결 시험이 그대로다
    expect(ADMIN_SCREENS.filter((s) => s.menu).map((s) => s.path as string).filter((p) => p.startsWith("theme-screens"))).toEqual([]);
  });

  it("theme_edit_content_가_없으면_목록을_부르지_않고_빈_목록이면_묶음이_없다", async () => {
    const f = renderThemeMenu({ "settings.update": true }, [[{ key: "hero", title: "메인 배너" }]]);
    await within(screen.getByRole("navigation", { name: "관리자 메뉴" })).findByRole("link", { name: "사이트 설정" });
    expect(listCalls(f)).toHaveLength(0);
    expect(screen.queryByText("테마 설정")).toBeNull();
    cleanup();
    const g = renderThemeMenu({ "theme.edit_content": true }, [[]]);
    await vi.waitFor(() => expect(listCalls(g)).toHaveLength(1));
    await new Promise((r) => setTimeout(r, 0));
    expect(screen.queryByText("테마 설정")).toBeNull();
  });

  it("테마를_켜면_목록을_다시_읽어_메뉴가_바뀐다", async () => {
    const f = renderThemeMenu({ "theme.view": true, "theme.activate": true, "theme.edit_content": true }, [[], [{ key: "hero", title: "메인 배너" }]], "/admin/themes");
    await vi.waitFor(() => expect(listCalls(f)).toHaveLength(1));
    const row = within((await screen.findByRole("table", { name: "테마 목록" })).querySelector("tbody")!).getByText("오션").closest("tr")!;
    await userEvent.setup().click(within(row).getByRole("button", { name: "켜기" }));
    expect(await within(await screen.findByRole("list", { name: "테마 설정" })).findByRole("link", { name: "메인 배너" })).toBeInTheDocument();
    expect(listCalls(f)).toHaveLength(2);
  });
});

describe("커스텀 API 메뉴(A-213, 사이트 확장 스펙 2.7)", () => {
  it("SITE_가_없으면_settings_update_여도_메뉴와_라우트가_없다", async () => {
    renderLayout({ "admin.access": true, "settings.update": true });
    const nav = await screen.findByRole("navigation", { name: "관리자 메뉴" });
    expect(await within(nav).findByRole("link", { name: "사이트 설정" })).toBeInTheDocument();
    expect(within(nav).queryByRole("link", { name: "커스텀 API" })).toBeNull();
    // 라우트도 없다 — 이 시험 라우터에는 「찾을 수 없음」이 없어 셸째 그려지지 않는다
    cleanup();
    renderLayout({ "admin.access": true, "settings.update": true }, "/admin/app-api");
    await new Promise((r) => setTimeout(r, 50));
    expect(screen.queryByRole("heading", { name: "관리자" })).toBeNull();
  });

  it("SITE_가_있으면_settings_update_에게_메뉴가_보인다", async () => {
    site.SITE = { screens: [] };
    try {
      renderLayout({ "admin.access": true, "settings.update": true });
      const nav = await screen.findByRole("navigation", { name: "관리자 메뉴" });
      expect(await within(nav).findByRole("link", { name: "커스텀 API" })).toHaveAttribute("href", "/admin/app-api");
    } finally {
      site.SITE = null;
    }
  });
});

describe("사이트 묶음(사이트 확장 스펙 2.7·PR2)", () => {
  const SCREENS: SiteScreen[] = [
    { path: "notes", name: "메모", perm: "site.notes_view", menu: true, element: <h2>메모 화면</h2> },
    { path: "secret", name: "비밀", perm: "site.secret", menu: true, element: <h2>비밀 화면</h2> },
    { path: "notes/:id", name: "메모 상세", perm: "site.notes_view", menu: false, element: <h2>메모 상세 화면</h2> },
  ];

  it("대시보드 바로 아래(메뉴의 첫 묶음)에 「사이트」 묶음 — 권한 있는 화면만, menu false 는 없다", async () => {
    site.SITE = { screens: SCREENS };
    try {
      renderLayout({ "admin.access": true, "settings.update": true, "site.notes_view": true, "site.secret": false });
      const nav = await screen.findByRole("navigation", { name: "관리자 메뉴" });
      const group = await within(nav).findByRole("list", { name: "사이트" });
      expect(within(group).getAllByRole("link").map((a) => [a.textContent, a.getAttribute("href")])).toEqual([["메모", "/admin/site/notes"]]);
      await within(nav).findByRole("link", { name: "사이트 설정" });
      expect(within(nav).getAllByRole("link")[0]).toHaveTextContent("메모");
    } finally {
      site.SITE = null;
    }
  });

  it("라우트는 권한과 관계없이 모두 있다 — menu false 는 주소로만 열리고, 막는 것은 서버다", async () => {
    site.SITE = { screens: SCREENS };
    try {
      renderLayout({ "admin.access": true, "site.notes_view": true }, "/admin/site/notes/7");
      expect(await screen.findByRole("heading", { name: "메모 상세 화면" })).toBeInTheDocument();
      cleanup();
      renderLayout({ "admin.access": true }, "/admin/site/secret");
      expect(await screen.findByRole("heading", { name: "비밀 화면" })).toBeInTheDocument();
      expect(within(screen.getByRole("navigation", { name: "관리자 메뉴" })).queryByRole("list", { name: "사이트" })).toBeNull();
    } finally {
      site.SITE = null;
    }
  });

  it("숨김 목록(hidden_menus)은 사이트 화면에 걸리지 않는다", async () => {
    site.SITE = { screens: SCREENS };
    try {
      mockApi((req) =>
        new URL(req.url).pathname === "/api/site"
          ? json(200, { name: "t", type: "cms", hidden_menus: ["notes", "site/notes", "settings"] })
          : json(200, { user: { id: "u1", email: "op@ondolith.test", role: "admin" }, can: { "admin.access": true, "settings.update": true, "site.notes_view": true } }),
      );
      renderWithQuery(
        <Routes>
          <Route path="/admin" element={<AdminLayout />}>{adminRoutes({ shop: false, orderView: false })}</Route>
        </Routes>,
        "/admin",
        { notice: true },
      );
      const nav = await screen.findByRole("navigation", { name: "관리자 메뉴" });
      // /api/me 를 읽은 뒤(묶음이 있다), /api/site 를 읽은 뒤(코어 화면은 숨었다)
      await within(nav).findByRole("list", { name: "사이트" });
      await vi.waitFor(() => expect(within(nav).queryByRole("link", { name: "사이트 설정" })).toBeNull());
      expect(within(within(nav).getByRole("list", { name: "사이트" })).getByRole("link", { name: "메모" })).toBeInTheDocument();
    } finally {
      site.SITE = null;
    }
  });

  it("예제 사이트(src/extension/example)의 메모 화면이 사이드바에 보이고 누르면 열린다", async () => {
    site.SITE = EXAMPLE;
    try {
      mockApi((req) =>
        new URL(req.url).pathname === "/api/admin/site/notes"
          ? json(200, { notes: [{ id: 1, body: "첫 메모" }] })
          : json(200, { user: { id: "u1", email: "op@ondolith.test", role: "operator" }, can: { "admin.access": true, "site.notes_view": true } }),
      );
      renderWithQuery(
        <Routes>
          <Route path="/admin" element={<AdminLayout />}>{adminRoutes({ shop: false, orderView: false })}</Route>
        </Routes>,
        "/admin",
        { notice: true },
      );
      const group = await screen.findByRole("list", { name: "사이트" });
      await userEvent.setup().click(within(group).getByRole("link", { name: "메모" }));
      expect(await screen.findByText("첫 메모")).toBeInTheDocument();
    } finally {
      site.SITE = null;
    }
  });

  it("SITE 가 없으면 사이트 키를 가져도 묶음이 없다", async () => {
    renderLayout({ "admin.access": true, "settings.update": true, "site.notes_view": true });
    const nav = await screen.findByRole("navigation", { name: "관리자 메뉴" });
    await within(nav).findByRole("link", { name: "사이트 설정" });
    expect(within(nav).queryByRole("list", { name: "사이트" })).toBeNull();
  });
});
