import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { Link, useParams } from "react-router";
import { useMe } from "@/features/auth/useMe";
import { useSite } from "@/features/home/useSite";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave, type Save } from "@/shared/api/useSave";
import { exchangeLabel, orderStatusLabel, REFUND_KIND, refundLabel, RETURN_STATUS, returnItemLines } from "@/shared/lib/orderStatus";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { difference, diffNotice, won } from "@/shared/lib/won";
import { Button } from "@/shared/ui/button";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";
import { useNotice } from "@/shared/ui/notice";
import { ExchangeActions } from "./ExchangeActions";
import { RETURN_FEE_POLICY } from "./PolicyPage";

type Order = components["schemas"]["AdminOrder"];
type Return = components["schemas"]["ReturnView"];
type Transition = components["schemas"]["TransitionInput"];
type Shipment = components["schemas"]["ShipmentInput"];
type Refund = components["schemas"]["AdminRefundView"];
type RefundResult = components["schemas"]["RefundResult"];
type ResolveInput = components["schemas"]["ResolveInput"];
export type Settled = <T extends { response: Response }>(sent: Promise<T>) => Promise<T>;

const DL = "grid grid-cols-[auto_minmax(0,1fr)] gap-x-4 gap-y-1 [&_dd]:[overflow-wrap:anywhere]";
const at = (v?: string | null) => (v ? new Date(v).toLocaleString() : "");

/** 환불을 받는 상태(PG-11). 배송 전·취소된 주문은 취소 경로라 order.cancel 도 본다(PG-14). */
const REFUNDABLE = ["paid", "preparing", "in_transit", "delivered"];
const CANCEL_PATH = ["paid", "preparing", "cancelled"];
/** 반품이 열린 주문 — 장부가 얼어 어느 환불도 거부하지 않는다(3-H1 PH-11, 검토 I-4). */
const RETURNING = ["return_requested", "return_collected"];
const FAULT: Record<string, string> = { buyer: "구매자", seller: "판매자" };

/** 환불 결과 낱말 → 문구(3-G 계획 해석 7). busy·changed·disabled·record_failed 는 서버 409·503·500 의 detail 도 같은 글자다. */
const RESULT: Record<string, string> = {
  done: "환불했습니다",
  sent: "결제사 응답을 받지 못했습니다 — 잠시 뒤 「다시 확인」을 누르세요",
  requeued: "결제사에 적용되지 않았음을 확인했습니다 — 「실행」으로 다시 보내세요",
  mismatch: "결제사 취소 금액이 기록과 다릅니다 — 상점관리자에서 확인한 뒤 「결제사에서 확인함」으로 닫으세요",
  virtual_account: "가상계좌 결제는 상점관리자에서 환불한 뒤 다시 실행하세요",
  disabled: "결제 설정을 확인하세요",
  lookup_failed: "결제사 조회에 실패했습니다 — 잠시 뒤 다시 시도하세요",
  busy: "다른 환불을 보내고 있습니다",
  changed: "환불 상태가 이미 바뀌었습니다. 새로 고친 뒤 다시 확인하세요",
  record_failed: "결제사 결과를 기록하지 못했습니다 — 「다시 확인」을 누르세요",
};
export const resultText = (result?: string | null, code?: string | null) =>
  result === "declined" ? `결제사가 거절했습니다${code ? `(${code})` : ""} — 1시간 뒤 「다시 확인」에서 새로 보낼 수 있습니다` : (RESULT[result ?? ""] ?? result ?? "");

