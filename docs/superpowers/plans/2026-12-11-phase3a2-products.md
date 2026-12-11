# Phase 3-A2 상품·옵션 조합·재고·상품 사진 관리(FR-601·FR-602·FR-615 나머지·FR-627) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** shop 관리자가 상품을 만들고, 고치고, 숨기고, 지운다. 옵션 그룹을 넣으면 서버가 값의 곱으로 조합을 만든다. 재고는 증감으로만 움직인다. 상품 사진은 1-C3 처리를 지나고, 숨긴 상품의 사진은 공개 주소에서 404 다. 가격·재고를 바꾸는 저장은 작업 로그와 같은 트랜잭션이다.

**Architecture:**
- 마이그레이션은 `V21__products.sql` 하나다(표 다섯, `product.view` 와 operator 시드). **새 의존성은 없다.**
- 새 백엔드 파일은 모두 `dev.ondolithj.commerce` 아래다.
  - `commerce/Money` — 금액 판정, 순수
  - `commerce/catalog/Options` — 옵션 정규화·곱·포함·라벨, 순수
  - 처리기 셋, 모두 package-private: `catalog/ProductsController`(목록·상세·만들기·고치기·지우기), `catalog/VariantsController`(옵션 저장·조합 저장), `catalog/ProductImagesController`(사진 올리기·지우기·관리 썸네일·공개 둘)
- 상품 범위의 쓰기 트랜잭션은 첫 문장으로 상품 행을 잠근다. 잠금 순서는 `products → product_variants(id 순)` 이다.
- 사진은 처리 자리 `PhotoStore` 를 둘로 나눠 함께 쓴다. 처리 자리가 파일을 만들고, 행 넣기는 부르는 쪽의 콜백이 한다.
- 코어에 닿는 곳은 다섯이다. 경로 글자만 넣고 import 는 하지 않는다.
  - `shared/PhotoStore`
  - `ops/MediaController` — 서빙 위임
  - `shared/RequestSizeLimit` — 정확 일치 한 행
  - `auth/AdminRateLimitFilter` — 관리 썸네일 GET 하나를 셈에서 뺀다
  - `shared/OperationLog` — `recordInTx`
- 프런트 화면은 모두 `features/admin/shop/` 에 있고 `shop` chunk 하나에 든다. 화면 셋(목록·새 상품·편집)을 `ADMIN_SCREENS` 와 `shop/index.tsx` 의 `SCREENS` 에 더한다.

**Tech Stack:** Spring Boot 4.1.2, Java 25, Spring Security 7.1.2, PostgreSQL 18, Flyway(Boot 관리 판), Jackson 3(`tools.jackson`), springdoc 3.2.0(시험 전용), React 19.3.1, React Router 8.5.1, TanStack Query 5.107.1, react-hook-form·zod, Vitest 5.1.0, Playwright 1.65.0. 판은 3-A1 과 같고 바꾸지 않는다.

**Spec:** `docs/superpowers/specs/2026-12-11-phase3a2-products-design.md`(독립 검토 반영본 — 14절)
- 결정 A2-1~A2-14, 2절 판정 순서와 잠금(2.1~2.5), 3절 API, 4절 V21, 5절 화면, 6절 작업 로그·재인증 분류, 7절 대조표·위협, 8절 P3A2-1~26·변이 V1~V13·바뀌는 기존 시험, 9절 Task 나누기
- 승인 전 해석 R-1~R-22, 12절 「최종 보고 항목」(R-3·R-4·R-6·R-10·R-13·R-22)
- 결정 문서 `docs/decisions.md` 「Phase 3 커머스 — 기획 결정」(CQ6·CQ11·CQ12·CQ13·CQ15), 「Phase 3-A1 구현 결과」
- 원문(읽기만): `ondolith/docs/19-screen-io.md` A-502·A-503, `13-*` A-501·A-502, `30-data-model.md` 「Phase 3 — 커머스」, `internal/commerce/product_admin.go`·`image.go`·`amount.go`
- Task 에이전트는 실행 세션이 준 지침 파일과 ledger 를 먼저 읽는다.

**메모리 측정은 Phase 3 끝에 한 번 한다**(개요 6절). 이 계획에 측정 Task 는 없다.

## Global Constraints

이어받는 것(3-A1 계획 Global Constraints 를 줄였다)
- 저장소는 PUBLIC 이다. 시험 값은 누가 봐도 시험 값이다.
  - 주소는 소문자 `*@ondolith.test`, 비밀번호는 `AuthFixture.PASSWORD` 다.
  - 슬러그는 `p3a2-…`·`rt-prod…`, 이름은 「시험 상품」, SKU 는 `SKU-T1` 꼴이다.
- TDD 로 한다. Red 를 눈으로 본 뒤 구현한다. 단언 완화·skip 은 금지다. 바뀌는 기존 시험은 해석 1 의 표에 있는 것뿐이다. **표 밖의 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.**
- **시험 이름은 글자로 시작한다**(`P3A2_…`·한글).
- 시험 범위
  - Task 는 자기 Step 이 적은 클래스·파일만 돌린다.
  - **경로를 더하는 백엔드 Task(A-1~A-4)는 모두 그 커밋 안에서 `OpenApiFileTest` 를 고쳐 돌리고 `cd src/front && npm run gen:api` 로 `schema.d.ts` 를 다시 만든다**(스펙 9절).
  - 백엔드 전체는 묶음 A 끝(Task A-4 Step 6)에서 한 번 돈다. 프런트·E2E 전체는 Task B-2 에서 한 번 돈다.
  - **변이는 보안·금액·재고 논리에만 건다**(스펙 8.2 V1~V13). 문구·배치·화면 게이트(판정은 서버)·옵션 칸 검사·목록 거르기에는 걸지 않는다. 처음부터 Green 인 보안 시험은 그 변이로 Red 를 한 번 본다.
  - **변이 원복에 `git checkout <파일>`·`git restore` 를 쓰지 않는다.** 변이 전 사본을 스크래치에 두고 되돌린 뒤 `cmp`·`git diff --stat` 로 본다.
- 무거운 작업(빌드·Testcontainers·브라우저)은 한 번에 하나만, `nice -n 19` 로 돌린다.
- 시험 명령
  - 백엔드: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test -Dtest='<클래스,…>'`
  - 프런트: `cd src/front && nice -n 19 npx vitest run <경로…>`, 그다음 `npm run typecheck`
  - 셸: `bash tests/html-sinks.test.sh`
  - **E2E 는 jar 를 먼저 빌드한다**: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B -DskipTests package` 뒤 `cd src/front && nice -n 19 npx playwright test <spec>`
- 시험 postgres 는 `TestPostgres`(127.0.0.1)다. 시험 HTTP 는 `127.0.0.1` 로 보낸다.
- **시험 소스의 `dev.ondolithj.commerce` 아래에는 `@Component`·`@RestController`·`@Configuration` 을 두지 않는다**(shop 컨텍스트의 스캔이 시험 클래스패스까지 닿는다).
- 오류는 Problem Details 다. 422 는 `errors{칸: 문구}`(평평한 맵)이고, `detail` 은 코드 상수다. **JSON 은 snake_case 다.**
- 처리기는 `@Transactional` 을 달지 않는다. 쓰기는 `TransactionTemplate` 안에서 한다. 기록은 커밋 뒤이고, 스펙 A2-9 의 셋(`product.create`·`product.update`·`product.variant_update`)만 같은 트랜잭션의 `recordInTx` 다.
- **설명 글·SKU·바코드 값은 어떤 로그·작업 로그에도 남기지 않는다**(칸 이름만). 가격·재고 숫자는 남긴다(R-10).
- Spring·Jackson·PostgreSQL 의 동작이 추정과 다르면(스펙 13절) 구현 때 context7(모자라면 공식 문서)로 확인하고 결과를 결과 줄에 적는다. 기억으로 쓰지 않는다.
- 작업 파일(빌드 출력·grep 결과·변이 사본)은 저장소 밖 스크래치에 두고, 끝나면 지운다.
- 커밋
  - 메시지는 Task 마다 적힌 `상품 N: …`(한국어)다. 커밋 전에 `bash scripts/check-public.sh <바뀐 파일>` 이 exit 0 이어야 한다. push 하지 않는다.
  - 트레일러는 실행 세션 지시가 우선한다.
  - Task 마다 커밋하고 ledger 에 한 줄을 남긴다: `Task N: complete (commit <hash>) — <돌린 클래스·통과 수>, 변이 <Red 수>/<건 수>, Ruling <있으면 한 줄>`.

3-A2 에서 정한 것
- 경로(표시는 모두 `@AdminPermission(...)`, 공개 둘은 `@PublicApi`). 응답 코드 집합은 OpenAPI 애너테이션에 그대로 적는다(`CategoriesController` 꼴).

  | 메서드·경로 | 표시 | 성공 | 오류(OpenAPI 응답 코드 집합) | Task |
  |---|---|---|---|---|
  | `GET /api/admin/shop/products` | `PRODUCT_VIEW` | 200 `ProductList` | 200·400·401·403·422·429 | A-1 |
  | `GET /api/admin/shop/products/{id}` | `PRODUCT_VIEW` | 200 `ProductDetail` | 200·401·403·404·429 | A-1 |
  | `POST /api/admin/shop/products` | `PRODUCT_MANAGE` | 201 `Created` | 201·400·401·403·409·422·429 | A-2 |
  | `POST /api/admin/shop/products/{id}` | `PRODUCT_MANAGE` | 204 | 204·400·401·403·404·409·422·429 | A-2 |
  | `POST /api/admin/shop/products/{id}/delete` | `PRODUCT_MANAGE` | 204 | 204·401·403·404·429 | A-2 |
  | `POST /api/admin/shop/products/{id}/options` | `PRODUCT_MANAGE` | 204 | 204·400·401·403·404·422·429 | A-3 |
  | `POST /api/admin/shop/products/{id}/variants` | `PRODUCT_MANAGE` | 204 | 204·400·401·403·404·409·422·429 | A-3 |
  | `POST /api/admin/shop/products/{id}/images` | `PRODUCT_MANAGE` | 201 `Created` | 201·401·403·404·408·409·413·415·422·429·503 | A-4 |
  | `POST /api/admin/shop/images/{id}/delete` | `PRODUCT_MANAGE` | 204 | 204·401·403·404·429 | A-4 |
  | `GET /api/admin/shop/images/{id}/thumb` | `PRODUCT_VIEW` | 200 바이트 | 200·401·403·404(한도에서 빠진다 — 429 없음) | A-4 |
  | `GET /api/shop/images/{id}` | `@PublicApi` | 200 바이트 | 200·404 | A-4 |
  | `GET /api/shop/images/{id}/thumb` | `@PublicApi` | 200 바이트 | 200·404 | A-4 |

  - `OpenApiFileTest` 경로 목록(문자열 순)의 자리는 셋이다(확인).
    - `/api/admin/shop/images/…` 둘은 `/api/admin/shop/categories/{id}/delete` 뒤에 둔다.
    - `/api/admin/shop/products…` 여섯은 그다음, `/api/admin/site-type` 앞에 둔다.
    - `/api/shop/images/…` 둘은 `/api/search` 와 `/api/site` 사이에 둔다.
