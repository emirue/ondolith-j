import { cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { CartPage } from "./CartPage";

afterEach(() => vi.unstubAllGlobals());

const U = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
const line = (n: number, over: Record<string, unknown> = {}) => ({
  id: U(n), variant_id: U(100 + n), product_name: `시험 상품 ${n}`, product_slug: `p3b-${n}`, image_id: null, option_label: "빨강 / S",
  quantity: 2, status: "ok", unit_price: 12000, stock: 5, line_amount: 24000, ...over,
});
const cart = (items: unknown[], over: Record<string, unknown> = {}) => ({ items, total: 24000, over_limit: false, ...over });

/** GET 은 views 가 차례로 답한다(끝이면 마지막 값). POST 는 posts 에 [경로, 몸] 으로 쌓이고 answers 가 차례로 답한다(모자라면 204). */
function renderCart(views: unknown[], answers: Response[] = []) {
  const posts: [string, unknown][] = [];
  let gets = 0;
  mockApi(async (req) => {
    const { pathname } = new URL(req.url);
    if (pathname === "/api/shop/cart" && req.method === "GET") return json(200, views[Math.min(gets++, views.length - 1)]);
    if (req.method === "POST") {
      const text = await req.text();
      posts.push([pathname, text ? JSON.parse(text) : null]);
      return answers.shift() ?? new Response(null, { status: 204 });
    }
    return json(404, { status: 404 });
  });
  renderWithQuery(<CartPage />, "/cart", { notice: true });
  return { posts, gets: () => gets };
}

const lineOf = async (name: string) => (await screen.findByText(name)).closest("li")!;

describe("장바구니(P-401~404)", () => {
  it("P3B_21_세_status_의_글자", async () => {
    renderCart([cart([
      line(1),
      line(2, { status: "unavailable", product_slug: null, unit_price: null, stock: null, line_amount: null }),
      line(3, { status: "short", quantity: 4, stock: 2 }),
      line(4, { status: "short", stock: 0 }),
    ])]);
    const unavailable = await lineOf("시험 상품 2");
    expect(unavailable).toHaveTextContent("판매하지 않는 상품입니다 — 빼 주세요");
    expect(within(unavailable).queryByRole("spinbutton")).toBeNull();
    expect(unavailable).not.toHaveTextContent("원");
    expect(within(unavailable).getByRole("button", { name: "시험 상품 2 빼기" })).toBeInTheDocument();
    expect(await lineOf("시험 상품 3")).toHaveTextContent("재고가 부족합니다(남은 수량 2개)");
    expect(await lineOf("시험 상품 4")).toHaveTextContent("품절");
    const ok = await lineOf("시험 상품 1");
    expect(ok).toHaveTextContent("12,000원");
    expect(ok).not.toHaveTextContent(/재고가 부족|품절|판매하지/);
  });

  it("P3B_21_변경_본문은_quantity_뿐", async () => {
    const { posts } = renderCart([cart([line(1), line(2, { option_label: "파랑 / M", stock: 5000 })])]);
    const u = userEvent.setup();
    const field = await screen.findByRole("spinbutton", { name: "시험 상품 1 빨강 / S 수량" });
    expect(field).toHaveValue(2);
    expect(field).toHaveAttribute("max", "5");
    expect(screen.getByRole("spinbutton", { name: "시험 상품 2 파랑 / M 수량" })).toHaveAttribute("max", "999");
    await u.clear(field);
    await u.type(field, "3");
    await u.click(screen.getByRole("button", { name: "시험 상품 1 빨강 / S 수량 변경" }));
    await waitFor(() => expect(posts).toEqual([[`/api/shop/cart/items/${U(1)}`, { quantity: 3 }]]));
    expect(await screen.findByTestId("notice")).toHaveTextContent("수량을 바꿨습니다");
  });

  it("P3B_21_빼기와_비우기는_확인_뒤_보낸다", async () => {
    const { posts, gets } = renderCart([cart([line(1)])]);
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "시험 상품 1 빼기" }));
    const dialog = await screen.findByRole("alertdialog", { name: "장바구니에서 뺄까요?" });
    expect(posts).toHaveLength(0);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(posts).toEqual([[`/api/shop/cart/items/${U(1)}/delete`, null]]));
    await waitFor(() => expect(gets()).toBe(2));
    await u.click(screen.getByRole("button", { name: "장바구니 비우기" }));
    const clear = await screen.findByRole("alertdialog", { name: "장바구니를 비울까요?" });
    expect(posts).toHaveLength(1);
    await u.click(within(clear).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(posts.map(([p]) => p)).toEqual([`/api/shop/cart/items/${U(1)}/delete`, "/api/shop/cart/clear"]));
    await waitFor(() => expect(gets()).toBe(3));
  });

  it("P3B_21_over_limit_이면_20억_문구", async () => {
    renderCart([cart([line(1, { unit_price: 1_000_000_000, quantity: 3 })], { total: 3_000_000_000, over_limit: true })]);
    expect(await screen.findByText("한 번에 주문할 수 있는 금액(20억 원)을 넘습니다. 수량을 줄이세요")).toBeInTheDocument();
  });

  it("P3B_21_합계는_원_단위", async () => {
    renderCart([cart([line(1)], { total: 36000 })]);
    expect(await screen.findByText("상품 합계 36,000원")).toBeInTheDocument();
    expect(screen.queryByText(/20억/)).toBeNull();
  });

  it("P3B_21_빈_장바구니는_상품_보러_가기", async () => {
    renderCart([cart([], { total: 0 })]);
    expect(await screen.findByText("장바구니가 비었습니다")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "상품 보러 가기" })).toHaveAttribute("href", "/shop");
    expect(screen.queryByRole("button", { name: "장바구니 비우기" })).toBeNull();
  });

  it("수량_변경_422_뒤에는_장바구니를_다시_읽는다", async () => {
    // Review Focus 4: 장바구니를 열어 둔 사이 관리자가 상품을 숨겼다
    const STOP = "판매하지 않는 상품입니다. 장바구니에서 빼세요";
    const { gets } = renderCart(
      [cart([line(1)]), cart([line(1, { status: "unavailable", product_slug: null, unit_price: null, stock: null, line_amount: null })], { total: 0 })],
      [json(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { quantity: STOP } })],
    );
    const u = userEvent.setup();
    await screen.findByRole("spinbutton", { name: "시험 상품 1 빨강 / S 수량" });
    await u.click(screen.getByRole("button", { name: "시험 상품 1 빨강 / S 수량 변경" }));
    expect(await screen.findByText(STOP)).toBeInTheDocument();
    await waitFor(() => expect(gets()).toBe(2));
    expect(await lineOf("시험 상품 1")).toHaveTextContent("판매하지 않는 상품입니다 — 빼 주세요");
    expect(screen.getByText(STOP)).toBeInTheDocument();
  });

  it("수량_칸이_빈_값_0_1_5_면_보내지_않고_칸_오류", async () => {
    // Review Focus 5(해석 14-4): 서버와 같은 글자
    const { posts } = renderCart([cart([line(1)])]);
    const u = userEvent.setup();
    const field = await screen.findByRole("spinbutton", { name: "시험 상품 1 빨강 / S 수량" });
    for (const value of ["", "0", "1.5"]) {
      await u.clear(field);
      if (value) await u.type(field, value);
      await u.click(screen.getByRole("button", { name: "시험 상품 1 빨강 / S 수량 변경" }));
      expect(field, value).toHaveAccessibleDescription("1~999 사이의 정수로 입력하세요");
    }
    expect(posts).toEqual([]);
  });

  it("P3C_21_주문하기는_줄이_있고_모두_ok_이고_20억이_아닐_때만", async () => {
    const order = () => screen.queryByRole("link", { name: "주문하기" });
    const cases: [string, unknown, boolean][] = [
      ["모두 ok", cart([line(1), line(2)]), true],
      ["빈 장바구니", cart([], { total: 0 }), false],
      ["short 줄", cart([line(1), line(2, { status: "short", stock: 1 })]), false],
      ["unavailable 줄", cart([line(1), line(2, { status: "unavailable", product_slug: null, unit_price: null, stock: null, line_amount: null })]), false],
      ["20억 초과", cart([line(1)], { over_limit: true }), false],
    ];
    for (const [name, view, shown] of cases) {
      renderCart([view]);
      await screen.findByRole("heading", { level: 1, name: "장바구니" });
      await waitFor(() => expect(screen.queryByText(/장바구니가 비었습니다|상품 합계/)).not.toBeNull());
      if (shown) expect(order(), name).toHaveAttribute("href", "/checkout");
      else expect(order(), name).toBeNull();
      cleanup();
      vi.unstubAllGlobals();
    }
  });

  it("이름은_slug_가_있으면_링크_없으면_글자", async () => {
    renderCart([cart([line(1, { image_id: U(9) }), line(2, { status: "unavailable", product_slug: null, unit_price: null, stock: null, line_amount: null })])]);
    expect(await screen.findByRole("link", { name: "시험 상품 1" })).toHaveAttribute("href", "/shop/p/p3b-1");
    expect(screen.queryByRole("link", { name: "시험 상품 2" })).toBeNull();
    const img = (await lineOf("시험 상품 1")).querySelector("img")!;
    expect(img).toHaveAttribute("src", `/api/shop/images/${U(9)}/thumb`);
    expect(img).toHaveAttribute("alt", "");
    expect((await lineOf("시험 상품 2")).querySelector("img")).toBeNull();
  });
});
