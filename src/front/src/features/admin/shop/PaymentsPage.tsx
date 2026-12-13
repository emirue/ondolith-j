import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useRef, useState, type FormEvent } from "react";
import { useMe } from "@/features/auth/useMe";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { useSave } from "@/shared/api/useSave";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { won } from "@/shared/lib/won";
import { Button } from "@/shared/ui/button";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";
import { useNotice } from "@/shared/ui/notice";

type Row = components["schemas"]["PaymentRow"];
type Field = "from" | "to" | "status";

/** 차이 낱말 → 문구(3-E 스펙 6절). 6절이 글자를 정하지 않은 낱말(match·paid_not_recorded·pg_failed·pg_waiting·pg_not_found·lookup_failed·bad_key)은 구현이 정했다. other_order 는 아래 diffText */
const DIFF: Record<string, string> = {
  match: "일치",
  paid_not_recorded: "PG 는 승인했는데 우리 기록은 결과 불명입니다 — 반영하세요",
  pg_failed: "PG 에서 실패한 결제입니다 — 반영하면 결제실패로 닫습니다",
  pg_waiting: "PG 가 입금을 기다립니다 — 반영하면 입금대기로 바꿉니다",
  pg_cancelled: "PG 에서 취소된 결제입니다 — 반영하면 결제실패로 닫습니다",
  pg_pending: "PG 가 결과를 정하지 않았거나 부분 취소된 결제입니다 — 토스페이먼츠 상점관리자에서 확인하세요",
  pg_not_found: "PG 에 이 결제가 없습니다",
  failed_but_done: "토스페이먼츠 상점관리자에서 이 결제를 취소(환불)하세요",
  approved_not_done: "PG 에서 취소됐거나 입금이 되돌려졌습니다. 발송 전에 확인하세요",
  amount_mismatch: "금액이 주문과 다릅니다 — 토스페이먼츠 상점관리자에서 이 결제를 취소한 뒤 다시 조회해 반영하세요",
  lookup_failed: "PG 조회에 실패했습니다 — 잠시 뒤 다시 조회하세요",
  bad_key: "결제사가 키를 거부했습니다 — 결제 설정을 확인하세요",
  not_checked: "조회하지 않았습니다 — 기간을 줄이거나 다음 쪽에서 다시 보세요",
  // 승인 결제를 잔액으로 판정한 셋(3-G PG-23 — 글자는 계획 해석 7)
  refund_sent: "우리 환불을 결제사에 보내고 결과를 기다리는 중입니다 — 주문 상세에서 다시 확인하세요",
  refund_unrecorded: "결제사에서는 환불됐지만 우리 기록이 아직입니다 — 주문 상세에서 다시 확인하세요",
  refund_mismatch: "결제사 취소 금액이 우리 환불 기록과 다릅니다 — 상점관리자와 주문 상세를 확인하세요",
};
const RESULT: Record<string, string> = { paid: "결제 완료", awaiting_deposit: "입금 대기", failed: "결제 실패" };

const diffText = (r: Row) =>
  r.diff === "other_order"
    ? `PG 가 다른 주문번호로 답했습니다(PG 상태 ${r.pg_status ?? "-"}) — 토스페이먼츠 상점관리자에서 확인하세요`
    : DIFF[r.diff ?? ""] ?? r.diff;

/** 브라우저 시간대의 오늘에서 n일 전(YYYY-MM-DD). toISOString 은 UTC 라 한국 새벽에는 전날이 된다 */
function daysAgo(n: number) {
  const d = new Date();
  d.setDate(d.getDate() - n);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
}

/** 조회 422 의 칸 오류를 칸 옆에 보이려고 errors 를 싣는다. */
class Invalid extends LoadError {
  constructor(readonly errors: Record<string, string>) {
    super(422);
  }
}

/**
 * /admin/shop/payments — 결제 목록(A-508, 3-E 6절). 한 번 읽을 때마다 쪽의 행마다 PG 를 조회하고 관리자 한도(분당)에 센다 —
 * 날짜·상태 칸과 기간 단추는 「조회」를 누를 때만 보낸다. 조회하지 않은 행은 「일치」로 그리지 않는다(not_checked).
 */