/**
 * /admin/shop/orders/:orderNo — 주문 상세(A-505)와 단추(3-F 2.4): 결제완료 「배송 준비로」, 배송준비 송장 칸 + 「발송 처리」, 배송중 송장 칸 + 「송장 고치기」·「배송 완료로」,
 * 교환발송 교환 송장 칸 + 「교환 송장 넣기」(고칠 때 「송장 고치기」)·「배송 완료로」(3-H2 5절).
 * 단추·칸은 shop 이고 order.update 가 있을 때만(cms + 주문 있음은 읽기만 — 서버에 그 경로가 없다). 막는 것은 서버다. 보내는 from 은 화면이 본 상태다.
 * 409(다른 관리자가 먼저 바꿈)면 상세를 다시 읽는다 — 상태가 바뀌어 단추가 사라져도 문구는 쪽에 남는다(Review Focus 4).
 * 「취소·환불」 구역(3-G 6절): 전체 취소는 order.cancel, 환불 접수·행 동작은 order.refund(배송 전·취소 주문은 order.cancel 도 — PG-14), 둘 다 shop 일 때만.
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
  // 환불·취소 동작은 응답마다 다시 읽는다 — 409(다른 쪽이 먼저)·500(기록 실패 — 취소·접수는 이미 커밋됨) 뒤에도 단추가 실제 상태를 따른다.
  // 503(결제 설정 없음)·500 의 detail 은 서버 고정 글자(해석 7)다. useSave 는 4xx 만 detail 을 보이므로 409 꼴로 넘긴다
  const settled: Settled = async (sent) => {
    const r = await sent;
    reread();
    return r.response.status >= 500 ? { ...r, response: new Response(null, { status: 409 }) } : r;
  };
  const notice = useNotice();
  const [cancelKey] = useState(() => crypto.randomUUID());
  const [accepting, setAccepting] = useState(false);
  const cancel = useSave<{ request_key: string }, components["schemas"]["CancelResult"]>({
    send: (body) => settled(api.POST("/api/admin/shop/orders/{orderNo}/cancel", { ...path, body })),
    success: "주문을 취소했습니다",
    onSuccess: (data) => {
      // success 는 고정 글자다 — 커밋 뒤의 PG 결과를 같은 알림 칸에 덧붙인다(같은 키의 두 번째 응답은 result 가 없다)
      if (data?.result) notice.show(`주문을 취소했습니다 — ${resultText(data.result)}`);
    },
  });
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
  const moveShown = actions === "paid" || actions === "in_transit" || actions === "exchange_shipped";
  const status = o?.status ?? "";
  const canCancel = shop && can?.["order.cancel"] === true;
  const canRefund = shop && can?.["order.refund"] === true && (!CANCEL_PATH.includes(status) || canCancel);
  const cancelShown = canCancel && (status === "paid" || status === "preparing");
  const canReturn = shop && can?.["order.return"] === true;
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">주문 상세</h2>
      {order.isError && <LoadFailure error={order.error} failed="주문을 불러오지 못했습니다" />}
      {o === null && <p>주문을 찾을 수 없습니다</p>}
      {/* 단추가 사라진 뒤에도 앞 실패를 보인다. 단추가 있으면 단추가 그린다(ConfirmButton) */}
      {!moveShown && <SaveAlert failure={move.failure} />}
      <SaveAlert failure={ship.failure} />
      {!cancelShown && <SaveAlert failure={cancel.failure} />}
      {o && (
        <div className="space-y-4">
          {/* 피킹은 shop·order.update 이고 결제 완료·배송 준비일 때(3-I 해석 7) */}
          {(actions === "paid" || actions === "preparing") && <p><Link to={`/admin/shop/orders/${orderNo}/pick`} className="underline">피킹 대조</Link></p>}
          <OrderView order={o} />
          {actions === "paid" && (
            <div className="space-y-2">
              <p>발송 전에 결제 목록에서 차이가 없는지 확인하세요</p>
              {can?.["payment.view"] === true && <Link to="/admin/shop/payments" className="underline">결제 목록</Link>}
              <ConfirmButton label="배송 준비로" title="배송 준비로 바꿀까요?" ask save={move} values={{ from: "paid", to: "preparing" }} />
            </div>
          )}
          {(actions === "preparing" || actions === "in_transit" || actions === "exchange_shipped") && <ShipmentForm key={actions} order={o} save={ship} />}
          {(actions === "in_transit" || actions === "exchange_shipped") && (
            <ConfirmButton label="배송 완료로" title="배송 완료로 바꿀까요?" ask save={move} values={{ from: actions, to: "delivered" }} />
          )}
          <ReturnSection order={o} actions={canReturn} refundable={can?.["order.refund"] === true} settled={settled} />
          <section aria-label="취소·환불" className="space-y-2">
            <h3 className="font-semibold">취소·환불</h3>
            {/* 배송 전은 환불만으로 닫히지 않는다 — 배송비가 남는다(PG-15, R-3) */}
            {shop && (status === "paid" || status === "preparing") && (o.items ?? []).every((l) => (l.settled_quantity ?? 0) >= (l.quantity ?? 0)) && (
              <p>남은 품목 없음 — 전체 취소로 배송비를 돌려주고 닫으세요</p>
            )}
            <RefundTable order={o} actions={canRefund} settled={settled} />
            <div className="flex flex-wrap gap-2">
              {cancelShown && (
                <ConfirmButton
                  label="전체 취소"
                  title="주문 전체를 취소할까요?"
                  description="재고를 모두 되돌리고 남은 결제 금액을 결제사로 돌려줍니다"
                  destructive
                  save={cancel}
                  values={{ request_key: cancelKey }}
                />
              )}
              {canRefund && REFUNDABLE.includes(status) && !accepting && <Button type="button" variant="outline" onClick={() => setAccepting(true)}>환불 접수</Button>}
            </div>
            {accepting && <AcceptRefund order={o} settled={settled} onClose={() => setAccepting(false)} />}
          </section>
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
            <span className="text-sm">환불 {l.settled_quantity ?? 0} · 남은 {(l.quantity ?? 0) - (l.settled_quantity ?? 0)}</span>
          </li>
        ))}
      </ul>
      {/* 입고 화면은 3-I(원문 50:247) */}
      <p className="text-sm">환불된 수량의 재고는 자동으로 돌아가지 않습니다 — 주문이 취소되면 전부 돌아갑니다</p>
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

