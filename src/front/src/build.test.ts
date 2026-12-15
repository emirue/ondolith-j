// @vitest-environment node
import { spawnSync } from "node:child_process";
import { mkdtempSync, readdirSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { afterAll, expect, test } from "vitest";

// 릴리즈 산출물(4-G). 실제 vite build 를 임시 폴더로 돌려, jar 의 ShellSource 가 가져와 검사하는 껍데기를 본다(4-D PD-6~8).
// npm run build 와 같게 시험 러너의 NODE_ENV 는 넘기지 않는다
const root = path.resolve(import.meta.dirname, "..");
const tmp = mkdtempSync(path.join(tmpdir(), "ondolithj-build-"));
afterAll(() => rmSync(tmp, { recursive: true, force: true }));

function build(version: string) {
  const out = mkdtempSync(path.join(tmp, "d"));
  const env: NodeJS.ProcessEnv = { ...process.env, ONDOLITHJ_VERSION: version };
  delete env.NODE_ENV;
  const r = spawnSync(process.execPath, ["node_modules/vite/bin/vite.js", "build", "--outDir", out, "--emptyOutDir", "--logLevel", "error"],
    { cwd: root, env, encoding: "utf8" });
  return { out, status: r.status, stderr: r.stderr };
}

/** needle(소문자)이 정확히 한 번 있으면 그 위치, 아니면 -1. ShellSource.once 처럼 대소문자를 무시한다. */
function once(html: string, needle: string) {
  const lower = html.toLowerCase();
  const i = lower.indexOf(needle);
  return i >= 0 && lower.indexOf(needle, i + 1) < 0 ? i : -1;
}

test("판을 index.html 에 새기고 판별 경로에 같은 바이트를 두며 소스맵을 내지 않는다", () => {
  const { out, status, stderr } = build("1.2.3");
  expect(status, stderr).toBe(0);
  const index = readFileSync(path.join(out, "index.html"));
  expect(readFileSync(path.join(out, "assets/shell/1.2.3/index.html")).equals(index)).toBe(true);
  const html = index.toString("utf8");
  expect(html.split('<meta name="ondolith-version" content="1.2.3">')).toHaveLength(2);
  // ShellSource 가 받는 꼴: <title>·</title>·</head> 가 한 번씩 차례대로(PD-8). CSP 는 그대로 head 첫 자식
  const [open, close, head] = ["<title>", "</title>", "</head>"].map((n) => once(html, n));
  expect(open).toBeGreaterThanOrEqual(0);
  expect(open < close && close < head).toBe(true);
  expect(html).toMatch(/<head>\s*<meta http-equiv="Content-Security-Policy"/);
  // 4-D2b: ShellSource 가 테마 속성을 <html 바로 뒤에 넣는다. <html 이 정확히 한 번이고 뒤가 공백·> 이 아니면 모든 문서 요청이 503 이 된다(4-D2b 검토 I-1).
  // 시작 태그에 class·data-* 가 이미 있으면 서버 값과 중복 속성이 되어 뒤쪽이 버려진다(M-2)
  const htmlTag = once(html, "<html");
  expect(htmlTag).toBeGreaterThanOrEqual(0);
  expect(htmlTag < open).toBe(true);
  expect(html.slice(htmlTag, html.indexOf(">", htmlTag) + 1)).toMatch(/^<html(\s+(lang|dir)="[^"]*")*\s*>$/i);
  // 판은 껍데기에만 새긴다 — 결제 문서는 S3 가 바로 내고 jar 가 가져오지 않는다
  expect(readFileSync(path.join(out, "pay.html"), "utf8")).not.toContain("ondolith-version");
  // U9 (가): 소스맵을 올리지 않는다 — .map 파일도, 'inline' 의 data URI 도 없다
  const files = readdirSync(out, { recursive: true, encoding: "utf8" });
  expect(files.filter((f) => f.endsWith(".map"))).toEqual([]);
  expect(files.filter((f) => /\.(js|css)$/.test(f) && readFileSync(path.join(out, f), "utf8").includes("sourceMappingURL"))).toEqual([]);
}, 60_000);

test.each([".", "..", "a/b", "a".repeat(65), ""])("판 %j 은 규칙(PD-7) 밖이라 빌드가 실패한다", (version) => {
  const { status, stderr } = build(version);
  expect(status).not.toBe(0);
  expect(stderr).toContain("ONDOLITHJ_VERSION");
}, 60_000);