- 레코드(OpenAPI 스키마 이름 = 레코드 이름)
  - `Options.OptionGroup(String name, List<String> values)` — 상세 응답과 옵션 저장 본문이 함께 쓴다
  - `ProductsController.ProductRow(UUID id, String name, String slug, int basePrice, boolean isVisible, UUID imageId, int variantCount, long stockTotal)`, `ProductList(List<ProductRow> items, int page, int pageSize, boolean hasNext)`
  - `ProductsController.ProductDetail(UUID id, String name, String slug, String description, int basePrice, boolean isVisible, List<UUID> categoryIds, List<CategoriesController.CategoryItem> categories, List<Options.OptionGroup> options, List<VariantItem> variants, List<ImageItem> images)`
  - `VariantItem(UUID id, Map<String, String> optionValues, String sku, String barcode, int priceDelta, int stock, boolean isVisible, boolean inOptions)`, `ImageItem(UUID id, int width, int height)`
  - `ProductInput(String name, String slug, String description, @Schema(implementation = Integer.class) BigDecimal basePrice, List<UUID> categoryIds)` — 만들기, **`is_visible` 칸 없음**
  - `ProductUpdate(String name, String slug, String description, @Schema(implementation = Integer.class) BigDecimal basePrice, Boolean isVisible, List<UUID> categoryIds)` — `isVisible == null` 이면 `false`
  - `VariantsController.OptionsInput(List<Options.OptionGroup> options)`, `VariantsInput(List<VariantEdit> variants)`
  - `VariantEdit(UUID id, String sku, String barcode, @Schema(implementation = Integer.class) BigDecimal priceDelta, @Schema(implementation = Integer.class) BigDecimal stockDelta, Boolean hidden, @Schema(hidden = true) JsonNode stock)` — `JsonNode` 는 `tools.jackson.databind.JsonNode`(해석 3)
  - 201 몸은 `CategoriesController.Created`(같은 패키지)다
- 고정 문구(서버)
  - 404: 「상품을 찾을 수 없습니다」(`ProductsController.NOT_FOUND`), 사진은 「사진을 찾을 수 없습니다」(`PhotoStore.GONE` — 지금 `MediaController.GONE` 을 옮긴다)
  - 409
    - 주소: 「이미 사용 중인 주소입니다」
    - SKU·바코드: 「이미 쓰이는 SKU 입니다」·「이미 쓰이는 바코드입니다」(칸 키 `variants.<id>.sku`·`.barcode` 를 함께 싣는다)
    - 사진 수: 「사진은 상품마다 10장까지입니다」
  - 422 상품
    - 단가: `errors.base_price` 「판매 중인 조합의 가격(기본가 + 차액)이 0원 아래이거나 상한을 넘습니다」
    - 카테고리: `errors.category_ids` 「없는 카테고리입니다」, 빠지면 「필수입니다」
    - 이름·주소는 `SiteName.error(raw, 200)`·`Slug.error` 의 문구 그대로다. 설명은 「20,000자 이하」·「쓸 수 없는 문자가 있습니다」다
  - 422 옵션: 모두 `errors.options` 하나에 싣는다.
    - 그룹 수: 「옵션 그룹은 3개까지입니다」(프런트와 같은 글자)
    - 값 수: 「값은 그룹마다 1~50개입니다」
    - 중복: 「한 그룹에 같은 값이 있습니다」·「같은 이름의 그룹이 있습니다」
    - 곱: 「조합이 500개를 넘습니다」
    - 비우기: 「옵션 그룹이 있는 상품은 옵션을 비울 수 없습니다」
    - 행 수: 「조합이 상품마다 2,000개를 넘습니다. 옵션을 줄이거나 새 상품으로 만드세요」
    - 이름·값의 `SiteName` 문구는 앞에 「그룹 이름 — 」·「값 — 」를 붙인다
  - 422 조합: 칸 키는 `variants.<id>.<칸>` 이다.
    - 재고 부족: 「재고가 부족합니다. 현재 재고: N」, 넘침: 「재고가 너무 큽니다」
    - `stock` 칸: 「재고는 조정값으로만 바꿀 수 있습니다」
    - 곱 밖 조합을 판매 중으로: `hidden` 「옵션에서 빠진 조합은 판매를 다시 열 수 없습니다」
    - 단가: `price_delta` 에 단가 문구
    - 행 수·id 중복: `errors.variants` 「조합은 한 번에 1~500개입니다」·「같은 조합이 두 번 있습니다」
  - 금액 칸(`Money.priceError`): 「필수입니다」·「정수로 입력하세요」(소수부·int 밖)·「<min> 이상 <max> 이하」(`%,d`)
  - 같은 트랜잭션 기록 실패: 원인 없는 `IllegalStateException("작업 로그를 남기지 못해 저장을 되돌립니다")`, ERROR 로그는 `작업 로그를 남기지 못했습니다: 동작={} SQLState={}`(지금 `record` 의 문구와 같다)
- 작업 로그 동작 일곱(`OperationLog.Action`, `CATEGORY_DELETE` 뒤)
  - `PRODUCT_CREATE("product.create", "product")`, `PRODUCT_UPDATE("product.update", "product")`, `PRODUCT_DELETE("product.delete", "product")`
  - `PRODUCT_OPTIONS("product.options", "product")`, `PRODUCT_VARIANT_UPDATE("product.variant_update", "product_variant")`
  - `PRODUCT_IMAGE_ADD("product.image_add", "product")`, `PRODUCT_IMAGE_DELETE("product.image_delete", "product")`
  - 요약 형식은 스펙 6절 표 그대로다.
- 상수: `Money.MAX_AMOUNT = 2_000_000_000L`. `Options.MAX_GROUPS = 3`·`MAX_VALUES = 50`·`MAX_COMBOS = 500`·`MAX_ROWS = 2_000`. `ProductsController.PAGE_SIZE = 50`. `ProductImagesController.MAX_IMAGES = 10`.
- 3-A2 가 **하지 않는 것**: 스펙 0.3 그대로다.
  - 공개 상품 화면·API, 장바구니·주문, 재고 작업 화면, 사진 순서 바꾸기
  - 낙관적 잠금(R-6 — 사용자 확인 전), 조합 지우기(R-21)

## 스펙 해석(스펙이 침묵하거나 코드와 갈리는 곳 — 「Ruling 후보」는 사용자 확인 전)

1. **바뀌는 기존 시험**(스펙 8.3 — 단언 완화가 아니다). 결정 문서 「바뀐 기존 시험」에 옮긴다.

   | 시험 | 자리(확인) | 바꿈 | Task |
   |---|---|---|---|
   | `MigrationTest` | :77 판 목록, :274 마지막 판, :146·215·243·255·301·333·413 권한 수 | `"21"` 을 더함, `"21"`, `"29"` → `"30"`. V20 시험(:672-681)은 그대로 | A-1 |
   | `admin/SystemApiTest` | :61 판 목록 | `"21"` 을 더함 | A-1 |
   | `auth/MeTest` | :88·:91 `hasSize(29)`, :161 키 목록 | 30, `product.view` 를 더함 | A-1 |
   | `admin/RolesApiTest` | :636 operator 권한 목록 | `product.view` 를 더함 | A-1 |
   | `LauncherTest` | :79 `endsWith(SHOP_INFO + "product.manage")` | `"product.manage, product.view"` — 시험 이름은 그대로 | A-1 |
   | `OpenApiFileTest` | :71 경로 목록, 스키마 | 경로 열, 새 스키마(Task 마다) | A-1~A-4 |
   | `auth/ReauthTargetsTest` | `NOT_TARGETS`(:49), `Ids`(:70), `@BeforeAll`(:87), `call`(:143) | POST 일곱(해석 10) | A-2~A-4 |
   | `shared/RequestSizeLimitTest` | — | 새 시험 하나(P3A2-18) | A-4 |
   | `auth/RateLimitTest` | — | 새 시험 둘(P3A2-26) | A-4 |
   | `commerce/GatingTest` | — | 새 시험 하나(P3A2-19). :90 `≥ 4` 는 그대로 | A-4 |
   | `OplogPage.test`·`CategoriesPage.test`·`AdminGate.test` | — | 새 시험 하나씩 | B-1 |

   - 그대로 지나야 하는 것: `admin/MediaApiTest`·`board/BoardMediaApiTest`(`PhotoStore` 나누기의 증거 — 둘 다 칸 `slot` 을 리플렉션으로 읽는다, :352-353·:186-188), `PhotoTest`, `BoardReadMatrixTest`, `CategoriesApiTest`, `MenusApiTest`, `SettingsApiTest`, `AdminLayout.test`, `GuardCheckTest`.
2. **`Options`**(package-private `final class`, 순수 — DB·Spring 없음)
   - `record OptionGroup(String name, List<String> values)`
   - `static List<OptionGroup> normalize(List<OptionGroup> in)` — `null` 은 빈 목록이다. 이름·값을 `SiteName.strip` 한 뒤 `Normalizer.normalize(v, Normalizer.Form.NFC)` 로 맞추고 2.2 1 을 판정한다. 문제가 있으면 `FieldErrors(Map.of("options", 첫 문구))` 를 던진다.
   - `static List<Map<String, String>> product(List<OptionGroup> groups)` — 그룹 순서의 사전순이다. 맵은 `LinkedHashMap` 이다. 그룹이 없으면 `[{}]` 다.
   - `static boolean contains(List<OptionGroup> groups, Map<String, String> values)` — 키 집합이 그룹 이름 집합과 같고, 값마다 그 그룹의 값에 있다.
   - `static String label(List<OptionGroup> groups, Map<String, String> values)` — `contains` 면 그룹 순서, 아니면 키의 `String.compareTo` 순으로 값을 `" / "` 로 잇는다. `{}` 는 「옵션 없음」이다.
3. **`stock` 숨긴 칸**: `VariantEdit.stock` 은 `JsonNode` 다. `stock != null`(명시 `null` 이면 `NullNode`)이면 422 다. Step 3 에서 Jackson 3 이 명시 `null` 을 `NullNode` 로 주는지를 「P3A2_10_stock_칸이_실리면_null_이어도_422」로 본다. Java `null` 로 오면 `VariantsInput` 을 `JsonNode` 로 받아 행마다 `has("stock")` 을 보는 꼴로 바꾸고 결과 줄에 적는다(스펙 13절).
4. **`Money`**(`public final class`, `dev.ondolithj.commerce`)
   - `public static final long MAX_AMOUNT`
   - `public static Optional<String> priceError(BigDecimal v, long min, long max)` — `intValueExact` 로 판정한다(소수부·int 밖은 「정수로 입력하세요」)
   - `public static Optional<String> unitPriceError(long base, long delta)` — `0 ≤ base + delta ≤ MAX_AMOUNT`, 문구는 단가 문구
5. **`recordInTx`**: `public void recordInTx(Actor actor, Action action, String targetId, String summary, String ip)`.
   - 같은 `SQL` 을 같은 `JdbcClient` 로 낸다 — `TransactionTemplate` 안이면 같은 연결이다(추정, P3A2-12 가 본다).
   - `DataAccessException` 이면 지금의 ERROR 한 줄을 남기고 원인 없는 `IllegalStateException` 을 던진다.
   - 클래스 주석의 `ponytail:`(:15)은 「돈·재고 작업은 `recordInTx`(같은 트랜잭션, 3-A2 A2-9)이다. 나머지는 지금처럼 커밋 뒤 `record` 다」로 바꾼다.
6. **카테고리 연결 교체**(A2-5) — 만들기·고치기가 같이 쓰는 private 함수 하나다.
   - 먼저 `DELETE FROM product_categories WHERE product_id = ? AND category_id <> ALL(?::uuid[])` 를 낸다(만들기에서는 0행).
   - 그다음 `INSERT INTO product_categories (product_id, category_id) SELECT ?, unnest(?::uuid[]) ON CONFLICT DO NOTHING` 을 낸다.
   - id 배열은 `LinkedHashSet` 으로 중복을 뗀 `UUID[]` 다.
   - 23503 을 제약 이름 `product_categories_category_fkey` 로 받아 422 를 낸다.
