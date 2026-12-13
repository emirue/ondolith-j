import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, LocationProbe, mockApi, renderWithQuery } from "@/test-api";
import { OrdersPage } from "./OrdersPage";

afterEach(() => vi.unstubAllGlobals());

const NO = (n: number) => `20261213-ACDEFGHJK${n}`;
const row = (n: number, over: Record<string, unknown> = {}) => ({
  order_no: NO(n), status: "paid", created_at: "2026-12-13T10:00:00+09:00", total_amount: 33000, receiver_name: "홍길동", member: false,
  first_item_name: "시험 상품", item_count: 2, ...over,
});

/** 목록 요청 주소를 모은다. answer 가 답한다. */
function renderOrders(route: string, answer: (u: URL) => Response = () => json(200, { page: 1, has_next: false, items: [row(3)] })) {
  const urls: URL[] = [];
  mockApi((req) => {
    const url = new URL(req.url);
    if (url.pathname === "/api/admin/shop/orders") {
      urls.push(url);
      return answer(url);
    }
    return json(404, { status: 404 });
  });
  renderWithQuery(<><Routes><Route path="/admin/shop/orders" element={<OrdersPage />} /></Routes><LocationProbe /></>, route);
  return urls;
}

const query = (u: URL) => Object.fromEntries(u.searchParams);

