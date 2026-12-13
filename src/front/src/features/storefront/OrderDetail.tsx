import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useParams } from "react-router";
import { api } from "@/shared/api/client";
import { LoadError } from "@/shared/api/load";
import { useSave } from "@/shared/api/useSave";
import { linkHref } from "@/shared/lib/linkHref";
import { orderStatusLabel } from "@/shared/lib/orderStatus";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { won } from "@/shared/lib/won";
import { ConfirmButton } from "@/shared/ui/confirm";

const DL = "grid grid-cols-[auto_minmax(0,1fr)] gap-x-4 gap-y-1 [&_dd]:[overflow-wrap:anywhere]";

/**
 * /orders/:orderNo — 주문 상세(P-502, 배송 칸 P-505, 구매확정 P-510 — 3-F 5절). 볼 수 있는지는 서버가 정한다(회원 본인·grant). 비회원 주문은 서버가 가린 값을 그대로 그린다.
 * 배송 조회 주소는 서버가 만든 것이고 linkHref 를 한 번 더 지날 때만 새 창 링크다. 「구매확정」은 배송완료일 때만, 확인 뒤 보낸다. 404 면 비회원 조회로 안내한다.
 */
export function OrderDetail() {
  const { orderNo = "" } = useParams();
  const queries = useQueryClient();
  const key = ["shop", "order", orderNo];
  const order = useQuery({
    queryKey: key,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/shop/orders/{orderNo}", { params: { path: { orderNo } } });
      if (response.status === 404) return null;
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const confirm = useSave({
    send: () => api.POST("/api/shop/orders/{orderNo}/confirm", { params: { path: { orderNo } } }),
    success: "구매를 확정했습니다",
    onSuccess: () => void queries.invalidateQueries({ queryKey: key }),
  });
  const heading = useFocusOnMount<HTMLHeadingElement>(order.data === null);
  const o = order.data;
  if (o === null) {
    return (
      <main className="mx-auto max-w-3xl p-6">
        <h1 ref={heading} tabIndex={-1} className="text-2xl font-semibold outline-none">찾을 수 없습니다</h1>
        <p className="mt-2">없는 주문이거나 이 브라우저에서 볼 수 없는 주문입니다. 비회원 주문은 주문번호와 연락처로 찾습니다.</p>
        <Link to="/orders/guest" className="mt-2 inline-block underline">비회원 주문 조회</Link>
      </main>
    );
  }
  const shipments = o?.shipments ?? [];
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
            <dt>상태</dt><dd>{orderStatusLabel(o.status ?? "")}</dd>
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
                      <span>{s.carrier_name}</span>
                      <span className="break-all">{s.tracking_no}</span>
                      {href && <a href={href} target="_blank" rel="noopener noreferrer" className="underline">배송 조회</a>}
                    </li>
                  );
                })}
              </ul>
            </>
          )}
          {o.status === "delivered" && (
            <ConfirmButton label="구매확정" title="구매를 확정할까요?" description="확정하면 취소·반품을 할 수 없습니다" ask save={confirm} values={null} />
          )}
        </>
      )}
    </main>
  );
}
