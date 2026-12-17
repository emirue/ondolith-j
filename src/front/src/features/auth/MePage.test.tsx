import { useQueryClient, type QueryClient } from "@tanstack/react-query";
import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, LocationProbe, mockApi, renderWithQuery } from "@/test-api";
import { MePage } from "./MePage";

afterEach(() => vi.unstubAllGlobals());

const ME = { user: { email: "member@ondolith.test", display_name: "회원" }, can: {} };
const isMe = (req: Request) => new URL(req.url).pathname === "/api/me";
const isSave = (req: Request) => new URL(req.url).pathname === "/api/me/display-name";

function renderMe(handler: (req: Request) => Response | Promise<Response>) {
  const f = mockApi((req) => (isMe(req) ? json(200, ME) : handler(req)));
  renderWithQuery(
    <Routes>
      <Route path="/me" element={<MePage />} />
      <Route path="*" element={<LocationProbe />} />
    </Routes>,
    "/me",
    { notice: true },
  );
  return f;
}

const saves = (f: ReturnType<typeof mockApi>) => f.mock.calls.filter(([r]) => isSave(r));
const nameInput = () => screen.findByRole("textbox", { name: "표시 이름" });

describe("/me 화면", () => {
  it("로그인_전이면_login_next_me_로_간다", async () => {
    mockApi((req) => (isMe(req) ? json(200, { user: null, can: {} }) : json(500, {})));
    renderWithQuery(
      <Routes>
        <Route path="/me" element={<MePage />} />
        <Route path="*" element={<LocationProbe />} />
      </Routes>,
      "/me",
      { notice: true },
    );
    expect(await screen.findByTestId("location")).toHaveTextContent("/login?next=%2Fme");
  });

  it("첫_그리기에_h1_초점_이메일은_글과_설명", async () => {
    renderMe(() => json(500, {}));
    const h1 = screen.getByRole("heading", { level: 1, name: "내 정보" });
    expect(h1).toHaveFocus();
    await nameInput();
    expect(screen.getByText("member@ondolith.test")).toBeInTheDocument();
    expect(screen.getByText("이메일 주소는 바꿀 수 없습니다.")).toBeInTheDocument();
    expect(screen.getAllByRole("textbox")).toHaveLength(1);
    expect(h1).toHaveFocus();
  });

  it("표시_이름_칸은_nickname_현재_값_설명_100자_이하", async () => {
    renderMe(() => json(500, {}));
    const input = await nameInput();
    expect(input).toHaveAttribute("autocomplete", "nickname");
    expect(input).toHaveValue("회원");
    expect(input).toHaveAccessibleDescription("100자 이하");
  });

  it("저장은_두_번_눌러도_POST_하나_알림과_me_다시_읽기", async () => {
    let release!: () => void;
    const gate = new Promise<void>((r) => (release = r));
    const f = renderMe(async (req) => {
      if (!isSave(req)) return json(404, {});
      await gate;
      return new Response(null, { status: 204 });
    });
    const input = await nameInput();
    await userEvent.setup().clear(input);
    await userEvent.setup().type(input, "  새 이름  ");
    const meReads = () => f.mock.calls.filter(([r]) => isMe(r)).length;
    const before = meReads();
    const button = screen.getByRole("button", { name: "저장" });
    fireEvent.click(button);
    fireEvent.click(button);
    expect(await screen.findByRole("button", { name: "처리 중…" })).toHaveAttribute("aria-disabled", "true");
    release();
    await waitFor(() => expect(screen.getByRole("status")).toHaveTextContent("표시 이름을 저장했습니다"));
    expect(saves(f)).toHaveLength(1);
    const [req] = saves(f)[0];
    expect(req.method).toBe("POST");
    expect(await req.clone().json()).toEqual({ display_name: "새 이름" });
    await waitFor(() => expect(meReads()).toBeGreaterThan(before));
  });

  it("빈_표시_이름이면_칸이_비어_열리고_비워_저장하면_필수입니다_요청_0", async () => {
    const f = mockApi((req) => (isMe(req) ? json(200, { user: { email: "admin@ondolith.test", display_name: "" }, can: {} }) : json(500, {})));
    renderWithQuery(<Routes><Route path="/me" element={<MePage />} /></Routes>, "/me", { notice: true });
    const input = await nameInput();
    expect(input).toHaveValue("");
    fireEvent.click(screen.getByRole("button", { name: "저장" }));
    expect(await screen.findByText("필수입니다")).toBeInTheDocument();
    expect(input).toHaveAccessibleDescription(/필수입니다/);
    expect(saves(f)).toHaveLength(0);
  });

  it("101자면_100자_이하_요청_0", async () => {
    const f = renderMe(() => json(500, {}));
    const input = await nameInput();
    fireEvent.change(input, { target: { value: "가".repeat(101) } });
    fireEvent.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(document.getElementById("display_name-error")).toHaveTextContent("100자 이하"));
    expect(input).toHaveAccessibleDescription("100자 이하 100자 이하");
    expect(saves(f)).toHaveLength(0);
  });

  it("422_errors_display_name_은_칸_오류와_초점_alert_없음", async () => {
    renderMe((req) => (isSave(req) ? json(422, { status: 422, errors: { display_name: "쓸 수 없는 문자가 있습니다" } }) : json(404, {})));
    const input = await nameInput();
    fireEvent.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(input).toHaveAccessibleDescription(/쓸 수 없는 문자가 있습니다/));
    expect(input).toHaveAccessibleDescription(/100자 이하/);
    await waitFor(() => expect(input).toHaveFocus());
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("연결_실패면_서버에_연결하지_못했습니다_알림이_초점", async () => {
    renderMe((req) => {
      if (isSave(req)) throw new TypeError("연결 실패");
      return json(404, {});
    });
    await nameInput();
    fireEvent.click(screen.getByRole("button", { name: "저장" }));
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("서버에 연결하지 못했습니다");
    expect(alert).toHaveFocus();
    expect(screen.getByRole("textbox", { name: "표시 이름" })).toHaveValue("회원");
  });

  it("401_이면_로그인이_끝났습니다와_새_탭_로그인_링크", async () => {
    renderMe((req) => (isSave(req) ? json(401, { status: 401, detail: "로그인이 필요합니다" }) : json(404, {})));
    await nameInput();
    fireEvent.click(screen.getByRole("button", { name: "저장" }));
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("로그인이 끝났습니다");
    expect(screen.getByRole("link", { name: "다시 로그인" })).toHaveAttribute("href", "/login?next=%2Fme");
    expect(screen.getByRole("link", { name: "다시 로그인" })).toHaveAttribute("target", "_blank");
  });

  it("api_me_가_실패하면_내_정보를_불러오지_못했습니다", async () => {
    mockApi(() => json(500, { status: 500 }));
    renderWithQuery(<Routes><Route path="/me" element={<MePage />} /></Routes>, "/me", { notice: true });
    expect(await screen.findByRole("alert")).toHaveTextContent("내 정보를 불러오지 못했습니다");
    expect(screen.getByRole("heading", { level: 1, name: "내 정보" })).toBeInTheDocument();
  });

  it("비밀번호_변경_링크는_me_password", async () => {
    renderMe(() => json(500, {}));
    await nameInput();
    expect(screen.getByRole("link", { name: "비밀번호 변경" })).toHaveAttribute("href", "/me/password");
  });

  it("소셜_연결_링크는_비밀번호_변경과_회원_탈퇴_사이", async () => {
    renderMe(() => json(500, {}));
    await nameInput();
    expect(screen.getByRole("link", { name: "소셜 연결" })).toHaveAttribute("href", "/me/connections");
    expect(screen.getByRole("link", { name: "회원 탈퇴" })).toHaveAttribute("href", "/me/delete");
    expect(screen.getAllByRole("link").map((a) => a.textContent)).toEqual(["비밀번호 변경", "소셜 연결", "회원 탈퇴"]);
  });

  describe("다시 읽은 me 를 따라간다", () => {
    let client: QueryClient;
    function Grab() {
      client = useQueryClient();
      return null;
    }
    /** 첫 /api/me 는 회원, 다시 읽기부터는 「다른 기기에서 바꾼 이름」 */
    function renderReread() {
      let reads = 0;
      mockApi((req) => {
        if (!isMe(req)) return json(500, {});
        reads += 1;
        return json(200, { user: { email: "member@ondolith.test", display_name: reads === 1 ? "회원" : "바뀐 이름" }, can: {} });
      });
      renderWithQuery(<><Grab /><Routes><Route path="/me" element={<MePage />} /></Routes></>, "/me", { notice: true });
    }
    const reread = () => act(() => client.invalidateQueries({ queryKey: ["me"] }));

    it("다시_읽은_표시_이름이_칸_값이_된다", async () => {
      renderReread();
      expect(await nameInput()).toHaveValue("회원");
      await reread();
      await waitFor(() => expect(screen.getByRole("textbox", { name: "표시 이름" })).toHaveValue("바뀐 이름"));
    });

    it("입력_중이면_다시_읽은_값이_입력을_덮어쓰지_않는다", async () => {
      renderReread();
      const input = await nameInput();
      await userEvent.setup().type(input, "추가");
      await reread();
      await waitFor(() => expect(client.getQueryState(["me"])?.dataUpdateCount).toBe(2));
      expect(screen.getByRole("textbox", { name: "표시 이름" })).toHaveValue("회원추가");
    });
  });
});

