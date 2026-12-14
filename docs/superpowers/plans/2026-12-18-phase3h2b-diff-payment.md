# Phase 3-H2b 교환 차액 결제(P-514·V30) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 차액이 양수인 교환을 받는다.
- 손님은 P-514 로 차액을 카드로 낸다. 승인되면 주문이 「교환발송」으로 간다.
- 결과를 모르는 차액 결제는 손님·관리 「다시 확인」이 닫는다.
- 안 내는 손님은 관리자가 「차액 직접 받음」으로 닫는다.
- 미납 일수·A-508 대사·「앱이 환불하지 않습니다」 문구를 보인다.

**Architecture:**
- 마이그레이션은 `V30__exchange_payments.sql` 하나다(스펙 4.2 SQL 그대로). **새 의존성 없음.**
- 새 백엔드 코드는 `commerce.payment.ExchangePayController` 하나다(package-private). 처리기 넷: P-514 준비·승인, 관리 다시 확인·직접 받음.
  - 판정은 `PaymentController.afterConfirm`·`afterLookup` 을 그대로 부른다. 주문번호 자리에 교환 id 글자를 넘긴다.
- 고치는 기존 코드
  - `ExchangeController`: 차액 > 0 막음 둘을 지운다(P-512 422, complete 409 → `exchange_payment_pending`).
  - `WebhookController`: UUID 꼴 `orderId` 는 기록 없이 200(한 줄).
  - `ReconcileController`: 차액 결제 행은 반품 id 로 견준다(I-3).
  - `OrderParts`·`OrdersController`·`AdminOrdersController`: `diff_payment`·`unpaid_days`.
  - `PolicyController`: `order.exchange_unpaid_days`.
- 프런트
  - pay: `src/pay/main.ts` 교환 갈래
  - storefront: `PaymentResult` 교환 갈래·`/exchange/*` 경로, `OrderDetail` 「차액 결제하기」·I-5, `ExchangeForm` 막음 지움
  - shop: `ExchangeActions`(차액 > 0 완료·미납·다시 확인·직접 받음), `OrderPage` I-5, `PolicyPage` 칸

**Tech Stack:** 3-H2a 와 같고 판을 바꾸지 않는다.

**Spec:** `docs/superpowers/specs/2026-12-17-phase3h2-exchange-design.md`
- 3-H2b 몫: 0.1, PX-11~13·18~20, 2.4, 2.8 #5~7·13·15, 3절의 3-H2b 줄, 4.2, 5절 3-H2b, 6절의 (b)·변이 단계 b, 6.3(b), 8절 1(V30 몫)·3, 9.1-5, 11절 I-3~5·Minor 5.
- 3-H2a 계획 `docs/superpowers/plans/2026-12-17-phase3h2a-exchange.md` 의 「3-H2a 에서 정한 것」(이름·문구·SQL)은 그대로 쓴다.
- Task 에이전트는 실행 세션이 준 지침 파일과 ledger 를 먼저 읽는다.

**메모리 측정은 Phase 3 끝에 한 번 한다.** 이 계획에 측정 Task 는 없다.

## Global Constraints

**이어받는 것**: 3-H2a 계획 Global Constraints 를 그대로 따른다.
- `rm` 금지. 변이는 `git add` → 변이 → Red → `git restore <파일>` → `git diff --exit-code` 0.
- E2E 는 로컬에서 돌리지 않는다(`npm run typecheck` 로 컴파일만). 실행은 PR CI(push 는 사용자 승인 뒤).
- 명령: 백엔드 `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test -Dtest='<클래스,…>'`, 프런트 `cd src/front && nice -n 19 npx vitest run <경로>`·`npm run typecheck`·`npm run gen:api`.
- 「스펙 해석 1」 표 밖의 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.
- 돈을 쓰는 통합 시험은 끝마다 `RefundFixture.ledgerHolds(f, orderId)` 를 부른다.
- 커밋 전 `bash scripts/check-public.sh <바뀐 파일>` exit 0, push 하지 않는다. Task 보고는 10줄 이내다.

