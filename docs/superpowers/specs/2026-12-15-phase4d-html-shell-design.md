# Phase 4-D 설계 — 공개 HTML 껍데기(D-2 ①)

작성 2026-12-15. **사용자 확인 전이다.** 4절의 RD-0a(U7)·RD-0b(U12)가 이 스펙 전체의 전제다. 독립 검토(읽기 전용)를 한 번 받았다(Critical 0, Important 10, Minor 11). 지적은 모두 반영했다. 코드는 아직 없고, AWS 자원도 만들지 않았다.

- **입력**
  - 개요(`docs/superpowers/specs/2026-12-15-phase4-deploy-overview.md`): 표 #10·#12~#19(:33-42), 4-D 절(:104-109), U7·U8·U12(:146-151), R6·R7·R14(:166-174)
  - decisions.md: D-2·D-3(:12-42), Q12(:182), Q2·Q3(:444-445), 1-C1 의 넘긴 것(:490·:598), 1-D U4·U5(:1570-1571), BQ27(:3289), 4-E 결과(:7986-8020), 4-C 결과(:8022-8031)
  - Phase 0 스펙 2.5(`2026-11-11-phase0-design.md:144-157`), `docs/deploy.md` 2절(:85-120)·4절(:150-256)·8절(:327-347)
  - 원문(읽기만): 10:125-126·197-198(FR-510·511·718·719), 12:363-367(P-901·902), 19:2378-2397(A-211), 81:479-481·487, `internal/app/handler_seo.go`(사이트맵 상한·robots 기본 줄·`baseURL`)
- **주 세션의 추천안을 그대로 썼다.** U7 (나), R6, R7, R14, U12 (가), U8 (나)이다. 대안은 4절에 있다.
- **표기**
  - 「확인」은 직접 본 것(코드·문서·jshell)이다. 「추정」은 보지 않은 판단이다.
  - 번호는 결정 `PD-n`, 완료 기준 `P4D-n`, 사용자 확인 전 `RD-n` 이다.
  - 백엔드 경로는 `src/back/src/main/java/dev/ondolithj/` 를 뺐고, 프런트는 `src/front/` 를 뺐다.

## 0. 범위 — 둘로 나눈다

4-D1 이 먼저다. 4-D2 는 4-D1 의 체인·주소·이스케이프를 그대로 쓴다. 계획은 4-D1 만 쓴다(`docs/superpowers/plans/2026-12-15-phase4d1-html-shell.md`).

**4-D1 껍데기·메타·404·판 보고** (PD-1~14, PD-19)
- 새 main 파일 셋. 모두 `ops` 패키지라 운영 컨텍스트 스캔에만 든다. 설치 컨텍스트의 `@Import`(InstallApplication.java:27)에는 넣지 않는다.
  - `ops/ShellSource.java`: 가져오기·검사·캐시(PD-6~8)
  - `ops/ShellController.java`: 경로표·질의·메타·404 껍데기(PD-3·4·10~12)
  - `ops/ShellSecurity.java`: 껍데기 전용 체인(PD-2·9)
- 고치는 곳
  - `auth/GuardCheck.java` 정규식 하나(PD-5)
  - `shared/ApiErrors.java`: 모르는 경로 404 를 가르는 곳(PD-4)
  - `shared/HealthController.java`·`admin/SystemController.java`(PD-13)
  - `application.properties`: `ondolithj.shell-url=` 빈 기본값 한 줄
  - 프런트: `features/admin/SystemPage.tsx` 한 칸과 그 시험, `e2e/stack.ts`(가짜 S3·인자)와 E2E 한 편(P4D-12)
  - 생성 파일: `openapi.json`·`schema.d.ts`
  - 문서: decisions.md D-3 의 NFR-305 줄, deploy.md:343(헬스 응답 꼴)
- 시험: 새 시험 파일 `ops/ShellSourceTest.java`·`ops/ShellApiTest.java`, `GuardCheckTest`·`SystemApiTest` 고침
- 새 의존성과 마이그레이션은 없다. jsoup·Jackson·JDK `HttpClient`·Spring `HtmlUtils`·`@Hidden`(swagger-annotations, provided)은 이미 있다.

**4-D2 sitemap·robots·기본 설명·테마** (PD-15~18) — 범위만 둔다. 계획은 4-D1 이 끝난 뒤 따로 쓴다.
- `/sitemap.xml`·`/robots.txt` 처리기(`ops` 패키지)
- A-201 기본 설명 칸 하나: `admin/SettingsController.java`, 설정 화면, 생성 파일
- R14 테마: `ShellController`, `features/site/PublicShell.tsx`·`applyTheme.ts` 와 그 시험. 프런트 변경과 U5 판단이 섞여 크다.

