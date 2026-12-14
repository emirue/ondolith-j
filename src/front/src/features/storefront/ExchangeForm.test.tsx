import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { ExchangeForm } from "./ExchangeForm";

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

const NO = "20261213-ACDEFGHJK3";
const ITEM = "0b8c3b8e-1111-4c1a-9a7e-000000000001";
const ITEM2 = "0b8c3b8e-1111-4c1a-9a7e-000000000002";
const V = (n: number) => `0b8c3b8e-2222-4c1a-9a7e-00000000000${n}`;
const line = (id: string, name: string, option: string, quantity: number, settled: number) => ({
  id, product_name: name, option_label: option, unit_price: 15000, quantity, line_amount: 15000 * quantity, discount_amount: 0, settled_quantity: settled,
});
const ORDER = { order_no: NO, status: "delivered", items: [line(ITEM, "머그", "빨강 / S", 3, 1), line(ITEM2, "컵", "", 1, 1)] };
const OPTIONS = [
  { variant_id: V(1), option_label: "파랑 / S", unit_difference: -1000, in_stock: true },
  { variant_id: V(2), option_label: "빨강 / M", unit_difference: 0, in_stock: true },
  { variant_id: V(3), option_label: "검정 / S", unit_difference: 0, in_stock: false },
  { variant_id: V(4), option_label: "빨강 / L", unit_difference: 1000, in_stock: true },
];
const OPTIONS_PATH = `/api/shop/orders/${NO}/items/${ITEM}/exchange-options`;

/** GET(고를 조합)은 gets 에 쌓이고 options 가 답한다. POST 는 posts 에 쌓이고 answers 가 차례로 답한다(모자라면 201). */
function renderForm(options: () => Response = () => json(200, OPTIONS), answers: Response[] = []) {
  const gets: string[] = [];
  const posts: string[] = [];
  const onClose = vi.fn();
  const onDone = vi.fn();
  mockApi(async (req) => {
    const { pathname } = new URL(req.url);
    if (req.method === "GET") {
      gets.push(pathname);
      return options();
    }
    posts.push(pathname + (await req.text()));
    return answers.shift() ?? json(201, { return_id: "5e700000-0000-4000-8000-000000000001", price_difference: -2000 });
  });
  renderWithQuery(<ExchangeForm order={ORDER} onClose={onClose} onDone={onDone} />, "/", { notice: true });
  return { gets, posts, onClose, onDone, form: screen.getByRole("form", { name: "교환 요청" }), u: userEvent.setup() };
}

const bodyOf = (post: string) => JSON.parse(post.slice(post.indexOf("{")));

/** 품목·조합·수량·사유를 채운다. */
async function fill(t: ReturnType<typeof renderForm>, variant: string, quantity: string, reason: string) {
  await t.u.click(within(t.form).getByRole("radio", { name: "머그 빨강 / S (남은 2개)" }));
  await t.u.click(await within(t.form).findByRole("radio", { name: variant }));
  const q = within(t.form).getByRole("spinbutton", { name: "수량" });
  await t.u.clear(q);
  await t.u.type(q, quantity);
  await t.u.type(within(t.form).getByRole("textbox", { name: "사유" }), reason);
}

