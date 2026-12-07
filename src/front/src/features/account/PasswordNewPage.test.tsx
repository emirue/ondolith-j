import { useQueryClient, type QueryClient } from "@tanstack/react-query";
import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { StrictMode } from "react";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { useMe } from "@/features/auth/useMe";
import { LocationProbe, json, mockApi, renderWithQuery } from "@/test-api";
import { PasswordNewPage } from "./PasswordNewPage";
import { captureResetToken, clearResetToken, peekResetToken } from "./resetToken";

const TOKEN = "Tk3-fake_token_for_tests_0123456789abcdefghij";
const NEW = "reset-pass-7c1d-not-real";
const NO_CONTENT = () => new Response(null, { status: 204 });
const problem = (status: number, body: unknown = { status }) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });
const INVALID = "링크가 유효하지 않거나 만료되었습니다.";
const OFFLINE = "링크를 확인하지 못했습니다. 연결을 확인한 뒤 메일의 링크를 다시 여세요.";

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  clearResetToken();
  history.replaceState(null, "", "/");
  localStorage.clear();
  sessionStorage.clear();
});

/** 메일 링크를 연 것처럼 주소를 만들고 main.tsx 와 같이 모듈 변수로 옮긴다. */
function arrive(hash: string | null = TOKEN) {
  history.replaceState(null, "", "/password/new" + (hash ? `#${hash}` : ""));
  captureResetToken();
}

let client: QueryClient;
function Grab() {
  client = useQueryClient();
  return null;
}
let meReads = 0;
/** 머리글의 로그인 표시 꼴 — ["me"] 를 보고 있는 화면이 있어야 무효화가 다시 읽는다. */
function MeProbe() {
  useMe();
  return null;
}

type Replies = { token?: () => Response | Promise<Response>; complete?: () => Response | Promise<Response> };
function renderNew({ token = NO_CONTENT, complete = NO_CONTENT }: Replies = {}, strict = false) {
  meReads = 0;
  const f = mockApi((req) => {
    const path = new URL(req.url).pathname;
    if (path === "/api/me") {
      meReads++;
      return json(200, { user: null, can: {} });
    }
    if (path === "/api/account/password/token") return token();
    if (path === "/api/account/password/complete") return complete();
    return json(404, {});
  });
  const ui = (
    <>
      <Grab />
      <MeProbe />
      <Routes>
        <Route path="/password/new" element={<PasswordNewPage />} />
        <Route path="/login" element={<LocationProbe />} />
        <Route path="/password/reset" element={<p>찾기 화면</p>} />
      </Routes>
    </>
  );
  renderWithQuery(strict ? <StrictMode>{ui}</StrictMode> : ui, "/password/new", { notice: true });
  return f;
}

const calls = (f: ReturnType<typeof mockApi>, path: string) => f.mock.calls.filter(([r]) => new URL(r.url).pathname === path);
const tokenCalls = (f: ReturnType<typeof mockApi>) => calls(f, "/api/account/password/token");
const completeCalls = (f: ReturnType<typeof mockApi>) => calls(f, "/api/account/password/complete");
const pw = () => screen.findByLabelText("새 비밀번호");
const confirm = () => screen.getByLabelText("새 비밀번호 확인");
const submit = () => screen.getByRole("button", { name: /비밀번호 정하기|처리 중/ });
const settle = () => act(() => new Promise((r) => setTimeout(r, 30)));

async function fill(password = NEW, again = password) {
  fireEvent.change(await pw(), { target: { value: password } });
  fireEvent.change(confirm(), { target: { value: again } });
}