export function PaymentsPage() {
  const queries = useQueryClient();
  const can = useMe().data?.can;
  // 1주일 = 서버 기본(오늘까지 7일). 1개월 = 30일 — 서버 상한 31일 안
  const [draft, setDraft] = useState({ from: daysAgo(7), to: daysAgo(0), status: "" });
  const [filter, setFilter] = useState(draft);
  const [page, setPage] = useState(0);
  const heading = useFocusOnMount<HTMLHeadingElement>(page);
  const payments = useQuery({
    queryKey: ["admin", "shop", "payments", filter.from, filter.to, filter.status, page],
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 행이 응답 전에 보이지 않게
    gcTime: 0,
    // 다시 읽을 때마다 PG 조회가 최대 20번이고 관리자 한도에 센다(PE-17) — 창 초점으로 다시 읽지 않는다
    refetchOnWindowFocus: false,
    queryFn: async () => {
      const query = { from: filter.from, to: filter.to, status: filter.status || undefined, page: String(page) };
      const { data, error, response } = await api.GET("/api/admin/shop/payments", { params: { query } });
      if (response.status === 422) throw new Invalid((error as { errors?: Record<string, string> } | undefined)?.errors ?? {});
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const errors = payments.error instanceof Invalid ? payments.error.errors : {};
  // 422 면 첫 오류 칸으로(useSave 와 같다 — 칸의 aria-describedby 가 읽는다)
  useEffect(() => {
    const first = (["from", "to", "status"] as const).find((f) => errors[f]);
    if (first) document.getElementById(`pay-${first}`)?.focus();
  }, [payments.error]);

  const apply = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    // 같은 조건이면 쿼리 키가 같다 — 다시 조회하려고 누른 것이다
    if (page === 0 && draft.from === filter.from && draft.to === filter.to && draft.status === filter.status) void payments.refetch();
    setFilter(draft);
    setPage(0);
  };
  const field = (name: Field) => ({
    id: `pay-${name}`,
    "aria-invalid": errors[name] ? true : undefined,
    "aria-describedby": errors[name] ? `pay-${name}-error` : undefined,
  });
  const errorLine = (name: Field) => errors[name] && <p id={`pay-${name}-error`} className="text-sm text-destructive">{errors[name]}</p>;
  // 반영한 줄은 다시 읽으면 단추가 사라진다. Radix 가 닫히며 단추로 돌린 초점이 body 로 떨어졌을 때만 제목으로(MenusPage 와 같다)
  const lost = useRef(false);
  useEffect(() => {
    if (!lost.current) return;
    lost.current = false;
    if (document.activeElement === document.body) heading.current?.focus();
  }, [payments.dataUpdatedAt]);
  const resolved = () => {
    lost.current = true;
    void queries.invalidateQueries({ queryKey: ["admin", "shop", "payments"] });
  };
  const status = payments.error instanceof LoadError ? payments.error.status : 0;
  // 「PG 는 승인 · 우리는 결과 불명」이 가장 위험하다 — 쪽 안에서 맨 위로(6절)
  const rows = [...(payments.data?.items ?? [])].sort((a, b) => Number(b.diff === "paid_not_recorded") - Number(a.diff === "paid_not_recorded"));

  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">결제 목록</h2>
      <form onSubmit={apply} noValidate className="mb-4 flex flex-wrap items-end gap-2">
        <div className="space-y-1">
          <Label htmlFor="pay-from">시작일</Label>
          <Input type="date" {...field("from")} value={draft.from} onChange={(e) => setDraft({ ...draft, from: e.target.value })} />
          {errorLine("from")}
        </div>
        <div className="space-y-1">
          <Label htmlFor="pay-to">종료일</Label>
          <Input type="date" {...field("to")} value={draft.to} onChange={(e) => setDraft({ ...draft, to: e.target.value })} />
          {errorLine("to")}
        </div>
        <div className="space-y-1">
          <Label htmlFor="pay-status">상태</Label>
          <select
            {...field("status")}
            value={draft.status}
            onChange={(e) => setDraft({ ...draft, status: e.target.value })}
            className="h-8 rounded-lg border border-input bg-transparent px-2.5 text-base md:text-sm"
          >
            <option value="">전체</option>
            <option value="pending">결과 불명(pending)</option>
            <option value="approved">승인(approved)</option>
            <option value="failed">실패(failed)</option>
          </select>
          {errorLine("status")}
        </div>
        <Button type="button" variant="outline" onClick={() => setDraft({ ...draft, from: daysAgo(7), to: daysAgo(0) })}>1주일</Button>
        <Button type="button" variant="outline" onClick={() => setDraft({ ...draft, from: daysAgo(30), to: daysAgo(0) })}>1개월</Button>
        <Button type="submit">조회</Button>
      </form>
      {payments.isError && !(payments.error instanceof Invalid) && (
        <LoadFailure error={payments.error} failed={status === 429 ? "조회가 너무 잦습니다. 잠시 뒤 다시 조회하세요" : "결제 목록을 불러오지 못했습니다"} />
      )}
      {payments.data && (
        <>
          {rows.length === 0 ? <p>이 기간에 결제가 없습니다</p> : (
            // 좁은 화면에서는 표만 옆으로 민다 — 쪽 전체는 가로 스크롤이 없다
            <div tabIndex={0} role="region" aria-label="결제 목록 표" className="overflow-x-auto">
              <table aria-label="결제 목록" className="w-full text-left text-sm">
                <thead>
                  <tr>
                    {["생성 시각", "주문번호", "결제 키", "우리 상태", "금액", "저장 원문 상태", "PG 상태", "PG 금액", "차이", "반영"].map((h) => <th key={h} scope="col">{h}</th>)}
                  </tr>
                </thead>
                <tbody>
                  {rows.map((r) => (
                    <tr key={r.payment_id} className={r.diff === "paid_not_recorded" ? "bg-destructive/10 font-semibold" : undefined}>
                      <td>{r.created_at && new Date(r.created_at).toLocaleString()}</td>
                      <td id={`pay-${r.payment_id}`} className="break-all">{r.order_no}</td>
                      {/* 결제 키는 앞 네 글자만(서버도 그것만 준다) */}
                      <td>{r.key_head}…</td>
                      <td>{r.status} · {r.order_status}</td>
                      <td>{won(r.amount ?? 0)}</td>
                      <td>{r.recorded_status}</td>
                      <td>{r.pg_status}</td>
                      <td>{r.pg_amount == null ? "" : won(r.pg_amount)}</td>
                      <td>
                        {diffText(r)}
                        {r.webhook_failed && <span className="ml-1 rounded-md border px-1">웹훅 처리 실패</span>}
                      </td>
                      {/* 화면은 게이트일 뿐 — 막는 것은 서버다(order.update + payment.view) */}
                      <td>{r.resolvable && can?.["order.update"] === true && <Resolve row={r} onDone={resolved} />}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
          <nav aria-label="결제 목록 쪽" className="mt-4 flex gap-2">
            {page > 0 && <Button type="button" variant="outline" onClick={() => setPage(page - 1)}>이전 쪽</Button>}
            {payments.data.has_next && <Button type="button" variant="outline" onClick={() => setPage(page + 1)}>다음 쪽</Button>}
          </nav>
        </>
      )}
    </>
  );
}

/** 줄마다 확인 단추 하나와 useSave 하나(ConfirmButton). 본문이 없다 — 결과는 PG 조회가 정한다(PE-19). */
function Resolve({ row, onDone }: { row: Row; onDone: () => void }) {
  const notice = useNotice();
  const save = useSave<null, components["schemas"]["ResolveResult"]>({
    send: () => api.POST("/api/admin/shop/payments/{paymentId}/resolve", { params: { path: { paymentId: row.payment_id ?? "" } } }),
    success: "PG 결과로 반영했습니다",
    onSuccess: (data) => {
      // success 는 고정 글자다 — 같은 알림 칸(role="status")을 결과 낱말을 실은 문구로 다시 채운다
      notice.show(`PG 결과로 반영했습니다 — ${RESULT[data?.result ?? ""] ?? data?.result ?? ""}`);
      onDone();
    },
  });
  return (
    <ConfirmButton
      label="PG 결과로 반영"
      title="PG 결과로 반영할까요?"
      description="PG 에 다시 물어 그 답으로 결제·주문 상태를 바꿉니다"
      ask
      save={save}
      values={null}
      describedBy={`pay-${row.payment_id}`}
    />
  );
}
