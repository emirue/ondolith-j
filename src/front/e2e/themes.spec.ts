import type { Browser, Page } from "@playwright/test";
import { readFileSync } from "node:fs";
import path from "node:path";
import { ADMIN_PASSWORD, expect, installSite, loginAdmin, watch } from "./stack";
import { setPasswordByLink, test, useMailbox } from "./mailbox";

/**
 * 1-D3 스펙 10절 17~20: 실제 jar + 빌드 산출물(CSP) 위에서 /admin/themes 의 올리기·미리보기·켜기·지우기가 방문자 화면까지 흐른다.
 * 모든 시험이 guard(기본 문맥)나 watch(방문자 문맥)로 CSP 위반 0·대화상자 0 을 본다.
 * 선언 파일은 디스크에 쓰지 않고 setInputFiles 의 버퍼로 준다(브라우저에는 같은 File 이다) — 지울 임시 파일이 없다.
 */

const USER_PASSWORD = "e2e-user-pass-not-real";
const NO_REAUTH = "DELETE FROM spring_session_attributes WHERE attribute_name = 'ondolithj.reauth_at'";
const VECTORS = JSON.parse(readFileSync(path.resolve(import.meta.dirname, "../../back/src/test/resources/theme/themes.json"), "utf8")) as {
  declarations: { id: string; json: unknown; ok: boolean; errors: string[] }[];
};

// 코어가 0.0.1-SNAPSHOT 이라 requires 는 뺀다. primary 는 일부러 대문자로 올려 서버의 소문자 정규화를 본다
const OCEAN = {
  format: 1, key: "ocean", name: "오션", author: "예시 제작자", version: "1.0.0", base: "light",
  colors: {
    background: "#fbfdff", foreground: "#0b1b2b", muted: "#e6eef7", "muted-foreground": "#3a4d63",
    primary: "#0B5CAD", "primary-foreground": "#ffffff", border: "#b8c7d9",
  },
  font: "sans", density: "compact", radius: "large", layout: { header: "centered", menu: "stacked" },
};

const menu = (page: Page) => page.getByRole("navigation", { name: "관리자 메뉴" });
const table = (page: Page) => page.getByRole("table", { name: "테마 목록" });
const row = (page: Page, key: string) => table(page).getByRole("row").filter({ has: page.getByRole("cell", { name: key, exact: true }) });

/** 메뉴 「테마」로 가서 목록이 그려질 때까지 기다린다. */
async function openThemes(page: Page) {
  await menu(page).getByRole("link", { name: "테마", exact: true }).click();
  await expect(page.getByRole("heading", { name: "테마 목록" })).toBeVisible();
  await expect(row(page, "default")).toBeVisible();
}

/** 선언 파일 칸에 JSON 파일을 고른다(디스크 없이). */
async function pick(page: Page, declaration: unknown) {
  await page.getByLabel("선언 파일(.json)").setInputFiles({ name: "theme.json", mimeType: "application/json", buffer: Buffer.from(JSON.stringify(declaration)) });
}

/** 별도 문맥의 방문자(쿠키 없음). 끝에 seen.check() 로 CSP 위반·대화상자 0 을 본다. */
async function visitor(browser: Browser) {
  const ctx = await browser.newContext({ viewport: { width: 1280, height: 800 } });
  const seen = await watch(ctx);
  return { ctx, seen, guest: await ctx.newPage() };
}

const look = (page: Page) =>
  page.evaluate(() => {
    const h = document.documentElement;
    return { dark: h.classList.contains("dark"), style: h.getAttribute("style"), density: h.dataset.density ?? null, radius: h.dataset.radius ?? null, font: h.dataset.font ?? null };
  });

