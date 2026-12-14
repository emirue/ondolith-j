import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { LabelsPage } from "./LabelsPage";

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

const U = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
const P = U(100);
// 서버가 준 글자가 속성으로만 들어가는지 — 태그를 닮은 path
const EVIL = 'M0 0h1v1h-1z"/><text>주입</text><path d="';
const SHEET = {
  product_name: "시험 상품",
  labels: [
    { variant_id: U(201), option_label: "빨강 / S", sku: "SKU-1", size: 37, path: "M4 4h7v1h-7zM4 5h1v1h-1z" },
    { variant_id: U(202), option_label: "파랑 / S", sku: null, size: 37, path: EVIL },
  ],
};

function renderLabels() {
  const gets: string[] = [];
  mockApi((req) => {
    const path = new URL(req.url).pathname;
    gets.push(path);
    return json(200, SHEET);
  });
  renderWithQuery(<Routes><Route path="/admin/shop/products/:id/labels" element={<LabelsPage />} /></Routes>, `/admin/shop/products/${P}/labels`);
  return gets;
}

describe("QR 라벨(A-513)", () => {
  it("P3I_11_라벨은_svg_path_와_상품명_조합_SKU_인쇄_단추는_print_hidden", async () => {
    const gets = renderLabels();
    const items = within(await screen.findByRole("list", { name: "라벨" })).getAllByRole("listitem");
    expect(gets).toEqual([`/api/admin/shop/products/${P}/labels`]);
    expect(items).toHaveLength(2);
    const [red, blue] = items as [HTMLElement, HTMLElement];
    const svg = within(red).getByRole("img", { name: "시험 상품 빨강 / S QR" });
    expect(svg).toHaveAttribute("viewBox", "0 0 37 37");
    expect(svg).toHaveAttribute("shape-rendering", "crispEdges");
    expect(svg.querySelector("path")).toHaveAttribute("d", "M4 4h7v1h-7zM4 5h1v1h-1z");
    expect(red.textContent).toBe("시험 상품빨강 / SSKU-1");
    // SKU 가 없으면 그 칸이 빈다. path 는 속성 값이라 태그가 생기지 않는다
    expect(blue.textContent).toBe("시험 상품파랑 / S");
    const evil = within(blue).getByRole("img", { name: "시험 상품 파랑 / S QR" });
    expect(evil.querySelectorAll("*")).toHaveLength(1);
    expect(evil.querySelector("path")).toHaveAttribute("d", EVIL);
    const print = vi.spyOn(window, "print").mockImplementation(() => {});
    const button = screen.getByRole("button", { name: "인쇄" });
    expect(button).toHaveClass("print:hidden");
    await userEvent.setup().click(button);
    expect(print).toHaveBeenCalledTimes(1);
  });
});
