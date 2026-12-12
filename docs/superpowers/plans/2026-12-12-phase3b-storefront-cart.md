# Phase 3-B 공개 상품 화면·장바구니(P-301~P-305·P-401~P-404·FR-603·FR-614·FR-615 나머지) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** shop 사이트 방문자가 공개 상품을 카테고리(자손 포함)·검색어로 찾고, 상세에서 옵션을 골라 장바구니에 담는다. 비회원 세션은 성공한 담기에서만 생긴다. 로그인하면 비회원 장바구니가 회원 장바구니에 합쳐진다. 남의 장바구니 줄은 SQL 술어로 404 다. cms 방문자는 쇼핑몰 코드를 받지 않는다.

**Architecture:**
- 마이그레이션은 `V22__carts.sql` 하나다(`carts`·`cart_items`, 스펙 4절 SQL 그대로). **새 의존성은 없다.**
- 새 백엔드 파일은 모두 `dev.ondolithj.commerce` 아래다. 모두 package-private 이다.
  - `commerce/catalog/StorefrontController` — 공개 목록·상세·카테고리(세션을 읽지 않는다)
  - `commerce/cart/CartController` — 보기·담기·수량·빼기·비우기, 전용 제한기 하나
  - `commerce/cart/CartMerge` — 로그인 이벤트를 듣고 한 트랜잭션에서 합친다
  - `commerce/cart/CartSweep` — 한 시간마다 7일 지난 비회원 장바구니를 지운다(`Views` 꼴)
- 코어에 닿는 곳은 넷이다(스펙 B-1). commerce 를 import 하지 않는다.
  - `auth/SessionContextRepository` — 사용자 속성이 둘 다 없으면 익명이고 세션을 둔다
  - `auth/LoginController` + 새 레코드 `auth/LoginSucceeded` — 이벤트 한 줄
  - `board/SearchTerms` — 클래스와 `tsquery` 를 public 으로
  - `auth/RateLimitProperties` — 칸 둘(`cartGuestIp` 10, `cartAnonIp` 60)
- 프런트 공개 쇼핑몰 화면은 모두 `features/storefront/` 에 있고 lazy chunk 하나에 든다. `index` 에는 작은 문 `features/site/ShopRoute.tsx` 와 라우트 줄만 더한다.

**Tech Stack:** Spring Boot 4.1.2, Java 25, Spring Security 7.1.2, Spring Session JDBC, PostgreSQL 18, Flyway(Boot 관리 판), Jackson 3(`tools.jackson`), springdoc 3.2.0(시험 전용), React 19.3.1, React Router 8.5.1, TanStack Query 5.107.1, react-hook-form·zod, Vitest 5.1.0, Playwright 1.65.0. 판은 3-A2 와 같고 바꾸지 않는다.

**Spec:** `docs/superpowers/specs/2026-12-12-phase3b-storefront-cart-design.md`(독립 검토 반영본 — 13절)
- 결정 B-1~B-17, 2절 판정 순서와 잠금(2.1~2.6), 3절 API, 4절 V22, 5절 화면, 6절 대조표·위협, 7절 P3B-1~24·변이·바뀌는 기존 시험·불안정 위험, 8절 실측 1~13, 9절 Task 나누기
- 승인 전 해석 R-1~R-22, 12절 「최종 보고 항목」(R-1·R-2·R-3·R-4·R-16, CQ3 의 B-7 ④)
- 결정 문서 `docs/decisions.md` 「Phase 3 커머스 — 기획 결정」(CQ3·CQ6·CQ9·CQ12·CQ16·Q22), 「Phase 3-A2 구현 결과」
- 원문(읽기만): `ondolith/docs/12-*` P-301~P-305, `19-screen-io.md` P-401~P-404, `30-data-model.md` 「carts · cart_items」, `50-*` 「장바구니」, `internal/commerce/cart.go`·`stock.go`, `internal/app/handler_shop.go`·`messages.go`
- Task 에이전트는 실행 세션이 준 지침 파일과 ledger 를 먼저 읽는다.

**메모리 측정은 Phase 3 끝에 한 번 한다**(개요 6절). 이 계획에 측정 Task 는 없다.

## Global Constraints

이어받는 것(3-A2 계획 Global Constraints 를 줄였다)
- 저장소는 PUBLIC 이다. 시험 값은 누가 봐도 시험 값이다.
  - 주소는 소문자 `*@ondolith.test`, 비밀번호는 `AuthFixture.PASSWORD` 다.
  - 슬러그는 `p3b-…`, 이름은 「시험 상품」, 카테고리는 `p3b-cat-…` 꼴이다. 비회원 키는 앱이 만든 값만 쓰고 출력·로그에 싣지 않는다.
- TDD 로 한다. Red 를 눈으로 본 뒤 구현한다. 단언 완화·skip 은 금지다. 바뀌는 기존 시험은 해석 1 의 표에 있는 것뿐이다. **표 밖의 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.**
- **시험 이름은 글자로 시작한다**(`P3B_…`·한글).
- 시험 범위
  - Task 는 자기 Step 이 적은 클래스·파일만 돌린다.
  - **경로를 더하는 백엔드 Task(1~3)는 모두 그 커밋 안에서 `OpenApiFileTest` 를 고쳐 돌리고 `cd src/front && npm run gen:api` 로 `schema.d.ts` 를 다시 만든다**(스펙 9절).
  - 백엔드 전체는 묶음 A 끝(Task 3 Step 8)에서 한 번 돈다. 프런트·E2E 전체는 Task 5 에서 한 번 돈다.
  - **변이는 보안·재고·IDOR 논리에만 건다**(스펙 7.2, 이 계획 「변이 번호 표」). 정렬·문구·화면 게이트(막는 것은 서버)에는 걸지 않는다. 처음부터 Green 인 보안 시험은 그 변이로 Red 를 한 번 본다.
  - **변이 원복에 `git checkout <파일>`·`git restore` 를 쓰지 않는다.** 변이 전 사본을 스크래치에 두고 되돌린 뒤 `cmp`·`git diff --stat` 로 본다.
- 무거운 작업(빌드·Testcontainers·브라우저)은 한 번에 하나만, `nice -n 19` 로 돌린다.
- 시험 명령
  - 백엔드: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test -Dtest='<클래스,…>'`
  - 프런트: `cd src/front && nice -n 19 npx vitest run <경로…>`, 그다음 `npm run typecheck`
  - 셸: `bash tests/html-sinks.test.sh`
  - **E2E 는 jar 를 먼저 빌드한다**: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B -DskipTests package` 뒤 `cd src/front && nice -n 19 npx playwright test <spec>`
- 시험 postgres 는 `TestPostgres`(127.0.0.1)다. 시험 HTTP 는 `127.0.0.1` 로 보낸다.
- **시험 소스의 `dev.ondolithj.commerce` 아래에는 `@Component`·`@RestController`·`@Configuration` 을 두지 않는다**(shop 컨텍스트의 스캔이 시험 클래스패스까지 닿는다).
- 오류는 Problem Details 다. 422 는 `errors{칸: 문구}`(평평한 맵)이고 `detail` 은 `FieldErrors` 의 상수 「입력이 올바르지 않습니다」다. 404·403 은 `Refused` 의 상수 `detail` 이다. **JSON 은 snake_case 다.**
- 처리기는 `@Transactional` 을 달지 않는다. 쓰기는 `TransactionTemplate` 안에서 한다(3-A1·3-A2 와 같다).
- **비회원 키·이메일은 어떤 로그에도 남기지 않는다.** 장바구니 거절(404·422·429)은 남기지 않는다. 작업 로그도 없다(스펙 3절).
- Spring·Jackson·PostgreSQL 의 동작이 추정과 다르면(스펙 8절) context7(모자라면 공식 문서)로 확인하고 결과를 ledger 에 적는다. 기억으로 쓰지 않는다. 사용자 확인 전 항목(R-1~R-4·R-16, B-7 ④)에 닿으면 멈춰 보고한다.
- 작업 파일(빌드 출력·grep 결과·변이 사본·임시 시험)은 저장소 밖 스크래치에 두거나 끝나면 지운다.
- 커밋
  - 메시지는 Task 마다 적힌 `쇼핑몰 N: …`(한국어)다. 커밋 전에 `bash scripts/check-public.sh <바뀐 파일>` 이 exit 0 이어야 한다. push 하지 않는다.
  - 트레일러는 실행 세션 지시가 우선한다.
  - Task 마다 커밋하고 ledger 에 한 줄을 남긴다: `Task N: complete (commit <hash>) — <돌린 클래스·통과 수>, 변이 <Red 수>/<건 수>, 실측 <있으면 한 줄>, Ruling <있으면 한 줄>`.
  - Task 보고는 15줄 이내다: 커밋 해시, 돌린 시험과 통과 수, 변이 결과 한 줄씩, 주 세션이 정할 것.

3-B 에서 정한 것
- 경로(모두 `@PublicApi`). 응답 코드 집합은 OpenAPI 애너테이션에 그대로 적는다.

  | 메서드·경로 | 처리기 | 성공 | 오류(OpenAPI 응답 코드 집합) | Task |
  |---|---|---|---|---|
  | `GET /api/shop/products` | `StorefrontController.list` | 200 `ProductPage` | 200·404·422 | 1 |
  | `GET /api/shop/products/{slug}` | `StorefrontController.detail` | 200 `ProductView` | 200·404 | 1 |
  | `GET /api/shop/categories` | `StorefrontController.categories` | 200 `CategoryItem[]` | 200 | 1 |
  | `GET /api/shop/cart` | `CartController.view` | 200 `CartView` | 200 | 2 |
  | `POST /api/shop/cart/items` | `CartController.add` | 204 | 204·400·403·404·422·429 | 2 |
  | `POST /api/shop/cart/items/{id}` | `CartController.quantity` | 204 | 204·400·403·404·422 | 3 |
  | `POST /api/shop/cart/items/{id}/delete` | `CartController.remove` | 204 | 204·403·404 | 3 |
  | `POST /api/shop/cart/clear` | `CartController.clear` | 204 | 204·403 | 3 |

  - `OpenApiFileTest`(:71) 경로 목록(문자열 순)의 자리: `/api/shop/cart`·`/api/shop/cart/clear`·`/api/shop/cart/items`·`/api/shop/cart/items/{id}`·`/api/shop/cart/items/{id}/delete`·`/api/shop/categories` 는 `/api/search` 뒤·`/api/shop/images/{id}` 앞이다. `/api/shop/products`·`/api/shop/products/{slug}` 는 `/api/shop/images/{id}/thumb` 뒤·`/api/site` 앞이다.
- 레코드(OpenAPI 스키마 이름 = 레코드 이름 — 기존 이름과 겹치지 않는다)
  - `StorefrontController.ProductCard(UUID id, String slug, String name, Long price, boolean priceVaries, boolean soldOut, UUID imageId)`
  - `StorefrontController.ProductPage(List<ProductCard> items, int page, boolean hasNext, CategoryRef category)`, `CategoryRef(UUID id, String name, String slug)`
  - `StorefrontController.ProductView(UUID id, String slug, String name, String description, List<Options.OptionGroup> options, List<VariantView> variants, List<ProductsController.ImageItem> images)`, `VariantView(UUID id, Map<String, String> optionValues, long price, int stock)`
  - 카테고리 응답은 `CategoriesController.CategoryItem` 그대로다(같은 패키지, 스펙 B-5)
  - `CartController.CartView(List<CartLine> items, long total, boolean overLimit)`
  - `CartController.CartLine(UUID id, UUID variantId, String productName, String productSlug, UUID imageId, String optionLabel, int quantity, @Schema(allowableValues = {"ok", "short", "unavailable"}) String status, Long unitPrice, Integer stock, Long lineAmount)`
  - `CartController.AddInput(UUID variantId, @Schema(implementation = Integer.class) BigDecimal quantity)`, `QuantityInput(@Schema(implementation = Integer.class) BigDecimal quantity)` — 받을 칸만 있다
  - `auth/LoginSucceeded(UUID userId, HttpSession session)` — public record