/** 메뉴 「사용자」 → 「새 사용자」로 계정을 만들고 역할 하나를 준다. */
async function createUserWith(page: Page, email: string, role: string) {
  await menu(page).getByRole("link", { name: "사용자", exact: true }).click();
  await page.getByRole("link", { name: "새 사용자" }).click();
  await page.getByLabel("이메일").fill(email);
  await page.getByLabel("표시 이름").fill("시험 사용자");
  await page.getByRole("button", { name: "만들기" }).click();
  await expect(page.getByRole("status")).toHaveText("사용자를 만들었습니다. 비밀번호를 정하는 메일을 그 주소로 보냅니다.");
  await expect(page.getByRole("heading", { name: "사용자 상세" })).toBeVisible();
  await page.getByLabel("줄 역할").selectOption({ label: role });
  await page.getByRole("button", { name: "부여" }).click();
  await expect(page.getByRole("list", { name: "가진 역할" }).getByRole("listitem").filter({ hasText: role })).toBeVisible();
}

test("올리기 → 미리보기 → 켜기 → 방문자 → 되돌리고 지우기", async ({ page, stack, browser }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  await openThemes(page);
  const { ctx, seen, guest } = await visitor(browser);

  // 올리기: 재인증 창을 닫아 두면 서버가 물어 비밀번호 칸이 뜬다
  expect(stack.sql(NO_REAUTH)).toBe("DELETE 1");
  await pick(page, OCEAN);
  await page.getByRole("button", { name: "올리기", exact: true }).click();
  const ask = page.getByRole("alertdialog", { name: "테마를 올릴까요?" });
  await ask.getByRole("button", { name: "확인" }).click();
  await ask.getByLabel("관리자 비밀번호 재확인").fill(ADMIN_PASSWORD);
  await ask.getByRole("button", { name: "확인" }).click();
  await expect(page.getByRole("status")).toHaveText("테마를 올렸습니다");
  await expect(row(page, "ocean")).toBeVisible();
  await expect(row(page, "ocean")).toContainText("사용자 정의");
  expect(stack.sql("SELECT definition->'colors'->>'primary' FROM themes WHERE key = 'ocean'")).toBe("#0b5cad"); // 정규화
  // 올린 즉시 켜지 않는다 — 방문자는 아직 기본
  await guest.goto("/");
  await expect(guest.getByRole("heading", { name: "E2E 사이트" })).toBeVisible();
  expect(await look(guest)).toEqual({ dark: false, style: null, density: "normal", radius: "medium", font: "sans" });

  // 미리보기: GET 상세만 나가고(쓰기 0) <html> 은 그대로, 상자에만 적용된다
  const writes: string[] = [];
  page.on("request", (r) => {
    if (r.method() !== "GET" && r.method() !== "HEAD") writes.push(`${r.method()} ${new URL(r.url()).pathname}`);
  });
  const detail = page.waitForResponse((r) => new URL(r.url()).pathname === "/api/admin/themes/ocean");
  await row(page, "ocean").getByRole("button", { name: "미리보기" }).click();
  expect((await detail).status()).toBe(200);
  const box = page.getByRole("group", { name: "테마 미리보기" });
  await expect(box).toHaveAttribute("data-density", "compact");
  expect(await box.evaluate((el) => el.style.getPropertyValue("--primary"))).toBe("#0b5cad");
  expect(await look(page), "미리보기 중 <html>").toEqual({ dark: false, style: null, density: null, radius: null, font: null });
  expect(writes, "미리보기 중 쓰기 요청").toEqual([]);

  // 켜기 → 방문자 문맥에 계산 값으로
  await row(page, "ocean").getByRole("button", { name: "켜기" }).click();
  await expect(page.getByRole("status")).toHaveText("테마를 켰습니다");
  await expect(row(page, "ocean")).toContainText("사용 중");
  await guest.goto("/");
  const html = guest.locator("html");
  await expect(html).toHaveAttribute("data-density", "compact");
  await expect(html).toHaveAttribute("data-radius", "large");
  expect(await html.evaluate((el) => getComputedStyle(el).getPropertyValue("--primary").trim())).toBe("#0b5cad");
  const header = guest.locator("header.site-header");
  await expect(header.getByRole("link", { name: "E2E 사이트" })).toBeVisible();
  expect(await header.evaluate((el) => getComputedStyle(el).flexDirection), "centered 머리글").toBe("column");
  expect(await guest.locator("footer.site-footer").evaluate((el) => getComputedStyle(el).textAlign)).toBe("center");

  // default 로 되돌리고 지운다(확인 대화상자)
  await row(page, "default").getByRole("button", { name: "켜기" }).click();
  await expect(row(page, "default")).toContainText("사용 중");
  await expect(row(page, "ocean")).not.toContainText("사용 중");
  await row(page, "ocean").getByRole("button", { name: "삭제" }).click();
  const del = page.getByRole("alertdialog", { name: "테마를 지울까요?" });
  await expect(del).toContainText("오션을 지웁니다");
  await del.getByRole("button", { name: "확인" }).click();
  await expect(page.getByRole("status")).toHaveText("테마를 지웠습니다");
  await expect(row(page, "ocean")).toHaveCount(0);
  expect(stack.sql("SELECT count(*) FROM themes")).toBe("0");
  await guest.goto("/");
  await expect(html).toHaveAttribute("data-density", "normal");
  expect(await look(guest)).toEqual({ dark: false, style: null, density: "normal", radius: "medium", font: "sans" });
  seen.check();
  await ctx.close();
});

