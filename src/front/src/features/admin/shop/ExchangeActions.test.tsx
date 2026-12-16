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

  it("거부는_묻고_사유를_싣고_422_면_대화가_닫히고_사유_칸_옆(FR-725)", async () => {
    const t = renderActions(exchangeRow(), { answers: [json(422, { status: 422, errors: { reason: "사유를 1~500자로 적어 주세요" } })] });
    const ask = async () => {
      await t.u.click(screen.getByRole("button", { name: "거부" }));
      await t.u.click(within(await screen.findByRole("alertdialog", { name: "교환을 거부할까요?" })).getByRole("button", { name: "확인" }));
    };
    await ask();
    const reason = screen.getByRole("textbox", { name: "거부 사유" });
    await waitFor(() => expect(reason).toHaveAccessibleDescription("사유를 1~500자로 적어 주세요"));
    expect(screen.queryByRole("alertdialog")).toBeNull();
    await waitFor(() => expect(reason).toHaveFocus());
    await t.u.type(reason, "사용 흔적이 있습니다");
    await ask();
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

  it("교환_완료는_수거한_교환과_교환수거_주문에서만_음수_차액은_order_refund_도_양수_차액은_refundable_무관", async () => {
    // 3-H2a 의 막음 글자는 3-H2b 가 지웠다 — 어느 경우에도 없다
    const LATER = "차액 결제는 아직 받지 않습니다";
    const cases: [string, string, number, boolean, string[]][] = [
      // [교환 상태, 주문 상태, 차액, refundable, 단추]
      ["collected", "exchange_collected", 0, false, ["교환 완료"]],
      ["collected", "exchange_collected", -2000, true, ["교환 완료"]],
      ["collected", "exchange_collected", -2000, false, []],
      ["collected", "exchange_collected", 3000, true, ["교환 완료"]],
      ["collected", "exchange_collected", 3000, false, ["교환 완료"]],
      // 마친 뒤(차액결제대기·교환발송)·도착 뒤·거부 뒤에는 완료 단추가 없다 — 송장·도착은 주문 단추다
      ["collected", "exchange_payment_pending", 3000, true, []],
      ["collected", "exchange_shipped", -2000, true, []],
      ["settled", "delivered", -2000, true, []],
      ["rejected", "delivered", 0, true, []],
    ];
    for (const [status, orderStatus, diff, refundable, expected] of cases) {
      const label = `${status} ${orderStatus} ${diff} ${refundable}`;
      renderActions(exchangeRow({ status, price_difference: diff }), { orderStatus, refundable });
      expect(shown(), label).toEqual(expected);
      expect(screen.queryByText(LATER), label).toBeNull();
      document.body.replaceChildren();
      vi.unstubAllGlobals();
    }
  });

  it("양수_차액의_교환_완료는_손님이_결제하면_발송합니다_refundable_무관", async () => {
    const t = renderActions(exchangeRow({ status: "collected", price_difference: 2000 }), {
      orderStatus: "exchange_collected",
      refundable: false,
      answers: [json(200, { return_id: XID, order_status: "exchange_payment_pending", refund: null })],
    });
    await t.u.click(screen.getByRole("button", { name: "교환 완료" }));
    const dialog = await screen.findByRole("alertdialog", { name: "교환을 마칠까요?" });
    expect(dialog).toHaveAccessibleDescription("손님이 차액 2,000원을 결제하면 발송합니다");
    await t.u.click(within(dialog).getByRole("button", { name: "확인" }));
    // 재인증이 없다 — 돈이 나가지 않는다
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent(/^교환을 마쳤습니다$/));
    expect(t.posts).toEqual([[`${BASE}/complete`, null]]);
  });
});

const PAYMENT = `${BASE}/payment/recheck`;
const PAID = `${BASE}/paid-directly`;
const SURE = "PG 밖에서 차액을 받은 것을 확인했습니다";
const DIFF_BUTTONS = ["차액 결제 다시 확인", "차액 직접 받음"];
const diffShown = () => DIFF_BUTTONS.filter((name) => screen.queryByRole("button", { name }));
/** 차액결제대기 주문의 수거한 교환(Δ 2,000). */
const waiting = (over: Record<string, unknown> = {}) => exchangeRow({ status: "collected", price_difference: 2000, diff_payment: null, unpaid_days: null, ...over });
const PENDING = { orderStatus: "exchange_payment_pending" };

