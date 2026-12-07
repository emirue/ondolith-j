import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { REAUTH_TYPE } from "@/shared/api/useSave";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { SettingsPage } from "./SettingsPage";

afterEach(() => vi.unstubAllGlobals());

/** /api/me·/api/site 는 고정, 저장 요청에는 save 가 답한다. */
function renderSettings(save: () => Response | Promise<Response>, canUpdate = true, site: Record<string, unknown> = { name: "옛 이름", type: "cms" }) {
  const f = mockApi((req) => {
    if (req.url.endsWith("/api/me")) {
      return json(200, { user: { id: "u1", email: "op@ondolith.test", role: "operator" }, can: { "admin.access": true, "settings.update": canUpdate } });
    }
    if (req.url.endsWith("/api/site")) return json(200, site);
    if (req.url.endsWith("/api/admin/reauth")) return new Response(null, { status: 204 });
    return save();
  });
  renderWithQuery(
    <Routes>
      <Route path="/admin/settings" element={<SettingsPage />} />
    </Routes>,
    "/admin/settings",
    { notice: true },
  );
  return f;
}

const saves = (f: ReturnType<typeof mockApi>) => f.mock.calls.filter(([req]) => req.url.endsWith("/api/admin/settings"));

async function submit(name: string) {
  const u = userEvent.setup();
  const input = await screen.findByLabelText("사이트 이름");
  await u.clear(input);
  if (name) await u.type(input, name);
  await u.click(screen.getByRole("button", { name: "저장" }));
  return input;
}

