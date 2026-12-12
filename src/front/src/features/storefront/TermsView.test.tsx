import { screen } from "@testing-library/react";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { TermsView } from "./TermsView";

afterEach(() => vi.unstubAllGlobals());

const ID = "00000000-0000-4000-8000-000000000001";

function renderTerms(answer: Response) {
  const f = mockApi(() => answer);
  renderWithQuery(<Routes><Route path="/shop/terms/:id" element={<TermsView />} /></Routes>, `/shop/terms/${ID}`);
  return f;
}

describe("약관 보기(P-411)", () => {
  it("P3C_21_제목은_종류와_버전이고_본문의_b_태그는_글자다", async () => {
    const f = renderTerms(json(200, { id: ID, kind: "시험 약관", version: "1.0", body: "첫 줄 <b>굵게</b>\n둘째 줄", effective_at: "2026-12-01T00:00:00Z", is_required: true }));
    const heading = await screen.findByRole("heading", { level: 1, name: "시험 약관 (1.0)" });
    expect(heading).toHaveFocus();
    const body = screen.getByText(/첫 줄/);
    expect(body).toHaveTextContent("첫 줄 <b>굵게</b> 둘째 줄");
    expect(body.querySelector("b")).toBeNull();
    expect(body).toHaveClass("whitespace-pre-line");
    expect(screen.getByText(`시행일 ${new Date("2026-12-01T00:00:00Z").toLocaleDateString()}`)).toBeInTheDocument();
    expect(new URL(f.mock.calls[0]![0].url).pathname).toBe(`/api/shop/terms/${ID}`);
  });

  it("P3C_21_404_면_찾을_수_없습니다", async () => {
    renderTerms(json(404, { status: 404, detail: "찾을 수 없습니다" }));
    expect(await screen.findByRole("heading", { level: 1, name: "찾을 수 없습니다" })).toBeInTheDocument();
  });
});
