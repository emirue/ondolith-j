# Phase 1-C4 메뉴·공개 셸 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 운영자(`menu.manage`)가 `/admin/menus` 에서 메뉴 항목(제목·링크·상위 메뉴·순서)을 하나씩 더하고 고치고 지운다. 항목은 모두 합쳐 100개까지다. 모든 공개 화면의 머리글에 그 트리가 보이고, 바닥글에 사이트 이름 한 줄이 있다. 허용 꼴이 아닌 링크는 저장되지 않고, 저장된 값이 규칙을 벗어나면 글자로만 그려진다. 순환과 10단계 초과는 동시에 고쳐도 생기지 않는다. `/login` 을 lazy 로 떼어 공개 chunk 가 500 kB 경고를 넘지 않게 한다.

**Architecture:**
- 서버는 V7 `menus` 표와 처리기 둘이다. 관리 `admin/MenusController`(A-204 넷, 전역 advisory 잠금 아래 순환·깊이·서브트리 높이·100개 상한 검사)와 공개 `ops/MenuController`(`GET /api/menus`, 한 질의로 읽고 메모리에서 깊이 10 까지 조립, 내보낼 때 `LinkCheck` 를 다시 건다)로 나눈다. `PagesController`·`PageController` 와 같은 나눔이다.
- 프런트는 공개 라우트를 경로 없는 레이아웃 `features/site/PublicShell`(머리글·`SiteMenu`·바닥글) 아래로 모은다. 관리자 트리는 그 밖에 둔다. A-204 화면은 `features/admin/MenusPage` 하나다.
- 묶음 크기는 `/login` lazy + zod 설정을 core 함수로 바꾸는 것까지 하고, 빌드의 500 kB 경고 유무로 다음 단계를 가른다.

**Tech Stack:** Spring Boot 4.1.2, Java 25, PostgreSQL 18, React 19.3.1, React Router 8.5.1, TanStack Query 5.107.1, react-hook-form 7.92.0, zod 4.6.7, Vite 8.3.8, Vitest(jsdom), Playwright(빌드 산출물 + CSP). 판은 스펙 1절 그대로이고 **새 의존성은 없다.**

**Spec:** `docs/superpowers/specs/2026-11-25-phase1c4-menus-design.md` — **18절 결정 셋(역할 에이전트 결정 — 사용자 확인 전)이 다른 절보다 우선한다.** 표(6.2 벡터 대조, 11절, 14절 D86)는 베끼지 않고 절 번호로 가리킨다.

**시작 조건 — 1-C3 머지 뒤에 시작한다.** 1-C3(`feat/phase1c3-media`, 미머지)이 V6 `media` 를 쓴다. 그래서 1-C4 는 **V7** 이다. 1-C3 이 main 에 머지된 뒤, 이 브랜치(`feat/phase1c4-menus`)를 main 에 맞춰(**merge**, rebase 아님) 시작한다. 1-C3 이 바꾸는 파일(`MigrationTest`·`OpenApiFileTest`·`ReauthTargetsTest`·`AuthFixture`·`TestHttp`·`openapi.json`·`schema.d.ts`)은 이 계획에 줄 번호를 적지 않았다. 머지한 트리에서 구현 때 확인한다.

## Global Constraints

이어받는 것(1-C2 계획 그대로):
- 저장소는 PUBLIC 이다. 실제 메일·홈 경로·비밀을 쓰지 않는다. 시험 값은 누가 봐도 가짜로 쓴다(`*@ondolith.test`, `…-pass-…`, `evil.example`, `U` = `00000000-0000-4000-8000-000000000001`).
- TDD. 실패를 눈으로 본 뒤 구현한다. 단언 완화·skip 은 금지다. 처음부터 통과하는 시험은 구현을 잠시 되돌리거나 망가뜨려(변이) Red 를 한 번 보고 되돌린다.
- 무거운 작업(빌드·Testcontainers·브라우저)은 한 번에 하나만, `nice -n 19` 로 돌린다. Java 명령은 `mise x --` 로 부른다.
- 시험 명령
  - 백엔드 한 클래스: `cd src/back && nice -n 19 mise x -- ./mvnw -q -B test -Dtest=<클래스>`
  - 프런트: `cd src/front && npx vitest run <경로>`, 타입: `npm run typecheck`
  - E2E 한 파일: `cd src/front && nice -n 19 npx playwright test e2e/<파일> -g "<이름>"`
  - 전체: `nice -n 19 mise run test`, `mise run e2e`
  - 셸: `for t in tests/*.test.sh; do bash "$t" || exit 1; done`
- 시험 HTTP 는 `127.0.0.1` 로 보낸다. 마이그레이션은 앞으로만 간다 — 새 파일은 `V7__menus.sql` 하나다.
- 오류는 Problem Details, JSON 은 snake_case 다. 422 는 최상위 `errors{칸: 메시지}` 이고, 404 의 `detail` 은 코드 상수다.
- `operation_logs` 는 시험도 비울 수 없다. 행 단언은 시험마다 새 계정으로, 증분으로 한다. 기록기를 부르는 처리기에 `@Transactional` 을 달지 않는다 — 트랜잭션은 `TransactionTemplate`(`LastAdmin` 꼴), 기록은 커밋 뒤.
- 정규식은 전체 일치다. Java 는 `matches()`, TS 는 `^…$` 에 `m` 플래그를 쓰지 않는다.
- **API 모양을 바꾸는 커밋(Task 2·4)은 같은 커밋에서** `OpenApiFileTest` 를 고치고 `src/front/openapi.json`·`src/front/src/shared/api/schema.d.ts` 를 다시 만든다(`OpenApiFileTest` 실행 → `cd src/front && npm run gen:api`). 확인: 지금 `openapi.json` 은 권한 키(`can`)를 열거하지 않는다 — Task 1 은 API 모양을 바꾸지 않는다.
- 메모리 측정은 1-C4 머지 뒤 따로 한다(스펙 0절). 이 계획의 Task 가 아니다.
- 빌드 출력·grep 결과 같은 작업 파일은 저장소 밖 스크래치 폴더에 두고 끝나면 지운다.

1-C4 에서 정한 것(스펙 그대로):
- 새 의존성 없음(서버·프런트). 펼침·드롭다운 부품을 넣지 않는다. `chunkSizeWarningLimit`·`manualChunks` 를 쓰지 않는다.
- 메뉴 제목은 **React 텍스트 노드로만** 그린다. `dangerouslySetInnerHTML` 은 `RichHtml` 1회 그대로, `href={` 는 `SiteMenu.tsx` 1회만(스펙 6.4). `target`·`rel` 을 쓰지 않는다.
- 공개 응답은 `Actor`·세션·요청 객체를 받지 않는다. 캐시 예외를 두지 않는다(사용자 답 Q22, `no-store`).
- 상수: 깊이 10(뿌리 = 1단계), 메뉴 전체 100개(추가만, `>= 100`), 제목 1~50자, 링크 1~500자.
- 고정 문구
  - API: `errors.url` 「필수입니다」·「사용할 수 없는 링크입니다」, 404 「메뉴를 찾을 수 없습니다」, `errors.parent_id` 「없는 상위 메뉴입니다」·「자기 자신이나 하위 메뉴를 상위 메뉴로 지정할 수 없습니다」·「메뉴는 10단계까지 둘 수 있습니다」, `errors.title` 「메뉴는 100개까지 둘 수 있습니다」, `errors.sort_order` 「정수로 입력하세요」(Jackson 이 자를 때만, 스펙 5.2)
  - 머리글: `nav` 이름 「사이트 메뉴」
  - A-204: 관리자 메뉴 「메뉴」(「페이지」 뒤), h2 「메뉴」, 상위 메뉴 첫 항목 「없음(맨 위)」, 깊이 앞붙임 「— 」, 링크 칸 설명 「/about 처럼 / 로 시작하는 주소나 https:// 주소」, 단추 「추가」·「저장」·「취소」·「고치기」·「삭제」, 삭제 설명 「‹제목›을 지웁니다」 + 「하위 메뉴 n개도 함께 지워집니다」, 알림 「메뉴를 추가했습니다」·「메뉴를 저장했습니다」·「메뉴를 지웠습니다」
  - 작업 로그 이름표: 「메뉴 추가」·「메뉴 수정」·「메뉴 삭제」
  - 대체 화면: 「{name} 화면을 불러오지 못했습니다. 새로 고침하세요」 — name 은 「관리자」·「설치」·「로그인」

## 스펙과 다르게(또는 스펙이 침묵해서) 정한 것