- 고정 문구(서버)
  - 목록·상세: 없는 카테고리 404 는 `CategoriesController.NOT_FOUND`, 없음·숨김 상품 404 는 `ProductsController.NOT_FOUND`(같은 몸). 422 는 `errors.page` 「1 이상 100 이하의 정수」, `errors.sort` 「허용하지 않는 정렬입니다」, `errors.q` 「검색어를 입력하세요」(게시판 검색과 같은 글자)
  - 담기 404: 「판매하지 않는 상품입니다」(`CartController.NOT_SELLING` — 없음·숨김·판매 중지 같은 몸)
  - 줄 404: 「찾을 수 없습니다」(`CartController.GONE` — `ApiErrors.notFound` 와 같은 글자라 남의 줄·없는 줄·UUID 아님이 같은 몸이다)
  - 422 칸 키: `variant_id` 「필수입니다」. 그 밖은 모두 `quantity` 다.
    - 범위·정수: 「1~999 사이의 정수로 입력하세요」
    - 재고 0: 「품절된 상품입니다」
    - 재고 부족: 「재고가 부족합니다. (남은 수량 N개)」, M 이 있으면 「재고가 부족합니다. (남은 수량 N개, 장바구니에 이미 M개)」(원문 `messages.go:75` 꼴)
    - 999: 「한 상품은 999개까지 담을 수 있습니다」, M 이 있으면 「한 상품은 999개까지 담을 수 있습니다. (장바구니에 이미 M개)」(Ruling 후보 1)
    - 행 상한: 「장바구니에는 100가지까지 담을 수 있습니다」
    - 수량 변경의 판매 중지 줄: 「판매하지 않는 상품입니다. 장바구니에서 빼세요」
  - 병합 실패 WARN: `장바구니를 합치지 못했습니다: {}` — 인자는 `e.getClass().getSimpleName()` 하나
  - 정리 실패 WARN: `비회원 장바구니를 정리하지 못했습니다: {}` — 같은 꼴
- 상수: `StorefrontController.PAGE_SIZE = 20`·`MAX_PAGE = 100`. `CartController.MAX_LINES = 100`·`MAX_QUANTITY = 999`·`CART_KEY = "ondolithj.cart_key"`. 병합 `lock_timeout` 은 `'3s'`. `CartSweep` 주기 1시간·보관 7일.
- 설정: `ondolithj.rate-limit.cart-guest-ip`(기본 10, 새 세션 첫 담기), `ondolithj.rate-limit.cart-anon-ip`(기본 60, 익명 담기 전체). 제한기 키 접두는 `new|`·`anon|` 이다.
- 3-B 가 **하지 않는 것**: 스펙 0.3 그대로다 — 주문·재고 차감·배송비·「주문하기」, 결제, 쿠폰 등, 메타·OG, 공개 GET 의 요청 한도, 공개 머리글의 장바구니 배지, 메모리 측정.

## 스펙 해석(스펙이 침묵하거나 코드와 갈리는 곳 — 「Ruling 후보」는 사용자 확인 전)

1. **바뀌는 기존 시험**(스펙 7.3 — 단언 완화가 아니다). 결정 문서 「바뀐 기존 시험」에 옮긴다.

   | 시험 | 자리(확인) | 바꿈 | Task |
   |---|---|---|---|
   | `MigrationTest` | :77 판 목록, :274 마지막 판 | `"22"` 를 더함, `"22"`. 새 시험 「V22_…」(:709 V21 시험 뒤). 권한 수는 그대로 | 1 |
   | `admin/SystemApiTest` | :61 판 목록 | `"22"` 를 더함 | 1 |
   | `OpenApiFileTest` | :71 경로 목록, 스키마 | 경로 여덟(Task 마다), 새 스키마 | 1~3 |
   | `commerce/GatingTest` | :126 「P3A2_19_…」 꼴 | 새 시험 둘(P3B-18) | 1·2 |
   | `commerce/catalog/ProductsApiTest` | :40 `class`, :155·:168·:175·:183 도우미 | 클래스와 `one(AuthFixture,…)`·`product`·`variant`·`imageRow` 를 `public` 으로 — `commerce.cart`·`auth` 시험이 시드에 쓴다(해석 2). 단언은 그대로 | 2 |
   | `auth/AuthFixture` | :57-58 기본 인자, :188 `sessions()` | `--ondolithj.rate-limit.cart-guest-ip=100000`·`--ondolithj.rate-limit.cart-anon-ip=100000` 두 줄, `sessions()` 를 `public` 으로 | 2 |
   | `auth/RevocationTest` | — | 새 시험 둘(P3B-17). 기존 「세션_속성의_타입이_다르면_익명이_되고_세션이_지워진다」(:154)는 무수정 | 2 |
   | `auth/RateLimitTest` | — | 새 시험 둘(P3B-10) | 2 |
   | 프런트 `ProductsPage.tsx:10`·`ProductVariants.tsx:12`·`ProductEditPage.test.tsx:7` | `won` 의 import | `@/shared/lib/won` 으로. 단언은 그대로 | 4 |
   | `LoginPage.test.tsx`·새 `features/auth/useMe.test.tsx` | — | `["shop"]` 지우기 시험 하나씩 | 4 |
   | `app/App.test.tsx` | :86 「운영_상태에서_signup_은…」 꼴 | 새 시험 하나(`/shop` 이 `PageView` 로 가지 않는다, P3B-19) | 4 |
   | `e2e/stack.ts` | :214 `hasEditor` 꼴 | `STOREFRONT_MARKS`·`hasStorefront` | 5 |

   - 그대로 지나야 하는 것: `LoginTest`(cms 로그인 — 듣는 빈 없음), `ReauthTargetsTest`(관리자 경로만 분류한다), `MeTest`·`RolesApiTest`·`LauncherTest`(권한 수 그대로), `GuardCheckTest`, `CategoriesApiTest`·`ProductsApiTest` 단언, `SearchApiTest`·`SearchTermsTest`(`SearchTerms` 공개는 수식어만 바뀐다), `AdminGate.test`·`ProductEditPage.test` 단언.
2. **시험 도우미 공개**: `CartApiTest`·`CartMergeTest`(`commerce.cart`)와 `RateLimitTest`(`auth`)는 상품·조합·사진을 `ProductsApiTest.product(f, slug, base, visible)`·`variant(f, product, json, stock, delta, visible)`·`imageRow(f, product)`·`one(f, sql, …)` 로 심는다. 세션 행 수는 `f.sessions()` 로 센다. 질의 수는 각 시험 클래스에 `CategoriesApiTest.reads`(:185)와 같은 몸의 `reads(like)` 를 둔다(그 클래스의 fixture 를 쓴다).
3. **주인**(`CartController`, 스펙 2절 머리·B-10)
   - `private record Owner(String predicate, Object key)` — `predicate` 는 상수 둘 가운데 하나다: `"user_id = ?"`·`"guest_key = ?"`. 입력을 SQL 에 잇지 않는다.
   - `private static Owner owner(Actor actor, HttpServletRequest request)` — `actor != null` 이면 회원(`actor.id()`)이다. 아니면 `request.getSession(false)` 의 `CART_KEY` 가 `String` 이고 16~128자일 때 비회원이다. 둘 다 아니면 `null` 이다. **`getSession(true)` 는 `add` 의 커밋 뒤 한 자리에만 있다**(V7).
   - 새 키: `SecureRandom` 32바이트 → `Base64.getUrlEncoder().withoutPadding()` 43자. `CartController` 의 `private static final SecureRandom RANDOM` 하나.
   - `ProductsController.violates(e, state, constraint)`(:195)는 package-private 클래스라 import 하지 못한다. 같은 세 줄 몸을 `CartController` 에 둔다.
4. **한도**(스펙 B-8 ①, 2.1 3): `CartController` 가 `final RateLimiter limiter = new RateLimiter(Clock.systemUTC(), Duration.ofMinutes(1), 10_000)` 하나를 갖는다(`Views.java:29` 꼴 — 빈이 아니다). 익명이고 새 키면 `limiter.hit("new|" + ip, limits.cartGuestIp())` 를 먼저 보고, 막히면 `ApiErrors.tooMany(d.retryAfterSeconds())` 다. 그다음 익명이면 `limiter.hit("anon|" + ip, limits.cartAnonIp())` 다. `ip` 는 `ClientIp.of(request)` 다. 클래스 주석에 `ponytail:` 한 줄 — 「IP 는 ClientIp 한 곳이고 프록시 뒤에서는 사이트 전체가 한 버킷이다(D86 1.12, R-4) — Phase 4 배포 전에 믿을 프록시를 정한다」.
5. **`SessionContextRepository.authenticate`**(:63-72, 스펙 B-7 ④): `USER_ID`·`AUTH_AT` 를 먼저 읽는다. **둘 다 `null` 이면 세션을 두고 `Optional.empty()`** 다. 하나만 있거나 타입이 다르면 지금처럼 `invalidate()` 다. 주석(:68)을 「둘 다 없으면 익명 세션(비회원 장바구니, 3-B B-7) — 두고 익명으로 이어진다. 하나만 있거나 타입이 다르면(판이 바뀐 세션 등) 버린다」로 바꾼다. `containsContext`(:110-113)는 그대로다(`USER_ID` 가 없으면 거짓).
6. **로그인 이벤트**(스펙 B-12 ①): `LoginController` 생성자에 `ApplicationEventPublisher events` 를 더한다(직접 생성하는 곳은 없다 — `grep "new LoginController("` 0, 확인). `reauth.stamp(request);`(:131) 바로 뒤에 `events.publishEvent(new LoginSucceeded(user.id(), request.getSession(false)));` 한 줄이다. 듣는 쪽이 던져도 로그인을 막지 않게 하는 것은 듣는 쪽(`CartMerge`)의 몫이다 — 코어는 `try` 를 두지 않는다.
7. **병합**(`CartMerge`, 스펙 2.4)
   - `@Component class CartMerge` — `@EventListener void merge(LoginSucceeded e)`. `MailSettings.java:108` 의 `@EventListener` 꼴이다. shop 컨텍스트에만 있다(`CommerceModule` 스캔).
   - 몸: `e.session().getAttribute(CART_KEY)` 가 `String` 이 아니면 끝. 맞으면 `try { tx.executeWithoutResult(…) } catch (RuntimeException x) { log.warn(…, x.getClass().getSimpleName()); } finally { e.session().removeAttribute(CART_KEY); }`. `CART_KEY` 는 `CartController.CART_KEY`(같은 패키지)다.
   - 트랜잭션 안의 차례는 스펙 2.4 0~4 그대로다. 0 은 `jdbc.sql("SET LOCAL lock_timeout = '3s'").update()` 다. 3 의 `:max` 는 `CartController.MAX_LINES` 를 바인드한다.
