import type { components } from "@/shared/api/schema";
import "../index.css";

// 결제 문서(pay.html) 입구. SPA 와 묶음을 나누지 않게 CSS 밖의 import 가 없다(3-D 6.5 예산 — 형 import 는 빌드에서 사라진다)
// 교환 차액 준비 응답은 order_no 대신 order_id(교환 id)다
type Start = components["schemas"]["PaymentStart"] & components["schemas"]["ExchangePaymentStart"];
type Toss = ((clientKey: string) => { payment(o: { customerKey: string }): { requestPayment(r: object): Promise<unknown> } }) & { ANONYMOUS: string };

/** 토스 결제창(구버전·API 개별 연동) SDK. 판 없는 주소라 SRI 를 걸 수 없다 — 무결성은 토스 CDN 에 기댄다(3-D 6.1·7절) */
export const TOSS_SDK = "https://js.tosspayments.com/v2/standard";
// 서버 PaymentController.ORDER_NO 와 같은 글자
const ORDER_NO = /^[0-9]{8}-[34679ACDEFGHJKMNPQRTUVWXY]{10}$/;
// 서버 Refunds.KEY 와 같은 글자(교환 id)
const EXCHANGE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
const NOT_FOUND = "찾을 수 없습니다";
const LOAD_FAILED = "결제 정보를 불러오지 못했습니다";
const OPEN_FAILED = "결제창을 열지 못했습니다";
const KRW = new Intl.NumberFormat("ko-KR");

/**
 * 결제 문서(P-407, 3-D 6.1 · 교환 차액 P-514, 3-H2 5절): ?order=(·?exchange=) 의 꼴을 보고 준비 GET → 200 이면 글자를 채우고 SDK 스크립트 하나를 붙인다(404·409·503·꼴 아님은 붙이지 않는다).
 * 금액·주문번호·주소는 모두 준비 응답 값이다 — 주소창 값을 쓰지 않는다. 결제창은 전체 이동(windowTarget self)이다.
 */
export async function boot(): Promise<void> {
  const button = document.getElementById("pay") as HTMLButtonElement | null;
  if (!button) return; // 시험이 가져올 때
  const text = (id: string, value: string) => void (document.getElementById(id)!.textContent = value);
  const say = (value: string) => text("alert", value);
  document.getElementById("pay-title")!.focus();
  const params = new URLSearchParams(location.search);
  const order = params.get("order") ?? "";
  // ?exchange= 가 있으면 교환 차액 결제(P-514)다 — 빈 값도 꼴 검사에 걸린다
  const exchange = params.get("exchange");
  if (!ORDER_NO.test(order) || (exchange !== null && !EXCHANGE.test(exchange))) return say(NOT_FOUND);
  let start: Start;
  try {
    const path = exchange === null ? `/api/shop/orders/${order}/payment` : `/api/shop/orders/${order}/exchanges/${exchange}/payment`;
    const res = await fetch(new Request(new URL(path, location.origin)));
    if (!res.ok) {
      // 409·503 은 서버의 고정 문구(detail)다. 그 밖은 우리 문구
      const detail = res.status === 404 ? NOT_FOUND : res.status === 409 || res.status === 503 ? (await res.json().catch(() => ({}))).detail : null;
      return say(typeof detail === "string" ? detail : LOAD_FAILED);
    }
    start = await res.json();
  } catch {
    return say(LOAD_FAILED);
  }
  text("order-name", start.order_name ?? "");
  text("amount", `${KRW.format(start.amount ?? 0)}원`);
  const script = document.createElement("script");
  script.src = TOSS_SDK;
  script.onload = () => void (button.disabled = false);
  script.onerror = () => say(OPEN_FAILED);
  document.head.append(script);
  button.onclick = async () => {
    button.disabled = true;
    say("");
    try {
      const toss = Reflect.get(window, "TossPayments") as Toss;
      // 9절 10: SDK 소스에서 ANONYMOUS("@@ANONYMOUS")는 customerKey 꼴 검사를 지나고 비회원으로 쓰인다
      await toss(start.client_key ?? "").payment({ customerKey: toss.ANONYMOUS }).requestPayment({
        method: "CARD",
        amount: { currency: "KRW", value: start.amount },
        orderId: exchange === null ? start.order_no : start.order_id,
        orderName: start.order_name,
        successUrl: start.success_url,
        failUrl: start.fail_url,
        windowTarget: "self",
      });
    } catch (e) {
      // SDK 의 메시지는 그리지 않는다 — 코드 꼴일 때만 코드를 붙인다
      const code = e && typeof e === "object" ? Reflect.get(e, "code") : null;
      say(typeof code === "string" && /^[A-Z0-9_]{1,64}$/.test(code) ? `${OPEN_FAILED} (${code})` : OPEN_FAILED);
      button.disabled = false;
    }
  };
}

void boot();
