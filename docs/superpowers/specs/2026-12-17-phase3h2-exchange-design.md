# Phase 3-H2 설계 — 교환·차액 결제(초안)

작성 2026-12-14, 스펙 초안(역할 에이전트), 검토 반영(I-1~5, Minor 1~6 — 11절). **사용자 확인 전.** 3-H1 스펙(`2026-12-16-phase3h-returns-design.md`) 10절의 질문 ①~⑪ 에 답한다. 원문 ondolith 는 읽기만 했다. 코드·빌드·시험은 하지 않았다 — 문서만 썼다. 3-H2a 구현 계획은 `docs/superpowers/plans/2026-12-17-phase3h2a-exchange.md`.

- **입력**: 3-H1 스펙 1·2.5·2.6·4·10·12절, 개요 3-H 절·CQ20, 원문 10 FR-608·618, 14 5절(14:150-186), 19 P-512·P-514(19:1492-1589)·A-512(19:3800-3807), 30 `payments`·`shipments`(30:1140-1150·1267-1283), 50 「반품·교환」(50:241-251), 85 BUG-01·GAP-32·GAP-43. 원문 코드는 근거로만: `internal/commerce/returns.go`(`OpenReturn`·`ConfirmPickup`·`RejectReturn`·`CompleteExchange`·`ConfirmExchangeDiff`), `stock.go`(`Reserve`·`Release`), `queries/returns.sql`.
- **토스**: 공식 문서 두 곳만 읽었다(api-guide·integration-widget — context7, error-codes — docs.tosspayments.com). `api.tosspayments.com` 은 부르지 않았다.
- **표기**: 3-H1 과 같다(「확인」 = 파일을 직접 연 사실, 「추정」, 「임의값」). 원문 `NN:줄` = 원문 `docs/NN-*.md`. **번호**: 결정 `PX-n`, 완료 기준 `P3H2-n`, 사용자 확인 전 `RX-n`, 변이 `Vn`, 마이그레이션 「V29」.

---

## 0. 나눔·범위

### 0.1 나눔 — 둘로 나눈다(확정)

| 단계 | 범위 | Task | 마이그레이션 |
|---|---|---|---|
| **3-H2a 교환** | P-512(고를 조합·요청), 재고 예약·해제, A-511 교환 수거·거부·완료(Δ ≤ 0 — 음수면 차액 환불), 교환 송장, `exchange_shipped → delivered`, P-502·A-505 칸(`kind`·`new_option_label`·`price_difference`·`shipments[].kind`) | 일곱(7절) | V29(4.1) |
| **3-H2b 차액 결제** | P-514 준비·승인, 「다시 확인」(손님·관리), 「차액 직접 받음」, 차액 미납 표시·A-512 칸, 결제 입구·성공 경로, A-508 대사의 차액 결제 행(I-3), P-502·A-505 `diff_payment`·`unpaid_days`·미환불 문구(I-5) | 넷(7절) | V30(4.2) |

- **까닭**: 합치면 Task 열하나로 8을 넘는다. 이음매는 P-514 다 — 3-H2b 만 3-D·3-E 의 결제 경로(`PaymentController` 판정·`ReconcileController`·결제 입구 `pay.html`·성공 화면)를 다시 연다. 3-H2a 는 3-G `Refunds.send` 만 지난다.
- **3-H2a 동안 Δ > 0 을 세 곳에서 막는다**(나갈 길 없는 `exchange_payment_pending` 을 만들지 않는다). 3-H2b 가 세 곳을 모두 지운다.
  - P-512: 422 「더 비싼 옵션으로의 교환은 아직 받지 않습니다」.
  - complete(I-1): 409 「더 비싼 옵션으로의 교환은 아직 처리할 수 없습니다」 — API 로는 생기지 않고 SQL 로 만든 행에 대한 둑이다. 주문·교환·결제·환불 행 모두 그대로다.
  - 화면(I-2): 고를 조합 가운데 `unit_difference > 0` 은 고를 수 없고, 옆에 P-512 422 와 같은 글자를 보인다.
- **번호**: 3-J 후보는 V31.
- **버린 안**: 한 PR — 검토 단위가 3-D·3-E 까지 커진다(3-H1 0.1 과 같은 까닭).

### 0.2 목표

- 손님은 배송완료 주문의 **품목 하나**를 같은 상품의 다른 조합으로 바꿔 달라고 요청한다. 요청 때 새 조합 재고를 잡고 차액을 셈해 적는다. 거부되면 재고를 푼다.
- 수거 뒤 관리자가 「교환 완료」를 누르면 차액이 0 이면 발송, 음수면 품목 몫 안에서 환불하고 발송, 양수면 손님이 P-514 로 낸 뒤 발송한다.
- 돌려준 차액은 그 품목의 장부(`refund_items`)에 남아 나중 반품·부분 환불이 그만큼 덜 준다(개요 ⑥). → 3-H3 스펙(`2026-12-14-phase3h3-split-return-design.md`)이 (다)로 바꿨다 — 교환 옵션 단위의 반품·부분 환불에서만 뺀다.

### 0.3 범위 밖

- 손님의 교환 철회(원문에 경로 없음 — 관리자가 거부), 교환 배송비(RX-4), 양수 차액의 환불(RX-2), 「A-511 목록 상단」(원문 19:1588 — 목록 화면이 없다), 실제 토스 왕복·메모리 측정.

---

## 1. 결정

