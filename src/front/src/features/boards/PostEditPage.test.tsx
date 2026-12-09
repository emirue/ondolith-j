import { useQueryClient, type QueryClient } from "@tanstack/react-query";
import type { Editor } from "@tiptap/react";
import { act, cleanup, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, LocationProbe, mockApi, renderWithQuery } from "@/test-api";
import { PostEditPage } from "./PostEditPage";

// jsdom 의 Range 에는 레이아웃 API 가 없다. focus 명령의 scrollIntoView 가 prosemirror-view coordsAtPos 로 부른다(RichEditor.test 와 같다)
Range.prototype.getClientRects = () => [] as unknown as DOMRectList;
Range.prototype.getBoundingClientRect = () => new DOMRect();

afterEach(() => {
  vi.unstubAllGlobals();
  cleanup();
  document.head.querySelectorAll("title").forEach((t) => t.remove());
});

const U = "a0000000-0000-4000-8000-00000000000f";
const AT = "2026-12-01T01:02:03Z";
const MEMBER = { user: { email: "member@ondolith.test", display_name: "회원" }, can: {} };
const ANON = { user: null, can: {} };
type Board = { slug: string; name: string; skin: string; per_page: number; allow_secret: boolean; can: { write: boolean } };
const board = (over: Partial<Board> = {}): Board => ({ slug: "free", name: "자유 게시판", skin: "default", per_page: 20, allow_secret: true, can: { write: true }, ...over });
const post = (over: Record<string, unknown> = {}) => ({
  id: U, title: "첫 글", body_html: "<p>본문</p>", author_name: "회원", created_at: AT, updated_at: AT,
  view_count: 0, pinned: false, secret: false, can: { edit: true }, ...over,
});
const problem = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });

let client: QueryClient;
function Grab() {
  client = useQueryClient();
  return null;
}

type Sent = { path: string; body: unknown };

function renderEdit(route: string, {
  me = MEMBER as unknown,
  b = board() as Board | Response,
  p = post() as unknown,
  reply = (path: string): Response => (path.endsWith("/posts") ? json(201, { id: U }) : new Response(null, { status: 204 })),
} = {}) {
  const sent: Sent[] = [];
  const f = mockApi(async (req) => {
    const { pathname } = new URL(req.url);
    if (req.method === "POST") {
      sent.push({ path: pathname, body: await req.json() });
      return reply(pathname);
    }
    if (pathname === "/api/me") return json(200, me);
    if (pathname === "/api/site") return json(200, { name: "사이트", type: "cms" });
    if (pathname === "/api/boards/free") return b instanceof Response ? b.clone() : json(200, b);
    if (pathname === `/api/boards/free/posts/${U}`) return p instanceof Response ? p.clone() : json(200, p);
    return json(404, { status: 404, detail: "x" });
  });
  renderWithQuery(
    <>
      <Grab />
      <Routes>
        <Route path="/board/:slug/write" element={<PostEditPage />} />
        <Route path="/board/:slug/:id/edit" element={<PostEditPage />} />
        <Route path="*" element={<LocationProbe />} />
      </Routes>
    </>,
    route,
    { notice: true },
  );
  return { f, sent };
}

// 편집 영역. Tiptap 은 DOM 에 편집기를 단다(dom.editor = this)
const area = () => document.querySelector<HTMLElement & { editor: Editor }>(".ProseMirror")!;
const editorReady = async () => {
  await waitFor(() => expect(area()).not.toBeNull());
  return area().editor;
};
const settle = () => act(() => new Promise((r) => setTimeout(r, 30)));
const boardCalls = (f: ReturnType<typeof mockApi>) => f.mock.calls.map(([r]) => new URL(r.url).pathname).filter((p) => p.startsWith("/api/boards"));

