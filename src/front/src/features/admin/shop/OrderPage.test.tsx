import { cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { OrderPage } from "./OrderPage";

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

const NO = "20261213-ACDEFGHJK3";
const ITEM = "0b8c3b8e-1111-4c1a-9a7e-000000000001";
const CHANGED = "주문 상태가 이미 바뀌었습니다. 새로 고친 뒤 다시 확인하세요";
const CARRIERS = [
  { code: "cj", name: "CJ대한통운" }, { code: "epost", name: "우체국택배" }, { code: "hanjin", name: "한진택배" },
  { code: "lotte", name: "롯데택배" }, { code: "logen", name: "로젠택배" }, { code: "etc", name: "기타" },
];
const order = (over: Record<string, unknown> = {}) => ({
  order_no: NO, status: "paid", created_at: "2026-12-13T10:00:00+09:00", updated_at: "2026-12-13T10:05:00+09:00", delivered_at: null, member: false,
  subtotal_amount: 30000, discount_amount: 0, shipping_fee: 3000, total_amount: 33000,
  orderer_email: "guest@ondolith.test", orderer_phone: "01012345678", receiver_name: "홍길동", receiver_phone: "01012345678",
  postcode: "12345", address1: "시험시 시험구 시험로 1", address2: "101호", delivery_memo: "문 앞",
  items: [{ id: ITEM, product_name: "시험 상품", option_label: "빨강 / S", unit_price: 15000, quantity: 2, line_amount: 30000, discount_amount: 0, settled_quantity: 0 }],
  payments: [{ kind: "initial", status: "approved", amount: 33000, key_head: "tgen", approved_at: "2026-12-13T10:01:00+09:00", created_at: "2026-12-13T10:00:30+09:00" }],
  shipments: [], refunds: [], carriers: CARRIERS, ...over,
});
const ALL = { "order.view": true, "order.update": true, "payment.view": true };

/** GET 상세는 views 가 차례로 답한다(끝이면 마지막 값). POST 는 posts 에 [경로, 몸] 으로 쌓이고 answers 가 차례로 답한다(모자라면 204). */
function renderOrder(views: unknown[], { answers = [] as Response[], can = ALL as Record<string, boolean>, type = "shop" } = {}) {
  const posts: [string, unknown][] = [];
  let gets = 0;
  mockApi(async (req) => {
    const { pathname } = new URL(req.url);
    if (pathname === "/api/site") return json(200, { name: "내 가게", type, order_view: true });
    if (pathname === "/api/me") return json(200, { user: { id: "u1", email: "op@ondolith.test", role: "operator" }, can });
    if (req.method === "GET" && pathname === `/api/admin/shop/orders/${NO}`) {
      const view = views[Math.min(gets++, views.length - 1)];
      return view instanceof Response ? view : json(200, view);
    }
    if (req.method === "POST") {
      const text = await req.text();
      posts.push([pathname, text ? JSON.parse(text) : null]);
      return answers.shift() ?? new Response(null, { status: 204 });
    }
    return json(404, { status: 404 });
  });
  renderWithQuery(<Routes><Route path="/admin/shop/orders/:orderNo" element={<OrderPage />} /></Routes>, `/admin/shop/orders/${NO}`, { notice: true });
  return { posts, gets: () => gets };
}

const settle = () => new Promise((r) => setTimeout(r, 30));
const BUTTONS = ["배송 준비로", "발송 처리", "송장 고치기", "배송 완료로"];
const shown = () => BUTTONS.filter((name) => screen.queryByRole("button", { name }));

describe("주문 상세(A-505·A-506·A-510)", () => {
  it("P3F_18_전체_칸과_결제_행과_송장을_원값으로_그린다", async () => {
    renderOrder([order({ status: "in_transit", shipments: [{ carrier: "cj", carrier_name: "CJ대한통운", tracking_no: "1234-5678-9012", tracking_url: "https://x.test/", shipped_at: "2026-12-13T11:00:00+09:00" }] })]);
    expect(await screen.findByText(NO)).toBeInTheDocument();
    const main = document.body;
    for (const text of ["배송중", "비회원", "홍길동", "01012345678", "guest@ondolith.test", "12345", "시험시 시험구 시험로 1 101호", "문 앞", "시험 상품", "빨강 / S", "33,000원", "3,000원", "CJ대한통운", "1234-5678-9012"]) {
      expect(main, text).toHaveTextContent(text);
    }
    const payments = screen.getByRole("table", { name: "결제" });
    expect(within(payments).getAllByRole("cell").map((c) => c.textContent)).toEqual([
      "initial", "approved", "33,000원", "tgen…", new Date("2026-12-13T10:01:00+09:00").toLocaleString(), new Date("2026-12-13T10:00:30+09:00").toLocaleString(),
    ]);
  });

  it("P3I_11_피킹_대조_링크는_shop_order_update_paid_preparing_일_때만", async () => {
    for (const status of ["paid", "preparing"]) {
      renderOrder([order({ status })]);
      expect(await screen.findByRole("link", { name: "피킹 대조" }), status).toHaveAttribute("href", `/admin/shop/orders/${NO}/pick`);
      cleanup();
      vi.unstubAllGlobals();
    }
    // cms + 주문 있음·배송중·order.update 없음은 링크가 없다
    for (const [status, o] of [["paid", { type: "cms" }], ["in_transit", {}], ["paid", { can: { "order.view": true, "payment.view": true } }]] as const) {
      renderOrder([order({ status })], o);
      await screen.findByText(NO);
      await settle();
      expect(screen.queryByRole("link", { name: "피킹 대조" }), `${status} ${JSON.stringify(o)}`).toBeNull();
      cleanup();
      vi.unstubAllGlobals();
    }
  });

  it("P3F_18_상태마다_단추는_스펙_2_4_표대로", async () => {
    for (const [status, expected] of [
      ["paid", ["배송 준비로"]],
      ["preparing", ["발송 처리"]],
      ["in_transit", ["송장 고치기", "배송 완료로"]],
      ["delivered", []], ["confirmed", []], ["payment_pending", []], ["cancelled", []],
    ] as const) {
      renderOrder([order({ status, shipments: status === "in_transit" ? [{ carrier: "hanjin", carrier_name: "한진택배", tracking_no: "999", tracking_url: null, shipped_at: "2026-12-13T11:00:00+09:00" }] : [] })]);
      await screen.findByText(NO);
      await settle();
      expect(shown(), status).toEqual(expected);
      expect(!!screen.queryByText("발송 전에 결제 목록에서 차이가 없는지 확인하세요"), status).toBe(status === "paid");
      document.body.replaceChildren();
      vi.unstubAllGlobals();
    }
  });

  it("P3F_18_배송_준비로는_확인_뒤_from_to_를_보내고_다시_읽는다_결제_목록_링크는_payment_view_일_때만", async () => {
    const { posts, gets } = renderOrder([order(), order({ status: "preparing" })]);
    const u = userEvent.setup();
    expect(await screen.findByRole("link", { name: "결제 목록" })).toHaveAttribute("href", "/admin/shop/payments");
    await u.click(await screen.findByRole("button", { name: "배송 준비로" }));
    const dialog = await screen.findByRole("alertdialog", { name: "배송 준비로 바꿀까요?" });
    expect(posts).toHaveLength(0);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(posts).toEqual([[`/api/admin/shop/orders/${NO}/transition`, { from: "paid", to: "preparing" }]]));
    await waitFor(() => expect(gets()).toBe(2));
    expect(await screen.findByRole("button", { name: "발송 처리" })).toBeInTheDocument();
    document.body.replaceChildren();
    vi.unstubAllGlobals();
    renderOrder([order()], { can: { "order.view": true, "order.update": true } });
    await screen.findByRole("button", { name: "배송 준비로" });
    expect(screen.getByText("발송 전에 결제 목록에서 차이가 없는지 확인하세요")).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "결제 목록" })).toBeNull();
  });

  it("P3F_18_택배사_선택지는_응답의_carriers_그대로이고_발송_처리는_from_preparing", async () => {
    const odd = [{ code: "lotte", name: "롯데택배" }, { code: "zz", name: "<b>지역 택배</b>" }];
    const { posts } = renderOrder([order({ status: "preparing", carriers: odd }), order({ status: "in_transit" })]);
    const u = userEvent.setup();
    const carrier = await screen.findByRole("combobox", { name: "택배사" });
    expect(within(carrier).getAllByRole("option").filter((o) => (o as HTMLOptionElement).value).map((o) => [(o as HTMLOptionElement).value, o.textContent])).toEqual([["lotte", "롯데택배"], ["zz", "<b>지역 택배</b>"]]);
    await u.selectOptions(carrier, "zz");
    await u.type(screen.getByRole("textbox", { name: "송장번호" }), "1234-5678-9012");
    // 발송 처리는 배송준비 → 배송중으로 상태를 옮겨 묻는다(FR-725 「주문 상태 변경」, 6-A). 취소면 요청 0
    await u.click(screen.getByRole("button", { name: "발송 처리" }));
    await u.click(within(await screen.findByRole("alertdialog", { name: "발송 처리할까요?" })).getByRole("button", { name: "취소" }));
    expect(posts).toHaveLength(0);
    await u.click(screen.getByRole("button", { name: "발송 처리" }));
    await u.click(within(await screen.findByRole("alertdialog", { name: "발송 처리할까요?" })).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(posts).toEqual([[`/api/admin/shop/orders/${NO}/shipment`, { from: "preparing", carrier: "zz", tracking_no: "1234-5678-9012" }]]));
    expect(await screen.findByRole("button", { name: "배송 완료로" })).toBeInTheDocument();
  });

  it("P3F_18_배송중이면_지금_송장을_채워_두고_송장_고치기와_배송_완료로", async () => {
    const now = { carrier: "hanjin", carrier_name: "한진택배", tracking_no: "999", tracking_url: null, shipped_at: "2026-12-13T11:00:00+09:00" };
    const { posts } = renderOrder([order({ status: "in_transit", shipments: [now] })], { answers: [json(422, { status: 422, errors: { tracking_no: "영문·숫자·- 만 64자까지 쓸 수 있습니다" } })] });
    const u = userEvent.setup();
    const carrier = await screen.findByRole("combobox", { name: "택배사" });
    expect(carrier).toHaveValue("hanjin");
    const tracking = screen.getByRole("textbox", { name: "송장번호" });
    expect(tracking).toHaveValue("999");
    await u.clear(tracking);
    await u.type(tracking, "12 34");
    await u.click(screen.getByRole("button", { name: "송장 고치기" }));
    await waitFor(() => expect(tracking).toHaveAccessibleDescription("영문·숫자·- 만 64자까지 쓸 수 있습니다"));
    // 송장 고치기는 상태를 옮기지 않아 묻지 않는다
    expect(screen.queryByRole("alertdialog")).toBeNull();
    expect(posts).toEqual([[`/api/admin/shop/orders/${NO}/shipment`, { from: "in_transit", carrier: "hanjin", tracking_no: "12 34" }]]);
    await u.click(screen.getByRole("button", { name: "배송 완료로" }));
    await u.click(within(await screen.findByRole("alertdialog", { name: "배송 완료로 바꿀까요?" })).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(posts.at(-1)).toEqual([`/api/admin/shop/orders/${NO}/transition`, { from: "in_transit", to: "delivered" }]));
  });

  it("P3F_18_cms_면_단추와_칸이_없다", async () => {
    for (const status of ["paid", "preparing", "in_transit"]) {
      renderOrder([order({ status })], { type: "cms" });
      await screen.findByText(NO);
      await settle();
      expect(shown(), status).toEqual([]);
      expect(screen.queryByRole("combobox", { name: "택배사" }), status).toBeNull();
      document.body.replaceChildren();
      vi.unstubAllGlobals();
    }
  });

  it("P3F_18_order_update_가_없으면_단추가_없다", async () => {
    renderOrder([order()], { can: { "order.view": true } });
    await screen.findByText(NO);
    await settle();
    expect(shown()).toEqual([]);
  });

  it("409_뒤에는_문구를_보이고_다시_읽어_단추가_바뀐다", async () => {
    const { gets } = renderOrder([order(), order({ status: "preparing" })], { answers: [json(409, { status: 409, detail: CHANGED })] });
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "배송 준비로" }));
    await u.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(gets()).toBe(2));
    await waitFor(() => expect(shown()).toEqual(["발송 처리"]));
    expect(screen.getByRole("alert")).toHaveTextContent(CHANGED);
  });

  it("없는_주문은_찾을_수_없음", async () => {
    renderOrder([json(404, { status: 404, detail: "찾을 수 없습니다" })]);
    expect(await screen.findByText("주문을 찾을 수 없습니다")).toBeInTheDocument();
  });
});

