import type { Page } from "@playwright/test";
import { adminPost } from "./mailbox";
import { ADMIN_PASSWORD, expect, installSite, loginAdmin, test } from "./stack";

/**
 * 3-E P3E-14. 결제 행이 없는 상태에서만 연다 — 결제 목록(A-508)은 행마다 PG 를 조회하므로 행이 없으면 바깥 호출이 0 이다.
 * 결제 설정은 shop-payment.spec 과 같은 가짜 키. 연결 확인은 누르지 않는다(바깥 호출). 실제 웹훅 수신·서명 실물은 미실행(CQ2 (나)·(다) — 사용자 몫).
 */

const CLIENT_KEY = "test_ck_FAKE00000000000000";
const SECRET_KEY = "test_sk_FAKE00000000000000";

/** 관리자 세션으로 shop 으로 바꾸고 다시 뜰 때까지 기다린다(3-A2 해석 11). 다시 뜨는 동안 /api/site 는 연결이 끊기거나 5xx 다. */
async function toShop(page: Page) {
  await adminPost(page, "/api/admin/site-type", 202, { type: "shop" });
  await expect.poll(async () => {
    const r = await page.request.get("/api/site").catch(() => null);
    return r?.ok() ? (await r.json()).type : null;
  }, { timeout: 60_000 }).toBe("shop");
}

const overflow = (p: Page) => p.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);

test("관리자가 결제 목록과 웹훅 이력을 열면 빈 목록 문구이고 320px 에서 가로 스크롤이 없으며 결제 설정에 보안 키 칸이 있다", async ({ page, stack }) => {
  test.setTimeout(240_000);
  await installSite(page, stack);
  await loginAdmin(page);
  await toShop(page);
  await adminPost(page, "/api/admin/reauth", 204, { password: ADMIN_PASSWORD });
  await adminPost(page, "/api/admin/shop/payment", 204, { provider: "toss", client_key: CLIENT_KEY, secret_key: SECRET_KEY });

  // 메뉴에서 연다(최고 관리자는 payment.view 가 있다). 자리는 결제 설정 바로 뒤
  await page.goto("/admin");
  const nav = page.getByRole("navigation", { name: "관리자 메뉴" });
  await nav.getByRole("link", { name: "결제 목록" }).click();
  await expect(page.getByRole("heading", { level: 2, name: "결제 목록" })).toBeVisible();
  await expect(page.getByText("이 기간에 결제가 없습니다")).toBeVisible();
  await expect(page.getByLabel("시작일")).toHaveAttribute("type", "date");
  await nav.getByRole("link", { name: "웹훅 이력" }).click();
  await expect(page.getByRole("heading", { level: 2, name: "웹훅 이력" })).toBeVisible();
  await expect(page.getByText("받은 웹훅이 없습니다")).toBeVisible();
  const links = await nav.getByRole("link").allTextContents();
  expect(links.slice(links.indexOf("결제 설정"), links.indexOf("결제 설정") + 3)).toEqual(["결제 설정", "결제 목록", "웹훅 이력"]);

  // 결제 설정의 보안 키 칸: 비밀번호 칸·늘 빈 칸·스펙 2.6 문구
  await nav.getByRole("link", { name: "결제 설정" }).click();
  const key = page.getByLabel("웹훅 보안 키");
  await expect(key).toHaveAttribute("type", "password");
  await expect(key).toHaveAttribute("autocomplete", "new-password");
  await expect(key).toHaveValue("");
  await expect(page.getByText("웹훅 서명 검증에만 쓰고, 연결 확인으로는 확인하지 못합니다", { exact: false })).toBeVisible();

  // 320px: 세 화면 모두 쪽 전체에 가로 스크롤이 없다
  await page.setViewportSize({ width: 320, height: 700 });
  for (const [path, text] of [["/admin/shop/payments", "이 기간에 결제가 없습니다"], ["/admin/shop/webhooks", "받은 웹훅이 없습니다"], ["/admin/shop/payment", "웹훅 보안 키"]] as const) {
    await page.goto(path);
    await expect(page.getByText(text, { exact: true }).first()).toBeVisible();
    expect(await overflow(page), path).toBeLessThanOrEqual(0);
  }
  await page.setViewportSize({ width: 1280, height: 720 });

  // 결제·웹훅 행이 없다 — 목록은 PG 를 한 번도 부르지 않았다
  expect(stack.sql("SELECT count(*) FROM payments")).toBe("0");
  expect(stack.sql("SELECT count(*) FROM webhook_events")).toBe("0");
});

test("cms 사이트에서는 결제 목록·웹훅 이력 메뉴가 없고 두 관리 경로가 화면을 그리지 않는다", async ({ page, stack }) => {
  test.setTimeout(240_000);
  await installSite(page, stack);
  await loginAdmin(page);
  const nav = page.getByRole("navigation", { name: "관리자 메뉴" });
  await expect(nav.getByRole("link", { name: "사이트 설정" })).toBeVisible();
  await expect(nav.getByRole("link", { name: "결제 목록" })).toHaveCount(0);
  await expect(nav.getByRole("link", { name: "웹훅 이력" })).toHaveCount(0);
  for (const path of ["/admin/shop/payments", "/admin/shop/webhooks"]) {
    await page.goto(path);
    await expect(page.getByRole("heading", { name: "찾을 수 없습니다" })).toBeVisible();
    await expect(page.getByRole("heading", { level: 2 })).toHaveCount(0);
  }
});
