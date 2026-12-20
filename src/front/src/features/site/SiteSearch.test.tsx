import { render, screen } from "@testing-library/react";
import { MemoryRouter } from "react-router";
import { describe, expect, it } from "vitest";
import { SiteSearch } from "./SiteSearch";

describe("SiteSearch", () => {
  it("검색_칸에_용도를_알리는_힌트가_보인다", () => {
    render(<MemoryRouter><SiteSearch /></MemoryRouter>);
    expect(screen.getByRole("searchbox", { name: "검색어" })).toHaveAttribute("placeholder", "글 검색");
  });
});
