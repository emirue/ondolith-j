import { useQuery } from "@tanstack/react-query";
import { cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { api } from "@/shared/api/client";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { label, ProductVariants } from "./ProductVariants";

afterEach(() => vi.unstubAllGlobals());

const U = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
const ID = U(100);
const [V1, V2, V3, V4] = [U(201), U(202), U(203), U(204)];
const GROUPS = [{ name: "색상", values: ["빨강", "파랑"] }, { name: "사이즈", values: ["S", "M"] }];
const variant = (id: string, option_values: Record<string, string>, over: Record<string, unknown> = {}) =>
  ({ id, option_values, sku: null, barcode: null, price_delta: 0, stock: 4, is_visible: true, in_options: true, ...over });
const DETAIL = {
  id: ID, name: "시험 상품", slug: "p3a2-shirt", description: "", base_price: 12000, is_visible: false, category_ids: [], categories: [], options: GROUPS, images: [],
  variants: [
    variant(V1, { 색상: "빨강", 사이즈: "S" }, { sku: "SKU-T1", stock: 0 }),
    variant(V2, { 색상: "빨강", 사이즈: "M" }, { price_delta: -2000 }),
    variant(V3, { 색상: "파랑", 사이즈: "S" }, { is_visible: false }),
    // 옵션에서 빠진 조합 — 키의 UTF-16 순(사이즈 < 색상)으로 잇는다
    variant(V4, { 색상: "초록", 사이즈: "S" }, { is_visible: false, in_options: false, stock: 2 }),
  ],
};
const OFFLINE = "저장했는지 확인하지 못했습니다. 다시 읽은 재고를 확인한 뒤 조정하세요";

const problem = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });

function Harness() {
  const q = useQuery({ queryKey: ["admin", "shop", "product", ID], queryFn: async () => (await api.GET("/api/admin/shop/products/{id}", { params: { path: { id: ID } } })).data! });
  return q.data ? <ProductVariants product={q.data} /> : null;
}

type Edit = Record<string, unknown>;

/** post 가 던지면 연결 실패다. 상세 GET 수는 gets() */
function renderVariants({ post = (): Response => new Response(null, { status: 204 }), can = { "product.view": true, "product.manage": true } as Record<string, boolean>, detail = DETAIL } = {}) {
  const sent: { variants: Edit[] }[] = [];
  let gets = 0;
  mockApi(async (req) => {
    const path = new URL(req.url).pathname;
    if (path === "/api/me") return json(200, { can });
    if (req.method === "GET") {
      gets += 1;
      return json(200, detail);
    }
    expect(path).toBe(`/api/admin/shop/products/${ID}/variants`);
    sent.push(JSON.parse(await req.text()));
    return post();
  });
  renderWithQuery(<Harness />, `/admin/shop/products/${ID}`, { notice: true });
  return { sent, gets: () => gets };
}

const adjust = (name: string) => screen.findByRole("textbox", { name: `${name} 재고 조정` });
const submit = async (u: ReturnType<typeof userEvent.setup>) => u.click(await screen.findByRole("button", { name: "조합 저장" }));

