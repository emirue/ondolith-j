import type { Browser, Page } from "@playwright/test";
import { ADMIN_PASSWORD, installSite, loginAdmin, offline, watch } from "./stack";
import { adminPost, expect, setPasswordByLink, test, useMailbox, type Mailbox } from "./mailbox";

/** 1-E2: 비밀번호 재설정 화면(실제 jar + Node 가짜 SMTP, 1-E 스펙 13.2 E2E·10.5·10.6). */

const OWNER = "owner@ondolith.test";
const USER_PASSWORD = "e2e-user-pass-not-real";
const NEW_PASSWORD = "reset-pass-7c1d-not-real";
const NO_REAUTH = "DELETE FROM spring_session_attributes WHERE attribute_name = 'ondolithj.reauth_at'";

/** 로그인 화면에서 로그인하고 로그인 API 의 상태 코드를 돌려준다(관리자가 아니라 「관리자」 제목을 기다리지 않는다). */
async function login(page: Page, email: string, password: string) {
  await page.goto("/login");
  await page.getByLabel("이메일").fill(email);
  await page.getByLabel("비밀번호").fill(password);
  const res = page.waitForResponse((r) => new URL(r.url()).pathname === "/api/auth/login");
  await page.getByRole("button", { name: "로그인" }).click();
  return (await res).status();
}

/** 관리자가 OWNER 를 만들고 주인이 받은 링크로 USER_PASSWORD 를 정해 둔다. 만든 계정의 id 를 돌려준다. */
async function ownerWithPassword(page: Page, browser: Browser, mailbox: Mailbox) {
  await loginAdmin(page);
  await useMailbox(page, mailbox);
  const { id } = await (await adminPost(page, "/api/admin/users", 201, { email: OWNER, display_name: "주인" })).json();
  await setPasswordByLink(browser, mailbox, OWNER, USER_PASSWORD);
  return id as string;
}

test("빈 새 문맥에서 형식만 맞는 가짜 토큰 링크를 열면 무효 안내다(옮기기가 CSRF 403 이 아니라 400)", async ({ page, stack, browser }) => {
  await installSite(page, stack);

  // 메일 링크를 처음 여는 브라우저처럼 쿠키가 하나도 없는 문맥(20절 13)
  const visitor = await browser.newContext();
  const seen = await watch(visitor);
  const guest = await visitor.newPage();
  const moved = guest.waitForResponse((r) => new URL(r.url()).pathname === "/api/account/password/token");
  await guest.goto(`/password/new#${"A".repeat(43)}`);
  expect((await moved).status()).toBe(400);
  const alert = guest.getByRole("alert");
  await expect(alert).toContainText("링크가 유효하지 않거나 만료되었습니다.");
  await expect(alert).toBeFocused();
  await expect(guest.getByText("링크를 확인하지 못했습니다")).toHaveCount(0);
  expect(new URL(guest.url()).hash).toBe(""); // 조각은 주소에서 지워졌다
  seen.check();
  await visitor.close();
});

test("재설정: 받은 링크로 새 비밀번호를 정해 로그인하고, 같은 링크를 다시 열면 무효 알림이 초점이며, 주소·요청·Referer·저장소에 토큰이 없다", async ({ page, stack, browser, mailbox }) => {
  await installSite(page, stack);
  await ownerWithPassword(page, browser, mailbox);

  const asker = await browser.newContext();
  const askerSeen = await watch(asker);
  const ask = await asker.newPage();
  await ask.goto("/login");
  await ask.getByRole("link", { name: "비밀번호 찾기" }).click();
  await expect(ask.getByRole("heading", { name: "비밀번호 찾기" })).toBeFocused();
  await ask.getByLabel("이메일").fill(OWNER);
  await ask.getByRole("button", { name: "링크 받기" }).click();
  await expect(ask.getByRole("heading", { name: "메일을 확인하세요" })).toBeFocused();
  askerSeen.check();
  await asker.close();

  const link = await mailbox.link(OWNER);
  const token = new URL(link).hash.slice(1);
  const opener = await browser.newContext();
  const openerSeen = await watch(opener);
  // 조각은 서버로 가지 않는다 — Playwright 가 문서 요청의 url() 에 붙여 보일 수 있어 떼고 본다
  const sent: string[] = [];
  opener.on("request", (r) => void sent.push(r.url().split("#")[0], r.headers()["referer"] ?? ""));
  const guest = await opener.newPage();
  await guest.goto(link);
  await expect(guest.getByRole("heading", { name: "새 비밀번호 정하기" })).toBeFocused();
  const kept = await guest.evaluate(() => [location.href, ...Object.values(localStorage), ...Object.values(sessionStorage)]);
  await guest.getByLabel("새 비밀번호", { exact: true }).fill(NEW_PASSWORD);
  await guest.getByLabel("새 비밀번호 확인").fill(NEW_PASSWORD);
  await guest.getByRole("button", { name: "비밀번호 정하기" }).click();
  await expect(guest.getByRole("status")).toHaveText("비밀번호를 정했습니다. 새 비밀번호로 로그인하세요.");
  expect(await login(guest, OWNER, NEW_PASSWORD)).toBe(204);
  expect([...kept, ...sent].filter((v) => v.includes(token))).toEqual([]);
  openerSeen.check();
  await opener.close();

  // 한 번 쓴 링크
  const again = await browser.newContext();
  const againSeen = await watch(again);
  const reopened = await again.newPage();
  await reopened.goto(link);
  const alert = reopened.getByRole("alert");
  await expect(alert).toContainText("링크가 유효하지 않거나 만료되었습니다.");
  await expect(alert).toBeFocused();
  againSeen.check();
  await again.close();
});

