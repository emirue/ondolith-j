import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { Link, useParams } from "react-router";
import { useMe } from "@/features/auth/useMe";
import { useSite } from "@/features/home/useSite";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave, type Save } from "@/shared/api/useSave";
import { orderStatusLabel } from "@/shared/lib/orderStatus";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { won } from "@/shared/lib/won";
import { Button } from "@/shared/ui/button";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

type Order = components["schemas"]["AdminOrder"];
type Transition = components["schemas"]["TransitionInput"];
type Shipment = components["schemas"]["ShipmentInput"];

const DL = "grid grid-cols-[auto_minmax(0,1fr)] gap-x-4 gap-y-1 [&_dd]:[overflow-wrap:anywhere]";
const at = (v?: string | null) => (v ? new Date(v).toLocaleString() : "");

/**
 * /admin/shop/orders/:orderNo — 주문 상세(A-505)와 단추(3-F 2.4): 결제완료 「배송 준비로」, 배송준비 송장 칸 + 「발송 처리」, 배송중 송장 칸 + 「송장 고치기」·「배송 완료로」.
 * 단추·칸은 shop 이고 order.update 가 있을 때만(cms + 주문 있음은 읽기만 — 서버에 그 경로가 없다). 막는 것은 서버다. 보내는 from 은 화면이 본 상태다.
 * 409(다른 관리자가 먼저 바꿈)면 상세를 다시 읽는다 — 상태가 바뀌어 단추가 사라져도 문구는 쪽에 남는다(Review Focus 4).
 */
