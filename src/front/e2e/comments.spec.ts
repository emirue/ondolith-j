import type { Locator, Page } from "@playwright/test";
import { adminPost } from "./mailbox";
import { ADMIN_EMAIL, ADMIN_PASSWORD, expect, installSite, login, loginAdmin, test } from "./stack";

/**
 * 2-D 댓글(스펙 5.6 P2D-11). 실제 jar 위에서 회원이 키보드만으로 쓴다(해석 26). 게시판은 관리 API 로, 회원·글은 SQL 로 만든다.
 * CSP 예외를 받지 않는다(guard).
 */

const MEMBER = "cm-member@ondolith.test";

/** back 이면 Shift+Tab — 목록 위쪽(앞)의 단추로 돌아갈 때. 문서 끝을 넘겨 돌지 않게 */
async function tabTo(page: Page, target: Locator, back = false) {
  for (let i = 0; i < 40 && !(await target.evaluate((el) => el === document.activeElement)); i++) await page.keyboard.press(back ? "Shift+Tab" : "Tab");
  await expect(target).toBeFocused();
}

test("회원이 키보드만으로 댓글과 답글을 쓰고, 답글을 고치면 초점이 그 댓글로 돌아오며, 답글 달린 댓글을 지우면 삭제된 댓글입니다가 보이고, 320px 에서 가로 스크롤이 없다", async ({ page, stack }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  await adminPost(page, "/api/admin/boards", 201, { name: "댓글 게시판", slug: "e2e-cm", skin: "default", per_page: 20, preset: "public" });
  // 회원은 admin 의 해시를 복사한 인증한 계정(2-B 해석 27). 표시 이름은 공백 없는 100자 — 320px 에서 넘치지 않는지 본다
  expect(stack.sql(`INSERT INTO users (email, password_hash, display_name, email_verified_at) SELECT '${MEMBER}', password_hash, '${"a".repeat(100)}', now() `
    + `FROM users WHERE email = '${ADMIN_EMAIL}'`)).toBe("INSERT 0 1");
  expect(stack.sql(`INSERT INTO posts (board_id, author_id, title, body, body_html) SELECT b.id, u.id, '댓글 글', '본문', '<p>본문</p>' `
    + `FROM boards b, users u WHERE b.slug = 'e2e-cm' AND u.email = '${MEMBER}'`)).toBe("INSERT 0 1");
  const postId = stack.sql("SELECT id FROM posts WHERE title = '댓글 글'");
  const commentId = (body: string) => stack.sql(`SELECT id FROM comments WHERE body = '${body}'`);

  await page.context().clearCookies();
  expect(await login(page, MEMBER, ADMIN_PASSWORD)).toBe(204);
  await page.goto(`/board/e2e-cm/${postId}`);
  await expect(page.getByRole("heading", { level: 1, name: "댓글 글" })).toBeFocused();
  await expect(page.getByText("댓글이 없습니다")).toBeVisible();

  // 1. 댓글
  await tabTo(page, page.getByRole("textbox", { name: "댓글", exact: true }));
  await page.keyboard.type("첫 댓글");
  await tabTo(page, page.getByRole("button", { name: "등록" }));
  await page.keyboard.press("Enter");
  await expect(page.getByText("댓글을 등록했습니다")).toBeVisible();
  const top = page.locator(`#comment-${commentId("첫 댓글")}`);
  await expect(top).toContainText("첫 댓글");
  await expect(page.getByRole("textbox", { name: "댓글", exact: true })).toHaveValue("");

  // 2. 답글 — 「답글」을 누르면 그 자리 칸으로 간다. 그 댓글은 아래 「등록」보다 앞이다
  await tabTo(page, top.getByRole("button", { name: "답글" }), true);
  await page.keyboard.press("Enter");
  await expect(top.getByRole("textbox", { name: "답글" })).toBeFocused();
  await page.keyboard.type("첫 답글");
  await tabTo(page, top.getByRole("button", { name: "등록" }));
  await page.keyboard.press("Enter");
  await expect(top).toBeFocused();
  const reply = page.locator(`#comment-${commentId("첫 답글")}`);
  await expect(reply).toContainText("첫 답글");
  await expect(top.locator("ul")).toContainText("첫 답글");

  // 3. 답글을 고치면 초점이 그 답글로 돌아온다
  await tabTo(page, reply.getByRole("button", { name: "수정" }));
  await page.keyboard.press("Enter");
  await expect(reply.getByRole("textbox", { name: "댓글 수정" })).toBeFocused();
  await page.keyboard.press("ControlOrMeta+a");
  await page.keyboard.type("고친 답글");
  await tabTo(page, reply.getByRole("button", { name: "저장" }));
  await page.keyboard.press("Enter");
  await expect(reply).toBeFocused();
  await expect(page.getByText("댓글을 고쳤습니다")).toBeVisible();
  await expect(reply).toContainText("고친 답글");

  // 4. 답글 달린 부모를 지우면 툼스톤이고 답글은 남는다. 부모의 단추가 답글의 단추보다 앞이다
  await tabTo(page, top.getByRole("button", { name: "삭제" }).first(), true);
  await page.keyboard.press("Enter");
  const dialog = page.getByRole("alertdialog", { name: "댓글을 지울까요?" });
  await expect(dialog).toBeVisible();
  await tabTo(page, dialog.getByRole("button", { name: "확인" }));
  await page.keyboard.press("Enter");
  await expect(page.getByText("댓글을 지웠습니다")).toBeVisible();
  await expect(top).toContainText("삭제된 댓글입니다");
  await expect(top).not.toContainText("첫 댓글");
  await expect(reply).toContainText("고친 답글");
  expect(stack.sql(`SELECT deleted_at IS NOT NULL, body FROM comments WHERE parent_id IS NULL AND post_id = '${postId}'`)).toBe("t|");

  // 320px: 공백 없는 긴 최상위 댓글과 그 답글(들여쓰기 아래), 긴 작성자 이름, 열린 답글 칸
  const LONG = "y".repeat(300);
  expect(stack.sql(`INSERT INTO comments (post_id, author_id, body) SELECT '${postId}', id, '${LONG}' FROM users WHERE email = '${MEMBER}'`)).toBe("INSERT 0 1");
  expect(stack.sql(`INSERT INTO comments (post_id, parent_id, author_id, body) SELECT post_id, id, author_id, '${LONG}z' FROM comments WHERE body = '${LONG}'`)).toBe("INSERT 0 1");
  await page.setViewportSize({ width: 320, height: 700 });
  const overflow = () => page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  await page.goto(`/board/e2e-cm/${postId}`);
  const long = page.locator(`#comment-${commentId(LONG)}`);
  await expect(long.locator("ul")).toContainText(`${LONG}z`);
  await long.getByRole("button", { name: "답글" }).click();
  await expect(long.getByRole("textbox", { name: "답글" })).toBeVisible();
  expect(await overflow(), "보기 가로 넘침(px)").toBeLessThanOrEqual(0);
});