test("「링크 받기」를 두 번 눌러도 POST 는 하나", async ({ page }) => {
  await offline(page);
  // 첫 응답이 둘째 클릭보다 먼저 결과 화면으로 바꾸지 않게 1초 붙잡는다 — 잠금이 없으면 둘째 POST 는 그사이 나간다
  let posts = 0;
  await page.route("**/api/account/password/forgot", async (route) => {
    posts++;
    await new Promise((r) => setTimeout(r, 1000));
    await route.fulfill({ status: 204 });
  });
  await page.goto("/password/reset");
  await page.getByLabel("이메일").fill(OWNER);
  await page.getByRole("button", { name: "링크 받기" }).dblclick();
  await expect(page.getByRole("heading", { name: "메일을 확인하세요" })).toBeFocused();
  expect(posts).toBe(1);
});

test("강제 재설정: 대상의 다른 문맥 세션이 끊기고 받은 링크로 다시 정한다", async ({ page, stack, browser, mailbox }) => {
  await installSite(page, stack);
  const id = await ownerWithPassword(page, browser, mailbox);
  // 로그인이 연 재인증 창을 닫는다 — 대상이 로그인하기 전에(그 세션에도 창이 생긴다)
  expect(stack.sql(NO_REAUTH)).toBe("DELETE 1");

  const target = await browser.newContext();
  const targetSeen = await watch(target);
  const own = await target.newPage();
  expect(await login(own, OWNER, USER_PASSWORD)).toBe(204);
  expect((await (await own.request.get("/api/me")).json()).user).not.toBeNull();

  await page.goto(`/admin/users/${id}`);
  await page.getByRole("button", { name: "비밀번호 재설정" }).click();
  const dialog = page.getByRole("alertdialog", { name: "비밀번호를 재설정할까요?" });
  await dialog.getByRole("button", { name: "확인" }).click();
  await dialog.getByLabel("관리자 비밀번호 재확인").fill(ADMIN_PASSWORD);
  await dialog.getByRole("button", { name: "확인" }).click();
  await expect(page.getByRole("status")).toHaveText("비밀번호를 재설정했습니다. 계정 주인에게 메일을 보냅니다.");
  await expect(page.getByText("아직 정하지 않음 — 메일의 링크를 기다립니다. 메일이 닿지 않았으면 「비밀번호 재설정」으로 다시 보내세요.")).toBeVisible();

  expect((await (await own.request.get("/api/me")).json()).user).toBeNull();
  await setPasswordByLink(browser, mailbox, OWNER, NEW_PASSWORD);
  expect(await login(own, OWNER, NEW_PASSWORD)).toBe(204);
  targetSeen.check();
  await target.close();
});

test("좁은 화면에서 /password/reset·/password/new 가로 스크롤이 없다", async ({ page }) => {
  await offline(page);
  await page.route("**/api/account/password/token", (r) => r.fulfill({ status: 204 }));
  await page.setViewportSize({ width: 320, height: 700 });
  const overflow = () => page.evaluate(() => [document.documentElement.scrollWidth, document.documentElement.clientWidth]);
  await page.goto("/password/reset");
  await expect(page.getByRole("button", { name: "링크 받기" })).toBeVisible();
  const [resetScroll, resetClient] = await overflow();
  expect(resetScroll, "/password/reset scrollWidth").toBeLessThanOrEqual(resetClient);
  await page.goto(`/password/new#${"A".repeat(43)}`);
  await expect(page.getByRole("button", { name: "비밀번호 정하기" })).toBeVisible();
  const [newScroll, newClient] = await overflow();
  expect(newScroll, "/password/new scrollWidth").toBeLessThanOrEqual(newClient);
});