describe("/password/new 화면", () => {
  it("조각이_없으면_옮기기_요청_없이_무효_알림에_초점", async () => {
    arrive(null);
    const f = renderNew();
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent(INVALID);
    expect(alert).toHaveTextContent("아직 쓰지 않은 링크라면 메일의 링크를 다시 여세요. 아니면 비밀번호 찾기에서 새 링크를 받으세요.");
    expect(screen.getByRole("link", { name: "비밀번호 찾기" })).toHaveAttribute("href", "/password/reset");
    expect(alert).toHaveFocus();
    await settle();
    expect(tokenCalls(f)).toHaveLength(0);
    expect(screen.queryByLabelText("새 비밀번호")).toBeNull();
  });

  it("StrictMode_로_감싸도_폼이_나온다", async () => {
    arrive();
    const f = renderNew({}, true);
    expect(await screen.findByLabelText("새 비밀번호")).toBeInTheDocument();
    expect(screen.queryByRole("alert")).toBeNull();
    expect(tokenCalls(f).length).toBeGreaterThanOrEqual(1);
    for (const [req] of tokenCalls(f)) expect(await req.clone().json()).toEqual({ token: TOKEN });
  });

  it("확인_중에는_h1_과_안내_초점은_h1", async () => {
    arrive();
    let answer: (r: Response) => void = () => {};
    renderNew({ token: () => new Promise<Response>((r) => (answer = r)) });
    const h1 = await screen.findByRole("heading", { level: 1, name: "새 비밀번호 정하기" });
    expect(h1).toHaveFocus();
    expect(screen.getByText("링크를 확인하는 중입니다…")).toBeInTheDocument();
    await act(async () => answer(NO_CONTENT()));
    await pw();
    expect(h1).toHaveFocus(); // 폼으로 바뀌어도 옮기지 않는다
  });

  it.each([
    [400, INVALID],
    [403, OFFLINE],
    [500, OFFLINE],
    ["던짐", OFFLINE],
  ] as const)("옮기기_%s_이면_알림이_초점", async (status, text) => {
    arrive();
    renderNew({ token: () => (status === "던짐" ? Promise.reject(new TypeError("offline")) : problem(status)) });
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent(text);
    if (status === 400) expect(alert).not.toHaveTextContent(OFFLINE);
    else expect(alert).not.toHaveTextContent(INVALID);
    expect(alert).toHaveFocus();
    expect(screen.queryByLabelText("새 비밀번호")).toBeNull();
    expect(peekResetToken()).toBeNull(); // 어느 응답이든 비운다
  });

  it("폼은_new_password_둘_설명_maxlength_없음_첫_그리기_h1_초점", async () => {
    arrive();
    renderNew();
    const first = await pw();
    const second = confirm();
    for (const input of [first, second]) {
      expect(input).toHaveAttribute("type", "password");
      expect(input).toHaveAttribute("autocomplete", "new-password");
      expect(input).not.toHaveAttribute("maxlength");
    }
    expect(first).toHaveAccessibleDescription("10자 이상, 72바이트 이하(한글은 약 24자). 정하면 이 계정의 다른 로그인은 모두 끊깁니다.");
    expect(screen.getByRole("heading", { level: 1, name: "새 비밀번호 정하기" })).toHaveFocus();
  });

  it("폼_설명에_가입_문장", async () => {
    arrive();
    renderNew();
    await pw();
    expect(screen.getByText("회원가입 메일의 링크로 왔다면 여기서 비밀번호를 정하면 가입이 끝납니다.")).toBeInTheDocument();
  });

  it("확인_칸이_다르면_요청_0", async () => {
    arrive();
    const f = renderNew();
    await fill(NEW, NEW + "x");
    await userEvent.setup().click(submit());
    expect(await screen.findByText("비밀번호 확인이 다릅니다")).toBeInTheDocument();
    await settle();
    expect(completeCalls(f)).toHaveLength(0);
  });

  it("보낸_본문은_password_뿐이고_확인_칸은_없다", async () => {
    arrive();
    const f = renderNew();
    await fill();
    await userEvent.setup().click(submit());
    await screen.findByTestId("location");
    expect(await completeCalls(f)[0]![0].json()).toEqual({ password: NEW });
  });

  it("제출_400_이면_폼과_단추가_사라지고_무효_알림이_초점", async () => {
    arrive();
    renderNew({ complete: () => problem(400, { status: 400, detail: "링크가 유효하지 않거나 만료되었습니다" }) });
    await fill();
    await userEvent.setup().click(submit());
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent(INVALID);
    expect(alert).toHaveFocus();
    expect(screen.queryByLabelText("새 비밀번호")).toBeNull();
    expect(screen.queryByRole("button", { name: /비밀번호 정하기|처리 중/ })).toBeNull();
    expect(screen.getByRole("link", { name: "비밀번호 찾기" })).toBeInTheDocument();
  });

  it("제출_422_는_칸_오류와_초점_입력이_남는다", async () => {
    arrive();
    renderNew({ complete: () => problem(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { password: "10자 이상" } }) });
    await fill("reset-pass-7c1d-not-real");
    await userEvent.setup().click(submit());
    const error = await screen.findByText("10자 이상");
    const field = screen.getByLabelText("새 비밀번호");
    await waitFor(() => expect(field).toHaveFocus());
    expect(field).toHaveAttribute("aria-invalid", "true");
    expect(field.getAttribute("aria-describedby")).toContain(error.id);
    expect(field).toHaveValue(NEW);
    expect(screen.getByLabelText("새 비밀번호 확인")).toHaveValue(NEW);
  });

  it("제출_연결_실패는_폼_위_알림이_초점이고_폼은_남는다", async () => {
    arrive();
    renderNew({ complete: () => Promise.reject(new TypeError("offline")) });
    await fill();
    await userEvent.setup().click(submit());
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("서버에 연결하지 못했습니다");
    await waitFor(() => expect(alert).toHaveFocus());
    expect(screen.getByLabelText("새 비밀번호")).toHaveValue(NEW);
  });

  it("성공하면_me_를_다시_읽고_login_으로_간다", async () => {
    arrive();
    renderNew();
    await waitFor(() => expect(meReads).toBe(1));
    await fill();
    await userEvent.setup().click(submit());
    expect(await screen.findByTestId("location")).toHaveTextContent("/login");
    expect(screen.getByTestId("notice")).toHaveTextContent("비밀번호를 정했습니다. 새 비밀번호로 로그인하세요.");
    await waitFor(() => expect(meReads).toBe(2));
  });

  it("두_번_눌러도_POST_하나", async () => {
    arrive();
    let answer: (r: Response) => void = () => {};
    const f = renderNew({ complete: () => new Promise<Response>((r) => (answer = r)) });
    await fill();
    fireEvent.click(submit());
    fireEvent.click(submit());
    await settle();
    expect(completeCalls(f)).toHaveLength(1);
    expect(submit()).toHaveAttribute("aria-disabled", "true");
    await act(async () => answer(NO_CONTENT()));
    await screen.findByTestId("location");
  });

  it("옮기기_뒤_토큰은_지워지고_주소에도_저장소에도_캐시에도_콘솔에도_토큰과_비밀번호가_없다", async () => {
    const spies = (["log", "info", "warn", "error", "debug"] as const).map((m) => vi.spyOn(console, m).mockImplementation(() => {}));
    arrive();
    renderNew();
    await fill();
    expect(peekResetToken()).toBeNull(); // 폼이 나왔다 = 옮기기 응답이 왔다
    await userEvent.setup().click(submit());
    await screen.findByTestId("location");
    await settle();
    const where = JSON.stringify({
      url: location.href,
      local: { ...localStorage },
      session: { ...sessionStorage },
      queries: client.getQueryCache().getAll().map((q) => [q.queryKey, q.state.data]),
      mutations: client.getMutationCache().getAll().map((m) => [m.options.mutationKey, m.state.variables]),
      console: spies.map((s) => s.mock.calls),
    });
    expect(where).not.toContain(TOKEN);
    expect(where).not.toContain(NEW);
  });
});
