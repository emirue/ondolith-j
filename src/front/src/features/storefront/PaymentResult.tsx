import { useEffect, useRef, useState } from "react";
import { Link, useNavigate, useSearchParams } from "react-router";
import { api } from "@/shared/api/client";
import type { components } from "@/shared/api/schema";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { won } from "@/shared/lib/won";
import { Button } from "@/shared/ui/button";

type Body = components["schemas"]["ConfirmInput"];
type Result = components["schemas"]["ConfirmResult"];
type State = { kind: "sending" } | { kind: "done"; result: Result } | { kind: "retry" | "stop"; message: string };

// 서버 PaymentController.ORDER_NO 와 같은 글자
const ORDER_NO = /^[0-9]{8}-[34679ACDEFGHJKMNPQRTUVWXY]{10}$/;
const MISSING = "결제 정보를 찾을 수 없습니다";
// 서버 PaymentController.UNKNOWN·DECLINED 와 같은 글자. 응답을 받지 못했을 때도 UNKNOWN 갈래(다시 확인)다 — 승인이 서버에 닿았을 수 있다
const UNKNOWN = "결제 결과를 확인하지 못했습니다. 잠시 뒤 「다시 확인」을 누르세요";
const DECLINED = "결제가 승인되지 않았습니다. 다른 카드로 다시 시도해 주세요";

/**
 * /checkout/success(P-408·P-410, 3-D 6.3). 마운트 때 주소의 paymentKey·orderId·amount 를 한 번 읽고 곧바로 주소를 ?order=<주문번호> 로 바꾼 뒤
 * (결제 키·금액은 주소창에서 지운다) 승인을 한 번 보낸다. 주소에 order 만 있으면(새로고침·응답 유실) 키 없는 확인이다 — 서버가 저장된 키로 조회한다.
 * 502 면 같은 본문으로 「다시 확인」. 결제 키는 그리지 않는다.
 */
export function PaymentResult() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const body = useRef<Body | null>(undefined);
  const [state, setState] = useState<State>({ kind: "sending" });

  const send = async (b: Body) => {
    setState({ kind: "sending" });
    try {
      const { data, error, response } = await api.POST("/api/shop/payments/confirm", { body: b });
      if (data) setState({ kind: "done", result: data });
      else if (response.status === 502) setState({ kind: "retry", message: error?.detail ?? UNKNOWN });
      else setState({ kind: "stop", message: error?.detail ?? "결제를 확인하지 못했습니다" });
    } catch {
      setState({ kind: "retry", message: UNKNOWN });
    }
  };

  useEffect(() => {
    if (body.current !== undefined) return; // StrictMode 의 두 번째 효과 — 승인은 한 번이다
    const order = params.get("orderId") ?? params.get("order") ?? "";
    const key = params.get("paymentKey");
    const amount = params.get("amount");
    const valid = ORDER_NO.test(order);
    body.current = !valid ? null : key && amount ? { order_no: order, payment_key: key, amount } : { order_no: order };
    navigate(valid ? `/checkout/success?order=${order}` : "/checkout/success", { replace: true });
    if (body.current) void send(body.current);
    else setState({ kind: "stop", message: MISSING });
  }, []); // 첫 주소만 읽는다

  return (
    <main className="mx-auto max-w-3xl p-6">
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none">결제 결과</h1>
      {state.kind === "sending" ? (
        <p>결제를 확인하고 있습니다…</p>
      ) : state.kind === "done" ? (
        <div role="status" className="space-y-1">
          <p className="text-lg font-semibold">{state.result.status === "awaiting_deposit" ? "입금을 기다리고 있습니다. 입금 기한 안에 입금하지 않으면 주문이 취소됩니다" : "결제를 마쳤습니다"}</p>
          <p>주문번호 {state.result.order_no}</p>
          <p>결제 금액 {won(state.result.total_amount ?? 0)}</p>
        </div>
      ) : (
        <div className="space-y-4">
          <p role="alert">{state.message}</p>
          {state.kind === "retry" ? (
            <Button type="button" onClick={() => void send(body.current!)}>다시 확인</Button>
          ) : (
            <Link to="/cart" className="underline">장바구니로</Link>
          )}
        </div>
      )}
    </main>
  );
}

// failUrl 의 code 만 우리 문구로 바꾼다. message 는 읽지 않는다(원문 19 P-409)
const FAIL = new Map([
  ["PAY_PROCESS_CANCELED", "결제를 취소했습니다"],
  ["PAY_PROCESS_ABORTED", DECLINED],
  ["REJECT_CARD_COMPANY", DECLINED],
]);

/** /checkout/fail(P-409, 3-D 6.3). 쓰는 것이 없다. 「다시 결제하기」는 orderId 가 주문번호 꼴일 때만 — 결제 문서는 SPA 밖이라 전체 이동이다. */
export function PaymentFail() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const [params] = useSearchParams();
  const order = params.get("orderId") ?? "";
  return (
    <main className="mx-auto max-w-3xl p-6">
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none">결제 실패</h1>
      <div className="space-y-4">
        <p role="alert">{FAIL.get(params.get("code") ?? "") ?? "결제를 마치지 못했습니다"}</p>
        {ORDER_NO.test(order) && (
          <Button type="button" onClick={() => window.location.assign(`/pay.html?order=${encodeURIComponent(order)}`)}>다시 결제하기</Button>
        )}
      </div>
    </main>
  );
}
