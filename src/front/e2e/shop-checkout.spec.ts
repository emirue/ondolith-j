import type { Page } from "@playwright/test";
import { adminPost } from "./mailbox";
import { ADMIN_PASSWORD, expect, installSite, loginAdmin, test, watch } from "./stack";

/**
 * 3-C P3C-23. 실제 jar 위에서 손님(익명 문맥)이 담은 상품을 주문서에서 받는 분·필수 약관을 채워 주문하면 접수 패널에 주문번호가 보인다.
 * 주문 행·재고 감소·동의 행 둘을 SQL 로 본다. 「본문 보기」는 새 창이고, 320px 에서 주문서·약관 보기의 가로 스크롤이 없다. 손님 문맥의 CSP 위반이 0이다.
 * shop 전환·상품·약관·배송비는 관리 API 로 한다(계획 해석 12) — 로그인 직후라 재인증 창이 열려 있다.
 */

/** 관리자 세션으로 shop 으로 바꾸고 다시 뜰 때까지 기다린다(3-A2 해석 11). 다시 뜨는 동안 /api/site 는 연결이 끊기거나 5xx 다. */
async function toShop(page: Page) {
  await adminPost(page, "/api/admin/site-type", 202, { type: "shop" });
  await expect.poll(async () => {
    const r = await page.request.get("/api/site").catch(() => null);
    return r?.ok() ? (await r.json()).type : null;
  }, { timeout: 60_000 }).toBe("shop");
}

