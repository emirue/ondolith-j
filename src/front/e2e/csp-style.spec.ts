import { expect, offline, test } from "./stack";

/**
 * 1-D 스펙 1절·8.4·17절 1·2: 빌드 산출물의 <meta> CSP(`style-src-attr 'none'`) 아래에서
 * CSSOM 쓰기(`style.setProperty`)는 통과하고 마크업식 `style` 속성 쓰기만 막힌다.
 * 구현이 없는 탐침이며, 지우지 않는다 — 「CSP 가 실제로 걸려 있다」의 회귀 시험이다.
 */

test("setProperty_로_쓴_사용자_정의_속성은_적용되고_위반이_없다", async ({ page }) => {
  await offline(page);
  await page.goto("/");
  const value = await page.evaluate(() => {
    document.documentElement.style.setProperty("--probe", "#123456");
    return getComputedStyle(document.documentElement).getPropertyValue("--probe").trim();
  });
  expect(value).toBe("#123456");
  // 받지 않은 CSP 위반 0 은 guard 가 끝에 단언한다
});

test("setProperty_는_값을_한_선언으로_가둔다", async ({ page }) => {
  // 관찰한 갈래(Chromium): `;}` 탈출 값은 거부돼 빈 문자열(body 는 그대로 block), `url(` 값은 사용자 정의 속성의 토큰 열로 그대로 남지만 어떤 속성도 쓰지 않아 요청이 없다.
  await offline(page);
  await page.goto("/");
  const seen = await page.evaluate(() => {
    const root = document.documentElement;
    root.style.setProperty("--probe2", "#123456;}body{display:none");
    const escape = getComputedStyle(root).getPropertyValue("--probe2");
    root.style.setProperty("--probe3", "url(//evil.example/a)");
    const url = getComputedStyle(root).getPropertyValue("--probe3");
    return { escape, url, bodyDisplay: getComputedStyle(document.body).display };
  });
  expect([seen.escape, "#123456;}body{display:none"]).toContain(seen.escape);
  expect([seen.url, "url(//evil.example/a)"]).toContain(seen.url);
  expect(seen.bodyDisplay).not.toBe("none");
});

test("setAttribute_style_은_CSP_에_막힌다", async ({ page, guard }) => {
  guard.allow((v) => v.directive === "style-src-attr");
  await offline(page);
  await page.goto("/");
  const color = await page.evaluate(() => {
    document.documentElement.setAttribute("style", "color:red");
    return getComputedStyle(document.documentElement).color;
  });
  await expect.poll(() => guard.violations.filter((v) => v.directive === "style-src-attr").length).toBeGreaterThanOrEqual(1);
  expect(color).not.toBe("rgb(255, 0, 0)");
});
