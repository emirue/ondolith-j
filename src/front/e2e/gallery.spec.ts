import type { Page } from "@playwright/test";
import { adminPost } from "./mailbox";
import { ADMIN_EMAIL, ADMIN_PASSWORD, expect, installSite, login, loginAdmin, test } from "./stack";

/**
 * 2-E1 갤러리(스펙 6.7 P2E-7). 실제 jar 위에서 회원이 쓰기 화면으로 사진을 올려(P-214) 글을 쓰고, 갤러리 목록 카드가 그 썸네일을 받는다.
 * CSP 예외를 받지 않는다(기본 문맥 guard).
 */

const MEMBER = "gallery-member@ondolith.test";
const THUMB = /^\/api\/media\/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\/thumb$/;

/** 캔버스에 그린 w×h 를 toBlob("image/jpeg") 로 만든 바이트(editor.spec 의 photoBytes 꼴) — 고정 파일을 커밋하지 않는다. */
async function photoBytes(page: Page, w: number, h: number): Promise<Buffer> {
  const bytes = await page.evaluate(async ([w, h]) => {
    const canvas = document.createElement("canvas");
    canvas.width = w;
    canvas.height = h;
    const g = canvas.getContext("2d")!;
    g.fillStyle = "#36c";
    g.fillRect(0, 0, w, h);
    g.fillStyle = "#fc3";
    g.fillRect(w / 4, h / 4, w / 2, h / 2);
    const blob = await new Promise<Blob>((r) => canvas.toBlob((b) => r(b!), "image/jpeg"));
    return [...new Uint8Array(await blob.arrayBuffer())];
  }, [w, h]);
  return Buffer.from(bytes);
}

test("회원이 사진을 넣은 글을 쓰면 갤러리 카드에 그 썸네일이 보이고, 320px 에서 가로 스크롤이 없다", async ({ page, stack }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  await adminPost(page, "/api/admin/boards", 201, { name: "E2E 갤러리", slug: "e2e-gl", skin: "default", per_page: 20, list_style: "gallery", preset: "public" });
  // 회원은 SQL 로(2-B 해석 27): admin 의 해시를 복사한 인증한 계정. 표시 이름과 다른 글 제목은 공백 없는 긴 글자 — 320px 에서 넘치지 않는지 본다
  expect(stack.sql(`INSERT INTO users (email, password_hash, display_name, email_verified_at) SELECT '${MEMBER}', password_hash, '${"g".repeat(100)}', now() `
    + `FROM users WHERE email = '${ADMIN_EMAIL}'`)).toBe("INSERT 0 1");
  const LONG = "y".repeat(200);
  expect(stack.sql(`INSERT INTO posts (board_id, author_id, title, body, body_html) SELECT b.id, u.id, '${LONG}', '본문', '<p>본문</p>' `
    + `FROM boards b, users u WHERE b.slug = 'e2e-gl' AND u.email = '${MEMBER}'`)).toBe("INSERT 0 1");

  await page.context().clearCookies();
  expect(await login(page, MEMBER, ADMIN_PASSWORD)).toBe(204);

  // 쓰기 화면에서 사진을 올린다(P-214)
  await page.goto("/board/e2e-gl/write");
  await expect(page.getByRole("heading", { level: 1, name: "글쓰기" })).toBeVisible();
  await page.getByLabel("제목").fill("사진 글");
  await expect(page.getByText("올린 사진은 주소를 아는 누구나 볼 수 있습니다. 비밀글·비공개 게시판에 넣어도 같습니다")).toBeVisible();
  const buffer = await photoBytes(page, 1200, 900);
  const uploaded = page.waitForResponse((r) => r.request().method() === "POST" && new URL(r.url()).pathname === "/api/boards/e2e-gl/media");
  const chooser = page.waitForEvent("filechooser");
  await page.getByRole("button", { name: "사진", exact: true }).click();
  await (await chooser).setFiles({ name: "p.jpg", mimeType: "image/jpeg", buffer });
  expect((await uploaded).status()).toBe(201);
  await expect(page.locator(".ProseMirror img")).toHaveAttribute("src", /^\/api\/media\/[0-9a-f-]{36}$/);
  await page.getByRole("button", { name: "저장" }).click();
  await expect(page.getByRole("heading", { level: 1, name: "사진 글" })).toBeVisible();

  // 갤러리 카드가 그 글의 썸네일(긴 변 480)을 받는다
  await page.goto("/board/e2e-gl");
  const card = page.getByRole("list", { name: "글 목록" }).getByRole("listitem").filter({ has: page.getByRole("link", { name: "사진 글" }) });
  const img = card.locator("img");
  await expect(img).toHaveAttribute("src", THUMB);
  await expect.poll(() => img.evaluate((el: HTMLImageElement) => (el.complete ? el.naturalWidth : 0)), "썸네일 너비").toBe(480);
  // 표지 없는 글은 그림 없는 카드
  await expect(page.getByRole("listitem").filter({ has: page.getByRole("link", { name: LONG }) }).locator("img")).toHaveCount(0);

  // 320px: 공백 없는 긴 제목·글쓴이 이름이 있는 갤러리와 사진 단추가 있는 쓰기 화면
  await page.setViewportSize({ width: 320, height: 700 });
  const overflow = () => page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  await page.goto("/board/e2e-gl");
  await expect(page.getByRole("link", { name: LONG })).toBeVisible();
  expect(await overflow(), "갤러리 가로 넘침(px)").toBeLessThanOrEqual(0);
  await page.goto("/board/e2e-gl/write");
  await expect(page.getByRole("button", { name: "사진", exact: true })).toBeVisible();
  expect(await overflow(), "사진 단추가 있는 쓰기 가로 넘침(px)").toBeLessThanOrEqual(0);
});
