# Phase 3-F 주문 조회·관리·배송(P-501~P-505·P-510·A-504~A-506·A-510·FR-712) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 회원은 자기 주문을, 비회원은 주문번호 + 연락처로 그 주문 하나만 본다(실패는 한 몸 404, 한도 둘). 관리자는 A-504·A-505 에서 주문을 찾고 정방향 넷만 움직인다(결제완료 → 배송준비 → 배송중(송장 저장) → 배송완료 → 구매확정(손님·8일 자동)). 송장은 손님 상세의 택배사 링크가 된다. cms 로 돌려도 주문이 있으면 A-504·A-505 가 남고, A-504·A-601·A-603 이 서버 시간대 하루 경계로 기간을 받는다.

**Architecture:**
- 마이그레이션은 `V26__shipments.sql` 하나다(스펙 4절 SQL 그대로 — 권한 줄까지 Task 1 에 한 번에). **새 의존성은 없다.**
- 새 백엔드 코드
  - `commerce.order`: `OrdersController`(P-501·P-502·P-504·P-510), `OrderAdminController`(A-506·A-510), `AutoConfirm`(데몬 스레드 하나 — `PaymentExpiry` 꼴)
  - 새 하위 패키지 `commerce.orderview`: `OrderViewModule`(등록 단위), `AdminOrdersController`(A-504·A-505 GET), `Carrier`(택배사 enum), `OrderParts`(P-502·A-505 가 함께 쓰는 공개 레코드 둘과 읽기 둘 — 해석 3)
  - 코어 `shared/Period`
- 고치는 기존 코드: `CheckoutController`(`moveSession` package-private + 같은 id 뒤로), `PolicyController`(칸 하나), `ReconcileController`(A-603 기간). 코어는 칸·갈래만: `SiteMode`·`Launcher`·`GuardCheck`·`SiteController`·`OplogController`·`Permission`·`RateLimitProperties`·`OperationLog.Action`. 코어가 commerce 를 import 하는 파일은 `Launcher` 하나다.
- 프런트: 공개 쇼핑몰 화면 셋(storefront chunk)·바닥글·띠 링크, 관리 「주문」 목록·상세(shop chunk)·정책 칸·`PeriodFilter`(A-601·A-504·A-603).

**Tech Stack:** Spring Boot 4.1.2, Java 25, Spring Security 7.1.2, Spring Session JDBC 4.1.1, PostgreSQL 18, Flyway(Boot 관리 판), Jackson 3(`tools.jackson`), springdoc 3.2.0(시험 전용), React 19.3.1, React Router 8.5.1, TanStack Query 5.107.1, Vitest 5.1.0, Playwright 1.65.0. 판은 3-E 와 같고 바꾸지 않는다.

**Spec:** `docs/superpowers/specs/2026-12-14-phase3f-order-management-design.md`(독립 검토 반영본 — 13절)
- 결정 PF-1~PF-27, 2절 동작(2.1 전이 다섯·2.2 비회원 조회 차례·2.3 택배사 표·2.4 A-505 단추·2.5 잠금·2.6 모드별·2.7 경쟁 15행), 3절 API, 4절 V26, 5절 화면·묶음 예산, 6절 대조·위협, 7절 P3F-1~20·변이 V1~V27·바뀌는 시험·불안정·미실행, 8절 실측 1~9, 10·11절
- 승인 전 해석 R-1~R-18, Ruling 1~7, 12.4 넘기는 질문 일곱, 「사용자 확인 전 — 최종 보고 항목」
- 결정 문서 `docs/decisions.md` 「Phase 3-C·3-D·3-E 구현 결과」. 3-E 계획의 「3-E 에서 정한 것」(이름·문구·상수)은 그대로 쓴다.
- Task 에이전트는 실행 세션이 준 지침 파일과 ledger 를 먼저 읽는다.

**메모리 측정은 Phase 3 끝에 한 번 한다**(개요 6절). 이 계획에 측정 Task 는 없다.

## Global Constraints

이어받는 것(3-E 계획 Global Constraints 그대로 — 여기에는 바뀐 것만 적는다)
- 저장소는 PUBLIC 이다. 시험 값은 누가 봐도 시험 값이다(`*@ondolith.test`, `AuthFixture.PASSWORD`, 「시험 손님」, 주문번호는 `CheckoutController.orderNo` 꼴의 무작위, 송장 `1234-5678-9012` 같은 지어낸 값). 실제 택배사 송장·주소를 쓰지 않는다.
- TDD. Red 를 눈으로 본 뒤 구현한다. 단언 완화·skip 금지. 바뀌는 기존 시험은 해석 1 의 표에 있는 것뿐이다. **표 밖의 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.**
- 시험 이름은 글자로 시작한다(`P3F_…`·한글).
- 시험 범위
  - Task 는 자기 Step 이 적은 클래스(·메서드)만 돌린다.
  - **경로·응답 칸을 더하는 백엔드 Task(1~5)는 그 커밋 안에서 `OpenApiFileTest` 를 고쳐 돌리고 `cd src/front && npm run gen:api` 로 `schema.d.ts` 를 다시 만든다.**
  - **백엔드 전체(`./mvnw -q -B test`)는 마지막 백엔드 Task(5)의 끝에서 한 번만.** 프런트 전체·E2E 전체·`mise run test` 는 Task 8.
  - **변이는 「변이 번호 표」(스물일곱 행 — 스펙 7.2)에만 건다.** 화면·문구에는 걸지 않는다. 처음부터 Green 인 보안 시험은 그 변이로 Red 를 한 번 본다.
  - **변이 원복에 `git checkout <파일>`·`git restore` 를 쓰지 않는다.** 스크래치 사본으로 되돌린 뒤 `cmp`·`git diff --stat` 로 본다.
- 무거운 작업(빌드·Testcontainers·브라우저)은 한 번에 하나, `nice -n 19`.
- 시험 명령(3-E 와 같다)
  - 백엔드: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test -Dtest='<클래스,…>'`
  - 프런트: `cd src/front && nice -n 19 npx vitest run <경로…>`, 그다음 `npm run typecheck`
  - E2E 는 jar 를 먼저: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B -DskipTests package` 뒤 `cd src/front && nice -n 19 npx playwright test <spec>`
- 시험 postgres 는 `TestPostgres`(127.0.0.1), 시험 HTTP 는 `127.0.0.1`. 경쟁 시험 풀은 `--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'`.
- **시험 소스의 `dev.ondolithj.commerce` 아래(`orderview` 포함)에는 `@Component`·`@RestController`·`@Configuration` 을 두지 않는다**(`CommerceModule`·`OrderViewModule` 이 시험 클래스패스까지 스캔한다).
- 오류는 Problem Details, JSON 은 snake_case. 404·409·422(문구)·429 는 `Refused(status, 상수)`·`FieldErrors`·`ApiErrors.tooMany`. **비회원 조회의 실패는 errors 칸 없는 한 몸 404 다**(스펙 PF-3).
- 처리기는 `@Transactional` 을 달지 않는다. 쓰기는 `TransactionTemplate` 안. 상태를 바꾸는 모든 문장은 주문 행 `FOR NO KEY UPDATE` 뒤에 있고 `OrderStatus.move` 를 지난다(스펙 2.1·2.5). **`OrderStatus` 는 고치지 않는다.**
- commerce 소스(`orderview` 포함)에 `site.type`·`SiteMode` 글자를 쓰지 않는다(`GatingTest` P3A1_3).
- Spring·Jackson·PostgreSQL·JDK 의 동작이 추정과 다르면(스펙 8절) context7(모자라면 공식 문서)로 확인하고 ledger 에 적는다. 사용자 확인 전 항목(스펙 「최종 보고 항목」)에 닿으면 멈춰 보고한다.
- **돌리지 않은 것을 돌린 것처럼 적지 않는다.** 택배사 조회 주소 다섯을 열지 않는다(외부 호출 금지 — 스펙 7.5). 결과 줄은 「미실행(외부 호출 금지 — 운영 전 사람이 연다)」이다.
- 작업 파일(빌드 출력·grep 결과·변이 사본·임시 시험)은 저장소 밖 스크래치에 두거나 끝나면 지운다.
- 커밋: 메시지는 Task 마다 적힌 `주문 관리 N: …`(한국어). 커밋 전 `bash scripts/check-public.sh <바뀐 파일>` 이 exit 0. push 하지 않는다. 트레일러는 실행 세션 지시가 우선한다. ledger 한 줄은 3-E 꼴(`Task N: complete (commit <hash>) — <클래스·통과 수>, 변이 <Red>/<건>, 실측 …, Ruling …`). Task 보고는 15줄 이내.

