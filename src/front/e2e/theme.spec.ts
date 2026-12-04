import type { Browser, Page } from "@playwright/test";
import { activateTheme, expect, installSite, loginAdmin, test, watch, type Stack } from "./stack";

/**
 * 1-D1 스펙 10절 2·3·5·7·9, 17절 3·6·13: 실제 jar + 빌드 산출물(CSP) 위에서 활성 테마가 방문자 화면에 계산 값으로 나온다.
 * 모든 시험이 guard(기본 문맥)나 watch(방문자 문맥)로 CSP 위반 0·대화상자 0 을 본다.
 */

type Rgb = [number, number, number];

/** CSS 색 문자열(oklch 포함)을 캔버스 2D 로 sRGB 로 바꾼다. Chromium 이 못 읽는 문자열이면 던진다(스펙 17절 13). */
async function toRgb(page: Page, css: string): Promise<Rgb> {
  return page.evaluate((c) => {
    const ctx = document.createElement("canvas").getContext("2d")!;
    ctx.fillStyle = "#010203";
    ctx.fillStyle = c;
    if (ctx.fillStyle === "#010203") throw new Error(`캔버스가 색을 읽지 못함: ${c}`);
    ctx.fillRect(0, 0, 1, 1);
    const d = ctx.getImageData(0, 0, 1, 1).data;
    if (d[3] !== 255) throw new Error(`투명한 색: ${c}`);
    return [d[0], d[1], d[2]] as [number, number, number];
  }, css);
}

// WCAG 상대 휘도·대비 비율. 서버 코드를 import 하지 않는 독립 구현이다(스펙 9절)
const channel = (v: number) => (v / 255 <= 0.04045 ? v / 255 / 12.92 : ((v / 255 + 0.055) / 1.055) ** 2.4);
const luminance = ([r, g, b]: Rgb) => 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b);
const ratio = (a: Rgb, b: Rgb) => {
  const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x);
  return (hi + 0.05) / (lo + 0.05);
};

const bodyColors = (page: Page) =>
  page.evaluate(() => {
    const s = getComputedStyle(document.body);
    return { color: s.color, background: s.backgroundColor };
  });

const OCEAN_COLORS = {
  background: "#fbfdff", foreground: "#0b1b2b", muted: "#e6eef7", "muted-foreground": "#3a4d63",
  primary: "#0b5cad", "primary-foreground": "#ffffff", border: "#b8c7d9",
};
// 공유 벡터(themes.json)의 「전부 채움」 꼴. requires 는 빼고(코어가 0.0.1-SNAPSHOT 이라 0.1.0 은 requires 상태가 된다) 간격·모서리만 바꾼다
const OCEAN = {
  format: 1, key: "ocean", name: "오션", author: "예시 제작자", version: "1.0.0", base: "light",
  colors: OCEAN_COLORS, font: "sans", density: "compact", radius: "large", layout: { header: "bar", menu: "inline" },
};

/** DB 에 행을 직접 넣는다(CHECK 는 object·4096B 뿐). */
function insertTheme(stack: Stack, key: string, definition: object) {
  expect(stack.sql(`INSERT INTO themes (key, definition) VALUES ('${key}', '${JSON.stringify(definition)}'::jsonb)`)).toBe("INSERT 0 1");
}

/** 별도 문맥의 방문자(쿠키 없음). 끝에 seen.check() 로 CSP 위반·대화상자 0 을 본다. */
async function visitor(browser: Browser) {
  const ctx = await browser.newContext();
  const seen = await watch(ctx);
  return { ctx, seen, guest: await ctx.newPage() };
}

test("내장 dark 를 켜면 방문자 화면이 어두워진다", async ({ page, stack, browser }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  const { ctx, seen, guest } = await visitor(browser);

  await guest.goto("/");
  await expect(guest.getByRole("heading", { name: "E2E 사이트" })).toBeVisible();
  await expect(guest.locator("html")).not.toHaveClass(/dark/);
  expect(luminance(await toRgb(guest, (await bodyColors(guest)).background))).toBeGreaterThan(0.5);

  await activateTheme(page, "dark"); // 재시작·재빌드 없이
  await guest.goto("/");
  await expect(guest.locator("html")).toHaveClass(/dark/);
  expect(luminance(await toRgb(guest, (await bodyColors(guest)).background))).toBeLessThan(0.2);

  await activateTheme(page, "default");
  await guest.goto("/");
  await expect(guest.locator("html")).not.toHaveClass(/dark/);
  expect(luminance(await toRgb(guest, (await bodyColors(guest)).background))).toBeGreaterThan(0.5);
  seen.check();
  await ctx.close();
});

