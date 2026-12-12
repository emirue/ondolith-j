import type { Page } from "@playwright/test";
import { adminPost } from "./mailbox";
import { ADMIN_EMAIL, ADMIN_PASSWORD, expect, hasStorefront, installSite, login, loginAdmin, scripts, STOREFRONT_MARKS, test, watch } from "./stack";

/**
 * 3-B P3B-22·23. 실제 jar 위에서 손님(익명 문맥)이 공개 상품을 찾아 담고, 로그인하면 회원 장바구니에 합쳐진다.
 * cms 방문자는 쇼핑몰 표지가 든 JS 를 받지 않는다. 모든 문맥이 CSP 예외를 받지 않는다(기본 문맥은 guard, 새 문맥은 watch).
 * shop 전환·데이터는 관리 API 로 한다(계획 해석 13) — 로그인 직후라 재인증 창이 열려 있다.
 */

const MEMBER = "shop-member@ondolith.test";

/** 관리자 세션으로 shop 으로 바꾸고 다시 뜰 때까지 기다린다(3-A2 해석 11). 다시 뜨는 동안 /api/site 는 연결이 끊기거나 5xx 다. */
async function toShop(page: Page) {
  await adminPost(page, "/api/admin/site-type", 202, { type: "shop" });
  await expect.poll(async () => {
    const r = await page.request.get("/api/site").catch(() => null);
    return r?.ok() ? (await r.json()).type : null;
  }, { timeout: 60_000 }).toBe("shop");
}

test("쇼핑몰 손님이 부모 카테고리에서 자식 카테고리 상품을 찾아 옵션을 골라 담고, 장바구니에서 수량을 바꾸고, 로그인하면 그 줄이 회원 장바구니에 있으며, 320px 에서 가로 스크롤이 없다", async ({ page, stack, browser }) => {
  test.setTimeout(240_000);
  await installSite(page, stack);
  await loginAdmin(page);
  await toShop(page);

  // 카테고리 옷 > 셔츠, 상품은 자식(셔츠)에만 단다. 옵션 색상·사이즈 각 둘 → 조합 넷에 재고 10, 그다음 공개
  const created = async (url: string, data: object) => (await (await adminPost(page, url, 201, data)).json()).id as string;
  const clothes = await created("/api/admin/shop/categories", { name: "옷", slug: "clothes", sort_order: 0 });
  const shirts = await created("/api/admin/shop/categories", { name: "셔츠", slug: "shirts", parent_id: clothes, sort_order: 0 });
  const product = { name: "E2E 셔츠", slug: "e2e-shirt", description: "부드러운 셔츠", base_price: 12000, category_ids: [shirts] };
  const id = await created("/api/admin/shop/products", product);
  await adminPost(page, `/api/admin/shop/products/${id}/options`, 204, { options: [{ name: "색상", values: ["빨강", "파랑"] }, { name: "사이즈", values: ["S", "M"] }] });
  const detail = await (await page.request.get(`/api/admin/shop/products/${id}`)).json();
  const variants = (detail.variants as { id: string; in_options: boolean }[]).filter((v) => v.in_options)
    .map((v) => ({ id: v.id, sku: "", barcode: "", price_delta: 0, hidden: false, stock_delta: 10 }));
  expect(variants).toHaveLength(4);
  await adminPost(page, `/api/admin/shop/products/${id}/variants`, 204, { variants });
  await adminPost(page, `/api/admin/shop/products/${id}`, 204, { ...product, is_visible: true });
  // 회원은 SQL 로(boards.spec 꼴): admin 의 해시를 복사한 인증한 계정
  expect(stack.sql(`INSERT INTO users (email, password_hash, display_name, email_verified_at) SELECT '${MEMBER}', password_hash, '회원', now() `
    + `FROM users WHERE email = '${ADMIN_EMAIL}'`)).toBe("INSERT 0 1");

  // 익명 손님: /shop → 부모 카테고리 → 상세 → 빨강·S 두 개 담기
  const guestContext = await browser.newContext();
  const seen = await watch(guestContext);
  const guest = await guestContext.newPage();
  await guest.goto("/shop");
  await expect(guest.getByRole("heading", { level: 1, name: "상품" })).toBeVisible();
  const bar = guest.getByRole("navigation", { name: "쇼핑몰" });
  await expect(bar.getByRole("link", { name: "장바구니 (0)" })).toBeVisible();
  await bar.getByRole("link", { name: "옷", exact: true }).click();
  await expect(guest.getByRole("heading", { level: 1, name: "옷" })).toBeVisible();
  await guest.getByRole("list", { name: "상품 목록" }).getByRole("link", { name: "E2E 셔츠" }).click();
  await expect(guest.getByRole("heading", { level: 1, name: "E2E 셔츠" })).toBeVisible();
  await guest.getByLabel("색상").selectOption("빨강");
  await guest.getByLabel("사이즈").selectOption("S");
  await expect(guest.getByText("재고 10개")).toBeVisible();
  await guest.getByRole("spinbutton", { name: "수량" }).fill("2");
  await guest.getByRole("button", { name: "장바구니에 담기" }).click();
  await expect(guest.getByTestId("notice")).toHaveText("장바구니에 담았습니다");
  await bar.getByRole("link", { name: "장바구니 (1)" }).click();

  // 장바구니에서 3 으로 바꾼다 → 합계
  await expect(guest.getByRole("heading", { level: 1, name: "장바구니" })).toBeVisible();
  const quantity = guest.getByRole("spinbutton", { name: "E2E 셔츠 빨강 / S 수량" });
  await expect(quantity).toHaveValue("2");
  await quantity.fill("3");
  await guest.getByRole("button", { name: "E2E 셔츠 빨강 / S 수량 변경" }).click();
  await expect(guest.getByTestId("notice")).toHaveText("수량을 바꿨습니다");
  await expect(guest.getByText("상품 합계 36,000원")).toBeVisible();

  // 같은 문맥에서 회원으로 로그인하면 그 줄이 회원 장바구니에 있다(병합)
  expect(await login(guest, MEMBER, ADMIN_PASSWORD)).toBe(204);
  await guest.goto("/cart");
  await expect(guest.getByRole("spinbutton", { name: "E2E 셔츠 빨강 / S 수량" })).toHaveValue("3");
  expect(stack.sql(`SELECT ci.quantity FROM cart_items ci JOIN carts c ON c.id = ci.cart_id JOIN users u ON u.id = c.user_id WHERE u.email = '${MEMBER}'`)).toBe("3");
  expect(stack.sql("SELECT count(*) FROM carts WHERE user_id IS NULL")).toBe("0");

  // 320px: 목록·상세·장바구니
  await guest.setViewportSize({ width: 320, height: 700 });
  const overflow = () => guest.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  await guest.goto("/shop");
  await expect(guest.getByRole("list", { name: "상품 목록" }).getByRole("link", { name: "E2E 셔츠" })).toBeVisible();
  expect(await overflow(), "/shop").toBeLessThanOrEqual(0);
  await guest.goto("/shop/p/e2e-shirt");
  await expect(guest.getByRole("button", { name: "장바구니에 담기" })).toBeVisible();
  expect(await overflow(), "/shop/p/e2e-shirt").toBeLessThanOrEqual(0);
  await guest.goto("/cart");
  await expect(guest.getByRole("button", { name: "E2E 셔츠 빼기" })).toBeVisible();
  expect(await overflow(), "/cart").toBeLessThanOrEqual(0);
  seen.check();
  await guestContext.close();
});

