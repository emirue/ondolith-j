# Phase 3-F 설계 — 주문 조회·관리·배송

작성 2026-12-13(파일 이름의 날짜는 주 세션이 정했다), 스펙 담당(역할 에이전트). **독립 검토 반영본(13절).** **사용자 확인 전.** 브랜치 `feat/phase3f-orders`(main `30df33f` 위 — 3-E PR #38 머지 뒤). 원문 ondolith(`~/projects/emirue/ondolith`)는 읽기만 했다. 택배사 조회 페이지는 열지 않았다(외부 호출 금지 — 7.5 미실행).

- **3-D·3-E 가 「결제완료」까지 데려온 주문을 손님과 운영자 손에 닿게 하는 단계다.** 정방향 넷(결제완료 → 배송준비 → 배송중 → 배송완료 → 구매확정)과, 손님이 자기 주문을 보는 길(회원 목록·상세, 비회원 조회)을 만든다. 취소·환불(3-G)·반품·교환(3-H)의 화살표는 상태표에 있어도 만들지 않는다 — 3-F 가 일으키는 전이는 2.1 의 다섯뿐이다.
- **결정의 정본**: `docs/decisions.md` 「Phase 3 커머스 — 기획 결정 (2026-12-10)」(CQ3·CQ5·CQ13·CQ14·CQ15·CQ22), 「Phase 3-A1·3-C·3-D·3-E 구현 결과」. **뒤집지 않는다**: 잠금 순서 `orders → products(KEY SHARE, id 순) → product_variants(id 순) → order_items → payments`(3-F 는 끝에 `shipments` 를 더할 뿐이다), 비교-교환 전이 `OrderStatus.move`(바꾸지 않는다), 비회원 grant(세션 속성 `ondolithj.order_grant`, 주문 id 최근 10개)와 세션 이동(3-D PD-12), 「cms 에는 commerce 처리기가 없다」(3-A1 A1-1·A1-3) — **이것만 「cms + 주문 있음」 모드에서 orderview 패키지 하나로 좁힌다(12.3 Ruling 1).**
- **입력**: 개요 3-F 절(283~288행)·1.2 화면 표·4.5 위험·5.2(「교환발송 → 배송완료, 자동 구매확정」·「cms + 주문 있음 모드」 행), 3-A1 스펙 R-2·10절 「셋째 모드에 담을 둘째 등록 단위는 3-F」, 3-C 스펙 C-21(전환의 미완결 409)·C-22(A-504·A-505·`order.view` 는 3-F), 3-E 스펙 0.3·PE-21(발송 전 A-508)·PE-22·R-12(A-603 기간 조회는 3-F)·11절. 원문 11 P-501~P-510·11:42, 12 P-501~P-510, 13 「사이트 유형 전환 규칙」(13:57-74)·A-504~A-506·A-510·A-512, 14 5절 상태표(14:148-200), 15 SC-3·SC-4·SC-5·5.3-1, 19 P-504·P-510·A-506·A-510·0.5·0.6(FR-712), 30 `orders.delivered_at`·`shipments`, 50 「택배사 API 연동」, 85 GAP-10·20·32·34, 86 1.12·2.6·5.5. 원문 코드는 근거로만: `internal/commerce/order.go` `RecordShipment`(상태를 옮기지 않는다)·`internal/admin/handlers_order.go`(택배사 자유 글자, 발송 시각은 `time.Now()`).
- **해석 하나(주 세션 지시문)**: 「A-601 은 주문 집계에 닿는 만큼만」을 **A-601 에는 FR-712 기간 칸 둘만 더하고 다른 것(쪽 나누기 방식·합계·동작 필터)은 손대지 않는다**로 읽었다(PF-18·R-9). A-601 은 주문을 집계하지 않는다 — 다른 뜻이면 12.4 질문 1.
- **표기**: 「확인」은 이 작업에서 파일·코드를 직접 연 사실(`파일:줄`), 「추정」은 보지 않은 판단이고 8절에서 재거나 7.5 에 미실행으로 남긴다, 「미확인」은 찾았으나 출처가 없는 것, 「임의값」은 근거 없이 정한 정책 수치(설정으로 바꿀 수 있거나 상수 하나다).
- **문서만 썼다.** 코드·빌드·시험·Docker·측정은 하지 않았다. 측정 Task 는 없다(Phase 3 끝에 한 번 — 개요 6절).
- **번호**: 결정 `PF-n`, 완료 기준 `P3F-n`, 승인 전 해석 `R-n`, 변이 `Vn`, 마이그레이션 「V26」.

---

## 0. 목표·범위

### 0.1 목표

- 회원은 자기 주문 목록·상세를, 비회원은 주문번호와 연락처로 **그 주문 하나만** 본다. 남의 주문·없는 주문·꼴이 아닌 번호·grant 없는 비회원 주문은 같은 404 다. 비회원 조회의 실패(없는 주문·연락처 다름·회원 주문·꼴 불량)는 모두 같은 응답이고, 한도는 IP 분당 5·주문번호 시간당 3 이다(원문 19 P-504).
- 관리자는 A-504 에서 주문을 상태·기간으로 찾고 A-505 에서 연다. 상태는 **서버 표가 허락한 짝만** 움직인다. 같은 주문의 동시 전이는 주문 행에서 줄을 서고 하나만 이긴다 — 진 쪽은 409 다.
- 송장은 `shipments` 에 남고, 손님의 주문 상세가 택배사 조회 페이지 링크로 보인다(택배사 API 없음 — 원문 50).
- 배송완료 뒤 8일(A-512)이 지난 주문은 스케줄러가 구매확정한다. 원문에는 이 작업이 없었다(GAP-20·GAP-32).
- 사이트를 cms 로 돌려도 주문이 있으면 A-504·A-505 가 남는다(원문 GAP-10 ①). 상태를 바꾸는 화면은 남지 않는다.
- 관리 목록 A-504·A-601·A-603 이 서버 시간대 하루 경계로 기간을 받는다(FR-712, CQ22 (가)). A-508 은 3-E 에 이미 있다.

### 0.2 범위

| 항목 | 이 단계가 만드는 것 |
|---|---|
| P-501 내 주문 | `GET /api/shop/orders?page=` — 회원만, 쪽 20 |
| P-502 주문 상세(+P-505 배송) | `GET /api/shop/orders/{orderNo}` — 소유권 술어, 비회원 주문은 가림, 배송 칸이 P-505 다 |
| P-503·P-504 비회원 조회 | 화면 `/orders/guest`, `POST /api/shop/orders/guest` — 단일 실패 응답·한도 둘·성공 때만 세션 이동 + grant |
| P-510 구매확정 | `POST /api/shop/orders/{orderNo}/confirm` |
| 자동 구매확정 | `AutoConfirm`(데몬 스레드 하나, 1분마다) |
| A-504·A-505 | `GET /api/admin/shop/orders`(상태·기간·쪽 20), `GET /api/admin/shop/orders/{orderNo}` — 새 하위 패키지 `commerce.orderview` |
| A-506 | `POST /api/admin/shop/orders/{orderNo}/transition` — `{from, to}`, 짝 둘 |
| A-510 | `POST /api/admin/shop/orders/{orderNo}/shipment` — 첫 입력(배송준비 → 배송중)과 수정 |
| A-512 | 칸 하나 `order_auto_confirm_days`(8~90, 기본 8) |
| FR-712 | 코어 `Period`, A-504·A-601·A-603 의 `from`·`to` |
| cms + 주문 있음 | `SiteMode.CMS_ORDERS`, `OrderViewModule`, 기동 점검 `checkOrderView`, `/api/site` 의 `order_view` |
| 데이터 | `V26__shipments.sql` — `orders.delivered_at`·색인 둘, `shipments`·색인 둘·트리거 둘, `order.view` 시드, `order.update` 설명 |
| 화면 | 쇼핑몰: 내 주문·주문 상세·비회원 조회, 바닥글 「비회원 주문 조회」(shop 일 때만)·띠 「주문 조회」. 관리: 주문 목록·주문 상세(전이 단추·송장 칸), 커머스 정책 칸 하나, 작업 로그·웹훅 이력의 기간 칸 |

### 0.3 범위 밖

- **3-G**: `paid`·`preparing` → `cancelled`, `in_transit`·`delivered` → `refunded`, P-506~P-509, A-507. 3-F 의 A-506 은 이 짝을 받지 않는다(422). A-505 의 환불 단추도 3-G 다.
- **3-H**: `delivered` → 반품·교환, 그 복귀(→ `delivered`), **`exchange_shipped → delivered`(원문 GAP-32 「교환 복귀」 — 무엇이 재배송 도착을 알리는지 3-H 가 정한다)**, 교환 재발송 송장(`shipments.kind = 'exchange'` 행·`return_id`·짝 CHECK), 반품 기간 칸, **「자동 확정 > 반품 기간」 교차 검사**, 교환으로 돌아온 주문의 `delivered_at` 을 다시 적을지(R-6).
- **3-I**: A-516 피킹 대조(A-505 의 「피킹 대조」 링크는 3-I 가 더한다). **3-J**: 대시보드 주문 요약.
- 택배사 API·배송 상태 자동 갱신(원문 50 이 거부), 분할 배송(한 주문의 최초 송장은 하나), A-504 주문번호 검색, 회원이 비회원 주문을 계정에 잇기, 구매확정의 주체 기록(PF-21).
- 실제 택배사 조회 페이지 확인, 프록시 뒤 클라이언트 IP(D86 1.12 — Phase 4), 메모리 측정 — 7.5 「미실행」.

### 0.4 결정 → 절

| 결정 | 이 스펙 |
|---|---|
| CQ3 (가)(비회원 상태 — 조회 성공에서만 세션) | PF-2~5, 2.2, P3F-4 |
| CQ5 (가)(재기동 전환)·3-A1 R-2(셋째 모드는 3-F) | PF-22, 2.6, P3F-15 |
| CQ13 (가)(같은 트랜잭션 기록) | PF-21 — 전이·송장은 `recordInTx` |
| CQ14 (가)(영문 상태 코드) | `shipments.kind` 값 `initial`·`exchange`, 2.1 |
| CQ15 (가)(권한은 처음 쓰는 단계) | PF-23 — `order.view` 는 3-F, `order.update` 는 3-E 가 이미 |
| CQ22 (가)(서버 시간대) | PF-18, P3F-13 — 시계의 zone, 기본 시계가 시스템 시간대인지까지 본다(GAP-34) |
| 잠금 순서 | 2.5 — 3-F 경로는 `orders`(한 행) → `shipments` 만 |

---

## 1. 결정(번호·근거·버린 대안)

| # | 결정 | 근거 | 버린 대안 |
|---|---|---|---|
| **PF-1** | **파일.** 새 파일: `commerce.order` 의 `OrdersController`(P-501·P-502·P-504·P-510), `OrderAdminController`(A-506·A-510), `AutoConfirm`(자동 구매확정). 새 하위 패키지 `commerce.orderview` 의 `OrderViewModule`(등록 단위)·`AdminOrdersController`(A-504·A-505 GET 둘)·`Carrier`(택배사 목록 enum). 코어 `shared/Period`(기간 읽기). 고치는 것: `CheckoutController`(`moveSession` 을 `private` 에서 package-private 으로, grant 에 이미 있는 id 는 지우고 뒤에 다시 넣는 한 줄 — PF-4), `PolicyController`(칸 하나 — PF-17), `ReconcileController`(A-603 기간 — PF-18). **코어 변경은 칸·갈래만이다**: `SiteMode`(셋째 값·읽기 두 단계), `Launcher`(소스 한 갈래), `GuardCheck`(`checkOrderView`·접기 조건), `SiteController`(칸 하나), `OplogController`(기간), `Permission`(하나), `RateLimitProperties`(칸 둘), `OperationLog.Action`(둘). 코어가 commerce 를 import 하는 파일은 그대로 `Launcher` 하나다(`GatingTest` P3A1_3). `OrderStatus` 는 고치지 않는다(PF-14) | 3-D PD-1·3-E PE-1 의 나눔. 비회원 조회는 `CheckoutController` 의 세션 이동·grant 글자(`:88`·`:90`·`:271-292`, 확인)를 쓰므로 같은 패키지에 둔다. A-504·A-505 만 따로 떼는 까닭은 PF-22 | A-504·A-505 를 `commerce.order` 에 — 「cms + 주문 있음」에서 그 패키지가 통째로 떠 A-506·P-504 가 열린다. 비회원 조회를 다른 패키지에 — 세션 이동을 복사하게 된다 |
| **PF-2** | **비회원 조회 입력(CQ3).** `POST /api/shop/orders/guest`, 본문 `{order_no, contact}` 두 칸. 주문번호는 앞뒤 공백을 떼고 대문자로 바꾼 뒤 `PaymentController.ORDER_NO`(`^[0-9]{8}-[34679ACDEFGHJKMNPQRTUVWXY]{10}$` — `:100`, 확인)와 같은 꼴이어야 한다. 연락처는 한 칸이다. `@` 가 있으면 이메일로 보고 `EmailCheck.normalize`(앞뒤 공백·소문자 — 주문 생성이 저장한 꼴, 확인)로 맞춘다. 없으면 전화로 보고 `CheckoutController.phone` 과 같은 판정(숫자와 `-` 만, `-` 를 뗀 숫자 8~15개 — `:426-434`, 확인)으로 숫자만 남긴다. 대조는 **한 문장**이다: `SELECT id FROM orders WHERE order_no = ? AND user_id IS NULL AND (orderer_phone = ? OR orderer_email = ?)` — 쓰지 않는 쪽은 NULL 로 넣는다(`= NULL` 은 참이 아니다). 받지 않는 칸: 계좌·배송지·연락처 변경·상태·내부 id(원문 19 P-504 「받지 않는 필드」) | 원문 19 P-504(「대조는 쿼리 안에서 한다」·`phone` 또는 `email`·「회원 전용 주문」은 실패), 원문 15 SC-3 1항, 3-C C-10(전화는 숫자만 저장 — 「3-F 비회원 조회가 그대로 견준다」, `V23__orders.sql` 주석, 확인) | 두 칸(`phone`·`email`) — 화면이 하나를 고르게 하는 분기만 는다. 조회한 뒤 Java 에서 비교 — 원문 15 8절 「2순위 실수」 |
| **PF-3** | **비회원 조회의 실패와 한도 — 차례.** ① IP 한도(`guest-lookup-ip` 분당 5, 키 `guest-lookup-ip:<ClientIp>`) — 넘으면 429 ② 칸 꼴 — 아니면 실패 ③ **꼴이 맞을 때만** 주문번호 한도(`guest-lookup-order-per-hour` 시간당 3, 키 `guest-lookup:<정규화한 번호>`) — 넘으면 429 ④ 대조 문장. 실패는 모두 **404 한 몸 「주문 정보를 찾을 수 없습니다. 주문번호와 연락처를 확인해 주세요」**(errors 칸 없음 — 없는 주문·연락처 다름·회원 주문·꼴 불량·빈 칸이 같다). 셈은 성공·실패를 가리지 않는다. 제한기는 처리기 전용 인스턴스 둘(분 창·시간 창, 키 상한 각 10,000 — `RateLimiter` 꼴, 확인). 실패는 세션을 만들지 않는다(`getSession(false)` 만). 실패마다 로그 줄을 쓰지 않는다 | 원문 19 P-504(「세 경우 완전히 같은 응답」·「형식 오류와 불일치를 구분하지 않는다」·「IP 5회/분, 주문번호당 3회/시간」), 원문 12 「열거 표면이다」. 404 는 P-502 의 「없는 것과 같다」와 같은 뜻이다 | 원문의 400 — 이 저장소의 400 은 「본문이 JSON 이 아님·칸의 형이 다름」(Spring 이 처리기 전에 낸다)이라 뜻이 섞인다(R-1). 꼴 불량만 422 — 원문이 금한 구분이다. **주문번호 한도를 꼴 검사 앞에** — 지어낸 글자가 시간 창의 키 1만 개를 채우면 제한기가 닫힌 쪽이라 모든 손님의 조회가 한 시간 막힌다. 실패 로그 — 인증 없는 경로에서 밖이 로그를 채운다(3-E PE-25 와 같은 판단). 시도 수를 DB 에 — 재기동 초기화는 원문 15 4.3-2 가 받아들였다 |
| **PF-4** | **성공과 세션.** 대조가 한 행이면 `CheckoutController.moveSession(request, id)` 를 부른다 — 옛 세션의 속성을 복사하고 무효화한 뒤 새 세션에 옮기고 grant 에 이 주문을 더한다(최근 10개, 3-D PD-12). **같은 id 가 grant 에 이미 있으면 지우고 맨 뒤에 넣는다**(`moveSession` 에 `grant.remove(orderId)` 한 줄 — 같은 주문을 여러 번 조회해도 다른 주문을 밀어내지 않게). 회원이 로그인한 채 조회해도 같다(속성 복사라 로그인이 남는다 — `:271-292`, 확인). 응답 200 `{order_no}`(정규화한 번호) — 화면이 P-502 로 간다 | CQ3 (가) 「비회원 조회 성공에서만 세션을 만든다」(확인), 원문 19 P-504 「그 주문 하나만 grant」, 원문 15 SC-3 4항. 세션을 옮기면 남이 심어 둔 세션 id 에 grant 가 붙지 않는다(세션 고정 — 3-C R-26·3-D 실측 1 이 같은 장치를 골랐다) | 기존 세션에 속성만 더하기 — 심어 둔 세션(로그인 CSRF 꼴로 남의 세션 쿠키를 넣은 경우 포함)에 grant 가 붙어 심은 쪽이 그 주문을 본다. `moveSession` 을 복사 — 같은 함수가 둘 |
| **PF-5** | **소유권과 같은 404.** P-502·P-510 은 `WHERE o.order_no = ? AND (o.user_id = ? OR (o.user_id IS NULL AND o.id = ANY(?::uuid[])))` — 3-D 결제 준비와 같은 글자다(`PaymentController.java:122`, 확인). 꼴이 아닌 번호는 질의 없이 404. 없는 주문·남의 주문·grant 없는 비회원 주문·꼴 불량이 같은 몸 「찾을 수 없습니다」(`PaymentController.NOT_FOUND` — `:98`, 경로 꼴 불량 404 와 같은 글자). grant 는 `getSession(false)` 로 읽는다(세션을 만들지 않는다). **P-501 목록은 `user_id = 나` 만이다** — grant 주문은 목록에 닿지 않는다 | 원문 12 P-501 「소유권을 SQL 술어에 넣는다 … 없는 주문과 남의 주문은 같은 404」, 원문 15 SC-3 1·2·4항, 원문 86 2.6, 개요 완료 기준 ①·② | 처리기마다 다른 술어 — 3-D 와 같은 글자라야 grant 의 뜻이 하나다 |
| **PF-6** | **P-501 내 주문.** `GET /api/shop/orders?page=`, `@SignedIn`. 쪽 20, `LIMIT 21` 로 다음 쪽만 알린다(합계 없음), 쪽 읽기는 공개 상품 목록과 같다(1~100 — `StorefrontController.MAX_PAGE`, 확인. 밖의 값의 응답도 그쪽과 같게 — 8절 7). 차례 `created_at DESC, id DESC`. 칸은 `order_no, status, created_at, total_amount, first_item_name, item_count` 뿐이다 — 개인정보 칸이 없다. 첫 품목 이름·품목 수는 상관 부질의 둘로 한 문장이다(3-D 결제 준비 꼴 — N+1 없음). 결제대기·결제실패 주문도 상태 이름표로 보인다 | 원문 12 P-501 「한 쪽 20건 · 100쪽 상한」, NFR-105, 원문 15 SC-4 2항(필요한 열만) | `(user_id, created_at DESC)` 색인(원문 30) — 회원 한 명의 주문은 적고 `orders_user_idx` 가 있다(V24, 확인). 결제 안 된 주문 숨기기 — 손님이 「주문했는데 없다」고 묻는다 |
| **PF-7** | **P-502 주문 상세 — P-505 를 흡수한다.** `GET /api/shop/orders/{orderNo}`, `@PublicApi`. 칸: `order_no, status, created_at, delivered_at`, 금액 넷(`subtotal_amount, discount_amount, shipping_fee, total_amount`), 품목(`product_name, option_label, unit_price, quantity, line_amount, discount_amount` — 스냅샷 칸만, FR-612), 주문자(`orderer_email, orderer_phone`), 받는 곳(`receiver_name, receiver_phone, postcode, address1, address2, delivery_memo`), **배송** `shipments[]`(`carrier, carrier_name, tracking_no, tracking_url(없으면 null), shipped_at`). 결제 행·PG 원문은 싣지 않는다. 비회원 주문은 PF-8 로 가린다. P-505 는 경로를 따로 두지 않고 이 응답의 배송 칸이다(부록 B 에 흡수로 적는다 — 3-B 가 P-304 를 상세에 흡수한 것과 같은 꼴) | 원문 13 A-510 「송장번호는 P-505 에서 **소유권 확인 뒤에만**」 — 같은 술어 뒤다. 원문 19 「배송 추적 URL 은 서버가 조립한다」 | `/orders/{no}/shipping` 경로 — 같은 술어·같은 행을 한 번 더 읽는 처리기만 는다(R-12) |
| **PF-8** | **비회원 주문의 가림.** `user_id IS NULL` 인 주문의 P-502 응답은 grant 를 어디서 얻었든(주문 직후·비회원 조회) 가린다: 이름은 첫 글자 + 나머지 글자 수만큼 `*`(한 글자면 `*`), 전화(숫자 8~15)는 앞 3 + `*`(길이 − 7개) + 뒤 4, 이메일은 로컬의 첫 글자 + `***@` + 도메인, 주소1은 공백으로 나눈 앞 두 낱말 + ` ***`(두 낱말 이하면 그대로), `postcode`·`address2`·`delivery_memo` 는 null(메모에 출입문 번호가 든다). 회원 본인의 주문과 A-505 는 가리지 않는다. 송장번호는 가리지 않는다(링크가 쓴다). 함수는 `OrdersController` 안의 `private static` 넷(쓰는 곳 하나) | 원문 19 P-504 「개인정보는 마스킹해 표시한다」(**규칙은 원문에 없다** — 원문 코드도 주문 화면을 가리지 않는다: `internal/app`·`internal/commerce` 의 `mask` 낱말 검색은 문자·카드 가림뿐, 확인). 주문번호 + 연락처를 아는 사람(택배 기사·가족·유출된 문자)에게 집 주소 전체가 나가지 않게. 같은 사람은 그 grant 로 P-510 구매확정도 누를 수 있다 — 흔적은 R-17. **임의값**(R-2) | 비회원에게 개인정보 칸을 아예 빼기 — 손님이 받는 곳을 확인할 길이 없다. 조회로 얻은 grant 만 가리기 — grant 의 출처를 세션에 적어야 한다 |
| **PF-9** | **A-506 — 짝 둘과 `{from, to}`.** `POST /api/admin/shop/orders/{orderNo}/transition`, `@AdminPermission(ORDER_UPDATE)`, 본문 `{from, to}`(상태 코드). 허용 짝: **`paid → preparing`, `in_transit → delivered`**. 차례: ① 짝이 둘 밖이면 422 `errors.to` 「이 화면에서 바꿀 수 없는 상태입니다」(질의 없음) ② 트랜잭션 — 주문 행 `SELECT id, status FROM orders WHERE order_no = ? FOR NO KEY UPDATE`(없거나 꼴 불량이면 404 「찾을 수 없습니다」) ③ 지금 상태 ≠ `from` 이면 **409 「주문 상태가 이미 바뀌었습니다. 새로 고친 뒤 다시 확인하세요」** ④ `OrderStatus.move(id, from, to)` ⑤ `to = delivered` 면 같은 트랜잭션에 `UPDATE orders SET delivered_at = now() WHERE id = ?`(PF-14) ⑥ `recordInTx(ORDER_TRANSITION)`(PF-21) ⑦ 204. 재인증 없음 | 원문 19 A-506(「상태머신이 허용한 전이만」·「A-506 이 주체가 아닌 전이」 거부·「동시 전이 두 건 — 하나만」·「동시 전이 패배 409」), 원문 13 A-506 「드롭다운에 모든 상태를 나열하고 서버에서 안 막는 구현이 가장 흔한 실수」, 원문 15 5.3-1 재인증 표에 A-506·A-510 이 없다(확인) | `to` 만 받기(첫 판) — 진 쪽이 잠금 뒤 `preparing → preparing` 을 보게 되어 409 가 아니라 422 가 되고, 낡은 화면에서 누른 단추를 가를 수 없다. 상태표 25쌍을 그대로 — 3-G·3-H 의 권한 분리(`order.cancel`·`order.refund`·`order.return`)가 무의미해진다(원문 19). 잠금 없이 `move` 의 비교-교환만 — 그것만으로도 하나만 이기지만, 3-D 이후 모든 전이 경로가 「주문 행 잠금 → 다시 보기 → 전이」 차례다(3-E 2.7) |
| **PF-10** | **`preparing → in_transit` 은 A-510 송장 저장만 일으킨다(R-3).** A-506 은 그 짝을 받지 않는다(PF-9 ① 422). 송장 없는 배송중이 없다 — P-505(배송 칸)가 배송중 이후에는 늘 무엇을 보인다. **원문은 두 화면을 모두 주체로 둔다**: A-506 표(19:3433-3438 「배송준비 → 배송중」, 상태표 14:149 `배송준비 --> 배송중: A-506`)와 A-510(13:530-531 「입력하면 주문 상태가 배송중으로 전이될 수 있다」, 19:3689 「(동반되는 상태 전이) — A-506 과 같은 상태머신 함수」). 14:200 「피킹을 전이 주체로 만들면 같은 전이를 일으키는 화면이 셋이 된다」도 둘을 이미 센 문장이다. 그리고 19:3465 「송장 없이 배송중으로 전이 — **미확정**」. 3-F 는 이 미확정을 **엄격한 쪽(송장이 먼저)** 으로 닫아 주체를 A-510 하나로 줄인다 | 원문 13·14·19 위 줄들(확인), 원문 19 A-510 「이 화면이 A-506 의 우회로가 되면 안 된다」 — 같은 상태머신 함수(`move`)를 지난다 | 원문대로 둘 다 — 송장 없는 배송중이 생겨 P-505 가 비고, 같은 전이의 입구가 둘이다. 원문 코드(`RecordShipment` 「상태를 함께 옮기지 않는다」, 확인)대로 A-506 만 옮기고 A-510 은 기록만 — 관리자가 두 번 누르고 송장 없는 배송중이 생긴다. **원문이 연 두 입구 가운데 하나를 닫으므로 사용자 확인 전**(R-3) |
| **PF-11** | **A-510 — 첫 입력과 수정.** `POST /api/admin/shop/orders/{orderNo}/shipment`, `@AdminPermission(ORDER_UPDATE)`, 본문 `{from, carrier, tracking_no}`. 칸: `carrier` 는 `Carrier` 코드(아니면 422 `errors.carrier` 「지원하지 않는 택배사입니다」), `tracking_no` 는 앞뒤 공백을 뗀 뒤 `^[0-9A-Za-z-]{1,64}$`(아니면 422 `errors.tracking_no` 「영문·숫자·- 만 64자까지 쓸 수 있습니다」), `from` 은 `preparing`(첫 입력)·`in_transit`(수정)만(아니면 422 `errors.from`). **본문에 `status` 칸이 실려 오면 값과 무관하게 422 `errors.status` 「상태는 이 화면에서 정하지 않습니다」**(입력 레코드에 그 칸을 두고 null 이 아니면 거부 — 3-A2 의 재고 절대값 칸과 같은 꼴, `VariantsController.java:180-181`, 확인). 트랜잭션: 주문 행 잠금(404) → 지금 상태 ≠ `from` 이면 409(PF-9 와 같은 몸) → **`from = preparing`**: `INSERT INTO shipments (order_id, carrier, tracking_no)`(kind 기본 `initial`) + `move(preparing, in_transit)` + 기록 「`<코드> ****<끝 4자> (preparing → in_transit)`」. **`from = in_transit`**: `UPDATE shipments SET carrier = ?, tracking_no = ?, updated_at = now() WHERE order_id = ? AND kind = 'initial'` — 1행이어야 한다(0행이면 `IllegalStateException` 500 — 배송중인데 송장이 없는 행은 SQL 로만 생긴다) + 기록 「`<코드> ****<끝 4자> 수정`」. 둘 다 204. **수정은 배송중에서만**이다(R-5). 발송 시각은 받지 않는다 — `shipped_at` 은 첫 입력의 서버 시각이고 수정해도 그대로다. 받지 않는 칸: 상태·추적 URL·받는 곳·배송비(원문 19). 최초 송장 둘(23505 `shipments_order_initial_key`)은 잠금 뒤라 닿지 않는다 — 닿으면 500(구조의 둑) | 원문 19 A-510(허용 목록 밖 422·「상태를 직접 지정하는 필드 — 무시가 아니라 거부」·「이 화면이 A-506 의 우회로가 되면 안 된다」·「배송준비 → 배송중만」), 원문 30 `tracking_no` 64자. 같은 주문에 두 관리자가 동시에 첫 송장을 넣으면 진 쪽은 `from = preparing` 인데 배송중을 보고 409 다 — 앞사람의 송장을 덮어쓰지 않는다 | 첫 입력과 수정을 `from` 없이 상태로 가르기 — 동시 첫 입력의 진 쪽이 「수정」으로 읽혀 앞사람 송장을 조용히 덮는다. 배송완료 뒤 정정 허용 — 원문 「미확정」을 넓게 열 까닭이 없다(배송이 끝났다). 발송 시각 입력(원문) — 「미래 시각 허용 미확정」을 정해야 하는 칸이 표시에만 쓰인다. 송장의 `-`·공백을 떼고 저장 — 택배사 페이지가 어느 꼴을 받는지 모른다(미확인), 친 그대로 둔다 |
| **PF-12** | **택배사 목록 `Carrier`(enum, `commerce.orderview`).** 칸: 코드·이름·조회 주소 틀(`https://` 로 시작하는 상수, 송장번호는 `URLEncoder.encode(…, UTF-8)` 로 넣는다 — `[0-9A-Za-z-]` 는 그대로다, 8절 6). 처음 목록은 2.3 의 여섯이다(`etc` 「기타」는 링크 없음). **주소 틀은 기억에서 옮긴 것이고 이 저장소에서 열어 보지 않았다(미확인 — 외부 호출 금지)** — 운영 전에 사람이 실제 송장으로 한 번씩 연다(7.5, 사용자 몫). DB 는 코드의 꼴만 본다(PF-13). 목록에서 빠진 코드가 DB 에 있으면 `carrier_name` 은 코드 글자, `tracking_url` 은 null. 화면은 서버가 준 주소를 `linkHref` 로 한 번 더 거른다(http·https 만 — 확인 `shared/lib/linkHref.ts`) | 원문 13 A-510 「택배사 목록은 허용 목록으로 제한」, 원문 19 A-510 「배송 추적 URL — 받으면 임의 URL 을 구매자에게 노출하는 경로, 서버가 조립」, 원문 50 「택배사 API 연동 하지 않는다 — 조회 페이지 링크만」. `orderview` 에 두는 까닭: A-505(두 모드)·P-502·A-510 이 함께 쓴다 — enum 은 빈이 아니라 어느 모드에서나 읽힌다 | 설정 화면에서 고치는 목록 — 관리자가 임의 주소를 손님에게 보이는 길이 다시 열린다. 자유 글자(원문 코드) — 링크를 만들 수 없다. DB `CHECK (carrier IN …)` — 택배사 하나 더하는 데 마이그레이션 |
| **PF-13** | **`shipments`(V26, 4절).** 원문 30 그대로에서 `return_id` 만 뺀다 — 3-H 가 `returns` 와 함께 더한다(3-D PD-17 이 `refunded_amount`·`return_id` 를 미룬 것과 같은 판단). `kind` 는 값 둘(`initial`·`exchange`)을 지금 두고(V24 `payments.kind` 선례 — 확인), 짝 CHECK `(kind = 'exchange') = (return_id IS NOT NULL)` 와 교환 부분 UNIQUE 는 3-H. 3-F 는 `initial` 만 쓴다. 최초 발송은 주문당 하나(부분 UNIQUE), `order_id` 일반 색인(P-502·A-505 읽기). 지우지 않고(트리거), 고칠 수 있는 칸은 `carrier`·`tracking_no`·`updated_at` 뿐이다. `carrier` CHECK 는 꼴(`^[a-z][a-z0-9_]{0,31}$` — `payments.pg` 와 같은 꼴), `tracking_no` CHECK 는 PF-11 과 같은 글자 | 원문 30 `shipments`(「`order_id` 에 UNIQUE 를 걸지 않는다 — 교환 복귀 흐름」·부분 유니크 둘), 원문 30 「돈·재고 불변식」의 지우기 거부 트리거 | 3-F 는 `kind` 없이 `UNIQUE (order_id)` — 3-H 가 UNIQUE 를 지우고 칸을 더하는 마이그레이션이 생긴다 |
| **PF-14** | **`orders.delivered_at` — A-506 의 `in_transit → delivered` 에서만 적는다.** V26 이 칸(NULL 허용)을 더한다. A-506 트랜잭션의 둘째 문장(`move` 뒤)이 `now()`(= 그 트랜잭션의 `updated_at` 과 같은 시각)를 적는다. **`OrderStatus.move` 는 바꾸지 않는다** — 다른 길로 `delivered` 에 들어오는 것(3-H 의 반품 거부·교환 거부·부분 반품 정산·교환 재배송 도착)은 이 칸을 건드리지 않고, 다시 적을지는 3-H 가 정한다(R-6). 채워 넣을 옛 행이 없다: `move` 호출처 다섯이 모두 결제 상태다(`PaymentLedger.java:132·134·169`, `PaymentController.java:469`, `PaymentExpiry.java:88` — 확인). CHECK(「`delivered` 면 칸이 있다」)는 두지 않는다 — `SiteTypeApiTest` 가 상태마다 한 행을 SQL 로 넣는다(3-C P3C-15, 확인) — 바뀌는 시험만 는다. `orders_no_update_cols` 목록 밖이다(`V23__orders.sql:100-103` 주석이 이 칸을 이름 댔다, 확인) | 원문 30 「`delivered_at` 이 필요한 이유 — 반품 기간·자동 확정이 전부 `배송완료` 전이 시각 기준, 작업 로그는 운영 데이터가 아니다」 | `move` 가 `to = delivered` 면 늘 적기(첫 판) — 반품이 거부되어 돌아올 때마다 시계가 다시 걸려 손님이 반품·자동 확정 기한을 늘린다(검토 지적). `COALESCE(delivered_at, now())` — 교환 재배송 뒤 시계를 다시 걸지 말지를 3-F 가 미리 정한다 |
| **PF-15** | **P-510 구매확정.** `POST /api/shop/orders/{orderNo}/confirm`, `@PublicApi`, 본문 없음. 트랜잭션: PF-5 술어 + `FOR NO KEY UPDATE`(없으면 404) → 지금 상태가 `confirmed` 면 409 「이미 구매확정된 주문입니다」, `delivered` 가 아니면 409 「배송이 완료된 주문만 확정할 수 있습니다」 → `move(delivered, confirmed)` → 204. 되돌릴 수 없다는 확인은 화면의 확인 대화(`ConfirmButton`)가 한다. 비회원 grant 로도 확정할 수 있다. 작업 로그 없음(PF-21). 자동 확정과 겹치면 늦은 쪽이 잠금 뒤 `confirmed` 를 보고 409 다 | 원문 19 P-510(남의·없는 주문 같은 404, 「중복 제출 — 상태 전이 검사에서」, 「주문 행을 잠그고 전이」), 원문 12 P-510 「확인 단계를 둔다」 | 원문의 `confirm` 체크 칸(미체크 400) — SPA 에서 확인은 대화가 맡고, 칸은 늘 같은 값을 보내는 형식이 된다. 원문의 422 — 409 로 맞춘다(R-10) |
| **PF-16** | **자동 구매확정 `AutoConfirm`.** `PaymentExpiry` 꼴(데몬 스레드 하나 `auto-confirm`, `scheduleWithFixedDelay` 1분, `DisposableBean` — 확인). 회차마다 `PolicyController.autoConfirmDays(jdbc)`(PF-17)를 읽는다 — 값이 깨졌으면 그 회차를 통째로 건너뛰고 WARN 한 줄(확정은 환불·반품 길을 닫으므로 늦게 확정하는 쪽이 안전하다). 고르기(잠금 없음): `SELECT id FROM orders WHERE status = 'delivered' AND delivered_at <= clock_timestamp() - ? * interval '1 day' ORDER BY delivered_at, id LIMIT 100`. 주문마다 따로 트랜잭션: **같은 술어(상태 + 시각)** 로 `… FOR NO KEY UPDATE` → 0행이면 끝 → `move(delivered, confirmed)`. 시각까지 다시 보는 까닭: 고른 뒤 잠그기 전에 다른 경로(3-H)가 상태·시각을 바꿀 수 있다. 한 건의 예외는 삼키고 다음으로(클래스 이름만 WARN — `PaymentExpiry` 와 같다). `ponytail:` 늘 실패하는 행이 100건이면 `delivered_at` 차례의 앞줄을 채워 뒤가 굶는다 — `PaymentExpiry` 와 같은 한계, 보이면 확인 시각 칸을 더한다(3-E `DepositExpiry` 꼴). 재기동 안전: 사건이 아니라 조건으로 고르므로 놓친 회차는 다음 회차가 줍고, 이미 확정된 행은 술어에 걸리지 않는다. `delivered_at IS NULL` 인 `delivered` 행은 고르지 않는다(SQL 로 만든 행뿐 — 전환 검사의 미완결로 남는다). 작업 로그 없음(PF-21) | NFR-103(같은 JVM 스케줄러), 원문 GAP-20(「`orders_delivered_idx` 는 아직 없는 자동 구매확정 잡의 것」)·GAP-32(「자동 구매확정도 같은 모양 — 화살표는 있고 일으키는 코드가 없다」), 원문 19 P-510 「배송완료 후 8일」, 원문 13:69-74(배송완료는 미완결 — 자동 확정이 유한 시간 안에 빼낸다), 3-D PD-21·3-E PE-14 꼴 | `@Scheduled` — 이 저장소의 만료 작업 셋이 쓰지 않는 장치(활성화 애너테이션·스레드 풀이 따로 생긴다). 하루 한 번 — 1분이어도 부분 색인 질의 하나이고 확정 시각이 하루까지 늦지 않다. 고른 술어를 잠금에서 다시 보지 않기 — 낡은 판으로 확정한다(변이 V15) |
| **PF-17** | **A-512 자동 확정 칸.** 설정 키 `order.auto_confirm_days`, 정수 **8~90, 기본 8**(행 없음). `PolicyInput` 의 셋째 칸 `order_auto_confirm_days` 는 **빠지면 그대로**다(기존 두 칸은 필수 그대로 — 기존 호출·시험이 깨지지 않게). 값 검사는 배송 칸과 같은 숫자 꼴 규칙(정수만 — `Money.priceError` 꼴, 1.5 거부). 저장은 같은 트랜잭션·바뀐 키만 `settings.update` 기록(3-C 꼴). `GET` 은 칸 셋을 돌려준다. 읽기 `autoConfirmDays(jdbc)` 는 `shipping(jdbc)` 처럼 깨진 값이면 던진다(GET 은 500 — 3-C 독립 검토 M-13 과 같은 규칙, `AutoConfirm` 은 잡아서 건너뛴다). **하한 8 은 원문 13 A-512 「반품 기간보다 커야 한다」를 3-H 전의 반품 기간 기본값(7일)으로 대신한 것이다 — 교차 검사(자동 확정 > 반품 기간)는 반품 기간 칸을 더하는 3-H 가 한다.** 상한 90 은 임의값(배송완료 주문이 cms 전환을 그만큼 막는다 — 3-C C-21) | 원문 13 A-512(구매확정 자동 전환 기간 기본 8일·「반품 기간보다 커야 한다. 같거나 짧으면 거부」), 원문 14 「자동 구매확정은 A-512 가 정한다」, 개요 W3-35 「칸을 쓰는 단계마다 — 3-F 자동 확정」, `PolicyController` 주석 「3-F·3-H 가 같은 화면·API 에 칸을 더한다」(확인) | 하한 1 — 3-H 가 반품 기간 7일을 더하는 순간 저장된 값이 규칙을 어긴다. 필수 칸 — `PolicyApiTest`·`PolicyPage.test`·E2E 둘의 저장 본문이 모두 바뀐다. 별도 API — 같은 화면이 두 번 저장한다 |
| **PF-18** | **FR-712 기간 — 코어 `shared/Period` 하나.** `Period.read(String from, String to, ZoneId zone, Map<String, String> errors)` → 반열린 구간 `[시작, 끝)` 의 `OffsetDateTime` 둘(빈 쪽은 null = 열림). 날짜는 `yyyy-MM-dd`(`LocalDate.parse`), 아니면 `errors.from`·`errors.to` 「날짜 꼴이 아닙니다」. 시작 > 종료면 `errors.from` 「시작일이 종료일보다 늦습니다」(원문 0.6 문구). 둘 다 그날을 포함한다: `시작.atStartOfDay(zone) ≤ t < (종료+1).atStartOfDay(zone)`(3-E A-508 과 같은 호출 — `ReconcileController.java:191-193`, 확인). **A-504·A-601·A-603 은 기본 기간 없음·상한 없음**(원문 0.6 — 목록은 쪽으로 나뉘고 외부 호출이 없다). zone 은 처리기의 `volatile Clock clock = Clock.systemDefaultZone()` 의 zone 이다(3-E 꼴 — 시험이 고정 시계로 바꾼다, `ReconcileController.java:131`, 확인). 응답에 받은 `from`·`to` 를 되싣는다. **A-508 은 고치지 않는다**(기본 1주·상한 31일·빈 쪽 채우기가 달라 같은 함수로 접으면 갈래가 생기고 3-E 시험을 건드린다). A-601 은 기간 칸만 더한다 — OFFSET 쪽 나누기·쪽 100·합계(`total`) 칸은 그대로이고, **`total` 도 목록과 같은 기간 술어로 센다**(기간을 걸었는데 합계가 전체면 「다음」 판정·쪽 수가 틀린다)(`OplogController` 의 `ponytail:` 「기간 조회가 오면 커서로 바꾼다」는 미룬다 — 기간이 깊은 쪽을 줄인다, R-9·12.3 Ruling 4). **원문 GAP-34**: 시험은 서울 시계로 경계를 보고, 따로 「각 처리기의 기본 시계 zone = `ZoneId.systemDefault()`」를 단언한다 — 고정 시계만 보면 운영 배선(시스템 시간대)을 물지 못한 원문 그대로가 된다 | 원문 19 0.6(대상 넷·기준 칼럼·포함·서버 시간대·기본 없음·상한은 A-508 만), CQ22 (가), 원문 85 GAP-34(「시험이 `time.Local` 배선을 물지 못했다」), 3-E R-12·11절(A-603 기간은 3-F, 확인) | 처리기마다 따로 — 같은 판정이 셋. 설정 파일·A-201 의 시간대 칸(CQ22 (나)·(다)) — 사용자 답이 (가)다 |
| **PF-19** | **A-504 주문 목록.** `GET /api/admin/shop/orders?status=&from=&to=&page=`, `@AdminPermission(ORDER_VIEW)`. `status` 는 16 코드 가운데 하나(아니면 422 `errors.status`, 빈 값은 조건 없음). 쪽 20, `LIMIT 21 OFFSET ?`, `page` 는 1 이상 정수(아니면 422 `errors.page`), **상한 없음** — `OFFSET` 은 `(page − 1) × 20` 을 `long` 으로 셈한다(int 곱은 큰 번호에서 넘친다 — `OplogController` 와 같은 주석). 차례 `created_at DESC, id DESC`. 칸: `order_no, status, created_at, total_amount, receiver_name, member(user_id 가 있는가), first_item_name, item_count` — 연락처·주소는 싣지 않는다. 기준 시각은 `orders.created_at`(원문 0.6). 색인: 상태 있음은 `orders_status_created_idx`(V24, 확인), 상태 없음은 V26 `orders_created_idx (created_at, id)` | 원문 13 A-504(「서버가 20건씩」·「다음 링크는 다음 쪽이 있을 때만」·상태 필터·기간·「21번째 주문부터는 주소를 직접 쳐야 닿았다」), FR-706, 원문 15 SC-4 2·3·4항 | 주문번호 검색 — 원문에 없다, A-505 주소로 연다(쓰임이 보이면 그때). 받는 사람 이름도 빼기 — 운영자가 목록에서 주문을 알아볼 열쇠가 번호뿐이 된다 |
| **PF-20** | **A-505 주문 상세.** `GET /api/admin/shop/orders/{orderNo}`, `@AdminPermission(ORDER_VIEW)`. P-502 의 칸 전부(가리지 않음) + `updated_at`·`member` + 결제 행 목록(`kind, status, amount, payment_key_head(앞 네 글자), approved_at, created_at` — 원문·`secret` 없음) + 송장 + **`carriers: [{code, name}]`(A-510 택배사 고르기의 선택지 — `Carrier` 목록 그대로, 화면은 목록을 따로 두지 않는다)**. **PG 응답 원문은 싣지 않는다** — 원문은 A-508·A-603(`payment.view`)에서 본다(R-13). 꼴 불량·없는 번호는 404. 화면은 상태가 `paid` 일 때 「발송 전에 결제 목록에서 차이가 없는지 확인하세요」 한 줄과 A-508 링크(`payment.view` 가 있을 때)를 보인다 — **PG 조회를 부르지 않는다**(3-E PE-21 이 3-F 발송 화면에 넘긴 운영 절차, 확인) | 원문 13 A-504·A-505 「`payment.view` 없이는 PG 응답 원문을 표시하지 않는다」, 3-E PE-21, 3-D 5절 「결제 키는 앞 네 글자」 | 권한에 따라 원문을 싣기 — 같은 응답이 권한으로 갈린다. A-505 에서 PG 조회 — 3-E A-508 의 관리자 한도·예산을 다시 만든다 |
| **PF-21** | **작업 로그.** 남기는 것: A-506 성공 `order.transition`(대상 `order`, `target_id` 주문번호, 요약 `paid → preparing`), A-510 성공 `order.shipment`(요약 `cj ****5678 (preparing → in_transit)`·`cj ****5678 수정`) — 둘 다 **`recordInTx`(같은 트랜잭션 — 기록이 실패하면 전이·송장도 되돌린다)**. 송장번호는 끝 4자만 싣는다(`log.view` 는 `order.view` 가 없는 사람에게도 줄 수 있다 — 원문 13 「송장번호는 개인정보 조회 열쇠」). 남기지 않는 것: 거부(404·409·422 — 이 저장소의 `*_DENIED` 는 권한·최고 관리자 거부에만 쓴다, 3-E PE-19 와 같은 판단), P-510(손님 동작 — 주문 생성·결제도 남기지 않는다), 자동 확정(시스템 — 결제대기 만료·입금 기한도 남기지 않는다). `ponytail:` 구매확정의 주체(손님·자동)는 어디에도 남지 않는다 — 분쟁에서 필요해지면 그때 `orders` 칸 하나 | 원문 15 7절 「주문 상태 전이」·「송장」, 원문 19 A-506·A-510 「남김」, CQ13 (가), 지시문 「전이·송장은 같은 트랜잭션」 | 원문의 거부 기록(422·409 「남김」) — 진 쪽 409 는 정상 경쟁이고, 짝 밖 422 는 화면이 보내지 않는 값이다. 시스템 주체 기록(`recordSystem`) — 매분 최대 100줄이 A-601 을 채운다 |
| **PF-22** | **「cms + 주문 있음」 모드.** ① `SiteMode` 에 `CMS_ORDERS`. `key()` 는 `cms` 다(유형 글자는 그대로 — `/api/site` 의 `type` 과 `SiteTypeController.java:117` 의 「같은 유형이면 재기동 없음」이 그대로다). ② **읽기 두 단계**: `site.type` 을 먼저 읽어 `shop` 이면 SHOP. 아니면 `SELECT EXISTS (SELECT 1 FROM orders)` — 참이면 CMS_ORDERS, 거짓이거나 42P01(`orders` 없음 — V23 전 DB)이면 CMS. **두 질의를 한 문장으로 합치지 않는다** — 모드 읽기는 Flyway 보다 먼저라(`Launcher.java:100-103`, 확인) V20~V22 의 shop DB 는 `orders` 가 없고, 합친 문장의 42P01 이 SHOP 을 CMS 로 떨어뜨린다. ③ `Launcher`: CMS_ORDERS 면 소스가 `RunningApplication` + `OrderViewModule`. ④ `OrderViewModule` = `@Configuration @ComponentScan("dev.ondolithj.commerce.orderview")`. shop 에서는 `CommerceModule` 의 스캔이 같은 패키지를 이미 덮는다(겹침이 문제없는지 8절 1). ⑤ orderview 의 빈은 코어 빈(`JdbcClient`·`TransactionTemplate` 등)만 받는다 — `PaymentSettings` 나 `commerce.order` 의 빈을 받으면 CMS_ORDERS 기동이 실패하고 P3F-15 가 잡는다. 클래스(`OrderStatus`·`Carrier` enum)를 import 하는 것은 된다. orderview 소스에도 `SiteMode`·`site.type` 글자가 없다(`GatingTest` P3A1_3). ⑥ `GuardCheck`: 기존 `checkCommerce(mappings, cms)` 는 **시그니처 그대로** `cms = (모드 == CMS)` 로 부른다. CMS_ORDERS 면 새 `checkOrderView(mappings)` 를 더한다 — commerce 처리기는 모두 `dev.ondolithj.commerce.orderview` 패키지(정확히 — 하위 패키지 없음)이고 **매핑의 메서드 집합이 정확히 {GET}** 이어야 한다(메서드 없는 `@RequestMapping` — 모든 메서드를 받는다 — 도 거부). INFO 접기 조건(`GuardCheck.java:86-87`, 확인)은 `모드 == CMS \|\| 모드 == CMS_ORDERS` 로 넓힌다(설치 컨텍스트는 `siteMode` 빈이 없어 null — `!= SHOP` 으로 쓰면 설치 컨텍스트가 접힌다) — CMS_ORDERS 의 미사용 쇼핑몰 키도 WARN 이 아니라 INFO 한 줄이다(`order.view` 는 A-504 가 써서 그 줄에 없다). ⑦ `/api/site` 에 `order_view`(SHOP·CMS_ORDERS 에서 참) 한 칸 — 관리자 셸이 「주문」 메뉴·라우트를 이 값으로 연다. ⑧ 미완결 주문이 있으면 cms 로 못 가므로(3-C C-21, 확인) CMS_ORDERS 의 주문은 모두 종료 상태다 — A-506·A-510 이 없어도 바꿀 것이 없다. 주문은 지울 수 없으니(V23 트리거) 한 번 CMS_ORDERS 면 계속 CMS_ORDERS 다(cms → shop → cms 로 돌아와도). **결제하지 않고 끝난 주문(`payment_failed`)뿐이어도 CMS_ORDERS 다** — 「주문 있음」은 행이 있는가이고 상태를 가리지 않는다(원문 13:64 「주문 데이터가 있는 상태」) | 원문 11:42·13:64 「주문 있음이면 A-504·A-505 는 남긴다 — 정산·분쟁 대응」, 원문 19 A-5xx 머리(「A-5xx 의 상태 변경 화면은 전환과 함께 내려간다」), 원문 GAP-10 ①(「트리가 shop 불리언 하나로 조립되어 그 모드가 없다」), 3-A1 R-2·10절 「3-F: cms + 주문 있음 때 A-504·A-505 를 담을 둘째 등록 단위」(확인), 3-A1 A1-1 「패키지가 표시다」 | 처리기를 코어 패키지·`/api/admin/orders` 에 늘 — 주문 없는 cms 에도 경로가 생긴다(FR-710 「숨기는 것이 아니라 존재하지 않는다」). 처리기마다 조건 애너테이션 — A1-1 이 버린 길. `checkCommerce` 를 모드 인자로 바꾸기 — 기존 `GuardCheckTest` 여덟 호출이 바뀐다. 모드를 `/api/me` 에 — 모드는 사이트의 사실이다. 대가: 공개 응답에 「주문이 남은 cms」 한 비트가 실린다(R-8) |
| **PF-23** | **권한.** V26 이 `order.view`(설명 「주문 목록·상세를 본다」)를 심고 operator 에 준다. **`order.update` 는 V25 가 이미 심고 operator 에 줬다**(`V25__webhooks.sql:43·45`, 확인) — 다시 INSERT 하지 않는다(키 UNIQUE 위반으로 마이그레이션이 깨진다). 설명만 「주문 상태를 바꾸고 송장을 입력한다(결제 목록의 PG 결과로 반영 포함)」로 고친다(지금 설명은 「3-E 는 …」이다). `Permission.ORDER_VIEW("order.view", false, false, true)` — 쇼핑몰 전용 표지(cms 에서 INFO 로 접힌다). A-504·A-505 는 `order.view`, A-506·A-510 은 `order.update`(원문 19 「단일」). `order.update` 만 있는 관리자는 상세를 열 수 없다(A-505 GET 403) — 단추는 상세 안에 있다(원문과 같다). 편집자(editor)에게는 주지 않는다 | 원문 13 A-504 「`order.view` 는 전체 주문 조회 권한이며 편집자에게 주지 않는다」, 원문 15 2.5(operator 전역), CQ15 (가), 3-C C-22 | `order.update` 에 `order.view` 를 묶기 — 권한 표가 코드 밖 규칙을 갖는다 |
| **PF-24** | **한도 칸 둘.** `RateLimitProperties` 에 `guestLookupIp`(기본 5, 분당)·`guestLookupOrderPerHour`(기본 3) — 사내망처럼 IP 가 뭉치는 곳을 위해 바꿀 수 있다(그 레코드의 주석 그대로). `ponytail:` IP 는 `ClientIp`(원격 주소)라 프록시 뒤에서는 사이트 전체가 분당 5 다(D86 1.12 — Phase 4 필수, 3-C R-6·사용자 답 4 와 같은 한계). 주문번호 한도는 그 번호를 아는 남이 세 번 틀려 진짜 손님의 조회를 한 시간 막을 수 있다 — 받아들인다(R-15). **남는 위험 하나 더**: 꼴 검사가 지어낸 글자는 막지만 꼴이 맞는 무작위 번호는 시간 창의 키 1만 개를 채울 수 있다 — IP 당 시간 300(분당 5 × 60)이라 프록시 없는 배포에서 IP 약 34개가 필요하고, 차면 제한기가 닫힌 쪽이라 모든 비회원 조회가 창이 끝날 때까지(최대 한 시간) 429 다. 프록시 뒤에서는 IP 한도가 사이트 전체 시간 300 이라 닿지 않는다(R-15) | 원문 19 P-504, `RateLimitProperties.java`(확인), `RateLimiter`(키 상한에 닿으면 새 키를 막는다 — 확인) | 성공은 세지 않기 — 셈이 대조 결과에 기대어 응답 시각이 갈린다(성공·실패가 같은 길을 지나게) |
| **PF-25** | **V26 하나로 끝난다.** `V26__shipments.sql`: `orders.delivered_at`, 색인 둘(`orders_delivered_idx` 부분·`orders_created_idx`), `shipments`·색인 둘·트리거 둘, 권한 시드·설명. **상태 CHECK 는 16개를 이미 갖는다**(`orders_status_check` — V23, 확인) — 값을 더하지 않는다. **기존 트리거와 부딪히지 않는다**: `orders_no_update_cols` 는 `id, order_no, user_id, 금액 넷, created_at` 만 막는다(`V23__orders.sql:101-103`, 확인) — `status`·`updated_at`·`delivered_at` 은 목록 밖이다. 3-F 는 `orders` 의 다른 칸을 고치지 않는다(받는 곳 고치기는 원문이 거부 — PF-11) | 개요 3-F 「마이그레이션 후보 V26」, 3-C C-3 「`delivered_at` 은 3-F 가 더한다」(`V23__orders.sql:2`, 확인) | 마이그레이션 둘(칸·표) — 한 단계에 하나인 관례(V20~V25) |
| **PF-26** | **바닥글·띠.** `SiteFooter` 에 `shop` 값 하나 — 참이면 「비회원 주문 조회」(`/orders/guest`) 링크 한 줄(1-C4 스펙이 넘긴 것 — 개요 5.2, 확인). `PublicShell` 이 `site.type === "shop"` 을 넘긴다. `ShopBar` 에 「주문 조회」(`/orders`) 링크. 공개 `index` 묶음에는 링크 한 줄과 라우트 셋만 든다(화면은 storefront chunk). 주소 `/orders` 는 페이지 예약어다(`reserved-slugs.txt`, 확인) — `/:slug` 와 부딪히지 않는다 | 원문 13 「바닥글」, 1-C4 스펙 14·252줄(개요 5.2 「바닥글의 비회원 주문 조회 줄 → 3-F」) | 링크를 늘 — cms 에도 커머스 흔적(FR-710) |
| **PF-27** | **화면.** storefront chunk: `OrderList`(P-501 — 로그인 안 했으면 「로그인」·「비회원 주문 조회」 링크), `OrderDetail`(P-502 + 배송 칸 + P-510 단추 — `ConfirmButton`, 이미 `CartPage` 가 쓴다, 확인), `GuestLookup`(P-503). 관리 shop chunk: `OrdersPage`(A-504), `OrderPage`(A-505 + A-506 단추 둘 + A-510 칸). 공용: `shared/lib/orderStatus.ts`(16 코드의 이름 — 원문 14 이름 그대로), `shared/ui/PeriodFilter.tsx`(날짜 칸 둘·빠른 단추 셋·조회 — A-504·A-601·A-603. 빠른 단추는 **1주(7일)·1개월(30일)·3개월(90일)** — 3-E A-508 의 `daysAgo` 꼴. A-508 화면은 고치지 않는다). 상태를 바꾸는 단추·칸은 `site.type === "shop"` 일 때만 그린다(CMS_ORDERS 의 A-505 는 읽기만 — 서버에 그 경로가 없다). 관리 화면 표: `shop/orders`(메뉴 「주문」, `order.view`)·`shop/orders/:orderNo` — 새 표지 `orders: true` 는 `site.order_view` 로 연다(`shop: true` 는 `site.type` 으로 그대로) | 3-A1 A1-14·3-B B-15(lazy chunk — 확인), 원문 19 0.6(브라우저 기본 날짜 선택기 — 라이브러리 없음) | 원문의 달력 달 빼기·말일 고정(3/31 − 1개월 = 2/28) — 이 저장소의 A-508 이 이미 날 수다(R-9). 상태 이름을 서버 응답에 — 같은 이름을 두 chunk 가 쓴다 |

---

## 2. 동작

처리기는 `TransactionTemplate` 을 쓴다(기록기를 부르므로 `@Transactional` 을 달지 않는다 — 3-C·3-E 꼴). 시각은 DB 시계다(`now()`·`clock_timestamp()`). 하루 경계만 앱 시계의 zone 이다(PF-18).

### 2.1 3-F 가 일으키는 전이 — 다섯뿐

| from | to | 누가 | 경로 | 같은 트랜잭션에 더 |
|---|---|---|---|---|
| `paid` | `preparing` | 관리자(`order.update`) | A-506 `{from: paid, to: preparing}` | 작업 로그 |
| `preparing` | `in_transit` | 관리자(`order.update`) | A-510 첫 입력 `{from: preparing, …}` | `shipments` INSERT, 작업 로그 |
| `in_transit` | `delivered` | 관리자(`order.update`) | A-506 `{from: in_transit, to: delivered}` | `delivered_at = now()`, 작업 로그 |
| `delivered` | `confirmed` | 손님(본인·grant) | P-510 | — |
| `delivered` | `confirmed` | 시스템 | `AutoConfirm`(배송완료 + N일) | — |

- 모두 `OrderStatus.move`(비교-교환 한 문장)를 지난다. 표(`OrderStatus.next`)에 있지만 3-F 가 일으키지 않는 짝: `paid`·`preparing → cancelled`, `in_transit`·`delivered → refunded`(3-G), `delivered → return_requested`·`exchange_requested` 와 그 뒤(3-H), **`exchange_shipped → delivered`(원문 GAP-32 — 3-H)**. A-506 에 이 짝을 보내면 422 다(PF-9 ①).
- 재고·돈은 건드리지 않는다 — 다섯 전이 모두 상품·조합·결제 행을 잠그지도 쓰지도 않는다.

### 2.2 비회원 조회(P-504)

1. 본문 읽기(JSON 이 아니면 Spring 이 400 — 처리기 전).
2. IP 한도(분당 5) — 넘으면 429 `Retry-After`. 세션 읽기·만들기 없음.
3. 주문번호(공백 떼기·대문자)와 연락처(이메일·전화 판정)의 꼴. 아니면 404 한 몸.
4. 주문번호 한도(시간당 3) — 넘으면 429.
5. 대조 한 문장(PF-2). 0행이면 404 한 몸.
6. 1행이면 `moveSession(request, id)` — 새 세션 id, 속성 복사, grant 에 id(같은 id 는 뒤로 옮김, 최근 10개).
7. 200 `{order_no}`.

- 3~5 의 실패는 응답이 같고 세션을 만들지 않는다. 2·4 의 429 는 `ApiErrors.tooMany`(확인)의 몸이다.
- 같은 세션에서 다른 주문을 조회하면 grant 에 둘째 id 가 더해진다 — 각 주문은 그 번호·연락처를 안 사람만 얻는다. P-501 목록에는 닿지 않는다.

### 2.3 택배사 목록(PF-12 — 주소 틀은 미확인)

| 코드 | 이름 | 조회 주소 틀(`{n}` = URL 인코딩한 송장번호) |
|---|---|---|
| `cj` | CJ대한통운 | `https://trace.cjlogistics.com/next/tracking.html?wblNo={n}` |
| `epost` | 우체국택배 | `https://service.epost.go.kr/trace.RetrieveDomRigiTraceList.comm?sid1={n}` |
| `hanjin` | 한진택배 | `https://www.hanjin.com/kor/CMS/DeliveryMgr/WaybillResult.do?mCode=MN038&schLang=KR&wblnumText2={n}` |
| `lotte` | 롯데택배 | `https://www.lotteglogis.com/home/reservation/tracking/linkView?InvNo={n}` |
| `logen` | 로젠택배 | `https://www.ilogen.com/web/personal/trace/{n}` |
| `etc` | 기타 | 없음(링크를 그리지 않는다) |

- **이 표의 주소는 이 작업에서 열어 보지 않았다(미확인).** 기억에서 옮긴 것이라 틀렸거나 바뀌었을 수 있다. 틀린 주소의 피해는 손님이 누른 링크가 택배사의 오류 쪽으로 가는 것뿐이다(돈·개인정보 없음). 운영 전에 사람이 실제 송장 하나씩으로 연다(7.5). 틀린 줄은 enum 한 줄 고치기다.
- 목록에 없는 택배사(지역 택배·퀵·직접 전달)는 `etc` + 송장 칸에 아무 식별 글자를 쓴다. 송장 칸이 필수라 「송장 없는 배송」은 받지 않는다(R-3 의 대가).

### 2.4 A-505 의 단추(관리 화면)

| 지금 상태 | 그리는 것(`site.type === "shop"` 이고 `order.update` 가 있을 때) |
|---|---|
| `paid` | 「배송 준비로」(A-506 `paid → preparing`, 확인 대화) + 「발송 전에 결제 목록에서 차이가 없는지 확인하세요」(PF-20) |
| `preparing` | 송장 칸(택배사 고르기·송장번호) + 「발송 처리」(A-510 첫 입력) |
| `in_transit` | 송장 칸(지금 값) + 「송장 고치기」(A-510 수정) + 「배송 완료로」(A-506 `in_transit → delivered`, 확인 대화) |
| 그 밖 | 없음 |

- 409 를 받으면 알림에 서버 문구를 보이고 상세를 다시 읽는다. `order.update` 여부는 `/api/me` 의 `can` 이다 — 막는 것은 서버다.

### 2.5 잠금 순서

| 경로 | 잡는 차례 |
|---|---|
| A-506 | `orders`(한 행, `FOR NO KEY UPDATE`) — 그 뒤 쓰기는 같은 행과 `operation_logs` INSERT |
| A-510 | `orders`(한 행) → `shipments`(INSERT 또는 한 행 UPDATE) → `operation_logs` |
| P-510·`AutoConfirm` | `orders`(한 행)만 |
| P-501·P-502·P-504·A-504·A-505 | 잠금 없음(읽기) |

- 원문 19 0.5 「주문 상태 전이 직렬화 — 주문 행 잠금(A-506·A-507·A-510·A-511)」. 3-G·3-H 의 전이도 같은 행에서 줄을 선다. `shipments` 는 순서의 끝(`… → payments → shipments`)이다 — 3-F 의 어느 경로도 `shipments` 를 쥔 채 다른 표를 기다리지 않는다.
- `shipments` INSERT 의 FK 는 주문 행에 `KEY SHARE` 를 건다 — 같은 트랜잭션이 이미 `FOR NO KEY UPDATE` 를 쥐었으므로 기다림이 없다.

### 2.6 모드별로 뜨는 것

| 경로 | cms | cms + 주문 있음 | shop |
|---|---|---|---|
| P-501·P-502·P-504·P-510 | 없음(404) | 없음(404) | 있음 |
| A-504·A-505 | 없음(404) | **있음** | 있음 |
| A-506·A-510·A-512·A-508·A-603 | 없음 | 없음 | 있음 |
| P-905 웹훅 수신 `POST /api/webhooks/payment/{pg}` | 없음(404) | **없음(404)** — R-18·Ruling 6 | 있음 |
| A-601 기간 | 있음(코어) | 있음 | 있음 |
| `AutoConfirm` | 없음 | 없음(주문이 모두 종료 — 고를 것이 없다) | 있음 |
| `/api/site` `order_view` | 거짓 | 참 | 참 |

### 2.7 경쟁·위조

| # | 상황 | 결과 |
|---|---|---|
| 1 | 두 관리자가 같은 `paid` 주문에 「배송 준비로」 | 하나 204·기록 하나, 다른 하나는 잠금을 기다린 뒤 `preparing` 을 보고 409 |
| 2 | 두 관리자가 같은 `preparing` 주문에 첫 송장 | 하나 204(송장·배송중), 다른 하나 409 — 앞사람 송장이 그대로다 |
| 2' | 두 관리자가 같은 `in_transit` 주문의 송장을 동시에 수정 | **둘 다 204, 뒤에 커밋한 값이 덮는다**(주문 행에서 줄을 서므로 한 행이 두 번 바뀐다). 기록 둘. 돈·상태와 무관해 낙관적 판(버전 칸)을 두지 않는다 |
| 3 | 관리자 「배송 완료로」와 3-G 취소(`in_transit → refunded`)가 겹침 | 주문 행에서 줄을 서고 늦은 쪽이 다시 본 상태로 거부(3-G 가 같은 차례를 쓴다) |
| 4 | 손님 P-510 과 `AutoConfirm` 이 같은 주문 | 하나만 `confirmed`, 손님이 늦으면 409 「이미 구매확정된 주문입니다」, 자동이 늦으면 0행 |
| 5 | `AutoConfirm` 이 고른 뒤 잠그기 전에 상태·시각이 바뀜 | 잠금 술어가 0행 — 확정하지 않는다(V15) |
| 6 | A-506 에 `to: confirmed`·`to: cancelled`·임의 글자 | 422 — 짝 둘 밖(V11) |
| 7 | A-510 본문에 `status` | 422 `errors.status`(원문 19 「무시가 아니라 거부」 — PF-11). `tracking_url`·`shipped_at` 은 레코드 칸 밖이라 읽히지 않는다(이 저장소 본문 관례 — `SettingsApiTest` 「본문의_다른_칸은_읽지_않는다」, 확인) |
| 8 | 남의 주문번호로 P-502·P-510 | 404(없는 번호와 같은 몸) |
| 9 | 비회원 주문번호 + 아무 연락처 반복 | 번호당 시간 3·IP 분당 5 뒤 429. 실패 응답은 꼴 불량과도 같다 |
| 10 | 회원 주문의 번호 + 그 회원의 전화로 비회원 조회 | 404 — 회원 주문은 로그인으로만 연다(원문 19 「회원 전용 주문」) |
| 11 | 남이 심어 둔 세션 쿠키로 비회원 조회 성공 | 세션 id 가 바뀌고 심은 id 에는 grant 가 없다(V6) |
| 12 | 지어낸 꼴의 주문번호 대량 | IP 한도만 센다. 주문번호 한도 키를 쓰지 않는다(V5) |
| 13 | 송장번호에 `"><script>` | 422 — 글자 집합 밖. 링크 주소는 서버 상수 + 인코딩, 화면은 `linkHref` 로 다시 거른다 |
| 14 | cms 로 돌린 뒤 A-506 POST | 처리기가 없다 — 지어낸 경로와 같은 404(CMS_ORDERS 포함) |

---

## 3. API

| 경로 | 표시 | 성공 | 실패 |
|---|---|---|---|
| `GET /api/shop/orders?page=` | `@SignedIn` | 200 `{page, has_next, items[]}` | 401, 422(`errors.page` — 8절 7 결과에 맞춘다) |
| `GET /api/shop/orders/{orderNo}` | `@PublicApi` | 200 상세(PF-7, 비회원 주문은 가림) | 404 |
| `POST /api/shop/orders/guest` | `@PublicApi`(CSRF) | 200 `{order_no}` + 새 세션 | 400(JSON 아님), 403(CSRF), 404 한 몸, 429 |
| `POST /api/shop/orders/{orderNo}/confirm` | `@PublicApi`(CSRF) | 204 | 403(CSRF), 404, 409 |
| `GET /api/admin/shop/orders?status=&from=&to=&page=` | `order.view` | 200 `{from, to, status, page, has_next, items[]}` | 401, 403, 422(`errors.status`·`from`·`to`·`page`), 429(관리자 IP) |
| `GET /api/admin/shop/orders/{orderNo}` | `order.view` | 200 상세(PF-20 — `carriers` 선택지 포함) | 401, 403, 404 |
| `POST /api/admin/shop/orders/{orderNo}/transition` | `order.update` | 204 | 400, 401, 403, 404, 409, 422(`errors.to`) |
| `POST /api/admin/shop/orders/{orderNo}/shipment` | `order.update` | 204 | 400, 401, 403, 404, 409, 422(`errors.from`·`carrier`·`tracking_no`·`status`) |
| `GET·POST /api/admin/shop/policy`(기존) | `settings.update` | + `order_auto_confirm_days` | + 422 `errors.order_auto_confirm_days` |
| `GET /api/admin/oplog?page=&from=&to=`(기존) | `log.view` | + `from`·`to` | + 422 `errors.from`·`to` |
| `GET /api/admin/shop/webhooks?page=&from=&to=`(기존) | `payment.view` | + `from`·`to` | + 422 |
| `GET /api/site`(기존) | 공개 | + `order_view` | — |

- `orderNo` 는 경로 한 조각이다. 꼴(`PaymentController.ORDER_NO`)이 아니면 질의 없이 404 — 처리기 넷이 같다.
- 새 경로를 더하는 Task 는 그 커밋 안에서 `OpenApiFileTest`·`openapi.json`·`schema.d.ts` 를 맞춘다(3-E 관례).

---

## 4. 데이터 — `V26__shipments.sql`

```sql
-- Phase 3-F: 배송완료 시각·송장(원문 30 orders.delivered_at·shipments). 상태 CHECK 는 V23 의 16개 그대로다(PF-25).
-- A-506 의 in_transit → delivered 만 적는다(PF-14). 자동 구매확정과 3-H 반품 기간의 기준 시각이다
ALTER TABLE orders ADD COLUMN delivered_at timestamptz;
-- 자동 구매확정이 고른다(원문 30 — GAP-20 이 「아직 없는 잡의 것」이라 한 색인)
CREATE INDEX orders_delivered_idx ON orders (delivered_at) WHERE status = 'delivered';
-- A-504 의 상태 없는 목록·기간(원문 00023 orders_created_idx)
CREATE INDEX orders_created_idx ON orders (created_at, id);

CREATE TABLE shipments (
    id          uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    -- UNIQUE 를 걸지 않는다 — 교환 재발송(3-H)이 같은 주문에 둘째 행을 만든다(원문 30)
    order_id    uuid        NOT NULL CONSTRAINT shipments_order_fkey REFERENCES orders(id) ON DELETE RESTRICT,
    -- 값은 둘 다 지금 둔다(V24 payments.kind 와 같은 이유). return_id·짝 CHECK·교환 부분 UNIQUE 는 3-H 가 returns 와 함께 더한다
    kind        text        NOT NULL DEFAULT 'initial' CONSTRAINT shipments_kind_check CHECK (kind IN ('initial', 'exchange')),
    -- 목록은 코드(Carrier)가 정한다. DB 는 꼴만 — 택배사를 늘려도 마이그레이션이 없다
    carrier     text        NOT NULL CONSTRAINT shipments_carrier_check CHECK (carrier ~ '^[a-z][a-z0-9_]{0,31}$'),
    -- 서버가 조회 주소를 만들므로 글자를 좁힌다(PF-11). 상한 64 는 원문 30
    tracking_no text        NOT NULL CONSTRAINT shipments_tracking_no_check CHECK (tracking_no ~ '^[0-9A-Za-z-]{1,64}$'),
    -- 첫 입력의 서버 시각. 받지 않고 고치지 않는다(PF-11)
    shipped_at  timestamptz NOT NULL DEFAULT now(),
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now()
);
-- 최초 발송은 주문당 하나(원문 30). A-510 은 주문 행 잠금 뒤라 이 둑에 닿지 않는다
CREATE UNIQUE INDEX shipments_order_initial_key ON shipments (order_id) WHERE kind = 'initial';
-- P-502·A-505 가 주문의 송장을 읽는다(부분 색인은 kind 술어 없는 질의에 쓰이지 않는다)
CREATE INDEX shipments_order_idx ON shipments (order_id);

-- 송장은 지우지 않는다. 고칠 수 있는 것은 택배사·송장번호·updated_at 뿐이다. 함수는 V23 의 것이다. TRUNCATE 는 막지 않는다(시험 정리)
CREATE TRIGGER shipments_no_delete BEFORE DELETE ON shipments FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER shipments_no_update_cols
    BEFORE UPDATE OF id, order_id, kind, shipped_at, created_at ON shipments
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();

-- 원문 D15 2.5: operator 전역. CQ15 (가) — order.update 는 V25 가 이미 심었다(설명만 고친다)
INSERT INTO permissions (key, description) VALUES ('order.view', '주문 목록·상세를 본다');
UPDATE permissions SET description = '주문 상태를 바꾸고 송장을 입력한다(결제 목록의 PG 결과로 반영 포함)' WHERE key = 'order.update';
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p WHERE r.key = 'operator' AND p.key = 'order.view';
```

- `TRUNCATE orders … CASCADE` 가 시험 정리 길이다 — `shipments` 도 FK 로 함께 비워진다(3-C C-5 관례 — 시험의 TRUNCATE 목록에 `shipments` 를 적지 않아도 CASCADE 가 닿는다).
- 행 수 상한은 두지 않는다(주문 하나에 3-F 는 한 행).

---

## 5. 화면

| 화면 | 주소 | chunk | 내용 |
|---|---|---|---|
| P-501 | `/orders` | storefront | 주문번호(상세 링크)·날짜·상태 이름·합계·「첫 품목 외 N건」, 「다음」·「이전」. 로그인 전이면 「로그인」·「비회원 주문 조회」 링크 |
| P-502·P-505·P-510 | `/orders/:orderNo` | storefront | 상태·금액·품목·받는 곳(비회원은 가린 값)·배송 칸(택배사 이름·송장번호·「배송 조회」 링크 — `linkHref` 통과일 때만, 새 창 `rel="noopener noreferrer"`)·`delivered` 면 「구매확정」(확인 대화 「확정하면 취소·반품을 할 수 없습니다」). 404 면 「찾을 수 없습니다」 + 비회원 조회 링크 |
| P-503 | `/orders/guest` | storefront | 주문번호·「주문할 때 쓴 전화번호 또는 이메일」 칸 하나, 「조회」. 404 는 서버 문구 그대로, 429 는 재시도 안내 |
| 바닥글·띠 | 공개 셸 | index·storefront | PF-26 |
| A-504 | `/admin/shop/orders` | shop | 상태 고르기(16 + 「전체」)·`PeriodFilter`·표(번호 링크·날짜·상태·합계·받는 사람·회원 여부·품목)·「다음」. 기간·상태를 바꾸면 1쪽 |
| A-505 | `/admin/shop/orders/:orderNo` | shop | 전체 칸·결제 행·송장·2.4 의 단추 |
| A-512 | `/admin/shop/policy`(기존) | shop | 칸 「자동 구매확정(배송완료 후 일)」 8~90 |
| A-601 | `/admin/oplog`(기존) | AdminGate | `PeriodFilter` |
| A-603 | `/admin/shop/webhooks`(기존) | shop | `PeriodFilter` |

- `PeriodFilter` 는 `<input type="date">` 둘(라이브러리 없음 — 원문 0.6)과 빠른 단추 셋이다. 빈 칸은 주소·요청에 싣지 않는다(기존 A-601·A-603 쪽 링크 글자가 그대로 — 7.3). 기간을 바꾸면 1쪽이다(원문 0.6). **빠른 단추의 「오늘」은 브라우저 날짜다** — 서버 시간대와 다르면 자정 근처에 하루 어긋날 수 있다. 조회 경계는 서버가 정한다(`ponytail:` 서버가 오늘을 내려 줄 칸은 쓰임이 보이면 그때).
- 상태 이름(`shared/lib/orderStatus.ts`): 결제대기·입금대기·결제완료·결제실패·배송준비·배송중·배송완료·구매확정·취소·환불·반품접수·반품수거·교환접수·교환수거·차액결제대기·교환발송(원문 14 그대로).
- 모든 글자는 글자로 그린다(`dangerouslySetInnerHTML` 없음 — html-sinks 예외 표 그대로).

**묶음 크기 예산(추정 — 측정으로 확정한다)**

3-E 끝 값(`docs/decisions.md` 3-E 결과, 확인): `index` 318.36 kB, `AdminGate` 98.37 kB, `shop` 46.84 kB, `storefront` 22.54 kB.

| 묶음 | 예산 | 근거(추정) |
|---|---|---|
| `index`(공개) | +0.5 kB 이하 | 라우트 셋·바닥글 링크 한 줄 |
| `AdminGate` | +2.5 kB 이하 | `PeriodFilter`(A-601 — 공용이라 여기 들 가능성), 메뉴 두 행·`orders` 표지, 작업 로그 이름표 둘 |
| `shop`(관리) | +12 kB 이하 | A-504(A-508 화면이 +7.11 kB 였다 — 대사 칸이 없어 더 작을 것)·A-505(전이 단추·송장 칸)·A-512 칸·A-603 기간 |
| `storefront` | +9 kB 이하 | 화면 셋·상태 이름·가림 표시 |

- **이 숫자는 화면 크기를 견준 추정이다.** 마지막 Task 가 `npm run build` 로 재고, 넘으면 3-E R-B-8 처럼 주 세션이 「예산을 고친다 / 줄인다」를 정한다(문구를 억지로 줄이거나 chunk 를 쪼개지 않는다).
- **결과(3-F Task 8 `npm run build`)**: 「larger than 500 kB」 0줄, **네 묶음 모두 예산 안** — `index` 318.72 kB(+0.36, gzip 102.14), `AdminGate` 100.49 kB(+2.12, gzip 25.78 — `PeriodFilter`·메뉴 두 행·`order_view` 표지·이름표 둘이 여기 들었다, 12.4 질문 5), `shop` 57.15 kB(+10.31, gzip 15.19), `storefront` 30.38 kB(+7.84, gzip 8.41). 상태 이름 16(`orderStatus`)은 storefront·shop 이 함께 쓰는 공유 chunk `won` 에 들었다(0.08 → 0.61 kB — 공개 `index.html` 의 modulepreload 에 없다). 예산을 고치지 않았다

---

## 6. 보안 점검 — 원문 86 에서 이 단계에 닿는 행

| D86 | 이 단계 |
|---|---|
| 2.6 소유권은 SQL 술어로(주문) | PF-5 — 3-D 와 같은 글자, 없는·남의·grant 없는 주문 같은 404(P3F-2·3) |
| 2.7 `{id}` 꼴 불량 404 | 주문번호 꼴 불량은 질의 없이 404(P3F-2) |
| 5.5 주문 상태 전이는 표를 거치고 비교-교환 | 다섯 전이 모두 `move`, A-506 은 짝 둘 + `from`(P3F-6·7) |
| 1.12 프록시 뒤 IP 별 제한이 사이트 전체 제한 | **남는다** — 비회원 조회 IP 한도도 `ClientIp`(PF-24). Phase 4 필수 |
| 2.8 관리자 IP 60/분 | A-504~A-510 도 기존 관리자 필터를 지난다 |
| 4.1 SQL 바인딩·결합은 허용목록 값만 | A-504 의 `status` 는 바인딩, 정렬은 고정 글자 |

**위협**

| 위협 | 처분 |
|---|---|
| 주문번호 열거(P-502·P-504) | 번호는 25^10 무작위(3-C C-14), P-502 는 grant·회원 술어, P-504 는 한도 둘 + 단일 실패 응답 |
| 비회원 조회로 얻은 세션의 고정 | 성공 때 세션 이동(PF-4) |
| 조회 화면이 계좌·배송지 변경 화면이 됨 | 받는 칸이 둘뿐(PF-2) — 원문 19 「받지 않는 필드」 |
| 송장번호가 개인정보 열쇠 | 손님 쪽은 소유권 술어 뒤에서만, 작업 로그는 끝 4자(PF-7·21) |
| 관리자가 임의 상태로 옮김(드롭다운) | 짝 둘, 3-G·3-H 짝은 422(PF-9) |
| 임의 URL 을 손님에게 보임 | 주소 틀은 서버 상수, 추적 URL 칸을 받지 않음, 화면 `linkHref`(PF-12) |
| cms 에 상태 변경 경로가 남음 | CMS_ORDERS 는 orderview GET 만 — 기동 점검이 다른 처리기를 막는다(PF-22) |
| 자동 확정이 잘못된 설정으로 한꺼번에 확정 | 깨진 값이면 회차를 건너뜀, 하한 8(PF-16·17) |
| 비회원 화면의 개인정보 노출 | 가림(PF-8) |

---

## 7. 시험 계획

### 7.1 완료 기준

개요 3-F 완료 기준은 ①=P3F-2, ②=P3F-3, ③=P3F-4, ④=P3F-6, ⑤=P3F-8, ⑥=P3F-13, ⑦=P3F-14 이다. 경쟁 시험은 원시 연결이 주문 행을 쥐고 `awaitLockWaiters(n)` 으로 기다림을 확인한다(시간에 기대지 않는다). 시간이 지난 행은 `delivered_at`·`created_at` 을 과거로 넣은 SQL 행이다. 처리기 빈은 메서드 보안 프록시라 시계·제한기 바꾸기는 `AopTestUtils.getUltimateTargetObject` 로 한다(3-E R-A2-8 꼴). commerce 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다(`GatingTest` 주석 — 확인, 7.4).

**데이터**

- **P3F-1** (`MigrationTest` 「V26_…」) 판 목록 끝 `26`(`SystemApiTest` 도). `orders.delivered_at` 칸, `UPDATE orders SET delivered_at = …` 는 지난다(트리거 목록 밖). `shipments` — 23514: `kind` 셋째 값, `carrier` 대문자·33자·빈 값, `tracking_no` 0자·65자·공백·`/`. 23505: 같은 주문의 `initial` 둘(`exchange` 는 지난다 — 3-H 전에도 값은 받는다). 23503: 없는 주문. 트리거 P0001: DELETE, `id`·`order_id`·`kind`·`shipped_at`·`created_at` 을 하나씩 같은 값으로 SET. 지나는 것: `carrier`·`tracking_no`·`updated_at` 고치기. 색인 넷(`orders_delivered_idx` 의 술어 `status = 'delivered'`, `orders_created_idx`, `shipments_order_initial_key` 의 술어, `shipments_order_idx`). `order.view` 가 operator 에만 있고, `order.update` 행은 하나이며 설명이 바뀌었다.
  - 결과(3-F): `MigrationTest` 「V26_송장_표와_배송완료_칸과_색인과_권한이_스펙_그대로다」(판 목록 끝 `26`, 23514·23505·23503·P0001·지나는 것·색인 넷·`order.view` 는 operator 에만·`order.update` 한 행과 새 설명), 판 목록은 `SystemApiTest` 도 `26`. 최종 V26 은 4절 SQL 과 글자까지 같다(Task 8 python 대조). 바뀐 기존: `MigrationTest` 의 권한 수 32 → 33 일곱 곳과 「V23_…」 의 `orders` 칸 목록에 `delivered_at`(계획 해석 1 표가 판 목록만 적었다 — 구현 Ruling R-T1-1)

**손님 쪽(`OrdersApiTest`)**

- **P3F-2** (①) 회원 A 의 주문을 회원 B·익명·grant 없는 세션으로 P-502 → 모두 404 이고 몸이 없는 번호(꼴은 맞음)·꼴 불량 번호(`20261213-OOOOOOOOOO`, 소문자, 9자리)와 바이트까지 같다. P-510 도 같다(상태 그대로). grant 가 있는 세션의 비회원 주문 → 200.
  - 결과(3-F): `OrdersApiTest` 「P3F_2_남의_없는_꼴_불량_grant_없는_주문은_P502_와_P510_이_같은_404」(몸 바이트까지 같음·P-510 뒤 상태 그대로·grant 있는 세션 200). 변이 V1·V25 Red
- **P3F-3** (②) 비회원 주문 둘(X·Y), X 의 grant 만 가진 세션: X 200, Y 404. 같은 세션의 회원이 P-501 → 자기 주문만(X 가 없다). 회원 C 의 P-501 은 C 의 주문만, 익명 P-501 은 401. **21번째**: 회원 주문 21개 → 1쪽 20·`has_next` 참, 2쪽 1개·거짓.
  - 결과(3-F): `OrdersApiTest` 「P3F_3_grant_는_그_주문만이고_P501_에_닿지_않는다」·「P3F_3_익명_P501_은_401」·「P3F_3_회원_목록_21번째는_2쪽」, Review Focus 5 「회원이_비회원_조회에_성공해도_로그인이_남고_목록에는_없다」. 변이 V8 Red
- **P3F-4** (③) 성공: 비회원 주문(전화 `010-1234-5678` 로 만든 주문)에 `{order_no: 소문자로 친 번호, contact: "01012345678"}` → 200 `{order_no: 대문자}`·`Set-Cookie` 의 세션 id 가 요청의 것과 다르다·그 세션으로 P-502 200. 이메일(대문자로 친 주소)로도 200. **실패 다섯이 같은 응답**(상태·몸 바이트·세션 쿠키 없음 — 헤더 집합 전체는 견주지 않는다: `XSRF-TOKEN` 쿠키가 경로·차례에 따라 실렸다 말았다 한다, 3-E 9절 1 결과): 없는 번호, 전화 다름, 회원 주문 + 그 회원의 전화, 꼴 불량 번호, 빈 연락처 — 모두 404 이고 `Set-Cookie` 에 세션 쿠키가 없다(익명 요청 기준). **한도**: 같은 IP 로 서로 다른 번호 다섯 → 여섯째 429·`Retry-After`. 같은 번호 셋(틀린 연락처) → 넷째 429(IP 셈은 4 — 분당 5 안). 시간 창 제한기를 키 상한 1 로 바꾼 뒤 꼴 불량 번호 하나 → 꼴 맞는 번호 하나가 429 가 아니라 404 다(V5). 같은 세션에서 같은 주문을 두 번 조회 → grant 안에 그 id 가 하나다. grant 10개가 찬 세션에서 새 주문 조회 → 가장 오래된 하나가 빠진다.
  - 결과(3-F): `OrdersApiTest` 「P3F_4_비회원_조회_성공은_새_세션_id_와_grant」(첫 조회로 세션을 만든 뒤 둘째 조회에서 id 가 바뀌고 옛 행이 없어짐 — 구현 Ruling R-T3-6)·「P3F_4_실패_다섯은_상태와_몸이_같고_세션_쿠키가_없다」(본문 `{}`·null 칸·이메일 다름을 더함 — R-T3-5)·「P3F_4_같은_주문_두_번이면_grant_에_하나」·「P3F_4_grant_10개가_차면_가장_오래된_것이_빠진다」·「P3F_4_꼴_불량은_번호_한도_키를_쓰지_않는다」·「P3F_4_한도_IP_분당_5_번호_시간당_3」, Review Focus 1·2 「비회원_조회는_소문자와_앞뒤_공백을_맞추고_하이픈이_없으면_같은_404」·「비회원_조회의_전화는_하이픈을_떼고_공백은_꼴_불량」. 변이 V2~V7 Red
- **P3F-5** 가림: 비회원 주문의 P-502 — 이름 「홍길동」 → 「홍**」, 전화 `01012345678` → `010****5678`, 8자리 `12345678` → `123*5678`, 이메일 `guest@ondolith.test` → `g***@ondolith.test`, 주소 「시험시 시험구 시험로 1」 → 「시험시 시험구 ***」, `postcode`·`address2`·`delivery_memo` null. 회원 본인 주문 P-502 는 원값, A-505 는 비회원 주문도 원값. 송장번호는 가리지 않는다. 가림 함수 단위 시험: 한 글자 이름, 두 낱말 주소, 이모지(서로게이트 쌍 — 코드 포인트로 센다).
  - 결과(3-F): `OrdersApiTest` 「P3F_5_비회원_주문은_가리고_회원과_A505_는_원값」·「가림_넷은_코드_포인트로_센다」(가림 넷은 package-private `static` — R-T3-1). 변이 V9 Red
- **P3F-10** P-510: `delivered` → 204·`confirmed`. 다시 → 409 「이미 구매확정된 주문입니다」. `paid`·`preparing`·`in_transit`·`payment_failed` → 409 「배송이 완료된 주문만…」·상태 그대로. grant 로 비회원 주문 확정 204. 토큰 없는 POST 403(CSRF). **경쟁**: 원시 연결이 주문 행을 쥔 채 `confirmed` 로 바꿔 둠 → P-510 `awaitLockWaiters(1)` → 커밋 → 409.
  - 결과(3-F): `OrdersApiTest` 「P3F_10_delivered_만_확정」(`delivered_at` 그대로)·「P3F_10_이미_확정이면_409_ALREADY_다른_상태는_NOT_DELIVERED」·「P3F_10_grant_로_비회원_확정_204」·「P3F_10_토큰_없으면_403」(CSRF 필터가 처리기 앞이라 처음부터 Green — 상태 그대로까지 단언)·「P3F_10_원시_연결이_confirmed_로_바꿔_두면_기다린_뒤_409」. 변이 V24 Red(V25 는 P3F-2 가 Red)
- **P3F-17** N+1: P-501·A-504 의 질의 수가 1행과 20행에서 같다(`OrderApiTest.reads(String like)`(`:310-320`)와 그 컨테이너 설정 `shared_preload_libraries=pg_stat_statements` + `CREATE EXTENSION pg_stat_statements`(`:86-89`) 꼴 — 확인).
  - 결과(3-F): `OrdersApiTest` 「P3F_17_P501_과_A504_의_질의_수는_1행과_20행이_같다」 — like 패턴은 `'%first_item_name%'`·`'%FROM order_items%'` 둘(계획의 `'%FROM orders%'` 는 배경 회차가 섞이고 N+1 을 잡지 못한다 — 구현 Ruling R-T3-2), 1행에서 [1,1,1,1] 을 못 박아 공허하지 않음을 본다

**관리 쓰기(`OrderAdminApiTest`)**

- **P3F-6** (④) **경쟁**: 원시 연결이 `paid` 주문 행을 `FOR NO KEY UPDATE` 로 쥔 채 A-506 `{paid, preparing}` → `awaitLockWaiters(1)` → 원시 연결이 `preparing` 으로 바꾸고 커밋 → 요청은 409·작업 로그 0. 두 요청을 동시에(래치) → 204 하나·409 하나·`order.transition` 기록 하나·상태 `preparing`.
  - 결과(3-F): `OrderAdminApiTest` 「P3F_6_원시_연결이_paid_행을_쥔_동안_preparing_으로_바뀌면_409_기록_0」·「P3F_6_동시_둘은_204_하나_409_하나_기록_하나」. 변이 V10 Red
- **P3F-7** A-506 표: `{paid, preparing}`·`{in_transit, delivered}` 204 + 기록(요약 `paid → preparing`, `target_id` 주문번호, 같은 트랜잭션 — 기록 실패(시험 트리거)면 상태 그대로 500). 짝 밖 422 `errors.to`: `{preparing, in_transit}`, `{delivered, confirmed}`, `{paid, cancelled}`, `{in_transit, refunded}`, `{in_transit, preparing}`, `{paid, "PAID"}`, `{paid, "x"}` — 모두 질의 전(존재하지 않는 번호여도 422). `from` 불일치(`{paid, preparing}` 을 `in_transit` 주문에) 409. 없는 번호 404. `order.update` 없는 관리자 403. `order.view` 만 있는 관리자 403.
  - 결과(3-F): `OrderAdminApiTest` 「P3F_7_허용_짝_둘은_204_와_기록」·「P3F_7_짝_밖_일곱은_질의_전_422」·「P3F_7_from_불일치_409_없는_번호_404」·「P3F_7_기록_실패면_상태_그대로_500」·「P3F_7_order_update_없거나_order_view_만_있으면_403」. 변이 V11 Red(첫 짝 `{preparing, in_transit}` 이 paid 주문에서 409 — 스펙이 적은 `{paid, cancelled}` 보다 앞 사례에서 걸림)
- **P3F-8** (⑤) A-510: `preparing` 주문에 `{preparing, cj, "1234-5678-9012"}` → 204·상태 `in_transit`·`shipments` 한 행(`initial`, `shipped_at` 이 서버 시각)·기록 요약 「`cj ****9012 (preparing → in_transit)`」(송장 전체가 기록 어디에도 없다 — V22). **그 주문의 P-502·A-505 배송 칸**: `carrier_name` 「CJ대한통운」, `tracking_no` 친 그대로, `tracking_url` 이 2.3 의 틀 + 인코딩한 번호. 수정 `{in_transit, hanjin, "999"}` → 204·같은 행이 바뀜·`shipped_at` 그대로·기록 「… 수정」. `etc` → `tracking_url` null. A-505 의 `carriers` 가 `Carrier.values()` 와 같은 차례·같은 코드·이름이다(화면이 목록을 따로 두지 않는다). 거부: `paid` 주문에 `{preparing, …}` 409, `{paid, …}` 422 `errors.from`, `delivered` 주문 수정 `{in_transit, …}` 409, 택배사 `fedex` 422, 송장 `""`·65자·`12 34`·`<b>` 422, 본문에 `"status": "in_transit"` 422 `errors.status`(상태·송장 그대로). **동시 첫 입력**: 둘을 래치로 → 204 하나·409 하나·송장 한 행(이긴 쪽 값). DB 에서 목록 밖 코드(`zz`)로 넣은 행 → P-502 `carrier_name` 「zz」·`tracking_url` null.
  - 결과(3-F): `OrderAdminApiTest` 「P3F_8_preparing_에_첫_송장이면_in_transit_과_송장_행과_끝_4자_기록」·「P3F_8_in_transit_수정은_같은_행을_바꾸고_shipped_at_그대로」·「P3F_8_거부들」·「P3F_8_동시_첫_입력은_204_하나_409_하나_송장_한_행」·「P3F_8_동시_수정은_둘_다_204_뒤엣것」(PG 튜플 잠금의 대기 차례에 기댄다 — R-T2-5), Review Focus 3 「송장의_앞뒤_공백은_떼고_가운데_공백은_422」, P-502 쪽 `OrdersApiTest` 「P3F_8_P502_배송_칸은_A505_와_같다」. 변이 V12·V13·V22 Red
- **P3F-9** `{in_transit, delivered}` → `delivered_at` 이 그 트랜잭션의 `updated_at` 과 같다. 다른 상태 전이(A-506 `paid → preparing`·A-510·P-510)는 `delivered_at` 을 바꾸지 않는다.
  - 결과(3-F): `OrderAdminApiTest` 「P3F_9_in_transit_에서_delivered_면_delivered_at_이_updated_at_과_같고_다른_전이는_건드리지_않는다」, P-510 쪽 `OrdersApiTest` 「P3F_10_delivered_만_확정」. 변이 V14 Red(P3F-11 쪽은 보정 `e457ba2` 의 「P3F_11_A506_으로_배송완료한_주문은_그_시각부터_센다」 도 Red)

**자동 확정·정책(`AutoConfirmTest`·`PolicyApiTest`)**

- **P3F-11** `sweep()` 을 바로 부른다. 설정 없음(8일): `delivered_at = now() − 8일 − 1분` → `confirmed`, `now() − 8일 + 1분` → 그대로(경계는 DB 시계). 설정 9 → 8일 반 지난 주문 그대로(V16). 설정 `"x"`·`"7"`(범위 밖) → 회차 통째 건너뜀·WARN 한 줄·상태 그대로. `delivered_at` NULL 인 `delivered` 행은 고르지 않는다. **경쟁**: 원시 연결이 주문 행을 쥔 채 `delivered_at` 을 `now()` 로 바꿔 둠 → `sweep()` 이 기다림 하나 → 커밋 → 확정하지 않는다(V15). 원시 연결이 `confirmed` 로 바꿔 둠 → 0행·예외 없음. 한 행이 예외(시험 트리거) → 나머지는 확정되고 WARN 한 줄. 101건 → 한 회차 100, 다음 회차 1.
  - 결과(3-F): `AutoConfirmTest` 「P3F_11_설정이_없으면_8일_경계는_DB_시계_앞뒤_1분」·「P3F_11_설정_9_면_8일_반은_그대로_9일_넘으면_확정」·「P3F_11_깨진_설정이면_회차를_통째로_건너뛰고_WARN_한_줄」·「P3F_11_delivered_at_이_NULL_인_배송완료는_고르지_않는다」·「P3F_11_원시_연결이_delivered_at_을_now_로_바꿔_두면_기다린_뒤_확정하지_않는다」·「P3F_11_원시_연결이_confirmed_로_바꿔_두면_0행이고_WARN_없음」·「P3F_11_한_주문의_예외는_삼키고_나머지는_확정하며_WARN_한_줄」·「P3F_11_101건은_한_회차에_100_다음_회차에_1」·「P3F_11_A506_으로_배송완료한_주문은_그_시각부터_센다」(보정 `e457ba2`). 회차의 DB 오류도 「실패」 WARN 하고 돌아간다(R-T4-3). 변이 V15·V16·V14 Red
- **P3F-12** A-512: GET 칸 셋, 설정 없으면 `order_auto_confirm_days` 8. POST 8·90 저장·기록 `order.auto_confirm_days=9`. 7·91·0·`1.5`·`"8"`(문자열) → 422 `errors.order_auto_confirm_days`. 칸이 빠진 본문(기존 두 칸만) → 204·자동 확정 값 그대로·기존 두 칸 저장. DB 에 깨진 값 → GET 500(배송 칸과 같다).
  - 결과(3-F): `PolicyApiTest` 「P3F_12_GET_은_칸_셋이고_기본_8」·「P3F_12_8_과_90_은_저장하고_바뀐_키만_기록」·「P3F_12_범위_밖_소수는_422_문자열_숫자는_배송_칸처럼_받는다」·「P3F_12_칸이_빠지거나_null_이면_그대로」·「P3F_12_깨진_값이면_GET_500」. **위 글자의 `"8"`(문자열) → 422 를 따르지 않았다**: 칸이 배송 칸과 같은 `BigDecimal` 이고 Jackson 3 기본값이 JSON 문자열 숫자를 받는다(3-A2 R-1 — PF-17 「배송 칸과 같은 숫자 꼴 규칙」) — `"9"` → 204·저장 9, `"x"` → 400(구현 Ruling R-T4-1, 사용자 확인 전). 변이 V23 Red

**기간(`PeriodTest`·각 처리기 시험)**

- **P3F-13** (⑥) `PeriodTest`(앱 없이): 서울 zone 에서 `from = to = 2026-12-13` → `[2026-12-13T00:00+09:00, 2026-12-14T00:00+09:00)`, 같은 날짜를 UTC zone 으로 → 9시간 다른 구간(zone 을 정말 쓴다 — V17). 한쪽만 → 다른 쪽 null. 둘 다 없음 → 둘 다 null. `2026-13-01`·`20261213`·`""` → errors. 시작 > 종료 → `errors.from`. 처리기 셋(A-504·A-601·A-603)을 서울 고정 시계로 바꾸고 `created_at` 이 `2026-12-12T23:59:59+09:00`·`2026-12-13T00:00:00+09:00`·`2026-12-13T23:59:59+09:00`·`2026-12-14T00:00:00+09:00` 인 행 넷 → `from = to = 2026-12-13` 은 가운데 둘. **배선(GAP-34)**: 처리기 셋의 기본 시계(바꾸기 전) zone 이 `ZoneId.systemDefault()` 와 같다.
  - 결과(3-F): `PeriodTest` 다섯(「P3F_13_서울의_하루는_…」·「P3F_13_같은_날짜를_UTC_로_읽으면_9시간_다른_구간」·「P3F_13_한쪽만_오면_…」·「P3F_13_날짜_꼴이_아니면_그_칸_오류」·「P3F_13_시작이_종료보다_늦으면_from_오류_같은_날은_된다」 — 네 자리 연도 꼴 검사를 더함, R-T5-3), 처리기 셋 `AdminOrdersApiTest` 「P3F_13_서울_시계면_하루는_그날_0시부터_다음_날_0시_전까지」·`OplogApiTest` 「P3F_13_서울_시계면_하루_경계는_가운데_둘이고_total_도_그_둘」·`ReconcileApiTest` 「P3F_13_A603_서울_하루_경계는_가운데_둘」. **A-601 경계 날짜는 2026-12-13 이 아니라 2026-11-13** — 시험 날이 12-13 이고 작업 로그는 지울 수 없어 같은 클래스의 행이 그 창에 섞인다(R-T5-1). 배선(GAP-34) 「GAP_34_기본_시계의_zone_은_시스템_시간대」 셋은 **이 기계에서 가르지 못한다** — 시험 JVM 의 시스템 시간대가 Asia/Seoul 이라 서울을 박아 넣은 처리기도 통과한다(R-T5-4, 고치지 않고 기록). 변이 V17 Red
- **P3F-14** (⑦) A-504: 주문 21개 → 1쪽 20·`has_next` 참, 2쪽에 21번째(가장 오래된 것)·거짓(V18). 상태 + 기간 함께(다른 상태·기간 밖 행이 빠진다). `status=PAID`·`status=x` 422, `page=0`·`page=a` 422. A-601·A-603 도 기간 + 쪽이 함께 돈다(기존 쪽 크기 100 그대로). A-601 의 `total` 은 기간 안의 행 수다(기간 밖 행이 있는 DB 에서 — V27).
  - 결과(3-F): `AdminOrdersApiTest` 「P3F_14_주문_21개면_1쪽_20_다음_참_2쪽에_21번째」·「P3F_14_상태와_기간을_함께_걸면_다른_상태와_기간_밖이_빠진다」(서울 고정 시계 — 보정 `e457ba2`)·「상태_필터와_꼴_불량_status_page_는_422」(기간 오류도 한 422 에 — R-T5-5), `OplogApiTest` 「기간을_걸면_total_은_기간_안의_행_수이고_쪽은_그_안에서_나눈다」(100행을 넘기지 않는다 — R-T5-2), `ReconcileApiTest` 「P3F_14_A603_기간과_쪽이_함께_돈다」. 변이 V18·V27 Red

**모드·권한(`CmsOrdersModeTest`·`SiteModeTest`·`GuardCheckTest`)**

- **P3F-15** `SiteModeTest`(새 DB): ① `site.type = 'shop'` + `orders` 표 없음(Flyway V22 까지) → SHOP(V19). ② cms + `orders` 없음 → CMS. ③ cms + 빈 `orders` → CMS. ④ cms + 주문 한 행 → CMS_ORDERS. ⑤ `CMS_ORDERS.key()` = `cms`. `CmsOrdersModeTest`: 주문이 있는 DB 를 cms 로 띄운다 → `siteMode` 빈 CMS_ORDERS, 기동 로그에 「어느 API 도 쓰지 않는 권한」 WARN 0·INFO 한 줄(`order.view` 없음), A-504·A-505 200(`order.view`), A-506·A-510·A-512·A-508·P-501·P-502·P-504·P-510·`/api/shop/cart` 404(지어낸 경로와 같은 몸 — V21), `/api/site` `{type: cms, order_view: true}`, `CommerceModule` 빈 없음·`OrderViewModule` 빈 있음. cms(주문 없음) 의 `order_view` 거짓·A-504 404. shop 의 `order_view` 참. `GuardCheckTest`: `checkOrderView` 가 `commerce.order` 의 GET 처리기·`commerce.orderview` 의 POST 처리기·**`commerce.orderview` 의 메서드 없는 `@RequestMapping`**·`commerce.orderview.x` 하위 패키지 처리기를 각각 문제로 내고, `commerce.orderview` 의 GET 은 통과(V20·V26). 기존 `checkCommerce` 시험 여덟은 무수정 통과.
  - 결과(3-F): `SiteModeTest` 「P3F_15_shop_이고_orders_표가_없으면_SHOP」·「P3F_15_cms_에서_orders_가_없으면_CMS_빈_표도_CMS_행이_있으면_CMS_ORDERS」·「P3F_15_CMS_ORDERS_의_key_는_cms」, `CmsOrdersModeTest` 「P3F_15_주문_있는_cms_는_CMS_ORDERS_로_뜨고_orderview_만_더하며_기동_로그는_INFO_한_줄」·「P3F_15_A504_A505_는_order_view_로_200」·「P3F_15_상태를_바꾸는_경로와_쇼핑몰_경로와_웹훅은_지어낸_경로와_같은_404」·「P3F_15_api_site_는_type_cms_와_order_view_참」·「P3F_15_주문_없는_cms_는_order_view_거짓이고_A504_는_404」, `GuardCheckTest` 「checkOrderView_는_orderview_의_GET_만_통과시킨다」(메서드 없는 매핑·GET+POST 섞인 매핑·`commerce.order` GET·orderview POST·하위 패키지)·「cms_주문_있음에_CommerceModule_을_소스로_더하면_운영_기동이_멈춘다」(V20 을 호출 줄에 걸려고 더함 — R-T1-3), shop 의 `order_view` 참은 `AdminOrdersApiTest` 「shop_의_api_site_는_order_view_참」(R-T1-5). 기존 `checkCommerce` 여덟 무수정 통과. 변이 V19·V20·V21·V26 Red(V21 의 Red 는 404 단언이 아니라 기동 점검이 기동을 멈춤 — 겹 방어. V26 은 GET+POST 섞인 사례가 Red — 7.2 정정)
- **P3F-16** 권한: `order.view` 없는 관리자(operator 에서 뺀 역할) A-504·A-505 403. operator 200. editor 403. `/api/me` 의 `can` 에 `order.view`. shop 기동 WARN 0(`LauncherTest` P3A1_9 그대로).
  - 결과(3-F): `AdminOrdersApiTest` 「P3F_16_order_view_없는_관리자와_editor_는_403_operator_200」, 바뀐 기존 `MeTest`(`can` 33·`order.view`)·`RolesApiTest`(operator 권한)·`LauncherTest` 「P3A1_9_cms_…」(INFO 줄 끝 `order.view`), 「P3A1_9_shop_…」 무수정 Green

**화면·E2E**

- **P3F-18** 프런트 단위: `OrderList.test`(목록·다음 쪽·로그인 전 링크), `OrderDetail.test`(가린 값 그대로 그림, 배송 링크는 `linkHref` 통과만·`javascript:` 주소면 링크 없음, `delivered` 에서만 「구매확정」·확인 대화·204 뒤 다시 읽기, 409 문구), `GuestLookup.test`(성공 이동·404·429 문구), 관리 `OrdersPage.test`(상태·기간·1쪽으로·다음), `OrderPage.test`(2.4 표의 단추 넷, 택배사 고르기의 선택지가 응답의 `carriers` 그대로, cms(`type: cms`)면 단추 없음, 409 뒤 다시 읽기), `PolicyPage.test`(셋째 칸), `PeriodFilter.test`(빠른 단추의 날짜 — 고정 시각), `SiteFooter.test`(shop 일 때만 링크), `AdminLayout.test`(`order_view` 로 「주문」 메뉴·라우트).
  - 결과(3-F): vitest(새 47) — 쇼핑몰(Task 6): `orderStatus.test` 「열여섯_코드가_서버_OrderStatus_차례대로_원문_이름이다」·「모르는_코드는_그대로」(`constructor`·`__proto__` 포함), `OrderList.test` 「P3F_18_줄마다_번호_링크_날짜_상태_이름_합계_첫_품목_외_N건」·「P3F_18_다음_쪽과_이전_쪽은_주소에_남는다」·「주소의_쪽이_100_을_넘거나_꼴이_아니면_고쳐_읽는다」·「P3F_18_로그인_전이면_로그인과_비회원_주문_조회_링크」(로그인 전은 목록 응답 401 로 가른다 — R-T6-1)·「주문이_없으면_글자로_알리고_실패는_고정_문구」, `OrderDetail.test` 「P3F_18_가린_값을_받은_그대로_글자로_그리고_null_칸은_그리지_않는다」·「P3F_18_배송_조회_링크는_linkHref_를_지날_때만_새_창이고_noopener」·「P3F_18_구매확정은_배송완료에서만」·「P3F_18_구매확정은_확인_대화_뒤_보내고_204_면_다시_읽는다」·「P3F_18_409_면_서버_문구를_보인다」·「P3F_18_404_면_찾을_수_없습니다와_비회원_주문_조회_링크」·「그_밖의_실패는_고정_문구」, `GuestLookup.test` 「P3F_18_칸은_둘이고_친_그대로_보내며_성공하면_그_주문_상세로」·「P3F_18_404_는_서버_문구를_그대로」·「P3F_18_429_는_재시도_안내」, `SiteFooter.test` 「P3F_18_shop_이면_비회원_주문_조회_링크」·「P3F_18_cms_면_링크가_없다」, `PublicShell.test` 「P3F_18_바닥글의_비회원_주문_조회_링크는_shop_사이트에만」, `ProductList.test` 「P3F_18_띠에_주문_조회_링크」. 관리(Task 7): `OrdersPage.test` 「P3F_18_표는_번호_링크_날짜_상태_이름_합계_받는_사람_회원_여부_품목」·「P3F_18_상태를_고르면_1쪽부터_다시_읽고_주소에_남는다」·「P3F_18_기간을_고르면_1쪽부터_다시_읽고_상태는_남는다」·「P3F_18_다음_쪽은_거르기를_싣고_이전_쪽도_있다」·「주문이_없으면_글자로_알리고_403_은_권한_없음」, `OrderPage.test` 「P3F_18_전체_칸과_결제_행과_송장을_원값으로_그린다」·「P3F_18_상태마다_단추는_스펙_2_4_표대로」·「P3F_18_배송_준비로는_확인_뒤_from_to_를_보내고_다시_읽는다_결제_목록_링크는_payment_view_일_때만」·「P3F_18_택배사_선택지는_응답의_carriers_그대로이고_발송_처리는_from_preparing」·「P3F_18_배송중이면_지금_송장을_채워_두고_송장_고치기와_배송_완료로」·「P3F_18_cms_면_단추와_칸이_없다」·「P3F_18_order_update_가_없으면_단추가_없다」·Review Focus 4 「409_뒤에는_문구를_보이고_다시_읽어_단추가_바뀐다」·「없는_주문은_찾을_수_없음」, `PeriodFilter.test` 「P3F_18_빠른_단추_셋은_브라우저_날짜로_7_30_90일_전부터_오늘까지」(가짜 Date 2026-12-13 00:30 — 브라우저 날짜)·「P3F_18_빈_칸은_onChange_에_싣지_않는다」·「시작일이_종료일보다_늦으면_보내지_않고_서버와_같은_문구」·「밖에서_기간이_바뀌면_칸도_따른다」, `PolicyPage.test` 「P3F_18_자동_구매확정_칸은_8_90_정수이고_저장_본문의_셋째_칸」·「P3F_18_서버_422_의_자동_구매확정_문구는_칸_옆」(+ 바뀐 기존 「P3C_21_소수와_지수는…」 의 응답·저장 본문에 셋째 칸), `AdminLayout.test` 「P3F_18_주문_메뉴는_order_view_이고_order_view_권한일_때_테마_뒤」·「P3F_18_cms_와_order_view_면_주문_라우트는_있고_상품_라우트는_없다」(+ `adminRoutes(site)` 호출 여섯 곳), `AdminGate.test` 「P3F_18_cms_와_order_view_면_주문_라우트와_메뉴만_뜬다」, `OplogPage.test` 「주문_동작_둘의_이름표」·「P3F_18_기간을_고르면_주소와_요청에_싣고_1쪽부터_쪽_링크도_기간을_싣는다」(기존 `?page=2` 단언 그대로), `WebhooksPage.test` 「P3F_18_기간을_고르면_요청에_싣고_0쪽부터」(기존 쪽 단언 그대로). html-sinks 예외 표에 `OrderDetail.tsx` 의 `href={` 한 줄(배송 조회 링크 — 보정 `eedf373`, 구현 Ruling R-T8-1)
- **P3F-19** E2E `shop-orders.spec`: 비회원 주문·결제(가짜 PG) → 다른 브라우저 문맥에서 바닥글 「비회원 주문 조회」 → 번호·전화 → 상세(가린 이름) → 관리자 「배송 준비로」 → 송장 `cj` → 손님 상세에 배송 링크 → 「배송 완료로」 → 손님 「구매확정」. cms 로 돌린 뒤(종료 상태만 남김) 관리자 메뉴에 「주문」이 있고 상세에 단추가 없으며 `/orders/guest` 는 찾을 수 없음.
  - 결과(3-F): `shop-orders.spec` 「비회원 주문을 바닥글의 비회원 주문 조회로 열면 가린 이름이 보이고, 관리자가 배송 준비·발송(cj)·배송 완료로 옮기면 손님 상세에 배송 조회 링크가 생기고 구매확정되며, cms 로 돌린 뒤에도 관리자 주문 메뉴는 남고 단추는 없고 비회원 조회는 찾을 수 없다」 하나에 흐름 둘을 잇는다(E2E 는 시험마다 새 스택이라 cms 흐름의 종료 상태 주문이 첫 흐름의 구매확정 주문 — 구현 Ruling R-T8-3). 결제완료는 바깥 PG 승인 없이 SQL `UPDATE orders SET status = 'paid'`(R-T8-2). 소문자 주문번호·`010-1234-5678` 로 조회(Review Focus 1·2), 가린 이름·전화·주소, 「배송 조회」 링크는 `href`·`target`·`rel` 만 단언(열지 않음), SQL 로 주문 `confirmed`·송장 `cj`·작업 로그 셋, cms 전환 뒤 `/api/site` 의 `order_view: true`·메뉴 「주문」 있음·「상품」 없음·상세 단추와 택배사 칸 없음·`/orders/guest` 「찾을 수 없습니다」·바닥글 링크 없음, 320px 넘침 0(손님 상세·관리 목록·상세). `mise run e2e` 94/94(13.8분)
- **P3F-20** OpenAPI 파일이 새 경로·칸과 같다(`OpenApiFileTest`).
  - 결과(3-F): `OpenApiFileTest`(Task 1~5 가 경로 여덟·칸을 커밋마다 맞춤), `npm run gen:api` 뒤 `git diff --exit-code -- openapi.json src/shared/api/schema.d.ts` 빈 값(Task 6 시작 때 — 확인), `npm run typecheck` 오류 0

### 7.2 변이 — 소유권·열거·전이·모드·기간에만

고친 뒤 해당 시험이 Red 인지 실제로 돌리고, 원복 뒤 `cmp` 로 같음을 본다(3-A2 관례).

| # | 변이 | Red 가 나야 할 시험 |
|---|---|---|
| V1 | P-502 술어를 `order_no = ?` 만으로 | P3F-2 |
| V2 | 비회원 조회 술어에서 `user_id IS NULL` 을 뺀다 | P3F-4(회원 주문이 200) |
| V3 | 비회원 조회가 연락처를 보지 않는다 | P3F-4 |
| V4 | IP 한도 셈 결과를 무시 | P3F-4 |
| V5 | 주문번호 한도를 꼴 검사 앞으로 | P3F-4(키 상한 1 시험) |
| V6 | 성공 때 세션을 옮기지 않고 기존 세션에 grant 만 | P3F-4(세션 id 가 같다) |
| V7 | 실패에서 `getSession(true)` | P3F-4(세션 쿠키) |
| V8 | P-501 목록에 grant 술어를 더한다 | P3F-3 |
| V9 | 가림을 끈다 | P3F-5 |
| V10 | A-506 이 `from` 불일치를 보지 않고 `move` 의 거짓을 204 로 | P3F-6 |
| V11 | A-506 짝 검사를 `OrderStatus.canMove` 로 넓힌다 | P3F-7(`{paid, cancelled}` 204) |
| V12 | A-510 첫 입력이 `move` 를 빼먹는다 | P3F-8 |
| V13 | A-510 수정이 `from` 없이 상태로 갈린다 | P3F-8(동시 첫 입력의 진 쪽이 204·앞 송장이 바뀜) |
| V14 | A-506 이 `delivered_at` 을 적지 않는다 | P3F-9, P3F-11 |
| V15 | `AutoConfirm` 잠금 술어에서 시각 조건을 뺀다 | P3F-11 |
| V16 | `AutoConfirm` 이 설정을 읽지 않고 8 고정 | P3F-11 |
| V17 | `Period` 가 zone 대신 UTC | P3F-13 |
| V18 | A-504 `LIMIT 20` | P3F-14 |
| V19 | `SiteMode.read` 를 한 문장(유형 + `EXISTS orders`)으로 | P3F-15 ① |
| V20 | `checkOrderView` 를 뺀다 | P3F-15(`GuardCheckTest`) |
| V21 | `Launcher` 가 CMS_ORDERS 에 `CommerceModule` 을 더한다 | P3F-15(A-506 이 404 가 아니다) |
| V22 | 작업 로그에 송장번호 전체 | P3F-8 |
| V23 | A-512 하한 1 | P3F-12 |
| V24 | P-510 이 상태를 보지 않고 `move(지금 상태, confirmed)` | P3F-10(500 — 409 가 아니다) |
| V25 | P-510 잠금 술어를 `order_no = ?` 만으로 | P3F-2(남의 주문 확정이 204) |
| V26 | `checkOrderView` 가 메서드 집합에 GET 이 **들어 있으면** 통과(`contains`) | P3F-15(GET+POST 섞인 매핑이 통과). **정정(구현 Task 1)**: 메서드 없는 매핑은 `contains` 변이에서도 문제로 잡혀 Red 가 나지 않는다(`Set.of().contains(GET)` 이 거짓) — 그 사례는 「정확히 {GET}」 판정의 시험으로 남고, V26 의 Red 는 GET+POST 섞인 매핑 사례로 봤다 |
| V27 | A-601 `total` 이 기간 술어 없이 전체를 센다 | P3F-14 |

### 7.3 바뀌는 기존 시험(스펙 변경 — 단언 완화가 아니다)

| 시험 | 바뀌는 곳 | 까닭 |
|---|---|---|
| `RolesApiTest` 「admin_은_permissions_가_비고_is_superuser_true」(`:636-637`) | operator 권한 목록에 `order.view` | V26 시드(PF-23) — 3-A1 Ruling 4 와 같은 꼴 |
| `LauncherTest` P3A1_9 cms INFO 줄(`:79`) | 끝에 `, order.view`(enum 차례) | 쇼핑몰 전용 키 하나가 는다 |
| `ReauthTargetsTest` `NOT_TARGETS`(`:51-67`)·호출 몸(`:264-272` 꼴) | A-506·A-510 두 줄 | 새 관리 POST 는 재인증 대상이 아니다(원문 15 5.3-1) |
| `SiteThemeApiTest`(`:116`) `/api/site` 칸 목록 | `order_view` | PF-22 ⑦ |
| `PolicyApiTest`(`:72`) GET 칸 목록 | `order_auto_confirm_days` | PF-17 |
| `MigrationTest`·`SystemApiTest` 판 목록 | 끝 `26` | V26 |
| `OpenApiFileTest`·`openapi.json`·`schema.d.ts` | 새 경로·칸 | 관례 |
| 프런트 `AdminLayout.test` | `orders` 표지·`order.view` 메뉴 | PF-27 |
| 프런트 `PolicyPage.test` | 저장 본문에 셋째 칸(본문을 `toEqual` 로 보는 시험) | PF-17 |

- **그대로 지나야 하는 것**: `GatingTest` P3A1_1(cms — 주문 없음)·P3A1_2·P3A2_19(경로를 글자로 고른다)·P3A1_3(commerce 소스의 유형 글자 — orderview 에도 없다)·「코어에서 commerce import 는 Launcher 하나」, `ReservedSlugsTest`(처리기 경로의 첫 마디 — 새 경로도 `api`), `GuardCheckTest` 의 `checkCommerce` 여덟, `SiteModeTest` 기존 셋, `OrderStatusTest`(전이 표 그대로), `SiteTypeApiTest` P3C-15 넷, **`OplogApiTest`·`ReconcileApiTest`**(A-601·A-603 응답에 `from`·`to` 가 더해질 뿐 — 두 시험은 응답 칸 목록을 통째로 단언하지 않는다, `names(`·`containsExactly` 낱말 검색으로 확인. A-508 은 무수정), `OpenApiFileTest:133`(A-601 응답 코드 목록 — 422 가 이미 있다, 확인), 프런트 **`OplogPage.test`·`WebhooksPage.test`** — 기간이 비면 요청·쪽 링크 글자가 지금과 같아야 한다(`?page=2` — `OplogPage.test:238`, 확인). 그래서 `PeriodFilter` 는 **빈 `from`·`to` 를 주소·요청에 싣지 않는다**(값이 있을 때만 쪽 링크가 함께 싣는다).
- **주문 행이 있는 DB 로 cms 컨텍스트를 새로 띄우는 기존 시험**은 CMS_ORDERS 로 뜬다 — 있는지 8절 2 에서 찾는다(추정: 없다. 있으면 그 단언이 바뀌는 시험이고 이 표에 더한다).

### 7.4 불안정 위험

- **배경 회차**: `AutoConfirm` 은 shop 컨텍스트마다 1분 뒤 처음 돈다. 다른 시험이 과거 `delivered_at` 의 `delivered` 행을 만들면 배경 회차가 먼저 확정할 수 있다. `PaymentExpiryTest`·`DepositExpiryTest` 가 같은 문제를 어떻게 피하는지 8절 5 에서 보고 같은 꼴로 한다(추정: 행을 넣고 바로 `sweep()` 을 부르고 끝 상태만 본다).
- **제한기 상태**: 같은 컨텍스트의 시험이 `127.0.0.1` 하나를 쓴다 — 비회원 조회 시험은 시험마다 처리기의 제한기 둘을 새 인스턴스로 바꾼다(AopTestUtils).
- **스캔**: `CommerceModule` 은 시험 클래스패스까지 스캔한다 — `commerce` 아래 시험 클래스에 스프링 애너테이션을 달지 않는다. `OrderViewModule` 도 같다(`commerce.orderview` 아래 시험 클래스 없음 — `CmsOrdersModeTest` 는 `dev.ondolithj` 에 둔다).
- **시각**: 기간 경계 행은 `created_at` 을 오프셋 붙은 글자로 넣는다(DB 시간대와 무관). 자동 확정 경계는 `now() ± 1분` 이라 시험 지연에 여유가 있다.
- **E2E 의 모드**: E2E 는 시험마다 새 PostgreSQL 컨테이너와 새 jar 를 띄운다(`src/front/e2e/stack.ts` 머리 주석, 확인 — `workers: 1`). 앞 명세가 남긴 주문이 `shop-gating.spec` 의 cms 단언을 CMS_ORDERS 로 바꾸는 일은 없다. P3F-19 는 한 시험 안에서 주문을 `confirmed`(종료)까지 보낸 **뒤** cms 로 돌린다 — 미완결이 남으면 전환이 409 다(3-C C-21).

### 7.5 미실행으로 남길 것

- **택배사 조회 주소 다섯(2.3)** — 이 저장소에서 외부를 부르지 않는다. 운영 전에 사람이 실제 송장 하나씩으로 연다(사용자 몫). 틀리면 enum 한 줄.
- **프록시 뒤 클라이언트 IP**(D86 1.12) — Phase 4 배포 전 필수(3-C R-6 과 같다).
- **메모리 측정** — Phase 3 끝에 한 번(개요 6절).
- 3-F 는 PG·택배사·메일을 부르지 않는다.
- **결과(3-F)**: 위 넷 모두 미실행 그대로 — 택배사 주소 다섯은 「미실행(외부 호출 금지 — 운영 전 사람이 연다)」(E2E 는 CJ 주소의 `href` 글자만 단언), 프록시 IP·메모리 측정은 Phase 4·Phase 3 끝. 덧붙여 E2E 의 결제완료는 SQL 로 만들었다(PG 승인 아님 — 결정 문서 R-T8-2), GAP-34 배선 시험은 시스템 시간대가 서울인 이 기계에서 가르지 못했다(R-T5-4)

---

## 8. 구현 첫 Task 에서 실측

임시 시험으로 재고 결과를 실행 기록에 적은 뒤 지운다. 마지막 Task 가 각 항목 아래 「결과(3-F)」 줄로 옮긴다. 추정과 다르면 그 결정의 처분을 다시 정하고, 사용자 확인 전 항목이면 보고한다. 판·API 는 context7 로 확인한다.

1. **스캔 겹침**: shop 에서 `CommerceModule`(`@ComponentScan("dev.ondolithj.commerce")`)이 `OrderViewModule`(`@Configuration` + 같은 하위 패키지 `@ComponentScan`)을 찾을 때 같은 처리기 빈이 두 번 등록되거나 `ConflictingBeanDefinitionException` 이 나지 않는가(추정: 같은 클래스의 같은 이름이라 「호환」으로 건너뛴다). 나면 `CommerceModule` 스캔에서 `OrderViewModule` 을 뺀다(`excludeFilters` 한 줄).
   - **결과(3-F Task 1)**: shop 에서 `CommerceModule` + `OrderViewModule` — 기동 성공, 임시 probe 처리기의 빈 이름 하나(`measureProbe`)·`OrderViewModule` 빈 하나, `ConflictingBeanDefinitionException` 없음, probe GET 200. `excludeFilters` 불필요(추정대로 — 12.4 질문 2 는 생기지 않았다)
2. **기존 시험의 모드**: 주문 행을 넣은 뒤 cms 컨텍스트를 새로 띄우거나 재기동하는 백엔드 시험이 있는가 — `grep -l "INSERT INTO orders\|OrderStatusTest.order\|TestShop" src/back/src/test` 와 `restart\|startRunning\|startCms` 의 교집합을 읽는다. (E2E 는 시험마다 새 스택이라 해당이 없다 — 7.4, 확인.)
   - **결과(3-F Task 1)**: 교집합은 `SiteTypeApiTest`·`AuthFixture`·`ReauthTargetsTest`·`OpenApiFileTest`·`TestShop`. `SiteTypeApiTest` 는 빈 DB 로 cms 를 띄운 뒤 주문을 넣고 재기동은 가짜, `ReauthTargetsTest` 의 site-type{cms} 는 창을 닫은 루프에서만(403 — DB 그대로), `OpenApiFileTest` 는 `TestShop.mark` 뒤 shop. **주문이 있는 DB 로 cms 를 띄우는 기존 시험은 없다** → 7.3 표에 행이 없다(12.4 질문 3 은 생기지 않았다). `MigrationTest` 업그레이드 시험은 V11 DB 로 띄워 둘째 질의의 42P01 길을 탄다
3. **`? * interval '1 day'`** 에 `setInt` 정수가 그대로 들어가는가(3-E 9절 8 의 `make_interval` 과 같은 물음).
   - **결과(3-F Task 1)**: `SELECT (? * interval '1 day')::text` + `setInt(8)` = `8 days`(추정대로)
4. **권한 설명 UPDATE** 가 `permissions` 의 트리거·제약에 걸리지 않는가(V3 의 권한 표 트리거 유무).
   - **결과(3-F Task 1)**: `permissions` 표에 사용자 트리거가 없고 `UPDATE … WHERE key='order.update'` 1행(롤백으로 확인)
5. **배경 회차와 시험의 겹침**: `PaymentExpiryTest` 의 방식(7.4).
   - **결과(3-F 계획 해석 8 — 코드 확인)**: `PaymentExpiryTest` 는 기동 뒤 `expiry.destroy()` 로 타이머를 멈추고 `sweep()` 을 바로 부른다 — `AutoConfirmTest` 같은 꼴. 백엔드 전체(Task 5·8)에서 배경 회차로 깨진 시험 없음
6. **`URLEncoder.encode`** 가 `[0-9A-Za-z-]` 를 바꾸지 않는가(`-` 포함).
   - **결과(3-F Task 1)**: `1234-5678-9012`·`AbZ09-` 그대로(추정대로)
7. **쪽 읽기 규칙**: `StorefrontController` 의 꼴 불량·100 초과 `page` 응답(422 인지 1쪽인지) — P-501 이 같게 한다.
   - **결과(3-F 계획 해석 8 — 코드 확인)**: `StorefrontController` 는 꼴 불량·100 초과를 422 `errors.page` 「1 이상 100 이하의 정수」로 낸다 — P-501 같은 꼴, 화면은 주소의 쪽을 1~100 으로 고쳐 읽는다
8. **빠진 레코드 칸**: Jackson 이 본문에 없는 `order_auto_confirm_days` 를 `null` 로 두는가(3-C `agreed_terms` 의 「빠지거나 null 이면 빈 목록」과 같은 물음 — 추정: null).
   - **결과(3-F Task 1)**: 앱 `JsonMapper` 로 `{"shipping_flat_fee":1}` → `orderAutoConfirmDays = null`(추정대로). 덧붙여 칸이 `BigDecimal` 이라 JSON 문자열 `"9"` 도 숫자로 받는다(P3F-12 결과 — 구현 Ruling R-T4-1)
9. **`EXISTS (SELECT 1 FROM orders)`** 가 Flyway 전 연결(`Launcher.java:101`)에서 42P01 을 내고 `SiteMode.read` 의 기존 잡기가 그것을 CMS 로 접는가 — 두 단계로 나눈 둘째 질의에만 걸리는지.
   - **결과(3-F Task 1)**: Flyway 전 빈 DB 의 `SELECT EXISTS (SELECT 1 FROM orders)` 는 SQLState 42P01 이고 둘째 질의에서만 걸려 CMS 로 접힌다(`SiteModeTest` 「P3F_15_shop_이고_orders_표가_없으면_SHOP」 — V19 Red)

---

## 9. Task 나누기 — 여덟, 묶음 둘

PR 은 하나다(`feat/phase3f-orders`, V26). Task 마다 TDD 로 돌고 그 Task 의 변이를 그 Task 에서 돌린다. 경로를 더하는 Task 는 그 커밋 안에서 OpenAPI 셋을 맞춘다. **`Permission.ORDER_VIEW`·V26 의 `order.view` 시드·그것을 쓰는 첫 애너테이션(A-504)은 같은 Task(2)다** — 기동 점검 `checkDb` 가 코드·DB 의 일치를, `LauncherTest` P3A1_9 가 shop 기동의 WARN 0 을 본다. 그래서 Task 1 의 V26 은 권한 줄 없이 들어가고 Task 2 가 같은 파일에 권한 줄을 더한다(3-E R-A1-1 과 같은 꼴 — 머지 전이라 판 번호가 같다).

| 묶음 | Task | 내용 | 먼저 실패시킬 시험 | 변이 |
|---|---|---|---|---|
| A | 1 | 8절 실측, V26(권한 줄 빼고), `Carrier`, 코어 `Period` + A-601 기간·A-603 기간 | P3F-1(권한 빼고)·13 | V17·V27 |
| A | 2 | 셋째 모드: `SiteMode`·`Launcher`·`GuardCheck`·`OrderViewModule`·A-504·A-505·`/api/site` `order_view`, `ORDER_VIEW` + V26 권한 줄, 바뀌는 시험(권한 목록·INFO 줄·`/api/site` 칸) | P3F-14·15·16, P3F-1(권한) | V18·V19·V20·V21·V26 |
| A | 3 | 손님 쪽: P-501·P-502(가림·배송 칸)·P-504(한도 칸 둘·`moveSession`)·P-510 | P3F-2·3·4·5·10·17 | V1~V9·V24·V25 |
| A | 4 | 관리 쓰기: A-506·A-510·`delivered_at`·작업 로그 이름 둘, `ReauthTargetsTest` | P3F-6·7·8·9 | V10~V14·V22 |
| A | 5 | `AutoConfirm`·A-512 칸, 백엔드 전체 한 번(`./mvnw -q -B test`) | P3F-11·12 | V15·V16·V23 |
| B | 6 | 관리 화면: A-504·A-505(단추·송장 칸)·A-512 칸·`PeriodFilter`(A-601·A-603)·메뉴 `orders` 표지 | P3F-18(관리) | — |
| B | 7 | 쇼핑몰 화면: P-501·P-502·P-503·바닥글·띠·상태 이름 | P3F-18(쇼핑몰) | — |
| B | 8 | E2E·빌드 예산·`mise run test` 전체·문서(`docs/decisions.md` 「Phase 3-F 구현 결과」, 부록 A FR-604·FR-616·FR-706·FR-712, 부록 B P-501~P-505·P-510·A-504~A-506·A-510·A-512·A-601·A-603 — P-505 는 「P-502 에 흡수」, 개요 3-F 결과 줄) | P3F-19·20 | — |

- 변이 스물일곱(V1~V27): Task 1 둘, 2 다섯, 3 열하나, 4 여섯, 5 셋.
- Task 2 가 A-504 를 만들기 전에는 `order.view` 를 쓰는 처리기가 없으므로 시드도 없다 — 중간 Task 동안 WARN 이 생기지 않는다.

---

## 10. 이후 단계가 기대는 것

| 뼈대 | 3-F 가 만든 것 | 다음 단계 |
|---|---|---|
| `orders.delivered_at` | A-506 `in_transit → delivered` 만 적는다 | **3-H**: 반품 기간(배송완료 + 7일)의 기준. 반품·교환이 거부·정산되어 `delivered` 로 돌아올 때 이 칸을 그대로 둘지, 교환 재배송 도착(`exchange_shipped → delivered`, GAP-32)에서 다시 적을지 정한다 — 그대로 두면 교환에 8일 넘게 걸린 주문은 돌아오자마자 자동 확정된다 |
| `shipments` | `initial` 한 행, `kind` 값 둘 | **3-H**: `return_id` FK·짝 CHECK·교환 부분 UNIQUE, 교환 재발송 송장(A-511 — 같은 `Carrier` 목록) |
| A-506·A-510 의 `{from, …}` | 주문 행 잠금 → `from` 비교 → `move` → `recordInTx` | **3-G** A-507·**3-H** A-511 이 같은 차례를 쓴다(짝·권한만 다르다) |
| `AutoConfirm`·A-512 칸 | 하한 8 | **3-H**: 반품 기간 칸과 교차 검사(자동 확정 > 반품 기간) |
| A-505 | 읽기 + 단추 넷 | 3-G 환불 단추, 3-H 반품·교환, **3-I** 「피킹 대조」 링크(원문 13 A-505 → A-516) |
| `CMS_ORDERS`·orderview | A-504·A-505 GET | 3-G 가 cms 에서도 환불해야 하는지(종료 상태 주문만 남으므로 추정: 아니다) |
| `order.view` | 시드 | **3-J** 대시보드 주문 요약은 `order.view` 가 있을 때만 질의 |
| `Period` | A-504·A-601·A-603 | 다른 관리 목록이 기간을 받으면 같은 함수 |

---

## 11. 원문·개요와 달라지는 곳

| 원문·개요 | 이 스펙 | 까닭 |
|---|---|---|
| 원문은 `배송준비 → 배송중` 의 주체로 A-506(14:149·19:3433-3438)과 A-510(13:530-531·19:3689)을 둘 다 두고, 송장 선행은 미확정(19:3465). 원문 코드는 A-510 이 상태를 옮기지 않는다(`RecordShipment`) | A-510 송장 저장만 옮긴다, A-506 은 그 짝을 받지 않는다 — 미확정을 엄격한 쪽으로 닫는다 | PF-10·R-3 |
| 원문 19 P-504 실패 400 | 404 한 몸 | PF-3·R-1 |
| 원문 19 P-504 `phone` 또는 `email` | 연락처 한 칸(`@` 로 가름) | PF-2 |
| 원문 19 A-506 거부 422(남김)·패배 409(남김) | 짝 밖 422·`from` 불일치 409, 거부는 남기지 않는다 | PF-9·21·R-10 |
| 원문 19 A-510 발송 시각 입력 | 서버 시각, 받지 않음 | PF-11 |
| 원문 19 A-510 「배송완료·취소·환불된 주문의 송장 변경 미확정」 | 수정은 배송중에서만 | PF-11·R-5 |
| 원문 11 P-505 `/orders/{no}/shipping` | P-502 응답의 배송 칸 | PF-7·R-12 |
| 원문 19 P-510 `confirm` 체크 칸·422 | 확인 대화·409 | PF-15·R-10 |
| 원문 30 `orders.confirmed_at` | 두지 않는다 — `confirmed` 는 종료 상태라 그 뒤 `move` 가 없고 `updated_at` 이 그 시각이다 | 쓰는 곳 없음 |
| 원문 30 `(user_id, created_at DESC)` 색인 | `orders_user_idx (user_id)`(V24) 그대로 | PF-6 |
| 원문 19 0.6 빠른 단추(달력 달·말일) | 7·30·90일 | PF-27·R-9 |
| 원문 13 A-504 「`payment.view` 없이 PG 원문을 표시하지 않는다」 | A-505 는 늘 싣지 않는다 | PF-20·R-13 |
| 원문 코드 택배사 자유 글자 | 허용 목록 + 서버가 만든 링크 | 원문 문서(13·19)대로 — PF-12 |
| 원문 19 P-504 「개인정보는 마스킹」(규칙 없음) | PF-8 의 규칙 | R-2 |
| 개요 3-F 「`order.view`·`order.update` 시드」 | `order.update` 는 3-E 가 심었다 — 설명만 | PF-23 |
| 개요 3-F FR-712 「A-504·A-601」 | A-603 을 더한다 | 3-E R-12 |
| 원문 13:69 「나머지 11개 상태가 미완결」 | (3-C 가 이미 12 로 고쳤다 — 그대로) | 3-C 독립 검토 M-8 |

---

## 12. 사용자 확인 전·Ruling·넘기는 질문

### 12.1 사용자 몫(CQ)

새 CQ 는 없다. 아래 R-n 은 추천안으로 정했고 모두 **사용자 확인 전**이다.

### 12.2 승인 전 해석 — 사용자 확인 전

| # | 해석 | 다르게 하려면 |
|---|---|---|
| **R-1** | 비회원 조회: 주문번호 + 연락처 한 칸, 실패 다섯(없음·연락처 다름·회원 주문·꼴 불량·빈 칸)이 **404 한 몸**, 한도는 IP 분당 5 → 꼴 → 번호 시간당 3, 성공 때만 세션 이동 + grant(PF-2~4) | 원문대로 400 이면 상태 코드 하나 |
| **R-2** | 비회원 주문 화면의 가림 규칙(PF-8 — 임의값). 예: 전화 `01012345678` → `010****5678`, 8자리 `12345678` → `123*5678`(가운데 한 자만 가려진다), 주소 「시험시 시험구 시험로 1」 → 「시험시 시험구 ***」, **두 낱말 이하 주소(「세종시 한누리대로」)는 가리지 않는다**. 회원 본인·A-505 는 원값 | 규칙 바꾸기는 함수 넷 |
| **R-3** | `preparing → in_transit` 은 A-510 송장 저장만(PF-10) — **원문은 A-506·A-510 둘 다 주체이고 송장 선행은 미확정(19:3465)이다. 3-F 는 A-510 하나로 줄여 엄격한 쪽으로 닫는다**. 송장 없는 배송(직접 전달 등)은 `etc` + 아무 식별 글자 | A-506 에 짝 하나 더하기(송장 없는 배송중 허용) |
| **R-4** | 택배사 목록 여섯과 조회 주소 틀(2.3) — **주소는 미확인** | enum 줄 |
| **R-5** | 송장 수정은 배송중에서만, 발송 시각은 서버 시각(PF-11) | 상태 목록 하나 |
| **R-6** | `delivered_at` 은 A-506 `in_transit → delivered` 에서만 적는다 — 3-H 의 복귀 경로는 3-H 가 정한다(PF-14) | — |
| **R-7** | 자동 확정: 1분 회차, A-512 8~90 기본 8, 깨진 값이면 건너뜀, 주체 기록 없음(PF-16·17·21) | — |
| **R-8** | 「cms + 주문 있음」: `SiteMode` 셋째 값, orderview 패키지, 기동 점검 예외(12.3 Ruling 1), **공개 `/api/site` 에 `order_view` 한 칸**(PF-22) | 칸을 관리 전용 응답으로 옮기기 |
| **R-9** | FR-712: A-504·A-601·A-603 은 기본 기간·상한 없음, 빠른 단추 7·30·90일, A-601 은 OFFSET 그대로(PF-18·27) | — |
| **R-10** | 상태 불일치는 409(A-506·A-510·P-510), 짝 밖은 422, 거부는 작업 로그 없음(PF-9·15·21) — 원문은 전이 거부를 422 와 「남김」으로 적었다 | — |
| **R-11** | A-512 칸은 빠지면 그대로(기존 두 칸은 필수 — PF-17) | 필수로 — 바뀌는 시험 넷 |
| **R-12** | P-505 를 P-502 에 흡수(PF-7) | — |
| **R-13** | A-505 는 PG 원문을 늘 싣지 않는다(PF-20) | — |
| **R-14** | A-504 목록에 받는 사람 이름을 싣는다(연락처·주소는 없음 — PF-19) | — |
| **R-15** | 번호를 아는 남이 세 번 틀려 진짜 손님의 비회원 조회를 한 시간 막을 수 있다. 꼴 맞는 무작위 번호로 시간 창 키 1만 개를 채우면(프록시 없이 IP 약 34개) 모든 비회원 조회가 최대 한 시간 429 다(PF-24) — 둘 다 받아들인다. 손님은 회원 로그인이나 주문 직후 grant 로도 연다. **실패 로그를 남기지 않으므로(PF-3) 무차별 대입이 일어나도 운영자가 볼 길이 없다**(429 도 로그 줄이 없다) | 키 상한을 올리기·번호 한도를 DB 에·429 에 묶은 WARN(3-E PE-25 꼴) |
| **R-16** | 프록시 뒤에서 비회원 조회 IP 한도가 사이트 전체 분당 5 가 된다(D86 1.12 — Phase 4 필수, 3-C R-6 과 같은 한계) | Phase 4 |
| **R-17** | **비회원 구매확정의 흔적이 없다.** 주문번호 + 연락처를 아는 사람(택배 기사·가족)이 비회원 조회로 grant 를 얻어 P-510 을 누르면 그 주문의 취소·반품 길이 닫힌다. 작업 로그는 관리자 주체 전용이라 손님 확정은 남기지 않고(PF-21), 주문 행에는 확정 시각(`updated_at` — `confirmed` 는 종료 상태라 그 뒤 바뀌지 않는다)만 남는다. **손님이 눌렀는지 자동 확정인지도 칸이 없다** — `delivered_at + N일` 과 시각을 견줘 짐작할 뿐이다. 새 칸·새 표를 만들지 않고 받아들인다 | 주체 칸 하나(`orders`) 또는 손님 동작 기록 |
| **R-18** | **「cms + 주문 있음」에서 PG 웹훅 수신 처리기가 없다**(2.6·12.3 Ruling 6). 주문이 있는 사이트를 cms 로 바꾼 뒤 토스가 보내는 재전송(취소 알림 등)은 404 이고, 토스는 재전송 일곱 번 뒤 상점에 실패 메일을 보낸다(3-E PE-6 근거, 공식 — 3-E 부록 A). 운영 안내에 「cms 로 바꾼 뒤의 결제 변동은 토스 상점관리자에서 본다」를 넣는다 | CMS_ORDERS 에 웹훅 처리기를 남기기 — 결제 상태를 바꾸는 쓰기 경로가 cms 에 열린다 |

### 12.3 Ruling — 3-A1·3-C·3-D·3-E 와 부딪힌 곳

1. **3-A1 A1-1·A1-3 「cms 에는 commerce 처리기가 없다」를 좁힌다.** 「cms + 주문 있음」 모드에서는 `dev.ondolithj.commerce.orderview` 패키지의 GET 처리기만 뜬다. 기동 점검 `checkCommerce` 는 그대로 두고 그 모드에 `checkOrderView` 를 더한다(PF-22). 3-A1 R-2·10절이 이 모드와 「둘째 등록 단위」를 3-F 에 넘겼으므로 계획된 확장이지만, 「cms 컨텍스트에 commerce 처리기 0」이라는 문장은 이제 「cms(주문 없음)에서 0」이다. **프런트 절반도 같이 좁힌다**: 3-A1 5.3·A1-14 「cms 사이트는 관리자 커머스 chunk(`shop`)를 받지 않는다」는 「cms(주문 없음)는 받지 않는다」가 된다 — CMS_ORDERS 에서 관리자가 「주문」을 열면 `shop` chunk 를 받는다(A-504·A-505 화면이 그 안에 있다, PF-27). 공개 방문자의 묶음(`index`·`storefront`)은 그대로다 — `/orders/**` 는 `ShopRoute` 가 `type` 을 보고 막는다.
2. **3-A1 R-2 「모드는 cms·shop 둘」** → 셋. `key()` 는 `cms` 로 두어 유형 글자·전환의 「같은 유형」 판정을 바꾸지 않는다. 3-A1 「3-C: 주문 있음 읽기(표 없음 = 0)」는 3-C 가 하지 않았고(`SiteMode.java` 에 값 둘 — 확인) 3-F 가 두 단계 읽기로 한다.
3. **3-D `moveSession`**(`CheckoutController.java:271`)을 package-private 으로 열고 「같은 id 는 뒤로 옮긴다」 한 줄을 더한다 — 3-D 의 주문 생성 동작은 그대로다(새 주문 id 는 늘 grant 에 없다).
4. **1-B1 `OplogController` 의 `ponytail:` 「기간 조회(FR-712)가 오면 커서로 바꾼다」를 미룬다.** 기간 칸을 더하되 OFFSET 쪽 나누기를 그대로 둔다(PF-18). 주석은 「기간이 깊은 쪽을 줄인다 — 깊은 쪽이 느려지면 커서」로 고친다.
5. **3-E PE-21 「발송 전 A-508 을 보는 것은 운영 절차」** → 3-F A-505 가 그 안내 한 줄과 링크를 보인다(PG 조회 없음 — PF-20). 뒤집기가 아니라 넘겨받은 것을 채운다.
6. **3-A1 10절의 물음(「cms + 주문 있음」도 웹훅을 받아야 하는가 — 독립 검토 M-11)을 닫는다: 받지 않는다.** 3-E 가 수신 처리기를 commerce 패키지에 두었고(PE-1·PE-26), 3-F 의 CMS_ORDERS 는 orderview 의 GET 만 연다. CMS_ORDERS 의 주문은 모두 종료 상태라(PF-22 ⑧) 웹훅이 바꿀 장부가 없고, 결제 상태를 바꾸는 쓰기 경로를 cms 에 열지 않는다. 대가는 R-18(재전송 404·실패 메일) — 사용자 확인 전.
7. **뒤집지 않은 것**: 잠금 순서(끝에 `shipments` 만), `OrderStatus.move` 와 전이 표 25쌍, grant 상한 10·세션 이동, 3-E 의 `order.update` 시드(설명만 고침), A-508 의 기간 규칙(고치지 않음).

### 12.4 구현 계획에 넘기는 질문

1. 지시문의 「A-601 은 주문 집계에 닿는 만큼만」을 「기간 칸만」으로 읽었다(머리말) — 주 세션의 뜻이 다르면 PF-18 의 A-601 줄을 고친다.
2. 8절 1(스캔 겹침)이 문제면 `excludeFilters` 와 `OrderViewModule` 을 코어 쪽에 두는 길 가운데 무엇을 고르는가 — 후자는 「코어가 commerce 패키지 이름을 글자로 안다」가 된다.
3. 8절 2 에서 주문이 있는 DB 로 cms 를 띄우는 기존 시험이 나오면, 그 시험의 기대를 CMS_ORDERS 로 바꾸는가 시험 DB 를 비우는가.
4. `/api/site` 의 칸 이름 `order_view` 가 프런트에서 읽기 좋은가(`orders_kept` 등) — 공개 응답이라 한 번 정하면 바꾸기 어렵다.
5. `PeriodFilter` 가 `AdminGate` 와 `shop` chunk 어느 쪽에 드는지는 빌드가 정한다 — 예산(5절)을 어느 묶음에 셀지 Task 8 이 측정값으로 맞춘다.
6. A-504 의 쪽 상한(P-501 은 100)을 둘지 — 원문 13 은 A-504 에 상한을 말하지 않는다. 이 스펙은 두지 않았다.
7. 택배사 목록(2.3)을 운영자가 검증할 수 있게 A-510 칸 옆에 「조회 주소 미리 보기」 링크를 둘지 — 이 스펙은 두지 않았다(YAGNI).

### 12.5 Review Focus(독립 검토에게)

1. PF-3 의 차례(IP → 꼴 → 번호 한도)와 「실패 다섯이 같은 응답」이 응답 시각까지 같은가(꼴 불량은 질의가 없어 빠르다 — 원문도 같은 구조이고 번호 꼴 자체는 비밀이 아니다).
2. PF-22 ② 두 단계 읽기와 `GuardCheck` 의 두 비교(`:78`·`:86`)를 빠짐없이 바꿨는가.
3. PF-9·11 의 `from` 이 모든 경쟁에서 「진 쪽 409, 앞사람 값 보존」을 주는가(2.7 #1·#2).
4. PF-14 의 `delivered_at` 범위가 3-H 의 복귀 경로를 미리 묶지 않는가.
5. 7.3 의 바뀌는 시험 목록이 빠짐없는가(특히 `LauncherTest`·`RolesApiTest`·`SiteThemeApiTest`·`PolicyApiTest`·`ReauthTargetsTest`).

---

## 13. 독립 검토 반영(2026-12-13, Critical 0·Important 6·Minor 7)

| # | 지적 | 처분 |
|---|---|---|
| I-1 | PF-10 이 원문 14:200 을 「화면은 하나」로 잘못 읽었다 — 원문은 A-506·A-510 둘 다 주체 | 채택. PF-10·R-3·11절 첫 행을 「원문은 둘 다 주체(14:149·19:3433-3438, 13:530-531·19:3689), 송장 선행은 미확정(19:3465) — 3-F 는 A-510 하나로 엄격하게 닫는다」로 고쳤다(원문 줄 번호는 직접 열어 확인) |
| I-2 | 비회원 구매확정의 흔적 | 채택 — 새 칸·새 표 없이 받아들인 위험 R-17 로 올리고 PF-8 에 같은 사람을 이었다. 사용자 확인 전 |
| I-3 | `checkOrderView` 가 메서드 없는 `@RequestMapping` 을 놓칠 수 있다 | 채택. 메서드 집합이 정확히 {GET}(PF-22 ⑥), P3F-15 단언·V26 |
| I-4 | 2.6 에 P-905 가 없다 — 「cms + 주문 있음」의 웹훅 | 채택. 없음으로 정하고(2.6), 3-A1 10절 물음을 닫는 Ruling 6·R-18(재전송 404 운영 안내). 사용자 확인 전 |
| I-5 | A-601 `total` 이 기간과 어긋난다 | 채택. 같은 기간 술어로 센다(PF-18), P3F-14·V27 |
| I-6 | P-510 의 소유권 술어 변이가 없다 | 채택. V25 |
| M-1 | 접기 조건 `!= SHOP` 은 설치 컨텍스트(null)를 접는다 | `CMS \|\| CMS_ORDERS`(PF-22 ⑥) |
| M-2 | A-504 `page` 상한·곱셈 넘침 | 상한 없음·`long` 셈(PF-19) |
| M-3 | 동시 송장 수정 | 둘 다 204·뒤엣것이 덮음(2.7 #2') |
| M-4 | 가림의 짧은 전화·두 낱말 주소 | R-2 에 예시 |
| M-5 | 자동 확정의 굶김 | `ponytail:`(PF-16) |
| M-6 | 실패 로그가 없어 무차별 대입을 볼 길이 없다 | R-15 에 적음 |
| M-7 | 결제실패뿐인 주문의 모드 | CMS_ORDERS 유지(PF-22 ⑧) |

---

## 사용자 확인 전 — 최종 보고 항목

- **R-3** 배송중 전이는 송장 저장(A-510)만 — 원문은 A-506·A-510 둘 다 주체(송장 선행은 미확정)인데 하나로 줄였다. 송장 없는 배송은 받지 않는다.
- **R-4** 택배사 조회 주소 다섯은 미확인(외부 호출 없음) — 운영 전 사람이 연다.
- **R-1·R-15·R-16** 비회원 조회: 404 한 몸, 한도 둘, 번호 잠금 남용 가능성, 프록시 뒤 IP 뭉침(Phase 4).
- **R-2** 비회원 주문 화면의 가림 규칙(임의값).
- **R-8·Ruling 1** 「cms + 주문 있음」 셋째 모드와 기동 점검 예외, 공개 `/api/site` 의 `order_view`.
- **R-6·R-7** `delivered_at` 은 A-506 에서만, 자동 확정 하한 8(3-H 가 교차 검사).
- **R-17** 비회원 구매확정(택배 기사·가족이 grant 로 누를 수 있음)의 흔적이 없다 — 확정 시각만 주문 행에, 손님·자동 구분 없음.
- **R-18·Ruling 6** 「cms + 주문 있음」에는 웹훅 수신 처리기가 없다 — cms 로 바꾼 뒤 PG 재전송은 404(운영 안내).
- 그 밖의 R-5·R-9~R-14, Ruling 2~5.

## 구현 계획에 넘기는 질문

12.4 의 일곱과 8절 실측 아홉.