const RID = "7d0c0000-0000-4000-8000-00000000000a";
const REFUNDER = { ...ALL, "order.refund": true, "order.cancel": true };
const DAY = 86_400_000;
const iso = (ms: number) => new Date(ms).toISOString();
/** A-505 환불 행(AdminRefundView). */
const refundRow = (over: Record<string, unknown> = {}) => ({
  id: RID, kind: "partial", status: "requested", done_via: null, requester: "customer", amount: 15000, reason: "깨져서 왔어요", reject_reason: null,
  created_at: "2026-12-13T11:00:00+09:00", done_at: null, items: [{ product_name: "시험 상품", option_label: "빨강 / S", quantity: 1, amount: 15000 }],
  attempt: 1, pg_code: null, sent_at: null, recheck_until: null, retry_after: null, ...over,
});
const sentRow = (sentAgo: number, over: Record<string, unknown> = {}) =>
  refundRow({ status: "sent", sent_at: iso(Date.now() - sentAgo), recheck_until: iso(Date.now() - sentAgo + 14 * DAY), retry_after: iso(Date.now() - sentAgo + 3_600_000), ...over });
const ROW_BUTTONS = ["실행", "다시 확인", "거부", "결제사에서 확인함", "직접 돌려줌"];
const DIRECT = "PG 밖에서 직접 송금한 것을 확인했습니다";
const refundTable = () => screen.findByRole("table", { name: "환불" });
const rowOf = async (index = 0) => within(await refundTable()).getAllByRole("row")[index + 1];
const rowButtons = (row: HTMLElement) => ROW_BUTTONS.filter((name) => within(row).queryByRole("button", { name }));
const REAUTH = () => json(403, { type: "urn:ondolithj:problem:reauth-required", status: 403, detail: "비밀번호를 다시 확인하세요" });

