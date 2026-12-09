import { adminPost } from "./mailbox";
import { ADMIN_EMAIL, ADMIN_PASSWORD, expect, installSite, login, loginAdmin, test } from "./stack";

/**
 * 2-C 커스텀 필드(스펙 4.6 P2C-1). 실제 jar 위에서 관리자가 A-306 화면으로 필드를 더하면, 코드 수정 없이 회원의 쓰기 폼·보기·목록에 나온다.
 * 게시판은 API 로, 회원은 SQL 로 만든다(2-B 해석 27). CSP 예외를 받지 않는다(guard).
 */

const MEMBER = "member@ondolith.test";

test("관리자가 A-306 에서 필수 고르기 필드를 더하면 코드 수정 없이 쓰기 폼·목록·보기에 나오고, 320px 에서 가로 스크롤이 없다", async ({ page, stack }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  const created = await adminPost(page, "/api/admin/boards", 201, { name: "필드 게시판", slug: "e2e-cf", skin: "default", per_page: 20, preset: "public" });
  const boardId = ((await created.json()) as { id: string }).id;
  expect(stack.sql(`INSERT INTO users (email, password_hash, display_name, email_verified_at) SELECT '${MEMBER}', password_hash, '회원', now() `
    + `FROM users WHERE email = '${ADMIN_EMAIL}'`)).toBe("INSERT 0 1");

  // 관리자: A-305 에서 「필드 관리」로 가서 필드 둘을 더한다
  await page.goto(`/admin/boards/${boardId}`);
  await page.getByRole("link", { name: "필드 관리" }).click();
  await expect(page.getByRole("heading", { name: "게시판 필드" })).toBeVisible();
  await page.getByLabel("키").fill("color");
  await page.getByLabel("라벨").fill("색");
  await page.getByLabel("타입").selectOption({ label: "하나 고르기" });
  await page.getByLabel("선택지(한 줄에 하나)").fill("빨강\n파랑");
  await page.getByRole("checkbox", { name: "필수" }).check();
  await page.getByRole("checkbox", { name: "목록에 보임" }).check();
  await page.getByRole("button", { name: "저장" }).click();
  await expect(page.getByText("필드를 저장했습니다")).toBeVisible();
  const list = page.getByRole("list", { name: "필드 목록" });
  await expect(list.getByRole("listitem")).toHaveCount(1);
  await expect(list).toContainText("색");
  await page.getByLabel("키").fill("site");
  await page.getByLabel("라벨").fill("누리집");
  await page.getByLabel("타입").selectOption({ label: "주소" });
  await page.getByLabel("순서").fill("1");
  await page.getByRole("button", { name: "저장" }).click();
  await expect(list.getByRole("listitem")).toHaveCount(2);
  await expect(list.getByRole("listitem").nth(1)).toContainText("누리집");

  // 회원: 필수 「색」 없이 저장하면 칸 옆 「입력해 주세요」, 고른 뒤 저장한다. 「누리집」은 비운다
  await page.context().clearCookies();
  expect(await login(page, MEMBER, ADMIN_PASSWORD)).toBe(204);
  await page.goto("/board/e2e-cf/write");
  await expect(page.getByRole("heading", { level: 1, name: "글쓰기" })).toBeVisible();
  await page.getByLabel("제목").fill("필드 글");
  await page.getByRole("textbox", { name: "본문" }).click();
  await page.keyboard.type("field body");
  const color = page.getByRole("combobox", { name: "색 (필수)" });
  await page.getByRole("button", { name: "저장" }).click();
  await expect(color).toHaveAccessibleDescription("입력해 주세요");
  await color.selectOption("파랑");
  await page.getByRole("button", { name: "저장" }).click();
  await expect(page.getByRole("heading", { level: 1, name: "필드 글" })).toBeVisible();
  await expect(page.getByText("글을 저장했습니다")).toBeVisible();
  await expect(page.locator("main dl dt")).toHaveText(["색"]);
  await expect(page.locator("main dl dd")).toHaveText(["파랑"]);
  const postId = new URL(page.url()).pathname.split("/").pop()!;
  expect(stack.sql(`SELECT custom_fields::text FROM posts WHERE id = '${postId}'`)).toBe('{"color": "파랑"}');

  // 목록 첫 줄의 제목 아래 「색 파랑」
  await page.goto("/board/e2e-cf");
  await expect(page.getByRole("list", { name: "글 목록" }).getByRole("listitem").first()).toContainText("색 파랑");

  // 320px: 공백 없는 100자 라벨(SQL 로 바꿈)이 있는 쓰기·목록·보기
  const LONG = "x".repeat(100);
  expect(stack.sql(`UPDATE board_fields SET label = '${LONG}' WHERE key = 'color'`)).toBe("UPDATE 1");
  await page.setViewportSize({ width: 320, height: 700 });
  const overflow = () => page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  await page.goto("/board/e2e-cf/write");
  await expect(page.getByRole("combobox", { name: `${LONG} (필수)` })).toBeVisible();
  expect(await overflow(), "쓰기 가로 넘침(px)").toBeLessThanOrEqual(0);
  await page.goto("/board/e2e-cf");
  await expect(page.getByRole("list", { name: "글 목록" }).getByRole("listitem").first()).toContainText(`${LONG} 파랑`);
  expect(await overflow(), "목록 가로 넘침(px)").toBeLessThanOrEqual(0);
  await page.goto(`/board/e2e-cf/${postId}`);
  await expect(page.locator("main dl dt")).toHaveText([LONG]);
  expect(await overflow(), "보기 가로 넘침(px)").toBeLessThanOrEqual(0);
});
