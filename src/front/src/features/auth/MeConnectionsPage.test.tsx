import { cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, LocationProbe, mockApi, renderWithQuery } from "@/test-api";
import { MeConnectionsPage } from "./MeConnectionsPage";

afterEach(() => vi.unstubAllGlobals());

const ME = { user: { email: "member@ondolith.test", display_name: "회원" }, can: {} };
const REAUTH = { type: "urn:ondolithj:problem:reauth-required", status: 403, detail: "비밀번호를 다시 입력하세요" };
const path = (req: Request) => new URL(req.url).pathname;
const problem = (status: number, body: unknown) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });

type View = { has_password: boolean; connections: { provider: string; connected_at: string }[] };

function renderPage(handler: (req: Request) => Response | Promise<Response> | undefined, { me = ME as unknown, view = { has_password: true, connections: [] } as View, providers = ["google", "kakao", "naver"], route = "/me/connections" } = {}) {
  const f = mockApi((req) => {
    if (path(req) === "/api/me") return json(200, me);
    if (path(req) === "/api/auth/social/providers") return json(200, { providers });
    const r = handler(req);
    if (r) return r;
    if (path(req) === "/api/me/connections" && req.method === "GET") return json(200, view);
    return json(500, { status: 500 });
  });
  renderWithQuery(
    <Routes>
      <Route path="/me/connections" element={<MeConnectionsPage />} />
      <Route path="*" element={<LocationProbe />} />
    </Routes>,
    route,
    { notice: true },
  );
  return f;
}

describe("소셜 연결 화면", () => {
  it("로그인_전이면_로그인으로", async () => {
    renderPage(() => undefined, { me: { user: null, can: {} } });
    expect(await screen.findByTestId("location")).toHaveTextContent("/login?next=%2Fme%2Fconnections");
  });

  it("연결은_프로바이더와_시각만_보이고_연결하지_않은_켜진_프로바이더에는_연결_단추", async () => {
    renderPage(() => undefined, { view: { has_password: true, connections: [{ provider: "kakao", connected_at: "2026-12-17T03:00:00Z" }] }, providers: ["google", "kakao"] });
    const list = await screen.findByRole("list", { name: "연결된 계정" });
    expect(within(list).getByText("카카오")).toBeInTheDocument();
    expect(within(list).getByRole("button", { name: "카카오 연결 해제" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "구글 연결" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "카카오 연결" })).toBeNull();
    expect(screen.queryByRole("button", { name: "네이버 연결" })).toBeNull();
  });

  it("연결은_재인증을_물으면_회원_재인증_뒤_인가_주소로_문서_이동", async () => {
    const assign = vi.fn();
    vi.stubGlobal("location", { ...window.location, assign });
    let asked = false;
    const f = renderPage((req) => {
      if (path(req) === "/api/me/connections/google") {
        if (!asked) {
          asked = true;
          return problem(403, REAUTH);
        }
        return json(200, { authorize_url: "https://idp.example.test/authorize?state=c" });
      }
      if (path(req) === "/api/me/reauth") return new Response(null, { status: 204 });
      return undefined;
    });
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "구글 연결" }));
    const dialog = await screen.findByRole("alertdialog");
    await u.type(within(dialog).getByLabelText("비밀번호 재확인"), "member-pass-1a2b{Enter}");
    await waitFor(() => expect(assign).toHaveBeenCalledExactlyOnceWith("https://idp.example.test/authorize?state=c"));
    expect(f.mock.calls.some(([r]) => path(r) === "/api/admin/reauth")).toBe(false);
  });

  it("해제는_묻고_CSRF_헤더를_단_DELETE_를_보낸_뒤_목록을_다시_읽는다", async () => {
    // 저장소의 첫 DELETE 다 — 클라이언트가 POST 처럼 X-XSRF-TOKEN 을 다는지 묶어 둔다
    document.cookie = "XSRF-TOKEN=t-del";
    let gone = false;
    const f = renderPage((req) => {
      if (path(req) === "/api/me/connections/naver" && req.method === "DELETE") {
        gone = true;
        return new Response(null, { status: 204 });
      }
      if (path(req) === "/api/me/connections" && gone) return json(200, { has_password: true, connections: [] });
      return undefined;
    }, { view: { has_password: true, connections: [{ provider: "naver", connected_at: "2026-12-17T03:00:00Z" }] } });
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "네이버 연결 해제" }));
    await u.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "확인" }));
    expect(await screen.findByTestId("notice")).toHaveTextContent("네이버 연결을 해제했습니다");
    await waitFor(() => expect(screen.queryByRole("button", { name: "네이버 연결 해제" })).toBeNull());
    const deletes = f.mock.calls.filter(([r]) => r.method === "DELETE");
    expect(deletes).toHaveLength(1);
    expect(deletes[0][0].headers.get("X-XSRF-TOKEN")).toBe("t-del");
  });

  it("비밀번호_없는_계정에는_마지막_연결을_풀_수_없다고_알리고_서버_422_문구를_보인다", async () => {
    renderPage((req) => (req.method === "DELETE" ? problem(422, { status: 422, detail: "비밀번호를 먼저 설정한 뒤 해제할 수 있습니다" }) : undefined), {
      view: { has_password: false, connections: [{ provider: "google", connected_at: "2026-12-17T03:00:00Z" }] },
    });
    expect(await screen.findByText(/비밀번호가 없는 계정입니다/)).toBeInTheDocument();
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "구글 연결 해제" }));
    await u.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "확인" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("비밀번호를 먼저 설정한 뒤 해제할 수 있습니다");
  });

  it("콜백이_돌려준_코드를_문구로_보인다", async () => {
    for (const [code, text] of [
      ["connected", "연결했습니다"],
      ["taken", "이미 다른 계정에 연결된 소셜 계정이거나, 이 프로바이더가 이미 연결되어 있습니다"],
      ["failed", "연결하지 못했습니다. 다시 시도하세요"],
    ] as const) {
      renderPage(() => undefined, { route: `/me/connections?social=${code}` });
      expect(await screen.findByText(text)).toBeInTheDocument();
      cleanup();
    }
  });
});