3-F 에서 정한 것
- 경로(응답 코드 집합은 OpenAPI 애너테이션에 그대로)

  | 메서드·경로 | 처리기 | 권한 | 성공 | 오류 | Task |
  |---|---|---|---|---|---|
  | `GET /api/admin/shop/orders?status&from&to&page` | `AdminOrdersController.list` | `ORDER_VIEW` | 200 `AdminOrderList` | 401·403·422·429 | 1(기간은 5) |
  | `GET /api/admin/shop/orders/{orderNo}` | `AdminOrdersController.detail` | `ORDER_VIEW` | 200 `AdminOrder` | 401·403·404·429 | 1 |
  | `POST /api/admin/shop/orders/{orderNo}/transition` | `OrderAdminController.transition` | `ORDER_UPDATE` | 204 | 400·401·403·404·409·422·429 | 2 |
  | `POST /api/admin/shop/orders/{orderNo}/shipment` | `OrderAdminController.shipment` | `ORDER_UPDATE` | 204 | 400·401·403·404·409·422·429 | 2 |
  | `GET /api/shop/orders?page` | `OrdersController.mine` | `@SignedIn` | 200 `MyOrderList` | 401·422 | 3 |
  | `GET /api/shop/orders/{orderNo}` | `OrdersController.detail` | `@PublicApi` | 200 `MyOrder` | 404 | 3 |
  | `POST /api/shop/orders/guest` | `OrdersController.lookup` | `@PublicApi`(CSRF) | 200 `GuestFound` | 400·403·404·429 | 3 |
  | `POST /api/shop/orders/{orderNo}/confirm` | `OrdersController.confirm` | `@PublicApi`(CSRF) | 204 | 403·404·409 | 3 |
  | `GET·POST /api/admin/shop/policy`(기존) | 그대로 | 그대로 | `+order_auto_confirm_days` | POST 422 `errors.order_auto_confirm_days` | 4 |
  | `GET /api/admin/oplog`(기존) | 그대로 | `LOG_VIEW` | `+from`·`to` | `+422 errors.from·to` | 5 |
  | `GET /api/admin/shop/webhooks`(기존) | 그대로 | `PAYMENT_VIEW` | `+from`·`to` | `+422` | 5 |
  | `GET /api/site`(기존) | 그대로 | 공개 | `+order_view` | — | 1 |

- 타입(OpenAPI 스키마 이름 = 레코드 이름. 새 이름 열넷이 기존 151 스키마와 겹치지 않음을 `openapi.json` 에서 확인했다)
  - `commerce.orderview.OrderParts`(public final): `public record OrderLine(String productName, String optionLabel, long unitPrice, int quantity, long lineAmount, long discountAmount)`, `public record ShipmentInfo(String carrier, String carrierName, String trackingNo, @Schema(nullable = true) String trackingUrl, OffsetDateTime shippedAt)`, `public static List<OrderLine> lines(JdbcClient jdbc, UUID orderId)`(차례 `created_at, id`), `public static List<ShipmentInfo> shipments(JdbcClient jdbc, UUID orderId)`(차례 `created_at, id`)
  - `Carrier`(public enum): 상수 `CJ, EPOST, HANJIN, LOTTE, LOGEN, ETC` — `code()`·`label()`, 주소 틀은 스펙 2.3 글자 그대로(`ETC` 는 null). `public static Optional<Carrier> of(String code)`, `public static String label(String code)`(목록에 없으면 코드 그대로), `public static String url(String code, String trackingNo)`(없으면 null, 번호는 `URLEncoder.encode(…, UTF_8)`)
  - A-504·A-505: `AdminOrderRow(String orderNo, String status, OffsetDateTime createdAt, long totalAmount, String receiverName, boolean member, String firstItemName, long itemCount)`, `AdminOrderList(@Schema(nullable = true) LocalDate from, @Schema(nullable = true) LocalDate to, @Schema(nullable = true) String status, int page, boolean hasNext, List<AdminOrderRow> items)`, `AdminOrderPayment(String kind, String status, long amount, String keyHead, @Schema(nullable = true) OffsetDateTime approvedAt, OffsetDateTime createdAt)`, `CarrierOption(String code, String name)`, `AdminOrder(String orderNo, String status, OffsetDateTime createdAt, OffsetDateTime updatedAt, @Schema(nullable = true) OffsetDateTime deliveredAt, boolean member, long subtotalAmount, long discountAmount, long shippingFee, long totalAmount, String ordererEmail, String ordererPhone, String receiverName, String receiverPhone, String postcode, String address1, String address2, String deliveryMemo, List<OrderLine> items, List<AdminOrderPayment> payments, List<ShipmentInfo> shipments, List<CarrierOption> carriers)`
  - A-506·A-510 입력: `TransitionInput(String from, String to)`, `ShipmentInput(String from, String carrier, String trackingNo, @Schema(hidden = true) String status)`(`status` 는 실려 오면 422 — 3-A2 `stock` 꼴)
  - 손님: `MyOrderRow(String orderNo, String status, OffsetDateTime createdAt, long totalAmount, String firstItemName, long itemCount)`, `MyOrderList(int page, boolean hasNext, List<MyOrderRow> items)`, `MyOrder(String orderNo, String status, OffsetDateTime createdAt, @Schema(nullable = true) OffsetDateTime deliveredAt, long subtotalAmount, long discountAmount, long shippingFee, long totalAmount, String ordererEmail, String ordererPhone, String receiverName, String receiverPhone, @Schema(nullable = true) String postcode, String address1, @Schema(nullable = true) String address2, @Schema(nullable = true) String deliveryMemo, List<OrderLine> items, List<ShipmentInfo> shipments)`, `GuestLookup(String orderNo, String contact)`, `GuestFound(String orderNo)`
  - 기존 바뀜: `SiteController.Site(…기존…, boolean orderView)`(끝), `PolicyController.PolicyView(long shippingFlatFee, long shippingFreeThreshold, int orderAutoConfirmDays)`, `PolicyInput(…기존 둘…, @Schema(implementation = Integer.class) BigDecimal orderAutoConfirmDays)`, `OplogController.OplogPage(…기존 넷…, @Schema(nullable = true) LocalDate from, @Schema(nullable = true) LocalDate to)`, `ReconcileController.WebhookList(…기존 셋…, @Schema(nullable = true) LocalDate from, @Schema(nullable = true) LocalDate to)`
  - `shared/Period`: `public record Period(LocalDate from, LocalDate to, OffsetDateTime start, OffsetDateTime end)`(모두 nullable — 빈 쪽은 열림), `public static Period read(String from, String to, ZoneId zone, Map<String, String> errors)`. SQL 술어 글자: `(?::timestamptz IS NULL OR <칸> >= ?) AND (?::timestamptz IS NULL OR <칸> < ?)`
  - `shared/SiteMode`: `CMS("cms"), CMS_ORDERS("cms"), SHOP("shop")`, `key()` 는 그 글자
- 고정 문구(서버)
  - 404 「찾을 수 없습니다」 — `OrdersController.NOT_FOUND`·`OrderAdminController.NOT_FOUND`·`AdminOrdersController.NOT_FOUND`(3-D `PaymentController.NOT_FOUND` 와 같은 글자 — 패키지가 달라 상수를 둔다)
  - 비회원 조회 404 `OrdersController.LOOKUP_FAILED` 「주문 정보를 찾을 수 없습니다. 주문번호와 연락처를 확인해 주세요」
  - 409 `OrderAdminController.CHANGED` 「주문 상태가 이미 바뀌었습니다. 새로 고친 뒤 다시 확인하세요」, P-510 409 `OrdersController.ALREADY` 「이미 구매확정된 주문입니다」·`NOT_DELIVERED` 「배송이 완료된 주문만 확정할 수 있습니다」
  - 422: `errors.to` 「이 화면에서 바꿀 수 없는 상태입니다」, `errors.carrier` 「지원하지 않는 택배사입니다」, `errors.tracking_no` 「영문·숫자·- 만 64자까지 쓸 수 있습니다」, `errors.status`(A-510) 「상태는 이 화면에서 정하지 않습니다」 — 나머지는 해석 4
  - 작업 로그(`recordInTx`): `ORDER_TRANSITION("order.transition", "order")` 요약 `"<from> → <to>"`, `ORDER_SHIPMENT("order.shipment", "order")` 요약 `"<코드> ****<끝 4자> (preparing → in_transit)"`·`"<코드> ****<끝 4자> 수정"`(송장 4자 미만이면 `****` 뒤에 있는 만큼), `target_id` 는 주문번호
  - 로그: `AutoConfirm` WARN 「자동 구매확정 실패: {}」(클래스 이름)·「자동 구매확정 건너뜀: 설정 값이 올바르지 않습니다」
- 상수·설정
  - `RateLimitProperties` 끝에 `@DefaultValue("5") int guestLookupIp`, `@DefaultValue("3") int guestLookupOrderPerHour`(설정 `ondolithj.rate-limit.guest-lookup-ip`·`guest-lookup-order-per-hour`). `OrdersController` 의 `volatile RateLimiter lookupIp = new RateLimiter(Clock.systemUTC(), Duration.ofMinutes(1), 10_000)`, `volatile RateLimiter lookupOrder = new RateLimiter(Clock.systemUTC(), Duration.ofHours(1), 10_000)`(둘 다 `volatile` — 시험이 `@BeforeEach` 마다 새 인스턴스로 바꾸고 한 시험은 키 상한 1 로 바꾼다), 키 `"guest-lookup-ip:" + ClientIp.of(request)`·`"guest-lookup:" + orderNo`
  - `OrdersController.PAGE = 20`, `MAX_PAGE = 100`(`StorefrontController` 와 같은 꼴 `^[1-9][0-9]{0,2}$`, 문구 「1 이상 100 이하의 정수」 — 스펙 8절 7 확인 결과)
  - `AdminOrdersController.PAGE = 20`, `volatile Clock clock = Clock.systemDefaultZone()`(Task 5), `OplogController.clock` 같은 꼴(Task 5), `ReconcileController.clock` 은 있다(`:131`)
  - `OrderStatus` 코드 목록(A-504 `status` 허용)은 `Arrays.stream(OrderStatus.values()).map(OrderStatus::code)`
  - `PolicyController.AUTO_CONFIRM = "order.auto_confirm_days"`, `static int autoConfirmDays(JdbcClient jdbc)`(행 없음 8, 8~90 밖·꼴 불량이면 `IllegalStateException`)
  - `AutoConfirm`: 데몬 `auto-confirm`, `scheduleWithFixedDelay(this::sweep, 1, 1, MINUTES)`, `PICK` = 스펙 PF-16 글자(`? * interval '1 day'`, `LIMIT 100`), `LOCK` = 같은 술어 + `id = ?` + `FOR NO KEY UPDATE`
  - `Permission` 끝(`ORDER_UPDATE` 뒤): `ORDER_VIEW("order.view", false, false, true)`. `ORDER_UPDATE` 의 주석을 「A-506·A-510, 결제 목록의 반영」으로
