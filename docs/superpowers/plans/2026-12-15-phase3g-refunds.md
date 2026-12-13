# Phase 3-G 취소·부분 환불·영수증(P-506~P-509·A-507) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 손님은 배송 전 주문을 취소하고(곧바로 `cancelled`·재고 전부 복원·남은 결제액 환불) 품목 단위 환불을 요청한다. 관리자는 A-505 에서 환불을 접수·실행·다시 확인·거부·사람 확인으로 닫는다. 금액은 서버가 셈하고(거부가 끼어도 합이 할인후 금액과 같다) 누적 환불은 DB CHECK 가 막는다. PG 취소는 한 함수만 부르고 늘 조회가 먼저다. 손님 주문 상세에 취소·환불 내역과 주문서(영수증) 화면이 생긴다.

**Architecture:**
- 마이그레이션은 `V27__refunds.sql` 하나다(스펙 4절 SQL 그대로). **새 의존성은 없다.**
- 새 백엔드 코드는 `commerce.payment` 의 둘이다.
  - `Refunds`: 금액 식·접수·전체 취소·보내기·거부·사람 확인. PG 취소를 부르는 유일한 곳이다.
  - `RefundController`: 처리기 여덟(손님 둘·관리 여섯).
- 고치는 기존 코드
  - `PaymentGateway`(`PgPayment.balance`), `TossGateway`(취소 명시 거절 표·`balanceAmount`)
  - `PaymentController`(`LOCK_ORDER`·`me`·`grant` 를 package-private 으로 — 몸 그대로)
  - `ReconcileController`(승인 결제 갈래), `OrdersController`(P-510·P-502 칸), `AutoConfirm`(술어), `OrderParts`(품목 칸 둘·환불 레코드), `AdminOrdersController`(A-505 칸)
  - 코어: `Permission` 둘, `OperationLog.Action` 둘, `SiteTypeController.OPEN_ORDERS`
- 프런트
  - storefront chunk: `OrderDetail` 의 취소·부분 환불·내역, 새 `Receipt`
  - shop chunk: `OrderPage` 의 「취소·환불」 구역, `PaymentsPage` 문구 셋

**Tech Stack:** 3-F 와 같고 판을 바꾸지 않는다. Spring Boot 4.1.2, Java 25, Spring Security 7.1.2, PostgreSQL 18, Flyway(Boot 관리 판), Jackson 3(`tools.jackson`), springdoc 3.2.0(시험 전용), React 19.3.1, React Router 8.5.1, TanStack Query 5.107.1, Vitest 5.1.0, Playwright 1.65.0.

**Spec:** `docs/superpowers/specs/2026-12-15-phase3g-refunds-design.md`(독립 검토 반영본 — 14절)
- 담긴 것
  - 결정 PG-1~PG-31, 2절 동작(2.1 상태·2.2 `send`·2.3 전체 취소·2.4 접수·2.5 거부·2.6 잠금·2.7 경쟁 19행·2.8 빠져나가는 길)
  - 3절 API, 4절 V27, 5절 어댑터, 6절 화면·예산, 7절 보안
  - 8절 P3G-1~30·변이 37행·바뀌는 시험·미실행, 9절 실측 일곱
  - 13절 R-1~13·Ruling 1~3·넘기는 질문·미룸
- 결정 문서 `docs/decisions.md` 「Phase 3-F 구현 결과」. 3-F 계획의 「3-F 에서 정한 것」(이름·문구·상수)은 그대로 쓴다.
- Task 에이전트는 실행 세션이 준 지침 파일과 ledger 를 먼저 읽는다.

**메모리 측정은 Phase 3 끝에 한 번 한다**(개요 6절). 이 계획에 측정 Task 는 없다.

## Global Constraints

이어받는 것: 3-F 계획 Global Constraints 를 그대로 따른다. 아래는 바뀐 것과 3-G 에 더한 것이다.
- **바깥 망을 부르지 않는다.** `api.tosspayments.com` 을 부르지 않는다. 토스 어댑터 시험은 `TossGatewayTest` 의 127.0.0.1 JDK `HttpServer` 로만 돈다. 실제 토스 왕복은 「미실행(CQ2 — 사용자 몫)」이다(스펙 8.4).
- 시험 값
  - 결제 키 `tpay-FAKE-…`, 시크릿 `FakeGateway.SECRET_KEY`, 요청 키는 `UUID.randomUUID()` 의 소문자.
  - 가상계좌 원문은 `{"virtualAccount":{"accountNumber":"X0000000000"}}` 같은 지어낸 값이다.
- TDD
  - 바뀌는 기존 시험은 해석 1 표에 있는 것뿐이다. **표 밖의 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.**
  - 시험 이름은 글자로 시작한다(`P3G_…`·한글).
- **돈을 쓰는 통합 시험은 시험마다 끝에서 `RefundFixture.ledgerHolds(f, orderId)` 를 부른다**(스펙 8.1 머리말 — 검토 I-4). 예외는 SQL 로 선점액만 만드는 P3G-5 ⓑ·ⓒ 하나다(Task 1 Step 4).
- **변이는 「변이 번호 표」(서른일곱 행 — 스펙 8.2)에만 건다.** 원복은 스크래치 사본으로 하고, `git checkout <파일>`·`git restore` 를 쓰지 않는다.
- 처리기·트랜잭션
  - 처리기에는 `@Transactional` 을 달지 않는다. 쓰기는 `TransactionTemplate` 안에서 한다.
  - **PG 호출(`cancel`·`lookup`)은 트랜잭션과 DB 연결 밖에서 한다**(3-D PD-13).
  - 상태를 바꾸는 모든 문장은 주문 행 `FOR NO KEY UPDATE` 뒤에 둔다. 잠금 순서는 스펙 2.6 을 따른다.
  - `OrderStatus` 는 고치지 않는다(`move` 만 쓴다).
- 오류 응답
  - 오류는 Problem Details, JSON 은 snake_case 다.
  - 404·409·422·503 은 `Refused(status, 상수)`·`FieldErrors` 로 낸다.
  - 손님 쪽 404 는 P-502 와 바이트까지 같은 몸이다(`OrdersController.NOT_FOUND` 와 같은 글자 「찾을 수 없습니다」).
- 커밋 메시지는 Task 마다 적힌 `환불 N: …`(한국어)다. 커밋 전 `bash scripts/check-public.sh <바뀐 파일>` 이 exit 0 이어야 한다. push 하지 않는다. ledger 한 줄과 Task 보고(15줄 이내)는 3-F 꼴이다.
- 사용자 확인 전 항목(스펙 「최종 보고 항목」)에 닿는 판단이 생기면 멈춰 보고한다. R-12 의 냉각 1시간·명시 거절 일곱은 스펙 값 그대로 쓴다.

3-G 에서 정한 것
- 경로(응답 코드 집합은 OpenAPI 애너테이션에 그대로)

  | 메서드·경로 | 처리기 | 권한 | 성공 | 오류 | Task |
  |---|---|---|---|---|---|
  | `POST /api/shop/orders/{orderNo}/cancel` | `RefundController.customerCancel` | `@PublicApi`(CSRF) | 200 `CancelResult` | 403·404·409·422 | 1(보내기는 2) |
  | `POST /api/shop/orders/{orderNo}/refunds` | `customerRefund` | `@PublicApi`(CSRF) | 201·200 `RefundAccepted` | 403·404·409·422 | 1 |
  | `POST /api/admin/shop/orders/{orderNo}/cancel` | `adminCancel` | `ORDER_CANCEL` + 재인증 | 200 `CancelResult` | 401·403·404·409·422·429·500 | 1(보내기는 2) |
  | `POST /api/admin/shop/orders/{orderNo}/refunds` | `adminRefund` | `ORDER_REFUND`(+PG-14) + 재인증 | 201·200 `RefundAccepted` | 401·403·404·409·422·429·500 | 1(보내기는 2) |
  | `POST …/refunds/{refundId}/execute` | `execute` | 〃 | 200 `RefundResult` | 401·403·404·409·429·500·503 | 2 |
  | `POST …/refunds/{refundId}/recheck` | `recheck` | 〃 | 200 `RefundResult` | 〃 | 2 |
  | `POST …/refunds/{refundId}/reject` | `reject` | `ORDER_REFUND`(+PG-14), 재인증 없음 | 204 | 401·403·404·409·422·429 | 3 |
  | `POST …/refunds/{refundId}/resolve` | `resolve` | 〃 + 재인증 | 200 `RefundResult` | 401·403·404·409·422·429·503 | 3 |
  | `GET /api/shop/orders/{orderNo}`(기존) | 그대로 | 그대로 | `MyOrder` + `refunds`, `OrderLine` + 칸 둘 | — | 5 |
  | `GET /api/admin/shop/orders/{orderNo}`(기존) | 그대로 | 그대로 | `AdminOrder` + `refunds` | — | 5 |

- 타입
  - OpenAPI 스키마 이름 = 레코드 이름이다. 새 이름 열둘이 `src/front/openapi.json` 과 겹치지 않음을 확인했다.
  - `RefundController` 입력(package-private):
    - `RefundItemInput(UUID orderItemId, Integer quantity)`
    - `RefundInput(String requestKey, List<RefundItemInput> items, String reason)`
    - `CancelInput(String requestKey, String reason)`
    - `RejectInput(String reason)`
    - `ResolveInput(String reason, Boolean direct)`
  - `RefundController` 응답:
    - `RefundAccepted(UUID refundId, long amount, String status, @Schema(nullable = true) String result)`
    - `CancelResult(String orderStatus, @Schema(nullable = true) RefundBrief refund, @Schema(nullable = true) String result)`
    - `RefundBrief(UUID id, String status, long amount)`
    - `RefundResult(UUID refundId, String status, String result, @Schema(nullable = true) String pgCode, @Schema(nullable = true) String doneVia)`
  - `Refunds`(package-private `@Component` — 생성자는 `JdbcClient, TransactionTemplate, JsonMapper, PaymentSettings, OperationLog`):
    - `static long amount(long net, int n, int settled, int q, long live)` = `Math.max(0, Math.floorDiv(net * (settled + q), n) - live)`
    - `record Owner(UUID userId, UUID[] grant)` — 손님 소유권. 관리 경로는 `null` 을 넘긴다.
    - `record Accepted(UUID refundId, long amount, String status, boolean created)` — `created` 가 거짓이면 같은 키의 첫 건이다.
    - `record Cancelled(String orderStatus, UUID refundId, long amount, boolean created)` — `refundId` 는 nullable.
    - `record Result(UUID refundId, String status, String result, String pgCode, String doneVia)`
    - `Accepted request(String orderNo, Owner owner, Actor admin, String ip, RefundInput in)`(Task 1)
    - `Cancelled cancel(String orderNo, Owner owner, Actor admin, String ip, CancelInput in)`(Task 1)
    - `Result send(String orderNo, UUID refundId, String expected, Actor admin, String ip)`(Task 2). `expected` 는 `"requested"`(실행·입구 셋 뒤) 또는 `"sent"`(다시 확인)이고, 다르면 409 `CHANGED` 다. 손님 P-506 뒤 호출은 `admin = null` 이다(기록 없음).
    - `void reject(String orderNo, UUID refundId, String reason, Actor admin, String ip)`(Task 3)
    - `Result resolve(String orderNo, UUID refundId, String reason, boolean direct, Actor admin, String ip)`(Task 3)
  - `PaymentGateway.PgPayment` 끝에 `Long balance`(8번째 칸)를 둔다. 6·7인자 생성자는 `balance = null` 로 남긴다(Task 2).
  - `OrderParts`(Task 5):
    - `OrderLine(UUID id, …기존 여섯…, int settledQuantity)`
    - `RefundItemView(String productName, String optionLabel, int quantity, long amount)`
    - `RefundView(UUID id, String kind, String status, @Schema(nullable = true) String doneVia, String requester, long amount, String reason, @Schema(nullable = true) String rejectReason, OffsetDateTime createdAt, @Schema(nullable = true) OffsetDateTime doneAt, List<RefundItemView> items)`
    - `AdminRefundView(…RefundView 열하나 그대로…, int attempt, @Schema(nullable = true) String pgCode, @Schema(nullable = true) OffsetDateTime sentAt, @Schema(nullable = true) OffsetDateTime recheckUntil, @Schema(nullable = true) OffsetDateTime retryAfter)`
    - 읽기 둘: `public static List<RefundView> refunds(JdbcClient jdbc, UUID orderId)`, `public static List<AdminRefundView> adminRefunds(JdbcClient jdbc, UUID orderId)`. 차례는 `created_at, id` 이고, 품목은 질의 하나로 모아 붙인다.
    - 상수 `public static final String REFUND_WINDOW = "14 days"`, `REFUND_COOL_DOWN = "1 hour"` — `Refunds` 와 A-505 가 같은 글자를 쓴다(Task 2 에서 만든다).
