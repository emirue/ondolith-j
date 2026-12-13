import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { OrderPage } from "./OrderPage";

afterEach(() => vi.unstubAllGlobals());

const NO = "20261213-ACDEFGHJK3";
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
  items: [{ product_name: "시험 상품", option_label: "빨강 / S", unit_price: 15000, quantity: 2, line_amount: 30000, discount_amount: 0 }],
  payments: [{ kind: "initial", status: "approved", amount: 33000, key_head: "tgen", approved_at: "2026-12-13T10:01:00+09:00", created_at: "2026-12-13T10:00:30+09:00" }],
  shipments: [], carriers: CARRIERS, ...over,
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
    await u.click(screen.getByRole("button", { name: "발송 처리" }));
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
