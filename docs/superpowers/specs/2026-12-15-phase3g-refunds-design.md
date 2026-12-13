# Phase 3-G 설계 — 취소·부분 환불·영수증

작성 2026-12-13(파일 이름의 날짜는 지시문이 정했다), 스펙 담당(역할 에이전트). **사용자 확인 전.** 독립 검토(Critical 1·Important 8·Minor 7)를 같은 날 반영했다(14절). 브랜치 `feat/phase3g-refunds`(main `8b57d18` 위 — 3-F PR #39 머지 뒤). 원문 ondolith 는 읽기만 했다. 토스는 공식 문서만 읽었고(`docs.tosspayments.com`·context7) `api.tosspayments.com` 은 부르지 않았다(부록 A).

- **돈이 나가는 첫 단계다.** 3-D·3-E 는 돈을 받았고, 3-G 는 돌려준다. 손님은 배송 전 주문을 취소하고(P-506) 품목 단위 환불을 요청한다(P-507). 관리자는 환불을 접수·실행·거부하고 결과 불명을 닫는다(A-507). P-508(환불 상태)·P-509(영수증)는 P-502 응답과 화면 하나로 흡수한다.
- **뒤집지 않는다**(넓히는 셋은 13.2): 잠금 순서 `orders → products(KEY SHARE, id 순) → product_variants(id 순) → order_items(id 순) → payments`(3-G 는 끝에 `refunds` 를 더한다), 비교-교환 전이 `OrderStatus.move`(고치지 않는다 — 표의 `paid·preparing → cancelled`, `in_transit·delivered → refunded` 를 그대로 쓴다), PG 호출은 DB 연결 밖(3-D PD-13), 3-E R-9(`PARTIAL_CANCELED` 는 pending 결제에서 「정하지 못함」 — 그대로), 3-E R-7(입금 기한의 입금 전 취소). **3-F 의 구매확정 둘, 3-C 의 전환 검사, 3-E 의 A-508 승인 결제 판정만 넓힌다(13.2 Ruling 1~3).**
- **입력**: 개요 3-G 절(292~298행)·1.4(수량 환불액 식·부분 취소 배송비·결과 불명 14일), 원문 11·12 P-506~P-509, 13 A-507, 14 5절(14:152-170)·5-1(14:191-203), 15 2.2·5.3-1(15:519·542), 19 P-506·P-507(19:1313-1405)·A-507(19:3479-3545), 30 `payments`·`refunds`·`refund_items`·불변식·잠금 순서(30:1104-1203·1475-1489), 50 「멱등성」·정책값(50:160-175·237-251), 81 W3-17·W3-25·W3-31, 85 GAP-11, 86 5.12·5.16. 원문 코드는 근거로만: `internal/commerce/refund.go`(`RequestRefund`·`CancelOrder`·`refundCloseTarget`·`executeRefund`).
- **표기**: 「확인」은 이 작업에서 파일·문서를 직접 연 사실(`파일:줄`), 「추정」은 보지 않은 판단(9절에서 재거나 8.4 에 미실행), 「임의값」은 근거 없이 정한 수치.
- **문서만 썼다.** 코드·빌드·시험·측정은 하지 않았다. **번호**: 결정 `PG-n`, 완료 기준 `P3G-n`, 승인 전 해석 `R-n`, 변이 `Vn`, 마이그레이션 「V27」.

---

## 0. 목표·범위

### 0.1 목표

- 배송 전(`paid`·`preparing`) 주문은 손님이 직접 취소한다 — 주문은 곧바로 `cancelled`, 재고는 원래 수량 전부 돌아가고, 남은 결제액이 결제 수단으로 돌아간다.
- 품목 단위 환불은 손님이 요청하고(행만) 관리자가 실행한다. 금액은 서버가 스냅샷과 그 품목의 살아 있는 환불에서 셈하고, 거부가 끼어도 전 수량을 나눠 환불한 합이 할인후 금액과 1원도 다르지 않다.
- 누적 환불은 결제액을 넘지 않는다 — **DB CHECK** 가 막는다(애플리케이션 검사를 지워도). 같은 요청 키·같은 종류는 한 건이다.
- PG 취소는 한 함수(`Refunds.send`)만 부르고, 늘 **조회 먼저**다. 결과를 모르면 같은 `Idempotency-Key` 로 14일 안에서만 다시 보낸다. 새 키는 명시 거절·조회 「잔액 그대로」·냉각 시간 경과가 모두 맞을 때만 쓴다 — **미환불이 이중 환불보다 낫다**(원문 19:3530).
- 어떤 열린 환불도 막다른 상태에 남지 않는다(2.8). 손님은 주문 상세에서 취소·환불 상태와 주문서(영수증)를 보고, 관리자는 A-505 에서 환불을 다루며, A-508 은 환불된 결제를 이상으로 그리지 않는다.

### 0.2 범위

| 항목 | 이 단계가 만드는 것 |
|---|---|
| P-506 | `POST /api/shop/orders/{orderNo}/cancel` — 전체 취소만 |
| P-507 | `POST /api/shop/orders/{orderNo}/refunds` — 요청 행만 |
| P-508·P-509 | P-502 응답의 `refunds[]`·품목 `settled_quantity`, 화면 `/orders/:orderNo/receipt`(새 API 없음) |
| A-507 | `POST /api/admin/shop/orders/{orderNo}/cancel`·`…/refunds`·`…/refunds/{id}/execute·recheck·reject·resolve`, A-505 의 「취소·환불」 구역 |
| 어댑터 | `PgPayment.balance`, `TossGateway` 취소 명시 거절 표 |
| 넓히는 것 | A-508 의 승인 결제 판정, P-510·자동 확정(열린 환불), 사이트 유형 전환 검사(열린 환불) |
| 데이터 | `V27__refunds.sql` — `refunds`·`refund_items`, `payments.refunded_amount`, `order_items.settled_quantity`, `order.cancel`·`order.refund` 시드 |

### 0.3 범위 밖

- **3-H**: 반품·교환(`return_*`), `refunds.return_id`, 반품 정산(그 정산이 지날 함수의 자리만 PG-1·11절), 교환차액 결제의 환불.
- **3-I**: 배송 뒤 남은 환불 물건의 입고(A-514). 3-G 는 A-505 에 「환불 n · 남은 m」만 보인다. **3-J**: 대시보드 환불 합.
- 가상계좌 환불 계좌 입력(PG-18), 현금영수증·세금계산서(원문 50 — PG 위임), 환불 사유 코드 목록(원문 19:1728 — 자유 글자만), 웹훅으로 환불 확정(PG-24), deprecated `refundableAmount`(PG-5), 실제 토스 왕복·메모리 측정(8.4), 13.4 의 「미룸」.

### 0.4 결정 → 절

| 결정 | 이 스펙 |
|---|---|
| CQ7 (가)(선점 커밋 → 호출 → 기록) | PG-5, 2.2 |
| CQ13 (가)(돈 작업 로그는 같은 트랜잭션) | PG-26 |
| CQ14 (가)(영문 코드) | `refunds.status` 넷·`kind` 둘·`requester` 둘·`done_via` 다섯 |
| CQ15 (가)(권한은 처음 쓰는 단계) | PG-27 — `order.cancel`·`order.refund` |
| 잠금 순서 | 2.6 — 끝에 `refunds` |

---

## 1. 결정(번호·근거·버린 대안)

| # | 결정 | 근거 | 버린 대안 |
|---|---|---|---|
| **PG-1** | **파일.** 새: `commerce.payment` 의 `Refunds`(금액 식·접수·선점·보내기·기록·종료 — PG 취소를 부르는 유일한 곳)·`RefundController`(처리기 여덟: 손님 둘·관리 여섯). 고침: `PaymentGateway`(`PgPayment.balance`), `TossGateway`(취소 명시 거절 표·`balanceAmount` 읽기), `ReconcileController`(승인 결제 갈래 — PG-23), `OrderParts`(`OrderLine` 에 `id`·`settledQuantity`, 새 `RefundView`), `OrdersController`(P-502 칸·P-510 — PG-21), `AdminOrdersController`(A-505 칸), `AutoConfirm`(PG-21). 코어: `Permission` 둘, `OperationLog.Action` 둘, `SiteTypeController.OPEN_ORDERS`(PG-22). **예외 하나**: `DepositExpiry` 의 입금 전 전액 취소(`DepositExpiry.java:127`, 3-E R-7)는 환불이 아니라(돈을 받지 않았다) 그대로 둔다 — `.cancel(` 호출처는 정확히 둘이다(P3G-12) | 개요 완료 기준 ⑥(원문 86 5.12 「한때 호출처 0」). `payment` 패키지에 두는 까닭: `PaymentController.mask`·`PaymentSettings`·`PaymentExpiry` 의 재고 문장 셋(`PaymentExpiry.java:38-45`, 확인)이 package-private 이다 | 새 패키지 `commerce.refund` — 그 셋을 public 으로 열어야 한다. 손님·관리 처리기를 두 파일로 — 같은 함수를 부르는 얇은 처리기가 두 곳에 흩어진다 |
| **PG-2** | **환불 한 건의 상태 넷**: `requested`(선점됨·보내지 않음) → `sent`(보냄 — 결과를 아직 적지 못함: 결과 불명·명시 거절·흔적 없는 성공 포함) → `done`(돌려줌) / `rejected`(돌려주지 않기로 함 — 선점을 푼다). `sent → requested` 는 「다시 확인」이 새 키 조건(PG-5)을 볼 때만. `done` 은 어떻게 닫혔는지를 `done_via` 에 남긴다: `pg`(취소 응답)·`lookup`(조회가 적용됨을 봄)·`manual`(PG 흔적을 보고 사람이 닫음)·`direct`(PG 밖 송금)·`zero`(0원). `done`·`rejected` 는 끝이다(트리거). 원문 `요청·승인·완료·거부` 와 1:1 이다 | 원문 30:1176(상태 넷), 19:3485(「결과를 모른 채 `승인`에 멈춘 건」) | 「실행 중」과 「결과 불명」을 나누기 — 프로세스가 호출 도중 죽으면 DB 는 둘을 가를 수 없다. 닫힌 길을 `pg_code` 에 겹쳐 적기 — 마지막 PG 오류 코드와 섞인다 |
| **PG-3** | **키 둘.** ① 요청 키 `request_key` — 화면이 폼을 열 때 만든 UUID v4(소문자 36자, 아니면 422 `errors.request_key`), `UNIQUE (order_id, kind, request_key)`. 같은 주문·같은 종류의 같은 키는 **처리 전에** 찾아 첫 건을 200 으로 돌려준다(다시 보내지 않는다). 종류가 다르면 다른 키다 — P-507 에 쓴 키로 P-506 을 보내도 취소된다. ② PG `Idempotency-Key` — 서버가 `refund-<refunds.id>-<attempt>` 로 만든다 | 공식: 중복 판정은 「멱등키·API 키·주소·메서드」이고 본문은 들지 않는다(부록 A) — 손님 키를 PG 키로 쓰면 다른 금액의 요청이 첫 응답을 받는다. 원문 19:1368(키를 주문과 묶는다 — 남의 키를 알아도 남의 요청을 막지 못한다. POST 마다 서버가 키를 만들던 판은 UNIQUE 가 막을 것이 없어 두 건이 접수됐다). 검토 Minor(키에 종류가 없으면 취소 없이 200) | 원문의 P-508 서버 발급 — SPA 는 폼을 열 때 화면이 만들면 같고, 발급 경로가 하나 준다. 키를 전역 UNIQUE — 남의 키로 남의 요청을 막는다 |
| **PG-4** | **14일의 기준 시각은 `sent_at`** — 그 시도(attempt)의 선점 커밋 시각(DB `now()`). 같은 키로 다시 보내기는 `clock_timestamp() < sent_at + interval '14 days'` 일 때만. 같은 키 재전송은 `sent_at` 을 바꾸지 않고, 새 시도만 다시 찍는다 | 원문 50:174·19:3533·86 5.16(접수 14일·키 15일), 공식 15일(부록 A). 선점 커밋이 토스 첫 요청보다 이르므로 늘 짧게 잰다. 손님 요청(`created_at`)은 며칠 기다릴 수 있어 기준이 될 수 없다 | `refunds.created_at` — 원문 글자지만 요청 뒤 실행까지 걸린 날만큼 창이 줄거나(관리자가 늦으면 0) 뜻이 흐려진다 |
| **PG-5** | **보내기는 조회 먼저**(2.2). PG 가 취소한 합 `c = totalAmount − balance`(`0 ≤ balance ≤ totalAmount` 가 아니면 조회 실패), 우리 합 `d` = 같은 결제의 `done` 중 `done_via <> 'direct'` 의 합(PG 를 지난 돈만). `c = d` 면 보내고, `c = d + 이 건` 이면 보내지 않고 `done`(`lookup`), 그 밖은 보내지 않고 사람에게(`mismatch`). **같은 키가 기본이다.** 새 `Idempotency-Key`(attempt + 1)는 셋이 모두 맞을 때만 준다: ① 마지막 응답이 명시 거절 표(5절)의 코드 ② 조회 `c = d` ③ `sent_at` 뒤 냉각 시간(1시간 — 임의값, R-12) 경과. 예외 하나: `sent_at + 14일` 이 지났고 `c = d` 면 새 키를 준다 — 같은 키는 곧 효력을 잃고, 14일 동안 진행 중인 취소는 없다고 본다(추정 — R-4). 거절 응답은 행을 곧바로 `requested` 로 돌리지 않는다 — `sent` 에 코드만 두고 「다시 확인」이 세 조건을 본다. 결과를 적는 쓰기는 주문 행 잠금 뒤 `d` 를 다시 읽어 조회 때와 같을 때만 한다. deprecated `refundableAmount` 에는 기대지 않는다 | 원문 19:3530(PG 호출을 선점보다 먼저 하지 않는다, 「미환불이 이중환불보다 낫다」), 3-D I-3(거절도 조회 뒤에만), 공식: 오류 응답도 재생한다(영문 api-guide)·적지 않음(한국어 인증 문서) — 엇갈린다(부록 A). 독립 검토 I-1: 첫 취소가 토스에서 진행 중인데 잔액에 아직 없고 재요청에 표 안 코드가 오면, 거절 → 조회 `c = d` → 새 키로 두 번 나간다(추정 — 토스 동작 둘은 미확인, 8.4) | 거절 뒤 바로 새 키 — 위 이중 환불. 원문처럼 거절이면 늘 같은 키 — 오류 재생이 맞으면 영영 같은 거절이고 행이 14일 묶인다. `refundableAmount` 를 PG 쪽 비교-교환으로 — 공식 문서가 DEPRECATED 로 적었다 |
| **PG-6** | **결제당 `sent` 하나** — 부분 UNIQUE `refunds_payment_sent_key (payment_id) WHERE status = 'sent'`. **보내기와 조회로 `done` 을 적는 모든 길**(`resolve` 의 `manual` 포함)이 같은 결제에 이 건 밖의 `sent` 가 있는지를 조회 전(0 단계)과 주문 잠금 뒤 두 번 보고 409 「다른 환불을 보내고 있습니다」(`busy`). DB 는 선점의 둑이다 | `cancels[]` 와 우리 행을 짝지을 칸이 없다 — 국내 결제의 `cancelRequestId` 는 늘 null(공식, 부록 A). 합 비교가 하나로 정해지려면 진행 중이 하나여야 한다. 조회로 닫는 길도 막는 까닭: 금액이 같은 두 건이 한 번의 취소를 서로 제 것으로 읽어 돈은 한 번, 기록은 두 번이 된다 | `transactionKey` 로 짝짓기 — 결과 불명 건은 그 키를 모른다 |
| **PG-7** | **금액은 서버가 셈한다.** 품목 i 의 수량 q: `max(0, floor(net × (s+q) / n) − L)`. `net = line_amount − discount_amount`, `n = quantity`, `s = settled_quantity`, `L` = 그 품목의 살아 있는(`requested`·`sent`·`done`) `refund_items.amount` 합(Java `long` — 최대 2×10⁹ × 999). 품목마다 금액을 `refund_items.amount` 에 남기고, 환불 금액은 그 합이다. 0원 품목·0원 요청도 받는다(PG-30). **배송비는 전체 취소에만 든다.** 받지 않는 칸: 금액·가격·`refunded_amount`·상태·계좌·결제 키(실려 와도 읽지 않는다 — 원문 19 C9, 19:53) | 원문 19:1379-1392·50:238-239, 개요 1.4 의 식은 금액이 접수 때의 `s` 로 굳어, 거부가 끼면 합이 어긋난다(검토 C-1: net 10,000·n 3 에서 10,001, net 6·n 4 에서 5). `L` 을 빼면 거부 뒤의 다음 건이 모자람·넘침을 메운다. 새 건 뒤의 살아 있는 합은 `max(floor(net × s' / n), L) ≤ net` 이고 거부는 합을 줄이기만 하므로, 마지막 수량에서 `net − L ≥ 0` 이라 합이 정확히 `net` 이 된다. `max(0, …)` 는 단가가 1원 미만인 품목(할인 붙은 0원 근처)에서 0원 수량을 거부했을 때 음수를 막는다(손셈: net 1·n 4 에서 −1, P3G-2) | 원문 식 그대로 — 위 어긋남. 단가 × q — 할인 붙은 품목에서 합이 어긋난다(원문 예 13,000×2 − 1,000) |
| **PG-8** | **선점 두 칸 + CHECK.** `payments.refunded_amount`(= `requested·sent·done` 합 — 「나간 돈」이 아니다)와 `order_items.settled_quantity`, CHECK `BETWEEN 0 AND amount`·`BETWEEN 0 AND quantity`. 접수 트랜잭션이 **더하고**, `rejected` 가 같은 트랜잭션에서 **뺀다** — 대입하지 않는다(전체 취소의 `settled_quantity = quantity` 하나만 대입 — 최댓값이라 CHECK 를 지우지 않는다). 23514 와 `refunded_amount + x` 의 int 넘침 22003 은 둘 다 422 「환불 가능 금액을 넘었습니다」. 같은 주문의 요청은 주문 행 잠금이 줄 세우므로 CHECK 는 앱 결함의 둑이다(W3-17 시험은 SQL 로 상한 근처를 만든다 — P3G-5) | 원문 30:1134·1199(선점액)·1110(`settled_quantity` 는 같은 꼴), W3-17(「DB CHECK 에서 실패」), 원문 `refund.go:329-332` 주석(대입하면 앞선 선점이 지워져 CHECK 가 못 막는다, 확인). 검토 Minor(22003 사상 누락) | 트리거로 합 재계산 — 표 셋을 읽는 트리거가 생긴다. 잠금만 — 「애플리케이션 검사를 지워도」가 성립하지 않는다. `bigint` 로 넓히기 — 결제 칸이 `integer` 라 넘침은 거부할 값이다 |
| **PG-9** | **P-506 은 전체 취소만**(품목·수량을 받지 않는다). 상태 `paid`·`preparing` 만(그 밖 409 「배송이 시작된 주문은 취소할 수 없습니다 — 부분 환불을 요청하세요」, `awaiting_deposit`·`payment_pending` 도 409 — 입금 기한·결제대기 만료가 닫는다). 트랜잭션 하나(2.3) → 커밋 → `send`. 환불이 거절·불명·꺼짐이어도 **주문은 이미 취소다** — 200 에 환불 상태를 싣는다 | 원문 코드 `CancelOrder`(전체), 원문 19:3485 「`cancel` 은 P-506 과 같은 `CancelOrder`」, 원문 14 5-1(배송 전은 손실이 한쪽 — 즉시 전이), 개요 3-G 「P-506(배송 전 즉시 취소·재고 전부 복원)」 | 원문 19:1321-1322 의 품목·수량 입력 — 원문 코드·개요와 어긋나고(R-1), 배송 전 부분 취소는 P-507 이 한다 |
| **PG-10** | **A-507 전체 취소** `POST /api/admin/shop/orders/{orderNo}/cancel` — P-506 과 같은 `Refunds.cancel`, `@AdminPermission(ORDER_CANCEL)` + 재인증, `recordInTx(ORDER_CANCEL)`. 남은 금액이 0 이면(배송 전 품목·배송비가 모두 이미 선점됨) 환불 행 없이 옮기고 재고만 — 행이 없으니 같은 키의 두 번째 요청은 409 「이미 취소된 주문입니다」(결과는 같다) | 원문 19:3485·3507(전체 취소는 `order.cancel` + 재인증) | — |
| **PG-11** | **P-507** — 상태 `paid`·`preparing`·`in_transit`·`delivered` 에서 요청 행만(`requested`, `requester = customer`), 201 `{refund_id, amount}`. 품목은 이 주문 소속을 SQL 술어로(아니면 404 — 없는 주문과 같은 몸), 같은 id 두 번 422, 수량 1~남은 수량(아니면 422 `errors.items` 「남은 수량을 넘습니다」), 사유 0~500자. 승인된 결제가 없으면 422 「환불할 결제가 없습니다」 | 원문 19:1357-1405, 50:247(배송 전 부분 환불 P-507·A-507), 14 5-1(손님이 `환불`로 보낼 수 없다 — 상태를 바꾸지 않는다) | 원문 14 5-1 대로 배송 뒤만 — 원문 50 이 배송 전 P-507 을 규칙까지 정했다(R-2) |
| **PG-12** | **A-507 접수** `POST /api/admin/shop/orders/{orderNo}/refunds` — P-507 과 같은 입력·검사로 `requester = admin` 행을 만들고 커밋한 뒤 곧바로 `send`. `@AdminPermission(ORDER_REFUND)` + 재인증(+ PG-14) | 원문 19:3508-3509(환불은 `order.refund`, 돈이 나간다 — 재인증) | 접수와 실행을 두 번 누르기 — 관리자 접수는 늘 실행이 뒤따른다 |
| **PG-13** | **행 동작 넷** `…/refunds/{refundId}/execute·recheck·reject·resolve` — `ORDER_REFUND`(+ PG-14). `execute`: `requested` 만, 재인증, `send`. `recheck`(「다시 확인」): `sent` 만, 재인증, `send` 의 `sent` 갈래(2.2). `reject`: `requested` 만, 사유 1~500자 필수, 재인증 없음, 선점을 같은 트랜잭션에서 푼다. **주문이 `cancelled` 면 `reject` 는 409** 「취소된 주문의 환불은 거부할 수 없습니다 — 다시 실행하거나, PG 밖에서 돌려줬으면 「직접 돌려줌」으로 닫으세요」(그 돈은 갚을 몫이다 — 2.8). `resolve` 는 PG-31. 다른 주문의 환불 id 는 404, 상태가 맞지 않으면 409 | 원문 19:3485·3509-3511, 15:519·542(돈이 나가면 재인증). 검토 I-3: 취소 주문의 부분 환불 S 가 재시도 뒤 `requested` 로 돌아와 거부되면 S 를 앱에서 돌려줄 길이 없다(P-507·취소가 모두 409, `rejected` 는 끝) | 원문의 `close`(「주문 종료」) — PG-15 가 기록과 종료를 한 트랜잭션에 두어 열린 채 남는 주문이 없다. 동작을 본문 칸으로 — 재인증이 동작마다 갈려 `ReauthTargetsTest` 가 경로로 셀 수 없다 |
| **PG-14** | **권한 분기 — GAP-11 문서대로.** `/cancel` 은 `order.cancel`. `/refunds` 와 행 동작은 `order.refund` 이고, **주문 행을 잠근 뒤 상태가 `paid`·`preparing`·`cancelled` 면 `Actor.covers(ORDER_CANCEL)` 도 본다**(없으면 403, 아무것도 쓰지 않는다). 배송 전의 환불과 취소된 주문의 환불은 취소 경로다 | 원문 85 GAP-11 「핸들러가 주문 상태로 경로를 가르고, 취소 경로면 `order.cancel` 을 추가로 본다」, 개요가 GAP-11 을 문서대로라 못 박았다. `Actor.covers(Set<Permission>)`(`Actor.java:17-19`, 확인). 검토 I-6: `order.refund` 만으로 배송 전 품목 전액을 돌려줄 수 있었다 | 경로로만 가르기(이전 판) — 위 구멍 |
| **PG-15** | **주문 종료는 `done` 을 적는 트랜잭션 안에서**(보내기·조회·`resolve`·0원 모두). 배송 뒤(`in_transit`·`delivered`)이고 열린 환불(`requested`·`sent`)이 없고 모든 품목 `settled_quantity = quantity` 면 `move(→ refunded)`. **배송 전은 자동으로 닫지 않는다** — 품목을 모두 환불해도 배송비가 남아 열린다. A-505 가 「남은 품목 없음 — 전체 취소로 배송비를 돌려주고 닫으세요」를 보인다 | 원문 19:3513-3520(남은 환불이 없고 품목이 전부면 닫는다, 배송 뒤 배송비는 돌려주지 않는다, 「남은 배송비까지 돌려주며 닫는 것은 전체 취소」), 원문 `refundCloseTarget` | 배송비 0 인 주문의 배송 전 전액이면 취소로 자동 종료 — 종료·재고 복원 길이 둘이 된다(R-3) |
| **PG-16** | **기록 실패.** `done` 쓰기(+ 종료)가 DB 오류로 실패하면 3-D 트랜잭션 3 꼴로 `pg_response` 만 `sent` 행에 남기고 ERROR 한 줄(환불 id·SQLState) — 관리 응답은 `result = record_failed`(500), 손님 P-506 은 200(취소는 커밋됨, 환불 `sent`). 「다시 확인」의 조회가 `c = d + 이 건` 을 보고 `done` 으로 닫는다 | 3-D PD-16·`PaymentController.java:514-525`(확인), 원문 「종료가 실패해도 나간 돈의 기록을 되돌리지 않는다」 | 종료를 따로 트랜잭션 — 원문 `close` 동작이 다시 필요해진다 |
| **PG-17** | **재고(원문 50 그대로).** 환불은 재고를 건드리지 않는다. **`move(→ cancelled)` 가 이긴 트랜잭션에서만** 원래 수량 전부를 되돌린다(`PaymentExpiry` 의 `LOCK_PRODUCTS`·`LOCK_VARIANTS`·`RESTORE` 를 그대로 — 배송 전 부분 환불 몫도 창고를 떠난 적이 없다). `cancelled` 는 종료 상태라 두 번 이기지 않는다 | 원문 50:247(「환불 때는 되돌리지 않는다 … 닫히면 전부」·2026-10-21 이중 복원), `OrderStatus.java:53`(종료 상태, 확인) | 환불 접수 때 복원 — 거부되면 다시 빼야 하고 그사이 팔리면 음수 |
| **PG-18** | **가상계좌: 계좌번호를 받지도 저장하지도 않는다.** 결제 원문 `raw_response -> 'virtualAccount'` 가 JSON 객체면 `send` 는 PG 취소를 부르지 않는다 — 조회만 해서 `c = d + 이 건` 이면 `done`(`lookup`), 아니면 `result = virtual_account`(행은 `requested`) 「가상계좌 결제는 상점관리자에서 환불한 뒤 다시 실행하세요」. 상점관리자 밖(계좌 이체)으로 돌려줬으면 `resolve` 의 직접 확인(PG-31) | 공식: `refundReceiveAccount` 는 「가상계좌 결제에만 필수」(부록 A). 3-D R-2(우리 결제창은 카드만 — `src/front/src/pay/main.ts:55` 의 `method: "CARD"`), 원문 19:1333·1376(환불 계좌를 받지 않는다 — 조회 화면이 계좌 변경 화면이 된다) | 실행 본문으로 받아 넘기기(저장 안 함) — 결과 불명 재전송마다 다시 받아야 하고 관리 화면이 남의 계좌 입력 화면이 된다. `method` 글자로 가르기 — 한국어 문서는 「가상계좌」, 영문 예시는 `CARD` 꼴이라 판(version)에 따라 다르다(추정) |
| **PG-19** | **결제 설정이 `configured` 가 아니면 보내지도 조회하지도 않는다** — 행은 그대로, `result = disabled`. 손님 취소는 그대로 커밋된다. 관리 `execute`·`recheck`·`resolve`(조회형)는 쓰지 않고 503 「결제 설정을 확인하세요」. 0원 실행과 `resolve` 의 직접 확인은 PG 를 쓰지 않아 설정과 무관하다 | 3-D PD-9·`PaymentSettings.active()`(확인) | 취소까지 503 — 결제를 끈 상점의 손님이 주문을 취소할 수 없다 |
| **PG-20** | **토스 `cancelReason` 은 고정 글자** 「주문 취소」(cancel)·「부분 환불」(partial). 손님·관리자의 사유는 `refunds.reason` 에만 둔다. `cancelAmount` 는 늘 싣는다(전체 취소도 남은 금액을 명시) | 공식 200자(부록 A). 자유 글자에 개인정보가 들 수 있다. 바깥 부분 취소가 있었으면 금액 없는 전액 취소는 다른 금액을 조용히 취소한다 — 명시하면 오류로 드러난다 | 사유를 200자로 잘라 보내기 |
| **PG-21** | **구매확정·자동 확정은 열린 환불을 기다린다(Ruling 1).** P-510 은 잠금 뒤 열린 환불(`requested`·`sent`)이 있으면 409 「처리 중인 취소·환불이 있어 확정할 수 없습니다」. `AutoConfirm` 은 `PICK`·`LOCK` 둘 다에 `NOT EXISTS (열린 환불)` 술어 | `confirmed` 는 종료 상태라(`OrderStatus.java:53`) 열린 환불이 있는 주문을 닫으면 PG-15 의 종료가 영영 오지 않는다. 원문 12:302·306(확정은 취소·환불 길을 닫는다) | 확정 뒤에도 실행 허용 — 돈은 나가도 주문은 `confirmed` 로 남아 정산·통계가 어긋난다 |
| **PG-22** | **사이트 유형 전환 검사에 열린 환불(Ruling 2).** `SiteTypeController.OPEN_ORDERS`(`:50`)를 `… WHERE o.status <> ALL(?) OR EXISTS (SELECT 1 FROM refunds r WHERE r.order_id = o.id AND r.status IN ('requested','sent'))` 로 | `TERMINAL`(`:47`)은 `cancelled` 를 끝으로 본다 — 결과 불명 환불이 남은 취소 주문이 있어도 cms 로 바뀌고, CMS_ORDERS 에는 A-507 POST 가 없어(3-F PF-22) 닫을 길이 사라진다 | 그대로 — 운영자가 상점관리자에서만 닫게 된다 |
| **PG-23** | **A-508 승인 결제 갈래(Ruling 3).** `PgPayment` 에 `Long balance`(토스 `balanceAmount`, 정수가 아니면 null). 우리 `approved` 행이고 같은 주문번호·`totalAmount = amount`·`0 ≤ balance ≤ total` 이면 PG 상태보다 먼저 `c` 로 판정(`d` 는 PG-5 와 같다 — `direct` 제외): `c = d`·`sent` 없음 → `match`, `c = d`·`sent` 있음 → `refund_sent`, `c = d + sent` → `refund_unrecorded`, 그 밖 → `refund_mismatch`. PG `FAILED` 는 기존 `approved_not_done`, `balance` 가 없으면 기존 판정. **pending 결제의 판정·`PARTIAL_CANCELED → PENDING` 접기(3-E R-9)는 그대로다.** 목록 질의에 `d`·`sent` 합 부질의 둘(N+1 없음) | `ReconcileController.java:321·330`(확인 — `approved` 인데 PG 부분 취소면 `pg_pending`, 전액 취소면 `approved_not_done` 으로 그린다), 공식 `totalAmount` 는 취소 뒤에도 최초 금액(부록 A) | `PgState` 에 부분 취소 값 — `judge`·`DepositExpiry` 의 모든 switch 가 바뀌고 3-E R-9 를 건드린다 |
| **PG-24** | **웹훅은 환불을 확정하지 않는다.** 우리 취소 뒤 오는 결제 상태 알림은 결제가 `approved` 라 조회 없이 `unchanged` 다(`WebhookController.java:316·327`, 확인). `ponytail:` 같은 결제의 두 번째 부분 취소 알림은 이벤트 키 `PAYMENT_STATUS_CHANGED:<키>:PARTIAL_CANCELED` 가 겹쳐 중복으로 버려진다 — 쓰지 않으니 받아들인다. 웹훅을 `sent` 환불의 「다시 확인」 신호로 쓸 일이 생기면 그때 키에 시각을 더한다 | 원문 50:199 「웹훅을 신호로만」, 공식 `CANCEL_STATUS_CHANGED` 는 해외 간편결제 전용(부록 A) | 웹훅 처리에서 환불 조회 — 큐·재시도 갈래가 는다 |
| **PG-25** | **P-508·P-509 흡수.** P-502 응답에 `refunds[]`(`id, kind, status, done_via, requester, amount, reason, reject_reason, created_at, done_at, items[{product_name, option_label, quantity, amount}]`), `OrderLine` 에 `id`·`settled_quantity`. 손님 화면은 `done_via` 로 「환불 완료」·「환불 완료(결제사 화면에서 처리)」(`manual`)·「직접 송금으로 환불됨」(`direct`)·「정산 완료(0원)」(`zero`)를 가른다. **P-509 는 화면만**(`/orders/:orderNo/receipt`) — P-502 응답과 `/api/site` 사업자 정보로 그리고 인쇄한다. 비회원 가림(3-F PF-8)이 그대로 든다. 「법정 영수증이 아니다 — 카드 영수증은 결제사」 한 줄 | 원문 11:153-154, 12:287(같은 술어), FR-612(스냅샷만), 3-F PF-7(P-505 흡수 선례). 검토 I-2(MANUAL 건을 따로 표시) | 경로 둘 — 같은 술어·같은 행을 다시 읽는 처리기만 는다 |
| **PG-26** | **작업 로그.** 관리 동작 여섯은 그 동작의 쓰기 트랜잭션에서 `recordInTx` — `order.refund`(요약 「접수 12000」·「실행 #2」·「다시 확인」·「거부」·「결제사 확인: <사유>」·「직접 환불 확인: <사유>」, 대상 주문번호, 환불 id 앞 8자)·`order.cancel`(「전체 취소 15000 (paid → cancelled)」). PG 결과는 환불 행(`status`·`pg_code`·`done_via`)이 기록이다. 손님 P-506·P-507 은 남기지 않는다 | CQ13 (가), 원문 15:732, 3-F PF-21(손님 동작은 남기지 않는다) | 결과마다 기록 — PG 뒤 트랜잭션에 기록 실패 갈래가 하나 더 생긴다 |
| **PG-27** | **권한.** V27 이 `order.cancel`(「배송 전 주문을 전체 취소하고 취소 경로의 환불을 다룬다」)·`order.refund`(「환불을 접수·실행·거부한다」)를 심고 operator 에 준다. `Permission` 둘(쇼핑몰 전용 표지). 편집자에게 주지 않는다 | 원문 15:130-131·266-267, CQ15 (가) | — |
| **PG-28** | **결제 다시 확인(3-D)은 `cancelled`·`refunded` 에 409 그대로** — `PaymentController.accepted`(`:447-450`)를 고치지 않는다. 결제 결과 주소를 다시 열어도 「결제 완료」라 답하지 않는다 | 3-F I-1 이 3-G 에 넘겼다(결정 문서 7086, 확인) | 200 — 취소된 주문에 결제 완료 화면 |
| **PG-29** | **V27 하나**(4절). 기존 트리거와 부딪히지 않는다: `refunded_amount` 는 `payments_no_update_cols`·`payments_final`(`V24:38-44`) 목록 밖, `settled_quantity` 는 `order_items_no_update_cols`(`V23:106-108`) 목록 밖이다(확인). 취소 응답 원문은 `payments_final` 때문에 결제 행이 아니라 `refunds.pg_response` 에 가려서 넣는다 | 한 단계 마이그레이션 하나(V20~V26 관례) | — |
| **PG-30** | **0원.** 품목 금액 0 도, 요청 합 0 도 받는다. 0원 행도 같은 상태 기계를 지나되 `send` 는 조회·PG·결제 설정 없이 곧바로 `done`(`done_via = zero`)으로 적는다 — 손님 요청은 관리자의 실행을 기다리고, 관리 접수는 곧바로 닫힌다. 영수증은 「정산 완료(0원)」. 0원 `kind = cancel` 행은 만들지 않는다(PG-10) | 코드 확인: 0원 상품을 허용한다(`ProductsController.java:155` `Money.priceError(basePrice, 0, MAX)`, `V23:47` `unit_price BETWEEN 0 AND …`). 공개 주문의 할인은 0 이다(`CheckoutController.java:336` `Money.apportion(amounts, 0)`, 3-C 스펙 34행) — 그래서 지금 0원 수량은 0원 상품에서만 나오고, 1원 미만 단가는 할인이 생길 때 나온다. 검토 I-7: 0 이면 422 라 그 품목은 끝까지 정산되지 않아 배송 뒤 주문이 `refunded` 에 닿지 못했다 | 0원이면 422 — 위 막다른 길. 0원은 접수 즉시 `done` — 배송 뒤 품목의 수량 정산은 관리자가 승인해야 한다(원문 14 5-1) |
| **PG-31** | **`resolve` — PG 를 부르지 않고 사람이 닫는 길 둘.** 사유 1~500자, 재인증, 작업 로그. ⓐ **기본(결제사 확인)**: `requested`·`sent`, 결제 설정이 켜져 있어야 하고(아니면 503) 조회해서 `c ≠ d`(PG 에 우리 밖 취소의 흔적)일 때만 `done`(`manual`). `c = d` 면 409 「결제사에 이 환불의 흔적이 없습니다 — 돌려주지 않았으면 거부하세요」. 이 건 밖의 `sent` 가 있으면 `busy`. ⓑ **직접 확인**(`direct: true` — 「PG 밖에서 직접 돌려줌」): 앱이 PG 로 돌려줄 수 없거나 거부가 막힌 경우만 — **가상계좌 결제이거나 주문이 `cancelled`**. 행은 `requested`, 또는 `sent` 이고 `sent_at + 14일` 이 지남(진행 중인 PG 시도가 없다). `c` 를 보지 않는다. `done`(`direct`) — `d` 에 들지 않는다(PG 를 지나지 않은 돈). 그 밖(앱이 보낼 수 있는 결제의 살아 있는 주문)은 409 로 `reject` 를 안내한다. 둘 다 종료 판정(PG-15)을 한다 | 원문 19:3518-3520 「결제사 화면에서 확인할 때까지 열어 둔다」 뒤에 누를 단추. 검토 I-2(조회 없는 닫기는 돈이 나가지 않았는데 「환불 완료」), I-3(계좌 이체로 직접 돌려준 건이 영원히 열린다) | 조회 없이 닫기(이전 판) — I-2. 직접 확인을 모든 주문에 — 살아 있는 카드 주문은 `reject` 하고 앱 밖에서 돌려주면 된다. `sent` 에도 직접 확인을 14일 안에 — 진행 중인 PG 취소가 나중에 적용되면 두 번 나간다 |

---

## 2. 동작

처리기는 `TransactionTemplate`(3-C·3-E 꼴). 시각은 DB 시계다. PG 호출은 모두 트랜잭션 밖이다.

### 2.1 환불 한 건

```
requested ──send: 조회 c=d──▶ sent ──Done(c'=d+이 건)·다시 확인 조회 c=d+이 건──▶ done(pg·lookup)
requested ──조회 c=d+이 건 / 0원──▶ done(lookup·zero)            (보내지 않음)
sent ──결과 불명·명시 거절·Done(c'=d)──▶ sent(pg_code)   다시 확인: c=d·14일 안 → 같은 키
sent ──다시 확인: c=d 이고 [명시 거절·냉각 지남] 또는 [14일 지남]──▶ requested(attempt+1 → 새 키)
requested ──reject(사유, 취소 주문 아님)──▶ rejected
requested·sent ──resolve ⓐ 조회 c≠d──▶ done(manual)    ⓑ 직접(가상계좌·취소 주문)──▶ done(direct)
```

### 2.2 보내기 `Refunds.send(refundId)` — 조회 먼저

```
0 읽기(잠금 없음): 행·결제 키·주문번호·결제 금액·가상계좌 여부·d(같은 결제의 done 중 done_via ≠ direct 합)
  이 건이 0원 → T(done·zero) 끝. 같은 결제에 이 건 밖의 sent → busy(조회하지 않는다)
1 결제 설정이 없으면 → disabled
2 lookup → Done·같은 주문번호·totalAmount = 결제 금액·0 ≤ balance ≤ total 이면 c = total − balance, 아니면 lookup_failed(쓰지 않음)
3 requested: c = d + 이 건 → T(done·lookup) | c ≠ d → mismatch | 가상계좌 → virtual_account | c = d → T(선점: sent·sent_at) → 4
  sent:      c = d + 이 건 → T(done·lookup)
             | c = d 이고 (14일 지남 또는 (pg_code ∈ 명시 거절 표 이고 sent_at + 냉각 지남)) → T(requested·attempt+1·pg_code NOT_APPLIED) → requeued
             | c = d 이고 14일 안 → 4(같은 키)
             | 그 밖 → mismatch
4 cancel(키 refund-<id>-<attempt>, cancelAmount = 이 건, 고정 사유)
  Done(같은 주문번호·결제 키): c' = d + 이 건 → T(done·pg) | c' = d → sent(pg_code NO_TRACE) | balance 없음·그 밖 → T(done·pg) + ERROR 한 줄
  Declined(명시 거절) → sent(pg_code = 그 코드) → declined | Unknown·BadKey·다른 주문번호 → sent(pg_code) → sent
  (sent 그대로의 쓰기는 잠금 없는 한 줄 UPDATE … WHERE status='sent' AND attempt=?)
T(…) = 주문 행 FOR NO KEY UPDATE → 행 status·attempt 비교-교환 → d 를 다시 읽어 0 단계의 d 와 같을 때만(아니면 changed 409)
       → 같은 결제에 이 건 밖의 sent 가 있으면 busy 409(선점·조회 done 모두 — PG-6) → done 이면 종료 판정(PG-15) → recordInTx(관리 동작) → 커밋
```

`result` ∈ `done`·`sent`(결과 불명)·`declined`(명시 거절 — 냉각 뒤 다시 확인)·`requeued`(새 키로 다시 실행할 수 있음)·`mismatch`·`virtual_account`·`disabled`·`lookup_failed`·`busy`·`changed`·`record_failed`.

### 2.3 전체 취소 `Refunds.cancel`(P-506·A-507 `/cancel`) — 트랜잭션 하나 뒤 `send`

① 주문 행 잠금(P-506 은 소유권 술어 `OrdersController.OWNED` — 없으면 404) ② 같은 주문·`kind = cancel`·같은 `request_key` 행이 있으면 그 건(200) ③ 상태 `paid`·`preparing` 아니면 409 ④ `move(→ cancelled)` ⑤ 재고 문장 셋(PG-17) ⑥ 품목 `FOR NO KEY UPDATE`(id 순) → `settled_quantity = quantity` ⑦ 결제 행 잠금 ⑧ 열린 `requested` 부분 환불은 `rejected`(`reject_reason` 「전체 취소에 합쳤습니다」)로 닫고 그 금액을 `refunded_amount` 에서 뺀다 — 그 돈은 ⑨ 의 취소 행으로 옮겨 가므로 PG-13 의 「취소 주문 거부 금지」와 어긋나지 않는다(수량은 ⑥ 이 이미 전부로 두었으니 빼지 않는다) ⑨ 남은 금액 `amount − refunded_amount` 가 0 보다 크면 그만큼 더하고 `kind = cancel` 행(`requested`) ⑩ (관리) `recordInTx` ⑪ 커밋 ⑫ 행이 있으면 `send`. `sent` 부분 환불 S 가 있으면 취소 행 금액은 S 를 빼고 셈하고 ⑫ 는 `busy` — 취소 행은 `requested` 로 남아 S 가 닫힌 뒤 관리자가 실행한다(P3G-28).

### 2.4 부분 환불 접수(P-507·A-507 `/refunds`)

① 주문 행 잠금 ② 같은 주문·`kind = partial`·같은 키면 그 건 ③ 상태 넷(PG-11) 아니면 409, (관리) PG-14 의 `order.cancel` 검사 ④ 품목을 이 주문 소속으로, id 순 `FOR NO KEY UPDATE` ⑤ 품목마다 남은 수량 검사·`L` 읽기·PG-7 식 ⑥ `settled_quantity += q`(CHECK) ⑦ 결제 `refunded_amount += 합`(23514·22003 → 422 「환불 가능 금액을 넘었습니다」) ⑧ `refunds`·`refund_items`(품목 금액 포함) INSERT ⑨ (관리) `recordInTx` ⑩ 커밋 ⑪ (관리만) `send`.

### 2.5 거부

잠금 → 주문이 `cancelled` 면 409(PG-13) → `requested` 인지(아니면 409) → `refunded_amount −= amount`, `refund_items` 마다 `settled_quantity −= quantity` → `rejected`·`reject_reason` → `recordInTx` → 커밋. 손님은 P-502 에서 사유를 읽는다.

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
| 9 | 상점관리자에서 직접 부분 취소 | 다음 `send` 의 조회가 `c ≠ d` → `mismatch`, A-508 `refund_mismatch`. 금액이 같은 건을 접수해 실행하면 `c = d + 이 건` 으로 `done`(보내지 않음). 금액이 품목 식으로 만들 수 없으면 `resolve` ⓐ |
| 10 | 결과 불명 뒤 시크릿 키 교체 | 「다시 확인」의 조회가 먼저라 이미 된 취소를 두 번 보내지 않는다. 미적용인데 첫 요청이 토스에서 아직 진행 중이면 새 API 키의 같은 키가 새 요청일 수 있다(추정 — 8.4) |
| 11 | 자동 확정과 열린 환불 | 자동 확정은 고르지 않는다(PG-21). 늦게 온 P-507 은 확정 뒤 잠금에서 409 |
| 12 | `done` 기록 + 종료 실패 | `pg_response` 만 남고 `sent`(PG-16), 「다시 확인」이 닫는다 |
| 13 | 손님이 남의 주문·다른 주문의 품목 id | 404 한 몸(P-502 와 같은 글자) |
| 14 | 남의 주문에 같은 `request_key` | 별개 행 — 키는 주문·종류마다다 |
| 15 | 요청 본문의 `amount`·`refunded_amount`·`status`·계좌 | 읽지 않는다 — 결과가 같다 |
| 16 | 비회원 grant 로 P-506 | 된다 — 돈은 원래 결제 수단으로만 간다(R-6) |
| 17 | 진행 중 첫 취소(시한으로 Unknown) + 같은 키 재요청에 거절 코드 | 표 밖 코드면 Unknown 이라 같은 키에 머문다. 표 안 코드여도 냉각 시간 전에는 같은 키다(PG-5) |
| 18 | 보내는 중(PG 호출 붙잡힘)인 건에 `resolve` | ⓐ 조회 `c = d` → 409, ⓑ 14일 안 `sent` → 409. 호출이 끝나면 `done` 하나 |
| 19 | 같은 금액 `requested` 둘을 동시에 실행, 바깥 취소 하나(`c = d + 금액`) | 하나 `done`(`lookup`), 다른 쪽은 `d` 재읽기에서 `changed` 409 |

### 2.8 취소된 주문의 열린 환불 — 빠져나가는 길

취소된 주문에서는 `reject` 가 막힌다(PG-13). 모든 열린 행에 끝까지 PG 동작에 기대지 않는 길이 하나 이상 있다 — 마지막 둑은 직접 확인(PG-31 ⓑ)이다.

| 행 | 결제·설정 | 길 |
|---|---|---|
| `requested`, 0원 | — | 실행 → `done`(`zero`) |
| `requested` | 카드·설정 켜짐 | 실행 → 2.2 / 조회 `c = d + 이 건` → `done` / 바깥 취소 흔적(`c ≠ d`) → `resolve` ⓐ / PG 밖 송금 → `resolve` ⓑ |
| `requested` | 카드·설정 꺼짐 | `resolve` ⓑ(실행·ⓐ 는 503). 설정을 켜면 윗줄 |
| `requested` | 가상계좌 | 상점관리자 환불 뒤 실행(조회 → `done`) / 계좌 이체 → `resolve` ⓑ |
| `sent` | 설정 켜짐 | 다시 확인: `c = d + 이 건` → `done` / `c = d`·14일 안 → 같은 키 / `c = d`·[명시 거절·냉각] 또는 14일 → `requested`(윗줄) / `c ≠ d` → `resolve` ⓐ / 조회가 계속 실패 → 14일 뒤 `resolve` ⓑ |
| `sent` | 설정 꺼짐 | 14일 뒤 `resolve` ⓑ. 설정을 켜면 윗줄 |
| `sent` | 가상계좌 | 생기지 않는다(가상계좌는 보내지 않는다 — PG-18) |

살아 있는 주문은 `requested` 를 `reject` 할 수 있어 이 표의 직접 확인이 필요 없다. 그쪽의 남은 구멍 하나는 13.4 에 적었다.

---

## 3. API

| 경로 | 권한 | 본문 | 응답 |
|---|---|---|---|
| `POST /api/shop/orders/{orderNo}/cancel` | `@PublicApi` + 소유권 술어 | `{request_key, reason?}` | 200 `{order_status, refund?: {id, status, amount}, result?}`, 404, 409, 422 |
| `POST /api/shop/orders/{orderNo}/refunds` | 〃 | `{request_key, items: [{order_item_id, quantity}], reason?}` | 201 `{refund_id, amount}`(같은 키 200), 404, 409, 422 |
| `POST /api/admin/shop/orders/{orderNo}/cancel` | `ORDER_CANCEL` + 재인증 | `{request_key, reason?}` | 200 `{order_status, refund?, result?}`, 404, 409, 422 |
| `POST /api/admin/shop/orders/{orderNo}/refunds` | `ORDER_REFUND`(+ PG-14) + 재인증 | P-507 과 같다 | 201·200 `{refund_id, amount, status, result}`, 403 |
| `POST …/refunds/{refundId}/execute` · `/recheck` | 〃 + 재인증 | 없음 | 200 `{refund_id, status, result, pg_code?}`, 404, 409, 503 |
| `POST …/refunds/{refundId}/resolve` | 〃 + 재인증 | `{reason, direct?}` | 200 `{refund_id, status, done_via}`, 404, 409, 422, 503 |
| `POST …/refunds/{refundId}/reject` | 〃 | `{reason}` | 204, 404, 409, 422 |
| `GET /api/shop/orders/{orderNo}`(P-502) | 그대로 | — | + `refunds[]`, 품목 `id`·`settled_quantity` |
| `GET /api/admin/shop/orders/{orderNo}`(A-505) | 그대로(두 모드) | — | + `refunds[]`(P-502 칸 + `attempt, pg_code, sent_at, recheck_until, retry_after`), 품목 칸 둘 |
| `GET /api/admin/shop/payments`(A-508) | 그대로 | — | `diff` 에 셋(PG-23) |

커밋한 뒤의 PG 결과는 상태 코드가 아니라 `result` 칸이다(주문 취소·접수는 이미 됐다). 커밋 전 거부만 4xx 다. `record_failed` 만 500. 재인증 403 은 기존 재인증 문서꼴(`ApiErrors`). `recheck_until`(= `sent_at + 14일`)·`retry_after`(= `sent_at + 냉각`)는 서버가 셈한다.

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
    -- 서버가 셈한 값(PG-7). 0원은 품목 환불에만(수량 정산 — PG-30)
    amount        integer     NOT NULL CONSTRAINT refunds_amount_check CHECK (amount BETWEEN 0 AND 2000000000),
    reason        text        NOT NULL DEFAULT '' CONSTRAINT refunds_reason_check CHECK (length(reason) <= 500),
    -- 요청 때의 사유를 덮어쓰지 않는다(원문은 덮어썼다 — R-8)
    reject_reason text        CONSTRAINT refunds_reject_reason_check CHECK (length(reject_reason) BETWEEN 1 AND 500),
    -- 화면이 만든 UUID v4. 주문·종류마다 하나(PG-3)
    request_key   text        NOT NULL CONSTRAINT refunds_request_key_check
                              CHECK (request_key ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'),
    -- PG Idempotency-Key = refund-<id>-<attempt>. 새 키 조건(PG-5)에서만 오른다. 상한은 두지 않는다(넘침 500 을 만들지 않게)
    attempt       integer     NOT NULL DEFAULT 1 CONSTRAINT refunds_attempt_check CHECK (attempt >= 1),
    -- 이 시도의 선점 커밋 시각 — 14일 창·냉각 시간의 기준(PG-4·5)
    sent_at       timestamptz,
    -- 마지막 PG 코드(관리 화면만). NO_TRACE·NOT_APPLIED 는 우리가 붙인다. 원문 글자는 싣지 않는다
    pg_code       text        CONSTRAINT refunds_pg_code_check CHECK (length(pg_code) BETWEEN 1 AND 100),
    -- 취소 응답 원문(카드 칸·secret 을 가린 뒤 — PaymentController.mask)
    pg_response   jsonb,
    -- 어떻게 닫혔나(PG-2). direct 는 PG 를 지나지 않은 돈이라 대조 합 d 에서 뺀다
    done_via      text        CONSTRAINT refunds_done_via_check CHECK (done_via IN ('pg', 'lookup', 'manual', 'direct', 'zero')),
    done_at       timestamptz,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT refunds_order_kind_request_key UNIQUE (order_id, kind, request_key),
    CONSTRAINT refunds_cancel_amount_check CHECK (amount > 0 OR kind = 'partial'),
    CONSTRAINT refunds_sent_at_check CHECK (status <> 'sent' OR sent_at IS NOT NULL),
    CONSTRAINT refunds_done_at_check CHECK ((status = 'done') = (done_at IS NOT NULL)),
    CONSTRAINT refunds_done_via_pair_check CHECK ((status = 'done') = (done_via IS NOT NULL)),
    CONSTRAINT refunds_zero_check CHECK (done_via IS DISTINCT FROM 'zero' OR amount = 0),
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
    -- 이 품목 몫의 금액(PG-7). 다음 건의 식이 살아 있는 합을 뺀다
    amount        integer     NOT NULL CONSTRAINT refund_items_amount_check CHECK (amount BETWEEN 0 AND 2000000000),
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
    ('order.cancel', '배송 전 주문을 전체 취소하고 취소 경로의 환불을 다룬다'),
    ('order.refund', '환불을 접수·실행·거부한다');
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p WHERE r.key = 'operator' AND p.key IN ('order.cancel', 'order.refund');
```

애플리케이션 불변식(DB 가 막지 못함 — 순수 함수·통합 시험 끝마다 단언, P3G 머리말): `refunded_amount = Σ amount(requested·sent·done)`, 취소되지 않은 주문에서 `settled_quantity = Σ refund_items.quantity(requested·sent·done)`, 취소된 주문에서 `settled_quantity = quantity`, `refunds.amount = Σ refund_items.amount`(partial), 환불액 식(PG-7), `pg_response` 가림.

---

## 5. 어댑터

- **`PgPayment.balance`**(`Long`, nullable) — `TossGateway.done` 이 `balanceAmount` 가 정수일 때만 채운다. 승인·조회의 판정(`judge`)은 쓰지 않는다 — 3-D·3-E 동작 그대로. 기존 6·7인자 생성자는 `balance = null` 로 남긴다(시험 가짜가 깨지지 않게).
- **취소 해석**(`TossGateway.call` 의 `cancel` 갈래 — 지금은 `BadKey` 밖의 4xx 가 모두 Unknown, `:323-339` 확인): 200 → `Done`(같은 `done` 해석). 4xx 이고 코드가 **명시 거절 표**면 `Declined(code)`. 그 밖(5xx·표 밖 4xx·시한·1 MiB 초과)은 모두 `Unknown`. 인증 셋은 지금처럼 `BadKey`.
- **명시 거절 표(화이트리스트 일곱)** — 그 결제·그 요청을 PG 가 처리하지 않겠다는 코드만: 400 `REFUND_REJECTED`·`EXCEED_CANCEL_AMOUNT_DISCOUNT_AMOUNT`, 403 `NOT_CANCELABLE_PAYMENT`·`NOT_ALLOWED_PARTIAL_REFUND`·`NOT_ALLOWED_PARTIAL_REFUND_WAITING_DEPOSIT`·`EXCEED_MAX_REFUND_DUE`·`NOT_CANCELABLE_PAYMENT_FOR_DORMANT_USER`. **표 밖은 Unknown 이다** — 일시·모호한 코드(`FORBIDDEN_CONSECUTIVE_REQUEST`·`INVALID_REQUEST`·`FORBIDDEN_REQUEST`·`NOT_CANCELABLE_AMOUNT`·`EXCEED_CANCEL_LIMIT`·`PROVIDER_ERROR`), 이미 됐을 수 있다는 코드(`ALREADY_CANCELED_PAYMENT`·`ALREADY_REFUND_PAYMENT` — 다시 확인의 조회가 닫는다), 우리가 쓰지 않는 칸의 코드(계좌·`refundableAmount`·`cancelRequestId` 관련), `NOT_FOUND_PAYMENT`. 표는 공식 오류 표(부록 A)의 코드 이름과 상태로 골랐다 — 코드별 뜻풀이 대조는 하지 않았다(R-12). 거절도 행을 `sent` 에 둔다(PG-5) — 표가 틀려도 같은 키에 머물 뿐이다. `DepositExpiry` 는 취소가 `Done` 이 아니면 거절·불명을 가리지 않고 재조회한다(13.2 4).
- `PaymentGateway.cancel` 시그니처는 그대로다(3-H 도 같은 것을 쓴다). 가짜 PG(`FakeGateway`)는 취소 결과 지정·인자 기록(`onCancel`·`CANCEL_ARGS`)과 조회 붙잡기(`lookupHold`)를 그대로 쓴다(확인). `hold` 는 confirm 만 붙잡으므로(`FakeGateway.java:66-68·137`, 확인) 취소 붙잡기와 잔액을 실은 조회 응답을 더한다(계획 해석 3).

---

## 6. 화면

- **쇼핑몰(storefront chunk)** `OrderDetail`: 「주문 취소」(`paid`·`preparing`, `ConfirmButton` 「주문을 취소할까요? 결제한 금액은 결제 수단으로 돌아갑니다」), 「부분 환불 요청」(네 상태, 품목마다 0~남은 수량 고르기·사유 칸, 요청 키는 폼을 열 때 `crypto.randomUUID()` — 다시 누르면 같은 키), 「취소·환불 내역」(P-508 — 종류·상태 이름 「접수」·「처리 중」·「환불 완료」·「거부」 + `done_via` 문구(PG-25)·금액·품목·거부 사유), 「주문서 보기」 링크. 새 `Receipt`(`/orders/:orderNo/receipt` — 사업자 정보·주문번호·주문일·품목 스냅샷·금액 넷·환불 완료 건과 그 길·「실 결제액」 = 합계 − 완료 합, 인쇄 단추, `@media print`).
- **관리(shop chunk)** `OrderPage` 에 「취소·환불」 구역: 품목 표에 「환불 n · 남은 m」과 「환불된 수량의 재고는 자동으로 돌아가지 않습니다 — 주문이 취소되면 전부 돌아갑니다」 한 줄(원문 50:247, 입고 화면은 3-I), 환불 행 표(상태·`done_via`·금액·품목·요청자·시도·`pg_code`·다시 확인 기한·새 키 가능 시각) + 행 단추(실행·다시 확인·거부·결제사에서 확인함·직접 돌려줌 — 뒤 셋은 사유 칸, 거부는 취소된 주문에서 숨김, 직접 돌려줌은 가상계좌·취소 주문에서만 「PG 밖에서 직접 송금한 것을 확인했습니다」 확인란), 「환불 접수」 폼, 「전체 취소」(`paid`·`preparing`). 단추는 `/api/me` 의 `order.refund`·`order.cancel`(PG-14 의 상태별)과 `site.type === "shop"` 일 때만. 재인증 403 은 기존 재인증 대화(결제 설정 저장과 같은 꼴). `result` 마다 문구 하나(글자는 계획이 정한다).
- **관리** `PaymentsPage`: `refund_sent`·`refund_unrecorded`·`refund_mismatch` 문구 셋.
- **예산(추정 — 측정으로 확정)**: storefront +6 kB, shop +6 kB, `index` +0.3 kB(라우트 한 줄), `AdminGate` 0. html-sinks 예외 표는 늘지 않는다(링크 없음).

---

## 7. 보안 점검 — 원문 86·15 에서 이 단계에 닿는 행

| 항목 | 이 스펙 |
|---|---|
| 86 5.12 PG 취소는 한 함수 | PG-1, P3G-12(호출처 grep) |
| 86 5.16 결과 불명 14일 | PG-4·5, P3G-8·9 |
| 19 C9 금액을 받지 않는다 | PG-7, P3G-3 |
| 15 SC-6·86 2.6 소유권 술어·같은 404 | 2.3 ①·2.4 ④, P3G-14 |
| 15 5.3-1 돈이 나가면 재인증 | PG-10·12·13·31, P3G-15 |
| 85 GAP-11 상태로 권한 분기 | PG-14, P3G-15 |
| CSRF(3-F P3F-10 꼴) | P3G-30 |
| DEC-3.7 카드 칸 가림 | `pg_response` 는 `mask` 뒤, 계좌 칸 없음(PG-18), P3G-17 |
| NFR-210 사용자용·로그용 오류를 나눈다 | 손님 응답에 `pg_code`·PG 원문 없음(로그에만), 관리 화면은 코드 글자만 |
| 원문 30 「돈 기록은 지우지 않는다」 | 4절 트리거 넷, P3G-1 |

---

## 8. 시험 계획

### 8.1 완료 기준

개요 완료 기준은 ①=P3G-5, ②=P3G-3, ③=P3G-2, ④=P3G-4, ⑤=P3G-8, ⑥=P3G-12 다. 경쟁 시험은 원시 연결이 주문 행을 쥐고 `awaitLockWaiters(n)` 로 기다림을 확인한다(3-F 꼴). PG 는 가짜 공장(3-D PD-26)이다. **돈을 쓰는 통합 시험은 끝마다 `ledgerHolds(orderId)` 로 4절 불변식 넷(`refunded_amount`·`settled_quantity`·`refunds.amount` 의 합)을 단언한다**(검토 I-4).

- **P3G-1** (`MigrationTest` 「V27_…」) 판 목록 끝 `27`. 23514: `refunded_amount` > `amount`·음수, `pending` 결제에 `refunded_amount` > 0, `settled_quantity` > `quantity`, `kind = cancel` 에 `amount` 0, 꼴이 아닌 `request_key`(대문자·35자), `sent` 인데 `sent_at` 없음, `done` 인데 `done_at`·`done_via` 없음, `zero` 인데 금액 > 0, `rejected` 인데 사유 없음, `refund_items.amount` 음수, `attempt` 0. 23505: 같은 주문·같은 종류·같은 키(종류가 다르면 지난다), 같은 결제의 `sent` 둘. P0001: 환불·품목 행 DELETE, `amount` 등 고정 칸 SET, `done`·`rejected` 행 UPDATE, `refund_items` UPDATE. 지나는 것: `requested → sent → done`, `refunded_amount`·`settled_quantity` 고치기, 0원 `partial`. `order.cancel`·`order.refund` 는 operator 에만.
  - 결과(3-G): `MigrationTest` 「V27_환불_표와_선점_칸과_트리거와_권한이_스펙_그대로다」, 판 목록은 `SystemApiTest` 도 `27`. 최종 V27 은 4절 SQL 과 글자까지 같다(Task 8 python 대조). 바뀐 기존: `MigrationTest` 의 권한 수 33 → 35 일곱 곳(계획은 여덟 — 구현 Ruling R-T1-2)
- **P3G-2** (③) 순수 표(`RefundsTest`): net 25,000·n 2 → 12,500·12,500. net 10,001·n 3 의 모든 나눔(1+1+1·2+1·1+2·3) 합 10,001. **거부가 낀 순서**(손셈 확인 — 품목 하나, 각 1개): net 10,000·n 3 — A 3333·B 3333·C 3334, A 거부, D 3333 → 살아 있는 B·C·D 3333·3334·3333 합 10,000(원문 식이면 D 3334·합 10,001). net 6·n 4 — A 1·B 2·C 1, B 거부, D 2·E 2 → 살아 있는 A·C·D·E 1·1·2·2 합 6(원문 식이면 D 1·E 2·합 5). net 1·n 4 — A 0·B 0·C 0·D 1, A·B·C 거부, E 0·F 0·G 0 → 합 1(`max` 가 없으면 E 가 −1). net 0 → 모두 0. 통합: 품목 셋 주문의 전 수량을 섞인 순서로 하나씩 접수·실행, 하나는 거부 뒤 다시 접수 → 합 = `subtotal − discount`, 이어 전체 취소 → 모든 환불 합 = 결제 금액(끝마다 `ledgerHolds`).
  - 결과(3-G): `RefundsTest` 「P3G_2_금액_식」(손셈 표 그대로)·「P3G_2_최대값에서_넘치지_않는다」, 통합 `RefundCloseApiTest` 「P3G_2_품목_셋_전_수량을_섞어_접수_실행_하나는_거부_뒤_다시_접수하면_합이_subtotal_빼기_discount_이어_전체_취소하면_결제_금액」. 변이 V1·V1a·V1b Red
- **P3G-3** (②) P-507·A-507 본문에 `amount: 1`·`refunded_amount`·`status`·`price` 를 실어도 행 금액·상태가 싣지 않은 요청과 같다.
  - 결과(3-G): `RefundRequestApiTest` 「P3G_3_금액_상태_가격_칸을_실어도_같은_행」
- **P3G-4** (④) 같은 키 두 번 → 행 하나·PG 취소 1회·둘째 200 같은 id. P-506 도 같다(남은 금액이 0 인 취소는 행이 없어 둘째가 409 — PG-10). P-507 에 쓴 키로 P-506 → 취소된다. 다른 주문의 같은 키는 따로 접수된다.
  - 결과(3-G): `RefundRequestApiTest` 「P3G_4_같은_키_두_번이면_행_하나_둘째_200_같은_id」·「P3G_4_P506_같은_키는_같은_결과」·「P3G_4_남은_금액_0_인_취소의_둘째는_409_ALREADY_CANCELLED」·「P3G_4_P507_키로_P506_을_보내면_취소된다」·「P3G_4_다른_주문의_같은_키는_따로」, `RefundSendApiTest` 「P3G_4_같은_키_둘째는_보내지_않는다_PG_취소_1회」. 변이 V2a·V16·V16a Red
- **P3G-5** (①, W3-17) ⓐ 같은 품목 남은 1개에 동시 요청 둘 → 201 하나·422 하나. ⓑ 원시 연결 두 개가 SQL 로 `refunded_amount` 를 상한 − 1 로 둔 결제에 동시에 `+1`·`+1` 을 25회차 → 매 회차 하나만 커밋(23514), 끝값 ≤ `amount`. ⓒ 결제 20억 원에 SQL 로 `refunded_amount` 15억 → 7억짜리 품목 요청 → 422(22003 이 500 이 아니다).
  - 결과(3-G): `RefundRequestApiTest` 「P3G_5_a_남은_1개에_동시_둘은_201_하나_422_하나」·「P3G_5_b_상한_근처_동시_더하기_25회차는_하나만」·「P3G_5_c_20억_결제에_15억_선점이면_7억_품목은_422_OVER」. 변이 V2·V2c Red, V3 은 Green(둑 확인)
- **P3G-6** P-506: `paid`·`preparing` → `cancelled`·재고가 원래 수량만큼(앞선 배송 전 부분 환불 몫 포함)·PG 취소 1회(`cancelAmount` = 남은 금액, 사유 「주문 취소」). **가짜 PG 의 취소 호출을 붙잡은 동안** 다른 연결이 주문 행을 곧바로 잠그고(대기 0) 주문이 이미 `cancelled` 다. `in_transit`·`delivered`·`awaiting_deposit` → 409·상태·재고 그대로. 동시 P-506 둘 → 재고 한 번. 열린 `requested` 부분 환불은 `rejected`(사유 「전체 취소에 합쳤습니다」)이고 그 금액이 취소 환불에 든다.
  - 결과(3-G): `RefundRequestApiTest` 「P3G_6_paid_와_preparing_은_cancelled_재고_원래_수량_취소_행_남은_금액」·「P3G_6_in_transit_delivered_awaiting_deposit_는_409_그대로」·「P3G_6_동시_P506_둘은_재고_한_번」·「P3G_6_열린_requested_부분_환불은_rejected_합치기_사유와_금액이_취소_행에」, `RefundSendApiTest` 「P3G_6_취소_PG_는_1회_cancelAmount_남은_금액_사유_주문_취소」·「P3G_6_PG_취소를_붙잡은_동안_주문_행은_곧바로_잠기고_이미_cancelled」(대기 0·활성 연결 0). 변이 V11·V12·V13 Red
- **P3G-7** 재고: 배송 전 부분 환불(접수·실행·거부)은 재고를 바꾸지 않는다. 배송 뒤 환불은 종료(`refunded`)까지 재고 그대로.
  - 결과(3-G): `RefundRequestApiTest` 「P3G_7_배송_전_부분_환불_접수는_재고를_바꾸지_않는다」, `RefundCloseApiTest` 「P3G_7_배송_뒤_환불은_실행_거부_종료까지_재고_그대로」. 변이 V10 Red
- **P3G-8** (⑤) Unknown → `sent`·`pg_code`. 「다시 확인」: 조회 미적용이면 **같은** `Idempotency-Key`(`refund-<id>-1`)로 다시. `created_at` 20일 전·`sent_at` 1일 전인 건 → 같은 키로 다시 보낸다. `sent_at` 14일 − 1분 전 → 같은 키, 14일 + 1분 전 → 보내지 않고 `requested`·attempt 2·`NOT_APPLIED`·`requeued`, 다음 실행 키 `refund-<id>-2`. 조회가 적용됨이면 보내지 않고 `done`(`lookup`).
  - 결과(3-G): `RefundSendApiTest` 「P3G_8_Unknown_이면_sent_와_pg_code」·「P3G_8_다시_확인_미적용이면_같은_키_refund_id_1」·「P3G_8_created_at_20일_전_sent_at_1일_전은_같은_키」·「P3G_8_sent_at_14일_빼기_1분은_같은_키_14일_더하기_1분은_requeued_attempt_2_NOT_APPLIED」·「P3G_8_다시_확인_적용됨이면_보내지_않고_done_lookup」. 변이 V4·V6·V6a Red
- **P3G-9** 새 키 조건: 명시 거절(`NOT_CANCELABLE_PAYMENT`) → `sent`·`pg_code`·`declined`·조회 0회. 다시 확인: 냉각 전·`c = d` → 같은 키, `sent_at` 을 냉각 + 1분 전으로 → `c = d` 면 `requested`·attempt + 1, `c = d + 이 건` 이면 `done`. 표 밖 4xx(`FORBIDDEN_CONSECUTIVE_REQUEST`·`INVALID_REQUEST`) → Unknown: 냉각이 지나도 `c = d` 면 같은 키(14일 전까지 새 키 없음). Done 인데 `c' = d` → `sent`·`NO_TRACE`(I-8), 다시 확인이 닫는다.
  - 결과(3-G): `RefundSendApiTest` 「P3G_9_명시_거절은_sent_pg_code_declined_조회_0회」·「P3G_9_냉각_전_c_eq_d_는_같은_키」·「P3G_9_냉각_뒤_c_eq_d_는_requested_attempt_더하기_1」·「P3G_9_냉각_뒤_c_eq_d_더하기_이_건은_done」·「P3G_9_표_밖_4xx_는_냉각이_지나도_같은_키」·「P3G_9_Done_인데_c_프라임_eq_d_면_sent_NO_TRACE_다시_확인이_닫는다」, `TossGatewayTest` 「P3G_취소_명시_거절_일곱은_Declined」·「P3G_취소_표_밖_4xx_는_Unknown」·「P3G_취소_인증_셋은_BadKey_그대로」·「P3G_취소_200_은_Done_이고_balanceAmount_를_읽는다」. 변이 V5·V5a·V5b Red
- **P3G-10** 조회 먼저: 바깥 취소가 있으면(`c ≠ d`, `c ≠ d + 이 건`) PG 취소 0회·`mismatch`·행 그대로. `c = d + 이 건` 이면 취소 0회·`done`. 조회가 다른 주문번호·`totalAmount` 다름·`balance` 없음·`balance` 범위 밖이면 `lookup_failed`·0회. **같은 금액 `requested` 둘을 동시에 실행**(조회는 둘 다 `c = d + 금액`, `lookupHold` 로 둘 다 조회를 지난 뒤 놓음) → `done` 하나·`changed` 409 하나(2.7 #19).
  - 결과(3-G): `RefundSendApiTest` 「P3G_10_바깥_취소가_있으면_PG_취소_0회_mismatch_행_그대로」·「P3G_10_c_eq_d_더하기_이_건이면_취소_0회_done」·「P3G_10_조회가_다른_주문번호_총액_다름_balance_없음_범위_밖이면_lookup_failed_0회」·「P3G_10_같은_금액_requested_둘_동시_실행은_done_하나_changed_409_하나」. 변이 V7·V8 Red
- **P3G-11** 같은 결제의 두 환불 동시 실행 → `sent` 하나·`busy` 하나·PG 취소 1회. A 가 `sent`(가짜 조회는 A 가 적용됨)일 때 같은 금액의 B 를 실행 → 조회·취소 0회, B 는 `requested` 그대로·`busy`.
  - 결과(3-G): `RefundSendApiTest` 「P3G_11_같은_결제_두_환불_동시_실행은_sent_하나_busy_하나_취소_1회」·「P3G_11_A_가_sent_면_같은_금액_B_는_조회_취소_0회_busy」. 변이 V9·V9a Red
- **P3G-12** (⑥) 소스 grep: `.cancel(` 를 부르는 곳이 `Refunds`·`DepositExpiry` 둘뿐이다(`commerce` 아래 — `TossGateway` 정의·`HttpClient` 의 `f.cancel` 제외 규칙은 계획이 정한다).
  - 결과(3-G): `RefundsTest` 「P3G_12_PG_취소_호출처는_Refunds_와_DepositExpiry_뿐」 — 패턴은 `(?<!refunds)\.cancel\((?!true\))`(`RefundController` 의 `refunds.cancel(` 은 주문 전체 취소라 뺀다 — 구현 Ruling R-T2-7)
- **P3G-13** 종료: 배송 뒤 전 품목 `done`·열린 환불 없음 → `refunded`. 하나라도 `requested`·`sent` 면 열림. `resolve`·0원으로 마지막 건이 닫혀도 `refunded`. 배송 전 전 품목 `done` 이면 열린 채이고 A-505 에 안내, 전체 취소(남은 = 배송비)로 닫힌다.
  - 결과(3-G): `RefundSendApiTest` 「P3G_13_배송_뒤_전_품목_done_이고_열린_환불이_없으면_refunded」·「P3G_13_하나라도_requested_sent_면_열림」, `RefundCloseApiTest` 「P3G_13_배송_전_전_품목_done_이면_열린_채_전체_취소가_배송비로_닫는다」·「P3G_13_resolve_와_0원이_마지막_건을_닫아도_refunded」. 변이 V19 Red
- **P3G-14** 소유권: 남의·없는·grant 없는 주문의 P-506·P-507 은 P-502 와 바이트까지 같은 404. 다른 주문의 `order_item_id`·`refund_id` 도 404.
  - 결과(3-G): `RefundRequestApiTest` 「P3G_14_남의_없는_grant_없는_주문의_P506_P507_은_P502_와_같은_404」·「P3G_14_다른_주문의_order_item_id_는_404」. 변이 V17 Red
- **P3G-15** 권한·재인증: `/cancel` 은 `order.cancel` 없으면 403(질의 0), `/refunds`·행 동작은 `order.refund` 없으면 403. **`order.refund` 만 가진 운영자**: `paid`·`preparing` 주문의 `/refunds` → 403·쓰기 없음, 취소된 주문의 `execute`·`resolve` → 403, `delivered` 주문의 `/refunds` → 201(I-6). 재인증 창이 닫히면 전체 취소·접수·실행·다시 확인·`resolve` 는 403 재인증, 거부는 204(`ReauthTargetsTest`).
  - 결과(3-G): `RefundRequestApiTest` 「P3G_15_관리_cancel_은_order_cancel_없으면_403」·「P3G_15_관리_refunds_는_order_refund_없으면_403」·「P3G_15_order_refund_만이면_paid_preparing_의_refunds_403_쓰기_없음_delivered_는_201」·「P3G_15_재인증_창이_닫히면_관리_cancel_refunds_403」, `RefundSendApiTest` 「P3G_15_실행_다시_확인은_order_refund_와_재인증」·「P3G_15_order_refund_만이면_취소된_주문의_execute_403」, `RefundCloseApiTest` 「P3G_15_재인증_창이_닫히면_resolve_403_거부는_204」·「P3G_15_order_refund_만이면_취소된_주문의_resolve_403」, `ReauthTargetsTest`(대상 다섯·대상 아님 `reject`). 변이 V14·V14a·V15 Red
- **P3G-16** 거부: `requested` 만(그 밖 409), 사유 빈 값 422, 선점액·`settled_quantity` 가 되돌아감(`ledgerHolds`), 손님 P-502 가 사유를 읽는다. **취소된 주문의 `requested`(attempt 2 로 돌아온 부분 환불·취소 행) 거부 → 409·선점액·수량 그대로**(I-3).
  - 결과(3-G): `RefundCloseApiTest` 「P3G_16_거부는_requested_만_사유_빈_값_422_선점과_수량이_돌아간다」·「P3G_16_취소된_주문의_requested_거부는_409_NO_REJECT_선점_수량_그대로」, `OrdersApiTest` 「P3G_16_손님이_거부_사유를_읽는다」, E2E `shop-refunds.spec` 이 손님 화면의 「거부 사유: …」를 단언. 변이 V2b·V22 Red
- **P3G-17** 가상계좌: 결제 원문에 `virtualAccount` 객체 → PG 취소 0회·`virtual_account`·행 `requested`. 조회가 `c = d + 이 건` 이면 `done`. OpenAPI·`refunds` 칸에 계좌 칸이 없다.
  - 결과(3-G): `RefundSendApiTest` 「P3G_17_가상계좌는_PG_취소_0회_virtual_account_requested」·「P3G_17_가상계좌도_조회가_c_eq_d_더하기_이_건이면_done」·「P3G_17_OpenAPI_와_refunds_에_계좌_칸이_없다」. 변이 V20 Red
- **P3G-18** (Ruling 1) 열린 환불이 있는 `delivered` 주문: P-510 409·상태 그대로, `AutoConfirm.sweep()` 이 건너뛴다. 환불이 `done`·`rejected` 면 확정된다.
  - 결과(3-G): `OrdersApiTest` 「P3G_18_열린_환불이_있는_delivered_는_P510_409_REFUND_OPEN_상태_그대로」·「P3G_18_done_rejected_면_확정」·「P3G_18_환불_접수가_주문을_쥔_동안_확정은_기다린_뒤_409」, `AutoConfirmTest` 「P3G_18_열린_환불이_있으면_sweep_이_건너뛴다」·「P3G_18_환불_접수가_주문을_쥔_동안_sweep_은_기다린_뒤_건너뛴다」 — 자동 확정은 잠금 뒤 새 문장으로 본다(계획 글자 「LOCK 에 술어」로는 경쟁 시험이 Red — 구현 Ruling R-T4-1). 변이 V18 Red
- **P3G-19** (Ruling 2) 모두 `cancelled` 인데 열린 환불이 하나 있으면 shop → cms 409, 닫히면 전환된다.
  - 결과(3-G): `SiteTypeApiTest` 「P3G_19_모두_cancelled_여도_열린_환불이_있으면_cms_409_닫히면_전환」
- **P3G-20** A-508: 승인 결제 + 가짜 조회 `PARTIAL_CANCELED`·`balance` — `c = d` 면 `match`(3-E 는 `pg_pending`), `sent` 있음·`c = d` 면 `refund_sent`, `c = d + sent` 면 `refund_unrecorded`, 그 밖 `refund_mismatch`, 전액 `CANCELED` 도 같은 규칙, `direct` 로 닫힌 건이 있어도 `match`. pending 결제의 3-E 판정은 바뀌지 않는다(기존 시험 무수정). 목록 질의 수가 1행·20행에서 같다.
  - 결과(3-G): `ReconcileApiTest` 「P3G_20_승인_결제_잔액_판정」(표 여섯)·「P3G_20_direct_로_닫힌_건이_있어도_match」·「P3G_20_목록_질의_수는_1행과_20행이_같다」·「PG_FAILED_는_approved_not_done_그대로」, 승인 결제의 부분 취소 웹훅은 `WebhookApiTest` 「PG_24_승인_결제의_부분_취소_알림은_unchanged_조회_0회」. 변이 V21·V25(A-508 쪽) Red
- **P3G-21** P-502 의 `refunds`(`done_via` 포함)·`settled_quantity`, 비회원 가림 그대로. 상품 이름·가격을 바꾼 뒤에도 P-502(영수증 화면의 출처)가 같다(FR-612).
  - 결과(3-G): `OrdersApiTest` 「P3G_21_P502_의_refunds_와_품목_id_settled_quantity」·「P3G_21_P502_에_pg_code_attempt_pg_response_가_없다」·「P3G_21_비회원_가림은_그대로」·「P3G_21_상품_이름_가격을_바꿔도_P502_가_같다」, `AdminOrdersApiTest` 「A505_refunds_에_attempt_pg_code_sent_at_recheck_until_retry_after」, `CmsOrdersModeTest` 「CMS_ORDERS_에서도_A505_refunds_가_읽힌다」(구현 Ruling R-T5-1)
- **P3G-22** 작업 로그: 관리 동작 여섯이 한 줄씩(직접 확인은 「직접 환불 확인」), 기록 실패(트리거로 강제)면 그 동작도 되돌림. P-506·P-507 은 0줄.
  - 결과(3-G): `RefundRequestApiTest` 「P3G_22_접수와_취소의_작업_로그_한_줄_손님은_0줄」, `RefundSendApiTest` 「P3G_22_실행_다시_확인_작업_로그와_기록_실패면_되돌림」, `RefundCloseApiTest` 「P3G_22_거부_결제사_확인_직접_확인_작업_로그」. E2E 도 `order.*` 작업 로그가 관리 동작 둘뿐임을 단언
- **P3G-23** 기록 실패: `done` 쓰기를 강제로 실패시키면 `pg_response` 만 남고 `sent`, 관리 응답 500 `record_failed`, 「다시 확인」이 `done`.
  - 결과(3-G): `RefundSendApiTest` 「P3G_23_done_쓰기가_실패하면_pg_response_만_남고_sent_관리_500_record_failed_다시_확인이_done」
- **P3G-24** 화면(vitest): 취소 단추는 두 상태에서만, 부분 환불 폼은 남은 수량까지만·같은 폼 두 번 제출이 같은 키, 내역은 `done_via` 넷을 다른 글자로, 영수증은 P-502 응답만 쓴다, 관리 단추는 권한·상태·`shop` 일 때만(거부는 취소 주문에서 없음, 직접 돌려줌은 가상계좌·취소 주문에서만). E2E `shop-refunds.spec`(결제 설정 꺼진 스택 — PG 왕복 없음): 손님 취소 → 「취소됨」·환불 「접수」 → 관리자 직접 돌려줌 → 손님 「직접 송금으로 환불됨」, 다른 주문의 부분 환불 요청 → 관리자 거부 → 손님이 사유를 읽음, 영수증 인쇄 화면, 320px 넘침 없음.
  - 결과(3-G): vitest 새 서른 — `OrderDetail.test` 여덟(「주문_취소는_paid_preparing_에서만_확인_대화_뒤_결과_문구_둘」·「부분_환불_폼은_남은_수량까지만_고르고_0개_품목은_싣지_않는다」·「내역은_종류_상태와_done_via_글자_금액_품목_거부_사유를_보인다」 등), `Receipt.test` 여섯, `orderStatus.test` 넷(「done_이면_done_via_다섯이_글자_넷이고_pg_와_lookup_은_같다」), `OrderPage.test` 열(「환불_행_표와_상태별_단추」·「result_열하나는_각자_문구」·「단추는_권한_PG_14_와_type_shop_일_때만」·「환불_409_뒤에는_문구를_보이고_다시_읽어_단추가_바뀐다」 등), `PaymentsPage.test`·`OplogPage.test` 하나씩. `done_via` 다섯은 글자 넷이다(`pg`·`lookup` 같음 — 계획 해석 7). 「직접 돌려줌」은 취소 주문에서만(가상계좌 표지가 A-505 에 없다 — 구현 Ruling R-T7-2, 사용자 확인 전). E2E `shop-refunds.spec` 하나(흐름 둘을 한 시험으로, 주문·승인 결제는 SQL, 「취소됨」은 화면 이름표 「취소」 — 구현 Ruling R-T8-2·R-T8-3)
- **P3G-25** 묶음 예산(6절) 안.
  - 결과(3-G): **넘음** — `shop` +10.57 kB(예산 +6)·`storefront` +8.15(+6)·`AdminGate` +0.06(0)·`index` +0.09(+0.3). 줄이기를 검토했지만 6절과 맞으면서 방문자가 받는 양을 줄이는 길이 없었다(결정 문서 「Phase 3-G 구현 결과」 묶음 크기 표 — 사용자 확인 전, 예산 숫자는 고치지 않았다)
- **P3G-26** `resolve`: ⓐ 조회 `c ≠ d` → `done`(`manual`)·PG 취소 0회·작업 로그에 사유, `c = d` → 409, 이 건 밖 `sent` → `busy`, 설정 꺼짐 → 503. ⓑ 가상계좌·취소 주문의 `requested` → `done`(`direct`), 14일 지난 `sent` → `done`, 14일 안 `sent` → 409, 살아 있는 카드 주문 → 409. `direct` 뒤 같은 결제의 다음 `send` 가 `mismatch` 가 아니다(`d` 에서 뺌). 사유 빈 값 422, `done`·`rejected` 는 409.
  - 결과(3-G): `RefundCloseApiTest` 「P3G_26_a_조회_c_ne_d_면_done_manual_취소_0회」·「P3G_26_a_c_eq_d_면_409_NO_TRACE」·「P3G_26_a_이_건_밖_sent_면_busy」·「P3G_26_a_설정_꺼짐_503」·「P3G_26_b_가상계좌와_취소_주문의_requested_는_done_direct」·「P3G_26_b_14일_지난_sent_는_done_14일_안은_409_IN_FLIGHT」·「P3G_26_b_살아_있는_카드_주문은_409_DIRECT_ONLY」·「P3G_26_direct_뒤_다음_send_가_mismatch_가_아니다」·「P3G_26_done_rejected_는_409」. 변이 V23·V24·V25 Red
- **P3G-27** 0원: 0원 상품 품목의 P-507 → 201 `amount` 0, 실행 → `done`(`zero`)·조회·취소 0회·결제 설정이 꺼져 있어도. 배송 뒤 그 품목이 마지막이면 주문 `refunded`. P-502·영수증이 「정산 완료(0원)」.
  - 결과(3-G): `RefundRequestApiTest` 「P3G_27_0원_상품_품목의_P507_은_201_금액_0」·「P3G_27_0원_요청도_수량은_정산된다」, `RefundCloseApiTest` 「P3G_27_0원_실행은_done_zero_조회_취소_0회_설정_꺼짐에도」·「P3G_27_배송_뒤_0원_품목이_마지막이면_refunded」, 글자 「정산 완료(0원)」는 `orderStatus.test`. 변이 V26 Red
- **P3G-28** 취소 + `sent` 부분 환불 S: 취소 행 금액 = 결제 금액 − (S + `done` 합), 취소 행은 `busy` 로 `requested`. S 가 `done` 이 된 뒤 취소 행 실행 → `done`, 모든 환불 합 = 결제 금액. S 가 `requested`(attempt 2)로 돌아오면 거부 409·실행 가능(`ledgerHolds`).
  - 결과(3-G): `RefundCloseApiTest` 「P3G_28_취소_더하기_sent_부분_환불은_취소_행_금액이_S_를_빼고_busy_로_requested」·「P3G_28_S_가_done_이_된_뒤_취소_행_실행은_done_합이_결제_금액」·「P3G_28_S_가_requested_로_돌아오면_거부_409_실행_가능」
- **P3G-29** `resolve` 와 진행 중 `send`: 가짜 PG 취소 호출을 붙잡은 동안 그 건의 `resolve` ⓐ(조회 `c = d`) 409, ⓑ(취소 주문, 14일 안 `sent`) 409. 놓으면 `done` 하나(2.7 #18).
  - 결과(3-G): `RefundCloseApiTest` 「P3G_29_PG_취소를_붙잡은_동안_resolve_a_와_b_는_409_놓으면_done_하나」. 변이 V24 Red
- **P3G-30** CSRF: 토큰 없는 P-506·P-507·관리 POST 여섯 → 403·상태·행 그대로(3-F P3F-10 꼴 — CSRF 필터가 처리기 앞이라 처음부터 Green, 상태 그대로까지 단언).
  - 결과(3-G): `RefundCloseApiTest` 「P3G_30_토큰_없는_P506_P507_관리_POST_여섯은_403_상태_행_그대로」 — 처음부터 Green(CSRF 필터가 처리기 앞), 상태·행 그대로까지 단언

### 8.2 변이 — 돈·멱등·잠금·권한에만

| V | 변이 | Red 여야 하는 시험 |
|---|---|---|
| V1 | 식을 `unit_price × q` | P3G-2 |
| V1a | 원문 식으로(`L` 대신 `floor(net × s / n)`) | P3G-2 거부가 낀 순서 |
| V1b | `max(0, …)` 삭제 | P3G-2 net 1·n 4 |
| V2 | `refunded_amount` CHECK 를 지운 V27 | P3G-5 ⓑ |
| V2a | 접수에서 `refunded_amount +=` 삭제 | `ledgerHolds`(P3G-2 통합·P3G-4) |
| V2b | 거부에서 `refunded_amount −=` 삭제 | `ledgerHolds`(P3G-16) |
| V2c | 22003 을 422 로 바꾸는 줄 삭제 | P3G-5 ⓒ |
| V3 | 앱 수량 검사 삭제(CHECK 만 남김) | P3G-5 ⓐ 는 422 그대로(Green 이 맞다 — 둑 확인) |
| V4 | 「다시 확인」이 attempt + 1 로 보냄 | P3G-8 |
| V5 | 명시 거절이면 냉각 전에 `requested`·새 키 | P3G-9 |
| V5a | 표 밖 4xx 를 `Declined` 로 | P3G-9 |
| V5b | Done `c' = d` 를 `done` 으로 | P3G-9 |
| V6 | 14일 기준을 `created_at` 으로 | P3G-8(`created_at` 20일 전) |
| V6a | 14일을 15일로 | P3G-8 14일 + 1분 경계 |
| V7 | 보내기 전 조회 삭제 | P3G-10 |
| V8 | 결과 쓰기에서 `d` 다시 읽기 삭제 | P3G-10 의 동시 같은 금액 둘 |
| V9 | `refunds_payment_sent_key` 삭제 + 앱 `busy` 검사 삭제 | P3G-11 |
| V9a | `busy` 검사를 선점에만(조회 `done` 길에서 뺌) | P3G-11 의 같은 금액 B |
| V10 | 부분 환불 접수에서 재고 복원 | P3G-7 |
| V11 | 취소에서 재고 복원 빼기·두 번 | P3G-6 |
| V12 | `move(→ cancelled)` 를 PG 호출 뒤로 | P3G-6 붙잡기 단언 |
| V13 | PG 호출을 트랜잭션 안으로 | P3G-6 대기 0 단언 |
| V14 | `/cancel` 권한을 `ORDER_REFUND` 로 | P3G-15 |
| V14a | PG-14 의 상태별 `order.cancel` 검사 삭제 | P3G-15 |
| V15 | 재인증 줄 삭제(실행·`resolve`) | P3G-15 |
| V16 | 키 UNIQUE 를 전역으로 | P3G-4 다른 주문 |
| V16a | 키 범위에서 `kind` 삭제 | P3G-4 P-507 키로 P-506 |
| V17 | 소유권 술어에서 grant 갈래 삭제·`user_id` 조건 삭제 | P3G-14 |
| V18 | 자동 확정의 열린 환불 술어 삭제 | P3G-18 |
| V19 | 종료 판정에서 열린 환불 무시 | P3G-13 |
| V20 | 가상계좌 판정 삭제 | P3G-17 |
| V21 | A-508 승인 갈래를 PG 상태 뒤로 | P3G-20 |
| V22 | 거부의 취소 주문 검사 삭제 | P3G-16 |
| V23 | `resolve` ⓐ 의 조회 삭제 | P3G-26 |
| V24 | `resolve` ⓑ 의 조건(가상계좌·취소 주문·14일) 삭제 | P3G-26·29 |
| V25 | `d` 에서 `direct` 제외 삭제 | P3G-26·20 |
| V26 | 0원도 PG 로 보냄 | P3G-27 |

`<` 와 `<=`(14일 비교)는 분 단위 경계 시험으로 가를 수 없는 같은 값 변이라 넣지 않는다(검토 I-5).

### 8.3 바뀌는 기존 시험(스펙 변경 — 단언 완화가 아니다)

`MigrationTest` 권한 수 33 → 35(일곱 곳)·「V23_…」 의 `order_items` 칸 목록 + `settled_quantity`·「V24_…」 의 `payments` 칸 목록 + `refunded_amount`, `SystemApiTest` 판 목록 `27`, 권한을 단언하는 `MeTest`·`RolesApiTest`·`LauncherTest`·`GuardCheckTest`(어느 줄이 바뀌는지는 계획이 연다), 프런트 `schema.d.ts`, `OpenApiFileTest`(`OrderLine` 칸 둘·`MyOrder`·`AdminOrder` 의 `refunds`), `ReauthTargetsTest` 대상 다섯·대상 아님 하나, `AdminOrdersApiTest`·`OrdersApiTest` 의 응답 칸 집합, `OrderDetail.test`·`OrderPage.test` 의 칸. A-508 의 기존 판정 시험은 pending 결제만이라 바뀌지 않는다고 본다(추정 — 계획이 `ReconcileApiTest` 를 연다).

### 8.4 미실행으로 남길 것

- **실제 토스 취소 왕복**(부분·전액·가상계좌) — CQ2 (나)·(다)와 같이 사용자 몫. 특히 ① 오류 응답을 멱등 재생하는지(영문·한국어 문서 엇갈림) ② 같은 키·다른 시크릿 키의 판정 ③ **진행 중인 취소가 `balanceAmount` 에 바로 반영되는지** ④ **진행 중인 같은 결제에 새 키로 취소를 보내면 어떤 코드가 오는지**(③·④ 는 냉각 시간과 명시 거절 표의 전제 — 검토 I-1) ⑤ 명시 거절 표 일곱의 실제 뜻 ⑥ 가상계좌 결제를 계좌 없이 취소하면 어떤 코드인지 ⑦ `cancelStatus` 의 `DONE` 밖 값.
- 냉각 시간 1시간이 충분한지(③·④ 에 달렸다).
- 5xx 거절(`FAILED_PARTIAL_REFUND` 등)이 결과 불명으로 남아 손님이 최대 14일 기다리는 경우의 실제 빈도.
- 메모리 측정 — Phase 3 끝에 한 번.

---

## 9. 구현 첫 Task 에서 실측

결과(3-G)는 Task 1 의 임시 시험(postgres:18-alpine·원시 연결 — 결과를 적은 뒤 지움)이 잰 값이다. 모두 추정대로였다.

1. 기존 행이 있는 `payments`·`order_items` 에 `ADD COLUMN … NOT NULL DEFAULT 0` + 다른 칸을 참조하는 CHECK 가 걸리는가(표 재작성 여부).
   - 결과(3-G): 행이 있는 `payments`·`order_items` 에 V27 — `relfilenode` 그대로(표 재작성 없음), 기존 행 값 0·0, CHECK 검증 통과
2. 동시 `UPDATE payments SET refunded_amount = refunded_amount + 1` 둘 — 기다린 쪽이 새 값으로 CHECK 를 다시 보고 23514 인가(P3G-5 ⓑ 의 전제).
   - 결과(3-G): 기다린 쪽이 SQLState 23514, 끝값 = `amount`(1000)
3. 부분 UNIQUE `status = 'sent'` 에 `UPDATE … SET status = 'sent'` 둘째가 23505 인가.
   - 결과(3-G): 둘째 UPDATE 23505
4. `refunds`·`refund_items` INSERT 의 FK KEY SHARE 가 다른 트랜잭션의 A-506 주문 잠금(`FOR NO KEY UPDATE`)과 교착 없이 줄 서는가.
   - 결과(3-G): 주문 `FOR NO KEY UPDATE` 를 쥔 동안 다른 트랜잭션의 `refunds`·`refund_items` INSERT 가 기다리지 않고 지남(2ms), 반대 차례(INSERT 의 KEY SHARE 를 쥔 동안 주문 상태 UPDATE)도 0ms
5. 가짜 PG 취소를 붙잡은 동안 Hikari 활성 연결이 0 인가(V13 의 전제).
   - 결과(3-G): 따로 재지 않고 시험이 매번 본다 — `RefundSendApiTest` 「P3G_6_PG_취소를_붙잡은_동안_…」 이 붙잡은 동안 `NOWAIT` 잠금이 곧바로 지나고 Hikari 활성 연결이 0(변이 V13 Red)
6. `raw_response -> 'virtualAccount'` 가 승인 원문 가림(`mask`) 뒤에도 객체로 남는가.
   - 결과(3-G): `jsonb_typeof` object — `accountNumber` 만 가려진 객체로 남는다
7. `integer` 칸에 `refunded_amount + x` 가 넘치면 SQLState 가 22003 인가(P3G-5 ⓒ 의 전제).
   - 결과(3-G): 15억 + 7억(int 리터럴·bigint 둘 다) — 22003

---

## 10. Task 나누기

계획(`docs/superpowers/plans/2026-12-15-phase3g-refunds.md`)이 정한다. 차례: 백엔드(V27·장부·금액 식 → 접수·P-506·P-507 → PG 취소 함수·A-507 실행·다시 확인·`resolve`·거부 → A-508·3-F 연동(Ruling 1~3) → P-509 칸·백엔드 전체) → 프런트(손님 → 관리) → 마감(E2E·예산·문서).

---

## 11. 이후 단계가 기대는 것

- **3-H**: `refunds` 에 `return_id`(FK)·`kind` `return` 을 더하고, 반품 환불은 `refund_items` 를 만들지 않는다(수량은 `return_items` — 원문 30:1202). 반품 정산은 **`Refunds.send` 를 지난다**(3-H 가 package-private 을 넓히거나 같은 패키지에 둔다) — 새 PG 취소 호출처를 만들지 않는다(P3G-12 가 지킨다). 종료 판정(PG-15)에 반품 수량, `payments_refund_approved_check` 를 교환차액 결제까지 넓힐지, `return_requested·return_collected → refunded` 의 주체(A-511), `refunds_cancel_amount_check` 에 `return` 을 넣을지.
- **3-I**: A-514 입고가 생기면 A-505 의 재고 안내 줄이 그 화면 링크가 된다.
- **3-J**: 대시보드 환불 합은 `refunds.status = 'done'` 의 `amount` 다(`refunded_amount` 는 선점액). `direct` 를 따로 셀지는 3-J 가 정한다.

---

## 12. 원문·개요와 달라지는 곳

| 원문·개요 | 이 스펙 | 결정 |
|---|---|---|
| P-506 입력 품목·수량(원문 19:1321-1322) | 전체 취소만 | PG-9, R-1 |
| P-506 상태 불일치 422(원문 19:1340) | 409(3-F R-10 과 같다) | PG-9 |
| P-507 은 배송 뒤(원문 14 5-1) | 배송 전도(원문 50:247) | PG-11, R-2 |
| 수량 환불액 `floor(net×(s+q)/n) − floor(net×s/n)`(원문 19:1379-1392·개요 1.4) | `max(0, floor(net×(s+q)/n) − L)`, 품목 금액 저장 | PG-7 |
| 「부분 환불은 `환불` 상태에 머문다」(원문 14:179) | 상태를 바꾸지 않고, 전 품목이면 `refunded` | PG-15 |
| 배송 전 전액이면 취소로 자동 종료(원문 `refundCloseTarget`) | 배송 전은 전체 취소로만 닫는다 | PG-15, R-3 |
| A-507 `close`(주문 종료) | 없다 — 기록과 종료가 한 트랜잭션. 대신 건 단위 `resolve` | PG-13·16·31, R-11 |
| 결과 불명·거절 모두 같은 키(원문 `executeRefund`) | 같은 키가 기본, 새 키는 명시 거절·조회 `c = d`·냉각 셋 또는 14일 | PG-5, R-4·12 |
| 14일 기준 = 접수 시각(원문 19:3533) | 그 시도의 선점 커밋(`sent_at`) | PG-4 |
| 요청 키는 P-508 이 발급, 주문과 묶음 | 화면이 폼을 열 때 UUID, 주문·종류와 묶음 | PG-3 |
| 거부가 요청 사유를 덮어씀(원문 19:3489) | `reject_reason` 따로, 취소된 주문은 거부 불가 | 4절, PG-13, R-8 |
| 「합이 0 이면 …」 규정 없음 | 0원 요청도 받고 PG 없이 정산 | PG-30, R-13 |
| `refunds.requester` 한글·`refund_items.refund_id` CASCADE(원문 30:92) | 영문 코드·RESTRICT(지우지 않는다) | 4절 |

---

## 13. 사용자 확인 전·Ruling·넘기는 질문

### 13.1 승인 전 해석 — 사용자 확인 전

| # | 해석 | 다르게 하려면 |
|---|---|---|
| **R-1** | P-506 은 전체 취소만(품목을 받지 않는다) — 원문 19 입력표와 다르다 | 품목 입력 + 배송 전 부분 취소 전이(상태표에 없다) |
| **R-2** | 손님 부분 환불 요청은 배송 전에도 받는다(원문 50 과 14 가 엇갈림) | 상태 목록 하나 |
| **R-3** | **배송 전 주문은 환불만으로 `cancelled` 가 되지 않는다** — 품목을 모두 환불해도(배송비 0 이어도) 관리자가 「전체 취소」를 눌러야 닫히고 재고가 돌아온다. 종료·재고 복원 길을 하나로 둔 대가 | 배송 전 전액 자동 종료(원문 `refundCloseTarget`) |
| **R-4** | **새 `Idempotency-Key` 는 명시 거절·조회 `c = d`·냉각 경과가 모두 맞을 때, 또는 `sent_at` 14일 뒤 `c = d` 일 때만.** 14일 예외는 「14일 동안 토스에서 진행 중인 취소는 없다」는 추정에 기댄다 — 없으면 결과 불명 건이 사람의 `resolve` 말고는 닫히지 않는다 | 14일 예외를 빼려면 `sent` 행이 막다른 길이 되지 않게, 살아 있는 주문에서 `sent_at + 14일` 이 지났고 조회 `c = d` 인 `sent` 행의 `reject` 를 연다(취소 주문은 `resolve` ⓑ). 둘 중 하나는 있어야 한다 — `reject` 는 `requested` 만 받고 ⓐ 는 `c = d` 에 409 라, 둘 다 없으면 살아 있는 카드 주문의 그 행을 닫을 길이 없다 |
| **R-5** | **가상계좌로 결제된 주문은 앱에서 환불을 보내지 않는다**(계좌번호를 받지도 저장하지도 않는다). 상점관리자에서 돌려준 뒤 「실행」을 누르면 조회로 `done`, 계좌 이체면 직접 확인. 우리 결제창은 카드만이라(3-D R-2) 드물다 | 실행 본문으로 계좌를 받아 넘기기(저장 안 함) |
| **R-6** | **비회원 grant 로 주문을 취소할 수 있다.** 주문번호 + 연락처를 아는 사람(3-F R-17 의 택배 기사·가족)이 비회원 조회로 grant 를 얻어 배송 전 주문을 취소할 수 있다 — 돈은 원래 결제 수단으로만 가지만 손님의 주문이 사라진다. 흔적은 환불 행(`requester = customer`)뿐이다 | 주문 직후 grant 만 취소 허용(grant 출처를 세션에 적기) |
| **R-7** | 5xx 와 표 밖 4xx 는 결과 불명이라 같은 키에 머물고 최대 14일 `sent` 다. 그동안 관리자가 상점관리자에서 돌려주면 「다시 확인」이 `done`, 바깥 금액이 다르면 `resolve` ⓐ | 8.4 실측 뒤 일부를 명시 거절 표로 |
| **R-8** | 거부 사유를 따로 둔다. **취소된 주문의 환불은 거부할 수 없다** — 남는 길은 재시도와 `resolve`(2.8) | 거부 + 「앱 밖 환불 확인」 문구 |
| **R-9** | 커밋 뒤 PG 결과는 상태 코드가 아니라 `result` 칸(3절). 손님 취소는 환불이 실패해도 200 | 3-D 처럼 502 |
| **R-10** | 토스 `cancelReason` 은 고정 글자 둘, 사유는 우리 DB 에만 | — |
| **R-11** | **`resolve` 는 사람의 확인이다.** ⓐ 는 PG 에 바깥 취소의 흔적(`c ≠ d`)이 있어야 하지만 그 흔적이 이 건의 것인지는 사람이 본다. ⓑ(직접 확인)는 PG 를 보지 않고 사람 말만 믿는다 — 가상계좌·취소 주문에만, 재인증·사유·작업 로그를 남기고 손님 화면에 「직접 송금」으로 보인다 | ⓑ 를 없애기 — 계좌 이체로 돌려준 취소 주문이 영원히 열려 확정·cms 전환을 막는다 |
| **R-12** | **냉각 시간 1시간(임의값)과 명시 거절 표 일곱**은 토스 동작(진행 중 취소의 잔액 반영·진행 중 재요청 코드)을 확인하지 않고 정했다(8.4 ③④⑤ 미실행 — CQ2) | 실측 뒤 값·표 조정 |
| **R-13** | 0원 환불 요청도 받는다 — PG 없이 수량만 정산하고 손님에게 「정산 완료(0원)」로 보인다. 손님 요청은 관리자 실행을 기다린다 | 0원은 접수 즉시 `done` |

### 13.2 Ruling — 3-C·3-E·3-F 와 부딪힌 곳

1. **3-F PF-15·PF-16(구매확정·자동 확정)에 조건 하나를 더한다**: 열린 환불(`requested`·`sent`)이 있으면 P-510 은 409, `AutoConfirm` 은 고르지 않는다(PG-21). 3-F 의 409 두 문구에 셋째가 붙고, 자동 확정 술어가 하나 는다. 3-F 시험은 그대로 통과해야 한다(열린 환불이 없는 주문).
2. **3-C C-21 「미완결 = 종료 상태가 아닌 주문」을 넓힌다**: 종료 상태여도 열린 환불이 있으면 미완결이다(PG-22). 코어 `SiteTypeController` 의 SQL 한 문장이 `refunds` 표를 읽는다 — 코어가 commerce 를 import 하지 않는 규칙은 그대로다(표 이름 글자뿐 — `orders` 와 같은 처지).
3. **3-E PE-18 의 차이 분류를 승인 결제에서 좁힌다**: PE-18 은 `pg_pending` 을 「우리 상태와 무관하게 … **부분 취소**」, `approved_not_done` 을 「우리 `approved` · PG … 취소됨」으로 정했다. 3-G 뒤에는 그 둘이 우리 환불의 정상 결과라, 승인 결제이고 `balance` 가 있으면 PG 상태보다 먼저 잔액으로 `match`·`refund_sent`·`refund_unrecorded`·`refund_mismatch` 를 낸다(PG-23). PG `FAILED`·`balance` 없음·pending 결제는 PE-18 그대로다.
4. **뒤집지 않은 것**: 잠금 순서(끝에 `refunds`), `OrderStatus` 표 25쌍, 3-E R-9(pending 결제의 부분 취소 접기), 3-E R-7·PE-15(`DepositExpiry` 의 취소 — 한 함수 규칙의 이름 붙인 예외. 취소 거절 표를 더해도 `DepositExpiry` 는 `Done` 이 아니면 늘 재조회라(`DepositExpiry.java:127-144`, 확인) 동작이 같다), 3-D PD-6(승인 응답 해석 — 취소 해석은 3-D 가 정하지 않았다), 3-D `accepted`(PG-28). PG-14 는 Ruling 이 아니라 원문 GAP-11 으로의 정정이다.

### 13.3 구현 계획에 넘기는 질문

1. `result` 별 관리 화면 문구 열하나와 손님 화면의 `done_via` 문구.
2. P3G-12 grep 의 정확한 패턴(`HttpClient` 의 `f.cancel(true)` 를 빼는 규칙).
3. `refunds` 를 읽는 P-502·A-505 질의를 `OrderParts` 의 함수 하나로 둘지(제안 — 3-F 계획 해석 3 꼴).
4. 냉각 시간을 코드 상수로 둘지(제안 — 설정으로 열지 않는다, YAGNI).
5. 9절 실측 일곱.

### 13.4 미룸 — 검토 Minor 다섯과 하나

1. 2.5 의 문장 차례(결제 → 품목)가 2.6 잠금 순서와 반대다 — 주문 잠금 뒤라 교착은 아니다. 구현은 2.6 차례를 따른다.
2. 배송 전 전 품목 환불 뒤 A-510 발송이 막히지 않는다 — 주문이 `confirmed` 로 가면 재고는 빠진 채다(3-I 전까지 사람이).
3. 손님이 거부될 때마다 P-507 을 다시 내면 자동 확정을 끝없이 미룬다(PG-21).
4. `refunds[].reason` 이 grant 를 가진 사람과 손님에게 그대로 보인다(관리자가 쓴 사유 포함) — 관리자 사유 칸 안내 글로만 막는다. 영수증의 「실 결제액」은 우리 `done` 만 빼고, 상점관리자에서 직접 한 취소(`mismatch` 로 남은 금액)는 빼지 않는다.
5. `refunds.order_id` 와 `payments.order_id` 의 일치를 DB 가 강제하지 않는다(앱 불변식).
6. (검토 밖) 살아 있는 카드 주문의 `sent` 건에서 조회가 끝내 실패하면(시크릿 키를 다른 상점 것으로 바꿈 등) 닫을 길이 없다 — 키를 되돌리면 풀린다.

---

## 14. 독립 검토 반영(2026-12-13, Critical 1·Important 8·Minor 7)

| # | 지적 | 처분 |
|---|---|---|
| C-1 | 금액이 접수 때의 `s` 로 굳어 거부가 끼면 합이 어긋난다 | 채택. `refund_items.amount` 저장, `max(0, floor(net×(s+q)/n) − L)`(PG-7). 손셈: 검토의 두 순서가 3333·3334·3333(합 10,000)·1·1·2·2(합 6)로 나온다. `max` 는 손셈 중 찾은 음수(net 1·n 4) 때문에 더했다. P3G-2·V1a·V1b |
| I-1 | 진행 중 취소 + 거절 → 새 키 이중 환불(추정) | 채택. 명시 거절 화이트리스트 일곱, 나머지 Unknown, 새 키는 세 조건(PG-5·5절), 거절도 `sent` 에 둔다. 냉각 1시간·토스 동작 둘은 R-12·8.4. P3G-9·V5~V5b |
| I-2 | 조회 없는 `resolve` | 채택. ⓐ 는 조회 `c ≠ d` 일 때만, `c = d` 면 409 로 `reject` 안내, 손님 화면 `done_via`(PG-25·31). P3G-26·V23 |
| I-3 | 취소 주문의 거부는 되돌릴 수 없는 미환불 | 채택. 취소 주문은 거부 409, 직접 확인 ⓑ(가상계좌·취소 주문), 빠져나가는 길 표 2.8. P3G-16·26·28·V22·V24 |
| I-4 | `refunded_amount = Σ` 를 무는 시험이 없다 | 채택. 통합 시험 끝마다 `ledgerHolds`, V2a·V2b |
| I-5 | V8·V6 의 구멍, 빠진 시험 넷 | 채택. V8 은 P3G-10 의 동시 같은 금액 둘, V6 은 `created_at` 기준·15일 둘로(`<=` 는 같은 값 변이라 뺌), 빠진 넷은 P3G-28(취소 + `sent`)·29(`resolve` 경쟁)·16(취소 주문 거부)·30(CSRF) |
| I-6 | GAP-11 이 반만 닫혔다 | 채택(정정). 배송 전·취소 주문의 `/refunds`·행 동작에 `order.cancel` 도(PG-14). P3G-15·V14a |
| I-7 | 0원 품목의 막다른 길 | 채택. 코드 확인(0원 상품 허용·공개 주문 할인 0), 0원도 받고 PG 없이 `done`(`zero`)(PG-30). P3G-27·V26 |
| I-8 | Done 인데 `c' = d` 를 `done` 으로 | 채택. `sent`·`NO_TRACE`(2.2). P3G-9·V5b |
| Minor | 키에 종류 없음 / `+ x` 넘침·`balance` 범위·`attempt` 상한 | 채택. `UNIQUE (order_id, kind, request_key)`, 22003 → 422, `0 ≤ balance ≤ total` 아니면 조회 실패, `attempt` 상한 삭제. P3G-4·5·10·V16a·V2c |
| Minor | 나머지 다섯 | 13.4 「미룸」 |

---

## 부록 A. 토스 공식 문서 대조(2026-12-13)

| 항목 | 내용 | 출처·상태 |
|---|---|---|
| 취소 | `POST /v1/payments/{paymentKey}/cancel`, `cancelReason` 필수 ≤200자, `cancelAmount` 없으면 전액, 200 은 Payment 객체(`cancels[]`) | 코어 API·영문 api-guide — 확인 |
| 환불 계좌 | `refundReceiveAccount{bank, accountNumber(숫자 ≤20), holderName(≤60)}` — 「가상계좌 결제에만 필수」 | 확인 |
| `refundableAmount` | 취소 본문 칸, DEPRECATED(멱등키 권장) | 확인 — 쓰지 않는다(PG-5) |
| `cancelRequestId` | 상점이 만드는 6~64자, 비동기(해외 간편결제)에만 쓰이고 국내 결제의 `cancels[].cancelRequestId` 는 null | 확인 |
| 금액 칸 | `totalAmount` 는 취소 뒤에도 최초 결제 금액, `balanceAmount` 는 취소·부분 취소 뒤 남은 취소 가능 금액 | 확인. 진행 중 취소의 반영 시점은 미확인(8.4 ③) |
| `cancels[]` | `cancelAmount`·`canceledAt`·`transactionKey`(≤64)·`receiptKey`·`cancelStatus`(문서는 `DONE` 만 설명) 등 | 확인. `DONE` 밖 값은 미확인 |
| 상태 | `PARTIAL_CANCELED` = 「승인된 결제가 부분 취소된 상태」 | 확인 |
| `method` | 「카드」·「가상계좌」 등 한글 여덟 | 한국어 문서 확인. 영문 예시는 `CARD` — 판에 따라 다를 수 있다(추정) |
| 멱등키 | 모든 POST, ≤300자(넘으면 400 `INVALID_IDEMPOTENCY_KEY`), 첫 요청일부터 15일, 처리 중이면 409 `IDEMPOTENT_REQUEST_PROCESSING`, 판정 기준 = 멱등키·API 키·주소·메서드(본문 아님) | 한국어 인증 문서 확인 |
| 오류 응답 재생 | 영문 api-guide 「오류여도 같은 응답」, 한국어 문서는 적지 않고 「오류면 키를 바꿔 다시 하지 말고 원인을 확인」 | 엇갈림 — 미확인(8.4) |
| 취소 오류 코드 | 400 열셋·401 하나·403 열하나·404 하나·500 일곱(5절이 일곱만 명시 거절로) | 오류 코드 문서 확인. 코드별 뜻은 대조하지 않음(R-12) |
| 웹훅 | `PAYMENT_STATUS_CHANGED` 는 카드·계좌이체·휴대폰·상품권의 상태 변화, 부분·전액 취소 때 보내는지는 그림에만(글자 없음). `CANCEL_STATUS_CHANGED` 는 해외 간편결제 전용 | 확인. 취소 때 발송 여부는 미확인 |

---

## 사용자 확인 전 — 최종 보고 항목

- **R-12·R-4** 새 멱등키 조건(명시 거절 일곱·조회 `c = d`·냉각 1시간 임의값, 또는 14일 뒤) — 토스 동작 둘(진행 중 취소의 잔액 반영·진행 중 재요청 코드)은 미확인(CQ2).
- **R-11·R-8** `resolve` ⓐ 는 PG 흔적, ⓑ 직접 확인은 사람 말만(가상계좌·취소 주문만) — 취소된 주문의 환불은 거부할 수 없다.
- **R-5** 가상계좌 결제는 앱에서 환불하지 않는다 — 계좌번호를 받지도 저장하지도 않는다.
- **R-6** 비회원 grant 로 배송 전 주문을 취소할 수 있다(3-F R-17 과 같은 뿌리).
- **R-3** 배송 전 주문은 환불만으로 닫히지 않고 「전체 취소」가 닫는다.
- **R-7** 5xx·표 밖 4xx 는 손님이 최대 14일 기다릴 수 있다.
- **R-13** 0원 환불도 받는다(PG 없이 수량만).
- **R-1·R-2** P-506 전체만, P-507 배송 전 허용(원문끼리 엇갈린 곳의 선택).
- **Ruling 1~3** 열린 환불이 있으면 구매확정·자동 확정·cms 전환을 막고, A-508 이 승인 결제를 잔액으로 판정한다.
- 그 밖의 R-9·R-10, 13.4 미룸 여섯.

## 구현 계획에 넘기는 질문

13.3 의 다섯과 9절 실측 일곱.
