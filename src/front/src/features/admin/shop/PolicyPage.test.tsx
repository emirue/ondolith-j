import { screen, waitFor, within } from "@testing-library/react";
import userEvent, { type UserEvent } from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { PolicyPage } from "./PolicyPage";

afterEach(() => vi.unstubAllGlobals());

const FEE = "주문 배송비";
const THRESHOLD = "무료 배송 기준액(0 이면 늘 유료)";
const DAYS = "자동 구매확정(배송완료 후 일)";
const RETURN_DAYS = "반품 기간(배송완료 후 일)";
const RETURN_POLICY = "반품 배송비 방식";
const RETURN_FEE = "반품 배송비";
const UNPAID = "차액 미납 표시(차액결제대기 후 일)";
/** A-512 반품 칸 셋(서버 PH-15)과 차액 미납 일수(3-H2 PX-20)의 기본값. */
const RETURNS = { order_return_days: 7, order_return_fee_policy: "deduct", order_return_fee_amount: 0, order_exchange_unpaid_days: 14 };

/** GET 은 policy 를 낸다. POST 는 sent 에 몸을 쌓고 204 다. */
function renderPolicy(policy: unknown) {
  const sent: unknown[] = [];
  let gets = 0;
  mockApi(async (req) => {
    if (req.method === "GET") {
      gets++;
      return json(200, policy);
    }
    sent.push(JSON.parse(await req.text()));
    return new Response(null, { status: 204 });
  });
  renderWithQuery(<PolicyPage />, "/admin/shop/policy", { notice: true });
  return { sent, gets: () => gets };
}

async function put(u: UserEvent, name: string, value: string) {
  const field = await screen.findByRole("textbox", { name });
  await u.clear(field);
  await u.type(field, value);
  return field;
}