- SQL 글자(스펙이 정한 술어)
  - 살아 있는 금액 `L`: `SELECT coalesce(sum(ri.amount), 0) FROM refund_items ri JOIN refunds r ON r.id = ri.refund_id WHERE ri.order_item_id = ? AND r.status <> 'rejected'`
  - 우리 합 `d`: `SELECT coalesce(sum(amount), 0) FROM refunds WHERE payment_id = ? AND status = 'done' AND done_via <> 'direct'`
  - busy: `SELECT EXISTS (SELECT 1 FROM refunds WHERE payment_id = ? AND status = 'sent' AND id <> ?)`
  - 열린 환불 `OPEN_REFUND`: `EXISTS (SELECT 1 FROM refunds r WHERE r.order_id = o.id AND r.status IN ('requested', 'sent'))`
  - 가상계좌: `jsonb_typeof(p.raw_response -> 'virtualAccount') = 'object'`
  - 환불할 결제: `… FROM payments WHERE order_id = ? AND kind = 'order' AND status = 'approved' FOR NO KEY UPDATE`(0행이면 422 `NO_PAYMENT`)
  - 관리 잠금 `LOCK_ADMIN`: `SELECT o.id, o.status, o.total_amount, o.order_no FROM orders o WHERE o.order_no = ? FOR NO KEY UPDATE`. 손님 잠금은 `PaymentController.LOCK_ORDER` 와 인자 꼴 `(orderNo, me, grant)` 그대로(해석 5).
  - 14일·냉각: `clock_timestamp() < sent_at + interval '14 days'`, `clock_timestamp() >= sent_at + interval '1 hour'`
- 고정 문구(서버, `Refunds` 상수 — 스펙이 글자를 정한 것)
  - `NOT_CANCELLABLE` 「배송이 시작된 주문은 취소할 수 없습니다 — 부분 환불을 요청하세요」(PG-9)
  - `ALREADY_CANCELLED` 「이미 취소된 주문입니다」(PG-10)
  - `OVER` 「환불 가능 금액을 넘었습니다」(PG-8)
  - `NO_PAYMENT` 「환불할 결제가 없습니다」(PG-11)
  - `errors.items` 「남은 수량을 넘습니다」(PG-11)
  - `BUSY` 「다른 환불을 보내고 있습니다」(PG-6)
  - `NO_REJECT` 「취소된 주문의 환불은 거부할 수 없습니다 — 다시 실행하거나, PG 밖에서 돌려줬으면 「직접 돌려줌」으로 닫으세요」(PG-13)
  - `NO_TRACE` 「결제사에 이 환불의 흔적이 없습니다 — 돌려주지 않았으면 거부하세요」(PG-31)
  - `DISABLED` 「결제 설정을 확인하세요」(PG-19, 503)
  - `OrdersController.REFUND_OPEN` 「처리 중인 취소·환불이 있어 확정할 수 없습니다」(PG-21)
  - 토스 `cancelReason`: `CANCEL_REASON` 「주문 취소」, `PARTIAL_REASON` 「부분 환불」(PG-20)
  - 스펙이 정하지 않은 글자는 해석 7 이다.
- 상수
  - `Permission` 끝(`ORDER_VIEW` 뒤): `ORDER_CANCEL("order.cancel", false, false, true)`, `ORDER_REFUND("order.refund", false, false, true)`
  - `OperationLog.Action` 끝: `ORDER_CANCEL("order.cancel", "order")`, `ORDER_REFUND("order.refund", "order")`
  - `TossGateway.CANCEL_DECLINED` = 스펙 5절의 일곱 — `REFUND_REJECTED, EXCEED_CANCEL_AMOUNT_DISCOUNT_AMOUNT, NOT_CANCELABLE_PAYMENT, NOT_ALLOWED_PARTIAL_REFUND, NOT_ALLOWED_PARTIAL_REFUND_WAITING_DEPOSIT, EXCEED_MAX_REFUND_DUE, NOT_CANCELABLE_PAYMENT_FOR_DORMANT_USER`
  - `pg_code` 에 넣는 값
    - 우리가 붙이는 것: `NO_TRACE`(Done 인데 `c' = d`), `NOT_APPLIED`(새 키로 돌림), `OTHER_ORDER`(취소 응답의 주문번호가 다름)
    - Unknown 이면 `Outcome.Unknown.reason` 앞 100자, Declined·BadKey 면 그 코드
- 3-G 가 **하지 않는 것**: 스펙 0.3 과 13.4(미룸)이다. 메모리 측정도 하지 않는다.

## 스펙 해석(스펙이 침묵하거나 코드와 갈리는 곳 — 「Ruling 후보」는 사용자 확인 전)

1. **바뀌는 기존 시험**(스펙 8.3 + 해석 3·10 — 단언 완화가 아니다). 결정 문서 「바뀐 기존 시험」에 옮긴다.

   | 시험 | 자리(확인) | 바꿈 | Task |
   |---|---|---|---|
   | `MigrationTest` | 판 목록·마지막 판, 권한 수 단언(33 이 여덟 곳 — `grep -c`), :974 `orders`·:979 `order_items` 칸 목록, `payments` 칸 목록 | `"27"`, 35, `settled_quantity`·`refunded_amount` | 1 |
   | `admin/SystemApiTest` | 판 목록 | `"27"` | 1 |
   | `auth/MeTest` | :88·:91 `hasSize(33)`, :162 | 35, `"order.cancel", "order.refund"` | 1 |
   | `admin/RolesApiTest` | :634-637 operator | 〃 | 1 |
   | `LauncherTest` 「P3A1_9_cms_…」 | :79 | `"…, order.view, order.cancel, order.refund"` | 1 |
   | `auth/ReauthTargetsTest` | `TARGETS`·`NOT_TARGETS`(:51) | 대상 다섯(관리 `/cancel`·`/refunds`=1, `execute`·`recheck`=2, `resolve`=3), 대상 아님 `reject`(3) | 1~3 |
   | `OpenApiFileTest`·`openapi.json`·`schema.d.ts` | 경로 목록 외 | Task 마다 | 1~3·5 |
   | `fixture/payment/FakeGateway`(시험 코드) | — | 해석 3 | 2 |
   | `commerce/payment/ReconcileApiTest` | :410 `diff(…)` 직접 호출 | 인자 `0, 0` 을 더함(표 칸 그대로) | 4 |
   | `commerce/order/OrdersApiTest`·`orderview/AdminOrdersApiTest` | 응답 칸 집합 단언 | `refunds`, 품목 `id`·`settled_quantity` | 5 |
   | 프런트 `OrderDetail.test`·`OrderPage.test` | 응답 고정값 | 새 칸 셋 | 6·7 |

   - 그대로 지나야 하는 것: `GuardCheckTest`(새 권한은 애너테이션이 쓰므로 WARN 0 — Task 1 에서 확인), `GatingTest`, `CmsOrdersModeTest`(새 POST 는 `commerce.payment` 라 CMS_ORDERS 에서 등록되지 않는다), `DepositExpiryTest`(취소 해석을 바꿔도 `Done` 이 아니면 재조회 — 스펙 13.2 4), `PaymentApiTest`·`PaymentExpiryTest`·`WebhookApiTest`, `AutoConfirmTest`·`SiteTypeApiTest` 기존 시험(열린 환불이 없는 주문), `ReconcileApiTest` 의 표 칸(가짜 `done` 은 `balance = null` 이라 기존 판정).
2. **권한 enum·V27 시드·첫 애너테이션은 한 Task 에 둔다** — 그래서 Task 1 이 접수와 전체 취소(PG 없이)까지 맡는다.
   - `GuardCheck.java:88-94` 는 어느 처리기도 쓰지 않는 enum 값을 WARN 한다(`LauncherTest` 「P3A1_9_shop_…」 Red).
   - `RolesController.java:151` 은 DB 에만 있는 권한 키에 `IllegalStateException` 을 던진다.
   - 그래서 V27 의 권한 두 줄, enum 둘, `@AdminPermission(ORDER_CANCEL)`·`(ORDER_REFUND)` 처리기가 같은 커밋이어야 한다.
   - 코디네이터 차례의 「V27·장부·금액 식」과 「접수·P-506·507」을 Task 1 하나로 묶었다. 입구 셋 뒤의 `send` 는 Task 2 가 붙인다.
3. **가짜 PG 의 `hold` 는 confirm 전용이다**(`FakeGateway.java:66-68·137`, 확인). 스펙 5절의 「`hold` — 3-E 에 있음」은 틀렸다 — 취소를 붙잡는 칸이 없다. Task 2 가 가짜 PG 에 셋을 더한다.
   - `public static volatile CountDownLatch cancelHold`, `public static volatile CountDownLatch CANCEL_ENTERED = new CountDownLatch(1)` — `lookupHold` 와 같은 꼴, `reset()` 이 둘 다 되돌린다.
   - `public static Outcome.Done balance(String paymentKey, String orderNo, long total, long balance)`
     - 상태: `balance == total` 이면 APPROVED(`DONE`), 0 이면 CANCELLED(`CANCELED`), 그 밖은 PENDING(`PARTIAL_CANCELED`)
     - 원문에 `"balanceAmount"`, `PgPayment.balance = balance`
