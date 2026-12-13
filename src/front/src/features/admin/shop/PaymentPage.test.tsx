import { act, cleanup, screen, waitFor } from "@testing-library/react";
import userEvent, { type UserEvent } from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { PaymentPage } from "./PaymentPage";

afterEach(() => vi.unstubAllGlobals());

const CLIENT = "test_ck_FAKE00000000000000";
const SECRET = "test_sk_FAKE00000000000001";
const VIEW = { provider: "toss", client_key: CLIENT, secret_key_set: true, mode: "test", state: "configured", can_manage: true };
const WIDGET = "결제창(구버전)·API 개별 연동 키(…_ck_…/…_sk_…)를 넣으세요";

type Post = { path: string; body: string };

/** GET 은 view 를, POST 는 path 마다 replies 가 답한다(없으면 저장 204·확인 accepted). 보낸 몸을 글자로 모은다. */
function renderPayment(view: Record<string, unknown> = VIEW, replies: Record<string, (() => Response)[]> = {}) {
  const posts: Post[] = [];
  let gets = 0;
  mockApi(async (req) => {
    const path = new URL(req.url).pathname;
    if (req.method === "GET") {
      gets++;
      return json(200, view);
    }
    posts.push({ path, body: await req.text() });
    const next = replies[path]?.shift();
    if (next) return next();
    return path.endsWith("/verify") ? json(200, { result: "accepted" }) : new Response(null, { status: 204 });
  });
  renderWithQuery(<PaymentPage />, "/admin/shop/payment", { notice: true });
  return { posts, gets: () => gets };
}

const field = (label: string) => screen.getByLabelText(label) as HTMLInputElement;
const settle = () => act(() => new Promise((r) => setTimeout(r, 30)));
async function put(u: UserEvent, label: string, value: string) {
  await u.clear(field(label));
  await u.click(field(label));
  await u.paste(value);
}