바뀌거나 더한 것은 아래와 같다.
- **백엔드 전체 시험은 Task 4 끝에 한 번.** RX-3 자리에 Task 가 들어오면 그 Task 끝으로 옮긴다.
- 커밋 메시지는 Task 마다 적힌 `차액 N: …` 이고, 끝에 빈 줄과 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>` 을 붙인다.
- 변이는 「변이 번호 표」(스펙 6.2 의 단계 b)에만 건다.
- **결정 문서 「Phase 3-H2b 구현 결과」 절은 「사용자 확인 항목」과 「미실행」 둘만** 적는다. 실측은 스펙 8절의 결과 줄, 변이·묶음 크기는 Task 보고에 적는다.
- 사용자 확인 전 항목(스펙 RX-2·6·8, 토스 `orderId` 재사용 미확인 PX-13)에 닿는 새 판단이 생기면 멈춰 보고한다. **RX-3 은 답 대기다** — 반품 환불 셈(`Refunds.amount`·`L`)을 건드리지 않는다.

### 3-H2b 에서 정한 것

**경로**(응답 코드 집합은 스펙 3절 + 해석 6, OpenAPI 애너테이션에 그대로)

| 경로 | 처리기 | 권한 |
|---|---|---|
| `GET /api/shop/orders/{orderNo}/exchanges/{returnId}/payment` | `ExchangePayController.start` | `@PublicApi` + 소유권 술어(잠그지 않는다) |
| `POST /api/shop/exchange-payments/confirm` | `confirm` | `@PublicApi` + 소유권 술어 |
| `POST /api/admin/shop/orders/{orderNo}/exchanges/{returnId}/payment/recheck` | `recheck` | `ORDER_RETURN` |
| `POST …/exchanges/{returnId}/paid-directly` | `paidDirectly` | `ORDER_RETURN`. 첫머리 `actor.covers(Set.of(ORDER_REFUND))`(아니면 403) → `reauth.require` → `Refunds.closing` |

**타입**(새 이름 넷은 `openapi.json` 에 없다 — 확인)
- `ExchangePayController`
  - `ExchangePaymentStart(UUID orderId, String orderName, long amount, String clientKey, String successUrl, String failUrl)` — `orderId` = 교환 id
  - `ExchangeConfirmInput(String returnId, @Schema(nullable = true) String paymentKey, @Schema(nullable = true) String amount)` — `toString` 은 `ConfirmInput` 꼴(키 앞 네 글자). 칸 검사는 `PaymentController.confirm` 첫머리와 같다(`PAYMENT_KEY`·`AMOUNT`, 함께 있거나 함께 없다). `returnId` 가 null 이거나 `Refunds.KEY` 꼴이 아니면 404 `NOT_FOUND` 다(3-D `orderNo` 꼴 — 400 이 아니다). 응답 코드 목록은 `PaymentController.confirm` 과 같은 집합(400 본문 꼴·403 CSRF 포함)이다.
  - `ExchangeConfirmResult(String orderNo, String status, long amount)` — `status` 는 늘 `approved`(해석 5)
  - 다시 확인 응답은 `ReconcileController.ResolveResult`(`paid`·`failed`), 직접 받음 본문은 `RefundController.RejectInput` 을 재사용한다.
- `OrderParts`(Task 4): `public record DiffPayment(String status, long amount)`. `ReturnView` 끝에 `@Schema(nullable = true) DiffPayment diffPayment`, `@Schema(nullable = true) Integer unpaidDays`.
- 시험 도우미(`RefundFixture`, `public static` — Task 1)
  - `record DiffPending(Placed placed, UUID returnId, UUID variantId)`
  - `DiffPending diffPending(AuthFixture f, UUID userId, long priceDifference)`
    - `placed(delivered, userId, 카드, 배송비 0, Line(10000, 1, 0))` → `variant(item, priceDifference, 10)` → `exchangeRow(collected, item, 1, variant, priceDifference)` 를 차례로 부른다.
    - 마지막에 `UPDATE orders SET status = 'exchange_payment_pending', updated_at = now()` 한다.
  - `UUID diffPayment(AuthFixture f, UUID returnId, String status, long amount)` — 그 교환의 주문에 `exchange_diff` 결제 한 행을 넣는다. 키는 `tpay-FAKE-diff<seq>` 이고, `approved` 면 `approved_at = now()` 이다.

**재사용**(새로 만들지 않는다 — 모두 package-private, 같은 패키지)
- `PaymentController`: `afterConfirm`·`afterLookup`·`Verdict`·`Kind`·`FINISH`·`mask`·`orderName`·`me`·`grant`·`ORDER_NO`·`PAYMENT_KEY`·`AMOUNT`, 문구 `BUSY`·`OTHER`·`NO_PAYMENT`·`USED_KEY`·`MISMATCH`·`DECLINED`·`UNKNOWN`·`BAD_KEY`·`RECORD`·`NOT_FOUND`
- `ReturnController.lock`·`move`·`id8`, `ExchangeController.CHANGED`, `Refunds.KEY`(UUID 꼴)·`closing`, `ReconcileController.NOTHING`·`LOOKUP_FAILED`·`ResolveResult`
- `PaymentController.record`·`claim`·`RAW_ONLY` 는 private 이다. 트랜잭션 2·3 은 `ExchangePayController` 에 제 것으로 둔다(꼴은 그대로).

**고정 문구**(스펙 글자, 없으면 해석)

| 곳 | 글자 |
|---|---|
| 준비·승인, 상태가 차액결제대기·`collected`·Δ > 0 이 아님 409 | `NOTHING_TO_PAY` 「결제할 차액이 없습니다」 |
| 준비 409(살아 있는 `pending` 차액 결제) | `PaymentController.BUSY` |
| 직접 받음 403 | `NO_DIRECT` 「차액 확인 권한이 없습니다」 |
| 직접 받음 409 | 주문 상태 다름 `ExchangeController.CHANGED`, `pending`·`approved` 차액 결제 있음 `CHECK_FIRST` 「차액 결제 결과를 먼저 확인하세요」 |
| 다시 확인 | `pending` 없음·다른 길이 먼저 닫음 409 `ReconcileController.NOTHING`, 정하지 못함 502 `LOOKUP_FAILED`, 설정 꺼짐 503 `PaymentSettings.OFF` |
| `order_name` | `PaymentController.orderName(<품목 product_name> + " 교환 차액", 1)` |
| 작업 로그 `order.return`(대상 주문번호) | 「교환 완료 Δ 2000 → exchange_payment_pending · <교환 id 8>」, 「차액 결제 다시 확인 → paid · <교환 id 8>」(`failed` 도), 「차액 직접 받음 2000 · <사유> · <교환 id 8>」 |
| A-512 422 `errors.order_exchange_unpaid_days` | 「1 이상 365 이하의 정수」 |

**SQL 글자**(뜻이 갈리는 곳만)
- 승인 잠금: `SELECT o.id, o.status, o.order_no, t.price_difference FROM orders o JOIN returns t ON t.order_id = o.id WHERE t.id = ? AND t.kind = 'exchange' AND (o.user_id = ? OR (o.user_id IS NULL AND o.id = ANY(?::uuid[]))) FOR NO KEY UPDATE OF o`. 없으면 404 이다.
- 살아 있는 차액 결제: `… FROM payments WHERE return_id = ? AND kind = 'exchange_diff' AND status = 'pending'`
- 선점: `INSERT INTO payments (order_id, kind, status, pg, payment_key, amount, return_id) SELECT t.order_id, 'exchange_diff', 'pending', 'toss', ?, t.price_difference, t.id FROM returns t WHERE t.id = ? ON CONFLICT (return_id) WHERE kind = 'exchange_diff' AND status <> 'failed' DO NOTHING RETURNING id`. 금액은 교환 행에서 옮긴다.
- 웹훅 입구(`WebhookController` 191행 앞): `e.orderNo() != null` 이고 `Refunds.KEY` 꼴이면 `log.debug` 뒤 `ResponseEntity.ok().build()` 다. 행을 쓰지 않는다.
- 준비의 상품 이름은 **교환한 품목의 것**이다(`return_items` → `order_items.product_name`). `PaymentController.PREPARE` 의 첫 품목 부질의를 옮기지 않는다.

## 스펙 해석(스펙이 침묵하거나 코드와 갈리는 곳)

1. **바뀌는 기존 시험**(스펙 6.3(b) + grep). 단언 완화가 아니라 V30·차액 > 0 열기가 바꾼 것이다.

   | 시험 | Task | 까닭 |
   |---|---|---|
   | `MigrationTest` 판 목록 77행·마지막 판 `"29"` → `"30"`(274·1315·1474·1585·1668행) | 1 | V30 |
   | 〃 「V24_…」 `payments` 칸 목록(1031-1033) + `payments.return_id`. 1077행 `return_id` 없는 `exchange_diff` 는 지나던 것이 23514 `payments_return_pair_check` 로 | 1 | 4.2 |
   | `admin/SystemApiTest` 61행 `"30"` | 1 | V30 |
   | `ReconcileApiTest.P3E_8_끝난_결제_교환차액_409_…`(801행): `row(…, "exchange_diff", …)` 는 `return_id` 가 없어 넣지 못한다. 대신 `diffPending` + `diffPayment(pending)` 행에 resolve → 409 `NOTHING`(단언 그대로). **408행 「교환차액은 반영 밖」은 정적 `diff`·`resolvable` 만 불러 그대로 Green 이다** — 3-H2a 계획 해석 1 의 「408 깨짐」은 틀렸다 | 1 | 4.2 |
   | `ExchangeRequestApiTest.P3H2_2_Δ_손셈과_Δ_양수_422` → `…_Δ_양수_201`(P3H2-2(b)) | 1 | 0.1 |
   | 〃 `P3H2_3_실패한_요청과_수거한_교환_거부_409_뒤_재고_그대로`(654행): 「실패한 요청」 Δ > 0 422 를 `dear` 수량 3(남은 2) → 422 `errors.quantity` 로. 재고 단언 그대로 | 1 | 0.1 |
   | `ExchangeCompleteApiTest.P3H2_5_SQL_로_만든_Δ_양수_교환의_완료는_409_…` → P3H2-5(b) 시험으로 바꿈. **변이 V17 은 사라진다** | 1 | 0.1·I-1 |
   | `OpenApiFileTest` 경로 목록(71행) + 넷, `ReturnView` 칸 + 둘 | 2·3·4 | 3절 |
   | `RefundFixture.ledgerHolds` 여덟째 질의(4.2 의 3-H2b 불변식) | 2 | 4.2 |
   | `ReauthTargetsTest` `TARGETS` +1(paid-directly), `NOT_TARGETS` +1(recheck), `case` 둘(`diffPending`) | 3 | 6.3(b) |
   | `OrdersApiTest.RETURN_VIEW`·`AdminOrdersApiTest` 칸 집합 + 둘, `PolicyApiTest` 73행 칸 목록 + `order_exchange_unpaid_days` | 4 | 3절 |
   | `ExchangeForm.test` 「조합_줄은_차액_글자이고_품절과_더_비싼_옵션I2_는_고를_수_없다」 → 「…_품절만_고를_수_없다」(`NOT_YET` import 지움) | 5 | 0.1 |
   | `ExchangeActions.test` 「…_양수_차액은_단추_대신_글자」 → 양수 차액은 「교환 완료」 단추(해석 8) | 6 | 5절 3-H2b |
   | `PolicyPage.test` 칸 여섯 → 일곱 | 6 | 6.3(b) |
   | E2E `shop-exchanges.spec` 15·75행(`NOT_YET`, 「검정 +3,000원」 `disabled`) → 「검정 +3,000원」 enabled, `NOT_YET` 단언 지움 | 7 | 0.1 |

   - `WebhookApiTest.P3E_3_2_…`(`order-FAKE-1`)는 그대로 Green 이다. UUID 꼴이 아니기 때문이다.
2. **`unpaid_days` 는 공용 `ReturnView` 칸이고, P-502 에서는 늘 null 이다.**
   - `OrderParts.returns(JdbcClient jdbc, UUID orderId, Integer unpaidAfterDays)` 로 바꾼다. `OrdersController` 는 `null` 을, `AdminOrdersController` 는 `PolicyController.exchangeUnpaidDays(jdbc)` 를 넘긴다.
   - 버린 안은 `AdminReturnView` 따로 두기다(`RefundView` 선례). 열다섯 칸을 두 벌로 두게 된다.
   - 스펙은 「A-505 +」라 P-502 스키마에 칸이 하나 는다. 「스펙과 달라진 곳」으로 보고한다.
3. **미납 식**(P3H2-7 값 「14일+1분 → 14」·「설정 3, 4일 전 → 4」에 맞춘다): `CASE WHEN t.kind = 'exchange' AND t.status = 'collected' AND o.status = 'exchange_payment_pending' AND o.updated_at + make_interval(days => ?) < clock_timestamp() THEN floor(extract(epoch FROM clock_timestamp() - o.updated_at) / 86400)::int END`
   - 뜻은 「`updated_at` 부터 지난 날수(내림)」이고, 기한을 넘긴 날수가 아니다.
   - 인자가 null 이면 결과도 null 이다.
4. **`diff_payment` 고르기**: `LEFT JOIN LATERAL (SELECT p.status, p.amount FROM payments p WHERE p.return_id = t.id AND p.kind = 'exchange_diff' ORDER BY (p.status <> 'failed') DESC, p.created_at DESC, p.id DESC LIMIT 1) d ON true`
   - 살아 있는 결제를 먼저 고르고, 없으면 가장 최근 `failed`, 그것도 없으면 null 이다.
   - 「차액 결제하기」는 `diff_payment` 가 null 이거나 `failed` 일 때 보인다.
5. **P-514 200 의 `status` 는 결제 상태 `approved` 다**(주문 상태가 아니다). 같은 요청을 다시 보낼 때 주문이 이미 발송·도착일 수 있기 때문이다. 판정 → 상태·응답은 다음과 같다.
   - `PAID` → `approved`·200.
   - `FAILED`·`BAD_KEY` → `failed`. 응답은 422 `DECLINED`·503 `BAD_KEY`.
   - `WAITING`·`MISMATCH`·`UNKNOWN` → `pending`·502 `UNKNOWN`(PX-12 — 입금 대기도 결과 불명).
   - 23505 `payments_pg_key_key` → 409 `USED_KEY`.
6. **다시 확인**
   - 설정이 꺼져 있으면 503 이다(`resolve` 꼴 — 스펙 3절 목록 밖, 보고).
   - 쓰는 판정은 `PAID`(`approved` + 전이)와 `FAILED`(그리고 「없음」 + 40분 초과)뿐이다. 그 밖은 쓰지 않고 502 다.
   - 비교-교환이 0행이면 409 `NOTHING` 이다.
7. **손님 「차액 결제 다시 확인」 링크**(스펙 5절 침묵): `diff_payment.status = pending` 이면 「차액 결제하기」 대신 `/exchange/success?return=<교환 id>` 링크를 둔다. 키 없는 확인이 PX-12 의 손님 다시 확인이다. 주문 상세에서도 닿게 한다.
8. **문구**(스펙 침묵 — 보고)
   - 손님 교환 폼의 Δ > 0 대화 설명은 「차액 2,000원은 수거 뒤 결제합니다」다. 성공 문구는 그대로다.
   - 관리 다시 확인 알림: `paid` 「차액 결제가 확인되었습니다」, `failed` 「차액 결제를 실패로 닫았습니다」.
   - 관리 직접 받음 성공: 「차액을 직접 받은 것으로 적었습니다」.
   - 결제 결과 화면: 「차액 결제를 마쳤습니다」·「주문 상세로」·「주문 내역으로」.
   - A-512 칸 이름: 「차액 미납 표시(차액결제대기 후 일)」.
9. **`/exchange/success`·`/exchange/fail` 은 새 SPA 경로다.** 화면은 `paySuccess`·`payFail` 그대로이고, `PaymentResult`·`PaymentFail` 이 `useLocation().pathname.startsWith("/exchange/")` 로 갈린다. 실패 경로에는 `orderId` 가 없을 수 있어 꼴로 가를 수 없다. `storefront/index.tsx` 화면 표는 그대로다.

## Review Focus

1. **승인 뒤 주문이 발송·도착으로 가도 같은 승인 요청은 200 이다**(새로고침·응답 유실). `approved` 차액 결제 확인이 주문 상태 검사보다 먼저다. 시험: Task 2 `P3H2_8_승인_뒤_주문이_발송_도착으로_가도_같은_요청은_200_PG_늘지_않음`.
2. **결과 불명 동안 손님은 막다른 화면이 아니다.** 준비 GET 은 409 `BUSY` 이고, 주문 상세는 「차액 결제하기」 대신 「차액 결제 다시 확인」이다. 시험: Task 2 `P3H2_8_준비는_pending_차액_결제가_있으면_409`, Task 5 `OrderDetail.test` 「pending_이면_차액_결제하기_대신_다시_확인_링크」.
3. **실패한 차액 결제 뒤 다시 낼 수 있다** — `diff_payment` 가 `failed` 를 보이고 「차액 결제하기」가 다시 보인다. 시험: Task 4 `P3H2_11_diff_payment_는_살아_있는_결제_먼저_없으면_가장_최근_failed_없으면_null`, Task 5 `OrderDetail.test` 「failed_면_차액_결제하기가_다시_보인다」.
4. **비회원 차액 결제는 grant 로만 된다.** grant 가 없으면 준비·승인 모두 한 몸 404 이고 세션이 생기지 않는다. 시험: Task 2 `P3H2_8_비회원_grant_는_200_없으면_준비_승인_모두_404`.
5. **승인된 차액 결제가 있는 주문의 반품 환불은 주문결제에서만 나간다**(PX-11·RX-2). 차액 결제의 `refunded_amount` 는 0 이다. 시험: Task 3 `P3H2_RX2_차액_결제_승인_뒤_반품_정산은_주문결제에서만`.

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리** — `git status` 가 깨끗하고 브랜치가 3-H2b feature 브랜치다(3-H2a 가 머지된 main 위, 이 계획 커밋 위). rebase·reset 하지 않는다.
- [ ] **Step 2: 번호·의존성** — `ls src/back/src/main/resources/db/migration | sort -V | tail -1` 이 `V29__exchanges.sql` 이다. `git diff main -- src/back/pom.xml src/front/package.json` 이 비어 있다.
- [ ] **Step 3: 기준값** — 다시 재지 않는다.
  - 결정 문서 「Phase 3-H2a 구현 결과」 R-T7-1 값: `storefront` 46.42·`won` 1.49·`shop` 75.85 kB.
  - `index`·`AdminGate` 는 3-H1 값 318.81·100.57 kB.
  - `pay` 1.49 kB(3-H1 묶음 표).

---

## 백엔드(Task 1~4)

### Task 1: V30·실측·차액 > 0 열기(백엔드)·웹훅 한 줄·시험 도우미 (스펙 0.1, 4.2, 8절 1·3, P3H2-1(b)·2(b)·5(b)·14(b 웹훅))

**Files:**
- Create: `src/back/src/main/resources/db/migration/V30__exchange_payments.sql`
- Modify
  - `commerce/payment/ExchangeController.java`(P-512 의 `diff > 0` 422·`NOT_YET`, complete 의 `NOT_YET_COMPLETE` 409, `@ApiResponse` 설명 둘)
  - `commerce/payment/WebhookController.java`(191행 앞 한 줄)
  - 시험: `MigrationTest`, `admin/SystemApiTest`, `ReconcileApiTest`(801행), `ExchangeRequestApiTest`, `ExchangeCompleteApiTest`, `WebhookApiTest`, `RefundFixture`(도우미 둘)
  - `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: V29, `RefundFixture.placed`·`variant`·`exchangeRow`
