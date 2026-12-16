import type { Page } from "@playwright/test";
import { adminPost } from "./mailbox";
import { ADMIN_PASSWORD, expect, installSite, loginAdmin, test, watch } from "./stack";

/**
 * 3-G P3G-24. 결제 설정이 꺼진 스택이라 환불을 결제사로 보내지 않는다(result disabled — 바깥 호출 없음). 주문과 승인 결제 행은 SQL 로 넣는다(3-F 의 SQL 결제완료 꼴, 결제 키 tpay-FAKE-…).
 * ① 비회원이 결제완료 주문을 취소 → 「취소」·환불 「접수」 → 관리자가 「직접 돌려줌」(재인증) → 손님 「직접 송금으로 환불됨」, 재고 전부 복원.
 * ② 배송완료 주문의 부분 환불 요청 → 관리자 거부 → 손님이 거부 사유를 읽는다. 주문서는 인쇄 화면에서 단추가 숨고, 세 화면이 320px 에서 넘치지 않는다.
 */

const NO_REAUTH = "DELETE FROM spring_session_attributes WHERE attribute_name = 'ondolithj.reauth_at'";
const EMAIL = "refund-buyer@ondolith.test";
const CANCELLED = "20261215-P3GEAAAAA3";
const DELIVERED = "20261215-P3GEAAAAA4";

/** 관리자 세션으로 shop 으로 바꾸고 다시 뜰 때까지 기다린다(3-A2 해석 11). */
async function toShop(page: Page) {
  await adminPost(page, "/api/admin/reauth", 204, { password: ADMIN_PASSWORD });
  await adminPost(page, "/api/admin/site-type", 202, { type: "shop" });
  await expect.poll(async () => {
    const r = await page.request.get("/api/site").catch(() => null);
    return r?.ok() ? (await r.json()).type : null;
  }, { timeout: 90_000 }).toBe("shop");
}

const overflow = (p: Page) => p.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
const statusOf = (p: Page) => p.locator("dt", { hasText: /^상태$/ }).locator("xpath=following-sibling::dd[1]");
const history = (p: Page) => p.getByRole("list", { name: "취소·환불 내역" }).locator(":scope > li");

