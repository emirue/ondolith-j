# Phase 3-C 주문 생성·상태머신·약관·배송비(P-405·P-406·P-411·FR-604·FR-613·FR-619·FR-626·A-207·A-512·A-201·A-502) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** shop 사이트의 회원·비회원이 장바구니로 주문을 만든다. 금액·배송비·합계는 서버가 한 트랜잭션에서 정하고, 재고는 그 자리에서 줄어든다. 주문은 `payment_pending` 으로 시작하고, 상태는 Java 표 하나와 비교-교환 한 문장으로만 바뀐다. 주문 때 동의한 약관 버전이 남는다. 미완결 주문이 있으면 shop → cms 전환이 거부된다.

**Architecture:**
- 마이그레이션은 `V23__orders.sql` 하나다(`orders`·`order_items`·`terms`·`order_agreements`, 거부 트리거 — 스펙 4절 SQL 그대로). **새 의존성은 없다.**
- 새 백엔드 코드는 `dev.ondolithj.commerce.order` 다. 처리기는 모두 package-private 이다.
  - `CheckoutController` — 주문서 GET·주문 생성. `site.type` 글자가 있는 commerce 의 유일한 파일
  - `TermsController` — A-207 둘·P-411, 시행 중 질의 상수
  - `PolicyController` — A-512 둘, 배송 설정 읽기 하나
  - `OrderStatus` — **public** enum(16개·전이 25개·`move`). 3-D 이후 다른 패키지와 코어 시험이 쓴다
- `commerce/cart/CartLines`(public, 새) — 장바구니 줄 읽기·판정 하나. 장바구니 보기·주문서·주문 생성이 함께 쓴다(스펙 C-1). `CartController` 에서 옮긴다.
- `commerce/Money` 에 `apportion`·`shippingFee` 를 더한다. 상품 지우기는 주문된 상품이면 409 다.
- 코어에 닿는 곳은 셋이다. commerce 를 import 하지 않는다.
  - `admin/SiteTypeController` — 전환을 트랜잭션으로, 미완결 주문 세기(C-21)
  - `auth/RateLimitProperties` — 칸 둘(`orderGuestIp` 10, `orderMember` 10)
  - `shared/OperationLog.Action` — `TERMS_CREATE` 하나
- 프런트 공개 화면은 storefront chunk(`features/storefront/`)에, 관리 화면은 관리 `shop` chunk(`features/admin/shop/`)에 더한다. `index` 에는 라우트 두 줄만 더한다.

**Tech Stack:** Spring Boot 4.1.2, Java 25, Spring Security 7.1.2, Spring Session JDBC, PostgreSQL 18, Flyway(Boot 관리 판), Jackson 3(`tools.jackson`), springdoc 3.2.0(시험 전용), React 19.3.1, React Router 8.5.1, TanStack Query 5.107.1, react-hook-form 7.92.0·zod 4.6.7·@hookform/resolvers 7.0.6, Vitest 5.1.0, Playwright 1.65.0. 판은 3-B 와 같고 바꾸지 않는다.

**Spec:** `docs/superpowers/specs/2026-12-12-phase3c-orders-design.md`(독립 검토 반영본 — 14절)
- 결정 C-1~C-24, 2절 판정 순서와 잠금(2.1~2.6), 3절 API, 4절 V23, 5절 상태머신, 6절 화면, 7절 대조표·위협, 8절 P3C-1~24·변이 V1~V19·바뀌는 기존 시험·불안정 위험, 9절 실측 1~15, 10절 Task 여덟
- 승인 전 해석 R-1~R-25, 13절 「최종 보고 항목」
- 결정 문서 `docs/decisions.md` 「Phase 3 커머스 — 기획 결정」(CQ3·CQ6·CQ9·CQ13·CQ14·CQ15·CQ17·CQ18·CQ19), 「Phase 3-B 구현 결과」
- 원문(읽기만): `ondolith/docs/12-*` P-405·P-411, `13-*` A-201, `14-*` 5절, `15-*` 2.2·5.3-1·7절, `19-screen-io.md` P-406·A-207·A-201·A-502·A-512, `30-data-model.md` 「Phase 3 — 커머스」, `50-*`, `internal/commerce/amount.go`·`orderno.go`·`order.go`
- Task 에이전트는 실행 세션이 준 지침 파일과 ledger 를 먼저 읽는다.

**메모리 측정은 Phase 3 끝에 한 번 한다**(개요 6절). 이 계획에 측정 Task 는 없다.

## Global Constraints

이어받는 것(3-B 계획 Global Constraints 를 줄였다)
- 저장소는 PUBLIC 이다. 시험 값은 누가 봐도 시험 값이다.
  - 주소는 소문자 `*@ondolith.test`, 비밀번호는 `AuthFixture.PASSWORD` 다. 전화는 `010-0000-0000` 꼴, 주소는 「시험시 시험로 1」, 받는 분은 「시험 손님」이다.
  - 슬러그는 `p3c-…`, 상품 이름은 「시험 상품」, 약관 종류는 「시험 약관」 꼴이다. 비회원 키는 앱이 만든 값만 쓰고 출력·로그에 싣지 않는다.
- TDD 로 한다. Red 를 눈으로 본 뒤 구현한다. 단언 완화·skip 은 금지다. 바뀌는 기존 시험은 해석 1 의 표에 있는 것뿐이다. **표 밖의 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.**
- **시험 이름은 글자로 시작한다**(`P3C_…`·한글).
- 시험 범위
  - Task 는 자기 Step 이 적은 클래스·파일만 돌린다.
  - **경로를 더하거나 응답 코드를 바꾸는 백엔드 Task(1~6)는 그 커밋 안에서 `OpenApiFileTest` 를 고쳐 돌리고 `cd src/front && npm run gen:api` 로 `schema.d.ts` 를 다시 만든다**(스펙 10절).
  - 묶음 A1 끝(Task 3 Step 7)에서 A1 범위 클래스를 한 번 돈다. 백엔드 전체는 Task 6 끝에서 한 번 돈다. 프런트·E2E 전체는 Task 8 에서 한 번 돈다.
  - **변이는 금액·재고·상태 전이·IDOR·권한·트리거·한도에만 건다**(스펙 8.2, 이 계획 「변이 번호 표」 — 21행). 문구·화면 게이트(막는 것은 서버)에는 걸지 않는다. 처음부터 Green 인 보안 시험은 그 변이로 Red 를 한 번 본다.
  - **변이 원복에 `git checkout <파일>`·`git restore` 를 쓰지 않는다.** 변이 전 사본을 스크래치에 두고 되돌린 뒤 `cmp`·`git diff --stat` 로 본다.
- 무거운 작업(빌드·Testcontainers·브라우저)은 한 번에 하나만, `nice -n 19` 로 돌린다.
- 시험 명령
  - 백엔드: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test -Dtest='<클래스,…>'`
  - 프런트: `cd src/front && nice -n 19 npx vitest run <경로…>`, 그다음 `npm run typecheck`
  - 셸: `bash tests/html-sinks.test.sh`
  - **E2E 는 jar 를 먼저 빌드한다**: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B -DskipTests package` 뒤 `cd src/front && nice -n 19 npx playwright test <spec>`
- 시험 postgres 는 `TestPostgres`(127.0.0.1)다. 시험 HTTP 는 `127.0.0.1` 로 보낸다.
- **시험 소스의 `dev.ondolithj.commerce` 아래에는 `@Component`·`@RestController`·`@Configuration` 을 두지 않는다**(shop 컨텍스트의 스캔이 시험 클래스패스까지 닿는다).
- 오류는 Problem Details 다. 422 칸 오류는 `errors{칸: 문구}`(평평한 맵)이고 `detail` 은 `FieldErrors` 상수다. 403·404·409 와 「살 수 없는 줄」·「20억」 422 는 `Refused(status, 상수 또는 DB 값으로 만든 문구)` 의 `detail` 이다 — 요청 값을 문구에 섞지 않는다. **JSON 은 snake_case 다.**
- 처리기는 `@Transactional` 을 달지 않는다. 쓰기는 `TransactionTemplate` 안에서 한다.
- **돈**: 셈은 `long` 과 `Math.multiplyExact`·`addExact` 다. SQL 에서 `integer` 끼리 더하지 않는다(`::bigint`). commerce 소스에 `double`·`float` 낱말이 없다(P3C-3).
- **주문 생성의 개인정보**: 이메일·전화·주소를 앱 로그·작업 로그·오류 응답·422 문구에 싣지 않는다. 주문 생성은 작업 로그를 남기지 않는다(C-8).
- Spring·Jackson·PostgreSQL 의 동작이 추정과 다르면(스펙 9절) context7(모자라면 공식 문서)로 확인하고 결과를 ledger 에 적는다. 기억으로 쓰지 않는다. 사용자 확인 전 항목(스펙 13절 최종 보고 항목)에 닿으면 멈춰 보고한다.
- 작업 파일(빌드 출력·grep 결과·변이 사본·임시 시험)은 저장소 밖 스크래치에 두거나 끝나면 지운다.
- 커밋
  - 메시지는 Task 마다 적힌 `주문 N: …`(한국어)다. 커밋 전에 `bash scripts/check-public.sh <바뀐 파일>` 이 exit 0 이어야 한다. push 하지 않는다.
  - 트레일러는 실행 세션 지시가 우선한다.
  - Task 마다 커밋하고 ledger 에 한 줄을 남긴다: `Task N: complete (commit <hash>) — <돌린 클래스·통과 수>, 변이 <Red 수>/<건 수>, 실측 <있으면 한 줄>, Ruling <있으면 한 줄>`.
  - Task 보고는 15줄 이내다: 커밋 해시, 돌린 시험과 통과 수, 변이 결과 한 줄씩, 주 세션이 정할 것.

3-C 에서 정한 것
- 경로. 응답 코드 집합은 OpenAPI 애너테이션에 그대로 적는다.

  | 메서드·경로 | 처리기 | 권한 | 성공 | 오류(OpenAPI 응답 코드 집합) | Task |
  |---|---|---|---|---|---|
  | `GET /api/shop/terms/{id}` | `TermsController.view` | `@PublicApi` | 200 `TermsView` | 200·404 | 2 |
  | `GET /api/admin/shop/terms` | `TermsController.list` | `SETTINGS_UPDATE` | 200 `TermsItem[]` | 200·401·403·429 | 2 |
  | `POST /api/admin/shop/terms` | `TermsController.create` | `SETTINGS_UPDATE` | 201 `TermsCreated` | 201·400·401·403·409·422·429 | 2 |
  | `GET /api/admin/shop/policy` | `PolicyController.view` | `SETTINGS_UPDATE` | 200 `PolicyView` | 200·401·403·429 | 2 |
  | `POST /api/admin/shop/policy` | `PolicyController.save` | `SETTINGS_UPDATE` | 204 | 204·400·401·403·422·429 | 2 |
  | `GET /api/shop/checkout` | `CheckoutController.view` | `@PublicApi` | 200 `CheckoutView` | 200 | 3 |
  | `POST /api/shop/orders` | `CheckoutController.create` | `@PublicApi` | 201 `OrderCreated` | 201·400·403·409·422(Task 4), +429(Task 5) | 4·5 |
  | `POST /api/admin/shop/products/{id}/delete`(기존) | 그대로 | 그대로 | 그대로 | +409 | 1 |
  | `POST /api/admin/site-type`(기존) | 그대로 | 그대로 | 그대로 | +409 | 6 |

  - `OpenApiFileTest`(:71) 경로 목록(문자열 순)의 자리: `/api/admin/shop/policy` 는 `/api/admin/shop/images/{id}/thumb` 뒤·`/api/admin/shop/products` 앞. `/api/admin/shop/terms` 는 `/api/admin/shop/products/{id}/variants` 뒤·`/api/admin/site-type` 앞. `/api/shop/checkout` 은 `/api/shop/categories` 뒤·`/api/shop/images/{id}` 앞. `/api/shop/orders` 는 `/api/shop/images/{id}/thumb` 뒤·`/api/shop/products` 앞. `/api/shop/terms/{id}` 는 `/api/shop/products/{slug}` 뒤·`/api/site` 앞.
- 레코드(OpenAPI 스키마 이름 = 레코드 이름 — 기존 이름과 겹치지 않는다. 기존 `Created` 가 있어 `TermsCreated`·`OrderCreated` 다)
  - `TermsController.TermsView(UUID id, String kind, String version, String body, Instant effectiveAt, boolean isRequired)`
  - `TermsController.TermsItem(UUID id, String kind, String version, String body, Instant effectiveAt, boolean isRequired, boolean inForce, Instant retiredAt)`
  - `TermsController.TermsInput(String kind, String version, String body, Instant effectiveAt, Boolean isRequired)`, `TermsCreated(UUID id)`
  - `TermsController.TermsChoice(UUID id, String kind, String version, boolean isRequired)` — 시행 중 한 행(주문서가 싣는다)
  - `PolicyController.PolicyView(long shippingFlatFee, long shippingFreeThreshold)`, `PolicyInput(@Schema(implementation = Integer.class) BigDecimal shippingFlatFee, @Schema(implementation = Integer.class) BigDecimal shippingFreeThreshold)`
  - `CartLines.CartLine` — `CartController.CartLine` 을 칸 그대로 옮긴다(스키마 이름 `CartLine` 그대로)
  - `CheckoutController.CheckoutView(List<CartLines.CartLine> items, long subtotalAmount, long shippingFee, long totalAmount, boolean overLimit, List<TermsController.TermsChoice> terms)`
  - `CheckoutController.OrderInput(String ordererEmail, String ordererPhone, String receiverName, String receiverPhone, String postcode, String address1, String address2, String deliveryMemo, List<UUID> agreedTerms)` — 받을 칸 아홉뿐이다
  - `CheckoutController.OrderCreated(UUID id, String orderNo, long subtotalAmount, long discountAmount, long shippingFee, long totalAmount)`
