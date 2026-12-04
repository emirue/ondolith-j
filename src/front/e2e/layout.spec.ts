import type { Browser, Page } from "@playwright/test";
import { activateTheme, expect, installSite, loginAdmin, test, watch, type Stack } from "./stack";

/**
 * 1-D2 스펙 10절 11·13·15, 6.5·6.7: 실제 jar + 빌드 산출물 위에서 머리글·메뉴·바닥글 변형과 페이지 모양이 방문자 화면의 위치·계산 값으로 나온다.
 * 모든 시험이 guard(기본 문맥)나 watch(방문자 문맥)로 CSP 위반 0·대화상자 0 을 본다.
 *
 * 렌더 오류 경계(스펙 10절 14, Task 13)는 여기서 시험하지 않는다. 실제 화면을 던지게 만들 방법이 E2E 에 없고,
 * 던지게 하려고 시험용 훅(쿼리 문자열·전역 변수로 켜는 throw)을 운영 번들에 넣을 수 없기 때문이다.
 * 경계는 던지는 자식을 직접 넣는 단위 시험(PublicErrorBoundary.test.tsx)이 맡는다.
 */

// 코어가 0.0.1-SNAPSHOT 이라 requires 는 뺀다. 머리글 가운데·메뉴 세로만 바꾼 사용자 정의 테마
const STACKED = {
  format: 1, key: "stacked", name: "가운데 세로", author: "예시 제작자", version: "1.0.0", base: "light",
  font: "sans", density: "normal", radius: "medium", layout: { header: "centered", menu: "stacked" },
};

function insertTheme(stack: Stack, definition: { key: string }) {
  expect(stack.sql(`INSERT INTO themes (key, definition) VALUES ('${definition.key}', '${JSON.stringify(definition)}'::jsonb)`)).toBe("INSERT 0 1");
}

/** 관리자 세션의 쿠키로 POST 한다(CSRF 는 앱처럼 XSRF-TOKEN 쿠키를 헤더로, 부를 때마다 다시 읽는다). */
async function post(page: Page, url: string, data?: object) {
  const token = (await page.context().cookies()).find((c) => c.name === "XSRF-TOKEN")?.value;
  expect(token, "XSRF-TOKEN 쿠키").toBeTruthy();
  const res = await page.request.post(url, { headers: { "X-XSRF-TOKEN": token! }, data });
  expect(res.status(), url).toBeLessThan(300);
  return res;
}

const LONG = "W".repeat(50);

/** 메뉴: 최상위 둘(첫째는 긴 제목, 하위 하나)을 만든다. */
async function seedMenus(page: Page) {
  const { id } = await (await post(page, "/api/admin/menus", { title: LONG, url: "/a", sort_order: 0 })).json();
  await post(page, "/api/admin/menus", { title: "하위", url: "/child", parent_id: id, sort_order: 0 });
  await post(page, "/api/admin/menus", { title: "둘째", url: "/b", sort_order: 1 });
}

/** 별도 문맥의 방문자(쿠키 없음). 끝에 seen.check() 로 CSP 위반·대화상자 0 을 본다. */
async function visitor(browser: Browser) {
  const ctx = await browser.newContext({ viewport: { width: 1280, height: 800 } });
  const seen = await watch(ctx);
  return { ctx, seen, guest: await ctx.newPage() };
}

const box = async (loc: ReturnType<Page["locator"]>) => {
  const b = await loc.boundingBox();
  expect(b, "boundingBox").not.toBeNull();
  return b!;
};

/** 요소 안 글자(Range)의 가운데 x. 블록 요소의 폭이 아니라 글자가 놓인 자리를 본다. */
const textCenterX = (loc: ReturnType<Page["locator"]>) =>
  loc.evaluate((el) => {
    const r = document.createRange();
    r.selectNodeContents(el);
    const b = r.getBoundingClientRect();
    return b.left + b.width / 2;
  });

