import { adminPost } from "./mailbox";
import { expect, installSite, loginAdmin, test } from "./stack";

/**
 * 홈 P-201(홈 스펙 5절). 실제 jar 위에서: 비어 있으면 관리자에게만 안내 → 페이지를 만들어 설정 화면에서 홈으로 지정 → 방문자가 소개와
 * 최근 글을 본다. 비공개 게시판 글은 홈에 없다. CSP 예외를 받지 않는다(guard).
 */
test("빈 홈은 관리자에게만 안내하고, 설정 화면에서 고른 페이지가 소개가 되며 최근 글이 아래에 붙는다", async ({ page, stack }) => {
  await installSite(page, stack);
  await loginAdmin(page);

  // 아직 아무것도 없다 — 관리자에게만 다음 할 일이 보인다
  await page.goto("/");
  await expect(page.getByText("홈이 비어 있습니다.")).toBeVisible();
  await expect(page.getByRole("link", { name: "페이지 만들기" })).toHaveAttribute("href", "/admin/pages");

  const created = await adminPost(page, "/api/admin/pages", 201, { slug: "intro", title: "환영합니다", body_html: "<p>안녕하세요 <strong>방문자</strong></p>" });
  const { id } = await created.json();
  const detail = await page.request.get(`/api/admin/pages/${id}`);
  await adminPost(page, `/api/admin/pages/${id}/publish`, 204, { updated_at: (await detail.json()).updated_at });
  await adminPost(page, "/api/admin/boards", 201, { name: "공지", slug: "e2e-home", skin: "default", per_page: 20, preset: "public" });
  await adminPost(page, "/api/boards/e2e-home/posts", 201, { title: "홈에 보일 글", body_html: "<p>본문</p>" });
  await adminPost(page, "/api/admin/boards", 201, { name: "비공개", slug: "e2e-home-private", skin: "default", per_page: 20, preset: "members" });
  await adminPost(page, "/api/boards/e2e-home-private/posts", 201, { title: "홈에 없을 글", body_html: "<p>비공개 본문</p>" });

  // 설정 화면에서 홈 페이지 주소를 넣는다. 잘못된 주소는 칸 옆에 오류가 난다
  await page.goto("/admin/settings");
  const field = page.getByLabel("홈 페이지 주소");
  await field.fill("no-such-page");
  await page.getByRole("button", { name: "저장", exact: true }).click();
  await expect(page.getByText("발행된 페이지의 주소를 고르세요")).toBeVisible();
  await field.fill("intro");
  await page.getByRole("button", { name: "저장", exact: true }).click();
  await expect(page.getByRole("status")).toHaveText("사이트 설정을 저장했습니다");

  // 익명 방문자
  await page.context().clearCookies();
  await page.goto("/");
  await expect(page.getByRole("heading", { level: 1, name: "환영합니다" })).toBeVisible();
  await expect(page.locator(".rich strong")).toHaveText("방문자");
  await expect(page.getByRole("heading", { level: 2, name: "최근 글" })).toBeVisible();
  const recent = page.getByRole("link", { name: "홈에 보일 글" });
  await expect(recent).toBeVisible();
  await expect(page.getByText("홈에 없을 글")).toHaveCount(0);
  await expect(page.getByText("홈이 비어 있습니다.")).toHaveCount(0);

  await recent.click();
  await expect(page.getByRole("heading", { level: 1, name: "홈에 보일 글" })).toBeVisible();
});

test("쇼핑몰 홈에는 신상품 구역이 있고 상품으로 이어진다", async ({ page, stack }) => {
  test.setTimeout(240_000);
  await installSite(page, stack);
  await loginAdmin(page);
  // shop 전환은 관리 API 로 하고 다시 뜰 때까지 기다린다(shop-storefront.spec 과 같다)
  await adminPost(page, "/api/admin/site-type", 202, { type: "shop" });
  await expect.poll(async () => {
    const r = await page.request.get("/api/site").catch(() => null);
    return r?.ok() ? (await r.json()).type : null;
  }, { timeout: 60_000 }).toBe("shop");
  const product = { name: "홈 신상품", slug: "e2e-home-new", description: "설명", base_price: 5000, category_ids: [] };
  const { id } = await (await adminPost(page, "/api/admin/shop/products", 201, product)).json();
  await adminPost(page, `/api/admin/shop/products/${id}`, 204, { ...product, is_visible: true });

  await page.context().clearCookies();
  await page.goto("/");
  await expect(page.getByRole("heading", { level: 2, name: "신상품" })).toBeVisible();
  await expect(page.getByRole("heading", { level: 2, name: "최근 글" })).toHaveCount(0);
  await page.getByRole("link", { name: "홈 신상품" }).click();
  await expect(page).toHaveURL("/shop/p/e2e-home-new");
});