4. **커밋 뒤 결과의 HTTP 사상**(스펙 3절은 「커밋한 뒤의 PG 결과는 `result` 칸」).
   - `execute`·`recheck`·`resolve` 는 이 요청에서 커밋한 것이 없다. 그래서 `busy`·`changed` 는 409, `disabled` 는 503, `record_failed` 는 500 이고, 나머지는 200 + `result` 다.
   - 입구 셋(P-506·관리 `/cancel`·`/refunds`)은 접수·취소를 이미 커밋했다. 그래서 모든 결과를 몸에 싣는다.
     - `record_failed` 만 관리는 500, 손님은 200 이다(PG-16).
     - 응답의 `refund.status` 는 `send` 뒤의 상태다.
5. **손님 소유권 잠금은 `PaymentController.LOCK_ORDER`·`me`·`grant` 를 쓴다**(`:125`·`:527`·`:532` 의 `private` → package-private, 몸 그대로). 스펙 2.3 ① 은 `OrdersController.OWNED` 를 가리키지만, 그것은 `commerce.order` 의 private 이다. 같은 패키지의 `PaymentController` 에 같은 술어 글자의 잠금 문장이 있다(`:125-126`, 확인). 이렇게 하면 술어 사본이 늘지 않는다.
6. **A-505 `retry_after`** = `status = 'sent'` 일 때 `sent_at + interval '1 hour'`, 아니면 null 이다. 거절 코드 표를 `orderview` 가 알지 못하므로, 화면이 「명시 거절 코드면 이 시각 뒤 새 키」라는 설명을 붙인다. `recheck_until` = `sent_at + interval '14 days'`.
7. **Ruling 후보 — 스펙이 정하지 않은 글자**(13.3 질문 1)
   - 서버
     - `CHANGED` 「환불 상태가 이미 바뀌었습니다. 새로 고친 뒤 다시 확인하세요」(3-F `CHANGED` 꼴)
     - `CANCEL_PATH`(PG-14 403) 「배송 전·취소된 주문의 환불에는 주문 취소 권한도 필요합니다」
     - `NOT_PAID` 「결제가 끝나지 않은 주문입니다 — 기한이 지나면 자동으로 취소됩니다」(Review Focus 1)
     - `DIRECT_ONLY` 「앱에서 결제사로 돌려줄 수 있는 결제입니다 — 돌려주지 않았으면 거부하세요」(PG-31 ⓑ 의 그 밖)
     - `IN_FLIGHT` 「결제사에 보낸 지 14일이 지나지 않았습니다 — 다시 확인하세요」(ⓑ 의 14일 안 `sent`)
     - 422 칸: `errors.request_key` 「요청 키가 올바르지 않습니다 — 화면을 새로 고쳐 주세요」, `errors.items` 「환불할 품목을 고르세요」(빈 목록·수량 0·중복 id), `errors.reason` 「사유는 500자까지」(요청)·「사유를 1~500자로 적어 주세요」(거부·확인)
   - 관리 화면 `result` 문구 열하나
     - `done` 「환불했습니다」
     - `sent` 「결제사 응답을 받지 못했습니다 — 잠시 뒤 「다시 확인」을 누르세요」
     - `declined` 「결제사가 거절했습니다(<코드>) — 1시간 뒤 「다시 확인」에서 새로 보낼 수 있습니다」
     - `requeued` 「결제사에 적용되지 않았음을 확인했습니다 — 「실행」으로 다시 보내세요」
     - `mismatch` 「결제사 취소 금액이 기록과 다릅니다 — 상점관리자에서 확인한 뒤 「결제사에서 확인함」으로 닫으세요」
     - `virtual_account` 「가상계좌 결제는 상점관리자에서 환불한 뒤 다시 실행하세요」(PG-18 글자)
     - `disabled` 「결제 설정을 확인하세요」
     - `lookup_failed` 「결제사 조회에 실패했습니다 — 잠시 뒤 다시 시도하세요」
     - `busy` 「다른 환불을 보내고 있습니다」
     - `changed` 「환불 상태가 이미 바뀌었습니다. 새로 고친 뒤 다시 확인하세요」
     - `record_failed` 「결제사 결과를 기록하지 못했습니다 — 「다시 확인」을 누르세요」
   - 손님 화면
     - 취소 뒤: `result = done` 이면 「주문을 취소했고 결제 금액을 돌려드렸습니다」, 그 밖은 「주문을 취소했습니다. 환불은 처리 중입니다 — 아래 내역에서 확인하세요」
     - 요청 뒤: 「환불을 요청했습니다. 관리자가 확인한 뒤 처리합니다」
   - 이름표
     - 환불 상태: `requested` 「접수」, `sent` 「처리 중」, `done` 「환불 완료」, `rejected` 「거부」
     - `done_via`: `pg`·`lookup` 「환불 완료」, `manual` 「환불 완료(결제사 화면에서 처리)」, `direct` 「직접 송금으로 환불됨」, `zero` 「정산 완료(0원)」 — PG-25 글자
     - 종류: `cancel` 「주문 취소」, `partial` 「부분 환불」
     - 작업 로그 `order.cancel` 「주문 취소」, `order.refund` 「환불」
   - A-508 문구 셋
     - `refund_sent` 「우리 환불을 결제사에 보내고 결과를 기다리는 중입니다 — 주문 상세에서 다시 확인하세요」
     - `refund_unrecorded` 「결제사에서는 환불됐지만 우리 기록이 아직입니다 — 주문 상세에서 다시 확인하세요」
     - `refund_mismatch` 「결제사 취소 금액이 우리 환불 기록과 다릅니다 — 상점관리자와 주문 상세를 확인하세요」
   - 관리 단추: 「전체 취소」·「환불 접수」·「실행」·「다시 확인」·「거부」·「결제사에서 확인함」·「직접 돌려줌」
8. **P-507 응답 칸**: 스펙 3절은 `{refund_id, amount}` 둘이다. 관리 접수와 같은 레코드 `RefundAccepted` 를 써서 손님 응답에 `status`(`requested`)·`result`(null)가 더 붙는다. 스키마를 하나로 두려는 것이다. Ruling 후보 아님(칸을 더하기만 한다).
9. **13.3 질문 답**
   - 2(grep 패턴): `src/main/java/dev/ondolithj/commerce` 의 `\.cancel\((?!true\))` 이 있는 파일이 `payment/Refunds.java`·`payment/DepositExpiry.java` 둘뿐이다(`TossGateway` 의 `f.cancel(true)` 는 이 패턴에 걸리지 않는다 — 확인).
   - 3: `OrderParts` 의 읽기 둘(타입 절).
   - 4: 냉각은 `OrderParts.REFUND_COOL_DOWN` 상수(설정 없음).
   - 5: Task 1·2 Step 1.
10. **A-508 `diff` 시그니처**: `static String diff(String status, String orderStatus, String orderNo, String paymentKey, long total, long refundDone, long refundSent, Outcome lookup)`. 목록 질의에 부질의 둘(`refund_done`·`refund_sent`)을 더하고, 기존 표 시험은 `0, 0` 을 넘긴다.
11. **0원 실행은 Task 3 에 둔다**(`send` 0 단계의 첫 갈래). Task 2 의 `send` 는 0원 행을 시험하지 않는다.

## Review Focus

완료 기준 시험이 직접 다루지 않지만 사람이 쓰다가 부딪힐 입력이다. 각 시험은 소유 Task 에 넣었다.

1. **다른 탭에서 이미 취소한 주문, 또는 입금 전 주문에 「주문 취소」를 누른다.**
   - 기대: `cancelled` 면 409 `ALREADY_CANCELLED`, `payment_pending`·`awaiting_deposit` 면 409 `NOT_PAID` 다. 「배송이 시작된」 글자가 나오지 않는다.
   - → Task 1 `RefundRequestApiTest` 「P506_상태마다_맞는_409_문구」
2. **사유 칸에 앞뒤 공백·줄바꿈만, 또는 501자를 넣는다.**
   - 기대: `strip()` 뒤 길이로 본다. 요청은 0~500자(공백만이면 빈 사유), 거부·확인은 1~500자이고 공백만이면 422 다.
   - → Task 1 「요청_사유는_앞뒤를_떼고_501자면_422」, Task 3 `RefundCloseApiTest` 「거부와_확인의_공백만_사유는_422」
3. **빈 품목 목록·수량 0·같은 id 두 번·UUID 꼴이 아닌 id 를 보낸다.**
   - 기대: 앞 셋은 422 `errors.items`, 꼴 불량은 400 이다. 어느 것도 500 이 아니고 행이 생기지 않는다.
   - → Task 1 「품목_입력이_비거나_0이거나_겹치거나_꼴이_틀리면_4xx_행_없음」
4. **A-505 를 연 채로 손님이 취소하거나 다른 관리자가 같은 환불을 실행한 뒤 단추를 누른다.**
   - 기대: 409 문구가 보이고 화면이 다시 읽혀 단추가 새 상태에 맞게 바뀐다.
   - → Task 7 `OrderPage.test` 「409_뒤에는_문구를_보이고_다시_읽어_단추가_바뀐다」
5. **grant 가 끝난 비회원(새 브라우저)이 영수증 주소를 연다.**
   - 기대: 주문 상세와 같은 404 화면과 비회원 조회 링크가 나온다. 빈 영수증·인쇄 단추가 나오지 않는다.
   - → Task 6 `Receipt.test` 「404_면_비회원_조회_링크만」

