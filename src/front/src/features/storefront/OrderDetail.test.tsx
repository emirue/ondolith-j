import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { OrderDetail } from "./OrderDetail";

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

const NO = "20261213-ACDEFGHJK3";
const ITEM = "0b8c3b8e-1111-4c1a-9a7e-000000000001";
const ITEM2 = "0b8c3b8e-1111-4c1a-9a7e-000000000002";
const ITEM3 = "0b8c3b8e-1111-4c1a-9a7e-000000000003";
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const line = (id: string, name: string, quantity: number, settled: number) => ({
  id, product_name: name, option_label: "", unit_price: 1000, quantity, line_amount: 1000 * quantity, discount_amount: 0, settled_quantity: settled,
});
const refund = (over: Record<string, unknown> = {}) => ({
  id: "7d0c0000-0000-4000-8000-000000000001", kind: "partial", status: "requested", done_via: null, requester: "customer", amount: 1000,
  reason: "", reject_reason: null, created_at: "2026-12-13T11:00:00+09:00", done_at: null,
  items: [{ product_name: "시험 상품", option_label: "빨강 / S", quantity: 1, amount: 1000 }], ...over,
});
const CJ = `https://trace.cjlogistics.com/next/tracking.html?wblNo=1234-5678-9012`;
const ship = (over: Record<string, unknown> = {}) => ({
  carrier: "cj", carrier_name: "CJ대한통운", tracking_no: "1234-5678-9012", tracking_url: CJ, shipped_at: "2026-12-13T10:00:00+09:00", ...over,
});
/** 비회원 주문의 가린 응답(서버 PF-8). */
const order = (over: Record<string, unknown> = {}) => ({
  order_no: NO, status: "paid", created_at: "2026-12-13T10:00:00+09:00", delivered_at: null,
  subtotal_amount: 30000, discount_amount: 0, shipping_fee: 3000, total_amount: 33000,
  orderer_email: "g***@ondolith.test", orderer_phone: "010****5678", receiver_name: "홍**", receiver_phone: "010****5678",
  postcode: null, address1: "시험시 시험구 ***", address2: null, delivery_memo: null,
  items: [{ id: ITEM, product_name: "시험 상품", option_label: "빨강 / S", unit_price: 15000, quantity: 2, line_amount: 30000, discount_amount: 0, settled_quantity: 0 }],
  shipments: [], refunds: [], ...over,
});

/** GET 은 views 가 차례로 답한다(끝이면 마지막 값). POST 는 posts 에 쌓이고 answers 가 차례로 답한다(모자라면 204). */
function renderOrder(views: Response[] | (() => Response), answers: Response[] = []) {
  const posts: string[] = [];
  let gets = 0;
  mockApi(async (req) => {
    const { pathname } = new URL(req.url);
    if (req.method === "GET" && pathname === `/api/shop/orders/${NO}`) {
      gets++;
      return typeof views === "function" ? views() : views[Math.min(gets - 1, views.length - 1)].clone();
    }
    if (req.method === "POST") {
      posts.push(pathname + (await req.text()));
      return answers.shift() ?? new Response(null, { status: 204 });
    }
    return json(404, { status: 404 });
  });
  renderWithQuery(<Routes><Route path="/orders/:orderNo" element={<OrderDetail />} /></Routes>, `/orders/${NO}`, { notice: true });
  return { posts, gets: () => gets };
}

