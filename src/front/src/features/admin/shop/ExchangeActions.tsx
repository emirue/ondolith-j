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

/**
 * 교환 한 건의 동작(3-H2 스펙 5절 — ReturnActions 꼴). 단추마다 useSave 하나(ConfirmButton). 응답마다 상세를 다시 읽는다(settled).
 * 수거 확인은 묻고 본문 없이 보낸다(교환은 귀책·배송비가 없다). 거부는 사유 칸이 있어 묻지 않는다 — 422 가 칸 옆에 보이게.
 * 교환 완료는 수거한 교환·교환수거 주문에서만이다. 음수 차액은 환불이 나가 order.refund 도 있어야 하고 서버가 재인증을 묻는다. 양수 차액은 3-H2a 에서 받지 않는다(I-1).
 * 다시 읽어 단추가 사라져도 그 실패 문구는 남긴다.
 */
export function ExchangeActions({ orderNo, ret: t, orderStatus, refundable, settled }: { orderNo: string; ret: Return; orderStatus: string; refundable: boolean; settled: Settled }) {
  const notice = useNotice();
  const [reason, setReason] = useState("");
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
  const requested = t.status === "requested";
  const diff = t.price_difference ?? 0;
  const completable = t.status === "collected" && orderStatus === "exchange_collected";
  const buttons: [Save<never>, boolean][] = [
    [collect, requested],
    [reject, requested],
    [complete, completable && (diff === 0 || (diff < 0 && refundable))],
  ];
  const [showCollect, showReject, showComplete] = buttons.map(([, shown]) => shown);
  const error = reject.fieldErrors.reason;
  const described = error ? `${id}-reason-error` : undefined;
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
          <ConfirmButton label="거부" title="교환을 거부할까요?" save={reject} values={{ reason }} describedBy={described} />
        </div>
      )}
      {showComplete && (
        <ConfirmButton
          label="교환 완료"
          title="교환을 마칠까요?"
          description={diff < 0 ? `${won(-diff)}(품목 몫까지)을 환불하고 발송합니다` : "곧바로 발송합니다"}
          ask
          save={complete}
          values={null}
        />
      )}
      {completable && diff > 0 && <p className="text-sm">차액 결제는 아직 받지 않습니다</p>}
      {buttons.filter(([, shown]) => !shown).map(([save], i) => <SaveAlert key={i} failure={save.failure} />)}
    </div>
  );
}