test("사용자 정의 테마의 색·간격·모서리가 방문자 화면에 계산 값으로 나온다", async ({ page, stack, browser }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  const { ctx, seen, guest } = await visitor(browser);
  const button = () => guest.getByRole("button", { name: "로그인" });
  const look = () =>
    button().evaluate((el) => {
      const s = getComputedStyle(el);
      return { radius: parseFloat(s.borderTopLeftRadius), padding: parseFloat(s.paddingLeft), background: s.backgroundColor };
    });

  await guest.goto("/login");
  await expect(button()).toBeVisible();
  const before = await look();

  insertTheme(stack, "ocean", OCEAN);
  await activateTheme(page, "ocean");
  await guest.goto("/login");
  await expect(guest.locator("html")).toHaveAttribute("data-density", "compact");
  const html = guest.locator("html");
  await expect(html).toHaveAttribute("data-radius", "large");
  await expect(html).toHaveAttribute("data-font", "sans");
  expect(await html.evaluate((el) => getComputedStyle(el).getPropertyValue("--primary").trim())).toBe(OCEAN_COLORS.primary);
  // 빌드가 0.2rem 을 .2rem 으로 줄여 쓴다 — 숫자로 비교한다
  expect(parseFloat(await html.evaluate((el) => getComputedStyle(el).getPropertyValue("--spacing")))).toBe(0.2);
  const after = await look();
  console.log(`단추 계산 값(기본 → ocean): ${JSON.stringify(before)} → ${JSON.stringify(after)}`);
  expect(await toRgb(guest, after.background)).toEqual([11, 92, 173]); // --primary → @theme inline 의 bg-primary
  expect(after.radius).toBeGreaterThan(before.radius); // --radius 0.625rem → 1rem (@theme inline)
  expect(after.padding).toBeLessThan(before.padding); // --spacing 0.25rem → 0.2rem
  seen.check();
  await ctx.close();
});

// 테마가 켜진 상태(속성이 있는 쪽)와 꺼진 상태. 관리자 화면에는 style·data-*·dark 중 아무것도 없어야 한다
const themeOf = (page: Page) =>
  page.evaluate(() => {
    const h = document.documentElement;
    return {
      dark: h.classList.contains("dark"),
      style: h.getAttribute("style") !== null,
      font: h.dataset.font ?? null,
      density: h.dataset.density ?? null,
      radius: h.dataset.radius ?? null,
      primary: h.style.getPropertyValue("--primary"),
    };
  });
const OFF = { dark: false, style: false, font: null, density: null, radius: null, primary: "" };
// SPA 이동: 주소만 바꾸고 popstate 를 알린다(전체 새로 고침이 아니라야 PublicShell 의 정리 효과가 시험된다)
const spaGo = (page: Page, to: string) =>
  page.evaluate((p) => {
    history.pushState(null, "", p);
    dispatchEvent(new PopStateEvent("popstate"));
  }, to);

test("관리자 화면에는 테마가 적용되지 않는다", async ({ page, stack }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  insertTheme(stack, "ocean", OCEAN);
  const expected = {
    ocean: { dark: false, style: true, font: "sans", density: "compact", radius: "large", primary: OCEAN_COLORS.primary },
    dark: { dark: true, style: false, font: "sans", density: "normal", radius: "medium", primary: "" },
  };
  for (const key of ["ocean", "dark"] as const) {
    await activateTheme(page, key);
    await page.goto("/");
    await expect.poll(() => themeOf(page)).toEqual(expected[key]);
    for (let i = 0; i < 3; i++) {
      await spaGo(page, "/admin");
      await expect(page.getByRole("heading", { name: "관리자", exact: true })).toBeVisible();
      expect(await themeOf(page), `${key} 왕복 ${i + 1}: 관리자`).toEqual(OFF);
      await page.goBack();
      await expect.poll(() => themeOf(page), `${key} 왕복 ${i + 1}: 공개`).toEqual(expected[key]);
    }
    await page.goto("/admin"); // 새로 불러와도 없다
    await expect(page.getByRole("heading", { name: "관리자", exact: true })).toBeVisible();
    expect(await themeOf(page)).toEqual(OFF);
  }
});