describe("주문 상세(P-502·P-505·P-510)", () => {
  it("P3F_18_가린_값을_받은_그대로_글자로_그리고_null_칸은_그리지_않는다", async () => {
    renderOrder(() => json(200, order({ items: [{ id: ITEM, product_name: "<img src=x onerror=alert(1)>", option_label: "", unit_price: 15000, quantity: 2, line_amount: 30000, discount_amount: 0, settled_quantity: 0 }] })));
    expect(await screen.findByText(NO)).toBeInTheDocument();
    const main = screen.getByRole("main");
    for (const text of ["결제완료", "홍**", "010****5678", "g***@ondolith.test", "시험시 시험구 ***", "<img src=x onerror=alert(1)>", "30,000원", "3,000원", "33,000원"]) {
      expect(main, text).toHaveTextContent(text);
    }
    expect(main).not.toHaveTextContent("null");
    expect(main).not.toHaveTextContent("우편번호");
    expect(main).not.toHaveTextContent("배송 메모");
    expect(main).not.toHaveTextContent("할인");
    expect(document.querySelector("img")).toBeNull();
  });

  it("P3F_18_배송_조회_링크는_linkHref_를_지날_때만_새_창이고_noopener", async () => {
    renderOrder(() => json(200, order({
      status: "in_transit",
      shipments: [ship(), ship({ carrier: "zz", carrier_name: "zz", tracking_no: "999", tracking_url: null }), ship({ tracking_no: "777", tracking_url: "javascript:alert(1)" })],
    })));
    const shipping = await screen.findByRole("list", { name: "배송" });
    const links = within(shipping).getAllByRole("link");
    expect(links).toHaveLength(1);
    expect(links[0]).toHaveTextContent("배송 조회");
    expect(links[0]).toHaveAttribute("href", CJ);
    expect(links[0]).toHaveAttribute("target", "_blank");
    expect(links[0]).toHaveAttribute("rel", "noopener noreferrer");
    for (const text of ["CJ대한통운", "1234-5678-9012", "zz", "999", "777"]) expect(shipping, text).toHaveTextContent(text);
    expect(document.querySelector('a[href^="javascript"]')).toBeNull();
  });

  it("P3F_18_구매확정은_배송완료에서만", async () => {
    for (const status of ["paid", "preparing", "in_transit", "confirmed", "payment_failed"]) {
      renderOrder(() => json(200, order({ status })));
      await screen.findByText(NO);
      expect(screen.queryByRole("button", { name: "구매확정" }), status).toBeNull();
      document.body.replaceChildren();
      vi.unstubAllGlobals();
    }
  });

  it("P3F_18_구매확정은_확인_대화_뒤_보내고_204_면_다시_읽는다", async () => {
    const { posts, gets } = renderOrder([json(200, order({ status: "delivered" })), json(200, order({ status: "confirmed" }))]);
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "구매확정" }));
    const dialog = await screen.findByRole("alertdialog", { name: "구매를 확정할까요?" });
    expect(dialog).toHaveTextContent("확정하면 취소·반품을 할 수 없습니다");
    expect(posts).toHaveLength(0);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(posts).toEqual([`/api/shop/orders/${NO}/confirm`]));
    await waitFor(() => expect(gets()).toBe(2));
    await waitFor(() => expect(screen.queryByRole("button", { name: "구매확정" })).toBeNull());
    expect(screen.getByText("구매확정", { selector: "dd" })).toBeInTheDocument();
    expect(screen.getByTestId("notice")).toHaveTextContent("구매를 확정했습니다");
  });

  it("P3F_18_409_면_서버_문구를_보인다", async () => {
    renderOrder(() => json(200, order({ status: "delivered" })), [json(409, { status: 409, detail: "이미 구매확정된 주문입니다" })]);
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "구매확정" }));
    await u.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "확인" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("이미 구매확정된 주문입니다");
  });

  it("P3F_18_404_면_찾을_수_없습니다와_비회원_주문_조회_링크", async () => {
    renderOrder(() => json(404, { status: 404, detail: "찾을 수 없습니다" }));
    expect(await screen.findByRole("heading", { level: 1, name: "찾을 수 없습니다" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "비회원 주문 조회" })).toHaveAttribute("href", "/orders/guest");
  });

  it("그_밖의_실패는_고정_문구", async () => {
    renderOrder(() => json(500, { status: 500, detail: "<서버 오류>" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("주문을 불러오지 못했습니다");
    expect(document.body).not.toHaveTextContent("<서버 오류>");
  });
});

/** POST 기록(경로 + 몸 글자)의 몸. */
const bodyOf = (post: string) => JSON.parse(post.slice(post.indexOf("{")));
const reset = () => {
  document.body.replaceChildren();
  vi.unstubAllGlobals();
};

describe("주문 취소·부분 환불 요청·내역(P-506·P-507·P-508 — 3-G 6절)", () => {
  it("주문_취소는_paid_preparing_에서만_확인_대화_뒤_결과_문구_둘", async () => {
    for (const status of ["payment_pending", "awaiting_deposit", "in_transit", "delivered", "confirmed", "cancelled", "refunded"]) {
      renderOrder(() => json(200, order({ status })));
      await screen.findByText(NO);
      expect(screen.queryByRole("button", { name: "주문 취소" }), status).toBeNull();
      reset();
    }
    const cases = [
      { status: "paid", answer: { order_status: "cancelled", refund: { id: "r1", status: "done", amount: 33000 }, result: "done" }, text: "주문을 취소했고 결제 금액을 돌려드렸습니다" },
      { status: "preparing", answer: { order_status: "cancelled", refund: { id: "r1", status: "requested", amount: 33000 }, result: "disabled" }, text: "주문을 취소했습니다. 환불은 처리 중입니다 — 아래 내역에서 확인하세요" },
      { status: "paid", answer: { order_status: "cancelled", refund: { id: "r1", status: "sent", amount: 33000 }, result: "sent" }, text: "주문을 취소했습니다. 환불은 처리 중입니다 — 아래 내역에서 확인하세요" },
      // 같은 키의 두 번째 응답은 result 가 없다 — 돌려줬다고 말하지 않는다
      { status: "paid", answer: { order_status: "cancelled", refund: { id: "r1", status: "done", amount: 33000 }, result: null }, text: "주문을 취소했습니다. 환불은 처리 중입니다 — 아래 내역에서 확인하세요" },
      // 남은 금액이 0 이라 취소 환불 행이 없다(PG-10) — 「처리 중」이라 말하지 않는다
      { status: "paid", answer: { order_status: "cancelled", refund: null, result: null }, text: "주문을 취소했습니다" },
    ];
    for (const c of cases) {
      const { posts, gets } = renderOrder([json(200, order({ status: c.status })), json(200, order({ status: "cancelled" }))], [json(200, c.answer)]);
      const u = userEvent.setup();
      await u.click(await screen.findByRole("button", { name: "주문 취소" }));
      const dialog = await screen.findByRole("alertdialog", { name: "주문을 취소할까요?" });
      expect(dialog).toHaveTextContent("결제한 금액은 결제 수단으로 돌아갑니다");
      expect(posts).toHaveLength(0);
      await u.click(within(dialog).getByRole("button", { name: "확인" }));
      await waitFor(() => expect(posts).toHaveLength(1));
      expect(posts[0].startsWith(`/api/shop/orders/${NO}/cancel{`)).toBe(true);
      expect(Object.keys(bodyOf(posts[0]))).toEqual(["request_key"]);
      expect(bodyOf(posts[0]).request_key).toMatch(UUID);
      await waitFor(() => expect(gets()).toBe(2));
      expect(screen.getByTestId("notice"), c.text).toHaveTextContent(new RegExp(`^${c.text}$`));
      await waitFor(() => expect(screen.queryByRole("button", { name: "주문 취소" })).toBeNull());
      reset();
    }
  });

  it("부분_환불_폼은_남은_수량까지만_고르고_0개_품목은_싣지_않는다", async () => {
    for (const status of ["payment_pending", "awaiting_deposit", "confirmed", "cancelled", "refunded", "payment_failed"]) {
      renderOrder(() => json(200, order({ status })));
      await screen.findByText(NO);
      expect(screen.queryByRole("button", { name: "부분 환불 요청" }), status).toBeNull();
      reset();
    }
    const items = [line(ITEM, "머그", 3, 1), line(ITEM2, "컵", 2, 0), line(ITEM3, "접시", 1, 1)];
    for (const status of ["paid", "preparing", "in_transit"]) {
      renderOrder(() => json(200, order({ status, items })));
      expect(await screen.findByRole("button", { name: "부분 환불 요청" }), status).toBeInTheDocument();
      reset();
    }
    const { posts, gets } = renderOrder(() => json(200, order({ status: "delivered", items })), [json(201, { refund_id: "r1", amount: 2000, status: "requested", result: null })]);
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "부분 환불 요청" }));
    const form = screen.getByRole("form", { name: "부분 환불 요청" });
    const mug = within(form).getByRole("spinbutton", { name: "머그 (남은 2개)" });
    const cup = within(form).getByRole("spinbutton", { name: "컵 (남은 2개)" });
    expect(mug).toHaveValue(0);
    expect(mug).toHaveAttribute("max", "2");
    // 다 정산된 품목은 고를 칸이 없다
    expect(within(form).queryByRole("spinbutton", { name: /접시/ })).toBeNull();
    expect(form).toHaveTextContent("접시 — 남은 수량이 없습니다");
    await u.clear(mug);
    await u.type(mug, "9");
    expect(mug).toHaveValue(2);
    await u.type(within(form).getByRole("textbox", { name: "사유(선택)" }), "깨져서 왔어요");
    expect(cup).toHaveValue(0);
    await u.click(within(form).getByRole("button", { name: "환불 요청" }));
    await waitFor(() => expect(posts).toHaveLength(1));
    expect(posts[0].startsWith(`/api/shop/orders/${NO}/refunds{`)).toBe(true);
    const body = bodyOf(posts[0]);
    expect(body.request_key).toMatch(UUID);
    expect(body).toEqual({ request_key: body.request_key, items: [{ order_item_id: ITEM, quantity: 2 }], reason: "깨져서 왔어요" });
    expect(await screen.findByTestId("notice")).toHaveTextContent("환불을 요청했습니다. 관리자가 확인한 뒤 처리합니다");
    await waitFor(() => expect(gets()).toBe(2));
    expect(screen.queryByRole("form", { name: "부분 환불 요청" })).toBeNull();
  });

  it("같은_폼을_두_번_제출하면_같은_request_key", async () => {
    const uuid = vi.spyOn(crypto, "randomUUID");
    const { posts } = renderOrder(() => json(200, order({ status: "in_transit" })), [json(409, { status: 409, detail: "환불을 요청할 수 없는 주문입니다" })]);
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "부분 환불 요청" }));
    const form = screen.getByRole("form", { name: "부분 환불 요청" });
    await u.type(within(form).getByRole("spinbutton"), "1");
    await u.click(within(form).getByRole("button", { name: "환불 요청" }));
    await screen.findByRole("alert");
    await u.click(within(form).getByRole("button", { name: "환불 요청" }));
    await waitFor(() => expect(posts).toHaveLength(2));
    expect(bodyOf(posts[1]).request_key).toBe(bodyOf(posts[0]).request_key);
    expect(uuid).toHaveBeenCalledTimes(1);
  });

  it("폼을_닫고_다시_열면_새_키", async () => {
    const uuid = vi.spyOn(crypto, "randomUUID");
    const { posts } = renderOrder(() => json(200, order({ status: "in_transit" })), [json(409, { status: 409, detail: "환불을 요청할 수 없는 주문입니다" })]);
    const u = userEvent.setup();
    const send = async () => {
      await u.click(await screen.findByRole("button", { name: "부분 환불 요청" }));
      const form = screen.getByRole("form", { name: "부분 환불 요청" });
      await u.type(within(form).getByRole("spinbutton"), "1");
      await u.click(within(form).getByRole("button", { name: "환불 요청" }));
      return form;
    };
    const form = await send();
    await waitFor(() => expect(posts).toHaveLength(1));
    await u.click(within(form).getByRole("button", { name: "닫기" }));
    expect(screen.queryByRole("form", { name: "부분 환불 요청" })).toBeNull();
    await send();
    await waitFor(() => expect(posts).toHaveLength(2));
    expect(bodyOf(posts[1]).request_key).toMatch(UUID);
    expect(bodyOf(posts[1]).request_key).not.toBe(bodyOf(posts[0]).request_key);
    expect(uuid).toHaveBeenCalledTimes(2);
  });

  it("내역은_종류_상태와_done_via_글자_금액_품목_거부_사유를_보인다", async () => {
    const vias = ["pg", "lookup", "manual", "direct", "zero"];
    renderOrder(() => json(200, order({
      status: "delivered",
      refunds: [
        ...vias.map((via, i) => refund({ id: `r-${via}`, status: "done", done_via: via, amount: via === "zero" ? 0 : 1000 + i, done_at: "2026-12-13T12:00:00+09:00" })),
        refund({ id: "r-req", status: "requested", amount: 2000 }),
        refund({ id: "r-sent", kind: "cancel", status: "sent", amount: 33000, items: [] }),
        refund({ id: "r-rej", status: "rejected", amount: 3000, reason: "<b>마음이 바뀜</b>", reject_reason: "<i>사용 흔적이 있습니다</i>" }),
      ],
    })));
    const history = await screen.findByRole("list", { name: "취소·환불 내역" });
    const rows = within(history).getAllByRole("listitem").filter((li) => li.parentElement === history);
    expect(rows.map((r) => r.firstElementChild?.textContent)).toEqual([
      "부분 환불 · 환불 완료", "부분 환불 · 환불 완료", "부분 환불 · 환불 완료(결제사 화면에서 처리)", "부분 환불 · 직접 송금으로 환불됨", "부분 환불 · 정산 완료(0원)",
      "부분 환불 · 접수", "주문 취소 · 처리 중", "부분 환불 · 거부",
    ]);
    expect(rows[0]).toHaveTextContent("1,000원");
    expect(rows[0]).toHaveTextContent("시험 상품 빨강 / S × 1개 = 1,000원");
    expect(rows[4]).toHaveTextContent("0원");
    expect(rows[7]).toHaveTextContent("요청 사유: <b>마음이 바뀜</b>");
    expect(rows[7]).toHaveTextContent("거부 사유: <i>사용 흔적이 있습니다</i>");
    expect(document.querySelector("main b, main i")).toBeNull();
    // 손님 화면에 PG 칸은 없다(서버도 싣지 않는다)
    expect(history).not.toHaveTextContent("pg_code");
  });

  it("내역이_없으면_그_절이_없다", async () => {
    renderOrder(() => json(200, order()));
    await screen.findByText(NO);
    expect(screen.queryByRole("list", { name: "취소·환불 내역" })).toBeNull();
  });

  it("409_422_문구를_그대로_보인다", async () => {
    renderOrder(() => json(200, order({ status: "paid" })), [json(409, { status: 409, detail: "이미 취소된 주문입니다" })]);
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "주문 취소" }));
    await u.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "확인" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("이미 취소된 주문입니다");
    reset();

    renderOrder(() => json(200, order({ status: "delivered" })), [
      json(422, { status: 422, errors: { items: "남은 수량을 넘습니다", reason: "사유는 500자까지" } }),
      json(422, { status: 422, detail: "환불 가능 금액을 넘었습니다" }),
      json(422, { status: 422, errors: { request_key: "요청 키가 올바르지 않습니다 — 화면을 새로 고쳐 주세요" } }),
    ]);
    await u.click(await screen.findByRole("button", { name: "부분 환불 요청" }));
    const form = screen.getByRole("form", { name: "부분 환불 요청" });
    await u.type(within(form).getByRole("spinbutton"), "1");
    await u.click(within(form).getByRole("button", { name: "환불 요청" }));
    await waitFor(() => expect(within(form).getByRole("group", { name: "환불할 수량" })).toHaveAccessibleDescription("남은 수량을 넘습니다"));
    expect(within(form).getByRole("textbox", { name: "사유(선택)" })).toHaveAccessibleDescription("사유는 500자까지");
    await u.click(within(form).getByRole("button", { name: "환불 요청" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("환불 가능 금액을 넘었습니다");
    await u.click(within(form).getByRole("button", { name: "환불 요청" }));
    // 칸이 없는 오류도 폼 안에 보인다
    await waitFor(() => expect(form).toHaveTextContent("요청 키가 올바르지 않습니다 — 화면을 새로 고쳐 주세요"));
  });

  it("주문서_보기_링크", async () => {
    renderOrder(() => json(200, order()));
    expect(await screen.findByRole("link", { name: "주문서 보기" })).toHaveAttribute("href", `/orders/${NO}/receipt`);
  });
});

