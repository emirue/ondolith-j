import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { UserFieldsPage } from "./UserFieldsPage";

afterEach(() => vi.unstubAllGlobals());

const F1 = "00000000-0000-4000-8000-0000000000e1";
const F2 = "00000000-0000-4000-8000-0000000000e2";
const REGION = { id: F1, key: "region", label: "<b>x</b>", type: "select", required: true, options: ["서울", "부산"], sort_order: 0 };
const NOTE = { id: F2, key: "note", label: "메모", type: "text", required: false, options: [], sort_order: 1 };
const CHANGE = "키나 타입을 바꾸면 회원이 넣은 값이 화면에 보이지 않거나 새 타입과 맞지 않을 수 있습니다. 값은 지우지 않습니다. 맞지 않는 값은 내 정보 화면에서 빈 칸으로 보이고, 필수 항목이면 다시 입력해야 저장됩니다";

const problem = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });

type Sent = { path: string; body: unknown };

function renderUserFields({ items = [REGION, NOTE] as unknown[], post = (_path: string): Response => new Response(null, { status: 204 }) } = {}) {
  const sent: Sent[] = [];
  let reads = 0;
  mockApi(async (req) => {
    const path = new URL(req.url).pathname;
    if (req.method === "GET" && path === "/api/admin/user-fields") {
      reads += 1;
      return json(200, { items });
    }
    if (req.method === "POST") {
      const text = await req.text();
      sent.push({ path, body: text ? JSON.parse(text) : null });
      return post(path);
    }
    return json(404, { status: 404, detail: "x" });
  });
  renderWithQuery(
    <Routes>
      <Route path="/admin/user-fields" element={<UserFieldsPage />} />
    </Routes>,
    "/admin/user-fields",
    { notice: true },
  );
  return { sent, reads: () => reads };
}

const rows = async () => within(await screen.findByRole("list", { name: "회원 항목 목록" })).getAllByRole("listitem");