describe("차액결제대기의 교환 행(A-505 — 3-H2 스펙 5절 3-H2b)", () => {
  it("차액결제대기면_차액_미납_n일_unpaid_days_null_이면_없음", async () => {
    renderActions(waiting({ unpaid_days: 15 }), PENDING);
    expect(await screen.findByText(/^차액 미납 15일$/)).toBeInTheDocument();
    document.body.replaceChildren();
    vi.unstubAllGlobals();

    renderActions(waiting(), PENDING);
    expect(screen.queryByText(/차액 미납/)).toBeNull();
  });

  it("diff_payment_pending_이면_차액_결제_다시_확인_결과_알림", async () => {
    const cases: [string, string][] = [["paid", "차액 결제가 확인되었습니다"], ["failed", "차액 결제를 실패로 닫았습니다"]];
    for (const [result, text] of cases) {
      const t = renderActions(waiting({ diff_payment: { status: "pending", amount: 2000 } }), { ...PENDING, answers: [json(200, { result })] });
      // 결과를 모르는 동안 직접 받음은 없다(서버 409 CHECK_FIRST 와 같은 조건)
      expect(diffShown(), result).toEqual(["차액 결제 다시 확인"]);
      expect(screen.queryByRole("checkbox", { name: SURE }), result).toBeNull();
      await t.u.click(screen.getByRole("button", { name: "차액 결제 다시 확인" }));
      await waitFor(() => expect(screen.getByTestId("notice"), result).toHaveTextContent(new RegExp(`^${text}$`)));
      expect(t.posts, result).toEqual([[PAYMENT, null]]);
      expect(t.settledCalls(), result).toBe(1);
      document.body.replaceChildren();
      vi.unstubAllGlobals();
    }
  });

  it("차액_면제는_직접_받음과_같은_조건에서_묻고_사유를_보낸다", async () => {
    const cases: [Record<string, unknown> | null, boolean, boolean][] = [
      // [diff_payment, refundable, 보임]
      [{ status: "failed", amount: 2000 }, true, true],
      [null, false, false],
      [{ status: "pending", amount: 2000 }, true, false],
    ];
    for (const [payment, refundable, shown] of cases) {
      renderActions(waiting({ diff_payment: payment }), { ...PENDING, refundable });
      expect(!!screen.queryByRole("button", { name: "차액 면제" }), `${payment?.status} ${refundable}`).toBe(shown);
      document.body.replaceChildren();
      vi.unstubAllGlobals();
    }

    const t = renderActions(waiting(), { ...PENDING, answers: [new Response(null, { status: 204 })] });
    await t.u.type(screen.getByRole("textbox", { name: "사유" }), "연락이 닿지 않음");
    await t.u.click(screen.getByRole("button", { name: "차액 면제" }));
    const dialog = await screen.findByRole("alertdialog", { name: "차액을 받지 않고 발송할까요?" });
    expect(dialog).toHaveTextContent("차액 2,000원을 받지 않고 발송합니다");
    await t.u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent(/^차액을 면제했습니다$/));
    expect(t.posts).toEqual([[`${BASE}/waive-difference`, { reason: "연락이 닿지 않음" }]]);
    expect(t.settledCalls()).toBe(1);
  });

  it("직접_받음은_refundable_이고_pending_approved_가_없을_때만_확인란_사유_재인증", async () => {
    const cases: [Record<string, unknown> | null, boolean, string, boolean][] = [
      // [diff_payment, refundable, 주문 상태, 확인란]
      [null, true, "exchange_payment_pending", true],
      [{ status: "failed", amount: 2000 }, true, "exchange_payment_pending", true],
      [null, false, "exchange_payment_pending", false],
      [{ status: "pending", amount: 2000 }, true, "exchange_payment_pending", false],
      [{ status: "approved", amount: 2000 }, true, "exchange_payment_pending", false],
      [null, true, "exchange_shipped", false],
    ];
    for (const [payment, refundable, orderStatus, sure] of cases) {
      const label = `${payment?.status ?? "null"} ${refundable} ${orderStatus}`;
      renderActions(waiting({ diff_payment: payment }), { orderStatus, refundable });
      expect(!!screen.queryByRole("checkbox", { name: SURE }), label).toBe(sure);
      // 확인란을 고르기 전에는 단추가 없다
      expect(screen.queryByRole("button", { name: "차액 직접 받음" }), label).toBeNull();
      document.body.replaceChildren();
      vi.unstubAllGlobals();
    }

    const t = renderActions(waiting({ diff_payment: { status: "failed", amount: 2000 } }), {
      ...PENDING,
      answers: [json(422, { status: 422, errors: { reason: "사유를 1~500자로 적어 주세요" } }), REAUTH(), new Response(null, { status: 204 }), new Response(null, { status: 204 })],
    });
    await t.u.click(screen.getByRole("checkbox", { name: SURE }));
    expect(diffShown()).toEqual(["차액 직접 받음"]);
    // 사유 칸이 있어 묻지 않고 보낸다 — 422 가 사유 칸 옆에 보이게(3-G 「직접 돌려줌」 꼴)
    await t.u.click(screen.getByRole("button", { name: "차액 직접 받음" }));
    const reason = screen.getByRole("textbox", { name: "사유" });
    await waitFor(() => expect(reason).toHaveAccessibleDescription("사유를 1~500자로 적어 주세요"));
    expect(screen.queryByRole("alertdialog")).toBeNull();
    await t.u.type(reason, "계좌 이체로 받음");
    await t.u.click(screen.getByRole("button", { name: "차액 직접 받음" }));
    const dialog = await screen.findByRole("alertdialog", { name: "차액을 직접 받은 것으로 적을까요?" });
    await t.u.type(within(dialog).getByLabelText("관리자 비밀번호 재확인"), "reauth-pass-fake-3h2b");
    await t.u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent(/^차액을 직접 받은 것으로 적었습니다$/));
    expect(t.posts.map((p) => p[0])).toEqual([PAID, PAID, "/api/admin/reauth", PAID]);
    expect(t.posts[0][1]).toEqual({ reason: "" });
    expect(t.posts[3][1]).toEqual({ reason: "계좌 이체로 받음" });
  });
});