- Produces: V30, `RefundFixture.DiffPending`·`diffPending`·`diffPayment`. complete 의 Δ > 0 은 200 `{order_status: "exchange_payment_pending", refund: null}` 이다.

- [ ] **Step 1: 실패하는 시험**
  - `MigrationTest.V30_차액_결제_짝_CHECK_살아_있는_하나_트리거`: P3H2-1(b) 목록 그대로다.
    - 23514 `payments_return_pair_check`: `exchange_diff` 인데 `return_id` 없음, `order` 인데 있음.
    - 23505 `payments_exchange_live_key`: 같은 교환의 살아 있는 둘. `failed` 하나 + 새 하나는 지난다.
    - P0001: `return_id` SET.
  - `MigrationTest.V30_선점_ON_CONFLICT_는_부분_색인을_고른다`(실측 3): 「SQL 글자」의 선점 문장을 그대로 쓴다.
    - 첫 번은 1행이고, 두 번째는 0행이다(42P10 이 아니다).
    - 첫 행을 `failed` 로 바꾼 뒤에는 다시 1행이다.
  - `MigrationTest.V30_행이_있는_표에_V30_는_다시_쓰지_않는다`(실측 1 의 V30 몫, `target("29")` 꼴)
    - 주문결제 `approved`·`pending` 행을 넣고 `pg_relation_filenode('payments')` 를 읽는다.
    - 끝까지 올린 뒤 filenode 가 같고, 행이 그대로이며 `return_id` 가 NULL 이다.
  - `ExchangeRequestApiTest.P3H2_2_Δ_손셈과_Δ_양수_201`: 옛 +0·새 +2,000·q 2 → 201 `price_difference` 4,000, 새 조합 재고 −2. 음수·0 손셈 단언은 그대로다.
  - `ExchangeCompleteApiTest.P3H2_5_Δ_양수는_exchange_payment_pending_PG_0_환불_행_0`
    - 준비: P-512 API 로 +2,000 → collect → complete. 관리자는 `order.return` 만 가졌고 재인증하지 않았다.
    - 응답은 200 이고 `order_status` `exchange_payment_pending`, `refund` null 이다.
    - `CONFIRMS`·`CANCELS` 0, 환불 행 0, 교환 행 `collected`.
    - 로그는 「고정 문구」 글자다. 끝에 `ledgerHolds`.
  - `WebhookApiTest.P3H2_14_서명이_맞은_웹훅의_orderId_가_UUID_꼴이면_200_webhook_events_0행`
  - 해석 1 표의 Task 1 행을 고친다.
