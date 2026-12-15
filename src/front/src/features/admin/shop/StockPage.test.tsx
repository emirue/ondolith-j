import { cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, LocationProbe, mockApi, renderWithQuery } from "@/test-api";
import { StockPage } from "./StockPage";

afterEach(() => vi.unstubAllGlobals());

const U = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
const P = U(100);
const [V1, V2] = [U(201), U(202)];
const MANAGER = { "product.view": true, "product.manage": true };
const OFFLINE = "응답을 받지 못했습니다. 재고 값으로 반영됐는지 확인하세요";
const CHANGED = "재고가 방금 바뀌었습니다. 다시 세어 실측을 넣으세요";
const HINT = (n: number) => `출고 대기 ${n}개 — 아직 보내지 않은 주문·교환 몫입니다. 선반에서 센 수에서 빼고 넣으세요`;

const row = (id: string, over: Record<string, unknown> = {}) => ({
  variant_id: id, product_id: P, product_name: "시험 상품", option_label: "빨강 / S", sku: "SKU-1", barcode: null, stock: 10, outbound: 0, visible: true, ...over,
});
const list = (over: Record<string, unknown> = {}) => ({ items: [row(V1)], page: 1, page_size: 50, has_next: false, exact: false, ...over });
const problem = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });

type Sent = { path: string; body: Record<string, unknown> };

/** 목록 GET 은 respond 가 답하고 urls 에 쌓인다. POST 는 post 가 답하고 sent 에 쌓인다(던지거나 거절하면 연결 실패). */
function renderStock({
  respond = (_u: URL): Response => json(200, list()),
  post = (_s: Sent): Response | Promise<Response> => json(200, { stock: 7 }),
  route = "/admin/shop/stock",
  can = MANAGER as Record<string, boolean>,
} = {}) {
  const urls: URL[] = [];
  const sent: Sent[] = [];
  mockApi(async (req) => {
    const url = new URL(req.url);
    if (url.pathname === "/api/me") return json(200, { can });
    if (req.method === "GET") {
      urls.push(url);
      return respond(url);
    }
    const s = { path: url.pathname, body: JSON.parse(await req.text()) };
    sent.push(s);
    return post(s);
  });
  renderWithQuery(
    <Routes>
      <Route path="/admin/shop/stock" element={<><StockPage /><LocationProbe /></>} />
    </Routes>,
    route,
    { notice: true },
  );
  return { urls, sent };
}

const table = async () => within(await screen.findByRole("table", { name: "재고 목록" }));
const rowOf = async (option: string) => within((await table()).getByText(option).closest("tr")!);
const settle = () => new Promise((r) => setTimeout(r, 30));

