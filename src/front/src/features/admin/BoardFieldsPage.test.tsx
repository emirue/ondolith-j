import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, LocationProbe, mockApi, renderWithQuery } from "@/test-api";
import { BoardFieldsPage } from "./BoardFieldsPage";

afterEach(() => vi.unstubAllGlobals());

const ID = "00000000-0000-4000-8000-0000000000b1";
const F1 = "00000000-0000-4000-8000-0000000000f1";
const F2 = "00000000-0000-4000-8000-0000000000f2";
const COLOR = { id: F1, key: "color", label: "색", type: "select", required: true, show_in_list: true, options: ["빨강", "파랑"], sort_order: 0 };
const SITE = { id: F2, key: "site", label: "누리집", type: "url", required: false, show_in_list: false, options: [], sort_order: 1 };
const CHANGE = "키나 타입을 바꾸면 이미 쓴 글의 값이 화면에 보이지 않거나 새 타입과 맞지 않을 수 있습니다. 값은 지우지 않습니다. 맞지 않는 값은 글 수정 화면에서 빈 칸으로 보이고, 필수 항목이면 다시 입력해야 저장됩니다";

const problem = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json" } });

type Sent = { path: string; body: unknown };

function renderFields({ items = [COLOR, SITE] as unknown[], post = (_path: string): Response => new Response(null, { status: 204 }) } = {}) {
  const sent: Sent[] = [];
  let reads = 0;
  mockApi(async (req) => {
    const path = new URL(req.url).pathname;
    if (req.method === "GET" && path === `/api/admin/boards/${ID}/fields`) {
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
      <Route path="/admin/boards/:id/fields" element={<BoardFieldsPage />} />
      <Route path="*" element={<LocationProbe />} />
    </Routes>,
    `/admin/boards/${ID}/fields`,
    { notice: true },
  );
  return { sent, reads: () => reads };
}

const rows = async () => within(await screen.findByRole("list", { name: "필드 목록" })).getAllByRole("listitem");

describe("게시판 필드(A-306)", () => {
  it("목록은_서버_순서대로_라벨_키_타입_필수_목록표시를_글자로", async () => {
    renderFields();
    expect(await screen.findByRole("heading", { name: "게시판 필드" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "게시판 설정" })).toHaveAttribute("href", `/admin/boards/${ID}`);
    const [color, site] = await rows();
    expect(color).toHaveTextContent("색");
    expect(color).toHaveTextContent("color");
    expect(color).toHaveTextContent("하나 고르기");
    expect(color).toHaveTextContent("필수");
    expect(color).toHaveTextContent("목록에 보임");
    expect(color).toHaveTextContent("순서 0");
    expect(site).toHaveTextContent("누리집");
    expect(site).toHaveTextContent("주소");
    expect(site).toHaveTextContent("순서 1");
    expect(site).not.toHaveTextContent(/필수|목록에 보임/);
    expect(within(color!).getByRole("button", { name: "고치기" })).toBeInTheDocument();
    expect(within(color!).getByRole("button", { name: "지우기" })).toBeInTheDocument();
  });

  it("새_필드는_칸을_정확히_보내고_목록을_다시_읽는다", async () => {
    const r = renderFields({ items: [], post: () => json(201, { id: F1 }) });
    expect(await screen.findByRole("heading", { name: "새 필드" })).toBeInTheDocument();
    const u = userEvent.setup();
    await u.type(screen.getByLabelText("키"), "color");
    await u.type(screen.getByLabelText("라벨"), " 색 ");
    await u.selectOptions(screen.getByLabelText("타입"), "하나 고르기");
    await u.type(screen.getByLabelText("선택지(한 줄에 하나)"), " 빨강 {Enter}{Enter}파랑{Enter} ");
    await u.click(screen.getByRole("checkbox", { name: "필수" }));
    await u.click(screen.getByRole("checkbox", { name: "목록에 보임" }));
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(r.sent).toHaveLength(1));
    expect(r.sent[0]).toEqual({ path: `/api/admin/boards/${ID}/fields`, body: { key: "color", label: "색", type: "select", required: true, show_in_list: true, options: ["빨강", "파랑"], sort_order: 0 } });
    expect(await screen.findByTestId("notice")).toHaveTextContent("필드를 저장했습니다");
    await waitFor(() => expect(r.reads()).toBe(2));
    // 폼은 비워진다
    expect(screen.getByLabelText("키")).toHaveValue("");
  });

  it("선택지_칸은_고르기_타입일_때만_있고_다른_타입은_빈_배열을_보낸다", async () => {
    const r = renderFields({ items: [], post: () => json(201, { id: F1 }) });
    const u = userEvent.setup();
    await u.type(await screen.findByLabelText("키"), "n");
    await u.type(screen.getByLabelText("라벨"), "수");
    expect(screen.getByLabelText("타입")).toHaveValue("text");
    expect(screen.queryByLabelText("선택지(한 줄에 하나)")).toBeNull();
    await u.selectOptions(screen.getByLabelText("타입"), "여러 개 고르기");
    await u.type(screen.getByLabelText("선택지(한 줄에 하나)"), "가");
    await u.selectOptions(screen.getByLabelText("타입"), "숫자");
    expect(screen.queryByLabelText("선택지(한 줄에 하나)")).toBeNull();
    await u.type(screen.getByLabelText("순서"), "-3");
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(r.sent).toHaveLength(1));
    expect(r.sent[0]!.body).toEqual({ key: "n", label: "수", type: "number", required: false, show_in_list: false, options: [], sort_order: -3 });
  });

  it("고치기에서_타입이나_키를_바꾸면_저장_전에_묻고_같으면_묻지_않는다", async () => {
    const r = renderFields();
    const u = userEvent.setup();
    const [color] = await rows();
    await u.click(within(color!).getByRole("button", { name: "고치기" }));
    expect(await screen.findByRole("heading", { name: "필드 고치기" })).toBeInTheDocument();
    expect(screen.getByLabelText("키")).toHaveValue("color");
    expect(screen.getByLabelText("선택지(한 줄에 하나)")).toHaveValue("빨강\n파랑");
    // 라벨만 바꾸면 묻지 않는다
    await u.clear(screen.getByLabelText("라벨"));
    await u.type(screen.getByLabelText("라벨"), "빛깔");
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(r.sent).toHaveLength(1));
    expect(screen.queryByRole("alertdialog")).toBeNull();
    expect(r.sent[0]).toEqual({ path: `/api/admin/boards/${ID}/fields/${F1}`, body: { key: "color", label: "빛깔", type: "select", required: true, show_in_list: true, options: ["빨강", "파랑"], sort_order: 0 } });

    // 타입을 바꾸면 묻는다 — 확인 뒤에 보낸다
    await u.click(within((await rows())[0]!).getByRole("button", { name: "고치기" }));
    await u.selectOptions(await screen.findByLabelText("타입"), "여러 개 고르기");
    await u.click(screen.getByRole("button", { name: "저장" }));
    const dialog = await screen.findByRole("alertdialog", { name: "필드를 바꿀까요?" });
    expect(dialog).toHaveAccessibleDescription(CHANGE);
    expect(r.sent).toHaveLength(1);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(r.sent).toHaveLength(2));
    expect(r.sent[1]!.body).toMatchObject({ key: "color", type: "multiselect" });

    // 키를 바꾸면 묻는다 — 취소하면 보내지 않는다(Enter 제출도 같은 길)
    await u.click(within((await rows())[0]!).getByRole("button", { name: "고치기" }));
    await u.type(await screen.findByLabelText("키"), "2{Enter}");
    const again = await screen.findByRole("alertdialog", { name: "필드를 바꿀까요?" });
    await u.click(within(again).getByRole("button", { name: "취소" }));
    await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
    expect(r.sent).toHaveLength(2);
  });

  it("지우기는_문구를_보이고_POST_하나_뒤_알림", async () => {
    const r = renderFields();
    const u = userEvent.setup();
    const [, site] = await rows();
    await u.click(within(site!).getByRole("button", { name: "지우기" }));
    const dialog = await screen.findByRole("alertdialog", { name: "필드를 지울까요?" });
    expect(dialog).toHaveAccessibleDescription("이미 쓴 글의 값은 남고 화면에만 보이지 않습니다");
    expect(r.sent).toEqual([]);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    expect(await screen.findByTestId("notice")).toHaveTextContent("필드를 지웠습니다");
    expect(r.sent).toEqual([{ path: `/api/admin/boards/${ID}/fields/${F2}/delete`, body: null }]);
    await waitFor(() => expect(r.reads()).toBe(2));
  });

  it("서버_422_는_칸_옆이고_409_는_실패_알림", async () => {
    let next = problem(422, { status: 422, errors: { options: "선택지가 너무 깁니다(4,096바이트 이하)", key: "쓸 수 없는 키입니다" } });
    renderFields({ items: [], post: () => next });
    const u = userEvent.setup();
    await u.type(await screen.findByLabelText("키"), "color");
    await u.type(screen.getByLabelText("라벨"), "색");
    await u.selectOptions(screen.getByLabelText("타입"), "하나 고르기");
    await u.type(screen.getByLabelText("선택지(한 줄에 하나)"), "가");
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(screen.getByLabelText("선택지(한 줄에 하나)")).toHaveFocus());
    expect(screen.getByLabelText("선택지(한 줄에 하나)")).toHaveAccessibleDescription("선택지가 너무 깁니다(4,096바이트 이하)");
    expect(screen.getByLabelText("키")).toHaveAccessibleDescription("쓸 수 없는 키입니다");
    expect(screen.queryByRole("alert")).toBeNull();

    next = problem(409, { status: 409, detail: "같은 이름의 필드가 있습니다" });
    await u.click(screen.getByRole("button", { name: "저장" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("같은 이름의 필드가 있습니다");
  });

  it("클라이언트_검사는_서버와_같은_문구로_보내지_않는다", async () => {
    const r = renderFields({ items: [] });
    const u = userEvent.setup();
    for (const [key, message] of [["", "필수입니다"], ["Color", "소문자로 시작하는 소문자·숫자·밑줄 32자 이하"], ["title", "쓸 수 없는 키입니다"]] as const) {
      await u.clear(await screen.findByLabelText("키"));
      if (key) await u.type(screen.getByLabelText("키"), key);
      await u.click(screen.getByRole("button", { name: "저장" }));
      await waitFor(() => expect(screen.getByLabelText("키")).toHaveAccessibleDescription(message));
    }
    expect(screen.getByLabelText("라벨")).toHaveAccessibleDescription("필수입니다");
    await u.type(screen.getByLabelText("순서"), "1.5");
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(screen.getByLabelText("순서")).toHaveAccessibleDescription("정수로 입력하세요"));
    expect(r.sent).toEqual([]);
  });

  it("목록과_단추는_줄바꿈된다", async () => {
    // 2-A2 CI 교훈: Linux 320px 에서 공백 없는 긴 라벨·키가 넘치지 않게
    renderFields();
    const [color] = await rows();
    const line = within(color!).getByText("색").parentElement!;
    expect(line).toHaveClass("flex", "flex-wrap");
    expect(within(color!).getByText("색")).toHaveClass("[overflow-wrap:anywhere]");
    expect(within(color!).getByText("color")).toHaveClass("[overflow-wrap:anywhere]");
  });
});