describe("취소·환불 구역(A-505·A-507 — 3-G 6절)", () => {
  it("품목_표에_환불_n_남은_m_과_재고_안내_한_줄", async () => {
    renderOrder([order({ status: "delivered", items: [{ id: ITEM, product_name: "시험 상품", option_label: "빨강 / S", unit_price: 15000, quantity: 3, line_amount: 45000, discount_amount: 0, settled_quantity: 1 }] })]);
    const items = await screen.findByRole("list", { name: "상품" });
    expect(within(items).getByRole("listitem")).toHaveTextContent("환불 1 · 남은 2");
    expect(screen.getAllByText("환불된 수량의 재고는 자동으로 돌아가지 않습니다 — 주문이 취소되면 전부 돌아갑니다")).toHaveLength(1);
  });

  it("환불_행_표와_상태별_단추", async () => {
    const second = sentRow(DAY, { id: "r2", requester: "admin", attempt: 2, pg_code: "NOT_CANCELABLE_PAYMENT", kind: "partial", amount: 7000, items: [] });
    renderOrder([order({ status: "delivered", refunds: [
      refundRow({ requester: "customer" }),
      second,
      refundRow({ id: "r3", status: "done", done_via: "lookup", done_at: "2026-12-14T10:00:00+09:00" }),
      refundRow({ id: "r4", status: "rejected", reject_reason: "사용 흔적" }),
    ] })], { can: REFUNDER });
    const table = await refundTable();
    expect(within(table).getAllByRole("columnheader").map((h) => h.textContent)).toEqual([
      "종류", "상태", "닫힌 길", "금액", "품목", "요청자", "사유", "시도", "결제사 코드", "다시 확인 기한", "새 키 가능 시각", "동작",
    ]);
    const cells = (row: HTMLElement) => within(row).getAllByRole("cell").slice(0, 11).map((c) => c.textContent);
    expect(cells(await rowOf(0))).toEqual(["부분 환불", "접수", "", "15,000원", "시험 상품 빨강 / S × 1개 = 15,000원", "손님", "깨져서 왔어요", "1", "", "", ""]);
    const sent = cells(await rowOf(1));
    expect(sent.slice(0, 9)).toEqual(["부분 환불", "처리 중", "", "7,000원", "", "관리자", "깨져서 왔어요", "2", "NOT_CANCELABLE_PAYMENT"]);
    expect(sent.slice(9)).toEqual([new Date(String(second.recheck_until)).toLocaleString(), new Date(String(second.retry_after)).toLocaleString()]);
    expect(cells(await rowOf(2)).slice(1, 3)).toEqual(["환불 완료", "lookup"]);
    expect(cells(await rowOf(3))[6]).toBe("깨져서 왔어요 · 거부: 사용 흔적");
    expect(rowButtons(await rowOf(0))).toEqual(["실행", "거부", "결제사에서 확인함"]);
    expect(rowButtons(await rowOf(1))).toEqual(["다시 확인", "결제사에서 확인함"]);
    expect(rowButtons(await rowOf(2))).toEqual([]);
    expect(rowButtons(await rowOf(3))).toEqual([]);
    // 살아 있는 카드 주문에는 직접 돌려줌이 없다(PG-31 ⓑ)
    expect(screen.queryByRole("checkbox", { name: DIRECT })).toBeNull();
    expect(screen.getByText(/새 키 가능 시각: 결제사가 명시 거절한 건만/)).toBeInTheDocument();
    document.body.replaceChildren();
    vi.unstubAllGlobals();

    // 취소된 주문: 거부가 없고, 직접 돌려줌은 requested·14일 지난 sent 에만(확인란을 골라야 단추)
    renderOrder([order({ status: "cancelled", refunds: [
      refundRow({ kind: "cancel" }),
      sentRow(15 * DAY, { id: "r2" }),
      sentRow(13 * DAY, { id: "r3" }),
    ] })], { can: REFUNDER });
    const u = userEvent.setup();
    const [requested, old, fresh] = [await rowOf(0), await rowOf(1), await rowOf(2)];
    expect(rowButtons(requested)).toEqual(["실행", "결제사에서 확인함"]);
    expect(rowButtons(old)).toEqual(["다시 확인", "결제사에서 확인함"]);
    expect(rowButtons(fresh)).toEqual(["다시 확인", "결제사에서 확인함"]);
    expect(within(fresh).queryByRole("checkbox", { name: DIRECT })).toBeNull();
    await u.click(within(requested).getByRole("checkbox", { name: DIRECT }));
    expect(rowButtons(requested)).toEqual(["실행", "결제사에서 확인함", "직접 돌려줌"]);
    await u.click(within(old).getByRole("checkbox", { name: DIRECT }));
    expect(rowButtons(old)).toEqual(["다시 확인", "결제사에서 확인함", "직접 돌려줌"]);
  });

  it("result_열하나는_각자_문구", async () => {
    const ok = (result: string, over: Record<string, unknown> = {}) => json(200, { refund_id: RID, status: "sent", result, pg_code: null, done_via: null, ...over });
    const problem = (status: number, detail: string) => json(status, { status, detail });
    const cases: [string, "실행" | "다시 확인", Response, "notice" | "alert", string][] = [
      ["done", "실행", ok("done", { status: "done", done_via: "pg" }), "notice", "환불했습니다"],
      ["sent", "실행", ok("sent", { pg_code: "timeout" }), "notice", "결제사 응답을 받지 못했습니다 — 잠시 뒤 「다시 확인」을 누르세요"],
      ["declined", "실행", ok("declined", { pg_code: "NOT_CANCELABLE_PAYMENT" }), "notice", "결제사가 거절했습니다(NOT_CANCELABLE_PAYMENT) — 1시간 뒤 「다시 확인」에서 새로 보낼 수 있습니다"],
      ["requeued", "다시 확인", ok("requeued", { status: "requested", pg_code: "NOT_APPLIED" }), "notice", "결제사에 적용되지 않았음을 확인했습니다 — 「실행」으로 다시 보내세요"],
      ["mismatch", "실행", ok("mismatch", { status: "requested" }), "notice", "결제사 취소 금액이 기록과 다릅니다 — 상점관리자에서 확인한 뒤 「결제사에서 확인함」으로 닫으세요"],
      ["virtual_account", "실행", ok("virtual_account", { status: "requested" }), "notice", "가상계좌 결제는 상점관리자에서 환불한 뒤 다시 실행하세요"],
      ["lookup_failed", "다시 확인", ok("lookup_failed"), "notice", "결제사 조회에 실패했습니다 — 잠시 뒤 다시 시도하세요"],
      // 실행·다시 확인은 커밋한 것이 없을 때 상태 코드다(해석 4) — 서버 detail 이 같은 글자다
      ["busy", "실행", problem(409, "다른 환불을 보내고 있습니다"), "alert", "다른 환불을 보내고 있습니다"],
      ["changed", "다시 확인", problem(409, "환불 상태가 이미 바뀌었습니다. 새로 고친 뒤 다시 확인하세요"), "alert", "환불 상태가 이미 바뀌었습니다. 새로 고친 뒤 다시 확인하세요"],
      ["disabled", "실행", problem(503, "결제 설정을 확인하세요"), "alert", "결제 설정을 확인하세요"],
      ["record_failed", "다시 확인", problem(500, "결제사 결과를 기록하지 못했습니다 — 「다시 확인」을 누르세요"), "alert", "결제사 결과를 기록하지 못했습니다 — 「다시 확인」을 누르세요"],
    ];
    expect(new Set(cases.map((c) => c[0])).size).toBe(11);
    for (const [result, button, answer, where, text] of cases) {
      const row = button === "실행" ? refundRow() : sentRow(DAY);
      const { posts, gets } = renderOrder([order({ status: "delivered", refunds: [row] })], { can: REFUNDER, answers: [answer] });
      const u = userEvent.setup();
      await u.click(within(await rowOf(0)).getByRole("button", { name: button }));
      if (button === "실행") await u.click(within(await screen.findByRole("alertdialog", { name: "환불을 실행할까요?" })).getByRole("button", { name: "확인" }));
      await waitFor(() => expect(posts, result).toHaveLength(1));
      expect(posts[0][0]).toBe(`/api/admin/shop/orders/${NO}/refunds/${RID}/${button === "실행" ? "execute" : "recheck"}`);
      if (where === "notice") await waitFor(() => expect(screen.getByTestId("notice"), result).toHaveTextContent(new RegExp(`^${text.replace(/[()]/g, "\\$&")}$`)));
      else expect(await screen.findByRole("alert"), result).toHaveTextContent(text);
      // 응답마다 다시 읽는다 — 500(기록 실패)도 이미 커밋된 상태다
      await waitFor(() => expect(gets(), result).toBe(2));
      document.body.replaceChildren();
      vi.unstubAllGlobals();
    }
  });

  it("입구_둘은_몸의_result_를_접수_문구_뒤에_싣는다", async () => {
    const { posts } = renderOrder([order({ status: "paid" })], { can: REFUNDER, answers: [json(200, { order_status: "cancelled", refund: { id: RID, status: "requested", amount: 33000 }, result: "disabled" })] });
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "전체 취소" }));
    const dialog = await screen.findByRole("alertdialog", { name: "주문 전체를 취소할까요?" });
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(posts).toHaveLength(1));
    expect(posts[0][0]).toBe(`/api/admin/shop/orders/${NO}/cancel`);
    expect(Object.keys(posts[0][1] as object)).toEqual(["request_key"]);
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent(/^주문을 취소했습니다 — 결제 설정을 확인하세요$/));
    document.body.replaceChildren();
    vi.unstubAllGlobals();

    const accepted = renderOrder([order({ status: "delivered" })], { can: REFUNDER, answers: [json(201, { refund_id: RID, amount: 15000, status: "requested", result: "busy" })] });
    await u.click(await screen.findByRole("button", { name: "환불 접수" }));
    const form = screen.getByRole("form", { name: "환불 접수" });
    await u.type(within(form).getByRole("spinbutton", { name: "시험 상품 빨강 / S (남은 2개)" }), "1");
    // 환불 접수는 묻는다(FR-725, 6-A). 취소면 요청 0
    await u.click(within(form).getByRole("button", { name: "접수" }));
    await u.click(within(await screen.findByRole("alertdialog", { name: "환불을 접수할까요?" })).getByRole("button", { name: "취소" }));
    expect(accepted.posts).toHaveLength(0);
    await u.click(within(form).getByRole("button", { name: "접수" }));
    await u.click(within(await screen.findByRole("alertdialog", { name: "환불을 접수할까요?" })).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(accepted.posts).toHaveLength(1));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent(/^환불을 접수했습니다 — 다른 환불을 보내고 있습니다$/));
  });

  it("환불_접수는_남은_수량까지만_0개_품목은_싣지_않고_다시_보내면_같은_키_닫고_열면_새_키", async () => {
    const uuid = vi.spyOn(crypto, "randomUUID");
    const items = [
      { id: ITEM, product_name: "머그", option_label: "", unit_price: 1000, quantity: 3, line_amount: 3000, discount_amount: 0, settled_quantity: 1 },
      { id: "i2", product_name: "컵", option_label: "", unit_price: 1000, quantity: 1, line_amount: 1000, discount_amount: 0, settled_quantity: 1 },
      { id: "i3", product_name: "접시", option_label: "", unit_price: 1000, quantity: 2, line_amount: 2000, discount_amount: 0, settled_quantity: 0 },
    ];
    const { posts } = renderOrder([order({ status: "in_transit", items })], { can: REFUNDER, answers: [json(422, { status: 422, errors: { items: "남은 수량을 넘습니다" } })] });
    const u = userEvent.setup();
    // 접수는 묻는다(FR-725, 6-A)
    const accept = async () => {
      await u.click(within(form).getByRole("button", { name: "접수" }));
      await u.click(within(await screen.findByRole("alertdialog", { name: "환불을 접수할까요?" })).getByRole("button", { name: "확인" }));
    };
    const before = uuid.mock.calls.length;
    await u.click(await screen.findByRole("button", { name: "환불 접수" }));
    let form = screen.getByRole("form", { name: "환불 접수" });
    expect(within(form).queryByRole("spinbutton", { name: /컵/ })).toBeNull();
    expect(form).toHaveTextContent("컵 — 남은 수량이 없습니다");
    const mug = within(form).getByRole("spinbutton", { name: "머그 (남은 2개)" });
    await u.clear(mug);
    await u.type(mug, "7");
    expect(mug).toHaveValue(2);
    await u.type(within(form).getByRole("textbox", { name: "사유(선택)" }), "파손");
    await accept();
    await waitFor(() => expect(within(form).getByRole("group", { name: "환불할 수량" })).toHaveAccessibleDescription("남은 수량을 넘습니다"));
    // 422 면 대화가 닫히고 초점은 오류 칸
    expect(screen.queryByRole("alertdialog")).toBeNull();
    await waitFor(() => expect(within(form).getByRole("group", { name: "환불할 수량" })).toHaveFocus());
    await accept();
    await waitFor(() => expect(posts).toHaveLength(2));
    const [first, second] = posts.map((p) => p[1] as { request_key: string });
    expect(posts[0][0]).toBe(`/api/admin/shop/orders/${NO}/refunds`);
    expect(first).toEqual({ request_key: first.request_key, items: [{ order_item_id: ITEM, quantity: 2 }], reason: "파손" });
    expect(second.request_key).toBe(first.request_key);
    expect(uuid.mock.calls.length - before).toBe(1);
    await u.click(within(form).getByRole("button", { name: "닫기" }));
    await u.click(screen.getByRole("button", { name: "환불 접수" }));
    form = screen.getByRole("form", { name: "환불 접수" });
    await u.type(within(form).getByRole("spinbutton", { name: "접시 (남은 2개)" }), "1");
    await accept();
    await waitFor(() => expect(posts).toHaveLength(3));
    expect((posts[2][1] as { request_key: string }).request_key).not.toBe(first.request_key);
    expect(uuid.mock.calls.length - before).toBe(2);
  });

  it("단추는_권한_PG_14_와_type_shop_일_때만", async () => {
    const ENTRY = ["전체 취소", "환불 접수"];
    const entries = () => ENTRY.filter((name) => screen.queryByRole("button", { name }));
    const cases: [string, Record<string, boolean>, string, string[], string[]][] = [
      // [사이트 유형, 권한, 주문 상태, 입구 단추, 첫 환불 행 단추]
      ["shop", REFUNDER, "paid", ["전체 취소", "환불 접수"], ["실행", "거부", "결제사에서 확인함"]],
      ["shop", REFUNDER, "delivered", ["환불 접수"], ["실행", "거부", "결제사에서 확인함"]],
      ["cms", REFUNDER, "paid", [], []],
      ["cms", REFUNDER, "delivered", [], []],
      // order.refund 만: 배송 전·취소 주문은 취소 경로라 아무것도 없다(PG-14), 배송 뒤는 접수·행 동작
      ["shop", { ...ALL, "order.refund": true }, "paid", [], []],
      ["shop", { ...ALL, "order.refund": true }, "cancelled", [], []],
      ["shop", { ...ALL, "order.refund": true }, "delivered", ["환불 접수"], ["실행", "거부", "결제사에서 확인함"]],
      // order.cancel 만: 전체 취소만
      ["shop", { ...ALL, "order.cancel": true }, "preparing", ["전체 취소"], []],
      ["shop", { ...ALL, "order.cancel": true }, "delivered", [], []],
      ["shop", ALL, "paid", [], []],
    ];
    for (const [type, can, status, entry, row] of cases) {
      const label = `${type} ${Object.keys(can).join(",")} ${status}`;
      renderOrder([order({ status, refunds: [refundRow()] })], { can, type });
      await refundTable();
      await settle();
      expect(entries(), label).toEqual(entry);
      expect(rowButtons(await rowOf(0)), label).toEqual(row);
      document.body.replaceChildren();
      vi.unstubAllGlobals();
    }
  });

  it("재인증_403_이면_비밀번호_대화", async () => {
    const { posts } = renderOrder([order({ status: "delivered", refunds: [sentRow(DAY)] })], { can: REFUNDER, answers: [REAUTH(), new Response(null, { status: 204 }), json(200, { refund_id: RID, status: "done", result: "done", pg_code: null, done_via: "lookup" })] });
    const u = userEvent.setup();
    await u.click(within(await rowOf(0)).getByRole("button", { name: "다시 확인" }));
    const dialog = await screen.findByRole("alertdialog");
    const password = within(dialog).getByLabelText("관리자 비밀번호 재확인");
    await u.type(password, "reauth-pass-fake-3g");
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(posts.map((p) => p[0])).toEqual([
      `/api/admin/shop/orders/${NO}/refunds/${RID}/recheck`, "/api/admin/reauth", `/api/admin/shop/orders/${NO}/refunds/${RID}/recheck`,
    ]));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("환불했습니다"));
  });

  it("거부·결제사에서_확인함·직접_돌려줌은_사유를_싣고_422_는_사유_칸_옆", async () => {
    const { posts } = renderOrder([order({ status: "cancelled", refunds: [refundRow({ kind: "cancel" })] })], {
      can: REFUNDER,
      answers: [json(422, { status: 422, errors: { reason: "사유를 1~500자로 적어 주세요" } }), json(200, { refund_id: RID, status: "done", result: "done", pg_code: null, done_via: "direct" })],
    });
    const u = userEvent.setup();
    const row = await rowOf(0);
    await u.click(within(row).getByRole("checkbox", { name: DIRECT }));
    // 사유 칸이 있는 동작은 묻지 않고 보낸다(UserDetailPage 「부여」 꼴) — 422 가 사유 칸 옆에 보이게. 직접 돌려줌은 확인란이 묻는 몫이다
    await u.click(within(row).getByRole("button", { name: "직접 돌려줌" }));
    const reason = within(row).getByRole("textbox", { name: "사유" });
    await waitFor(() => expect(reason).toHaveAccessibleDescription("사유를 1~500자로 적어 주세요"));
    expect(screen.queryByRole("alertdialog")).toBeNull();
    expect(within(row).getByRole("button", { name: "직접 돌려줌" })).toHaveAccessibleDescription("사유를 1~500자로 적어 주세요");
    await u.type(reason, "계좌 이체로 돌려줌");
    await u.click(within(row).getByRole("button", { name: "직접 돌려줌" }));
    await waitFor(() => expect(posts).toHaveLength(2));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("환불했습니다"));
    expect(posts[0]).toEqual([`/api/admin/shop/orders/${NO}/refunds/${RID}/resolve`, { reason: "", direct: true }]);
    expect(posts[1]).toEqual([`/api/admin/shop/orders/${NO}/refunds/${RID}/resolve`, { reason: "계좌 이체로 돌려줌", direct: true }]);
    document.body.replaceChildren();
    vi.unstubAllGlobals();

    const live = renderOrder([order({ status: "delivered", refunds: [refundRow()] })], { can: REFUNDER });
    const r = await rowOf(0);
    await u.type(within(r).getByRole("textbox", { name: "사유" }), "사용 흔적");
    // 환불 거부는 묻는다(FR-725, 6-A — 3-G R-T7-4 를 뒤집음)
    await u.click(within(r).getByRole("button", { name: "거부" }));
    await u.click(within(await screen.findByRole("alertdialog", { name: "환불을 거부할까요?" })).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(live.posts).toHaveLength(1));
    await u.click(within(r).getByRole("button", { name: "결제사에서 확인함" }));
    await waitFor(() => expect(live.posts).toEqual([
      [`/api/admin/shop/orders/${NO}/refunds/${RID}/reject`, { reason: "사용 흔적" }],
      [`/api/admin/shop/orders/${NO}/refunds/${RID}/resolve`, { reason: "사용 흔적", direct: false }],
    ]));
  });

  it("배송_전_남은_품목이_없으면_전체_취소_안내", async () => {
    const NOTE = "남은 품목 없음 — 전체 취소로 배송비를 돌려주고 닫으세요";
    const all = [{ id: ITEM, product_name: "시험 상품", option_label: "", unit_price: 15000, quantity: 2, line_amount: 30000, discount_amount: 0, settled_quantity: 2 }];
    for (const [status, items, shown] of [["paid", all, true], ["preparing", all, true], ["delivered", all, false], ["paid", undefined, false]] as const) {
      renderOrder([order({ status, ...(items ? { items } : {}) })], { can: REFUNDER });
      await screen.findByText(NO);
      expect(!!screen.queryByText(NOTE), `${status} ${!!items}`).toBe(shown);
      document.body.replaceChildren();
      vi.unstubAllGlobals();
    }
  });

  it("환불_409_뒤에는_문구를_보이고_다시_읽어_단추가_바뀐다", async () => {
    const CHANGED_REFUND = "환불 상태가 이미 바뀌었습니다. 새로 고친 뒤 다시 확인하세요";
    const { gets } = renderOrder([order({ status: "delivered", refunds: [refundRow()] }), order({ status: "delivered", refunds: [sentRow(0)] })], { can: REFUNDER, answers: [json(409, { status: 409, detail: CHANGED_REFUND })] });
    const u = userEvent.setup();
    await u.click(within(await rowOf(0)).getByRole("button", { name: "실행" }));
    await u.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(gets()).toBe(2));
    await waitFor(async () => expect(rowButtons(await rowOf(0))).toEqual(["다시 확인", "결제사에서 확인함"]));
    expect(screen.getByRole("alert")).toHaveTextContent(CHANGED_REFUND);
    document.body.replaceChildren();
    vi.unstubAllGlobals();

    // 손님이 먼저 취소한 주문의 전체 취소 — 단추가 사라져도 문구가 남는다
    const again = renderOrder([order({ status: "paid" }), order({ status: "cancelled" })], { can: REFUNDER, answers: [json(409, { status: 409, detail: "이미 취소된 주문입니다" })] });
    await u.click(await screen.findByRole("button", { name: "전체 취소" }));
    await u.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(again.gets()).toBe(2));
    await waitFor(() => expect(screen.queryByRole("button", { name: "전체 취소" })).toBeNull());
    expect(screen.getByRole("alert")).toHaveTextContent("이미 취소된 주문입니다");
  });
});