- 고정 문구(서버)
  - 주문 생성
    - 409: `EMPTY` 「장바구니가 비었습니다」, `TERMS_CHANGED` 「약관이 바뀌었습니다. 다시 확인해 주세요」, `CLOSED` 「쇼핑몰이 닫혀 주문할 수 없습니다」
    - 403: `UNVERIFIED` 「이메일을 확인한 뒤 주문할 수 있습니다」(스펙 C-11 의 글자 — `Unverified.MESSAGE` 와 다르다)
    - 422 `detail`: `OVER_LIMIT` 「한 번에 주문할 수 있는 금액(20억 원)을 넘습니다. 수량을 줄이세요」(3-B `CartPage` 와 같은 글자). 살 수 없는 줄은 `"구매할 수 없는 상품이 있습니다: " + 앞 셋 ", " 로 잇기 + (넷째부터 n 개면 " 외 n개")`. 한 줄은 `「<이름>」(<라벨>) <상태>` 이고, 옵션 없는 줄은 `(<라벨>)` 을 뺀다. 상태는 「판매하지 않음」·「품절」·「재고 N개」다. `STOCK_RACE` 「재고가 부족한 상품이 있습니다. 장바구니를 다시 확인해 주세요」(23514 갈래)
    - 422 칸(`errors.*`): 이름·주소는 `SiteName.error` 문구(「필수입니다」·「쓸 수 없는 문자가 있습니다」·「N자 이하」), 선택 칸은 `SiteName.optionalError`. 전화 「숫자와 - 만 쓸 수 있습니다(숫자 8~15개)」, 우편번호 「숫자 5자리로 입력하세요」, 비회원 이메일은 `EmailCheck.error` 문구, `agreed_terms` 는 「필수 약관에 동의해 주세요」·「약관은 50개까지 보낼 수 있습니다」
    - 500: `IllegalStateException("주문을 만들지 못했습니다")`, ERROR 한 줄 `주문을 만들지 못했습니다: SQLState={} 제약={}`
  - 약관: 409 「같은 버전이 이미 있습니다」(`terms_kind_version_key`)·「같은 종류에 시행 시각이 같은 버전이 있습니다」(`terms_kind_effective_key`), 422 `errors.effective_at` 「시행 시각은 지금 이후여야 합니다」, `errors.is_required` 「필수입니다」, 본문은 「필수입니다」·「20,000자 이하」·「쓸 수 없는 문자가 있습니다」, 404 `NOT_FOUND` 「찾을 수 없습니다」(`ApiErrors` 의 경로 형식 불량 404 와 같은 글자)
  - 정책: 422 `errors.shipping_flat_fee`·`errors.shipping_free_threshold` 는 `Money.priceError(v, 0, MAX_AMOUNT)` 문구. 깨진 값 `IllegalStateException("배송 설정 값이 올바르지 않습니다: " + key)`
  - 상품 지우기 409 `ProductsController.ORDERED` 「주문된 상품은 지울 수 없습니다. 숨기세요」
  - 전환 409 「완결되지 않은 주문이 N건 있습니다. 완결된 뒤 다시 시도하세요」, 기록 `SETTINGS_DENIED` 요약 `site.type open_orders=N`
- 상수·설정
  - `CheckoutController.MAX_TERMS = 50`, `ORDER_NO_ALPHABET = "34679ACDEFGHJKMNPQRTUVWXY"`(주문번호 `yyyyMMdd-` + 10자, 날짜는 `LocalDate.now()` — JVM 기본 시간대)
  - `TermsController.IN_FORCE = "SELECT DISTINCT ON (kind) id, kind, version, is_required FROM terms WHERE effective_at <= clock_timestamp() AND retired_at IS NULL ORDER BY kind, effective_at DESC"`
  - `CheckoutController.SHOP_OPEN = "SELECT value FROM settings WHERE key = 'site.type' FOR SHARE"` — commerce 의 유일한 `site.type`
  - 설정 `ondolithj.rate-limit.order-guest-ip`(기본 10, 키 `order|<ip>`), `ondolithj.rate-limit.order-member`(기본 10, 키 `order|u:<user_id>`). 제한기는 `CheckoutController` 의 전용 인스턴스 하나(분 창, 키 상한 10,000)
  - 설정 키 `shipping.flat_fee`·`shipping.free_threshold`(행 없으면 0)
  - `SiteTypeController.TERMINAL = List.of("payment_failed", "confirmed", "cancelled", "refunded")`, 세기 `SELECT count(*) FROM orders WHERE status <> ALL(?::text[])`
- 3-C 가 **하지 않는 것**: 스펙 0.3 그대로다 — 결제·PG·만료·재고 복원, 주문 조회(P-501~504·A-504~506·A-510), 취소·환불·반품·교환, 쿠폰, 판매 중지 조합 지우기, 상태 표시 문구, 약관 고치기·폐기 API·화면, 메모리 측정.

## 스펙 해석(스펙이 침묵하거나 코드와 갈리는 곳 — 「Ruling 후보」는 사용자 확인 전)

1. **바뀌는 기존 시험**(스펙 8.3 — 단언 완화가 아니다). 결정 문서 「바뀐 기존 시험」에 옮긴다.

   | 시험 | 자리(확인) | 바꿈 | Task |
   |---|---|---|---|
   | `MigrationTest` | :77 판 목록, :274 마지막 판 | `"23"` 을 더함, `"23"`. 새 시험 「V23_…」(:783 V22 시험 뒤). 권한 수는 그대로 | 1 |
   | `admin/SystemApiTest` | :61 판 목록 | `"23"` 을 더함 | 1 |
   | `OpenApiFileTest` | :71 경로 목록, 응답 코드 | 경로 일곱(Task 2·3·4), 새 스키마, 409 둘(Task 1·6), 429(Task 5) | 1~6 |
   | `commerce/GatingTest` | :182-188 「P3A1_3_commerce_소스에는_유형_검사가_없다」 | **좁힌다**(해석 8) — 이름도 「P3A1_3_commerce_소스의_유형_글자는_주문_생성의_FOR_SHARE_한_문장뿐이다」로. 새 시험 하나(cms 404 다섯) | 2·4 |
   | `auth/ReauthTargetsTest` | :49 `NOT_TARGETS` | `"POST /api/admin/shop/terms"`·`"POST /api/admin/shop/policy"` | 2 |
   | `commerce/MoneyTest` | — | 새 시험(P3C-3) | 1·4 |
   | `commerce/catalog/ProductsApiTest` | — | 새 시험 하나(P3C-16 409) | 1 |
   | `auth/AuthFixture` | :57-59 기본 인자 | `--ondolithj.rate-limit.order-guest-ip=100000`·`--ondolithj.rate-limit.order-member=100000` 두 줄 | 5 |
   | `auth/RateLimiterTest` | :104 `new RateLimitProperties(…)` | 끝에 인자 둘(`10, 10`). 단언 그대로 | 5 |
   | `auth/RateLimitTest` | — | 새 시험 넷(P3C-13) | 5 |
   | `admin/SiteTypeApiTest` | :165-166 직접 생성 | 새 시험(P3C-15 전환 쪽·P3C-2 종료 목록). 생성자 인자 `TransactionTemplate` 하나를 더한다(컴파일만). 기존 단언 무수정 | 6 |
   | 프런트 `CartPage.test.tsx`·`App.test.tsx` | — | 새 시험만(「주문하기」 조건 셋·라우트 둘) | 7 |
| 프런트 `shared/api/useSave.tsx`·`useSave.test.tsx` | :29 `DETAILED`, :96-100 422 갈래 | 422 에 `errors` 가 없으면 `detail` 알림(자리 가정 정정). 새 시험 하나, 기존 단언 무수정 | 7 |
   | 프런트 `OplogPage.test.tsx`·`AdminLayout.test.tsx` | :116 「상품_동작_일곱의_이름표」 꼴, :199 꼴 | 새 시험만(이름표 하나·메뉴 둘) | 8 |
   | `e2e/shop-storefront.spec.ts` | :97 cms 돌기 | 돌 경로에 `/checkout`·`/shop/terms/x` | 8 |

   - 그대로 지나야 하는 것: `CartApiTest`·`CartMergeTest`(줄 읽기를 옮겨도 — 해석 2), `LoginTest`, `MeTest`·`RolesApiTest`·`LauncherTest`(권한 수 그대로), `GuardCheckTest`, `CategoriesApiTest`·`VariantsApiTest`·`ProductImagesApiTest`(`TRUNCATE … CASCADE` 정리 — 스펙 9절 4), `SettingsPage.test.tsx`(Task 8 Step 1 이 409 를 보이는지만 본다).
2. **줄 읽기 하나**(스펙 C-1, 2.1·2.2 5·6) — 새 `commerce/cart/CartLines.java`(public final class). `CartController` 에서 옮기고 동작은 판단 하나만 더한다.
   - 옮기는 것: `LINES`(:80-85) — SELECT 칸에 `v.sku` 를 더한다, `OPTION_VALUES`(:76), `record Owner(String column, Object key)`(:106)와 `owner(Actor, HttpServletRequest)`(:127-138) — 둘 다 `public`, `CartLine`(:88-90) — `public record` 로.
   - `public record Line(UUID id, UUID variantId, UUID productId, String productName, String productSlug, UUID imageId, Map<String, String> optionValues, String optionLabel, String sku, int quantity, int stock, long unitPrice, String status)` 과 `public CartLine view()` — `unavailable` 이면 slug·사진·단가·재고·소계가 null, `short` 면 소계만 null, `ok` 면 `multiplyExact(unitPrice, quantity)`(3-B :196-212 그대로).
   - `public static List<Line> read(JdbcClient jdbc, JsonMapper json, String column, Object key)` — `column` 은 상수 셋 `"user_id"`·`"guest_key"`·`"id"` 가운데 하나다(입력을 잇지 않는다). 질의 둘(줄·라벨 옵션 — 3-B :171-194 그대로). 차례 `ci.created_at, ci.id`.
   - `static String status(boolean visible, long unitPrice, int stock, int quantity)` — `!visible` 또는 `Money.unitPriceError(unitPrice, 0)` 이 있으면 `"unavailable"`, `stock < quantity` 면 `"short"`, 아니면 `"ok"`. **불변식 검사가 이 단계에서 더해진 판단이다**(스펙 C-1, M-5).
   - `CartController.view` 는 `CartLines.read(…)` 의 `Line::view` 와 `ok` 줄 합(`addExact`)으로 `CartView` 를 만든다. `quantity`·`remove`·`clear`·`add` 는 `CartLines.owner`·`Owner` 를 쓴다. `CartController.CART_KEY` 는 그대로다(`CartMerge` 가 쓴다).
3. **주문 생성 문장**(스펙 2.2 — `CheckoutController` 의 `private static final String` 상수, 글자 그대로)
   - `LOCK_CART` 는 `"SELECT id FROM carts WHERE " + owner.column() + " = ? FOR UPDATE"` 다(Owner 의 상수 칸).
   - `SHOP_OPEN`(위 상수). 값이 `shop` 이 아니거나 행이 없으면 409 `CLOSED`.
   - `LOCK_PRODUCTS = "SELECT p.id FROM products p WHERE p.id IN (SELECT v.product_id FROM cart_items ci JOIN product_variants v ON v.id = ci.variant_id WHERE ci.cart_id = ?) ORDER BY p.id FOR KEY SHARE"`
   - `LOCK_VARIANTS = "SELECT v.id FROM product_variants v WHERE v.id IN (SELECT variant_id FROM cart_items WHERE cart_id = ?) ORDER BY v.id FOR NO KEY UPDATE"`
   - 줄: `CartLines.read(jdbc, json, "id", cartId)` — 잠금 뒤 새 문장.
   - `INSERT_ORDER` — 스펙 2.2 8 의 칸 열다섯, `RETURNING id`. `status` 는 `OrderStatus.PAYMENT_PENDING.code()` 를 바인드한다.
   - `INSERT_ITEMS = "INSERT INTO order_items (order_id, product_id, variant_id, product_name, option_label, sku, unit_price, quantity, discount_amount) SELECT ?, * FROM unnest(?::uuid[], ?::uuid[], ?::text[], ?::text[], ?::text[], ?::int[], ?::int[], ?::int[])"`. `option_label` 은 `optionValues` 가 비면 `""`, 아니면 `optionLabel`(해석 「자리 가정 정정」 1). `discount_amount` 는 `Money.apportion(줄 금액들, 0)`.
   - `INSERT_AGREEMENTS = "INSERT INTO order_agreements (order_id, terms_id) SELECT ?, unnest(?::uuid[])"` — 제출 집합(Java 에서 중복을 뺀 `LinkedHashSet`). 비었으면 문장을 건너뛴다.
   - `TAKE_STOCK = "UPDATE product_variants v SET stock = v.stock - d.q FROM unnest(?::uuid[], ?::int[]) AS d(id, q) WHERE v.id = d.id"`
   - `CLEAR_BOUGHT = "DELETE FROM cart_items WHERE id = ANY(?::uuid[])"`
   - 배열 바인딩 꼴과 SKU NULL 원소는 Task 1 실측 13 의 결과를 따른다.
4. **칸 검사**(스펙 C-10) — `private Clean clean(OrderInput in, Actor actor)`(인스턴스 — `EmailCheck` 빈). `record Clean(String ordererEmail, String ordererPhone, String receiverName, String receiverPhone, String postcode, String address1, String address2, String deliveryMemo, List<UUID> agreedTerms)`.
   - 글자 칸은 `Options.nfc`(해석 「자리 가정 정정」 3)를 지난 값으로 판정·저장한다. 이름 100·주소 200 은 `SiteName.error`, 상세 주소·요청사항 200 은 `SiteName.optionalError` 와 `SiteName.optional`.
   - 전화: `^[0-9-]{1,20}$` 이고 숫자 8~15개 → 저장은 숫자만(`replace("-", "")`). 우편번호 `^[0-9]{5}$`(앞자리 0 이 남는다).
   - 비회원 이메일: `emailCheck.error(raw)` → `EmailCheck.normalize`. 회원은 본문 값을 무시하고 `actor.email()`.
   - `agreed_terms`: null 이면 빈 목록, 50개 넘으면 422. 칸 오류는 한 번에 모아 `FieldErrors` 하나로 던진다.
