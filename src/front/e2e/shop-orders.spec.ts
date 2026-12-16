import type { Page } from "@playwright/test";
import { adminPost } from "./mailbox";
import { ADMIN_PASSWORD, expect, installSite, loginAdmin, test, watch } from "./stack";

/**
 * 3-F P3F-19. 실제 jar 위에서 비회원이 주문하고, 다른 문맥에서 바닥글 「비회원 주문 조회」로 그 주문을 연다(가린 이름). 관리자가 주문 상세에서
 * 배송 준비 → 송장 cj(발송) → 배송 완료로 옮기는 사이 손님 상세에 배송 조회 링크가 생기고, 손님이 구매확정한다. 그 뒤(주문이 모두 종료 상태) cms 로 돌리면
 * 관리자 메뉴에 「주문」이 남고 상세에 단추가 없으며 /orders/guest 는 찾을 수 없다.
 * 결제 승인은 PG(바깥 호출)라 부르지 않는다 — 주문을 SQL 로 결제완료로 옮긴다(가짜 PG 대신, 승인 경로는 3-D 시험이 본다). 택배사 링크는 주소만 보고 누르지 않는다(외부 호출 금지).
 */

const NO = /주문번호 (\d{8}-[34679ACDEFGHJKMNPQRTUVWXY]{10})/;
const CJ = "https://trace.cjlogistics.com/next/tracking.html?wblNo=1234-5678-9012";
const BUTTONS = ["배송 준비로", "발송 처리", "송장 고치기", "배송 완료로"];

/** 관리자 세션으로 유형을 바꾸고 다시 뜰 때까지 기다린다(3-A2 해석 11). 다시 뜨는 동안 /api/site 는 연결이 끊기거나 5xx 다. */
async function switchType(page: Page, type: "shop" | "cms") {
  await adminPost(page, "/api/admin/reauth", 204, { password: ADMIN_PASSWORD });
  await adminPost(page, "/api/admin/site-type", 202, { type });
  await expect.poll(async () => {
    const r = await page.request.get("/api/site").catch(() => null);
    return r?.ok() ? (await r.json()).type : null;
  }, { timeout: 90_000 }).toBe(type);
}

const overflow = (p: Page) => p.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);

