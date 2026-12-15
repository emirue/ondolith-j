import { useQueryClient, type QueryClient } from "@tanstack/react-query";
import { act, cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Link, Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { REAUTH_TYPE } from "@/shared/api/useSave";
import { json, LocationProbe, mockApi, renderWithQuery } from "@/test-api";
import { UserDetailPage } from "./UserDetailPage";

afterEach(() => vi.unstubAllGlobals());

const ID = "00000000-0000-0000-0000-0000000000d1";
const AT = "2026-11-21T03:04:05Z";
const PASSWORD = "reauth-pass-fake-3";
const ADMIN = { id: "00000000-0000-0000-0000-0000000000a1", key: "admin", name: "관리자", is_superuser: true };
const EDITOR = { id: "00000000-0000-0000-0000-0000000000a2", key: "editor", name: "편집자", is_superuser: false };
const OPERATOR = { id: "00000000-0000-0000-0000-0000000000a3", key: "operator", name: "운영자", is_superuser: false };
const ALL = { "user.update": true, "role.assign": true };

type User = { is_active: boolean; roles: (typeof ADMIN)[] } & Record<string, unknown>;
const user = (over: Partial<User> = {}): User => ({
  id: ID,
  email: "target@ondolith.test",
  display_name: "대상",
  is_active: true,
  created_at: AT,
  roles: [EDITOR],
  assignable_roles: [ADMIN, EDITOR, OPERATOR],
  password_set: true,
  can_reset_password: true,
  ...over,
});

const problem = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });
const NO_CONTENT = () => new Response(null, { status: 204 });

let client: QueryClient;
function Grab() {
  client = useQueryClient();
  return null;
}

type State = { user: User; gate?: Promise<void>; sent: { path: string; body: string }[] };

/** GET 은 state.user 를 낸다(state.gate 가 있으면 풀릴 때까지 기다린다). POST 는 post 가 답하고 state 를 바꿀 수 있다. */
function renderDetail({ can = ALL as Record<string, boolean>, post = (_p: string, _s: State): Response | Promise<Response> => NO_CONTENT(), initial = user(), site = { mail_available: true } as Record<string, unknown>, me = undefined as { email: string } | undefined } = {}) {
  const state: State = { user: initial, sent: [] };
  const f = mockApi(async (req) => {
    const path = new URL(req.url).pathname;
    if (path === "/api/me") return json(200, { can, user: me });
    if (path === "/api/site") return json(200, site);
    if (req.method === "GET") {
      await state.gate;
      return json(200, state.user);
    }
    state.sent.push({ path, body: await req.text() });
    return post(path, state);
  });
  renderWithQuery(
    <>
      <Grab />
      <Routes>
        <Route path="/admin/users/:id" element={<UserDetailPage />} />
        <Route path="/admin/users" element={<LocationProbe />} />
      </Routes>
    </>,
    `/admin/users/${ID}`,
    { notice: true },
  );
  return { f, state };
}

const gets = (f: ReturnType<typeof mockApi>) => f.mock.calls.filter(([req]) => req.method === "GET" && new URL(req.url).pathname === `/api/admin/users/${ID}`);
const settle = () => act(() => new Promise((r) => setTimeout(r, 50)));
const heading = () => screen.getByRole("heading", { name: "사용자 상세" });
const rolesList = () => screen.getByRole("list", { name: "가진 역할" });