---

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리** — `git status` 가 깨끗하고 `git branch --show-current` 가 `feat/phase3g-refunds` 다(이 계획 커밋 위). rebase·reset 하지 않는다.
- [ ] **Step 2: 번호·의존성** — `ls src/back/src/main/resources/db/migration | sort -V | tail -1` 이 `V26__shipments.sql` 다. `git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 은 PR 끝까지 비어 있어야 한다.
- [ ] **Step 3: 기준값** — 결정 문서 「Phase 3-F 구현 결과」 숫자를 쓴다(다시 재지 않는다).
  - 시험: 셸 355, 백엔드 1,809(117 클래스), 프런트 1,099(92 파일), E2E 94
  - 묶음: `index` 318.72 kB, `AdminGate` 100.49 kB, `shop` 57.15 kB, `storefront` 30.38 kB, `won` 0.61 kB

---

## 백엔드(Task 1~5)

### Task 1: 실측·V27·권한·금액 식·접수와 전체 취소(PG 없이) (스펙 PG-1·3·7·8·9·10·11·12(접수)·14·17·27·29·30(접수), 2.3 ①~⑪·2.4 ①~⑩·2.6, 4절, 9절 1~4·6·7, P3G-1·2(순수)·3·4·5·6(행·재고)·7(접수)·14·15(입구)·27(접수), 해석 1·2·5·7·8, Review Focus 1~3)

**Files:**
- Create
  - `src/back/src/main/resources/db/migration/V27__refunds.sql`(스펙 4절 SQL 그대로)
  - `commerce/payment/{Refunds,RefundController}.java`
  - 시험 `commerce/payment/{RefundsTest,RefundRequestApiTest,RefundFixture}.java`
  - 임시 `…/dev/ondolithj/Measure3gTest.java`(Step 1 뒤 지운다)
- Modify
  - `auth/Permission.java`(끝 둘), `shared/OperationLog.java`(`Action` 둘)
  - `commerce/payment/PaymentController.java`(`LOCK_ORDER`·`grant` 를 package-private 으로)
  - 시험: 해석 1 의 Task 1 행

**Interfaces:**
- Consumes
  - `AuthFixture.startShop`·`sql`·`user`·`loginAs`·`awaitLockWaiters`, `MigrationTest` 의 `rows`·`exec`·`violates`
  - `PaymentExpiry.LOCK_PRODUCTS`·`LOCK_VARIANTS`·`RESTORE`(package-private, `:38-44`)
  - `PaymentController.LOCK_ORDER`·`me`·`grant`·`NOT_FOUND`
  - `OrderStatus.move`, `Reauth.require(HttpServletRequest)`, `OperationLog.recordInTx(Actor, Action, String targetId, String summary, String ip)`, `Actor.covers(Set<Permission>)`, `ClientIp`
- Produces
  - 타입 절의 `Refunds`(`amount`·`request`·`cancel`·`Owner`·`Accepted`·`Cancelled`), `RefundController` 처리기 넷과 레코드
  - `Permission.ORDER_CANCEL`·`ORDER_REFUND`, `Action.ORDER_CANCEL`·`ORDER_REFUND`
  - 시험 `RefundFixture`
    - `record Line(long unitPrice, int quantity, long discount)`
    - `record Placed(UUID orderId, String orderNo, UUID paymentId, String paymentKey, List<UUID> items, long total)`
    - `static Placed placed(AuthFixture f, String status, UUID userId, boolean virtualAccount, long shippingFee, Line... lines)` — SQL 로 주문·품목·변형 재고·승인 결제(`kind = 'order'`, 금액 = 합계)를 넣는다.
    - `static void ledgerHolds(AuthFixture f, UUID orderId)` — 스펙 4절 불변식 넷과 「품목마다 살아 있는 금액 합 ≤ net」을 단언한다.

- [ ] **Step 1: 실측(스펙 9절 1·2·3·4·6·7) — 임시 `Measure3gTest`**
  - 항목마다 메서드 하나, 결과는 출력으로 본다. V27 을 Flyway 로 올린 `TestPostgres` 에서 원시 연결로 잰다.
  - 결과를 ledger 의 Task 1 줄 아래 「실측」으로 적는다.
  - 2(기다린 쪽이 23514)·3(23505)·7(22003) 가운데 하나라도 다르면 **멈춰 보고한다** — P3G-5·V2 의 전제다.
  - `Measure3gTest.java` 를 지우고 `git status` 에 남지 않음을 본다.
- [ ] **Step 2: V27 — 실패하는 시험 → 구현 → Green**
  - `MigrationTest` 「V27_환불_표와_선점_칸과_트리거와_권한이_스펙_그대로다」 — 스펙 P3G-1 목록 전부(제약 이름까지)
  - 해석 1 의 `MigrationTest`·`SystemApiTest` 행
  - 돌리기: `-Dtest='MigrationTest,SystemApiTest'` 로 Red → V27 → Green
  - 이 Step 은 앱을 띄우는 시험(`RolesApiTest`·`LauncherTest`)을 돌리지 않는다 — enum 이 아직 없다(해석 2).
- [ ] **Step 3: 실패하는 시험 — `RefundsTest`(앱 없음)**

  ```java
  // {net, n, settled, q, live, 기대} — 스펙 P3G-2 손셈(품목 하나, 한 건에 1개)
  static Stream<long[]> rows() { return Stream.of(
      new long[] {25000, 2, 0, 1, 0, 12500}, new long[] {25000, 2, 1, 1, 12500, 12500},
      new long[] {10001, 3, 0, 3, 0, 10001}, new long[] {10001, 3, 0, 2, 0, 6667}, new long[] {10001, 3, 2, 1, 6667, 3334},
      new long[] {10001, 3, 1, 2, 3333, 6668},
      // net 10,000·n 3: A 3333·B 3333·C 3334, A 거부 뒤 D(살아 있는 B·C 6667) = 3333 → 합 10,000(원문 식이면 3334)
      new long[] {10000, 3, 0, 1, 0, 3333}, new long[] {10000, 3, 1, 1, 3333, 3333}, new long[] {10000, 3, 2, 1, 6666, 3334},
      new long[] {10000, 3, 2, 1, 6667, 3333},
      // net 6·n 4: A 1·B 2·C 1, B 거부 뒤 D 2·E 2 → 살아 있는 1·1·2·2 합 6(원문 식이면 D 1·합 5)
      new long[] {6, 4, 0, 1, 0, 1}, new long[] {6, 4, 1, 1, 1, 2}, new long[] {6, 4, 2, 1, 3, 1},
      new long[] {6, 4, 2, 1, 2, 2}, new long[] {6, 4, 3, 1, 4, 2},
      // net 1·n 4: A·B·C 0·D 1, A·B·C 거부 뒤 E·F·G 는 0(max 가 없으면 E 가 −1)
      new long[] {1, 4, 3, 1, 0, 1}, new long[] {1, 4, 1, 1, 1, 0}, new long[] {1, 4, 2, 1, 1, 0}, new long[] {1, 4, 3, 1, 1, 0},
      new long[] {0, 5, 0, 5, 0, 0}); }
  @ParameterizedTest @MethodSource("rows")
  void P3G_2_금액_식(long[] r) { assertThat(Refunds.amount(r[0], (int) r[1], (int) r[2], (int) r[3], r[4])).isEqualTo(r[5]); }
  ```

  - 「P3G_2_최대값에서_넘치지_않는다」: `amount(2_000_000_000L, 999, 998, 1, 1_997_997_997L)` 이 `2_002_003L`(= 2×10⁹ − floor(2×10⁹ × 998 / 999) = 2×10⁹ − 1,997,997,997 — 곱이 int 를 넘어도 long 으로 셈한다).
- [ ] **Step 4: 실패하는 시험 — `RefundRequestApiTest`**
  - 픽스처: `startShop` + `lock_timeout` 풀 + `FakeGateway.configure` 없음(결제 설정 꺼짐 — Task 1 은 PG 를 부르지 않는다). 주문은 `RefundFixture.placed`, 손님은 회원 로그인이다(비회원 grant 는 P3G-14 의 한 갈래만 — 3-F `OrdersApiTest` 의 비회원 조회 성공으로 얻는다). 시험마다 끝에 `ledgerHolds`(P3G-5 ⓑ·ⓒ 는 환불 행 없이 SQL 로 선점액을 만들므로 예외 — 끝값 ≤ `amount`·환불 행 0 을 단언). 입구 응답의 `result` 는 Task 2 가 `send` 를 붙이면 바뀌므로 이 Task 의 시험은 `result` 값을 단언하지 않는다.
  - P3G-3
    - 「P3G_3_금액_상태_가격_칸을_실어도_같은_행」 — 본문에 `"amount":1,"refunded_amount":0,"status":"done","price":1`
  - P3G-4
    - 「P3G_4_같은_키_두_번이면_행_하나_둘째_200_같은_id」(P-507·관리 `/refunds`)
    - 「P3G_4_P506_같은_키는_같은_결과」
    - 「P3G_4_남은_금액_0_인_취소의_둘째는_409_ALREADY_CANCELLED」
    - 「P3G_4_P507_키로_P506_을_보내면_취소된다」
    - 「P3G_4_다른_주문의_같은_키는_따로」
  - P3G-5
    - 「P3G_5_a_남은_1개에_동시_둘은_201_하나_422_하나」(래치)
    - 「P3G_5_b_상한_근처_동시_더하기_25회차는_하나만」(원시 연결 둘, SQL `UPDATE payments SET refunded_amount = refunded_amount + 1`)
    - 「P3G_5_c_20억_결제에_15억_선점이면_7억_품목은_422_OVER」(22003 이 500 이 아니다)
  - P3G-6(행·재고 부분)
    - 「P3G_6_paid_와_preparing_은_cancelled_재고_원래_수량_취소_행_남은_금액」 — 앞선 배송 전 부분 환불 몫 포함, `kind = cancel`·`requested`, 금액 = 결제 금액 − 선점액
    - 「P3G_6_in_transit_delivered_awaiting_deposit_는_409_그대로」
    - 「P3G_6_동시_P506_둘은_재고_한_번」
    - 「P3G_6_열린_requested_부분_환불은_rejected_합치기_사유와_금액이_취소_행에」
  - P3G-7
    - 「P3G_7_배송_전_부분_환불_접수는_재고를_바꾸지_않는다」
  - P3G-14
    - 「P3G_14_남의_없는_grant_없는_주문의_P506_P507_은_P502_와_같은_404」(몸 바이트)
    - 「P3G_14_다른_주문의_order_item_id_는_404」
  - P3G-15(입구)
    - 「P3G_15_관리_cancel_은_order_cancel_없으면_403」
    - 「P3G_15_관리_refunds_는_order_refund_없으면_403」
    - 「P3G_15_order_refund_만이면_paid_preparing_의_refunds_403_쓰기_없음_delivered_는_201」
    - 「P3G_15_재인증_창이_닫히면_관리_cancel_refunds_403」
  - P3G-27(접수)
    - 「P3G_27_0원_상품_품목의_P507_은_201_금액_0」
    - 「P3G_27_0원_요청도_수량은_정산된다」(`settled_quantity` + q)
  - 그 밖
    - 「PG_11_승인_결제가_없으면_422_NO_PAYMENT」, 「PG_11_수량이_남은_것을_넘으면_422_items」, 「PG_11_같은_id_두_번_422」
    - 「P3G_22_접수와_취소의_작업_로그_한_줄_손님은_0줄」(요약 「접수 12000」·「전체 취소 15000 (paid → cancelled)」, `target_id` 주문번호)
    - Review Focus 1·2·3(이름은 그 절)
  - `ReauthTargetsTest` 대상 둘(관리 `/cancel`·`/refunds` — 몸은 `paid` 주문에 `{"request_key":…}`, 「재인증 없이 통과」 갈래 기대 200·201)
  - 해석 1 의 `MeTest`·`RolesApiTest`·`LauncherTest` 행
  - Red: `-Dtest='RefundsTest,RefundRequestApiTest,ReauthTargetsTest,MeTest,RolesApiTest,LauncherTest'`
- [ ] **Step 5: 구현**
  - `Refunds.amount`(타입 절 식).
  - `request` 는 스펙 2.4 ①~⑩ 차례 그대로다.
    - 입력 검사(질의 전): 키 꼴 `^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$`, 품목 1개 이상·id 중복 없음·수량 1~999, 사유 `strip()` 뒤 0~500자.
    - 처리 순서: 잠금 → 같은 키(`kind = 'partial'`) → 상태 → PG-14 → 품목 잠금(id 순) → 남은 수량·`L`·식 → `settled_quantity += q` → `refunded_amount += 합` → INSERT 둘 → (관리) 기록.
    - 23514·22003 은 `DataIntegrityViolationException` 의 SQLState 로 갈라 422 `OVER` 로 낸다.
  - `cancel` 은 스펙 2.3 ①~⑪ 이다.
    - 상태 문구는 Review Focus 1 을 따른다.
    - ⑧ 은 합친 행마다 `refunded_amount −= amount`, ⑨ 는 남은 금액이 0 보다 클 때만 행을 만든다.
  - `RefundController`
    - 손님 둘: `@PublicApi`, `Owner(PaymentController.me(actor), PaymentController.grant(request))`(둘 다 package-private 으로 — 해석 5).
    - 관리 둘: `@AdminPermission` + `reauth.require(request)`.
    - 모두 `@ApiResponse` 집합은 경로 표 그대로다.
  - PG-14 는 `Refunds` 안의 `private static void cancelPath(Actor admin, String status)` 다 — `admin != null` 이고 상태가 `paid`·`preparing`·`cancelled` 이며 `!admin.covers(Set.of(Permission.ORDER_CANCEL))` 면 `Refused(FORBIDDEN, CANCEL_PATH)`.
  - `Permission`·`Action` 둘씩.
- [ ] **Step 6: Green**
  - 돌리기: `-Dtest='MigrationTest,SystemApiTest,RefundsTest,RefundRequestApiTest,ReauthTargetsTest,MeTest,RolesApiTest,LauncherTest,GuardCheckTest,GatingTest,CmsOrdersModeTest,OpenApiFileTest'`
  - `OpenApiFileTest` 는 경로 넷·레코드를 반영한다. `npm run gen:api` 로 `schema.d.ts` 를 다시 만든다.
- [ ] **Step 7: 변이** — V1·V1a·V1b·V2·V2a·V2c·V3(Green 이 맞다)·V11·V14·V14a·V16·V16a·V17(표). 각 Red 를 본 뒤 원복하고 `cmp` 로 본다.
- [ ] **Step 8: 커밋** — `환불 1: V27 환불 표·선점 칸 둘·트리거·order.cancel/order.refund 시드, 금액 식(살아 있는 합을 뺌·0 아래로 가지 않음), 부분 환불 접수(손님·관리)와 배송 전 전체 취소(재고 전부·열린 요청 합치기 — PG 는 Task 2)` + ledger 줄(실측 포함)

### Task 2: PG 취소 함수 `send`·어댑터·실행·다시 확인 (스펙 PG-2·4·5·6·15·16·18·19·20·26(실행·다시 확인), 2.1·2.2·2.7 #6·7·9·10·12·17·19, 5절, 9절 5, P3G-4(PG)·6(PG)·8·9·10·11·12·13(배송 뒤)·15(실행·다시 확인)·17·23, 해석 3·4·9)

**Files:**
- Modify
  - `commerce/payment/{PaymentGateway,TossGateway,Refunds,RefundController}.java`, `commerce/orderview/OrderParts.java`(상수 둘)
  - 시험 `fixture/payment/FakeGateway.java`(해석 3), `commerce/payment/{TossGatewayTest,RefundsTest}.java`, `ReauthTargetsTest`, `OpenApiFileTest`
- Create: 시험 `commerce/payment/RefundSendApiTest.java`

**Interfaces:**
- Consumes
  - Task 1 의 `Refunds`·`RefundController`·`RefundFixture`
  - `PaymentSettings.active()`(`Optional<Active>`, `Active.gateway()`), `PaymentController.mask(JsonMapper, String)`, `OrderStatus.move`
- Produces
  - `Refunds.send`·`Result`, 처리기 `execute`·`recheck`, 입구 셋 뒤 `send`
  - `PgPayment.balance`, `TossGateway.CANCEL_DECLINED`, `OrderParts.REFUND_WINDOW`·`REFUND_COOL_DOWN`
  - 가짜 PG `cancelHold`·`CANCEL_ENTERED`·`balance(…)`
  - 종료 판정 `private void close(UUID orderId, String status)`(PG-15 — 배송 뒤만, T 안에서)

- [ ] **Step 1: 실패하는 시험 — 어댑터(`TossGatewayTest`, 앱 없음)**
  - 「P3G_취소_200_은_Done_이고_balanceAmount_를_읽는다」, 「balanceAmount_가_정수가_아니면_balance_null」
  - 「P3G_취소_명시_거절_일곱은_Declined」(매개변수 — 400 둘·403 다섯)
  - 「P3G_취소_표_밖_4xx_는_Unknown」 — `FORBIDDEN_CONSECUTIVE_REQUEST`·`INVALID_REQUEST`(confirm 의 `DECLINED` 에 있어도)·`ALREADY_CANCELED_PAYMENT`·`NOT_FOUND_PAYMENT`
  - 「P3G_취소_인증_셋은_BadKey_그대로」, 「P3G_승인_조회의_판정은_그대로」(기존 시험이 지남)
  - `RefundsTest` 「P3G_12_PG_취소_호출처는_Refunds_와_DepositExpiry_뿐」(해석 9 패턴, `Files.walk`)
- [ ] **Step 2: 실패하는 시험 — `RefundSendApiTest`**
  - 픽스처: `startShop` + `FakeGateway.configure` + `lock_timeout` 풀. 시험마다 `FakeGateway.reset()`.
  - 바깥 취소·적용됨은 `onLookup`·`onCancel` 이 `FakeGateway.balance(key, no, total, 남은 값)` 을 돌려주게 한다. 시각은 SQL `UPDATE refunds SET sent_at = …`(고칠 수 있는 칸)로 옮긴다.
  - P3G-4·6(PG)
    - 「P3G_4_같은_키_둘째는_보내지_않는다_PG_취소_1회」
    - 「P3G_6_취소_PG_는_1회_cancelAmount_남은_금액_사유_주문_취소」
    - 「P3G_6_PG_취소를_붙잡은_동안_주문_행은_곧바로_잠기고_이미_cancelled」 — `cancelHold`, 다른 연결 `SELECT … FOR NO KEY UPDATE NOWAIT` 가 성공하고 Hikari 활성 0(9절 5)
  - P3G-8
    - 「P3G_8_Unknown_이면_sent_와_pg_code」
    - 「P3G_8_다시_확인_미적용이면_같은_키_refund_id_1」
    - 「P3G_8_created_at_20일_전_sent_at_1일_전은_같은_키」
    - 「P3G_8_sent_at_14일_빼기_1분은_같은_키_14일_더하기_1분은_requeued_attempt_2_NOT_APPLIED」(다음 실행 키 `refund-<id>-2`)
    - 「P3G_8_다시_확인_적용됨이면_보내지_않고_done_lookup」
  - P3G-9
    - 「P3G_9_명시_거절은_sent_pg_code_declined_조회_0회」
    - 「P3G_9_냉각_전_c_eq_d_는_같은_키」
    - 「P3G_9_냉각_뒤_c_eq_d_는_requested_attempt_더하기_1」
    - 「P3G_9_냉각_뒤_c_eq_d_더하기_이_건은_done」
    - 「P3G_9_표_밖_4xx_는_냉각이_지나도_같은_키」
    - 「P3G_9_Done_인데_c_프라임_eq_d_면_sent_NO_TRACE_다시_확인이_닫는다」
  - P3G-10
    - 「P3G_10_바깥_취소가_있으면_PG_취소_0회_mismatch_행_그대로」
    - 「P3G_10_c_eq_d_더하기_이_건이면_취소_0회_done」
    - 「P3G_10_조회가_다른_주문번호_총액_다름_balance_없음_범위_밖이면_lookup_failed_0회」(매개변수 넷)
    - 「P3G_10_같은_금액_requested_둘_동시_실행은_done_하나_changed_409_하나」(`lookupHold` 로 둘 다 조회를 지난 뒤 놓음)
  - P3G-11
    - 「P3G_11_같은_결제_두_환불_동시_실행은_sent_하나_busy_하나_취소_1회」
    - 「P3G_11_A_가_sent_면_같은_금액_B_는_조회_취소_0회_busy」
  - P3G-13(배송 뒤)
    - 「P3G_13_배송_뒤_전_품목_done_이고_열린_환불이_없으면_refunded」
    - 「P3G_13_하나라도_requested_sent_면_열림」
  - P3G-15
    - 「P3G_15_실행_다시_확인은_order_refund_와_재인증」
    - 「P3G_15_order_refund_만이면_취소된_주문의_execute_403」
  - P3G-17
    - 「P3G_17_가상계좌는_PG_취소_0회_virtual_account_requested」
    - 「P3G_17_가상계좌도_조회가_c_eq_d_더하기_이_건이면_done」
    - 「P3G_17_OpenAPI_와_refunds_에_계좌_칸이_없다」
  - P3G-19 쪽(PG-19)
    - 「설정_꺼짐이면_실행_다시_확인_503_행_그대로_손님_취소는_200_disabled」
  - P3G-23
    - 「P3G_23_done_쓰기가_실패하면_pg_response_만_남고_sent_관리_500_record_failed_다시_확인이_done」 — 시험 트리거로 `status = 'done'` UPDATE 를 실패시킨다
  - P3G-22(일부)
    - 「P3G_22_실행_다시_확인_작업_로그와_기록_실패면_되돌림」
  - `ReauthTargetsTest` 대상 둘(`execute`·`recheck`)
  - Red: `-Dtest='TossGatewayTest,RefundsTest,RefundSendApiTest,ReauthTargetsTest'`
- [ ] **Step 3: 구현**
  - `send` 는 스펙 2.2 의 0~4 단계와 `T(…)` 그대로다(0원 갈래는 Task 3).
    - 0 단계는 잠금 없이 읽는다.
    - 1·2 단계(조회)와 4 단계(취소)는 트랜잭션 밖이다.
    - 결과 쓰기 `T` 는 주문 잠금 → 행 비교-교환(`status`·`attempt`) → `d` 재읽기(0 단계 값과 다르면 `changed`) → busy → (done) `close` → (관리) `recordInTx` 차례다.
    - `sent` 그대로인 쓰기는 `UPDATE refunds SET pg_code = ?, pg_response = ?::jsonb, updated_at = now() WHERE id = ? AND status = 'sent' AND attempt = ?` 한 줄이다.
    - `pg_response` 는 `PaymentController.mask(json, raw)` 뒤에 넣는다.
  - 새 키 조건은 SQL 시각 비교 둘(Global 「SQL 글자」)과 `CANCEL_DECLINED.contains(pg_code)` 다.
  - 기록 실패(PG-16)는 `T` 의 `DataAccessException` 을 잡아 `pg_response` 만 쓰고, ERROR 한 줄(환불 id·SQLState)을 남긴 뒤 `record_failed` 를 낸다.
  - `TossGateway`
    - `call` 의 4xx 갈래에 `action.equals("cancel") && CANCEL_DECLINED.contains(code)` → `Declined(code)` 를 더한다.
    - `done(byte[])` 가 `balanceAmount` 를 읽는다(`isIntegralNumber` 이고 long 범위일 때만).
  - 입구 셋은 커밋 뒤 `send(…, "requested", …)` 를 부르고 해석 4 대로 싣는다.
- [ ] **Step 4: Green** — 같은 `-Dtest` 에 `RefundRequestApiTest,DepositExpiryTest,PaymentApiTest,ReconcileApiTest,OpenApiFileTest` 를 더해 돌린다. `npm run gen:api`.
- [ ] **Step 5: 변이** — V4·V5·V5a·V5b·V6·V6a·V7·V8·V9·V9a·V12·V13·V19·V20(표).
- [ ] **Step 6: 커밋** — `환불 2: PG 취소 한 함수 — 조회 먼저(c = d 면 보내고, d + 이 건이면 보내지 않고 닫음), 결제당 보내는 중 하나, 같은 키 14일·새 키는 명시 거절 일곱 + 조회 그대로 + 냉각 1시간(또는 14일 뒤), Done 인데 흔적 없으면 sent, 가상계좌는 보내지 않음, 배송 뒤 전 품목이면 refunded, 실행·다시 확인 처리기, 토스 취소 명시 거절 표·balanceAmount`

### Task 3: 거부·사람 확인·0원·취소 주문의 길 (스펙 PG-13·15(사람 확인·0원)·26(나머지)·30·31, 2.5·2.7 #8·18·2.8, P3G-2(통합)·7(실행·거부)·13(나머지)·15(거부·확인)·16·22(나머지)·26·27(실행)·28·29·30, 해석 11, Review Focus 2(거부·확인))

**Files:**
- Modify: `commerce/payment/{Refunds,RefundController}.java`, 시험 `ReauthTargetsTest`, `OpenApiFileTest`
- Create: 시험 `commerce/payment/RefundCloseApiTest.java`

**Interfaces:**
- Consumes: Task 1·2 의 `Refunds`·가짜 PG 칸·`RefundFixture`
- Produces: `Refunds.reject`·`resolve`, 처리기 `reject`·`resolve`, `send` 0 단계의 0원 갈래

- [ ] **Step 1: 실패하는 시험 — `RefundCloseApiTest`**(픽스처는 Task 2 와 같다)
  - P3G-2(통합)
    - 「P3G_2_품목_셋_전_수량을_섞어_접수_실행_하나는_거부_뒤_다시_접수하면_합이_subtotal_빼기_discount」
    - 이어 「…전체_취소하면_모든_환불_합이_결제_금액」(가짜 조회·취소가 잔액을 따라간다)
  - P3G-7
    - 「P3G_7_배송_뒤_환불은_실행_거부_종료까지_재고_그대로」
  - P3G-13
    - 「P3G_13_resolve_와_0원이_마지막_건을_닫아도_refunded」
    - 「P3G_13_배송_전_전_품목_done_이면_열린_채_전체_취소가_배송비로_닫는다」
  - P3G-15
    - 「P3G_15_재인증_창이_닫히면_resolve_403_거부는_204」
    - 「P3G_15_order_refund_만이면_취소된_주문의_resolve_403」
  - P3G-16
    - 「P3G_16_거부는_requested_만_사유_빈_값_422_선점과_수량이_돌아간다」
    - 「P3G_16_취소된_주문의_requested_거부는_409_NO_REJECT_선점_수량_그대로」 — attempt 2 로 돌아온 부분 환불과 취소 행 둘 다
  - P3G-22
    - 「P3G_22_거부_결제사_확인_직접_확인_작업_로그」(요약 「거부」·「결제사 확인: <사유>」·「직접 환불 확인: <사유>」)
  - P3G-26
    - 「P3G_26_a_조회_c_ne_d_면_done_manual_취소_0회」
    - 「P3G_26_a_c_eq_d_면_409_NO_TRACE」
    - 「P3G_26_a_이_건_밖_sent_면_busy」
    - 「P3G_26_a_설정_꺼짐_503」
    - 「P3G_26_b_가상계좌와_취소_주문의_requested_는_done_direct」
    - 「P3G_26_b_14일_지난_sent_는_done_14일_안은_409_IN_FLIGHT」
    - 「P3G_26_b_살아_있는_카드_주문은_409_DIRECT_ONLY」
    - 「P3G_26_direct_뒤_다음_send_가_mismatch_가_아니다」
    - 「P3G_26_done_rejected_는_409」
  - P3G-27
    - 「P3G_27_0원_실행은_done_zero_조회_취소_0회_설정_꺼짐에도」
    - 「P3G_27_배송_뒤_0원_품목이_마지막이면_refunded」
  - P3G-28
    - 「P3G_28_취소_더하기_sent_부분_환불은_취소_행_금액이_S_를_빼고_busy_로_requested」
    - 「P3G_28_S_가_done_이_된_뒤_취소_행_실행은_done_합이_결제_금액」
    - 「P3G_28_S_가_requested_로_돌아오면_거부_409_실행_가능」
  - P3G-29
    - 「P3G_29_PG_취소를_붙잡은_동안_resolve_a_와_b_는_409_놓으면_done_하나」(`cancelHold`)
  - P3G-30
    - 「P3G_30_토큰_없는_P506_P507_관리_POST_여섯은_403_상태_행_그대로」 — 3-F P3F-10 꼴, 처음부터 Green 이고 상태 그대로까지 단언
  - Review Focus 2(거부·확인)
  - `ReauthTargetsTest`: `resolve` 대상, `reject` 대상 아님
  - Red: `-Dtest='RefundCloseApiTest,ReauthTargetsTest'`
- [ ] **Step 2: 구현**
  - `reject` 는 스펙 2.5 차례에 잠금 순서(2.6)를 따른다 — 품목 `settled_quantity −=` 를 결제 `refunded_amount −=` 보다 먼저 한다(13.4 미룸 1).
  - `resolve` 는 PG-31 의 ⓐ·ⓑ 다.
    - ⓐ 는 `send` 의 0·1·2 단계를 함께 쓰고, `c ≠ d` 일 때만 `T(done·manual)` 을 적는다.
    - ⓑ 는 조회 없이 잠금 뒤 조건(가상계좌 또는 `cancelled`, 행 `requested` 또는 `sent` 이면서 `clock_timestamp() >= sent_at + interval '14 days'`)을 보고 `T(done·direct)` 를 적는다.
  - 0원은 `send` 0 단계에서 곧바로 `T(done·zero)` 를 적는다 — 설정·busy 를 보지 않는다.
  - 처리기 둘: `reject` 는 재인증이 없고 204, `resolve` 는 재인증이 있다.
- [ ] **Step 3: Green** — 같은 `-Dtest` 에 `RefundRequestApiTest,RefundSendApiTest,OpenApiFileTest` 를 더한다. `npm run gen:api`.
- [ ] **Step 4: 변이** — V2b·V10·V15·V22·V23·V24·V25·V26(표).
- [ ] **Step 5: 커밋** — `환불 3: 거부(선점을 같은 트랜잭션에서 풀고, 취소된 주문은 409), 결제사 확인(조회에 바깥 취소 흔적이 있을 때만)·직접 돌려줌(가상계좌·취소 주문만, 14일 지난 보냄), 0원 환불은 PG 없이 수량만 정산, 취소 주문의 열린 환불이 빠져나가는 길`

### Task 4: 3-F·3-C·3-E 연동 — Ruling 1~3·웹훅 (스펙 PG-21·22·23·24·28, 13.2, P3G-18·19·20, 해석 10)

**Files:**
- Modify
  - `commerce/order/{OrdersController,AutoConfirm}.java`, `admin/SiteTypeController.java`(`OPEN_ORDERS`), `commerce/payment/ReconcileController.java`
  - 시험 `commerce/order/{OrdersApiTest,AutoConfirmTest}.java`, `admin/SiteTypeApiTest.java`, `commerce/payment/{ReconcileApiTest,WebhookApiTest}.java`

**Interfaces:**
- Consumes: V27 `refunds`, `RefundFixture`, `FakeGateway.balance`
- Produces
  - `OrdersController.REFUND_OPEN`
  - `ReconcileController.diff(…8인자…)`(해석 10)
  - A-508 `diff` 값 셋 `refund_sent`·`refund_unrecorded`·`refund_mismatch`

- [ ] **Step 1: 실패하는 시험**
  - P3G-18
    - `OrdersApiTest` 「P3G_18_열린_환불이_있는_delivered_는_P510_409_REFUND_OPEN_상태_그대로」, 「P3G_18_done_rejected_면_확정」
    - `AutoConfirmTest` 「P3G_18_열린_환불이_있으면_sweep_이_건너뛴다」
  - P3G-19
    - `SiteTypeApiTest` 「P3G_19_모두_cancelled_여도_열린_환불이_있으면_cms_409_닫히면_전환」
  - P3G-20(`ReconcileApiTest`)
    - 표 시험 「P3G_20_승인_결제_잔액_판정」(매개변수): `diff("approved", "paid", NO, KEY, 1000, d, sent, FakeGateway.balance(KEY, NO, 1000, b))` 의 칸 여섯
      - `(d 0, sent 0, b 1000) → match`
      - `(300, 0, 700) → match`
      - `(0, 300, 1000) → refund_sent`
      - `(0, 300, 700) → refund_unrecorded`
      - `(0, 0, 600) → refund_mismatch`
      - `(1000, 0, 0) → match`(전액 `CANCELED`)
    - 「PG_FAILED_는_approved_not_done_그대로」
    - 「P3G_20_direct_로_닫힌_건이_있어도_match」(목록 경로)
    - 「P3G_20_목록_질의_수는_1행과_20행이_같다」(3-F `reads` 꼴)
  - 웹훅
    - `WebhookApiTest` 「PG_24_승인_결제의_부분_취소_알림은_unchanged_조회_0회」 — 처음부터 Green, 현 동작 고정
  - 해석 1 의 `ReconcileApiTest:410`
  - Red: `-Dtest='OrdersApiTest,AutoConfirmTest,SiteTypeApiTest,ReconcileApiTest,WebhookApiTest'`
- [ ] **Step 2: 구현**
  - `OrdersController.confirm` 은 잠금 뒤 `EXISTS(열린 환불)` 이면 409 `REFUND_OPEN` 을 낸다 — 상태 검사 앞이다.
  - `AutoConfirm` 은 `PICK`·`LOCK` 둘 다에 `AND NOT EXISTS (SELECT 1 FROM refunds r WHERE r.order_id = orders.id AND r.status IN ('requested', 'sent'))` 를 더한다.
  - `SiteTypeController.OPEN_ORDERS` 는 스펙 PG-22 글자다. 주석은 「종료 상태여도 열린 환불이 있으면 미완결(3-G Ruling 2)」.
  - `ReconcileController.done(…)` 은 주문번호 검사 뒤, 우리 `approved` 이고 `p.balance() != null` 이고 `0 ≤ balance ≤ totalAmount` 이고 `totalAmount == total` 이고 `state != FAILED` 일 때 스펙 PG-23 넷을 먼저 낸다. 목록 질의에는 부질의 둘을 더한다.
  - `PaymentController.accepted` 는 고치지 않는다(PG-28).
- [ ] **Step 3: Green** — 같은 `-Dtest` 에 `RefundSendApiTest,PaymentApiTest,DepositExpiryTest` 를 더한다.
- [ ] **Step 4: 변이** — V18·V21(표).
- [ ] **Step 5: 커밋** — `환불 4: 열린 환불이 있으면 구매확정·자동 확정·cms 전환을 막음(Ruling 1·2), A-508 이 승인 결제를 잔액으로 판정(refund_sent·refund_unrecorded·refund_mismatch — Ruling 3), 승인 결제의 부분 취소 웹훅은 그대로`

### Task 5: P-502·A-505 환불 칸(P-508·P-509 백엔드)·백엔드 전체 (스펙 PG-25, P3G-16(손님 사유)·21·27(글자 출처), 해석 6)

**Files:**
- Modify
  - `commerce/orderview/{OrderParts,AdminOrdersController}.java`, `commerce/order/OrdersController.java`(`MyOrder`)
  - 시험 `OrdersApiTest`·`AdminOrdersApiTest`(칸 집합 + 새 시험), `OpenApiFileTest`

**Interfaces:**
- Consumes: V27, Task 1~3 의 행
- Produces: 타입 절의 `OrderParts` 레코드 넷과 읽기 둘, `MyOrder(…, List<RefundView> refunds)`·`AdminOrder(…, List<AdminRefundView> refunds)`(끝 칸)

- [ ] **Step 1: 실패하는 시험**
  - `OrdersApiTest`
    - 「P3G_21_P502_의_refunds_와_품목_id_settled_quantity」(종류·상태·`done_via`·금액·품목·거부 사유)
    - 「P3G_21_P502_에_pg_code_attempt_pg_response_가_없다」
    - 「P3G_21_비회원_가림은_그대로」
    - 「P3G_21_상품_이름_가격을_바꿔도_P502_가_같다」(FR-612)
    - 「P3G_16_손님이_거부_사유를_읽는다」
  - `AdminOrdersApiTest`
    - 「A505_refunds_에_attempt_pg_code_sent_at_recheck_until_retry_after」(해석 6 값)
    - 「CMS_ORDERS_에서도_A505_refunds_가_읽힌다」
  - Red: `-Dtest='OrdersApiTest,AdminOrdersApiTest'`
- [ ] **Step 2: 구현** — 타입 절. `OrderParts.lines` 가 `id`·`settled_quantity` 를 읽는다. 환불 읽기는 행 질의 하나 + 품목 질의 하나(`refund_id = ANY(?)`)다.
- [ ] **Step 3: Green** — 같은 `-Dtest` + `CmsOrdersModeTest,OpenApiFileTest`, `npm run gen:api`.
- [ ] **Step 4: 백엔드 전체 한 번** — `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test`. 실패가 해석 1 표 밖이면 멈춰 보고한다. 통과 수(surefire 보고서로 셈)를 ledger 에 적는다.
- [ ] **Step 5: 커밋** — `환불 5: 주문 상세(P-502)·관리 상세(A-505)에 취소·환불 내역과 품목 정산 수량 — 손님에게는 PG 칸을 싣지 않음, 관리에는 시도·코드·다시 확인 기한`

## 프런트(Task 6~7)

### Task 6: 손님 화면 — 취소·부분 환불 요청·내역·영수증 (스펙 6절, PG-25, P3G-24(손님), 해석 7, Review Focus 5)

**Files:**
- Create: `src/front/src/features/storefront/Receipt.tsx`(+ `.test.tsx`)
- Modify
  - `features/storefront/OrderDetail.tsx`(+ `.test.tsx`), `features/storefront/index.tsx`(`SCREENS` 에 `receipt`)
  - `app/App.tsx:108` 근처(`/orders/:orderNo/receipt` — `ShopRoute screen="receipt"`)
  - `shared/lib/orderStatus.ts`(+ `.test.ts`)

**Interfaces:**
- Consumes
  - Task 1·5 의 경로와 `schema.d.ts`(`CancelResult`·`RefundAccepted`·`RefundView`·`OrderLine.id`·`settled_quantity`)
  - `useSave`·`SaveAlert`(`shared/api/useSave`), `ConfirmButton`(`shared/ui/confirm`), `won`, `useSite`(`business`)
- Produces
  - `export const REFUND_STATUS: Record<string, string>`, `export const REFUND_KIND: Record<string, string>`
  - `export function refundLabel(status: string, doneVia: string | null): string` — `done` 이면 `done_via` 글자, 아니면 상태 글자. 모르는 코드는 그대로.
  - 쿼리 키는 3-F 의 `["shop", "order", orderNo]` 를 그대로 쓴다(취소·요청 성공 뒤 무효화).

- [ ] **Step 1: 실패하는 시험**
  - `orderStatus.test`: 이름표 넷·다섯(해석 7)·모르는 코드
  - `OrderDetail.test`
    - 「주문_취소는_paid_preparing_에서만_확인_대화_뒤_결과_문구_둘」
    - 「부분_환불_폼은_남은_수량까지만_고르고_0개_품목은_싣지_않는다」
    - 「같은_폼을_두_번_제출하면_같은_request_key」(`crypto.randomUUID` 를 한 번만 부름)
    - 「폼을_닫고_다시_열면_새_키」
    - 「내역은_done_via_다섯을_다른_글자로_거부_사유를_보인다」
    - 「409_422_문구를_그대로_보인다」
    - 「주문서_보기_링크」
  - `Receipt.test`
    - 「사업자_정보_주문번호_품목_스냅샷_금액_넷_환불_완료와_그_길」
    - 「실_결제액은_합계_빼기_done_합」
    - 「법정_영수증이_아니다_한_줄」
    - 「인쇄_단추는_window_print」
    - Review Focus 5
- [ ] **Step 2: 구현** — 화면 글자는 스펙 6절과 해석 7 이다. 모든 값은 글자로 그린다. 영수증의 `@media print` 는 `Receipt` 안의 Tailwind `print:` 변형(`print:hidden` 등)으로 한다 — 마크업 `style=` 속성은 CSP `style-src-attr 'none'` 이 막는다(`vite.config.ts:8-10`, 확인).
- [ ] **Step 3: Green** — `npx vitest run src/features/storefront src/shared/lib/orderStatus.test.ts` 와 `npm run typecheck`.
- [ ] **Step 4: 커밋** — `환불 6: 쇼핑몰 주문 상세에 주문 취소·부분 환불 요청·취소·환불 내역, 주문서(영수증) 화면과 인쇄`

### Task 7: 관리 화면 — A-505 「취소·환불」 구역·A-508 문구 (스펙 6절, PG-14·25·31, P3G-24(관리), 해석 7, Review Focus 4)

**Files:**
- Modify: `features/admin/shop/OrderPage.tsx`(+ `.test.tsx`), `features/admin/shop/PaymentsPage.tsx`(+ `.test.tsx`), `features/admin/OplogPage.tsx`(이름표 둘)

**Interfaces:**
- Consumes
  - Task 1~5 경로와 스키마(`AdminRefundView`·`RefundResult`), `useMe`(`can["order.refund"]`·`can["order.cancel"]`), `useSite`(`type`)
  - `useSave`·`ConfirmButton`(재인증 대화), Task 6 의 `refundLabel`·`REFUND_KIND`
- Produces: 없음(화면)

- [ ] **Step 1: 실패하는 시험**
  - `OrderPage.test`
    - 「품목_표에_환불_n_남은_m_과_재고_안내_한_줄」
    - 「환불_행_표와_상태별_단추」: `requested` → 실행·거부·결제사에서 확인함, `sent` → 다시 확인·결제사에서 확인함, 거부는 `cancelled` 에서 없음, 직접 돌려줌은 가상계좌·취소 주문에서만(확인란), 14일 안 `sent` 에서는 직접 돌려줌 없음
    - 「result_열하나는_각자_문구」(매개변수)
    - 「단추는_권한_PG_14_와_type_shop_일_때만」(`order.refund` 만이면 `paid` 주문에 접수·전체 취소 없음)
    - 「재인증_403_이면_비밀번호_대화」
    - 「배송_전_남은_품목이_없으면_전체_취소_안내」(PG-15)
    - Review Focus 4
  - `PaymentsPage.test`: 「refund_세_문구」
  - `OplogPage.test`: 이름표 둘(기존 단언 그대로)
- [ ] **Step 2: 구현** — 동작 성공·409 뒤 `["shop", "admin", "order", orderNo]` 를 무효화한다. 「환불 접수」 폼의 요청 키 규칙은 Task 6 과 같다.
- [ ] **Step 3: Green** — `npx vitest run src/features/admin` 와 `npm run typecheck`.
- [ ] **Step 4: 커밋** — `환불 7: 관리 주문 상세의 취소·환불 구역(전체 취소·환불 접수·실행·다시 확인·거부·결제사에서 확인함·직접 돌려줌, 권한·상태별 단추, 결과 문구), 결제 대사 문구 셋, 작업 로그 이름표`

## 마감(Task 8)

### Task 8: ▶ E2E·빌드 예산·문서·전체 시험 (스펙 P3G-24(E2E)·25, 6절 예산, 8.4, 13절 최종 보고 항목)

**Files:**
- Create: `src/front/e2e/shop-refunds.spec.ts`
- Modify
  - `docs/decisions.md`(「Phase 3-G 구현 결과」 절)
  - `docs/appendix-a.md`(FR-611·FR-625), `docs/appendix-b.md`(P-506~P-509 — P-508·P-509 는 「P-502 와 화면 하나에 흡수」, A-507)
  - 스펙 결과 줄(P3G 마다 「결과(3-G)」, 9절 실측 결과), 개요 3-G 절 결과 줄

**Interfaces:**
- Consumes: 모든 Task, `e2e/stack.ts`(시험마다 새 스택), 3-F E2E 의 SQL 결제완료 꼴(결정 문서 R-T8-2)
- Produces: 결정 문서 절(바뀐 기존 시험·Ruling 후보·R 결과·묶음 표·미실행)

- [ ] **Step 1: E2E** — `shop-refunds.spec`, 결제 설정이 꺼진 스택이라 PG 왕복이 없다.
  - 주문과 승인 결제 행은 SQL 로 넣는다. 결제 키는 `tpay-FAKE-…` 이다.
  - 흐름 ①: 손님 취소 → 「취소됨」·환불 「접수」 → 관리자 「직접 돌려줌」(재인증) → 손님 「직접 송금으로 환불됨」
  - 흐름 ②: 다른 주문의 부분 환불 요청 → 관리자 거부 → 손님이 사유를 읽음
  - 영수증 인쇄 화면(`page.emulateMedia({ media: "print" })` 에서 단추가 숨음), 320px 넘침 없음
  - jar 를 먼저 빌드하고 그 spec 만 돌린다 → Green
- [ ] **Step 2: 빌드 예산** — `cd src/front && nice -n 19 npm run build`, 「larger than 500 kB」 0줄. 스펙 6절(`storefront` +6·`shop` +6·`index` +0.3·`AdminGate` 0 kB)과 견준다. **넘으면 멈추고 주 세션에 보고한다.**
- [ ] **Step 3: 전체** — `nice -n 19 mise run test`(셸 + 백엔드 + 프런트), `nice -n 19 mise run e2e`. 숫자를 기준선과 견주고, E2E 컨테이너 잔여가 0 인지 본다.
- [ ] **Step 4: 문서** — 결정 문서 절(3-F 절 꼴)
  - 커밋 표
  - 「사용자 확인 전 — 최종 보고 항목」(스펙 그대로 + 구현 Ruling — 해석 7 글자 포함)
  - 바뀐 기존 시험, 실측 결과, 묶음 표
  - **미실행**: 실제 토스 취소 왕복과 8.4 의 ①~⑦, 냉각 1시간의 충분함, 메모리 측정
  - 부록 A·B·개요 결과 줄
- [ ] **Step 5: 커밋** — `환불 8: E2E shop-refunds.spec(손님 취소 → 직접 돌려줌, 부분 환불 거부 사유, 영수증 인쇄), 빌드 묶음 크기, 3-G 구현 결과·부록 A·B·스펙 결과 줄`

---

## 변이 번호 표 (스펙 8.2 — 서른일곱 행)

| # | Task | 변이(스펙 8.2 글자) | Red 시험 |
|---|---|---|---|
| V1 | 1 | 식을 `unit_price × q` | P3G-2 |
| V1a | 1 | 원문 식(`L` 대신 `floor(net × s / n)`) | P3G-2 거부가 낀 행 |
| V1b | 1 | `max(0, …)` 삭제 | P3G-2 net 1·n 4 |
| V2 | 1 | `refunded_amount` CHECK 를 지운 V27 | P3G-5 ⓑ |
| V2a | 1 | 접수의 `refunded_amount +=` 삭제 | `ledgerHolds`(P3G-4) |
| V2b | 3 | 거부의 `refunded_amount −=` 삭제 | `ledgerHolds`(P3G-16) |
| V2c | 1 | 22003 → 422 줄 삭제 | P3G-5 ⓒ(500) |
| V3 | 1 | 앱 수량 검사 삭제 | P3G-5 ⓐ 가 422 그대로 — **Green 이 맞다**(둑 확인) |
| V4 | 2 | 다시 확인이 attempt + 1 로 보냄 | P3G-8 |
| V5 | 2 | 명시 거절이면 냉각 전에 새 키 | P3G-9 |
| V5a | 2 | 표 밖 4xx 를 `Declined` 로 | P3G-9 |
| V5b | 2 | Done `c' = d` 를 `done` 으로 | P3G-9 |
| V6 | 2 | 14일 기준을 `created_at` 으로 | P3G-8 `created_at` 20일 전 |
| V6a | 2 | 14일을 15일로 | P3G-8 14일 + 1분 |
| V7 | 2 | 보내기 전 조회 삭제 | P3G-10 |
| V8 | 2 | 결과 쓰기의 `d` 재읽기 삭제 | P3G-10 동시 같은 금액 둘 |
| V9 | 2 | `refunds_payment_sent_key` + 앱 busy 삭제 | P3G-11 |
| V9a | 2 | busy 를 선점에만 | P3G-11 같은 금액 B |
| V10 | 3 | 부분 환불 접수에서 재고 복원 | P3G-7(Task 1 시험은 접수만 — 실행·종료까지 보는 Task 3 시험으로) |
| V11 | 1 | 취소에서 재고 복원 빼기·두 번 | P3G-6 |
| V12 | 2 | `move(→ cancelled)` 를 PG 호출 뒤로 | P3G-6 붙잡기 |
| V13 | 2 | PG 호출을 트랜잭션 안으로 | P3G-6 대기 0·활성 연결 0 |
| V14 | 1 | `/cancel` 권한을 `ORDER_REFUND` 로 | P3G-15 |
| V14a | 1 | PG-14 상태별 검사 삭제 | P3G-15 |
| V15 | 3 | 재인증 줄 삭제(실행·`resolve`) | P3G-15 |
| V16 | 1 | 키 UNIQUE 를 전역으로 | P3G-4 다른 주문 |
| V16a | 1 | 키 범위에서 `kind` 삭제 | P3G-4 P-507 키로 P-506 |
| V17 | 1 | 소유권 술어의 grant 갈래·`user_id` 조건 삭제 | P3G-14 |
| V18 | 4 | 자동 확정의 열린 환불 술어 삭제 | P3G-18 |
| V19 | 2 | 종료 판정에서 열린 환불 무시 | P3G-13 |
| V20 | 2 | 가상계좌 판정 삭제 | P3G-17 |
| V21 | 4 | A-508 승인 갈래를 PG 상태 뒤로 | P3G-20 |
| V22 | 3 | 거부의 취소 주문 검사 삭제 | P3G-16 |
| V23 | 3 | `resolve` ⓐ 의 조회 삭제 | P3G-26 |
| V24 | 3 | `resolve` ⓑ 의 조건 삭제 | P3G-26·29 |
| V25 | 3 | `d` 에서 `direct` 제외 삭제 | P3G-26(Task 4 에서 P3G-20 도) |
| V26 | 3 | 0원도 PG 로 보냄 | P3G-27 |

