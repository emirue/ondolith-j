import { useQuery } from "@tanstack/react-query";
import { lazy, Suspense, useEffect, type ReactElement } from "react";
import { NavLink, Outlet, Route } from "react-router";
import { useLogout, useMe } from "@/features/auth/useMe";
import { useSite } from "@/features/home/useSite";
import { api } from "@/shared/api/client";
import { LoadError } from "@/shared/api/load";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { LoadFailed } from "@/shared/ui/LoadFailed";
import { SITE } from "@site";
import { AppApiPage } from "./AppApiPage";
import { AttachmentsModPage } from "./AttachmentsModPage";
import { BackupPage } from "./BackupPage";
import { BoardEditPage } from "./BoardEditPage";
import { BoardFieldsPage } from "./BoardFieldsPage";
import { BoardsPage } from "./BoardsPage";
import { CommentsModPage } from "./CommentsModPage";
import { DashboardPage } from "./DashboardPage";
import { MailPage } from "./MailPage";
import { MenusPage } from "./MenusPage";
import { OplogPage } from "./OplogPage";
import { PageEditPage } from "./PageEditPage";
import { PagesPage } from "./PagesPage";
import { PostsModPage } from "./PostsModPage";
import { RolesPage } from "./RolesPage";
import { SeoPage } from "./SeoPage";
import { SettingsPage } from "./SettingsPage";
import { SmsPage } from "./SmsPage";
import { SocialPage } from "./SocialPage";
import { StoragePage } from "./StoragePage";
import { SystemPage } from "./SystemPage";
import { ThemeScreenPage } from "./ThemeScreenPage";
import { ThemesPage } from "./ThemesPage";
import { UserDetailPage } from "./UserDetailPage";
import { UserFieldsPage } from "./UserFieldsPage";
import { UserNewPage } from "./UserNewPage";
import { UsersPage } from "./UsersPage";

// 관리자 커머스 화면은 lazy chunk 하나다 — cms 사이트는 받지 않는다(3-A1 스펙 5.3, CQ12). 배포 뒤 옛 chunk 가 404 면 대체 화면
const ShopScreen = lazy(() => import("./shop").catch(() => ({ default: () => <LoadFailed name="쇼핑몰 관리" /> })));

/**
 * 관리자 화면 표(1-B1 스펙 6절, 1-B2 스펙 9절). 라우트와 메뉴를 둘 다 여기서 만든다(D81). menu 가 false 면 라우트만.
 * 관리자 쿼리 키는 모두 ["admin", …] 아래 — 로그인·로그아웃이 지운다(adminCache.test). shop 항목은 사이트 유형이 쇼핑몰일 때만 라우트·메뉴가 있다(3-A1 A1-14).
 * orders 항목(A-504·A-505)은 /api/site 의 order_view 일 때 — shop 과 「cms + 주문 있음」(3-F PF-27). 그 화면도 커머스 chunk 안이다(3-F Ruling 1).
 * site 항목(A-213)은 사이트 확장으로 빌드했을 때(@site 의 SITE 가 있을 때)만 라우트·메뉴가 있다(사이트 확장 스펙 2.7).
 */
