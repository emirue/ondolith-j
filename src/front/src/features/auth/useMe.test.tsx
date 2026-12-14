import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook } from "@testing-library/react";
import type { ReactNode } from "react";
import { MemoryRouter } from "react-router";
import { afterEach, expect, it, vi } from "vitest";
import { mockApi } from "@/test-api";
import { useForget, useLogout } from "./useMe";

afterEach(() => vi.unstubAllGlobals());

it("로그아웃하면_shop_쿼리를_지운다", async () => {
  // 3-B 5.1·P3B-21: 장바구니는 요청자마다 다르다 — 로그아웃 뒤 같은 탭에 앞 사람의 장바구니가 남지 않는다
  mockApi(() => new Response(null, { status: 204 }));
  const client = new QueryClient();
  client.setQueryData(["shop", "cart"], { items: [{ id: "x" }], total: 0, over_limit: false });
  const wrapper = ({ children }: { children: ReactNode }) => (
    <QueryClientProvider client={client}>
      <MemoryRouter>{children}</MemoryRouter>
    </QueryClientProvider>
  );
  const { result } = renderHook(useLogout, { wrapper });
  await result.current();
  expect(client.getQueryData(["shop", "cart"])).toBeUndefined();
});

it("useForget_은_shop_쿼리를_지우고_요청을_보내지_않는다", () => {
  // 3-J P3J-10: 탈퇴는 서버가 세션을 끝낸다 — 로그아웃 요청 없이 같은 정리만 한다
  const f = mockApi(() => new Response(null, { status: 204 }));
  const client = new QueryClient();
  client.setQueryData(["shop", "cart"], { items: [{ id: "x" }], total: 0, over_limit: false });
  const wrapper = ({ children }: { children: ReactNode }) => (
    <QueryClientProvider client={client}>
      <MemoryRouter>{children}</MemoryRouter>
    </QueryClientProvider>
  );
  const { result } = renderHook(useForget, { wrapper });
  act(() => result.current());
  expect(client.getQueryData(["shop", "cart"])).toBeUndefined();
  expect(f).not.toHaveBeenCalled();
});
