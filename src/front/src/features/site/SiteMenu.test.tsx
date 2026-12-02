import { screen, waitFor, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { linkHref } from "@/shared/lib/linkHref";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { links } from "@/test-vectors";
import { SiteMenu } from "./SiteMenu";

afterEach(() => vi.unstubAllGlobals());

const item = (title: string, url: string | null, children: unknown[] = []) => ({ title, url, children });

async function renderMenu(items: unknown[]) {
  mockApi(() => json(200, { items }));
  renderWithQuery(<SiteMenu />);
  return screen.findByRole("navigation", { name: "사이트 메뉴" });
}

describe("SiteMenu", () => {
  it("허용_벡터는_링크이고_내부는_슬래시_외부는_new_URL_꼴", async () => {
    const nav = await renderMenu(links.allow.map((u, i) => item(`a${i}`, u)));
    links.allow.forEach((u, i) => {
      const href = within(nav).getByRole("link", { name: `a${i}` }).getAttribute("href");
      expect(href, u).toBe(u.startsWith("/") ? linkHref(u) : new URL(u).href);
      if (u.startsWith("/")) expect(href, u).toMatch(/^\/(?!\/)/);
    });
  });

  it("거부_벡터와_url_null_은_링크가_없고_제목이_글자로_있다", async () => {
    const rows = [...links.reject.map((u, i) => item(`r${i}`, u)), item("none", null)];
    const nav = await renderMenu(rows);
    expect(within(nav).queryAllByRole("link")).toHaveLength(0);
    for (const row of rows) expect(within(nav).getByText(row.title), String(row.url)).toBeInTheDocument();
  });

  it("children_는_중첩_목록", async () => {
    const nav = await renderMenu([item("A", "/a", [item("B", null, [item("C", "/c")])]), item("D", "/d")]);
    expect(within(nav).getAllByRole("list")).toHaveLength(3);
    const a = within(nav).getByRole("link", { name: "A" }).closest("li")!;
    const b = within(a).getByText("B").closest("li")!;
    expect(within(b).getByRole("link", { name: "C" })).toHaveAttribute("href", "/c");
    expect(within(a).queryByText("D")).toBeNull();
  });

  it("제목의_태그는_글자로_보이고_요소가_없다", async () => {
    const titles = ["<img src=x onerror=alert(1)>", '"><img src=x onerror=alert(1)>', "&lt;b&gt;"];
    const nav = await renderMenu(titles.map((t, i) => item(t, i === 0 ? "/a" : null)));
    for (const t of titles) expect(within(nav).getByText(t)).toBeInTheDocument();
    expect(document.querySelectorAll("img")).toHaveLength(0);
    expect(nav.querySelectorAll("b")).toHaveLength(0);
  });

  it("실패하거나_비면_navigation_이_없다", async () => {
    for (const respond of [() => json(500, { status: 500 }), () => json(200, { items: [] })]) {
      const f = mockApi(respond);
      const { unmount } = renderWithQuery(<SiteMenu />);
      await waitFor(() => expect(f).toHaveBeenCalled());
      await new Promise((r) => setTimeout(r, 20));
      expect(screen.queryByRole("navigation")).toBeNull();
      expect(document.body.textContent).toBe("");
      unmount();
    }
  });
});
