# Phase 3-A1 커머스 게이팅·사이트 유형·사업자 정보·카테고리(FR-710·FR-711·FR-615 일부) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** cms 사이트의 운영 컨텍스트에는 커머스 처리기·빈이 존재하지 않고, shop 사이트에는 카테고리 관리(A-509)가 있다. 최고 관리자가 A-201 에서 유형을 바꾸면 운영 컨텍스트가 같은 포트에서 다시 뜬다. 사업자 정보 10칸은 유형과 무관하게 공개 바닥글에 나오고, shop 이면 의무 8칸의 빈 칸을 A-201 이 경고한다.

**Architecture:**
- 마이그레이션은 `V20__categories.sql` 하나다(`categories` 표, `product.manage` 와 operator 시드). **새 의존성은 없다.**
- 게이팅은 패키지째다. 커머스 코드는 모두 `dev.ondolithj.commerce` 아래에 있고 `CommerceModule` 하나가 스캔한다. `Launcher.startRunning` 이 컨텍스트를 띄우기 전에 JDBC 로 `site.type` 을 읽어 shop 일 때만 `CommerceModule` 을 소스로 더한다. 클래스마다 붙이는 조건 표시는 없다.
- 기동 점검 `GuardCheck.checkCommerce` 가 「`/api/shop/**`·`/api/admin/shop/**` ⇔ `commerce` 패키지」를 강제한다. 소스 검사 둘이 「커머스 안에 유형 검사 없음」과 「코어 → 커머스 import 는 `Launcher` 하나」를 지킨다.
- 전환 `POST /api/admin/site-type` 은 superuser·재인증 뒤 202 를 보내고, 컨텍스트마다 한 번만 도는 `Restart` 가 닫고 다시 띄운다. `/api/site.type` 은 DB 가 아니라 뜬 모드다.
- 새 백엔드 파일
  - `shared/SiteMode`, `shared/Restart`, `shared/Tree`(메뉴 판정을 옮김), `shared/Business`
  - `commerce/CommerceModule`, `commerce/catalog/CategoriesController`
  - `admin/SiteTypeController`
- 고치는 백엔드 파일: `Launcher`, `RunningApplication`, `auth/GuardCheck`, `auth/Permission`, `admin/MenusController`(판정 위임), `admin/SettingsController`(`business`), `ops/SiteController`(`type`·`business`), `shared/SiteName`(선택 칸), `shared/OperationLog`
- 프런트
  - `shared/lib/business.ts` 한 표를 바닥글·A-201 이 함께 쓴다.
  - `adminRoutes` 를 함수 `adminRoutes(shop)` 로 바꾸고, `AdminTree`·`AdminLayout` 이 `useSite()` 로 `shop: true` 항목을 거른다.
  - 관리자 커머스 화면은 lazy chunk 하나(`ShopScreen` → `features/admin/shop/index.tsx`)다.

**Tech Stack:** Spring Boot 4.1.2, Java 25, Spring Security 7.1.2, PostgreSQL 18, Flyway(Boot 관리 판), Jackson 3(`tools.jackson`), springdoc 3.2.0(시험 전용), React 19.3.1, React Router 8.5.1, TanStack Query 5.107.1, react-hook-form·zod, Vitest 5.1.0, Playwright 1.65.0. 판은 2-G 와 같고 바꾸지 않는다.

**Spec:** `docs/superpowers/specs/2026-12-10-phase3a1-shop-gating-design.md`(독립 검토 반영본, `a4b9cd5`)
- 결정 A1-1~A1-15, 2절 게이팅(2.2 ①~④, 2.3 점검·「점검이 보지 않는 것」, 2.4 전환 차례 8단계), 3절 API·`business` 칸 차례, 4절 V20, 5절 화면, 6절 작업 로그·재인증 분류, 7절 대조표·위협·위험, 8절 P3A1-1~20·변이 V1~V10·바뀌는 기존 시험, 9절 Task 나누기
- 승인 전 해석 R-1~R-18, 12절 「최종 보고 항목」
- 결정 문서 `docs/decisions.md` 「Phase 3 커머스 — 기획 결정」(CQ5·CQ12·CQ13·CQ15·CQ16)
- 개요 `docs/superpowers/specs/2026-12-10-phase3-commerce-overview.md` 3-A1 절
- 원문(읽기만): `ondolith/docs/19-screen-io.md` A-201·A-509, `13-*` A-201·A-509, `30-data-model.md` 「categories」, `internal/legal/terms.go`(사업자 키·라벨 순서)
- Task 에이전트는 실행 세션이 준 지침 파일과 ledger 를 먼저 읽는다.

**메모리 측정은 Phase 3 끝에 한 번 한다**(개요 6절). 이 계획에 측정 Task 는 없다.

## Global Constraints

이어받는 것(2-G 계획 Global Constraints 를 줄였다)
- 저장소는 PUBLIC 이다. 시험 주소는 소문자 `*@ondolith.test`, 비밀번호는 `AuthFixture.PASSWORD` 다. 시험 DB 비밀번호·카테고리 슬러그·사업자 값은 누가 봐도 시험 값이다(`p3a1-secret-pw`·`rt-cat`·「시험 상호」).
- TDD 로 한다. Red 를 눈으로 본 뒤 구현한다. 단언 완화·skip 은 금지다. 바뀌는 기존 시험은 해석 1 의 표에 있는 것뿐이다. **표 밖의 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.**
- **시험 이름은 글자로 시작한다**(`P3A1_…`·한글). 숫자로 시작하지 않는다.
- 시험 범위
  - Task 는 자기 Step 이 적은 클래스·파일만 돌린다. API 모양을 바꾸는 Task 는 `OpenApiFileTest` 도 함께 돈다.
  - 백엔드 전체는 묶음 A 끝(Task 3 Step 6)에서 한 번, 프런트·E2E 전체는 Task 5 에서 한 번 돈다.
  - **변이는 보안 논리에만 건다**(스펙 8.2 V1~V10, Task 4 의 XSS 하나). 문구·배치·화면 게이트(판정은 서버)에는 걸지 않는다. 처음부터 Green 인 보안 시험은 그 변이로 Red 를 한 번 본다.
  - **변이 원복에 `git checkout <파일>`·`git restore` 를 쓰지 않는다.** 변이 전 사본을 스크래치에 두고 되돌린 뒤 `cmp`·`git diff --stat` 로 본다.
- 무거운 작업(빌드·Testcontainers·브라우저)은 한 번에 하나만, `nice -n 19` 로 돌린다.
- 시험 명령
  - 백엔드: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test -Dtest='<클래스,…>'`
  - 프런트: `cd src/front && nice -n 19 npx vitest run <경로…>`, 그다음 `npm run typecheck`
  - 셸: `bash tests/html-sinks.test.sh`
  - **E2E 는 jar 를 먼저 빌드한다**: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B -DskipTests package` 뒤 `cd src/front && nice -n 19 npx playwright test <spec>`
- 시험 postgres 는 `TestPostgres`(127.0.0.1)다. 시험 HTTP 는 `127.0.0.1` 로 보낸다. 고정 포트는 `SwitchTest.freePort()`(루프백)로만 고른다.
- **시험 소스의 `dev.ondolithj.commerce` 아래에는 `@Component`·`@RestController`·`@Configuration` 을 두지 않는다.** shop 컨텍스트의 `@ComponentScan("dev.ondolithj.commerce")` 가 시험 클래스패스까지 스캔한다. 그 패키지의 시험 클래스·가짜 처리기는 애너테이션 없는 평범한 클래스다.
- 오류는 Problem Details 다. 422 는 `errors{칸: 문구}`(평평한 맵), `detail` 은 코드 상수다. **JSON 은 snake_case 다**(`parent_id`·`sort_order`·`reg_no`).
- 기록기를 부르는 처리기는 `@Transactional` 을 달지 않는다. 쓰기는 `TransactionTemplate`, 기록은 커밋 뒤다. **사업자 값은 어떤 로그에도 남기지 않는다**(키 이름만).
- **API 모양을 바꾸는 커밋은 그 커밋 안에서 맞춘다.** `OpenApiFileTest` 를 고쳐 돌린 뒤 `cd src/front && npm run gen:api` 로 `schema.d.ts` 를 다시 만든다. `OpenApiFileTest` 는 Task 2 부터 운영 컨텍스트를 shop 으로 띄운다(해석 9).
- Spring·React Router 의 동작이 계획의 추정과 다르면(스펙 13절) 구현 때 context7 로 확인하고 결과를 결과 줄에 적는다. 기억으로 쓰지 않는다.
- 작업 파일(빌드 출력·grep 결과·변이 사본)은 저장소 밖 스크래치에 두고, 끝나면 지운다.
- 커밋
  - 메시지는 Task 마다 적힌 `쇼핑몰 게이팅 N: …`(한국어)다. 커밋 전에 `bash scripts/check-public.sh <바뀐 파일>` 이 exit 0 이어야 한다. push 하지 않는다.
  - 트레일러는 실행 세션 지시가 우선한다.
  - Task 마다 커밋하고 ledger 에 한 줄: `Task N: complete (commit <hash>) — <돌린 클래스·통과 수>, 변이 <Red 수>/<건 수>, Ruling <있으면 한 줄>`.

3-A1 에서 정한 것
- 경로

  | 메서드·경로 | 표시 | 성공 | 오류(OpenAPI 응답 코드 집합) |
  |---|---|---|---|
  | `GET /api/admin/shop/categories` | `@AdminPermission(PRODUCT_MANAGE)` | 200 `CategoryList` | 200·401·403·429 |
  | `POST /api/admin/shop/categories` | 같음 | 201 `Created` | 201·400·401·403·409·422·429 |
  | `POST /api/admin/shop/categories/{id}` | 같음 | 204 | 204·400·401·403·404·422·429 |
  | `POST /api/admin/shop/categories/{id}/delete` | 같음 | 204 | 204·401·403·404·409·429 |
  | `POST /api/admin/site-type` | `@AdminPermission(SETTINGS_UPDATE)` + 재인증 + superuser | 202·204(본문 없음) | 202·204·400·401·403·422·429 |
  | `POST /api/admin/settings` | 그대로 | 그대로 204 | 그대로(422 설명에 `errors['business.<키>']`) |
  | `GET /api/site` | 그대로 | + `business`(끝 칸), `type` = 뜬 모드 | 그대로 |

