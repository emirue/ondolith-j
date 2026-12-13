# Phase 3-H2a 교환(P-512·A-511 교환·교환 송장·도착) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 손님은 배송완료 주문의 품목 하나를 같은 상품의 다른 조합(차액 ≤ 0)으로 바꿔 달라고 요청한다. 요청할 때 새 조합 재고를 잡는다. 관리자는 A-505 에서 교환을 다룬다.
- 수거를 확인하거나 거부한다. 거부하면 잡은 재고를 푼다.
- 교환을 마친다. 음수 차액은 품목 몫 안에서 3-G 장부(`refund_items` 수량 0)로 환불한다.
- 교환 송장을 넣고 도착을 적는다. 도착하면 교환 행은 `settled`, 주문은 `delivered` 다.

**Architecture:**
- 마이그레이션은 `V29__exchanges.sql` 하나다(스펙 4.1 SQL 그대로). **새 의존성 없음. PG 호출처를 새로 만들지 않는다**(`Refunds.send` 를 부를 뿐).
- 새 백엔드 코드는 `commerce.payment.ExchangeController` 하나다. 처리기 다섯: 고를 조합 GET·P-512·collect·reject·complete.
- 고치는 기존 코드
  - `ReturnController`: 종류 술어(PX-24), 도우미 다섯을 package-private static 으로(해석 2)
  - `Refunds`: 교환 차액 환불의 거부 409·직접 확인·`cancelReason`(PX-23)
  - `OrderAdminController`: A-510 `from = exchange_shipped`·A-506 짝 셋째(PX-14·15)
  - `OrderParts`: 교환 칸 셋·`shipments[].kind`·환불 예정액 종류 술어(PX-24)
- 프런트
  - storefront: 새 `ExchangeForm.tsx`, `OrderDetail` 의 「반품·교환 내역」·수량 0 품목 줄
  - shop: 새 `ExchangeActions.tsx`, `OrderPage` 의 교환 행·교환 송장·도착·환불 행 갈래
  - 공유: `orderStatus.ts` 이름표

**Tech Stack:** 3-H1 과 같고 판을 바꾸지 않는다.

**Spec:** `docs/superpowers/specs/2026-12-17-phase3h2-exchange-design.md`
- 3-H2a 몫: 0.1, PX-1~10·14~16·21~24, 2.1~2.3·2.5~2.8, 3절의 3-H2a 줄, 4.1, 5절 3-H2a, 6절의 (a)·변이 단계 a, 7절 1~7, 8절 1·2, 9.1 의 1~4.
- 3-H2b 몫(P-514·V30·차액 결제·직접 받음·미납·A-508)은 이 계획 밖이다.
- 결정 문서 「Phase 3-H1 구현 결과」·3-H1 계획 「3-H1 에서 정한 것」의 이름·문구·상수는 그대로 쓴다.
- Task 에이전트는 실행 세션이 준 지침 파일과 ledger 를 먼저 읽는다.

**메모리 측정은 Phase 3 끝에 한 번 한다**(개요 6절). 이 계획에 측정 Task 는 없다.

## Global Constraints

**이어받는 것**: 3-H1 계획 Global Constraints 를 따른다(바깥 망 금지·시험 값·처리기에 `@Transactional` 없음·PG 호출은 트랜잭션 밖·주문 행 먼저·`OrderStatus` 는 `move` 만·Problem Details). 바뀌거나 더한 것은 아래와 같다.

- **`rm` 을 쓰지 않는다.**
  - 변이: Green 코드를 `git add` 로 올린다 → 변이를 넣고 Red 를 본다 → `git restore <파일>`(색인에서 되돌림) → `git diff --exit-code` 가 0 이어야 다음으로 간다.
  - 실측: 새 파일을 만들지 않는다. 남길 값어치가 있으면 영구 시험으로 둔다(실측 1 — Task 1). 아니면 기존 추적 시험 파일에 임시 메서드로 넣고 `git restore` 한다.
- **E2E 는 로컬에서 돌리지 않는다.** spec 은 `npm run typecheck` 로 컴파일만 본다(`tsconfig.json` `include` 에 `e2e` — 확인). 실행은 PR CI 가 한다(push 는 사용자 승인 뒤).
- **백엔드 전체 시험은 Task 4 끝에 한 번.** 그 밖은 `-Dtest=` 로 그 Task 의 클래스만 돌린다. Task 7 은 백엔드를 다시 돌리지 않는다.
- 명령
  - 백엔드: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test -Dtest='<클래스,…>'`
  - 프런트: `cd src/front && nice -n 19 npx vitest run <경로>`, `npm run typecheck`, `npm run gen:api`
- 바뀌는 기존 시험은 해석 1 표뿐이다. **표 밖의 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.**
- 돈을 쓰는 통합 시험은 끝마다 `RefundFixture.ledgerHolds(f, orderId)` 를 부른다(교환 불변식은 Task 3 이 넣는다).
- 변이는 「변이 번호 표」(스펙 6.2 의 단계 a — 열둘)에만 건다.
- 커밋
  - 메시지는 Task 마다 적힌 `교환 N: …` 이고, 끝에 빈 줄과 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>` 을 붙인다.
  - 커밋 전 `bash scripts/check-public.sh <바뀐 파일>` 이 exit 0 이어야 한다. push 하지 않는다.
- **Task 보고는 10줄 이내**: 커밋, 돌린 시험 명령과 통과·실패 수, 변이 Red 결과, (프런트) 묶음 크기, 멈춘 판단. ledger 한 줄은 3-H1 꼴.
- **결정 문서 「Phase 3-H2a 구현 결과」 절은 「사용자 확인 항목」과 「미실행」 둘만** 적는다. 변이 표·완료 기준 대조 표·시험 숫자·묶음 표는 넣지 않는다.
  - 실측 결과는 스펙 8절의 「결과(3-H2a)」 줄에 적는다.
  - 변이·묶음 크기는 Task 보고에 적는다.
- 사용자 확인 전 항목(스펙 RX-1·3·4·5·7·9·10)에 닿는 새 판단이 생기면 멈춰 보고한다.

### 3-H2a 에서 정한 것

**경로**(응답 코드 집합은 스펙 3절, OpenAPI 애너테이션에 그대로)

| 경로 | 처리기 | 권한 |
|---|---|---|
| `GET /api/shop/orders/{orderNo}/items/{itemId}/exchange-options` | `ExchangeController.options` | `@PublicApi` + 소유권 술어(잠그지 않는다) |
| `POST /api/shop/orders/{orderNo}/exchanges` | `request` | `@PublicApi` + `RefundController.owner` |
| `POST /api/admin/shop/orders/{orderNo}/exchanges/{returnId}/collect` | `collect` | `ORDER_RETURN` |
| `POST …/exchanges/{returnId}/reject` | `reject` | `ORDER_RETURN` |
| `POST …/exchanges/{returnId}/complete` | `complete` | `ORDER_RETURN`. Δ < 0 이면 `actor.covers(Set.of(ORDER_REFUND))`(아니면 403) → `reauth.require(request)` |

**여는 접근**(해석 2)
- `ReturnController` 의 다섯을 package-private `static` 으로 바꾼다: `Locked`, `lock(JdbcClient, String, Refunds.Owner)`, `move(JdbcClient, UUID, OrderStatus, OrderStatus)`, `EXPIRED_SQL`, `id8`. 몸은 그대로이고, `ReturnController` 안의 호출만 첫 인자를 더한다.
- `ExchangeController` 는 package-private 클래스다(다른 패키지가 부르지 않는다).

**타입**
- `ExchangeController` 레코드(새 이름 넷은 `openapi.json` 에 없다 — 확인)
  - `ExchangeOption(UUID variantId, String optionLabel, long unitDifference, boolean inStock)`
  - `ExchangeInput(UUID orderItemId, Integer quantity, UUID variantId, String reason)`
  - `ExchangeAccepted(UUID returnId, long priceDifference)`
  - `ExchangeCompleted(UUID returnId, String orderStatus, @Schema(nullable = true) ReturnController.ReturnRefund refund)`
  - 거부 본문은 `RefundController.RejectInput` 을 재사용한다.
