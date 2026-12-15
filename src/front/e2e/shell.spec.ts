import { expect, installSite, test } from "./stack";

const JAR = "http://127.0.0.1:8080";

// 4-D 스펙 P4D-12: 문서 요청만 jar 에서 받는다(jar 는 stack.ts 의 가짜 S3 에서 dist/index.html 을 껍데기로 가져온다).
// 자산·API 는 지금처럼 Vite preview 다. CSP 위반 0건은 stack 의 guard 가 끝에 본다. 로컬에서는 돌리지 않는다(사용자 결정) — CI 에서 돈다
test("jar 가 낸 공개 HTML 껍데기 위에 SPA 가 그려지고 CSP 위반이 없다", async ({ page, stack }) => {
  await installSite(page, stack);
  expect(stack.sql("INSERT INTO pages (slug, title, body_html, status) "
    + "VALUES ('shell-page', '껍데기 페이지', '<p>껍데기 본문 글자</p>', 'published')")).toBe("INSERT 0 1");
  const titles: string[] = [];
  await page.route("**/*", async (route) => {
    const req = route.request();
    if (req.resourceType() !== "document") return route.continue();
    const url = new URL(req.url());
    const res = await route.fetch({ url: JAR + url.pathname + url.search });
    const body = await res.text();
    titles.push(/<title>([^<]*)<\/title>/.exec(body)?.[1] ?? "");
    await route.fulfill({ response: res, body });
  });
  await page.goto("/shell-page");
  await expect(page.getByRole("heading", { name: "껍데기 페이지" })).toBeVisible();
  await expect(page.getByText("껍데기 본문 글자")).toBeVisible();
  // 첫 응답의 <title> 은 서버가 넣은 값이고, 그린 뒤에는 React 제목(PageView)이다 — 꼴이 같다
  expect(titles).toEqual(["껍데기 페이지 – E2E 사이트"]);
  await expect(page).toHaveTitle("껍데기 페이지 – E2E 사이트");
});