- [ ] **Step 2: Red 확인** — 새 시험이 V30 없음·422·409·400 으로 실패하는지 본다.
- [ ] **Step 3: 구현**
  - V30 은 스펙 4.2 글자 그대로다.
  - P-512: `if (diff > 0)` 블록과 `NOT_YET` 을 지운다. `|Δ| > MAX` 422 는 그대로다.
  - complete
    - `NOT_YET_COMPLETE` 를 지운다.
    - `OrderStatus to = x.priceDifference() > 0 ? EXCHANGE_PAYMENT_PENDING : EXCHANGE_SHIPPED` 로 둔다.
    - `move`·로그·응답의 `"exchange_shipped"` 세 곳을 `to` 로 바꾼다.
    - 권한 갈래(Δ < 0 만 `ORDER_REFUND` + 재인증)는 그대로다.
  - 웹훅 한 줄, 도우미 둘(「타입」 절).
- [ ] **Step 4: Green** — `-Dtest='MigrationTest,SystemApiTest,ReconcileApiTest,ExchangeRequestApiTest,ExchangeCompleteApiTest,WebhookApiTest,ReauthTargetsTest,OpenApiFileTest'` 를 돌리고 `npm run gen:api` 한다.
- [ ] **Step 5: 스펙 8절 결과 줄** — 1 에 「결과(3-H2b): 영구 시험 …, filenode 그대로」, 3 에 「결과(3-H2b): 영구 시험 …」.
- [ ] **Step 6: 커밋** — `차액 1: V30 차액 결제 칸(교환당 살아 있는 하나)·실측, 더 비싼 옵션으로의 교환 요청·교환 완료(차액결제대기로)를 받음, UUID 꼴 웹훅은 기록 없이 200, 시험 도우미`

### Task 2: P-514 준비·승인 (스펙 PX-12·13, 2.4 준비·승인, 2.8 #5·7·8, P3H2-8·14(b 승인), V8~V10·V14, Review Focus 1·2·4)

**Files:**
- Create
  - `src/back/src/main/java/dev/ondolithj/commerce/payment/ExchangePayController.java`(`start`·`confirm`)
  - `src/back/src/test/java/dev/ondolithj/commerce/payment/ExchangePayApiTest.java`