describe("재고(A-517·A-514·A-515)", () => {
  it("P3I_11_product_manage_없으면_행_폼이_없다", async () => {
    renderStock({ can: { "product.view": true } });
    const t = await table();
    await settle();
    expect(t.getAllByRole("columnheader").map((h) => h.textContent)).toEqual(["상품", "조합", "SKU", "바코드", "재고", "출고 대기", "공개"]);
    expect(t.getAllByRole("cell").map((c) => c.textContent)).toEqual(["시험 상품", "빨강 / S", "SKU-1", "", "10", "0", "공개"]);
    expect(screen.queryByRole("button", { name: "입고" })).toBeNull();
    expect(screen.queryByRole("button", { name: "조사 반영" })).toBeNull();
    expect(screen.queryByRole("spinbutton")).toBeNull();
    cleanup();
    vi.unstubAllGlobals();
    // 있으면 그린다 — 위 단언이 권한을 읽기 전에 헛통과하지 않았다
    renderStock();
    expect(await screen.findByRole("button", { name: "입고" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "조사 반영" })).toBeInTheDocument();
  });

  it("P3I_11_정확히_한_행이면_입고_칸에_포커스_입고_뒤_검색어가_비고_검색창에_포커스", async () => {
    const { urls, sent } = renderStock({
      route: "/admin/shop/stock?q=SKU-1",
      respond: (u) => json(200, u.searchParams.get("q") === "SKU-1" ? list({ exact: true }) : list({ items: [row(V1), row(V2, { option_label: "파랑 / S", sku: "SKU-2" })] })),
      post: () => json(200, { stock: 13 }),
    });
    const u = userEvent.setup();
    await waitFor(() => expect(screen.getByRole("spinbutton", { name: "시험 상품 빨강 / S 입고 수량" })).toHaveFocus());
    await u.keyboard("3{Enter}");
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(sent[0]).toEqual({ path: "/api/admin/shop/stock/receive", body: { variant_id: V1, quantity: 3 } });
    expect(await screen.findByTestId("notice")).toHaveTextContent("시험 상품 빨강 / S 입고 +3 → 현재 13개");
    await waitFor(() => expect(screen.getByTestId("location")).toHaveTextContent(/^\/admin\/shop\/stock$/));
    await waitFor(() => expect(screen.getByRole("searchbox", { name: "검색" })).toHaveFocus());
    expect(screen.getByRole("searchbox", { name: "검색" })).toHaveValue("");
    // 스캔 한 건 = 검색 GET · 입고 POST · 검색어를 비운 뒤 GET
    await waitFor(() => expect(urls.map((x) => x.searchParams.get("q"))).toEqual(["SKU-1", null]));
    await (await rowOf("파랑 / S")).findByText("SKU-2");
  });

  it("P3I_11_입고_조사_성공_문구에_상품_조합_수", async () => {
    const answers = [json(200, { stock: 12 }), json(200, { stock: 8 })];
    const { urls, sent } = renderStock({ route: "/admin/shop/stock?q=%EC%8B%9C%ED%97%98", post: () => answers.shift()! });
    const u = userEvent.setup();
    await u.type(await screen.findByRole("spinbutton", { name: "시험 상품 빨강 / S 입고 수량" }), "2");
    await u.click(screen.getByRole("button", { name: "입고" }));
    expect(await screen.findByTestId("notice")).toHaveTextContent(/^시험 상품 빨강 \/ S 입고 \+2 → 현재 12개$/);
    // 이름 검색이면 같은 목록을 다시 읽는다 — 검색어는 그대로다
    await waitFor(() => expect(urls.map((x) => x.searchParams.get("q"))).toEqual(["시험", "시험"]));
    expect(screen.getByRole("spinbutton", { name: "시험 상품 빨강 / S 입고 수량" })).toHaveValue(null);
    await u.type(screen.getByRole("spinbutton", { name: "시험 상품 빨강 / S 실측" }), "8");
    await u.type(screen.getByRole("textbox", { name: "시험 상품 빨강 / S 메모" }), "선반 B");
    await u.click(screen.getByRole("button", { name: "조사 반영" }));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent(/^시험 상품 빨강 \/ S 재고 조사 장부 10 · 실측 8 · 조정 -2$/));
    expect(sent.map((s) => s.path)).toEqual(["/api/admin/shop/stock/receive", "/api/admin/shop/stock/count"]);
    expect(sent[1]!.body).toEqual({ variant_id: V1, counted: 8, ledger: 10, memo: "선반 B" });
  });

  it("P3I_11_다시_읽기도_실패해도_반영_확인_경고는_그_조합을_다시_저장할_때까지_남는다", async () => {
    let down = false;
    const posts = [
      () => {
        down = true;
        return Promise.reject(new TypeError("Failed to fetch"));
      },
      () => json(200, { stock: 17 }),
    ];
    renderStock({
      route: "/admin/shop/stock?q=%EC%8B%9C%ED%97%98",
      respond: () => (down ? problem(503, { status: 503 }) : json(200, list())),
      post: () => posts.shift()!(),
    });
    const u = userEvent.setup();
    await u.type(await screen.findByRole("spinbutton", { name: "시험 상품 빨강 / S 입고 수량" }), "5");
    await u.click(screen.getByRole("button", { name: "입고" }));
    const warning = `시험 상품 빨강 / S: ${OFFLINE}`;
    // 망이 끊겨 다시 읽기도 실패한다 — 표는 사라져도 경고는 남는다
    expect(await screen.findByText("재고 목록을 불러오지 못했습니다")).toBeInTheDocument();
    expect(screen.getByText(warning)).toHaveAttribute("role", "alert");
    // 망이 돌아와 다시 검색해도 남는다 — 확인하라는 말을 못 본 채 같은 수를 또 넣지 않게
    down = false;
    await u.click(screen.getByRole("button", { name: "검색" }));
    await u.type(await screen.findByRole("spinbutton", { name: "시험 상품 빨강 / S 입고 수량" }), "7");
    expect(screen.getByText(warning)).toBeInTheDocument();
    await u.click(screen.getByRole("button", { name: "입고" }));
    await waitFor(() => expect(screen.queryByText(warning)).toBeNull());
  });

  it("P3I_11_제출_중에는_행_폼이_잠기고_응답을_못_받으면_그_조합_한_행을_다시_읽고_확인_문구", async () => {
    let fail!: (e: Error) => void;
    const { urls, sent } = renderStock({ route: "/admin/shop/stock?q=%EC%8B%9C%ED%97%98", post: () => new Promise<Response>((_, reject) => (fail = reject)) });
    const u = userEvent.setup();
    const quantity = await screen.findByRole("spinbutton", { name: "시험 상품 빨강 / S 입고 수량" });
    await u.type(quantity, "5");
    const receive = screen.getByRole("button", { name: "입고" });
    await u.click(receive);
    await u.click(receive);
    await waitFor(() => expect(sent).toHaveLength(1));
    for (const field of [quantity, screen.getByRole("spinbutton", { name: "시험 상품 빨강 / S 실측" }), screen.getByRole("textbox", { name: "시험 상품 빨강 / S 메모" }), receive, screen.getByRole("button", { name: "조사 반영" })]) {
      expect(field).toBeDisabled();
    }
    fail(new TypeError("Failed to fetch"));
    await waitFor(() => expect(urls.at(-1)?.searchParams.get("q")).toBe(V1));
    expect(urls.at(-1)?.searchParams.has("product")).toBe(false);
    expect(await screen.findByRole("alert")).toHaveTextContent(OFFLINE);
    expect(sent).toHaveLength(1);
    // 반영됐을 수 있는 수를 Enter 한 번에 다시 보내지 않게 칸이 빈다
    expect(screen.getByRole("spinbutton", { name: "시험 상품 빨강 / S 입고 수량" })).toHaveValue(null);
    cleanup();
    vi.unstubAllGlobals();
    // 5xx 도 같다. QR 로 찾은 주소(q = 조합 id)에서도 다시 읽는다
    const again = renderStock({ route: `/admin/shop/stock?q=${V1}`, respond: () => json(200, list({ exact: true })), post: () => problem(503, { status: 503, detail: "잠시 뒤 다시 시도하세요" }) });
    await u.type(await screen.findByRole("spinbutton", { name: "시험 상품 빨강 / S 입고 수량" }), "5");
    await u.click(screen.getByRole("button", { name: "입고" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(OFFLINE);
    await waitFor(() => expect(again.urls.map((x) => x.searchParams.get("q"))).toEqual([V1, V1]));
    expect(screen.getByRole("spinbutton", { name: "시험 상품 빨강 / S 입고 수량" })).toHaveValue(null);
  });

  it("P3I_11_조사_409_뒤_그_조합_한_행을_다시_읽어_장부가_바뀐다", async () => {
    const answers = [problem(409, { status: 409, detail: CHANGED }), json(200, { stock: 8 })];
    const { urls, sent } = renderStock({
      route: "/admin/shop/stock?q=%EC%8B%9C%ED%97%98",
      respond: (u) => json(200, u.searchParams.get("q") === V1 ? list({ exact: true, items: [row(V1, { stock: 9 })] }) : list()),
      post: () => answers.shift()!,
    });
    const u = userEvent.setup();
    const counted = await screen.findByRole("spinbutton", { name: "시험 상품 빨강 / S 실측" });
    await u.type(counted, "10");
    await u.click(screen.getByRole("button", { name: "조사 반영" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(CHANGED);
    await waitFor(() => expect(urls.at(-1)?.searchParams.get("q")).toBe(V1));
    await waitFor(async () => expect((await rowOf("빨강 / S")).getAllByRole("cell")[4]).toHaveTextContent(/^9$/));
    // 다시 읽은 한 행은 스캔 결과가 아니다 — 다시 센 실측을 치다 입고로 들어가지 않게 입고 칸으로 옮기지 않는다
    await settle();
    expect(screen.getByRole("spinbutton", { name: "시험 상품 빨강 / S 입고 수량" })).not.toHaveFocus();
    // 문구는 다시 읽은 뒤에도 남는다
    expect(screen.getByRole("alert")).toHaveTextContent(CHANGED);
    await u.clear(screen.getByRole("spinbutton", { name: "시험 상품 빨강 / S 실측" }));
    await u.type(screen.getByRole("spinbutton", { name: "시험 상품 빨강 / S 실측" }), "8");
    await u.click(screen.getByRole("button", { name: "조사 반영" }));
    await waitFor(() => expect(sent).toHaveLength(2));
    expect(sent.map((s) => s.body.ledger)).toEqual([10, 9]);
    expect(await screen.findByTestId("notice")).toHaveTextContent("시험 상품 빨강 / S 재고 조사 장부 9 · 실측 8 · 조정 -1");
  });

  it("P3I_12_출고_대기_칸과_n_이_있을_때만_조사_안내", async () => {
    renderStock({ respond: () => json(200, list({ items: [row(V1, { outbound: 3 }), row(V2, { option_label: "파랑 / S", sku: null, barcode: "880", outbound: 0, visible: false })] })) });
    const red = await rowOf("빨강 / S");
    const blue = await rowOf("파랑 / S");
    expect(red.getAllByRole("cell").slice(0, 7).map((c) => c.textContent)).toEqual(["시험 상품", "빨강 / S", "SKU-1", "", "10", "3", "공개"]);
    expect(blue.getAllByRole("cell").slice(0, 7).map((c) => c.textContent)).toEqual(["시험 상품", "파랑 / S", "", "880", "10", "0", "숨김"]);
    expect(await red.findByText(HINT(3))).toBeInTheDocument();
    expect(blue.queryByText(/출고 대기/)).toBeNull();
  });

  it("P3I_4_product_주소는_API_에_product_를_싣고_좁힘_안내와_전체_보기", async () => {
    const { urls } = renderStock({ route: `/admin/shop/stock?product=${P}` });
    await table();
    expect(urls[0]!.searchParams.get("product")).toBe(P);
    expect(screen.getByText("이 상품만 보는 중")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "전체 보기" })).toHaveAttribute("href", "/admin/shop/stock");
    const u = userEvent.setup();
    await u.type(screen.getByRole("searchbox", { name: "검색" }), "셔츠");
    await u.click(screen.getByRole("button", { name: "검색" }));
    // 검색은 좁힘을 잃지 않는다
    await waitFor(() => expect(urls.at(-1)?.searchParams.get("q")).toBe("셔츠"));
    expect(urls.at(-1)?.searchParams.get("product")).toBe(P);
    await u.click(screen.getByRole("link", { name: "전체 보기" }));
    await waitFor(() => expect(urls.at(-1)?.searchParams.has("product")).toBe(false));
    expect(screen.queryByText("이 상품만 보는 중")).toBeNull();
  });

  it("P3I_11_맞는_것이_없으면_일치하는_조합이_없습니다", async () => {
    renderStock({ route: "/admin/shop/stock?q=zz", respond: () => json(200, list({ items: [] })) });
    expect(await screen.findByText("일치하는 조합이 없습니다")).toBeInTheDocument();
    expect(screen.queryByRole("alert")).toBeNull();
  });
});