describe("글쓰기", () => {
  it("새_글은_제목_비밀글_본문을_보내고_만든_글로_가서_알림", async () => {
    const { sent } = renderEdit("/board/free/write");
    const h1 = await screen.findByRole("heading", { level: 1, name: "글쓰기" });
    await waitFor(() => expect(h1).toHaveFocus());
    client.setQueryData(["boards", "free", "posts", "", ""], { items: [], total: 0, page: 1, last_page: 1 });
    const u = userEvent.setup();
    await u.type(screen.getByLabelText("제목"), "새 글");
    await u.click(screen.getByRole("checkbox", { name: "비밀글" }));
    const editor = await editorReady();
    act(() => {
      editor.commands.insertContent("본문");
    });
    await u.click(screen.getByRole("button", { name: "저장" }));
    expect(await screen.findByTestId("location")).toHaveTextContent(new RegExp(`^/board/free/${U}$`));
    expect(screen.getByTestId("notice")).toHaveTextContent("글을 저장했습니다");
    expect(sent).toEqual([{ path: "/api/boards/free/posts", body: { title: "새 글", body_html: "<p>본문</p>", secret: true } }]);
    expect(client.getQueryState(["boards", "free", "posts", "", ""])?.isInvalidated).toBe(true);
  });

  it("allow_secret_이_거짓이면_비밀글_칸이_없고_secret_false_를_보낸다", async () => {
    const { sent } = renderEdit("/board/free/write", { b: board({ allow_secret: false }) });
    const u = userEvent.setup();
    await u.type(await screen.findByLabelText("제목"), "새 글");
    expect(screen.queryByRole("checkbox", { name: "비밀글" })).toBeNull();
    const editor = await editorReady();
    act(() => {
      editor.commands.insertContent("본문");
    });
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(sent[0]!.body).toEqual({ title: "새 글", body_html: "<p>본문</p>", secret: false });
  });

  it("비밀글을_받지_않게_된_게시판의_기존_비밀글_수정은_체크된_칸을_보인다", async () => {
    // 해석 11(Ruling 후보): 칸을 숨겨 false 를 보내면 비밀이 말없이 풀린다 — 이미 비밀인 글은 칸을 보이고 지금 값으로 채운다
    const { sent } = renderEdit(`/board/free/${U}/edit`, { b: board({ allow_secret: false }), p: post({ secret: true }) });
    const box = await screen.findByRole("checkbox", { name: "비밀글" });
    expect(box).toBeChecked();
    await editorReady();
    await userEvent.setup().click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(sent[0]!.body).toMatchObject({ secret: true });

    // 비밀이 아닌 글은 칸이 없다
    cleanup();
    renderEdit(`/board/free/${U}/edit`, { b: board({ allow_secret: false }), p: post({ secret: false }) });
    expect(await screen.findByLabelText("제목")).toHaveValue("첫 글");
    expect(screen.queryByRole("checkbox", { name: "비밀글" })).toBeNull();
  });

  it("수정은_불러온_제목_본문_비밀글을_싣고_저장은_POST_하나_204_뒤_글로", async () => {
    const { sent } = renderEdit(`/board/free/${U}/edit`);
    expect(await screen.findByRole("heading", { level: 1, name: "글 수정" })).toBeInTheDocument();
    expect(screen.getByLabelText("제목")).toHaveValue("첫 글");
    expect(screen.getByRole("checkbox", { name: "비밀글" })).not.toBeChecked();
    await waitFor(() => expect(area()?.editor.getHTML()).toBe("<p>본문</p>"));
    const u = userEvent.setup();
    await u.type(screen.getByLabelText("제목"), " 고침");
    await u.click(screen.getByRole("button", { name: "저장" }));
    expect(await screen.findByTestId("location")).toHaveTextContent(new RegExp(`^/board/free/${U}$`));
    expect(screen.getByTestId("notice")).toHaveTextContent("글을 저장했습니다");
    expect(sent).toEqual([{ path: `/api/boards/free/posts/${U}`, body: { title: "첫 글 고침", body_html: "<p>본문</p>", secret: false } }]);
  });

  it("서버_422_는_칸_옆_오류이고_초점은_첫_오류_칸", async () => {
    let next = problem(422, { errors: { title: "쓸 수 없는 문자가 있습니다", body_html: "본문을 입력하세요", secret: "비밀글을 받지 않는 게시판입니다" } });
    renderEdit("/board/free/write", { reply: () => next });
    const u = userEvent.setup();
    await u.type(await screen.findByLabelText("제목"), "제목");
    await editorReady();
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(screen.getByLabelText("제목")).toHaveFocus());
    expect(screen.getByLabelText("제목")).toHaveAccessibleDescription("쓸 수 없는 문자가 있습니다");
    expect(screen.getByLabelText("제목")).toHaveAttribute("aria-invalid", "true");
    expect(area()).toHaveAccessibleDescription("본문을 입력하세요");
    expect(screen.getByRole("checkbox", { name: "비밀글" })).toHaveAccessibleDescription("비밀글을 받지 않는 게시판입니다");
    // 422 는 role="alert" 를 띄우지 않는다(useSave M-2)
    expect(screen.queryByRole("alert")).toBeNull();

    next = problem(422, { errors: { body_html: "본문을 입력하세요" } });
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(area()).toHaveFocus());
    expect(area()).toHaveAttribute("aria-invalid", "true");
  });

  it("로그인_전이면_login_next_로_간다", async () => {
    for (const route of ["/board/free/write", `/board/free/${U}/edit`]) {
      cleanup();
      const { f } = renderEdit(route, { me: ANON });
      expect(await screen.findByTestId("location"), route).toHaveTextContent(`/login?next=${encodeURIComponent(route)}`);
      await settle();
      expect(boardCalls(f), route).toEqual([]);
    }
  });

  it("관문_403_은_실패_알림이고_쓴_내용이_남는다", async () => {
    renderEdit("/board/free/write", { reply: () => problem(403, { status: 403, detail: "이메일을 확인한 뒤 쓸 수 있습니다" }) });
    const u = userEvent.setup();
    await u.type(await screen.findByLabelText("제목"), "새 글");
    const editor = await editorReady();
    act(() => {
      editor.commands.insertContent("본문");
    });
    await u.click(screen.getByRole("button", { name: "저장" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("이메일을 확인한 뒤 쓸 수 있습니다");
    expect(screen.getByLabelText("제목")).toHaveValue("새 글");
    expect(area().editor.getHTML()).toBe("<p>본문</p>");
    expect(screen.queryByTestId("location")).toBeNull();
  });

  it("게시판이_없거나_can_write_가_거짓이면_찾을_수_없습니다이고_수정은_can_edit_이_거짓이면_같다", async () => {
    const cases: [string, Parameters<typeof renderEdit>[1]][] = [
      ["/board/free/write", { b: problem(404, { status: 404, detail: "게시판을 찾을 수 없습니다" }) }],
      ["/board/free/write", { b: board({ can: { write: false } }) }],
      [`/board/free/${U}/edit`, { p: post({ can: { edit: false } }) }],
      [`/board/free/${U}/edit`, { p: problem(404, { status: 404, detail: "글을 찾을 수 없습니다" }) }],
      [`/board/free/${U}/edit`, { b: problem(404, { status: 404, detail: "게시판을 찾을 수 없습니다" }) }],
    ];
    for (const [route, opts] of cases) {
      cleanup();
      renderEdit(route, opts);
      expect(await screen.findByRole("heading", { name: "찾을 수 없습니다" }), route).toBeInTheDocument();
      expect(screen.queryByRole("button", { name: "저장" }), route).toBeNull();
      expect(screen.queryByLabelText("제목"), route).toBeNull();
      expect(document.body.textContent, route).not.toContain("첫 글");
    }
    // 수정은 can.edit 만 본다 — 서버의 수정 술어가 작성자·게시판 읽기만 보고 post.write 를 보지 않는다
    cleanup();
    renderEdit(`/board/free/${U}/edit`, { b: board({ can: { write: false } }) });
    expect(await screen.findByLabelText("제목")).toHaveValue("첫 글");
  });

  it("형식이_틀린_슬러그나_id_는_요청하지_않는다", async () => {
    for (const route of ["/board/Free/write", `/board/free/${U.toUpperCase()}/edit`, "/board/free/x/edit"]) {
      cleanup();
      const { f } = renderEdit(route);
      expect(await screen.findByRole("heading", { name: "찾을 수 없습니다" }), route).toBeInTheDocument();
      await settle();
      expect(boardCalls(f), route).toEqual([]);
    }
  });

  it("편집기에_사진_단추가_없다", async () => {
    // 사진 올리기는 2-E1 전까지 끈다(canUpload 거짓, 스펙 3.1)
    renderEdit("/board/free/write");
    expect(await screen.findByRole("textbox", { name: "본문" })).toBeInTheDocument();
    await settle();
    expect(screen.getByRole("toolbar", { name: "서식" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "사진" })).toBeNull();
    expect(screen.queryByLabelText("사진 파일")).toBeNull();
  });
});
