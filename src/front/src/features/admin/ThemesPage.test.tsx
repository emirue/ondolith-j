import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { ThemesPage } from "./ThemesPage";

afterEach(() => vi.unstubAllGlobals());

const problem = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });

type Row = { key: string; name: string; author: string; version: string; builtin: boolean; state: string };
const row = (key: string, over: Partial<Row> = {}): Row => ({ key, name: key, author: "저자", version: "1.0.0", builtin: false, state: "ok", ...over });

const BASE = [row("default", { name: "기본", builtin: true }), row("dark", { name: "어둡게", builtin: true })];

type Sent = { path: string; body: unknown };
type State = { items: Row[]; active: string; effective: string; dev: boolean; sent: Sent[] };

/** GET /api/admin/themes 는 state 를 낸다. /api/me 의 can 은 인자. POST 는 sent 에 쌓고 post 가 답한다(기본 204). */
function renderThemes({
  can = { "theme.view": true, "theme.activate": true, "theme.upload": true } as Record<string, boolean>,
  items = BASE,
  active = "default",
  effective = undefined as string | undefined,
  dev = false,
  post = (_s: Sent, _st: State): Response => new Response(null, { status: 204 }),
  list = (st: State): Response | Promise<Response> =>
    json(200, { items: st.items, active_key: st.active, effective_key: st.effective, dev_build: st.dev }),
  me = (): Response | Promise<Response> => json(200, { user: { id: "u1", email: "op@ondolith.test", role: "operator" }, can }),
} = {}) {
  const state: State = { items, active, effective: effective ?? active, dev, sent: [] };
  const f = mockApi(async (req) => {
    const path = new URL(req.url).pathname;
    if (path === "/api/me") return me();
    if (req.method === "GET") return list(state);
    const text = await req.text();
    const sent = { path, body: text ? JSON.parse(text) : null };
    state.sent.push(sent);
    return post(sent, state);
  });
  renderWithQuery(<ThemesPage />, "/admin/themes", { notice: true });
  return { f, state };
}

const table = async () => within(await screen.findByRole("table", { name: "테마 목록" }));
const rowOf = async (name: string) => within((await table()).getByText(name).closest("tr")!);
const cells = (r: ReturnType<typeof within>) => r.getAllByRole("cell").map((td: HTMLElement) => td.textContent);
const h2 = () => screen.getByRole("heading", { name: "테마 목록", level: 2 });