/**
 * A-510 송장 칸. 배송준비면 빈 칸과 「발송 처리」(첫 입력), 배송중이면 지금 송장과 「송장 고치기」, 교환발송이면 교환 송장(없으면 빈 칸과 「교환 송장 넣기」).
 * 택배사 선택지는 응답의 carriers 그대로다(화면이 목록을 두지 않는다).
 * 「발송 처리」만 묻는다 — 배송준비 → 배송중으로 상태를 옮긴다(FR-725 「주문 상태 변경」, 6-A). 송장 고치기·교환 송장 넣기는 상태를 옮기지 않아 묻지 않는다.
 * 단추가 묻는 단추라 칸에서 Enter 로 보내지 않는다.
 */
function ShipmentForm({ order, save }: { order: Order; save: Save<Shipment> }) {
  const first = order.status === "preparing";
  const swap = order.status === "exchange_shipped";
  // 교환발송이면 열린(수거한) 교환 행의 송장만 — 앞서 마친 교환의 송장을 집지 않는다(3-H2a 최종 검토 I-1). 그 밖은 kind 가 exchange 가 아닌 최초 송장
  const open = swap ? order.returns?.find((r) => r.kind === "exchange" && r.status === "collected")?.id : undefined;
  const now = first ? undefined : order.shipments?.find((s) => (swap ? open != null && s.return_id === open : s.kind !== "exchange"));
  const [carrier, setCarrier] = useState(now?.carrier ?? "");
  const [trackingNo, setTrackingNo] = useState(now?.tracking_no ?? "");
  const errors = save.fieldErrors;
  const described = (field: string) => ({
    "aria-invalid": errors[field] ? true : undefined,
    "aria-describedby": errors[field] ? `order-${field}-error` : undefined,
  });
  const errorLine = (field: string) => errors[field] && <p id={`order-${field}-error`} className="text-sm text-destructive">{errors[field]}</p>;
  return (
    <form noValidate className="flex flex-wrap items-end gap-2" onSubmit={(e) => e.preventDefault()}>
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
      <ConfirmButton
        label={first ? "발송 처리" : swap && !now ? "교환 송장 넣기" : "송장 고치기"}
        title={first ? "발송 처리할까요?" : "송장을 저장할까요?"}
        description={first ? "주문이 배송중으로 바뀝니다" : undefined}
        ask={first}
        save={save}
        values={{ from: order.status, carrier, tracking_no: trackingNo }}
      />
    </form>
  );
}

/** 반품 배송비 한 줄 — 금액이 0 이면(판매자 귀책도 방식은 옮겨 적힌다) 「없음」. */
const feeText = (policy?: string | null, amount?: number | null) => ((amount ?? 0) > 0 ? `${won(amount ?? 0)}(${RETURN_FEE_POLICY[policy ?? ""] ?? policy})` : "없음");