describe("사용자 상세", () => {
  it("칸: 이메일·표시 이름·상태·만든 날, 가진 역할", async () => {
    renderDetail();
    expect(await screen.findByText("target@ondolith.test")).toBeInTheDocument();
    expect(screen.getByText("대상")).toBeInTheDocument();
    expect(screen.getByText("활성")).toBeInTheDocument();
    expect(screen.getByText(new Date(AT).toLocaleDateString())).toBeInTheDocument();
    expect(within(rolesList()).getByText("편집자")).toBeInTheDocument();
  });

  it("표시_이름_폼은_현재_값_autocomplete_off_저장하면_POST_하나_알림과_다시_읽기", async () => {
    let release!: () => void;
    const gate = new Promise<void>((r) => (release = r));
    const { f, state } = renderDetail({
      post: async (_p, s) => {
        await gate;
        s.user = { ...s.user, display_name: "새 이름" };
        return NO_CONTENT();
      },
    });
    const input = await screen.findByRole("textbox", { name: "표시 이름" });
    expect(input).toHaveValue("대상");
    expect(input).toHaveAttribute("autocomplete", "off");
    await userEvent.setup().clear(input);
    await userEvent.setup().type(input, "  새 이름  ");
    const button = screen.getByRole("button", { name: "표시 이름 저장" });
    fireEvent.click(button);
    fireEvent.click(button);
    expect(await screen.findByRole("button", { name: "처리 중…" })).toHaveAttribute("aria-disabled", "true");
    release();
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("표시 이름을 저장했습니다"));
    expect(state.sent).toEqual([{ path: `/api/admin/users/${ID}/display-name`, body: JSON.stringify({ display_name: "새 이름" }) }]);
    await waitFor(() => expect(gets(f)).toHaveLength(2));
    expect(screen.queryByRole("alertdialog")).toBeNull();
  });

  it("표시_이름을_저장하면_me_도_다시_읽는다", async () => {
    const { f } = renderDetail();
    const meReads = () => f.mock.calls.filter(([r]) => new URL(r.url).pathname === "/api/me").length;
    const input = await screen.findByRole("textbox", { name: "표시 이름" });
    await waitFor(() => expect(meReads()).toBe(1));
    await userEvent.setup().clear(input);
    await userEvent.setup().type(input, "새 이름");
    fireEvent.click(screen.getByRole("button", { name: "표시 이름 저장" }));
    await waitFor(() => expect(meReads()).toBe(2));
  });

  it("can_user_update_가_false_면_표시_이름_폼이_없다", async () => {
    renderDetail({ can: { "role.assign": true } });
    await screen.findByText("target@ondolith.test");
    expect(screen.queryByRole("textbox", { name: "표시 이름" })).toBeNull();
    expect(screen.queryByRole("button", { name: "표시 이름 저장" })).toBeNull();
  });

  it("422_errors_display_name_은_칸_오류와_초점", async () => {
    renderDetail({ post: () => problem(422, { status: 422, errors: { display_name: "쓸 수 없는 문자가 있습니다" } }) });
    await userEvent.setup().click(await screen.findByRole("button", { name: "표시 이름 저장" }));
    const input = screen.getByRole("textbox", { name: "표시 이름" });
    await waitFor(() => expect(input).toHaveFocus());
    expect(screen.getByText("쓸 수 없는 문자가 있습니다")).toHaveAttribute("id", input.getAttribute("aria-describedby"));
    expect(input).toHaveAttribute("aria-invalid", "true");
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("101자면_요청_0", async () => {
    const { state } = renderDetail();
    const input = await screen.findByRole("textbox", { name: "표시 이름" });
    fireEvent.change(input, { target: { value: "가".repeat(101) } });
    fireEvent.click(screen.getByRole("button", { name: "표시 이름 저장" }));
    expect(await screen.findByText("100자 이하")).toBeInTheDocument();
    expect(state.sent).toHaveLength(0);
  });

  it("비활성화는_확인_뒤_POST_하나_알림과_다시_읽기", async () => {
    const { f, state } = renderDetail({
      post: (_p, s) => {
        s.user = { ...s.user, is_active: false };
        return NO_CONTENT();
      },
    });
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "비활성화" }));
    const dialog = screen.getByRole("alertdialog", { name: "사용자를 비활성화할까요?" });
    expect(dialog).toHaveTextContent("이 계정의 모든 세션이 끝납니다");
    act(() => client.setQueryData(["admin", "users", 1, ""], { items: [] }));
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    expect(await screen.findByRole("button", { name: "활성화" })).toBeInTheDocument();
    expect(state.sent.map((s) => s.path)).toEqual([`/api/admin/users/${ID}/deactivate`]);
    expect(screen.getByTestId("notice")).toHaveTextContent("사용자를 비활성화했습니다");
    expect(screen.getByText("비활성")).toBeInTheDocument();
    expect(gets(f)).toHaveLength(2);
    expect(client.getQueryState(["admin", "users", 1, ""])?.isInvalidated).toBe(true);
  });

  it("비활성화_성공_뒤_연_단추가_사라지면_초점은_h2 — 다시 읽기가 Radix 의 초점 복귀보다 늦어도", async () => {
    const { state } = renderDetail({
      post: (_p, s) => {
        s.user = { ...s.user, is_active: false };
        return NO_CONTENT();
      },
    });
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "비활성화" }));
    let release!: () => void;
    state.gate = new Promise((r) => (release = r));
    await u.click(screen.getByRole("button", { name: "확인" }));
    // 대화상자가 닫히고 Radix 가 연 단추로 초점을 돌린 뒤에 다시 읽기가 온다
    await settle();
    expect(screen.getByRole("button", { name: "비활성화" })).toHaveFocus();
    await act(async () => release());
    await screen.findByRole("button", { name: "활성화" });
    await waitFor(() => expect(heading()).toHaveFocus());
    await settle();
    expect(heading()).toHaveFocus();
  });

  it("취소하면_POST_0", async () => {
    const { state } = renderDetail();
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "비활성화" }));
    await u.click(screen.getByRole("button", { name: "취소" }));
    await settle();
    expect(state.sent).toEqual([]);
  });

  it("활성_계정에는_비활성화만_비활성에는_활성화만 — 활성화는 묻지 않고 바로 보낸다", async () => {
    const { state } = renderDetail({
      initial: user({ is_active: false }),
      post: (_p, s) => {
        s.user = { ...s.user, is_active: true };
        return NO_CONTENT();
      },
    });
    const u = userEvent.setup();
    const activate = await screen.findByRole("button", { name: "활성화" });
    expect(screen.queryByRole("button", { name: "비활성화" })).toBeNull();
    await u.click(activate);
    expect(screen.queryByRole("alertdialog")).toBeNull();
    expect(await screen.findByRole("button", { name: "비활성화" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "활성화" })).toBeNull();
    expect(state.sent.map((s) => s.path)).toEqual([`/api/admin/users/${ID}/activate`]);
    expect(screen.getByTestId("notice")).toHaveTextContent("사용자를 활성화했습니다");
    await waitFor(() => expect(heading()).toHaveFocus());
  });

  it("부여는_바로_보내고_가진_역할은_고르기에_없다 — 부여한 역할이 빠진 뒤 다음 부여는 남은 역할", async () => {
    const { state } = renderDetail({
      post: (_p, s) => {
        const id = JSON.parse(s.sent.at(-1)!.body).role_id;
        s.user = { ...s.user, roles: [...s.user.roles, [ADMIN, OPERATOR].find((r) => r.id === id)!] };
        return NO_CONTENT();
      },
    });
    const u = userEvent.setup();
    const select = await screen.findByRole("combobox", { name: "줄 역할" });
    expect(within(select).getAllByRole("option").map((o) => o.textContent)).toEqual(["관리자", "운영자"]);
    await u.selectOptions(select, "운영자");
    await u.click(screen.getByRole("button", { name: "부여" }));
    expect(screen.queryByRole("alertdialog")).toBeNull();
    await waitFor(() => expect(within(rolesList()).getByText("운영자")).toBeInTheDocument());
    expect(screen.getByTestId("notice")).toHaveTextContent("역할을 부여했습니다");
    expect(within(screen.getByRole("combobox", { name: "줄 역할" })).getAllByRole("option").map((o) => o.textContent)).toEqual(["관리자"]);
    // 고른 값(운영자)이 목록에서 빠졌다 — 남은 값을 보내야 한다
    await u.click(screen.getByRole("button", { name: "부여" }));
    await waitFor(() => expect(state.sent).toHaveLength(2));
    expect(state.sent.map((s) => [s.path, JSON.parse(s.body)])).toEqual([
      [`/api/admin/users/${ID}/roles`, { role_id: OPERATOR.id }],
      [`/api/admin/users/${ID}/roles`, { role_id: ADMIN.id }],
    ]);
    // 줄 역할이 남지 않으면 고르기와 부여가 없다. 연 단추가 사라졌으니 초점은 h2
    await waitFor(() => expect(screen.queryByRole("combobox", { name: "줄 역할" })).toBeNull());
    expect(screen.queryByRole("button", { name: "부여" })).toBeNull();
    await waitFor(() => expect(heading()).toHaveFocus());
  });

  it("상세_응답에_superuser_역할이_없으면_고르기에도_없다", async () => {
    renderDetail({ initial: user({ assignable_roles: [EDITOR, OPERATOR] }) });
    const select = await screen.findByRole("combobox", { name: "줄 역할" });
    expect(within(select).getAllByRole("option").map((o) => o.textContent)).toEqual(["운영자"]);
  });

  it("superuser_역할은_assignable_roles_에_없으면_빼기가_없다", async () => {
    renderDetail({ initial: user({ roles: [ADMIN, EDITOR], assignable_roles: [EDITOR] }) });
    const list = await screen.findByRole("list", { name: "가진 역할" });
    const row = (name: string) => within(list).getByText(name).closest("li")!;
    await settle();
    expect(within(row("관리자")).queryByRole("button", { name: "빼기" })).toBeNull();
    expect(within(row("편집자")).getByRole("button", { name: "빼기" })).toBeInTheDocument();
  });

  it("superuser_역할도_assignable_roles_에_있으면_빼기가_있다", async () => {
    renderDetail({ initial: user({ roles: [ADMIN, EDITOR] }) });
    const list = await screen.findByRole("list", { name: "가진 역할" });
    expect(within(within(list).getByText("관리자").closest("li")!).getByRole("button", { name: "빼기" })).toBeInTheDocument();
  });

  it("역할_빼기는_확인_뒤_POST_하나_줄이_사라지면_초점은_h2", async () => {
    const { state } = renderDetail({
      initial: user({ roles: [EDITOR, OPERATOR] }),
      post: (_p, s) => {
        s.user = { ...s.user, roles: [OPERATOR] };
        return NO_CONTENT();
      },
    });
    const u = userEvent.setup();
    const row = within(await screen.findByRole("list", { name: "가진 역할" })).getByText("편집자").closest("li")!;
    await u.click(within(row).getByRole("button", { name: "빼기" }));
    const dialog = screen.getByRole("alertdialog", { name: "역할을 뺄까요?" });
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(within(rolesList()).queryByText("편집자")).toBeNull());
    expect(state.sent.map((s) => [s.path, JSON.parse(s.body)])).toEqual([[`/api/admin/users/${ID}/roles/revoke`, { role_id: EDITOR.id }]]);
    expect(screen.getByTestId("notice")).toHaveTextContent("역할을 뺐습니다");
    await waitFor(() => expect(heading()).toHaveFocus());
    await settle();
    expect(heading()).toHaveFocus();
  });

  it("R1_403_이면_서버_문구", async () => {
    renderDetail({ post: () => problem(403, { status: 403, detail: "자기 계정의 역할은 변경할 수 없습니다" }) });
    await userEvent.setup().click(await screen.findByRole("button", { name: "부여" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("자기 계정의 역할은 변경할 수 없습니다");
  });

  it("422_errors_role_id_는_고르기_옆에_보이고_초점은_고르기 — role=alert 없음(M-2)", async () => {
    renderDetail({ post: () => problem(422, { status: 422, errors: { role_id: "줄 수 없는 역할입니다" } }) });
    await userEvent.setup().click(await screen.findByRole("button", { name: "부여" }));
    const select = screen.getByRole("combobox", { name: "줄 역할" });
    await waitFor(() => expect(select).toHaveFocus());
    expect(screen.getByText("줄 수 없는 역할입니다")).toHaveAttribute("id", select.getAttribute("aria-describedby"));
    expect(select).toHaveAttribute("aria-invalid", "true");
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("재인증_403_이면_비밀번호_칸_입력_뒤_원_요청_한_번", async () => {
    let calls = 0;
    const { state } = renderDetail({
      post: (path, s) => {
        if (path === "/api/admin/reauth") return NO_CONTENT();
        if (calls++ === 0) return problem(403, { type: REAUTH_TYPE, status: 403, detail: "비밀번호를 다시 입력하세요" });
        s.user = { ...s.user, is_active: false };
        return NO_CONTENT();
      },
    });
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "비활성화" }));
    await u.click(screen.getByRole("button", { name: "확인" }));
    await u.type(await screen.findByLabelText("관리자 비밀번호 재확인"), `${PASSWORD}{Enter}`);
    expect(await screen.findByRole("button", { name: "활성화" })).toBeInTheDocument();
    expect(state.sent.map((s) => s.path)).toEqual([`/api/admin/users/${ID}/deactivate`, "/api/admin/reauth", `/api/admin/users/${ID}/deactivate`]);
    expect(screen.getByTestId("notice")).toHaveTextContent("사용자를 비활성화했습니다");
  });

  describe("비밀번호 줄과 재설정 단추(스펙 6.13.6)", () => {
    const RESET = `/api/admin/users/${ID}/reset-password`;
    const row = () => screen.getByText("비밀번호", { selector: "dt" }).nextElementSibling!;
    const resetButton = () => screen.queryByRole("button", { name: "비밀번호 재설정" });
    const NO_MAIL = "메일 설정이 없어 비밀번호 재설정을 쓸 수 없습니다(관리자 메뉴 「메일 설정」).";

    it("비밀번호_줄은_password_set_참이면_정함_거짓이면_아직_정하지_않음과_단추_유무에_맞는_둘째_문장", async () => {
      renderDetail();
      await screen.findByText("target@ondolith.test");
      expect(row()).toHaveTextContent(/^정함$/);
      cleanup();
      renderDetail({ initial: user({ password_set: false }) });
      await screen.findByText("target@ondolith.test");
      expect(row()).toHaveTextContent("아직 정하지 않음 — 메일의 링크를 기다립니다. 메일이 닿지 않았으면 「비밀번호 재설정」으로 다시 보내세요.");
      cleanup();
      renderDetail({ initial: user({ password_set: false, can_reset_password: false }) });
      await screen.findByText("target@ondolith.test");
      expect(row()).toHaveTextContent("아직 정하지 않음 — 메일의 링크를 기다립니다. 주인에게 「비밀번호 찾기」를 안내하세요.");
      expect(row()).not.toHaveTextContent("「비밀번호 재설정」으로");
    });

    it("can_reset_password_가_거짓이면_단추가_없다", async () => {
      renderDetail({ initial: user({ can_reset_password: false }), can: { ...ALL, "user.reset_password": true } });
      await screen.findByText("target@ondolith.test");
      await screen.findByRole("button", { name: "비활성화" });
      await settle();
      expect(resetButton()).toBeNull();
      expect(screen.queryByText(NO_MAIL)).toBeNull();
    });

    it("can_reset_password_가_없으면_단추가_없다", async () => {
      renderDetail({ initial: { ...user(), can_reset_password: undefined } });
      await screen.findByRole("button", { name: "비활성화" });
      await settle();
      expect(resetButton()).toBeNull();
    });

    it("메일이_없으면_단추_대신_안내", async () => {
      renderDetail({ site: { mail_available: false } });
      expect(await screen.findByText(NO_MAIL)).toBeInTheDocument();
      expect(resetButton()).toBeNull();
    });

    it("대화상자_설명은_활성_비활성_두_문장", async () => {
      const u = userEvent.setup();
      renderDetail();
      await u.click(await screen.findByRole("button", { name: "비밀번호 재설정" }));
      const dialog = screen.getByRole("alertdialog", { name: "비밀번호를 재설정할까요?" });
      expect(dialog).toHaveTextContent("이 사용자의 로그인이 모두 끊기고 비밀번호가 비워집니다. 계정 주인에게 새 비밀번호를 정하는 메일을 보냅니다(링크 30분).");
      cleanup();
      renderDetail({ initial: user({ is_active: false }) });
      await u.click(await screen.findByRole("button", { name: "비밀번호 재설정" }));
      expect(screen.getByRole("alertdialog", { name: "비밀번호를 재설정할까요?" })).toHaveTextContent(
        "이 사용자의 로그인이 모두 끊기고 비밀번호가 비워집니다. 비활성 계정이라 메일은 보내지 않습니다. 활성화한 뒤 주인이 비밀번호 찾기로 정합니다.",
      );
    });

    it("성공_알림은_활성_비활성에_맞고_상세를_다시_읽는다", async () => {
      const u = userEvent.setup();
      const { f, state } = renderDetail({
        initial: user(),
        post: (_p, s) => {
          s.user = { ...s.user, password_set: false };
          return NO_CONTENT();
        },
      });
      await u.click(await screen.findByRole("button", { name: "비밀번호 재설정" }));
      await u.click(within(screen.getByRole("alertdialog")).getByRole("button", { name: "확인" }));
      await waitFor(() => expect(row()).toHaveTextContent("아직 정하지 않음"));
      expect(state.sent).toEqual([{ path: RESET, body: "" }]);
      expect(screen.getByTestId("notice")).toHaveTextContent("비밀번호를 재설정했습니다. 계정 주인에게 메일을 보냅니다.");
      expect(gets(f)).toHaveLength(2);
      cleanup();
      renderDetail({ initial: user({ is_active: false }) });
      await u.click(await screen.findByRole("button", { name: "비밀번호 재설정" }));
      await u.click(within(screen.getByRole("alertdialog")).getByRole("button", { name: "확인" }));
      await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("비밀번호를 비웠습니다. 비활성 계정이라 메일은 보내지 않았습니다."));
    });

    it("409_는_서버_detail_을_보인다", async () => {
      const u = userEvent.setup();
      renderDetail({ post: () => problem(409, { status: 409, detail: "이 계정의 이메일 주소로는 메일을 보낼 수 없어 재설정할 수 없습니다" }) });
      await u.click(await screen.findByRole("button", { name: "비밀번호 재설정" }));
      await u.click(within(screen.getByRole("alertdialog")).getByRole("button", { name: "확인" }));
      expect(await screen.findByRole("alert")).toHaveTextContent("이 계정의 이메일 주소로는 메일을 보낼 수 없어 재설정할 수 없습니다");
    });

    it("재인증_403_이면_같은_대화상자가_비밀번호를_묻고_재인증_뒤에야_원_요청이_성공한다", async () => {
      let calls = 0;
      const { state } = renderDetail({
        post: (path) => {
          if (path === "/api/admin/reauth") return NO_CONTENT();
          if (calls++ === 0) return problem(403, { type: REAUTH_TYPE, status: 403, detail: "비밀번호를 다시 입력하세요" });
          return NO_CONTENT();
        },
      });
      const u = userEvent.setup();
      await u.click(await screen.findByRole("button", { name: "비밀번호 재설정" }));
      await u.click(within(screen.getByRole("alertdialog")).getByRole("button", { name: "확인" }));
      expect(screen.getByTestId("notice")).toBeEmptyDOMElement();
      await u.type(await screen.findByLabelText("관리자 비밀번호 재확인"), `${PASSWORD}{Enter}`);
      await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("비밀번호를 재설정했습니다"));
      expect(state.sent.map((s) => s.path)).toEqual([RESET, "/api/admin/reauth", RESET]);
    });
  });

  describe("이메일 미확인 경고(스펙 7.6)", () => {
    const WARNING = "이메일 주소를 확인하지 않은 계정입니다. 역할을 주기 전에 본인인지 따로 확인하세요.";
    const SECOND = "이메일 인증이 켜져 있는 동안에는 확인을 마치기 전까지 로그인할 수 없습니다.";
    const unverified = user({ email_verified_at: null, password_set: true });

    it("경고_줄은_email_verified_at_null_이고_password_set_참일_때만", async () => {
      renderDetail({ initial: unverified });
      expect(await screen.findByText(WARNING)).toBeInTheDocument();
      cleanup();
      renderDetail({ initial: user({ email_verified_at: null, password_set: false }) });
      await screen.findByText("target@ondolith.test");
      expect(screen.queryByText(WARNING)).toBeNull();
      cleanup();
      renderDetail({ initial: user({ email_verified_at: AT, password_set: true }) });
      await screen.findByText("target@ondolith.test");
      expect(screen.queryByText(WARNING)).toBeNull();
      cleanup();
      renderDetail({ initial: user() }); // 칸이 없으면(모름) 그리지 않는다
      await screen.findByText("target@ondolith.test");
      expect(screen.queryByText(WARNING)).toBeNull();
    });

    it("경고_문장이_줄_역할_칸의_접근_가능한_설명에_든다", async () => {
      renderDetail({ initial: unverified });
      await screen.findByText(WARNING);
      expect(screen.getByLabelText("줄 역할")).toHaveAccessibleDescription(WARNING);
      expect(screen.getByRole("button", { name: "부여" })).toHaveAccessibleDescription(WARNING);
    });

    it("인증이_켜져_있으면_둘째_문장을_잇는다", async () => {
      renderDetail({ initial: unverified, site: { mail_available: true, email_verification_required: true } });
      expect(await screen.findByText(`${WARNING} ${SECOND}`)).toBeInTheDocument();
      expect(screen.getByLabelText("줄 역할")).toHaveAccessibleDescription(`${WARNING} ${SECOND}`);
    });

    it("인증_켬이_정확히_true_가_아니면_둘째_문장은_없다", async () => {
      renderDetail({ initial: unverified, site: { mail_available: true, email_verification_required: false } });
      await screen.findByText(WARNING);
      expect(screen.queryByText(SECOND, { exact: false })).toBeNull();
    });

    it("값이_있으면_확인됨_글자가_없다", async () => {
      renderDetail({ initial: user({ email_verified_at: AT }) });
      await screen.findByText("target@ondolith.test");
      expect(document.body.textContent).not.toContain("확인됨");
    });

    it("password_set_거짓이면_경고_없이_아직_정하지_않음만", async () => {
      renderDetail({ initial: user({ email_verified_at: null, password_set: false }) });
      expect(await screen.findByText(/아직 정하지 않음/)).toBeInTheDocument();
      expect(screen.queryByText(WARNING, { exact: false })).toBeNull();
    });
  });

  it("can_role_assign_이_false_면_부여와_빼기가_없다", async () => {
    renderDetail({ can: { "user.update": true, "role.assign": false } });
    await screen.findByRole("button", { name: "비활성화" });
    expect(within(rolesList()).getByText("편집자")).toBeInTheDocument();
    expect(screen.queryByRole("combobox", { name: "줄 역할" })).toBeNull();
    expect(screen.queryByRole("button", { name: "부여" })).toBeNull();
    expect(screen.queryByRole("button", { name: "빼기" })).toBeNull();
  });

  it("P3J_10_삭제_단추는_user_delete_이고_자기_계정이_아닐_때만_409_문구_성공하면_목록에서_알림", async () => {
    const DELETE = `/api/admin/users/${ID}/delete`;
    const ORDERED = "주문 기록이 있어 삭제할 수 없습니다. 결제 실패·취소된 주문도 주문 기록입니다. 비활성화하세요";
    // 권한이 없거나 자기 계정이면 없다 — /api/me 가 온 뒤(비활성화 단추가 보인 뒤)에 본다
    for (const [can, email] of [[ALL, "op@ondolith.test"], [{ ...ALL, "user.delete": true }, "target@ondolith.test"]] as const) {
      renderDetail({ can, me: { email } });
      await screen.findByRole("button", { name: "비활성화" });
      expect(screen.queryByRole("button", { name: "삭제" }), email).toBeNull();
      cleanup();
      vi.unstubAllGlobals();
    }
    let status = 409;
    const { state } = renderDetail({
      can: { ...ALL, "user.delete": true },
      me: { email: "op@ondolith.test" },
      post: () => (status === 409 ? problem(409, { status: 409, detail: ORDERED }) : NO_CONTENT()),
    });
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "삭제" }));
    const dialog = screen.getByRole("alertdialog", { name: "사용자를 삭제할까요?" });
    expect(dialog).toHaveTextContent(
      "되돌릴 수 없습니다. 쓴 글·댓글은 남고 작성자는 「이름 없음」이 됩니다. 결제 실패·취소된 주문을 포함해 주문 기록이 있으면 지울 수 없습니다 — 비활성화하세요.",
    );
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(ORDERED);
    status = 204;
    act(() => client.setQueryData(["admin", "users", 1, ""], { items: [] }));
    await u.click(screen.getByRole("button", { name: "삭제" }));
    await u.click(within(screen.getByRole("alertdialog")).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(screen.getByTestId("location")).toHaveTextContent(/^\/admin\/users$/));
    expect(screen.getByTestId("notice")).toHaveTextContent("사용자를 삭제했습니다");
    expect(state.sent.map((s) => s.path)).toEqual([DELETE, DELETE]);
    expect(client.getQueryState(["admin", "users", 1, ""])?.isInvalidated).toBe(true);
  });

  it("can_user_update_가_false_면_비활성화·활성화가_없다", async () => {
    renderDetail({ can: { "user.update": false, "role.assign": true } });
    await screen.findByRole("button", { name: "부여" });
    expect(screen.queryByRole("button", { name: "비활성화" })).toBeNull();
    expect(screen.queryByRole("button", { name: "활성화" })).toBeNull();
  });

  it("없는 사용자(404)면 「사용자를 불러오지 못했습니다」", async () => {
    mockApi((req) => (new URL(req.url).pathname === "/api/me" ? json(200, { can: ALL }) : problem(404, { status: 404, detail: "찾을 수 없습니다" })));
    renderWithQuery(
      <Routes>
        <Route path="/admin/users/:id" element={<UserDetailPage />} />
      </Routes>,
      `/admin/users/${ID}`,
      { notice: true },
    );
    expect(await screen.findByRole("alert")).toHaveTextContent("사용자를 불러오지 못했습니다");
  });

  it("화면을 떠나면 캐시를 남기지 않는다 — 다시 들어오면 앞 사람의 행이 응답 전에 보이지 않는다", async () => {
    let hang = false;
    const f = mockApi((req) => {
      if (new URL(req.url).pathname === "/api/me") return json(200, { can: ALL });
      return hang ? new Promise<Response>(() => {}) : json(200, user());
    });
    renderWithQuery(
      <Routes>
        <Route path="/admin/users/:id" element={<><UserDetailPage /><Link to="/away">나가기</Link></>} />
        <Route path="/away" element={<Link to={`/admin/users/${ID}`}>돌아가기</Link>} />
      </Routes>,
      `/admin/users/${ID}`,
      { notice: true },
    );
    const u = userEvent.setup();
    await screen.findByText("target@ondolith.test");
    hang = true;
    await u.click(screen.getByRole("link", { name: "나가기" }));
    await new Promise((r) => setTimeout(r, 10));
    await u.click(await screen.findByRole("link", { name: "돌아가기" }));
    await screen.findByRole("heading", { name: "사용자 상세" });
    await vi.waitFor(() => expect(gets(f)).toHaveLength(2));
    expect(screen.queryByText("target@ondolith.test")).toBeNull();
  });
});

