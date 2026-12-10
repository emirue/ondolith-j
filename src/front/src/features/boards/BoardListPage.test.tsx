import { act, cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, LocationProbe, mockApi, renderWithQuery } from "@/test-api";
import { BoardListPage } from "./BoardListPage";

afterEach(() => {
  vi.unstubAllGlobals();
  cleanup();
  document.head.querySelectorAll("title").forEach((t) => t.remove());
});

const U1 = "00000000-0000-4000-8000-000000000001";
const U2 = "00000000-0000-4000-8000-000000000002";
const U3 = "00000000-0000-4000-8000-000000000003";
const AT = "2026-12-01T01:02:03Z";
const XSS = "<img src=x onerror=alert(1)>";

type Board = { slug: string; name: string; skin: string; per_page: number; allow_secret: boolean; list_style?: string; can?: { write: boolean }; fields?: unknown[] };
const board = (over: Partial<Board> = {}): Board => ({ slug: "free", name: "자유 게시판", skin: "default", per_page: 20, allow_secret: false, can: { write: false }, ...over });
const item = (over: Record<string, unknown> = {}) => ({ id: U1, title: "첫 글", author_name: "홍길동", created_at: AT, view_count: 3, pinned: false, secret: false, ...over });
const list = (items: unknown[], over: Record<string, unknown> = {}) => ({ items, total: items.length, page: 1, last_page: 1, ...over });

function renderList(route: string, { b = board() as Board | Response, posts = list([item()]) as unknown } = {}) {
  const f = mockApi((req) => {
    const { pathname } = new URL(req.url);
    if (pathname === "/api/site") return json(200, { name: "사이트", type: "cms" });
    if (pathname === "/api/boards/free") return b instanceof Response ? b : json(200, b);
    if (pathname === "/api/boards/free/posts") return posts instanceof Response ? posts : json(200, posts);
    return json(404, { status: 404, detail: "x" });
  });
  renderWithQuery(
    <>
      <Routes>
        <Route path="/board/:slug" element={<BoardListPage />} />
        <Route path="*" element={null} />
      </Routes>
      <LocationProbe />
    </>,
    route,
  );
  return f;
}

const paths = (f: ReturnType<typeof mockApi>) => f.mock.calls.map(([r]) => new URL(r.url).pathname);
const settle = () => act(() => new Promise((r) => setTimeout(r, 30)));
const rows = () => within(screen.getByRole("list", { name: "글 목록" })).getAllByRole("listitem");

