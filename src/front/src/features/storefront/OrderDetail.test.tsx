import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { OrderDetail } from "./OrderDetail";

afterEach(() => vi.unstubAllGlobals());

const NO = "20261213-ACDEFGHJK3";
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
  items: [{ product_name: "시험 상품", option_label: "빨강 / S", unit_price: 15000, quantity: 2, line_amount: 30000, discount_amount: 0 }],
  shipments: [], ...over,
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
    renderOrder(() => json(200, order({ items: [{ product_name: "<img src=x onerror=alert(1)>", option_label: "", unit_price: 15000, quantity: 2, line_amount: 30000, discount_amount: 0 }] })));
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