const TID = "5e700000-0000-4000-8000-00000000000b";
const RETURNER = { ...ALL, "order.return": true, "order.refund": true };
const FEE = { policy: "deduct", amount: 3000 };
const FEE_OVER = "반품 배송비가 환불 금액 이상입니다 — 귀책과 반품 배송비 정책을 확인하세요";
/** A-505 반품 행(ReturnView). */
const returnRow = (over: Record<string, unknown> = {}) => ({
  id: TID, status: "requested", reason: "사이즈가 안 맞아요", reject_reason: null, fault: null, fee_policy: null, fee_amount: null, refund_amount: null, refund_id: null,
  created_at: "2026-12-13T12:00:00+09:00", items: [{ product_name: "시험 상품", option_label: "빨강 / S", quantity: 1 }], ...over,
});
const returnRows = async () => {
  const list = await screen.findByRole("list", { name: "반품 건" });
  return within(list).getAllByRole("listitem").filter((li) => li.parentElement === list);
};
const RETURN_CONTROLS = () => [
  ...["수거 확인", "거부", "환불 확정"].filter((name) => screen.queryByRole("button", { name })),
  ...(screen.queryByRole("combobox", { name: "귀책" }) ? ["귀책"] : []),
];

describe("반품 구역(A-505 — 3-H1 5절)", () => {
  it("행은_상태_품목_사유_귀책_배송비_스냅샷과_collected_의_환불_예정액", async () => {
    renderOrder([order({
      status: "return_collected",
      return_fee: FEE,
      returns: [
        returnRow({ id: "t1", status: "collected", fault: "buyer", fee_policy: "deduct", fee_amount: 3000, refund_amount: 3667 }),
        returnRow({ id: "t2", status: "settled", fault: "buyer", fee_policy: "separate", fee_amount: 3000, refund_id: RID }),
        returnRow({ id: "t3", status: "rejected", fault: null, reject_reason: "<i>사용 흔적</i>", reason: "<b>단순 변심</b>" }),
        // 판매자 귀책도 방식은 옮겨 적힌다 — 금액이 0 이라 「없음」
        returnRow({ id: "t4", status: "settled", fault: "seller", fee_policy: "deduct", fee_amount: 0, refund_id: RID }),
      ],
    })], { can: RETURNER });
    const rows = await returnRows();
    expect(rows.map((r) => r.firstElementChild?.textContent?.split(" · ")[0])).toEqual(["수거 확인", "환불로 넘김", "거부", "환불로 넘김"]);
    expect(rows[0]).toHaveTextContent("시험 상품 빨강 / S × 1개");
    expect(rows[0]).toHaveTextContent("사유: 사이즈가 안 맞아요");
    expect(rows[0]).toHaveTextContent("귀책: 구매자 · 반품 배송비 3,000원(환불에서 뺌)");
    expect(rows[0]).toHaveTextContent("환불 예정 3,667원");
    expect(rows[1]).toHaveTextContent("귀책: 구매자 · 반품 배송비 3,000원(따로 받음)");
    expect(rows[3]).toHaveTextContent("귀책: 판매자 · 반품 배송비 없음");
    for (const i of [1, 2, 3]) expect(rows[i], String(i)).not.toHaveTextContent("환불 예정");
    expect(rows[2]).not.toHaveTextContent("귀책");
    expect(rows[2]).toHaveTextContent("사유: <b>단순 변심</b>");
    expect(rows[2]).toHaveTextContent("거부 사유: <i>사용 흔적</i>");
    expect(document.querySelector("section b, section i")).toBeNull();
  });

  it("수거_확인은_귀책을_고른_뒤_확인_대화가_귀책과_배송비를_보이고_본문은_fault", async () => {
    const cases: [Record<string, unknown>, string, string][] = [
      [FEE, "buyer", "귀책: 구매자 — 반품 배송비 3,000원을 환불에서 뺍니다"],
      [{ policy: "separate", amount: 3000 }, "buyer", "귀책: 구매자 — 반품 배송비 3,000원은 따로 받습니다"],
      [FEE, "seller", "귀책: 판매자 — 반품 배송비 없음"],
      [{ policy: "deduct", amount: 0 }, "buyer", "귀책: 구매자 — 반품 배송비 없음"],
    ];
    const u = userEvent.setup();
    for (const [fee, fault, text] of cases) {
      const { posts, gets } = renderOrder([order({ status: "return_requested", return_fee: fee, returns: [returnRow()] })], {
        can: RETURNER, answers: [json(200, { return_id: TID, status: "collected", fee_policy: fee.policy, fee_amount: 0 })],
      });
      const [row] = await returnRows();
      // 귀책을 고르기 전에는 보낼 단추가 없다 — 서버 errors.fault 가 화면에서 생기지 않는다
      expect(within(row).queryByRole("button", { name: "수거 확인" })).toBeNull();
      await u.selectOptions(within(row).getByRole("combobox", { name: "귀책" }), fault);
      await u.click(within(row).getByRole("button", { name: "수거 확인" }));
      const dialog = await screen.findByRole("alertdialog", { name: "수거를 확인할까요?" });
      expect(dialog, text).toHaveTextContent(text);
      expect(posts).toHaveLength(0);
      await u.click(within(dialog).getByRole("button", { name: "확인" }));
      await waitFor(() => expect(posts).toEqual([[`/api/admin/shop/orders/${NO}/returns/${TID}/collect`, { fault }]]));
      await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("수거를 확인했습니다"));
      await waitFor(() => expect(gets()).toBe(2));
      document.body.replaceChildren();
      vi.unstubAllGlobals();
    }
    // 배송비 ≥ 몫이면 서버 detail 이 그대로 보인다
    renderOrder([order({ status: "return_requested", return_fee: FEE, returns: [returnRow()] })], { can: RETURNER, answers: [json(422, { status: 422, detail: FEE_OVER })] });
    const [row] = await returnRows();
    await u.selectOptions(within(row).getByRole("combobox", { name: "귀책" }), "buyer");
    await u.click(within(row).getByRole("button", { name: "수거 확인" }));
    await u.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "확인" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(FEE_OVER);
  });

  it("거부는_묻고_취소면_요청_0_확인하면_사유를_싣고_422_면_대화가_닫히고_사유_칸_옆(FR-725)", async () => {
    const { posts } = renderOrder([order({ status: "return_requested", return_fee: FEE, returns: [returnRow()] })], {
      can: RETURNER, answers: [json(422, { status: 422, errors: { reason: "사유를 1~500자로 적어 주세요" } }), new Response(null, { status: 204 })],
    });
    const u = userEvent.setup();
    const [row] = await returnRows();
    const ask = async (answer: "확인" | "취소") => {
      await u.click(within(row).getByRole("button", { name: "거부" }));
      await u.click(within(await screen.findByRole("alertdialog", { name: "반품을 거부할까요?" })).getByRole("button", { name: answer }));
    };
    await ask("취소");
    expect(posts).toHaveLength(0);
    await ask("확인");
    const reason = within(row).getByRole("textbox", { name: "거부 사유" });
    await waitFor(() => expect(reason).toHaveAccessibleDescription("사유를 1~500자로 적어 주세요"));
    expect(screen.queryByRole("alertdialog")).toBeNull();
    await waitFor(() => expect(reason).toHaveFocus());
    await u.type(reason, "사용 흔적이 있습니다");
    await ask("확인");
    await waitFor(() => expect(posts).toHaveLength(2));
    expect(posts).toEqual([
      [`/api/admin/shop/orders/${NO}/returns/${TID}/reject`, { reason: "" }],
      [`/api/admin/shop/orders/${NO}/returns/${TID}/reject`, { reason: "사용 흔적이 있습니다" }],
    ]);
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("반품을 거부했습니다"));
  });

  it("환불_확정은_대화에_환불_예정액_재인증이면_같은_대화에_비밀번호_칸과_설명이_남고_result_문구", async () => {
    const { posts } = renderOrder([order({ status: "return_collected", return_fee: FEE, returns: [returnRow({ status: "collected", fault: "buyer", fee_policy: "deduct", fee_amount: 3000, refund_amount: 3667 })] })], {
      can: RETURNER,
      answers: [REAUTH(), new Response(null, { status: 204 }), json(200, { return_id: TID, status: "settled", refund: { id: RID, status: "requested", amount: 3667, result: "disabled" } })],
    });
    const u = userEvent.setup();
    const [row] = await returnRows();
    await u.click(within(row).getByRole("button", { name: "환불 확정" }));
    const dialog = await screen.findByRole("alertdialog", { name: "환불을 확정할까요?" });
    expect(dialog).toHaveTextContent("환불 예정 3,667원");
    expect(posts).toHaveLength(0);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    const password = await within(dialog).findByLabelText("관리자 비밀번호 재확인");
    expect(dialog).toHaveTextContent("환불 예정 3,667원");
    await u.type(password, "reauth-pass-fake-3h");
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(posts.map((p) => p[0])).toEqual([
      `/api/admin/shop/orders/${NO}/returns/${TID}/settle`, "/api/admin/reauth", `/api/admin/shop/orders/${NO}/returns/${TID}/settle`,
    ]));
    expect(posts[2][1]).toBeNull();
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent(/^환불을 확정했습니다 — 결제 설정을 확인하세요$/));
  });

  it("단추는_order_return_과_type_shop_일_때만_환불_확정은_order_refund_도", async () => {
    const cases: [string, Record<string, boolean>, string, string[]][] = [
      // [사이트 유형, 권한, 반품 상태, 보이는 단추·칸]
      ["shop", RETURNER, "requested", ["거부", "귀책"]],
      ["shop", RETURNER, "collected", ["환불 확정"]],
      ["shop", { ...ALL, "order.return": true }, "requested", ["거부", "귀책"]],
      ["shop", { ...ALL, "order.return": true }, "collected", []],
      ["shop", { ...ALL, "order.refund": true }, "requested", []],
      ["shop", { ...ALL, "order.refund": true }, "collected", []],
      ["cms", RETURNER, "requested", []],
      ["cms", RETURNER, "collected", []],
      ["shop", RETURNER, "settled", []],
      ["shop", RETURNER, "rejected", []],
    ];
    for (const [type, can, status, expected] of cases) {
      const label = `${type} ${Object.keys(can).join(",")} ${status}`;
      renderOrder([order({ status: status === "requested" ? "return_requested" : "return_collected", return_fee: FEE, returns: [returnRow({ status, refund_amount: status === "collected" ? 3667 : null })] })], { can, type });
      await returnRows();
      await settle();
      expect(RETURN_CONTROLS(), label).toEqual(expected);
      document.body.replaceChildren();
      vi.unstubAllGlobals();
    }
  });

  it("I4_반품이_열린_주문은_모든_환불_행에_거부가_없고_반품_환불은_거부_대신_직접_돌려줌", async () => {
    for (const status of ["return_requested", "return_collected"]) {
      renderOrder([order({ status, return_fee: FEE, refunds: [refundRow()] })], { can: REFUNDER });
      expect(rowButtons(await rowOf(0)), status).toEqual(["실행", "결제사에서 확인함"]);
      document.body.replaceChildren();
      vi.unstubAllGlobals();
    }
    // 반품 환불은 배송완료(정산 뒤)에서도 거부가 없다 — 물건을 받았다(PH-11). requested·14일 지난 sent 는 확인란 뒤 직접 돌려줌
    renderOrder([order({ status: "delivered", refunds: [
      refundRow({ kind: "return", requester: "admin", reason: "" }),
      sentRow(15 * DAY, { id: "r2", kind: "return" }),
      sentRow(13 * DAY, { id: "r3", kind: "return" }),
    ] })], { can: REFUNDER });
    const u = userEvent.setup();
    const [requested, old, fresh] = [await rowOf(0), await rowOf(1), await rowOf(2)];
    expect(within(requested).getAllByRole("cell")[0]).toHaveTextContent("반품 환불");
    expect(rowButtons(requested)).toEqual(["실행", "결제사에서 확인함"]);
    expect(rowButtons(old)).toEqual(["다시 확인", "결제사에서 확인함"]);
    expect(within(fresh).queryByRole("checkbox", { name: DIRECT })).toBeNull();
    await u.click(within(requested).getByRole("checkbox", { name: DIRECT }));
    expect(rowButtons(requested)).toEqual(["실행", "결제사에서 확인함", "직접 돌려줌"]);
    await u.click(within(old).getByRole("checkbox", { name: DIRECT }));
    expect(rowButtons(old)).toEqual(["다시 확인", "결제사에서 확인함", "직접 돌려줌"]);
  });

  it("P3H3_반품_구역은_원래_옵션과_교환품_수량을_나눠_보이고_접수된_반품에_대조_안내", async () => {
    const CHECK = "부분 환불은 교환받은 옵션 수량부터 셈합니다. 교환품이 「원래 옵션」으로 적혀 올 수 있으니 그것만으로 거부하지 마세요";
    const swapped = (quantity: number, exchanged: number) => [{ product_name: "시험 상품", option_label: "빨강 / S", quantity, exchanged_quantity: exchanged, exchanged_option_label: "파랑 / S" }];
    // order.return 이 없는 관리자도 본다 — 동작 구역 밖이다(해석 4)
    renderOrder([order({
      status: "return_requested",
      returns: [
        returnRow({ id: "t1", items: swapped(2, 1) }),
        // 원래 옵션만 고른 반품도 교환한 줄이라 안내가 있다
        returnRow({ id: "t2", items: swapped(1, 0) }),
        returnRow({ id: "t3", status: "collected", items: swapped(2, 1) }),
        returnRow({ id: "t4", items: [{ product_name: "컵", option_label: "", quantity: 1, exchanged_quantity: 0, exchanged_option_label: null }] }),
        exchangeRow({ id: "x1", items: swapped(1, 0) }),
      ],
    })]);
    const rows = await returnRows();
    const lines = (row: HTMLElement) => within(row.querySelector("ul") as HTMLElement).getAllByRole("listitem").map((li) => li.textContent);
    expect(lines(rows[0])).toEqual(["시험 상품 빨강 / S × 1개", "시험 상품 파랑 / S (교환품) × 1개"]);
    expect(lines(rows[1])).toEqual(["시험 상품 빨강 / S × 1개"]);
    expect(lines(rows[2])).toEqual(["시험 상품 빨강 / S × 1개", "시험 상품 파랑 / S (교환품) × 1개"]);
    expect(lines(rows[3])).toEqual(["컵 × 1개"]);
    expect(lines(rows[4])).toEqual(["시험 상품 빨강 / S → 파랑 / S × 1개"]);
    expect(rows.map((r) => r.textContent?.includes(CHECK))).toEqual([true, true, false, false, false]);
    expect(RETURN_CONTROLS()).toEqual([]);
  });
});