1. **Task 2 는 잠금·순환·깊이 검사 없이 쓰고, Task 3 이 더한다.** 4.4 동시 시험이 「검사는 있고 잠금만 없는 코드에서 순환」으로 옳은 이유의 Red 를 보게 하려는 것이다(Task 3 Step 3·4). Task 2 와 3 사이에는 자기 부모 지정이 DB CHECK 로 500 이 된다(Task 3 이 422 로 바꾼다). 커밋 사이의 상태라 받아들인다.
2. **A-204 폼의 react-hook-form 칸 이름은 API 키 그대로(`title`·`url`·`parent_id`·`sort_order`)다.** 서버 422 의 `errors` 키를 바꾸지 않고 `form.setFocus(키)` 에 넘긴다. 칸 이름이 어긋나 초점이 사라지는 것을 막는다(Review Focus 1).
3. **화면의 순서 칸 문구는 서버와 같은 「정수로 입력하세요」다.** 스펙 7.4 는 「순서는 정수만」만 적었다.
4. **고치는 중인 항목이나 그 조상을 지우면 폼을 「추가」 상태로 되돌린다.** 스펙이 침묵한다(Review Focus 2).
5. **트리 펼침 함수는 `MenusPage.tsx` 안 하나다** — 목록·상위 메뉴 고르기·자손 수가 모두 같은 함수를 쓴다. 방문 집합을 쓴다(Review Focus 4).
6. **lazy 실패 E2E(13.4-3)는 Task 7 이 새 파일 `e2e/menus.spec.ts` 를 만들며 넣고, 흐름 E2E(13.4-1·2)는 Task 8 이 같은 파일에 더한다.**

## Review Focus

1. **서버 422 의 칸 키(`parent_id`·`sort_order`)와 폼 칸 이름이 어긋남** — 깊이 10 항목을 상위 메뉴로 골라 저장하면 422 `errors.parent_id` 문구가 `<select>` 옆에 보이고 초점이 그 `<select>` 에 간다. `sort_order` 도 같다. Task 6 시험.
2. **고치는 중인 항목(또는 그 조상)을 목록에서 지움** — 폼이 「추가」 상태로 돌아가고, 지워진 id 로 저장 요청이 나가지 않는다. Task 6 시험.
3. **좁은 화면(폭 320px)에 링크 500자·제목 50자 항목** — A-204 목록과 공개 머리글에 가로 스크롤이 생기지 않는다(`scrollWidth <= clientWidth`). Task 8 시험.
4. **DB 를 직접 고친 순환 행을 「고치기」로 엶** — 화면이 멈추지 않고 `<select>` 가 그려진다. 순환의 두 행은 고를 수 없다. Task 6 시험.
5. **`/api/menus` 응답이 늦음** — 응답을 붙잡아 둔 동안에도 본문 h1 이 보이고 초점이 h1 에 있다. 늦게 온 메뉴가 초점을 빼앗지 않는다. Task 5 시험.

---

### 시작 전: main 맞추기와 기준선

- [ ] **Step 1: 1-C3 머지 확인** — `git fetch origin && git show origin/main:src/back/src/main/resources/db/migration/V6__media.sql >/dev/null`. 실패하면(1-C3 미머지) **멈추고 보고한다.**
- [ ] **Step 2: main 을 이 브랜치에 merge** — 이 브랜치에서 `git fetch origin && git merge origin/main`(main 이 다른 worktree 에 체크아웃돼 있어도 된다). rebase·reset 하지 않는다.
  - 충돌이 생성 파일(`src/front/openapi.json`·`src/front/src/shared/api/schema.d.ts`)이면 손으로 합치지 않는다. main 쪽을 받고(`git checkout --theirs <파일>`) `OpenApiFileTest` 실행 → `npm run gen:api` 로 다시 만든다. 그 밖의 충돌은 멈추고 보고한다.
  - 기대: 이 브랜치는 문서 두 개(스펙·이 계획)만 더했으므로 충돌이 없다.
- [ ] **Step 3: 번호·판** — `ls src/back/src/main/resources/db/migration` 이 `V1`~`V6` 이다(V7 자리가 비었다). `cd src/front && npm ci` 뒤 스펙 1절의 판이 같은지 `npm ls react react-router vite @tanstack/react-query react-hook-form @hookform/resolvers zod dompurify` 로 본다(스펙 17절 8). 다르면 결정 메모에 적는다.
- [ ] **Step 4: 공개 chunk 기준선** — `cd src/front && nice -n 19 npm run build > <스크래치>/build-base.txt 2>&1`.
  - 공개 진입 chunk(`dist/assets/index-*.js`)의 kB·gzip, `grep -c "larger than 500 kB"`, `grep -o "Invalid input" dist/assets/index-*.js | wc -l` 을 결정 메모에 적는다.
  - **이 값이 Task 7 의 기준(지금 스펙의 497.83 kB 자리)이다.** 1-C3 이 공개 chunk 를 바꾸지 않았으면 같은 값일 것이다(추정).
- [ ] **Step 5: 바뀌는 기존 시험 다시 세기**(스펙 13.2 끝, 17절 9) — 머지한 트리에서 `grep -rn '"5", "6"' src/back/src/test/java/dev/ondolithj/MigrationTest.java`, `grep -rn 'containsExactly("admin.access"' src/back/src/test/java`(operator 행), `grep -n 'NOT_TARGETS' src/back/src/test/java/dev/ondolithj/auth/ReauthTargetsTest.java`, `grep -rn '"페이지"\]' src/front/e2e`. 찾은 자리를 결정 메모에 적는다. Task 1·2·6 이 그 자리를 고친다.
- [ ] **Step 6: 전체 시험 기준선** — `nice -n 19 mise run test`, `mise run e2e`. 통과·실패 숫자를 적는다. 실패가 있으면 1-C4 를 시작하지 않고 보고한다.

### Task 1: V7 `menus` 표·CHECK 둑과 `menu.manage` (스펙 3절, 6.2)

**Files:**
- Create: `src/back/src/main/resources/db/migration/V7__menus.sql`
- Modify: `src/back/src/main/java/dev/ondolithj/auth/Permission.java`
- Modify(시험): `src/back/src/test/java/dev/ondolithj/MigrationTest.java`, `admin/RolesApiTest.java`(operator 권한 목록), `auth/MeTest.java`(`can`)

**Interfaces:**
- Produces: 표 `menus(id uuid, title text, url text, parent_id uuid, sort_order integer, created_at, updated_at)` — 스펙 3절 SQL 그대로(CHECK 셋, `ON DELETE CASCADE`, 인덱스 `menus_parent_sort_idx`, `menu.manage` 행과 operator 부여).
- Produces: `Permission.MENU_MANAGE("menu.manage", false)` — `PAGE_PUBLISH` 뒤.
- 이 Task 뒤 기동 로그에 「어느 API 도 쓰지 않는 권한: menu.manage」 WARN 이 난다. Task 2 가 없앤다(1-C1 Task 4·5 와 같은 꼴). 이 WARN 을 실패로 보는 시험은 없다(확인: `GuardCheck` 의 `log.warn` 뿐).

- [ ] **Step 1: 실패하는 시험** — `MigrationTest`
  - 버전 목록 단언에 `"7"` 을 더한다(머지 뒤 `"1".."6"` 꼴, Step 5 에서 찾은 자리).
  - **Red** `V7_이_menus_표와_CHECK_둑을_만든다`
    - `links.json`(`src/back/src/test/resources/richtext/links.json`)을 읽는다. 시험 안 상수 `APP_ONLY` = 스펙 6.2 의 일곱 값(점 마디 다섯·포트 둘) 그대로.
    - `allow` 9값 → `INSERT INTO menus (title, url) VALUES ('t', ?)` 가 들어간다.
    - `reject` 가운데 `APP_ONLY` 밖의 모든 값 → `SQLException`(값마다 `.as(값)`). 일곱 밖이면 무엇이든 위반이어야 한다는 꼴이라, 표에 새 거부 값이 생겨도 빠지지 않는다. 남은 수가 33 인지도 단언한다.
    - `APP_ONLY` 일곱 → 들어간다(DB 는 막지 않는다 — 스펙 6.2 의 사실을 고정).
    - `parent_id = id` 로 UPDATE → `SQLException`. 제목 `''`·51자 → `SQLException`.
    - 부모를 DELETE 하면 자식이 없다(CASCADE).
    - `SELECT r.key FROM role_permissions rp JOIN roles r … JOIN permissions p … WHERE p.key = 'menu.manage'` → `["operator"]`.
  - `RolesApiTest`: operator 의 권한 목록을 `containsExactly` 로 단언하는 줄에 `"menu.manage"` 를 더한다(정렬 순서대로). editor 줄은 그대로다.
  - `MeTest`: operator 의 `can["menu.manage"]` true, editor false. `can` 키 수를 단언하면 하나 는다.
- [ ] **Step 2: Red** — `-Dtest='MigrationTest,RolesApiTest,MeTest'` → 버전 목록·표 없음·권한 없음으로 실패.
  - 끝 개행 벡터(`/about\n`·`https://example.com\n`)가 CHECK 를 지나 들어가면 문자 집합 조건을 스펙 6.2 의 부정형(`url !~ '[^A-Za-z0-9._~!$&()*+,;=:@/?#%-]'`)으로 바꾼다(스펙 17절 2). 바꿨으면 결정 메모에 적는다.
