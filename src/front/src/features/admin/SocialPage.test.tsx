import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { SocialPage } from "./SocialPage";

afterEach(() => vi.unstubAllGlobals());

const SECRET = "fake-social-secret-not-real";
const CALLBACK = "https://a-very-long-site-name-for-wrapping.ondolith.test/api/auth/social/google/callback";
const row = (provider: string, label: string, o: Record<string, unknown> = {}) => ({
  provider, label, client_id: "", secret_set: false, enabled: false, state: "disabled",
  callback_url: `https://a-very-long-site-name-for-wrapping.ondolith.test/api/auth/social/${provider}/callback`, ...o,
});
const VIEW = {
  providers: [row("google", "구글", { client_id: "fake-client-g", secret_set: true, enabled: true, state: "configured" }), row("kakao", "카카오"), row("naver", "네이버")],
  can_manage: true,
};
const problem = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });

function renderSocial(view: Record<string, unknown> = VIEW, reply: () => Response = () => new Response(null, { status: 204 })) {
  const posts: unknown[] = [];
  mockApi(async (req) => {
    if (req.method === "GET") return json(200, view);
    posts.push(JSON.parse(await req.text()));
    return reply();
  });
  renderWithQuery(
    <Routes>
      <Route path="/admin/social" element={<SocialPage />} />
    </Routes>,
    "/admin/social",
    { notice: true },
  );
  return posts;
}

const section = async (name: string) => screen.findByRole("region", { name });

describe("소셜 로그인 설정 화면", () => {
  it("프로바이더마다_콜백_주소를_보여_주고_긴_주소는_줄을_바꾼다", async () => {
    renderSocial();
    const google = await section("구글");
    const callback = within(google).getByText(CALLBACK);
    expect(callback.className).toMatch(/break-all|overflow-wrap:anywhere/);
    expect(within(google).getByLabelText("클라이언트 ID")).toHaveValue("fake-client-g");
    expect(within(google).getByLabelText("클라이언트 시크릿")).toHaveValue("");
    expect(within(google).getByLabelText("로그인 단추 켜기")).toBeChecked();
    expect(within(google).getByText("사용 중")).toBeInTheDocument();
    expect(within(await section("카카오")).getByText("꺼짐")).toBeInTheDocument();
  });

  it("저장은_그_프로바이더의_값만_보내고_빈_시크릿은_그대로", async () => {
    const posts = renderSocial();
    const u = userEvent.setup();
    const kakao = await section("카카오");
    await u.type(within(kakao).getByLabelText("클라이언트 ID"), "fake-client-k");
    await u.type(within(kakao).getByLabelText("클라이언트 시크릿"), SECRET);
    await u.click(within(kakao).getByLabelText("로그인 단추 켜기"));
    await u.click(within(kakao).getByRole("button", { name: "카카오 저장" }));
    expect(await screen.findByTestId("notice")).toHaveTextContent("카카오 설정을 저장했습니다");
    expect(posts).toEqual([{ provider: "kakao", client_id: "fake-client-k", client_secret: SECRET, enabled: true }]);
    await waitFor(() => expect(within(kakao).getByLabelText("클라이언트 시크릿")).toHaveValue(""));
  });

  it("칸_오류를_칸_옆에_보인다", async () => {
    renderSocial(VIEW, () => problem(422, { status: 422, errors: { client_secret: "키를 먼저 입력하세요" } }));
    const u = userEvent.setup();
    const naver = await section("네이버");
    await u.click(within(naver).getByLabelText("로그인 단추 켜기"));
    await u.click(within(naver).getByRole("button", { name: "네이버 저장" }));
    expect(await within(naver).findByText("키를 먼저 입력하세요")).toBeInTheDocument();
    expect(within(naver).getByLabelText("클라이언트 시크릿")).toHaveAttribute("aria-invalid", "true");
  });

  it("최고_관리자가_아니면_읽기만", async () => {
    renderSocial({ ...VIEW, can_manage: false });
    const google = await section("구글");
    expect(within(google).getByText("fake-client-g")).toBeInTheDocument();
    expect(within(google).getByText(CALLBACK)).toBeInTheDocument();
    expect(screen.queryByRole("textbox")).toBeNull();
    expect(screen.queryByRole("button", { name: /저장$/ })).toBeNull();
    expect(screen.getByText("소셜 로그인 설정은 최고 관리자만 바꿀 수 있습니다")).toBeInTheDocument();
  });
});
