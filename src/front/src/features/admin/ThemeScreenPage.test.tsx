import { useQueryClient } from "@tanstack/react-query";
import { act, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Link, Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { ThemeScreenPage } from "./ThemeScreenPage";

afterEach(() => vi.unstubAllGlobals());

const PHOTO = "11111111-2222-4333-8444-555555555555";
const NEW_PHOTO = "99999999-2222-4333-8444-555555555555";

const HERO = {
  theme_key: "ocean",
  key: "hero",
  title: "메인 배너",
  fields: [
    { key: "headline", label: "큰 제목", type: "text" },
    { key: "intro", label: "소개", type: "textarea" },
    { key: "more", label: "더 보기", type: "url" },
    { key: "photo", label: "배경 사진", type: "image" },
  ],
  values: { headline: "환영", photo: PHOTO },
};

const LINKS = { theme_key: "ocean", key: "links", title: "링크", fields: [{ key: "headline", label: "누리집 이름", type: "text" }], values: { headline: "링크 값" } };

// 같은 화면 키를 두 테마가 칸 차례를 바꿔 선언했다(검토 I-1 재현)
const OCEAN_HERO = { theme_key: "ocean", key: "hero", title: "메인 배너", fields: [{ key: "headline", label: "큰 제목", type: "text" }, { key: "more", label: "더 보기", type: "url" }], values: { headline: "오션 제목", more: "/ocean" } };
const DUSK_HERO = { theme_key: "dusk", key: "hero", title: "황혼 배너", fields: [{ key: "more", label: "황혼 링크", type: "url" }, { key: "headline", label: "황혼 제목", type: "text" }], values: { more: "/dusk", headline: "황혼" } };

/** 테마 켜기(ThemesPage)처럼 ["admin", "themes"] 를 무효화한다 */
function Activate() {
  const queries = useQueryClient();
  return <button type="button" onClick={() => void queries.invalidateQueries({ queryKey: ["admin", "themes"] })}>다른 곳에서 테마 켜기</button>;
}

const settle = () => act(() => new Promise((r) => setTimeout(r, 50)));

type Opts ={ can?: Record<string, boolean>; screens?: Record<string, unknown>; get?: (key: string) => Response; upload?: () => Response; save?: () => Response };

/** GET /api/admin/theme-screens/{key} 는 screens[key](없으면 404), 사진 올리기·저장은 upload·save 가 답한다. 시험 쪽 링크로 다른 화면에 옮긴다. */
function renderScreen({ can = { "theme.edit_content": true, "page.update": true }, screens = { hero: HERO, links: LINKS }, get, upload, save }: Opts = {}, route = "/admin/theme-screens/hero") {
  const f = mockApi((req) => {
    const path = new URL(req.url).pathname;
    if (path === "/api/me") return json(200, { user: { id: "u1", email: "op@ondolith.test", role: "operator" }, can: { "admin.access": true, ...can } });
    if (path === "/api/admin/pages/media") return upload ? upload() : json(201, { id: NEW_PHOTO, url: `/api/media/${NEW_PHOTO}` });
    const key = path.split("/").pop()!;
    if (req.method === "GET") return get ? get(key) : key in screens ? json(200, screens[key]) : json(404, { status: 404, detail: "찾을 수 없습니다" });
    return save ? save() : new Response(null, { status: 204 });
  });
  renderWithQuery(
    <>
      <Link to="/admin/theme-screens/links">링크 화면으로</Link>
      <Activate />
      <Routes>
        <Route path="/admin/theme-screens/:key" element={<ThemeScreenPage />} />
      </Routes>
    </>,
    route,
    { notice: true },
  );
  return f;
}

const saves = (f: ReturnType<typeof mockApi>, key = "hero") => f.mock.calls.filter(([req]) => req.method === "POST" && req.url.endsWith(`/api/admin/theme-screens/${key}`));
const uploads = (f: ReturnType<typeof mockApi>) => f.mock.calls.filter(([req]) => req.url.endsWith("/api/admin/pages/media"));
const sent = async (f: ReturnType<typeof mockApi>, n = 0) => (await saves(f)[n]![0].clone().json()) as { theme_key: string; values: Record<string, string> };
const gets = (f: ReturnType<typeof mockApi>) => f.mock.calls.filter(([req]) => req.method === "GET" && req.url.endsWith("/api/admin/theme-screens/hero"));

describe("테마 화면(A-212)", () => {
  it("선언대로_칸을_그리고_처음_값을_채우며_값이_공개된다고_알린다", async () => {
    renderScreen();
    expect(await screen.findByRole("heading", { name: "메인 배너", level: 2 })).toHaveFocus();
    expect(screen.getByLabelText("큰 제목")).toHaveValue("환영");
    expect(screen.getByLabelText("큰 제목")).toHaveAccessibleDescription(/한 줄, 500자 이하/);
    const intro = screen.getByLabelText("소개");
    expect(intro.tagName).toBe("TEXTAREA");
    expect(intro).toHaveValue("");
    expect(intro).toHaveAccessibleDescription(/5,000자 이하/);
    // 사이트 안 경로(/about)도 맞는 값이다 — 브라우저 url 검사를 걸지 않는다
    expect(screen.getByLabelText("더 보기")).toHaveProperty("type", "text");
    expect(screen.getByLabelText("더 보기")).toHaveAccessibleDescription(/http·https 주소나 \/ 로 시작하는 사이트 안 경로/);
    expect(screen.getByRole("img", { name: "지금 배경 사진" })).toHaveAttribute("src", `/api/media/${PHOTO}`);
    // 값은 익명에게 공개된다 — 폼 설명으로 이어진다
    expect(screen.getByRole("form", { name: "메인 배너" })).toHaveAccessibleDescription(/누구나 읽을 수 있는 공개 값입니다/);
  });

  it("저장하면_글_칸을_모두_보내고_알리며_사진은_고르지_않으면_보내지_않는다", async () => {
    const f = renderScreen();
    const u = userEvent.setup();
    await u.type(await screen.findByLabelText("큰 제목"), "합니다");
    await u.type(screen.getByLabelText("더 보기"), "/about");
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("테마 화면을 저장했습니다"));
    // 폼을 연 테마 키를 함께 싣는다 — 그 사이 테마가 바뀌었으면 서버가 409 로 막는다
    expect(await sent(f)).toEqual({ theme_key: "ocean", values: { headline: "환영합니다", intro: "", more: "/about" } });
    expect(uploads(f)).toHaveLength(0);
  });

  it("고른_사진은_저장할_때_A_310_으로_올려_id_를_싣고_빼기는_빈_글자다", async () => {
    const f = renderScreen();
    const u = userEvent.setup();
    await u.upload(await screen.findByLabelText("새 배경 사진"), new File(["x"], "a.png", { type: "image/png" }));
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(saves(f)).toHaveLength(1));
    expect(uploads(f)[0]![0].headers.get("Content-Type")).toBe("image/png");
    expect((await sent(f)).values.photo).toBe(NEW_PHOTO);
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("테마 화면을 저장했습니다"));
    await u.click(screen.getByLabelText("배경 사진 빼기"));
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(saves(f)).toHaveLength(2));
    expect((await sent(f, 1)).values.photo).toBe("");
  });

  it("422_오류는_칸_옆이고_첫_오류_칸에_초점이며_알림은_없다", async () => {
    renderScreen({ save: () => json(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { "values.intro": "5,000자 이하의 글자만 받습니다", "values.more": "링크 꼴 오류" } }) });
    await userEvent.setup().click(await screen.findByRole("button", { name: "저장" }));
    expect(await screen.findByText("5,000자 이하의 글자만 받습니다")).toBeInTheDocument();
    expect(screen.getByLabelText("소개")).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByLabelText("소개")).toHaveAccessibleDescription(/5,000자 이하의 글자만 받습니다$/);
    expect(screen.getByLabelText("더 보기")).toHaveAccessibleDescription(/링크 꼴 오류$/);
    expect(screen.getByLabelText("큰 제목")).not.toHaveAttribute("aria-invalid");
    expect(screen.getByTestId("notice")).toBeEmptyDOMElement();
    await waitFor(() => expect(screen.getByLabelText("소개")).toHaveFocus());
  });

  it("사진_칸_오류는_파일_칸에_초점이고_선언에_없는_칸_오류는_폼_위_문구에_초점", async () => {
    let n = 0;
    renderScreen({
      save: () =>
        ++n === 1
          ? json(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { "values.photo": "올린 사진이 아닙니다" } })
          : json(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { values: "선언에 없는 칸입니다" } }),
    });
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "저장" }));
    expect(await screen.findByText("올린 사진이 아닙니다")).toBeInTheDocument();
    await waitFor(() => expect(screen.getByLabelText("새 배경 사진")).toHaveFocus());
    await u.click(screen.getByRole("button", { name: "저장" }));
    const values = await screen.findByText(/선언에 없는 칸입니다/);
    await waitFor(() => expect(values).toHaveFocus());
  });

  it("422_뒤_다시_저장하면_같은_사진을_또_올리지_않고_앞서_받은_id_를_싣는다", async () => {
    let n = 0;
    const f = renderScreen({ save: () => (++n === 1 ? json(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { "values.more": "링크 꼴 오류" } }) : new Response(null, { status: 204 })) });
    const u = userEvent.setup();
    await u.upload(await screen.findByLabelText("새 배경 사진"), new File(["x"], "a.png", { type: "image/png" }));
    await u.click(screen.getByRole("button", { name: "저장" }));
    expect(await screen.findByText("링크 꼴 오류")).toBeInTheDocument();
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(saves(f)).toHaveLength(2));
    expect(uploads(f)).toHaveLength(1);
    expect((await sent(f, 1)).values.photo).toBe(NEW_PHOTO);
  });

  it("사진_올리기가_실패하면_저장하지_않고_실패를_알린다", async () => {
    const f = renderScreen({ upload: () => json(422, { status: 422, detail: "사진 형식이 선언과 다릅니다" }) });
    const u = userEvent.setup();
    await u.upload(await screen.findByLabelText("새 배경 사진"), new File(["x"], "a.png", { type: "image/png" }));
    await u.click(screen.getByRole("button", { name: "저장" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("사진 형식이 선언과 다릅니다");
    expect(saves(f)).toHaveLength(0);
  });

  it("page_update_가_없으면_사진을_올릴_수_없다고_안내한다", async () => {
    renderScreen({ can: { "theme.edit_content": true } });
    expect(await screen.findByText("사진을 올리려면 페이지 편집 권한(page.update)이 있어야 합니다")).toBeInTheDocument();
    expect(screen.queryByLabelText("새 배경 사진")).toBeNull();
  });

  it("칸_키가_constructor_여도_빈_값으로_시작하고_그_키로_보낸다", async () => {
    // 칸 키 규칙([a-z][a-z0-9_]*)은 Object.prototype 의 이름도 받는다
    const f = renderScreen({ screens: { hero: { ...HERO, fields: [{ key: "constructor", label: "생성자", type: "text" }], values: {} } } });
    const u = userEvent.setup();
    expect(await screen.findByLabelText("생성자")).toHaveValue("");
    await u.type(screen.getByLabelText("생성자"), "가");
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(saves(f)).toHaveLength(1));
    expect(await sent(f)).toEqual({ theme_key: "ocean", values: { constructor: "가" } });
  });

  it("칸_키가_public_이어도_라벨이_그_입력칸에_이어지고_공개_안내는_폼_설명이다", async () => {
    // 칸 id 는 ts-<키> 다 — 화면의 고정 id 가 같은 접두를 쓰면 키 하나로 겹친다
    renderScreen({ screens: { hero: { ...HERO, fields: [{ key: "public", label: "공개 칸", type: "text" }], values: { public: "값" } } } });
    expect(await screen.findByLabelText("공개 칸")).toHaveValue("값");
    expect(screen.getByRole("form", { name: "메인 배너" })).toHaveAccessibleDescription(/누구나 읽을 수 있는 공개 값입니다/);
  });

  it("다른_화면으로_옮기면_값과_오류가_섞이지_않고_초점은_새_제목", async () => {
    renderScreen({ save: () => json(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { "values.headline": "500자 이하의 한 줄 글자만 받습니다" } }) });
    const u = userEvent.setup();
    await u.type(await screen.findByLabelText("큰 제목"), " 고침");
    await u.click(screen.getByRole("button", { name: "저장" }));
    expect(await screen.findByText("500자 이하의 한 줄 글자만 받습니다")).toBeInTheDocument();
    await u.click(screen.getByRole("link", { name: "링크 화면으로" }));
    expect(await screen.findByRole("heading", { name: "링크", level: 2 })).toHaveFocus();
    expect(await screen.findByLabelText("누리집 이름")).toHaveValue("링크 값");
    expect(screen.queryByText("500자 이하의 한 줄 글자만 받습니다")).toBeNull();
  });

  it("창_초점으로는_선언을_다시_읽지_않아_고치던_값이_그_칸_키로_나간다", async () => {
    let current: unknown = OCEAN_HERO;
    const f = renderScreen({ get: () => json(200, current) });
    const u = userEvent.setup();
    await u.type(await screen.findByLabelText("큰 제목"), " 고침");
    // 그 사이 다른 관리자가 칸 차례가 다른 dusk 를 켰다. TanStack Query 5 의 focusManager 는 visibilitychange 를 듣는다
    current = DUSK_HERO;
    act(() => {
      window.dispatchEvent(new Event("focus"));
      document.dispatchEvent(new Event("visibilitychange", { bubbles: true }));
    });
    await settle();
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(saves(f)).toHaveLength(1));
    expect(await sent(f)).toEqual({ theme_key: "ocean", values: { headline: "오션 제목 고침", more: "/ocean" } });
  });

  it("다시_읽은_선언이_바뀌면_폼을_새_선언으로_다시_채워_값이_다른_칸_키로_나가지_않는다", async () => {
    let current: unknown = OCEAN_HERO;
    const f = renderScreen({ get: () => json(200, current) });
    const u = userEvent.setup();
    expect(await screen.findByLabelText("큰 제목")).toHaveValue("오션 제목");
    current = DUSK_HERO;
    await u.click(screen.getByRole("button", { name: "다른 곳에서 테마 켜기" }));
    // 라벨만 새 선언이고 값은 앞 순번에 남으면 「황혼 제목」 칸에 /ocean 이 보인다
    await waitFor(() => expect(screen.getByLabelText("황혼 제목")).toHaveValue("황혼"));
    expect(screen.getByLabelText("황혼 링크")).toHaveValue("/dusk");
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(saves(f)).toHaveLength(1));
    expect(await sent(f)).toEqual({ theme_key: "dusk", values: { more: "/dusk", headline: "황혼" } });
  });

  it("409_면_테마가_바뀌었다고_알리고_다시_읽어_새_테마의_폼으로_바꾸며_안내는_남는다", async () => {
    let current: unknown = OCEAN_HERO;
    let n = 0;
    const f = renderScreen({
      get: () => json(200, current),
      // 폼을 연 뒤 다른 관리자가 dusk 를 켰다 — 서버는 저장하지 않고 409
      save: () => {
        current = DUSK_HERO;
        return ++n === 1 ? json(409, { status: 409, detail: "테마가 바뀌었습니다. 새로 고침해 주세요" }) : new Response(null, { status: 204 });
      },
    });
    const u = userEvent.setup();
    await u.type(await screen.findByLabelText("큰 제목"), " 고침");
    await u.click(screen.getByRole("button", { name: "저장" }));
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("테마가 바뀌었습니다. 새로 고침해 주세요");
    await waitFor(() => expect(screen.getByLabelText("황혼 제목")).toHaveValue("황혼"));
    expect(gets(f)).toHaveLength(2);
    // 다시 마운트한 뒤에도 안내가 남고 초점은 안내에 있다. 안내는 하나다
    await settle();
    expect(screen.getAllByRole("alert")).toHaveLength(1);
    expect(screen.getByRole("alert")).toHaveTextContent("테마가 바뀌었습니다. 새로 고침해 주세요");
    expect(screen.getByRole("alert")).toHaveFocus();
    expect(screen.getByTestId("notice")).toBeEmptyDOMElement();
    // 다시 읽은 폼은 새 테마 키로 보낸다 — 앞 폼의 「고침」은 넘어가지 않는다
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(saves(f)).toHaveLength(2));
    expect(await sent(f, 0)).toEqual({ theme_key: "ocean", values: { headline: "오션 제목 고침", more: "/ocean" } });
    expect(await sent(f, 1)).toEqual({ theme_key: "dusk", values: { more: "/dusk", headline: "황혼" } });
    // 다시 읽은 폼으로 저장하면 409 안내를 거둔다 — 저장 알림과 「새로 고침해 주세요」가 함께 남지 않게
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("테마 화면을 저장했습니다"));
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("409_뒤_다시_읽기가_실패해도_안내는_하나이고_앞_폼의_입력은_남지_않는다", async () => {
    // 새 테마가 이 화면을 선언하지 않았다 — 다시 읽기가 404 라 앞 선언이 그대로 남는다
    let gone = false;
    renderScreen({
      get: () => (gone ? json(404, { status: 404, detail: "찾을 수 없습니다" }) : json(200, OCEAN_HERO)),
      save: () => {
        gone = true;
        return json(409, { status: 409, detail: "테마가 바뀌었습니다. 새로 고침해 주세요" });
      },
    });
    const u = userEvent.setup();
    await u.type(await screen.findByLabelText("큰 제목"), " 고침");
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(screen.getByLabelText("큰 제목")).toHaveValue("오션 제목"));
    await settle();
    expect(screen.getAllByRole("alert")).toHaveLength(1);
    expect(screen.getByRole("alert")).toHaveTextContent("테마가 바뀌었습니다. 새로 고침해 주세요");
  });

  it("권한이_없으면_폼_대신_권한이_없다고_한다", async () => {
    renderScreen({ get: () => json(403, { status: 403, detail: "권한이 없습니다" }) });
    expect(await screen.findByText("권한이 없습니다")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "저장" })).toBeNull();
  });

  it("활성_테마가_선언하지_않은_화면은_다시_고르라고_한다", async () => {
    renderScreen({}, "/admin/theme-screens/nope");
    expect(await screen.findByRole("alert")).toHaveTextContent("테마 화면을 불러오지 못했습니다");
    expect(screen.getByRole("heading", { level: 2 })).toHaveTextContent("테마 화면");
  });
});
