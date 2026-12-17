import { useQueryClient, type QueryClient } from "@tanstack/react-query";
import type { Editor } from "@tiptap/react";
import { act, cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { readFileSync } from "node:fs";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { fakeTurnstile, json, LocationProbe, mockApi, renderWithQuery } from "@/test-api";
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
type Board = { slug: string; name: string; skin: string; per_page: number; allow_secret: boolean; allow_attachments?: boolean; can: { write: boolean }; fields?: unknown[] };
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
type Photo = { path: string; type: string | null; bytes: number[] };
type Upload = { path: string; type: string | null; name: string | null; bytes: number[] };
const M = "b0000000-0000-4000-8000-0000000000aa";
const A1 = "c0000000-0000-4000-8000-0000000000a1";
const A2 = "c0000000-0000-4000-8000-0000000000a2";

function renderEdit(route: string, {
  me = MEMBER as unknown,
  b = board() as Board | Response,
  p = post() as unknown,
  reply = (path: string): Response => (path.endsWith("/posts") ? json(201, { id: U }) : new Response(null, { status: 204 })),
  photo = (): Response => json(201, { id: M, url: `/api/media/${M}` }),
  attach = (_name: string): Response | Promise<Response> => json(201, { id: A1, name: "x", size: 3 }),
  site = { name: "사이트", type: "cms" } as Record<string, unknown>,
} = {}) {
  const sent: Sent[] = [];
  const photos: Photo[] = [];
  const uploads: Upload[] = [];
  // 요청 차례(글 저장·첨부 시작과 끝)
  const log: string[] = [];
  const f = mockApi(async (req) => {
    const { pathname } = new URL(req.url);
    // 사진 본문은 JSON 이 아니라 파일 바이트다
    if (req.method === "POST" && pathname.endsWith("/media")) {
      photos.push({ path: pathname, type: req.headers.get("Content-Type"), bytes: [...new Uint8Array(await req.arrayBuffer())] });
      return photo();
    }
    // 첨부 본문도 파일 바이트, 이름은 X-File-Name 머리다
    if (req.method === "POST" && pathname.endsWith("/attachments")) {
      const name = req.headers.get("X-File-Name");
      log.push(`start ${name}`);
      uploads.push({ path: pathname, type: req.headers.get("Content-Type"), name, bytes: [...new Uint8Array(await req.arrayBuffer())] });
      const r = await attach(decodeURIComponent(name ?? ""));
      log.push(`end ${name}`);
      return r;
    }
    // 첨부 지우기는 몸이 없다
    if (req.method === "POST" && pathname.startsWith("/api/attachments/")) {
      sent.push({ path: pathname, body: null });
      return new Response(null, { status: 204 });
    }
    if (req.method === "POST") {
      log.push(`POST ${pathname}`);
      sent.push({ path: pathname, body: await req.json() });
      return reply(pathname);
    }
    if (pathname === "/api/me") return json(200, me);
    if (pathname === "/api/site") return json(200, site);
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
  return { f, sent, photos, uploads, log };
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

  // 6-C(FR-216): 채우면 실린다(비면 싣지 않는다 — 위아래 시험의 본문 그대로). 서버의 422(errors 없음)는 useSave 가 detail 을 그리고 옮기지 않는다
  it("숨은_칸은_탭_순서와_보조기기_밖이고_채우면_website_url_로_실리며_422_는_서버_문구를_보인다", async () => {
    const REJECTED = "자동 입력 방지 확인을 통과하지 못했습니다. 다시 시도하세요.";
    const { sent } = renderEdit("/board/free/write", { b: board({ allow_secret: false }), reply: () => json(422, { status: 422, detail: REJECTED }) });
    const u = userEvent.setup();
    await u.type(await screen.findByLabelText("제목"), "새 글");
    const trap = document.querySelector<HTMLInputElement>('input[name="website-url"]');
    expect(trap).not.toBeNull();
    expect(trap).toHaveAttribute("tabindex", "-1");
    expect(trap!.closest('[aria-hidden="true"]')).not.toBeNull();
    fireEvent.change(trap!, { target: { value: "http://spam.example/" } });
    const editor = await editorReady();
    act(() => {
      editor.commands.insertContent("본문");
    });
    await u.click(screen.getByRole("button", { name: "저장" }));
    expect(await screen.findByText(REJECTED)).toBeInTheDocument();
    expect(sent).toEqual([{ path: "/api/boards/free/posts", body: { title: "새 글", body_html: "<p>본문</p>", secret: false, "website-url": "http://spam.example/" } }]);
    // 글쓰기 화면에 머문다(옮겼다면 * 경로의 위치 표시가 그려진다)
    expect(screen.queryByTestId("location")).toBeNull();
  });

  // 6-G(FR-216): 새 글만 묻는다(원문 P-205) — 수정 화면에는 위젯이 없다. 보낸 뒤마다 새로 고친다
  it("Turnstile_이_켜지면_새_글에만_위젯이_있고_토큰을_실으며_보낸_뒤_새로_고친다", async () => {
    const { widget, pass } = fakeTurnstile();
    const REJECTED = "자동 입력 방지 확인을 통과하지 못했습니다. 다시 시도하세요.";
    const site = { name: "사이트", type: "cms", turnstile_site_key: "0x-fake-site" };
    const { sent } = renderEdit("/board/free/write", { b: board({ allow_secret: false }), site, reply: () => json(422, { status: 422, detail: REJECTED }) });
    const u = userEvent.setup();
    await u.type(await screen.findByLabelText("제목"), "새 글");
    const editor = await editorReady();
    act(() => {
      editor.commands.insertContent("본문");
    });
    await waitFor(() => expect(widget.render).toHaveBeenCalledTimes(1));
    pass(0, "tok-1");
    await u.click(screen.getByRole("button", { name: "저장" }));
    expect(await screen.findByText(REJECTED)).toBeInTheDocument();
    expect(sent).toEqual([{ path: "/api/boards/free/posts", body: { title: "새 글", body_html: "<p>본문</p>", secret: false, "cf-turnstile-response": "tok-1" } }]);
    expect(widget.reset).toHaveBeenCalledWith("w1");
    cleanup();
    widget.render.mockClear();
    renderEdit(`/board/free/${U}/edit`, { site });
    await editorReady();
    await settle();
    expect(widget.render).not.toHaveBeenCalled();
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

});

const SCOPE = "올린 사진은 주소를 아는 누구나 볼 수 있습니다. 비밀글·비공개 게시판에 넣어도 같습니다";
const pngFile = (bytes = [1, 2, 3]) => new File([new Uint8Array(bytes)], "a.png", { type: "image/png" });
const problemOf = (status: number, detail: string) => problem(status, { status, detail });

describe("사진 올리기(P-214)", () => {
  it("쓸_수_있으면_사진_단추가_있고_P214_경로로_파일_바이트를_보낸다", async () => {
    document.cookie = "XSRF-TOKEN=t-1";
    const { photos } = renderEdit("/board/free/write");
    const editor = await editorReady();
    const toolbar = screen.getByRole("toolbar", { name: "서식" });
    expect(within(toolbar).getByRole("button", { name: "사진" })).toBeInTheDocument();
    await userEvent.setup().upload(screen.getByLabelText("사진 파일"), pngFile([7, 8, 9]));
    await waitFor(() => expect(editor.getHTML()).toContain(`<img src="/api/media/${M}">`));
    expect(photos).toEqual([{ path: "/api/boards/free/media", type: "image/png", bytes: [7, 8, 9] }]);
  });

  it("can_write_가_거짓인_수정_화면에는_사진_단추도_안내도_없다", async () => {
    // 쓰기 권한을 잃은 작성자도 자기 글은 고친다 — P-214 는 404 일 테니 단추를 두지 않는다(해석 18)
    renderEdit(`/board/free/${U}/edit`, { b: board({ can: { write: false } }) });
    await editorReady();
    await settle();
    expect(screen.getByRole("toolbar", { name: "서식" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "사진" })).toBeNull();
    expect(screen.queryByLabelText("사진 파일")).toBeNull();
    expect(screen.queryByText(SCOPE)).toBeNull();
  });

  it("사진_공개_범위_안내가_사진_단추와_함께_보인다", async () => {
    // 사용자 결정 「주소를 아는 누구나」(1-C 사진 공개 범위) — 이 문구가 사라지면 결정을 알리지 않는 것이다
    renderEdit(`/board/free/${U}/edit`);
    await editorReady();
    expect(screen.getByRole("button", { name: "사진" })).toBeInTheDocument();
    const notice = screen.getByText(SCOPE);
    // 320px: 단추 줄은 넘치면 접히고 안내는 어디서나 끊긴다
    expect(notice).toHaveClass("[overflow-wrap:anywhere]");
    expect(screen.getByRole("toolbar", { name: "서식" })).toHaveClass("flex-wrap");
  });

  it("P214_올리기가_401_이면_로그인_링크_알림이고_본문이_남는다", async () => {
    renderEdit("/board/free/write", { photo: () => problemOf(401, "로그인이 필요합니다") });
    const editor = await editorReady();
    act(() => {
      editor.commands.insertContent("쓰던 글");
    });
    await userEvent.setup().upload(screen.getByLabelText("사진 파일"), pngFile());
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("로그인이 끝났습니다");
    expect(within(alert).getByRole("link", { name: "다시 로그인" })).toHaveAttribute("href", `/login?next=${encodeURIComponent("/board/free/write")}`);
    expect(editor.getHTML()).toBe("<p>쓰던 글</p>");
  });

  it("P214_오류는_서버_detail_을_그대로_보이고_413_은_크기_문구", async () => {
    // 판정은 서버다 — 화면은 서버 문구를 고치지 않는다(413 은 필터 문구가 섞여 화면 문구, 1-C3)
    const cases: [number, string, string][] = [
      [403, "이메일을 확인한 뒤 쓸 수 있습니다", "이메일을 확인한 뒤 쓸 수 있습니다"],
      [404, "게시판을 찾을 수 없습니다", "게시판을 찾을 수 없습니다"],
      [408, "사진을 받는 데 시간이 너무 걸립니다. 다시 시도하세요", "사진을 받는 데 시간이 너무 걸립니다. 다시 시도하세요"],
      [415, "jpg·png 사진만 올릴 수 있습니다", "jpg·png 사진만 올릴 수 있습니다"],
      [429, "잠시 뒤 다시 시도하세요", "잠시 뒤 다시 시도하세요"],
      [413, "요청 본문이 너무 큽니다", "사진이 너무 큽니다 (한 장에 10MB 까지)"],
    ];
    for (const [status, detail, shown] of cases) {
      cleanup();
      renderEdit("/board/free/write", { photo: () => problemOf(status, detail) });
      const editor = await editorReady();
      await userEvent.setup().upload(screen.getByLabelText("사진 파일"), pngFile());
      expect(await screen.findByRole("alert"), String(status)).toHaveTextContent(shown);
      expect(editor.getHTML(), String(status)).not.toContain("<img");
    }
  });

  it("공개_쓰기_화면_소스에_관리자_올리기_경로가_없다", () => {
    // 공개 쓰기 chunk 에 관리자 경로 글자가 실리지 않는다(2-B 해석 18). 빌드 결과는 E2E 「공개 목록·보기 JS…」가 본다
    expect(readFileSync("src/features/boards/PostEditPage.tsx", "utf-8")).not.toContain("/api/admin/");
  });
});

const field = (key: string, type: string, over: Record<string, unknown> = {}) => ({ key, label: key, type, required: false, show_in_list: false, options: [], ...over });
const COLOR = field("color", "select", { label: "색", required: true, options: ["빨강", "파랑"] });
const SITE = field("site", "url", { label: "누리집" });
const DAY = field("day", "date", { label: "날짜" });

async function writeBody(u: ReturnType<typeof userEvent.setup>) {
  await u.type(await screen.findByLabelText("제목"), "새 글");
  const editor = await editorReady();
  act(() => {
    editor.commands.insertContent("본문");
  });
}

describe("커스텀 필드(2-C)", () => {
  it("필드가_있으면_폼에_나오고_고친_값만_custom_fields_로_보낸다", async () => {
    const { sent } = renderEdit("/board/free/write", { b: board({ fields: [COLOR, SITE, DAY] }) });
    const u = userEvent.setup();
    await writeBody(u);
    await u.selectOptions(screen.getByRole("combobox", { name: "색 (필수)" }), "파랑");
    // 채웠다 지운 칸은 처음 값과 같다 — 고친 칸이 아니라 보내지 않는다("" 가 가면 주소 꼴에 걸린다)
    await u.type(screen.getByRole("textbox", { name: "누리집" }), "x");
    await u.clear(screen.getByRole("textbox", { name: "누리집" }));
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(sent[0]!.body).toEqual({ title: "새 글", body_html: "<p>본문</p>", secret: false, custom_fields: { color: "파랑" } });
  });

  it("비워_둔_선택_칸은_null_로_보내고_저장된다", async () => {
    // Review Focus 1: 지운 url·date 가 "" 로 가면 LinkCheck·날짜 꼴에 걸려 422 다 — null(값 없음)로 보낸다
    const { sent } = renderEdit(`/board/free/${U}/edit`, {
      b: board({ fields: [COLOR, SITE, DAY] }),
      p: post({ custom_fields: { color: "빨강", site: "https://x.test/", day: "2026-02-28" } }),
    });
    const site = await screen.findByRole("textbox", { name: "누리집" });
    expect(site).toHaveValue("https://x.test/");
    expect(screen.getByLabelText("날짜")).toHaveValue("2026-02-28");
    expect(screen.getByRole("combobox", { name: "색 (필수)" })).toHaveValue("빨강");
    await editorReady();
    const u = userEvent.setup();
    await u.clear(site);
    fireEvent.change(screen.getByLabelText("날짜"), { target: { value: "" } });
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(sent[0]!.body).toEqual({ title: "첫 글", body_html: "<p>본문</p>", secret: false, custom_fields: { site: null, day: null } });
  });

  it("수정의_맞지_않는_옛_값은_빈_칸이고_손대지_않으면_보내지_않는다", async () => {
    // 해석 11·12(Ruling 후보): text 였다가 number 가 된 옛 값 "abc" — 칸은 비고, 손대지 않으면 서버 병합이 옛 값을 남긴다
    const n = field("n", "number", { label: "수" });
    const { sent } = renderEdit(`/board/free/${U}/edit`, { b: board({ fields: [n] }), p: post({ custom_fields: { n: "abc" } }) });
    expect(await screen.findByRole("spinbutton", { name: "수" })).toHaveValue(null);
    await editorReady();
    const u = userEvent.setup();
    await u.type(screen.getByLabelText("제목"), " 고침");
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(sent[0]!.body).toEqual({ title: "첫 글 고침", body_html: "<p>본문</p>", secret: false });

    // 필수면 다시 입력해야 저장된다 — 빈 칸을 zod 가 먼저 막는다
    cleanup();
    const again = renderEdit(`/board/free/${U}/edit`, { b: board({ fields: [{ ...n, required: true }] }), p: post({ custom_fields: { n: "abc" } }) });
    const box = await screen.findByRole("spinbutton", { name: "수 (필수)" });
    expect(box).toHaveValue(null);
    await editorReady();
    await userEvent.setup().click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(box).toHaveAccessibleDescription("입력해 주세요"));
    await settle();
    expect(again.sent).toEqual([]);
  });

  it("서버_422_custom_fields_점_키는_그_칸_옆이고_초점이_간다", async () => {
    let next = problem(422, { errors: { "custom_fields.site": "올바른 값이 아닙니다" } });
    renderEdit("/board/free/write", { b: board({ fields: [COLOR, SITE] }), reply: () => next });
    const u = userEvent.setup();
    await writeBody(u);
    await u.selectOptions(screen.getByRole("combobox", { name: "색 (필수)" }), "빨강");
    await u.type(screen.getByRole("textbox", { name: "누리집" }), "ftp://x");
    await u.click(screen.getByRole("button", { name: "저장" }));
    const site = screen.getByRole("textbox", { name: "누리집" });
    await waitFor(() => expect(site).toHaveFocus());
    expect(site).toHaveAccessibleDescription("올바른 값이 아닙니다");
    expect(site).toHaveAttribute("aria-invalid", "true");
    expect(screen.queryByRole("alert")).toBeNull();

    // 폼을 연 사이 필드가 지워졌다(Review Focus 5) — 짝 없는 키는 머리 줄 글자로, 초점도 그리로
    next = problem(422, { errors: { "custom_fields.gone": "알 수 없는 항목입니다" } });
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(document.getElementById("cf-error")).toHaveFocus());
    expect(document.getElementById("cf-error")).toHaveTextContent("게시판 항목이 바뀌었습니다. 새로 고침하세요");

    next = problem(422, { errors: { custom_fields: "16,384바이트 이하" } });
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(document.getElementById("cf-error")).toHaveTextContent(/^16,384바이트 이하$/));
    await waitFor(() => expect(document.getElementById("cf-error")).toHaveFocus());
  });

  it("필드가_없는_게시판은_custom_fields_를_보내지_않는다", async () => {
    // 손대지 않은 선택 필드만 있어도 같다 — 칸 자체를 싣지 않는다(해석 11)
    for (const fields of [[], [field("note", "text", { label: "메모" })]]) {
      cleanup();
      const { sent } = renderEdit("/board/free/write", { b: board({ fields }) });
      const u = userEvent.setup();
      await writeBody(u);
      await u.click(screen.getByRole("button", { name: "저장" }));
      await waitFor(() => expect(sent).toHaveLength(1));
      expect(sent[0]!.body).toEqual({ title: "새 글", body_html: "<p>본문</p>", secret: false });
    }
  });

  it("게시판_정의가_다시_읽혀도_폼의_칸은_그대로다", async () => {
    // 해석 10: 폼의 정의는 연 때의 사본이다 — 다시 읽힌 정의로 순번 이름과 값이 어긋나지 않게
    renderEdit(`/board/free/${U}/edit`, { b: board({ fields: [field("note", "text", { label: "메모" })] }), p: post({ custom_fields: { note: "옛 메모" } }) });
    expect(await screen.findByRole("textbox", { name: "메모" })).toHaveValue("옛 메모");
    act(() => {
      client.setQueryData(["boards", "free"], board({ fields: [field("other", "text", { label: "다른" })] }));
    });
    await settle();
    expect(screen.getByRole("textbox", { name: "메모" })).toHaveValue("옛 메모");
    expect(screen.queryByRole("textbox", { name: "다른" })).toBeNull();
  });
});

const fileOf = (name: string, type: string, bytes = [1, 2, 3]) => new File([new Uint8Array(bytes)], name, { type });
const sized = (name: string, size: number) => {
  const file = fileOf(name, "application/zip");
  // 내용 없이 크기만 크게 — 20 MiB 를 만들지 않는다
  Object.defineProperty(file, "size", { value: size });
  return file;
};
const attachBoard = () => board({ allow_attachments: true });
const VIEW = new RegExp(`^/board/free/${U}$`);
const TOO_BIG = "파일이 너무 큽니다 (한 파일에 20MB 까지)";
const postGets = (f: ReturnType<typeof mockApi>) => f.mock.calls.filter(([r]) => r.method === "GET" && new URL(r.url).pathname === `/api/boards/free/posts/${U}`).length;

describe("첨부(2-E2)", () => {
  it("첨부_허용_게시판의_쓰기_화면에만_파일_칸이_있다", async () => {
    renderEdit("/board/free/write", { b: attachBoard() });
    const input = await screen.findByLabelText("첨부 파일");
    expect(input).toHaveAttribute("type", "file");
    expect(input).toHaveAttribute("multiple");
    expect(input).toHaveAttribute("accept", ".jpg,.jpeg,.png,.gif,.webp,.pdf,.zip,.txt,.csv");
    // 320px: 파일 칸이 화면보다 넓어지지 않는다
    expect(input).toHaveClass("max-w-full");
    const none: [string, Board][] = [
      ["/board/free/write", board()],
      ["/board/free/write", board({ allow_attachments: false })],
      // 수정 화면도 can.write 를 본다 — 쓰기 권한을 잃은 작성자에게는 칸이 없다
      [`/board/free/${U}/edit`, board({ allow_attachments: true, can: { write: false } })],
    ];
    for (const [route, b] of none) {
      cleanup();
      renderEdit(route, { b });
      await editorReady();
      expect(screen.queryByLabelText("첨부 파일"), route).toBeNull();
    }
    cleanup();
    renderEdit(`/board/free/${U}/edit`, { b: attachBoard() });
    expect(await screen.findByLabelText("첨부 파일")).toBeInTheDocument();
  });

  it("새_글은_저장_뒤_고른_파일을_하나씩_올리고_보기로_간다", async () => {
    const { sent, uploads, log } = renderEdit("/board/free/write", {
      b: attachBoard(),
      // 늦게 답한다 — 동시에 보내면 둘째 시작이 첫째 끝보다 앞선다
      attach: async () => {
        await new Promise((r) => setTimeout(r, 20));
        return json(201, { id: A1, name: "x", size: 3 });
      },
    });
    const u = userEvent.setup();
    await writeBody(u);
    await u.upload(screen.getByLabelText("첨부 파일"), [fileOf("보고서 1.pdf", "application/pdf", [4, 5, 6]), fileOf("표.csv", "text/csv", [7])]);
    await u.click(screen.getByRole("button", { name: "저장" }));
    expect(await screen.findByTestId("location")).toHaveTextContent(VIEW);
    const [n1, n2] = [encodeURIComponent("보고서 1.pdf"), encodeURIComponent("표.csv")];
    expect(log).toEqual(["POST /api/boards/free/posts", `start ${n1}`, `end ${n1}`, `start ${n2}`, `end ${n2}`]);
    expect(uploads).toEqual([
      { path: `/api/boards/free/posts/${U}/attachments`, type: "application/pdf", name: n1, bytes: [4, 5, 6] },
      { path: `/api/boards/free/posts/${U}/attachments`, type: "text/csv", name: n2, bytes: [7] },
    ]);
    expect(sent.map((s) => s.path)).toEqual(["/api/boards/free/posts"]);
  });

  it("빈_type_의_파일은_application_octet_stream_으로_보낸다", async () => {
    // 해석 6: 서버는 이 선언을 어느 확장자에도 받지 않는다(422) — 빈 값을 보내지 않고 범용 값으로 선언한다
    const { uploads } = renderEdit("/board/free/write", { b: attachBoard() });
    const u = userEvent.setup();
    await writeBody(u);
    await u.upload(screen.getByLabelText("첨부 파일"), fileOf("memo.txt", ""));
    await u.click(screen.getByRole("button", { name: "저장" }));
    expect(await screen.findByTestId("location")).toHaveTextContent(VIEW);
    expect(uploads.map((x) => x.type)).toEqual(["application/octet-stream"]);
  });

  it("하나라도_실패하면_그_글의_수정_화면에서_실패한_이름과_이유를_alert_로_보인다", async () => {
    const XSS_NAME = "<img src=x onerror=alert(1)>.txt";
    const replies: Record<string, () => Response> = {
      "ok.txt": () => json(201, { id: A1, name: "ok.txt", size: 3 }),
      "a.exe": () => problemOf(422, "허용되지 않는 파일 형식입니다"),
      // 필터 413 몸은 다른 문구다 — 화면 문구로 바꾼다
      "big.zip": () => problemOf(413, "요청 본문이 너무 큽니다"),
      [XSS_NAME]: () => problem(422, { status: 422, errors: { name: "쓸 수 없는 문자가 있습니다" } }),
    };
    const { uploads } = renderEdit("/board/free/write", { b: attachBoard(), attach: (name) => replies[name]!() });
    // accept 밖의 파일(a.exe)도 고를 수 있다 — 판정은 서버다
    const u = userEvent.setup({ applyAccept: false });
    await writeBody(u);
    await u.upload(screen.getByLabelText("첨부 파일"), [fileOf("ok.txt", "text/plain"), fileOf("a.exe", "application/x-msdownload"), fileOf("big.zip", "application/zip"), fileOf(XSS_NAME, "text/plain")]);
    await u.click(screen.getByRole("button", { name: "저장" }));
    expect(await screen.findByRole("heading", { level: 1, name: "글 수정" })).toBeInTheDocument();
    const alert = await screen.findByRole("alert");
    expect([...alert.querySelectorAll("li")].map((li) => li.textContent)).toEqual([
      "a.exe: 허용되지 않는 파일 형식입니다",
      `big.zip: ${TOO_BIG}`,
      `${XSS_NAME}: 쓸 수 없는 문자가 있습니다`,
    ]);
    expect(alert.querySelector("img")).toBeNull();
    expect(alert).toHaveClass("[overflow-wrap:anywhere]");
    expect(uploads).toHaveLength(4);
  });

  it("수정_저장_뒤_올리기가_실패하면_수정_화면에_머물러_알린다", async () => {
    const { sent, uploads } = renderEdit(`/board/free/${U}/edit`, { b: attachBoard(), attach: () => problemOf(409, "첨부는 글마다 10개까지입니다") });
    await editorReady();
    const u = userEvent.setup();
    await u.upload(screen.getByLabelText("첨부 파일"), fileOf("c.txt", "text/plain"));
    await u.click(screen.getByRole("button", { name: "저장" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("c.txt: 첨부는 글마다 10개까지입니다");
    expect(screen.queryByTestId("location")).toBeNull();
    expect(sent.map((s) => s.path)).toEqual([`/api/boards/free/posts/${U}`]);
    // 고른 파일을 비운다 — 다시 저장해도 한 번 보낸 파일을 또 올리지 않는다
    expect((screen.getByLabelText("첨부 파일") as HTMLInputElement).files).toHaveLength(0);
    await u.click(screen.getByRole("button", { name: "저장" }));
    expect(await screen.findByTestId("location")).toHaveTextContent(VIEW);
    expect(sent).toHaveLength(2);
    expect(uploads).toHaveLength(1);
  });

  it("수정_화면은_기존_첨부를_보이고_지우면_묻고_보낸_뒤_다시_읽는다", async () => {
    // 첨부를 끈 게시판에서도 자기 첨부는 지운다(서버 판정은 읽기·소유)
    const { sent, f } = renderEdit(`/board/free/${U}/edit`, { p: post({ attachments: [{ id: A1, name: "<b>메모</b>.txt", size: 1536 }, { id: A2, name: "표.csv", size: 10 }] }) });
    const list = await screen.findByRole("list", { name: "올린 첨부" });
    const rows = within(list).getAllByRole("listitem");
    expect(rows[0]).toHaveTextContent("<b>메모</b>.txt");
    expect(rows[0]).toHaveTextContent("1.5 KB");
    expect(list.querySelector("b")).toBeNull();
    expect(rows[0]).toHaveClass("flex-wrap");
    expect(within(rows[0]!).getByText("<b>메모</b>.txt")).toHaveClass("min-w-0", "[overflow-wrap:anywhere]");
    const u = userEvent.setup();
    await u.click(within(rows[0]!).getByRole("button", { name: "지우기" }));
    const dialog = await screen.findByRole("alertdialog", { name: "첨부를 지울까요?" });
    expect(sent).toEqual([]);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(postGets(f)).toBe(2));
    // 글 저장을 함께 보내지 않는다
    expect(sent).toEqual([{ path: `/api/attachments/${A1}/delete`, body: null }]);
  });

  it("올리는_동안_저장_단추는_올리는_중이고_aria_disabled", async () => {
    let release = () => {};
    const gate = new Promise<void>((r) => (release = r));
    const { sent } = renderEdit("/board/free/write", {
      b: attachBoard(),
      attach: async () => {
        await gate;
        return json(201, { id: A1, name: "x", size: 3 });
      },
    });
    const u = userEvent.setup();
    await writeBody(u);
    await u.upload(screen.getByLabelText("첨부 파일"), fileOf("a.txt", "text/plain"));
    await u.click(screen.getByRole("button", { name: "저장" }));
    const button = await screen.findByRole("button", { name: "올리는 중…" });
    expect(button).toHaveAttribute("aria-disabled", "true");
    // 올리는 동안 다시 눌러도 글을 또 만들지 않는다
    await u.click(button);
    await settle();
    expect(sent).toHaveLength(1);
    release();
    expect(await screen.findByTestId("location")).toHaveTextContent(VIEW);
  });

  it("20MiB_를_넘는_파일은_요청_없이_고정_문구로_실패에_넣는다", async () => {
    const { uploads } = renderEdit("/board/free/write", { b: attachBoard() });
    const u = userEvent.setup();
    await writeBody(u);
    await u.upload(screen.getByLabelText("첨부 파일"), [sized("big.zip", 20_971_521), sized("max.zip", 20_971_520)]);
    await u.click(screen.getByRole("button", { name: "저장" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(`big.zip: ${TOO_BIG}`);
    // 딱 20 MiB 는 보낸다
    expect(uploads.map((x) => x.name)).toEqual(["max.zip"]);
  });
});