- Modify: `RefundFixture.ledgerHolds`(여덟째 질의), `OpenApiFileTest`, `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 1 의 `diffPending`·`diffPayment`, 「재사용」 절, `FakeGateway.CONFIRM_ARGS`·`onConfirm`·`onLookup`·`hold`
- Produces: `ExchangePayController`(생성자 `JdbcClient, JsonMapper, TransactionTemplate, PaymentSettings, MailLinks, RateLimitProperties, OperationLog, Reauth`), `ExchangePaymentStart`·`ExchangeConfirmInput`·`ExchangeConfirmResult`, `NOTHING_TO_PAY`, 필드 `final RateLimiter limiter`

**돈을 쓴다** — 시험마다 끝에 `ledgerHolds` 를 부른다.

- [ ] **Step 1: `ledgerHolds` 여덟째 질의** — `approved` `exchange_diff` 결제가 있는 교환의 주문이 `exchange_payment_pending` 인 행은 0이다. 넓힌 뒤 `ExchangeCompleteApiTest,ReturnSettleApiTest` 가 그대로 Green 인지 본다.
- [ ] **Step 2: 실패하는 시험 — `ExchangePayApiTest`**(대부분 `diffPending(+2000)`. API 로 만드는 것은 표시한 것만)
  - 준비
    - `P3H2_8_준비는_설정_꺼짐_503_상태_다름_409_응답_order_id_는_교환_id_amount_는_Δ`
      - `client_key` 는 `FakeGateway.CLIENT_KEY` 다.
      - `success_url`·`fail_url` 경로는 `/exchange/success`·`/exchange/fail` 이다.
      - `order_name` 은 「시험 상품 교환 차액」이다.
    - `P3H2_8_준비의_order_name_은_교환한_품목의_이름`: 품목 둘인 주문에서 둘째 품목을 교환하고(SQL 로 그 품목 `product_name` 을 「둘째 상품」으로), `order_name` 은 「둘째 상품 교환 차액」이다.
    - `P3H2_8_준비는_pending_차액_결제가_있으면_409`(Review Focus 2) — 글자는 `BUSY` 다.
  - 승인
    - `P3H2_8_승인_Done_이면_결제_approved_주문_exchange_shipped_가짜가_받은_orderId_는_교환_id_멱등키는_결제_행_id`
      - `CONFIRM_ARGS.getFirst()` 는 `(키, 교환 id 글자, 2000L, 결제 행 id 글자)` 다.
      - 응답은 `{order_no, status: approved, amount: 2000}` 이다.
    - `P3H2_8_금액이_다르면_422_PG_0_결제_행_없음`(V8)
    - `P3H2_8_거절은_failed_새_키_승인_200`
    - `P3H2_8_실패로_닫힌_키를_다시_보내면_409_USED_KEY`
    - `P3H2_8_불명은_pending_502_키_없는_확인은_조회로_승인`(V9 — `failed` 로 내리면 새 키가 선점되어 Red 다)
    - `P3H2_8_입금_대기는_pending_502`(V10)
    - `P3H2_8_pending_중_다른_키는_409_선점은_하나`(V14, 2.8 #5): `FakeGateway.hold` 로 첫 승인을 PG 호출 안에 세운 동안 다른 키 → 409 `OTHER` 이고, `exchange_diff` 행은 하나다.
    - `P3H2_8_승인_뒤_주문이_발송_도착으로_가도_같은_요청은_200_PG_늘지_않음`(Review Focus 1): 승인 뒤 SQL 로 주문을 `delivered` 로 옮긴다.
    - `P3H2_8_키_없는_확인은_pending_없으면_409_NO_PAYMENT`
    - `P3H2_8_남의_교환_다른_주문의_교환_반품_id_는_404`(2.8 #10)
    - `P3H2_8_비회원_grant_는_200_없으면_준비_승인_모두_404`(Review Focus 4): 세션 쿠키가 생기지 않는다.
    - `P3H2_8_같은_교환의_여섯째_승인은_429_Retry_After`
      - 기본 한도는 5다. 키 없는 확인 다섯(409) 뒤 여섯째가 429 다.
      - 분 창이 바뀌면 한 번 다시 돈다(`PaymentApiTest.P3D_18` 꼴).
    - `P3H2_8_P514_API_로_만든_차액결제대기도_승인된다`: P-512(+2000) → collect → complete → 준비 → 승인 → `exchange_shipped`.
  - `P3H2_14_P514_승인은_CSRF_없으면_403_상태_그대로`
- [ ] **Step 3: Red 확인**
- [ ] **Step 4: 구현**
  - `start`·`confirm` 은 스펙 2.4 차례 그대로이고, 꼴은 `PaymentController.start`·`confirm`·`claim`·`record`·`failed` 다. 다른 곳만 적는다.
    - 준비는 한 질의(잠그지 않음, 소유권 술어)이고 10분 창이 없다. 이름은 「SQL 글자」의 교환 품목 이름이다.
    - 트랜잭션 1 의 잠금·선점은 「SQL 글자」다. 한도 키는 `"pay|" + 교환 id` 다. 선점이 0행이면 살아 있는 결제를 다시 읽어 같은 판정을 한다.
    - **`approved` 차액 결제 확인이 주문 상태 검사보다 먼저다** — 트랜잭션 1·2 모두(Review Focus 1). 트랜잭션 2 는 `accepted(now)` 대신 이 확인을 쓴다.
    - PG 호출에서 주문번호 자리에는 교환 id 글자를 넘긴다(`confirm`·`afterConfirm`·`afterLookup` 모두). 멱등키는 결제 행 id 다.
    - `PAID` 의 전이는 `OrderStatus.move(EXCHANGE_PAYMENT_PENDING, EXCHANGE_SHIPPED)` 다. 판정 → 상태·응답은 해석 5 다.
- [ ] **Step 5: Green** — `-Dtest='ExchangePayApiTest,ExchangeCompleteApiTest,PaymentApiTest,WebhookApiTest,OpenApiFileTest'` 를 돌리고 `npm run gen:api` 한다.
- [ ] **Step 6: 변이** — V8·V9·V10·V14(표).
- [ ] **Step 7: 커밋** — `차액 2: 교환 차액 결제(P-514) 준비·승인 — 토스 orderId 는 교환 id, 멱등키는 결제 행 id, 결과 불명·입금 대기는 확인 대기로 남김`

### Task 3: 관리 다시 확인·직접 받음 (스펙 PX-12(관리 다시 확인)·19, 2.4 다시 확인·직접 받음, 2.8 #6·15, P3H2-9·14(b 둘), V11·V18, Review Focus 5)

**Files:**
- Create: `src/back/src/test/java/dev/ondolithj/commerce/payment/ExchangePayAdminApiTest.java`
- Modify: `ExchangePayController`(`recheck`·`paidDirectly`), `auth/ReauthTargetsTest`, `OpenApiFileTest`, `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 2
- Produces: `recheck` → `ResolveResult`, `paidDirectly` → 204, 상수 `NO_DIRECT`·`CHECK_FIRST`

