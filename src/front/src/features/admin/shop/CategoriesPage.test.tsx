import { useQueryClient, type QueryClient } from "@tanstack/react-query";
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { CategoriesPage, VIEW_HINT } from "./CategoriesPage";

afterEach(() => vi.unstubAllGlobals());

const U = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
type Item = { id: string; name: string; slug: string; parent_id: string | null; sort_order: number };
const item = (n: number, name: string, over: Partial<Item> = {}): Item => ({ id: U(n), name, slug: `c${n}`, parent_id: null, sort_order: 0, ...over });
const CLOTHES = item(1, "옷", { slug: "clothes" });
const SHIRTS = item(3, "셔츠", { slug: "shirts", parent_id: U(1) });

const problem = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });

let client: QueryClient;
function Grab() {
  client = useQueryClient();
  return null;
}

type Sent = { path: string; body: unknown };

/** GET 은 items 를 낸다. POST 는 sent 에 쌓고 post 가 답한다(기본 204). */
function renderCategories({ items = [] as Item[], post = (_s: Sent): Response => new Response(null, { status: 204 }) } = {}) {
  const sent: Sent[] = [];
  const f = mockApi(async (req) => {
    if (req.method === "GET") return json(200, { items });
    const text = await req.text();
    const s = { path: new URL(req.url).pathname, body: text ? JSON.parse(text) : null };
    sent.push(s);
    return post(s);
  });
  renderWithQuery(
    <>
      <Grab />
      <CategoriesPage />
    </>,
    "/admin/shop/categories",
    { notice: true },
  );
  return { f, sent };
}

// 목록 GET 만 센다 — 화면이 권한(/api/me)도 읽는다(3-A2 안내 한 줄)
const gets = (f: ReturnType<typeof mockApi>) => f.mock.calls.filter(([r]) => r.method === "GET" && new URL(r.url).pathname === "/api/admin/shop/categories").length;
const list = async () => within(await screen.findByRole("list", { name: "카테고리 목록" }));
const namesOf = (l: ReturnType<typeof within>) => l.getAllByRole("listitem").map((li: HTMLElement) => li.querySelector(":scope > div > span")?.textContent);
const rowOf = async (name: string) => within((await list()).getByText(name).closest("li")!);
const parentOptions = () => within(screen.getByRole("combobox", { name: "상위 카테고리" })).getAllByRole("option").map((o) => o.textContent);

