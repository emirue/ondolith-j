# Phase 3-H3 교환 뒤 부분 반품 — 원래·교환 수량 나눔(V31, RX-3) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 교환한 품목을 일부만 반품해도 그 단위가 낸 몫만큼 환불한다.
- 손님 반품 요청(P-511)이 품목마다 원래 옵션·교환 옵션 수량을 나눠 받는다. 교환 옵션 수량을 보내지 않으면 서버가 「교환 단위 먼저」로 정한다.
- 몫 식이 교환 차액 환불을 교환 단위에만 나눠 뺀다. 부분 환불(P-507·A-507)은 입력이 그대로이고 서버가 교환 단위 먼저로 정한다.
- 주문 상세가 줄마다 교환 남은 수·교환 옵션 글자를, 반품 내역이 교환품 수를 보인다.

**Architecture:**
- 마이그레이션은 `V31__return_split.sql` 하나다(스펙 5절 SQL 그대로). **새 의존성 없음. 새 클래스 없음.**
- 고치는 백엔드 코드
  - `Refunds`: 넷을 읽는 질의 `LEDGER`·레코드 `Ledger`·`ledger(…)`·6인자 `amount`. 5인자 `amount` 는 위임만 하고 `LIVE` 는 그대로다(SP-7 — `ExchangeController` 를 고치지 않는다). `request` 가 e 를 정해 적는다.
  - `ReturnController`: `ReturnItemInput`, P-511 의 생략 규칙·검사·INSERT, `settlement` 의 e, 정산 INSERT 의 e.
  - `OrderParts`: `OrderLine`·`ReturnItemView` 칸 둘씩과 질의 둘.
- 프런트: `shared/lib/orderStatus.ts` 의 `returnItemLines`, storefront `OrderDetail`(반품 폼 칸 둘·부분 환불 안내·내역), shop `OrderPage`(내역·대조 안내).

**Tech Stack:** 3-H2b 와 같고 판을 바꾸지 않는다.

**Spec:** `docs/superpowers/specs/2026-12-14-phase3h3-split-return-design.md`(검토 반영 확정본)
- 결정 SP-1~10, 식 3.1, 생략 손셈 3.6, 데이터 5절, API·화면 6절, 시험 7절, 사용자 확인 9절.
- 3-H2a·3-H2b 계획의 「정한 것」(이름·문구·SQL)은 그대로 쓴다.
- Task 에이전트는 실행 세션이 준 지침 파일과 ledger 를 먼저 읽는다.

**메모리 측정은 Phase 3 끝에 한 번 한다.** 이 계획에 측정 Task 는 없다.

## Global Constraints

**이어받는 것**: 3-H2b 계획(`docs/superpowers/plans/2026-12-18-phase3h2b-diff-payment.md`) Global Constraints 를 따른다. 다른 곳은 아래 굵은 글자다.
- `rm` 금지(임시 파일은 저장소 밖 scratchpad 에 두고 지우지 않는다).
- **변이 원복은 cp + cmp 다**(`git restore` 를 쓰지 않는다).
  1. `cp <파일> "$SCRATCH/<파일 이름>.orig"`(`$SCRATCH` 는 실행 세션의 scratchpad — 저장소 밖)
  2. 변이 → 그 시험만 돌려 Red 확인
  3. `cp "$SCRATCH/<파일 이름>.orig" <파일>` → `cmp <파일> "$SCRATCH/<파일 이름>.orig"` 가 0
  4. `git diff --stat` 이 변이 전과 같다
