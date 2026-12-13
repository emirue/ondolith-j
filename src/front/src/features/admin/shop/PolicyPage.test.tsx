import { screen, waitFor } from "@testing-library/react";
import userEvent, { type UserEvent } from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { PolicyPage } from "./PolicyPage";

afterEach(() => vi.unstubAllGlobals());

const FEE = "주문 배송비";
const THRESHOLD = "무료 배송 기준액(0 이면 늘 유료)";
const DAYS = "자동 구매확정(배송완료 후 일)";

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
    const { sent, gets } = renderPolicy({ shipping_flat_fee: 0, shipping_free_threshold: 0, order_auto_confirm_days: 8 });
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
    await waitFor(() => expect(sent).toEqual([{ shipping_flat_fee: 3000, shipping_free_threshold: 50000, order_auto_confirm_days: 8 }]));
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

  it("P3F_18_자동_구매확정_칸은_8_90_정수이고_저장_본문의_셋째_칸", async () => {
    const { sent } = renderPolicy({ shipping_flat_fee: 3000, shipping_free_threshold: 50000, order_auto_confirm_days: 9 });
    const u = userEvent.setup();
    expect(await screen.findByRole("textbox", { name: DAYS })).toHaveValue("9");
    for (const typed of ["7", "91"]) {
      const days = await put(u, DAYS, typed);
      await u.click(screen.getByRole("button", { name: "저장" }));
      await waitFor(() => expect(days, typed).toHaveAccessibleDescription("8 이상 90 이하"));
    }
    expect(sent).toEqual([]);
    await put(u, DAYS, "30");
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(sent).toEqual([{ shipping_flat_fee: 3000, shipping_free_threshold: 50000, order_auto_confirm_days: 30 }]));
  });

  it("P3F_18_서버_422_의_자동_구매확정_문구는_칸_옆", async () => {
    mockApi(async (req) => (req.method === "GET"
      ? json(200, { shipping_flat_fee: 0, shipping_free_threshold: 0, order_auto_confirm_days: 8 })
      : json(422, { status: 422, errors: { order_auto_confirm_days: "8 이상 90 이하의 정수" } })));
    renderWithQuery(<PolicyPage />, "/admin/shop/policy", { notice: true });
    const u = userEvent.setup();
    await screen.findByRole("textbox", { name: DAYS });
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(screen.getByRole("textbox", { name: DAYS })).toHaveAccessibleDescription("8 이상 90 이하의 정수"));
  });
});
