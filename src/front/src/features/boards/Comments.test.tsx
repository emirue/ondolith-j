import { act, cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { fakeTurnstile, json, mockApi, renderWithQuery } from "@/test-api";
import { Comments } from "./Comments";
import { usePosts } from "./queries";

afterEach(() => {
  vi.unstubAllGlobals();
  cleanup();
});

const U = "a0000000-0000-4000-8000-00000000000f";
const C1 = "c0000000-0000-4000-8000-000000000001";
const C2 = "c0000000-0000-4000-8000-000000000002";
const C3 = "c0000000-0000-4000-8000-000000000003";
const C4 = "c0000000-0000-4000-8000-000000000004";
const C5 = "c0000000-0000-4000-8000-000000000005";
const AT = "2026-12-01T01:02:03Z";
const LIST = `/api/boards/free/posts/${U}/comments`;
const BOARD = { slug: "free", name: "자유", skin: "default", per_page: 20, allow_secret: false, allow_comments: true, can: { write: true, comment: true } };
const ME = { user: { email: "member@ondolith.test" }, can: {} };

const item = (id: string, over: Record<string, unknown> = {}) => ({
  id, parent_id: null, author_name: "남", body: "본문", created_at: AT, updated_at: AT, deleted: false, can: { edit: false }, ...over,
});
// 내 최상위(C1) 아래 남의 답글(C2), 툼스톤 최상위(C3 — 서버는 body "" · 이름 null 을 주지만 화면이 그 칸을 보지 않는지 일부러 채운다) 아래 내 답글(C4)
const ITEMS = [
  item(C1, { author_name: "나", body: "첫 댓글", can: { edit: true } }),
  item(C2, { parent_id: C1, author_name: "남", body: "남의 답글" }),
  item(C3, { deleted: true, author_name: "숨은 이름", body: "남은 본문", can: { edit: true } }),
  item(C4, { parent_id: C3, author_name: "나", body: "내 답글", can: { edit: true } }),
];

const problem = (status: number, body: unknown) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });
const NO_CONTENT = () => new Response(null, { status: 204 });

type Sent = { path: string; body: string };

/** 글 목록 쿼리를 살려 둔다 — 댓글을 쓴 뒤 그 목록(댓글 수)을 다시 읽는지 센다 */
function PostsProbe() {
  usePosts("free", null, null);
  return null;
}

function renderComments({
  list = (): Response => json(200, { items: ITEMS }),
  board = BOARD as unknown,
  me = ME as unknown,
  post = (_path: string): Response => NO_CONTENT(),
  site = null as Record<string, unknown> | null,
} = {}) {
  const sent: Sent[] = [];
  const f = mockApi(async (req) => {
    const { pathname } = new URL(req.url);
    if (pathname === "/api/me") return json(200, me);
    if (pathname === "/api/site" && site) return json(200, site);
    if (req.method === "GET" && pathname === LIST) return list();
    if (req.method === "GET" && pathname === "/api/boards/free/posts") return json(200, { items: [], total: 0, page: 1, last_page: 1 });
    if (req.method === "POST") {
      sent.push({ path: pathname, body: await req.text() });
      return post(pathname);
    }
    return json(404, { status: 404, detail: "x" });
  });
  renderWithQuery(
    <>
      <Comments slug="free" id={U} board={board as Parameters<typeof Comments>[0]["board"]} />
      <PostsProbe />
    </>,
    `/board/free/${U}`,
    { notice: true },
  );
  const gets = (path: string) => f.mock.calls.filter(([r]) => r.method === "GET" && new URL(r.url).pathname === path).length;
  return { sent, gets };
}

// 없으면 던진다 — waitFor(() => li(…)) 가 그릴 때까지 기다린다
const li = (id: string) => {
  const e = document.getElementById(`comment-${id}`);
  if (!e) throw new Error(`comment-${id} 없음`);
  return e;
};
const settle = () => act(() => new Promise((r) => setTimeout(r, 30)));

