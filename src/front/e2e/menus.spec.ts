import { expect, offline, test } from "./stack";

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