8. **정리**(`CartSweep`, 스펙 2.5·B-13): `Views.java` 꼴 그대로 — `@Component class CartSweep implements DisposableBean`, 데몬 스레드 `cart-sweep` 하나의 `ScheduledExecutorService`, 생성자에서 `scheduleWithFixedDelay(this::sweep, 1, 1, TimeUnit.HOURS)`. `void sweep()` 은 `DELETE FROM carts WHERE user_id IS NULL AND updated_at < now() - interval '7 days'` 한 문장이고 `RuntimeException` 을 삼키고 WARN 이다. 그 위에 `// ponytail: 한 문장으로 다 지운다 — 행이 수십만이면 묶음으로 나눈다`. `destroy()` 는 `shutdown` 뒤 5초 기다린다.
9. **공개 목록**(스펙 B-2·B-3)
   - `list(@RequestParam(required = false) String category, @RequestParam(required = false) String q, @RequestParam(required = false) String sort, @RequestParam(required = false) String page)` — `page` 는 **`String`** 이다. `ProductsController.list` 의 `int page` 꼴은 `x` 에 400 을 낸다(스펙 P3B-2 는 422). `null` 이면 1, `^[1-9][0-9]{0,2}$` 이고 ≤ 100 이 아니면 422 `errors.page`.
   - 정렬은 `Map.of("new", "p.created_at DESC, p.id", "price", "price ASC NULLS LAST, p.id", "price_desc", "price DESC NULLS LAST, p.id", "name", "p.name, p.id")` 의 상수 조각이다. `null`·빈 값이면 `new`, 밖이면 422 `errors.sort`.
   - `q` 가 `null` 이 아니면 `SearchTerms.tsquery(q).orElseThrow(() -> new FieldErrors(Map.of("q", "검색어를 입력하세요")))`. 술어 글자는 `p.search_vector @@ to_tsquery('simple', ?)` 를 이 클래스에 둔다(`SearchTerms.MATCH` 는 쓰지 않는다 — 스펙 B-3).
   - 카테고리가 있으면 `SELECT id, name, slug FROM categories WHERE slug = ?` 한 번(없으면 404) 뒤 본 질의에 `WITH RECURSIVE tree AS (SELECT ?::uuid AS id UNION SELECT c.id FROM categories c JOIN tree t ON c.parent_id = t.id)` 와 `EXISTS (SELECT 1 FROM product_categories pc WHERE pc.product_id = p.id AND pc.category_id IN (SELECT id FROM tree))` 다.
   - 본 질의 하나: 안쪽이 `p.is_visible` 술어·판매 중 조합 요약(LATERAL: `min(p.base_price::bigint + v.price_delta)`, `count(DISTINCT …) > 1`, `bool_or(v.stock > 0)`)·정렬·`LIMIT 21 OFFSET ?` 이고, 바깥이 그 21행에만 대표 사진(`ORDER BY created_at, id LIMIT 1`)을 붙인다. `sold_out` 은 `NOT coalesce(bool_or(v.stock > 0), false)` 다.
10. **상세**(스펙 B-4): 질의 넷 — 상품(`WHERE slug = ? AND is_visible`, 없으면 `ProductsController.NOT_FOUND` 404), 옵션(`ProductsController.OPTIONS` 상수 :109 를 쓴다), 판매 중 조합(`WHERE product_id = ? AND is_visible ORDER BY created_at, id`, `price` 는 Java 에서 `base + delta` 를 `long` 으로), 사진(`ProductsController.IMAGES`(:114, private)와 같은 글자). 처리기 셋은 `Actor` 를 받지 않는다.
11. **`Options` 공개**(스펙 B-1): `Options` 는 package-private `final class`(:18)다. 클래스·`OptionGroup`(:34)·`label`(:121)만 `public` 으로 한다. `normalize`·`product`·`contains` 는 그대로다. 장바구니 보기의 `option_values` 는 `ProductsController.OPTION_VALUES`(:118, package-private)를 못 쓰므로 `CartController` 에 같은 `TypeReference` 를 둔다.
12. **프런트 경로**(스펙 B-15·5.1)
    - `features/site/ShopRoute.tsx` — `export function ShopRoute({ screen }: { screen: ShopScreen })`, `import type { ShopScreen } from "@/features/storefront"`(형만 — 런타임 import 가 아니다). `const Storefront = lazy(() => import("@/features/storefront").catch(() => ({ default: () => <LoadFailed name="쇼핑몰" /> })))`. 읽는 중 `null`, `type !== "shop"`(실패 포함) `<NotFound />`, shop 이면 `<Suspense fallback={null}><Storefront screen={screen} /></Suspense>`.
    - `features/storefront/index.tsx` — `const SCREENS = { list: ProductList, category: ProductList, product: ProductDetail }`(Task 5 가 `cart: CartPage` 를 더한다), `export type ShopScreen = keyof typeof SCREENS`, `export default function Storefront({ screen }: { screen: ShopScreen })` 는 `<><ShopBar /><Screen /></>` 다.
    - `App.tsx` 의 `/search` 줄(:95) 뒤·`/:slug`(:96) 앞에 Task 4 가 `/shop`·`/shop/c/:slug`·`/shop/p/:slug` 셋을, Task 5 가 `/cart` 를 더한다.
    - 쿼리 키: `["shop", "products", { category, q, sort, page }]`, `["shop", "product", slug]`, `["shop", "categories"]`, `["shop", "cart"]`.
    - `won` 은 `src/front/src/shared/lib/won.ts` 의 `export function won(n: number): string`(몸은 `ProductEditPage.tsx:28-33` 그대로, 포맷터는 그 파일 안). `ProductEditPage.tsx` 의 `KO` 는 `wholeText`(:44)가 쓰므로 남긴다.
13. **E2E**
    - shop 전환은 3-A2 해석 11 그대로다(`adminPost(page, "/api/admin/site-type", 202, { type: "shop" })` 뒤 `/api/site` 의 `type` 을 `expect.poll` 60초).
    - 상품은 관리 API 로 만든다(`adminPost` — 카테고리 둘, 상품, 옵션 `색상`·`사이즈` 각 둘, 조합 넷에 `stock_delta`, 고치기로 `is_visible: true`). 회원은 SQL 이다(`boards.spec.ts:97` 꼴 — admin 의 해시를 복사한 인증한 계정).
    - 익명 문맥은 `browser.newContext()` 이고 `watch(ctx)` 로 CSP 위반을 본다(`password.spec.ts:25` 꼴).
    - 표지(스펙 5.5·P3B-23): `stack.ts` 에 `export const STOREFRONT_MARKS = ["/api/shop/", "장바구니에 담기"]` 와 `export const hasStorefront = (js: string) => STOREFRONT_MARKS.some((m) => js.includes(m))`. 양성 대조는 `for (const m of STOREFRONT_MARKS) expect(js.some((s) => s.includes(m)), m).toBe(true)` 로 표지마다 본다. Task 1 실측 11 이 한글이 남지 않는다고 하면 둘째 표지를 `"price_varies"` 로 바꾼다.
14. **Ruling 후보**(스펙이 침묵 — 결정 문서에 옮긴다)
    1. 999 문구에 M 을 붙이는 꼴: 재고 문구(원문 `messages.go:75`)를 따라 「. (장바구니에 이미 M개)」.
    2. 목록 화면의 주소 `page`: `parsePage`(`shared/api/load.tsx:23`)로 0·글자는 1, 그다음 `Math.min(…, 100)` — 손으로 고친 주소가 422 화면이 되지 않는다(Review Focus 1).
    3. 품절 조합을 고르면 담기 단추를 끈다(Review Focus 3). 서버는 같은 판정을 422 로 다시 한다.
    4. 장바구니 수량 칸은 화면에서 1~999 정수를 보고, 아니면 보내지 않고 칸 오류 「1~999 사이의 정수로 입력하세요」(서버와 같은 글자, Review Focus 5).

## 스펙의 자리 가정 정정(코드에서 확인)

| 가정 | 실제 | 이 계획 |
|---|---|---|
| 스펙 5.3 「422 는 서버 `detail`」 | 422 의 `detail` 은 `FieldErrors` 상수 「입력이 올바르지 않습니다」다(`FieldErrors.java`). 문구는 `errors` 맵에 있다 | 화면은 `errors.quantity`(없으면 `errors.variant_id`)를 보인다 |
| 스펙 7.3 「`useMe` 의 시험」 | `useMe.ts` 의 시험 파일이 없다. 로그아웃 캐시는 `adminCache.test.tsx` 가 키만 본다 | 새 `features/auth/useMe.test.tsx` 하나(`useLogout`) |
| 스펙 9절 Task 4 「`App.tsx` 네 줄」 | `ShopScreen` 형이 `SCREENS` 의 키라 `cart` 화면 없이 `/cart` 줄을 둘 수 없다 | Task 4 가 셋, Task 5 가 `/cart` 와 `SCREENS.cart` |
| 스펙 P3B-19 「`/shop` 이 `PageView` 로 가지 않는다」(`ShopRoute.test`) | 라우트 차례는 `App` 이 정한다 | `App.test.tsx` 의 「운영_상태에서_…」 꼴에 둔다 |
| 스펙 B-1 「`Options` 의 `label`·`OptionGroup` 을 public」 | 클래스 자체가 package-private(:18) | 클래스도 public(해석 11) |
| 스펙 8절 「Task 1 에서 실측」 4·9 | 4 는 비회원 세션을 만드는 처리기, 9 는 storefront chunk 가 있어야 한다 | 4 는 Task 1 이 로그인 쿠키로 먼저 보고 Task 2 P3B-9 가 비회원 쿠키로 고정한다. 9 는 Task 4 Step 4 |

## Review Focus

완료 기준 시험이 직접 다루지 않지만, 사람이 쓰다가 부딪힐 입력이다. 각 시험은 소유 Task 에 넣었다.

1. **목록 주소의 `?page=` 를 손으로 고친다**(`0`·`abc`·`101`). 0·글자는 1쪽, 101 은 100쪽을 읽는다 — 422 오류 화면이 아니다(해석 14-2).
   - → Task 4 `ProductList.test` 「주소의_page_가_정수가_아니면_1쪽_100을_넘으면_100쪽을_읽는다」
2. **옵션 그룹 둘 가운데 하나만 고르고 담기를 누르려 한다.** 단추가 꺼져 있고 가격·재고 줄이 없다.
   - → Task 4 `ProductDetail.test` 「옵션을_모두_고르기_전에는_담기_단추가_꺼진다」
3. **재고 0 인 조합을 고른다.** 「품절」 글자가 보이고 담기 단추가 꺼진다(해석 14-3).
   - → Task 4 `ProductDetail.test` 「품절_조합을_고르면_품절이고_담기_단추가_꺼진다」
4. **장바구니를 열어 둔 사이 관리자가 그 상품을 숨기고, 손님이 수량 「변경」을 누른다.** 422 문구를 보이고 장바구니를 다시 읽어 그 줄이 「판매하지 않는 상품입니다 — 빼 주세요」가 된다.
   - → Task 5 `CartPage.test` 「수량_변경_422_뒤에는_장바구니를_다시_읽는다」
5. **장바구니 수량 칸을 비우거나 0·1.5 를 친다.** 보내지 않고 칸 오류 「1~999 사이의 정수로 입력하세요」다(해석 14-4).
   - → Task 5 `CartPage.test` 「수량_칸이_빈_값_0_1_5_면_보내지_않고_칸_오류」

---

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리**
  - `git status` 가 깨끗하다.
  - `git branch --show-current` 는 `feat/phase3b-storefront` 다(이 계획 커밋 위). rebase·reset 하지 않는다.
