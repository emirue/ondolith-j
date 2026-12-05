import type { Page } from "@playwright/test";
import { ADMIN_EMAIL, ADMIN_PASSWORD, expect, installSite, loginAdmin, test, watch } from "./stack";

/** 1-E4: 내 계정(실제 jar). 설치한 admin 계정만 쓴다. */

const NEW_PASSWORD = "e2e-new-pass-not-real";

test("키보드만으로 비밀번호를 바꾸면 /me 알림, 같은 탭의 다음 저장은 되고 다른 문맥은 401", async ({ page, stack, browser }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  const other = await browser.newContext();
  const seen = await watch(other);
  const pageB = await other.newPage();
  await loginAdmin(pageB);

  await page.goto("/me/password");
  await expect(page.getByRole("heading", { name: "비밀번호 변경" })).toBeFocused();
  for (const [label, value] of [["계정", null], ["현재 비밀번호", ADMIN_PASSWORD], ["새 비밀번호", NEW_PASSWORD], ["새 비밀번호 확인", NEW_PASSWORD]] as const) {
    await page.keyboard.press("Tab");
    await expect(page.getByLabel(label, { exact: true })).toBeFocused();
    if (value) await page.keyboard.type(value);
  }
  await page.keyboard.press("Enter");

  await expect(page).toHaveURL(/\/me$/);
  await expect(page.getByRole("status")).toHaveText("비밀번호를 바꿨습니다. 다른 기기의 로그인은 모두 끊겼습니다.");

  // 20절 10: 같은 탭은 새 XSRF-TOKEN 으로 다음 저장이 된다
  await page.getByLabel("표시 이름").fill("바꾼 이름");
  await page.keyboard.press("Enter");
  await expect(page.getByRole("status")).toHaveText("표시 이름을 저장했습니다");

  expect((await pageB.request.get("/api/admin")).status(), "다른 문맥").toBe(401);
  await loginAdmin(pageB, ADMIN_EMAIL, NEW_PASSWORD);
  seen.check();
  await other.close();
});

test("긴 표시 이름도 320px 에서 가로 스크롤이 없다", async ({ page, stack }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  await page.goto("/me");
  await page.getByLabel("표시 이름").fill("a".repeat(100));
  await page.getByRole("button", { name: "저장" }).click();
  await expect(page.getByRole("status")).toHaveText("표시 이름을 저장했습니다");

  await page.setViewportSize({ width: 320, height: 700 });
  const noScroll = async (where: string) =>
    expect(await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth), `${where} scrollWidth-clientWidth`).toBeLessThanOrEqual(0);
  const long = (p: Page) => p.getByText("a".repeat(100), { exact: true });

  await page.goto("/me");
  await expect(page.getByLabel("표시 이름")).toHaveValue("a".repeat(100));
  await noScroll("/me");
  await page.goto("/me/password");
  await expect(page.getByLabel("현재 비밀번호")).toBeVisible();
  await noScroll("/me/password");
  await page.goto("/admin/users");
  await expect(long(page)).toBeVisible();
  await noScroll("/admin/users");
  await page.getByRole("link", { name: ADMIN_EMAIL }).click();
  await expect(page.getByRole("heading", { name: "사용자 상세" })).toBeVisible();
  await expect(long(page)).toBeVisible();
  await noScroll("/admin/users/<id>");
});