test("쇼핑몰 손님이 담은 상품을 주문서에서 받는 분·필수 약관을 채워 주문하면 접수 패널에 주문번호가 보이고, 주문 행·재고 감소·동의 둘이 남으며, 320px 에서 가로 스크롤이 없다", async ({ page, stack, browser }) => {
  test.setTimeout(240_000);
  await installSite(page, stack);
  await loginAdmin(page);
  await toShop(page);
  // 3-D: 결제 사용 안 함이면 주문서·주문 생성이 503 이다(PD-9) — 누가 봐도 가짜인 키로 결제 설정을 저장한다(저장은 바깥 호출이 없다)
  await adminPost(page, "/api/admin/reauth", 204, { password: ADMIN_PASSWORD });
  await adminPost(page, "/api/admin/shop/payment", 204, { provider: "toss", client_key: "test_ck_FAKE00000000000000", secret_key: "test_sk_FAKE00000000000000" });

  // 옵션 없는 상품(조합 {} 하나)에 재고 10, 12,000원, 공개. 약관 필수 하나·선택 하나(시행 지금), 배송비 3,000·기준 50,000
  const product = { name: "E2E 머그", slug: "e2e-mug", description: "도자기 머그", base_price: 12000, category_ids: [] };
  const id = (await (await adminPost(page, "/api/admin/shop/products", 201, product)).json()).id as string;
  const detail = await (await page.request.get(`/api/admin/shop/products/${id}`)).json();
  const variants = (detail.variants as { id: string; in_options: boolean }[]).filter((v) => v.in_options)
    .map((v) => ({ id: v.id, sku: "", barcode: "", price_delta: 0, hidden: false, stock_delta: 10 }));
  expect(variants).toHaveLength(1);
  await adminPost(page, `/api/admin/shop/products/${id}/variants`, 204, { variants });
  await adminPost(page, `/api/admin/shop/products/${id}`, 204, { ...product, is_visible: true });
  const terms = async (kind: string, required: boolean) =>
    (await (await adminPost(page, "/api/admin/shop/terms", 201, { kind, version: "1.0", body: `${kind} 본문\n둘째 줄`, effective_at: null, is_required: required })).json()).id as string;
  const required = await terms("이용약관", true);
  await terms("마케팅 수신", false);
  await adminPost(page, "/api/admin/shop/policy", 204, { shipping_flat_fee: 3000, shipping_free_threshold: 50000 });

  // 익명 손님: 상세에서 2개 담기 → 장바구니 「주문하기」 → 주문서
  const guestContext = await browser.newContext();
  const seen = await watch(guestContext);
  const guest = await guestContext.newPage();
  await guest.goto("/shop/p/e2e-mug");
  await expect(guest.getByRole("heading", { level: 1, name: "E2E 머그" })).toBeVisible();
  await guest.getByRole("spinbutton", { name: "수량" }).fill("2");
  await guest.getByRole("button", { name: "장바구니에 담기" }).click();
  await expect(guest.getByTestId("notice")).toHaveText("장바구니에 담았습니다");
  await guest.goto("/cart");
  await guest.getByRole("link", { name: "주문하기" }).click();
  await expect(guest.getByRole("heading", { level: 1, name: "주문서" })).toBeVisible();
  await expect(guest.getByText("상품 합계 24,000원")).toBeVisible();
  await expect(guest.getByText("배송비 3,000원")).toBeVisible();
  await expect(guest.getByText("결제 금액 27,000원")).toBeVisible();

  // 320px: 폼이 그려진 주문서(주문한 뒤에는 빈 안내라 그 전에 잰다)
  await guest.setViewportSize({ width: 320, height: 700 });
  const overflow = (p: Page) => p.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  await expect(guest.getByRole("button", { name: "주문하기" })).toBeVisible();
  expect(await overflow(guest), "/checkout").toBeLessThanOrEqual(0);

  const orderer = guest.getByRole("group", { name: "주문하는 분" });
  await orderer.getByRole("textbox", { name: "이메일" }).fill("guest-buyer@ondolith.test");
  await orderer.getByRole("textbox", { name: "전화" }).fill("010-0000-0000");
  const receiver = guest.getByRole("group", { name: "받는 분" });
  await receiver.getByRole("textbox", { name: "이름" }).fill("시험 손님");
  await receiver.getByRole("textbox", { name: "전화" }).fill("010-0000-0000");
  await receiver.getByRole("textbox", { name: "우편번호" }).fill("01234");
  await receiver.getByRole("textbox", { name: "주소", exact: true }).fill("시험시 시험로 1");
  await guest.getByRole("checkbox", { name: "[필수] 이용약관 (1.0)" }).check();
  await guest.getByRole("checkbox", { name: "[선택] 마케팅 수신 (1.0)" }).check();

  // 「본문 보기」는 새 창이고 쓰던 주문서가 남는다. 새 창도 320px 에서 가로 스크롤이 없다
  const [terms1] = await Promise.all([guestContext.waitForEvent("page"), guest.getByRole("link", { name: "이용약관 (1.0) 본문 보기" }).click()]);
  await expect(terms1.getByRole("heading", { level: 1, name: "이용약관 (1.0)" })).toBeVisible();
  expect(new URL(terms1.url()).pathname).toBe(`/shop/terms/${required}`);
  await terms1.setViewportSize({ width: 320, height: 700 });
  expect(await overflow(terms1), "/shop/terms").toBeLessThanOrEqual(0);
  await terms1.close();
  await expect(receiver.getByRole("textbox", { name: "이름" })).toHaveValue("시험 손님");

  await guest.getByRole("button", { name: "주문하기" }).click();
  const panel = guest.getByRole("status", { name: "주문을 접수했습니다" });
  await expect(panel).toBeVisible();
  await expect(panel).toContainText("결제 금액 27,000원");
  const orderNo = (await panel.textContent())?.match(/주문번호 (\d{8}-[34679ACDEFGHJKMNPQRTUVWXY]{10})/)?.[1];
  expect(orderNo, "주문번호").toBeTruthy();
  // 3-D PD-24 가 3-C R-19 를 바꿨다 — 접수 패널에 「결제하기」 하나
  await expect(guest.getByRole("button", { name: /결제/ })).toHaveText(["결제하기"]);

  expect(stack.sql(`SELECT status, subtotal_amount, shipping_fee, total_amount, orderer_email, orderer_phone, postcode, user_id IS NULL FROM orders WHERE order_no = '${orderNo}'`))
    .toBe("payment_pending|24000|3000|27000|guest-buyer@ondolith.test|01000000000|01234|t");
  expect(stack.sql(`SELECT stock FROM product_variants WHERE product_id = '${id}'`)).toBe("8");
  expect(stack.sql(`SELECT count(*) FROM order_agreements a JOIN orders o ON o.id = a.order_id WHERE o.order_no = '${orderNo}'`)).toBe("2");
  expect(stack.sql("SELECT count(*) FROM cart_items")).toBe("0");
  seen.check();
  await guestContext.close();
});
