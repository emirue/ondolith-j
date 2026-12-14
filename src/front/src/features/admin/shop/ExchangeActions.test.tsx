import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { ExchangeActions } from "./ExchangeActions";
import type { Settled } from "./OrderPage";

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

const NO = "20261213-ACDEFGHJK3";
const XID = "5e700000-0000-4000-8000-00000000000c";
const BASE = `/api/admin/shop/orders/${NO}/exchanges/${XID}`;
const BUTTONS = ["수거 확인", "거부", "교환 완료"];
const shown = () => BUTTONS.filter((name) => screen.queryByRole("button", { name }));
const REAUTH = () => json(403, { type: "urn:ondolithj:problem:reauth-required", status: 403, detail: "비밀번호를 다시 확인하세요" });
/** A-505 교환 행(ReturnView, kind exchange). */
const exchangeRow = (over: Record<string, unknown> = {}) => ({
  id: XID, kind: "exchange", status: "requested", reason: "사이즈가 안 맞아요", reject_reason: null, fault: null, fee_policy: null, fee_amount: null, refund_amount: null, refund_id: null,
  new_option_label: "파랑 / S", price_difference: -2000, created_at: "2026-12-13T12:00:00+09:00", items: [{ product_name: "시험 상품", option_label: "빨강 / S", quantity: 1 }], ...over,
});

/** POST 는 posts 에 [경로, 몸] 으로 쌓이고 answers 가 차례로 답한다(모자라면 204). 응답마다 settled 를 지나는지 센다. */
function renderActions(ret: Record<string, unknown>, { orderStatus = "exchange_requested", refundable = true, answers = [] as Response[] } = {}) {
  const posts: [string, unknown][] = [];
  let settledCalls = 0;
  const settled: Settled = (sent) => {
    settledCalls++;
    return sent;
  };
  mockApi(async (req) => {
    const text = await req.text();
    posts.push([new URL(req.url).pathname, text ? JSON.parse(text) : null]);
    return answers.shift() ?? new Response(null, { status: 204 });
  });
  renderWithQuery(<ExchangeActions orderNo={NO} ret={ret} orderStatus={orderStatus} refundable={refundable} settled={settled} />, "/", { notice: true });
  return { posts, settledCalls: () => settledCalls, u: userEvent.setup() };
}

