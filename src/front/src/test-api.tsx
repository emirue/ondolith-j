import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render } from "@testing-library/react";
import type { ReactElement } from "react";
import { MemoryRouter, useLocation } from "react-router";
import { vi } from "vitest";
import { NoticeProvider } from "@/shared/ui/notice";

type Handler = (req: Request) => Response | Promise<Response>;

/** fetch 를 가짜로 바꾼다. 처리기가 던지면 연결 실패처럼 보인다. */
export function mockApi(handler: Handler) {
  const f = vi.fn(async (req: Request) => handler(req));
  vi.stubGlobal("fetch", f);
  return f;
}

export const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });

/**
 * 쿼리 클라이언트와 메모리 라우터로 감싼다. route 는 시작 주소.
 * notice 면 알림 제공자도 — 늘 감싸면 다른 화면의 role="status" 와 겹친다.
 */
export function renderWithQuery(ui: ReactElement, route = "/", { notice = false } = {}) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[route]}>{notice ? <NoticeProvider>{ui}</NoticeProvider> : ui}</MemoryRouter>
    </QueryClientProvider>,
  );
}

/** 지금 주소를 보인다(이동 시험용). */
export function LocationProbe() {
  const location = useLocation();
  return <output data-testid="location">{location.pathname + location.search}</output>;
}

/** 가짜 Turnstile 위젯(6-G). 렌더 전에 부르면 스크립트를 싣지 않고 이것을 쓴다. pass(i, 토큰) 은 i 번째 위젯이 토큰을 받은 것처럼 한다. */
export function fakeTurnstile() {
  const widget = { render: vi.fn((_el: HTMLElement, _o: Record<string, unknown>) => `w${widget.render.mock.calls.length}`), reset: vi.fn(), remove: vi.fn() };
  vi.stubGlobal("turnstile", widget);
  const pass = (i: number, token: string) => (widget.render.mock.calls[i]![1].callback as (t: string) => void)(token);
  return { widget, pass };
}

type Place = { place_name: string; x: string; y: string };

/**
 * 가짜 카카오맵 SDK(6-H). window.kakao.maps 를 둔다 — 있으면 로더가 스크립트를 싣지 않는다. 모양은 Kakao 지도 Web API Docs 의 Map·Marker·LatLng·event·
 * services.Places(결과는 로컬 API 의 place_name·x(경도)·y(위도) 문자열)다. click(lat, lng) 은 지도를 누른 것처럼, zoom(level) 은 확대가 바뀐 것처럼 한다.
 */
export function fakeKakao(places: Place[] = []) {
  class LatLng {
    constructor(readonly lat: number, readonly lng: number) {}
    getLat() { return this.lat; }
    getLng() { return this.lng; }
  }
  const listeners: Record<string, (e?: { latLng: LatLng }) => void> = {};
  const map = {
    el: null as HTMLElement | null,
    center: new LatLng(0, 0),
    level: 0,
    setCenter: vi.fn((c: LatLng) => { map.center = c; }),
    getCenter: () => map.center,
    setLevel: vi.fn((l: number) => { map.level = l; }),
    getLevel: () => map.level,
  };
  const marker = { position: null as LatLng | null, setPosition: vi.fn((p: LatLng) => { marker.position = p; }) };
  const search = vi.fn((_q: string, cb: (r: Place[], status: string) => void) => cb(places, places.length ? "OK" : "ZERO_RESULT"));
  const maps = {
    load: vi.fn((cb: () => void) => cb()),
    LatLng,
    Map: vi.fn(function (el: HTMLElement, o: { center: LatLng; level: number }) {
      Object.assign(map, { el, center: o.center, level: o.level });
      return map;
    }),
    Marker: vi.fn(function (o: { position: LatLng }) {
      marker.position = o.position;
      return marker;
    }),
    event: { addListener: vi.fn((_target: unknown, type: string, fn: (e?: { latLng: LatLng }) => void) => { listeners[type] = fn; }) },
    services: { Places: vi.fn(function () { return { keywordSearch: search }; }), Status: { OK: "OK", ZERO_RESULT: "ZERO_RESULT", ERROR: "ERROR" } },
  };
  vi.stubGlobal("kakao", { maps });
  const click = (lat: number, lng: number) => listeners.click!({ latLng: new LatLng(lat, lng) });
  const zoom = (level: number) => {
    map.level = level;
    listeners.zoom_changed!();
  };
  return { maps, map, marker, search, click, zoom };
}
