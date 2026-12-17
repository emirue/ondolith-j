import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Link, Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { REAUTH_TYPE } from "@/shared/api/useSave";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { RolesPage } from "./RolesPage";

afterEach(() => vi.unstubAllGlobals());

const R_ADMIN = "00000000-0000-0000-0000-0000000000a1";
const R_MEMBER = "00000000-0000-0000-0000-0000000000a2";
const R_OPERATOR = "00000000-0000-0000-0000-0000000000a3";
const PASSWORD = "reauth-pass-fake-4";

type Grant = { key: string; effective: boolean; board_id?: string | null; board_name?: string | null; theme_key?: string | null; theme_screen?: string | null };
type Role = { id: string; key: string; name: string; description: string; is_superuser: boolean; permissions: Grant[] };
const roles = (): Role[] => [
  { id: R_ADMIN, key: "admin", name: "관리자", description: "설치 관리자", is_superuser: true, permissions: [] },
  { id: R_MEMBER, key: "member", name: "회원", description: "로그인한 모든 사람", is_superuser: false, permissions: [{ key: "log.view", effective: false }] },
  {
    id: R_OPERATOR,
    key: "operator",
    name: "운영자",
    description: "사이트 운영",
    is_superuser: false,
    permissions: [{ key: "admin.access", effective: true }, { key: "log.view", effective: true }],
  },
];
const PERMISSIONS = [
  { key: "admin.access", description: "관리자 화면" },
  { key: "log.view", description: "작업 로그 보기" },
  { key: "user.view", description: "사용자 목록 보기" },
];

const B1 = "00000000-0000-0000-0000-0000000000b1";
const B2 = "00000000-0000-0000-0000-0000000000b2";
const BOARDS = [{ id: B1, name: "시험 공개", slug: "t-public" }, { id: B2, name: "시험 회원", slug: "t-members" }];
// 범위 시험만 쓴다 — 기존 시험의 고르기 목록(PERMISSIONS)을 그대로 두려고 따로 둔다
const SCOPED = [...PERMISSIONS, { key: "post.read", description: "글 읽기", scoped: true }];
// 켜진 테마와 그 선언 화면(서버가 준다 — 프런트는 키를 만들지 않는다)
const OCEAN = { key: "ocean", screens: [{ key: "hero", title: "메인 배너" }, { key: "links", title: "링크" }] };
const view = (permissions: unknown[] = SCOPED, theme: unknown = OCEAN) => (s: State) => json(200, { roles: s.roles, permissions, boards: BOARDS, theme });
const THEMED = [...SCOPED, { key: "theme.edit_content", description: "테마 화면 편집" }];
const withGrants = (id: string, add: Grant[]) => roles().map((r) => (r.id === id ? { ...r, permissions: [...r.permissions, ...add] } : r));

const problem = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });
const NO_CONTENT = () => new Response(null, { status: 204 });

type State = { roles: Role[]; sent: { path: string; body: string }[] };

function renderRoles({ can = { "role.manage": true } as Record<string, boolean>, post = (_p: string, _s: State): Response => NO_CONTENT(), get = (s: State) => json(200, { roles: s.roles, permissions: PERMISSIONS }), list = roles() } = {}) {
  const state: State = { roles: list, sent: [] };
  const f = mockApi(async (req) => {
    const path = new URL(req.url).pathname;
    if (path === "/api/me") return json(200, { can });
    if (req.method === "GET") return get(state);
    state.sent.push({ path, body: await req.text() });
    return post(path, state);
  });
  renderWithQuery(<RolesPage />, "/admin/roles", { notice: true });
  return { f, state };
}

const role = async (name: string) => screen.findByRole("region", { name });
const grant = (section: HTMLElement, key: string) => within(within(section).getByRole("list", { name: "권한" })).getByText(key).closest("li")!;
const heading = () => screen.getByRole("heading", { level: 2, name: "역할" });
const settle = () => act(() => new Promise((r) => setTimeout(r, 50)));
const bodies = (s: State) => s.sent.map((x) => [x.path, JSON.parse(x.body)]);
const options = (select: HTMLElement) => within(select).getAllByRole("option").map((o) => o.textContent);

