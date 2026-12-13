import { act, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, LocationProbe, mockApi, renderWithQuery } from "@/test-api";
import Storefront from "./index";

afterEach(() => vi.unstubAllGlobals());

const U = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
const card = (n: number, over: Record<string, unknown> = {}) => ({
  id: U(n), slug: `p3b-${n}`, name: `시험 상품 ${n}`, price: 12000, price_varies: false, sold_out: false, image_id: null, ...over,
});
const page = (items: unknown[], over: Record<string, unknown> = {}) => ({ items, page: 1, has_next: false, ...over });

/** 목록 요청 주소는 돌려준 배열에 쌓인다. 띠의 카테고리·장바구니도 답한다. */
function renderShop(route: string, { products = (_u: URL) => json(200, page([card(1)])), categories = [] as unknown[], cart = [] as unknown[] } = {}) {
  const urls: URL[] = [];
  mockApi((req) => {
    const url = new URL(req.url);
    if (url.pathname === "/api/shop/products") {
      urls.push(url);
      return products(url);
    }
    if (url.pathname === "/api/shop/categories") return json(200, categories);
    if (url.pathname === "/api/shop/cart") return json(200, { items: cart, total: 0, over_limit: false });
    return json(404, { status: 404 });
  });
  const view = renderWithQuery(
    <>
      <Routes>
        <Route path="/shop" element={<Storefront screen="list" />} />
        <Route path="/shop/c/:slug" element={<Storefront screen="category" />} />
        <Route path="*" element={null} />
      </Routes>
      <LocationProbe />
    </>,
    route,
  );
  return { urls, ...view };
}

const settle = () => act(() => new Promise((r) => setTimeout(r, 30)));
const cardOf = async (name: string) => within(await screen.findByRole("list", { name: "상품 목록" })).getByRole("link", { name }).closest("li")!;

