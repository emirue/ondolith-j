import { useQueryClient, type QueryClient } from "@tanstack/react-query";
import { act, cleanup, fireEvent, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, LocationProbe, mockApi, renderWithQuery } from "@/test-api";
import { MeDeletePage } from "./MeDeletePage";

afterEach(() => vi.unstubAllGlobals());

const ME = { user: { email: "member@ondolith.test", display_name: "회원" }, can: {} };
const PASSWORD = "withdraw-pass-5d3a";
const ORDER_NOTE = "주문 내역을 볼 수 없게 되고, 주문 기록은 남습니다. 진행 중인 주문의 취소·반품·교환 신청을 온라인으로 할 수 없게 됩니다. 탈퇴 전에 끝내세요.";
const path = (req: Request) => new URL(req.url).pathname;
const isSave = (req: Request) => path(req) === "/api/me/withdraw";

let client: QueryClient;
function Grab() {
  client = useQueryClient();
  return null;
}

function renderPage(handler: (req: Request) => Response | Promise<Response>, { me = ME as unknown, site = { order_view: false } as Record<string, unknown> } = {}) {
  const f = mockApi((req) => (path(req) === "/api/me" ? json(200, me) : path(req) === "/api/site" ? json(200, site) : handler(req)));
  renderWithQuery(
    <>
      <Grab />
      <Routes>
        <Route path="/me/delete" element={<MeDeletePage />} />
        <Route path="*" element={<LocationProbe />} />
      </Routes>
    </>,
    "/me/delete",
    { notice: true },
  );
  return f;
}

const saves = (f: ReturnType<typeof mockApi>) => f.mock.calls.filter(([r]) => isSave(r));
const password = () => screen.findByLabelText("비밀번호");
const understood = () => screen.getByRole("checkbox", { name: "스스로는 되돌릴 수 없음을 이해했습니다" });
const submit = () => screen.getByRole("button", { name: /^(탈퇴|처리 중…)$/ });
const settle = () => act(() => new Promise((r) => setTimeout(r, 20)));

async function fill() {
  fireEvent.change(await password(), { target: { value: PASSWORD } });
  fireEvent.click(understood());
}

describe("/me/delete 화면(P-110)", () => {
  it("P3J_10_로그인_전이면_login_next_me_delete", async () => {
    renderPage(() => json(500, {}), { me: { user: null, can: {} } });
    expect(await screen.findByTestId("location")).toHaveTextContent("/login?next=%2Fme%2Fdelete");
  });

  it("P3J_10_체크_전에는_제출이_disabled_이고_요청_0", async () => {
    const f = renderPage(() => new Response(null, { status: 204 }));
    const u = userEvent.setup();
    expect(screen.getByRole("heading", { level: 1, name: "회원 탈퇴" })).toHaveFocus();
    const input = await password();
    expect(input).toHaveAttribute("type", "password");
    expect(input).toHaveAttribute("autocomplete", "current-password");
    await u.type(input, PASSWORD);
    expect(understood()).not.toBeChecked();
    expect(submit()).toBeDisabled();
    await u.click(submit());
    await u.type(input, "{Enter}");
    await settle();
    expect(saves(f)).toHaveLength(0);
    await u.click(understood());
    expect(submit()).toBeEnabled();
  });

  it("P3J_10_성공하면_shop_캐시가_지워지고_홈에서_탈퇴했습니다", async () => {
    const f = renderPage(() => new Response(null, { status: 204 }));
    await fill();
    act(() => client.setQueryData(["shop", "cart"], { items: [{ id: "x" }], total: 0, over_limit: false }));
    fireEvent.click(submit());
    await waitFor(() => expect(screen.getByTestId("location")).toHaveTextContent(/^\/$/));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("탈퇴했습니다"));
    expect(saves(f)).toHaveLength(1);
    const [req] = saves(f)[0];
    expect(req.method).toBe("POST");
    expect(await req.clone().json()).toEqual({ password: PASSWORD });
    expect(client.getQueryData(["shop", "cart"])).toBeUndefined();
  });

  it("P3J_10_주문_문장은_order_view_일_때만", async () => {
    renderPage(() => json(500, {}), { site: { order_view: true } });
    expect(await screen.findByText(ORDER_NOTE)).toBeInTheDocument();
    for (const note of [
      "탈퇴하면 로그인할 수 없고, 스스로는 되돌릴 수 없습니다. 같은 이메일로 다시 가입할 수 없습니다.",
      "이메일·이름 등 계정 정보는 지워지지 않습니다. 삭제는 관리자에게 요청하세요.",
      "쓴 글은 남습니다. 다시 쓰려면 사이트 관리자에게 문의하세요.",
    ]) {
      expect(screen.getByText(note)).toBeInTheDocument();
    }
    cleanup();
    vi.unstubAllGlobals();
    const f = renderPage(() => json(500, {}), { site: { order_view: false } });
    await password();
    await waitFor(() => expect(f.mock.calls.some(([r]) => path(r) === "/api/site")).toBe(true));
    await settle();
    expect(screen.getByText("쓴 글은 남습니다. 다시 쓰려면 사이트 관리자에게 문의하세요.")).toBeInTheDocument();
    expect(screen.queryByText(ORDER_NOTE)).toBeNull();
  });

  it.each([
    ["409", () => json(409, { status: 409, detail: "마지막 관리자 계정은 탈퇴할 수 없습니다" }), "마지막 관리자 계정은 탈퇴할 수 없습니다"],
    ["429", () => json(429, { status: 429, detail: "잠시 뒤 다시 시도하세요" }), "잠시 뒤 다시 시도하세요"],
  ])("P3J_10_409_422_429_문구_%s_는_알림이_초점이고_화면에_남는다", async (_name, handler, message) => {
    renderPage(handler);
    await fill();
    fireEvent.click(submit());
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent(message);
    expect(alert).toHaveFocus();
    expect(screen.queryByTestId("location")).toBeNull();
    expect(await password()).toHaveValue(PASSWORD);
  });

  it("P3J_10_409_422_429_문구_422_는_비밀번호_칸_오류와_초점", async () => {
    renderPage(() => json(422, { status: 422, errors: { password: "비밀번호가 올바르지 않습니다" } }));
    await fill();
    fireEvent.click(submit());
    const input = await password();
    await waitFor(() => expect(input).toHaveAccessibleDescription("비밀번호가 올바르지 않습니다"));
    await waitFor(() => expect(input).toHaveFocus());
    expect(input).toHaveAttribute("aria-invalid", "true");
    expect(screen.queryByRole("alert")).toBeNull();
  });
});