5. **한도·세션·정화**(스펙 C-13·C-15·C-16, 2.2 0·13)
   - 처리 차례: `clean` → `CartLines.owner` 가 null 이면 409 `EMPTY`(질의·셈 없음) → 회원이면 `Unverified.blocks(jdbc, actor.id())` 면 403 `UNVERIFIED` → 한도(비회원 `"order|" + ClientIp.of(request)`·`limits.orderGuestIp()`, 회원 `"order|u:" + actor.id()`·`limits.orderMember()`) → 트랜잭션.
   - 제한기는 `CheckoutController` 의 필드 하나(`final RateLimiter limiter = new RateLimiter(Clock.systemUTC(), Duration.ofMinutes(1), 10_000)` — `CartController` 꼴)다. 「담기와 다른 인스턴스」(C-15)는 이 구조가 지킨다. 시험(P3C-13)은 담기 한도와 주문 한도가 섞이지 않음을 본다.
   - 클래스 주석에 `ponytail:` 한 줄 — 「비회원 IP 는 ClientIp 한 곳이고 프록시 뒤에서는 사이트 전체가 한 버킷이다(D86 1.12, R-6) — Phase 4 배포 전에 믿을 프록시를 정한다」.
   - 트랜잭션을 `try` 로 감싼다. `DataIntegrityViolationException` 이 23514 `product_variants_stock_check` 면 422 `STOCK_RACE`(Task 4). 그 밖의 `DataAccessException` 은 `log.error("주문을 만들지 못했습니다: SQLState={} 제약={}", state, constraint)` 뒤 `throw new IllegalStateException("주문을 만들지 못했습니다")`(원인을 싣지 않는다 — Task 5). SQLState·제약 이름은 `PSQLException.getServerErrorMessage()` 에서 읽는다.
   - 커밋 뒤 `actor == null` 이면 `request.changeSessionId()`(Task 5). 응답 201 은 `ResponseEntity.created(URI.create("/api/shop/orders/" + id))` 가 아니라 `status(201).body(…)` 다 — 조회 경로는 3-F 다.
6. **약관**(스펙 C-20, 2.6)
   - `static List<TermsChoice> inForce(JdbcClient jdbc)` — `IN_FORCE` 한 문장. 주문서·주문 생성·목록의 `in_force` 가 쓴다.
   - 추가: 종류·버전은 `Options.nfc` 뒤 `SiteName.error(…, 50)`·`(…, 20)`. 본문은 앞뒤를 떼지 않는다. 빈 값·20,000 코드 포인트 초과·`\t`·`\n`·`\r` 밖 `\p{Cc}` 를 422 로 본다. `is_required` null 은 422.
   - `INSERT INTO terms (kind, version, body, effective_at, is_required) VALUES (?, ?, ?, COALESCE(?::timestamptz, now()), ?) RETURNING id` 자동 커밋 한 문장. `DataIntegrityViolationException` 을 제약 이름으로 가른다(`ProductsController.violates` :195 와 같은 세 줄 몸을 둔다 — 다른 패키지라 못 부른다). 성공 뒤 `operationLog.record(actor, TERMS_CREATE, id.toString(), kind + " " + version, ip)`.
   - 목록: `SELECT … FROM terms ORDER BY kind, effective_at DESC` 와 `inForce` 의 id 집합으로 `in_force`. P-411: `WHERE id = ? AND effective_at <= clock_timestamp()` — 폐기된 행도 200.
7. **정책**(스펙 C-19, 2.6)
   - `record Shipping(long flatFee, long freeThreshold)`, `static Shipping shipping(JdbcClient jdbc)` — `SELECT key, value FROM settings WHERE key IN ('shipping.flat_fee', 'shipping.free_threshold')` 하나. 없는 키는 0. `Long.parseLong` 실패나 `0~MAX_AMOUNT` 밖이면 `IllegalStateException`. GET·주문서·주문 생성이 쓴다.
   - 저장: 트랜잭션 안에서 키 둘을 `SettingsController.UPSERT`(:49-54) 와 같은 글자로 UPSERT 한다(다른 패키지의 package-private 상수라 글자를 둔다). 바뀐 키만 모아 `"shipping.flat_fee=3000,shipping.free_threshold=50000"` 꼴로 `operationLog.recordInTx(actor, SETTINGS_UPDATE, null, summary, ip)`. 바뀐 것이 없으면 기록하지 않는다.
8. **`GatingTest` 좁히기**(스펙 C-21·R-16·P3C-22) — commerce 소스 전체에서 `site.type` 의 등장 수를 센다(`Pattern.quote("site.type")` 의 `matcher().results().count()` 합). 단언: 합이 1, 그 파일 이름이 `CheckoutController.java`, 그 파일의 본문이 글자 `"SELECT value FROM settings WHERE key = 'site.type' FOR SHARE"` 를 품는다(시험은 글자를 직접 쓴다 — `SHOP_OPEN` 은 다른 패키지의 private 상수다). `SiteMode` 등장은 0.
9. **전환**(스펙 C-21, 2.5) — `SiteTypeController.change` 의 `:85-87`(UPSERT 와 기록)을 `TransactionTemplate` 으로 감싼다. 차례: `SELECT value FROM settings WHERE key = 'site.type' FOR UPDATE` → `cms` 면 세기 → 0 이 아니면 `Refused(409)` 를 던져 되돌린다 → UPSERT. 409 는 트랜잭션 밖에서 `operationLog.record(actor, SETTINGS_DENIED, null, "site.type open_orders=" + n, ip)` 를 남긴 뒤 던진다. 기존 기록·204·202 는 그대로다. `SiteTypeController` 생성자에 `TransactionTemplate` 을 더한다 — `SiteTypeApiTest.java:165-166` 의 직접 생성도 인자 하나를 더한다(컴파일만, 단언 그대로 — 해석 1 표).
10. **상품 지우기 409**(스펙 C-4) — `ProductsController.delete`(:384-401)의 `tx.execute(…)` 를 `try` 로 감싼다. `DataIntegrityViolationException` 의 SQLState 가 23001·23503 이고 제약 이름이 `order_items_product_fkey`·`order_items_variant_fkey` 가운데 하나면 409 `ORDERED`(`CategoriesController.java:234-237` 꼴). 실제 먼저 오는 제약은 Task 1 실측 2 가 적는다.
11. **프런트 경로**(스펙 6.1)
    - `App.tsx` 의 `/cart` 줄(:101) 뒤·`/:slug`(:102) 앞에 `/checkout` → `<ShopRoute screen="checkout" />`, `/shop/terms/:id` → `<ShopRoute screen="terms" />`.
    - `features/storefront/index.tsx` 의 `SCREENS` 에 `checkout: CheckoutPage, terms: TermsView`.
    - `AdminLayout.tsx:36` 경로 형에 `"shop/terms" | "shop/policy"`, `:58` 뒤에 행 둘 `{ path: "shop/terms", name: "약관", perm: "settings.update", menu: true, shop: true, element: <ShopScreen screen="terms" /> }`·`{ path: "shop/policy", name: "커머스 정책", … screen="policy" }`. `features/admin/shop/index.tsx` 의 `SCREENS` 에 `terms: TermsPage, policy: PolicyPage`.
    - 쿼리 키: `["shop", "checkout"]`, `["shop", "terms", id]`, `["shop", "admin", "terms"]`, `["shop", "admin", "policy"]`. 201 뒤 `["shop", "cart"]`·`["shop", "checkout"]` 를 무효로 한다.
12. **E2E**(스펙 P3C-23) — shop 전환·상품·회원 만들기는 `shop-storefront.spec.ts` 꼴(3-B 해석 13) 그대로. 약관·배송비는 `adminPost(page, "/api/admin/shop/terms", 201, {…})`·`adminPost(page, "/api/admin/shop/policy", 204, {…})`. 「본문 보기」 새 창은 `ctx.waitForEvent("page")`. SQL 확인은 `stack` 의 DB 도우미(`boards.spec.ts:97` 꼴).
13. **Ruling 후보**(스펙이 침묵 — 결정 문서에 옮긴다)
    1. `errors.agreed_terms` 문구 둘(「필수 약관에 동의해 주세요」·「약관은 50개까지 보낼 수 있습니다」), 전화·우편번호 문구(위 고정 문구).
    2. 23514 갈래의 문구 `STOCK_RACE` — 어느 줄인지 모르므로 줄 이름을 싣지 않는다.
    3. 주문서 화면의 칸 판정은 서버와 같은 정규식으로 보내기 전에 본다(Review Focus 2·3). 서버가 다시 본다.
    4. 약관 목록 응답에 `retired_at` 을 싣고 관리 화면은 「폐기」 글자만 보인다(폐기 단추 없음 — R-11).

## 스펙의 자리 가정 정정(코드에서 확인)

| 가정 | 실제 | 이 계획 |
|---|---|---|
| 스펙 R-20 「`option_label` 은 장바구니와 같은 `Options.label`, 옵션 없으면 빈 글자」 | `Options.label` 은 빈 옵션에 「옵션 없음」을 돌려준다(`Options.java:122-124`) | 주문의 `option_label` 은 `optionValues` 가 비면 `""`, 아니면 `Options.label` 값. 장바구니·주문서 화면의 「옵션 없음」은 그대로 |
| 스펙 C-11 403 「이메일을 확인한 뒤 주문할 수 있습니다」 | `Unverified.MESSAGE` 는 「이메일을 확인한 뒤 쓸 수 있습니다」(`Unverified.java:12`) | 판정은 `Unverified.blocks`, 문구는 스펙 글자(`CheckoutController.UNVERIFIED`) |
| 스펙 C-10 「글자 칸은 앞뒤를 떼고 NFC」·C-20 종류·버전 | 같은 일을 하는 `Options.nfc` 가 `private`(`Options.java:130-132`) | `public static` 으로 바꿔 둘 다 쓴다(Task 2) |
| 스펙 C-10 「`EmailCheck.error`」 | 정적 함수가 아니라 빈의 인스턴스 함수(`EmailCheck.java:32`) | `CheckoutController` 생성자에 `EmailCheck` 를 받는다 |
| 스펙 3절 `items:[CartLine]` | `CartLine` 은 package-private 클래스의 package-private 레코드(`CartController.java:87`) — `commerce.order` 가 못 쓴다 | `CartLines.CartLine`(public)으로 옮긴다. 스키마 이름은 그대로(해석 2) |
| 스펙 9절 12 「`SiteTypeCard`」 | `SiteTypeCard` 는 코어 관리 화면 `features/admin/SettingsPage.tsx` 에 있다(관리 `shop` chunk 밖) | Task 8 Step 1 이 409 알림을 본다. 갈래가 필요하면 그 파일을 고친다(해석 1 표에 더한다) |
| 스펙 C-19 정책 저장 「키 둘 UPSERT(바뀐 키만 `RETURNING`)」 | 그 문장 상수 `SettingsController.UPSERT` 는 `admin` 패키지의 package-private | `PolicyController` 에 같은 글자를 둔다(해석 7) |
| 스펙 6.3 「409·422 문구: 서버 `detail` 을 알림으로」 | `useSave` 는 422 를 모두 칸 오류로 본다(`useSave.tsx:96-100` — `setFieldErrors(problem?.errors ?? {})`). `errors` 없는 422(살 수 없는 줄·20억·`STOCK_RACE`)는 아무것도 보이지 않는다. 지금 422 는 모두 `FieldErrors` 라 `errors` 가 있다 | `useSave` 에서 422 에 `errors` 가 없으면 `fail` 로 보내고 `DETAILED`(:29)에 422 를 더한다(Task 7). 칸 오류 422 의 동작은 그대로 |
| 스펙 C-21 「종료 목록은 코어 상수 하나」 | 코어는 commerce 를 import 하지 못한다(`GatingTest.java:189-197`) | `SiteTypeController.TERMINAL`. 대조 시험은 `SiteTypeApiTest`(시험 코드는 import 가능)에 둔다(Task 6) |

## Review Focus

완료 기준 시험이 직접 다루지 않지만, 사람이 쓰다가 부딪힐 입력이다. 각 시험은 소유 Task 에 넣었다.

1. **주문서를 열어 둔 사이 관리자가 기본가를 바꾸고, 손님이 「주문하기」를 누른다.** 주문은 새 값으로 만들어지고, 접수 패널은 응답의 금액을 보인다 — 주문서에서 본 금액이 아니다(R-5).
   - → Task 4 `OrderApiTest` 「주문서를_읽은_뒤_기본가가_바뀌면_주문은_새_값이다」, Task 7 `CheckoutPage.test` 「접수_패널은_응답의_금액을_보인다」
2. **전화번호를 공백·괄호·국가번호로 친다**(`010 1234 5678`·`(02)123-4567`·`+82-10-…`). 보내기 전에 칸 오류가 보이고 폼 값이 남는다. 서버도 같은 판정으로 422 다.
   - → Task 7 `CheckoutPage.test` 「전화_칸은_숫자와_하이픈만이고_보내지_않는다」(서버 쪽은 P3C-11)
3. **우편번호가 0 으로 시작한다**(`01234`). 숫자로 바뀌어 `1234` 가 되지 않는다.
   - → Task 4 `OrderApiTest` 「우편번호의_앞자리_0_이_남는다」, Task 7 `CheckoutPage.test` 「우편번호_칸은_글자_칸이고_01234_를_그대로_보낸다」
4. **시행 중 약관이 하나도 없다.** 주문서에 「약관 동의」 묶음이 없고, 주문은 된다.
   - → Task 7 `CheckoutPage.test` 「약관이_없으면_동의_묶음이_없고_보낸다」(서버 쪽은 P3C-10)
5. **접수 패널을 본 뒤 새로고침하거나 뒤로 간다.** 주문서는 빈 장바구니 안내를 보이고 폼이 없다 — 같은 주문을 다시 보낼 길이 없다.
   - → Task 7 `CheckoutPage.test` 「접수_뒤_다시_읽으면_빈_장바구니_안내이고_폼이_없다」

---

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리**
  - `git status` 가 깨끗하다.
  - `git branch --show-current` 는 `feat/phase3c-orders` 다(이 계획 커밋 위). rebase·reset 하지 않는다.