describe("상품 목록(P-301·302·305)", () => {
  it("P3B_20_가격은_원_단위이고_price_varies_면_물결_null_이면_판매_준비_중", async () => {
    renderShop("/shop", { products: () => json(200, page([card(1), card(2, { price_varies: true }), card(3, { price: null, sold_out: true })])) });
    expect(await cardOf("시험 상품 1")).toHaveTextContent(/12,000원$/);
    expect(await cardOf("시험 상품 2")).toHaveTextContent(/12,000원~$/);
    expect(await cardOf("시험 상품 3")).toHaveTextContent(/판매 준비 중$/);
    expect((await cardOf("시험 상품 1")).querySelector("a")).toHaveAttribute("href", "/shop/p/p3b-1");
  });

  it("P3B_20_품절은_글자다", async () => {
    renderShop("/shop", { products: () => json(200, page([card(1, { sold_out: true }), card(2)])) });
    expect(await cardOf("시험 상품 1")).toHaveTextContent("품절");
    expect(await cardOf("시험 상품 2")).not.toHaveTextContent("품절");
  });

  it("P3B_20_정렬과_쪽은_주소에_남는다", async () => {
    const { urls } = renderShop("/shop", { products: () => json(200, page([card(1)], { has_next: true })) });
    const u = userEvent.setup();
    await cardOf("시험 상품 1");
    expect(screen.queryByRole("link", { name: "이전" })).toBeNull();
    await u.selectOptions(screen.getByRole("combobox", { name: "정렬" }), "낮은 가격순");
    expect(screen.getByTestId("location")).toHaveTextContent(/^\/shop\?sort=price$/);
    await settle();
    expect(urls.at(-1)!.searchParams.get("sort")).toBe("price");
    await u.click(screen.getByRole("link", { name: "다음" }));
    expect(screen.getByTestId("location")).toHaveTextContent(/^\/shop\?sort=price&page=2$/);
    await settle();
    expect(urls.at(-1)!.searchParams.get("page")).toBe("2");
    expect(screen.getByRole("link", { name: "이전" })).toHaveAttribute("href", "/shop?sort=price&page=1");
  });

  it("P3B_20_카테고리_화면은_그_이름이_제목이고_404_면_찾을_수_없습니다", async () => {
    const { urls, unmount } = renderShop("/shop/c/clothes", { products: () => json(200, page([card(1)], { category: { id: U(11), name: "옷", slug: "clothes" } })) });
    expect(await screen.findByRole("heading", { level: 1, name: "옷" })).toBeInTheDocument();
    expect(urls[0].searchParams.get("category")).toBe("clothes");
    unmount();
    renderShop("/shop/c/none", { products: () => json(404, { status: 404, detail: "찾을 수 없습니다" }) });
    expect(await screen.findByRole("heading", { level: 1, name: "찾을 수 없습니다" })).toBeInTheDocument();
  });

  it("P3B_20_검색_결과_제목과_422_q_는_칸_아래_문구", async () => {
    const { urls } = renderShop("/shop?q=셔츠", {
      products: (url) => (url.searchParams.get("q") === "!!"
        ? json(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { q: "검색어를 입력하세요" } })
        : json(200, page([card(1)]))),
    });
    expect(await screen.findByRole("heading", { level: 1, name: "‘셔츠’ 검색 결과" })).toBeInTheDocument();
    expect(urls[0].searchParams.get("q")).toBe("셔츠");
    // 띠의 검색 칸은 쪽을 1로 하고 /shop?q= 로 간다
    const u = userEvent.setup();
    const box = screen.getByRole("searchbox", { name: "상품 검색" });
    await u.clear(box);
    await u.type(box, "!!{Enter}");
    expect(screen.getByTestId("location")).toHaveTextContent(/^\/shop\?q=%21%21$/);
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("검색어를 입력하세요");
    expect(box.compareDocumentPosition(alert) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it("P3B_20_빈_목록은_상품이_없습니다", async () => {
    renderShop("/shop", { products: () => json(200, page([])) });
    expect(await screen.findByText("상품이 없습니다")).toBeInTheDocument();
    expect(screen.queryByRole("list", { name: "상품 목록" })).toBeNull();
  });

  it("주소의_page_가_정수가_아니면_1쪽_100을_넘으면_100쪽을_읽는다", async () => {
    // Review Focus 1(해석 14-2): 손으로 고친 주소가 422 오류 화면이 되지 않는다
    for (const [route, sent] of [["/shop?page=0", "1"], ["/shop?page=abc", "1"], ["/shop?page=101", "100"]] as const) {
      const { urls, unmount } = renderShop(route);
      await cardOf("시험 상품 1");
      expect(urls.map((u) => u.searchParams.get("page")), route).toEqual([sent]);
      unmount();
    }
  });

  it("주소의_sort_가_허용_밖이면_보내지_않고_신상품순", async () => {
    const { urls } = renderShop("/shop?sort=price;%20DROP");
    await cardOf("시험 상품 1");
    expect(urls[0].searchParams.has("sort")).toBe(false);
    expect(screen.getByRole("combobox", { name: "정렬" })).toHaveValue("new");
  });

  it("썸네일은_공개_사진_주소이고_alt_는_빈_값", async () => {
    renderShop("/shop", { products: () => json(200, page([card(1, { image_id: U(9) }), card(2)])) });
    const img = (await cardOf("시험 상품 1")).querySelector("img")!;
    expect(img).toHaveAttribute("src", `/api/shop/images/${U(9)}/thumb`);
    expect(img).toHaveAttribute("alt", "");
    expect((await cardOf("시험 상품 2")).querySelector("img")).toBeNull();
  });

  it("띠는_카테고리를_깊이마다_중첩_목록의_링크로_보이고_장바구니_줄_수를_보인다", async () => {
    renderShop("/shop", {
      categories: [
        { id: U(11), name: "옷", slug: "clothes", parent_id: null, sort_order: 0 },
        { id: U(12), name: "셔츠", slug: "shirts", parent_id: U(11), sort_order: 0 },
      ],
      cart: [{ id: U(21) }, { id: U(22) }],
    });
    const clothes = await screen.findByRole("link", { name: "옷" });
    expect(clothes).toHaveAttribute("href", "/shop/c/clothes");
    expect(within(clothes.closest("li")!).getByRole("list")).toContainElement(screen.getByRole("link", { name: "셔츠" }));
    expect(await screen.findByRole("link", { name: "장바구니 (2)" })).toHaveAttribute("href", "/cart");
  });

  it("P3F_18_띠에_주문_조회_링크", async () => {
    renderShop("/shop");
    expect(within(await screen.findByRole("navigation", { name: "쇼핑몰" })).getByRole("link", { name: "주문 조회" })).toHaveAttribute("href", "/orders");
  });
});
