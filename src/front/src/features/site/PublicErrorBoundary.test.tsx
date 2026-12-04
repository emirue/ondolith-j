import { fireEvent, screen, waitFor } from "@testing-library/react";
import { useState } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { Link, Route, Routes } from "react-router";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { PublicErrorBoundary } from "./PublicErrorBoundary";
import { PublicShell } from "./PublicShell";

let logged: ReturnType<typeof vi.spyOn>;
beforeEach(() => {
  logged = vi.spyOn(console, "error").mockImplementation(() => {});
});
afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

const MESSAGE = "화면을 표시하지 못했습니다. 새로 고침하세요";
const html = () => document.documentElement;

function Boom(): never {
  throw new Error("boom");
}

/** 눌러야 던지는 자식 — 공개 셸이 한 번 그려져 테마가 적용된 뒤에 터뜨리려는 것 */
function Bomb() {
  const [armed, setArmed] = useState(false);
  if (armed) throw new Error("boom");
  return <button onClick={() => setArmed(true)}>터뜨리기</button>;
}

const THEME = {
  key: "ocean", base: "dark", font: "serif", density: "compact", radius: "large", layout: { header: "bar", menu: "inline" },
  colors: {
    background: "#fbfdff", foreground: "#0b1b2b", muted: "#e6eef7", "muted-foreground": "#3a4d63",
    primary: "#0b5cad", "primary-foreground": "#ffffff", border: "#b8c7d9",
  },
};
const api = (req: Request) => {
  const { pathname } = new URL(req.url);
  if (pathname === "/api/site") return json(200, { name: "내 사이트", type: "cms", theme: THEME });
  if (pathname === "/api/menus") return json(200, { items: [] });
  if (pathname === "/api/me") return json(200, { user: null, can: {} });
  return json(404, { status: 404 });
};

function renderApp(route: string) {
  return renderWithQuery(
    <>
      <nav aria-label="바깥"><Link to="/">홈으로</Link></nav>
      <Routes>
        <Route element={<PublicErrorBoundary><PublicShell /></PublicErrorBoundary>}>
          <Route path="/" element={<h1>정상 화면</h1>} />
          <Route path="/boom" element={<Boom />} />
          <Route path="/bomb" element={<Bomb />} />
        </Route>
        <Route path="/admin" element={<h1>관리자</h1>} />
      </Routes>
    </>,
    route,
  );
}

describe("PublicErrorBoundary", () => {
  it("자식이_던지면_고정_문구_h1_에_초점이_간다", async () => {
    mockApi(api);
    renderApp("/boom");
    const h1 = await screen.findByRole("heading", { level: 1, name: MESSAGE });
    expect(h1).toHaveFocus();
  });

  it("오류_문자열과_요청_주소를_DOM_에_되비추지_않는다", async () => {
    mockApi(api);
    renderApp("/boom");
    await screen.findByRole("heading", { level: 1, name: MESSAGE });
    const text = document.body.textContent ?? "";
    expect(text).not.toContain("boom");
    expect(text).not.toContain("Error");
    expect(text).not.toContain("/boom");
  });

  it("잡은_오류는_console_error_에_남는다", async () => {
    mockApi(api);
    renderApp("/boom");
    await screen.findByRole("heading", { level: 1, name: MESSAGE });
    expect(logged.mock.calls.some((c: unknown[]) => c.some((a) => a instanceof Error && a.message === "boom"))).toBe(true);
  });

  it("경계_밖_주소는_영향이_없다", async () => {
    mockApi(api);
    renderApp("/admin");
    expect(await screen.findByRole("heading", { level: 1, name: "관리자" })).toBeInTheDocument();
    expect(screen.queryByText(MESSAGE)).toBeNull();
  });

  it("주소를_옮기면_다시_그려진다", async () => {
    mockApi(api);
    renderApp("/boom");
    await screen.findByRole("heading", { level: 1, name: MESSAGE });
    fireEvent.click(screen.getByRole("link", { name: "홈으로" }));
    expect(await screen.findByRole("heading", { level: 1, name: "정상 화면" })).toBeInTheDocument();
    expect(screen.queryByText(MESSAGE)).toBeNull();
  });

  it("셸이_그려진_뒤_던져도_html_의_테마가_되돌려진다", async () => {
    mockApi(api);
    renderApp("/bomb");
    await waitFor(() => expect(html()).toHaveClass("dark"));
    expect(html().dataset.font).toBe("serif");
    fireEvent.click(screen.getByRole("button", { name: "터뜨리기" }));
    await screen.findByRole("heading", { level: 1, name: MESSAGE });
    expect(html()).not.toHaveClass("dark");
    expect(html().hasAttribute("style")).toBe(false);
    expect(html().hasAttribute("data-theme-pending")).toBe(false);
    expect(Object.keys(html().dataset)).toEqual([]);
  });
});