- E2E 는 로컬에서 돌리지 않는다(`npm run typecheck` 로 컴파일만). 실행은 PR CI(push 는 사용자 승인 뒤).
- 명령: 백엔드 `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test -Dtest='<클래스,…>'`, 프런트 `cd src/front && nice -n 19 npx vitest run <경로>`·`npm run typecheck`·`npm run gen:api`.
- 「스펙 해석 1」 표 밖의 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.
- 돈을 쓰는 통합 시험은 끝마다 `RefundFixture.ledgerHolds(f, orderId)` 를 부른다.
- 커밋 전 `bash scripts/check-public.sh <바뀐 파일>` exit 0, push 하지 않는다. Task 보고는 10줄 이내다.
- 커밋 메시지는 Task 마다 적힌 `나눔 N: …` 이고, 끝에 빈 줄과 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>` 을 붙인다.
- 변이는 「변이 번호 표」(스펙 7.2)에만 건다.
- **백엔드 전체 시험은 Task 2 끝에 한 번이다.** Task 1 은 `exchangeRow`·`diffPending` 을 부르는 클래스까지만 돌린다(스펙 7.4-4).
- **결정 문서 「Phase 3-H3 구현 결과」 절은 「사용자 확인 항목」과 「미실행」 둘만** 적는다. 실측은 스펙 7.4 의 결과 줄, 변이·묶음 크기는 Task 보고에 적는다.
- **`docs/decisions.md` 는 통째로 읽지 않는다**(7천 줄이 넘는다). `grep -n '^## '` 로 절을 찾아 그 절만 읽는다.
- 사용자 확인 항목(스펙 9절 — RX-11~14, 생략 규칙, Δ 0·양수 교환의 나눔)에 닿는 새 판단이 생기면 멈춰 보고한다.
- **브랜치는 `feat/phase3h3-waive-split-return` 이다.** 차액 면제(`ece0dfc`, 교환 보완 1)와 같은 PR 로 올라간다. rebase·reset 하지 않는다.

### 3-H3 에서 정한 것

**타입**(새 이름은 `openapi.json` 에 없다 — `ReturnItemInput` 은 Task 1 이 확인)
- `Refunds`(package-private)
  - `record Ledger(long live, long c, int exchanged, int sx)` — 스펙 3.1 의 L·c·x·sx.
  - `static Ledger ledger(JdbcClient jdbc, UUID itemId)` — `LEDGER`(스펙 3.1 SQL 그대로, 인자는 품목 id 둘)를 한 번 읽는다. 부르는 곳은 셋이다: `Refunds.request`, `ReturnController.request`, `ReturnController.settlement`.
  - `static long amount(long net, int n, int settled, int q, int e, Ledger l)` — 스펙 SP-3. `l.exchanged() == 0` 이면 c 항은 0 이다.
  - 5인자 `amount(net, n, settled, q, live)` 의 몸은 `return amount(net, n, settled, q, 0, new Ledger(live, 0, 0, 0));` 한 줄이다. `LIVE` 와 `ExchangeController` 는 그대로다.
- `ReturnController`
  - `record ReturnItemInput(UUID orderItemId, Integer quantity, @Schema(nullable = true) Integer exchangedQuantity)`
  - `record ReturnInput(List<ReturnItemInput> items, String reason)`
  - `public record SettleLine(UUID orderItemId, int quantity, int exchangedQuantity, long amount)`(쓰는 곳은 이 클래스뿐 — 확인)
  - `private record Share(…, int q, int e)` — `ri.exchanged_quantity AS e` 를 더 읽는다.
- `OrderParts`(Task 2)
  - `OrderLine` 끝에 `int exchangedLeft, @Schema(nullable = true) String exchangedOptionLabel`
  - `ReturnItemView` 끝에 `int exchangedQuantity, @Schema(nullable = true) String exchangedOptionLabel`
- 시험 도우미(`static`)
  - `ReturnRequestApiTest.askSplit(TestHttp http, Placed p, String reason, UUID item, int quantity, int exchanged)` — 본문 `{items: [{order_item_id, quantity, exchanged_quantity}], reason}`. 기존 `ask` 는 그대로다(칸 없음 = 생략 경로).
  - `ExchangeCompleteApiTest.settledReturn(Member m, Placed p, UUID item, int quantity, int exchanged)` — 기존 3인자 `settledReturn` 은 그대로다(생략 경로).
- 프런트(Task 3): `orderStatus.ts` 에 `returnItemLines(it: { product_name?: string; option_label?: string; quantity?: number; exchanged_quantity?: number; exchanged_option_label?: string | null }): string[]`
  - b(`exchanged_quantity`) = 0 이면 지금 글자 하나: `[product_name, option_label].filter(Boolean).join(" ") + " × q개"`.
  - b > 0 이면 a = q − b > 0 일 때 원래 줄, 이어서 `[product_name, exchanged_option_label].filter(Boolean).join(" ") + " (교환품) × b개"`.

**P-511 차례**(`ReturnController.request` — 「SQL 글자」와 함께)
1. 칸 검사(트랜잭션 전)
   - `Refunds.badItems` 는 고치지 않는다. 새 인터페이스도 만들지 않는다. `ReturnItemInput` 을 `RefundItemInput(orderItemId, quantity)` 로 옮긴 목록을 넘긴다(null 원소는 null 그대로).
   - 그것이 통과한 뒤에만 `exchangedQuantity != null && (< 0 || > quantity)` 를 보고, 어기면 `errors.items` = `Refunds.PICK` 이다.
2. 주문 잠금·상태·기간은 그대로다.
3. 품목 잠금 뒤 줄마다 `Ledger l = Refunds.ledger(jdbc, id)`, `int e = sent != null ? sent : Math.min(q, l.exchanged() - l.sx())`.
4. `e > l.exchanged() - l.sx() || q - e > (n - l.exchanged()) - (s - l.sx())` 면 422 `errors.items` = `Refunds.REMAINING`. 지금의 `q > n − s` 검사는 이 둘로 바뀐다(둘의 합이다).
5. `INSERT INTO return_items (return_id, order_item_id, quantity, exchanged_quantity) VALUES (?, ?, ?, ?)` — 정한 e 를 **늘** 적는다.

**SQL 글자**(뜻이 갈리는 곳만)
- `LEDGER` = 스펙 3.1 SQL(별칭 `xi`, 칸 `exchanged`).
- `settlement`: `SELECT …, ri.quantity AS q, ri.exchanged_quantity AS e FROM return_items ri …`, 몫은 `Refunds.amount(s.net(), s.n(), s.settled(), s.q(), s.e(), Refunds.ledger(jdbc, s.id()))`.
- 정산 INSERT: `INSERT INTO refund_items (refund_id, order_item_id, quantity, exchanged_quantity, amount) VALUES (?, ?, ?, ?, ?)`.
- `Refunds.request`: 줄마다 `Ledger l = ledger(jdbc, id)`, `int e = Math.min(q, l.exchanged() - l.sx())`, `a = amount(net, n, s, q, e, l)`. INSERT 에 e 를 더한다. 본문에 칸이 실려 와도 읽지 않는다(`RefundItemInput` 그대로).
- `OrderParts` 교환 한 줄(두 질의가 같은 글자 — 상수 하나). **집계로 읽는다**(스칼라 부질의 금지 — `AdminOrdersApiTest:230-231` 의 교환 둘):
  `LEFT JOIN LATERAL (SELECT coalesce(sum(xi.quantity), 0) AS exchanged, (array_agg(t.new_option_label ORDER BY t.created_at DESC, t.id DESC))[1] AS label FROM returns t JOIN return_items xi ON xi.return_id = t.id WHERE xi.order_item_id = i.id AND t.kind = 'exchange' AND t.status <> 'rejected') ex ON true`
- `OrderParts.lines`: `order_items i` 로 별칭을 달고, 위 LATERAL 과 `LEFT JOIN LATERAL (SELECT coalesce(sum(ri.exchanged_quantity), 0) AS sx FROM refund_items ri JOIN refunds r ON r.id = ri.refund_id WHERE ri.order_item_id = i.id AND r.status <> 'rejected') sp ON true` 를 붙인다. `ex.exchanged - sp.sx AS exchanged_left, ex.label AS exchanged_option_label`, 차례는 `ORDER BY i.created_at, i.id`.
- `RETURN_ITEMS`: 위 LATERAL 을 붙이고 `x.exchanged_quantity, ex.label AS exchanged_option_label` 를 더한다.
- `ledgerHolds`
  - 품목마다: `sx` = 살아 있는 `refund_items.exchanged_quantity` 합, `x` = 거부되지 않은 교환 수량 합(위 LATERAL 의 조건). 단언 「살아 있는 Σe ≤ x」, 「settled − Σe ≤ quantity − x」.
  - 「반품 환불 품목 = 반품 품목」 `string_agg` 두 쪽 모두 `… || ':' || quantity || ':' || exchanged_quantity`.

**고정 문구**(스펙 6절 임의값)

| 곳 | 글자 |
|---|---|
| 반품 폼 원래 칸(`exchanged_left > 0` 인 줄) | 「<상품> <원래 옵션> (남은 a개)」, a = 0 이면 「<상품> <원래 옵션> — 남은 수량이 없습니다」(지금 글자 꼴) |
| 반품 폼 교환 칸 | 「<상품> <교환 옵션> — 교환받은 옵션 (남은 b개)」 |
| 부분 환불 폼 안내(`exchanged_left > 0` 인 줄이 있을 때) | 「교환받은 옵션 수량부터 환불합니다」 |
| 반품 내역 교환품 줄 | 「<상품> <교환 옵션> (교환품) × b개」 |
| 관리 대조 안내 | 「부분 환불은 교환받은 옵션 수량부터 셈합니다. 교환품이 「원래 옵션」으로 적혀 올 수 있으니 그것만으로 거부하지 마세요」 |

## 스펙 해석(스펙이 침묵하거나 코드와 갈리는 곳)

1. **바뀌는 기존 시험**(스펙 7.3 + grep). 돈·상태 기대값은 바뀌지 않는다(스펙 3.6). 칸·판 목록만 바뀐다.

   | 시험 | Task | 까닭 |
   |---|---|---|
   | `MigrationTest` 판 목록 77행, 마지막 판 `"30"` → `"31"`(274·1316·1475·1586·1669·1724·1786행) | 1 | V31 |
   | 〃 1321행(`refund_items` 칸)·1479행(`return_items` 칸) + `exchanged_quantity` | 1 | V31 |
   | 〃 1392행(V27)·1617행(V29) `refund_items` 수량 −1 의 제약 이름 `refund_items_quantity_check` → `refund_items_exchanged_check`(Task 1 구현 때 찾음) | 1 | V31 — −1 행이 CHECK 둘을 어기고 PG 는 이름 차례로 본다. 상한(1000)은 그대로 `quantity_check` |
   | `admin/SystemApiTest` 61행 + `"31"` | 1 | V31 |
   | `OpenApiFileTest` 1090-1094행: `ReturnInput` 품목 `$ref` → `ReturnItemInput`, `ReturnItemInput` 칸 `order_item_id`·`quantity`·`exchanged_quantity`, 예시 없음 목록 + `ReturnItemInput` | 1 | SP-1 |
   | `RefundFixture.ledgerHolds` 단언 둘·비교 글자(「SQL 글자」) | 1 | P3H3-8 |
   | `OrdersApiTest` 732행(`OrderLine` + `exchanged_left`·`exchanged_option_label`)·855행(`ReturnItemView` + `exchanged_quantity`·`exchanged_option_label`) | 2 | SP-10 |
   | `AdminOrdersApiTest` 258행(`OrderLine` + 둘). 그 시험에 값 단언을 더한다 — 첫 줄(교환 둘) `exchanged_left` 2·「시험 옵션」, 둘째 줄 0·null | 2 | SP-10·집계 |
   | `OpenApiFileTest` 903-904행(`ReturnItemView` + 둘)·911-912행(`OrderLine` + 둘) | 2 | SP-10 |

   - **그대로여야 하는 것**(구현 뒤 깨지면 멈춘다 — Task 1 Step 2 의 예상 Red 둘은 구현 전의 옳은 실패다): `ExchangeCompleteApiTest` 의 `P3H2_6_도착_뒤_교환하지_않은_1개_…`(:648)·`P3H2_10_도착_뒤_P511_은_201`·`P3H2_6_도착_뒤_P507_1개는_2000`, `ExchangePayAdminApiTest.P3H2_RX2_…`(:452), `RefundsTest.P3G_2_*`·`:63`, `OrderDetail.test.tsx:214`·`:378`, `ReturnRequestApiTest` 의 칸 무시 시험(:318-335).
2. **`:648` 의 이름은 고치지 않는다.** 이 시험은 이제 e 생략 경로를 지킨다(스펙 3.6). 「원래 옵션」 명시는 `P3H3_3_1개_교환_원래_1개_5000_…`(B1)이 본다.
3. **P3H3-4·5·7·9 는 `ExchangeCompleteApiTest` 에 둔다**(교환 도우미 `arrived`·`hold` 가 그 클래스에 있다). P3H3-6 은 `ExchangePayAdminApiTest` 에 두고, `diffPending`(10,000 × 1) 대신 `placed(…, new Line(5000, 2, 0))` → `variant(…, 3000, …)` → `exchangeRow(…, "settled", item, 1, v, 3000)`(P 는 `diffPayment(…, "approved", 3000)` 를 더함)로 만든다.
4. **관리 대조 안내 조건**: `t.kind !== "exchange" && t.status === "requested" && (t.items ?? []).some((it) => it.exchanged_option_label)`. `ReturnSection` 의 행 안(동작 구역 밖)에 둔다 — `order.return` 이 없는 관리자도 본다.
5. **손님 반품 폼 본문**: `exchanged_left > 0` 인 줄은 두 칸 합이 0 보다 클 때 `{order_item_id, quantity: 합, exchanged_quantity: 교환 칸}` 을 싣는다(교환 칸 0 이어도 싣는다). 그 밖의 줄은 지금 꼴 `{order_item_id, quantity}` 다. 부분 환불 폼은 늘 지금 꼴이다.
6. **`ReturnItemView.exchanged_option_label` 은 그 줄의 교환 글자다**(e 와 무관 — 교환 행의 품목에도 실린다). 화면은 반품 행(`kind` 가 교환이 아님)에서만 쓴다.

## Review Focus

1. **돈이 손셈 표와 같다** — A1·B1·B2·B3·D·A5·B5 를 통합 시험이 그대로 본다. 시험: Task 1 `P3H3_3_*`·`P3H3_5_*`.
2. **e 를 생략한 요청은 지금과 같은 돈·같은 검사다**(검토 I-1). 기존 시험 넷이 그대로 Green 이고, 변이 V8 이 그중 둘을 Red 로 만든다. 시험: Task 1 `P3H3_2_생략하면_…`, 기존 `P3H2_10_도착_뒤_P511_은_201`.
3. **손님 폼은 교환한 줄에 0 도 싣는다** — 빼면 원래 옵션을 고른 손님의 반품이 교환 단위로 셈된다. 시험: Task 3 `P3H3_교환_칸_0_원래_칸_1_이면_exchanged_quantity_0_을_싣는다`.
4. **같은 품목에 교환 행이 둘이어도 주문 상세가 500 이 아니다**(집계). 시험: Task 2 `AdminOrdersApiTest`(:258 값 단언).
5. **겹친 부분 환불이 교환 단위를 넘겨 쓰지 않는다.** 시험: Task 1 `P3H3_9_…`, 모든 통합 시험 끝 `ledgerHolds`.

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리** — `git status` 가 깨끗하고 브랜치가 `feat/phase3h3-waive-split-return` 이다(이 계획 커밋 위).
- [ ] **Step 2: 번호·의존성** — `ls src/back/src/main/resources/db/migration | sort -V | tail -1` 이 `V30__exchange_payments.sql` 이다. `git diff main -- src/back/pom.xml src/front/package.json` 이 비어 있다.
- [ ] **Step 3: 묶음 기준값** — `cd src/front && nice -n 19 npm run build` 를 한 번 돌려 `index`·`AdminGate`·`storefront`·`shop`·`won`·`pay` kB 를 적어 둔다(Task 4 가 견준다). 차액 면제(`ece0dfc`)가 `shop` 을 바꿔 3-H2b 결과 값을 쓰지 않는다.

---

## 백엔드(Task 1~2)

### Task 1: V31·몫 식·P-511 나눔 입력·정산과 P-507 의 e·불변식 (스펙 SP-1~7·9, 3절, 5절, P3H3-1~9, V1~V8, Review Focus 1·2·5)

**Files:**
- Create: `src/back/src/main/resources/db/migration/V31__return_split.sql`
- Modify
  - `commerce/payment/Refunds.java`(`LEDGER`·`Ledger`·`ledger`·6인자 `amount`·5인자 위임·`request` 의 e)
  - `commerce/payment/ReturnController.java`(`ReturnItemInput`·`ReturnInput`·`request`·`Share`·`SettleLine`·`settlement`·정산 INSERT, P-511 422 `@ApiResponse` 설명에 「교환 옵션 수량」)
  - 시험: `RefundsTest`, `MigrationTest`, `admin/SystemApiTest`, `ReturnRequestApiTest`, `ExchangeCompleteApiTest`, `ExchangePayAdminApiTest`, `RefundFixture`, `OpenApiFileTest`
  - `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: V30, `RefundFixture.placed`·`variant`·`exchangeRow`·`diffPayment`, `ExchangeCompleteApiTest.arrived`·`settledReturn`·`hold`, `ReturnSettleApiTest.collect`·`settle`
