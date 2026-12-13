import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { PaymentsPage } from "./PaymentsPage";

// 날짜 단추는 브라우저 시간대의 오늘로 센다 — 새벽(UTC 로는 전날)에서 시작한다. 시계는 흐른다(다시 읽은 시각 dataUpdatedAt 이 바뀌게)
beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"], shouldAdvanceTime: true });
  vi.setSystemTime(new Date(2026, 11, 13, 1, 30));
});
afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

const AT = "2026-12-12T03:04:05Z";
const U = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
const NO = (n: number) => `20261212-ACDEFGHJK${n}`;
const row = (n: number, over: Record<string, unknown> = {}) => ({
  payment_id: U(n), order_no: NO(n), kind: "order", created_at: AT, status: "pending", order_status: "payment_pending", amount: 15000, key_head: "tpay",
  recorded_status: null, pg_status: "DONE", pg_amount: 15000, diff: "paid_not_recorded", resolvable: true, webhook_failed: false, ...over,
});
const list = (items: unknown[], over: Record<string, unknown> = {}) => ({ from: "2026-12-06", to: "2026-12-13", page: 0, has_next: false, items, ...over });

type Opts = { list?: () => Response; resolve?: () => Response | Promise<Response>; can?: Record<string, boolean> };

/** GET /api/me 는 can, 목록 GET 은 list, 반영 POST 는 resolve 가 답한다. 목록 주소·POST 경로를 모은다. */
function renderPayments({ list: answer = () => json(200, list([row(1)])), resolve = () => json(200, { result: "paid" }), can = { "payment.view": true, "order.update": true } }: Opts = {}) {
  const gets: URL[] = [];
  const posts: string[] = [];
  mockApi((req) => {
    const url = new URL(req.url);
    if (url.pathname === "/api/me") return json(200, { can });
    if (req.method === "POST") {
      posts.push(url.pathname);
      return resolve();
    }
    gets.push(url);
    return answer();
  });
  renderWithQuery(<PaymentsPage />, "/admin/shop/payments", { notice: true });
  return { gets, posts };
}

const table = async () => within(await screen.findByRole("table", { name: "결제 목록" }));
/** 주문번호 줄의 칸 글자. 칸 차례: 생성 시각·주문번호·결제 키·우리 상태·금액·저장 원문 상태·PG 상태·PG 금액·차이·반영 */
const cellsOf = async (orderNo: string) => within((await table()).getByText(orderNo).closest("tr")!).getAllByRole("cell").map((c) => c.textContent);
const DIFF = 8;
const PG = 6;
const between = (from: string, to: string) => (Date.parse(to) - Date.parse(from)) / 86_400_000;