describe("교환 행 동작(A-505 — 3-H2 스펙 5절)", () => {
  it("requested_는_수거_확인과_거부_수거_확인은_묻는_대화_뒤_본문_없이_보낸다", async () => {
    const t = renderActions(exchangeRow());
    expect(shown()).toEqual(["수거 확인", "거부"]);
    // 반품의 귀책 칸이 없다 — 교환 수거는 귀책·배송비를 적지 않는다
    expect(screen.queryByRole("combobox")).toBeNull();
    await t.u.click(screen.getByRole("button", { name: "수거 확인" }));
    const dialog = await screen.findByRole("alertdialog", { name: "수거를 확인할까요?" });
    expect(t.posts).toHaveLength(0);
    await t.u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(t.posts).toEqual([[`${BASE}/collect`, null]]));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("수거를 확인했습니다"));
    expect(t.settledCalls()).toBe(1);
  });

  it("거부는_사유를_싣고_묻지_않으며_422_는_사유_칸_옆", async () => {
    const t = renderActions(exchangeRow(), { answers: [json(422, { status: 422, errors: { reason: "사유를 1~500자로 적어 주세요" } })] });
    await t.u.click(screen.getByRole("button", { name: "거부" }));
    const reason = screen.getByRole("textbox", { name: "거부 사유" });
    await waitFor(() => expect(reason).toHaveAccessibleDescription("사유를 1~500자로 적어 주세요"));
    expect(screen.queryByRole("alertdialog")).toBeNull();
    await t.u.type(reason, "사용 흔적이 있습니다");
    await t.u.click(screen.getByRole("button", { name: "거부" }));
    await waitFor(() => expect(t.posts).toHaveLength(2));
    expect(t.posts).toEqual([[`${BASE}/reject`, { reason: "" }], [`${BASE}/reject`, { reason: "사용 흔적이 있습니다" }]]);
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("교환을 거부했습니다"));
    expect(t.settledCalls()).toBe(2);
  });

  it("차액_0_의_교환_완료는_곧바로_발송합니다_환불이_없으면_완료_문구만", async () => {
    const t = renderActions(exchangeRow({ status: "collected", price_difference: 0 }), { orderStatus: "exchange_collected", answers: [json(200, { return_id: XID, order_status: "exchange_shipped", refund: null })] });
    expect(shown()).toEqual(["교환 완료"]);
    await t.u.click(screen.getByRole("button", { name: "교환 완료" }));
    const dialog = await screen.findByRole("alertdialog", { name: "교환을 마칠까요?" });
    expect(dialog).toHaveAccessibleDescription("곧바로 발송합니다");
    expect(t.posts).toHaveLength(0);
    await t.u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(t.posts).toEqual([[`${BASE}/complete`, null]]));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent(/^교환을 마쳤습니다$/));
  });

  it("음수_차액의_교환_완료는_환불_금액을_보이고_재인증이면_같은_대화에_비밀번호_칸과_설명이_남고_result_문구", async () => {
    const t = renderActions(exchangeRow({ status: "collected" }), {
      orderStatus: "exchange_collected",
      answers: [REAUTH(), new Response(null, { status: 204 }), json(200, { return_id: XID, order_status: "exchange_shipped", refund: { id: "r1", status: "requested", amount: 2000, result: "disabled" } })],
    });
    await t.u.click(screen.getByRole("button", { name: "교환 완료" }));
    const dialog = await screen.findByRole("alertdialog", { name: "교환을 마칠까요?" });
    const TEXT = "2,000원(품목 몫까지)을 환불하고 발송합니다";
    expect(dialog).toHaveAccessibleDescription(TEXT);
    await t.u.click(within(dialog).getByRole("button", { name: "확인" }));
    const password = await within(dialog).findByLabelText("관리자 비밀번호 재확인");
    expect(dialog).toHaveTextContent(TEXT);
    await t.u.type(password, "reauth-pass-fake-3h2");
    await t.u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(t.posts.map((p) => p[0])).toEqual([`${BASE}/complete`, "/api/admin/reauth", `${BASE}/complete`]));
    expect(t.posts[2][1]).toBeNull();
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent(/^교환을 마쳤습니다 — 결제 설정을 확인하세요$/));
  });

  it("교환_완료는_수거한_교환과_교환수거_주문에서만_음수_차액은_order_refund_도_양수_차액은_단추_대신_글자", async () => {
    const LATER = "차액 결제는 아직 받지 않습니다";
    const cases: [string, string, number, boolean, string[], boolean][] = [
      // [교환 상태, 주문 상태, 차액, refundable, 단추, 양수 글자]
      ["collected", "exchange_collected", 0, false, ["교환 완료"], false],
      ["collected", "exchange_collected", -2000, true, ["교환 완료"], false],
      ["collected", "exchange_collected", -2000, false, [], false],
      ["collected", "exchange_collected", 3000, true, [], true],
      // 마친 뒤(교환발송)·도착 뒤·거부 뒤에는 행 동작이 없다 — 송장·도착은 주문 단추다
      ["collected", "exchange_shipped", -2000, true, [], false],
      ["settled", "delivered", -2000, true, [], false],
      ["rejected", "delivered", 0, true, [], false],
    ];
    for (const [status, orderStatus, diff, refundable, expected, later] of cases) {
      const label = `${status} ${orderStatus} ${diff} ${refundable}`;
      renderActions(exchangeRow({ status, price_difference: diff }), { orderStatus, refundable });
      expect(shown(), label).toEqual(expected);
      expect(!!screen.queryByText(LATER), label).toBe(later);
      document.body.replaceChildren();
      vi.unstubAllGlobals();
    }
  });
});
