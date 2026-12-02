import { useQueryClient, type QueryClient } from "@tanstack/react-query";
import { cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { SiteMenu } from "@/features/site/SiteMenu";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { MenusPage } from "./MenusPage";

afterEach(() => vi.unstubAllGlobals());

const U = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
type Item = { id: string; title: string; url: string; parent_id: string | null; sort_order: number };
const item = (n: number, title: string, over: Partial<Item> = {}): Item => ({ id: U(n), title, url: `/m${n}`, parent_id: null, sort_order: 0, ...over });

const problem = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });

let client: QueryClient;
function Grab() {
  client = useQueryClient();
  return null;
}

type Sent = { path: string; body: unknown };
type State = { items: Item[]; sent: Sent[] };

/** GET 은 state.items 를 낸다. POST 는 sent 에 쌓고 post 가 답한다(기본 204). */
function renderMenus({
  items = [] as Item[],
  post = (_s: Sent, _st: State): Response => new Response(null, { status: 204 }),
  get = (st: State): Response | Promise<Response> => json(200, { items: st.items }),
  publicMenu = false,
} = {}) {
  const state: State = { items, sent: [] };
  const f = mockApi(async (req) => {
    const path = new URL(req.url).pathname;
    if (path === "/api/menus") return json(200, { items: [] });
    if (req.method === "GET") return get(state);
    const text = await req.text();
    const sent = { path, body: text ? JSON.parse(text) : null };
    state.sent.push(sent);
    return post(sent, state);
  });
  renderWithQuery(
    <>
      <Grab />
      <MenusPage />
      {publicMenu && <SiteMenu />}
    </>,
    "/admin/menus",
    { notice: true },
  );
  return { f, state };
}

const list = async () => within(await screen.findByRole("list", { name: "메뉴 목록" }));
const titlesOf = (l: ReturnType<typeof within>) => l.getAllByRole("listitem").map((li: HTMLElement) => li.querySelector(":scope > div > span")?.textContent);
const parentOptions = () => within(screen.getByRole("combobox", { name: "상위 메뉴" })).getAllByRole("option").map((o) => o.textContent);
const h2 = () => screen.getByRole("heading", { name: "메뉴", level: 2 });
const rowOf = async (title: string) => within((await list()).getByText(title).closest("li")!);