test("centered·stacked 테마의 머리글·메뉴·바닥글", async ({ page, stack, browser }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  await seedMenus(page);
  insertTheme(stack, STACKED);
  await activateTheme(page, "stacked");
  const { ctx, seen, guest } = await visitor(browser);

  await guest.goto("/");
  const header = guest.locator("header.site-header");
  await expect(header.getByRole("link", { name: "E2E 사이트" })).toBeVisible();
  const nav = guest.getByRole("navigation", { name: "사이트 메뉴" });
  await expect(nav.getByText(LONG, { exact: true })).toBeVisible();

  // 머리글: 이름이 메뉴 위, 둘 다 가운데
  const name = await box(header.getByRole("link", { name: "E2E 사이트" }));
  const navBox = await box(nav);
  expect(name.y + name.height, "이름이 메뉴 위").toBeLessThanOrEqual(navBox.y);
  const center = 1280 / 2;
  expect(name.x + name.width / 2, "이름 가운데").toBeCloseTo(center, -1);
  expect(await textCenterX(header.getByRole("link", { name: "E2E 사이트" })), "이름 글자 가운데").toBeCloseTo(center, -1);

  // 메뉴: 최상위가 세로로 쌓이고, 하위는 들여쓴다(중첩 ul)
  const first = await box(nav.getByRole("link", { name: LONG, exact: true }));
  const second = await box(nav.getByRole("link", { name: "둘째", exact: true }));
  const child = await box(nav.getByRole("link", { name: "하위", exact: true }));
  expect(second.y, "최상위 둘째가 첫째 아래").toBeGreaterThan(first.y + first.height - 1);
  expect(child.y, "하위가 첫째 아래").toBeGreaterThan(first.y + first.height - 1);
  // 가운데 정렬 머리글 아래에서도 왼쪽 정렬이라 들여쓰기(ml-4 = 16px)만큼만 오른쪽이다(검토 I-1)
  expect(child.x - first.x, "하위가 첫째보다 16px 들여쓰여 있다").toBeGreaterThanOrEqual(12);
  expect(child.x - first.x, "하위가 첫째보다 16px 들여쓰여 있다").toBeLessThanOrEqual(24);
  await expect(nav.locator("ul ul")).toHaveCount(1);

  // 바닥글: 글자가 가운데
  const footer = guest.locator("footer.site-footer");
  await expect(footer.getByText("E2E 사이트")).toBeVisible();
  expect(await footer.evaluate((el) => getComputedStyle(el).textAlign)).toBe("center");
  expect(await textCenterX(footer.getByText("E2E 사이트")), "바닥글 글자 가운데").toBeCloseTo(center, -1);

  // 좁은 화면(1-C4 와 같은 시험 꼴): 50자 제목이 가로 스크롤을 만들지 않는다
  await guest.setViewportSize({ width: 320, height: 700 });
  await expect(nav.getByText(LONG, { exact: true })).toBeVisible();
  const [scroll, client] = await guest.evaluate(() => [document.documentElement.scrollWidth, document.documentElement.clientWidth]);
  expect(scroll, "공개 화면 scrollWidth").toBeLessThanOrEqual(client);
  seen.check();
  await ctx.close();
});

test("기본 테마에서 머리글 모양이 변경 전과 같다", async ({ page, stack, browser }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  await seedMenus(page);
  const { ctx, seen, guest } = await visitor(browser);

  await guest.goto("/");
  const header = guest.locator("header.site-header");
  const nav = guest.getByRole("navigation", { name: "사이트 메뉴" });
  await expect(nav.getByText(LONG, { exact: true })).toBeVisible();
  const name = await box(header.getByRole("link", { name: "E2E 사이트" }));
  const navBox = await box(nav);
  // bar: 이름이 메뉴보다 왼쪽
  expect(name.x + name.width, "이름이 메뉴 왼쪽").toBeLessThanOrEqual(navBox.x);
  // inline: 최상위가 가로, 하위만 첫째 아래
  const first = await box(nav.getByRole("link", { name: LONG, exact: true }));
  const second = await box(nav.getByRole("link", { name: "둘째", exact: true }));
  expect(second.x, "최상위 둘째가 첫째 오른쪽").toBeGreaterThan(first.x + first.width - 1);
  expect(await guest.locator("footer.site-footer").evaluate((el) => getComputedStyle(el).textAlign)).not.toBe("center");
  seen.check();
  await ctx.close();
});

test("페이지 모양: 넓게·가운데로 바꿔 저장하면 공개 화면이 바뀌고 본문은 그대로", async ({ page, stack, browser }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  const body = "<p>본문 하나</p>";
  const { id } = await (await post(page, "/api/admin/pages", { slug: "shape", title: "모양 시험", body_html: body })).json();
  const detail = await page.request.get(`/api/admin/pages/${id}`);
  expect(detail.status()).toBe(200);
  await post(page, `/api/admin/pages/${id}/publish`, { updated_at: (await detail.json()).updated_at });
  const { ctx, seen, guest } = await visitor(browser);

  const look = async () => {
    await guest.goto("/shape");
    await expect(guest.getByRole("heading", { level: 1, name: "모양 시험" })).toBeVisible();
    await expect(guest.locator(".rich")).toHaveText("본문 하나");
    return {
      width: (await box(guest.locator("main"))).width,
      title: await guest.getByRole("heading", { level: 1 }).evaluate((el) => getComputedStyle(el).textAlign),
      body: (await (await guest.request.get("/api/pages/shape")).json()).body_html as string,
      template: (await (await guest.request.get("/api/pages/shape")).json()).template as string,
    };
  };
  const choose = async (label: string) => {
    await page.goto(`/admin/pages/${id}`);
    await page.getByLabel("페이지 모양").selectOption({ label });
    await page.getByRole("button", { name: "저장", exact: true }).click();
  };

  const basic = await look();
  expect(basic.template).toBe("default");
  expect(basic.title).not.toBe("center");

  await choose("넓게");
  await expect.poll(async () => (await look()).template).toBe("wide");
  const wide = await look();
  console.log(`main 폭(기본 → 넓게): ${basic.width} → ${wide.width}`);
  expect(wide.width, "넓게는 기본보다 넓다").toBeGreaterThan(basic.width);
  expect(wide.body, "모양만 바꿔 저장해도 본문 그대로").toBe(basic.body);
  expect(wide.title).not.toBe("center");

  await choose("가운데");
  await expect.poll(async () => (await look()).template).toBe("centered");
  const centered = await look();
  expect(centered.title, "제목 가운데").toBe("center");
  expect(centered.width, "가운데는 기본과 같은 폭").toBe(basic.width);
  expect(centered.body).toBe(basic.body);
  expect(await textCenterX(guest.getByRole("heading", { level: 1 })), "제목 글자 가운데").toBeCloseTo(1280 / 2, -1);
  expect(await textCenterX(guest.locator(".rich p")), "본문 글자 가운데").toBeCloseTo(1280 / 2, -1);
  seen.check();
  await ctx.close();
});
