import { adminPost } from "./mailbox";
import { expect, installSite, loginAdmin, test } from "./stack";

/**
 * 2-F 통합 검색(스펙 7.5 P2F-10). 실제 jar 위에서 방문자가 키보드만으로 찾는다. 게시판·글은 관리자(superuser)가 API 로 만든다.
 * CSP 예외를 받지 않는다(guard).
 */
test("방문자가 머리글 검색 칸에서 키보드로 찾고 결과에서 글로 가며, 320px 에서 가로 스크롤이 없다", async ({ page, stack }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  await adminPost(page, "/api/admin/boards", 201, { name: "검색 게시판", slug: "e2e-sr", skin: "default", per_page: 20, preset: "public", allow_secret: true });
  await adminPost(page, "/api/boards/e2e-sr/posts", 201, { title: "검색낱말 소개", body_html: "<p>소개 본문</p>" });
  await adminPost(page, "/api/boards/e2e-sr/posts", 201, { title: "검색낱말 비밀", body_html: "<p>비밀 본문</p>", secret: true });

  // 익명 방문자
  await page.context().clearCookies();
  await page.goto("/");
  await expect(page.getByRole("heading", { level: 1, name: "E2E 사이트" })).toBeFocused();
  await page.getByRole("banner").getByRole("searchbox", { name: "검색어" }).focus();
  await page.keyboard.type("검색낱말");
  await page.keyboard.press("Enter");
  await expect(page).toHaveURL(`/search?${new URLSearchParams({ q: "검색낱말" })}`);
  await expect(page.getByText("전체 1건")).toBeVisible();
  const result = page.getByRole("list", { name: "검색 결과" }).getByRole("link", { name: "검색낱말 소개" });
  await expect(result).toBeVisible();
  // 읽을 수 없는 비밀글은 제목도 요약도 없다
  await expect(page.getByText("검색낱말 비밀")).toHaveCount(0);
  await result.focus();
  await page.keyboard.press("Enter");
  await expect(page.getByRole("heading", { level: 1, name: "검색낱말 소개" })).toBeVisible();

  // 320px: 검색 칸이 있는 머리글과 결과 화면
  await page.setViewportSize({ width: 320, height: 700 });
  const overflow = () => page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  await page.goto("/");
  await expect(page.getByRole("banner").getByRole("searchbox", { name: "검색어" })).toBeVisible();
  expect(await overflow(), "/").toBeLessThanOrEqual(0);
  await page.goto(`/search?${new URLSearchParams({ q: "검색낱말" })}`);
  await expect(page.getByText("전체 1건")).toBeVisible();
  expect(await overflow(), "/search").toBeLessThanOrEqual(0);
});
