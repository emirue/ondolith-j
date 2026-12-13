# Phase 3-H1 반품(P-511·P-513·A-511 반품·A-512 반품 칸) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 손님은 배송완료 주문의 품목·수량을 골라 반품을 요청한다. 관리자는 A-505 에서 반품을 수거 확인하거나(귀책을 고르고, A-512 배송비 정책을 반품 행에 옮겨 적음) 거부한다. 정산은 수거 확인 뒤에만 된다. 정산은 3-G 의 금액 식으로 환불 행과 품목 몫(`refund_items`)을 만들고 3-G `send` 로 보낸다. 주문을 `refunded` 로 닫는 곳은 3-G 종료 판정 하나다. 반품이 열린 동안에는 반품 품목의 장부가 얼어 있다.

**Architecture:**
- 마이그레이션은 `V28__returns.sql` 하나(스펙 4절 SQL 그대로). **새 의존성 없음. PG 호출처를 새로 만들지 않는다**(`send` 를 부를 뿐).
- 새 백엔드 코드는 `commerce.payment.ReturnController` 하나다. 처리기 넷(P-511·collect·reject·settle)과 금액 함수 `settlement` 를 둔다.
- 고치는 기존 코드
  - `Refunds`: 거부 409 둘, 직접 확인 ⓑ 에 `kind = return` 추가, `cancelReason` 셋째
  - `PolicyController`: 칸 셋, 교차 검사, 하한 1·기본 8, 읽기 둘을 public 으로
  - `AutoConfirm`: 교차 검사로 회차 건너뜀
  - `RefundController.owner`: package-private 으로
  - `OrderParts`(`returns`), `OrdersController`·`AdminOrdersController`(칸)
  - 코어: `Permission.ORDER_RETURN`, `OperationLog.Action.ORDER_RETURN`
- 프런트
  - storefront: `OrderDetail` 의 반품 요청(3-G `RefundForm` 을 넓힘)·반품 내역
  - shop: `OrderPage` 「반품」 구역과 환불 행 거부 숨김, `PolicyPage` 칸 셋
  - 공유: `orderStatus.ts` 이름표, `OplogPage` 이름표 하나

**Tech Stack:** 3-G 와 같고 판을 바꾸지 않는다.

**Spec:** `docs/superpowers/specs/2026-12-16-phase3h-returns-design.md`(독립 검토 반영본 — 13절)
- 결정 PH-1~17, 2절 동작(2.2 P-511·2.3 수거·거부·2.4 정산 ①~⑬·2.5 잠금·2.6 빠져나가는 길·2.7 경쟁 13행)
- 3절 API, 4절 V28, 5절 화면·예산, 7절 P3H-1~16·변이 V1~V13·바뀌는 시험, 8절 실측 셋
- 12절 R-1~9·Ruling 1~5·미룸 1~6
- 결정 문서 「Phase 3-G 구현 결과」·3-G 계획 「3-G 에서 정한 것」(이름·문구·상수)은 그대로 쓴다.
- Task 에이전트는 실행 세션이 준 지침 파일과 ledger 를 먼저 읽는다.

**메모리 측정은 Phase 3 끝에 한 번 한다**(개요 6절). 이 계획에 측정 Task 는 없다.

## Global Constraints

**이어받는 것**: 3-G 계획 Global Constraints 를 그대로 따른다(바깥 망 금지·시험 값·처리기에 `@Transactional` 없음·PG 호출은 트랜잭션 밖·주문 행 먼저·`OrderStatus` 는 `move` 만·Problem Details·변이 원복은 스크래치 사본). 바뀌거나 더한 것은 아래와 같다.
- 바뀌는 기존 시험은 해석 1 표에 있는 것뿐이다. **표 밖의 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.**
- **돈을 쓰는 통합 시험은 끝마다 `RefundFixture.ledgerHolds(f, orderId)` 를 부른다**(Task 2 가 반품 불변식을 넣은 뒤). 예외는 SQL 로 깨진 반품을 만드는 M-4 시험 하나다. 그 시험은 끝에서 `settled_quantity`·`refunded_amount` 가 그대로인지 따로 본다.
- 변이는 「변이 번호 표」(열셋 — 스펙 7.2, V11 만 글자를 바꿈 — 해석 9)에만 건다.
- 커밋 메시지는 Task 마다 적힌 `반품 N: …`. 커밋 전 `bash scripts/check-public.sh <바뀐 파일>` exit 0. push 하지 않는다. ledger 한 줄과 Task 보고(15줄 이내)는 3-G 꼴이다.
- 사용자 확인 전 항목(스펙 「최종 보고 항목」 — R-1·2·5·9 는 돈)에 닿는 판단이 생기면 멈춰 보고한다.

### 3-H1 에서 정한 것

**경로**(응답 코드 집합은 스펙 3절, OpenAPI 애너테이션에 그대로)

| 경로 | 처리기 | 권한 |
|---|---|---|
| `POST /api/shop/orders/{orderNo}/returns` | `ReturnController.request` | `@PublicApi` + `RefundController.owner` |
| `POST /api/admin/shop/orders/{orderNo}/returns/{returnId}/collect` | `collect` | `ORDER_RETURN` |
| `POST …/returns/{returnId}/reject` | `reject` | `ORDER_RETURN` |
| `POST …/returns/{returnId}/settle` | `settle` | `ORDER_RETURN` → 첫머리 `actor.covers(Set.of(ORDER_REFUND))`(아니면 403) → `reauth.require(request)` |

**여는 접근**(PH-1 의 「package-private 그대로」에서 벗어남 — 해석 2)
- `PolicyController` → `public class`. public 으로 여는 것은 셋이다.
  - `public static int returnDays(JdbcClient)`
  - `public static ReturnFee returnFee(JdbcClient)`
  - `public record ReturnFee(String policy, long amount)`
  - 나머지(`shipping`·`autoConfirmDays`·처리기)는 그대로 둔다.
- `RefundController.owner(Actor, HttpServletRequest)`: `private` → package-private. 몸은 그대로다.
- `ReturnController` → `public class`(이 저장소의 처리기 클래스는 package-private 이 관례다 — 클래스가 닫혀 있으면 `orderview.OrderParts` 가 아래를 부르지 못한다). public 셋
  - `public static Settlement settlement(JdbcClient jdbc, UUID returnId, String feePolicy, long feeAmount)`
  - `public record Settlement(List<SettleLine> lines, long gross, long amount)`
  - `public record SettleLine(UUID orderItemId, int quantity, long amount)`
  - 품목마다 `aᵢ = Refunds.amount(net, n, s, q, L)` 이고 `L` 은 `Refunds.LIVE` 다. `amount = gross − ("deduct".equals(feePolicy) && gross > 0 ? feeAmount : 0)` 이다.
  - 부르는 곳은 셋이다: collect 의 422 판정, settle(③ 품목 잠금 뒤), `OrderParts.returns`(`collected` 만). **이 셋 말고 식을 다시 쓰지 않는다**(SQL 포함).

