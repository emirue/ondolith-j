import { useQueryClient, type QueryClient } from "@tanstack/react-query";
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Link, Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { LocationProbe, json, mockApi, renderWithQuery } from "@/test-api";
import { UserNewPage } from "./UserNewPage";

afterEach(() => vi.unstubAllGlobals());

const ID = "00000000-0000-0000-0000-00000000000b";

let client: QueryClient;
function Grab() {
  client = useQueryClient();
  return null;
}

/** 생성 요청에는 respond 가 답한다(/api/site 는 site). 상세 자리에는 지금 주소와 다른 화면 링크. */
function renderNew(respond: () => Response | Promise<Response>, site: () => Response = () => json(200, { mail_available: true })) {
  const f = mockApi((req) => (new URL(req.url).pathname === "/api/site" ? site() : respond()));
  renderWithQuery(
    <>
      <Grab />
      <Routes>
        <Route path="/admin/users/new" element={<UserNewPage />} />
        <Route path="/admin/users/:id" element={<><LocationProbe /><Link to="/admin/oplog">다른 화면</Link></>} />
        <Route path="/admin/oplog" element={<p>다른 화면</p>} />
      </Routes>
    </>,
    "/admin/users/new",
    { notice: true },
  );
  return f;
}

const posts = (f: ReturnType<typeof mockApi>) => f.mock.calls.filter(([req]) => req.method === "POST");

async function fill({ email = "new@ondolith.test", name = "새 사람" } = {}) {
  const u = userEvent.setup();
  await screen.findByLabelText("이메일");
  for (const [label, v] of [["이메일", email], ["표시 이름", name]]) {
    const input = screen.getByLabelText(label!);
    await u.clear(input);
    if (v) {
      await u.click(input);
      await u.paste(v);
    }
  }
  await u.click(screen.getByRole("button", { name: "만들기" }));
}

/** 응답이 반영될 때까지 한 틱 넘긴다. */
const settle = () => new Promise((r) => setTimeout(r, 0));

describe("새 사용자", () => {
  it("비밀번호_칸이_없고_설명이_있고_본문은_email_과_display_name_뿐", async () => {
    const f = renderNew(() => json(201, { id: ID }));
    await fill({ name: " 새 사람 " });
    await screen.findByTestId("location");
    expect(screen.queryByLabelText(/비밀번호/)).toBeNull();
    expect(await posts(f)[0]![0].json()).toStrictEqual({ email: "new@ondolith.test", display_name: "새 사람" });
  });

  it("설명은_제목_아래_폼_안에_있다", async () => {
    renderNew(() => json(201, { id: ID }));
    await screen.findByLabelText("이메일");
    expect(screen.getByText("계정을 만들면 그 주소로 비밀번호를 정하는 메일을 보냅니다. 링크는 30분 동안 쓸 수 있습니다. 관리자는 비밀번호를 정하지 않습니다.")).toBeInTheDocument();
  });

  it("메일이_없으면_폼_없이_안내", async () => {
    const f = renderNew(() => json(201, { id: ID }), () => json(200, { mail_available: false }));
    expect(await screen.findByText("메일 설정이 없어 계정을 만들 수 없습니다. 관리자 메뉴 「메일 설정」에서 먼저 설정하세요. 또는 「사이트 설정」에서 회원가입을 받으면서 이메일 인증을 끄면 가입으로 계정을 받을 수 있습니다.")).toBeInTheDocument();
    expect(screen.queryByLabelText("이메일")).toBeNull();
    expect(screen.queryByRole("button", { name: "만들기" })).toBeNull();
    expect(posts(f)).toHaveLength(0);
  });

  it("mail_available_이_정확히_false_가_아니면_폼을_그린다", async () => {
    renderNew(() => json(201, { id: ID }), () => json(500, { status: 500 }));
    expect(await screen.findByLabelText("이메일")).toBeInTheDocument();
    expect(screen.queryByText(/메일 설정이 없어/)).toBeNull();
  });

  it("성공_알림은_메일을_보낸다는_문구", async () => {
    renderNew(() => json(201, { id: ID }));
    await fill();
    await screen.findByTestId("location");
    expect(screen.getByTestId("notice")).toHaveTextContent("사용자를 만들었습니다. 비밀번호를 정하는 메일을 그 주소로 보냅니다.");
  });

  it("201_이면_상세_주소로_가고_알림이_보이고_다른_화면에_가면_없다 — 목록을 무효화한다", async () => {
    renderNew(() => json(201, { id: ID }));
    client.setQueryData(["admin", "users", 1, ""], { items: [] });
    await fill({ email: "new@ondolith.test", name: " 새 사람 " });
    expect(await screen.findByTestId("location")).toHaveTextContent(`/admin/users/${ID}`);
    expect(screen.getByTestId("notice")).toHaveTextContent("사용자를 만들었습니다");
    expect(client.getQueryState(["admin", "users", 1, ""])?.isInvalidated).toBe(true);
    await userEvent.setup().click(screen.getByRole("link", { name: "다른 화면" }));
    await screen.findByText("다른 화면", { selector: "p" });
    expect(screen.getByTestId("notice")).toBeEmptyDOMElement();
  });

  it("이메일_앞뒤의_NBSP_전각_공백은_칸_오류_없이_빼고_보낸다(E2-14)", async () => {
    const f = renderNew(() => json(201, { id: ID }));
    await fill({ email: "\u00A0someone@ondolith.test\u3000" });
    await screen.findByTestId("location");
    expect(screen.queryByText("이메일 형식이 아닙니다")).toBeNull();
    expect((await posts(f)[0]![0].json()).email).toBe("someone@ondolith.test");
  });

  it("422_errors_email_이면_그_칸에_초점", async () => {
    renderNew(() => json(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { email: "이메일 형식이 아닙니다" } }));
    await fill();
    expect(await screen.findByText("이메일 형식이 아닙니다")).toHaveAttribute("id", "email-error");
    const email = screen.getByLabelText("이메일");
    await waitFor(() => expect(email).toHaveFocus());
    expect(email).toHaveAttribute("aria-describedby", "email-error");
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("409_는_서버_detail_을_보인다", async () => {
    renderNew(() => json(409, { status: 409, detail: "메일 설정이 없어 계정을 만들 수 없습니다. 비밀번호를 정하는 링크를 메일로 보내야 합니다. 관리자 메뉴 「메일 설정」에서 먼저 설정하세요. 또는 「사이트 설정」에서 회원가입을 받으면서 이메일 인증을 끄면 가입으로 계정을 받을 수 있습니다." }));
    await fill();
    expect(await screen.findByRole("alert")).toHaveTextContent("비밀번호를 정하는 링크를 메일로 보내야 합니다");
  });

  it("표시 이름 101자·공백만은 보내지 않는다", async () => {
    const f = renderNew(() => json(201, { id: ID }));
    await fill({ name: "가".repeat(101) });
    expect(await screen.findByText("100자 이하")).toBeInTheDocument();
    await fill({ name: " " });
    expect(await screen.findByText("필수입니다")).toBeInTheDocument();
    await settle();
    expect(posts(f)).toHaveLength(0);
  });

});
