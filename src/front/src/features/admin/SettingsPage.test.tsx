import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { REAUTH_TYPE } from "@/shared/api/useSave";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { SettingsPage, SiteTypeCard } from "./SettingsPage";

afterEach(() => vi.unstubAllGlobals());

/** /api/me·/api/site·/api/home 은 고정, 저장 요청에는 save 가 답한다. */
function renderSettings(save: () => Response | Promise<Response>, canUpdate = true, site: Record<string, unknown> = { name: "옛 이름", type: "cms" }, home: Record<string, unknown> = { page: null, posts: [], products: [] }) {
  const f = mockApi((req) => {
    if (req.url.endsWith("/api/home")) return json(200, home);
    if (req.url.endsWith("/api/me")) {
      return json(200, { user: { id: "u1", email: "op@ondolith.test", role: "operator" }, can: { "admin.access": true, "settings.update": canUpdate } });
    }
    if (req.url.endsWith("/api/site")) return json(200, site);
    if (req.url.endsWith("/api/admin/reauth")) return new Response(null, { status: 204 });
    if (req.method === "GET" && req.url.endsWith("/api/admin/turnstile")) return json(200, { site_key: "", secret_set: false, secret_unreadable: false, can_manage: true });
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

  // 6-G: Turnstile 키는 같은 화면의 따로 저장하는 구역이다(TurnstileSettings.test 가 구역을 본다)
  it("Turnstile_구역이_사이트_설정_화면에_있다", async () => {
    renderSettings(() => new Response(null, { status: 204 }));
    expect(await screen.findByRole("region", { name: "자동 입력 방지(Cloudflare Turnstile)" })).toBeInTheDocument();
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
      if (req.url.endsWith("/api/home")) return json(200, { page: null, posts: [], products: [] });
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

  describe("3-A1 사업자 정보", () => {
    const FULL = { name: "시험 상호", owner: "대표", reg_no: "123-45-67890", sales_no: "제2026-시험-0001호", address: "시험시 시험로 1", phone: "010-0000-0000", email: "biz@ondolith.test", privacy_on: "책임자", fax: "", hours: "" };
    const WARNING = /사업자 정보가 비어 있습니다/;
    const NO_CONTENT = () => new Response(null, { status: 204 });

    it("P3A1_12_shop_이고_상호_대표자명이_비면_두_라벨이_든_경고", async () => {
      renderSettings(NO_CONTENT, true, { name: "옛 이름", type: "shop", business: { ...FULL, name: "", owner: "" } });
      expect(await screen.findByText(WARNING)).toHaveTextContent("사업자 정보가 비어 있습니다: 상호, 대표자명 — 전자상거래법 표시 의무 항목입니다");
    });

    it("P3A1_12_팩스_업무시간만_비면_경고가_없다", async () => {
      renderSettings(NO_CONTENT, true, { name: "옛 이름", type: "shop", business: FULL });
      expect(await screen.findByLabelText("상호")).toHaveValue("시험 상호");
      expect(screen.queryByText(WARNING)).toBeNull();
    });

    it("P3A1_12_cms_면_경고가_없다", async () => {
      renderSettings(NO_CONTENT, true, { name: "옛 이름", type: "cms", business: { ...FULL, name: "", owner: "" } });
      await screen.findByLabelText("상호");
      expect(screen.queryByText(WARNING)).toBeNull();
    });

    it("저장된_상호가_빈_문자열이면_경고에_상호가_있다", async () => {
      // 경고는 저장된 값으로 계산한다 — 칸에 글자를 넣어도 저장 전에는 그대로다
      renderSettings(NO_CONTENT, true, { name: "옛 이름", type: "shop", business: { ...FULL, name: "" } });
      await userEvent.setup().type(await screen.findByLabelText("상호"), "새 상호");
      expect(screen.getByText(WARNING)).toHaveTextContent("사업자 정보가 비어 있습니다: 상호 — 전자상거래법 표시 의무 항목입니다");
    });

    it("사업자_칸을_보내고_422_business_점_키는_그_칸_옆이다", async () => {
      const f = renderSettings(() => json(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { "business.reg_no": "쓸 수 없는 문자가 있습니다" } }));
      const u = userEvent.setup();
      const reg = await screen.findByLabelText("사업자등록번호");
      expect(screen.getByText("입력한 항목만 공개 화면 바닥글에 나옵니다")).toBeInTheDocument();
      await u.type(reg, "123");
      await u.click(screen.getByRole("button", { name: "저장" }));
      await waitFor(() => expect(saves(f)).toHaveLength(1));
      expect((await saves(f)[0]![0].json()).business).toEqual({ name: "", owner: "", reg_no: "123", sales_no: "", address: "", phone: "", email: "", privacy_on: "", fax: "", hours: "" });
      expect(await screen.findByText("쓸 수 없는 문자가 있습니다")).toBeInTheDocument();
      expect(reg).toHaveAttribute("aria-invalid", "true");
      expect(reg).toHaveAccessibleDescription("쓸 수 없는 문자가 있습니다");
      expect(screen.queryByRole("alert")).toBeNull();
    });
  });

  describe("기본 설명은 A-211 로 옮겼다(6-B)", () => {
    it("A_201_폼에_기본_설명_칸이_없고_description_을_보내지_않는다", async () => {
      const f = renderSettings(() => new Response(null, { status: 204 }), true, { name: "옛 이름", type: "cms", description: "옛 설명" });
      await userEvent.setup().click(await screen.findByRole("button", { name: "저장" }));
      await waitFor(() => expect(saves(f)).toHaveLength(1));
      expect(screen.queryByLabelText("기본 설명")).toBeNull();
      expect(await saves(f)[0]![0].json()).not.toHaveProperty("description");
    });
  });

  describe("6-A 메뉴 숨김(FR-720)", () => {
    const NO_CONTENT = () => new Response(null, { status: 204 });
    const SAVED = { name: "옛 이름", type: "cms", hidden_menus: ["mail"], menu_choices: ["mail", "users", "themes", "nope"] };

    it("고를_수_있는_메뉴만_체크_칸이고_저장값이_켜져_있으며_바꾸면_본문에_싣는다", async () => {
      const f = renderSettings(NO_CONTENT, true, SAVED);
      const u = userEvent.setup();
      const group = await screen.findByRole("group", { name: "메뉴 숨김" });
      // 표에 없는 키(nope)는 그리지 않는다. 고정 화면(사이트 설정 등)은 서버가 choices 에 넣지 않는다
      expect(within(group).getAllByRole("checkbox").map((c) => c.getAttribute("aria-label") ?? c.id)).toHaveLength(3);
      expect(within(group).getByRole("checkbox", { name: "메일 설정" })).toBeChecked();
      expect(within(group).getByRole("checkbox", { name: "사용자" })).not.toBeChecked();
      expect(within(group).queryByRole("checkbox", { name: "사이트 설정" })).toBeNull();
      await u.click(within(group).getByRole("checkbox", { name: "사용자" }));
      await u.click(within(group).getByRole("checkbox", { name: "메일 설정" }));
      await u.click(screen.getByRole("button", { name: "저장" }));
      await waitFor(() => expect(saves(f)).toHaveLength(1));
      expect((await saves(f)[0]![0].json()).hidden_menus).toEqual(["users"]);
      await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("사이트 설정을 저장했습니다"));
    });

    it("저장된_값과_같으면_hidden_menus_를_싣지_않는다", async () => {
      const f = renderSettings(NO_CONTENT, true, SAVED);
      await userEvent.setup().click(await screen.findByRole("button", { name: "저장" }));
      await waitFor(() => expect(saves(f)).toHaveLength(1));
      expect(await saves(f)[0]![0].json()).not.toHaveProperty("hidden_menus");
    });

    it("422_errors_hidden_menus_는_묶음_옆이다", async () => {
      renderSettings(() => json(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { hidden_menus: "고를 수 없는 메뉴가 있습니다" } }), true, SAVED);
      const u = userEvent.setup();
      const group = await screen.findByRole("group", { name: "메뉴 숨김" });
      await u.click(within(group).getByRole("checkbox", { name: "테마" }));
      await u.click(screen.getByRole("button", { name: "저장" }));
      await waitFor(() => expect(group).toHaveAccessibleDescription(/고를 수 없는 메뉴가 있습니다$/));
    });
  });

  describe("6-H 카카오맵 키(FR-716)", () => {
    const NO_CONTENT = () => new Response(null, { status: 204 });
    const KEY = "0123456789abcdef0123456789abcdef";

    it("처음_값은_저장된_키이고_같으면_싣지_않으며_바꾸면_싣는다", async () => {
      const f = renderSettings(NO_CONTENT, true, { name: "옛 이름", type: "cms", kakao_map_key: KEY });
      const u = userEvent.setup();
      const input = await screen.findByLabelText("카카오맵 JavaScript 키");
      expect(input).toHaveValue(KEY);
      expect(input).toHaveAccessibleDescription(/공개 값.*JavaScript SDK 도메인/);
      await u.click(screen.getByRole("button", { name: "저장" }));
      await waitFor(() => expect(saves(f)).toHaveLength(1));
      expect(await saves(f)[0]![0].json()).not.toHaveProperty("kakao_map_key");
      await u.clear(input);
      await u.click(screen.getByRole("button", { name: "저장" }));
      await waitFor(() => expect(saves(f)).toHaveLength(2));
      expect((await saves(f)[1]![0].json()).kakao_map_key).toBe("");
    });

    // 홈 스펙 4절: 홈 페이지 주소 칸. 처음 값은 /api/home 의 소개 페이지, 바꿨을 때만 싣는다(빈 글자는 지움)
  describe("홈 페이지", () => {
    const HOME = { page: { slug: "intro", title: "소개", body_html: "", template: "default" }, posts: [], products: [] };

    it("처음_값은_지금_홈_소개_페이지의_주소이고_바꾸지_않으면_싣지_않는다", async () => {
      const f = renderSettings(() => new Response(null, { status: 204 }), true, { name: "옛 이름", type: "cms" }, HOME);
      expect(await screen.findByLabelText("홈 페이지 주소")).toHaveValue("intro");
      await submit("옛 이름");
      await waitFor(() => expect(saves(f)).toHaveLength(1));
      expect(await saves(f)[0]![0].json()).not.toHaveProperty("home_page");
    });

    it("바꾸면_home_page_를_싣고_비우면_빈_글자다", async () => {
      const f = renderSettings(() => new Response(null, { status: 204 }), true, { name: "옛 이름", type: "cms" }, HOME);
      const u = userEvent.setup();
      const input = await screen.findByLabelText("홈 페이지 주소");
      await u.clear(input);
      await u.click(screen.getByRole("button", { name: "저장" }));
      await waitFor(() => expect(saves(f)).toHaveLength(1));
      expect((await saves(f)[0]![0].json()).home_page).toBe("");
    });

    it("422_errors_home_page_는_칸_옆이다", async () => {
      renderSettings(() => json(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { home_page: "발행된 페이지의 주소를 고르세요" } }), true, { name: "옛 이름", type: "cms" }, HOME);
      const u = userEvent.setup();
      const input = await screen.findByLabelText("홈 페이지 주소");
      await u.clear(input);
      await u.type(input, "nope");
      await u.click(screen.getByRole("button", { name: "저장" }));
      expect(await screen.findByText("발행된 페이지의 주소를 고르세요")).toBeInTheDocument();
    });
  });

  it("422_errors_kakao_map_key_는_칸_옆이다", async () => {
      renderSettings(() => json(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { kakao_map_key: "영문·숫자·_·- 로 된 100자 이하의 JavaScript 키를 넣으세요" } }));
      const u = userEvent.setup();
      const input = await screen.findByLabelText("카카오맵 JavaScript 키");
      await u.type(input, "a b");
      await u.click(screen.getByRole("button", { name: "저장" }));
      expect(await screen.findByText("영문·숫자·_·- 로 된 100자 이하의 JavaScript 키를 넣으세요")).toBeInTheDocument();
      expect(input).toHaveAttribute("aria-invalid", "true");
      expect(input).toHaveAccessibleDescription(/100자 이하의 JavaScript 키를 넣으세요/);
    });
  });

  describe("6-I 로고·파비콘(FR-310)", () => {
    const PHOTO = "11111111-2222-4333-8444-555555555555";
    const NEW = ["99999999-2222-4333-8444-555555555555", "88888888-2222-4333-8444-555555555555"];
    const SAVED = { name: "옛 이름", type: "cms", email_verification_required: true, logo: `/api/media/${PHOTO}`, favicon: null };
    const png = () => new File([new Uint8Array([0x89, 0x50, 0x4e, 0x47])], "a.png", { type: "image/png" });
    const uploads = (f: ReturnType<typeof mockApi>) => f.mock.calls.filter(([req]) => req.url.endsWith("/api/admin/pages/media"));

    /** /api/site 는 site, 사진 올리기는 upload(없으면 NEW 차례로 201), 저장은 save(없으면 204). */
    function renderPhotos({ site = SAVED, pageUpdate = true, save, upload }: { site?: Record<string, unknown>; pageUpdate?: boolean; save?: () => Response; upload?: (req: Request) => Response | Promise<Response> } = {}) {
      let n = 0;
      const f = mockApi((req) => {
        if (req.url.endsWith("/api/me")) return json(200, { user: { id: "u1", email: "op@ondolith.test", role: "operator" }, can: { "admin.access": true, "settings.update": true, "page.update": pageUpdate } });
        if (req.url.endsWith("/api/home")) return json(200, { page: null, posts: [], products: [] });
        if (req.url.endsWith("/api/site")) return json(200, site);
        if (req.url.endsWith("/api/admin/reauth")) return new Response(null, { status: 204 });
        if (req.url.endsWith("/api/admin/pages/media")) return upload ? upload(req) : json(201, { id: NEW[n], url: `/api/media/${NEW[n++]}` });
        if (req.method === "GET" && req.url.endsWith("/api/admin/turnstile")) return json(200, { site_key: "", secret_set: false, secret_unreadable: false, can_manage: true });
        return save ? save() : new Response(null, { status: 204 });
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

    it("지금_로고는_미리보기와_빼기이고_없는_파비콘은_미리보기가_없으며_고른_파일은_올려_받은_id_를_싣는다", async () => {
      const f = renderPhotos();
      const u = userEvent.setup();
      expect(await screen.findByRole("img", { name: "지금 로고" })).toHaveAttribute("src", `/api/media/${PHOTO}`);
      expect(screen.queryByRole("img", { name: "지금 파비콘" })).toBeNull();
      expect(screen.getByLabelText("로고 빼기")).not.toBeChecked();
      expect(screen.queryByLabelText("파비콘 빼기")).toBeNull();
      expect(screen.getByRole("group", { name: "로고" })).toHaveAccessibleDescription(/JPEG·PNG/);
      expect(screen.getByRole("group", { name: "파비콘" })).toHaveAccessibleDescription(/JPEG·PNG/);
      expect(screen.getByLabelText("새 로고")).toHaveAttribute("accept", "image/jpeg,image/png");
      await u.upload(screen.getByLabelText("파비콘 파일"), png());
      await u.click(screen.getByRole("button", { name: "저장" }));
      await waitFor(() => expect(saves(f)).toHaveLength(1));
      const [up] = uploads(f)[0]!;
      expect(up.headers.get("Content-Type")).toBe("image/png");
      expect(new Uint8Array(await up.arrayBuffer())).toEqual(new Uint8Array([0x89, 0x50, 0x4e, 0x47]));
      const body = await saves(f)[0]![0].json();
      expect(body.favicon).toBe(NEW[0]);
      expect(body).not.toHaveProperty("logo");
      await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("사이트 설정을 저장했습니다"));
      expect(uploads(f)).toHaveLength(1);
    });

    it("빼기는_빈_값을_보내고_저장_뒤에는_빼기와_파일_칸이_비워진다", async () => {
      const f = renderPhotos();
      const u = userEvent.setup();
      await u.click(await screen.findByLabelText("로고 빼기"));
      await u.upload(screen.getByLabelText("파비콘 파일"), png());
      await u.click(screen.getByRole("button", { name: "저장" }));
      await waitFor(() => expect(saves(f)).toHaveLength(1));
      expect((await saves(f)[0]![0].json()).logo).toBe("");
      await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("사이트 설정을 저장했습니다"));
      await waitFor(() => expect(screen.getByLabelText("로고 빼기")).not.toBeChecked());
      expect((screen.getByLabelText("파비콘 파일") as HTMLInputElement).files).toHaveLength(0);
      // 다음 저장은 두 칸을 싣지 않는다
      await u.click(screen.getByRole("button", { name: "저장" }));
      await waitFor(() => expect(saves(f)).toHaveLength(2));
      const next = await saves(f)[1]![0].json();
      expect(next).not.toHaveProperty("logo");
      expect(next).not.toHaveProperty("favicon");
    });

    it("422_errors_logo_는_파일_칸에_초점이고_다시_저장하면_올린_사진을_다시_올리지_않는다", async () => {
      let n = 0;
      const f = renderPhotos({ save: () => (++n === 1 ? json(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { logo: "올린 사진이 아닙니다" } }) : new Response(null, { status: 204 })) });
      const u = userEvent.setup();
      const input = await screen.findByLabelText("새 로고");
      await u.upload(input, png());
      await u.click(screen.getByRole("button", { name: "저장" }));
      expect(await screen.findByText("올린 사진이 아닙니다")).toBeInTheDocument();
      await waitFor(() => expect(input).toHaveFocus());
      expect(screen.getByRole("group", { name: "로고" })).toHaveAccessibleDescription(/올린 사진이 아닙니다$/);
      await u.click(screen.getByRole("button", { name: "저장" }));
      await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("사이트 설정을 저장했습니다"));
      expect(uploads(f)).toHaveLength(1);
      expect((await saves(f)[1]![0].json()).logo).toBe(NEW[0]);
    });

    it("재인증_뒤_다시_보낼_때도_올린_사진을_다시_올리지_않는다", async () => {
      let n = 0;
      const reauth = { type: REAUTH_TYPE, status: 403, detail: "비밀번호를 다시 입력하세요" };
      const f = renderPhotos({ save: () => (++n === 1 ? new Response(JSON.stringify(reauth), { status: 403, headers: { "Content-Type": "application/problem+json" } }) : new Response(null, { status: 204 })) });
      const u = userEvent.setup();
      await u.click(await screen.findByLabelText("이메일 인증 필수"));
      await u.upload(screen.getByLabelText("새 로고"), png());
      await u.click(screen.getByRole("button", { name: "저장" }));
      await screen.findByRole("alertdialog", { name: "사이트 설정을 저장할까요?" });
      await u.type(screen.getByLabelText("관리자 비밀번호 재확인"), "reauth-pass-fake-6");
      await u.click(screen.getByRole("button", { name: "확인" }));
      await waitFor(() => expect(saves(f)).toHaveLength(2));
      expect(uploads(f)).toHaveLength(1);
      expect(await saves(f)[1]![0].json()).toMatchObject({ email_verification_required: false, logo: NEW[0] });
    });

    it("사진_올리기가_실패하면_저장하지_않고_그_실패를_알린다", async () => {
      const f = renderPhotos({ upload: () => json(422, { status: 422, detail: "사진 형식이 선언과 다릅니다" }) });
      const u = userEvent.setup();
      await u.upload(await screen.findByLabelText("새 로고"), png());
      await u.click(screen.getByRole("button", { name: "저장" }));
      expect(await screen.findByRole("alert")).toHaveTextContent("사진 형식이 선언과 다릅니다");
      expect(saves(f)).toHaveLength(0);
      expect(screen.getByTestId("notice")).toBeEmptyDOMElement();
    });

    it("로고와_파비콘을_함께_올리면_각_파일의_id_가_제_칸으로_간다", async () => {
      // 올린 바이트로 id 를 고른다 — 올리는 차례와 상관없이 어느 파일이 어느 칸인지 본다
      const ids: Record<number, string> = { 1: "11111111-0000-4000-8000-000000000001", 2: "22222222-0000-4000-8000-000000000002" };
      const f = renderPhotos({ upload: async (req) => json(201, { id: ids[new Uint8Array(await req.clone().arrayBuffer())[0]!] }) });
      const u = userEvent.setup();
      await u.upload(await screen.findByLabelText("새 로고"), new File([new Uint8Array([1])], "logo.png", { type: "image/png" }));
      await u.upload(screen.getByLabelText("파비콘 파일"), new File([new Uint8Array([2])], "icon.png", { type: "image/png" }));
      await u.click(screen.getByRole("button", { name: "저장" }));
      await waitFor(() => expect(saves(f)).toHaveLength(1));
      expect(uploads(f)).toHaveLength(2);
      expect(await saves(f)[0]![0].json()).toMatchObject({ logo: ids[1], favicon: ids[2] });
    });

    it("사진_올리기가_415_면_설정을_저장하지_않는다", async () => {
      const f = renderPhotos({ upload: () => json(415, { status: 415, detail: "jpg·png 사진만 올릴 수 있습니다" }) });
      const u = userEvent.setup();
      await u.upload(await screen.findByLabelText("파비콘 파일"), png());
      await u.click(screen.getByRole("button", { name: "저장" }));
      expect(await screen.findByRole("alert")).toBeInTheDocument();
      expect(uploads(f)).toHaveLength(1);
      expect(saves(f)).toHaveLength(0);
      expect(screen.getByTestId("notice")).toBeEmptyDOMElement();
    });

    it("page_update_가_없으면_파일_칸_대신_안내이고_빼기는_된다", async () => {
      const f = renderPhotos({ pageUpdate: false });
      const u = userEvent.setup();
      expect(await screen.findAllByText("사진을 올리려면 페이지 편집 권한(page.update)이 있어야 합니다")).toHaveLength(2);
      expect(screen.queryByLabelText(/새 로고|로고 파일|새 파비콘|파비콘 파일/)).toBeNull();
      await u.click(screen.getByLabelText("로고 빼기"));
      await u.click(screen.getByRole("button", { name: "저장" }));
      await waitFor(() => expect(saves(f)).toHaveLength(1));
      expect((await saves(f)[0]![0].json()).logo).toBe("");
    });
  });

  describe("3-A1 사이트 유형 카드", () => {
    const WAIT = "사이트를 다시 띄우고 있습니다";
    const SLOW = "오래 걸립니다. 그사이 다른 관리자가 유형을 바꿨을 수 있으니 새로 고쳐 지금 유형을 확인하세요. 계속 응답이 없으면 서버 로그를 확인하세요";
    const S1 = "사이트를 다시 띄웁니다. 몇 초 동안 사이트가 응답하지 않습니다.";
    const S2 = "보내려고 넣어 둔 메일이 사라지고 로그인·가입 횟수 제한이 초기화됩니다.";
    const S3 = "쇼핑몰 화면과 메뉴가 사라집니다. 카테고리 등 데이터는 지우지 않습니다.";
    const ONLY = "사이트 유형은 「관리자」 역할만 바꿀 수 있습니다";
    const problem = (status: number, body: unknown) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });
    const typeSaves = (f: ReturnType<typeof mockApi>) => f.mock.calls.filter(([req]) => req.url.endsWith("/api/admin/site-type"));
    const siteCalls = (f: ReturnType<typeof mockApi>) => f.mock.calls.filter(([req]) => req.url.endsWith("/api/site")).length;
    const stubAssign = () => {
      const assign = vi.fn();
      // jsdom 의 location.assign 은 다시 정의할 수 없다 — location 을 통째로 바꾼다(afterEach 의 unstubAllGlobals 가 되돌린다)
      vi.stubGlobal("location", { ...window.location, assign });
      return assign;
    };

    /** /api/site 는 site() 가, 유형 전환 POST 는 post() 가 답한다 */
    function renderType(site: () => Response | Promise<Response>, post: () => Response) {
      const f = mockApi((req) => {
        if (req.url.endsWith("/api/me")) return json(200, { user: { id: "u1", email: "op@ondolith.test", role: "operator" }, can: { "settings.update": true } });
        if (req.url.endsWith("/api/home")) return json(200, { page: null, posts: [], products: [] });
        if (req.url.endsWith("/api/site")) return site();
        if (req.url.endsWith("/api/admin/reauth")) return new Response(null, { status: 204 });
        if (req.method === "GET" && req.url.endsWith("/api/admin/turnstile")) return json(200, { site_key: "", secret_set: false, secret_unreadable: false, can_manage: true });
        return post();
      });
      renderWithQuery(<Routes><Route path="/admin/settings" element={<SettingsPage />} /></Routes>, "/admin/settings", { notice: true });
      return f;
    }

    it("유형_카드는_지금_유형을_글자로_보이고_같은_값이면_단추가_꺼지며_안내_한_줄이_늘_있다", async () => {
      renderType(() => json(200, { name: "옛 이름", type: "cms" }), () => new Response(null, { status: 204 }));
      const card = within(await screen.findByRole("region", { name: "사이트 유형" }));
      expect(card.getByText(/^지금 유형:/)).toHaveTextContent("지금 유형: 일반 사이트");
      expect(card.getByText(ONLY)).toBeInTheDocument();
      expect(card.getByLabelText("일반 사이트")).toBeChecked();
      expect(card.getByRole("button", { name: "유형 바꾸기" })).toBeDisabled();
      await userEvent.setup().click(card.getByLabelText("쇼핑몰"));
      expect(card.getByRole("button", { name: "유형 바꾸기" })).toBeEnabled();
      expect(card.getByText(ONLY)).toBeInTheDocument();
    });

    it("유형을_바꾸면_확인_대화의_문장_뒤_202_면_대기하고_type_이_바뀌면_새로_읽는다", async () => {
      const assign = stubAssign();
      let type = "shop";
      const f = renderType(() => json(200, { name: "옛 이름", type }), () => {
        type = "cms";
        return new Response(null, { status: 202 });
      });
      const u = userEvent.setup();
      const card = within(await screen.findByRole("region", { name: "사이트 유형" }));
      await u.click(card.getByLabelText("일반 사이트"));
      await u.click(card.getByRole("button", { name: "유형 바꾸기" }));
      const dialog = await screen.findByRole("alertdialog", { name: "사이트 유형을 바꿀까요?" });
      expect(dialog).toHaveAccessibleDescription(`${S1} ${S2} ${S3}`);
      expect(typeSaves(f)).toHaveLength(0);
      await u.click(within(dialog).getByRole("button", { name: "확인" }));
      expect(await screen.findByText(WAIT)).toHaveAttribute("role", "status");
      expect(await typeSaves(f)[0]![0].json()).toEqual({ type: "cms" });
      await waitFor(() => expect(assign).toHaveBeenCalledWith("/admin/settings"));
      expect(assign).toHaveBeenCalledTimes(1);
    });

    it("대기_중_연결_실패와_5xx_는_아직이고_시한이_지나면_다른_관리자_안내와_다시_시도", async () => {
      const assign = stubAssign();
      let polls = 0;
      const f = mockApi((req) => {
        if (req.url.endsWith("/api/home")) return json(200, { page: null, posts: [], products: [] });
        if (req.url.endsWith("/api/site")) {
          polls += 1;
          if (polls % 2) throw new TypeError("연결 실패");
          return json(503, {});
        }
        return new Response(null, { status: 202 });
      });
      renderWithQuery(<SiteTypeCard type="cms" intervalMs={10} timeoutMs={150} />, "/admin/settings", { notice: true });
      const u = userEvent.setup();
      await u.click(screen.getByLabelText("쇼핑몰"));
      await u.click(screen.getByRole("button", { name: "유형 바꾸기" }));
      const dialog = await screen.findByRole("alertdialog", { name: "사이트 유형을 바꿀까요?" });
      // cms → shop 은 둘째 문장까지다
      expect(dialog).toHaveAccessibleDescription(`${S1} ${S2}`);
      await u.click(within(dialog).getByRole("button", { name: "확인" }));
      expect(await screen.findByText(WAIT)).toHaveAttribute("role", "status");
      await waitFor(() => expect(polls).toBeGreaterThanOrEqual(4));
      expect(assign).not.toHaveBeenCalled();
      expect(await screen.findByText(SLOW)).toHaveAttribute("role", "status");
      const before = f.mock.calls.length;
      await u.click(screen.getByRole("button", { name: "다시 시도" }));
      expect(screen.getByText(WAIT)).toHaveAttribute("role", "status");
      expect(screen.queryByRole("button", { name: "다시 시도" })).toBeNull();
      await waitFor(() => expect(f.mock.calls.length).toBeGreaterThan(before));
      expect(assign).not.toHaveBeenCalled();
    });

    it("재인증_403_이면_비밀번호를_묻고_다시_보낸다", async () => {
      stubAssign();
      let calls = 0;
      const f = renderType(() => json(200, { name: "옛 이름", type: "cms" }), () =>
        ++calls === 1 ? problem(403, { type: REAUTH_TYPE, status: 403, detail: "비밀번호를 다시 입력하세요" }) : new Response(null, { status: 202 }));
      const u = userEvent.setup();
      const card = within(await screen.findByRole("region", { name: "사이트 유형" }));
      await u.click(card.getByLabelText("쇼핑몰"));
      await u.click(card.getByRole("button", { name: "유형 바꾸기" }));
      await u.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "확인" }));
      await u.type(await screen.findByLabelText("관리자 비밀번호 재확인"), "reauth-pass-fake-4");
      await u.click(screen.getByRole("button", { name: "확인" }));
      await waitFor(() => expect(typeSaves(f)).toHaveLength(2));
      expect(await typeSaves(f)[1]![0].json()).toEqual({ type: "shop" });
      expect(await screen.findByText(WAIT)).toBeInTheDocument();
    });

    it("최고_관리자가_아니면_서버_403_문구가_알림이고_대기하지_않는다", async () => {
      const assign = stubAssign();
      const detail = "사이트 유형은 「관리자」 역할만 바꿀 수 있습니다.";
      const f = renderType(() => json(200, { name: "옛 이름", type: "cms" }), () => problem(403, { status: 403, detail }));
      const u = userEvent.setup();
      const card = within(await screen.findByRole("region", { name: "사이트 유형" }));
      await u.click(card.getByLabelText("쇼핑몰"));
      await u.click(card.getByRole("button", { name: "유형 바꾸기" }));
      await u.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "확인" }));
      expect(await screen.findByRole("alert")).toHaveTextContent(detail);
      expect(typeSaves(f)).toHaveLength(1);
      expect(screen.queryByText(WAIT)).toBeNull();
      expect(siteCalls(f)).toBe(1);
      expect(assign).not.toHaveBeenCalled();
    });

    it("204_면_site_를_다시_읽는다", async () => {
      const assign = stubAssign();
      const f = renderType(() => json(200, { name: "옛 이름", type: "cms" }), () => new Response(null, { status: 204 }));
      const u = userEvent.setup();
      const card = within(await screen.findByRole("region", { name: "사이트 유형" }));
      await u.click(card.getByLabelText("쇼핑몰"));
      await u.click(card.getByRole("button", { name: "유형 바꾸기" }));
      await u.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "확인" }));
      await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("사이트 유형 바꾸기를 요청했습니다"));
      await waitFor(() => expect(siteCalls(f)).toBe(2));
      expect(screen.queryByText(WAIT)).toBeNull();
      expect(assign).not.toHaveBeenCalled();
    });
  });
});
