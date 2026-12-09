import { act, cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, LocationProbe, mockApi, renderWithQuery } from "@/test-api";
import { readFileSync } from "node:fs";
import { PostView } from "./PostView";

afterEach(() => {
  vi.unstubAllGlobals();
  cleanup();
  document.head.querySelectorAll("title").forEach((t) => t.remove());
});

const U = "a0000000-0000-4000-8000-00000000000f"; // 글자가 섞여야 대문자 꼴이 다른 값이다
const AT = "2026-12-01T01:02:03Z";
const BOARD = { slug: "free", name: "자유 게시판", skin: "default", per_page: 20, allow_secret: true, can: { write: true } };
const post = (over: Record<string, unknown> = {}) => ({
  id: U, title: "첫 글", body_html: "<p><strong>굵게</strong></p>", author_name: "글쓴이", created_at: AT, updated_at: AT,
  view_count: 7, pinned: false, secret: false, can: { edit: false }, ...over,
});

function renderPost(route: string, { p = post() as unknown, del = () => new Response(null, { status: 204 }) as Response, b = BOARD as unknown, comments = undefined as (() => Response) | undefined } = {}) {
  const f = mockApi((req) => {
    const { pathname } = new URL(req.url);
    if (comments && pathname === `/api/boards/free/posts/${U}/comments`) return comments();
    if (pathname === "/api/site") return json(200, { name: "사이트", type: "cms" });
    if (pathname === "/api/boards/free") return json(200, b);
    if (pathname === `/api/boards/free/posts/${U}`) return p instanceof Response ? p : json(200, p);
    if (pathname === `/api/boards/free/posts/${U}/delete`) return del();
    return json(404, { status: 404, detail: "x" });
  });
  renderWithQuery(
    <Routes>
      <Route path="/board/:slug/:id" element={<PostView />} />
      <Route path="*" element={<LocationProbe />} />
    </Routes>,
    route,
    { notice: true },
  );
  return f;
}

const calls = (f: ReturnType<typeof mockApi>) => f.mock.calls.map(([r]) => `${r.method} ${new URL(r.url).pathname}`);
const settle = () => act(() => new Promise((r) => setTimeout(r, 30)));

