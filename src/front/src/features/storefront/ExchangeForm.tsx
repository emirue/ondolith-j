import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { api } from "@/shared/api/client";
import { LoadError } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { won } from "@/shared/lib/won";
import { Button } from "@/shared/ui/button";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

type MyOrder = components["schemas"]["MyOrder"];
type ExchangeInput = components["schemas"]["ExchangeInput"];

/** I-2 — 서버 P-512 422 와 같은 글자. 3-H2b 가 이 막음과 글자를 지운다. */
export const NOT_YET = "더 비싼 옵션으로의 교환은 아직 받지 않습니다";

/** 「+1,000원」·「−2,000원」(U+2212)·「차액 없음」. */
export const difference = (n: number) => (n > 0 ? `+${won(n)}` : n < 0 ? `−${won(-n)}` : "차액 없음");

/**
 * 교환 요청(P-512 — 3-H2 스펙 5절). 품목 하나(남은 수량이 있는 것) → 바꿀 옵션(품목을 고른 뒤에만 GET) → 수량 1~남은 수량 → 사유 → 묻는 대화 뒤 보낸다.
 * 키 없음(주문 상태가 두 번째를 409 로 막는다). 차액은 서버가 셈한다 — 본문에 금액 칸이 없고, 대화의 차액(단가차 × 수량)은 보이기만 한다.
 * 빈 칸은 묻기 전에 서버와 같은 글자로 칸 옆에 보인다(3-H1 반품 폼 꼴). 422 에는 대화가 닫히지 않아(ConfirmButton) 대화 안에도 그 글자를 보인다.
 */
