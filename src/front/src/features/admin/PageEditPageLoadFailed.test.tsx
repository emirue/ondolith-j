import { screen } from "@testing-library/react";
import { Route, Routes } from "react-router";
import { describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { PageEditPage } from "./PageEditPage";

// 배포 뒤 옛 chunk 가 404 인 때(1-C4 Task 7 의 LoadFailed 꼴, 1-D3 스펙 7절). lazy 는 모듈마다 한 번만 불러오므로 이 파일에 이 시험 하나만 둔다
vi.mock("@/shared/ui/RichEditor", () => {
  throw new Error("Failed to fetch dynamically imported module");
});

describe("편집기 chunk 를 불러오지 못할 때", () => {
  it("고정_문구를_알리고_폼의_다른_칸은_남는다", async () => {
    mockApi(async (req) => (new URL(req.url).pathname === "/api/me" ? json(200, { can: { "page.view": true, "page.create": true, "page.update": true } }) : json(200, {})));
    renderWithQuery(<Routes><Route path="/admin/pages/new" element={<PageEditPage />} /></Routes>, "/admin/pages/new", { notice: true });
    expect(await screen.findByText("편집기를 불러오지 못했습니다. 새로 고침하세요")).toBeInTheDocument();
    expect(screen.getByLabelText("제목")).toBeInTheDocument();
    expect(screen.queryByRole("textbox", { name: "본문" })).toBeNull();
  });
});
