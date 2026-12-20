import { cleanup, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { HomePage } from "./HomePage";

afterEach(() => {
  vi.unstubAllGlobals();
  cleanup();
  document.head.querySelectorAll("title").forEach((t) => t.remove());
});

type Home = { page: unknown; posts: unknown[] };
const EMPTY: Home = { page: null, posts: [] };
const intro = { slug: "intro", title: "환영합니다", body_html: "<p><strong>우리 가게</strong></p>", template: "default" };
const post = (n: number) => ({ board_slug: "news", board_name: "공지", id: `00000000-0000-4000-8000-00000000000${n}`, title: `글${n}`, created_at: "2026-12-20T01:02:03Z" });
const product = { id: "11111111-1111-4111-8111-111111111111", slug: "mug", name: "머그컵", price: 12000, price_varies: false, sold_out: false, image_id: null };

function renderHome(home: Home, can: Record<string, boolean> = {}, type = "cms", products: unknown[] = []) {
  return mockApi((req) => {
    if (req.url.endsWith("/api/site")) return json(200, { name: "우리 사이트", type });
    if (req.url.endsWith("/api/home")) return json(200, home);
    if (req.url.includes("/api/shop/products")) return json(200, { items: products, page: 1, has_next: false });
    if (req.url.endsWith("/api/me")) return json(200, { user: null, can });
    return json(404, {});
  });
}

describe("홈", () => {
  it("소개가_있으면_소개_제목이_h1_본문이_그려지고_문서_제목은_사이트_이름", async () => {
    renderHome({ ...EMPTY, page: intro });
    renderWithQuery(<HomePage />);
    expect(await screen.findByRole("heading", { level: 1, name: "환영합니다" })).toBeInTheDocument();
    expect(document.querySelector(".rich strong")?.textContent).toBe("우리 가게");
    await waitFor(() => expect(document.title).toBe("우리 사이트"));
  });

  it("소개가_없으면_h1_은_사이트_이름", async () => {
    renderHome({ ...EMPTY, posts: [post(1)] });
    renderWithQuery(<HomePage />);
    expect(await screen.findByRole("heading", { level: 1, name: "우리 사이트" })).toBeInTheDocument();
  });

  it("최근_글이_있으면_구역이_그려지고_글_링크가_걸린다", async () => {
    renderHome({ ...EMPTY, posts: [post(1), post(2)] });
    renderWithQuery(<HomePage />);
    expect(await screen.findByRole("heading", { level: 2, name: "최근 글" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: /글1/ })).toHaveAttribute("href", "/board/news/00000000-0000-4000-8000-000000000001");
    expect(screen.getAllByText("공지")).toHaveLength(2);
  });

  it("신상품이_있으면_구역이_그려지고_상품_링크와_가격이_보인다", async () => {
    renderHome(EMPTY, {}, "shop", [product]);
    renderWithQuery(<HomePage />);
    expect(await screen.findByRole("heading", { level: 2, name: "신상품" })).toBeInTheDocument();
    expect(await screen.findByRole("link", { name: "머그컵" })).toHaveAttribute("href", "/shop/p/mug");
    expect(screen.getByText("12,000원")).toBeInTheDocument();
  });

  it("shop_이면_상품은_여섯_개까지만_그린다", async () => {
    const many = Array.from({ length: 8 }, (_, i) => ({ ...product, id: `id${i}`, slug: `p${i}`, name: `상품${i}` }));
    renderHome(EMPTY, {}, "shop", many);
    renderWithQuery(<HomePage />);
    expect(await screen.findAllByRole("link", { name: /^상품\d$/ })).toHaveLength(6);
  });

  it("cms_이면_상품_목록을_요청하지_않는다", async () => {
    const f = renderHome({ ...EMPTY, posts: [post(1)] });
    renderWithQuery(<HomePage />);
    await screen.findByRole("heading", { level: 2, name: "최근 글" });
    expect(f.mock.calls.some(([req]) => req.url.includes("/api/shop/products"))).toBe(false);
  });

  it("shop_이고_상품도_없으면_빈_홈_안내가_관리자에게_보인다", async () => {
    renderHome(EMPTY, { "admin.access": true }, "shop", []);
    renderWithQuery(<HomePage />);
    expect(await screen.findByText(/홈이 비어 있습니다/)).toBeInTheDocument();
  });

  it("글도_상품도_없으면_구역_제목을_그리지_않는다", async () => {
    renderHome({ ...EMPTY, page: intro });
    renderWithQuery(<HomePage />);
    await screen.findByRole("heading", { level: 1, name: "환영합니다" });
    expect(screen.queryByRole("heading", { level: 2 })).toBeNull();
  });

  it("비어_있고_관리_권한이_있으면_안내와_링크가_보인다", async () => {
    renderHome(EMPTY, { "admin.access": true });
    renderWithQuery(<HomePage />);
    expect(await screen.findByText(/홈이 비어 있습니다/)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "페이지 만들기" })).toHaveAttribute("href", "/admin/pages");
    expect(screen.getByRole("link", { name: "사이트 설정" })).toHaveAttribute("href", "/admin/settings");
  });

  it("비어_있어도_관리_권한이_없으면_안내가_없다", async () => {
    renderHome(EMPTY, {});
    renderWithQuery(<HomePage />);
    await screen.findByRole("heading", { level: 1, name: "우리 사이트" });
    await waitFor(() => expect(screen.queryByText(/홈이 비어 있습니다/)).toBeNull());
  });

  it("홈을_읽지_못하면_고정_문구", async () => {
    mockApi((req) => (req.url.endsWith("/api/site") ? json(200, { name: "우리 사이트", type: "cms" }) : json(500, { detail: "비밀-detail" })));
    renderWithQuery(<HomePage />);
    expect(await screen.findByRole("alert")).toHaveTextContent("홈을 불러오지 못했습니다");
    expect(document.body.textContent).not.toContain("비밀-detail");
  });
});