- [ ] **Step 3: 구현** — V7 파일, `Permission` 한 줄.
- [ ] **Step 4: Green** — 같은 명령, 그 뒤 백엔드 전체(권한 수를 세는 다른 시험이 Task 2 까지 숨지 않게).
- [ ] **Step 5: 커밋** `메뉴 1: V7 menus 표와 CHECK 둑, menu.manage 권한(operator)`

### Task 2: A-204 관리 API — 칸 검사·쓰기·기록·100개 상한 (스펙 4.6·5.1·5.2·5.4·5.5)

**Files:**
- Create: `src/back/src/main/java/dev/ondolithj/admin/MenusController.java`, `src/back/src/test/java/dev/ondolithj/admin/MenusApiTest.java`
- Modify: `src/back/src/main/java/dev/ondolithj/shared/OperationLog.java`(`Action` 셋), `src/front/openapi.json`·`src/front/src/shared/api/schema.d.ts`(생성)
- Modify(시험): `auth/ReauthTargetsTest.java`, `OpenApiFileTest.java`

**Interfaces:**
- Consumes: `Permission.MENU_MANAGE`(Task 1), `LinkCheck.ok(String): boolean`, `SiteName.error(String raw, int max): Optional<String>`, `SiteName.strip(String): String`, `FieldErrors(Map<String,String>)`, `Refused(HttpStatus, String)`, `UsersController.Created(UUID id)`, `OperationLog.record(actor, action, targetId, summary, ip)`, `ClientIp.of(request)`, `TransactionTemplate`, `JdbcClient`.
- Produces(`OperationLog.Action`): `MENU_CREATE("menu.create", "menu")`, `MENU_UPDATE("menu.update", "menu")`, `MENU_DELETE("menu.delete", "menu")`.
- Produces(`MenusController`, 모두 `@AdminPermission(Permission.MENU_MANAGE)`)
  - `record MenuInput(String title, String url, UUID parentId, Integer sortOrder)` — `sortOrder` 의 형은 Step 1 탐침 결과로 정한다(스펙 5.2 규칙: Jackson 이 `1.5` 를 400 으로 거절하면 `Integer` 그대로, 자르면 숫자 꼴로 받아 422 `errors.sort_order`).
  - `record MenuItem(UUID id, String title, String url, UUID parentId, int sortOrder)`, `record MenuList(List<MenuItem> items)`
  - `GET /api/admin/menus` → `MenuList`. 질의 하나 `… ORDER BY sort_order, created_at, id`, 평면.
  - `POST /api/admin/menus` → 201 `Created`. `POST /api/admin/menus/{id}` → 204. `POST /api/admin/menus/{id}/delete` → 204.
  - `static void validate(MenuInput in)` — 칸을 모아 한 번에 `FieldErrors`(`PagesController.validate` 꼴). 제목 `SiteName.error(title, 50)`, 링크 빈 값 「필수입니다」·`LinkCheck.ok` 거짓 「사용할 수 없는 링크입니다」(고치지 않는다). 잠금·조회보다 앞.
  - 쓰기 순서(`TransactionTemplate` 안, 이 Task 는 잠금 없이): `SELECT id, parent_id FROM menus` 로 지도 `Map<UUID, UUID>`(값 `null` = 뿌리) → 추가는 `map.size() >= MAX_MENUS` 이면 `FieldErrors(title: "메뉴는 100개까지 둘 수 있습니다")` / 수정·삭제는 `id` 가 없으면 `Refused(404, "메뉴를 찾을 수 없습니다")` → `parentId` 가 지도에 없으면 `errors.parent_id` 「없는 상위 메뉴입니다」 → 쓰기 → 커밋 뒤 기록(요약 `""`).
  - `static final int MAX_MENUS = 100;` 위에 `// ponytail: 메뉴 전체 100개(1-C4 스펙 4.6) — 큰 사이트에서 모자란다는 보고가 생기면 값을 올린다. 설정으로 빼지 않는다`
  - `@ApiResponse` 는 스펙 5.1 표의 거절 열 그대로(추가 422 설명에 「100개 상한」).
- Produces(시험 도우미, `MenusApiTest` 안)
  - `static UUID insert(String title, String url, UUID parent, int sort)` — `f.sql` 로 직접 넣는다(상한·순환·깊이 준비용).
  - `static HttpResponse<String> create(TestHttp http, Map<String,Object> body)`, `update(…, UUID id, …)`, `delete(…, UUID id)` 와 `static List<String> logs(UUID actor)`(증분 비교용, `action|target_type|target_id|summary`).
  - 질의 수 시험이 Task 4 에 있으므로 컨테이너는 `UsersApiTest` 처럼 `shared_preload_libraries=pg_stat_statements` 로 올린다.

- [ ] **Step 1: 실패하는 시험**(스펙 13.2 의 권한·링크·제목·`sort_order`·없는 부모·삭제·작업 로그·상한·목록)
  - **첫 Red** `거부_벡터는_모두_422_이고_행과_기록이_그대로` — `links.json` 거부 40 을 추가·수정 둘 다로 보낸다. 처리기가 없어 404 로 실패한다.
  - `허용_벡터는_201_이고_저장값이_입력_그대로`(수정도)
  - `operator_는_목록_추가_수정_삭제가_된다`, `editor_와_admin_access_만인_역할은_403_이고_행과_기록이_그대로`, `익명은_401_CSRF_없으면_403`
  - `제목은_공백만_NBSP_만_영폭_공백만_51자_NUL_개행이면_422_50자는_201_앞뒤_공백은_뺀다`, `제목의_태그는_정화하지_않고_그대로`(`<script>x</script>`)
  - `sort_order_는_없거나_null_이면_0`, `sort_order_음수와_int_최대는_201`, `값이_바뀌는_변환은_거절하고_행이_늘지_않는다`(`1.5`·`2147483648` → 400 또는 422, 행 수 그대로 — 상태는 Step 4 탐침 뒤 하나로 고정), `문자열_숫자는_탐침_결과대로`(Step 4 뒤에 쓴다)
  - `없는_부모는_422`
  - `삭제는_하위도_지우고_기록은_한_줄`(자손 둘), `없는_id_와_UUID_가_아닌_경로는_404_지워진_뒤_수정도_404`
  - `작업_로그는_동작마다_한_줄이고_요약은_비어_있다`, `거절은_기록하지_않는다`(400·403·404·422)
  - `목록은_평면이고_sort_order_created_at_id_순`, `같은_항목을_두_번_고치면_나중_값`
  - 상한(스펙 4.6) — 준비는 `insert` 로 한다
    - **Red** `백_개면_추가가_422_이고_행과_기록이_그대로`: 100행 → 추가 → 422 `errors.title` 「메뉴는 100개까지 둘 수 있습니다」, 행 100, 기록 0.
    - `구십구_개면_추가는_201`
    - `백_개에서도_수정_삭제는_204`, `DB_에_직접_넣은_백_한_개에서도_수정_삭제는_204_추가는_422`
    - `칸_오류가_상한보다_먼저`: 100행 + 공백만인 제목 → `errors.title` 이 `SiteName.error` 의 문구다.
  - `ReauthTargetsTest`: `NOT_TARGETS` 에 `POST /api/admin/menus`·`POST /api/admin/menus/{id}`·`POST /api/admin/menus/{id}/delete`. 분류되지 않은 처리기가 있으면 실패하는 시험이 지금 Red 다.
  - `OpenApiFileTest`: 새 경로 넷, `MenuInput` 칸 넷(snake_case), `MenuList`.
- [ ] **Step 2: Red** — `-Dtest='MenusApiTest,ReauthTargetsTest,OpenApiFileTest'` → 404·분류 없음·경로 없음.
- [ ] **Step 3: 구현** — 위 Interfaces(`sortOrder` 는 우선 `Integer`). 그 뒤 변이로 Red 를 한 번씩 보고 되돌린다: `LinkCheck.ok` 호출을 빼면 거부 벡터 시험이 실패한다(스펙 13.1), 상한 판정을 빼면 상한 시험이 201 로 실패한다.
- [ ] **Step 4: 탐침 — Jackson 3 의 `sort_order`**(스펙 17절 1) — 처리기가 생긴 뒤 `1.5`·`2147483648`·`"1"` 을 보내 상태·저장값을 본다. 결과를 결정 메모에 적는다.
  - `1.5` 가 400 이면 `Integer` 그대로. 1 로 저장되면(자름) 칸을 숫자 꼴로 받아 422 `errors.sort_order` 「정수로 입력하세요」로 바꾼다. `2147483648` 도 같은 규칙이다.
  - `"1"` → 1 이면 받아들인다. 탐침 결과로 `값이_바뀌는_변환은_…` 의 상태를 하나로 고정하고 `문자열_숫자는_탐침_결과대로` 를 쓴다. 전역 Jackson 설정은 바꾸지 않는다.
- [ ] **Step 5: Green** — 백엔드 전체(출력에 「어느 API 도 쓰지 않는 권한」 WARN 0건을 grep 으로 본다) → `npm run gen:api && npm run typecheck`.
- [ ] **Step 6: 커밋** `메뉴 2: A-204 관리 API — 칸 검사, 쓰기와 작업 로그, 메뉴 전체 100개 상한`