- Task 별 변이 수
  - Task 1: 열셋(V1·1a·1b·2·2a·2c·3·11·14·14a·16·16a·17)
  - Task 2: 열넷(V4~9a·12·13·19·20)
  - Task 3: 여덟(V2b·10·15·22~26)
  - Task 4: 둘(V18·21)
  - Task 5~8: 없음(화면·칸)
- V10 은 스펙이 P3G-7 에 걸었다. 접수만 하는 Task 1 시험으로는 「접수 때 복원」과 「종료 때 복원 없음」을 함께 가를 수 없어 Task 3 에 둔다.

## 완료 기준 대조표 (스펙 8.1)

| P3G | Task | P3G | Task |
|---|---|---|---|
| 1 | 1 | 16 | 3(손님 사유는 5) |
| 2 (③) | 1(순수)·3(통합) | 17 | 2 |
| 3 (②) | 1 | 18 | 4 |
| 4 (④) | 1·2(PG 1회) | 19 | 4 |
| 5 (①) | 1 | 20 | 4 |
| 6 | 1(행·재고)·2(PG) | 21 | 5 |
| 7 | 1·3 | 22 | 1·2·3(동작마다) |
| 8 (⑤) | 2 | 23 | 2 |
| 9 | 2 | 24 | 6·7·8 |
| 10 | 2 | 25 | 8 |
| 11 | 2 | 26 | 3 |
| 12 (⑥) | 2 | 27 | 1(접수)·3(실행)·6(글자) |
| 13 | 2(배송 뒤)·3(나머지) | 28 | 3 |
| 14 | 1 | 29 | 3 |
| 15 | 1·2·3 | 30 | 3 |

