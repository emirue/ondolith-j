import { useState } from "react";
import { api } from "@/shared/api/client";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave, type Save } from "@/shared/api/useSave";
import { won } from "@/shared/lib/won";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";
import { useNotice } from "@/shared/ui/notice";
import { resultText, type Settled } from "./OrderPage";

type Return = components["schemas"]["ReturnView"];

/** 관리 다시 확인 결과 → 알림(3-H2b 계획 해석 8). */
const RECHECKED: Record<string, string> = { paid: "차액 결제가 확인되었습니다", failed: "차액 결제를 실패로 닫았습니다" };

/**
 * 교환 한 건의 동작(3-H2 스펙 5절 — ReturnActions 꼴). 단추마다 useSave 하나(ConfirmButton). 응답마다 상세를 다시 읽는다(settled).
 * 수거 확인은 묻고 본문 없이 보낸다(교환은 귀책·배송비가 없다). 거부는 묻는다(FR-725, 6-A) — 묻는 대화가 칸 오류 422 에 닫혀 사유 칸으로 간다.
 * 교환 완료는 수거한 교환·교환수거 주문에서만이다. 음수 차액은 환불이 나가 order.refund 도 있어야 하고 서버가 재인증을 묻는다. 양수 차액은 주문이 차액결제대기로 간다.
 * 차액결제대기(3-H2b): 「차액 미납 n일」, 결과를 모르는 차액 결제면 「차액 결제 다시 확인」, 없거나 실패면 「차액 직접 받음」(order.refund 도 — I-4, 확인란·사유·재인증 — 3-G 「직접 돌려줌」 꼴)과 「차액 면제」(받지 않고 발송 — 같은 사유 칸, 묻고 재인증).
 * 다시 읽어 단추가 사라져도 그 실패 문구는 남긴다.
 */