### Task 3: 트리 불변식 — 전역 잠금, 순환·깊이·서브트리 높이, 동시 시험 (스펙 4.1~4.4)

**Files:**
- Modify: `src/back/src/main/java/dev/ondolithj/admin/MenusController.java`, `src/back/src/test/java/dev/ondolithj/admin/MenusApiTest.java`

**Interfaces:**
- Consumes: Task 2 의 쓰기 순서와 지도.
- Produces
  - `static final long TREE_LOCK` — `long` 리터럴 하나. 값은 Flyway 의 advisory 잠금 키와 다르게 고른다(Flyway 키는 구현 때 소스로 확인, 스펙 17절 4).
  - 추가·수정·삭제 셋 모두 트랜잭션 첫 문장이 `SELECT pg_advisory_xact_lock(?)`(`TREE_LOCK`)이다. 칸 검사(422)는 그보다 앞이다. 주석: `// ponytail: 전역 잠금 — 메뉴 쓰기가 잦아지면 트리 단위 키로 나눈다`
  - `static String parentError(Map<UUID, UUID> parentOf, UUID id, UUID parentId)` — 오류 문구 또는 `null`. `id` 는 추가면 `null`. 스펙 4.3 의 4~6 그대로: 새 부모에서 위로 오르며 자기를 만나면 「자기 자신이나 하위 메뉴를 상위 메뉴로 지정할 수 없습니다」, 이미 방문한 항목이나 10단계 초과면 「메뉴는 10단계까지 둘 수 있습니다」, 오른 단계 `d`, 자식 지도로 내려가 높이 `h`(방문 집합, 추가는 1), `d + h > 10` 이면 깊이 문구. 트리 전체를 검증하지 않는다.
  - 순서: 칸 → 잠금 → 지도 → (추가) 상한 / (수정·삭제) 404 → 없는 부모 → `parentError` → 쓰기.

- [ ] **Step 1: 실패하는 시험**
  - **Red** `동시에_A_를_B_아래로_B_를_A_아래로_보내면_하나만_204_이고_순환이_없다`(스펙 4.4)
    - 다른 JDBC 연결에서 `BEGIN; LOCK TABLE menus IN EXCLUSIVE MODE` 를 잡는다.
    - 두 수정을 비동기로 보낸다(`TestHttp` 의 비동기 꼴은 구현 때 확인 — 없으면 `CompletableFuture.supplyAsync` 둘).
    - `SELECT count(*) FROM pg_locks WHERE NOT granted` 가 2 가 될 때까지 기다린다. **시한 10초, 넘으면 실패**(헛통과가 아니다).
    - 잠금을 푼다(ROLLBACK). 단언: 상태 코드가 `{204, 422}` 하나씩, 두 행 가운데 하나만 다른 하나를 가리킨다, 기록 `menu.update` 한 줄.
    - 이 대기 판정과 「EXCLUSIVE 가 SELECT 를 막지 않음」이 실제로 맞는지 결정 메모에 적는다(스펙 17절 3).
  - `자기_자신을_부모로_지정하면_422`(Task 2 뒤에는 500 이다 — 「다르게 정한 것」 1), `자손을_부모로_지정하면_422`(A→B→C 에서 A 의 부모를 C)
  - `10단계_사슬은_201_11단계째는_422`
  - **Red** `하위를_가진_항목을_깊은_곳으로_옮기면_422`: 높이 3 인 서브트리를 깊이 8 아래로 → 422, 깊이 7 아래로 → 204. 부모 사슬만 보는 구현에서 204 로 실패한다.
  - `맨_위로_옮기면_204`
  - `DB_의_순환과_무관한_항목은_고칠_수_있고_순환_항목을_맨_위로_고치면_204`(스펙 4.3 「주변만 본다」)
  - `순환_아래로_옮기면_깊이_거부`: DB 에 A↔B 순환을 직접 만든 뒤 C 의 부모를 A 로 → 422 깊이 문구.
- [ ] **Step 2: Red** — `-Dtest=MenusApiTest` → 동시 시험이 순환으로, 자기 부모가 500 으로, 서브트리 시험이 204 로 실패한다.
- [ ] **Step 3: 검사만 넣는다** — `parentError` 와 그 호출만 넣고 **잠금 줄은 아직 넣지 않는다.**
- [ ] **Step 4: 잠금이 필요한 이유의 Red** — `-Dtest=MenusApiTest` → 순차 시험(자기·자손·10단계·서브트리·순환 주변)은 Green 이고, **동시 시험은 여전히 Red** 다(둘 다 검사를 지나 UPDATE 에서 기다리다 순환). 동시 시험이 여기서 통과하면 시험 방법이 틀린 것이다 — 멈추고 대기 판정을 다시 본다.
- [ ] **Step 5: 잠금을 넣는다** — 세 쓰기의 첫 문장 `pg_advisory_xact_lock(TREE_LOCK)`. 동시 시험을 다섯 번 돌려 흔들리지 않는지 본다(흔들리면 그 시험만 따로 보고 결정 메모에 적는다, 스펙 15절).
- [ ] **Step 6: Green** — `-Dtest=MenusApiTest`, 백엔드 전체.
- [ ] **Step 7: 커밋** `메뉴 3: 트리 불변식 — 전역 advisory 잠금, 순환·10단계·서브트리 높이 검사, 결정적 동시 시험`

### Task 4: 공개 메뉴 API `GET /api/menus` (스펙 4.5·5.3·9절)

**Files:**
- Create: `src/back/src/main/java/dev/ondolithj/ops/MenuController.java`
- Modify: `src/back/src/test/java/dev/ondolithj/admin/MenusApiTest.java`, `OpenApiFileTest.java`, `src/front/openapi.json`·`schema.d.ts`(생성)

**Interfaces:**
- Produces(`MenuController`)
  - `record MenuNode(String title, String url, List<MenuNode> children)` — `url` 은 `null` 일 수 있다(`@Schema(nullable)` 꼴은 생성 결과가 `string | null` 이 되게, 구현 때 확인). `children` 은 늘 배열.
  - `record Menus(List<MenuNode> items)`
  - `@PublicApi @GetMapping("/api/menus") Menus menus()` — 인자 없음(`Actor`·요청을 받지 않는다). 질의 하나 `SELECT id, parent_id, title, url FROM menus ORDER BY sort_order, created_at, id`. 뿌리부터 응답 순서로 내려가며 깊이 10 에서 멈춘다. 닿지 않는 행은 빠진다. 로그를 남기지 않는다. `url` 은 `LinkCheck.ok(url) ? url : null`.
  - 조립은 이 파일 안 private 함수 하나다(공개 쪽에만 있다).

- [ ] **Step 1: 실패하는 시험**(스펙 13.2 「공개」·Q14)
  - **Red** `내보낼_때_앱만_막는_일곱_값은_url_null_이고_목록은_저장값`: `insert` 로 `APP_ONLY` 일곱을 넣는다 → 공개 `url` 이 모두 `null`, A-204 목록은 저장값 그대로. 처리기가 없어 실패, 그 뒤 검사를 빼는 변이로 `"/a/./b"` 가 나와 실패하는 것을 본다.
  - `메뉴가_없으면_items_는_빈_배열`, `공개_메뉴는_중첩이고_children_는_늘_배열이며_id_와_순서는_없다`
  - `같은_sort_order_는_먼저_만든_것이_앞`
  - `깊이_11_행은_빠진다`(DB 직접)
  - `DB_의_순환은_공개에서_빠지고_나머지는_그대로이며_목록에는_보인다`: A↔B 와 다른 뿌리 R → 공개 200 에 R 만, A-204 목록 200 에 A·B 가 있다.
  - `쿠키가_있어도_없어도_본문이_바이트까지_같다`: 익명·editor·operator·member(`PagesApiTest` 의 같은 이름 시험 꼴). 변이: 처리기가 `Actor` 를 받아 `can` 을 섞으면 실패.
  - `Cache_Control_에_no_store`(익명·로그인)
  - `질의_수는_공개_1_목록_1_행_수와_무관`: `pg_stat_statements` 의 `%menus%`(`pg_stat_statements` 자신을 뺀다 — `UsersApiTest` 꼴), 행 3개와 30개. 변이: 행마다 자식을 다시 읽으면 실패.
  - `페이지를_지우거나_슬러그를_바꿔도_메뉴_행이_그대로이고_menu_기록이_없다`(스펙 9절, Q14): 페이지 `/x`·메뉴 `/x` → 페이지 삭제 → 메뉴 행이 바이트까지 같다. 슬러그 `y` 로 바꾸기도 같다.
  - `OpenApiFileTest`: `/api/menus` GET, `Menus`·`MenuNode`(`url` nullable).
