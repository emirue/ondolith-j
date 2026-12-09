import { screen, within } from "@testing-library/react";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { BoardsPage } from "./BoardsPage";

afterEach(() => vi.unstubAllGlobals());

const A = "00000000-0000-4000-8000-0000000000b1";
const B = "00000000-0000-4000-8000-0000000000b2";
const LIST = {
  items: [
    { id: A, name: "자유", slug: "free", grant_count: 6, post_count: 3 },
    { id: B, name: "비밀 창고", slug: "vault", grant_count: 0, post_count: 0 },
  ],
};

/** /api/me 는 can 으로 고정, 목록 요청에는 respond 가 답한다. */
function renderBoards(can: Record<string, boolean> = {}, respond: () => Response = () => json(200, LIST)) {
  mockApi((req) => (new URL(req.url).pathname === "/api/me" ? json(200, { user: { id: "u1", email: "op@ondolith.test" }, can }) : respond()));
  renderWithQuery(
    <Routes>
      <Route path="/admin/boards" element={<BoardsPage />} />
    </Routes>,
    "/admin/boards",
  );
}

const rows = async () => within(await screen.findByRole("table", { name: "게시판 목록" })).getAllByRole("row").slice(1);

describe("게시판 목록(A-304)", () => {
  it("P2A_19_부여_없는_게시판은_부여_없음_관리자만_봅니다를_글자로_보인다", async () => {
    renderBoards();
    const [, vault] = await rows();
    expect(within(vault!).getAllByRole("cell")[3]).toHaveTextContent(/^부여 없음 — 관리자만 봅니다$/);
  });

  it("목록은_이름_링크_주소_글_수_부여_행_수", async () => {
    renderBoards();
    expect(screen.getByRole("heading", { name: "게시판" })).toBeInTheDocument();
    const table = await screen.findByRole("table", { name: "게시판 목록" });
    expect(within(table).getAllByRole("columnheader").map((th) => th.textContent)).toEqual(["이름", "주소", "글", "부여"]);
    const [free] = await rows();
    const cells = within(free!).getAllByRole("cell");
    expect(within(cells[0]!).getByRole("link", { name: "자유" })).toHaveAttribute("href", `/admin/boards/${A}`);
    expect(cells.map((c) => c.textContent)).toEqual(["자유", "/board/free", "3", "6"]);
  });

  it("board_manage_가_있을_때만_새_게시판_링크", async () => {
    renderBoards({ "board.view": true, "board.manage": true });
    expect(await screen.findByRole("link", { name: "새 게시판" })).toHaveAttribute("href", "/admin/boards/new");
  });

  it("board_manage_가_없으면_새_게시판_링크가_없다", async () => {
    renderBoards({ "board.view": true });
    await rows();
    // can 이 실린 뒤에 본다(오기 전에도 링크가 없어 헛통과한다)
    await vi.waitFor(() => expect(vi.mocked(fetch).mock.calls.some(([r]) => new URL((r as Request).url).pathname === "/api/me")).toBe(true));
    await new Promise((r) => setTimeout(r, 0));
    expect(screen.queryByRole("link", { name: "새 게시판" })).toBeNull();
  });

  it("실패하면_게시판_목록을_불러오지_못했습니다", async () => {
    renderBoards({}, () => json(500, { status: 500 }));
    expect(await screen.findByRole("alert")).toHaveTextContent("게시판 목록을 불러오지 못했습니다");
  });
});
