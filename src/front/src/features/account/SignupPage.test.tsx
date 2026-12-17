import { useQueryClient, type QueryClient } from "@tanstack/react-query";
import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { fakeTurnstile, json, mockApi, renderWithQuery } from "@/test-api";
import { SignupPage } from "./SignupPage";

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

const ADDRESS = "newbie@ondolith.test";
const NAME = "새 회원";
const PASSWORD = "signup-pass-3f9a-not-real";
const NO_CONTENT = () => new Response(null, { status: 204 });
const problem = (status: number, body: unknown = { status }) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });
const GENERIC = "요청을 처리하지 못했습니다. 새로 고침한 뒤 다시 시도하세요";
const LINK_NOTE = "가입하면 넣은 주소로 메일을 보냅니다. 메일의 링크를 열어 비밀번호를 정하면 가입이 끝납니다.";
const PASSWORD_NOTE = "가입하면 넣은 주소로 확인 메일을 보냅니다. 메일의 링크를 열고 이 비밀번호를 넣어야 로그인할 수 있습니다.";

type Site = Record<string, unknown>;
const LINK: Site = { signup_open: true, email_verification_required: true, signup_method: "link", mail_available: true };
const PASSWORD_SITE: Site = { signup_open: true, email_verification_required: true, signup_method: "password", mail_available: true };
const OFF_MAIL: Site = { signup_open: true, email_verification_required: false, signup_method: "link", mail_available: true };
const OFF_NO_MAIL: Site = { signup_open: true, email_verification_required: false, signup_method: "link", mail_available: false };

let client: QueryClient;
function Grab() {
  client = useQueryClient();
  return null;
}

type Reply = () => Response | Promise<Response>;
/** fields 가 없으면 /api/user-fields 도 404 — 정의 읽기 실패면 항목 없이 그린다(2-G 해석 14) */
function renderSignup(site: Site | "fail", signup: Reply = NO_CONTENT, fields?: unknown[]) {
  const f = mockApi((req) => {
    const path = new URL(req.url).pathname;
    if (path === "/api/site") return site === "fail" ? json(500, { status: 500 }) : json(200, site);
    if (path === "/api/account/signup") return signup();
    if (path === "/api/user-fields" && fields) return json(200, { items: fields });
    return json(404, {});
  });
  renderWithQuery(
    <>
      <Grab />
      <Routes>
        <Route path="/signup" element={<SignupPage />} />
        <Route path="/login" element={<p>로그인 화면</p>} />
      </Routes>
    </>,
    "/signup",
  );
  return f;
}

const posts = (f: ReturnType<typeof mockApi>) => f.mock.calls.filter(([r]) => r.method === "POST");
const email = () => screen.findByLabelText("이메일");
const submit = () => screen.getByRole("button", { name: /^가입$|처리 중/ });
const settle = () => act(() => new Promise((r) => setTimeout(r, 30)));

async function fill({ withPassword = true, password = PASSWORD, again = password }: { withPassword?: boolean; password?: string; again?: string } = {}) {
  fireEvent.change(await email(), { target: { value: ADDRESS } });
  fireEvent.change(screen.getByLabelText("표시 이름"), { target: { value: NAME } });
  if (withPassword) {
    fireEvent.change(screen.getByLabelText("비밀번호"), { target: { value: password } });
    fireEvent.change(screen.getByLabelText("비밀번호 확인"), { target: { value: again } });
  }
}

