import type { Page } from "@playwright/test";
import { adminPost } from "./mailbox";
import { ADMIN_PASSWORD, expect, installSite, loginAdmin, test, watch, type Stack } from "./stack";

/**
 * 3-H2 P3H2-15(a)·(b). 결제 설정이 꺼진 스택이라 교환 차액 환불을 결제사로 보내지 않고(result disabled — 바깥 호출 없음) 차액 결제창도 열지 않는다. 주문과 승인 결제 행은 SQL 로 넣는다(3-H1 shop-returns 꼴, 결제 키 tpay-FAKE-…).
 * 상품의 조합 셋은 옵션 API 로 만든다(shop-storefront 꼴) — 빨강 +2,000(주문한 조합)·파랑 0·검정 +5,000.
 * (a) 비회원이 배송완료 주문의 빨강을 파랑(−2,000원)으로 교환 요청(검정 +3,000원도 고를 수 있음 — 3-H2b) → 관리자 수거 확인 → 교환 완료(재인증) → 교환 차액 환불 「접수」(거부 없음)
 * → 직접 돌려줌(재인증) → 교환 송장 → 배송 완료로 → 손님 「완료」·「교환 차액 환불 · 직접 송금으로 환불됨」·주문 「배송완료」.
 * (b) 빨강을 검정(+3,000원)으로 교환 요청 → 수거 확인 → 교환 완료(재인증 없음) → 차액결제대기·손님 「차액 결제하기」(누르지 않음) → 관리자 차액 직접 받음(재인증) → 교환 송장 → 배송 완료로.
 */

const NO_REAUTH = "DELETE FROM spring_session_attributes WHERE attribute_name = 'ondolithj.reauth_at'";
const EMAIL = "exchange-buyer@ondolith.test";
const ORDER = "20261217-P3HXAAAAA4";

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

/** 설치 → shop → 공개 상품(조합 셋) → 비회원 배송완료 주문(빨강 하나)·승인 결제(SQL). 상품 id 를 돌려준다. */
async function seed(page: Page, stack: Stack) {
  await installSite(page, stack);
  await loginAdmin(page);
  await toShop(page);
  const product = { name: "E2E 머그", slug: "p3h-exchange-mug", description: "도자기 머그", base_price: 12000, category_ids: [] };
  const id = (await (await adminPost(page, "/api/admin/shop/products", 201, product)).json()).id as string;
  await adminPost(page, `/api/admin/shop/products/${id}/options`, 204, { options: [{ name: "색상", values: ["빨강", "파랑", "검정"] }] });
  const detail = await (await page.request.get(`/api/admin/shop/products/${id}`)).json();
  const deltas: Record<string, number> = { 빨강: 2000, 파랑: 0, 검정: 5000 };
  const made = (detail.variants as { id: string; in_options: boolean; option_values: Record<string, string> }[]).filter((v) => v.in_options);
  expect(made).toHaveLength(3);
  const variants = made.map((v) => ({ id: v.id, sku: "", barcode: "", price_delta: deltas[v.option_values["색상"]], hidden: false, stock_delta: 10 }));
  await adminPost(page, `/api/admin/shop/products/${id}/variants`, 204, { variants });
  // 고를 조합·P-512 는 공개 상품만 본다(숨긴 상품은 404)
  await adminPost(page, `/api/admin/shop/products/${id}`, 204, { ...product, is_visible: true });
  const red = made.find((v) => v.option_values["색상"] === "빨강")!.id;

  // 결제 승인은 PG(바깥 호출)라 부르지 않는다 — 비회원 배송완료 주문(방금 배송완료 — 교환 기간 안)·빨강 품목 하나(12,000 + 2,000)·승인 결제를 SQL 로(배송비 3000)
  const order = stack.sql(`INSERT INTO orders (order_no, status, subtotal_amount, discount_amount, shipping_fee, total_amount, orderer_email, orderer_phone, `
    + `receiver_name, receiver_phone, postcode, address1, delivered_at) VALUES ('${ORDER}', 'delivered', 14000, 0, 3000, 17000, '${EMAIL}', `
    + `'01012345678', '홍길동', '01012345678', '01234', '시험시 시험로 1', now()) RETURNING id`).split("\n")[0];
  stack.sql(`INSERT INTO order_items (order_id, product_id, variant_id, product_name, option_label, unit_price, quantity, discount_amount) `
    + `VALUES ('${order}', '${id}', '${red}', 'E2E 머그', '빨강', 14000, 1, 0)`);
  stack.sql(`INSERT INTO payments (order_id, kind, status, pg, payment_key, amount, raw_response, approved_at) `
    + `VALUES ('${order}', 'order', 'approved', 'toss', 'tpay-FAKE-e2e-${ORDER}', 17000, '{"method":"카드"}'::jsonb, now())`);
  return id;
}