- 3-F 가 **하지 않는 것**: 스펙 0.3 그대로(3-G·3-H·3-I·3-J, 택배사 API, 분할 배송, A-504 번호 검색, 구매확정 주체 기록), 메모리 측정.

## 스펙 해석(스펙이 침묵하거나 코드와 갈리는 곳 — 「Ruling 후보」는 사용자 확인 전)

1. **바뀌는 기존 시험**(스펙 7.3 + 해석 2 가 더한 것 — 단언 완화가 아니다). 결정 문서 「바뀐 기존 시험」에 옮긴다.

   | 시험 | 자리(확인) | 바꿈 | Task |
   |---|---|---|---|
   | `MigrationTest` | :77 판 목록, :274 마지막 판, 새 시험은 「V25_…」(:1135) 뒤 | `"26"` | 1 |
   | `admin/SystemApiTest` | :61 | `"26"` 를 더함 | 1 |
   | `auth/MeTest` | :88·:91 `hasSize(32)`, :157-162 `can` 키 | 33, `"order.view"` | 1 |
   | `admin/RolesApiTest` | :636-637 operator 권한 | `"order.view"` | 1 |
   | `LauncherTest` 「P3A1_9_cms_…」 | :79 | `"…, payment.view, order.update, order.view"` | 1 |
   | `ops/SiteThemeApiTest` | :116 `/api/site` 칸 | 끝에 `"order_view"` | 1 |
   | `OpenApiFileTest`·`openapi.json`·`schema.d.ts` | :71 경로 목록(문자열 순) 외 | Task 마다 | 1~5 |
   | `auth/RateLimitProperties`(본 코드)·`auth/RateLimiterTest` | :104 인자 16개 | 끝에 `5, 3` | 3 |
   | `auth/AuthFixture` | :57-62 | `"--ondolithj.rate-limit.guest-lookup-ip=100000"`, `"--ondolithj.rate-limit.guest-lookup-order-per-hour=100000"` | 3 |
   | `auth/ReauthTargetsTest` | :51-67 `NOT_TARGETS`, 호출 몸 :264-272 꼴 | A-506·A-510 두 줄과 몸(해석 5) | 2 |
   | `commerce/order/PolicyApiTest` | :72 GET 칸 목록 | `"order_auto_confirm_days"` | 4 |
   | 프런트 `AdminLayout.test` | :20·:195 `adminRoutes(…)` | `adminRoutes(site)` 꼴(해석 6), 「주문」 메뉴 | 7 |
   | 프런트 `PolicyPage.test` | 저장 본문 `toEqual` | 셋째 칸 | 7 |
   | 프런트 `OplogPage.tsx`(본 코드 `ACTIONS`)·`OplogPage.test` | — | 이름표 둘(해석 4), 기존 단언 그대로 | 7 |

   - 그대로 지나야 하는 것: `GatingTest`(P3A1_1·_2·_3, P3A2_19, import 검사), `ReservedSlugsTest`, `GuardCheckTest` 의 `checkCommerce` 여덟, `SiteModeTest` 기존 셋, `OrderStatusTest`, `SiteTypeApiTest` P3C-15 넷, `SwitchTest`(전환 DB 에 주문이 없다), `OplogApiTest`·`ReconcileApiTest`(응답 칸 목록 단언 없음 — 스펙 7.3), `PaymentExpiryTest`·`DepositExpiryTest`, 프런트 `OplogPage.test:238`(`?page=2` — 빈 기간은 싣지 않는다)·`WebhooksPage.test`·`SiteFooter.test` 기존·`AdminGate.test`.
2. **스펙 7.3 이 빠뜨린 `MeTest`**: 권한이 하나 늘면 `/api/me` 의 `can` 키 수(32)와 목록이 바뀐다(3-E 해석 1 이 같은 줄을 고쳤다 — 확인). Ruling 후보 아님(스펙의 단순 누락). 결정 문서에 적는다.
3. **`OrderParts`**(스펙 PF-1 파일 목록 밖): P-502(`commerce.order`)와 A-505(`commerce.orderview`)가 같은 품목·송장 행을 같은 꼴로 내야 하고, springdoc 은 스키마를 단순 이름으로 모으므로 같은 이름의 레코드 둘은 하나가 다른 것을 덮는다. 공개 레코드 둘과 읽기 둘을 `orderview` 한 파일에 둔다(CMS_ORDERS 에서도 뜨는 패키지). **Ruling 후보.**
4. **Ruling 후보 — 칸 문구**(스펙이 글자를 정하지 않은 곳): A-510 `errors.from` 「첫 입력은 배송 준비, 수정은 배송 중에서만 됩니다」, A-504 `errors.status` 「상태가 올바르지 않습니다」(3-E A-508 과 같은 글자), A-504 `errors.page` 「1 이상의 정수」, `Period` 꼴 오류 「날짜 꼴이 아닙니다」(스펙 PF-18), A-512 「8 이상 90 이하의 정수」. 작업 로그 화면 이름표 `order.transition` 「주문 상태 변경」·`order.shipment` 「송장」. 관리 메뉴 「주문」, 상세 단추 「배송 준비로」·「발송 처리」·「송장 고치기」·「배송 완료로」(스펙 2.4).
5. **`ReauthTargetsTest` 호출 몸**: A-506 `{"from":"paid","to":"preparing"}` 를 `paid` 주문(시험이 SQL 로 넣음)에, A-510 `{"from":"preparing","carrier":"cj","tracking_no":"1234"}` 를 `preparing` 주문에. 기대 코드는 그 시험의 「재인증 없이 통과」 갈래(204).
6. **프런트 관리 라우트 표지**: `ADMIN_SCREENS` 항목에 `orders?: true`(새) — 뜨는 조건 `site.order_view`. `adminRoutes(shop: boolean)` 를 `adminRoutes(site: { shop: boolean; orderView: boolean })` 로 바꾸고 `AdminGate.tsx:18`·`AdminLayout` 메뉴 필터가 같은 판정을 쓴다. `shop` 항목은 그대로 `type === "shop"`.
7. **Task 차례가 스펙 9절과 다르다**(주 세션 지시 — Ruling 후보 아님, 기록만): 스펙은 Task 1 에 `Period`·A-601, Task 2 에 모드·A-504 였다. 이 계획은 Task 1 에 V26 전체 + 모드·게이팅·A-504·A-505(기간 없이), 기간 조회 전부를 Task 5 로 모았다. V26 을 둘로 나눌 일이 없어졌다(권한 줄과 첫 `order.view` 애너테이션이 같은 Task). 변이 배분은 「변이 번호 표」가 정본이다.
8. **스펙 8절 실측 가운데 이미 확인한 것**(계획 쓰는 동안 코드에서): 5 — `PaymentExpiryTest` 는 기동 뒤 `expiry.destroy()` 로 타이머를 멈추고 `sweep()` 을 바로 부른다(`PaymentExpiryTest.java:30-52`) → `AutoConfirmTest` 같은 꼴. 7 — `StorefrontController` 는 꼴 불량·100 초과를 422 `errors.page` 「1 이상 100 이하의 정수」로 낸다(`:104-115`) → P-501 같은 꼴. 2 — 후보 셋(`SiteTypeApiTest`·`ReauthTargetsTest`·`OpenApiFileTest`) 가운데 `SiteTypeApiTest` 는 가짜 `Restart`(`:170-186`)·같은 유형·409 갈래라 실제 cms 재기동이 없다(확인). `ReauthTargetsTest` 는 전환 호출 때 미완결(`payment_pending`) 주문이 있는지가 호출 차례에 달려 Task 1 Step 1 의 2 에서 마저 읽는다. 나머지(1·3·4·6·8·9)는 Task 1 Step 1.

## Review Focus

완료 기준 시험이 직접 다루지 않지만 사람이 쓰다가 부딪힐 입력이다. 각 시험은 소유 Task 에 넣었다.

1. **손님이 주문번호를 소문자·앞뒤 공백·하이픈 빠진 꼴로 친다**(`20261213-ab…`, ` 20261213-AB… `). 소문자·공백은 맞추고 200, 하이픈 빠짐은 꼴 불량 404(같은 몸).
   - → Task 3 `OrdersApiTest` 「비회원_조회는_소문자와_앞뒤_공백을_맞추고_하이픈이_없으면_같은_404」