- 레코드(OpenAPI 스키마 이름 = 레코드 이름)
  - `CategoriesController.CategoryItem(UUID id, String name, String slug, UUID parentId, int sortOrder)`, `CategoryList(List<CategoryItem> items)`
  - `CategoryInput(String name, String slug, UUID parentId, @Schema(implementation = Integer.class) BigDecimal sortOrder)` — 만들기
  - `CategoryUpdate(String name, UUID parentId, @Schema(implementation = Integer.class) BigDecimal sortOrder)` — 고치기, **`slug` 칸 없음**
  - `CategoriesController.Created(UUID id)` — `UsersController.Created` 는 `admin` 의 package-private 라 쓸 수 없다. 같은 이름·같은 칸이라 springdoc 이 한 스키마 `Created` 로 합친다(해석 5)
  - `SiteTypeController.SiteTypeInput(String type)` — 받을 칸은 이것 하나
  - `shared/Business(String name, String owner, String regNo, String salesNo, String address, String phone, String email, String privacyOn, String fax, String hours)` — 요청(`SettingsRequest` 끝 칸 `business`, 칸 `null` = 그대로)과 응답(`Site` 끝 칸, 없는 키 `""`)이 함께 쓴다
- 고정 문구(서버)
  - 모드 읽기 실패: `사이트 유형을 읽지 못했습니다(SQLState <값>)` — 원인 예외를 잇지 않는다(JDBC 주소·계정이 실릴 길을 없앤다)
  - 재기동 실패 로그: `사이트 유형을 바꿔 다시 띄우지 못했습니다. settings 의 site.type 을 되돌린 뒤 다시 시작하세요`
  - 점검: `<클래스#메서드>: 커머스 경로는 dev.ondolithj.commerce 안에만 둔다`, `<클래스#메서드>: commerce 패키지의 처리기는 /api/shop·/api/admin/shop 아래에만 둔다`
  - INFO: `사이트 유형 cms — 쇼핑몰이 아니라 등록하지 않은 API·권한: <키, …>`(키 사이 `, `)
  - 전환: 403 「사이트 유형은 「관리자」 역할만 바꿀 수 있습니다.」, 422 `errors.type` 「cms 또는 shop」
  - 카테고리: 404 「카테고리를 찾을 수 없습니다」, 409 「이미 사용 중인 주소입니다」, 409 「상품이나 하위 카테고리가 있는 카테고리는 삭제할 수 없습니다」, 422 `errors.parent_id` 「없는 상위 카테고리입니다」·「자기 자신이나 하위 카테고리를 상위 카테고리로 지정할 수 없습니다」·「카테고리는 10단계까지 둘 수 있습니다」. 이름은 `SiteName.error(raw, 100)`, 슬러그는 `Slug.error` 의 문구 그대로
  - 사업자: 「쓸 수 없는 문자가 있습니다」·「200자 이하」
- 작업 로그 동작: `CATEGORY_CREATE("category.create", "category")`·`CATEGORY_UPDATE(…)`·`CATEGORY_DELETE(…)`(요약 = DB 의 슬러그). 전환은 기존 `SETTINGS_UPDATE`(요약 `site.type=<새 값>`)·`SETTINGS_DENIED`(target_id `null`, 요약 `site.type superuser_only`)
- 상수: `Tree.MAX_DEPTH = 10`, `CategoriesController.CATEGORY_LOCK` = 새 long(메뉴 `TREE_LOCK` 4160283911507·테마 키·Flyway 키와 다름 — `grep -rn` 으로 겹침 0 을 결과 줄에 적는다)
- 3-A1 이 **하지 않는 것**: 스펙 0.3 그대로(상품·공개 쇼핑몰 화면·셋째 모드·전환의 409·대시보드 경고·자손 포함 목록·본문 상한 변경). 웹훅 경로는 3-E(스펙 10절).

## 스펙 해석(스펙이 침묵하거나 코드와 갈리는 곳 — 「Ruling 후보」는 사용자 확인 전)

1. **바뀌는 기존 시험**(스펙 8.3 — 단언 완화가 아니다). 결정 문서 「바뀐 기존 시험」에 옮긴다.

   | 시험 | 자리 | 바꿈 | Task |
   |---|---|---|---|
   | `LauncherTest` | :62 「미사용_권한_WARN_은_정해진_집합이다」 | cms·shop 두 시험으로 나눈다(P3A1-9) | 2 |
   | `MigrationTest` | :77 판 목록, :274 마지막 판, :146·215·243·255·301·333·413 권한 수 | `"20"` 을 더함, `"20"`, `"28"` → `"29"`. :150 editor 13 은 그대로 | 2 |
   | `admin/SystemApiTest` | :61 판 목록 | `"20"` 을 더함 | 2 |
   | `auth/MeTest` | :88·:91 `hasSize(28)`, :156 키 목록 | 29, `product.manage` 를 더함 | 2 |
   | `auth/ReauthTargetsTest` | :84 `start(false)`, `NOT_TARGETS`, `Ids`·`ids()`, `@BeforeAll`, `call` / `TARGETS` | shop 기동과 카테고리 셋(Task 2) / `POST /api/admin/site-type`(Task 3) — 해석 8 | 2·3 |
   | `OpenApiFileTest` | :56 기동, :69 경로 목록, 스키마 | shop 기동, 경로 넷, 새 스키마 | 2·3 |
   | `ops/SiteThemeApiTest` | :116 칸 목록 | 끝에 `"business"` | 3 |
   | `AdminLayout.test` | :20 `{adminRoutes}` | `{adminRoutes(false)}` | 5 |
   | `OplogPage.test` | — | 새 시험 하나(이름표 셋) | 5 |

   - 경로 목록의 자리(문자열 순서): `/api/admin/shop/categories`·`/api/admin/shop/categories/{id}`·`/api/admin/shop/categories/{id}/delete` 는 `/api/admin/settings` 뒤, 그다음 `/api/admin/site-type`, 그다음 `/api/admin/system`(`e` < `h` < `i` < `y`).
   - 그대로 지나야 하는 것(확인): `MenusApiTest`(판정 이동의 증거), `SettingsApiTest` 「본문의_다른_칸은_읽지_않는다」(:230 — 그 클래스는 :53 에서 `site.type=cms` 행을 넣는다), `AdminLayout.test` 메뉴 시험들(가짜 API 가 모르는 경로에 `/api/me` 몸을 준다 — `/api/site` 에 `type` 이 없어 shop 이 아니다), `AdminGate.test`(모든 경로 401 — site 실패는 shop 아님), `SwitchTest` 기존 둘(설치 본문이 이미 `site_type: shop` 이다 — :83), `GuardCheckTest` 기존 시험, `BoardReadMatrixTest`.
2. **shop 으로 띄우는 시험 길**(A1-15). `src/back/src/test/java/dev/ondolithj/TestShop.java`
   - `static void mark(String url, String user, String password)` — `Flyway.configure().dataSource(url, user, password).locations("classpath:db/migration").load().migrate()` 뒤 `INSERT INTO settings (key, value) VALUES ('site.type', 'shop') ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value`.
   - `AuthFixture.startShop(boolean secureCookies, String... extra)` = `pg.start()` → `TestShop.mark(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())` → `start(secureCookies, extra)`.
   - `commerce` 시험 패키지에 두지 않는다(Global Constraints).
3. **`Launcher` 의 모양**
   - `startRunning(config, args)`: ① `DriverManager.getConnection(config.dbUrl(), config.dbUser(), config.dbPassword())` 로 `SiteMode.read` — `SQLException` 이면 `IllegalStateException`(고정 문구, 원인 없음) ② 소스 `RunningApplication`(+ `CommerceModule` if SHOP) ③ 초기화기가 `siteMode`(SiteMode)·`restart`(Restart) 단일 빈을 등록 — `restart` 의 동작은 `() -> restartRunning(c, config, args)`(`c` 는 초기화기가 받은 그 컨텍스트).
   - `static void restartRunning(ConfigurableApplicationContext old, ConfigFile config, String[] args)` — `switchToRunning`(:111-119)과 같은 몸, 로그 문구만 「3-A1 에서 정한 것」. 실패하면 `exitHandler.accept(1)`.
   - `shared/Restart`: `public Restart(Runnable action)`, `public boolean request()` — 첫 호출만 `Thread.ofPlatform().name("ondolith-restart").daemon(false).start(action)` 하고 참, 그 뒤는 거짓(`AtomicBoolean`).
4. **`shared/SiteMode`**: `public enum SiteMode { CMS, SHOP; public String key(); public static SiteMode read(Connection c) throws SQLException }`. `key()` 는 `cms`·`shop`. 행 없음·`'shop'` 밖의 값 → CMS, SQLState `42P01` → CMS, 다른 `SQLException` 은 그대로 던진다.
5. **`Created`**: 해석 「3-A1 에서 정한 것」. springdoc 이 같은 짧은 이름을 합치는 것은 2-G 에서 확인한 동작이다(`UsersController.UserDisplayNameInput` 주석). 칸이 같아 합쳐도 모양이 같다. Task 2 Step 3 에서 `components/schemas/Created` 가 `id` 하나뿐임을 결과 줄에 적는다.
6. **`shared/Business`**: `static final List<String> KEYS`(원문 `terms.go` 순서: `name`·`owner`·`reg_no`·`sales_no`·`address`·`phone`·`email`·`privacy_on`·`fax`·`hours`), `static Business of(Map<String, String> settings)`(키 `business.<k>`, 없으면 `""`), `Map<String, String> byKey()`(KEYS 순서, 값은 `null` 일 수 있다). `SiteName` 에 `public static String optional(String raw)`(스펙 3절 2·3 — 보이지 않는 문자만이면 `""`)와 `public static Optional<String> optionalError(String raw, int max)`(4·6)를 더한다.
7. **Ruling 후보 — 유형 카드의 202·204**: `useSave` 의 성공 문구는 고정 문자열이고 `onSuccess` 는 `data` 만 받는다(`useSave.tsx:40-43`, 확인). 그래서 `send` 가 `{ ...r, data: r.response.status }` 로 상태를 `data` 에 싣는다. 성공 문구는 「사이트 유형 바꾸기를 요청했습니다」 하나다. `data === 202` 면 대기 화면, 204 면 `["site"]` 를 다시 읽는다(화면이 낡았다). 스펙 5.1 「204 는 알림 「이미 그 유형입니다」」를 이것으로 바꾼다 — 단추는 고른 값이 지금 유형과 같으면 꺼져 있어 204 는 낡은 화면에서만 난다. `useSave` 는 고치지 않는다.
8. **`ReauthTargetsTest`**
   - Task 2: `@BeforeAll` 이 `f = new AuthFixture().startShop(false)` 다. `NOT_TARGETS` 에 카테고리 POST 셋. `Ids` 끝에 `UUID category, UUID doomedCategory`, `@BeforeAll` 이 `INSERT INTO categories (name, slug) VALUES ('시험', 'rt-cat'), ('시험', 'rt-doomed-cat')`. `call`: 만들기는 슬러그 `rt-cat-` + `SEQ`, 고치기는 `category` 를 `{"name":"시험"}` 으로, 삭제는 `doomedCategory`.
   - Task 3: `TARGETS` 에 `POST /api/admin/site-type`, 본문은 **`{"type":"cms"}`** 다. fixture 가 shop 이라 다른 유형이어야 V5(재인증 줄 빼기)가 상태를 바꿔 Red 가 된다. 같은 유형이면 204 로 끝나 상태가 그대로라 V5 를 보지 못한다.
   - 「분류되지_않은_POST_가_있으면_잡아낸다」(:327)는 cms 그대로다.