export function ExchangeForm({ order, onClose, onDone }: { order: MyOrder; onClose: () => void; onDone: () => void }) {
  const orderNo = order.order_no ?? "";
  const [itemId, setItemId] = useState("");
  const [variantId, setVariantId] = useState("");
  const [quantity, setQuantity] = useState(1);
  const [reason, setReason] = useState("");
  const [checked, setChecked] = useState(false);
  const options = useQuery({
    queryKey: ["shop", "exchange-options", orderNo, itemId],
    enabled: itemId !== "",
    queryFn: async () => {
      const { data, response } = await api.GET("/api/shop/orders/{orderNo}/items/{itemId}/exchange-options", { params: { path: { orderNo, itemId } } });
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const save = useSave<ExchangeInput>({
    send: (body) => api.POST("/api/shop/orders/{orderNo}/exchanges", { params: { path: { orderNo } }, body }),
    success: "교환을 요청했습니다. 수거를 확인한 뒤 교환품을 보냅니다",
    onSuccess: onDone,
    focus: (field) => document.getElementById(`exchange-${field}`)?.focus(),
  });
  const lines = (order.items ?? []).map((l) => ({
    id: l.id ?? "",
    name: [l.product_name, l.option_label].filter(Boolean).join(" "),
    left: (l.quantity ?? 0) - (l.settled_quantity ?? 0),
  }));
  const line = lines.find((l) => l.id === itemId);
  const choice = options.data?.find((v) => v.variant_id === variantId);
  const delta = (choice?.unit_difference ?? 0) * quantity;
  // 서버처럼 앞뒤 공백을 뗀 코드 포인트 수(Refunds.CLOSE_REASON)
  const size = [...reason.trim()].length;
  const missing = {
    ...(line && choice && quantity >= 1 ? {} : { items: "교환할 품목·옵션·수량을 고르세요" }),
    ...(size >= 1 && size <= 500 ? {} : { reason: "사유를 1~500자로 적어 주세요" }),
  };
  const asks = Object.keys(missing).length === 0;
  const errors: Record<string, string> = { ...(checked ? missing : {}), ...save.fieldErrors };
  const said = Object.values(save.fieldErrors);
  return (
    <form
      aria-label="교환 요청"
      noValidate
      className="space-y-3 rounded-md border p-3"
      onSubmit={(e) => {
        e.preventDefault();
        const first = Object.keys(missing)[0];
        if (!first) return;
        setChecked(true);
        document.getElementById(`exchange-${first}`)?.focus();
      }}
    >
      <fieldset id="exchange-items" tabIndex={-1} aria-describedby={errors.items ? "exchange-items-error" : undefined} className="space-y-2">
        <legend className="font-semibold">교환할 품목</legend>
        {lines.map((l) =>
          l.left > 0 ? (
            <div key={l.id} className="flex items-center gap-2">
              <input
                id={`exchange-item-${l.id}`}
                type="radio"
                name="exchange-item"
                checked={itemId === l.id}
                onChange={() => {
                  setItemId(l.id);
                  setVariantId("");
                  setQuantity(1);
                  save.reset();
                }}
              />
              <Label htmlFor={`exchange-item-${l.id}`} className="[overflow-wrap:anywhere]">{l.name} (남은 {l.left}개)</Label>
            </div>
          ) : (
            <p key={l.id} className="text-sm [overflow-wrap:anywhere]">{l.name} — 남은 수량이 없습니다</p>
          ),
        )}
        {errors.items && <p id="exchange-items-error" className="text-sm text-destructive">{errors.items}</p>}
      </fieldset>
      {line && (
        <>
          <fieldset id="exchange-variant_id" tabIndex={-1} aria-describedby={errors.variant_id ? "exchange-variant_id-error" : undefined} className="space-y-2">
            <legend className="font-semibold">바꿀 옵션</legend>
            {/* 서버 문구를 되비추지 않는다(NFR-210) */}
            {options.isPending ? (
              <p className="text-sm">불러오는 중…</p>
            ) : options.isError ? (
              <p className="text-sm">옵션을 불러오지 못했습니다</p>
            ) : options.data.length === 0 ? (
              <p className="text-sm">바꿀 수 있는 옵션이 없습니다</p>
            ) : (
              options.data.map((v) => {
                const unit = v.unit_difference ?? 0;
                const why = !v.in_stock ? "품절" : unit > 0 ? NOT_YET : null;
                const id = `exchange-variant-${v.variant_id}`;
                return (
                  <div key={v.variant_id} className="flex flex-wrap items-center gap-x-2">
                    <input
                      id={id}
                      type="radio"
                      name="exchange-variant"
                      disabled={why !== null}
                      checked={variantId === v.variant_id}
                      aria-describedby={why ? `${id}-why` : undefined}
                      onChange={() => {
                        setVariantId(v.variant_id ?? "");
                        save.reset();
                      }}
                    />
                    <Label htmlFor={id} className="[overflow-wrap:anywhere]">{v.option_label} {difference(unit)}</Label>
                    {why && <span id={`${id}-why`} className="text-sm text-muted-foreground">{why}</span>}
                  </div>
                );
              })
            )}
            {errors.variant_id && <p id="exchange-variant_id-error" className="text-sm text-destructive">{errors.variant_id}</p>}
          </fieldset>
          <div className="space-y-1">
            <Label htmlFor="exchange-quantity">수량</Label>
            <Input
              id="exchange-quantity"
              type="number"
              inputMode="numeric"
              min={1}
              max={line.left}
              value={quantity}
              onChange={(e) => setQuantity(Math.min(Math.max(0, Math.trunc(Number(e.target.value)) || 0), line.left))}
              aria-invalid={errors.quantity ? true : undefined}
              aria-describedby={errors.quantity ? "exchange-quantity-error" : undefined}
              className="w-24"
            />
            {errors.quantity && <p id="exchange-quantity-error" className="text-sm text-destructive">{errors.quantity}</p>}
          </div>
        </>
      )}
      <div className="space-y-1">
        <Label htmlFor="exchange-reason">사유</Label>
        <Input
          id="exchange-reason"
          value={reason}
          onChange={(e) => setReason(e.target.value)}
          aria-invalid={errors.reason ? true : undefined}
          aria-describedby={errors.reason ? "exchange-reason-error" : undefined}
        />
        {errors.reason && <p id="exchange-reason-error" className="text-sm text-destructive">{errors.reason}</p>}
      </div>
      {/* 묻는 단추는 자기 실패 알림을 그린다 — 알림이 둘이 되지 않게 */}
      {!asks && <SaveAlert failure={save.failure} />}
      <div className="flex gap-2">
        {asks ? (
          <ConfirmButton
            label="교환 요청"
            title="교환을 요청할까요?"
            description={delta < 0 ? `차액 ${won(-delta)}은 수거 뒤 환불합니다` : "차액이 없습니다"}
            ask
            save={save}
            values={{ order_item_id: itemId, quantity, variant_id: variantId, reason }}
          >
            {said.length > 0 && <p role="alert" className="text-sm text-destructive">{said.join(" ")}</p>}
          </ConfirmButton>
        ) : (
          <Button type="submit" aria-disabled={save.pending || undefined}>{save.pending ? "처리 중…" : "교환 요청"}</Button>
        )}
        <Button type="button" variant="outline" onClick={onClose}>닫기</Button>
      </div>
    </form>
  );
}
