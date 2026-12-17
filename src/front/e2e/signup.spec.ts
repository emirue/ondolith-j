import type { Page } from "@playwright/test";
import { installSite, login, loginAdmin, offline, watch } from "./stack";
import { adminPost, expect, setPasswordByLink, test, useMailbox } from "./mailbox";

/** 1-E3: 회원가입 두 방식·이메일 확인·인증 끔·가입 닫기(실제 jar + Node 가짜 SMTP, 1-E 스펙 13.2 E2E·7.9). */

const MEMBER = "member@ondolith.test";
const PASSWORD = "e2e-signup-pass-not-real";
const OTHER = "e2e-other-pass-not-real";
/** 서버 LoginController.UNVERIFIED 의 첫 문장 */
const UNVERIFIED = "이메일 확인이 끝나지 않았습니다. 받은 메일의 링크를 열고 비밀번호를 넣어 확인하세요.";
const WARNING = "이메일 주소를 확인하지 않은 계정입니다. 역할을 주기 전에 본인인지 따로 확인하세요.";

/** 로그인 직후의 관리자로 A-201 을 저장한다(로그인이 연 재인증 창 안이라 끄는 저장도 204). */
const saveSettings = (page: Page, required: boolean, method: "link" | "password") =>
  adminPost(page, "/api/admin/settings", 204, { name: "E2E 사이트", email_verification_required: required, signup_method: method, signup_closed: false });

/** /signup 폼을 채워 보낸다. password 가 없으면 링크 모양이라 비밀번호 칸이 없어야 한다. */
async function signUp(page: Page, password?: string) {
  await page.getByLabel("이메일").fill(MEMBER);
  await page.getByLabel("표시 이름").fill("새 회원");
  if (password === undefined) await expect(page.getByLabel("비밀번호", { exact: true })).toHaveCount(0); // 폼이 그려진 뒤에 센다
  else {
    await page.getByLabel("비밀번호", { exact: true }).fill(password);
    await page.getByLabel("비밀번호 확인").fill(password);
  }
  await page.getByRole("button", { name: "가입", exact: true }).click();
}

test("링크 방식: 빈 새 문맥이 로그인 화면의 「회원가입」으로 가입하고(비밀번호 칸 없음) 받은 링크로 비밀번호를 정해 로그인한다", async ({ page, stack, browser, mailbox }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  await useMailbox(page, mailbox);

  const visitor = await browser.newContext();
  const seen = await watch(visitor);
  const guest = await visitor.newPage();
  await guest.goto("/login");
  await guest.getByRole("main").getByRole("link", { name: "회원가입" }).click();
  await expect(guest.getByRole("heading", { name: "회원가입" })).toBeFocused();
  await expect(guest.getByText("가입하면 넣은 주소로 메일을 보냅니다. 메일의 링크를 열어 비밀번호를 정하면 가입이 끝납니다.")).toBeVisible();
  await signUp(guest);
  await expect(guest.getByRole("heading", { name: "메일을 확인하세요" })).toBeFocused();

  await setPasswordByLink(browser, mailbox, MEMBER, PASSWORD);
  expect(await login(guest, MEMBER, PASSWORD)).toBe(204);
  seen.check();
  await visitor.close();
});

