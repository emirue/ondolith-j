import { cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Link, Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, LocationProbe, mockApi, renderWithQuery } from "@/test-api";
import { OplogPage } from "./OplogPage";

afterEach(() => vi.unstubAllGlobals());

const AT = "2026-11-21T03:04:05Z";

const row = (over: Record<string, unknown>) => ({
  id: crypto.randomUUID(),
  created_at: AT,
  actor_user_id: "00000000-0000-0000-0000-000000000001",
  actor_email: "op@ondolith.test",
  action: "auth.login",
  target_type: "user",
  target_id: "00000000-0000-0000-0000-000000000001",
  summary: "",
  ip: "127.0.0.1",
  ...over,
});

/** page 별 응답. 요청의 page 를 기록한다. */
function renderOplog(respond: (page: string | null) => Response, route = "/admin/oplog") {
  const f = mockApi((req) => respond(new URL(req.url).searchParams.get("page")));
  renderWithQuery(
    <Routes>
      <Route path="/admin/oplog" element={<OplogPage />} />
    </Routes>,
    route,
  );
  return f;
}

const pages = (f: ReturnType<typeof mockApi>) => f.mock.calls.map(([req]) => new URL(req.url).searchParams.get("page"));

describe("작업 로그", () => {
  it("표: 시각(브라우저 시간대)·주체·동작 이름표·대상·요약·IP", async () => {
    renderOplog(() =>
      json(200, {
        items: [
          row({ actor_email: "", actor_user_id: null, action: "x.unknown", target_type: "site", target_id: null, ip: null }),
          row({ actor_user_id: null, actor_email: "gone@ondolith.test", action: "settings.update", target_type: "settings", target_id: null, summary: "site.name" }),
          row({}),
        ],
        page: 1,
        page_size: 100,
        total: 3,
      }),
    );
    const table = await screen.findByRole("table", { name: "작업 로그" });
    expect(within(table).getAllByRole("columnheader").map((th) => th.textContent)).toEqual(["시각", "주체", "동작", "대상", "요약", "IP"]);
    const [, system, deleted, login] = within(table).getAllByRole("row").map((tr) => within(tr).queryAllByRole("cell").map((td) => td.textContent));
    expect(system).toEqual([new Date(AT).toLocaleString(), "시스템", "x.unknown", "site", "", ""]);
    expect(deleted).toEqual([new Date(AT).toLocaleString(), "(삭제된 계정) gone@ondolith.test", "사이트 설정 변경", "settings", "site.name", "127.0.0.1"]);
    expect(login).toEqual([
      new Date(AT).toLocaleString(),
      "op@ondolith.test",
      "로그인",
      "user 00000000-0000-0000-0000-000000000001",
      "",
      "127.0.0.1",
    ]);
  });

  it("사용자·역할 동작 아홉의 이름표(1-B2 스펙 8절)", async () => {
    const labels = {
      "user.create": "사용자 생성",
      "user.deactivate": "사용자 비활성화",
      "user.activate": "사용자 활성화",
      "user.grant_role": "역할 부여",
      "user.revoke_role": "역할 빼기",
      "role.grant_permission": "역할에 권한 부여",
      "role.revoke_permission": "역할에서 권한 빼기",
      "user.denied": "사용자 작업 거절",
      "role.denied": "역할 작업 거절",
    };
    renderOplog(() => json(200, { items: Object.keys(labels).map((action) => row({ action })), page: 1, page_size: 100, total: 9 }));
    const table = await screen.findByRole("table", { name: "작업 로그" });
    const cells = within(table).getAllByRole("row").slice(1).map((tr) => within(tr).getAllByRole("cell")[2]!.textContent);
    expect(cells).toEqual(Object.values(labels));
  });

  it("페이지 동작 다섯의 이름표(1-C1 스펙 7절)", async () => {
    const labels = {
      "page.create": "페이지 작성",
      "page.update": "페이지 수정",
      "page.delete": "페이지 삭제",
      "page.publish": "페이지 발행",
      "page.unpublish": "페이지 발행 취소",
    };
    renderOplog(() => json(200, { items: Object.keys(labels).map((action) => row({ action })), page: 1, page_size: 100, total: 5 }));
    const table = await screen.findByRole("table", { name: "작업 로그" });
    const cells = within(table).getAllByRole("row").slice(1).map((tr) => within(tr).getAllByRole("cell")[2]!.textContent);
    expect(cells).toEqual(Object.values(labels));
  });

  it("메뉴 동작 셋의 이름표(1-C4 스펙 5.4)", async () => {
    const labels = { "menu.create": "메뉴 추가", "menu.update": "메뉴 수정", "menu.delete": "메뉴 삭제" };
    renderOplog(() => json(200, { items: Object.keys(labels).map((action) => row({ action })), page: 1, page_size: 100, total: 3 }));
    const table = await screen.findByRole("table", { name: "작업 로그" });
    const cells = within(table).getAllByRole("row").slice(1).map((tr) => within(tr).getAllByRole("cell")[2]!.textContent);
    expect(cells).toEqual(Object.values(labels));
  });

  it("카테고리_동작_셋의_이름표", async () => {
    const labels = { "category.create": "카테고리 추가", "category.update": "카테고리 수정", "category.delete": "카테고리 삭제" };
    renderOplog(() => json(200, { items: Object.keys(labels).map((action) => row({ action, target_type: "category" })), page: 1, page_size: 100, total: 3 }));
    const table = await screen.findByRole("table", { name: "작업 로그" });
    const cells = within(table).getAllByRole("row").slice(1).map((tr) => within(tr).getAllByRole("cell")[2]!.textContent);
    expect(cells).toEqual(Object.values(labels));
  });

  it("상품_동작_일곱의_이름표", async () => {
    const labels = {
      "product.create": "상품 추가",
      "product.update": "상품 수정",
      "product.variant_update": "조합 수정",
      "product.delete": "상품 삭제",
      "product.options": "상품 옵션 저장",
      "product.image_add": "상품 사진 추가",
      "product.image_delete": "상품 사진 삭제",
    };
    renderOplog(() => json(200, { items: Object.keys(labels).map((action) => row({ action, target_type: "product" })), page: 1, page_size: 100, total: 7 }));
    const table = await screen.findByRole("table", { name: "작업 로그" });
    const cells = within(table).getAllByRole("row").slice(1).map((tr) => within(tr).getAllByRole("cell")[2]!.textContent);
    expect(cells).toEqual(Object.values(labels));
  });

  it("결제_반영_동작의_이름표", async () => {
    renderOplog(() => json(200, { items: [row({ action: "payment.resolve", target_type: "payment", summary: "DONE → paid" })], page: 1, page_size: 100, total: 1 }));
    const table = await screen.findByRole("table", { name: "작업 로그" });
    const cells = within(table).getAllByRole("row").slice(1).map((tr) => within(tr).getAllByRole("cell")[2]!.textContent);
    expect(cells).toEqual(["PG 결과로 반영"]);
  });

  it("주문_동작_둘의_이름표", async () => {
    renderOplog(() => json(200, { items: [row({ action: "order.transition", target_type: "order", summary: "paid → preparing" }), row({ action: "order.shipment", target_type: "order", summary: "cj ****9012 수정" })], page: 1, page_size: 100, total: 2 }));
    const table = await screen.findByRole("table", { name: "작업 로그" });
    const cells = within(table).getAllByRole("row").slice(1).map((tr) => within(tr).getAllByRole("cell")[2]!.textContent);
    expect(cells).toEqual(["주문 상태 변경", "송장"]);
  });

  it("주문_취소_환불_이름표", async () => {
    renderOplog(() => json(200, { items: [row({ action: "order.cancel", target_type: "order", summary: "전체 취소 15000 (paid → cancelled)" }), row({ action: "order.refund", target_type: "order", summary: "접수 12000 · 7d0c0000" })], page: 1, page_size: 100, total: 2 }));
    const table = await screen.findByRole("table", { name: "작업 로그" });
    const cells = within(table).getAllByRole("row").slice(1).map((tr) => within(tr).getAllByRole("cell")[2]!.textContent);
    expect(cells).toEqual(["주문 취소", "환불"]);
  });

  it("백업_동작_넷의_이름표와_자동_백업의_시스템_주체", async () => {
    const labels = { "backup.create": "백업 만들기", "backup.download": "백업 내려받기", "backup.auto": "자동 백업", "backup.settings": "자동 백업 설정" };
    renderOplog(() =>
      json(200, {
        items: Object.keys(labels).map((action) =>
          row(action === "backup.auto" ? { action, target_type: "backup", actor_user_id: null, actor_email: "" } : { action, target_type: "backup" }),
        ),
        page: 1,
        page_size: 100,
        total: 4,
      }),
    );
    const table = await screen.findByRole("table", { name: "작업 로그" });
    const rows = within(table).getAllByRole("row").slice(1).map((tr) => within(tr).getAllByRole("cell"));
    expect(rows.map((c) => c[2]!.textContent)).toEqual(Object.values(labels));
    expect(rows[2]![1]).toHaveTextContent("시스템");
  });

  it("반품_이름표", async () => {
    renderOplog(() => json(200, { items: [row({ action: "order.return", target_type: "order", summary: "수거 확인 buyer · deduct 3000 · 5e700000" })], page: 1, page_size: 100, total: 1 }));
    const table = await screen.findByRole("table", { name: "작업 로그" });
    const cells = within(table).getAllByRole("row").slice(1).map((tr) => within(tr).getAllByRole("cell")[2]!.textContent);
    expect(cells).toEqual(["반품"]);
  });

  it("피킹_대조_이름표", async () => {
    renderOplog(() => json(200, { items: [row({ action: "order.pick", target_type: "order", summary: "피킹 대조 완료" })], page: 1, page_size: 100, total: 1 }));
    const table = await screen.findByRole("table", { name: "작업 로그" });
    const cells = within(table).getAllByRole("row").slice(1).map((tr) => within(tr).getAllByRole("cell")[2]!.textContent);
    expect(cells).toEqual(["피킹 대조"]);
  });

  it("사용자_삭제_이름표", async () => {
    renderOplog(() => json(200, { items: [row({ action: "user.delete", target_type: "user" })], page: 1, page_size: 100, total: 1 }));
    const table = await screen.findByRole("table", { name: "작업 로그" });
    const cells = within(table).getAllByRole("row").slice(1).map((tr) => within(tr).getAllByRole("cell")[2]!.textContent);
    expect(cells).toEqual(["사용자 삭제"]);
  });

  it("P3F_18_기간을_고르면_주소와_요청에_싣고_1쪽부터_쪽_링크도_기간을_싣는다", async () => {
    const f = mockApi((req) => json(200, { items: [row({})], page: Number(new URL(req.url).searchParams.get("page")), page_size: 100, total: 101 }));
    renderWithQuery(<><Routes><Route path="/admin/oplog" element={<OplogPage />} /></Routes><LocationProbe /></>, "/admin/oplog?page=2");
    await screen.findByRole("table", { name: "작업 로그" });
    expect(Object.fromEntries(new URL(f.mock.calls[0][0].url).searchParams)).toEqual({ page: "2" });
    fireEvent.change(screen.getByLabelText("시작일"), { target: { value: "2026-12-01" } });
    fireEvent.change(screen.getByLabelText("종료일"), { target: { value: "2026-12-13" } });
    await userEvent.setup().click(screen.getByRole("button", { name: "조회" }));
    expect(screen.getByTestId("location")).toHaveTextContent(/^\/admin\/oplog\?from=2026-12-01&to=2026-12-13$/);
    await waitFor(() => expect(Object.fromEntries(new URL(f.mock.calls.at(-1)![0].url).searchParams)).toEqual({ page: "1", from: "2026-12-01", to: "2026-12-13" }));
    expect(await screen.findByRole("link", { name: "다음" })).toHaveAttribute("href", "/admin/oplog?from=2026-12-01&to=2026-12-13&page=2");
  });

  it("약관_추가_이름표", async () => {
    renderOplog(() => json(200, { items: [row({ action: "terms.create", target_type: "terms" })], page: 1, page_size: 100, total: 1 }));
    const table = await screen.findByRole("table", { name: "작업 로그" });
    const cells = within(table).getAllByRole("row").slice(1).map((tr) => within(tr).getAllByRole("cell")[2]!.textContent);
    expect(cells).toEqual(["약관 추가"]);
  });

  it("게시판 동작 넷의 이름표(Phase 2 스펙 1.8)", async () => {
    const labels = { "board.create": "게시판 만들기", "board.update": "게시판 수정", "board.delete": "게시판 삭제", "board.denied": "게시판 작업 거절" };
    renderOplog(() => json(200, { items: Object.keys(labels).map((action) => row({ action, target_type: "board" })), page: 1, page_size: 100, total: 4 }));
    const table = await screen.findByRole("table", { name: "작업 로그" });
    const cells = within(table).getAllByRole("row").slice(1).map((tr) => within(tr).getAllByRole("cell")[2]!.textContent);
    expect(cells).toEqual(Object.values(labels));
  });

  it("게시판_필드_동작_셋의_이름표", async () => {
    const labels = { "board.field_create": "게시판 필드 추가", "board.field_update": "게시판 필드 수정", "board.field_delete": "게시판 필드 삭제" };
    renderOplog(() => json(200, { items: Object.keys(labels).map((action) => row({ action, target_type: "board_field" })), page: 1, page_size: 100, total: 3 }));
    const table = await screen.findByRole("table", { name: "작업 로그" });
    const cells = within(table).getAllByRole("row").slice(1).map((tr) => within(tr).getAllByRole("cell")[2]!.textContent);
    expect(cells).toEqual(Object.values(labels));
  });

  it("회원_항목_동작_셋의_이름표", async () => {
    const labels = { "user.field_create": "회원 항목 추가", "user.field_update": "회원 항목 수정", "user.field_delete": "회원 항목 삭제" };
    renderOplog(() => json(200, { items: Object.keys(labels).map((action) => row({ action, target_type: "user_field" })), page: 1, page_size: 100, total: 3 }));
    const table = await screen.findByRole("table", { name: "작업 로그" });
    const cells = within(table).getAllByRole("row").slice(1).map((tr) => within(tr).getAllByRole("cell")[2]!.textContent);
    expect(cells).toEqual(Object.values(labels));
  });

  it("댓글_동작_둘의_이름표", async () => {
    const labels = { "comment.delete": "댓글 삭제", "comment.denied": "댓글 조정 거절" };
    renderOplog(() => json(200, { items: Object.keys(labels).map((action) => row({ action, target_type: "comment" })), page: 1, page_size: 100, total: 2 }));
    const table = await screen.findByRole("table", { name: "작업 로그" });
    const cells = within(table).getAllByRole("row").slice(1).map((tr) => within(tr).getAllByRole("cell")[2]!.textContent);
    expect(cells).toEqual(Object.values(labels));
  });

  it("첨부_동작_둘의_이름표", async () => {
    const labels = { "attachment.delete": "첨부 삭제", "attachment.denied": "첨부 조정 거절" };
    renderOplog(() => json(200, { items: Object.keys(labels).map((action) => row({ action, target_type: "attachment" })), page: 1, page_size: 100, total: 2 }));
    const table = await screen.findByRole("table", { name: "작업 로그" });
    const cells = within(table).getAllByRole("row").slice(1).map((tr) => within(tr).getAllByRole("cell")[2]!.textContent);
    expect(cells).toEqual(Object.values(labels));
  });

  it("post_동작_일곱의_라벨", async () => {
    const labels = {
      "post.hide": "글 숨김", "post.show": "글 보이기", "post.pin": "글 고정", "post.unpin": "글 고정 풀기",
      "post.delete": "글 삭제", "post.move": "글 이동", "post.denied": "글 조정 거절",
    };
    renderOplog(() => json(200, { items: Object.keys(labels).map((action) => row({ action, target_type: "post" })), page: 1, page_size: 100, total: 7 }));
    const table = await screen.findByRole("table", { name: "작업 로그" });
    const cells = within(table).getAllByRole("row").slice(1).map((tr) => within(tr).getAllByRole("cell")[2]!.textContent);
    expect(cells).toEqual(Object.values(labels));
  });

  it("테마 동작 셋의 이름표(1-D 스펙 7.1, 1-D1 미룬 M-5)", async () => {
    const labels = { "theme.activate": "테마 켜기", "theme.upload": "테마 올리기", "theme.delete": "테마 삭제" };
    renderOplog(() => json(200, { items: Object.keys(labels).map((action) => row({ action })), page: 1, page_size: 100, total: 3 }));
    const table = await screen.findByRole("table", { name: "작업 로그" });
    const cells = within(table).getAllByRole("row").slice(1).map((tr) => within(tr).getAllByRole("cell")[2]!.textContent);
    expect(cells).toEqual(Object.values(labels));
  });

  it("1-E4 동작 둘의 이름표(스펙 3.6)", async () => {
    const labels = { "user.update": "사용자 정보 수정", "auth.password_change": "비밀번호 변경" };
    renderOplog(() => json(200, { items: Object.keys(labels).map((action) => row({ action })), page: 1, page_size: 100, total: 2 }));
    const table = await screen.findByRole("table", { name: "작업 로그" });
    const cells = within(table).getAllByRole("row").slice(1).map((tr) => within(tr).getAllByRole("cell")[2]!.textContent);
    expect(cells).toEqual(Object.values(labels));
  });

  it("1-E2 동작 셋의 이름표(스펙 3.6)", async () => {
    const labels = { "auth.password_reset": "비밀번호 재설정", "user.reset_password": "비밀번호 재설정 강제", "mail.failed": "메일 발송 실패" };
    renderOplog(() => json(200, { items: Object.keys(labels).map((action) => row({ action })), page: 1, page_size: 100, total: 3 }));
    const table = await screen.findByRole("table", { name: "작업 로그" });
    const cells = within(table).getAllByRole("row").slice(1).map((tr) => within(tr).getAllByRole("cell")[2]!.textContent);
    expect(cells).toEqual(Object.values(labels));
  });

  it("mail.failed_행의_주체_칸은_시스템", async () => {
    renderOplog(() => json(200, { items: [row({ action: "mail.failed", actor_user_id: null, actor_email: "", ip: null })], page: 1, page_size: 100, total: 1 }));
    const table = await screen.findByRole("table", { name: "작업 로그" });
    expect(within(within(table).getAllByRole("row")[1]!).getAllByRole("cell")[1]).toHaveTextContent("시스템");
  });

  it("1-E1 동작 하나의 이름표(스펙 3.6)", async () => {
    const labels = { "settings.denied": "설정 작업 거절" };
    renderOplog(() => json(200, { items: Object.keys(labels).map((action) => row({ action })), page: 1, page_size: 100, total: 1 }));
    const table = await screen.findByRole("table", { name: "작업 로그" });
    const cells = within(table).getAllByRole("row").slice(1).map((tr) => within(tr).getAllByRole("cell")[2]!.textContent);
    expect(cells).toEqual(Object.values(labels));
  });

  it("total 101, 1쪽 →「다음」은 ?page=2, 「이전」 없음. 누르면 page=2 를 부르고 「이전」이 생긴다", async () => {
    const f = renderOplog((page) => json(200, { items: [row({})], page: Number(page), page_size: 100, total: 101 }));
    const next = await screen.findByRole("link", { name: "다음" });
    expect(next).toHaveAttribute("href", "/admin/oplog?page=2");
    expect(screen.queryByRole("link", { name: "이전" })).toBeNull();
    expect(pages(f)).toEqual(["1"]);
    await userEvent.setup().click(next);
    expect(await screen.findByRole("link", { name: "이전" })).toHaveAttribute("href", "/admin/oplog?page=1");
    expect(screen.queryByRole("link", { name: "다음" })).toBeNull();
    expect(pages(f)).toEqual(["1", "2"]);
  });

  it("total 100, 1쪽(100행) → 「다음」 없음", async () => {
    renderOplog(() => json(200, { items: [row({})], page: 1, page_size: 100, total: 100 }));
    await screen.findByRole("table", { name: "작업 로그" });
    expect(screen.queryByRole("link", { name: "다음" })).toBeNull();
  });

  it("양의 정수가 아닌 ?page= 는 1쪽으로 본다", async () => {
    const f = renderOplog(() => json(200, { items: [], page: 1, page_size: 100, total: 0 }), "/admin/oplog?page=abc");
    await screen.findByRole("table", { name: "작업 로그" });
    expect(pages(f)).toEqual(["1"]);
  });

  it("쪽을_넘기면_h2_로_초점_M_3", async () => {
    renderOplog((page) => json(200, { items: [row({})], page: Number(page), page_size: 100, total: 101 }));
    await userEvent.setup().click(await screen.findByRole("link", { name: "다음" }));
    await screen.findByRole("link", { name: "이전" });
    expect(screen.getByRole("heading", { name: "작업 로그" })).toHaveFocus();
  });

  it("page_0_과_2147483648_은_1쪽, 2147483647 은 그 쪽", async () => {
    for (const [query, want] of [["0", "1"], ["2147483648", "1"], ["2147483647", "2147483647"]]) {
      const f = renderOplog(() => json(200, { items: [], page: 1, page_size: 100, total: 0 }), `/admin/oplog?page=${query}`);
      await waitFor(() => expect(pages(f)).toEqual([want]));
      cleanup();
      vi.unstubAllGlobals();
    }
  });

  it("빈_쪽이면_첫_쪽으로_M_9 — 「이전」 대신 ?page=1", async () => {
    renderOplog(() => json(200, { items: [], page: 5, page_size: 100, total: 3 }), "/admin/oplog?page=5");
    expect(await screen.findByRole("link", { name: "첫 쪽으로" })).toHaveAttribute("href", "/admin/oplog?page=1");
    expect(screen.queryByRole("link", { name: "이전" })).toBeNull();
    expect(screen.queryByRole("link", { name: "다음" })).toBeNull();
  });

  it("401_이면_로그인_안내와_next_링크_M_9", async () => {
    renderOplog(() => json(401, { status: 401, detail: "로그인이 필요합니다" }), "/admin/oplog?page=2");
    expect(await screen.findByRole("alert")).toHaveTextContent("로그인이 끝났습니다");
    expect(screen.getByRole("link", { name: "다시 로그인" })).toHaveAttribute("href", "/login?next=%2Fadmin%2Foplog%3Fpage%3D2");
  });

  it("403 → 「권한이 없습니다」, 제목은 남는다", async () => {
    renderOplog(() => json(403, { status: 403, detail: "권한이 없습니다" }));
    expect(await screen.findByText("권한이 없습니다")).toBeInTheDocument();
    expect(screen.getByRole("heading", { name: "작업 로그" })).toBeInTheDocument();
    expect(screen.queryByRole("table")).toBeNull();
  });

  it("그 밖의 실패 → 「작업 로그를 불러오지 못했습니다」", async () => {
    renderOplog(() => json(500, {}));
    expect(await screen.findByRole("alert")).toHaveTextContent("작업 로그를 불러오지 못했습니다");
  });

  it("화면을 떠나면 캐시를 남기지 않는다 — 다시 들어오면 앞 사람의 행이 응답 전에 보이지 않는다", async () => {
    let hang = false;
    const f = mockApi(() =>
      hang ? new Promise<Response>(() => {}) : json(200, { items: [row({})], page: 1, page_size: 100, total: 1 }),
    );
    renderWithQuery(
      <Routes>
        <Route path="/admin/oplog" element={<><OplogPage /><Link to="/away">나가기</Link></>} />
        <Route path="/away" element={<Link to="/admin/oplog">돌아가기</Link>} />
      </Routes>,
      "/admin/oplog",
    );
    const u = userEvent.setup();
    await screen.findByRole("table", { name: "작업 로그" });
    hang = true;
    await u.click(screen.getByRole("link", { name: "나가기" }));
    await new Promise((r) => setTimeout(r, 10));
    await u.click(await screen.findByRole("link", { name: "돌아가기" }));
    await screen.findByRole("heading", { name: "작업 로그" });
    await vi.waitFor(() => expect(f).toHaveBeenCalledTimes(2));
    expect(screen.queryByRole("table")).toBeNull();
  });
});
