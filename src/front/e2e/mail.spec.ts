import { ADMIN_EMAIL, ADMIN_PASSWORD, installSite, loginAdmin } from "./stack";
import { expect, test } from "./mailbox";

/** 1-E1: 메일 설정(실제 jar + Node 가짜 SMTP, 스펙 13.2 E2E·E1-12). */

const NO_REAUTH = "DELETE FROM spring_session_attributes WHERE attribute_name = 'ondolithj.reauth_at'";
/** 서버 MailTexts.TEST_BODY — 내용을 비우면 이 문장을 보낸다. */
const TEST_BODY = "관리자 화면에서 보낸 메일 설정 시험입니다. 이 메일이 보이면 메일 설정이 맞습니다.";

test("관리자 → 메일 설정 → 재인증 → 저장 → 시험 발송이 가짜에 닿고 구역 status", async ({ page, stack, mailbox }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  // 로그인이 연 재인증 창을 닫는다 — 저장이 재인증을 묻게
  expect(stack.sql(NO_REAUTH)).toBe("DELETE 1");
  // 로그인 뒤에 단다 — 앞에 달면 /api/auth/login 이 차례의 맨 앞에 낀다
  const posts: string[] = [];
  page.on("response", (r) => {
    if (r.request().method() === "POST") posts.push(`${new URL(r.url()).pathname} ${r.status()}`);
  });

  await page.getByRole("navigation", { name: "관리자 메뉴" }).getByRole("link", { name: "메일 설정" }).click();
  await expect(page.getByRole("heading", { name: "메일 설정", exact: true })).toBeFocused();
  await expect(page.getByText("http://127.0.0.1:4173", { exact: true })).toBeVisible();
  await expect(page.getByText("설정되지 않음 — 회원가입·비밀번호 찾기 메일이 나가지 않습니다", { exact: true })).toBeVisible();

  await page.getByLabel("SMTP 호스트").fill("127.0.0.1");
  await page.getByLabel("포트").fill(String(mailbox.port));
  await page.getByLabel("보안 연결").selectOption({ label: "암호화 안 함" });
  await page.getByLabel("발신 주소").fill("noreply@ondolith.test");
  await page.getByLabel("발신 이름").fill("E2E 발신");
  await page.getByRole("button", { name: "저장", exact: true }).click();
  const dialog = page.getByRole("alertdialog", { name: "메일 설정을 저장할까요?" });
  await dialog.getByLabel("관리자 비밀번호 재확인").fill(ADMIN_PASSWORD);
  await dialog.getByRole("button", { name: "확인" }).click();
  // 구역 status 와 둘이다
  await expect(page.getByRole("status").filter({ hasText: "메일 설정을 저장했습니다" })).toBeVisible();
  await expect(page.getByText("설정됨", { exact: true })).toBeVisible();

  const section = page.getByRole("region", { name: "시험 메일 보내기" });
  await section.getByLabel("제목").fill("E2E 시험");
  await section.getByRole("button", { name: "시험 메일 보내기" }).click();
  await expect(section.getByRole("status")).toHaveText("시험 메일을 보냈습니다. 메일함을 확인하세요.");

  expect(await mailbox.next(ADMIN_EMAIL)).toEqual({ subject: "[E2E 사이트] E2E 시험", text: TEST_BODY });
  await expect.poll(() => posts).toEqual(["/api/admin/mail 403", "/api/admin/reauth 204", "/api/admin/mail 204", "/api/admin/mail/test 200"]);
});
