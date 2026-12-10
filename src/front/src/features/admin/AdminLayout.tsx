import type { ReactElement } from "react";
import { NavLink, Outlet, Route } from "react-router";
import { useLogout, useMe } from "@/features/auth/useMe";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { AttachmentsModPage } from "./AttachmentsModPage";
import { BoardEditPage } from "./BoardEditPage";
import { BoardFieldsPage } from "./BoardFieldsPage";
import { BoardsPage } from "./BoardsPage";
import { CommentsModPage } from "./CommentsModPage";
import { MailPage } from "./MailPage";
import { MenusPage } from "./MenusPage";
import { OplogPage } from "./OplogPage";
import { PageEditPage } from "./PageEditPage";
import { PagesPage } from "./PagesPage";
import { PostsModPage } from "./PostsModPage";
import { RolesPage } from "./RolesPage";
import { SettingsPage } from "./SettingsPage";
import { SystemPage } from "./SystemPage";
import { ThemesPage } from "./ThemesPage";
import { UserDetailPage } from "./UserDetailPage";
import { UserFieldsPage } from "./UserFieldsPage";
import { UserNewPage } from "./UserNewPage";
import { UsersPage } from "./UsersPage";

/**
 * 관리자 화면 표(1-B1 스펙 6절, 1-B2 스펙 9절). 라우트와 메뉴를 둘 다 여기서 만든다(D81). menu 가 false 면 라우트만.
 * 관리자 쿼리 키는 모두 ["admin", …] 아래 — 로그인·로그아웃이 지운다(adminCache.test).
 */
export const ADMIN_SCREENS: {
  path: "settings" | "mail" | "oplog" | "system" | "users" | "user-fields" | "roles" | "users/new" | "users/:id" | "pages" | "pages/new" | "pages/:id" | "boards" | "boards/new" | "boards/:id" | "boards/:id/fields" | "posts" | "comments" | "attachments" | "menus" | "themes";
  name: string;
  perm: "settings.update" | "log.view" | "settings.view" | "user.view" | "role.view" | "user.create" | "user.update" | "page.view" | "page.create" | "board.view" | "board.manage" | "comment.moderate" | "post.moderate" | "menu.manage" | "theme.view";
  menu: boolean;
  element: ReactElement;
}[] = [
  { path: "settings", name: "사이트 설정", perm: "settings.update", menu: true, element: <SettingsPage /> },
  { path: "mail", name: "메일 설정", perm: "settings.update", menu: true, element: <MailPage /> },
  { path: "oplog", name: "작업 로그", perm: "log.view", menu: true, element: <OplogPage /> },
  { path: "system", name: "시스템 정보", perm: "settings.view", menu: true, element: <SystemPage /> },
  { path: "users", name: "사용자", perm: "user.view", menu: true, element: <UsersPage /> },
  { path: "user-fields", name: "회원 항목", perm: "user.update", menu: true, element: <UserFieldsPage /> },
  { path: "roles", name: "역할", perm: "role.view", menu: true, element: <RolesPage /> },
  { path: "pages", name: "페이지", perm: "page.view", menu: true, element: <PagesPage /> },
  { path: "boards", name: "게시판", perm: "board.view", menu: true, element: <BoardsPage /> },
  { path: "posts", name: "글 관리", perm: "post.moderate", menu: true, element: <PostsModPage /> },
  { path: "comments", name: "댓글 관리", perm: "comment.moderate", menu: true, element: <CommentsModPage /> },
  { path: "attachments", name: "첨부 관리", perm: "post.moderate", menu: true, element: <AttachmentsModPage /> },
  { path: "menus", name: "메뉴", perm: "menu.manage", menu: true, element: <MenusPage /> },
  { path: "themes", name: "테마", perm: "theme.view", menu: true, element: <ThemesPage /> },
  { path: "users/new", name: "새 사용자", perm: "user.create", menu: false, element: <UserNewPage /> },
  { path: "users/:id", name: "사용자 상세", perm: "user.update", menu: false, element: <UserDetailPage /> },
  { path: "pages/new", name: "새 페이지", perm: "page.create", menu: false, element: <PageEditPage /> },
  { path: "pages/:id", name: "페이지 편집", perm: "page.view", menu: false, element: <PageEditPage /> },
  { path: "boards/new", name: "새 게시판", perm: "board.manage", menu: false, element: <BoardEditPage /> },
  { path: "boards/:id", name: "게시판 편집", perm: "board.view", menu: false, element: <BoardEditPage /> },
  { path: "boards/:id/fields", name: "게시판 필드", perm: "board.manage", menu: false, element: <BoardFieldsPage /> },
];

/** `/admin` 의 자식 라우트. 권한과 관계없이 모두 둔다 — 숨김은 메뉴만, 막는 것은 서버다. `/admin` 자체는 빈 대시보드(Q6, M-4: element 가 없으면 라우터가 경고한다). */
export const adminRoutes = (
  <>
    <Route index element={null} />
    {ADMIN_SCREENS.map((s) => <Route key={s.path} path={s.path} element={s.element} />)}
  </>
);

/** 관리자 셸: 제목, 메뉴(`/api/me` 의 can 이 true 인 항목만), 로그아웃, 하위 화면. */
export function AdminLayout() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const logout = useLogout();
  const can = useMe().data?.can;
  return (
    <main className="mx-auto max-w-3xl p-6">
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none">관리자</h1>
      <Button type="button" variant="outline" onClick={logout}>로그아웃</Button>
      <nav aria-label="관리자 메뉴" className="my-4">
        <ul className="flex flex-wrap gap-x-4 gap-y-1">
          {ADMIN_SCREENS.filter((s) => s.menu && can?.[s.perm] === true).map((s) => (
            <li key={s.path}>
              <NavLink to={`/admin/${s.path}`} className="underline aria-[current=page]:font-semibold">{s.name}</NavLink>
            </li>
          ))}
        </ul>
      </nav>
      <Outlet />
    </main>
  );
}
