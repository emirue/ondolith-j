import { cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { AppApiPage } from "./AppApiPage";

afterEach(() => vi.unstubAllGlobals());

const RAW = "not-a-real-app-key-0000000000000000000000000";
const KEYS = [
  { id: "k1", name: "flutter-android", created_at: "2026-12-01T00:00:00Z", last_used_at: null, revoked_at: null },
  { id: "k0", name: "old-app", created_at: "2026-11-01T00:00:00Z", last_used_at: "2026-11-02T00:00:00Z", revoked_at: "2026-11-03T00:00:00Z" },
];
const VIEW = { enabled: true, routes: [{ method: "GET", path: "/api/app/v1/notes" }], keys: KEYS, can_manage: true };

function renderPage(view: Record<string, unknown> = VIEW) {
  const posts: { path: string; body: string }[] = [];
  mockApi(async (req) => {
    const path = new URL(req.url).pathname;
    if (req.method === "GET") return json(200, view);
    posts.push({ path, body: await req.text() });
    if (path === "/api/admin/app-api/keys") return json(200, { id: "k2", name: "ios-app", key: RAW });
    return new Response(null, { status: 204 });
  });
  renderWithQuery(<AppApiPage />, "/admin/app-api", { notice: true });
  return posts;
}

describe("A-213 커스텀 API(사이트 확장 PR1)", () => {
  it("키는_발급_응답에서_한_번만_보이고_알림에도_없다", async () => {
    const posts = renderPage();
    const u = userEvent.setup();
    await u.type(await screen.findByLabelText("키 이름"), "ios-app");
    await u.click(screen.getByRole("button", { name: "키 발급" }));
    expect(await screen.findByTestId("notice")).toHaveTextContent("앱 키를 발급했습니다");
    expect(screen.getByTestId("notice")).not.toHaveTextContent(RAW);
    expect(posts).toEqual([{ path: "/api/admin/app-api/keys", body: JSON.stringify({ name: "ios-app" }) }]);
    expect(await screen.findByText(RAW)).toBeInTheDocument();
    expect(screen.getByText(/다시 볼 수 없습니다/)).toBeInTheDocument();
    // 화면을 다시 열면(목록 응답에는 원문이 없다) 보이지 않는다
    cleanup();
    renderPage();
    expect(await screen.findByText("flutter-android")).toBeInTheDocument();
    expect(screen.queryByText(RAW)).toBeNull();
  });

  it("폐기는_확인_창에서_확인해야_보내고_폐기한_키에는_단추가_없다", async () => {
    const posts = renderPage();
    const row = (await screen.findByText("flutter-android")).closest("tr")!;
    const u = userEvent.setup();
    await u.click(within(row).getByRole("button", { name: "폐기" }));
    const dialog = await screen.findByRole("alertdialog");
    expect(dialog).toHaveTextContent("「flutter-android」 키를 폐기할까요?");
    expect(posts).toEqual([]);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(posts).toEqual([{ path: "/api/admin/app-api/keys/k1/revoke", body: "" }]));
    const old = screen.getByText("old-app").closest("tr")!;
    expect(within(old).queryByRole("button")).toBeNull();
  });

  it("끄기는_확인_창이고_켜기는_바로_보낸다", async () => {
    const posts = renderPage();
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "끄기" }));
    const dialog = await screen.findByRole("alertdialog");
    expect(posts).toEqual([]);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(posts).toEqual([{ path: "/api/admin/app-api", body: JSON.stringify({ enabled: false }) }]));
    cleanup();
    const again = renderPage({ ...VIEW, enabled: false });
    await u.click(await screen.findByRole("button", { name: "켜기" }));
    await waitFor(() => expect(again).toEqual([{ path: "/api/admin/app-api", body: JSON.stringify({ enabled: true }) }]));
  });

  it("사이트_API_가_없으면_없다고_보이고_최고_관리자가_아니면_단추가_없다", async () => {
    renderPage({ ...VIEW, routes: [], can_manage: false });
    expect(await screen.findByText("이 실행 파일에는 사이트 API 가 없습니다")).toBeInTheDocument();
    expect(screen.getByText("커스텀 API 는 최고 관리자만 바꿀 수 있습니다")).toBeInTheDocument();
    expect(screen.queryByRole("button")).toBeNull();
    expect(screen.queryByLabelText("키 이름")).toBeNull();
  });
});
