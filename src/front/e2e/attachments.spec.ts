import { readFileSync } from "node:fs";
import { adminPost } from "./mailbox";
import { ADMIN_EMAIL, ADMIN_PASSWORD, expect, installSite, login, loginAdmin, test } from "./stack";

/**
 * 2-E2 첨부(스펙 6.7 P2E-20). 실제 jar 위에서 회원이 쓰기 화면의 「첨부 파일」로 두 파일을 고르고 저장하면 차례로 올라가고,
 * 보기의 첨부 링크로 같은 이름·같은 바이트를 내려받는다. CSP 예외를 받지 않는다(기본 문맥 guard).
 */

const MEMBER = "attach-member@ondolith.test";

test("회원이 첨부 둘을 단 글을 올리고 보기의 첨부 링크로 내려받으며, 320px 에서 가로 스크롤이 없다", async ({ page, stack }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  await adminPost(page, "/api/admin/boards", 201, { name: "E2E 첨부", slug: "e2e-at", skin: "default", per_page: 20, preset: "public", allow_attachments: true });
  // 회원은 SQL 로(2-B 해석 27): admin 의 해시를 복사한 인증한 계정
  expect(stack.sql(`INSERT INTO users (email, password_hash, display_name, email_verified_at) SELECT '${MEMBER}', password_hash, '첨부 회원', now() `
    + `FROM users WHERE email = '${ADMIN_EMAIL}'`)).toBe("INSERT 0 1");
  await page.context().clearCookies();
  expect(await login(page, MEMBER, ADMIN_PASSWORD)).toBe(204);

  const memo = Buffer.from("첨부 메모 한 줄\n", "utf-8");
  const table = Buffer.from("이름,값\n가,1\n", "utf-8");
  await page.goto("/board/e2e-at/write");
  await expect(page.getByRole("heading", { level: 1, name: "글쓰기" })).toBeVisible();
  await page.getByLabel("제목").fill("첨부 글");
  await page.locator(".ProseMirror").click();
  await page.keyboard.type("본문");
  await page.getByLabel("첨부 파일").setInputFiles([
    { name: "메모 1.txt", mimeType: "text/plain", buffer: memo },
    { name: "표.csv", mimeType: "text/csv", buffer: table },
  ]);
  const uploads: number[] = [];
  page.on("response", (r) => {
    if (r.request().method() === "POST" && /\/attachments$/.test(new URL(r.url()).pathname)) uploads.push(r.status());
  });
  await page.getByRole("button", { name: "저장" }).click();
  await expect(page.getByRole("heading", { level: 1, name: "첨부 글" })).toBeVisible();
  expect(uploads).toEqual([201, 201]);

  // 보기: 첨부 링크 둘, 첫 링크를 누르면 같은 이름·같은 바이트
  const section = page.getByRole("region", { name: "첨부 파일" });
  await expect(section.getByRole("link")).toHaveText(["메모 1.txt", "표.csv"]);
  const download = page.waitForEvent("download");
  await section.getByRole("link", { name: "메모 1.txt" }).click();
  const file = await download;
  expect(file.suggestedFilename()).toBe("메모 1.txt");
  expect(readFileSync(await file.path())).toEqual(memo);

  // 320px: 파일 칸이 있는 쓰기 화면과 첨부 목록이 있는 보기
  const view = page.url();
  await page.setViewportSize({ width: 320, height: 700 });
  const overflow = () => page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  await page.goto("/board/e2e-at/write");
  await expect(page.getByLabel("첨부 파일")).toBeVisible();
  expect(await overflow(), "파일 칸이 있는 쓰기 가로 넘침(px)").toBeLessThanOrEqual(0);
  await page.goto(view);
  await expect(page.getByRole("region", { name: "첨부 파일" })).toBeVisible();
  expect(await overflow(), "첨부 목록이 있는 보기 가로 넘침(px)").toBeLessThanOrEqual(0);
});