test("비밀번호 방식: 가입 → 로그인 403 알림 → 다시 받은 링크 → /verify(주소에 # 없음) → 비밀번호 → /login 알림 → 로그인, 주소·요청·Referer·저장소에 토큰이 없고 쓴 링크는 무효", async ({ page, stack, browser, mailbox }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  await useMailbox(page, mailbox);
  await saveSettings(page, true, "password");

  const visitor = await browser.newContext();
  const visitorSeen = await watch(visitor);
  const guest = await visitor.newPage();
  await guest.goto("/signup");
  await expect(guest.getByText("가입하면 넣은 주소로 확인 메일을 보냅니다. 메일의 링크를 열고 이 비밀번호를 넣어야 로그인할 수 있습니다.")).toBeVisible();
  await signUp(guest, PASSWORD);
  await expect(guest.getByRole("heading", { name: "메일을 확인하세요" })).toBeFocused();
  // 가입 확인 메일을 먼저 받아 둔다 — 아래 403 의 재발송이 새 토큰을 내며 이 링크를 무효로 만든다
  await mailbox.link(MEMBER);
  expect(await login(guest, MEMBER, PASSWORD)).toBe(403);
  const alert = guest.getByRole("alert");
  await expect(alert).toContainText(UNVERIFIED);
  await expect(alert).toBeFocused();
  visitorSeen.check();
  await visitor.close();

  const link = await mailbox.link(MEMBER); // 403 이 다시 보낸 확인 메일
  expect(new URL(link).pathname).toBe("/verify");
  const token = new URL(link).hash.slice(1);
  const opener = await browser.newContext();
  const openerSeen = await watch(opener);
  // 조각은 서버로 가지 않는다 — Playwright 가 문서 요청의 url() 에 붙여 보일 수 있어 떼고 본다
  const sent: string[] = [];
  opener.on("request", (r) => void sent.push(r.url().split("#")[0], r.headers()["referer"] ?? ""));
  const own = await opener.newPage();
  await own.goto(link);
  await expect(own.getByRole("heading", { name: "이메일 확인" })).toBeFocused();
  expect(own.url()).not.toContain("#");
  const kept = await own.evaluate(() => [location.href, ...Object.values(localStorage), ...Object.values(sessionStorage)]);
  await own.getByLabel("비밀번호").fill(PASSWORD);
  await own.getByRole("button", { name: "확인" }).click();
  await expect(own.getByRole("status")).toHaveText("이메일을 확인했습니다. 로그인하세요.");
  await expect(own).toHaveURL(/\/login$/);
  expect(await login(own, MEMBER, PASSWORD)).toBe(204);
  expect([...kept, ...sent].filter((v) => v.includes(token))).toEqual([]);
  openerSeen.check();
  await opener.close();

  // 한 번 쓴 링크
  const again = await browser.newContext();
  const againSeen = await watch(again);
  const reopened = await again.newPage();
  await reopened.goto(link);
  await reopened.getByLabel("비밀번호").fill(PASSWORD);
  await reopened.getByRole("button", { name: "확인" }).click();
  const invalid = reopened.getByRole("alert");
  await expect(invalid).toContainText("링크가 유효하지 않거나 이미 쓰였습니다.");
  await expect(invalid).toBeFocused();
  againSeen.check();
  await again.close();
});

test("C-1: 남의 주소로 비밀번호 방식 가입한 뒤 주인이 받은 확인 링크에 다른 비밀번호를 넣으면 칸 오류이고, 가입자의 로그인은 403", async ({ page, stack, browser, mailbox }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  await useMailbox(page, mailbox);
  await saveSettings(page, true, "password");

  const attacker = await browser.newContext();
  const attackerSeen = await watch(attacker);
  const signer = await attacker.newPage();
  await signer.goto("/signup");
  await signUp(signer, PASSWORD);
  await expect(signer.getByRole("heading", { name: "메일을 확인하세요" })).toBeFocused();

  const owner = await browser.newContext();
  const ownerSeen = await watch(owner);
  const own = await owner.newPage();
  await own.goto(await mailbox.link(MEMBER));
  await own.getByLabel("비밀번호").fill(OTHER);
  await own.getByRole("button", { name: "확인" }).click();
  await expect(own.getByText("비밀번호가 올바르지 않습니다", { exact: true })).toBeVisible();
  await expect(own.getByLabel("비밀번호")).toBeFocused();
  ownerSeen.check();
  await owner.close();

  expect(stack.sql(`SELECT email_verified_at IS NULL FROM users WHERE email = '${MEMBER}'`)).toBe("t");
  expect(await login(signer, MEMBER, PASSWORD)).toBe(403);
  await expect(signer.getByRole("alert")).toContainText(UNVERIFIED);
  attackerSeen.check();
  await attacker.close();
});

test("인증 끔: 가입 폼에 비밀번호 칸이 있고 가입 뒤 곧바로 로그인되며, 관리자 상세에 이메일 미확인 경고 줄이 보인다", async ({ page, stack, browser }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  await saveSettings(page, false, "link"); // 끄면 메일 없이도 가입을 받는다

  const visitor = await browser.newContext();
  const seen = await watch(visitor);
  const guest = await visitor.newPage();
  await guest.goto("/signup");
  await signUp(guest, PASSWORD);
  await expect(guest.getByRole("heading", { name: "가입 신청을 받았습니다" })).toBeFocused();
  await expect(guest.getByText("이미 가입된 주소라면", { exact: false })).toHaveCount(0); // 메일 없음
  expect(await login(guest, MEMBER, PASSWORD)).toBe(204);
  seen.check();
  await visitor.close();

  await page.goto(`/admin/users/${stack.sql(`SELECT id FROM users WHERE email = '${MEMBER}'`)}`);
  await expect(page.locator("#unverified")).toHaveText(WARNING); // 인증이 꺼져 있어 둘째 문장이 없다
});