export function OrderPage() {
  const { orderNo = "" } = useParams();
  const queries = useQueryClient();
  const can = useMe().data?.can;
  const shop = useSite().data?.type === "shop";
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const key = ["admin", "shop", "order", orderNo];
  const order = useQuery({
    queryKey: key,
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 값이 응답 전에 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/shop/orders/{orderNo}", { params: { path: { orderNo } } });
      if (response.status === 404) return null;
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const reread = () => {
    void queries.invalidateQueries({ queryKey: key });
    void queries.invalidateQueries({ queryKey: ["admin", "shop", "orders"] });
  };
  const rereadOnConflict = async <T extends { response: Response }>(sent: Promise<T>) => {
    const r = await sent;
    if (r.response.status === 409) reread();
    return r;
  };
  const path = { params: { path: { orderNo } } };
  // 앞 동작의 실패 문구는 다른 동작이 성공하면 지운다 — 새로 그려진 단추에 낡은 409 가 붙지 않게
  const move: Save<Transition> = useSave({
    send: (body: Transition) => rereadOnConflict(api.POST("/api/admin/shop/orders/{orderNo}/transition", { ...path, body })),
    success: "주문 상태를 바꿨습니다",
    onSuccess: () => {
      ship.reset();
      reread();
    },
  });
  const ship: Save<Shipment> = useSave({
    send: (body: Shipment) => rereadOnConflict(api.POST("/api/admin/shop/orders/{orderNo}/shipment", { ...path, body })),
    success: "송장을 저장했습니다",
    onSuccess: () => {
      move.reset();
      reread();
    },
    focus: (field) => document.getElementById(`order-${field}`)?.focus(),
  });

  const o = order.data;
  const actions = shop && can?.["order.update"] === true && o ? o.status : null;
  const moveShown = actions === "paid" || actions === "in_transit";
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">주문 상세</h2>
      {order.isError && <LoadFailure error={order.error} failed="주문을 불러오지 못했습니다" />}
      {o === null && <p>주문을 찾을 수 없습니다</p>}
      {/* 단추가 사라진 뒤에도 앞 실패를 보인다. 단추가 있으면 단추가 그린다(ConfirmButton) */}
      {!moveShown && <SaveAlert failure={move.failure} />}
      <SaveAlert failure={ship.failure} />
      {o && (
        <div className="space-y-4">
          <OrderView order={o} />
          {actions === "paid" && (
            <div className="space-y-2">
              <p>발송 전에 결제 목록에서 차이가 없는지 확인하세요</p>
              {can?.["payment.view"] === true && <Link to="/admin/shop/payments" className="underline">결제 목록</Link>}
              <ConfirmButton label="배송 준비로" title="배송 준비로 바꿀까요?" ask save={move} values={{ from: "paid", to: "preparing" }} />
            </div>
          )}
          {(actions === "preparing" || actions === "in_transit") && <ShipmentForm key={actions} order={o} save={ship} />}
          {actions === "in_transit" && (
            <ConfirmButton label="배송 완료로" title="배송 완료로 바꿀까요?" ask save={move} values={{ from: "in_transit", to: "delivered" }} />
          )}
        </div>
      )}
    </>
  );
}

/** 읽기 칸 전부(원값 — 가리지 않는다). 결제 키는 앞 네 글자만(서버도 그것만 준다), PG 원문은 없다(PF-20). */
function OrderView({ order: o }: { order: Order }) {
  return (
    <>
      <dl className={DL}>
        <dt>주문번호</dt><dd>{o.order_no}</dd>
        <dt>상태</dt><dd>{orderStatusLabel(o.status ?? "")}</dd>
        <dt>주문 시각</dt><dd>{at(o.created_at)}</dd>
        <dt>바뀐 시각</dt><dd>{at(o.updated_at)}</dd>
        {o.delivered_at && <><dt>배송 완료 시각</dt><dd>{at(o.delivered_at)}</dd></>}
        <dt>회원</dt><dd>{o.member ? "회원" : "비회원"}</dd>
        <dt>상품 합계</dt><dd>{won(o.subtotal_amount ?? 0)}</dd>
        {(o.discount_amount ?? 0) > 0 && <><dt>할인</dt><dd>-{won(o.discount_amount ?? 0)}</dd></>}
        <dt>배송비</dt><dd>{won(o.shipping_fee ?? 0)}</dd>
        <dt>결제 금액</dt><dd>{won(o.total_amount ?? 0)}</dd>
        <dt>주문자 이메일</dt><dd>{o.orderer_email}</dd>
        <dt>주문자 전화</dt><dd>{o.orderer_phone}</dd>
        <dt>받는 사람</dt><dd>{o.receiver_name}</dd>
        <dt>받는 사람 전화</dt><dd>{o.receiver_phone}</dd>
        <dt>우편번호</dt><dd>{o.postcode}</dd>
        <dt>주소</dt><dd>{[o.address1, o.address2].filter(Boolean).join(" ")}</dd>
        {o.delivery_memo && <><dt>배송 메모</dt><dd>{o.delivery_memo}</dd></>}
      </dl>
      <h3 className="font-semibold">상품</h3>
      <ul aria-label="상품" className="divide-y">
        {(o.items ?? []).map((l, i) => (
          <li key={i} className="flex flex-col py-1 [overflow-wrap:anywhere]">
            <span>{l.product_name}</span>
            {l.option_label && <span className="text-sm">{l.option_label}</span>}
            <span>{won(l.unit_price ?? 0)} × {l.quantity}개 = {won(l.line_amount ?? 0)}</span>
          </li>
        ))}
      </ul>
      <h3 className="font-semibold">결제</h3>
      <div tabIndex={0} role="region" aria-label="결제 표" className="overflow-x-auto">
        <table aria-label="결제" className="w-full text-left text-sm">
          <thead>
            <tr>{["종류", "상태", "금액", "결제 키", "승인 시각", "생성 시각"].map((h) => <th key={h} scope="col">{h}</th>)}</tr>
          </thead>
          <tbody>
            {(o.payments ?? []).map((p, i) => (
              <tr key={i}>
                <td>{p.kind}</td>
                <td>{p.status}</td>
                <td>{won(p.amount ?? 0)}</td>
                <td>{p.key_head}…</td>
                <td>{at(p.approved_at)}</td>
                <td>{at(p.created_at)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {(o.shipments ?? []).length > 0 && (
        <>
          <h3 className="font-semibold">송장</h3>
          <ul aria-label="송장" className="divide-y">
            {(o.shipments ?? []).map((s, i) => (
              <li key={i} className="flex flex-wrap gap-x-3 py-1">
                <span>{s.carrier_name}</span>
                <span className="break-all">{s.tracking_no}</span>
                <span className="text-sm">발송 {at(s.shipped_at)}</span>
              </li>
            ))}
          </ul>
        </>
      )}
    </>
  );
}

/** A-510 송장 칸. 배송준비면 빈 칸과 「발송 처리」(첫 입력), 배송중이면 지금 송장과 「송장 고치기」. 택배사 선택지는 응답의 carriers 그대로다(화면이 목록을 두지 않는다). */
function ShipmentForm({ order, save }: { order: Order; save: Save<Shipment> }) {
  const first = order.status === "preparing";
  const now = first ? undefined : order.shipments?.[0];
  const [carrier, setCarrier] = useState(now?.carrier ?? "");
  const [trackingNo, setTrackingNo] = useState(now?.tracking_no ?? "");
  const errors = save.fieldErrors;
  const described = (field: string) => ({
    "aria-invalid": errors[field] ? true : undefined,
    "aria-describedby": errors[field] ? `order-${field}-error` : undefined,
  });
  const errorLine = (field: string) => errors[field] && <p id={`order-${field}-error`} className="text-sm text-destructive">{errors[field]}</p>;
  return (
    <form
      noValidate
      className="flex flex-wrap items-end gap-2"
      onSubmit={(e) => {
        e.preventDefault();
        save.save({ from: order.status, carrier, tracking_no: trackingNo });
      }}
    >
      <div className="space-y-1">
        <Label htmlFor="order-carrier">택배사</Label>
        <select
          id="order-carrier"
          value={carrier}
          onChange={(e) => setCarrier(e.target.value)}
          className="h-8 rounded-lg border border-input bg-transparent px-2.5 text-base md:text-sm"
          {...described("carrier")}
        >
          <option value="">고르세요</option>
          {(order.carriers ?? []).map((c) => <option key={c.code} value={c.code}>{c.name}</option>)}
        </select>
        {errorLine("carrier")}
      </div>
      <div className="min-w-0 space-y-1">
        <Label htmlFor="order-tracking_no">송장번호</Label>
        <Input id="order-tracking_no" value={trackingNo} onChange={(e) => setTrackingNo(e.target.value)} autoComplete="off" {...described("tracking_no")} />
        {errorLine("tracking_no")}
      </div>
      <Button type="submit" aria-disabled={save.pending || undefined}>{save.pending ? "처리 중…" : first ? "발송 처리" : "송장 고치기"}</Button>
    </form>
  );
}