- [ ] **Step 2: 번호·의존성**
  - `ls src/back/src/main/resources/db/migration | sort -V | tail -1` 이 `V21__products.sql` 이다. 이 PR 이 `V22__carts.sql` 하나를 더한다.
  - `git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 은 PR 끝까지 비어 있어야 한다.
- [ ] **Step 3: 기준값** — 결정 문서의 숫자를 쓴다(`decisions.md:5616-5620`·`:5628-5631`·`:5705`). 다시 재지 않는다.
  - 시험: 셸 355, 백엔드 1277(94 클래스), 프런트 938(71 파일), E2E 86
  - 묶음 크기: `index` 317.93 kB + `useSave` 2.85 kB, `AdminGate` 97.64 kB, `shop` 25.63 kB

---

## 백엔드 — 묶음 A(Task 1~3)

### Task 1: V22·실측·공개 상품 목록·상세·카테고리 (스펙 B-1~B-6, 4절, 8절, P3B-1~6·18(상품 읽기), 해석 1·9·10)

**Files:**
- Create
  - `src/back/src/main/resources/db/migration/V22__carts.sql`(스펙 4절 SQL 그대로)
  - `src/back/src/main/java/dev/ondolithj/commerce/catalog/StorefrontController.java`(package-private)
  - 시험: `commerce/catalog/StorefrontApiTest.java`
  - 임시(Step 3 뒤 지운다): `src/back/src/test/java/dev/ondolithj/commerce/cart/Measure3bTest.java`
- Modify
  - `board/SearchTerms.java:19`·`:40` — `public final class`, `public static Optional<String> tsquery(String raw)`. 다른 것은 그대로
  - 시험: `MigrationTest`, `admin/SystemApiTest`, `commerce/GatingTest`, `OpenApiFileTest`
- 생성 파일: `src/front/openapi.json`·`src/front/src/shared/api/schema.d.ts`

**Interfaces:**
- Consumes: `ProductsController.NOT_FOUND`·`OPTIONS`(:109)·`ImageItem`·`OPTION_VALUES`(:118) — `IMAGES`(:114)는 private 라 같은 글자를 둔다, `CategoriesController.NOT_FOUND`·`CategoryItem`(같은 SQL — :143), `Options.OptionGroup`, `SearchTerms.tsquery`, `FieldErrors`·`Refused`, `ProductsApiTest` 도우미(같은 패키지), `RevocationTest.sessionId`·`sessionOf` 꼴
- Produces
  - 「3-B 에서 정한 것」의 `StorefrontController` 레코드, `static final int PAGE_SIZE`·`MAX_PAGE`
  - `ProductPage list(String category, String q, String sort, String page)`, `ProductView detail(@PathVariable String slug)`, `List<CategoryItem> categories()`
  - V22 의 표·제약 이름: `carts_user_id_key`·`carts_guest_key_key`·`carts_owner_check`·`cart_items_variant_fkey`·`cart_items_quantity_check`·`cart_items_variant_key`·`cart_items_variant_idx`
  - ledger 의 실측 결과(스펙 8절 1~8·10~13 — 4 는 선행, 9 는 Task 4)

- [ ] **Step 1: V22 — 실패하는 시험 → 구현 → Green**
  - `MigrationTest` 「V22_가_장바구니_표의_제약을_건다」 — 스펙 P3B-1 목록 전부(23514 `carts_owner_check` 둘·`guest_key` 15자·129자, 23505 두 이름, `cart_items_variant_key`, `cart_items_quantity_check` 0·1000, CASCADE 셋). `information_schema.columns` 로 두 표의 칼럼 집합이 4절 그대로다(`price` 가 든 칼럼 0). 판 목록·마지막 판 `"22"`(해석 1). `admin/SystemApiTest` 판 목록.
  - Red: `-Dtest='MigrationTest,SystemApiTest'` — V22 가 없다. 그다음 V22 를 넣고 같은 명령이 Green.
- [ ] **Step 2: 실측(스펙 8절) — 임시 시험 `Measure3bTest`**(`startShop`, 원시 연결 `f.db()`, 각 항목은 시험 메서드 하나. 결과를 단언이 아니라 출력으로 본다)
  1. 세션 ID 교체 뒤 속성: 회원으로 로그인 → `SessionRepository` 로 그 세션에 `ondolithj.cart_key`(43자 가짜) 를 넣고 저장 → 같은 쿠키로 다시 로그인 → 쿠키의 세션 ID 가 바뀌었고 새 세션에 그 속성이 있는가.
  2. 미끄러짐: `UPDATE spring_session SET last_access_time = last_access_time - 60000 WHERE session_id = ?` 뒤 `GET /api/me`(세션을 읽는다) → 값이 늘었나. 같은 꼴로 `GET /api/health` → 그대로인가(M-5). 고정 `sleep` 없이 본다.
  3. 만료 행 정리: 정리 주기를 context7 로 확인한다(`spring.session.jdbc.cleanup-cron`). 세션 하나의 `expiry_time` 을 과거로 고친 뒤 1초 간격 폴링(최대 70초)으로 그 행이 사라지는가. 사라지지 않으면 스펙 8절 3 대로 따로 보고하고 3-B 에서 고치지 않는다.
  4. (선행) 쿠키 속성: 로그인 응답의 `Set-Cookie: SESSION` 에 `HttpOnly`·`SameSite=Lax` 가 있고 `Max-Age`·`Expires` 가 없는가 — 비회원 세션도 같은 직렬화기라고 추정한다(R-3 이 기댄다). Task 2 의 P3B-9 가 비회원 쿠키로 다시 고정한다.
  5. 원시 연결 둘: c1 이 `INSERT INTO carts (user_id) VALUES (?) ON CONFLICT (user_id) DO UPDATE SET updated_at = now() RETURNING id` 를 커밋 전으로 쥐고, c2 의 같은 문장이 기다리는가(`awaitLockWaiters(1)`), c1 커밋 뒤 c2 가 같은 id 를 받는가. `guest_key` 로 같은 꼴. `user_id` NULL 행 둘이 충돌하지 않는가.
  6. 병합 한 문장(스펙 2.4 3)을 원시 연결로: c1 이 회원 장바구니 행을 `FOR UPDATE` 로 쥐고 회원 줄 A×1 을 넣은 채 기다린다. c2 가 2(UPSERT)·3 을 보낸다. c1 커밋 뒤 회원 A 가 3 인가. 99줄 + 새 줄 둘이면 먼저 담은 줄 하나만 들어가는가.
  7. Jackson 3: superuser 로 `POST /api/admin/shop/products/{id}/variants` 본문 `{"variants":[{"id":"x","hidden":false}]}` 의 상태 코드(400 또는 422)와 몸. 본문의 `UUID` 칸 꼴이 담기의 `variant_id` 와 같다.
  8. 원시 연결: 줄 998 에 `ON CONFLICT … quantity + 2` → SQLState·제약 이름. 없는 `variant_id` 로 줄 INSERT → 23503·`cart_items_variant_fkey`.
  10. 8 의 23514 뒤 같은 트랜잭션에서 `SELECT 1` → SQLState(25P02 추정).
  11. `cd src/front && nice -n 19 npm run build` 뒤 `grep -l "조합 표" dist/assets/*.js` 가 `shop-*.js` 인가, `grep -c '\\uC870' dist/assets/shop-*.js` 가 0 인가. `dist/` 는 지운다.
  12. 원시 연결: c1 이 `UPDATE cart_items SET cart_id = <B> WHERE id = L`(커밋 전). c2 가 `UPDATE cart_items SET quantity = 2 WHERE id = L AND cart_id = (SELECT id FROM carts WHERE guest_key = <A 키>)` → 기다림 → c1 커밋 → c2 의 갱신 행 수가 0 인가.
  13. 반쪽 속성 세션: `SessionRepository.createSession()` 으로 `USER_ID` 만·`AUTH_AT` 만·`ondolithj.cart_key` 만 있는 세션 셋을 저장하고 쿠키를 심어(`TestHttp.plant("SESSION", base64(id))`) `GET /api/me`·`GET /api/health`·CSRF 있는 `POST /api/auth/logout` 뒤 각 세션 행이 남는가. 지금 코드 기준선이다(B-7 ④ 전).
  - 결과를 ledger 의 Task 1 줄 아래 「실측」 들여쓴 줄로 적는다(항목 번호·실제 값·추정과 같은가). **추정과 다르면** 그 결정의 처분을 스펙 8절의 「다르면」 문장대로 한다. 사용자 확인 전 항목(B-7·B-12·R-4)에 닿으면 멈춰 보고한다.
  - `Measure3bTest.java` 를 지우고 `git status` 에 남지 않음을 본다.
- [ ] **Step 3: 실패하는 시험**
  - `StorefrontApiTest`(`startShop`, `@AfterEach` `TRUNCATE products, categories CASCADE`)
    - 「P3B_2_숨긴_상품은_없고_가격_칸이_맞다」 — 판매 중 조합 단가 1,000·1,500 + 판매 중지 500 → `price` 1000·`price_varies` 참. 판매 중 조합이 없는 공개 상품은 `price: null`·`sold_out: true`. 사진 행 둘이면 `image_id` 는 앞 것
    - 「P3B_2_정렬_넷의_차례와_값이_같으면_id」 — `new`·`price`(null 은 뒤)·`price_desc`(null 은 뒤)·`name`
    - 「P3B_2_21번째_상품이면_has_next_와_2쪽」
    - 「P3B_2_page_와_sort_의_422」 — `page` `0`·`101`·`x`, `sort=price; DROP` → `errors.page`·`errors.sort`
    - 「P3B_2_목록은_질의_하나이고_상품_조합_사진_수와_무관하다」 — 상품 1개와 25개(조합·사진 행 포함)에서 `reads("%FROM products p%")` 증분이 같고 1
    - 「P3B_3_부모_목록에_자손_상품이_있고_질의는_둘」 — 부모·자식·손자에 상품 하나씩 → 부모 셋·자식 둘. 없는 slug 404(`CategoriesController.NOT_FOUND`). `category` 칸 `{id, name, slug}`
    - 「P3B_4_검색은_접두이고_연산자는_글자이며_숨긴_상품은_없다」 — 「셔츠」가 「셔츠를」을 찾는다, `q=a&b` 는 글자, 숨긴 상품은 맞아도 없다, `category` 와 함께
    - 「P3B_4_공백과_연산자만이면_422_q」
    - 「P3B_5_상세는_판매_중_조합만이고_가격_재고_옵션_사진_차례가_맞다」
    - 「P3B_5_숨긴_상품과_없는_slug_는_같은_404_몸」 — 몸을 경로 치환 뒤 비교(`GatingTest` 「P3A2_19」 꼴)
    - 「P3B_5_상세는_질의_넷이고_조합_수와_무관하다」
    - 「P3B_5_목록_상세_카테고리는_세션을_읽지_않는다」 — 회원 세션을 `is_active = false` 로 바꾼 뒤 셋을 불러도 세션 행이 남는다(`RevocationTest` 「공개_API_는_권한을_읽지_않는다」 :167 꼴)
    - 「P3B_6_카테고리_목록은_관리_목록과_칸과_차례가_같다」 — superuser 의 `GET /api/admin/shop/categories` 와 JSON 비교
  - `GatingTest`
    - 「P3B_18_cms_에서_공개_쇼핑몰_경로_다섯은_404_이고_몸은_경로_치환_뒤_지어낸_경로와_같다」 — GET `/api/shop/products`·`/api/shop/products/x`·`/api/shop/cart`, CSRF 를 실은 POST `/api/shop/cart/items`·`/api/shop/cart/clear`. 지어낸 경로는 `/api/shop/nope-3b`. cms 쪽은 처리기가 없어 처음부터 Green 이다 — 회귀 방지
    - 「P3B_18_shop_에서는_공개_목록이_200」
  - `OpenApiFileTest` — 경로 셋, `ProductPage`·`ProductCard`·`CategoryRef`·`ProductView`·`VariantView` 의 칸 snake_case, 목록의 422 응답
- [ ] **Step 4: Red** — `-Dtest='StorefrontApiTest,GatingTest,OpenApiFileTest'`. Expected: `StorefrontController` 의 경로가 404(`/api/shop/**` 처리기 없음), OpenAPI 경로 없음. `P3B_18_cms_…` 만 Green.
- [ ] **Step 5: 구현 → Green** — 해석 9·10. 같은 명령 + `MigrationTest,SystemApiTest,SearchApiTest,CategoriesApiTest,ProductsApiTest,GuardCheckTest`, `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 6: 변이**(하나씩, 되돌린 뒤 `cmp`)
  - V3a 목록 질의의 `p.is_visible` 빼기 → 「P3B_2_숨긴_상품은…」·「P3B_4_…숨긴_상품은_없다」 Red
  - V3b 상세 상품 질의의 `AND is_visible` 빼기 → 「P3B_5_숨긴_상품과…」 Red(404 자리 200)
  - V3c 상세 조합 질의의 `AND is_visible` 빼기 → 「P3B_5_상세는_판매_중_조합만…」 Red
- [ ] **Step 7: 커밋** `쇼핑몰 1: V22 장바구니 표(주인 하나·가격 칼럼 없음·수량 1~999), 공개 상품 목록(질의 하나, 자손 카테고리, 접두 검색, 최저 단가 정렬, 쪽 1~100)·상세(판매 중 조합만, 재고 수)·카테고리, 검색어 함수 공개` + ledger 줄(실측 줄 포함)

### Task 2: 세션 판정·한도 둘·장바구니 보기와 담기 (스펙 B-7~B-9·B-11, 2.1·2.3, P3B-7~11·14·17·18(장바구니), 해석 2~5·11)

**Files:**
- Create
  - `src/back/src/main/java/dev/ondolithj/commerce/cart/CartController.java`(package-private)
  - 시험: `commerce/cart/CartApiTest.java`
- Modify
  - `auth/SessionContextRepository.java:63-72`(해석 5)
  - `auth/RateLimitProperties.java` — 끝에 `@DefaultValue("10") int cartGuestIp, @DefaultValue("60") int cartAnonIp`. 클래스 주석에 「장바구니 둘은 3-B B-8 — 새 세션 첫 담기·익명 담기 전체」 한 구절
  - `commerce/catalog/Options.java`(해석 11)
  - 시험: `auth/AuthFixture.java`, `commerce/catalog/ProductsApiTest.java`(해석 1·2), `auth/RevocationTest.java`, `auth/RateLimitTest.java`, `commerce/GatingTest.java`, `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 1 의 V22·제약 이름, `Options.label`·`OptionGroup`, `ProductsApiTest` 공개 도우미, `RateLimiter`·`ApiErrors.tooMany`·`ClientIp.of`, `Money.MAX_AMOUNT`, `AuthFixture.awaitLockWaiters`·`db()`·`sessions()`, `RateLimitTest.withinOneWindow`·`problem429`, `TestShop.mark`
- Produces
  - `CartController` 의 레코드(「3-B 에서 정한 것」), 상수 `MAX_LINES`·`MAX_QUANTITY`·`CART_KEY`·`GONE`·`NOT_SELLING`
  - `CartView view(@AuthenticationPrincipal Actor actor, HttpServletRequest request)` — 스펙 2.3
  - `ResponseEntity<?> add(@RequestBody AddInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request)` — 스펙 2.1 1~6. 성공 204, 429 는 `ApiErrors.tooMany`
  - `private static Owner owner(Actor, HttpServletRequest)`, `private record Owner(String predicate, Object key)`(해석 3) — Task 3 이 쓴다
  - `static int quantity(BigDecimal raw)` — `null`·소수부·int 밖·1~999 밖이면 `FieldErrors(Map.of("quantity", "1~999 사이의 정수로 입력하세요"))`. Task 3 이 쓴다
  - 보기의 줄 SQL 은 스펙 2.3 2 글자 그대로다. 라벨용 옵션 질의는 `product_id = ANY(?)` 하나다

- [ ] **Step 1: 실패하는 시험**
  - `CartApiTest`(`startShop`, `@AfterEach` `TRUNCATE carts, products, categories CASCADE`. 익명은 새 `f.http()`, 회원은 `f.loginAs`)
    - 「P3B_7_없는_조합_숨긴_상품의_조합_판매_중지_조합은_404_이고_몸이_같다」 — 세 몸이 글자까지 같다, `detail` 「판매하지 않는 상품입니다」
    - 「P3B_7_재고_0_은_422_품절」 — `errors.quantity` 「품절된 상품입니다」
    - 「P3B_7_수량_0_1000_1_5_x_와_빠짐은_422」 — `errors.quantity`. `variant_id` 빠짐은 `errors.variant_id` 「필수입니다」. 매번 `carts` 행 증분 0
    - 「P3B_7_variant_id_가_UUID_가_아니면_<실측 상태>」 — Task 1 실측 7 의 상태 코드를 단언으로 고정한다
    - 「P3B_7_재고_3_에_4_는_422_남은_수량」 — 「재고가 부족합니다. (남은 수량 3개)」. 2 를 담은 뒤 2 더 → 「재고가 부족합니다. (남은 수량 3개, 장바구니에 이미 2개)」, 줄 2 그대로
    - 「P3B_7_본문의_price_cart_id_user_id_는_무시된다」 — `{"variant_id":…, "quantity":1, "price":1, "cart_id":<남의 장바구니>, "user_id":<회원>}` → 204, 보기의 `unit_price` 는 서버 값, 남의 장바구니 줄 수 그대로
    - 「P3B_8_같은_조합_2_와_3_은_한_행_5」
    - 「P3B_8_합이_999_를_넘으면_422_이고_행이_그대로이며_이미_담긴_수를_싣는다」 — 재고 2,000 에 998 담고 2 → 「한 상품은 999개까지 담을 수 있습니다. (장바구니에 이미 998개)」(M-3 — 23514 뒤 다시 읽지 않는다)
    - 「P3B_8_합이_재고를_넘으면_422_이고_행이_그대로」
    - 「P3B_8_줄_행을_쥔_동안_동시_담기_둘이_모두_반영된다」(`@Timeout(60)`, 스펙 P3B-8 경쟁) — 재고 20, 줄 5. 원시 연결이 `SET lock_timeout = '20s'` 뒤 **그 줄 행**을 `FOR UPDATE` 로 쥔다. 같은 세션으로 3·4 를 `postAsync`(30초) → `awaitLockWaiters(2)` → 커밋 → 둘 다 204, 12
    - 「P3B_9_익명_GET_넷은_세션을_만들지_않는다」 — 목록·상세·카테고리·보기, `Set-Cookie` 에 `SESSION` 없음, `f.sessions()` 그대로
    - 「P3B_9_실패한_익명_담기는_세션을_남기지_않는다」 — 400(깨진 JSON)·403(`postRaw` — CSRF 없음)·404·422 뒤 `SESSION` 쿠키 없음·세션 행 그대로(429 는 P3B-10 이 본다)
    - 「P3B_9_성공한_익명_담기만_세션_하나와_쿠키를_만든다」 — 세션 행 +1, `Set-Cookie: SESSION=…; HttpOnly; SameSite=Lax`, `Max-Age`·`Expires` 없음(스펙 8절 4 — 결과를 ledger 에). 그 세션의 속성 이름은 `ondolithj.cart_key` 하나, 값 43자, 세션 ID 와 다름, `carts.guest_key` 와 같음
    - 「P3B_9_비회원_세션으로_api_me_는_익명이고_admin_은_401_이며_세션과_줄이_남는다」
    - 「P3B_9_키를_가진_비회원의_둘째_담기는_새_세션을_만들지_않는다」 — 세션 행 증분 0, 같은 장바구니
    - 「P3B_11_99줄에_새_조합_둘은_204_와_422_있는_줄에는_더_담긴다」 — 99줄은 SQL 로 심는다. 422 「장바구니에는 100가지까지 담을 수 있습니다」
    - 「P3B_14_보기는_현재_단가로_셈한다」 — 담은 뒤 `base_price` 를 바꾸면 `unit_price`·`line_amount`·`total` 이 새 값
    - 「P3B_14_숨긴_상품의_줄은_unavailable_이고_값이_null_이며_합계에_없다」 — `unit_price`·`stock`·`line_amount`·`product_slug`·`image_id` 가 null, 이름·라벨·수량은 있다
    - 「P3B_14_재고가_수량보다_작으면_short_이고_합계에_없다」
    - 「P3B_14_판매_중지_조합의_단가가_20억을_넘어도_500_이_아니라_unavailable」 — `base 2,000,000,000`, 판매 중지 조합 차액 `+2,000,000,000`(SQL 로 심는다)
    - 「P3B_14_합계가_20억을_넘으면_over_limit」 — 단가 1,000,000,000 × 3 → `total` 3000000000·`over_limit: true`
    - 「P3B_14_라벨은_그룹_차례」 — 그룹 [사이즈, 색상]에서 `"L / 빨강"`. `{}` 는 「옵션 없음」
    - 「P3B_14_보기는_질의_둘이고_줄_수와_무관하다」 — 줄 1개와 20개에서 `reads("%FROM cart_items ci%")`·`reads("%FROM product_options WHERE product_id = ANY%")` 증분이 각각 1
    - 「P3B_14_키_없는_익명의_보기는_질의_없이_빈_장바구니」 — `{items:[], total:0, over_limit:false}`, `reads("%FROM cart_items ci%")` 증분 0
  - `RevocationTest`
    - 「P3B_17_사용자_속성_없이_다른_속성만_있는_세션은_익명이고_남는다」 — `SessionRepository.createSession()` 에 `ondolithj.cart_key` 만 넣어 저장, 쿠키를 심고 `GET /api/me` → `user: null`, 세션 행 남음
    - 「P3B_17_USER_ID_만_있고_AUTH_AT_이_없는_세션은_지워진다」 — 로그인 세션에서 `AUTH_AT` 를 지우고 저장 → `GET /api/admin` 401, 세션 없음
  - `RateLimitTest`(둘 다 `withinOneWindow`, 기동은 `AuthFixture f = new AuthFixture(); f.pg.start(); TestShop.mark(f.pg.getJdbcUrl(), f.pg.getUsername(), f.pg.getPassword()); f.startWith(false, <인자>)`, 상품·조합(재고 1,000)은 `ProductsApiTest` 도우미로 심는다)
    - 「P3B_10_새_세션_담기는_IP_분당_10_이고_키를_가진_세션은_세지_않는다」 — 인자 `cart-guest-ip=10`·`cart-anon-ip=100000`. 쿠키 없는 새 `TestHttp` 11개의 담기: 10번 204, 11번째 `problem429` 이고 `f.sessions()` 는 10. 첫 세션으로 담기 12번 204. 회원 담기 204
    - 「P3B_10_익명_담기_전체는_키를_가진_세션과_쿠키_없는_담기가_나눠_쓰고_회원은_세지_않는다」 — 인자 `cart-guest-ip=100000`·`cart-anon-ip=5`. 쿠키 없는 담기 1번(204) 뒤 그 세션으로 4번 204, 5번째 담기(그 세션)는 `problem429` 이고 줄 수량이 그대로. 쿠키 없는 새 담기도 `problem429`. 회원 담기 204
  - `GatingTest` 「P3B_18_shop_에서_장바구니_보기는_200_이고_CSRF_없는_담기는_403」
  - `OpenApiFileTest` — 경로 둘, `CartView`·`CartLine`(`status` 의 enum 셋)·`AddInput`(`variant_id, quantity` 둘뿐)
- [ ] **Step 2: Red** — `-Dtest='CartApiTest,RevocationTest,RateLimitTest,GatingTest'`. Expected: 장바구니 경로 404, 「P3B_17_사용자_속성_없이…」 는 세션이 지워져 Red, 설정 칸이 없어 한도 시험이 기동에서 실패하지 않는다(모르는 속성은 무시 — 경로 404 로 Red).
- [ ] **Step 3: 구현 → Green** — 해석 2~5·11. 같은 명령 + `OpenApiFileTest,ProductsApiTest,LoginTest,ReauthApiTest,MeApiTest`, `gen:api`·`typecheck`. Expected: 실패 0. 「세션_속성의_타입이_다르면…」 이 무수정 통과한다.
- [ ] **Step 4: 변이**(하나씩)
  - V3d 담기 판정의 `p.is_visible AND` 빼기 → 「P3B_7_없는_조합_숨긴…」 Red(404 자리 204)
  - V4 두 겹 함께: 장바구니 UPSERT 를 `ON CONFLICT DO NOTHING` 뒤 `SELECT id … WHERE <주인>` 로, 줄 쓰기를 「잠그지 않고 읽은 수량 + 담을 수」의 절대값 `INSERT … ON CONFLICT DO UPDATE SET quantity = EXCLUDED.quantity` 로 → 「P3B_8_줄_행을_쥔_동안…」 Red(12 자리 8 또는 9). 한 겹씩은 Green 이어도 결함이 아니다(스펙 7.2)
  - V5 담기의 재고 비교(2.1 5.4) 빼기 → 「P3B_7_재고_3_에_4…」·「P3B_8_합이_재고를…」 Red
  - V6 `authenticate` 를 옛 판정으로 → 「P3B_17_사용자_속성_없이…」·「P3B_9_비회원_세션으로_api_me…」 Red
  - V7 `getSession(true)` 를 `add` 첫 줄로 → 「P3B_9_실패한_익명_담기는…」 Red
  - V8a `new|` 셈 빼기 → 「P3B_10_새_세션…」 Red. V8b `anon|` 셈을 새 키일 때만 → 「P3B_10_익명_담기_전체…」 Red
  - V11a `total` 에 `ok` 아닌 줄의 소계를 더하기(`short` 줄) → 「P3B_14_재고가…」 Red. V11b 줄 SQL 의 `::bigint` 빼기 → 「P3B_14_판매_중지_조합의_단가가…」 Red(500)
- [ ] **Step 5: 커밋** `쇼핑몰 2: 사용자 속성 없는 세션은 익명으로 둔다(짝 없는 세션은 그대로 지움), 익명 담기 IP 한도 둘(새 세션 분당 10·익명 전체 분당 60, 전용 제한기), 장바구니 보기(현재 단가, 판매하지 않는 줄은 값 없음, 20억 초과 표시)·담기(세션은 성공한 비회원 담기 뒤에만, 장바구니 행 잠금 + 합산 UPSERT, 100가지)` + ledger 줄

### Task 3: 수량·빼기·비우기·로그인 병합·정리·백엔드 전체 (스펙 B-10·B-12·B-13·B-17, 2.2·2.4~2.6, P3B-12·13·15·16, 해석 3·6~8)

**Files:**
- Create
  - `src/back/src/main/java/dev/ondolithj/auth/LoginSucceeded.java`(public record, 주석 「로그인 성공 — 세션 저장·재인증 도장 뒤(3-B B-12). 코어는 듣는 쪽을 모른다」)
  - `src/back/src/main/java/dev/ondolithj/commerce/cart/CartMerge.java`, `CartSweep.java`(package-private)
  - 시험: `commerce/cart/CartMergeTest.java`
- Modify
  - `auth/LoginController.java`(해석 6), `commerce/cart/CartController.java`(셋)
  - 시험: `CartApiTest`, `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 2 의 `owner`·`Owner`·`quantity(BigDecimal)`·`CART_KEY`·`MAX_LINES`·`GONE`, `TransactionTemplate`·`JdbcClient`, `OutputCaptureExtension`, `AuthFixture.loginBody`
- Produces
  - `ResponseEntity<Void> quantity(@PathVariable UUID id, @RequestBody QuantityInput in, Actor, HttpServletRequest)` — 스펙 2.2(읽기 술어 → 판정 → 쓰기 술어)
  - `ResponseEntity<Void> remove(@PathVariable UUID id, Actor, HttpServletRequest)`, `ResponseEntity<Void> clear(Actor, HttpServletRequest)`
  - `CartMerge.merge(LoginSucceeded e)`, `CartSweep.sweep()`(시험이 바로 부른다)

- [ ] **Step 1: 실패하는 시험**
  - `CartApiTest`
    - 「P3B_12_남의_줄의_수량_변경과_빼기는_404_이고_없는_id_UUID_아님과_몸이_같으며_DB_가_그대로」 — 비회원 A·비회원 B·회원 C 가 각자 줄. A→B·A→C·C→A. 몸은 `…/items/<id>` 를 `{p}` 로 바꾼 뒤 같다
    - 「P3B_12_남의_줄에_재고_초과_수량도_404」 — B 의 줄(재고 3)에 A 가 수량 50 → 404(422 아님), 같은 몸(V1a)
    - 「P3B_12_읽기와_쓰기_사이에_다른_장바구니로_옮겨진_줄은_404_이고_그대로」(`@Timeout(60)`, V1b) — A 의 줄 L(수량 1). 원시 연결이 `SET lock_timeout = '20s'` 뒤 `UPDATE cart_items SET cart_id = <B 장바구니> WHERE id = L`(B 에 같은 조합 없음, 커밋 전). A 의 수량 2 를 `postAsync` → `awaitLockWaiters(1)` → 커밋 → 404, L 의 수량 1·`cart_id` B
    - 「P3B_12_비우기는_자기_장바구니만」
    - 「P3B_12_키_없는_익명의_수량_빼기는_404_비우기는_204_이고_세션을_만들지_않는다」 — `reads("%FROM cart_items%")` 증분 0
    - 「P3B_13_수량_범위와_재고_초과는_422_이고_행이_그대로」 — 0·1000·1.5, 재고 3 에 4(「…남은 수량 3개」), 재고 0 이면 「품절된 상품입니다」
    - 「P3B_13_판매_중지_줄의_수량_변경은_422_이고_빼기는_된다」
    - 「P3B_13_바꾼_수량이_보기에_보인다」
    - 「P3B_16_8일_지난_비회원_장바구니만_정리된다」 — `updated_at` 을 SQL 로 고친 셋(비회원 8일·비회원 6일·회원 8일). `f.ctx.getBean(CartSweep.class).sweep()` 뒤 첫째와 그 줄만 사라진다
    - 「P3B_16_정리_질의가_실패해도_던지지_않는다」 — 시험 트리거 `BEFORE DELETE ON carts FOR EACH STATEMENT` 가 `RAISE EXCEPTION`, `sweep()` 이 던지지 않고 행이 그대로. `finally` 에서 트리거를 지운다
  - `CartMergeTest`(`startShop` + `connection-init-sql=SET lock_timeout = '20s'`(3-A2 꼴), `@ExtendWith(OutputCaptureExtension.class)`, 회원은 `f.user(…)`, 비회원 담기 뒤 같은 `TestHttp` 로 `POST /api/auth/login`)
    - 「P3B_15_로그인하면_비회원_장바구니가_합쳐지고_사라지며_속성이_지워지고_세션_ID_가_바뀐다」 — 비회원 A×2·B×1, 회원 A×1·C×1 → 로그인 204 **직후** 회원 A×3·B×1·C×1, `carts` 의 `guest_key` 행 0, 세션 속성 `ondolithj.cart_key` 없음, 쿠키의 세션 ID 가 로그인 전과 다름
    - 「P3B_15_자르기는_재고와_999_이고_재고_0_이면_회원_줄은_그대로」 — 회원 5·비회원 1·재고 2 → 2. 합 999 초과 → 999. 재고 0 → 비회원 줄은 옮겨지지 않고 회원 5 그대로(M-8)
    - 「P3B_15_회원_100줄이면_새_줄은_버려지고_있는_조합은_합쳐진다」 — 회원 100줄(SQL)·비회원 새 조합 하나와 회원 쪽에 있는 조합 하나 → 회원 100줄, 있는 조합 수량이 늘었고, 새 조합 없음, 비회원 장바구니 행 없음(I-1)
    - 「P3B_15_회원_99줄에_새_줄_둘이면_먼저_담은_줄만」 — 비회원 X 를 먼저, Y 를 나중에 담음 → 회원 100줄, X 있음·Y 없음
    - 「P3B_15_회원_장바구니_행을_쥔_동안_넣은_회원_줄을_덮지_않는다」(`@Timeout(60)`, V10) — 회원은 C×1 만. 비회원 A×2. 원시 연결이 회원 장바구니 행을 `FOR UPDATE` 로 쥐고 회원 줄 A×1 을 넣은 채(커밋 전) → 로그인 비동기 → `awaitLockWaiters(1)` → 커밋 → 204, 회원 A 3
    - 「P3B_15_병합_질의가_실패해도_로그인은_204_이고_출력에_키와_이메일이_없으며_속성이_지워진다」 — 시험 트리거 `BEFORE INSERT ON cart_items FOR EACH ROW WHEN (NEW.cart_id = <회원 장바구니>)` 가 `RAISE EXCEPTION`. 캡처 출력에 비회원 키·이메일 0회, WARN 줄 「장바구니를 합치지 못했습니다」 하나
    - 「P3B_15_회원_장바구니_행이_잠긴_채면_로그인은_시한_뒤_204_이고_속성이_지워진다」(`@Timeout(60)`, M-9) — 원시 연결이 회원 장바구니 행을 `FOR UPDATE` 로 쥐고 놓지 않는다. 로그인(비동기, 30초 시한)이 204 이고 걸린 시간이 3초 이상 15초 미만. 원시 연결을 되돌린 뒤 회원 장바구니에 비회원 줄이 없다. WARN 에 `CannotAcquireLockException` 꼴 이름(실제 이름을 결과 줄에)
  - `OpenApiFileTest` — 경로 셋, `QuantityInput`(`quantity` 하나)
- [ ] **Step 2: Red** — `-Dtest='CartApiTest,CartMergeTest'`. Expected: 수량·빼기·비우기 경로 404·405, 로그인 뒤 회원 장바구니에 비회원 줄 없음, `CartSweep` 빈 없음(컴파일).
- [ ] **Step 3: 구현 → Green** — 해석 3·6~8. 같은 명령 + `OpenApiFileTest,LoginTest,RevocationTest,ReauthApiTest,ReauthTest,RateLimitTest`, `gen:api`·`typecheck`. Expected: 실패 0. `LoginTest`(cms)가 무수정 통과한다 — cms 에는 듣는 빈이 없다.
- [ ] **Step 4: 결과 줄** — ledger 에 적는다: 스펙 8절 6 이 경쟁 시험으로 고정된 것, M-9 시험의 실제 예외 이름·걸린 시간.
- [ ] **Step 5: 변이**(하나씩)
  - V1a 수량 읽기 문장의 `AND ci.cart_id = (…)` 빼기 → 「P3B_12_남의_줄에_재고_초과…」 Red(404 자리 422)
  - V1b 수량 UPDATE 문장의 `AND cart_id = (…)` 빼기 → 「P3B_12_읽기와_쓰기_사이에…」 Red(404 자리 204, B 쪽 수량 2)
  - V2 빼기 DELETE 의 주인 술어 빼기 → 「P3B_12_남의_줄의…」 Red
  - V9 병합의 `DELETE FROM carts WHERE id = :guest` 빼기 → 「P3B_15_로그인하면…」 Red(비회원 행 남음)
  - V10 병합에서 회원 줄을 회원 장바구니 UPSERT **앞에** 읽어 합칠 값을 Java 로 셈한 뒤 절대값으로 쓰기 → 「P3B_15_회원_장바구니_행을_쥔_동안…」 Red(A 3 자리 2)
  - V12 정리 질의의 `user_id IS NULL AND` 빼기 → 「P3B_16_8일_지난…」 Red(회원 장바구니가 사라진다)
- [ ] **Step 6: 커밋** `쇼핑몰 3: 장바구니 수량·빼기·비우기(주인 술어는 읽기·쓰기 두 문장, 남의 줄은 어떤 수량이든 404), 로그인 이벤트와 병합(한 트랜잭션, 재고·999 자르기, 새 줄은 남은 자리까지, 잠금 3초·실패는 삼키고 속성은 늘 지움), 7일 지난 비회원 장바구니 정리` + ledger 줄
- [ ] **Step 7: 실측 결과 대조** — ledger 의 Task 1 실측 줄 가운데 Task 2·3 시험이 고정한 것(4·5·6·8·10·12)에 「시험 <이름>이 고정」을 덧붙인다.
- [ ] **Step 8: (묶음 A 끝) 셸 + 백엔드 전체**
  - `for t in tests/*.test.sh; do bash "$t" || exit 1; done`
  - `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test`
  - Expected: 실패 0. 숫자를 적는다(기준 1277 + 새 시험). 해석 1 표 밖의 실패는 고치기 전에 멈추고 보고한다. Testcontainers 잔여 0 을 확인한다.

---

## 프런트·마감 — 묶음 B(Task 4~5)

### Task 4: 쇼핑몰 문·목록·상세·띠·로그인 캐시 (스펙 B-15·B-16, 5.1~5.3·5.5, P3B-19·20·21(쿼리 지우기), 해석 12·14, Review Focus 1~3)

**Files:**
- Create
  - `src/front/src/shared/lib/won.ts`
  - `src/front/src/features/site/ShopRoute.tsx`·`ShopRoute.test.tsx`
  - `src/front/src/features/storefront/index.tsx`, `ShopBar.tsx`, `ProductList.tsx`·`ProductList.test.tsx`, `ProductDetail.tsx`·`ProductDetail.test.tsx`
  - `src/front/src/features/auth/useMe.test.tsx`
- Modify
  - `app/App.tsx`(라우트 셋, 해석 12), `app/App.test.tsx`
  - `features/auth/LoginPage.tsx:44-47`·`useMe.ts:23-26` — `queries.removeQueries({ queryKey: ["shop"] });` 한 줄씩(「쇼핑몰 장바구니는 요청자마다 다르다 — 로그인 뒤 병합된 장바구니를 다시 읽는다(3-B 5.1)」)
  - `features/auth/LoginPage.test.tsx`
  - `features/admin/shop/ProductEditPage.tsx`(:31-33 `won` 제거), `ProductsPage.tsx:10`, `ProductVariants.tsx:12`, `ProductEditPage.test.tsx:7`(import 만)

**Interfaces:**
- Consumes(`schema.d.ts`): `ProductPage`·`ProductCard`·`ProductView`·`VariantView`·`CategoryItem`·`CartView`·`AddInput`. `useSave`·`SaveAlert`·`LoadFailure`·`parsePage`(`shared/api/load.tsx:23`)·`useFocusOnMount`·`useSite`·`NotFound`·`LoadFailed`, 시험 `mockApi`·`json`·`renderWithQuery`(`test-api.tsx`)
- Produces
  - `export function won(n: number): string`(`shared/lib/won.ts`)
  - `export function ShopRoute({ screen }: { screen: ShopScreen })`, `export type ShopScreen`, `export default function Storefront`(해석 12)
  - `export function ShopBar()` — 카테고리 트리 링크(`/shop/c/<slug>`, 깊이마다 중첩 `ul`), 검색 폼(`<input aria-label="상품 검색">` → `/shop?q=`), 「장바구니 (n)」 링크(`/cart`, n 은 `["shop", "cart"]` 의 줄 수)
  - `export function ProductList()` — `list`·`category` 둘 다(주소의 `slug`·`q`·`sort`·`page`)
  - `export function ProductDetail()` — 담기 204 뒤 `["shop", "cart"]` 를 무효로 한다
- [ ] **Step 1: 실패하는 시험**
  - `ShopRoute.test`(`vi.mock("@/features/storefront", …)` 의 팩터리가 부를 때마다 셈을 하나 올린다)
    - 「P3B_19_사이트를_읽는_동안은_아무것도_그리지_않는다」
    - 「P3B_19_cms_와_실패면_찾을_수_없습니다이고_storefront_를_불러오지_않는다」 — 셈 0
    - 「P3B_19_shop_이면_화면을_그린다」
  - `App.test` 「운영_상태에서_shop_은_페이지_본문이_아니라_쇼핑몰_화면」 — `/api/pages` 를 부르지 않는다(:86 꼴)
  - `ProductList.test`
    - 「P3B_20_가격은_원_단위이고_price_varies_면_물결_null_이면_판매_준비_중」 — 「12,000원」·「12,000원~」·「판매 준비 중」
    - 「P3B_20_품절은_글자다」
    - 「P3B_20_정렬과_쪽은_주소에_남는다」 — 정렬 `<select aria-label="정렬">` 을 바꾸면 `?sort=price`, 「다음」은 `page=2`, 1쪽에는 「이전」이 없다
    - 「P3B_20_카테고리_화면은_그_이름이_제목이고_404_면_찾을_수_없습니다」
    - 「P3B_20_검색_결과_제목과_422_q_는_칸_아래_문구」
    - 「P3B_20_빈_목록은_상품이_없습니다」
    - Review Focus 1 「주소의_page_가_정수가_아니면_1쪽_100을_넘으면_100쪽을_읽는다」 — `?page=0`·`?page=abc` → 요청 `page=1`, `?page=101` → `page=100`
    - 「썸네일은_공개_사진_주소이고_alt_는_빈_값」 — `/api/shop/images/<id>/thumb`, `image_id` null 이면 `img` 없음
  - `ProductDetail.test`
    - 「P3B_20_그룹_둘을_고르면_맞는_조합의_가격과_재고」 — 「재고 5개」
    - 「P3B_20_판매_중_조합이_없는_선택은_판매하지_않는_조합이고_단추가_꺼진다」
    - 「P3B_20_담기_본문은_variant_id_와_quantity_뿐」 — 요청 몸의 키 집합이 정확히 둘
    - 「P3B_20_204_면_담았다는_알림과_장바구니_링크_404_422_429_는_문구」 — 404 「판매하지 않는 상품입니다」, 422 `errors.quantity` 글자, 429 `useSave` 문구
    - 「조합이_하나도_없으면_판매_준비_중입니다」, 「옵션이_없는_상품은_선택_칸이_없다」
    - Review Focus 2 「옵션을_모두_고르기_전에는_담기_단추가_꺼진다」
    - Review Focus 3 「품절_조합을_고르면_품절이고_담기_단추가_꺼진다」
    - 「사진_alt_는_첫_장이_이름_나머지는_이름_사진_n이고_나머지는_lazy」
    - 「이름과_설명의_b_태그는_글자다」
  - `LoginPage.test` 「로그인하면_shop_쿼리를_지운다」(:102 「…게시판_캐시를_지운다」 꼴), `useMe.test` 「로그아웃하면_shop_쿼리를_지운다」(`renderHook(useLogout)` — `queryClient` 에 `["shop","cart"]` 를 넣고 부른 뒤 없음)
- [ ] **Step 2: Red** — `cd src/front && nice -n 19 npx vitest run src/features/site/ShopRoute.test.tsx src/app/App.test.tsx src/features/storefront src/features/auth/LoginPage.test.tsx src/features/auth/useMe.test.tsx`. Expected: 모듈 없음, `/shop` 이 `PageView`, `["shop"]` 가 남는다.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `src/features/admin/shop`, `npm run typecheck`, `bash tests/html-sinks.test.sh`. Expected: 실패 0. html-sinks 예외 표는 바뀌지 않는다. 변이는 없다(화면 — 막는 것은 서버).
- [ ] **Step 4: chunk 이름(스펙 8절 9)** — `nice -n 19 npm run build` 뒤 `ls dist/assets | grep -i storefront` 의 이름과, 표지 둘(해석 13)의 `grep -l` 이 그 파일 하나뿐인지를 ledger 에 적는다. `dist/` 는 지운다.
- [ ] **Step 5: 커밋** `쇼핑몰 4: 공개 쇼핑몰 문(사이트를 읽은 뒤 shop 이면 lazy chunk, 아니면 찾을 수 없음), 상품 목록·카테고리·검색(주소에 정렬·쪽)·상세(옵션 고르기·담기), 쇼핑몰 띠, 로그인·로그아웃이 shop 쿼리를 지운다, 금액 표기를 공용으로` + ledger 줄

### Task 5: ▶ 장바구니 화면·E2E·빌드 출력·문서·전체 시험 (스펙 5.4·5.5, P3B-21~24, 해석 13·14, Review Focus 4·5)

**Files:**
- Create
  - `src/front/src/features/storefront/CartPage.tsx`·`CartPage.test.tsx`
  - `src/front/e2e/shop-storefront.spec.ts`
- Modify
  - `features/storefront/index.tsx`(`SCREENS.cart`), `app/App.tsx`(`/cart` 줄)
  - `e2e/stack.ts`(해석 13)
  - `docs/decisions.md`, `docs/appendix-a.md`, `docs/appendix-b.md`, 스펙(Step 5)

**Interfaces:**
- Consumes: Task 4 의 `won`·`ShopScreen`·`["shop", "cart"]`, `schema.d.ts` 의 `CartView`·`CartLine`·`QuantityInput`, `ConfirmButton`(`shared/ui/confirm.tsx:28`)·`useSave`·`SaveAlert`, E2E `installSite`·`loginAdmin`·`login`·`watch`·`scripts`(`stack.ts`)·`adminPost`(`mailbox.ts:125`)
- Produces: `export function CartPage()` — 성공한 변경·빼기·비우기 뒤와 422 뒤 `["shop", "cart"]` 를 무효로 한다
- [ ] **Step 1: 실패하는 시험** — `CartPage.test`
  - 「P3B_21_세_status_의_글자」 — `unavailable` 「판매하지 않는 상품입니다 — 빼 주세요」(단가·수량 칸 없음, 「빼기」만), `short` 「재고가 부족합니다(남은 수량 N개)」·재고 0 「품절」
  - 「P3B_21_변경_본문은_quantity_뿐」 — 수량 칸 `aria-label="<이름> <라벨> 수량"`, `max` 는 `min(stock, 999)`
  - 「P3B_21_빼기와_비우기는_확인_뒤_보낸다」 — 확인 문장 「장바구니에서 뺄까요?」, 단추 이름 「<이름> 빼기」
  - 「P3B_21_over_limit_이면_20억_문구」, 「P3B_21_합계는_원_단위」
  - 「P3B_21_빈_장바구니는_상품_보러_가기」
  - Review Focus 4 「수량_변경_422_뒤에는_장바구니를_다시_읽는다」 — 둘째 GET 이 그 줄을 `unavailable` 로 주면 그 글자가 보인다
  - Review Focus 5 「수량_칸이_빈_값_0_1_5_면_보내지_않고_칸_오류」
  - 「이름은_slug_가_있으면_링크_없으면_글자」
- [ ] **Step 2: Red** — `npx vitest run src/features/storefront/CartPage.test.tsx`. Expected: 모듈 없음.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `src/features/storefront src/app/App.test.tsx`, `npm run typecheck`, `bash tests/html-sinks.test.sh`. Expected: 실패 0. 변이는 없다.
- [ ] **Step 4: E2E 와 빌드 출력**
  - `e2e/shop-storefront.spec.ts` 시험 둘
    - 「쇼핑몰 손님이 부모 카테고리에서 자식 카테고리 상품을 찾아 옵션을 골라 담고, 장바구니에서 수량을 바꾸고, 로그인하면 그 줄이 회원 장바구니에 있으며, 320px 에서 가로 스크롤이 없다」(P3B-22) — 해석 13 으로 shop 전환·데이터. 익명 문맥이 `/shop` → 부모 카테고리(자식 상품 보임) → 상세 → 「빨강」·「S」 고르고 수량 2 → 「장바구니에 담기」 → 「장바구니 (1)」 → `/cart` 수량 3 「변경」 → 합계 → 같은 문맥 `login(page, MEMBER, …)` → `/cart` 에 그 줄 3. 320px 에서 `/shop`·`/shop/p/<slug>`·`/cart` 의 `scrollWidth - clientWidth ≤ 0`. CSP 위반 0
    - 「cms 사이트의 익명 방문은 쇼핑몰 표지가 든 JS 를 받지 않고, shop 사이트의 상세는 표지마다 받는다」(P3B-23) — cms 에서 `scripts(ctx)` 로 `/`·`/board/<slug>`(게시판 하나를 만든다)·`/shop`·`/shop/p/x`·`/cart` → `filter(hasStorefront).length` 0, `/shop` 은 「찾을 수 없습니다」. 그다음 shop 으로 바꾸고 새 익명 문맥의 상세에서 표지마다 하나 이상(해석 13)
  - `cd src/front && nice -n 19 npm run build` 뒤(P3B-24)
    - 표지마다 `grep -l` 이 `storefront-*.js` 하나만 낸다(0 이 아니다). `index-*.js`·`AdminGate-*.js`·`shop-*.js` 에 표지 0
    - 「larger than 500 kB」 0줄
    - `index`·`useSave`·`AdminGate`·`shop`·`storefront` 크기를 적는다. 예산(스펙 5.5): `storefront` ≤ 35 kB, `index` 증가 ≤ +1 kB, `AdminGate`·`shop` 은 `won` 을 옮긴 몫만. 넘으면 단언을 줄이지 않고 멈춰 보고한다
  - 실행: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B -DskipTests package` 뒤 `cd src/front && nice -n 19 npx playwright test e2e/shop-storefront.spec.ts e2e/shop-products.spec.ts e2e/shop-gating.spec.ts e2e/login.spec.ts`. Expected: 실패 0
- [ ] **Step 5: 문서 정정**
  - 스펙 P3B-1~24 끝에 「결과(3-B): <시험 이름>」 한 줄씩 단다.
  - 스펙 8절 1~13 아래 「결과(3-B)」 줄 — ledger 의 실측 줄을 옮긴다.
  - 부록 A FR-603·614·615(나머지) 행과 부록 B P-301~P-305·P-401~P-404 행을 고친다.
- [ ] **Step 6: 결정 문서** — `## Phase 3-B 구현 결과 (<날짜>)` 절을 「Phase 3-A2 구현 결과」 뒤(그 「독립 최종 검토」 묶음 뒤)에 둔다. 담는 것:
  - 기본 사실: Task 별 커밋, 마이그레이션 `V22__carts.sql` 하나, 새 의존성 없음(`git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 빈 값)
  - **1-A 문장 바뀜**: 「익명 요청은 세션을 만들지 않는다」 → 「익명 요청은 성공한 담기 전까지 세션을 만들지 않는다」(CQ3 (가), 사용자 확인 전)
  - 스펙 R-1~R-22 와 이 계획 Ruling 후보 1~4 의 실제 결과, 스펙 8절 실측 요약
  - 바뀐 기존 시험: 해석 1 의 표, 그리고 `git diff main...HEAD --numstat` 으로 삭제 줄이 있는 시험 파일 전부
  - 변이 결과: 「변이 번호 표」 열여덟 — Task 별 개수, 처음부터 Green 이던 것
  - 수치: 시험 숫자와 묶음 크기(3-A2 값과 견준다)
  - 대조: P3B-1~24, Review Focus 다섯, 스펙 6절 대조표 행
  - 최종 보고 항목(스펙 12절): R-1·R-2·R-3·R-4(Phase 4 전 사이트 전체 한 버킷 포함)·R-16, B-7 ④
- [ ] **Step 7: 전체 시험·빌드**
  - `nice -n 19 mise run test`, `nice -n 19 mise run e2e`(jar 를 이 브랜치에서 다시 빌드), `cd src/front && nice -n 19 npm run build`
  - 셸·백엔드·프런트·E2E 의 통과·실패 숫자를 적는다. 기준은 셸 355, 백엔드 Task 3 Step 8 의 숫자, 프런트 938, E2E 86 이다.
  - 백엔드는 `git diff --stat <Task 3 커밋> -- src/back` 이 비어 있으면 다시 돌리지 않고 그 사실을 적는다. 못 돌린 것은 「미실행」과 이유를 적는다.
  - 계획에 없던 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.
- [ ] **Step 8: 공개 점검** — `bash scripts/check-public.sh $(git diff --name-only main...HEAD)` 가 exit 0 이고 `git config user.email` 이 noreply 다. 스크래치·`dist/`·`test-results/` 를 정리한다.
- [ ] **Step 9: 커밋** `쇼핑몰 5: 장바구니 화면(세 상태 글자, 수량 변경·빼기·비우기, 20억 초과 안내), E2E shop-storefront.spec(담기·병합·320px·cms 표지 0), 3-B 구현 결과, 스펙 결과 줄·부록 A·B` + ledger 줄
- [ ] **Step 10: 완료 기준 대조** — P3B-1~24 가 모두 시험 이름(또는 빌드 출력 결과 줄)을 가진다. 빈 줄이 있으면 그 시험을 먼저 만든다.
- [ ] **Step 11: advisor** — 커밋한 뒤, 끝났다고 말하기 전에 부른다.
- [ ] **Step 12: PR 본문 초안**(주 세션에 넘긴다 — push·PR 은 사용자 승인 뒤). 반드시 넣는 것:
  - 맨 위 「사용자 확인 전」 — R-1(재고 수 공개), R-2(병합 시점·실패·잠금 3초), R-3(7일), R-4(한도 둘·Phase 4 전 사이트 전체 한 버킷), R-16(공개 사진 `no-store`), CQ3 의 B-7 ④(1-A 문장), 그 밖의 R-n·Ruling 후보 1~4
  - 마이그레이션 `V22__carts.sql`·새 의존성 없음 한 줄
  - 코어 변경 넷(세션 판정, 로그인 이벤트, `SearchTerms` 공개, 한도 칸 둘)
  - 묶음 크기 한 줄
  - 끝에 `🤖 Generated with [Claude Code](https://claude.com/claude-code)`

---

## 변이 번호 표 (스펙 7.2 — 하위 변이를 펴면 열여덟)

| # | 변이 | Red 가 나야 할 시험 | Task |
|---|---|---|---|
| V1a | 수량 읽기의 주인 술어 빼기 | 「P3B_12_남의_줄에_재고_초과_수량도_404」(422) | 3 |
| V1b | 수량 UPDATE 의 주인 술어 빼기 | 「P3B_12_읽기와_쓰기_사이에…」(204) | 3 |
| V2 | 빼기 DELETE 의 주인 술어 빼기 | 「P3B_12_남의_줄의…」 | 3 |
| V3a·V3b·V3c | 목록·상세 상품·상세 조합의 공개 술어 | 「P3B_2_…」·「P3B_4_…」, 「P3B_5_…」 둘 | 1 |
| V3d | 담기 판정의 `p.is_visible` | 「P3B_7_없는_조합…」 | 2 |
| V4 | 장바구니 행 잠금 + 합산 UPSERT 두 겹 함께 | 「P3B_8_줄_행을_쥔_동안…」 | 2 |
| V5 | 담기의 재고 비교 | 「P3B_7_재고_3_에_4…」·「P3B_8_합이_재고를…」 | 2 |
| V6 | 세션 판정을 옛 판정으로 | 「P3B_17_…」·「P3B_9_비회원_세션으로…」 | 2 |
| V7 | 세션 만들기를 담기 첫 줄로 | 「P3B_9_실패한_익명_담기는…」 | 2 |
| V8a·V8b | `new\|` 셈 빼기 / `anon\|` 셈을 새 키일 때만 | 「P3B_10_…」 둘 | 2 |
| V9 | 병합의 비회원 장바구니 DELETE | 「P3B_15_로그인하면…」 | 3 |
| V10 | 병합의 회원 줄을 잠금 앞에서 읽기 | 「P3B_15_회원_장바구니_행을_쥔_동안…」 | 3 |
| V11a·V11b | 합계에 `ok` 아닌 줄 / `::bigint` 빼기 | 「P3B_14_재고가…」 / 「P3B_14_판매_중지_조합의_단가가…」 | 2 |
| V12 | 정리 질의의 `user_id IS NULL` | 「P3B_16_8일_지난…」 | 3 |

## 완료 기준 대조표 (스펙 7.1)

| 기준 | 시험 | Task |
|---|---|---|
| P3B-1 V22 | `MigrationTest` 「V22_…」 | 1 |
| P3B-2~6 상품 읽기 | `StorefrontApiTest` 「P3B_2_…」~「P3B_6_…」 | 1 |
| P3B-7·8 담기 | `CartApiTest` 「P3B_7_…」·「P3B_8_…」 | 2 |
| P3B-9 세션 | `CartApiTest` 「P3B_9_…」(429 몫은 P3B-10) | 2 |
| P3B-10 한도 | `RateLimitTest` 「P3B_10_…」 둘 | 2 |
| P3B-11 행 상한 | `CartApiTest` 「P3B_11_…」 | 2 |
| P3B-12·13 IDOR·수량 | `CartApiTest` 「P3B_12_…」·「P3B_13_…」 | 3 |
| P3B-14 보기·금액 | `CartApiTest` 「P3B_14_…」 | 2 |
| P3B-15 병합 | `CartMergeTest` 「P3B_15_…」 일곱 | 3 |
| P3B-16 정리 | `CartApiTest` 「P3B_16_…」 둘 | 3 |
| P3B-17 코어 세션 | `RevocationTest` 「P3B_17_…」 둘 | 2 |
| P3B-18 게이팅·문서 | `GatingTest` 「P3B_18_…」 셋, `OpenApiFileTest` | 1·2(문서 1~3) |
| P3B-19 문 | `ShopRoute.test`, `App.test` 「운영_상태에서_shop_…」 | 4 |
| P3B-20 목록·상세 화면 | `ProductList.test`·`ProductDetail.test` | 4 |
| P3B-21 장바구니 화면·캐시 | `CartPage.test`(5), `LoginPage.test`·`useMe.test`(4) | 4·5 |
| P3B-22·23 E2E | `e2e/shop-storefront.spec.ts` 둘 | 5 |
| P3B-24 빌드 출력 | Task 5 Step 4 결과 줄 | 5 |

## 묶음 경계와 PR 경계

| 묶음 | Task | 산출물 | 묶음 끝의 확인 |
|---|---|---|---|
| A 백엔드 | 1~3 | V22·실측·상품 읽기, 세션·한도·보기·담기, 수량·병합·정리 | Task 별 클래스 + `OpenApiFileTest`, 끝에 셸 + 백엔드 전체(Task 3 Step 8) |
| B 프런트·마감 | 4·5 | 문·목록·상세·띠, 장바구니 화면·E2E·문서 | 전체(`mise run test`·`mise run e2e`·빌드) |

- 차례는 바꾸지 않는다. 각 Task 가 앞 Task 에서 받는 것:
  - 2: 1 의 V22·제약 이름·실측 7(UUID 칸 상태)
  - 3: 2 의 `owner`·`Owner`·`quantity(BigDecimal)`·상수
  - 4·5: 1~3 의 `schema.d.ts`. 5 는 4 의 `won`·`ShopScreen`·`SCREENS`
  - Task 5 의 jar 는 1~3 을 담아야 한다.
- **PR 경계는 Task 5 Step 9 커밋이다.** PR 하나(3-B)이고 마이그레이션은 V22 하나다. push·PR 생성은 주 세션이 사용자 승인 뒤에 한다.

## 자체 검토

1. **스펙 범위** — 0.2 의 여덟 줄이 Task 에 다음처럼 나뉜다. 0.3 범위 밖은 어느 Task 에도 없다(의도).
   - P-301·302·305·FR-614·FR-615 나머지는 1·4, P-303·304 는 1·4
   - P-401~404 + 비우기는 2·3·5, FR-603(비회원·병합·정리)은 2·3
   - 코어 넷은 1(`SearchTerms`)·2(세션 판정·한도 칸)·3(로그인 이벤트), 데이터는 1
2. **보안·재고 Red** — 각 변이를 도는 Task: 1 은 V3a~c, 2 는 V3d·V4·V5·V6·V7·V8a·V8b·V11a·V11b, 3 은 V1a·V1b·V2·V9·V10·V12. 합 열여덟.
3. **이름 일치** — 앞 Task 가 정하고 뒤 Task 가 쓰는 이름이다.
   - 1 → 4: `ProductPage`·`ProductCard`·`ProductView`·`VariantView`·`CategoryRef`(`schema.d.ts`)
   - 2 → 3: `CartController.owner`·`Owner`·`quantity(BigDecimal)`·`CART_KEY`·`MAX_LINES`·`GONE`
   - 2 → 4·5: `CartView`·`CartLine`·`AddInput`. 3 → 5: `QuantityInput`
   - 4 → 5: `won`·`ShopScreen`·`SCREENS`·`["shop", "cart"]`
4. **기존 호출처**(grep 확인)
   - `SearchTerms.tsquery` 는 `SearchController:76`·`PostsController:360`(게시판 안 검색)이고, public 으로 바꿔도 호출이 그대로다.
   - `LoginController` 생성자를 직접 부르는 곳이 없다(스프링만).
   - `SessionContextRepository` 는 `AuthConfig.java:78` 하나가 만든다.
   - `won` 의 import 는 `ProductsPage`·`ProductVariants`·`ProductEditPage.test` 셋이다.
   - `RateLimitProperties` 는 레코드라 칸을 끝에 더해도 기존 접근자가 그대로다.
5. **분량** — Task 다섯, 묶음 둘. 시그니처·문구·시험 이름·단언·명령·변이만 적었다. 함수 몸은 스펙 2절 차례와 해석에 맡긴다.
