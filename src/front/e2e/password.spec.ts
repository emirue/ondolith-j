import { expect, installSite, test, watch } from "./stack";

/** 1-E2: 비밀번호 재설정 화면(실제 jar, 1-E 스펙 13.2 E2E). 메일을 쓰는 흐름은 Task 22 가 더한다. */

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
