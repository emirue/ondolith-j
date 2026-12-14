import { act, cleanup, screen, waitFor, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { adminSite } from "./AdminLayout";
import { DashboardPage } from "./DashboardPage";
import { DashboardOrders } from "./shop/DashboardOrders";

afterEach(() => vi.unstubAllGlobals());

const AT = "2026-12-15T03:04:05Z";
const EMPTY = "위 메뉴에서 관리할 항목을 고르세요";
const FULL = { name: "시험 상점", owner: "대표", reg_no: "000-00-00000", sales_no: "제0000-시험-0000호", address: "시험시 시험로 1", phone: "000-0000-0000", email: "shop@ondolith.test", privacy_on: "책임자" };
const post = (n: number, over: Record<string, unknown> = {}) => ({ board_slug: "p3j-free", id: `00000000-0000-0000-0000-00000000000${n}`, title: `글 ${n}`, author_name: `작성자 ${n}`, created_at: AT, ...over });
const order = (n: number) => ({ order_no: `20261215-000${n}`, status: "paid", total_amount: 12000 * n, created_at: AT, receiver_name: `받는 사람 ${n}`, member: true, item_count: 1, first_item_name: "상품" });

type Options = { site?: { type: string; order_view?: boolean; business?: Record<string, string> }; can?: Record<string, boolean>; posts?: unknown[] | null; orders?: unknown[] };

/** 대시보드를 그린다. site 는 /api/site 응답이고 AdminLayout 과 같은 판정(adminSite)으로 넘긴다. posts 가 null 이면 최근 글 읽기가 500 이다. */
function renderDashboard({ site = { type: "cms" }, can = {}, posts = [], orders = [] }: Options = {}) {
  const f = mockApi((req) => {
    const path = new URL(req.url).pathname;
    if (path === "/api/me") return json(200, { user: { email: "op@ondolith.test" }, can });
    if (path === "/api/site") return json(200, { name: "내 사이트", ...site });
    if (path === "/api/admin/dashboard") return posts ? json(200, { posts }) : json(500, { status: 500 });
    if (path === "/api/admin/shop/orders") return json(200, { page: 1, has_next: false, items: orders });
    return json(404, {});
  });
  renderWithQuery(<DashboardPage site={adminSite(site)} orders={<DashboardOrders />} />, "/admin");
  return f;
}

const called = (f: ReturnType<typeof mockApi>, path: string) => f.mock.calls.filter(([r]) => new URL(r.url).pathname === path);
/** /api/me·/api/site·대시보드가 온 뒤 — 없음을 단언하기 전에(오기 전에도 없어 헛통과한다) */
async function loaded(f: ReturnType<typeof mockApi>) {
  await waitFor(() => ["/api/me", "/api/site", "/api/admin/dashboard"].forEach((p) => expect(called(f, p), p).toHaveLength(1)));
  await act(() => new Promise((r) => setTimeout(r, 20)));
}
const section = async (name: string) => (await screen.findByRole("heading", { level: 3, name })).closest("section")!;
const reset = () => {
  cleanup();
  vi.unstubAllGlobals();
};

describe("대시보드(A-101)", () => {
  it("P3J_6_order_view_거짓이거나_order_view_권한이_없으면_주문_요청이_0건", async () => {
    const cases = [
      [{ type: "cms", order_view: false }, { "order.view": true }],
      [{ type: "shop", order_view: true, business: FULL }, { "product.view": true }],
    ] as const;
    for (const [site, can] of cases) {
      const f = renderDashboard({ site, can, posts: [post(1)] });
      await loaded(f);
      expect(called(f, "/api/admin/shop/orders"), JSON.stringify(site)).toHaveLength(0);
      expect(screen.queryByRole("heading", { level: 3, name: "최근 주문" })).toBeNull();
      reset();
    }
  });

  it("P3J_6_권한과_order_view_면_다섯_줄_주문번호는_A_505_링크", async () => {
    const f = renderDashboard({ site: { type: "cms", order_view: true }, can: { "order.view": true }, orders: [1, 2, 3, 4, 5, 6, 7].map(order) });
    const box = await section("최근 주문");
    const rows = await within(box).findAllByRole("listitem");
    expect(rows).toHaveLength(5);
    expect(within(rows[0]).getByRole("link", { name: "20261215-0001" })).toHaveAttribute("href", "/admin/shop/orders/20261215-0001");
    expect(rows[0]).toHaveTextContent("결제완료");
    expect(rows[0]).toHaveTextContent("12,000원");
    expect(rows[0]).toHaveTextContent(new Date(AT).toLocaleDateString());
    expect(rows[4]).toHaveTextContent("20261215-0005");
    // 받은 수령인 이름은 그리지 않는다(스펙 PJ-6)
    expect(box).not.toHaveTextContent("받는 사람");
    expect(called(f, "/api/admin/shop/orders")).toHaveLength(1);
  });

  it("P3J_5_최근_글은_제목_링크_작성자_없으면_이름_없음", async () => {
    renderDashboard({ posts: [post(1), post(2, { author_name: null })] });
    const box = await section("최근 글");
    const rows = within(box).getAllByRole("listitem");
    expect(rows).toHaveLength(2);
    expect(within(rows[0]).getByRole("link", { name: "글 1" })).toHaveAttribute("href", "/board/p3j-free/00000000-0000-0000-0000-000000000001");
    expect(rows[0]).toHaveTextContent("작성자 1");
    expect(rows[0]).toHaveTextContent(new Date(AT).toLocaleDateString());
    expect(rows[1]).toHaveTextContent("이름 없음");
    expect(screen.queryByText(EMPTY)).toBeNull();
  });

  it("P3J_7_shop_에_빈_의무_칸이면_경고_cms_와_팩스_업무시간만_빈_것은_없음", async () => {
    renderDashboard({ site: { type: "shop", business: { ...FULL, owner: "", phone: "" } }, can: { "settings.update": true } });
    const warning = await screen.findByText(/^사업자 정보가 비어 있습니다: 대표자명, 전화번호 — 전자상거래법 표시 의무 항목입니다/);
    expect(within(warning).getByRole("link", { name: "사이트 설정" })).toHaveAttribute("href", "/admin/settings");
    // 경고는 맨 위 — 제목 바로 다음
    expect(screen.getByRole("heading", { level: 2, name: "대시보드" }).nextElementSibling).toBe(warning);
    reset();
    // settings.update 가 없으면 링크 없이 경고만
    let f = renderDashboard({ site: { type: "shop", business: { ...FULL, owner: "" } } });
    await screen.findByText(/^사업자 정보가 비어 있습니다: 대표자명 — /);
    await loaded(f);
    expect(screen.queryByRole("link", { name: "사이트 설정" })).toBeNull();
    reset();
    for (const site of [{ type: "cms" }, { type: "shop", business: { ...FULL, fax: "", hours: "" } }]) {
      f = renderDashboard({ site, can: { "settings.update": true } });
      await loaded(f);
      expect(screen.queryByText(/사업자 정보가 비어 있습니다/), JSON.stringify(site)).toBeNull();
      reset();
    }
  });

  it("P3J_10_위젯이_없으면_위_메뉴에서_안내", async () => {
    renderDashboard();
    expect(await screen.findByText(EMPTY)).toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 2, name: "대시보드" })).toBeInTheDocument();
    expect(screen.queryByRole("heading", { level: 3 })).toBeNull();
    reset();
    // 최근 글 읽기가 실패하면 실패 한 줄이고 안내는 없다(계획 해석 5)
    let f = renderDashboard({ posts: null });
    expect(await screen.findByText("최근 글을 불러오지 못했습니다")).toBeInTheDocument();
    await loaded(f);
    expect(screen.queryByText(EMPTY)).toBeNull();
    reset();
    // 주문 위젯만 있어도 위젯이 있다
    f = renderDashboard({ site: { type: "shop", order_view: true, business: FULL }, can: { "order.view": true } });
    await section("최근 주문");
    await loaded(f);
    expect(screen.queryByText(EMPTY)).toBeNull();
  });
});