describe("ThemesPage", () => {
  it("표_머리와_행_내용과_내장_사용자_정의_구분", async () => {
    renderThemes({ items: [...BASE, row("mine", { name: "내 테마", author: "나", version: "2.1.0" })], active: "dark" });
    const t = await table();
    expect(t.getAllByRole("columnheader").map((th) => th.textContent)).toEqual(["이름", "키", "저자", "버전", "구분", "상태", "작업"]);
    const dark = await rowOf("어둡게");
    expect(cells(dark).slice(0, 6)).toEqual(["어둡게", "dark", "저자", "1.0.0", "내장", "사용 중"]);
    expect(cells(await rowOf("내 테마")).slice(0, 6)).toEqual(["내 테마", "mine", "나", "2.1.0", "사용자 정의", "—"]);
    expect(h2()).toBeInTheDocument();
  });

  it("상태_문구_사용중_선택됨_깨짐_코어버전필요", async () => {
    renderThemes({
      items: [...BASE, row("bad", { name: "깨진", state: "invalid" }), row("new", { name: "새", state: "requires" }), row("sel", { name: "고른", state: "invalid" })],
      active: "sel",
      effective: "default",
    });
    expect(cells(await rowOf("기본"))[5]).toBe("사용 중");
    expect(cells(await rowOf("고른"))[5]).toBe("선택됨");
    expect(cells(await rowOf("깨진"))[5]).toBe("깨짐");
    expect(cells(await rowOf("새"))[5]).toBe("코어 버전 필요");
    expect(cells(await rowOf("어둡게"))[5]).toBe("—");
  });

  it("개발_빌드면_requires_를_비교하지_않는다는_경고_한_줄", async () => {
    renderThemes({ dev: true });
    await table();
    expect(screen.getAllByText(/개발 빌드/)).toHaveLength(1);
  });

  it("개발_빌드가_아니면_경고가_없다", async () => {
    renderThemes({ dev: false });
    await table();
    expect(screen.queryByText(/개발 빌드/)).toBeNull();
  });

  it("켜기_단추는_theme_activate_이고_ok_이며_활성이_아닌_행에만", async () => {
    renderThemes({ items: [...BASE, row("bad", { name: "깨진", state: "invalid" }), row("new", { name: "새", state: "requires" })], active: "default" });
    expect((await rowOf("어둡게")).getByRole("button", { name: "켜기" })).toBeInTheDocument();
    expect((await rowOf("기본")).queryByRole("button", { name: "켜기" })).toBeNull();
    expect((await rowOf("깨진")).queryByRole("button", { name: "켜기" })).toBeNull();
    expect((await rowOf("새")).queryByRole("button", { name: "켜기" })).toBeNull();
  });

  it("삭제_단추는_theme_upload_이고_사용자_정의이며_활성이_아닌_행에만", async () => {
    renderThemes({ items: [...BASE, row("a", { name: "에이" }), row("b", { name: "비" })], active: "a" });
    expect((await rowOf("비")).getByRole("button", { name: "삭제" })).toBeInTheDocument();
    expect((await rowOf("에이")).queryByRole("button", { name: "삭제" })).toBeNull();
    expect((await rowOf("어둡게")).queryByRole("button", { name: "삭제" })).toBeNull();
  });

  it("theme_view_만_있으면_단추가_없다", async () => {
    renderThemes({ can: { "theme.view": true }, items: [...BASE, row("mine", { name: "내 테마" })] });
    await table();
    expect(screen.queryAllByRole("button")).toHaveLength(0);
  });

  it("theme_activate_만_있으면_켜기만", async () => {
    renderThemes({ can: { "theme.view": true, "theme.activate": true }, items: [...BASE, row("mine", { name: "내 테마" })] });
    const mine = await rowOf("내 테마");
    expect(mine.getByRole("button", { name: "켜기" })).toBeInTheDocument();
    expect(mine.queryByRole("button", { name: "삭제" })).toBeNull();
  });

  it("theme_upload_만_있으면_삭제만", async () => {
    renderThemes({ can: { "theme.view": true, "theme.upload": true }, items: [...BASE, row("mine", { name: "내 테마" })] });
    const mine = await rowOf("내 테마");
    expect(mine.getByRole("button", { name: "삭제" })).toBeInTheDocument();
    expect(mine.queryByRole("button", { name: "켜기" })).toBeNull();
  });

  it("can_을_모르는_동안은_단추가_없다", async () => {
    const gate = new Promise<Response>(() => {});
    renderThemes({ items: [...BASE, row("mine", { name: "내 테마" })], me: () => gate });
    await table();
    expect(screen.queryAllByRole("button")).toHaveLength(0);
  });

  it("켜기_성공은_POST_다시_읽기_알림_초점은_h2", async () => {
    const { state } = renderThemes({
      post: (s, st) => {
        st.active = (s.body as { key: string }).key;
        st.effective = st.active;
        return new Response(null, { status: 204 });
      },
    });
    const user = userEvent.setup();
    await user.click((await rowOf("어둡게")).getByRole("button", { name: "켜기" }));
    expect(await screen.findByText("테마를 켰습니다")).toBeInTheDocument();
    expect(state.sent).toEqual([{ path: "/api/admin/themes/active", body: { key: "dark" } }]);
    await waitFor(() => expect(cells(within(screen.getByText("어둡게").closest("tr")!))[5]).toBe("사용 중"));
    expect(h2()).toHaveFocus();
  });

  it("켜기_422_는_errors_key_문구를_그_행에_보인다", async () => {
    renderThemes({
      items: [...BASE, row("mine", { name: "내 테마" })],
      post: () => problem(422, { errors: { key: "사용할 수 없는 테마입니다" } }),
    });
    const user = userEvent.setup();
    const mine = await rowOf("내 테마");
    await user.click(mine.getByRole("button", { name: "켜기" }));
    expect(await mine.findByText("사용할 수 없는 테마입니다")).toBeInTheDocument();
    expect(mine.getByRole("button", { name: "켜기" })).toHaveAccessibleDescription("사용할 수 없는 테마입니다");
    expect(screen.queryByText("테마를 켰습니다")).toBeNull();
  });

  it("삭제는_확인_대화상자_취소하면_요청이_없다", async () => {
    const { state } = renderThemes({ items: [...BASE, row("mine", { name: "내 테마" })] });
    const user = userEvent.setup();
    await user.click((await rowOf("내 테마")).getByRole("button", { name: "삭제" }));
    const dialog = await screen.findByRole("alertdialog");
    expect(dialog).toHaveTextContent("내 테마을 지웁니다");
    await user.click(within(dialog).getByRole("button", { name: "취소" }));
    expect(screen.queryByRole("alertdialog")).toBeNull();
    expect(state.sent).toHaveLength(0);
  });

  it("삭제_확인은_POST_delete_다시_읽기_알림_초점은_h2", async () => {
    const { state } = renderThemes({
      items: [...BASE, row("mine", { name: "내 테마" })],
      post: (s, st) => {
        st.items = st.items.filter((i) => !s.path.includes(`/${i.key}/`));
        return new Response(null, { status: 204 });
      },
    });
    const user = userEvent.setup();
    await user.click((await rowOf("내 테마")).getByRole("button", { name: "삭제" }));
    await user.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "확인" }));
    expect(await screen.findByText("테마를 지웠습니다")).toBeInTheDocument();
    expect(state.sent).toEqual([{ path: "/api/admin/themes/mine/delete", body: null }]);
    await waitFor(() => expect(screen.queryByText("내 테마")).toBeNull());
    await waitFor(() => expect(h2()).toHaveFocus());
  });

  it("삭제_409_는_서버_문구를_알림으로", async () => {
    renderThemes({
      items: [...BASE, row("mine", { name: "내 테마" })],
      post: () => problem(409, { detail: "사용 중인 테마는 지울 수 없습니다" }),
    });
    const user = userEvent.setup();
    await user.click((await rowOf("내 테마")).getByRole("button", { name: "삭제" }));
    await user.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "확인" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("사용 중인 테마는 지울 수 없습니다");
  });

  it("이름의_태그는_글자로_보이고_요소가_없다", async () => {
    renderThemes({ items: [...BASE, row("mine", { name: "<img src=x onerror=alert(1)>", author: "<b>저자</b>" })] });
    const mine = await rowOf("<img src=x onerror=alert(1)>");
    expect(mine.getByText("<b>저자</b>")).toBeInTheDocument();
    expect(document.querySelector("img")).toBeNull();
    expect(document.querySelector("b")).toBeNull();
  });

  it("목록_실패는_role_alert_고정_문구", async () => {
    renderThemes({ list: () => json(500, { detail: "<img src=x>" }) });
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("테마 목록을 불러오지 못했습니다");
    expect(alert).not.toHaveTextContent("<img");
    expect(screen.queryByRole("table")).toBeNull();
  });
});
