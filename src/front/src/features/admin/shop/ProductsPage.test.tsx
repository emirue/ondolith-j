import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, LocationProbe, mockApi, renderWithQuery } from "@/test-api";
import { ProductsPage } from "./ProductsPage";

afterEach(() => vi.unstubAllGlobals());

const U = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
const row = (n: number, over: Record<string, unknown> = {}) => ({
  id: U(n), name: `시험 상품 ${n}`, slug: `p3a2-${n}`, base_price: 12000, is_visible: true, image_id: null, variant_count: 1, stock_total: 3, ...over,
});
const list = (over: Record<string, unknown> = {}) => ({ items: [row(1)], page: 1, page_size: 50, has_next: false, ...over });

/** /api/me 는 can 으로 고정, 목록 요청에는 respond 가 답한다. 목록 요청 주소는 urls 에 쌓인다. */
function renderProducts({ respond = (_u: URL) => json(200, list()), route = "/admin/shop/products", can = { "product.view": true, "product.manage": true } as Record<string, boolean> } = {}) {
  const urls: URL[] = [];
  mockApi((req) => {
    const url = new URL(req.url);
    if (url.pathname === "/api/me") return json(200, { can });
    urls.push(url);
    return respond(url);
  });
  renderWithQuery(
    <Routes>
      <Route path="/admin/shop/products" element={<><ProductsPage /><LocationProbe /></>} />
      <Route path="*" element={<LocationProbe />} />
    </Routes>,
    route,
  );
  return urls;
}

const table = async () => within(await screen.findByRole("table", { name: "상품 목록" }));
const cellsOf = async (name: string) => within((await table()).getByText(name).closest("tr")!).getAllByRole("cell").map((c) => c.textContent);

describe("ProductsPage(A-501)", () => {
  it("P3A2_20_이름은_편집_링크이고_기본가는_원_단위_쉼표", async () => {
    renderProducts();
    const t = await table();
    expect(t.getAllByRole("columnheader").map((h) => h.textContent)).toEqual(["사진", "이름", "주소", "기본가", "공개", "판매 중 조합", "재고"]);
    expect(t.getByRole("link", { name: "시험 상품 1" })).toHaveAttribute("href", `/admin/shop/products/${U(1)}`);
    expect(await cellsOf("시험 상품 1")).toEqual(["", "시험 상품 1", "p3a2-1", "12,000원", "공개", "1", "3"]);
  });

  it("P3A2_20_판매_중_재고_합_0_이면_품절_판매_중_조합이_없으면_판매할_조합_없음", async () => {
    renderProducts({
      respond: () => json(200, list({ items: [row(1, { stock_total: 0 }), row(2, { variant_count: 0, stock_total: 0, is_visible: false }), row(3, { stock_total: 7 })] })),
    });
    expect((await cellsOf("시험 상품 1"))[6]).toBe("품절");
    expect(await cellsOf("시험 상품 2")).toEqual(["", "시험 상품 2", "p3a2-2", "12,000원", "숨김", "0", "판매할 조합 없음"]);
    expect((await cellsOf("시험 상품 3"))[6]).toBe("7");
  });

  it("P3A2_20_has_next_면_다음이_있고_검색과_공개_선택이_주소에_실린다", async () => {
    const urls = renderProducts({ respond: () => json(200, list({ has_next: true })) });
    const u = userEvent.setup();
    await table();
    await u.type(screen.getByRole("searchbox", { name: "검색" }), "셔츠");
    await u.selectOptions(screen.getByRole("combobox", { name: "공개" }), "숨김");
    await u.click(screen.getByRole("button", { name: "검색" }));
    await waitFor(() => expect(urls.at(-1)?.search).toBe(`?${new URLSearchParams({ page: "1", q: "셔츠", visible: "false" })}`));
    const next = screen.getByRole("link", { name: "다음" });
    expect(decodeURIComponent(next.getAttribute("href")!)).toBe("/admin/shop/products?q=셔츠&visible=false&page=2");
    await u.click(next);
    await waitFor(() => expect(urls.at(-1)?.searchParams.get("page")).toBe("2"));
    expect(urls.at(-1)?.searchParams.get("q")).toBe("셔츠");
    expect(urls.at(-1)?.searchParams.get("visible")).toBe("false");
    // 주소의 값이 칸에 다시 실린다(뒤로 가기)
    expect(screen.getByRole("searchbox", { name: "검색" })).toHaveValue("셔츠");
    expect(screen.getByRole("combobox", { name: "공개" })).toHaveValue("false");
  });

  it("주소의_visible_이_참_거짓이_아니면_거르지_않는다", async () => {
    const urls = renderProducts({ route: "/admin/shop/products?visible=yes" });
    await table();
    expect(urls[0]!.searchParams.has("visible")).toBe(false);
  });

  it("P3A2_20_product_manage_가_없으면_새_상품_링크가_없다", async () => {
    renderProducts({ can: { "product.view": true } });
    await table();
    expect(screen.queryByRole("link", { name: "새 상품" })).toBeNull();
  });

  it("product_manage_가_있으면_새_상품_링크", async () => {
    renderProducts();
    expect(await screen.findByRole("link", { name: "새 상품" })).toHaveAttribute("href", "/admin/shop/products/new");
  });

  it("대표_썸네일은_관리_썸네일_주소이고_alt_는_빈_값", async () => {
    renderProducts({ respond: () => json(200, list({ items: [row(1, { image_id: U(9) }), row(2)] })) });
    const t = await table();
    const imgs = document.querySelectorAll("img");
    expect(imgs).toHaveLength(1);
    expect(imgs[0]).toHaveAttribute("src", `/api/admin/shop/images/${U(9)}/thumb`);
    expect(imgs[0]).toHaveAttribute("alt", "");
    expect(t.getByText("시험 상품 2").closest("tr")!.querySelector("img")).toBeNull();
  });

  it("이름_b_태그는_글자다", async () => {
    renderProducts({ respond: () => json(200, list({ items: [row(1, { name: "<b>x</b>" })] })) });
    expect((await table()).getByRole("link", { name: "<b>x</b>" })).toBeInTheDocument();
    expect(document.querySelector("b")).toBeNull();
  });
});
