import { cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { readFileSync } from "node:fs";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { AttachmentsModPage } from "./AttachmentsModPage";

afterEach(() => {
  vi.unstubAllGlobals();
  cleanup();
});

const B1 = "b0000000-0000-4000-8000-000000000001";
const B2 = "b0000000-0000-4000-8000-000000000002";
const A = "d0000000-0000-4000-8000-00000000000a";
const B = "d0000000-0000-4000-8000-00000000000b";
const C = "d0000000-0000-4000-8000-00000000000c";
const P = "a0000000-0000-4000-8000-000000000001";
const AT = "2026-12-01T01:02:03Z";
const BOARDS = [{ id: B1, name: "공지" }, { id: B2, name: "자유" }];

const item = (id: string, over: Record<string, unknown> = {}) => ({ id, post_id: P, post_title: "글 제목", name: "a.txt", size: 10, created_at: AT, ...over });
const ITEMS = [item(A, { post_title: "<b>x</b>", name: "<b>x</b>.txt", size: 1536 }), item(B, { name: "둘째.csv" })];

const problem = (status: number, body: unknown) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });
type Sent = { path: string; body: string };

function renderMod({
  list = (_q: URLSearchParams): Response => json(200, { boards: BOARDS, items: ITEMS, next: null }),
  post = (_path: string): Response => new Response(null, { status: 204 }),
} = {}) {
  const sent: Sent[] = [];
  const queries: string[] = [];
  mockApi(async (req) => {
    const url = new URL(req.url);
    if (url.pathname === "/api/me") return json(200, { can: { "post.moderate": true } });
    if (req.method === "GET" && url.pathname === "/api/admin/attachments") {
      queries.push(url.search);
      return list(url.searchParams);
    }
    sent.push({ path: url.pathname, body: await req.text() });
    return post(url.pathname);
  });
  renderWithQuery(<AttachmentsModPage />, "/admin/attachments", { notice: true });
  return { sent, queries };
}

const row = (name: string) => screen.getByText(name).closest("li")!;

describe("첨부 관리(A-309)", () => {
  it("목록은_게시판_고르기와_첨부_줄을_글자로_그린다", async () => {
    renderMod();
    expect(await screen.findByRole("heading", { name: "첨부 관리" })).toBeInTheDocument();
    const select = await screen.findByRole("combobox", { name: "게시판" });
    expect([...within(select).getAllByRole("option")].map((o) => [o.getAttribute("value"), o.textContent])).toEqual([["", "모든 게시판"], [B1, "공지"], [B2, "자유"]]);
    const a = await waitFor(() => row("<b>x</b>.txt"));
    expect(within(a).getByText("<b>x</b>")).toBeInTheDocument();
    expect(a.querySelector("b")).toBeNull();
    expect(a).toHaveTextContent("1.5 KB");
    expect(a).toHaveTextContent(new Date(AT).toLocaleString());
    expect(within(a).getByRole("button", { name: "삭제" })).toBeInTheDocument();
    expect(row("둘째.csv")).toHaveTextContent("10 B");
  });

  it("게시판을_고르면_board_로_다시_읽고_다음은_next_를_이전은_앞_커서를_보낸다", async () => {
    const { queries } = renderMod({
      list: (q) => json(200, { boards: BOARDS, items: q.get("before") === B ? [item(C, { name: "셋째.zip" })] : ITEMS, next: q.get("before") === B ? null : B }),
    });
    const u = userEvent.setup();
    await waitFor(() => row("둘째.csv"));
    expect(queries).toEqual([""]);
    expect(screen.queryByRole("button", { name: "이전" })).toBeNull();
    await u.click(screen.getByRole("button", { name: "다음" }));
    await waitFor(() => row("셋째.zip"));
    expect(new URLSearchParams(queries.at(-1)).get("before")).toBe(B);
    expect(screen.queryByRole("button", { name: "다음" })).toBeNull();
    await u.click(screen.getByRole("button", { name: "이전" }));
    await waitFor(() => row("둘째.csv"));
    expect(queries.at(-1)).toBe("");
    await u.click(screen.getByRole("button", { name: "다음" }));
    await waitFor(() => row("셋째.zip"));
    // 게시판을 바꾸면 첫 쪽부터 그 게시판만
    await u.selectOptions(screen.getByRole("combobox", { name: "게시판" }), B2);
    await waitFor(() => expect(new URLSearchParams(queries.at(-1)).get("board")).toBe(B2));
    expect(new URLSearchParams(queries.at(-1)).has("before")).toBe(false);
    await waitFor(() => row("둘째.csv"));
    await u.click(screen.getByRole("button", { name: "다음" }));
    await waitFor(() => expect(Object.fromEntries(new URLSearchParams(queries.at(-1)))).toEqual({ board: B2, before: B }));
  });

  it("삭제는_묻고_그_id_로_보내고_다시_읽는다", async () => {
    const { sent, queries } = renderMod();
    const u = userEvent.setup();
    const b = await waitFor(() => row("둘째.csv"));
    await u.click(within(b).getByRole("button", { name: "삭제" }));
    const dialog = await screen.findByRole("alertdialog", { name: "첨부를 지울까요?" });
    // 묻기 전에는 보내지 않는다
    expect(sent).toEqual([]);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("첨부를 지웠습니다"));
    expect(sent).toEqual([{ path: `/api/admin/attachments/${B}/delete`, body: "" }]);
    await waitFor(() => expect(queries).toHaveLength(2));
  });

  it("삭제의_403_404_는_서버_detail_알림", async () => {
    for (const [status, detail] of [[403, "권한이 없습니다"], [404, "첨부를 찾을 수 없습니다"]] as const) {
      cleanup();
      vi.unstubAllGlobals();
      renderMod({ post: () => problem(status, { status, detail }) });
      const u = userEvent.setup();
      const a = await waitFor(() => row("<b>x</b>.txt"));
      await u.click(within(a).getByRole("button", { name: "삭제" }));
      await u.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "확인" }));
      expect(await screen.findByRole("alert"), String(status)).toHaveTextContent(detail);
    }
  });

  it("줄과_단추는_줄바꿈된다", async () => {
    renderMod({ list: () => json(200, { boards: BOARDS, items: ITEMS, next: B }) });
    const a = await waitFor(() => row("<b>x</b>.txt"));
    expect(a).toHaveClass("flex", "flex-wrap");
    expect(within(a).getByText("<b>x</b>")).toHaveClass("min-w-0", "[overflow-wrap:anywhere]");
    expect(within(a).getByText("<b>x</b>.txt")).toHaveClass("min-w-0", "[overflow-wrap:anywhere]");
    expect(screen.getByRole("combobox", { name: "게시판" })).toHaveClass("w-full", "max-w-full");
    expect(screen.getByRole("button", { name: "다음" }).parentElement).toHaveClass("flex", "flex-wrap");
  });

  it("불러오기_403_은_권한이_없습니다", async () => {
    renderMod({ list: () => problem(403, { status: 403, detail: "권한이 없습니다" }) });
    expect(await screen.findByText("권한이 없습니다")).toBeInTheDocument();
    expect(screen.queryByRole("combobox")).toBeNull();
  });

  it("내려받기_링크가_없다", async () => {
    // 해석 21: 공개 내려받기는 공개 모드 술어라 숨긴 글의 첨부는 관리자에게도 404 다 — 링크를 두지 않는다
    renderMod();
    await waitFor(() => row("둘째.csv"));
    expect(screen.queryAllByRole("link")).toEqual([]);
    expect(readFileSync("src/features/admin/AttachmentsModPage.tsx", "utf-8")).not.toContain("/api/attachments/");
  });
});
