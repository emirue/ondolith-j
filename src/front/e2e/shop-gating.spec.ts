import { expect, installSite, loginAdmin, test } from "./stack";

const WAIT = "사이트를 다시 띄우고 있습니다";

// 3-A1 P3A1-20. 설치 폼 기본값은 일반 사이트(cms)다. 로그인 직후라 재인증 창이 열려 있어 전환이 비밀번호를 묻지 않는다(계획 해석 14)
test("cms 사이트에는 카테고리 메뉴가 없고, 상호를 넣으면 바닥글에 보이며, 쇼핑몰로 바꾸면 카테고리를 만들 수 있고, 다시 일반으로 바꾸면 메뉴가 사라지며, 320px 에서 가로 스크롤이 없다", async ({ page, stack }) => {
  test.setTimeout(240_000);
  await installSite(page, stack);
  await loginAdmin(page);
  const nav = page.getByRole("navigation", { name: "관리자 메뉴" });
  await expect(nav.getByRole("link", { name: "사이트 설정" })).toBeVisible();
  await expect(nav.getByRole("link", { name: "카테고리" })).toHaveCount(0);

  // A-201 상호 → 공개 바닥글(유형과 무관)
  await nav.getByRole("link", { name: "사이트 설정" }).click();
  await page.getByLabel("상호", { exact: true }).fill("E2E 상호");
  await page.getByRole("button", { name: "저장", exact: true }).click();
  await expect(page.getByTestId("notice")).toHaveText("사이트 설정을 저장했습니다");
  await page.goto("/");
  await expect(page.getByRole("contentinfo").locator("dl")).toHaveText("상호E2E 상호");

  // 쇼핑몰로 바꾼다 → 대기 → 새로 읽힌 A-201(앞 문서의 window 값이 없다)
  const switchTo = async (label: string, now: string) => {
    await page.goto("/admin/settings");
    const card = page.getByRole("region", { name: "사이트 유형" });
    await card.getByLabel(label, { exact: true }).check();
    await card.getByRole("button", { name: "유형 바꾸기" }).click();
    const dialog = page.getByRole("alertdialog", { name: "사이트 유형을 바꿀까요?" });
    await page.evaluate(() => Reflect.set(window, "__beforeSwitch", true));
    await dialog.getByRole("button", { name: "확인" }).click();
    await expect(card.getByRole("status")).toHaveText(WAIT);
    await expect(page.getByRole("region", { name: "사이트 유형" })).toContainText(`지금 유형: ${now}`, { timeout: 90_000 });
    expect(await page.evaluate(() => Reflect.get(window, "__beforeSwitch"))).toBeUndefined();
    expect(new URL(page.url()).pathname).toBe("/admin/settings");
  };
  await switchTo("쇼핑몰", "쇼핑몰");

  // 카테고리 메뉴가 생긴다. 부모·자식을 만들면 자식이 부모 줄 아래 하위 목록에 있다
  await nav.getByRole("link", { name: "카테고리" }).click();
  await expect(page.getByRole("heading", { name: "카테고리", level: 2 })).toBeVisible();
  const list = page.getByRole("list", { name: "카테고리 목록" });
  const add = async (name: string, slug: string, parent?: string) => {
    await page.getByLabel("이름", { exact: true }).fill(name);
    await page.getByLabel("주소", { exact: true }).fill(slug);
    if (parent) await page.getByLabel("상위 카테고리").selectOption({ label: parent });
    await page.getByRole("button", { name: "추가" }).click();
    await expect(list.getByText(name, { exact: true })).toBeVisible();
  };
  await add("옷", "clothes");
  await add("셔츠", "shirts", "옷");
  const clothes = list.getByRole("listitem").filter({ has: page.getByText("clothes", { exact: true }) }).first();
  await expect(clothes.getByRole("list").getByText("셔츠", { exact: true })).toBeVisible();

  // shop 이면 A-201 에 의무 칸 경고가 보인다(상호만 넣었다)
  await nav.getByRole("link", { name: "사이트 설정" }).click();
  await expect(page.getByText("사업자 정보가 비어 있습니다: 대표자명, 사업자등록번호, 통신판매업신고번호, 주소, 전화번호, 이메일, 개인정보관리책임자 — 전자상거래법 표시 의무 항목입니다")).toBeVisible();

  // 320px: 사업자 절·유형 카드, 카테고리 트리, 바닥글 사업자 줄
  await page.setViewportSize({ width: 320, height: 700 });
  const overflow = () => page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  await page.goto("/admin/settings");
  await expect(page.getByRole("region", { name: "사이트 유형" })).toBeVisible();
  expect(await overflow(), "/admin/settings").toBeLessThanOrEqual(0);
  await page.goto("/admin/shop/categories");
  await expect(list.getByText("셔츠", { exact: true })).toBeVisible();
  expect(await overflow(), "/admin/shop/categories").toBeLessThanOrEqual(0);
  await page.goto("/");
  await expect(page.getByRole("contentinfo").locator("dl")).toHaveText("상호E2E 상호");
  expect(await overflow(), "/").toBeLessThanOrEqual(0);
  await page.setViewportSize({ width: 1280, height: 720 });

  // 일반 사이트로 되돌리면 메뉴가 사라지고 주소는 「찾을 수 없습니다」. 카테고리 행은 남는다(데이터는 지우지 않는다)
  await switchTo("일반 사이트", "일반 사이트");
  await expect(nav.getByRole("link", { name: "사이트 설정" })).toBeVisible();
  await expect(nav.getByRole("link", { name: "카테고리" })).toHaveCount(0);
  await page.goto("/admin/shop/categories");
  await expect(page.getByRole("heading", { name: "찾을 수 없습니다" })).toBeVisible();
  expect(stack.sql("SELECT count(*) FROM categories")).toBe("2");
});
