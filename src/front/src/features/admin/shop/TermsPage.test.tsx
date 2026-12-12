import { cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent, { type UserEvent } from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { TermsPage } from "./TermsPage";

afterEach(() => vi.unstubAllGlobals());

const U = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
const row = (n: number, over: Record<string, unknown> = {}) => ({
  id: U(n), kind: "시험 약관", version: `${n}.0`, body: `본문 ${n}`, effective_at: "2026-12-01T00:00:00Z", is_required: true, in_force: false, retired_at: null, ...over,
});
const WARN = "시행 중인 필수 약관이 없습니다. 주문서에 동의 항목이 나오지 않습니다";
const ASK = "추가한 약관은 고치거나 지울 수 없습니다. 추가할까요?";

/** GET 은 items 를 낸다. POST 는 sent 에 몸을 쌓고 answers 가 차례로 답한다(모자라면 201). */
function renderTerms(items: unknown[], answers: Response[] = []) {
  const sent: Record<string, unknown>[] = [];
  let gets = 0;
  mockApi(async (req) => {
    if (req.method === "GET") {
      gets++;
      return json(200, items);
    }
    sent.push(JSON.parse(await req.text()));
    return answers.shift() ?? json(201, { id: U(99) });
  });
  renderWithQuery(<TermsPage />, "/admin/shop/terms", { notice: true });
  return { sent, gets: () => gets };
}

async function fillForm(u: UserEvent) {
  await u.type(await screen.findByRole("textbox", { name: "종류" }), "이용약관");
  await u.type(screen.getByRole("textbox", { name: "버전" }), "2.0");
  await u.type(screen.getByRole("textbox", { name: "본문" }), "첫 줄{Enter}둘째 줄");
  await u.click(screen.getByRole("checkbox", { name: "필수" }));
}

const confirm = async (u: UserEvent) => {
  await u.click(screen.getByRole("button", { name: "추가" }));
  return screen.findByRole("alertdialog", { name: ASK });
};

describe("약관 관리(A-207)", () => {
  it("P3C_21_시행_중_필수_약관이_없으면_경고", async () => {
    const cases: [string, unknown[], boolean][] = [
      ["없음", [], true],
      ["시행 중 선택만", [row(1, { in_force: true, is_required: false })], true],
      ["필수는 시행 전", [row(1, { is_required: true, in_force: false })], true],
      ["시행 중 필수", [row(1, { in_force: true, is_required: true })], false],
    ];
    for (const [name, items, warned] of cases) {
      renderTerms(items);
      await screen.findByRole("button", { name: "추가" });
      if (warned) expect(screen.getByText(WARN), name).toBeInTheDocument();
      else expect(screen.queryByText(WARN), name).toBeNull();
      cleanup();
      vi.unstubAllGlobals();
    }
  });

  it("P3C_21_추가는_확인_뒤에만_보낸다", async () => {
    const { sent, gets } = renderTerms([]);
    const u = userEvent.setup();
    await fillForm(u);
    const dialog = await confirm(u);
    expect(sent).toHaveLength(0);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(sent[0]).toEqual({ kind: "이용약관", version: "2.0", body: "첫 줄\n둘째 줄", effective_at: null, is_required: true });
    expect(await screen.findByTestId("notice")).toHaveTextContent("약관을 추가했습니다");
    await waitFor(() => expect(gets()).toBe(2));
    expect(screen.queryByRole("alertdialog")).toBeNull();
    // 추가한 뒤 폼이 비워진다
    expect(screen.getByRole("textbox", { name: "종류" })).toHaveValue("");
  });

  it("P3C_21_시행은_지금이면_effective_at_null_이고_시각이면_ISO", async () => {
    const { sent } = renderTerms([]);
    const u = userEvent.setup();
    await fillForm(u);
    expect(screen.getByLabelText("시행 시각(비우면 지금)")).toHaveAttribute("type", "datetime-local");
    await u.click(within(await confirm(u)).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(sent[0]!.effective_at).toBeNull();
    await fillForm(u);
    const at = screen.getByLabelText("시행 시각(비우면 지금)");
    // datetime-local 은 글자를 하나씩 치면 중간 값이 지워진다 — 고른 값 하나로 바꾼다
    fireEvent.change(at, { target: { value: "2027-01-02T03:04" } });
    await u.click(within(await confirm(u)).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(sent).toHaveLength(2));
    expect(sent[1]!.effective_at).toBe(new Date("2027-01-02T03:04").toISOString());
  });

  it("P3C_21_시행_중_표지와_폐기_표지", async () => {
    renderTerms([
      row(3, { in_force: true }),
      row(2, { retired_at: "2026-12-05T00:00:00Z" }),
      row(1),
    ]);
    const table = await screen.findByRole("table", { name: "약관 목록" });
    const rows = within(table).getAllByRole("row").slice(1);
    const state = rows.map((tr) => within(tr).getAllByRole("cell")[4]!.textContent);
    expect(state).toEqual(["시행 중", "폐기", ""]);
    expect(screen.queryByRole("button", { name: /폐기/ })).toBeNull();
    expect(within(rows[0]!).getAllByRole("cell").slice(0, 4).map((td) => td.textContent)).toEqual([
      "시험 약관", "3.0", new Date("2026-12-01T00:00:00Z").toLocaleString(), "필수",
    ]);
  });

  it("P3C_21_본문은_details_안의_글자다", async () => {
    renderTerms([row(1, { body: "첫 줄 <b>굵게</b>\n둘째 줄" })]);
    const table = await screen.findByRole("table", { name: "약관 목록" });
    const details = table.querySelector("details")!;
    expect(within(details).getByText("본문", { selector: "summary" })).toBeInTheDocument();
    expect(details).toHaveTextContent("첫 줄 <b>굵게</b> 둘째 줄");
    expect(details.querySelector("b")).toBeNull();
  });

  it("422_errors_는_칸_아래와_대화상자_안에_보인다", async () => {
    // 확인 대화상자는 422 에 닫히지 않는다(ConfirmButton) — 대화상자 안에서도 읽히게 한다
    const { sent } = renderTerms([], [json(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { effective_at: "시행 시각은 지금 이후여야 합니다" } })]);
    const u = userEvent.setup();
    await fillForm(u);
    const dialog = await confirm(u);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(await within(dialog).findByRole("alert")).toHaveTextContent("시행 시각: 시행 시각은 지금 이후여야 합니다");
    await u.click(within(dialog).getByRole("button", { name: "취소" }));
    expect(screen.getByLabelText("시행 시각(비우면 지금)")).toHaveAccessibleDescription("시행 시각은 지금 이후여야 합니다");
    // 폼 값이 남는다
    expect(screen.getByRole("textbox", { name: "종류" })).toHaveValue("이용약관");
  });

  it("409_는_서버_문구가_알림이다", async () => {
    renderTerms([], [json(409, { status: 409, detail: "같은 버전이 이미 있습니다" })]);
    const u = userEvent.setup();
    await fillForm(u);
    await u.click(within(await confirm(u)).getByRole("button", { name: "확인" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("같은 버전이 이미 있습니다");
    expect(screen.getByRole("textbox", { name: "버전" })).toHaveValue("2.0");
  });
});
