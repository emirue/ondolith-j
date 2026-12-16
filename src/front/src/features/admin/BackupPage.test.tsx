import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { REAUTH_TYPE } from "@/shared/api/useSave";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { BackupPage } from "./BackupPage";

afterEach(() => vi.unstubAllGlobals());

const ID = "20261216-101112-123";
const FILE = { id: ID, size: 3 * 1024 * 1024, created_at: "2026-12-16T01:11:12Z" };
const IDLE = { state: "idle", error: null, files: [FILE] };
const problem = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });
const NO_CONTENT = () => new Response(null, { status: 204 });
const REAUTH = () => problem(403, { type: REAUTH_TYPE, status: 403, detail: "비밀번호를 다시 입력하세요" });

type Opts = { lists?: unknown[]; posts?: (() => Response)[] };

/**
 * GET 목록은 lists 를 차례로(끝나면 마지막 것을 되풀이 — 함수면 그 응답, 아니면 200 몸), POST 는 posts 를 차례로 답한다(없으면 만들기 202·그 밖 204).
 * 보낸 요청을 차례로 모은다.
 */
function renderBackup({ lists = [IDLE], posts = [] }: Opts = {}) {
  const sent: string[] = [];
  let list = 0;
  let post = 0;
  const assign = vi.fn();
  // 파일 받기는 문서 이동이다. jsdom 의 location.assign 은 다시 정의할 수 없다 — location 을 통째로 바꾼다(CheckoutPage.test 와 같다)
  vi.stubGlobal("location", { ...window.location, assign });
  mockApi((req) => {
    const path = new URL(req.url).pathname;
    sent.push(`${req.method} ${path}`);
    if (req.method === "GET" && path === "/api/admin/backups") {
      const next = lists[Math.min(list++, lists.length - 1)];
      return typeof next === "function" ? next() : json(200, next);
    }
    const r = posts[post++];
    return r ? r() : path === "/api/admin/backups" ? json(202, { id: ID }) : NO_CONTENT();
  });
  renderWithQuery(
    <Routes>
      <Route path="/admin/backup" element={<BackupPage intervalMs={10} />} />
    </Routes>,
    "/admin/backup",
    { notice: true },
  );
  return { sent, assign };
}

const gets = (sent: string[]) => sent.filter((s) => s === "GET /api/admin/backups").length;

describe("백업 내려받기(A-604)", () => {
  it("경고와_묶음_목록을_보이고_줄마다_내려받기_단추가_있다", async () => {
    renderBackup();
    const row = (await screen.findByText("3.0 MiB")).closest("tr")!;
    expect(within(row).getByText(new Date(FILE.created_at).toLocaleString())).toBeInTheDocument();
    expect(within(row).getByRole("button", { name: "내려받기" })).toBeInTheDocument();
    const warning = screen.getByRole("note");
    expect(warning).toHaveTextContent("암호화하지 않습니다");
    expect(warning).toHaveTextContent("비밀번호 해시");
    expect(warning).toHaveTextContent("seal.key");
    expect(warning).toHaveTextContent("봉인된 값");
    expect(warning).toHaveTextContent("docs/deploy.md 9절");
  });

  it("만들기는_POST_뒤_알리고_만드는_중에만_다시_읽다가_끝나면_멈춘다", async () => {
    const running = { state: "running", error: null, files: [FILE] };
    const done = { state: "done", error: null, files: [{ ...FILE, id: "20261216-111111-111" }, FILE] };
    const { sent } = renderBackup({ lists: [IDLE, running, running, done] });
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "지금 백업 만들기" }));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("백업을 만들기 시작했습니다"));
    expect(sent).toContain("POST /api/admin/backups");
    await screen.findByText("백업을 만드는 중입니다…");
    await screen.findByText("백업을 다 만들었습니다");
    expect(screen.getAllByRole("button", { name: "내려받기" })).toHaveLength(2);
    // 끝나면 다시 읽지 않는다(간격 10ms 의 몇 배를 기다려도 그대로)
    const after = gets(sent);
    await new Promise((r) => setTimeout(r, 100));
    expect(gets(sent)).toBe(after);
  });

  it("처음부터_idle_이면_다시_읽지_않는다", async () => {
    const { sent } = renderBackup();
    await screen.findByText("3.0 MiB");
    await new Promise((r) => setTimeout(r, 100));
    expect(gets(sent)).toBe(1);
  });

  it("만드는_중의_만들기는_서버_문구를_알린다", async () => {
    renderBackup({ posts: [() => problem(409, { status: 409, detail: "다른 백업을 만드는 중입니다. 끝난 뒤 다시 시도하세요." })] });
    await userEvent.setup().click(await screen.findByRole("button", { name: "지금 백업 만들기" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("다른 백업을 만드는 중입니다. 끝난 뒤 다시 시도하세요.");
  });

  it("마지막_만들기가_실패했으면_원인을_알린다", async () => {
    renderBackup({ lists: [{ state: "failed", error: "pg_dump 를 실행하지 못했습니다(pg_dump).", files: [] }] });
    expect(await screen.findByRole("alert")).toHaveTextContent("백업을 만들지 못했습니다: pg_dump 를 실행하지 못했습니다(pg_dump).");
    expect(screen.getByText("아직 만든 백업이 없습니다")).toBeInTheDocument();
  });

  it("내려받기는_허락_POST_뒤_파일_주소로_한_번_옮긴다", async () => {
    const { sent, assign } = renderBackup();
    await userEvent.setup().click(await screen.findByRole("button", { name: "내려받기" }));
    await waitFor(() => expect(assign).toHaveBeenCalledExactlyOnceWith(`/api/admin/backups/${ID}`));
    expect(sent).toContain(`POST /api/admin/backups/${ID}/download`);
    expect(screen.getByTestId("notice")).toHaveTextContent("내려받기를 시작합니다");
  });

  it("허락이_재인증을_물으면_비밀번호를_받아_다시_보낸_뒤에만_옮긴다", async () => {
    const { sent, assign } = renderBackup({ posts: [REAUTH, NO_CONTENT, NO_CONTENT] });
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "내려받기" }));
    const dialog = await screen.findByRole("alertdialog");
    expect(assign).not.toHaveBeenCalled();
    await u.type(within(dialog).getByLabelText("관리자 비밀번호 재확인"), "reauth-pass-fake-3{Enter}");
    await waitFor(() => expect(assign).toHaveBeenCalledExactlyOnceWith(`/api/admin/backups/${ID}`));
    expect(sent.filter((s) => s.startsWith("POST"))).toEqual([
      `POST /api/admin/backups/${ID}/download`,
      "POST /api/admin/reauth",
      `POST /api/admin/backups/${ID}/download`,
    ]);
  });

  it("superuser_가_아니면_권한_없음이고_만들기_단추가_없다", async () => {
    renderBackup({ lists: [() => problem(403, { status: 403, detail: "백업은 「관리자」 역할만 할 수 있습니다." })] });
    expect(await screen.findByText("권한이 없습니다")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "지금 백업 만들기" })).toBeNull();
  });
});
