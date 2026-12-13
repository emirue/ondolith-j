import { Fragment } from "react";
import { useParams } from "react-router";
import { useSite } from "@/features/home/useSite";
import { BUSINESS } from "@/shared/lib/business";
import { REFUND_KIND, refundLabel } from "@/shared/lib/orderStatus";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { won } from "@/shared/lib/won";
import { Button } from "@/shared/ui/button";
import { at, DL, OrderNotFound, useMyOrder } from "./OrderDetail";

/**
 * /orders/:orderNo/receipt — 주문서(P-509, PG-25). 새 API 없이 P-502 응답(주문 때의 스냅샷 — FR-612)과 /api/site 사업자 정보로 그린다. 비회원은 서버가 가린 값 그대로다.
 * 실 결제액 = 결제 금액 − 환불 완료(done) 합 — 처리 중인 환불은 빼지 않는다. 인쇄 단추는 인쇄할 때 숨는다(Tailwind print: — CSP 가 인라인 스타일 속성을 막는다).
 * ponytail: 사이트 머리글·바닥글은 인쇄에도 남는다. 인쇄물에서 빼 달라는 요청이 오면 PublicShell 에 print:hidden 을 더한다.
 */
export function Receipt() {
  const { orderNo = "" } = useParams();
  const order = useMyOrder(orderNo);
  const business = useSite().data?.business;
  const heading = useFocusOnMount<HTMLHeadingElement>(order.data === null);
  const o = order.data;
  if (o === null) return <OrderNotFound heading={heading} />;
  const done = (o?.refunds ?? []).filter((r) => r.status === "done");
  const refunded = done.reduce((sum, r) => sum + (r.amount ?? 0), 0);
  return (
    <main className="mx-auto max-w-3xl space-y-4 p-6">
      <h1 ref={heading} tabIndex={-1} className="text-2xl font-semibold outline-none">주문서</h1>
      {order.isError && <p role="alert">주문을 불러오지 못했습니다</p>}
      {o && (
        <>
          <p className="text-sm">이 주문서는 법정 영수증이 아닙니다 — 카드 영수증은 결제사에서 받으세요</p>
          <section aria-label="판매자">
            <dl className={DL}>
              {BUSINESS.filter((f) => business?.[f.key]).map((f) => (
                <Fragment key={f.key}>
                  <dt>{f.label}</dt>
                  <dd>{business?.[f.key]}</dd>
                </Fragment>
              ))}
            </dl>
          </section>
          <dl className={DL}>
            <dt>주문번호</dt><dd>{o.order_no}</dd>
            <dt>주문 시각</dt><dd>{at(o.created_at)}</dd>
          </dl>
          <h2 className="text-lg font-semibold">상품</h2>
          <ul aria-label="상품" className="divide-y">
            {(o.items ?? []).map((l, i) => (
              <li key={i} className="flex flex-col py-2 [overflow-wrap:anywhere]">
                <span>{[l.product_name, l.option_label].filter(Boolean).join(" ")}</span>
                <span>{won(l.unit_price ?? 0)} × {l.quantity}개 = {won(l.line_amount ?? 0)}</span>
              </li>
            ))}
          </ul>
          <section aria-label="금액">
            <dl className={DL}>
              <dt>상품 합계</dt><dd>{won(o.subtotal_amount ?? 0)}</dd>
              <dt>할인</dt><dd>-{won(o.discount_amount ?? 0)}</dd>
              <dt>배송비</dt><dd>{won(o.shipping_fee ?? 0)}</dd>
              <dt>결제 금액</dt><dd>{won(o.total_amount ?? 0)}</dd>
              {done.length > 0 && <><dt>환불 완료 합계</dt><dd>-{won(refunded)}</dd></>}
              <dt>실 결제액</dt><dd className="font-semibold">{won((o.total_amount ?? 0) - refunded)}</dd>
            </dl>
          </section>
          {done.length > 0 && (
            <>
              <h2 className="text-lg font-semibold">환불 완료</h2>
              <ul aria-label="환불 완료" className="divide-y">
                {done.map((r) => (
                  <li key={r.id} className="flex flex-col py-2">
                    <span>{REFUND_KIND[r.kind ?? ""] ?? r.kind} · {refundLabel(r.status ?? "", r.done_via ?? null)}</span>
                    <span>{won(r.amount ?? 0)} · {at(r.done_at)}</span>
                  </li>
                ))}
              </ul>
            </>
          )}
          <Button type="button" className="print:hidden" onClick={() => window.print()}>인쇄</Button>
        </>
      )}
    </main>
  );
}
