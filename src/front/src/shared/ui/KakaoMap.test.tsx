import { screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { fakeKakao, json, mockApi, renderWithQuery } from "@/test-api";
import { RichHtml } from "./RichHtml";

const KEY = "0123456789abcdef0123456789abcdef";
// 로더 주소는 상수 하나(Kakao 지도 Web API Guide·Docs load)
const SDK = `https://dapi.kakao.com/v2/maps/sdk.js?appkey=${KEY}&libraries=services&autoload=false`;
const BLOCK = '<div data-map="kakao" data-lat="37.5665000" data-lng="126.9780000" data-zoom="3" data-label="서울 A&amp;B 시청"></div>';
const LINK = `https://map.kakao.com/link/map/${encodeURIComponent("서울 A&B 시청")},37.5665,126.978`;

/** /api/site 가 키를 준다(없으면 칸이 없다). 읽힐 때까지 기다리는 함수를 돌려준다 */
function site(key?: string) {
  const f = mockApi(() => json(200, { name: "s", type: "cms", ...(key === undefined ? {} : { kakao_map_key: key }) }));
  return async () => {
    await waitFor(() => expect(f).toHaveBeenCalled());
    await new Promise((r) => setTimeout(r, 0));
  };
}

const tick = () => new Promise((r) => setTimeout(r, 20));

const sdk = () => [...document.head.querySelectorAll<HTMLScriptElement>('script[src^="https://dapi.kakao.com/"]')];

afterEach(() => {
  for (const s of sdk()) s.remove();
  vi.unstubAllGlobals();
});

describe("지도 블록(6-H)", () => {
  it("키가_없으면_이름과_카카오맵_링크만_그리고_SDK_를_싣지_않는다", async () => {
    const loaded = site();
    renderWithQuery(<RichHtml html={BLOCK} />);
    expect(await screen.findByRole("link", { name: "카카오맵에서 보기" })).toHaveAttribute("href", LINK);
    expect(screen.getByText("서울 A&B 시청")).toBeInTheDocument();
    await loaded();
    expect(sdk()).toHaveLength(0);
    expect(screen.queryByRole("img")).toBeNull();
  });

  it("이름이_없으면_좌표만으로_링크를_만든다", async () => {
    site();
    renderWithQuery(<RichHtml html={'<div data-map="kakao" data-lat="-33.8688" data-lng="151.2093" data-zoom="14"></div>'} />);
    expect(await screen.findByRole("link", { name: "카카오맵에서 보기" })).toHaveAttribute("href", "https://map.kakao.com/link/map/-33.8688,151.2093");
  });

  it("키가_있어도_본문에_지도_블록이_없으면_SDK_를_싣지_않는다", async () => {
    site(KEY);
    // p 의 data-* 는 DOMPurify 를 지나도(태그를 가리지 않는 목록) 지도가 아니다. 그릴 블록이 없으면 사이트 설정도 읽지 않는다
    renderWithQuery(<RichHtml html={'<p>a</p><p data-map="kakao" data-lat="1" data-lng="2" data-zoom="3">b</p>'} />);
    await tick();
    expect(sdk()).toHaveLength(0);
    expect(screen.queryByRole("link")).toBeNull();
  });

  it("꼴이나_범위가_틀린_블록은_그리지_않는다", async () => {
    site(KEY);
    const bad = ['data-map="naver"', 'data-lat="91"', 'data-lng="1e2"', 'data-zoom="15"', 'data-zoom="3.0"'];
    const html = bad.map((b) => {
      const name = b.split("=")[0]!;
      return BLOCK.replace(new RegExp(`${name}="[^"]*"`), b);
    }).join("");
    const { container } = renderWithQuery(<RichHtml html={html} />);
    // 블록은 DOMPurify 를 지나 남아 있다 — 거르는 것은 그리는 쪽이다
    expect(container.querySelectorAll("div[data-map]")).toHaveLength(5);
    await tick();
    expect(screen.queryByRole("link")).toBeNull();
    expect(sdk()).toHaveLength(0);
  });

  it("틀린_꼴의_키는_주소에_싣지_않는다", async () => {
    const loaded = site('a"b');
    renderWithQuery(<RichHtml html={BLOCK} />);
    await loaded();
    expect(sdk()).toHaveLength(0);
    expect(screen.getByRole("link", { name: "카카오맵에서 보기" })).toBeInTheDocument();
  });

  it("키와_블록이_있으면_상수_주소의_SDK_를_한_번만_싣고_받으면_블록마다_지도와_핀을_그린다", async () => {
    site(KEY);
    renderWithQuery(<RichHtml html={BLOCK + "<p>사이</p>" + BLOCK.replace("37.5665000", "35.1")} />);
    await waitFor(() => expect(sdk()).toHaveLength(1));
    expect(sdk()[0]!.src).toBe(SDK);
    expect(screen.queryByRole("img")).toBeNull();
    const { maps } = fakeKakao();
    sdk()[0]!.dispatchEvent(new Event("load"));
    const boxes = await screen.findAllByRole("img", { name: "지도: 서울 A&B 시청" });
    expect(boxes).toHaveLength(2);
    expect(maps.load).toHaveBeenCalled();
    await waitFor(() => expect(maps.Map).toHaveBeenCalledTimes(2));
    const [el, options] = maps.Map.mock.calls[1]!;
    expect(el).toBe(boxes[1]);
    expect([options.center.getLat(), options.center.getLng(), options.level]).toEqual([35.1, 126.978, 3]);
    expect(maps.Marker).toHaveBeenCalledTimes(2);
    // 링크는 지도를 그려도 남는다
    expect(screen.getAllByRole("link", { name: "카카오맵에서 보기" })).toHaveLength(2);
    expect(sdk()).toHaveLength(1);
  });

  it("이미_실은_SDK_가_있으면_스크립트를_더_싣지_않고_그린다", async () => {
    const { maps } = fakeKakao();
    site(KEY);
    renderWithQuery(<RichHtml html={BLOCK} />);
    expect(await screen.findByRole("img", { name: "지도: 서울 A&B 시청" })).toBeInTheDocument();
    // 상자는 렌더에서, Map 호출은 그 뒤 useEffect 에서 — 먼저 불린 것을 기다린 다음 정확히 한 번인지 본다
    await waitFor(() => expect(maps.Map).toHaveBeenCalled());
    expect(maps.Map).toHaveBeenCalledTimes(1);
    expect(sdk()).toHaveLength(0);
  });

  it("SDK_를_못_받으면_지도_상자_없이_이름과_링크가_남고_스크립트를_지운다", async () => {
    site(KEY);
    renderWithQuery(<RichHtml html={BLOCK} />);
    await waitFor(() => expect(sdk()).toHaveLength(1));
    sdk()[0]!.dispatchEvent(new Event("error"));
    await waitFor(() => expect(sdk()).toHaveLength(0));
    expect(screen.queryByRole("img")).toBeNull();
    expect(screen.getByRole("link", { name: "카카오맵에서 보기" })).toHaveAttribute("href", LINK);
  });
});
