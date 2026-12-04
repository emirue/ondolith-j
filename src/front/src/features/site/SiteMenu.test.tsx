import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { useState } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { linkHref } from "@/shared/lib/linkHref";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { links } from "@/test-vectors";
import { SiteMenu } from "./SiteMenu";

afterEach(() => vi.unstubAllGlobals());

const item = (title: string, url: string | null, children: unknown[] = []) => ({ title, url, children });

async function renderMenu(items: unknown[], layout?: string) {
  mockApi(() => json(200, { items }));
  renderWithQuery(<SiteMenu layout={layout} />);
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

  describe("레이아웃(1-D 스펙 6.5)", () => {
    const tree = () => [item("A", "/a", [item("B", null, [item("C", "/c")])]), item("D", "/d")];
    const lists = (nav: HTMLElement) => ({ top: nav.querySelector("ul")!, nested: [...nav.querySelectorAll("ul ul")] as HTMLElement[] });

    it("inline_은_최상위가_가로이고_하위_ul_은_들여쓰고_점이_없다", async () => {
      const { top, nested } = lists(await renderMenu(tree(), "inline"));
      expect(top).toHaveClass("flex", "flex-wrap", "gap-4");
      expect(nested).toHaveLength(2);
      for (const ul of nested) expect(ul).toHaveClass("ml-4", "list-none");
    });

    it("stacked_는_모든_단계가_세로이고_들여쓰기만", async () => {
      const { top, nested } = lists(await renderMenu(tree(), "stacked"));
      expect(top).toHaveClass("flex", "flex-col", "text-left");
      expect(top).not.toHaveClass("flex-wrap");
      expect(nested).toHaveLength(2);
      for (const ul of nested) expect(ul).toHaveClass("flex", "flex-col", "ml-4");
    });

    it("없는_값과_모르는_값은_inline", async () => {
      for (const v of [undefined, "left", "", "constructor"]) {
        const { top, nested } = lists(await renderMenu(tree(), v));
        expect(top, String(v)).toHaveClass("flex-wrap");
        expect(nested[0], String(v)).toHaveClass("ml-4", "list-none");
        document.body.replaceChildren();
      }
    });

    it("레이아웃이_바뀌어도_링크_요소는_다시_마운트되지_않는다", async () => {
      function Toggle() {
        const [layout, setLayout] = useState("inline");
        return (<><button onClick={() => setLayout("stacked")}>바꿈</button><SiteMenu layout={layout} /></>);
      }
      mockApi(() => json(200, { items: tree() }));
      renderWithQuery(<Toggle />);
      const nav = await screen.findByRole("navigation", { name: "사이트 메뉴" });
      const before = within(nav).getAllByRole("link");
      expect(nav.querySelector("ul")).toHaveClass("flex-wrap");
      fireEvent.click(screen.getByRole("button", { name: "바꿈" }));
      expect(nav.querySelector("ul")).toHaveClass("flex-col");
      expect(within(nav).getAllByRole("link")).toHaveLength(before.length);
      within(nav).getAllByRole("link").forEach((a, i) => expect(a).toBe(before[i]));
    });
  });
});
