import { useQueryClient } from "@tanstack/react-query";
import { act, cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, LocationProbe, mockApi, renderWithQuery } from "@/test-api";
import { SearchPage } from "./SearchPage";

afterEach(() => {
  vi.unstubAllGlobals();
  cleanup();
});

const U1 = "00000000-0000-4000-8000-000000000001";
const U2 = "00000000-0000-4000-8000-000000000002";
const AT = "2026-12-01T01:02:03Z";

const item = (over: Record<string, unknown> = {}) => ({
  board_slug: "free", board_name: "자유 게시판", id: U1, title: "첫 글", snippet: "요약 글자", author_name: "홍길동", created_at: AT, ...over,
});
const list = (items: unknown[], over: Record<string, unknown> = {}) => ({ items, total: items.length, capped: false, page: 1, last_page: 1, ...over });

let client!: ReturnType<typeof useQueryClient>;
function Probe() {
  client = useQueryClient();
  return null;
}

function renderSearch(route: string, respond: (q: URLSearchParams) => Response = () => json(200, list([item()]))) {
  const f = mockApi((req) => {
    const url = new URL(req.url);
    if (url.pathname === "/api/search") return respond(url.searchParams);
    return json(404, { status: 404, detail: "x" });
  });
  renderWithQuery(
    <>
      <Probe />
      <Routes>
        <Route path="/search" element={<SearchPage />} />
      </Routes>
      <LocationProbe />
    </>,
    route,
  );
  return f;
}

const sent = (f: ReturnType<typeof mockApi>) => f.mock.calls.map(([r]) => new URL(r.url)).filter((u) => u.pathname === "/api/search");
const settle = () => act(() => new Promise((r) => setTimeout(r, 30)));
const rows = () => within(screen.getByRole("list", { name: "검색 결과" })).getAllByRole("listitem");

describe("통합 검색(P-212)", () => {
  it("검색어가_없으면_요청하지_않고_입력_칸과_안내만_보인다", async () => {
    for (const route of ["/search", "/search?q=", "/search?q=%20%20"]) {
      cleanup();
      vi.unstubAllGlobals();
      const f = renderSearch(route);
      expect(await screen.findByRole("heading", { level: 1, name: "검색" }), route).toBeInTheDocument();
      expect(screen.getByRole("searchbox", { name: "검색어" }), route).toBeInTheDocument();
      expect(screen.getByText("검색어를 입력하세요"), route).toBeInTheDocument();
      await settle();
      expect(sent(f), route).toEqual([]);
      expect(screen.queryByRole("alert"), route).toBeNull();
    }
  });

  it("결과는_게시판_이름_제목_요약_날짜를_글자로_그리고_제목은_글로_가는_링크다", async () => {
    const f = renderSearch("/search?q=mxfind", () => json(200, list([item({ title: "<b>x</b>", snippet: "<script>alert(1)</script>", board_name: "<i>y</i>" })])));
    const h1 = await screen.findByRole("heading", { level: 1, name: "검색" });
    await waitFor(() => expect(h1).toHaveFocus());
    expect(await screen.findByText("전체 1건")).toBeInTheDocument();
    const [only] = rows();
    expect(within(only!).getByRole("link", { name: "<b>x</b>" })).toHaveAttribute("href", `/board/free/${U1}`);
    expect(only).toHaveTextContent("<i>y</i>");
    expect(only).toHaveTextContent("<script>alert(1)</script>");
    expect(only).toHaveTextContent(new Date(AT).toLocaleDateString());
    expect(only!.querySelector("b, i, script")).toBeNull();
    // 입력 칸의 처음 값은 주소의 q, 보낸 q 는 주소 그대로
    expect(screen.getByRole("searchbox", { name: "검색어" })).toHaveValue("mxfind");
    expect(sent(f).map((u) => u.searchParams.get("q"))).toEqual(["mxfind"]);
  });

  it("서버_꼴이_아닌_슬러그나_id_는_링크가_아니다", async () => {
    renderSearch("/search?q=a", () => json(200, list([item({ board_slug: "../x", title: "슬러그 글" }), item({ id: "abc", title: "아이디 글" }), item({ id: U2, title: "정상 글" })])));
    await screen.findByText("전체 3건");
    const [slug, id, ok] = rows();
    expect(within(slug!).getByText("슬러그 글")).toBeInTheDocument();
    expect(within(slug!).queryByRole("link")).toBeNull();
    expect(within(id!).getByText("아이디 글")).toBeInTheDocument();
    expect(within(id!).queryByRole("link")).toBeNull();
    expect(within(ok!).getByRole("link", { name: "정상 글" })).toHaveAttribute("href", `/board/free/${U2}`);
  });

  it("상한이면_전체_10000건_이상이고_쪽_링크에_q_가_실린다", async () => {
    renderSearch("/search?q=게시판 소개", () => json(200, list([item()], { total: 10000, capped: true, page: 1, last_page: 500 })));
    expect(await screen.findByText("전체 10,000건 이상")).toBeInTheDocument();
    const nav = screen.getByRole("navigation", { name: "쪽 이동" });
    const second = new URL(within(nav).getByRole("link", { name: "2" }).getAttribute("href")!, "http://x");
    expect(second.pathname).toBe("/search");
    expect(Object.fromEntries(second.searchParams)).toEqual({ q: "게시판 소개", page: "2" });
  });

  it("422_면_서버_문구를_alert_로_알린다", async () => {
    renderSearch("/search?q=%26%26", () => json(422, { status: 422, detail: "invalid", errors: { q: "검색어를 입력하세요" } }));
    expect(await screen.findByRole("alert")).toHaveTextContent("검색어를 입력하세요");
    expect(screen.queryByRole("list", { name: "검색 결과" })).toBeNull();
  });

  it("다시_검색하면_q_로_다시_읽고_1쪽이다", async () => {
    const f = renderSearch("/search?q=a&page=3", (q) => json(200, list([item({ title: `결과 ${q.get("q")}` })], { page: 3, last_page: 3 })));
    await screen.findByRole("link", { name: "결과 a" });
    expect(Object.fromEntries(sent(f)[0]!.searchParams)).toEqual({ q: "a", page: "3" });
    const u = userEvent.setup();
    const box = screen.getByRole("searchbox", { name: "검색어" });
    await u.clear(box);
    await u.type(box, "새 낱말{Enter}");
    await waitFor(() => expect(screen.getByTestId("location")).toHaveTextContent(`/search?${new URLSearchParams({ q: "새 낱말" })}`));
    await screen.findByRole("link", { name: "결과 새 낱말" });
    expect(Object.fromEntries(sent(f).at(-1)!.searchParams)).toEqual({ q: "새 낱말" });
  });

  it("결과가_없으면_검색_결과가_없습니다", async () => {
    renderSearch("/search?q=none", () => json(200, list([])));
    expect(await screen.findByText("검색 결과가 없습니다")).toBeInTheDocument();
    expect(screen.getByText("전체 0건")).toBeInTheDocument();
    expect(screen.queryByRole("navigation", { name: "쪽 이동" })).toBeNull();
  });

  it("검색_쿼리_키는_boards_아래다", async () => {
    // 결과는 요청자마다 다르다 — 로그인·로그아웃이 지우는 ["boards"] 아래에 있어야 앞 사람의 비밀글 제목이 남지 않는다(queries.ts 머리 주석)
    renderSearch("/search?q=mxfind");
    await screen.findByRole("link", { name: "첫 글" });
    const keys = client.getQueryCache().findAll({ queryKey: ["boards"] }).map((c) => c.queryKey);
    expect(keys).toEqual([["boards", "search", "mxfind", ""]]);
  });
});