export const ADMIN_SCREENS: {
  path: "settings" | "app-api" | "sms" | "seo" | "mail" | "oplog" | "system" | "backup" | "storage" | "social" | "users" | "user-fields" | "roles" | "users/new" | "users/:id" | "pages" | "pages/new" | "pages/:id" | "boards" | "boards/new" | "boards/:id" | "boards/:id/fields" | "posts" | "comments" | "attachments" | "menus" | "themes" | "theme-screens/:key" | "shop/products" | "shop/categories" | "shop/products/new" | "shop/products/:id" | "shop/terms" | "shop/policy" | "shop/payment" | "shop/payments" | "shop/webhooks" | "shop/orders" | "shop/orders/:orderNo" | "shop/stock" | "shop/products/:id/labels" | "shop/orders/:orderNo/pick";
  name: string;
  perm: "settings.update" | "log.view" | "settings.view" | "user.view" | "role.view" | "user.create" | "user.update" | "page.view" | "page.create" | "board.view" | "board.manage" | "comment.moderate" | "post.moderate" | "menu.manage" | "theme.view" | "theme.edit_content" | "product.view" | "product.manage" | "payment.view" | "order.view" | "order.update";
  menu: boolean;
  shop?: true;
  orders?: true;
  site?: true;
  element: ReactElement;
}[] = [
  { path: "settings", name: "사이트 설정", perm: "settings.update", menu: true, element: <SettingsPage /> },
  { path: "seo", name: "검색 노출", perm: "settings.update", menu: true, element: <SeoPage /> },
  { path: "mail", name: "메일 설정", perm: "settings.update", menu: true, element: <MailPage /> },
  { path: "oplog", name: "작업 로그", perm: "log.view", menu: true, element: <OplogPage /> },
  { path: "system", name: "시스템 정보", perm: "settings.view", menu: true, element: <SystemPage /> },
  { path: "backup", name: "백업", perm: "settings.update", menu: true, element: <BackupPage /> },
  { path: "storage", name: "파일 저장소", perm: "settings.update", menu: true, element: <StoragePage /> },
  { path: "social", name: "소셜 로그인", perm: "settings.update", menu: true, element: <SocialPage /> },
  { path: "app-api", name: "커스텀 API", perm: "settings.update", menu: true, site: true, element: <AppApiPage /> },
  { path: "sms", name: "문자(SMS)", perm: "settings.update", menu: true, site: true, element: <SmsPage /> },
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
  { path: "shop/orders", name: "주문", perm: "order.view", menu: true, orders: true, element: <ShopScreen screen="orders" /> },
  { path: "shop/payment", name: "결제 설정", perm: "settings.update", menu: true, shop: true, element: <ShopScreen screen="payment" /> },
  { path: "shop/payments", name: "결제 목록", perm: "payment.view", menu: true, shop: true, element: <ShopScreen screen="payments" /> },
  { path: "shop/webhooks", name: "웹훅 이력", perm: "payment.view", menu: true, shop: true, element: <ShopScreen screen="webhooks" /> },
  { path: "shop/terms", name: "약관", perm: "settings.update", menu: true, shop: true, element: <ShopScreen screen="terms" /> },
  { path: "shop/policy", name: "커머스 정책", perm: "settings.update", menu: true, shop: true, element: <ShopScreen screen="policy" /> },
  { path: "shop/products", name: "상품", perm: "product.view", menu: true, shop: true, element: <ShopScreen screen="products" /> },
  { path: "shop/stock", name: "재고", perm: "product.view", menu: true, shop: true, element: <ShopScreen screen="stock" /> },
  { path: "shop/categories", name: "카테고리", perm: "product.manage", menu: true, shop: true, element: <ShopScreen screen="categories" /> },
  { path: "users/new", name: "새 사용자", perm: "user.create", menu: false, element: <UserNewPage /> },
  { path: "users/:id", name: "사용자 상세", perm: "user.update", menu: false, element: <UserDetailPage /> },
  { path: "pages/new", name: "새 페이지", perm: "page.create", menu: false, element: <PageEditPage /> },
  { path: "pages/:id", name: "페이지 편집", perm: "page.view", menu: false, element: <PageEditPage /> },
  { path: "boards/new", name: "새 게시판", perm: "board.manage", menu: false, element: <BoardEditPage /> },
  { path: "boards/:id", name: "게시판 편집", perm: "board.view", menu: false, element: <BoardEditPage /> },
  { path: "boards/:id/fields", name: "게시판 필드", perm: "board.manage", menu: false, element: <BoardFieldsPage /> },
  // 테마가 선언한 화면(A-212, 6-J2). 메뉴는 이 표가 아니라 「테마 설정」 묶음이 목록 API 로 그린다 — 메뉴 숨김(FR-720) 대상도 아니다(원문 D41 4절)
  { path: "theme-screens/:key", name: "테마 화면", perm: "theme.edit_content", menu: false, element: <ThemeScreenPage /> },
  { path: "shop/products/new", name: "새 상품", perm: "product.manage", menu: false, shop: true, element: <ShopScreen screen="productNew" /> },
  { path: "shop/products/:id", name: "상품 편집", perm: "product.view", menu: false, shop: true, element: <ShopScreen screen="product" /> },
  { path: "shop/products/:id/labels", name: "QR 라벨", perm: "product.view", menu: false, shop: true, element: <ShopScreen screen="labels" /> },
  { path: "shop/orders/:orderNo", name: "주문 상세", perm: "order.view", menu: false, orders: true, element: <ShopScreen screen="order" /> },
  // 피킹은 cms + 주문 있음에 없다 — 서버 경로가 shop 에서만 등록된다(3-I PI-1)
  { path: "shop/orders/:orderNo/pick", name: "피킹 대조", perm: "order.update", menu: false, shop: true, element: <ShopScreen screen="pick" /> },
];

/** 사이트 응답에서 관리 화면 표지 둘. 읽기 실패·읽는 중은 둘 다 거짓이다. 라우트(AdminGate)와 메뉴(AdminLayout)가 같은 판정을 쓴다. */
export type AdminSite = { shop: boolean; orderView: boolean };
export const adminSite = (site?: { type?: string; order_view?: boolean }): AdminSite => ({ shop: site?.type === "shop", orderView: site?.order_view === true });
const opens = (s: (typeof ADMIN_SCREENS)[number], site: AdminSite) => (s.site ? SITE !== null : s.shop ? site.shop : s.orders ? site.orderView : true);

/**
 * `/admin` 의 자식 라우트. 권한과 관계없이 모두 둔다 — 숨김은 메뉴만, 막는 것은 서버다. `/admin` 자체는 대시보드(A-101, 3-J PJ-8). 주문 위젯은 커머스 chunk 의 화면이다(PJ-6).
 * shop 이 아니면 shop 항목의 라우트가 없다 — 다른 없는 주소처럼 「찾을 수 없습니다」이고 커머스 chunk 를 받지 않는다(3-A1 스펙 5.3). orders 항목은 orderView 일 때.
 * 사이트 화면(@site 의 SITE)은 /admin/site/ 아래에 모두 둔다(사이트 확장 스펙 2.7).
 */
