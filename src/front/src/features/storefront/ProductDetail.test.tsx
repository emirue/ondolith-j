import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import Storefront from "./index";

afterEach(() => vi.unstubAllGlobals());

const U = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
const SHIRT = {
  id: U(1),
  slug: "p3b-shirt",
  name: "시험 셔츠",
  description: "첫 줄\n둘째 줄",
  options: [{ name: "색상", values: ["빨강", "파랑"] }, { name: "사이즈", values: ["S", "M"] }],
  // 파랑 / M 은 판매 중이 아니다
  variants: [
    { id: U(21), option_values: { 색상: "빨강", 사이즈: "S" }, price: 12000, stock: 5 },
    { id: U(22), option_values: { 색상: "빨강", 사이즈: "M" }, price: 13000, stock: 0 },
    { id: U(23), option_values: { 색상: "파랑", 사이즈: "S" }, price: 12000, stock: 2 },
  ],
  images: [{ id: U(31), width: 640, height: 480 }, { id: U(32), width: 320, height: 240 }, { id: U(33), width: 10, height: 10 }],
};

/** 담기 요청은 adds 에 몸(JSON)으로 쌓이고, added 가 차례로 답한다(모자라면 204). 장바구니 GET 수는 carts() 로 센다. */
function renderDetail(product: unknown = SHIRT, added: Response[] = []) {
  const adds: Record<string, unknown>[] = [];
  let cartReads = 0;
  mockApi(async (req) => {
    const { pathname } = new URL(req.url);
    if (pathname === "/api/shop/products/p3b-shirt") return json(200, product);
    if (pathname === "/api/shop/categories") return json(200, []);
    if (pathname === "/api/shop/cart") {
      cartReads += 1;
      return json(200, { items: [], total: 0, over_limit: false });
    }
    if (pathname === "/api/shop/cart/items" && req.method === "POST") {
      adds.push(await req.json());
      return added.shift() ?? new Response(null, { status: 204 });
    }
    return json(404, { status: 404 });
  });
  renderWithQuery(
    <Routes>
      <Route path="/shop/p/:slug" element={<Storefront screen="product" />} />
    </Routes>,
    "/shop/p/p3b-shirt",
    { notice: true },
  );
  return { adds, carts: () => cartReads };
}

const pick = async (group: string, value: string) => userEvent.setup().selectOptions(await screen.findByRole("combobox", { name: group }), value);
const addButton = () => screen.getByRole("button", { name: "장바구니에 담기" });