test("깨진 값은 기본 모양", async ({ page, stack, browser }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  const broken = (colors: object) => ({ ...OCEAN, colors });
  const vectors: Record<string, object> = {
    escape: broken({ ...OCEAN_COLORS, background: "#fff;}body{display:none}" }),
    "url-no-close": broken({ ...OCEAN_COLORS, primary: "url(" }),
  };
  const { ctx, seen, guest } = await visitor(browser);
  const consoleErrors: string[] = [];
  guest.on("console", (m) => m.type() === "error" && consoleErrors.push(m.text()));
  for (const [key, definition] of Object.entries(vectors)) {
    insertTheme(stack, key, { ...definition, key });
    await activateTheme(page, key, 422); // 켜는 API 도 거부한다
    stack.sql(`INSERT INTO settings (key, value) VALUES ('theme.active', '${key}') ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value`);
    const logs = stack.sql("SELECT count(*) FROM operation_logs");
    const site = await guest.request.get("/api/site");
    expect(site.status()).toBe(200);
    expect((await site.json()).theme.key).toBe("default");
    await guest.goto("/");
    await expect(guest.getByRole("heading", { name: "E2E 사이트" })).toBeVisible();
    expect(await guest.evaluate(() => getComputedStyle(document.body).display)).not.toBe("none");
    expect(await themeOf(guest), key).toEqual({ ...OFF, density: "normal", radius: "medium", font: "sans" });
    expect(stack.sql("SELECT count(*) FROM operation_logs"), `${key}: 작업 로그`).toBe(logs);
  }
  expect(consoleErrors).toEqual([]);
  seen.check();
  await ctx.close();
});

test("색이 있는 사용자 정의 테마의 대비", async ({ page, stack, browser }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  const { ctx, seen, guest } = await visitor(browser);

  insertTheme(stack, "ocean", OCEAN);
  await activateTheme(page, "ocean");
  await guest.goto("/");
  await expect(guest.locator("html")).toHaveAttribute("data-density", "compact");
  const body = await bodyColors(guest);
  const body4 = ratio(await toRgb(guest, body.color), await toRgb(guest, body.background));
  console.log(`ocean body 글자/배경 대비 ${body4.toFixed(2)}`);
  expect(body4).toBeGreaterThanOrEqual(4.5);

  // 내장 둘은 단언하지 않고 기록만 한다(스펙 9절·U10). 짝은 서버가 보는 여섯과 같다
  const PAIRS = [
    ["foreground", "background"], ["foreground", "muted"], ["muted-foreground", "background"],
    ["muted-foreground", "muted"], ["primary-foreground", "primary"], ["primary", "background"],
  ];
  for (const key of ["default", "dark"]) {
    await activateTheme(page, key);
    await guest.goto("/");
    await expect(guest.locator("html")).toHaveAttribute("data-density", "normal");
    const out: string[] = [];
    for (const [a, b] of PAIRS) {
      const [ca, cb] = await guest.evaluate(
        ([x, y]) => [x, y].map((n) => getComputedStyle(document.documentElement).getPropertyValue(`--${n}`).trim()),
        [a, b],
      );
      out.push(`${a}/${b} ${ratio(await toRgb(guest, ca), await toRgb(guest, cb)).toFixed(2)}`);
    }
    const bd = await bodyColors(guest);
    out.push(`body ${ratio(await toRgb(guest, bd.color), await toRgb(guest, bd.background)).toFixed(2)}`);
    console.log(`내장 ${key} 대비: ${out.join(", ")}`);
  }
  seen.check();
  await ctx.close();
});

test("/api/site 가 늦으면 표지 동안에도 h1 이 있고 오면 표지가 사라진다", async ({ page, stack, browser }) => {
  await installSite(page, stack);
  const { ctx, seen, guest } = await visitor(browser);
  const html = guest.locator("html");
  const rootOpacity = () => guest.evaluate(() => getComputedStyle(document.getElementById("root")!).opacity);

  // 붙잡았다 푼다. /login 은 사이트 정보 없이도 h1 글자가 있다
  let release!: () => void;
  const gate = new Promise<void>((r) => (release = r));
  await guest.route("**/api/site", async (route) => {
    await gate;
    await route.continue();
  });
  await guest.goto("/login");
  const h1 = guest.getByRole("heading", { level: 1 });
  await expect(html).toHaveAttribute("data-theme-pending", "");
  await expect(h1).toBeAttached();
  await expect(h1).toHaveText("로그인");
  await expect(h1).toBeFocused();
  expect(await rootOpacity()).toBe("0");
  console.log(`표지 동안 Playwright isVisible(h1) = ${await h1.isVisible()}`);
  release();
  await expect(html).not.toHaveAttribute("data-theme-pending");
  expect(await rootOpacity()).toBe("1");
  await expect(h1).toBeFocused();

  // 끝내 오지 않아도 2 초 상한 뒤에는 표지가 없다
  const late = await ctx.newPage();
  let releaseLate!: () => void;
  const lateGate = new Promise<void>((r) => (releaseLate = r));
  await late.route("**/api/site", async (route) => {
    await lateGate;
    await route.continue();
  });
  await late.goto("/login");
  await expect(late.locator("html")).toHaveAttribute("data-theme-pending", "");
  await expect(late.locator("html")).not.toHaveAttribute("data-theme-pending", { timeout: 5000 });
  releaseLate();
  seen.check();
  await ctx.close();
});