describe("게시판 목록", () => {
  it("목록은_제목_링크_글쓴이_날짜_조회이고_공지와_비밀글은_글자", async () => {
    renderList("/board/free", {
      posts: list([item({ title: "공지 글", pinned: true }), item({ id: U2, title: "비밀 글", secret: true, view_count: 12 }), item({ id: U3, title: "보통 글" })]),
    });
    const h1 = await screen.findByRole("heading", { level: 1, name: "자유 게시판" });
    await waitFor(() => expect(h1).toHaveFocus());
    await waitFor(() => expect(document.title).toBe("자유 게시판 – 사이트"));
    expect(await screen.findByText("전체 3건")).toBeInTheDocument();
    const [pinned, secret, plain] = rows();
    expect(within(pinned!).getByRole("link", { name: "공지 글" })).toHaveAttribute("href", `/board/free/${U1}`);
    expect(pinned).toHaveTextContent("공지");
    expect(pinned).not.toHaveTextContent("비밀글");
    expect(within(secret!).getByRole("link", { name: "비밀 글" })).toHaveAttribute("href", `/board/free/${U2}`);
    expect(secret).toHaveTextContent("비밀글");
    expect(secret).toHaveTextContent("12");
    expect(plain).not.toHaveTextContent(/공지|비밀글/);
    expect(plain).toHaveTextContent("홍길동");
    expect(plain).toHaveTextContent(new Date(AT).toLocaleDateString());
    // 칸마다 화면 낭독기용 이름표, 머리 줄은 숨긴다(해석 22)
    expect([...plain!.querySelectorAll(".sr-only")].map((s) => s.textContent?.trim())).toEqual(["제목", "글쓴이", "날짜", "조회"]);
    const head = document.querySelector('main [aria-hidden="true"]');
    expect([...(head?.children ?? [])].map((c) => c.textContent)).toEqual(["제목", "글쓴이", "날짜", "조회"]);
  });

  it("목록은_글_보기를_요청하지_않는다", async () => {
    // 조회수는 글 보기 GET 만 센다(BQ21) — 목록이 글을 미리 읽으면 열지 않은 글이 오른다
    const f = renderList("/board/free", { posts: list([item(), item({ id: U2, title: "둘째" })]) });
    const link = await screen.findByRole("link", { name: "첫 글" });
    fireEvent.mouseEnter(link);
    fireEvent.focus(link);
    await settle();
    expect([...new Set(paths(f))].sort()).toEqual(["/api/boards/free", "/api/boards/free/posts", "/api/site"]);
  });

  it("글이_없으면_글이_없습니다이고_쪽_이동이_없다", async () => {
    renderList("/board/free", { posts: list([]) });
    expect(await screen.findByText("글이 없습니다")).toBeInTheDocument();
    expect(screen.getByText("전체 0건")).toBeInTheDocument();
    expect(screen.queryByRole("navigation", { name: "쪽 이동" })).toBeNull();
  });

  it("이름_없는_글쓴이는_이름_없음", async () => {
    renderList("/board/free", { posts: list([item({ author_name: null })]) });
    await screen.findByRole("link", { name: "첫 글" });
    expect(rows()[0]).toHaveTextContent("이름 없음");
  });

  it("제목은_글자로_그리고_제목과_글쓴이는_줄바꿈된다", async () => {
    const long = "a".repeat(100);
    renderList("/board/free", { b: board({ name: "b".repeat(100) }), posts: list([item({ title: XSS, author_name: long })]) });
    const link = await screen.findByRole("link", { name: XSS });
    expect(link.textContent).toBe(XSS);
    expect(document.querySelector("img")).toBeNull();
    // 2-A2 CI 교훈: Linux 글꼴의 320px 에서 공백 없는 긴 글자가 넘친다 — 클래스로 고정한다
    expect(link).toHaveClass("[overflow-wrap:anywhere]");
    expect(screen.getByText(long)).toHaveClass("[overflow-wrap:anywhere]");
    expect(screen.getByRole("heading", { level: 1 })).toHaveClass("[overflow-wrap:anywhere]");
    expect(rows()[0]).toHaveClass("flex", "flex-wrap");
    expect(screen.getByText("전체 1건").parentElement).toHaveClass("flex", "flex-wrap");
  });

  it("can_write_면_글쓰기_링크가_있고_아니면_없다", async () => {
    renderList("/board/free", { b: board({ can: { write: true } }) });
    expect(await screen.findByRole("link", { name: "글쓰기" })).toHaveAttribute("href", "/board/free/write");
    for (const b of [board({ can: { write: false } }), board({ can: undefined })]) {
      cleanup();
      renderList("/board/free", { b });
      await screen.findByRole("link", { name: "첫 글" });
      expect(screen.queryByRole("link", { name: "글쓰기" })).toBeNull();
    }
  });

  it("주소의_page_sort_를_그대로_보내고_응답의_page_를_현재_쪽으로_그린다", async () => {
    const f = renderList("/board/free?page=999&sort=views", { posts: list([item()], { total: 70, page: 4, last_page: 4 }) });
    const nav = await screen.findByRole("navigation", { name: "쪽 이동" });
    const sent = new URL(f.mock.calls.map(([r]) => r).find((r) => new URL(r.url).pathname === "/api/boards/free/posts")!.url);
    expect(sent.searchParams.get("page")).toBe("999");
    expect(sent.searchParams.get("sort")).toBe("views");
    expect(within(nav).getByRole("link", { name: "4" })).toHaveAttribute("aria-current", "page");
    // 쪽 링크는 정렬을 잃지 않는다
    expect(within(nav).getByRole("link", { name: "1" })).toHaveAttribute("href", "/board/free?page=1&sort=views");
    expect(screen.getByLabelText("정렬")).toHaveValue("views");

    cleanup();
    const g = renderList("/board/free");
    await screen.findByRole("link", { name: "첫 글" });
    const bare = new URL(g.mock.calls.map(([r]) => r).find((r) => new URL(r.url).pathname === "/api/boards/free/posts")!.url);
    expect([...bare.searchParams.keys()]).toEqual([]);
    expect(screen.getByLabelText("정렬")).toHaveValue("latest");
  });

  it("정렬을_고르면_주소의_sort_가_바뀌고_page_가_빠진다", async () => {
    const f = renderList("/board/free?page=2&sort=views", { posts: list([item()], { total: 30, page: 2, last_page: 2 }) });
    const select = await screen.findByLabelText("정렬");
    expect([...select.querySelectorAll("option")].map((o) => [o.value, o.textContent])).toEqual([["latest", "최신순"], ["views", "조회순"], ["title", "제목순"]]);
    await userEvent.setup().selectOptions(select, "제목순");
    await waitFor(() => expect(screen.getByTestId("location")).toHaveTextContent(/^\/board\/free\?sort=title$/));
    await waitFor(() => expect(f.mock.calls.some(([r]) => r.url.endsWith("/api/boards/free/posts?sort=title"))).toBe(true));
  });

  it("게시판_404_면_찾을_수_없습니다이고_형식이_틀린_슬러그는_요청하지_않는다", async () => {
    const gone = () => json(404, { status: 404, detail: "게시판을 찾을 수 없습니다" });
    renderList("/board/free", { b: gone(), posts: gone() });
    expect(await screen.findByRole("heading", { name: "찾을 수 없습니다" })).toBeInTheDocument();
    expect(document.body.textContent).not.toContain("게시판을 찾을 수 없습니다");

    // 정의는 왔는데 목록이 404(그사이 못 읽게 됨) — 게시판 이름도 보이지 않는다
    cleanup();
    renderList("/board/free", { posts: gone() });
    expect(await screen.findByRole("heading", { name: "찾을 수 없습니다" })).toBeInTheDocument();
    await settle();
    expect(document.body.textContent).not.toContain("자유 게시판");

    // 정의만 404 — 목록 응답의 글 제목도 보이지 않는다
    cleanup();
    renderList("/board/free", { b: gone() });
    expect(await screen.findByRole("heading", { name: "찾을 수 없습니다" })).toBeInTheDocument();
    await settle();
    expect(document.body.textContent).not.toContain("첫 글");

    for (const slug of ["Free", "a_b", "-a", "a".repeat(65), "%ED%95%9C"]) {
      cleanup();
      const f = renderList(`/board/${slug}`);
      expect(await screen.findByRole("heading", { name: "찾을 수 없습니다" }), slug).toBeInTheDocument();
      await settle();
      expect(paths(f).filter((p) => p.startsWith("/api/boards")), slug).toEqual([]);
    }
  });

  it("불러오지_못하면_고정_문구이고_서버_detail_을_그리지_않는다", async () => {
    renderList("/board/free", { posts: json(500, { status: 500, detail: "비밀-detail-x" }) });
    expect(await screen.findByRole("alert")).toHaveTextContent("게시판을 불러오지 못했습니다");
    expect(document.body.textContent).not.toContain("비밀-detail-x");
  });

  it("모양은_게시판_skin_의_main_클래스", async () => {
    renderList("/board/free", { b: board({ skin: "wide" }) });
    await screen.findByRole("link", { name: "첫 글" });
    expect(screen.getByRole("main")).toHaveClass("mx-auto", "max-w-5xl", "p-6");
    cleanup();
    renderList("/board/free", { b: board({ skin: "future" }) });
    await screen.findByRole("link", { name: "첫 글" });
    expect(screen.getByRole("main")).toHaveClass("mx-auto", "max-w-2xl", "p-6");
  });
});

