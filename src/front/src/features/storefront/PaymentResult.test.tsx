import { act, cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { StrictMode } from "react";
import { BrowserRouter, Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi } from "@/test-api";
import { PaymentFail, PaymentResult } from "./PaymentResult";

const ORDER = "20261212-ACDEFGHJKM";
const KEY = "tpay-FAKE-0001";
const PAID = { order_no: ORDER, status: "paid", total_amount: 32000 };
const UNKNOWN = "결제 결과를 확인하지 못했습니다. 잠시 뒤 「다시 확인」을 누르세요";
const DECLINED = "결제가 승인되지 않았습니다. 다른 카드로 다시 시도해 주세요";
const SUCCESS = `/checkout/success?paymentKey=${KEY}&orderId=${ORDER}&amount=32000&paymentType=NORMAL`;
const RID = "5e700000-0000-4000-8000-000000000001";
const XPAID = { order_no: ORDER, status: "approved", amount: 2000 };
const XSUCCESS = `/exchange/success?paymentKey=${KEY}&orderId=${RID}&amount=2000&paymentType=NORMAL`;
const CONFIRM = "/api/shop/payments/confirm";
const XCONFIRM = "/api/shop/exchange-payments/confirm";

afterEach(() => {
  history.replaceState(null, "", "/");
  vi.unstubAllGlobals();
});

type Post = { path: string; body: Record<string, unknown>; at: string };

/**
 * 실제 주소창(BrowserRouter)에서 그린다 — 주소 바꾸기가 POST 보다 먼저인지 window.location 으로 본다.
 * 승인 POST(주문·교환 차액)는 posts 에 경로·몸·그때의 주소가 쌓이고 answers 가 차례로 답한다(모자라면 200 paid·approved).
 */
function renderAt(url: string, answers: Response[] = [], { strict = false } = {}) {
  history.replaceState(null, "", url);
  const posts: Post[] = [];
  const f = mockApi(async (req) => {
    const { pathname } = new URL(req.url);
    if ((pathname === CONFIRM || pathname === XCONFIRM) && req.method === "POST") {
      posts.push({ path: pathname, body: JSON.parse(await req.text()), at: location.pathname + location.search });
      return answers.shift() ?? json(200, pathname === CONFIRM ? PAID : XPAID);
    }
    return json(404, { status: 404 });
  });
  const ui = (
    <BrowserRouter>
      <Routes>
        <Route path="/checkout/success" element={<PaymentResult />} />
        <Route path="/checkout/fail" element={<PaymentFail />} />
        <Route path="/exchange/success" element={<PaymentResult />} />
        <Route path="/exchange/fail" element={<PaymentFail />} />
      </Routes>
    </BrowserRouter>
  );
  render(strict ? <StrictMode>{ui}</StrictMode> : ui);
  return { posts, f };
}

const settle = () => act(() => new Promise((r) => setTimeout(r, 50)));

describe("결제 성공 화면(P-408·P-410)", () => {
  it("P3D_21_replaceState_가_POST_보다_먼저이고_주소는_order_만_남는다", async () => {
    const { posts } = renderAt(SUCCESS);
    await screen.findByRole("status");
    expect(posts.map((p) => p.at)).toEqual([`/checkout/success?order=${ORDER}`]);
    expect(location.href).not.toContain("paymentKey");
    expect(location.href).not.toContain(KEY);
    expect(location.href).not.toContain("amount");
  });

  it("P3D_21_본문_키는_셋이고_두_번_마운트해도_POST_한_번", async () => {
    const { posts } = renderAt(SUCCESS, [], { strict: true });
    await screen.findByRole("status");
    await settle();
    expect(posts.map((p) => p.body)).toEqual([{ order_no: ORDER, payment_key: KEY, amount: "32000" }]);
  });

  it("P3D_21_order_만_있으면_키_없는_확인_한_번", async () => {
    const { posts } = renderAt(`/checkout/success?order=${ORDER}`, [], { strict: true });
    expect(await screen.findByRole("status")).toHaveTextContent("결제를 마쳤습니다");
    await settle();
    expect(posts.map((p) => p.body)).toEqual([{ order_no: ORDER }]);
    expect(location.pathname + location.search).toBe(`/checkout/success?order=${ORDER}`);
  });

  it("P3D_21_주문번호_꼴이_아니면_order_를_남기지_않는다", async () => {
    const { f } = renderAt(`/checkout/success?paymentKey=${KEY}&orderId=20261212-acdefghjkm&amount=32000`);
    expect(await screen.findByRole("alert")).toHaveTextContent("결제 정보를 찾을 수 없습니다");
    expect(location.pathname + location.search).toBe("/checkout/success");
    await settle();
    expect(f).not.toHaveBeenCalled();
  });

  it("P3D_21_200_paid_와_awaiting_deposit_문구와_주문번호_금액", async () => {
    renderAt(SUCCESS);
    const done = await screen.findByRole("status");
    await waitFor(() => expect(done).toHaveTextContent("결제를 마쳤습니다"));
    expect(done).toHaveTextContent(`주문번호 ${ORDER}`);
    expect(done).toHaveTextContent("결제 금액 32,000원");
    expect(screen.getByRole("heading", { level: 1, name: "결제 결과" })).toHaveFocus();
    cleanup();
    renderAt(SUCCESS, [json(200, { ...PAID, status: "awaiting_deposit" })]);
    const waiting = await screen.findByRole("status");
    expect(waiting).toHaveTextContent("입금을 기다리고 있습니다");
    expect(waiting).toHaveTextContent(`주문번호 ${ORDER}`);
    expect(waiting).toHaveTextContent("결제 금액 32,000원");
  });

  it("P3E_13_awaiting_deposit_은_입금_기한_안내", async () => {
    renderAt(SUCCESS, [json(200, { ...PAID, status: "awaiting_deposit" })]);
    const waiting = await screen.findByRole("status");
    await waitFor(() => expect(waiting).toHaveTextContent("입금을 기다리고 있습니다. 입금 기한 안에 입금하지 않으면 주문이 취소됩니다"));
    expect(waiting).not.toHaveTextContent("결제를 마쳤습니다");
    cleanup();
    // 결제를 마친 주문에는 기한 안내가 없다
    renderAt(SUCCESS);
    const paid = await screen.findByRole("status");
    await waitFor(() => expect(paid).toHaveTextContent("결제를 마쳤습니다"));
    expect(paid).not.toHaveTextContent("입금 기한");
  });

  it("P3D_21_502_는_다시_확인이고_같은_본문을_다시_보낸다", async () => {
    const { posts } = renderAt(SUCCESS, [json(502, { status: 502, detail: UNKNOWN })]);
    expect(await screen.findByRole("alert")).toHaveTextContent(UNKNOWN);
    expect(screen.queryByRole("link", { name: "장바구니로" })).toBeNull();
    await userEvent.setup().click(screen.getByRole("button", { name: "다시 확인" }));
    expect(await screen.findByRole("status")).toHaveTextContent("결제를 마쳤습니다");
    const body = { order_no: ORDER, payment_key: KEY, amount: "32000" };
    expect(posts.map((p) => p.body)).toEqual([body, body]);
  });

  it("P3D_21_409_422_는_서버_detail_과_장바구니로", async () => {
    const cases: [number, string][] = [[409, "확인할 결제가 없습니다. 결제를 다시 진행해 주세요"], [422, DECLINED], [404, "찾을 수 없습니다"]];
    for (const [status, detail] of cases) {
      renderAt(SUCCESS, [json(status, { status, detail })]);
      expect(await screen.findByRole("alert"), `${status}`).toHaveTextContent(detail);
      expect(screen.getByRole("link", { name: "장바구니로" })).toHaveAttribute("href", "/cart");
      expect(screen.queryByRole("button", { name: "다시 확인" })).toBeNull();
      cleanup();
    }
  });

  it("P3D_21_결제_키를_그리지_않는다", async () => {
    renderAt(SUCCESS, [json(502, { status: 502, detail: UNKNOWN })]);
    await screen.findByRole("alert");
    expect(document.body.textContent).not.toContain(KEY);
    await userEvent.setup().click(screen.getByRole("button", { name: "다시 확인" }));
    await screen.findByRole("status");
    expect(document.body.textContent).not.toContain(KEY);
    expect(document.body.innerHTML).not.toContain(KEY);
  });

  it("P3D_21_값이_없으면_결제_정보를_찾을_수_없습니다", async () => {
    for (const url of ["/checkout/success", `/checkout/success?paymentKey=${KEY}&amount=32000`]) {
      const { f } = renderAt(url);
      expect(await screen.findByRole("alert"), url).toHaveTextContent("결제 정보를 찾을 수 없습니다");
      await settle();
      expect(f, url).not.toHaveBeenCalled();
      cleanup();
    }
  });
});

describe("교환 차액 결제 결과 화면(P-514 — 3-H2 스펙 5절 3-H2b)", () => {
  it("P3H2_15_교환_승인은_교환_경로에_한_번이고_주소는_return_만_남는다", async () => {
    const { posts } = renderAt(XSUCCESS, [], { strict: true });
    await screen.findByRole("status");
    await settle();
    expect(posts).toEqual([{ path: XCONFIRM, body: { return_id: RID, payment_key: KEY, amount: "2000" }, at: `/exchange/success?return=${RID}` }]);
    expect(location.href).not.toContain("paymentKey");
    expect(location.href).not.toContain(KEY);
    expect(location.href).not.toContain("amount");
  });

  it("P3H2_15_return_만_있으면_키_없는_확인이고_502_면_다시_확인", async () => {
    const { posts } = renderAt(`/exchange/success?return=${RID}`, [json(502, { status: 502, detail: UNKNOWN })]);
    expect(await screen.findByRole("alert")).toHaveTextContent(UNKNOWN);
    expect(screen.queryByRole("link", { name: "주문 내역으로" })).toBeNull();
    await userEvent.setup().click(screen.getByRole("button", { name: "다시 확인" }));
    expect(await screen.findByRole("status")).toHaveTextContent("차액 결제를 마쳤습니다");
    expect(posts.map((p) => [p.path, p.body])).toEqual([[XCONFIRM, { return_id: RID }], [XCONFIRM, { return_id: RID }]]);
    expect(location.pathname + location.search).toBe(`/exchange/success?return=${RID}`);
    expect(document.body.textContent).not.toContain(KEY);
  });

  it("P3H2_15_200_이면_차액_결제를_마쳤습니다와_주문_상세로", async () => {
    renderAt(XSUCCESS);
    const done = await screen.findByRole("status");
    await waitFor(() => expect(done).toHaveTextContent("차액 결제를 마쳤습니다"));
    expect(done).toHaveTextContent(`주문번호 ${ORDER}`);
    expect(done).toHaveTextContent("결제 금액 2,000원");
    expect(screen.getByRole("link", { name: "주문 상세로" })).toHaveAttribute("href", `/orders/${ORDER}`);
    expect(screen.queryByRole("link", { name: "장바구니로" })).toBeNull();
    expect(screen.getByRole("heading", { level: 1, name: "결제 결과" })).toHaveFocus();
  });

  it("P3H2_15_교환_id_꼴이_아니면_결제_정보를_찾을_수_없습니다와_주문_내역으로", async () => {
    for (const url of [
      `/exchange/success?paymentKey=${KEY}&orderId=${ORDER}&amount=2000`, `/exchange/success?return=${RID.toUpperCase()}`,
      `/exchange/success?return=${RID}x`, `/exchange/success?order=${ORDER}`, "/exchange/success",
    ]) {
      const { f } = renderAt(url);
      expect(await screen.findByRole("alert"), url).toHaveTextContent("결제 정보를 찾을 수 없습니다");
      expect(screen.getByRole("link", { name: "주문 내역으로" }), url).toHaveAttribute("href", "/orders");
      expect(location.pathname + location.search, url).toBe("/exchange/success");
      await settle();
      expect(f, url).not.toHaveBeenCalled();
      cleanup();
    }
  });

  it("P3H2_15_409_422_404_는_서버_detail_과_주문_내역으로", async () => {
    const cases: [number, string][] = [[409, "결제할 차액이 없습니다"], [422, DECLINED], [404, "찾을 수 없습니다"]];
    for (const [status, detail] of cases) {
      const { posts } = renderAt(XSUCCESS, [json(status, { status, detail })]);
      expect(await screen.findByRole("alert"), `${status}`).toHaveTextContent(detail);
      expect(screen.getByRole("link", { name: "주문 내역으로" })).toHaveAttribute("href", "/orders");
      expect(screen.queryByRole("link", { name: "장바구니로" })).toBeNull();
      expect(screen.queryByRole("button", { name: "다시 확인" })).toBeNull();
      expect(posts.map((p) => p.path)).toEqual([XCONFIRM]);
      cleanup();
    }
  });

  it("P3H2_15_교환_실패_화면은_code_문구와_주문_내역으로이고_다시_결제하기가_없다", async () => {
    // PAY_PROCESS_CANCELED 의 failUrl 에는 orderId 가 없다. 있어도 주문번호를 몰라 결제 문서로 돌아갈 수 없다
    for (const search of ["?code=PAY_PROCESS_CANCELED", `?code=PAY_PROCESS_CANCELED&orderId=${RID}`, `?code=PAY_PROCESS_CANCELED&orderId=${ORDER}`]) {
      const { f } = renderAt(`/exchange/fail${search}`);
      expect(await screen.findByRole("alert"), search).toHaveTextContent("결제를 취소했습니다");
      expect(screen.getByRole("link", { name: "주문 내역으로" }), search).toHaveAttribute("href", "/orders");
      expect(screen.queryByRole("button", { name: "다시 결제하기" }), search).toBeNull();
      expect(f).not.toHaveBeenCalled();
      cleanup();
    }
    // 주문 결제 실패 화면은 그대로 — 주문 내역 링크가 없다
    renderAt(`/checkout/fail?code=PAY_PROCESS_CANCELED&orderId=${ORDER}`);
    expect(await screen.findByRole("button", { name: "다시 결제하기" })).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "주문 내역으로" })).toBeNull();
  });
});

