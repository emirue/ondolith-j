import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { REAUTH_TYPE } from "@/shared/api/useSave";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { useSite } from "@/features/home/useSite";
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
  missing: "설정되지 않음 — 회원가입·비밀번호 찾기 메일이 나가지 않습니다",
  unreadable: "저장된 비밀번호를 열 수 없습니다. 다시 입력하세요",
};

type Post = { path: string; body: unknown };

/** 같은 탭의 다른 화면이 ["site"] 를 보고 있는 꼴 — 저장 뒤 다시 읽는지 본다. */
function SiteProbe() {
  useSite();
  return null;
}

/** GET 은 view 를, POST 는 차례대로 replies 를 답한다(replies 가 비면 204). 보낸 본문을 모은다. /api/me 는 email 이 있을 때만 로그인 상태이고 gets 에 세지 않는다. */
function renderMail(view: Record<string, unknown> = VIEW, replies: (() => Response | Promise<Response>)[] = [], email?: string) {
  const posts: Post[] = [];
  let gets = 0;
  let siteGets = 0;
  const f = mockApi(async (req) => {
    const path = new URL(req.url).pathname;
    if (path === "/api/site") {
      siteGets++;
      return json(200, { mail_available: true });
    }
    if (path === "/api/me") return email ? json(200, { user: { id: "u1", email, role: "superuser" }, can: {} }) : json(401, {});
    if (req.method === "GET") {
      gets++;
      return json(200, view);
    }
    posts.push({ path, body: await req.json() });
    return (replies.shift() ?? NO_CONTENT)();
  });
  renderWithQuery(
    <>
      <SiteProbe />
      <Routes>
        <Route path="/admin/mail" element={<MailPage />} />
      </Routes>
    </>,
    "/admin/mail",
    { notice: true },
  );
  return { f, posts, gets: () => gets, siteGets: () => siteGets };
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

  it("저장하면_site_도_다시_읽는다", async () => {
    const { siteGets } = renderMail();
    await screen.findByLabelText("SMTP 호스트");
    await waitFor(() => expect(siteGets()).toBe(1));
    await userEvent.setup().click(save());
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("메일 설정을 저장했습니다"));
    await waitFor(() => expect(siteGets()).toBe(2));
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

  it("발신_주소_앞뒤의_NBSP_전각_공백은_칸_오류_없이_빼고_보낸다", async () => {
    const { posts } = renderMail();
    await screen.findByLabelText("발신 주소");
    const u = userEvent.setup();
    await paste(u, "발신 주소", "\u00A0noreply@ondolith.test\u3000");
    await u.click(save());
    await waitFor(() => expect(mailPosts(posts)).toHaveLength(1));
    expect(mailPosts(posts)[0]!.body).toMatchObject({ from: "noreply@ondolith.test" });
  });

  it("발신_주소가_NBSP_뿐이면_빈_값으로_통과한다", async () => {
    const { posts } = renderMail();
    await screen.findByLabelText("발신 주소");
    const u = userEvent.setup();
    await paste(u, "발신 주소", "\u00A0\u3000");
    await u.click(save());
    await waitFor(() => expect(mailPosts(posts)).toHaveLength(1));
    expect(mailPosts(posts)[0]!.body).toMatchObject({ from: "" });
  });

  it("발신_주소_255자는_254자_이하_오류", async () => {
    const { posts } = renderMail();
    await screen.findByLabelText("발신 주소");
    const u = userEvent.setup();
    await paste(u, "발신 주소", "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(48) + ".ondolith.test");
    await u.click(save());
    expect(await screen.findByText("254자 이하")).toBeInTheDocument();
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

const ADMIN = "admin@ondolith.test";
const TEST = "/api/admin/mail/test";
const SENT = () => json(200, { sent: true, category: null, code: null });
const testPosts = (p: Post[]) => p.filter((x) => x.path === TEST);
const zone = () => screen.findByRole("region", { name: "시험 메일 보내기" });
const send = () => screen.getByRole("button", { name: "시험 메일 보내기" });
const SENT_TEXT = "시험 메일을 보냈습니다. 메일함을 확인하세요.";
const PROGRESS_TEXT = "보내는 중입니다. 서버가 답하지 않으면 시한이 지난 뒤 실패로 알려 드립니다.";

describe("시험 발송 구역", () => {
  it("시험_구역_설명은_로그인한_관리자_주소와_한_시간_다섯_번", async () => {
    renderMail(VIEW, [], ADMIN);
    const region = await zone();
    expect(within(region).getByRole("heading", { level: 3, name: "시험 메일 보내기" })).toBeInTheDocument();
    expect(within(region).getByText(`로그인한 관리자의 주소(${ADMIN})로만 보냅니다. 한 시간에 다섯 번까지 보낼 수 있습니다. 저장한 설정으로 보냅니다.`)).toBeInTheDocument();
    const subject = within(region).getByLabelText("제목");
    expect(subject).toHaveAccessibleDescription("비우면 「메일 설정 시험」");
    expect(subject).toHaveAttribute("autocomplete", "off");
    const body = within(region).getByLabelText("내용");
    expect(body.tagName).toBe("TEXTAREA");
    expect(body).toHaveAttribute("autocomplete", "off");
    // 폼은 설정 폼의 형제다 — 중첩 금지
    expect(document.querySelectorAll("form")).toHaveLength(2);
    expect(document.querySelector("form form")).toBeNull();
    expect(region.closest("form")).toBeNull();
  });

  it("configured_가_아니면_단추_대신_안내", async () => {
    const { posts } = renderMail({ ...VIEW, state: "missing" }, [], ADMIN);
    const region = await zone();
    expect(within(region).getByText("설정을 저장한 뒤 시험할 수 있습니다.")).toBeInTheDocument();
    expect(within(region).queryByRole("button")).toBeNull();
    await userEvent.setup().type(within(region).getByLabelText("제목"), "{Enter}");
    await settle();
    expect(posts).toHaveLength(0);
  });

  it("보내는_동안_단추는_보내는_중_aria_disabled_이고_구역_status_에_진행_문구_두_번_눌러도_POST_하나", async () => {
    let answer: (r: Response) => void = () => {};
    const { posts } = renderMail(VIEW, [() => new Promise<Response>((r) => (answer = r))], ADMIN);
    const region = await zone();
    // 보내기 전에도 status 요소가 이미 있다(WCAG 4.1.3)
    const status = within(region).getByRole("status");
    expect(status).toHaveTextContent("");
    expect(send()).not.toHaveAttribute("aria-disabled");
    fireEvent.click(send());
    fireEvent.click(within(region).getByRole("button"));
    await settle();
    expect(testPosts(posts)).toHaveLength(1);
    const busy = within(region).getByRole("button", { name: "보내는 중…" });
    expect(busy).toHaveAttribute("aria-disabled", "true");
    expect(busy).not.toBeDisabled();
    expect(within(region).getByRole("status")).toBe(status);
    expect(status).toHaveTextContent(PROGRESS_TEXT);
    await act(async () => answer(SENT()));
    await waitFor(() => expect(status).toHaveTextContent(SENT_TEXT));
    expect(within(region).getByRole("status")).toBe(status);
    expect(send()).not.toHaveAttribute("aria-disabled");
  });

  it("성공은_구역_status_의_보냈습니다_전역_알림과_alert_없음", async () => {
    renderMail(VIEW, [SENT], ADMIN);
    const region = await zone();
    await userEvent.setup().click(send());
    await waitFor(() => expect(within(region).getByRole("status")).toHaveTextContent(SENT_TEXT));
    expect(screen.getAllByRole("status").filter((s) => s.textContent === SENT_TEXT)).toHaveLength(1);
    expect(screen.getByTestId("notice")).toHaveTextContent("");
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("실패_200_은_alert_분류_문구와_코드_성공_알림_없음", async () => {
    renderMail(
      VIEW,
      [
        () => json(200, { sent: false, category: "rejected", code: "550" }),
        () => json(200, { sent: false, category: "refused", code: null }),
        () => json(200, { sent: false, category: "새로운_분류", code: null }),
        SENT,
      ],
      ADMIN,
    );
    const region = await zone();
    const u = userEvent.setup();
    const status = within(region).getByRole("status");
    await u.click(send());
    const alert = await screen.findByRole("alert");
    expect(alert.textContent).toBe("보내지 못했습니다: 메일 서버가 이 메일을 받지 않았습니다. 이 서버에서 발신 주소를 쓸 수 있는지 확인하세요 (SMTP 응답 550)");
    expect(status).toHaveTextContent("");
    expect(screen.getByTestId("notice")).toHaveTextContent("");
    await u.click(send());
    await waitFor(() => expect(screen.getByRole("alert").textContent).toBe("보내지 못했습니다: 서버에 접속하지 못했습니다. 호스트와 포트를 확인하세요"));
    await u.click(send());
    await waitFor(() => expect(screen.getByRole("alert").textContent).toBe("보내지 못했습니다: 원인을 알 수 없습니다"));
    // 새 시도는 앞 결과를 지운다
    await u.click(send());
    await waitFor(() => expect(status).toHaveTextContent(SENT_TEXT));
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("429_는_alert_한_시간에_다섯_번", async () => {
    renderMail(VIEW, [() => problem(429, { status: 429 })], ADMIN);
    await zone();
    await userEvent.setup().click(send());
    expect((await screen.findByRole("alert")).textContent).toBe("시험 메일은 한 시간에 다섯 번까지 보낼 수 있습니다. 나중에 다시 시도하세요.");
  });

  it("422_는_칸_오류와_초점_alert_없음", async () => {
    renderMail(VIEW, [() => problem(422, { status: 422, errors: { subject: "200자 이하", body: "5000자 이하" } })], ADMIN);
    const region = await zone();
    await userEvent.setup().click(send());
    const [subjectError, bodyError] = [await screen.findByText("200자 이하"), await screen.findByText("5000자 이하")];
    const subject = within(region).getByLabelText("제목");
    const body = within(region).getByLabelText("내용");
    await waitFor(() => expect(subject).toHaveFocus());
    for (const [input, error] of [[subject, subjectError], [body, bodyError]] as const) {
      expect(input).toHaveAttribute("aria-invalid", "true");
      expect(input.getAttribute("aria-describedby")).toContain(error.id);
    }
    expect(screen.queryByRole("alert")).toBeNull();
    expect(within(region).getByRole("status")).toHaveTextContent("");
  });

  it("본문은_subject_와_body_뿐", async () => {
    const { posts } = renderMail(VIEW, [], ADMIN);
    const region = await zone();
    const u = userEvent.setup();
    await u.click(within(region).getByLabelText("제목"));
    await u.paste("E2E 시험");
    await u.click(within(region).getByLabelText("내용"));
    await u.paste("줄 하나\n줄 둘");
    await u.click(send());
    await waitFor(() => expect(testPosts(posts)).toHaveLength(1));
    expect(testPosts(posts)[0]!.body).toEqual({ subject: "E2E 시험", body: "줄 하나\n줄 둘" });
    await settle();
    await u.clear(within(region).getByLabelText("제목"));
    await u.clear(within(region).getByLabelText("내용"));
    await u.click(send());
    await waitFor(() => expect(testPosts(posts)).toHaveLength(2));
    expect(testPosts(posts)[1]!.body).toEqual({ subject: "", body: "" });
  });

  it.each([
    ["401", () => problem(401, { status: 401 }), "로그인이 끝났습니다"],
    ["403", () => problem(403, { status: 403, detail: "저장과 시험 발송은 「관리자」 역할만 할 수 있습니다." }), "저장과 시험 발송은 「관리자」 역할만 할 수 있습니다."],
    ["409", () => problem(409, { status: 409, detail: "메일 설정이 없습니다. 설정을 저장한 뒤 시험하세요." }), "메일 설정이 없습니다. 설정을 저장한 뒤 시험하세요."],
    ["500", () => problem(500, { status: 500, detail: "서버 문장 SMTP smtp.ondolith.test" }), "시험 메일을 보내지 못했습니다"],
    ["연결 실패", () => Promise.reject(new Error("offline")) as unknown as Response, "서버에 연결하지 못했습니다"],
  ])("실패_상태_%s", async (_name, reply, message) => {
    renderMail(VIEW, [reply], ADMIN);
    await zone();
    await userEvent.setup().click(send());
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent(message);
    if (_name === "401") {
      expect(within(alert).getByRole("link", { name: "다시 로그인" })).toHaveAttribute("href", "/login?next=%2Fadmin%2Fmail");
    } else {
      expect(within(alert).queryByRole("link")).toBeNull();
    }
    expect(alert.textContent).not.toContain("smtp.ondolith.test");
  });
});