describe("글 보기", () => {
  it("본문은_RichHtml_로_정화해_그린다", async () => {
    // 서버가 정화한 본문이어도 화면은 같은 정화 경로(RichHtml)만 지난다 — 요소로 해석되면 안 되는 문자열을 섞어 본다
    const body = '<p>안녕</p><script>window.__x=1</script><img src="x" onerror="alert(1)"><a href="javascript:alert(1)">링크</a><p onclick="alert(1)">누름</p>';
    renderPost(`/board/free/${U}`, { p: post({ title: "<b>제목</b>", body_html: body, secret: true }) });
    const h1 = await screen.findByRole("heading", { level: 1, name: "<b>제목</b>" });
    await waitFor(() => expect(h1).toHaveFocus());
    await waitFor(() => expect(document.title).toBe("<b>제목</b> – 사이트"));
    const rich = document.querySelector("main .rich")!;
    expect(rich.querySelector("p")?.textContent).toBe("안녕");
    expect(document.querySelector("main script")).toBeNull();
    expect(document.querySelector("[onerror], [onclick]")).toBeNull();
    expect(document.querySelector('a[href^="javascript"]')).toBeNull();
    expect(h1.querySelector("b")).toBeNull();
    const meta = screen.getByText("글쓴이").parentElement!;
    expect(meta).toHaveTextContent(new Date(AT).toLocaleString());
    expect(meta).toHaveTextContent("조회 7");
    expect(meta).toHaveTextContent("비밀글");
    expect(screen.getByRole("link", { name: "목록" })).toHaveAttribute("href", "/board/free");
    // 2-A2 CI 교훈: 긴 제목·이름이 320px 에서 넘치지 않게
    expect(h1).toHaveClass("[overflow-wrap:anywhere]");
    expect(meta).toHaveClass("flex", "flex-wrap", "[overflow-wrap:anywhere]");
  });

  it("이름_없는_글쓴이는_이름_없음이고_비밀글이_아니면_표시가_없다", async () => {
    renderPost(`/board/free/${U}`, { p: post({ author_name: null }) });
    const meta = (await screen.findByText("이름 없음")).parentElement!;
    expect(meta).not.toHaveTextContent("비밀글");
  });

  it("can_edit_이면_수정_링크와_삭제_삭제는_묻고_POST_하나_뒤_목록으로_알림", async () => {
    const f = renderPost(`/board/free/${U}`, { p: post({ can: { edit: true } }) });
    expect(await screen.findByRole("link", { name: "수정" })).toHaveAttribute("href", `/board/free/${U}/edit`);
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "삭제" }));
    const dialog = await screen.findByRole("alertdialog", { name: "글을 지울까요?" });
    expect(dialog).toHaveAccessibleDescription("이 글을 지웁니다. 되돌릴 수 없습니다");
    expect(calls(f).filter((c) => c.startsWith("POST"))).toEqual([]);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    expect(await screen.findByTestId("location")).toHaveTextContent(/^\/board\/free$/);
    expect(screen.getByTestId("notice")).toHaveTextContent("글을 지웠습니다");
    await settle();
    expect(calls(f).filter((c) => c.startsWith("POST"))).toEqual([`POST /api/boards/free/posts/${U}/delete`]);
    // 지운 글을 다시 읽지 않는다(404 깜빡임)
    expect(calls(f).filter((c) => c === `GET /api/boards/free/posts/${U}`)).toHaveLength(1);
  });

  it("can_edit_이_거짓이면_수정_삭제가_없다", async () => {
    for (const can of [{ edit: false }, undefined]) {
      cleanup();
      renderPost(`/board/free/${U}`, { p: post({ can }) });
      await screen.findByRole("heading", { level: 1, name: "첫 글" });
      expect(screen.queryByRole("link", { name: "수정" })).toBeNull();
      expect(screen.queryByRole("button", { name: "삭제" })).toBeNull();
    }
  });

  it("404_면_찾을_수_없습니다이고_형식이_틀린_id_는_요청하지_않는다", async () => {
    renderPost(`/board/free/${U}`, { p: json(404, { status: 404, detail: "글을 찾을 수 없습니다" }) });
    expect(await screen.findByRole("heading", { name: "찾을 수 없습니다" })).toBeInTheDocument();
    expect(document.body.textContent).not.toContain("글을 찾을 수 없습니다");
    expect(document.body.textContent).not.toContain("자유 게시판");

    for (const route of [`/board/free/${U.toUpperCase()}`, "/board/free/not-a-uuid", `/board/free/${U}x`, `/board/Free/${U}`]) {
      cleanup();
      const f = renderPost(route);
      expect(await screen.findByRole("heading", { name: "찾을 수 없습니다" }), route).toBeInTheDocument();
      await settle();
      expect(calls(f).filter((c) => c.includes("/api/boards")), route).toEqual([]);
    }
  });

  it("글_아래에_댓글_구역이_있다", async () => {
    const f = renderPost(`/board/free/${U}`, { comments: () => json(200, { items: [{ id: U, parent_id: null, author_name: "댓글쓴이", body: "댓글 본문", deleted: false, can: { edit: false } }] }) });
    const section = await screen.findByRole("region", { name: "댓글" });
    expect(await within(section).findByText("댓글 본문")).toBeInTheDocument();
    expect(document.querySelector("main")!.contains(section)).toBe(true);
    // 글 GET 은 한 번 — 댓글이 글을 다시 읽지 않는다(조회수)
    await settle();
    expect(calls(f).filter((c) => c === `GET /api/boards/free/posts/${U}`)).toHaveLength(1);
  });

  it("불러오지_못하면_고정_문구이고_서버_detail_을_그리지_않는다", async () => {
    renderPost(`/board/free/${U}`, { p: json(500, { status: 500, detail: "비밀-detail-x" }) });
    expect(await screen.findByRole("alert")).toHaveTextContent("글을 불러오지 못했습니다");
    expect(document.body.textContent).not.toContain("비밀-detail-x");
  });
});

// 공개 묶음을 작게 둔다(1-C2 의 목표). 삭제 확인 대화상자(Radix AlertDialog, 관리자 묶음 크기급)는 작성자에게만 보이는 단추라
// 정적으로 가져오면 모든 방문자의 첫 로드에 실린다 — 2-B 최종 빌드에서 공개 index 가 +49 kB 였다.
describe("보기의 커스텀 필드(2-C)", () => {
  const field = (key: string, type: string, over: Record<string, unknown> = {}) => ({ key, label: key, type, required: false, show_in_list: false, options: [], ...over });

  it("P2C_9_지금_필드의_값을_정의_순서로_dl_에_글자로", async () => {
    const xss = "<img src=x onerror=alert(1)>";
    const fields = [field("site", "url", { label: "누리집" }), field("color", "select", { label: "색" }), field("note", "text", { label: "<i>메모</i>" }),
      field("empty", "text", { label: "빈칸" }), field("multi", "multiselect", { label: "여럿" }), field("bad", "url", { label: "나쁜 주소" })];
    renderPost(`/board/free/${U}`, {
      b: { ...BOARD, fields },
      p: post({ custom_fields: { color: "파랑", multi: ["가", "나"], note: xss, site: "https://x.test/", empty: "", bad: "javascript:alert(1)" } }),
    });
    await screen.findByRole("heading", { level: 1, name: "첫 글" });
    const dl = document.querySelector("main dl")!;
    expect([...dl.querySelectorAll("dt")].map((d) => [d.textContent, d.nextElementSibling?.textContent])).toEqual([
      ["누리집", "https://x.test/"], ["색", "파랑"], ["<i>메모</i>", xss], ["여럿", "가, 나"], ["나쁜 주소", "javascript:alert(1)"],
    ]);
    expect(within(dl as HTMLElement).getByRole("link", { name: "https://x.test/" })).toHaveAttribute("href", "https://x.test/");
    expect(dl.querySelectorAll("a")).toHaveLength(1);
    expect(dl.querySelector("img, i")).toBeNull();
    // 메타 줄과 본문 사이
    expect(dl.nextElementSibling).toHaveClass("rich");
    // 2-A2 CI 교훈: 긴 라벨·값이 넘치지 않게. 라벨 열은 12rem 까지(공백 없는 긴 라벨이 sm 이상에서 넘치지 않게)
    expect(dl).toHaveClass("grid", "[overflow-wrap:anywhere]", "sm:grid-cols-[fit-content(12rem)_minmax(0,1fr)]");
  });

  it("값이_없거나_필드가_없으면_dl_이_없다", async () => {
    renderPost(`/board/free/${U}`, { b: { ...BOARD, fields: [field("color", "text")] }, p: post({ custom_fields: {} }) });
    await screen.findByRole("heading", { level: 1, name: "첫 글" });
    expect(document.querySelector("main dl")).toBeNull();
    cleanup();
    renderPost(`/board/free/${U}`);
    await screen.findByRole("heading", { level: 1, name: "첫 글" });
    expect(document.querySelector("main dl")).toBeNull();
  });
});

