import { useQuery } from "@tanstack/react-query";
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { api } from "@/shared/api/client";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { ProductOptions } from "./ProductOptions";

afterEach(() => vi.unstubAllGlobals());

const ID = "00000000-0000-4000-8000-000000000100";
const DETAIL = {
  id: ID, name: "시험 상품", slug: "p3a2-shirt", description: "", base_price: 12000, is_visible: false, category_ids: [], categories: [],
  options: [{ name: "색상", values: ["빨강", "파랑"] }], variants: [], images: [],
};
const CONFIRM = "옵션에서 뺀 값의 조합은 판매를 멈춥니다. 재고는 그 조합에 남습니다. 그룹 이름을 바꾸면 새 조합이 재고 0 으로 생깁니다.";

const problem = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });

/** 편집 화면처럼 상세 쿼리가 칸에 상품을 넘긴다 */
function Harness() {
  const q = useQuery({ queryKey: ["admin", "shop", "product", ID], queryFn: async () => (await api.GET("/api/admin/shop/products/{id}", { params: { path: { id: ID } } })).data! });
  return q.data ? <ProductOptions product={q.data} /> : null;
}

function renderOptions({ detail = DETAIL as Record<string, unknown>, can = { "product.view": true, "product.manage": true } as Record<string, boolean>, post = (): Response => new Response(null, { status: 204 }) } = {}) {
  const sent: unknown[] = [];
  let gets = 0;
  mockApi(async (req) => {
    const path = new URL(req.url).pathname;
    if (path === "/api/me") return json(200, { can });
    if (req.method === "GET") {
      gets += 1;
      return json(200, detail);
    }
    expect(path).toBe(`/api/admin/shop/products/${ID}/options`);
    sent.push(JSON.parse(await req.text()));
    return post();
  });
  renderWithQuery(<Harness />, `/admin/shop/products/${ID}`, { notice: true });
  return { sent, gets: () => gets };
}

/** 확인 대화를 거쳐 저장한다 */
async function save(u: ReturnType<typeof userEvent.setup>) {
  await u.click(await screen.findByRole("button", { name: "옵션 저장" }));
  const dialog = await screen.findByRole("alertdialog", { name: "옵션을 저장할까요?" });
  await u.click(within(dialog).getByRole("button", { name: "확인" }));
  return dialog;
}

describe("ProductOptions(A-503 옵션 칸)", () => {
  it("P3A2_22_그룹이_셋이면_더하기가_꺼지고_이유_글자", async () => {
    renderOptions({ detail: { ...DETAIL, options: [{ name: "색상", values: ["빨강"] }, { name: "사이즈", values: ["S"] }] } });
    const u = userEvent.setup();
    const add = await screen.findByRole("button", { name: "그룹 더하기" });
    await screen.findByRole("button", { name: "옵션 저장" });
    expect(add).toBeEnabled();
    expect(screen.queryByText("옵션 그룹은 3개까지입니다")).toBeNull();
    await u.click(add);
    expect(screen.getAllByRole("textbox", { name: /^그룹 \d 이름$/ })).toHaveLength(3);
    expect(add).toBeDisabled();
    expect(add).toHaveAccessibleDescription("옵션 그룹은 3개까지입니다");
  });

  it("P3A2_22_값은_줄_단위로_보낸다", async () => {
    const { sent } = renderOptions({ detail: { ...DETAIL, options: [] } });
    const u = userEvent.setup();
    await screen.findByRole("button", { name: "옵션 저장" });
    await u.click(screen.getByRole("button", { name: "그룹 더하기" }));
    await u.type(screen.getByRole("textbox", { name: "그룹 1 이름" }), "색상");
    await u.type(screen.getByRole("textbox", { name: "그룹 1 값(한 줄에 값 하나)" }), "빨강, 진한{Enter}파랑");
    await save(u);
    await waitFor(() => expect(sent).toHaveLength(1));
    // 쉼표로 가르지 않는다 — 값에 쉼표가 들 수 있다
    expect(sent[0]).toEqual({ options: [{ name: "색상", values: ["빨강, 진한", "파랑"] }] });
  });

  it("빈_줄과_앞뒤_공백은_값으로_보내지_않는다", async () => {
    const { sent } = renderOptions();
    const u = userEvent.setup();
    await screen.findByRole("button", { name: "옵션 저장" });
    const values = screen.getByRole("textbox", { name: "그룹 1 값(한 줄에 값 하나)" });
    expect(values).toHaveValue("빨강\n파랑");
    await u.clear(values);
    await u.type(values, "빨강{Enter}{Enter} 파랑 {Enter}");
    await save(u);
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(sent[0]).toEqual({ options: [{ name: "색상", values: ["빨강", "파랑"] }] });
  });

  it("그룹_빼기는_그_줄을_뺀다", async () => {
    const { sent } = renderOptions({ detail: { ...DETAIL, options: [{ name: "색상", values: ["빨강"] }, { name: "사이즈", values: ["S"] }] } });
    const u = userEvent.setup();
    await screen.findByRole("button", { name: "옵션 저장" });
    await u.click(screen.getByRole("button", { name: "그룹 1 빼기" }));
    expect(screen.getByRole("textbox", { name: "그룹 1 이름" })).toHaveValue("사이즈");
    await save(u);
    await waitFor(() => expect(sent).toEqual([{ options: [{ name: "사이즈", values: ["S"] }] }]));
  });

  it("저장은_확인_대화의_문장_뒤_보내고_errors_options_는_칸_위", async () => {
    const error = "조합이 500개를 넘습니다";
    const { sent, gets } = renderOptions({ post: () => problem(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { options: error } }) });
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "옵션 저장" }));
    const dialog = await screen.findByRole("alertdialog", { name: "옵션을 저장할까요?" });
    expect(dialog).toHaveTextContent(CONFIRM);
    expect(sent).toHaveLength(0);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(sent).toHaveLength(1));
    // 대화 안에서도 읽힌다 — 닫으면 칸 위에 남는다
    expect(await within(dialog).findByRole("alert")).toHaveTextContent(error);
    await u.click(within(dialog).getByRole("button", { name: "취소" }));
    const above = document.getElementById("options-error")!;
    expect(above).toHaveTextContent(error);
    expect(above.compareDocumentPosition(screen.getByRole("textbox", { name: "그룹 1 이름" })) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(gets()).toBe(1);
  });

  it("성공하면_상세를_다시_읽고_알림", async () => {
    const { gets } = renderOptions();
    const u = userEvent.setup();
    await save(u);
    await waitFor(() => expect(gets()).toBe(2));
    expect(screen.getByTestId("notice")).toHaveTextContent("옵션을 저장했습니다");
  });

  it("product_manage_가_없으면_입력이_꺼지고_저장_단추가_없다", async () => {
    renderOptions({ can: { "product.view": true } });
    const name = await screen.findByRole("textbox", { name: "그룹 1 이름" });
    await waitFor(() => expect(name).toBeDisabled());
    expect(screen.queryByRole("button", { name: "옵션 저장" })).toBeNull();
  });
});
