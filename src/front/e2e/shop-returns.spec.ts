import type { Page } from "@playwright/test";
import { adminPost } from "./mailbox";
import { ADMIN_PASSWORD, expect, installSite, loginAdmin, test, watch } from "./stack";

/**
 * 3-H1 P3H-16. 결제 설정이 꺼진 스택이라 반품 환불을 결제사로 보내지 않는다(result disabled — 바깥 호출 없음). 주문과 승인 결제 행은 SQL 로 넣는다(3-G shop-refunds 꼴, 결제 키 tpay-FAKE-…).
 * 비회원이 배송완료 주문의 반품을 요청 → 관리자 수거 확인(구매자 — A-512 차감 3,000원) → 환불 확정(재인증) → 환불 행 「접수」(거부 없음) → 직접 돌려줌(재인증)
 * → 손님 「반품 환불 · 직접 송금으로 환불됨」·반품 「환불로 넘김」·주문 「환불」(전 품목 — 종료 판정은 3-G PG-15 하나).
 */

const NO_REAUTH = "DELETE FROM spring_session_attributes WHERE attribute_name = 'ondolithj.reauth_at'";
const EMAIL = "return-buyer@ondolith.test";
const ORDER = "20261216-P3HEAAAAA3";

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
const firstLine = (p: Page, list: string) => p.getByRole("list", { name: list }).locator(":scope > li").first();

