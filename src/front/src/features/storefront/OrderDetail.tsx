import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useState, type RefObject } from "react";
import { Link, useParams } from "react-router";
import { api } from "@/shared/api/client";
import { LoadError } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { linkHref } from "@/shared/lib/linkHref";
import { exchangeLabel, orderStatusLabel, REFUND_KIND, refundLabel, RETURN_STATUS, returnItemLines } from "@/shared/lib/orderStatus";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { difference, diffNotice, won } from "@/shared/lib/won";
import { Button } from "@/shared/ui/button";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";
import { useNotice } from "@/shared/ui/notice";
import { ExchangeForm } from "./ExchangeForm";

type MyOrder = components["schemas"]["MyOrder"];
type ReturnInput = components["schemas"]["ReturnInput"];

export const DL = "grid grid-cols-[auto_minmax(0,1fr)] gap-x-4 gap-y-1 [&_dd]:[overflow-wrap:anywhere]";
export const at = (v?: string | null) => (v ? new Date(v).toLocaleString() : "");

/** 부분 환불을 요청할 수 있는 상태(PG-11). 취소는 paid·preparing 만(PG-9). */
const REFUNDABLE = ["paid", "preparing", "in_transit", "delivered"];

/** P-502 읽기. 주문 상세와 주문서(P-509)가 같은 키를 쓴다 — 취소·요청 뒤의 무효화가 둘 다 맞힌다. 404 면 null. */
export function useMyOrder(orderNo: string) {
  return useQuery({
    queryKey: ["shop", "order", orderNo],
    queryFn: async () => {
      const { data, response } = await api.GET("/api/shop/orders/{orderNo}", { params: { path: { orderNo } } });
      if (response.status === 404) return null;
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
}

/** 볼 수 없는 주문(404). 주문서도 같은 화면이다 — 빈 주문서·인쇄 단추를 그리지 않는다(Review Focus 5). */
export function OrderNotFound({ heading }: { heading: RefObject<HTMLHeadingElement | null> }) {
  return (
    <main className="mx-auto max-w-3xl p-6">
      <h1 ref={heading} tabIndex={-1} className="text-2xl font-semibold outline-none">찾을 수 없습니다</h1>
      <p className="mt-2">없는 주문이거나 이 브라우저에서 볼 수 없는 주문입니다. 비회원 주문은 주문번호와 연락처로 찾습니다.</p>
      <Link to="/orders/guest" className="mt-2 inline-block underline">비회원 주문 조회</Link>
    </main>
  );
}

/**
 * /orders/:orderNo — 주문 상세(P-502, 배송 칸 P-505, 구매확정 P-510 — 3-F 5절, 취소·부분 환불 요청·내역 P-506~P-508 — 3-G 6절, 교환 요청 P-512 — 3-H2 5절). 볼 수 있는지는 서버가 정한다(회원 본인·grant). 비회원 주문은 서버가 가린 값을 그대로 그린다.
 * 배송 조회 주소는 서버가 만든 것이고 linkHref 를 한 번 더 지날 때만 새 창 링크다. 「구매확정」은 배송완료일 때만, 확인 뒤 보낸다. 404 면 비회원 조회로 안내한다.
 */
export function OrderDetail() {
  const { orderNo = "" } = useParams();
  const queries = useQueryClient();
  const order = useMyOrder(orderNo);
  const reread = () => void queries.invalidateQueries({ queryKey: ["shop", "order", orderNo] });
  const confirm = useSave({
    send: () => api.POST("/api/shop/orders/{orderNo}/confirm", { params: { path: { orderNo } } }),
    success: "구매를 확정했습니다",
    onSuccess: reread,
  });
  // 폼은 한 번에 하나 — 배송완료에서는 부분 환불·반품·교환이 함께 열릴 수 있다
  const [asking, setAsking] = useState<"refund" | "return" | "exchange" | null>(null);
  const heading = useFocusOnMount<HTMLHeadingElement>(order.data === null);
  const o = order.data;
  if (o === null) return <OrderNotFound heading={heading} />;
  const shipments = o?.shipments ?? [];
  const refunds = o?.refunds ?? [];
  const returns = o?.returns ?? [];
  const status = o?.status ?? "";
  const notice = diffNotice(returns);
  return (
    <main className="mx-auto max-w-3xl space-y-4 p-6">
      <h1 ref={heading} tabIndex={-1} className="text-2xl font-semibold outline-none">주문 상세</h1>
      {/* 고정 문구만 — 서버 오류를 되비추지 않는다(NFR-210) */}
      {order.isError && <p role="alert">주문을 불러오지 못했습니다</p>}
      {o && (
        <>
          <dl className={DL}>
            <dt>주문번호</dt><dd>{o.order_no}</dd>
            <dt>주문 시각</dt><dd>{o.created_at && new Date(o.created_at).toLocaleString()}</dd>
            <dt>상태</dt><dd>{orderStatusLabel(status)}</dd>
          </dl>
          <h2 className="text-lg font-semibold">상품</h2>
          <ul aria-label="상품" className="divide-y">
            {(o.items ?? []).map((l, i) => (
              <li key={i} className="flex flex-col py-2">
                <span className="[overflow-wrap:anywhere]">{l.product_name}</span>
                {l.option_label && <span className="text-sm [overflow-wrap:anywhere]">{l.option_label}</span>}
                <span>{won(l.unit_price ?? 0)} × {l.quantity}개 = {won(l.line_amount ?? 0)}</span>
              </li>
            ))}
          </ul>
          <dl className={DL}>
            <dt>상품 합계</dt><dd>{won(o.subtotal_amount ?? 0)}</dd>
            {(o.discount_amount ?? 0) > 0 && <><dt>할인</dt><dd>-{won(o.discount_amount ?? 0)}</dd></>}
            <dt>배송비</dt><dd>{won(o.shipping_fee ?? 0)}</dd>
            <dt>결제 금액</dt><dd className="font-semibold">{won(o.total_amount ?? 0)}</dd>
          </dl>
          <h2 className="text-lg font-semibold">주문자</h2>
          <dl className={DL}>
            <dt>이메일</dt><dd>{o.orderer_email}</dd>
            <dt>전화</dt><dd>{o.orderer_phone}</dd>
          </dl>
          <h2 className="text-lg font-semibold">받는 곳</h2>
          <dl className={DL}>
            <dt>받는 사람</dt><dd>{o.receiver_name}</dd>
            <dt>전화</dt><dd>{o.receiver_phone}</dd>
            {o.postcode && <><dt>우편번호</dt><dd>{o.postcode}</dd></>}
            <dt>주소</dt><dd>{[o.address1, o.address2].filter(Boolean).join(" ")}</dd>
            {o.delivery_memo && <><dt>배송 메모</dt><dd>{o.delivery_memo}</dd></>}
          </dl>
          {shipments.length > 0 && (
            <>
              <h2 className="text-lg font-semibold">배송</h2>
              <ul aria-label="배송" className="divide-y">
                {shipments.map((s, i) => {
                  const href = s.tracking_url ? linkHref(s.tracking_url) : null;
                  return (
                    <li key={i} className="flex flex-wrap gap-x-3 py-2">
                      {s.kind === "exchange" && <span>교환</span>}
                      <span>{s.carrier_name}</span>
                      <span className="break-all">{s.tracking_no}</span>
                      {href && <a href={href} target="_blank" rel="noopener noreferrer" className="underline">배송 조회</a>}
                    </li>
                  );
                })}
              </ul>
            </>
          )}
          {returns.length > 0 && (
            <>
              {notice && <p>{notice}</p>}
              <h2 className="text-lg font-semibold">반품·교환 내역</h2>
              <ul aria-label="반품·교환 내역" className="divide-y">
                {returns.map((t) => {
                  const refund = refunds.find((r) => r.id === t.refund_id);
                  const fee = t.fee_amount ?? 0;
                  // 교환 갈래는 kind 로만 가른다 — 칸이 없으면 3-H1 반품 그대로(3-H2a 계획 해석 8)
                  const swap = t.kind === "exchange";
                  // 차액을 낼 교환(서버 P-514 준비와 같은 조건). 같은 주문의 거부된 교환 행은 아니다
                  const due = swap && status === "exchange_payment_pending" && t.status === "collected" && (t.price_difference ?? 0) > 0;
                  const paying = t.diff_payment?.status;
                  return (
                    <li key={t.id} className="flex flex-col py-2 [overflow-wrap:anywhere]">
                      <span className="font-medium">{swap ? exchangeLabel(t.status ?? "", status) : (RETURN_STATUS[t.status ?? ""] ?? t.status)} · 요청 {at(t.created_at)}</span>
                      <ul className="text-sm">
                        {(t.items ?? []).flatMap((it, i) =>
                          swap ? (
                            <li key={i}>{[it.product_name, `${it.option_label} → ${t.new_option_label}`].filter(Boolean).join(" ")} × {it.quantity}개</li>
                          ) : (
                            returnItemLines(it).map((text, j) => <li key={`${i}-${j}`}>{text}</li>)
                          ),
                        )}
                      </ul>
                      {swap && <span className="text-sm">{t.price_difference ? `차액 ${difference(t.price_difference)}` : "차액 없음"}</span>}
                      <span className="text-sm">사유: {t.reason}</span>
                      {t.reject_reason && <span className="text-sm">거부 사유: {t.reject_reason}</span>}
                      {/* 판매자 귀책도 방식은 옮겨 적히고 금액만 0 이다 — 금액으로 가른다 */}
                      {fee > 0 && <span className="text-sm">{t.fee_policy === "deduct" ? `반품 배송비 ${won(fee)}을 빼고 환불합니다` : `반품 배송비 ${won(fee)}은 따로 받습니다`}</span>}
                      {refund && <span className="text-sm">환불: {refundLabel(refund.status ?? "", refund.done_via ?? null)}</span>}
                      {/* 결과를 모르는 동안은 키 없는 확인(해석 7), 실패·없음이면 결제 문서로 전체 이동 */}
                      {due && paying === "pending" && <Link to={`/exchange/success?return=${t.id}`} className="text-sm underline">차액 결제 다시 확인</Link>}
                      {due && paying !== "pending" && paying !== "approved" && (
                        <Button type="button" className="self-start" onClick={() => window.location.assign(`/pay.html?order=${o.order_no}&exchange=${t.id}`)}>차액 결제하기</Button>
                      )}
                    </li>
                  );
                })}
              </ul>
            </>
          )}
          {refunds.length > 0 && (
            <>
              <h2 className="text-lg font-semibold">취소·환불 내역</h2>
              <ul aria-label="취소·환불 내역" className="divide-y">
                {refunds.map((r) => (
                  <li key={r.id} className="flex flex-col py-2 [overflow-wrap:anywhere]">
                    <span className="font-medium">{REFUND_KIND[r.kind ?? ""] ?? r.kind} · {refundLabel(r.status ?? "", r.done_via ?? null)}</span>
                    <span>{won(r.amount ?? 0)} · 요청 {at(r.created_at)}</span>
                    {(r.items ?? []).length > 0 && (
                      <ul className="text-sm">
                        {(r.items ?? []).map((it, i) => (
                          // 수량 0 줄은 교환 차액 환불의 품목 행이다(Minor 3)
                          <li key={i}>{[it.product_name, it.option_label].filter(Boolean).join(" ")} {it.quantity === 0 ? "교환 차액" : `× ${it.quantity}개`} = {won(it.amount ?? 0)}</li>
                        ))}
                      </ul>
                    )}
                    {r.reason && <span className="text-sm">요청 사유: {r.reason}</span>}
                    {r.reject_reason && <span className="text-sm">거부 사유: {r.reject_reason}</span>}
                  </li>
                ))}
              </ul>
            </>
          )}
          <div className="flex flex-wrap items-center gap-2">
            {status === "delivered" && (
              <ConfirmButton label="구매확정" title="구매를 확정할까요?" description="확정하면 취소·반품을 할 수 없습니다" ask save={confirm} values={null} />
            )}
            {(status === "paid" || status === "preparing") && <CancelOrder orderNo={orderNo} onDone={reread} />}
            {REFUNDABLE.includes(status) && !asking && <Button type="button" variant="outline" onClick={() => setAsking("refund")}>부분 환불 요청</Button>}
            {/* 반품 기간은 서버가 409 로 알린다(스펙 12.3 미룸 3) */}
            {status === "delivered" && !asking && <Button type="button" variant="outline" onClick={() => setAsking("return")}>반품 요청</Button>}
            {status === "delivered" && !asking && <Button type="button" variant="outline" onClick={() => setAsking("exchange")}>교환 요청</Button>}
            <Link to={`/orders/${orderNo}/receipt`} className="underline">주문서 보기</Link>
          </div>
          {status === "delivered" && asking === "exchange" && (
            <ExchangeForm
              order={o}
              onClose={() => setAsking(null)}
              onDone={() => {
                setAsking(null);
                reread();
              }}
            />
          )}
          {REFUNDABLE.includes(status) && (asking === "refund" || asking === "return") && (
            <RefundForm
              order={o}
              kind={asking}
              onClose={() => setAsking(null)}
              onDone={() => {
                setAsking(null);
                reread();
              }}
            />
          )}
        </>
      )}
    </main>
  );
}

/** 주문 취소(P-506). 키는 이 단추가 그려질 때 하나 — 다시 눌러도 같은 키라 같은 건이다(PG-3). 돌려줬다는 말은 이 요청의 결과가 done 일 때만 한다. */
function CancelOrder({ orderNo, onDone }: { orderNo: string; onDone: () => void }) {
  const notice = useNotice();
  const [requestKey] = useState(() => crypto.randomUUID());
  const save = useSave<{ request_key: string }, components["schemas"]["CancelResult"]>({
    send: (body) => api.POST("/api/shop/orders/{orderNo}/cancel", { params: { path: { orderNo } }, body }),
    success: "주문을 취소했습니다",
    onSuccess: (data) => {
      // success 는 고정 글자다 — 같은 알림 칸을 결과에 맞는 문구로 다시 채운다(같은 키의 두 번째 응답은 result 가 없다, 행이 없으면 남은 환불이 없다)
      if (data?.result === "done") notice.show("주문을 취소했고 결제 금액을 돌려드렸습니다");
      else if (data?.refund) notice.show("주문을 취소했습니다. 환불은 처리 중입니다 — 아래 내역에서 확인하세요");
      onDone();
    },
  });
  return (
    <ConfirmButton label="주문 취소" title="주문을 취소할까요?" description="결제한 금액은 결제 수단으로 돌아갑니다" destructive save={save} values={{ request_key: requestKey }} />
  );
}

const FORMS = {
  refund: { name: "부분 환불 요청", legend: "환불할 수량", reason: "사유(선택)", success: "환불을 요청했습니다. 관리자가 확인한 뒤 처리합니다" },
  return: { name: "반품 요청", legend: "반품할 수량", reason: "사유", success: "반품을 요청했습니다. 수거를 확인한 뒤 환불합니다" },
};

/**
 * 부분 환불 요청(P-507)과 반품 요청(P-511 — 3-H1 계획 해석 8). 품목마다 0~남은 수량(수량 − 정산 수량)이고 0개 품목은 싣지 않는다. 금액은 서버가 셈한다(PG-7).
 * 부분 환불: 키는 폼이 열릴 때 하나 — 같은 폼을 다시 보내면 같은 키(같은 건), 닫고 다시 열면 새 키(PG-3).
 * 반품: 키 없음(주문 상태가 두 번째를 409 로 막는다), 사유 필수, 묻는 대화 뒤 보낸다. 그 대화는 422 칸 오류에 닫히지 않아(ConfirmButton)
 * 빈 품목·빈 사유는 묻기 전에 서버와 같은 글자로 칸 옆에 보인다 — 보낼 수 있을 때만 묻는 단추를 그린다.
 */
function RefundForm({ order, kind, onClose, onDone }: { order: MyOrder; kind: "refund" | "return"; onClose: () => void; onDone: () => void }) {
  const [requestKey] = useState(() => crypto.randomUUID());
  const [picked, setPicked] = useState<Record<string, number>>({});
  const [reason, setReason] = useState("");
  const [checked, setChecked] = useState(false);
  const text = FORMS[kind];
  const save = useSave<ReturnInput>({
    send: (body) => {
      const path = { params: { path: { orderNo: order.order_no ?? "" } } };
      return kind === "return"
        ? api.POST("/api/shop/orders/{orderNo}/returns", { ...path, body })
        : api.POST("/api/shop/orders/{orderNo}/refunds", { ...path, body: { request_key: requestKey, ...body } });
    },
    success: text.success,
    onSuccess: onDone,
    focus: (field) => document.getElementById(`refund-${field}`)?.focus(),
  });
  // 반품 폼은 교환한 줄의 원래·교환 옵션 칸을 따로 둔다(3-H3 해석 5). 부분 환불은 칸 하나 — 서버가 교환 단위부터 정한다(SP-4)
  const lines = (order.items ?? []).map((l) => {
    const id = l.id ?? "";
    const x = kind === "return" ? (l.exchanged_left ?? 0) : 0;
    return {
      id,
      x,
      fields: [
        { key: id, name: [l.product_name, l.option_label].filter(Boolean).join(" "), left: (l.quantity ?? 0) - (l.settled_quantity ?? 0) - x },
        ...(x > 0 ? [{ key: `${id}:x`, name: `${[l.product_name, l.exchanged_option_label].filter(Boolean).join(" ")} — 교환받은 옵션`, left: x }] : []),
      ],
    };
  });
  const items = lines.flatMap(({ id, x }) => {
    const swapped = picked[`${id}:x`] ?? 0;
    const quantity = (picked[id] ?? 0) + swapped;
    // 교환한 줄은 교환 칸이 0 이어도 싣는다 — 빼면 서버가 교환 단위부터 정해 고른 원래 옵션이 뒤집힌다(Review Focus 3)
    return quantity === 0 ? [] : [x > 0 ? { order_item_id: id, quantity, exchanged_quantity: swapped } : { order_item_id: id, quantity }];
  });
  const first = kind === "refund" && (order.items ?? []).some((l) => (l.exchanged_left ?? 0) > 0);
  // 서버처럼 앞뒤 공백을 뗀 코드 포인트 수(Refunds.CLOSE_REASON)
  const size = [...reason.trim()].length;
  const missing = { ...(items.length ? {} : { items: "환불할 품목을 고르세요" }), ...(size >= 1 && size <= 500 ? {} : { reason: "사유를 1~500자로 적어 주세요" }) };
  const asks = kind === "return" && Object.keys(missing).length === 0;
  const errors: Record<string, string> = { ...(kind === "return" && checked ? missing : {}), ...save.fieldErrors };
  const notice = diffNotice(order.returns ?? []);
  return (
    <form
      aria-label={text.name}
      noValidate
      className="space-y-3 rounded-md border p-3"
      onSubmit={(e) => {
        e.preventDefault();
        if (kind === "refund") return save.save({ items, reason });
        setChecked(true);
        document.getElementById(`refund-${items.length ? "reason" : "items"}`)?.focus();
      }}
    >
      {/* I-5: 이 요청이 돌려주는 돈에 차액 결제는 들지 않는다(RX-2) */}
      {notice && <p>{notice}</p>}
      {first && <p>교환받은 옵션 수량부터 환불합니다</p>}
      <fieldset id="refund-items" tabIndex={-1} aria-describedby={errors.items ? "refund-items-error" : undefined} className="space-y-2">
        <legend className="font-semibold">{text.legend}</legend>
        {lines.flatMap((l) => l.fields).map((f) =>
          f.left > 0 ? (
            <div key={f.key} className="space-y-1">
              <Label htmlFor={`refund-q-${f.key}`} className="[overflow-wrap:anywhere]">{f.name} (남은 {f.left}개)</Label>
              <Input
                id={`refund-q-${f.key}`}
                type="number"
                inputMode="numeric"
                min={0}
                max={f.left}
                value={picked[f.key] ?? 0}
                onChange={(e) => setPicked({ ...picked, [f.key]: Math.min(Math.max(0, Math.trunc(Number(e.target.value)) || 0), f.left) })}
                className="w-24"
              />
            </div>
          ) : (
            <p key={f.key} className="text-sm [overflow-wrap:anywhere]">{f.name} — 남은 수량이 없습니다</p>
          ),
        )}
        {errors.items && <p id="refund-items-error" className="text-sm text-destructive">{errors.items}</p>}
      </fieldset>
      <div className="space-y-1">
        <Label htmlFor="refund-reason">{text.reason}</Label>
        <Input
          id="refund-reason"
          value={reason}
          onChange={(e) => setReason(e.target.value)}
          aria-invalid={errors.reason ? true : undefined}
          aria-describedby={errors.reason ? "refund-reason-error" : undefined}
        />
        {errors.reason && <p id="refund-reason-error" className="text-sm text-destructive">{errors.reason}</p>}
      </div>
      {/* 칸이 없는 오류(요청 키)도 폼 안에 보인다 */}
      {errors.request_key && <p id="refund-request_key" tabIndex={-1} className="text-sm text-destructive">{errors.request_key}</p>}
      {/* 묻는 단추는 자기 실패 알림을 그린다 — 알림이 둘이 되지 않게 */}
      {!asks && <SaveAlert failure={save.failure} />}
      <div className="flex gap-2">
        {asks ? (
          <ConfirmButton label="반품 요청" title="반품을 요청할까요?" description="수거를 확인한 뒤 환불합니다" ask save={save} values={{ items, reason }} />
        ) : (
          <Button type="submit" aria-disabled={save.pending || undefined}>{save.pending ? "처리 중…" : kind === "return" ? "반품 요청" : "환불 요청"}</Button>
        )}
        <Button type="button" variant="outline" onClick={onClose}>닫기</Button>
      </div>
    </form>
  );
}