- Produces: V31, `Refunds.Ledger`·`ledger`·`amount(6)`, `ReturnController.ReturnItemInput`, `ReturnRequestApiTest.askSplit`, `ExchangeCompleteApiTest.settledReturn(5)`

**돈을 쓴다** — 통합 시험마다 끝에 `ledgerHolds` 를 부른다.

- [ ] **Step 1: 마이그레이션 시험 먼저** — `MigrationTest.V31_나눔_칸_CHECK_둘_기본값_0`(`target("30")` 꼴)을 쓰고, 해석 1 표의 `MigrationTest`·`SystemApiTest` 행을 고친다.
  - V30 까지 올린 뒤 반품 품목·부분 환불 품목·교환 차액 환불 품목(수량 0)을 한 행씩 넣는다.
  - 끝까지 올린 뒤 셋 모두 `exchanged_quantity` 0 이다.
  - 23514 `return_items_exchanged_check`·`refund_items_exchanged_check`: −1, quantity + 1, 교환 차액 환불 행(수량 0)에 1.
  - P0001: 새 칸 UPDATE(두 표).
  - `-Dtest='MigrationTest,SystemApiTest'` 로 칸·판이 없어 Red 인지 본다. 그다음 V31 을 만들어 Green 을 본다.
- [ ] **Step 2: `ledgerHolds` 를 넓힌다**(「SQL 글자」). 지금 코드로 `-Dtest='ExchangeCompleteApiTest,ExchangePayAdminApiTest'` 를 돌린다.
  - **예상 Red 는 둘뿐이다** — e 를 적지 않는 지금 코드의 옳은 실패다.
    - `ExchangeCompleteApiTest.P3H2_6_도착_뒤_교환하지_않은_1개_…`: 「settled − Σe ≤ quantity − x」가 2 − 0 > 2 − 1.
    - `ExchangePayAdminApiTest.P3H2_RX2_…`: 같은 단언이 1 − 0 > 1 − 1.
  - 다른 것이 Red 면 멈춰 보고한다.
  - **`AdminOrdersApiTest:230-231`(같은 품목에 settled 교환 둘·Δ 0)은 부딪치지 않는다(확인).** x 2·s 0·Σe 0 이라 `0 ≤ 2`·`0 ≤ 2 − 2` 다. 그 시험(206-317행)은 `ledgerHolds` 를 부르지도 않는다(202·369·477행은 다른 시험). 위험은 Task 2 의 표시 질의뿐이고 집계로 막는다(「SQL 글자」).