describe("회원 항목(A-406)", () => {
  it("목록은_라벨_키_타입_필수_순서를_글자로_그리고_목록에_보임_칸이_없다", async () => {
    renderUserFields();
    expect(await screen.findByRole("heading", { level: 2, name: "회원 항목" })).toBeInTheDocument();
    // 게시판 화면과 달리 돌아갈 설정 링크가 없다
    expect(screen.queryByRole("link")).toBeNull();
    const [region, note] = await rows();
    expect(within(region!).getByText("<b>x</b>")).toBeInTheDocument();
    expect(region!.querySelector("b")).toBeNull();
    expect(region).toHaveTextContent("region");
    expect(region).toHaveTextContent("하나 고르기");
    expect(region).toHaveTextContent("필수");
    expect(region).toHaveTextContent("순서 0");
    expect(note).toHaveTextContent("메모");
    expect(note).toHaveTextContent("한 줄 글");
    expect(note).toHaveTextContent("순서 1");
    expect(note).not.toHaveTextContent("필수");
    expect(screen.queryByText("목록에 보임")).toBeNull();
    expect(screen.queryByRole("checkbox", { name: "목록에 보임" })).toBeNull();
    expect(screen.getByRole("heading", { name: "새 회원 항목" })).toBeInTheDocument();
  });

  it("새_항목을_만들면_show_in_list_없이_보낸다", async () => {
    const r = renderUserFields({ items: [], post: () => json(201, { id: F1 }) });
    const u = userEvent.setup();
    await u.type(await screen.findByLabelText("키"), "region");
    await u.type(screen.getByLabelText("라벨"), " 지역 ");
    await u.selectOptions(screen.getByLabelText("타입"), "하나 고르기");
    await u.type(screen.getByLabelText("선택지(한 줄에 하나)"), "서울{Enter}부산");
    await u.click(screen.getByRole("checkbox", { name: "필수" }));
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(r.sent).toHaveLength(1));
    expect(r.sent[0]).toEqual({ path: "/api/admin/user-fields", body: { key: "region", label: "지역", type: "select", required: true, options: ["서울", "부산"], sort_order: 0 } });
    expect(Object.keys(r.sent[0]!.body as object)).toEqual(["key", "label", "type", "required", "options", "sort_order"]);
    expect(await screen.findByTestId("notice")).toHaveTextContent("회원 항목을 저장했습니다");
    await waitFor(() => expect(r.reads()).toBe(2));
  });

  it("예약_키_email_은_요청_전에_쓸_수_없는_키입니다", async () => {
    const r = renderUserFields({ items: [] });
    const u = userEvent.setup();
    for (const key of ["email", "display_name", "custom_fields"]) {
      await u.clear(await screen.findByLabelText("키"));
      await u.type(screen.getByLabelText("키"), key);
      await u.type(screen.getByLabelText("라벨"), "가");
      await u.click(screen.getByRole("button", { name: "저장" }));
      await waitFor(() => expect(screen.getByLabelText("키")).toHaveAccessibleDescription("쓸 수 없는 키입니다"));
    }
    // 글의 예약 키는 회원 항목에서는 쓸 수 있다(서버 RESERVED 와 같다)
    await u.clear(screen.getByLabelText("키"));
    await u.type(screen.getByLabelText("키"), "title");
    await waitFor(() => expect(screen.getByLabelText("키")).not.toHaveAccessibleDescription("쓸 수 없는 키입니다"));
    expect(r.sent).toEqual([]);
  });

  it("키나_타입을_바꾸면_회원_값_안내로_묻고_보낸다", async () => {
    const r = renderUserFields();
    const u = userEvent.setup();
    await u.click(within((await rows())[1]!).getByRole("button", { name: "고치기" }));
    expect(await screen.findByRole("heading", { name: "회원 항목 고치기" })).toBeInTheDocument();
    await u.selectOptions(screen.getByLabelText("타입"), "여러 줄 글");
    await u.click(screen.getByRole("button", { name: "저장" }));
    const dialog = await screen.findByRole("alertdialog", { name: "회원 항목을 바꿀까요?" });
    expect(dialog).toHaveAccessibleDescription(CHANGE);
    expect(r.sent).toEqual([]);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(r.sent).toHaveLength(1));
    expect(r.sent[0]).toEqual({ path: `/api/admin/user-fields/${F2}`, body: { key: "note", label: "메모", type: "textarea", required: false, options: [], sort_order: 1 } });
  });

  it("지우기는_회원이_넣은_값은_남는다고_묻는다", async () => {
    const r = renderUserFields();
    const u = userEvent.setup();
    await u.click(within((await rows())[0]!).getByRole("button", { name: "지우기" }));
    const dialog = await screen.findByRole("alertdialog", { name: "회원 항목을 지울까요?" });
    expect(dialog).toHaveAccessibleDescription("회원이 넣은 값은 남고 화면에만 보이지 않습니다");
    expect(r.sent).toEqual([]);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    expect(await screen.findByTestId("notice")).toHaveTextContent("회원 항목을 지웠습니다");
    expect(r.sent).toEqual([{ path: `/api/admin/user-fields/${F1}/delete`, body: null }]);
    await waitFor(() => expect(r.reads()).toBe(2));
  });

  it("409_는_서버_문구를_알린다", async () => {
    renderUserFields({ items: [], post: () => problem(409, { status: 409, detail: "같은 이름의 항목이 있습니다" }) });
    const u = userEvent.setup();
    await u.type(await screen.findByLabelText("키"), "region");
    await u.type(screen.getByLabelText("라벨"), "지역");
    await u.click(screen.getByRole("button", { name: "저장" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("같은 이름의 항목이 있습니다");
  });

  it("읽기_실패는_회원_항목을_불러오지_못했습니다", async () => {
    mockApi(() => json(500, { status: 500 }));
    renderWithQuery(<Routes><Route path="/admin/user-fields" element={<UserFieldsPage />} /></Routes>, "/admin/user-fields", { notice: true });
    expect(await screen.findByText("회원 항목을 불러오지 못했습니다")).toBeInTheDocument();
  });
});
