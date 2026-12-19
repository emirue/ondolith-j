import { expect as baseExpect, test as base, type BrowserContext, type CDPSession, type Page } from "@playwright/test";
import { execFileSync, spawn, type ChildProcess } from "node:child_process";
import { closeSync, existsSync, mkdirSync, mkdtempSync, openSync, readdirSync, readFileSync, rmSync, statSync } from "node:fs";
import { createServer, type Server } from "node:http";
import { createConnection, type AddressInfo } from "node:net";
import { tmpdir } from "node:os";
import path from "node:path";

/**
 * 시험마다 새로 띄우는 것: PostgreSQL 컨테이너, 빈 작업 폴더, 그 폴더에서 띄운 실제 jar(설정 파일 없음 → 설치 모드).
 * sql 은 그 DB 에 문장 하나를 돌리고 psql 출력(-tA)을 돌려준다.
 */
export type Stack = { dbHost: string; dbPort: number; dbUser: string; dbPassword: string; dbName: string; sql(statement: string): string };

const BACK = path.resolve(import.meta.dirname, "../../back");
const DB_PASS = "e2e-pass-not-real";

function jarPath(): string {
  const dir = path.join(BACK, "target");
  // target/ 에 옛 jar 가 남아 있어도 방금 빌드한(가장 새) 것을 쓴다 — readdir 순서에 맡기면 옛 판으로 시험이 돈다
  const jar = existsSync(dir)
    ? readdirSync(dir)
        .filter((f) => /^ondolith-j-.*\.jar$/.test(f) && !f.endsWith("-plain.jar"))
        .sort((a, b) => statSync(path.join(dir, b)).mtimeMs - statSync(path.join(dir, a)).mtimeMs)[0]
    : undefined;
  if (!jar) throw new Error(`jar 가 없다: ${dir}. 먼저 src/back 에서 ./mvnw -q -B -DskipTests package`);
  return path.join(dir, jar);
}

const docker = (...args: string[]) => execFileSync("docker", args, { encoding: "utf8" }).trim();

async function until(what: string, seconds: number, check: () => Promise<boolean> | boolean) {
  for (let i = 0; i < seconds * 2; i++) {
    try {
      if (await check()) return;
    } catch {
      // 아직
    }
    await new Promise((r) => setTimeout(r, 500));
  }
  throw new Error(`${seconds}초 안에 ${what} 되지 않음`);
}

/**
 * 루프백 가짜 S3(4-D 스펙 P4D-12): `GET /assets/shell/<판>/index.html` 에 그때 읽은 `dist/index.html` 을 낸다. 나머지는 404.
 * jar 가 `--ondolithj.shell-url` 로 여기서 공개 HTML 껍데기를 가져온다. 다른 spec 의 문서는 여전히 Vite preview 가 낸다.
 */
async function fakeS3(): Promise<Server> {
  const dist = path.resolve(import.meta.dirname, "../dist/index.html");
  const server = createServer((req, res) => {
    let body: Buffer | undefined;
    if (req.method === "GET" && /^\/assets\/shell\/[^/]+\/index\.html$/.test(req.url ?? "")) {
      try {
        body = readFileSync(dist);
      } catch {
        // 빌드 전 — 404 로 둔다(던지면 작업자가 죽는다). jar 는 껍데기 없이 문서 요청에 503 을 낸다
      }
    }
    if (body) res.writeHead(200, { "Content-Type": "text/html; charset=utf-8" }).end(body);
    else res.writeHead(404).end();
  });
  await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
  return server;
}

const portOpen = (port: number) =>
  new Promise<boolean>((resolve) => {
    const s = createConnection({ host: "127.0.0.1", port }, () => {
      s.destroy();
      resolve(true);
    });
    s.on("error", () => resolve(false));
  });

export type CspViolation = { directive: string; blocked: string; url: string };
export type Watch = { violations: CspViolation[]; dialogs: string[]; allow(match: (v: CspViolation) => boolean): void; check(): void };