describe("ProductVariants(A-503 조합 표)", () => {
  it("label_은_옵션_순서이고_곱_밖은_키_정렬_순", () => {
    expect(label(GROUPS, { 사이즈: "S", 색상: "빨강" })).toBe("빨강 / S");
    expect(label(GROUPS, { 색상: "초록", 사이즈: "S" })).toBe("S / 초록");
    expect(label(GROUPS, {})).toBe("옵션 없음");
    expect(label([], {})).toBe("옵션 없음");
  });

  it("P3A2_22_바뀐_행만_보내고_재고_조정_3_은_stock_delta_3_이며_stock_키가_없다", async () => {
    const { sent } = renderVariants();
    const u = userEvent.setup();
    await screen.findByRole("button", { name: "조합 저장" });
    await u.type(await adjust("빨강 / S"), "3");
    await submit(u);
    await waitFor(() => expect(sent).toHaveLength(1));
    // 바뀌지 않은 칸도 통째로 싣는다 — 빠진 sku 는 서버에서 지움이다
    expect(sent[0]).toEqual({ variants: [{ id: V1, sku: "SKU-T1", barcode: "", price_delta: 0, hidden: false, stock_delta: 3 }] });
    expect(sent[0]!.variants[0]).not.toHaveProperty("stock");
  });

  it("가격_차액과_판매_중지만_바꾼_행은_stock_delta_가_없다", async () => {
    const { sent } = renderVariants();
    const u = userEvent.setup();
    await screen.findByRole("button", { name: "조합 저장" });
    const delta = screen.getByRole("textbox", { name: "빨강 / M 가격 차액" });
    expect(delta).toHaveValue("-2000");
    await u.clear(delta);
    await u.type(delta, "-1,000");
    await u.click(screen.getByRole("checkbox", { name: "파랑 / S 판매 중지" }));
    await submit(u);
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(sent[0]).toEqual({
      variants: [
        { id: V2, sku: "", barcode: "", price_delta: -1000, hidden: false },
        { id: V3, sku: "", barcode: "", price_delta: 0, hidden: false },
      ],
    });
  });

  it("P3A2_22_errors_variants_id_barcode_는_그_행_칸_옆", async () => {
    renderVariants({ post: () => problem(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { [`variants.${V2}.barcode`]: "64자 이하" } }) });
    const u = userEvent.setup();
    await screen.findByRole("button", { name: "조합 저장" });
    await u.type(screen.getByRole("textbox", { name: "빨강 / M 바코드" }), "8801234567890");
    await submit(u);
    const barcode = screen.getByRole("textbox", { name: "빨강 / M 바코드" });
    await waitFor(() => expect(barcode).toHaveAccessibleDescription("64자 이하"));
    expect(barcode).toHaveAttribute("aria-invalid", "true");
    expect(barcode.closest("tr")).toHaveTextContent("64자 이하");
    expect(barcode).toHaveFocus();
  });

  it("P3A2_22_옵션에서_빠진_조합은_details_안이고_판매_중지_칸이_꺼지며_라벨은_키_정렬_순", async () => {
    renderVariants();
    await screen.findByRole("button", { name: "조합 저장" });
    const main = within(screen.getByRole("table", { name: "조합" }));
    expect(main.getAllByRole("row").slice(1).map((r) => within(r).getAllByRole("cell")[0]!.textContent)).toEqual(["빨강 / S", "빨강 / M", "파랑 / S"]);
    const details = screen.getByText("옵션에서 빠진 조합(판매 중지)").closest("details")!;
    const dropped = within(details);
    expect(dropped.getByRole("table", { name: "옵션에서 빠진 조합" })).toBeInTheDocument();
    expect(dropped.getByRole("checkbox", { name: "S / 초록 판매 중지" })).toBeDisabled();
    expect(dropped.getByRole("checkbox", { name: "S / 초록 판매 중지" })).toBeChecked();
    expect(dropped.getByRole("textbox", { name: "S / 초록 재고 조정" })).toBeEnabled();
    expect(dropped.getByRole("textbox", { name: "S / 초록 SKU" })).toBeEnabled();
    expect(main.queryByText("S / 초록")).toBeNull();
  });

  it("조합_표는_서버가_뒤섞어_준_조합을_옵션_곱_차례로_그리고_빠진_조합은_서버_차례", async () => {
    // 한 옵션 저장이 만든 조합은 created_at 이 같고 id 가 무작위라 서버 차례는 곱 차례가 아니다
    const [V5, V6] = [U(205), U(206)];
    const dropped = { is_visible: false, in_options: false };
    renderVariants({
      detail: {
        ...DETAIL,
        variants: [
          variant(V5, { 색상: "파랑", 사이즈: "M" }),
          variant(V6, { 색상: "초록", 사이즈: "M" }, dropped),
          variant(V1, { 색상: "빨강", 사이즈: "S" }),
          variant(V3, { 색상: "파랑", 사이즈: "S" }),
          variant(V4, { 색상: "초록", 사이즈: "S" }, dropped),
          variant(V2, { 색상: "빨강", 사이즈: "M" }),
        ],
      },
    });
    await screen.findByRole("button", { name: "조합 저장" });
    const firsts = (name: string) => within(screen.getByRole("table", { name })).getAllByRole("row").slice(1).map((r) => within(r).getAllByRole("cell")[0]!.textContent);
    // 그룹 차례(색상 먼저), 그룹 안 값 차례(S 가 M 앞) — 라벨 글자 순(M 앞)이 아니다
    expect(firsts("조합")).toEqual(["빨강 / S", "빨강 / M", "파랑 / S", "파랑 / M"]);
    expect(firsts("옵션에서 빠진 조합")).toEqual(["M / 초록", "S / 초록"]);
  });

  it("조합_표_상자는_키보드로_닿는_region", async () => {
    renderVariants();
    const region = await screen.findByRole("region", { name: "조합 표" });
    expect(region).toHaveAttribute("tabindex", "0");
    expect(region).toContainElement(screen.getByRole("table", { name: "조합" }));
  });

  it("P3A2_22_연결_실패와_503_뒤에는_다시_읽고_조정_칸이_비며_확인하지_못했다는_알림", async () => {
    for (const post of [() => { throw new TypeError("Failed to fetch"); }, () => problem(503, { status: 503, detail: "잠시 뒤 다시 시도하세요" })]) {
      const { sent, gets } = renderVariants({ post });
      const u = userEvent.setup();
      await screen.findByRole("button", { name: "조합 저장" });
      await u.type(await adjust("빨강 / S"), "5");
      await submit(u);
      await waitFor(() => expect(sent).toHaveLength(1));
      expect(await screen.findByRole("alert")).toHaveTextContent(OFFLINE);
      expect(gets()).toBe(2);
      expect(await adjust("빨강 / S")).toHaveValue("");
      cleanup();
    }
  });

  it("P3A2_22_409_와_422_뒤에는_조정_칸이_남는다", async () => {
    const conflict = () => problem(409, { status: 409, detail: "이미 쓰이는 SKU 입니다", errors: { [`variants.${V1}.sku`]: "이미 쓰이는 SKU 입니다" } });
    const invalid = () => problem(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { [`variants.${V1}.stock_delta`]: "재고가 부족합니다. 현재 재고: 0" } });
    for (const [post, shown] of [[conflict, "이미 쓰이는 SKU 입니다"], [invalid, "재고가 부족합니다. 현재 재고: 0"]] as const) {
      const { sent, gets } = renderVariants({ post });
      const u = userEvent.setup();
      await screen.findByRole("button", { name: "조합 저장" });
      await u.type(await adjust("빨강 / S"), "-1");
      await submit(u);
      await waitFor(() => expect(sent).toHaveLength(1));
      expect(await screen.findByText(shown)).toBeInTheDocument();
      expect(gets()).toBe(1);
      expect(await adjust("빨강 / S")).toHaveValue("-1");
      cleanup();
    }
  });

  it("성공하면_다시_읽고_조정_칸이_비며_알림", async () => {
    const { gets } = renderVariants();
    const u = userEvent.setup();
    await screen.findByRole("button", { name: "조합 저장" });
    await u.type(await adjust("빨강 / M"), "2");
    await submit(u);
    await waitFor(() => expect(gets()).toBe(2));
    expect(await adjust("빨강 / M")).toHaveValue("");
    expect(screen.getByTestId("notice")).toHaveTextContent("조합을 저장했습니다");
  });

  it("단가는_기본가_더하기_차액이고_재고_0_판매_중이면_품절", async () => {
    renderVariants();
    const main = within(await screen.findByRole("table", { name: "조합" }));
    expect(main.getAllByRole("columnheader").map((h) => h.textContent)).toEqual(["조합", "SKU", "바코드", "가격 차액", "단가", "재고", "재고 조정", "판매 중지"]);
    const cells = (name: string) => within(main.getByText(name).closest("tr")!).getAllByRole("cell").map((c) => c.textContent);
    expect(cells("빨강 / M")[4]).toBe("10,000원");
    expect(cells("빨강 / M")[5]).toBe("4");
    expect(cells("빨강 / S")[5]).toBe("0 품절");
    // 판매 중지면 0 이어도 품절이 아니다
    expect(cells("파랑 / S")[5]).toBe("4");
  });

  it("재고_조정의_더하기_부호와_앞뒤_공백을_받는다", async () => {
    const { sent } = renderVariants();
    const u = userEvent.setup();
    await screen.findByRole("button", { name: "조합 저장" });
    await u.type(await adjust("빨강 / S"), "+5");
    await u.type(await adjust("빨강 / M"), " 5 ");
    await u.type(await adjust("파랑 / S"), "5개");
    await submit(u);
    const bad = await adjust("파랑 / S");
    await waitFor(() => expect(bad).toHaveAccessibleDescription("정수로 입력하세요"));
    expect(sent).toHaveLength(0);
    await u.clear(bad);
    await submit(u);
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(sent[0]!.variants.map((v) => [v.id, v.stock_delta])).toEqual([[V1, 5], [V2, 5]]);
  });

  it("product_manage_가_없으면_입력이_꺼지고_저장_단추가_없다", async () => {
    renderVariants({ can: { "product.view": true } });
    expect(await adjust("빨강 / S")).toBeDisabled();
    await waitFor(() => expect(screen.queryByRole("button", { name: "조합 저장" })).toBeNull());
  });
});