- [ ] **Step 2: 번호·의존성**
  - `ls src/back/src/main/resources/db/migration | sort -V | tail -1` 이 `V22__carts.sql` 이다. 이 PR 이 `V23__orders.sql` 하나를 더한다.
  - `git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 은 PR 끝까지 비어 있어야 한다.
- [ ] **Step 3: 기준값** — 결정 문서의 숫자를 쓴다(`decisions.md:5859-5862`·`:5870-5875`). 다시 재지 않는다.
  - 시험: 셸 355, 백엔드 1,339(97 클래스), 프런트 973(76 파일), E2E 88
  - 묶음 크기: `index` 318.66 kB, `useSave` 2.85 kB, `AdminGate` 97.67 kB, `shop` 25.63 kB, `storefront` 11.53 kB

---

## 백엔드 — 묶음 A1(Task 1~3)

### Task 1: V23·실측·상태머신·금액 함수·주문된 상품 지우기 (스펙 C-2~C-7·C-18·C-19(함수), 4절, 5절, 9절, P3C-1·2(표·CHECK)·3·16(409)·17, 해석 10)

**Files:**
- Create
  - `src/back/src/main/resources/db/migration/V23__orders.sql`(스펙 4절 SQL 그대로)
  - `src/back/src/main/java/dev/ondolithj/commerce/order/OrderStatus.java`(public enum)
  - 시험: `commerce/order/OrderStatusTest.java`
  - 임시(Step 2 뒤 지운다): `src/back/src/test/java/dev/ondolithj/commerce/order/Measure3cTest.java`
- Modify
  - `commerce/Money.java`(함수 둘), `commerce/catalog/ProductsController.java:384-401`(해석 10)
  - 시험: `MigrationTest`, `admin/SystemApiTest`, `commerce/MoneyTest`, `commerce/catalog/ProductsApiTest`, `OpenApiFileTest`
- 생성 파일: `src/front/openapi.json`·`src/front/src/shared/api/schema.d.ts`

**Interfaces:**
- Consumes: `AuthFixture.startShop`·`db()`·`sql`·`awaitLockWaiters`, `ProductsApiTest.product`·`variant`·`imageRow`·`one`, `Money.MAX_AMOUNT`
- Produces
  - V23 의 표·제약 이름(스펙 4절): `orders_order_no_key`·`orders_status_check`·`orders_total_check`·`order_items_product_fkey`·`order_items_variant_fkey`·`terms_kind_version_key`·`terms_kind_effective_key`·`terms_no_backdate` 등, 트리거 `orders_no_delete`·`orders_no_update_cols`·`order_items_no_delete`·`order_items_no_update_cols`·`order_agreements_no_change`·`terms_no_delete`·`terms_no_update_cols`·`terms_retire_once`, 함수 `commerce_refuse_change()`
  - `public enum OrderStatus` — 상수 16개(`PAYMENT_PENDING("payment_pending")` … 스펙 5.1 차례), `public String code()`, `public boolean terminal()`(넷), `public boolean canMove(OrderStatus to)`(스펙 5.2 의 25쌍), `public static boolean move(JdbcClient jdbc, UUID id, OrderStatus from, OrderStatus to)`(스펙 2.4 몸 그대로)
  - `public static List<Long> Money.apportion(List<Long> amounts, long discount)`(스펙 C-18), `public static long Money.shippingFee(long subtotal, long flat, long threshold)`(스펙 C-19 식)
  - `ProductsController.ORDERED`
  - ledger 의 실측 결과(스펙 9절 1~7·9~11·13~15)

- [ ] **Step 1: V23 — 실패하는 시험 → 구현 → Green**
  - `MigrationTest` 「V23_이_주문_표의_제약과_고치기_거부_트리거를_건다」 — 스펙 P3C-1 목록 전부. 시드는 SQL 이다(「V22_…」 :783 꼴 — `Flyway` 로 `clean`·`migrate` 뒤 `rows`·`exec`·`violates` 도우미. 회원 `users` 행, 상품·조합 INSERT, 주문 행은 칸 열다섯을 모두 채운 INSERT). 트리거 단언은 같은 값 `SET`(예: `UPDATE orders SET total_amount = total_amount`) 이 칸마다 실패하고, `UPDATE orders SET status = 'paid', updated_at = now()` 와 `UPDATE terms SET retired_at = now()`(NULL 행)가 지나는 것까지다. `information_schema.columns` 로 네 표의 칼럼 집합이 4절 그대로(`terms.retired_at` 있음, 카드 칸 없음). 판 목록·마지막 판 `"23"`. `admin/SystemApiTest` 판 목록.
  - Red: `-Dtest='MigrationTest,SystemApiTest'` — V23 이 없다. 그다음 V23 을 넣고 같은 명령이 Green. 기존 「V22_…」 등 무수정 통과.
- [ ] **Step 2: 실측(스펙 9절) — 임시 시험 `Measure3cTest`**(`startShop` + `connection-init-sql=SET lock_timeout = '20s'`, 원시 연결 `f.db()` 둘·셋, 각 항목은 시험 메서드 하나. 결과를 단언이 아니라 출력으로 본다)
  1. 잠금 호환: c1 이 상품 행 `FOR KEY SHARE` 를 쥔다. c2 의 `SELECT … FOR NO KEY UPDATE` 는 바로 끝나는가, `FOR UPDATE` 는 기다리는가(`awaitLockWaiters(1)`). c1 이 같은 트랜잭션에서 그 상품·조합의 `order_items` INSERT(FK 검사)를 바로 끝내는가. c1 이 상품 `KEY SHARE` → 조합 `NO KEY UPDATE` 를 쥔 채 c2 가 상품 `DELETE`(CASCADE)를 보내고 c1 이 `order_items` INSERT·커밋하면 c2 는 23001 로 끝나고 40P01 이 없는가.
  2. 주문된 상품 지우기의 SQLState·제약 이름(`order_items_product_fkey`/`_variant_fkey` 어느 쪽이 먼저인가).
  3. 트리거: 자식 없는 주문 DELETE·목록 칸 같은 값 `SET`·동의 UPDATE·약관 본문 UPDATE·`retired_at` 값 → NULL 의 SQLState 와 메시지(P0001 추정). `status` UPDATE·`retired_at` NULL → 값은 지나는가.
  4. 주문·품목·동의 행이 있는 채로 `TRUNCATE products, categories CASCADE` 가 되고(행 트리거를 부르지 않음), `order_items` 가 비는가.
  5. c1 이 `UPDATE settings SET value = 'cms' WHERE key = 'site.type'`(커밋 전), c2 의 `SHOP_OPEN` 이 기다린다 → c1 커밋 → c2 가 `cms` 를 받는가(READ COMMITTED). 거꾸로 c1 이 `FOR SHARE` 를 쥐면 c2 의 `FOR UPDATE` 가 기다리는가.
  6. `orders` INSERT 의 `subtotal 2,000,000,000 + shipping_fee 2,000,000,000` → SQLState·제약 이름(23514 `orders_total_check` 추정). `order_items` 의 `unit_price 2,000,000,000 × quantity 2` → 22003 인가.
  7. `TAKE_STOCK` 문장(해석 3)을 원시 연결로: 재고 3·1 인 조합 둘에 `{2, 1}` → 1·0. 이어서 `{1}` 을 0 인 조합에 → SQLState·제약 이름(23514 `product_variants_stock_check`). JDBC 배열은 `c.createArrayOf("uuid", …)`·`createArrayOf("int4", …)` 로 본다.
  9. Jackson 3: 앱의 `JsonMapper` 빈(`f.ctx.getBean(JsonMapper.class)`)으로 `{"agreed_terms":["x"]}` 를 `record T(List<UUID> agreedTerms)` 로 읽으면 어떤 예외인가(→ 처리기에서 400 추정). `{"amount":1,"status":"paid","agreed_terms":[]}` 는 예외 없이 읽히는가.
  10. `INSERT INTO terms … COALESCE(NULL::timestamptz, now())`(자동 커밋)이 `terms_no_backdate` 를 지나는가. c1 이 `BEGIN; SELECT now()` 뒤 잠금을 기다리는 동안 c2 가 `effective_at = now()` 인 약관을 넣고 커밋하면, c1 의 `effective_at <= now()` 는 그 행을 놓치고 `<= clock_timestamp()` 는 보는가.
  11. 6 의 23514 예외 메시지(`getServerErrorMessage().getDetail()`)에 「Failing row contains」와 행 값(이메일 칸 값)이 드는가.
  13. `INSERT_ITEMS`(해석 3)에 `sku` 배열 원소 하나가 `null` 일 때 그 행의 `sku` 가 NULL 인가(빈 글자가 아니라). `createArrayOf("text", new String[]{"A-1", null})` 꼴.
  14. 1 의 겹침을 **상품 `KEY SHARE` 없이**(c1 은 조합 `NO KEY UPDATE` 만) 만들면 40P01 이 어느 연결에 오는가. 다섯 번 되풀이해 각 회의 희생자를 적는다(추정 — 원시 연결 쪽일 수 있다).
  15. `LOCK_VARIANTS`(해석 3)의 `EXPLAIN` 에서 `LockRows` 가 `Sort` 위에 있는가. c0 이 작은 id 조합을 `FOR UPDATE` 로 쥔 동안 c1 이 `LOCK_VARIANTS` 로 기다리고(`awaitLockWaiters(1)`), c2 의 큰 id `FOR UPDATE NOWAIT` 가 성공하는가. `LOCK_PRODUCTS` 도 같은 꼴로.
  - 결과를 ledger 의 Task 1 줄 아래 「실측」 들여쓴 줄로 적는다(항목 번호·실제 값·추정과 같은가). **추정과 다르면** 그 결정의 처분을 스펙 9절 머리 문장대로 다시 정한다. 사용자 확인 전 항목에 닿으면 멈춰 보고한다. 1·5·14 가 추정과 다르면 Task 4 의 잠금 차례가 흔들리므로 **멈춰 보고한다**.
  - `Measure3cTest.java` 를 지우고 `git status` 에 남지 않음을 본다.
- [ ] **Step 3: 실패하는 시험**
  - `OrderStatusTest`(`startShop` + `connection-init-sql=SET lock_timeout = '20s'`, `@AfterEach` `TRUNCATE orders, order_items, order_agreements, terms CASCADE`)
    - 「P3C_2_16x16_전수에서_허용은_정확히_25쌍이다」 — `Set.of("payment_pending>paid", …)` 25개와 `canMove` 참인 쌍 집합이 같다
    - 「P3C_2_정방향_사슬에_역전이가_없다」, 「P3C_2_반품수거_없이_환불은_없다」(`return_requested → refunded` 거짓, `return_collected → refunded` 참), 「P3C_2_구매확정에서_나가는_전이가_없다」, 「P3C_2_종료_넷은_나가는_전이가_없고_나머지는_하나_이상」
    - 「P3C_2_enum_코드_집합은_CHECK_목록과_같다」 — `pg_get_constraintdef` 의 `'…'` 글자 집합 = `code()` 집합(16)
    - 「P3C_17_비교_교환은_먼저_커밋한_전이를_덮지_않는다」(`@Timeout(60)`) — `paid` 주문(SQL). 원시 연결이 `UPDATE orders SET status = 'preparing', updated_at = now() WHERE id = ?`(커밋 전) → `CompletableFuture` 로 `tx.execute(s -> OrderStatus.move(jdbc, id, PAID, CANCELLED))` → `awaitLockWaiters(1)` → 커밋 → 거짓, 상태 `preparing`
    - 「P3C_17_표_밖_move_는_IllegalStateException_이고_행이_그대로」, 「P3C_17_성공하면_updated_at_이_오른다」
  - `MoneyTest`
    - 「P3C_3_apportion_표」 — 스펙 P3C-3 의 여덟 표와 결과 그대로(`[999,1,1]`·1000 → `[998,1,1]`, `[1,1,1]`·2 → `[1,1,0]`, `[5,5,5,1]`·15 → `[5,5,4,1]` …)
    - 「P3C_3_무작위_100표에서_합과_범위와_비례가_맞다」 — `new Random(3)`, 줄 1~100, 금액은 Σ ≤ MAX 가 되게 나눠 뽑고, d 는 0~Σ. 합 = d, `0 ≤ 몫 ≤ 금액`, S > 0 이면 `|몫 − d·a/S| < 1`(비교는 `BigDecimal` 로 — 낱말 `double` 을 쓰지 않는다)
    - 「P3C_3_계약_밖은_IllegalArgumentException」 — `d > Σ`(`[0,0]`·1 포함)·`d < 0`·금액 음수·`[2_000_000_000, 1]`·0
    - 「P3C_3_shippingFee_경계」 — 기준액 0 이면 늘 `flat`, −1 이면 `flat`, `subtotal == threshold` 면 0, 큰 값은 0, 아래는 `flat`
    - 「P3C_3_commerce_소스에_double_float_낱말이_없다」 — `src/main/java/dev/ondolithj/commerce` 아래 `.java` 에서 `\bdouble\b`·`\bfloat\b` 0회
  - `ProductsApiTest` 「P3C_16_주문된_상품_지우기는_409_이고_상품_조합_사진이_그대로」 — 상품·조합·사진 행 + SQL 주문·품목 → superuser 지우기 409 `detail` `ORDERED`, 상품·조합·사진 행 수 그대로, 작업 로그 `product.delete` 없음
  - `OpenApiFileTest` — `/api/admin/shop/products/{id}/delete` 의 응답 코드에 `409`
- [ ] **Step 4: Red** — `-Dtest='OrderStatusTest,MoneyTest,ProductsApiTest,OpenApiFileTest'`. Expected: `OrderStatus`·`apportion`·`shippingFee` 가 없어 컴파일 실패, 지우기가 500. `P3C_3_commerce_소스에_double…` 은 처음부터 Green 일 수 있다(지금 0 — 스펙 P3C-3) — 회귀 방지.
- [ ] **Step 5: 구현 → Green** — 같은 명령 + `MigrationTest,SystemApiTest,CategoriesApiTest,VariantsApiTest,ProductImagesApiTest,CartApiTest`, `gen:api`·`typecheck`. Expected: 실패 0. `TRUNCATE … CASCADE` 정리가 무수정으로 돈다.
- [ ] **Step 6: 변이**(하나씩, 되돌린 뒤 `cmp`)
  - V5 `apportion` 을 「몫 내림 + 나머지는 마지막 줄」로 → 「P3C_3_apportion_표」 Red(`[999,1,1]` 이 `[998,0,2]`)
  - V6 `move` 의 `AND status = ?` 빼기 → 「P3C_17_비교_교환은…」 Red(참·`cancelled`)
  - V7 `canMove` 에 `IN_TRANSIT → PREPARING` 더하기 → 「P3C_2_16x16…」·「P3C_2_정방향…」 Red
  - V8 V23 의 `orders_no_delete` 줄 빼기 → 「V23_…」 Red(자식 없는 주문 DELETE 성공)
  - V16 해석 10 의 409 갈래 빼기 → 「P3C_16_주문된…」 Red(409 자리 500)
  - V18 V23 의 `orders_no_update_cols` 빼기 → 「V23_…」 Red(금액 칸 UPDATE 성공)
- [ ] **Step 7: 커밋** `주문 1: V23 주문·품목·약관·동의 표(금액 CHECK·합계 식·상태 16개·전화 숫자만, 지우기·고칠 수 없는 칸·동의·약관 거부 트리거, 약관 폐기 칸), 주문 상태 표와 비교-교환 전이, 할인 배분(최대 나머지법)·배송비 함수, 주문된 상품 지우기 409` + ledger 줄(실측 줄 포함)

### Task 2: 약관·정책 API (스펙 C-19·C-20·C-23, 2.6, P3C-18·19·22(cms 404), 해석 6·7)

**Files:**
- Create
  - `src/back/src/main/java/dev/ondolithj/commerce/order/TermsController.java`, `PolicyController.java`(package-private)
  - 시험: `commerce/order/TermsApiTest.java`, `commerce/order/PolicyApiTest.java`
- Modify
  - `shared/OperationLog.java:42` 뒤 — `TERMS_CREATE("terms.create", "terms"),`(상품 동작 묶음 다음 줄)
  - `commerce/catalog/Options.java:130` — `private static String nfc` → `public static String nfc`. 다른 것은 그대로
  - 시험: `auth/ReauthTargetsTest:49`, `commerce/GatingTest`, `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 1 의 V23·제약 이름, `OperationLog.record`·`recordInTx`, `Money.priceError`·`MAX_AMOUNT`, `SiteName.error`, `ApiErrors`·`Refused`·`FieldErrors`, `AuthFixture.user`·`loginAs`, `RateLimitTest`·`ProductsApiTest` 꼴
