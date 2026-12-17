import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Editor } from "@tiptap/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { fakeKakao, json, mockApi, renderWithQuery } from "@/test-api";
import { EXTENSIONS, RichEditor, useRichEditor } from "./RichEditor";

// jsdom 의 Range 에는 레이아웃 API 가 없다(RichEditor.test 와 같다)
Range.prototype.getClientRects = () => [] as unknown as DOMRectList;
Range.prototype.getBoundingClientRect = () => new DOMRect();

const KEY = "0123456789abcdef0123456789abcdef";
const PLACES = [
  { place_name: "서울특별시청", x: "126.978388", y: "37.56661" },
  { place_name: "서울시청 서소문청사", x: "126.9752", y: "37.5641" },
];

let current: Editor | null = null;

function Harness() {
  const editor = useRichEditor("<p>가나다</p>");
  current = editor;
  return <RichEditor editor={editor} label="본문" labelId="body-label" />;
}

/** key 가 있으면 /api/site 가 키를 주고 가짜 SDK 를 둔다 */
function setup(key?: string) {
  mockApi(() => json(200, { name: "s", type: "cms", ...(key ? { kakao_map_key: key } : {}) }));
  const kakao = key ? fakeKakao(PLACES) : null;
  renderWithQuery(<Harness />, "/admin/pages/new");
  // 넣는 자리는 본문 끝
  current!.commands.setTextSelection(4);
  return { user: userEvent.setup(), kakao, editor: current! };
}

const load = (html: string) => {
  const e = new Editor({ extensions: EXTENSIONS, content: html });
  const out = e.getHTML();
  e.destroy();
  return out;
};

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("지도 넣기(6-H H2)", () => {
  it("키가_없으면_안내만_보이고_SDK_를_싣지_않는다", async () => {
    const { user } = setup();
    const toggle = screen.getByRole("button", { name: "지도 넣기" });
    expect(toggle).toHaveAttribute("aria-expanded", "false");
    await user.click(toggle);
    expect(toggle).toHaveAttribute("aria-expanded", "true");
    expect(await screen.findByText(/카카오맵 JavaScript 키가 없습니다/)).toBeInTheDocument();
    expect(screen.queryByLabelText("장소 검색")).toBeNull();
    expect(document.querySelector('script[src^="https://dapi.kakao.com/"]')).toBeNull();
    await user.click(screen.getByRole("button", { name: "지도 닫기" }));
    expect(screen.queryByText(/카카오맵 JavaScript 키가 없습니다/)).toBeNull();
    expect(toggle).toHaveFocus();
  });

  it("키보드만으로_장소를_찾아_고르고_확대와_이름을_정해_넣으면_블록이_들어가고_다시_열어도_같다", async () => {
    const { user, kakao, editor } = setup(KEY);
    screen.getByRole("button", { name: "지도 넣기" }).focus();
    await user.keyboard("{Enter}");
    const search = await screen.findByLabelText("장소 검색");
    await waitFor(() => expect(search).toHaveFocus());
    await waitFor(() => expect(kakao!.maps.Map).toHaveBeenCalledTimes(1));
    await user.keyboard("시청{Enter}");
    expect(kakao!.search).toHaveBeenCalledWith("시청", expect.any(Function));
    screen.getByRole("button", { name: "서울특별시청" }).focus();
    await user.keyboard("{Enter}");
    expect(screen.getByText("고른 위치: 37.5666100, 126.9783880")).toBeInTheDocument();
    expect(screen.getByLabelText("이름")).toHaveValue("서울특별시청");
    expect(kakao!.map.setCenter).toHaveBeenCalled();
    expect(kakao!.marker.position?.getLat()).toBe(37.56661);
    await user.selectOptions(screen.getByLabelText(/확대 수준/), "5");
    expect(kakao!.map.setLevel).toHaveBeenLastCalledWith(5);
    screen.getByRole("button", { name: "본문에 넣기" }).focus();
    await user.keyboard("{Enter}");
    const block = '<div data-map="kakao" data-lat="37.5666100" data-lng="126.9783880" data-zoom="5" data-label="서울특별시청"></div>';
    expect(editor.getHTML()).toBe(`<p>가나다</p>${block}`);
    expect(load(editor.getHTML())).toBe(editor.getHTML());
    // 넣으면 닫고 편집기로
    expect(screen.queryByLabelText("장소 검색")).toBeNull();
    await waitFor(() => expect(editor.view.hasFocus()).toBe(true));
  });

  it("지도를_누르면_그_자리를_고르고_지도_확대를_따른다_이름의_꺾쇠_따옴표는_뺀다", async () => {
    const { user, kakao, editor } = setup(KEY);
    await user.click(screen.getByRole("button", { name: "지도 넣기" }));
    await waitFor(() => expect(kakao!.maps.Map).toHaveBeenCalledTimes(1));
    kakao!.click(35.1, 129.04);
    expect(await screen.findByText("고른 위치: 35.1000000, 129.0400000")).toBeInTheDocument();
    kakao!.zoom(7);
    await waitFor(() => expect(screen.getByLabelText(/확대 수준/)).toHaveValue("7"));
    await user.type(screen.getByLabelText("이름"), '부산 "역" <앞>');
    await user.click(screen.getByRole("button", { name: "본문에 넣기" }));
    expect(editor.getHTML()).toBe('<p>가나다</p><div data-map="kakao" data-lat="35.1000000" data-lng="129.0400000" data-zoom="7" data-label="부산 역 앞"></div>');
  });

  it("자리를_고르지_않고_넣으면_안내하고_본문은_그대로", async () => {
    const { user, editor } = setup(KEY);
    await user.click(screen.getByRole("button", { name: "지도 넣기" }));
    await user.click(await screen.findByRole("button", { name: "본문에 넣기" }));
    expect(screen.getByRole("alert")).toHaveTextContent("지도를 누르거나 장소를 찾아 자리를 고르세요");
    expect(editor.getHTML()).toBe("<p>가나다</p>");
  });

  it("못_찾으면_안내하고_한글_조합_중의_Enter_로는_찾지_않는다", async () => {
    mockApi(() => json(200, { name: "s", type: "cms", kakao_map_key: KEY }));
    const kakao = fakeKakao([]);
    renderWithQuery(<Harness />, "/admin/pages/new");
    const user = userEvent.setup();
    await user.click(screen.getByRole("button", { name: "지도 넣기" }));
    const search = await screen.findByLabelText("장소 검색");
    await user.type(search, "없는곳");
    fireEvent.keyDown(search, { key: "Enter", isComposing: true });
    expect(kakao.search).not.toHaveBeenCalled();
    await user.click(screen.getByRole("button", { name: "장소 찾기" }));
    expect(kakao.search).toHaveBeenCalledWith("없는곳", expect.any(Function));
    expect(screen.getByRole("alert")).toHaveTextContent("「없는곳」 을 찾지 못했습니다");
  });

  it("SDK_를_못_받으면_키와_도메인을_확인하라고_안내한다", async () => {
    mockApi(() => json(200, { name: "s", type: "cms", kakao_map_key: KEY }));
    renderWithQuery(<Harness />, "/admin/pages/new");
    const user = userEvent.setup();
    await user.click(screen.getByRole("button", { name: "지도 넣기" }));
    let script: HTMLScriptElement | null = null;
    await waitFor(() => expect((script = document.querySelector('script[src^="https://dapi.kakao.com/"]'))).not.toBeNull());
    script!.dispatchEvent(new Event("error"));
    expect(await screen.findByRole("alert")).toHaveTextContent("카카오맵을 불러오지 못했습니다");
  });
});

