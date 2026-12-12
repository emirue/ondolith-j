import { act, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { ShopRoute } from "./ShopRoute";

afterEach(() => vi.unstubAllGlobals());

// 공개 쇼핑몰 chunk 를 불러온 횟수. 팩토리는 파일에서 처음 import 될 때 한 번만 돈다 — 읽는 중·cms 시험을 shop 시험보다 앞에 둔다
const loads = vi.hoisted(() => ({ n: 0 }));
vi.mock("@/features/storefront", () => {
  loads.n += 1;
  return { default: ({ screen }: { screen: string }) => <h1>쇼핑몰 화면 {screen}</h1> };
});

const settle = () => act(() => new Promise((r) => setTimeout(r, 30)));

describe("쇼핑몰 문(P3B-19)", () => {
  it("P3B_19_사이트를_읽는_동안은_아무것도_그리지_않는다", async () => {
    mockApi(() => new Promise<Response>(() => {}));
    const { container } = renderWithQuery(<ShopRoute screen="list" />, "/shop");
    await settle();
    expect(container).toBeEmptyDOMElement();
    expect(loads.n).toBe(0);
  });

  it("P3B_19_cms_와_실패면_찾을_수_없습니다이고_storefront_를_불러오지_않는다", async () => {
    for (const site of [json(200, { name: "사이트", type: "cms" }), json(500, { status: 500 })]) {
      mockApi(() => site.clone());
      const { unmount } = renderWithQuery(<ShopRoute screen="list" />, "/shop");
      expect(await screen.findByRole("heading", { name: "찾을 수 없습니다" })).toBeInTheDocument();
      await settle();
      unmount();
    }
    expect(loads.n).toBe(0);
  });

  it("P3B_19_shop_이면_화면을_그린다", async () => {
    mockApi(() => json(200, { name: "사이트", type: "shop" }));
    renderWithQuery(<ShopRoute screen="product" />, "/shop/p/x");
    expect(await screen.findByRole("heading", { name: "쇼핑몰 화면 product" })).toBeInTheDocument();
    expect(loads.n).toBe(1);
  });
});