describe("보기의 첨부(2-E2)", () => {
  const A1 = "c0000000-0000-4000-8000-0000000000a1";
  const A2 = "c0000000-0000-4000-8000-0000000000a2";

  it("첨부_목록은_이름과_크기를_글자로_보이고_내려받기_링크는_서버_id_로만", async () => {
    renderPost(`/board/free/${U}`, {
      p: post({
        attachments: [
          { id: A1, name: "<script>alert(1)</script>.txt", size: 1536 },
          // 서버 꼴(소문자 UUID)이 아닌 id 의 줄은 그리지 않는다 — 다른 주소를 만들지 않게
          { id: "../admin/x", name: "나쁜 id", size: 1 },
          { id: A1.toUpperCase(), name: "대문자 id", size: 1 },
          { id: A2, name: "표.csv", size: 20971520 },
        ],
      }),
    });
    const section = await screen.findByRole("region", { name: "첨부 파일" });
    const links = within(section).getAllByRole("link");
    expect(links.map((a) => [a.textContent, a.getAttribute("href"), a.hasAttribute("download")])).toEqual([
      ["<script>alert(1)</script>.txt", `/api/attachments/${A1}`, true],
      ["표.csv", `/api/attachments/${A2}`, true],
    ]);
    expect(section.querySelector("script")).toBeNull();
    expect(section).not.toHaveTextContent("id");
    const rows = within(section).getAllByRole("listitem");
    expect(rows.map((r) => r.textContent)).toEqual(["<script>alert(1)</script>.txt1.5 KB", "표.csv20.0 MB"]);
    // 320px: 긴 이름이 넘치지 않게
    expect(rows[0]).toHaveClass("flex-wrap");
    expect(links[0]).toHaveClass("min-w-0", "[overflow-wrap:anywhere]");
    // 본문 아래, 목록·수정 줄 위
    expect(section.previousElementSibling).toHaveClass("rich");

    for (const attachments of [[], undefined]) {
      cleanup();
      renderPost(`/board/free/${U}`, { p: post({ attachments }) });
      await screen.findByRole("heading", { level: 1, name: "첫 글" });
      expect(screen.queryByRole("region", { name: "첨부 파일" })).toBeNull();
    }
  });
});

describe("공개 묶음 크기", () => {
  it("PostView·Comments 는 확인 대화상자·폼·zod 를 정적으로 가져오지 않는다(삭제 단추는 lazy)", () => {
    for (const f of ["src/features/boards/PostView.tsx", "src/features/boards/Comments.tsx"]) {
      const src = readFileSync(f, "utf-8");
      expect(src, f).not.toMatch(/from\s+["']@\/shared\/ui\/(confirm|alert-dialog)["']/);
      expect(src, f).not.toMatch(/from\s+["'](react-hook-form|zod)["']/);
      expect(src, f).toMatch(/lazy[<(]/);
    }
    // 댓글 삭제 단추는 lazy 로만, chunk 를 못 받으면 단추만 없다(2-B M-3)
    const comments = readFileSync("src/features/boards/Comments.tsx", "utf-8");
    expect(comments).not.toMatch(/from\s+["']\.\/DeleteCommentButton["']/);
    expect(comments).toMatch(/lazy(<.*>)?\(\(\) => import\("\.\/DeleteCommentButton"\)\.catch\(/);
  });

  it("PostView_BoardListPage_CustomFieldValue_는_동적_폼과_zod_를_가져오지_않는다", () => {
    // 해석 22: 동적 폼·zod 스키마는 lazy 쓰기 화면만 싣는다
    for (const f of ["src/features/boards/PostView.tsx", "src/features/boards/BoardListPage.tsx", "src/shared/ui/CustomFieldValue.tsx"]) {
      const src = readFileSync(f, "utf-8");
      expect(src, f).not.toMatch(/from\s+["']zod["']/);
      expect(src, f).not.toMatch(/shared\/lib\/customFields/);
      expect(src, f).not.toMatch(/CustomFieldsForm/);
    }
    expect(readFileSync("src/shared/ui/CustomFieldValue.tsx", "utf-8")).toMatch(/shared\/lib\/linkHref/);
  });
});
