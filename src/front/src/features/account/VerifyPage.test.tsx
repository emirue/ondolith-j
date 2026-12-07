import { useQueryClient, type QueryClient } from "@tanstack/react-query";
import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { StrictMode } from "react";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { LocationProbe, json, mockApi, renderWithQuery } from "@/test-api";
import { captureResetToken, clearVerifyToken, peekVerifyToken } from "./resetToken";
import { VerifyPage } from "./VerifyPage";

const TOKEN = "Vt3-fake_token_for_tests_0123456789abcdefghij";
const PASSWORD = "signup-pass-3f9a-not-real";
const NO_CONTENT = () => new Response(null, { status: 204 });
const problem = (status: number, body: unknown = { status }) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });
const INVALID = "링크가 유효하지 않거나 이미 쓰였습니다. 이미 확인했다면 로그인하세요. 아니면 로그인을 시도해 새 확인 메일을 받으세요.";

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  clearVerifyToken();
  history.replaceState(null, "", "/");
  localStorage.clear();
  sessionStorage.clear();
});

/** 메일 링크를 연 것처럼 주소를 만들고 main.tsx 와 같이 모듈 변수로 옮긴다. */
function arrive(hash: string | null = TOKEN) {
  history.replaceState(null, "", "/verify" + (hash ? `#${hash}` : ""));
  captureResetToken();
}

let client: QueryClient;
function Grab() {
  client = useQueryClient();
  return null;
}

function renderVerify(verify: () => Response | Promise<Response> = NO_CONTENT, strict = false) {
  const f = mockApi((req) => (new URL(req.url).pathname === "/api/account/verify" ? verify() : json(404, {})));
  const ui = (
    <>
      <Grab />
      <Routes>
        <Route path="/verify" element={<VerifyPage />} />
        <Route path="/login" element={<LocationProbe />} />
        <Route path="/password/reset" element={<p>찾기 화면</p>} />
      </Routes>
    </>
  );
  renderWithQuery(strict ? <StrictMode>{ui}</StrictMode> : ui, "/verify", { notice: true });
  return f;
}

const posts = (f: ReturnType<typeof mockApi>) => f.mock.calls.filter(([r]) => r.method === "POST");
const pw = () => screen.findByLabelText("비밀번호");
const submit = () => screen.getByRole("button", { name: /^확인$|처리 중/ });
const settle = () => act(() => new Promise((r) => setTimeout(r, 30)));
const fill = async (value = PASSWORD) => fireEvent.change(await pw(), { target: { value } });