**타입**
- `Permission.ORDER_RETURN("order.return", false, false, true)`: `ORDER_REFUND` 와 같은 표지다.
- `OperationLog.Action.ORDER_RETURN("order.return", "order")`
- `ReturnController` 레코드
  - `ReturnInput(List<RefundItemInput> items, String reason)`, `ReturnAccepted(UUID returnId)`
  - `CollectInput(String fault)`, `ReturnCollected(UUID returnId, String status, String feePolicy, long feeAmount)`
  - `ReturnSettled(UUID returnId, String status, ReturnRefund refund)`, `ReturnRefund(UUID id, String status, long amount, @Schema(nullable = true) String result)`
  - 거부 본문은 `RefundController.RejectInput` 을 재사용한다.
  - 새 이름 아홉은 `openapi.json` 에 없다(확인).
- `OrderParts`
  - `public record ReturnItemView(String productName, String optionLabel, int quantity)`
  - `public record ReturnView(UUID id, String status, String reason, @nullable String rejectReason, @nullable String fault, @nullable String feePolicy, @nullable Long feeAmount, @nullable Long refundAmount, @nullable UUID refundId, OffsetDateTime createdAt, List<ReturnItemView> items)`
  - `public static List<ReturnView> returns(JdbcClient, UUID orderId)`. 손님과 관리가 같은 레코드를 쓴다(PH-17).
- 응답 레코드
  - `MyOrder` 에 `List<ReturnView> returns` 를 더한다.
  - `AdminOrder` 에 `List<ReturnView> returns`·`PolicyController.ReturnFee returnFee` 를 더한다.
- `PolicyView` 에 `int orderReturnDays, String orderReturnFeePolicy, long orderReturnFeeAmount` 를 더한다.
- `PolicyInput` 에 `BigDecimal orderReturnDays, String orderReturnFeePolicy, BigDecimal orderReturnFeeAmount` 를 더한다(빠지면 그대로).

**상수**(`PolicyController`)
- 일수: `MIN_DAYS = 1`(8 에서 바꿈), `DEFAULT_DAYS = 8`(새로), `MAX_DAYS = 90`, `MAX_RETURN_DAYS = 89`
- 키: `RETURN_DAYS = "order.return_days"`, `RETURN_FEE_POLICY = "order.return_fee_policy"`, `RETURN_FEE_AMOUNT = "order.return_fee_amount"`
- 행이 없을 때: 반품 기간 7, 방식 `deduct`, 금액 0. `autoConfirmDays` 는 행이 없으면 `DEFAULT_DAYS` 다(I-1).

**고정 문구**(스펙 글자 그대로, 새 상수는 `ReturnController`·`Refunds`)

| 곳 | 글자 |
|---|---|
| P-511 상태 409 | 「배송 완료된 주문만 반품을 요청할 수 있습니다」·`confirmed` 면 「구매확정된 주문은 반품할 수 없습니다」 |
| P-511 기간 409 | 「반품 기간(배송완료 후 %d일)이 지났습니다」 |
| P-511 23505 → 409 | 「이미 처리 중인 반품이 있습니다」 |
| P-511 422 | 품목은 P-507 과 같은 검사·글자(`Refunds.PICK`·`REMAINING`, 같은 id 둘), 사유는 `Refunds.CLOSE_REASON` |
| collect 422 | `errors.fault` 「구매자·판매자 중 하나를 고르세요」, 배송비 「반품 배송비가 환불 금액 이상입니다 — 귀책과 반품 배송비 정책을 확인하세요」 |
| 반품 409 | 「반품 상태가 이미 바뀌었습니다」(비교-교환 0행), reject on `collected` 「수거한 반품은 거부할 수 없습니다」, settle on `requested` 「수거 확인 후에 환불할 수 있습니다」 |
| settle 403 | 「환불 확정 권한이 없습니다」 |
| `Refunds` 거부 409 | `RETURN_OPEN` 「반품을 처리하는 동안에는 환불을 거부할 수 없습니다 — 반품을 정산·거부한 뒤 다시 하세요」, `NO_REJECT_RETURN` 「반품 환불은 거부할 수 없습니다 — 물건을 받았습니다. 다시 실행하거나, PG 밖에서 돌려줬으면 「직접 돌려줌」으로 닫으세요」 |
| `cancelReason` | `cancel` 「주문 취소」·`return` 「반품 환불」·그 밖 「부분 환불」 |
| A-512 422 | 자동 확정 「1 이상 90 이하의 정수」, 반품 기간 「1 이상 89 이하의 정수」, 방식 「차감·별도 중 하나를 고르세요」, 금액은 `Money.priceError` 글자, 교차 「구매확정 기간은 반품 기간보다 길어야 합니다」 |
| 작업 로그(`order.return`, 대상 주문번호) | 「수거 확인 buyer · deduct 3000 · <반품 id 8>」, 「거부 · <반품 id 8>」, 「정산 3667 (배송비 3000 차감) → 환불 #<환불 id 8> · <반품 id 8>」(`separate` 「(배송비 n 별도)」, 0 이면 괄호 없음) |

**SQL 글자**(뜻이 갈리는 곳만)
- 기간: `SELECT clock_timestamp() > delivered_at + make_interval(days => ?) FROM orders WHERE id = ?`. `delivered_at` 이 NULL 이면 NULL 이므로 받는다.
- 반품 찾기(주문 잠금 뒤): `… FROM returns WHERE id = ? AND order_id = ?`. 없으면 404 이고 다른 주문의 반품도 같은 몸이다.
- 비교-교환: `UPDATE returns SET status = ?, …, updated_at = now() WHERE id = ? AND status = ?`. 0행이면 409 다.
- 정산 품목 잠금: `SELECT i.id FROM order_items i JOIN return_items ri ON ri.order_item_id = i.id WHERE ri.return_id = ? ORDER BY i.id FOR NO KEY UPDATE OF i`
- `move` 가 false 면 `IllegalStateException` 을 던진다. 잠근 뒤 본 상태라 생기지 않는다(V3 의 Red 가 여기서 난다).

## 스펙 해석(스펙이 침묵하거나 코드와 갈리는 곳)