7. **`PhotoStore` 나누기**(A2-6 ①~④)
   - `public static final String GONE = "사진을 찾을 수 없습니다"`
   - `public record Stored(UUID id, String storedPath, String mime, int width, int height, long bytes)`
   - `public Stored store(String type, InputStream body, String root, Consumer<Stored> insert) throws IOException, InterruptedException`
     - 몸은 지금 `store` 의 차례 그대로다(:99-191). 폴더만 `root + "/%04d/%02d"` 다.
     - `media` INSERT 자리(:160-163)에서 `insert.accept(stored)` 를 부르고, 그 `catch` 갈래(:165-176)가 파일 둘을 지운다.
   - `public MediaCreated store(String type, InputStream body, UUID uploaderId)` 는 시그니처가 그대로다. 몸은 `store(type, body, "media", s -> <지금의 media INSERT>)` 와 `new MediaCreated(s.id(), "/api/media/" + s.id())` 다.
   - `public ResponseEntity<Resource> serve(UUID id, String storedPath, String mimeType)` — `MediaController.serve`(:82-97)를 그대로 옮긴다. 생성자에서 `this.uploadDir = uploadDir.normalize()` 를 한 번 한다(지금 `MediaController.java:47` 만 정규화하고, `PhotoStore.java:85` 는 하지 않는다).
   - `public void remove(List<String> storedPaths)` — 경로마다 본 파일과 `-thumb` 을 `deleteIfExists` 한다. 실패는 WARN 한 줄이고, 경로 글자는 남기지 않는다.
   - 칸 이름 `slot` 은 바꾸지 않는다. `MediaController` 는 `PhotoStore` 를 받아 `photos.serve(...)` 를 부르고, 자기 `uploadDir`·`serve`·`GONE` 을 지운다.
8. **관리 썸네일 한도 예외**(A2-14): `AdminRateLimitFilter` 에 한 줄만 더한다.
   - `static final Pattern ADMIN_THUMB = Pattern.compile("/api/admin/shop/images/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/thumb")` — UUID 꼴은 `RequestSizeLimit.BOARD_ATTACHMENTS` 와 같다.
   - `shouldNotFilter` 를 `!ADMIN.matches(request) || ("GET".equals(request.getMethod()) && ADMIN_THUMB.matcher(request.getRequestURI()).matches())` 로 바꾼다.
   - 클래스 주석에 「예외는 날 URI 정확 일치 하나 — 변형은 센다(3-A2 A2-14)」를 더한다.
   - 상품 사진의 요청 크기 예외(A2-7)는 `RequestSizeLimit` 에 `static final Pattern PRODUCT_IMAGES = Pattern.compile("/api/admin/shop/products/<같은 UUID 꼴>/images")` 를 두고, `limit()`(:101-110)의 `MEDIA_MAX` 갈래에 `|| PRODUCT_IMAGES.matcher(uri).matches()` 를 더한다. 클래스 주석 끝에 한 줄을 더한다.
9. **조합 표의 응답 유실 처리**(R-6, 5.4): `useSave` 는 고치지 않는다.
   - `ProductVariants` 의 `send` 는 `api.POST` 가 던지면 상세를 다시 읽고 조정 칸을 비운 뒤 다시 던진다.
   - `response.status >= 500` 이어도 같은 처리를 한 뒤 던진다.
   - 그러면 `useSave` 의 `catch`(:105)가 `offline` 문구 「저장했는지 확인하지 못했습니다. 다시 읽은 재고를 확인한 뒤 조정하세요」를 보인다.
   - **Ruling 후보 1**: 주 세션 판정은 「연결 실패 뒤」다. 5xx 도 넣은 것은 프록시의 502·504 가 커밋 뒤에도 나기 때문이다. 대가는 500(기록 실패 되돌림) 뒤에도 조정 칸이 비는 것이다.
10. **`ReauthTargetsTest`**
    - `Ids` 끝에 칸 다섯을 더하고, `@BeforeAll` 이 SQL 로 심는다.
      - `UUID product` — 슬러그 `rt-prod`, 조합 `{}`
      - `UUID productVariant` — 그 `{}` 조합
      - `UUID doomedProduct` — `rt-doomed-prod`
      - `UUID image` — `product_images` 행. 파일은 없다
      - `UUID doomedImage`
    - `call` 의 본문
      - 만들기 `{"name":"시험","slug":"rt-prod-"+SEQ,"base_price":0,"category_ids":[]}`
      - 고치기 `{"name":"시험","slug":"rt-prod","base_price":0,"is_visible":false,"category_ids":[]}`
      - 지우기 `doomedProduct`
      - 옵션 `{"options":[]}`(그룹이 없으면 204)
      - 조합 `{"variants":[{"id":<productVariant>,"price_delta":0,"hidden":false}]}`
      - 사진 올리기 `product` 에 `png()`(:253, `image/png`) — `pages/media` 꼴(:369)
      - 사진 지우기 `doomedImage` — 파일이 없어도 행이 지워지면 204 이고, `remove` 는 WARN 만 남긴다
11. **E2E 의 shop 전환**: `installSite`(cms) → `loginAdmin` → `adminPost(page, "/api/admin/site-type", 202, { type: "shop" })` → `/api/site` 의 `type` 이 `"shop"` 이 될 때까지 `expect.poll`(60초, `page.request`). 로그인 직후 재인증 창이 열려 있다(3-A1 해석 14 결과).
12. **Ruling 후보 2 — 금액 칸의 쉼표**(Review Focus 1): 기본가·가격 차액·재고 조정 칸은 `,` 를 떼고 앞뒤 공백을 뗀 뒤 `^[+-]?\d+$` 로 본다. 서버는 숫자만 받는다 — 화면만의 편의다. zod 꼴은 `ProductEditPage.tsx` 의 `export const wholeText(min: number, max: number)` 하나이고, `ProductVariants` 가 가져다 쓴다.

## 스펙의 자리 가정 정정(코드에서 확인)

| 가정 | 실제 | 이 계획 |
|---|---|---|
| 스펙 A2-10 `GuardCheck.java:87-90` | INFO 접기는 :86-90 이다 | 줄만 다르다. 동작은 같다 |
| 스펙 A2-12 「카테고리(id·이름·parent_id)」 | 같은 패키지에 `CategoriesController.CategoryItem(id, name, slug, parentId, sortOrder)` 가 이미 있고, `tree()` 가 그 형을 받는다(`CategoriesPage.tsx:17`·`:38`) | 새 레코드를 두지 않고 `CategoryItem` 을 쓴다 — slug·sort_order 가 따라온다(공개 값) |
| 스펙 5.3 `PagesController` 의 `Object status` 꼴로 `stock` 거절 | `Object` 는 명시 `null` 과 빠짐을 가르지 못한다 | 해석 3 |
| 한도 시험용 fixture 메서드 | `AuthFixture.pg` 와 `TestShop.mark` 가 public 이다(:42, `TestShop.java:17`) | 새 메서드 없이 `f.pg.start(); TestShop.mark(…); f.startWith(false)` |

## Review Focus

완료 기준 시험이 직접 다루지 않지만, 사람이 쓰다가 부딪힐 입력이다. 각 시험은 소유 Task 에 넣었다.

1. **기본가를 「12,000」처럼 쉼표와 함께 친다.** 쉼표를 떼고 12000 으로 보낸다. 「1.5」·「1e3」은 칸 오류다(해석 12).
   - → Task B-1 `ProductEditPage.test` 「기본가의_쉼표는_떼고_보내고_지수와_소수는_칸_오류」
2. **같은 카테고리를 두 번 보낸다**(낡은 화면·손으로 만든 요청). 204 이고 연결 행은 하나다(스펙 2.1 1 「중복은 하나로 친다」).
   - → Task A-2 `ProductsApiTest` 「같은_카테고리_id_가_두_번이면_한_행이다」
3. **옵션 값 칸에 빈 줄·앞뒤 공백이 섞인다**(「빨강\n\n 파랑 \n」). 빈 줄은 보내지 않고, 공백은 떼서 `["빨강","파랑"]` 이다.
   - → Task B-2 `ProductOptions.test` 「빈_줄과_앞뒤_공백은_값으로_보내지_않는다」
4. **사진 9장인 상품에서 세 장을 고른다.** 첫 장만 201 이고, 둘째·셋째는 각각 파일 이름과 「사진은 상품마다 10장까지입니다」 알림이다. 끝나면 입력이 꺼진다.
   - → Task B-2 `ProductImages.test` 「9장에서_세_장을_고르면_첫_장만_올라가고_나머지_둘은_10장_문구」
5. **재고 조정에 「+5」·「 5 」를 친다.** `stock_delta: 5` 로 보낸다. 「5개」는 칸 오류다.
   - → Task B-2 `ProductVariants.test` 「재고_조정의_더하기_부호와_앞뒤_공백을_받는다」

---

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리**
  - `git status` 가 깨끗하다.
  - `git branch --show-current` 는 `feat/phase3a2-products` 다(이 계획 커밋 위). rebase·reset 하지 않는다.