/**
 * 「반품·교환」 구역(A-511 을 A-505 에 흡수 — 3-H1 5절, PH-17, 3-H2 5절). 반품 행: 상태·품목·사유·거부 사유·귀책과 배송비 스냅샷·collected 의 환불 예정액(정산과 같은 함수 — 검토 I-2).
 * 교환 행: 교환 상태(수거 뒤는 주문 상태로 나눔)·「옛 옵션 → 새 옵션」·차액·사유·거부 사유.
 * 동작은 order.return 이고 shop 일 때만(「환불 확정」·음수 차액 「교환 완료」·「차액 직접 받음」은 order.refund 도). 막는 것은 서버다.
 * I-5(RX-2): 승인된 차액 결제가 있으면 환불 예정액 옆에 「차액 결제 n원은 앱이 환불하지 않습니다」.
 */
function ReturnSection({ order, actions, refundable, settled }: { order: Order; actions: boolean; refundable: boolean; settled: Settled }) {
  const returns = order.returns ?? [];
  if (returns.length === 0) return null;
  const unrefunded = diffNotice(returns);
  return (
    <section aria-label="반품·교환" className="space-y-2">
      <h3 className="font-semibold">반품·교환</h3>
      <ul aria-label="반품 건" className="divide-y">
        {returns.map((t) => {
          // 교환 갈래는 kind 로만 가른다 — 칸이 없으면 3-H1 반품 그대로(3-H2a 계획 해석 8)
          const swap = t.kind === "exchange";
          return (
            <li key={t.id} className="flex flex-col gap-1 py-2 [overflow-wrap:anywhere]">
              <span className="font-medium">{swap ? exchangeLabel(t.status ?? "", order.status ?? "") : (RETURN_STATUS[t.status ?? ""] ?? t.status)} · 요청 {at(t.created_at)}</span>
              <ul className="text-sm">
                {(t.items ?? []).flatMap((it, i) =>
                  swap ? (
                    <li key={i}>{[it.product_name, `${it.option_label} → ${t.new_option_label}`].filter(Boolean).join(" ")} × {it.quantity}개</li>
                  ) : (
                    returnItemLines(it).map((text, j) => <li key={`${i}-${j}`}>{text}</li>)
                  ),
                )}
              </ul>
              {/* 수거 확인 전 실물 대조(3-H3 8절 2) — 동작 구역 밖이라 order.return 이 없어도 본다 */}
              {!swap && t.status === "requested" && (t.items ?? []).some((it) => it.exchanged_option_label) && (
                <span className="text-sm">부분 환불은 교환받은 옵션 수량부터 셈합니다. 교환품이 「원래 옵션」으로 적혀 올 수 있으니 그것만으로 거부하지 마세요</span>
              )}
              {swap && <span className="text-sm">{t.price_difference ? `차액 ${difference(t.price_difference)}` : "차액 없음"}</span>}
              <span className="text-sm">사유: {t.reason}</span>
              {t.reject_reason && <span className="text-sm">거부 사유: {t.reject_reason}</span>}
              {t.fault && <span className="text-sm">귀책: {FAULT[t.fault] ?? t.fault} · 반품 배송비 {feeText(t.fee_policy, t.fee_amount)}</span>}
              {t.refund_amount != null && <span className="text-sm">환불 예정 {won(t.refund_amount)}{unrefunded && ` · ${unrefunded}`}</span>}
              {actions &&
                (swap ? (
                  <ExchangeActions orderNo={order.order_no ?? ""} ret={t} orderStatus={order.status ?? ""} refundable={refundable} settled={settled} />
                ) : (
                  <ReturnActions orderNo={order.order_no ?? ""} fee={order.return_fee} ret={t} refundable={refundable} settled={settled} />
                ))}
            </li>
          );
        })}
      </ul>
    </section>
  );
}

/**
 * 반품 한 건의 동작. 단추마다 useSave 하나(ConfirmButton). 응답마다 상세를 다시 읽는다(settled — 5xx 도 서버 글자로).
 * 수거 확인은 귀책을 고른 뒤에만 단추가 생기고, 확인 대화가 고른 귀책과 옮겨 적힐 배송비(A-512 의 지금 값, 판매자면 0)를 보인다(검토 I-3).
 * 거부는 묻는다(FR-725, 6-A) — 묻는 대화가 칸 오류 422 에 닫혀 사유 칸으로 간다(3-G R-T7-4 를 뒤집음). 환불 확정은 묻는 대화·재인증 대화에 환불 예정액을 보인다(검토 I-2).
 * 다시 읽어 단추가 사라져도 그 실패 문구는 남긴다.
 */