test("비회원이 배송완료 주문의 품목을 더 싼 옵션으로 교환 요청하면 관리자가 수거를 확인하고 교환을 마친 뒤(재인증) 차액 환불을 직접 돌려줌으로 닫고 교환 송장과 배송 완료로 끝내면 손님에게 교환 완료·교환 차액 환불·주문 배송완료가 보인다", async ({ page, stack, browser }) => {
  test.setTimeout(420_000);
  const id = await seed(page, stack);

  // 손님(다른 문맥): 비회원 조회 → 교환 요청 — 검정(+3,000원)도 고를 수 있고(3-H2b), 파랑(−2,000원)을 고르면 대화가 차액 환불을 알린다
  const guestContext = await browser.newContext();
  const seen = await watch(guestContext);
  const guest = await guestContext.newPage();
  await guest.goto("/orders/guest");
  await guest.getByRole("textbox", { name: "주문번호" }).fill(ORDER);
  await guest.getByRole("textbox", { name: "주문할 때 쓴 전화번호 또는 이메일" }).fill(EMAIL);
  await guest.getByRole("button", { name: "조회" }).click();
  await guest.waitForURL((u) => u.pathname === `/orders/${ORDER}`);
  await expect(statusOf(guest)).toHaveText("배송완료");
  await guest.getByRole("button", { name: "교환 요청" }).click();
  const form = guest.getByRole("form", { name: "교환 요청" });
  await form.getByRole("radio", { name: "E2E 머그 빨강 (남은 1개)" }).check();
  // 차액 글자의 빼기는 U+2212(difference)
  const blue = form.getByRole("radio", { name: "파랑 −2,000원" });
  await expect(blue).toBeEnabled();
  await expect(form.getByRole("radio", { name: "검정 +3,000원" })).toBeEnabled();
  await blue.check();
  await form.getByRole("textbox", { name: "사유" }).fill("색이 마음에 들지 않아요");
  await form.getByRole("button", { name: "교환 요청" }).click();
  const ask = guest.getByRole("alertdialog", { name: "교환을 요청할까요?" });
  await expect(ask).toContainText("차액 2,000원은 수거 뒤 환불합니다");
  await ask.getByRole("button", { name: "확인" }).click();
  await expect(guest.getByTestId("notice")).toHaveText("교환을 요청했습니다. 수거를 확인한 뒤 교환품을 보냅니다");
  await expect(statusOf(guest)).toHaveText("교환접수");
  const mine = firstLine(guest, "반품·교환 내역");
  await expect(mine.locator(":scope > span").first()).toHaveText(/^접수 · /);
  await expect(mine).toContainText("E2E 머그 빨강 → 파랑 × 1개");
  await expect(mine).toContainText("차액 −2,000원");
  await expect(guest.getByRole("button", { name: "교환 요청" })).toHaveCount(0);
  await guest.setViewportSize({ width: 320, height: 700 });
  expect(await overflow(guest), "/orders/:orderNo").toBeLessThanOrEqual(0);
  await guest.setViewportSize({ width: 1280, height: 720 });

  // 관리자: 수거 확인(본문 없음 — 교환은 귀책·배송비가 없다)
  await page.goto(`/admin/shop/orders/${ORDER}`);
  const ex = firstLine(page, "반품 건");
  await expect(ex).toContainText("E2E 머그 빨강 → 파랑 × 1개");
  await expect(ex).toContainText("차액 −2,000원");
  await expect(ex).toContainText("사유: 색이 마음에 들지 않아요");
  await ex.getByRole("button", { name: "수거 확인" }).click();
  await page.getByRole("alertdialog", { name: "수거를 확인할까요?" }).getByRole("button", { name: "확인" }).click();
  await expect(page.getByTestId("notice")).toHaveText("수거를 확인했습니다");
  await expect(statusOf(page)).toHaveText("교환수거");
  await expect(ex.locator(":scope > span").first()).toHaveText(/^수거 확인 · /);

  // 교환 완료: 음수 차액이라 재인증 — 창을 닫아 두면 같은 대화에 비밀번호 칸이 생긴다 → 결제 설정이 없어 환불은 「접수」로 남고 주문은 교환발송
  stack.sql(NO_REAUTH);
  await ex.getByRole("button", { name: "교환 완료" }).click();
  const complete = page.getByRole("alertdialog", { name: "교환을 마칠까요?" });
  await expect(complete).toContainText("2,000원(품목 몫까지)을 환불하고 발송합니다");
  await complete.getByRole("button", { name: "확인" }).click();
  await complete.getByLabel("관리자 비밀번호 재확인").fill(ADMIN_PASSWORD);
  await complete.getByRole("button", { name: "확인" }).click();
  await expect(page.getByTestId("notice")).toHaveText("교환을 마쳤습니다 — 결제 설정을 확인하세요");
  await expect(statusOf(page)).toHaveText("교환발송");
  await expect(ex.locator(":scope > span").first()).toHaveText(/^발송 · /);
  const row = page.getByRole("table", { name: "환불" }).getByRole("row").nth(1);
  await expect(row).toContainText("교환 차액 환불");
  await expect(row).toContainText("접수");
  await expect(row).toContainText("E2E 머그 빨강 교환 차액 = 2,000원");
  // 교환을 마쳤다 — 교환 차액 환불은 거부가 없다(PX-23)
  await expect(row.getByRole("button", { name: "거부" })).toHaveCount(0);

  // 직접 돌려줌(확인란·사유·재인증) → 닫힘. 교환 차액은 품목 정산 수량을 바꾸지 않아 주문은 교환발송 그대로
  stack.sql(NO_REAUTH);
  await row.getByRole("textbox", { name: "사유" }).fill("계좌 이체로 돌려줌");
  await row.getByRole("checkbox", { name: "PG 밖에서 직접 송금한 것을 확인했습니다" }).check();
  await row.getByRole("button", { name: "직접 돌려줌" }).click();
  const reauth = page.getByRole("alertdialog", { name: "직접 돌려준 것으로 닫을까요?" });
  await reauth.getByLabel("관리자 비밀번호 재확인").fill(ADMIN_PASSWORD);
  await reauth.getByRole("button", { name: "확인" }).click();
  await expect(page.getByTestId("notice")).toHaveText("환불했습니다");
  await expect(row).toContainText("직접 송금으로 환불됨");
  await expect(statusOf(page)).toHaveText("교환발송");

  // 교환 송장(교환발송에서 넣음 — 상태는 그대로) → 배송 완료로(송장이 있어야 한다)
  await page.getByLabel("택배사").selectOption({ label: "CJ대한통운" });
  await page.getByRole("textbox", { name: "송장번호" }).fill("1234-5678-9013");
  await page.getByRole("button", { name: "교환 송장 넣기" }).click();
  await expect(page.getByTestId("notice")).toHaveText("송장을 저장했습니다");
  await expect(page.getByRole("button", { name: "송장 고치기" })).toBeVisible();
  await expect(statusOf(page)).toHaveText("교환발송");
  await page.getByRole("button", { name: "배송 완료로" }).click();
  await page.getByRole("alertdialog", { name: "배송 완료로 바꿀까요?" }).getByRole("button", { name: "확인" }).click();
  await expect(page.getByTestId("notice")).toHaveText("주문 상태를 바꿨습니다");
  await expect(statusOf(page)).toHaveText("배송완료");
  await expect(ex.locator(":scope > span").first()).toHaveText(/^완료 · /);
  await page.setViewportSize({ width: 320, height: 700 });
  expect(await overflow(page), "/admin/shop/orders/:orderNo").toBeLessThanOrEqual(0);
  await page.setViewportSize({ width: 1280, height: 720 });

  // 손님: 교환 「완료」와 그 환불, 교환 차액 환불 · 직접 송금으로 환불됨과 수량 0 품목 줄(Minor 3), 교환 송장, 주문 「배송완료」
  await guest.reload();
  await expect(statusOf(guest)).toHaveText("배송완료");
  await expect(mine.locator(":scope > span").first()).toHaveText(/^완료 · /);
  await expect(mine).toContainText("환불: 직접 송금으로 환불됨");
  const refund = firstLine(guest, "취소·환불 내역");
  await expect(refund.locator(":scope > span").first()).toHaveText("교환 차액 환불 · 직접 송금으로 환불됨");
  await expect(refund).toContainText("E2E 머그 빨강 교환 차액 = 2,000원");
  await expect(guest.getByRole("list", { name: "배송" })).toContainText("교환");
  await guest.setViewportSize({ width: 320, height: 700 });
  expect(await overflow(guest), "/orders/:orderNo").toBeLessThanOrEqual(0);
  seen.check();
  await guestContext.close();

  // 장부: 교환은 settled(차액 −2,000·새 옵션 파랑), 차액 환불은 2,000원 direct·품목 행 수량 0(PX-10), 품목 정산 수량 그대로, 파랑 재고만 1 빠짐(PX-5),
  // 교환 송장은 그 교환에 묶임. 손님 요청은 작업 로그에 남기지 않고, 결제 설정이 꺼진 send 는 줄을 더하지 않는다
  expect(stack.sql(`SELECT kind, status, price_difference, new_option_label FROM returns`)).toBe("exchange|settled|-2000|파랑");
  expect(stack.sql(`SELECT r.kind, r.status, r.done_via, r.amount, p.refunded_amount, i.quantity, i.amount FROM refunds r JOIN payments p ON p.id = r.payment_id `
    + `JOIN refund_items i ON i.refund_id = r.id`)).toBe("exchange|done|direct|2000|2000|0|2000");
  expect(stack.sql(`SELECT settled_quantity FROM order_items`)).toBe("0");
  expect(stack.sql(`SELECT option_values->>'색상', stock FROM product_variants WHERE product_id = '${id}' AND is_visible ORDER BY price_delta`))
    .toBe(["파랑|9", "빨강|10", "검정|10"].join("\n"));
  expect(stack.sql(`SELECT kind, return_id IS NOT NULL FROM shipments`)).toBe("exchange|t");
  expect(stack.sql(`SELECT action FROM operation_logs WHERE action LIKE 'order.%' ORDER BY created_at, id`))
    .toBe(["order.return", "order.return", "order.refund", "order.shipment", "order.transition"].join("\n"));
});