2. **전화번호를 하이픈·공백 섞어 친다**(`010-1234-5678`, `010 1234 5678`). 하이픈은 떼고 200, 공백은 꼴 불량 404(주문 생성의 전화 판정과 같다).
   - → Task 3 「비회원_조회의_전화는_하이픈을_떼고_공백은_꼴_불량」
3. **관리자가 송장번호 끝에 공백·줄바꿈을 붙여 넣는다.** 앞뒤를 떼고 저장, 가운데 공백은 422.
   - → Task 2 `OrderAdminApiTest` 「송장의_앞뒤_공백은_떼고_가운데_공백은_422」
4. **A-505 를 연 채로 다른 관리자가 상태를 바꾼 뒤 「배송 완료로」를 누른다.** 409 문구가 보이고 화면이 새 상태로 다시 읽힌다(엉뚱한 단추가 남지 않는다).
   - → Task 7 `OrderPage.test` 「409_뒤에는_문구를_보이고_다시_읽어_단추가_바뀐다」
5. **로그인한 회원이 남의 비회원 주문을 조회한다**(번호·연락처를 안다). 성공하고 로그인이 그대로이며 P-501 목록에는 그 주문이 없다.
   - → Task 3 「회원이_비회원_조회에_성공해도_로그인이_남고_목록에는_없다」

---

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리** — `git status` 가 깨끗하고 `git branch --show-current` 가 `feat/phase3f-orders` 다(이 계획 커밋 위). rebase·reset 하지 않는다.
- [ ] **Step 2: 번호·의존성** — `ls src/back/src/main/resources/db/migration | sort -V | tail -1` 이 `V25__webhooks.sql`. `git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 은 PR 끝까지 비어 있어야 한다.
- [ ] **Step 3: 기준값** — 결정 문서 「Phase 3-E 구현 결과」 숫자를 쓴다(다시 재지 않는다).
  - 시험: 셸 355, 백엔드 1,729(111 클래스), 프런트 1,052(85 파일), E2E 93
  - 묶음: `index` 318.36 kB, `AdminGate` 98.37 kB, `shop` 46.84 kB, `storefront` 22.54 kB

---

## 백엔드(Task 1~5)

### Task 1: 실측·V26·셋째 모드·기동 점검·A-504/A-505 (스펙 PF-12·13·19·20·22·23·25, 2.6, 4절, 8절, P3F-1·14(기간 빼고)·15·16, 해석 1·2·3·7)

**Files:**
- Create: `src/back/src/main/resources/db/migration/V26__shipments.sql`(스펙 4절 SQL 그대로), `src/back/src/main/java/dev/ondolithj/commerce/orderview/{OrderViewModule,AdminOrdersController,Carrier,OrderParts}.java`, 시험 `src/back/src/test/java/dev/ondolithj/CmsOrdersModeTest.java`, `src/back/src/test/java/dev/ondolithj/commerce/orderview/{AdminOrdersApiTest,ViewProbe}.java`, `src/back/src/test/java/dev/ondolithj/commerce/orderview/x/SubProbe.java`, 임시 `…/dev/ondolithj/Measure3fTest.java`(Step 1 뒤 지운다)
- Modify: `shared/SiteMode.java`, `Launcher.java:107-108`, `auth/GuardCheck.java:78·86-87`(+ `checkOrderView`), `ops/SiteController.java:30·75`, `auth/Permission.java`(끝), `TestShop.java`(+`markOrders`)
- Modify 시험: 해석 1 의 Task 1 행, `GuardCheckTest`(새 시험), `SiteModeTest`(새 시험)

**Interfaces:**
- Consumes: `AuthFixture.startShop`·`startWith`·`sql`·`user`·`loginAs`, `TestShop.mark`, `OrderStatusTest.order(String status)`(SQL 주문 한 행 — package-private 이면 같은 꼴을 새 시험에 둔다), `PlainProbe`, `MigrationTest` 의 `rows`·`exec`·`violates`
- Produces: `SiteMode.CMS_ORDERS`, `GuardCheck.checkOrderView(Map<RequestMappingInfo, HandlerMethod>)`, `OrderViewModule`, `Carrier`, `OrderParts`(타입 절), `Permission.ORDER_VIEW`, `TestShop.markOrders(String url, String user, String password)`(마이그레이션 + `confirmed` 비회원 주문 한 행, `site.type` 은 넣지 않음), A-504·A-505(기간 없이), `/api/site` `order_view`, ledger 의 실측

- [ ] **Step 1: 실측(스펙 8절) — 임시 `Measure3fTest`**(항목마다 메서드 하나, 결과는 출력으로)
  1. **스캔 겹침(무거움 — 맨 먼저)**: 임시로 `orderview` 에 `OrderViewModule`(스펙 PF-22 ④ 글자)과 빈 `@RestController` 하나(`GET /api/admin/shop/orders/probe`, `@AdminPermission(ADMIN_ACCESS)`)를 두고 `AuthFixture.startShop` → 기동 성공·`getBeanNamesForType(그 처리기)` 가 하나·`ConflictingBeanDefinitionException` 없음을 본다. 겹치면 `CommerceModule` 에 `excludeFilters = @Filter(type = ASSIGNABLE_TYPE, classes = OrderViewModule.class)` 한 줄을 더하고 다시 본다(그 줄은 Step 4 구현에 남긴다). 임시 처리기는 지운다.
  2. 주문 행을 넣은 뒤 cms 컨텍스트를 새로 띄우는 기존 백엔드 시험 찾기: `grep -rlE "INSERT INTO orders|OrderStatusTest\.order|TestShop" src/back/src/test` 와 `grep -rlE "restart|startRunning|site-type" src/back/src/test` 의 교집합을 읽는다. 있으면 해석 1 에 행을 더하고 보고한다.
  3. `SELECT ? * interval '1 day'` 에 `setInt(8)` 이 `8 days` 인가.
  4. `UPDATE permissions SET description = … WHERE key = 'order.update'` 가 트리거·제약에 걸리지 않는가(V3·V4).
  6. `URLEncoder.encode("1234-5678-9012", UTF_8)` 가 그대로인가.
  8. Jackson 이 본문에 없는 레코드 칸(`BigDecimal`)을 null 로 두는가(`JsonMapper.readValue("{\"a\":1}", Rec.class)`).
  9. Flyway 전 빈 DB 연결에서 `SELECT EXISTS (SELECT 1 FROM orders)` 의 SQLState 가 42P01 인가.
  - 결과를 ledger 의 Task 1 줄 아래 「실측」으로 적는다. 1 이 겹침을 풀지 못하거나 2 가 행을 찾으면 **멈춰 보고한다**. `Measure3fTest.java` 를 지우고 `git status` 에 남지 않음을 본다.
- [ ] **Step 2: V26 — 실패하는 시험 → 구현 → Green**
  - `MigrationTest` 「V26_송장_표와_배송완료_칸과_색인과_권한이_스펙_그대로다」 — 스펙 P3F-1 목록 전부(23514 넷 갈래·제약 이름까지, 23505 `initial` 둘·`exchange` 는 지남, 23503, P0001 DELETE·고정 칸 다섯, 지나는 고치기 셋, `pg_indexes` 색인 넷과 부분 술어, `order.view` 가 operator 에만·`order.update` 한 행·새 설명).
  - 해석 1 의 Task 1 행(판 목록·`MeTest`·`RolesApiTest`·`LauncherTest#P3A1_9_cms*`).
  - Red: `-Dtest='MigrationTest,SystemApiTest'`. V26·`Permission.ORDER_VIEW` 를 넣는다 — **같은 Step 에서 Step 4 의 A-504 애너테이션까지 넣기 전에는 `LauncherTest#P3A1_9_shop*` 이 WARN 으로 Red 다**(기동 점검 `checkDb`). 이 Step 은 그 메서드를 돌리지 않는다.
- [ ] **Step 3: 모드 읽기·기동 점검 — 실패하는 시험**
  - `SiteModeTest` 「P3F_15_shop_이고_orders_표가_없으면_SHOP」(Flyway `target("22")` 까지), 「P3F_15_cms_에서_orders_가_없으면_CMS_빈_표도_CMS_행이_있으면_CMS_ORDERS」, 「P3F_15_CMS_ORDERS_의_key_는_cms」.
  - `GuardCheckTest` 「checkOrderView_는_orderview_의_GET_만_통과시킨다」: `ViewProbe` + `RequestMappingInfo.paths("/api/admin/shop/orders").methods(GET)` → 빈 목록. 문제 하나씩: `PlainProbe`(commerce 루트) GET, `ViewProbe` + `methods(POST)`, **`ViewProbe` + 메서드 없음**(`RequestMappingInfo.paths(…).build()`), `SubProbe`(`orderview.x`) GET. 문구는 「cms + 주문 있음에서는 commerce.orderview 의 GET 처리기만 둔다」를 담는다.
  - Red 확인 후 Step 4.