describe("결제 목록(A-508)", () => {
  it("P3E_13_1주일_1개월_단추가_날짜를_채우고_1개월은_31일_안", async () => {
    const { gets } = renderPayments();
    expect(await screen.findByRole("heading", { level: 2, name: "결제 목록" })).toHaveFocus();
    const from = screen.getByLabelText("시작일") as HTMLInputElement;
    const to = screen.getByLabelText("종료일") as HTMLInputElement;
    expect(from).toHaveAttribute("type", "date");
    // 처음은 오늘까지 1주일 — 서버 기본과 같다
    expect([from.value, to.value]).toEqual(["2026-12-06", "2026-12-13"]);
    await waitFor(() => expect(gets).toHaveLength(1));
    expect(Object.fromEntries(gets[0]!.searchParams)).toEqual({ from: "2026-12-06", to: "2026-12-13", page: "0" });
    const u = userEvent.setup();
    await u.click(screen.getByRole("button", { name: "1개월" }));
    expect([from.value, to.value]).toEqual(["2026-11-13", "2026-12-13"]);
    expect(between(from.value, to.value)).toBeLessThanOrEqual(31);
    // 단추는 날짜만 채운다 — 조회(PG 호출)는 「조회」가 보낸다
    expect(gets).toHaveLength(1);
    await u.selectOptions(screen.getByLabelText("상태"), "pending");
    await u.click(screen.getByRole("button", { name: "조회" }));
    await waitFor(() => expect(gets).toHaveLength(2));
    expect(Object.fromEntries(gets[1]!.searchParams)).toEqual({ from: "2026-11-13", to: "2026-12-13", status: "pending", page: "0" });
    await u.click(screen.getByRole("button", { name: "1주일" }));
    expect([from.value, to.value]).toEqual(["2026-12-06", "2026-12-13"]);
  });

  it("P3E_13_diff_문구_일곱과_pg_status_글자와_webhook_failed_표지", async () => {
    renderPayments({
      list: () =>
        json(200, list([
          row(1, { status: "failed", diff: "failed_but_done", resolvable: false }),
          row(2, { status: "approved", pg_status: "WAITING_FOR_DEPOSIT", diff: "approved_not_done", resolvable: false }),
          row(3, { pg_status: null, pg_amount: null, diff: "not_checked", resolvable: false }),
          row(4, { pg_status: "PARTIAL_CANCELED", diff: "pg_pending", resolvable: false }),
          row(5, { pg_status: "CANCELED", diff: "pg_cancelled" }),
          row(6, { pg_amount: 16000, diff: "amount_mismatch", resolvable: false }),
          row(7, { status: "failed", recorded_status: null, diff: "other_order", resolvable: false }),
          row(8, { diff: "lookup_failed", pg_status: null, pg_amount: null, resolvable: false, webhook_failed: true }),
        ])),
    });
    const diff = async (n: number) => (await cellsOf(NO(n)))[DIFF];
    expect(await diff(1)).toBe("토스페이먼츠 상점관리자에서 이 결제를 취소(환불)하세요");
    expect(await diff(2)).toBe("PG 에서 취소됐거나 입금이 되돌려졌습니다. 발송 전에 확인하세요");
    expect(await diff(3)).toBe("조회하지 않았습니다 — 기간을 줄이거나 다음 쪽에서 다시 보세요");
    expect(await diff(4)).toBe("PG 가 결과를 정하지 않았거나 부분 취소된 결제입니다 — 토스페이먼츠 상점관리자에서 확인하세요");
    expect(await diff(5)).toBe("PG 에서 취소된 결제입니다 — 반영하면 결제실패로 닫습니다");
    expect(await diff(6)).toBe("금액이 주문과 다릅니다 — 토스페이먼츠 상점관리자에서 이 결제를 취소한 뒤 다시 조회해 반영하세요");
    expect(await diff(7)).toBe("PG 가 다른 주문번호로 답했습니다(PG 상태 DONE) — 토스페이먼츠 상점관리자에서 확인하세요");
    // PG 상태 칸은 조회 원문의 글자 그대로 — 부분 취소와 진행 중을 사람이 가른다
    expect((await cellsOf(NO(4)))[PG]).toBe("PARTIAL_CANCELED");
    expect((await cellsOf(NO(8)))[DIFF]).toContain("웹훅 처리 실패");
    expect((await cellsOf(NO(1)))[DIFF]).not.toContain("웹훅 처리 실패");
  });

  it("refund_세_문구", async () => {
    renderPayments({
      list: () =>
        json(200, list([
          row(1, { status: "approved", pg_status: "PARTIAL_CANCELED", diff: "refund_sent", resolvable: false }),
          row(2, { status: "approved", pg_status: "PARTIAL_CANCELED", diff: "refund_unrecorded", resolvable: false }),
          row(3, { status: "approved", pg_status: "CANCELED", diff: "refund_mismatch", resolvable: false }),
        ])),
    });
    expect((await cellsOf(NO(1)))[DIFF]).toBe("우리 환불을 결제사에 보내고 결과를 기다리는 중입니다 — 주문 상세에서 다시 확인하세요");
    expect((await cellsOf(NO(2)))[DIFF]).toBe("결제사에서는 환불됐지만 우리 기록이 아직입니다 — 주문 상세에서 다시 확인하세요");
    expect((await cellsOf(NO(3)))[DIFF]).toBe("결제사 취소 금액이 우리 환불 기록과 다릅니다 — 상점관리자와 주문 상세를 확인하세요");
  });

  it("P3E_13_not_checked_는_일치로_그리지_않는다", async () => {
    renderPayments({ list: () => json(200, list([row(1, { diff: "not_checked", pg_status: null, pg_amount: null, resolvable: false }), row(2, { status: "approved", diff: "match", resolvable: false })])) });
    const unchecked = (await cellsOf(NO(1)))[DIFF];
    expect(unchecked).not.toContain("일치");
    expect(unchecked).toContain("조회하지 않았습니다");
    expect((await cellsOf(NO(2)))[DIFF]).toBe("일치");
  });

  it("P3E_13_반영_단추는_resolvable_이고_order_update_일_때만_확인_대화_뒤_POST_결과는_role_status", async () => {
    const rows = [row(1), row(2, { diff: "pg_pending", pg_status: "IN_PROGRESS", resolvable: false })];
    // 반영 뒤 다시 읽으면 그 줄은 approved·match 라 단추가 없다
    const after = [row(1, { status: "approved", order_status: "paid", diff: "match", resolvable: false }), rows[1]];
    let resolved = false;
    const { gets, posts } = renderPayments({
      list: () => json(200, list(resolved ? after : rows)),
      resolve: () => {
        resolved = true;
        return json(200, { result: "paid" });
      },
    });
    const t = await table();
    await waitFor(() => expect(t.getAllByRole("button", { name: "PG 결과로 반영" })).toHaveLength(1));
    expect(within(t.getByText(NO(2)).closest("tr")!).queryByRole("button")).toBeNull();
    const u = userEvent.setup();
    await u.click(within(t.getByText(NO(1)).closest("tr")!).getByRole("button", { name: "PG 결과로 반영" }));
    const dialog = await screen.findByRole("alertdialog", { name: "PG 결과로 반영할까요?" });
    expect(posts).toEqual([]);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("PG 결과로 반영했습니다 — 결제 완료"));
    expect(screen.getByTestId("notice")).toHaveAttribute("role", "status");
    expect(posts).toEqual([`/api/admin/shop/payments/${U(1)}/resolve`]);
    // 목록을 다시 읽는다. 반영한 줄의 단추가 사라져 초점은 제목으로
    await waitFor(() => expect(gets).toHaveLength(2));
    await waitFor(() => expect(screen.getByRole("heading", { level: 2, name: "결제 목록" })).toHaveFocus());
    expect(t.queryByRole("button", { name: "PG 결과로 반영" })).toBeNull();
  });

  it("P3E_13_order_update_가_없으면_반영_단추가_없다", async () => {
    renderPayments({ can: { "payment.view": true, "order.update": false } });
    const t = await table();
    await t.findByText(NO(1));
    await act(() => new Promise((r) => setTimeout(r, 20)));
    expect(t.queryByRole("button")).toBeNull();
  });

  it("반영_중에는_단추가_꺼지고_POST_는_한_번", async () => {
    let release!: () => void;
    const held = new Promise<Response>((r) => (release = () => r(json(200, { result: "failed" }))));
    const { posts } = renderPayments({ resolve: () => held });
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "PG 결과로 반영" }));
    const dialog = await screen.findByRole("alertdialog", { name: "PG 결과로 반영할까요?" });
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    const busy = await within(dialog).findByRole("button", { name: "처리 중…" });
    expect(busy).toHaveAttribute("aria-disabled", "true");
    await u.click(busy);
    await u.click(busy);
    expect(posts).toHaveLength(1);
    release();
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("PG 결과로 반영했습니다 — 결제 실패"));
    expect(posts).toHaveLength(1);
  });

  it("P3E_13_결제_키_전체를_그리지_않는다", async () => {
    // 응답에는 앞 네 글자만 온다. 혹시 전체 키가 실려 와도 그리지 않는다
    const LEAK = "tpay-FAKE-p3e-LEAK-0001";
    renderPayments({ list: () => json(200, list([row(1, { payment_key: LEAK })])) });
    expect((await cellsOf(NO(1)))[2]).toBe("tpay…");
    expect(document.body.textContent).not.toContain(LEAK);
    expect(document.body.innerHTML).not.toContain(LEAK);
  });

  it("P3E_13_422_는_칸_오류", async () => {
    renderPayments({ list: () => json(422, { status: 422, errors: { from: "시작일이 종료일보다 늦습니다", to: "기간은 31일까지입니다" } }) });
    await waitFor(() => expect(screen.getByLabelText("시작일")).toHaveAccessibleDescription("시작일이 종료일보다 늦습니다"));
    expect(screen.getByLabelText("종료일")).toHaveAccessibleDescription("기간은 31일까지입니다");
    expect(screen.getByLabelText("시작일")).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByLabelText("시작일")).toHaveFocus();
    expect(screen.queryByRole("table")).toBeNull();
    expect(screen.queryByText("결제 목록을 불러오지 못했습니다")).toBeNull();
  });
});
