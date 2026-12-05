import { useQueryClient, type QueryClient } from "@tanstack/react-query";
import { fireEvent, screen, waitFor } from "@testing-library/react";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, LocationProbe, mockApi, renderWithQuery } from "@/test-api";
import { MePasswordPage } from "./MePasswordPage";

afterEach(() => vi.unstubAllGlobals());

const ME = { user: { email: "member@ondolith.test", display_name: "회원" }, can: {} };
const OLD = "login-pass-4b2e";
const NEW = "me-new-pass-7c1d";
const isMe = (req: Request) => new URL(req.url).pathname === "/api/me";
const isSave = (req: Request) => new URL(req.url).pathname === "/api/me/password";

let client: QueryClient;
function Probe() {
  client = useQueryClient();
  return null;
}

function renderPage(handler: (req: Request) => Response | Promise<Response>, me: unknown = ME) {
  const f = mockApi((req) => (isMe(req) ? json(200, me) : handler(req)));
  renderWithQuery(
    <>
      <Probe />
      <Routes>
        <Route path="/me/password" element={<MePasswordPage />} />
        <Route path="*" element={<LocationProbe />} />
      </Routes>
    </>,
    "/me/password",
    { notice: true },
  );
  return f;
}

const saves = (f: ReturnType<typeof mockApi>) => f.mock.calls.filter(([r]) => isSave(r));
const current = () => screen.findByLabelText("현재 비밀번호");
const next = () => screen.getByLabelText("새 비밀번호");
const confirm = () => screen.getByLabelText("새 비밀번호 확인");
const submit = () => screen.getByRole("button", { name: /비밀번호 바꾸기|처리 중/ });

async function fill(oldPw = OLD, newPw = NEW, again = newPw) {
  fireEvent.change(await current(), { target: { value: oldPw } });
  fireEvent.change(next(), { target: { value: newPw } });
  fireEvent.change(confirm(), { target: { value: again } });
}

