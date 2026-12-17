import { screen, waitFor } from "@testing-library/react";
import { Component, type ReactNode } from "react";
import { afterEach, describe, expect, it, onTestFinished, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { App } from "./App";

afterEach(() => vi.unstubAllGlobals());

describe("첫 진입 분기", () => {
  it("health 가 install 이면 설치 화면", async () => {
    mockApi(() => json(200, { state: "install", version: "t" }));
    renderWithQuery(<App />);
    expect(await screen.findByRole("heading", { name: "사이트 설치" })).toBeInTheDocument();
  });

  it("health 가 running 이면 홈에 사이트 이름", async () => {
    mockApi((req) =>
      req.url.endsWith("/api/site") ? json(200, { name: "내 사이트", type: "cms" }) : json(200, { state: "running", version: "t" }),
    );
    renderWithQuery(<App />);
    expect(await screen.findByRole("heading", { name: "내 사이트" })).toBeInTheDocument();
  });

  // 6-G: 운영 상태의 공개 화면에 GA4 가 붙어 있다(막는 화면·경로만 보내기는 useAnalytics.test). 설치 화면은 Running 밖이다
  it("운영_상태의_공개_화면에_GA4_측정_ID_가_있으면_gtag_js_를_싣는다", async () => {
    onTestFinished(() => {
      document.head.querySelectorAll("script").forEach((s) => s.remove());
      for (const k of ["dataLayer", "gtag", "ga-disable-G-APP1"]) Reflect.deleteProperty(window, k);
    });
    mockApi((req) =>
      req.url.endsWith("/api/site") ? json(200, { name: "내 사이트", type: "cms", ga4_id: "G-APP1" }) : json(200, { state: "running", version: "t" }),
    );
    renderWithQuery(<App />);
    await waitFor(() => expect(document.head.querySelector('script[src="https://www.googletagmanager.com/gtag/js?id=G-APP1"]')).not.toBeNull());
  });

  it("홈의_문서_제목이_사이트_이름", async () => {
    onTestFinished(() => document.head.querySelectorAll("title").forEach((t) => t.remove()));
    mockApi((req) =>
      req.url.endsWith("/api/site") ? json(200, { name: "내 사이트", type: "cms" }) : json(200, { state: "running", version: "t" }),
    );
    renderWithQuery(<App />);
    await waitFor(() => expect(document.title).toBe("내 사이트"));
  });

  it("사이트_정보가_실패하면_홈에_문서_제목을_그리지_않는다", async () => {
    mockApi((req) => (req.url.endsWith("/api/site") ? json(500, { status: 500 }) : json(200, { state: "running", version: "t" })));
    renderWithQuery(<App />);
    expect(await screen.findByRole("alert")).toHaveTextContent("사이트 정보를 불러오지 못했습니다");
    expect(document.head.querySelectorAll("title")).toHaveLength(0);
  });

  it("관리자_화면에는_사이트_메뉴와_바닥글이_없고_메뉴를_부르지_않는다", async () => {
    const f = mockApi((req) => {
      if (req.url.endsWith("/api/admin")) return json(403, { status: 403, detail: "권한이 없습니다" });
      if (req.url.endsWith("/api/me")) return json(200, { user: null, can: {} });
      if (req.url.endsWith("/api/menus")) return json(200, { items: [{ title: "소개", url: "/about", children: [] }] });
      return json(200, { state: "running", version: "t" });
    });
    renderWithQuery(<App />, "/admin/oplog");
    expect(await screen.findByRole("heading", { name: "권한이 없습니다" })).toBeInTheDocument();
    expect(screen.queryByRole("navigation", { name: "사이트 메뉴" })).toBeNull();
    expect(screen.queryByRole("contentinfo")).toBeNull();
    expect(f.mock.calls.some(([r]) => r.url.endsWith("/api/menus"))).toBe(false);
    const html = document.documentElement;
    expect(html).not.toHaveClass("dark");
    expect(html.hasAttribute("style")).toBe(false);
    expect(html.hasAttribute("data-theme-pending")).toBe(false);
    expect(Object.keys(html.dataset)).toEqual([]);
  });

  it("운영 상태에서 /login 이면 로그인 화면", async () => {
    mockApi((req) => (req.url.endsWith("/api/me") ? json(200, { user: null, can: {} }) : json(200, { state: "running", version: "t" })));
    renderWithQuery(<App />, "/login");
    expect(await screen.findByRole("heading", { name: "로그인" })).toBeInTheDocument();
  });

  it("운영_상태에서_password_new_는_페이지_본문이_아니라_새_비밀번호_화면", async () => {
    const f = mockApi((req) => (req.url.endsWith("/api/me") ? json(200, { user: null, can: {} }) : json(200, { state: "running", version: "t" })));
    renderWithQuery(<App />, "/password/new");
    expect(await screen.findByRole("heading", { level: 1, name: "새 비밀번호 정하기" })).toBeInTheDocument();
    expect(f.mock.calls.some(([r]) => new URL(r.url).pathname.startsWith("/api/pages"))).toBe(false);
  });

  it("운영_상태에서_password_reset_은_페이지_본문이_아니라_비밀번호_찾기_화면", async () => {
    const f = mockApi((req) => (req.url.endsWith("/api/me") ? json(200, { user: null, can: {} }) : json(200, { state: "running", version: "t" })));
    renderWithQuery(<App />, "/password/reset");
    expect(await screen.findByRole("heading", { level: 1, name: "비밀번호 찾기" })).toBeInTheDocument();
    expect(f.mock.calls.some(([r]) => new URL(r.url).pathname.startsWith("/api/pages"))).toBe(false);
  });

  it("운영_상태에서_verify_는_페이지_본문이_아니라_이메일_확인_화면", async () => {
    const f = mockApi((req) => (req.url.endsWith("/api/me") ? json(200, { user: null, can: {} }) : json(200, { state: "running", version: "t" })));
    renderWithQuery(<App />, "/verify");
    expect(await screen.findByRole("heading", { level: 1, name: "이메일 확인" })).toBeInTheDocument();
    expect(f.mock.calls.some(([r]) => new URL(r.url).pathname.startsWith("/api/pages"))).toBe(false);
  });

  it("운영_상태에서_signup_은_페이지_본문이_아니라_회원가입_화면", async () => {
    const f = mockApi((req) => (req.url.endsWith("/api/me") ? json(200, { user: null, can: {} }) : json(200, { state: "running", version: "t" })));
    renderWithQuery(<App />, "/signup");
    expect(await screen.findByRole("heading", { level: 1, name: "회원가입" })).toBeInTheDocument();
    expect(f.mock.calls.some(([r]) => new URL(r.url).pathname.startsWith("/api/pages"))).toBe(false);
  });

  it("운영_상태에서_shop_은_페이지_본문이_아니라_쇼핑몰_화면", async () => {
    // P3B-19: 정적 마디 /shop 이 동적 마디 /:slug 보다 앞선다. 쇼핑몰 chunk 는 가짜가 아니다
    const f = mockApi((req) => {
      const { pathname } = new URL(req.url);
      if (pathname === "/api/me") return json(200, { user: null, can: {} });
      if (pathname === "/api/site") return json(200, { name: "내 가게", type: "shop" });
      if (pathname === "/api/shop/categories") return json(200, []);
      if (pathname === "/api/shop/cart") return json(200, { items: [], total: 0, over_limit: false });
      if (pathname === "/api/shop/products") return json(200, { items: [], page: 1, has_next: false });
      return json(200, { state: "running", version: "t" });
    });
    renderWithQuery(<App />, "/shop");
    expect(await screen.findByRole("heading", { level: 1, name: "상품" })).toBeInTheDocument();
    expect(f.mock.calls.some(([r]) => new URL(r.url).pathname.startsWith("/api/pages"))).toBe(false);
  });

  it("운영_상태에서_checkout_과_shop_terms_는_쇼핑몰_화면", async () => {
    // 스펙 9절 12: 정적 마디 /checkout·/shop/terms/:id 가 동적 마디 /:slug 보다 앞선다
    const f = mockApi((req) => {
      const { pathname } = new URL(req.url);
      if (pathname === "/api/me") return json(200, { user: null, can: {} });
      if (pathname === "/api/site") return json(200, { name: "내 가게", type: "shop" });
      if (pathname === "/api/shop/categories") return json(200, []);
      if (pathname === "/api/shop/cart") return json(200, { items: [], total: 0, over_limit: false });
      if (pathname === "/api/shop/checkout") return json(200, { items: [], subtotal_amount: 0, shipping_fee: 0, total_amount: 0, over_limit: false, terms: [] });
      if (pathname.startsWith("/api/shop/terms/")) return json(200, { id: "t1", kind: "이용약관", version: "1.0", body: "본문", effective_at: "2026-12-01T00:00:00Z", is_required: true });
      return json(200, { state: "running", version: "t" });
    });
    const { unmount } = renderWithQuery(<App />, "/checkout");
    expect(await screen.findByRole("heading", { level: 1, name: "주문서" })).toBeInTheDocument();
    unmount();
    renderWithQuery(<App />, "/shop/terms/t1");
    expect(await screen.findByRole("heading", { level: 1, name: "이용약관 (1.0)" })).toBeInTheDocument();
    expect(f.mock.calls.some(([r]) => new URL(r.url).pathname.startsWith("/api/pages"))).toBe(false);
  });

  it("P3D_21_checkout_success_와_fail_은_쇼핑몰_화면", async () => {
    // 3-D 6.3: 두 마디짜리 정적 주소가 쇼핑몰 문(ShopRoute) 아래에 있다
    const f = mockApi((req) => {
      const { pathname } = new URL(req.url);
      if (pathname === "/api/me") return json(200, { user: null, can: {} });
      if (pathname === "/api/site") return json(200, { name: "내 가게", type: "shop" });
      if (pathname === "/api/shop/categories") return json(200, []);
      if (pathname === "/api/shop/cart") return json(200, { items: [], total: 0, over_limit: false });
      if (pathname === "/api/shop/payments/confirm") return json(200, { order_no: "20261212-ACDEFGHJKM", status: "paid", total_amount: 32000 });
      return json(200, { state: "running", version: "t" });
    });
    const { unmount } = renderWithQuery(<App />, "/checkout/success?order=20261212-ACDEFGHJKM");
    expect(await screen.findByRole("heading", { level: 1, name: "결제 결과" })).toBeInTheDocument();
    expect(await screen.findByText("결제를 마쳤습니다")).toBeInTheDocument();
    unmount();
    renderWithQuery(<App />, "/checkout/fail?code=PAY_PROCESS_CANCELED");
    expect(await screen.findByRole("heading", { level: 1, name: "결제 실패" })).toBeInTheDocument();
    expect(f.mock.calls.some(([r]) => new URL(r.url).pathname.startsWith("/api/pages"))).toBe(false);
  });

  it("P3H2_15_exchange_success_와_fail_은_쇼핑몰_화면", async () => {
    // 3-H2b 계획 해석 9: 교환 차액 결제의 성공·실패 주소도 쇼핑몰 문 아래의 같은 화면이다
    const f = mockApi((req) => {
      const { pathname } = new URL(req.url);
      if (pathname === "/api/me") return json(200, { user: null, can: {} });
      if (pathname === "/api/site") return json(200, { name: "내 가게", type: "shop" });
      if (pathname === "/api/shop/categories") return json(200, []);
      if (pathname === "/api/shop/cart") return json(200, { items: [], total: 0, over_limit: false });
      if (pathname === "/api/shop/exchange-payments/confirm") return json(200, { order_no: "20261212-ACDEFGHJKM", status: "approved", amount: 2000 });
      return json(200, { state: "running", version: "t" });
    });
    const { unmount } = renderWithQuery(<App />, "/exchange/success?return=5e700000-0000-4000-8000-000000000001");
    expect(await screen.findByRole("heading", { level: 1, name: "결제 결과" })).toBeInTheDocument();
    expect(await screen.findByText("차액 결제를 마쳤습니다")).toBeInTheDocument();
    unmount();
    renderWithQuery(<App />, "/exchange/fail?code=PAY_PROCESS_CANCELED");
    expect(await screen.findByRole("heading", { level: 1, name: "결제 실패" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "주문 내역으로" })).toHaveAttribute("href", "/orders");
    expect(f.mock.calls.some(([r]) => new URL(r.url).pathname.startsWith("/api/pages"))).toBe(false);
  });

  it("관리자_머리글에는_회원가입_링크가_없다", async () => {
    mockApi((req) => {
      if (req.url.endsWith("/api/admin")) return json(403, { status: 403, detail: "권한이 없습니다" });
      if (req.url.endsWith("/api/me")) return json(200, { user: null, can: {} });
      if (req.url.endsWith("/api/site")) return json(200, { name: "사이트", signup_open: true });
      return json(200, { state: "running", version: "t" });
    });
    renderWithQuery(<App />, "/admin/oplog");
    expect(await screen.findByRole("heading", { name: "권한이 없습니다" })).toBeInTheDocument();
    expect(await screen.findByRole("link", { name: "로그인" })).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "회원가입" })).toBeNull();
  });

  it("관리자 하위 주소에서 로그인하지 않았으면 로그인 화면", async () => {
    mockApi((req) => {
      if (req.url.endsWith("/api/admin")) return json(401, { status: 401, detail: "로그인이 필요합니다" });
      if (req.url.endsWith("/api/me")) return json(200, { user: null, can: {} });
      return json(200, { state: "running", version: "t" });
    });
    renderWithQuery(<App />, "/admin/oplog?page=2");
    expect(await screen.findByRole("heading", { name: "로그인" })).toBeInTheDocument();
  });

  it("운영 상태에서 없는 주소면 찾을 수 없습니다", async () => {
    mockApi((req) => (req.url.endsWith("/api/me") ? json(200, { user: null, can: {} }) : json(200, { state: "running", version: "t" })));
    renderWithQuery(<App />, "/없는/주소");
    expect(await screen.findByRole("heading", { name: "찾을 수 없습니다" })).toBeInTheDocument();
  });

  it("관리자_아래_없는_주소면_찾을_수_없습니다", async () => {
    mockApi((req) => (req.url.endsWith("/api/me") ? json(200, { user: null, can: {} }) : json(200, { state: "running", version: "t" })));
    renderWithQuery(<App />, "/admin/없는-주소");
    expect(await screen.findByRole("heading", { name: "찾을 수 없습니다" })).toBeInTheDocument();
  });

  it("운영 상태에서 /about 이면 공개 페이지", async () => {
    mockApi((req) => {
      if (req.url.endsWith("/api/me")) return json(200, { user: null, can: {} });
      if (req.url.endsWith("/api/site")) return json(200, { name: "내 사이트", type: "cms" });
      if (req.url.endsWith("/api/pages/about")) return json(200, { slug: "about", title: "소개", body_html: "<p>a</p>" });
      return json(200, { state: "running", version: "t" });
    });
    renderWithQuery(<App />, "/about");
    expect(await screen.findByRole("heading", { level: 1, name: "소개" })).toBeInTheDocument();
  });

  it("운영_상태에서_board_슬러그는_페이지가_아니라_게시판_목록이다", async () => {
    const U = "00000000-0000-4000-8000-000000000001";
    const f = mockApi((req) => {
      const { pathname } = new URL(req.url);
      if (pathname === "/api/me") return json(200, { user: null, can: {} });
      if (pathname === "/api/site") return json(200, { name: "내 사이트", type: "cms" });
      if (pathname === "/api/boards/free") return json(200, { slug: "free", name: "자유 게시판", skin: "default", per_page: 20, allow_secret: false, can: { write: false } });
      if (pathname === "/api/boards/free/posts") return json(200, { items: [{ id: U, title: "첫 글", author_name: null, created_at: "2026-12-01T00:00:00Z", view_count: 0, pinned: false, secret: false }], total: 1, page: 1, last_page: 1 });
      if (pathname === `/api/boards/free/posts/${U}`) return json(200, { id: U, title: "첫 글", body_html: "<p>본문</p>", author_name: null, created_at: "2026-12-01T00:00:00Z", updated_at: "2026-12-01T00:00:00Z", view_count: 1, pinned: false, secret: false, can: { edit: false } });
      return json(200, { state: "running", version: "t" });
    });
    const { unmount } = renderWithQuery(<App />, "/board/free");
    expect(await screen.findByRole("heading", { level: 1, name: "자유 게시판" })).toBeInTheDocument();
    unmount();
    renderWithQuery(<App />, `/board/free/${U}`);
    expect(await screen.findByRole("heading", { level: 1, name: "첫 글" })).toBeInTheDocument();
    const paths = f.mock.calls.map(([r]) => new URL(r.url).pathname);
    expect(paths).toContain("/api/boards/free/posts");
    expect(paths).toContain(`/api/boards/free/posts/${U}`);
    expect(paths.some((p) => p.startsWith("/api/pages"))).toBe(false);
  });

  it("관리자_묶음을_불러오지_못하면_대체_화면", async () => {
    // 배포 뒤 옛 chunk 가 404 인 꼴(스펙 8절): lazy 의 import 가 거절된다. App 을 새로 읽어 앞 시험이 채운 lazy 캐시를 피한다
    vi.resetModules();
    vi.doMock("@/features/auth/AdminGate", () => {
      throw new Error("chunk 없음");
    });
    onTestFinished(() => vi.doUnmock("@/features/auth/AdminGate"));
    const { App: Fresh } = await import("./App");
    mockApi((req) => (req.url.endsWith("/api/me") ? json(200, { user: null, can: {} }) : json(200, { state: "running", version: "t" })));
    renderWithQuery(<Fresh />, "/admin/pages/new");
    const heading = await screen.findByRole("heading", { level: 1, name: "관리자 화면을 불러오지 못했습니다. 새로 고침하세요" });
    expect(heading).toHaveFocus();
  });

  it("설치_chunk_를_받지_못하면_대체_문구", async () => {
    // 설치 중 재배포로 옛 chunk 가 404 인 꼴: 지금은 빈 화면(M-4). App 을 새로 읽어 lazy 캐시를 피한다
    vi.resetModules();
    vi.doMock("@/features/install/InstallPage", () => {
      throw new Error("chunk 없음");
    });
    onTestFinished(() => vi.doUnmock("@/features/install/InstallPage"));
    const { App: Fresh } = await import("./App");
    mockApi(() => json(200, { state: "install", version: "t" }));
    renderWithQuery(<Fresh />);
    const heading = await screen.findByRole("heading", { level: 1, name: "설치 화면을 불러오지 못했습니다. 새로 고침하세요" });
    expect(heading).toHaveFocus();
  });

  it("로그인_chunk_를_받지_못하면_대체_문구", async () => {
    vi.resetModules();
    vi.doMock("@/features/auth/LoginPage", () => {
      throw new Error("chunk 없음");
    });
    onTestFinished(() => vi.doUnmock("@/features/auth/LoginPage"));
    const { App: Fresh } = await import("./App");
    mockApi((req) => (req.url.endsWith("/api/me") ? json(200, { user: null, can: {} }) : json(200, { state: "running", version: "t" })));
    renderWithQuery(<Fresh />, "/login");
    const heading = await screen.findByRole("heading", { level: 1, name: "로그인 화면을 불러오지 못했습니다. 새로 고침하세요" });
    expect(heading).toHaveFocus();
  });

  it("내_정보_chunk_를_받지_못하면_대체_문구", async () => {
    vi.resetModules();
    vi.doMock("@/features/auth/MePage", () => {
      throw new Error("chunk 없음");
    });
    onTestFinished(() => vi.doUnmock("@/features/auth/MePage"));
    const { App: Fresh } = await import("./App");
    mockApi((req) => (req.url.endsWith("/api/me") ? json(200, { user: null, can: {} }) : json(200, { state: "running", version: "t" })));
    renderWithQuery(<Fresh />, "/me");
    const heading = await screen.findByRole("heading", { level: 1, name: "내 정보 화면을 불러오지 못했습니다. 새로 고침하세요" });
    expect(heading).toHaveFocus();
  });

  it("비밀번호_변경_chunk_를_받지_못하면_대체_문구", async () => {
    vi.resetModules();
    vi.doMock("@/features/auth/MePasswordPage", () => {
      throw new Error("chunk 없음");
    });
    onTestFinished(() => vi.doUnmock("@/features/auth/MePasswordPage"));
    const { App: Fresh } = await import("./App");
    mockApi((req) => (req.url.endsWith("/api/me") ? json(200, { user: null, can: {} }) : json(200, { state: "running", version: "t" })));
    renderWithQuery(<Fresh />, "/me/password");
    const heading = await screen.findByRole("heading", { level: 1, name: "비밀번호 변경 화면을 불러오지 못했습니다. 새로 고침하세요" });
    expect(heading).toHaveFocus();
  });

  it("글쓰기_chunk_를_받지_못하면_대체_문구", async () => {
    vi.resetModules();
    vi.doMock("@/features/boards/PostEditPage", () => {
      throw new Error("chunk 없음");
    });
    onTestFinished(() => vi.doUnmock("@/features/boards/PostEditPage"));
    const { App: Fresh } = await import("./App");
    mockApi((req) => (req.url.endsWith("/api/me") ? json(200, { user: null, can: {} }) : json(200, { state: "running", version: "t" })));
    renderWithQuery(<Fresh />, "/board/free/write");
    const heading = await screen.findByRole("heading", { level: 1, name: "글쓰기 화면을 불러오지 못했습니다. 새로 고침하세요" });
    expect(heading).toHaveFocus();
  });

  it("응답이 없으면(전환 중 새로고침) 대기 화면", async () => {
    mockApi(() => {
      throw new TypeError("연결 실패");
    });
    renderWithQuery(<App />);
    expect(await screen.findByRole("heading", { name: "사이트를 준비하고 있습니다" })).toBeInTheDocument();
  });

  describe("렌더 오류 경계(1-D2 스펙 6.6)", () => {
    const MESSAGE = "화면을 표시하지 못했습니다. 새로 고침하세요";
    // 경계가 없으면 오류가 바깥까지 올라간다 — 시험이 그 바깥을 잡는다
    class Outer extends Component<{ children: ReactNode }, { failed: boolean }> {
      state = { failed: false };
      static getDerivedStateFromError() {
        return { failed: true };
      }
      render() {
        return this.state.failed ? <p>바깥 경계</p> : this.props.children;
      }
    }
    const running = (req: Request) => {
      if (req.url.endsWith("/api/me")) return json(200, { user: null, can: {} });
      if (req.url.endsWith("/api/site")) return json(200, { name: "내 사이트", type: "cms" });
      if (req.url.endsWith("/api/menus")) return json(200, { items: [] });
      return json(200, { state: "running", version: "t" });
    };

    it("공개_화면이_던지면_고정_문구와_초점", async () => {
      vi.spyOn(console, "error").mockImplementation(() => {});
      onTestFinished(() => { vi.restoreAllMocks(); });
      vi.resetModules();
      vi.doMock("@/features/page/PageView", () => ({
        PageView: () => {
          throw new Error("boom");
        },
      }));
      onTestFinished(() => vi.doUnmock("@/features/page/PageView"));
      const { App: Fresh } = await import("./App");
      mockApi(running);
      renderWithQuery(<Outer><Fresh /></Outer>, "/about");
      const heading = await screen.findByRole("heading", { level: 1, name: MESSAGE });
      expect(heading).toHaveFocus();
      expect(screen.queryByText("바깥 경계")).toBeNull();
      expect(document.body.textContent).not.toContain("boom");
    });

    it("관리자_화면이_던지면_경계가_없다", async () => {
      vi.spyOn(console, "error").mockImplementation(() => {});
      onTestFinished(() => { vi.restoreAllMocks(); });
      vi.resetModules();
      vi.doMock("@/features/auth/AdminGate", () => ({
        default: () => {
          throw new Error("boom");
        },
      }));
      onTestFinished(() => vi.doUnmock("@/features/auth/AdminGate"));
      const { App: Fresh } = await import("./App");
      mockApi(running);
      renderWithQuery(<Outer><Fresh /></Outer>, "/admin/pages");
      expect(await screen.findByText("바깥 경계")).toBeInTheDocument();
      expect(screen.queryByText(MESSAGE)).toBeNull();
    });
  });
});