- [ ] **Step 2: 번호·의존성**
  - `ls src/back/src/main/resources/db/migration | sort -V | tail -1` 이 `V20__categories.sql` 이다. 이 PR 이 `V21__products.sql` 하나를 더한다.
  - `git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 은 PR 끝까지 비어 있어야 한다.
- [ ] **Step 3: 기준값** — 결정 문서 「Phase 3-A1 구현 결과」의 숫자를 쓴다(`decisions.md:5411-5425`·`:5494`). 다시 재지 않는다.
  - 시험: 셸 355, 백엔드 1194, 프런트 887(66 파일), E2E 85
  - 묶음 크기: `index` 317.93 kB + `useSave` 2.85 kB, `AdminGate` 97.00 kB, `shop` 5.55 kB

---

## 백엔드 — 묶음 A(Task A-1~A-4)

### Task A-1: V21·`product.view`·`Options`·A-501 목록과 A-502 상세 읽기 (스펙 A2-2(순수 부분)·A2-10·A2-11·A2-12, 4절, P3A2-1·5·7(GET)·8(표), 해석 1·2)

**Files:**
- Create
  - `src/back/src/main/resources/db/migration/V21__products.sql`(스펙 4절 SQL 그대로)
  - `src/back/src/main/java/dev/ondolithj/commerce/catalog/Options.java`
  - `src/back/src/main/java/dev/ondolithj/commerce/catalog/ProductsController.java`(package-private — 이 Task 는 GET 둘)
  - 시험: `commerce/catalog/OptionsTest.java`, `commerce/catalog/ProductsApiTest.java`
- Modify
  - `auth/Permission.java:96` — `PRODUCT_MANAGE(…)` 뒤에 `PRODUCT_VIEW("product.view", false, false, true)`(주석 「상품 목록·상세·관리 썸네일(A-501·A-502)」)
  - 시험: 해석 1 표의 A-1 행
- 생성 파일: `src/front/openapi.json`·`src/front/src/shared/api/schema.d.ts`

**Interfaces:**
- Consumes: `CategoriesController.CategoryItem`(같은 패키지), `SiteName.strip`·`error`, `FieldErrors`, `Refused`, `UsersController` 의 `q` 판정 꼴(:181-188 — 200자·NUL·`[\\%_]` 이스케이프), `PagesController.list` 의 `page` 꼴(:131-135)
- Produces
  - `Options`(해석 2)
  - `ProductsController` 의 레코드(「3-A2 에서 정한 것」), `static final String NOT_FOUND`, `static final int PAGE_SIZE`
  - 상세 질의 여섯: 상품(`SELECT … FROM products WHERE id = ?`, 없으면 404), 연결(`ORDER BY category_id`), 옵션(`ORDER BY sort_order`), 조합(`ORDER BY created_at, id`), 사진(`ORDER BY created_at, id`), 카테고리(`CategoriesController.list` 와 같은 SQL). `inOptions` 는 `Options.contains`
  - `ProductsApiTest` 도우미(package-private static, 첫 인자 `AuthFixture f`)
    - `UUID product(AuthFixture f, String slug, int basePrice, boolean visible)` — SQL 로 상품과 `{}` 조합
    - `UUID variant(AuthFixture f, UUID product, String optionValuesJson, int stock, int priceDelta, boolean visible)`
    - `UUID imageRow(AuthFixture f, UUID product)` — 행만, 경로 `products/2026/12/<id>`
    - `long reads(String like)` — `CategoriesApiTest.reads`(:185)와 같은 몸
    - `TestHttp viewer` — `f.sql("INSERT INTO roles (key, name) VALUES ('p3a2_viewer', '시험')")`(`AttachmentsModApiTest.java:52` 꼴)에 `product.view` 하나를 주고, `f.user("viewer@ondolith.test", "p3a2_viewer")` 뒤 `f.loginAs`
  - `ProductsApiTest` 의 권한 표 `static final List<Route> ROUTES` — `record Route(String name, boolean read, Call call)`, `interface Call { HttpResponse<String> send(AuthFixture f, TestHttp http) throws Exception; }`. 행마다 `call` 이 자기 대상(상품·조합·사진)을 SQL 로 새로 심은 뒤 보낸다 — 지우기를 두 주체가 돌려도 둘째가 404 가 되지 않고, 사진 올리기는 png 바이트·`image/png` 로, 사진 경로는 사진 id 로 보낸다. 뒤 Task 가 행을 더한다
  - `@AfterEach` 는 `TRUNCATE products, categories CASCADE` 다(CASCADE 가 연결·옵션·조합·사진 행을 함께 지운다)

- [ ] **Step 1: 실패하는 시험**
  - `OptionsTest`(순수)
    - 「곱은_그룹_순서의_사전순이고_그룹이_없으면_빈_객체_하나」 — 색상[빨강,파랑]·사이즈[S,M] → `{빨강,S},{빨강,M},{파랑,S},{파랑,M}`, 키 순서도 그룹 순. `[]` → `[{}]`
    - 「P3A2_8_칸_검사_표」(`@ParameterizedTest`) — 각 입력과 `errors.options` 문구
      - 그룹 4개, 값 0개·51개, 그룹 안 같은 값, 같은 그룹 이름
      - 이름 51자·`"a\u0001"` → 「그룹 이름 — …」
      - 12 × 42(곱 504) → 「조합이 500개를 넘습니다」. 50 × 10 은 통과
      - NFD `"빨강"`(`Normalizer.normalize("빨강", NFD)`)과 NFC `"빨강"` 한 그룹 → 같은 값
      - `" 빨강 "` → `"빨강"`. 섞인 `"빨​강"` 은 통과(값 그대로)
    - 「포함_판정은_키_집합과_값이_모두_맞을_때만」 — 곱 안 참. 키 하나 빠짐·키 하나 더함·모르는 값은 거짓. 그룹 없음 + `{}` 참, 그룹 있음 + `{}` 거짓
    - 「라벨은_곱_안이면_옵션_순서_곱_밖이면_키_코드_단위_순」 — 그룹 [사이즈, 색상]에서 `{색상:빨강, 사이즈:L}` → `"L / 빨강"`. 곱 밖 `{색상:빨강, 무게:1kg}` → `"1kg / 빨강"`(「무」 U+BB34 < 「색」 U+C0C9). `{}` → `"옵션 없음"`
  - `MigrationTest` 「V21_이_상품_표의_제약과_product_view_를_심는다」 — 스펙 P3A2-1 목록 전부(23514·23505·23503 와 제약 이름), NULL SKU 둘은 들어간다, 키 순서만 바꾼 `option_values` 는 23505, `CASE` 로 감싼 `values` 의 객체 값은 23514 다. 상품이 연결된 카테고리 DELETE 의 실제 SQLState 를 단언으로 고정하고 결과 줄에 적는다. 상품 DELETE 는 네 표의 행을 함께 지운다. `product.view` 는 operator 에만 있다
  - `ProductsApiTest`(`startShop`. 로그인: admin(superuser), 시드 operator, editor, `viewer`, 익명)
    - 「P3A2_7_권한_표」 — `ROUTES` 의 행마다: 익명 401, editor 403, `viewer` 는 `read` 행 200 이고 아니면 403, operator·admin 은 2xx. 이 Task 의 행은 GET 둘이다
    - 「P3A2_5_q_는_이름과_주소의_부분_일치이고_퍼센트와_밑줄은_글자다」 — 이름 「50%_할인」·「500 할인」에서 `q=%_` → 앞 것만
    - 「P3A2_5_q_와_page_의_422」 — `page=0` → `errors.page`, `q` 201자·`%00` → `errors.q`
    - 「P3A2_5_visible_거르기와_51번째_상품의_has_next_와_2쪽」 — SQL 로 `created_at` 을 1초씩 띄운 51개. 1쪽 50개(최신부터)·`has_next` 참, 2쪽 1개·거짓. `visible=true`·`false` 거르기
    - 「P3A2_5_대표_사진은_첫_장이고_판매_중_조합_수와_재고_합은_판매_중지를_뺀다」 — 사진 행 둘(`created_at` 다름) → 앞 것. 조합 판매 중 2개(재고 3·4) + 판매 중지(재고 9) → `variant_count` 2·`stock_total` 7. 사진 없음 → `image_id` null
    - 「P3A2_5_목록은_질의_하나이고_상품_조합_사진_수와_무관하다」 — 상품 1개일 때와 30개(조합·사진 행 포함)일 때 `reads("%FROM products p%")` 증분이 같고 1
    - 「P3A2_5_상세는_질의_여섯이고_categories_는_카테고리_목록과_같은_칸과_차례다」
      - 상세 GET 한 번에 여섯 질의의 글자가 각각 증분 1 이다: `%FROM products WHERE id%`·`%FROM product_categories WHERE%`·`%FROM product_options WHERE%`·`%FROM product_variants WHERE%`·`%FROM product_images WHERE%`·`%FROM categories ORDER BY%`.
      - 조합 1개일 때와 30개일 때 증분이 같다. 전체 `calls` 합은 세션·보안 질의가 섞이므로 보지 않는다.
      - `categories` JSON 은 superuser 의 `GET /api/admin/shop/categories` 의 `items` 와 같다. `viewer` 도 `categories` 를 받는다.
    - 「P3A2_5_상세의_in_options_는_지금_옵션의_곱에_드는지다」 — SQL 로 옵션 색상[빨강]과 조합 `{색상:빨강}`·`{색상:파랑}`·`{}` → 참·거짓·거짓
    - 「P3A2_5_없는_id_와_UUID_가_아닌_경로는_404」
  - 해석 1 표의 A-1 행, `OpenApiFileTest`(경로 둘·`ProductList`·`ProductRow`·`ProductDetail`(`categories` 포함)·`VariantItem`·`ImageItem`·`OptionGroup` 의 칸 snake_case)
- [ ] **Step 2: Red** — `-Dtest='OptionsTest,MigrationTest,ProductsApiTest,MeTest,SystemApiTest,RolesApiTest,LauncherTest'`. Expected: `Options`·`ProductsController` 가 없다(컴파일) → 뼈대 뒤에는 V21 이 없고 판 목록·권한 수가 맞지 않으며 경로가 404 다.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `OpenApiFileTest,GatingTest,CategoriesApiTest,GuardCheckTest`, `gen:api`·`typecheck`. Expected: 실패 0. 결과 줄에 적을 것:
  - 「P3A1_9_shop_기동은_WARN_도_INFO_줄도_없다」가 고치지 않고 지난다 — `product.view` 를 쓰는 처리기가 같은 커밋에 있다
  - RESTRICT SQLState 의 실측
  - 스펙 13절 PostgreSQL 추정 ①②④의 실제
- [ ] **Step 4: 변이** — 없다. 읽기 권한의 Red 는 「P3A2_7_권한_표」가 Step 2 에서 본다. V1 은 쓰기 처리기라 A-2 가 돌린다.
- [ ] **Step 5: 커밋** `상품 1: V21 상품·옵션·조합·카테고리 연결·사진 표와 product.view(operator), 옵션 곱·포함·라벨 순수 함수(NFC), A-501 목록(한 문장)·A-502 상세(질의 여섯, 전체 카테고리)` + ledger 줄

### Task A-2: `Money`·`recordInTx`·상품 만들기·고치기·지우기·카테고리 연결 (스펙 A2-1·A2-5·A2-9, 2.1·2.5(행), 6절, P3A2-2·3·4·6(행)·7(POST 셋)·12(상품), 해석 4~6·10, Review Focus 2)

**Files:**
- Create: `src/back/src/main/java/dev/ondolithj/commerce/Money.java`, 시험 `commerce/MoneyTest.java`
- Modify
  - `shared/OperationLog.java` — 동작 일곱(:36 `CATEGORY_DELETE` 뒤), `recordInTx`, :15 `ponytail:`(해석 5)
  - `commerce/catalog/ProductsController.java` — 만들기·고치기·지우기
  - 시험: `ProductsApiTest`, `auth/ReauthTargetsTest`(해석 10 의 상품 셋), `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task A-1 의 `ProductsController`·`ProductsApiTest` 도우미·`ROUTES`, `Slug.error`, `SiteName`, `CategoriesController.Created`, `OperationLog.record`, `ClientIp.of`, `CommentsController.BAD` 의 정규식 꼴(:59 — `private` 라 같은 글자를 `ProductsController` 에 둔다)
- Produces
  - `Money`(해석 4)
  - `OperationLog.recordInTx` 와 동작 일곱
  - `ResponseEntity<Created> create(@RequestBody ProductInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request)`
  - `ResponseEntity<Void> update(@PathVariable UUID id, @RequestBody ProductUpdate in, Actor, HttpServletRequest)` — 차례는 스펙 2.1 3
  - `ResponseEntity<Void> delete(@PathVariable UUID id, Actor, HttpServletRequest)` — 차례는 스펙 2.5(`stored_path` 를 읽어 두고, 파일 지우기는 A-4 가 더한다)
  - 요약 함수는 6절 형식이다. 바뀐 칸 이름의 차례는 `name`·`slug`·`description`·`base_price`·`is_visible`·`categories` 다

- [ ] **Step 1: 실패하는 시험**
  - `MoneyTest` 「가격_판정_표」
    - `priceError`: `null` → 필수, `1.5` → 정수, `2147483648` → 정수, `-1`(min 0) → 범위, `0`·`2000000000` → 없음. `±2,000,000,000` 은 차액 범위 안
    - `unitPriceError`: (1000, −1000) 없음, (1000, −1001) 있음, (1_999_999_001, 1000) 있음, (2e9, −2e9) 없음 — `long` 셈이라 넘치지 않는다
  - `ProductsApiTest`
    - 「P3A2_2_칸_검사는_422_이고_행이_없다」 — 이름 `""`·201자, 주소 `Abc`·`-a`·`admin`, 설명 20,001자·`"a\u0000"`·`"a\u0001"` → 각 칸. 매번 상품 행 증분 0
    - 「P3A2_2_설명의_줄바꿈과_탭은_저장된다」
    - 「P3A2_2_같은_주소는_409_이고_동시에_만들면_하나만_201」 — `CompletableFuture` 둘
    - 「P3A2_2_만들기_본문의_is_visible_과_id_는_무시되고_새_상품은_숨김이며_빈_조합_하나」 — 조합 `{}` 하나, 재고 0·차액 0·판매 중
    - 「P3A2_3_기본가_경계와_정수」
      - 0·2,000,000,000 은 201
      - −1·`1.5`·만들기의 2,000,000,001 은 422 `errors.base_price`
      - `1000.0`·`1e3`·`"1000"` 의 실제 응답을 단언으로 고정하고 결과 줄에 적는다(R-1)
    - 「P3A2_3_단가_불변식은_판매_중_조합만_보고_DB_가_그대로다」 — 판매 중 차액 −500 이면 기본가 400 은 422 `errors.base_price` 이고 DB 가 그대로다. 같은 조합이 판매 중지면 204. 차액 +1,000 에 1,999,999,001 은 422
    - 「P3A2_4_카테고리_집합을_통째로_바꾸고_없는_카테고리면_422_이고_다른_칸도_그대로」
    - 「P3A2_4_category_ids_가_빠지면_422_필수」(R-19)
    - Review Focus 2 「같은_카테고리_id_가_두_번이면_한_행이다」
    - 「P3A2_4_연결된_카테고리를_지우면_409_이고_두_행이_그대로」
    - 「P3A2_4_그대로인_연결은_잠금을_기다리지_않고_카테고리_지우기는_놓은_뒤_409」(`@Timeout(60)`, 스펙 P3A2-4 경쟁)
      1. 상품 P 에 C 를 연결해 둔다.
      2. 원시 연결 `f.db()` 이 `SELECT … FROM product_categories WHERE product_id = P AND category_id = C FOR UPDATE` 로 그 행을 쥔다.
      3. 상품 저장 `category_ids: [C, D]` 를 `postAsync(…, 5초)` 로 보낸다 → 원시 연결이 쥔 채로 204 다.
      4. 그다음 `POST /api/admin/shop/categories/C/delete` 를 비동기로 보내고 `f.awaitLockWaiters(1)` 로 기다림을 본다.
      5. 원시 연결을 커밋하면 지우기는 409 이고, `(P,C)`·`(P,D)` 가 남는다.
    - 「P3A2_6_지우면_옵션_조합_연결_사진_행이_사라지고_없는_id_는_404」(행만 — 파일은 A-4)
    - 「P3A2_7_권한_표」에 POST 셋(만들기·고치기·지우기)의 행을 더한다
    - 「P3A2_7_성공마다_6절의_행이_남고_거절은_행이_없다」 — `product.create` 요약 `<slug> base_price=<n>`, `product.delete` 요약 `<slug>`, 422·409·404 뒤 증분 0
    - 「P3A2_12_기본가를_바꾸면_요약에_옛값과_새값이_있고_설명_글은_없다」 — `base_price=1000→1200,description`, 설명 글자는 `operation_logs` 어디에도 없다. 같은 본문을 다시 보내면 증분 0
    - 「P3A2_12_product_update_기록이_실패하면_500_이고_기본가가_그대로이며_출력에_이메일이_없다」(`OutputCaptureExtension`)
      - 시험 전용 트리거: `BEFORE INSERT ON operation_logs FOR EACH ROW WHEN (NEW.action = 'product.update')` 가 `RAISE EXCEPTION '%', NEW.actor_email`
      - 500, DB 기본가 그대로, 캡처 출력에 관리자 이메일 0회. `finally` 에서 트리거를 지운다
  - `ReauthTargetsTest` — 해석 10 의 상품 셋(`NOT_TARGETS`·`Ids.product`·`doomedProduct`·`call`)
  - `OpenApiFileTest` — `/api/admin/shop/products/{id}/delete`, 만들기·고치기 응답 집합, `ProductInput`(`name, slug, description, base_price, category_ids` — `is_visible` 없음)·`ProductUpdate`