test("비회원이 결제완료 주문을 취소하면 환불이 접수로 남고 관리자가 직접 돌려줌(재인증)으로 닫으면 손님에게 직접 송금으로 환불됨이 보이며, 배송완료 주문의 부분 환불 요청을 관리자가 거부하면 손님이 사유를 읽고, 주문서는 인쇄 화면에서 단추가 숨는다", async ({ page, stack, browser }) => {
  test.setTimeout(420_000);
  await installSite(page, stack);
  await loginAdmin(page);
  await toShop(page);
  const product = { name: "E2E 머그", slug: "p3g-mug", description: "도자기 머그", base_price: 12000, category_ids: [] };
  const id = (await (await adminPost(page, "/api/admin/shop/products", 201, product)).json()).id as string;
  const detail = await (await page.request.get(`/api/admin/shop/products/${id}`)).json();
  const variants = (detail.variants as { id: string; in_options: boolean }[]).filter((v) => v.in_options)
    .map((v) => ({ id: v.id, sku: "", barcode: "", price_delta: 0, hidden: false, stock_delta: 10 }));
  await adminPost(page, `/api/admin/shop/products/${id}/variants`, 204, { variants });
  const variant = variants[0].id;

  // 결제 승인은 PG(바깥 호출)라 부르지 않는다 — 비회원 주문·품목·승인 결제를 SQL 로(배송비 3000)
  for (const [no, status, quantity] of [[CANCELLED, "paid", 1], [DELIVERED, "delivered", 2]] as const) {
    const subtotal = 12000 * quantity;
    const order = stack.sql(`INSERT INTO orders (order_no, status, subtotal_amount, discount_amount, shipping_fee, total_amount, orderer_email, orderer_phone, `
      + `receiver_name, receiver_phone, postcode, address1, delivered_at) VALUES ('${no}', '${status}', ${subtotal}, 0, 3000, ${subtotal + 3000}, '${EMAIL}', `
      + `'01012345678', '홍길동', '01012345678', '01234', '시험시 시험로 1', ${status === "delivered" ? "now()" : "NULL"}) RETURNING id`).split("\n")[0];
    stack.sql(`INSERT INTO order_items (order_id, product_id, variant_id, product_name, option_label, unit_price, quantity, discount_amount) `
      + `VALUES ('${order}', '${id}', '${variant}', 'E2E 머그', '', 12000, ${quantity}, 0)`);
    stack.sql(`INSERT INTO payments (order_id, kind, status, pg, payment_key, amount, raw_response, approved_at) `
      + `VALUES ('${order}', 'order', 'approved', 'toss', 'tpay-FAKE-e2e-${no}', ${subtotal + 3000}, '{"method":"카드"}'::jsonb, now())`);
  }

  // 손님(다른 문맥): 비회원 조회 → 결제완료 주문 → 주문 취소(확인 대화). 결제 설정이 없어 환불은 보내지 않는다(disabled)
  const guestContext = await browser.newContext();
  const seen = await watch(guestContext);
  const guest = await guestContext.newPage();
  const lookup = async (orderNo: string) => {
    await guest.goto("/orders/guest");
    await guest.getByRole("textbox", { name: "주문번호" }).fill(orderNo);
    await guest.getByRole("textbox", { name: "주문할 때 쓴 전화번호 또는 이메일" }).fill(EMAIL);
    await guest.getByRole("button", { name: "조회" }).click();
    await guest.waitForURL((u) => u.pathname === `/orders/${orderNo}`);
  };
  await lookup(CANCELLED);
  await expect(statusOf(guest)).toHaveText("결제완료");
  await guest.getByRole("button", { name: "주문 취소" }).click();
  const ask = guest.getByRole("alertdialog", { name: "주문을 취소할까요?" });
  await expect(ask).toContainText("결제한 금액은 결제 수단으로 돌아갑니다");
  const cancelled = guest.waitForResponse((r) => r.url().endsWith(`/api/shop/orders/${CANCELLED}/cancel`));
  await ask.getByRole("button", { name: "확인" }).click();
  const answer = await cancelled;
  expect(answer.status()).toBe(200);
  expect(await answer.json()).toMatchObject({ order_status: "cancelled", refund: { status: "requested", amount: 15000 }, result: "disabled" });
  await expect(guest.getByTestId("notice")).toHaveText("주문을 취소했습니다. 환불은 처리 중입니다 — 아래 내역에서 확인하세요");
  await expect(statusOf(guest)).toHaveText("취소");
  await expect(history(guest)).toHaveCount(1);
  await expect(history(guest).first().locator(":scope > span").first()).toHaveText("주문 취소 · 접수");
  await expect(guest.getByRole("button", { name: "주문 취소" })).toHaveCount(0);
  // 재고는 원래 수량 전부 돌아온다(PG-17 — SQL 주문은 재고를 빼지 않았으니 10 + 1)
  expect(stack.sql(`SELECT stock FROM product_variants WHERE id = '${variant}'`)).toBe("11");

  // 관리자: 재인증 창을 닫아 두고 직접 돌려줌 → 비밀번호 대화 → 닫힘
  stack.sql(NO_REAUTH);
  await page.goto(`/admin/shop/orders/${CANCELLED}`);
  const row = page.getByRole("table", { name: "환불" }).getByRole("row").nth(1);
  await expect(row).toContainText("접수");
  await expect(row.getByRole("button", { name: "거부" })).toHaveCount(0);
  await row.getByRole("textbox", { name: "사유" }).fill("계좌 이체로 돌려줌");
  await row.getByRole("checkbox", { name: "PG 밖에서 직접 송금한 것을 확인했습니다" }).check();
  await row.getByRole("button", { name: "직접 돌려줌" }).click();
  const reauth = page.getByRole("alertdialog", { name: "직접 돌려준 것으로 닫을까요?" });
  await reauth.getByLabel("관리자 비밀번호 재확인").fill(ADMIN_PASSWORD);
  await reauth.getByRole("button", { name: "확인" }).click();
  await expect(page.getByTestId("notice")).toHaveText("환불했습니다");
  await expect(row).toContainText("직접 송금으로 환불됨");
  await expect(row.getByRole("button")).toHaveCount(0);
  await page.setViewportSize({ width: 320, height: 700 });
  expect(await overflow(page), "/admin/shop/orders/:orderNo").toBeLessThanOrEqual(0);
  await page.setViewportSize({ width: 1280, height: 720 });

  // 손님: 직접 송금으로 환불됨 → 주문서(실 결제액 0원), 인쇄 화면에서 단추가 숨는다
  await guest.reload();
  await expect(history(guest).first().locator(":scope > span").first()).toHaveText("주문 취소 · 직접 송금으로 환불됨");
  await guest.getByRole("link", { name: "주문서 보기" }).click();
  await expect(guest.getByRole("heading", { level: 1, name: "주문서" })).toBeVisible();
  await expect(guest.getByRole("list", { name: "환불 완료" })).toContainText("주문 취소 · 직접 송금으로 환불됨");
  await expect(guest.getByRole("region", { name: "금액" })).toContainText("실 결제액0원");
  await expect(guest.getByText("이 주문서는 법정 영수증이 아닙니다 — 카드 영수증은 결제사에서 받으세요")).toBeVisible();
  const print = guest.getByRole("button", { name: "인쇄" });
  await expect(print).toBeVisible();
  await guest.emulateMedia({ media: "print" });
  await expect(print).toBeHidden();
  await guest.emulateMedia({ media: "screen" });
  await expect(print).toBeVisible();
  await guest.setViewportSize({ width: 320, height: 700 });
  expect(await overflow(guest), "/orders/:orderNo/receipt").toBeLessThanOrEqual(0);
  await guest.setViewportSize({ width: 1280, height: 720 });

  // ② 배송완료 주문: 부분 환불 요청(1개) → 관리자 거부 → 손님이 사유를 읽는다
  await lookup(DELIVERED);
  await expect(statusOf(guest)).toHaveText("배송완료");
  await guest.getByRole("button", { name: "부분 환불 요청" }).click();
  const form = guest.getByRole("form", { name: "부분 환불 요청" });
  await form.getByRole("spinbutton", { name: "E2E 머그 (남은 2개)" }).fill("1");
  await form.getByRole("textbox", { name: "사유(선택)" }).fill("마음이 바뀜");
  await form.getByRole("button", { name: "환불 요청" }).click();
  await expect(guest.getByTestId("notice")).toHaveText("환불을 요청했습니다. 관리자가 확인한 뒤 처리합니다");
  await expect(history(guest).first().locator(":scope > span").first()).toHaveText("부분 환불 · 접수");
  await guest.setViewportSize({ width: 320, height: 700 });
  expect(await overflow(guest), "/orders/:orderNo").toBeLessThanOrEqual(0);
  await guest.setViewportSize({ width: 1280, height: 720 });

  await page.goto(`/admin/shop/orders/${DELIVERED}`);
  const partial = page.getByRole("table", { name: "환불" }).getByRole("row").nth(1);
  await expect(partial).toContainText("12,000원");
  await partial.getByRole("textbox", { name: "사유" }).fill("사용 흔적이 있습니다");
  await partial.getByRole("button", { name: "거부" }).click();
  // 거부는 묻는다(FR-725, 6-A)
  await page.getByRole("alertdialog", { name: "환불을 거부할까요?" }).getByRole("button", { name: "확인" }).click();
  await expect(page.getByTestId("notice")).toHaveText("환불을 거부했습니다");
  await expect(partial).toContainText("거부");
  await expect(page.getByRole("list", { name: "상품" })).toContainText("환불 0 · 남은 2");

  await guest.reload();
  const rejected = history(guest).first();
  await expect(rejected.locator(":scope > span").first()).toHaveText("부분 환불 · 거부");
  await expect(rejected).toContainText("거부 사유: 사용 흔적이 있습니다");
  await expect(rejected).toContainText("요청 사유: 마음이 바뀜");
  seen.check();
  await guestContext.close();

  // 장부: 취소 환불은 direct 로 닫혔고 거부는 선점을 풀었다. 작업 로그는 관리 동작 둘뿐(손님 동작은 남기지 않는다)
  expect(stack.sql(`SELECT r.kind, r.status, coalesce(r.done_via, '-'), p.refunded_amount FROM refunds r JOIN payments p ON p.id = r.payment_id ORDER BY r.created_at`)).toBe(
    ["cancel|done|direct|15000", "partial|rejected|-|0"].join("\n"),
  );
  expect(stack.sql(`SELECT action FROM operation_logs WHERE action LIKE 'order.%' ORDER BY created_at, id`)).toBe(["order.refund", "order.refund"].join("\n"));
});