- Produces
  - 「3-C 에서 정한 것」의 `TermsController`·`PolicyController` 레코드, `TermsController.IN_FORCE`·`NOT_FOUND`
  - `static List<TermsChoice> TermsController.inForce(JdbcClient jdbc)` — Task 3·4 가 쓴다
  - `record PolicyController.Shipping(long flatFee, long freeThreshold)`, `static Shipping PolicyController.shipping(JdbcClient jdbc)` — Task 3·4 가 쓴다
  - `public static String Options.nfc(String raw)` — Task 4 가 쓴다
  - `Action.TERMS_CREATE`

- [ ] **Step 1: 실패하는 시험**
  - `TermsApiTest`(`startShop`, `@AfterEach` `TRUNCATE order_agreements, terms CASCADE`. superuser·editor 는 `f.user` + `f.loginAs`)
    - 「P3C_19_시행_시각을_비우면_저장_시각이고_미래면_그_값이며_과거면_422」 — 과거는 `errors.effective_at` 「시행 시각은 지금 이후여야 합니다」
    - 「P3C_19_중복_409_둘의_문구가_다르다」
    - 「P3C_19_종류_버전은_앞뒤를_떼고_NFC_로_저장되고_정규화_뒤_같으면_409」 — `" 시험 약관 "`·NFD 「시험 약관」 → 저장 `시험 약관`, 같은 버전이면 409 「같은 버전이 이미 있습니다」
    - 「P3C_19_칸_상한과_제어_문자는_422_본문의_탭_줄바꿈은_통과」 — 종류 51자·버전 21자·본문 20,001 코드 포인트·`\u0000`, `is_required` 빠짐
    - 「P3C_19_추가는_terms_create_기록을_남긴다」 — 요약 `<kind> <version>`
    - 「P3C_19_목록_차례와_in_force_와_retired_at」 — 종류 둘·버전 셋(하나는 미래), SQL 로 하나 폐기 → 종류마다 `in_force` 하나, 폐기 행은 `retired_at` 이 있고 `in_force` 거짓. 가장 늦은 버전을 폐기하면 앞 버전이 `in_force`
    - 「P3C_19_P_411_은_시행_중_지난_폐기된_버전이_200_이고_시행_전_없음_abc_는_같은_404_몸」 — 몸은 경로를 `{p}` 로 바꾼 뒤 같다
    - 「P3C_19_editor_는_403_CSRF_없으면_403」 — GET·POST 둘
  - `PolicyApiTest`(`startShop`, `@AfterEach` `DELETE FROM settings WHERE key LIKE 'shipping.%'`)
    - 「P3C_18_기본값은_0_0」
    - 「P3C_18_저장하면_값이_바뀌고_바뀐_키만_기록_한_행」 — `{3000, 50000}` → 기록 요약 `shipping.flat_fee=3000,shipping.free_threshold=50000`. 같은 값 다시 → 기록 증분 0. 하나만 바꾸면 그 키만
    - 「P3C_18_음수_소수_1e400_20억_초과_빠짐은_422」 — 칸마다
    - 「P3C_18_SQL_로_깨진_값은_GET_이_500」 — `'abc'`·`'-1'`·`'3000000000'`(M-13)
    - 「P3C_18_기록이_실패하면_저장도_되돌린다」 — 시험 트리거 `BEFORE INSERT ON operation_logs FOR EACH ROW WHEN (NEW.action = 'settings.update') EXECUTE FUNCTION …RAISE`, 저장 500·설정 그대로. `finally` 에서 트리거를 지운다(3-A2 P3A2-12 꼴)
    - 「P3C_18_editor_는_403_CSRF_없으면_403」
  - `ReauthTargetsTest` — `NOT_TARGETS` 에 경로 둘(해석 1). 기존 시험 「모든_관리자_POST_는_둘_중_하나에_있다」 꼴이 새 경로로 Red
  - `GatingTest` 「P3C_22_cms_에서_주문_약관_정책_경로_다섯은_404_이고_몸은_경로_치환_뒤_지어낸_경로와_같다」 — GET `/api/shop/checkout`·`/api/shop/terms/x`·`/api/admin/shop/terms`, CSRF 를 실은 POST `/api/shop/orders`·`/api/admin/shop/policy`. 지어낸 경로는 `/api/shop/nope-3c`. cms 쪽은 처리기가 없어 처음부터 Green — 회귀 방지
  - `OpenApiFileTest` — 경로 셋(`/api/shop/terms/{id}`·`/api/admin/shop/terms`·`/api/admin/shop/policy`), 스키마 `TermsView`·`TermsItem`(`retired_at` 칸)·`TermsInput`·`TermsCreated`·`PolicyView`·`PolicyInput` 의 칸 snake_case, 응답 코드 집합(「3-C 에서 정한 것」 표)
- [ ] **Step 2: Red** — `-Dtest='TermsApiTest,PolicyApiTest,ReauthTargetsTest,GatingTest,OpenApiFileTest'`. Expected: 경로 404, `ReauthTargetsTest` 의 미분류 경로, OpenAPI 경로 없음. `P3C_22_cms_…` 만 Green.
- [ ] **Step 3: 구현 → Green** — 해석 6·7. 같은 명령 + `OplogApiTest,MeTest,RolesApiTest`, `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 4: 변이** — V15 두 처리기의 `@AdminPermission(SETTINGS_UPDATE)` 를 `ADMIN_ACCESS` 로 → 「P3C_19_editor…」·「P3C_18_editor…」 Red(403 자리 2xx)
- [ ] **Step 5: 커밋** `주문 2: 약관 추가·목록(추가만, 종류·버전 정규화, 시행 중은 폐기 아닌 최신 하나)·약관 보기, 커머스 정책의 배송 칸 둘(같은 트랜잭션 기록, 깨진 값은 500), 약관 추가 작업 로그` + ledger 줄

### Task 3: 줄 읽기 하나·주문서 GET (스펙 C-1, 2.1, P3C-20, 해석 2)

**Files:**
- Create
  - `src/back/src/main/java/dev/ondolithj/commerce/cart/CartLines.java`(public final class)
  - `src/back/src/main/java/dev/ondolithj/commerce/order/CheckoutController.java`(package-private — 이 Task 는 `view` 만)
  - 시험: `commerce/order/CheckoutApiTest.java`
- Modify
  - `commerce/cart/CartController.java`(해석 2 — 옮기기)
  - 시험: `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 2 의 `TermsController.inForce`·`TermsChoice`, `PolicyController.shipping`, `Money.shippingFee`·`unitPriceError`·`MAX_AMOUNT`, `Options.label`·`OptionGroup`, `CartApiTest.reads` 꼴(`pg_stat_statements`)
- Produces
  - `CartLines`: `public record Owner(String column, Object key)`, `public static Owner owner(Actor actor, HttpServletRequest request)`, `public record CartLine(…)`(3-B 칸 그대로), `public record Line(…)` + `public CartLine view()`, `public static List<Line> read(JdbcClient jdbc, JsonMapper json, String column, Object key)`, `static String status(boolean visible, long unitPrice, int stock, int quantity)` — Task 4 가 쓴다
  - `CheckoutController(JdbcClient jdbc, JsonMapper json)` — Task 4·5 가 생성자 인자를 더한다
  - `CheckoutView view(@AuthenticationPrincipal Actor actor, HttpServletRequest request)` — 스펙 2.1. 주인이 없으면 질의 없이 `new CheckoutView(List.of(), 0, 0, 0, false, List.of())` 이고 세션을 만들지 않는다

- [ ] **Step 1: 실패하는 시험** — `CheckoutApiTest`(`startShop` + `connection-init-sql=SET lock_timeout = '20s'` + `CREATE EXTENSION pg_stat_statements`, `@AfterEach` `TRUNCATE order_agreements, terms, carts, products, categories CASCADE` 와 `DELETE FROM settings WHERE key LIKE 'shipping.%'`, 담기는 `POST /api/shop/cart/items`)
  - 「P3C_20_줄과_status_는_장바구니_보기와_같고_subtotal_은_장바구니_total」 — ok·short·unavailable 줄 하나씩. `items` JSON 이 `GET /api/shop/cart` 의 `items` 와 같다
  - 「P3C_20_배송비_경계는_기준액과_같으면_무료」 — 설정 3,000·50,000. 상품 합계 49,999 → `shipping_fee` 3000·`total_amount` 52999, 50,000 → 0·50000. 기준액 0 이면 늘 3,000
  - 「P3C_20_over_limit_은_배송비를_포함한다」 — 단가 999,999,000 × 2, 기준액 0·배송비 2,000 → 거짓, 2,001 → 참. 같은 장바구니의 `GET /api/shop/cart` `over_limit` 은 거짓 그대로(R-24)
  - 「P3C_20_약관은_종류마다_시행_중_최신_하나이고_미래와_폐기는_없다」
  - 「P3C_20_단가_불변식_밖_공개_줄은_주문서와_장바구니_보기_모두_unavailable」 — 공개 상품·공개 조합, `base_price` 100·`price_delta` −200(SQL) → 둘 다 `unavailable`, `subtotal`·`total` 에 없다(M-5)
  - 「P3C_20_배송_설정이_깨졌으면_500」(M-13)
  - 「P3C_20_키_없는_익명은_질의_없이_빈_응답이고_세션을_만들지_않는다」 — `reads("%FROM cart_items ci%")` 증분 0, `Set-Cookie` 에 `SESSION` 없음
  - 「P3C_20_질의는_넷이고_줄_수와_무관하다」 — 줄 1개와 20개에서 줄·옵션·설정·약관 문장의 `reads` 증분이 각각 1
  - `OpenApiFileTest` — `/api/shop/checkout`, `CheckoutView`(`terms` 의 `TermsChoice`), `CartLine` 스키마가 그대로
- [ ] **Step 2: Red** — `-Dtest='CheckoutApiTest'`. Expected: 경로 404.
- [ ] **Step 3: 구현 → Green** — 해석 2. 같은 명령 + `CartApiTest,CartMergeTest,OpenApiFileTest,GatingTest`, `gen:api`·`typecheck`. Expected: 실패 0. **`CartApiTest`·`CartMergeTest` 는 무수정이다**(깨지면 멈추고 보고).
- [ ] **Step 4: 변이** — V3a 주문서의 `total_amount` 를 `subtotal` 로(배송비 빼기) → 「P3C_20_배송비_경계…」 Red
- [ ] **Step 5: 커밋** `주문 3: 장바구니 줄 읽기·판정을 하나로(단가 불변식 밖 공개 줄은 판매하지 않음), 주문서 GET(배송비·합계·20억 판정·시행 중 약관, 질의 넷)` + ledger 줄
- [ ] **Step 6: 실측 결과 대조** — ledger 의 Task 1 실측 줄 가운데 Task 1~3 시험이 고정한 것(2·3·4·6·10)에 「시험 <이름>이 고정」을 덧붙인다.
- [ ] **Step 7: (묶음 A1 끝) A1 범위 시험** — `-Dtest='MigrationTest,SystemApiTest,OrderStatusTest,MoneyTest,ProductsApiTest,TermsApiTest,PolicyApiTest,CheckoutApiTest,CartApiTest,CartMergeTest,ReauthTargetsTest,GatingTest,OpenApiFileTest'`. Expected: 실패 0. 숫자를 ledger 에 적는다.

## 백엔드 — 묶음 A2(Task 4~6)

### Task 4: ▶ 주문 생성 (스펙 C-9~C-14·C-16(23514)·C-20(⑤)·C-21(주문 쪽), 2.2·2.3, P3C-3(리플렉션)·4~10·11(칸)·14·15(경쟁 ②)·16(경쟁)·22(좁히기), 9절 9, 해석 3·4·8, Review Focus 1·3)

**Files:**
- Modify
  - `commerce/order/CheckoutController.java`(`create`)
  - 시험: `commerce/GatingTest:182-188`(해석 8), `commerce/MoneyTest`, `OpenApiFileTest`