const field = (key: string, type: string, over: Record<string, unknown> = {}) => ({ key, label: key, type, required: false, show_in_list: true, options: [], ...over });

describe("목록의 커스텀 필드(2-C)", () => {
  it("P2C_9_목록_표시_필드는_제목_아래_라벨_값이고_글자로_그린다", async () => {
    // 해석 14(Ruling 후보): 열이 아니라 제목 칸 둘째 줄의 「라벨 값」 짝. 정의 순서, 값이 있는 것만
    const fields = [field("color", "select", { label: "색" }), field("site", "url", { label: "누리집" }), field("hidden", "text", { label: "숨김", show_in_list: false }),
      field("xss", "text", { label: "<b>표</b>" }), field("none", "text", { label: "빈" })];
    renderList("/board/free", {
      b: board({ fields }),
      posts: list([item({ fields: { xss: XSS, site: "javascript:x", color: "파랑", hidden: "숨은 값" } }), item({ id: U2, fields: {} }), item({ id: U3 })]),
    });
    await screen.findByRole("list", { name: "글 목록" });
    const [first, second, third] = rows();
    const line = within(first!).getByText("색").parentElement!.parentElement!;
    expect([...line.children].map((c) => c.textContent)).toEqual(["색 파랑", "누리집 javascript:x", `<b>표</b> ${XSS}`]);
    expect(line).toHaveClass("flex", "flex-wrap", "[overflow-wrap:anywhere]");
    expect(within(first!).getByText("색")).toHaveClass("font-medium");
    expect(first!.querySelector("img, b")).toBeNull();
    expect(first!.querySelector('a[href^="javascript"]')).toBeNull();
    expect(first).not.toHaveTextContent("숨은 값");
    // 값이 없는 글은 줄이 없다 — 칸 이름표(sr-only)도 그대로다
    for (const r of [second!, third!]) {
      expect(r).not.toHaveTextContent("색");
      expect([...r.querySelectorAll(".sr-only")].map((s) => s.textContent?.trim())).toEqual(["제목", "글쓴이", "날짜", "조회"]);
    }
  });

  it("댓글_수는_제목_뒤_글자이고_0_이면_없다", async () => {
    renderList("/board/free", { posts: list([item({ secret: true, comment_count: 3 }), item({ id: U2, title: "둘째", comment_count: 0 }), item({ id: U3, title: "셋째" })]) });
    await screen.findByText("전체 3건");
    const [a, b, c] = rows();
    const count = within(a!).getByText("댓글 3");
    expect(count.previousElementSibling).toHaveTextContent("비밀글");
    expect(count.parentElement).toBe(within(a!).getByRole("link", { name: "첫 글" }).parentElement);
    expect(b).not.toHaveTextContent("댓글");
    expect(c).not.toHaveTextContent("댓글");
  });

  it("fields_가_없는_응답도_그린다", async () => {
    // E2E 모의(boards.spec)와 같은 꼴 — 정의·항목에 fields 가 없다
    renderList("/board/free", { posts: list([item()]) });
    const [only] = await waitFor(() => rows());
    expect(within(only!).getByRole("link", { name: "첫 글" })).toBeInTheDocument();
    cleanup();
    renderList("/board/free", { b: board({ fields: [field("color", "text", { label: "색" })] }), posts: list([item()]) });
    const [one] = await waitFor(() => rows());
    expect(one).not.toHaveTextContent("색");
  });
});

