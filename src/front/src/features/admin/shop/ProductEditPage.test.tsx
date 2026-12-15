import { cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { won } from "@/shared/lib/won";
import { json, LocationProbe, mockApi, renderWithQuery } from "@/test-api";
import { VIEW_HINT } from "./CategoriesPage";
import { ProductEditPage } from "./ProductEditPage";

afterEach(() => vi.unstubAllGlobals());

const U = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
const ID = U(100);
const NEW_ID = U(101);
const MANAGER = { "product.view": true, "product.manage": true };
const CLOTHES = { id: U(1), name: "옷", slug: "clothes", parent_id: null, sort_order: 0 };
const PANTS = { id: U(2), name: "바지", slug: "pants", parent_id: null, sort_order: 1 };
const SHIRTS = { id: U(3), name: "셔츠", slug: "shirts", parent_id: U(1), sort_order: 0 };
// 서버 정렬 순(sort_order) — 트리 순서는 옷, 셔츠, 바지다
const CATEGORIES = [CLOTHES, PANTS, SHIRTS];
const DETAIL = {
  id: ID, name: "시험 상품", slug: "p3a2-shirt", description: "설명", base_price: 12000, is_visible: false,
  category_ids: [U(3)], categories: CATEGORIES, options: [],
  variants: [{ id: U(200), option_values: {}, sku: null, barcode: null, price_delta: 0, stock: 0, is_visible: true, in_options: true }], images: [],
};
const BASE_PRICE_ERROR = "판매 중인 조합의 가격(기본가 + 차액)이 0원 아래이거나 상한을 넘습니다";

const problem = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });
const NO_CONTENT = () => new Response(null, { status: 204 });

type Sent = { path: string; body: unknown };

/** GET 은 카테고리면 items, 그 밖은 상세를 낸다. POST 는 post 가 답하고 sent 에 쌓인다. GET 경로는 gets 에 쌓인다. */
function renderEdit({
  can = MANAGER as Record<string, boolean>,
  detail = DETAIL as Record<string, unknown>,
  post = (_s: Sent): Response | Promise<Response> => NO_CONTENT(),
  route = `/admin/shop/products/${ID}`,
} = {}) {
  const sent: Sent[] = [];
  const gets: string[] = [];
  mockApi(async (req) => {
    const path = new URL(req.url).pathname;
    if (path === "/api/me") return json(200, { can });
    if (req.method === "GET") {
      gets.push(path);
      return path === "/api/admin/shop/categories" ? json(200, { items: CATEGORIES }) : json(200, { ...detail, id: path.split("/").at(-1) });
    }
    const text = await req.text();
    const s = { path, body: text ? JSON.parse(text) : null };
    sent.push(s);
    return post(s);
  });
  renderWithQuery(
    <Routes>
      <Route path="/admin/shop/products/new" element={<><ProductEditPage /><LocationProbe /></>} />
      <Route path="/admin/shop/products/:id" element={<><ProductEditPage /><LocationProbe /></>} />
      <Route path="/admin/shop/products" element={<LocationProbe />} />
    </Routes>,
    route,
    { notice: true },
  );
  return { sent, gets };
}

const categoryGroup = async () => within(await screen.findByRole("group", { name: "카테고리" }));

/** 권한(/api/me)이 실려 입력이 켜질 때까지 — 단추는 product.manage 일 때만 있다 */
const ready = (name: string) => screen.findByRole("button", { name });

async function fillNew(price = "12000") {
  const u = userEvent.setup();
  await ready("만들기");
  await u.type(screen.getByLabelText("이름"), "시험 상품");
  await u.type(screen.getByLabelText("주소"), "p3a2-shirt");
  await u.type(screen.getByLabelText("기본가"), price);
  await u.click((await categoryGroup()).getByRole("checkbox", { name: "옷" }));
  return u;
}