- [ ] **Step 2: Red** — `-Dtest='MenusApiTest,OpenApiFileTest'` → `/api/menus` 처리기가 없어 새 시험이 404 로, `OpenApiFileTest` 가 경로 없음으로 실패한다. Q14 시험은 처음부터 통과할 수 있다 — 그러면 `PagesController` 삭제에 메뉴를 지우는 문장(`DELETE FROM menus WHERE url = '/' || <슬러그>`)을 잠시 넣는 변이로 실패를 보고 되돌린다.
- [ ] **Step 3: 구현** — 위 Interfaces. `ReservedSlugsTest`·첫 마디 와일드카드 점검(M-11)이 그대로 지나는지 본다(`api` 첫 마디).
- [ ] **Step 4: Green** — 백엔드 전체 → `npm run gen:api && npm run typecheck`.
- [ ] **Step 5: 커밋** `메뉴 4: 공개 메뉴 API — 한 질의 조립, 깊이 10 과 순환 제외, 내보낼 때 링크 재검사, 세션 무관`

### Task 5: 공개 셸 — 라우트 구조·머리글·`SiteMenu`·바닥글·홈 제목, 싱크 예외 (스펙 6.4·7.1~7.3)

**Files:**
- Create: `src/front/src/features/site/PublicShell.tsx`·`PublicShell.test.tsx`, `src/front/src/features/site/SiteMenu.tsx`·`SiteMenu.test.tsx`
- Modify: `src/front/src/app/App.tsx`·`App.test.tsx`, `src/front/src/features/home/HomePage.tsx`, `tests/html-sinks.test.sh`

**Interfaces:**
- Consumes: `GET /api/menus` 생성 타입(Task 4), `linkHref(url: string): string | null`, `useSite()`, `UserMenu`, `links`(`test-vectors.ts`), `mockApi`(`test-api.tsx`).
- Produces: `export function PublicShell()` — `<header className="site-header">`(사이트 이름 — 값이 있을 때만 `<Link to="/">`, `<SiteMenu />`, `<UserMenu />`) → `<Outlet />` → `<footer className="site-footer">`(이름이 있을 때만 `<p>{name}</p>`, 읽는 중·실패면 `<footer>` 만).
- Produces: `export function SiteMenu()` — `useQuery({ queryKey: ["menus"], … })`(기본값). 실패·빈 `items` 면 `null`. 아니면 `<nav aria-label="사이트 메뉴">` 안 중첩 `<ul>`·`<li>`, `key` 는 index. 항목마다 `t = url === null ? null : linkHref(url)`: `null` → `<span>{title}</span>`, `/` 시작 → `<Link to={t}>`, 그 밖 → `<a href={t}>`(파일의 `href={` 는 이 한 번). 재귀는 파일 안 함수.
- `App.tsx` 의 `Running` 은 스펙 7.1 의 트리 그대로다. 단 이 Task 에서 `/login` 은 아직 정적 `<LoginPage />` 다(Task 7 이 lazy 로). 관리자 라우트는 자기 `<header className="flex justify-end p-4"><UserMenu /></header>` 를 가진다. `<Route path="/login"` 문자열 꼴을 유지한다(`reservedSlugs.test.ts`).
- `HomePage`: 이름이 있을 때만 `<title>{name}</title>`.
- `html-sinks.test.sh` `EXCEPTIONS` 에 `"features/site/SiteMenu.tsx|href={|1|linkHref 가 통과시킨 외부 주소만(1-C4 스펙 6절)"`.

- [ ] **Step 1: 실패하는 시험**
  - `SiteMenu.test`
    - **첫 Red** `허용_벡터는_링크이고_내부는_슬래시_외부는_new_URL_꼴`(`links.allow` 9, 내부 `href` 는 `linkHref` 값, 외부는 `new URL(값).href`)
    - `거부_벡터와_url_null_은_링크가_없고_제목이_글자로_있다`(40 + `null`)
    - `children_는_중첩_목록`
    - `제목의_태그는_글자로_보이고_요소가_없다`(`<img src=x onerror=…>`·`"><img onerror>`·`&lt;`, `img` 0)
    - `실패하거나_비면_navigation_이_없다`
    - 변이 Red: `linkHref` 대신 `url` 을 그대로 쓰면 거부 줄이 실패한다(스펙 13.1).
  - `PublicShell.test`
    - `공개_화면마다_사이트_메뉴와_바닥글이_있다`(`/`·`/login`·`/about`·없는 주소, `navigation` 「사이트 메뉴」·`contentinfo`)
    - `admin_에는_사이트_메뉴와_바닥글이_없다`
    - `사이트_이름_링크는_슬래시`, `바닥글_p_에_사이트_이름이_글자로_있다`
    - **Red** `사이트_정보가_실패하면_바닥글에_빈_p_가_없다`(`/api/site` 500 → `contentinfo` 있음, 그 안 `p` 0), `사이트_정보를_기다리는_동안에도_바닥글에_p_가_없다`. 셸을 넣은 뒤 이름이 없어도 `<p>` 를 그리는 변이로 다시 Red 를 본다.
    - `형식이_틀린_주소에서_요청은_site_와_menus_뿐`(스펙 13.3 끝)
    - Review Focus 5 `메뉴_응답을_기다리는_동안에도_본문_h1_이_보이고_초점이_h1_에_있다`: `/api/menus` 를 붙잡아 둔 동안 홈 h1 에 초점, 응답을 놓은 뒤에도 초점이 h1 이다.
  - `App.test`: `홈의_문서_제목이_사이트_이름`.
  - 기존 시험이 셸 때문에 깨지는 자리(확인한 것과 구현 때 볼 것)
    - `App.test` 의 가짜 처리기 몇은 `/api/site` 밖의 모든 경로에 health JSON 을 돌려준다(확인: 「health 가 running 이면 홈에 사이트 이름」 시험). 그러면 `/api/menus` 가 `items` 없는 200 을 받는다. `SiteMenu` 의 `queryFn` 은 `useSite` 꼴로 `!response.ok || !data` 면 던지고, `items` 는 늘 배열로 믿는다(서버가 늘 배열을 낸다, 스펙 5.3). 그래서 그런 처리기에는 `/api/menus` → `json(200, { items: [] })` 한 줄을 더한다. 처리기만 고치고 단언은 그대로다.
    - 사이트 이름이 머리글 링크·h1·바닥글 `<p>` 세 곳에 나온다. 지금 시험은 이름을 `findByRole("heading", …)`·`getByRole("heading", …)` 로 찾는다(확인: `App.test.tsx`, `e2e/pages.spec.ts`·`editor.spec.ts`). 글자로 찾는 질의가 구현 때 보이면 역할·랜드마크로 좁힌다(단언은 그대로).
    - E2E `offline()`(`e2e/stack.ts`)은 `/api/menus` 를 가로채지 않는다. 미리보기 서버의 응답으로 `SiteMenu` 가 실패 갈래(그리지 않음)로 가는지 본다. 받지 않은 CSP 위반이나 `pageerror` 가 나면 `offline` 에 `**/api/menus` → `{ items: [] }` 한 줄을 더한다.
  - `html-sinks.test.sh` 고정 입력: 다른 파일의 `href={` 한 줄 → 실패, `SiteMenu.tsx` 의 둘째 `href={` → 실패.
- [ ] **Step 2: Red** — `npx vitest run src/features/site src/app` → 모듈 없음. `SiteMenu.tsx` 를 넣고 예외 줄을 더하기 전에 `bash tests/html-sinks.test.sh` → 실제 트리의 `href={` 로 실패하는 것을 본다(스펙 13.5).
- [ ] **Step 3: 구현** — 위 Interfaces. 저장 알림 칸이 레이아웃 구조에서도 머리글보다 위인지 본다(스펙 17절 7). 아니면 `NoticeProvider` 를 옮기지 말고 결정 메모에 적고 보고한다.
- [ ] **Step 4: Green** — `npx vitest run`(`reservedSlugs.test.ts`·`PageView.test` 포함), `npm run typecheck`, 셸 시험 전체, `npx playwright test e2e/pages.spec.ts e2e/login.spec.ts`(공개 화면 회귀·CSP 0).
- [ ] **Step 5: 커밋** `메뉴 5: 공개 셸 — 머리글 사이트 메뉴, 바닥글 사이트 이름, 홈 문서 제목, 링크 그릴 때 재판정`

### Task 6: A-204 화면 `/admin/menus` (스펙 5.4 이름표·7.4·7.5)

**Files:**
- Create: `src/front/src/features/admin/MenusPage.tsx`·`MenusPage.test.tsx`
- Modify: `src/front/src/features/admin/AdminLayout.tsx`·`AdminLayout.test.tsx`, `adminCache.test.tsx`, `OplogPage.tsx`(이름표 셋, `OplogPage.test` 가 이름표를 나열하면 거기도), `src/front/e2e/admin.spec.ts`·`users.spec.ts`(관리자 메뉴 단언 둘)