test("「가입」을 두 번 눌러도 POST 는 하나", async ({ page }) => {
  await offline(page);
  await page.route("**/api/site", (r) => r.fulfill({ json: { name: "E2E 사이트", type: "cms", signup_open: true, email_verification_required: true, signup_method: "link", signup_closed: false } }));
  // 첫 응답이 둘째 클릭보다 먼저 결과 화면으로 바꾸지 않게 1초 붙잡는다 — 잠금이 없으면 둘째 POST 는 그사이 나간다
  let posts = 0;
  await page.route("**/api/account/signup", async (route) => {
    posts++;
    await new Promise((r) => setTimeout(r, 1000));
    await route.fulfill({ status: 204 });
  });
  await page.goto("/signup");
  await page.getByLabel("이메일").fill(MEMBER);
  await page.getByLabel("표시 이름").fill("새 회원");
  await page.getByRole("button", { name: "가입", exact: true }).dblclick();
  await expect(page.getByRole("heading", { name: "메일을 확인하세요" })).toBeFocused();
  expect(posts).toBe(1);
});

test("어두운 테마에서 /signup 의 <html> 에 dark 와 lang=ko, 320px 에서 /signup·/verify 가로 스크롤이 없다", async ({ page }) => {
  await offline(page);
  await page.route("**/api/site", (r) => r.fulfill({ json: { name: "E2E 사이트", type: "cms", theme: { base: "dark" }, signup_open: true, email_verification_required: true, signup_method: "password", signup_closed: false } }));
  await page.setViewportSize({ width: 320, height: 700 });
  const overflow = () => page.evaluate(() => [document.documentElement.scrollWidth, document.documentElement.clientWidth]);
  await page.goto("/signup");
  await expect(page.getByLabel("비밀번호 확인")).toBeVisible();
  await expect(page.locator("html")).toHaveClass(/dark/);
  await expect(page.locator("html")).toHaveAttribute("lang", "ko");
  const [signupScroll, signupClient] = await overflow();
  expect(signupScroll, "/signup scrollWidth").toBeLessThanOrEqual(signupClient);
  await page.goto(`/verify#${"A".repeat(43)}`);
  await expect(page.getByRole("button", { name: "확인" })).toBeVisible();
  const [verifyScroll, verifyClient] = await overflow();
  expect(verifyScroll, "/verify scrollWidth").toBeLessThanOrEqual(verifyClient);
});

test("가입 닫기: A-201 화면에서 「회원가입 받지 않음」을 저장하면 로그인 화면·공개 머리글에 「회원가입」이 없고 /signup 은 안내다", async ({ page, stack, browser, mailbox }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  await useMailbox(page, mailbox);

  // 닫기 전에는 보인다 — 아래 「없음」이 빈 단언이 아니게
  const before = await browser.newContext();
  const beforeSeen = await watch(before);
  const open = await before.newPage();
  await open.goto("/login");
  await expect(open.getByRole("main").getByRole("link", { name: "회원가입" })).toBeVisible();
  await expect(open.getByRole("banner").getByRole("link", { name: "회원가입" })).toBeVisible();
  beforeSeen.check();
  await before.close();

  await page.goto("/admin/settings");
  await page.getByLabel("회원가입 받지 않음").check();
  await page.getByRole("button", { name: "저장", exact: true }).click();
  await expect(page.getByRole("status")).toHaveText("사이트 설정을 저장했습니다");

  const after = await browser.newContext();
  const afterSeen = await watch(after);
  const closed = await after.newPage();
  await closed.goto("/login");
  await expect(closed.getByRole("banner").getByRole("link", { name: "E2E 사이트" })).toBeVisible(); // /api/site 를 읽은 뒤에 센다
  await expect(closed.getByRole("main").getByRole("link", { name: "비밀번호 찾기" })).toBeVisible();
  await expect(closed.getByRole("link", { name: "회원가입" })).toHaveCount(0);
  await closed.goto("/signup");
  await expect(closed.getByText("지금은 회원가입을 받지 않습니다. 계정이 필요하면 사이트 관리자에게 문의하세요.")).toBeVisible();
  await expect(closed.getByLabel("이메일")).toHaveCount(0);
  afterSeen.check();
  await after.close();
});
