# Phase 4-D2a sitemap·robots·기본 설명 구현 계획

**목표**: 스펙 `docs/superpowers/specs/2026-12-15-phase4d-html-shell-design.md` 의 PD-16·17·18, P4D-13·14 를 만든다. R14 테마(PD-15, P4D-15)는 4-D2b 로 따로 한다.

**범위**
- 바꾸는 것: 새 처리기 `ops/SitemapController.java`(sitemap·robots), `admin/SettingsController.java`·`ops/SiteController.java`(설명 칸), 설정 화면과 그 시험, 생성 파일(`openapi.json`·`schema.d.ts`), 결과 문서
- 쓰는 것(새로 만들지 않는다): 껍데기 체인(`ShellSecurity`), 게시판 술어(`BoardAccess`), 주소 기준(`MailLinks.link`), 한도(`RateLimiter`·`ClientIp.key`), 설명 규칙(`SiteName.optionalError`), 껍데기 설명 대체(`ShellController.content`)
- 바꾸지 않는 것: 마이그레이션, 의존성, `pom.xml`·`vite.config.ts`, `.github/`, `ShellController`

## 전역 제약

- 4-D1 계획의 전역 제약을 따른다. `rm` 금지. 변이는 `cp` → `-Dtest` 로 Red → `cp` 로 복원 → `cmp`.
- 명령: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test -Dtest='<클래스,…>'`, 프런트 `cd src/front && nice -n 19 npx vitest run <경로>`. 무거운 일은 한 번에 하나다.
- 커밋 전 `bash scripts/check-public.sh $(git diff --cached --name-only)` exit 0. push 하지 않는다.
- 새 처리기는 `ShellController` 에 넣지 않는다. 한도에 `HttpServletRequest` 가 필요해 P4D-2 리플렉션 단언과 부딪히고, 껍데기(`ShellSource`)가 꺼져도 200 이어야 한다.
- 목록을 늘리는 기존 시험(단언을 약하게 하지 않는다): `BoardReadMatrixTest` 의 `PATHS`·`BoardAccess_를_쓰는_…` 목록, `SiteThemeApiTest`·`OpenApiFileTest` 의 `Site` 칸 목록.
- E2E 는 쓰지 않는다(「E2E 미작성」). 단위·통합 시험으로 본다.

## Task 1 — robots.txt 와 처리기 뼈대(P4D-14 앞, PD-17)

- 시험 `ShellApiTest.P4D_14_robots_는_PD_17_줄_그대로이고_Sitemap_은_site_url_기준이다`
  - shop 에 `Host`·`X-Forwarded-*`·`Forwarded` 를 바꿔 보내도 몸이 `User-agent: *` / `Disallow: /admin/` / `Disallow: /me` / `Disallow: /search` / `Sitemap: https://ex.test:8443/sitemap.xml` 다섯 줄 그대로다. cms 는 `http://site.ondolith.test/sitemap.xml`.
  - `text/plain;charset=UTF-8`, `Cache-Control` 에 `no-store`, `Set-Cookie` 없음.
  - Red: 지금은 404 껍데기다.
- 파일: `ops/SitemapController.java`(새, `@Hidden`·`@PublicApi`)
- 변이: `Disallow: /search` 줄 빼기 → Red.
- 검증: `-Dtest='ShellApiTest,ReservedSlugsTest,GuardCheckTest,OpenApiFileTest'`

## Task 2 — sitemap 내용(P4D-13: 공개 판정·주소·cms·상한)

- 시험(`ShellApiTest`)
  - `P4D_13_sitemap_은_같은_대상의_익명_API_가_200_일_때만_담는다`: P4D-2 의 대상 쌍과 `/`·`/board/b-pub2` 에서 「`<loc>` 에 있다 ⇔ 익명 API 200」. 담긴 주소마다 껍데기 GET 이 200 이다. cms 는 `/shop` 으로 시작하는 주소가 없다. `application/xml`, `no-store`, `Set-Cookie` 없음. JDK DOM 파서(이름공간 sitemaps.org)로 읽힌다.
  - `P4D_13_주소는_site_url_기준이고_요청_머리를_읽지_않는다`: shop 의 그 메서드 첫 요청이 evil 머리다. 모든 `<loc>` 이 `https://ex.test:8443/` 로 시작하고 몸에 `evil.example`·`u:p`·`/x?y` 가 없다. `/shop`·`/shop/c/c-one` 이 있다.
  - `P4D_13_게시판_상한과_상품_상한과_전체_상한`: 직접 만든 인스턴스(게시판 2·상품 1·전체 3). `b-pub` 글은 가장 새로운 둘(`counted`·`emoji`)뿐이고, 상품은 가장 새 노출 상품(`pr-evil`) 하나, 전체 상한이면 `<loc>` 셋이다.
  - Red: 지금은 404 껍데기다.