**Interfaces:**
- Consumes: A-204 생성 타입(Task 2), `useSave`·`SaveAlert`(`shared/api/useSave.tsx`), `ConfirmButton`(`destructive`), `LoadFailure`(`shared/api/load.tsx`), `Input`·`Label`·`Button`, `linkHref`, `nameSchema(max: number)`(`shared/lib/siteName.ts`), `useFocusOnMount`.
- `ADMIN_SCREENS`: `{ path: "menus", name: "메뉴", perm: "menu.manage", menu: true, element: <MenusPage /> }` 를 「페이지」 뒤에. `path`·`perm` 유니언에 `"menus"`·`"menu.manage"`.
- Produces(`MenusPage.tsx`)
  - `function menuRows(items: MenuItem[]): { item: MenuItem; depth: number }[]` — 뿌리(응답 순서) → 자식(응답 순서), 깊이 10 까지, 방문 집합. 닿지 않은 행은 끝에 깊이 1. 목록·`<select>`·자손 수가 모두 이것과 같은 자식 지도를 쓴다.
  - 쿼리 `["admin", "menus"]`·`gcTime: 0`. h2 「메뉴」 초점.
  - 폼 하나, 상태 `editing: MenuItem | null`. react-hook-form 칸 이름 `title`·`url`·`parent_id`·`sort_order`(「다르게 정한 것」 2). `useSave` 의 `focus` 는 `form.setFocus`.
  - 화면 검사(zod): 제목 `nameSchema(50)`, 링크 `linkHref(v) !== null` 아니면 「사용할 수 없는 링크입니다」, 순서 빈 값 → 0, 정수 아니면 「정수로 입력하세요」.
  - `<select>`: 「없음(맨 위)」 + `menuRows` 순서 제목, 앞에 「— 」×깊이(글자). 고치기 상태에서는 자기와 자손(방문 집합)을 뺀다.
  - 성공 뒤 `["admin", "menus"]` 와 `["menus"]` 를 함께 무효화하고 폼을 「추가」로 비운다. 404 는 서버 `detail` 을 보이고 목록을 다시 읽는다.
  - 삭제 성공 때 `editing` 이 지운 항목이거나 그 자손이면 폼을 「추가」로(「다르게 정한 것」 4).
- `OplogPage` 이름표: `"menu.create": "메뉴 추가"`, `"menu.update": "메뉴 수정"`, `"menu.delete": "메뉴 삭제"`.

- [ ] **Step 1: 실패하는 시험**(스펙 13.3 `MenusPage`·`AdminLayout`·`adminCache`)
  - `MenusPage.test`
    - **첫 Red** `평면_응답이_트리_순서와_중첩으로_그려지고_닿지_않는_행은_끝에`
    - `줄마다_제목과_링크는_글자이고_링크로_그리지_않는다`(`a[href]` 0 — 목록 안)
    - `상위_메뉴_select_는_고치기_상태에서_자기와_자손을_뺀다`
    - Review Focus 4 `순환_행을_고치기로_열어도_select_가_그려지고_순환의_두_행은_없다`(A↔B 응답, A 고치기)
    - `링크_칸_javascript_와_protocol_relative_는_사용할_수_없는_링크이고_요청이_없다`
    - `순서_칸은_정수만이고_빈_칸은_0`(`1.5` → 문구·요청 0, 빈 칸 → 보낸 본문 `sort_order: 0`)
    - `422_는_칸_옆_오류와_첫_칸_초점`
    - Review Focus 1 `422_parent_id_는_select_에_sort_order_는_순서_칸에_초점과_문구`
    - `상한_422_는_제목_칸_옆에_문구와_초점`(스펙 13.3)
    - `삭제_설명에_자손_수`(「하위 메뉴 2개도 함께 지워집니다」)
    - Review Focus 2 `고치는_중인_항목이나_그_조상을_지우면_폼이_추가_상태로_돌아간다`(그 뒤 「추가」 단추가 보이고 지운 id 로 요청이 없다)
    - `404_는_서버_detail_을_보이고_목록을_다시_읽는다`
    - `성공하면_알림과_공개_메뉴_쿼리도_다시_읽고_폼을_비운다`(세 알림 문구, `/api/menus` 두 번째 요청)
    - `쿼리의_gcTime_은_0`, `LoadFailure_401_403_그_밖`
  - `adminCache.test`: `MenusPage`(로그아웃 뒤 `["admin"]` 아래가 지워진다).
  - `AdminLayout.test`: `menu.manage` 가 true 면 「메뉴」가 「페이지」 바로 뒤, 아니면 없다.
  - E2E `admin.spec.ts`·`users.spec.ts`: 관리자 메뉴 배열 끝에 `"메뉴"`(여섯 → 일곱).
- [ ] **Step 2: Red** — `npx vitest run src/features/admin` → 모듈 없음·메뉴 없음.
- [ ] **Step 3: 구현** — 위 Interfaces.
- [ ] **Step 4: Green** — `npx vitest run`, `npm run typecheck`, `npx playwright test e2e/admin.spec.ts e2e/users.spec.ts`.
- [ ] **Step 5: 커밋** `메뉴 6: 메뉴 관리 화면 — 트리 목록, 추가·고치기 폼, 삭제 확인의 자손 수, 작업 로그 이름표`

### Task 7: 공개 묶음 크기 — `/login` lazy, zod 설정, lazy 실패 대체 화면 (스펙 8절, 18절 결정 1)

**Files:**
- Modify: `src/front/src/app/App.tsx`·`App.test.tsx`, `src/front/src/zod-jitless.ts`
- Create: `src/front/e2e/menus.spec.ts`
- Modify(대체 경로를 탈 때만): `src/front/src/main.tsx`, `src/front/src/features/auth/LoginPage.tsx`, `src/front/src/features/install/InstallPage.tsx`, `src/front/src/features/auth/AdminGate.tsx`

**Interfaces:**
- Produces(`App.tsx`)
  - `function LoadFailed({ name }: { name: string })` — h1 「{name} 화면을 불러오지 못했습니다. 새로 고침하세요」, 초점(`useFocusOnMount`). `AdminLoadFailed` 를 대신한다.
  - `AdminTree` 의 `.catch` 는 `() => <LoadFailed name="관리자" />` 를 그리는 기본 내보내기를 낸다(지금 문구 그대로).
  - `InstallPage` 와 `LoginPage` 는 `lazy(() => import(…).then((m) => ({ default: m.X })).catch(() => ({ default: () => <LoadFailed name="설치|로그인" /> })))` 꼴. `/login` 라우트는 `<Suspense fallback={null}><LoginPage /></Suspense>`. 설치 대체 화면은 `Running` 밖이다.
  - `InstallPage` 위의 `ponytail:` 주석(빈 화면)을 지운다. 오류 경계 `ponytail:` 을 「설정값으로 화면을 고르는 부품이 생기면(1-D 레이아웃 변형) `Running` 에 경계 하나」로 `App.tsx` 에 둔다(스펙 8.3).
  - `App.tsx` 는 `LoginPage` 를 정적으로 가져오지 않는다.
- Produces(`zod-jitless.ts`): `import { config } from "zod/v4/core"; config({ jitless: true });` — 주석은 그대로 두고 「classic 층을 진입 chunk 에 끌어오지 않게 core 함수(1-C4 스펙 8.2)」 한 줄을 더한다. `main.tsx` 의 첫 import 자리는 그대로.
- Produces(`e2e/menus.spec.ts`): 이 Task 는 lazy 실패 둘. 스택 없는 시험이다(`offline`, health 는 `route` 로 `{ state: "install" }`).

- [ ] **Step 1: 실패하는 시험**
  - `App.test`
    - **Red** `설치_chunk_를_받지_못하면_대체_문구`(지금 빈 화면), `로그인_chunk_를_받지_못하면_대체_문구`(모듈 import 거절 모의 — `관리자_묶음을_불러오지_못하면_대체_화면` 과 같은 방법)
    - 기존 `관리자_묶음을_불러오지_못하면_대체_화면` 은 고치지 않고 지나야 한다. `운영 상태에서 /login 이면 로그인 화면` 은 lazy 때문에 깨지면 `findBy` 로 기다리게만 고친다.
  - E2E `menus.spec.ts`
    - `로그인 묶음을 받지 못하면 대체 화면`: `**/assets/LoginPage-*.js` 를 404 → `/login` h1 「로그인 화면을 불러오지 못했습니다. 새로 고침하세요」, 받지 않은 CSP 위반 0(`watch`·`check()`).
    - `설치 묶음을 받지 못하면 대체 화면`: health `install` + `**/assets/InstallPage-*.js` 404 → 「설치 화면을 불러오지 못했습니다. 새로 고침하세요」.
    - chunk 이름 꼴은 빌드 출력으로 확인한다(스펙 17절 6).
