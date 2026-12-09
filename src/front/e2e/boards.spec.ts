import type { Locator, Page } from "@playwright/test";
import { adminPost } from "./mailbox";
import { ADMIN_EMAIL, ADMIN_PASSWORD, compose, expect, hasEditor, hasUpload, installSite, login, loginAdmin, offline, scripts, test, watch } from "./stack";

/**
 * 2-B 공개 게시판(스펙 3.6 P2B-11·12). 오프라인 둘은 빌드 산출물 + CSP 위에서 모의 응답으로, 흐름 하나는 실제 jar 위에서.
 * 세 시험 모두 CSP 예외를 받지 않는다 — 기본 문맥은 guard, 새 문맥은 watch(...).check().
 */

const U = "00000000-0000-4000-8000-0000000000e2";
const AT = "2026-12-01T00:00:00Z";
const BOARD = { slug: "e2e", name: "E2E 게시판", skin: "default", per_page: 20, allow_secret: false, can: { write: true } };
const ITEM = { id: U, title: "모의 글", author_name: "모의", created_at: AT, view_count: 0, pinned: false, secret: false };
const POST = { ...ITEM, body_html: "<p>모의 본문</p>", updated_at: AT, can: { edit: false } };

/** 게시판·목록·글 모의. offline() 뒤에 건다(뒤에 건 route 가 먼저 받는다). 경로는 함수로 — 글로브로는 목록과 글이 헷갈린다. */
async function mockBoard(page: Page) {
  await page.route((url) => url.pathname === "/api/boards/e2e", (r) => r.fulfill({ json: BOARD }));
  await page.route((url) => url.pathname === "/api/boards/e2e/posts", (r) => r.fulfill({ json: { items: [ITEM], total: 1, page: 1, last_page: 1 } }));
  await page.route((url) => url.pathname === `/api/boards/e2e/posts/${U}`, (r) => r.fulfill({ json: POST }));
}

test("공개 목록·보기 JS 에는 편집기·올리기 표지가 없고 쓰기 화면에는 편집기 표지가 있다", async ({ page, browser }) => {
  const publicJs = scripts(page.context());
  await offline(page);
  await mockBoard(page);
  await page.goto("/board/e2e");
  await expect(page.getByRole("heading", { level: 1, name: "E2E 게시판" })).toBeVisible();
  await expect(page.getByRole("link", { name: "모의 글" })).toBeVisible();
  await page.goto(`/board/e2e/${U}`);
  await expect(page.getByRole("heading", { level: 1, name: "모의 글" })).toBeVisible();
  await page.waitForLoadState("networkidle");
  const visitor = await publicJs();
  expect(visitor.length, "내려받은 JS").toBeGreaterThan(0);
  expect(visitor.filter(hasEditor).length, "편집기 표지가 든 공개 목록·보기 JS").toBe(0);
  expect(visitor.filter(hasUpload).length, "올리기 표지가 든 공개 목록·보기 JS").toBe(0);

  // 반대 단언: 같은 빌드의 공개 쓰기 화면은 편집기를 받는다 — 위의 0 이 뜻이 있다
  const writer = await browser.newContext();
  const seen = await watch(writer);
  const writerJs = scripts(writer);
  const w = await writer.newPage();
  await offline(w, {});
  await mockBoard(w);
  await w.goto("/board/e2e/write");
  await expect(w.getByRole("heading", { level: 1, name: "글쓰기" })).toBeVisible();
  await expect(w.getByRole("textbox", { name: "본문" })).toBeVisible();
  await w.waitForLoadState("networkidle");
  const written = await writerJs();
  expect(written.filter(hasEditor).length, "편집기 표지가 든 쓰기 JS").toBeGreaterThan(0);
  // 2-B 해석 18 → 2-E1: 편집기는 올리기를 함수 prop 으로 받는다 — 공개 쓰기 JS 에는 관리자 올리기 경로 글자가 없고, 사진은 P-214 로 올린다
  expect(written.filter(hasUpload).length, "관리자 올리기 경로가 든 공개 쓰기 JS").toBe(0);
  await expect(w.getByRole("button", { name: "사진" })).toHaveCount(1);
  seen.check();
  await writer.close();
});