describe("CategoriesPage", () => {
  it("목록은_부모_사슬로_들여쓴_트리이고_이름은_글자다", async () => {
    renderCategories({ items: [CLOTHES, item(2, "<b>x</b>"), SHIRTS] });
    const l = await list();
    expect(namesOf(l)).toEqual(["옷", "셔츠", "<b>x</b>"]);
    // 셔츠는 옷 li 안의 하위 목록에 있다
    const clothes = await rowOf("옷");
    expect(clothes.getByRole("list")).toContainElement(clothes.getByText("셔츠"));
    expect(clothes.getByText("clothes").tagName).toBe("CODE");
    expect(document.querySelector("b")).toBeNull();
    expect(l.queryAllByRole("link")).toHaveLength(0);
  });

  it("DB_에_고리가_있어도_목록이_멈추지_않고_그린다", async () => {
    renderCategories({ items: [item(1, "가", { parent_id: U(2) }), item(2, "나", { parent_id: U(1) }), item(3, "다")] });
    const l = await list();
    expect(namesOf(l)).toEqual(["다", "가", "나"]);
    expect(parentOptions()).toEqual(["최상위", "다", "가", "— 나"]);
  });

  it("만들기는_이름_주소_상위_순서를_보내고_목록을_다시_읽는다", async () => {
    const { f, sent } = renderCategories({ items: [CLOTHES, SHIRTS], post: () => json(201, { id: U(9) }) });
    const u = userEvent.setup();
    await list();
    expect(parentOptions()).toEqual(["최상위", "옷", "— 셔츠"]);
    expect(screen.getByRole("combobox", { name: "상위 카테고리" })).toHaveValue("");
    await u.type(screen.getByLabelText("이름"), "바지");
    await u.type(screen.getByLabelText("주소"), "pants");
    await u.selectOptions(screen.getByRole("combobox", { name: "상위 카테고리" }), U(1));
    await u.type(screen.getByLabelText("순서"), "2");
    await u.click(screen.getByRole("button", { name: "추가" }));
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(sent[0]).toEqual({ path: "/api/admin/shop/categories", body: { name: "바지", slug: "pants", parent_id: U(1), sort_order: 2 } });
    await waitFor(() => expect(gets(f)).toBe(2));
    expect(screen.getByTestId("notice")).toHaveTextContent("카테고리를 추가했습니다");
  });

  it("고치기_본문에_slug_가_없고_주소는_글자로만_보인다", async () => {
    const { sent } = renderCategories({ items: [CLOTHES, SHIRTS] });
    const u = userEvent.setup();
    await u.click((await rowOf("셔츠")).getByRole("button", { name: "고치기" }));
    const name = screen.getByLabelText("이름");
    expect(name).toHaveValue("셔츠");
    expect(screen.queryByLabelText("주소")).toBeNull();
    const form = within(screen.getByRole("button", { name: "저장" }).closest("form")!);
    expect(form.getByText("shirts").tagName).toBe("CODE");
    expect(screen.getByRole("combobox", { name: "상위 카테고리" })).toHaveValue(U(1));
    await u.clear(name);
    await u.type(name, "셔츠2");
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(sent[0]).toEqual({ path: `/api/admin/shop/categories/${U(3)}`, body: { name: "셔츠2", parent_id: U(1), sort_order: 0 } });
  });

  it("삭제는_확인_뒤_보내고_409_는_서버_문구", async () => {
    const detail = "상품이나 하위 카테고리가 있는 카테고리는 삭제할 수 없습니다";
    const { sent } = renderCategories({ items: [CLOTHES, SHIRTS], post: () => problem(409, { status: 409, detail }) });
    const u = userEvent.setup();
    const row = await rowOf("옷");
    await u.click(row.getAllByRole("button", { name: "삭제" })[0]!);
    const dialog = await screen.findByRole("alertdialog", { name: "카테고리를 지울까요?" });
    expect(sent).toHaveLength(0);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(sent[0]!.path).toBe(`/api/admin/shop/categories/${U(1)}/delete`);
    expect(await screen.findByRole("alert")).toHaveTextContent(detail);
  });

  it("422_는_그_칸_옆이다", async () => {
    renderCategories({
      items: [CLOTHES],
      post: () => problem(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { slug: "예약된 주소입니다", parent_id: "없는 상위 카테고리입니다" } }),
    });
    const u = userEvent.setup();
    await list();
    await u.type(screen.getByLabelText("이름"), "관리");
    await u.type(screen.getByLabelText("주소"), "admin");
    await u.click(screen.getByRole("button", { name: "추가" }));
    expect(await screen.findByText("예약된 주소입니다")).toHaveAttribute("id", "slug-error");
    expect(screen.getByLabelText("주소")).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByRole("combobox", { name: "상위 카테고리" })).toHaveAccessibleDescription("없는 상위 카테고리입니다");
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("product_view_가_없으면_안내_한_줄", async () => {
    const answer = (can: Record<string, boolean>) =>
      mockApi((req) => (new URL(req.url).pathname === "/api/me" ? json(200, { can }) : json(200, { items: [CLOTHES] })));
    answer({ "product.manage": true });
    const { unmount } = renderWithQuery(<CategoriesPage />, "/admin/shop/categories", { notice: true });
    await list();
    expect(await screen.findByText(VIEW_HINT)).toBeInTheDocument();
    expect(VIEW_HINT).toBe("상품 목록과 편집 화면을 열려면 「상품 보기」(product.view) 권한도 있어야 합니다");
    unmount();
    answer({ "product.manage": true, "product.view": true });
    renderWithQuery(<CategoriesPage />, "/admin/shop/categories", { notice: true });
    await list();
    await waitFor(() => expect(screen.queryByText(VIEW_HINT)).toBeNull());
  });

  it("쿼리_키는_admin_shop_categories", async () => {
    renderCategories({ items: [CLOTHES] });
    await list();
    expect(client.getQueryData(["admin", "shop", "categories"])).toEqual({ items: [CLOTHES] });
    client.removeQueries({ queryKey: ["admin"] });
    expect(client.getQueryData(["admin", "shop", "categories"])).toBeUndefined();
  });
});
