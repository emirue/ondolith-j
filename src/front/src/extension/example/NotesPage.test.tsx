import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { REAUTH_TYPE } from "@/shared/api/useSave";
import { NotesPage } from "./NotesPage";

afterEach(() => vi.unstubAllGlobals());

const PASSWORD = "reauth-pass-fake-9";
const problem = (status: number, body: unknown) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });

/** 사이트 예제 화면(사이트 확장 스펙 PR2). src/extension/api.ts 만 써서 코어와 같은 저장 알림·재확인·CSRF 를 받는다. */
describe("사이트 예제 — 메모", () => {
  it("목록을 읽고, 저장하면 CSRF 머리글을 붙여 보내고 알림이 뜬 뒤 다시 읽는다", async () => {
    document.cookie = "XSRF-TOKEN=t-site";
    const notes = [{ id: 1, body: "첫 메모" }];
    const sent: { method: string; csrf: string | null; body: string }[] = [];
    mockApi(async (req) => {
      if (req.method === "GET") return json(200, { notes });
      sent.push({ method: req.method, csrf: req.headers.get("X-XSRF-TOKEN"), body: await req.text() });
      notes.push({ id: 2, body: "새 메모" });
      return new Response(null, { status: 204 });
    });
    renderWithQuery(<NotesPage />, "/admin/site/notes", { notice: true });
    expect(await screen.findByText("첫 메모")).toBeInTheDocument();
    const user = userEvent.setup();
    await user.type(screen.getByLabelText("메모"), "새 메모");
    await user.click(screen.getByRole("button", { name: "메모 저장" }));
    expect(await screen.findByTestId("notice")).toHaveTextContent("메모를 저장했습니다");
    expect(sent).toEqual([{ method: "POST", csrf: "t-site", body: JSON.stringify({ body: "새 메모" }) }]);
    expect(await within(screen.getByRole("list", { name: "메모 목록" })).findByText("새 메모")).toBeInTheDocument();
  });

  it("권한이 없으면(403) 「권한이 없습니다」", async () => {
    mockApi(() => problem(403, { status: 403, title: "Forbidden" }));
    renderWithQuery(<NotesPage />, "/admin/site/notes", { notice: true });
    expect(await screen.findByText("권한이 없습니다")).toBeInTheDocument();
    expect(screen.queryByRole("list", { name: "메모 목록" })).toBeNull();
  });

  it("재확인 창이 닫혀 있으면 비밀번호를 묻고 같은 요청을 다시 보낸다", async () => {
    const posts: string[] = [];
    let reauthed = false;
    mockApi(async (req) => {
      const path = new URL(req.url).pathname;
      if (req.method === "GET") return json(200, { notes: [] });
      posts.push(`${path} ${await req.text()}`);
      if (path === "/api/admin/reauth") {
        reauthed = true;
        return new Response(null, { status: 204 });
      }
      return reauthed ? new Response(null, { status: 204 }) : problem(403, { type: REAUTH_TYPE, status: 403 });
    });
    renderWithQuery(<NotesPage />, "/admin/site/notes", { notice: true });
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText("메모"), "다시");
    await user.click(screen.getByRole("button", { name: "메모 저장" }));
    const dialog = await screen.findByRole("alertdialog");
    await user.type(within(dialog).getByLabelText("관리자 비밀번호 재확인"), PASSWORD);
    await user.click(within(dialog).getByRole("button", { name: "확인" }));
    expect(await screen.findByTestId("notice")).toHaveTextContent("메모를 저장했습니다");
    expect(posts).toEqual([
      `/api/admin/site/notes ${JSON.stringify({ body: "다시" })}`,
      `/api/admin/reauth ${JSON.stringify({ password: PASSWORD })}`,
      `/api/admin/site/notes ${JSON.stringify({ body: "다시" })}`,
    ]);
  });
});