1. **바뀌는 기존 시험**(스펙 7.3 + 아래 셋). 단언 완화가 아니라 스펙이 바꾼 것이다.

   | 시험 | Task | 까닭 |
   |---|---|---|
   | `MigrationTest` 권한 수 35 → 36(일곱 곳), 「V27_…」의 `refunds` 칸 목록·`cancel` 0원 단언 | 1 | V28 |
   | `SystemApiTest` 판 목록 `28`, `MeTest`·`RolesApiTest`·`LauncherTest`·`GuardCheckTest` 권한 | 1 | `order.return` |
   | `PolicyApiTest` `P3F_12_GET_은_칸_셋이고_기본_8`(칸 여섯)·`P3F_12_범위_밖_소수는_422…`(7 은 범위 안이고 교차 422, 문구 「1 이상 90 이하」) | 1 | PH-15 |
   | `OpenApiFileTest`·`openapi.json`·`schema.d.ts` | 1·2·3 | 새 경로·칸 |
   | `ReauthTargetsTest` `TARGETS` +1(settle)·`NOT_TARGETS` +2(collect·reject), **:298 꼴 경로별 `case` 하나(settle)** | 2 | P3H-9 |
   | `RefundFixture.ledgerHolds` 질의 넷째·다섯째(해석 3) | 2 | 4절 불변식 |
   | `OrdersApiTest`·`AdminOrdersApiTest` 응답 칸 집합 | 3 | PH-17 |
   | `orderStatus.test` `REFUND_KIND` 항목(둘 → 셋) | 4 | 「반품 환불」 |
   | `PolicyPage.test`(칸 셋 → 여섯, 「8 이상」 → 1) | 5 | PH-15 |

   `AutoConfirmTest` 의 「설정 `"7"`」·「설정이 없으면 8일」은 **바꾸지 않고 Green 이어야 한다**. 앞의 것은 해석 4, 뒤의 것은 I-1 의 회귀 둑이다.
2. **패키지 접근**: 「여는 접근」 넷(`PolicyController`·`ReturnController` 클래스 공개, 그 public 멤버, `RefundController.owner`)은 PH-1 이 말하지 않은 것이다.
   - I-2 가 「정산과 같은 함수」를 요구하고, 그 함수를 `orderview`(A-505·P-502)와 `payment`(정산)가 함께 부른다.
   - 그래서 `orderview → payment` import 가 새로 생긴다. `payment → orderview` 는 `Refunds` 가 이미 부른다(확인). 순환은 `order ↔ payment` 에도 이미 있고(`CheckoutController`·`Refunds`), ArchUnit 같은 검사는 없다(확인).
   - 「스펙과 달라진 곳」으로 보고한다.
3. **`ledgerHolds` 는 Task 2 에서 넓힌다**(스펙 9절 제안은 ③). 돈을 처음 쓰는 Task 가 2 이기 때문이다.
   - 기존 셋째 질의(`kind = 'partial'`)는 그대로 둔다. `deduct` 반품을 섞으면 깨진다.
   - 넷째: `refunds r JOIN returns t ON t.id = r.return_id LEFT JOIN refund_items` 로 `kind = 'return'` 마다 `r.amount = Σ − (t.fee_policy = 'deduct' 이고 Σ > 0 이면 t.fee_amount)` 를 본다.
   - 다섯째: 그 반품의 `return_items` 와 그 환불의 `refund_items` 는 (품목, 수량) 집합이 같다.
