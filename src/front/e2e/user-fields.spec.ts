import { installSite, login, loginAdmin, watch } from "./stack";
import { adminPost, expect, test } from "./mailbox";

/**
 * 2-G 회원 프로필 항목(Phase 2 스펙 8.6 P2G-1). 실제 jar 위에서 관리자가 A-406 화면으로 항목을 더하면 가입 폼에 나오고,
 * 가입한 회원이 내 정보에서 그 값을 보고 고친다. 인증 끔 갈래라 메일 없이 가입 → 로그인이 된다(signup.spec 「인증 끔」 꼴).
 */

const MEMBER = "member@ondolith.test";
const PASSWORD = "e2e-fields-pass-not-real";

test("관리자가 A-406 에서 필수 고르기 항목을 더하면 가입 화면에 나오고, 가입한 회원이 내 정보에서 그 값을 보고 고치며, 320px 에서 가로 스크롤이 없다", async ({ page, stack, browser }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  // 로그인이 연 재인증 창 안이라 인증을 끄는 저장도 204
  await adminPost(page, "/api/admin/settings", 204, { name: "E2E 사이트", email_verification_required: false, signup_method: "password", signup_closed: false });

  // 관리자: 메뉴 「회원 항목」에서 필수 고르기 항목을 더한다
  await page.getByRole("navigation", { name: "관리자 메뉴" }).getByRole("link", { name: "회원 항목" }).click();
  await expect(page.getByRole("heading", { level: 2, name: "회원 항목" })).toBeVisible();
  await page.getByLabel("키").fill("region");
  await page.getByLabel("라벨").fill("지역");
  await page.getByLabel("타입").selectOption({ label: "하나 고르기" });
  await page.getByLabel("선택지(한 줄에 하나)").fill("서울\n부산");
  await page.getByRole("checkbox", { name: "필수" }).check();
  await page.getByRole("button", { name: "저장" }).click();
  await expect(page.getByText("회원 항목을 저장했습니다")).toBeVisible();
  await expect(page.getByRole("list", { name: "회원 항목 목록" }).getByRole("listitem")).toHaveText([/지역/]);

  // 방문자(새 문맥, 320px): 가입 폼에 항목 칸이 있고, 비우면 막히고, 고르면 가입된다
  const visitor = await browser.newContext({ viewport: { width: 320, height: 700 } });
  const seen = await watch(visitor);
  const guest = await visitor.newPage();
  const overflow = () => guest.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  await guest.goto("/signup");
  const region = guest.getByLabel("지역 (필수)");
  await expect(region).toBeVisible();
  expect(await overflow(), "/signup scrollWidth-clientWidth").toBeLessThanOrEqual(0);
  await guest.getByLabel("이메일").fill(MEMBER);
  await guest.getByLabel("표시 이름").fill("새 회원");
  await guest.getByLabel("비밀번호", { exact: true }).fill(PASSWORD);
  await guest.getByLabel("비밀번호 확인").fill(PASSWORD);
  await guest.getByRole("button", { name: "가입", exact: true }).click();
  await expect(guest.getByText("입력해 주세요")).toBeVisible();
  await region.selectOption("서울");
  await guest.getByRole("button", { name: "가입", exact: true }).click();
  await expect(guest.getByRole("heading", { name: "가입 신청을 받았습니다" })).toBeFocused();
  expect(stack.sql(`SELECT custom_fields ->> 'region' FROM users WHERE email = '${MEMBER}'`)).toBe("서울");

  // 그 회원: 내 정보에서 값을 보고 고친다 — 새로 고침 뒤에도 남는다
  expect(await login(guest, MEMBER, PASSWORD)).toBe(204);
  await guest.goto("/me");
  await expect(guest.getByRole("heading", { level: 2, name: "회원 항목" })).toBeVisible();
  const mine = guest.getByLabel("지역 (필수)");
  await expect(mine).toHaveValue("서울");
  expect(await overflow(), "/me scrollWidth-clientWidth").toBeLessThanOrEqual(0);
  await mine.selectOption("부산");
  await guest.getByRole("button", { name: "회원 항목 저장" }).click();
  await expect(guest.getByRole("status")).toHaveText("회원 항목을 저장했습니다");
  await guest.reload();
  await expect(guest.getByLabel("지역 (필수)")).toHaveValue("부산");
  seen.check();
  await visitor.close();
});
