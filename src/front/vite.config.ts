import path from "node:path";
import tailwindcss from "@tailwindcss/vite";
import react from "@vitejs/plugin-react";
import { defineConfig } from "vitest/config";

// 1-C1 스펙 8.3. 빌드 산출물에만 건다 — 개발 서버는 인라인 스크립트(React Refresh)를 넣는다.
// style-src 'unsafe-inline': Radix 대화상자(스크롤 잠금)가 <style> 요소를 넣는다(1-C1 E2E 위반 보고로 확인). script-src 는 넓히지 않는다.
// style-src-attr 'none'(1-C2 m-6): 마크업의 style= 속성만 막는다. React·Radix·ProseMirror 는 CSSOM(el.style)으로 써서 대상이 아니다(E2E 전체로 확인).
// frame-ancestors 는 <meta> 로 걸리지 않아 Phase 4 의 CloudFront 응답 헤더가 더한다
// 6-G(U7 (가)): Turnstile·GA4 의 출처만 더한다 — 키가 없는 설치에서도 열려 있고 키가 없으면 싣지 않는다. Turnstile 은 Cloudflare CSP 안내(script-src·frame-src),
// GA4 는 구글 태그 CSP 안내의 「Ads 기능 없음」 목록(2026-12-17 확인). script-src-elem 을 따로 두지 않는다(두면 'self' 를 다시 적어야 한다). 인라인·eval 은 열지 않는다 —
// gtag 부트스트랩은 번들(useAnalytics)이 한다
// 6-H 카카오맵: 로더 dapi.kakao.com(script — 장소 검색이 XHR 일 때를 위해 connect 도, 근거 약함)과 SDK 가 싣는 리소스 *.kakaocdn.net(script·img —
// 카카오 CSP 공지 2026-10·11). unsafe-eval·worker·blob 은 공식 문서에 요구가 없어 열지 않는다. 판단과 미확인은 decisions.md 「Phase 6-H」
const CSP = "default-src 'self'; script-src 'self' https://challenges.cloudflare.com https://www.googletagmanager.com https://dapi.kakao.com https://*.kakaocdn.net; "
  + "style-src 'self' 'unsafe-inline'; img-src 'self' https://www.googletagmanager.com https://*.google-analytics.com https://*.kakaocdn.net; font-src 'self'; "
  + "connect-src 'self' https://www.googletagmanager.com https://*.google-analytics.com https://*.google.com https://dapi.kakao.com; "
  + "object-src 'none'; base-uri 'none'; form-action 'self'; frame-src https://challenges.cloudflare.com; style-src-attr 'none'";
// 결제 문서(pay.html)만의 CSP(3-D PD-3·6.2). SPA CSP 에서 둘만 넓힌다: 토스 SDK 스크립트 하나, SDK 의 XHR·fetch 대상(apigw·apigw-sandbox·log·event — 9절 9 에서 SDK 소스로 확인).
// form-action 은 넓히지 않는다 — SDK 가 form 을 만들지 않고 결제창은 location.href 이동이다(9절 9). frame-src 'none' 그대로(windowTarget self). 실제 결제창의 위반은 미실행(CQ2 (나))
const PAY_CSP = "default-src 'self'; script-src 'self' https://js.tosspayments.com; style-src 'self' 'unsafe-inline'; img-src 'self'; font-src 'self'; "
  + "connect-src 'self' https://*.tosspayments.com; object-src 'none'; base-uri 'none'; form-action 'self'; frame-src 'none'; style-src-attr 'none'";
// 판(4-G). 릴리즈는 jar 의 -Drevision 과 같은 판을 넣는다. 기본값은 pom.xml 의 revision 과 같은 글자다(tests/version-default.test.sh)
const VERSION = process.env.ONDOLITHJ_VERSION ?? "0.0.1-SNAPSHOT";

export default defineConfig({
  plugins: [
    react(),
    tailwindcss(),
    {
      name: "csp",
      apply: "build",
      // <meta> CSP 는 그 뒤의 요소부터 걸린다 — head 맨 앞에. 입구 둘 가운데 결제 문서만 결제 CSP 다(9절 11: ctx.path 가 "/pay.html")
      transformIndexHtml: (_html, ctx) => [
        { tag: "meta", attrs: { "http-equiv": "Content-Security-Policy", content: ctx.path === "/pay.html" ? PAY_CSP : CSP }, injectTo: "head-prepend" },
      ],
    },
    {
      // jar 는 <shell-url><jar 판>/index.html 을 가져와 그 안의 판 <meta> 를 A-602 에 보인다(4-D PD-7, 개요 R7)
      name: "version",
      apply: "build",
      buildStart() {
        // ShellSource.VERSION 과 같은 규칙. 밖이면 jar 가 껍데기를 끄므로 빌드에서 막는다
        if (!/^(?!\.{1,2}$)[0-9A-Za-z.+-]{1,64}$/.test(VERSION)) throw new Error("ONDOLITHJ_VERSION 이 판 규칙(4-D PD-7) 밖입니다");
      },
      // 껍데기(index.html)에만 새긴다. 결제 문서는 S3 가 바로 내고 jar 가 가져오지 않는다. head 끝에 — CSP 는 첫 자식 그대로
      transformIndexHtml: (_html, ctx) =>
        ctx.path === "/index.html" ? [{ tag: "meta", attrs: { name: "ondolith-version", content: VERSION }, injectTo: "head" }] : [],
      // HTML 은 Vite 의 build-html 이 자기 generateBundle 에서 낸다 — 그 뒤(post)에 같은 바이트를 판별 경로로 한 벌 더
      generateBundle: {
        order: "post",
        handler(_options, bundle) {
          const html = bundle["index.html"];
          if (html?.type !== "asset") throw new Error("index.html 이 산출물에 없습니다");
          this.emitFile({ type: "asset", fileName: `assets/shell/${VERSION}/index.html`, source: html.source });
        },
      },
    },
  ],
  // @site: 사이트 확장(스펙 2.7). ONDOLITHJ_SITE=1 일 때만 사이트가 복사해 넣은 화면이다 — 남은 복사본이 있어도 기본 빌드에는 들어가지 않는다
  resolve: {
    alias: {
      "@site": path.resolve(import.meta.dirname, process.env.ONDOLITHJ_SITE === "1" ? "./src/extension/site/index.ts" : "./src/extension/none.ts"),
      "@": path.resolve(import.meta.dirname, "./src"),
    },
  },
  // 입구 둘: SPA 와 결제 문서(3-D PD-3). 빌드에만 — 개발 서버는 파일을 그대로 낸다.
  // U9 (가): 소스맵을 올리지 않는다(쓸 오류 수집 도구가 없다). 기본값도 false 지만 기대지 않는다
  build: {
    sourcemap: false,
    rolldownOptions: { input: [path.resolve(import.meta.dirname, "index.html"), path.resolve(import.meta.dirname, "pay.html")] },
  },
  // 개발·E2E: Vite 가 화면을 내고 /api 는 jar(8080)로 넘긴다(스펙 2.5). vite preview 도 이 값을 물려받는다(preview.proxy 기본값)
  server: { proxy: { "/api": "http://127.0.0.1:8080" } },
  test: { environment: "jsdom", setupFiles: ["./src/test-setup.ts"], include: ["src/**/*.test.{ts,tsx}"] },
});