function ReturnActions({ orderNo, fee, ret: t, refundable, settled }: { orderNo: string; fee?: components["schemas"]["ReturnFee"]; ret: Return; refundable: boolean; settled: Settled }) {
  const notice = useNotice();
  const [fault, setFault] = useState("");
  const [reason, setReason] = useState("");
  const path = { params: { path: { orderNo, returnId: t.id ?? "" } } };
  const id = `return-${t.id}`;
  const collect = useSave<{ fault: string }>({
    send: (body) => settled(api.POST("/api/admin/shop/orders/{orderNo}/returns/{returnId}/collect", { ...path, body })),
    success: "수거를 확인했습니다",
  });
  const reject = useSave<{ reason: string }>({
    send: (body) => settled(api.POST("/api/admin/shop/orders/{orderNo}/returns/{returnId}/reject", { ...path, body })),
    success: "반품을 거부했습니다",
    focus: () => document.getElementById(`${id}-reason`)?.focus(),
  });
  const settle = useSave<null, components["schemas"]["ReturnSettled"]>({
    send: () => settled(api.POST("/api/admin/shop/orders/{orderNo}/returns/{returnId}/settle", path)),
    success: "환불을 확정했습니다",
    onSuccess: (data) => {
      if (data?.refund?.result) notice.show(`환불을 확정했습니다 — ${resultText(data.refund.result)}`);
    },
  });
  const requested = t.status === "requested";
  const buttons: [Save<never>, boolean][] = [
    [collect, requested && fault !== ""],
    [reject, requested],
    [settle, t.status === "collected" && refundable],
  ];
  const [showCollect, showReject, showSettle] = buttons.map(([, shown]) => shown);
  const amount = fault === "buyer" ? (fee?.amount ?? 0) : 0;
  const feeLine = amount > 0 ? `반품 배송비 ${won(amount)}${fee?.policy === "deduct" ? "을 환불에서 뺍니다" : "은 따로 받습니다"}` : "반품 배송비 없음";
  const error = reject.fieldErrors.reason;
  const described = error ? `${id}-reason-error` : undefined;
  return (
    <div className="flex flex-col gap-2">
      {requested && (
        <div className="flex flex-wrap items-end gap-2">
          <div className="space-y-1">
            <Label htmlFor={`${id}-fault`}>귀책</Label>
            <select id={`${id}-fault`} value={fault} onChange={(e) => setFault(e.target.value)} className="block h-8 rounded-lg border border-input bg-transparent px-2.5 text-base md:text-sm">
              <option value="">고르세요</option>
              {Object.entries(FAULT).map(([value, text]) => <option key={value} value={value}>{text}</option>)}
            </select>
          </div>
          {showCollect && <ConfirmButton label="수거 확인" title="수거를 확인할까요?" description={`귀책: ${FAULT[fault]} — ${feeLine}`} ask save={collect} values={{ fault }} />}
        </div>
      )}
      {showReject && (
        <div className="flex flex-wrap items-end gap-2">
          <div className="min-w-0 space-y-1">
            <Label htmlFor={`${id}-reason`}>거부 사유</Label>
            <Input id={`${id}-reason`} value={reason} onChange={(e) => setReason(e.target.value)} aria-invalid={error ? true : undefined} aria-describedby={described} />
            {error && <p id={`${id}-reason-error`} className="text-sm text-destructive">{error}</p>}
          </div>
          <ConfirmButton label="거부" title="반품을 거부할까요?" ask save={reject} values={{ reason }} describedBy={described} />
        </div>
      )}
      {showSettle && (
        <ConfirmButton
          label="환불 확정"
          title="환불을 확정할까요?"
          description={`환불 예정 ${won(t.refund_amount ?? 0)} — 관리자 비밀번호를 다시 확인한 뒤 결제사로 보냅니다`}
          ask
          save={settle}
          values={null}
        />
      )}
      {buttons.filter(([, shown]) => !shown).map(([save], i) => <SaveAlert key={i} failure={save.failure} />)}
    </div>
  );
}

