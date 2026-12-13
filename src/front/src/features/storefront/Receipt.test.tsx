import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { Receipt } from "./Receipt";

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

const NO = "20261213-ACDEFGHJK3";
const BUSINESS = {
  name: "온돌 상점", owner: "홍대표", reg_no: "000-00-00000", sales_no: "제2026-시험-0000호", address: "시험시 시험로 1",
  phone: "02-0000-0000", email: "shop@ondolith.test", privacy_on: "김책임", fax: "", hours: "",
};
const done = (over: Record<string, unknown>) => ({
  id: crypto.randomUUID(), kind: "partial", status: "done", done_via: "pg", requester: "customer", amount: 1000, reason: "", reject_reason: null,
  created_at: "2026-12-13T11:00:00+09:00", done_at: "2026-12-14T11:00:00+09:00", items: [], ...over,
});
/** 비회원 주문의 가린 응답 그대로(PF-8). */
const order = (over: Record<string, unknown> = {}) => ({
  order_no: NO, status: "delivered", created_at: "2026-12-13T10:00:00+09:00", delivered_at: null,
  subtotal_amount: 32000, discount_amount: 2000, shipping_fee: 3000, total_amount: 33000,
  orderer_email: "g***@ondolith.test", orderer_phone: "010****5678", receiver_name: "홍**", receiver_phone: "010****5678",
  postcode: null, address1: "시험시 시험구 ***", address2: null, delivery_memo: null,
  items: [
    { id: "i1", product_name: "<b>머그</b>", option_label: "빨강 / S", unit_price: 15000, quantity: 2, line_amount: 30000, discount_amount: 2000, settled_quantity: 1 },
    { id: "i2", product_name: "컵받침", option_label: "", unit_price: 2000, quantity: 1, line_amount: 2000, discount_amount: 0, settled_quantity: 0 },
  ],
  shipments: [], refunds: [], ...over,
});

function renderReceipt(view: Response) {
  mockApi(async (req) => {
    const { pathname } = new URL(req.url);
    if (pathname === "/api/site") return json(200, { name: "온돌", type: "shop", business: BUSINESS });
    if (pathname === `/api/shop/orders/${NO}`) return view.clone();
    return json(404, { status: 404 });
  });
  renderWithQuery(<Routes><Route path="/orders/:orderNo/receipt" element={<Receipt />} /></Routes>, `/orders/${NO}/receipt`);
}

describe("주문서(P-509 — 3-G PG-25)", () => {
  it("사업자_정보_주문번호_품목_스냅샷_금액_넷_환불_완료와_그_길", async () => {
    renderReceipt(json(200, order({
      refunds: [
        done({ amount: 13000, done_via: "pg" }),
        done({ amount: 0, done_via: "zero" }),
        done({ kind: "cancel", amount: 5000, done_via: "direct" }),
        done({ status: "requested", done_via: null, done_at: null, amount: 700 }),
      ],
    })));
    expect(await screen.findByRole("heading", { level: 1, name: "주문서" })).toBeInTheDocument();
    const seller = await screen.findByRole("region", { name: "판매자" });
    for (const text of ["상호", "온돌 상점", "대표자명", "홍대표", "사업자등록번호", "000-00-00000", "통신판매업신고번호", "제2026-시험-0000호", "시험시 시험로 1", "02-0000-0000", "shop@ondolith.test", "김책임"]) {
      expect(seller, text).toHaveTextContent(text);
    }
    // 빈 칸은 그리지 않는다(바닥글과 같다)
    expect(seller).not.toHaveTextContent("팩스");
    const main = screen.getByRole("main");
    expect(main).toHaveTextContent(NO);
    expect(main).toHaveTextContent(new Date("2026-12-13T10:00:00+09:00").toLocaleString());
    const items = screen.getByRole("list", { name: "상품" });
    expect(within(items).getAllByRole("listitem").map((li) => li.textContent)).toEqual([
      "<b>머그</b> 빨강 / S15,000원 × 2개 = 30,000원", "컵받침2,000원 × 1개 = 2,000원",
    ]);
    expect(document.querySelector("main b")).toBeNull();
    const amounts = screen.getByRole("region", { name: "금액" });
    for (const text of ["상품 합계32,000원", "할인-2,000원", "배송비3,000원", "결제 금액33,000원"]) expect(amounts, text).toHaveTextContent(text);
    const refunds = screen.getByRole("list", { name: "환불 완료" });
    expect(within(refunds).getAllByRole("listitem").map((li) => li.firstElementChild?.textContent)).toEqual([
      "부분 환불 · 환불 완료", "부분 환불 · 정산 완료(0원)", "주문 취소 · 직접 송금으로 환불됨",
    ]);
    expect(refunds).toHaveTextContent("13,000원");
    expect(refunds).not.toHaveTextContent("700원");
  });

  it("실_결제액은_합계_빼기_done_합", async () => {
    renderReceipt(json(200, order({
      refunds: [
        done({ amount: 10000 }),
        done({ amount: 3000, done_via: "direct" }),
        done({ status: "requested", done_via: null, amount: 5000 }),
        done({ status: "sent", done_via: null, amount: 4000 }),
        done({ status: "rejected", done_via: null, amount: 1000, reject_reason: "아님" }),
      ],
    })));
    const amounts = await screen.findByRole("region", { name: "금액" });
    expect(amounts).toHaveTextContent("환불 완료 합계-13,000원");
    expect(amounts).toHaveTextContent("실 결제액20,000원");
  });

  it("환불이_없으면_실_결제액은_결제_금액이고_환불_목록이_없다", async () => {
    renderReceipt(json(200, order()));
    const amounts = await screen.findByRole("region", { name: "금액" });
    expect(amounts).toHaveTextContent("실 결제액33,000원");
    expect(screen.queryByRole("list", { name: "환불 완료" })).toBeNull();
  });

  it("법정_영수증이_아니다_한_줄", async () => {
    renderReceipt(json(200, order()));
    expect(await screen.findByText("이 주문서는 법정 영수증이 아닙니다 — 카드 영수증은 결제사에서 받으세요")).toBeInTheDocument();
  });

  it("인쇄_단추는_window_print_이고_인쇄할_때_숨는다", async () => {
    const print = vi.spyOn(window, "print").mockImplementation(() => {});
    renderReceipt(json(200, order()));
    const button = await screen.findByRole("button", { name: "인쇄" });
    expect(button).toHaveClass("print:hidden");
    await userEvent.setup().click(button);
    expect(print).toHaveBeenCalledTimes(1);
  });

  it("404_면_비회원_조회_링크만", async () => {
    renderReceipt(json(404, { status: 404, detail: "찾을 수 없습니다" }));
    expect(await screen.findByRole("heading", { level: 1, name: "찾을 수 없습니다" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "비회원 주문 조회" })).toHaveAttribute("href", "/orders/guest");
    expect(screen.queryByRole("button", { name: "인쇄" })).toBeNull();
    expect(screen.queryByRole("region", { name: "금액" })).toBeNull();
    expect(screen.queryByRole("region", { name: "판매자" })).toBeNull();
  });
});