/**
 * 문맥의 모든 페이지에서 CSP 위반 이벤트(securitypolicyviolation)와 대화상자를 모은다(1-C1 스펙 8.5).
 * 콘솔 오류는 쓰지 않는다 — 요청 실패가 섞인다. check() 는 allow 로 받지 않은 위반 0건과 대화상자 0건을 단언한다.
 */
export async function watch(target: BrowserContext): Promise<Watch> {
  const violations: CspViolation[] = [];
  const dialogs: string[] = [];
  const allowed: ((v: CspViolation) => boolean)[] = [];
  await target.exposeFunction("__cspViolation", (v: CspViolation) => void violations.push(v));
  await target.addInitScript(() =>
    document.addEventListener("securitypolicyviolation", (e) =>
      Reflect.get(window, "__cspViolation")({ directive: e.effectiveDirective, blocked: e.blockedURI, url: location.href })));
  const onDialog = (p: Page) => p.on("dialog", (d) => {
    dialogs.push(d.message());
    d.dismiss().catch(() => {}); // 페이지가 닫히는 중이면 거부된다
  });
  target.pages().forEach(onDialog);
  target.on("page", onDialog);
  return {
    violations,
    dialogs,
    allow: (match) => void allowed.push(match),
    check() {
      baseExpect(violations.filter((v) => !allowed.some((m) => m(v))), "받지 않은 CSP 위반").toEqual([]);
      baseExpect(dialogs, "대화상자").toEqual([]);
    },
  };
}

export const test = base.extend<{ stack: Stack; guard: Watch }>({
  // 모든 시험: 기본 문맥의 CSP 위반·대화상자가 끝에 0건(예외는 시험이 guard.allow 로 적는다). 새 문맥은 watch 를 직접 부른다
  guard: [async ({ context }, use) => {
    const w = await watch(context);
    await use(w);
    w.check();
  }, { auto: true }],
  // eslint-disable-next-line no-empty-pattern
  stack: async ({}, use, info) => {
    const jar = jarPath();
    if (await portOpen(8080)) throw new Error("127.0.0.1:8080 을 이미 누가 쓰고 있다");
    const name = `ondolith-e2e-db-${process.pid}-${info.workerIndex}-${Date.now()}`;
    const work = mkdtempSync(path.join(tmpdir(), "ondolith-e2e-"));
    // jar 출력은 test-results/ 아래 파일로 남긴다(CI 는 실패하면 올린다). 경로는 콘솔에 찍지 않는다
    const log = info.outputPath("jar.log");
    mkdirSync(path.dirname(log), { recursive: true });
    const logFd = openSync(log, "w");
    let app: ChildProcess | undefined;
    const s3 = await fakeS3();
    try {
      docker("run", "-d", "--rm", "--name", name, "-p", "127.0.0.1::5432", "-e", "POSTGRES_USER=app",
        "-e", `POSTGRES_PASSWORD=${DB_PASS}`, "-e", "POSTGRES_DB=app", "postgres:18-alpine");
      const dbPort = Number(docker("port", name, "5432/tcp").split(":").pop());
      await until("DB 가 준비", 60, () => {
        docker("exec", name, "pg_isready", "-h", "127.0.0.1", "-U", "app");
        return true;
      });
      // 기동 정보 줄은 jar 절대 경로와 OS 사용자 이름을 찍는다 — 로그 파일에 홈 경로가 남지 않게 끈다
      // 4-B IP 한도: 모든 시험이 한 IP(127.0.0.1)에서 돈다 — 목록·검색·글 작성·올리기 한도를 크게 준다
      app = spawn("java", ["-jar", jar, "--server.port=8080", "--server.address=127.0.0.1", "--spring.main.log-startup-info=false",
        "--ondolithj.rate-limit.public-read-ip=100000", "--ondolithj.rate-limit.post-ip=100000",
        "--ondolithj.rate-limit.upload-ip-per-hour=100000",
        `--ondolithj.shell-url=http://127.0.0.1:${(s3.address() as AddressInfo).port}/assets/shell/`],
        { cwd: work, stdio: ["ignore", logFd, logFd] });
      await until("jar 가 health 에 응답", 90, async () => (await fetch("http://127.0.0.1:8080/api/health")).ok);
      await use({
        dbHost: "127.0.0.1", dbPort, dbUser: "app", dbPassword: DB_PASS, dbName: "app",
        sql: (statement) => docker("exec", name, "psql", "-U", "app", "-d", "app", "-tAc", statement),
      });
    } finally {
      if (app && app.exitCode === null) {
        const exited = new Promise((r) => app!.once("exit", r));
        app.kill("SIGTERM");
        await exited;
      }
      try {
        docker("rm", "-fv", name);
      } catch {
        // 이미 없음
      }
      rmSync(work, { recursive: true, force: true });
      closeSync(logFd);
      s3.close();
    }
  },
});

