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
