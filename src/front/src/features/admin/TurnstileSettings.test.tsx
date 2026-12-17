import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { TurnstileSettings } from "./TurnstileSettings";

afterEach(() => vi.unstubAllGlobals());

const SECRET = "fake-turnstile-secret-not-real";
const VIEW = { site_key: "0x-fake-site", secret_set: true, secret_unreadable: false, can_manage: true };
const problem = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });

function renderSection(view: Record<string, unknown> = VIEW, reply: () => Response = () => new Response(null, { status: 204 })) {
  const posts: unknown[] = [];
  const f = mockApi(async (req) => {
    if (req.method === "GET") return json(200, view);
    posts.push(JSON.parse(await req.text()));
    return reply();
  });
  renderWithQuery(<TurnstileSettings />, "/admin/settings", { notice: true });
  return { posts, f };
}

const region = () => screen.findByRole("region", { name: "자동 입력 방지(Cloudflare Turnstile)" });

describe("A-201 Turnstile 구역(6-G)", () => {
  it("사이트_키는_채우고_비밀_키는_늘_빈_password_칸이며_저장하면_두_칸을_보내고_비운다", async () => {
    const { posts } = renderSection();
    const r = within(await region());
    expect(await r.findByLabelText("사이트 키")).toHaveValue("0x-fake-site");
    const secret = r.getByLabelText("비밀 키");
    expect(secret).toHaveValue("");
    expect(secret).toHaveAttribute("type", "password");
    expect(secret).toHaveAttribute("autocomplete", "new-password");
    expect(r.getByText("비밀 키가 저장되어 있습니다")).toBeInTheDocument();
    const u = userEvent.setup();
    await u.type(secret, SECRET);
    await u.click(r.getByRole("button", { name: "Turnstile 저장" }));
    expect(await screen.findByTestId("notice")).toHaveTextContent("자동 입력 방지 설정을 저장했습니다");
    expect(posts).toEqual([{ site_key: "0x-fake-site", secret_key: SECRET }]);
    await waitFor(() => expect(secret).toHaveValue(""));
  });

  it("칸_오류는_칸_옆이고_열_수_없는_비밀_키를_알린다", async () => {
    renderSection({ ...VIEW, secret_unreadable: true }, () => problem(422, { status: 422, errors: { site_key: "영문·숫자·-·_ 200자 이하로 입력하세요" } }));
    const r = within(await region());
    expect(await r.findByText(/저장된 비밀 키를 열 수 없습니다/)).toBeInTheDocument();
    await userEvent.setup().click(r.getByRole("button", { name: "Turnstile 저장" }));
    expect(await r.findByText("영문·숫자·-·_ 200자 이하로 입력하세요")).toBeInTheDocument();
    expect(r.getByLabelText("사이트 키")).toHaveAttribute("aria-invalid", "true");
  });

  it("최고_관리자가_아니면_값만_보이고_폼이_없다", async () => {
    renderSection({ ...VIEW, secret_set: false, can_manage: false });
    const r = within(await region());
    expect(await r.findByText("0x-fake-site")).toBeInTheDocument();
    expect(r.getByText("설정되지 않음")).toBeInTheDocument();
    expect(r.getByText("자동 입력 방지 설정은 최고 관리자만 바꿀 수 있습니다")).toBeInTheDocument();
    expect(r.queryByRole("button")).toBeNull();
    expect(r.queryByLabelText("비밀 키")).toBeNull();
  });
});