/** P-502 반품 행(ReturnView). */
const ret = (over: Record<string, unknown> = {}) => ({
  id: "5e700000-0000-4000-8000-000000000001", status: "requested", reason: "단순 변심", reject_reason: null, fault: null, fee_policy: null, fee_amount: null,
  refund_amount: null, refund_id: null, created_at: "2026-12-13T12:00:00+09:00", items: [{ product_name: "시험 상품", option_label: "빨강 / S", quantity: 1 }], ...over,
});

describe("반품 요청·반품 내역(P-511·P-513 — 3-H1 5절)", () => {
  it("반품_요청은_배송완료에서만", async () => {
    for (const status of ["paid", "preparing", "in_transit", "confirmed", "return_requested", "return_collected", "refunded", "cancelled"]) {
      renderOrder(() => json(200, order({ status })));
      await screen.findByText(NO);
      expect(screen.queryByRole("button", { name: "반품 요청" }), status).toBeNull();
      reset();
    }
    renderOrder(() => json(200, order({ status: "delivered" })));
    expect(await screen.findByRole("button", { name: "반품 요청" })).toBeInTheDocument();
    // 반품이 없으면 내역 절이 없다
    expect(screen.queryByRole("list", { name: "반품·교환 내역" })).toBeNull();
  });

  it("반품_폼은_남은_수량까지만_빈_품목_사유는_묻기_전에_막고_확인_뒤_items_reason_만_보낸다", async () => {
    const items = [line(ITEM, "머그", 3, 1), line(ITEM2, "컵", 2, 0), line(ITEM3, "접시", 1, 1)];
    const { posts, gets } = renderOrder(() => json(200, order({ status: "delivered", items })), [json(201, { return_id: "5e700000-0000-4000-8000-000000000001" })]);
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "반품 요청" }));
    const form = screen.getByRole("form", { name: "반품 요청" });
    // 폼은 한 번에 하나 — 부분 환불 입구도 닫힌다
    expect(screen.queryByRole("button", { name: "부분 환불 요청" })).toBeNull();
    const mug = within(form).getByRole("spinbutton", { name: "머그 (남은 2개)" });
    expect(mug).toHaveAttribute("max", "2");
    expect(within(form).queryByRole("spinbutton", { name: /접시/ })).toBeNull();
    expect(form).toHaveTextContent("접시 — 남은 수량이 없습니다");
    const reason = within(form).getByRole("textbox", { name: "사유" });
    // 빈 품목·빈 사유는 묻는 대화를 열지 않고 칸 옆에 서버와 같은 글자 — 그 대화는 422 에 닫히지 않는다
    await u.click(within(form).getByRole("button", { name: "반품 요청" }));
    expect(screen.queryByRole("alertdialog")).toBeNull();
    expect(within(form).getByRole("group", { name: "반품할 수량" })).toHaveAccessibleDescription("환불할 품목을 고르세요");
    expect(reason).toHaveAccessibleDescription("사유를 1~500자로 적어 주세요");
    await u.clear(mug);
    await u.type(mug, "9");
    expect(mug).toHaveValue(2);
    await u.type(reason, "   ");
    await u.click(within(form).getByRole("button", { name: "반품 요청" }));
    expect(screen.queryByRole("alertdialog")).toBeNull();
    expect(reason).toHaveFocus();
    expect(posts).toHaveLength(0);
    await u.clear(reason);
    await u.type(reason, "<b>사이즈가 안 맞아요</b>");
    await u.click(within(form).getByRole("button", { name: "반품 요청" }));
    const dialog = await screen.findByRole("alertdialog", { name: "반품을 요청할까요?" });
    expect(dialog).toHaveTextContent("수거를 확인한 뒤 환불합니다");
    expect(posts).toHaveLength(0);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(posts).toHaveLength(1));
    expect(posts[0].startsWith(`/api/shop/orders/${NO}/returns{`)).toBe(true);
    // 요청 키·금액·배송비 칸이 없다(PH-3)
    expect(bodyOf(posts[0])).toEqual({ items: [{ order_item_id: ITEM, quantity: 2 }], reason: "<b>사이즈가 안 맞아요</b>" });
    expect(await screen.findByTestId("notice")).toHaveTextContent("반품을 요청했습니다. 수거를 확인한 뒤 환불합니다");
    await waitFor(() => expect(gets()).toBe(2));
    expect(screen.queryByRole("form", { name: "반품 요청" })).toBeNull();
  });

  it("반품_409_문구를_그대로_보인다", async () => {
    const texts = ["반품 기간(배송완료 후 7일)이 지났습니다", "구매확정된 주문은 반품할 수 없습니다"];
    renderOrder(() => json(200, order({ status: "delivered" })), texts.map((detail) => json(409, { status: 409, detail })));
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "반품 요청" }));
    const form = screen.getByRole("form", { name: "반품 요청" });
    await u.type(within(form).getByRole("spinbutton"), "1");
    await u.type(within(form).getByRole("textbox", { name: "사유" }), "파손");
    for (const text of texts) {
      await u.click(within(form).getByRole("button", { name: "반품 요청" }));
      await u.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "확인" }));
      await waitFor(() => expect(screen.getByRole("alert")).toHaveTextContent(text));
    }
  });

  it("반품_내역은_상태_넷_품목_사유_거부_사유_배송비_줄과_환불_상태를_글자로", async () => {
    const RID = "7d0c0000-0000-4000-8000-0000000000f1";
    renderOrder(() => json(200, order({
      status: "delivered",
      returns: [
        ret({ id: "t1", reason: "<b>마음이 바뀜</b>" }),
        ret({ id: "t2", status: "collected", fault: "buyer", fee_policy: "deduct", fee_amount: 3000, refund_amount: 3667 }),
        ret({ id: "t3", status: "collected", fault: "buyer", fee_policy: "separate", fee_amount: 3000, refund_amount: 6667 }),
        // 판매자 귀책도 방식은 옮겨 적힌다 — 금액이 0 이라 줄이 없다
        ret({ id: "t4", status: "collected", fault: "seller", fee_policy: "deduct", fee_amount: 0, refund_amount: 6667 }),
        ret({ id: "t5", status: "settled", fault: "buyer", fee_policy: "deduct", fee_amount: 3000, refund_id: RID, items: [{ product_name: "머그", option_label: "", quantity: 2 }] }),
        ret({ id: "t6", status: "rejected", reject_reason: "<i>사용 흔적이 있습니다</i>" }),
      ],
      refunds: [refund({ id: RID, kind: "return", status: "done", done_via: "direct", amount: 3667, requester: "admin" })],
    })));
    const history = await screen.findByRole("list", { name: "반품·교환 내역" });
    const rows = within(history).getAllByRole("listitem").filter((li) => li.parentElement === history);
    expect(rows.map((r) => r.firstElementChild?.textContent?.split(" · ")[0])).toEqual(["접수", "수거 확인", "수거 확인", "수거 확인", "환불로 넘김", "거부"]);
    expect(rows[0]).toHaveTextContent("시험 상품 빨강 / S × 1개");
    expect(rows[0]).toHaveTextContent("사유: <b>마음이 바뀜</b>");
    expect(rows[1]).toHaveTextContent("반품 배송비 3,000원을 빼고 환불합니다");
    expect(rows[2]).toHaveTextContent("반품 배송비 3,000원은 따로 받습니다");
    for (const i of [0, 3, 5]) expect(rows[i], String(i)).not.toHaveTextContent("반품 배송비");
    expect(rows[4]).toHaveTextContent("머그 × 2개");
    expect(rows[4]).toHaveTextContent("환불: 직접 송금으로 환불됨");
    expect(rows[5]).toHaveTextContent("거부 사유: <i>사용 흔적이 있습니다</i>");
    expect(document.querySelector("main b, main i")).toBeNull();
    // 취소·환불 내역의 종류 이름
    const refunds = screen.getByRole("list", { name: "취소·환불 내역" });
    expect(within(refunds).getAllByRole("listitem")[0].firstElementChild).toHaveTextContent("반품 환불 · 직접 송금으로 환불됨");
  });
});