describe("/signup 모양", () => {
  it("켬_link_면_칸_둘과_설명", async () => {
    renderSignup(LINK);
    await email();
    expect(screen.getByRole("heading", { level: 1, name: "회원가입" })).toHaveFocus();
    expect(screen.getByText(LINK_NOTE)).toBeInTheDocument();
    expect(screen.getByLabelText("표시 이름")).toHaveAccessibleDescription("100자 이하");
    expect(screen.queryByLabelText("비밀번호")).toBeNull();
    expect(screen.queryByLabelText("비밀번호 확인")).toBeNull();
    expect(screen.getByRole("link", { name: "로그인" })).toHaveAttribute("href", "/login");
    expect(screen.getByText("이미 계정이 있나요?")).toBeInTheDocument();
  });

  it("켬_password_면_칸_넷과_설명", async () => {
    renderSignup(PASSWORD_SITE);
    await email();
    expect(screen.getByText(PASSWORD_NOTE)).toBeInTheDocument();
    expect(screen.getByLabelText("비밀번호")).toHaveAccessibleDescription("10자 이상, 72바이트 이하(한글은 약 24자)");
    expect(screen.getByLabelText("비밀번호 확인")).toBeInTheDocument();
  });

  it.each([
    ["끔", OFF_MAIL],
    ["방식 칸 없음", { signup_open: true, email_verification_required: true }],
    ["읽기 실패", "fail"],
  ] as const)("끔이거나_값을_모르면_칸_넷_설명_없음_%s", async (_, site) => {
    renderSignup(site);
    await email();
    expect(screen.getByLabelText("비밀번호")).toBeInTheDocument();
    expect(screen.getByLabelText("비밀번호 확인")).toBeInTheDocument();
    expect(screen.queryByText(LINK_NOTE)).toBeNull();
    expect(screen.queryByText(PASSWORD_NOTE)).toBeNull();
  });

  it("닫히면_폼_대신_안내", async () => {
    renderSignup({ ...LINK, signup_open: false });
    expect(await screen.findByText("지금은 회원가입을 받지 않습니다. 계정이 필요하면 사이트 관리자에게 문의하세요.")).toBeInTheDocument();
    expect(screen.queryByLabelText("이메일")).toBeNull();
    expect(screen.queryByRole("button", { name: "가입" })).toBeNull();
  });

  it.each([
    ["비밀번호에서 링크로", PASSWORD_SITE, LINK, false, { email: ADDRESS, display_name: NAME }],
    ["링크에서 비밀번호로", LINK, PASSWORD_SITE, true, { email: ADDRESS, display_name: NAME, password: PASSWORD }],
  ] as const)("폼이_열린_사이_가입_방식이_바뀌면_칸과_검사가_함께_바뀐다_%s", async (_, from, to, withPassword, body) => {
    const site: Site = { ...from };
    const f = renderSignup(site);
    await email();
    // 창 초점에서 /api/site 를 다시 읽은 것과 같다
    Object.assign(site, to);
    await act(() => client.refetchQueries({ queryKey: ["site"] }));
    await waitFor(() => expect(screen.queryByLabelText("비밀번호") !== null).toBe(withPassword));
    await fill({ withPassword });
    await userEvent.setup().click(submit());
    await waitFor(() => expect(posts(f)).toHaveLength(1));
    expect(await posts(f)[0]![0].json()).toEqual(body);
  });

  it("칸의_autocomplete_는_username_nickname_new_password_둘", async () => {
    renderSignup(PASSWORD_SITE);
    expect(await email()).toHaveAttribute("autocomplete", "username");
    expect(screen.getByLabelText("표시 이름")).toHaveAttribute("autocomplete", "nickname");
    for (const label of ["비밀번호", "비밀번호 확인"]) {
      const input = screen.getByLabelText(label);
      expect(input).toHaveAttribute("type", "password");
      expect(input).toHaveAttribute("autocomplete", "new-password");
      expect(input).not.toHaveAttribute("maxlength");
    }
  });
});