describe("지도 넣기 — SDK 시간 제한(10초)", () => {
  const sdk = () => [...document.head.querySelectorAll<HTMLScriptElement>('script[src^="https://dapi.kakao.com/"]')];

  afterEach(() => {
    vi.useRealTimers();
    for (const s of sdk()) s.remove();
  });

  function open() {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    mockApi(() => json(200, { name: "s", type: "cms", kakao_map_key: KEY }));
    renderWithQuery(<Harness />, "/admin/pages/new");
    return { user: userEvent.setup({ advanceTimers: vi.advanceTimersByTime }) };
  }

  it("SDK_를_받았는데_준비가_오지_않으면_안내하고_닫았다_다시_열면_다시_싣는다", async () => {
    const { user } = open();
    await user.click(screen.getByRole("button", { name: "지도 넣기" }));
    await waitFor(() => expect(sdk()).toHaveLength(1));
    // 받았지만 kakao.maps.load 콜백이 오지 않는다
    vi.stubGlobal("kakao", { maps: { load: vi.fn() } });
    sdk()[0]!.dispatchEvent(new Event("load"));
    act(() => vi.advanceTimersByTime(9_000));
    expect(screen.queryByRole("alert")).toBeNull();
    act(() => vi.advanceTimersByTime(1_000));
    expect(await screen.findByRole("alert")).toHaveTextContent("카카오맵을 불러오지 못했습니다");
    expect(sdk()).toHaveLength(0);
    vi.stubGlobal("kakao", undefined);
    await user.click(screen.getByRole("button", { name: "지도 닫기" }));
    await user.click(screen.getByRole("button", { name: "지도 넣기" }));
    await waitFor(() => expect(sdk()).toHaveLength(1));
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("이미_끝난_SDK_스크립트만_있고_window_kakao_가_없으면_안내하고_요소를_지워_다시_열면_새로_싣는다", async () => {
    const old = document.createElement("script");
    old.src = `https://dapi.kakao.com/v2/maps/sdk.js?appkey=${KEY}&libraries=services&autoload=false`;
    document.head.append(old);
    const { user } = open();
    await user.click(screen.getByRole("button", { name: "지도 넣기" }));
    await screen.findByLabelText("장소 검색");
    // 요소가 이미 있으니 새로 싣지 않고, 그 요소의 load·error 는 다시 오지 않는다
    expect(sdk()).toEqual([old]);
    act(() => vi.advanceTimersByTime(10_000));
    expect(await screen.findByRole("alert")).toHaveTextContent("카카오맵을 불러오지 못했습니다");
    expect(old.isConnected).toBe(false);
    await user.click(screen.getByRole("button", { name: "지도 닫기" }));
    await user.click(screen.getByRole("button", { name: "지도 넣기" }));
    await waitFor(() => expect(sdk()).toHaveLength(1));
    expect(sdk()[0]).not.toBe(old);
  });
});