/** P-502 교환 행. due 는 차액을 낼 교환(수거 확인·차액 양수)이다. */
const XID = "5e700000-0000-4000-8000-0000000000a1";
const swapRow = (over: Record<string, unknown> = {}) => ret({ kind: "exchange", new_option_label: "검정 / S", price_difference: 2000, diff_payment: null, unpaid_days: null, ...over });
const due = (over: Record<string, unknown> = {}) => swapRow({ id: XID, status: "collected", ...over });

describe("교환 요청·반품·교환 내역(P-512 — 3-H2 스펙 5절)", () => {
  it("교환_요청은_배송완료에서만_폼이_열리고_다른_폼_입구는_닫힌다", async () => {
    for (const status of ["paid", "preparing", "in_transit", "confirmed", "return_requested", "exchange_requested", "exchange_collected", "exchange_shipped", "refunded"]) {
      renderOrder(() => json(200, order({ status })));
      await screen.findByText(NO);
      expect(screen.queryByRole("button", { name: "교환 요청" }), status).toBeNull();
      reset();
    }
    renderOrder(() => json(200, order({ status: "delivered" })));
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "교환 요청" }));
    expect(screen.getByRole("form", { name: "교환 요청" })).toBeInTheDocument();
    for (const name of ["부분 환불 요청", "반품 요청"]) expect(screen.queryByRole("button", { name }), name).toBeNull();
    await u.click(within(screen.getByRole("form", { name: "교환 요청" })).getByRole("button", { name: "닫기" }));
    expect(screen.queryByRole("form", { name: "교환 요청" })).toBeNull();
    expect(screen.getByRole("button", { name: "반품 요청" })).toBeInTheDocument();
  });

  it("교환_행은_교환_이름표_옛_옵션_새_옵션_차액이고_반품_행은_그대로", async () => {
    const RID = "7d0c0000-0000-4000-8000-0000000000f2";
    const swap = (over: Record<string, unknown>) => ret({ kind: "exchange", new_option_label: "파랑 / S", price_difference: -2000, ...over });
    renderOrder(() => json(200, order({
      status: "exchange_shipped",
      returns: [
        swap({ id: "x1", status: "collected", refund_id: RID }),
        swap({ id: "x2", status: "settled", new_option_label: "<b>빨강 / M</b>", price_difference: 0 }),
        swap({ id: "x3", status: "rejected", reject_reason: "사용 흔적" }),
        swap({ id: "x4", status: "requested", items: [{ product_name: "머그", option_label: "빨강 / S", quantity: 2 }] }),
        ret({ id: "t1", kind: "return", status: "settled" }),
      ],
      refunds: [refund({ id: RID, kind: "exchange", status: "requested", amount: 2000, requester: "admin", items: [{ product_name: "시험 상품", option_label: "빨강 / S", quantity: 0, amount: 2000 }] })],
    })));
    const history = await screen.findByRole("list", { name: "반품·교환 내역" });
    expect(screen.getByRole("heading", { level: 2, name: "반품·교환 내역" })).toBeInTheDocument();
    const rows = within(history).getAllByRole("listitem").filter((li) => li.parentElement === history);
    // collected 는 주문이 교환발송이라 「발송」
    expect(rows.map((r) => r.firstElementChild?.textContent?.split(" · ")[0])).toEqual(["발송", "완료", "거부", "접수", "환불로 넘김"]);
    expect(rows[0]).toHaveTextContent("시험 상품 빨강 / S → 파랑 / S × 1개");
    expect(rows[0]).toHaveTextContent("차액 −2,000원");
    expect(rows[0]).toHaveTextContent("환불: 접수");
    expect(rows[1]).toHaveTextContent("시험 상품 빨강 / S → <b>빨강 / M</b> × 1개");
    expect(rows[1]).toHaveTextContent("차액 없음");
    expect(rows[2]).toHaveTextContent("거부 사유: 사용 흔적");
    expect(rows[3]).toHaveTextContent("머그 빨강 / S → 파랑 / S × 2개");
    // 반품 행은 3-H1 그대로 — 화살표·차액이 없다
    expect(rows[4]).toHaveTextContent("시험 상품 빨강 / S × 1개");
    expect(rows[4]).not.toHaveTextContent("→");
    expect(rows[4]).not.toHaveTextContent("차액");
    expect(document.querySelector("main b")).toBeNull();
  });

  it("송장_목록의_교환_행은_앞에_교환", async () => {
    renderOrder(() => json(200, order({ status: "exchange_shipped", shipments: [ship({ kind: "initial" }), ship({ kind: "exchange", tracking_no: "5555-6666" })] })));
    const shipping = await screen.findByRole("list", { name: "배송" });
    const rows = within(shipping).getAllByRole("listitem");
    expect(rows[0].firstElementChild).toHaveTextContent("CJ대한통운");
    expect(rows[0]).not.toHaveTextContent("교환");
    expect(rows[1].firstElementChild).toHaveTextContent(/^교환$/);
    expect(rows[1]).toHaveTextContent("5555-6666");
  });

  it("차액결제대기이고_diff_payment_가_없거나_failed_면_차액_결제하기", async () => {
    // Review Focus 3: 실패한 차액 결제 뒤 다시 낸다. 같은 주문의 거부된 Δ > 0 교환 행에는 단추가 없다
    const old = swapRow({ id: "5e700000-0000-4000-8000-0000000000b0", status: "rejected", price_difference: 3000, reject_reason: "사용 흔적" });
    for (const diff_payment of [null, { status: "failed", amount: 2000 }]) {
      const assign = vi.fn();
      vi.stubGlobal("location", { ...window.location, assign });
      renderOrder(() => json(200, order({ status: "exchange_payment_pending", returns: [old, due({ diff_payment })] })));
      const history = await screen.findByRole("list", { name: "반품·교환 내역" });
      const rows = within(history).getAllByRole("listitem").filter((li) => li.parentElement === history);
      expect(rows[1].firstElementChild).toHaveTextContent("차액 결제 대기");
      const pay = within(history).getAllByRole("button", { name: "차액 결제하기" });
      expect(pay, JSON.stringify(diff_payment)).toHaveLength(1);
      expect(rows[1]).toContainElement(pay[0]);
      await userEvent.setup().click(pay[0]);
      expect(assign).toHaveBeenCalledWith(`/pay.html?order=${NO}&exchange=${XID}`);
      expect(screen.queryByRole("link", { name: "차액 결제 다시 확인" })).toBeNull();
      reset();
    }
    // 차액결제대기가 아니거나 승인된 차액 결제가 있으면 단추도 링크도 없다
    const others: [string, unknown][] = [["exchange_shipped", null], ["delivered", null], ["exchange_payment_pending", { status: "approved", amount: 2000 }]];
    for (const [status, diff_payment] of others) {
      renderOrder(() => json(200, order({ status, returns: [due({ diff_payment })] })));
      await screen.findByRole("list", { name: "반품·교환 내역" });
      expect(screen.queryByRole("button", { name: "차액 결제하기" }), status).toBeNull();
      expect(screen.queryByRole("link", { name: "차액 결제 다시 확인" }), status).toBeNull();
      reset();
    }
  });

  it("pending_이면_차액_결제하기_대신_다시_확인_링크", async () => {
    // Review Focus 2·해석 7: 결과를 모르는 동안 손님은 키 없는 확인으로 다시 묻는다
    renderOrder(() => json(200, order({ status: "exchange_payment_pending", returns: [due({ diff_payment: { status: "pending", amount: 2000 } })] })));
    const history = await screen.findByRole("list", { name: "반품·교환 내역" });
    expect(within(history).getByRole("link", { name: "차액 결제 다시 확인" })).toHaveAttribute("href", `/exchange/success?return=${XID}`);
    expect(screen.queryByRole("button", { name: "차액 결제하기" })).toBeNull();
  });

  it("approved_차액_결제가_있으면_반품·교환_내역_위와_반품·부분_환불_폼_위에_I5_글자_없으면_없다", async () => {
    const TEXT = "차액 결제 3,000원은 앱이 환불하지 않습니다";
    const paid = (id: string, amount: number) => swapRow({ id, status: "settled", price_difference: amount, diff_payment: { status: "approved", amount } });
    const failed = swapRow({ id: "5e700000-0000-4000-8000-0000000000c3", status: "rejected", price_difference: 5000, diff_payment: { status: "failed", amount: 5000 } });
    // n 은 승인된 차액 결제의 합이다 — 실패한 것은 넣지 않는다
    renderOrder(() => json(200, order({ status: "delivered", returns: [paid("5e700000-0000-4000-8000-0000000000c1", 2000), paid("5e700000-0000-4000-8000-0000000000c2", 1000), failed] })));
    await screen.findByRole("list", { name: "반품·교환 내역" });
    expect(screen.getAllByText(TEXT)).toHaveLength(1);
    const heading = screen.getByRole("heading", { level: 2, name: "반품·교환 내역" });
    expect(screen.getByText(TEXT).compareDocumentPosition(heading) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    const u = userEvent.setup();
    for (const name of ["반품 요청", "부분 환불 요청"]) {
      await u.click(screen.getByRole("button", { name }));
      const form = screen.getByRole("form", { name });
      expect(form.firstElementChild, name).toHaveTextContent(TEXT);
      expect(screen.getAllByText(TEXT), name).toHaveLength(2);
      await u.click(within(form).getByRole("button", { name: "닫기" }));
    }
    reset();
    // 승인된 차액 결제가 없으면(없음·실패·확인 중) 그 글자가 없다
    renderOrder(() => json(200, order({ status: "delivered", returns: [failed, swapRow({ id: "5e700000-0000-4000-8000-0000000000c4", status: "settled", diff_payment: { status: "pending", amount: 2000 } }), ret({ kind: "return", status: "settled" })] })));
    await screen.findByRole("list", { name: "반품·교환 내역" });
    for (const name of ["반품 요청", "부분 환불 요청"]) {
      await u.click(screen.getByRole("button", { name }));
      expect(screen.getByRole("main"), name).not.toHaveTextContent("앱이 환불하지 않습니다");
      await u.click(within(screen.getByRole("form", { name })).getByRole("button", { name: "닫기" }));
    }
  });

  it("Minor3_수량_0_품목_줄은_교환_차액이고_곱하기_0개가_없다", async () => {
    renderOrder(() => json(200, order({
      status: "delivered",
      refunds: [
        refund({ id: "r-x", kind: "exchange", status: "done", done_via: "direct", amount: 2000, items: [{ product_name: "시험 상품", option_label: "빨강 / S", quantity: 0, amount: 2000 }] }),
        refund({ id: "r-p" }),
      ],
    })));
    const history = await screen.findByRole("list", { name: "취소·환불 내역" });
    const rows = within(history).getAllByRole("listitem").filter((li) => li.parentElement === history);
    expect(rows[0].firstElementChild).toHaveTextContent("교환 차액 환불 · 직접 송금으로 환불됨");
    expect(within(rows[0]).getByText("시험 상품 빨강 / S 교환 차액 = 2,000원")).toBeInTheDocument();
    expect(rows[0]).not.toHaveTextContent("× 0개");
    // 수량 ≥ 1 줄은 그대로
    expect(rows[1]).toHaveTextContent("시험 상품 빨강 / S × 1개 = 1,000원");
  });
});

