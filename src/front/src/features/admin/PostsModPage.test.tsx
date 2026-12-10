import { useQueryClient } from "@tanstack/react-query";
import { act, cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { PostsModPage } from "./PostsModPage";

afterEach(() => {
  vi.unstubAllGlobals();
  cleanup();
});

const B1 = "b0000000-0000-4000-8000-000000000001";
const B2 = "b0000000-0000-4000-8000-000000000002";
const B9 = "b0000000-0000-4000-8000-000000000009";
const A = "a0000000-0000-4000-8000-00000000000a";
const B = "a0000000-0000-4000-8000-00000000000b";
const C = "a0000000-0000-4000-8000-00000000000c";
const AT = "2026-12-01T01:02:03Z";
const BOARDS = [{ id: B1, name: "공지 게시판" }, { id: B2, name: "자유" }];

const item = (id: string, over: Record<string, unknown> = {}) => ({
  id, board_id: B1, title: "글 제목", author_name: "작성자", status: "published", pinned: false, secret: false, created_at: AT, ...over,
});
const ITEMS = [
  item(A, { title: "첫째", author_name: "가", pinned: true }),
  item(B, { board_id: B2, title: "둘째", author_name: null, status: "hidden", secret: true }),
  // 응답 boards 에 없는 게시판(그사이 범위가 바뀜) — 게시판 이름 칸은 비운다
  item(C, { board_id: B9, title: "셋째" }),
];

const problem = (status: number, body: unknown) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });
const NO_CONTENT = () => new Response(null, { status: 204 });

let client!: ReturnType<typeof useQueryClient>;
function Probe() {
  client = useQueryClient();
  return null;
}

function renderMod({
  list = (_q: URLSearchParams): Response => json(200, { boards: BOARDS, items: ITEMS, next: null }),
  post = (): Response => NO_CONTENT(),
} = {}) {
  const sent: unknown[] = [];
  const queries: string[] = [];
  mockApi(async (req) => {
    const url = new URL(req.url);
    if (req.method === "GET" && url.pathname === "/api/admin/posts") {
      queries.push(url.search);
      return list(url.searchParams);
    }
    if (req.method === "POST" && url.pathname === "/api/admin/posts/action") {
      sent.push(JSON.parse(await req.text()));
      return post();
    }
    return json(404, { status: 404, detail: "x" });
  });
  renderWithQuery(<><Probe /><PostsModPage /></>, "/admin/posts", { notice: true });
  return { sent, queries };
}

const box = (title: string) => screen.getByRole("checkbox", { name: `${title} 글 고르기` });
const row = (title: string) => box(title).closest("li")!;
const reread = () => act(() => client.invalidateQueries({ queryKey: ["admin", "posts"] }));