test("비회원이 배송완료 주문의 반품을 요청하면 관리자가 구매자 귀책으로 수거를 확인하고 환불을 확정(재인증)한 뒤 직접 돌려줌으로 닫으면 손님에게 반품 환불·환불로 넘김·주문 환불이 보인다", async ({ page, stack, browser }) => {
  test.setTimeout(420_000);
  await installSite(page, stack);
  await loginAdmin(page);
  await toShop(page);
  const product = { name: "E2E 머그", slug: "p3h-mug", description: "도자기 머그", base_price: 12000, category_ids: [] };
  const id = (await (await adminPost(page, "/api/admin/shop/products", 201, product)).json()).id as string;
  const detail = await (await page.request.get(`/api/admin/shop/products/${id}`)).json();
  const variants = (detail.variants as { id: string; in_options: boolean }[]).filter((v) => v.in_options)
    .map((v) => ({ id: v.id, sku: "", barcode: "", price_delta: 0, hidden: false, stock_delta: 10 }));
  await adminPost(page, `/api/admin/shop/products/${id}/variants`, 204, { variants });
  const variant = variants[0].id;
  // A-512: 반품 배송비는 환불에서 3,000원 뺀다(수거 확인 때 반품 행에 옮겨 적힌다)
  await adminPost(page, "/api/admin/shop/policy", 204, { shipping_flat_fee: 3000, shipping_free_threshold: 50000, order_return_fee_policy: "deduct", order_return_fee_amount: 3000 });

  // 결제 승인은 PG(바깥 호출)라 부르지 않는다 — 비회원 배송완료 주문(방금 배송완료 — 반품 기간 안)·품목 하나·승인 결제를 SQL 로(배송비 3000)
  const order = stack.sql(`INSERT INTO orders (order_no, status, subtotal_amount, discount_amount, shipping_fee, total_amount, orderer_email, orderer_phone, `
    + `receiver_name, receiver_phone, postcode, address1, delivered_at) VALUES ('${ORDER}', 'delivered', 12000, 0, 3000, 15000, '${EMAIL}', `
    + `'01012345678', '홍길동', '01012345678', '01234', '시험시 시험로 1', now()) RETURNING id`).split("\n")[0];
  stack.sql(`INSERT INTO order_items (order_id, product_id, variant_id, product_name, option_label, unit_price, quantity, discount_amount) `
    + `VALUES ('${order}', '${id}', '${variant}', 'E2E 머그', '', 12000, 1, 0)`);
  stack.sql(`INSERT INTO payments (order_id, kind, status, pg, payment_key, amount, raw_response, approved_at) `
    + `VALUES ('${order}', 'order', 'approved', 'toss', 'tpay-FAKE-e2e-${ORDER}', 15000, '{"method":"카드"}'::jsonb, now())`);

  // 손님(다른 문맥): 비회원 조회 → 반품 요청(묻는 대화) → 반품 내역 「접수」·주문 「반품접수」
  const guestContext = await browser.newContext();
  const seen = await watch(guestContext);
  const guest = await guestContext.newPage();
  await guest.goto("/orders/guest");
  await guest.getByRole("textbox", { name: "주문번호" }).fill(ORDER);
  await guest.getByRole("textbox", { name: "주문할 때 쓴 전화번호 또는 이메일" }).fill(EMAIL);
  await guest.getByRole("button", { name: "조회" }).click();
  await guest.waitForURL((u) => u.pathname === `/orders/${ORDER}`);
  await expect(statusOf(guest)).toHaveText("배송완료");
  await guest.getByRole("button", { name: "반품 요청" }).click();
  const form = guest.getByRole("form", { name: "반품 요청" });
  await form.getByRole("spinbutton", { name: "E2E 머그 (남은 1개)" }).fill("1");
  await form.getByRole("textbox", { name: "사유" }).fill("사이즈가 안 맞아요");
  await form.getByRole("button", { name: "반품 요청" }).click();
  const ask = guest.getByRole("alertdialog", { name: "반품을 요청할까요?" });
  await expect(ask).toContainText("수거를 확인한 뒤 환불합니다");
  await ask.getByRole("button", { name: "확인" }).click();
  await expect(guest.getByTestId("notice")).toHaveText("반품을 요청했습니다. 수거를 확인한 뒤 환불합니다");
  await expect(statusOf(guest)).toHaveText("반품접수");
  await expect(firstLine(guest, "반품·교환 내역").locator(":scope > span").first()).toHaveText(/^접수 · /);
  await expect(guest.getByRole("button", { name: "반품 요청" })).toHaveCount(0);
  await guest.setViewportSize({ width: 320, height: 700 });
  expect(await overflow(guest), "/orders/:orderNo").toBeLessThanOrEqual(0);
  await guest.setViewportSize({ width: 1280, height: 720 });

  // 관리자: 수거 확인(구매자) — 대화가 귀책과 뺄 배송비를 보인다 → 환불 예정 9,000원(12,000 − 3,000)
  await page.goto(`/admin/shop/orders/${ORDER}`);
  const ret = firstLine(page, "반품 건");
  await expect(ret).toContainText("사유: 사이즈가 안 맞아요");
  await ret.getByRole("combobox", { name: "귀책" }).selectOption("buyer");
  await ret.getByRole("button", { name: "수거 확인" }).click();
  const collect = page.getByRole("alertdialog", { name: "수거를 확인할까요?" });
  await expect(collect).toContainText("귀책: 구매자 — 반품 배송비 3,000원을 환불에서 뺍니다");
  await collect.getByRole("button", { name: "확인" }).click();
  await expect(page.getByTestId("notice")).toHaveText("수거를 확인했습니다");
  await expect(statusOf(page)).toHaveText("반품수거");
  await expect(ret).toContainText("귀책: 구매자 · 반품 배송비 3,000원(환불에서 뺌)");
  await expect(ret).toContainText("환불 예정 9,000원");

  // 환불 확정: 재인증 창을 닫아 두면 같은 대화에 비밀번호 칸이 생기고 환불 예정액이 남는다 → 결제 설정이 없어 환불은 「접수」로 남는다
  stack.sql(NO_REAUTH);
  await ret.getByRole("button", { name: "환불 확정" }).click();
  const settle = page.getByRole("alertdialog", { name: "환불을 확정할까요?" });
  await expect(settle).toContainText("환불 예정 9,000원");
  await settle.getByRole("button", { name: "확인" }).click();
  await settle.getByLabel("관리자 비밀번호 재확인").fill(ADMIN_PASSWORD);
  await expect(settle).toContainText("환불 예정 9,000원");
  await settle.getByRole("button", { name: "확인" }).click();
  await expect(page.getByTestId("notice")).toHaveText("환불을 확정했습니다 — 결제 설정을 확인하세요");
  await expect(statusOf(page)).toHaveText("배송완료");
  await expect(ret.locator(":scope > span").first()).toHaveText(/^환불로 넘김 · /);
  const row = page.getByRole("table", { name: "환불" }).getByRole("row").nth(1);
  await expect(row).toContainText("반품 환불");
  await expect(row).toContainText("접수");
  await expect(row).toContainText("9,000원");
  // 물건을 받았다 — 반품 환불은 거부가 없다(PH-11)
  await expect(row.getByRole("button", { name: "거부" })).toHaveCount(0);

  // 직접 돌려줌(확인란·사유·재인증) → 닫힘. 전 품목이라 3-G 종료 판정이 주문을 「환불」로 옮긴다
  stack.sql(NO_REAUTH);
  await row.getByRole("textbox", { name: "사유" }).fill("계좌 이체로 돌려줌");
  await row.getByRole("checkbox", { name: "PG 밖에서 직접 송금한 것을 확인했습니다" }).check();
  await row.getByRole("button", { name: "직접 돌려줌" }).click();
  const reauth = page.getByRole("alertdialog", { name: "직접 돌려준 것으로 닫을까요?" });
  await reauth.getByLabel("관리자 비밀번호 재확인").fill(ADMIN_PASSWORD);
  await reauth.getByRole("button", { name: "확인" }).click();
  await expect(page.getByTestId("notice")).toHaveText("환불했습니다");
  await expect(row).toContainText("직접 송금으로 환불됨");
  await expect(statusOf(page)).toHaveText("환불");
  await page.setViewportSize({ width: 320, height: 700 });
  expect(await overflow(page), "/admin/shop/orders/:orderNo").toBeLessThanOrEqual(0);
  await page.setViewportSize({ width: 1280, height: 720 });

  // 손님: 반품 환불 · 직접 송금으로 환불됨, 반품 「환불로 넘김」과 배송비 줄, 주문 「환불」
  await guest.reload();
  await expect(statusOf(guest)).toHaveText("환불");
  await expect(firstLine(guest, "취소·환불 내역").locator(":scope > span").first()).toHaveText("반품 환불 · 직접 송금으로 환불됨");
  const mine = firstLine(guest, "반품·교환 내역");
  await expect(mine.locator(":scope > span").first()).toHaveText(/^환불로 넘김 · /);
  await expect(mine).toContainText("반품 배송비 3,000원을 빼고 환불합니다");
  await expect(mine).toContainText("환불: 직접 송금으로 환불됨");
  await guest.setViewportSize({ width: 320, height: 700 });
  expect(await overflow(guest), "/orders/:orderNo").toBeLessThanOrEqual(0);
  seen.check();
  await guestContext.close();

  // 장부: 반품은 settled(구매자·차감 3000), 환불은 9,000원 direct, 품목 몫은 배송비를 빼기 전 12,000원(PH-9). 손님 요청은 작업 로그에 남기지 않는다
  expect(stack.sql(`SELECT status, fault, fee_policy, fee_amount FROM returns`)).toBe("settled|buyer|deduct|3000");
  expect(stack.sql(`SELECT r.kind, r.status, r.done_via, r.amount, p.refunded_amount, i.quantity, i.amount FROM refunds r JOIN payments p ON p.id = r.payment_id `
    + `JOIN refund_items i ON i.refund_id = r.id`)).toBe("return|done|direct|9000|9000|1|12000");
  expect(stack.sql(`SELECT action FROM operation_logs WHERE action LIKE 'order.%' ORDER BY created_at, id`)).toBe(["order.return", "order.return", "order.refund"].join("\n"));
});
