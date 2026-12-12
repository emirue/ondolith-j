import type { BrowserContext, Page } from "@playwright/test";
import { adminPost } from "./mailbox";
import { ADMIN_PASSWORD, expect, installSite, loginAdmin, test, watch } from "./stack";

/**
 * 3-D P3D-22. 실제 jar 위에서 관리자가 누가 봐도 가짜인 키로 결제 설정을 저장하고, 손님이 주문 뒤 「결제하기」로 결제 문서를 연다.
 * 토스 SDK 주소는 page.route 의 가짜 스크립트로 채운다 — 바깥 망에 가지 않는다. 승인은 금액을 바꾼 성공 주소(대조에서 422, PG 호출 없음)만 보낸다.
 * 연결 확인은 누르지 않는다(바깥 호출). 실제 결제창·실제 SDK 는 미실행(CQ2 (나) — 사용자 몫).
 */

const TOSS_SDK = "https://js.tosspayments.com/v2/standard";
const CLIENT_KEY = "test_ck_FAKE00000000000000";
const SECRET_KEY = "test_sk_FAKE00000000000000";
// 받은 인자를 window 에 남기는 가짜 TossPayments. 결제창은 열린 채(끝나지 않는 Promise)다
const FAKE_SDK = `window.TossPayments = Object.assign(function (clientKey) {
  return { payment: function (customer) { return { requestPayment: function (request) {
    window.__toss = { clientKey: clientKey, customer: customer, request: request };
    return new Promise(function () {});
  } }; } };
}, { ANONYMOUS: "@@ANONYMOUS" });`;

/** 토스 SDK 주소를 가짜로 채우고 요청 수를 센다. */
async function fakeToss(ctx: BrowserContext) {
  const hits = { n: 0 };
  await ctx.route(TOSS_SDK, (r) => {
    hits.n++;
    return r.fulfill({ contentType: "application/javascript", body: FAKE_SDK });
  });
  return hits;
}

/** 관리자 세션으로 shop 으로 바꾸고 다시 뜰 때까지 기다린다(3-A2 해석 11). 다시 뜨는 동안 /api/site 는 연결이 끊기거나 5xx 다. */
async function toShop(page: Page) {
  await adminPost(page, "/api/admin/site-type", 202, { type: "shop" });
  await expect.poll(async () => {
    const r = await page.request.get("/api/site").catch(() => null);
    return r?.ok() ? (await r.json()).type : null;
  }, { timeout: 60_000 }).toBe("shop");
}

const overflow = (p: Page) => p.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);