- `OrderParts`(Task 4)
  - `ReturnView` 끝에 셋을 더한다: `String kind`, `@Schema(nullable = true) String newOptionLabel`, `@Schema(nullable = true) Long priceDifference`.
  - `ShipmentInfo` 끝에 `String kind` 를 더한다.
- 시험 도우미(`RefundFixture`, `public static` — `auth.ReauthTargetsTest`·`orderview` 시험이 부른다)
  - `UUID exchangeRow(AuthFixture f, UUID orderId, String status, UUID itemId, int quantity, UUID newVariantId, long priceDifference)`
    - 교환 행과 품목 행을 SQL 로 넣는다. 옵션 글자는 「시험 옵션」, 사유는 「시험 교환」이다.
    - `requested`·`collected` 면 주문을 `exchange_<status>` 로 옮긴다. `settled`·`rejected` 면 주문을 건드리지 않는다(`rejected` 는 거부 사유 「시험 거부」).
  - `UUID variant(AuthFixture f, UUID itemId, int priceDelta, int stock)` — 그 품목의 상품에 노출된 조합 하나를 더한다(`option_values` `{"색상":"시험-<seq>"}`).

**고정 문구**(`ExchangeController`·`Refunds`·`OrderAdminController` 상수, 스펙 글자 그대로)