describe("사용자 상세 회원 항목(2-G)", () => {
  const section = () => screen.getByRole("heading", { level: 3, name: "회원 항목" }).nextElementSibling as HTMLElement;

  it("P2G_9_회원_항목_값은_글자로만_그리고_url_은_linkHref_를_지난_것만_링크", async () => {
    renderDetail({ initial: user({ custom_fields: [
      { key: "bio", label: "소개", type: "text", value: "<img src=x onerror=alert(1)>" },
      { key: "home", label: "누리집", type: "url", value: "javascript:x" },
      { key: "site", label: "사이트", type: "url", value: "https://example.test/" },
    ] }) });
    await screen.findByText("target@ondolith.test");
    const dl = section();
    expect(dl.tagName).toBe("DL");
    expect([...dl.querySelectorAll("dt")].map((d) => d.textContent)).toEqual(["소개", "누리집", "사이트"]);
    expect([...dl.querySelectorAll("dd")].map((d) => d.textContent)).toEqual(["<img src=x onerror=alert(1)>", "javascript:x", "https://example.test/"]);
    expect(document.querySelector("img")).toBeNull();
    expect(within(dl).queryByRole("link", { name: "javascript:x" })).toBeNull();
    expect(within(dl).getAllByRole("link")).toHaveLength(1);
    expect(within(dl).getByRole("link", { name: "https://example.test/" })).toHaveAttribute("href", "https://example.test/");
    // 읽기 전용 — 고치는 칸·단추가 없다
    expect(within(dl).queryAllByRole("textbox")).toHaveLength(0);
    expect(within(dl).queryAllByRole("combobox")).toHaveLength(0);
    expect(within(dl).queryAllByRole("button")).toHaveLength(0);
  });

  it("회원_항목_값이_없으면_절이_없다", async () => {
    for (const initial of [user({ custom_fields: [] }), user()]) {
      renderDetail({ initial });
      await screen.findByText("target@ondolith.test");
      expect(screen.queryByRole("heading", { name: "회원 항목" })).toBeNull();
      cleanup();
    }
  });
});