- [ ] **Step 2: Red** — `-Dtest='MoneyTest,ProductsApiTest,ReauthTargetsTest'`. Expected: `Money` 가 없다 → 뼈대 뒤에는 POST 가 404·405 이고 분류 키가 없다.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `OpenApiFileTest,CategoriesApiTest,OperationLogTest`, `gen:api`·`typecheck`. Expected: 실패 0. 결과 줄에 적을 것:
  - R-1 의 실제 동작
  - 경쟁 시험이 고정한 사실(그대로인 연결은 기다리지 않는다 — 스펙 13절)
- [ ] **Step 4: 변이**(하나씩, 되돌린 뒤 `cmp`)
  - V1 `create` 의 `@AdminPermission(PRODUCT_MANAGE)` → `PRODUCT_VIEW` → 「P3A2_7_권한_표」 Red(`viewer` 의 만들기 403 자리 201)
  - V7(상품 쪽) `update` 의 `Money.unitPriceError` 호출 빼기 → 「P3A2_3_단가_불변식은…」 Red(422 자리 204)
  - V8 `create` 의 `base_price` 상한 판정 빼기(`priceError` 를 `Long.MAX_VALUE` 로) → 「P3A2_3_기본가_경계와_정수」 Red(422 자리 500)
- [ ] **Step 5: 커밋** `상품 2: 금액 판정 Money(정수·범위·단가), 같은 트랜잭션 작업 로그 recordInTx(원인 뗀 예외), 상품 만들기·고치기·지우기(새 상품은 숨김·빈 조합 하나, 고치기는 상품 행 잠금 아래 단가 판정), 카테고리 연결은 빠진 것만 지우고 새 것만 넣기` + ledger 줄

### Task A-3: 옵션 저장·조합 저장·잠금 순서 (스펙 A2-2~A2-4·A2-8·A2-9, 2.2·2.3, P3A2-7(POST 둘)·8~13, 해석 2·3·10)

**Files:**
- Create: `src/back/src/main/java/dev/ondolithj/commerce/catalog/VariantsController.java`(package-private), 시험 `commerce/catalog/VariantsApiTest.java`
- Modify: 시험 `ProductsApiTest`(`ROUTES` 두 행), `ReauthTargetsTest`(해석 10 의 옵션·조합), `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: `Options`, `Money`, `OperationLog.recordInTx`·`PRODUCT_OPTIONS`·`PRODUCT_VARIANT_UPDATE`, `ProductsController.NOT_FOUND`, `ProductsApiTest` 도우미, `AuthFixture.awaitLockWaiters`·`db()`
- Produces
  - `ResponseEntity<Void> options(@PathVariable UUID id, @RequestBody OptionsInput in, Actor, HttpServletRequest)` — 차례는 스펙 2.2 1~8
  - `ResponseEntity<Void> variants(@PathVariable UUID id, @RequestBody VariantsInput in, Actor, HttpServletRequest)` — 차례는 스펙 2.3 1~6
  - 둘 다 트랜잭션 첫 문장이 `SELECT … FROM products WHERE id = ? FOR NO KEY UPDATE` 다
  - 조합 잠금은 `SELECT id, option_values, sku, barcode, price_delta, stock, is_visible FROM product_variants WHERE product_id = ? AND id = ANY(?) ORDER BY id FOR NO KEY UPDATE` 다. 갱신은 행마다 id 순이고, `stock = stock + ?` 한 문장이다
  - 23505 는 `product_variants_sku_key`·`_barcode_key` 로, 23514 는 `product_variants_stock_check` 로 가른다. 그 밖의 무결성 오류는 500 그대로다
  - 옵션 저장의 행 수 판정은 넣은 뒤 `SELECT count(*) FROM product_variants WHERE product_id = ?` > `Options.MAX_ROWS` 면 `FieldErrors` 로 되돌린다. `Options.MAX_ROWS` 위에 `// ponytail: 조합은 지우지 않아(판매 중지만) 이름 바꾸기마다 최대 500행이 쌓인다 — 2,000 에 닿은 상품은 새 조합을 만드는 옵션 저장을 못 한다. 3-C 가 주문이 가리키지 않는 판매 중지 조합의 지우기를 더할 때 올린다(R-21)` 를 단다
  - 「바뀐 것이 있는 행」의 판정은 `stock_delta != 0`·차액·SKU·바코드·판매 중지 가운데 하나가 다른 것이다. 그런 행마다 `recordInTx(PRODUCT_VARIANT_UPDATE, <조합 id>, <slug> <Options.label> <바뀐 것>)` 다

- [ ] **Step 1: 실패하는 시험** — `VariantsApiTest`(`startShop`, `@AfterEach` `TRUNCATE products, categories CASCADE`)
  - 옵션
    - 「P3A2_8_옵션_칸_검사는_422_이고_아무것도_쓰지_않는다」 — 그룹 4개·12 × 42·NFD/NFC 같은 값·그룹 있는 상품을 `[]` 로 → `errors.options`, 옵션·조합 행 그대로(나머지 경우는 `OptionsTest`)
    - 「P3A2_9_2x2_를_넣으면_판매_중_넷이_생기고_빈_조합은_판매_중지」
    - 「P3A2_9_같은_저장을_다시_해도_id_와_재고가_같다」
    - 「P3A2_9_값을_빼면_그_조합이_판매_중지되고_다시_넣어도_그대로」 — 재고는 남는다
    - 「P3A2_9_그룹_이름을_바꾸면_옛_조합은_판매_중지_새_조합은_재고_0」
    - 「P3A2_9_조합_행이_2000_을_넘는_옵션_저장은_422_이고_아무것도_바뀌지_않는다」 — 행 수는 **`{}` 를 포함한 총수**다(`product()` 도우미가 `{}` 를 넣는다). SQL 로 `{"x":"n"}` 꼴 조합을 1,499행 더해 총 1,500행. 새 조합 500개(색상 50 × 사이즈 10) 저장 → 204·총 2,000행. 다른 상품에 1,500행을 더해 총 1,501행이면 같은 저장 → 422 「조합이 상품마다 2,000개를 넘습니다…」, 옵션·판매 중지·행 수 그대로
  - 조합
    - 「P3A2_10_재고는_증감이고_모자라면_422_이며_같은_요청의_다른_행도_그대로」 — +5 → 5, 이어서 [행1 +1, 행2 −6] → 422 `variants.<행2>.stock_delta` 「재고가 부족합니다. 현재 재고: 5」, 행1 그대로
    - 「P3A2_10_stock_칸이_실리면_null_이어도_422」 — `"stock": 5`·`"stock": null` → 422 `variants.<id>.stock`(해석 3)
    - 「P3A2_10_stock_delta_의_소수와_1e400_은_422_이고_null_은_0」 — `1.5`·`1e400` → 422 `variants.<id>.stock_delta`, 재고 그대로. `"stock_delta": null` → 204, 재고 그대로
    - 「P3A2_10_SKU_바코드는_앞뒤_공백을_떼고_빈_값은_NULL_이며_겹치면_409」 — 65자·`"a\u0001"` 422. 다른 상품의 바코드 → 409 「이미 쓰이는 바코드입니다」, SKU → 「이미 쓰이는 SKU 입니다」
    - 「P3A2_10_SKU_를_맞바꾸면_409_이고_두_행이_그대로」(A2-4)
    - 「P3A2_10_다른_상품의_조합_id_는_404」
    - 「P3A2_10_판매_중_단가가_0_아래면_422」 — 기본가 1,000·차액 −1,001
    - 「P3A2_10_옵션에서_빠진_조합을_판매_중으로_되돌리면_422_재고와_SKU_는_고칠_수_있다」(R-5)
    - 「P3A2_10_행_501개_같은_id_두_번_hidden_빠짐은_422」(R-19)
  - 경쟁·잠금
    - 「P3A2_11_원시_연결이_조합을_쥔_동안_더하기_둘과_판매_차감이_모두_반영된다」(`@Timeout(90)`)
      1. 처음 재고 10. 원시 연결에 `SET lock_timeout = '20s'` 을 걸고 그 조합을 `FOR NO KEY UPDATE` 로 쥔다.
      2. HTTP `+5` 둘을 보내고 `awaitLockWaiters(2)` 로 기다림을 본다.
      3. 원시 연결이 `stock = stock - 3` 뒤 커밋한다.
      4. 둘 다 204 이고 최종 재고는 17 이다.
    - 「P3A2_13_상품_행을_쥔_동안_고치기_옵션_조합_저장이_상품_행에서_기다린다」 — 원시 연결이 상품 행을 `FOR UPDATE` 로 쥔다 → 셋을 보낸다 → `awaitLockWaiters(3)`. `pg_locks` 에서 셋이 그 `products` 행의 튜플 잠금(또는 쥔 트랜잭션 id)을 기다린다 → 놓으면 셋이 2xx
    - 「P3A2_13_조합_저장이_먼저_기다리고_고치기가_둘째면_고치기는_422_이고_단가가_0_이상이다」(스펙 P3A2-13 경쟁, V11)
      1. 기본가 1,000, 판매 중 조합 하나(차액 0). 원시 연결이 상품 행을 `FOR UPDATE` 로 쥔다.
      2. 조합 저장(차액 −500)을 보내고 `awaitLockWaiters(1)`, 고치기(기본가 400)를 보내고 `awaitLockWaiters(2)`.
      3. 원시 연결을 커밋한다.
      4. 조합 204, 고치기 422 `errors.base_price`, DB 기본가 1,000·차액 −500 이다.
  - 기록
    - 「P3A2_12_재고_조정_요약에_증감과_결과가_있고_SKU_값은_없다」 — `stock=+5→5`, SKU 를 바꾸면 요약에 `sku`(값 없음). 바뀐 것 없는 저장은 증분 0
    - 「P3A2_12_조합_기록이_실패하면_500_이고_재고와_차액이_그대로이며_출력에_이메일이_없다」(A-2 의 트리거 꼴, `product.variant_update`)
    - 「P3A2_12_옵션_기록이_실패해도_204_이고_조합이_바뀐다」(트리거 `product.options` — 커밋 뒤 기록)
  - `ProductsApiTest` `ROUTES` 에 옵션·조합 두 행. `ReauthTargetsTest` 의 옵션·조합(해석 10). `OpenApiFileTest` 경로 둘·`OptionsInput`·`VariantsInput`·`VariantEdit`(`id, sku, barcode, price_delta, stock_delta, hidden` — `stock` 없음)
