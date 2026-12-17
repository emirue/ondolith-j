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
  const bodies: unknown[] = [];
  let list = 0;
  let post = 0;
  const assign = vi.fn();
  // 파일 받기는 문서 이동이다. jsdom 의 location.assign 은 다시 정의할 수 없다 — location 을 통째로 바꾼다(CheckoutPage.test 와 같다)
  vi.stubGlobal("location", { ...window.location, assign });
  mockApi(async (req) => {
    const path = new URL(req.url).pathname;
    sent.push(`${req.method} ${path}`);
    if (path === "/api/admin/backups/auto") bodies.push(await req.json());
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
  return { sent, assign, bodies };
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
    // 6-F2: 버킷에 둔 업로드는 묶음 밖이다(U3 (ㄱ) — 덤프 + 버킷 버전 관리)
    expect(warning).toHaveTextContent("버킷에 둔 파일은 백업 파일에 들어가지 않습니다");
    expect(warning).toHaveTextContent("버전 관리");
    // 6-F4: S3 면 자동 백업은 버킷의 backups/ 로 가고 앱이 지우지 않는다(FR-722) — 수명 주기 규칙은 그 접두사에만
    expect(warning).toHaveTextContent("자동 백업은 그 버킷의 backups/ 에 올라가고 이 서버에는 남지 않습니다");
    expect(warning).toHaveTextContent("버킷의 백업은 앱이 지우지 않습니다");
    expect(warning).toHaveTextContent("backups/ 접두사에만 수명 주기 규칙");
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

const AUTO = {
  enabled: true,
  hour: 3,
  keep: 7,
  zone: "Asia/Seoul",
  last_at: "2026-12-15T18:00:00Z",
  last_where: "버킷 backups/ondolith-j-backup-20261216-030000-000-auto.zip",
  next_at: "2026-12-16T18:00:00Z",
  failed_at: null,
  failure: null,
  stale: false,
};
const AUTO_FILE = { id: "20261216-030000-000-auto", size: 2 * 1024 * 1024, created_at: "2026-12-15T18:00:05Z", auto: true };
const WITH_AUTO = { state: "idle", error: null, files: [AUTO_FILE, { ...FILE, auto: false }], auto: AUTO };
const seoul = (at: string) => `${new Date(at).toLocaleString(undefined, { timeZone: "Asia/Seoul" })} (Asia/Seoul)`;

describe("자동 백업(A-604, 6-E)", () => {
  it("설정과_서버_시계의_마지막_다음_시각과_묶음_종류를_보인다", async () => {
    renderBackup({ lists: [WITH_AUTO] });
    const auto = await screen.findByRole("group", { name: "자동 백업" });
    expect(within(auto).getByRole("checkbox", { name: "자동 백업 켜기" })).toBeChecked();
    expect(within(auto).getByRole("combobox", { name: /시각/ })).toHaveValue("3");
    expect(within(auto).getByRole("combobox", { name: /시각/ })).toHaveAccessibleName(expect.stringContaining("Asia/Seoul"));
    expect(within(auto).getByRole("spinbutton", { name: "보관 개수" })).toHaveValue(7);
    // FR-722: 마지막 묶음이 간 곳(서버 또는 버킷)
    expect(auto).toHaveTextContent(`마지막 자동 백업: ${seoul(AUTO.last_at)} · ${AUTO.last_where}`);
    expect(auto).toHaveTextContent(`다음 예정: ${seoul(AUTO.next_at)}`);
    // 같은 디스크라 디스크 고장에는 소용없다 — 보관 개수는 자동 묶음만 센다
    expect(auto).toHaveTextContent("같은 디스크");
    expect(auto).toHaveTextContent("수동으로 만든 백업은 지우지 않습니다");
    expect(screen.queryByRole("alert")).toBeNull();
    const rows = within(screen.getByRole("table", { name: "백업 파일" })).getAllByRole("row");
    expect(within(rows[0]!).getAllByRole("columnheader").map((h) => h.textContent)).toEqual(["만든 시각", "종류", "크기", ""]);
    expect(within(rows[1]!).getByText("자동")).toBeInTheDocument();
    expect(within(rows[2]!).getByText("수동")).toBeInTheDocument();
  });

  it("꺼져_있으면_다음_예정_대신_꺼짐이고_한_번도_없으면_아직_없음", async () => {
    renderBackup({ lists: [{ ...WITH_AUTO, auto: { ...AUTO, enabled: false, next_at: null, last_at: null } }] });
    const auto = await screen.findByRole("group", { name: "자동 백업" });
    expect(within(auto).getByRole("checkbox", { name: "자동 백업 켜기" })).not.toBeChecked();
    expect(auto).toHaveTextContent("마지막 자동 백업: 아직 없습니다");
    expect(auto).toHaveTextContent("자동 백업이 꺼져 있습니다");
    expect(auto).not.toHaveTextContent("다음 예정");
  });

  it("마지막_자동_백업이_실패했으면_시각과_요약을_알린다", async () => {
    const failure = "pg_dump 가 실패했습니다(종료 3). 자세한 내용은 서버 로그를 보세요";
    renderBackup({ lists: [{ ...WITH_AUTO, auto: { ...AUTO, failed_at: "2026-12-16T18:00:00Z", failure } }] });
    expect(await screen.findByRole("alert")).toHaveTextContent(`마지막 자동 백업이 실패했습니다(${seoul("2026-12-16T18:00:00Z")}): ${failure}`);
  });

  it("켜_두었는데_이틀_넘게_자동_백업이_없으면_알린다", async () => {
    renderBackup({ lists: [{ ...WITH_AUTO, auto: { ...AUTO, stale: true } }] });
    expect(await screen.findByRole("alert")).toHaveTextContent("자동 백업을 켜 두었는데 이틀 넘게 만든 백업이 없습니다. 작업 로그에서 「자동 백업」 실패를 확인하세요.");
  });

  it("저장은_켜기_시각_보관_개수를_숫자로_보내고_알린_뒤_다시_읽는다", async () => {
    const { sent, bodies } = renderBackup({ lists: [WITH_AUTO] });
    const u = userEvent.setup();
    const auto = await screen.findByRole("group", { name: "자동 백업" });
    await u.click(within(auto).getByRole("checkbox", { name: "자동 백업 켜기" }));
    await u.selectOptions(within(auto).getByRole("combobox", { name: /시각/ }), "23");
    const keep = within(auto).getByRole("spinbutton", { name: "보관 개수" });
    await u.clear(keep);
    await u.type(keep, "30");
    const before = gets(sent);
    await u.click(within(auto).getByRole("button", { name: "자동 백업 설정 저장" }));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("자동 백업 설정을 저장했습니다"));
    expect(bodies).toEqual([{ enabled: false, hour: 23, keep: 30 }]);
    await waitFor(() => expect(gets(sent)).toBeGreaterThan(before));
  });

  it("범위_밖이면_칸_옆에_서버_문구를_보인다", async () => {
    renderBackup({
      lists: [WITH_AUTO],
      posts: [() => problem(422, { status: 422, errors: { keep: "1~30개 사이로 정하세요" } })],
    });
    const u = userEvent.setup();
    const auto = await screen.findByRole("group", { name: "자동 백업" });
    const keep = within(auto).getByRole("spinbutton", { name: "보관 개수" });
    await u.clear(keep);
    await u.type(keep, "31");
    await u.click(within(auto).getByRole("button", { name: "자동 백업 설정 저장" }));
    expect(await within(auto).findByText("1~30개 사이로 정하세요")).toBeInTheDocument();
    expect(keep).toHaveAttribute("aria-invalid", "true");
    expect(keep).toHaveAccessibleDescription(expect.stringContaining("1~30개 사이로 정하세요"));
  });

  it("재인증을_물으면_비밀번호를_받아_다시_보낸다", async () => {
    const { sent } = renderBackup({ lists: [WITH_AUTO], posts: [REAUTH, NO_CONTENT, NO_CONTENT] });
    const u = userEvent.setup();
    const auto = await screen.findByRole("group", { name: "자동 백업" });
    await u.click(within(auto).getByRole("button", { name: "자동 백업 설정 저장" }));
    const dialog = await screen.findByRole("alertdialog");
    await u.type(within(dialog).getByLabelText("관리자 비밀번호 재확인"), "reauth-pass-fake-4{Enter}");
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("자동 백업 설정을 저장했습니다"));
    expect(sent.filter((s) => s.startsWith("POST"))).toEqual(["POST /api/admin/backups/auto", "POST /api/admin/reauth", "POST /api/admin/backups/auto"]);
  });
});
