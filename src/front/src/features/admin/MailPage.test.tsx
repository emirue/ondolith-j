import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { REAUTH_TYPE } from "@/shared/api/useSave";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { MailPage } from "./MailPage";

afterEach(() => vi.unstubAllGlobals());

const PASSWORD = "smtp-pass-9f3a";
const REAUTH_PASSWORD = "reauth-pass-fake-2";
const VIEW = {
  base_url: "https://site.ondolith.test",
  can_manage: true,
  from: "noreply@ondolith.test",
  from_name: "온돌",
  host: "smtp.ondolith.test",
  password_set: true,
  port: 587,
  state: "configured",
  tls: "starttls",
  username: "smtp-user",
};
const problem = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });
const NO_CONTENT = () => new Response(null, { status: 204 });
const REAUTH = () => problem(403, { type: REAUTH_TYPE, status: 403, detail: "비밀번호를 다시 입력하세요" });
const STATE_TEXT = {
  configured: "설정됨",
  missing: "설정되지 않음 — 메일이 나가지 않습니다",
  unreadable: "저장된 비밀번호를 열 수 없습니다. 다시 입력하세요",
};

type Post = { path: string; body: unknown };

/** GET 은 view 를, POST 는 차례대로 replies 를 답한다(replies 가 비면 204). 보낸 본문을 모은다. */
function renderMail(view: Record<string, unknown> = VIEW, replies: (() => Response | Promise<Response>)[] = []) {
  const posts: Post[] = [];
  let gets = 0;
  const f = mockApi(async (req) => {
    const path = new URL(req.url).pathname;
    if (req.method === "GET") {
      gets++;
      return json(200, view);
    }
    posts.push({ path, body: await req.json() });
    return (replies.shift() ?? NO_CONTENT)();
  });
  renderWithQuery(
    <Routes>
      <Route path="/admin/mail" element={<MailPage />} />
    </Routes>,
    "/admin/mail",
    { notice: true },
  );
  return { f, posts, gets: () => gets };
}

const heading = () => screen.findByRole("heading", { level: 2, name: "메일 설정" });
const field = (label: string) => screen.getByLabelText(label);
const save = () => screen.getByRole("button", { name: "저장" });
const settle = () => act(() => new Promise((r) => setTimeout(r, 30)));
const mailPosts = (p: Post[]) => p.filter((x) => x.path === "/api/admin/mail");
/** dl 의 (용어, 설명) 쌍 */
const pairs = (dl: HTMLElement) => [...dl.querySelectorAll("dt")].map((dt) => [dt.textContent, dt.nextElementSibling?.textContent]);
const paste = async (u: ReturnType<typeof userEvent.setup>, label: string, value: string) => {
  await u.clear(field(label));
  if (value) {
    await u.click(field(label));
    await u.paste(value);
  }
};