4. **`AutoConfirm` 의 교차 검사 자리**: `autoConfirmDays`(범위만, M-3)를 부르는 같은 `try` 안에서 `days <= PolicyController.returnDays(jdbc)` 면 `IllegalStateException` 을 던진다. 그러면 지금의 catch(`AutoConfirm.java:56`)와 WARN 글자 `SKIPPED`(`AutoConfirmTest.java:37`)가 그대로 든다. GET 과 `autoConfirmDays` 는 교차 검사를 하지 않는다.
5. **정산 뒤 `send` 에는 `admin` 을 넘긴다.**
   - 3-G 입구 셋은 `null` 을 넘기지만(`RefundController.java:209`), PH-16 이 「`send` 의 기록은 3-G 그대로 `order.refund` 「실행 #1」」이라 정했다.
   - `cancelPath(admin, "delivered")` 는 아무것도 하지 않는다(`CANCEL_PATH_STATES` 밖).
   - 작업 로그 행 수: `Done` 이면 둘(`order.return` 정산·`order.refund` 실행 #1), `disabled`·`busy` 면 `send` 가 첫 쓰기 전에 돌아가 하나다(추정). Task 2 가 `Refunds.java:351-360` 을 읽고 확인한 뒤 단언한다. 다르면 읽은 대로 단언하고 ledger 에 적는다.
6. **수거 확인의 422 판정**: 주문 잠금 뒤 `settlement(…, 옮겨 적을 방식, 금액)` 을 부른다. 품목은 잠그지 않는다. 장부(`settled_quantity`·`refund_items`)를 바꾸는 모든 쓰기가 주문 행을 먼저 잡기 때문이다(2.5).
7. **M-6 — 확인한 사실**: 손님 화면에 「`refund_items` 합 = 환불액」을 가정하는 코드는 없다.
   - `Receipt.tsx:24` 는 `done` 환불의 `r.amount` 만 더한다.
   - `OrderDetail.tsx:137·141` 은 환불액과 품목 금액을 따로 그린다.
   - 다만 `deduct` 반품 환불은 품목 금액 합이 환불액보다 배송비만큼 크다. 그 차이는 「반품 내역」의 배송비 줄이 설명한다(스펙 5절). Task 4 Step 1 이 다시 grep 한다.
8. **반품 요청 폼은 3-G `RefundForm` 에 `kind: "refund" | "return"` 을 더해 쓴다.**
   - 3-G 의 손님 수량 폼이 2.5 kB 였고(결정 문서), 스펙 5절 예산이 storefront +3 kB 다.
   - `return` 이면: 경로 `/returns`, 요청 키 없음, 사유 이름표 「사유」(필수), 성공 「반품을 요청했습니다. 수거를 확인한 뒤 환불합니다」.
   - 보내기는 `ConfirmButton ask`(「반품을 요청할까요?」/「수거를 확인한 뒤 환불합니다」)로 한다.
9. **V11 글자**: 스펙의 「`>=` 로」는 같은 순간을 시험으로 만들 수 없어 가르지 못한다. 그래서 「비교를 지움 / `days + 1`」 로 건다. 7일 + 1분 409 가 Red 가 된다.
10. **교차 검사 오류 칸**: `PolicyPage` 는 여섯 칸을 늘 보내므로 화면에서는 늘 자동 확정 칸 아래에 뜬다. 반품 기간 칸 갈래는 API 시험으로만 본다.

## Review Focus

1. **금액 함수 하나** — collect 422·settle·A-505/P-502 `refund_amount` 가 `ReturnController.settlement` 만 부른다. 같은 반품을 수거 뒤에 읽은 `refund_amount` 와 정산한 환불액이 같다(P3H-13). 시험: `P3H_13_collected_의_refund_amount_는_이어서_정산한_환불액`.
2. **장부 동결** — 반품이 열린 동안 `s`·`L` 을 바꾸는 길이 없다. P-507 은 `REQUESTABLE` 밖, 3-G 거부는 `RETURN_OPEN`, 다른 반품은 열린 반품 하나로 막는다. 시험: `P3H_10_반품_중_P507_거부는_409_정산_뒤는_204`(V13).
3. **돈이 움직였다고 적지 않는다** — 정산은 주문을 `delivered` 로만 옮기고, `refunded` 는 3-G 종료 판정만 만든다. 반품 `settled` 의 화면 글자는 「환불로 넘김」이다. 시험: `P3H_8_불명이면_delivered_와_sent`(V9).
4. **권한 분리·재인증** — settle 만 `order.refund` + 재인증을 요구하고, 403 이면 아무것도 쓰지 않는다. 시험: `P3H_9_…`(V8), `ReauthTargetsTest`.
5. **거부 단추** — 반품 환불과 반품이 열린 주문의 환불 행에서 「거부」가 없다(I-4). 서버도 409 다. 시험: Task 5 `OrderPage.test` 「I-4」, `P3H_10_…`.

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리** — `git status` 가 깨끗하고 브랜치가 `feat/phase3h-returns` 다(이 계획 커밋 위). rebase·reset 하지 않는다.
- [ ] **Step 2: 번호·의존성** — `ls src/back/src/main/resources/db/migration | sort -V | tail -1` 이 `V27__refunds.sql` 다. `git diff main -- src/back/pom.xml src/front/package.json` 이 비어 있다.
- [ ] **Step 3: 기준값** — 결정 문서 「Phase 3-G 구현 결과」의 **보정 뒤** 숫자다(`docs/decisions.md` 「시험 숫자(보정 뒤)」 줄 — 다시 재지 않는다).
  - 시험: 셸 355, 백엔드 1,958(121 클래스), 프런트 1,131(93 파일), E2E 95
  - 묶음: `index` 318.81, `AdminGate` 100.55, `shop` 68.11, `storefront` 38.53, `won` 1.02 kB

---

## 백엔드(Task 1~3)

### Task 1: 실측·V28·권한·A-512·P-511 (스펙 PH-1~4·13·15·16(권한), 2.2, 4절, 8절, P3H-1·2·3·12·15(P-511), V3·V11·V12)

**Files:**
- Create
  - `src/back/src/main/resources/db/migration/V28__returns.sql`
  - `src/back/src/main/java/dev/ondolithj/commerce/payment/ReturnController.java`(P-511 만)
  - `src/back/src/test/java/dev/ondolithj/commerce/payment/ReturnRequestApiTest.java`
- Modify
  - `auth/Permission.java`, `shared/OperationLog.java`
  - `commerce/order/PolicyController.java`, `commerce/order/AutoConfirm.java`, `commerce/payment/RefundController.java`(`owner`)
  - 시험: 해석 1 표의 Task 1 행, `AutoConfirmTest`(새 시험 하나)
  - `src/front/openapi.json`·`src/front/src/shared/api/schema.d.ts`(`npm run gen:api`)

**Interfaces:**
- Consumes: `PaymentController.LOCK_ORDER`, `RefundController.RefundItemInput`, `Refunds.PICK`·`REMAINING`·`CLOSE_REASON`, `OrderStatus.move`
- Produces: V28, `ORDER_RETURN` 둘, `PolicyController.returnDays`·`returnFee`·`ReturnFee`, `ReturnController.request`

- [ ] **Step 1: 실측(스펙 8절 1·2·3) — 임시 `Measure3hTest`**
  - 행이 있는 `refunds` 에 V28 을 건다. `relfilenode` 가 그대로인지, 기존 `cancel`·`partial` 행이 새 CHECK 를 지나는지 본다.
  - `collected` 행에 `SET status = 'settled'` 는 지나고 `SET fee_amount = fee_amount` 는 P0001 인지 본다.
  - `returns`·`return_items` INSERT 의 FK KEY SHARE 가 다른 트랜잭션의 주문 `FOR NO KEY UPDATE` 와 교착 없이 줄 서는지 본다.
  - 결과를 ledger 「실측」에 적고 시험 파일을 지운다.
- [ ] **Step 2: V28 — 실패하는 시험 → 구현 → Green**
  - `MigrationTest.V28_반품_표_CHECK_트리거_권한`: P3H-1 목록 그대로(23514 열넷, 지나는 것 둘, 23505 둘 + `settled`·`rejected` 둘은 지남, P0001 목록, `order.return` 은 operator 에만).
  - 해석 1 의 Task 1 행 기존 시험을 고친다.
  - 그다음 V28 을 스펙 4절 SQL 그대로 쓴다.
- [ ] **Step 3: 실패하는 시험 — A-512(`PolicyApiTest`·`AutoConfirmTest`)**
  - `P3H_12_설정이_없으면_GET_은_8_7_deduct_0`
  - `P3H_12_반품_기간_0_90_소수_방식_x_금액_음수_소수는_422`
  - `P3H_12_교차_검사는_저장될_값끼리_오류는_보낸_칸에`
    - `{auto 7}`(반품 기본 7) → `errors.order_auto_confirm_days`
    - `{return 10}`(자동 확정 기본 8) → `errors.order_return_days`
    - `{return 5, auto 6}` → 204
    - 422 뒤 설정 행이 그대로다.
  - `P3H_12_칸이_빠지면_그대로_바뀐_키만_기록`
  - `P3H_12_SQL_로_교차_검사를_어긴_값도_GET_은_200`(M-3)
  - `AutoConfirmTest.P3H_12_자동_확정이_반품_기간_이하면_회차를_건너뛰고_WARN`: SQL 로 자동 확정 5·반품 7 을 넣으면 `SKIPPED` 한 줄이 찍히고 주문은 그대로다.
- [ ] **Step 4: 실패하는 시험 — `ReturnRequestApiTest`**(주문은 `RefundFixture.placed(f, "delivered", …)`, 시각은 SQL)
  - `P3H_2_배송완료만_받고_구매확정은_다른_409`(`paid`·`in_transit`·`return_requested` 도 409)
  - `P3H_2_기간은_DB_시계_7일_앞뒤_1분_설정_3_이면_4일_전_409`
  - `P3H_2_delivered_at_NULL_은_받는다`
  - `P3H_2_남은_수량까지_받고_넘으면_422`: P-507 로 1개를 정산한 품목을 포함한다. 끝에서 `ledgerHolds` 를 부른다.
  - `P3H_2_사유_없음_501자_빈_품목_같은_id_둘은_422`
  - `P3H_2_다른_주문_품목과_남의_주문은_404_한_몸_비회원_grant_는_201`
  - `P3H_2_201_이면_주문은_return_requested_delivered_at_그대로_본문의_금액_칸은_읽지_않는다`
    - `returns` 행에 `fault`·`fee_*` 가 NULL 이고 `return_items` 는 보낸 그대로다.
    - `settled_quantity`·`refunded_amount` 는 그대로다.
  - `P3H_3_같은_주문의_P511_둘은_하나만_201`
    - 원시 연결이 주문 행을 쥔 동안 다른 품목으로 둘을 보낸다.
    - `awaitLockWaiters(2)` 뒤에 놓으면 201 하나·409 하나다.
  - `P3H_15_P511_은_CSRF_없으면_403_상태_그대로`
- [ ] **Step 5: 구현**
  - `PolicyController`: 해석 4·「상수」.
    - 교차 검사는 저장될 값끼리 본다. 보낸 칸이 없으면 저장된 값, 그것도 없으면 기본값이다.
    - 오류 칸은 `order_auto_confirm_days` 를 보냈으면 그 칸, 아니면 `order_return_days` 다.
    - `returnDays`·`returnFee` 는 깨진 값이면 `IllegalStateException` 을 던진다(`shipping` 꼴).
    - `@ApiResponse` 설명의 「8~90」「행이 없으면 8」을 고친다.
  - `ReturnController.request`: 스펙 2.2 ①~⑦.
- [ ] **Step 6: Green** — `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test -Dtest='MigrationTest,SystemApiTest,MeTest,RolesApiTest,LauncherTest,GuardCheckTest,PolicyApiTest,AutoConfirmTest,ReturnRequestApiTest,OpenApiFileTest'` 를 돌리고 `cd src/front && npm run gen:api` 한다.
- [ ] **Step 7: 변이** — V3·V11·V12(표). Red 를 본 뒤 원복하고 `cmp` 로 확인한다.
- [ ] **Step 8: 커밋** — `반품 1: V28 반품 표·반품 환불 칸·트리거·order.return 시드, A-512 반품 칸 셋과 교차 검사(자동 확정 하한 1·기본 8), 반품 요청(배송완료·기간·주문당 열린 반품 하나)`

### Task 2: 수거 확인·거부·정산·3-G 넓힘 (스펙 PH-5~12·14·16, 2.3·2.4·2.6·2.7, Ruling 1~3, P3H-4~11·14·15, V1·V2·V4~V10·V13)

**Files:**
- Create: `src/back/src/test/java/dev/ondolithj/commerce/payment/ReturnSettleApiTest.java`
- Modify
  - `ReturnController`(처리기 셋·`settlement`), `Refunds`(`reject`·`resolve`·`cancelReason`·상수 둘)
  - 시험: `RefundFixture`(해석 3, 도우미 하나), `ReauthTargetsTest`, `OpenApiFileTest`
  - `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 1 전부, `Refunds.amount`·`LIVE`·`LOCK_PAYMENT`·`LOCK_ADMIN`·`OVER`·`NO_PAYMENT`·`send`, `Actor.covers`, `Reauth.require`, `FakeGateway.CANCEL_ARGS`·`onCancel`
- Produces: `ReturnController.settlement`·`Settlement`·`SettleLine`, 반품 처리기 셋, `RefundFixture.returnRow(f, orderId, status, fault, feePolicy, feeAmount, itemId, quantity)`(SQL 로 반품 행과 주문 상태를 함께 만든다 — M-4·P3H-10 만 쓴다)

**돈을 쓴다** — 시험마다 끝에 `ledgerHolds` 를 부른다(Global Constraints 의 예외 하나).

- [ ] **Step 1: `ledgerHolds` 넓힘(해석 3)** — 넓힌 뒤 3-G 세 클래스가 그대로 Green 인지 본다: `-Dtest='RefundRequestApiTest,RefundSendApiTest,RefundCloseApiTest'`.
- [ ] **Step 2: 실패하는 시험 — `ReturnSettleApiTest`**(반품은 P-511 API 로 만든다. SQL 로 만드는 것은 표시한 둘만)
  - 수거 확인 P3H-4
    - `P3H_4_구매자_deduct_3000_은_스냅샷_판매자는_0_separate_는_그대로`: 응답과 행을 보고, 주문은 `return_collected` 다.
    - `P3H_4_deduct_배송비가_몫_이상이면_422_반품_주문_그대로_separate_는_200`: 문구에 「거부」가 없다(`doesNotContain("거부")`).
    - `P3H_4_fault_없음_x_는_422`
    - `P3H_4_기록이_실패하면_수거_확인도_되돌린다`(3-C `기록이_실패하면…` 꼴)
  - `P3H_5_수거_뒤_A512_를_deduct_9000_으로_바꿔도_스냅샷_3000_으로_정산`
  - P3H-6
    - `P3H_6_requested_정산은_409_수거_확인_후에_문구_환불_행_선점_PG_0`: 글자까지 단언한다(V1). `FakeGateway.CANCELS` 가 그대로다.
    - `P3H_6_A506_반품_상태에서_refunded_로는_422`
    - `P3H_6_같은_반품의_정산_둘은_하나만_PG_1회`(원시 연결 + `awaitLockWaiters(2)`)
    - `P3H_6_같은_반품의_수거_확인과_거부는_하나만`
  - 금액 P3H-7(스펙 손셈 그대로)
    - `P3H_7_a_net_10000_n_3_에서_P507_1개_뒤_2개_반품_deduct_3667_separate_6667_seller_6667`
    - `P3H_7_b_반품_1개_정산_뒤_남은_1개_P507_은_5000_합_10000`(V4)
    - `P3H_7_c_품목_둘_net_7000_과_0_은_refund_items_둘_환불_7000`
    - `P3H_7_d_net_0_만이면_0원_환불_행이_zero_로_done`
  - P3H-8
    - `P3H_8_Done_이면_남은_품목_있으면_delivered_전_품목이면_refunded`
    - `P3H_8_불명이면_delivered_와_sent`(V9)
    - `P3H_8_가상계좌는_virtual_account_설정_꺼짐은_disabled_환불_requested`
    - `P3H_8_배송비가_몫_이상인_collected_정산은_500_되돌림`(`returnRow` 로 만든다, M-4)
      - 반품은 `collected`, 환불 행은 0개다.
      - `settled_quantity`·`refunded_amount` 는 그대로다.
    - `P3H_8_작업_로그는_정산_요약과_send_실행_1`: 해석 5 의 행 수, 요약 글자는 「고정 문구」 표다.
  - 권한 P3H-9
    - `P3H_9_order_return_만이면_수거_거부는_되고_정산은_403_쓴_것_없음`(V8)
    - `P3H_9_order_refund_만이면_수거_403`
    - `P3H_9_재인증_없으면_정산_403`
  - P3H-10(Ruling 1)
    - `P3H_10_반품_환불_거부는_409`(V10)
    - `P3H_10_반품_중_P507_거부는_409_장부_그대로_정산_뒤는_204`(V13 — `returnRow` 로 `return_requested`·`return_collected` 둘)
    - `P3H_10_카드_반품_환불_requested_직접_돌려줌_200_direct_14일_안_sent_는_409`
  - P3H-11
    - `P3H_11_거부는_rejected_와_delivered_delivered_at_그대로_로그_다시_요청_201`
    - `P3H_11_collected_거부_409_사유_없음_422`
  - `P3H_14_반품_환불의_cancelReason_은_반품_환불`(`CANCEL_ARGS` 의 둘째 값). `RefundsTest.P3G_12_…` 는 그대로 Green 이다.
  - `P3H_15_수거_거부_정산은_CSRF_없으면_403_상태_그대로`
- [ ] **Step 3: 구현**
  - `ReturnController`: 스펙 2.3·2.4 차례 그대로다. 정산 ④ 는 `settlement`, ⑬ 은 `send(orderNo, refundId, "requested", actor, ip)`(해석 5)다. 응답의 `refund.result` 는 `send` 의 `result` 다.
  - `Refunds.reject`
    - `SELECT status` 를 `SELECT status, kind` 로 바꾼다.
    - 주문 `cancelled` → `NO_REJECT`(그대로)
    - 주문 `return_requested`·`return_collected` → `RETURN_OPEN`
    - `kind = return` → `NO_REJECT_RETURN`
  - `Refunds.resolve` ⓑ 조건: `!r.va() && !cancelled && !"return".equals(r.kind())` 면 `DIRECT_ONLY`.
  - `cancelReason`: 「고정 문구」 표.
- [ ] **Step 4: Green** — 같은 `-Dtest` 에 `ReturnRequestApiTest,RefundRequestApiTest,RefundSendApiTest,RefundCloseApiTest,RefundsTest,ReauthTargetsTest,OpenApiFileTest` 를 더해 돌리고 `npm run gen:api` 한다.
- [ ] **Step 5: 변이** — V1·V2·V4·V5·V6·V7·V8·V9·V10·V13(표).
- [ ] **Step 6: 커밋** — `반품 2: 수거 확인(귀책·배송비 스냅샷, 배송비 ≥ 몫이면 422)·거부·정산(3-G 금액 식과 품목 몫, 늘 delivered 로 — refunded 는 3-G 종료 판정만, order.refund + 재인증), 반품 환불과 반품 중의 3-G 거부 409·반품 환불 직접 돌려줌`

### Task 3: P-502·A-505 반품 칸·백엔드 전체 (스펙 PH-17, P3H-13)

**Files:**
- Modify
  - `commerce/orderview/OrderParts.java`, `commerce/order/OrdersController.java`, `commerce/orderview/AdminOrdersController.java`
  - 시험: `OrdersApiTest`, `AdminOrdersApiTest`, `OpenApiFileTest`(칸 집합·nullable)
  - `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: `ReturnController.settlement`, `PolicyController.returnFee`
- Produces: `ReturnView`·`ReturnItemView`·`OrderParts.returns`, `MyOrder.returns`, `AdminOrder.returns`·`returnFee`

- [ ] **Step 1: 실패하는 시험**
  - `P3H_13_P502_와_A505_returns_칸_집합_비회원_가림_PF8_그대로`
  - `P3H_13_collected_의_refund_amount_는_이어서_정산한_환불액`: P3H-7 ⓐ 의 셋(3,667·6,667·6,667) — 읽은 값 = 정산 응답 `refund.amount`. 끝에서 `ledgerHolds` 를 부른다.
  - `P3H_13_requested_settled_rejected_는_refund_amount_null`, `settled` 는 `refund_id` 가 그 환불이다.
  - `P3H_13_A505_return_fee_는_A512_지금_값`: 바꾼 뒤 다시 읽는다.
  - `P3H_13_다른_주문의_반품은_없다_refunds_kind_return_의_items_는_반품_품목`
- [ ] **Step 2: 구현** — 행 질의 하나와 품목 질의 하나(`return_id = ANY(?)`)로 읽는다. `collected` 행만 `settlement(jdbc, id, fee_policy, fee_amount).amount()` 다. `refund_id` 는 `refunds.return_id` 로 잇는다.
- [ ] **Step 3: Green** — 같은 `-Dtest` 에 `CmsOrdersModeTest,ReturnSettleApiTest,OpenApiFileTest` 를 더해 돌리고 `npm run gen:api` 한다.
- [ ] **Step 4: 백엔드 전체 한 번** — `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test`.
  - 실패가 해석 1 표 밖이면 멈춰 보고한다.
  - 통과 수(surefire 보고서로 셈)를 ledger 에 적는다.
- [ ] **Step 5: 커밋** — `반품 3: 주문 상세(P-502)·관리 상세(A-505)에 반품 내역 — 수거 확인한 반품은 정산과 같은 함수로 셈한 환불 예정액, 관리에는 지금의 반품 배송비 정책`

---

## 프런트(Task 4~5)

### Task 4: 손님 화면 — 반품 요청·반품 내역 (스펙 5절 쇼핑몰, P3H-16(손님), 해석 7·8)

**Files:**
- Modify
  - `src/front/src/features/storefront/OrderDetail.tsx`(+`.test.tsx`)
  - `src/front/src/shared/lib/orderStatus.ts`(+`.test.ts`)

**Interfaces:**
- Consumes: `MyOrder.returns`, P-511, `ConfirmButton`, `useSave`
- Produces: `REFUND_KIND.return = "반품 환불"`, `RETURN_STATUS = { requested: "접수", collected: "수거 확인", settled: "환불로 넘김", rejected: "거부" }`

- [ ] **Step 1: M-6 다시 확인** — `grep -n "reduce\|\.amount" src/features/storefront/*.tsx` 가 해석 7 과 같은지 본다. 다르면 멈춰 보고한다.
- [ ] **Step 2: 실패하는 시험**
  - `orderStatus.test`: `REFUND_KIND` 항목 셋, `RETURN_STATUS` 항목 넷(정확히).
  - `OrderDetail.test`
    - delivered 면 「반품 요청」 단추가 있고 폼이 열린다.
      - 품목마다 0~남은 수량이고, 남은 수량이 없으면 문구만 보인다.
      - 사유는 필수다. 확인 대화 글자는 해석 8 이다.
    - 보낸 본문이 `{items: [{order_item_id, quantity}], reason}` 이고 `request_key`·금액 칸이 없다. 성공 알림 뒤 주문을 다시 읽는다.
    - 409(기간·구매확정) 문구를 그대로 보인다.
    - `delivered` 가 아니면(`return_requested` 포함) 「반품 요청」이 없다.
    - 「반품 내역」
      - 상태 이름 넷과 품목·사유·거부 사유를 그린다.
      - `deduct` 면 「반품 배송비 3,000원을 빼고 환불합니다」, `separate` 면 「반품 배송비 3,000원은 따로 받습니다」, 판매자 귀책·`requested` 면 배송비 줄이 없다.
      - `refund_id` 가 있으면 그 환불의 `refundLabel` 을 보인다.
    - 「취소·환불 내역」 종류에 「반품 환불」이 보인다.
- [ ] **Step 3: 구현** — 해석 8. 모든 값은 글자로 그린다.
- [ ] **Step 4: Green** — `npx vitest run src/features/storefront src/shared/lib/orderStatus.test.ts` 와 `npm run typecheck`.
- [ ] **Step 5: 커밋** — `반품 4: 쇼핑몰 주문 상세에 반품 요청(부분 환불 폼을 넓힘)과 반품 내역(상태·배송비 줄·환불 상태), 「반품 환불」 이름표`

### Task 5: 관리 화면 — 「반품」 구역·환불 행 거부 숨김·A-512 칸 (스펙 5절 관리, P3H-16(관리), I-2·I-3·I-4, Review Focus 5)

**Files:**
- Modify
  - `src/front/src/features/admin/shop/OrderPage.tsx`(+`.test.tsx`)
  - `src/front/src/features/admin/shop/PolicyPage.tsx`(+`.test.tsx`)
  - `src/front/src/features/admin/OplogPage.tsx`(+`.test.tsx`)

**Interfaces:**
- Consumes: `AdminOrder.returns`·`return_fee`, 반품 처리기 셋, `RETURN_STATUS`, `ConfirmButton`(`ask`·`description` 이 재인증 대화에도 남는다 — `confirm.tsx:53`)
- Produces: `OrderPage` 의 `ReturnSection`(같은 파일), `RefundActions` 에 `returning: boolean`(주문이 `return_requested`·`return_collected`)

- [ ] **Step 1: 실패하는 시험**
  - `OrderPage.test`
    - 「반품」 구역 행: 상태·품목·사유·귀책·배송비 스냅샷, `collected` 면 「환불 예정 3,667원」.
    - 「수거 확인」: 귀책을 고르면 확인 대화가 열린다.
      - 구매자·`deduct` 3000: 「귀책: 구매자 — 반품 배송비 3,000원을 환불에서 뺍니다」
      - 구매자·`separate`: 「… 따로 받습니다」
      - 판매자: 「귀책: 판매자 — 반품 배송비 없음」
      - 보낸 본문은 `{fault}` 다. 422 문구가 보인다.
    - 「거부」: 사유 칸, 보낸 본문 `{reason}`, 422 가 칸 옆에 보인다.
    - 「환불 확정」: 확인 대화 설명에 `refund_amount` 가 보이고, 403 reauth 면 같은 대화에 비밀번호 칸이 생기고 설명이 남는다. 성공하면 `result` 문구(3-G `resultText`)가 보인다.
    - 단추 조건
      - `order.return` 이 없으면 구역에 단추가 없다.
      - 「환불 확정」은 `order.refund` 도 있어야 한다.
      - `site.type` 이 `cms` 면 단추가 없다.
    - **I-4**
      - 주문이 `return_requested`·`return_collected` 면 모든 환불 행에 「거부」가 없다.
      - `kind = return` 행은 `delivered` 에서도 「거부」가 없고, 확인란을 고르면 「직접 돌려줌」이 있다.
  - `PolicyPage.test`
    - 칸 여섯이다.
    - 클라이언트 검사: 자동 확정 1~90, 반품 기간 1~89, 금액 0~MAX.
    - 방식은 고르기 둘(「환불에서 뺌」·「따로 받음」)이다.
    - 서버 422 `errors.order_return_days` 가 반품 기간 칸 아래에 뜬다.
  - `OplogPage.test`: `order.return` 이름표가 「반품」이다.
- [ ] **Step 2: 구현**
  - `RefundActions`
    - 거부는 `r.status === "requested" && !cancelled && !returning && r.kind !== "return"` 일 때만 보인다.
    - `directable` 의 `cancelled` 를 `(cancelled || r.kind === "return")` 로 바꾼다.
  - 동작이 성공하거나 409 면 `["shop", "admin", "order", orderNo]` 를 무효화한다.
- [ ] **Step 3: Green** — `npx vitest run src/features/admin` 와 `npm run typecheck`.
- [ ] **Step 4: 커밋** — `반품 5: 관리 주문 상세의 반품 구역(수거 확인 — 귀책·배송비 확인 대화, 거부, 환불 확정 — 환불 예정액과 재인증), 반품 중·반품 환불의 거부 숨김, A-512 반품 칸 셋, 작업 로그 이름표`

---

## 마감(Task 6)

### Task 6: ▶ E2E·빌드 예산·문서·전체 시험 (스펙 P3H-16(E2E), 5절 예산, 7.4, 최종 보고 항목)

**Files:**
- Create: `src/front/e2e/shop-returns.spec.ts`
- Modify
  - `docs/decisions.md`(「Phase 3-H1 구현 결과」 절)
  - `docs/appendix-a.md`(FR-617), `docs/appendix-b.md`(P-511, P-513 「P-502 에 흡수」, A-511 「A-505 에 흡수 — 반품만, 교환은 3-H2」, A-512 반품 칸)
  - 스펙 결과 줄(P3H 마다 「결과(3-H1)」, 8절 실측 결과), 개요 3-H 절 결과 줄

**Interfaces:**
- Consumes: 모든 Task, `e2e/stack.ts`, `shop-refunds.spec.ts` 의 SQL 주문·승인 결제 꼴
- Produces: 결정 문서 절

- [ ] **Step 1: E2E `shop-returns.spec`** — 결제 설정이 꺼진 스택이라 PG 왕복이 없다.
  - SQL 로 `delivered` 주문(`delivered_at = now()`, 품목 하나)과 승인 결제(`tpay-FAKE-…`)를 넣고, A-512 는 `deduct 3000` 으로 둔다.
  - 손님 「반품 요청」 → 「반품 내역」에 「접수」·주문 「반품접수」가 보인다.
  - 관리자 「수거 확인」(구매자) → 대화 문구를 거쳐 「환불 예정」이 보인다.
  - 「환불 확정」(재인증) → `disabled` 문구와 환불 행 「접수」가 보인다. 「거부」 단추는 없다.
  - 「직접 돌려줌」(확인란·사유·재인증) → 손님 화면에 「반품 환불 · 직접 송금으로 환불됨」·「환불로 넘김」·주문 「환불」이 보인다(전 품목 — PG-15. ⓑ 도 `Write.commit` 이 `done` 이면 `close` 를 부른다 — `Refunds.java:596-597`, 확인).
  - 320px 에서 넘침이 없다.
  - jar 를 먼저 빌드하고 그 spec 만 돌린다 → Green.
- [ ] **Step 2: 빌드 예산** — `cd src/front && nice -n 19 npm run build`, 「larger than 500 kB」 0줄을 확인한다.
  - 기준선과 견줄 예산(추정 — 스펙 5절 + 이 계획): `storefront` +3, `shop` +3, `won` +0.3(이름표), `AdminGate` +0.05(작업 로그 이름표 하나 — 3-G 가 0 을 넘긴 까닭과 같다), `index` 0 kB.
  - **넘으면 멈추고 주 세션에 보고한다.**
- [ ] **Step 3: 전체** — `nice -n 19 mise run test`(셸 + 백엔드 + 프런트)와 `nice -n 19 mise run e2e` 를 돌린다. 숫자를 기준선과 견주고 E2E 컨테이너 잔여가 0 인지 본다.
- [ ] **Step 4: 문서** — 결정 문서 절(3-G 절 꼴)에 다음을 적는다.
  - 커밋 표, 바뀐 기존 시험(해석 1), 실측 결과, 묶음 표
  - 「사용자 확인 전 — 최종 보고 항목」: 스펙 그대로 + 이 계획의 해석 2(패키지 접근)·5(`send` 에 admin)·9(V11 글자)
  - **미실행**: 실제 토스 취소 왕복(3-G 8.4 그대로), 메모리 측정
  - 부록 A·B·개요 결과 줄
- [ ] **Step 5: 커밋** — `반품 6: E2E shop-returns.spec(반품 요청 → 수거 확인 → 환불 확정 → 직접 돌려줌), 빌드 묶음 크기, 3-H1 구현 결과·부록 A·B·스펙 결과 줄`

---

## 변이 번호 표 (스펙 7.2 — 열셋)

| # | Task | 변이 | Red 시험 |
|---|---|---|---|
| V1 | 2 | settle 의 `collected` 검사를 지우고 비교-교환 술어가 `requested` 도 받게 | `P3H_6_requested_정산은_409…`(글자·환불 행 0 — 둑 `returns_snapshot_check` 로 500 이 된다) |
| V2 | 2 | settle 이 A-512 를 다시 읽음 | `P3H_5_…` |
| V3 | 1 | P-511 상태 검사와 `returns_order_open_key` 를 지움 | `P3H_3_같은_주문의_P511_둘은…`(`move` false → 500) |
| V4 | 2 | 반품 환불이 `refund_items` 를 만들지 않음 | `P3H_7_b_…`(+`ledgerHolds`) |
| V5 | 2 | `separate` 도 배송비를 뺌 / `deduct` 를 안 뺌 | `P3H_7_a_…` |
| V6 | 2 | `seller` 인데 설정 배송비를 옮김 | `P3H_4_구매자_deduct_3000…`(DB 23514 → 500) |
| V7 | 2 | 수거 확인의 배송비 ≥ 몫 검사를 지움 | `P3H_4_deduct_배송비가_몫_이상이면_422…` |
| V8 | 2 | `covers(ORDER_REFUND)` 를 지움 | `P3H_9_order_return_만이면…` |
| V9 | 2 | 전 품목이면 정산에서 곧바로 `refunded` | `P3H_8_불명이면_delivered_와_sent` |
| V10 | 2 | 반품 환불 `reject` 허용 | `P3H_10_반품_환불_거부는_409` |
| V11 | 1 | 기간 비교를 지움 / `days + 1`(해석 9) | `P3H_2_기간은_DB_시계…` |
| V12 | 1 | 교차 검사를 지움 | `P3H_12_교차_검사는…` |
| V13 | 2 | 반품 중 3-G 거부 허용(`RETURN_OPEN` 삭제) | `P3H_10_반품_중_P507_거부는_409…` |

- Task 별: 1 셋(V3·V11·V12), 2 열(V1·V2·V4~V10·V13), 3~6 없음(칸·화면).

## 완료 기준 대조표 (스펙 7.1)

| P3H | Task | P3H | Task |
|---|---|---|---|
| 1 | 1 | 9 | 2 |
| 2 | 1 | 10 | 2 |
| 3 (②) | 1 | 11 | 2 |
| 4 | 2 | 12 | 1(API·`AutoConfirm`)·5(화면) |
| 5 (④) | 2 | 13 | 3 |
| 6 (①) | 2 | 14 | 2 |
| 7 | 2·3(`refund_amount`) | 15 | 1(P-511)·2(셋) |
| 8 | 2 | 16 | 4·5·6 |

## 묶음 경계와 PR 경계

- PR 은 하나다(`feat/phase3h-returns`, V28). 커밋 여섯 + 보정.
- 백엔드 Task 1~3 은 차례가 있다. 2 는 1 의 반품 행·`returnFee` 를 쓰고, 3 은 2 의 `settlement` 를 쓴다.
- 프런트 Task 4·5 는 Task 3 의 `schema.d.ts` 위에서 한다. 5 는 4 의 `RETURN_STATUS` 를 쓴다.
- Task 2 가 크다(처리기 셋·3-G 넓힘·시험 서른 안팎). 3-G 넓힘만 떼면 `RETURN_OPEN`·`NO_REJECT_RETURN` 을 만드는 상태(반품)가 없어 시험을 쓸 수 없다.

## 자체 검토

1. **스펙 덮기**
   - PH-1·2·3·4·13·15 → Task 1, PH-5~12·14·16 → Task 2, PH-17 → Task 3·4·5
   - 2.6 의 길은 P3H-8(`disabled`·`virtual_account`)·P3H-10(직접 확인)이 덮는다.
   - 2.7 의 1·3 → P3H-2·3, 4·5 → P3H-6 경쟁 둘, 6 → P3H-5, 7 은 3-G `busy` 그대로(Task 2 Green 범위), 8 은 시험하지 않는다(3-G 종료 판정 그대로 — 결정 문서에 적는다), 9·9a → P3H-10, 10 → P3H-9, 11 → P3H-2·13, 12 → P3H-2.
   - 6절 보안 행은 P3H-1·2·4·6·9·14·15 다.
   - 12.3 미룸 1~6 은 결정 문서 「최종 보고 항목」(Task 6)이 맡는다.
2. **이름 대조**
   - 새 레코드 아홉이 `openapi.json` 과 겹치지 않는다(확인).
   - 아래 이름이 Task 사이에 같은 글자다: `ReturnController.settlement`·`Settlement`·`SettleLine`, `PolicyController.returnDays`·`returnFee`·`ReturnFee`, `RefundFixture.returnRow`·`ledgerHolds`, `RETURN_OPEN`·`NO_REJECT_RETURN`, `RETURN_STATUS`, `returning`.
3. **바뀌는 기존 시험**: 해석 1 표뿐이다. 표 밖이 깨지면 멈춘다.
4. **Review Focus**: 다섯 모두 소유 Task 의 시험 이름이 있다.
5. **스펙과 달라진 곳**(보고 대상)
   - 해석 2: 여는 접근 넷과 `orderview → payment` import.
   - 해석 3: `ledgerHolds` 를 Task 2 에서 넓힌다.
   - 해석 5: 정산 뒤 `send` 에 admin 을 넘긴다.
   - 해석 9: V11 글자.
   - 2.7 #8 을 시험하지 않는다.