test("관리자가 가짜 키로 결제 설정을 저장하면 손님이 주문 뒤 결제하기로 결제 문서를 열고, 가짜 결제창이 서버 값을 받으며, 금액을 바꾼 성공 주소는 422 이고 결제 행이 없으며, 실패 주소는 우리 문구만 보이고, 320px 에서 가로 스크롤이 없다", async ({ page, stack, browser }) => {
  test.setTimeout(240_000);
  await installSite(page, stack);
  await loginAdmin(page);
  await toShop(page);
  await adminPost(page, "/api/admin/reauth", 204, { password: ADMIN_PASSWORD });
  await adminPost(page, "/api/admin/shop/payment", 204, { provider: "toss", client_key: CLIENT_KEY, secret_key: SECRET_KEY });

  // 옵션 없는 상품(조합 {} 하나)에 재고 10, 12,000원, 공개. 배송비 3,000·기준 50,000 → 한 개 주문 합계 15,000원
  const product = { name: "E2E 머그", slug: "e2e-mug", description: "도자기 머그", base_price: 12000, category_ids: [] };
  const id = (await (await adminPost(page, "/api/admin/shop/products", 201, product)).json()).id as string;
  const detail = await (await page.request.get(`/api/admin/shop/products/${id}`)).json();
  const variants = (detail.variants as { id: string; in_options: boolean }[]).filter((v) => v.in_options)
    .map((v) => ({ id: v.id, sku: "", barcode: "", price_delta: 0, hidden: false, stock_delta: 10 }));
  await adminPost(page, `/api/admin/shop/products/${id}/variants`, 204, { variants });
  await adminPost(page, `/api/admin/shop/products/${id}`, 204, { ...product, is_visible: true });
  await adminPost(page, "/api/admin/shop/policy", 204, { shipping_flat_fee: 3000, shipping_free_threshold: 50000 });

  // 익명 손님: 담기 → 주문서 → 주문하기 → 접수 패널의 「결제하기」
  const guestContext = await browser.newContext();
  const seen = await watch(guestContext);
  const toss = await fakeToss(guestContext);
  const guest = await guestContext.newPage();
  await guest.goto("/shop/p/e2e-mug");
  await guest.getByRole("button", { name: "장바구니에 담기" }).click();
  await expect(guest.getByTestId("notice")).toHaveText("장바구니에 담았습니다");
  await guest.goto("/checkout");
  await expect(guest.getByText("결제 금액 15,000원")).toBeVisible();
  const orderer = guest.getByRole("group", { name: "주문하는 분" });
  await orderer.getByRole("textbox", { name: "이메일" }).fill("pay-buyer@ondolith.test");
  await orderer.getByRole("textbox", { name: "전화" }).fill("010-0000-0000");
  const receiver = guest.getByRole("group", { name: "받는 분" });
  await receiver.getByRole("textbox", { name: "이름" }).fill("시험 손님");
  await receiver.getByRole("textbox", { name: "전화" }).fill("010-0000-0000");
  await receiver.getByRole("textbox", { name: "우편번호" }).fill("01234");
  await receiver.getByRole("textbox", { name: "주소", exact: true }).fill("시험시 시험로 1");
  await guest.getByRole("button", { name: "주문하기" }).click();
  const panel = guest.getByRole("status", { name: "주문을 접수했습니다" });
  await expect(panel).toContainText("10분 안에 결제하지 않으면 주문이 취소되고 상품은 다시 판매됩니다");
  const orderNo = (await panel.textContent())?.match(/주문번호 (\d{8}-[34679ACDEFGHJKMNPQRTUVWXY]{10})/)?.[1];
  expect(orderNo, "주문번호").toBeTruthy();
  expect(toss.n, "결제 문서 전에는 토스 스크립트를 받지 않는다").toBe(0);
  await panel.getByRole("button", { name: "결제하기" }).click();

  // 결제 문서: 이름·금액은 준비 응답, 스크립트 load 뒤에 단추가 켜지고, 가짜 결제창이 받은 인자는 서버 값이다
  await guest.waitForURL((u) => u.pathname === "/pay.html" && u.search === `?order=${orderNo}`);
  await guest.setViewportSize({ width: 320, height: 700 });
  await expect(guest.getByRole("heading", { level: 1, name: "결제" })).toBeVisible();
  await expect(guest.locator("#order-name")).toHaveText("E2E 머그");
  await expect(guest.locator("#amount")).toHaveText("15,000원");
  const pay = guest.getByRole("button", { name: "결제하기" });
  await expect(pay).toBeEnabled();
  expect(toss.n).toBe(1);
  expect(await overflow(guest), "/pay.html").toBeLessThanOrEqual(0);
  await pay.click();
  await expect.poll(() => guest.evaluate(() => Reflect.get(window, "__toss"))).toEqual({
    clientKey: CLIENT_KEY,
    customer: { customerKey: "@@ANONYMOUS" },
    request: {
      method: "CARD", amount: { currency: "KRW", value: 15000 }, orderId: orderNo, orderName: "E2E 머그",
      successUrl: "http://127.0.0.1:4173/checkout/success", failUrl: "http://127.0.0.1:4173/checkout/fail", windowTarget: "self",
    },
  });

  // 금액을 바꾼 성공 주소: 대조에서 422(PG 호출 전), 주소창에는 주문번호만, 결제 행 없음
  const confirmed = guest.waitForResponse((r) => new URL(r.url()).pathname === "/api/shop/payments/confirm");
  await guest.goto(`/checkout/success?paymentKey=tpay-FAKE-e2e-0001&orderId=${orderNo}&amount=15001&paymentType=NORMAL`);
  expect((await confirmed).status()).toBe(422);
  await expect(guest.getByRole("alert")).toHaveText("결제 정보가 주문과 맞지 않습니다");
  expect(new URL(guest.url()).search).toBe(`?order=${orderNo}`);
  expect(guest.url()).not.toContain("paymentKey");
  expect(await overflow(guest), "/checkout/success").toBeLessThanOrEqual(0);
  expect(stack.sql("SELECT count(*) FROM payments")).toBe("0");
  expect(stack.sql(`SELECT status FROM orders WHERE order_no = '${orderNo}'`)).toBe("payment_pending");

  // 실패 주소: code 만 우리 문구, message 는 그리지 않는다
  await guest.goto(`/checkout/fail?code=PAY_PROCESS_CANCELED&message=${encodeURIComponent("<script>alert(1)</script>카드사 원문")}&orderId=${orderNo}`);
  await expect(guest.getByRole("alert")).toHaveText("결제를 취소했습니다");
  await expect(guest.getByRole("button", { name: "다시 결제하기" })).toBeVisible();
  await expect(guest.locator("body")).not.toContainText("카드사 원문");
  await expect(guest.locator("body")).not.toContainText("alert(1)");
  expect(await overflow(guest), "/checkout/fail").toBeLessThanOrEqual(0);

  expect(toss.n).toBe(1);
  expect(stack.sql("SELECT count(*) FROM payments")).toBe("0");
  seen.check();
  await guestContext.close();
});

test("cms 사이트에서 결제 문서를 열면 준비가 404 이고 토스 스크립트 요청이 0회다", async ({ page, stack, browser }) => {
  test.setTimeout(240_000);
  await installSite(page, stack);

  // 프런트 빌드는 하나라 cms 배포에도 /pay.html 이 있다 — 준비 GET 이 404 라 토스 스크립트를 싣지 않는다(3-D 14절 I-6)
  const visitor = await browser.newContext();
  const seen = await watch(visitor);
  const toss = await fakeToss(visitor);
  const v = await visitor.newPage();
  const prepared = v.waitForResponse((r) => new URL(r.url()).pathname === "/api/shop/orders/20261212-ACDEFGHJKM/payment");
  await v.goto("/pay.html?order=20261212-ACDEFGHJKM");
  expect((await prepared).status()).toBe(404);
  await expect(v.getByRole("alert")).toHaveText("찾을 수 없습니다");
  await expect(v.getByRole("button", { name: "결제하기" })).toBeDisabled();
  // 알림 글자는 준비 응답을 처리한 뒤에 채워진다 — 스크립트를 붙이는 길은 200 뿐이라 여기서 센다(라우트를 건 문맥은 networkidle 이 오지 않았다)
  expect(toss.n, "토스 스크립트 요청").toBe(0);
  expect(await v.locator("head script[src^='https://js.tosspayments.com']").count()).toBe(0);
  seen.check();
  await visitor.close();
});
