import { cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { readFileSync } from "node:fs";
import path from "node:path";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { REAUTH_TYPE } from "@/shared/api/useSave";
import { json, LocationProbe, mockApi, renderWithQuery } from "@/test-api";
import { BoardEditPage } from "./BoardEditPage";

afterEach(() => vi.unstubAllGlobals());

const ID = "00000000-0000-4000-8000-0000000000b1";
const NEW_ID = "00000000-0000-4000-8000-0000000000b2";
const PASSWORD = "reauth-pass-fake-9";
const MANAGER = { "board.view": true, "board.manage": true };
const VIEWER = { "board.view": true };
const BOARD = { id: ID, name: "자유", slug: "free", skin: "default", per_page: 20, grant_count: 6, allow_secret: false, allow_comments: true, list_style: "list", allow_attachments: false, post_count: 3 };

const problem = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });
const NO_CONTENT = () => new Response(null, { status: 204 });

type Sent = { path: string; body: string };

/** GET 상세는 board(기본 BOARD)를 낸다. POST 는 post 가 답한다. 보낸 것은 sent 에 남는다. */
function renderEdit({
  can = MANAGER as Record<string, boolean>,
  board = BOARD,
  post = (_path: string): Response | Promise<Response> => NO_CONTENT(),
  route = `/admin/boards/${ID}`,
} = {}) {
  const sent: Sent[] = [];
  mockApi(async (req) => {
    const path = new URL(req.url).pathname;
    if (path === "/api/me") return json(200, { can });
    if (req.method === "GET") return json(200, board);
    sent.push({ path, body: await req.text() });
    return post(path);
  });
  renderWithQuery(
    <Routes>
      <Route path="/admin/boards/new" element={<BoardEditPage />} />
      <Route path="/admin/boards/:id" element={<BoardEditPage />} />
      <Route path="/admin/boards" element={<LocationProbe />} />
    </Routes>,
    route,
    { notice: true },
  );
  return sent;
}

/** 새 게시판 폼을 채운다(프리셋은 pick 이 있을 때만 고른다). */
async function fillNew(pick?: string) {
  const u = userEvent.setup();
  await u.type(await screen.findByLabelText("이름"), "공지");
  await u.type(screen.getByLabelText("주소"), "notice");
  await u.selectOptions(screen.getByLabelText("모양"), "wide");
  await u.clear(screen.getByLabelText("쪽당 글 수"));
  await u.type(screen.getByLabelText("쪽당 글 수"), "30");
  if (pick) await u.click(screen.getByRole("radio", { name: pick }));
  return u;
}