describe("교환 요청 폼(P-512 — 3-H2 스펙 5절)", () => {
  it("품목은_남은_수량이_있는_것만_고르고_고른_뒤에만_고를_조합을_읽는다", async () => {
    const t = renderForm();
    expect(within(t.form).queryByRole("radio", { name: /컵/ })).toBeNull();
    expect(t.form).toHaveTextContent("컵 — 남은 수량이 없습니다");
    // 고르기 전에는 부르지 않는다
    expect(within(t.form).queryByRole("group", { name: "바꿀 옵션" })).toBeNull();
    expect(t.gets).toEqual([]);
    await t.u.click(within(t.form).getByRole("radio", { name: "머그 빨강 / S (남은 2개)" }));
    await within(t.form).findByRole("radio", { name: "파랑 / S −1,000원" });
    expect(t.gets).toEqual([OPTIONS_PATH]);
  });

  it("조합_줄은_차액_글자이고_품절만_고를_수_없다", async () => {
    const t = renderForm();
    await t.u.click(within(t.form).getByRole("radio", { name: "머그 빨강 / S (남은 2개)" }));
    const options = await within(t.form).findByRole("group", { name: "바꿀 옵션" });
    const cheaper = within(options).getByRole("radio", { name: "파랑 / S −1,000원" });
    const same = within(options).getByRole("radio", { name: "빨강 / M 차액 없음" });
    const soldOut = within(options).getByRole("radio", { name: "검정 / S 차액 없음" });
    const dearer = within(options).getByRole("radio", { name: "빨강 / L +1,000원" });
    expect(cheaper).toBeEnabled();
    expect(same).toBeEnabled();
    expect(soldOut).toBeDisabled();
    expect(soldOut).toHaveAccessibleDescription("품절");
    // 3-H2b: 더 비싼 옵션도 고른다(I-2 막음과 글자를 지움)
    expect(dearer).toBeEnabled();
    expect(dearer).not.toHaveAttribute("aria-describedby");
    expect(options).not.toHaveTextContent("더 비싼 옵션으로의 교환은 아직 받지 않습니다");
  });

  it("수량은_1에서_남은_수량까지", async () => {
    const t = renderForm();
    await t.u.click(within(t.form).getByRole("radio", { name: "머그 빨강 / S (남은 2개)" }));
    const q = within(t.form).getByRole("spinbutton", { name: "수량" });
    expect(q).toHaveValue(1);
    expect(q).toHaveAttribute("min", "1");
    expect(q).toHaveAttribute("max", "2");
    await t.u.clear(q);
    await t.u.type(q, "9");
    expect(q).toHaveValue(2);
  });

  it("빈_칸은_묻기_전에_칸_옆에_글자를_보이고_보내지_않는다", async () => {
    const t = renderForm();
    await t.u.click(within(t.form).getByRole("button", { name: "교환 요청" }));
    expect(screen.queryByRole("alertdialog")).toBeNull();
    expect(within(t.form).getByRole("group", { name: "교환할 품목" })).toHaveAccessibleDescription("교환할 품목·옵션·수량을 고르세요");
    expect(within(t.form).getByRole("textbox", { name: "사유" })).toHaveAccessibleDescription("사유를 1~500자로 적어 주세요");
    // 품목만 고르고 옵션이 없어도 묻지 않는다. 사유는 앞뒤 공백을 뗀다
    await t.u.click(within(t.form).getByRole("radio", { name: "머그 빨강 / S (남은 2개)" }));
    await within(t.form).findByRole("group", { name: "바꿀 옵션" });
    await t.u.type(within(t.form).getByRole("textbox", { name: "사유" }), "   ");
    await t.u.click(within(t.form).getByRole("button", { name: "교환 요청" }));
    expect(screen.queryByRole("alertdialog")).toBeNull();
    expect(within(t.form).getByRole("group", { name: "교환할 품목" })).toHaveAccessibleDescription("교환할 품목·옵션·수량을 고르세요");
    expect(t.posts).toHaveLength(0);
  });

  it("확인_대화의_차액은_단가차_곱하기_수량이고_본문은_네_칸뿐이다", async () => {
    const t = renderForm();
    await fill(t, "파랑 / S −1,000원", "2", "<b>사이즈가 안 맞아요</b>");
    await t.u.click(within(t.form).getByRole("button", { name: "교환 요청" }));
    const dialog = await screen.findByRole("alertdialog", { name: "교환을 요청할까요?" });
    expect(dialog).toHaveTextContent("차액 2,000원은 수거 뒤 환불합니다");
    expect(t.posts).toHaveLength(0);
    await t.u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(t.posts).toHaveLength(1));
    expect(t.posts[0].startsWith(`/api/shop/orders/${NO}/exchanges{`)).toBe(true);
    // 금액 칸이 없다 — 차액은 서버가 셈한다
    expect(bodyOf(t.posts[0])).toEqual({ order_item_id: ITEM, quantity: 2, variant_id: V(1), reason: "<b>사이즈가 안 맞아요</b>" });
    expect(await screen.findByTestId("notice")).toHaveTextContent("교환을 요청했습니다. 수거를 확인한 뒤 교환품을 보냅니다");
    expect(t.onDone).toHaveBeenCalledTimes(1);
    expect(document.querySelector("b")).toBeNull();
  });

  it("차액이_0_이면_차액이_없습니다", async () => {
    const t = renderForm();
    await fill(t, "빨강 / M 차액 없음", "2", "색이 달라요");
    await t.u.click(within(t.form).getByRole("button", { name: "교환 요청" }));
    const dialog = await screen.findByRole("alertdialog", { name: "교환을 요청할까요?" });
    expect(dialog).toHaveTextContent("차액이 없습니다");
    expect(dialog).not.toHaveTextContent("환불");
  });

  it("차액이_양수면_대화_설명은_수거_뒤_결제합니다", async () => {
    const t = renderForm(undefined, [json(201, { return_id: "5e700000-0000-4000-8000-000000000001", price_difference: 2000 })]);
    await fill(t, "빨강 / L +1,000원", "2", "색이 달라요");
    await t.u.click(within(t.form).getByRole("button", { name: "교환 요청" }));
    const dialog = await screen.findByRole("alertdialog", { name: "교환을 요청할까요?" });
    expect(dialog).toHaveTextContent("차액 2,000원은 수거 뒤 결제합니다");
    expect(dialog).not.toHaveTextContent("환불");
    await t.u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(t.posts).toHaveLength(1));
    expect(bodyOf(t.posts[0])).toEqual({ order_item_id: ITEM, quantity: 2, variant_id: V(4), reason: "색이 달라요" });
    expect(t.onDone).toHaveBeenCalledTimes(1);
  });

  it("409_422_글자를_그대로_보인다", async () => {
    const texts = ["이미 교환한 품목입니다", "교환 기간(배송완료 후 7일)이 지났습니다"];
    const t = renderForm(undefined, [
      ...texts.map((detail) => json(409, { status: 409, detail })),
      json(422, { status: 422, errors: { variant_id: "선택하신 옵션의 재고가 부족합니다", quantity: "남은 수량을 넘습니다" } }),
    ]);
    await fill(t, "파랑 / S −1,000원", "1", "파손");
    for (const text of texts) {
      await t.u.click(within(t.form).getByRole("button", { name: "교환 요청" }));
      await t.u.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "확인" }));
      await waitFor(() => expect(screen.getByRole("alert")).toHaveTextContent(text));
    }
    await t.u.click(within(t.form).getByRole("button", { name: "교환 요청" }));
    const dialog = await screen.findByRole("alertdialog");
    await t.u.click(within(dialog).getByRole("button", { name: "확인" }));
    // 422 에는 대화가 닫히지 않는다(ConfirmButton) — 대화 안에도 글자를 보인다
    await waitFor(() => expect(within(dialog).getByRole("alert")).toHaveTextContent("선택하신 옵션의 재고가 부족합니다"));
    expect(within(dialog).getByRole("alert")).toHaveTextContent("남은 수량을 넘습니다");
    await t.u.click(within(dialog).getByRole("button", { name: "취소" }));
    await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
    expect(within(t.form).getByRole("group", { name: "바꿀 옵션" })).toHaveAccessibleDescription("선택하신 옵션의 재고가 부족합니다");
    expect(within(t.form).getByRole("spinbutton", { name: "수량" })).toHaveAccessibleDescription("남은 수량을 넘습니다");
    expect(t.onDone).not.toHaveBeenCalled();
  });

  it("고를_조합이_없거나_못_읽으면_고정_문구", async () => {
    let t = renderForm(() => json(200, []));
    await t.u.click(within(t.form).getByRole("radio", { name: "머그 빨강 / S (남은 2개)" }));
    expect(await within(t.form).findByText("바꿀 수 있는 옵션이 없습니다")).toBeInTheDocument();
    document.body.replaceChildren();
    vi.unstubAllGlobals();

    t = renderForm(() => json(404, { status: 404, detail: "<서버 문구>" }));
    await t.u.click(within(t.form).getByRole("radio", { name: "머그 빨강 / S (남은 2개)" }));
    expect(await within(t.form).findByText("옵션을 불러오지 못했습니다")).toBeInTheDocument();
    expect(document.body).not.toHaveTextContent("<서버 문구>");
  });

  it("닫기는_onClose", async () => {
    const t = renderForm();
    await t.u.click(within(t.form).getByRole("button", { name: "닫기" }));
    expect(t.onClose).toHaveBeenCalledTimes(1);
  });
});