- [ ] **Step 3: 실패하는 시험**(이름은 스펙 7.1 그대로)
  - `RefundsTest`: P3H3-1 셋.
    - 6인자 `amount` 는 `return 0;` 껍데기로 먼저 둬 컴파일만 되게 하고 값으로 Red 를 본다.
    - **5인자 `amount` 는 Step 5 까지 지금 몸 그대로다.** 껍데기에 위임하면 교환 완료와 기존 돈 시험이 모두 0 이 되어 엉뚱한 까닭으로 Red 가 된다.
  - `ReturnRequestApiTest`: P3H3-2 넷(`askSplit`).
  - `ExchangeCompleteApiTest`: P3H3-3 일곱, P3H3-4, P3H3-5 셋, P3H3-7, P3H3-9.
    - P3H3-9 는 `hold()` 로 품목 행을 쥔 채 P-507 둘(각 1개)을 보내고 놓는다. 「Σ 살아 있는 e」가 x 를 넘지 않고 두 금액의 합이 손셈(2,000 + 5,000)과 같다.
  - `ExchangePayAdminApiTest`: P3H3-6 둘(해석 3).
  - 해석 1 표의 Task 1 행.
- [ ] **Step 4: Red 확인** — 새 시험이 껍데기 0·422/201 차이·금액 차이로 실패하는지 본다(V31 은 Step 1 에서 만들었다).
- [ ] **Step 5: 구현** — 「3-H3 에서 정한 것」의 타입·P-511 차례·SQL 글자 그대로다. 5인자 `amount` 를 이때 한 줄 위임으로 바꾼다. `ExchangeController` 는 열지 않는다.
- [ ] **Step 6: Green** — `-Dtest='RefundsTest,MigrationTest,SystemApiTest,ReturnRequestApiTest,ReturnSettleApiTest,RefundRequestApiTest,ExchangeCompleteApiTest,ExchangeRequestApiTest,ExchangePayApiTest,ExchangePayAdminApiTest,OrdersApiTest,OrderAdminApiTest,AdminOrdersApiTest,AutoConfirmTest,ReconcileApiTest,ReauthTargetsTest,SiteTypeApiTest,ProductsApiTest,OpenApiFileTest'`(`exchangeRow`·`diffPending` 을 부르는 클래스 전부 — 스펙 7.4-4). 이어 `npm run gen:api`·`npm run typecheck`.
- [ ] **Step 7: 변이** — V1~V8(표). 원복은 Global 의 cp + cmp.
- [ ] **Step 8: 스펙 7.4 결과 줄** — 1 에 「결과(3-H3): `MigrationTest.V31_…`」, 3 에 「결과(3-H3): 통합 시험 값 = 3.4 표」, 4 에 「결과(3-H3) Task 1: 위 클래스 통과 수」.
- [ ] **Step 9: 커밋** — `나눔 1: V31 반품·환불 품목의 교환 옵션 수량, 반품 요청이 원래·교환 수량을 나눠 받음(생략하면 교환 단위 먼저), 교환 차액 환불을 교환 단위에만 나눠 빼는 몫 식, 부분 환불은 교환 단위부터`