- [ ] **Step 2: Red** — `-Dtest='VariantsApiTest,ProductsApiTest,ReauthTargetsTest'`. Expected: 경로 404.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `OpenApiFileTest`, `gen:api`·`typecheck`. Expected: 실패 0. 결과 줄에 적을 것:
  - 해석 3 의 Jackson 동작(`NullNode` 여부)
  - 스펙 13절 「`ORDER BY id FOR NO KEY UPDATE`」는 같은 상품 안에서 상품 행이 줄을 세운다는 사실로 갈음한다
- [ ] **Step 4: 변이**(하나씩)
  - V5 조합 쓰기를 「잠금 앞에서 읽은 재고 + delta 를 `SET stock = ?`」로 → P3A2-11 Red(17 자리 20)
  - V6 조합의 `recordInTx` 를 커밋 뒤 `record` 로 → 「P3A2_12_조합_기록이_실패하면…」 Red(500 자리 204)
  - V7(조합 쪽) `variants` 의 `Money.unitPriceError` 빼기 → 「P3A2_10_판매_중_단가가…」 Red
  - V9 `stock` 칸 거절 빼기 → 「P3A2_10_stock_칸이…」 Red
  - V10 잠금·갱신 문장의 `product_id = ?` 빼기 → 「P3A2_10_다른_상품의_조합_id_는_404」 Red
  - V11 `ProductsController.update` 의 `FOR NO KEY UPDATE` 빼기 → 「P3A2_13_조합_저장이_먼저…」 Red(422 자리 204, 단가 −100)
- [ ] **Step 5: 커밋** `상품 3: 옵션 저장(값의 곱으로 서버가 조합, 빠진 조합은 판매 중지, 상품당 조합 2,000), 조합 저장(재고는 증감 한 문장·절대값 칸 거절, id 순 잠금, SKU·바코드 409), 가격·재고의 같은 트랜잭션 기록, 고치기와 조합 저장은 상품 행에서 줄을 선다` + ledger 줄

### Task A-4: 사진·처리 자리 나누기·요청 크기와 한도 예외·백엔드 전체 (스펙 A2-6·A2-7·A2-14, 2.4·2.5(파일), P3A2-6(파일)·7(사진)·13(사진)·14~19·26, 해석 7·8·10)