9. **`OpenApiFileTest` 를 Task 2 에서 shop 으로**: 커머스 API 가 처음 생기는 커밋이 Task 2 다(「API 모양을 바꾸는 커밋은 그 안에서」). `Launcher.startRunning` 앞에 `TestShop.mark(pg.getJdbcUrl(), …)`. shop 의 경로는 cms 의 상위집합이다.
10. **전환 시험을 둘로 나눈다**: 재기동하는 202 는 같은 포트로 다시 떠야 해서 `SwitchTest`(고정 포트)에 둔다. 재기동하지 않는 403·204·422 는 `admin/SiteTypeApiTest`(`AuthFixture`, 포트 0)에 둔다. 그 클래스는 `@BeforeAll` 에서 `site.type=cms` 행을 넣는다(행이 없으면 같은 유형 요청도 UPSERT 가 행을 만들어 작업 로그가 남는다 — 「DB 값이 실제로 바뀜」의 귀결). V10 변이(superuser 판정 빼기)는 operator 요청이 202 로 실제 재기동을 걸어 그 클래스의 다음 시험이 깨질 수 있다 — 변이 실행에서는 operator 시험의 Red 만 본다.
11. **INFO 접기**(A1-5): `GuardCheck` 생성자에 `ObjectProvider<SiteMode> siteMode` 를 더한다. DataSource 갈래(운영 컨텍스트 — `siteMode` 빈이 늘 있다)에서 미사용 키를 둘로 가른다: 모드가 CMS 이고 `p.shop()` 인 키는 enum 순서로 모아 INFO 한 줄, 나머지는 지금처럼 WARN. 모을 키가 없으면 INFO 줄이 없다.
12. **`shared/Tree`**: `public static final int MAX_DEPTH = 10`, `public enum Problem { CYCLE, DEPTH }`, `public static Problem parentError(Map<UUID, UUID> parentOf, UUID id, UUID parentId)`(null = 문제 없음). 몸은 `MenusController.parentError`(:136-170) 그대로다. 메뉴는 `CYCLE` → 「자기 자신이나 하위 메뉴를 상위 메뉴로 지정할 수 없습니다」, `DEPTH` → `DEPTH` 상수로 바꿔 던진다. `MenusController.MAX_DEPTH`(:64)는 쓰는 곳이 없어지면 지운다(`ops/MenuController` 의 자기 상수는 그대로).
13. **`LoadFailed` 옮기기**: `App.tsx:59` 의 private `LoadFailed` 를 `shared/ui/LoadFailed.tsx` 로 옮겨 export 한다. `AdminLayout` 의 `ShopScreen` lazy 가 쓴다 — `App` 에서 가져오면 `App → AdminGate → AdminLayout → App` 고리가 생긴다.
14. **E2E 의 재인증**: `loginAdmin` 직후는 재인증 창이 열려 있어 전환이 비밀번호를 묻지 않는다. 재인증 대화 흐름은 Task 4 컴포넌트 시험이 본다. E2E 의 「재인증 비밀번호」 단계(스펙 P3A1-20 2)는 「창이 열린 상태의 전환」으로 읽는다.

## 스펙·결정의 자리 가정 정정(코드에서 확인)

| 가정 | 실제 | 이 계획 |
|---|---|---|
| 스펙 3절 `201 {id}(UsersController.Created)` | `UsersController` 는 `admin` 의 package-private 클래스다(:48) | `CategoriesController.Created`(해석 5) |
| 스펙 5.1 「204 는 알림 「이미 그 유형입니다」」 | `useSave` 성공 문구는 고정, `onSuccess(data)` 만(`useSave.tsx:40-43`) | 해석 7 Ruling 후보 |
| 스펙 5.2 바닥글이 `useSite` 를 읽음 | `SiteFooter` 는 prop(`name`·`layout`)만 받고 `PublicShell.tsx:47` 이 넘긴다 | `business` prop 을 더하고 `PublicShell` 이 `site.data?.business` 를 넘긴다 |
| 스펙 5.3 `lazy(... LoadFailed)` | `LoadFailed` 는 `App.tsx:59` 의 private 함수 | 해석 13 |
| 스펙 P3A1-4 「설치에서 shop 을 고르면」 | `SwitchTest.body` 가 이미 `site_type: shop` 이다(:83) | 기존 설치 도우미로 새 시험 하나 |
| 스펙 P3A1-6 「cms 에서 … shop 으로」 | 같은 이유로 설치 사이트가 shop 이다 | shop → cms → shop 순서로 두 방향을 본다 |
| 스펙 P3A1-20 「재인증 비밀번호」 | 로그인 직후 창이 열려 있다 | 해석 14 |

## Review Focus

완료 기준 시험이 직접 다루지 않는데 사람이 쓰다가 부딪힐 입력이다. 각 시험은 소유 Task 에 넣었다.

1. **보이지 않는 글자로 사업자 경고를 비켜 가기.** 상호에 `​`·` `·`\u0000` 만 넣으면 `""` 로 저장되어 shop 경고에 「상호」가 남아야 한다. 글자와 섞인 영폭 문자는 그대로 저장된다(R-18).
   - → Task 3 `SettingsApiTest` 「P3A1_10_보이지_않는_문자만이면_지움이고_섞인_영폭_문자는_그대로다」, Task 4 `SettingsPage.test` 「저장된_상호가_빈_문자열이면_경고에_상호가_있다」
2. **최고 관리자가 아닌 운영자가 유형 카드를 누른다.** 안내 한 줄이 늘 보이고, 누르면 서버 403 문구가 알림으로 보이며 대기 화면으로 가지 않는다.
   - → Task 4 「최고_관리자가_아니면_서버_403_문구가_알림이고_대기하지_않는다」
3. **DB 에 이미 고리가 있는 카테고리**(SQL 로 만든 `A→B→A`). 서버는 고리와 무관한 항목을 고칠 수 있고(`Tree` 방문 집합), 화면은 들여쓰기 계산이 멈춘다.
   - → Task 2 `TreeTest` 「DB_에_이미_있는_고리에서_멈추고_무관한_항목은_문제없다」, Task 5 `CategoriesPage.test` 「DB_에_고리가_있어도_목록이_멈추지_않고_그린다」
4. **재기동 대기 중의 연결 거부·5xx·시한.** 그동안은 「아직」이고, 60초가 지나면 「다른 관리자가 유형을 바꿨을 수 있습니다」를 담은 문구와 「다시 시도」가 보인다(스펙 5.1·M-6).
   - → Task 4 「대기_중_연결_실패와_5xx_는_아직이고_시한이_지나면_다른_관리자_안내와_다시_시도」
5. **`/api/site` 읽기 실패.** 관리자 셸이 비지 않고 나머지 메뉴·라우트는 그대로이며, 카테고리만 없다.
   - → Task 5 `AdminGate.test` 「site_읽기에_실패해도_관리_화면은_그대로이고_카테고리만_없다」

---

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리**
  - `git status` 가 깨끗하다.
  - `git branch --show-current` 는 `feat/phase3a1-shop-gating` 이다(이 계획 커밋 위에서 갈라짐). rebase·reset 하지 않는다.
