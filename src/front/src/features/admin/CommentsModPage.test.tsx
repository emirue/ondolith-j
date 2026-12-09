import { cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { CommentsModPage } from "./CommentsModPage";

afterEach(() => {
  vi.unstubAllGlobals();
  cleanup();
});

const B1 = "b0000000-0000-4000-8000-000000000001";
const B2 = "b0000000-0000-4000-8000-000000000002";
const A = "c0000000-0000-4000-8000-00000000000a";
const B = "c0000000-0000-4000-8000-00000000000b";
const T = "c0000000-0000-4000-8000-00000000000c";
const P = "a0000000-0000-4000-8000-000000000001";
const AT = "2026-12-01T01:02:03Z";
const BOARDS = [{ id: B1, name: "공지" }, { id: B2, name: "자유" }];

const item = (id: string, over: Record<string, unknown> = {}) => ({
  id, post_id: P, post_title: "글 제목", author_name: "작성자", body: "본문", created_at: AT, deleted: false, ...over,
});
const ITEMS = [
  item(A, { author_name: "가", body: "<script>alert(1)</script>" }),
  item(B, { author_name: "나", body: "둘째" }),
  // 툼스톤: 본문은 서버가 "" 다. 작성자는 보인다(분쟁 근거 — 해석 14)
  item(T, { author_name: "다", body: "", deleted: true }),
];

const problem = (status: number, body: unknown) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });
const NO_CONTENT = () => new Response(null, { status: 204 });
type Sent = { path: string; body: string };

function renderMod({
  list = (_q: URLSearchParams): Response => json(200, { boards: BOARDS, items: ITEMS, next: null }),
  post = (_path: string): Response => NO_CONTENT(),
} = {}) {
  const sent: Sent[] = [];
  const queries: string[] = [];
  mockApi(async (req) => {
    const url = new URL(req.url);
    if (url.pathname === "/api/me") return json(200, { can: { "comment.moderate": true } });
    if (req.method === "GET" && url.pathname === "/api/admin/comments") {
      queries.push(url.search);
      return list(url.searchParams);
    }
    sent.push({ path: url.pathname, body: await req.text() });
    return post(url.pathname);
  });
  renderWithQuery(<CommentsModPage />, "/admin/comments", { notice: true });
  return { sent, queries };
}

const row = (author: string) => screen.getByRole("checkbox", { name: `${author} 댓글 고르기` }).closest("li")!;