describe("/signup 보내기·결과", () => {
  it("링크_모양이면_password_를_보내지_않는다", async () => {
    const f = renderSignup(LINK);
    await fill({ withPassword: false });
    await userEvent.setup().click(submit());
    await screen.findByRole("heading", { level: 1, name: "메일을 확인하세요" });
    expect(await posts(f)[0]![0].json()).toEqual({ email: ADDRESS, display_name: NAME });
  });

  // 6-C(FR-216): 사람은 닿지 못하는 칸(탭 순서 밖·보조기기 밖)이고, 채워 오면 본문에 실린다 — 비면 싣지 않는다(위 시험들의 본문 그대로)
  it("숨은_칸은_탭_순서와_보조기기_밖이고_채우면_website_url_로_실린다", async () => {
    const f = renderSignup(LINK);
    await fill({ withPassword: false });
    const trap = document.querySelector<HTMLInputElement>('input[name="website-url"]');
    expect(trap).not.toBeNull();
    expect(trap).toHaveAttribute("tabindex", "-1");
    expect(trap!.closest('[aria-hidden="true"]')).not.toBeNull();
    fireEvent.change(trap!, { target: { value: "http://spam.example/" } });
    await userEvent.setup().click(submit());
    await screen.findByRole("heading", { level: 1, name: "메일을 확인하세요" });
    expect(await posts(f)[0]![0].json()).toEqual({ email: ADDRESS, display_name: NAME, "website-url": "http://spam.example/" });
  });

  // 6-G(FR-216): 사이트 키가 있으면 위젯의 토큰을 싣는다. 토큰은 1회용이라 보낸 뒤마다 위젯을 새로 고친다. 칸 없는 422·502 는 서버 문구다
  it("Turnstile_이_켜지면_토큰을_싣고_보낸_뒤_새로_고치며_422_502_는_서버_문구를_보인다", async () => {
    const { widget, pass } = fakeTurnstile();
    const REJECTED = "자동 입력 방지 확인을 통과하지 못했습니다. 다시 시도하세요.";
    const UNAVAILABLE = "지금 확인할 수 없습니다. 잠시 뒤 다시 시도하세요.";
    let n = 0;
    const f = renderSignup({ ...LINK, turnstile_site_key: "0x-fake-site" }, () =>
      n++ === 0 ? problem(422, { status: 422, detail: REJECTED }) : problem(502, { status: 502, detail: UNAVAILABLE }));
    await fill({ withPassword: false });
    await waitFor(() => expect(widget.render).toHaveBeenCalledTimes(1));
    expect(widget.render.mock.calls[0]![1].sitekey).toBe("0x-fake-site");
    pass(0, "tok-1");
    const u = userEvent.setup();
    await u.click(submit());
    expect(await screen.findByRole("alert")).toHaveTextContent(REJECTED);
    expect(widget.reset).toHaveBeenCalledWith("w1");
    pass(0, "tok-2");
    await u.click(submit());
    await waitFor(() => expect(screen.getByRole("alert")).toHaveTextContent(UNAVAILABLE));
    expect(widget.reset).toHaveBeenCalledTimes(2);
    expect(await Promise.all(posts(f).map(([r]) => r.json()))).toEqual([
      { email: ADDRESS, display_name: NAME, "cf-turnstile-response": "tok-1" },
      { email: ADDRESS, display_name: NAME, "cf-turnstile-response": "tok-2" },
    ]);
  });

  it("비밀번호_모양이면_확인_칸은_빼고_password_를_보낸다", async () => {
    const f = renderSignup(PASSWORD_SITE);
    await fill();
    await userEvent.setup().click(submit());
    await screen.findByRole("heading", { level: 1, name: "메일을 확인하세요" });
    expect(await posts(f)[0]![0].json()).toEqual({ email: ADDRESS, display_name: NAME, password: PASSWORD });
  });

  it("확인_칸이_다르면_보내지_않는다", async () => {
    const f = renderSignup(PASSWORD_SITE);
    await fill({ again: PASSWORD + "x" });
    await userEvent.setup().click(submit());
    expect(await screen.findByText("비밀번호 확인이 다릅니다")).toBeInTheDocument();
    await settle();
    expect(posts(f)).toHaveLength(0);
  });

  it.each([
    ["켬 link", LINK, "메일을 확인하세요", `${ADDRESS} 로 안내 메일을 보냅니다. 메일에 적힌 다음 단계를 따르세요. 비밀번호를 정하는 링크는 30분 동안 쓸 수 있고, 시간이 지났으면 비밀번호 찾기에서 새 링크를 받을 수 있습니다. 메일이 오지 않으면 스팸함을 확인하세요.`, "비밀번호 찾기", "/password/reset"],
    ["켬 password", PASSWORD_SITE, "메일을 확인하세요", `${ADDRESS} 로 안내 메일을 보냅니다. 메일에 적힌 다음 단계를 따르세요. 메일이 오지 않으면 스팸함을 확인하세요. 로그인을 시도하면 확인 메일을 다시 보냅니다.`, "로그인", "/login"],
    ["끔 메일 있음", OFF_MAIL, "가입 신청을 받았습니다", "이미 가입된 주소라면 그 주소로 안내 메일을 보냅니다.", "로그인하세요", "/login"],
    ["끔 메일 없음", OFF_NO_MAIL, "가입 신청을 받았습니다", null, "로그인하세요", "/login"],
    ["읽지 못함", "fail", "가입 신청을 받았습니다", "비밀번호를 정하라는 메일이 왔다면 그 링크로 비밀번호를 정한 뒤 로그인하세요. 확인 메일이 왔다면 그 링크로 확인한 뒤 로그인하세요. 그런 메일이 없으면 넣은 비밀번호로 로그인하세요.", "로그인", "/login"],
  ] as const)("결과_다섯_갈래의_h1_과_본문이고_새_h1_이_초점_%s", async (_, site, h1, body, linkName, href) => {
    renderSignup(site);
    await fill({ withPassword: site !== LINK });
    await userEvent.setup().click(submit());
    const heading = await screen.findByRole("heading", { level: 1, name: h1 });
    expect(heading).toHaveFocus();
    if (body) expect(screen.getByText(body)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: linkName })).toHaveAttribute("href", href);
    expect(screen.queryByLabelText("이메일")).toBeNull();
    expect(screen.queryByRole("heading", { name: "회원가입" })).toBeNull();
  });

  it("켬_결과는_입력한_주소를_되비추고_끔_결과는_되비추지_않는다", async () => {
    for (const [site, shows] of [[LINK, true], [PASSWORD_SITE, true], [OFF_MAIL, false]] as const) {
      renderSignup(site);
      await fill({ withPassword: site !== LINK });
      await userEvent.setup().click(submit());
      await screen.findByRole("heading", { level: 1, name: /메일을 확인하세요|가입 신청을 받았습니다/ });
      expect(document.body.textContent?.includes(ADDRESS)).toBe(shows);
      document.body.innerHTML = "";
    }
  });

  it("두_번_눌러도_POST_하나", async () => {
    let answer: (r: Response) => void = () => {};
    const f = renderSignup(LINK, () => new Promise<Response>((r) => (answer = r)));
    await fill({ withPassword: false });
    fireEvent.click(submit());
    fireEvent.click(submit());
    await settle();
    expect(posts(f)).toHaveLength(1);
    expect(submit()).toHaveAttribute("aria-disabled", "true");
    expect(submit()).toHaveTextContent("처리 중…");
    await act(async () => answer(NO_CONTENT()));
    await screen.findByRole("heading", { name: "메일을 확인하세요" });
  });

  it("비밀번호가_쿼리_캐시와_변경_캐시에_없다", async () => {
    renderSignup(PASSWORD_SITE);
    await fill();
    await userEvent.setup().click(submit());
    await screen.findByRole("heading", { name: "메일을 확인하세요" });
    await settle();
    const where = JSON.stringify({
      queries: client.getQueryCache().getAll().map((q) => [q.queryKey, q.state.data]),
      mutations: client.getMutationCache().getAll().map((m) => [m.options.mutationKey, m.state.variables]),
      local: { ...localStorage },
      session: { ...sessionStorage },
    });
    expect(where).not.toContain(PASSWORD);
  });
});