/** 교환한 줄(3-H3): 머그 3개 중 1개를 파랑으로 바꿨고 그 교환품은 아직 반품하지 않았다. */
const swappedLine = (over: Record<string, unknown> = {}) => ({ ...line(ITEM, "머그", 3, 0), option_label: "빨강 / S", exchanged_left: 1, exchanged_option_label: "파랑 / S", ...over });
const ORIGINAL = "머그 빨강 / S (남은 2개)";
const EXCHANGED = "머그 파랑 / S — 교환받은 옵션 (남은 1개)";
const FIRST = "교환받은 옵션 수량부터 환불합니다";

/** 반품 폼을 열어 칸에 수를 넣고 확인 대화까지 지나 본문을 돌려준다. */
async function askReturn(items: unknown[], fill: (form: HTMLElement, u: ReturnType<typeof userEvent.setup>) => Promise<void>) {
  const { posts } = renderOrder(() => json(200, order({ status: "delivered", items })), [json(201, { return_id: "5e700000-0000-4000-8000-000000000001" })]);
  const u = userEvent.setup();
  await u.click(await screen.findByRole("button", { name: "반품 요청" }));
  const form = screen.getByRole("form", { name: "반품 요청" });
  await fill(form, u);
  await u.type(within(form).getByRole("textbox", { name: "사유" }), "사이즈");
  await u.click(within(form).getByRole("button", { name: "반품 요청" }));
  await u.click(within(await screen.findByRole("alertdialog", { name: "반품을 요청할까요?" })).getByRole("button", { name: "확인" }));
  await waitFor(() => expect(posts).toHaveLength(1));
  expect(posts[0].startsWith(`/api/shop/orders/${NO}/returns{`)).toBe(true);
  return bodyOf(posts[0]);
}