describe("/me/password 화면", () => {
  it("로그인_전이면_login_next_me_password_로_간다", async () => {
    renderPage(() => json(500, {}), { user: null, can: {} });
    expect(await screen.findByTestId("location")).toHaveTextContent("/login?next=%2Fme%2Fpassword");
  });

  it("api_me_가_실패하면_내_정보를_불러오지_못했습니다", async () => {
    mockApi(() => json(500, { status: 500 }));
    renderWithQuery(<Routes><Route path="/me/password" element={<MePasswordPage />} /></Routes>, "/me/password", { notice: true });
    expect(await screen.findByRole("alert")).toHaveTextContent("내 정보를 불러오지 못했습니다");
  });

  it("첫_그리기_h1_초점_칸_순서와_autocomplete", async () => {
    renderPage(() => json(500, {}));
    const h1 = screen.getByRole("heading", { level: 1, name: "비밀번호 변경" });
    expect(h1).toHaveFocus();
    const account = await screen.findByLabelText("계정");
    expect(account).toHaveValue("member@ondolith.test");
    expect(account).toHaveAttribute("readonly");
    expect(account).toHaveAttribute("autocomplete", "username");
    expect(await current()).toHaveAttribute("autocomplete", "current-password");
    expect(next()).toHaveAttribute("autocomplete", "new-password");
    expect(confirm()).toHaveAttribute("autocomplete", "new-password");
    for (const el of [current(), next(), confirm()]) expect(await el).toHaveAttribute("type", "password");
    const ids = Array.from(account.closest("form")!.querySelectorAll("input")).map((i) => i.id);
    expect(ids).toEqual(["account", "current_password", "new_password", "new_password_confirm"]);
    expect(screen.getByRole("button", { name: "비밀번호 바꾸기" })).toBeInTheDocument();
    expect(h1).toHaveFocus();
  });

  it("새_비밀번호_칸의_접근_가능한_설명에_10자_이상", async () => {
    renderPage(() => json(500, {}));
    await current();
    expect(next()).toHaveAccessibleDescription(
      "10자 이상, 72바이트 이하(한글은 약 24자). 바꾸면 다른 기기의 로그인은 모두 끊기고 이 기기는 그대로입니다.",
    );
  });

  it("비밀번호_칸에_maxlength_가_없다", async () => {
    renderPage(() => json(500, {}));
    for (const el of [await current(), next(), confirm()]) expect(el).not.toHaveAttribute("maxlength");
  });

  it("확인이_다르면_요청_0_이고_확인_칸_오류", async () => {
    const f = renderPage(() => json(500, {}));
    await fill(OLD, NEW, "다른-비밀번호-1234");
    fireEvent.click(submit());
    await waitFor(() => expect(confirm()).toHaveAccessibleDescription("비밀번호 확인이 다릅니다"));
    expect(saves(f)).toHaveLength(0);
  });

  it("보낸_본문의_키는_current_password_와_new_password_뿐", async () => {
    const f = renderPage(() => new Response(null, { status: 204 }));
    await fill();
    fireEvent.click(submit());
    await waitFor(() => expect(saves(f)).toHaveLength(1));
    const [req] = saves(f)[0];
    expect(req.method).toBe("POST");
    expect(await req.clone().json()).toEqual({ current_password: OLD, new_password: NEW });
  });

  it("두_번_눌러도_POST_하나_처리_중", async () => {
    let release!: () => void;
    const gate = new Promise<void>((r) => (release = r));
    const f = renderPage(async () => {
      await gate;
      return new Response(null, { status: 204 });
    });
    await fill();
    const button = submit();
    fireEvent.click(button);
    fireEvent.click(button);
    expect(await screen.findByRole("button", { name: "처리 중…" })).toHaveAttribute("aria-disabled", "true");
    release();
    await waitFor(() => expect(screen.getByTestId("location")).toHaveTextContent("/me"));
    expect(saves(f)).toHaveLength(1);
  });

  it("422_current_password_는_그_칸의_aria_describedby_와_초점", async () => {
    renderPage(() => json(422, { status: 422, errors: { current_password: "현재 비밀번호가 올바르지 않습니다" } }));
    await fill();
    fireEvent.click(submit());
    const input = await current();
    await waitFor(() => expect(input).toHaveAccessibleDescription("현재 비밀번호가 올바르지 않습니다"));
    await waitFor(() => expect(input).toHaveFocus());
    expect(screen.queryByRole("alert")).toBeNull();
    expect(input).toHaveValue(OLD);
  });

  it("422_new_password_는_설명_id_와_오류_id_를_함께", async () => {
    renderPage(() => json(422, { status: 422, errors: { new_password: "현재 비밀번호와 다르게 정하세요" } }));
    await fill();
    fireEvent.click(submit());
    await waitFor(() => expect(next()).toHaveAccessibleDescription(/현재 비밀번호와 다르게 정하세요/));
    expect(next()).toHaveAccessibleDescription(/10자 이상, 72바이트 이하/);
    await waitFor(() => expect(next()).toHaveFocus());
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("성공하면_me_로_가고_그_주소에_알림", async () => {
    renderPage(() => new Response(null, { status: 204 }));
    await fill();
    fireEvent.click(submit());
    await waitFor(() => expect(screen.getByTestId("location")).toHaveTextContent("/me"));
    await waitFor(() =>
      expect(screen.getByTestId("notice")).toHaveTextContent("비밀번호를 바꿨습니다. 다른 기기의 로그인은 모두 끊겼습니다."),
    );
  });

  it("캐시에_비밀번호가_없다", async () => {
    let status = 422;
    const f = renderPage(() => (status === 204 ? new Response(null, { status }) : json(422, { status: 422, errors: { current_password: "x" } })));
    const dump = () =>
      JSON.stringify(client.getMutationCache().getAll().map((m) => m.state.variables)) +
      JSON.stringify(client.getQueryCache().getAll().map((q) => [q.queryKey, q.state.data]));
    await fill();
    fireEvent.click(submit());
    await waitFor(() => expect(f.mock.calls.filter(([r]) => isSave(r))).toHaveLength(1));
    await waitFor(() => expect(screen.queryByRole("button", { name: "처리 중…" })).toBeNull());
    expect(dump()).not.toContain(OLD);
    expect(dump()).not.toContain(NEW);
    status = 204;
    fireEvent.click(submit());
    await waitFor(() => expect(screen.getByTestId("location")).toHaveTextContent("/me"));
    expect(dump()).not.toContain(OLD);
    expect(dump()).not.toContain(NEW);
  });

  it.each([
    ["429", () => json(429, { status: 429, detail: "잠시 뒤 다시 시도하세요" }), "잠시 뒤 다시 시도하세요"],
    ["401", () => json(401, { status: 401, detail: "로그인이 필요합니다" }), "로그인이 끝났습니다"],
    ["연결 실패", () => { throw new TypeError("연결 실패"); }, "서버에 연결하지 못했습니다"],
  ])("429_401_연결_실패_뒤_입력이_남고_알림이_초점_%s", async (_name, handler, message) => {
    renderPage(handler);
    await fill();
    fireEvent.click(submit());
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent(message);
    expect(alert).toHaveFocus();
    expect(await current()).toHaveValue(OLD);
    expect(next()).toHaveValue(NEW);
    expect(confirm()).toHaveValue(NEW);
    if (_name === "401") {
      const link = screen.getByRole("link", { name: "다시 로그인" });
      expect(link).toHaveAttribute("href", "/login?next=%2Fme%2Fpassword");
      expect(link).toHaveAttribute("target", "_blank");
    }
  });
});
