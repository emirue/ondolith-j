import type { Page } from "@playwright/test";
import { adminPost } from "./mailbox";
import { expect, installSite, loginAdmin, test } from "./stack";

/**
 * 3-A2 P3A2-25. 실제 jar 위에서 쇼핑몰 관리자가 상품을 만들고 옵션·조합·재고·사진을 다룬다. CSP 예외를 받지 않는다(기본 문맥 guard).
 * shop 전환은 API 로 한다(계획 해석 11) — 로그인 직후라 재인증 창이 열려 있다.
 */

/** 캔버스에 그린 작은 png 바이트(gallery.spec 의 photoBytes 꼴) — 고정 파일을 커밋하지 않는다. */
async function pngBytes(page: Page): Promise<Buffer> {
  const bytes = await page.evaluate(async () => {
    const canvas = document.createElement("canvas");
    canvas.width = 64;
    canvas.height = 48;
    const g = canvas.getContext("2d")!;
    g.fillStyle = "#c33";
    g.fillRect(0, 0, 64, 48);
    const blob = await new Promise<Blob>((r) => canvas.toBlob((b) => r(b!), "image/png"));
    return [...new Uint8Array(await blob.arrayBuffer())];
  });
  return Buffer.from(bytes);
}

test("쇼핑몰 관리자가 카테고리와 상품을 만들고, 옵션으로 조합 넷을 만들어 재고를 더하고, 사진을 올려 대표로 보며, 숨김일 때 공개 사진은 404 이고 공개로 바꾸면 200 이며, 작업 로그에 조합 수정이 있고, 320px 에서 가로 스크롤이 없다", async ({ page, stack }) => {
  test.setTimeout(240_000);
  await installSite(page, stack);
  await loginAdmin(page);
  await adminPost(page, "/api/admin/site-type", 202, { type: "shop" });
  // 다시 뜨는 동안 /api/site 는 연결이 끊기거나 5xx 다
  await expect.poll(async () => {
    const r = await page.request.get("/api/site").catch(() => null);
    return r?.ok() ? (await r.json()).type : null;
  }, { timeout: 60_000 }).toBe("shop");

  // 카테고리 「옷」
  await page.goto("/admin/shop/categories");
  await page.getByLabel("이름", { exact: true }).fill("옷");
  await page.getByLabel("주소", { exact: true }).fill("clothes");
  await page.getByRole("button", { name: "추가" }).click();
  await expect(page.getByRole("list", { name: "카테고리 목록" }).getByText("옷", { exact: true })).toBeVisible();

  // 메뉴의 「상품」 → 새 상품 → 만든 상품의 편집 주소
  const nav = page.getByRole("navigation", { name: "관리자 메뉴" });
  await nav.getByRole("link", { name: "상품", exact: true }).click();
  await expect(page.getByRole("heading", { name: "상품", level: 2 })).toBeVisible();
  await page.getByRole("link", { name: "새 상품" }).click();
  await page.getByLabel("이름", { exact: true }).fill("E2E 셔츠");
  await page.getByLabel("주소", { exact: true }).fill("e2e-shirt");
  await page.getByLabel("기본가").fill("12,000");
  await page.getByRole("group", { name: "카테고리" }).getByRole("checkbox", { name: "옷" }).check();
  await page.getByRole("button", { name: "만들기" }).click();
  await expect(page.getByRole("heading", { name: "상품 편집", level: 2 })).toBeVisible();
  await expect(page).toHaveURL(/\/admin\/shop\/products\/[0-9a-f-]{36}$/);
  const edit = new URL(page.url()).pathname;
  await expect(page.getByLabel("기본가")).toHaveValue("12000");

  // 옵션 「색상」 빨강·파랑, 「사이즈」 S·M → 확인 → 조합 넷(옵션 없는 첫 조합은 빠진 조합으로 간다)
  const add = page.getByRole("button", { name: "그룹 더하기" });
  await add.click();
  await page.getByLabel("그룹 1 이름").fill("색상");
  await page.getByLabel("그룹 1 값(한 줄에 값 하나)").fill("빨강\n파랑");
  await add.click();
  await page.getByLabel("그룹 2 이름").fill("사이즈");
  await page.getByLabel("그룹 2 값(한 줄에 값 하나)").fill("S\nM");
  await page.getByRole("button", { name: "옵션 저장" }).click();
  await page.getByRole("alertdialog", { name: "옵션을 저장할까요?" }).getByRole("button", { name: "확인" }).click();
  await expect(page.getByTestId("notice")).toHaveText("옵션을 저장했습니다");
  const table = page.getByRole("table", { name: "조합", exact: true });
  await expect(table.locator("tbody tr")).toHaveCount(4);
  // 행 차례는 서버 정렬(만든 시각, id)이다 — 한 문장으로 만든 조합끼리는 id(무작위) 순이라 집합으로 본다
  expect((await table.locator("tbody tr td:first-child").allTextContents()).sort()).toEqual(["빨강 / M", "빨강 / S", "파랑 / M", "파랑 / S"]);

  // 「빨강 / S」 재고 조정 5 → 저장 → 표의 재고 5, 조정 칸은 빈다
  await page.getByLabel("빨강 / S 재고 조정").fill("5");
  await page.getByRole("button", { name: "조합 저장" }).click();
  await expect(page.getByTestId("notice")).toHaveText("조합을 저장했습니다");
  await expect(table.getByRole("row").filter({ has: page.getByRole("cell", { name: "빨강 / S", exact: true }) }).locator("td").nth(5)).toHaveText("5");
  await expect(page.getByLabel("빨강 / S 재고 조정")).toHaveValue("");

  // 사진 한 장 → 「대표」
  await page.getByLabel("사진 올리기 (jpg·png, 한 장 10MB, 상품마다 10장)").setInputFiles({ name: "p.png", mimeType: "image/png", buffer: await pngBytes(page) });
  const photos = page.getByRole("list", { name: "상품 사진" });
  await expect(photos.getByRole("listitem")).toHaveCount(1);
  await expect(photos.getByRole("listitem")).toContainText("대표");
  const thumb = photos.getByRole("img", { name: "E2E 셔츠 사진 1" });
  await expect.poll(() => thumb.evaluate((el: HTMLImageElement) => (el.complete ? el.naturalWidth : 0)), "관리 썸네일").toBeGreaterThan(0);
  const image = (await thumb.getAttribute("src"))!.split("/")[5];

  // 숨김이면 공개 사진은 404, 공개로 바꾸면 200
  expect((await page.request.get(`/api/shop/images/${image}`)).status()).toBe(404);
  await page.getByRole("checkbox", { name: "공개", exact: true }).check();
  await page.getByRole("button", { name: "저장", exact: true }).click();
  await expect(page.getByTestId("notice")).toHaveText("상품을 저장했습니다");
  expect((await page.request.get(`/api/shop/images/${image}`)).status()).toBe(200);

  // 작업 로그에 조합 수정
  await page.goto("/admin/oplog");
  await expect(page.getByRole("table", { name: "작업 로그" }).getByRole("cell", { name: "조합 수정", exact: true })).toBeVisible();

  // 320px: 목록과 편집 화면. 표는 상자 안에서만 민다
  await page.setViewportSize({ width: 320, height: 700 });
  const overflow = () => page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  await page.goto("/admin/shop/products");
  await expect(page.getByRole("table", { name: "상품 목록" }).getByRole("link", { name: "E2E 셔츠" })).toBeVisible();
  expect(await overflow(), "/admin/shop/products").toBeLessThanOrEqual(0);
  await page.goto(edit);
  await expect(page.getByRole("region", { name: "조합 표", exact: true })).toBeVisible();
  expect(await overflow(), "상품 편집").toBeLessThanOrEqual(0);
  await page.setViewportSize({ width: 1280, height: 720 });
});
