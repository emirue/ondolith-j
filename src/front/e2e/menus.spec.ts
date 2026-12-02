import type { Page } from "@playwright/test";
import { links } from "../src/test-vectors";
import { expect, installSite, loginAdmin, offline, test, watch } from "./stack";

/** 1-C4 스펙 13.4-3: lazy chunk 를 받지 못하면 빈 화면이 아니라 대체 화면(스택 없이, 받지 않은 CSP 위반 0 은 guard 가 끝에 단언). */
test("로그인 묶음을 받지 못하면 대체 화면", async ({ page }) => {
  await offline(page);
  let blocked = 0;
  await page.route("**/assets/LoginPage-*.js", (r) => {
    blocked++;
    return r.fulfill({ status: 404 });
  });
  await page.goto("/login");
  await expect(page.getByRole("heading", { level: 1, name: "로그인 화면을 불러오지 못했습니다. 새로 고침하세요" })).toBeFocused();
  expect(blocked, "LoginPage chunk 요청").toBeGreaterThan(0);
});

test("설치 묶음을 받지 못하면 대체 화면", async ({ page }) => {
  await offline(page);
  await page.route("**/api/health", (r) => r.fulfill({ json: { state: "install", version: "e2e" } }));
  let blocked = 0;
  await page.route("**/assets/InstallPage-*.js", (r) => {
    blocked++;
    return r.fulfill({ status: 404 });
  });
  await page.goto("/");
  await expect(page.getByRole("heading", { level: 1, name: "설치 화면을 불러오지 못했습니다. 새로 고침하세요" })).toBeFocused();
  expect(blocked, "InstallPage chunk 요청").toBeGreaterThan(0);
});

const menuList = (page: Page) => page.getByRole("list", { name: "메뉴 목록" });

/** 관리 화면 폼으로 메뉴를 더하고 목록에 나타날 때까지 기다린다(성공하면 폼이 새로 마운트된다). */
async function addMenu(page: Page, f: { title: string; url: string; parent?: string; order?: string }) {
  await page.getByLabel("제목").fill(f.title);
  await page.getByLabel("링크").fill(f.url);
  if (f.parent) await page.getByLabel("상위 메뉴").selectOption({ label: f.parent });
  if (f.order) await page.getByLabel("순서").fill(f.order);
  await page.getByRole("button", { name: "추가" }).click();
  await expect(menuList(page).getByText(f.title, { exact: true })).toBeVisible();
}

test("메뉴에서 머리글까지", async ({ page, stack, browser }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  await page.getByRole("navigation", { name: "관리자 메뉴" }).getByRole("link", { name: "메뉴", exact: true }).click();
  await expect(page.getByRole("heading", { level: 2, name: "메뉴" })).toBeVisible();
  await addMenu(page, { title: "소개", url: "/about" });
  await addMenu(page, { title: "예시", url: "https://example.com/", parent: "소개" });
  await addMenu(page, { title: "처음", url: "/", order: "-1" });

  const visitor = await browser.newContext();
  const seen = await watch(visitor);
  const guest = await visitor.newPage();
  await guest.goto("/");
  const nav = guest.getByRole("navigation", { name: "사이트 메뉴" });
  await expect(nav.getByRole("link")).toHaveText(["처음", "소개", "예시"]);
  const about = nav.getByRole("listitem").filter({ has: guest.getByRole("link", { name: "소개", exact: true }) });
  await expect(about.getByRole("list").getByRole("link")).toHaveText(["예시"]);

  // 안쪽 링크는 전체 문서를 다시 읽지 않는다 — window 에 둔 표지가 남는다
  await guest.evaluate(() => Reflect.set(window, "__mark", 1));
  await nav.getByRole("link", { name: "소개", exact: true }).click();
  await expect(guest).toHaveURL(/\/about$/);
  expect(await guest.evaluate(() => Reflect.get(window, "__mark"))).toBe(1);

  // 쓸 수 없는 링크는 칸 오류이고 POST 가 없다
  let posts = 0;
  page.on("request", (r) => {
    if (r.method() === "POST" && new URL(r.url()).pathname === "/api/admin/menus") posts++;
  });
  await page.getByLabel("제목").fill("나쁨");
  await page.getByLabel("링크").fill("javascript:alert(1)");
  await page.getByRole("button", { name: "추가" }).click();
  await expect(page.getByText("사용할 수 없는 링크입니다")).toBeVisible();
  expect(posts, "POST /api/admin/menus").toBe(0);

  // 소개를 지우면 하위 「예시」도 함께 사라진다
  await menuList(page).getByRole("listitem").filter({ hasText: "소개" }).first().getByRole("button", { name: "삭제" }).first().click();
  const dialog = page.getByRole("alertdialog", { name: "메뉴를 지울까요?" });
  await expect(dialog).toContainText("하위 메뉴 1개");
  await dialog.getByRole("button", { name: "확인" }).click();
  await expect(menuList(page).getByText("소개", { exact: true })).toHaveCount(0);
  await guest.goto("/");
  await expect(nav.getByRole("link")).toHaveText(["처음"]);
  await expect(nav.getByText("소개")).toHaveCount(0);
  await expect(nav.getByText("예시")).toHaveCount(0);
  seen.check();
  await visitor.close();
});