export function adminRoutes(site: AdminSite): ReactElement {
  return (
    <>
      <Route index element={<DashboardPage site={site} orders={<ShopScreen screen="dashboardOrders" />} />} />
      {ADMIN_SCREENS.filter((s) => opens(s, site)).map((s) => <Route key={s.path} path={s.path} element={s.element} />)}
      {SITE?.screens.map((s) => <Route key={`site/${s.path}`} path={`site/${s.path}`} element={s.element} />)}
    </>
  );
}

/**
 * 관리자 셸: 제목, 메뉴(`/api/me` 의 can 이 true 이고 A-201 에서 숨기지 않은 항목만 — 숨긴 화면도 라우트는 있다, FR-720), 로그아웃, 하위 화면.
 * 사이트 화면은 메뉴 맨 앞(대시보드 바로 아래)의 「사이트」 묶음이다 — 메뉴 숨김은 코어 화면에만 걸린다(사이트 확장 스펙 2.7).
 */
export function AdminLayout() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const logout = useLogout();
  const can = useMe().data?.can;
  const siteData = useSite().data;
  // site 읽기에 실패하면 쇼핑몰이 아니고 주문도 없고 숨긴 메뉴도 없는 것으로 본다
  const site = adminSite(siteData);
  const hidden = siteData?.hidden_menus ?? [];
  const siteMenu = SITE?.screens.filter((s) => s.menu && can?.[s.perm] === true) ?? [];
  // 테마 화면(6-J2): can 은 부를지만 정한다 — 화면 범위만 있어도 참이라(J1 검토 M-6) 그리는 항목은 서버가 화면마다 판정한 목록뿐이다.
  // 키가 ["admin", "themes"] 아래라 테마 켜기·올리기·지우기(ThemesPage 의 무효화)가 이 목록도 다시 읽게 한다. 읽기 실패는 메뉴가 없는 것으로 본다
  const themeScreens = useQuery({
    queryKey: ["admin", "themes", "screens"],
    enabled: can?.["theme.edit_content"] === true,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/theme-screens");
      if (!response.ok) throw new LoadError(response.status);
      return data?.screens ?? [];
    },
  }).data ?? [];
  // FR-721: 파일을 끄는 동안 칸 밖에 놓아도 브라우저가 파일을 열지 않게. 칸이 먼저 받은 끌기(기본 동작을 막음)와 파일이 아닌 끌기는 건드리지 않는다
  useEffect(() => {
    const guard = (e: DragEvent) => {
      if (e.defaultPrevented || !e.dataTransfer?.types.includes("Files")) return;
      e.preventDefault();
      e.dataTransfer.dropEffect = "none";
    };
    window.addEventListener("dragover", guard);
    window.addEventListener("drop", guard);
    return () => {
      window.removeEventListener("dragover", guard);
      window.removeEventListener("drop", guard);
    };
  }, []);
  return (
    <main className="mx-auto max-w-3xl p-6">
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none print:hidden">관리자</h1>
      {/* 인쇄(QR 라벨)에는 화면만 찍는다 — 셸을 숨긴다 */}
      <Button type="button" variant="outline" className="print:hidden" onClick={logout}>로그아웃</Button>
      <nav aria-label="관리자 메뉴" className="my-4 print:hidden">
        {siteMenu.length > 0 && (
          <div className="mb-1 flex flex-wrap gap-x-4 gap-y-1">
            <span id="site-screens-menu" className="font-medium">사이트</span>
            <ul aria-labelledby="site-screens-menu" className="flex flex-wrap gap-x-4 gap-y-1">
              {siteMenu.map((s) => (
                <li key={s.path}>
                  <NavLink to={`/admin/site/${s.path}`} className="underline aria-[current=page]:font-semibold">{s.name}</NavLink>
                </li>
              ))}
            </ul>
          </div>
        )}
        <ul className="flex flex-wrap gap-x-4 gap-y-1">
          {ADMIN_SCREENS.filter((s) => s.menu && can?.[s.perm] === true && opens(s, site) && !hidden.includes(s.path)).map((s) => (
            <li key={s.path}>
              <NavLink to={`/admin/${s.path}`} className="underline aria-[current=page]:font-semibold">{s.name}</NavLink>
            </li>
          ))}
        </ul>
        {themeScreens.length > 0 && (
          <div className="mt-1 flex flex-wrap gap-x-4 gap-y-1">
            <span id="theme-screens-menu" className="font-medium">테마 설정</span>
            <ul aria-labelledby="theme-screens-menu" className="flex flex-wrap gap-x-4 gap-y-1">
              {themeScreens.map((s) => (
                <li key={s.key}>
                  <NavLink to={`/admin/theme-screens/${s.key}`} className="underline aria-[current=page]:font-semibold">{s.title}</NavLink>
                </li>
              ))}
            </ul>
          </div>
        )}
      </nav>
      {/* 커머스 chunk 를 받는 동안 메뉴·제목은 남긴다 */}
      <Suspense fallback={null}>
        <Outlet />
      </Suspense>
    </main>
  );
}