- 파일: `ops/SitemapController.java`, `board/BoardReadMatrixTest.java`(목록 더하기)
- 변이: `postVisible` 대신 `p.status = 'published'` 만 → 비밀글 Red. 게시판 `LIMIT` 빼기 → 상한 Red.
- 검증: `-Dtest='ShellApiTest,BoardReadMatrixTest'`

## Task 3 — 캐시와 read-ip(P4D-13: 60초·한 번에 하나·한도)

- 시험
  - `ShellApiTest.P4D_13_처음_동시_열_개에_만들기는_한_번이고_60초_안에는_질의가_없다`: 새 인스턴스. 시험 연결이 `LOCK TABLE pages IN ACCESS EXCLUSIVE MODE` 를 쥔 동안 스레드 열이 `bytes()` 를 부르고, 풀면 sitemap 페이지 질의 calls 가 1 이고 바이트가 모두 같다. 다시 부르면 calls 가 늘지 않는다. TTL 0 인스턴스는 부를 때마다 는다.
  - `IpLimitTest.P4D_13_sitemap_은_read_ip_키에_센다`(한도 3): 같은 방문자의 검색 셋 뒤 sitemap 은 429, 새 방문자의 sitemap 넷째가 429(캐시 적중도 센다), 다른 방문자는 200.
  - Red: 캐시가 없으면 calls 가 요청 수만큼, 한도를 세지 않으면 200.
- 파일: `ops/SitemapController.java`, `board/IpLimitTest.java`
- 변이: 잠금 빼기 → calls Red. 한도 세기 빼기 → 429 Red.
- 검증: `-Dtest='ShellApiTest,IpLimitTest'`

## Task 4 — A-201 기본 설명(P4D-14 뒤, PD-18)

- 시험
  - `SettingsApiTest.P4D_14_기본_설명은_300자까지이고_301자와_제어_문자는_422_이며_api_site_에_나온다`: 301자·`a\u0000b`·`a\nb` 는 422(`errors.description`)이고 값이 그대로다. 300자는 204 이고 `/api/site` 의 `description` 이다. 빠지면 그대로, `""` 면 지움.
  - `ShellApiTest.P4D_14_저장한_기본_설명이_홈_게시판_shop_카테고리와_빈_내용에_실리고_앱_경로와_404_에는_없다`: 설정 API 로 공격 글자(제어 문자 뺀 `ATTACK`)를 저장한다. `/`·`/board/b-pub`·본문이 빈 페이지, shop 의 `/shop`·`/shop/c/c-one`·설명이 빈 상품에서 `description`·`og:description` 이 원래 값이고 `img` 가 없다. `/login`·404 에는 없다. 끝에 키를 지운다.
  - `SettingsPage.test.tsx`: 처음 값은 `/api/site` 의 `description`. 바꾸면 본문에 싣고, 그대로면 싣지 않는다(기존 `toEqual` 둘 그대로). 422 `errors.description` 은 칸 옆이다.
  - Red: 지금은 칸을 무시하고 204 다. 화면에 칸이 없다.
- 파일: `admin/SettingsController.java`, `ops/SiteController.java`, `SiteThemeApiTest`·`OpenApiFileTest`(칸 목록), `features/admin/SettingsPage.tsx`·시험, 생성 파일(`-Dtest=OpenApiFileTest` → `npm run gen:api`)
- 변이: `ShellController.meta` 의 이스케이프 빼기 → P4D-14 Red. 설정 저장에서 설명 빼기 → Red.
- 검증: `-Dtest='SettingsApiTest,ShellApiTest,SiteThemeApiTest,OpenApiFileTest'`, `npx vitest run src/features/admin/SettingsPage.test.tsx`, `npm run typecheck`

## 끝

- 전체: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test`, `cd src/front && nice -n 19 npm test && npm run typecheck`, `for t in tests/*.test.sh; do bash "$t" || exit 1; done`
- 결과: decisions.md 끝 「Phase 4-D2a 구현 결과」(사용자 확인 항목·미실행), 개요 4-D 절 결과 한 줄.