describe("메일 설정 화면", () => {
  it("첫_그리기에_h2_초점_기준_주소와_설명", async () => {
    renderMail();
    const h2 = await heading();
    expect(h2).toHaveFocus();
    expect(await screen.findByText("메일 링크 기준 주소")).toBeInTheDocument();
    expect(screen.getByText("https://site.ondolith.test")).toBeInTheDocument();
    expect(screen.getByText("메일의 링크는 이 주소로 시작합니다. 바꾸려면 서버의 설정 파일(site.url)을 고치고 다시 시작하세요.")).toBeInTheDocument();
  });

  it("불러오지_못하면_안내", async () => {
    mockApi(() => json(500, { status: 500 }));
    renderWithQuery(<MailPage />, "/admin/mail", { notice: true });
    expect(await screen.findByRole("alert")).toHaveTextContent("메일 설정을 불러오지 못했습니다");
  });

  it.each(Object.entries(STATE_TEXT))("상태_문구_%s", async (state, text) => {
    renderMail({ ...VIEW, state });
    await heading();
    expect(await screen.findByText(text)).toHaveAttribute("id", "mail-state");
  });

  it("칸_순서와_autocomplete_비밀번호는_new_password_이고_GET_값으로_채우지_않는다", async () => {
    renderMail();
    await screen.findByLabelText("SMTP 호스트");
    const inputs = [...document.querySelectorAll<HTMLInputElement | HTMLSelectElement>("form input, form select")];
    expect(inputs.map((i) => i.labels?.[0]?.textContent)).toEqual([
      "SMTP 호스트",
      "포트",
      "보안 연결",
      "SMTP 사용자",
      "SMTP 비밀번호",
      "발신 주소",
      "발신 이름",
    ]);
    expect(inputs.map((i) => i.getAttribute("autocomplete"))).toEqual(["off", "off", "off", "off", "new-password", "off", "off"]);
    const [host, port, tls, user, password, from, fromName] = inputs;
    expect(port).toHaveAttribute("type", "number");
    expect(password).toHaveAttribute("type", "password");
    expect(from).toHaveAttribute("type", "email");
    expect(password).toHaveValue("");
    expect(password).not.toHaveAttribute("maxlength");
    expect(host).toHaveValue("smtp.ondolith.test");
    expect(port).toHaveValue(587);
    expect(user).toHaveValue("smtp-user");
    expect(from).toHaveValue("noreply@ondolith.test");
    expect(fromName).toHaveValue("온돌");
    expect(tls).toHaveValue("starttls");
    expect(within(tls as HTMLSelectElement).getAllByRole("option").map((o) => [o.textContent, (o as HTMLOptionElement).value])).toEqual([
      ["STARTTLS(권장)", "starttls"],
      ["TLS", "tls"],
      ["암호화 안 함", "none"],
    ]);
  });

  it("포트_보안_연결_사용자_비밀번호의_설명이_접근_가능한_설명에_든다", async () => {
    renderMail();
    await screen.findByLabelText("포트");
    expect(field("포트")).toHaveAccessibleDescription("STARTTLS 는 보통 587, TLS 는 465");
    expect(field("보안 연결")).toHaveAccessibleDescription("암호화 안 함은 같은 서버 안의 릴레이에만 쓰세요. SMTP 비밀번호와 메일의 링크가 평문으로 갑니다.");
    expect(field("SMTP 사용자")).toHaveAccessibleDescription("인증 없는 릴레이면 비워 두세요. 비우고 저장하면 저장된 비밀번호도 지웁니다.");
    expect(field("SMTP 비밀번호")).toHaveAccessibleDescription(
      "비워 두면 저장된 비밀번호를 그대로 둡니다. 호스트·포트·보안 연결·사용자를 바꾸면 다시 넣어야 합니다. 저장된 비밀번호는 다시 보이지 않습니다.",
    );
  });

  it("unreadable_이면_상태_문장이_비밀번호_칸의_설명에_든다", async () => {
    renderMail({ ...VIEW, state: "unreadable" });
    await screen.findByLabelText("SMTP 비밀번호");
    expect(field("SMTP 비밀번호")).toHaveAccessibleDescription(expect.stringContaining(STATE_TEXT.unreadable));
    expect(field("포트")).not.toHaveAccessibleDescription(expect.stringContaining(STATE_TEXT.unreadable));
  });

  it("can_manage_가_거짓이면_폼과_단추_대신_읽기_전용_목록과_안내", async () => {
    renderMail({ ...VIEW, can_manage: false, username: "", port: null, from_name: "", tls: "none" });
    await heading();
    expect(await screen.findByText("https://site.ondolith.test")).toBeInTheDocument();
    expect(screen.queryAllByRole("textbox")).toHaveLength(0);
    expect(screen.queryByRole("combobox")).toBeNull();
    expect(screen.queryByRole("button", { name: "저장" })).toBeNull();
    expect(screen.getByText("저장과 시험 발송은 「관리자」 역할만 할 수 있습니다.")).toBeInTheDocument();
    expect(pairs(screen.getByLabelText("저장된 값"))).toEqual([
      ["SMTP 호스트", "smtp.ondolith.test"],
      ["포트", "없음"],
      ["보안 연결", "암호화 안 함"],
      ["SMTP 사용자", "없음"],
      ["SMTP 비밀번호", "설정됨"],
      ["발신 주소", "noreply@ondolith.test"],
      ["발신 이름", "없음"],
    ]);
  });

  it("읽기_전용_목록의_비밀번호는_없으면_설정되지_않음", async () => {
    renderMail({ ...VIEW, can_manage: false, password_set: false, tls: "tls" });
    const values = Object.fromEntries(pairs(await screen.findByLabelText("저장된 값")));
    expect(values["SMTP 비밀번호"]).toBe("설정되지 않음");
    expect(values["보안 연결"]).toBe("TLS");
  });

  it("저장은_두_번_눌러도_POST_하나이고_본문은_일곱_칸_포트는_수_빈_포트는_null", async () => {
    let answer: (r: Response) => void = () => {};
    const { posts } = renderMail(VIEW, [() => new Promise<Response>((r) => (answer = r))]);
    await screen.findByLabelText("SMTP 호스트");
    const u = userEvent.setup();
    await paste(u, "SMTP 비밀번호", PASSWORD);
    fireEvent.click(save());
    fireEvent.click(save());
    await settle();
    expect(mailPosts(posts)).toHaveLength(1);
    expect(mailPosts(posts)[0]!.body).toEqual({
      host: "smtp.ondolith.test",
      port: 587,
      tls: "starttls",
      username: "smtp-user",
      password: PASSWORD,
      from: "noreply@ondolith.test",
      from_name: "온돌",
    });
    await act(async () => answer(NO_CONTENT()));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("메일 설정을 저장했습니다"));

    await paste(u, "포트", "");
    await u.click(save());
    await waitFor(() => expect(mailPosts(posts)).toHaveLength(2));
    expect(mailPosts(posts)[1]!.body).toMatchObject({ port: null, password: "" });
  });

  it("성공하면_메일_설정을_저장했습니다_알림과_다시_읽기_비밀번호_칸은_비운다", async () => {
    const { gets } = renderMail();
    await screen.findByLabelText("SMTP 호스트");
    expect(gets()).toBe(1);
    const u = userEvent.setup();
    await paste(u, "SMTP 비밀번호", PASSWORD);
    await u.click(save());
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("메일 설정을 저장했습니다"));
    await waitFor(() => expect(gets()).toBe(2));
    expect(field("SMTP 비밀번호")).toHaveValue("");
  });

  it("Enter_로_제출된다", async () => {
    const { posts } = renderMail();
    await screen.findByLabelText("SMTP 호스트");
    await userEvent.setup().type(field("SMTP 호스트"), "{Enter}");
    await waitFor(() => expect(mailPosts(posts)).toHaveLength(1));
    expect(screen.queryByRole("alertdialog")).toBeNull();
  });

  it("재인증_403_이면_대화상자_비밀번호_뒤_원_요청을_한_번_더_보낸다", async () => {
    const { posts } = renderMail(VIEW, [REAUTH, NO_CONTENT, NO_CONTENT].map((r) => () => r()));
    await screen.findByLabelText("SMTP 호스트");
    const u = userEvent.setup();
    await u.click(save());
    const dialog = await screen.findByRole("alertdialog", { name: "메일 설정을 저장할까요?" });
    expect(within(dialog).getByText("관리자 비밀번호를 다시 확인한 뒤 저장합니다")).toBeInTheDocument();
    await u.type(within(dialog).getByLabelText("관리자 비밀번호 재확인"), `${REAUTH_PASSWORD}{Enter}`);
    await waitFor(() => expect(posts.map((p) => p.path)).toEqual(["/api/admin/mail", "/api/admin/reauth", "/api/admin/mail"]));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("메일 설정을 저장했습니다"));
    expect(screen.queryByRole("alertdialog")).toBeNull();
  });

  it("재인증_뒤_422_이면_대화상자가_닫히고_초점은_오류_칸에_남는다", async () => {
    const message = "호스트·포트·보안 연결·SMTP 사용자를 바꾸면 비밀번호를 다시 입력하세요";
    renderMail(VIEW, [REAUTH, NO_CONTENT, () => problem(422, { status: 422, errors: { password: message } })].map((r) => () => r()));
    await screen.findByLabelText("SMTP 호스트");
    const u = userEvent.setup();
    await u.click(save());
    const dialog = await screen.findByRole("alertdialog");
    await u.type(within(dialog).getByLabelText("관리자 비밀번호 재확인"), `${REAUTH_PASSWORD}{Enter}`);
    await screen.findByText(message);
    await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
    // Radix 는 닫힌 뒤 setTimeout 으로 연 단추에 초점을 돌린다 — 그 뒤에도 오류 칸이어야 한다
    await settle();
    expect(field("SMTP 비밀번호")).toHaveFocus();
  });

  it("422_errors_password_는_비밀번호_칸_오류와_초점_alert_없음", async () => {
    const message = "호스트·포트·보안 연결·SMTP 사용자를 바꾸면 비밀번호를 다시 입력하세요";
    renderMail(VIEW, [() => problem(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { password: message } })]);
    await screen.findByLabelText("SMTP 호스트");
    await userEvent.setup().click(save());
    const error = await screen.findByText(message);
    const password = field("SMTP 비밀번호");
    await waitFor(() => expect(password).toHaveFocus());
    expect(password).toHaveAttribute("aria-invalid", "true");
    expect(password.getAttribute("aria-describedby")).toContain(error.id);
    expect(password).toHaveAccessibleDescription(expect.stringContaining(message));
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("발신_주소가_이메일이_아니면_요청_0_칸_오류는_이메일_형식이_아닙니다", async () => {
    const { posts } = renderMail();
    await screen.findByLabelText("발신 주소");
    const u = userEvent.setup();
    await paste(u, "발신 주소", "not-an-email");
    await u.click(save());
    const error = await screen.findByText("이메일 형식이 아닙니다");
    expect(field("발신 주소")).toHaveAttribute("aria-invalid", "true");
    expect(field("발신 주소").getAttribute("aria-describedby")).toContain(error.id);
    await settle();
    expect(posts).toHaveLength(0);
  });

  it("발신_주소가_비어_있으면_검사를_통과한다", async () => {
    const { posts } = renderMail();
    await screen.findByLabelText("발신 주소");
    const u = userEvent.setup();
    await paste(u, "발신 주소", "");
    await u.click(save());
    await waitFor(() => expect(mailPosts(posts)).toHaveLength(1));
    expect(mailPosts(posts)[0]!.body).toMatchObject({ from: "" });
  });

  it("403_detail_은_알림", async () => {
    const detail = "저장과 시험 발송은 「관리자」 역할만 할 수 있습니다.";
    renderMail(VIEW, [() => problem(403, { status: 403, detail })]);
    await screen.findByLabelText("SMTP 호스트");
    await userEvent.setup().click(save());
    expect(await screen.findByRole("alert")).toHaveTextContent(detail);
    expect(screen.queryByRole("alertdialog")).toBeNull();
  });
});