const XID = "5e700000-0000-4000-8000-00000000000c";
/** A-505 교환 행(ReturnView, kind exchange). */
const exchangeRow = (over: Record<string, unknown> = {}) =>
  returnRow({ id: XID, kind: "exchange", status: "requested", new_option_label: "파랑 / S", price_difference: -2000, ...over });
const INITIAL = { kind: "initial", return_id: null, carrier: "hanjin", carrier_name: "한진택배", tracking_no: "999", tracking_url: null, shipped_at: "2026-12-13T11:00:00+09:00" };
const SWAP = { kind: "exchange", return_id: XID, carrier: "cj", carrier_name: "CJ대한통운", tracking_no: "777", tracking_url: null, shipped_at: "2026-12-16T11:00:00+09:00" };
const EXCHANGE_CONTROLS = () => ["수거 확인", "거부", "교환 완료", "교환 송장 넣기", "송장 고치기", "배송 완료로"].filter((name) => screen.queryByRole("button", { name }));

describe("교환(A-505·A-506·A-510 — 3-H2 스펙 5절)", () => {
  it("구역_이름은_반품·교환_교환_행은_exchangeLabel_옛_새_차액_동작은_ExchangeActions_반품_행은_그대로", async () => {
    renderOrder([order({
      status: "exchange_requested",
      return_fee: FEE,
      returns: [
        exchangeRow(),
        exchangeRow({ id: "x2", status: "rejected", price_difference: 0, reject_reason: "재고 없음" }),
        exchangeRow({ id: "x3", status: "settled", price_difference: -1000 }),
        returnRow({ id: "t4", status: "settled", fault: "buyer", fee_policy: "deduct", fee_amount: 3000, refund_id: RID }),
      ],
    })], { can: RETURNER });
    const rows = await returnRows();
    const section = screen.getByRole("region", { name: "반품·교환" });
    expect(within(section).getByRole("heading")).toHaveTextContent(/^반품·교환$/);
    expect(rows.map((r) => r.firstElementChild?.textContent?.split(" · ")[0])).toEqual(["접수", "거부", "완료", "환불로 넘김"]);
    expect(rows[0]).toHaveTextContent("시험 상품 빨강 / S → 파랑 / S × 1개");
    expect(rows[0]).toHaveTextContent("차액 −2,000원");
    expect(rows[1]).toHaveTextContent("차액 없음");
    expect(rows[1]).toHaveTextContent("거부 사유: 재고 없음");
    expect(rows[2]).toHaveTextContent("차액 −1,000원");
    // 반품 행은 3-H1 그대로 — 화살표·차액이 없다
    expect(rows[3]).toHaveTextContent("시험 상품 빨강 / S × 1개");
    expect(rows[3]).not.toHaveTextContent("→");
    expect(rows[3]).not.toHaveTextContent("차액");
    expect(rows[3]).toHaveTextContent("귀책: 구매자 · 반품 배송비 3,000원(환불에서 뺌)");
    // 교환 행의 동작은 ExchangeActions — 귀책 칸이 없다
    expect(["수거 확인", "거부"].filter((name) => within(rows[0]).queryByRole("button", { name }))).toEqual(["수거 확인", "거부"]);
    expect(within(rows[0]).queryByRole("combobox", { name: "귀책" })).toBeNull();
    document.body.replaceChildren();
    vi.unstubAllGlobals();

    // 수거한 교환은 주문 상태로 더 나눈다(교환발송이면 「발송」)
    renderOrder([order({ status: "exchange_shipped", shipments: [INITIAL], returns: [exchangeRow({ status: "collected" })] })], { can: RETURNER });
    const [shipped] = await returnRows();
    expect(shipped.firstElementChild?.textContent?.split(" · ")[0]).toBe("발송");
  });

  it("교환발송이면_송장_폼이_교환_송장으로_채워지고_없으면_빈_칸에_교환_송장_넣기_from_은_exchange_shipped", async () => {
    const { posts } = renderOrder([order({ status: "exchange_shipped", shipments: [INITIAL], returns: [exchangeRow({ status: "collected" })] })]);
    const u = userEvent.setup();
    const carrier = await screen.findByRole("combobox", { name: "택배사" });
    // 최초 송장 값이 채워지지 않는다
    expect(carrier).toHaveValue("");
    const tracking = screen.getByRole("textbox", { name: "송장번호" });
    expect(tracking).toHaveValue("");
    expect(screen.queryByRole("button", { name: "송장 고치기" })).toBeNull();
    await u.selectOptions(carrier, "epost");
    await u.type(tracking, "555");
    await u.click(screen.getByRole("button", { name: "교환 송장 넣기" }));
    await waitFor(() => expect(posts).toEqual([[`/api/admin/shop/orders/${NO}/shipment`, { from: "exchange_shipped", carrier: "epost", tracking_no: "555" }]]));
    document.body.replaceChildren();
    vi.unstubAllGlobals();

    const again = renderOrder([order({ status: "exchange_shipped", shipments: [INITIAL, SWAP], returns: [exchangeRow({ status: "collected" })] })]);
    expect(await screen.findByRole("combobox", { name: "택배사" })).toHaveValue("cj");
    expect(screen.getByRole("textbox", { name: "송장번호" })).toHaveValue("777");
    expect(screen.queryByRole("button", { name: "교환 송장 넣기" })).toBeNull();
    await u.click(screen.getByRole("button", { name: "송장 고치기" }));
    await waitFor(() => expect(again.posts).toEqual([[`/api/admin/shop/orders/${NO}/shipment`, { from: "exchange_shipped", carrier: "cj", tracking_no: "777" }]]));
  });

  it("교환발송의_송장_폼은_열린_교환의_송장만_채우고_앞서_마친_교환의_송장은_집지_않는다", async () => {
    // 앞 교환은 도착까지 마쳐 송장이 있고, 지금 교환발송인 뒤 교환은 송장이 아직 없다(3-H2a 최종 검토 I-1)
    const DONE = "5e700000-0000-4000-8000-00000000000d";
    renderOrder([order({
      status: "exchange_shipped",
      shipments: [INITIAL, { ...SWAP, return_id: DONE }],
      returns: [exchangeRow({ id: DONE, status: "settled" }), exchangeRow({ status: "collected" })],
    })]);
    expect(await screen.findByRole("combobox", { name: "택배사" })).toHaveValue("");
    expect(screen.getByRole("textbox", { name: "송장번호" })).toHaveValue("");
    expect(screen.getByRole("button", { name: "교환 송장 넣기" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "송장 고치기" })).toBeNull();
  });

  it("교환발송의_배송_완료로는_from_exchange_shipped_이고_409_글자를_보인다", async () => {
    const NO_SHIPMENT = "교환품 송장을 먼저 넣으세요";
    const view = order({ status: "exchange_shipped", shipments: [INITIAL], returns: [exchangeRow({ status: "collected" })] });
    const { posts, gets } = renderOrder([view, view], { answers: [json(409, { status: 409, detail: NO_SHIPMENT })] });
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "배송 완료로" }));
    await u.click(within(await screen.findByRole("alertdialog", { name: "배송 완료로 바꿀까요?" })).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(posts).toEqual([[`/api/admin/shop/orders/${NO}/transition`, { from: "exchange_shipped", to: "delivered" }]]));
    await waitFor(() => expect(gets()).toBe(2));
    expect(await screen.findByRole("alert")).toHaveTextContent(NO_SHIPMENT);
  });

  it("배송중_송장_폼은_교환_송장이_앞에_있어도_교환_송장이_아닌_송장으로_채워진다", async () => {
    renderOrder([order({ status: "in_transit", shipments: [SWAP, INITIAL] })]);
    expect(await screen.findByRole("combobox", { name: "택배사" })).toHaveValue("hanjin");
    expect(screen.getByRole("textbox", { name: "송장번호" })).toHaveValue("999");
    expect(screen.getByRole("button", { name: "송장 고치기" })).toBeInTheDocument();
  });

  it("교환_차액_환불_행은_거부가_없고_확인란_뒤_직접_돌려줌_수량_0_품목_줄은_교환_차액", async () => {
    const zero = [{ product_name: "시험 상품", option_label: "빨강 / S", quantity: 0, amount: 2000 }];
    renderOrder([order({ status: "exchange_shipped", shipments: [INITIAL], refunds: [
      refundRow({ kind: "exchange", requester: "admin", reason: "", amount: 2000, items: zero }),
      sentRow(15 * DAY, { id: "r2", kind: "exchange", amount: 2000, items: zero }),
      // 교환 중에도 다른 환불의 거부는 그대로다(스펙 2.6 — 3-H1 PH-11 을 넓히지 않는다)
      refundRow({ id: "r3" }),
    ] })], { can: REFUNDER });
    const u = userEvent.setup();
    const [requested, old, partial] = [await rowOf(0), await rowOf(1), await rowOf(2)];
    const cells = within(requested).getAllByRole("cell");
    expect(cells[0]).toHaveTextContent(/^교환 차액 환불$/);
    expect(cells[4]).toHaveTextContent(/^시험 상품 빨강 \/ S 교환 차액 = 2,000원$/);
    expect(within(partial).getAllByRole("cell")[4]).toHaveTextContent(/^시험 상품 빨강 \/ S × 1개 = 15,000원$/);
    expect(rowButtons(requested)).toEqual(["실행", "결제사에서 확인함"]);
    expect(rowButtons(old)).toEqual(["다시 확인", "결제사에서 확인함"]);
    expect(rowButtons(partial)).toEqual(["실행", "거부", "결제사에서 확인함"]);
    expect(within(partial).queryByRole("checkbox", { name: DIRECT })).toBeNull();
    await u.click(within(requested).getByRole("checkbox", { name: DIRECT }));
    expect(rowButtons(requested)).toEqual(["실행", "결제사에서 확인함", "직접 돌려줌"]);
    await u.click(within(old).getByRole("checkbox", { name: DIRECT }));
    expect(rowButtons(old)).toEqual(["다시 확인", "결제사에서 확인함", "직접 돌려줌"]);
  });

  it("교환_단추는_order_return_과_type_shop_일_때만_음수_차액_완료는_order_refund_도_송장·도착은_order_update", async () => {
    const RETURN_ONLY = { ...ALL, "order.return": true };
    const cases: [string, Record<string, boolean>, string, string, number, string[]][] = [
      // [사이트 유형, 권한, 주문 상태, 교환 상태, 차액, 보이는 단추]
      ["shop", RETURNER, "exchange_requested", "requested", -2000, ["수거 확인", "거부"]],
      ["shop", RETURNER, "exchange_collected", "collected", -2000, ["교환 완료"]],
      ["shop", RETURN_ONLY, "exchange_collected", "collected", -2000, []],
      ["shop", RETURN_ONLY, "exchange_collected", "collected", 0, ["교환 완료"]],
      ["shop", { ...ALL, "order.refund": true }, "exchange_requested", "requested", -2000, []],
      ["shop", { ...ALL, "order.refund": true }, "exchange_collected", "collected", 0, []],
      ["cms", RETURNER, "exchange_requested", "requested", -2000, []],
      ["cms", RETURNER, "exchange_collected", "collected", 0, []],
      ["shop", RETURNER, "exchange_shipped", "collected", -2000, ["교환 송장 넣기", "배송 완료로"]],
      ["shop", { "order.view": true, "order.return": true, "order.refund": true }, "exchange_shipped", "collected", -2000, []],
      ["cms", RETURNER, "exchange_shipped", "collected", -2000, []],
    ];
    for (const [type, can, status, exchange, diff, expected] of cases) {
      const label = `${type} ${Object.keys(can).join(",")} ${status} ${diff}`;
      renderOrder([order({ status, shipments: [INITIAL], returns: [exchangeRow({ status: exchange, price_difference: diff })] })], { can, type });
      await returnRows();
      await settle();
      expect(EXCHANGE_CONTROLS(), label).toEqual(expected);
      document.body.replaceChildren();
      vi.unstubAllGlobals();
    }
  });

  it("approved_차액_결제가_있으면_반품_행_환불_예정_옆과_부분_환불_폼_위에_I5_글자", async () => {
    const NOTE = "앱이 환불하지 않습니다";
    const done = (status: string) => exchangeRow({ id: "x1", status: "settled", price_difference: 3000, diff_payment: { status, amount: 3000 } });
    const collected = returnRow({ status: "collected", fault: "seller", fee_policy: "deduct", fee_amount: 0, refund_amount: 15000 });
    // 승인된 차액 결제만 센다(RX-2) — 결과를 모르거나 실패한 결제는 돈이 들어오지 않았다
    for (const status of ["approved", "pending", "failed"]) {
      const approved = status === "approved";
      renderOrder([order({ status: "return_collected", returns: [done(status), collected] })], { can: RETURNER });
      const [, ret] = await returnRows();
      expect(ret, status).toHaveTextContent("환불 예정 15,000원");
      if (approved) expect(ret).toHaveTextContent(`환불 예정 15,000원 · 차액 결제 3,000원은 ${NOTE}`);
      else expect(document.body, status).not.toHaveTextContent(NOTE);
      document.body.replaceChildren();
      vi.unstubAllGlobals();

      // 부분 환불(환불 접수) 폼 맨 위 — 반품이 열린 주문은 환불 접수가 없어 배송완료 주문으로 본다
      renderOrder([order({ status: "delivered", returns: [done(status)] })], { can: REFUNDER });
      await userEvent.setup().click(await screen.findByRole("button", { name: "환불 접수" }));
      const form = screen.getByRole("form", { name: "환불 접수" });
      if (approved) expect(form.firstElementChild).toHaveTextContent(/^차액 결제 3,000원은 앱이 환불하지 않습니다$/);
      else expect(document.body, status).not.toHaveTextContent(NOTE);
      document.body.replaceChildren();
      vi.unstubAllGlobals();
    }
  });
});
