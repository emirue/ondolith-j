# Phase 3-G 설계 — 취소·부분 환불·영수증

작성 2026-12-13(파일 이름의 날짜는 지시문이 정했다), 스펙 담당(역할 에이전트). **사용자 확인 전.** 브랜치 `feat/phase3g-refunds`(main `8b57d18` 위 — 3-F PR #39 머지 뒤). 원문 ondolith 는 읽기만 했다. 토스는 공식 문서만 읽었고(`docs.tosspayments.com`·context7) `api.tosspayments.com` 은 부르지 않았다(부록 A).

- **돈이 나가는 첫 단계다.** 3-D·3-E 는 돈을 받았고, 3-G 는 돌려준다. 손님은 배송 전 주문을 취소하고(P-506) 품목 단위 환불을 요청한다(P-507). 관리자는 환불을 접수·실행·거부하고 결과 불명을 닫는다(A-507). P-508(환불 상태)·P-509(영수증)는 P-502 응답과 화면 하나로 흡수한다.
- **뒤집지 않는다**(넓히는 셋은 13.2): 잠금 순서 `orders → products(KEY SHARE, id 순) → product_variants(id 순) → order_items(id 순) → payments`(3-G 는 끝에 `refunds` 를 더한다), 비교-교환 전이 `OrderStatus.move`(고치지 않는다 — 표의 `paid·preparing → cancelled`, `in_transit·delivered → refunded` 를 그대로 쓴다), PG 호출은 DB 연결 밖(3-D PD-13), 3-E R-9(`PARTIAL_CANCELED` 는 pending 결제에서 「정하지 못함」 — 그대로), 3-E R-7(입금 기한의 입금 전 취소). **3-F 의 구매확정 둘, 3-C 의 전환 검사, 3-E 의 A-508 승인 결제 판정만 넓힌다(13.2 Ruling 1~3).**
- **입력**: 개요 3-G 절(292~298행)·1.4(수량 환불액 식·부분 취소 배송비·결과 불명 14일), 원문 11·12 P-506~P-509, 13 A-507, 14 5절(14:152-170)·5-1(14:191-203), 15 2.2·5.3-1(15:519·542), 19 P-506·P-507(19:1313-1405)·A-507(19:3479-3545), 30 `payments`·`refunds`·`refund_items`·불변식·잠금 순서(30:1104-1203·1475-1489), 50 「멱등성」·정책값(50:160-175·237-251), 81 W3-17·W3-25·W3-31, 85 GAP-11, 86 5.12·5.16. 원문 코드는 근거로만: `internal/commerce/refund.go`(`RequestRefund`·`CancelOrder`·`refundCloseTarget`·`executeRefund`).
- **표기**: 「확인」은 이 작업에서 파일·문서를 직접 연 사실(`파일:줄`), 「추정」은 보지 않은 판단(9절에서 재거나 8.4 에 미실행), 「임의값」은 근거 없이 정한 수치.
- **문서만 썼다.** 코드·빌드·시험·측정은 하지 않았다. **번호**: 결정 `PG-n`, 완료 기준 `P3G-n`, 승인 전 해석 `R-n`, 변이 `Vn`, 마이그레이션 「V27」.

---

## 0. 목표·범위

### 0.1 목표

- 배송 전(`paid`·`preparing`) 주문은 손님이 직접 취소한다 — 주문은 곧바로 `cancelled`, 재고는 원래 수량 전부 돌아가고, 남은 결제액이 결제 수단으로 돌아간다.
- 품목 단위 환불은 손님이 요청하고(행만) 관리자가 실행한다. 금액은 서버가 스냅샷에서 식 하나로 셈하고, 전 수량을 어떤 순서로 나눠 환불해도 합이 할인후 금액과 1원도 다르지 않다.
- 누적 환불은 결제액을 넘지 않는다 — **DB CHECK** 가 막는다(애플리케이션 검사를 지워도). 같은 요청 키는 한 건이다.
- PG 취소는 한 함수(`Refunds.send`)만 부르고, 늘 **조회 먼저**다. 결과를 모르면 같은 `Idempotency-Key` 로 14일 안에서만 다시 보낸다. 새 키는 PG 잔액이 그대로임을 조회가 보인 뒤에만 쓴다 — **미환불이 이중 환불보다 낫다**(원문 19 A-507).
- 손님은 주문 상세에서 취소·환불 상태와 주문서(영수증)를 본다. 관리자는 A-505 에서 환불을 다루고, A-508 은 환불된 결제를 이상으로 그리지 않는다.

### 0.2 범위

| 항목 | 이 단계가 만드는 것 |
|---|---|
| P-506 | `POST /api/shop/orders/{orderNo}/cancel` — 전체 취소만 |
| P-507 | `POST /api/shop/orders/{orderNo}/refunds` — 요청 행만 |
| P-508·P-509 | P-502 응답의 `refunds[]`·품목 `settled_quantity`, 화면 `/orders/:orderNo/receipt`(새 API 없음) |
| A-507 | `POST /api/admin/shop/orders/{orderNo}/cancel`·`…/refunds`·`…/refunds/{id}/execute·recheck·reject·resolve`, A-505 의 「취소·환불」 구역 |
| 어댑터 | `PgPayment.balance`, `TossGateway` 취소 거절 표 |
| 넓히는 것 | A-508 의 승인 결제 판정, P-510·자동 확정(열린 환불), 사이트 유형 전환 검사(열린 환불) |
| 데이터 | `V27__refunds.sql` — `refunds`·`refund_items`, `payments.refunded_amount`, `order_items.settled_quantity`, `order.cancel`·`order.refund` 시드 |

### 0.3 범위 밖

- **3-H**: 반품·교환(`return_*`), `refunds.return_id`, 반품 정산(그 정산이 지날 함수의 자리만 PG-1·11절), 교환차액 결제의 환불.
- **3-I**: 배송 뒤 남은 환불 물건의 입고(A-514). 3-G 는 A-505 에 「환불 n · 남은 m」만 보인다. **3-J**: 대시보드 환불 합.
- 가상계좌 환불 계좌 입력(PG-18), 현금영수증·세금계산서(원문 50 — PG 위임), 환불 사유 코드 목록(원문 19:1728 — 자유 글자만), 웹훅으로 환불 확정(PG-24), 실제 토스 왕복·메모리 측정(8.4).

### 0.4 결정 → 절

| 결정 | 이 스펙 |
|---|---|
| CQ7 (가)(선점 커밋 → 호출 → 기록) | PG-5, 2.2 |
| CQ13 (가)(돈 작업 로그는 같은 트랜잭션) | PG-26 |
| CQ14 (가)(영문 코드) | `refunds.status` 넷·`kind` 둘·`requester` 둘 |
| CQ15 (가)(권한은 처음 쓰는 단계) | PG-27 — `order.cancel`·`order.refund` |
| 잠금 순서 | 2.6 — 끝에 `refunds` |

---

## 1. 결정(번호·근거·버린 대안)

| # | 결정 | 근거 | 버린 대안 |
|---|---|---|---|
| **PG-1** | **파일.** 새: `commerce.payment` 의 `Refunds`(금액 식·접수·선점·보내기·기록·종료 — PG 취소를 부르는 유일한 곳)·`RefundController`(처리기 일곱: 손님 둘·관리 다섯). 고침: `PaymentGateway`(`PgPayment.balance`), `TossGateway`(취소 거절 표·`balanceAmount` 읽기), `ReconcileController`(승인 결제 갈래 — PG-23), `OrderParts`(`OrderLine` 에 `id`·`settledQuantity`, 새 `RefundView`), `OrdersController`(P-502 칸·P-510 — PG-21), `AdminOrdersController`(A-505 칸), `AutoConfirm`(PG-21). 코어: `Permission` 둘, `OperationLog.Action` 둘, `SiteTypeController.OPEN_ORDERS`(PG-22). **예외 하나**: `DepositExpiry` 의 입금 전 전액 취소(`DepositExpiry.java:127`, 3-E R-7)는 환불이 아니라(돈을 받지 않았다) 그대로 둔다 — `.cancel(` 호출처는 정확히 둘이다(P3G-12) | 개요 완료 기준 ⑥(원문 86 5.12 「한때 호출처 0」). `payment` 패키지에 두는 까닭: `PaymentController.mask`·`PaymentSettings`·`PaymentExpiry` 의 재고 문장 셋(`PaymentExpiry.java:38-45`, 확인)이 package-private 이다 | 새 패키지 `commerce.refund` — 그 셋을 public 으로 열어야 한다. 손님·관리 처리기를 두 파일로 — 같은 함수를 부르는 얇은 처리기가 두 곳에 흩어진다 |
| **PG-2** | **환불 한 건의 상태 넷**: `requested`(선점됨·보내지 않음) → `sent`(보냄 — 결과를 아직 적지 못함, 결과 불명 포함) → `done`(PG 가 돌려줌) / `rejected`(보내지 않기로 함 — 선점을 푼다). `sent → requested` 는 조회가 「PG 잔액 그대로」를 보인 뒤에만(PG-5). `done`·`rejected` 는 끝이다(트리거). 원문 `요청·승인·완료·거부` 와 1:1 이다 | 원문 30:1176(상태 넷), 19:3485(「결과를 모른 채 `승인`에 멈춘 건」) | 「실행 중」과 「결과 불명」을 나누기 — 프로세스가 호출 도중 죽으면 DB 는 둘을 가를 수 없다 |
| **PG-3** | **키 둘.** ① 요청 키 `request_key` — 화면이 폼을 열 때 만든 UUID v4(소문자 36자, 아니면 422 `errors.request_key`), `UNIQUE (order_id, request_key)`. 같은 주문의 같은 키는 **처리 전에** 찾아 첫 건을 200 으로 돌려준다(다시 보내지 않는다). ② PG `Idempotency-Key` — 서버가 `refund-<refunds.id>-<attempt>` 로 만든다 | 공식: 중복 판정은 「멱등키·API 키·주소·메서드」이고 본문은 들지 않는다(부록 A) — 손님 키를 PG 키로 쓰면 다른 금액의 요청이 첫 응답을 받는다. 원문 19:1368(키를 주문과 묶는다 — 남의 키를 알아도 남의 요청을 막지 못한다. POST 마다 서버가 키를 만들던 판은 UNIQUE 가 막을 것이 없어 두 건이 접수됐다) | 원문의 P-508 서버 발급 — SPA 는 폼을 열 때 화면이 만들면 같고, 발급 경로가 하나 준다. 키를 전역 UNIQUE — 남의 키로 남의 요청을 막는다 |
| **PG-4** | **14일의 기준 시각은 `sent_at`** — 그 시도(attempt)의 선점 커밋 시각(DB `now()`). 다시 보내기는 `clock_timestamp() < sent_at + interval '14 days'` 일 때만. 새 시도는 `sent_at` 을 다시 찍는다 | 원문 50:174·19:3533·86 5.16(접수 14일·키 15일), 공식 15일(부록 A). 선점 커밋이 토스 첫 요청보다 이르므로 늘 짧게 잰다. 손님 요청(`created_at`)은 며칠 기다릴 수 있어 기준이 될 수 없다 | `refunds.created_at` — 원문 글자지만 요청 뒤 실행까지 걸린 날만큼 창이 줄거나(관리자가 늦으면 0) 뜻이 흐려진다 |
| **PG-5** | **보내기는 조회 먼저**(2.2). PG 가 취소한 합 `c = totalAmount − balance`, 우리 `done` 합 `d` 를 견준다: `c = d` 면 보내고, `c = d + 이 건` 이면 보내지 않고 `done`(상점관리자에서 이미 돌려준 것), 그 밖은 보내지 않고 사람에게(`mismatch`). **새 `Idempotency-Key`(attempt + 1)는 조회가 `c = d` 를 보인 뒤에만** — 거절 뒤, 14일 뒤. 결과를 적는 쓰기는 주문 행 잠금 뒤 `d` 를 다시 읽어 조회 때와 같을 때만 한다 | 원문 19:3530(PG 호출을 선점보다 먼저 하지 않는다), 3-D I-3(거절도 조회 한 번 뒤에만 실패), 공식: 오류 응답도 재생한다(영문 api-guide)·적지 않음(한국어 인증 문서) — 엇갈린다(부록 A). 시크릿 키를 바꾸면 같은 키도 새 요청일 수 있다(추정 — 판정 기준에 API 키가 든다) | 원문처럼 거절이면 같은 키로 다시 — 오류 재생이 맞으면 영영 같은 거절이다. 거절이면 바로 새 키 — `ALREADY_CANCELED_PAYMENT` 꼴(앞 시도·상점관리자 취소가 이미 됨)을 두 번 돌려준다 |
| **PG-6** | **결제당 `sent` 하나** — 부분 UNIQUE `refunds_payment_sent_key (payment_id) WHERE status = 'sent'`. **보내기와 조회로 `done` 을 적는 모든 길**이 같은 결제에 이 건 밖의 `sent` 가 있는지를 조회 전(0 단계)과 주문 잠금 뒤 두 번 보고 409 「다른 환불을 보내고 있습니다」(`busy`). DB 는 선점의 둑이다 | `cancels[]` 와 우리 행을 짝지을 칸이 없다 — 국내 결제의 `cancelRequestId` 는 늘 null(공식, 부록 A). 합 비교가 하나로 정해지려면 진행 중이 하나여야 한다. 조회로 닫는 길도 막는 까닭: 금액이 같은 두 건이 한 번의 취소를 서로 제 것으로 읽어 돈은 한 번, 기록은 두 번이 된다 | `transactionKey` 로 짝짓기 — 결과 불명 건은 그 키를 모른다 |
| **PG-7** | **금액은 서버가 셈한다.** 품목 i 의 수량 q: `floor(net × (s+q) / n) − floor(net × s / n)`, `net = line_amount − discount_amount`, `n = quantity`, `s = settled_quantity`(Java `long` — 최대 2×10⁹ × 999). 한 요청의 합이 0 이면 422 「환불할 금액이 없습니다」. **배송비는 전체 취소에만 든다.** 받지 않는 칸: 금액·가격·`refunded_amount`·상태·계좌·결제 키(실려 와도 읽지 않는다 — 원문 19 C9, 19:53) | 원문 19:1379-1392·50:238-239, 개요 1.4. 단조이고 마지막 수량이 나머지를 가져간다 | 단가 × q — 할인 붙은 품목에서 합이 어긋난다(원문 예 13,000×2 − 1,000) |
| **PG-8** | **선점 두 칸 + CHECK.** `payments.refunded_amount`(= `requested·sent·done` 합 — 「나간 돈」이 아니다)와 `order_items.settled_quantity`, CHECK `BETWEEN 0 AND amount`·`BETWEEN 0 AND quantity`. 접수 트랜잭션이 **더하고**, `rejected` 가 같은 트랜잭션에서 **뺀다** — 대입하지 않는다. 같은 주문의 요청은 주문 행 잠금이 줄 세우므로 CHECK 는 앱 결함의 둑이다(W3-17 시험은 SQL 로 상한 근처를 만든다 — P3G-5) | 원문 30:1134·1199(선점액)·1110(`settled_quantity` 는 같은 꼴), W3-17(「DB CHECK 에서 실패」), 원문 `CancelOrder` 주석(대입하면 앞선 선점이 지워져 CHECK 가 못 막는다) | 트리거로 합 재계산 — 표 셋을 읽는 트리거가 생긴다. 잠금만 — 「애플리케이션 검사를 지워도」가 성립하지 않는다 |
| **PG-9** | **P-506 은 전체 취소만**(품목·수량을 받지 않는다). 상태 `paid`·`preparing` 만(그 밖 409 「배송이 시작된 주문은 취소할 수 없습니다 — 부분 환불을 요청하세요」, `awaiting_deposit`·`payment_pending` 도 409 — 입금 기한·결제대기 만료가 닫는다). 트랜잭션 하나(2.3) → 커밋 → `send`. 환불이 거절·불명·꺼짐이어도 **주문은 이미 취소다** — 200 에 환불 상태를 싣는다 | 원문 코드 `CancelOrder`(전체), 원문 19:3485 「`cancel` 은 P-506 과 같은 `CancelOrder`」, 원문 14 5-1(배송 전은 손실이 한쪽 — 즉시 전이), 개요 3-G 「P-506(배송 전 즉시 취소·재고 전부 복원)」 | 원문 19:1321-1322 의 품목·수량 입력 — 원문 코드·개요와 어긋나고(R-1), 배송 전 부분 취소는 P-507 이 한다 |
| **PG-10** | **A-507 전체 취소** `POST /api/admin/shop/orders/{orderNo}/cancel` — P-506 과 같은 `Refunds.cancel`, `@AdminPermission(ORDER_CANCEL)` + 재인증, `recordInTx(ORDER_CANCEL)`. 남은 금액이 0 이면(배송 전 품목·배송비가 모두 이미 선점됨) 환불 행 없이 옮기고 재고만 — 행이 없으니 같은 키의 두 번째 요청은 409 「이미 취소된 주문입니다」(결과는 같다) | 원문 19:3485·3507(전체 취소는 `order.cancel` + 재인증) | — |
| **PG-11** | **P-507** — 상태 `paid`·`preparing`·`in_transit`·`delivered` 에서 요청 행만(`requested`, `requester = customer`), 201 `{refund_id, amount}`. 품목은 이 주문 소속을 SQL 술어로(아니면 404 — 없는 주문과 같은 몸), 같은 id 두 번 422, 수량 1~남은 수량(아니면 422 `errors.items` 「남은 수량을 넘습니다」), 사유 0~500자. 승인된 결제가 없으면 422 「환불할 결제가 없습니다」 | 원문 19:1357-1405, 50:247(배송 전 부분 환불 P-507·A-507), 14 5-1(손님이 `환불`로 보낼 수 없다 — 상태를 바꾸지 않는다) | 원문 14 5-1 대로 배송 뒤만 — 원문 50 이 배송 전 P-507 을 규칙까지 정했다(R-2) |
| **PG-12** | **A-507 접수** `POST /api/admin/shop/orders/{orderNo}/refunds` — P-507 과 같은 입력·검사로 `requester = admin` 행을 만들고 커밋한 뒤 곧바로 `send`. `@AdminPermission(ORDER_REFUND)` + 재인증 | 원문 19:3508-3509(환불은 `order.refund`, 돈이 나간다 — 재인증) | 접수와 실행을 두 번 누르기 — 관리자 접수는 늘 실행이 뒤따른다 |
| **PG-13** | **행 동작 넷** `…/refunds/{refundId}/execute·recheck·reject·resolve` — `ORDER_REFUND`. `resolve`(「결제사에서 확인함」): `requested`·`sent` 를 PG 를 부르지 않고 `done` 으로 닫는다 — 사유 1~500자 필수(작업 로그 요약에), 재인증, `pg_code = MANUAL`, 종료 판정(PG-15)도 한다. 조회가 `mismatch` 인 건(상점관리자에서 다른 금액을 돌려줌 등)의 출구다(R-11). `execute`: `requested` 만, 재인증, `send`. `recheck`(「다시 확인」): `sent` 만, 재인증, `send` 의 `sent` 갈래(조회 → 적용됨이면 `done` / 미적용·14일 안이면 같은 키로 다시 / 미적용·14일 뒤면 `requested`·attempt + 1). `reject`: `requested` 만, 사유 1~500자 필수, 재인증 없음, 선점을 같은 트랜잭션에서 푼다. 다른 주문의 환불 id 는 404, 상태가 맞지 않으면 409 | 원문 19:3485·3509-3511, 15:519·542(돈이 나가면 재인증). `resolve` 는 원문 19:3518-3520 「결제사 화면에서 확인할 때까지 열어 둔다」 뒤에 누를 단추다 — 없으면 `mismatch` 건이 영원히 `sent` 라 PG-21·22 가 그 주문의 확정·cms 전환을 막는다 | 원문의 `close`(「주문 종료」) — PG-15 가 기록과 종료를 한 트랜잭션에 두어 열린 채 남는 주문이 없다. 동작을 본문 칸으로 — 재인증이 동작마다 갈려 `ReauthTargetsTest` 가 경로로 셀 수 없다 |
| **PG-14** | **권한 분기는 경로로 한다(GAP-11 문서대로).** 주문을 `cancelled` 로 옮기는 길은 P-506·`/cancel` 둘뿐이고 `/cancel` 은 `order.cancel` 이다. 환불 경로(`/refunds`·행 동작)는 주문을 `cancelled` 로 옮기지 않으므로(PG-15) `order.refund` 하나다 | 원문 85 GAP-11 — 남은 구멍이 「결제액 전부가 환불된 배송 전 주문을 `order.refund` 만으로 취소로 닫는」 자동 종료였다. 그 종료를 없애 구멍이 구조로 닫힌다 | 잠근 뒤 주문 상태로 `Actor.covers` 검사 — 403 이 잠금·조회 뒤에 나고 한 처리기가 두 권한으로 갈린다 |
| **PG-15** | **주문 종료는 `done` 을 적는 트랜잭션 안에서.** 배송 뒤(`in_transit`·`delivered`)이고 열린 환불(`requested`·`sent`)이 없고 모든 품목 `settled_quantity = quantity` 면 `move(→ refunded)`. **배송 전은 자동으로 닫지 않는다** — 품목을 모두 환불해도 배송비가 남아 열린다. A-505 가 「남은 품목 없음 — 전체 취소로 배송비를 돌려주고 닫으세요」를 보인다 | 원문 19:3513-3520(남은 환불이 없고 품목이 전부면 닫는다, 배송 뒤 배송비는 돌려주지 않는다), 원문 `refundCloseTarget` | 원문처럼 배송 전 전액이면 취소로 닫기 — PG-14 의 권한 구멍(GAP-11)이 그대로 남는다(R-3) |
| **PG-16** | **기록 실패.** `done` 쓰기(+ 종료)가 DB 오류로 실패하면 3-D 트랜잭션 3 꼴로 `pg_response` 만 `sent` 행에 남기고 ERROR 한 줄(환불 id·SQLState) — 관리 응답은 `result = record_failed`(500), 손님 P-506 은 200(취소는 커밋됨, 환불 `sent`). 「다시 확인」의 조회가 `c = d + 이 건` 을 보고 `done` 으로 닫는다 | 3-D PD-16·`PaymentController.java:514-525`(확인), 원문 「종료가 실패해도 나간 돈의 기록을 되돌리지 않는다」 | 종료를 따로 트랜잭션 — 원문 `close` 동작이 다시 필요해진다 |
| **PG-17** | **재고(원문 50 그대로).** 환불은 재고를 건드리지 않는다. **`move(→ cancelled)` 가 이긴 트랜잭션에서만** 원래 수량 전부를 되돌린다(`PaymentExpiry` 의 `LOCK_PRODUCTS`·`LOCK_VARIANTS`·`RESTORE` 를 그대로 — 배송 전 부분 환불 몫도 창고를 떠난 적이 없다). `cancelled` 는 종료 상태라 두 번 이기지 않는다 | 원문 50:247(「환불 때는 되돌리지 않는다 … 닫히면 전부」·2026-10-21 이중 복원), `OrderStatus.java:53`(종료 상태, 확인) | 환불 접수 때 복원 — 거부되면 다시 빼야 하고 그사이 팔리면 음수 |
| **PG-18** | **가상계좌: 계좌번호를 받지도 저장하지도 않는다.** 결제 원문 `raw_response -> 'virtualAccount'` 가 JSON 객체면 `send` 는 PG 취소를 부르지 않는다 — 조회만 해서 `c = d + 이 건` 이면 `done`, 아니면 `result = virtual_account`(행은 `requested`) 「가상계좌 결제는 상점관리자에서 환불한 뒤 다시 실행하세요」 | 공식: `refundReceiveAccount` 는 「가상계좌 결제에만 필수」(부록 A). 3-D R-2(우리 결제창은 카드만 — `src/front/src/pay/main.ts:55` 의 `method: "CARD"`), 원문 19:1333·1376(환불 계좌를 받지 않는다 — 조회 화면이 계좌 변경 화면이 된다) | 실행 본문으로 받아 넘기기(저장 안 함) — 결과 불명 재전송마다 다시 받아야 하고 관리 화면이 남의 계좌 입력 화면이 된다. `method` 글자로 가르기 — 한국어 문서는 「가상계좌」, 영문 예시는 `CARD` 꼴이라 판(version)에 따라 다르다(추정) |
| **PG-19** | **결제 설정이 `configured` 가 아니면 보내지 않는다** — 행은 `requested`, `result = disabled`. 손님 취소는 그대로 커밋된다. 관리 `execute`·`recheck` 는 쓰지 않고 503 「결제 설정을 확인하세요」 | 3-D PD-9·`PaymentSettings.active()`(확인) | 취소까지 503 — 결제를 끈 상점의 손님이 주문을 취소할 수 없다 |
| **PG-20** | **토스 `cancelReason` 은 고정 글자** 「주문 취소」(cancel)·「부분 환불」(partial). 손님·관리자의 사유는 `refunds.reason` 에만 둔다. `cancelAmount` 는 늘 싣는다(전체 취소도 남은 금액을 명시) | 공식 200자(부록 A). 자유 글자에 개인정보가 들 수 있다. 바깥 부분 취소가 있었으면 금액 없는 전액 취소는 다른 금액을 조용히 취소한다 — 명시하면 `NOT_CANCELABLE_AMOUNT` 로 드러난다 | 사유를 200자로 잘라 보내기 |
| **PG-21** | **구매확정·자동 확정은 열린 환불을 기다린다(Ruling 1).** P-510 은 잠금 뒤 열린 환불(`requested`·`sent`)이 있으면 409 「처리 중인 취소·환불이 있어 확정할 수 없습니다」. `AutoConfirm` 은 `PICK`·`LOCK` 둘 다에 `NOT EXISTS (열린 환불)` 술어 | `confirmed` 는 종료 상태라(`OrderStatus.java:53`) 열린 환불이 있는 주문을 닫으면 PG-15 의 종료가 영영 오지 않는다. 원문 12:302·306(확정은 취소·환불 길을 닫는다) | 확정 뒤에도 실행 허용 — 돈은 나가도 주문은 `confirmed` 로 남아 정산·통계가 어긋난다 |
| **PG-22** | **사이트 유형 전환 검사에 열린 환불(Ruling 2).** `SiteTypeController.OPEN_ORDERS`(`:50`)를 `… WHERE o.status <> ALL(?) OR EXISTS (SELECT 1 FROM refunds r WHERE r.order_id = o.id AND r.status IN ('requested','sent'))` 로 | `TERMINAL`(`:47`)은 `cancelled` 를 끝으로 본다 — 결과 불명 환불이 남은 취소 주문이 있어도 cms 로 바뀌고, CMS_ORDERS 에는 A-507 POST 가 없어(3-F PF-22) 닫을 길이 사라진다 | 그대로 — 운영자가 상점관리자에서만 닫게 된다 |
| **PG-23** | **A-508 승인 결제 갈래(Ruling 3).** `PgPayment` 에 `Long balance`(토스 `balanceAmount`, 정수가 아니면 null). 우리 `approved` 행이고 같은 주문번호·`totalAmount = amount`·`balance` 있음이면 PG 상태보다 먼저 `c` 로 판정: `c = d`·`sent` 없음 → `match`, `c = d`·`sent` 있음 → `refund_sent`, `c = d + sent` → `refund_unrecorded`, 그 밖 → `refund_mismatch`. PG `FAILED` 는 기존 `approved_not_done`, `balance` 가 없으면 기존 판정. **pending 결제의 판정·`PARTIAL_CANCELED → PENDING` 접기(3-E R-9)는 그대로다.** 목록 질의에 `d`·`sent` 합 부질의 둘(N+1 없음) | `ReconcileController.java:321·330`(확인 — `approved` 인데 PG 부분 취소면 `pg_pending`, 전액 취소면 `approved_not_done` 으로 그린다), 공식 `totalAmount` 는 취소 뒤에도 최초 금액(부록 A) | `PgState` 에 부분 취소 값 — `judge`·`DepositExpiry` 의 모든 switch 가 바뀌고 3-E R-9 를 건드린다 |
| **PG-24** | **웹훅은 환불을 확정하지 않는다.** 우리 취소 뒤 오는 결제 상태 알림은 결제가 `approved` 라 조회 없이 `unchanged` 다(`WebhookController.java:316·327`, 확인). `ponytail:` 같은 결제의 두 번째 부분 취소 알림은 이벤트 키 `PAYMENT_STATUS_CHANGED:<키>:PARTIAL_CANCELED` 가 겹쳐 중복으로 버려진다 — 쓰지 않으니 받아들인다. 웹훅을 `sent` 환불의 「다시 확인」 신호로 쓸 일이 생기면 그때 키에 시각을 더한다 | 원문 50:199 「웹훅을 신호로만」, 공식 `CANCEL_STATUS_CHANGED` 는 해외 간편결제 전용(부록 A) | 웹훅 처리에서 환불 조회 — 큐·재시도 갈래가 는다 |
| **PG-25** | **P-508·P-509 흡수.** P-502 응답에 `refunds[]`(`id, kind, status, requester, amount, reason, reject_reason, created_at, done_at, items[{product_name, option_label, quantity}]`), `OrderLine` 에 `id`·`settled_quantity`. **P-509 는 화면만**(`/orders/:orderNo/receipt`) — P-502 응답과 `/api/site` 사업자 정보로 그리고 인쇄한다. 비회원 가림(3-F PF-8)이 그대로 든다. 「법정 영수증이 아니다 — 카드 영수증은 결제사」 한 줄 | 원문 11:153-154, 12:287(같은 술어), FR-612(스냅샷만), 3-F PF-7(P-505 흡수 선례) | 경로 둘 — 같은 술어·같은 행을 다시 읽는 처리기만 는다 |
| **PG-26** | **작업 로그.** 관리 동작 여섯은 그 동작의 쓰기 트랜잭션에서 `recordInTx` — `order.refund`(요약 「접수 12000」·「실행 #2」·「다시 확인」·「거부」·「결제사 확인: <사유>」, 대상 주문번호, 환불 id 앞 8자)·`order.cancel`(「전체 취소 15000 (paid → cancelled)」). PG 결과는 환불 행(`status`·`pg_code`)이 기록이다. 손님 P-506·P-507 은 남기지 않는다 | CQ13 (가), 원문 15:732, 3-F PF-21(손님 동작은 남기지 않는다) | 결과마다 기록 — PG 뒤 트랜잭션에 기록 실패 갈래가 하나 더 생긴다 |
| **PG-27** | **권한.** V27 이 `order.cancel`(「배송 전 주문을 전체 취소한다(남은 금액 환불·재고 복원)」)·`order.refund`(「환불을 접수·실행·거부한다」)를 심고 operator 에 준다. `Permission` 둘(쇼핑몰 전용 표지). 편집자에게 주지 않는다 | 원문 15:130-131·266-267, CQ15 (가) | — |
| **PG-28** | **결제 다시 확인(3-D)은 `cancelled`·`refunded` 에 409 그대로** — `PaymentController.accepted`(`:447-450`)를 고치지 않는다. 결제 결과 주소를 다시 열어도 「결제 완료」라 답하지 않는다 | 3-F I-1 이 3-G 에 넘겼다(결정 문서 7086, 확인) | 200 — 취소된 주문에 결제 완료 화면 |
| **PG-29** | **V27 하나**(4절). 기존 트리거와 부딪히지 않는다: `refunded_amount` 는 `payments_no_update_cols`·`payments_final`(`V24:38-44`) 목록 밖, `settled_quantity` 는 `order_items_no_update_cols`(`V23:106-108`) 목록 밖이다(확인). 취소 응답 원문은 `payments_final` 때문에 결제 행이 아니라 `refunds.pg_response` 에 가려서 넣는다 | 한 단계 마이그레이션 하나(V20~V26 관례) | — |

---

## 2. 동작

처리기는 `TransactionTemplate`(3-C·3-E 꼴). 시각은 DB 시계다. PG 호출은 모두 트랜잭션 밖이다.

### 2.1 환불 한 건

```
requested ──send(조회 c=d, sent 없음)──▶ sent ──조회·취소가 적용됨──▶ done
    │  ▲                                  │
    │  └──거절 뒤 조회 c=d / 14일 뒤 c=d──┘  (attempt + 1, 새 Idempotency-Key)
    └──reject(사유)──▶ rejected            sent ──결과 불명──▶ sent(pg_code 만)
requested ──조회 c = d + 이 건──▶ done   (보내지 않음 — 상점관리자·가상계좌)
requested·sent ──resolve(사유·재인증)──▶ done   (PG 를 부르지 않음 — mismatch 의 출구)
```

### 2.2 보내기 `Refunds.send(refundId)` — 조회 먼저

```
0 읽기(잠금 없음): 행·결제 키·주문번호·결제 금액·가상계좌 여부·d(같은 결제의 done 합). 같은 결제에 이 건 밖의 sent 가 있으면 → busy(조회하지 않는다)
1 결제 설정이 없으면 → disabled
2 lookup → applied(조회) = Done·같은 주문번호·totalAmount = 결제 금액·balance 있음 일 때 c = total − balance, 아니면 lookup_failed(쓰지 않음)
3 requested:  c = d + 이 건 → T(done) | c ≠ d → mismatch | 가상계좌 → virtual_account | c = d → T(선점: sent·sent_at) → 4
  sent:       c = d + 이 건 → T(done) | c = d·14일 안 → 4(같은 키) | c = d·14일 뒤 → T(requested·attempt+1·pg_code NOT_APPLIED) | 그 밖 → mismatch
4 cancel(키 refund-<id>-<attempt>, cancelAmount = 이 건, 고정 사유)
  Done(같은 주문번호·결제 키) → T(done·pg_response) — c' ≠ d + 이 건 이면 ERROR 한 줄(A-508 refund_mismatch 가 띄운다)
  Declined → lookup → c'' = d + 이 건 → T(done) | c'' = d → T(requested·attempt+1·pg_code) | 그 밖·조회 실패 → sent(pg_code)
  Unknown·BadKey·다른 주문번호 → sent(pg_code 만, 잠금 없는 한 줄 UPDATE … WHERE status='sent' AND attempt=?)
T(…) = 주문 행 FOR NO KEY UPDATE → 행 status·attempt 비교-교환, d 를 다시 읽어 0 단계의 d 와 같을 때만(아니면 changed 409)
       → 같은 결제에 이 건 밖의 sent 가 있으면 busy 409(선점·조회 done 모두 — PG-6) → done 이면 종료 판정(PG-15) → recordInTx(관리 동작) → 커밋
```

`result` ∈ `done`·`sent`·`declined`(행 `requested`)·`mismatch`·`virtual_account`·`disabled`·`lookup_failed`·`busy`·`record_failed`.

### 2.3 전체 취소 `Refunds.cancel`(P-506·A-507 `/cancel`) — 트랜잭션 하나 뒤 `send`

① 주문 행 잠금(P-506 은 소유권 술어 `OrdersController.OWNED` — 없으면 404) ② 같은 `request_key` 행이 있으면 그 건(200) ③ 상태 `paid`·`preparing` 아니면 409 ④ `move(→ cancelled)` ⑤ 재고 문장 셋(PG-17) ⑥ 품목 `FOR NO KEY UPDATE`(id 순) → `settled_quantity = quantity` ⑦ 결제 행 잠금 ⑧ 열린 `requested` 부분 환불은 `rejected`(`reject_reason` 「전체 취소에 합쳤습니다」)로 닫고 그 금액을 `refunded_amount` 에서 뺀다(수량은 ⑥ 이 이미 전부로 두었으니 빼지 않는다) ⑨ 남은 금액 `amount − refunded_amount` 가 0 보다 크면 그만큼 더하고 `kind = cancel` 행(`requested`) ⑩ (관리) `recordInTx` ⑪ 커밋 ⑫ 행이 있으면 `send`. `sent` 부분 환불이 있으면 ⑫ 는 `busy` — 취소 환불은 `requested` 로 남아 관리자가 실행한다.

### 2.4 부분 환불 접수(P-507·A-507 `/refunds`)

① 주문 행 잠금 ② 같은 키면 그 건 ③ 상태 넷(PG-11) 아니면 409 ④ 품목을 이 주문 소속으로, id 순 `FOR NO KEY UPDATE` ⑤ 품목마다 남은 수량 검사·PG-7 식 ⑥ `settled_quantity += q`(CHECK) ⑦ 결제 `refunded_amount += 합`(CHECK 23514 → 422 「환불 가능 금액을 넘었습니다」) ⑧ `refunds`·`refund_items` INSERT ⑨ (관리) `recordInTx` ⑩ 커밋 ⑪ (관리만) `send`.

### 2.5 거부

잠금 → `requested` 인지(아니면 409) → `refunded_amount −= amount`, `refund_items` 마다 `settled_quantity −= quantity`(주문이 `cancelled` 면 빼지 않는다 — 취소 주문의 품목은 전부 정산된 채다) → `rejected`·`reject_reason` → `recordInTx` → 커밋. `kind = cancel` 도 거부할 수 있다 — PG 밖에서(계좌 이체 등) 돌려준 경우다. 그 주문은 `cancelled` 그대로이고 손님은 P-502 에서 사유를 읽는다.

### 2.6 잠금 순서

`orders → products(KEY SHARE, id 순) → product_variants(id 순) → order_items(id 순) → payments → refunds`. 3-G 의 모든 쓰기가 주문 행을 먼저 잡으므로 같은 주문의 취소·환불·발송(A-510)·전이(A-506)·확정(P-510·자동)이 한 줄에 선다. `refunds`·`refund_items` INSERT 의 FK 검사(KEY SHARE)는 같은 트랜잭션의 `FOR NO KEY UPDATE` 와 부딪히지 않는다(원문 14:185 — 주문 잠금이 `FOR UPDATE` 면 교착). `shipments`(3-F)와 `refunds` 를 함께 잡는 경로는 없다. 입금 기한·웹훅·A-508 반영은 `pending` 결제만 다뤄 승인 결제의 환불과 같은 행을 쓰지 않는다.

### 2.7 경쟁·위조

| # | 상황 | 결과 |
|---|---|---|
| 1 | P-506 둘이 동시에(다른 키) | 하나가 `cancelled`·재고 한 번, 다른 쪽 잠금 뒤 409. PG 취소 1회 |
| 2 | P-506 과 A-510 첫 송장 | 주문 행에서 줄 — 늦은 쪽 409(송장 쪽은 3-F 의 「상태가 이미 바뀌었습니다」) |
| 3 | P-506 과 A-506 `paid → preparing` | A-506 이 먼저면 취소는 `preparing → cancelled` 로 지난다. 취소가 먼저면 A-506 409 |
| 4 | 같은 품목 남은 1개를 두 요청 | 잠금 뒤 하나만, 다른 쪽 422 |
| 5 | 앱 검사를 지운 동시 접수 | `settled_quantity`·`refunded_amount` CHECK 23514 → 422(돈 쪽 둑) |
| 6 | 같은 결제의 두 환불을 동시에 실행 | 하나만 `sent`, 다른 쪽 `busy`(409) — PG 취소 1회 |
| 7 | 같은 `sent` 를 두 관리자가 「다시 확인」 | 둘 다 같은 키 — 토스가 하나로 처리하거나 409 `IDEMPOTENT_REQUEST_PROCESSING`(→ Unknown). 기록은 비교-교환이라 하나 |
| 8 | 실행과 거부가 같은 `requested` 에 | 잠금 뒤 하나, 다른 쪽 409 |
| 9 | 상점관리자에서 직접 부분 취소 | 다음 `send` 의 조회가 `c ≠ d` → `mismatch`, A-508 `refund_mismatch`. 금액이 같은 건을 접수해 실행하면 `c = d + 이 건` 으로 `done`(보내지 않음). 금액이 품목 식으로 만들 수 없으면 `resolve` |
| 10 | 결과 불명 뒤 시크릿 키 교체 | 「다시 확인」의 조회가 먼저라 이미 된 취소를 두 번 보내지 않는다. 미적용인데 첫 요청이 토스에서 아직 진행 중이면 새 API 키의 같은 키가 새 요청일 수 있다(추정 — 8.4) |
| 11 | 자동 확정과 열린 환불 | 자동 확정은 고르지 않는다(PG-21). 늦게 온 P-507 은 확정 뒤 잠금에서 409 |
| 12 | `done` 기록 + 종료 실패 | `pg_response` 만 남고 `sent`(PG-16), 「다시 확인」이 닫는다 |
| 13 | 손님이 남의 주문·다른 주문의 품목 id | 404 한 몸(P-502 와 같은 글자) |
| 14 | 남의 주문에 같은 `request_key` | 별개 행 — 키는 주문마다다 |
| 15 | 요청 본문의 `amount`·`refunded_amount`·`status`·계좌 | 읽지 않는다 — 결과가 같다 |
| 16 | 비회원 grant 로 P-506 | 된다 — 돈은 원래 결제 수단으로만 간다(R-6) |

---

## 3. API

| 경로 | 권한 | 본문 | 응답 |
|---|---|---|---|
| `POST /api/shop/orders/{orderNo}/cancel` | `@PublicApi` + 소유권 술어 | `{request_key, reason?}` | 200 `{order_status, refund?: {id, status, amount}, result?}`, 404, 409, 422 |
| `POST /api/shop/orders/{orderNo}/refunds` | 〃 | `{request_key, items: [{order_item_id, quantity}], reason?}` | 201 `{refund_id, amount}`(같은 키 200), 404, 409, 422 |
| `POST /api/admin/shop/orders/{orderNo}/cancel` | `ORDER_CANCEL` + 재인증 | `{request_key, reason?}` | 200 `{order_status, refund?, result?}`, 404, 409, 422 |
| `POST /api/admin/shop/orders/{orderNo}/refunds` | `ORDER_REFUND` + 재인증 | P-507 과 같다 | 201·200 `{refund_id, amount, status, result}` |
| `POST …/refunds/{refundId}/resolve` | `ORDER_REFUND` + 재인증 | `{reason}` | 200 `{refund_id, status}`, 404, 409, 422 |
| `POST …/refunds/{refundId}/execute` · `/recheck` | `ORDER_REFUND` + 재인증 | 없음 | 200 `{refund_id, status, result, pg_code?}`, 404, 409, 503 |
| `POST …/refunds/{refundId}/reject` | `ORDER_REFUND` | `{reason}` | 204, 404, 409, 422 |
| `GET /api/shop/orders/{orderNo}`(P-502) | 그대로 | — | + `refunds[]`, 품목 `id`·`settled_quantity` |
| `GET /api/admin/shop/orders/{orderNo}`(A-505) | 그대로(두 모드) | — | + `refunds[]`(P-502 칸 + `attempt, pg_code, sent_at, recheck_until`), 품목 칸 둘 |
| `GET /api/admin/shop/payments`(A-508) | 그대로 | — | `diff` 에 셋(PG-23) |

커밋한 뒤의 PG 결과는 상태 코드가 아니라 `result` 칸이다(주문 취소·접수는 이미 됐다). 커밋 전 거부만 4xx 다. `record_failed` 만 500. 재인증 403 은 기존 재인증 문서꼴(`ApiErrors`).

---

## 4. 데이터 — `V27__refunds.sql`

```sql
-- Phase 3-G: 취소·부분 환불(원문 30 refunds·refund_items·payments.refunded_amount·order_items.settled_quantity).
-- 새 두 칸은 V24 payments_no_update_cols·payments_final, V23 order_items_no_update_cols 목록 밖이다(PG-29).
-- 선점액(requested·sent·done 의 합) — 「나간 돈」이 아니다. 더하고 빼기만 한다(PG-8)
ALTER TABLE payments ADD COLUMN refunded_amount integer NOT NULL DEFAULT 0
    CONSTRAINT payments_refunded_check CHECK (refunded_amount BETWEEN 0 AND amount);
-- 선점은 승인된 주문결제에만(교환차액 환불은 3-H). payments_final 이 approved 를 고정하므로 깨지지 않는다
ALTER TABLE payments ADD CONSTRAINT payments_refund_approved_check
    CHECK (refunded_amount = 0 OR (status = 'approved' AND kind = 'order'));
ALTER TABLE order_items ADD COLUMN settled_quantity integer NOT NULL DEFAULT 0
    CONSTRAINT order_items_settled_check CHECK (settled_quantity BETWEEN 0 AND quantity);

CREATE TABLE refunds (
    id            uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id      uuid        NOT NULL CONSTRAINT refunds_order_fkey REFERENCES orders(id) ON DELETE RESTRICT,
    payment_id    uuid        NOT NULL CONSTRAINT refunds_payment_fkey REFERENCES payments(id) ON DELETE RESTRICT,
    -- cancel = 전체 취소(남은 전부 — 품목 행 없음), partial = 품목 환불. 3-H 가 return 을 더한다
    kind          text        NOT NULL CONSTRAINT refunds_kind_check CHECK (kind IN ('cancel', 'partial')),
    status        text        NOT NULL DEFAULT 'requested'
                              CONSTRAINT refunds_status_check CHECK (status IN ('requested', 'sent', 'done', 'rejected')),
    requester     text        NOT NULL CONSTRAINT refunds_requester_check CHECK (requester IN ('customer', 'admin')),
    -- 서버가 스냅샷에서 셈한 값(PG-7). 0원 환불은 뜻이 없다
    amount        integer     NOT NULL CONSTRAINT refunds_amount_check CHECK (amount BETWEEN 1 AND 2000000000),
    reason        text        NOT NULL DEFAULT '' CONSTRAINT refunds_reason_check CHECK (length(reason) <= 500),
    -- 요청 때의 사유를 덮어쓰지 않는다(원문은 덮어썼다 — R-8)
    reject_reason text        CONSTRAINT refunds_reject_reason_check CHECK (length(reject_reason) BETWEEN 1 AND 500),
    -- 화면이 만든 UUID v4. 주문마다 하나(PG-3)
    request_key   text        NOT NULL CONSTRAINT refunds_request_key_check
                              CHECK (request_key ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'),
    -- PG Idempotency-Key = refund-<id>-<attempt>. 조회가 「잔액 그대로」를 보인 뒤에만 오른다(PG-5)
    attempt       integer     NOT NULL DEFAULT 1 CONSTRAINT refunds_attempt_check CHECK (attempt BETWEEN 1 AND 1000),
    -- 이 시도의 선점 커밋 시각 — 14일 창의 기준(PG-4)
    sent_at       timestamptz,
    -- 마지막 PG 코드·사유(관리 화면만). 원문 글자는 싣지 않는다
    pg_code       text        CONSTRAINT refunds_pg_code_check CHECK (length(pg_code) BETWEEN 1 AND 100),
    -- 취소 응답 원문(카드 칸·secret 을 가린 뒤 — PaymentController.mask)
    pg_response   jsonb,
    done_at       timestamptz,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT refunds_order_request_key UNIQUE (order_id, request_key),
    CONSTRAINT refunds_sent_at_check CHECK (status <> 'sent' OR sent_at IS NOT NULL),
    CONSTRAINT refunds_done_at_check CHECK ((status = 'done') = (done_at IS NOT NULL)),
    CONSTRAINT refunds_rejected_check CHECK ((status = 'rejected') = (reject_reason IS NOT NULL))
);
-- 결제당 보내는 중 하나 — PG 취소액과 우리 행의 대조가 하나로 정해진다(PG-6)
CREATE UNIQUE INDEX refunds_payment_sent_key ON refunds (payment_id) WHERE status = 'sent';
CREATE INDEX refunds_order_idx ON refunds (order_id);
CREATE INDEX refunds_payment_idx ON refunds (payment_id);

CREATE TABLE refund_items (
    refund_id     uuid        NOT NULL CONSTRAINT refund_items_refund_fkey REFERENCES refunds(id) ON DELETE RESTRICT,
    order_item_id uuid        NOT NULL CONSTRAINT refund_items_item_fkey REFERENCES order_items(id) ON DELETE RESTRICT,
    quantity      integer     NOT NULL CONSTRAINT refund_items_quantity_check CHECK (quantity BETWEEN 1 AND 999),
    created_at    timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (refund_id, order_item_id)
);

-- 돈 기록은 지우지 않는다. 고칠 수 있는 것은 상태·시도·시각·PG 칸뿐이고 끝난 건은 그대로다. 함수는 V23 의 것이다. TRUNCATE 는 막지 않는다(시험 정리)
CREATE TRIGGER refunds_no_delete BEFORE DELETE ON refunds FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER refunds_no_update_cols
    BEFORE UPDATE OF id, order_id, payment_id, kind, requester, amount, reason, request_key, created_at ON refunds
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER refunds_final BEFORE UPDATE ON refunds
    FOR EACH ROW WHEN (OLD.status IN ('done', 'rejected')) EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER refund_items_no_change BEFORE UPDATE OR DELETE ON refund_items
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();

-- 원문 D15 2.5: operator 전역. CQ15 (가)
INSERT INTO permissions (key, description) VALUES
    ('order.cancel', '배송 전 주문을 전체 취소한다(남은 금액 환불·재고 복원)'),
    ('order.refund', '환불을 접수·실행·거부한다');
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p WHERE r.key = 'operator' AND p.key IN ('order.cancel', 'order.refund');
```

애플리케이션 불변식(DB 가 막지 못함 — 순수 함수·통합 시험): `refunded_amount = Σ amount(requested·sent·done)`, `settled_quantity = Σ refund_items(requested·sent·done) + 전체 취소분`, 환불액 식(PG-7), `pg_response` 가림.

---

## 5. 어댑터

- **`PgPayment.balance`**(`Long`, nullable) — `TossGateway.done` 이 `balanceAmount` 가 정수일 때만 채운다. 승인·조회의 판정(`judge`)은 쓰지 않는다 — 3-D·3-E 동작 그대로. 기존 6·7인자 생성자는 `balance = null` 로 남긴다(시험 가짜가 깨지지 않게).
- **취소 해석**(`TossGateway.call` 의 `cancel` 갈래 — 지금은 `BadKey` 밖의 4xx 가 모두 Unknown, `:323-339` 확인): 200 → `Done`(같은 `done` 해석). 4xx 이고 코드가 **취소 거절 표**면 `Declined(code)`. 그 밖(5xx·`PROVIDER_ERROR`·표 밖·시한·1 MiB 초과)은 `Unknown`. 인증 셋은 지금처럼 `BadKey`.
- **취소 거절 표**(공식 오류 표 — 부록 A): 400 `ALREADY_CANCELED_PAYMENT`·`INVALID_REFUND_ACCOUNT_INFO`·`EXCEED_CANCEL_AMOUNT_DISCOUNT_AMOUNT`·`INVALID_REQUEST`·`INVALID_REFUND_ACCOUNT_NUMBER`·`INVALID_BANK`·`NOT_MATCHES_REFUNDABLE_AMOUNT`·`REFUND_REJECTED`·`ALREADY_REFUND_PAYMENT`·`FORBIDDEN_BANK_REFUND_REQUEST`·`FAILED_CLOSED_ACCOUNT_REFUND`·`INVALID_CANCEL_REQUEST_ID`, 403 `NOT_CANCELABLE_AMOUNT`·`FORBIDDEN_CONSECUTIVE_REQUEST`·`FORBIDDEN_REQUEST`·`NOT_CANCELABLE_PAYMENT`·`EXCEED_MAX_REFUND_DUE`·`NOT_ALLOWED_PARTIAL_REFUND_WAITING_DEPOSIT`·`NOT_ALLOWED_PARTIAL_REFUND`·`NOT_AVAILABLE_BANK`·`NOT_CANCELABLE_PAYMENT_FOR_DORMANT_USER`·`EXCEED_CANCEL_LIMIT`, 404 `NOT_FOUND_PAYMENT`. **거절은 「확정 실패」가 아니다** — `send` 가 늘 조회 한 번 뒤에 `requested` 로 되돌리거나(c = d) `done` 으로 닫는다(c = d + 이 건, `ALREADY_*` 꼴). 그래서 표가 넓어도 돈 쪽으로 느슨해지지 않는다. `DepositExpiry` 는 취소가 `Done` 이 아니면 거절·불명을 가리지 않고 재조회한다(13.2 4).
- `PaymentGateway.cancel` 시그니처는 그대로다(3-H 도 같은 것을 쓴다). 가짜 PG(`FakeGateway`)는 취소 결과 지정·인자 기록(`onCancel`·`CANCEL_ARGS` — 3-E 에 있음)에 조회의 `balance` 와 「취소 호출 동안 붙잡기」 하나를 더한다(P3G-6).

---

## 6. 화면

- **쇼핑몰(storefront chunk)** `OrderDetail`: 「주문 취소」(`paid`·`preparing`, `ConfirmButton` 「주문을 취소할까요? 결제한 금액은 결제 수단으로 돌아갑니다」), 「부분 환불 요청」(네 상태, 품목마다 0~남은 수량 고르기·사유 칸, 요청 키는 폼을 열 때 `crypto.randomUUID()` — 다시 누르면 같은 키), 「취소·환불 내역」(P-508 — 종류·상태 이름 「접수」·「처리 중」·「환불 완료」·「거부」·금액·품목·거부 사유), 「주문서 보기」 링크. 새 `Receipt`(`/orders/:orderNo/receipt` — 사업자 정보·주문번호·주문일·품목 스냅샷·금액 넷·환불 완료 건·「실 결제액」 = 합계 − 완료 합, 인쇄 단추, `@media print`).
- **관리(shop chunk)** `OrderPage` 에 「취소·환불」 구역: 품목 표에 「환불 n · 남은 m」과 「환불된 수량의 재고는 자동으로 돌아가지 않습니다 — 주문이 취소되면 전부 돌아갑니다」 한 줄(원문 50:247, 입고 화면은 3-I), 환불 행 표(상태·금액·품목·요청자·시도·`pg_code`·다시 확인 기한) + 행 단추(실행·다시 확인·거부·결제사에서 확인함 — 뒤 둘은 사유 칸, 마지막은 `mismatch` 일 때 「상점관리자에서 돌려준 것을 확인한 뒤에만」 문구), 「환불 접수」 폼, 「전체 취소」(`paid`·`preparing`). 단추는 `/api/me` 의 `order.refund`·`order.cancel` 과 `site.type === "shop"` 일 때만. 재인증 403 은 기존 재인증 대화(결제 설정 저장과 같은 꼴). `result` 마다 문구 하나(`declined` 「결제사가 거절했습니다(코드). 접수는 남았습니다 — 다시 실행하거나 거부하세요」 등 — 글자는 계획이 정한다).
- **관리** `PaymentsPage`: `refund_sent`·`refund_unrecorded`·`refund_mismatch` 문구 셋.
- **예산(추정 — 측정으로 확정)**: storefront +6 kB, shop +5 kB, `index` +0.3 kB(라우트 한 줄), `AdminGate` 0. html-sinks 예외 표는 늘지 않는다(링크 없음).

---

## 7. 보안 점검 — 원문 86·15 에서 이 단계에 닿는 행

| 항목 | 이 스펙 |
|---|---|
| 86 5.12 PG 취소는 한 함수 | PG-1, P3G-12(호출처 grep) |
| 86 5.16 결과 불명 14일 | PG-4·5, P3G-8 |
| 19 C9 금액을 받지 않는다 | PG-7, P3G-3 |
| 15 SC-6·86 2.6 소유권 술어·같은 404 | 2.3 ①·2.4 ④, P3G-14 |
| 15 5.3-1 돈이 나가면 재인증 | PG-10·12·13, P3G-15 |
| DEC-3.7 카드 칸 가림 | `pg_response` 는 `mask` 뒤, 계좌 칸 없음(PG-18), P3G-17 |
| NFR-210 사용자용·로그용 오류를 나눈다 | 손님 응답에 `pg_code`·PG 원문 없음(로그에만), 관리 화면은 코드 글자만 |
| 원문 30 「돈 기록은 지우지 않는다」 | 4절 트리거 넷, P3G-1 |

---

## 8. 시험 계획

### 8.1 완료 기준

개요 완료 기준은 ①=P3G-5, ②=P3G-3, ③=P3G-2, ④=P3G-4, ⑤=P3G-8, ⑥=P3G-12 다. 경쟁 시험은 원시 연결이 주문 행을 쥐고 `awaitLockWaiters(n)` 로 기다림을 확인한다(3-F 꼴). PG 는 가짜 공장(3-D PD-26)이다.

- **P3G-1** (`MigrationTest` 「V27_…」) 판 목록 끝 `27`. 23514: `refunded_amount` > `amount`·음수, `pending` 결제에 `refunded_amount` > 0, `settled_quantity` > `quantity`, 환불 `amount` 0, 꼴이 아닌 `request_key`(대문자·35자), `sent` 인데 `sent_at` 없음, `done` 인데 `done_at` 없음, `rejected` 인데 사유 없음. 23505: 같은 주문·같은 키, 같은 결제의 `sent` 둘. P0001: 환불·품목 행 DELETE, `amount` 등 고정 칸 SET, `done`·`rejected` 행 UPDATE, `refund_items` UPDATE. 지나는 것: `requested → sent → done`, `refunded_amount`·`settled_quantity` 고치기. `order.cancel`·`order.refund` 는 operator 에만.
- **P3G-2** (③, `RefundsTest` 순수) 식 표: net 25,000·n 2 → 12,500·12,500, net 10,001·n 3 의 모든 나눔(1+1+1·2+1·1+2·3) 합 = 10,001, 단조, net 0 → 0. 통합: 품목 셋(할인 배분 있음) 주문의 전 수량을 섞인 순서로 하나씩 환불 → 합 = `subtotal − discount`, 이어 전체 취소 → 모든 환불 합 = 결제 금액.
- **P3G-3** (②) P-507·A-507 본문에 `amount: 1`·`refunded_amount`·`status`·`price` 를 실어도 행 금액·상태가 싣지 않은 요청과 같다.
- **P3G-4** (④) 같은 키 두 번 → 행 하나·PG 취소 1회·둘째 200 같은 id. P-506 도 같다(남은 금액이 0 인 취소는 행이 없어 둘째가 409 — PG-10). 다른 주문의 같은 키는 따로 접수된다.
- **P3G-5** (①, W3-17) ⓐ 같은 품목 남은 1개에 동시 요청 둘 → 201 하나·422 하나. ⓑ 원시 연결 두 개가 SQL 로 `refunded_amount` 를 상한 − 1 로 둔 결제에 동시에 `+1`·`+1` 을 25회차 → 매 회차 하나만 커밋(23514), 끝값 ≤ `amount`.
- **P3G-6** P-506: `paid`·`preparing` → `cancelled`·재고가 원래 수량만큼(앞선 배송 전 부분 환불 몫 포함)·PG 취소 1회(`cancelAmount` = 남은 금액, 사유 「주문 취소」). **가짜 PG 의 취소 호출을 붙잡은 동안** 다른 연결이 주문 행을 곧바로 잠그고(대기 0) 주문이 이미 `cancelled` 다. `in_transit`·`delivered`·`awaiting_deposit` → 409·상태·재고 그대로. 동시 P-506 둘 → 재고 한 번. 열린 `requested` 부분 환불은 `rejected`(사유 「전체 취소에 합쳤습니다」)이고 그 금액이 취소 환불에 든다.
- **P3G-7** 재고: 배송 전 부분 환불(접수·실행·거부)은 재고를 바꾸지 않는다. 배송 뒤 환불은 종료(`refunded`)까지 재고 그대로.
- **P3G-8** (⑤) Unknown → `sent`·`pg_code`. 「다시 확인」: 조회 미적용이면 **같은** `Idempotency-Key`(`refund-<id>-1`)로 다시. `sent_at` 을 SQL 로 14일 − 1분 전 → 다시 보냄, 14일 + 1분 전 → 보내지 않고 `requested`·attempt 2·`NOT_APPLIED`, 다음 실행 키 `refund-<id>-2`. 조회가 적용됨이면 보내지 않고 `done`.
- **P3G-9** 거절: `Declined` 뒤 조회 1회 — 미적용이면 `requested`·attempt + 1(같은 키로 다시 부르지 않는다), `ALREADY_CANCELED_PAYMENT` 이고 조회가 적용됨이면 `done`. 조회 실패면 `sent`.
- **P3G-10** 조회 먼저: 바깥 취소가 있으면(`c ≠ d`, `c ≠ d + 이 건`) PG 취소 0회·`mismatch`·행 그대로. `c = d + 이 건` 이면 취소 0회·`done`. 조회가 다른 주문번호·`totalAmount` 다름·`balance` 없음이면 `lookup_failed`·0회.
- **P3G-11** 같은 결제의 두 환불 동시 실행 → `sent` 하나·`busy` 하나·PG 취소 1회. A 가 `sent`(가짜 조회는 A 가 적용됨)일 때 같은 금액의 B 를 실행 → 조회·취소 0회, B 는 `requested` 그대로·`busy`.
- **P3G-26** `resolve`: `requested`·`sent` → `done`·`pg_code = MANUAL`·PG 호출 0회·작업 로그에 사유, 사유 빈 값 422, `done`·`rejected` 는 409. 배송 뒤 마지막 열린 건이면 주문이 `refunded`.
- **P3G-12** (⑥) 소스 grep: `.cancel(` 를 부르는 곳이 `Refunds`·`DepositExpiry` 둘뿐이다(`commerce` 아래 — `TossGateway` 정의·`HttpClient` 의 `f.cancel` 제외 규칙은 계획이 정한다).
- **P3G-13** 종료: 배송 뒤 전 품목 `done`·열린 환불 없음 → `refunded`. 하나라도 `requested`·`sent` 면 열림. 배송 전 전 품목 `done` 이면 열린 채이고 A-505 에 안내, 전체 취소(남은 = 배송비)로 닫힌다.
- **P3G-14** 소유권: 남의·없는·grant 없는 주문의 P-506·P-507 은 P-502 와 바이트까지 같은 404. 다른 주문의 `order_item_id`·`refund_id` 도 404.
- **P3G-15** 권한·재인증: `/cancel` 은 `order.cancel` 없으면 403(질의 0), `/refunds`·행 동작은 `order.refund` 없으면 403. 재인증 창이 닫히면 전체 취소·접수·실행·다시 확인·결제사 확인은 403 재인증, 거부는 204(`ReauthTargetsTest`).
- **P3G-16** 거부: `requested` 만(그 밖 409), 사유 빈 값 422, 선점액·`settled_quantity` 가 되돌아감, 손님 P-502 가 사유를 읽는다.
- **P3G-17** 가상계좌: 결제 원문에 `virtualAccount` 객체 → PG 취소 0회·`virtual_account`·행 `requested`. 조회가 `c = d + 이 건` 이면 `done`. OpenAPI·`refunds` 칸에 계좌 칸이 없다.
- **P3G-18** (Ruling 1) 열린 환불이 있는 `delivered` 주문: P-510 409·상태 그대로, `AutoConfirm.sweep()` 이 건너뛴다. 환불이 `done`·`rejected` 면 확정된다.
- **P3G-19** (Ruling 2) 모두 `cancelled` 인데 열린 환불이 하나 있으면 shop → cms 409, 닫히면 전환된다.
- **P3G-20** A-508: 승인 결제 + 가짜 조회 `PARTIAL_CANCELED`·`balance` — `c = d` 면 `match`(3-E 는 `pg_pending`), `sent` 있음·`c = d` 면 `refund_sent`, `c = d + sent` 면 `refund_unrecorded`, 그 밖 `refund_mismatch`, 전액 `CANCELED` 도 같은 규칙. pending 결제의 3-E 판정은 바뀌지 않는다(기존 시험 무수정). 목록 질의 수가 1행·20행에서 같다.
- **P3G-21** P-502 의 `refunds`·`settled_quantity`, 비회원 가림 그대로. 상품 이름·가격을 바꾼 뒤에도 P-502(영수증 화면의 출처)가 같다(FR-612).
- **P3G-22** 작업 로그: 관리 동작 여섯이 한 줄씩, 기록 실패(트리거로 강제)면 그 동작도 되돌림. P-506·P-507 은 0줄.
- **P3G-23** 기록 실패: `done` 쓰기를 강제로 실패시키면 `pg_response` 만 남고 `sent`, 관리 응답 500 `record_failed`, 「다시 확인」이 `done`.
- **P3G-24** 화면(vitest): 취소 단추는 두 상태에서만, 부분 환불 폼은 남은 수량까지만·같은 폼 두 번 제출이 같은 키, 영수증은 P-502 응답만 쓴다, 관리 단추는 권한·`shop` 일 때만. E2E `shop-refunds.spec`(결제 설정 꺼진 스택 — PG 왕복 없음): 손님 취소 → 「취소됨」·환불 「접수」, 다른 주문의 부분 환불 요청 → 관리자 거부 → 손님이 사유를 읽음, 영수증 인쇄 화면, 320px 넘침 없음.
- **P3G-25** 묶음 예산(6절) 안.

### 8.2 변이 — 돈·멱등·잠금·권한에만

| V | 변이 | Red 여야 하는 시험 |
|---|---|---|
| V1 | 식을 `unit_price × q` | P3G-2 |
| V2 | `refunded_amount` CHECK 를 지운 V27 | P3G-5 ⓑ |
| V3 | 앱 수량 검사 삭제(CHECK 만 남김) | P3G-5 ⓐ 는 422 그대로(Green 이 맞다 — 둑 확인) |
| V4 | 「다시 확인」이 attempt + 1 로 보냄 | P3G-8 |
| V5 | 거절 뒤 같은 키로 다시 | P3G-9 |
| V6 | 14일 비교를 `<=`·`created_at` 기준 | P3G-8 경계 |
| V7 | 보내기 전 조회 삭제 | P3G-10 |
| V8 | 결과 쓰기에서 `d` 다시 읽기 삭제 | P3G-10 의 동시 「적용됨」 둘(하나만 `done`) |
| V9 | `refunds_payment_sent_key` 삭제 + 앱 `busy` 검사 삭제 | P3G-11 |
| V9' | `busy` 검사를 선점에만(조회 `done` 길에서 뺌) | P3G-11 의 같은 금액 B |
| V10 | 부분 환불 접수에서 재고 복원 | P3G-7 |
| V11 | 취소에서 재고 복원 빼기·두 번 | P3G-6 |
| V12 | `move(→ cancelled)` 를 PG 호출 뒤로 | P3G-6 붙잡기 단언 |
| V13 | PG 호출을 트랜잭션 안으로 | P3G-6 대기 0 단언 |
| V14 | `/cancel` 권한을 `ORDER_REFUND` 로 | P3G-15 |
| V15 | 재인증 줄 삭제(실행·결제사 확인) | P3G-15 |
| V16 | 키 UNIQUE 를 전역으로 | P3G-4 다른 주문 |
| V17 | 소유권 술어에서 grant 갈래 삭제·`user_id` 조건 삭제 | P3G-14 |
| V18 | 자동 확정의 열린 환불 술어 삭제 | P3G-18 |
| V19 | 종료 판정에서 열린 환불 무시 | P3G-13 |
| V20 | 가상계좌 판정 삭제 | P3G-17 |
| V21 | A-508 승인 갈래를 PG 상태 뒤로 | P3G-20 |

### 8.3 바뀌는 기존 시험(스펙 변경 — 단언 완화가 아니다)

`MigrationTest` 권한 수 33 → 35(일곱 곳)·「V23_…」 의 `order_items` 칸 목록 + `settled_quantity`·「V24_…」 의 `payments` 칸 목록 + `refunded_amount`, `SystemApiTest` 판 목록 `27`, 권한을 단언하는 `MeTest`·`RolesApiTest`·`LauncherTest`·`GuardCheckTest`(어느 줄이 바뀌는지는 계획이 연다), 프런트 `schema.d.ts`, `OpenApiFileTest`(`OrderLine` 칸 둘·`MyOrder`·`AdminOrder` 의 `refunds`), `ReauthTargetsTest` 대상 다섯·대상 아님 하나, `AdminOrdersApiTest`·`OrdersApiTest` 의 응답 칸 집합, `OrderDetail.test`·`OrderPage.test` 의 칸. A-508 의 기존 판정 시험은 pending 결제만이라 바뀌지 않는다고 본다(추정 — 계획이 `ReconcileApiTest` 를 연다).

### 8.4 미실행으로 남길 것

- **실제 토스 취소 왕복**(부분·전액·가상계좌) — CQ2 (나)·(다)와 같이 사용자 몫. 특히 ① 오류 응답을 멱등 재생하는지(영문·한국어 문서 엇갈림) ② 같은 키·다른 시크릿 키의 판정 ③ `balanceAmount` 가 진행 중 취소를 빼는지 ④ 가상계좌 결제를 계좌 없이 취소하면 어떤 코드인지 ⑤ `cancelStatus` 의 `DONE` 밖 값.
- 5xx 거절(`FAILED_PARTIAL_REFUND` 등)이 결과 불명으로 남아 손님이 최대 14일 기다리는 경우의 실제 빈도.
- 메모리 측정 — Phase 3 끝에 한 번.

---

## 9. 구현 첫 Task 에서 실측

1. 기존 행이 있는 `payments`·`order_items` 에 `ADD COLUMN … NOT NULL DEFAULT 0` + 다른 칸을 참조하는 CHECK 가 걸리는가(표 재작성 여부).
2. 동시 `UPDATE payments SET refunded_amount = refunded_amount + 1` 둘 — 기다린 쪽이 새 값으로 CHECK 를 다시 보고 23514 인가(P3G-5 ⓑ 의 전제).
3. 부분 UNIQUE `status = 'sent'` 에 `UPDATE … SET status = 'sent'` 둘째가 23505 인가.
4. `refunds`·`refund_items` INSERT 의 FK KEY SHARE 가 다른 트랜잭션의 A-506 주문 잠금(`FOR NO KEY UPDATE`)과 교착 없이 줄 서는가.
5. 가짜 PG 취소를 붙잡은 동안 Hikari 활성 연결이 0 인가(V13 의 전제).
6. `raw_response -> 'virtualAccount'` 가 승인 원문 가림(`mask`) 뒤에도 객체로 남는가.

---

## 10. Task 나누기 — 여덟

1. V27·`Permission`·`Action`·시드, 9절 실측(임시 시험 — 결과를 적은 뒤 지움). P3G-1.
2. 어댑터(`balance`·취소 거절 표)·`Refunds.amount` 순수 함수·가짜 PG 확장. P3G-2 순수.
3. `Refunds` 접수·보내기·기록(조회 먼저·결제당 하나·14일), P-507. P3G-3·4·5·8~11·23.
4. 전체 취소(P-506·`/cancel`)·재고·종료. P3G-6·7·13·14.
5. A-507 접수·행 동작 넷·재인증·작업 로그·가상계좌. P3G-15·16·17·22·26.
6. Ruling 둘(P-510·자동 확정·전환), A-508 갈래, P-502·A-505 칸, 백엔드 전체. P3G-12·18~21.
7. 화면(쇼핑몰·관리·영수증). P3G-24 vitest.
8. E2E·묶음 크기·결정 문서 「3-G 구현 결과」·스펙 결과 줄·부록. P3G-24·25.

---

## 11. 이후 단계가 기대는 것

- **3-H**: `refunds` 에 `return_id`(FK)·`kind` `return` 을 더하고, 반품 환불은 `refund_items` 를 만들지 않는다(수량은 `return_items` — 원문 30:1202). 반품 정산은 **`Refunds.send` 를 지난다**(3-H 가 package-private 을 넓히거나 같은 패키지에 둔다) — 새 PG 취소 호출처를 만들지 않는다(P3G-12 가 지킨다). 종료 판정(PG-15)에 반품 수량, `payments_refund_approved_check` 를 교환차액 결제까지 넓힐지, `return_requested·return_collected → refunded` 의 주체(A-511).
- **3-I**: A-514 입고가 생기면 A-505 의 재고 안내 줄이 그 화면 링크가 된다.
- **3-J**: 대시보드 환불 합은 `refunds.status = 'done'` 의 `amount` 다(`refunded_amount` 는 선점액).

---

## 12. 원문·개요와 달라지는 곳

| 원문·개요 | 이 스펙 | 결정 |
|---|---|---|
| P-506 입력 품목·수량(원문 19:1321-1322) | 전체 취소만 | PG-9, R-1 |
| P-506 상태 불일치 422(원문 19:1340) | 409(3-F R-10 과 같다) | PG-9 |
| P-507 은 배송 뒤(원문 14 5-1) | 배송 전도(원문 50:247) | PG-11, R-2 |
| 「부분 환불은 `환불` 상태에 머문다」(원문 14:179) | 상태를 바꾸지 않고, 전 품목이면 `refunded` | PG-15 |
| 배송 전 전액이면 취소로 자동 종료(원문 `refundCloseTarget`) | 배송 전은 전체 취소로만 닫는다 | PG-14·15, R-3 |
| A-507 `close`(주문 종료) | 없다 — 기록과 종료가 한 트랜잭션. 대신 건 단위 `resolve`(결제사 확인 뒤 `done`) | PG-13·16, R-11 |
| 결과 불명·거절 모두 같은 키(원문 `executeRefund`) | 결과 불명만 같은 키, 새 키는 조회 뒤 | PG-5, R-4 |
| 14일 기준 = 접수 시각(원문 19:3533) | 그 시도의 선점 커밋(`sent_at`) | PG-4 |
| 요청 키는 P-508 이 발급 | 화면이 폼을 열 때 UUID | PG-3 |
| 거부가 요청 사유를 덮어씀(원문 19:3489) | `reject_reason` 따로 | 4절, R-8 |
| `refunds.requester` 한글·`refund_items.refund_id` CASCADE(원문 30:92) | 영문 코드·RESTRICT(지우지 않는다) | 4절 |

---

## 13. 사용자 확인 전·Ruling·넘기는 질문

### 13.1 승인 전 해석 — 사용자 확인 전

| # | 해석 | 다르게 하려면 |
|---|---|---|
| **R-1** | P-506 은 전체 취소만(품목을 받지 않는다) — 원문 19 입력표와 다르다 | 품목 입력 + 배송 전 부분 취소 전이(상태표에 없다) |
| **R-2** | 손님 부분 환불 요청은 배송 전에도 받는다(원문 50 과 14 가 엇갈림) | 상태 목록 하나 |
| **R-3** | **배송 전 주문은 환불만으로 `cancelled` 가 되지 않는다** — 품목을 모두 환불해도 배송비 때문에 열리고 관리자가 「전체 취소」를 눌러야 닫힌다(GAP-11 을 구조로 닫는 대가) | 배송 전 전액 자동 종료 + 처리기 안 `order.cancel` 검사 |
| **R-4** | 거절 뒤 다시 실행은 **새 `Idempotency-Key`**, 결과 불명의 다시 확인은 같은 키 — 늘 조회가 먼저다 | — |
| **R-5** | **가상계좌로 결제된 주문은 앱에서 환불을 보내지 않는다**(계좌번호를 받지도 저장하지도 않는다). 상점관리자에서 돌려준 뒤 「실행」을 누르면 조회로 `done`. 우리 결제창은 카드만이라(3-D R-2) 드물다 | 실행 본문으로 계좌를 받아 넘기기(저장 안 함) |
| **R-6** | **비회원 grant 로 주문을 취소할 수 있다.** 주문번호 + 연락처를 아는 사람(3-F R-17 의 택배 기사·가족)이 비회원 조회로 grant 를 얻어 배송 전 주문을 취소할 수 있다 — 돈은 원래 결제 수단으로만 가지만 손님의 주문이 사라진다. 흔적은 환불 행(`requester = customer`)뿐이다 | 주문 직후 grant 만 취소 허용(grant 출처를 세션에 적기) |
| **R-7** | 결과 불명 5xx(`FAILED_PARTIAL_REFUND` 등)는 같은 키 재전송이 같은 오류일 수 있어 최대 14일 `sent` 다. 그동안 관리자가 상점관리자에서 돌려주면 「다시 확인」이 `done` 으로 닫는다 | 8.4 실측 뒤 5xx 일부를 거절 표로 |
| **R-8** | 거부 사유를 따로 둔다, 전체 취소 환불도 거부할 수 있다(앱 밖에서 돌려준 경우 — 주문은 `cancelled` 그대로) | — |
| **R-9** | 커밋 뒤 PG 결과는 상태 코드가 아니라 `result` 칸(3절). 손님 취소는 환불이 실패해도 200 | 3-D 처럼 502 |
| **R-10** | 토스 `cancelReason` 은 고정 글자 둘, 사유는 우리 DB 에만 | — |
| **R-11** | **`resolve` 는 사람의 말만 믿는다.** 조회가 맞지 않는 건(상점관리자에서 다른 금액을 돌려줌 등)을 관리자가 결제사 화면에서 확인한 뒤 `done` 으로 닫는다 — 앱은 돈이 나갔는지 확인하지 않고 재인증·사유·작업 로그만 남긴다. 상점관리자에서 품목 식과 다른 금액을 한 번 돌려준 결제는 그 뒤 앱 환불이 모두 `mismatch` 라 건마다 상점관리자 환불 + `resolve` 가 된다 | 둘 다 두지 않으면 그 주문은 영원히 열려 확정·cms 전환이 막힌다 |

### 13.2 Ruling — 3-C·3-E·3-F 와 부딪힌 곳

1. **3-F PF-15·PF-16(구매확정·자동 확정)에 조건 하나를 더한다**: 열린 환불(`requested`·`sent`)이 있으면 P-510 은 409, `AutoConfirm` 은 고르지 않는다(PG-21). 3-F 의 409 두 문구에 셋째가 붙고, 자동 확정 술어가 하나 는다. 3-F 시험은 그대로 통과해야 한다(열린 환불이 없는 주문).
2. **3-C C-21 「미완결 = 종료 상태가 아닌 주문」을 넓힌다**: 종료 상태여도 열린 환불이 있으면 미완결이다(PG-22). 코어 `SiteTypeController` 의 SQL 한 문장이 `refunds` 표를 읽는다 — 코어가 commerce 를 import 하지 않는 규칙은 그대로다(표 이름 글자뿐 — `orders` 와 같은 처지).
3. **3-E PE-18 의 차이 분류를 승인 결제에서 좁힌다**: PE-18 은 `pg_pending` 을 「우리 상태와 무관하게 … **부분 취소**」, `approved_not_done` 을 「우리 `approved` · PG … 취소됨」으로 정했다. 3-G 뒤에는 그 둘이 우리 환불의 정상 결과라, 승인 결제이고 `balance` 가 있으면 PG 상태보다 먼저 잔액으로 `match`·`refund_sent`·`refund_unrecorded`·`refund_mismatch` 를 낸다(PG-23). PG `FAILED`·`balance` 없음·pending 결제는 PE-18 그대로다.
4. **뒤집지 않은 것**: 잠금 순서(끝에 `refunds`), `OrderStatus` 표 25쌍, 3-E R-9(pending 결제의 부분 취소 접기), 3-E R-7·PE-15(`DepositExpiry` 의 취소 — 한 함수 규칙의 이름 붙인 예외. 취소 거절 표를 더해도 `DepositExpiry` 는 `Done` 이 아니면 늘 재조회라(`DepositExpiry.java:127-144`, 확인) 동작이 같다), 3-D PD-6(승인 응답 해석 — 취소 해석은 3-D 가 정하지 않았다), 3-D `accepted`(PG-28).

### 13.3 구현 계획에 넘기는 질문

1. `result` 별 관리 화면 문구 아홉과 손님 화면의 「처리 중」 안내 글자.
2. P3G-12 grep 의 정확한 패턴(`HttpClient` 의 `f.cancel(true)` 를 빼는 규칙).
3. 가짜 PG 의 「취소 붙잡기」를 3-E 의 `lookupHold` 와 같은 꼴로 둘지.
4. A-505 의 `recheck_until` 을 서버가 셈할지(제안) 화면이 `sent_at + 14일` 로 셈할지.
5. `refunds` 를 읽는 P-502·A-505 질의를 `OrderParts` 의 함수 하나로 둘지(제안 — 3-F 계획 해석 3 꼴).
6. 9절 실측 여섯.

---

## 부록 A. 토스 공식 문서 대조(2026-12-13)

| 항목 | 내용 | 출처·상태 |
|---|---|---|
| 취소 | `POST /v1/payments/{paymentKey}/cancel`, `cancelReason` 필수 ≤200자, `cancelAmount` 없으면 전액, 200 은 Payment 객체(`cancels[]`) | 코어 API·영문 api-guide — 확인 |
| 환불 계좌 | `refundReceiveAccount{bank, accountNumber(숫자 ≤20), holderName(≤60)}` — 「가상계좌 결제에만 필수」 | 확인 |
| `cancelRequestId` | 상점이 만드는 6~64자, 비동기(해외 간편결제)에만 쓰이고 국내 결제의 `cancels[].cancelRequestId` 는 null | 확인 |
| 금액 칸 | `totalAmount` 는 취소 뒤에도 최초 결제 금액, `balanceAmount` 는 취소·부분 취소 뒤 남은 취소 가능 금액 | 확인 |
| `cancels[]` | `cancelAmount`·`canceledAt`·`transactionKey`(≤64)·`receiptKey`·`cancelStatus`(문서는 `DONE` 만 설명) 등 | 확인. `DONE` 밖 값은 미확인 |
| 상태 | `PARTIAL_CANCELED` = 「승인된 결제가 부분 취소된 상태」 | 확인 |
| `method` | 「카드」·「가상계좌」 등 한글 여덟 | 한국어 문서 확인. 영문 예시는 `CARD` — 판에 따라 다를 수 있다(추정) |
| 멱등키 | 모든 POST, ≤300자(넘으면 400 `INVALID_IDEMPOTENCY_KEY`), 첫 요청일부터 15일, 처리 중이면 409 `IDEMPOTENT_REQUEST_PROCESSING`, 판정 기준 = 멱등키·API 키·주소·메서드(본문 아님) | 한국어 인증 문서 확인 |
| 오류 응답 재생 | 영문 api-guide 「오류여도 같은 응답」, 한국어 문서는 적지 않고 「오류면 키를 바꿔 다시 하지 말고 원인을 확인」 | 엇갈림 — 미확인(8.4) |
| 취소 오류 코드 | 400 열셋·401 하나·403 열하나·404 하나·500 일곱(5절 표) | 오류 코드 문서 확인 |
| 웹훅 | `PAYMENT_STATUS_CHANGED` 는 카드·계좌이체·휴대폰·상품권의 상태 변화, 부분·전액 취소 때 보내는지는 그림에만(글자 없음). `CANCEL_STATUS_CHANGED` 는 해외 간편결제 전용 | 확인. 취소 때 발송 여부는 미확인 |

---

## 사용자 확인 전 — 최종 보고 항목

- **R-5** 가상계좌 결제는 앱에서 환불하지 않는다 — 계좌번호를 받지도 저장하지도 않는다(상점관리자 환불 뒤 조회로 닫음).
- **R-6** 비회원 grant 로 배송 전 주문을 취소할 수 있다(3-F R-17 과 같은 뿌리).
- **R-3** 배송 전 주문은 환불만으로 닫히지 않고 「전체 취소」가 닫는다(GAP-11 을 경로로 닫은 대가).
- **R-4·R-7** 거절 뒤 새 멱등키, 결과 불명은 같은 키로 14일(`sent_at` 기준) — 5xx 는 손님이 최대 14일 기다릴 수 있다.
- **Ruling 1·2** 열린 환불이 있으면 구매확정·자동 확정·cms 전환을 막는다.
- **R-1·R-2** P-506 전체만, P-507 배송 전 허용(원문끼리 엇갈린 곳의 선택).
- **R-11** mismatch 건의 출구 `resolve` 는 PG 확인 없이 관리자의 확인(재인증·사유·작업 로그)만으로 `done` 이다.
- **Ruling 3** A-508 이 승인 결제의 부분·전액 취소를 잔액으로 판정한다(3-E PE-18 을 좁힘).
- 그 밖의 R-8~R-10.

## 구현 계획에 넘기는 질문

13.3 의 여섯과 9절 실측 여섯.