describe("상품 상세(P-303·304)", () => {
  it("P3B_20_그룹_둘을_고르면_맞는_조합의_가격과_재고", async () => {
    renderDetail();
    await pick("색상", "빨강");
    await pick("사이즈", "S");
    expect(screen.getByText("12,000원")).toBeInTheDocument();
    expect(screen.getByText("재고 5개")).toBeInTheDocument();
    expect(addButton()).toBeEnabled();
  });

  it("P3B_20_판매_중_조합이_없는_선택은_판매하지_않는_조합이고_단추가_꺼진다", async () => {
    renderDetail();
    await pick("색상", "파랑");
    await pick("사이즈", "M");
    expect(screen.getByText("판매하지 않는 조합입니다")).toBeInTheDocument();
    expect(addButton()).toBeDisabled();
  });

  it("P3B_20_담기_본문은_variant_id_와_quantity_뿐", async () => {
    const { adds } = renderDetail();
    const u = userEvent.setup();
    await pick("색상", "빨강");
    await pick("사이즈", "S");
    const quantity = screen.getByRole("spinbutton", { name: "수량" });
    expect(quantity).toHaveValue(1);
    expect(quantity).toHaveAttribute("min", "1");
    expect(quantity).toHaveAttribute("max", "5");
    await u.clear(quantity);
    await u.type(quantity, "2");
    await u.click(addButton());
    await screen.findByText("장바구니에 담았습니다");
    expect(adds).toEqual([{ variant_id: U(21), quantity: 2 }]);
    expect(Object.keys(adds[0]).sort()).toEqual(["quantity", "variant_id"]);
  });

  it("P3B_20_204_면_담았다는_알림과_장바구니_링크_404_422_429_는_문구", async () => {
    const { carts } = renderDetail(SHIRT, [
      new Response(null, { status: 204 }),
      json(404, { status: 404, detail: "판매하지 않는 상품입니다" }),
      json(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { quantity: "재고가 부족합니다. (남은 수량 5개)" } }),
      json(429, { status: 429, detail: "요청이 너무 많습니다" }),
    ]);
    const u = userEvent.setup();
    await pick("색상", "빨강");
    await pick("사이즈", "S");
    expect(carts()).toBe(1);
    await u.click(addButton());
    expect(await screen.findByRole("status")).toHaveTextContent("장바구니에 담았습니다");
    expect(screen.getByRole("link", { name: "장바구니 보기" })).toHaveAttribute("href", "/cart");
    await vi.waitFor(() => expect(carts()).toBe(2));
    await u.click(addButton());
    expect(await screen.findByRole("alert")).toHaveTextContent("판매하지 않는 상품입니다");
    await u.click(addButton());
    expect(await screen.findByText("재고가 부족합니다. (남은 수량 5개)")).toBeInTheDocument();
    expect(screen.getByRole("spinbutton", { name: "수량" })).toHaveAccessibleDescription("재고가 부족합니다. (남은 수량 5개)");
    await u.click(addButton());
    expect(await screen.findByRole("alert")).toHaveTextContent("잠시 뒤 다시 시도하세요");
  });

  it("조합이_하나도_없으면_판매_준비_중입니다", async () => {
    renderDetail({ ...SHIRT, variants: [] });
    expect(await screen.findByText("판매 준비 중입니다")).toBeInTheDocument();
    expect(screen.queryByRole("combobox")).toBeNull();
    expect(screen.queryByRole("button", { name: "장바구니에 담기" })).toBeNull();
  });

  it("옵션이_없는_상품은_선택_칸이_없다", async () => {
    renderDetail({ ...SHIRT, options: [], variants: [{ id: U(24), option_values: {}, price: 9000, stock: 3 }] });
    expect(await screen.findByText("9,000원")).toBeInTheDocument();
    expect(screen.getByText("재고 3개")).toBeInTheDocument();
    expect(screen.queryByRole("combobox")).toBeNull();
    expect(addButton()).toBeEnabled();
  });

  it("옵션을_모두_고르기_전에는_담기_단추가_꺼진다", async () => {
    // Review Focus 2
    renderDetail();
    await pick("색상", "빨강");
    expect(addButton()).toBeDisabled();
    expect(screen.queryByText(/^재고/)).toBeNull();
    expect(screen.queryByText(/원$/)).toBeNull();
  });

  it("품절_조합을_고르면_품절이고_담기_단추가_꺼진다", async () => {
    // Review Focus 3(해석 14-3)
    renderDetail();
    await pick("색상", "빨강");
    await pick("사이즈", "M");
    expect(screen.getByText("13,000원")).toBeInTheDocument();
    expect(screen.getByText("품절")).toBeInTheDocument();
    expect(addButton()).toBeDisabled();
  });

  it("사진_alt_는_첫_장이_이름_나머지는_이름_사진_n이고_나머지는_lazy", async () => {
    renderDetail();
    const first = await screen.findByRole("img", { name: "시험 셔츠" });
    expect(first).toHaveAttribute("src", `/api/shop/images/${U(31)}`);
    expect(first).toHaveAttribute("width", "640");
    expect(first).toHaveAttribute("height", "480");
    expect(first).not.toHaveAttribute("loading");
    for (const [n, id] of [[2, U(32)], [3, U(33)]] as const) {
      const img = screen.getByRole("img", { name: `시험 셔츠 사진 ${n}` });
      expect(img).toHaveAttribute("src", `/api/shop/images/${id}`);
      expect(img).toHaveAttribute("loading", "lazy");
    }
  });

  it("이름과_설명의_b_태그는_글자다", async () => {
    renderDetail({ ...SHIRT, name: "<b>x</b>", description: "<b>y</b>" });
    expect(await screen.findByRole("heading", { level: 1, name: "<b>x</b>" })).toBeInTheDocument();
    expect(screen.getByText("<b>y</b>")).toBeInTheDocument();
    expect(document.querySelector("b")).toBeNull();
  });
});