/** 환불 행 표(A-505 — 3-G 6절). 동작 칸은 order.refund(+PG-14)이고 shop 일 때만. 다시 확인 기한·새 키 가능 시각은 서버가 셈한다(해석 6). 결제사 코드는 글자 그대로다. */
function RefundTable({ order, actions, settled }: { order: Order; actions: boolean; settled: Settled }) {
  const refunds = order.refunds ?? [];
  if (refunds.length === 0) return null;
  const heads = ["종류", "상태", "닫힌 길", "금액", "품목", "요청자", "사유", "시도", "결제사 코드", "다시 확인 기한", "새 키 가능 시각"];
  return (
    <>
      <div tabIndex={0} role="region" aria-label="환불 표" className="overflow-x-auto">
        <table aria-label="환불" className="w-full text-left text-sm">
          <thead>
            <tr>{(actions ? [...heads, "동작"] : heads).map((h) => <th key={h} scope="col">{h}</th>)}</tr>
          </thead>
          <tbody>
            {refunds.map((r) => (
              <tr key={r.id} className="align-top">
                <td>{REFUND_KIND[r.kind ?? ""] ?? r.kind}</td>
                <td>{refundLabel(r.status ?? "", r.done_via ?? null)}</td>
                <td>{r.done_via}</td>
                <td>{won(r.amount ?? 0)}</td>
                {/* 수량 0 줄은 교환 차액 환불의 품목 행이다(Minor 3) */}
                <td>{(r.items ?? []).map((it, i) => <div key={i}>{[it.product_name, it.option_label].filter(Boolean).join(" ")} {it.quantity === 0 ? "교환 차액" : `× ${it.quantity}개`} = {won(it.amount ?? 0)}</div>)}</td>
                <td>{r.requester === "admin" ? "관리자" : r.requester === "customer" ? "손님" : r.requester}</td>
                <td className="[overflow-wrap:anywhere]">{[r.reason, r.reject_reason && `거부: ${r.reject_reason}`].filter(Boolean).join(" · ")}</td>
                <td>{r.attempt}</td>
                <td className="break-all">{r.pg_code}</td>
                <td>{at(r.recheck_until)}</td>
                <td>{at(r.retry_after)}</td>
                {actions && <td><RefundActions orderNo={order.order_no ?? ""} cancelled={order.status === "cancelled"} returning={RETURNING.includes(order.status ?? "")} refund={r} settled={settled} /></td>}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <p className="text-sm">다시 확인 기한: 같은 요청 키로 다시 보낼 수 있는 마지막 시각(보낸 뒤 14일). 새 키 가능 시각: 결제사가 명시 거절한 건만, 이 시각 뒤 「다시 확인」이 새 키로 돌립니다</p>
    </>
  );
}

/**
 * 환불 한 줄의 동작(PG-13·31). 단추마다 useSave 하나(ConfirmButton). 사유 칸은 거부·결제사에서 확인함·직접 돌려줌이 함께 쓰고 422 는 사유 칸 옆이다. 거부는 묻고(FR-725, 6-A), 나머지 둘은 묻지 않고 보낸다(직접 돌려줌은 확인란이 묻는 몫).
 * 거부는 취소된 주문·반품이 열린 주문·반품 환불·교환 차액 환불에서 없다(PG-13, 3-H1 PH-11·검토 I-4, 3-H2 5절 — 교환을 마쳤다).
 * 직접 돌려줌은 취소된 주문과 반품·교환 차액 환불의 requested·14일 지난 sent 에서 확인란을 고른 뒤에만이다.
 * 다시 읽어 단추가 사라져도 그 실패 문구는 남긴다(Review Focus 4).
 * ponytail: 가상계좌 결제의 직접 돌려줌 단추는 없다 — A-505 응답에 가상계좌 표지가 없다(서버는 받는다). 카드 결제창만 쓰는 동안은 생기지 않는다(3-D R-2). 가상계좌를 열면 결제 칸에 표지를 더한다.
 */
function RefundActions({ orderNo, cancelled, returning, refund: r, settled }: { orderNo: string; cancelled: boolean; returning: boolean; refund: Refund; settled: Settled }) {
  const notice = useNotice();
  const [reason, setReason] = useState("");
  const [sure, setSure] = useState(false);
  const path = { params: { path: { orderNo, refundId: r.id ?? "" } } };
  const id = `refund-${r.id}-reason`;
  const told = (data?: RefundResult) => notice.show(resultText(data?.result, data?.pg_code));
  const focus = () => document.getElementById(id)?.focus();
  const execute = useSave<null, RefundResult>({
    send: () => settled(api.POST("/api/admin/shop/orders/{orderNo}/refunds/{refundId}/execute", path)),
    success: "실행했습니다",
    onSuccess: told,
  });
  const recheck = useSave<null, RefundResult>({
    send: () => settled(api.POST("/api/admin/shop/orders/{orderNo}/refunds/{refundId}/recheck", path)),
    success: "다시 확인했습니다",
    onSuccess: told,
  });
  const reject = useSave<{ reason: string }>({
    send: (body) => settled(api.POST("/api/admin/shop/orders/{orderNo}/refunds/{refundId}/reject", { ...path, body })),
    success: "환불을 거부했습니다",
    focus,
  });
  const manual = useSave<ResolveInput, RefundResult>({
    send: (body) => settled(api.POST("/api/admin/shop/orders/{orderNo}/refunds/{refundId}/resolve", { ...path, body })),
    success: "닫았습니다",
    onSuccess: told,
    focus,
  });
  const direct = useSave<ResolveInput, RefundResult>({
    send: (body) => settled(api.POST("/api/admin/shop/orders/{orderNo}/refunds/{refundId}/resolve", { ...path, body })),
    success: "닫았습니다",
    onSuccess: told,
    focus,
  });
  const open = r.status === "requested" || r.status === "sent";
  // 14일 안의 sent 는 진행 중인 PG 시도일 수 있다(PG-31 ⓑ)
  const directable = open && (cancelled || r.kind === "return" || r.kind === "exchange") && (r.status === "requested" || (r.recheck_until != null && Date.parse(r.recheck_until) <= Date.now()));
  const buttons: [Save<never>, boolean][] = [
    [execute, r.status === "requested"],
    [recheck, r.status === "sent"],
    [reject, r.status === "requested" && !cancelled && !returning && r.kind !== "return" && r.kind !== "exchange"],
    [manual, open],
    [direct, directable && sure],
  ];
  const [showExecute, showRecheck, showReject, showManual, showDirect] = buttons.map(([, shown]) => shown);
  const error = reject.fieldErrors.reason ?? manual.fieldErrors.reason ?? direct.fieldErrors.reason;
  const described = error ? `${id}-error` : undefined;
  return (
    <div className="flex min-w-56 flex-col gap-1">
      {(showReject || showManual || directable) && (
        <div className="space-y-1">
          <Label htmlFor={id}>사유</Label>
          <Input id={id} value={reason} onChange={(e) => setReason(e.target.value)} aria-invalid={error ? true : undefined} aria-describedby={described} />
          {error && <p id={`${id}-error`} className="text-sm text-destructive">{error}</p>}
        </div>
      )}
      <div className="flex flex-wrap gap-1">
        {showExecute && <ConfirmButton label="실행" title="환불을 실행할까요?" description="결제사에 먼저 조회한 뒤 보냅니다" ask save={execute} values={null} />}
        {showRecheck && <ConfirmButton label="다시 확인" title="결제사에 다시 확인할까요?" save={recheck} values={null} />}
        {showReject && <ConfirmButton label="거부" title="환불을 거부할까요?" ask save={reject} values={{ reason }} describedBy={described} />}
        {showManual && <ConfirmButton label="결제사에서 확인함" title="결제사에서 확인한 것으로 닫을까요?" save={manual} values={{ reason, direct: false }} describedBy={described} />}
        {showDirect && <ConfirmButton label="직접 돌려줌" title="직접 돌려준 것으로 닫을까요?" save={direct} values={{ reason, direct: true }} describedBy={described} />}
      </div>
      {directable && (
        <label className="flex items-center gap-1 text-sm">
          <input type="checkbox" checked={sure} onChange={(e) => setSure(e.target.checked)} />
          PG 밖에서 직접 송금한 것을 확인했습니다
        </label>
      )}
      {buttons.filter(([, shown]) => !shown).map(([save], i) => <SaveAlert key={i} failure={save.failure} />)}
    </div>
  );
}

/**
 * 환불 접수(A-507 /refunds). 요청 키 규칙은 손님 폼과 같다 — 폼이 열릴 때 하나, 닫고 열면 새 키. 접수하면 서버가 곧바로 결제사로 보낸다(결과는 result).
 * 「접수」는 묻는다(FR-725 「환불 접수」, 6-A) — submit 꼴이 아니라 묻는 단추라 칸에서 Enter 로 보내지 않는다. 재인증은 같은 대화상자에서 묻는다.
 */
function AcceptRefund({ order, settled, onClose }: { order: Order; settled: Settled; onClose: () => void }) {
  const notice = useNotice();
  const [requestKey] = useState(() => crypto.randomUUID());
  const [picked, setPicked] = useState<Record<string, number>>({});
  const [reason, setReason] = useState("");
  const save = useSave<components["schemas"]["RefundInput"], components["schemas"]["RefundAccepted"]>({
    send: (body) => settled(api.POST("/api/admin/shop/orders/{orderNo}/refunds", { params: { path: { orderNo: order.order_no ?? "" } }, body })),
    success: "환불을 접수했습니다",
    onSuccess: (data) => {
      if (data?.result) notice.show(`환불을 접수했습니다 — ${resultText(data.result)}`);
      onClose();
    },
    focus: (field) => document.getElementById(`accept-${field}`)?.focus(),
  });
  const errors = save.fieldErrors;
  const unrefunded = diffNotice(order.returns ?? []);
  const lines = (order.items ?? []).map((l) => ({
    id: l.id ?? "",
    name: [l.product_name, l.option_label].filter(Boolean).join(" "),
    left: (l.quantity ?? 0) - (l.settled_quantity ?? 0),
  }));
  return (
    <form aria-label="환불 접수" noValidate className="space-y-3 rounded-md border p-3" onSubmit={(e) => e.preventDefault()}>
      {/* I-5: 이 접수가 돌려주는 돈에 차액 결제는 들지 않는다(RX-2) */}
      {unrefunded && <p>{unrefunded}</p>}
      <fieldset id="accept-items" tabIndex={-1} aria-describedby={errors.items ? "accept-items-error" : undefined} className="space-y-2">
        <legend className="font-semibold">환불할 수량</legend>
        {lines.map((l) =>
          l.left > 0 ? (
            <div key={l.id} className="space-y-1">
              <Label htmlFor={`accept-q-${l.id}`} className="[overflow-wrap:anywhere]">{l.name} (남은 {l.left}개)</Label>
              <Input
                id={`accept-q-${l.id}`}
                type="number"
                inputMode="numeric"
                min={0}
                max={l.left}
                value={picked[l.id] ?? 0}
                onChange={(e) => setPicked({ ...picked, [l.id]: Math.min(Math.max(0, Math.trunc(Number(e.target.value)) || 0), l.left) })}
                className="w-24"
              />
            </div>
          ) : (
            <p key={l.id} className="text-sm [overflow-wrap:anywhere]">{l.name} — 남은 수량이 없습니다</p>
          ),
        )}
        {errors.items && <p id="accept-items-error" className="text-sm text-destructive">{errors.items}</p>}
      </fieldset>
      <div className="space-y-1">
        <Label htmlFor="accept-reason">사유(선택)</Label>
        <Input
          id="accept-reason"
          value={reason}
          onChange={(e) => setReason(e.target.value)}
          aria-invalid={errors.reason ? true : undefined}
          aria-describedby={errors.reason ? "accept-reason-error" : undefined}
        />
        {errors.reason && <p id="accept-reason-error" className="text-sm text-destructive">{errors.reason}</p>}
      </div>
      {errors.request_key && <p id="accept-request_key" tabIndex={-1} className="text-sm text-destructive">{errors.request_key}</p>}
      <div className="flex gap-2">
        <ConfirmButton
          ask
          label="접수"
          title="환불을 접수할까요?"
          description="접수하면 곧바로 결제사로 보냅니다. 관리자 비밀번호를 다시 물을 수 있습니다"
          save={save}
          values={{ request_key: requestKey, items: lines.filter((l) => (picked[l.id] ?? 0) > 0).map((l) => ({ order_item_id: l.id, quantity: picked[l.id] })), reason }}
        />
        <Button type="button" variant="outline" onClick={onClose}>닫기</Button>
      </div>
    </form>
  );
}