test("cms 사이트의 익명 방문은 쇼핑몰 표지가 든 JS 를 받지 않고, shop 사이트의 상세는 표지마다 받는다", async ({ page, stack, browser }) => {
  test.setTimeout(240_000);
  await installSite(page, stack);
  await loginAdmin(page);
  await adminPost(page, "/api/admin/boards", 201, { name: "E2E 게시판", slug: "e2e", skin: "default", per_page: 20, preset: "public" });

  // cms: 홈·게시판·쇼핑몰 주소 여섯(3-C 의 주문서·약관 보기, 3-D 의 결제 성공 화면 포함). 쇼핑몰 주소는 찾을 수 없음이다.
  // 결제 문서 /pay.html 은 SPA 밖의 입구라 shop-payment.spec 이 따로 본다(3-D 계획 해석 13)
  const visitor = await browser.newContext();
  const seen = await watch(visitor);
  const cmsJs = scripts(visitor);
  const v = await visitor.newPage();
  await v.goto("/");
  await expect(v.getByRole("heading", { name: "E2E 사이트" })).toBeVisible();
  await v.goto("/board/e2e");
  await expect(v.getByRole("heading", { level: 1, name: "E2E 게시판" })).toBeVisible();
  for (const path of ["/shop", "/shop/p/x", "/cart", "/checkout", "/shop/terms/x", "/checkout/success"]) {
    await v.goto(path);
    await expect(v.getByRole("heading", { level: 1, name: "찾을 수 없습니다" }), path).toBeVisible();
  }
  await v.waitForLoadState("networkidle");
  const cms = await cmsJs();
  expect(cms.length, "내려받은 JS").toBeGreaterThan(0);
  expect(cms.filter(hasStorefront).length, "쇼핑몰 표지가 든 cms JS").toBe(0);
  seen.check();
  await visitor.close();

  // 반대 단언: 같은 빌드의 shop 상세는 표지마다 그 표지가 든 JS 를 받는다 — 위의 0 이 뜻이 있다
  await toShop(page);
  const shopper = await browser.newContext();
  const shopperSeen = await watch(shopper);
  const shopJs = scripts(shopper);
  const s = await shopper.newPage();
  await s.goto("/shop/p/x");
  await expect(s.getByRole("navigation", { name: "쇼핑몰" })).toBeVisible();
  await expect(s.getByRole("heading", { level: 1, name: "찾을 수 없습니다" })).toBeVisible();
  await s.waitForLoadState("networkidle");
  const shop = await shopJs();
  for (const mark of STOREFRONT_MARKS) expect(shop.some((js) => js.includes(mark)), mark).toBe(true);
  shopperSeen.check();
  await shopper.close();
});