describe("MenusPage", () => {
  it("평면_응답이_트리_순서와_중첩으로_그려지고_닿지_않는_행은_끝에", async () => {
    // 순환 A↔B 를 응답 앞과 가운데에 둔다 — 그래도 끝에 온다
    renderMenus({
      items: [
        item(1, "순환A", { parent_id: U(4) }),
        item(2, "소개"),
        item(3, "예시", { parent_id: U(2) }),
        item(4, "순환B", { parent_id: U(1) }),
        item(5, "처음"),
      ],
    });
    const l = await list();
    expect(titlesOf(l)).toEqual(["소개", "예시", "처음", "순환A", "순환B"]);
    // 예시는 소개 li 안의 하위 목록에 있다. 순환 행은 맨 위 목록의 직계다
    const intro = await rowOf("소개");
    expect(titlesOf(intro)).toEqual(["예시"]);
    expect(intro.getByRole("list")).toContainElement(intro.getByText("예시"));
    expect(parentOptions()).toEqual(["없음(맨 위)", "소개", "— 예시", "처음", "순환A", "순환B"]);
  });

  it("깊이_10_아래는_닿지_않은_행으로_끝에_깊이_1", async () => {
    const chain = Array.from({ length: 11 }, (_, i) => item(i + 1, `단계${i + 1}`, { parent_id: i === 0 ? null : U(i) }));
    renderMenus({ items: chain });
    const l = await list();
    expect(titlesOf(l)).toEqual(chain.map((c) => c.title));
    // 11단계는 뿌리에서 닿지 않아 맨 위 목록의 직계다
    expect(parentOptions().at(-1)).toBe("단계11");
    expect((await rowOf("단계10")).queryByText("단계11")).toBeNull();
  });

  it("줄마다_제목과_링크는_글자이고_링크로_그리지_않는다", async () => {
    renderMenus({
      items: [item(1, "<img src=x onerror=alert(1)>", { url: "https://example.com/a" }), item(2, "자바", { url: "javascript:alert(1)" })],
    });
    const l = await list();
    expect(l.getByText("<img src=x onerror=alert(1)>")).toBeInTheDocument();
    expect(l.getByText("https://example.com/a").tagName).toBe("CODE");
    expect(l.getByText("javascript:alert(1)").tagName).toBe("CODE");
    expect(l.queryAllByRole("link")).toHaveLength(0);
    expect(document.querySelector("a[href]")).toBeNull();
    expect(document.querySelector("img")).toBeNull();
  });

  it("상위_메뉴_select_는_고치기_상태에서_자기와_자손을_뺀다", async () => {
    renderMenus({ items: [item(1, "소개"), item(2, "예시", { parent_id: U(1) }), item(3, "하위", { parent_id: U(2) }), item(4, "처음")] });
    const user = userEvent.setup();
    expect(await screen.findByRole("button", { name: "추가" })).toBeInTheDocument();
    await user.click((await rowOf("소개")).getAllByRole("button", { name: "고치기" })[0]!);
    expect(parentOptions()).toEqual(["없음(맨 위)", "처음"]);
    expect(screen.getByLabelText("제목")).toHaveValue("소개");
    expect(screen.getByRole("button", { name: "저장" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "취소" })).toBeInTheDocument();
    // 다른 항목으로 옮겨 열면 그 항목 기준이다 — 부모 값도 실린다
    await user.click(within(screen.getByRole("list", { name: "메뉴 목록" })).getAllByRole("button", { name: "고치기" })[1]!);
    expect(parentOptions()).toEqual(["없음(맨 위)", "소개", "처음"]);
    expect(screen.getByLabelText("제목")).toHaveValue("예시");
    expect(screen.getByRole("combobox", { name: "상위 메뉴" })).toHaveValue(U(1));
    await user.click(screen.getByRole("button", { name: "취소" }));
    // 누른 단추가 사라지므로 초점은 h2 로
    expect(h2()).toHaveFocus();
    expect(screen.getByRole("button", { name: "추가" })).toBeInTheDocument();
    expect(screen.getByLabelText("제목")).toHaveValue("");
    expect(parentOptions()).toHaveLength(5);
  });

  it("순환_행을_고치기로_열어도_select_가_그려지고_순환의_두_행은_없다", async () => {
    renderMenus({ items: [item(1, "순환A", { parent_id: U(2) }), item(2, "순환B", { parent_id: U(1) }), item(3, "처음")] });
    const user = userEvent.setup();
    await user.click((await rowOf("순환A")).getByRole("button", { name: "고치기" }));
    expect(parentOptions()).toEqual(["없음(맨 위)", "처음"]);
    // 고를 수 없는 부모(B)를 값으로 들고 있지 않는다 — 저장하면 맨 위로 간다
    expect(screen.getByRole("combobox", { name: "상위 메뉴" })).toHaveValue("");
  });

  it.each([["javascript:alert(1)"], ["//evil.example/x"]])("링크_칸_%s_는_사용할_수_없는_링크이고_요청이_없다", async (url) => {
    const { state } = renderMenus();
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText("제목"), "소개");
    await user.type(screen.getByLabelText("링크"), url);
    await user.click(screen.getByRole("button", { name: "추가" }));
    expect(await screen.findByText("사용할 수 없는 링크입니다")).toBeInTheDocument();
    expect(screen.getByLabelText("링크")).toHaveFocus();
    expect(state.sent).toEqual([]);
  });

  it("순서_칸은_정수만이고_빈_칸은_0", async () => {
    const { state } = renderMenus();
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText("제목"), "소개");
    await user.type(screen.getByLabelText("링크"), "/about");
    await user.type(screen.getByLabelText("순서"), "1.5");
    await user.click(screen.getByRole("button", { name: "추가" }));
    expect(await screen.findByText("정수로 입력하세요")).toBeInTheDocument();
    expect(state.sent).toEqual([]);
    await user.clear(screen.getByLabelText("순서"));
    await user.click(screen.getByRole("button", { name: "추가" }));
    await waitFor(() => expect(state.sent).toHaveLength(1));
    expect(state.sent[0]).toEqual({ path: "/api/admin/menus", body: { title: "소개", url: "/about", sort_order: 0 } });
  });

  it.each([["-"], ["1e"], ["."]])("순서_칸의_불완전한_숫자_%s_는_0_으로_저장하지_않고_정수로_입력하세요", async (typed) => {
    const { state } = renderMenus();
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText("제목"), "소개");
    await user.type(screen.getByLabelText("링크"), "/about");
    await user.type(screen.getByLabelText("순서"), typed);
    await user.click(screen.getByRole("button", { name: "추가" }));
    expect(await screen.findByText("정수로 입력하세요")).toBeInTheDocument();
    expect(state.sent).toEqual([]);
  });

  it("422_는_칸_옆_오류와_첫_칸_초점", async () => {
    renderMenus({ post: () => problem(422, { status: 422, errors: { url: "사용할 수 없는 링크입니다", title: "필수입니다" } }) });
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText("제목"), "소개");
    await user.type(screen.getByLabelText("링크"), "/about");
    await user.click(screen.getByRole("button", { name: "추가" }));
    const url = screen.getByLabelText("링크");
    await waitFor(() => expect(url).toHaveFocus());
    expect(url).toHaveAccessibleDescription(expect.stringContaining("사용할 수 없는 링크입니다"));
    expect(screen.getByLabelText("제목")).toHaveAccessibleDescription("필수입니다");
    // 422 는 알림 띠를 띄우지 않는다
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("422_parent_id_는_select_에_sort_order_는_순서_칸에_초점과_문구", async () => {
    const answers = [{ parent_id: "메뉴는 10단계까지 둘 수 있습니다" }, { sort_order: "정수로 입력하세요" }];
    renderMenus({ items: [item(1, "상위")], post: () => problem(422, { status: 422, errors: answers.shift() }) });
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText("제목"), "소개");
    await user.type(screen.getByLabelText("링크"), "/about");
    await user.selectOptions(screen.getByRole("combobox", { name: "상위 메뉴" }), "상위");
    await user.click(screen.getByRole("button", { name: "추가" }));
    const select = screen.getByRole("combobox", { name: "상위 메뉴" });
    await waitFor(() => expect(select).toHaveFocus());
    expect(select).toHaveAccessibleDescription("메뉴는 10단계까지 둘 수 있습니다");
    await user.click(screen.getByRole("button", { name: "추가" }));
    const order = screen.getByLabelText("순서");
    await waitFor(() => expect(order).toHaveFocus());
    expect(order).toHaveAccessibleDescription("정수로 입력하세요");
    expect(select).not.toHaveAccessibleDescription("메뉴는 10단계까지 둘 수 있습니다");
  });

  it("상한_422_는_제목_칸_옆에_문구와_초점", async () => {
    renderMenus({ post: () => problem(422, { status: 422, errors: { title: "메뉴는 100개까지 둘 수 있습니다" } }) });
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText("제목"), "소개");
    await user.type(screen.getByLabelText("링크"), "/about");
    await user.click(screen.getByRole("button", { name: "추가" }));
    const title = screen.getByLabelText("제목");
    await waitFor(() => expect(title).toHaveFocus());
    expect(title).toHaveAccessibleDescription("메뉴는 100개까지 둘 수 있습니다");
  });

  it("삭제_설명에_자손_수", async () => {
    const { state } = renderMenus({
      items: [item(1, "소개"), item(2, "예시", { parent_id: U(1) }), item(3, "하위", { parent_id: U(2) })],
      post: (s, st) => {
        st.items = st.items.filter((i) => !s.path.includes(i.id));
        return new Response(null, { status: 204 });
      },
    });
    const user = userEvent.setup();
    await user.click((await rowOf("소개")).getAllByRole("button", { name: "삭제" })[0]!);
    const dialog = await screen.findByRole("alertdialog");
    expect(dialog).toHaveTextContent("소개을 지웁니다");
    expect(dialog).toHaveTextContent("하위 메뉴 2개도 함께 지워집니다");
    await user.click(within(dialog).getByRole("button", { name: "취소" }));
    // 잎은 하위 메뉴 문구가 없다
    await user.click((await rowOf("하위")).getByRole("button", { name: "삭제" }));
    const leaf = await screen.findByRole("alertdialog");
    expect(leaf).toHaveTextContent("하위을 지웁니다");
    expect(leaf).not.toHaveTextContent("하위 메뉴");
    await user.click(within(leaf).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(state.sent).toHaveLength(1));
    expect(state.sent[0]!.path).toBe(`/api/admin/menus/${U(3)}/delete`);
    expect(await screen.findByText("메뉴를 지웠습니다")).toBeInTheDocument();
    await waitFor(() => expect(h2()).toHaveFocus());
  });

  it("추가_뒤_목록_응답이_늦은_동안_제목_칸에_둔_초점과_입력은_응답이_와도_그대로", async () => {
    let release!: () => void;
    const gate = new Promise<void>((r) => (release = r));
    const { state } = renderMenus({
      post: (_s, st) => {
        st.items = [item(1, "소개")];
        return new Response(null, { status: 204 });
      },
      get: async (st) => {
        if (st.sent.length > 0) await gate;
        return json(200, { items: st.items });
      },
    });
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText("제목"), "소개");
    await user.type(screen.getByLabelText("링크"), "/about");
    await user.click(screen.getByRole("button", { name: "추가" }));
    expect(await screen.findByText("메뉴를 추가했습니다")).toBeInTheDocument();
    // 다시 읽는 응답이 아직 없다 — 사용자는 다음 항목을 치기 시작한다
    await user.click(screen.getByLabelText("제목"));
    await user.type(screen.getByLabelText("제목"), "셋");
    release();
    await (await list()).findByText("소개");
    // 칸을 다시 누르지 않고 이어 친다 — 초점이 옮겨졌으면 입력이 칸에 들어가지 않는다
    await user.type(screen.getByLabelText("제목"), "넷", { skipClick: true });
    expect(screen.getByLabelText("제목")).toHaveFocus();
    expect(screen.getByLabelText("제목")).toHaveValue("셋넷");
    expect(state.sent).toHaveLength(1);
  });

  it("삭제_뒤_다시_읽기가_실패하고_나중에_성공해도_그_사이_옮긴_초점은_그대로", async () => {
    let reads = 0;
    renderMenus({
      items: [item(1, "소개"), item(2, "처음")],
      post: (s, st) => {
        st.items = st.items.filter((i) => !s.path.includes(i.id));
        return new Response(null, { status: 204 });
      },
      get: (st) => (++reads === 2 ? json(500, {}) : json(200, { items: st.items })),
    });
    const user = userEvent.setup();
    await user.click((await rowOf("소개")).getByRole("button", { name: "삭제" }));
    await user.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "확인" }));
    await screen.findByText("메뉴를 지웠습니다");
    await waitFor(() => expect(reads).toBe(2));
    await user.click(screen.getByLabelText("제목"));
    await client.invalidateQueries({ queryKey: ["admin", "menus"] });
    await waitFor(() => expect(screen.queryByText("소개")).toBeNull());
    expect(screen.getByLabelText("제목")).toHaveFocus();
  });

  it.each([
    ["그_항목", 2, 2],
    ["그_조상", 2, 1],
  ])("고치는_중인_%s을_지우면_폼이_추가_상태로_돌아간다", async (_n, editId, deleteId) => {
    const { state } = renderMenus({
      items: [item(1, "소개"), item(2, "예시", { parent_id: U(1) })],
      post: (s, st) => {
        if (s.path.endsWith("/delete")) st.items = st.items.filter((i) => i.id !== U(deleteId) && i.parent_id !== U(deleteId));
        return new Response(null, { status: 204 });
      },
    });
    const user = userEvent.setup();
    const title = editId === 2 ? "예시" : "소개";
    await user.click((await rowOf(title)).getAllByRole("button", { name: "고치기" })[0]!);
    expect(screen.getByRole("button", { name: "저장" })).toBeInTheDocument();
    const gone = deleteId === 2 ? "예시" : "소개";
    await user.click((await rowOf(gone)).getAllByRole("button", { name: "삭제" })[0]!);
    await user.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "확인" }));
    expect(await screen.findByRole("button", { name: "추가" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "저장" })).toBeNull();
    expect(screen.getByLabelText("제목")).toHaveValue("");
    // 지워진 id 로 저장 요청이 나가지 않는다
    await user.type(screen.getByLabelText("제목"), "새것");
    await user.type(screen.getByLabelText("링크"), "/new");
    await user.click(screen.getByRole("button", { name: "추가" }));
    await waitFor(() => expect(state.sent).toHaveLength(2));
    expect(state.sent.map((s) => s.path)).toEqual([`/api/admin/menus/${U(deleteId)}/delete`, "/api/admin/menus"]);
  });

  it("고치는_중이_아닌_항목을_지워도_폼은_그대로", async () => {
    renderMenus({ items: [item(1, "소개"), item(2, "처음")] });
    const user = userEvent.setup();
    await user.click((await rowOf("소개")).getAllByRole("button", { name: "고치기" })[0]!);
    await user.click((await rowOf("처음")).getByRole("button", { name: "삭제" }));
    await user.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "확인" }));
    await screen.findByText("메뉴를 지웠습니다");
    expect(screen.getByRole("button", { name: "저장" })).toBeInTheDocument();
    expect(screen.getByLabelText("제목")).toHaveValue("소개");
  });

  it("404_는_서버_detail_을_보이고_목록을_다시_읽는다", async () => {
    const { f } = renderMenus({
      items: [item(1, "소개")],
      post: (_s, st) => {
        st.items = [];
        return problem(404, { status: 404, detail: "메뉴를 찾을 수 없습니다" });
      },
    });
    const user = userEvent.setup();
    await user.click((await rowOf("소개")).getByRole("button", { name: "고치기" }));
    await user.click(screen.getByRole("button", { name: "저장" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("메뉴를 찾을 수 없습니다");
    const gets = () => f.mock.calls.filter(([r]) => r.method === "GET" && new URL(r.url).pathname === "/api/admin/menus").length;
    await waitFor(() => expect(gets()).toBe(2));
  });

  it("고치는_중_다른_사람이_지운_항목을_저장하면_404_알림과_함께_추가_상태로_돌아간다", async () => {
    const { state } = renderMenus({
      items: [item(1, "소개")],
      post: (_s, st) => {
        st.items = [];
        return problem(404, { status: 404, detail: "메뉴를 찾을 수 없습니다" });
      },
    });
    const user = userEvent.setup();
    await user.click((await rowOf("소개")).getByRole("button", { name: "고치기" }));
    await user.click(screen.getByRole("button", { name: "저장" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("메뉴를 찾을 수 없습니다");
    expect(await screen.findByRole("button", { name: "추가" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "저장" })).toBeNull();
    expect(screen.queryByRole("button", { name: "취소" })).toBeNull();
    expect(screen.getByLabelText("제목")).toHaveValue("");
    // 지워진 id 로 다시 저장 요청이 나가지 않는다
    await user.type(screen.getByLabelText("제목"), "새것");
    await user.type(screen.getByLabelText("링크"), "/new");
    await user.click(screen.getByRole("button", { name: "추가" }));
    await waitFor(() => expect(state.sent).toHaveLength(2));
    expect(state.sent.map((s) => s.path)).toEqual([`/api/admin/menus/${U(1)}`, "/api/admin/menus"]);
  });

  it("삭제_404_도_서버_detail_을_보이고_목록을_다시_읽는다", async () => {
    // 실제 404 는 그사이 지워졌다는 뜻이다 — 다시 읽은 목록에서 그 줄이 빠져도 알림은 남는다
    const { f } = renderMenus({
      items: [item(1, "소개")],
      post: (_s, st) => {
        st.items = [];
        return problem(404, { status: 404, detail: "메뉴를 찾을 수 없습니다" });
      },
    });
    const user = userEvent.setup();
    await user.click((await rowOf("소개")).getByRole("button", { name: "삭제" }));
    await user.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "확인" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("메뉴를 찾을 수 없습니다");
    const gets = () => f.mock.calls.filter(([r]) => r.method === "GET" && new URL(r.url).pathname === "/api/admin/menus").length;
    await waitFor(() => expect(gets()).toBe(2));
  });

  it("성공하면_알림과_공개_메뉴_쿼리도_다시_읽고_폼을_비운다", async () => {
    const { f, state } = renderMenus({ items: [item(1, "상위")], publicMenu: true });
    const publicReads = () => f.mock.calls.filter(([r]) => new URL(r.url).pathname === "/api/menus").length;
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText("제목"), "소개");
    await user.type(screen.getByLabelText("링크"), "/about");
    await user.selectOptions(screen.getByRole("combobox", { name: "상위 메뉴" }), "상위");
    await user.type(screen.getByLabelText("순서"), "-3");
    await waitFor(() => expect(publicReads()).toBe(1));
    await user.click(screen.getByRole("button", { name: "추가" }));
    expect(await screen.findByText("메뉴를 추가했습니다")).toBeInTheDocument();
    await waitFor(() => expect(h2()).toHaveFocus());
    expect(state.sent[0]).toEqual({ path: "/api/admin/menus", body: { title: "소개", url: "/about", parent_id: U(1), sort_order: -3 } });
    await waitFor(() => expect(publicReads()).toBe(2));
    expect(screen.getByLabelText("제목")).toHaveValue("");
    expect(screen.getByLabelText("링크")).toHaveValue("");
    expect(screen.getByRole("combobox", { name: "상위 메뉴" })).toHaveValue("");
    // 고치기 — 맨 위로 옮기면 parent_id 를 보내지 않는다(서버는 없음을 맨 위로 본다)
    await user.click((await rowOf("상위")).getByRole("button", { name: "고치기" }));
    await user.click(screen.getByRole("button", { name: "저장" }));
    expect(await screen.findByText("메뉴를 저장했습니다")).toBeInTheDocument();
    await waitFor(() => expect(h2()).toHaveFocus());
    expect(state.sent[1]).toEqual({ path: `/api/admin/menus/${U(1)}`, body: { title: "상위", url: "/m1", sort_order: 0 } });
    await waitFor(() => expect(publicReads()).toBe(3));
    expect(screen.getByRole("button", { name: "추가" })).toBeInTheDocument();
  });

  it("링크_칸_설명과_첫_상위_메뉴", async () => {
    renderMenus();
    expect(await screen.findByLabelText("링크")).toHaveAccessibleDescription("/about 처럼 / 로 시작하는 주소나 https:// 주소");
    expect(parentOptions()).toEqual(["없음(맨 위)"]);
    expect(screen.getByRole("heading", { name: "메뉴", level: 2 })).toHaveFocus();
  });

  it("쿼리의_gcTime_은_0", async () => {
    renderMenus();
    await list();
    await waitFor(() => expect(client.getQueryCache().find({ queryKey: ["admin", "menus"], exact: true })?.options.gcTime).toBe(0));
  });

  it("LoadFailure_401_403_그_밖", async () => {
    mockApi(() => json(401, { status: 401, detail: "로그인이 필요합니다" }));
    renderWithQuery(<MenusPage />, "/admin/menus", { notice: true });
    expect(await screen.findByRole("alert")).toHaveTextContent("로그인이 끝났습니다");
    expect(screen.getByRole("link", { name: "다시 로그인" })).toHaveAttribute("href", "/login?next=%2Fadmin%2Fmenus");
    cleanup();
    vi.unstubAllGlobals();
    mockApi(() => json(403, { status: 403, detail: "권한이 없습니다" }));
    renderWithQuery(<MenusPage />, "/admin/menus", { notice: true });
    expect(await screen.findByText("권한이 없습니다")).toBeInTheDocument();
    expect(screen.getByRole("heading", { name: "메뉴" })).toBeInTheDocument();
    expect(screen.queryByRole("list", { name: "메뉴 목록" })).toBeNull();
    cleanup();
    vi.unstubAllGlobals();
    mockApi(() => json(500, {}));
    renderWithQuery(<MenusPage />, "/admin/menus", { notice: true });
    expect(await screen.findByRole("alert")).toHaveTextContent("메뉴를 불러오지 못했습니다");
  });
});
