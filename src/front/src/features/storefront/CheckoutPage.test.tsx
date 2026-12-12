import { onlineManager } from "@tanstack/react-query";
import { act, cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent, { type UserEvent } from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { CheckoutPage } from "./CheckoutPage";
import Storefront from "./index";

afterEach(() => {
  vi.unstubAllGlobals();
  onlineManager.setOnline(true);
});

const U = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
const line = (n: number, over: Record<string, unknown> = {}) => ({
  id: U(n), variant_id: U(100 + n), product_name: `시험 상품 ${n}`, product_slug: `p3c-${n}`, image_id: null, option_label: "빨강 / S",
  quantity: 2, status: "ok", unit_price: 12000, stock: 5, line_amount: 24000, ...over,
});
const TERMS = { id: U(900), kind: "시험 약관", version: "1.0", is_required: true };
const view = (over: Record<string, unknown> = {}) => ({
  items: [line(1), line(2, { option_label: "옵션 없음", quantity: 1, unit_price: 5000, line_amount: 5000 })],
  subtotal_amount: 29000, shipping_fee: 3000, total_amount: 32000, over_limit: false, terms: [TERMS], ...over,
});
const EMPTY_VIEW = { items: [], subtotal_amount: 0, shipping_fee: 3000, total_amount: 3000, over_limit: false, terms: [TERMS] };
const CREATED = { id: U(500), order_no: "20261212-ACDEFGHJKM", subtotal_amount: 29000, discount_amount: 0, shipping_fee: 3000, total_amount: 32000 };
const PHONE = "숫자와 - 만 쓸 수 있습니다(숫자 8~15개)";
const NINE = ["address1", "address2", "agreed_terms", "delivery_memo", "orderer_email", "orderer_phone", "postcode", "receiver_name", "receiver_phone"];

/** GET 주문서는 views 가 차례로 답한다(끝이면 마지막 값). POST 주문은 posts 에 몸이 쌓이고 answers 가 차례로 답한다(모자라면 201). */
function renderCheckout(views: unknown[], answers: Response[] = [], user: unknown = null) {
  const posts: Record<string, unknown>[] = [];
  let gets = 0;
  mockApi(async (req) => {
    const { pathname } = new URL(req.url);
    if (pathname === "/api/me") return json(200, { user, can: {} });
    if (pathname === "/api/shop/checkout") return json(200, views[Math.min(gets++, views.length - 1)]);
    if (pathname === "/api/shop/orders" && req.method === "POST") {
      posts.push(JSON.parse(await req.text()));
      return answers.shift() ?? json(201, CREATED);
    }
    return json(404, { status: 404 });
  });
  renderWithQuery(<CheckoutPage />, "/checkout", { notice: true });
  return { posts, gets: () => gets };
}

const group = (name: string) => screen.getByRole("group", { name });
const box = (where: string, name: string) => within(group(where)).getByRole("textbox", { name });

/** 칸을 채운다(비회원이면 이메일도). 약관은 고르지 않는다. */
async function fill(u: UserEvent, { guest = true } = {}) {
  await screen.findByRole("group", { name: "받는 분" });
  const put = async (field: HTMLElement, value: string) => {
    await u.clear(field);
    await u.click(field);
    await u.paste(value);
  };
  if (guest) await put(box("주문하는 분", "이메일"), "guest@ondolith.test");
  await put(box("주문하는 분", "전화"), "010-0000-0000");
  await put(box("받는 분", "이름"), "시험 손님");
  await put(box("받는 분", "전화"), "010-0000-0000");
  await put(box("받는 분", "우편번호"), "01234");
  await put(box("받는 분", "주소"), "시험시 시험로 1");
}

const agree = (u: UserEvent, version = "1.0") => u.click(screen.getByRole("checkbox", { name: `[필수] 시험 약관 (${version})` }));
const order = (u: UserEvent) => u.click(screen.getByRole("button", { name: "주문하기" }));
const settle = () => act(() => new Promise((r) => setTimeout(r, 50)));

describe("주문서(P-405)", () => {
  it("P3C_21_빈_장바구니는_안내와_상품_보러_가기이고_폼이_없다", async () => {
    renderCheckout([EMPTY_VIEW]);
    expect(await screen.findByText("장바구니가 비었습니다")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "상품 보러 가기" })).toHaveAttribute("href", "/shop");
    expect(screen.queryByRole("textbox")).toBeNull();
    expect(screen.queryByRole("button", { name: "주문하기" })).toBeNull();
  });

  it("P3C_21_살_수_없는_줄이나_20억이면_안내와_장바구니로_링크이고_폼이_없다", async () => {
    const cases: [string, unknown, string][] = [
      ["short", view({ items: [line(1), line(2, { status: "short", stock: 1 })] }), "구매할 수 없는 상품이 있습니다"],
      ["unavailable", view({ items: [line(1, { status: "unavailable", product_slug: null, unit_price: null, stock: null, line_amount: null })] }), "구매할 수 없는 상품이 있습니다"],
      ["20억", view({ over_limit: true }), "한 번에 주문할 수 있는 금액(20억 원)을 넘습니다. 수량을 줄이세요"],
    ];
    for (const [name, v, text] of cases) {
      renderCheckout([v]);
      expect(await screen.findByText(text), name).toBeInTheDocument();
      expect(screen.getByRole("link", { name: "장바구니로" }), name).toHaveAttribute("href", "/cart");
      expect(screen.queryByRole("textbox"), name).toBeNull();
      expect(screen.queryByRole("button", { name: "주문하기" }), name).toBeNull();
      cleanup();
      vi.unstubAllGlobals();
    }
  });

  it("P3C_21_회원은_이메일_칸이_없고_계정_이메일이_글자로_보인다", async () => {
    const { posts } = renderCheckout([view()], [], { id: U(7), email: "member@ondolith.test", role: "member" });
    expect(await screen.findByText("이메일 member@ondolith.test")).toBeInTheDocument();
    expect(within(group("주문하는 분")).queryByRole("textbox", { name: "이메일" })).toBeNull();
    const u = userEvent.setup();
    await fill(u, { guest: false });
    await agree(u);
    await order(u);
    await waitFor(() => expect(posts).toHaveLength(1));
    // 회원 이메일은 서버가 계정 값으로 정한다 — 본문에 싣지 않는다
    expect(Object.keys(posts[0]!).sort()).toEqual(NINE.filter((k) => k !== "orderer_email"));
  });

  it("P3C_21_필수_약관을_고르기_전에는_보내지_않고_칸_오류", async () => {
    const { posts } = renderCheckout([view()]);
    const u = userEvent.setup();
    await fill(u);
    await order(u);
    const terms = group("약관 동의");
    await waitFor(() => expect(terms).toHaveAccessibleDescription("필수 약관에 동의해 주세요"));
    expect(screen.getByRole("checkbox", { name: "[필수] 시험 약관 (1.0)" })).toHaveFocus();
    await settle();
    expect(posts).toHaveLength(0);
    await agree(u);
    await order(u);
    await waitFor(() => expect(posts).toHaveLength(1));
  });

  it("P3C_21_본문_키는_아홉뿐이고_금액_키가_없다", async () => {
    const { posts } = renderCheckout([view()]);
    const u = userEvent.setup();
    await fill(u);
    await agree(u);
    await order(u);
    await waitFor(() => expect(posts).toHaveLength(1));
    const body = posts[0]!;
    expect(Object.keys(body).sort()).toEqual(NINE);
    expect(Array.isArray(body.agreed_terms)).toBe(true);
    expect(body).toEqual({
      orderer_email: "guest@ondolith.test", orderer_phone: "010-0000-0000", receiver_name: "시험 손님", receiver_phone: "010-0000-0000",
      postcode: "01234", address1: "시험시 시험로 1", address2: "", delivery_memo: "", agreed_terms: [TERMS.id],
    });
  });

  it("P3C_21_201_이면_접수_패널에_주문번호와_금액과_결제하기_단추", async () => {
    renderCheckout([view(), EMPTY_VIEW]);
    const u = userEvent.setup();
    await fill(u);
    await agree(u);
    await order(u);
    const panel = await screen.findByRole("status", { name: "주문을 접수했습니다" });
    await waitFor(() => expect(panel).toHaveFocus());
    expect(panel).toHaveTextContent("주문번호 20261212-ACDEFGHJKM");
    expect(panel).toHaveTextContent("상품 합계 29,000원");
    expect(panel).toHaveTextContent("배송비 3,000원");
    expect(panel).toHaveTextContent("결제 금액 32,000원");
    expect(screen.queryByRole("textbox")).toBeNull();
    expect(screen.queryAllByRole("button").filter((b) => b.textContent?.includes("결제")).map((b) => b.textContent)).toEqual(["결제하기"]);
  });

  it("P3D_21_결제하기는_location_assign_으로_pay_html_주문번호", async () => {
    renderCheckout([view(), EMPTY_VIEW]);
    const u = userEvent.setup();
    await fill(u);
    await agree(u);
    await order(u);
    const panel = await screen.findByRole("status", { name: "주문을 접수했습니다" });
    // 결제 문서는 SPA 밖이라 전체 이동이다. jsdom 의 location.assign 은 다시 정의할 수 없다 — location 을 통째로 바꾼다
    const assign = vi.fn();
    vi.stubGlobal("location", { ...window.location, assign });
    await u.click(within(panel).getByRole("button", { name: "결제하기" }));
    expect(assign).toHaveBeenCalledExactlyOnceWith("/pay.html?order=20261212-ACDEFGHJKM");
  });

  it("P3D_21_접수_패널에_10분_안내", async () => {
    renderCheckout([view(), EMPTY_VIEW]);
    const u = userEvent.setup();
    await fill(u);
    await agree(u);
    await order(u);
    const panel = await screen.findByRole("status", { name: "주문을 접수했습니다" });
    expect(panel).toHaveTextContent("10분 안에 결제하지 않으면 주문이 취소되고 상품은 다시 판매됩니다");
  });

  it("P3D_21_주문서_503_이면_지금은_주문을_받지_않습니다_이고_폼이_없다", async () => {
    mockApi((req) => {
      const { pathname } = new URL(req.url);
      if (pathname === "/api/me") return json(200, { user: null, can: {} });
      if (pathname === "/api/shop/checkout") return json(503, { status: 503, detail: "지금은 결제를 받지 않습니다" });
      return json(404, { status: 404 });
    });
    renderWithQuery(<CheckoutPage />, "/checkout", { notice: true });
    expect(await screen.findByRole("alert")).toHaveTextContent("지금은 주문을 받지 않습니다");
    expect(screen.queryByText("주문서를 불러오지 못했습니다")).toBeNull();
    expect(screen.queryByRole("textbox")).toBeNull();
    expect(screen.queryByRole("button", { name: "주문하기" })).toBeNull();
    expect(screen.queryByRole("list", { name: "주문 상품" })).toBeNull();
  });

  it("P3C_21_409_면_문구와_다시_읽기이고_폼_값이_남는다", async () => {
    const NEW = { ...TERMS, id: U(901), version: "2.0" };
    const { posts, gets } = renderCheckout(
      [view(), view({ terms: [NEW] }), EMPTY_VIEW],
      [json(409, { status: 409, detail: "약관이 바뀌었습니다. 다시 확인해 주세요" }), json(409, { status: 409, detail: "장바구니가 비었습니다" })],
    );
    const u = userEvent.setup();
    await fill(u);
    await agree(u);
    await order(u);
    expect(await screen.findByRole("alert")).toHaveTextContent("약관이 바뀌었습니다. 다시 확인해 주세요");
    await waitFor(() => expect(gets()).toBe(2));
    // 다시 읽은 주문서의 새 버전은 고르지 않은 채이고, 쓴 칸은 남는다
    const fresh = await screen.findByRole("checkbox", { name: "[필수] 시험 약관 (2.0)" });
    expect(fresh).not.toBeChecked();
    expect(box("받는 분", "이름")).toHaveValue("시험 손님");
    expect(box("받는 분", "우편번호")).toHaveValue("01234");
    await agree(u, "2.0");
    await order(u);
    await waitFor(() => expect(posts).toHaveLength(2));
    // 사라진 옛 버전은 보내지 않는다
    expect(posts[1]!.agreed_terms).toEqual([NEW.id]);
    expect(await screen.findByRole("alert")).toHaveTextContent("장바구니가 비었습니다. 방금 주문했다면 접수된 것입니다");
    await waitFor(() => expect(gets()).toBe(3));
    expect(await screen.findByText("장바구니가 비었습니다")).toBeInTheDocument();
    expect(screen.queryByRole("textbox")).toBeNull();
    expect(screen.getByRole("alert")).toHaveTextContent("방금 주문했다면 접수된 것입니다");
  });

  it("P3C_21_422_errors_는_칸_아래에_보인다", async () => {
    const STOP = "구매할 수 없는 상품이 있습니다: 「시험 상품 1」(빨강 / S) 품절";
    const { gets } = renderCheckout(
      [view()],
      [json(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { address1: "쓸 수 없는 문자가 있습니다" } }), json(422, { status: 422, detail: STOP })],
    );
    const u = userEvent.setup();
    await fill(u);
    await agree(u);
    await order(u);
    const address = box("받는 분", "주소");
    await waitFor(() => expect(address).toHaveAccessibleDescription("쓸 수 없는 문자가 있습니다"));
    expect(address).toHaveAttribute("aria-invalid", "true");
    await waitFor(() => expect(address).toHaveFocus());
    expect(screen.queryByRole("alert")).toBeNull();
    await waitFor(() => expect(gets()).toBe(2));
    // 칸이 없는 422(살 수 없는 줄)는 알림이고 주문서를 다시 읽는다
    await order(u);
    expect(await screen.findByRole("alert")).toHaveTextContent(STOP);
    await waitFor(() => expect(gets()).toBe(3));
    expect(box("받는 분", "주소")).toHaveValue("시험시 시험로 1");
  });

  it("P3C_21_본문_보기는_새_창_링크다", async () => {
    renderCheckout([view()]);
    const link = await screen.findByRole("link", { name: "시험 약관 (1.0) 본문 보기" });
    expect(link).toHaveAttribute("href", `/shop/terms/${TERMS.id}`);
    expect(link).toHaveAttribute("target", "_blank");
    expect(link).toHaveAttribute("rel", "noopener noreferrer");
    expect(within(group("약관 동의")).getByRole("checkbox", { name: "[필수] 시험 약관 (1.0)" })).toBeInTheDocument();
  });

  it("줄과_합계는_원_단위이고_배송비_0_은_무료", async () => {
    renderCheckout([view({ shipping_fee: 0, total_amount: 29000 })]);
    const lines = await screen.findByRole("list", { name: "주문 상품" });
    expect(within(lines).getAllByRole("listitem").map((li) => li.textContent)).toEqual([
      "시험 상품 1 빨강 / S 2개 24,000원",
      "시험 상품 2 옵션 없음 1개 5,000원",
    ]);
    expect(screen.getByText("상품 합계 29,000원")).toBeInTheDocument();
    expect(screen.getByText("배송비 무료")).toBeInTheDocument();
    expect(screen.getByText("결제 금액 29,000원")).toBeInTheDocument();
  });

  it("접수_패널은_응답의_금액을_보인다", async () => {
    // Review Focus 1: 주문서를 연 사이 기본가가 바뀌었다 — 주문은 새 값이고 패널은 응답 값이다
    renderCheckout([view()], [json(201, { ...CREATED, subtotal_amount: 30000, total_amount: 33000 })]);
    expect(await screen.findByText("결제 금액 32,000원")).toBeInTheDocument();
    const u = userEvent.setup();
    await fill(u);
    await agree(u);
    await order(u);
    const panel = await screen.findByRole("status", { name: "주문을 접수했습니다" });
    expect(panel).toHaveTextContent("상품 합계 30,000원");
    expect(panel).toHaveTextContent("결제 금액 33,000원");
    expect(panel).not.toHaveTextContent("32,000원");
  });

  it("전화_칸은_숫자와_하이픈만이고_보내지_않는다", async () => {
    // Review Focus 2: 공백·괄호·국가번호
    const { posts } = renderCheckout([view()]);
    const u = userEvent.setup();
    await fill(u);
    await agree(u);
    const field = box("주문하는 분", "전화");
    for (const typed of ["010 1234 5678", "(02)123-4567", "+82-10-1234-5678", "010-123"]) {
      await u.clear(field);
      await u.click(field);
      await u.paste(typed);
      await order(u);
      await waitFor(() => expect(field, typed).toHaveAccessibleDescription(PHONE));
      expect(field).toHaveValue(typed);
    }
    await settle();
    expect(posts).toHaveLength(0);
  });

  it("우편번호_칸은_글자_칸이고_01234_를_그대로_보낸다", async () => {
    // Review Focus 3: 앞자리 0 이 숫자로 바뀌어 사라지지 않는다
    const { posts } = renderCheckout([view()]);
    const u = userEvent.setup();
    await fill(u);
    const postcode = box("받는 분", "우편번호");
    expect(postcode).toHaveAttribute("inputmode", "numeric");
    expect(postcode).toHaveAttribute("type", "text");
    await agree(u);
    await order(u);
    await waitFor(() => expect(posts).toHaveLength(1));
    expect(posts[0]!.postcode).toBe("01234");
  });

  it("약관이_없으면_동의_묶음이_없고_보낸다", async () => {
    // Review Focus 4: 시행 중 약관이 하나도 없다
    const { posts } = renderCheckout([view({ terms: [] })]);
    const u = userEvent.setup();
    await fill(u);
    expect(screen.queryByRole("group", { name: "약관 동의" })).toBeNull();
    await order(u);
    await waitFor(() => expect(posts).toHaveLength(1));
    expect(posts[0]!.agreed_terms).toEqual([]);
  });

  it("접수_뒤_다시_읽으면_빈_장바구니_안내이고_폼이_없다", async () => {
    // Review Focus 5: 접수 패널을 본 뒤 새로고침·뒤로 — 같은 주문을 다시 보낼 길이 없다
    const { gets } = renderCheckout([view(), EMPTY_VIEW]);
    const u = userEvent.setup();
    await fill(u);
    await agree(u);
    await order(u);
    await screen.findByRole("status", { name: "주문을 접수했습니다" });
    await waitFor(() => expect(gets()).toBeGreaterThanOrEqual(2));
    // 같은 화면에서는 다시 읽어 빈 응답이어도 패널이 남는다
    expect(screen.getByRole("status", { name: "주문을 접수했습니다" })).toHaveTextContent("20261212-ACDEFGHJKM");
    cleanup();
    renderWithQuery(<CheckoutPage />, "/checkout", { notice: true });
    expect(await screen.findByText("장바구니가 비었습니다")).toBeInTheDocument();
    expect(screen.queryByRole("textbox")).toBeNull();
    expect(screen.queryByRole("status", { name: "주문을 접수했습니다" })).toBeNull();
  });

  it("R_26_보내는_동안은_창_초점에도_요청이_없고_끝나면_장바구니와_주문서를_다시_읽는다", async () => {
    // R-26: 비회원 주문은 커밋 뒤 세션 ID 를 바꾼다. 같은 세션의 다른 요청이 겹쳐 끝나면 옛 ID 를 되쓴다(spring-session-jdbc 4.1.1 실측)
    let reply: (r: Response) => void = () => {};
    const count = { cart: 0, checkout: 0 };
    const sent: string[] = [];
    mockApi(async (req) => {
      const { pathname } = new URL(req.url);
      sent.push(`${req.method} ${pathname}`);
      if (pathname === "/api/me") return json(200, { user: null, can: {} });
      if (pathname === "/api/shop/categories") return json(200, []);
      if (pathname === "/api/shop/cart") {
        count.cart++;
        return json(200, { items: [line(1)], total: 24000, over_limit: false });
      }
      if (pathname === "/api/shop/checkout") {
        count.checkout++;
        return json(200, view());
      }
      if (pathname === "/api/shop/orders") return new Promise<Response>((r) => (reply = r));
      return json(404, { status: 404 });
    });
    renderWithQuery(<Storefront screen="checkout" />, "/checkout", { notice: true });
    const u = userEvent.setup();
    await fill(u);
    await agree(u);
    await waitFor(() => expect(count.cart).toBe(1));
    // 대조: 보내기 전에는 창 초점이 장바구니·주문서를 다시 읽는다
    act(() => void window.dispatchEvent(new Event("visibilitychange")));
    await waitFor(() => expect([count.cart, count.checkout]).toEqual([2, 2]));
    await order(u);
    expect(await screen.findByRole("button", { name: "처리 중…" })).toHaveAttribute("aria-disabled", "true");
    await waitFor(() => expect(sent.at(-1)).toBe("POST /api/shop/orders"));
    const before = sent.length;
    act(() => void window.dispatchEvent(new Event("visibilitychange")));
    await settle();
    expect(sent.slice(before)).toEqual([]);
    await act(async () => reply(json(201, CREATED)));
    await screen.findByRole("status", { name: "주문을 접수했습니다" });
    await waitFor(() => expect(count.cart).toBeGreaterThanOrEqual(3));
    await waitFor(() => expect(count.checkout).toBeGreaterThanOrEqual(3));
  });

  it("R_26_제출_시작_때_진행_중인_조회를_끊고_제출_중에는_새_GET_이_없으며_끝난_뒤에만_다시_읽는다", async () => {
    // 온라인 끄기는 새 조회만 멈춘다 — 제출 직전에 떠 있던 GET 은 요청의 signal 로 끊는다(3-C 독립 최종 검토 Important 2)
    let hold = false;
    let reply: (r: Response) => void = () => {};
    const held: Request[] = [];
    const sent: string[] = [];
    const count = { cart: 0, checkout: 0 };
    mockApi(async (req) => {
      const { pathname } = new URL(req.url);
      sent.push(`${req.method} ${pathname}`);
      if (pathname === "/api/shop/orders") return new Promise<Response>((r) => (reply = r));
      if (hold) {
        held.push(req);
        // 진짜 fetch 처럼 끊기면 거절한다
        return new Promise<Response>((_, reject) => req.signal.addEventListener("abort", () => reject(new DOMException("끊김", "AbortError"))));
      }
      if (pathname === "/api/me") return json(200, { user: null, can: {} });
      if (pathname === "/api/shop/categories") return json(200, []);
      if (pathname === "/api/shop/cart") {
        count.cart++;
        return json(200, { items: [line(1)], total: 24000, over_limit: false });
      }
      if (pathname === "/api/shop/checkout") {
        count.checkout++;
        return json(200, view());
      }
      return json(404, { status: 404 });
    });
    renderWithQuery(<Storefront screen="checkout" />, "/checkout", { notice: true });
    const u = userEvent.setup();
    await fill(u);
    await agree(u);
    await waitFor(() => expect([count.cart, count.checkout]).toEqual([1, 1]));
    // 창 초점이 낸 조회 넷이 서버에서 멈춰 있는 동안 주문한다
    hold = true;
    act(() => void window.dispatchEvent(new Event("visibilitychange")));
    const paths = () => held.map((r) => new URL(r.url).pathname).sort();
    await waitFor(() => expect(paths()).toEqual(["/api/me", "/api/shop/cart", "/api/shop/categories", "/api/shop/checkout"]));
    expect(held.filter((r) => r.signal.aborted)).toEqual([]);
    hold = false;
    await order(u);
    await waitFor(() => expect(sent.at(-1)).toBe("POST /api/shop/orders"));
    expect(held.filter((r) => !r.signal.aborted).map((r) => new URL(r.url).pathname)).toEqual([]);
    const before = sent.length;
    act(() => void window.dispatchEvent(new Event("visibilitychange")));
    await settle();
    expect(sent.slice(before)).toEqual([]);
    expect([count.cart, count.checkout]).toEqual([1, 1]);
    await act(async () => reply(json(201, CREATED)));
    await screen.findByRole("status", { name: "주문을 접수했습니다" });
    await waitFor(() => expect(count.cart).toBeGreaterThanOrEqual(2));
    await waitFor(() => expect(count.checkout).toBeGreaterThanOrEqual(2));
  });
});