describe("역할", () => {
  it("역할마다 이름·설명과 권한 목록", async () => {
    renderRoles();
    const op = await role("운영자");
    expect(op).toHaveTextContent("사이트 운영");
    expect(within(within(op).getByRole("list", { name: "권한" })).getAllByRole("listitem").map((li) => li.firstChild?.textContent)).toEqual(["admin.access", "log.view"]);
  });

  it("효력_없음_표시 — 효력 없는 부여에도 빼기가 있다", async () => {
    renderRoles();
    const member = grant(await role("회원"), "log.view");
    expect(member).toHaveTextContent("효력 없음 — 빼세요");
    expect(within(member).getByRole("button", { name: "빼기" })).toBeInTheDocument();
    expect(grant(await role("운영자"), "log.view")).not.toHaveTextContent("효력 없음");
  });

  it("admin_은_모든_권한_편집할_수_없음_고르기_없음", async () => {
    renderRoles();
    const admin = await role("관리자");
    expect(admin).toHaveTextContent("모든 권한(편집할 수 없음)");
    expect(within(admin).queryByRole("combobox")).toBeNull();
    expect(within(admin).queryByRole("button")).toBeNull();
  });

  it("role_manage_가_없으면_바꾸는_단추가_없다", async () => {
    renderRoles({ can: { "role.manage": false } });
    await role("운영자");
    await settle();
    expect(screen.getAllByRole("list", { name: "권한" })).toHaveLength(2);
    expect(screen.queryByRole("combobox")).toBeNull();
    expect(screen.queryByRole("button")).toBeNull();
  });

  it("권한_빼기는_확인_대화상자 — 확인하면 POST 하나, 줄이 사라지면 초점은 h2", async () => {
    const { state } = renderRoles({
      post: (_p, s) => {
        s.roles = s.roles.map((r) => (r.id === R_OPERATOR ? { ...r, permissions: r.permissions.filter((g) => g.key !== "log.view") } : r));
        return NO_CONTENT();
      },
    });
    const u = userEvent.setup();
    await u.click(within(grant(await role("운영자"), "log.view")).getByRole("button", { name: "빼기" }));
    const dialog = screen.getByRole("alertdialog", { name: "권한을 뺄까요?" });
    expect(state.sent).toEqual([]);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(within(within(screen.getByRole("region", { name: "운영자" })).getByRole("list", { name: "권한" })).queryByText("log.view")).toBeNull());
    expect(state.sent.map((s) => [s.path, JSON.parse(s.body)])).toEqual([[`/api/admin/roles/${R_OPERATOR}/permissions/revoke`, { permission: "log.view" }]]);
    expect(screen.getByTestId("notice")).toHaveTextContent("권한을 뺐습니다");
    await waitFor(() => expect(heading()).toHaveFocus());
    await settle();
    expect(heading()).toHaveFocus();
  });

  it("부여_성공_뒤_역할_목록을_다시_읽는다 — 고르기에는 가지지 않은 권한만, 묻지 않고 바로 보낸다", async () => {
    const { f, state } = renderRoles({
      post: (_p, s) => {
        s.roles = s.roles.map((r) => (r.id === R_OPERATOR ? { ...r, permissions: [...r.permissions, { key: "user.view", effective: true }] } : r));
        return NO_CONTENT();
      },
    });
    const u = userEvent.setup();
    const op = await role("운영자");
    const select = within(op).getByRole("combobox", { name: "줄 권한" });
    expect(within(select).getAllByRole("option").map((o) => o.textContent)).toEqual(["user.view"]);
    await u.click(within(op).getByRole("button", { name: "부여" }));
    expect(screen.queryByRole("alertdialog")).toBeNull();
    await waitFor(() => expect(grant(screen.getByRole("region", { name: "운영자" }), "user.view")).toBeInTheDocument());
    expect(state.sent.map((s) => [s.path, JSON.parse(s.body)])).toEqual([[`/api/admin/roles/${R_OPERATOR}/permissions`, { permission: "user.view" }]]);
    expect(f.mock.calls.filter(([req]) => new URL(req.url).pathname === "/api/admin/roles" && req.method === "GET")).toHaveLength(2);
    expect(screen.getByTestId("notice")).toHaveTextContent("권한을 부여했습니다");
  });

  it("권한을_바꾸면_/api/me_를_다시_읽는다 — 부여도 빼기도", async () => {
    const { f } = renderRoles();
    const me = () => f.mock.calls.filter(([req]) => new URL(req.url).pathname === "/api/me").length;
    const u = userEvent.setup();
    const op = await role("운영자");
    await waitFor(() => expect(me()).toBe(1));
    await u.click(within(op).getByRole("button", { name: "부여" }));
    await waitFor(() => expect(me()).toBe(2));
    await u.click(within(grant(op, "log.view")).getByRole("button", { name: "빼기" }));
    await u.click(within(screen.getByRole("alertdialog", { name: "권한을 뺄까요?" })).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(me()).toBe(3));
  });

  it("R9_422_는_고르기_옆_칸_오류_초점은_고르기 — role=alert 없음(M-2)", async () => {
    renderRoles({ post: () => problem(422, { status: 422, errors: { permission: "모두가 갖는 역할에는 방문자 권한만 줄 수 있습니다" } }) });
    const member = await role("회원");
    await userEvent.setup().click(within(member).getByRole("button", { name: "부여" }));
    const select = within(member).getByRole("combobox", { name: "줄 권한" });
    await waitFor(() => expect(select).toHaveFocus());
    expect(within(member).getByText("모두가 갖는 역할에는 방문자 권한만 줄 수 있습니다")).toHaveAttribute("id", select.getAttribute("aria-describedby"));
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("재인증_뒤_R9_422_면_대화상자를_닫고_돌아온_부여_단추가_칸_오류를_읽는다", async () => {
    let calls = 0;
    const { state } = renderRoles({
      post: (path) => {
        if (path === "/api/admin/reauth") return NO_CONTENT();
        if (calls++ === 0) return problem(403, { type: REAUTH_TYPE, status: 403, detail: "비밀번호를 다시 입력하세요" });
        return problem(422, { status: 422, errors: { permission: "모두가 갖는 역할에는 방문자 권한만 줄 수 있습니다" } });
      },
    });
    const u = userEvent.setup();
    const member = await role("회원");
    await u.click(within(member).getByRole("button", { name: "부여" }));
    await u.type(await screen.findByLabelText("관리자 비밀번호 재확인"), `${PASSWORD}{Enter}`);
    await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
    expect(state.sent.map((s) => s.path)).toEqual([`/api/admin/roles/${R_MEMBER}/permissions`, "/api/admin/reauth", `/api/admin/roles/${R_MEMBER}/permissions`]);
    const button = within(member).getByRole("button", { name: "부여" });
    await waitFor(() => expect(button).toHaveFocus());
    const error = within(member).getByText("모두가 갖는 역할에는 방문자 권한만 줄 수 있습니다");
    expect(button.getAttribute("aria-describedby")).toBe(error.id);
  });

  it("visitor_only_역할에는_부여_고르기가_없다 — 방문자 권한이 없으면 R9 가 늘 거절한다", async () => {
    const list = roles().map((r) => ({ ...r, visitor_only: r.key === "member" }));
    renderRoles({ get: () => json(200, { roles: list, permissions: PERMISSIONS.map((p) => ({ ...p, visitor: false })) }) });
    const member = await role("회원");
    expect(within(member).queryByRole("combobox", { name: "줄 권한" })).toBeNull();
    expect(within(member).queryByRole("button", { name: "부여" })).toBeNull();
    // 빼기는 그대로 — 잘못 들어간 것을 빼는 길이다
    expect(within(grant(member, "log.view")).getByRole("button", { name: "빼기" })).toBeInTheDocument();
    expect(within(await role("운영자")).getByRole("combobox", { name: "줄 권한" })).toBeInTheDocument();
  });

  it("visitor_only_역할의_고르기에는_visitor_권한만", async () => {
    const list = roles().map((r) => ({ ...r, visitor_only: r.key === "member" }));
    const perms = PERMISSIONS.map((p) => ({ ...p, visitor: p.key === "user.view" }));
    renderRoles({ get: () => json(200, { roles: list, permissions: perms }) });
    const select = within(await role("회원")).getByRole("combobox", { name: "줄 권한" });
    expect(within(select).getAllByRole("option").map((o) => o.textContent)).toEqual(["user.view"]);
    const op = within(await role("운영자")).getByRole("combobox", { name: "줄 권한" });
    expect(within(op).getAllByRole("option").map((o) => o.textContent)).toEqual(["user.view"]);
  });

  it("범위_가능_권한을_고르면_게시판_고르기가_보이고_고른_게시판의_board_id_를_보낸다 — 기본 「모든 게시판」이면 본문에 board_id 가 없다", async () => {
    // 운영자에게 남는 고르기는 post.read 하나 — 범위 부여는 그 키를 남기고, 전역 부여는 고르기를 없앤다
    const { state } = renderRoles({
      get: view(SCOPED.filter((p) => p.key !== "user.view")),
      post: (_p, s) => {
        const body = JSON.parse(s.sent.at(-1)!.body) as { permission: string; board_id?: string };
        const row = { key: body.permission, effective: true, board_id: body.board_id ?? null, board_name: BOARDS.find((b) => b.id === body.board_id)?.name ?? null };
        s.roles = s.roles.map((r) => (r.id === R_OPERATOR ? { ...r, permissions: [...r.permissions, row] } : r));
        return NO_CONTENT();
      },
    });
    const u = userEvent.setup();
    const op = await role("운영자");
    expect(options(within(op).getByRole("combobox", { name: "줄 권한" }))).toEqual(["post.read"]);
    const board = within(op).getByRole("combobox", { name: "게시판" });
    expect(options(board)).toEqual(["모든 게시판", "시험 공개 (/board/t-public)", "시험 회원 (/board/t-members)"]);
    expect(board).toHaveValue("");
    await u.selectOptions(board, B2);
    const button = within(op).getByRole("button", { name: "부여" });
    await u.click(button);
    await waitFor(() => expect(within(screen.getByRole("region", { name: "운영자" })).getByText("(게시판: 시험 회원)")).toBeInTheDocument());
    // 범위 부여 뒤에도 단추가 남는다 — 초점은 그대로 단추에
    await settle();
    expect(button).toHaveFocus();
    await u.selectOptions(within(op).getByRole("combobox", { name: "게시판" }), "");
    await u.click(within(op).getByRole("button", { name: "부여" }));
    await waitFor(() => expect(within(op).queryByRole("button", { name: "부여" })).toBeNull());
    await waitFor(() => expect(heading()).toHaveFocus());
    expect(bodies(state)).toEqual([
      [`/api/admin/roles/${R_OPERATOR}/permissions`, { permission: "post.read", board_id: B2 }],
      [`/api/admin/roles/${R_OPERATOR}/permissions`, { permission: "post.read" }],
    ]);
  });

  it("범위_가능이_아닌_권한을_고르면_게시판_고르기가_없고_board_id_를_보내지_않는다 — 게시판을 고른 뒤 키를 바꿔도", async () => {
    const { state } = renderRoles({ get: view() });
    const u = userEvent.setup();
    const op = await role("운영자");
    const key = within(op).getByRole("combobox", { name: "줄 권한" });
    expect(key).toHaveValue("user.view");
    expect(within(op).queryByRole("combobox", { name: "게시판" })).toBeNull();
    await u.selectOptions(key, "post.read");
    await u.selectOptions(within(op).getByRole("combobox", { name: "게시판" }), B1);
    await u.selectOptions(key, "user.view");
    expect(within(op).queryByRole("combobox", { name: "게시판" })).toBeNull();
    await u.click(within(op).getByRole("button", { name: "부여" }));
    await waitFor(() => expect(state.sent).toHaveLength(1));
    expect(bodies(state)).toEqual([[`/api/admin/roles/${R_OPERATOR}/permissions`, { permission: "user.view" }]]);
  });

  it("범위_부여_줄은_키_옆에_게시판_이름을_글자로_보인다", async () => {
    renderRoles({ get: view(), list: withGrants(R_OPERATOR, [{ key: "post.read", effective: true, board_id: B1, board_name: "시험 공개" }]) });
    const op = await role("운영자");
    expect(grant(op, "post.read")).toHaveTextContent("post.read(게시판: 시험 공개)");
    expect(grant(op, "admin.access")).not.toHaveTextContent("게시판");
  });

  it("같은_키의_전역_줄과_범위_줄은_따로_보이고_각_빼기가_자기_board_id_만_보낸다", async () => {
    const { state } = renderRoles({
      get: view(),
      list: withGrants(R_OPERATOR, [
        { key: "post.read", effective: true, board_id: null, board_name: null },
        { key: "post.read", effective: true, board_id: B1, board_name: "시험 공개" },
      ]),
    });
    const u = userEvent.setup();
    const rows = () => within(within(screen.getByRole("region", { name: "운영자" })).getByRole("list", { name: "권한" })).getAllByText("post.read").map((e) => e.closest("li")!);
    await role("운영자");
    expect(rows().map((li) => li.textContent?.includes("(게시판: 시험 공개)"))).toEqual([false, true]);
    await u.click(within(rows()[1]).getByRole("button", { name: "빼기" }));
    const dialog = screen.getByRole("alertdialog", { name: "권한을 뺄까요?" });
    expect(dialog).toHaveTextContent("이 역할에서 post.read(게시판: 시험 공개) 권한을 뺍니다");
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
    await u.click(within(rows()[0]).getByRole("button", { name: "빼기" }));
    await u.click(within(screen.getByRole("alertdialog", { name: "권한을 뺄까요?" })).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(state.sent).toHaveLength(2));
    expect(bodies(state)).toEqual([
      [`/api/admin/roles/${R_OPERATOR}/permissions/revoke`, { permission: "post.read", board_id: B1 }],
      [`/api/admin/roles/${R_OPERATOR}/permissions/revoke`, { permission: "post.read" }],
    ]);
  });

  it("전역으로_가진_키만_고르기에서_빠지고_범위로만_가진_키는_남는다", async () => {
    const list = withGrants(R_OPERATOR, [{ key: "post.read", effective: true, board_id: B1, board_name: "시험 공개" }]).map((r) =>
      r.id === R_MEMBER ? { ...r, permissions: [...r.permissions, { key: "post.read", effective: true, board_id: null, board_name: null }] } : r,
    );
    renderRoles({ get: view(), list });
    expect(options(within(await role("운영자")).getByRole("combobox", { name: "줄 권한" }))).toEqual(["user.view", "post.read"]);
    expect(options(within(await role("회원")).getByRole("combobox", { name: "줄 권한" }))).toEqual(["admin.access", "user.view"]);
  });

  // 6-J1 검토 I-3·6-J3: 테마 화면 범위 줄(theme_key·theme_screen)은 전역 줄이 아니다 — 따로 보이고, 빼기는 자기 테마·화면 키를 싣고, 전역 보유로 세지 않는다.
  // 같은 화면 키를 다른 테마에서 준 줄도 따로 보이고, 켜진 테마가 아니면 효력이 없다고 보인다(빼라고 하지 않는다 — 그 테마를 켜면 돌아온다)
  it("테마_화면_범위_줄은_테마마다_따로_보이고_빼기가_자기_theme_key·theme_screen_을_보내고_전역_보유로_세지_않는다", async () => {
    const list = withGrants(R_OPERATOR, [
      { key: "theme.edit_content", effective: true, board_id: null, board_name: null, theme_key: null, theme_screen: null },
      { key: "theme.edit_content", effective: true, board_id: null, board_name: null, theme_key: "dusk", theme_screen: "hero" },
      { key: "theme.edit_content", effective: true, board_id: null, board_name: null, theme_key: "ocean", theme_screen: "hero" },
      { key: "theme.edit_content", effective: true, board_id: null, board_name: null, theme_key: "ocean", theme_screen: "links" },
    ]).map((r) => (r.id === R_MEMBER ? { ...r, permissions: [...r.permissions, { key: "theme.edit_content", effective: false, board_id: null, board_name: null, theme_key: "ocean", theme_screen: "hero" }] } : r));
    // 줄 key 가 겹치면 React 가 console.error 로만 알린다 — 그걸 잡는다
    const error = vi.spyOn(console, "error").mockImplementation(() => {});
    let state: State;
    try {
      ({ state } = renderRoles({ get: view(THEMED), list }));
      await role("운영자");
      expect(error).not.toHaveBeenCalled();
    } finally {
      error.mockRestore();
    }
    const u = userEvent.setup();
    const rows = () => within(within(screen.getByRole("region", { name: "운영자" })).getByRole("list", { name: "권한" })).getAllByText("theme.edit_content").map((e) => e.closest("li")!);
    expect(rows().map((li) => li.textContent?.replace("빼기", ""))).toEqual([
      "theme.edit_content",
      "theme.edit_content(테마 화면: dusk/hero)켜진 테마가 아니라 효력 없음 — 그 테마를 켜면 돌아옵니다",
      "theme.edit_content(테마 화면: ocean/hero)",
      "theme.edit_content(테마 화면: ocean/links)",
    ]);
    // 화면 범위로만 가진 키는 전역으로 다시 줄 수 있다
    expect(options(within(await role("회원")).getByRole("combobox", { name: "줄 권한" }))).toContain("theme.edit_content");
    for (const i of [2, 1, 0]) {
      await u.click(within(rows()[i]!).getByRole("button", { name: "빼기" }));
      const dialog = screen.getByRole("alertdialog", { name: "권한을 뺄까요?" });
      if (i === 2) expect(dialog).toHaveTextContent("이 역할에서 theme.edit_content(테마 화면: ocean/hero) 권한을 뺍니다");
      await u.click(within(dialog).getByRole("button", { name: "확인" }));
      await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
    }
    await waitFor(() => expect(state.sent).toHaveLength(3));
    expect(bodies(state)).toEqual([
      [`/api/admin/roles/${R_OPERATOR}/permissions/revoke`, { permission: "theme.edit_content", theme_key: "ocean", theme_screen: "hero" }],
      [`/api/admin/roles/${R_OPERATOR}/permissions/revoke`, { permission: "theme.edit_content", theme_key: "dusk", theme_screen: "hero" }],
      [`/api/admin/roles/${R_OPERATOR}/permissions/revoke`, { permission: "theme.edit_content" }],
    ]);
  });

  it("theme_edit_content_를_고르면_켜진_테마의_화면_고르기가_보이고_고른_화면을_테마_키와_함께_보낸다 — 「모든 화면」이면 둘 다 없다", async () => {
    const { state } = renderRoles({
      get: view(THEMED.filter((p) => p.key !== "user.view")),
      post: (_p, s) => {
        const body = JSON.parse(s.sent.at(-1)!.body) as { permission: string; theme_key?: string; theme_screen?: string };
        const row = { key: body.permission, effective: true, board_id: null, board_name: null, theme_key: body.theme_key ?? null, theme_screen: body.theme_screen ?? null };
        s.roles = s.roles.map((r) => (r.id === R_OPERATOR ? { ...r, permissions: [...r.permissions, row] } : r));
        return NO_CONTENT();
      },
    });
    const u = userEvent.setup();
    const op = await role("운영자");
    const key = within(op).getByRole("combobox", { name: "줄 권한" });
    expect(within(op).queryByRole("combobox", { name: "테마 화면" })).toBeNull();
    await u.selectOptions(key, "theme.edit_content");
    const picker = within(op).getByRole("combobox", { name: "테마 화면" });
    expect(options(picker)).toEqual(["모든 화면", "메인 배너 (hero)", "링크 (links)"]);
    expect(picker).toHaveValue("");
    await u.selectOptions(picker, "links");
    const button = within(op).getByRole("button", { name: "부여" });
    await u.click(button);
    await waitFor(() => expect(within(screen.getByRole("region", { name: "운영자" })).getByText("(테마 화면: ocean/links)")).toBeInTheDocument());
    // 범위 부여 뒤에도 단추가 남는다
    await settle();
    expect(button).toHaveFocus();
    // 다른 키로 바꾸면 화면 고르기가 사라지고 고른 화면을 보내지 않는다
    await u.selectOptions(within(op).getByRole("combobox", { name: "테마 화면" }), "hero");
    await u.selectOptions(key, "post.read");
    expect(within(op).queryByRole("combobox", { name: "테마 화면" })).toBeNull();
    await u.click(within(op).getByRole("button", { name: "부여" }));
    await waitFor(() => expect(state.sent).toHaveLength(2));
    await u.selectOptions(within(op).getByRole("combobox", { name: "줄 권한" }), "theme.edit_content");
    await u.selectOptions(within(op).getByRole("combobox", { name: "테마 화면" }), "");
    await u.click(within(op).getByRole("button", { name: "부여" }));
    await waitFor(() => expect(state.sent).toHaveLength(3));
    expect(bodies(state)).toEqual([
      [`/api/admin/roles/${R_OPERATOR}/permissions`, { permission: "theme.edit_content", theme_key: "ocean", theme_screen: "links" }],
      [`/api/admin/roles/${R_OPERATOR}/permissions`, { permission: "post.read" }],
      [`/api/admin/roles/${R_OPERATOR}/permissions`, { permission: "theme.edit_content" }],
    ]);
  });

  it("켜진_테마에_화면이_없으면_화면_고르기가_없다", async () => {
    renderRoles({ get: view(THEMED, { key: "dark", screens: [] }) });
    const u = userEvent.setup();
    const op = await role("운영자");
    await u.selectOptions(within(op).getByRole("combobox", { name: "줄 권한" }), "theme.edit_content");
    expect(within(op).queryByRole("combobox", { name: "테마 화면" })).toBeNull();
  });

  // 6-J3 독립 검토 M-2: 그 사이 다른 관리자가 테마를 바꿨다 — 화면 고르기를 새 테마로 다시 읽고 오류 안내는 남긴다
  it("theme_key_422_면_역할_목록을_다시_읽어_새_테마의_화면을_보이고_오류는_남는다", async () => {
    let theme: unknown = OCEAN;
    const { f } = renderRoles({
      get: (s) => json(200, { roles: s.roles, permissions: THEMED, boards: BOARDS, theme }),
      post: () => {
        theme = { key: "dusk", screens: [{ key: "hero", title: "황혼 배너" }] };
        return problem(422, { status: 422, errors: { theme_key: "지금 켜진 테마의 키여야 합니다" } });
      },
    });
    const u = userEvent.setup();
    const op = await role("운영자");
    await u.selectOptions(within(op).getByRole("combobox", { name: "줄 권한" }), "theme.edit_content");
    await u.selectOptions(within(op).getByRole("combobox", { name: "테마 화면" }), "hero");
    await u.click(within(op).getByRole("button", { name: "부여" }));
    await waitFor(() => expect(options(within(op).getByRole("combobox", { name: "테마 화면" }))).toEqual(["모든 화면", "황혼 배너 (hero)"]));
    expect(f.mock.calls.filter(([req]) => new URL(req.url).pathname === "/api/admin/roles" && req.method === "GET")).toHaveLength(2);
    const picker = within(op).getByRole("combobox", { name: "테마 화면" });
    expect(within(op).getByText("지금 켜진 테마의 키여야 합니다")).toHaveAttribute("id", picker.getAttribute("aria-describedby"));
  });

  it("theme_key·theme_screen_422_는_화면_고르기_옆_칸_오류이고_초점은_화면_고르기 — role=alert 없음", async () => {
    let n = 0;
    renderRoles({
      get: view(THEMED),
      post: () => problem(422, { status: 422, errors: ++n === 1 ? { theme_screen: "활성 테마가 선언한 화면이 아닙니다" } : { theme_key: "지금 켜진 테마의 키여야 합니다" } }),
    });
    const u = userEvent.setup();
    const op = await role("운영자");
    await u.selectOptions(within(op).getByRole("combobox", { name: "줄 권한" }), "theme.edit_content");
    const picker = within(op).getByRole("combobox", { name: "테마 화면" });
    await u.selectOptions(picker, "hero");
    for (const message of ["활성 테마가 선언한 화면이 아닙니다", "지금 켜진 테마의 키여야 합니다"]) {
      await u.click(within(op).getByRole("button", { name: "부여" }));
      await waitFor(() => expect(picker).toHaveFocus());
      expect(within(op).getByText(message)).toHaveAttribute("id", picker.getAttribute("aria-describedby"));
      expect(picker).toHaveAttribute("aria-invalid", "true");
      expect(within(op).getByRole("combobox", { name: "줄 권한" })).not.toHaveAttribute("aria-invalid");
      expect(screen.queryByRole("alert")).toBeNull();
      await u.click(within(op).getByRole("combobox", { name: "줄 권한" }));
    }
  });

  it("board_id_422_는_게시판_고르기_옆_칸_오류이고_초점은_게시판_고르기 — role=alert 없음", async () => {
    renderRoles({ get: view(), post: () => problem(422, { status: 422, errors: { board_id: "없는 게시판입니다" } }) });
    const u = userEvent.setup();
    const op = await role("운영자");
    await u.selectOptions(within(op).getByRole("combobox", { name: "줄 권한" }), "post.read");
    const board = within(op).getByRole("combobox", { name: "게시판" });
    await u.selectOptions(board, B1);
    await u.click(within(op).getByRole("button", { name: "부여" }));
    await waitFor(() => expect(board).toHaveFocus());
    const error = within(op).getByText("없는 게시판입니다");
    expect(error).toHaveAttribute("id", board.getAttribute("aria-describedby"));
    expect(board).toHaveAttribute("aria-invalid", "true");
    expect(within(op).getByRole("combobox", { name: "줄 권한" })).not.toHaveAttribute("aria-invalid");
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("재인증_뒤_다시_보내는_범위_부여도_고른_board_id_를_싣고_board_id_422_면_부여_단추가_그_오류를_읽는다", async () => {
    let calls = 0;
    const { state } = renderRoles({
      get: view(),
      post: (path) => {
        if (path === "/api/admin/reauth") return NO_CONTENT();
        if (calls++ === 0) return problem(403, { type: REAUTH_TYPE, status: 403, detail: "비밀번호를 다시 입력하세요" });
        return problem(422, { status: 422, errors: { board_id: "없는 게시판입니다" } });
      },
    });
    const u = userEvent.setup();
    const op = await role("운영자");
    await u.selectOptions(within(op).getByRole("combobox", { name: "줄 권한" }), "post.read");
    await u.selectOptions(within(op).getByRole("combobox", { name: "게시판" }), B1);
    await u.click(within(op).getByRole("button", { name: "부여" }));
    await u.type(await screen.findByLabelText("관리자 비밀번호 재확인"), `${PASSWORD}{Enter}`);
    await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
    const grants = state.sent.filter((s) => s.path !== "/api/admin/reauth").map((s) => JSON.parse(s.body));
    expect(state.sent.map((s) => s.path)).toEqual([`/api/admin/roles/${R_OPERATOR}/permissions`, "/api/admin/reauth", `/api/admin/roles/${R_OPERATOR}/permissions`]);
    expect(grants).toEqual([{ permission: "post.read", board_id: B1 }, { permission: "post.read", board_id: B1 }]);
    const button = within(op).getByRole("button", { name: "부여" });
    await waitFor(() => expect(button).toHaveFocus());
    expect(button.getAttribute("aria-describedby")).toBe(within(op).getByText("없는 게시판입니다").id);
  });

  it("같은_이름의_게시판_둘은_고르기와_부여_줄에서_주소로_갈린다", async () => {
    const NA = "00000000-0000-0000-0000-0000000000c1";
    const NB = "00000000-0000-0000-0000-0000000000c2";
    const boards = [{ id: NA, name: "공지", slug: "notice-a" }, { id: NB, name: "공지", slug: "notice-b" }];
    renderRoles({
      get: (s) => json(200, { roles: s.roles, permissions: SCOPED, boards }),
      list: withGrants(R_OPERATOR, [{ key: "post.read", effective: true, board_id: NB, board_name: "공지" }]),
    });
    const u = userEvent.setup();
    const op = await role("운영자");
    await u.selectOptions(within(op).getByRole("combobox", { name: "줄 권한" }), "post.read");
    const picks = options(within(op).getByRole("combobox", { name: "게시판" })).slice(1);
    expect(picks).toEqual(["공지 (/board/notice-a)", "공지 (/board/notice-b)"]);
    expect(grant(op, "post.read")).toHaveTextContent("/board/notice-b");
    expect(grant(op, "post.read")).not.toHaveTextContent("/board/notice-a");
  });

  it("낡은_범위_줄을_빼서_404_면_알림이_뜨고_대화상자가_닫힌다", async () => {
    renderRoles({
      get: view(),
      list: withGrants(R_OPERATOR, [{ key: "post.read", effective: true, board_id: B1, board_name: "시험 공개" }]),
      post: () => problem(404, { status: 404, detail: "그런 부여가 없습니다" }),
    });
    const u = userEvent.setup();
    const op = await role("운영자");
    await u.click(within(grant(op, "post.read")).getByRole("button", { name: "빼기" }));
    await u.click(within(screen.getByRole("alertdialog", { name: "권한을 뺄까요?" })).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
    expect(await screen.findByRole("alert")).toHaveTextContent("그런 부여가 없습니다");
  });

  it("그 밖의 실패 → 「역할을 불러오지 못했습니다」", async () => {
    renderRoles({ get: () => json(500, {}) });
    expect(await screen.findByRole("alert")).toHaveTextContent("역할을 불러오지 못했습니다");
  });

  it("화면을 떠나면 캐시를 남기지 않는다 — 다시 들어오면 앞 사람의 역할이 응답 전에 보이지 않는다", async () => {
    let hang = false;
    const f = mockApi((req) => {
      if (new URL(req.url).pathname === "/api/me") return json(200, { can: { "role.manage": true } });
      return hang ? new Promise<Response>(() => {}) : json(200, { roles: roles(), permissions: PERMISSIONS });
    });
    renderWithQuery(
      <Routes>
        <Route path="/admin/roles" element={<><RolesPage /><Link to="/away">나가기</Link></>} />
        <Route path="/away" element={<Link to="/admin/roles">돌아가기</Link>} />
      </Routes>,
      "/admin/roles",
      { notice: true },
    );
    const u = userEvent.setup();
    await role("운영자");
    hang = true;
    await u.click(screen.getByRole("link", { name: "나가기" }));
    await new Promise((r) => setTimeout(r, 10));
    await u.click(await screen.findByRole("link", { name: "돌아가기" }));
    await screen.findByRole("heading", { level: 2, name: "역할" });
    await vi.waitFor(() => expect(f.mock.calls.filter(([req]) => new URL(req.url).pathname === "/api/admin/roles")).toHaveLength(2));
    expect(screen.queryByRole("region")).toBeNull();
  });
});

describe("사이트 권한(사이트 확장 스펙 PR2)", () => {
  it("사이트 키는 키 옆에 이름이 보인다 — 부여 줄과 고르기 둘 다, 코어 키는 그대로", async () => {
    const SITE_PERMS = [...PERMISSIONS, { key: "site.notes_view", description: "메모 보기" }, { key: "site.notes_edit", description: "메모 쓰기" }];
    renderRoles({ get: (s) => json(200, { roles: s.roles, permissions: SITE_PERMS }), list: withGrants(R_OPERATOR, [{ key: "site.notes_view", effective: true }]) });
    const op = await role("운영자");
    expect(within(within(op).getByRole("list", { name: "권한" })).getAllByRole("listitem").map((li) => li.firstChild?.textContent)).toEqual([
      "admin.access",
      "log.view",
      "site.notes_view (메모 보기)",
    ]);
    expect(options(within(op).getByLabelText("줄 권한"))).toEqual(["user.view", "site.notes_edit (메모 쓰기)"]);
    // 보내는 값은 키다
    expect(within(within(op).getByLabelText("줄 권한")).getByRole("option", { name: "site.notes_edit (메모 쓰기)" })).toHaveValue("site.notes_edit");
  });
});