- [ ] **Step 2: 번호·의존성**
  - `ls src/back/src/main/resources/db/migration | sort -V | tail -1` 이 `V19__user_fields.sql` 이다. 이 PR 이 `V20__categories.sql` 하나를 더한다.
  - `git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 가 PR 끝까지 비어 있어야 한다.
- [ ] **Step 3: 기준값** — 결정 문서 「Phase 2-G 구현 결과」의 숫자를 쓴다(`decisions.md:5144-5158`). 다시 재지 않는다.
  - 시험: 셸 322, 백엔드 1145, 프런트 858(64 파일), E2E 84
  - 묶음 크기: `index` 319.70 kB, `AdminGate` 91.95 kB

---

## 백엔드 — 묶음 A(Task 1~3)

### Task 1: 게이팅 뼈대 — 모드 읽기·패키지 등록·재기동 함수·누설 점검·소스 검사 (스펙 A1-1~A1-4·A1-6(`Restart`)·A1-15, 2.1~2.3, P3A1-1(빈 모듈)·3·4·5·8, 해석 2~4)

**Files:**
- Create
  - `src/back/src/main/java/dev/ondolithj/shared/SiteMode.java`, `shared/Restart.java`
  - `src/back/src/main/java/dev/ondolithj/commerce/CommerceModule.java` — `@Configuration @ComponentScan("dev.ondolithj.commerce")`, 몸 없음
  - 시험: `src/back/src/test/java/dev/ondolithj/TestShop.java`, `commerce/GatingTest.java`, `commerce/PlainProbe.java`(애너테이션 없는 클래스, 메서드 `m()`), `shared/SiteModeTest.java`, `shared/RestartTest.java`, `fixture/guard/ShopOutside.java`·`ShopOutsideConfig.java`
- Modify
  - `Launcher.java` — `startRunning`(:90-103), `restartRunning` 새로
  - `RunningApplication.java:14` — 제외 필터에 `dev\\.ondolithj\\.commerce\\..*`(정규식 둘을 `pattern = {…}` 로)
  - `auth/GuardCheck.java` — `checkCommerce`, `afterSingletonsInstantiated`(:65-72)에서 부른다
  - 시험: `auth/AuthFixture.java`(`startShop`), `auth/GuardCheckTest.java`, `LauncherTest.java`, `SwitchTest.java`

**Interfaces:**
- Consumes: `ConfigFile.dbUrl()`·`dbUser()`·`dbPassword()`, `Launcher.switchToRunning` 의 몸·`exitHandler`, `GuardCheck.check`·`checkAdminPaths` 의 꼴, `fixture.guard.AllowOutsideConfig`
- Produces
  - `SiteMode`(해석 4), `Restart`(해석 3), 단일 빈 이름 `siteMode`·`restart`
  - `static List<String> checkCommerce(Map<RequestMappingInfo, HandlerMethod> mappings)`(GuardCheck, package-private)
  - `TestShop.mark(String, String, String)`, `AuthFixture startShop(boolean, String...)`
  - `GatingTest` 도우미 `static long commerceHandlers(ConfigurableApplicationContext)`(모든 `RequestMappingHandlerMapping` 의 `HandlerMethod` 가운데 `ClassUtils.getUserClass(beanType)` 패키지가 `dev.ondolithj.commerce` 이거나 그 아래), `static long commerceBeans(ConfigurableApplicationContext)`(`getBeanDefinitionNames` 의 `ctx.getType(n)` 이 같은 패키지) — Task 2 가 쓴다

- [ ] **Step 1: 실패하는 시험**
  - `SiteModeTest`(`@Container TestPostgres` — `GuardCheckTest` 꼴)
    - 「P3A1_4_표가_없으면_CMS_이고_행이_없어도_CMS」 — 빈 DB → CMS, Flyway 뒤 행 없음 → CMS
    - 「P3A1_4_shop_만_SHOP_이고_대소문자_공백_빈_값은_CMS」 — `'shop'` → SHOP, `'SHOP'`·`'shop '`·`''`·`'cms'` → CMS
    - 「표_없음이_아닌_SQL_오류는_던진다」 — 닫힌 `Connection` → `SQLException`
  - `RestartTest` 「P3A1_8_두_번_불러도_동작은_한_번이고_둘째는_거짓이며_비데몬_스레드다」 — 동작이 `CountDownLatch` 를 내리고 `Thread.currentThread()` 의 `isDaemon()`·이름을 적는다. 첫 `request()` 참, 둘째 거짓, 5초 안에 latch, 수 1, 데몬 거짓, 이름 `ondolith-restart`
  - `GuardCheckTest`
    - 「checkCommerce_는_패키지_밖의_커머스_경로를_문제로_낸다」 — `ClassLevel`(이 시험 클래스의 중첩 클래스) 처리기에 `/api/shop`·`/api/shop/x`·`/api/admin/shop/x` 각각 → 문구에 `커머스 경로는 dev.ondolithj.commerce 안에만 둔다`
    - 「checkCommerce_는_패키지_안의_비커머스_경로를_문제로_낸다」 — `PlainProbe` 에 `/api/x`·`/api/shopping` → `commerce 패키지의 처리기는 /api/shop·/api/admin/shop 아래에만 둔다`. `/api/shop/x`·`/api/admin/shop/y` → 문제 없음
    - 「checkCommerce_는_접두만_닮은_경로를_문제로_보지_않는다」 — `ClassLevel` 에 `/api/shopping`·`/api/admin/shopping` → 빈 목록
    - 「패키지_밖의_커머스_경로_처리기를_더하면_운영_기동이_멈춘다」(V4 의 Red 자리) — `AuthFixture other = new AuthFixture()`; `assertThatThrownBy(() -> other.start(false, "--spring.main.sources=fixture.guard.ShopOutsideConfig")).hasStackTraceContaining("커머스 경로는 dev.ondolithj.commerce 안에만 둔다").hasStackTraceContaining("ShopOutside#probe")`; `finally other.close()`
      - `ShopOutside`: `@RestController`, `@PublicApi @GetMapping("/api/shop/probe") public Map<String, Object> probe()`. `ShopOutsideConfig`: `@Configuration @Import(AllowOutsideConfig.class)` + `@Bean ShopOutside`. 허용 빈이 없으면 `check` 가 먼저 멈춰 V4 가 Green 으로 남는다(스펙 2.2 ④)
  - `GatingTest`(cms 는 `new AuthFixture().start(false)`, shop 은 `startShop(false)` — 둘 다 `@BeforeAll`)
    - 「P3A1_1_cms_에는_커머스_처리기와_빈이_없고_shop_에는_CommerceModule_이_있다」 — cms 0·0, shop 의 `commerceBeans` ≥ 1 이고 `CommerceModule` 타입 빈이 있다(처리기 수는 Task 2 가 ≥ 4 로 올린다)
    - 「P3A1_3_commerce_소스에는_유형_검사가_없다」 — `src/main/java/dev/ondolithj/commerce/**/*.java` 에 `site.type`·`SiteMode` 0(시험 작업 디렉터리 `src/back` 기준 `Path.of("src/main/java/…")`)
    - 「P3A1_3_코어에서_commerce_를_import_하는_파일은_Launcher_하나다」 — `src/main/java/dev/ondolithj/**/*.java` 가운데 `commerce/` 밖이고 `import dev.ondolithj.commerce` 줄이 있는 파일 이름 집합 = `{"Launcher.java"}`
  - `LauncherTest` 「P3A1_5_모드_읽기의_연결이_실패하면_운영_컨텍스트를_띄우지_않고_출력에_DB_비밀번호와_JDBC_주소가_없다」(`OutputCaptureExtension`)
    - `ConfigFile` 의 주소 `jdbc:postgresql://127.0.0.1:<SwitchTest.freePort()>/p3a1`, 비밀번호 `p3a1-secret-pw`
    - `Launcher.current()` 를 적어 둔다 → `startRunning` 이 던지고 메시지에 `사이트 유형을 읽지 못했습니다` → `Launcher.current()` 가 그대로
    - 캡처 출력과 예외의 전체 스택 문자열(`StringWriter` + `printStackTrace`)에 `p3a1-secret-pw`·주소 문자열이 없다
  - `SwitchTest` 「P3A1_4_설치에서_shop_을_고르면_첫_운영_컨텍스트가_shop_이다」 — `install(freePort(), newDb())` → `waitRunning` → `Launcher.current().getBean(SiteMode.class)` 가 SHOP 이고 `CommerceModule` 빈이 있다
- [ ] **Step 2: Red** — `-Dtest='SiteModeTest,RestartTest,GuardCheckTest,GatingTest,LauncherTest,SwitchTest'`. Expected: 클래스 없음(컴파일 실패) → 뼈대 뒤 `checkCommerce` 문제 0·기동 멈추지 않음·shop 빈 없음·import 집합 불일치.
- [ ] **Step 3: 구현 → Green** — 같은 명령. Expected: 실패 0. `GuardCheckTest`·`SwitchTest`·`LauncherTest` 의 기존 시험이 고치지 않고 지난다. 스펙 13절 Spring 추정 ①②(제외 필터가 소스 클래스에 걸리지 않음, 소스 클래스의 스캔은 바깥 필터와 무관)를 P3A1-1 결과로 결과 줄에 사실로 적는다.
- [ ] **Step 4: 변이**(하나씩, 되돌린 뒤 `cmp`)
  - V1 `RunningApplication` 의 commerce 제외 정규식 빼기 → P3A1-1 Red(cms 에 `CommerceModule` 빈)
  - V2 `Launcher` 가 모드와 무관하게 `CommerceModule` 을 더함 → P3A1-1 Red
  - V3 `SiteMode.read` 가 모르는 값(그리고 `42P01`)을 SHOP 으로 → `SiteModeTest` Red
  - V4 `afterSingletonsInstantiated` 의 `checkCommerce` 호출 빼기 → 「패키지_밖의_커머스_경로_처리기를_더하면…」 Red(기동이 뜬다)
  - V7 모드 읽기 실패 문구에 `config.dbUrl()` → P3A1-5 Red
  - V8 `checkCommerce` 앞 방향 조건 빼기 → 단위 「…패키지_밖의…」 Red + 기동 시험 Red
  - V9 `checkCommerce` 뒤 방향 조건 빼기 → 단위 「…패키지_안의…」 Red
- [ ] **Step 5: 커밋** `쇼핑몰 게이팅 1: 기동 전 site.type 읽기(SiteMode, 표 없음·모르는 값은 cms), commerce 패키지째 등록(CommerceModule — shop 일 때만 소스), 컨텍스트당 한 번 재기동 Restart, 기동 점검 checkCommerce(경로 ⇔ 패키지), 소스 검사 둘, 시험의 shop 기동 길` + ledger 줄

### Task 2: V20·`product.manage`·INFO 접기·트리 판정 이동·A-509 카테고리 API (스펙 A1-5·A1-10~A1-13, 3절 카테고리 행·판정 순서, 4절, 6절, P3A1-1(처리기)·2·9·13~17, 해석 1·5·8·9·11·12, Review Focus 3)

**Files:**
- Create
  - `src/back/src/main/resources/db/migration/V20__categories.sql`(스펙 4절 SQL 그대로)
  - `src/back/src/main/java/dev/ondolithj/shared/Tree.java`
  - `src/back/src/main/java/dev/ondolithj/commerce/catalog/CategoriesController.java`(package-private)
  - 시험: `shared/TreeTest.java`, `commerce/catalog/CategoriesApiTest.java`
- Modify
  - `auth/Permission.java` — 칸 `shop`, 4인자 생성자, `shop()`, 끝에 `PRODUCT_MANAGE("product.manage", false, false, true)`. 기존 28행은 손대지 않는다(3인자 생성자가 `false` 로 넘긴다)
  - `auth/GuardCheck.java` — 생성자에 `ObjectProvider<SiteMode>`, INFO 접기(해석 11, :77-79)
  - `admin/MenusController.java` — `parentError` 를 `Tree.parentError` 위임으로(해석 12)
  - `shared/OperationLog.java` — `CATEGORY_*` 셋(:34 `MENU_*` 뒤)
  - 시험: 해석 1 표의 Task 2 행 전부, `commerce/GatingTest.java`