describe("게시판 만들기·편집(A-305)", () => {
  it("새로_만들기는_프리셋_라디오_셋과_설명이_있고_고른_값과_칸을_보내고_만든_게시판으로_간다", async () => {
    const sent = renderEdit({ route: "/admin/boards/new", post: () => json(201, { id: NEW_ID }) });
    expect(await screen.findByRole("heading", { name: "새 게시판" })).toBeInTheDocument();
    const group = screen.getByRole("group", { name: "권한 프리셋" });
    const radios = within(group).getAllByRole("radio");
    expect(radios.map((r) => r.getAttribute("value"))).toEqual(["public", "members", "private"]);
    expect(radios.every((r) => !(r as HTMLInputElement).checked)).toBe(true);
    expect(group).toHaveTextContent("누구나 읽고, 회원이 글·댓글을 씁니다");
    expect(group).toHaveTextContent("회원만 읽고 씁니다");
    expect(group).toHaveTextContent("편집자·운영자만 읽고 씁니다");
    const u = await fillNew("회원전용");
    await u.click(screen.getByRole("button", { name: "만들기" }));
    // 만든 게시판의 상세로 간다(상세 GET 이 BOARD 를 낸다)
    expect(await screen.findByRole("heading", { name: "게시판 편집" })).toBeInTheDocument();
    expect(sent).toHaveLength(1);
    expect(sent[0]!.path).toBe("/api/admin/boards");
    expect(JSON.parse(sent[0]!.body)).toEqual({ name: "공지", slug: "notice", skin: "wide", per_page: 30, allow_secret: false, allow_comments: true, list_style: "list", allow_attachments: false, preset: "members" });
    expect(screen.getByTestId("notice")).toHaveTextContent("게시판을 만들었습니다");
  });

  it("프리셋을_고르지_않으면_필수입니다이고_보내지_않는다", async () => {
    const sent = renderEdit({ route: "/admin/boards/new" });
    const u = await fillNew();
    await u.click(screen.getByRole("button", { name: "만들기" }));
    expect(await within(screen.getByRole("group", { name: "권한 프리셋" })).findByText("필수입니다")).toBeInTheDocument();
    expect(sent).toEqual([]);
  });

  it("서버_422_는_칸_옆_오류이고_초점은_첫_오류_칸", async () => {
    renderEdit({ route: "/admin/boards/new", post: () => problem(422, { status: 422, errors: { per_page: "정수로 입력하세요" } }) });
    const u = await fillNew("공개");
    await u.click(screen.getByRole("button", { name: "만들기" }));
    const field = screen.getByLabelText("쪽당 글 수");
    await waitFor(() => expect(field).toHaveFocus());
    expect(screen.getByText("정수로 입력하세요")).toHaveAttribute("id", field.getAttribute("aria-describedby"));
    expect(field).toHaveAttribute("aria-invalid", "true");
  });

  it("409_는_실패_알림_이미_사용_중인_주소입니다", async () => {
    renderEdit({ route: "/admin/boards/new", post: () => problem(409, { status: 409, detail: "이미 사용 중인 주소입니다" }) });
    const u = await fillNew("비공개");
    await u.click(screen.getByRole("button", { name: "만들기" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("이미 사용 중인 주소입니다");
  });

  it("편집은_프리셋이_없고_저장하면_POST_하나_204_알림", async () => {
    const sent = renderEdit();
    expect(await screen.findByRole("heading", { name: "게시판 편집" })).toBeInTheDocument();
    const name = await screen.findByLabelText("이름");
    await waitFor(() => expect(name).toHaveValue("자유"));
    expect(screen.queryByRole("group", { name: "권한 프리셋" })).toBeNull();
    const u = userEvent.setup();
    await u.clear(name);
    await u.type(name, "자유게시판");
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("게시판을 저장했습니다"));
    expect(sent).toHaveLength(1);
    expect(sent[0]!.path).toBe(`/api/admin/boards/${ID}`);
    expect(JSON.parse(sent[0]!.body)).toEqual({ name: "자유게시판", slug: "free", skin: "default", per_page: 20, allow_secret: false, allow_comments: true, list_style: "list", allow_attachments: false });
  });

  it("삭제는_글_수와_부여_행_수를_말하는_확인_대화상자이고_재인증_403_이면_비밀번호를_물은_뒤_지우고_목록으로", async () => {
    let calls = 0;
    const sent = renderEdit({
      post: (path) => {
        if (path === "/api/admin/reauth") return NO_CONTENT();
        if (calls++ === 0) return problem(403, { type: REAUTH_TYPE, status: 403, detail: "비밀번호를 다시 입력하세요" });
        return NO_CONTENT();
      },
    });
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "삭제" }));
    const dialog = await screen.findByRole("alertdialog", { name: "게시판을 지울까요?" });
    expect(dialog).toHaveTextContent("/board/free 게시판을 지웁니다. 글 3개와 범위 부여 6행이 함께 지워집니다. 이 주소를 가리키는 메뉴 항목은 남지만 공개 메뉴에서는 빠집니다");
    // 묻기 전에는 보내지 않는다(재인증 403 도 같은 대화상자를 열어 이것이 없으면 헛통과한다)
    expect(sent).toEqual([]);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await u.type(await screen.findByLabelText("관리자 비밀번호 재확인"), `${PASSWORD}{Enter}`);
    expect(await screen.findByTestId("location")).toHaveTextContent("/admin/boards");
    expect(sent.map((s) => s.path)).toEqual([`/api/admin/boards/${ID}/delete`, "/api/admin/reauth", `/api/admin/boards/${ID}/delete`]);
    expect(JSON.parse(sent[1]!.body)).toEqual({ password: PASSWORD });
    expect(screen.getByTestId("notice")).toHaveTextContent("게시판을 지웠습니다");
  });

  it("비밀글_허용_체크는_상세의_값으로_채워지고_바꾸면_보낸다", async () => {
    const sent = renderEdit({ board: { ...BOARD, allow_secret: true } });
    const box = await screen.findByRole("checkbox", { name: "비밀글 허용" });
    await waitFor(() => expect(box).toBeChecked());
    const u = userEvent.setup();
    await u.click(box);
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(JSON.parse(sent[0]!.body)).toEqual({ name: "자유", slug: "free", skin: "default", per_page: 20, allow_secret: false, allow_comments: true, list_style: "list", allow_attachments: false });
  });

  it("댓글_받기는_새_게시판에서_켜져_있고_끄면_false_를_보낸다", async () => {
    const sent = renderEdit({ route: "/admin/boards/new", post: () => json(201, { id: NEW_ID }) });
    const u = await fillNew("공개");
    const box = screen.getByRole("checkbox", { name: "댓글 받기" });
    expect(box).toBeChecked();
    await u.click(box);
    await u.click(screen.getByRole("button", { name: "만들기" }));
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(JSON.parse(sent[0]!.body)).toEqual({ name: "공지", slug: "notice", skin: "wide", per_page: 30, allow_secret: false, allow_comments: false, list_style: "list", allow_attachments: false, preset: "public" });
    cleanup();
    // 편집은 불러온 값, 읽기 전용은 「댓글 받기 아니요」
    renderEdit({ board: { ...BOARD, allow_comments: false } });
    await waitFor(() => expect(screen.getByRole("checkbox", { name: "댓글 받기" })).not.toBeChecked());
    cleanup();
    renderEdit({ can: VIEWER, board: { ...BOARD, allow_comments: false } });
    const dt = await screen.findByText("댓글 받기");
    expect(dt.nextElementSibling).toHaveTextContent("아니요");
  });

  it("목록_모양은_새_게시판에서_목록이고_갤러리를_고르면_gallery_를_보낸다", async () => {
    const sent = renderEdit({ route: "/admin/boards/new", post: () => json(201, { id: NEW_ID }) });
    const u = await fillNew("공개");
    const select = screen.getByLabelText("목록 모양");
    expect(select).toHaveValue("list");
    expect([...select.querySelectorAll("option")].map((o) => o.textContent)).toEqual(["목록", "갤러리"]);
    await u.selectOptions(select, "gallery");
    await u.click(screen.getByRole("button", { name: "만들기" }));
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(JSON.parse(sent[0]!.body)).toEqual({ name: "공지", slug: "notice", skin: "wide", per_page: 30, allow_secret: false, allow_comments: true, list_style: "gallery", allow_attachments: false, preset: "public" });
    cleanup();
    // 편집은 불러온 값, 읽기 전용은 「목록 모양 갤러리」
    renderEdit({ board: { ...BOARD, list_style: "gallery" } });
    await waitFor(() => expect(screen.getByLabelText("목록 모양")).toHaveValue("gallery"));
    cleanup();
    renderEdit({ can: VIEWER, board: { ...BOARD, list_style: "gallery" } });
    const dt = await screen.findByText("목록 모양");
    expect(dt.nextElementSibling).toHaveTextContent("갤러리");
  });

  it("파일_첨부_허용은_새_게시판에서_끔이고_켜면_true_를_보낸다", async () => {
    const sent = renderEdit({ route: "/admin/boards/new", post: () => json(201, { id: NEW_ID }) });
    const u = await fillNew("공개");
    const box = screen.getByRole("checkbox", { name: "파일 첨부 허용" });
    expect(box).not.toBeChecked();
    await u.click(box);
    await u.click(screen.getByRole("button", { name: "만들기" }));
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(JSON.parse(sent[0]!.body)).toEqual({ name: "공지", slug: "notice", skin: "wide", per_page: 30, allow_secret: false, allow_comments: true, list_style: "list", allow_attachments: true, preset: "public" });
    cleanup();
    // 편집은 불러온 값을 싣고 그대로 보낸다
    const edited = renderEdit({ board: { ...BOARD, allow_attachments: true } });
    await waitFor(() => expect(screen.getByRole("checkbox", { name: "파일 첨부 허용" })).toBeChecked());
    await userEvent.setup().click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(edited).toHaveLength(1));
    expect(JSON.parse(edited[0]!.body)).toMatchObject({ allow_attachments: true });
    cleanup();
    // 읽기 전용은 이웃 줄과 같은 「예」·「아니요」
    renderEdit({ can: VIEWER, board: { ...BOARD, allow_attachments: true } });
    expect((await screen.findByText("파일 첨부 허용")).nextElementSibling).toHaveTextContent("예");
    cleanup();
    renderEdit({ can: VIEWER });
    expect((await screen.findByText("파일 첨부 허용")).nextElementSibling).toHaveTextContent("아니요");
  });

  it("목록_모양_선택지는_서버_허용_값과_같다", async () => {
    // 서버 BoardsController.LIST_STYLES 가 정본이다(DB CHECK 와 같다). 어긋나면 고른 값이 422 가 되거나 서버 값을 고를 수 없다
    const java = readFileSync(path.resolve(import.meta.dirname, "../../../../back/src/main/java/dev/ondolithj/board/BoardsController.java"), "utf8");
    const server = /LIST_STYLES = Set\.of\(([^)]*)\)/.exec(java)?.[1]?.match(/"[^"]*"/g)?.map((v) => JSON.parse(v) as string);
    expect(server?.length).toBeGreaterThan(0);
    renderEdit({ route: "/admin/boards/new" });
    const select = await screen.findByLabelText("목록 모양");
    expect([...select.querySelectorAll("option")].map((o) => o.getAttribute("value")).sort()).toEqual([...server!].sort());
  });

  it("board_manage_가_없으면_저장_삭제_단추가_없다", async () => {
    renderEdit({ can: VIEWER });
    expect(await screen.findByText("/board/free")).toBeInTheDocument();
    await new Promise((r) => setTimeout(r, 0));
    expect(screen.queryByRole("button", { name: "저장" })).toBeNull();
    expect(screen.queryByRole("button", { name: "삭제" })).toBeNull();
    expect(screen.queryByRole("textbox")).toBeNull();
  });

  it("편집_화면은_board_manage_면_필드_관리_링크가_있고_새_게시판과_board_view_만이면_없다", async () => {
    renderEdit();
    expect(await screen.findByRole("link", { name: "필드 관리" })).toHaveAttribute("href", `/admin/boards/${ID}/fields`);
    cleanup();
    renderEdit({ route: "/admin/boards/new" });
    expect(await screen.findByRole("heading", { name: "새 게시판" })).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "필드 관리" })).toBeNull();
    cleanup();
    renderEdit({ can: VIEWER });
    expect(await screen.findByText("/board/free")).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "필드 관리" })).toBeNull();
  });

  it("불러오기_실패는_게시판을_불러오지_못했습니다", async () => {
    mockApi((req) => (new URL(req.url).pathname === "/api/me" ? json(200, { can: MANAGER }) : json(500, { status: 500 })));
    renderWithQuery(
      <Routes>
        <Route path="/admin/boards/:id" element={<BoardEditPage />} />
      </Routes>,
      `/admin/boards/${ID}`,
      { notice: true },
    );
    expect(await screen.findByRole("alert")).toHaveTextContent("게시판을 불러오지 못했습니다");
  });
});