## 묶음 경계와 PR 경계

- PR 은 하나다(`feat/phase3g-refunds`, V27). 커밋 여덟 + 보정.
- 백엔드 Task 1~5 는 차례가 있다.
  - Task 2 의 `send` 는 Task 1 의 행과 입구를 쓴다.
  - Task 3 의 0원·사람 확인은 `send` 의 단계를 쓴다.
  - Task 4 의 A-508 은 `refunds` 행을 읽는다.
  - Task 5 의 칸은 Task 1~3 이 만든 상태를 그린다.
- 프런트 Task 6·7 은 Task 1~5 의 `schema.d.ts` 위에서 하고, Task 7 은 Task 6 의 `refundLabel` 을 쓴다.
- Task 1 이 크다(실측·마이그레이션·금액 식·접수·취소). 나누지 않는 까닭은 해석 2 다.
- Task 2 도 크다(어댑터·`send`·두 처리기). 어댑터만 떼면 `CANCEL_DECLINED`·`balance` 를 쓰는 곳 없이 시험만 남는다.

## 자체 검토

1. **스펙 덮기**
   - PG-1(Architecture·Task 1~4), 2·4·5·6·16·18·19·20(Task 2), 3·7·8·9·10·11·12·14·17·27·29(Task 1), 13·30·31(Task 3), 15(Task 2·3), 21~24·28(Task 4), 25(Task 5·6), 26(Task 1~3)
   - 2.8 의 칸마다의 길은 P3G-26·27·28·29 와 Task 2 의 설정 꺼짐 시험이 덮는다.
   - 7절 CSRF 는 P3G-30(Task 3)이 덮는다.
   - 13.4 미룸 1(잠금 차례)은 Task 3 Step 2 가 덮고, 나머지 다섯은 결정 문서 「최종 보고 항목」(Task 8)이 맡는다.
   - 13.3 질문 다섯은 해석 7·9 가 답한다.