**범위 밖**
- CloudFront·S3·Lambda@Edge 구성: 4-F 몫이다. 4-D 는 필요한 동작만 PD-1·RD-1 에 적는다.
- 판별 경로에 껍데기를 올리는 빌드, 껍데기의 판 `<meta>`: 4-G 몫이다. 4-D 시험은 손으로 만든 껍데기를 쓴다(개요 :107).
- deploy.md 4절의 SPA 경로 구성: 4-F 몫이다.
- A-211 화면 전체(소유 확인·GA4·검색 노출 끄기·robots 추가 규칙): 원문에서도 Phase 6 이다.
- 글 JSON-LD(원문은 홈·상품만 싣는다), 테마 로고·파비콘(1-D U2)
- 헬스의 DB 반영(#11, 4-C 에 남음)

**이미 있는 것(확인)**

| 항목 | 있음 | 없음 |
|---|---|---|
| 응답 헤더 | 체인 하나가 모든 응답에 `default-src 'none'; frame-ancestors 'none'` 을 단다(SecurityConfig.java:31·66-68 — `securityMatcher` 가 없다) | HTML 용 헤더. 이대로면 Spring 이 낸 껍데기의 스크립트·스타일이 모두 막힌다 |
| 쿠키 | 새 손님의 GET 에 `XSRF-TOKEN` 을 싣는다(SecurityDefaultsTest.java:50, PostsApiTest.java:585). 세션은 Spring Session JDBC 다(pom.xml:34) | 쿠키를 싣지 않는 공개 문서 응답 |
| 공개 판정 | 페이지 `status = 'published'`(PageController.java:44). 게시판·글 `BoardAccess.ACTOR`·`READABLE`·`postVisible`(BoardAccess.java:13·65·76). 상품·조합 `is_visible`(StorefrontController.java:175·185), 최저가·품절 식은 private 상수(:84-90). 익명에게 `post.read_secret` 은 방문자 키가 아니다(Permission.java:90, R9) | — |
| 첫 마디 변수 | `GuardCheck` 가 `/{slug}` 를 거부한다(GuardCheck.java:51·183-192, `ponytail:` :181) | 껍데기용 예외 |
| 모르는 경로 | `ApiErrors`(설치·운영 두 컨텍스트에 있다)가 Problem Details 404 를 낸다(SecurityDefaultsTest.java:64) | HTML 404 |
| 앱 경로 | `App.tsx:86-119`. 한 마디 경로는 예약어와 대조한다(`reservedSlugs.test.ts:8-17`) | 서버의 경로표 |
| 제목 | `index.html:6` 의 정적 `<title>` 하나 위에서 React 제목이 이긴다(e2e/pages.spec.ts:78) | 서버 제목 |
| 테마 | `applyTheme.ts:25-45` 가 CSSOM 으로 쓴다. 빌드 CSP 는 `style-src-attr 'none'` 이다(vite.config.ts:11). 사용자 정의 테마는 `themes` 를 한 번 더 읽는다(SiteController.java:68·77) | 첫 응답의 테마(U4 FOUC, PublicShell.tsx:11) |
| 밖으로 부르기 | `TossGateway.java:50-51·309-317`: `Redirect.NEVER`, `sendAsync` + `BodyHandlers.limiting` + `future.get` 총 시한. 주석에 「`HttpRequest.timeout` 은 본문을 덮지 않는다」 | — |
| 판 | 헬스 `{state, version}`(HealthController.java:13), A-602 `version`, `--version`(Launcher.java:56) | 프런트 판 |
| E2E | 실제 jar 를 띄우고 CSP 위반을 모은다(e2e/stack.ts:47-48). 문서는 Vite preview 가 낸다(playwright.config.ts:16) | Spring 이 낸 문서 아래의 E2E |

## 1. 결정

| # | 결정 | 근거 | 버린 대안 |
|---|---|---|---|
| **PD-1** | **문서 경로 — U7 (나). 사용자 답 전(RD-0a).**<br>CloudFront 기본 동작을 origin group 으로 둔다. 1차는 Spring, 2차는 S3 다.<br>failover 코드는 **500·502·503·504 만** 둔다. 404 는 넣지 않는다 — Spring 의 HTML 404 가 S3 로 넘어가 버린다. 403 은 RD-17.<br>S3 동작으로 남는 것: `/assets/*`, `/pay.html`(자기 CSP 가 있는 결제 문서). `/api/*` 는 지금 그대로이고 failover 가 없다.<br>배포 전체의 사용자 정의 오류 응답은 쓰지 않는다(4-E 결론 유지).<br>2차로 갈 때 경로를 `/index.html` 로 바꾸는 장치는 RD-1 이다. 바꿀 때 마지막 마디에 확장자가 있는 경로(`/favicon.ico`·`/robots.txt` 꼴)는 바꾸지 않는다. 홈 처리기는 `/index.html` 도 받는다(기본 루트 객체 대비).<br>**4-F 로 넘길 줄**:<br>· 기본 동작의 응답 헤더 정책(deploy.md:206-218)도 헤더마다 origin override 를 **끈다**(deploy.md:219 가 `/api/*` 에 적은 것과 같다). 켜면 PD-9 의 CSP 가 정책 값(`frame-ancestors 'none'`)으로 바뀐다<br>· HTML 동작용 원본 항목을 `/api/*` 와 따로 둔다. 연결 시도 1번과 짧은 시한은 원본 항목 설정이라, 같은 항목이면 RB-9 의 60초와 부딪힌다. 그 항목에도 `X-Origin-Verify` 를 넣는다. 비밀을 바꿀 때 원본 둘을 고친다 | AWS 문서(3절):<br>· failover 는 GET·HEAD·OPTIONS 만 된다(확인)<br>· 설정한 상태 코드에서 2차에 **같은 요청**이 간다(확인)<br>· 원본 연결 실패에서도 2차로 넘어간다(추정 — 문서 문장이 상태 코드 위주라 근거가 약하다). 연결은 기본 3번 × 10초라, 4-F 가 시도 1번과 짧은 시한을 준다<br>사용자 정의 오류 응답은 배포 설정이라 API 의 403·404·503 몸까지 바꿀 수 있다(추정 — 동작별로 거는 길을 문서에서 찾지 못했다) | (가) 공개 콘텐츠 경로만 Spring. 경로 목록을 CloudFront 와 앱이 두 벌 가진다.<br>(다) 로봇만 메타. D-2 「사람과 로봇에게 같은 HTML」과 어긋난다 |
| **PD-2** | **껍데기 전용 보안 체인.**<br>· `@Order` 로 기존 `api` 체인보다 앞에 둔다.<br>· 대상: REQUEST 디스패치 ∧ GET·HEAD ∧ 경로가 `/api`·`/api/**`·`/error` 가 아닌 요청.<br>· CSRF 를 끈다(안전한 메서드만 받는다). SecurityContext 는 요청 속성 저장소에 두어 세션을 읽지 않는다. STATELESS, `requestCache` 없음, `permitAll`.<br>· 헤더: `X-Frame-Options: DENY`, `nosniff`, `Referrer-Policy`, CSP(PD-9), 기본 `Cache-Control: no-cache, no-store, max-age=0, must-revalidate`.<br>· HSTS(개요 #19)는 체인 기본값이라 TLS 로 받은 요청에만 붙는다(deploy.md:202). 원본이 평문이거나 S3 로 넘어간 응답은 4-F 정책이 붙인다. 시험은 평문이라 HSTS 를 단언하지 않는다.<br>· **`Set-Cookie` 가 없다.** 깨졌거나 만료된 `SESSION` 쿠키를 붙여도 그렇다.<br>그 밖의 요청(POST·`/api`·오류 디스패치)은 지금 체인 그대로다 | 지금 체인이면 API CSP 가 SPA 를 막고, 새 손님에게 `XSRF-TOKEN` 을 싣는다(0절 표).<br>CloudFront 가 쿠키를 넘기는 동작이면 `Set-Cookie` 까지 캐시해 캐시 적중마다 보낸다. 넘기지 않으면 지운다(AWS 문서, 확인).<br>4-F 의 HTML 동작은 쿠키 None·`CachingDisabled` 로 두어 겹으로 막는다.<br>`/error` 를 빼는 까닭: API 요청의 오류 디스패치가 껍데기 헤더를 받지 않게 한다(추정 — P4D-1 의 API 404 헤더 단언으로 본다).<br>Spring Session 의 필터는 보안 체인 밖에 있다. 깨진 쿠키에 만료 `Set-Cookie` 를 내는지는 시험으로 본다(P4D-1).<br>다중 체인·`securityMatcher`·`@Order`·`RequestAttributeSecurityContextRepository`: Spring Security 7.0 참조(확인) | 한 체인에 경로별 헤더 작성기. CSP 는 풀려도 `XSRF-TOKEN`·세션 읽기가 남는다 |
| **PD-3** | **껍데기는 요청자를 보지 않는다.**<br>껍데기 처리기는 Actor·Principal·Authentication·HttpSession·HttpServletRequest·WebRequest 매개변수를 갖지 않는다. 모든 판정이 익명이다.<br>· 게시판·글: `BoardAccess` 의 상수를 그대로 쓰고 익명으로 묶는다(`binds(null, …)`): `ACTOR + READABLE`, `postVisible("p")`.<br>· 페이지(`status = 'published'`, PageController.java:44)와 상품·조합(`is_visible`, StorefrontController.java:175·185, 최저가·품절 식 :84-90)은 **술어를 복사한다**. 그쪽 상수가 private 이다. 그래서 P4D-2 가 모든 대상을 같은 대상의 익명 API 와 대조한다(가격·재고 값 포함).<br>초안·숨김·비밀글·회원 전용 게시판과 그 글·미노출 상품은 「없음」과 **상태·헤더·몸이 바이트까지 같은 404** 다(PD-4 의 404 는 질의 결과에 기대지 않는다). 로그인한 회원에게도 404 문서이지만, SPA 가 그 위에서 세션으로 API 를 불러 그대로 그린다.<br>슬러그·UUID 형식 검사가 질의보다 먼저다. 경로 변수는 `String` 으로 받는다 — `UUID` 타입이면 형식 오류가 `ApiErrors.handleTypeMismatch`(:57-62)의 JSON 404 가 된다. `StorefrontController.detail` 은 형식 검사가 없어 그 꼴을 따르지 않는다.<br>껍데기는 `views.hit` 를 부르지 않는다(PostsController.java:419) | D-2 「비로그인 방문자가 볼 수 있는 값만」, 「세션에 따라 달라지는 형태로 캐시되지 않게」.<br>상태가 200 과 404 로 갈리면 비밀글·회원 전용 글의 존재가 샌다(1-C1·BQ11 의 「없음과 못 읽음은 같은 404」).<br>R9 때문에 익명은 비밀글을 읽을 수 없다(Permission.java:90) | 세션으로 판정해 회원에게 200. 응답이 세션에 따라 갈리고, CloudFront 에 쿠키를 넘겨야 한다.<br>못 읽으면 200 + noindex. 존재는 숨기지만 Q2 「없는 페이지는 404」를 잃는다 → RD-3.<br>Storefront 상수를 package 밖으로 열기. commerce 경계(GuardCheck.java:199-216)를 껍데기 쪽에서 다시 묶게 된다 |
| **PD-4** | **경로표.** 셋으로 가른다.<br>① **내용 경로**:<br>· `/`·`/index.html` → 홈<br>· `/{slug}` → 페이지<br>· `/board/{slug}`, `/board/{slug}/{id}`(UUID)<br>· `SiteMode.SHOP` 일 때만 `/shop`·`/shop/c/{slug}`·`/shop/p/{slug}`. 그 밖의 모드는 404 다<br>② **앱 경로**(`App.tsx` 의 나머지 전부: `/login`·`/admin/**`·`/orders/{no}`·`/exchange/success` …) → 200, 기본 메타, `noindex`<br>③ **나머지 GET** → 404 껍데기.<br>**404 껍데기는 한 함수(`ShellController`)가 질의 없이 만든다.** 껍데기 + 제목 「찾을 수 없습니다」 + `noindex` 이고, 요청 경로를 싣지 않는다.<br>`/{slug}` 가 예약어면 ②에 있는 것만 200 이고 나머지는 404 다. 한 마디가 `Slug` 형식이 아니면(`/favicon.ico` 처럼 `.` 이 든 것, Slug.java:16) 질의 없이 404 다.<br>**`/api` 와의 경계**:<br>· `/{slug}` 는 `/api` 한 마디도 받는다. 그때는 지금과 같은 Problem Details 404 다.<br>· 여러 마디의 모르는 경로는 `/**` 처리기를 두지 않는다. `ApiErrors` 가 `handleNoResourceFoundException` 을 넘겨받아 가른다. `/api` 아래면 지금처럼 Problem Details 다. 아니면 `ObjectProvider<ShellController>` 가 있을 때만 그 404 껍데기를 낸다. 설치 컨텍스트에는 그 빈이 없어 지금 그대로다.<br>예외는 DB 오류 하나다: 503(→ failover), 몸은 고정 문구다 | Q2(decisions.md:444).<br>`/**` 처리기는 `/api/admin/…` 의 모르는 경로까지 받는다. 그러면 GuardCheck 가 지키는 경계(:177-182) 밖에 처리기가 하나 생긴다.<br>404 를 질의 없이 만들면 「없음」과 「비공개」가 바이트까지 같아지기 쉽다.<br>경로표가 프런트와 두 벌이 되므로 대조 시험을 둔다(P4D-6) | `/**` 처리기 + 접두 검사.<br>앱 경로까지 모두 404. 관리 화면 새로고침이 404 문서가 된다(그려지기는 한다).<br>ops 에 우선순위가 앞선 advice 를 하나 더 둔다. 파일이 늘고 순서에 기댄다 |
| **PD-5** | **GuardCheck 를 좁힌다.** 허용식은 `^/\{[A-Za-z][A-Za-z0-9]*\}$` 하나뿐이다. 패턴 전체가 이름 있는 변수 한 마디일 때만 허용한다. 이 패턴은 `/api/admin/x` 를 받을 수 없다.<br>`/{x}/…`·`/**`·`/api/{x}`·`/admi?/x`·`/{*x}`·`/{x:.+}` 는 그대로 거부한다.<br>껍데기 처리기는 `ops` 패키지에 두고 `@PublicApi` 를 단다. commerce 패키지에 두면 `checkCommerce`(GuardCheck.java:199-216)의 「`/api/shop` 아래만」에 걸려 기동이 멈춘다.<br>`ponytail:`(:181)을 지운다 | 1-C1 넘긴 것(decisions.md:598).<br>`/{*x}`(나머지 모두)와 `/{x:.+}`(정규식 변수)는 여러 마디를 받는다 | 껍데기 클래스 이름으로 예외. 이름만 바꾸면 우회된다 |
| **PD-6** | **가져오기(R6).**<br>설정: `ondolithj.shell-url`. `config/application.properties` 에 둔다 — 비밀이 아니고, 4-E 가 「주소·포트·한도는 이 파일」로 정했다.<br>기동 때 검사한다. 어기면 기동이 실패하고, 메시지·로그에 값을 찍지 않는다:<br>· 절대 URL<br>· https. http 는 호스트가 루프백 리터럴일 때만(시험·개발)<br>· userinfo·쿼리·조각이 없다<br>· 경로가 `/` 로 끝난다<br>· **경로가 `/assets/` 로 시작한다. 호스트와 관계없다.** (나)에서는 기본 동작이 Spring 이다. 그 밖의 경로면 Spring 이 자기를 부르는 고리가 된다. 배포 기본 도메인(`*.cloudfront.net`)이나 다른 CNAME 을 적어도 같다<br>값이 없으면 꺼진다: WARN 한 줄, 문서 요청은 모두 503(→ failover 로 메타 없는 SPA).<br>부르기는 `TossGateway.call` 꼴이다:<br>· `Redirect.NEVER`(JDK 기본, jshell 확인), 연결 2초<br>· `sendAsync` + `BodyHandlers.limiting(ofByteArray, 256 KiB)` + `future.get(3초)` 총 시한. 넘으면 `cancel`<br>· 200 과 304 만 받는다. `Content-Type: text/html` 검사는 200 에만 한다(304 에는 없을 수 있다)<br>· 요청의 경로·쿼리·헤더는 가져오는 URL 에 들어가지 않는다<br>캐시와 실패:<br>· 기동이 끝나면(ready 이벤트) 한 번 미리 가져온다. 실패하면 WARN 만 남기고 계속 뜬다<br>· 성공한 껍데기를 60초 쓴다. 지나면 `If-None-Match` 로 다시 묻는다. **이 재확인은 요청 스레드가 기다리지 않는다**: 한 번에 하나만 뒤에서 돌고, 그동안 모든 요청이 옛 값을 쓴다<br>· 옛 값이 없을 때만 요청이 진행 중인 가져오기(같은 future, 같은 3초 상한)를 기다린다<br>· 실패하면 5초 동안 새로 시도하지 않는다. 그동안 요청은 곧바로 옛 값을 쓰거나, 옛 값이 없으면 503 이다. WARN 은 분당 한 줄이다<br>내부 주소는 막지 않는다(RD-6) | D-3(:27)·Q3(:445): 「S3 에서 가져오고 주소는 설정 파일에만」.<br>버킷은 OAC 로만 읽히므로(deploy.md:155) 자격증명 없이 읽으려면 CloudFront 를 거친다. 그 URL 은 공개라 비밀이 없다.<br>주소를 관리 화면(DB)에 두지 않는다. 그러면 관리자 권한이 SSRF 가 된다.<br>실패 뒤 5초 쉬기가 없으면, S3 가 느릴 때 요청마다 3초씩 묶인다.<br>256 KiB 는 지금 `dist/index.html`(1 KB 남짓, 추정)의 수백 배다 | AWS SDK + IAM(의존성·메모리). 기동 때 한 번만 가져오기(S3 를 고쳐도 재시작 전까지 옛 껍데기) |
| **PD-7** | **판별 경로(R7).**<br>가져오는 URL 은 `<shell-url><jar 판>/index.html` 이다. jar 판은 build-info 값이고, 없으면 `dev` 다.<br>판 글자는 `^(?!\.{1,2}$)[0-9A-Za-z.+-]{1,64}$` 다. `.`·`..` 를 거부한다. 맞지 않으면 「꺼짐」과 같다.<br>껍데기 안의 `<meta name="ondolith-version" content>`(4-G 가 넣는다)를 읽어 A-602 에 보인다(PD-13). 이 값도 같은 정규식을 통과해야 하고, 아니면 null 이다. jar 판과 달라도 내지만, A-602 에 둘을 나란히 보인다 | NFR-301 ①과 ② 사이에 옛 jar 가 새 껍데기를 내는 틈이 없다.<br>대가로 프런트만 고쳐도 jar 판을 올려야 한다(개요 R7) | 한 경로의 `index.html` + 모르는 값은 기본 |
| **PD-8** | **끼워 넣기는 바이트 위치로 한다. 다시 직렬화하지 않는다.**<br>가져올 때 한 번 검사하고 위치를 구해 둔다:<br>· `<title>`·`</title>`·`</head>` 가 정확히 한 번씩 있다(ASCII 대소문자 무시)<br>· `<title>` 이 `</head>` 앞이다<br>· 위치 셋을 저장한다: title 내용의 시작, title 내용의 끝, `</head>` 의 시작<br>· 어기면 PD-6 의 실패와 같다<br>요청마다 그 위치로 잘라 이어 붙인다: 앞 조각 + 새 제목 + 가운데 조각 + 메타 + 뒤 조각.<br>**정규식·`replace`·`replaceFirst` 로 치환하지 않는다.** 그 밖의 바이트는 그대로다. CSP `<meta>` 가 head 첫 자식이라는 조건(vite.config.ts:25-26, 1-C1 E2E)이 깨지지 않는다 | `replaceFirst` 는 바꿀 글의 `$1`·`\` 을 해석한다. 사용자 제목이 치환 문법이 된다.<br>jsoup 으로 다시 쓰면 속성 순서·불리언 속성·공백이 바뀌고, 악의적인 껍데기를 「고쳐서」 내게 된다.<br>`<title>` 을 하나 더 넣지 않는 까닭: 두 개일 때 React 19 제목이 이기는지는 확인 못 함이다 | jsoup 파싱·직렬화.<br>표지 주석(`<!--meta-->`). 빌드가 주석을 남기는지 확인 못 함 |
| **PD-9** | **CSP 헤더.** 껍데기 응답에 빌드 `<meta>` CSP(vite.config.ts:10-11)와 같은 문자열에 `; frame-ancestors 'none'` 을 더해 헤더로 단다.<br>짝 시험이 두 문자열이 같은지 본다(P4D-1) | 헤더와 `<meta>` 는 둘 다 걸린다(교집합).<br>shell-url 을 잘못 적었거나 그 도메인이 남에게 넘어가도, 실린 인라인·외부 스크립트가 막힌다. 스크립트만 막는다(4절 한계) | `frame-ancestors 'none'` 만(4-E 의 S3 응답 헤더 정책과 같은 값) → RD-4 |
| **PD-10** | **메타 목록**<br>· 모두: `<title>`, `og:site_name`, `twitter:card`. 404 는 제목과 `noindex` 만이다<br>· 내용 경로 200: `description`, `link rel=canonical`, `og:title`·`og:description`·`og:url`·`og:type`, 있으면 `og:image`<br>· 앱 경로: 제목은 사이트 이름, `noindex`. description·canonical·OG 는 싣지 않는다<br>값:<br>· 제목은 `{제목} – {사이트 이름}`, 홈은 사이트 이름. 프런트 `<title>` 과 같은 꼴이다(PageView.tsx:40)<br>· **description** 은 한 규칙이다: 글은 `posts.body`, 페이지는 정화된 `body_html` 의 평문(jsoup `text()`), 상품은 `description` 의 앞 160 코드 포인트다. 공백은 하나로 접는다. 홈·게시판·`/shop`·카테고리, 그리고 자기 값이 빈 내용은 `site.description`(PD-18, 4-D2)을 쓴다. 그것도 없으면 싣지 않는다<br>· `og:type` 은 글이 `article`, 나머지는 `website`<br>· `og:image` 는 글의 `cover_media_id`(`/api/media/{id}`), 상품의 첫 사진(`/api/shop/images/{id}`)<br>· JSON-LD: 홈은 `WebSite` + 사업자 상호가 있으면 `Organization`(`/api/site` 와 같은 공개 값). 상품은 `Product`(이름·설명·사진·`offers`: 판매 중 조합의 최저가 KRW, 재고 있음·없음). 판매 중 조합이 없으면 `offers` 를 싣지 않는다 | FR-511·719(원문 10:126·198), W6-22·24(81:479-481).<br>작성자 이름·첨부·사용자 정의 필드는 싣지 않는다 — 메타에 필요 없는 값이다 | 글 JSON-LD(원문에도 없다), 트위터 전용 제목 |
| **PD-11** | **이스케이프** — 문맥 셋이다.<br>① `<title>` 내용과 ② 속성 값(늘 큰따옴표): Spring `HtmlUtils.htmlEscape(값, "UTF-8")`. 직접 만들지 않는다.<br>③ JSON-LD: 앱 `JsonMapper` 로 쓴 결과에서 다섯 글자를 역슬래시 u + 16진 4자리로 바꾼다: `<` → `\u003c`, `>` → `\u003e`, `&` → `\u0026`, U+2028 → `\u2028`, U+2029 → `\u2029`. JSON 문자열 밖에는 이 글자가 없어서, 후처리로 문법이 바뀌지 않는다. 그래서 `</script` 와 `<!--` 가 생길 수 없다.<br>공통 규칙:<br>· 제어 문자(U+0000–001F·U+007F)는 공백으로 바꾼다<br>· 자르기가 이스케이프보다 먼저다. 코드 포인트 단위로 자르고, 서로게이트 쌍을 가르지 않는다 | D-2 「문맥에 맞게 이스케이프」(:19).<br>`<title>` 은 RCDATA 라 `<` 만 막아도 `</title>` 탈출은 없지만 같은 함수를 쓴다.<br>이스케이프한 뒤에 자르면 `&am` 꼴의 깨진 참조가 생긴다 | JSON-LD 에 HTML 이스케이프(`&quot;` 가 JSON 값이 된다) |
| **PD-12** | **canonical·절대 주소.**<br>기준은 `ondolithj.site-url` 의 scheme·host·port 뿐이다. 경로·쿼리·userinfo·조각은 버린다 — `parseSiteUrl`(ConfigFile.java:134-144)은 이것들을 막지 않는다.<br>경로는 **DB 값**(slug·UUID)으로 만든다. 요청 URI 를 싣지 않는다.<br>`Host`·`X-Forwarded-*`·`Forwarded` 는 읽지 않는다(`forward-headers-strategy=none` 그대로).<br>쿼리는 싣지 않는다 | 원문은 `site_url` 이 없으면 Host 로 대신했다(handler_seo.go `baseURL`). 여기서는 `site.url` 이 필수 키라 그 길이 없다 | 요청 경로를 정규화해 싣기. 404 에 요청 경로가 되비친다.<br>목록 쪽 번호를 남기기(원문 W6-22) — 한계 |
| **PD-13** | **판 보고 — U8 (나).**<br>헬스는 `{state}` 만 낸다. A-602 는 jar 판과 `shell` 칸을 낸다: `{version, fetched_at}`, 못 가져왔으면 null.<br>**NFR-305 통과 기준을 고친다**: 「`--version` 이 jar 판을, A-602 가 jar 판과 가져온 프런트 껍데기의 판을 함께 보인다」.<br>`--version` 은 서버를 띄우지 않아 프런트 판을 알 수 없다.<br>함께 바뀌는 곳: SystemApiTest.java:52-53(헬스와 판 비교), `openapi.json`·`schema.d.ts`, `SystemPage.tsx`, decisions.md D-3 표, deploy.md:343 | decisions.md:182 Q12 추천, 원문 70:477-479.<br>`fetchHealth` 는 `state` 만 쓴다(health.ts:4-8, `App.tsx:74`) | (가) 헬스에 판 유지(NFR-305 그대로) → RD-13 |
| **PD-14** | **설치·전환과 대기 화면.** 설치 컨텍스트는 바꾸지 않는다. 껍데기가 없고, 설치 API 밖은 404 다(SecurityDefaultsTest.java:64).<br>**설치 화면은 CloudFront 를 거치지 않는다.** 4-E 의 루프백 curl 설치와 「22번만 연다」(deploy.md:85-87)를 따른다.<br>그동안 원본 포트가 닫혀 있다 → 연결 실패 → failover(추정, PD-1) → S3 의 SPA → health 실패 → 대기 화면.<br>재시작(사이트 유형 전환, 업그레이드)도 같은 길이다. 실제 CloudFront 로는 미실행이다 | Phase 0 2.5(:146-148)의 「Spring 없이 대기 화면」.<br>404 는 failover 코드가 아니므로, 설치 컨텍스트에 문서가 닿으면 JSON 404 가 그대로 보인다 → RD-5 | 설치 컨텍스트가 문서 요청에 503. FR-101~110 통과 기준(decisions.md:39)을 고쳐야 한다 |
| **PD-15** | **테마(R14, 4-D2).**<br>공개 경로의 껍데기에만 싣는다:<br>· `<html>` 의 `class="dark"`·`data-font`·`data-density`·`data-radius`. applyTheme.ts 와 같은 허용 목록이다<br>· `<style id="theme-boot">:root{--background:#…}</style>`. 값은 `^#[0-9a-f]{6}$` 만이고, 변수 이름은 `COLOR_VARS` 표에서만 온다<br>`style=` 속성은 쓰지 않는다. 빌드 CSP `style-src-attr 'none'` 이 막는다.<br>`/admin/**` 에는 싣지 않는다(1-D U5).<br>PD-8 의 위치에 「`<html` 시작 태그가 정확히 한 번」과 그 끝 위치를 더한다.<br>설정 질의가 `theme.active` 를 함께 읽는다. 사용자 정의 테마면 `themes` 를 한 번 더 읽는다(SiteController.java:68·77, `Themes.effective`).<br>프런트: `PublicShell` 이 첫 테마를 받기 전에는 서버가 쓴 것을 지우지 않는다. 받으면, 또는 셸이 사라지면 `#theme-boot` 를 지운다 | U4(decisions.md:1570).<br>남겨 두면 `/admin` 으로 옮겨 가도 `<style>` 이 남아 U5 를 어긴다 | 그대로 둔다(U4 기본값, 내용 번쩍임만 가림) |
| **PD-16** | **sitemap(4-D2).** `GET /sitemap.xml` 은 껍데기 체인이고, 몸은 `application/xml` 이다.<br>· 담는 것: 홈, 발행 페이지, 익명이 읽는 게시판과 그 글(게시판마다 최근 500), shop 이면 `/shop`·카테고리·노출 상품(5,000)<br>· 판정은 PD-3 과 같은 조각을 익명으로 쓴다<br>· 전체 50,000 주소에서 멈춘다<br>· 주소는 PD-12, XML 은 JDK `XMLStreamWriter`<br>· **만든 바이트를 프로세스 안에서 60초 쓴다. 만들기는 한 번에 하나다.** 그동안 다른 요청은 옛 바이트를 쓰고, 처음이면 진행 중인 만들기를 기다린다<br>· 4-B `read-ip` 키에 센다. 응답은 `no-store` 다 | FR-510, P-901(원문 12:364-367), handler_seo.go 상한 500·5,000, sitemaps.org 50,000(원문 주석).<br>주소 5만 개를 요청마다 만들면 질의와 메모리가 요청 수만큼 는다 | 원문처럼 `public, max-age=3600`. 익명 값뿐이라 캐시해도 안전하지만, 발행 직후에 늦게 보인다 → RD-11 |
| **PD-17** | **robots(4-D2).** `GET /robots.txt`, `text/plain` 이다.<br>`User-agent: *`, `Disallow: /admin/`, `Disallow: /me$`, `Disallow: /me/`, `Disallow: /search$`, `Disallow: /search?` **(4-D2a 개정 — 사용자 확인 전: 원문의 접두 일치 `/me`·`/search` 는 sitemap 에 실린 `/menu`·`/members` 를 막는다)**, `Sitemap: <PD-12 기준>/sitemap.xml` 이다.<br>`/api/` 는 막지 않는다. 렌더링하는 크롤러는 SPA 가 부르는 API 가 있어야 본문을 본다(추정 — Google 안내는 이번에 다시 열지 않았다).<br>A-211 추가 규칙은 없다 | P-902, handler_seo.go robots | `/api/` 막기 |
| **PD-18** | **기본 설명(4-D2).** A-201 에 `description` 칸 하나를 더한다. 키는 `site.description`, 300자, 제어 문자 거부(`SiteName.optionalError` 꼴)다.<br>settings 는 키·값 표라(V1__init.sql:50) 마이그레이션이 없다.<br>4-D1 은 키를 읽기만 하고, 없으면 싣지 않는다(PD-10) | Q2 「기본 설명 설정」, 원문 19:2384(300자) | A-211 화면을 새로 만들기 |
| **PD-19** | **U12 (가) — `nofollow` 를 붙이지 않는다. 사용자 답 전(RD-0b).** 정화 설정과 짝 시험을 그대로 둔다 | BQ27(:3289) | (나) 글 본문 링크에 `rel` |

**한도·질의 수(4-D1)**
- 내용 경로가 있으면 질의 둘이다(내용 한 문장 + 설정 한 문장). 없으면 내용 한 문장만 하고 404 다.
- 홈과 앱 경로는 설정 한 문장이다.
- 형식이 틀린 경로와 여러 마디의 404 는 질의가 없다.
- 4-D2 의 R14 는 사용자 정의 테마일 때 하나를 더한다(PD-15).
- IP 한도는 걸지 않는다 — 단건 공개 API(`/api/pages/{slug}`)와 같다(RD-16).

## 2. 완료 기준 — 시험 계획

- 시험은 `127.0.0.1` 로 보낸다.
- 가짜 S3 는 루프백 `com.sun.net.httpserver.HttpServer` 다(JDK, 새 의존성 없음). `/assets/t/<판>/index.html` 에 손으로 만든 껍데기를 두고, 받은 요청의 경로·헤더·시각을 적는다. 응답 지연과 상태 코드를 시험이 정한다.
- 「몸이 같다」는 `Date` 를 뺀 상태·헤더·몸 바이트 비교다.
- 칸마다 **어떤 변이에서 Red 여야 하는지**를 적었다. 계획은 변이를 실제로 돌려 Red 를 확인한다. Red 가 되지 않는 변이는 단언을 느슨하게 하지 않는다. 단언은 회귀 지킴으로 남기고, 그 단언이 잡아야 할 결함을 직접 넣는 변이로 바꿔 Red 를 확인한다. 그 사실을 결과에 적는다.

| # | 단언 | 깨야 하는 변이 |
|---|---|---|
| **P4D-1** 체인 | 공개 경로의 껍데기 응답:<br>· `Content-Type: text/html;charset=UTF-8`<br>· CSP 헤더가 vite.config.ts 의 `CSP` 상수 + `; frame-ancestors 'none'` 과 같다. 시험이 그 파일을 읽는다<br>· `X-Frame-Options: DENY`·`nosniff`·`Referrer-Policy`, `Cache-Control` 에 `no-store`<br>· 새 손님에게 `Set-Cookie` 가 없다<br>· 깨진 값·만료된 값의 `SESSION` 쿠키를 붙여도 `Set-Cookie` 가 없다<br>· 관리자 `SESSION`·`XSRF-TOKEN` 쿠키를 붙인 요청의 응답이 익명과 같다. 세션 표의 행 수와 `last_access_time` 이 그대로다<br>API 쪽:<br>· `GET /api/health` 의 CSP 는 지금 값 그대로다<br>· `/api/nothing` 의 GET 과 POST 는 지금처럼 Problem Details 404 이고 API CSP 다<br>· 껍데기 경로로 보낸 POST 는 지금 체인을 탄다(CSRF 403) | 껍데기 체인을 지운다 → CSP Red<br>CSRF 를 켠다 → `Set-Cookie` Red<br>세션 저장소를 기존 것으로 → 세션 행 Red(**불확실**: 계획이 먼저 돌려 본다. Red 가 아니면 단언은 남기고, 변이를 「처리기에서 `request.getSession()` 부르기」로 바꾼다) |
| **P4D-2** 공개 판정 | **모든 대상**을 「한 번도 없던 슬러그·UUID」와 비교한다. 익명과 관리자 세션 둘 다에서, 껍데기 응답이 같고 몸에 그 대상의 표지 글자(제목·이름·설명)가 없다:<br>· 초안 페이지, 숨긴 글, 비밀글, 회원 전용 게시판과 그 글<br>· 미노출 상품, 판매 중지 조합만 있는 상품의 가격·재고<br>· cms 사이트의 상품 경로<br>· 형식이 틀린 슬러그(`%00`·대문자·101자)와 UUID<br>**같은 대상의 익명 API 와 대조한다**: API 가 404 면 껍데기도 404 다. API 가 200 이면 껍데기도 200 이고, 제목·설명·최저가·재고 상태가 API 값과 같다(`/api/pages/{slug}`, `/api/boards/{slug}`, 글 단건, `/api/shop/products/{slug}`).<br>껍데기 처리기에 Actor·Principal·Authentication·HttpSession·HttpServletRequest·WebRequest 매개변수가 없다(리플렉션) | `status = 'published'` 빼기<br>`postVisible` 대신 `status` 만<br>`is_visible`(상품·조합) 빼기<br>최저가 식에서 조합 `is_visible` 빼기<br>처리기에 `Actor` 매개변수를 더하고 `binds(actor)` → 리플렉션 단언 Red<br>— 각각 Red |
| **P4D-3** 이스케이프·끼워 넣기 | 제목·이름·설명에 다음을 넣는다: `</title><script>x()</script>`, `"><img src=x onerror=x()>`, `'`, `&amp;`, `&gt;`, `</script><script>x()</script>`, `<!--`, `$1`·`$`·`\`, U+2028·U+2029, 160째 자리에 걸친 이모지, 158~161째 자리의 `&`·`<`, 제어 문자.<br>응답을 시험 쪽 jsoup 으로 읽어 확인한다:<br>· `<title>` 이 하나이고 그 텍스트가 원래 값이다(제어 문자만 공백)<br>· 메타 `content` 가 원래 값이다<br>· `script` 는 껍데기에 있던 것 + `application/ld+json` 하나뿐이다. `img` 는 0개다<br>· **JSON-LD 본문 바이트에 `<`·`>`·`&`·U+2028·U+2029 가 하나도 없다.** Jackson 으로 읽으면 이름이 원래 값이다<br>· 설명에 짝 없는 서로게이트가 없다<br>· 껍데기의 메타·제목 밖 바이트가 가져온 껍데기와 같다 | 제목·속성 이스케이프를 하나씩 빼기<br>JSON-LD 다섯 치환을 하나씩 빼기<br>`substring(0, 160)`<br>이스케이프한 뒤에 자르기(`&am` 꼴)<br>끼워 넣기를 `replaceFirst` 로 → `$1`·`\` Red |
| **P4D-4** 주소 | 다음을 보내도 canonical·`og:url`·`og:image`·JSON-LD `url` 이 `site.url` 기준 + DB 경로다: `Host: evil.example`, `X-Forwarded-Host`, `X-Forwarded-Proto: http`, `Forwarded: host=…`.<br>`/%61bout` 은 canonical 이 `/about` 이다.<br>`site-url` 이 `https://u:p@ex.test:8443/x?y#z` 면 기준이 `https://ex.test:8443` 이다.<br>404 몸에 요청 경로가 없다 | 요청 Host·URI 로 주소 만들기<br>`site.url` 전체 쓰기 |
| **P4D-5** 404·경계 | 404 껍데기(`noindex`, 몸이 서로 같다): `/no-such`, `/favicon.ico`, `/a/b/c`, `/board/none`, `/board/x/not-uuid`, cms 의 `/shop/p/x`, 예약어 `/static`.<br>Problem Details 404 는 지금 그대로다: `/api`, `/api/nothing`, `/api/admin/nothing`.<br>200 에 `noindex`: `/login`, `/admin/users`, `/orders/x`, `/exchange/success`.<br>설치 컨텍스트의 `/`·`/a/b` 는 지금처럼 Problem Details 404 다(SecurityDefaultsTest 꼴) | `/api` 가르기 빼기<br>`ObjectProvider` 대신 늘 HTML 404<br>모르는 경로를 200 으로<br>앱 경로 하나 빼기 |
| **P4D-6** 경로표 대조 | 백엔드 시험이 `App.tsx` 의 `<Route path>` 를 모두 읽는다(`:x` → `{x}`, `/*` → `/**`). 각 경로가 PD-4 의 ①이나 ②로 판정되는지 본다(`reservedSlugs.test.ts` 꼴) | 서버 경로표에서 하나 빼기 |
| **P4D-7** 가져오기 | ⓐ 정상이면 200 이다. 가짜 S3 가 받은 경로가 `/assets/t/<jar 판>/index.html` 이다. 처리기에 닿는 `/board/x/<uuid>?u=http://127.0.0.1:<다른 포트>/`·`/about?next=…` 에서도 같다.<br>ⓑ 302 로 다른 루프백 서버를 가리키면 그 서버가 요청을 0번 받고, 결과는 503 이다.<br>ⓒ 몸이 256 KiB + 1 이면 503 이다.<br>ⓓ 머리만 내고 몸을 초당 1바이트로 보내면 4초 안에 503 이다.<br>ⓔ 200 에 `text/plain` 이면 503 이다. 304 에 `Content-Type` 이 없어도 옛 껍데기를 낸다.<br>ⓕ `<title>` 이 둘이거나 `</head>` 가 없으면 503 이다.<br>ⓖ TTL 이 지난 뒤 가짜 S3 가 2초 늦게 답하면, 그 사이 요청은 0.5초 안에 옛 껍데기를 받는다. 재확인은 `If-None-Match` 를 보낸다.<br>ⓗ 가짜 S3 가 500 이면 첫 요청은 503 이다. 5초 안의 다음 요청은 0.2초 안에 503 이고, 가짜 S3 가 받은 요청 수가 늘지 않는다. 옛 값이 있으면 503 대신 옛 껍데기다.<br>ⓘ 미리 가져오기에 가짜 S3 가 1초 늦게 답하는 동안 요청 20개를 보내면, 20개 모두 200 이고 가짜 S3 가 받은 요청은 1개다.<br>ⓙ 기동 검사: 기동이 실패하고 메시지·로그에 값이 없다. 대상은 http 비루프백, userinfo·쿼리·조각, `/` 로 안 끝남, `/assets/` 밖의 경로(`site.url` 과 다른 호스트여도).<br>ⓚ 키가 없으면 WARN 한 줄이고, `/` 는 503 이다.<br>ⓛ 판 `..`·`.` 과 껍데기 판 `<x>` 는 거부한다(PD-7) | `Redirect.NORMAL` → ⓑ<br>`limiting` 빼기 → ⓒ<br>`HttpRequest.timeout` 만 → ⓓ<br>304 에도 형식 검사 → ⓔ<br>재확인을 요청 스레드에서 → ⓖ<br>5초 쉬기 빼기 → ⓗ<br>잠금 빼기 → ⓘ<br>고리 검사를 같은 호스트에만 → ⓙ<br>판 정규식에서 `.` 거부 빼기 → ⓛ |
| **P4D-8** 질의·조회수 | 글 껍데기를 10번 부르고 조회수를 모아 쓴 뒤에도 `view_count` 가 그대로다.<br>질의 수(StorefrontApiTest.java:351-362 의 `reads` 꼴): 내용 있음 2, 내용 없음 1, 홈·앱 경로 1, 형식 틀림·여러 마디 404 는 0 | `views.hit` 부르기<br>404 에서 설정 읽기 |
| **P4D-9** GuardCheck | `/{slug}` 단독은 통과한다.<br>`/{x}/admin/y`·`/**`·`/api/{x}`·`/admi?/x`·`/{*x}`·`/{x:.+}` 는 문제다.<br>`ops` 의 `/shop/p/{slug}` 는 `checkCommerce` 에 걸리지 않는다 | 허용식을 「첫 마디 변수 모두」로 → `/{x}/admin/y` Red<br>허용식을 `^/\{[^}]+\}$` 로 → `/{*x}`·`/{x:.+}` Red |
| **P4D-10** 판 | 헬스 JSON 의 키가 `state` 하나다.<br>A-602 의 `shell.version` 이 손으로 만든 껍데기의 `ondolith-version` 값이다. 못 가져왔으면 `shell` 이 null 이다.<br>`SystemPage` 시험이 두 판을 그린다 | 헬스에 `version` 남기기 |
| **P4D-11** 기존 시험·문서 | 단언을 고치지 않고 녹색이다. 예외는 둘뿐이다: SystemApiTest:52-53(PD-13), `OpenApiFileTest` 의 생성 파일 차이(헬스 `version` 빠짐, A-602 `shell`).<br>껍데기 처리기는 `@Hidden` 이라 `openapi.json` 에 경로가 없다.<br>`npm test && npm run typecheck` 가 녹색이다 | `@Hidden` 빼기 → `openapi.json` 차이 |
| **P4D-12** E2E 한 편 | `e2e/shell.spec.ts`. `page.route` 로 **문서 요청만** jar 에서 받는다. 나머지(자산·API)는 지금처럼 Vite preview 다. jar 의 `shell-url` 은 `stack.ts` 의 가짜 S3(`dist/index.html` 을 낸다)다.<br>· CSP 위반 0건(`stack.ts` 의 수집기)<br>· 첫 응답 `<title>` 이 서버 값이고, 그린 뒤 React 제목이다<br>· 화면이 그려진다(페이지 본문 글자)<br>로컬에서는 돌리지 않는다(사용자 결정). CI 에서 돈다 | 껍데기 체인 지우기 → CSP 위반 |
| **P4D-13** sitemap(4-D2) | P4D-2 의 대상이 모두 없다. 공개 대상은 모두 있다.<br>cms 사이트에는 상점 주소가 없다.<br>주소는 `site.url` 기준이다(Host 를 바꿔도 같다).<br>`read-ip` 한도에 센다.<br>60초 안에 다시 부르면 질의가 없다. 처음 동시 요청 열 개에 만들기는 한 번이다.<br>게시판 상한 500 은 시험용 작은 값으로 본다 | 익명 술어 빼기<br>상한 빼기<br>캐시 잠금 빼기 |
| **P4D-14** robots·설명(4-D2) | robots 의 줄이 PD-17 그대로다. `Sitemap` 은 `site.url` 기준이다.<br>A-201 `description`: 301자와 제어 문자는 422 다. 저장하면 PD-10 의 규칙대로 홈·게시판·`/shop`·카테고리와 자기 값이 빈 내용의 `description` 에 실린다. 앱 경로·404 에는 없다. 이스케이프는 P4D-3 그대로다 | 설명 이스케이프 빼기 |
| **P4D-15** 테마(4-D2) | 공개 경로의 껍데기를 확인한다:<br>· `<html>` 에 `dark`·`data-*` 가 있고 `#theme-boot` 가 하나다<br>· `style=` 속성이 0개다<br>· DB 에 넣은 악성 값(`red;}</style><script>`, 허용 밖 글꼴)은 실리지 않는다<br>`/admin/users` 의 껍데기에는 없다.<br>질의 수는 기본 테마에서 그대로이고, 사용자 정의 테마에서 하나 는다.<br>프런트 jsdom 시험: 첫 테마 전에는 서버 값이 남는다. 테마를 받거나 셸이 사라지면 `#theme-boot` 가 없다 | 허용 목록 빼기<br>`style=` 로 쓰기<br>정리 빼기 |

## 3. 확인한 것과 못 한 것

**확인(2026-12-15)**
- AWS CloudFront 개발자 안내서(context7 `/websites/aws_amazon_amazoncloudfront_developerguide`)
  - failover 는 GET·HEAD·OPTIONS 만 된다. 설정한 상태 코드에서 2차에 같은 요청이 간다. 연결은 기본 3번 × 10초다.
    - `high_availability_origin_failover.html`, `RequestAndResponseBehaviorOriginGroups.html`
  - Lambda@Edge origin-request 는 failover 때 2차 요청에도 한 번 더 불린다. 같은 문서다.
  - origin-request 이벤트에는 `request.origin.s3` 가 있다. `lambda-examples.html` 의 Python 예다.
  - 사용자 정의 오류 페이지는 배포 설정이다. 오류 캐시 최소 TTL 은 기본 10초다. `no-store` 는 404·410·414·501 에만 듣고, 다른 오류 코드는 TTL 동안 캐시한다.
    - `HTTPStatusCodes.html`, `custom-error-pages-expiration.html`
  - 쿠키를 넘기지 않는 동작은 요청의 쿠키와 응답의 `Set-Cookie` 를 지운다. 넘기는 동작은 `Set-Cookie` 를 캐시해 적중마다 보낸다(`Cookies.html`).
  - 응답 헤더 정책의 origin override:
    - 켜면 원본 응답에 같은 헤더가 있어도 정책 값을 쓴다.
    - 끄면 원본 헤더를 쓴다.
    - 원본에 헤더가 없으면 둘 다 정책 값을 더한다.
    - 출처: `understanding-response-headers-policies.html`
  - CloudFront Functions 에는 `updateRequestOrigin`·`createRequestOriginGroup` 이 있고, `cf.fetch` 로 1차를 살펴보는 예제가 있다.
    - `helper-functions-origin-modification.html`, `example_cloudfront_functions_network_call_origin_health_failover_section.html`
- Spring Security 7.0 참조(context7): 다중 `SecurityFilterChain` 은 `securityMatcher`·`@Order` 로 나누고 먼저 맞는 체인이 쓰인다. `RequestAttributeSecurityContextRepository` 는 세션에 두지 않는다.
- JDK 25.0.5 jshell: `HttpClient.newHttpClient()` 의 `followRedirects()` 는 `NEVER`, `proxy()` 는 비어 있다. `BodyHandlers.limiting` 이 있다.
- 이 저장소 코드: 0절 표의 줄 전부. 독립 검토가 인용한 파일:줄을 모두 다시 맞춰 보았다.
- 원문: FR-510·511·718·719, P-901·902, A-211 기본 설명 300자, handler_seo.go 의 상한 500·5,000, robots 줄, `baseURL` 의 Host 대체(받아들이지 않는다)

**확인 못 함(추정·미실행)**
- 원본 연결 실패(연결 거절·시한)에서 2차로 넘어가는지와 걸리는 시간(PD-1·PD-14 가 기댄다).
- OAC 로만 읽는 S3 에서 없는 키가 403 인지 404 인지. 403 으로 추정한다(목록 권한이 없으면).
- 기본 루트 객체가 origin group 의 1차(Spring)에도 `/` 를 `/index.html` 로 바꿔 보내는지. 그래서 PD-1 이 `/index.html` 을 받는다.
- CloudFront Functions 가 뷰어 이벤트에서만 도는지. 그렇게 추정하지만, 그 문장을 보지 못했다.
- `CachingDisabled` 동작에서 오류 캐시가 걸리는지, 걸린다면 failover 와 어떻게 겹치는지.
- `application/ld+json` 데이터 블록이 CSP `script-src` 검사를 받지 않는지. HTML 표준의 데이터 블록 규칙으로 추정한다. P4D-12 가 CI 에서 본다.
- Spring Session 필터가 깨진 `SESSION` 쿠키에 만료 `Set-Cookie` 를 내는지. P4D-1 이 본다.
- `%2F` 가 든 경로를 Tomcat·`StrictHttpFirewall` 이 처리기 앞에서 400 으로 막는지.
- `cf.fetch` 의 정식 제공 여부와 값.
- 카카오·네이버 스크랩봇의 JS 실행 여부. D-2 그대로이고 4-I 의 카카오 디버거 몫이다.
- 실제 CloudFront·S3·Lightsail(U4). 빌드가 판별 경로에 껍데기를 올리는 일(4-G).

## 4. 사용자 확인 전 — 위험

| # | 무엇 | 선택지 | 추천 |
|---|---|---|---|
| **RD-0a** | **U7 — 문서 요청을 누가 받는가. 4-D 전체의 전제다** | (가) 공개 콘텐츠 경로만 Spring, 나머지는 S3<br>(나) 모든 문서를 Spring, 5xx 는 S3 로 failover(PD-1)<br>(다) 로봇에게만 메타 | (나)(주 세션). (가)면 PD-1·4·14 와 RD-1·5·17 이 바뀐다 |
| **RD-0b** | **U12 — 글 본문 링크의 `nofollow`** | (가) 붙이지 않는다(PD-19)<br>(나) 붙인다 | (가)(주 세션) |
| **RD-1** | **장애 때 S3 가 받을 경로.** failover 는 같은 경로를 보낸다. S3 에는 `/board/x/<uuid>` 객체가 없어 방문자가 S3 오류를 본다(추정 — 403) | (가) Lambda@Edge origin-request 가 `origin.s3` 일 때만 경로를 `/index.html` 로 바꾼다. 마지막 마디에 확장자가 있으면 바꾸지 않는다(문서 확인). **NFR-102 통과 기준 「S3 하나 + CloudFront 하나」에 함수 하나를 더하는 개정이 필요하다**. 문서 요청마다 함수가 돈다<br>(나) 바꾸지 않는다. 기본 루트 객체로 `/` 만 대기 화면이 뜨고, 깊은 주소는 재시작 동안 오류다<br>(다) CloudFront Function + `cf.fetch` 로 1차를 살펴 S3 로 보낼 때만 경로를 바꾼다. 요청마다 탐침 비용이 든다<br>(라) CloudFront Function 이 모든 문서 경로를 `/index.html` 로 바꾸고 원래 경로를 헤더로 넘긴다. MVC 경로표와 GuardCheck 밖에 경로 판정이 하나 더 생긴다<br>(마) U7 (가) | (가). 사용자가 NFR-102 개정을 원하지 않으면 (나). 4-D 코드는 어느 쪽이든 같다 |
| **RD-2** | 껍데기 주소의 출처 | (가) `ondolithj.shell-url` + 고리 검사(PD-6). 다른 CDN·S3 직접 주소도 키 앞머리를 `assets/` 로 두어야 한다<br>(나) 키 없이 `site.url` + 고정 `/assets/shell/` + jar 판. 키·검사·고리가 없다. 대신 다른 주소는 쓸 수 없다<br>덧붙임: 판별 경로의 내용은 판마다 바뀌지 않는다. 그래서 ETag 와 60초 TTL 없이 「한 번 가져오면 그 프로세스 동안 쓴다」로 줄일 수 있다. 같은 판 마디에 다시 올리는 운영을 막는 대가가 있다 | (가)(주 세션 R6). (나)가 더 작다는 것은 적어 둔다 |
| **RD-3** | 익명이 못 읽는 것(회원 전용·비밀글)의 문서 상태 | (가) 404. 회원에게도 404 문서이지만 SPA 는 그린다<br>(나) 모든 내용 경로를 200 + noindex. Q2 「404」를 잃는다 | (가) |
| **RD-4** | 껍데기의 CSP 헤더 | (가) 빌드 CSP 전체 + `frame-ancestors`(PD-9). 짝 시험이 하나 는다<br>(나) `frame-ancestors 'none'` 만. 4-E S3 정책과 같다 | (가). 4-F 에서 S3 정책도 같은 값으로 올릴지 함께 본다 |
| **RD-5** | 설치 컨텍스트에 문서가 닿을 때 | (가) 지금처럼 JSON 404. 설치는 CloudFront 를 거치지 않는다(PD-14). **이 선택은 curl 설치(4-E 추천안, 미승인)를 유일한 설치 길로 굳힌다. decisions.md:39(FR-101~110 「프런트가 S3 에 있어야 마법사가 시작된다」)를 고쳐야 한다**<br>(나) 문서 요청에 503 → failover → S3 의 설치 화면. 설치 API 가 밖에서 닿는다 | (가) |
| **RD-6** | SSRF — 내부 주소 | (가) 막지 않는다. 값은 운영자 파일에만 있고, 요청 값이 URL 에 들어가지 않으며, 리다이렉트를 따르지 않는다<br>(나) 사설·링크 로컬(169.254.169.254 등)을 막고, 시험만 여는 빈(`GuardCheck.Allowed` 꼴)을 둔다 | (가). 운영 서버의 `config/` 쓰기 권한을 가진 사람은 이미 jar 도 바꾼다 |
| **RD-7** | 경로표 두 벌(PD-4) | (가) 대조 시험(P4D-6)<br>(나) 경로를 한 파일에 두고 양쪽이 읽는다 | (가) |
| **RD-8** | `site.url` 의 경로·userinfo | (가) 껍데기는 origin 만 쓴다(PD-12)<br>(나) 설정을 읽을 때 거부한다. 기존 설치가 뜨지 않을 수 있다 | (가) |
| **RD-9** | 장애 failover 가 Spring 의 500 버그를 가린다. 오류 캐시(10초)도 걸린다 | 4-E 의 로그 점검(`ERROR`)으로 본다 | 받아들인다 |
| **RD-10** | R14 의 프런트 변경(PD-15) | (가) 4-D2 에서 한다<br>(나) U4 기본값 그대로 | (가) |
| **RD-11** | sitemap 캐시 | (가) 응답 `no-store` + 프로세스 안 60초 + `read-ip`<br>(나) `public, max-age=3600`(원문) | (가) |
| **RD-12** | **판 어긋남(PD-7)**: S3 의 판 마디에 다른 판의 묶음을 올리면 그대로 낸다 | (가) 내고 A-602 에 나란히 보인다<br>(나) 다르면 503 → failover | (가) |
| **RD-13** | **U8 (나)는 승인된 NFR-305 통과 기준을 바꾼다**(PD-13) | (가) 헬스 유지 | (나)(주 세션) |
| **RD-14** | 끝 슬래시(`/about/`)는 Spring 이 404 인데 SPA 는 그린다(추정 — React Router 동작은 보지 않았다) | (가) 받아들인다<br>(나) 끝 슬래시를 떼고 301 | (가) |
| **RD-15** | SPA 안에서 다른 주소로 옮겨도 서버가 넣은 OG·canonical·`noindex` 가 head 에 남는다. 로봇은 주소마다 새로 받으므로 영향이 없다(추정) | (가) 그대로<br>(나) 프런트가 첫 이동 때 지운다 | (가) |
| **RD-16** | 껍데기에 IP 한도가 없다. 문서 요청마다 질의가 둘까지다 | (가) 단건 API 와 같이 둔다<br>(나) `read-ip` 에 센다. 크롤러가 분당 120 을 넘으면 429 문서가 된다 | (가). WAF(4-F)가 잇는다 |
| **RD-17** | **원본 확인 403 이 사이트 전체를 깬다.**<br>비밀 값을 바꾸는 동안(RA-3, deploy.md:141)이나 HTML 원본 항목에 `X-Origin-Verify` 를 빠뜨리면, 지금은 `/api` 만 403 이다. (나)에서는 **모든 문서 요청이 JSON 403** 이 된다. 403 은 failover 코드가 아니다.<br>껍데기 체인은 `permitAll` 이고 CSRF 가 꺼져 있다. 그래서 문서 GET 의 403 은 `OriginCheck` 에서만 나온다 | (가) 403 도 failover 코드에 넣는다. 화면은 S3 의 SPA 로 뜨지만, 헤더를 빠뜨린 설정 실수가 「메타만 조용히 사라짐」으로 가려진다<br>(나) 받아들이고, 4-E·4-F 의 비밀 바꾸기 절차에 「원본 둘을 함께」를 적는다 | (나). 설정 실수가 크게 보여야 고친다 |

**한계**(받아들이는 것)
- S3 를 뺏기면 껍데기도, 자산도, failover 쪽도 모두 그쪽 것이다.
- PD-9 의 CSP 는 스크립트만 막는다. 잘못 적은 주소의 껍데기가 `<meta http-equiv=refresh>`·가짜 폼(`form-action 'self'` 라 우리 출처로만 보낸다)·인라인 스타일을 우리 출처로 낼 수 있다. 고리 검사(PD-6)와 https 강제가 1차 방어다.
- canonical 에 쿼리가 없다. 목록 2쪽 이후도 1쪽을 가리킨다.
- `/shop` 아래의 앱 경로(장바구니·주문)는 cms 에서도 200 + noindex 다. 화면은 NotFound 를 그린다.
- 설명은 160 코드 포인트에서 자른다. 낱말 경계를 보지 않는다.
- 처리기 앞에서 막히는 요청(예: Tomcat·`StrictHttpFirewall` 의 400)은 failover 없이 그대로 보인다. 400 은 failover 코드가 아니다.
- 404 문서의 제목은 고정 문구다. 사이트 이름을 싣지 않는다(질의를 하지 않으려고).
