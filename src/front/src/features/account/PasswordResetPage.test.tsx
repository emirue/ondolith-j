import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { fakeTurnstile, json, mockApi, renderWithQuery } from "@/test-api";
import { PasswordResetPage } from "./PasswordResetPage";

afterEach(() => vi.unstubAllGlobals());

const ADDRESS = "someone@ondolith.test";
const NO_CONTENT = () => new Response(null, { status: 204 });
const problem = (status: number, body: unknown = { status }) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });
const NO_MAIL = "이 사이트는 아직 메일을 보낼 수 없어 비밀번호를 재설정할 수 없습니다. 사이트 관리자에게 문의하세요.";

type Handler = () => Response | Promise<Response>;
function renderReset(forgot: Handler = NO_CONTENT, site: Handler = () => json(200, { mail_available: true })) {
  const f = mockApi((req) => {
    const path = new URL(req.url).pathname;
    if (path === "/api/site") return site();
    if (path === "/api/account/password/forgot") return forgot();
    return json(404, {});
  });
  renderWithQuery(
    <Routes>
      <Route path="/password/reset" element={<PasswordResetPage />} />
      <Route path="/login" element={<p>로그인 화면</p>} />
    </Routes>,
    "/password/reset",
  );
  return f;
}

const posts = (f: ReturnType<typeof mockApi>) => f.mock.calls.filter(([r]) => r.method === "POST");
const email = () => screen.findByLabelText("이메일");
const submit = () => screen.getByRole("button", { name: /링크 받기|처리 중/ });
const settle = () => act(() => new Promise((r) => setTimeout(r, 30)));
const BACK = () => screen.getByRole("link", { name: "로그인으로 돌아가기" });

async function fill(value = ADDRESS) {
  const input = await email();
  fireEvent.change(input, { target: { value } });
}

