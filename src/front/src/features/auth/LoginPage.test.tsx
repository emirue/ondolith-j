import { useQueryClient, type QueryClient } from "@tanstack/react-query";
import { fireEvent, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, LocationProbe, mockApi, renderWithQuery } from "@/test-api";
import { LoginPage } from "./LoginPage";

afterEach(() => vi.unstubAllGlobals());

function renderLogin(route = "/login?next=/admin") {
  return renderWithQuery(
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route path="*" element={<LocationProbe />} />
    </Routes>,
    route,
  );
}

async function submit(email = "admin@ondolith.test", password = "login-pass-4b2e") {
  const user = userEvent.setup();
  await user.type(screen.getByLabelText("이메일"), email);
  await user.type(screen.getByLabelText("비밀번호"), password);
  await user.click(screen.getByRole("button", { name: "로그인" }));
}

describe("로그인 화면", () => {
  it("비밀번호_찾기_링크가_폼_아래에_있다", () => {
    mockApi(() => json(200, { user: null, can: {} }));
    renderLogin();
    const link = screen.getByRole("link", { name: "비밀번호 찾기" });
    expect(link).toHaveAttribute("href", "/password/reset");
    expect(document.querySelector("form")!.compareDocumentPosition(link) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it("회원가입_링크는_signup_open_이_true_일_때만_순서는_회원가입_비밀번호_찾기", async () => {
    for (const [site, shows] of [[{ signup_open: true }, true], [{ signup_open: false }, false], [{}, false], ["fail", false]] as const) {
      mockApi((req) => (new URL(req.url).pathname === "/api/site" ? (site === "fail" ? json(500, { status: 500 }) : json(200, site)) : json(200, { user: null, can: {} })));
      const { unmount } = renderLogin();
      const find = screen.getByRole("link", { name: "비밀번호 찾기" });
      if (shows) {
        const signup = await screen.findByRole("link", { name: "회원가입" });
        expect(signup).toHaveAttribute("href", "/signup");
        expect(signup.compareDocumentPosition(find) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
      } else {
        await new Promise((r) => setTimeout(r, 30));
        expect(screen.queryByRole("link", { name: "회원가입" })).toBeNull();
      }
      unmount();
    }
  });

  it("email_unverified_403_이면_서버_문구_알림_초점", async () => {
    const detail = "이메일 확인이 끝나지 않았습니다. 확인 메일을 다시 보냈습니다.";
    mockApi((req) =>
      req.url.endsWith("/api/auth/login")
        ? new Response(JSON.stringify({ type: "urn:ondolithj:problem:email-unverified", status: 403, detail }), { status: 403, headers: { "Content-Type": "application/problem+json" } })
        : json(200, { user: null, can: {} }),
    );
    renderLogin();
    await submit();
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent(detail);
    expect(alert).toHaveFocus();
  });

  it("성공하면 next 로 간다", async () => {
    const api = mockApi((req) => (req.url.endsWith("/api/auth/login") ? new Response(null, { status: 204 }) : json(200, { user: null, can: {} })));
    renderLogin();
    await submit();
    expect(await screen.findByTestId("location")).toHaveTextContent("/admin");
    const login = api.mock.calls.map(([r]) => r).find((r) => r.url.endsWith("/api/auth/login"))!;
    expect(login.method).toBe("POST");
    expect(await login.json()).toEqual({ email: "admin@ondolith.test", password: "login-pass-4b2e" });
  });

  it("로그인하면_사이트_메뉴_캐시를_초기화한다", async () => {
    // 해석 16: 공개 메뉴는 요청자마다 다르다(BQ7) — 앞 요청자(익명)의 메뉴를 로그인 뒤에 보이지 않는다
    let client!: QueryClient;
    function Probe() {
      client = useQueryClient();
      return null;
    }
    mockApi((req) => (req.url.endsWith("/api/auth/login") ? new Response(null, { status: 204 }) : json(200, { user: null, can: {} })));
    renderWithQuery(
      <>
        <Probe />
        <Routes>
          <Route path="/login" element={<LoginPage />} />
          <Route path="*" element={<LocationProbe />} />
        </Routes>
      </>,
      "/login?next=/admin",
    );
    client.setQueryData(["menus"], { items: [{ title: "앞 사람", url: "/about", children: [] }] });
    await submit();
    expect(await screen.findByTestId("location")).toHaveTextContent("/admin");
    expect(client.getQueryData(["menus"])).toBeUndefined();
  });

  it("로그인하면_게시판_캐시를_지운다", async () => {
    // 해석 19·Review Focus 1: 게시판·글은 요청자마다 다르다(BQ2) — 앞 요청자가 본 게시판·글 목록이 로그인 뒤에 남지 않는다
    let client!: QueryClient;
    function Probe() {
      client = useQueryClient();
      return null;
    }
    mockApi((req) => (req.url.endsWith("/api/auth/login") ? new Response(null, { status: 204 }) : json(200, { user: null, can: {} })));
    renderWithQuery(
      <>
        <Probe />
        <Routes>
          <Route path="/login" element={<LoginPage />} />
          <Route path="*" element={<LocationProbe />} />
        </Routes>
      </>,
      "/login?next=/admin",
    );
    client.setQueryData(["boards", "x"], { slug: "x", name: "앞 사람" });
    client.setQueryData(["boards", "x", "posts", "", ""], { items: [], total: 0, page: 1, last_page: 1 });
    await submit();
    expect(await screen.findByTestId("location")).toHaveTextContent("/admin");
    expect(client.getQueryData(["boards", "x"])).toBeUndefined();
    expect(client.getQueryData(["boards", "x", "posts", "", ""])).toBeUndefined();
  });

  it("로그인하면_shop_쿼리를_지운다", async () => {
    // 3-B 5.1·P3B-21: 장바구니는 요청자마다 다르다 — 로그인 뒤 병합된 장바구니를 다시 읽는다
    let client!: QueryClient;
    function Probe() {
      client = useQueryClient();
      return null;
    }
    mockApi((req) => (req.url.endsWith("/api/auth/login") ? new Response(null, { status: 204 }) : json(200, { user: null, can: {} })));
    renderWithQuery(
      <>
        <Probe />
        <Routes>
          <Route path="/login" element={<LoginPage />} />
          <Route path="*" element={<LocationProbe />} />
        </Routes>
      </>,
      "/login?next=/cart",
    );
    client.setQueryData(["shop", "cart"], { items: [{ id: "x" }], total: 0, over_limit: false });
    client.setQueryData(["shop", "categories"], []);
    await submit();
    expect(await screen.findByTestId("location")).toHaveTextContent("/cart");
    expect(client.getQueryData(["shop", "cart"])).toBeUndefined();
    expect(client.getQueryData(["shop", "categories"])).toBeUndefined();
  });

  it("next 가 바깥 주소면 홈으로 간다", async () => {
    mockApi((req) => (req.url.endsWith("/api/auth/login") ? new Response(null, { status: 204 }) : json(200, { user: null, can: {} })));
    renderLogin("/login?next=//evil.test");
    await submit();
    expect(await screen.findByTestId("location")).toHaveTextContent(/^\/$/);
  });

  it("401 이면 서버 문구를 보이고 그 알림에 포커스", async () => {
    mockApi(() => json(401, { status: 401, detail: "이메일 또는 비밀번호가 맞지 않습니다" }));
    renderLogin();
    await submit();
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("이메일 또는 비밀번호가 맞지 않습니다");
    expect(alert).toHaveFocus();
  });

  it("429 면 잠시 뒤 다시 시도하라고 한다", async () => {
    mockApi(() => json(429, { status: 429, detail: "잠시 뒤 다시 시도하세요" }));
    renderLogin();
    await submit();
    expect(await screen.findByRole("alert")).toHaveTextContent("잠시 뒤 다시 시도하세요");
  });

  it("빈 칸이면 보내지 않는다", async () => {
    const api = mockApi(() => json(200, {}));
    renderLogin();
    fireEvent.click(screen.getByRole("button", { name: "로그인" }));
    expect(await screen.findAllByText("필수입니다")).toHaveLength(2);
    expect(api.mock.calls.some(([r]) => r.url.endsWith("/api/auth/login"))).toBe(false);
  });

  describe("6-A 아이디 저장(FR-218, R6)", () => {
    /** /api/auth/remembered 는 remembered 가 답하고, 로그인은 204, 나머지는 익명. */
    function remember(remembered: () => Response | Promise<Response>) {
      return mockApi((req) => {
        const path = new URL(req.url).pathname;
        if (path === "/api/auth/remembered") return remembered();
        if (path === "/api/auth/login") return new Response(null, { status: 204 });
        return json(200, { user: null, can: {} });
      });
    }
    const loginBody = async (api: ReturnType<typeof mockApi>) => api.mock.calls.map(([r]) => r).find((r) => r.url.endsWith("/api/auth/login"))!.json();

    it("저장된_이메일이_있으면_이메일_칸을_채우고_아이디_저장이_켜져_있다", async () => {
      remember(() => json(200, { email: "saved@ondolith.test" }));
      renderLogin();
      await waitFor(() => expect(screen.getByLabelText("이메일")).toHaveValue("saved@ondolith.test"));
      expect(screen.getByRole("checkbox", { name: "아이디 저장" })).toBeChecked();
      // 비밀번호 칸은 비어 있다 — 비밀번호는 어디에도 저장하지 않는다
      expect(screen.getByLabelText("비밀번호")).toHaveValue("");
    });

    it("저장된_값이_없으면_비어_있고_꺼져_있으며_켜고_로그인하면_remember_를_싣는다", async () => {
      const api = remember(() => json(200, { email: null }));
      renderLogin();
      await waitFor(() => expect(api.mock.calls.some(([r]) => r.url.endsWith("/api/auth/remembered"))).toBe(true));
      const box = screen.getByRole("checkbox", { name: "아이디 저장" });
      expect(box).not.toBeChecked();
      expect(screen.getByLabelText("이메일")).toHaveValue("");
      await userEvent.setup().click(box);
      await submit();
      expect(await loginBody(api)).toEqual({ email: "admin@ondolith.test", password: "login-pass-4b2e", remember: true });
    });

    it("끄고_로그인하면_remember_를_싣지_않는다(서버가_지운다)", async () => {
      const api = remember(() => json(200, { email: "admin@ondolith.test" }));
      renderLogin();
      const box = await screen.findByRole("checkbox", { name: "아이디 저장", checked: true });
      const u = userEvent.setup();
      await u.click(box);
      await u.type(screen.getByLabelText("비밀번호"), "login-pass-4b2e");
      await u.click(screen.getByRole("button", { name: "로그인" }));
      expect(await loginBody(api)).toEqual({ email: "admin@ondolith.test", password: "login-pass-4b2e" });
    });

    it("늦게_온_저장값은_이미_쓴_이메일을_덮지_않는다", async () => {
      let answer!: (r: Response) => void;
      const api = remember(() => new Promise<Response>((r) => (answer = r)));
      renderLogin();
      await waitFor(() => expect(api.mock.calls.some(([r]) => r.url.endsWith("/api/auth/remembered"))).toBe(true));
      await userEvent.setup().type(screen.getByLabelText("이메일"), "typed@ondolith.test");
      answer(json(200, { email: "saved@ondolith.test" }));
      await new Promise((r) => setTimeout(r, 30));
      expect(screen.getByLabelText("이메일")).toHaveValue("typed@ondolith.test");
      expect(screen.getByRole("checkbox", { name: "아이디 저장" })).not.toBeChecked();
    });
  });

  describe("소셜 로그인", () => {
    const social = (providers: string[] | "fail", start = json(200, { authorize_url: "https://idp.example.test/authorize?state=s" })) =>
      mockApi((req) => {
        const path = new URL(req.url).pathname;
        if (path === "/api/auth/social/providers") return providers === "fail" ? json(500, { status: 500 }) : json(200, { providers });
        if (path.startsWith("/api/auth/social/")) return start;
        return json(200, { user: null, can: {} });
      });

    it("켜진_프로바이더만_단추가_있고_누르면_인가_주소로_문서_이동", async () => {
      const fetch = social(["google", "naver"]);
      const assign = vi.fn();
      vi.stubGlobal("location", { ...window.location, assign });
      renderLogin("/login");
      await userEvent.setup().click(await screen.findByRole("button", { name: "구글로 로그인" }));
      expect(screen.getByRole("button", { name: "네이버로 로그인" })).toBeInTheDocument();
      expect(screen.queryByRole("button", { name: "카카오로 로그인" })).toBeNull();
      await waitFor(() => expect(assign).toHaveBeenCalledExactlyOnceWith("https://idp.example.test/authorize?state=s"));
      const req = fetch.mock.calls.map((c) => c[0] as Request).find((r) => new URL(r.url).pathname === "/api/auth/social/google")!;
      expect(req.method).toBe("POST");
    });

    it("목록을_못_읽으면_단추가_없다", async () => {
      social("fail");
      renderLogin("/login");
      await waitFor(() => expect(screen.getByRole("button", { name: "로그인" })).toBeInTheDocument());
      expect(screen.queryByRole("button", { name: /로 로그인$/ })).toBeNull();
    });

    it("시작이_429_면_알림", async () => {
      social(["kakao"], json(429, { status: 429 }));
      renderLogin("/login");
      await userEvent.setup().click(await screen.findByRole("button", { name: "카카오로 로그인" }));
      expect(await screen.findByRole("alert")).toHaveTextContent("잠시 뒤 다시 시도하세요");
    });

    it("콜백이_돌려준_코드를_문구로_보인다", async () => {
      for (const [code, text] of [
        ["none", "연결된 계정이 없습니다. 로그인한 뒤 연결하세요"],
        ["failed", "소셜 로그인에 실패했습니다. 다시 시도하세요"],
        ["limited", "잠시 뒤 다시 시도하세요"],
        ["unverified", "이메일 확인이 끝나지 않았습니다"],
      ] as const) {
        social([]);
        const { unmount } = renderLogin(`/login?social=${code}`);
        expect(await screen.findByRole("alert")).toHaveTextContent(text);
        unmount();
      }
      social([]);
      renderLogin("/login?social=<b>x</b>");
      await waitFor(() => expect(screen.getByRole("button", { name: "로그인" })).toBeInTheDocument());
      expect(screen.queryByRole("alert")).toBeNull();
    });
  });
});
