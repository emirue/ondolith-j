import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, LocationProbe, mockApi, renderWithQuery } from "@/test-api";
import { GuestLookup } from "./GuestLookup";

afterEach(() => vi.unstubAllGlobals());

const NO = "20261213-ACDEFGHJK3";
const FAILED = "주문 정보를 찾을 수 없습니다. 주문번호와 연락처를 확인해 주세요";

function renderLookup(answer: () => Response) {
  const posts: unknown[] = [];
  mockApi(async (req) => {
    if (req.method === "POST" && new URL(req.url).pathname === "/api/shop/orders/guest") {
      posts.push(JSON.parse(await req.text()));
      return answer();
    }
    return json(404, { status: 404 });
  });
  renderWithQuery(<><GuestLookup /><LocationProbe /></>, "/orders/guest", { notice: true });
  return posts;
}

async function lookup(no: string, contact: string) {
  const u = userEvent.setup();
  await u.type(screen.getByRole("textbox", { name: "주문번호" }), no);
  await u.type(screen.getByRole("textbox", { name: "주문할 때 쓴 전화번호 또는 이메일" }), contact);
  await u.click(screen.getByRole("button", { name: "조회" }));
}

describe("비회원 주문 조회(P-503·P-504)", () => {
  it("P3F_18_칸은_둘이고_친_그대로_보내며_성공하면_그_주문_상세로", async () => {
    const posts = renderLookup(() => json(200, { order_no: NO }));
    expect(screen.getAllByRole("textbox")).toHaveLength(2);
    await lookup(" 20261213-acdefghjk3 ", "010-1234-5678");
    await waitFor(() => expect(screen.getByTestId("location")).toHaveTextContent(`/orders/${NO}`));
    expect(posts).toEqual([{ order_no: " 20261213-acdefghjk3 ", contact: "010-1234-5678" }]);
  });

  it("P3F_18_404_는_서버_문구를_그대로", async () => {
    renderLookup(() => json(404, { status: 404, detail: FAILED }));
    await lookup(NO, "guest@ondolith.test");
    expect(await screen.findByRole("alert")).toHaveTextContent(FAILED);
    expect(screen.getByTestId("location")).toHaveTextContent("/orders/guest");
  });

  it("P3F_18_429_는_재시도_안내", async () => {
    renderLookup(() => json(429, { status: 429, detail: "잠시 뒤 다시 시도하세요" }));
    await lookup(NO, "01012345678");
    expect(await screen.findByRole("alert")).toHaveTextContent("잠시 뒤 다시 시도하세요");
    expect(screen.getByTestId("location")).toHaveTextContent("/orders/guest");
  });
});