test("나쁜 선언은 거부되고 화면이 안 바뀐다", async ({ page, stack, browser }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  await openThemes(page);
  const { ctx, seen, guest } = await visitor(browser);
  await guest.goto("/");
  await expect(guest.getByRole("heading", { name: "E2E 사이트" })).toBeVisible();
  const before = await look(guest);
  const rows = await table(page).getByRole("row").count();
  const logs = stack.sql("SELECT count(*) FROM operation_logs");

  // themes.json 의 거부 벡터 중 대표 다섯: 색 6개·;} 탈출·모르는 키·대비 4.49 아래·format 2
  const ids = ["오류: 색 6개(border 없음)", "오류: 색 한 칸이 ;} 탈출", "오류: 모르는 키 screens", "대비: 경계 아래 4.478 (#777777 위 흰색)", "오류: format 2"];
  for (const id of ids) {
    const vector = VECTORS.declarations.find((d) => d.id === id);
    expect(vector, `벡터 ${id}`).toBeDefined();
    expect(vector!.ok).toBe(false);
    await pick(page, vector!.json);
    await page.getByRole("button", { name: "올리기", exact: true }).click();
    const errors = page.getByRole("list", { name: "선언 오류" });
    await expect(errors, id).toBeVisible();
    const paths = (await errors.getByRole("listitem").allTextContents()).map((t) => t.split(": ")[0]).sort();
    expect(paths, id).toEqual([...vector!.errors].sort());
    await expect(errors).toBeFocused();
    expect(await table(page).getByRole("row").count(), `${id}: 목록 행`).toBe(rows);
    expect(stack.sql("SELECT count(*) FROM themes"), `${id}: DB`).toBe("0");
    expect(stack.sql("SELECT count(*) FROM operation_logs"), `${id}: 작업 로그`).toBe(logs);
  }
  await guest.reload();
  await expect(guest.getByRole("heading", { name: "E2E 사이트" })).toBeVisible();
  expect(await look(guest), "방문자 화면").toEqual(before);
  seen.check();
  await ctx.close();
});