describe("/verify 화면", () => {
  it("조각이_없으면_요청_없이_무효_알림에_초점", async () => {
    arrive(null);
    const f = renderVerify();
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent(INVALID);
    expect(alert).toHaveFocus();
    expect(screen.getByRole("link", { name: "로그인" })).toHaveAttribute("href", "/login");
    expect(screen.queryByLabelText("비밀번호")).toBeNull();
    await settle();
    expect(posts(f)).toHaveLength(0);
  });

  it("StrictMode_로_감싸도_폼이_나온다", async () => {
    arrive();
    renderVerify(NO_CONTENT, true);
    expect(await pw()).toBeInTheDocument();
    expect(screen.queryByRole("alert")).toBeNull();
    expect(peekVerifyToken()).toBe(TOKEN);
  });

  it("폼은_h1_초점_설명_current_password_칸_확인_단추_비밀번호_찾기_링크", async () => {
    arrive();
    renderVerify();
    const input = await pw();
    const h1 = screen.getByRole("heading", { level: 1, name: "이메일 확인" });
    expect(h1).toHaveFocus();
    expect(screen.getByText("가입할 때 정한 비밀번호를 넣으면 확인이 끝납니다.")).toBeInTheDocument();
    expect(input).toHaveAttribute("type", "password");
    expect(input).toHaveAttribute("autocomplete", "current-password");
    expect(input).not.toHaveAttribute("maxlength");
    expect(submit()).toHaveTextContent("확인");
    expect(screen.getByRole("link", { name: "비밀번호가 기억나지 않으면 비밀번호 찾기" })).toHaveAttribute("href", "/password/reset");
  });

  it("보낸_본문은_토큰과_비밀번호", async () => {
    arrive();
    const f = renderVerify();
    await fill();
    await userEvent.setup().click(submit());
    await screen.findByTestId("location");
    expect(await posts(f)[0]![0].json()).toEqual({ token: TOKEN, password: PASSWORD });
  });

  it("빈_비밀번호는_요청_0", async () => {
    arrive();
    const f = renderVerify();
    await pw();
    await userEvent.setup().click(submit());
    expect(await screen.findByText("필수입니다")).toBeInTheDocument();
    await settle();
    expect(posts(f)).toHaveLength(0);
  });

  it("422_면_폼과_토큰을_남기고_칸_초점_다시_보내면_같은_토큰", async () => {
    arrive();
    const f = renderVerify(() => problem(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { password: "비밀번호가 올바르지 않습니다" } }));
    await fill("wrong-pass-0000-not-real");
    await userEvent.setup().click(submit());
    const error = await screen.findByText("비밀번호가 올바르지 않습니다");
    const field = screen.getByLabelText("비밀번호");
    await waitFor(() => expect(field).toHaveFocus());
    expect(field).toHaveAttribute("aria-invalid", "true");
    expect(field.getAttribute("aria-describedby")).toContain(error.id);
    expect(field).toHaveValue("wrong-pass-0000-not-real");
    expect(peekVerifyToken()).toBe(TOKEN);
    expect(screen.queryByRole("alert")).toBeNull();
    await fill();
    await userEvent.setup().click(submit());
    await waitFor(() => expect(posts(f)).toHaveLength(2));
    expect((await posts(f)[1]![0].json()).token).toBe(TOKEN);
  });

  it("400_이면_폼이_사라지고_무효_알림이_초점_토큰을_비운다", async () => {
    arrive();
    renderVerify(() => problem(400, { status: 400, detail: "링크가 유효하지 않거나 만료되었습니다" }));
    await fill();
    await userEvent.setup().click(submit());
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent(INVALID);
    expect(alert).toHaveFocus();
    expect(screen.queryByLabelText("비밀번호")).toBeNull();
    expect(screen.queryByRole("button", { name: /^확인$|처리 중/ })).toBeNull();
    expect(screen.getAllByRole("alert")).toHaveLength(1);
    expect(peekVerifyToken()).toBeNull();
  });

  it.each([
    [429, "잠시 뒤 다시 시도하세요"],
    ["던짐", "서버에 연결하지 못했습니다"],
  ] as const)("%s_는_폼_위_알림_초점_폼_유지", async (status, text) => {
    arrive();
    renderVerify(() => (status === "던짐" ? Promise.reject(new TypeError("offline")) : problem(status)));
    await fill();
    await userEvent.setup().click(submit());
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent(text);
    await waitFor(() => expect(alert).toHaveFocus());
    expect(screen.getByLabelText("비밀번호")).toHaveValue(PASSWORD);
    expect(peekVerifyToken()).toBe(TOKEN);
  });

  it("204_면_login_으로_가고_그_주소의_알림", async () => {
    arrive();
    renderVerify();
    await fill();
    await userEvent.setup().click(submit());
    expect(await screen.findByTestId("location")).toHaveTextContent("/login");
    expect(screen.getByTestId("notice")).toHaveTextContent("이메일을 확인했습니다. 로그인하세요.");
    expect(peekVerifyToken()).toBeNull();
  });

  it("두_번_눌러도_POST_하나", async () => {
    arrive();
    let answer: (r: Response) => void = () => {};
    const f = renderVerify(() => new Promise<Response>((r) => (answer = r)));
    await fill();
    fireEvent.click(submit());
    fireEvent.click(submit());
    await settle();
    expect(posts(f)).toHaveLength(1);
    expect(submit()).toHaveAttribute("aria-disabled", "true");
    await act(async () => answer(NO_CONTENT()));
    await screen.findByTestId("location");
  });

  it("토큰과_비밀번호가_저장소_쿼리_캐시_변경_캐시_콘솔에_없다", async () => {
    const spies = (["log", "info", "warn", "error", "debug"] as const).map((m) => vi.spyOn(console, m).mockImplementation(() => {}));
    arrive();
    renderVerify();
    await fill();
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
    expect(where).not.toContain(PASSWORD);
  });
});
