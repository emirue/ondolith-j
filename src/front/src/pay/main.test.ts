import { readFileSync } from "node:fs";
import path from "node:path";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi } from "@/test-api";
import { boot, TOSS_SDK } from "./main";

// 결제 문서의 실제 본문 마크업(모듈 <script> 는 innerHTML 로 넣으면 돌지 않는다)
const BODY = /<body>([\s\S]*)<\/body>/.exec(readFileSync(path.resolve(import.meta.dirname, "../../pay.html"), "utf8"))![1]!;
const ORDER = "20261212-ACDEFGHJKM";
const RID = "5e700000-0000-4000-8000-000000000001";
const START = {
  order_no: ORDER, order_name: "시험 상품 1 외 1건", amount: 32000, client_key: "test_ck_FAKE00000000000000",
  success_url: "http://127.0.0.1:4173/checkout/success", fail_url: "http://127.0.0.1:4173/checkout/fail",
};

type Call = { clientKey: string; customer: unknown; request: Record<string, unknown> };

/** 받은 인자를 남기는 가짜 TossPayments. answer 가 없으면 결제창이 열린 채(끝나지 않는 Promise)다. */
function fakeToss(answer?: () => Promise<unknown>) {
  const calls: Call[] = [];
  const toss = Object.assign(
    (clientKey: string) => ({
      payment: (customer: unknown) => ({
        requestPayment: (request: Record<string, unknown>) => {
          calls.push({ clientKey, customer, request });
          return answer ? answer() : new Promise(() => {});
        },
      }),
    }),
    { ANONYMOUS: "@@ANONYMOUS" },
  );
  Reflect.set(window, "TossPayments", toss);
  return calls;
}

/** 결제 문서를 그리고 주소를 바꾼 뒤 boot 한다. 준비 GET 은 answer 가 답한다. */
async function open(search: string, answer: () => Response = () => json(200, START)) {
  document.body.innerHTML = BODY;
  history.replaceState(null, "", `/pay.html${search}`);
  const f = mockApi(answer);
  await boot();
  return f;
}

const $ = (id: string) => document.getElementById(id)!;
const button = () => $("pay") as HTMLButtonElement;
const tossScripts = () => [...document.head.querySelectorAll("script")].map((s) => s.src);
const fire = (type: "load" | "error") => document.head.querySelector("script")!.dispatchEvent(new Event(type));
const settle = () => new Promise((r) => setTimeout(r, 20));

afterEach(() => {
  document.head.querySelectorAll("script").forEach((s) => s.remove());
  document.body.innerHTML = "";
  Reflect.deleteProperty(window, "TossPayments");
  history.replaceState(null, "", "/");
  vi.unstubAllGlobals();
});