export { expect } from "@playwright/test";

/**
 * 스택 없이: 운영 상태·사이트. can 이 없으면 비로그인(/api/me 401), 있으면 그 권한으로 로그인한 관리자(/api/admin 200).
 * 그 밖의 /api 는 404 — preview 가 죽은 8080 으로 넘기지 않게(뒤에 건 route 가 먼저 받는다)
 */
export async function offline(page: Page, can?: Record<string, boolean>) {
  // 글로브 `**/api/**` 는 모듈 주소(/src/shared/api/…)까지 잡는다 — 경로 앞머리로 본다
  await page.route((url) => url.pathname.startsWith("/api/"), (r) => r.fulfill({ status: 404 }));
  await page.route("**/api/health", (r) => r.fulfill({ json: { state: "running", version: "e2e" } }));
  await page.route("**/api/site", (r) => r.fulfill({ json: { name: "E2E 사이트", type: "cms" } }));
  if (!can) {
    await page.route("**/api/me", (r) => r.fulfill({ status: 401, contentType: "application/problem+json", body: "{}" }));
    return;
  }
  await page.route("**/api/me", (r) => r.fulfill({ json: { user: { email: "editor@ondolith.test", display_name: "편집자" }, can } }));
  await page.route("**/api/admin", (r) => r.fulfill({ json: {} }));
}

export const ADMIN_EMAIL = "admin@ondolith.test";
export const ADMIN_PASSWORD = "e2e-admin-pass";

/** 설치 폼을 마우스로 채워 설치를 끝내고 홈(사이트 이름)까지 기다린다. */
export async function installSite(page: Page, stack: Stack, site = "E2E 사이트") {
  await page.goto("/");
  await page.getByLabel("DB 호스트").fill(stack.dbHost);
  await page.getByLabel("DB 포트").fill(String(stack.dbPort));
  await page.getByLabel("DB 사용자").fill(stack.dbUser);
  await page.getByLabel("DB 비밀번호").fill(stack.dbPassword);
  await page.getByLabel("DB 이름").fill(stack.dbName);
  await page.getByLabel("SSL 모드").selectOption("disable");
  await page.getByLabel("사이트 이름").fill(site);
  await page.getByLabel("관리자 이메일").fill(ADMIN_EMAIL);
  await page.getByLabel("관리자 비밀번호").fill(ADMIN_PASSWORD);
  await page.getByLabel("비밀번호 확인").fill(ADMIN_PASSWORD);
  await page.getByRole("button", { name: "설치" }).click();
  await baseExpect(page.getByRole("heading", { name: site })).toBeVisible({ timeout: 60_000 });
}

/** `/login?next=/admin` 에서 관리자(또는 준 계정)로 로그인하고 「관리자」 제목까지 기다린다. */
export async function loginAdmin(page: Page, email = ADMIN_EMAIL, password = ADMIN_PASSWORD) {
  await page.goto("/login?next=/admin");
  await page.getByLabel("이메일").fill(email);
  await page.getByLabel("비밀번호").fill(password);
  await page.getByRole("button", { name: "로그인" }).click();
  await baseExpect(page.getByRole("heading", { name: "관리자", exact: true })).toBeVisible();
}