- Create 시험: `commerce/order/OrderApiTest.java`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 1 의 `OrderStatus.PAYMENT_PENDING`·`Money.apportion`·`shippingFee`, Task 2 의 `TermsController.inForce`·`PolicyController.shipping`·`Options.nfc`, Task 3 의 `CartLines`, `EmailCheck`·`SiteName`·`FieldErrors`·`Refused`, `AuthFixture.awaitLockWaiters`, `ProductsApiTest` 도우미
- Produces
  - 「3-C 에서 정한 것」의 `OrderInput`·`OrderCreated`, 상수 `EMPTY`·`TERMS_CHANGED`·`CLOSED`·`OVER_LIMIT`·`STOCK_RACE`·`MAX_TERMS`·`ORDER_NO_ALPHABET`·`SHOP_OPEN`
  - `ResponseEntity<OrderCreated> create(@RequestBody OrderInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request)` — 스펙 2.2 0(칸·주인)~13(커밋). 생성자에 `TransactionTemplate tx, EmailCheck emailCheck` 를 더한다
  - `static String orderNo(LocalDate day)` — `day.format(BASIC_ISO_DATE) + "-" + SecureRandom 10자`
  - `private Clean clean(OrderInput in, Actor actor)`(해석 4)

- [ ] **Step 1: 실패하는 시험** — `OrderApiTest`(`startShop` + `connection-init-sql=SET lock_timeout = '20s'` + `pg_stat_statements`, `@BeforeEach` `site.type` 행을 `shop` 으로 UPSERT, `@AfterEach` `TRUNCATE orders, order_items, order_agreements, terms, carts, products, categories CASCADE` 와 배송 설정 지우기. 본문 도우미 `body(Map<String, Object> over)` 는 아홉 칸 기본값(전화 `010-0000-0000`, 우편번호 `01234`, 「시험 손님」, 「시험시 시험로 1」)에 덮어쓴다)
  - P3C-4 「P3C_4_비회원_주문은_201_이고_금액_스냅샷_재고_장바구니_동의가_맞다」·「P3C_4_회원_주문은_user_id_와_계정_이메일이다」 — 스펙 P3C-4 의 값(12,000 × 2 + 5,000 × 1, 배송비 3,000, 합계 32,000), 주문번호 `^\d{8}-[34679ACDEFGHJKMNPQRTUVWXY]{10}$`, 전화 `00000000000`
  - 「P3C_4_질의_수는_줄_1개와_20개에서_같다」
  - P3C-5 「P3C_5_금액_상태_주인_칸을_실어도_결과가_같다」
  - P3C-6 「P3C_6_주문_뒤_상품을_바꿔도_스냅샷이_그대로」
  - P3C-7 「P3C_7_살_수_없는_줄은_422_이고_상품명이_있으며_쓴_것이_없다」(다섯 갈래 + 섞인 장바구니 + 넷째부터 「외 n개」), 「P3C_7_20억_경계는_정확히_20억이면_201_하나_넘으면_422」, 「P3C_7_배송_설정이_깨졌으면_500_이고_쓴_것이_없다」
  - P3C-8 「P3C_8_재고_1_에_동시_주문_둘은_201_하나_422_하나」(`@Timeout(60)`) — 스펙 P3C-8 그대로. 진 쪽은 422 이고 `detail` 이 「품절」 또는 「재고」를 품는다 — 정상에서는 「구매할 수 없는 상품이 있습니다: 「…」 품절」, V1 ① 아래서는 `STOCK_RACE` 다(둘 다 재고 거절. 품절 문구의 글자는 P3C-7 이 고정한다)
  - P3C-9 「P3C_9_같은_요청을_두_번_보내면_둘째는_409」, 「P3C_9_두_번_누름은_주문_하나」, 「P3C_9_주문_중_담은_줄은_주문에_들지_않고_장바구니에_남는다」(둘 다 `@Timeout(60)`, 스펙 P3C-9 그대로)
  - P3C-10 「P3C_10_…」 — 스펙 P3C-10 의 갈래마다 하나(필수 미동의 422, 옛 버전 409, 시행 전·없는 id 409, 선택 동의 기록, 약관 없음 201, 필수 → 선택 개정, 폐기된 버전 409·폐기된 필수 종류는 요구 안 함, 51개 422). 거절마다 쓴 행 0
  - P3C-11(칸) 「P3C_11_칸마다_빈_값_상한_제어_문자는_422」, 「P3C_11_전화_꼴과_우편번호와_이메일_꼴은_422_이고_전화는_숫자만_저장」(`+82-10-1234-5678`·`010 1234 5678`·`010-1234-567a`·숫자 7개, `1234`·`123456`), 「P3C_11_NFD_이름은_NFC_로_저장」
  - P3C-14 「P3C_14_본문의_cart_id_user_id_는_무시하고_내_장바구니로_만든다」
  - P3C-15 ② 「P3C_15_site_type_이_cms_로_바뀌는_중이면_주문은_기다린_뒤_409」(`@Timeout(60)`) — 스펙 P3C-15 경쟁 ②. `finally` 에서 `shop`
  - P3C-16 경쟁 「P3C_16_상품_지우기가_상품을_쥔_동안_주문은_기다리고_지우기가_커밋되면_409_이며_어느_쪽도_40P01_이_아니다」(`@Timeout(60)`) — 원시 연결의 `DELETE` 예외를 잡지 않는다(M-10)
  - Review Focus 1 「주문서를_읽은_뒤_기본가가_바뀌면_주문은_새_값이다」 — `GET /api/shop/checkout` 뒤 `UPDATE products SET base_price = …` → 201 의 `subtotal_amount` 가 새 값
  - Review Focus 3 「우편번호의_앞자리_0_이_남는다」 — `01234` → 행 `01234`
  - 9절 9 「P3C_11_agreed_terms_원소가_UUID_가_아니면_<실측 상태>」 — Task 1 실측 9 의 상태를 단언으로 고정한다
  - `MoneyTest` 「P3C_3_주문_요청_레코드에_금액_칸이_없다」 — `CheckoutController` 의 `OrderInput` 은 같은 패키지가 아니라 `Class.forName("dev.ondolithj.commerce.order.CheckoutController$OrderInput").getRecordComponents()` 이름에 `amount`·`price`·`total`·`discount`·`fee` 가 들지 않는다
  - `GatingTest` — 해석 8 로 P3A1_3 을 좁힌 시험(이름 바꿈). 지금은 등장 0 이라 Red
  - `OpenApiFileTest` — `/api/shop/orders`, `OrderInput`(칸 아홉뿐)·`OrderCreated`, 응답 코드 201·400·403·409·422
- [ ] **Step 2: Red** — `-Dtest='OrderApiTest,GatingTest,MoneyTest,OpenApiFileTest'`. Expected: 경로 404·405, 좁힌 P3A1_3 이 등장 0 으로 Red, 리플렉션 시험은 클래스 없음.
- [ ] **Step 3: 구현 → Green** — 해석 3·4·8, 스펙 2.2 차례 그대로(이 Task 는 한도·`Unverified`·세션 ID 바꾸기·500 정화를 넣지 않는다 — Task 5). 같은 명령 + `CheckoutApiTest,CartApiTest,ProductsApiTest`, `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩)
  - V1 ① 조합 잠금(`LOCK_VARIANTS`)만 빼기 → 「P3C_8_…」 **Green 기대**. 진 쪽 422 `detail` 이 `STOCK_RACE` 인지(23514 갈래 — M-11) ledger 에 적는다. ② 더해서 `TAKE_STOCK` 을 「읽은 값 − 수량」 절대값(`SET stock = ?` 를 줄마다)으로 → Red(201 둘, 재고 0 에 주문 둘)
  - V2a `LOCK_CART` 를 `FOR UPDATE` 없는 `SELECT id` 로 → 「P3C_9_주문_중_담은…」 Red. 「P3C_9_두_번_누름…」 은 Green(스펙 C-12 ⓑ — 결함 아님)
  - V2b V2a 에 더해 줄 읽기를 `LOCK_PRODUCTS` 앞으로 옮기고 그 값으로 판정·쓰기 → 「P3C_9_두_번_누름…」 Red
  - V3b 주문의 `total_amount` 에서 배송비 빼기 → 「P3C_4_비회원…」 Red(23514 → 500)
  - V4 20억 검사 빼기 → 「P3C_7_20억_경계…」 Red(422 자리 500)
  - V10 `SHOP_OPEN` 의 ` FOR SHARE` 빼기(좁힌 P3A1_3 도 그 글자를 보므로 Red 는 둘 — 판정은 P3C-15 ②의 「409 자리 201」) → 「P3C_15_site_type…」 Red
  - V13 「제출 ⊆ 시행 중」 검사 빼기 → 「P3C_10_옛_버전…」 Red(201)
  - V14 `LOCK_CART` 의 주인 술어를 본문 칸으로(시험용으로 `OrderInput` 에 `cartId` 를 잠시 더해 `WHERE id = ?`) → 「P3C_14_…」 Red
  - V17 `LOCK_PRODUCTS` 빼기 → 「P3C_16_상품_지우기가…」 Red(주문 500 또는 원시 연결 40P01)
- [ ] **Step 5: 커밋** `주문 4: 주문 생성(장바구니 → 쇼핑몰 유형 → 상품 → 조합 잠금 뒤 다시 읽기, 금액·배송비·20억 판정, 스냅샷·동의·재고 한 트랜잭션, 산 줄 지우기), 약관 동의 판정, 커머스 소스의 유형 글자는 주문 생성의 FOR SHARE 한 문장으로 좁힘` + ledger 줄

### Task 5: 인증 전 회원·한도 둘·세션 ID 바꾸기·정화 (스펙 C-13·C-15·C-16, 2.2 0·13, P3C-11(로그)·12·13, 9절 8, 해석 5)

**Files:**
- Modify
  - `commerce/order/CheckoutController.java`(입구·한도·세션·정화)
  - `auth/RateLimitProperties.java` — 끝에 `@DefaultValue("10") int orderGuestIp, @DefaultValue("10") int orderMember`. 클래스 주석에 「주문 둘은 3-C C-15 — 비회원 IP·회원 계정」 한 구절
  - 시험: `auth/AuthFixture.java:57-59`, `auth/RateLimiterTest.java:104`, `auth/RateLimitTest`, `commerce/order/OrderApiTest`, `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 4 의 `create`·`EMPTY`, `Unverified.blocks`, `RateLimiter`·`ApiErrors.tooMany`·`ClientIp.of`, `RateLimitTest.withinOneWindow`·`problem429`, `OutputCaptureExtension`, `TestShop.mark`
- Produces: `CheckoutController.UNVERIFIED`, `final RateLimiter limiter`, 생성자에 `RateLimitProperties limits`. `create` 의 응답 코드에 429

- [ ] **Step 1: 실패하는 시험**
  - `OrderApiTest`(`@ExtendWith(OutputCaptureExtension.class)`)
    - 「P3C_11_DB_오류는_500_이고_출력에_이메일_전화_주소가_없다」 — 시험 트리거 `BEFORE INSERT ON orders FOR EACH ROW` 가 `NEW.total_amount := NEW.total_amount + 1; RETURN NEW;` → 500, 캡처 출력에 주문자 이메일·전화(숫자만·하이픈 둘 다)·주소 0회, ERROR 줄 「주문을 만들지 못했습니다: SQLState=23514 제약=orders_total_check」 하나. `finally` 에서 트리거를 지운다
    - 「P3C_12_인증_필수_켬에_인증_전_회원은_403_이고_쓴_것이_없다」·「P3C_12_인증_필수_끔이면_201」
    - 「P3C_13_비회원_201_뒤_세션_ID_가_바뀌고_키가_남으며_옛_ID_로는_못_읽는다」 — 응답 `Set-Cookie: SESSION` 의 ID ≠ 요청 ID, 새 세션 속성 `ondolithj.cart_key` 있음, `spring_session` 에 옛 ID 행 없음
    - 「P3C_13_회원_주문과_모든_거절은_세션_ID_를_바꾸지_않는다」 — 회원 201, 비회원 422·409
    - 「P3C_13_키_없는_익명은_409_이고_세션을_만들지_않는다」
  - `RateLimitTest`(둘 다 `withinOneWindow`, 기동은 3-B 「P3B_10_…」 꼴 + `site.type` shop)
    - 「P3C_13_비회원_주문은_IP_분당_한도이고_넘으면_429_이며_쓴_것이_없다」 — 인자 `order-guest-ip=3`. 201·재고 422 섞어 셋 → 넷째 `problem429`, 주문 행 증분 0. 칸 검사 422 와 키 없는 익명 409 는 앞서 여러 번 보내도 세지 않는다(M-6)
    - 「P3C_13_회원_주문은_계정_분당_한도이고_다른_회원과_비회원_버킷은_따로다」 — 인자 `order-member=2`·`order-guest-ip=100000`. 회원 A 셋째 429, 회원 B 201, 비회원 201
    - 「P3C_13_담기_한도를_다_써도_주문은_막히지_않는다」 — 인자 `cart-anon-ip=1`·`order-guest-ip=100000`. 비회원 담기 1번 204, 둘째 담기 429, 그 세션의 주문 201(담기와 다른 제한기 — C-15)
  - `OpenApiFileTest` — `/api/shop/orders` 응답 코드에 429
- [ ] **Step 2: Red** — `-Dtest='OrderApiTest,RateLimitTest'`. Expected: 정화 시험은 출력에 이메일(「Failing row contains」), 403 자리 201, 세션 ID 그대로, 한도 없음.
- [ ] **Step 3: 구현 → Green** — 해석 5. 같은 명령 + `RateLimiterTest,CartApiTest,OpenApiFileTest`, `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 4: 실측(스펙 9절 8)** — 임시 시험 메서드 하나(커밋하지 않고, 결과를 적은 뒤 지운다): 비회원 장바구니 세션으로 주문(비동기)과 담기를 거의 함께 보내기를 20번 되풀이해, 끝난 뒤 쿠키의 세션이 장바구니 키를 갖고 옛 ID 행이 없는지 센다. 결과를 ledger 에 적는다. 나빠도 결정은 바꾸지 않고 보고한다.
- [ ] **Step 5: 변이**(하나씩)
  - V11 `Unverified.blocks` 빼기 → 「P3C_12_인증_필수_켬…」 Red
  - V12 정화 빼기(`DataAccessException` 을 그대로 던짐) → 「P3C_11_DB_오류는…」 Red(출력에 이메일)
  - V19 회원 셈(`order|u:`) 빼기 → 「P3C_13_회원_주문은_계정…」 Red(429 자리 201)
- [ ] **Step 6: 커밋** `주문 5: 주문 생성의 인증 전 회원 403, 한도 둘(비회원 IP·회원 계정 분당 10, 전용 제한기), 비회원 주문 뒤 세션 ID 바꾸기, DB 오류는 SQLState·제약만 남기고 원인 없는 500` + ledger 줄

### Task 6: 전환 거부·백엔드 전체 (스펙 C-21, 2.5, P3C-2(종료 목록)·15(전환 쪽), 해석 9)

**Files:**
- Modify
  - `admin/SiteTypeController.java:85-87`(해석 9), 생성자
  - 시험: `admin/SiteTypeApiTest`(새 시험, `:165-166` 직접 생성의 인자 하나), `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 1 의 `OrderStatus`(시험만), `OperationLog.Action.SETTINGS_DENIED`, `AuthFixture.awaitLockWaiters`