- [ ] **Step 2: Red** — `npx vitest run src/app/App.test.tsx`, `npx playwright test e2e/menus.spec.ts` → 빈 화면·`LoginPage-*.js` 없음(정적 import).
- [ ] **Step 3: 바꾸기 전 빌드** — `nice -n 19 npm run build > <스크래치>/build-before.txt 2>&1`. 공개 chunk kB·경고 유무를 적는다. 기준은 1-C2 기록의 497.83 kB 가 아니라 **시작 전 Step 4 에서 1-C3 머지 뒤 다시 잰 값**이다. Task 5·6 이 더한 양 = 이 값 − 그 기준선.
- [ ] **Step 4: 구현 ①·②** — 위 Interfaces(`/login` lazy, `LoadFailed`, zod core 함수).
- [ ] **Step 5: 빌드로 판정**(스펙 8.2, 18절 결정 1)
  - `nice -n 19 npm run build > <스크래치>/build-after.txt 2>&1`
  - 기록(판정 아님): chunk 마다 이름·kB·gzip(공개 `index-*`, `LoginPage-*`, `InstallPage-*`, `AdminGate-*`, 공유 chunk 수), `grep -o "Invalid input" dist/assets/index-*.js | wc -l`, `grep -o jitless dist/assets/index-*.js | wc -l`.
  - **판정: `grep -c "larger than 500 kB" <스크래치>/build-after.txt` 와 빌드 출력의 공개 chunk kB 숫자를 함께 본다.** 이 경고 문자열은 실제 경고에 대어 본 적이 없다. kB 가 500 을 넘는데 grep 이 0 이면 문자열이 틀린 것이다 — 멈추고 실제 경고 문구를 확인한다. Step 3 의 바꾸기 전 빌드에 경고가 났다면 그 문구로 맞춘다.
    - **0 이면 여기서 멈춘다.** `Invalid input` 이 0 이 아니어도(classic 층이 남아도) 받아들이고 바이트를 결정 메모에 적는다. 대체 경로를 타지 않는다.
    - **1 이상이면 대체 경로**: `main.tsx` 의 `import "./zod-jitless"` 를 지우고 `LoginPage.tsx`·`InstallPage.tsx`·`AdminGate.tsx` 의 첫 import 로 옮긴다. 다시 빌드해 같은 기록과 판정을 한다. 이 경로를 탔으면 Step 6 의 E2E 를 **전부** 돌린다(CSP `eval` 위반이 돌아올 수 있다).
    - 대체 경로 뒤에도 1 이상이면 공개 chunk 의 큰 것을 sourcemap 으로 다시 세어 결정 메모에 적고 **멈추고 보고한다.** `chunkSizeWarningLimit`·`manualChunks` 를 쓰지 않는다.
- [ ] **Step 6: Green** — `npx vitest run`, `npm run typecheck`, **`mise run e2e` 전체**(대체 경로와 무관하게). zod 설정 변경(②)은 스키마를 만드는 모든 화면에 닿는다. 그래서 결정 1 의 확인 항목(받지 않은 CSP 위반 0, 공개 화면 JS 에 편집기 표지 없음 — 1-C2 시험 그대로, 로그인·설치가 lazy 뒤에도 지남)을 이 커밋에서 판정한다. 통과 숫자를 적는다.
- [ ] **Step 7: 커밋** `메뉴 7: 로그인 화면을 lazy 로 떼고 zod 설정을 core 함수로, 설치·로그인 묶음 실패 대체 화면` — 본문에 판정 빌드의 공개 chunk kB 와 `Invalid input` 수, 대체 경로를 탔는지 적는다.

### Task 8: 흐름 E2E — 메뉴에서 머리글까지, 그릴 때 겹, 좁은 화면 (스펙 13.4-1·2·4)

**Files:**
- Modify: `src/front/e2e/menus.spec.ts`
- Modify(좁은 화면 시험이 실패할 때만): `src/front/src/features/admin/MenusPage.tsx`, `src/front/src/features/site/SiteMenu.tsx`(글자 줄바꿈 클래스 하나)

**Interfaces:**
- Consumes: `test`(stack 고정물), `installSite`, `loginAdmin`, `watch`, `offline`(`e2e/stack.ts`), `links`(`test-vectors.ts`).

- [ ] **Step 1: 시험**
  - `메뉴에서 머리글까지`(스펙 13.4-1, 스택)
    - 설치 → 관리자 로그인 → 관리자 메뉴 「메뉴」.
    - 「소개」 `/about` → 그 아래 「예시」 `https://example.com/` → 맨 위 순서 −1 「처음」 `/`.
    - 새 비로그인 문맥(`watch`)에서 `/` → 「사이트 메뉴」 링크가 「처음」·「소개」·「예시」 순서, 「예시」는 「소개」의 하위 목록 안.
    - `window.__mark = 1` 을 둔 뒤 「소개」 → 주소 `/about`, `__mark` 가 남는다(전체 문서를 다시 읽지 않음).
    - 관리자 문맥에서 링크 칸 `javascript:alert(1)` → 칸 오류, `POST /api/admin/menus` 요청 0(`page.on("request")` 로 센다).
    - 「소개」 삭제(대화상자 설명에 「하위 메뉴 1개」) → 방문자 문맥을 다시 열면 「소개」·「예시」가 없다.
    - 문맥마다 `check()`.
  - `그릴 때 겹: 저장값을 믿지 않는다`(스펙 13.4-2, 스택 없음): `page.route("**/api/menus")` 로 `links.reject` 40 과 `links.allow` 9 를 `url` 로, 제목은 값마다 다르게, 하나는 `<img src=x onerror="window.__xss=1">` → 「사이트 메뉴」 안 `a` 가 9개, `href` 가 `javascript:` 로 시작하는 것 0, 거부 40 의 제목이 글자로 있다, `__xss` 0·대화상자 0·받지 않은 CSP 위반 0.
  - Review Focus 3 `좁은 화면에서 긴 제목과 링크가 가로로 넘치지 않는다`(스택): 폭 320px, API 로 제목 50자·링크 `"/" + "a".repeat(499)` 항목을 더한다 → `/admin/menus` 와 방문자 `/` 에서 `document.documentElement.scrollWidth <= document.documentElement.clientWidth`. 실패하면 목록 `<code>` 와 메뉴 글자에 줄바꿈 클래스(`break-all` 등) 하나를 더하고 다시 본다.
- [ ] **Step 2: Red** — 처음 돌려 실패 지점을 본다. 처음부터 통과하면 변이를 걸어 실패를 보고 되돌린다: `SiteMenu` 가 `linkHref` 대신 `url` 을 쓰면 그릴 때 겹이 실패한다.
- [ ] **Step 3: Green** — `mise run e2e` 전체. 모든 시험이 받지 않은 CSP 위반 0, 공개 화면 JS 표지 검사(1-C2) 그대로. 시험 수와 Playwright 시간을 적는다.
- [ ] **Step 4: 커밋** `메뉴 8: 흐름 E2E — 관리 화면에서 머리글까지, 가로챈 응답의 거부 링크는 글자, 좁은 화면`

### Task 9: 문서, 공개 점검, 전체 시험, PR 메모

**Files:**
- Modify: `docs/decisions.md`, `docs/appendix-a.md`, `docs/superpowers/specs/2026-11-25-phase1c4-menus-design.md`(「구현 때 확인」 결과), `docs/superpowers/specs/2026-11-24-phase1c1-pages-sanitize-design.md`·`2026-11-25-phase1c2-editor-design.md`(표시 한 줄씩)

**Interfaces:**
- Consumes: 앞 Task 들의 결정 메모(탐침·빌드 기록·시험 숫자), 스펙 11·12·14·17·18절.
- Produces: 코드 없음. `docs/decisions.md` 의 두 절(Step 1·2)이 1-C4 결정의 기준이 된다.

- [ ] **Step 1: 결정 문서 — 스펙 12절 옮기기**: `## Phase 1-C4 스펙 (2026-11-25, 설계 담당 — 사용자 확인 전)` 절을 1-C2 스펙 절과 같은 꼴로 쓴다.
  - 정한 것: V7·권한, A-204 API 넷과 평면 목록, 공개 API 응답 꼴과 내보낼 때 검사, 잠금·서브트리 높이, 로그 없는 공개 조립, 공개 셸 범위, `/login` lazy·zod 설정·대체 화면 문구
  - 스펙 11절 표(가리키지 말고 옮긴다 — 결정 문서가 기준이다)
  - **18절 결정 셋 — 「역할 에이전트 결정 — 사용자 확인 전」**, 결정 1 이 Q21 을 바꾼다는 줄, 결정 2 가 원문에 없는 정책값이라는 줄
- [ ] **Step 2: 결정 문서 — 구현 결과**: `## Phase 1-C4 구현 중 결정과 보안 점검 (<날짜>)`
  - 구현하며 찾아 고친 것, 이 계획 「스펙과 다르게 정한 것」의 실제 결과
  - 「구현 때 확인」 결과(스펙 17절 1~9): Jackson 탐침, PostgreSQL `$` 와 끝 개행, 동시 시험 대기 판정, Flyway 키와 고른 `TREE_LOCK`, zod core 의 효과, chunk 이름 꼴, `NoticeProvider` 위치, 판, 바뀐 기존 시험
  - **묶음 크기 표**: 시작 전 기준선 / Task 7 바꾸기 전 / 판정 빌드(공개 kB·gzip, 경고 0, `Invalid input` 수, 대체 경로 탔는지) / Step 4 최종 빌드
  - **D86 결과 표**: 스펙 14절 행마다 ✓·시험 이름·한계(1.12 미해결 그대로 — Phase 4 배포 전 필수)
  - 1-C2 최종 검토의 M-4·Task 7 Ruling, 1-C1 8.2 오류 경계 `ponytail:` 에 「1-C4 에서 처분(1-C4 스펙 8.3·10절)」
  - 최종 검토에 넘길 것(고치지 않은 것, Red 를 따로 보지 못한 시험)