describe("글 관리(A-307)", () => {
  it("목록은_게시판_이름_제목_글쓴이_상태_공지_비밀글을_글자로_그린다", async () => {
    renderMod({ list: () => json(200, { boards: BOARDS, items: [item(A, { title: "<b>x</b>", author_name: "<i>가</i>", pinned: true }), ...ITEMS.slice(1)], next: null }) });
    expect(await screen.findByRole("heading", { level: 2, name: "글 관리" })).toBeInTheDocument();
    const select = await screen.findByRole("combobox", { name: "게시판" });
    expect([...within(select).getAllByRole("option")].map((o) => [o.getAttribute("value"), o.textContent])).toEqual([["", "모든 게시판"], [B1, "공지 게시판"], [B2, "자유"]]);
    const a = await waitFor(() => row("<b>x</b>"));
    expect(within(a).getByText("<b>x</b>")).toBeInTheDocument();
    expect(a.querySelector("b, i")).toBeNull();
    expect(a).toHaveTextContent("공지 게시판");
    expect(a).toHaveTextContent("<i>가</i>");
    expect(a).toHaveTextContent("게시됨");
    expect(within(a).getByText("공지")).toBeInTheDocument();
    expect(a).not.toHaveTextContent("비밀글");
    expect(a).toHaveTextContent(new Date(AT).toLocaleString());
    const b = row("둘째");
    expect(b).toHaveTextContent("자유");
    expect(b).toHaveTextContent("이름 없음");
    expect(b).toHaveTextContent("숨김");
    expect(b).toHaveTextContent("비밀글");
    expect(b).not.toHaveTextContent(/공지|게시됨/);
    const c = row("셋째");
    expect(c).not.toHaveTextContent(/공지 게시판|자유/);
    // 고르기 전에는 동작 단추가 없다 — 빈 ids 를 보내지 않는다
    for (const name of ["숨기기", "보이기", "고정", "고정 풀기", "옮기기", "삭제"]) expect(screen.queryByRole("button", { name })).toBeNull();
  });

  it("게시판을_고르면_board_로_다시_읽고_다음은_next_를_이전은_앞_커서를_보낸다", async () => {
    const { queries } = renderMod({
      list: (q) => json(200, { boards: BOARDS, items: q.get("before") === B ? [ITEMS[2]] : ITEMS.slice(0, 2), next: q.get("before") === B ? null : B }),
    });
    const u = userEvent.setup();
    await waitFor(() => row("첫째"));
    expect(queries).toEqual([""]);
    expect(screen.queryByRole("button", { name: "이전" })).toBeNull();
    await u.click(box("첫째"));
    await u.click(screen.getByRole("button", { name: "다음" }));
    await waitFor(() => row("셋째"));
    expect(new URLSearchParams(queries.at(-1)).get("before")).toBe(B);
    // 쪽을 넘기면 고름을 비우고, 끝 쪽에는 「다음」이 없다
    expect(screen.queryByRole("button", { name: "숨기기" })).toBeNull();
    expect(screen.queryByRole("button", { name: "다음" })).toBeNull();
    await u.click(screen.getByRole("button", { name: "이전" }));
    await waitFor(() => row("첫째"));
    expect(queries.at(-1)).toBe("");
    await u.click(screen.getByRole("button", { name: "다음" }));
    await waitFor(() => row("셋째"));
    // 게시판을 바꾸면 첫 쪽부터 그 게시판만
    await u.selectOptions(screen.getByRole("combobox", { name: "게시판" }), B2);
    await waitFor(() => expect(new URLSearchParams(queries.at(-1)).get("board")).toBe(B2));
    expect(new URLSearchParams(queries.at(-1)).has("before")).toBe(false);
    await waitFor(() => row("첫째"));
    await u.click(screen.getByRole("button", { name: "다음" }));
    await waitFor(() => expect(Object.fromEntries(new URLSearchParams(queries.at(-1)))).toEqual({ board: B2, before: B }));
  });

  it("고른_글에_숨기기_보이기_고정_고정_풀기를_보내고_다시_읽는다", async () => {
    const { sent, queries } = renderMod();
    const u = userEvent.setup();
    await waitFor(() => row("첫째"));
    const cases = [["숨기기", "hide", "글을 숨겼습니다"], ["보이기", "show", "글을 보이게 했습니다"], ["고정", "pin", "글을 고정했습니다"], ["고정 풀기", "unpin", "고정을 풀었습니다"]] as const;
    for (const [i, [label, action, notice]] of cases.entries()) {
      await u.click(box("첫째"));
      await u.click(box("둘째"));
      // 옮길 게시판을 골라 두어도 다른 동작에는 실리지 않는다
      await u.selectOptions(screen.getByRole("combobox", { name: "옮길 게시판" }), B2);
      await u.click(screen.getByRole("button", { name: label }));
      await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent(notice));
      expect(sent.at(-1), label).toEqual({ ids: [A, B], action });
      await waitFor(() => expect(queries).toHaveLength(i + 2));
      expect(box("첫째")).not.toBeChecked();
      expect(screen.queryByRole("button", { name: label })).toBeNull();
      expect(screen.getByRole("heading", { level: 2, name: "글 관리" })).toHaveFocus();
    }
    expect(sent).toHaveLength(4);
  });

  it("옮기기는_옮길_게시판을_고른_뒤에만_보내고_target_board_id_는_응답의_boards_에서만", async () => {
    let boards = BOARDS;
    const { sent, queries } = renderMod({ list: () => json(200, { boards, items: ITEMS, next: null }) });
    const u = userEvent.setup();
    await waitFor(() => row("첫째"));
    await u.click(box("첫째"));
    const target = screen.getByRole("combobox", { name: "옮길 게시판" });
    // 옮길 게시판은 응답 boards 만
    expect([...within(target).getAllByRole("option")].map((o) => o.getAttribute("value"))).toEqual(["", B1, B2]);
    expect(screen.queryByRole("button", { name: "옮기기" })).toBeNull();
    await u.selectOptions(target, B2);
    await u.click(screen.getByRole("button", { name: "옮기기" }));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("글을 옮겼습니다"));
    expect(sent).toEqual([{ ids: [A], action: "move", target_board_id: B2 }]);
    await waitFor(() => expect(queries).toHaveLength(2));
    // 다시 읽은 boards 에서 고른 게시판이 빠지면(그사이 범위가 바뀜) 보낼 수 없다
    await u.click(box("첫째"));
    expect(screen.getByRole("combobox", { name: "옮길 게시판" })).toHaveValue("");
    await u.selectOptions(screen.getByRole("combobox", { name: "옮길 게시판" }), B2);
    expect(screen.getByRole("button", { name: "옮기기" })).toBeInTheDocument();
    boards = [BOARDS[0]!];
    await reread();
    await waitFor(() => expect(screen.queryByRole("button", { name: "옮기기" })).toBeNull());
    expect(screen.getByRole("combobox", { name: "옮길 게시판" })).toHaveValue("");
    expect(sent).toHaveLength(1);
  });

  it("삭제는_묻고_보낸다", async () => {
    const { sent, queries } = renderMod();
    const u = userEvent.setup();
    await waitFor(() => row("첫째"));
    await u.click(box("첫째"));
    await u.click(box("둘째"));
    await u.click(screen.getByRole("button", { name: "삭제" }));
    const dialog = await screen.findByRole("alertdialog", { name: "글을 지울까요?" });
    expect(dialog).toHaveAccessibleDescription("고른 글 2개와 그 댓글·첨부 파일이 함께 지워집니다");
    // 묻기 전에는 보내지 않는다
    expect(sent).toEqual([]);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("글을 지웠습니다"));
    expect(sent).toEqual([{ ids: [A, B], action: "delete" }]);
    await waitFor(() => expect(queries).toHaveLength(2));
    expect(screen.queryByRole("button", { name: "삭제" })).toBeNull();
  });

  // Review Focus 8(2-D A-308 화면 교훈): 고른 뒤 다시 읽은 목록에서 줄이 빠지면 화면에 없는 글이 함께 조정되지 않는다
  it("다시_읽은_목록에서_빠진_글은_동작에_실리지_않는다", async () => {
    let reads = 0;
    const { sent } = renderMod({
      list: () => json(200, { boards: BOARDS, items: reads++ === 0 ? ITEMS : ITEMS.slice(1), next: null }),
    });
    const u = userEvent.setup();
    await waitFor(() => row("첫째"));
    await u.click(box("첫째"));
    await u.click(box("둘째"));
    await reread();
    await waitFor(() => expect(screen.queryByRole("checkbox", { name: "첫째 글 고르기" })).toBeNull());
    await u.click(screen.getByRole("button", { name: "삭제" }));
    const dialog = await screen.findByRole("alertdialog", { name: "글을 지울까요?" });
    expect(dialog).toHaveAccessibleDescription("고른 글 1개와 그 댓글·첨부 파일이 함께 지워집니다");
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(sent[0]).toEqual({ ids: [B], action: "delete" });
  });

  it("동작의_403_404_는_서버_detail_알림", async () => {
    for (const [status, detail] of [[403, "권한이 없습니다"], [404, "글을 찾을 수 없습니다"], [404, "게시판을 찾을 수 없습니다"]] as const) {
      cleanup();
      vi.unstubAllGlobals();
      renderMod({ post: () => problem(status, { status, detail }) });
      const u = userEvent.setup();
      await waitFor(() => row("첫째"));
      await u.click(box("첫째"));
      await u.click(screen.getByRole("button", { name: "숨기기" }));
      expect(await screen.findByRole("alert"), detail).toHaveTextContent(detail);
      expect(box("첫째")).toBeChecked();
    }
  });

  it("불러오기_403_은_권한이_없습니다", async () => {
    renderMod({ list: () => problem(403, { status: 403, detail: "권한이 없습니다" }) });
    expect(await screen.findByText("권한이 없습니다")).toBeInTheDocument();
    expect(screen.queryByRole("combobox")).toBeNull();
  });

  // 2-A2 CI 교훈: Linux 글꼴의 320px 에서 넘치지 않게
  it("줄과_단추는_줄바꿈된다", async () => {
    renderMod({ list: () => json(200, { boards: BOARDS, items: ITEMS, next: B }) });
    const u = userEvent.setup();
    const a = await waitFor(() => row("첫째"));
    expect(a).toHaveClass("flex", "flex-wrap");
    expect(within(a).getByText("첫째")).toHaveClass("min-w-0", "[overflow-wrap:anywhere]");
    expect(within(a).getByText("가")).toHaveClass("min-w-0", "[overflow-wrap:anywhere]");
    expect(within(a).getByText("공지 게시판")).toHaveClass("min-w-0", "[overflow-wrap:anywhere]");
    expect(screen.getByRole("combobox", { name: "게시판" })).toHaveClass("w-full", "max-w-full");
    expect(screen.getByRole("button", { name: "다음" }).parentElement).toHaveClass("flex", "flex-wrap");
    await u.click(box("첫째"));
    expect(screen.getByRole("button", { name: "숨기기" }).parentElement).toHaveClass("flex", "flex-wrap");
    expect(screen.getByRole("combobox", { name: "옮길 게시판" })).toHaveClass("max-w-full");
    expect(screen.getByRole("combobox", { name: "옮길 게시판" }).parentElement).toHaveClass("flex", "flex-wrap");
  });

  it("공개_글_링크가_없다", async () => {
    // 응답에 슬러그가 없고, 숨긴 글은 공개 경로에서 404 다(해석 18 — A-309 와 같은 이유)
    renderMod();
    await waitFor(() => row("첫째"));
    expect(screen.queryAllByRole("link")).toEqual([]);
  });
});