test("비회원 주문을 바닥글의 비회원 주문 조회로 열면 가린 이름이 보이고, 관리자가 배송 준비·발송(cj)·배송 완료로 옮기면 손님 상세에 배송 조회 링크가 생기고 구매확정되며, cms 로 돌린 뒤에도 관리자 주문 메뉴는 남고 단추는 없고 비회원 조회는 찾을 수 없다", async ({ page, stack, browser }) => {
  test.setTimeout(420_000);
  await installSite(page, stack);
  await loginAdmin(page);
  await switchType(page, "shop");
  // 3-D: 결제 사용 안 함이면 주문서가 503 이다 — 누가 봐도 가짜인 키(저장은 바깥 호출이 없다)
  await adminPost(page, "/api/admin/reauth", 204, { password: ADMIN_PASSWORD });
  await adminPost(page, "/api/admin/shop/payment", 204, { provider: "toss", client_key: "test_ck_FAKE00000000000000", secret_key: "test_sk_FAKE00000000000000" });
  const product = { name: "E2E 머그", slug: "e2e-mug", description: "도자기 머그", base_price: 12000, category_ids: [] };
  const id = (await (await adminPost(page, "/api/admin/shop/products", 201, product)).json()).id as string;
  const detail = await (await page.request.get(`/api/admin/shop/products/${id}`)).json();
  const variants = (detail.variants as { id: string; in_options: boolean }[]).filter((v) => v.in_options)
    .map((v) => ({ id: v.id, sku: "", barcode: "", price_delta: 0, hidden: false, stock_delta: 10 }));
  await adminPost(page, `/api/admin/shop/products/${id}/variants`, 204, { variants });
  await adminPost(page, `/api/admin/shop/products/${id}`, 204, { ...product, is_visible: true });
  await adminPost(page, "/api/admin/shop/policy", 204, { shipping_flat_fee: 3000, shipping_free_threshold: 50000, order_auto_confirm_days: 8 });

  // 익명 손님이 주문한다(접수 패널의 주문번호)
  const buyerContext = await browser.newContext();
  const buyerSeen = await watch(buyerContext);
  const buyer = await buyerContext.newPage();
  await buyer.goto("/shop/p/e2e-mug");
  await buyer.getByRole("button", { name: "장바구니에 담기" }).click();
  await expect(buyer.getByTestId("notice")).toHaveText("장바구니에 담았습니다");
  await buyer.goto("/checkout");
  const orderer = buyer.getByRole("group", { name: "주문하는 분" });
  await orderer.getByRole("textbox", { name: "이메일" }).fill("orders-buyer@ondolith.test");
  await orderer.getByRole("textbox", { name: "전화" }).fill("010-1234-5678");
  const receiver = buyer.getByRole("group", { name: "받는 분" });
  await receiver.getByRole("textbox", { name: "이름" }).fill("홍길동");
  await receiver.getByRole("textbox", { name: "전화" }).fill("010-1234-5678");
  await receiver.getByRole("textbox", { name: "우편번호" }).fill("01234");
  await receiver.getByRole("textbox", { name: "주소", exact: true }).fill("시험시 시험구 시험로 1");
  await buyer.getByRole("button", { name: "주문하기" }).click();
  const panel = buyer.getByRole("status", { name: "주문을 접수했습니다" });
  await expect(panel).toBeVisible();
  const orderNo = (await panel.textContent())?.match(NO)?.[1] ?? "";
  expect(orderNo, "주문번호").toBeTruthy();
  buyerSeen.check();
  await buyerContext.close();
  // 가짜 PG 대신: 결제 승인 결과(결제완료)를 SQL 로
  stack.sql(`UPDATE orders SET status = 'paid' WHERE order_no = '${orderNo}'`);

  // 다른 문맥(grant 없음): 바닥글 → 비회원 주문 조회 → 번호(소문자)·전화 → 가린 상세
  const guestContext = await browser.newContext();
  const seen = await watch(guestContext);
  const guest = await guestContext.newPage();
  await guest.goto("/");
  await guest.getByRole("contentinfo").getByRole("link", { name: "비회원 주문 조회" }).click();
  await expect(guest.getByRole("heading", { level: 1, name: "비회원 주문 조회" })).toBeVisible();
  await guest.getByRole("textbox", { name: "주문번호" }).fill(orderNo.toLowerCase());
  await guest.getByRole("textbox", { name: "주문할 때 쓴 전화번호 또는 이메일" }).fill("010-1234-5678");
  await guest.getByRole("button", { name: "조회" }).click();
  await guest.waitForURL((u) => u.pathname === `/orders/${orderNo}`);
  const status = guest.locator("dt", { hasText: /^상태$/ }).locator("xpath=following-sibling::dd[1]");
  await expect(status).toHaveText("결제완료");
  const main = guest.getByRole("main");
  await expect(main).toContainText("홍**");
  await expect(main).toContainText("010****5678");
  await expect(main).toContainText("시험시 시험구 ***");
  await expect(main).not.toContainText("홍길동");
  await expect(guest.getByRole("button", { name: "구매확정" })).toHaveCount(0);
  await guest.setViewportSize({ width: 320, height: 700 });
  expect(await overflow(guest), "/orders/:orderNo").toBeLessThanOrEqual(0);
  await guest.setViewportSize({ width: 1280, height: 720 });

  // 관리자: 메뉴 「주문」 → 목록의 번호 → 상세 → 배송 준비로
  await page.goto("/admin");
  const nav = page.getByRole("navigation", { name: "관리자 메뉴" });
  await nav.getByRole("link", { name: "주문" }).click();
  await page.getByRole("table", { name: "주문 목록" }).getByRole("link", { name: orderNo }).click();
  await expect(page.getByRole("heading", { level: 2, name: "주문 상세" })).toBeVisible();
  await expect(page.getByText("발송 전에 결제 목록에서 차이가 없는지 확인하세요")).toBeVisible();
  await page.getByRole("button", { name: "배송 준비로" }).click();
  await page.getByRole("alertdialog", { name: "배송 준비로 바꿀까요?" }).getByRole("button", { name: "확인" }).click();
  await expect(page.getByTestId("notice")).toHaveText("주문 상태를 바꿨습니다");
  // 송장 cj → 발송 처리(배송중)
  await page.getByLabel("택배사").selectOption({ label: "CJ대한통운" });
  await page.getByRole("textbox", { name: "송장번호" }).fill("1234-5678-9012");
  await page.getByRole("button", { name: "발송 처리" }).click();
  // 발송 처리는 묻는다(FR-725, 6-A)
  await page.getByRole("alertdialog", { name: "발송 처리할까요?" }).getByRole("button", { name: "확인" }).click();
  await expect(page.getByTestId("notice")).toHaveText("송장을 저장했습니다");
  await expect(page.getByRole("button", { name: "배송 완료로" })).toBeVisible();
  await page.setViewportSize({ width: 320, height: 700 });
  expect(await overflow(page), "/admin/shop/orders/:orderNo").toBeLessThanOrEqual(0);
  await page.goto("/admin/shop/orders");
  await expect(page.getByRole("table", { name: "주문 목록" })).toBeVisible();
  expect(await overflow(page), "/admin/shop/orders").toBeLessThanOrEqual(0);
  await page.setViewportSize({ width: 1280, height: 720 });

  // 손님 상세: 배송 칸의 조회 링크(새 창·noopener — 누르지 않는다)
  await guest.reload();
  await expect(status).toHaveText("배송중");
  const track = guest.getByRole("list", { name: "배송" }).getByRole("link", { name: "배송 조회" });
  await expect(track).toHaveAttribute("href", CJ);
  await expect(track).toHaveAttribute("target", "_blank");
  await expect(track).toHaveAttribute("rel", "noopener noreferrer");
  await expect(guest.getByRole("list", { name: "배송" })).toContainText("CJ대한통운");

  // 관리자: 배송 완료로
  await page.goto(`/admin/shop/orders/${orderNo}`);
  await page.getByRole("button", { name: "배송 완료로" }).click();
  await page.getByRole("alertdialog", { name: "배송 완료로 바꿀까요?" }).getByRole("button", { name: "확인" }).click();
  await expect(page.getByTestId("notice")).toHaveText("주문 상태를 바꿨습니다");
  for (const name of BUTTONS) await expect(page.getByRole("button", { name })).toHaveCount(0);

  // 손님: 구매확정(확인 대화)
  await guest.reload();
  await expect(status).toHaveText("배송완료");
  await guest.getByRole("button", { name: "구매확정" }).click();
  const confirm = guest.getByRole("alertdialog", { name: "구매를 확정할까요?" });
  await expect(confirm).toContainText("확정하면 취소·반품을 할 수 없습니다");
  await confirm.getByRole("button", { name: "확인" }).click();
  await expect(guest.getByTestId("notice")).toHaveText("구매를 확정했습니다");
  await expect(status).toHaveText("구매확정");
  await expect(guest.getByRole("button", { name: "구매확정" })).toHaveCount(0);
  expect(stack.sql(`SELECT status, delivered_at IS NOT NULL FROM orders WHERE order_no = '${orderNo}'`)).toBe("confirmed|t");
  expect(stack.sql("SELECT carrier, tracking_no, kind FROM shipments")).toBe("cj|1234-5678-9012|initial");
  expect(stack.sql(`SELECT action, summary FROM operation_logs WHERE target_id = '${orderNo}' ORDER BY created_at, id`)).toBe(
    ["order.transition|paid → preparing", "order.shipment|cj ****9012 (preparing → in_transit)", "order.transition|in_transit → delivered"].join("\n"),
  );

  // 주문이 모두 종료 상태 → cms 로. 「주문」 메뉴·상세는 남고 단추는 없다, 다른 커머스 메뉴는 없다
  await switchType(page, "cms");
  expect(await (await page.request.get("/api/site")).json()).toMatchObject({ type: "cms", order_view: true });
  await page.goto("/admin");
  await expect(nav.getByRole("link", { name: "사이트 설정" })).toBeVisible();
  await expect(nav.getByRole("link", { name: "상품" })).toHaveCount(0);
  await nav.getByRole("link", { name: "주문" }).click();
  await page.getByRole("table", { name: "주문 목록" }).getByRole("link", { name: orderNo }).click();
  await expect(page.locator("dt", { hasText: /^상태$/ }).locator("xpath=following-sibling::dd[1]")).toHaveText("구매확정");
  for (const name of BUTTONS) await expect(page.getByRole("button", { name })).toHaveCount(0);
  await expect(page.getByLabel("택배사")).toHaveCount(0);

  // 공개 쪽: 비회원 조회 주소는 찾을 수 없고 바닥글 링크가 없다
  await guest.goto("/orders/guest");
  await expect(guest.getByRole("heading", { name: "찾을 수 없습니다" })).toBeVisible();
  await expect(guest.getByRole("contentinfo").getByRole("link", { name: "비회원 주문 조회" })).toHaveCount(0);
  seen.check();
  await guestContext.close();
});