test("차액이_양수인_교환_요청_완료_차액_결제하기_직접_받음_송장_도착", async ({ page, stack, browser }) => {
  test.setTimeout(420_000);
  const id = await seed(page, stack);

  // 손님: 검정(+3,000원)을 고르면 대화가 수거 뒤 결제를 알린다
  const guestContext = await browser.newContext();
  const seen = await watch(guestContext);
  const guest = await guestContext.newPage();
  await guest.goto("/orders/guest");
  await guest.getByRole("textbox", { name: "주문번호" }).fill(ORDER);
  await guest.getByRole("textbox", { name: "주문할 때 쓴 전화번호 또는 이메일" }).fill(EMAIL);
  await guest.getByRole("button", { name: "조회" }).click();
  await guest.waitForURL((u) => u.pathname === `/orders/${ORDER}`);
  await guest.getByRole("button", { name: "교환 요청" }).click();
  const form = guest.getByRole("form", { name: "교환 요청" });
  await form.getByRole("radio", { name: "E2E 머그 빨강 (남은 1개)" }).check();
  await form.getByRole("radio", { name: "검정 +3,000원" }).check();
  await form.getByRole("textbox", { name: "사유" }).fill("검정이 더 좋아요");
  await form.getByRole("button", { name: "교환 요청" }).click();
  const ask = guest.getByRole("alertdialog", { name: "교환을 요청할까요?" });
  await expect(ask).toContainText("차액 3,000원은 수거 뒤 결제합니다");
  await ask.getByRole("button", { name: "확인" }).click();
  await expect(guest.getByTestId("notice")).toHaveText("교환을 요청했습니다. 수거를 확인한 뒤 교환품을 보냅니다");
  const mine = firstLine(guest, "반품·교환 내역");
  await expect(mine).toContainText("E2E 머그 빨강 → 검정 × 1개");
  await expect(mine).toContainText("차액 +3,000원");

  // 관리자: 수거 확인 → 교환 완료(양수 차액은 돈이 나가지 않아 재인증 없음) → 차액결제대기
  await page.goto(`/admin/shop/orders/${ORDER}`);
  const ex = firstLine(page, "반품 건");
  await ex.getByRole("button", { name: "수거 확인" }).click();
  await page.getByRole("alertdialog", { name: "수거를 확인할까요?" }).getByRole("button", { name: "확인" }).click();
  await expect(page.getByTestId("notice")).toHaveText("수거를 확인했습니다");
  await ex.getByRole("button", { name: "교환 완료" }).click();
  const complete = page.getByRole("alertdialog", { name: "교환을 마칠까요?" });
  await expect(complete).toContainText("손님이 차액 3,000원을 결제하면 발송합니다");
  await complete.getByRole("button", { name: "확인" }).click();
  await expect(page.getByTestId("notice")).toHaveText("교환을 마쳤습니다");
  await expect(statusOf(page)).toHaveText("차액결제대기");
  await expect(ex.locator(":scope > span").first()).toHaveText(/^차액 결제 대기 · /);

  // 손님: 차액 결제 대기와 「차액 결제하기」 — 결제 설정이 꺼진 스택이라 누르지 않는다(결제창은 미실행)
  await guest.reload();
  await expect(statusOf(guest)).toHaveText("차액결제대기");
  await expect(mine.locator(":scope > span").first()).toHaveText(/^차액 결제 대기 · /);
  await expect(mine.getByRole("button", { name: "차액 결제하기" })).toBeVisible();
  await guest.setViewportSize({ width: 320, height: 700 });
  expect(await overflow(guest), "/orders/:orderNo").toBeLessThanOrEqual(0);
  await guest.setViewportSize({ width: 1280, height: 720 });

  // 차액 직접 받음(사유·확인란·재인증 — ask 가 없어 재인증 창이 남아 있으면 대화 없이 보낸다) → 교환발송
  stack.sql(NO_REAUTH);
  await ex.getByRole("textbox", { name: "사유", exact: true }).fill("계좌 이체로 받음");
  await ex.getByRole("checkbox", { name: "PG 밖에서 차액을 받은 것을 확인했습니다" }).check();
  await page.setViewportSize({ width: 320, height: 700 });
  expect(await overflow(page), "/admin/shop/orders/:orderNo").toBeLessThanOrEqual(0);
  await page.setViewportSize({ width: 1280, height: 720 });
  await ex.getByRole("button", { name: "차액 직접 받음" }).click();
  const direct = page.getByRole("alertdialog", { name: "차액을 직접 받은 것으로 적을까요?" });
  await direct.getByLabel("관리자 비밀번호 재확인").fill(ADMIN_PASSWORD);
  await direct.getByRole("button", { name: "확인" }).click();
  await expect(page.getByTestId("notice")).toHaveText("차액을 직접 받은 것으로 적었습니다");
  await expect(statusOf(page)).toHaveText("교환발송");
  await expect(ex.locator(":scope > span").first()).toHaveText(/^발송 · /);

  // 교환 송장 → 배송 완료로
  await page.getByLabel("택배사").selectOption({ label: "CJ대한통운" });
  await page.getByRole("textbox", { name: "송장번호" }).fill("1234-5678-9014");
  await page.getByRole("button", { name: "교환 송장 넣기" }).click();
  await expect(page.getByTestId("notice")).toHaveText("송장을 저장했습니다");
  await page.getByRole("button", { name: "배송 완료로" }).click();
  await page.getByRole("alertdialog", { name: "배송 완료로 바꿀까요?" }).getByRole("button", { name: "확인" }).click();
  await expect(page.getByTestId("notice")).toHaveText("주문 상태를 바꿨습니다");
  await expect(statusOf(page)).toHaveText("배송완료");
  await expect(ex.locator(":scope > span").first()).toHaveText(/^완료 · /);

  // 손님: 교환 「완료」, 주문 「배송완료」, 「차액 결제하기」 없음
  await guest.reload();
  await expect(statusOf(guest)).toHaveText("배송완료");
  await expect(mine.locator(":scope > span").first()).toHaveText(/^완료 · /);
  await expect(guest.getByRole("button", { name: "차액 결제하기" })).toHaveCount(0);
  seen.check();
  await guestContext.close();

  // 장부: 직접 받음은 결제·환불 행을 만들지 않는다. 교환은 settled(+3,000·검정), 검정 재고만 1 빠짐, 직접 받음은 금액·사유와 함께 order.return 한 줄
  expect(stack.sql(`SELECT count(*) FROM payments WHERE kind = 'exchange_diff'`)).toBe("0");
  expect(stack.sql(`SELECT count(*) FROM refunds`)).toBe("0");
  expect(stack.sql(`SELECT kind, status, price_difference, new_option_label FROM returns`)).toBe("exchange|settled|3000|검정");
  expect(stack.sql(`SELECT option_values->>'색상', stock FROM product_variants WHERE product_id = '${id}' AND is_visible ORDER BY price_delta`))
    .toBe(["파랑|10", "빨강|10", "검정|9"].join("\n"));
  expect(stack.sql(`SELECT action, split_part(summary, ' · ', 1), split_part(summary, ' · ', 2) FROM operation_logs WHERE summary LIKE '차액 직접 받음%'`))
    .toBe("order.return|차액 직접 받음 3000|계좌 이체로 받음");
  expect(stack.sql(`SELECT action FROM operation_logs WHERE action LIKE 'order.%' ORDER BY created_at, id`))
    .toBe(["order.return", "order.return", "order.return", "order.shipment", "order.transition"].join("\n"));
});