describe("/me 회원 항목(2-G)", () => {
  const REGION = { key: "region", label: "지역", type: "select", required: true, options: ["서울", "부산"] };
  const NOTE = { key: "note", label: "메모", type: "text", required: false, options: [] };
  const isFields = (req: Request) => new URL(req.url).pathname === "/api/me/fields";
  let client: QueryClient;
  function Grab() {
    client = useQueryClient();
    return null;
  }

  /** /api/me/fields 를 경로로 가른다. GET 은 state 를 내고 POST 는 post 가 답한다(state 를 바꿀 수 있다). */
  function renderFields({ fields = [REGION, NOTE] as unknown[], values = { region: "서울", note: "a" } as Record<string, unknown>, read = undefined as (() => Response) | undefined, post = (_s: { values: Record<string, unknown> }): Response => new Response(null, { status: 204 }) } = {}) {
    const state = { values };
    const sent: unknown[] = [];
    const f = mockApi(async (req) => {
      if (isMe(req)) return json(200, ME);
      if (!isFields(req)) return json(404, {});
      if (req.method === "GET") return read ? read() : json(200, { fields, values: state.values });
      sent.push(await req.json());
      return post(state);
    });
    renderWithQuery(<><Grab /><Routes><Route path="/me" element={<MePage />} /></Routes></>, "/me", { notice: true });
    return { f, sent };
  }
  const region = () => screen.findByRole("combobox", { name: "지역 (필수)" });
  const saveButton = () => screen.getByRole("button", { name: "회원 항목 저장" });

  it("회원_항목이_있으면_지금_값으로_채워_보이고_고친_칸만_보낸다", async () => {
    const { sent } = renderFields();
    expect(screen.getByRole("heading", { level: 1, name: "내 정보" })).toBeInTheDocument();
    expect(await screen.findByRole("heading", { level: 2, name: "회원 항목" })).toBeInTheDocument();
    const select = await region();
    expect(select).toHaveAttribute("id", "cf-0");
    expect(select).toHaveValue("서울");
    expect(screen.getByRole("textbox", { name: "메모" })).toHaveValue("a");
    const u = userEvent.setup();
    await u.selectOptions(select, "부산");
    await u.click(saveButton());
    await waitFor(() => expect(sent).toEqual([{ custom_fields: { region: "부산" } }]));
  });

  it("저장하면_알림이고_다시_읽은_값이_처음_값이다", async () => {
    const { sent } = renderFields({ post: (s) => {
      s.values = { region: "부산", note: "a" };
      return new Response(null, { status: 204 });
    } });
    const u = userEvent.setup();
    const old = await region();
    await u.selectOptions(old, "부산");
    await u.click(saveButton());
    await waitFor(() => expect(screen.getByRole("status")).toHaveTextContent("회원 항목을 저장했습니다"));
    // 다시 읽은 값으로 폼을 새로 연다(새 요소) — 처음 값 사본이 새 값이라 바로 저장하면 보낼 칸이 없다
    await waitFor(() => expect(screen.getByRole("combobox", { name: "지역 (필수)" })).not.toBe(old));
    expect(screen.getByRole("combobox", { name: "지역 (필수)" })).toHaveValue("부산");
    await u.click(saveButton());
    await waitFor(() => expect(sent).toHaveLength(2));
    expect(sent[1]).toEqual({ custom_fields: {} });
  });

  it("서버_422_는_그_칸_옆이다", async () => {
    renderFields({ post: () => json(422, { status: 422, errors: { "custom_fields.region": "올바른 값이 아닙니다" } }) });
    const select = await region();
    await userEvent.setup().click(saveButton());
    await waitFor(() => expect(select).toHaveAccessibleDescription("올바른 값이 아닙니다"));
    await waitFor(() => expect(select).toHaveFocus());
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("정의가_없으면_회원_항목_절이_없다", async () => {
    const { f } = renderFields({ fields: [], values: {} });
    await nameInput();
    await waitFor(() => expect(f.mock.calls.some(([r]) => isFields(r))).toBe(true));
    await act(() => new Promise((r) => setTimeout(r, 30)));
    expect(screen.queryByRole("heading", { name: "회원 항목" })).toBeNull();
    expect(screen.queryByRole("button", { name: "회원 항목 저장" })).toBeNull();
  });

  it("회원_항목_읽기_실패는_alert_가_아닌_글자다", async () => {
    renderFields({ read: () => json(500, { status: 500 }) });
    expect(await screen.findByText("회원 항목을 불러오지 못했습니다")).toBeInTheDocument();
    expect(screen.queryAllByRole("alert")).toHaveLength(0);
    expect(screen.queryByRole("button", { name: "회원 항목 저장" })).toBeNull();
  });

  it("회원_항목_쿼리_키는_me_아래다", async () => {
    // 로그인·로그아웃이 ["me"] 를 지운다 — 앞 사람의 값이 같은 탭의 다음 사람에게 남지 않는다(Review Focus 6)
    renderFields();
    await region();
    expect(client.getQueryCache().find({ queryKey: ["me", "fields"], exact: true })?.state.data).toBeDefined();
    client.removeQueries({ queryKey: ["me"] });
    expect(client.getQueryCache().findAll().filter((q) => JSON.stringify(q.state.data ?? null).includes("서울"))).toEqual([]);
  });
});