describe("결제 실패 화면(P-409)", () => {
  it("P3D_21_실패_화면은_code_문구만이고_message_를_그리지_않는다", async () => {
    const cases: [string, string][] = [
      ["PAY_PROCESS_CANCELED", "결제를 취소했습니다"],
      ["PAY_PROCESS_ABORTED", DECLINED],
      ["REJECT_CARD_COMPANY", DECLINED],
      ["NOT_A_TOSS_CODE", "결제를 마치지 못했습니다"],
      ["", "결제를 마치지 못했습니다"],
    ];
    for (const [code, text] of cases) {
      const message = encodeURIComponent("<img src=x onerror=alert(1)>카드사 원문");
      const { f } = renderAt(`/checkout/fail?code=${code}&message=${message}&orderId=${ORDER}`);
      expect(await screen.findByRole("alert"), code).toHaveTextContent(text);
      expect(document.querySelector("img")).toBeNull();
      expect(document.body.textContent).not.toContain("카드사 원문");
      expect(document.body.textContent).not.toContain("onerror");
      expect(f).not.toHaveBeenCalled();
      cleanup();
    }
  });

  it("실패_화면의_다시_결제하기는_pay_html_주문번호로", async () => {
    // Review Focus 2: 취소·거절 뒤 같은 주문을 다시 결제한다 — 결제 문서는 SPA 밖이라 전체 이동이다
    history.replaceState(null, "", `/checkout/fail?code=PAY_PROCESS_CANCELED&orderId=${ORDER}`);
    const assign = vi.fn();
    vi.stubGlobal("location", { ...window.location, assign });
    renderAt(`/checkout/fail?code=PAY_PROCESS_CANCELED&orderId=${ORDER}`);
    await userEvent.setup().click(await screen.findByRole("button", { name: "다시 결제하기" }));
    expect(assign).toHaveBeenCalledWith(`/pay.html?order=${ORDER}`);
    vi.unstubAllGlobals();
    cleanup();
    for (const orderId of ["", "20261212-acdefghjkm", "../admin"]) {
      renderAt(`/checkout/fail?code=PAY_PROCESS_CANCELED&orderId=${encodeURIComponent(orderId)}`);
      expect(await screen.findByRole("alert"), orderId).toHaveTextContent("결제를 취소했습니다");
      expect(screen.queryByRole("button", { name: "다시 결제하기" }), orderId).toBeNull();
      cleanup();
    }
  });
});
