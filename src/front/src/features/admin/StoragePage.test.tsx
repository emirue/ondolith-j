import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { REAUTH_TYPE } from "@/shared/api/useSave";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { StoragePage } from "./StoragePage";

afterEach(() => vi.unstubAllGlobals());

const SECRET = "fake-secret-key-6f2-not-real";
const REAUTH_PASSWORD = "reauth-pass-fake-2";
const VIEW = {
  backend: "s3",
  endpoint: "https://storage.ondolith.test:9000",
  region: "ap-northeast-2",
  bucket: "uploads-6f2",
  access_key: "fake-access-key-6f2",
  secret_key_set: true,
  secret_key_unreadable: false,
  path_style: true,
  can_manage: true,
};
const problem = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });
const NO_CONTENT = () => new Response(null, { status: 204 });
const REAUTH = () => problem(403, { type: REAUTH_TYPE, status: 403, detail: "비밀번호를 다시 입력하세요" });
const SAVED = "파일 저장소 설정을 저장했습니다";
const VERIFIED = "저장소에 시험 파일을 쓰고, 읽고, 지웠습니다. 이 값으로 저장할 수 있습니다.";

type Post = { path: string; body: unknown };

/** GET 은 view 를, POST 는 차례대로 replies 를 답한다(replies 가 비면 204). 보낸 본문을 모은다. */
function renderStorage(view: Record<string, unknown> = VIEW, replies: (() => Response | Promise<Response>)[] = []) {
  const posts: Post[] = [];
  let gets = 0;
  mockApi(async (req) => {
    const path = new URL(req.url).pathname;
    if (req.method === "GET") {
      gets++;
      return json(200, view);
    }
    const text = await req.text();
    posts.push({ path, body: text ? JSON.parse(text) : undefined });
    return (replies.shift() ?? NO_CONTENT)();
  });
  renderWithQuery(
    <Routes>
      <Route path="/admin/storage" element={<StoragePage />} />
    </Routes>,
    "/admin/storage",
    { notice: true },
  );
  return { posts, gets: () => gets };
}

const heading = () => screen.findByRole("heading", { level: 2, name: "파일 저장소" });
const field = (label: string) => screen.getByLabelText(label);
const save = () => screen.getByRole("button", { name: "저장" });
const verify = () => screen.getByRole("button", { name: "연결 확인" });
const migrate = () => screen.getByRole("button", { name: "버킷으로 옮기기" });
const settle = () => act(() => new Promise((r) => setTimeout(r, 30)));
const pairs = (dl: HTMLElement) => [...dl.querySelectorAll("dt")].map((dt) => [dt.textContent, dt.nextElementSibling?.textContent]);
const paste = async (u: ReturnType<typeof userEvent.setup>, label: string, value: string) => {
  await u.clear(field(label));
  if (value) {
    await u.click(field(label));
    await u.paste(value);
  }
};