| # | 결정 | 근거 | 버린 대안 |
|---|---|---|---|
| **PX-1** | **파일.** 새: `commerce.payment.ExchangeController`(P-512 둘·collect·reject·complete — 3-H2a), `commerce.payment.ExchangePayController`(P-514 둘·관리 다시 확인·직접 받음 — 3-H2b), V29(·V30). 고침: `ReturnController.snapshot`·`OrderParts`(PX-24·칸), `Refunds`(PX-23), `OrderAdminController`(PX-14·15), `AdminOrdersController`(칸), `PolicyController`(PX-20), `WebhookController`(입구 한 줄 — PX-12), `ReconcileController`(차액 결제 행의 비교 값 — PX-12, 3-H2b). 옵션 글자는 `catalog.Options.label`(public — `cart` 가 이미 부른다, CartLines.java:124). `payment` 패키지인 까닭: `Refunds.LOCK_ADMIN·LIVE·LOCK_PAYMENT·amount`(Refunds.java:94·97·100·192), `PaymentController.LOCK_ORDER·afterConfirm·afterLookup`(PaymentController.java:125·394·420)이 package-private 이다(확인) | 3-H1 PH-1 과 같은 까닭 | `ReturnController` 에 갈래 — 439줄이 두 배, 처리기마다 `kind` 갈래 |
| **PX-2** | **(①) 차액은 P-512 트랜잭션에서 셈해 `returns.price_difference` 에 한 번 적는다.** 수거 확인·완료·P-514 는 다시 셈하지 않는다(트리거로 고정) | 원문 19:1532(P-512 「저장」 칸에 차액), 원문 `OpenReturn`(요청 시점, 확인). 손님은 요청할 때 금액을 보고 동의한다. 원문 19:1561 「수거 확인 트랜잭션」 한 줄만 다르다 | 수거 확인 때 — 손님이 요청 때 모르는 금액을 낸다 |
| **PX-3** | **(②) `Δ = (새 조합 price_delta − 품목 조합 price_delta) × q`**, 둘 다 요청 순간 값. long 으로 셈하고 \|Δ\| > `Money.MAX_AMOUNT` 면 422. 할인은 넣지 않는다 | `order_items` 에는 `unit_price`(= 그때 기본가 + 조합 차액)뿐, 조합 차액 스냅샷이 없다(V23:47, CartLines.java:37, 확인). 원문 `OpenReturn` 「교환은 상품을 다시 사는 것이 아니라 조합만 바꾸는 것」(확인). **RX-1** | (가) `(지금 기본가 + 새 차액) − unit_price` — 기본가 변동이 차액에 섞인다(원문이 버림). (나) `order_items.price_delta` 칸 — V23 표를 고치고 기존 행은 채울 값이 없다 |
| **PX-4** | **한 교환 = 주문 품목 하나**(`order_item_id` 하나, 수량 1~남은 수량). 새 조합: 없거나 조합·상품이 숨김이면 404, 다른 상품이면 409 「교환은 같은 상품의 다른 옵션으로만 됩니다」, 지금 조합과 같으면 422 「지금과 다른 옵션을 고르세요」. **그 품목에 `rejected` 아닌 교환이 이미 있으면 409 「이미 교환한 품목입니다」**(주문 잠금 아래) | FR-618, 원문 19:1505·1526, 86 5.9. 품목이 하나라 Δ 가 곧 그 품목의 몫이다 — **GAP-43 이 생기지 않는다.** 재교환 금지의 까닭: `order_items.variant_id` 는 고정 칸이라(V23 트리거) 교환 뒤에도 옛 조합을 가리킨다 — 막지 않으면 A(0)→B(−3,000) 교환으로 3,000 을 받고 다시 B→C(0, A 와 같은 값)를 Δ 0 으로 받아 A 값의 물건과 3,000 을 함께 갖는다. 원문 코드에는 둘 다 없다(같은 상품만 본다, 확인) | 원문처럼 같은 상품의 품목 여럿 — 부호가 다른 Δ 의 합과 몫 나눔(GAP-43). 재교환을 「남은 원래 조합 단위 수」 안에서 허용 — 맞지만 반품 순서에 따라 막히는 경우를 따로 셈해야 한다. **RX-7·RX-10** |
| **PX-5** | **재고 예약 = 새 조합 `stock − q` 한 문장**(23514 → 422 「선택하신 옵션의 재고가 부족합니다」). **해제는 거부 하나** — `stock + q`, 같은 트랜잭션. 교환이 발송 없이 끝나는 길은 거부뿐이다(`exchange_requested → delivered` 만 — OrderStatus.java:40-43, 확인). 돌아온 옛 물건은 재입고하지 않는다(PH-13) | 원문 19:1533-1534·14 「교환 재고」, 원문 `Reserve`·`Release`(확인). `CheckoutController.TAKE_STOCK` 꼴(CheckoutController.java:132) | 예약 표 — 원문에도 없다. 결제 완료·도착 때 차감 — 수거하는 동안 팔려 나간다 |
| **PX-6** | **반품 행 상태 CHECK·열린 색인은 V28 그대로.** 교환은 `requested → collected → settled`·`requested → rejected` 이고, **교환의 `settled` = 교환품 도착**(PX-15). 그때까지 `collected` 라 `returns_order_open_key` 가 교환 내내 둑이다. 교환 완료·P-514·직접 받음은 주문 상태만 옮긴다 | PH-2·PH-5, V28 `returns_order_open_key`(확인) | 상태 값 더하기(`payment_pending`·`shipped`) — 주문 상태와 같은 것을 두 칸에 적고 CHECK·트리거·열린 색인을 다 고친다 |
| **PX-7** | **수거 확인 `collect`** — 본문 없음, `requested` 만(409), 교환 행 비교-교환 `→ collected`, 주문 `exchange_requested → exchange_collected`, `recordInTx`. 귀책·배송비 스냅샷을 적지 않는다(CHECK 가 막는다 — 4절). `order.return`, 재인증 없음 | 원문 `ConfirmPickup`(교환은 배송비 검사 대상이 아니다 — 「뺄 환불 자체가 없다」, 확인), 원문 50:248(반품 배송비만) | 원문처럼 귀책·배송비를 적고 쓰지 않음 — 쓰지 않는 칸. **RX-4** |
| **PX-8** | **거부 `reject`** — `requested` 만, 사유 1~500자. 교환 `→ rejected`, `stock + q`, 주문 `→ delivered`(`delivered_at` 그대로 — PH-14), 기록. `collected` 는 409 「수거한 교환은 거부할 수 없습니다」 | 원문 `RejectReturn`(수거한 건은 거부하지 않는다·해제, 확인), 개요 ③ | — |
| **PX-9** | **교환 완료 `complete`** — 교환 `collected`·주문 `exchange_collected` 만(409). Δ > 0 → `exchange_payment_pending`(3-H2b — 3-H2a 는 409, 0.1·I-1). Δ = 0 → `exchange_shipped`. **Δ < 0 → 환불 몫 `c = min(−Δ, Refunds.amount(net, n, s, q, L))`**, c > 0 이면 환불 행(`kind = exchange`)·`refund_items`(품목, 수량 0, c)·선점, 주문 `→ exchange_shipped`, 커밋 뒤 `send`. c = 0 이면 환불 행 없이 발송. 권한 `order.return`, **Δ < 0 이면 + `covers(order.refund)` + 재인증**(Δ 는 트리거로 고정된 칸이라 트랜잭션 전에 읽는다). 교환 행 상태는 그대로 | 원문 `CompleteExchange`(확인), 원문 14:184(음수는 반품 정산과 같은 한도 · `order.refund` + 재인증). **상한은 원문에 없다** — PH-9 「품목 하나에서 나간 돈 ≤ 할인후 금액」: net 1,000·n 1 품목을 Δ −3,000 으로 바꾸면 상한 없이 3,000 이 나간다 | 상한 없이 −Δ. 상한 대신 422 — 할인이 큰 품목은 교환할 길이 없다 |
| **PX-10** | **(⑥) 차액 환불은 `refund_items` 에 수량 0 으로 넣는다.** 3-G `L` 이 그 몫을 빼서 나중 반품·P-507 이 덜 준다(개요 ⑥, 원문 50:251). `refund_items_quantity_check` 1~999 → 0~999, 3-G 불변식 `settled = Σ 살아 있는 quantity` 그대로. **손셈**: n 2·net 10,000 에서 1개 교환 Δ −3,000 → c 3,000. 교환하지 않은 1개를 반품 → `floor(10000×1/2) − 3000 = 2,000`(5,000 이 아니다 — `L` 이 품목 단위라 먼저 오는 건이 뺀다). 이어서 교환한 1개를 반품 → `floor(10000×2/2) − 5000 = 5,000`, 합 10,000 = net. 교환품을 갖고 다른 1개만 반품하면 3,000 미환불이다. → 3-H3 스펙이 (다)로 바꿨다(원래 옵션으로 적은 1개는 5,000 — 차액은 교환 옵션 단위에서만 뺀다) | 3-H1 10절 「이 장부에 넣으면 ⑥·GAP-43 이 함께 닫힌다」, 3-G PG-7(Refunds.java:192). 미환불 쪽이다(원문 D13 「미환불이 이중환불보다 낫다」 — GAP-43 의 같은 판단). **RX-3** | 장부 밖 — 나중 반품이 원가를 또 준다(개요 ⑥ 깨짐). 단위별 몫 칸 — 표가 는다 |
| **PX-11** | **(③) 양수 차액은 나중 반품·P-507 에서 돌려주지 않는다.** 환불은 주문결제에서만 나간다 — `payments_refund_approved_check`·`LOCK_PAYMENT` 그대로(V27:7-8, Refunds.java:100) | 차액 결제를 환불하려면 3-G 장부·한도·`send` 가 결제 둘을 나눠 써야 한다(3-G 는 결제 하나 가정). **RX-2** | `exchange_diff` 결제 환불 — 3-G 를 다시 여는 큰 변경 |
| **PX-12** | **(④) 주문결제만 보는 열한 곳은 고치지 않는다.** 차액 결제는 `ExchangePayController` 의 SQL 이 `kind = 'exchange_diff' AND return_id = ?` 로 따로 본다. 곳별: `PaymentController` 119·128·136(준비·살아 있는 결제·선점 — 주문결제 전용), `PaymentExpiry` 30·35(결제대기 주문 — 교환 주문은 그 상태가 아니다), `DepositExpiry` 41(가상계좌 — 차액은 카드만), `WebhookController` 81·326, `PaymentLedger` 79(A-508 반영), `ReconcileController` 253·354(반영 대상 — 주문결제만), `Refunds` 100. **A-508 대사 목록은 한 곳을 고친다(I-3, 3-H2b)**: 목록 질의(`ReconcileController.LIST`)는 `kind` 를 거르지 않아 차액 결제 행도 나오고, `done` 이 PG 의 `orderId` 를 주문번호와 견준다(ReconcileController.java:321, 확인) — 차액 결제는 PG `orderId` 가 반품 id 라 늘 다르게 읽힌다. 그래서 질의가 `coalesce(p.return_id::text, o.order_no)` 를 비교 값으로 따로 읽고 `diff` 에는 그 값을 넘긴다. 화면의 주문번호 칸은 그대로 `o.order_no` 다. 「반영」(`resolvable`)은 주문결제만 그대로다. **웹훅은 차액 결제를 보지 않는다** — 지금은 `orderId` 가 주문번호 꼴이 아니라 400·WARN 이다(WebhookController.java:191-192·256-275, 확인 — 토스가 다시 보낼 수 있다, 재전송 규칙은 읽지 않았다). **입구에 한 줄**: `orderId` 가 UUID 꼴이면 기록 없이 200(`log.debug`). 판정은 `afterConfirm`·`afterLookup` 을 그대로 부르고 주문번호 자리에 반품 id 를 넘긴다(글자 비교뿐 — PaymentController.java:394-430, `TossGateway.confirm` 은 꼴 검사 없음 125-128, 확인). **멱등키는 결제 행 id**(3-D 와 같다). **입금 대기(WAITING)는 결과 불명처럼** `pending`·502 — 카드만이라 나올 일이 없고, 실패로 내리면 나중 입금이 기록 없이 남는다. **결과 불명을 닫는 길(BUG-01 ①)**: 손님 「다시 확인」(키 없는 승인 = 저장된 키로 조회 한 번 — 3-D PD-15)과 관리 「차액 결제 다시 확인」(조회 한 번, 「없음」이고 결제 행 40분 초과면 `failed` — 3-E R-18 꼴) | 원문 85 BUG-01 ①②, CQ20 (가). **RX-8**(WAITING) | 원문 멱등키 = 결제 키(BUG-01 ②) — 3-D·3-E 와 갈린다. `PaymentLedger` 넓히기 — 주문번호·합계·`paid` 전이에 묶였다(PaymentLedger.java:70-100). 원문 19:1577 WAITING → 실패 |
| **PX-13** | **(⑤) 토스 `orderId` = 반품 id**(UUID 36자). 공식 꼴 6~64자·영문·숫자·`-`·`_`·`=` 안이다(api-guide, 확인). **원 주문번호는 쓸 수 없다** — 원 주문결제가 승인된 번호이고 `DUPLICATED_ORDER_ID` 는 「이미 승인 및 취소가 진행된 중복된 주문번호 입니다. 다른 주문번호로 진행해주세요」다(error-codes, 확인 — CQ20 의 「원 주문번호 재사용」은 닫힌다). **실패한 시도 뒤 같은 반품 id 로 결제창을 다시 여는 것은 공식 문서에 언급이 없다 — 미확인.** 3-D 재결제가 주문번호로 같은 가정 위에 서 있다. 차액 결제는 반품당 승인 하나이고 앱이 취소하지 않으므로 승인·취소된 번호를 다시 쓸 일은 없다 | 위 공식 문서. 3-D PD-15·부록(orderId 꼴) | 시도마다 새 번호 — 결제 행에 `order_id` 글자 칸이 는다. **미확인이 틀린 것으로 드러나면 이리로 간다** |
| **PX-14** | **(⑥ 재발송 송장) A-510 을 넓혀 `from = exchange_shipped` 에서 교환 송장을 넣고 고친다**(주문 상태는 그대로). `exchange_shipped` 는 「교환품을 보낼 차례·보냄」이다 — 원문 14:166 처럼 P-514 승인·교환 완료가 곧바로 옮긴다. A-506 도착(PX-15)은 송장이 있어야 한다 | 원문 14:164-166(확인), V26 `shipments.kind` 의 `exchange`(확인) | 3-F PF-10 꼴(송장 입력만이 교환발송으로 옮김) — P-514 승인 뒤 주문이 「차액결제대기」로 남아 상태가 거짓이 된다. **RX-9** |
| **PX-15** | **(⑦) A-506 짝 셋째 `(exchange_shipped, delivered)`**(OrderAdminController.java:55). 같은 트랜잭션: 그 주문의 `collected` 교환 행 → 그 행의 송장이 없으면 409 「교환품 송장을 먼저 넣으세요」 → 교환 행 `→ settled` → `move` | GAP-32(택배 조회·기간 경과는 수단이 없다 — 3-F 10절) | — |
| **PX-16** | **(⑧) 교환 도착은 `delivered_at` 을 다시 적는다.** 지금 A-506 코드가 `to = delivered` 면 늘 적는다(OrderAdminController.java:103-106, 확인) — 고칠 줄이 없다. 손님은 받은 교환품을 반품 기간 안에 반품할 수 있다. 대가: 다른 품목의 반품 기간도 다시 열린다 | 원문 14:182 「교환 복귀 … 그 뒤 다시 구매확정하거나 또 반품할 수 있다」(확인), 3-F R-6. **RX-5** | 그대로 두기 — 그 줄에 `from = in_transit` 조건 + 도착 직후 자동 확정을 막는 `AutoConfirm` 건너뜀이 필요하고, 받은 교환품을 앱에서 반품할 길이 없다 |
| **PX-17** | (⑨) V29 — 4절 | 원문 30:1140-1150·1267-1283 | — |
| **PX-18** | (⑩) 잠금 순서 — 2.7 | 원문 30:1475-1495 | — |
| **PX-19** | **(⑪) `exchange_payment_pending` 은 종료가 아니다** — cms 전환을 막는다(`SiteTypeController.TERMINAL` 그대로, SiteTypeController.java:47 — 돈이 끝나지 않은 주문). **출구 「차액 직접 받음」**: `order.return` + `covers(order.refund)`(I-4 — 돈을 받았다고 적는 일이라 3-G 「직접 돌려줌」과 같은 권한, 아니면 403 「차액 확인 권한이 없습니다」) + 재인증 + 사유 1~500자, 그 교환의 `pending`·`approved` 차액 결제가 없을 때만(있으면 409 「차액 결제 결과를 먼저 확인하세요」), 주문 `→ exchange_shipped`, `recordInTx`(금액·사유). 1~99원 차액(카드 최소 100원 — 3-D PD-14)도 여기로 닫는다 | 원문 19:1588(자동 취소 금지), 3-H1 R-1 「직접 돌려줌」의 짝. 출구가 없으면 손님이 끝내 안 낼 때 예약 재고와 cms 전환이 영구히 막힌다 | 출구 없음. 자동 취소(원문 금지). 1~99원 요청 422 — PG 고유 값이 코어로 샌다(3-D 가 버림). **RX-6** |
| **PX-20** | **차액 미납 표시**: A-512 `order.exchange_unpaid_days`(정수 1~365, 기본 14 — 임의값, 원문 50). 주문이 `exchange_payment_pending` 이고 `orders.updated_at`(전이만 올린다 — V23:33, 확인) + n일 < DB 시계면 A-505 교환 행 `unpaid_days` = 그 뒤 지난 날수(내림), 화면 「차액 미납 d일」. 아니면 null. A-504 는 상태 거르기(있음) | 원문 19:1588·50 「교환 차액 미결제 방치」, 개요 ⑤. 원문 A-512 입력 표(19:3800-3807)에는 이 칸이 없다 — 개요가 A-512 에 넣었다 | 상수 — 개요 범위와 어긋난다 |
| **PX-21** | **P-512 입력** `{order_item_id, quantity, variant_id, reason}` — 받지 않음: 차액·금액·상태(실려 와도 읽지 않는다). 상태·기간은 P-511 과 같은 검사(ReturnController.java:189-196)와 「교환」 글자 문구, 기간은 `order.return_days` 하나. 201 `{return_id, price_difference}`. **고를 조합 GET**(Minor 4 — 남긴다): 같은 상품·노출·지금 조합 아님, `[{variant_id, option_label, unit_difference, in_stock}]`(라벨은 `Options.label` — CartLines.java:124 꼴, `unit_difference` = 새 `price_delta` − 품목 조합 `price_delta`). 품목 조합이 숨겨졌어도 서버는 셈한다. 요청 키 없음 — 두 번째 제출은 주문 상태가 409 | 원문 19:1498-1526·3804(「반품·교환 요청 가능 기간」 하나), PH-3 | 요청 키 — PH-3 과 같은 까닭. **고를 조합을 공개 상품 API(`GET /api/shop/products/{slug}`)로** — 주문 품목 칸에 slug·조합 id 가 없어(`OrderParts.OrderLine`, 확인) P-502 칸을 늘려야 하고, 품목 조합이 숨겨지면 그 응답에 빠져 화면이 Δ 를 셈하지 못한다. 경로 하나(질의 하나)가 더 싸다 |
| **PX-22** | **권한·로그**: 새 권한 없음. `OperationLog.Action.ORDER_RETURN` 재사용 — 「교환 수거 확인」·「교환 거부」·「교환 완료 Δ <n> → 차액결제대기/교환발송 (환불 #<8자>)」·「차액 직접 받음 <n> · <사유>」·「차액 결제 다시 확인 → <결과>」, 대상 주문번호 + 교환 id 앞 8자. 송장 `ORDER_SHIPMENT`(「교환 ****1234」), 도착 `ORDER_TRANSITION` | PH-16, 3-F PF-11(송장 끝 4자) | — |
| **PX-23** | **3-G 넓힘**: `cancelReason` 넷째 「교환 차액 환불」(Refunds.java:414-418), `kind = exchange` 거부 409 「교환 차액 환불은 거부할 수 없습니다 — 교환을 마쳤습니다. 다시 실행하거나, PG 밖에서 돌려줬으면 「직접 돌려줌」으로 닫으세요」(463 옆), 직접 확인 허용(500 의 `return` 에 `exchange`). 빠져나가는 길은 3-H1 2.6 그대로 | PH-11 과 같은 까닭(물건이 이미 바뀌었다), 3-G PG-20 | — |
| **PX-24** | **기존 반품 코드는 `kind = 'return'` 만** — `ReturnController.snapshot` 술어 하나(ReturnController.java:398 — 교환 id 로 collect·reject·settle 은 404, 교환 경로에 반품 id 도 404), `OrderParts.returns` 의 `collected` 환불 예정액도 반품만(OrderParts.java:149-152 — 지금은 상태만 본다. 교환은 도착까지 `collected` 라 품목 몫 전부가 「환불 예정액」으로 나간다). `ledgerHolds` 의 반품 질의는 이미 `kind = 'return'` 이다(RefundFixture.java:126·135, 확인) | V28 뒤 `returns` 에 두 종류가 섞인다 | — |

---

## 2. 동작

처리기는 `TransactionTemplate`, 시각은 DB 시계, PG 호출은 트랜잭션 밖(3-H1 2절 머리와 같다).

### 2.1 상태 전이

```
주문: delivered ─P-512─▶ exchange_requested ─collect─▶ exchange_collected ─complete(Δ≤0)─▶ exchange_shipped ─A-506(송장)─▶ delivered
      exchange_requested ─reject─▶ delivered          exchange_collected ─complete(Δ>0)─▶ exchange_payment_pending ─P-514 승인·직접 받음─▶ exchange_shipped
교환: requested ─collect─▶ collected ─A-506 도착─▶ settled          requested ─reject─▶ rejected
```

`OrderStatus` 25쌍은 고치지 않는다. 3-H2 가 쓰는 짝은 일곱이고 모두 `move` 를 지난다.

### 2.2 P-512

① 주문 잠금(`LOCK_ORDER` — 소유권 술어·grant, 없으면 404) ② 상태·기간(P-511 과 같다) ③ 품목을 이 주문 소속으로 읽는다(404) — `product_id`·`variant_id` 는 고정 칸이라 잠그지 않고 읽는다 ④ 상품 `FOR KEY SHARE` → 새 조합 `FOR NO KEY UPDATE`(노출·같은 상품·다른 조합 — PX-4) ⑤ 품목 `FOR NO KEY UPDATE`, 남은 수량(422) ⑥ Δ(PX-3, 옛 조합 `price_delta` 는 잠그지 않고 읽는다) ⑦ `stock − q`(23514 → 422) ⑧ `returns`(kind `exchange`·새 조합·옵션 글자·Δ·사유)·`return_items` INSERT(23505 → 409 「이미 처리 중인 요청이 있습니다」) ⑨ `move(delivered → exchange_requested)` ⑩ 커밋. 손님 동작이라 작업 로그 없음(PH-3).

### 2.3 수거 확인·거부·완료

- 공통: 주문 잠금(`Refunds.LOCK_ADMIN`) → 교환 행을 `id = ? AND order_id = ? AND kind = 'exchange'` 로 찾는다(404).
- **collect**(PX-7), **reject**(PX-8 — 행 비교-교환 → `UPDATE product_variants SET stock = stock + q` → `move` → 기록).
- **complete**(PX-9): ① 주문이 `exchange_collected`·교환 `collected`(아니면 409). 3-H2a 는 여기서 Δ > 0 도 409(0.1) ② Δ < 0 이면 품목 `FOR NO KEY UPDATE` → `L` → `c` ③ c > 0: `LOCK_PAYMENT`(없으면 422 「환불할 결제가 없습니다」) → `refunded_amount += c`(23514·22003 → 422) → `refunds`(`kind = exchange`·`return_id`·`requester = admin`·`request_key` = 교환 id·`reason = ''`)·`refund_items`(품목, 0, c) ④ `move` ⑤ 기록 ⑥ 커밋 ⑦ c > 0 이면 `send(…, "requested")` — 결과는 `refund.result`(3-H1 2.4 ⑬ 과 같다). 같은 교환의 complete 둘은 ① 의 주문 상태가 하나만 지나게 하고, 앱 검사를 지우면 `refunds_return_key` 23505 가 둑이다.

### 2.4 P-514(3-D 2.2 꼴 — 다른 곳만 적는다)

- **준비 `GET`**: 결제 설정 켜짐(아니면 503), 소유권 술어, 주문 `exchange_payment_pending`·교환 `collected`·Δ > 0(아니면 409 「결제할 차액이 없습니다」), 살아 있는 `pending` 차액 결제가 있으면 409 「결제를 확인하고 있습니다」. 응답 `{order_id(= 교환 id), order_name(「<상품 이름> 교환 차액」 — `orderName` 의 100자 자르기), amount(= Δ), client_key, success_url(/exchange/success), fail_url(/exchange/fail)}`. 10분 창 없음(만료가 없다).
- **승인 `POST {return_id, payment_key?, amount?}`** 트랜잭션 1: 교환 id 로 주문을 잠근다(`orders JOIN returns` + 소유권 술어, `FOR NO KEY UPDATE OF o`) → 그 교환의 `approved` 차액 결제가 있으면 200 같은 결과 → 주문이 `exchange_payment_pending` 아니면 409 → `amount ≠ Δ` 면 422(PG 0회) → 한도(`pay|` + 교환 id) → 살아 있는 `pending` 이면 조회만·다른 키 409 → 키 없음 409 → 선점(`INSERT … SELECT … t.price_difference … ON CONFLICT (return_id) WHERE kind = 'exchange_diff' AND status <> 'failed' DO NOTHING` — 금액은 교환 행에서 옮긴다). 밖: `confirm(키, 교환 id, Δ, 결제 행 id)` → `afterConfirm`. 트랜잭션 2: 주문 잠금 → 결제 비교-교환 → `paid` 면 `move(exchange_payment_pending → exchange_shipped)`. `failed`·`bad_key` → `failed`(재결제 열림). 입금 대기·불일치·불명 → `pending`·502. 기록 실패는 3-D 트랜잭션 3 과 같다.
- **관리 다시 확인**: 그 교환의 `pending` 차액 결제(없으면 409) → 조회 한 번 → `afterLookup` → 「없음」이고 결제 행 40분 초과면 `failed` → 트랜잭션 2 와 같은 기록 + `recordInTx`. 200 `{result}`.
- **차액 면제**(2026-12-14 추가, 최종 검토 I-1): 직접 받음과 같은 문·같은 전이, 경로 `waive-difference`, 로그 「차액 면제 n · 사유」. 손님이 끝내 안 낼 때의 출구다.
- **직접 받음**(PX-19): 첫머리 `covers(order.refund)`(403) → 재인증 → 주문 잠금 → 교환 → 주문 `exchange_payment_pending`(409) → `pending`·`approved` 차액 결제 있으면 409 → `move` → 기록.
- **A-508 대사 목록**(PX-12, I-3): 차액 결제 행은 PG 조회 결과의 `orderId` 를 반품 id 와 견준다. 주문결제 행은 그대로 주문번호다.

### 2.5 송장·도착

- **A-510 `from = exchange_shipped`**: 주문 잠금·from 확인 → 그 주문의 `collected` 교환 행(열린 색인으로 하나) → 그 `return_id` 의 송장이 있으면 `UPDATE`, 없으면 `INSERT (kind 'exchange', return_id)` → 기록. 주문 상태는 그대로.
- **A-506 `(exchange_shipped, delivered)`**: PX-15 차례 → `delivered_at = now()`(지금 코드).

### 2.6 3-G·3-H1 과 겹치는 길

- 교환 중(`exchange_*`) P-507·P-510·자동 확정·주문 취소는 주문 상태가 막는다(`REQUESTABLE` — Refunds.java:130, P-510·자동 확정은 `delivered` 만).
- 반품이 열린 동안의 3-G 거부 409(PH-11)는 교환 상태로 넓히지 않는다 — 교환의 몫 `c` 는 완료 때 품목 잠금 뒤 셈하므로 앞서 셈해 둔 값이 바뀌지 않는다.
- 교환 차액 환불이 `done` 이 될 때 주문은 `exchange_*` 라 PG-15 종료 판정에 들지 않는다(`CLOSABLE` 은 `in_transit`·`delivered` — Refunds.java:118).
- `AutoConfirm.RETURN_JUST_CLOSED`(커밋 `8e7e8b5` — 3-H1 최종 검토 I-1, `returns` 를 `kind` 없이 본다)는 고치지 않는다 — 교환 거부·도착(`settled`)도 하루 건너뛰게 되고, 도착은 `delivered_at` 을 다시 적어(PX-16) 어차피 그 뒤 n일을 기다린다.

### 2.7 잠금 순서

3-H1 2.5 그대로 `orders → returns → products(KEY SHARE, id 순) → product_variants(id 순) → order_items(id 순) → payments → refunds`, `shipments` 는 주문 뒤(A-510 과 같다). P-512 가 반품 경로에서 처음 상품·조합을 잡는다 — 주문 생성 C-9(상품 → 조합)와 같은 차례이고, 주문 생성은 주문 행을 잡지 않는다. 거부는 조합 행만(재고 UPDATE 는 FK 칸을 바꾸지 않아 상품을 보지 않는다). 수거·완료·P-514·다시 확인·직접 받음·송장·도착은 조합을 잡지 않는다. 결제대기 만료(주문 → 조합 복원)와 같은 방향이다 — 교착 없음은 추정(8절 실측).

### 2.8 경쟁·위조

| # | 상황 | 결과 |
|---|---|---|
| 1 | 같은 주문에 P-512 둘 / P-511 과 P-512 | 주문 잠금 뒤 하나 201, 다른 쪽 409. 앱 검사를 지우면 `returns_order_open_key` 23505 |
| 2 | P-512 와 주문 생성이 같은 조합의 마지막 재고 | 조합 행에서 줄 — 뒤가 재고 부족(422 / 3-C 재고 오류) |
| 3 | 같은 교환에 collect 와 reject / reject 둘 | 비교-교환으로 하나. 재고 `+ q` 는 한 번 |
| 4 | 같은 교환에 complete 둘 | 주문 상태로 하나, 다른 쪽 409. 둑 `refunds_return_key` |
| 5 | P-514 승인 둘(다른 키) | 하나 선점, 다른 쪽 409 「다른 결제를 확인하고 있습니다」. 둑 `payments_exchange_live_key` |
| 6 | P-514 승인과 직접 받음 | 주문 행에서 줄. 선점이 먼저면 직접 받음 409, 직접 받음이 먼저면 승인 409(PG 0회) |
| 7 | 결과 불명 뒤 손님이 새 키 | 409. 손님 「다시 확인」·관리 「다시 확인」이 닫는다 |
| 8 | 본문의 `price_difference`·`amount`(P-512)·`status`, P-514 의 금액 | 읽지 않는다 / P-514 `amount` 는 대조만(422, PG 0회) |
| 9 | 숨긴 조합·다른 상품·지금 조합 | 404·409·422, 재고 그대로 |
| 10 | 남의 주문·다른 주문의 교환 id·반품 id 를 교환 경로에(그 반대도) | 404 한 몸 |
| 11 | Δ < 0 complete 를 `order.return` 만 가진 관리자가 | 403, 쓴 것 없음. Δ ≥ 0 은 200 |
| 12 | 교환 차액 환불에 거부 | 409(PX-23) |
| 13 | 교환 중 cms 전환 | 409 미완결(종료 상태가 아니다) |
| 14 | 교환 차액 환불의 `send` 와 같은 결제의 다른 `sent` | `busy` — `requested` 로 남아 A-505 3-G 단추로 |
| 15 | 직접 받음을 `order.return` 만 가진 관리자가(3-H2b) | 403, 쓴 것 없음(I-4) |
| 16 | 3-H2a 에서 SQL 로 만든 Δ > 0 교환의 complete | 409, 아무것도 바뀌지 않음(I-1) |

---

## 3. API

| 경로 | 권한 | 본문 | 응답 |
|---|---|---|---|
| `GET /api/shop/orders/{orderNo}/items/{itemId}/exchange-options` | `@PublicApi` + 소유권 술어 | — | 200 `[…]`(PX-21), 404 |
| `POST /api/shop/orders/{orderNo}/exchanges`(P-512) | 〃 | `{order_item_id, quantity, variant_id, reason}` | 201 `{return_id, price_difference}`, 404, 409, 422 |
| `POST /api/admin/shop/orders/{orderNo}/exchanges/{returnId}/collect` | `ORDER_RETURN` | 없음 | 204, 404, 409 |
| `POST …/exchanges/{returnId}/reject` | `ORDER_RETURN` | `{reason}` | 204, 404, 409, 422 |
| `POST …/exchanges/{returnId}/complete` | `ORDER_RETURN`(Δ < 0 이면 + `ORDER_REFUND` + 재인증) | 없음 | 200 `{return_id, order_status, refund: {id, status, amount, result} \| null}`, 403, 404, 409(3-H2a 는 Δ > 0 도), 422 |
| `GET /api/shop/orders/{orderNo}/exchanges/{returnId}/payment`(P-514 준비) | `@PublicApi` + 소유권 술어 | — | 200(2.4), 404, 409, 503 |
| `POST /api/shop/exchange-payments/confirm`(P-514 승인) | 〃 | `{return_id, payment_key?, amount?}` | 200 `{order_no, status, amount}`, 404, 409, 422, 429, 500, 502, 503 |
| `POST …/exchanges/{returnId}/payment/recheck` | `ORDER_RETURN` | 없음 | 200 `{result}`, 404, 409, 502 |
| `POST …/exchanges/{returnId}/paid-directly` | `ORDER_RETURN` + `ORDER_REFUND`(I-4) + 재인증 | `{reason}` | 204, 403, 404, 409, 422 |
| `POST /api/admin/shop/orders/{orderNo}/shipment`(A-510) | 그대로 | `from` 에 `exchange_shipped` | 204 |
| `POST …/transition`(A-506) | 그대로 | 짝 `(exchange_shipped, delivered)` | 204, 409 |
| P-502·A-505(3-H2a) | 그대로 | — | `returns[]` + `kind, new_option_label: str \| null, price_difference: long \| null`, `shipments[].kind`, `refunds[].kind` 에 `exchange` |
| P-502·A-505(3-H2b, Minor 5) | 그대로 | — | `returns[]` + `diff_payment: {status, amount} \| null`(A-505 + `unpaid_days: int \| null`) |
| A-508 목록(3-H2b) | 그대로 | — | 칸 그대로. 차액 결제 행의 `diff` 가 반품 id 로 견준 결과(I-3) |
| A-512(3-H2b) | 그대로 | + `order_exchange_unpaid_days` | 칸 일곱 |

---

## 4. 데이터

### 4.1 `V29__exchanges.sql`(3-H2a)

```sql
-- Phase 3-H2: 교환·차액 결제(원문 30 returns 교환 칸, payments·shipments 의 return_id). 상태 CHECK·열린 색인은 V28 그대로(PX-6)
ALTER TABLE returns ADD COLUMN new_variant_id uuid CONSTRAINT returns_new_variant_fkey REFERENCES product_variants(id) ON DELETE RESTRICT;
-- 표시 스냅샷(FR-612). 조합의 옵션 글자를 나중에 고쳐도 이 건은 그대로
ALTER TABLE returns ADD COLUMN new_option_label text CONSTRAINT returns_new_option_label_check CHECK (length(new_option_label) <= 200);
-- P-512 가 셈해 한 번 적는다(PX-2·3). 양수 = 손님이 더 낸다
ALTER TABLE returns ADD COLUMN price_difference integer
    CONSTRAINT returns_price_difference_check CHECK (price_difference BETWEEN -2000000000 AND 2000000000);
ALTER TABLE returns ADD CONSTRAINT returns_exchange_check CHECK ((kind = 'exchange') = (new_variant_id IS NOT NULL)
    AND (kind = 'exchange') = (new_option_label IS NOT NULL) AND (kind = 'exchange') = (price_difference IS NOT NULL));
-- 교환에는 귀책·배송비 스냅샷이 없다(PX-7)
ALTER TABLE returns DROP CONSTRAINT returns_snapshot_check;
ALTER TABLE returns ADD CONSTRAINT returns_snapshot_check CHECK (CASE WHEN kind = 'return'
    THEN (status IN ('collected', 'settled')) = (fault IS NOT NULL AND fee_policy IS NOT NULL AND fee_amount IS NOT NULL)
    ELSE fault IS NULL AND fee_policy IS NULL AND fee_amount IS NULL END);
DROP TRIGGER returns_no_update_cols ON returns;
CREATE TRIGGER returns_no_update_cols
    BEFORE UPDATE OF id, order_id, kind, reason, created_at, new_variant_id, new_option_label, price_difference ON returns
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();

-- 교환 차액 환불(PX-9·10). 0원이면 만들지 않는다. 품목 행은 수량 0 — 3-G 불변식 settled = Σ quantity 가 그대로 선다
ALTER TABLE refunds DROP CONSTRAINT refunds_kind_check;
ALTER TABLE refunds ADD CONSTRAINT refunds_kind_check CHECK (kind IN ('cancel', 'partial', 'return', 'exchange'));
ALTER TABLE refunds DROP CONSTRAINT refunds_return_pair_check;
ALTER TABLE refunds ADD CONSTRAINT refunds_return_pair_check CHECK ((kind IN ('return', 'exchange')) = (return_id IS NOT NULL));
ALTER TABLE refunds DROP CONSTRAINT refunds_cancel_amount_check;
ALTER TABLE refunds ADD CONSTRAINT refunds_cancel_amount_check CHECK (amount > 0 OR kind IN ('partial', 'return'));
ALTER TABLE refund_items DROP CONSTRAINT refund_items_quantity_check;
ALTER TABLE refund_items ADD CONSTRAINT refund_items_quantity_check CHECK (quantity BETWEEN 0 AND 999);

-- 교환 재발송 송장(PX-14). 교환 건당 하나(원문 30)
ALTER TABLE shipments ADD COLUMN return_id uuid CONSTRAINT shipments_return_fkey REFERENCES returns(id) ON DELETE RESTRICT;
ALTER TABLE shipments ADD CONSTRAINT shipments_return_pair_check CHECK ((kind = 'exchange') = (return_id IS NOT NULL));
CREATE UNIQUE INDEX shipments_return_key ON shipments (return_id) WHERE return_id IS NOT NULL;
DROP TRIGGER shipments_no_update_cols ON shipments;
CREATE TRIGGER shipments_no_update_cols
    BEFORE UPDATE OF id, order_id, kind, shipped_at, created_at, return_id ON shipments
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
```

### 4.2 `V30__exchange_payments.sql`(3-H2b)

```sql
-- 교환 차액 결제(PX-12). 교환 건당 살아 있는 차액 결제 하나(FR-608, 원문 30). 선점의 ON CONFLICT 가 이 술어를 그대로 쓴다
ALTER TABLE payments ADD COLUMN return_id uuid CONSTRAINT payments_return_fkey REFERENCES returns(id) ON DELETE RESTRICT;
ALTER TABLE payments ADD CONSTRAINT payments_return_pair_check CHECK ((kind = 'exchange_diff') = (return_id IS NOT NULL));
CREATE UNIQUE INDEX payments_exchange_live_key ON payments (return_id) WHERE kind = 'exchange_diff' AND status <> 'failed';
DROP TRIGGER payments_no_update_cols ON payments;
CREATE TRIGGER payments_no_update_cols
    BEFORE UPDATE OF id, order_id, kind, pg, payment_key, amount, created_at, return_id ON payments
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
```

- 새 권한·시드 없음. `order.exchange_unpaid_days` 는 설정 행(없으면 기본 14 — `PolicyController` 꼴, 3-H2b).
- **애플리케이션 불변식**(`ledgerHolds` 에 더함)
  - 3-H2a: `kind = exchange` 환불은 `refund_items` 한 행·수량 0·금액 = 환불액 ≤ −Δ. 그 밖 환불의 품목 행은 수량 ≥ 1(DB CHECK 를 0 으로 넓힌 대신). 교환의 `return_items` 는 한 행.
  - 3-H2b: `approved` 차액 결제가 있는 교환의 주문은 `exchange_payment_pending` 이 아니다.

---

## 5. 화면

### 3-H2a

- **쇼핑몰 `OrderDetail`**
  - 「교환 요청」(`delivered` 일 때): 품목 하나 → 고를 조합(GET, 「+n원」·「−n원」·「차액 없음」, 품절은 고를 수 없음)·수량·사유 → `ConfirmButton` 「교환을 요청할까요?」 / 설명 「차액 n원은 수거 뒤 환불합니다」(Δ < 0)·「차액이 없습니다」(Δ = 0).
  - **I-2**: `unit_difference > 0` 조합은 고를 수 없고(`disabled`), 옆에 「더 비싼 옵션으로의 교환은 아직 받지 않습니다」를 보인다. 3-H2b 가 이 막음과 글자를 지운다.
  - 「반품 내역」 → 「반품·교환 내역」. 교환 행은 상태(교환 행 상태와 주문 상태로 「접수·수거 확인·차액 결제 대기·발송·완료·거부」 — 이름표만 3-H2a 에 둔다), 「옛 옵션 → 새 옵션」, 차액을 보인다.
  - 송장 목록의 교환 행에 「교환」. 3-G 종류 이름에 「교환 차액 환불」.
  - **수량 0 품목 행(Minor 3)**: 「취소·환불 내역」의 품목 줄은 수량이 0 이면 「<상품 옵션> 교환 차액 = n원」으로 그리고 「× 0개」를 쓰지 않는다. A-505 환불 표도 같다.
- **관리 `OrderPage`**
  - 「반품」 구역 → 「반품·교환」. 교환 행 단추: 「수거 확인」·「거부」(사유)·「교환 완료」.
  - 「교환 완료」 확인 대화: Δ = 0 「곧바로 발송합니다」, Δ < 0 「n원(품목 몫까지)을 환불하고 발송합니다」 + 재인증. Δ > 0 행은 단추 대신 「차액 결제는 아직 받지 않습니다」(SQL 로만 생긴다 — I-1).
  - 교환발송이면 송장 폼(A-510 폼, `from = exchange_shipped`)·「배송완료로」(A-506).
  - 환불 표의 `kind = exchange` 는 「거부」 대신 「직접 돌려줌」.
  - 단추 조건은 3-H1 5절과 같다(`order.return`, Δ < 0 완료는 `order.refund` 도, 송장·도착은 `order.update`, `cms` 면 없음).
- **예산(추정)**: storefront +3 kB, shop +5 kB(3-H1 반품 구역이 +5.14 kB 였다). **`shop` 은 3-H1 에서 이미 넘었다**(결정 문서 R-T6-1) — 더 넘는다(추정). `shop` 이 넘어도 멈추지 않고 사용자 확인 항목에 적는다.

### 3-H2b

- **쇼핑몰 `OrderDetail`**: 주문이 `exchange_payment_pending` 이고 `diff_payment` 가 `pending`·`approved` 가 아니면 「차액 결제하기」(`/pay.html?order=<주문번호>&exchange=<교환 id>`). **I-5**: `diff_payment.status = approved` 인 교환이 있는 주문은 반품 요청·부분 환불 폼과 「반품·교환 내역」 위에 「차액 결제 n원은 앱이 환불하지 않습니다」(n = 승인된 차액 결제 합).
- **결제 입구 `src/pay/main.ts`**: `exchange` 가 UUID 꼴이면 교환 준비 GET, `orderId` 는 응답 `order_id`. 지금은 `ORDER_NO` 꼴만 받는다(main.ts — 확인).
- **`/exchange/success`·`/exchange/fail`**: `PaymentResult` 에 교환 갈래 — 꼴은 UUID, 승인은 `/api/shop/exchange-payments/confirm`, 주소는 `?return=<id>` 로 바꾼다(키·금액을 지운다 — 3-D 6.3). 지금은 `ORDER_NO` 꼴이 아니면 「결제 정보를 찾을 수 없습니다」다(PaymentResult.tsx — 확인). 실패 화면: `PAY_PROCESS_CANCELED` 의 failUrl 에는 `orderId` 가 없다(integration-widget, 확인) — 「주문 내역으로」 링크만.
- **관리 `OrderPage`**: 「교환 완료」의 Δ > 0 대화 「손님이 차액 n원을 결제하면 발송합니다」(3-H2a 의 막음 글자를 지운다). 차액결제대기면 「차액 미납 n일」·「차액 결제 다시 확인」·「차액 직접 받음」(사유·재인증, `order.refund` 도 있어야 — I-4). **I-5**: 반품 행 「환불 예정 n원」 옆과 부분 환불 폼 위에 「차액 결제 n원은 앱이 환불하지 않습니다」(조건·n 은 손님 화면과 같다).
- **`PolicyPage`**: 칸 하나(차액 미납 일수 1~365).
- **예산(추정)**: storefront +1 kB, shop +2 kB, pay +0.3 kB.

---

## 6. 시험 계획

개요 3-H 완료 기준 ③ = P3H2-3, ⑤ = P3H2-7, ⑥ = P3H2-6. 경쟁 시험은 원시 연결이 주문(또는 조합) 행을 쥐고 `awaitLockWaiters(n)`, PG 는 가짜 공장. 돈을 쓰는 통합 시험은 끝마다 `ledgerHolds`.

### 6.1 완료 기준

각 기준 끝의 (a)·(b) 는 3-H2a·3-H2b 다.

- **P3H2-1** (a) `MigrationTest` 「V29_…」, 판 목록 끝 `29`(`SystemApiTest` 도). 23514: 교환인데 새 조합·글자·Δ 중 하나 없음, 반품인데 하나 있음, 교환 `collected` 에 배송비 스냅샷, 반품 `collected` 에 스냅샷 없음(그대로), `refunds.kind` 다섯째 값, `exchange` 0원, `exchange` 인데 `return_id` 없음, `refund_items.quantity` −1, `exchange` 송장인데 `return_id` 없음. 지나는 것: `refund_items.quantity` 0, 교환 `collected` 스냅샷 없음. 23505: 같은 교환의 송장 둘. P0001: `new_variant_id`·`new_option_label`·`price_difference`·`shipments.return_id` SET. (b) 「V30_…」, 판 `30`. 23514: `exchange_diff` 인데 `return_id` 없음·`order` 인데 있음. 23505: 같은 교환의 살아 있는 차액 결제 둘(`failed` 하나 + 새 하나는 지난다). P0001: `payments.return_id` SET.
  - 결과(3-H2a): `MigrationTest` 「V29_교환_칸_CHECK_트리거」·「V29_행이_있는_표에_V29_는_다시_쓰지_않는다」(8절 실측 1), 판 목록 끝 `29`(`SystemApiTest` 도), `ProductsApiTest` 「P3H2_1_교환이_가리키는_조합의_상품_지우기는_409」(계획 Review Focus 4)
  - 결과(3-H2b): `MigrationTest` 「V30_차액_결제_짝_CHECK_살아_있는_하나_트리거」·「V30_행이_있는_표에_V30_는_다시_쓰지_않는다」·「V30_선점_ON_CONFLICT_는_부분_색인을_고른다」(8절 실측 1·3), 판 목록 끝 `30`(`SystemApiTest` 도). `return_id` 없는 `exchange_diff` 는 23514 `payments_return_pair_check`
- **P3H2-2** (a) P-512: `delivered` 만(`confirmed` 문구 다른 409), 기간(P3H-2 와 같은 앞뒤 1분), 수량 = 남은 수량 201·+1 422, 다른 주문 품목·남의 주문 404, 숨긴 조합·숨긴 상품 404, 다른 상품 409, 지금 조합 422, 사유 없음 422. 도착한 교환의 품목에 P-512 → 409(재고 그대로), 거부된 교환의 품목은 201. Δ 손셈: 옛 +2,000·새 0·q 1 → −2,000, 같은 값 → 0. Δ > 0 → 422(0.1)·재고·행 그대로. 요청 뒤 옛 조합 `price_delta` 를 바꿔도 저장된 Δ 그대로. 본문의 `price_difference`·`amount` 는 읽지 않는다. 201 이면 주문 `exchange_requested`·`delivered_at` 그대로. \|Δ\| > 2,000,000,000 → 422. (b) Δ 손셈 옛 +0·새 +2,000·q 2 → 4,000(201), Δ > 0 의 422 가 없다.
  - 결과(3-H2a): `ExchangeRequestApiTest` 「P3H2_2_배송완료만_받고_구매확정은_다른_409」·「P3H2_2_기간은_DB_시계_7일_앞뒤_1분」·「P3H2_2_남은_수량까지_201_넘으면_422」·「P3H2_2_다른_주문_품목_남의_주문_404_숨긴_조합_숨긴_상품_404_다른_상품_409_지금_조합_422_사유_없음_422」·「P3H2_2_Δ_손셈과_Δ_양수_422」·「P3H2_2_요청_뒤_옛_조합_차액을_바꿔도_저장된_Δ_그대로_본문의_금액_칸은_읽지_않는다」·「P3H2_2_201_이면_주문은_exchange_requested_delivered_at_그대로」·「P3H2_2_차액이_한도를_넘으면_422」·「P3H2_2_도착한_교환의_품목은_409_거부된_교환의_품목은_201」·「P3H2_2_품목_조합이_숨겨져도_고를_조합과_P512_는_된다」·「P3H2_2_비회원_grant_는_201_없으면_GET_과_P512_모두_404」·「P3H2_2_교환_중_P511_P507_P510_은_409_장부_그대로」. 변이 V3(같은 상품·노출 두 꼴)·V4(부호·본문 두 꼴)·V15 Red
  - 결과(3-H2b): `ExchangeRequestApiTest` 「P3H2_2_Δ_손셈과_Δ_양수_201」(3-H2a 의 「…_Δ_양수_422」를 바꿈). 「P3H2_3_실패한_요청과_수거한_교환_거부_409_뒤_재고_그대로」의 실패한 요청은 Δ > 0 422 대신 수량 초과 422 로(재고 단언 그대로)
- **P3H2-3** (a) (③) 재고: P-512 201 → 새 조합 `stock − q`. 재고 q−1 → 422·재고·행 그대로. 거부 → `stock + q`·주문 `delivered`. **해제 누락 회귀**: 실패하는 P-512(404·409·422 각각) 뒤 재고 그대로, `collected` 거부 409 뒤 재고 그대로, 거부 둘 경쟁 → 재고 `+ q` 한 번.
  - 결과(3-H2a): `ExchangeRequestApiTest` 「P3H2_3_요청하면_새_조합_재고_빼기_q_재고_q_빼기_1_이면_422_그대로」·「P3H2_3_거부하면_재고_더하기_q_주문_delivered_delivered_at_그대로_로그」·「P3H2_3_실패한_요청과_수거한_교환_거부_409_뒤_재고_그대로」·「P3H2_3_거부_둘은_하나만_재고_한_번」. 변이 V1·V2 Red
- **P3H2-4** (a) 경쟁: 같은 주문 P-512 둘 → 하나 201. P-512 와 주문 생성의 마지막 재고 하나 → 하나만 잡는다(재고 0, 음수 없음).
  - 결과(3-H2a): `ExchangeRequestApiTest` 「P3H2_4_같은_주문의_P512_둘은_하나만_201」·「P3H2_4_P512_와_주문_생성이_마지막_재고_하나를_두고_하나만」(8절 실측 2). 변이 V2 Red(경쟁 둘 다 201)
- **P3H2-5** 완료 Δ ≥ 0. (a) Δ = 0 → `exchange_shipped`·환불 행 0. 교환 행은 `collected` 그대로. complete 둘 → 하나. `requested` 완료 409. **Δ > 0(SQL 로 만든 행) → 409·주문·교환·결제·환불 행 그대로(I-1).** (b) Δ > 0 → `exchange_payment_pending`·PG 0.
  - 결과(3-H2a): `ExchangeCompleteApiTest` 「P3H2_5_Δ_0_은_exchange_shipped_환불_행_0_교환_행_collected_그대로」·「P3H2_5_requested_완료는_409_수거_확인_후에」·「P3H2_5_같은_교환의_완료_둘은_하나만」·「P3H2_5_SQL_로_만든_Δ_양수_교환의_완료는_409_아무것도_바뀌지_않음」. 변이 V17 Red
  - 결과(3-H2b): `ExchangeCompleteApiTest` 「P3H2_5_Δ_양수는_exchange_payment_pending_PG_0_환불_행_0」(3-H2a 의 「P3H2_5_SQL_로_만든_Δ_양수_…_409_…」를 바꿈). 변이 V17 은 그 409 코드가 지워져 사라졌다
- **P3H2-6** (a) (⑥) 완료 Δ < 0: n 2·net 10,000·1개 Δ −3,000 → 환불 3,000·`refund_items`(0, 3,000)·`settled_quantity` 그대로. 송장·도착(A-506) 뒤 교환하지 않은 1개 반품 정산 → 2,000(PX-10 손셈), 이어 나머지 1개 → 5,000(합 10,000). 같은 도착 뒤 P-507 1개 → 2,000. 상한: net 1,000·n 1·Δ −3,000 → 1,000. net 0 → 환불 행 없음·발송. 권한: `order.return` 만 → 403(쓴 것 없음), 재인증 없이 403. 가짜 PG `Done` → 환불 `done`·주문 `exchange_shipped` 그대로. 교환 차액 환불 거부 409, 카드 `requested` 직접 돌려줌 200, `cancelReason` 「교환 차액 환불」.
  - 결과(3-H2a): `ExchangeCompleteApiTest` 「P3H2_6_…」 열일곱 — 손셈 3,000·품목 행 수량 0, 상한 1,000, net 0, 부분 환불 뒤 남은 몫까지(계획 Review Focus 1), `Done`, 가상계좌·결제 설정 꺼짐(`disabled`), `order.return` 만 403, 재인증 없이 403, 작업 로그, 거부 409, 직접 돌려줌 200, `cancelReason`, 장부 불변식, 결제 없음 422, 한도 422, 도착 뒤 「P3H2_6_도착_뒤_교환하지_않은_1개_반품은_2000_이어서_나머지는_5000_합_10000」·「P3H2_6_도착_뒤_P507_1개는_2000」(끝마다 `ledgerHolds` — 여섯째·일곱째 질의가 교환 불변식). `ReauthTargetsTest`(대상 +1 complete, 대상 아님 +2 collect·reject). 변이 V5·V6(도착 뒤 둘도)·V7 Red
- **P3H2-7** (b) (⑤) 미납: 주문 `exchange_payment_pending`·`orders.updated_at` = 14일 + 1분 전(SQL) → A-505 `unpaid_days` 14, 14일 − 1분 → null, 설정 3 → 4일 전 4. 결제대기 만료·입금 만료·자동 확정 회차를 돌려도 주문·재고 그대로(자동 취소 없음).
  - 결과(3-H2b): `AdminOrdersApiTest` 「P3H2_7_unpaid_days_는_14일_1분_전_14_1분_모자라면_null_설정_3_이면_4일_전_4」, `ExchangePayAdminApiTest` 「P3H2_7_결제대기_만료_입금_만료_회차를_돌려도_차액결제대기_주문_재고_그대로」, `AutoConfirmTest` 「P3H2_7_차액결제대기_주문은_자동_확정이_건드리지_않는다」. 2.8 #13 은 `SiteTypeApiTest` 「P3H2_차액결제대기_주문이_있으면_cms_전환은_409」
- **P3H2-8** (b) P-514: 준비 — 설정 꺼짐 503, 상태 다름 409, 응답 `order_id` = 교환 id·`amount` = Δ. 승인 — 가짜 `Done` → 결제 `approved`·주문 `exchange_shipped`, 가짜가 받은 `orderId` = 교환 id·멱등키 = 결제 행 id. 금액 다름 422·PG 0. 거절 → `failed` → 새 키 승인 200. 불명 → `pending`·502 → 키 없는 확인 → 조회 → 승인. 입금 대기 → `pending`·502(V10). `pending` 중 다른 키 409. 승인 뒤 같은 요청 200·PG 호출 늘지 않음. 남의 교환 404. 한도 429.
  - 결과(3-H2b): `ExchangePayApiTest` 열일곱 — 「P3H2_8_준비는_설정_꺼짐_503_상태_다름_409_응답_order_id_는_교환_id_amount_는_Δ」·「P3H2_8_준비의_order_name_은_교환한_품목의_이름」·「P3H2_8_준비는_pending_차액_결제가_있으면_409」·「P3H2_8_승인_Done_이면_결제_approved_주문_exchange_shipped_가짜가_받은_orderId_는_교환_id_멱등키는_결제_행_id」·「P3H2_8_금액이_다르면_422_PG_0_결제_행_없음」·「P3H2_8_거절은_failed_새_키_승인_200」·「P3H2_8_실패로_닫힌_키를_다시_보내면_409_USED_KEY」·「P3H2_8_불명은_pending_502_키_없는_확인은_조회로_승인」·「P3H2_8_입금_대기는_pending_502」·「P3H2_8_pending_중_다른_키는_409_선점은_하나」·「P3H2_8_승인_뒤_주문이_발송_도착으로_가도_같은_요청은_200_PG_늘지_않음」·「P3H2_8_키_없는_확인은_pending_없으면_409_NO_PAYMENT」·「P3H2_8_남의_교환_다른_주문의_교환_반품_id_는_404」·「P3H2_8_같은_주문의_거부된_교환_id_로는_준비_승인_모두_409_PG_0」(계획 밖 — 잠금이 교환 행 상태도 본다)·「P3H2_8_비회원_grant_는_200_없으면_준비_승인_모두_404」·「P3H2_8_같은_교환의_여섯째_승인은_429_Retry_After」·「P3H2_8_P514_API_로_만든_차액결제대기도_승인된다」. `ledgerHolds` 여덟째 질의(4.2 의 3-H2b 불변식). 변이 V8·V9·V10·V14 Red
- **P3H2-9** (b) 관리 다시 확인·직접 받음: 다시 확인 `Done` → `exchange_shipped`·로그, 「없음」+ 41분 → `failed`, 39분 → 그대로·502. 직접 받음: `pending` 있으면 409, 없으면 `exchange_shipped`·로그 한 줄(같은 트랜잭션), **`order.return` 만 → 403·쓴 것 없음(I-4)**, 재인증 없이 403, 사유 없음 422. 승인과 직접 받음 경쟁 → 하나.
  - 결과(3-H2b): `ExchangePayAdminApiTest` 「P3H2_9_다시_확인_Done_이면_approved_exchange_shipped_로그_한_줄」·「P3H2_9_다시_확인_없음_41분이면_failed_39분이면_그대로_502」·「P3H2_9_다시_확인은_pending_없으면_409_설정_꺼짐_503」·「P3H2_9_다시_확인_전액_취소면_failed_뒤_직접_받음이_열린다」(보정 — 계획 해석 6 을 넓힘, 사용자 확인 전)·「P3H2_9_직접_받음은_pending_approved_있으면_409_없으면_exchange_shipped_로그」·「P3H2_9_직접_받음_order_return_만이면_403_쓴_것_없음」·「P3H2_9_직접_받음_재인증_없으면_403_사유_없으면_422」·「P3H2_9_직접_받음은_차액결제대기가_아니면_409」·「P3H2_9_승인과_직접_받음_경쟁은_하나」·「P3H2_9_교환_경로에_반품_id_다른_주문의_교환_id_는_404」, 계획 Review Focus 5 「P3H2_RX2_차액_결제_승인_뒤_반품_정산은_주문결제에서만」. `ReauthTargetsTest`(대상 +1 paid-directly, 대상 아님 +1 recheck). 변이 V11·V18 Red
- **P3H2-10** (a) 송장·도착: `exchange_shipped` 에서 A-510 → 교환 송장 INSERT, 다시 → UPDATE(행 하나). 송장 없이 A-506 → 409. 있으면 `delivered`·`delivered_at` = 그 시각·교환 행 `settled`. 이어 P-511 → 201(기간 안).
  - 결과(3-H2a): `ExchangeCompleteApiTest` 「P3H2_10_교환발송에서_A510_은_교환_송장을_넣고_다시_하면_고친다_주문_상태_그대로」·「P3H2_10_송장_없이_A506_은_409_있으면_delivered_delivered_at_새로_교환_행_settled」·「P3H2_10_도착_뒤_P511_은_201」, `OrderAdminApiTest` 「P3H2_10_A510_from_exchange_shipped_는_교환_발송_주문만_다른_상태는_409」. 변이 V12 Red
- **P3H2-11** (a) P-502·A-505: `returns[]` 칸 집합(교환 칸 셋, 반품 행은 null), `collected` 교환 행의 `refund_amount` 는 null, `shipments[].kind`, `refunds[].kind = exchange` 의 `items` 수량 0, 다른 주문의 교환 없음, 비회원 가림 PF-8 그대로. (b) `diff_payment`·`unpaid_days` 칸(Minor 5).
  - 결과(3-H2a): `OrdersApiTest` 「P3H2_11_교환_칸_셋과_collected_교환_행의_refund_amount_는_null」·「P3H2_11_shipments_kind_와_refunds_exchange_의_items_수량_0」·「P3H2_11_다른_주문의_교환은_없다_비회원_가림_그대로」, `AdminOrdersApiTest`·`OpenApiFileTest` 칸 집합. 변이 V16 Red(500)
  - 결과(3-H2b): `OrdersApiTest` 「P3H2_11_diff_payment_는_살아_있는_결제_먼저_없으면_가장_최근_failed_없으면_null」·「P3H2_11_P502_의_unpaid_days_는_늘_null」(계획 해석 2 — P-502 스키마에도 칸이 있다), `OrdersApiTest.RETURN_VIEW`·`OpenApiFileTest` 칸 집합
- **P3H2-12** (a) 종류 섞임: 반품 경로(collect·reject·settle)에 교환 id → 404, 교환 경로에 반품 id → 404.
  - 결과(3-H2a): `ReturnSettleApiTest` 「P3H2_12_반품_경로에_교환_id_는_404」, `ExchangeRequestApiTest` 「P3H2_12_교환_경로에_반품_id_와_다른_주문의_교환_id_는_404」, `ExchangeCompleteApiTest` 「P3H2_12_완료_경로에_반품_id_다른_주문의_교환_id_는_404_권한보다_먼저」(계획 해석 7). 변이 V13 Red(500)
- **P3H2-13** (b) A-512: 설정 없음 → 14, 0·366·소수 → 422, 바뀐 키만 기록.
  - 결과(3-H2b): `PolicyApiTest` 「P3H2_13_차액_미납_일수는_설정_없음_14_0_366_소수_422_바뀐_키만_기록」(칸 목록 + `order_exchange_unpaid_days`), `PolicyPage.test` 「차액_미납_표시_1에서_365」·「P3H_12_칸_일곱_…」
- **P3H2-14** 새 POST 에 CSRF 없으면 403·상태 그대로 — (a) 넷(P-512·collect·reject·complete), (b) 셋(P-514 승인·다시 확인·직접 받음). (a) `.cancel(` 호출처 여전히 둘(P3G-12). (b) 서명이 맞은 웹훅의 `orderId` 가 UUID 꼴 → 200·`webhook_events` 0행, 주문번호도 UUID 도 아닌 꼴 → 400 그대로.
  - 결과(3-H2a): `ExchangeRequestApiTest` 「P3H2_14_P512_수거_거부는_CSRF_없으면_403_상태_그대로」, `ExchangeCompleteApiTest` 「P3H2_14_완료는_CSRF_없으면_403_상태_그대로」, `RefundsTest` 「P3G_12_PG_취소_호출처는_Refunds_와_DepositExpiry_뿐」 그대로 Green
  - 결과(3-H2b): `ExchangePayApiTest` 「P3H2_14_P514_승인은_CSRF_없으면_403_상태_그대로」, `ExchangePayAdminApiTest` 「P3H2_14_다시_확인_직접_받음은_CSRF_없으면_403_상태_그대로」, `WebhookApiTest` 「P3H2_14_서명이_맞은_웹훅의_orderId_가_UUID_꼴이면_200_webhook_events_0행」(`P3E_3_2_…` 그대로 Green)
- **P3H2-15** 프런트와 E2E. (a) `ExchangeForm.test`·`OrderDetail.test`·`OrderPage.test`·`ExchangeActions.test`·`orderStatus.test` — I-2(`unit_difference > 0` 조합 `disabled`·글자), Minor 3(수량 0 품목 줄). E2E `shop-exchanges.spec`(CI 에서만): 손님 교환 요청(Δ < 0) → 수거 확인 → 교환 완료(재인증, 결제 설정 꺼짐 — 환불 `requested`) → 직접 돌려줌 → 송장 → 배송완료. (b) `pay/main.test`·`PaymentResult.test`·`PolicyPage.test`, I-5(승인된 차액 결제가 있으면 P-502 반품·부분 환불 폼 위·A-505 환불 예정액 옆에 「차액 결제 2,000원은 앱이 환불하지 않습니다」, 없으면 그 글자가 없다), E2E: Δ > 0 요청 → 완료 → 손님 화면 「차액 결제하기」 → 관리 직접 받음 → 송장 → 배송완료(실제 결제창은 미실행).
  - 결과(3-H2a): vitest 새 스물여섯 — `ExchangeForm.test` 아홉(I-2 「조합_줄은_차액_글자이고_품절과_더_비싼_옵션I2_는_고를_수_없다」), `ExchangeActions.test` 다섯, `OrderDetail.test` 넷(Minor 3 「Minor3_수량_0_품목_줄은_교환_차액이고_곱하기_0개가_없다」), `OrderPage.test` 여섯(Minor 3 은 「교환_차액_환불_행은_거부가_없고_확인란_뒤_직접_돌려줌_수량_0_품목_줄은_교환_차액」), `orderStatus.test` 둘(`exchangeLabel` 「일곱_갈래」·「모르는_코드는_그대로」, 「상태_넷과_종류_셋」 → 「…_넷」). E2E `shop-exchanges.spec`(비회원 교환 요청 — 더 비싼 옵션은 막힘 → 수거 확인 → 교환 완료(재인증, `disabled` — 환불 「접수」·거부 없음) → 직접 돌려줌(재인증) → 교환 송장 → 배송 완료로 → 손님 「완료」·「교환 차액 환불 · 직접 송금으로 환불됨」·「… 교환 차액 = 2,000원」, 320px 넘침 없음, 장부·재고·송장·작업 로그 SQL 단언) — **로컬 미실행, PR CI 에서 확인**
  - 결과(3-H2b): vitest 새 열아홉 — `pay/main.test` 둘, `PaymentResult.test` 여섯(「P3H2_15_…」), `App.test` 하나(「P3H2_15_exchange_success_와_fail_은_쇼핑몰_화면」), `OrderDetail.test` 셋(I-5 「approved_차액_결제가_있으면_반품·교환_내역_위와_반품·부분_환불_폼_위에_I5_글자_없으면_없다」, 계획 Review Focus 2·3), `ExchangeForm.test` 하나(I-2 시험은 「조합_줄은_차액_글자이고_품절만_고를_수_없다」로), `ExchangeActions.test` 넷(표 시험은 양수 차액도 「교환 완료」로), `OrderPage.test` 하나(I-5), `PolicyPage.test` 하나. E2E `shop-exchanges.spec`: 기존 시험의 「검정 +3,000원」은 고를 수 있고, 새 「차액이_양수인_교환_요청_완료_차액_결제하기_직접_받음_송장_도착」(검정 +3,000원 요청 → 수거 확인 → 교환 완료(재인증 없음) → 손님 「차액 결제 대기」·「차액 결제하기」(누르지 않음) → 차액 직접 받음(확인란·사유·재인증) → 교환 송장 → 배송 완료로 → 손님 「완료」·「배송완료」, 320px 넘침 없음, 차액 결제·환불 행 0·재고·작업 로그 「차액 직접 받음 3000」 SQL 단언) — **로컬 미실행, PR CI 에서 확인. 실제 결제창은 미실행**
- **P3H2-16** (b) A-508 대사(I-3): 승인된 차액 결제 행에 가짜 조회 `Done(orderId = 반품 id, 같은 키·금액)` → `diff = match`, `Done(orderId = 주문번호, 같은 키)` → `other_order`. 주문결제 행은 그대로 주문번호로 견준다(기존 시험 Green). 차액 결제 행의 「반영」은 없다(`resolvable = false`).
  - 결과(3-H2b): `ReconcileApiTest` 「P3H2_16_차액_결제_행은_반품_id_로_견준다_주문번호면_other_order_반영_없음」, 「P3E_8_끝난_결제_교환차액_409_…」는 `diffPending` + `diffPayment(pending)` 행으로 준비(단언 그대로). 변이 V19 Red

### 6.2 변이 — 돈·재고·상태·권한

| V | 단계 | 변이 | 잡는 시험 |
|---|---|---|---|
| V1 | a | 거부의 `stock + q` 를 지움 | P3H2-3 |
| V2 | a | P-512 의 `stock − q` 를 지움 | P3H2-3·4 |
| V3 | a | 같은 상품 검사 / 노출 검사를 지움 | P3H2-2 |
| V4 | a | Δ 부호를 뒤집음 / 본문에서 읽음 | P3H2-2 |
| V5 | a | 완료의 상한 `min` 을 지움 | P3H2-6 |
| V6 | a | 차액 환불이 `refund_items` 를 만들지 않음 | P3H2-6(개요 ⑥) |
| V7 | a | Δ < 0 완료의 `covers(ORDER_REFUND)` 를 지움 | P3H2-6 |
| V8 | b | P-514 금액 대조를 지움 | P3H2-8 |
| V9 | b | 결과 불명을 `failed` 로 | P3H2-8(재결제 → 이중 청구) |
| V10 | b | 입금 대기를 승인으로 | P3H2-8 |
| V11 | b | 직접 받음의 `pending` 검사를 지움 | P3H2-9 |
| V12 | a | A-506 교환 짝의 송장 검사를 지움 | P3H2-10 |
| V13 | a | `ReturnController.snapshot` 의 `kind` 술어를 지움 | P3H2-12 |
| V14 | b | 선점 `ON CONFLICT` 술어 + 앱 검사를 지움 | P3H2-1·8 |
| V15 | a | P-512 의 재교환 검사를 지움 | P3H2-2 |
| V16 | a | `OrderParts` 의 `kind` 술어를 지움(교환 행에 환불 예정액) | P3H2-11 |
| V17 | a | complete 의 Δ > 0 409 를 지움(I-1) | P3H2-5(a) |
| V18 | b | 직접 받음의 `covers(ORDER_REFUND)` 를 지움(I-4) | P3H2-9 |
| V19 | b | 대사 비교 값을 주문번호로 되돌림(I-3) | P3H2-16 |

### 6.3 바뀌는 기존 시험(스펙 변경)

- (a) `MigrationTest` 「V27_…」·「V28_…」 의 `refunds`·`refund_items`·`returns` CHECK 단언(수량 0·`exchange`·스냅샷), `SystemApiTest` 판 `29`, `OrdersApiTest`·`AdminOrdersApiTest` 칸 집합, `OrderAdminApiTest.P3F_8_거부들` 의 A-510 `from` 422 글자(A-506 짝 422 글자는 그대로), `ReauthTargetsTest`(대상 +1 complete — 조건부라 Δ < 0 경우로 센다, 대상 아님 +2 collect·reject), `OpenApiFileTest`·`schema.d.ts`, `ledgerHolds`, `orderStatus.test`(`REFUND_KIND` 넷).
- (b) `SystemApiTest` 판 `30`, `PolicyApiTest`·`PolicyPage.test` 칸 여섯 → 일곱, `ReauthTargetsTest`(대상 +1 직접 받음, 대상 아님 +1 다시 확인), (`WebhookApiTest.P3E_3_2_서명이_맞고_주문번호가_없으면_400_행_0` 은 그대로 — 꼴 시험 값 `order-FAKE-1` 은 UUID 꼴이 아니다), `OpenApiFileTest`·`schema.d.ts`.

### 6.4 미실행으로 남길 것

- 실제 토스 결제창·승인·취소 왕복, 실패 뒤 같은 `orderId` 재사용(PX-13 미확인) — 바깥 호출 금지.
- 메모리 측정 — Phase 3 끝에 한 번.

---

## 7. Task 나누기

3-H2a 는 `docs/superpowers/plans/2026-12-17-phase3h2a-exchange.md` 가 정한다. 3-H2b 는 제안이고 3-H2b 계획이 정한다.

| # | 단계 | 내용 |
|---|---|---|
| 1 | 3-H2a | 실측 1·V29·종류 술어(PX-24 — `snapshot`·`OrderParts`)·`ReturnView` 교환 칸 셋·`RefundFixture.exchangeRow`, P3H2-1(a)·11(반품 칸)·12(반품 경로) |
| 2 | 3-H2a | 고를 조합 GET·P-512(Δ > 0 은 422)·수거 확인·거부(재고 예약·해제), 실측 2, P3H2-2(a)~4·12(교환 경로) |
| 3 | 3-H2a | 교환 완료(Δ ≤ 0, Δ > 0 은 409)·`send`·`Refunds` 넓힘(PX-23)·`ledgerHolds`, P3H2-5(a)·6(도착 전) |
| 4 | 3-H2a | A-510·A-506 교환·`shipments[].kind`, P3H2-6(도착 뒤)·10·11(송장·환불 칸), 백엔드 전체 |
| 5 | 3-H2a | 쇼핑몰 화면(교환 요청·내역, I-2, Minor 3) |
| 6 | 3-H2a | 관리 화면(교환 행 단추·송장·도착, Minor 3) |
| 7 | 3-H2a | E2E spec(CI)·예산·문서 |
| 8 | 3-H2b | V30·P-514 준비·승인(`ExchangePayController`)·웹훅 입구 한 줄·Δ > 0 막음 셋을 지움, P3H2-1(b)·2(b)·5(b)·8·14(b) |
| 9 | 3-H2b | 관리 다시 확인·직접 받음(I-4)·미납 표시·A-512 칸·`diff_payment`(Minor 5)·A-508 비교 값(I-3), P3H2-7·9·11(b)·13·16 |
| 10 | 3-H2b | 결제 입구·`PaymentResult` 교환 갈래·「차액 결제하기」·관리 단추·미환불 문구(I-5) |
| 11 | 3-H2b | E2E·예산·문서 |

---

## 8. 구현에서 실측(1 은 3-H2a Task 1, 2 는 Task 2, 3 은 3-H2b 첫 Task)

1. 행이 있는 `returns`·`refunds`·`refund_items`·`shipments` 에 V29(3-H2b 는 `payments` 에 V30) — 표 재작성 여부(`pg_relation_filenode`), 기존 행이 새 CHECK 를 지나는지.
  - 결과(3-H2a): 영구 시험 `MigrationTest` 「V29_행이_있는_표에_V29_는_다시_쓰지_않는다」. 판 28 에 반품 `collected` 하나·환불 둘(`return`·`partial`)·환불 품목 둘·최초 송장 하나를 넣고 V29 를 올렸다. filenode 넷 그대로(다시 쓰지 않음), 행 여섯이 그대로 새 CHECK 를 지나고 새 칸(`returns` 셋·`shipments.return_id`)은 NULL
  - 결과(3-H2b): 영구 시험 `MigrationTest` 「V30_행이_있는_표에_V30_는_다시_쓰지_않는다」. 판 29 에 주문결제 `approved`·`pending` 둘(주문 둘)을 넣고 V30 을 올렸다. `payments` filenode 그대로(다시 쓰지 않음), 두 행이 그대로 새 짝 CHECK 를 지나고 `return_id` 는 NULL
2. P-512(주문 → 상품 → 조합 → 품목)와 주문 생성(상품 → 조합)·관리 조합 수정·결제대기 만료(주문 → 조합)를 엇갈려 돌려 교착이 없는지(2.7 추정).
  - 결과(3-H2a): 시험 + 대조(추정). 시험은 `ExchangeRequestApiTest` 「P3H2_4_같은_주문의_P512_둘은_하나만_201」(주문 행)과 「P3H2_4_P512_와_주문_생성이_마지막_재고_하나를_두고_하나만」(조합 행을 쥔 동안 둘이 기다린 뒤 하나만 잡고 재고 0)이다. 잠금 차례는 코드를 읽어 대조했다 — P-512 주문 → 상품 KEY SHARE → 조합 → 품목, 주문 생성 장바구니 → 유형 → 상품 KEY SHARE → 조합(`CheckoutController.LOCK_PRODUCTS`·`LOCK_VARIANTS`), 결제대기 만료 주문 → 상품 KEY SHARE → 조합(`PaymentExpiry.LOCK_PRODUCTS`·`LOCK_VARIANTS` — 「주문 → 조합」 사이에 상품이 있다), 관리 조합 수정 상품 NO KEY UPDATE → 조합(`VariantsController`), 상품 지우기 상품 FOR UPDATE → CASCADE. 모두 상품 → 조합 차례이고 주문 생성·조합 수정·상품 지우기는 주문 행을 잡지 않아 순환이 없다(추정 — 엇갈린 부하 실측은 하지 않았다)
3. (3-H2b) `ON CONFLICT (return_id) WHERE kind = 'exchange_diff' AND status <> 'failed'` 가 부분 색인 `payments_exchange_live_key` 를 고르는지(3-D 선점과 같은 꼴).
  - 결과(3-H2b): 영구 시험 `MigrationTest` 「V30_선점_ON_CONFLICT_는_부분_색인을_고른다」. 계획 「SQL 글자」의 선점 문장 그대로 — 첫 번 1행(금액은 교환 행의 2,000), 다른 키로 두 번째 0행(42P10 아님), 첫 행을 `failed` 로 바꾼 뒤 다시 1행

---

## 9. 원문·3-H1 과 달라지는 곳

| 원문·3-H1 | 이 스펙 | 결정 |
|---|---|---|
| 차액은 수거 확인 트랜잭션에서(원문 19:1561) | P-512 요청 때 | PX-2 |
| 같은 상품이면 품목 여럿(원문 `OpenReturn`) | 품목 하나 | PX-4, RX-7 |
| 음수 차액 −Δ 전액(원문 `CompleteExchange`) | 품목 몫으로 자름 | PX-9 |
| 교환 수거 때 귀책·배송비 기록(원문 `ConfirmPickup`) | 적지 않음 | PX-7 |
| `return_items.is_open`·`차액결제대기`·`교환발송` 반품 상태(원문 30) | 주문 상태 + 반품 행 넷 | PX-6 |
| P-514 멱등키 = 결제 키(원문) | 결제 행 id(3-D) | PX-12 |
| 차액 입금 대기 → 실패(원문 19:1577) | 결과 불명(`pending`) | PX-12, RX-8 |
| 반품 환불만 `refund_items`(3-H1 PH-9) | 교환 차액 환불도 — 수량 0 | PX-10 |
| `refund_items.quantity` 1~999(V27) | 0~999 | PX-10 |
| 차액미납 → A-511 목록 상단(원문 19:1588) | A-505 표시만 | PX-20 |
| 차액결제대기 출구 없음(원문) | 직접 받음 | PX-19, RX-6 |
| 교환한 품목의 재교환 검사 없음(원문 코드) | 409 | PX-4, RX-10 |

### 9.1 Ruling — 앞 단계 결정을 넓히는 곳(주 세션 승인)

1. **3-F PF-9**: A-506 짝 둘 → 셋(`exchange_shipped → delivered`, 송장 필요). 도착이 `delivered_at` 을 적는 것은 PF-14 그대로(PX-15·16).
2. **3-F PF-10**: A-510 의 `from` 에 `exchange_shipped` — 교환 송장은 상태를 옮기지 않는다(PX-14, RX-9).
3. **3-H1 V28**: `returns_snapshot_check` 를 `kind` 로 가르고 `returns_no_update_cols` 를 새 칸을 넣어 다시 만든다. 상태 CHECK·열린 색인은 그대로(PX-6).
4. **3-G V27·PG-13·PG-31**: `refund_items.quantity` 0 허용, `refunds_kind_check`·`refunds_cancel_amount_check`·`refunds_return_pair_check` 를 간다, 교환 차액 환불의 거부 409·직접 확인 허용(PX-10·23).
5. **3-D·3-E**(3-H2b): 결제 판정 함수 둘을 교환 id 로 다시 쓴다(고치지 않는다). 웹훅 입구에 UUID 꼴 200 한 줄, A-508 대사 목록이 차액 결제 행을 반품 id 로 견준다(PX-12, I-3).
6. **뒤집지 않은 것**: `OrderStatus` 25쌍, `SiteTypeController.TERMINAL`, 3-G PG-7 식·PG-15·`send`·`LOCK_PAYMENT`, 3-H1 PH-11 의 「반품이 열린 동안 거부 409」 범위.

---

## 10. 사용자 확인 전·미룸

### 10.1 사용자 확인 전

| # | 해석 | 다르게 하려면 |
|---|---|---|
| **RX-1** | **(돈) 차액 = 두 조합의 요청 순간 `price_delta` 차 × 수량.** 할인을 넣지 않고, 주문 뒤 옛 조합의 `price_delta` 를 고쳤으면 고친 값이 든다 | `order_items` 에 조합 차액 스냅샷(V23 고침, 기존 행 없음) 또는 `(지금 단가) − unit_price` |
| **RX-2** | **(돈) 양수 차액은 나중 반품·부분 환불에서 돌려주지 않는다**(미환불). 앱 밖(PG 상점관리자)에서만. 화면이 「차액 결제 n원은 앱이 환불하지 않습니다」로 알린다(I-5) | 차액 결제 환불 — 3-G 를 결제 둘로 넓힘 |
| **RX-3** | **(돈) 음수 차액 환불은 품목 몫까지만이고, 같은 품목의 교환하지 않은 단위를 먼저 반품하면 그 차액을 먼저 뺀다**(PX-10 손셈 2,000 — 교환품을 갖고 있으면 3,000 미환불). → 3-H3 스펙이 (다)로 바꿨다(반품 요청이 원래·교환 옵션 수량을 나눠 받는다, V31) | 단위별 몫 기록(표 추가) |
| **RX-4** | (돈) 교환 왕복 배송비는 앱이 받지 않는다 — 원문에 없다 | 수거 때 배송비 스냅샷 + Δ 에 더함 |
| **RX-5** | 교환 도착이 `delivered_at` 을 다시 적어 **모든 품목의 반품 기간이 다시 열린다** | 그대로 두기(PX-16 버린 대안 — 조건·자동 확정 건너뜀 필요) |
| **RX-6** | **(돈) 「차액 직접 받음」 출구** — 사람의 말만 믿고(`order.refund`·재인증·사유·로그) 발송한다. 1~99원 차액도 여기로 | 출구 없음(영구히 막힘) / 1~99원 요청 422 |
| **RX-7** | 한 교환 = 품목 하나. 주문당 열린 건 하나(PH-2)라 두 품목 교환은 차례로 | 원문처럼 여럿 — GAP-43 을 다시 연다 |
| **RX-8** | 차액 결제의 입금 대기를 실패가 아니라 결과 불명으로 둔다(원문 19:1577 과 다름) | 원문처럼 실패 — 나중 입금이 기록 없이 남을 수 있다 |
| **RX-9** | 교환 완료·P-514 승인이 곧바로 「교환발송」이고 송장은 그 뒤 — 송장 없는 교환발송 구간이 있다(도착은 송장을 요구) | 송장 입력이 교환발송으로 옮김 — 차액 결제 뒤 상태가 거짓 |
| **RX-10** | **(돈) 교환한 품목은 다시 교환할 수 없다** — 수량 2 가운데 1개를 바꾼 뒤 나머지 1개도 막힌다. 반품·부분 환불은 된다 | 남은 원래 조합 단위 수(`quantity − settled − Σ 그 품목의 rejected 아닌 교환 q`) 안에서 허용 |

### 10.2 미확인

- 토스: 실패·중단된 결제 뒤 같은 `orderId` 로 결제창을 다시 여는 것(PX-13). 공식 문서는 승인·취소된 번호만 거부한다고 적는다.

### 10.3 미룸

1. 손님의 교환 철회 — 원문에 경로가 없다. 관리자가 거부한다.
2. 고를 조합 GET 과 P-512 사이에 관리자가 `price_delta` 를 바꾸면 손님이 본 Δ 와 저장된 Δ 가 다르다 — 응답·주문 상세가 저장된 Δ 를 보이고, 요청 단계에서는 관리자가 거부할 수 있다.
3. 교환한 품목도 주문 품목 표시는 옛 옵션 스냅샷이다(FR-612) — 「반품·교환 내역」이 「옛 → 새」를 보인다.
4. 차액 결제의 웹훅은 기록 없이 200 이다(PX-12). 닫는 길은 두 「다시 확인」.
5. 요청 뒤 관리자가 새 조합이나 상품을 숨겨도 교환은 이어진다 — 숨김은 판매 중단이고 잡힌 재고와 교환 건은 그대로다. 보낼 수 없으면 수거 전에 거부한다(Minor 2 — 검토 원문 없이 해석).
6. 교환품 도착은 관리자가 A-506 으로 적는다 — 택배 조회·기간 경과로 자동 도착 처리는 없다(GAP-32, 3-F 10절과 같다)(Minor 6 — 검토 원문 없이 해석).

## 11. 검토 반영(Critical 0)

| 항목 | 반영한 곳 |
|---|---|
| I-1 3-H2a complete 의 Δ > 0 은 409 | 0.1, PX-9, 2.3, 2.8 #16, P3H2-5(a), V17 |
| I-2 3-H2a 화면은 Δ > 0 조합을 못 고름 | 0.1, 5절 3-H2a |
| I-3 A-508 차액 결제 행은 반품 id 로 견줌 | PX-1·12, 2.4, 3절, P3H2-16, V19, 9.1-5, 10.2 에서 지움 |
| I-4 직접 받음에 `order.refund` | PX-19, 2.4, 2.8 #15, 3절, 5절, P3H2-9, V18, RX-6 |
| I-5 「차액 결제 n원은 앱이 환불하지 않습니다」 | 5절 3-H2b, P3H2-15(b), RX-2 |
| Minor 1 `RETURN_JUST_CLOSED` 커밋됨 | 2.6 |
| Minor 2·6 | 10.3 의 5·6 — 검토 원문을 받지 못해 해석해 적었다(주 세션 확인) |
| Minor 3 수량 0 품목 줄 | 5절 3-H2a, P3H2-15(a) |
| Minor 4 고를 조합 GET | 남긴다 — PX-21 버린 대안 |
| Minor 5 `diff_payment` 는 3-H2b | 3절, P3H2-11(b) |

## 사용자 확인 전 — 최종 보고 항목

- **나눔(확정)**: 3-H2a 교환(V29, Task 일곱)·3-H2b 차액 결제(V30, Task 넷), 3-J 후보 V31. 3-H2a 동안 Δ > 0 은 P-512 422·complete 409·화면에서 못 고름.
- **돈**: RX-1(차액 식), RX-2(양수 차액 미환불 — 3-H2b 가 P-502·A-505 에 알린다, I-5), RX-3(음수 차액 몫 자름·먼저 뺌), RX-4(교환 배송비 없음), RX-6(직접 받음 — `order.refund` 도, I-4), RX-10(재교환 금지).
- RX-5(도착이 반품 기간을 다시 엶), RX-7~RX-9, Ruling 1~5(9.1).
- 토스 `orderId` 재사용 미확인(PX-13), `shop` 묶음 예산 추가 초과(추정).