- [ ] **Step 3: 다른 스펙 표시** — 1-C1 스펙 8.2 의 오류 경계 `ponytail:` 줄과 1-C2 스펙 8절 「설치 chunk 를 받지 못하면 빈 화면」 줄에 「1-C4 에서 고침(1-C4 스펙 8.3)」(스펙 12절).
- [ ] **Step 4: 부록 A** — FR-405 메뉴 관리: 1-C4 구현(A-204 API·화면, 공개 머리글, 100개 상한·깊이 10 — 역할 에이전트 결정, 사용자 확인 전), 방문자 권한별 숨김은 미룸(Q10). 시험 이름(`MenusApiTest`·`MenusPage.test`·`SiteMenu.test`, E2E `menus.spec`).
- [ ] **Step 5: 전체 시험** — `nice -n 19 mise run test` 와 `mise run e2e`, 그리고 최종 `npm run build`(경고 0 과 공개 chunk kB). 셸·백엔드·프런트·E2E 의 통과·실패 숫자를 결정 문서에 적는다. 못 돌린 것은 「미실행」과 이유.
- [ ] **Step 6: 공개 점검**
  - `bash scripts/check-public.sh $(git diff --name-only main...HEAD)` → 출력 없음, exit 0.
  - `git config user.email` 이 noreply 인지 본다.
  - 스크래치 빌드 출력이 저장소 안에 없는지, `dist/` 가 커밋되지 않았는지 본다. 스크래치를 지운다.
- [ ] **Step 7: 커밋** `메뉴 9: 1-C4 스펙 결정과 구현 결과를 결정 문서로, D86 대조, 부록 A`
- [ ] **Step 8: PR 메모(주 세션에 넘긴다)** — push·PR 은 사용자 승인 뒤 주 세션이 한다. PR 본문에 반드시 넣는다:
  - 「사용자 확인 요청: 1-C4 스펙 18절 결정 셋(`/login` lazy — 역할 에이전트 결정 Q21 을 바꿈, 메뉴 100개 상한 — 원문에 없는 정책값, 바닥글 사이트 이름 한 줄)」
  - 묶음 크기 표 한 줄(기준선 → 최종 공개 chunk kB, 경고 0, `Invalid input` 수)
  - 1-C 끝 메모리 측정은 이 PR 머지 뒤 따로(미실행)

---

## 스펙 대조표

| 스펙 | 시험 | Task |
|---|---|---|
| 완료 기준 1 · 6.2 · 13.2 링크 · `MigrationTest`(V7) | `V7_이_menus_표와_CHECK_둑을_만든다`, `거부_벡터는_모두_422_…`, `허용_벡터는_201_…` | 1·2 |
| 완료 기준 2 · 13.4-2 | `그릴 때 겹: 저장값을 믿지 않는다`, `SiteMenu.test` 벡터 둘 | 5·8 |
| 완료 기준 3 · 4.3·4.4 · 13.1 동시성·서브트리 | `동시에_A_를_B_아래로_…`, `하위를_가진_항목을_깊은_곳으로_옮기면_422`, `10단계_사슬은_…` | 3 |
| 완료 기준 4 · 4.5 · 13.2 순환 | `DB_의_순환은_공개에서_빠지고_…`, `DB_의_순환과_무관한_항목은_고칠_수_있고_…` | 3·4 |
| 완료 기준 5 · 14절 7.1 | `질의_수는_공개_1_목록_1_행_수와_무관` | 4 |
| 완료 기준 6 · 5.3 | `쿠키가_있어도_없어도_본문이_바이트까지_같다`, `Cache_Control_에_no_store` | 4 |
| 완료 기준 7 · 9절(Q14) | `페이지를_지우거나_슬러그를_바꿔도_메뉴_행이_그대로…` | 4 |
| 완료 기준 8 · 8절 · 18절 결정 1 | 시작 전 Step 4, Task 7 Step 3·5 빌드 판정, 1-C2 표지 E2E | 시작 전·7·9 |
| 완료 기준 9 · 13.4-4 | 모든 E2E 의 `check()` | 5·7·8 |
| 완료 기준 10 · 4.6 · 18절 결정 2 | `백_개면_추가가_422_…`, `백_개에서도_수정_삭제는_204`, `DB_에_직접_넣은_백_한_개에서도_…`, `상한_422_는_제목_칸_옆에_…` | 2·6 |
| 완료 기준 11 · 7.2 · 18절 결정 3 | `공개_화면마다_사이트_메뉴와_바닥글이_있다`, `admin_에는_…_없다`, `사이트_정보가_실패하면_바닥글에_빈_p_가_없다` | 5 |
| 3절 권한 · 13.2 바뀌는 기존 시험 | `RolesApiTest`·`MeTest`·`ReauthTargetsTest`·`OpenApiFileTest` | 1·2·4 |
| 5.2 칸 · 17절 1 | Task 2 Step 4 탐침, `제목은_…`, `sort_order_…` | 2 |
| 5.4 작업 로그·재인증 | `작업_로그는_동작마다_한_줄이고_요약은_비어_있다`, `NOT_TARGETS` 셋, 이름표 | 2·6 |
| 6.3 제목 글자 | `제목의_태그는_정화하지_않고_그대로`, `제목의_태그는_글자로_보이고_요소가_없다` | 2·5 |
| 6.4 · 13.5 싱크 예외 | `html-sinks.test.sh` 고정 입력 둘 | 5 |
| 7.1 라우트 · `reservedSlugs.test` · `PageView.test` | `형식이_틀린_주소에서_요청은_site_와_menus_뿐`, 기존 시험 그대로 | 5 |
| 7.3 홈 | `홈의_문서_제목이_사이트_이름` | 5 |
| 7.4·7.5 · 13.3 `MenusPage`·`AdminLayout`·`adminCache` | Task 6 Step 1 | 6 |
| 8.3 · 13.4-3 · 10절 M-4 | `설치_chunk_를_…`, `로그인_chunk_를_…`, E2E 묶음 실패 둘 | 7 |
| 13.4-1 | `메뉴에서 머리글까지` | 8 |
| 13.4-4 관리자 메뉴 일곱 | `admin.spec.ts`·`users.spec.ts` | 6 |
| 12절 · 14절 D86 | Task 9 Step 1~3 | 9 |
| 17절 1~9 | 탐침·기록 단계(Task 1 Step 2, Task 2 Step 4, Task 3 Step 1·4, Task 5 Step 3, Task 7 Step 5, 시작 전 Step 3·5) → Task 9 Step 2 | 여럿 |

## 자체 검토

1. **스펙 범위**: 0절 「넣는다」 여섯 줄과 완료 기준 열하나가 위 표에서 Task 를 가진다. 「뺀다」 줄(권한별 숨김·끌어 놓기·깨진 링크 표시·사업자 정보·레이아웃·메타·메모리 측정·캐시)은 어느 Task 에도 없다 — 의도다.
2. **단계 훑기**: 「적절히」·「TBD」 꼴 단계가 없다. 판정이 갈리는 곳(Jackson 형, CHECK 꼴, 대체 경로, 좁은 화면 클래스)은 갈래와 멈춤 조건을 적었다. 판·API 는 스펙에 있는 것만 썼고, 확인하지 못한 것(`TestHttp` 비동기 꼴, `nullable` 꼴, chunk 이름, Flyway 키)은 「구현 때 확인」으로 남겼다.
3. **이름 일치**: `MenuInput`·`MenuItem`·`MenuList`(Task 2) ↔ 생성 타입(Task 6), `MenuNode`·`Menus`(Task 4) ↔ `SiteMenu`(Task 5), `MAX_MENUS`·`TREE_LOCK`·`parentError`(Task 2·3), `LoadFailed`(Task 7), `menuRows`(Task 6)를 맞췄다. `APP_ONLY` 는 Task 1(`MigrationTest`)과 Task 4(`MenusApiTest`)에 각각 둔다 — 시험 클래스 둘이 같은 일곱 값을 들고 있다(스펙 6.2).
4. **Review Focus**: 다섯 모두 스펙 13절에 없는 입력이고, 소유 Task 에 시험 이름이 있다(1·2·4 → Task 6, 3 → Task 8, 5 → Task 5).
5. **분량**: 코드 블록은 없고 시그니처·시험 이름·단언·명령만 적었다. 스펙 표(6.2·11·14절)는 절 번호로 가리켰다.