describe("ProductEditPage(A-502 기본 정보)", () => {
  it("won_은_원_단위_쉼표", () => {
    expect(won(12000)).toBe("12,000원");
    expect(won(0)).toBe("0원");
  });

  it("P3A2_21_새_상품_201_이면_편집_주소로_간다", async () => {
    const { sent } = renderEdit({ route: "/admin/shop/products/new", post: () => json(201, { id: NEW_ID }) });
    expect(await screen.findByRole("heading", { name: "새 상품", level: 2 })).toBeInTheDocument();
    // 공개 칸은 편집에서만 — 새 상품은 늘 숨김이다
    expect(screen.queryByRole("checkbox", { name: "공개" })).toBeNull();
    const u = await fillNew();
    await u.click(screen.getByRole("button", { name: "만들기" }));
    await waitFor(() => expect(screen.getByTestId("location")).toHaveTextContent(`/admin/shop/products/${NEW_ID}`));
    expect(sent).toEqual([{ path: "/api/admin/shop/products", body: { name: "시험 상품", slug: "p3a2-shirt", description: "", base_price: 12000, category_ids: [U(1)] } }]);
    expect(sent[0]!.body).not.toHaveProperty("is_visible");
    expect(await screen.findByRole("heading", { name: "상품 편집", level: 2 })).toBeInTheDocument();
    expect(screen.getByTestId("notice")).toHaveTextContent("상품을 만들었습니다");
  });

  it("P3A2_21_카테고리_체크박스는_트리_순서로_들여_그리고_보낸_집합이_category_ids", async () => {
    const { sent } = renderEdit();
    const group = await categoryGroup();
    expect(group.getAllByRole("checkbox").map((c) => c.closest("label")?.textContent)).toEqual(["옷", "셔츠", "바지"]);
    // 셔츠는 옷 항목 안의 하위 목록에 있다
    const clothes = within(group.getByRole("checkbox", { name: "옷" }).closest("li")!);
    expect(clothes.getByRole("list")).toContainElement(group.getByRole("checkbox", { name: "셔츠" }));
    expect(group.getByRole("checkbox", { name: "셔츠" })).toBeChecked();
    await ready("저장");
    const u = userEvent.setup();
    await u.click(group.getByRole("checkbox", { name: "바지" }));
    await u.click(screen.getByRole("checkbox", { name: "공개" }));
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(sent).toHaveLength(1));
    const body = sent[0]!.body as { category_ids: string[] };
    expect(sent[0]!.path).toBe(`/api/admin/shop/products/${ID}`);
    expect([...body.category_ids].sort()).toEqual([U(2), U(3)]);
    expect(body).toEqual({ name: "시험 상품", slug: "p3a2-shirt", description: "설명", base_price: 12000, is_visible: true, category_ids: body.category_ids });
    expect(await screen.findByTestId("notice")).toHaveTextContent("상품을 저장했습니다");
  });

  it("공개_칸_옆에_안내_한_줄", async () => {
    renderEdit();
    expect(await screen.findByRole("checkbox", { name: "공개" })).toHaveAccessibleDescription("판매 중인 조합이 있어야 공개 화면에서 살 수 있습니다");
  });

  it("P3A2_21_편집_화면은_카테고리_GET_을_부르지_않고_상세의_categories_로_그린다", async () => {
    const { gets } = renderEdit();
    await categoryGroup();
    expect(gets).toEqual([`/api/admin/shop/products/${ID}`]);
  });

  it("새_상품_화면은_카테고리_GET_으로_그린다", async () => {
    const { gets } = renderEdit({ route: "/admin/shop/products/new" });
    expect((await categoryGroup()).getAllByRole("checkbox")).toHaveLength(3);
    expect(gets).toEqual(["/api/admin/shop/categories"]);
  });

  it("P3A2_21_기본가_음수와_소수는_칸_오류이고_서버_422_base_price_는_칸_옆", async () => {
    const { sent } = renderEdit({ post: () => problem(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { base_price: BASE_PRICE_ERROR } }) });
    const u = userEvent.setup();
    await ready("저장");
    const price = screen.getByLabelText("기본가");
    for (const [typed, message] of [["-1", "0 이상 2,000,000,000 이하"], ["1.5", "정수로 입력하세요"], ["2,000,000,001", "0 이상 2,000,000,000 이하"], ["", "필수입니다"]]) {
      await u.clear(price);
      if (typed) await u.type(price, typed);
      await u.click(screen.getByRole("button", { name: "저장" }));
      expect(await screen.findByText(message!)).toHaveAttribute("id", "base_price-error");
    }
    expect(sent).toHaveLength(0);
    await u.clear(price);
    await u.type(price, "1000");
    await u.click(screen.getByRole("button", { name: "저장" }));
    expect(await screen.findByText(BASE_PRICE_ERROR)).toHaveAttribute("id", "base_price-error");
    expect(price).toHaveAttribute("aria-invalid", "true");
    expect(price).toHaveAccessibleDescription(BASE_PRICE_ERROR);
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("기본가의_쉼표는_떼고_보내고_지수와_소수는_칸_오류", async () => {
    const { sent } = renderEdit({ route: "/admin/shop/products/new", post: () => json(201, { id: NEW_ID }) });
    const u = await fillNew("1e3");
    await u.click(screen.getByRole("button", { name: "만들기" }));
    expect(await screen.findByText("정수로 입력하세요")).toHaveAttribute("id", "base_price-error");
    const price = screen.getByLabelText("기본가");
    await u.clear(price);
    await u.type(price, "1.5");
    await u.click(screen.getByRole("button", { name: "만들기" }));
    expect(await screen.findByText("정수로 입력하세요")).toBeInTheDocument();
    expect(sent).toHaveLength(0);
    await u.clear(price);
    await u.type(price, " 12,000 ");
    await u.click(screen.getByRole("button", { name: "만들기" }));
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(sent[0]!.body).toMatchObject({ base_price: 12000 });
  });

  it("P3I_4_있는_상품에_QR_라벨과_이_상품의_재고_링크_새_상품에는_없다", async () => {
    renderEdit();
    expect(await screen.findByRole("link", { name: "QR 라벨" })).toHaveAttribute("href", `/admin/shop/products/${ID}/labels`);
    expect(screen.getByRole("link", { name: "이 상품의 재고" })).toHaveAttribute("href", `/admin/shop/stock?product=${ID}`);
    cleanup();
    vi.unstubAllGlobals();
    renderEdit({ route: "/admin/shop/products/new" });
    await ready("만들기");
    expect(screen.queryByRole("link", { name: "QR 라벨" })).toBeNull();
    expect(screen.queryByRole("link", { name: "이 상품의 재고" })).toBeNull();
  });

  it("P3A2_21_product_manage_가_없으면_입력이_꺼지고_저장_단추가_없다", async () => {
    renderEdit({ can: { "product.view": true } });
    const name = await screen.findByLabelText("이름");
    expect(name).toHaveValue("시험 상품");
    expect(name.closest("fieldset")).toBeDisabled();
    expect(name).toBeDisabled();
    expect((await categoryGroup()).getByRole("checkbox", { name: "셔츠" })).toBeDisabled();
    expect(screen.queryByRole("button", { name: "저장" })).toBeNull();
    expect(screen.queryByRole("button", { name: "상품 지우기" })).toBeNull();
  });

  it("P3A2_21_view_없이_manage_만이면_안내_한_줄이고_201_뒤_편집으로_가지_않는다", async () => {
    const { sent } = renderEdit({ can: { "product.manage": true }, route: "/admin/shop/products/new", post: () => json(201, { id: NEW_ID }) });
    expect(await screen.findByText(VIEW_HINT)).toBeInTheDocument();
    const u = await fillNew();
    await u.click(screen.getByRole("button", { name: "만들기" }));
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(await screen.findByTestId("notice")).toHaveTextContent("상품을 만들었습니다");
    expect(screen.getByTestId("location")).toHaveTextContent("/admin/shop/products/new");
    // 폼을 비운다 — 같은 값으로 두 번 만들지 않게
    await waitFor(() => expect(screen.getByLabelText("이름")).toHaveValue(""));
    expect((await categoryGroup()).getByRole("checkbox", { name: "옷" })).not.toBeChecked();
  });

  it("view_가_있으면_안내가_없다", async () => {
    renderEdit({ route: "/admin/shop/products/new" });
    await categoryGroup();
    await waitFor(() => expect(screen.queryByText(VIEW_HINT)).toBeNull());
  });

  it("P3A2_21_이름_b_태그는_글자다", async () => {
    renderEdit({ detail: { ...DETAIL, name: "<b>x</b>", categories: [{ ...CLOTHES, name: "<b>y</b>" }] } });
    expect(await screen.findByLabelText("이름")).toHaveValue("<b>x</b>");
    expect((await categoryGroup()).getByRole("checkbox", { name: "<b>y</b>" })).toBeInTheDocument();
    expect(document.querySelector("b")).toBeNull();
  });

  it("지우기는_확인_뒤_보내고_204_면_목록으로", async () => {
    const { sent } = renderEdit();
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "상품 지우기" }));
    const dialog = await screen.findByRole("alertdialog", { name: "상품을 지울까요?" });
    expect(dialog).toHaveTextContent("상품과 옵션·조합·재고·사진이 함께 지워집니다");
    expect(sent).toHaveLength(0);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(screen.getByTestId("location")).toHaveTextContent(/^\/admin\/shop\/products$/));
    expect(sent).toEqual([{ path: `/api/admin/shop/products/${ID}/delete`, body: null }]);
    expect(screen.getByTestId("notice")).toHaveTextContent("상품을 지웠습니다");
  });
});
