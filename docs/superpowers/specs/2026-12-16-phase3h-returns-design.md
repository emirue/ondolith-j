# Phase 3-H 설계 — 반품(3-H1)과 교환·차액 결제(3-H2)의 경계

작성 2026-12-13(파일 이름의 날짜는 지시문이 정했다), 스펙 담당(역할 에이전트). **사용자 확인 전.** 브랜치 `feat/phase3h-returns`(main `1ae7c23` 위 — 3-G PR #40 머지 뒤). 원문 ondolith 는 읽기만 했다. 토스 문서는 읽지 않았다 — 3-H1 은 PG 호출을 새로 만들지 않고 3-G `Refunds.send` 를 지난다. 3-H2 의 PG 질문은 「미확인」으로 넘긴다(10절).

- **입력**: 개요 3-H 절(301~307행)·CQ20·5.2(512·513·518행), 3-G 스펙 11절·PG-7·13·15·30·31·2.8, 3-F 스펙 PF-14·16·17·R-6·10절, 원문 10 FR-617·618, 13 A-511·A-512(13:443-490), 14 5절(14:156-188), 19 P-511·P-512·P-514(19:1446-1589)·A-511·A-512(19:3713-3796), 30 `returns`·`return_items`·불변식·잠금 순서(30:1202-1287·1440-1495), 50 「반품·교환」(50:241-251), 81 W3-09·18·31·36, 85 BUG-01·GAP-32·42·43, 86 5.9·5.17. 원문 코드는 근거로만: `internal/commerce/returns.go`(`OpenReturn`·`ConfirmPickup`·`SettleReturn`·`RejectReturn`·`CompleteExchange`·`ConfirmExchangeDiff`).
- **표기**: 「확인」은 이 작업에서 파일을 직접 연 사실(`파일:줄`), 「추정」은 보지 않은 판단, 「임의값」은 근거 없이 정한 수치. **번호**: 결정 `PH-n`, 완료 기준 `P3H-n`, 승인 전 해석 `R-n`, 변이 `Vn`, 마이그레이션 「V28」.
- **문서만 썼다.** 코드·빌드·시험은 하지 않았다.

---

## 0. 나눔·범위

### 0.1 나눔 판단 — 두 PR, 이 스펙은 3-H1 을 끝까지 쓰고 3-H2 는 경계만

| 단계 | 범위 | Task 추정 | 마이그레이션 |
|---|---|---|---|
| **3-H1 반품**(이 스펙 1~9절) | P-511, P-513(P-502 흡수), A-511 반품 셋(수거 확인·거부·정산), A-512 반품 칸 셋, `order.return` | 여섯(9절) | V28 |
| **3-H2 교환·차액**(10절 — 별도 스펙) | P-512, P-514, A-511 교환(수거·완료·재발송), 재고 예약·해제, 차액 환불·결제, `exchange_shipped → delivered`, 차액 미납 14일 | 여덟 이상(추정) | V29 |

- **까닭**: 합치면 Task 가 열넷 안팎이라 8을 넘는다. 3-H2 의 P-514 는 3-D·3-E 의 결제 경로를 다시 연다 — 주문결제만 보는 곳이 열하나다: SQL `kind = 'order'` 일곱(`PaymentController` 셋·`PaymentExpiry.java:30·35`·`DepositExpiry.java:41`·`WebhookController.java:81`)과 Java `"order".equals` 넷(`PaymentLedger.java:79`·`ReconcileController.java:253·354`·`WebhookController.java:326`)(grep 확인). 그리고 원문끼리 엇갈린 돈 결정이 셋 남았다(10절 ①~③). 반품은 그 어느 것에도 기대지 않는다.
- **마이그레이션 번호**: 3-H1 V28, 3-H2 V29. 개요 표의 3-J 후보 V29 는 **V30** 이 된다(후보 번호일 뿐 — 3-J 는 시작 전이다).
- **버린 안**: ① V28 에 교환 칸까지 넣기 — 3-H2 의 차액 시점·품목 몫(GAP-43)을 정하기 전에 칸을 굳힌다. 3-D PD-17·3-F PF-13 은 「칸은 쓰는 단계가 더한다」고 정했다. ② 한 스펙에 둘 다 끝까지 쓰기 — 길이가 두 배가 되고 검토 단위가 3-D·3-E 까지 커진다.

### 0.2 3-H1 목표

- 손님은 배송완료 주문의 품목·수량을 골라 반품을 요청한다. 관리자가 **수거를 확인한 뒤에만** 환불이 나간다.
- 환불액은 서버가 스냅샷에서 셈한다(3-G PG-7 식). 수거 확인 때 A-512 의 배송비 정책을 반품 행에 옮겨 적는다 — 정책을 나중에 바꿔도 그 건의 환불액은 그대로다.
- 반품 환불도 3-G 의 한도(`payments.refunded_amount` CHECK)와 PG 취소 함수 하나(`Refunds.send`)를 지난다. 품목 하나에서 나간 돈은 그 품목의 할인후 금액을 넘지 않는다(PH-9).

### 0.3 범위

| 항목 | 만드는 것 |
|---|---|
| P-511 | `POST /api/shop/orders/{orderNo}/returns` |
| P-513 | P-502 응답의 `returns[]`(새 경로 없음) |
| A-511 | `POST /api/admin/shop/orders/{orderNo}/returns/{returnId}/collect·reject·settle`, A-505 의 「반품」 구역, A-504 상태 거르기(이미 있음 — `AdminOrdersController.java:65`) |
| A-512 | 칸 셋 + 교차 검사(자동 확정 > 반품 기간) |
| 넓히는 것(Ruling, 12.2) | 3-G 반품 환불 거부 금지·직접 확인, `cancelReason` 셋째, V27 CHECK 둘·트리거 하나, 3-F 자동 확정 하한 |
| 데이터 | `V28__returns.sql` — `returns`·`return_items`, `refunds.return_id`, `order.return` 시드 |

### 0.4 범위 밖

- **3-H2** 전부(10절). `payments.return_id`·`shipments.return_id` 도 3-H2(V29).
- 반품품 재입고(원문 50:245 「자동 재입고 하지 않는다」 — A-503·3-I 가 사람 손으로), 손님의 반품 철회(원문에 경로 없음), 반품 사유 코드(원문 50:243 — 자유 글자만), 반품 번호 `return_no`(PH-17), 실제 토스 왕복·메모리 측정.

---

## 1. 결정(번호·근거·버린 대안)

| # | 결정 | 근거 | 버린 대안 |
|---|---|---|---|
| **PH-1** | **파일.** 새: `commerce.payment.ReturnController`(처리기 넷 — P-511·collect·reject·settle. 쓰는 곳이 하나라 로직을 따로 빼지 않는다)·V28. 고침: `Refunds`(PH-11·12), `OrderParts`(`returns`), `OrdersController`·`AdminOrdersController`(칸), `PolicyController`(PH-15), `Permission`·`OperationLog.Action`(`ORDER_RETURN`). `payment` 패키지에 두는 까닭: `Refunds.send`·`Refunds.amount`·`Refunds.LOCK_PAYMENT`·`PaymentController.LOCK_ORDER` 가 package-private 이다(`Refunds.java:95·187·351`, 확인 — 3-G 11절이 예고) | 3-G PG-1 의 까닭과 같다. P3G-12(`.cancel(` 호출처 정확히 둘)가 그대로 선다 | 새 패키지 — 넷을 public 으로 연다. `Returns` + 처리기 두 파일 — 같은 함수를 부르는 곳이 하나다 |
| **PH-2** | **주문당 열린 반품 하나 — 주문 상태가 정한다.** P-511 은 `delivered` 에서만 받고 `delivered → return_requested` 로 옮긴다. 다음 요청은 주문이 `delivered` 로 돌아온 뒤다. DB 둑은 `returns_order_open_key (order_id) WHERE status IN ('requested','collected')` 하나다 | 원문 14:156·180, 19 P-511 「`배송완료`가 아닌 상태 — 거부」, 원문 `OpenReturn` 의 `CanTransition`(확인). 이 꼴이면 같은 품목의 열린 건 둘은 같은 주문의 열린 건 둘이라 이 색인이 더 넓게 막는다(개요 완료 기준 ②) | 원문 30 `return_items.is_open` + 품목 부분 UNIQUE — 같은 일을 칸 하나·종결 때 내리는 문장으로 한다. 원문 30:1263 「한 주문에 서로 다른 품목의 반품이 동시에」는 원문 상태표·코드와 어긋난다(R-4) |
| **PH-3** | **P-511 입력.** `{items: [{order_item_id, quantity}], reason}` — 품목 칸은 P-507 의 `RefundItemInput` 을 그대로 쓴다. 사유 1~500자 필수, 수량 1~(`quantity − settled_quantity`)(아니면 422 「남은 수량을 넘습니다」), 같은 id 둘 422, 이 주문 소속을 SQL 술어로(아니면 404). **받지 않는 칸**: 금액·배송비·귀책·상태·조합(실려 와도 읽지 않는다). 요청 키 없음 — 두 번째 제출은 주문 상태(`return_requested`)가 409 로 막는다. 201 `{return_id}`. 손님 동작이라 작업 로그 없음 | 원문 19:1446-1488, 3-G PG-26·3-F PF-21(손님 동작 기록 없음), 원문 50:248(배송비는 폼에서 받지 않는다) | 요청 키(3-G PG-3) — 주문 상태가 이미 한 번만 지나게 한다 |
| **PH-4** | **기간과 상태.** 주문을 잠근 뒤 본다. `confirmed` 면 409 「구매확정된 주문은 반품할 수 없습니다」, 그 밖의 `delivered` 아닌 상태면 409 「배송 완료된 주문만 반품을 요청할 수 있습니다」. `clock_timestamp() > delivered_at + order.return_days 일`이면 409 「반품 기간(배송완료 후 n일)이 지났습니다」. `delivered_at` 이 NULL 이면 받는다 | 원문 86 5.17(서버가 배송완료 시각부터 잰다), 원문 `OpenReturn`(시각 없는 주문은 받는다, 확인), 3-F R-10·3-G PG-9(상태 불일치 409). `delivered_at` NULL 은 SQL 로 만든 행뿐이다(3-F PF-16) | 원문 422·400 — 이 저장소의 상태 불일치는 409 다(R-6). NULL 거부 — 그 주문은 반품할 길이 없다 |
| **PH-5** | **반품 건의 상태 넷**: `requested → collected → settled`, `requested → rejected`. 영문 코드(CQ14). **`settled` 는 「환불 행을 만들었다」이지 「돈이 나갔다」가 아니다** — 돈의 결과는 그 환불 행의 `status`·`done_via` 다. `settled`·`rejected` 는 끝이다(트리거) | 원칙 「결과를 모르면 돈이 움직였다고 적지 않는다」. 원문 30:1227 은 주문 상태 이름(`반품접수·반품수거·환불·거부`)을 쓴다 — `환불` 은 PG 결과 전에도 「환불」로 읽힌다 | 원문 이름 그대로 |
| **PH-6** | **수거 확인 `collect`** — `requested` 만(아니면 409), 본문 `{fault: buyer\|seller}`(아니면 422). 한 트랜잭션: 주문 잠금 → 반품 비교-교환 `requested → collected` → A-512 를 읽어 `fee_policy`·`fee_amount` 를 옮겨 적는다(`seller` 면 0) → `deduct` 이고 `gross > 0` 이고 `fee ≥ gross` 면 422 「반품 배송비가 환불 금액 이상입니다 — 귀책과 반품 배송비 정책을 확인하세요」(아무것도 쓰지 않는다) → 주문 `return_requested → return_collected` → `recordInTx`. `gross` 는 PH-8 과 같은 식이다. 권한 `order.return`, 재인증 없음. 화면은 고른 귀책과 뺄 배송비(A-505 의 `return_fee` — A-512 의 지금 값, `seller` 면 0)를 확인 대화에 보인 뒤 보낸다(검토 I-3). 귀책을 잘못 고르면 앱에서 고칠 수 없다(12.3) | 원문 50:248(수거 시점 스냅샷·폼에서 받지 않음·창고 담당이라 재인증 없음), 원문 `ConfirmPickup`(배송비 ≥ 몫이면 수거 전에 막는다 — 수거 뒤에는 정산 말고 나갈 길이 없다, 확인), 원문 13:457-458·489(판매자 귀책 0원) | 정산 때 A-512 를 읽기 — 개요 완료 기준 ④ 가 깨진다 |
| **PH-7** | **거부 `reject`** — `requested` 만, 사유 1~500자. `collected` 는 409 「수거한 반품은 거부할 수 없습니다」. 반품 `→ rejected`·`reject_reason`, 주문 `return_requested → delivered`(`delivered_at` 그대로 — PH-14), `recordInTx`. 권한 `order.return`, 재인증 없음 | 원문 `RejectReturn`(수거한 반품은 거부하지 않는다, 확인), 원문 19:3757(조회·승인·거부·수거 확인은 `order.return` 만) | — |
| **PH-8** | **정산 `settle`(A-511 환불 확정)** — `collected` 만(`requested` 는 409 「수거 확인 후에 환불할 수 있습니다」 — 개요 ①). `@AdminPermission(ORDER_RETURN)` + 처리기 첫머리 `Actor.covers(ORDER_REFUND)`(없으면 403 「환불 확정 권한이 없습니다」, 아무것도 쓰지 않는다) + 재인증. 차례는 2.4. 품목마다 `aᵢ = Refunds.amount(net, n, s, q, L)`(3-G PG-7 그대로), `gross = Σaᵢ`, `amount = gross − (fee_policy = deduct 이고 gross > 0 이면 fee_amount)`. 환불 행 `kind = return`·`return_id`·`requester = admin`·`request_key` = 반품 id(v4 — 3-G 꼴 CHECK 를 지난다)·`reason = ''`. **0원도 행을 만든다** — `send` 의 `zero` 로 곧바로 `done` 이 되어 PH-10 의 종료 판정을 지난다. 커밋 뒤 `Refunds.send(…, "requested")`. 200 `{return_id, status, refund: {id, status, amount, result}}` | 원문 `SettleReturn`(같은 한도 선점, 확인), 원문 19:3753-3759(환불 확정은 `order.return` + `order.refund`), 개요 3.1 재인증 행(353행 — A-511 환불 확정), 3-G PG-12(관리 접수는 곧바로 실행), PG-30(0원) | 원문처럼 0원이면 환불 행 없음 — 그러면 종료 판정이 돌 사건이 없어 다 반품한 주문이 `delivered` 에 남는다 |
| **PH-9** | **반품 환불도 `refund_items` 를 만든다** — 품목마다 `aᵢ`(배송비를 빼기 전 몫). **원문 30:1202 「만들지 않는다」와 3-G 11절의 예고를 뒤집는다.** 배송비는 장부(`refund_items`)에 넣지 않고 환불액에서만 뺀다 — 그 단위는 다 정산됐다. 앱 불변식: `kind = return` 이면 `refunds.amount = Σ refund_items.amount − (deduct 면 fee_amount)` | 3-G 의 `L` 은 `refund_items` 만 센다(`Refunds.java:92`, 확인). 만들지 않으면 과다 환불: net 10,000·n 2 에서 1개 반품 5,000(`settled` 1, `L` 0) → 주문이 `delivered` 로 돌아와 남은 1개 P-507 = `floor(10000×2/2) − 0` = 10,000, 품목 하나에서 15,000. 다른 품목·배송비 몫이 있으면 결제액 CHECK 도 막지 못한다. 원문이 피한 `settled_quantity` 이중 계상은 여기서 생기지 않는다 — 정산이 한 번 더하고, 3-G 불변식 `settled = Σ 살아 있는 refund_items.quantity` 가 그대로 선다 | `return_items` 에 금액 칸 + `L` 질의에 둘째 합 — 같은 돈을 두 표에서 센다 |
| **PH-10** | **주문을 `refunded` 로 옮기는 곳은 하나 — 3-G PG-15.** 정산은 늘 `return_collected → delivered` 로 옮긴다. `refunded` 는 `done` 을 적는 트랜잭션의 종료 판정(배송 뒤·열린 환불 없음·전 품목 정산)만 만든다. 상태표의 `return_collected → refunded` 는 쓰지 않는다(표는 고치지 않는다). 주문 배송비는 반품 정산에 들지 않는다(원문 50:239·3-G PG-15) | 원칙 「결과를 모르면 …」 — 원문은 정산 때 `환불` 로 옮겨 PG 결과 전에 주문이 「환불」이다. GAP-42(정산과 부분 환불의 경쟁으로 주문이 `delivered` 에 남음)는 모든 쓰기가 주문 행을 먼저 잡고 종료 판정이 그 잠금 뒤라 생기지 않는다 | 원문처럼 전 품목이면 정산 때 `refunded` — 종료 상태에 열린 환불이 남고, 종료 길이 둘이 된다(R-3) |
| **PH-11** | **반품 환불은 거부할 수 없다**(3-G PG-13 을 넓힘). `kind = return` 의 `reject` 는 409 「반품 환불은 거부할 수 없습니다 — 물건을 받았습니다. 다시 실행하거나, PG 밖에서 돌려줬으면 「직접 돌려줌」으로 닫으세요」. PG-31 ⓑ(직접 확인)의 조건 「가상계좌·취소 주문」에 「`kind = return`」을 더한다(`Refunds.java:475`). 빠져나가는 길은 2.6. **반품이 열린 동안(주문 `return_requested`·`return_collected`) 3-G 의 거부는 어느 환불이든 409** 「반품을 처리하는 동안에는 환불을 거부할 수 없습니다 — 반품을 정산·거부한 뒤 다시 하세요」 — 실행·다시 확인·`resolve` 는 `s`·`L` 을 바꾸지 않아 그대로 둔다 | 물건은 이미 우리에게 있다 — 거부하면 돈도 물건도 없는 손님이 생긴다. 3-G 의 거부는 `refund_items` 로 `settled` 를 되돌리는데, 반품 건은 `settled` 로 끝나 다시 정산할 길이 없다. 반품 중 거부 409 의 까닭: 3-G 거부는 주문 `cancelled` 만 본다(`Refunds.java:439`, 확인). 반품 전에 들어온 P-507 `requested` 를 수거 확인 뒤 거부하면 `s`·`L` 이 바뀌어 floor 로 품목마다 `gross` 가 1원 줄 수 있다 — 손셈: 품목 둘 net 10,000·n 3, 각 1개 P-507 `requested` 뒤 남은 2개씩 반품, 수거 때 gross 13,334·배송비 13,333 통과, P-507 거부 뒤 정산 gross 13,332 → 금액 −1. 반품은 `collected` 에서 거부도 정산도 못 하는 막다른 길이 된다 | 거부 허용 — 위 막다른 길(R-1) |
| **PH-12** | 토스 `cancelReason` 셋째 고정 글자 「반품 환불」(`Refunds.java:404` 의 두 갈래에 하나) | 3-G PG-20 | — |
| **PH-13** | **재고는 건드리지 않는다.** 수거 확인·정산 모두. A-505 의 3-G 안내 줄 「환불된 수량의 재고는 자동으로 돌아가지 않습니다」가 반품에도 맞다 | 원문 50:245(파손품이 재고가 된다) | — |
| **PH-14** | **`delivered_at` 은 반품 길(거부·부분 정산)에서 그대로다.** 돌아온 주문은 열린 환불이 없으면 자동 확정이 곧바로 고를 수 있다 — 그때는 반품 기간이 이미 지났다(자동 확정 > 반품 기간, PH-15) **정정(3-H1 최종 검토 I-1)**: 반품이 거부·정산됐거나 반품 환불이 `done` 이 된 지 1일 안의 주문은 자동 확정이 건너뛴다(`AutoConfirm` — `delivered_at` 은 그대로라 반품 기간은 늘지 않는다) | 3-F PF-14 「다시 적으면 손님이 기한을 늘린다」, 3-F 10절이 3-H 에 넘김 | 돌아올 때 다시 적기 — 거부될 때마다 반품 기간이 다시 열린다 |
| **PH-15** | **A-512 칸 셋**: `order.return_days`(정수 1~89, 기본 7 — 자동 확정 상한 90 과 교차 검사가 89 위를 막는다, 검토 M-2), `order.return_fee_policy`(`deduct`\|`separate`, 기본 `deduct`), `order.return_fee_amount`(정수 0~`Money.MAX_AMOUNT`, 기본 0). `PolicyInput` 칸은 빠지면 그대로(PF-17 꼴). **교차 검사**: 저장될 값끼리(보낸 칸 + 저장된 칸) `auto_confirm_days > return_days`, 아니면 422 「구매확정 기간은 반품 기간보다 길어야 합니다」 — 오류 칸은 보낸 칸 가운데 고칠 수 있는 쪽(`order_auto_confirm_days` 를 보냈으면 그 칸, 아니면 `order_return_days` — 검토 M-2). **자동 확정 하한 `MIN_DAYS` 8 → 1, 행이 없을 때의 기본값은 8 그대로**(상수 `DEFAULT_DAYS` 로 하한과 가른다 — 검토 I-1). GET 과 `autoConfirmDays(jdbc)` 는 범위만 본다(교차 검사 없는 읽기 — 검토 M-3). `AutoConfirm` 회차만 `days ≤ returnDays(jdbc)` 면 회차를 건너뛰고 WARN(PF-16 의 「깨진 설정」과 같다). 읽기 `returnDays`·`returnFee` 는 깨진 값이면 던진다(`shipping` 꼴 — P-511·수거 확인은 500). 저장 기록은 3-C 꼴(바뀐 키만 `settings.update`) | 원문 19:3804-3807·13:466-467, 3-F PF-17 「하한 8 은 교차 검사의 대역 — 교차 검사는 3-H」(`PolicyController.java:46-47`, 확인) | 하한 8 그대로 — 반품 기간이 짧은 상점도 자동 확정을 8일 아래로 못 둔다(원문보다 좁다) |
| **PH-16** | **권한·로그.** V28 이 `order.return`(「반품을 수거 확인·거부·정산한다」)을 operator 에 심는다. `Permission.ORDER_RETURN`(쇼핑몰 전용 표지), `OperationLog.Action.ORDER_RETURN`. 셋 다 같은 트랜잭션에서 `recordInTx`: 「수거 확인 buyer · deduct 3000」·「거부」·「정산 3667 (배송비 3000 차감) → 환불 #1a2b3c4d」, 대상 주문번호 + 반품 id 앞 8자. 정산 뒤 `send` 의 기록은 3-G 그대로(`order.refund` 「실행 #1」) | CQ13 (가)·CQ15 (가), 원문 13:452(전 작업이 작업 로그 대상) | — |
| **PH-17** | **P-513·A-511 흡수, 반품 번호 없음.** P-502 응답에 `returns[]`(`id, status, reason, reject_reason, fault, fee_policy, fee_amount, refund_amount, refund_id, created_at, items[{product_name, option_label, quantity}]`), A-505 는 같은 칸 + 주문에 `return_fee {policy, amount}`(A-512 의 지금 값 — 수거 확인 대화용, PH-6). **`refund_amount` 는 `collected` 일 때만** 정산과 같은 함수로 셈한 값이고(수거 뒤 장부가 얼어 정산까지 변하지 않는다 — PH-11) 그 밖은 null 이다. 정산 확인 대화·재인증 대화에 보인다(검토 I-2). 화면은 반품 id 앞 8자로 부른다(3-G 환불과 같다). 3-F PF-8 의 비회원 가림이 그대로 든다 | 3-F PF-7(P-505)·3-G PG-25(P-508·509) 흡수 선례. 원문 `return_no` 의 쓰임은 사람이 부르는 번호와 3-H2 의 결제 `orderId` 후보다(10절 ⑤) | 경로 둘 — 같은 술어·행을 다시 읽는 처리기만 는다. `return_no` 생성기 — 3-H2 가 필요하면 그때 |

---

## 2. 동작

처리기는 `TransactionTemplate`(3-G 꼴), 시각은 DB 시계, PG 호출은 트랜잭션 밖(`send` 만).

### 2.1 상태 전이

```
주문:  delivered ──P-511──▶ return_requested ──collect──▶ return_collected ──settle──▶ delivered
                            return_requested ──reject──▶ delivered
       delivered ──(3-G PG-15: done 기록 · 열린 환불 없음 · 전 품목 정산)──▶ refunded
반품:  requested ──collect──▶ collected ──settle──▶ settled          requested ──reject──▶ rejected
```

`OrderStatus` 표 25쌍은 고치지 않는다. 3-H1 이 쓰는 짝은 넷(`delivered → return_requested`, `return_requested → return_collected·delivered`, `return_collected → delivered`)이고 모두 `move` 를 지난다. A-506 은 이 짝에 여전히 422 다(3-F PF-9).

### 2.2 P-511

① 주문 잠금(`PaymentController.LOCK_ORDER` — 소유권 술어·grant, 없으면 404) ② 상태·기간(PH-4) ③ 품목을 이 주문 소속으로 id 순 `FOR NO KEY UPDATE` ④ 남은 수량 검사 ⑤ `returns`·`return_items` INSERT(23505 → 409 「이미 처리 중인 반품이 있습니다」) ⑥ `move(delivered → return_requested)` ⑦ 커밋.

### 2.3 수거 확인·거부

2.2 ①(관리는 `Refunds.LOCK_ADMIN`) → 반품을 이 주문 소속 술어로 찾는다(다른 주문의 반품 id 는 404) → PH-6·PH-7 차례.

### 2.4 정산

① 주문 잠금 ② 반품 비교-교환 `collected → settled`(0행이면 409 「반품 상태가 이미 바뀌었습니다」) ③ 반품 품목의 `order_items` id 순 `FOR NO KEY UPDATE` ④ 품목마다 `L` 을 읽고 `aᵢ` ⑤ `settled_quantity += q`(CHECK) ⑥ `gross > 0` 인데 `amount ≤ 0` 이면 `IllegalStateException` — 트랜잭션이 되돌아 반품은 `collected` 그대로(500. 수거 확인이 막았고, 수거 확인 뒤 장부가 얼어 있다 — P-507·다른 반품은 주문 상태가, 3-G 거부는 PH-11 이 막는다. 검토 M-4) ⑦ `LOCK_PAYMENT` 가 없으면 422 「환불할 결제가 없습니다」 ⑧ `refunded_amount += amount`(23514·22003 → 422 「환불 가능 금액을 넘었습니다」) ⑨ `refunds`·`refund_items` INSERT ⑩ `move(return_collected → delivered)` ⑪ `recordInTx(ORDER_RETURN, 주문번호, 「정산 <amount> (배송비 <fee> 차감) → 환불 #<환불 id 앞 8자> · <반품 id 앞 8자>」)` — `separate` 면 「(배송비 <fee> 별도)」, 0 이면 괄호 없음(검토 M-5) ⑫ 커밋 ⑬ `send` — 결과는 `refund.result`(3-G 3절과 같은 값). `busy`·`disabled`·`virtual_account` 면 환불 행은 `requested` 로 남아 A-505 의 3-G 단추로 다룬다.

### 2.5 잠금 순서

`orders → returns → products(KEY SHARE, id 순) → product_variants(id 순) → order_items(id 순) → payments → refunds`. `returns` 는 주문 바로 뒤다(원문 14:185 「주문 → 반품 → 품목 → 결제」). 반품의 모든 쓰기가 주문 행을 먼저 잡으므로 같은 주문의 반품·환불·확정·자동 확정·전이가 한 줄에 선다. 3-H1 은 상품·조합을 잡지 않는다. 기존 경로는 `returns` 를 잡지 않는다.

### 2.6 반품 환불의 빠져나가는 길(3-G 2.8 에 행을 더함)

거부가 막힌 행이라 「취소된 주문」 행과 같다: `requested` 0원 → 실행 `zero` / 카드·설정 켜짐 → 실행·조회 `done`·바깥 흔적 `resolve` ⓐ·PG 밖 송금 `resolve` ⓑ / 설정 꺼짐 → ⓑ / 가상계좌 → 상점관리자 환불 뒤 실행 또는 ⓑ / `sent` → 다시 확인, 14일 뒤 ⓑ.

### 2.7 경쟁·위조

| # | 상황 | 결과 |
|---|---|---|
| 1 | 같은 주문에 P-511 둘(다른 품목) | 주문 잠금 뒤 하나 201, 다른 쪽 409. 앱 검사를 지우면 `returns_order_open_key` 23505 → 409 |
| 2 | P-511 과 P-510 확정·자동 확정 | 주문 행에서 줄. 확정이 먼저면 P-511 409, P-511 이 먼저면 P-510 409·자동 확정 `LOCK` 0행(술어 `status = 'delivered'` 를 다시 본다 — 3-F PF-16) |
| 3 | P-511 과 P-507 같은 품목 | 줄. P-507 이 먼저면 남은 수량이 줄어 P-511 은 그만큼만, P-511 이 먼저면 P-507 409(3-G `REQUESTABLE` 밖) |
| 4 | 같은 반품에 collect 둘·collect 와 reject | 비교-교환으로 하나, 다른 쪽 409 |
| 5 | 같은 반품에 settle 둘 | 하나. 다른 쪽 409. 앱 검사를 지우면 `refunds_return_key` 23505 |
| 6 | 수거 확인 뒤 A-512 변경 | 정산은 반품 행의 스냅샷만 읽는다 — 환불액 같음 |
| 7 | 정산 뒤 `send` 와 같은 결제의 다른 `sent` | `busy` — 반품 환불은 `requested`, 나중에 실행 |
| 8 | 정산으로 `delivered` 에 돌아온 뒤 환불 `done` 전 새 P-511 | 받는다(남은 품목). 그 뒤 `done` 은 주문이 `return_requested` 라 닫지 않고, 새 반품이 정산·거부된 뒤의 `done` 이나 자동 확정이 닫는다 |
| 9 | 반품 환불에 거부 | 409(PH-11) |
| 9a | 반품이 열린 동안 반품 전의 P-507 `requested` 를 거부 | 409(PH-11) — 반품이 끝난 뒤 거부하거나 지금 실행한다 |
| 10 | `order.return` 만 가진 관리자의 settle / `order.refund` 만 가진 관리자의 collect | 403, 아무것도 쓰지 않는다 |
| 11 | 남의 주문·다른 주문의 품목·반품 id | 404 한 몸 |
| 12 | 본문의 `amount`·`fee_amount`·`status`·`variant_id` | 읽지 않는다 |

---

## 3. API

| 경로 | 권한 | 본문 | 응답 |
|---|---|---|---|
| `POST /api/shop/orders/{orderNo}/returns`(P-511) | `@PublicApi` + 소유권 술어 | `{items: [{order_item_id, quantity}], reason}` | 201 `{return_id}`, 404, 409, 422 |
| `POST /api/admin/shop/orders/{orderNo}/returns/{returnId}/collect` | `ORDER_RETURN` | `{fault}` | 200 `{return_id, status, fee_policy, fee_amount}`, 404, 409, 422 |
| `POST …/returns/{returnId}/reject` | `ORDER_RETURN` | `{reason}` | 204, 404, 409, 422 |
| `POST …/returns/{returnId}/settle` | `ORDER_RETURN` + `ORDER_REFUND` + 재인증 | 없음 | 200 `{return_id, status, refund: {id, status, amount, result}}`, 403, 404, 409, 422 |
| `GET /api/shop/orders/{orderNo}`(P-502) | 그대로 | — | + `returns[]`(PH-17). `refunds[].kind` 에 `return` |
| `GET /api/admin/shop/orders/{orderNo}`(A-505) | 그대로 | — | + `returns[]`·`return_fee`(PH-17) |
| `GET·POST /api/admin/shop/policy`(A-512) | 그대로 | + `order_return_days, order_return_fee_policy, order_return_fee_amount` | 칸 여섯 |

반품 환불의 실행·다시 확인·결제사 확인·직접 돌려줌은 3-G 의 `…/refunds/{refundId}/…` 그대로다.

---

## 4. 데이터 — `V28__returns.sql`

```sql
-- Phase 3-H1: 반품(원문 30 returns·return_items, refunds.return_id). 교환 칸·payments·shipments 의 return_id 는 3-H2(V29)
CREATE TABLE returns (
    id            uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id      uuid        NOT NULL CONSTRAINT returns_order_fkey REFERENCES orders(id) ON DELETE RESTRICT,
    -- 값은 둘 다 지금 둔다(V24 payments.kind 선례). 교환 상태·칸·짝 CHECK 는 3-H2
    kind          text        NOT NULL DEFAULT 'return' CONSTRAINT returns_kind_check CHECK (kind IN ('return', 'exchange')),
    -- settled = 환불 행을 만들었다. 돈의 결과는 그 환불 행이다(PH-5)
    status        text        NOT NULL DEFAULT 'requested'
                              CONSTRAINT returns_status_check CHECK (status IN ('requested', 'collected', 'settled', 'rejected')),
    reason        text        NOT NULL CONSTRAINT returns_reason_check CHECK (length(reason) BETWEEN 1 AND 500),
    reject_reason text        CONSTRAINT returns_reject_reason_check CHECK (length(reject_reason) BETWEEN 1 AND 500),
    -- 수거 확인이 정하고 A-512 를 옮겨 적는다. 정산은 이 셋만 읽는다(PH-6)
    fault         text        CONSTRAINT returns_fault_check CHECK (fault IN ('buyer', 'seller')),
    fee_policy    text        CONSTRAINT returns_fee_policy_check CHECK (fee_policy IN ('deduct', 'separate')),
    fee_amount    integer     CONSTRAINT returns_fee_amount_check CHECK (fee_amount BETWEEN 0 AND 2000000000),
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT returns_snapshot_check CHECK ((status IN ('collected', 'settled'))
        = (fault IS NOT NULL AND fee_policy IS NOT NULL AND fee_amount IS NOT NULL)),
    CONSTRAINT returns_seller_fee_check CHECK (fault IS DISTINCT FROM 'seller' OR fee_amount = 0),
    CONSTRAINT returns_rejected_check CHECK ((status = 'rejected') = (reject_reason IS NOT NULL))
);
-- 주문당 열린 반품 하나(PH-2). 주문 잠금이 먼저 막고 이것은 둑이다
CREATE UNIQUE INDEX returns_order_open_key ON returns (order_id) WHERE status IN ('requested', 'collected');
CREATE INDEX returns_order_idx ON returns (order_id);

CREATE TABLE return_items (
    return_id     uuid    NOT NULL CONSTRAINT return_items_return_fkey REFERENCES returns(id) ON DELETE RESTRICT,
    order_item_id uuid    NOT NULL CONSTRAINT return_items_item_fkey REFERENCES order_items(id) ON DELETE RESTRICT,
    quantity      integer NOT NULL CONSTRAINT return_items_quantity_check CHECK (quantity BETWEEN 1 AND 999),
    PRIMARY KEY (return_id, order_item_id)
);

-- 반품 환불(PH-8·9). 0원은 cancel 만 막는다 — 반품 0원은 zero 로 닫혀 종료 판정을 지난다
ALTER TABLE refunds ADD COLUMN return_id uuid CONSTRAINT refunds_return_fkey REFERENCES returns(id) ON DELETE RESTRICT;
ALTER TABLE refunds DROP CONSTRAINT refunds_kind_check;
ALTER TABLE refunds ADD CONSTRAINT refunds_kind_check CHECK (kind IN ('cancel', 'partial', 'return'));
ALTER TABLE refunds DROP CONSTRAINT refunds_cancel_amount_check;
ALTER TABLE refunds ADD CONSTRAINT refunds_cancel_amount_check CHECK (amount > 0 OR kind <> 'cancel');
ALTER TABLE refunds ADD CONSTRAINT refunds_return_pair_check CHECK ((kind = 'return') = (return_id IS NOT NULL));
-- 반품 하나에 환불 하나. 정산의 비교-교환이 먼저 막는다
CREATE UNIQUE INDEX refunds_return_key ON refunds (return_id) WHERE return_id IS NOT NULL;
DROP TRIGGER refunds_no_update_cols ON refunds;
CREATE TRIGGER refunds_no_update_cols
    BEFORE UPDATE OF id, order_id, payment_id, kind, requester, amount, reason, request_key, created_at, return_id ON refunds
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();

-- 지우지 않는다. 끝난 건은 그대로, 스냅샷은 수거 확인에서 한 번만 적는다. 함수는 V23 의 것이다. TRUNCATE 는 막지 않는다(시험 정리)
CREATE TRIGGER returns_no_delete BEFORE DELETE ON returns FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER returns_no_update_cols BEFORE UPDATE OF id, order_id, kind, reason, created_at ON returns
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER returns_snapshot BEFORE UPDATE OF fault, fee_policy, fee_amount ON returns
    FOR EACH ROW WHEN (OLD.status <> 'requested') EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER returns_final BEFORE UPDATE ON returns
    FOR EACH ROW WHEN (OLD.status IN ('settled', 'rejected')) EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER return_items_no_change BEFORE UPDATE OR DELETE ON return_items
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();

-- 원문 D15 2.5: operator 전역. CQ15 (가)
INSERT INTO permissions (key, description) VALUES ('order.return', '반품을 수거 확인·거부·정산한다');
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p WHERE r.key = 'operator' AND p.key = 'order.return';
```

**애플리케이션 불변식**(3-G 4절에 더함 — `ledgerHolds` 가 단언): `kind = return` 이면 `refunds.amount = Σ refund_items.amount − (fee_policy = 'deduct' 이고 Σ > 0 이면 fee_amount)`, `return_items` 와 그 반품 환불의 `refund_items` 는 품목·수량이 같다. 3-G 의 `settled_quantity = Σ 살아 있는 refund_items.quantity` 는 그대로다.

---

## 5. 화면

- **쇼핑몰** `OrderDetail`: 「반품 요청」(`delivered` 일 때 — 기간은 서버가 409 로 알린다), 품목마다 0~남은 수량·사유 칸(필수), `ConfirmButton` 「반품을 요청할까요? 수거를 확인한 뒤 환불합니다」. 「반품 내역」(P-513): 상태 「접수」·「수거 확인」·「환불로 넘김」·「거부」, 품목, 거부 사유, `deduct` 면 「반품 배송비 n원을 빼고 환불합니다」, `separate` 면 「반품 배송비 n원은 따로 받습니다」, 같은 `refund_id` 의 환불 상태(3-G 문구). 3-G 「취소·환불 내역」의 종류 이름에 「반품 환불」.
- **관리** `OrderPage` 「반품」 구역: 행(상태·품목·사유·귀책·배송비 스냅샷·`collected` 면 환불 예정액) + 단추 「수거 확인」(귀책 구매자/판매자 고르기 → 확인 대화 「귀책: 구매자 — 반품 배송비 3,000원을 환불에서 뺍니다」, 판매자면 「배송비 없음」, `separate` 면 「따로 받습니다」)·「거부」(사유)·「환불 확정」(확인·재인증 대화에 `refund_amount`). 단추는 `/api/me` 의 `order.return`(확정은 `order.refund` 도)과 `site.type === "shop"` 일 때만. 3-G 환불 행 표에서 `kind = return` 은 「거부」를 숨기고 「직접 돌려줌」을 보인다. **주문이 `return_requested`·`return_collected` 면 모든 환불 행의 「거부」를 숨긴다**(PH-11, 검토 I-4).
- **관리** `PolicyPage`: 칸 셋(반품 기간·배송비 방식·금액), 교차 검사 422 는 서버가 고른 칸 아래(PH-15).
- 상태 이름은 `shared/lib/orderStatus.ts` 에 이미 있다(반품접수·반품수거). **예산(추정)**: storefront +3 kB, shop +3 kB.

---

## 6. 보안 점검 — 원문 86·15·19 에서 이 단계에 닿는 행

| 항목 | 이 스펙 |
|---|---|
| 19 A-511 「수거 확인 전 환불」 | PH-8, P3H-6 |
| 86 5.17 기간을 서버가 배송완료 시각부터 | PH-4, P3H-2 |
| FR-607 금액·배송비를 받지 않는다 | PH-3·6, P3H-4 |
| 15 SC-6 소유권 술어·같은 404 | 2.2 ①·2.3, P3H-2·13 |
| 15 5.3-1 돈이 나가면 재인증 · 권한 분리(`order.return`/`order.refund`) | PH-8, P3H-9 |
| 86 5.12 PG 취소는 한 함수 | PH-1, P3H-14 |
| 30 「돈 기록은 지우지 않는다」·스냅샷 | 4절 트리거 다섯, P3H-1 |
| CSRF | P3H-15 |

---

## 7. 시험 계획

### 7.1 완료 기준

개요 3-H 완료 기준 중 ①=P3H-6, ②=P3H-3, ④=P3H-5 다. ③·⑤·⑥ 은 3-H2. 경쟁 시험은 원시 연결이 주문 행을 쥐고 `awaitLockWaiters(n)`(3-F·3-G 꼴), PG 는 가짜 공장. **돈을 쓰는 통합 시험은 끝마다 `ledgerHolds`(4절 불변식 포함).**

- **P3H-1** (`MigrationTest` 「V28_…」) 판 목록 끝 `28`(`SystemApiTest` 도). 23514: `kind`·`status`·`fault`·`fee_policy` 셋째 값, 사유 0자·501자, `collected` 인데 스냅샷 없음, `requested` 인데 스냅샷 있음, `seller` 인데 배송비 > 0, `rejected` 인데 사유 없음, `return_items.quantity` 0, `refunds` 의 `kind = return` 인데 `return_id` 없음·`partial` 인데 있음, `cancel` 0원. 지나는 것: `return` 0원·`partial` 0원. 23505: 같은 주문의 열린 반품 둘(`settled`·`rejected` 둘은 지난다), 같은 반품의 환불 둘. P0001: 반품·품목 DELETE, 고정 칸 SET, `collected` 뒤 스냅샷 SET, `settled`·`rejected` UPDATE, `return_items` UPDATE, `refunds.return_id` SET. `order.return` 은 operator 에만.
  - 결과(3-H1): `MigrationTest` 「V28_반품_표_CHECK_트리거_권한」, 판 목록은 `SystemApiTest` 도 `28`. 바뀐 기존: `MigrationTest` 권한 수 35 → 36·「V27_…」 의 `refunds` 칸 목록과 `cancel` 0원 단언(7.3)
- **P3H-2** P-511: `delivered` 만(`confirmed` 은 문구가 다른 409, 그 밖 409). 기간: 설정 없음 → `delivered_at = now() − 7일 + 1분` 201, `− 7일 − 1분` 409. 설정 3 → 4일 전 409. `delivered_at` NULL → 201. 수량 = 남은 수량 201, + 1 은 422(P-507 로 1개 정산한 품목 포함), 다른 주문의 품목 id 404, 사유 없음 422. 주문 → `return_requested`, `delivered_at` 그대로. 남의 주문 404, 비회원 grant 201. 본문에 `amount`·`fee_amount`·`status` 를 실어도 행이 같다.
  - 결과(3-H1): `ReturnRequestApiTest` 「P3H_2_배송완료만_받고_구매확정은_다른_409」·「P3H_2_기간은_DB_시계_7일_앞뒤_1분_설정_3_이면_4일_전_409」·「P3H_2_delivered_at_NULL_은_받는다」·「P3H_2_남은_수량까지_받고_넘으면_422」·「P3H_2_사유_없음_501자_빈_품목_같은_id_둘은_422」·「P3H_2_다른_주문_품목과_남의_주문은_404_한_몸_비회원_grant_는_201」·「P3H_2_201_이면_주문은_return_requested_delivered_at_그대로_본문의_금액_칸은_읽지_않는다」. 변이 V11(비교 지움·`days + 1` — 계획 해석 9) Red
- **P3H-3** (②) 같은 주문에 P-511 둘(다른 품목) — 원시 연결이 주문을 쥔 동안 둘이 기다림 → 하나 201·하나 409. SQL 로 열린 반품 둘째 INSERT → 23505.
  - 결과(3-H1): `ReturnRequestApiTest` 「P3H_3_같은_주문의_P511_둘은_하나만_201」, SQL 23505 는 `MigrationTest` 「V28_…」. 변이 V3 Red(`move` false → 500)
- **P3H-4** 수거 확인: `buyer` + 설정 `deduct 3000` → 스냅샷 `deduct 3000`, `seller` → 0, 설정 `separate 3000` → `separate 3000`. `deduct` 이고 배송비 ≥ 몫 → 422·반품·주문 그대로, 같은 값 `separate` → 200. `fault` 없음·`x` → 422. 422 문구에 「거부」가 없다. 주문 → `return_collected`. 작업 로그 한 행이 같은 트랜잭션(일이 실패하면 행 없음).
  - 결과(3-H1): `ReturnSettleApiTest` 「P3H_4_구매자_deduct_3000_은_스냅샷_판매자는_0_separate_는_그대로」·「P3H_4_deduct_배송비가_몫_이상이면_422_반품_주문_그대로_separate_는_200」·「P3H_4_fault_없음_x_는_422」·「P3H_4_기록이_실패하면_수거_확인도_되돌린다」. 변이 V6(DB 23514 → 500)·V7 Red
- **P3H-5** (④) 수거 확인 뒤 A-512 를 `deduct 9000` 으로 바꾸고 정산 → 환불액은 스냅샷(3000) 기준.
  - 결과(3-H1): `ReturnSettleApiTest` 「P3H_5_수거_뒤_A512_를_deduct_9000_으로_바꿔도_스냅샷_3000_으로_정산」. 변이 V2 Red
- **P3H-6** (①) `requested` 에 settle → 409, 환불 행·선점·PG 호출 0. A-506 에 `{return_requested, refunded}`·`{return_collected, refunded}` → 422.
  - 결과(3-H1): `ReturnSettleApiTest` 「P3H_6_requested_정산은_409_수거_확인_후에_문구_환불_행_선점_PG_0」·「P3H_6_같은_반품의_정산_둘은_하나만_PG_1회」·「P3H_6_같은_반품의_수거_확인과_거부는_하나만」·「P3H_6_A506_반품_상태에서_refunded_로는_422」. 변이 V1 Red(둑 `returns_snapshot_check` 로 500)
- **P3H-7** 금액 손셈: 품목 하나 net 10,000·n 3. ⓐ P-507 1개(3,333) 뒤 반품 2개 → `aᵢ` 6,667, `deduct 3000` → 환불 3,667, `separate` → 6,667, `seller` → 6,667. ⓑ net 10,000·n 2 에서 반품 1개(5,000) → 정산 → 남은 1개 P-507 = 5,000(합 10,000 — PH-9 의 15,000 이 아니다). ⓒ 품목 둘(net 7,000·n 1 과 net 0·n 2) 반품 전부 → `refund_items` 둘(7,000·0), 환불 7,000. ⓓ net 0 품목만 → 0원 환불 행 → `zero`.
  - 결과(3-H1): `ReturnSettleApiTest` 「P3H_7_a_net_10000_n_3_에서_P507_1개_뒤_2개_반품_deduct_3667_separate_6667_seller_6667」·「P3H_7_b_반품_1개_정산_뒤_남은_1개_P507_은_5000_합_10000」·「P3H_7_c_품목_둘_net_7000_과_0_은_refund_items_둘_환불_7000」·「P3H_7_d_net_0_만이면_0원_환불_행이_zero_로_done」(끝마다 `ledgerHolds` — 넷째·다섯째 질의가 반품 불변식). 변이 V4·V5(두 꼴) Red
- **P3H-8** 정산 → `send` → 가짜 PG `Done`: 남은 품목이 있으면 주문 `delivered` 그대로, 전 품목이면 `refunded`(PG-15). 가짜 PG 불명이면 주문 `delivered`·환불 `sent`(주문이 `refunded` 가 아니다 — V9). 가상계좌 결제 → `result = virtual_account`. 결제 설정 꺼짐 → `disabled`, 환불 `requested`. SQL 로 배송비 ≥ 몫인 `collected` 반품을 만들고 settle → 500·반품 `collected`·환불 행 0·`settled_quantity`·`refunded_amount` 그대로(검토 M-4). 작업 로그 요약이 2.4 ⑪ 글자.
  - 결과(3-H1): `ReturnSettleApiTest` 「P3H_8_Done_이면_남은_품목_있으면_delivered_전_품목이면_refunded」·「P3H_8_불명이면_delivered_와_sent」·「P3H_8_가상계좌는_virtual_account_설정_꺼짐은_disabled_환불_requested」·「P3H_8_배송비가_몫_이상인_collected_정산은_500_되돌림」·「P3H_8_작업_로그는_정산_요약과_send_실행_1」. 작업 로그 행 수는 읽은 대로 — `Done` 이면 `order.return` 정산 + `order.refund` 「실행 #1」, `disabled` 면 정산 한 줄(계획 해석 5). 변이 V9 Red
- **P3H-9** 권한: `order.return` 만 → collect·reject 200·204, settle 403(쓴 것 없음). `order.refund` 만 → collect 403. 재인증 없이 settle 403. `ReauthTargetsTest` 대상 +1(settle), 대상 아님 +2(collect·reject).
  - 결과(3-H1): `ReturnSettleApiTest` 「P3H_9_order_return_만이면_수거_거부는_되고_정산은_403_쓴_것_없음」·「P3H_9_order_refund_만이면_수거_403」·「P3H_9_재인증_없으면_정산_403」, `ReauthTargetsTest`(대상 +1·대상 아님 +2·경로별 `case` 셋). 변이 V8 Red. 화면: `OrderPage.test` 「단추는_order_return_과_type_shop_일_때만_환불_확정은_order_refund_도」(확인 변이 — `order.refund` 검사 삭제 Red)
- **P3H-10** 반품 환불 `reject` → 409. 반품 전 P-507 `requested` 가 있는 주문을 `return_requested`·`return_collected` 로 두고 그 환불을 거부 → 409·장부 그대로, 정산 뒤(`delivered`) 거부 → 204. `resolve` 직접 확인: 카드 결제의 `requested` 반품 환불 → 200 `direct`, 14일 안 `sent` → 409 「14일이 지나지 않았습니다」.
  - 결과(3-H1): `ReturnSettleApiTest` 「P3H_10_반품_환불_거부는_409」·「P3H_10_반품_중_P507_거부는_409_장부_그대로_정산_뒤는_204」·「P3H_10_카드_반품_환불_requested_직접_돌려줌_200_direct_14일_안_sent_는_409」. 변이 V10·V13 Red. 화면: `OrderPage.test` 「I4_반품이_열린_주문은_모든_환불_행에_거부가_없고_반품_환불은_거부_대신_직접_돌려줌」(확인 변이 셋 Red)
- **P3H-11** 거부: `requested` → `rejected`·주문 `delivered`·`delivered_at` 그대로·작업 로그. `collected` → 409. 사유 없음 422. 거부 뒤 같은 품목 P-511 → 201(기간 안).
  - 결과(3-H1): `ReturnSettleApiTest` 「P3H_11_거부는_rejected_와_delivered_delivered_at_그대로_로그_다시_요청_201」·「P3H_11_collected_거부_409_사유_없음_422」·「P3H_11_다른_주문의_반품_id_와_없는_주문은_404」
- **P3H-12** A-512: 설정 없음 → GET `auto_confirm 8·7·deduct·0`, `AutoConfirm` 이 8일로 돈다(검토 I-1). 반품 기간 0·90·1.5 → 422, 방식 `x` → 422, 금액 −1·1.5 → 422. 교차: 자동 확정 7(반품 기간 7) → 422, 반품 기간만 10 으로(저장된 자동 확정 8) → 422, 둘 다 `{5, 6}` → 200(하한 1). 반품 기간만 보낸 교차 422 는 `errors.order_return_days`, 자동 확정을 보냈으면 `errors.order_auto_confirm_days`. 칸이 빠지면 그대로. 바뀐 키만 기록. 저장된 값이 교차 검사를 어겨도(SQL) GET 은 200(검토 M-3)이고 `AutoConfirm` 은 회차 건너뜀·WARN.
  - 결과(3-H1): `PolicyApiTest` 「P3H_12_설정이_없으면_GET_은_8_7_deduct_0」·「P3H_12_반품_기간_0_90_소수_방식_x_금액_음수_소수는_422」·「P3H_12_교차_검사는_저장될_값끼리_오류는_보낸_칸에」·「P3H_12_칸이_빠지면_그대로_바뀐_키만_기록」·「P3H_12_SQL_로_교차_검사를_어긴_값도_GET_은_200」, `AutoConfirmTest` 「P3H_12_자동_확정이_반품_기간_이하면_회차를_건너뛰고_WARN」(기존 「설정 `"7"`」·「설정이 없으면 8일」 은 고치지 않고 Green). 화면: `PolicyPage.test` 「P3H_12_칸_여섯_반품_기간_1_89_배송비_0_MAX_방식은_고르기_둘」·「P3H_12_서버_422_의_반품_칸_문구는_그_칸_아래」. 변이 V12 Red
- **P3H-13** P-502·A-505 `returns[]` 칸 집합, `collected` 의 `refund_amount` = 이어서 정산한 환불액(P3H-7 ⓐ 의 셋), `requested`·`settled`·`rejected` 는 null, A-505 `return_fee` 가 A-512 의 지금 값, 다른 주문의 반품은 없다, `refunds[].kind = return`·`items` 가 반품 품목.
  - 결과(3-H1): `OrdersApiTest`·`AdminOrdersApiTest` 「P3H_13_P502_와_A505_returns_칸_집합_비회원_가림_PF8_그대로」·「P3H_13_collected_의_refund_amount_는_이어서_정산한_환불액」·「P3H_13_requested_settled_rejected_는_refund_amount_null」·「P3H_13_A505_return_fee_는_A512_지금_값」·「P3H_13_다른_주문의_반품은_없다_refunds_kind_return_의_items_는_반품_품목」
- **P3H-14** `.cancel(` 호출처가 여전히 정확히 둘(P3G-12 grep 그대로), 반품 환불의 `cancelReason` 「반품 환불」(가짜 PG 인자 기록).
  - 결과(3-H1): `RefundsTest` 「P3G_12_PG_취소_호출처는_Refunds_와_DepositExpiry_뿐」 그대로 Green, `ReturnSettleApiTest` 「P3H_14_반품_환불의_cancelReason_은_반품_환불」
- **P3H-15** 새 POST 넷에 CSRF 토큰 없으면 403·상태 그대로.
  - 결과(3-H1): `ReturnRequestApiTest` 「P3H_15_P511_은_CSRF_없으면_403_상태_그대로」, `ReturnSettleApiTest` 「P3H_15_수거_거부_정산은_CSRF_없으면_403_상태_그대로」
- **P3H-16** 프런트(`OrderDetail.test`·`OrderPage.test`·`PolicyPage.test`)와 E2E `shop-returns.spec`(3-G `shop-refunds.spec` 꼴): 손님 반품 요청 → 관리 수거 확인(구매자) → 환불 확정(재인증) → 손님 화면 「반품 환불」 완료·주문 상태.
  - 결과(3-H1): vitest 새 열넷 — `orderStatus.test` 「반품_상태_넷」(+ 「상태_넷과_종류_셋」 고침), `OrderDetail.test` 넷(배송완료에서만·빈 품목·사유는 묻기 전에 막고 확인 뒤 `{items, reason}`·409 문구·반품 내역), `OrderPage.test` 여섯(행·수거 확인 대화 넷·거부 422·환불 확정 재인증·단추 조건·I-4), `PolicyPage.test` 둘, `OplogPage.test` 하나. E2E `shop-returns.spec`(비회원 반품 요청 → 수거 확인(구매자 — 차감 3,000원) → 환불 확정(재인증, `disabled` — 환불 「접수」·거부 없음) → 직접 돌려줌(재인증) → 손님 「반품 환불 · 직접 송금으로 환불됨」·「환불로 넘김」·주문 「환불」, 320px 넘침 없음, 장부·작업 로그 SQL 단언)

### 7.2 변이 — 돈·상태·권한에만

| V | 변이 | 잡는 시험 |
|---|---|---|
| V1 | settle 의 `collected` 검사를 지움 | P3H-6 |
| V2 | settle 이 A-512 를 다시 읽음 | P3H-5 |
| V3 | P-511 상태 검사 + `returns_order_open_key` 를 지움 | P3H-3 |
| V4 | 반품 환불이 `refund_items` 를 만들지 않음 | P3H-7 ⓑ |
| V5 | `separate` 도 배송비를 뺌 / `deduct` 를 안 뺌 | P3H-7 ⓐ |
| V6 | `seller` 인데 설정 배송비를 옮김 | P3H-4(+ DB 23514) |
| V7 | 수거 확인의 배송비 ≥ 몫 검사를 지움 | P3H-4 |
| V8 | `covers(ORDER_REFUND)` 를 지움 | P3H-9 |
| V9 | 전 품목이면 정산에서 곧바로 `refunded` | P3H-8 |
| V10 | 반품 환불 `reject` 허용 | P3H-10 |
| V11 | 기간 비교를 `>=` 로 / 지움 | P3H-2 |
| V12 | 교차 검사를 지움 | P3H-12 |
| V13 | 반품 중 3-G 거부 허용 | P3H-10 |

### 7.3 바뀌는 기존 시험(스펙 변경 — 단언 완화가 아니다)

`MigrationTest` 권한 수 35 → 36 과 「V27_…」 의 `refunds` 칸 목록 + `return_id`·`cancel` 0원 단언(`partial` 만 → `cancel` 아님), `SystemApiTest` 판 목록 `28`, 권한을 단언하는 `MeTest`·`RolesApiTest`·`LauncherTest`·`GuardCheckTest`, `PolicyApiTest`·`PolicyPage.test`(칸 셋 → 여섯, 「8 이상 90 이하」 문구 → 하한 1·교차 검사 문구), `AutoConfirmTest` 「설정 `"7"`(범위 밖)」 은 범위 밖이 아니라 교차 검사로 건너뛴다(결과 같음), `ReauthTargetsTest`, `OpenApiFileTest`·`schema.d.ts`, `OrdersApiTest`·`AdminOrdersApiTest` 응답 칸 집합, `ledgerHolds` 정의(4절).

### 7.4 미실행으로 남길 것

- 실제 토스 취소 왕복 — 반품 환불은 3-G 와 같은 함수라 3-G 8.4 의 미실행 목록이 그대로 든다.
- 메모리 측정 — Phase 3 끝에 한 번.

---

## 8. 구현 첫 Task 에서 실측

1. 행이 있는 `refunds` 에 V28 의 `ADD COLUMN`·CHECK 갈기·트리거 다시 만들기 — 표 재작성 여부(`relfilenode`), 기존 `cancel`·`partial` 행이 새 CHECK 를 지나는지.
   - 결과(3-H1, Task 1 임시 시험 — 돌린 뒤 지움): `cancel` 5000·`partial` 0·`partial` 1000 세 행이 있는 표에 V28 — `pg_relation_filenode('refunds')` 앞뒤 같음(재작성 없음), 세 행이 새 CHECK 를 지나 `return_id` NULL 로 남음, 판 28.
2. `returns_snapshot` 트리거: `collected` 행의 `UPDATE … SET status = 'settled'`(스냅샷 칸 없음)는 지나고 `SET fee_amount = fee_amount` 는 P0001 인지.
   - 결과(3-H1): `collected` 반품에 `SET fee_amount = fee_amount` → P0001, 이어서 `SET status = 'settled'` → 지남.
3. `returns`·`return_items` INSERT 의 FK KEY SHARE 가 다른 트랜잭션의 주문 `FOR NO KEY UPDATE` 와 교착 없이 줄 서는지(3-G 9절 4 와 같은 꼴).
   - 결과(3-H1): 주문·품목 `FOR NO KEY UPDATE` 를 쥔 동안 다른 트랜잭션의 `returns`·`return_items` INSERT(FK KEY SHARE)는 기다리지 않음(잠금 대기 0), 반대 차례도 기다리지 않음. 교착 없음.

---

## 9. Task 나누기

계획이 정한다. 차례 제안(여섯): ① V28·`Permission`·`Action`·A-512 칸 셋과 교차 검사·P-511 ② collect·reject·settle 과 3-G 넓힘(PH-11·12) ③ P-502·A-505 `returns[]`·`ledgerHolds`·백엔드 전체 ④ 쇼핑몰 화면 ⑤ 관리 화면 ⑥ E2E·예산·문서.

---

## 10. 3-H2 로 넘기는 것 — 경계

**정해진 것(원문·결정 — 3-H2 가 다시 열지 않는다)**: 같은 상품의 다른 조합, 노출 중인 것만(FR-618, 86 5.9). 요청 시점에 새 조합 재고를 예약하고 거부·취소 때 반드시 푼다 — 경로마다 해제 회귀 시험(W3-09, 개요 ③). 차액 > 0 → `exchange_payment_pending` → P-514(CQ20 (가): 3-D 흐름을 `kind = exchange_diff` 로 재사용, 카드·즉시 승인만 — 원문 19 P-514), 교환 건당 살아 있는 차액 결제 하나(부분 UNIQUE `status <> 'failed'`), 자동 취소 없음·14일 「차액 미납」 표시(`order.exchange_unpaid_days`, 개요 ⑤). 차액 < 0 → 반품 정산과 같은 한도로 `Refunds.send`(`order.return` + `order.refund` + 재인증). 차액을 돌려준 품목의 나중 반품·부분 환불은 그 차액을 뺀다(원문 50:251, 개요 ⑥).

**3-H1 이 마련한 것**: `returns.kind` 의 `exchange` 값, `refunds.return_id`·`kind = return`, 품목 몫 장부 `refund_items`(PH-9). 차액 환불을 품목 몫으로 이 장부에 넣으면 `L` 이 그 차액을 빼므로 ⑥ 과 GAP-43(다품목 교환 차액)이 함께 닫힌다 — `refund_items.quantity` 1~999 CHECK 와 `settled_quantity` 불변식을 어떻게 둘지는 3-H2 가 정한다.

**3-H2 스펙이 정할 것**

| # | 질문 | 근거 |
|---|---|---|
| ① | 차액 계산 시점 — 원문 19 P-514·12 「수거 확인 트랜잭션」 대 원문 코드 `OpenReturn`(요청 시점) | 원문끼리 엇갈림 |
| ② | 차액 식의 근거 — `order_items` 에는 단가·`variant_id` 뿐이고 조합 차액 스냅샷이 없다(V23, 확인). 원문 코드는 옛 조합의 **지금** 차액을 쓴다 | 「금액은 스냅샷에서」 원칙과 부딪힘 |
| ③ | **양수 차액을 낸 품목을 나중에 반품하면 그 차액도 돌려주나** — 지금 `payments_refund_approved_check` 는 `kind = 'order'` 결제만 환불을 받는다(V27) | 돈 — 사용자 확인 전 후보 |
| ④ | P-514 가 주문결제만 보는 열한 곳(0.1)을 어떻게 지나는지, 결과 불명 차액 결제를 닫는 길(원문 BUG-01 ①)·멱등키(BUG-01 ②), 입금 대기 응답의 처리 | 원문 85 BUG-01 |
| ⑤ | 토스 `orderId` — 차액 전용 번호(CQ20 (가)). 후보는 반품 id(36자 — 토스 6~64자·`[A-Za-z0-9-_=]` 안, 3-D 부록 확인). **실패한 시도 뒤 같은 `orderId` 로 다시 결제창을 여는 것이 토스 규칙상 되는지는 미확인** — 3-D 재결제가 주문번호로 같은 일을 한다 | 공식 문서 확인 필요(미확인) |
| ⑥ | 재발송 송장 입력 시점 — 원문 상태표는 P-514 승인이 곧 `exchange_shipped`(14:166) | 송장 없는 「교환발송」 |
| ⑦ | `exchange_shipped → delivered`(GAP-32) — 가장 작은 안은 A-506 짝 하나 더(`in_transit → delivered` 꼴) | 3-F 10절 |
| ⑧ | 교환 도착의 `delivered_at` — 그대로면 곧바로 자동 확정, 다시 적으면 모든 품목의 반품 기간이 다시 열린다(3-F R-6) | 사용자 확인 전 후보 |
| ⑨ | V29: `returns` 교환 칸(`new_variant_id`·`price_difference`·상태)·짝 CHECK, `payments.return_id`·짝 CHECK·부분 UNIQUE, `shipments.return_id`·짝·UNIQUE, 열린 상태 색인 넓히기 | 원문 30 |
| ⑩ | 잠금 순서 — 예약은 조합 잠금이다. 2.5 의 `returns → products → variants → order_items` 안에서 | 원문 30:1475-1495 |
| ⑪ | `exchange_payment_pending` 은 자동 취소가 없어 cms 전환을 계속 막는다(`SiteTypeController.TERMINAL` 밖, 확인) | 3-C C-21 |

---

## 11. 원문·개요와 달라지는 곳

| 원문·개요 | 이 스펙 | 결정 |
|---|---|---|
| 개요 3-H 한 단계·V28 | 3-H1(V28)·3-H2(V29), 3-J 후보 V30 | 0.1 |
| 반품 환불은 `refund_items` 를 만들지 않는다(원문 30:1202, 3-G 11절) | 만든다 — 품목 몫 장부 | PH-9, R-2 |
| 정산 때 전 품목이면 `반품수거 → 환불`(원문 `SettleReturn`) | 늘 `delivered`, `refunded` 는 3-G PG-15 만 | PH-10, R-3 |
| 0원이면 환불 행 없음(원문) | 0원 행 → `zero` | PH-8, R-5 |
| `return_items.is_open` + 품목 부분 UNIQUE(원문 30) | 주문당 열린 반품 하나(부분 UNIQUE) | PH-2, R-4 |
| 반품 행 상태 = 주문 상태 이름(원문 30:1263) | `requested·collected·settled·rejected` | PH-5 |
| 반품 환불 거부에 규정 없음 | 거부 409, 직접 확인 허용 | PH-11, R-1 |
| P-511 상태 422·기간 400(원문 19) | 409 | PH-4, R-6 |
| 자동 확정 하한 8(3-F PF-17) | 1 + 교차 검사(원문 19:3805) | PH-15, R-7 |
| `return_no`(원문 30) | 없음 — 반품 id 앞 8자 | PH-17, R-8 |
| P-513·A-511 화면(원문 11·13) | P-502·A-505 에 흡수 | PH-17, R-8 |

---

## 12. 사용자 확인 전·Ruling·미룸

### 12.1 승인 전 해석 — 사용자 확인 전

| # | 해석 | 다르게 하려면 |
|---|---|---|
| **R-1** | **(돈) 반품 환불은 거부할 수 없다.** 실행이 안 되면 다시 확인·결제사 확인·직접 돌려줌(사람의 말만 믿음 — 재인증·사유·작업 로그)으로 닫는다 | 거부 허용 + 반품을 다시 `collected` 로 되돌리는 길(새 화살표) |
| **R-2** | **(돈) 반품 환불도 `refund_items` 를 만든다**(원문 30:1202 와 반대). 안 만들면 반품한 품목의 남은 수량 환불이 반품 몫을 다시 준다(PH-9 손셈) | `return_items` 금액 칸 + `L` 에 둘째 합 |
| **R-3** | 다 반품한 주문도 반품 환불이 `done` 이 될 때까지 「배송완료」로 보인다(반품 내역은 「환불로 넘김」) | 원문처럼 정산 때 `refunded` — 종료 상태에 열린 환불이 남는다 |
| **R-4** | 한 주문에 열린 반품은 하나다 — 다른 품목도 앞 건이 끝난 뒤 요청한다 | 주문 상태 밖에 건별 상태를 두는 큰 변경 |
| **R-5** | (돈) 0원 반품(0원 품목)도 환불 행을 만들어 PG 없이 닫는다 | 행 없음 + 정산에서 종료 판정 |
| **R-6** | 반품 기간은 DB 시계로 `>` 면 409, `delivered_at` NULL 은 받는다 | 422·400·NULL 거부 |
| **R-7** | 자동 확정 하한 8 → 1(교차 검사가 대신 막는다) — 반품 기간 3일 상점은 자동 확정을 4일로 둘 수 있다 | 하한 8 유지 |
| **R-8** | `return_no` 없음, P-513·A-511 을 주문 상세에 흡수 | 번호 생성기·화면 둘 |
| **R-9** | (돈) 수거 확인은 `order.return` 만·재인증 없음, 배송비가 몫 이상이면 수거 확인이 422(원문 그대로). 그런 반품은 앱 안에서 거부(`requested`)만 남는다 — 물건이 이미 와 있어도 | **0원 정산**: `amount = max(0, gross − fee)` 로 수거 확인을 받고 환불 0원(`zero`)으로 닫는다 — 상점이 배송비를 몫까지만 받는다(돈 정책) |

### 12.2 Ruling — 3-G·3-F 와 부딪힌 곳

1. **3-G PG-13·PG-31**: `kind = return` 은 거부 409, 직접 확인 ⓑ 허용, 반품이 열린 주문의 거부는 종류 없이 409(PH-11). 3-G 2.8 표에 행을 더한다(2.6).
2. **3-G 11절 예고**(반품 환불은 `refund_items` 없음)를 뒤집는다(PH-9). `ledgerHolds` 에 반품 불변식이 는다.
3. **3-G V27**: `refunds_kind_check`·`refunds_cancel_amount_check` 를 갈고 `refunds_no_update_cols` 를 `return_id` 를 넣어 다시 만든다. `payments_refund_approved_check`·`LOCK_PAYMENT`(`kind = 'order'`)는 그대로 — 반품 환불은 주문 결제에서 나간다.
4. **3-F PF-17**: 자동 확정 하한 8 → 1, 읽기도 교차 검사(PH-15). `AutoConfirm` 시험의 「범위 밖 7」은 교차 검사로 같은 결과.
5. **뒤집지 않은 것**: `OrderStatus` 표 25쌍, 3-G PG-7 식·PG-15 종료·`send`, 3-F PF-14(`delivered_at` 은 A-506 만 적는다), 잠금 순서(주문 뒤에 `returns` 를 끼울 뿐).

### 12.3 미룸

1. 손님의 반품 철회 — 원문에 경로가 없다. 지금은 관리자가 거부한다.
2. 반품품 재입고 — 3-I(A-514) 전까지 사람이 A-503 에서.
3. P-502 에 반품 가능 기한을 싣지 않는다 — 단추는 `delivered` 면 보이고 기간은 409 문구로 안다.
4. 반품 사유(`returns.reason`)는 grant 를 가진 사람에게도 보인다(3-G 13.4 4 와 같은 한계).
5. **귀책 오입력은 앱에서 고칠 수 없다**(검토 I-3) — 스냅샷은 수거 확인에서 한 번 적고(트리거), `collected` 는 거부할 수 없다. 정산한 뒤 차이를 3-G 부분 환불(남은 품목이 있을 때)이나 앱 밖에서 맞춘다. 대화 상자가 귀책과 배송비를 먼저 보여 줄여 둔다.
6. **배송비 ≥ 몫인 반품**(검토 I-3)은 수거 확인 422 라 거부만 남는다 — 물건이 와 있으면 A-512 를 바꾸거나 판매자 귀책으로 받는 것은 사람의 판단이다. 대안은 R-9.

---

## 13. 독립 검토 반영(2026-12-13, Critical 0·Important 4·Minor 7 — 처분은 주 세션 결정)

| # | 처분 |
|---|---|
| I-1 | 자동 확정 기본값 8 은 하한과 가른다(`DEFAULT_DAYS`). PH-15, P3H-12 |
| I-2 | `collected` 의 `refund_amount`(같은 함수), 정산 확인·재인증 대화에 보인다. PH-17, 5절, P3H-13 |
| I-3 | 원문 그대로(수거 확인 422), 문구에서 「거부」를 빼고 수거 확인 대화가 귀책·배송비를 보인다(A-505 `return_fee`). 한계는 12.3 5·6, 0원 정산 대안은 R-9 |
| I-4 | 반품이 열린 주문에서는 모든 환불 행의 「거부」를 숨긴다. 5절 |
| M-2 | 반품 기간 1~89, 교차 검사 오류 칸은 보낸 칸 가운데 고칠 수 있는 쪽. PH-15 |
| M-3 | A-512 GET·`autoConfirmDays` 는 교차 검사 없는 읽기, `AutoConfirm` 회차만 건너뛴다. PH-15 |
| M-4 | `gross > 0`·`amount ≤ 0` 정산은 되돌아 `collected` 그대로 — P3H-8 한 줄 |
| M-5 | 2.4 ⑪ 에 작업 로그 요약 글자 |
| M-1·M-7 | 그대로 |
| M-6 | 그대로 — 손님 화면이 「`refund_items` 합 = 환불액」을 가정하는 코드가 있는지 계획 Task 4 가 확인한다 |

## 사용자 확인 전 — 최종 보고 항목

- **나눔**: 3-H1 반품(V28)·3-H2 교환·차액(V29), 3-J 후보 V30.
- **돈**: R-1(반품 환불 거부 불가), R-2(반품 환불의 `refund_items` — 원문과 반대), R-5(0원 행), R-9(배송비 ≥ 몫이면 수거 확인 422 — 대안 0원 정산).
- R-3(다 반품해도 환불 `done` 까지 배송완료), R-4(주문당 열린 반품 하나), R-6~R-8.
- Ruling 1~4(3-G 거부·직접 확인·반품 중 거부 409·CHECK, 3-F 자동 확정 하한).
- 3-H2 에 넘긴 돈 질문 셋(10절 ①~③)과 토스 `orderId` 미확인(⑤).