/** 로그인 화면에서 로그인하고 로그인 API 의 상태 코드를 돌려준다(관리자가 아니라 「관리자」 제목을 기다리지 않는다). */
export async function login(page: Page, email: string, password: string) {
  await page.goto("/login");
  await page.getByLabel("이메일").fill(email);
  await page.getByLabel("비밀번호").fill(password);
  const res = page.waitForResponse((r) => new URL(r.url()).pathname === "/api/auth/login");
  await page.getByRole("button", { name: "로그인" }).click();
  return (await res).status();
}

/** 관리자 세션의 쿠키로 활성 테마를 바꾼다(CSRF 는 앱처럼 XSRF-TOKEN 쿠키를 헤더로). 상태 코드를 단언한다. */
export async function activateTheme(page: Page, key: string, status = 204) {
  const token = (await page.context().cookies()).find((c) => c.name === "XSRF-TOKEN")?.value;
  baseExpect(token, "XSRF-TOKEN 쿠키").toBeTruthy();
  const res = await page.request.post("/api/admin/themes/active", { headers: { "X-XSRF-TOKEN": token! }, data: { key } });
  baseExpect(res.status(), `테마 ${key} 켜기`).toBe(status);
}

// 아래 넷은 editor.spec·boards.spec 이 함께 쓴다. spec 이 다른 spec 을 import 하면 Playwright 가 그 시험을 다시 등록하므로 여기 둔다(2-B 해석 27)

/** 한 글자를 낱자 단계마다 조합하고, 끝 단계 글자로 확정한다(한글 IME 흉내, 1-C2 스펙 2절). */
export async function compose(cdp: CDPSession, steps: string[]) {
  for (const text of steps) await cdp.send("Input.imeSetComposition", { text, selectionStart: text.length, selectionEnd: text.length });
  await cdp.send("Input.insertText", { text: steps.at(-1)! });
}

/**
 * 문맥이 내려받은 .js 응답 본문을 모은다. 끝에 부르면 모인 본문을 돌려준다.
 * 2xx 만 모은다 — 같은 문맥의 다음 이동은 캐시 확인 304 로 오고 몸이 없다(같은 본문은 앞의 200 에서 모였다. route 를 건 문맥은 캐시가 꺼져 304 가 없다).
 */
export function scripts(ctx: BrowserContext) {
  const bodies: Promise<string>[] = [];
  ctx.on("response", (r) => {
    if (r.ok() && new URL(r.url()).pathname.endsWith(".js")) bodies.push(r.text());
  });
  return () => Promise.all(bodies);
}

// 편집기 표지(1-C2 스펙 8절): prosemirror-view 가 편집 DOM 에 다는 클래스 이름, Tiptap 의 오류·경고 문구
export const hasEditor = (js: string) => js.includes("ProseMirror") || /tiptap/i.test(js);
// 관리자 사진 올리기 표지(1-C3 스펙 10절): openapi-fetch 경로 문자열. 2-E1 부터 이 경로는 관리 편집 화면(PageEditPage)에만 있다
export const hasUpload = (js: string) => js.includes("/api/admin/pages/media");
// 공개 쇼핑몰 표지(3-B 스펙 5.5): 공개 쇼핑몰 경로 앞머리(따옴표 없이 — 경로는 "/api/shop/products" 꼴·템플릿 글자로 나온다)와 담기 단추 글자,
// 3-C 주문서의 접수 패널 글자. 관리 화면은 /api/admin/shop/ 만 쓴다. 양성 대조는 표지마다 따로 본다(독립 검토 M-4)
export const STOREFRONT_MARKS = ["/api/shop/", "장바구니에 담기", "주문을 접수했습니다"];
export const hasStorefront = (js: string) => STOREFRONT_MARKS.some((m) => js.includes(m));