describe("/password/reset 화면", () => {
  it("폼은_h1_초점_설명_username_칸_링크_받기_단추", async () => {
    renderReset();
    const h1 = await screen.findByRole("heading", { level: 1, name: "비밀번호 찾기" });
    expect(h1).toHaveFocus();
    expect(screen.getByText("가입한 이메일 주소를 넣으면 비밀번호를 새로 정하는 링크를 보냅니다.")).toBeInTheDocument();
    expect(await email()).toHaveAttribute("autocomplete", "username");
    expect(await email()).toHaveAttribute("type", "email");
    expect(submit()).toHaveTextContent("링크 받기");
  });

  it("메일이_없으면_폼_없이_안내_mail_available_이_없으면_폼", async () => {
    renderReset(NO_CONTENT, () => json(200, { mail_available: false }));
    expect(await screen.findByText(NO_MAIL)).toBeInTheDocument();
    expect(screen.queryByLabelText("이메일")).toBeNull();
    expect(screen.queryByRole("button", { name: "링크 받기" })).toBeNull();
    expect(BACK()).toHaveAttribute("href", "/login");
  });

  it.each([
    ["칸 없음", () => json(200, { name: "사이트" })],
    ["읽기 실패", () => json(500, { status: 500 })],
    ["연결 실패", () => Promise.reject(new TypeError("offline"))],
  ] as const)("mail_available_이_정확히_false_가_아니면_폼을_그린다_%s", async (_, site) => {
    renderReset(NO_CONTENT, site);
    expect(await email()).toBeInTheDocument();
    expect(screen.queryByText(NO_MAIL)).toBeNull();
  });

  // 6-C(FR-216): 서버는 정상과 같은 204 를 내므로 화면도 같은 결과다. 비면 싣지 않는다(아래 시험의 본문 그대로)
  it("숨은_칸은_탭_순서와_보조기기_밖이고_채우면_website_url_로_실린다", async () => {
    const f = renderReset();
    await fill();
    const trap = document.querySelector<HTMLInputElement>('input[name="website-url"]');
    expect(trap).not.toBeNull();
    expect(trap).toHaveAttribute("tabindex", "-1");
    expect(trap!.closest('[aria-hidden="true"]')).not.toBeNull();
    fireEvent.change(trap!, { target: { value: "http://spam.example/" } });
    await userEvent.setup().click(submit());
    await screen.findByRole("heading", { level: 1, name: "메일을 확인하세요" });
    expect(await posts(f)[0]![0].json()).toEqual({ email: ADDRESS, "website-url": "http://spam.example/" });
  });

  it("결과는_새_h1_초점이고_입력한_주소가_없다", async () => {
    const f = renderReset();
    await fill();
    await userEvent.setup().click(submit());
    const h1 = await screen.findByRole("heading", { level: 1, name: "메일을 확인하세요" });
    expect(h1).toHaveFocus();
    expect(screen.getByText("그 주소로 가입한 계정이 있으면 비밀번호를 새로 정하는 링크를 보냅니다(이용이 중지된 계정은 빼고). 링크는 30분 동안 한 번 쓸 수 있습니다.")).toBeInTheDocument();
    expect(screen.getByText("메일이 오지 않으면 스팸함을 확인하세요. 주소를 잘못 넣었다면 다시 요청하세요.")).toBeInTheDocument();
    expect(screen.queryByRole("heading", { name: "비밀번호 찾기" })).toBeNull();
    expect(screen.queryByLabelText("이메일")).toBeNull();
    expect(document.body.textContent).not.toContain(ADDRESS);
    expect(BACK()).toHaveAttribute("href", "/login");
    expect(await posts(f)[0]![0].json()).toEqual({ email: ADDRESS });
  });

  it.each([
    [409, NO_MAIL],
    [429, "요청이 너무 많습니다. 시간을 두고 다시 시도하세요(길면 한 시간)."],
    ["던짐", "서버에 연결하지 못했습니다"],
    [500, "요청을 처리하지 못했습니다. 새로 고침한 뒤 다시 시도하세요"],
    [403, "요청을 처리하지 못했습니다. 새로 고침한 뒤 다시 시도하세요"],
  ] as const)("%s_이면_알림이_초점이고_입력이_남는다", async (status, text) => {
    renderReset(() => (status === "던짐" ? Promise.reject(new TypeError("offline")) : problem(status)));
    await fill();
    await userEvent.setup().click(submit());
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent(text);
    await waitFor(() => expect(alert).toHaveFocus());
    expect(screen.getByLabelText("이메일")).toHaveValue(ADDRESS);
    expect(screen.queryByRole("heading", { name: "메일을 확인하세요" })).toBeNull();
    expect(BACK()).toBeInTheDocument();
  });

  it("422_는_칸_오류와_초점", async () => {
    renderReset(() => problem(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { email: "이메일 형식이 아닙니다" } }));
    await fill();
    await userEvent.setup().click(submit());
    const error = await screen.findByText("이메일 형식이 아닙니다");
    const input = screen.getByLabelText("이메일");
    await waitFor(() => expect(input).toHaveFocus());
    expect(input).toHaveAttribute("aria-invalid", "true");
    expect(input.getAttribute("aria-describedby")).toContain(error.id);
    expect(screen.queryByRole("alert")).toBeNull();
  });

  // 6-G(FR-216): 칸 없는 422(확인 실패)·502(확인 불가)는 서버 문구를 알림으로. 보낸 뒤마다 위젯을 새로 고친다
  it("Turnstile_이_켜지면_토큰을_싣고_칸_없는_422_502_는_서버_문구_알림", async () => {
    const { widget, pass } = fakeTurnstile();
    const REJECTED = "자동 입력 방지 확인을 통과하지 못했습니다. 다시 시도하세요.";
    const UNAVAILABLE = "지금 확인할 수 없습니다. 잠시 뒤 다시 시도하세요.";
    let n = 0;
    const f = renderReset(() => (n++ === 0 ? problem(422, { status: 422, detail: REJECTED }) : problem(502, { status: 502, detail: UNAVAILABLE })),
      () => json(200, { mail_available: true, turnstile_site_key: "0x-fake-site" }));
    await fill();
    await waitFor(() => expect(widget.render).toHaveBeenCalledTimes(1));
    pass(0, "tok-1");
    const u = userEvent.setup();
    await u.click(submit());
    expect(await screen.findByRole("alert")).toHaveTextContent(REJECTED);
    expect(await email()).not.toHaveAttribute("aria-invalid");
    expect(widget.reset).toHaveBeenCalledWith("w1");
    await u.click(submit());
    await waitFor(() => expect(screen.getByRole("alert")).toHaveTextContent(UNAVAILABLE));
    expect(widget.reset).toHaveBeenCalledTimes(2);
    expect(await Promise.all(posts(f).map(([r]) => r.json()))).toEqual([{ email: ADDRESS, "cf-turnstile-response": "tok-1" }, { email: ADDRESS }]);
  });

  it("형식이_틀리면_요청_0_칸_오류", async () => {
    const f = renderReset();
    await fill("not-an-email");
    await userEvent.setup().click(submit());
    expect(await screen.findByText("이메일 형식이 아닙니다")).toBeInTheDocument();
    await settle();
    expect(posts(f)).toHaveLength(0);
  });

  it("두_번_눌러도_POST_하나", async () => {
    let answer: (r: Response) => void = () => {};
    const f = renderReset(() => new Promise<Response>((r) => (answer = r)));
    await fill();
    fireEvent.click(submit());
    fireEvent.click(submit());
    await settle();
    expect(posts(f)).toHaveLength(1);
    expect(submit()).toHaveAttribute("aria-disabled", "true");
    expect(submit()).toHaveTextContent("처리 중…");
    await act(async () => answer(NO_CONTENT()));
    await screen.findByRole("heading", { name: "메일을 확인하세요" });
  });

  it("앞뒤의_NBSP_전각_공백은_빼고_보낸다", async () => {
    const f = renderReset();
    await fill(" Someone@Ondolith.test　");
    await userEvent.setup().click(submit());
    await screen.findByRole("heading", { name: "메일을 확인하세요" });
    expect(await posts(f)[0]![0].json()).toEqual({ email: "Someone@Ondolith.test" });
  });

  it("로그인으로_돌아가기_링크는_폼_상태에도_있다", async () => {
    renderReset();
    await email();
    expect(BACK()).toHaveAttribute("href", "/login");
  });
});