describe("주문 목록(A-504)", () => {
  it("P3F_18_표는_번호_링크_날짜_상태_이름_합계_받는_사람_회원_여부_품목", async () => {
    const urls = renderOrders("/admin/shop/orders", () => json(200, { page: 1, has_next: false, items: [row(3), row(4, { status: "in_transit", member: true, item_count: 1 })] }));
    const table = await screen.findByRole("table", { name: "주문 목록" });
    const link = within(table).getByRole("link", { name: NO(3) });
    expect(link).toHaveAttribute("href", `/admin/shop/orders/${NO(3)}`);
    const cells = (no: string) => within(within(table).getByRole("link", { name: no }).closest("tr")!).getAllByRole("cell").map((c) => c.textContent);
    expect(cells(NO(3))).toEqual([NO(3), new Date("2026-12-13T10:00:00+09:00").toLocaleString(), "결제완료", "33,000원", "홍길동", "비회원", "시험 상품 외 1건"]);
    expect(cells(NO(4))).toEqual([NO(4), new Date("2026-12-13T10:00:00+09:00").toLocaleString(), "배송중", "33,000원", "홍길동", "회원", "시험 상품"]);
    expect(query(urls[0])).toEqual({ page: "1" });
  });

  it("P3F_18_상태를_고르면_1쪽부터_다시_읽고_주소에_남는다", async () => {
    const urls = renderOrders("/admin/shop/orders?page=3");
    const status = await screen.findByRole("combobox", { name: "상태" });
    expect(query(urls[0])).toEqual({ page: "3" });
    // 「전체」 + 16
    expect(within(status).getAllByRole("option").map((o) => o.textContent)).toHaveLength(17);
    expect(within(status).getAllByRole("option")[0]).toHaveTextContent("전체");
    await userEvent.setup().selectOptions(status, "배송준비");
    expect(screen.getByTestId("location")).toHaveTextContent(/^\/admin\/shop\/orders\?status=preparing$/);
    await waitFor(() => expect(query(urls.at(-1)!)).toEqual({ status: "preparing", page: "1" }));
  });

  it("P3F_18_기간을_고르면_1쪽부터_다시_읽고_상태는_남는다", async () => {
    const urls = renderOrders("/admin/shop/orders?status=paid&page=2");
    await screen.findByRole("table", { name: "주문 목록" });
    fireEvent.change(screen.getByLabelText("시작일"), { target: { value: "2026-12-01" } });
    fireEvent.change(screen.getByLabelText("종료일"), { target: { value: "2026-12-13" } });
    await userEvent.setup().click(screen.getByRole("button", { name: "조회" }));
    expect(screen.getByTestId("location")).toHaveTextContent(/^\/admin\/shop\/orders\?status=paid&from=2026-12-01&to=2026-12-13$/);
    await waitFor(() => expect(query(urls.at(-1)!)).toEqual({ status: "paid", from: "2026-12-01", to: "2026-12-13", page: "1" }));
    expect(screen.getByRole("combobox", { name: "상태" })).toHaveValue("paid");
  });

  it("P3F_18_다음_쪽은_거르기를_싣고_이전_쪽도_있다", async () => {
    const urls = renderOrders("/admin/shop/orders?status=paid&from=2026-12-01", (u) => json(200, { page: Number(u.searchParams.get("page")), has_next: u.searchParams.get("page") === "1", items: [row(3)] }));
    const u = userEvent.setup();
    await u.click(await screen.findByRole("link", { name: "다음" }));
    expect(screen.getByTestId("location")).toHaveTextContent(/^\/admin\/shop\/orders\?status=paid&from=2026-12-01&page=2$/);
    await waitFor(() => expect(query(urls.at(-1)!)).toEqual({ status: "paid", from: "2026-12-01", page: "2" }));
    expect(await screen.findByRole("link", { name: "이전" })).toHaveAttribute("href", "/admin/shop/orders?status=paid&from=2026-12-01&page=1");
    expect(screen.queryByRole("link", { name: "다음" })).toBeNull();
  });

  it("I1_열린_환불만을_켜면_1쪽부터_다시_읽고_주소에_남고_다른_거르기와_쪽_이동에도_실린다", async () => {
    const urls = renderOrders("/admin/shop/orders?status=paid&page=2", (u) => json(200, { page: Number(u.searchParams.get("page")), has_next: true, items: [row(3)] }));
    const u = userEvent.setup();
    const open = await screen.findByRole("checkbox", { name: "열린 환불만" });
    expect(open).not.toBeChecked();
    await u.click(open);
    expect(screen.getByTestId("location")).toHaveTextContent(/^\/admin\/shop\/orders\?status=paid&refund=open$/);
    await waitFor(() => expect(query(urls.at(-1)!)).toEqual({ status: "paid", refund: "open", page: "1" }));
    expect(screen.getByRole("checkbox", { name: "열린 환불만" })).toBeChecked();
    expect(await screen.findByRole("link", { name: "다음" })).toHaveAttribute("href", "/admin/shop/orders?status=paid&refund=open&page=2");
    await u.selectOptions(screen.getByRole("combobox", { name: "상태" }), "배송준비");
    expect(screen.getByTestId("location")).toHaveTextContent(/^\/admin\/shop\/orders\?status=preparing&refund=open$/);
    fireEvent.change(screen.getByLabelText("시작일"), { target: { value: "2026-12-01" } });
    fireEvent.change(screen.getByLabelText("종료일"), { target: { value: "2026-12-13" } });
    await u.click(screen.getByRole("button", { name: "조회" }));
    expect(screen.getByTestId("location")).toHaveTextContent(/^\/admin\/shop\/orders\?status=preparing&from=2026-12-01&to=2026-12-13&refund=open$/);
    await waitFor(() => expect(query(urls.at(-1)!)).toEqual({ status: "preparing", from: "2026-12-01", to: "2026-12-13", refund: "open", page: "1" }));
    // 끄면 빠진다
    await u.click(screen.getByRole("checkbox", { name: "열린 환불만" }));
    expect(screen.getByTestId("location")).toHaveTextContent(/^\/admin\/shop\/orders\?status=preparing&from=2026-12-01&to=2026-12-13$/);
  });

  it("I1_열린_환불이_있는_행은_상태_칸에_환불_대기", async () => {
    renderOrders("/admin/shop/orders", () => json(200, { page: 1, has_next: false, items: [row(3, { open_refund: true }), row(4, { open_refund: false })] }));
    const table = await screen.findByRole("table", { name: "주문 목록" });
    const status = (no: string) => within(within(table).getByRole("link", { name: no }).closest("tr")!).getAllByRole("cell")[2].textContent;
    expect(status(NO(3))).toBe("결제완료 · 환불 대기");
    expect(status(NO(4))).toBe("결제완료");
  });

  it("주문이_없으면_글자로_알리고_403_은_권한_없음", async () => {
    renderOrders("/admin/shop/orders", () => json(200, { page: 1, has_next: false, items: [] }));
    expect(await screen.findByText("주문이 없습니다")).toBeInTheDocument();
    document.body.replaceChildren();
    vi.unstubAllGlobals();
    renderOrders("/admin/shop/orders", () => json(403, { status: 403 }));
    expect(await screen.findByText("권한이 없습니다")).toBeInTheDocument();
  });
});