describe("파일 저장소 화면", () => {
  it("첫_그리기에_h2_초점과_공개_주소가_없다는_설명", async () => {
    renderStorage();
    expect(await heading()).toHaveFocus();
    expect(await screen.findByText(/버킷이 비공개여도 됩니다/)).toBeInTheDocument();
  });

  it("불러오지_못하면_안내", async () => {
    mockApi(() => json(500, { status: 500 }));
    renderWithQuery(<StoragePage />, "/admin/storage", { notice: true });
    expect(await screen.findByRole("alert")).toHaveTextContent("파일 저장소 설정을 불러오지 못했습니다");
  });

  it("칸_순서와_값_시크릿은_new_password_이고_GET_값으로_채우지_않는다_긴_값이_넘치지_않는다", async () => {
    renderStorage();
    await screen.findByLabelText("엔드포인트");
    const inputs = [...document.querySelectorAll<HTMLInputElement | HTMLSelectElement>("form input, form select")];
    expect(inputs.map((i) => i.labels?.[0]?.textContent)).toEqual(["저장 위치", "엔드포인트", "리전", "버킷", "액세스 키", "시크릿 키", "경로 방식 주소"]);
    const [backend, endpoint, region, bucket, accessKey, secret, pathStyle] = inputs as HTMLInputElement[];
    expect(backend).toHaveValue("s3");
    expect(endpoint).toHaveValue("https://storage.ondolith.test:9000");
    expect(region).toHaveValue("ap-northeast-2");
    expect(bucket).toHaveValue("uploads-6f2");
    expect(accessKey).toHaveValue("fake-access-key-6f2");
    expect(secret).toHaveAttribute("type", "password");
    expect(secret).toHaveAttribute("autocomplete", "new-password");
    expect(secret).toHaveValue("");
    expect(pathStyle).toBeChecked();
    // 320px: 칸은 폭을 따른다(글자가 길어도 화면 밖으로 밀지 않는다)
    for (const i of [backend, endpoint, region, bucket, accessKey, secret]) expect(i.className).toMatch(/\bw-full\b/);
    expect(document.querySelector("form")!.className).toMatch(/\bmin-w-0\b/);
    expect(field("시크릿 키")).toHaveAccessibleDescription(expect.stringContaining("비워 두면 저장된 시크릿 키를 그대로 둡니다"));
  });

  it("열리지_않는_시크릿은_상태_문장이_시크릿_칸의_설명에_든다", async () => {
    renderStorage({ ...VIEW, secret_key_unreadable: true });
    await screen.findByLabelText("시크릿 키");
    expect(field("시크릿 키")).toHaveAccessibleDescription(expect.stringContaining("저장된 시크릿 키를 열 수 없습니다. 다시 입력하세요"));
  });

  it("can_manage_가_거짓이면_폼과_단추_대신_읽기_전용_목록과_안내", async () => {
    renderStorage({ ...VIEW, can_manage: false, endpoint: "", path_style: false, secret_key_set: false });
    await heading();
    await screen.findByText("파일 저장소 설정은 최고 관리자만 바꿀 수 있습니다");
    const dl = document.querySelector<HTMLElement>('dl[aria-label="저장된 값"]')!;
    expect(pairs(dl)).toEqual([
      ["저장 위치", "S3 호환 버킷"],
      ["엔드포인트", "AWS S3 (리전으로 정해짐)"],
      ["리전", "ap-northeast-2"],
      ["버킷", "uploads-6f2"],
      ["액세스 키", "fake-access-key-6f2"],
      ["시크릿 키", "설정되지 않음"],
      ["경로 방식 주소", "아니오"],
    ]);
    expect(dl.querySelectorAll("dd")[1]!.className).toContain("[overflow-wrap:anywhere]");
    expect(screen.getByText("파일 저장소 설정은 최고 관리자만 바꿀 수 있습니다")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "저장" })).toBeNull();
    expect(screen.queryByRole("button", { name: "연결 확인" })).toBeNull();
  });

  it("저장은_두_번_눌러도_POST_하나이고_본문은_일곱_칸_성공하면_알림_다시_읽기_시크릿_칸은_비운다", async () => {
    let answer: (r: Response) => void = () => {};
    const { posts, gets } = renderStorage(VIEW, [() => new Promise<Response>((r) => (answer = r))]);
    await screen.findByLabelText("시크릿 키");
    const u = userEvent.setup();
    await paste(u, "시크릿 키", SECRET);
    fireEvent.click(save());
    fireEvent.click(save());
    await settle();
    expect(posts).toEqual([
      {
        path: "/api/admin/storage",
        body: {
          backend: "s3",
          endpoint: "https://storage.ondolith.test:9000",
          region: "ap-northeast-2",
          bucket: "uploads-6f2",
          access_key: "fake-access-key-6f2",
          secret_key: SECRET,
          path_style: true,
        },
      },
    ]);
    await act(async () => answer(NO_CONTENT()));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent(SAVED));
    await waitFor(() => expect(gets()).toBe(2));
    expect(field("시크릿 키")).toHaveValue("");
  });

  it("연결_확인은_지금_칸의_값으로_보내고_저장하지_않으며_성공_문구", async () => {
    const { posts, gets } = renderStorage();
    await screen.findByLabelText("버킷");
    const u = userEvent.setup();
    await paste(u, "버킷", "other-bucket");
    await u.selectOptions(field("저장 위치"), "local");
    await u.click(verify());
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent(VERIFIED));
    expect(posts).toEqual([
      {
        path: "/api/admin/storage/verify",
        body: expect.objectContaining({ backend: "local", bucket: "other-bucket", secret_key: "" }),
      },
    ]);
    expect(gets()).toBe(1);
  });

  it("연결_확인_거부_422_와_닿지_못함_502_는_서버_문구_알림", async () => {
    const refused = "저장소가 거부했습니다 (NoSuchBucket). 버킷이 없습니다 — 이름과 리전을 확인하세요. 저장하지 않았습니다.";
    const unreachable = "저장소에 닿지 못했습니다. 엔드포인트 주소와 네트워크를 확인하세요. 저장하지 않았습니다.";
    renderStorage(VIEW, [() => problem(422, { status: 422, detail: refused, code: "NoSuchBucket" }), () => problem(502, { status: 502, detail: unreachable })]);
    await screen.findByLabelText("버킷");
    const u = userEvent.setup();
    await u.click(save());
    expect(await screen.findByRole("alert")).toHaveTextContent(refused);
    await u.click(verify());
    await waitFor(() => expect(screen.getByRole("alert")).toHaveTextContent(unreachable));
  });

  it("422_errors_는_칸_옆_오류와_초점", async () => {
    renderStorage(VIEW, [() => problem(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { region: "소문자·숫자·하이픈입니다 (예: ap-northeast-2, auto)" } })]);
    await screen.findByLabelText("리전");
    await userEvent.setup().click(verify());
    const error = await screen.findByText("소문자·숫자·하이픈입니다 (예: ap-northeast-2, auto)");
    await waitFor(() => expect(field("리전")).toHaveFocus());
    expect(field("리전").getAttribute("aria-describedby")).toContain(error.id);
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("재인증_403_이면_대화상자_비밀번호_뒤_원_요청을_한_번_더_보낸다", async () => {
    const { posts } = renderStorage(VIEW, [REAUTH, NO_CONTENT, NO_CONTENT]);
    await screen.findByLabelText("버킷");
    const u = userEvent.setup();
    await u.click(verify());
    const dialog = await screen.findByRole("alertdialog", { name: "연결을 확인할까요?" });
    await u.type(within(dialog).getByLabelText("관리자 비밀번호 재확인"), `${REAUTH_PASSWORD}{Enter}`);
    await waitFor(() => expect(posts.map((p) => p.path)).toEqual(["/api/admin/storage/verify", "/api/admin/reauth", "/api/admin/storage/verify"]));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent(VERIFIED));
  });

  it("옮기기는_묻고_본문_없이_보내며_옮긴_수와_남은_수를_알림", async () => {
    const { posts, gets } = renderStorage(VIEW, [
      () => json(200, { moved: 3, left: 2 }),
      () => json(200, { moved: 2, left: 0 }),
      () => json(200, { moved: 0, left: 0 }),
    ]);
    await screen.findByLabelText("버킷");
    expect(screen.getByText(/옮기기를 누르면 버킷으로 보낸 뒤 서버의 사본을 지웁니다/)).toBeInTheDocument();
    // 6-F3 검토 m-8: 옮기는 동안 설정을 바꾸면 쓰던 클라이언트가 닫힌다
    expect(screen.getByText(/옮기는 중에는 버킷 설정을 바꾸지 마세요/)).toBeInTheDocument();
    const u = userEvent.setup();
    const run = async (notice: string) => {
      await u.click(migrate());
      const dialog = await screen.findByRole("alertdialog", { name: "서버의 파일을 버킷으로 보내고 서버의 사본을 지울까요?" });
      await u.click(within(dialog).getByRole("button", { name: "확인" }));
      await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent(notice));
    };
    await run("3개를 버킷으로 옮겼습니다. 2개가 남았습니다 — 한 번에 40초까지 옮깁니다. 다시 누르세요.");
    await run("2개를 버킷으로 옮겼습니다.");
    await run("옮길 로컬 파일이 없습니다.");
    expect(posts).toEqual([1, 2, 3].map(() => ({ path: "/api/admin/storage/migrate", body: undefined })));
    expect(gets()).toBe(1);
  });

  it("옮기기_거부_422_409_502_와_읽지_못한_폴더_500_은_서버_문구_알림", async () => {
    const details = [
      [422, "먼저 S3 로 저장하세요 — 옮길 곳이 없습니다."],
      [409, "다른 옮기기가 진행 중입니다. 끝난 뒤 다시 누르세요."],
      [502, "3개를 옮겼고 1개는 옮기지 못했습니다 — 옮기지 못한 파일은 로컬에 남아 그대로 보입니다. 잠시 후 다시 누르세요."],
      [500, "2개를 옮겼지만 업로드 폴더 중 1곳을 읽지 못해 그 안의 파일은 옮기지 않았습니다. 서버 로그에서 폴더를 확인해 권한을 고친 뒤 다시 누르세요."],
    ] as const;
    renderStorage(VIEW, details.map(([status, detail]) => () => problem(status, { status, detail })));
    await screen.findByLabelText("버킷");
    const u = userEvent.setup();
    for (const [, detail] of details) {
      await u.click(migrate());
      await u.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "확인" }));
      await waitFor(() => expect(screen.getByRole("alert")).toHaveTextContent(detail));
    }
  });

  it("로컬은_S3_칸이_비어도_보내고_경로_방식을_끄면_false", async () => {
    const { posts } = renderStorage({ ...VIEW, backend: "local", endpoint: "", region: "", bucket: "", access_key: "", secret_key_set: false, path_style: false });
    await screen.findByLabelText("저장 위치");
    expect(field("저장 위치")).toHaveValue("local");
    expect(field("경로 방식 주소")).not.toBeChecked();
    await userEvent.setup().click(save());
    await waitFor(() => expect(posts).toHaveLength(1));
    expect(posts[0]!.body).toEqual({ backend: "local", endpoint: "", region: "", bucket: "", access_key: "", secret_key: "", path_style: false });
  });
});