describe("사이트 설정", () => {
  it("처음 값은 /api/site 의 이름", async () => {
    renderSettings(() => new Response(null, { status: 204 }));
    expect(await screen.findByLabelText("사이트 이름")).toHaveValue("옛 이름");
  });

  it("204 → 알림 칸에 「사이트 설정을 저장했습니다」, 보낸 값은 앞뒤를 뺀 값", async () => {
    const f = renderSettings(() => new Response(null, { status: 204 }));
    await submit(" 새 이름 ");
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("사이트 설정을 저장했습니다"));
    expect(await saves(f)[0]![0].json()).toEqual({ name: "새 이름", email_verification_required: true, signup_method: "link", signup_closed: false });
    // 성공 뒤 site 쿼리를 무효화해 다시 읽는다(머리글·홈의 이름)
    await waitFor(() => expect(f.mock.calls.filter(([req]) => req.url.endsWith("/api/site"))).toHaveLength(2));
  });

  it("저장 뒤 /api/site 를 다시 읽지 못해도 폼과 입력값이 남는다", async () => {
    let siteCalls = 0;
    mockApi((req) => {
      if (req.url.endsWith("/api/me")) return json(200, { user: { id: "u1", email: "op@ondolith.test", role: "operator" }, can: { "settings.update": true } });
      if (req.url.endsWith("/api/site")) return ++siteCalls === 1 ? json(200, { name: "옛 이름", type: "cms" }) : json(500, {});
      return new Response(null, { status: 204 });
    });
    renderWithQuery(<Routes><Route path="/admin/settings" element={<SettingsPage />} /></Routes>, "/admin/settings", { notice: true });
    await submit("새 이름");
    await waitFor(() => expect(siteCalls).toBe(2));
    await new Promise((r) => setTimeout(r, 0));
    expect(screen.getByLabelText("사이트 이름")).toHaveValue("새 이름");
  });

  it("422 errors.name → 칸 옆 메시지, 알림 칸은 빈 칸", async () => {
    renderSettings(() => json(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { name: "100자 이하" } }));
    await submit("새 이름");
    expect(await screen.findByText("100자 이하")).toHaveAttribute("id", "name-error");
    expect(screen.getByLabelText("사이트 이름")).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByTestId("notice")).toBeEmptyDOMElement();
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("401 → 「로그인이 끝났습니다」와 지금 주소로 돌아오는 링크, 입력값은 그대로", async () => {
    renderSettings(() => json(401, { status: 401, detail: "로그인이 필요합니다" }));
    const input = await submit("새 이름");
    expect(await screen.findByRole("alert")).toHaveTextContent("로그인이 끝났습니다");
    expect(screen.getByRole("link", { name: "다시 로그인" })).toHaveAttribute("href", "/login?next=%2Fadmin%2Fsettings");
    expect(input).toHaveValue("새 이름");
  });

  it("403 → 「권한이 없습니다」", async () => {
    renderSettings(() => json(403, { status: 403, detail: "권한이 없습니다" }));
    await submit("새 이름");
    expect(await screen.findByRole("alert")).toHaveTextContent("권한이 없습니다");
  });

  it("429 → 「잠시 뒤 다시 시도하세요」", async () => {
    renderSettings(() => json(429, { status: 429, detail: "요청이 너무 많습니다" }));
    await submit("새 이름");
    expect(await screen.findByRole("alert")).toHaveTextContent("잠시 뒤 다시 시도하세요");
  });

  it("필수 칸이 빈 제출은 보내지 않고 잠그지도 않는다 — 값을 넣으면 보낸다", async () => {
    const f = renderSettings(() => new Response(null, { status: 204 }));
    await submit("​");
    expect(await screen.findByText("필수입니다")).toBeInTheDocument();
    expect(saves(f)).toHaveLength(0);
    await submit("새 이름");
    await waitFor(() => expect(saves(f)).toHaveLength(1));
  });

  it("can['settings.update'] 가 false 면 폼 대신 「권한이 없습니다」", async () => {
    renderSettings(() => new Response(null, { status: 204 }), false);
    expect(await screen.findByText("권한이 없습니다")).toBeInTheDocument();
    expect(screen.queryByLabelText("사이트 이름")).toBeNull();
    expect(screen.getByRole("heading", { name: "사이트 설정" })).toBeInTheDocument();
  });

  it("/api/me 가 실패하면 「권한이 없습니다」가 아니라 「사이트 설정을 불러오지 못했습니다」(M-10)", async () => {
    mockApi((req) => (req.url.endsWith("/api/me") ? json(500, {}) : json(200, { name: "옛 이름", type: "cms" })));
    renderWithQuery(<Routes><Route path="/admin/settings" element={<SettingsPage />} /></Routes>, "/admin/settings", { notice: true });
    expect(await screen.findByRole("alert")).toHaveTextContent("사이트 설정을 불러오지 못했습니다");
    expect(screen.queryByText("권한이 없습니다")).toBeNull();
    expect(screen.queryByLabelText("사이트 이름")).toBeNull();
  });

  describe("1-E3 칸 셋", () => {
    const ON = { name: "옛 이름", type: "cms", email_verification_required: true, signup_method: "link", signup_closed: false, signup_open: true, mail_available: true };
    const OFF = { ...ON, email_verification_required: false };
    const verify = () => screen.findByLabelText("이메일 인증 필수");
    const closed = () => screen.getByLabelText("회원가입 받지 않음");
    const reauthBody = { type: REAUTH_TYPE, status: 403, detail: "비밀번호를 다시 입력하세요" };
    const problem = (status: number, body: unknown) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });
    const NO_CONTENT = () => new Response(null, { status: 204 });

    it("처음_값은_site_의_원래_값이고_없으면_켬_링크_받음", async () => {
      renderSettings(NO_CONTENT, true, { name: "옛 이름" });
      expect(await verify()).toBeChecked();
      expect(screen.getByLabelText("메일 링크로 비밀번호 정하기")).toBeChecked();
      expect(screen.getByLabelText("가입 폼에서 비밀번호 받기")).not.toBeChecked();
      expect(closed()).not.toBeChecked();
    });

    it("끔이면_방식_라디오를_고를_수_없다", async () => {
      renderSettings(NO_CONTENT, true, OFF);
      expect(await verify()).not.toBeChecked();
      expect(screen.getByLabelText("메일 링크로 비밀번호 정하기")).toBeDisabled();
      expect(screen.getByLabelText("가입 폼에서 비밀번호 받기")).toBeDisabled();
      await userEvent.setup().click(await verify());
      expect(screen.getByLabelText("가입 폼에서 비밀번호 받기")).toBeEnabled();
    });

    it("회원가입_받지_않음_값은_signup_closed_로_읽는다", async () => {
      renderSettings(NO_CONTENT, true, { ...ON, signup_open: false, signup_closed: false, mail_available: false });
      await verify();
      expect(closed()).not.toBeChecked(); // signup_open(계산값)이 거짓이어도 원래 값을 쓴다
      expect(closed()).toHaveAccessibleDescription("켜면 가입 화면과 머리글·로그인 화면의 「회원가입」 링크가 사라집니다. 계정은 관리자가 「새 사용자」로 만듭니다.");
    });

    it("signup_closed_가_참이면_체크", async () => {
      renderSettings(NO_CONTENT, true, { ...ON, signup_open: false, signup_closed: true });
      await verify();
      expect(closed()).toBeChecked();
    });

    it("켬_끔_설명_끌_때_켤_때_경고_방식_설명_메일_없음_경고가_칸의_접근_가능한_설명에_든다", async () => {
      const u = userEvent.setup();
      renderSettings(NO_CONTENT, true, ON);
      const box = await verify();
      expect(box).toHaveAccessibleDescription("켜면 가입한 사람은 메일로 주소를 확인해야 처음 로그인할 수 있습니다.");
      const method = screen.getByRole("group", { name: "가입 방식" });
      expect(method).toHaveAccessibleDescription("가입한 사람은 메일의 링크를 열어 비밀번호를 정하면 가입이 끝납니다.");
      await u.click(screen.getByLabelText("가입 폼에서 비밀번호 받기"));
      expect(method).toHaveAccessibleDescription("가입한 사람은 메일의 링크를 열고 그 비밀번호를 넣어야 로그인할 수 있습니다.");
      await u.click(box); // 끌 때
      expect(box).toHaveAccessibleDescription(/꺼져 있으면 가입 폼에서 바로 비밀번호를 정하고, 이메일 주소가 그 사람의 것인지 확인하지 않습니다\. 그동안 가입한 계정은 관리자 상세에 「이메일을 확인하지 않은 계정」으로 보입니다\./);
      expect(box).toHaveAccessibleDescription(/끄면 이메일을 확인하지 않은 계정\(확인을 기다리던 가입 포함\)이 곧바로 로그인할 수 있습니다\. 저장할 때 비밀번호를 다시 묻습니다\./);
      expect(box).not.toHaveAccessibleDescription(/켜면 이메일을 확인하지 않은 계정은 로그아웃/);
      await u.click(box); // 도로 켜면 저장된 값과 같다 — 경고 없음
      expect(box).toHaveAccessibleDescription("켜면 가입한 사람은 메일로 주소를 확인해야 처음 로그인할 수 있습니다.");
    });

    it("켤_때_경고와_메일_없음_경고", async () => {
      const u = userEvent.setup();
      renderSettings(NO_CONTENT, true, { ...OFF, mail_available: false });
      const box = await verify();
      expect(box).not.toHaveAccessibleDescription(/메일 설정이 없어/);
      await u.click(box);
      expect(box).toHaveAccessibleDescription(/켜면 이메일을 확인하지 않은 계정은 로그아웃되고, 확인을 마칠 때까지 로그인할 수 없습니다\./);
      expect(box).toHaveAccessibleDescription(/메일 설정이 없어 지금은 회원가입을 받지 않습니다\. 이메일을 확인하지 않은 계정은 메일을 설정할 때까지 로그인할 수 없습니다\. 관리자 메뉴 「메일 설정」에서 설정하거나 이 칸을 끄세요\./);
    });

    it("저장_본문은_칸_넷이고_site_를_다시_읽는다", async () => {
      const u = userEvent.setup();
      const f = renderSettings(NO_CONTENT, true, ON);
      await verify();
      await u.click(screen.getByLabelText("가입 폼에서 비밀번호 받기"));
      await u.click(closed());
      await u.click(screen.getByRole("button", { name: "저장" }));
      await waitFor(() => expect(saves(f)).toHaveLength(1));
      expect(await saves(f)[0]![0].json()).toEqual({ name: "옛 이름", email_verification_required: true, signup_method: "password", signup_closed: true });
      await waitFor(() => expect(f.mock.calls.filter(([req]) => req.url.endsWith("/api/site"))).toHaveLength(2));
      expect(screen.getByTestId("notice")).toHaveTextContent("사이트 설정을 저장했습니다");
    });

    it("끄는_저장의_재인증_403_이면_대화상자가_열리고_비밀번호_뒤에_원_요청을_다시_보낸다", async () => {
      const u = userEvent.setup();
      let calls = 0;
      const f = renderSettings(() => (++calls === 1 ? problem(403, reauthBody) : NO_CONTENT()), true, ON);
      await u.click(await verify());
      await u.click(screen.getByRole("button", { name: "저장" }));
      const dialog = await screen.findByRole("alertdialog", { name: "사이트 설정을 저장할까요?" });
      expect(dialog).toHaveAccessibleDescription("이메일 인증을 끄려면 비밀번호를 다시 확인합니다");
      await u.type(screen.getByLabelText("관리자 비밀번호 재확인"), "reauth-pass-fake-4");
      await u.click(screen.getByRole("button", { name: "확인" }));
      await waitFor(() => expect(saves(f)).toHaveLength(2));
      expect(await saves(f)[1]![0].json()).toMatchObject({ email_verification_required: false });
      await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
    });

    it("재인증이_필요_없으면_대화상자_없이_바로_저장", async () => {
      const f = renderSettings(NO_CONTENT, true, ON);
      await verify();
      await userEvent.setup().click(screen.getByRole("button", { name: "저장" }));
      await waitFor(() => expect(saves(f)).toHaveLength(1));
      expect(screen.queryByRole("alertdialog")).toBeNull();
    });

    it("켜는_저장의_409_는_서버_detail_이고_알림은_하나뿐", async () => {
      const detail = "이 계정의 이메일 확인이 끝나지 않아 이메일 인증을 켤 수 없습니다. 비밀번호 찾기로 먼저 확인하세요.";
      renderSettings(() => problem(409, { status: 409, detail }), true, OFF);
      const u = userEvent.setup();
      await u.click(await verify());
      await u.click(screen.getByRole("button", { name: "저장" }));
      const alerts = await screen.findAllByRole("alert");
      expect(alerts).toHaveLength(1); // R-4: 기존 SaveAlert 를 지웠다 — ConfirmButton 의 것만
      expect(alerts[0]).toHaveTextContent(detail);
    });

    it("422_errors_signup_method_는_방식_옆에_보인다", async () => {
      renderSettings(() => json(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { signup_method: "link 또는 password 여야 합니다" } }), true, ON);
      await userEvent.setup().click(await screen.findByRole("button", { name: "저장" }));
      expect(await screen.findByText("link 또는 password 여야 합니다")).toBeInTheDocument();
      expect(screen.queryByRole("alert")).toBeNull();
    });
  });
});