- [ ] **Step 4: 구현**
  - `SiteMode`: 값 셋·`key()` 필드. `read`: `site.type` 질의(기존 글자)가 `shop` 이면 SHOP. 아니면 **둘째 질의** `SELECT EXISTS (SELECT 1 FROM orders)` — 참이면 CMS_ORDERS, 거짓·42P01 이면 CMS(42P01 잡기는 둘째 질의에도 같은 꼴). 첫 질의의 42P01 처리는 그대로.
  - `Launcher`: `SHOP` → `+CommerceModule`, `CMS_ORDERS` → `+OrderViewModule`, `CMS` → 코어만(`switch`).
  - `GuardCheck`: `SiteMode mode = siteMode.getIfAvailable()`; `checkCommerce(mappings, mode == SiteMode.CMS)`(시그니처 그대로); `mode == CMS_ORDERS` 면 `checkOrderView(mappings)` — commerce 패키지(`equals("dev.ondolithj.commerce") || startsWith("dev.ondolithj.commerce.")`) 처리기마다 패키지가 **정확히** `dev.ondolithj.commerce.orderview` 이고 `info.getMethodsCondition().getMethods()` 가 **`Set.of(RequestMethod.GET)` 와 같아야** 한다. 접기 조건 `boolean cms = mode == SiteMode.CMS || mode == SiteMode.CMS_ORDERS`(설치 컨텍스트 null 은 거짓). INFO 줄 글자는 그대로.
  - `OrderViewModule`(public, `@Configuration @ComponentScan("dev.ondolithj.commerce.orderview")`), `Carrier`, `OrderParts`(타입 절), `AdminOrdersController`(package-private): 생성자 인자는 `JdbcClient` 하나(코어 빈만 — 스펙 PF-22 ⑤). A-504 는 스펙 PF-19(이 Task 는 `status`·`page` 만 — 기간 칸은 받아서 무시하지 않고 **아직 두지 않는다**, Task 5), A-505 는 PF-20(`carriers` = `Carrier.values()` 차례). 꼴 불량 번호(3-D `PaymentController.ORDER_NO` 와 같은 글자의 패턴 상수)는 질의 없이 404.
  - `SiteController.Site` 끝에 `orderView` = `siteMode != SiteMode.CMS`(운영 컨텍스트는 빈이 늘 있다).
  - `TestShop.markOrders` — `mark` 의 마이그레이션 + 비회원 `confirmed` 주문 한 행(칸 열다섯은 `OrderStatusTest.order` 글자 꼴), `site.type` 은 넣지 않는다.
- [ ] **Step 5: A-504·A-505·모드 시험 → Green**
  - `AdminOrdersApiTest`(`startShop`): 「P3F_14_주문_21개면_1쪽_20_다음_참_2쪽에_21번째」, 「상태_필터와_꼴_불량_status_page_는_422」(`PAID`·`x`·`page=0`·`page=a`), 「A505_는_전체_칸과_결제_행_앞_네_글자와_송장과_carriers」(송장은 SQL 행, `etc`·목록 밖 코드 `zz` 의 이름·링크 null), 「P3F_16_order_view_없는_관리자와_editor_는_403_operator_200」.
  - `CmsOrdersModeTest`(`g.pg.start(); TestShop.markOrders(…); g.startWith(false)`): 스펙 P3F-15 의 `CmsOrdersModeTest` 단언 전부 — 빈 `CMS_ORDERS`, WARN 0·INFO 한 줄(`order.view` 없음), A-504·A-505 200, A-506·A-510·A-512·A-508·P-501·P-502·P-504·P-510·`/api/shop/cart`·**`POST /api/webhooks/payment/toss`** 404(몸은 경로 치환 뒤 지어낸 경로와 같음 — `GatingTest` P3A1_2 꼴), `/api/site` `{type: cms, order_view: true}`, `CommerceModule` 없음·`OrderViewModule` 있음. 같은 클래스에서 주문 없는 cms(`start(false)`)의 `order_view` 거짓·A-504 404, shop 의 `order_view` 참.
  - `OpenApiFileTest` 경로 둘·`Site` 칸, `npm run gen:api`.
  - 돌리기: `-Dtest='MigrationTest,SystemApiTest,MeTest,RolesApiTest,LauncherTest,SiteModeTest,GuardCheckTest,SiteThemeApiTest,AdminOrdersApiTest,CmsOrdersModeTest,GatingTest,SwitchTest,OpenApiFileTest'` — 전부 Green(`LauncherTest` 는 이제 shop 쪽까지).
- [ ] **Step 6: 변이** — V18·V19·V20·V21·V26(표). 각 Red 를 본 뒤 원복·`cmp`.
- [ ] **Step 7: 커밋** `주문 관리 1: V26 송장 표·배송완료 시각·주문 색인 둘·order.view 시드, cms + 주문 있음 셋째 모드(두 단계 읽기·orderview 등록 단위·기동 점검은 orderview 의 GET 만), A-504 목록·A-505 상세(택배사 선택지), /api/site order_view` + ledger 줄(실측 포함)

### Task 2: 송장·전이 — A-506·A-510 (스펙 PF-9·10·11·14·21, 2.1·2.4·2.5·2.7 #1·2·2'·6·7, P3F-6·7·8(관리 쪽)·9, 해석 4·5, Review Focus 3)

**Files:**
- Create: `commerce/order/OrderAdminController.java`, 시험 `commerce/order/OrderAdminApiTest.java`
- Modify: `shared/OperationLog.java`(`Action` 둘), 시험 `auth/ReauthTargetsTest.java`, `OpenApiFileTest`

**Interfaces:**
- Consumes: `OrderStatus.move`·`OrderStatus.code()`, `Carrier.of`·`url`, `OrderParts.shipments`, `OperationLog.recordInTx`, `ClientIp`, Task 1 의 A-505(배송 칸 단언)
- Produces: `ResponseEntity<Void> transition(@PathVariable String orderNo, @RequestBody TransitionInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request)`, `ResponseEntity<Void> shipment(…, @RequestBody ShipmentInput in, …)`, `Action.ORDER_TRANSITION`·`ORDER_SHIPMENT`, 상수 `CHANGED`·`NOT_FOUND`, `orders.delivered_at` 을 적는 유일한 곳

