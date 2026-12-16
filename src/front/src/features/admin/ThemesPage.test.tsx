import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { REAUTH_TYPE } from "@/shared/api/useSave";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { ThemesPage } from "./ThemesPage";

afterEach(() => vi.unstubAllGlobals());

const problem = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });

type Row = { key: string; name: string; author: string; version: string; builtin: boolean; state: string };
const row = (key: string, over: Partial<Row> = {}): Row => ({ key, name: key, author: "저자", version: "1.0.0", builtin: false, state: "ok", ...over });

const BASE = [row("default", { name: "기본", builtin: true }), row("dark", { name: "어둡게", builtin: true })];

const PREVIEW_THEME = {
  base: "light", font: "serif", density: "relaxed", radius: "small", layout: { header: "centered", menu: "stacked" },
  colors: { background: "#fbfdff", foreground: "#0b1b2b", muted: "#e6eef7", "muted-foreground": "#3a4d63", primary: "#0b5cad", "primary-foreground": "#ffffff", border: "#b8c7d9" },
};

type Sent = { path: string; body: unknown };
type State = { items: Row[]; active: string; effective: string; dev: boolean; sent: Sent[] };

/** GET /api/admin/themes 는 state 를 낸다. /api/me 의 can 은 인자. POST 는 sent 에 쌓고 post 가 답한다(기본 204). */
function renderThemes({
  can = { "theme.view": true, "theme.activate": true, "theme.upload": true } as Record<string, boolean>,
  items = BASE,
  active = "default",
  effective = undefined as string | undefined,
  dev = false,
  post = (_s: Sent, _st: State): Response | Promise<Response> => new Response(null, { status: 204 }),
  list = (st: State): Response | Promise<Response> =>
    json(200, { items: st.items, active_key: st.active, effective_key: st.effective, dev_build: st.dev }),
  me = (): Response | Promise<Response> => json(200, { user: { id: "u1", email: "op@ondolith.test", role: "operator" }, can }),
  detail = (key: string): Response | Promise<Response> => json(200, { key, name: key, state: "ok", theme: { ...PREVIEW_THEME, key } }),
} = {}) {
  const state: State = { items, active, effective: effective ?? active, dev, sent: [] };
  const f = mockApi(async (req) => {
    const path = new URL(req.url).pathname;
    if (path === "/api/me") return me();
    if (req.method === "GET") return path.startsWith("/api/admin/themes/") ? detail(path.split("/").pop()!) : list(state);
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

  it("활성_키가_깨져_대체됐으면_대체된_행에_켜기가_있고_활성_행에는_삭제가_없다", async () => {
    renderThemes({ items: [...BASE, row("x", { name: "깨진활성", state: "invalid" })], active: "x", effective: "default" });
    const def = await rowOf("기본");
    expect(def.getByRole("button", { name: "켜기" })).toBeInTheDocument();
    const x = await rowOf("깨진활성");
    expect(x.queryByRole("button", { name: "삭제" })).toBeNull();
    expect(x.queryByRole("button", { name: "켜기" })).toBeNull();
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
    expect(screen.queryAllByRole("button").filter((b) => b.textContent !== "미리보기")).toHaveLength(0);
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
    expect(screen.queryAllByRole("button").filter((b) => b.textContent !== "미리보기")).toHaveLength(0);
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

  describe("미리보기", () => {
    const box = () => screen.findByRole("group", { name: "테마 미리보기" });
    const requests = (f: ReturnType<typeof renderThemes>["f"]) => f.mock.calls.map(([r]) => `${r.method} ${new URL(r.url).pathname}`);

    it("누르면_GET_상세만_나가고_POST_는_없고_상자에만_적용된다", async () => {
      const { f, state } = renderThemes();
      const user = userEvent.setup();
      await user.click((await rowOf("어둡게")).getByRole("button", { name: "미리보기" }));
      const b = await box();
      expect(b).toHaveAttribute("data-font", "serif");
      expect(b).toHaveAttribute("data-density", "relaxed");
      expect(b.style.getPropertyValue("--primary")).toBe("#0b5cad");
      expect(b.querySelector("header")).toHaveClass("flex-col");
      expect(requests(f)).toContain("GET /api/admin/themes/dark");
      expect(requests(f).filter((r) => !r.startsWith("GET"))).toEqual([]);
      expect(state.sent).toHaveLength(0);
      expect(document.documentElement.hasAttribute("style")).toBe(false);
      expect(Object.keys(document.documentElement.dataset)).toEqual([]);
    });

    it("다른_행을_누르면_상자가_그_테마로_바뀐다", async () => {
      renderThemes({
        detail: (key) => json(200, { key, name: key, state: "ok", theme: { ...PREVIEW_THEME, key, font: key === "dark" ? "mono" : "serif" } }),
      });
      const user = userEvent.setup();
      await user.click((await rowOf("기본")).getByRole("button", { name: "미리보기" }));
      await waitFor(async () => expect(await box()).toHaveAttribute("data-font", "serif"));
      await user.click((await rowOf("어둡게")).getByRole("button", { name: "미리보기" }));
      await waitFor(async () => expect(await box()).toHaveAttribute("data-font", "mono"));
      expect(screen.getAllByRole("group", { name: "테마 미리보기" })).toHaveLength(1);
    });

    it("깨진_테마는_theme_null_이라_고정_문구만", async () => {
      renderThemes({
        items: [...BASE, row("bad", { name: "깨진", state: "invalid" })],
        detail: (key) => json(200, { key, name: key, state: "invalid", theme: null }),
      });
      await userEvent.setup().click((await rowOf("깨진")).getByRole("button", { name: "미리보기" }));
      expect(await screen.findByText("미리볼 수 없는 테마입니다")).toBeInTheDocument();
      expect(screen.queryByRole("group", { name: "테마 미리보기" })).toBeNull();
    });

    it("상세를_못_읽으면_고정_문구이고_응답_내용을_되비추지_않는다", async () => {
      renderThemes({ detail: () => json(500, { detail: "<img src=x>" }) });
      await userEvent.setup().click((await rowOf("기본")).getByRole("button", { name: "미리보기" }));
      expect(await screen.findByText("미리보기를 불러오지 못했습니다")).toBeInTheDocument();
      expect(document.querySelector("img")).toBeNull();
    });

    it("상세_요청이_거절되면_500_과_같은_고정_문구", async () => {
      renderThemes({ detail: () => Promise.reject(new TypeError("network down")) });
      await userEvent.setup().click((await rowOf("기본")).getByRole("button", { name: "미리보기" }));
      expect(await screen.findByText("미리보기를 불러오지 못했습니다")).toBeInTheDocument();
    });

    /** key 별로 붙잡는 상세. 풀면 그 키의 폰트로 답한다 */
    const gated = () => {
      const gates: Record<string, () => void> = {};
      const detail = (key: string) =>
        new Promise<Response>((resolve) => {
          const answer = () => resolve(json(200, { key, name: key, state: "ok", theme: { ...PREVIEW_THEME, key, font: key === "dark" ? "mono" : "serif" } }));
          if (key === "default") gates[key] = answer;
          else answer();
        });
      return { gates, detail };
    };

    it("늦게_온_앞_행의_응답은_뒤에_누른_행의_상자를_덮지_않는다", async () => {
      const { gates, detail } = gated();
      renderThemes({ detail });
      const user = userEvent.setup();
      await user.click((await rowOf("기본")).getByRole("button", { name: "미리보기" }));
      await user.click((await rowOf("어둡게")).getByRole("button", { name: "미리보기" }));
      expect(await box()).toHaveAttribute("data-font", "mono");
      await waitFor(() => expect(gates.default).toBeDefined());
      await act(async () => gates.default!());
      expect(await box()).toHaveAttribute("data-font", "mono");
      expect(screen.getByRole("heading", { name: "미리보기: 어둡게" })).toBeInTheDocument();
    });

    it("늦게_온_행의_응답은_그_사이_누른_선언_미리보기를_덮지_않는다", async () => {
      const { gates, detail } = gated();
      renderThemes({ detail });
      const user = userEvent.setup();
      await user.click((await rowOf("기본")).getByRole("button", { name: "미리보기" }));
      await user.upload(await screen.findByLabelText("선언 파일(.json)"), new File([JSON.stringify({ name: "내 테마", font: "mono" })], "m.json", { type: "application/json" }));
      await user.click(await screen.findByRole("button", { name: "선언 미리보기" }));
      expect(await box()).toHaveAttribute("data-font", "mono");
      await waitFor(() => expect(gates.default).toBeDefined());
      await act(async () => gates.default!());
      expect(await box()).toHaveAttribute("data-font", "mono");
      expect(screen.getByRole("heading", { name: "미리보기: 내 테마" })).toBeInTheDocument();
    });

    it("theme_view_만_있어도_미리보기가_된다", async () => {
      renderThemes({ can: { "theme.view": true } });
      await userEvent.setup().click((await rowOf("기본")).getByRole("button", { name: "미리보기" }));
      expect(await box()).toBeInTheDocument();
    });

    it("올리기_전_선언은_서버를_거치지_않고_미리보기_된다", async () => {
      const { f, state } = renderThemes();
      const user = userEvent.setup();
      const decl = { format: 1, key: "mine", name: "내 테마", base: "dark", font: "mono", layout: { header: "centered" },
        colors: { background: "#FBFDFF", foreground: "#0b1b2b", muted: "#e6eef7", "muted-foreground": "#3a4d63", primary: "#0B5CAD", "primary-foreground": "#ffffff", border: "#b8c7d9" } };
      await user.upload(await screen.findByLabelText("선언 파일(.json)"), new File([JSON.stringify(decl)], "mine.json", { type: "application/json" }));
      await user.click(await screen.findByRole("button", { name: "선언 미리보기" }));
      const b = await box();
      expect(b).toHaveAttribute("data-font", "mono");
      expect(b).toHaveClass("dark");
      expect(b.style.getPropertyValue("--primary")).toBe("#0b5cad");
      expect(b.querySelector("header")).toHaveClass("flex-col");
      expect(state.sent).toHaveLength(0);
      expect(requests(f).filter((r) => r !== "GET /api/me" && r !== "GET /api/admin/themes")).toEqual([]);
    });

    it("올리기_전_선언의_주입_값과_엉뚱한_모양은_상자에_들어가지_않는다", async () => {
      renderThemes();
      const user = userEvent.setup();
      const decl = { colors: { primary: "#fff;}", border: 7 }, font: { x: 1 }, density: "wide", layout: "centered" };
      await user.upload(await screen.findByLabelText("선언 파일(.json)"), new File([JSON.stringify(decl)], "x.json", { type: "application/json" }));
      await user.click(await screen.findByRole("button", { name: "선언 미리보기" }));
      const b = await box();
      expect(b.style.getPropertyValue("--primary")).toBe("");
      expect(b.hasAttribute("style")).toBe(false);
      expect(b).toHaveAttribute("data-font", "sans");
      expect(b).toHaveAttribute("data-density", "normal");
      expect(b.querySelector("header")).not.toHaveClass("flex-col");
    });
  });

  describe("올리기 폼", () => {
    const PASSWORD = "reauth-pass-fake-5";
    const DECL = { schema: 1, key: "mine", name: "내 테마" };
    const MiB = 1024 * 1024;
    const declFile = (text = JSON.stringify(DECL), name = "mine.json") => new File([text], name, { type: "application/json" });
    const input = () => screen.findByLabelText("선언 파일(.json)");
    const send = () => screen.findByRole("button", { name: "올리기" });
    /** 올리면 목록에 행을 더한다 */
    const accept = (s: Sent, st: State) => {
      const b = s.body as { key: string; name: string };
      st.items = [...st.items, row(b.key, { name: b.name })];
      return json(201, { key: b.key });
    };
    const pick = async (user: ReturnType<typeof userEvent.setup>, file: File) => user.upload(await input(), file);
    /** 칸의 files 를 받아 둔다 — jsdom 은 FileList 가 아닌 값을 넣지 못하고, user.upload 는 읽기만 되는 files 를 남긴다 */
    const drop = async (...files: File[]) => {
      const el = await input();
      let held: unknown = (el as HTMLInputElement).files;
      Object.defineProperty(el, "files", { configurable: true, get: () => held, set: (v) => (held = v) });
      return fireEvent.drop(el, { dataTransfer: { files, types: ["Files"] } });
    };
    const names = async () => Array.from(((await input()) as HTMLInputElement).files ?? [], (f) => f.name);

    it("고른_a_json_뒤에_b_json_을_놓으면_칸의_이름과_올라가는_선언이_b_이고_받을_수_없는_놓기는_칸을_그대로_둔다(FR-721)", async () => {
      const { state } = renderThemes({ post: accept });
      const user = userEvent.setup();
      const B = { ...DECL, key: "other", name: "다른 테마" };
      await pick(user, declFile(JSON.stringify(DECL), "a.json"));
      await send();
      await drop(new File(["x"], "c.png", { type: "image/png" }));
      expect(await names()).toEqual(["a.json"]);
      // 칸은 하나만 받는다(multiple 아님)
      await drop(declFile(JSON.stringify(B), "b1.json"), declFile(JSON.stringify(B), "b2.json"));
      expect(await screen.findByText("파일 하나만 놓을 수 있습니다")).toBeInTheDocument();
      expect(await names()).toEqual(["a.json"]);
      await drop(declFile(JSON.stringify(B), "b.json"));
      expect(await names()).toEqual(["b.json"]);
      await waitFor(() => expect(screen.queryByText("파일 하나만 놓을 수 있습니다")).toBeNull());
      await user.click(await send());
      expect(await screen.findByText("테마를 올렸습니다")).toBeInTheDocument();
      expect(state.sent).toEqual([{ path: "/api/admin/themes", body: B }]);
    });

    it("끌어다_놓아도_고른_것과_같다_확장자만_json_이어도_받는다(FR-721, 6-A)", async () => {
      const { state } = renderThemes({ post: accept });
      const user = userEvent.setup();
      // 놓을 자리를 연다(dragover 의 기본 동작을 막아야 drop 이 온다)
      expect(fireEvent.dragOver(await input(), { dataTransfer: { types: ["Files"] } })).toBe(false);
      // 놓기의 기본 동작(브라우저가 파일을 연다)을 막는다
      expect(await drop(new File([JSON.stringify(DECL)], "MINE.JSON", { type: "" }))).toBe(false);
      await user.click(await send());
      expect(await screen.findByText("테마를 올렸습니다")).toBeInTheDocument();
      expect(state.sent).toEqual([{ path: "/api/admin/themes", body: DECL }]);
    });

    it("JSON_이_아니거나_1_MiB_를_넘는_파일을_놓으면_칸_오류이고_앞서_고른_선언은_그대로_올라간다", async () => {
      const { state } = renderThemes({ post: accept });
      const user = userEvent.setup();
      await pick(user, declFile());
      await send();
      await drop(new File(["x"], "a.png", { type: "image/png" }));
      expect(await screen.findByText("JSON 파일만 놓을 수 있습니다")).toBeInTheDocument();
      expect(await input()).toHaveAccessibleDescription("JSON 파일만 놓을 수 있습니다");
      await drop(declFile(`{"a":"${"x".repeat(MiB)}"}`, "big.json"));
      expect(await screen.findByText("파일이 너무 큽니다(1 MiB 까지)")).toBeInTheDocument();
      await user.click(await send());
      expect(await screen.findByText("테마를 올렸습니다")).toBeInTheDocument();
      expect(state.sent).toEqual([{ path: "/api/admin/themes", body: DECL }]);
      // 올리면 놓기 오류도 지운다
      expect(screen.queryByText("파일이 너무 큽니다(1 MiB 까지)")).toBeNull();
    });

    it("정상_업로드는_본문이_파일의_JSON_과_같고_알림_목록_갱신_초점은_h2_켜지_않는다", async () => {
      const { state } = renderThemes({ post: accept });
      const user = userEvent.setup();
      await pick(user, declFile());
      await user.click(await send());
      expect(await screen.findByText("테마를 올렸습니다")).toBeInTheDocument();
      expect(state.sent).toEqual([{ path: "/api/admin/themes", body: DECL }]);
      expect(await rowOf("내 테마")).toBeTruthy();
      await waitFor(() => expect(h2()).toHaveFocus());
      expect(cells(await rowOf("내 테마"))[5]).toBe("—");
      expect(screen.queryByRole("button", { name: "올리기" })).toBeNull();
      expect((await input() as HTMLInputElement).value).toBe("");
    });

    it("JSON_이_아니면_요청_없이_칸_오류", async () => {
      const { state } = renderThemes({ post: accept });
      const user = userEvent.setup();
      await pick(user, declFile("이건 JSON 이 아님", "no.json"));
      expect(await screen.findByText("JSON 파일이 아닙니다")).toBeInTheDocument();
      expect(screen.queryByRole("button", { name: "올리기" })).toBeNull();
      expect(await input()).toHaveAccessibleDescription("JSON 파일이 아닙니다");
      expect(state.sent).toHaveLength(0);
    });

    it("객체가_아닌_JSON_도_같은_오류", async () => {
      renderThemes({ post: accept });
      await pick(userEvent.setup(), declFile("[1,2]"));
      expect(await screen.findByText("JSON 파일이 아닙니다")).toBeInTheDocument();
      expect(screen.queryByRole("button", { name: "올리기" })).toBeNull();
    });

    it("1_MiB_를_넘으면_요청_없이_오류", async () => {
      const { state } = renderThemes({ post: accept });
      await pick(userEvent.setup(), declFile(`{"a":"${"x".repeat(MiB)}"}`));
      expect(await screen.findByText("파일이 너무 큽니다(1 MiB 까지)")).toBeInTheDocument();
      expect(screen.queryByRole("button", { name: "올리기" })).toBeNull();
      expect(state.sent).toHaveLength(0);
    });

    it("422_는_경로와_서버_문구를_목록으로_보이고_초점이_간다", async () => {
      renderThemes({
        post: () => problem(422, { errors: { "colors.primary": "색 형식이 맞지 않습니다", "layout.header": "모르는 값입니다" } }),
      });
      const user = userEvent.setup();
      await pick(user, declFile());
      await user.click(await send());
      const list = await screen.findByRole("list", { name: "선언 오류" });
      expect(within(list).getAllByRole("listitem").map((li) => li.textContent)).toEqual([
        "colors.primary: 색 형식이 맞지 않습니다",
        "layout.header: 모르는 값입니다",
      ]);
      expect(list.closest("[aria-live]")).not.toBeNull();
      await waitFor(() => expect(list).toHaveFocus());
      expect(screen.queryByText("테마를 올렸습니다")).toBeNull();
    });

    it("409_는_서버_문구를_알림으로", async () => {
      renderThemes({ post: () => problem(409, { detail: "사용 중인 테마는 덮어쓸 수 없습니다. 다른 테마를 켠 뒤 올리세요" }) });
      const user = userEvent.setup();
      await pick(user, declFile());
      await user.click(await send());
      expect(await screen.findByRole("alert")).toHaveTextContent("사용 중인 테마는 덮어쓸 수 없습니다. 다른 테마를 켠 뒤 올리세요");
    });

    it("새_파일을_고르면_앞_업로드의_실패_알림이_지워진다", async () => {
      renderThemes({ post: () => problem(409, { detail: "사용 중인 테마는 덮어쓸 수 없습니다" }) });
      const user = userEvent.setup();
      await pick(user, declFile());
      await user.click(await send());
      expect(await screen.findByRole("alert")).toHaveTextContent("사용 중인 테마는 덮어쓸 수 없습니다");
      await pick(user, declFile(JSON.stringify({ ...DECL, key: "other" }), "other.json"));
      await send();
      expect(screen.queryByRole("alert")).toBeNull();
    });

    it("새_파일을_고르면_앞_422_목록이_지워진다", async () => {
      renderThemes({ post: () => problem(422, { errors: { "colors.primary": "색 형식이 맞지 않습니다" } }) });
      const user = userEvent.setup();
      await pick(user, declFile());
      await user.click(await send());
      await screen.findByRole("list", { name: "선언 오류" });
      await pick(user, declFile(JSON.stringify({ ...DECL, key: "other" }), "other.json"));
      await send();
      expect(screen.queryByRole("list", { name: "선언 오류" })).toBeNull();
      expect(screen.queryByText("선언에 다음 오류가 있습니다")).toBeNull();
    });

    it("재인증이_필요하면_비밀번호를_물어_통과하면_같은_본문을_다시_보낸다", async () => {
      let calls = 0;
      const { state } = renderThemes({
        post: (s, st) => {
          if (s.path === "/api/admin/reauth") return new Response(null, { status: 204 });
          if (calls++ === 0) return problem(403, { type: REAUTH_TYPE, status: 403, detail: "비밀번호를 다시 입력하세요" });
          return accept(s, st);
        },
      });
      const user = userEvent.setup();
      await pick(user, declFile());
      await user.click(await send());
      await user.type(await screen.findByLabelText("관리자 비밀번호 재확인"), `${PASSWORD}{Enter}`);
      expect(await screen.findByText("테마를 올렸습니다")).toBeInTheDocument();
      expect(state.sent.map((s) => s.path)).toEqual(["/api/admin/themes", "/api/admin/reauth", "/api/admin/themes"]);
      expect(state.sent[2]?.body).toEqual(DECL);
      expect(screen.queryByRole("alertdialog")).toBeNull();
    });

    it("theme_upload_가_없으면_올리기_섹션이_없다", async () => {
      renderThemes({ can: { "theme.view": true, "theme.activate": true } });
      await table();
      expect(screen.queryByRole("heading", { name: "테마 올리기" })).toBeNull();
      expect(screen.queryByLabelText("선언 파일(.json)")).toBeNull();
    });

    it("theme_upload_가_있으면_테마_올리기_섹션", async () => {
      renderThemes();
      expect(await screen.findByRole("heading", { name: "테마 올리기", level: 3 })).toBeInTheDocument();
    });

    it("보내는_동안_두_번_눌러도_한_번만_보낸다", async () => {
      let release: (r: Response) => void = () => {};
      const gate = new Promise<Response>((r) => (release = r));
      const { state } = renderThemes({ post: () => gate });
      const user = userEvent.setup();
      await pick(user, declFile());
      const button = await send();
      await user.dblClick(button);
      await waitFor(() => expect(state.sent).toHaveLength(1));
      expect(button).toHaveAttribute("aria-disabled", "true");
      release(json(201, { key: "mine" }));
      expect(await screen.findByText("테마를 올렸습니다")).toBeInTheDocument();
      expect(state.sent).toHaveLength(1);
    });
  });
});