describe("/signup 오류", () => {
  it("칸_없는_422_password_는_알림_초점", async () => {
    renderSignup(LINK, () => problem(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { password: "10자 이상" } }));
    await fill({ withPassword: false });
    await userEvent.setup().click(submit());
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("사이트 설정이 바뀌었습니다. 새로 고침한 뒤 다시 가입하세요.");
    await waitFor(() => expect(alert).toHaveFocus());
    expect(screen.getByLabelText("이메일")).toHaveValue(ADDRESS);
  });

  it("칸_있는_422_는_칸_오류와_초점_알림_없음", async () => {
    renderSignup(PASSWORD_SITE, () => problem(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { email: "이메일 형식이 아닙니다" } }));
    await fill();
    await userEvent.setup().click(submit());
    const error = await screen.findByText("이메일 형식이 아닙니다");
    const input = screen.getByLabelText("이메일");
    await waitFor(() => expect(input).toHaveFocus());
    expect(input).toHaveAttribute("aria-invalid", "true");
    expect(input.getAttribute("aria-describedby")).toContain(error.id);
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it.each([
    [429, "요청이 너무 많습니다. 시간을 두고 다시 시도하세요(길면 한 시간)."],
    [403, "이 사이트는 지금 회원가입을 받지 않습니다"],
    [500, GENERIC],
    ["던짐", "서버에 연결하지 못했습니다"],
  ] as const)("%s_의_알림_초점_폼_유지", async (status, text) => {
    renderSignup(PASSWORD_SITE, () =>
      status === "던짐" ? Promise.reject(new TypeError("offline")) : problem(status, { status, detail: "이 사이트는 지금 회원가입을 받지 않습니다" }),
    );
    await fill();
    await userEvent.setup().click(submit());
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent(text);
    await waitFor(() => expect(alert).toHaveFocus());
    expect(screen.getByLabelText("이메일")).toHaveValue(ADDRESS);
    expect(screen.queryByRole("heading", { name: "메일을 확인하세요" })).toBeNull();
  });
});

