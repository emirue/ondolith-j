import { act, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, LocationProbe, mockApi, renderWithQuery } from "@/test-api";
import { OrderList } from "./OrderList";

afterEach(() => vi.unstubAllGlobals());

const NO = ["20261213-ACDEFGHJK3", "20261212-ACDEFGHJK4"];
const row = (n: number, over: Record<string, unknown> = {}) => ({
  order_no: NO[n], status: "paid", created_at: "2026-12-13T10:00:00+09:00", total_amount: 32000, first_item_name: "시험 상품", item_count: 1, ...over,
});
const list = (items: unknown[], over: Record<string, unknown> = {}) => ({ page: 1, has_next: false, items, ...over });

/** 요청 주소는 돌려준 배열에 쌓인다. */
function renderList(route: string, answer: (u: URL) => Response) {
  const urls: URL[] = [];
  mockApi((req) => {
    const url = new URL(req.url);
    if (url.pathname === "/api/shop/orders") {
      urls.push(url);
      return answer(url);
    }
    return json(404, { status: 404 });
  });
  renderWithQuery(<><OrderList /><LocationProbe /></>, route);
  return urls;
}

const settle = () => act(() => new Promise((r) => setTimeout(r, 30)));

describe("내 주문(P-501)", () => {
  it("P3F_18_줄마다_번호_링크_날짜_상태_이름_합계_첫_품목_외_N건", async () => {
    const urls = renderList("/orders", () => json(200, list([
      row(0, { item_count: 3, first_item_name: "<b>시험 상품</b>" }),
      row(1, { status: "in_transit", total_amount: 1000 }),
    ])));
    const orders = await screen.findByRole("list", { name: "주문 목록" });
    const first = within(orders).getByRole("link", { name: NO[0] });
    expect(first).toHaveAttribute("href", `/orders/${NO[0]}`);
    const one = first.closest("li")!;
    expect(one).toHaveTextContent("결제완료");
    expect(one).toHaveTextContent("32,000원");
    expect(one).toHaveTextContent("<b>시험 상품</b> 외 2건");
    expect(one).toHaveTextContent(new Date("2026-12-13T10:00:00+09:00").toLocaleDateString());
    expect(one.querySelector("b")).toBeNull();
    const two = within(orders).getByRole("link", { name: NO[1] }).closest("li")!;
    expect(two).toHaveTextContent("배송중");
    expect(two).toHaveTextContent("1,000원");
    expect(two).toHaveTextContent("시험 상품");
    expect(two).not.toHaveTextContent("외");
    expect(urls[0].searchParams.get("page")).toBe("1");
  });

  it("P3F_18_다음_쪽과_이전_쪽은_주소에_남는다", async () => {
    const urls = renderList("/orders", (u) => json(200, list([row(u.searchParams.get("page") === "2" ? 1 : 0)], { has_next: u.searchParams.get("page") !== "2" })));
    const u = userEvent.setup();
    await screen.findByRole("link", { name: NO[0] });
    expect(screen.queryByRole("link", { name: "이전" })).toBeNull();
    await u.click(screen.getByRole("link", { name: "다음" }));
    expect(screen.getByTestId("location")).toHaveTextContent(/^\/orders\?page=2$/);
    await screen.findByRole("link", { name: NO[1] });
    expect(urls.at(-1)!.searchParams.get("page")).toBe("2");
    expect(screen.queryByRole("link", { name: "다음" })).toBeNull();
    expect(screen.getByRole("link", { name: "이전" })).toHaveAttribute("href", "/orders?page=1");
  });

  it("주소의_쪽이_100_을_넘거나_꼴이_아니면_고쳐_읽는다", async () => {
    const urls = renderList("/orders?page=101", () => json(200, list([row(0)])));
    await screen.findByRole("link", { name: NO[0] });
    expect(urls[0].searchParams.get("page")).toBe("100");
  });

  it("P3F_18_로그인_전이면_로그인과_비회원_주문_조회_링크", async () => {
    renderList("/orders", () => json(401, { status: 401 }));
    expect(await screen.findByRole("link", { name: "로그인" })).toHaveAttribute("href", "/login?next=%2Forders");
    expect(screen.getByRole("link", { name: "비회원 주문 조회" })).toHaveAttribute("href", "/orders/guest");
    expect(screen.queryByRole("list", { name: "주문 목록" })).toBeNull();
  });

  it("주문이_없으면_글자로_알리고_실패는_고정_문구", async () => {
    renderList("/orders", () => json(200, list([])));
    expect(await screen.findByText("주문이 없습니다")).toBeInTheDocument();
    document.body.replaceChildren();
    vi.unstubAllGlobals();
    renderList("/orders", () => json(500, { status: 500, detail: "<서버 오류>" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("주문을 불러오지 못했습니다");
    await settle();
    expect(document.body).not.toHaveTextContent("<서버 오류>");
  });
});