- [ ] **Step 1: 실패하는 시험 — `ExchangePayAdminApiTest`**(`diffPending` + `diffPayment`)
  - 다시 확인
    - `P3H2_9_다시_확인_Done_이면_approved_exchange_shipped_로그_한_줄`
    - `P3H2_9_다시_확인_없음_41분이면_failed_39분이면_그대로_502`: 결제 행 `created_at` 을 SQL 로 옮긴다.
    - `P3H2_9_다시_확인은_pending_없으면_409_설정_꺼짐_503`
  - 직접 받음
    - `P3H2_9_직접_받음은_pending_approved_있으면_409_없으면_exchange_shipped_로그`(V11): `failed` 만 있으면 200 이다.
    - `P3H2_9_직접_받음_order_return_만이면_403_쓴_것_없음`(V18, I-4)
    - `P3H2_9_직접_받음_재인증_없으면_403_사유_없으면_422`
    - `P3H2_9_직접_받음은_차액결제대기가_아니면_409`
  - `P3H2_9_승인과_직접_받음_경쟁은_하나`(2.8 #6)
    - 원시 연결이 주문 행을 쥔 채 둘을 보내고 `awaitLockWaiters(2)` 뒤 놓는다.
    - 「`approved` 차액 결제 수 + 직접 받음 204 수」가 1이고, 주문은 `exchange_shipped` 다.
  - `P3H2_9_교환_경로에_반품_id_다른_주문의_교환_id_는_404`
  - `P3H2_RX2_차액_결제_승인_뒤_반품_정산은_주문결제에서만`(Review Focus 5)
    - 차액 결제를 승인한 뒤 SQL 로 교환 행을 `settled`, 주문을 `delivered`(`delivered_at = now()`)로 옮긴다.
    - P-511 1개 → collect → settle 의 환불 행 `payment_id` 는 주문결제다. 차액 결제의 `refunded_amount` 는 0이다. 끝에 `ledgerHolds`.
  - `P3H2_14_다시_확인_직접_받음은_CSRF_없으면_403_상태_그대로`
  - `ReauthTargetsTest`: 해석 1 의 Task 3 행.
- [ ] **Step 2: Red 확인**
- [ ] **Step 3: 구현**
  - 둘 다 스펙 2.4 차례 그대로다. 다른 곳만 적는다.
    - `recheck`: 해석 6. 교환이 없으면 404(`kind = 'exchange'`·주문번호로)가 `pending` 없음 409 보다 먼저다. 「40분 초과」는 결제 행 `created_at <= clock_timestamp() - interval '40 minutes'` 를 조회 전에 읽는다. 쓰기·기록은 Task 2 트랜잭션 2 꼴 + `recordInTx`.
    - `paidDirectly`: 첫머리 셋은 「경로」 표 차례이고, 잠금은 `ReturnController.lock` 이다.
- [ ] **Step 4: Green** — `-Dtest='ExchangePayAdminApiTest,ExchangePayApiTest,ReauthTargetsTest,ReturnSettleApiTest,OpenApiFileTest'` 를 돌리고 `npm run gen:api` 한다.
- [ ] **Step 5: 변이** — V11·V18(표).
- [ ] **Step 6: 커밋** — `차액 3: 관리 「차액 결제 다시 확인」(없음 + 40분이면 실패로)·「차액 직접 받음」(order.refund + 재인증 + 사유)`

### Task 4: 미납 표시·A-512·`diff_payment`·A-508·cms 전환·백엔드 전체 (스펙 PX-12(A-508)·20, 2.4 A-508, 2.8 #13, P3H2-7·11(b)·13·16, Minor 5, V19, Review Focus 3)

**Files:**
- Modify
  - `commerce/orderview/OrderParts.java`(`RETURNS`·`returns` 서명·`DiffPayment`·`ReturnView`), `OrdersController.java`(호출 한 줄), `AdminOrdersController.java`(호출 한 줄)
  - `commerce/order/PolicyController.java`(키·기본 14·상한 365·`exchangeUnpaidDays`·`PolicyView`·`PolicyInput`·저장)
  - `commerce/payment/ReconcileController.java`(`LIST` 비교 값, `Found`, `diff` 셋째 인자)
  - 시험: `OrdersApiTest`, `AdminOrdersApiTest`, `PolicyApiTest`, `ReconcileApiTest`, `admin/SiteTypeApiTest`, `ExchangePayAdminApiTest`, `order/AutoConfirmTest`, `OpenApiFileTest`
  - `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 2·3
- Produces: `OrderParts.DiffPayment`, `ReturnView.diffPayment`·`unpaidDays`, `OrderParts.returns(JdbcClient, UUID, Integer)`, `public static int PolicyController.exchangeUnpaidDays(JdbcClient)`, `PolicyView.orderExchangeUnpaidDays`

- [ ] **Step 1: 실패하는 시험**
  - `AdminOrdersApiTest.P3H2_7_unpaid_days_는_14일_1분_전_14_1분_모자라면_null_설정_3_이면_4일_전_4`(`orders.updated_at` 을 SQL 로 옮긴다)
  - `ExchangePayAdminApiTest.P3H2_7_결제대기_만료_입금_만료_회차를_돌려도_차액결제대기_주문_재고_그대로`(`PaymentExpiry.sweep`·`DepositExpiry.sweep`). `AutoConfirmTest.P3H2_7_차액결제대기_주문은_자동_확정이_건드리지_않는다`(`AutoConfirm.sweep` 은 `order` 패키지라 따로).
  - `OrdersApiTest`·`AdminOrdersApiTest`
    - `P3H2_11_diff_payment_는_살아_있는_결제_먼저_없으면_가장_최근_failed_없으면_null`(Review Focus 3)
    - `P3H2_11_P502_의_unpaid_days_는_늘_null`(해석 2)
    - 칸 집합(해석 1)
  - `PolicyApiTest.P3H2_13_차액_미납_일수는_설정_없음_14_0_366_소수_422_바뀐_키만_기록`
  - `ReconcileApiTest.P3H2_16_차액_결제_행은_반품_id_로_견준다_주문번호면_other_order_반영_없음`(V19)
    - 승인된 차액 결제 행에 가짜 조회 `Done(orderId = 교환 id, 같은 키·금액)` → `diff` `match`, `resolvable` false.
    - `Done(orderId = 주문번호, 같은 키)` → `other_order`.
    - 그 행의 `order_no` 칸은 주문번호다. 주문결제 행의 기존 시험은 그대로 Green 이다.
  - `SiteTypeApiTest.P3H2_차액결제대기_주문이_있으면_cms_전환은_409`(2.8 #13)
- [ ] **Step 2: Red 확인**
- [ ] **Step 3: 구현**
  - `RETURNS` 에 `JOIN orders o`, 해석 3 의 `unpaid_days`, 해석 4 의 LATERAL 을 더한다.
  - `PolicyController`
    - `EXCHANGE_UNPAID_DAYS = "order.exchange_unpaid_days"`
    - `exchangeUnpaidDays` = `days(jdbc, EXCHANGE_UNPAID_DAYS, 14, 365)`
    - 입력 칸은 nullable 이다(빠지면 그대로 — PF-17 꼴). 교차 검사는 없다.
  - `ReconcileController.LIST` 에 `coalesce(p.return_id::text, o.order_no) AS pg_order_id` 를 더하고, `diff` 의 셋째 인자로 그 값을 넘긴다. `PaymentRow.orderNo`·`resolvable` 은 그대로다.
- [ ] **Step 4: Green** — `-Dtest='OrdersApiTest,AdminOrdersApiTest,PolicyApiTest,ReconcileApiTest,SiteTypeApiTest,ExchangePayAdminApiTest,AutoConfirmTest,OpenApiFileTest'` 를 돌리고 `npm run gen:api` 한다.
- [ ] **Step 5: 변이** — V19(표).
- [ ] **Step 6: 백엔드 전체 한 번** — `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test`.
  - 실패가 해석 1 표 밖이면 멈춰 보고한다.
  - 통과 수(surefire 보고서로 셈)를 Task 보고에 적는다.
  - RX-3 자리에 Task 가 들어왔으면 이 Step 은 그 Task 끝으로 옮긴다.
- [ ] **Step 7: 커밋** — `차액 4: 교환 행의 차액 결제 상태·차액 미납 일수(A-512 설정, 기본 14일), A-508 대사의 차액 결제 행은 교환 id 로 견줌, 차액결제대기 중 cms 전환 막힘 시험`

### RX-3 자리 — 답 대기

- 사용자 답을 기다린다. **답이 (다)**(반품 요청에서 원래 옵션·교환 옵션 수량을 나눠 받음)**면 여기에 Task 를 하나 더한다.** 설계는 스펙 보강을 받은 뒤에 한다. 이 계획은 그 설계를 하지 않는다.
- 들어오면 백엔드 전체 시험은 그 Task 끝으로 옮긴다(Task 4 Step 6).
- 다른 답이면 주 세션이 다시 정한다.

---

## 프런트(Task 5~6)

### Task 5: 손님 — 결제 입구·결제 결과·「차액 결제하기」·I-5·교환 폼 막음 지움 (스펙 5절 3-H2b 쇼핑몰·입구·결과, 0.1 화면, I-5, P3H2-15(b 손님), Review Focus 2·3)

**Files:**
- Modify
  - `src/front/src/pay/main.ts`(+`main.test.ts`)
  - `src/front/src/features/storefront/PaymentResult.tsx`(+`.test.tsx`)
  - `src/front/src/app/App.tsx`(Route 둘 — `/exchange/success` → `paySuccess`, `/exchange/fail` → `payFail`)
  - `src/front/src/features/storefront/OrderDetail.tsx`(+`.test.tsx`)
  - `src/front/src/features/storefront/ExchangeForm.tsx`(+`.test.tsx`)
  - `src/front/src/shared/lib/won.ts`

**Interfaces:**
- Consumes: Task 2 경로, Task 4 `ReturnView.diff_payment`
- Produces: `diffNotice(returns: { diff_payment?: { status?: string; amount?: number } | null }[]): string | null`(`won.ts`). `approved` 금액 합 n > 0 이면 「차액 결제 2,000원은 앱이 환불하지 않습니다」, 아니면 null 이다.

- [ ] **Step 1: 실패하는 시험**
  - `pay/main.test`
    - 「exchange_가_UUID_면_교환_준비_GET_이고_orderId_는_응답_order_id」
    - 「exchange_가_UUID_꼴이_아니면_찾을_수_없습니다_GET_0회_스크립트_0」
    - 기존 주문 갈래 시험은 그대로 Green 이다.
  - `PaymentResult.test`
    - `/exchange/success?orderId=<uuid>&paymentKey&amount` 는 `/api/shop/exchange-payments/confirm` 에 `{return_id, payment_key, amount}` 를 한 번 보내고, 주소를 `/exchange/success?return=<uuid>` 로 바꾼다(키·금액이 주소에 없다).
    - `?return=` 만 있으면 키 없는 확인이다. 502 면 「다시 확인」이다.
    - 200 이면 「차액 결제를 마쳤습니다」·「주문 상세로」(`/orders/<order_no>`)다.
    - UUID 가 아니면 「결제 정보를 찾을 수 없습니다」·「주문 내역으로」다.
    - `/exchange/fail?code=PAY_PROCESS_CANCELED`(`orderId` 없음)은 「결제를 취소했습니다」·「주문 내역으로」이고 「다시 결제하기」가 없다.
    - `/checkout/*` 기존 시험은 그대로 Green 이다.
  - `OrderDetail.test`
    - 「차액결제대기이고_diff_payment_가_없거나_failed_면_차액_결제하기」(Review Focus 3): 누르면 `window.location.assign("/pay.html?order=<no>&exchange=<id>")` 다.
    - 「pending_이면_차액_결제하기_대신_다시_확인_링크」(Review Focus 2, 해석 7)
    - 「approved_차액_결제가_있으면_반품·교환_내역_위와_반품·부분_환불_폼_위에_I5_글자_없으면_없다」
  - `ExchangeForm.test`
    - 해석 1 의 Task 5 행.
    - 「차액이_양수면_대화_설명은_수거_뒤_결제합니다」(+2,000 × 1 → 「차액 2,000원은 수거 뒤 결제합니다」).
- [ ] **Step 2: Red 확인**
- [ ] **Step 3: 구현**
  - `pay/main.ts`: CSS·형 밖의 import 를 더하지 않는다(3-D 6.5 예산). UUID 정규식은 그 파일에 둔다(서버 `Refunds.KEY` 와 같은 글자).
  - `PaymentResult`·`PaymentFail`: 해석 9.
  - `ExchangeForm`: `NOT_YET` 과 `unit > 0` 막음을 지운다. 품절 막음은 그대로다.
  - 모든 값은 글자로 그린다.
- [ ] **Step 4: Green** — `npx vitest run src/pay src/features/storefront src/app` 와 `npm run typecheck`.
- [ ] **Step 5: 커밋** — `차액 5: 손님 화면의 차액 결제(결제 문서 교환 갈래·/exchange 결과 화면·「차액 결제하기」·다시 확인 링크), 「차액 결제 n원은 앱이 환불하지 않습니다」, 더 비싼 옵션을 고를 수 있음`

### Task 6: 관리 — 차액 > 0 교환 완료·미납·다시 확인·직접 받음·I-5·A-512 칸 (스펙 5절 3-H2b 관리·`PolicyPage`, I-4·5, P3H2-15(b 관리))

**Files:**
- Modify
  - `src/front/src/features/admin/shop/ExchangeActions.tsx`(+`.test.tsx`)
  - `src/front/src/features/admin/shop/OrderPage.tsx`(+`.test.tsx`)
  - `src/front/src/features/admin/shop/PolicyPage.tsx`(+`.test.tsx`)

**Interfaces:**
- Consumes: Task 1(complete Δ > 0)·3(경로 둘)·4(`diff_payment`·`unpaid_days`·`order_exchange_unpaid_days`), Task 5 `diffNotice`
- Produces: 없음(`ExchangeActions` 서명 그대로)

- [ ] **Step 1: 실패하는 시험**
  - `ExchangeActions.test`
    - 「양수_차액의_교환_완료는_손님이_결제하면_발송합니다_refundable_무관」: 대화 설명은 「손님이 차액 2,000원을 결제하면 발송합니다」이고 재인증이 없다.
    - 「차액결제대기면_차액_미납_n일_unpaid_days_null_이면_없음」
    - 「diff_payment_pending_이면_차액_결제_다시_확인_결과_알림」: `paid`·`failed` 각각 해석 8 의 글자다.
    - 「직접_받음은_refundable_이고_pending_approved_가_없을_때만_확인란_사유_재인증」(I-4): 3-G `RefundActions` 「직접 돌려줌」 꼴이고, 본문은 `{reason}` 이다.
  - `OrderPage.test`: 「approved_차액_결제가_있으면_반품_행_환불_예정_옆과_부분_환불_폼_위에_I5_글자」
  - `PolicyPage.test`: 칸 일곱. 「차액_미납_표시_1에서_365」(0·366 은 칸 옆 글자).
- [ ] **Step 2: Red 확인**
- [ ] **Step 3: 구현**
  - `ExchangeActions`
    - 단추 조건 `diff === 0 || (diff < 0 && refundable)` → `diff >= 0 || refundable` 로 바꾸고, 「차액 결제는 아직 받지 않습니다」 줄을 지운다.
    - 차액결제대기 갈래(미납·다시 확인·직접 받음)를 더한다. 단추마다 `useSave` 하나다.
  - `OrderPage` I-5 는 `diffNotice(order.returns ?? [])` 다.
- [ ] **Step 4: Green** — `npx vitest run src/features/admin` 와 `npm run typecheck`.
- [ ] **Step 5: 커밋** — `차액 6: 관리 주문 상세의 차액 결제 — 더 비싼 옵션의 교환 완료, 차액 미납 n일, 차액 결제 다시 확인, 차액 직접 받음(재인증), 미환불 문구, 차액 미납 표시 설정 칸`

---

## 마감(Task 7)

### Task 7: ▶ E2E spec(CI)·빌드 예산·문서·프런트 전체 (스펙 P3H2-15(b E2E), 5절 예산, 6.4, 최종 보고 항목)

**Files:**
- Modify
  - `src/front/e2e/shop-exchanges.spec.ts`(해석 1 의 Task 7 행 + 새 시험 하나)
  - `docs/decisions.md`(「Phase 3-H2b 구현 결과」 절)
  - `docs/appendix-b.md`(P-514 줄, P-512 의 「3-H2a — 차액 ≤ 0 만」 지움)
  - 스펙 결과 줄(P3H2 의 (b)마다 「결과(3-H2b)」), 개요 3-H 절 결과 줄

**Interfaces:**
- Consumes: 모든 Task, `shop-exchanges.spec` 의 SQL 주문·승인 결제·조합 API 꼴(R-T7-2)

- [ ] **Step 1: E2E(로컬 미실행)** — 결제 설정이 꺼진 스택이라 결제창이 없다.
  - 기존 시험: 해석 1 의 Task 7 행.
  - 새 시험 「차액이_양수인_교환_요청_완료_차액_결제하기_직접_받음_송장_도착」
    - 손님이 「검정 +3,000원」으로 요청한다 → 대화 「차액 3,000원은 수거 뒤 결제합니다」가 보인다.
    - 관리자가 「수거 확인」 → 「교환 완료」(대화 「손님이 차액 3,000원을 결제하면 발송합니다」)를 누른다.
    - 손님 화면에 「차액 결제 대기」·「차액 결제하기」가 보인다(누르지 않는다).
    - 관리자가 「차액 직접 받음」(확인란·사유·재인증) → 교환 송장 → 「배송 완료로」를 누른다.
    - 손님 화면에 「완료」·「배송완료」가 보인다.
    - SQL 단언: 차액 결제 행 0, 작업 로그 「차액 직접 받음 3000」.
    - 320px 에서 넘침이 없다.
  - **돌리지 않는다.** `npm run typecheck` 가 이 파일을 컴파일하는지만 본다.
- [ ] **Step 2: 빌드 예산** — `cd src/front && nice -n 19 npm run build`, 「larger than 500 kB」 0줄을 확인한다.
  - 예산(추정 — 스펙 5절): `storefront` +1, `shop` +2, `pay` +0.3, `won` +0.1 kB. `index`·`AdminGate` 는 0 이다.
  - `index`·`AdminGate`·`pay` 가 넘으면 멈추고 주 세션에 보고한다.
  - `storefront`·`shop`·`won` 이 넘으면 멈추지 않는다. 결정 문서 「사용자 확인 항목」에 적는다(둘 다 이미 사용자 확인 전 초과가 있다 — R-T6-1·R-T7-1).
- [ ] **Step 3: 프런트·셸 전체** — 셸 `for t in tests/*.test.sh; do bash "$t" || exit 1; done`, 프런트 `cd src/front && nice -n 19 npm test && npm run typecheck`. 백엔드는 Task 4 의 결과를 쓰고 다시 돌리지 않는다.
- [ ] **Step 4: 문서**
  - 결정 문서 절에는 둘만 적는다.
    - **사용자 확인 항목**
      - 스펙 「최종 보고 항목」의 3-H2b 몫: RX-2·6·8, Ruling 5(9.1), 토스 `orderId` 재사용 미확인(PX-13).
      - 이 계획의 해석 2(P-502 `unpaid_days` 늘 null)·5(`status` = `approved`)·6(다시 확인 503)·7(손님 다시 확인 링크)·8(스펙 침묵 문구).
      - 예산을 넘은 묶음, 구현 중 멈춰 보고한 판단.
      - **RX-3 은 답 대기로 그대로**라고 적는다.
    - **미실행**
      - E2E `shop-exchanges.spec` — 로컬에서 돌리지 않았다. PR CI 에서 확인한다(push 는 사용자 승인 뒤).
      - 실제 토스 결제창·승인·조회 왕복.
      - 실패 뒤 같은 `orderId` 재사용(PX-13).
      - 메모리 측정.
  - 부록 B·스펙 결과 줄·개요 결과 줄.
- [ ] **Step 5: 커밋** — `차액 7: E2E 차액 > 0 교환(요청 → 완료 → 차액 결제하기 → 직접 받음 → 송장 → 도착, CI 에서 실행), 3-H2b 구현 결과(사용자 확인 항목·미실행)·부록 B·스펙 결과 줄`

---

## 변이 번호 표 (스펙 6.2 의 단계 b — 일곱)

| # | Task | 변이 | Red 시험 |
|---|---|---|---|
| V8 | 2 | P-514 금액 대조를 지움 | `P3H2_8_금액이_다르면_422_…` |
| V9 | 2 | 결과 불명을 `failed` 로 | `P3H2_8_불명은_pending_502_…` |
| V10 | 2 | 입금 대기를 승인으로 | `P3H2_8_입금_대기는_pending_502` |
| V11 | 3 | 직접 받음의 `pending` 검사를 지움 | `P3H2_9_직접_받음은_pending_approved_있으면_409_…` |
| V14 | 2 | 선점 `ON CONFLICT` 술어 + 앱 검사(살아 있는 결제 읽기)를 지움 | `P3H2_8_pending_중_다른_키는_409_…`(500) |
| V18 | 3 | 직접 받음의 `covers(ORDER_REFUND)` 를 지움 | `P3H2_9_직접_받음_order_return_만이면_403_…` |
| V19 | 4 | 대사 비교 값을 주문번호로 되돌림 | `P3H2_16_…` |

- 3-H2a 의 V17(complete 의 Δ > 0 409)은 Task 1 이 그 코드를 지워 사라진다.
- Task 별: 1 없음, 2 넷, 3 둘, 4 하나, 5~7 없음(화면).

## 완료 기준 대조표 (스펙 6.1 의 (b))

| P3H2 | Task | P3H2 | Task |
|---|---|---|---|
| 1(b) | 1 | 11(b) | 4 |
| 2(b) | 1 | 13 | 4 |
| 5(b) | 1 | 14(b) | 1(웹훅)·2(승인)·3(둘) |
| 7 | 4 | 15(b) | 5·6·7 |
| 8 | 2 | 16 | 4 |
| 9 | 3 | | |

## 묶음 경계와 PR 경계

- PR 은 하나다(3-H2b, V30). 커밋은 일곱 + 보정이다.
- 백엔드 Task 1~4 는 차례가 있다.
  - 2 는 1 의 V30·도우미를 쓴다.
  - 3 은 2 의 처리기 클래스를 쓴다.
  - 4 는 3 의 시험 클래스를 넓힌다.
- 프런트 Task 5·6 은 Task 4 의 `schema.d.ts` 위에서 한다. 6 은 5 의 `diffNotice` 를 쓴다.
- Task 2 가 가장 크다(3-D 승인 기계의 교환판·시험 열여섯 안팎). 쪼개야 하면 준비 GET 과 그 시험 둘을 Task 1 로 옮긴다.

## 자체 검토

1. **스펙 덮기**
   - PX-11 → Review Focus 5(Task 3), PX-12 → Task 1(웹훅)·2(판정)·3(관리 다시 확인)·4(A-508), PX-13 → Task 2(`CONFIRM_ARGS`), PX-18 → Task 2·3 의 경쟁 시험, PX-19 → Task 3, PX-20 → Task 4·6.
   - 2.8 의 5·7 → Task 2, 6·15 → Task 3, 13 → Task 4. 4.2 불변식 → Task 2 `ledgerHolds`. 8절 1(V30)·3 → Task 1.
   - I-3 → Task 4, I-4 → Task 3·6, I-5 → Task 5·6, Minor 5 → Task 4. 0.1 의 막음 셋 → Task 1(둘)·5(화면).
2. **이름 대조** — 아래 이름이 Task 사이에 같은 글자다.
   - `ExchangePayController`·`ExchangePaymentStart`·`ExchangeConfirmInput`·`ExchangeConfirmResult`·`NOTHING_TO_PAY`·`NO_DIRECT`·`CHECK_FIRST`
   - `RefundFixture.DiffPending`·`diffPending`·`diffPayment`
   - `OrderParts.DiffPayment`, `ReturnView.diffPayment`·`unpaidDays`, `PolicyController.exchangeUnpaidDays`, `diffNotice`
3. **바뀌는 기존 시험**: 해석 1 표뿐이다(grep `exchange_diff`·`"29"`·`NOT_YET`·`아직 받지`·`order_return_fee_amount`). 표 밖이 깨지면 멈춘다.
4. **Review Focus**: 다섯 모두 소유 Task 에 시험 이름이 있다.
5. **스펙과 달라진 곳**(보고 대상): 해석 2(P-502 `unpaid_days`), 5(`status` 뜻), 6(다시 확인 503), 7(손님 다시 확인 링크), Task 나누기(스펙 7절 넷 → 일곱).