### Task 2: 응답 칸 넷·OpenAPI·백엔드 전체 (스펙 SP-10, 6절 응답, P3H3-10 백엔드, Review Focus 4)

**Files:**
- Modify
  - `commerce/orderview/OrderParts.java`(교환 LATERAL 상수, `lines` 질의, `RETURN_ITEMS`, `OrderLine`, `ReturnItemView`)
  - 시험: `ExchangeCompleteApiTest`(P3H3-10 둘), `OrdersApiTest`, `AdminOrdersApiTest`, `OpenApiFileTest`
  - `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 1 의 V31·`askSplit`·`settledReturn(5)`, `ExchangeCompleteApiTest` 의 `delivered`·`collected`·`complete`·`ship`·`arrive`
- Produces: `OrderLine.exchangedLeft`·`exchangedOptionLabel`, `ReturnItemView.exchangedQuantity`·`exchangedOptionLabel`

- [ ] **Step 1: 실패하는 시험**(둘 다 `ExchangeCompleteApiTest` 「도착 뒤」 절 — `OrdersApiTest` 는 `commerce.order` 라 package-private 교환 도우미를 부를 수 없다)
  - `P3H3_10_P502_A505_items_의_exchanged_left_와_교환_옵션_글자_교환_없는_줄은_0_null`
    - 품목 둘(5,000 × 2·1,000 × 1)인 주문에서 첫 품목 1개를 −3,000 으로 교환한다.
    - 교환수거 동안(도착 전) 첫 줄 `exchanged_left` 가 1 인지 본다(스펙 6절).
    - 완료·송장·도착 뒤 부분 환불 1개(e 1)를 하면 첫 줄 0·교환 옵션 글자, 둘째 줄 0·null 이다.
    - A-505 도 같은 값이다.
  - `P3H3_10_반품_품목에_exchanged_quantity_와_교환_옵션_글자`(B 교환 → `askSplit` q 2·e 1 → 반품 품목 `exchanged_quantity` 1·글자. 교환 없는 주문의 반품은 0·null)
  - 해석 1 표의 Task 2 행(`AdminOrdersApiTest:258` 값 단언 포함).
- [ ] **Step 2: Red 확인**
- [ ] **Step 3: 구현** — 「SQL 글자」의 `OrderParts` 셋. `OrdersController`·`AdminOrdersController` 는 고치지 않는다(`lines`·`returns` 서명 그대로).
- [ ] **Step 4: Green** — `-Dtest='OrdersApiTest,AdminOrdersApiTest,OpenApiFileTest,ExchangeCompleteApiTest'` 를 돌리고 `npm run gen:api`·`npm run typecheck` 한다.
- [ ] **Step 5: 백엔드 전체 한 번** — `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test`.
  - 실패가 해석 1 표 밖이면 멈춰 보고한다.
  - 통과 수(surefire 보고서로 셈)를 Task 보고에 적는다.
- [ ] **Step 6: 스펙 7.4 결과 줄** — 1·4 에 「결과(3-H3): 백엔드 전체 n 클래스 m 통과」.
- [ ] **Step 7: 커밋** — `나눔 2: 주문 상세 품목 줄의 교환 남은 수·교환 옵션 글자, 반품 품목의 교환품 수(같은 품목의 교환 행이 둘이어도 집계로 읽음)`

---

## 프런트(Task 3)

### Task 3: 반품 폼 칸 둘·부분 환불 안내·내역 나눔·관리 대조 안내 (스펙 6절 화면 셋, P3H3-10 화면, Review Focus 3)

**Files:**
- Modify
  - `src/front/src/shared/lib/orderStatus.ts`(+`orderStatus.test.ts`) — `returnItemLines`
  - `src/front/src/features/storefront/OrderDetail.tsx`(+`.test.tsx`) — `RefundForm`, 반품·교환 내역
  - `src/front/src/features/admin/shop/OrderPage.tsx`(+`.test.tsx`) — `ReturnSection`

**Interfaces:**
- Consumes: Task 1·2 의 `schema.d.ts`(`ReturnItemInput`, `OrderLine`·`ReturnItemView` 새 칸)
- Produces: `returnItemLines`

- [ ] **Step 1: 실패하는 시험**
  - `orderStatus.test`: 「returnItemLines_교환품_0_이면_지금_글자_하나_a_0_이면_교환품_줄만」
  - `OrderDetail.test`(스펙 7.1 이름 넷)
    - `P3H3_반품_폼은_교환한_줄에_칸_둘_보낼_때_quantity_는_합_exchanged_quantity_는_교환_칸`: 원래 1·교환 1 → `{order_item_id, quantity: 2, exchanged_quantity: 1}`.
    - `P3H3_교환_칸_0_원래_칸_1_이면_exchanged_quantity_0_을_싣는다`(Review Focus 3)
    - `P3H3_부분_환불_폼은_칸_하나와_교환받은_옵션_수량부터_안내`: 본문에 `exchanged_quantity` 가 없다.
    - `P3H3_반품_내역은_원래_옵션과_교환품_수량을_나눠_보인다`
  - `OrderPage.test`: `P3H3_반품_구역은_원래_옵션과_교환품_수량을_나눠_보이고_접수된_반품에_대조_안내`(수거 확인된 반품·교환 없는 반품에는 안내가 없다)
- [ ] **Step 2: Red 확인**
- [ ] **Step 3: 구현**
  - `RefundForm`: kind=return 이고 `exchanged_left > 0` 인 줄만 칸 둘(고른 수는 키 `<id>`·`<id>:x` 로 따로 든다). 본문은 해석 5. 고정 문구 표의 글자.
  - 두 내역(손님·관리)의 반품 행 품목 줄은 `returnItemLines(it)` 를 `<li>` 로 그린다. 교환 행(`swap`)의 글자는 그대로다.
  - 관리 대조 안내는 해석 4.
  - 모든 값은 글자로 그린다(HTML 로 넣지 않는다).
- [ ] **Step 4: Green** — `npx vitest run src/shared src/features/storefront src/features/admin` 와 `npm run typecheck`.
- [ ] **Step 5: 커밋** — `나눔 3: 손님 반품 폼이 교환한 줄의 원래·교환 옵션 수량을 따로 받음, 부분 환불은 교환 옵션부터라는 안내, 반품 내역의 교환품 줄, 관리 대조 안내`

---

## 마감(Task 4)

### Task 4: E2E 확인·빌드 예산·프런트·셸 전체·문서 (스펙 7.1 E2E 줄, 7.3 끝 줄, 7.4-2, 9절)

**Files:**
- Modify
  - `docs/decisions.md`(새 절 「Phase 3-H3 구현 결과 (날짜)」 — 「Phase 3-H2b 구현 결과」 절 뒤)
  - `docs/appendix-b.md`(P-511 본문 `{items: [{order_item_id, quantity, exchanged_quantity?}], reason}`·폼 칸 둘, P-502·A-505 품목 줄의 새 칸)
  - `docs/superpowers/specs/2026-12-17-phase3h2-exchange-design.md`(0.2 「나중 반품·부분 환불이 그만큼 덜 준다」, PX-10 줄, RX-3 줄 — 「→ 3-H3 스펙이 (다)로 바꿨다」 한 줄씩)
  - 이 계획의 스펙(7.4 결과 줄), 개요 `2026-12-10-phase3-commerce-overview.md` 3-H 절 결과 줄

**Interfaces:**
- Consumes: 모든 Task

- [ ] **Step 1: E2E(새 시험 없음, 로컬 미실행)**
  - `grep -n '남은 1개\|× 1개\| → ' src/front/e2e/shop-returns.spec.ts src/front/e2e/shop-exchanges.spec.ts` 로 셀렉터·글자가 Task 3 뒤에도 같은 글자로 그려지는지 화면 코드와 대조한다(교환 없는 줄·교환 행은 바뀌지 않았다).
  - `npm run typecheck` 로 컴파일만 본다.
- [ ] **Step 2: 빌드 예산** — `cd src/front && nice -n 19 npm run build`, 「larger than 500 kB」 0줄. 「시작 전」 Step 3 값과 견준다.
  - 예산(추정): `storefront` +0.5, `shop` +0.5 kB. `index`·`AdminGate`·`pay`·`won` 은 0 이다.
  - `index`·`AdminGate`·`pay` 가 늘면 멈추고 주 세션에 보고한다.
  - `storefront`·`shop`·`won` 이 넘으면 멈추지 않는다. 결정 문서 「사용자 확인 항목」에 적는다(이미 사용자 확인 전 초과가 있다 — 3-H2b).
- [ ] **Step 3: 프런트·셸 전체** — 셸 `for t in tests/*.test.sh; do bash "$t" || exit 1; done`, 프런트 `cd src/front && nice -n 19 npm test && npm run typecheck`. 백엔드는 Task 2 의 결과를 쓰고 다시 돌리지 않는다.
- [ ] **Step 4: 문서**
  - 결정 문서 절에는 둘만 적는다.
    - **사용자 확인 항목**
      - 스펙 9절 전부: RX-11~14, 생략 규칙, Δ 0·양수 교환의 나눔, 결정 뒤집기(PX-10·RX-3 (가) → (다), `:648` 이름), 화면 글자.
      - **RX-3 은 (다)로 구현했다**고 적는다(「Phase 3-H2a 독립 최종 검토」의 「배포 전 반드시 답」을 닫는다).
      - 이 계획의 해석 4(관리 안내 조건)·5(손님 폼 본문)·6(`ReturnItemView` 글자).
      - 예산을 넘은 묶음, 구현 중 멈춰 보고한 판단.
    - **미실행**
      - E2E — 새 시험을 더하지 않았다. 기존 `shop-returns.spec`·`shop-exchanges.spec` 는 로컬에서 돌리지 않았고 PR CI 에서 확인한다(push 는 사용자 승인 뒤).
      - 실제 토스 취소 왕복 — 바깥 호출 금지.
      - Task 4 의 백엔드 전체 — Task 2 에서 한 번 돌렸고 그 뒤 백엔드 변경이 없다.
      - 메모리 측정 — Phase 3 끝에 한 번.
  - 부록 B·3-H2 스펙 가리킴·스펙 결과 줄·개요 결과 줄.
- [ ] **Step 5: 커밋** — `나눔 4: 3-H3 구현 결과(사용자 확인 항목·미실행), 부록 B P-511 나눔 칸, 3-H2 스펙 PX-10·RX-3 가 3-H3 를 가리킴, 결과 줄`

---

## 변이 번호 표 (스펙 7.2 — 여덟, 모두 Task 1)

| # | 변이 | Red 시험 |
|---|---|---|
| V1 | 6인자 `amount` 의 `min(net, …)` 를 뺌 | `P3H3_1_N_1274_n_4_…` |
| V2 | c 항에 e 대신 q − e | `P3H3_3_1개_교환_원래_1개_5000_…`(B1)·`P3H3_3_1개_교환_교환_1개_2000_…`(B2) |
| V3 | `LEDGER` 의 sx 만 거부된 환불 행까지 셈(sx 를 조건 없는 부질의로 따로 읽음) | `P3H3_5_P507_거부하면_…`(B5) |
| V4 | P-511 검사가 `e ≤ x`(− sx 빠짐) | `P3H3_2_교환_옵션_남은_수를_넘으면_…` |
| V5 | `LEDGER` 의 x 가 거부된 교환도 셈 | `P3H3_2_교환_없는_줄과_거부된_교환만_있는_줄의_e_1_은_422_items` |
| V6 | `Refunds.request` 의 e 를 원래 단위 먼저로(`max(0, q − (n − x − (s − sx)))`) | 기존 `P3H2_6_도착_뒤_P507_1개는_2000` |
| V7 | 정산 INSERT 가 `exchanged_quantity` 에 0 을 적음 | `P3H3_3_둘_다_교환_교환_1개씩_…`(A1 — 둘째 반품 422·`ledgerHolds`) |
| V8 | P-511 생략 기본값을 0 으로 | 기존 `P3H2_10_도착_뒤_P511_은_201`(422)·기존 `P3H2_6_도착_뒤_교환하지_않은_1개_…`(5,000)·`P3H3_2_생략하면_…` |

- V3·V5 는 같은 질의의 다른 칸이다. 하나씩 걸고 하나씩 원복한다.
- Task 별: 1 여덟, 2~4 없음(응답 칸·화면·문서).

## 완료 기준 대조표 (스펙 7.1)

| P3H3 | Task | P3H3 | Task |
|---|---|---|---|
| 1 | 1 | 6 | 1 |
| 2 | 1 | 7 | 1 |
| 3 | 1 | 8 | 1 |
| 4 | 1 | 9 | 1 |
| 5 | 1 | 10 | 2(응답)·3(화면) |

## 묶음 경계와 PR 경계

- PR 은 하나다(차액 면제 `ece0dfc` + 3-H3, V31). 커밋은 이 계획 + 넷 + 보정이다.
- 백엔드 Task 1·2 는 차례가 있다. 2 는 1 의 V31·`askSplit` 을 쓴다.
- 프런트 Task 3 은 Task 2 의 `schema.d.ts` 위에서 한다.
- Task 1 이 가장 크다(시험 스물 안팎·변이 여덟). 쪼개야 하면 P3H3-6·7·9(양수·면제·재고·경쟁)를 Task 2 앞으로 옮긴다. 식·입력·정산·불변식은 함께 둔다 — 하나만 있으면 `ledgerHolds` 가 깨진다.

## 자체 검토

1. **스펙 덮기**
   - SP-1·5 → Task 1(P-511 차례), SP-2·3 → Task 1(`LEDGER`·6인자), SP-4·6 → Task 1(`request`·정산 INSERT), SP-7 → Task 1(5인자 위임, `ExchangeController` 안 엶), SP-8 → Task 1 `P3H3_7_…`, SP-9 → Task 1 V31, SP-10 → Task 2·3.
   - 3.6(생략 손셈) → 해석 1 「그대로여야 하는 것」 + V8. 6절 화면 셋 → Task 3. 8-2(I-2) → 해석 4 관리 안내. 7.4 → Task 1·2·4 의 결과 줄.
2. **이름 대조** — 아래 이름이 Task 사이에 같은 글자다.
   - `Refunds.Ledger`·`ledger`·`LEDGER`, `ReturnController.ReturnItemInput`·`SettleLine.exchangedQuantity`
   - `OrderLine.exchangedLeft`·`exchangedOptionLabel`, `ReturnItemView.exchangedQuantity`·`exchangedOptionLabel`
   - `ReturnRequestApiTest.askSplit`, `ExchangeCompleteApiTest.settledReturn(5)`, `returnItemLines`
3. **바뀌는 기존 시험**: 해석 1 표뿐이다(grep `"30"`·`"settled_quantity")`·`"option_label", "quantity")`·`RefundItemInput"`·`order_item_id` 본문 단언). 표 밖이 깨지면 멈춘다.
4. **Review Focus**: 다섯 모두 소유 Task 에 시험 이름이 있다.
5. **스펙과 달라진 곳**: 없다(이 계획은 스펙 확정본과 같은 커밋에서 썼다). 스펙이 침묵한 곳은 해석 3~6 이다.