describe("/signup 회원 항목(2-G)", () => {
  const REGION = { key: "region", label: "지역", type: "select", required: true, options: ["서울", "부산"] };
  const region = () => screen.findByRole("combobox", { name: "지역 (필수)" });

  it("정의가_있으면_필수_고르기_칸을_그리고_고른_값을_custom_fields_로_보낸다", async () => {
    const f = renderSignup(LINK, NO_CONTENT, [REGION]);
    const select = await region();
    expect(select).toHaveAttribute("id", "cf-0");
    await fill({ withPassword: false });
    const u = userEvent.setup();
    await u.selectOptions(select, "서울");
    await u.click(submit());
    await screen.findByRole("heading", { level: 1, name: "메일을 확인하세요" });
    expect(await posts(f)[0]![0].json()).toEqual({ email: ADDRESS, display_name: NAME, custom_fields: { region: "서울" } });
  });

  it("항목_필수를_비우면_요청_0_이고_입력해_주세요", async () => {
    const f = renderSignup(PASSWORD_SITE, NO_CONTENT, [REGION]);
    const select = await region();
    await fill();
    await userEvent.setup().click(submit());
    await waitFor(() => expect(select).toHaveAccessibleDescription("입력해 주세요"));
    await settle();
    expect(posts(f)).toHaveLength(0);
  });

  it("서버_422_custom_fields_점_키는_그_칸_옆이고_초점이_간다_짝_없는_키는_회원_항목이_바뀌었습니다", async () => {
    let errors: Record<string, string> = { "custom_fields.region": "올바른 값이 아닙니다" };
    renderSignup(LINK, () => problem(422, { status: 422, detail: "입력이 올바르지 않습니다", errors }), [REGION]);
    const select = await region();
    await fill({ withPassword: false });
    const u = userEvent.setup();
    await u.selectOptions(select, "서울");
    await u.click(submit());
    await waitFor(() => expect(select).toHaveAccessibleDescription("올바른 값이 아닙니다"));
    await waitFor(() => expect(select).toHaveFocus());
    expect(screen.queryByRole("alert")).toBeNull();

    errors = { "custom_fields.gone": "알 수 없는 항목입니다" };
    await u.click(submit());
    const head = await screen.findByText("회원 항목이 바뀌었습니다. 새로 고침하세요");
    expect(head).toHaveAttribute("id", "cf-error");
    await waitFor(() => expect(head).toHaveFocus());
  });

  it("정의가_0개면_custom_fields_를_보내지_않는다", async () => {
    const f = renderSignup(LINK, NO_CONTENT, []);
    await fill({ withPassword: false });
    await userEvent.setup().click(submit());
    await screen.findByRole("heading", { level: 1, name: "메일을 확인하세요" });
    expect(Object.keys(await posts(f)[0]![0].json())).toEqual(["email", "display_name"]);
  });
});