describe("결제 문서(pay.html)", () => {
  it("P3D_21_준비_200_이면_이름과_금액을_글자로_채우고_스크립트_하나를_상수_주소로_붙인다", async () => {
    const NAME = "<img src=x onerror=alert(1)> 시험 상품";
    const f = await open(`?order=${ORDER}`, () => json(200, { ...START, order_name: NAME }));
    expect(f).toHaveBeenCalledTimes(1);
    const req = f.mock.calls[0]![0];
    expect(req.method).toBe("GET");
    expect(new URL(req.url).pathname).toBe(`/api/shop/orders/${ORDER}/payment`);
    expect($("order-name").textContent).toBe(NAME);
    expect(document.querySelector("img")).toBeNull();
    expect($("amount").textContent).toBe("32,000원");
    expect(TOSS_SDK).toBe("https://js.tosspayments.com/v2/standard");
    expect(tossScripts()).toEqual([TOSS_SDK]);
  });

  it("P3D_21_스크립트_load_전에는_단추가_꺼져_있고_error_면_결제창을_열지_못했습니다", async () => {
    await open(`?order=${ORDER}`);
    expect(button()).toBeDisabled();
    fire("error");
    expect($("alert")).toHaveTextContent("결제창을 열지 못했습니다");
    expect(button()).toBeDisabled();
    document.head.querySelectorAll("script").forEach((s) => s.remove());
    await open(`?order=${ORDER}`);
    expect(button()).toBeDisabled();
    fire("load");
    expect(button()).toBeEnabled();
    expect($("alert")).toHaveTextContent("");
  });

  it("P3D_21_단추는_서버_값으로_requestPayment_를_부른다", async () => {
    const calls = fakeToss();
    // 주소창의 amount 는 쓰지 않는다 — 금액·주소는 모두 준비 응답 값이다
    await open(`?order=${ORDER}&amount=1&orderId=20261212-XXXXXXXXXX`);
    fire("load");
    button().click();
    await settle();
    expect(calls).toEqual([{
      clientKey: START.client_key,
      customer: { customerKey: "@@ANONYMOUS" },
      request: {
        method: "CARD", amount: { currency: "KRW", value: 32000 }, orderId: ORDER, orderName: START.order_name,
        successUrl: START.success_url, failUrl: START.fail_url, windowTarget: "self",
      },
    }]);
    expect(button()).toBeDisabled();
  });

  it("P3D_21_404_409_503_은_문구이고_스크립트를_붙이지_않는다", async () => {
    const cases: [number, unknown, string][] = [
      [404, { status: 404, detail: "찾을 수 없습니다" }, "찾을 수 없습니다"],
      [409, { status: 409, detail: "이미 처리된 주문입니다" }, "이미 처리된 주문입니다"],
      [409, { status: 409, detail: "결제를 확인하고 있습니다" }, "결제를 확인하고 있습니다"],
      [503, { status: 503, detail: "지금은 결제를 받지 않습니다" }, "지금은 결제를 받지 않습니다"],
      [500, { status: 500 }, "결제 정보를 불러오지 못했습니다"],
    ];
    for (const [status, body, text] of cases) {
      await open(`?order=${ORDER}`, () => json(status, body));
      expect($("alert"), `${status} ${text}`).toHaveTextContent(text);
      expect(tossScripts(), text).toEqual([]);
      expect(button(), text).toBeDisabled();
      expect($("order-name").textContent, text).toBe("");
    }
  });

  it("P3D_21_주문번호_꼴이_아니면_요청도_스크립트도_없다", async () => {
    for (const search of ["", "?order=", "?order=20261212-acdefghjkm", "?order=20261212-ACDEFGHJK", "?order=..%2F..%2Fadmin", "?order=20261212-ACDEFGHJKB"]) {
      const f = await open(search);
      expect(f, search).not.toHaveBeenCalled();
      expect(tossScripts(), search).toEqual([]);
      expect($("alert"), search).toHaveTextContent("찾을 수 없습니다");
    }
  });

  it("exchange_가_UUID_면_교환_준비_GET_이고_orderId_는_응답_order_id", async () => {
    const calls = fakeToss();
    // 응답의 교환 id 는 주소의 것과 다르게 둔다 — orderId 가 응답 값인지 본다
    const XSTART = {
      order_id: "5e700000-0000-4000-8000-0000000000aa", order_name: "시험 상품 교환 차액", amount: 2000, client_key: START.client_key,
      success_url: "http://127.0.0.1:4173/exchange/success", fail_url: "http://127.0.0.1:4173/exchange/fail",
    };
    const f = await open(`?order=${ORDER}&exchange=${RID}`, () => json(200, XSTART));
    expect(f).toHaveBeenCalledTimes(1);
    const req = f.mock.calls[0]![0];
    expect(req.method).toBe("GET");
    expect(new URL(req.url).pathname).toBe(`/api/shop/orders/${ORDER}/exchanges/${RID}/payment`);
    expect($("order-name").textContent).toBe("시험 상품 교환 차액");
    expect($("amount").textContent).toBe("2,000원");
    fire("load");
    button().click();
    await settle();
    expect(calls.map((c) => c.request)).toEqual([{
      method: "CARD", amount: { currency: "KRW", value: 2000 }, orderId: XSTART.order_id, orderName: XSTART.order_name,
      successUrl: XSTART.success_url, failUrl: XSTART.fail_url, windowTarget: "self",
    }]);
  });

  it("exchange_가_UUID_꼴이_아니면_찾을_수_없습니다_GET_0회_스크립트_0", async () => {
    const bad = [
      `?order=${ORDER}&exchange=`, `?order=${ORDER}&exchange=${RID.toUpperCase()}`, `?order=${ORDER}&exchange=${RID.slice(1)}`,
      `?order=${ORDER}&exchange=..%2F..%2Fadmin`, `?order=${ORDER}&exchange=${RID}x`,
      // 교환 id 가 맞아도 주문번호 꼴이 아니면 부르지 않는다(경로에 둘 다 든다)
      `?order=20261212-acdefghjkm&exchange=${RID}`, `?exchange=${RID}`,
    ];
    for (const search of bad) {
      const f = await open(search);
      expect(f, search).not.toHaveBeenCalled();
      expect(tossScripts(), search).toEqual([]);
      expect($("alert"), search).toHaveTextContent("찾을 수 없습니다");
    }
  });

  it("P3D_21_SDK_가_던지면_코드만_알림에_있고_메시지는_없다", async () => {
    const cases: [unknown, string][] = [
      [Object.assign(new Error("<b>SDK 내부 메시지</b>"), { code: "INVALID_CLIENT_KEY" }), "결제창을 열지 못했습니다 (INVALID_CLIENT_KEY)"],
      [Object.assign(new Error("SDK 내부 메시지"), { code: "<script>" }), "결제창을 열지 못했습니다"],
      ["SDK 내부 메시지", "결제창을 열지 못했습니다"],
    ];
    for (const [thrown, text] of cases) {
      fakeToss(() => Promise.reject(thrown));
      await open(`?order=${ORDER}`);
      fire("load");
      button().click();
      await settle();
      expect($("alert").textContent).toBe(text);
      expect(document.body.textContent).not.toContain("SDK 내부 메시지");
      // 다시 누를 수 있다
      expect(button()).toBeEnabled();
      document.head.querySelectorAll("script").forEach((s) => s.remove());
    }
  });
});