test("권한: operator 는 목록·켜기만, editor 는 메뉴가 없다", async ({ page, stack, browser, mailbox }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  await useMailbox(page, mailbox);
  await createUserWith(page, "op@ondolith.test", "운영자");
  await createUserWith(page, "ed@ondolith.test", "편집자");
  await setPasswordByLink(browser, mailbox, "op@ondolith.test", USER_PASSWORD);
  await setPasswordByLink(browser, mailbox, "ed@ondolith.test", USER_PASSWORD);

  await page.getByRole("main").getByRole("button", { name: "로그아웃" }).click(); // 머리글에도 하나 있다
  await loginAdmin(page, "op@ondolith.test", USER_PASSWORD);
  await openThemes(page);
  await expect(row(page, "dark").getByRole("button", { name: "켜기" })).toBeVisible();
  await expect(page.getByRole("heading", { name: "테마 올리기" })).toHaveCount(0);
  await expect(page.getByLabel("선언 파일(.json)")).toHaveCount(0);
  await expect(page.getByRole("button", { name: "삭제" })).toHaveCount(0);
  await row(page, "dark").getByRole("button", { name: "켜기" }).click();
  await expect(page.getByRole("status")).toHaveText("테마를 켰습니다");
  await expect(row(page, "dark")).toContainText("사용 중");

  await page.getByRole("main").getByRole("button", { name: "로그아웃" }).click();
  await loginAdmin(page, "ed@ondolith.test", USER_PASSWORD);
  await expect(menu(page).getByRole("link", { name: "테마", exact: true })).toHaveCount(0);
  await expect(menu(page).getByRole("link").first()).toBeVisible(); // 메뉴가 그려진 뒤에 센다
  expect((await page.request.get("/api/admin/themes")).status()).toBe(403);
});

test("이름의 태그는 글자로 보인다", async ({ page, stack }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  await openThemes(page);
  const name = "<img src=x onerror=window.__xss=1>";
  await pick(page, { format: 1, key: "xss-name", name, author: "<b>저자</b>", base: "light" });
  await page.getByRole("button", { name: "올리기", exact: true }).click();
  await expect(page.getByRole("status")).toHaveText("테마를 올렸습니다");
  const r = row(page, "xss-name");
  await expect(r.getByRole("cell", { name, exact: true })).toBeVisible();
  await expect(r.getByRole("cell", { name: "<b>저자</b>", exact: true })).toBeVisible();
  await r.getByRole("button", { name: "미리보기" }).click();
  await expect(page.getByRole("heading", { name: `미리보기: ${name}`, exact: true })).toBeVisible();
  await expect(page.locator("img, b")).toHaveCount(0);
  expect(await page.evaluate(() => Reflect.get(window, "__xss"))).toBeUndefined();
  // 대화상자 0·CSP 위반 0 은 guard 가 끝에 본다
});

test("활성 테마는 덮어쓸 수 없다", async ({ page, stack }) => {
  await installSite(page, stack);
  await loginAdmin(page);
  await openThemes(page);
  const note = (text: string) => page.getByText(text, { exact: true });
  await pick(page, OCEAN);
  await page.getByRole("button", { name: "올리기", exact: true }).click();
  await expect(page.getByRole("status")).toHaveText("테마를 올렸습니다");
  await row(page, "ocean").getByRole("button", { name: "켜기" }).click();
  await expect(row(page, "ocean")).toContainText("사용 중");
  const stored = stack.sql("SELECT definition::text FROM themes WHERE key = 'ocean'");
  const logs = stack.sql("SELECT count(*) FROM operation_logs");

  // 활성: 같은 키를 다른 이름으로 올려도 409, 저장된 것은 그대로
  await pick(page, { ...OCEAN, name: "덮어쓰기" });
  await page.getByRole("button", { name: "올리기", exact: true }).click();
  await expect(note("사용 중인 테마는 덮어쓸 수 없습니다")).toBeVisible();
  expect(stack.sql("SELECT definition::text FROM themes WHERE key = 'ocean'")).toBe(stored);
  expect(stack.sql("SELECT count(*) FROM operation_logs")).toBe(logs);
  await expect(row(page, "ocean")).toContainText("오션");
  // 활성 행에는 지우기 단추가 없다
  await expect(row(page, "ocean").getByRole("button", { name: "삭제" })).toHaveCount(0);

  // 내장 키도 409
  await pick(page, { format: 1, key: "dark", name: "가짜 어둠", base: "dark" });
  await page.getByRole("button", { name: "올리기", exact: true }).click();
  await expect(note("내장 테마는 덮어쓸 수 없습니다")).toBeVisible();
  expect(stack.sql("SELECT count(*) FROM themes")).toBe("1");
});
