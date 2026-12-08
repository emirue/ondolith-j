import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router";
import { afterEach, expect, it, vi } from "vitest";
import { NoticeProvider } from "@/shared/ui/notice";
import { json, mockApi } from "@/test-api";
import { BoardEditPage } from "./BoardEditPage";
import { BoardsPage } from "./BoardsPage";
import { MenusPage } from "./MenusPage";
import { OplogPage } from "./OplogPage";
import { PageEditPage } from "./PageEditPage";
import { PagesPage } from "./PagesPage";
import { RolesPage } from "./RolesPage";
import { SystemPage } from "./SystemPage";
import { ThemesPage } from "./ThemesPage";
import { UserDetailPage } from "./UserDetailPage";
import { UsersPage } from "./UsersPage";

const ID = "00000000-0000-0000-0000-0000000000d1";
const ROLE = { id: "00000000-0000-0000-0000-0000000000a2", key: "editor", name: "편집자", is_superuser: false };

afterEach(() => vi.unstubAllGlobals());

/**
 * 계정에 묶인 관리자 데이터는 모두 ["admin", …] 키 아래에 둔다 — 로그인·로그아웃이 지우는 키다(useLogout·LoginPage).
 * 쿼리마다 gcTime 을 기억해야 하는 방식이면 하나만 잊어도 같은 탭의 다음 계정에게 앞 사람 데이터가 보인다(1-B1 최종 검토 I-1).
 */
it("관리자 화면의 쿼리는 모두 admin 키 아래에 있어 로그아웃 때 함께 지워진다", async () => {
  mockApi((req) => {
    const path = new URL(req.url).pathname;
    if (path === "/api/admin/system") return json(200, { version: "0.1.0", migrations: [], pending_count: 0, database: { server_version: "18" } });
    if (path === "/api/admin/pages") return json(200, { items: [], page: 1, page_size: 50, has_next: false });
    // 상세 화면도 같은 :id 를 읽는다
    if (path === `/api/admin/pages/${ID}`) {
      return json(200, { id: ID, slug: "about", title: "소개", status: "draft", body_html: "<p>상세 본문</p>", updated_at: "2026-11-24T01:02:03.123456Z" });
    }
    if (path === "/api/admin/users") return json(200, { items: [], page: 1, page_size: 50, has_next: false });
    if (path === `/api/admin/users/${ID}`) {
      return json(200, { id: ID, email: "target@ondolith.test", display_name: "대상", is_active: true, roles: [ROLE], assignable_roles: [ROLE] });
    }
    if (path === "/api/admin/roles") {
      return json(200, { roles: [{ ...ROLE, description: "", permissions: [{ key: "log.view", effective: true }] }], permissions: [{ key: "log.view", description: "" }] });
    }
    // 바꾸는 단추(useSave)까지 그리게 can 을 모두 준다
    if (path === "/api/me") return json(200, { can: { "user.update": true, "role.assign": true, "role.manage": true, "board.manage": true } });
    if (path === "/api/admin/boards") return json(200, { items: [{ id: ID, name: "자유", slug: "free", grant_count: 0 }] });
    if (path === `/api/admin/boards/${ID}`) return json(200, { id: ID, name: "자유", slug: "free", skin: "default", per_page: 20, grant_count: 0 });
    if (path === "/api/admin/themes") return json(200, { items: [], active_key: "default", effective_key: "default", dev_build: false });
    return json(200, { items: [], page: 1, page_size: 100, total: 0 });
  });
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[`/admin/users/${ID}`]}>
        <NoticeProvider>
          <Routes>
            <Route path="/admin/users/:id" element={<><OplogPage /><SystemPage /><UsersPage /><UserDetailPage /><RolesPage /><PagesPage /><PageEditPage /><MenusPage /><ThemesPage /><BoardsPage /><BoardEditPage /></>} />
          </Routes>
        </NoticeProvider>
      </MemoryRouter>
    </QueryClientProvider>,
  );
  await screen.findByRole("table", { name: "작업 로그" });
  await screen.findByRole("table", { name: "마이그레이션" });
  await screen.findByRole("table", { name: "사용자 목록" });
  await screen.findByRole("table", { name: "페이지 목록" });
  await screen.findByText("target@ondolith.test");
  await screen.findByRole("region", { name: "편집자" });
  await screen.findAllByRole("button", { name: "빼기" });
  await screen.findByText("상세 본문");
  await screen.findByRole("heading", { name: "메뉴" });
  await screen.findByRole("table", { name: "테마 목록" });
  await screen.findByRole("table", { name: "게시판 목록" });
  await screen.findByDisplayValue("자유");
  const keys = client.getQueryCache().findAll().map((q) => q.queryKey);
  expect(keys.filter((k) => k[0] === "admin").length).toBeGreaterThanOrEqual(8);
  expect(keys).toContainEqual(["admin", "pages", 1]);
  expect(keys).toContainEqual(["admin", "page", ID]);
  expect(keys).toContainEqual(["admin", "menus"]);
  expect(keys).toContainEqual(["admin", "themes"]);
  expect(keys).toContainEqual(["admin", "boards"]);
  expect(keys).toContainEqual(["admin", "board", ID]);
  // 사용자 목록은 can 을 읽으려고 /api/me 를 쓴다 — ["me"] 는 관리자 데이터가 아니고, 로그인·로그아웃이 ["admin"] 과 함께 지운다
  expect(keys.filter((k) => k[0] !== "admin")).toEqual([["me"]]);
  client.removeQueries({ queryKey: ["admin"] });
  client.removeQueries({ queryKey: ["me"] });
  expect(client.getQueryCache().findAll()).toEqual([]);
});