test("공개 쓰기 화면에서 한글 IME 조합(ㅎ→하→한)이 그대로 남는다", async ({ page }) => {
  await page.addInitScript(() => {
    const comp = { start: 0, update: 0, end: 0 };
    Reflect.set(window, "__comp", comp);
    document.addEventListener("compositionstart", () => comp.start++, true);
    document.addEventListener("compositionupdate", () => comp.update++, true);
    document.addEventListener("compositionend", () => comp.end++, true);
  });
  const errors: string[] = [];
  page.on("pageerror", (e) => errors.push(e.message));
  await offline(page, {});
  await mockBoard(page);
  await page.goto("/board/e2e/write");
  const area = page.getByRole("textbox", { name: "본문" });
  await area.click();
  await expect(area).toBeFocused();
  await compose(await page.context().newCDPSession(page), ["ㅎ", "하", "한"]);
  await expect(area).toHaveText("한");
  const c = await page.evaluate(() => Reflect.get(window, "__comp") as { start: number; update: number; end: number });
  console.log("공개 쓰기 조합 이벤트", JSON.stringify(c));
  // 대조: 흉내가 실제로 조합 경로를 탔다(insertText 만으로 통과하지 못하게)
  expect(c.start).toBeGreaterThanOrEqual(1);
  expect(c.end).toBe(1);
  expect(errors).toEqual([]);
});

const MEMBER = "member@ondolith.test";

/** 초점이 목표에 닿을 때까지 Tab 을 누른다 — 머리글 메뉴·도구 막대 단추 수에 기대지 않게. */
async function tabTo(page: Page, target: Locator) {
  for (let i = 0; i < 40 && !(await target.evaluate((el) => el === document.activeElement)); i++) await page.keyboard.press("Tab");
  await expect(target).toBeFocused();
}