describe("커머스 정책(A-512)", () => {
  it("P3C_21_소수와_지수는_칸_오류이고_보내지_않으며_쉼표는_떼고_보낸다", async () => {
    // 정수 칸은 상품 기본가와 같은 wholeText(스펙 6.5) — 쉼표는 화면의 편의로 떼고, 소수·지수는 칸 오류다
    const { sent, gets } = renderPolicy({ shipping_flat_fee: 0, shipping_free_threshold: 0, order_auto_confirm_days: 8, ...RETURNS });
    const u = userEvent.setup();
    const fee = await put(u, FEE, "3,000");
    for (const typed of ["50000.5", "5e4"]) {
      const threshold = await put(u, THRESHOLD, typed);
      await u.click(screen.getByRole("button", { name: "저장" }));
      await waitFor(() => expect(threshold, typed).toHaveAccessibleDescription("정수로 입력하세요"));
    }
    expect(sent).toEqual([]);
    expect(fee).toHaveValue("3,000");
    await put(u, THRESHOLD, "50,000");
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(sent).toEqual([{ shipping_flat_fee: 3000, shipping_free_threshold: 50000, order_auto_confirm_days: 8, ...RETURNS }]));
    expect(await screen.findByTestId("notice")).toHaveTextContent("커머스 정책을 저장했습니다");
    await waitFor(() => expect(gets()).toBe(2));
  });

  it("P3C_21_미리보기는_원_단위", async () => {
    renderPolicy({ shipping_flat_fee: 3000, shipping_free_threshold: 50000 });
    expect(await screen.findByText("미리보기: 상품 합계 50,000원 이상이면 배송비 무료, 아래면 3,000원")).toBeInTheDocument();
    expect(screen.getByRole("textbox", { name: FEE })).toHaveValue("3000");
    const u = userEvent.setup();
    await put(u, FEE, "2,500");
    expect(screen.getByText("미리보기: 상품 합계 50,000원 이상이면 배송비 무료, 아래면 2,500원")).toBeInTheDocument();
  });

  it("P3C_21_기준액_0_안내", async () => {
    renderPolicy({ shipping_flat_fee: 3000, shipping_free_threshold: 0 });
    expect(await screen.findByText("미리보기: 주문마다 배송비 3,000원(기준액 0 — 늘 유료)")).toBeInTheDocument();
    expect(screen.getByRole("textbox", { name: THRESHOLD })).toHaveValue("0");
    const u = userEvent.setup();
    await put(u, FEE, "0");
    expect(screen.getByText("미리보기: 배송비 없음")).toBeInTheDocument();
  });

  it("P3F_18_자동_구매확정_칸은_1_90_정수이고_저장_본문의_셋째_칸", async () => {
    const { sent } = renderPolicy({ shipping_flat_fee: 3000, shipping_free_threshold: 50000, order_auto_confirm_days: 9, ...RETURNS });
    const u = userEvent.setup();
    expect(await screen.findByRole("textbox", { name: DAYS })).toHaveValue("9");
    for (const typed of ["0", "91"]) {
      const days = await put(u, DAYS, typed);
      await u.click(screen.getByRole("button", { name: "저장" }));
      await waitFor(() => expect(days, typed).toHaveAccessibleDescription("1 이상 90 이하"));
    }
    expect(sent).toEqual([]);
    await put(u, DAYS, "30");
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(sent).toEqual([{ shipping_flat_fee: 3000, shipping_free_threshold: 50000, order_auto_confirm_days: 30, ...RETURNS }]));
  });

  it("P3F_18_서버_422_의_자동_구매확정_문구는_칸_옆", async () => {
    mockApi(async (req) => (req.method === "GET"
      ? json(200, { shipping_flat_fee: 0, shipping_free_threshold: 0, order_auto_confirm_days: 8, ...RETURNS })
      : json(422, { status: 422, errors: { order_auto_confirm_days: "1 이상 90 이하의 정수" } })));
    renderWithQuery(<PolicyPage />, "/admin/shop/policy", { notice: true });
    const u = userEvent.setup();
    await screen.findByRole("textbox", { name: DAYS });
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(screen.getByRole("textbox", { name: DAYS })).toHaveAccessibleDescription("1 이상 90 이하의 정수"));
  });

  it("P3H_12_칸_일곱_반품_기간_1_89_배송비_0_MAX_방식은_고르기_둘", async () => {
    const { sent } = renderPolicy({ shipping_flat_fee: 3000, shipping_free_threshold: 50000, order_auto_confirm_days: 8, order_return_days: 7, order_return_fee_policy: "separate", order_return_fee_amount: 2500, order_exchange_unpaid_days: 14 });
    const u = userEvent.setup();
    expect(await screen.findByRole("textbox", { name: RETURN_DAYS })).toHaveValue("7");
    expect(screen.getAllByRole("textbox").map((t) => t.getAttribute("name"))).toEqual([
      "shipping_flat_fee", "shipping_free_threshold", "order_auto_confirm_days", "order_return_days", "order_return_fee_amount", "order_exchange_unpaid_days",
    ]);
    const policy = screen.getByRole("combobox", { name: RETURN_POLICY });
    expect(policy).toHaveValue("separate");
    expect(within(policy).getAllByRole("option").map((o) => [(o as HTMLOptionElement).value, o.textContent])).toEqual([["deduct", "환불에서 뺌"], ["separate", "따로 받음"]]);
    expect(screen.getByRole("textbox", { name: RETURN_FEE })).toHaveValue("2500");
    for (const typed of ["0", "90", "1.5"]) {
      const days = await put(u, RETURN_DAYS, typed);
      await u.click(screen.getByRole("button", { name: "저장" }));
      await waitFor(() => expect(days, typed).toHaveAccessibleDescription(typed === "1.5" ? "정수로 입력하세요" : "1 이상 89 이하"));
    }
    await put(u, RETURN_DAYS, "3");
    for (const typed of ["-1", "2000000001"]) {
      const fee = await put(u, RETURN_FEE, typed);
      await u.click(screen.getByRole("button", { name: "저장" }));
      await waitFor(() => expect(fee, typed).toHaveAccessibleDescription("0 이상 2,000,000,000 이하"));
    }
    expect(sent).toEqual([]);
    // 교차 검사(자동 확정 > 반품 기간)는 서버가 한다 — 화면은 막지 않는다
    await put(u, DAYS, "2");
    await put(u, RETURN_FEE, "3,000");
    await u.selectOptions(policy, "deduct");
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(sent).toEqual([{
      shipping_flat_fee: 3000, shipping_free_threshold: 50000, order_auto_confirm_days: 2, order_return_days: 3, order_return_fee_policy: "deduct", order_return_fee_amount: 3000, order_exchange_unpaid_days: 14,
    }]));
  });

  it("차액_미납_표시_1에서_365", async () => {
    const { sent } = renderPolicy({ shipping_flat_fee: 0, shipping_free_threshold: 0, order_auto_confirm_days: 8, ...RETURNS, order_exchange_unpaid_days: 30 });
    const u = userEvent.setup();
    expect(await screen.findByRole("textbox", { name: UNPAID })).toHaveValue("30");
    for (const typed of ["0", "366"]) {
      const days = await put(u, UNPAID, typed);
      await u.click(screen.getByRole("button", { name: "저장" }));
      await waitFor(() => expect(days, typed).toHaveAccessibleDescription("1 이상 365 이하"));
    }
    expect(sent).toEqual([]);
    await put(u, UNPAID, "365");
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(sent).toEqual([{ shipping_flat_fee: 0, shipping_free_threshold: 0, order_auto_confirm_days: 8, ...RETURNS, order_exchange_unpaid_days: 365 }]));
  });

  it("P3H_12_서버_422_의_반품_칸_문구는_그_칸_아래", async () => {
    mockApi(async (req) => (req.method === "GET"
      ? json(200, { shipping_flat_fee: 0, shipping_free_threshold: 0, order_auto_confirm_days: 8, ...RETURNS })
      : json(422, { status: 422, errors: { order_return_days: "구매확정 기간은 반품 기간보다 길어야 합니다", order_return_fee_policy: "차감·별도 중 하나를 고르세요", order_return_fee_amount: "0 이상 2,000,000,000 이하" } })));
    renderWithQuery(<PolicyPage />, "/admin/shop/policy", { notice: true });
    const u = userEvent.setup();
    await screen.findByRole("textbox", { name: RETURN_DAYS });
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(screen.getByRole("textbox", { name: RETURN_DAYS })).toHaveAccessibleDescription("구매확정 기간은 반품 기간보다 길어야 합니다"));
    expect(screen.getByRole("combobox", { name: RETURN_POLICY })).toHaveAccessibleDescription("차감·별도 중 하나를 고르세요");
    expect(screen.getByRole("textbox", { name: RETURN_FEE })).toHaveAccessibleDescription("0 이상 2,000,000,000 이하");
    expect(screen.getByRole("textbox", { name: DAYS })).not.toHaveAccessibleDescription();
  });
});