2. **문구·이름 대조**
   - 레코드 이름 열둘이 `openapi.json` 과 겹치지 않는다(확인).
   - 아래 이름이 Task 사이에 같은 글자다: `Refunds.amount`·`request`·`cancel`·`send`·`reject`·`resolve`·`Owner`·`Result`, `RefundFixture.placed`·`ledgerHolds`, `cancelHold`·`CANCEL_ENTERED`·`FakeGateway.balance`, `CANCEL_DECLINED`, `REFUND_WINDOW`·`REFUND_COOL_DOWN`, `REFUND_OPEN`, `refundLabel`.
3. **바뀌는 기존 시험**: 스펙 8.3 + `FakeGateway`(해석 3)·`ReconcileApiTest:410`(해석 10)이다. 표 밖이 깨지면 멈춘다.
4. **Review Focus**: 다섯 모두 소유 Task 의 시험 이름이 있다.
5. **분량**: 790줄 안팎으로 스펙(567줄)의 1.4배다 — 지시 상한(2배) 안이고, 줄 수는 짧은 항목 줄 때문이다. 코드 몸은 금액 식 표 시험 하나뿐이고, 나머지는 시그니처·SQL 글자·시험 이름·단언이다.
6. **스펙과 달라진 곳**(보고 대상)
   - 해석 2: Task 1 이 접수·취소까지 맡는다.
   - 해석 3: 스펙 5절의 `hold` 사실 오류 — 가짜 PG 에 취소 붙잡기를 더한다(스펙 5절 문장도 이 계획 커밋 뒤 정정 커밋에서 고쳤다).
   - 해석 5: 소유권 잠금 문장의 출처.
   - 해석 8: P-507 응답 칸 둘이 더 붙는다.
   - V10 을 Task 3 에 둔다.