export function ExchangeActions({ orderNo, ret: t, orderStatus, refundable, settled }: { orderNo: string; ret: Return; orderStatus: string; refundable: boolean; settled: Settled }) {
  const notice = useNotice();
  const [reason, setReason] = useState("");
  const [directReason, setDirectReason] = useState("");
  const [sure, setSure] = useState(false);
  const path = { params: { path: { orderNo, returnId: t.id ?? "" } } };
  const id = `exchange-${t.id}`;
  const collect = useSave<null>({
    send: () => settled(api.POST("/api/admin/shop/orders/{orderNo}/exchanges/{returnId}/collect", path)),
    success: "수거를 확인했습니다",
  });
  const reject = useSave<{ reason: string }>({
    send: (body) => settled(api.POST("/api/admin/shop/orders/{orderNo}/exchanges/{returnId}/reject", { ...path, body })),
    success: "교환을 거부했습니다",
    focus: () => document.getElementById(`${id}-reason`)?.focus(),
  });
  const complete = useSave<null, components["schemas"]["ExchangeCompleted"]>({
    send: () => settled(api.POST("/api/admin/shop/orders/{orderNo}/exchanges/{returnId}/complete", path)),
    success: "교환을 마쳤습니다",
    onSuccess: (data) => {
      // 몫이 0 이면 refund 가 null 이다
      if (data?.refund?.result) notice.show(`교환을 마쳤습니다 — ${resultText(data.refund.result)}`);
    },
  });
  const recheck = useSave<null, components["schemas"]["ResolveResult"]>({
    send: () => settled(api.POST("/api/admin/shop/orders/{orderNo}/exchanges/{returnId}/payment/recheck", path)),
    success: "차액 결제를 다시 확인했습니다",
    onSuccess: (data) => {
      const text = RECHECKED[data?.result ?? ""];
      if (text) notice.show(text);
    },
  });
  const direct = useSave<{ reason: string }>({
    send: (body) => settled(api.POST("/api/admin/shop/orders/{orderNo}/exchanges/{returnId}/paid-directly", { ...path, body })),
    success: "차액을 직접 받은 것으로 적었습니다",
    focus: () => document.getElementById(`${id}-direct`)?.focus(),
  });
  const waive = useSave<{ reason: string }>({
    send: (body) => settled(api.POST("/api/admin/shop/orders/{orderNo}/exchanges/{returnId}/waive-difference", { ...path, body })),
    success: "차액을 면제했습니다",
    focus: () => document.getElementById(`${id}-direct`)?.focus(),
  });
  const requested = t.status === "requested";
  const diff = t.price_difference ?? 0;
  const completable = t.status === "collected" && orderStatus === "exchange_collected";
  const waiting = t.status === "collected" && orderStatus === "exchange_payment_pending";
  const paying = t.diff_payment?.status;
  // pending·approved 가 있으면 서버가 409 CHECK_FIRST 다
  const directable = waiting && refundable && paying !== "pending" && paying !== "approved";
  const buttons: [Save<never>, boolean][] = [
    [collect, requested],
    [reject, requested],
    [complete, completable && (diff >= 0 || refundable)],
    [recheck, waiting && paying === "pending"],
    [direct, directable && sure],
    [waive, directable],
  ];
  const [showCollect, showReject, showComplete, showRecheck, showDirect] = buttons.map(([, shown]) => shown);
  const error = reject.fieldErrors.reason;
  const described = error ? `${id}-reason-error` : undefined;
  const directError = direct.fieldErrors.reason ?? waive.fieldErrors.reason;
  const directDescribed = directError ? `${id}-direct-error` : undefined;
  return (
    <div className="flex flex-col gap-2">
      {showCollect && <ConfirmButton label="수거 확인" title="수거를 확인할까요?" ask save={collect} values={null} />}
      {showReject && (
        <div className="flex flex-wrap items-end gap-2">
          <div className="min-w-0 space-y-1">
            <Label htmlFor={`${id}-reason`}>거부 사유</Label>
            <Input id={`${id}-reason`} value={reason} onChange={(e) => setReason(e.target.value)} aria-invalid={error ? true : undefined} aria-describedby={described} />
            {error && <p id={`${id}-reason-error`} className="text-sm text-destructive">{error}</p>}
          </div>
          <ConfirmButton label="거부" title="교환을 거부할까요?" ask save={reject} values={{ reason }} describedBy={described} />
        </div>
      )}
      {showComplete && (
        <ConfirmButton
          label="교환 완료"
          title="교환을 마칠까요?"
          description={diff < 0 ? `${won(-diff)}(품목 몫까지)을 환불하고 발송합니다` : diff > 0 ? `손님이 차액 ${won(diff)}을 결제하면 발송합니다` : "곧바로 발송합니다"}
          ask
          save={complete}
          values={null}
        />
      )}
      {t.unpaid_days != null && <p className="text-sm">차액 미납 {t.unpaid_days}일</p>}
      {showRecheck && <ConfirmButton label="차액 결제 다시 확인" title="결제사에 다시 확인할까요?" save={recheck} values={null} />}
      {directable && (
        <div className="flex flex-col gap-1">
          <div className="min-w-0 space-y-1">
            <Label htmlFor={`${id}-direct`}>사유</Label>
            <Input id={`${id}-direct`} value={directReason} onChange={(e) => setDirectReason(e.target.value)} aria-invalid={directError ? true : undefined} aria-describedby={directDescribed} />
            {directError && <p id={`${id}-direct-error`} className="text-sm text-destructive">{directError}</p>}
          </div>
          <label className="flex items-center gap-1 text-sm">
            <input type="checkbox" checked={sure} onChange={(e) => setSure(e.target.checked)} />
            PG 밖에서 차액을 받은 것을 확인했습니다
          </label>
          <div className="flex flex-wrap items-center gap-2">
            {showDirect && <ConfirmButton label="차액 직접 받음" title="차액을 직접 받은 것으로 적을까요?" save={direct} values={{ reason: directReason }} describedBy={directDescribed} />}
            <ConfirmButton label="차액 면제" title="차액을 받지 않고 발송할까요?" description={`차액 ${won(diff)}을 받지 않고 발송합니다`} ask save={waive} values={{ reason: directReason }} describedBy={directDescribed} />
          </div>
        </div>
      )}
      {buttons.filter(([, shown]) => !shown).map(([save], i) => <SaveAlert key={i} failure={save.failure} />)}
    </div>
  );
}