**Files:**
- Create: `src/back/src/main/java/dev/ondolithj/commerce/catalog/ProductImagesController.java`(package-private), 시험 `commerce/catalog/ProductImagesApiTest.java`
- Modify
  - `shared/PhotoStore.java`(해석 7), `ops/MediaController.java`(위임)
  - `shared/RequestSizeLimit.java`, `auth/AdminRateLimitFilter.java`(해석 8)
  - `commerce/catalog/ProductsController.java` — `delete` 가 커밋 뒤 `photos.remove(paths)`
  - 시험: `ProductsApiTest`(`ROUTES` 세 행), `RequestSizeLimitTest`, `auth/RateLimitTest`, `commerce/GatingTest`, `ReauthTargetsTest`(해석 10 의 사진 둘), `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: `PhotoStore`(해석 7), `MediaUploadController.upload` 의 매개변수 꼴(`@Parameter(hidden = true) @RequestHeader(value = "Content-Type", required = false) String type`, `@Parameter(hidden = true) InputStream body` — `consumes` 없음), `AttachmentsController` 의 「행 잠금 안의 count」 꼴(:94·:244-252), `RateLimitTest.withinOneWindow`·`problem429`, `ReauthTargetsTest.png()`
- Produces
  - `ResponseEntity<Created> upload(@PathVariable UUID id, String type, InputStream body, Actor, HttpServletRequest)` — 스펙 2.4 표의 0~6
  - `ResponseEntity<Void> delete(@PathVariable UUID id, Actor, HttpServletRequest)` — `/api/admin/shop/images/{id}/delete`
  - `ResponseEntity<Resource> adminThumb(@PathVariable UUID id)` — `@AdminPermission(PRODUCT_VIEW)`
  - `ResponseEntity<Resource> image(@PathVariable UUID id)`, `ResponseEntity<Resource> thumb(@PathVariable UUID id)` — `@PublicApi`, 질의마다 `AND p.is_visible`
  - `ProductImagesApiTest` 도우미 `UUID photo(AuthFixture f, UUID product)` — SQL 행 + `f.uploads` 아래 파일 둘(작은 png 바이트, 0600). `@AfterEach` 는 `TRUNCATE products, categories CASCADE` 와 `f.uploads.resolve("products")` 폴더 지우기다(파일 수 단언이 앞 시험의 파일을 세지 않게)

- [ ] **Step 1: 실패하는 시험**
  - `ProductImagesApiTest`(`startShop`)
    - 「P3A2_14_jpg_png_는_201_이고_행_하나와_0600_파일_둘」 — 경로 `products/YYYY/MM/<id>`·`-thumb`, POSIX 권한 `rw-------`
    - 「P3A2_14_gif_선언은_415_이고_10MiB_넘으면_413」
    - 「P3A2_14_없는_상품은_404_이고_본문을_읽지_않는다」 — `RequestSizeLimitTest` :275 의 「본문을 읽지 않는다」 꼴
    - 「P3A2_14_10장_뒤_11번째는_409_이고_행과_파일이_늘지_않는다」
    - 「P3A2_14_상품_행을_쥔_동안_올리고_상품을_지우면_404_이고_남는_파일이_없다」(V4)
      1. 원시 연결이 상품 행을 `FOR UPDATE` 로 쥔다.
      2. 올리기를 비동기로 보내고 `awaitLockWaiters(1)`.
      3. 원시 연결이 `DELETE FROM products WHERE id = ?` 뒤 커밋한다.
      4. 404 이고 `products/` 아래 파일이 0 이다.
    - 「P3A2_15_9장에_동시_둘이면_201_하나_409_하나이고_행_10_파일_20」
    - 「P3A2_13_상품_행을_쥔_동안_사진_넣기도_상품_행에서_기다린다」
    - 「P3A2_16_공개_상품의_사진과_썸네일은_200_이고_헤더가_media_와_같다」 — `Content-Type` 은 행 값이다. `Content-Disposition: inline`, `Cross-Origin-Resource-Policy: same-origin`, `Cache-Control` 에 `no-store`
    - 「P3A2_16_숨긴_상품은_공개_본_사진과_썸네일_둘_다_404_이고_없는_id_와_같은_바이트」(V2 둘)
    - 「P3A2_16_관리_썸네일은_숨긴_상품도_200_익명_401_editor_403」(V12)
    - 「P3A2_16_상품_사진_id_로_api_media_는_404」
    - 「P3A2_17_사진을_지우면_파일_둘이_사라지고_다시_지우면_404_남은_첫_장이_대표」
    - 「P3A2_6_상품을_지우면_사진_파일도_사라진다」
    - 「P3A2_7_성공마다_6절의_행이_남고_거절은_행이_없다」 — `product.image_add`·`product.image_delete` 요약 `<slug>`, 415·413·409·404 뒤 증분 0
  - `ProductsApiTest` `ROUTES` 에 사진 올리기·지우기·관리 썸네일(`read` 참)
  - `RequestSizeLimitTest` 「P3A2_18_상품_사진_경로의_정확한_꼴만_10MiB_이고_변형은_1MiB」 — :257 첨부 시험의 꼴. 끝 `/`, `;x`, 대문자 UUID, `products/x/images`, GET, `…/images/1` → 2 MiB 본문 413(V3)
  - `RateLimitTest`(P3A2-26, `withinOneWindow` 로 감싼다)
    - 기동은 둘 다 같다: `AuthFixture f = new AuthFixture(); f.pg.start(); TestShop.mark(f.pg.getJdbcUrl(), f.pg.getUsername(), f.pg.getPassword()); f.startWith(false)` — 기본 한도
    - 「관리_썸네일_GET_은_관리자_한도를_세지_않아_사진_있는_상품_50개_목록을_두_번_열어도_429_가_없다」
      1. 상품 50개에 사진을 하나씩 SQL·파일로 심고, operator 로 로그인한다.
      2. 목록 GET(200, 50행) 뒤 행마다 `GET /api/admin/shop/images/<image_id>/thumb`(200)을 낸다. 이것을 두 번 한다.
      3. 이어서 목록 GET 58번이 200 이고, 59번째가 `problem429` 다.
    - 「관리자_한도에서_빠지는_것은_관리_썸네일_GET_하나뿐이다」(V13)
      1. 같은 기동에서 사진 하나를 심고 operator 로 로그인한다.
      2. 다음을 차례로 돌려 60번 보낸다: `GET …/images/<uuid>`, `GET …/<uuid>/thumb/`, `GET …/<대문자 UUID>/thumb`, `GET …/<uuid>/thumb/x`, `POST …/<uuid>/thumb`(CSRF 포함), `GET /api/admin/shop/products`. 모두 429 가 아니다.
      3. 61번째는 `problem429` 다. 그 뒤에도 `GET …/<uuid>/thumb` 은 200 이다.
  - `GatingTest` 「P3A2_19_cms_에서_상품_목록과_공개_사진은_404_이고_몸은_경로_치환_뒤_지어낸_경로와_같다」 — 「P3A1_2_…」 꼴. shop 에서는 401 / 404(「사진을 찾을 수 없습니다」)
  - `ReauthTargetsTest` 사진 둘(해석 10). `OpenApiFileTest` 경로 다섯(응답 집합은 「3-A2 에서 정한 것」), 이미지 응답의 미디어 형은 `MediaController` 꼴
- [ ] **Step 2: Red** — `-Dtest='ProductImagesApiTest,ProductsApiTest,RequestSizeLimitTest,RateLimitTest,GatingTest,ReauthTargetsTest'`. Expected: 경로 404, 상품 사진 경로 1 MiB, 썸네일 GET 도 세어 429.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `MediaApiTest,BoardMediaApiTest,PhotoTest,BoardReadMatrixTest,OpenApiFileTest`, `gen:api`·`typecheck`. Expected: 실패 0. **「바뀌지 않는다」 넷은 시험 파일을 고치지 않고 지난다**(`git diff -- <그 넷>` 빈 값을 결과 줄에 적는다).
- [ ] **Step 4: 변이**(하나씩)
  - V2a·V2b 공개 본 사진 질의에서, 또 따로 썸네일 질의에서 `AND p.is_visible` 빼기 → 「P3A2_16_숨긴_상품은…」 Red(각각)
  - V3 `PRODUCT_IMAGES.matcher(uri).matches()` → `find()` → P3A2-18 Red(`…/images/1` 413 자리 통과)
  - V4 넣기 콜백의 상품 행 잠금 빼기(`count` 만) → 「P3A2_14_상품_행을_쥔_동안…」 Red(404 자리 500)
  - V12 `adminThumb` 의 표시를 `@RequiresPermission(ADMIN_ACCESS)` 로 → 「P3A2_16_관리_썸네일은…」 Red(editor 403 자리 200)
  - V13a `ADMIN_THUMB.matcher(…).matches()` → `find()`, V13b `"GET".equals(…)` 조건 빼기 → 「관리자_한도에서_빠지는_것은…」 Red(각각 — 61번째 429 자리 다른 코드)
- [ ] **Step 5: 커밋** `상품 4: 사진 처리 자리 나누기(store 콜백·serve·remove, 기존 사진 동작 그대로), 상품 사진 올리기·지우기·서빙(숨긴 상품은 공개 404, 관리 썸네일 따로), 요청 크기 예외 한 행, 관리 썸네일 GET 의 관리자 한도 예외(날 URI 정확 일치), 상품 지우기의 파일 정리` + ledger 줄
- [ ] **Step 6: (묶음 A 끝) 셸 + 백엔드 전체**
  - `for t in tests/*.test.sh; do bash "$t" || exit 1; done`
  - `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test`
  - Expected: 실패 0. 숫자를 적는다(기준 1194 + 새 시험). 해석 1 표 밖의 실패는 고치기 전에 멈추고 보고한다. Testcontainers 잔여 0 을 확인한다.

---

## 프런트·마감 — 묶음 B(Task B-1~B-2)

### Task B-1: 셸의 상품 화면 셋·A-501 목록·A-502 기본 정보 (스펙 A2-13, 5.1~5.3, P3A2-20·21, 해석 12, Review Focus 1)

**Files:**
- Create: `src/front/src/features/admin/shop/ProductsPage.tsx`·`ProductsPage.test.tsx`, `ProductEditPage.tsx`·`ProductEditPage.test.tsx`
- Modify
  - `features/admin/AdminLayout.tsx` — `path` 리터럴에 `"shop/products" | "shop/products/new" | "shop/products/:id"`, `perm` 에 `"product.view"`, 스펙 5.1 의 세 행(목록은 「카테고리」 행 앞, 둘은 `menu: false` 행들 끝)
  - `features/admin/shop/index.tsx` — `SCREENS` 에 `products: ProductsPage`, `productNew: ProductEditPage`, `product: ProductEditPage`
  - `features/admin/shop/CategoriesPage.tsx` — `tree` 를 export, `export const VIEW_HINT`, `can["product.view"] !== true` 면 `<p>` 안내 한 줄
  - `features/admin/OplogPage.tsx:11` — `ACTIONS` 에 일곱(스펙 6절 이름표)
  - 시험: `CategoriesPage.test.tsx`, `OplogPage.test.tsx`, `features/auth/AdminGate.test.tsx`

**Interfaces:**
- Consumes(`schema.d.ts`): `ProductList`·`ProductRow`·`ProductDetail`·`CategoryItem`·`ProductInput`·`ProductUpdate`·`Created`. `useSave`·`SaveAlert`·`LoadFailure`·`ConfirmButton`·`useFocusOnMount`·`useMe().can`, `PagesPage` 의 `?page=` 꼴
- Produces
  - `export function ProductsPage()` — 쿼리 키 `["admin", "shop", "products", { page, q, visible }]`
  - `export function ProductEditPage()` — `useParams().id` 가 없으면 새 상품이다. 쿼리 키 `["admin", "shop", "product", id]`
  - `export function tree(items: CategoryItem[]): { roots: Node[]; flat: Node[] }`(`CategoriesPage`)
  - `export const VIEW_HINT = "상품 목록과 편집 화면을 열려면 「상품 보기」(product.view) 권한도 있어야 합니다"`(`CategoriesPage`)
  - `export function won(n: number): string` — `Intl.NumberFormat("ko-KR")` + 「원」(`ProductEditPage`)
  - `export function wholeText(min: number, max: number)`: zod 문자열 꼴(해석 12)(`ProductEditPage`)
  - 편집 화면은 기본 정보 폼만 그린다. 옵션·조합·사진 칸은 B-2 가 같은 화면에 붙인다

- [ ] **Step 1: 실패하는 시험**
  - `ProductsPage.test`
    - 「P3A2_20_이름은_편집_링크이고_기본가는_원_단위_쉼표」 — `/admin/shop/products/<id>`, 「12,000원」
    - 「P3A2_20_판매_중_재고_합_0_이면_품절_판매_중_조합이_없으면_판매할_조합_없음」
    - 「P3A2_20_has_next_면_다음이_있고_검색과_공개_선택이_주소에_실린다」 — `?q=셔츠&visible=false&page=2`
    - 「P3A2_20_product_manage_가_없으면_새_상품_링크가_없다」
    - 「대표_썸네일은_관리_썸네일_주소이고_alt_는_빈_값」 — `image_id` null 이면 `img` 가 없다
  - `ProductEditPage.test`
    - 「P3A2_21_새_상품_201_이면_편집_주소로_간다」 — 몸에 `is_visible` 키가 없다
    - 「P3A2_21_카테고리_체크박스는_트리_순서로_들여_그리고_보낸_집합이_category_ids」
    - 「P3A2_21_편집_화면은_카테고리_GET_을_부르지_않고_상세의_categories_로_그린다」
    - 「P3A2_21_기본가_음수와_소수는_칸_오류이고_서버_422_base_price_는_칸_옆」
    - Review Focus 1 「기본가의_쉼표는_떼고_보내고_지수와_소수는_칸_오류」 — 「12,000」 → `base_price: 12000`, 「1e3」·「1.5」 → 「정수로 입력하세요」
    - 「P3A2_21_product_manage_가_없으면_입력이_꺼지고_저장_단추가_없다」 — `fieldset` `disabled`, 지우기 단추 없음
    - 「P3A2_21_view_없이_manage_만이면_안내_한_줄이고_201_뒤_편집으로_가지_않는다」 — `VIEW_HINT` 글자, 성공 알림, 주소 그대로
    - 「P3A2_21_이름_b_태그는_글자다」
    - 「지우기는_확인_뒤_보내고_204_면_목록으로」
  - `CategoriesPage.test` 「product_view_가_없으면_안내_한_줄」
  - `OplogPage.test` 「상품_동작_일곱의_이름표」 — 상품 추가·상품 수정·조합 수정·상품 삭제·상품 옵션 저장·상품 사진 추가·상품 사진 삭제
  - `AdminGate.test` 「P3A2_shop_이면_상품_목록이_뜨고_메뉴의_상품은_카테고리_앞이다」
- [ ] **Step 2: Red** — `cd src/front && nice -n 19 npx vitest run src/features/admin/shop/ProductsPage.test.tsx src/features/admin/shop/ProductEditPage.test.tsx src/features/admin/shop/CategoriesPage.test.tsx src/features/admin/OplogPage.test.tsx src/features/auth/AdminGate.test.tsx`. Expected: 모듈 없음·메뉴 없음·이름표 없음.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `src/features/admin/AdminLayout.test.tsx`, `npm run typecheck`, `bash tests/html-sinks.test.sh`. Expected: 실패 0. html-sinks 예외 표는 바뀌지 않는다. 변이는 없다(화면 게이트 — 막는 것은 서버).
- [ ] **Step 4: 커밋** `상품 5: 관리자 셸에 상품 화면 셋(shop chunk 표), A-501 상품 목록(검색·공개 거르기·품절 글자·대표 썸네일), A-502 기본 정보 폼(카테고리 트리 체크박스·읽기 전용·product.view 없는 역할 안내), 작업 로그 이름표 일곱` + ledger 줄

### Task B-2: ▶ 옵션·조합·사진 칸·E2E·빌드 출력·문서·전체 시험 (스펙 5.4·5.5, P3A2-22~25, 해석 9·11, Review Focus 3·4·5)

**Files:**
- Create
  - `src/front/src/features/admin/shop/ProductOptions.tsx`·`.test.tsx`, `ProductVariants.tsx`·`.test.tsx`, `ProductImages.tsx`·`.test.tsx`
  - `src/front/e2e/shop-products.spec.ts`
- Modify
  - `features/admin/shop/ProductEditPage.tsx` — 편집 화면에 칸 셋(`h3`)
  - `docs/decisions.md`, `docs/appendix-a.md`, `docs/appendix-b.md`, 스펙(Step 5)

**Interfaces:**
- Consumes: B-1 의 `ProductDetail` 쿼리 키·`wholeText`·`won`·`VIEW_HINT`, `schema.d.ts` 의 `OptionsInput`·`VariantsInput`·`VariantEdit`, `PageEditPage.tsx:248` 의 올리기 꼴(`bodySerializer: (b) => b`, `Content-Type: file.type`), E2E `installSite`·`loginAdmin`·`watch`(`stack.ts`)·`adminPost`(`mailbox.ts:125`)
- Produces
  - `ProductOptions({ product }: { product: ProductDetail })`, `ProductVariants({ product })`, `ProductImages({ product })`
  - 셋 다 성공하면 `["admin", "shop", "product", id]` 를 무효로 한다. 각 칸은 `useSave` 를 하나씩 쓴다
  - `export function label(groups: OptionGroup[], values: Record<string, string>): string`(`ProductVariants` — 서버 `Options.label` 과 같은 규칙)

- [ ] **Step 1: 실패하는 시험**
  - `ProductOptions.test`
    - 「P3A2_22_그룹이_셋이면_더하기가_꺼지고_이유_글자」
    - 「P3A2_22_값은_줄_단위로_보낸다」 — 쉼표가 든 값 「빨강, 진한」은 값 하나다
    - Review Focus 3 「빈_줄과_앞뒤_공백은_값으로_보내지_않는다」
    - 「저장은_확인_대화의_문장_뒤_보내고_errors_options_는_칸_위」 — 스펙 5.4 의 확인 문장
  - `ProductVariants.test`
    - 「P3A2_22_바뀐_행만_보내고_재고_조정_3_은_stock_delta_3_이며_stock_키가_없다」
    - 「P3A2_22_errors_variants_id_barcode_는_그_행_칸_옆」
    - 「P3A2_22_옵션에서_빠진_조합은_details_안이고_판매_중지_칸이_꺼지며_라벨은_키_정렬_순」
    - 「P3A2_22_연결_실패와_503_뒤에는_다시_읽고_조정_칸이_비며_확인하지_못했다는_알림」(해석 9) — 상세 GET 이 한 번 더 불린다
    - 「P3A2_22_409_와_422_뒤에는_조정_칸이_남는다」
    - 「단가는_기본가_더하기_차액이고_재고_0_판매_중이면_품절」
    - Review Focus 5 「재고_조정의_더하기_부호와_앞뒤_공백을_받는다」 — 「+5」·「 5 」 → 5, 「5개」 → 칸 오류
  - `ProductImages.test`
    - 「P3A2_23_세_장은_차례로_보내고_둘째_415_면_파일_이름_알림_뒤_셋째를_보낸다」 — 둘째 요청은 첫째 응답 뒤
    - 「P3A2_23_첫_장에_대표_글자_10장이면_입력이_꺼지고_이유_글자」
    - Review Focus 4 「9장에서_세_장을_고르면_첫_장만_올라가고_나머지_둘은_10장_문구」
    - 「alt_는_상품_이름_사진_n」
- [ ] **Step 2: Red** — `npx vitest run src/features/admin/shop/ProductOptions.test.tsx src/features/admin/shop/ProductVariants.test.tsx src/features/admin/shop/ProductImages.test.tsx`. Expected: 모듈 없음.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `src/features/admin/shop/ProductEditPage.test.tsx`, `npm run typecheck`, `bash tests/html-sinks.test.sh`. Expected: 실패 0. 변이는 없다.
- [ ] **Step 4: 빌드 출력(P3A2-24)과 E2E(P3A2-25)**
  - `cd src/front && nice -n 19 npm run build` 뒤 다음을 본다.
    - 표지 셋(`api/admin/shop/products`·「조합 표」·「옵션 그룹은 3개까지입니다」)을 `grep -l` 하면 `shop-*.js` 하나에만 있다.
    - 「larger than 500 kB」 는 0줄이다.
    - `index`·`useSave`·`AdminGate`·`shop` 크기를 적는다.
    - 예산(스펙 5.5)은 셋이다: `shop` ≤ 35 kB, `index`·`AdminGate` 에 표지 0, `AdminGate` 증가 ≤ +1 kB. 넘으면 단언을 줄이지 않고 멈춰 보고한다.
  - `e2e/shop-products.spec.ts` 하나 — 「쇼핑몰 관리자가 카테고리와 상품을 만들고, 옵션으로 조합 넷을 만들어 재고를 더하고, 사진을 올려 대표로 보며, 숨김일 때 공개 사진은 404 이고 공개로 바꾸면 200 이며, 작업 로그에 조합 수정이 있고, 320px 에서 가로 스크롤이 없다」
    - 해석 11 로 shop 전환
    - 카테고리 「옷」 → 새 상품 「E2E 셔츠」(`e2e-shirt`, 12000, 옷) → 편집 주소
    - 옵션 「색상」 빨강·파랑, 「사이즈」 S·M → 확인 → 조합 표 넷
    - 「빨강 / S」 재고 조정 5 → 저장 → 표의 재고 5
    - 사진 한 장(작은 png, `setInputFiles`) → 「대표」
    - 공개 `GET /api/shop/images/<id>` 404 → 공개 체크 후 저장 → 200(`page.request`)
    - `/admin/oplog` 에 「조합 수정」
    - 320px 에서 `/admin/shop/products`·편집 화면의 `scrollWidth - clientWidth ≤ 0`, 조합 표 상자는 `role="region"`. CSP 예외 없음(`guard.check()`)
  - 실행: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B -DskipTests package` 뒤 `cd src/front && nice -n 19 npx playwright test e2e/shop-products.spec.ts e2e/shop-gating.spec.ts e2e/admin.spec.ts`. Expected: 실패 0
- [ ] **Step 5: 문서 정정**
  - 스펙 P3A2-1~26 끝에 「결과(3-A2): <시험 이름>」 한 줄씩 단다.
  - 13절 미확인(Jackson 숫자·`JsonNode`, PostgreSQL ①~④, `ON CONFLICT` 잠금, 같은 트랜잭션 연결, 묶음 크기)의 실제 결과를 적는다.
  - 부록 A FR-601·602·615(나머지)·627·706(일부) 행과 부록 B A-501~503·P-306 행을 고친다.
- [ ] **Step 6: 결정 문서** — `## Phase 3-A2 구현 결과 (<날짜>)` 절을 「Phase 3-A1 구현 결과」 뒤에 둔다. 담는 것:
  - 기본 사실: Task 별 커밋, 마이그레이션 `V21__products.sql` 하나, 새 의존성 없음(`git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 빈 값)
  - 스펙 R-1~R-22 와 이 계획 Ruling 후보 1·2 의 실제 결과
  - 바뀐 기존 시험: 해석 1 의 표, 그리고 `git diff main...HEAD --numstat` 으로 삭제 줄이 있는 시험 파일 전부
  - 변이 결과: V1~V13(V2·V13 은 둘씩) — Task 별 개수, 처음부터 Green 이던 것
  - 수치: 시험 숫자와 묶음 크기(3-A1 값과 견준다)
  - 대조: P3A2-1~26, Review Focus 다섯, 스펙 7절 대조표 행
  - 최종 보고 항목(스펙 12절): R-3·R-4·R-6·R-10·R-13·R-22
- [ ] **Step 7: 전체 시험·빌드**
  - `nice -n 19 mise run test`, `nice -n 19 mise run e2e`(jar 를 이 브랜치에서 다시 빌드), `cd src/front && nice -n 19 npm run build`
  - 셸·백엔드·프런트·E2E 의 통과·실패 숫자를 적는다. 기준은 셸 355, 백엔드 Task A-4 Step 6 의 숫자, 프런트 887, E2E 85 다.
  - 백엔드는 `git diff --stat <Task A-4 커밋> -- src/back` 이 비어 있으면 다시 돌리지 않고 그 사실을 적는다. 못 돌린 것은 「미실행」과 이유를 적는다.
  - 계획에 없던 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.
- [ ] **Step 8: 공개 점검** — `bash scripts/check-public.sh $(git diff --name-only main...HEAD)` 가 exit 0 이고 `git config user.email` 이 noreply 다. 스크래치·`dist/`·`test-results/` 를 정리한다.
- [ ] **Step 9: 커밋** `상품 6: A-503 옵션 칸·조합 표(바뀐 행만, 재고는 조정값, 응답 유실 뒤 다시 읽기)·사진 칸(차례로 한 장씩), E2E shop-products.spec, 3-A2 구현 결과, 스펙 결과 줄·부록 A·B` + ledger 줄
- [ ] **Step 10: 완료 기준 대조** — P3A2-1~26 이 모두 시험 이름을 가진다. 빈 줄이 있으면 그 시험을 먼저 만든다.
- [ ] **Step 11: advisor** — 커밋한 뒤, 끝났다고 말하기 전에 부른다.
- [ ] **Step 12: PR 본문 초안**(주 세션에 넘긴다 — push·PR 은 사용자 승인 뒤). 반드시 넣는 것:
  - 맨 위 「사용자 확인 전」 — 다음 여섯과 그 밖의 R-n·Ruling 후보 1·2
    - R-3(그룹 3개), R-4(이름을 바꾸면 재고가 옛 조합에 남는다)
    - R-6(낙관적 잠금 없음 — 대가 ①②, 대안 `expected_stock`), R-10(작업 로그에 가격·재고 숫자)
    - R-13(숨긴 상품 미리보기 경로), R-22(공개 상품 사진 `no-store` — 3-B 스펙 전에 다시 묻는다)
  - 마이그레이션 `V21__products.sql`·새 의존성 없음 한 줄
  - 머지된 동작 변경
    - 관리 썸네일 GET 의 관리자 한도 예외(R-20)
    - 상품당 조합 2,000(R-21)
    - `PhotoStore` 나누기(기존 사진 동작 그대로)
    - 작업 로그 `product.*`, 그 셋은 같은 트랜잭션 기록
  - 묶음 크기 한 줄
  - 끝에 `🤖 Generated with [Claude Code](https://claude.com/claude-code)`

---

## 완료 기준 대조표 (스펙 8.1)

| 기준 | 시험 | Task |
|---|---|---|
| P3A2-1 제약 | `MigrationTest` 「V21_…」 | A-1 |
| P3A2-2 칸·주소·새 상품 | `ProductsApiTest` 「P3A2_2_…」 넷 | A-2 |
| P3A2-3 금액 | `MoneyTest`, `ProductsApiTest` 「P3A2_3_…」 둘 | A-2 |
| P3A2-4 카테고리 | `ProductsApiTest` 「P3A2_4_…」 넷 + Review Focus 2 | A-2 |
| P3A2-5 목록·상세 | `ProductsApiTest` 「P3A2_5_…」 일곱 | A-1 |
| P3A2-6 지우기 | `ProductsApiTest`(행), `ProductImagesApiTest`(파일) | A-2·A-4 |
| P3A2-7 권한·기록 | `ProductsApiTest` 「P3A2_7_권한_표」(Task 마다 자람)·「P3A2_7_성공마다…」, `ProductImagesApiTest` 「P3A2_7_…」 | A-1~A-4 |
| P3A2-8 옵션 칸 | `OptionsTest` 표, `VariantsApiTest` 「P3A2_8_…」 | A-1·A-3 |
| P3A2-9 옵션 결과·2,000 | `VariantsApiTest` 「P3A2_9_…」 다섯 | A-3 |
| P3A2-10 조합 저장 | `VariantsApiTest` 「P3A2_10_…」 열 | A-3 |
| P3A2-11 재고 경쟁 | `VariantsApiTest` 「P3A2_11_…」 | A-3 |
| P3A2-12 같은 트랜잭션 기록 | `ProductsApiTest`·`VariantsApiTest` 「P3A2_12_…」 | A-2·A-3 |
| P3A2-13 잠금 순서·고치기 경쟁 | `VariantsApiTest` 「P3A2_13_…」 둘, `ProductImagesApiTest` 「P3A2_13_…」 | A-3·A-4 |
| P3A2-14~17 사진 | `ProductImagesApiTest` 「P3A2_14_…」~「P3A2_17_…」 | A-4 |
| P3A2-18 요청 크기 | `RequestSizeLimitTest` 「P3A2_18_…」 | A-4 |
| P3A2-19 cms | `GatingTest` 「P3A2_19_…」 | A-4 |
| P3A2-20~21 목록·편집 화면 | `ProductsPage.test`·`ProductEditPage.test`·`CategoriesPage.test` | B-1 |
| P3A2-22~23 옵션·조합·사진 칸 | `ProductOptions.test`·`ProductVariants.test`·`ProductImages.test` | B-2 |
| P3A2-24 빌드 출력 | Task B-2 Step 4 결과 줄 | B-2 |
| P3A2-25 E2E | `e2e/shop-products.spec.ts` | B-2 |
| P3A2-26 한도 예외 | `RateLimitTest` 둘 | A-4 |

## 묶음 경계와 PR 경계

| 묶음 | Task | 산출물 | 묶음 끝의 확인 |
|---|---|---|---|
| A 백엔드 | A-1~A-4 | V21·읽기, 상품 쓰기, 옵션·조합, 사진·한도 예외 | Task 별 클래스 + `OpenApiFileTest`, 끝에 셸 + 백엔드 전체(A-4 Step 6) |
| B 프런트·마감 | B-1·B-2 | 목록·기본 정보, 옵션·조합·사진 칸·E2E·문서 | 전체(`mise run test`·`mise run e2e`·빌드) |

- 차례는 바꾸지 않는다. 각 Task 가 앞 Task 에서 받는 것:
  - A-2: A-1 의 `ProductsController`·시험 도우미·`ROUTES`
  - A-3: A-2 의 `Money`·`recordInTx`·`update`(V11 의 대상)
  - A-4: A-2 의 `delete`(파일 정리)
  - B-1·B-2: A-1~A-4 의 `schema.d.ts`
  - B-2 의 jar 는 A-1~A-4 를 담아야 한다.
- **PR 경계는 Task B-2 Step 9 커밋이다.** PR 하나(3-A2)이고 마이그레이션은 V21 하나다. push·PR 생성은 주 세션이 사용자 승인 뒤에 한다.

## 자체 검토

1. **스펙 범위** — 0.2 의 일곱 줄이 Task 에 다음처럼 나뉜다. 0.3 범위 밖은 어느 Task 에도 없다(의도).
   - FR-601 은 A-1·A-2·A-4·B-1
   - FR-602 는 A-1(`Options`)·A-3·B-2
   - FR-615 나머지는 A-2·B-1, FR-627 은 A-3·B-2, FR-706 일부는 B-1
   - 권한은 A-1·A-2, CQ13 은 A-2·A-3, 데이터는 A-1
2. **보안·금액·재고 Red** — 각 변이를 도는 Task:
   - A-2: V1·V7(상품)·V8
   - A-3: V5·V6·V7(조합)·V9·V10·V11
   - A-4: V2(둘)·V3·V4·V12·V13(둘)
3. **이름 일치** — 앞 Task 가 정하고 뒤 Task 가 쓰는 이름이다.
   - A-1 → 뒤 Task: `Options.OptionGroup`·`normalize`·`product`·`contains`·`label`, `ProductsController.NOT_FOUND`·`ProductDetail`·`CategoryItem`, `ProductsApiTest.product`·`variant`·`imageRow`·`reads`·`ROUTES`
   - A-2 → A-3·A-4: `Money.priceError`·`unitPriceError`, `OperationLog.recordInTx`·`PRODUCT_*`
   - A-4: `PhotoStore.Stored`·`store(…, root, insert)`·`serve`·`remove`·`GONE`
   - B-1 → B-2: `tree`·`VIEW_HINT`·`won`·`wholeText`
4. **기존 호출처**(grep 확인)
   - `PhotoStore.store(type, body, uploaderId)` 는 `MediaUploadController:56`·`PostsController:487` 둘이고, 시그니처가 그대로다.
   - `MediaController.serve` 는 같은 클래스 둘(:61·:79)이다.
   - `AdminRateLimitFilter.shouldNotFilter` 는 필터 하나다.
   - `RequestSizeLimit.limit` 은 같은 클래스와 `RequestSizeLimitTest` 다.
   - `CategoriesPage` 의 `tree` 는 같은 파일 안뿐이고, export 는 더하기만 한다.
5. **분량** — Task 여섯, 묶음 둘. 시그니처·문구·시험 이름·단언·명령·변이만 적었다. 함수 몸은 스펙 2절 차례와 해석에 맡긴다.