test("회원이 키보드만으로 글을 쓰고 목록 1쪽에서 보고 지우며, 쪽 이동은 번호·마지막으로 가고, 320px 에서 가로 스크롤이 없다", async ({ page, stack }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  await adminPost(page, "/api/admin/boards", 201, { name: "E2E 게시판", slug: "e2e", skin: "default", per_page: 2, preset: "public" });
  // 회원은 SQL 로(해석 27): admin 의 해시를 복사한 인증한 계정. 표시 이름은 공백 없는 100자 — 320px 에서 넘치지 않는지 본다
  expect(stack.sql(`INSERT INTO users (email, password_hash, display_name, email_verified_at) SELECT '${MEMBER}', password_hash, '${"a".repeat(100)}', now() `
    + `FROM users WHERE email = '${ADMIN_EMAIL}'`)).toBe("INSERT 0 1");
  const insert = (title: string, from = "") => stack.sql(`INSERT INTO posts (board_id, author_id, title, body, body_html) SELECT b.id, u.id, ${title}, '본문', '<p>본문</p>' `
    + `FROM boards b, users u${from} WHERE b.slug = 'e2e' AND u.email = '${MEMBER}'`);
  expect(insert("'글 ' || g", ", generate_series(1, 22) g")).toBe("INSERT 0 22");
  // 따로 넣어 가장 최근 글이다 — 한 문장으로 넣은 글은 created_at 이 같아 id 순으로 흩어진다
  const LONG = "x".repeat(200);
  expect(insert(`'${LONG}'`)).toBe("INSERT 0 1");
  const longId = stack.sql(`SELECT id FROM posts WHERE title = '${LONG}'`);

  await page.context().clearCookies();
  expect(await login(page, MEMBER, ADMIN_PASSWORD)).toBe(204);

  // 키보드만으로 쓴다
  const TITLE = "keyboard post";
  await page.goto("/board/e2e");
  await expect(page.getByRole("heading", { level: 1, name: "E2E 게시판" })).toBeFocused();
  await tabTo(page, page.getByRole("link", { name: "글쓰기" }));
  await page.keyboard.press("Enter");
  await expect(page.getByRole("heading", { level: 1, name: "글쓰기" })).toBeFocused();
  await tabTo(page, page.getByLabel("제목"));
  await page.keyboard.type(TITLE);
  await tabTo(page, page.getByRole("textbox", { name: "본문" }));
  await page.keyboard.type("typed body");
  await tabTo(page, page.getByRole("button", { name: "저장" }));
  await page.keyboard.press("Enter");
  await expect(page.getByRole("heading", { level: 1, name: TITLE })).toBeFocused();
  await expect(page.getByText("글을 저장했습니다")).toBeVisible();
  await expect(page.locator("main .rich")).toHaveText("typed body");

  // 목록 1쪽 첫 줄이 그 글이다
  await tabTo(page, page.getByRole("link", { name: "목록" }));
  await page.keyboard.press("Enter");
  await expect(page.getByRole("heading", { level: 1, name: "E2E 게시판" })).toBeFocused();
  await expect(page.getByText("전체 24건")).toBeVisible();
  const first = page.getByRole("list", { name: "글 목록" }).getByRole("listitem").first().getByRole("link");
  await expect(first).toHaveText(TITLE);

  // 보고 지운다
  await tabTo(page, first);
  await page.keyboard.press("Enter");
  await expect(page.getByRole("heading", { level: 1, name: TITLE })).toBeFocused();
  await tabTo(page, page.getByRole("button", { name: "삭제" }));
  await page.keyboard.press("Enter");
  const dialog = page.getByRole("alertdialog", { name: "글을 지울까요?" });
  await expect(dialog).toBeVisible();
  await tabTo(page, dialog.getByRole("button", { name: "확인" }));
  await page.keyboard.press("Enter");
  await expect(page.getByText("글을 지웠습니다")).toBeVisible();
  await expect(page.getByRole("heading", { level: 1, name: "E2E 게시판" })).toBeVisible();
  await expect(page.getByText("전체 23건")).toBeVisible();
  await expect(page.getByRole("link", { name: TITLE })).toHaveCount(0);
  expect(stack.sql(`SELECT count(*) FROM posts WHERE title = '${TITLE}'`)).toBe("0");

  // 쪽 이동: 번호·마지막(23건 / 쪽당 2 = 12쪽)
  const pager = page.getByRole("navigation", { name: "쪽 이동" });
  await pager.getByRole("link", { name: "2", exact: true }).click();
  await expect(page).toHaveURL(/[?&]page=2(&|$)/);
  await expect(pager.locator('[aria-current="page"]')).toHaveText("2");
  await pager.getByRole("link", { name: "마지막" }).click();
  await expect(pager.locator('[aria-current="page"]')).toHaveText("12");

  // 320px: 공백 없는 긴 제목·글쓴이 이름이 있는 목록·보기와 쓰기 화면
  await page.setViewportSize({ width: 320, height: 700 });
  const overflow = () => page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  await page.goto("/board/e2e");
  await expect(page.getByRole("link", { name: LONG })).toBeVisible();
  expect(await overflow(), "목록 가로 넘침(px)").toBeLessThanOrEqual(0);
  await page.goto(`/board/e2e/${longId}`);
  await expect(page.getByRole("heading", { level: 1, name: LONG })).toBeVisible();
  expect(await overflow(), "보기 가로 넘침(px)").toBeLessThanOrEqual(0);
  await page.goto("/board/e2e/write");
  await expect(page.getByRole("textbox", { name: "본문" })).toBeVisible();
  expect(await overflow(), "쓰기 가로 넘침(px)").toBeLessThanOrEqual(0);
});