const M1 = "c0000000-0000-4000-8000-0000000000c1";
const M2 = "c0000000-0000-4000-8000-0000000000c2";
const thumbOf = (m: string) => `/api/media/${m}/thumb`;
const gallery = () => board({ list_style: "gallery" });

describe("갤러리 목록(2-E1)", () => {
  it("갤러리는_카드_격자이고_썸네일은_cover_이며_표지가_없으면_그림이_없다", async () => {
    renderList("/board/free", { b: gallery(), posts: list([item({ cover: thumbOf(M1) }), item({ id: U2, title: "그림 없는 글", cover: null })]) });
    const [withCover, noCover] = await waitFor(rows);
    const link = within(withCover!).getByRole("link", { name: "첫 글" });
    expect(link).toHaveAttribute("href", `/board/free/${U1}`);
    const img = link.querySelector("img");
    expect(img).toHaveAttribute("src", thumbOf(M1));
    // 제목이 같은 링크 안에 글자로 있다 — alt 를 제목으로 두면 화면 낭독기가 두 번 읽는다(해석 19)
    expect(img).toHaveAttribute("alt", "");
    expect(withCover).toHaveTextContent("홍길동");
    expect(withCover).toHaveTextContent(new Date(AT).toLocaleDateString());
    // 표지 없음·썸네일 없는 옛 사진(cover null)은 그림 없는 카드 — 깨진 그림이 아니다(Review Focus 3)
    expect(within(noCover!).getByRole("link", { name: "그림 없는 글" })).toBeInTheDocument();
    expect(noCover!.querySelector("img")).toBeNull();
    // 표 머리 줄이 없다
    expect(screen.queryByText("조회")).toBeNull();
  });

  it("갤러리_카드는_좁은_화면에서_줄바꿈된다", async () => {
    renderList("/board/free", { b: gallery(), posts: list([item({ cover: thumbOf(M1) })]) });
    const [card] = await waitFor(rows);
    expect(screen.getByRole("list", { name: "글 목록" })).toHaveClass("grid", "grid-cols-2");
    expect(card).toHaveClass("min-w-0");
    expect(within(card!).getByRole("link", { name: "첫 글" })).toHaveClass("[overflow-wrap:anywhere]");
    expect(within(card!).getByText("홍길동")).toHaveClass("[overflow-wrap:anywhere]");
    expect(card!.querySelector("img")).toHaveClass("w-full");
  });

  it("썸네일은_서버_썸네일_주소만_그린다", async () => {
    // 서버는 /api/media/<uuid>/thumb 나 null 만 낸다 — 다른 꼴이면 그림 없는 카드(목록이 다른 주소를 요청하지 않게)
    const odd = ["https://evil.example/a.png", `/api/media/${M2}`, `/api/media/${M2}/thumb/x`, `//evil.example${thumbOf(M2)}`, "javascript:alert(1)"];
    renderList("/board/free", { b: gallery(), posts: list(odd.map((cover, i) => item({ id: `00000000-0000-4000-8000-00000000001${i}`, title: `글 ${i}`, cover }))) });
    const cards = await waitFor(rows);
    expect(cards).toHaveLength(odd.length);
    for (const card of cards) expect(card.querySelector("img"), card.textContent ?? "").toBeNull();
  });

  it("목록_모양이면_cover_가_있어도_그림이_없다", async () => {
    for (const b of [board({ list_style: "list" }), board()]) {
      cleanup();
      renderList("/board/free", { b, posts: list([item({ cover: thumbOf(M1) })]) });
      const [row] = await waitFor(rows);
      expect(row!.querySelector("img")).toBeNull();
      expect(row).toHaveTextContent("3");
    }
  });

  it("갤러리의_제목과_이름은_글자로만_그린다", async () => {
    renderList("/board/free", { b: gallery(), posts: list([item({ title: "<b>x</b>", author_name: "<script>alert(1)</script>", cover: thumbOf(M1) })]) });
    const [card] = await waitFor(rows);
    expect(within(card!).getByRole("link", { name: "<b>x</b>" })).toBeInTheDocument();
    expect(card).toHaveTextContent("<script>alert(1)</script>");
    expect(card!.querySelector("b, script")).toBeNull();
    expect(card!.querySelectorAll("img")).toHaveLength(1);
  });
});