test("그릴 때 겹: 저장값을 믿지 않는다", async ({ page, guard }) => {
  await offline(page);
  const rejects = links.reject.map((url, i) => ({ title: `거부 ${i}`, url }));
  const allows = links.allow.map((url, i) => ({ title: `허용 ${i}`, url }));
  const img = { title: '<img src=x onerror="window.__xss=1">', url: "javascript:alert(1)" };
  expect([rejects.length, allows.length], "벡터 수").toEqual([40, 9]);
  await page.route("**/api/menus", (r) => r.fulfill({ json: { items: [...rejects, ...allows, img].map((m) => ({ ...m, children: [] })) } }));
  await page.goto("/");
  const nav = page.getByRole("navigation", { name: "사이트 메뉴" });
  await expect(nav.getByText("허용 0", { exact: true })).toBeVisible();
  await expect(nav.locator("a")).toHaveCount(9);
  for (const m of allows) await expect(nav.getByRole("link", { name: m.title, exact: true }), m.url).toBeVisible();
  expect(await nav.locator("a").evaluateAll((as) => as.map((a) => a.getAttribute("href")?.trim().toLowerCase()).filter((h) => h?.startsWith("javascript:")))).toEqual([]);
  for (const m of rejects) await expect(nav.getByText(m.title, { exact: true }), m.url).toBeVisible();
  await expect(nav.getByText(img.title, { exact: true })).toBeVisible();
  await expect(nav.locator("img")).toHaveCount(0);
  await page.waitForLoadState("networkidle");
  expect(await page.evaluate(() => Reflect.get(window, "__xss")), "__xss").toBeUndefined();
  expect(guard.dialogs, "대화상자").toEqual([]);
});

// Review Focus 3: 가로 스크롤은 jsdom 이 못 본다
test("좁은 화면에서 긴 제목과 링크가 가로로 넘치지 않는다", async ({ page, stack, browser }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  const token = (await page.context().cookies()).find((c) => c.name === "XSRF-TOKEN")?.value;
  expect(token, "XSRF-TOKEN 쿠키").toBeTruthy();
  const title = "W".repeat(50);
  const res = await page.request.post("/api/admin/menus", { headers: { "X-XSRF-TOKEN": token! }, data: { title, url: `/${"a".repeat(499)}`, sort_order: 0 } });
  expect(res.status()).toBe(201);
  const overflow = (p: Page) => p.evaluate(() => [document.documentElement.scrollWidth, document.documentElement.clientWidth]);

  await page.setViewportSize({ width: 320, height: 700 });
  await page.goto("/admin/menus");
  await expect(menuList(page).getByText(title, { exact: true })).toBeVisible();
  const [adminScroll, adminClient] = await overflow(page);
  expect(adminScroll, "관리 화면 scrollWidth").toBeLessThanOrEqual(adminClient);

  const visitor = await browser.newContext({ viewport: { width: 320, height: 700 } });
  const seen = await watch(visitor);
  const guest = await visitor.newPage();
  await guest.goto("/");
  await expect(guest.getByRole("navigation", { name: "사이트 메뉴" }).getByText(title, { exact: true })).toBeVisible();
  const [guestScroll, guestClient] = await overflow(guest);
  expect(guestScroll, "공개 화면 scrollWidth").toBeLessThanOrEqual(guestClient);
  seen.check();
  await visitor.close();
});