describe("댓글(P-208~210)", () => {
  it("P2D_4_본문과_이름의_script_는_글자로_보인다", async () => {
    const body = "<script>alert(1)</script>";
    const name = "<b>x</b>";
    renderComments({ list: () => json(200, { items: [item(C1, { body, author_name: name })] }) });
    const row = await waitFor(() => li(C1));
    expect(within(row).getByText(body)).toBeInTheDocument();
    expect(within(row).getByText(name)).toBeInTheDocument();
    expect(row.querySelector("script, b")).toBeNull();
  });

  it("최상위_아래에_답글을_그리고_툼스톤은_삭제된_댓글입니다", async () => {
    renderComments();
    const section = await screen.findByRole("region", { name: "댓글" });
    const top = within(section).getAllByRole("list")[0]!;
    const tops = [...top.children].map((e) => e.id);
    expect(tops).toEqual([`comment-${C1}`, `comment-${C3}`]);
    expect(li(C1).querySelector("ul")!.querySelector(`#comment-${C2}`)).not.toBeNull();
    expect(li(C3).querySelector("ul")!.querySelector(`#comment-${C4}`)).not.toBeNull();
    // 툼스톤은 글자 하나뿐 — 남은 본문·이름·단추를 그리지 않는다(작성자 표시 규칙)
    const tomb = li(C3);
    const own = tomb.querySelector("ul")!;
    expect(tomb.textContent!.replace(own.textContent!, "")).toBe("삭제된 댓글입니다");
    expect(within(li(C1)).getByText("첫 댓글")).toBeInTheDocument();
    expect(within(li(C1)).getAllByText(new Date(AT).toLocaleString()).length).toBeGreaterThan(0);
    expect(li(C1)).toHaveAttribute("tabindex", "-1");
  });

  it("이름이_없으면_이름_없음이고_빈_목록은_댓글이_없습니다", async () => {
    renderComments({ list: () => json(200, { items: [item(C1, { author_name: null })] }) });
    expect(await within(await waitFor(() => li(C1))).findByText("이름 없음")).toBeInTheDocument();
    cleanup();
    renderComments({ list: () => json(200, { items: [] }) });
    expect(await screen.findByText("댓글이 없습니다")).toBeInTheDocument();
  });

  // 2-A2 CI 교훈: Linux 글꼴의 320px 에서 넘치지 않게 — 들여쓰기는 한 단계(서버가 답글의 답글을 받지 않는다)이고 긴 글은 줄바꿈된다
  it("줄바꿈_클래스이고_들여쓰기는_한_단계뿐이다", async () => {
    // 답글의 답글(C5 — 서버가 만들지 않는 꼴)은 더 들여 그리지 않는다
    renderComments({ list: () => json(200, { items: [...ITEMS, item(C5, { parent_id: C2, body: "깊은 답글" })] }) });
    const section = await screen.findByRole("region", { name: "댓글" });
    await waitFor(() => li(C1));
    expect(section.querySelectorAll("ul ul ul")).toHaveLength(0);
    expect(document.getElementById(`comment-${C5}`)).toBeNull();
    const nested = li(C1).querySelector("ul")!;
    expect(nested).toHaveClass("ml-4");
    expect(nested.className).not.toMatch(/\bml-(?!4\b)|\bpl-(?:[5-9]|\d\d)/);
    expect(within(li(C1)).getByText("첫 댓글")).toHaveClass("whitespace-pre-wrap", "[overflow-wrap:anywhere]");
    const name = within(li(C1)).getByText("나");
    expect(name).toHaveClass("min-w-0");
    expect(name.parentElement).toHaveClass("flex", "flex-wrap", "[overflow-wrap:anywhere]");
    expect(li(C1)).toHaveClass("min-w-0");
    expect(within(li(C1)).getByRole("button", { name: "답글" }).parentElement).toHaveClass("flex", "flex-wrap");
    expect(within(section).getByRole("textbox", { name: "댓글" })).toHaveClass("w-full");
  });

  it("작성은_body_를_보내고_칸을_비우며_목록과_글_목록을_다시_읽는다", async () => {
    const { sent, gets } = renderComments({ post: () => json(201, { id: C5 }) });
    const box = await screen.findByRole("textbox", { name: "댓글" });
    await waitFor(() => expect(gets("/api/boards/free/posts")).toBe(1));
    const u = userEvent.setup();
    await u.type(box, "첫 댓글");
    await u.click(screen.getByRole("button", { name: "등록" }));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("댓글을 등록했습니다"));
    expect(sent).toEqual([{ path: LIST, body: JSON.stringify({ body: "첫 댓글" }) }]);
    expect(JSON.parse(sent[0]!.body)).toEqual({ body: "첫 댓글" });
    expect(box).toHaveValue("");
    await waitFor(() => expect(gets(LIST)).toBe(2));
    await waitFor(() => expect(gets("/api/boards/free/posts")).toBe(2));
  });

  // 6-C(FR-216): 작성·답글(둘 다 작성 API)에만 숨은 칸이 있고 채우면 실린다. 수정 API 는 받지 않아 수정 폼에는 없다.
  // 서버의 422(errors 없음)는 useSave 가 detail 을 그린다
  // 6-G(FR-216): 최상위 댓글과 답글은 위젯의 토큰을 싣고, 보낸 뒤마다 그 위젯을 새로 고친다. 수정 폼에는 위젯이 없다
  it("Turnstile_이_켜지면_작성과_답글에만_위젯이_있고_토큰을_실으며_보낸_뒤_새로_고친다", async () => {
    const { widget, pass } = fakeTurnstile();
    const REJECTED = "자동 입력 방지 확인을 통과하지 못했습니다. 다시 시도하세요.";
    const { sent } = renderComments({ site: { name: "사이트", turnstile_site_key: "0x-fake-site" }, post: () => json(422, { status: 422, detail: REJECTED }) });
    const box = await screen.findByRole("textbox", { name: "댓글" });
    const u = userEvent.setup();
    await waitFor(() => expect(widget.render).toHaveBeenCalledTimes(1));
    expect(box.closest("form")!.contains(widget.render.mock.calls[0]![0])).toBe(true);
    pass(0, "tok-1");
    await u.type(box, "첫 댓글");
    await u.click(within(box.closest("form")!).getByRole("button", { name: "등록" }));
    expect(await screen.findByText(REJECTED)).toBeInTheDocument();
    expect(widget.reset).toHaveBeenLastCalledWith("w1");
    await u.click(within(li(C1)).getByRole("button", { name: "답글" }));
    const reply = within(li(C1)).getByRole("textbox", { name: "답글" }).closest("form")!;
    await waitFor(() => expect(widget.render).toHaveBeenCalledTimes(2));
    expect(reply.contains(widget.render.mock.calls[1]![0])).toBe(true);
    pass(1, "tok-2");
    await u.type(within(reply).getByRole("textbox"), "답글");
    await u.click(within(reply).getByRole("button", { name: "등록" }));
    await waitFor(() => expect(sent).toHaveLength(2));
    await waitFor(() => expect(widget.reset).toHaveBeenLastCalledWith("w2"));
    expect(sent.map((s) => JSON.parse(s.body))).toEqual([
      { body: "첫 댓글", "cf-turnstile-response": "tok-1" },
      { body: "답글", parent_id: C1, "cf-turnstile-response": "tok-2" },
    ]);
    await u.click(within(reply).getByRole("button", { name: "취소" }));
    expect(widget.remove).toHaveBeenCalledWith("w2");
    await u.click(within(li(C1)).getByRole("button", { name: "수정" }));
    await settle();
    expect(widget.render).toHaveBeenCalledTimes(2);
  });

  it("숨은_칸은_작성과_답글에만_있고_채우면_website_url_로_실리며_422_는_서버_문구를_보인다", async () => {
    const REJECTED = "자동 입력 방지 확인을 통과하지 못했습니다. 다시 시도하세요.";
    const { sent } = renderComments({ post: () => json(422, { status: 422, detail: REJECTED }) });
    const box = await screen.findByRole("textbox", { name: "댓글" });
    const u = userEvent.setup();
    const trapIn = (e: Element) => e.querySelector<HTMLInputElement>('input[name="website-url"]');
    const form = box.closest("form")!;
    expect(trapIn(form)).not.toBeNull();
    expect(trapIn(form)).toHaveAttribute("tabindex", "-1");
    expect(trapIn(form)!.closest('[aria-hidden="true"]')).not.toBeNull();
    await u.type(box, "스팸");
    fireEvent.change(trapIn(form)!, { target: { value: "http://spam.example/" } });
    await u.click(within(form).getByRole("button", { name: "등록" }));
    expect(await screen.findByText(REJECTED)).toBeInTheDocument();
    expect(box).toHaveValue("스팸");
    await u.click(within(li(C1)).getByRole("button", { name: "답글" }));
    const reply = within(li(C1)).getByRole("textbox", { name: "답글" }).closest("form")!;
    await u.type(within(reply).getByRole("textbox"), "답글 스팸");
    fireEvent.change(trapIn(reply)!, { target: { value: "http://spam.example/r" } });
    await u.click(within(reply).getByRole("button", { name: "등록" }));
    await waitFor(() => expect(sent).toHaveLength(2));
    expect(sent.map((s) => JSON.parse(s.body))).toEqual([
      { body: "스팸", "website-url": "http://spam.example/" },
      { body: "답글 스팸", parent_id: C1, "website-url": "http://spam.example/r" },
    ]);
    await u.click(within(reply).getByRole("button", { name: "취소" }));
    await u.click(within(li(C1)).getByRole("button", { name: "수정" }));
    expect(trapIn(within(li(C1)).getByRole("textbox", { name: "댓글 수정" }).closest("form")!)).toBeNull();
  });

  it("답글은_그_자리_폼이고_parent_id_를_보낸다", async () => {
    const { sent, gets } = renderComments({ post: () => json(201, { id: C5 }) });
    await waitFor(() => li(C1));
    // 툼스톤·답글에는 「답글」이 없다 — 최상위 C1 하나뿐
    expect(screen.getAllByRole("button", { name: "답글" })).toHaveLength(1);
    const u = userEvent.setup();
    await u.click(within(li(C1)).getByRole("button", { name: "답글" }));
    const box = within(li(C1)).getByRole("textbox", { name: "답글" });
    expect(box).toHaveFocus();
    await u.type(box, "답글 하나");
    await u.click(within(li(C1)).getByRole("button", { name: "등록" }));
    await waitFor(() => expect(li(C1)).toHaveFocus());
    expect(within(li(C1)).queryByRole("textbox", { name: "답글" })).toBeNull();
    expect(screen.getByTestId("notice")).toHaveTextContent("댓글을 등록했습니다");
    expect(sent).toEqual([{ path: LIST, body: expect.any(String) }]);
    expect(JSON.parse(sent[0]!.body)).toEqual({ body: "답글 하나", parent_id: C1 });
    await waitFor(() => expect(gets(LIST)).toBe(2));
    // 취소도 부모로
    await u.click(within(li(C1)).getByRole("button", { name: "답글" }));
    await u.click(within(li(C1)).getByRole("button", { name: "취소" }));
    expect(li(C1)).toHaveFocus();
    expect(sent).toHaveLength(1);
  });

  it("can_comment_가_거짓이면_폼_대신_안내_한_줄", async () => {
    const hint = async () => {
      const section = await screen.findByRole("region", { name: "댓글" });
      await waitFor(() => li(C1));
      expect(within(section).queryByRole("textbox")).toBeNull();
      expect(within(section).queryByRole("button", { name: "답글" })).toBeNull();
      expect(within(section).queryByRole("button", { name: "등록" })).toBeNull();
      return section;
    };
    // 끈 게시판 — 로그인했어도
    renderComments({ board: { ...BOARD, allow_comments: false, can: { write: true, comment: false } } });
    expect(await hint()).toHaveTextContent("댓글을 받지 않는 게시판입니다");
    cleanup();
    // 익명 — 지금 주소로 돌아오는 로그인 링크
    renderComments({ board: { ...BOARD, can: { write: false, comment: false } }, me: { can: {} } });
    const anon = await hint();
    await waitFor(() => expect(anon).toHaveTextContent("로그인하면 댓글을 쓸 수 있습니다"));
    expect(within(anon).getByRole("link", { name: "로그인" })).toHaveAttribute("href", `/login?next=${encodeURIComponent(`/board/free/${U}`)}`);
    cleanup();
    // 그 밖(로그인했고 권한 없음). 응답에 can.comment 가 없어도 거짓이다
    for (const can of [{ write: true, comment: false }, { write: true }, undefined]) {
      cleanup();
      renderComments({ board: { ...BOARD, can } });
      const other = await hint();
      await waitFor(() => expect(other).toHaveTextContent("댓글을 쓸 수 없습니다"));
      expect(other).not.toHaveTextContent("로그인하면");
      expect(other).not.toHaveTextContent("받지 않는");
    }
  });

  it("자기_댓글만_수정_삭제가_있고_툼스톤에는_없다", async () => {
    renderComments();
    await waitFor(() => li(C1));
    for (const mine of [C1, C4]) {
      expect(within(li(mine)).getAllByRole("button", { name: "수정" }).length).toBeGreaterThan(0);
      expect(await within(li(mine)).findAllByRole("button", { name: "삭제" })).not.toHaveLength(0);
    }
    // 남의 답글과 툼스톤(can.edit 이 참이어도)
    expect(within(li(C2)).queryByRole("button", { name: "수정" })).toBeNull();
    expect(within(li(C2)).queryByRole("button", { name: "삭제" })).toBeNull();
    const tomb = li(C3);
    const own = [...tomb.querySelectorAll("button")].filter((b) => !tomb.querySelector("ul")!.contains(b));
    expect(own).toEqual([]);
    expect(screen.getAllByRole("button", { name: "수정" })).toHaveLength(2);
    expect(screen.getAllByRole("button", { name: "삭제" })).toHaveLength(2);
  });

  it("인라인_수정_저장_뒤_초점이_그_댓글로_돌아오고_취소도_같다", async () => {
    const { sent, gets } = renderComments();
    await waitFor(() => li(C4));
    const u = userEvent.setup();
    await u.click(within(li(C4)).getByRole("button", { name: "수정" }));
    const box = within(li(C4)).getByRole("textbox", { name: "댓글 수정" });
    expect(box).toHaveFocus();
    expect(box).toHaveValue("내 답글");
    await u.clear(box);
    await u.type(box, "고친 답글");
    await u.click(within(li(C4)).getByRole("button", { name: "저장" }));
    await waitFor(() => expect(li(C4)).toHaveFocus());
    expect(screen.getByTestId("notice")).toHaveTextContent("댓글을 고쳤습니다");
    expect(sent).toEqual([{ path: `/api/comments/${C4}`, body: JSON.stringify({ body: "고친 답글" }) }]);
    await waitFor(() => expect(gets(LIST)).toBe(2));
    // 취소: 보내지 않고 그 댓글로
    await u.click(within(li(C1)).getByRole("button", { name: "수정" }));
    expect(within(li(C1)).getByRole("textbox", { name: "댓글 수정" })).toHaveFocus();
    await u.click(within(li(C1)).getByRole("button", { name: "취소" }));
    expect(li(C1)).toHaveFocus();
    expect(within(li(C1)).queryByRole("textbox")).toBeNull();
    expect(within(li(C1)).getByText("첫 댓글")).toBeInTheDocument();
    expect(sent).toHaveLength(1);
  });

  it("서버_422_body_는_칸_옆이고_초점이_가며_409_는_서버_문구_알림", async () => {
    let reply = 0;
    renderComments({
      post: (path) => {
        if (path === LIST && reply++ === 0) return problem(422, { status: 422, errors: { body: "2,000자 이하" } });
        if (path === LIST) return problem(422, { status: 422, errors: { parent_id: "답글을 달 수 없는 댓글입니다" } });
        return NO_CONTENT();
      },
    });
    const box = await screen.findByRole("textbox", { name: "댓글" });
    const u = userEvent.setup();
    await u.type(box, "긴 글");
    await u.click(screen.getByRole("button", { name: "등록" }));
    await waitFor(() => expect(box).toHaveFocus());
    expect(box).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByText("2,000자 이하")).toHaveAttribute("id", box.getAttribute("aria-describedby"));
    expect(box).toHaveValue("긴 글");
    expect(screen.queryByRole("alert")).toBeNull();
    // 답글의 errors.parent_id 도 그 칸 옆
    await u.click(within(li(C1)).getByRole("button", { name: "답글" }));
    const r = within(li(C1)).getByRole("textbox", { name: "답글" });
    await u.type(r, "답");
    await u.click(within(li(C1)).getByRole("button", { name: "등록" }));
    await waitFor(() => expect(r).toHaveAccessibleDescription("답글을 달 수 없는 댓글입니다"));
    expect(r).toHaveFocus();
    cleanup();
    vi.unstubAllGlobals();
    renderComments({ post: () => problem(409, { status: 409, detail: "댓글을 받지 않는 게시판입니다" }) });
    const box2 = await screen.findByRole("textbox", { name: "댓글" });
    await u.type(box2, "늦은 댓글");
    await u.click(screen.getByRole("button", { name: "등록" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("댓글을 받지 않는 게시판입니다");
    expect(box2).toHaveValue("늦은 댓글");
  });

  // Review Focus 5: 다른 곳에서 지워지거나 숨겨진 댓글을 고쳐 저장한다
  it("수정_저장이_404_면_알림이고_목록을_다시_읽는다", async () => {
    let lists = 0;
    const { sent, gets } = renderComments({
      // 두 번째 목록에는 그 댓글이 없다(행이 지워졌다) — 알림이 그 줄과 함께 사라지면 안 된다
      list: () => json(200, { items: lists++ === 0 ? ITEMS : ITEMS.filter((c) => c.id !== C1 && c.id !== C2) }),
      post: () => problem(404, { status: 404, detail: "댓글을 찾을 수 없습니다" }),
    });
    await waitFor(() => li(C1));
    const u = userEvent.setup();
    await u.click(within(li(C1)).getByRole("button", { name: "수정" }));
    await u.type(within(li(C1)).getByRole("textbox", { name: "댓글 수정" }), " 더");
    await u.click(within(li(C1)).getByRole("button", { name: "저장" }));
    await waitFor(() => expect(gets(LIST)).toBe(2));
    await waitFor(() => expect(document.getElementById(`comment-${C1}`)).toBeNull());
    expect(screen.getByRole("alert")).toHaveTextContent("댓글을 찾을 수 없습니다");
    expect(sent).toHaveLength(1);
  });

  it("삭제는_묻고_POST_하나_뒤_목록을_다시_읽는다", async () => {
    const { sent, gets } = renderComments();
    await waitFor(() => li(C1));
    const u = userEvent.setup();
    await u.click(await within(li(C1)).findByRole("button", { name: "삭제" }));
    const dialog = await screen.findByRole("alertdialog", { name: "댓글을 지울까요?" });
    expect(dialog).toHaveAccessibleDescription("이 댓글을 지웁니다. 답글이 달린 댓글은 「삭제된 댓글입니다」로 남습니다");
    // 묻기 전에는 보내지 않는다
    expect(sent).toEqual([]);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("댓글을 지웠습니다"));
    expect(sent.map((s) => s.path)).toEqual([`/api/comments/${C1}/delete`]);
    await waitFor(() => expect(gets(LIST)).toBe(2));
  });

  it("목록_404_면_아무것도_그리지_않고_실패면_고정_문구", async () => {
    const { gets } = renderComments({ list: () => json(404, { status: 404, detail: "글을 찾을 수 없습니다" }) });
    await waitFor(() => expect(gets(LIST)).toBe(1));
    await settle();
    expect(screen.queryByRole("region", { name: "댓글" })).toBeNull();
    expect(document.body.textContent).not.toContain("글을 찾을 수 없습니다");
    expect(document.body.textContent).not.toContain("댓글");
    cleanup();
    vi.unstubAllGlobals();
    renderComments({ list: () => json(500, { status: 500, detail: "비밀-detail-x" }) });
    expect(await screen.findByRole("alert")).toHaveTextContent("댓글을 불러오지 못했습니다");
    expect(document.body.textContent).not.toContain("비밀-detail-x");
  });
});