| 곳 | 코드·칸 | 글자 |
|---|---|---|
| P-512 상태 | 409 | 「배송 완료된 주문만 교환을 요청할 수 있습니다」. `confirmed` 면 「구매확정된 주문은 교환할 수 없습니다」 |
| P-512 기간(`order.return_days`) | 409 | 「교환 기간(배송완료 후 %d일)이 지났습니다」 |
| P-512 열린 건(23505 `returns_order_open_key`) | 409 | 「이미 처리 중인 요청이 있습니다」 |
| P-512 재교환·다른 상품 | 409 | 「이미 교환한 품목입니다」·「교환은 같은 상품의 다른 옵션으로만 됩니다」 |
| P-512 입력 | 422 `errors.items` | 「교환할 품목·옵션·수량을 고르세요」(품목·조합 id 없음, 수량 없음·1~999 밖) |
| | 422 `errors.reason`·`errors.quantity` | `Refunds.CLOSE_REASON`·`Refunds.REMAINING` |
| | 422 `errors.variant_id` | 지금 조합 「지금과 다른 옵션을 고르세요」, 재고(23514 `product_variants_stock_check`) 「선택하신 옵션의 재고가 부족합니다」, Δ > 0 `NOT_YET` 「더 비싼 옵션으로의 교환은 아직 받지 않습니다」, \|Δ\| > `Money.MAX_AMOUNT` 「차액이 너무 큽니다」 |
| 교환 409 | | 비교-교환 0행·상태 다름 「교환 상태가 이미 바뀌었습니다」 |
| | | reject on `collected` 「수거한 교환은 거부할 수 없습니다」 |
| | | complete on `requested` 「수거 확인 후에 교환을 마칠 수 있습니다」 |
| | | complete Δ > 0 「더 비싼 옵션으로의 교환은 아직 처리할 수 없습니다」(I-1) |
| complete 403·422 | | `ReturnController.NO_REFUND`. 결제 없음 `Refunds.NO_PAYMENT`, 한도(23514·22003) `Refunds.OVER` |
| `Refunds` 거부 409 | | `NO_REJECT_EXCHANGE` 「교환 차액 환불은 거부할 수 없습니다 — 교환을 마쳤습니다. 다시 실행하거나, PG 밖에서 돌려줬으면 「직접 돌려줌」으로 닫으세요」 |
| `cancelReason` | | `exchange` → 「교환 차액 환불」 |
| A-510 | 422 `errors.from` | 「첫 입력은 배송 준비, 수정은 배송 중, 교환 송장은 교환 발송에서만 됩니다」 |
| A-506 교환 | 409 | 「교환품 송장을 먼저 넣으세요」 |
| 작업 로그 `order.return`(대상 주문번호) | | 「교환 수거 확인 · <교환 id 8>」, 「교환 거부 · <교환 id 8>」, 「교환 완료 Δ -3000 → exchange_shipped (환불 #<환불 id 8>) · <교환 id 8>」(환불이 없으면 괄호 없음) |
| 작업 로그 `order.shipment` | | 「교환 cj ****1234」·「교환 cj ****1234 수정」 |

**SQL 글자**(뜻이 갈리는 곳만)
- 교환 찾기(주문 잠금 뒤): `SELECT t.status, t.new_variant_id, t.price_difference, x.order_item_id, x.quantity FROM returns t JOIN return_items x ON x.return_id = t.id WHERE t.id = ? AND t.order_id = ? AND t.kind = 'exchange'`. 없으면 404 이고, 다른 주문의 교환·반품 id 도 같은 몸이다.
- 재교환: `SELECT EXISTS (SELECT 1 FROM returns t JOIN return_items x ON x.return_id = t.id WHERE x.order_item_id = ? AND t.kind = 'exchange' AND t.status <> 'rejected')`.
- complete 의 Δ 는 트랜잭션 전에 읽는다: `SELECT t.price_difference FROM returns t JOIN orders o ON o.id = t.order_id WHERE t.id = ? AND o.order_no = ? AND t.kind = 'exchange'`. 없으면 404(권한 403 보다 먼저).
- 음수 차액 몫: `c = min(−Δ, Refunds.amount(net, n, s, q, L))`. `net = line_amount − discount_amount`, `n = quantity`, `s = settled_quantity`, `q` = 교환 수량, `L` = `Refunds.LIVE` — 품목 `FOR NO KEY UPDATE` 뒤에 읽는다.
- 고를 조합: 품목을 소유권 술어로 읽는다(없으면 404). 조합은 `product_id = 품목 상품 AND is_visible AND id <> 품목 조합 ORDER BY created_at, id` 이고, 상품이 숨김이면 빈 목록이다. `unit_difference = v.price_delta − 품목 조합 price_delta`(품목 조합은 숨김이어도 읽는다). 옵션 글자는 `CartLines` 꼴이다(`product_options` 를 `sort_order` 로 읽어 `Options.label`). `option_values` 는 `CartLines` 처럼 제 private `TypeReference<Map<String, String>> OPTION_VALUES` 로 읽는다 — `ProductsController.OPTION_VALUES` 는 package-private 이라 `payment` 에서 부를 수 없다(확인).

## 스펙 해석(스펙이 침묵하거나 코드와 갈리는 곳)

1. **바뀌는 기존 시험**(스펙 6.3 (a) + grep 으로 찾은 것). 단언 완화가 아니라 V29 가 바꾼 것이다.

   | 시험 | Task | 까닭 |
   |---|---|---|
   | `MigrationTest` 판 목록·마지막 판 `"28"` → `"29"`(77·274·1315·1474행) | 1 | V29 |
   | 〃 「V26_…」: `shipments` 칸 목록 + `return_id`. `return_id` 없는 `exchange` 송장 둘(1264-1265)은 지나던 것이 `shipments_return_pair_check` 23514 로 | 1 | 4.1 |
   | 〃 「V27_…」: `refunds_kind_check` 목록 밖 값 `"exchange"`(1353) → `"swap"`, `refund_items_quantity_check` 의 수량 0(1391) → −1 | 1 | 4.1 — `exchange`·수량 0 이 허용 값이 됨 |
   | 〃 「V28_…」: `returns` 칸 목록 + 셋 | 1 | 4.1 |
   | `admin/SystemApiTest` 판 목록 `"29"` | 1 | V29 |
   | `orderview/AdminOrdersApiTest.A505_는_전체_칸과_…`: SQL 교환 송장 둘에 `exchangeRow(…, "settled", …)` 둘의 `return_id` 를 붙인다(그 시험은 `returns` 개수를 보지 않는다 — 단언 그대로). Task 4 에서 `shipments` 칸 목록에 `kind` | 1·4 | 4.1·PX-14 |
   | `OpenApiFileTest`(경로 목록 71행·`ReturnView`·`ShipmentInfo` 칸)·`openapi.json`·`schema.d.ts` | 1·2·3·4 | 새 경로·칸 |
   | `ReauthTargetsTest` `TARGETS` +1(complete), `NOT_TARGETS` +2(collect·reject), `case` 셋 | 2·3 | P3H2-6·14 |
   | `RefundFixture.ledgerHolds` 질의 둘을 더함(해석 4) | 3 | 4절 불변식 |
   | `OrderAdminApiTest.P3F_8_거부들` 의 A-510 `from` 글자 | 4 | PX-14 |
   | `OrdersApiTest.RETURN_VIEW` + 셋 | 1 | 3절 |
   | `orderStatus.test` `REFUND_KIND` 항목 셋 → 넷 | 5 | 「교환 차액 환불」 |

   - 프런트 시험의 주문 고정값은 형이 없는 객체다(`OrderPage.test.tsx`·`OrderDetail.test.tsx` 의 `order = (over: Record<string, unknown>)` — 확인). 새 칸이 typecheck 를 깨지 않는다.
   - **3-H2b 가 깰 것(이 계획에서 고치지 않는다)**: 「V24_…」 1077행과 `ReconcileApiTest` 408·801행은 `return_id` 없는 `exchange_diff` 결제를 넣는다. V30 의 짝 CHECK 에서 깨진다.
2. **패키지 접근**: 「여는 접근」의 도우미 다섯은 스펙이 말하지 않았다. 복사하면 `lock` 의 소유권 술어와 404 몸이 두 벌이 되므로 열어서 함께 쓴다. 「스펙과 달라진 곳」으로 보고한다.
3. **`OrderParts` 는 둘로 나눈다.** `ReturnView` 칸 셋과 환불 예정액의 종류 술어는 Task 1, `ShipmentInfo.kind` 는 Task 4 다. 술어를 늦추면 `collected` 교환 행의 `fee_amount` NULL(`Long`)이 `settlement(…, long)` 에서 언박싱 NPE 를 내 그 주문의 P-502·A-505 가 500 이 된다. Task 2·3 의 시험이 그런 주문의 상세를 읽기 때문이다.
4. **`ledgerHolds` 는 Task 3 에서 넓힌다**(돈을 처음 쓰는 Task). 질의 둘을 더한다.
   - 여섯째: `kind = 'exchange'` 환불마다 `refund_items` 한 행·수량 0·그 금액 = 환불액 ≤ `−returns.price_difference`.
   - 일곱째: `kind <> 'exchange'` 환불의 `refund_items.quantity ≥ 1`.
   - 기존 셋째(`partial`)·넷째·다섯째(`return`) 질의는 그대로다.
5. **`exchangeLabel` 의 「차액 결제 대기」**: 이름표만 지금 둔다. 주문 상태 `exchange_payment_pending` 은 3-H2a 에서 생기지 않는다.
6. **실측(스펙 8절)**
   - 1 은 영구 시험 `MigrationTest.V29_행이_있는_표에_V29_는_다시_쓰지_않는다` 로 한다. `target("28")` 꼴(`MigrationTest` 62행 등)이다.
   - 2 는 P3H2-4 의 경쟁 시험 둘과 잠금 차례 대조로 갈음한다.
     - P-512: 주문 → 상품 KEY SHARE → 조합.
     - 주문 생성·결제대기 만료(`CheckoutController.java:110-119`, `PaymentExpiry.java:37-42`): 상품 → 조합.
     - 상품 지우기: 상품 FOR UPDATE → CASCADE.
     - 셋 다 상품 → 조합 차례라 순환이 없다(추정). 결과 줄에 「시험 + 대조(추정)」로 적는다.
7. **complete 의 404 는 403 보다 먼저다.** Δ 를 읽는 질의가 주문번호와 종류를 함께 본다. `order.return` 이 있으면 그 주문을 이미 볼 수 있으므로 드러나는 것이 없다.
8. **교환 갈래는 어디서나 `kind === "exchange"`(서버는 `"exchange".equals`)로만 가른다** — 반품 행·송장·환불 품목 모두. 그 밖(칸이 없는 기존 시험 고정값 포함)은 3-H1 동작 그대로다. 그래서 최초 송장은 `kind !== "exchange"` 로 찾는다.

## Review Focus

1. **부분 환불한 품목의 음수 차액은 남은 몫까지만 나간다** — n 2·net 10,000 에서 P-507 로 1개(5,000)를 돌려준 뒤 남은 1개를 Δ −6,000 으로 바꾸면 환불은 5,000 이다(6,000 이 아니다). 시험: Task 3 `P3H2_6_부분_환불_뒤_교환_차액은_남은_몫까지`.
2. **품목 조합이 나중에 숨겨져도 교환된다** — 고를 조합 GET 이 차액을 보이고 P-512 가 201 이다. 시험: Task 2 `P3H2_2_품목_조합이_숨겨져도_고를_조합과_P512_는_된다`.
3. **비회원은 grant 로만** — grant 가 있으면 GET 200·P-512 201, 없으면 둘 다 한 몸 404 이고 세션이 생기지 않는다. 시험: Task 2 `P3H2_2_비회원_grant_는_201_없으면_GET_과_P512_모두_404`.
4. **교환이 가리키는 조합의 상품 지우기는 409 다**(500 이 아니다) — `order_items_product_fkey` 가 `returns_new_variant_fkey` 보다 먼저 온다(`ProductsController.java:406` 주석의 3-C 실측 2). 시험: Task 1 `P3H2_1_교환이_가리키는_조합의_상품_지우기는_409`.
5. **교환 중 다른 길은 409·장부 그대로** — `exchange_requested`·`exchange_collected` 에서 P-511·P-507·P-510 이 409 이고 `settled_quantity`·`refunded_amount` 가 그대로다(3-H1 검토 M-3 과 같은 빈틈). 시험: Task 2 `P3H2_2_교환_중_P511_P507_P510_은_409_장부_그대로`.

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리** — `git status` 가 깨끗하고 브랜치가 3-H2a feature 브랜치다(이 계획 커밋 위). rebase·reset 하지 않는다.
- [ ] **Step 2: 번호·의존성** — `ls src/back/src/main/resources/db/migration | sort -V | tail -1` 이 `V28__returns.sql` 이다. `git diff main -- src/back/pom.xml src/front/package.json` 이 비어 있다.
- [ ] **Step 3: 기준값** — 결정 문서 「Phase 3-H1 구현 결과」의 값을 쓰고 다시 재지 않는다. 프런트 1,145 통과(93 파일), 묶음 `index` 318.81·`AdminGate` 100.57·`shop` 73.25·`storefront` 40.70·`won` 1.14 kB.

---

## 백엔드(Task 1~4)

### Task 1: 실측 1·V29·종류 술어·교환 칸·시험 도우미 (스펙 PX-6·17·24, 4.1, 8절 1, P3H2-1(a)·11(반품 칸)·12(반품 경로), V13·V16, Review Focus 4)

**Files:**
- Create: `src/back/src/main/resources/db/migration/V29__exchanges.sql`
- Modify
  - `commerce/payment/ReturnController.java`(`snapshot` 술어 하나 — 398행)
  - `commerce/orderview/OrderParts.java`(`RETURNS` 질의, `returns()` 의 `collected` 갈래 151행, `ReturnView`)
  - 시험: `MigrationTest`, `admin/SystemApiTest`, `orderview/AdminOrdersApiTest`, `order/OrdersApiTest`(`RETURN_VIEW`·새 시험 하나), `OpenApiFileTest`(`ReturnView` 칸), `commerce/payment/RefundFixture`(도우미 둘), `commerce/payment/ReturnSettleApiTest`(새 시험 하나), `commerce/catalog/ProductsApiTest`(새 시험 하나)
  - `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: V28, `RefundFixture.placed`·`returnRow`
- Produces: V29, `RefundFixture.exchangeRow`·`variant`, `ReturnView.kind`·`newOptionLabel`·`priceDifference`

- [ ] **Step 1: 실패하는 시험**
  - `MigrationTest.V29_교환_칸_CHECK_트리거`: P3H2-1(a) 목록 그대로다.
    - 23514 아홉, 지나는 것 둘, 23505 `shipments_return_key`.
    - P0001: `new_variant_id`·`new_option_label`·`price_difference`·`shipments.return_id` SET.
  - `MigrationTest.V29_행이_있는_표에_V29_는_다시_쓰지_않는다`(실측 1)
    - `target("28")` 에서 `returns`(반품 `collected`)·`refunds`(`return`·`partial`)·`refund_items`·`shipments`(`initial`) 행을 넣고 `pg_relation_filenode` 를 읽는다.
    - 끝까지 올린 뒤 넷 다 filenode 가 같고, 행이 그대로이며 새 칸이 NULL 이다.
  - 해석 1 의 Task 1 행 기존 시험을 고친다.
  - `ReturnSettleApiTest.P3H2_12_반품_경로에_교환_id_는_404`: `exchangeRow` 의 `requested`·`collected` 교환에 반품 collect·reject·settle 이 셋 다 404 이고, 행·주문·재고가 그대로다.
  - `OrdersApiTest.P3H2_11_교환_칸_셋과_collected_교환_행의_refund_amount_는_null`(V16): `exchangeRow(collected, −2000)` 의 주문을 P-502·A-505 로 읽으면 200 이고 `kind` `exchange`·`new_option_label` 「시험 옵션」·`price_difference` −2,000·`refund_amount` null 이다. 반품 행은 `kind` `return`·나머지 둘 null 이다. 술어가 없으면 500 이다(해석 3).
  - `ProductsApiTest.P3H2_1_교환이_가리키는_조합의_상품_지우기는_409`: `delivered` 주문 + `variant` + `exchangeRow(requested)` 뒤 상품 지우기 → 409 「주문된 상품은 지울 수 없습니다. 숨기세요」(`ProductsController.ORDERED`)이고 상품·조합이 그대로다.
- [ ] **Step 2: Red 확인** — 위 클래스를 돌려 새 시험이 V29 없음·404 아님으로 실패하는지 본다.
- [ ] **Step 3: 구현**
  - V29 는 스펙 4.1 SQL 글자 그대로다.
  - `snapshot` 의 질의에 `AND kind = 'return'` 을 더한다.
  - `OrderParts`: `RETURNS` 에 `t.kind, t.new_option_label, t.price_difference` 를 더한다. 환불 예정액은 `collected` **이고 `kind = 'return'`** 일 때만 셈한다.
  - 도우미 둘은 「타입」 절 그대로다.
- [ ] **Step 4: Green** — `-Dtest='MigrationTest,SystemApiTest,AdminOrdersApiTest,OrdersApiTest,ReturnSettleApiTest,ReturnRequestApiTest,ProductsApiTest,OpenApiFileTest'` 를 돌리고 `npm run gen:api` 한다.
- [ ] **Step 5: 변이** — V13·V16(표).
- [ ] **Step 6: 스펙 8절 1 의 결과 줄** — 「결과(3-H2a): 영구 시험 …, filenode 넷 그대로」.
- [ ] **Step 7: 커밋** — `교환 1: V29 교환 칸·교환 차액 환불(수량 0 품목 행)·교환 송장 칸과 트리거, 반품 경로는 반품 행만(교환 id 는 404), 주문 상세의 교환 칸(종류·새 옵션·차액 — 교환 행에는 환불 예정액 없음), 교환 시험 도우미`

### Task 2: 고를 조합·P-512·수거 확인·거부 (스펙 PX-2~8·21·22, 2.2·2.3, 2.8 #1~3·8~10, 8절 2, P3H2-2(a)·3·4·12(교환 경로)·14(a — 셋), V1~V4·V15, Review Focus 2·3·5)

**Files:**
- Create
  - `src/back/src/main/java/dev/ondolithj/commerce/payment/ExchangeController.java`(처리기 넷)
  - `src/back/src/test/java/dev/ondolithj/commerce/payment/ExchangeRequestApiTest.java`
- Modify
  - `ReturnController`(해석 2 — 호출만 바뀐다)
  - 시험: `ReauthTargetsTest`(`NOT_TARGETS` +2, `case` 둘 — `exchangeRow(requested)`), `OpenApiFileTest`
  - `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 1 전부, `PaymentController.LOCK_ORDER`·`grant`·`me`, `RefundController.owner`·`RejectInput`, `Refunds.LOCK_ADMIN`·`CLOSE_REASON`·`REMAINING`, `PolicyController.returnDays`, `Options.label`
- Produces: `ExchangeController` 와 그 레코드·상수(`NOT_YET` 포함), 경로 넷

- [ ] **Step 1: 실패하는 시험 — `ExchangeRequestApiTest`**
  - 주문은 `RefundFixture.placed(f, "delivered", …)` 로, 새 조합은 `variant` 로 만든다. 옛 조합 차액은 SQL 로 둔다.
  - 고를 조합
    - `PX21_고를_조합은_같은_상품_노출_지금_조합_빼고_차액과_재고`: 칸 넷, 숨긴 조합은 없다, 재고 0 이면 `in_stock` false, 옛 +2,000·새 0 이면 −2,000.
    - `PX21_상품이_숨김이면_빈_목록_남의_주문은_404`
  - P-512 (P3H2-2(a))
    - `P3H2_2_배송완료만_받고_구매확정은_다른_409`(`exchange_requested`·`return_requested` 도 409)
    - `P3H2_2_기간은_DB_시계_7일_앞뒤_1분`
    - `P3H2_2_남은_수량까지_201_넘으면_422`
    - `P3H2_2_다른_주문_품목_남의_주문_404_숨긴_조합_숨긴_상품_404_다른_상품_409_지금_조합_422_사유_없음_422`: 끝마다 재고가 그대로다.
    - `P3H2_2_Δ_손셈과_Δ_양수_422`: 옛 +2,000·새 0·q 1 → 201 `price_difference` −2,000, 같은 값 → 0, 옛 0·새 +2,000 → 422 `errors.variant_id` = `NOT_YET` 이고 재고·행·주문이 그대로다.
    - `P3H2_2_요청_뒤_옛_조합_차액을_바꿔도_저장된_Δ_그대로_본문의_금액_칸은_읽지_않는다`
    - `P3H2_2_201_이면_주문은_exchange_requested_delivered_at_그대로`: 교환 행 `requested`·새 조합·옵션 글자(`Options.label`)·Δ, `return_items` 한 행, 작업 로그 0.
    - `P3H2_2_차액이_한도를_넘으면_422`: 옛 +1,500,000,000·새 −500,000,000(기본가 500,000,000)·q 2.
    - `P3H2_2_도착한_교환의_품목은_409_거부된_교환의_품목은_201`(`exchangeRow` `settled`·`rejected`)
    - Review Focus 2·3·5 의 시험 셋
  - 재고 (P3H2-3)
    - `P3H2_3_요청하면_새_조합_재고_빼기_q_재고_q_빼기_1_이면_422_그대로`
    - `P3H2_3_거부하면_재고_더하기_q_주문_delivered_delivered_at_그대로_로그`
    - `P3H2_3_실패한_요청과_수거한_교환_거부_409_뒤_재고_그대로`
    - `P3H2_3_거부_둘은_하나만_재고_한_번`(원시 연결이 주문 행을 쥔 동안 둘 → `awaitLockWaiters(2)`)
  - 경쟁 (P3H2-4)
    - `P3H2_4_같은_주문의_P512_둘은_하나만_201`
    - `P3H2_4_P512_와_주문_생성이_마지막_재고_하나를_두고_하나만`: 원시 연결이 조합 행을 쥔 동안 둘 → 재고 0, 음수 없음, 하나는 422·다른 하나는 3-C 재고 오류. 주문 생성은 HTTP 로 한다(장바구니 담기 → `POST /api/shop/orders` — `OrderApiTest` 의 본문 꼴).
  - 수거 확인·거부
    - `PX7_수거_확인은_collected_와_exchange_collected_로그_다시_하면_409`
    - `PX8_거부_사유_없음_501자는_422`
    - `P3H2_12_교환_경로에_반품_id_와_다른_주문의_교환_id_는_404`
    - `PX22_order_return_없으면_수거_거부_403_재고_그대로`
    - `P3H2_14_P512_수거_거부는_CSRF_없으면_403_상태_그대로`
- [ ] **Step 2: Red 확인** — 경로가 없어 404·405 로 실패하는지 본다.
- [ ] **Step 3: 구현**
  - `options`: 「SQL 글자」의 고를 조합. 읽기만 하고 잠그지 않는다.
  - `request`: 스펙 2.2 ①~⑩ 차례 그대로다.
    - 입력 422 는 질의 전에 본다.
    - ④ 앞에서 새 조합의 `product_id` 를 잠그지 않고 읽는다. 없으면 404, 품목 상품과 다르면 409 다.
    - 그다음 상품 `FOR KEY SHARE` → 조합 `FOR NO KEY UPDATE` 로 노출을 본다(404).
    - 재교환 검사는 ③ 뒤, ④ 앞이다.
  - 예외 → 응답은 `ExchangeController.refused` 가 정한다(3-H1 `refused` 꼴). 23505 `returns_order_open_key` → 409, 23514 `product_variants_stock_check` → 422 이고, 그 밖은 SQLState·제약 이름만 남기고 500 이다.
  - `collect`·`reject`: 스펙 2.3. 비교-교환은 `UPDATE returns SET status = ?, …, updated_at = now() WHERE id = ? AND status = 'requested'` 이다. 거부의 재고는 `UPDATE product_variants SET stock = stock + ? WHERE id = ?` 다.
- [ ] **Step 4: Green** — `-Dtest='ExchangeRequestApiTest,ReturnRequestApiTest,ReturnSettleApiTest,ReauthTargetsTest,OpenApiFileTest'` 를 돌리고 `npm run gen:api` 한다.
- [ ] **Step 5: 변이** — V1·V2·V3·V4·V15(표).
- [ ] **Step 6: 스펙 8절 2 의 결과 줄** — 해석 6.
- [ ] **Step 7: 커밋** — `교환 2: 고를 조합·교환 요청(같은 상품의 다른 옵션, 요청 때 차액 저장·새 조합 재고 잡기, 더 비싼 옵션은 아직 422, 재교환 409)·수거 확인·거부(재고 풀기)`

### Task 3: 교환 완료·3-G 넓힘·장부 불변식 (스펙 PX-9·10·23, 2.3 complete, 2.6, 2.8 #4·11·12·14·16, P3H2-5(a)·6(도착 전)·14(complete), V5~V7·V17, Review Focus 1)

**Files:**
- Create: `src/back/src/test/java/dev/ondolithj/commerce/payment/ExchangeCompleteApiTest.java`
- Modify
  - `ExchangeController`(`complete`)
  - `Refunds`(`cancelReason` 416 옆, `reject` 463 옆, `resolve` ⓑ 500행, 상수 하나)
  - 시험: `RefundFixture.ledgerHolds`(해석 4), `ReauthTargetsTest`(`TARGETS` +1, `case` — `exchangeRow(collected, Δ −1000)` + 승인 결제), `OpenApiFileTest`
  - `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 2, `Refunds.amount`·`LIVE`·`LOCK_PAYMENT`·`send`, `RefundController.recorded`, `ReturnController.ReturnRefund`·`NO_REFUND`, `Actor.covers`, `Reauth.require`, `FakeGateway.CANCEL_ARGS`·`onCancel`
- Produces: `complete`·`ExchangeCompleted`, `Refunds.NO_REJECT_EXCHANGE`

**돈을 쓴다** — 시험마다 끝에 `ledgerHolds` 를 부른다.

- [ ] **Step 1: `ledgerHolds` 넓힘(해석 4)** — 넓힌 뒤 3-G·3-H1 다섯 클래스가 그대로 Green 인지 본다: `-Dtest='RefundRequestApiTest,RefundSendApiTest,RefundCloseApiTest,ReturnSettleApiTest,ReturnRequestApiTest'`.
- [ ] **Step 2: 실패하는 시험 — `ExchangeCompleteApiTest`**(교환은 Task 2 API 로 만든다. SQL 은 표시한 것만)
  - P3H2-5(a)
    - `P3H2_5_Δ_0_은_exchange_shipped_환불_행_0_교환_행_collected_그대로`
    - `P3H2_5_requested_완료는_409_수거_확인_후에`
    - `P3H2_5_같은_교환의_완료_둘은_하나만`(원시 연결 + `awaitLockWaiters(2)`)
    - `P3H2_5_SQL_로_만든_Δ_양수_교환의_완료는_409_아무것도_바뀌지_않음`(`exchangeRow(collected, +2000)`, V17): 주문 `exchange_collected`, 결제·환불 행 수 그대로.
  - P3H2-6(도착 전)
    - `P3H2_6_n_2_net_10000_에서_1개_Δ_빼기_3000_은_환불_3000_품목_행_수량_0`: `settled_quantity` 그대로, 주문 `exchange_shipped`, 응답 `refund.amount` 3,000.
    - `P3H2_6_상한_net_1000_n_1_Δ_빼기_3000_은_1000`(V5)
    - `P3H2_6_net_0_이면_환불_행_없이_발송`
    - Review Focus 1 의 시험
    - `P3H2_6_Done_이면_환불_done_주문_exchange_shipped_그대로`
    - `P3H2_6_가상계좌는_virtual_account_결제_설정_꺼짐은_disabled_환불_requested`
    - 권한: `P3H2_6_order_return_만이면_Δ_음수_완료_403_쓴_것_없음_Δ_0_은_200`(V7), `P3H2_6_재인증_없으면_Δ_음수_완료_403`
    - `P3H2_6_작업_로그는_교환_완료_요약과_send_실행_1`: 3-H1 해석 5 와 같은 행 수.
    - 3-G 넓힘(PX-23): `P3H2_6_교환_차액_환불_거부는_409`, `P3H2_6_카드_교환_차액_환불_requested_직접_돌려줌_200`, `P3H2_6_cancelReason_은_교환_차액_환불`(`CANCEL_ARGS` 둘째 값)
    - `P3H2_6_장부_불변식`: 위 시험들의 끝 `ledgerHolds` 가 해석 4 의 질의 둘을 지난다(V6 은 여기서 Red).
  - `P3H2_14_완료는_CSRF_없으면_403_상태_그대로`, `P3G_12` 의 `.cancel(` 호출처 둘은 그대로 Green 이다.
- [ ] **Step 3: Red 확인**
- [ ] **Step 4: 구현**
  - `complete`: 스펙 2.3 차례 그대로다. Δ 는 「SQL 글자」, 권한은 「경로」 표대로다.
  - 선점·환불 행·품목 행은 `ReturnController.settle` ⑦~⑨ 꼴이다.
    - 환불 행은 `kind 'exchange'`·`requester 'admin'`·`reason ''`·`request_key` = 교환 id 문자열·`return_id` = 교환 id 다.
    - 품목 행은 (품목, 0, c) 다.
  - 23514·22003 → 422 `OVER` 는 `settle` 의 catch 꼴이다.
  - 커밋 뒤 `RefundController.recorded(refunds.send(orderNo, refundId, "requested", actor, ip))`. 응답 `refund.result` 는 그 `result` 다.
  - `Refunds`
    - `reject`: `row[1]` 이 `exchange` 면 `NO_REJECT_EXCHANGE` 다.
    - `resolve` ⓑ: `!r.kind().equals("return")` → `!Set.of("return", "exchange").contains(r.kind())`.
    - `cancelReason`: 「고정 문구」 표대로다.
- [ ] **Step 5: Green** — `-Dtest='ExchangeCompleteApiTest,ExchangeRequestApiTest,ReturnSettleApiTest,RefundRequestApiTest,RefundSendApiTest,RefundCloseApiTest,RefundsTest,ReauthTargetsTest,OpenApiFileTest'` 를 돌리고 `npm run gen:api` 한다.
- [ ] **Step 6: 변이** — V5·V6·V7·V17(표).
- [ ] **Step 7: 커밋** — `교환 3: 교환 완료(차액 0 은 발송, 음수는 품목 몫까지 3-G 장부로 환불하고 발송 — order.refund + 재인증, 더 비싼 옵션은 아직 409), 교환 차액 환불의 거부 409·직접 돌려줌·「교환 차액 환불」, 장부 불변식 둘`

### Task 4: 교환 송장·도착·송장 종류 칸·백엔드 전체 (스펙 PX-14~16, 2.5, P3H2-6(도착 뒤)·10·11(송장·환불 칸), V12)

**Files:**
- Modify
  - `commerce/order/OrderAdminController.java`(`PAIRS` 55행, `transition` 103-106행 앞, `shipment` 128-161행, `@ApiResponse` 설명 셋)
  - `commerce/orderview/OrderParts.java`(`shipments()`·`ShipmentInfo`)
  - 시험: `ExchangeCompleteApiTest`(도착 뒤), `OrderAdminApiTest`(`P3F_8` 글자), `OrdersApiTest`, `AdminOrdersApiTest`(`shipments` 칸), `OpenApiFileTest`
  - `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 3
- Produces: `ShipmentInfo.kind`

- [ ] **Step 1: 실패하는 시험**
  - `ExchangeCompleteApiTest`
    - `P3H2_10_교환발송에서_A510_은_교환_송장을_넣고_다시_하면_고친다_주문_상태_그대로`: 송장 행 하나·`kind exchange`·`return_id`, 로그 글자.
    - `P3H2_10_송장_없이_A506_은_409_있으면_delivered_delivered_at_새로_교환_행_settled`(V12)
    - `P3H2_10_도착_뒤_P511_은_201`
    - `P3H2_6_도착_뒤_교환하지_않은_1개_반품은_2000_이어서_나머지는_5000_합_10000`
    - `P3H2_6_도착_뒤_P507_1개는_2000`
  - `OrderAdminApiTest`: `P3H2_10_A510_from_exchange_shipped_는_교환_발송_주문만_다른_상태는_409`
  - `OrdersApiTest`·`AdminOrdersApiTest`
    - `P3H2_11_shipments_kind_와_refunds_exchange_의_items_수량_0`
    - `P3H2_11_다른_주문의_교환은_없다_비회원_가림_그대로`
- [ ] **Step 2: Red 확인**
- [ ] **Step 3: 구현**
  - `shipment`: `from` 셋째 갈래 `exchange_shipped`.
    - 잠금 → 그 주문의 `collected` 교환 행 하나(없으면 `IllegalStateException` — SQL 로만 생긴다).
    - `UPDATE shipments … WHERE return_id = ?` 가 0행이면 `INSERT (order_id, kind 'exchange', return_id, carrier, tracking_no)` 다.
    - 로그는 「고정 문구」다.
  - `transition`: `(exchange_shipped, delivered)` 면 `move` 앞에서 PX-15 차례를 밟는다(교환 행 → 송장 → `settled`).
  - `OrderParts.shipments` 질의에 `kind` 를 더한다.
- [ ] **Step 4: Green** — `-Dtest='ExchangeCompleteApiTest,OrderAdminApiTest,OrdersApiTest,AdminOrdersApiTest,CmsOrdersModeTest,OpenApiFileTest'` 를 돌리고 `npm run gen:api` 한다.
- [ ] **Step 5: 변이** — V12(표).
- [ ] **Step 6: 백엔드 전체 한 번** — `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test`.
  - 실패가 해석 1 표 밖이면 멈춰 보고한다.
  - 통과 수(surefire 보고서로 셈)를 Task 보고에 적는다.
- [ ] **Step 7: 커밋** — `교환 4: 교환 송장(교환 발송에서 넣고 고침)·교환품 도착(송장 필요, 교환 행 정산·delivered_at 새로), 주문 상세의 송장 종류`

---

## 프런트(Task 5~6)

### Task 5: 손님 화면 — 교환 요청·반품·교환 내역 (스펙 5절 3-H2a 쇼핑몰, P3H2-15(a 손님), I-2, Minor 3)

**Files:**
- Create: `src/front/src/features/storefront/ExchangeForm.tsx`(+`.test.tsx`)
- Modify
  - `src/front/src/features/storefront/OrderDetail.tsx`(+`.test.tsx`)
  - `src/front/src/shared/lib/orderStatus.ts`(+`.test.ts`)

**Interfaces:**
- Consumes: `MyOrder.returns`(`kind`·`new_option_label`·`price_difference`)·`shipments[].kind`, 고를 조합 GET, P-512, `ConfirmButton`, `useSave`
- Produces
  - `REFUND_KIND.exchange = "교환 차액 환불"`
  - `exchangeLabel(status: string, orderStatus: string): string` — `requested` 「접수」, `rejected` 「거부」, `settled` 「완료」. `collected` 는 주문이 `exchange_shipped` 면 「발송」, `exchange_payment_pending` 이면 「차액 결제 대기」, 그 밖은 「수거 확인」. 모르는 값은 그대로.
  - `ExchangeForm({ order, onClose, onDone }: { order: MyOrder; onClose: () => void; onDone: () => void })`, `export const NOT_YET = "더 비싼 옵션으로의 교환은 아직 받지 않습니다"`(3-H2b 가 지운다)

- [ ] **Step 1: 실패하는 시험**
  - `orderStatus.test`: `REFUND_KIND` 항목 넷, `exchangeLabel` 의 일곱 갈래(정확히).
  - `ExchangeForm.test`
    - 품목은 남은 수량이 있는 것만 고를 수 있다. 고르면 고를 조합을 읽는다.
    - 조합 줄은 「−2,000원」·「차액 없음」으로 보인다. 품절은 `disabled` 에 「품절」이다.
    - **I-2**: `unit_difference > 0` 이면 `disabled` 이고 옆에 `NOT_YET` 이 보인다.
    - 수량은 1~남은 수량이고 사유는 필수다. 빈 칸은 묻기 전에 칸 옆에 글자를 보인다(3-H1 `RefundForm` 꼴).
    - 확인 대화
      - 제목 「교환을 요청할까요?」
      - 설명: Δ < 0 이면 「차액 2,000원은 수거 뒤 환불합니다」, 0 이면 「차액이 없습니다」(Δ = 차액 × 수량).
    - 보낸 본문은 `{order_item_id, quantity, variant_id, reason}` 이고 금액 칸이 없다.
    - 성공하면 「교환을 요청했습니다. 수거를 확인한 뒤 교환품을 보냅니다」 뒤 `onDone`. 409·422 글자를 그대로 보인다.
  - `OrderDetail.test`
    - `delivered` 면 「교환 요청」 단추가 있고 폼이 열린다. 그 밖(`exchange_requested` 포함)이면 없다.
    - 「반품·교환 내역」 교환 행: `exchangeLabel` 글자, 「<옛 옵션> → <새 옵션>」, 「차액 −2,000원」·「차액 없음」. 반품 행은 3-H1 그대로다.
    - 송장 목록에서 `kind = exchange` 행은 앞에 「교환」이 붙는다.
    - **Minor 3**: 「취소·환불 내역」의 수량 0 품목 줄은 「<상품 옵션> 교환 차액 = 2,000원」이고 「× 0개」가 없다. 수량 ≥ 1 줄은 그대로다.
- [ ] **Step 2: Red 확인**
- [ ] **Step 3: 구현** — 모든 값은 글자로 그린다(`dangerouslySetInnerHTML` 없음). 고를 조합 GET 은 품목을 고른 뒤에만 부른다.
- [ ] **Step 4: Green** — `npx vitest run src/features/storefront src/shared/lib/orderStatus.test.ts` 와 `npm run typecheck`.
- [ ] **Step 5: 커밋** — `교환 5: 쇼핑몰 주문 상세에 교환 요청(고를 옵션·차액, 더 비싼 옵션은 아직 못 고름)과 반품·교환 내역, 교환 차액 환불 줄`

### Task 6: 관리 화면 — 교환 행 동작·교환 송장·도착 (스펙 5절 3-H2a 관리, P3H2-15(a 관리), Minor 3)

**Files:**
- Create: `src/front/src/features/admin/shop/ExchangeActions.tsx`(+`.test.tsx`)
- Modify: `src/front/src/features/admin/shop/OrderPage.tsx`(+`.test.tsx`)

**Interfaces:**
- Consumes
  - `AdminOrder.returns`·`shipments[].kind`, 처리기 셋
  - `exchangeLabel`·`REFUND_KIND`
  - `ConfirmButton`(`ask`·`description` 이 재인증 대화에도 남는다 — `confirm.tsx:53`)
- Produces: `ExchangeActions({ orderNo, ret, orderStatus, refundable, settled }: { orderNo: string; ret: Return; orderStatus: string; refundable: boolean; settled: Settled })`

- [ ] **Step 1: 실패하는 시험**
  - `ExchangeActions.test`
    - `requested`: 「수거 확인」(묻는 대화 뒤 본문 없이 보냄)과 「거부」(사유 칸, 본문 `{reason}`, 422 가 칸 옆에)가 있다.
    - `collected`·주문 `exchange_collected`: 「교환 완료」가 있다.
      - Δ = 0 이면 대화 설명 「곧바로 발송합니다」.
      - Δ < 0 이면 「2,000원(품목 몫까지)을 환불하고 발송합니다」이고, 403 reauth 면 같은 대화에 비밀번호 칸이 생기고 설명이 남는다. 성공하면 `refund.result` 문구(3-G `resultText`)가 보인다.
      - Δ > 0 이면 단추 대신 「차액 결제는 아직 받지 않습니다」.
    - Δ < 0 의 「교환 완료」는 `refundable` 이 아니면 없다.
  - `OrderPage.test`
    - 구역 이름은 「반품·교환」이다. 교환 행은 `exchangeLabel`·「옛 → 새」·차액을 보이고 동작은 `ExchangeActions`, 반품 행은 3-H1 그대로다.
    - `exchange_shipped`: 송장 폼이 `kind = exchange` 송장으로 미리 채워진다. 없으면 빈 칸에 단추 「교환 송장 넣기」, 있으면 「송장 고치기」다.
      - 보낸 본문 `from` 은 `exchange_shipped` 이고, 최초 송장 값이 채워지지 않는다.
      - 「배송 완료로」가 `{from: "exchange_shipped", to: "delivered"}` 를 보내고, 409 글자가 보인다.
    - `in_transit` 의 송장 폼은 교환 송장이 아닌 송장으로 채워진다(교환 송장이 앞에 있어도). 3-F 의 「송장 고치기 폼이 지금 값으로 채워짐」 시험은 그대로 Green 이다.
    - 환불 표
      - `kind = exchange` 행은 「거부」가 없다. 확인란을 고르면 「직접 돌려줌」이 있다.
      - 종류 이름은 「교환 차액 환불」이다.
      - **Minor 3**: 수량 0 품목 줄은 「<상품 옵션> 교환 차액 = n원」이다.
    - 단추 조건: `order.return` 이 없으면 교환 단추가 없고, `cms` 면 없다. 송장·도착은 `order.update` 다.
- [ ] **Step 2: Red 확인**
- [ ] **Step 3: 구현**
  - `ExchangeActions` 는 3-H1 `ReturnActions`(`OrderPage.tsx:343-415`) 꼴이다. 단추마다 `useSave` 하나이고, 응답마다 `settled` 다.
  - `ShipmentForm`
    - 미리 채움: `status === "exchange_shipped"` 면 `shipments.find(s => s.kind === "exchange")`, `in_transit` 이면 `find(s => s.kind !== "exchange")` 다(해석 8 — 기존 고정값에는 `kind` 가 없다).
    - 단추 글자는 「발송 처리」·「교환 송장 넣기」·「송장 고치기」 셋이다.
  - `actions === "exchange_shipped"` 면 `ShipmentForm` 과 「배송 완료로」를 그린다.
  - `RefundActions`
    - `reject` 조건의 `r.kind !== "return"` → `r.kind !== "return" && r.kind !== "exchange"`.
    - `directable` 의 `r.kind === "return"` → `(r.kind === "return" || r.kind === "exchange")`.
- [ ] **Step 4: Green** — `npx vitest run src/features/admin` 와 `npm run typecheck`.
- [ ] **Step 5: 커밋** — `교환 6: 관리 주문 상세의 반품·교환 구역(교환 수거 확인·거부·교환 완료 — 차액 환불은 재인증), 교환 송장·교환품 도착, 교환 차액 환불의 거부 숨김·직접 돌려줌`

---

## 마감(Task 7)

### Task 7: ▶ E2E spec(CI)·빌드 예산·문서·프런트 전체 (스펙 P3H2-15(a E2E), 5절 예산, 6.4, 최종 보고 항목)

**Files:**
- Create: `src/front/e2e/shop-exchanges.spec.ts`
- Modify
  - `docs/decisions.md`(「Phase 3-H2a 구현 결과」 절)
  - `docs/appendix-b.md`(P-512 「3-H2a — 차액 ≤ 0 만」, A-511 「A-505 에 흡수 — 교환 포함」 — 3-H1 줄 꼴)
  - 스펙 결과 줄(P3H2 의 (a) 마다 「결과(3-H2a)」), 개요 3-H 절 결과 줄

**Interfaces:**
- Consumes: 모든 Task, `e2e/stack.ts`, `shop-returns.spec.ts` 의 SQL 주문·승인 결제 꼴

- [ ] **Step 1: E2E `shop-exchanges.spec`(로컬 미실행)** — 결제 설정이 꺼진 스택이라 PG 왕복이 없다.
  - SQL 로 상품 하나에 조합 둘(옛 +2,000, 새 0)을 넣는다. `delivered` 주문(`delivered_at = now()`, 옛 조합 품목 1개)과 승인 결제(`tpay-FAKE-…`)를 넣는다. 더 비싼 셋째 조합(+5,000)도 하나 넣는다.
  - 손님 「교환 요청」
    - 셋째 조합이 `disabled` 이고 `NOT_YET` 글자가 보인다(I-2).
    - 새 조합 「−2,000원」 → 대화 「차액 2,000원은 수거 뒤 환불합니다」 → 「반품·교환 내역」 「접수」·주문 「교환접수」.
  - 관리자
    - 「수거 확인」 → 「교환 완료」(재인증) → `disabled` 문구와 환불 행 「접수」가 보이고, 「거부」 단추는 없다.
    - 「직접 돌려줌」(확인란·사유·재인증) → 교환 송장 → 「배송 완료로」.
  - 손님 화면: 「완료」·주문 「배송완료」·「교환 차액 환불 · 직접 송금으로 환불됨」·「… 교환 차액 = 2,000원」이 보인다.
  - 320px 에서 넘침이 없다.
  - **돌리지 않는다.** `npm run typecheck` 가 이 파일을 컴파일하는지만 본다.
- [ ] **Step 2: 빌드 예산** — `cd src/front && nice -n 19 npm run build`, 「larger than 500 kB」 0줄을 확인한다.
  - 기준선(시작 전 Step 3)과 견준 예산(추정 — 스펙 5절 + 이 계획): `storefront` +3, `shop` +5(3-H1 반품 구역이 +5.14 였다), `won` +0.2, `AdminGate`·`index` 0 kB.
  - `index`·`AdminGate`·`storefront` 가 넘으면 멈추고 주 세션에 보고한다.
  - `shop`·`won` 이 넘으면 멈추지 않는다. Task 보고와 결정 문서 「사용자 확인 항목」에 적는다(`shop` 은 3-H1 에서 이미 넘어 R-T6-1 로 사용자 확인 전이다).
- [ ] **Step 3: 프런트·셸 전체** — 셸 `for t in tests/*.test.sh; do bash "$t" || exit 1; done`, 프런트 `cd src/front && nice -n 19 npm test && npm run typecheck`. 백엔드는 Task 4 의 결과를 쓰고 다시 돌리지 않는다.
- [ ] **Step 4: 문서**
  - 결정 문서 절에는 둘만 적는다.
    - **사용자 확인 항목**: 스펙 「최종 보고 항목」 중 3-H2a 몫(RX-1·3·4·5·7·9·10, Ruling 1~4), 이 계획의 해석 2(도우미 공개)·6(실측 2 갈음)·7(404 먼저), 예산을 넘은 묶음, 구현 중 멈춰 보고한 판단.
    - **미실행**: E2E `shop-exchanges.spec`(로컬 — PR CI 에서 확인, push 는 사용자 승인 뒤), 실제 토스 취소 왕복, 메모리 측정.
  - 부록 B·스펙 결과 줄·개요 결과 줄.
- [ ] **Step 5: 커밋** — `교환 7: E2E shop-exchanges.spec(교환 요청 → 수거 확인 → 교환 완료 → 직접 돌려줌 → 교환 송장 → 도착, CI 에서 실행), 3-H2a 구현 결과(사용자 확인 항목·미실행)·부록 B·스펙 결과 줄`

---

## 변이 번호 표 (스펙 6.2 의 단계 a — 열둘)

| # | Task | 변이 | Red 시험 |
|---|---|---|---|
| V1 | 2 | 거부의 `stock + q` 를 지움 | `P3H2_3_거부하면_재고_더하기_q_…` |
| V2 | 2 | P-512 의 `stock − q` 를 지움 | `P3H2_3_요청하면_새_조합_재고_빼기_q_…`·`P3H2_4_P512_와_주문_생성이_…` |
| V3 | 2 | 같은 상품 검사 / 노출 검사를 지움 | `P3H2_2_다른_주문_품목_…`(둘 따로) |
| V4 | 2 | Δ 부호를 뒤집음 / 본문 `price_difference` 를 읽음 | `P3H2_2_Δ_손셈과_Δ_양수_422`·`P3H2_2_요청_뒤_옛_조합_…` |
| V5 | 3 | 완료의 상한 `min` 을 지움 | `P3H2_6_상한_…`(+`ledgerHolds`) |
| V6 | 3 | 차액 환불이 `refund_items` 를 만들지 않음 | `P3H2_6_장부_불변식`·도착 뒤 2,000(Task 4 뒤에도 Red) |
| V7 | 3 | Δ < 0 완료의 `covers(ORDER_REFUND)` 를 지움 | `P3H2_6_order_return_만이면_…` |
| V12 | 4 | A-506 교환 짝의 송장 검사를 지움 | `P3H2_10_송장_없이_A506_은_409_…` |
| V13 | 1 | `ReturnController.snapshot` 의 `kind` 술어를 지움 | `P3H2_12_반품_경로에_교환_id_는_404` |
| V15 | 2 | P-512 의 재교환 검사를 지움 | `P3H2_2_도착한_교환의_품목은_409_…` |
| V16 | 1 | `OrderParts` 의 `kind` 술어를 지움 | `P3H2_11_교환_칸_셋과_collected_교환_행의_refund_amount_는_null`(500) |
| V17 | 3 | complete 의 Δ > 0 409 를 지움 | `P3H2_5_SQL_로_만든_Δ_양수_교환의_완료는_409_…` |

- Task 별: 1 둘, 2 다섯, 3 넷, 4 하나, 5~7 없음(화면).

## 완료 기준 대조표 (스펙 6.1 의 (a))

| P3H2 | Task | P3H2 | Task |
|---|---|---|---|
| 1(a) | 1 | 6(a) | 3(도착 전)·4(도착 뒤) |
| 2(a) | 2 | 10 | 4 |
| 3 (③) | 2 | 11(a) | 1(반품 칸)·4(송장·환불 칸) |
| 4 | 2 | 12 | 1(반품 경로)·2(교환 경로) |
| 5(a) | 3 | 14(a) | 2(P-512·collect·reject)·3(complete) |
| | | 15(a) | 5·6·7 |

## 묶음 경계와 PR 경계

- PR 은 하나다(3-H2a, V29). 커밋 일곱 + 보정.
- 백엔드 Task 1~4 는 차례가 있다. 2 는 1 의 V29·도우미를, 3 은 2 의 교환 행을, 4 는 3 의 완료(`exchange_shipped`)를 쓴다.
- 프런트 Task 5·6 은 Task 4 의 `schema.d.ts` 위에서 한다. 6 은 5 의 `exchangeLabel` 을 쓴다.
- Task 2 가 가장 크다(처리기 넷·시험 서른 안팎). 3-H1 Task 2 와 비슷한 크기라 쪼개지 않는다. 쪼개야 하면 collect·reject 를 떼고, 그 시험은 `exchangeRow` 로 교환 행을 만든다(재고 예약 시험은 P-512 와 함께 남는다).

## 자체 검토

1. **스펙 덮기**
   - PX-2~8·21·22 → Task 2, PX-9·10·23 → Task 3, PX-14~16 → Task 4, PX-24 → Task 1, PX-6·17 → Task 1, PX-18(잠금) → Task 2·3 의 경쟁 시험.
   - 2.8 의 1·2 → P3H2-4, 3 → P3H2-3, 4 → P3H2-5, 8·9 → P3H2-2, 10 → P3H2-12, 11 → P3H2-6, 12 → PX-23 시험, 14 → 3-G `busy` 그대로(Task 3 Green 범위), 16 → V17. 5~7·13·15 는 3-H2b 다.
   - I-1 → Task 3, I-2 → Task 5·7, Minor 3 → Task 5·6, Minor 4 → Task 2(GET 을 남김).
2. **이름 대조**
   - 새 레코드 넷이 `openapi.json` 과 겹치지 않는다(확인).
   - 아래 이름이 Task 사이에 같은 글자다: `RefundFixture.exchangeRow`·`variant`·`ledgerHolds`, `ExchangeController.NOT_YET`, `Refunds.NO_REJECT_EXCHANGE`, `ReturnView.kind`·`newOptionLabel`·`priceDifference`, `ShipmentInfo.kind`, `exchangeLabel`, `ExchangeForm`·`ExchangeActions`.
3. **바뀌는 기존 시험**: 해석 1 표뿐이다(grep 으로 `exchange`·`"28"` 을 찾음). 표 밖이 깨지면 멈춘다.
4. **Review Focus**: 다섯 모두 소유 Task 의 시험 이름이 있다.
5. **스펙과 달라진 곳**(보고 대상)
   - 해석 2: 도우미 다섯 공개.
   - 해석 6: 실측 2 를 시험 + 대조로 갈음.
   - 해석 7: complete 의 404 가 403 보다 먼저.
