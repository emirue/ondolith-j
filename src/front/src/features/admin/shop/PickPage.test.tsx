import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { PickPage } from "./PickPage";

afterEach(() => vi.unstubAllGlobals());

const NO = "20261215-ACDEFGHJK3";
const U = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
const [V1, V2] = [U(201), U(202)];
const RECOUNT = "주문 품목이 바뀌었습니다. 처음부터 다시 세세요";
const LINES = { lines: [{ variant_id: V1, product_name: "시험 상품", option_label: "빨강 / S", quantity: 3 }, { variant_id: V2, product_name: "시험 상품", option_label: "파랑 / S", quantity: 1 }] };
const problem = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });

/** GET 은 LINES, POST 는 answers 가 차례로 답하고 posts 에 몸이 쌓인다. GET 수는 gets() */
function renderPick(answers: Response[]) {
  const posts: Record<string, unknown>[] = [];
  let gets = 0;
  mockApi(async (req) => {
    const { pathname } = new URL(req.url);
    if (pathname !== `/api/admin/shop/orders/${NO}/pick`) return json(404, { status: 404 });
    if (req.method === "GET") {
      gets++;
      return json(200, LINES);
    }
    posts.push(JSON.parse(await req.text()));
    return answers.shift()!;
  });
  renderWithQuery(<Routes><Route path="/admin/shop/orders/:orderNo/pick" element={<PickPage />} /></Routes>, `/admin/shop/orders/${NO}/pick`, { notice: true });
  return { posts, gets: () => gets };
}

const code = () => screen.getByRole("textbox", { name: "코드" });
const quantity = () => screen.getByRole("spinbutton", { name: "수량" });
/** 품목 표에서 그 조합 줄의 [남은 수량, 센 수량] */
const counts = (option: string) => within(within(screen.getByRole("table", { name: "피킹 품목" })).getByText(option).closest("tr")!).getAllByRole("cell").slice(2).map((c) => c.textContent);
const scan = async (u: ReturnType<typeof userEvent.setup>, text: string) => {
  await u.click(code());
  await u.keyboard(`${text}{Enter}`);
};

describe("피킹 대조(A-516)", () => {
  it("P3I_11_스캔하면_센_수량이_늘고_스캔_칸이_비고_수량이_1_완료면_전_품목_대조_완료", async () => {
    const { posts } = renderPick([
      json(200, { counted: { [V1]: 2 }, complete: false }),
      json(200, { counted: { [V1]: 3 }, complete: false }),
      json(200, { counted: { [V1]: 3, [V2]: 1 }, complete: true }),
    ]);
    const u = userEvent.setup();
    await screen.findByRole("table", { name: "피킹 품목" });
    expect(code()).toHaveFocus();
    expect(counts("빨강 / S")).toEqual(["3", "0"]);
    await u.clear(quantity());
    await u.type(quantity(), "2");
    await scan(u, "SKU-1");
    await waitFor(() => expect(counts("빨강 / S")).toEqual(["3", "2"]));
    expect(code()).toHaveValue("");
    expect(code()).toHaveFocus();
    expect(quantity()).toHaveValue(1);
    await scan(u, "SKU-1");
    await waitFor(() => expect(counts("빨강 / S")).toEqual(["3", "3"]));
    expect(screen.getByTestId("notice")).not.toHaveTextContent("전 품목 대조 완료");
    await scan(u, "SKU-2");
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("전 품목 대조 완료"));
    expect(counts("파랑 / S")).toEqual(["1", "1"]);
    // 센 수량은 서버 응답으로 바꾸고, 다음 요청에 그대로 싣는다
    expect(posts).toEqual([
      { code: "SKU-1", quantity: 2, counted: {} },
      { code: "SKU-1", quantity: 1, counted: { [V1]: 2 } },
      { code: "SKU-2", quantity: 1, counted: { [V1]: 3 } },
    ]);
  });

  it("P3I_11_422_429_뒤_센_수량이_그대로이고_422_뒤_GET_을_다시_읽는다", async () => {
    const { posts, gets } = renderPick([
      json(200, { counted: { [V1]: 1 }, complete: false }),
      problem(422, { status: 422, detail: "이 주문에 없는 상품입니다" }),
      problem(429, { status: 429 }),
      json(200, { counted: { [V1]: 2 }, complete: false }),
    ]);
    const u = userEvent.setup();
    await screen.findByRole("table", { name: "피킹 품목" });
    await scan(u, "SKU-1");
    await waitFor(() => expect(counts("빨강 / S")).toEqual(["3", "1"]));
    expect(gets()).toBe(1);
    await scan(u, "없는 코드");
    expect(await screen.findByRole("alert")).toHaveTextContent("이 주문에 없는 상품입니다");
    await waitFor(() => expect(gets()).toBe(2));
    expect(counts("빨강 / S")).toEqual(["3", "1"]);
    expect(code()).toHaveFocus();
    await scan(u, "SKU-1");
    await waitFor(() => expect(screen.getByRole("alert")).toHaveTextContent("잠시 뒤 다시 시도하세요"));
    expect(counts("빨강 / S")).toEqual(["3", "1"]);
    await scan(u, "SKU-1");
    await waitFor(() => expect(counts("빨강 / S")).toEqual(["3", "2"]));
    expect(posts.map((p) => p.counted)).toEqual([{}, { [V1]: 1 }, { [V1]: 1 }, { [V1]: 1 }]);
    expect(gets()).toBe(2);
  });

  it("P3I_11_errors_counted_면_센_수량이_빈다", async () => {
    const { posts } = renderPick([
      json(200, { counted: { [V1]: 1 }, complete: false }),
      problem(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { counted: RECOUNT } }),
      json(200, { counted: { [V1]: 1 }, complete: false }),
    ]);
    const u = userEvent.setup();
    await screen.findByRole("table", { name: "피킹 품목" });
    await scan(u, "SKU-1");
    await waitFor(() => expect(counts("빨강 / S")).toEqual(["3", "1"]));
    await scan(u, "SKU-1");
    expect(await screen.findByRole("alert")).toHaveTextContent(RECOUNT);
    expect(counts("빨강 / S")).toEqual(["3", "0"]);
    await scan(u, "SKU-1");
    await waitFor(() => expect(posts).toHaveLength(3));
    expect(posts[2]!.counted).toEqual({});
  });
});
