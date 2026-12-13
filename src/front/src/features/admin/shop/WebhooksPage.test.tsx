import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { WebhooksPage } from "./WebhooksPage";

afterEach(() => vi.unstubAllGlobals());

const AT = "2026-12-12T03:04:05Z";
const U = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
const NO = (n: number) => `20261212-ACDEFGHJK${n}`;
const row = (n: number, over: Record<string, unknown> = {}) => ({
  id: U(n), pg: "toss", event_type: "PAYMENT_STATUS_CHANGED", order_no: NO(n), status: "done", outcome: "paid", created_at: AT,
  payload_head: `{"eventType":"PAYMENT_STATUS_CHANGED","n":${n}}`, payload_cut: false, ...over,
});

/** 목록 GET 은 쪽마다 answer 가 답한다. 요청한 page 를 모은다. */
function renderWebhooks(answer: (page: string | null) => Response) {
  const pages: (string | null)[] = [];
  mockApi((req) => {
    const page = new URL(req.url).searchParams.get("page");
    pages.push(page);
    return answer(page);
  });
  renderWithQuery(<WebhooksPage />, "/admin/shop/webhooks");
  return pages;
}

const item = async (orderNo: string) => within((await screen.findByText(orderNo)).closest("li")!);
const RECEIVED = "처리되지 않았습니다 — 결제 목록에서 PG 결과로 반영하세요";
const FAILED = "다시 시도해도 처리하지 못했습니다 — 결제 목록에서 PG 결과로 반영하세요";

describe("웹훅 이력(A-603)", () => {
  it("P3E_13_received_와_failed_안내", async () => {
    renderWebhooks(() =>
      json(200, { page: 0, has_next: false, items: [row(1, { status: "received", outcome: null }), row(2, { status: "failed", outcome: "unknown" }), row(3)] }),
    );
    expect(await screen.findByRole("heading", { level: 2, name: "웹훅 이력" })).toHaveFocus();
    expect((await item(NO(1))).getByText(RECEIVED)).toBeInTheDocument();
    expect((await item(NO(2))).getByText(FAILED)).toBeInTheDocument();
    const done = await item(NO(3));
    expect(done.queryByText(RECEIVED)).toBeNull();
    expect(done.queryByText(FAILED)).toBeNull();
    // 상태·결과 낱말과 종류·PG 는 글자 그대로
    expect((await item(NO(2))).getByText("failed · unknown")).toBeInTheDocument();
    expect(done.getByText("toss · PAYMENT_STATUS_CHANGED")).toBeInTheDocument();
  });

  it("P3E_13_원문은_글자이고_태그가_그려지지_않는다", async () => {
    const payload = `{"x":"<img src=x onerror=\\"alert(1)\\"><b>굵게</b>"}`;
    renderWebhooks(() => json(200, { page: 0, has_next: false, items: [row(1, { payload_head: payload })] }));
    const pre = (await item(NO(1))).getByText(payload);
    expect(pre.tagName).toBe("PRE");
    expect(pre.textContent).toBe(payload);
    expect(document.querySelector("img")).toBeNull();
    expect(document.querySelector("b")).toBeNull();
  });

  it("P3E_13_잘림_표지와_다음_쪽", async () => {
    const pages = renderWebhooks((page) =>
      page === "1"
        ? json(200, { page: 1, has_next: false, items: [row(2)] })
        : json(200, { page: 0, has_next: true, items: [row(1, { payload_cut: true })] }),
    );
    expect((await item(NO(1))).getByText("앞 4,096자")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "이전 쪽" })).toBeNull();
    const u = userEvent.setup();
    await u.click(screen.getByRole("button", { name: "다음 쪽" }));
    expect((await item(NO(2))).queryByText("앞 4,096자")).toBeNull();
    expect(screen.queryByRole("button", { name: "다음 쪽" })).toBeNull();
    await u.click(screen.getByRole("button", { name: "이전 쪽" }));
    await screen.findByText(NO(1));
    await waitFor(() => expect(pages).toEqual(["0", "1", "0"]));
  });

  it("빈_쪽이면_받은_웹훅이_없다는_문구", async () => {
    renderWebhooks(() => json(200, { page: 0, has_next: false, items: [] }));
    expect(await screen.findByText("받은 웹훅이 없습니다")).toBeInTheDocument();
  });

  it("P3F_18_기간을_고르면_요청에_싣고_0쪽부터", async () => {
    const urls: URL[] = [];
    mockApi((req) => {
      const url = new URL(req.url);
      urls.push(url);
      return json(200, { page: Number(url.searchParams.get("page")), has_next: true, items: [row(1)] });
    });
    renderWithQuery(<WebhooksPage />, "/admin/shop/webhooks");
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "다음 쪽" }));
    await waitFor(() => expect(urls.map((x) => x.searchParams.get("page"))).toEqual(["0", "1"]));
    expect(Object.fromEntries(urls[0].searchParams)).toEqual({ page: "0" });
    fireEvent.change(screen.getByLabelText("시작일"), { target: { value: "2026-12-01" } });
    fireEvent.change(screen.getByLabelText("종료일"), { target: { value: "2026-12-13" } });
    await u.click(screen.getByRole("button", { name: "조회" }));
    await waitFor(() => expect(Object.fromEntries(urls.at(-1)!.searchParams)).toEqual({ page: "0", from: "2026-12-01", to: "2026-12-13" }));
  });
});