- 생성 파일: `src/front/openapi.json`·`src/front/src/shared/api/schema.d.ts`

**Interfaces:**
- Consumes: Task 1 의 `SiteMode`·`AuthFixture.startShop`·`TestShop.mark`·`GatingTest.commerceHandlers`·`commerceBeans`, `Slug.error(String)`, `SiteName.error(String, int)`·`strip`, `FieldErrors`, `Refused`, `OperationLog.record(Actor, Action, String targetId, String summary, String ip)`, `ClientIp.of`, `MenusController.sortOrder` 의 꼴(`intValueExact`, 없으면 0)
- Produces
  - `Permission.shop()`, `Permission.PRODUCT_MANAGE`
  - `Tree`(해석 12)
  - `CategoriesController` — 레코드·경로·문구는 「3-A1 에서 정한 것」, `static final long CATEGORY_LOCK`, `static final String NOT_FOUND`
  - `OperationLog.Action.CATEGORY_CREATE`·`CATEGORY_UPDATE`·`CATEGORY_DELETE`
  - `CategoriesApiTest` 도우미 `static UUID category(String name, String slug, UUID parentId)`(SQL INSERT), `@AfterEach` 가 `TRUNCATE categories` 로 지운다(자기 참조 RESTRICT 라 한 문장 `DELETE` 는 행 차례에 따라 23503 이 날 수 있다. 3-A1 에는 `categories` 를 가리키는 다른 표가 없어 TRUNCATE 가 된다)

- [ ] **Step 1: 실패하는 시험**
  - `TreeTest`(메뉴 문구와 무관)
    - 「자기_자신과_자손을_상위로_하면_CYCLE」
    - 「뿌리부터_10단계는_null_이고_11단계는_DEPTH」 — 추가(`id == null`)와 옮김 둘 다
    - 「높이_3_서브트리를_깊이_8_아래로_옮기면_DEPTH」
    - Review Focus 3 「DB_에_이미_있는_고리에서_멈추고_무관한_항목은_문제없다」 — `parentOf` 에 `A→B→A`, 무관한 `C` 를 맨 위로 → null, `C` 를 `A` 아래로 → `DEPTH`(사슬 A → B → A 에서 방문 집합이 끊는다 — `MenusController:141-145` 와 같은 몸, `@Timeout(5)`)
  - `CategoriesApiTest`(`startShop`. 로그인: admin(superuser), operator(시드), editor, 익명)
    - 「P3A1_13_칸_검사는_422_이고_행이_없다」 — 이름 `""`·`"   "`·101자 → `errors.name`, 슬러그 `Abc`·`-a`·101자·`admin`·`shop` → `errors.slug`, `sort_order` `1.5`·`2147483648` → `errors.sort_order`, 없는 상위 UUID → `errors.parent_id` 「없는 상위 카테고리입니다」. 매번 행 증분 0
    - 「P3A1_13_수정_본문의_slug_는_읽지_않는다」 — `{"name":"새 이름","slug":"other"}` → 204, DB 슬러그 그대로
    - 「P3A1_13_같은_슬러그는_409_이고_동시에_만들면_하나만_201」 — 409 「이미 사용 중인 주소입니다」. 동시 둘(`CompletableFuture`)은 201 하나·409 하나, 행 하나
    - 「P3A1_13_없는_id_와_UUID_가_아닌_경로는_404」 — 수정·삭제, `abc` 도 404
    - 「P3A1_14_익명_401_editor_403_operator_와_superuser_는_된다」 — 네 경로. editor 403 은 행·기록 증분 0
    - 「P3A1_14_성공마다_category_한_행이고_요약은_슬러그_거절은_행이_없다」 — target_type `category`, target_id 는 id
    - 「P3A1_15_자기_자신과_자손을_상위로_하면_422」(순환 문구), 「P3A1_15_십_단계_사슬은_201_열한_번째는_422」(깊이 문구 — **만들기도** 막는다), 「P3A1_15_높이_3_서브트리를_깊이_8_아래로_옮기면_422」
    - 「P3A1_15_동시에_A_를_B_아래로_B_를_A_아래로_보내면_하나만_204_이고_순환이_없다」 — `MenusApiTest:754` 꼴(원시 연결이 `pg_advisory_xact_lock(CATEGORY_LOCK)` 을 쥔 동안 HTTP 둘 → `f.awaitLockWaiters(2)` → 놓기), `@Timeout(90)`
    - 「P3A1_16_하위가_있으면_409_이고_두_행이_그대로_잎은_204_없는_id_는_404」 — 409 문구 고정. 결과 줄에 실제 SQLState(`23503`·`23001`)를 적는다(스펙 13절)
    - 「P3A1_17_목록은_질의_하나이고_sort_order_created_at_id_순이며_평면이다」 — 행 1개·30개에서 `reads("%FROM categories ORDER BY%")` 증분이 같고 1(`PostsApiTest.reads`(:172 — `pg_stat_statements`)와 같은 몸을 이 클래스에 둔다). 같은 `sort_order` 는 `created_at`, 그다음 `id`
  - `GatingTest`
    - P3A1-1 단언을 올린다: shop 의 `commerceHandlers` ≥ 4
    - 「P3A1_2_cms_에서는_익명_관리자_GET_과_토큰을_실은_POST_모두_404_이고_몸은_경로_치환_뒤_지어낸_경로와_같다」 — 몸에서 `admin/shop/categories`·`admin/shop/nope-3a1` 을 `{p}` 로 바꾼 뒤 같은 문자열(스펙 2.2). 달라지면 단언을 줄이지 않고 멈춰 보고한다
    - 「P3A1_2_shop_에서는_익명_401_superuser_GET_200_POST_201」
  - `LauncherTest`(해석 1) — 「P3A1_9_cms_기동은_미사용_권한_WARN_이_없고_INFO_한_줄에_product_manage」(출력에 `사이트 유형 cms — 쇼핑몰이 아니라 등록하지 않은 API·권한: product.manage` 한 줄, WARN 집합 빈 값), 「P3A1_9_shop_기동은_WARN_도_INFO_줄도_없다」(`startShop`)
  - `MigrationTest` 「V20_이_categories_와_product_manage_를_심고_operator_에만_준다」 — `target("20")`, operator 에 `product.manage`, editor 에 없음, `parent_id = id` 행 INSERT 는 23514, 슬러그 `A` 는 23514. 그 밖은 해석 1
  - `MeTest`·`SystemApiTest`·`ReauthTargetsTest`(해석 8 의 Task 2 몫)·`OpenApiFileTest`(해석 9, 경로 셋, `CategoryList`(`items`)·`CategoryItem`(`id, name, slug, parent_id, sort_order`)·`CategoryInput`(`name, slug, parent_id, sort_order`)·`CategoryUpdate`(`name, parent_id, sort_order`), `Created`(`id`))
- [ ] **Step 2: Red** — `-Dtest='TreeTest,CategoriesApiTest,GatingTest,LauncherTest,MigrationTest,MeTest,SystemApiTest,ReauthTargetsTest'`. Expected: `Tree` 없음(컴파일) → 경로 404·판 목록·권한 수 불일치·INFO 줄 없음.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `MenusApiTest,GuardCheckTest,OpenApiFileTest`, `gen:api`·`typecheck`. Expected: 실패 0. **`MenusApiTest` 는 고치지 않고 지난다.** `Created` 스키마가 `id` 하나임과 `CATEGORY_LOCK` 겹침 0 을 결과 줄에 적는다.
- [ ] **Step 4: 변이**
  - V6 카테고리 처리기 넷 가운데 목록의 `@AdminPermission(PRODUCT_MANAGE)` → `@RequiresPermission(ADMIN_ACCESS)` → P3A1-14 Red(editor 200)
- [ ] **Step 5: 커밋** `쇼핑몰 게이팅 2: V20 categories·product.manage(operator), Permission 의 쇼핑몰 전용 칸과 cms INFO 한 줄, 트리 판정을 shared/Tree 로(메뉴 동작 그대로), A-509 카테고리 API 넷(깊이 10·순환·RESTRICT 409·슬러그 불변), category.* 작업 로그, 재인증 분류·OpenAPI 를 shop 기동으로` + ledger 줄

### Task 3: 유형 전환·`/api/site` 의 모드와 사업자 정보·A-201 사업자 저장 + 백엔드 전체 (스펙 A1-6~A1-9, 2.4, 3절 전환·`business` 행과 칸 차례, 6절, P3A1-6·7·10, 해석 6·8·10, Review Focus 1)

**Files:**
- Create
  - `src/back/src/main/java/dev/ondolithj/admin/SiteTypeController.java`(package-private)
  - `src/back/src/main/java/dev/ondolithj/shared/Business.java`
  - 시험: `admin/SiteTypeApiTest.java`