describe("결제 설정(A-209)", () => {
  it("P3D_21_시크릿_칸은_늘_비고_저장_뒤에도_비며_응답에_없는_값을_그리지_않는다", async () => {
    // 서버 응답에는 시크릿이 없다. 혹시 칸이 실려 와도 그리지 않는다
    const LEAK = "test_sk_FAKELEAK0000000000";
    const { posts, gets } = renderPayment({ ...VIEW, secret_key: LEAK });
    expect(await screen.findByRole("heading", { level: 2, name: "결제 설정" })).toHaveFocus();
    const secret = (await screen.findByLabelText("시크릿 키")) as HTMLInputElement;
    expect(secret).toHaveAttribute("type", "password");
    expect(secret).toHaveAttribute("autocomplete", "new-password");
    expect(secret).toHaveValue("");
    expect(secret).toHaveAccessibleDescription("저장됨 — 바꿀 때만 입력");
    expect(field("클라이언트 키")).toHaveValue(CLIENT);
    expect(document.body.textContent).not.toContain(LEAK);
    expect([...document.querySelectorAll("input")].map((i) => i.value)).not.toContain(LEAK);
    const u = userEvent.setup();
    await put(u, "시크릿 키", SECRET);
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(posts).toHaveLength(1));
    expect(posts[0]!.path).toBe("/api/admin/shop/payment");
    expect(JSON.parse(posts[0]!.body)).toEqual({ provider: "toss", client_key: CLIENT, secret_key: SECRET });
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("결제 설정을 저장했습니다"));
    expect(field("시크릿 키")).toHaveValue("");
    await waitFor(() => expect(gets()).toBe(2));
    // 비운 채 저장하면 빈 글자 — 서버가 「그대로」로 읽는다
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(posts).toHaveLength(2));
    expect(JSON.parse(posts[1]!.body)).toEqual({ provider: "toss", client_key: CLIENT, secret_key: "" });
  });

  it("P3D_21_위젯_키는_칸_오류이고_보내지_않는다", async () => {
    const { posts } = renderPayment();
    await screen.findByLabelText("시크릿 키");
    const u = userEvent.setup();
    await put(u, "클라이언트 키", "test_gck_FAKE0000000000000");
    await put(u, "시크릿 키", "test_gsk_FAKE0000000000000");
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(field("클라이언트 키")).toHaveAccessibleDescription(WIDGET));
    expect(field("시크릿 키")).toHaveAccessibleDescription(expect.stringContaining(WIDGET));
    expect(field("클라이언트 키")).toHaveFocus();
    await settle();
    expect(posts).toEqual([]);
  });

  it("P3D_21_can_manage_거짓이면_칸과_저장이_꺼지고_최고_관리자만_저장할_수_있습니다", async () => {
    renderPayment({ ...VIEW, can_manage: false });
    expect(await screen.findByText("최고 관리자만 저장할 수 있습니다")).toBeInTheDocument();
    expect(screen.getByLabelText("결제사")).toBeDisabled();
    expect(field("클라이언트 키")).toBeDisabled();
    expect(field("시크릿 키")).toBeDisabled();
    expect(screen.getByRole("button", { name: "저장" })).toBeDisabled();
    // 연결 확인은 settings.update 면 누구나(PD-10)
    expect(screen.getByRole("button", { name: "연결 확인" })).toBeEnabled();
  });

  it("P3D_21_상태_표지_넷과_테스트_키_표지", async () => {
    const cases: [Record<string, unknown>, string, boolean][] = [
      [{ provider: "", client_key: "", secret_key_set: false, mode: null, state: "disabled" }, "사용 안 함", false],
      [{ client_key: "", secret_key_set: true, mode: null, state: "missing" }, "키 없음", false],
      [{ state: "unreadable" }, "열 수 없음", true],
      [{}, "사용 중", true],
      [{ client_key: "live_ck_FAKE00000000000000", mode: "live" }, "사용 중", false],
    ];
    for (const [over, state, test] of cases) {
      renderPayment({ ...VIEW, ...over });
      expect(await screen.findByText(`상태: ${state}`), state).toBeInTheDocument();
      expect(screen.queryByText("테스트 키"), `${state} ${test}`)[test ? "toBeInTheDocument" : "toBeNull"]();
      cleanup();
      vi.unstubAllGlobals();
    }
  });

  it("P3D_21_연결_확인_세_문구는_role_status", async () => {
    const verify = "/api/admin/shop/payment/verify";
    const { posts } = renderPayment(VIEW, {
      [verify]: [() => json(200, { result: "accepted" }), () => json(200, { result: "rejected" }), () => json(200, { result: "unreachable" })],
    });
    const u = userEvent.setup();
    await screen.findByRole("button", { name: "연결 확인" });
    // 저장 알림 칸(notice)도 status 다 — 연결 확인 구역의 것만 본다. 구역 status 는 처음부터 빈 채로 있다
    const status = screen.getAllByRole("status").find((s) => s.dataset.testid !== "notice")!;
    expect(status).toHaveTextContent("");
    for (const text of ["연결되었습니다", "키가 거부되었습니다", "토스에 닿지 못했습니다"]) {
      await u.click(screen.getByRole("button", { name: "연결 확인" }));
      await waitFor(() => expect(status).toHaveTextContent(text));
      expect(screen.queryByRole("alert")).toBeNull();
    }
    expect(posts.map((p) => p.path)).toEqual([verify, verify, verify]);
  });

  it("P3E_13_보안_키_칸은_늘_비고_저장됨이면_바꿀_때만_입력_문구", async () => {
    const GUIDE = "개발자센터 API 키 메뉴의 보안 키. 웹훅 서명 검증에만 쓰고, 연결 확인으로는 확인하지 못합니다. 비워 두면 웹훅을 받지 않습니다(결제는 됩니다).";
    // 응답에는 보안 키가 없다. 혹시 칸이 실려 와도 그리지 않는다
    const LEAK = "0b".repeat(32);
    const { posts, gets } = renderPayment({ ...VIEW, webhook_key_set: true, webhook_key: LEAK });
    const key = (await screen.findByLabelText("웹훅 보안 키")) as HTMLInputElement;
    expect(key).toHaveAttribute("type", "password");
    expect(key).toHaveAttribute("autocomplete", "new-password");
    expect(key).toHaveValue("");
    expect(key).toHaveAccessibleDescription(expect.stringContaining("저장됨 — 바꿀 때만 입력"));
    expect(key).toHaveAccessibleDescription(expect.stringContaining(GUIDE));
    expect(document.body.textContent).not.toContain(LEAK);
    const u = userEvent.setup();
    await put(u, "웹훅 보안 키", "fa4e".repeat(16));
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(posts).toHaveLength(1));
    expect(JSON.parse(posts[0]!.body)).toEqual({ provider: "toss", client_key: CLIENT, secret_key: "", webhook_key: "fa4e".repeat(16) });
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("결제 설정을 저장했습니다"));
    expect(field("웹훅 보안 키")).toHaveValue("");
    await waitFor(() => expect(gets()).toBe(2));
    cleanup();
    vi.unstubAllGlobals();
    // 저장되지 않았으면 「저장됨」이 없다
    renderPayment({ ...VIEW, webhook_key_set: false });
    const empty = await screen.findByLabelText("웹훅 보안 키");
    expect(empty).toHaveAccessibleDescription(expect.stringContaining(GUIDE));
    expect(empty).not.toHaveAccessibleDescription(expect.stringContaining("저장됨"));
  });

  it("P3E_13_보안_키_64자_hex_가_아니면_칸_오류이고_보내지_않는다", async () => {
    const { posts } = renderPayment();
    await screen.findByLabelText("웹훅 보안 키");
    const u = userEvent.setup();
    for (const bad of ["0b".repeat(31) + "0", "0b".repeat(32) + "0", "zz".repeat(32)]) {
      await put(u, "웹훅 보안 키", bad);
      await u.click(screen.getByRole("button", { name: "저장" }));
      await waitFor(() => expect(field("웹훅 보안 키")).toHaveAccessibleDescription(expect.stringContaining("보안 키는 64자 16진수입니다")));
      expect(field("웹훅 보안 키")).toHaveFocus();
    }
    await settle();
    expect(posts).toEqual([]);
    // 대문자 16진수는 그대로 보낸다(Review Focus 5)
    await put(u, "웹훅 보안 키", "FA4E".repeat(16));
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(posts).toHaveLength(1));
    expect(JSON.parse(posts[0]!.body).webhook_key).toBe("FA4E".repeat(16));
  });

  it("연결_확인은_저장된_키로_한다는_문구이고_요청_본문이_없다", async () => {
    // Review Focus 5: 키를 고친 뒤 저장하지 않고 누른다 — 폼 값을 보내지 않는다
    const { posts } = renderPayment(VIEW, {
      "/api/admin/shop/payment/verify": [() => json(409, { status: 409, detail: "결제 설정을 먼저 저장하세요" })],
    });
    expect(await screen.findByText("연결 확인은 저장된 키로 합니다")).toBeInTheDocument();
    const u = userEvent.setup();
    await put(u, "클라이언트 키", "test_ck_FAKE99999999999999");
    await put(u, "시크릿 키", "test_sk_FAKE99999999999999");
    await u.click(screen.getByRole("button", { name: "연결 확인" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("결제 설정을 먼저 저장하세요");
    expect(posts).toEqual([{ path: "/api/admin/shop/payment/verify", body: "" }]);
  });
});