describe("교환 뒤 반품·부분 환불 폼과 반품 내역(3-H3 스펙 6절)", () => {
  it("P3H3_반품_폼은_교환한_줄에_칸_둘_보낼_때_quantity_는_합_exchanged_quantity_는_교환_칸", async () => {
    const body = await askReturn([swappedLine(), line(ITEM2, "컵", 2, 0)], async (form, u) => {
      const original = within(form).getByRole("spinbutton", { name: ORIGINAL });
      const exchanged = within(form).getByRole("spinbutton", { name: EXCHANGED });
      expect(original).toHaveAttribute("max", "2");
      expect(exchanged).toHaveAttribute("max", "1");
      // 교환 없는 줄은 칸 하나 그대로
      expect(within(form).getAllByRole("spinbutton", { name: /컵/ })).toHaveLength(1);
      expect(form).not.toHaveTextContent(FIRST);
      // 칸마다 따로 남은 수까지
      await u.clear(original);
      await u.type(original, "9");
      expect(original).toHaveValue(2);
      await u.clear(exchanged);
      await u.type(exchanged, "9");
      expect(exchanged).toHaveValue(1);
      await u.clear(original);
      await u.type(original, "1");
      await u.type(within(form).getByRole("spinbutton", { name: "컵 (남은 2개)" }), "1");
    });
    expect(body).toEqual({ items: [{ order_item_id: ITEM, quantity: 2, exchanged_quantity: 1 }, { order_item_id: ITEM2, quantity: 1 }], reason: "사이즈" });
    reset();
    // 원래 옵션을 다 정산했으면 원래 칸 대신 지금 글자이고 교환 칸은 남는다
    renderOrder(() => json(200, order({ status: "delivered", items: [swappedLine({ settled_quantity: 2 })] })));
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "반품 요청" }));
    const form = screen.getByRole("form", { name: "반품 요청" });
    expect(form).toHaveTextContent("머그 빨강 / S — 남은 수량이 없습니다");
    expect(within(form).getAllByRole("spinbutton")).toEqual([within(form).getByRole("spinbutton", { name: EXCHANGED })]);
  });

  it("P3H3_교환_칸_0_원래_칸_1_이면_exchanged_quantity_0_을_싣는다", async () => {
    const body = await askReturn([swappedLine(), line(ITEM2, "컵", 2, 0)], async (form, u) => {
      await u.type(within(form).getByRole("spinbutton", { name: ORIGINAL }), "1");
      await u.type(within(form).getByRole("spinbutton", { name: "컵 (남은 2개)" }), "2");
    });
    // 빼면 서버가 교환 단위부터 정해 손님이 고른 원래 옵션이 뒤집힌다(Review Focus 3)
    expect(body).toEqual({ items: [{ order_item_id: ITEM, quantity: 1, exchanged_quantity: 0 }, { order_item_id: ITEM2, quantity: 2 }], reason: "사이즈" });
  });

  it("P3H3_부분_환불_폼은_칸_하나와_교환받은_옵션_수량부터_안내", async () => {
    const { posts } = renderOrder(() => json(200, order({ status: "delivered", items: [swappedLine()] })), [json(201, { refund_id: "r1", amount: 2000, status: "requested", result: null })]);
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "부분 환불 요청" }));
    const form = screen.getByRole("form", { name: "부분 환불 요청" });
    expect(form).toHaveTextContent(FIRST);
    const mug = within(form).getByRole("spinbutton", { name: "머그 빨강 / S (남은 3개)" });
    expect(within(form).getAllByRole("spinbutton")).toEqual([mug]);
    expect(mug).toHaveAttribute("max", "3");
    await u.type(mug, "2");
    await u.click(within(form).getByRole("button", { name: "환불 요청" }));
    await waitFor(() => expect(posts).toHaveLength(1));
    expect(posts[0].startsWith(`/api/shop/orders/${NO}/refunds{`)).toBe(true);
    const body = bodyOf(posts[0]);
    expect(body).toEqual({ request_key: body.request_key, items: [{ order_item_id: ITEM, quantity: 2 }], reason: "" });
    reset();
    // 교환 남은 수가 없으면 안내가 없다
    renderOrder(() => json(200, order({ status: "delivered", items: [swappedLine({ exchanged_left: 0 })] })));
    await u.click(await screen.findByRole("button", { name: "부분 환불 요청" }));
    expect(screen.getByRole("form", { name: "부분 환불 요청" })).not.toHaveTextContent(FIRST);
  });

  it("P3H3_반품_내역은_원래_옵션과_교환품_수량을_나눠_보인다", async () => {
    const mug = { product_name: "머그", option_label: "빨강 / S", exchanged_option_label: "<b>파랑 / S</b>" };
    renderOrder(() => json(200, order({
      status: "delivered",
      returns: [
        ret({ id: "t1", items: [{ ...mug, quantity: 3, exchanged_quantity: 1 }] }),
        ret({ id: "t2", items: [{ ...mug, quantity: 1, exchanged_quantity: 1 }] }),
        ret({ id: "t3", items: [{ ...mug, quantity: 1, exchanged_quantity: 0 }] }),
        // 교환 행의 품목에도 교환 글자가 실린다 — 교환 행은 3-H2 글자 그대로(해석 6)
        swapRow({ id: "x1", status: "settled", items: [{ ...mug, quantity: 1, exchanged_quantity: 0 }] }),
      ],
    })));
    const history = await screen.findByRole("list", { name: "반품·교환 내역" });
    const rows = within(history).getAllByRole("listitem").filter((li) => li.parentElement === history);
    const lines = (row: HTMLElement) => within(row.querySelector("ul") as HTMLElement).getAllByRole("listitem").map((li) => li.textContent);
    expect(lines(rows[0])).toEqual(["머그 빨강 / S × 2개", "머그 <b>파랑 / S</b> (교환품) × 1개"]);
    expect(lines(rows[1])).toEqual(["머그 <b>파랑 / S</b> (교환품) × 1개"]);
    expect(lines(rows[2])).toEqual(["머그 빨강 / S × 1개"]);
    expect(lines(rows[3])).toEqual(["머그 빨강 / S → 검정 / S × 1개"]);
    expect(document.querySelector("main b")).toBeNull();
  });
});