describe("댓글 관리(A-308)", () => {
  it("목록은_게시판_고르기와_댓글_줄을_글자로_그리고_툼스톤에는_수정이_없다", async () => {
    renderMod();
    expect(await screen.findByRole("heading", { name: "댓글 관리" })).toBeInTheDocument();
    const select = await screen.findByRole("combobox", { name: "게시판" });
    expect([...within(select).getAllByRole("option")].map((o) => [o.getAttribute("value"), o.textContent])).toEqual([["", "모든 게시판"], [B1, "공지"], [B2, "자유"]]);
    const a = await waitFor(() => row("가"));
    expect(within(a).getByText("<script>alert(1)</script>")).toBeInTheDocument();
    expect(a.querySelector("script")).toBeNull();
    expect(a).toHaveTextContent("글 제목");
    expect(a).toHaveTextContent(new Date(AT).toLocaleString());
    expect(within(a).getByRole("button", { name: "수정" })).toBeInTheDocument();
    const t = row("다");
    expect(t).toHaveTextContent("삭제됨");
    expect(within(t).queryByRole("button", { name: "수정" })).toBeNull();
    expect(screen.getAllByRole("button", { name: "수정" })).toHaveLength(2);
    // 고르기 전에는 「선택 삭제」가 없다 — 빈 ids 를 보내지 않는다
    expect(screen.queryByRole("button", { name: "선택 삭제" })).toBeNull();
  });

  it("게시판을_고르면_board_로_다시_읽고_다음은_next_를_이전은_앞_커서를_보낸다", async () => {
    const { queries } = renderMod({
      list: (q) => json(200, { boards: BOARDS, items: q.get("before") === B ? [item(T, { author_name: "다" })] : ITEMS.slice(0, 2), next: q.get("before") === B ? null : B }),
    });
    const u = userEvent.setup();
    await waitFor(() => row("가"));
    expect(queries).toEqual([""]);
    expect(screen.queryByRole("button", { name: "이전" })).toBeNull();
    await u.click(screen.getByRole("checkbox", { name: "가 댓글 고르기" }));
    await u.click(screen.getByRole("button", { name: "다음" }));
    await waitFor(() => row("다"));
    expect(new URLSearchParams(queries.at(-1)).get("before")).toBe(B);
    // 쪽을 넘기면 고름을 비우고, 끝 쪽에는 「다음」이 없다
    expect(screen.queryByRole("button", { name: "선택 삭제" })).toBeNull();
    expect(screen.queryByRole("button", { name: "다음" })).toBeNull();
    await u.click(screen.getByRole("button", { name: "이전" }));
    await waitFor(() => row("가"));
    expect(queries.at(-1)).toBe("");
    await u.click(screen.getByRole("button", { name: "다음" }));
    await waitFor(() => row("다"));
    // 게시판을 바꾸면 첫 쪽부터 그 게시판만
    await u.selectOptions(screen.getByRole("combobox", { name: "게시판" }), B2);
    await waitFor(() => expect(new URLSearchParams(queries.at(-1)).get("board")).toBe(B2));
    expect(new URLSearchParams(queries.at(-1)).has("before")).toBe(false);
    await waitFor(() => row("가"));
    await u.click(screen.getByRole("button", { name: "다음" }));
    await waitFor(() => expect(Object.fromEntries(new URLSearchParams(queries.at(-1)))).toEqual({ board: B2, before: B }));
  });

  it("선택_삭제는_묻고_ids_를_보내고_다시_읽는다", async () => {
    const { sent, queries } = renderMod();
    const u = userEvent.setup();
    await waitFor(() => row("가"));
    await u.click(screen.getByRole("checkbox", { name: "가 댓글 고르기" }));
    await u.click(screen.getByRole("checkbox", { name: "나 댓글 고르기" }));
    await u.click(screen.getByRole("button", { name: "선택 삭제" }));
    const dialog = await screen.findByRole("alertdialog", { name: "댓글을 지울까요?" });
    expect(dialog).toHaveAccessibleDescription("고른 댓글 2개를 지웁니다. 답글이 달린 댓글은 내용만 지워집니다");
    // 묻기 전에는 보내지 않는다
    expect(sent).toEqual([]);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("댓글을 지웠습니다"));
    expect(sent.map((s) => s.path)).toEqual(["/api/admin/comments/delete"]);
    expect(JSON.parse(sent[0]!.body)).toEqual({ ids: [A, B] });
    await waitFor(() => expect(queries).toHaveLength(2));
    expect(screen.queryByRole("button", { name: "선택 삭제" })).toBeNull();
    expect(screen.getByRole("checkbox", { name: "가 댓글 고르기" })).not.toBeChecked();
  });

  // 2-D 최종 검토: 고른 뒤 다시 읽은 목록에서 줄이 밀려 나가면(수정 뒤 재조회·쪽 이동 중 옛 줄) 화면에 없는 댓글이 함께 지워졌다
  it("고른_댓글이_다시_읽은_목록에_없으면_개수에도_전송에도_넣지_않는다", async () => {
    let reads = 0;
    const { sent } = renderMod({
      list: () => (reads++ === 0
        ? json(200, { boards: BOARDS, items: ITEMS, next: null })
        // 두 번째 읽기: 가(A)는 밀려 나갔다
        : json(200, { boards: BOARDS, items: [ITEMS[1], ITEMS[2]], next: null })),
    });
    const u = userEvent.setup();
    await waitFor(() => row("가"));
    await u.click(screen.getByRole("checkbox", { name: "가 댓글 고르기" }));
    await u.click(screen.getByRole("checkbox", { name: "나 댓글 고르기" }));
    // 나를 고쳐 저장하면 다시 읽는다
    await u.click(within(row("나")).getByRole("button", { name: "수정" }));
    const box = within(row("나")).getByRole("textbox", { name: "댓글 수정" });
    await u.clear(box);
    await u.type(box, "고친 본문");
    await u.click(within(row("나")).getByRole("button", { name: "저장" }));
    await waitFor(() => expect(screen.queryByRole("checkbox", { name: "가 댓글 고르기" })).toBeNull());
    await u.click(screen.getByRole("button", { name: "선택 삭제" }));
    const dialog = await screen.findByRole("alertdialog", { name: "댓글을 지울까요?" });
    expect(dialog).toHaveAccessibleDescription("고른 댓글 1개를 지웁니다. 답글이 달린 댓글은 내용만 지워집니다");
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(sent.map((x) => x.path)).toContain("/api/admin/comments/delete"));
    const del = sent.find((x) => x.path === "/api/admin/comments/delete")!;
    expect(JSON.parse(del.body)).toEqual({ ids: [B] });
  });

  it("삭제의_403_404_는_서버_detail_알림", async () => {
    for (const [status, detail] of [[403, "권한이 없습니다"], [404, "댓글을 찾을 수 없습니다"]] as const) {
      cleanup();
      vi.unstubAllGlobals();
      renderMod({ post: () => problem(status, { status, detail }) });
      const u = userEvent.setup();
      await waitFor(() => row("가"));
      await u.click(screen.getByRole("checkbox", { name: "가 댓글 고르기" }));
      await u.click(screen.getByRole("button", { name: "선택 삭제" }));
      await u.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "확인" }));
      expect(await screen.findByRole("alert"), String(status)).toHaveTextContent(detail);
      expect(screen.getByRole("checkbox", { name: "가 댓글 고르기" })).toBeChecked();
    }
  });

  it("수정은_그_자리_글상자로_body_를_보내고_422_는_칸_옆", async () => {
    let calls = 0;
    const { sent, queries } = renderMod({
      post: () => (calls++ === 0 ? problem(422, { status: 422, errors: { body: "필수입니다" } }) : NO_CONTENT()),
    });
    const u = userEvent.setup();
    await waitFor(() => row("나"));
    await u.click(within(row("나")).getByRole("button", { name: "수정" }));
    const box = within(row("나")).getByRole("textbox", { name: "댓글 수정" });
    expect(box).toHaveValue("둘째");
    await u.clear(box);
    await u.type(box, " ");
    await u.click(within(row("나")).getByRole("button", { name: "저장" }));
    await waitFor(() => expect(box).toHaveFocus());
    expect(box).toHaveAccessibleDescription("필수입니다");
    expect(box).toHaveAttribute("aria-invalid", "true");
    await u.clear(box);
    await u.type(box, "고친 본문");
    await u.click(within(row("나")).getByRole("button", { name: "저장" }));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("댓글을 고쳤습니다"));
    expect(sent.map((s) => [s.path, JSON.parse(s.body)])).toEqual([[`/api/admin/comments/${B}`, { body: " " }], [`/api/admin/comments/${B}`, { body: "고친 본문" }]]);
    expect(within(row("나")).queryByRole("textbox")).toBeNull();
    await waitFor(() => expect(queries).toHaveLength(2));
    // 취소는 보내지 않는다
    await u.click(within(row("가")).getByRole("button", { name: "수정" }));
    await u.click(within(row("가")).getByRole("button", { name: "취소" }));
    expect(within(row("가")).queryByRole("textbox")).toBeNull();
    expect(sent).toHaveLength(2);
  });

  // 2-A2 CI 교훈: Linux 글꼴의 320px 에서 넘치지 않게
  it("줄과_단추는_줄바꿈된다", async () => {
    renderMod({ list: () => json(200, { boards: BOARDS, items: ITEMS, next: B }) });
    const a = await waitFor(() => row("가"));
    expect(a).toHaveClass("flex", "flex-wrap");
    expect(within(a).getByText("<script>alert(1)</script>")).toHaveClass("whitespace-pre-wrap", "[overflow-wrap:anywhere]");
    expect(within(a).getByText("글 제목")).toHaveClass("min-w-0", "[overflow-wrap:anywhere]");
    expect(within(a).getByText("가")).toHaveClass("min-w-0", "[overflow-wrap:anywhere]");
    expect(screen.getByRole("combobox", { name: "게시판" })).toHaveClass("w-full", "max-w-full");
    expect(screen.getByRole("button", { name: "다음" }).parentElement).toHaveClass("flex", "flex-wrap");
  });

  it("불러오기_403_은_권한이_없습니다", async () => {
    renderMod({ list: () => problem(403, { status: 403, detail: "권한이 없습니다" }) });
    expect(await screen.findByText("권한이 없습니다")).toBeInTheDocument();
    expect(screen.queryByRole("combobox")).toBeNull();
  });
});