- Produces: `SiteTypeController.TERMINAL`, 응답 409

- [ ] **Step 1: 실패하는 시험** — `SiteTypeApiTest`(cms 컨텍스트 그대로. 각 시험은 `try/finally` 에서 `site.type` 을 `cms` 로, 주문 표를 `TRUNCATE orders, order_items, order_agreements CASCADE` 로 되돌린다. 주문 행은 SQL)
  - 「P3C_15_미완결_주문이_있으면_cms_전환은_409_이고_DB_와_컨텍스트가_그대로며_denied_한_행」 — DB `site.type` 을 `shop` 으로, `payment_pending` 하나 → 409 문구에 「1건」, `siteType()` 은 `shop`, `stillRunning()`, 기록 `settings.denied|settings|null|site.type open_orders=1`
  - 「P3C_15_상태마다_한_행씩_16행이면_세기는_12」 — `SiteTypeController` 의 세기 문장을 `JdbcClient` 로 바로(`TERMINAL` 바인드)
  - 「P3C_15_종료_상태_넷만_있으면_거부되지_않고_204」 — DB `shop`, 종료 넷 → 204(같은 유형 갈래), DB `cms`
  - 「P3C_15_주문_생성이_site_type_을_쥔_동안_전환은_기다리고_그사이_생긴_주문으로_409」(`@Timeout(60)`) — 스펙 P3C-15 경쟁 ①
  - 「P3C_2_코어_종료_목록은_OrderStatus_의_종료_집합과_같다」 — `SiteTypeController.TERMINAL` 집합 = `terminal()` 인 `code()` 집합
  - `OpenApiFileTest` — `/api/admin/site-type` 응답 코드에 409
- [ ] **Step 2: Red** — `-Dtest='SiteTypeApiTest'`. Expected: 409 자리 204, `TERMINAL` 없음(컴파일).
- [ ] **Step 3: 구현 → Green** — 해석 9. 같은 명령 + `SwitchTest,SettingsApiTest,OpenApiFileTest`, `gen:api`·`typecheck`. Expected: 실패 0. 기존 `P3A1_6_…`·`P3A1_7_…` 무수정 통과.
- [ ] **Step 4: 변이** — V9 전환의 `FOR UPDATE` 문장 빼기 → 「P3C_15_주문_생성이…」 Red(409 자리 204 — cms 컨텍스트라 재기동 없음, 스펙 8.4). `finally` 가 DB 를 되돌리는지 본다
- [ ] **Step 5: 커밋** `주문 6: 사이트 유형 전환을 한 트랜잭션으로(유형 행 잠금 → 미완결 주문 세기 → 거부 409·시도 기록)` + ledger 줄
- [ ] **Step 6: 실측 결과 대조** — ledger 의 Task 1 실측 줄 가운데 Task 4~6 시험이 고정한 것(1·5·7·9·13·14·15)에 「시험 <이름>이 고정」을 덧붙인다.
- [ ] **Step 7: (묶음 A2 끝) 셸 + 백엔드 전체**
  - `for t in tests/*.test.sh; do bash "$t" || exit 1; done`
  - `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test`
  - Expected: 실패 0. 숫자를 적는다(기준 1,339 + 새 시험). 해석 1 표 밖의 실패는 고치기 전에 멈추고 보고한다. Testcontainers 잔여 0 을 확인한다.

---

## 프런트·마감 — 묶음 B(Task 7~8)

### Task 7: 공개 화면 — 주문서·접수 패널·약관 보기·「주문하기」 (스펙 C-24, 6.1~6.4·6.6, P3C-21(공개), 9절 12(라우터), 해석 11, Review Focus 1~5)

**Files:**
- Create
  - `src/front/src/features/storefront/CheckoutPage.tsx`·`CheckoutPage.test.tsx`
  - `src/front/src/features/storefront/TermsView.tsx`·`TermsView.test.tsx`
- Modify
  - `features/storefront/index.tsx`(`SCREENS`), `features/storefront/CartPage.tsx`(링크 — :49-50 합계·20억 줄 뒤)·`CartPage.test.tsx`
  - `app/App.tsx`(:101 뒤 두 줄)·`app/App.test.tsx`
  - `shared/api/useSave.tsx:29·96-100`·`useSave.test.tsx`(자리 가정 정정)

**Interfaces:**
- Consumes(`schema.d.ts`): `CheckoutView`·`CartLine`·`TermsChoice`·`OrderInput`·`OrderCreated`·`TermsView`. `useSave`·`SaveAlert`·`useFocusOnMount`·`useMe`·`won`·`NotFound`, react-hook-form·zod(`LoginPage.tsx` 꼴), 시험 `mockApi`·`json`·`renderWithQuery`
- Produces: `export function CheckoutPage()`, `export function TermsView()`, `ShopScreen` 에 `"checkout" | "terms"`

- [ ] **Step 1: 실패하는 시험**
  - `CheckoutPage.test`
    - 「P3C_21_빈_장바구니는_안내와_상품_보러_가기이고_폼이_없다」
    - 「P3C_21_살_수_없는_줄이나_20억이면_안내와_장바구니로_링크이고_폼이_없다」
    - 「P3C_21_회원은_이메일_칸이_없고_계정_이메일이_글자로_보인다」
    - 「P3C_21_필수_약관을_고르기_전에는_보내지_않고_칸_오류」 — `<fieldset>` 의 `<legend>약관 동의</legend>`, 체크박스 이름 「[필수] 시험 약관 (1.0)」
    - 「P3C_21_본문_키는_아홉뿐이고_금액_키가_없다」 — 요청 몸의 키 집합이 정확히 아홉(비회원)
    - 「P3C_21_201_이면_접수_패널에_주문번호와_금액이고_결제_단추가_없다」 — `role="status"` 에 초점, `button` 중 「결제」 글자 0
    - 「P3C_21_409_면_문구와_다시_읽기이고_폼_값이_남는다」 — 「장바구니가 비었습니다」에는 「방금 주문했다면 접수된 것입니다」를 덧붙인다
    - 「P3C_21_422_errors_는_칸_아래에_보인다」 — `aria-describedby`
    - 「P3C_21_본문_보기는_새_창_링크다」 — `target="_blank"`·`rel="noopener noreferrer"`·`/shop/terms/<id>`
    - Review Focus 1 「접수_패널은_응답의_금액을_보인다」 — GET 의 합계와 다른 201 금액을 보인다
    - Review Focus 2 「전화_칸은_숫자와_하이픈만이고_보내지_않는다」 — `010 1234 5678`·`(02)123-4567`·`+82-10-1234-5678` → 칸 오류 「숫자와 - 만 쓸 수 있습니다(숫자 8~15개)」, 요청 0
    - Review Focus 3 「우편번호_칸은_글자_칸이고_01234_를_그대로_보낸다」 — `inputmode="numeric"`, `type` 이 `number` 아님
    - Review Focus 4 「약관이_없으면_동의_묶음이_없고_보낸다」
    - Review Focus 5 「접수_뒤_다시_읽으면_빈_장바구니_안내이고_폼이_없다」 — 201 뒤 `["shop", "checkout"]` 무효 → 둘째 GET 이 빈 응답
  - `TermsView.test` 「P3C_21_제목은_종류와_버전이고_본문의_b_태그는_글자다」, 「P3C_21_404_면_찾을_수_없습니다」
  - `CartPage.test` 「P3C_21_주문하기는_줄이_있고_모두_ok_이고_20억이_아닐_때만」 — 세 조건 각각
  - `useSave.test` 「422_에_errors_가_없으면_detail_알림이고_칸_오류는_없다」 — 기존 「422 …」 칸 오류 시험은 무수정 통과
  - `App.test` 「운영_상태에서_checkout_과_shop_terms_는_쇼핑몰_화면」 — `/api/pages` 를 부르지 않는다(9절 12 라우터 — 결과를 ledger 에)
- [ ] **Step 2: Red** — `cd src/front && nice -n 19 npx vitest run src/features/storefront src/app/App.test.tsx src/shared/api/useSave.test.tsx`. Expected: 모듈 없음, 링크 없음, `/checkout` 이 `PageView`, `errors` 없는 422 에 알림 없음.
- [ ] **Step 3: 구현 → Green** — 스펙 6.2~6.4, 해석 11. zod 판정은 서버와 같은 정규식(전화 `^[0-9-]{1,20}$`·숫자 8~15개, 우편번호 `^[0-9]{5}$`, 길이 100·200·200)과 같은 문구다. 같은 명령 + `npm run typecheck`, `bash tests/html-sinks.test.sh`. Expected: 실패 0. html-sinks 예외 표는 바뀌지 않는다. 변이는 없다(화면 — 막는 것은 서버).
- [ ] **Step 4: 커밋** `주문 7: 주문서(줄·배송비·결제 금액, 받는 분·약관 동의, 본문 키 아홉), 접수 패널(주문번호·금액, 결제 단추 없음), 약관 보기, 장바구니의 주문하기` + ledger 줄

### Task 8: ▶ 관리 화면·E2E·빌드 출력·문서·전체 시험 (스펙 6.5·6.6, P3C-21(관리)·23·24, 9절 12(`SiteTypeCard`), 해석 11·12)

**Files:**
- Create
  - `src/front/src/features/admin/shop/TermsPage.tsx`·`TermsPage.test.tsx`, `PolicyPage.tsx`·`PolicyPage.test.tsx`
  - `src/front/e2e/shop-checkout.spec.ts`
- Modify
  - `features/admin/shop/index.tsx`(`SCREENS`), `features/admin/AdminLayout.tsx:36`·`:58` 뒤(해석 11)·`AdminLayout.test.tsx`
  - `features/admin/OplogPage.tsx:37` 근처 — `"terms.create": "약관 추가"`·`OplogPage.test.tsx`
  - (필요하면) `features/admin/SettingsPage.tsx`·`SettingsPage.test.tsx`(Step 1)
  - `e2e/shop-storefront.spec.ts:97`(cms 돌기)
  - `docs/decisions.md`, `docs/appendix-a.md:74·83·89·96`, `docs/appendix-b.md:49·50·55·85·117`, 스펙(Step 6)

**Interfaces:**
- Consumes: `schema.d.ts` 의 `TermsItem`·`TermsInput`·`PolicyView`·`PolicyInput`, `wholeText`(`ProductEditPage.tsx:34`)·`MAX_AMOUNT`·`won`, `ConfirmButton`(`shared/ui/confirm.tsx`)·`useSave`·`SaveAlert`, E2E `installSite`·`loginAdmin`·`login`·`watch`·`scripts`·`hasStorefront`(`stack.ts`)·`adminPost`(`mailbox.ts:125`)
- Produces: `export function TermsPage()`, `export function PolicyPage()`

- [ ] **Step 1: 실측(스펙 9절 12 `SiteTypeCard`)** — `SettingsPage.test.tsx` 에 임시 시험 하나: `POST /api/admin/site-type` 이 409 `detail` 을 주면 그 글자가 알림으로 보이는가. 보이면 임시 시험을 지우고 ledger 에 적는다. 보이지 않으면 시험을 남기고(Red) `SettingsPage.tsx` 의 그 카드에 갈래 하나를 더해 Green 으로 한 뒤 해석 1 표 밖 변경으로 ledger 에 적는다.
- [ ] **Step 2: 실패하는 시험**
  - `TermsPage.test`
    - 「P3C_21_시행_중_필수_약관이_없으면_경고」 — 「시행 중인 필수 약관이 없습니다. 주문서에 동의 항목이 나오지 않습니다」
    - 「P3C_21_추가는_확인_뒤에만_보낸다」 — 확인 문장 「추가한 약관은 고치거나 지울 수 없습니다. 추가할까요?」
    - 「P3C_21_시행은_지금이면_effective_at_null_이고_시각이면_ISO」
    - 「P3C_21_시행_중_표지와_폐기_표지」 — `in_force` 행은 「시행 중」, `retired_at` 행은 「폐기」, 폐기 단추 없음
    - 「P3C_21_본문은_details_안의_글자다」
  - `PolicyPage.test` 「P3C_21_쉼표와_소수는_칸_오류이고_보내지_않는다」, 「P3C_21_미리보기는_원_단위」, 「P3C_21_기준액_0_안내」
  - `OplogPage.test` 「약관_추가_이름표」(:116 꼴)
  - `AdminLayout.test` 「shop_사이트에서_settings_update_면_약관과_커머스_정책_메뉴」(:199 꼴), cms 에서는 없다
