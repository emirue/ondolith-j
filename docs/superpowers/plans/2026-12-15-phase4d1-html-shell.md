# Phase 4-D1 공개 HTML 껍데기 구현 계획

**목표**: 스펙 `docs/superpowers/specs/2026-12-15-phase4d-html-shell-design.md` 의 4-D1(PD-1~14·19, P4D-1~12)을 만든다.
- RD-n 은 추천안이고 「사용자 확인 전」이다. RD-0a(U7 (나))가 답을 받기 전이면 Task 1 을 시작하지 않는다.
- 4-D2(sitemap·robots·기본 설명·R14)는 이 계획에 없다.

**범위**
- 바꾸는 것: 서버 코드와 시험, `SystemPage.tsx` 한 칸, `e2e/stack.ts` 와 E2E 한 편, 생성 파일(`openapi.json`·`schema.d.ts`), decisions.md·deploy.md 의 판 줄
- 바꾸지 않는 것: 마이그레이션, 의존성, `.github/`, 빌드 설정, CloudFront 문서(4-F)

## 전역 제약

- 4-B 계획의 전역 제약을 이어받는다.
  - `rm` 금지. 변이는 `cp` → `-Dtest` 로 Red → `cp` 로 복원 → `cmp` 0.
  - 명령: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test -Dtest='<클래스,…>'`. 무거운 일은 한 번에 하나다.
  - 커밋 전 `git add` 한 뒤 `bash scripts/check-public.sh $(git diff --cached --name-only)` 가 exit 0 이다.
  - push 하지 않는다. 트레일러는 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- E2E 는 로컬에서 돌리지 않는다(사용자 결정). `npm run typecheck` 만 돌리고 「미실행 — CI 에서 돈다」로 적는다.
- 가짜 S3 는 시험 안의 `com.sun.net.httpserver.HttpServer`(127.0.0.1, 포트 0)다. 받은 요청(경로·`If-None-Match`·시각)을 적고, 시험이 지연·상태 코드·몸을 정한다.
- 스펙의 변이가 Red 가 되지 않으면 단언은 회귀 지킴으로 남기고, 그 단언이 잡아야 할 결함을 직접 넣는 변이로 바꿔 Red 를 확인한다(스펙 2절 머리). 사실과 까닭을 결과 문서에 적는다. 단언을 느슨하게 해서 녹색을 만들지 않는다.

## 파일

| 파일 | 할 일 |
|---|---|
| `auth/GuardCheck.java` | 허용식 `^/\{[A-Za-z][A-Za-z0-9]*\}$`, `ponytail:`(:181) 지우기 |
| `ops/ShellSource.java`(새) | 주소 검사, 가져오기, 위치 셋, 60초 재확인(뒤에서 하나), 5초 쉬기, 미리 가져오기, 판 정규식 |
| `ops/ShellSecurity.java`(새) | `@Order` 앞선 체인, `SHELL_CSP` 상수 |
| `ops/ShellController.java`(새) | `@PublicApi`·`@Hidden` 처리기, 경로표, 질의, 메타·JSON-LD, `notFound()` 404 껍데기 |
| `shared/ApiErrors.java` | `handleNoResourceFoundException`: `/api` 면 지금 그대로, 아니면 `ObjectProvider<ShellController>` 가 있을 때 `notFound()` |
| `shared/HealthController.java`·`admin/SystemController.java` | 헬스 `{state}`, A-602 `shell` |
| `src/main/resources/application.properties` | `ondolithj.shell-url=` 와 까닭 주석 |
| 시험 | `auth/GuardCheckTest`, `ops/ShellSourceTest`(새), `ops/ShellApiTest`(새), `admin/SystemApiTest`, `OpenApiFileTest` |
| 프런트 | `features/admin/SystemPage.tsx`·시험, `e2e/stack.ts`, `e2e/shell.spec.ts`(새), 생성 파일 |
| 문서 | decisions.md D-3 NFR-305 줄과 결과 절, deploy.md:343, 개요 4-D 결과 한 줄 |

## Task 1 — GuardCheck 좁히기(P4D-9, PD-5)

1. `GuardCheckTest`
   - `/{slug}` 단독 처리기가 통과한다.
   - `/{x}/admin/y`·`/**`·`/api/{x}`·`/admi?/x`·`/{*x}`·`/{x:.+}` 는 문제다.
   - `ops` 의 `/shop/p/{slug}` 가 `checkCommerce` 에 걸리지 않는다.
   - Red: `/{slug}` 가 지금 거부된다.
2. 허용식 한 줄. Green.
3. 변이 둘: 허용식을 「첫 마디 변수 모두」로 → `/{x}/admin/y` Red, `^/\{[^}]+\}$` 로 → `/{*x}`·`/{x:.+}` Red.

## Task 2 — 껍데기 가져오기(P4D-7, PD-6·7·8 검사)

1. `ShellSourceTest`. Spring 없이 가짜 S3 로 ⓐ~ⓛ 을 쓴다.
   - ⓐ 받은 경로가 `/assets/t/<판>/index.html` 이다.
   - ⓑ 302 → 0번·실패. ⓒ 256 KiB + 1. ⓓ 초당 1바이트 → 4초 안에 실패. ⓔ 200 `text/plain` 실패, `Content-Type` 없는 304 는 옛 값.
   - ⓕ `<title>` 둘·`</head>` 없음.
   - ⓖ TTL 을 짧게 주고, 가짜 S3 2초 지연 동안 `current()` 가 0.5초 안에 옛 값을 돌려준다. `If-None-Match` 를 보낸다.
   - ⓗ 500 뒤 5초 안의 호출은 0.2초 안에 실패하고, S3 요청 수가 늘지 않는다.
   - ⓘ 첫 가져오기 1초 지연 중 스레드 20개 → 모두 같은 껍데기, S3 요청 1.
   - ⓙ 주소 검사 함수: http 비루프백·userinfo·쿼리·조각·끝 `/` 없음·`/assets/` 밖(다른 호스트 포함)은 오류이고, 메시지에 값이 없다.
   - ⓛ 판 `.`·`..`·`<x>` 거부. 껍데기 판 `<meta>` 를 읽는다.
   - 위치 셋으로 이어 붙인 결과가, 같은 자리에 손으로 넣은 문자열과 같다.
   - TTL·쉬기 시간은 생성자 인자로 준다. 먼저 빈 `ShellSource`(생성자, `current()` 는 늘 비어 있음, 주소 검사는 늘 통과)를 넣어 컴파일되게 한다. Red: ⓐ~ⓛ 의 단언.
2. `ShellSource` 구현. 꼴은 `TossGateway.call`(:309-317)이다. 재확인은 `CompletableFuture` 하나를 뒤에서 돌리고, 요청 쪽은 옛 값이 있으면 기다리지 않는다. Green.
3. 변이(스펙 P4D-7 의 오른쪽 칸 아홉): `Redirect.NORMAL`, `limiting` 빼기, `HttpRequest.timeout` 만, 304 형식 검사, 재확인을 요청 스레드에서, 5초 쉬기 빼기, 잠금 빼기, 고리 검사를 같은 호스트에만, 판 `.` 거부 빼기 → 각각 해당 칸 Red.

## Task 3 — 체인·경로표·404(P4D-1·5·6, PD-2·4·9)

1. **먼저 변이 하나를 돌려 본다(스펙 P4D-1 의 불확실 칸).**
   - 세션 행·`last_access_time` 단언만 쓰고, 체인의 저장소를 기존 것으로 둔 변이를 돌린다.
   - Red 가 아니면(`permitAll` 이라 세션을 읽지 않는 것으로 추정), 단언은 회귀 지킴으로 남긴다. 대신 「처리기에서 `request.getSession()` 부르기」 변이로 단언이 세션 접근을 잡는지 Red 로 확인한다. 이 사실을 결과에 적는다.
2. `ShellApiTest`. `AuthFixture.startWith` 와 `--ondolithj.shell-url=http://127.0.0.1:<가짜 S3>/assets/t/` 로 띄운다. 이 단계에서는 내용 질의 없이 앱 경로·404 만 쓴다.
   - P4D-1 전부
     - CSP 는 `src/front/vite.config.ts` 의 `const CSP =` 따옴표 조각을 이어 붙인 값 + `; frame-ancestors 'none'` 이다.
     - 깨진·만료된 `SESSION` 쿠키에도 `Set-Cookie` 가 없다.
   - P4D-5 전부: 설치 컨텍스트 칸은 `SecurityDefaultsTest` 꼴로 따로 띄운다.
   - P4D-6: `src/front/src/app/App.tsx` 의 `path="…"` 를 모두 읽어 서버 경로표 판정과 대조한다.
   - ⓚ: 키 없이 띄우면 WARN 한 줄이고 `/` 503 이다.
   - ⓙ: 나쁜 주소로 띄우면 기동이 실패하고, 예외 사슬·로그에 값이 없다.
   - Red: CSP 가 `default-src 'none'`, `XSRF-TOKEN` 쿠키, `/a/b` 가 Problem Details.
3. `ShellSecurity`·`ShellController`(앱 경로·404·`notFound()`)·`ApiErrors`·설정 한 줄. Green.
   - 다시 돌린다: `SecurityDefaultsTest`·`OriginCheckTest`·`GuardCheckTest`·`PostsApiTest`(쿠키 단언 :570-585)
4. 변이 → Red:
   - 체인 지우기 → CSP
   - CSRF 켜기 → `Set-Cookie`
   - `/api` 가르기 빼기 → P4D-5
   - `ObjectProvider` 대신 늘 HTML 404 → 설치 컨텍스트 칸
   - 앱 경로 하나 빼기 → P4D-6

## Task 4 — 내용 메타·공개 판정·이스케이프(P4D-2·3·4·8, PD-3·10~12)

1. `ShellApiTest` 에 더한다. 고정 자료는 SQL 로 넣는다(초안 페이지, 숨긴 글, 비밀글, 회원 전용 게시판, 미노출 상품, 판매 중지 조합만 있는 상품, shop 과 cms 둘).
   - P4D-2:
     - 대상마다 「없던 슬러그·UUID」와 바이트 비교한다. 익명과 관리자 세션 둘 다 본다.
     - 같은 대상의 익명 API 와 대조한다: 상태, 제목·설명·최저가·재고 상태.
     - 리플렉션 단언: 처리기 매개변수에 금지 타입이 없다.
   - P4D-3:
     - 스펙의 입력 전부(`$1`·`$`·`\` 포함)를 넣는다.
     - jsoup 으로 읽는다. JSON-LD 바이트에 다섯 글자가 없다.
     - 메타·제목 밖 바이트가 가져온 껍데기와 같다.
   - P4D-4: Host·`X-Forwarded-*`·`Forwarded`, `/%61bout`, userinfo·경로가 든 `site-url` 로 따로 띄운 컨텍스트.
   - P4D-8:
     - 질의 수는 `StorefrontApiTest.java:351-362` 의 `reads` 꼴이다. 내용 있음 2, 없음 1, 홈·앱 경로 1, 형식 틀림·여러 마디 0.
     - `view_count` 시험은 API 를 부르지 않는다. API 의 단건 조회는 조회수를 센다.
   - Red: 제목·메타가 없다, 비공개 대상이 200 이다.
2. 구현한다.
   - 경로 변수는 모두 `String` 으로 받고 형식(Slug·UUID)은 직접 본다. `UUID` 타입이면 `/board/x/not-uuid` 가 `ApiErrors.handleTypeMismatch`(:57-62)의 JSON 404 가 된다. 게시판·글은 `BoardAccess` 상수를 `binds(null, …)` 로 쓴다.
   - 페이지·상품·조합 술어와 최저가·품절 식은 복사한다. 그 자리에 「`StorefrontController` CARDS 와 같은 글자 — P4D-2 가 대조한다」 주석을 단다.
   - 제목·속성은 `HtmlUtils.htmlEscape`, JSON-LD 는 `JsonMapper` 출력 뒤 다섯 치환이다.
   - 자르기(코드 포인트)를 이스케이프보다 먼저 한다.
   - 끼워 넣기는 위치 셋으로만 한다.
   - Green.
3. 변이 → Red:
   - `status = 'published'` 빼기, `postVisible` 대신 `status` 만, 상품 `is_visible` 빼기, 최저가 식의 조합 `is_visible` 빼기
   - 처리기에 `Actor` 매개변수 + `binds(actor)` → 리플렉션
   - 제목·속성 이스케이프를 하나씩 빼기, JSON-LD 치환 다섯을 하나씩 빼기
   - `substring(0, 160)`, 이스케이프 뒤 자르기
   - `replaceFirst` 끼워 넣기 → `$1`·`\`
   - 요청 Host 로 주소 만들기, `views.hit` 부르기, 404 에서 설정 읽기

## Task 5 — 판 보고와 문서 생성 파일(P4D-10·11, PD-13)

1. 시험을 고친다. `SystemApiTest:52-53` 은 헬스 판 대신 `shell` 칸을 본다(가짜 S3 의 판 `<meta>`, 못 가져왔으면 null). `HealthControllerTest` 에 헬스 키가 `state` 하나라는 단언, `SystemPage` 시험에 두 판. Red: `version` 키가 있다, `shell` 칸이 없다.
2. `HealthController`·`SystemController`·`SystemPage.tsx`. Green.
   - `OpenApiFileTest` 를 돌려 `openapi.json` 을 다시 쓴다. 껍데기 경로가 없어야 한다(`@Hidden`).
   - `src/front` 에서 `npm run gen:api`·`npm run typecheck`·`npm test` 를 돌린다.
3. 변이: 헬스에 `version` 남기기 → Red, `@Hidden` 빼기 → `openapi.json` 차이.
4. 문서: decisions.md D-3 의 NFR-305 통과 기준에 「4-D1 개정 — 사용자 확인 전」 표시와 새 문장, deploy.md:343 의 헬스 응답 꼴.

## Task 6 — E2E 한 편(P4D-12, 로컬 미실행)

1. `e2e/stack.ts`: 루프백 가짜 S3 가 `GET /assets/shell/<무엇이든>/index.html` 에 그때 읽은 `dist/index.html` 을 낸다. jar 인자에 `--ondolithj.shell-url=http://127.0.0.1:<그 포트>/assets/shell/` 를 더한다. 다른 spec 의 문서는 여전히 Vite preview 가 낸다.
2. `e2e/shell.spec.ts`: 발행 페이지 하나를 SQL 로 넣는다.
   - `page.route` 가 `resourceType() === "document"` 만 jar(`http://127.0.0.1:8080` + 같은 경로)에서 `route.fetch` 로 받아 `route.fulfill` 한다.
   - 단언: CSP 위반 0건(stack 의 수집기), 받은 문서의 `<title>` 이 서버 값, 그린 뒤 React 제목과 본문 글자.
3. 변이: 껍데기 체인 지우기 → CSP 위반 Red(CI 에서만 확인된다). 로컬은 `npm run typecheck` 만 돌리고, 결과 문서에 「E2E 미실행 — CI」를 적는다.

## Task 7 — 마무리

1. 한 번에 하나씩 돌린다: 백엔드 전체(`nice -n 19 mise exec -- ./mvnw -q -B test`), 셸 시험(`for t in tests/*.test.sh; do bash "$t" || exit 1; done`), `src/front` 의 `npm test && npm run typecheck`.
2. decisions.md 끝에 「Phase 4-D1 구현 결과」를 쓴다.
   - 「사용자 확인 항목」: RD-0a·0b·1·5·13·17 과 그 밖의 RD
   - 「미실행」: E2E(CI), 실제 CloudFront·S3, 3절의 확인 못 함
   - Task 3 의 세션 변이 결과
3. 개요 4-D 절에 결과 한 줄을 쓴다.

## 커밋

스펙·계획 → Task 1 → Task 2 → Task 3 → Task 4 → Task 5(생성 파일 포함) → Task 6 → 결과 문서. 메시지에 Red·Green 명령과 숫자를 적는다.
