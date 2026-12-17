import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { SmsPage } from "./SmsPage";

afterEach(() => vi.unstubAllGlobals());

const SECRET = "fake-sens-secret-not-real";
const VIEW = {
  access_key: "FAKEACCESSKEY",
  secret_set: true,
  secret_unreadable: false,
  service_id: "ncp:sms:kr:000000000000:fake",
  from: "01000000000",
  phone_login: true,
  custom_sender: false,
  warning: null,
  can_manage: true,
};
const problem = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });

function renderPage(view: Record<string, unknown> = VIEW, reply: (path: string, body: unknown) => Response = () => new Response(null, { status: 204 })) {
  const posts: { path: string; body: unknown }[] = [];
  mockApi(async (req) => {
    if (req.method === "GET") return json(200, view);
    const path = new URL(req.url).pathname;
    const body = JSON.parse(await req.text());
    posts.push({ path, body });
    return reply(path, body);
  });
  renderWithQuery(<SmsPage />, "/admin/sms", { notice: true });
  return { posts };
}

describe("A-215 문자(SMS) 설정(사이트 확장 PR3)", () => {
  it("시크릿_칸은_늘_빈_password_칸이고_저장하면_네_칸을_보내고_비운다", async () => {
    const { posts } = renderPage();
    expect(await screen.findByLabelText("액세스 키")).toHaveValue("FAKEACCESSKEY");
    const secret = screen.getByLabelText("시크릿 키");
    expect(secret).toHaveValue("");
    expect(secret).toHaveAttribute("type", "password");
    expect(secret).toHaveAttribute("autocomplete", "new-password");
    expect(screen.getByText("시크릿 키가 저장되어 있습니다")).toBeInTheDocument();
    const u = userEvent.setup();
    await u.type(secret, SECRET);
    await u.click(screen.getByRole("button", { name: "문자 설정 저장" }));
    expect(await screen.findByTestId("notice")).toHaveTextContent("문자 설정을 저장했습니다");
    expect(posts).toEqual([
      { path: "/api/admin/sms", body: { access_key: "FAKEACCESSKEY", secret_key: SECRET, service_id: "ncp:sms:kr:000000000000:fake", from: "01000000000" } },
    ]);
    await waitFor(() => expect(secret).toHaveValue(""));
  });

  it("칸_오류는_칸_옆이고_보낼_길이_없으면_경고한다", async () => {
    renderPage({ ...VIEW, warning: "설정이 비어 있어 앱의 인증번호 문자가 나가지 않습니다" }, () =>
      problem(422, { status: 422, errors: { service_id: "서비스 ID 는 SENS 콘솔의 값 그대로 넣으세요 (ncp:sms:kr:…:…)" } }),
    );
    expect(await screen.findByText("설정이 비어 있어 앱의 인증번호 문자가 나가지 않습니다")).toBeInTheDocument();
    await userEvent.setup().click(await screen.findByRole("button", { name: "문자 설정 저장" }));
    expect(await screen.findByText(/SENS 콘솔의 값 그대로 넣으세요/)).toBeInTheDocument();
    expect(screen.getByLabelText("서비스 ID")).toHaveAttribute("aria-invalid", "true");
  });

  it("시험_발송은_결과를_그리고_실패는_이유를_보인다", async () => {
    let sent = true;
    const { posts } = renderPage(VIEW, (path) =>
      path === "/api/admin/sms/test"
        ? json(200, sent
          ? { sent: true, message: "010****0000 로 시험 문자를 보냈습니다 — 업체가 접수했습니다. 도착은 휴대폰에서 확인하세요" }
          : { sent: false, message: "발송에 실패했습니다: SENS 가 접수하지 않았습니다" })
        : new Response(null, { status: 204 }),
    );
    const u = userEvent.setup();
    await u.type(await screen.findByLabelText("받는 휴대폰 번호"), "010-0000-0000");
    await u.click(screen.getByRole("button", { name: "시험 문자 보내기" }));
    expect(await screen.findByText(/010\*\*\*\*0000 로 시험 문자를 보냈습니다/)).toBeInTheDocument();
    expect(posts.at(-1)).toEqual({ path: "/api/admin/sms/test", body: { phone: "010-0000-0000" } });
    sent = false;
    await u.click(screen.getByRole("button", { name: "시험 문자 보내기" }));
    expect(await screen.findByText(/발송에 실패했습니다: SENS 가 접수하지 않았습니다/)).toBeInTheDocument();
  });

  it("최고_관리자가_아니면_값만_보이고_폼이_없다", async () => {
    renderPage({ ...VIEW, secret_set: false, can_manage: false });
    expect(await screen.findByText("FAKEACCESSKEY")).toBeInTheDocument();
    expect(screen.getByText("설정되지 않음")).toBeInTheDocument();
    expect(screen.getByText("문자(SMS) 설정은 최고 관리자만 바꿀 수 있습니다")).toBeInTheDocument();
    expect(screen.queryByRole("button")).toBeNull();
    expect(screen.queryByLabelText("시크릿 키")).toBeNull();
    expect(screen.queryByText(SECRET)).toBeNull();
  });
});