- [ ] **Step 3: Red** — `npx vitest run src/features/admin`. Expected: 모듈 없음, 메뉴 없음, 이름표 없음.
- [ ] **Step 4: 구현 → Green** — 스펙 6.5, 해석 11. 같은 명령 + `src/features/storefront src/app`, `npm run typecheck`, `bash tests/html-sinks.test.sh`. Expected: 실패 0. 변이는 없다.
- [ ] **Step 5: E2E 와 빌드 출력**
  - `e2e/shop-checkout.spec.ts` 시험 하나 「쇼핑몰 손님이 담은 상품을 주문서에서 받는 분·필수 약관을 채워 주문하면 접수 패널에 주문번호가 보이고, 주문 행·재고 감소·동의 둘이 남으며, 320px 에서 가로 스크롤이 없다」(P3C-23) — 해석 12. 약관 필수 하나·선택 하나, 배송비 3,000·기준 50,000. 「본문 보기」가 새 창으로 열린다. 320px 에서 `/checkout`·`/shop/terms/<id>` 의 `scrollWidth - clientWidth ≤ 0`. CSP 위반 0
  - `e2e/shop-storefront.spec.ts` cms 돌기에 `/checkout`·`/shop/terms/x` 를 더한다 — `filter(hasStorefront).length` 0, 둘 다 「찾을 수 없습니다」
  - `cd src/front && nice -n 19 npm run build` 뒤(P3C-24)
    - `grep -l "api/admin/shop/terms" dist/assets/*.js` 가 `shop-*.js` 하나다
    - 표지(`/api/shop/`·「장바구니에 담기」)가 `storefront-*.js` 밖에 0
    - 「larger than 500 kB」 0줄
    - `index`·`useSave`·`AdminGate`·`shop`·`storefront` 크기를 적는다. 예산(스펙 6.6): `storefront` ≤ 35 kB, `shop` ≤ 35 kB, `index` 증가 ≤ +0.5 kB, `AdminGate` 증가 ≤ +0.5 kB. 넘으면 단언을 줄이지 않고 멈춰 보고한다
  - 실행: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B -DskipTests package` 뒤 `cd src/front && nice -n 19 npx playwright test e2e/shop-checkout.spec.ts e2e/shop-storefront.spec.ts e2e/shop-products.spec.ts e2e/shop-gating.spec.ts`. Expected: 실패 0
- [ ] **Step 6: 문서 정정**
  - 스펙 P3C-1~24 끝에 「결과(3-C): <시험 이름>」 한 줄씩 단다.
  - 스펙 9절 1~15 아래 「결과(3-C)」 줄 — ledger 의 실측 줄을 옮긴다.
  - 부록 A FR-604·613·619·626 행과 부록 B P-405·P-406·P-411·A-207·A-512 행을 고친다.
- [ ] **Step 7: 결정 문서** — `## Phase 3-C 구현 결과 (<날짜>)` 절을 「Phase 3-B 구현 결과」 뒤(그 「독립 최종 검토」 묶음 뒤)에 둔다. 담는 것:
  - 기본 사실: Task 별 커밋, 마이그레이션 `V23__orders.sql` 하나, 새 의존성 없음(`git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 빈 값)
  - 스펙 R-1~R-25 와 이 계획 Ruling 후보 1~4 의 실제 결과, 스펙 9절 실측 요약(V1 ① 의 23514 갈래 기록 포함)
  - 바뀐 기존 시험: 해석 1 의 표, 그리고 `git diff main...HEAD --numstat` 으로 삭제 줄이 있는 시험 파일 전부
  - 변이 결과: 「변이 번호 표」 스물한 행 — Task 별 개수, Green 이 기대인 단계(V1 ①·V2a 두 번 누름)
  - 수치: 시험 숫자와 묶음 크기(3-B 값과 견준다)
  - 대조: P3C-1~24, Review Focus 다섯, 스펙 7절 대조표 행
  - 최종 보고 항목(스펙 13절): CQ 권고안 아홉, R-3·R-6·R-10·R-11(폐기는 SQL 로만 — 화면은 후속)·R-13·R-16·R-25·C-18
- [ ] **Step 8: 전체 시험·빌드**
  - `nice -n 19 mise run test`, `nice -n 19 mise run e2e`(jar 를 이 브랜치에서 다시 빌드), `cd src/front && nice -n 19 npm run build`
  - 셸·백엔드·프런트·E2E 의 통과·실패 숫자를 적는다. 기준은 셸 355, 백엔드 Task 6 Step 7 의 숫자, 프런트 973, E2E 88 이다.
  - 백엔드는 `git diff --stat <Task 6 커밋> -- src/back` 이 비어 있으면 다시 돌리지 않고 그 사실을 적는다. 못 돌린 것은 「미실행」과 이유를 적는다.
  - 계획에 없던 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.
- [ ] **Step 9: 공개 점검** — `bash scripts/check-public.sh $(git diff --name-only main...HEAD)` 가 exit 0 이고 `git config user.email` 이 noreply 다. 스크래치·`dist/`·`test-results/` 를 정리한다.
- [ ] **Step 10: 커밋** `주문 8: 관리 약관(추가만·시행 중·폐기 표지)·커머스 정책 화면, E2E shop-checkout.spec(주문·동의·재고·320px), cms 돌기에 주문 경로, 3-C 구현 결과, 스펙 결과 줄·부록 A·B` + ledger 줄
- [ ] **Step 11: 완료 기준 대조** — P3C-1~24 가 모두 시험 이름(또는 빌드 출력 결과 줄)을 가진다. 빈 줄이 있으면 그 시험을 먼저 만든다.
- [ ] **Step 12: advisor** — 커밋한 뒤, 끝났다고 말하기 전에 부른다.
- [ ] **Step 13: PR 본문 초안**(주 세션에 넘긴다 — push·PR 은 사용자 승인 뒤). 반드시 넣는 것:
  - 맨 위 「사용자 확인 전」 — 스펙 13절 최종 보고 항목 그대로(CQ 아홉, R-3·R-6·R-10·R-11·R-13·R-16·R-25·C-18), 그 밖의 R-n·Ruling 후보 1~4
  - 마이그레이션 `V23__orders.sql`·새 의존성 없음 한 줄
  - 코어 변경 셋(전환 트랜잭션·세기, 한도 칸 둘, `TERMS_CREATE`)
  - 묶음 크기 한 줄
  - 끝에 `🤖 Generated with [Claude Code](https://claude.com/claude-code)`

---

## 변이 번호 표 (스펙 8.2 — 스물한 행)

| # | 변이 | Red 가 나야 할 시험 | Task |
|---|---|---|---|
| V1 | ① 조합 잠금만 빼기(**Green 기대** — 23514 갈래 기록) ② 더해서 재고 절대값 쓰기 | ② 「P3C_8_재고_1_에…」 | 4 |
| V2a | 장바구니 행 잠금 빼기 | 「P3C_9_주문_중_담은…」(두 번 누름은 Green) | 4 |
| V2b | V2a + 줄을 잠금 앞에서 읽어 그 값으로 | 「P3C_9_두_번_누름…」 | 4 |
| V3a | 주문서 합계에서 배송비 빼기 | 「P3C_20_배송비_경계…」 | 3 |
| V3b | 주문 합계에서 배송비 빼기 | 「P3C_4_비회원…」 | 4 |
| V4 | 20억 검사 빼기 | 「P3C_7_20억_경계…」 | 4 |
| V5 | `apportion` 마지막 줄 보정 | 「P3C_3_apportion_표」 | 1 |
| V6 | `move` 의 `AND status = ?` 빼기 | 「P3C_17_비교_교환은…」 | 1 |
| V7 | 표에 `in_transit → preparing` | 「P3C_2_16x16…」 | 1 |
| V8 | `orders_no_delete` 빼기 | 「V23_…」 | 1 |
| V9 | 전환의 `FOR UPDATE` 빼기 | 「P3C_15_주문_생성이…」(409 자리 204) | 6 |
| V10 | 주문 쪽 `FOR SHARE` 빼기 | 「P3C_15_site_type…」(409 자리 201) | 4 |
| V11 | `Unverified.blocks` 빼기 | 「P3C_12_인증_필수_켬…」 | 5 |
| V12 | 정화 빼기 | 「P3C_11_DB_오류는…」 | 5 |
| V13 | 「제출 ⊆ 시행 중」 빼기 | 「P3C_10_옛_버전…」 | 4 |
| V14 | 주인 술어를 본문 칸으로 | 「P3C_14_…」 | 4 |
| V15 | 약관·정책 권한을 `ADMIN_ACCESS` 로 | 「P3C_19_editor…」·「P3C_18_editor…」 | 2 |
| V16 | 상품 지우기 23001 갈래 빼기 | 「P3C_16_주문된…」 | 1 |
| V17 | 상품 `KEY SHARE` 빼기 | 「P3C_16_상품_지우기가…」 | 4 |
| V18 | `orders_no_update_cols` 빼기 | 「V23_…」 | 1 |
| V19 | 회원 한도 셈 빼기 | 「P3C_13_회원_주문은_계정…」 | 5 |

## 완료 기준 대조표 (스펙 8.1)

| 기준 | 시험 | Task |
|---|---|---|
| P3C-1 V23 | `MigrationTest` 「V23_…」 | 1 |
| P3C-2 상태 | `OrderStatusTest` 「P3C_2_…」, `SiteTypeApiTest` 「P3C_2_코어_종료_목록…」 | 1·6 |
| P3C-3 금액 함수 | `MoneyTest` 「P3C_3_…」(리플렉션은 4) | 1·4 |
| P3C-4~10·14 주문 생성 | `OrderApiTest` 「P3C_4_…」~「P3C_10_…」·「P3C_14_…」 | 4 |
| P3C-11 칸·개인정보 | `OrderApiTest` 「P3C_11_…」(칸 4, 로그 5) | 4·5 |
| P3C-12·13 인증·한도·세션 | `OrderApiTest`·`RateLimitTest` 「P3C_12_…」·「P3C_13_…」 | 5 |
| P3C-15 전환 | `SiteTypeApiTest` 「P3C_15_…」 넷(6), `OrderApiTest` 경쟁 ②(4) | 4·6 |
| P3C-16 상품 지우기 | `ProductsApiTest`(409, 1), `OrderApiTest`(경쟁, 4) | 1·4 |
| P3C-17 전이 | `OrderStatusTest` 「P3C_17_…」 | 1 |
| P3C-18·19 정책·약관 | `PolicyApiTest`·`TermsApiTest` | 2 |
| P3C-20 주문서 | `CheckoutApiTest` | 3 |
| P3C-21 화면 | `CheckoutPage.test`·`TermsView.test`·`CartPage.test`(7), `TermsPage.test`·`PolicyPage.test`·`OplogPage.test`·`AdminLayout.test`(8) | 7·8 |
| P3C-22 게이팅·문서 | `GatingTest`(cms 2, 좁히기 4), `OpenApiFileTest` | 2·4(문서 1~6) |
| P3C-23 E2E | `e2e/shop-checkout.spec.ts`, `shop-storefront.spec.ts` cms 돌기 | 8 |
| P3C-24 빌드 출력 | Task 8 Step 5 결과 줄 | 8 |

## 묶음 경계와 PR 경계

| 묶음 | Task | 산출물 | 묶음 끝의 확인 |
|---|---|---|---|
| A1 백엔드 | 1~3 | V23·실측·상태·금액 함수·지우기 409, 약관·정책 API, 줄 읽기 하나·주문서 GET | Task 별 클래스 + `OpenApiFileTest`, 끝에 A1 범위 클래스(Task 3 Step 7) |
| A2 백엔드 | 4~6 | 주문 생성, 입구·한도·세션·정화, 전환 거부 | Task 별 클래스, 끝에 셸 + 백엔드 전체(Task 6 Step 7) |
| B 프런트·마감 | 7·8 | 공개 화면, 관리 화면·E2E·문서 | 전체(`mise run test`·`mise run e2e`·빌드) |

- 에이전트 한 번에 묶음 하나(Task 셋 이하)를 맡긴다. 차례는 바꾸지 않는다. 각 Task 가 앞 Task 에서 받는 것:
  - 2: 1 의 V23·제약 이름
  - 3: 2 의 `inForce`·`TermsChoice`·`shipping`
  - 4: 1 의 `OrderStatus`·`apportion`·`shippingFee`·실측 1·5·7·9·13~15, 2 의 `Options.nfc`, 3 의 `CartLines`·`CheckoutController`
  - 5: 4 의 `create`·상수. 6: 1 의 `OrderStatus`(시험)
  - 7·8: 1~6 의 `schema.d.ts`. 8 은 7 의 `SCREENS`
  - Task 8 의 jar 는 1~6 을 담아야 한다.
- **PR 경계는 Task 8 Step 10 커밋이다.** PR 하나(3-C)이고 마이그레이션은 V23 하나다. push·PR 생성은 주 세션이 사용자 승인 뒤에 한다.

## 자체 검토

1. **스펙 범위** — 0.2 의 열 줄이 Task 에 다음처럼 나뉜다. 0.3 범위 밖은 어느 Task 에도 없다(의도).
   - P-405 은 3·7, P-406 은 4·5, FR-604 는 1, FR-626·FR-613 함수는 1(배송 칸 API 는 2), FR-619 는 2·4·7·8, A-201 은 6, A-502 는 1, 데이터는 1, 화면은 7·8
   - 코어 셋은 2(`TERMS_CREATE`)·5(한도 칸)·6(전환)
2. **보안·금액 Red** — 각 변이를 도는 Task: 1 은 V5·V6·V7·V8·V16·V18, 2 는 V15, 3 은 V3a, 4 는 V1·V2a·V2b·V3b·V4·V10·V13·V14·V17, 5 는 V11·V12·V19, 6 은 V9. 합 스물하나(스펙 10절 표와 같다).
3. **이름 일치** — 앞 Task 가 정하고 뒤 Task 가 쓰는 이름이다.
   - 1 → 4·6: `OrderStatus`·`code()`·`terminal()`·`PAYMENT_PENDING`, `Money.apportion`·`shippingFee`
   - 2 → 3·4: `TermsController.inForce`·`TermsChoice`·`IN_FORCE`, `PolicyController.shipping`·`Shipping`, `Options.nfc`
   - 3 → 4: `CartLines.owner`·`Owner`·`read`·`Line`·`status`, `CheckoutController` 생성자
   - 4 → 5: `create`·`EMPTY`·`clean`. 1~6 → 7·8: `CheckoutView`·`OrderInput`·`OrderCreated`·`TermsView`·`TermsItem`·`TermsInput`·`PolicyView`·`PolicyInput`(`schema.d.ts`)
4. **기존 호출처**(grep 확인)
   - `CartController.CartLine`·`owner`·`Owner`·`LINES` 는 `CartController` 안에서만 쓴다. `CART_KEY` 는 `CartMerge` 가 쓴다(그대로 둔다).
   - `Options.nfc` 는 `Options` 안에서만 쓴다 — public 으로 바꿔도 호출이 그대로다.
   - `SiteTypeController` 를 직접 생성하는 곳은 `SiteTypeApiTest.java:165-166` 하나다.
   - `RateLimitProperties` 를 직접 생성하는 곳은 `RateLimiterTest.java:104` 하나다. 레코드라 칸을 끝에 더해도 기존 접근자가 그대로다.
   - `ProductsController.delete` 의 기존 응답(204·401·403·404·429)은 그대로이고 409 만 더한다.
5. **분량** — Task 여덟, 묶음 셋. 시그니처·문장·문구·시험 이름·단언·명령·변이만 적었다. 함수 몸은 스펙 2절 차례와 해석에 맡긴다.