describe("게시판 안 검색(2-F)", () => {
  const posted = (f: ReturnType<typeof mockApi>) => f.mock.calls.map(([r]) => new URL(r.url)).filter((u) => u.pathname === "/api/boards/free/posts");
  const at = (search: Record<string, string>) => `/board/free?${new URLSearchParams(search)}`;

  it("게시판_안_검색은_q_로_다시_읽고_쪽_링크와_정렬_바꾸기가_q_를_지킨다", async () => {
    const f = renderList("/board/free?page=2&sort=views", { posts: list([item()], { total: 70, page: 2, last_page: 4 }) });
    const form = await screen.findByRole("search", { name: "게시판 안 검색" });
    const u = userEvent.setup();
    await u.type(within(form).getByRole("searchbox", { name: "게시판 안 검색" }), "낱말 둘{Enter}");
    // 쪽은 1로(page 가 빠진다), 정렬은 지킨다
    await waitFor(() => expect(screen.getByTestId("location")).toHaveTextContent(at({ sort: "views", q: "낱말 둘" })));
    await waitFor(() => expect(Object.fromEntries(posted(f).at(-1)!.searchParams)).toEqual({ sort: "views", q: "낱말 둘" }));
    const nav = await screen.findByRole("navigation", { name: "쪽 이동" });
    expect(within(nav).getByRole("link", { name: "3" })).toHaveAttribute("href", at({ page: "3", sort: "views", q: "낱말 둘" }));
    await u.selectOptions(screen.getByLabelText("정렬"), "제목순");
    await waitFor(() => expect(screen.getByTestId("location")).toHaveTextContent(at({ sort: "title", q: "낱말 둘" })));
    await waitFor(() => expect(Object.fromEntries(posted(f).at(-1)!.searchParams)).toEqual({ sort: "title", q: "낱말 둘" }));
    // 빈 검색어로 다시 내면 q 가 빠진다 — 게시판 전체
    await u.clear(screen.getByRole("searchbox", { name: "게시판 안 검색" }));
    await u.type(screen.getByRole("searchbox", { name: "게시판 안 검색" }), "{Enter}");
    await waitFor(() => expect(screen.getByTestId("location")).toHaveTextContent(/^\/board\/free\?sort=title$/));
  });

  it("q_결과가_상한이면_전체_10000건_이상이고_없으면_검색_결과가_없습니다", async () => {
    renderList("/board/free?q=x", { posts: list([item()], { total: 10000, capped: true, last_page: 500 }) });
    expect(await screen.findByText("전체 10,000건 이상")).toBeInTheDocument();
    expect(screen.getByRole("searchbox", { name: "게시판 안 검색" })).toHaveValue("x");
    cleanup();
    renderList("/board/free?q=x", { posts: list([]) });
    expect(await screen.findByText("검색 결과가 없습니다")).toBeInTheDocument();
    expect(screen.queryByText("글이 없습니다")).toBeNull();
    expect(screen.getByText("전체 0건")).toBeInTheDocument();
  });
});

describe("목록의 첨부 표시(2-E2)", () => {
  it("첨부가_있는_글은_첨부를_글자로_보인다", async () => {
    for (const b of [board(), gallery()]) {
      cleanup();
      renderList("/board/free", { b, posts: list([item({ has_attachments: true, comment_count: 2 }), item({ id: U2, title: "둘째", has_attachments: false }), item({ id: U3, title: "셋째" })]) });
      const [a, second, third] = await waitFor(rows);
      // 색이 아니라 글자로 — 댓글 수 뒤, 제목과 같은 덩어리
      const mark = within(a!).getByText("첨부");
      expect(mark, b.list_style).toHaveClass("ml-2", "text-sm");
      expect(mark.previousElementSibling, b.list_style).toHaveTextContent("댓글 2");
      expect(second, b.list_style).not.toHaveTextContent("첨부");
      expect(third, b.list_style).not.toHaveTextContent("첨부");
    }
  });
});