- [ ] **Step 1: 실패하는 시험** — `OrderAdminApiTest`(`startShop` + `lock_timeout` 풀). 주문은 SQL 행(상태를 정해 넣는다).
  - 「P3F_6_원시_연결이_paid_행을_쥔_동안_preparing_으로_바뀌면_409_기록_0」(`awaitLockWaiters(1)`), 「P3F_6_동시_둘은_204_하나_409_하나_기록_하나」(래치).
  - 「P3F_7_허용_짝_둘은_204_와_기록」(요약 `paid → preparing`, `target_id` 주문번호), 「P3F_7_짝_밖_일곱은_질의_전_422」(스펙 P3F-7 목록 — 없는 번호여도 422), 「P3F_7_from_불일치_409_없는_번호_404」, 「P3F_7_기록_실패면_상태_그대로_500」(시험 트리거로 `operation_logs` INSERT 실패), 「P3F_7_order_update_없거나_order_view_만_있으면_403」.
  - 「P3F_8_preparing_에_첫_송장이면_in_transit_과_송장_행과_끝_4자_기록」(A-505 배송 칸의 이름·번호·링크 단언 포함, 기록 어디에도 송장 전체 없음), 「P3F_8_in_transit_수정은_같은_행을_바꾸고_shipped_at_그대로」, 「P3F_8_거부들」(스펙 P3F-8 목록 + `status` 칸 422), 「P3F_8_동시_첫_입력은_204_하나_409_하나_송장_한_행」, 「P3F_8_동시_수정은_둘_다_204_뒤엣것」(2.7 #2'), 「송장의_앞뒤_공백은_떼고_가운데_공백은_422」(Review Focus 3).
  - 「P3F_9_in_transit_에서_delivered_면_delivered_at_이_updated_at_과_같고_다른_전이는_건드리지_않는다」.
  - `ReauthTargetsTest` 두 줄(해석 5).
  - Red: `-Dtest='OrderAdminApiTest,ReauthTargetsTest'`.
- [ ] **Step 2: 구현** — 스펙 PF-9·11 의 차례 그대로. A-506 은 `TransitionInput` 짝이 `{paid, preparing}`·`{in_transit, delivered}` 둘이 아니면 질의 없이 `FieldErrors(errors.to)`. 잠금 `SELECT id, status FROM orders WHERE order_no = ? FOR NO KEY UPDATE`. `to = delivered` 면 같은 트랜잭션 `UPDATE orders SET delivered_at = now() WHERE id = ?`. A-510 은 `in.status() != null` 이면 422, `trackingNo` 는 `strip()` 뒤 `^[0-9A-Za-z-]{1,64}$`, 수정의 `UPDATE … WHERE order_id = ? AND kind = 'initial'` 이 1행이 아니면 `IllegalStateException`. 기록은 `recordInTx`(해석 문구). 재인증 없음.
- [ ] **Step 3: Green** — 같은 `-Dtest` + `OpenApiFileTest`(경로 둘), `npm run gen:api`.
- [ ] **Step 4: 변이** — V10·V11·V12·V13·V14·V22.
- [ ] **Step 5: 커밋** `주문 관리 2: A-506 짝 둘(from 이 다르면 409·짝 밖 422, 배송완료면 delivered_at), A-510 첫 송장이 배송중으로·배송중 수정·상태 칸 거부, 작업 로그 order.transition·order.shipment(같은 트랜잭션, 송장 끝 4자)`

### Task 3: 손님 쪽 — P-501·P-502·P-504·P-510 (스펙 PF-2~8·15·24, 2.2·2.7 #4·8~12, P3F-2·3·4·5·8(손님 쪽)·10·17, Review Focus 1·2·5)

**Files:**
- Create: `commerce/order/OrdersController.java`, 시험 `commerce/order/OrdersApiTest.java`
- Modify: `commerce/order/CheckoutController.java:271`(`moveSession` package-private + `grant.remove(orderId)` 한 줄)·`:426`(`phone` 을 package-private 으로 — 몸 그대로), `auth/RateLimitProperties.java`, 시험 `auth/RateLimiterTest.java:104`, `auth/AuthFixture.java:57-62`, `OpenApiFileTest`

**Interfaces:**
- Consumes: `CheckoutController.moveSession(HttpServletRequest, UUID)`·`ORDER_GRANT`, `EmailCheck.normalize`, `CheckoutController.phone(String raw, String field, Map<String, String> errors)`(숫자만 돌려주고 꼴이 아니면 `errors` 에 넣고 null — 비회원 조회는 `errors` 를 버리고 null 이면 실패로 본다), `OrderParts.lines`·`shipments`, `OrderStatus.move`, `ApiErrors.tooMany`, `RateLimiter`, `ClientIp`
- Produces: 처리기 넷(경로 표), 레코드(타입 절), 상수 `LOOKUP_FAILED`·`ALREADY`·`NOT_DELIVERED`·`NOT_FOUND`, 가림 `private static String maskName(String)`·`maskPhone(String)`·`maskEmail(String)`·`maskAddress(String)`(코드 포인트 단위)

- [ ] **Step 1: 실패하는 시험** — `OrdersApiTest`(`startShop` + 가짜 PG 설정은 필요 없다 — 주문은 SQL 행·grant 는 비회원 조회 성공으로 얻는다. 픽스처는 `OrderApiTest.java:86-89` 꼴로 `pg_stat_statements` 를 올린다. **`@BeforeEach` 가 `AopTestUtils.getUltimateTargetObject` 로 `lookupIp`·`lookupOrder` 를 둘 다 새 인스턴스로 바꾼다** — 한 시험의 셈·키 상한 1 이 뒤 시험으로 새지 않게, 스펙 7.4)
  - 「P3F_2_남의_없는_꼴_불량_grant_없는_주문은_P502_와_P510_이_같은_404」(몸 바이트까지, P-510 은 상태 그대로).
  - 「P3F_3_grant_는_그_주문만이고_P501_에_닿지_않는다」, 「P3F_3_회원_목록_21번째는_2쪽」, 「P3F_3_익명_P501_은_401」.
  - 「P3F_4_비회원_조회_성공은_새_세션_id_와_grant」(전화·대문자 이메일), 「P3F_4_실패_다섯은_상태와_몸이_같고_세션_쿠키가_없다」(헤더 집합 전체는 견주지 않는다), 「P3F_4_같은_주문_두_번이면_grant_에_하나」, 「P3F_4_grant_10개가_차면_가장_오래된_것이_빠진다」, 「P3F_4_꼴_불량은_번호_한도_키를_쓰지_않는다」(`AopTestUtils` 로 `lookupOrder` 를 키 상한 1 의 시간 창으로 바꾼다).
  - 중첩·별도 픽스처 「P3F_4_한도」(`g.pg.start(); TestShop.mark(…); g.startWith(false, "--ondolithj.rate-limit.guest-lookup-ip=5", "--ondolithj.rate-limit.guest-lookup-order-per-hour=3")` — `ReconcileApiTest.java:485-495` 꼴, 분 창이 바뀐 실패만 한 번 다시): 다른 번호 다섯 뒤 여섯째 429·`Retry-After`, 같은 번호 셋 뒤 넷째 429.
  - 「P3F_5_비회원_주문은_가리고_회원과_A505_는_원값」(스펙 P3F-5 예시 그대로 — 두 낱말 주소·8자리 전화 포함) + 가림 넷 단위 시험(한 글자 이름·서로게이트 쌍).
  - 「P3F_8_P502_배송_칸은_A505_와_같다」(SQL 송장 행).
  - 「P3F_10_delivered_만_확정」·「P3F_10_이미_확정이면_409_ALREADY_다른_상태는_NOT_DELIVERED」·「P3F_10_grant_로_비회원_확정_204」·「P3F_10_토큰_없으면_403」·「P3F_10_원시_연결이_confirmed_로_바꿔_두면_기다린_뒤_409」.
  - 「P3F_17_P501_과_A504_의_질의_수는_1행과_20행이_같다」 — `OrderApiTest.reads(String like)`(`:310-320`, `pg_stat_statements` 의 `calls` 합)와 같은 몸의 도우미를 이 클래스에 두고 `'%FROM orders%'` 의 호출 수가 1행·20행에서 같음을 본다(호출 전후 차이).
  - Review Focus 1·2·5 시험(위 이름).
  - Red: `-Dtest='OrdersApiTest'`.
- [ ] **Step 2: 구현** — 스펙 2.2 차례 그대로(IP 한도 → 꼴 → 번호 한도 → 대조 한 문장 → `moveSession`). 꼴: 번호는 `strip().toUpperCase(Locale.ROOT)` 뒤 `ORDER_NO`, 연락처는 `@` 가 있으면 `EmailCheck.normalize`, 없으면 전화 판정(숫자와 `-`, 숫자 8~15 — 아니면 실패). 실패는 모두 `Refused(NOT_FOUND 상태, LOOKUP_FAILED)`. P-502·P-510 술어는 스펙 PF-5 글자. 목록 쪽 읽기는 `StorefrontController` 꼴. `RateLimitProperties`·`RateLimiterTest`·`AuthFixture`(해석 1).
- [ ] **Step 3: Green** — `-Dtest='OrdersApiTest,CheckoutApiTest,OrderApiTest,PaymentApiTest,RateLimiterTest,RateLimitTest,OpenApiFileTest'`(세션 이동을 쓰는 3-C·3-D 시험이 그대로 지나는지), `npm run gen:api`.
- [ ] **Step 4: 변이** — V1~V9·V24·V25.
- [ ] **Step 5: 커밋** `주문 관리 3: 내 주문 목록(회원만)·주문 상세(소유권 술어, 비회원 주문은 가림, 배송 칸이 P-505), 비회원 조회(실패는 한 몸 404·IP 분당 5·번호 시간당 3·성공 때만 세션 이동과 grant), 구매확정(배송완료만, 이미 확정·그 밖 409)`

### Task 4: 자동 구매확정·A-512 칸 (스펙 PF-16·17, 2.7 #4·5, P3F-11·12)

**Files:**
- Create: `commerce/order/AutoConfirm.java`, 시험 `commerce/order/AutoConfirmTest.java`
- Modify: `commerce/order/PolicyController.java`, 시험 `commerce/order/PolicyApiTest.java`(:72 + 새 시험), `OpenApiFileTest`

**Interfaces:**
- Consumes: `OrderStatus.move`, `PolicyController.autoConfirmDays`, `Money.priceError`
- Produces: `void sweep()`, `void destroy()`, `PolicyController.AUTO_CONFIRM`·`autoConfirmDays(JdbcClient)`, `PolicyView`·`PolicyInput` 셋째 칸

- [ ] **Step 1: 실패하는 시험**
  - `AutoConfirmTest`(`startShop` + `lock_timeout`, 기동 뒤 `getBean(AutoConfirm.class).destroy()` — 해석 8): 스펙 P3F-11 목록 그대로 — 경계 `now() ± 1분`(8일), 설정 9, 설정 `"x"`·`"7"` 은 회차 건너뜀·WARN 한 줄(`OutputCaptureExtension`), `delivered_at` NULL 은 고르지 않음, 원시 연결이 `delivered_at = now()` 로 바꿔 둔 경쟁·`confirmed` 로 바꿔 둔 경쟁, 한 행 예외(시험 트리거)는 삼키고 나머지 확정, 101건은 100 + 1.
  - `PolicyApiTest` 「P3F_12_GET_은_칸_셋이고_기본_8」, 「P3F_12_8_과_90_은_저장_기록」, 「P3F_12_범위_밖_소수_문자열은_422」, 「P3F_12_칸이_빠지면_그대로」, 「P3F_12_깨진_값이면_GET_500」.
  - Red: `-Dtest='AutoConfirmTest,PolicyApiTest'`.
- [ ] **Step 2: 구현** — `PaymentExpiry` 꼴(생성자에서 타이머 시작, `DisposableBean`). 회차 처음에 `autoConfirmDays` — `IllegalStateException` 이면 WARN 하고 돌아간다. 주문마다 `tx.executeWithoutResult` 로 `LOCK`(같은 술어) → 0행이면 끝 → `move(DELIVERED, CONFIRMED)`. 각 행의 `RuntimeException` 은 클래스 이름만 WARN. `PolicyInput` 셋째 칸이 null 이면 그 키를 쓰지 않는다. 코드에 `ponytail:` 한 줄(굶김 — 스펙 PF-16).
- [ ] **Step 3: Green** — 같은 `-Dtest` + `OpenApiFileTest`, `npm run gen:api`.
- [ ] **Step 4: 변이** — V15·V16·V23.
- [ ] **Step 5: 커밋** `주문 관리 4: 자동 구매확정(배송완료 + A-512 일수, 1분 회차, 잠금 때 상태·시각을 다시 봄, 깨진 설정이면 건너뜀), A-512 자동 확정 칸(8~90, 기본 8, 빠지면 그대로)`

### Task 5: 기간 조회 — `Period`·A-504·A-601·A-603·백엔드 전체 (스펙 PF-18, P3F-13·14(기간), 원문 GAP-34)

**Files:**
- Create: `shared/Period.java`, 시험 `shared/PeriodTest.java`
- Modify: `commerce/orderview/AdminOrdersController.java`(기간·`clock`), `admin/OplogController.java`(기간·`clock`·`total` 술어·주석), `commerce/payment/ReconcileController.java`(A-603 기간 — A-508 무수정), 시험 `AdminOrdersApiTest`·`admin/OplogApiTest`·`commerce/payment/ReconcileApiTest`(새 시험만), `OpenApiFileTest`

**Interfaces:**
- Consumes: Task 1 A-504, 기존 A-601·A-603
- Produces: `Period.read(String from, String to, ZoneId zone, Map<String, String> errors)`, 세 처리기의 `volatile Clock clock`, 응답의 `from`·`to`

- [ ] **Step 1: 실패하는 시험**
  - `PeriodTest`(앱 없이): 스펙 P3F-13 의 단위 단언(서울·UTC 9시간 차, 한쪽만, 둘 다 없음, 꼴 셋, 시작 > 종료).
  - 처리기 셋(`AopTestUtils` 로 `clock = Clock.fixed(…, Asia/Seoul)`): 경계 행 넷(`2026-12-12T23:59:59+09:00`·`2026-12-13T00:00:00+09:00`·`2026-12-13T23:59:59+09:00`·`2026-12-14T00:00:00+09:00`)에서 `from = to = 2026-12-13` 은 가운데 둘 — A-504(`AdminOrdersApiTest`)·A-601(`OplogApiTest`, `operation_logs` 행은 SQL 로 — append-only 라 INSERT 만)·A-603(`ReconcileApiTest`). 「GAP_34_기본_시계의_zone_은_시스템_시간대」(바꾸기 전 `clock.getZone()` 셋이 `ZoneId.systemDefault()`). A-601 「기간을_걸면_total_은_기간_안의_행_수」(V27). A-504 상태 + 기간 함께.
  - Red: `-Dtest='PeriodTest,AdminOrdersApiTest,OplogApiTest,ReconcileApiTest'`.
- [ ] **Step 2: 구현** — `Period.read` 는 스펙 PF-18. 처리기는 `Period p = Period.read(from, to, clock.getZone(), errors)`, 오류면 `FieldErrors`. 목록·`total`(A-601)에 같은 술어. A-601 의 `ponytail:` 주석은 스펙 12.3 Ruling 4 글자로 고친다. A-508 코드는 손대지 않는다.
- [ ] **Step 3: Green** — 같은 `-Dtest` + `OpenApiFileTest`, `npm run gen:api`.
- [ ] **Step 4: 변이** — V17·V27.
- [ ] **Step 5: 백엔드 전체 한 번** — `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test`. 실패가 있으면 해석 1 표 안인지 보고, 표 밖이면 멈춰 보고한다. 통과 수(surefire 보고서로 셈)를 ledger 에.
- [ ] **Step 6: 커밋** `주문 관리 5: 기간 조회(서버 시간대 하루 경계, 기본 없음·상한 없음) — A-504·A-601(total 도 기간 안)·A-603, 기본 시계가 시스템 시간대임을 시험이 본다`

## 프런트(Task 6~7)

### Task 6: 공개 화면 — 내 주문·주문 상세·비회원 조회·바닥글·띠 (스펙 PF-26·27, 5절, P3F-18(쇼핑몰))

**Files:**
- Create: `src/front/src/features/storefront/{OrderList,OrderDetail,GuestLookup}.tsx`(+ `.test.tsx`), `src/front/src/shared/lib/orderStatus.ts`(+ `.test.ts`)
- Modify: `features/storefront/index.tsx`(`SCREENS` 에 `orders`·`order`·`guest`), `app/App.tsx:98-105` 근처(`/orders`·`/orders/guest`·`/orders/:orderNo` — `ShopRoute`, `/:slug` 앞), `features/site/SiteFooter.tsx`(+`shop` prop), `features/site/PublicShell.tsx:47`, `features/storefront/ShopBar.tsx`

**Interfaces:**
- Consumes: Task 3 경로·`schema.d.ts` 의 `MyOrderList`·`MyOrder`·`GuestFound`, `useMe`, `ConfirmButton`, `linkHref`, `won`
- Produces: `export const ORDER_STATUS: Record<string, string>`(16 코드 → 원문 14 이름)·`export function orderStatusLabel(code: string): string`(모르는 코드는 그대로), 쿼리 키 `["shop", "orders", page]`·`["shop", "order", orderNo]`

- [ ] **Step 1: 실패하는 시험** — 스펙 P3F-18 의 쇼핑몰 쪽: `OrderList.test`(목록·다음·로그인 전 링크 둘), `OrderDetail.test`(가린 값 그대로, 배송 링크는 `linkHref` 통과만·`javascript:` 면 링크 없음·`rel="noopener noreferrer"`, `delivered` 에서만 「구매확정」·확인 대화·204 뒤 다시 읽기, 409 문구, 404 면 비회원 조회 링크), `GuestLookup.test`(성공 이동·404·429 문구, 칸 둘), `orderStatus.test`(16개·모르는 코드), `SiteFooter.test` 「shop_이면_비회원_주문_조회_링크」·「cms_면_없다」, `ShopBar` 의 「주문 조회」 링크.
- [ ] **Step 2: 구현** — 화면 글자는 스펙 5절. 모든 값은 글자로 그린다.
- [ ] **Step 3: Green** — `npx vitest run src/features/storefront src/features/site src/shared/lib/orderStatus.test.ts` 와 `npm run typecheck`.
- [ ] **Step 4: 커밋** `주문 관리 6: 쇼핑몰 내 주문·주문 상세(배송 조회 링크·구매확정)·비회원 주문 조회, 바닥글 「비회원 주문 조회」(shop 일 때만)·띠 「주문 조회」, 상태 이름 16`

### Task 7: 관리 화면 — 주문 목록·상세·정책 칸·기간 칸 (스펙 PF-27, 2.4, 5절, P3F-18(관리), 해석 4·6, Review Focus 4)

**Files:**
- Create: `features/admin/shop/{OrdersPage,OrderPage}.tsx`(+ `.test.tsx`), `shared/ui/PeriodFilter.tsx`(+ `.test.tsx`)
- Modify: `features/admin/shop/index.tsx`(`SCREENS`), `features/admin/AdminLayout.tsx`(형·항목 둘·`orders` 표지·`adminRoutes`), `features/auth/AdminGate.tsx:18`, `features/admin/shop/PolicyPage.tsx`, `features/admin/OplogPage.tsx`(`PeriodFilter`·이름표 둘), `features/admin/shop/WebhooksPage.tsx`(`PeriodFilter`), 시험 해석 1 의 Task 7 행

**Interfaces:**
- Consumes: Task 1·2·4·5 경로와 스키마, `useSite`(`order_view`), `useMe`(`can`), `orderStatusLabel`(Task 6), `ConfirmButton`
- Produces: `export function PeriodFilter(props: { from?: string; to?: string; onChange(p: { from?: string; to?: string }): void }): JSX.Element`(빠른 단추 7·30·90일 — 「오늘」은 브라우저 날짜), `adminRoutes(site: { shop: boolean; orderView: boolean })`

- [ ] **Step 1: 실패하는 시험** — `OrdersPage.test`(상태·기간·바꾸면 1쪽·다음), `OrderPage.test`(스펙 2.4 표의 넷, 선택지 = 응답 `carriers`, `type: cms` 면 단추·칸 없음, Review Focus 4 「409_뒤에는_문구를_보이고_다시_읽어_단추가_바뀐다」), `PeriodFilter.test`(고정 시각에서 빠른 단추 셋의 날짜, 빈 칸은 `onChange` 에 없다), `PolicyPage.test`(셋째 칸·저장 본문), `AdminLayout.test`(「주문」 메뉴는 `order_view` 이고 `order.view` 일 때, cms + `order_view` 에서 `shop/orders` 라우트가 있고 `shop/products` 는 없다), `OplogPage.test`·`WebhooksPage.test` 에 기간 시험 하나씩(빈 기간이면 요청 글자가 지금과 같다 — 기존 단언 그대로).
- [ ] **Step 2: 구현** — 해석 6. 쿼리 키 `["shop", "admin", "orders", status, from, to, page]`·`["shop", "admin", "order", orderNo]`, 전이·송장 성공 뒤 둘 다 무효화.
- [ ] **Step 3: Green** — `npx vitest run src/features/admin src/features/auth src/shared/ui/PeriodFilter.test.tsx` 와 `npm run typecheck`.
- [ ] **Step 4: 커밋** `주문 관리 7: 관리 주문 목록(상태·기간)·주문 상세(배송 준비로·발송 처리·송장 고치기·배송 완료로, cms 면 읽기만), 커머스 정책 자동 확정 칸, 작업 로그·웹훅 이력 기간 칸, 「주문」 메뉴는 order_view`

## 마감(Task 8)

### Task 8: ▶ E2E·빌드 예산·문서·전체 시험 (스펙 P3F-19·20, 5절 예산, 7.5, 8절 결과 줄)

**Files:**
- Create: `src/front/e2e/shop-orders.spec.ts`
- Modify: `docs/decisions.md`(「Phase 3-F 구현 결과」 절), `docs/appendix-a.md`(FR-604·FR-616·FR-706·FR-712), `docs/appendix-b.md`(P-501~P-505·P-510·A-504~A-506·A-510·A-512·A-601·A-603 — P-505 는 「P-502 에 흡수」), 스펙 결과 줄(P3F 마다 「결과(3-F)」, 8절 실측 결과), 개요 3-F 절 결과 줄

**Interfaces:**
- Consumes: 모든 Task, `e2e/stack.ts`(시험마다 새 스택)
- Produces: 결정 문서 절(바뀐 기존 시험·Ruling 후보·R 결과·묶음 표·D86 대조·미실행)

- [ ] **Step 1: E2E** — `shop-orders.spec`: 스펙 P3F-19 흐름 둘(비회원 주문 → 바닥글 조회 → 가린 상세 → 관리자 전이·송장 → 손님 배송 링크·구매확정 / 종료 상태만 남긴 뒤 cms 전환 → 관리 「주문」 메뉴·단추 없음·`/orders/guest` 찾을 수 없음). jar 를 먼저 빌드하고 그 spec 만 → Green.
- [ ] **Step 2: 빌드 예산** — `cd src/front && nice -n 19 npm run build`, 「larger than 500 kB」 0줄. 스펙 5절 표(`index` +0.5·`AdminGate` +2.5·`shop` +12·`storefront` +9 kB 이하)와 견준다. **넘으면 멈추고 주 세션에 보고한다**(3-E R-B-8 처럼 예산을 고칠지·줄일지는 주 세션이 정한다).
- [ ] **Step 3: 전체** — `nice -n 19 mise run test`(셸 + 백엔드 + 프런트), `nice -n 19 mise run e2e`. 숫자를 기준선과 견준다. E2E 컨테이너 잔여 0.
- [ ] **Step 4: 문서** — 결정 문서 절(3-E 절 꼴): 커밋 표, 「사용자 확인 전 — 최종 보고 항목」(스펙 그대로 + 구현 Ruling), 바뀐 기존 시험, 실측 결과, 묶음 표, D86 대조, **미실행**(택배사 주소 다섯·프록시 IP·메모리 측정). 부록 A·B·개요 결과 줄.
- [ ] **Step 5: 커밋** `주문 관리 8: E2E shop-orders.spec(비회원 조회·전이·송장·구매확정, cms + 주문 있음), 빌드 묶음 크기, 3-F 구현 결과·부록 A·B·스펙 결과 줄`

---

## 변이 번호 표 (스펙 7.2 — 스물일곱 행)

| # | Task | 변이(스펙 7.2 글자) | Red 시험 |
|---|---|---|---|
| V1 | 3 | P-502 술어 `order_no = ?` 만 | P3F-2 |
| V2 | 3 | 비회원 조회 `user_id IS NULL` 뺌 | P3F-4 |
| V3 | 3 | 연락처를 보지 않음 | P3F-4 |
| V4 | 3 | IP 한도 결과 무시 | P3F-4 한도 |
| V5 | 3 | 번호 한도를 꼴 앞으로 | P3F-4 키 상한 1 |
| V6 | 3 | 성공에 세션 이동 없음 | P3F-4 세션 id |
| V7 | 3 | 실패에 `getSession(true)` | P3F-4 세션 쿠키 |
| V8 | 3 | P-501 에 grant 술어 | P3F-3 |
| V9 | 3 | 가림 끔 | P3F-5 |
| V10 | 2 | `from` 불일치 무시·`move` 거짓을 204 | P3F-6 |
| V11 | 2 | 짝 검사를 `canMove` 로 | P3F-7 |
| V12 | 2 | A-510 첫 입력에 `move` 없음 | P3F-8 |
| V13 | 2 | A-510 을 `from` 없이 상태로 가름 | P3F-8 동시 첫 입력 |
| V14 | 2 | `delivered_at` 안 적음 | P3F-9(Task 4 에서 P3F-11 도) |
| V15 | 4 | 잠금 술어에서 시각 뺌 | P3F-11 |
| V16 | 4 | 설정 무시·8 고정 | P3F-11 |
| V17 | 5 | `Period` 가 UTC | P3F-13 |
| V18 | 1 | A-504 `LIMIT 20` | P3F-14 |
| V19 | 1 | 모드 읽기 한 문장 | P3F-15 ① |
| V20 | 1 | `checkOrderView` 뺌 | P3F-15 `GuardCheckTest` |
| V21 | 1 | CMS_ORDERS 에 `CommerceModule` | P3F-15 `CmsOrdersModeTest` |
| V22 | 2 | 기록에 송장 전체 | P3F-8 |
| V23 | 4 | A-512 하한 1 | P3F-12 |
| V24 | 3 | P-510 이 상태를 안 보고 `move(지금, confirmed)` | P3F-10 |
| V25 | 3 | P-510 잠금 술어 `order_no = ?` 만 | P3F-2 |
| V26 | 1 | `checkOrderView` 가 GET 을 「포함」하면 통과 | P3F-15 GET+POST 섞인 매핑(메서드 없는 매핑은 `contains` 에서도 문제로 잡혀 Red 가 나지 않는다 — 구현 Task 1 정정) |
| V27 | 5 | A-601 `total` 에 기간 술어 없음 | P3F-14 |

- Task 별: 1 다섯(V18~21·26), 2 여섯(V10~14·22), 3 열하나(V1~9·24·25), 4 셋(V15·16·23), 5 둘(V17·27). 스펙 9절의 배분과 다르다(해석 7).

## 완료 기준 대조표 (스펙 7.1)

| P3F | Task | P3F | Task |
|---|---|---|---|
| 1 | 1 | 11 | 4 |
| 2 (①) | 3 | 12 | 4 |
| 3 (②) | 3 | 13 (⑥) | 5 |
| 4 (③) | 3 | 14 (⑦) | 1(쪽)·5(기간·A-601 total) |
| 5 | 3 | 15 | 1 |
| 6 (④) | 2 | 16 | 1 |
| 7 | 2 | 17 | 3 |
| 8 (⑤) | 2(관리)·3(P-502) | 18 | 6·7 |
| 9 | 2 | 19 | 8 |
| 10 | 3 | 20 | 1~5(경로마다) |

## 묶음 경계와 PR 경계

- PR 은 하나(`feat/phase3f-orders`, V26). 커밋 여덟 + 보정.
- 백엔드 Task 1~5 는 차례가 있다(Task 2 의 A-505 단언은 Task 1, Task 3 의 P-502 배송 칸은 Task 1 `OrderParts`, Task 5 는 Task 1 의 A-504). 프런트 Task 6·7 은 Task 1~5 의 `schema.d.ts` 위에서, Task 7 은 Task 6 의 `orderStatusLabel` 을 쓴다.
- Task 1 이 가장 크다(실측·마이그레이션·모드·기동 점검·A-504/505). 나누지 않는 까닭: `ORDER_VIEW`·V26 시드·첫 `order.view` 애너테이션이 같은 커밋이어야 기동 점검과 `LauncherTest` 가 중간에 깨지지 않고, 모드 시험(`CmsOrdersModeTest`)은 A-504 가 있어야 선다.

## 자체 검토

1. **스펙 덮기**: PF-1~27 — 1(Architecture·Task 1~4), 2~8·15·24(Task 3), 9~11·14·21(Task 2), 12·13·19·20·22·23·25(Task 1), 16·17(Task 4), 18(Task 5), 26·27(Task 6·7). 2.6 의 P-905 행·Ruling 6 은 Task 1 `CmsOrdersModeTest` 의 웹훅 404. R-17·R-18 은 코드가 아니라 결정 문서 「최종 보고 항목」(Task 8). 12.4 질문 1(A-601 해석)·4(`order_view` 이름)는 이 계획이 스펙대로 두었다 — 주 세션이 바꾸면 Task 5·1 의 한 줄.
2. **문구·이름 대조**: 레코드 이름 열넷은 `openapi.json` 과 겹치지 않음(확인). `ORDER_TRANSITION`·`ORDER_SHIPMENT`·`ORDER_VIEW`·`CMS_ORDERS`·`checkOrderView`·`markOrders`·`autoConfirmDays`·`Period.read`·`orderStatusLabel`·`adminRoutes(site)` 가 Task 사이에 같은 글자다.
3. **바뀌는 기존 시험**: 스펙 7.3 + `MeTest`(해석 2)·`RateLimiterTest`·`AuthFixture`. 표 밖이 깨지면 멈춘다.
4. **Review Focus**: 다섯 모두 소유 Task 의 시험 이름이 있다.
5. **분량**: 스펙(615줄)보다 짧다. 코드 몸은 없고 시그니처·SQL 글자·시험 이름·단언만 있다.
