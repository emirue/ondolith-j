import path from "node:path";
import tailwindcss from "@tailwindcss/vite";
import react from "@vitejs/plugin-react";
import { defineConfig } from "vitest/config";

// 1-C1 스펙 8.3. 빌드 산출물에만 건다 — 개발 서버는 인라인 스크립트(React Refresh)를 넣는다.
// style-src 'unsafe-inline': Radix 대화상자(스크롤 잠금)가 <style> 요소를 넣는다(1-C1 E2E 위반 보고로 확인). script-src 는 넓히지 않는다.
// style-src-attr 'none'(1-C2 m-6): 마크업의 style= 속성만 막는다. React·Radix·ProseMirror 는 CSSOM(el.style)으로 써서 대상이 아니다(E2E 전체로 확인).
// frame-ancestors 는 <meta> 로 걸리지 않아 Phase 4 의 CloudFront 응답 헤더가 더한다
const CSP = "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self'; font-src 'self'; connect-src 'self'; "
  + "object-src 'none'; base-uri 'none'; form-action 'self'; frame-src 'none'; style-src-attr 'none'";
// 결제 문서(pay.html)만의 CSP(3-D PD-3·6.2). SPA CSP 에서 둘만 넓힌다: 토스 SDK 스크립트 하나, SDK 의 XHR·fetch 대상(apigw·apigw-sandbox·log·event — 9절 9 에서 SDK 소스로 확인).
// form-action 은 넓히지 않는다 — SDK 가 form 을 만들지 않고 결제창은 location.href 이동이다(9절 9). frame-src 'none' 그대로(windowTarget self). 실제 결제창의 위반은 미실행(CQ2 (나))
const PAY_CSP = "default-src 'self'; script-src 'self' https://js.tosspayments.com; style-src 'self' 'unsafe-inline'; img-src 'self'; font-src 'self'; "
  + "connect-src 'self' https://*.tosspayments.com; object-src 'none'; base-uri 'none'; form-action 'self'; frame-src 'none'; style-src-attr 'none'";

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
  ],
  resolve: { alias: { "@": path.resolve(import.meta.dirname, "./src") } },
  // 입구 둘: SPA 와 결제 문서(3-D PD-3). 빌드에만 — 개발 서버는 파일을 그대로 낸다
  build: { rolldownOptions: { input: [path.resolve(import.meta.dirname, "index.html"), path.resolve(import.meta.dirname, "pay.html")] } },
  // 개발·E2E: Vite 가 화면을 내고 /api 는 jar(8080)로 넘긴다(스펙 2.5). vite preview 도 이 값을 물려받는다(preview.proxy 기본값)
  server: { proxy: { "/api": "http://127.0.0.1:8080" } },
  test: { environment: "jsdom", setupFiles: ["./src/test-setup.ts"], include: ["src/**/*.test.{ts,tsx}"] },
});