- Modify
  - `ops/SiteController.java` — `Site` 의 `type` 을 `siteMode.key()` 로(:63), `IN` 목록에 키 열(:55-57), 끝 칸 `Business business`
  - `admin/SettingsController.java` — `SettingsRequest` 끝 칸 `Business business`, 칸 검사(:94-101)에 `business.<키>`, `values`(:112-122)에 KEYS 순서로 `business.<키>` → `SiteName.optional` — **`byKey()` 의 값이 `null` 인 칸은 건너뛴다**(`SiteName.optional(null)` 은 `""` 라 넣으면 보내지 않은 칸이 지워진다 — `SiteName.java:24-25`), `ponytail:`(:35-36)를 「사업자 정보는 공개라 `/api/site` 가 낸다. 비공개 칸(Turnstile 등)이 생기면 그때 관리 GET」으로
  - `shared/SiteName.java` — `optional`·`optionalError`
  - 시험: `admin/SettingsApiTest`, `shared/SiteNameTest`, `ops/SiteThemeApiTest`(:116), `auth/ReauthTargetsTest`(TARGETS), `SwitchTest`, `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 1 의 `siteMode`·`restart` 빈, `MailController.save` 의 차례(:172-179), `SettingsController.UPSERT`(:48-53 — `private` 를 떼어 같은 `admin` 패키지에서 그대로 쓴다), `InstallController` 의 202 쓰기(:58-62), `Reauth.require`, `OperationLog`
- Produces
  - `SiteTypeController`: `ResponseEntity<Void> change(@RequestBody SiteTypeInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request, HttpServletResponse response)` — 차례는 스펙 2.4 의 1~8. 202 는 `setStatus(202)`·`setContentLength(0)`·`Connection: close`·`flushBuffer()` 뒤 `restart.request()` 하고 `null` 을 돌려준다(`InstallController` 꼴)
  - `Business`·`SiteName.optional`·`optionalError`(해석 6)
  - `Site(…, boolean signupClosed, Business business)` — JSON `business`

- [ ] **Step 1: 실패하는 시험**
  - `SiteNameTest` 「선택_칸은_보이지_않는_문자만이면_빈_값이고_섞인_제어_문자와_200자_초과는_오류」 — `optional`: `"  a  "` → `"a"`, `"​"`·`"\u0000"`·`"   "` → `""`, `"a​b"` 그대로. `optionalError`: `"a\u0000b"`·`"a\nb"` → 「쓸 수 없는 문자가 있습니다」, 201자 → 「200자 이하」, 200자·`""`·`null` → 없음
  - `SiteTypeApiTest`(`AuthFixture` cms, `@BeforeAll` 에서 `site.type=cms` 행 — 해석 10)
    - 「P3A1_6_재인증_창_밖은_403_이고_DB_와_컨텍스트가_그대로다」 — `f.reauthAt(http, null)` → 403 재인증 `type`, `site.type` 그대로, `Launcher.current()` 가 `f.ctx`
    - 「P3A1_6_operator_는_창이_열려도_403_이고_settings_denied_한_행이며_재기동이_없다」 — 시드 operator(로그인 직후 창 열림) `{type:"shop"}` → 403 `detail` 고정 문구, 작업 로그 `settings.denied settings null site.type superuser_only` 한 행, `site.type` 그대로, 1초 뒤 `f.ctx.isActive()`·`Launcher.current() == f.ctx`
    - 「P3A1_6_같은_유형은_204_이고_작업_로그와_재기동이_없다」 — superuser `{type:"cms"}`
    - 「P3A1_6_type_이_cms_shop_밖이면_422」 — `"x"`·`"SHOP"`·`null`·칸 없음 → 422 `errors.type` 「cms 또는 shop」, 행·기록 증분 0
    - 「P3A1_7_api_site_type_은_뜬_모드이고_SQL_로_바꿔도_그대로다」 — `UPDATE settings SET value = 'shop' WHERE key = 'site.type'` 뒤 `/api/site.type` = `cms`. `finally` 에서 되돌린다
  - `SwitchTest` 「P3A1_6_유형을_바꾸면_같은_포트에_새_컨텍스트가_뜨고_세션과_카테고리가_남는다」(`@Timeout(180)`)
    - `install(port, db)`(shop) → `waitRunning` → admin 로그인(`AuthFixture.loginBody`) → 새 DB 에 SQL 로 카테고리 한 행(`jdbc(db)`, 사용자 `app`)
    - `{type:"cms"}` → 202 → 새 도우미 `static boolean waitType(TestHttp http, String type, int seconds)`(1초 간격, 연결 실패·5xx 는 다시) → GET `/api/admin/shop/categories` 404, 카테고리 행 그대로, 작업 로그 `settings.update` 요약 `site.type=cms` 한 행, `Launcher.current()` 가 바뀌었다
    - `{type:"shop"}` → 202 → `waitType(…, "shop", 60)` → **같은 세션 쿠키로** GET 200 이고 그 행이 있다
  - `SettingsApiTest`
    - 「P3A1_10_사업자_칸을_저장하고_지우고_빠지면_그대로이며_api_site_에_나온다」 — `business` 열 칸 저장 → `/api/site.business` 가 같다, `{"business":{"phone":""}}` → `phone` 만 `""`, `business` 빠짐 → 그대로. 없는 키는 `""`
    - 「P3A1_10_201자와_글자_사이_제어_문자는_422_이고_아무_키도_저장되지_않는다」 — `reg_no` 201자 → `errors["business.reg_no"]` 「200자 이하」, `name` `a\u0000b`·`a\nb` → 「쓸 수 없는 문자가 있습니다」. 함께 보낸 다른 칸·`site.name` 도 저장되지 않는다. 200자는 204
    - Review Focus 1 「P3A1_10_보이지_않는_문자만이면_지움이고_섞인_영폭_문자는_그대로다」 — `name` `​`·`\u0000`·`"   "` → DB `""`, `"a​b"` 그대로
    - 「P3A1_10_작업_로그_요약은_바뀐_키_이름뿐이고_값이_없으며_같은_값은_행이_없다」 — 요약 `business.name,business.phone`(KEYS 순서), `operation_logs` 행 어디에도 값 글자가 없다, 같은 본문 다시 → 증분 0
  - `SiteThemeApiTest` :116 끝에 `"business"`. `ReauthTargetsTest` TARGETS(해석 8). `OpenApiFileTest`: `/api/admin/site-type`(응답 집합은 「3-A1 에서 정한 것」), `SiteTypeInput`(`type`), `Business`(열 칸 snake_case), `Site` 끝 칸 `business`, `SettingsRequest` 끝 칸 `business`, settings 422 설명에 `business`
- [ ] **Step 2: Red** — `-Dtest='SiteNameTest,SiteTypeApiTest,SettingsApiTest,SiteThemeApiTest,ReauthTargetsTest,SwitchTest'`. Expected: 경로 404(분류 시험은 키 없음)·`business` 칸 없음·`/api/site.type` 이 DB 값.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `OpenApiFileTest`, `gen:api`·`typecheck`. Expected: 실패 0. 「본문의_다른_칸은_읽지_않는다」가 그대로 지난다.
- [ ] **Step 4: 변이**(하나씩)
  - V5 `SiteTypeController` 의 `reauth.require` 줄 빼기 → `ReauthTargetsTest` 「대상은_창이_닫히면…」 Red + 「P3A1_6_재인증_창_밖은…」 Red(해석 8 — 본문이 다른 유형이라 상태가 바뀐다. 그 클래스는 재기동으로 뒤 시험이 깨질 수 있다 — Red 만 본다)
  - V10 `actor.superuser()` 판정 빼기 → 「P3A1_6_operator_는…」 Red(해석 10)
- [ ] **Step 5: 커밋** `쇼핑몰 게이팅 3: 유형 전환 POST /api/admin/site-type(superuser·재인증, 202 뒤 같은 포트 재기동, 같은 유형 204), /api/site 의 type 은 뜬 모드·business 열 칸, A-201 사업자 저장(선택 칸 정규화·200자·키 이름만 기록)` + ledger 줄
- [ ] **Step 6: (묶음 A 끝) 셸 + 백엔드 전체**
  - `for t in tests/*.test.sh; do bash "$t" || exit 1; done`
  - `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test`
  - Expected: 실패 0. 숫자를 적는다(기준 1145 + 새 시험). 해석 1 표 밖의 실패는 고치기 전에 멈추고 보고한다. Testcontainers 잔여 0 을 확인한다.

---

## 프런트·마감 — 묶음 B(Task 4~5)

### Task 4: 사업자 표·바닥글·A-201 사업자 절·경고·「사이트 유형」 카드와 대기 (스펙 5.1·5.2, P3A1-11·12, 해석 7, Review Focus 1·2·4)

**Files:**
- Create: `src/front/src/shared/lib/business.ts`, `business.test.ts`
- Modify
  - `src/front/src/features/site/SiteFooter.tsx`(`business` prop), `features/site/PublicShell.tsx:47`(넘김)
  - `src/front/src/features/admin/SettingsPage.tsx` — 사업자 절(기존 폼 안), 경고, 같은 파일 안 `SiteTypeCard` 부품과 대기 훅 `useTypePoll`
- 시험(Modify): `features/site/SiteFooter.test.tsx`, `features/site/PublicShell.test.tsx`, `features/admin/SettingsPage.test.tsx`

**Interfaces:**
- Consumes(`schema.d.ts`, Task 3): `Site.business`·`Business`·`SettingsRequest.business`, 경로 `/api/admin/site-type`. `useSave`·`ConfirmButton`·`useSite`·`useNotice`
- Produces
  - `export type BusinessKey = "name" | "owner" | "reg_no" | "sales_no" | "address" | "phone" | "email" | "privacy_on" | "fax" | "hours"`
  - `export const BUSINESS: readonly { key: BusinessKey; label: string; required: boolean }[]` — 라벨 상호·대표자명·사업자등록번호·통신판매업신고번호·주소·전화번호·이메일·개인정보관리책임자·팩스·업무시간, 앞 여덟이 `required`
  - `export function missingRequired(b: Partial<Record<BusinessKey, string>> | undefined): string[]` — 빈(`""`·없음) 의무 칸의 라벨, 표 순서
  - `SiteFooter({ name, layout, business }: { name?: string; layout?: string; business?: Partial<Record<BusinessKey, string>> })`
  - `useTypePoll(target: "cms" | "shop" | null, o?: { intervalMs?: number; timeoutMs?: number }): { timedOut: boolean; retry(): void }` — 기본 1,000·60,000ms, `type === target` 이면 `window.location.assign("/admin/settings")`

- [ ] **Step 1: 실패하는 시험**
  - `business.test` 「의무_여덟_가운데_빈_칸의_라벨을_표_순서로」 — 팩스·업무시간은 세지 않는다
  - `SiteFooter.test` 「P3A1_11_값이_있는_칸만_원문_순서로_글자로_그리고_모두_비면_dl_이_없다」 — `dt`·`dd` 순서, 값 `<img src=x onerror=alert(1)>` 가 글자이고 `img` 요소 0, 이메일·전화가 링크 아님, 전부 `""` 면 `dl` 0
  - `PublicShell.test` 「P3A1_11_유형이_cms_여도_사업자_줄을_그리고_site_실패면_그리지_않는다」
  - `SettingsPage.test`
    - 「P3A1_12_shop_이고_상호_대표자명이_비면_두_라벨이_든_경고」 — 글자 「사업자 정보가 비어 있습니다: 상호, 대표자명 — 전자상거래법 표시 의무 항목입니다」
    - 「P3A1_12_팩스_업무시간만_비면_경고가_없다」, 「P3A1_12_cms_면_경고가_없다」
    - Review Focus 1 「저장된_상호가_빈_문자열이면_경고에_상호가_있다」
    - 「사업자_칸을_보내고_422_business_점_키는_그_칸_옆이다」 — 몸 `business` 열 칸, 서버 `errors["business.reg_no"]` 가 그 칸의 설명
    - 「유형_카드는_지금_유형을_글자로_보이고_같은_값이면_단추가_꺼지며_안내_한_줄이_늘_있다」
    - 「유형을_바꾸면_확인_대화의_문장_뒤_202_면_대기하고_type_이_바뀌면_새로_읽는다」 — 대화에 스펙 5.1 의 세 문장(shop → cms 일 때 셋째), 202 → `role="status"` 「사이트를 다시 띄우고 있습니다」, `/api/site` 가 요청 값을 내면 `location.assign("/admin/settings")`(spy)
    - Review Focus 4 「대기_중_연결_실패와_5xx_는_아직이고_시한이_지나면_다른_관리자_안내와_다시_시도」 — `intervalMs`·`timeoutMs` 를 작게 넘긴다. 연결 실패(throw)·503 동안 `assign` 0, 시한 뒤 스펙 5.1 의 시한 문구와 「다시 시도」, 누르면 다시 읽는다
    - 「재인증_403_이면_비밀번호를_묻고_다시_보낸다」 — 기존 `useSave` 흐름
    - Review Focus 2 「최고_관리자가_아니면_서버_403_문구가_알림이고_대기하지_않는다」 — 403 `{detail:"사이트 유형은 「관리자」 역할만 바꿀 수 있습니다."}` → `role="alert"` 에 그 글자, `status` 대기 없음
    - 「204_면_site_를_다시_읽는다」(해석 7)
- [ ] **Step 2: Red** — `cd src/front && nice -n 19 npx vitest run src/shared/lib/business.test.ts src/features/site/SiteFooter.test.tsx src/features/site/PublicShell.test.tsx src/features/admin/SettingsPage.test.tsx`. Expected: 모듈·칸·카드 없음.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `src/features/admin/ThemePreview.test.tsx`(바닥글 prop 이 선택이다), `npm run typecheck`, `bash tests/html-sinks.test.sh`. Expected: 실패 0. html-sinks 예외 표는 바뀌지 않는다.
- [ ] **Step 4: 변이**(보안만)
  - `SiteFooter` 의 `dd` 를 `dangerouslySetInnerHTML` 로 → P3A1-11 Red + html-sinks Red
- [ ] **Step 5: 커밋** `쇼핑몰 게이팅 4: 사업자 정보 표 하나(business.ts)로 공개 바닥글(값 있는 칸만, 글자로만)과 A-201 사업자 절·shop 미입력 경고, 「사이트 유형」 카드(안내 한 줄, 확인 대화, 202 대기 → 새로 읽기, 60초 시한)` + ledger 줄

### Task 5: ▶ 관리자 셸의 shop 게이트·카테고리 화면 chunk·A-509·작업 로그 이름표·E2E·문서·전체 시험 (스펙 A1-14, 5.3, P3A1-18~20, 해석 1·13·14, Review Focus 3·5, 「자리 가정 정정」 표)

**Files:**
- Create
  - `src/front/src/shared/ui/LoadFailed.tsx`(해석 13)
  - `src/front/src/features/admin/shop/index.tsx` — `export default function ShopScreen({ screen }: { screen: "categories" })`, 표 `{ categories: CategoriesPage }`
  - `src/front/src/features/admin/shop/CategoriesPage.tsx`, `CategoriesPage.test.tsx`
  - `src/front/e2e/shop-gating.spec.ts`
- Modify
  - `src/front/src/app/App.tsx`(:59 `LoadFailed` 를 가져다 씀)
  - `features/admin/AdminLayout.tsx` — `ADMIN_SCREENS` 의 선택 칸 `shop?: true`, `path`·`perm` 리터럴에 `"shop/categories"`·`"product.manage"`, 항목 `{ path: "shop/categories", name: "카테고리", perm: "product.manage", menu: true, shop: true, element: <ShopScreen screen="categories" /> }`(「테마」 뒤), `ShopScreen = lazy(() => import("./shop").catch(() => ({ default: () => <LoadFailed name="쇼핑몰 관리" /> })))`, `adminRoutes(shop: boolean)`, 메뉴 거르기 `s.menu && can?.[s.perm] === true && (!s.shop || shop)`(`shop = useSite().data?.type === "shop"`)
  - `features/auth/AdminGate.tsx` — `AdminTree` 가 `useSite()` 가 pending 이면 `null`, 끝나면 `adminRoutes(site.data?.type === "shop")`(실패는 shop 아님)
  - `features/admin/OplogPage.tsx`(:11 `ACTIONS` 에 셋)
  - 시험: `AdminLayout.test.tsx`(:20 + 새 시험), `features/auth/AdminGate.test.tsx`, `OplogPage.test.tsx`
  - `docs/decisions.md`, `docs/appendix-a.md`, `docs/appendix-b.md`, 스펙(Step 5)

**Interfaces:**
- Consumes: Task 2 의 `/api/admin/shop/categories…`·`CategoryItem`·`CategoryList`·`CategoryInput`·`CategoryUpdate`·`Created`, `MenusPage.tsx` 의 꼴(`useSave`·`LoadError`·zod 폼·`ConfirmButton`), E2E `installSite`·`loginAdmin`·`watch`(`stack.ts`)·`adminPost`(`mailbox.ts`)
- Produces
  - `export function adminRoutes(shop: boolean): ReactElement`
  - `export function LoadFailed({ name }: { name: string })`
  - `CategoriesPage()` — 쿼리 키 `["admin", "shop", "categories"]`

- [ ] **Step 1: 실패하는 시험**
  - `AdminGate.test`
    - 「P3A1_18_cms_면_카테고리_라우트가_없고_shop_모듈을_불러오지_않는다」 — `vi.mock("@/features/admin/shop", …)` 팩토리가 부른 수를 센다. `/api/site` `{type:"cms"}`, `can["product.manage"]` 참, `/admin/shop/categories` 로 들어가면 「찾을 수 없습니다」이고 팩토리 호출 0
    - 「P3A1_18_shop_이면_카테고리_화면이_뜬다」
    - Review Focus 5 「site_읽기에_실패해도_관리_화면은_그대로이고_카테고리만_없다」 — `/api/site` 500 → `/admin/settings` 가 뜨고 메뉴에 「카테고리」 없음
  - `AdminLayout.test` — :20 `adminRoutes(false)`, 새 「shop_이고_product_manage_면_카테고리_메뉴가_테마_뒤에_있다」(`/api/site` `{type:"shop"}`, `adminRoutes(true)`)
  - `CategoriesPage.test`
    - 「목록은_부모_사슬로_들여쓴_트리이고_이름은_글자다」 — 이름 `<b>x</b>` 가 글자
    - Review Focus 3 「DB_에_고리가_있어도_목록이_멈추지_않고_그린다」 — `A.parent=B`, `B.parent=A` 와 뿌리 `C` → 셋 모두 그린다(방문 집합)
    - 「만들기는_이름_주소_상위_순서를_보내고_목록을_다시_읽는다」 — 상위 선택지는 들여쓴 이름, 기본 「최상위」, 몸 `{name, slug, parent_id, sort_order}`
    - 「고치기_본문에_slug_가_없고_주소는_글자로만_보인다」
    - 「삭제는_확인_뒤_보내고_409_는_서버_문구」, 「422_는_그_칸_옆이다」
    - 「쿼리_키는_admin_shop_categories」 — `removeQueries({ queryKey: ["admin"] })` 뒤 캐시에 없다
  - `OplogPage.test` 「카테고리_동작_셋의_이름표」 — 「카테고리 추가」·「카테고리 수정」·「카테고리 삭제」
- [ ] **Step 2: Red** — `npx vitest run src/features/auth/AdminGate.test.tsx src/features/admin/AdminLayout.test.tsx src/features/admin/shop/CategoriesPage.test.tsx src/features/admin/OplogPage.test.tsx`. Expected: 모듈 없음·메뉴 없음·이름표 없음.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `src/app/App.test.tsx`·`src/features/admin/PageEditPageLoadFailed.test.tsx`(`LoadFailed` 이동), `npm run typecheck`, `bash tests/html-sinks.test.sh`. Expected: 실패 0. 변이는 없다(화면 게이트 — 막는 것은 서버).
- [ ] **Step 4: 빌드 출력(P3A1-19)과 E2E(P3A1-20)**
  - `cd src/front && nice -n 19 npm run build` → `grep -l 'api/admin/shop/categories' dist/assets/*.js` 가 파일 하나이고, 그 파일은 `dist/index.html` 이 싣는 진입 파일도 `AdminGate-*` 도 아니다. `index`·`AdminGate`·새 chunk 크기를 적는다. 「larger than 500 kB」 0줄
  - `e2e/shop-gating.spec.ts` 하나: 「cms 사이트에는 카테고리 메뉴가 없고, 상호를 넣으면 바닥글에 보이며, 쇼핑몰로 바꾸면 카테고리를 만들 수 있고, 다시 일반으로 바꾸면 메뉴가 사라지며, 320px 에서 가로 스크롤이 없다」
    - `installSite` 는 설치 폼 기본값 cms 로 설치한다(`InstallPage.tsx:19`, 확인 — 스펙 P3A1-20 1). `loginAdmin` → 메뉴에 「카테고리」 없음 → A-201 상호 「E2E 상호」 저장 → 공개 `/` 바닥글에 「E2E 상호」
    - 「사이트 유형」 카드에서 「쇼핑몰」 → 확인 → 대기 → 새로 읽힌 `/admin/settings`(해석 14 — 창이 열려 있어 비밀번호를 묻지 않는다)
    - 메뉴 「카테고리」 → 부모 「옷」(`clothes`)·자식 「셔츠」(`shirts`, 상위 옷) → 목록 들여쓰기. A-201 에 사업자 경고가 보인다
    - 「일반 사이트」로 되돌림 → 대기 → 메뉴에 「카테고리」 없음, `/admin/shop/categories` 는 「찾을 수 없습니다」
    - 320px 에서 `/admin/settings`·`/admin/shop/categories`·`/` 의 `scrollWidth - clientWidth ≤ 0`, CSP 예외 없음(`seen.check()`)
    - Red 확인: 메뉴 거르기에서 `(!s.shop || shop)` 를 빼면 첫 단언이 Red 다. 결과를 적고 되돌린다
  - 실행: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B -DskipTests package` 뒤 `cd src/front && nice -n 19 npx playwright test e2e/shop-gating.spec.ts e2e/admin.spec.ts e2e/install.spec.ts e2e/layout.spec.ts`. Expected: 실패 0. `admin.spec` 의 메뉴 배열은 cms 라 그대로 지난다
- [ ] **Step 5: 문서 정정**
  - 스펙 5.1 의 204 문장을 해석 7 로, 3절 `Created` 를 해석 5 로 고친다(「결과(3-A1)」 줄)
  - 스펙 P3A1-1~20 끝에 「결과(3-A1): <시험 이름>」 한 줄씩, 13절 미확인 넷(Spring 추정 ①②, RESTRICT SQLState, 404 몸, 202 빈 몸의 `useSave`)의 실제 결과
  - 부록 A FR-710·FR-711·FR-615(일부), 부록 B A-201·A-509
- [ ] **Step 6: 결정 문서** — `## Phase 3-A1 구현 결과 (<날짜>)` 절을 「Phase 3 커머스 — 기획 결정」 뒤에 둔다. 담는 것:
  - 기본 사실: Task 별 커밋, 마이그레이션 `V20__categories.sql` 하나, 새 의존성 없음(`git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 빈 값)
  - 스펙 R-1~R-18 과 이 계획 해석 7(Ruling 후보)의 실제 결과, 사실로 적을 것(Spring 추정, SQLState, 404 몸, `Created` 스키마, `CATEGORY_LOCK`)
  - 바뀐 기존 시험: 해석 1 의 표와 `git diff main...HEAD --numstat` 으로 삭제 줄이 있는 시험 파일 전부
  - 변이 결과: V1~V10 과 Task 4 XSS — Task 별 개수, 처음부터 Green 이던 것
  - 수치: 시험 숫자, 묶음 크기(`index`·`AdminGate`·새 chunk — 2-G 값과 견줌)
  - 대조: P3A1-1~20, Review Focus 다섯, 스펙 7절 대조표 행(새 행 「FR-710 — 커머스 경로는 cms 에 없다」 포함)
  - 최종 보고 항목(스펙 12절): R-3·R-15·R-16·R-17, 웹훅 경로 3-E
- [ ] **Step 7: 전체 시험·빌드**
  - `nice -n 19 mise run test`, `nice -n 19 mise run e2e`(jar 를 이 브랜치에서 다시 빌드), `cd src/front && nice -n 19 npm run build`
  - 셸·백엔드·프런트·E2E 의 통과·실패 숫자를 적는다. 기준은 셸 322, 백엔드 Task 3 Step 6 숫자, 프런트 858, E2E 84 다.
  - 백엔드는 `git diff --stat <Task 3 커밋> -- src/back` 이 비어 있으면 다시 돌리지 않고 그 사실을 적는다. 못 돌린 것은 「미실행」과 이유를 적는다.
  - 계획에 없던 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.
- [ ] **Step 8: 공개 점검** — `bash scripts/check-public.sh $(git diff --name-only main...HEAD)` exit 0, `git config user.email` 이 noreply, 스크래치·`dist/`·`test-results/` 정리
- [ ] **Step 9: 커밋** `쇼핑몰 게이팅 5: 관리자 셸의 shop 게이트(adminRoutes 함수화, site 실패는 shop 아님), 커머스 화면 chunk 하나·A-509 카테고리 화면, 작업 로그 이름표, E2E shop-gating.spec, 3-A1 구현 결과, 스펙 결과 줄·부록 A·B` + ledger 줄
- [ ] **Step 10: 완료 기준 대조** — P3A1-1~20 이 모두 시험 이름을 가진다. 빈 줄이 있으면 그 시험을 먼저 만든다.
- [ ] **Step 11: advisor** — 커밋한 뒤, 끝났다고 말하기 전에 부른다.
- [ ] **Step 12: PR 본문 초안**(주 세션에 넘긴다 — push·PR 은 사용자 승인 뒤). 반드시 넣는 것:
  - 맨 위 「사용자 확인 전」: R-3(새 모드 기동 실패 시 SQL 로만 복구), R-15(CQ5 장치 — 패키지째 소스), R-16(전환은 최고 관리자만, 화면은 안내 한 줄), R-17(cms 의 `product.manage` 노출), 웹훅 경로를 3-E 로, 그 밖의 R-n·해석 7
  - 마이그레이션 `V20__categories.sql`·새 의존성 없음 한 줄
  - 머지된 동작 변경: 유형 전환 = 몇 초 재기동(메일 큐·제한기 셈이 비워진다), cms 의 커머스 경로 부재, 사업자 정보 바닥글, A-509, 작업 로그 `category.*`
  - 묶음 크기 한 줄
  - 끝에 `🤖 Generated with [Claude Code](https://claude.com/claude-code)`

---

## 완료 기준 대조표 (스펙 8.1)

| 기준 | 시험 | Task |
|---|---|---|
| P3A1-1 구조 | `GatingTest` 「P3A1_1_…」(Task 2 가 처리기 ≥ 4 로) | 1·2 |
| P3A1-2 HTTP 부재 | `GatingTest` 「P3A1_2_…」 둘 | 2 |
| P3A1-3 누설 | `GatingTest` 소스 검사 둘, `GuardCheckTest` `checkCommerce` 단위 셋·기동 하나 | 1 |
| P3A1-4 모드 읽기 | `SiteModeTest` 셋, `SwitchTest` 「P3A1_4_…」 | 1 |
| P3A1-5 기동 실패 | `LauncherTest` 「P3A1_5_…」 | 1 |
| P3A1-6 전환 | `SwitchTest` 「P3A1_6_…」, `SiteTypeApiTest` 「P3A1_6_…」 넷, `ReauthTargetsTest` | 3 |
| P3A1-7 뜬 모드 | `SiteTypeApiTest` 「P3A1_7_…」 | 3 |
| P3A1-8 한 번만 | `RestartTest` | 1 |
| P3A1-9 INFO | `LauncherTest` 「P3A1_9_…」 둘 | 2 |
| P3A1-10 사업자 칸 | `SettingsApiTest` 「P3A1_10_…」 넷, `SiteNameTest` | 3 |
| P3A1-11 바닥글 | `SiteFooter.test`·`PublicShell.test` 「P3A1_11_…」 | 4 |
| P3A1-12 경고 | `SettingsPage.test` 「P3A1_12_…」 셋 | 4 |
| P3A1-13~17 카테고리 | `CategoriesApiTest` 「P3A1_13_…」~「P3A1_17_…」, `TreeTest` | 2 |
| P3A1-18 메뉴·chunk | `AdminGate.test`·`AdminLayout.test` 「P3A1_18_…」 | 5 |
| P3A1-19 빌드 출력 | Task 5 Step 4 결과 줄 | 5 |
| P3A1-20 E2E | `e2e/shop-gating.spec.ts`(메뉴 거르기를 빼면 Red) | 5 |

## 묶음 경계와 PR 경계

| 묶음 | Task | 산출물 | 묶음 끝의 확인 |
|---|---|---|---|
| A 백엔드 | 1·2·3 | 게이팅 뼈대, V20·권한·카테고리 API, 전환·사업자 저장 | Task 별 클래스 + `OpenApiFileTest`, 끝에 셸 + 백엔드 전체(Task 3 Step 6) |
| B 프런트·마감 | 4·5 | 바닥글·A-201, 관리자 게이트·A-509·E2E·문서 | 전체(`mise run test`·`mise run e2e`·빌드) |

- 차례는 바꾸지 않는다. Task 2 는 Task 1 의 `startShop`·`GatingTest` 도우미를, Task 3 은 Task 1 의 `siteMode`·`restart` 빈과 Task 2 의 shop `ReauthTargetsTest`·카테고리 경로(`SwitchTest`)를, Task 4·5 는 Task 2·3 의 `schema.d.ts` 를 쓴다. Task 5 의 jar 는 Task 1~3 을 담아야 한다.
- **PR 경계는 Task 5 Step 9 커밋이다.** PR 하나(3-A1)이고 마이그레이션은 V20 하나다. push·PR 생성은 주 세션이 사용자 승인 뒤에 한다.

## 자체 검토

1. **스펙 범위** — 0.2 의 다섯 줄: 게이팅은 Task 1·2, 전환은 Task 3·4, FR-711 은 Task 3·4, FR-615 일부는 Task 2·5, 공통 뼈대는 Task 1·2·5. 0.3 범위 밖은 어느 Task 에도 없다(의도).
2. **보안 Red** — 스펙 8.2 V1~V4·V7~V9 는 Task 1, V6 은 Task 2, V5·V10 은 Task 3, 바닥글 XSS 는 Task 4. V4 는 기동 시험에 건다(독립 검토 I-1).
3. **이름 일치** — `SiteMode`·`Restart`·`TestShop.mark`·`AuthFixture.startShop`·`GatingTest.commerceHandlers`/`commerceBeans`(Task 1 → 2·3), `Permission.PRODUCT_MANAGE`·`Tree`·`CategoriesController` 레코드(Task 2 → 5), `Business`·`SiteName.optional`/`optionalError`·`SiteTypeInput`(Task 3 → 4), `BUSINESS`·`missingRequired`(Task 4), `adminRoutes(shop)`·`LoadFailed`(Task 5).
4. **기존 호출처** — `adminRoutes` 는 `AdminGate.tsx:15`·`AdminLayout.test.tsx:20` 둘, `MenusController.parentError` 는 같은 클래스 `parentOk`(:174) 하나이고 시험이 부르지 않는다, `RunningApplication` 을 직접 띄우는 시험은 없다(모두 `Launcher`), `SiteFooter` 는 `PublicShell`·`ThemePreview` 둘이고 새 prop 은 선택이다(grep 확인).
5. **분량** — Task 다섯, 묶음 둘. 시그니처·문구·시험 이름·단언·명령·변이만 적었다.
