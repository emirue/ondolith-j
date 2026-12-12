# Phase 3-C 설계 — 주문 생성·상태머신·약관·배송비

작성 2026-12-12, 스펙 담당(역할 에이전트). **사용자 확인 전.** 브랜치 `feat/phase3c-orders`(main `2da77a5`). 원문 ondolith(`~/projects/emirue/ondolith`, `1e16a43`)는 읽기만 했다. 같은 날 독립 검토를 반영했다(14절).

- **이 단계에서 돈 표와 상태 값이 처음 굳는다.** 마이그레이션은 앞으로만 간다(NFR-303). 나중에 바꾸면 돈 표를 다시 써야 한다. 그래서 금액·동시성·전이 판정은 DB 제약과 SQL 술어에 둔다.
- **결정의 정본**: `docs/decisions.md` 「Phase 3 커머스 — 기획 결정 (2026-12-10)」이다. 채택한 추천안(CQ3·CQ6·CQ9·CQ13·CQ14·CQ15·CQ17·CQ18·CQ19, 3-A2 A2-8 잠금 순서)은 뒤집지 않는다. 이 단계에 닿는 곳은 0.4 표에 모았다.
- **범위·위험의 출처**: 개요 `2026-12-10-phase3-commerce-overview.md` 의 3-C 절(259~265행), 2.0 제약 3·7·8, 4.5 위험 1·8·9·12·14, 1.3 의 `orders`·`order_items`·`terms`·`order_agreements`·트리거 행, 5.2 의 「할인액 출처」·「주문 배송비」·「cms + 주문 있음 모드, 전환 잠금」 행. 원문 81 의 W3-04(주문·약관 스키마)·W3-07(상태머신)·W3-08(금액)·W3-09(차감 — 복원은 3-D·3-H)·W3-15(주문 생성 트랜잭션)·W3-33(A-207)·W3-35(A-512 의 배송 칸).
- **뼈대**: 3-A1·3-A2·3-B 위에 쌓는다 — `CommerceModule`·`checkCommerce`·`Money`·`Options.label`·`recordInTx`, 장바구니 주인 판정과 줄 `status`(B-10·B-11), `ShopRoute`·storefront chunk·관리 `shop` chunk.
- **기능 상세의 단일 출처**는 원문 `docs/` 다. 원문과 같은 것은 문서 이름·절·줄만 적는다.
- **표기**: 「확인」은 이 작업에서 파일·코드를 직접 연 사실이다(`파일:줄`). 「추정」은 보지 않은 판단이다. 실측이 필요한 가정은 9절에 모았다.
- **이 작업은 문서만 썼다.** 코드·빌드·시험·Docker 는 돌리지 않았다. 측정 Task 는 두지 않는다(Phase 3 끝에 한 번 — 개요 6절).
- **번호**: 완료 기준 `P3C-n`, 결정 `C-n`, 승인 전 해석 `R-n`, 변이 `Vn`(V1~V19). 마이그레이션은 파일 이름(`V23__orders.sql`·`V3__admin_shell.sql`)이나 「V23」으로 적는다 — 변이 번호와 섞이지 않게.

---

## 0. 목표·범위

### 0.1 목표

- shop 사이트의 회원과 비회원이 장바구니로 주문을 만든다. 주문 생성은 **금액이 정해지는 단 한 곳**이다(원문 19 P-406). 금액·가격·할인·배송비·합계는 서버가 정한다. 요청에 그런 칸이 있어도 결과가 같다.
- 주문은 `payment_pending` 으로 시작한다. 상태는 원문 14 5절의 16개이고, 전이는 Java 표 하나와 비교-교환 UPDATE 한 문장만 거친다.
- 주문은 상품명·옵션 표기·단가·수량·SKU 를 복사해 둔다. 상품이 바뀌어도 주문은 그대로다.
- 재고 차감이 곧 예약이다(원문 50). 마지막 재고 1개를 동시 주문 둘이 노리면 하나만 성공한다.
- 주문·품목·동의 행은 지워지지 않는다. 주문의 번호·주인·금액 칸과 품목 스냅샷 칸은 바뀌지 않는다. 약관은 버전을 더하기만 하고, 잘못 넣은 것은 폐기 표시(`retired_at`)로만 뺀다. 주문 때 동의한 버전이 기록된다.
- 미완결 주문이 있으면 shop → cms 전환이 거부된다. 전환과 주문 생성은 `site.type` 행에서 줄을 선다.

### 0.2 범위

| 항목 | 이 단계가 만드는 것 |
|---|---|
| P-405 주문서 | `GET /api/shop/checkout`(줄·상품 합계·배송비·합계·시행 중 약관), 화면 `/checkout` |
| P-406 주문 생성 | `POST /api/shop/orders` — 한 트랜잭션(2.2) |
| FR-604 상태머신 | `OrderStatus` enum(16개·전이 25개), 전이 한 문장 `move`(C-7) |
| FR-626 할인 배분 | `Money.apportion`(최대 나머지법). 공개 주문의 할인액은 0 |
| FR-613 배송비 | `Money.shippingFee`, A-512 의 배송 칸 둘(`GET`·`POST /api/admin/shop/policy`) |
| FR-619 약관 | A-207(`GET`·`POST /api/admin/shop/terms` — 추가만), P-411(`GET /api/shop/terms/{id}`, 화면 `/shop/terms/:id`) |
| A-201 | 전환이 미완결 주문을 세어 거부한다(GAP-10 ②). 코어 `SiteTypeController` 를 고친다 |
| A-502 | 주문된 상품 지우기는 409 다(3-A2 R-15 가 넘긴 갈래) |
| 데이터 | `V23__orders.sql` — `orders`·`order_items`·`terms`·`order_agreements`, 삭제·수정 거부 트리거(C-5 — 약관은 폐기 표시 한 번만 지난다) |
| 화면 | 주문서·접수 패널·약관 보기(storefront chunk), 장바구니의 「주문하기」, 관리 A-207·A-512(관리 `shop` chunk) |

### 0.3 범위 밖 — 이 단계는 만들지 않는다

- **결제**: 승인·PG 어댑터·결제창(3-D), 웹훅·대사(3-E). 주문 접수 패널에 결제 단추가 없다(R-19).
- **결제대기 만료와 재고 복원**: 3-D(CQ9). 이 단계의 임시 처리는 없다(C-17).
- **주문 조회**: 내 주문 P-501·P-502, 비회원 조회 P-503·P-504, 관리자 목록·상세 A-504·A-505, 관리 전이 A-506, 송장 A-510. 모두 3-F 다(C-22).
- 취소·환불·영수증(3-G), 반품·교환(3-H), 쿠폰·적립금(원문 50 「제외」).
- **「주문이 가리키지 않는 판매 중지 조합 지우기」**: 3-A2 의 `Options.java:26` `ponytail:` 과 3-B 10절이 3-C 를 가리켰다. 그러나 개요 3-C 범위에 없다(R-17). 지금 넣는 V23 의 `order_items.variant_id` RESTRICT 가, 나중에 그 길을 더할 때 주문된 조합을 DB 에서 막는다.
- 주문 상태 표시 문구. 상태를 보이는 첫 화면이 3-F 라서 그때 한 파일에 둔다.
- 메모리 측정(Phase 3 끝).

### 0.4 결정 → 절

| 결정 | 이 스펙 |
|---|---|
| CQ6 (가) | C-2, 4절 CHECK, P3C-3·4·7 |
| CQ13 (가) | C-8(전이는 호출처가 같은 트랜잭션에서 기록), C-19(정책 저장 `recordInTx`) |
| CQ14 (나) | C-6·C-7, 5절 |
| CQ17 (가) | C-18 |
| CQ18 (나) | C-20·C-24 |
| CQ19 (나) | C-19, `orders_total_check` |
| CQ3 (가) | C-13 — 주문 생성은 세션을 만들지 않는다. 비회원은 이미 담기에서 세션을 가졌다 |
| CQ9 (가) | C-17 — 만료 칸을 두지 않는다 |
| CQ15 (가) | C-23 — 새 권한 키가 없다 |
| 잠금 순서 | C-9, 2.3 — 앞에 「장바구니 행 → `site.type` 행」이 든다 |

---

## 1. 결정(번호·근거·거부한 대안)

| # | 결정 | 근거 | 거부한 대안 |
|---|---|---|---|
| **C-1** | **패키지·경로.** 새 코드는 `commerce.order` 다: `CheckoutController`(주문서 GET·주문 생성), `TermsController`(A-207 둘·P-411), `PolicyController`(A-512 둘), `OrderStatus`(전이 표와 `move`). `Money` 에 `apportion`·`shippingFee` 를 더한다. 코어 변경은 `admin/SiteTypeController` 하나다(C-21). **줄 판정은 하나다** — 장바구니 보기(B-11)·주문서 GET·주문 생성이 같은 코드를 쓴다. 판매 = 상품 공개 ∧ 조합 공개 ∧ 단가 불변식(`Money.unitPriceError`) 안이다. 장바구니 보기는 지금 불변식을 보지 않는다. 이 단계에서 더해 셋을 맞춘다 — 불변식 밖 공개 줄이 장바구니·주문서에서 `ok` 였다가 주문에서 422 가 되지 않게(독립 검토 M-5). 3-B 와 달라지는 곳은 그런 줄이 `unavailable` 이 되는 것 하나다. 자리는 계획이 정한다 | `checkCommerce` 는 commerce 처리기를 `/api/shop`·`/api/admin/shop` 아래에만 둔다(`GuardCheck.java:193-214`, 확인). 코어 → commerce import 는 `Launcher` 하나다(`GatingTest.java:189-197`, 확인). 보기의 `sellable` 은 공개 둘뿐이다(`CartController.java:171-177`, 확인). 불변식 밖 공개 줄을 심은 3-B 시험이 없어 기존 시험은 무수정이다(`CartApiTest.java:451-473`, 확인) | 줄 판정을 주문서에 따로 — 같은 판정이 두 벌이 된다. 장바구니 보기만 3-B 판정으로 두기 — 장바구니의 「주문하기」 링크가 주문서에서 막히는 줄에 보인다 |
| **C-2** | **금액(CQ6 (가)).** 금액 칸은 모두 `integer` 다. 주문의 상품 합계·할인·배송비·합계와 품목 단가는 `0 ~ Money.MAX_AMOUNT(2,000,000,000)` CHECK 를 단다. 품목 할인은 `≤ 단가 × 수량`(bigint)이다. 품목 금액은 생성 열이라 넘치면 22003 으로 막힌다. 셈은 `long` 과 `Math.multiplyExact`·`addExact` 다. **주문의 상한 검사는 하나다: `상품 합계 + 배송비 ≤ MAX_AMOUNT`.** 넘으면 422 「한 번에 주문할 수 있는 금액(20억 원)을 넘습니다. 수량을 줄이세요」. 이 검사 하나로 상품 합계·품목 금액·합계가 모두 `integer` 안에 든다(할인 ≥ 0, 품목 ≥ 0). 단가 불변식 `0 ≤ 기본가 + 차액 ≤ MAX` 는 **주문 때 다시 계산한다**(A2-1 ③). 어긋나면 그 줄은 「판매하지 않음」이다 | 원문 `amount.go:18-23` 의 `MaxAmount`·`:108-131` `Total`(확인), 개요 1.4 계산(수량 999 에서 단가 약 2,149,633원 초과면 `integer` 곱이 넘친다). 3-B 장바구니 문구와 같다(`CartPage` 5.4) | 합계 상한을 따로 더 높게 — 칸이 `integer` 라 둘 수 없다. `bigint` 칸(CQ6 (나)) — 승인된 결정 밖 |
| **C-3** | **V23 은 표 넷이다**(4절 전체 DDL). **칸은 이 단계가 쓰는 것만 둔다.** `delivered_at`·`confirmed_at`(3-F)과 `settled_quantity`(3-G)는 쓰는 단계의 마이그레이션이 `ADD COLUMN` 한다. 색인도 같다: 3-C 의 질의가 쓰는 것(품목의 `product_id`·`variant_id` — 상품 지우기의 RESTRICT 검사)만 둔다 | 개요 1.3 「표의 칸은 그 칸을 쓰는 단계의 마이그레이션이 더한다」(Phase 2 규칙). NULL 칸 `ADD COLUMN` 은 표를 다시 쓰지 않는다(추정 — PostgreSQL 11+ 의 메타데이터 변경) | 원문 칸을 지금 모두 — 쓰지 않는 칸의 뜻을 지금 굳힌다 |
| **C-4** | **FK.** `order_items.product_id`·`variant_id` 는 **NOT NULL RESTRICT** 다. 주문된 상품·조합은 물리 삭제할 수 없다. `orders.user_id`(NULL = 비회원)·`order_items.order_id`·`order_agreements.*` 도 RESTRICT 다. A-502 상품 지우기의 RESTRICT 위반(23001, 제약 `order_items_product_fkey`·`order_items_variant_fkey`)은 409 「주문된 상품은 지울 수 없습니다. 숨기세요」다. 지금은 `refusal` 이 23505·23503 만 봐서 500 이다(`ProductsController.java:184-191`, 확인) | 원문 30 3-1 FK 표 75~78행(확인). 3-A2 A2-5·R-15 「그 409 갈래는 … 3-C 가 더한다」(확인). RESTRICT 위반 SQLState 23001(3-A1 실측). 3-D 만료와 3-G 취소는 `variant_id` 로 재고를 되돌린다 | `variant_id` SET NULL — 만료·취소가 어느 조합의 재고를 되돌릴지 잃는다. 관리 화면의 상품 링크도 잃는다 |
| **C-5** | **지우기·고치기 거부 트리거.** 함수 하나 `commerce_refuse_change()` 를 쓴다(4절). ① `orders`·`order_items` 는 `BEFORE DELETE`, `order_agreements` 는 `BEFORE UPDATE OR DELETE` 행 트리거다. ② **한 번 정해지면 그대로인 칸**은 `BEFORE UPDATE OF <칸 목록>` 이다 — `orders` 의 `id, order_no, user_id, subtotal_amount, discount_amount, shipping_fee, total_amount, created_at`, `order_items` 의 `id, order_id, product_id, variant_id, product_name, option_label, sku, unit_price, quantity, discount_amount, created_at`(두 표의 `id`·품목 `created_at` 은 3-C 독립 최종 검토 F-1 — 이후 단계의 FK 가 `id` 를 가리킨다). 목록 칸이 `SET` 에 있으면 값이 같아도 거부된다. 상태·`updated_at`·연락처 칸과 이후 단계가 더하는 칸(`delivered_at`·`settled_quantity` 등)은 목록 밖이라 막히지 않는다. ③ `terms` 는 `BEFORE DELETE`, `retired_at` 밖의 모든 칸의 `BEFORE UPDATE OF`, 그리고 `retired_at` 이 이미 값이거나 NULL 로 가는 UPDATE 를 막는 `WHEN` 트리거다 — `retired_at` 의 NULL → 값 한 번만 지난다(C-20). **TRUNCATE 는 막지 않는다**(R-15). 앱에는 TRUNCATE 길이 없다. 기존 시험 여섯 클래스가 `TRUNCATE products, categories CASCADE`(+`carts`)로 정리하는데, CASCADE 가 `order_items` 까지 비운다. TRUNCATE 트리거를 걸면 그 `@AfterEach` 가 모두 깨진다 | 원문 30 「돈·재고 불변식」 「주문·품목·결제·환불 행이 지워지지 않음 — RESTRICT 만으로는 자식이 없는 행을 막지 못했다(00023)」(1462행, 확인). 원문 50 「배포된 약관 버전은 수정하지 않는다」. 기존 꼴(`V3__admin_shell.sql:28-50`, 확인), 원문 `schema.sql:2037` `operation_logs_no_update_cols`(확인). `UPDATE OF` 는 목록 칸이 `SET` 의 대상이면 값이 같아도 발화한다(PostgreSQL `CREATE TRIGGER` 문서, context7 확인). 이 표들의 FK 는 모두 RESTRICT 라 FK 동작이 내부 UPDATE 를 내지 않는다 — `V3__admin_shell.sql` 의 `WHEN`(SET NULL 통과)이 여기에는 필요 없다. 원문의 이후 단계 UPDATE 는 모두 목록 밖이다(14절 I-3). 정리 문장(`CartApiTest.java:73`·`ProductsApiTest.java:141` 등, 확인) | TRUNCATE 트리거(원문 `operation_logs` 꼴) — 위 시험 정리가 깨진다. DELETE 만 막기(첫 판) — 금액·스냅샷·동의의 약관 id 가 UPDATE 로 바뀐다. 합계 CHECK 는 칸끼리의 어긋남만 막고, 넷을 함께 고친 행은 막지 못한다(독립 검토 I-3) |
| **C-6** | **상태 값(CQ14 (나)).** 영문 코드 16개다(5.1 표). **CHECK 에 16개를 지금 모두 넣는다**(`orders_status_check`). 3-C 가 쓰는 값은 `payment_pending` 하나뿐이다. 3-D~3-H 는 마이그레이션 없이 전이만 더한다. 종료 상태는 넷이다: `payment_failed`·`confirmed`·`cancelled`·`refunded`. enum 과 CHECK 목록이 같음을 시험이 단언한다(P3C-2) | 원문 30 `orders.status` CHECK 16개(1059~1064행, 확인), 원문 14 5절 표(확인). 개요 2.0 제약 3 「상태 값 표현은 첫 주문 마이그레이션에 굳는다」 | 단계마다 값 더하기 — 돈 표에 `ALTER … DROP/ADD CONSTRAINT` 가 단계마다 생긴다(검증이 표를 훑는다). 한국어 값(CQ14 (가)) |
| **C-7** | **전이 표와 쓰는 문장.** `OrderStatus` 의 `canMove(to)` 가 허용 전이 25개만 참이다(5.2). 상태를 쓰는 문장은 하나다: `UPDATE orders SET status = :to, updated_at = now() WHERE id = :id AND status = :from`. 이것을 `OrderStatus.move(jdbc, id, from, to)` 에 둔다. 표 밖 전이는 `IllegalStateException`(코드 결함)이다. 0행이면 `false` 이고, 부른 쪽이 409 「주문 상태가 바뀌었습니다」로 바꾼다. **비교-교환의 뜻**: 같은 주문에 동시 전이 둘이 오면 뒤 UPDATE 가 행 잠금을 기다린다. 잠금이 풀리면 술어를 새 판으로 다시 보고 0행이 된다. 읽어 둔 상태가 쓰는 순간에도 맞을 때만 쓴다. **3-C 에는 운영 호출처가 없다**(주문 생성은 INSERT). 원시 연결 경쟁 시험으로 뜻을 고정한다(P3C-17, R-2) | 원문 14 5절 동시성 행 「주문 상태를 쓰는 길은 하나(`moveOrder` — 상태머신·비교-교환)」(확인), 원문 86 5.5, 개요 3-C 범위 「코드 표 하나 + 비교-교환」 | 전이 표를 DB 트리거로도 — 표가 둘이 된다(CQ14). 관리 드롭다운의 상태를 그대로 쓰기 — 원문 81 위험표의 「가장 흔한 구현 실수」 |
| **C-8** | **전이 로그.** 주문 생성(`[*] → payment_pending`)은 작업 로그 대상이 아니다. 원문 15 7절 표에 공개 주문이 없다. 관리자가 일으키는 전이(A-506·A-507·A-508·A-511)는 `move` 와 **같은 트랜잭션**에서 `recordInTx` 로 남긴다(CQ13). 동작 이름은 처음 쓰는 3-F 가 더한다. `recordInTx` 는 `Actor` 를 받으므로, 시스템 전이(3-D 만료)의 같은 트랜잭션 기록 갈래는 3-D 가 정한다. 3-C 는 `Action` 을 더하지 않는다(약관 추가 `TERMS_CREATE` 만 — C-20) | 원문 15 7절 「이 표에 없는 SC-5 화면은 기록하지 않는다」(확인). `OperationLog.recordInTx`(`OperationLog.java:92-104`, 확인) | 주문 생성마다 기록 — 원문 표 밖. 손님의 이메일이 작업 로그 요약에 실린다 |
| **C-9** | **주문 생성의 판정 순서와 잠금**(2.2·2.3). ① 장바구니 행 `FOR UPDATE` → ② `site.type` 행 `FOR SHARE` → ③ 상품 행 id 순 `FOR KEY SHARE` → ④ 조합 행 id 순 `FOR NO KEY UPDATE` → 잠금 뒤 새 문장으로 줄 읽기 → 판정·금액 → INSERT 셋 → 재고 증감 한 문장 → 산 줄 지우기. 각 겹의 쓸모는 셋이다. **①은 줄 집합을 묶는다.** 담기·병합이 ①에서 기다리므로, 5 가 읽는 줄의 조합은 모두 ④가 잠근 것이다(멱등의 한 겹이기도 하다 — C-12). **③은 교착을 막는다.** 상품 지우기는 상품 행을 `FOR UPDATE` 로 쥔 채 CASCADE 로 조합을 지우려 한다. 주문이 조합을 쥔 채 `order_items` INSERT 의 FK 검사(상품 `KEY SHARE`)를 기다리면 서로를 기다린다. **④는 재고 판정을 정확하게 한다.** 마지막 둑은 `CHECK (stock >= 0)` 이다 | 원문 19 P-406 「`FOR UPDATE` 로 다시 읽어」(확인), 원문 30 잠금 순서·「재고 잠금은 `FOR NO KEY UPDATE`」(1475~1487행, 확인), 3-A2 A2-8(상품 고치기·조합 저장은 `NO KEY UPDATE` — `KEY SHARE` 와 충돌하지 않는다), 3-B B-17·10절 「장바구니 행을 `orders` 앞에」. `ORDER BY id FOR NO KEY UPDATE` 가 정렬한 차례로 잠근다(3-A2 실측) | 조합만 잠그기(원문) — 상품 지우기와 교착. 상품을 `FOR SHARE` 로 — 상품 고치기를 주문마다 막는다 |
| **C-10** | **받는 칸**은 아홉이다(3절 표): `orderer_email`(비회원만 — 회원은 무시하고 계정 주소), `orderer_phone`, `receiver_name`, `receiver_phone`, `postcode`, `address1`, `address2`, `delivery_memo`, `agreed_terms`. 글자 칸은 앞뒤를 떼고 NFC 로 맞춘 뒤 본다. 이름·주소는 `SiteName.error`(제어 문자·보이지 않는 글자만 → 422) 꼴이고, 선택 칸(상세 주소·요청사항)은 `SiteName.optionalError` 다. 상한은 원문 30 3-2(이름 100·주소 200·요청사항 200)다. 전화는 숫자와 `-` 만 받는다(국내 배송 — `+` 없음). 숫자 8~15개, 20자 이하다. **저장은 숫자만이다**(`010-1234-5678` → `01012345678` — 3-F 비회원 조회가 그대로 견준다, 독립 검토 M-1). 우편번호는 숫자 5자리다(R-7). 비회원 이메일은 `EmailCheck.error` 를 지나 소문자로 둔다. `agreed_terms` 는 50개까지다. 넘으면 422 `errors.agreed_terms` 다(독립 검토 M-14). **모르는 칸은 무시한다** — `amount`·`price`·`discount`·`total`·`shipping_fee`·`status`·`order_no`·`user_id`·`cart_id`·`unit_price` 가 실려도 결과가 같다(P3C-5) | 원문 19 P-406 입력·「받지 않는 필드」(1081~1106행, 확인), 원문 19 C9. 이 앱의 Jackson 은 모르는 칸을 무시한다(3-A2 P3A2-2 실측). `SiteName`(`SiteName.java:28-38`)·`EmailCheck`(`EmailCheck.java:31-47`, 확인) | 모르는 칸 400 — 앱 전체의 Jackson 설정이 바뀐다. 금액 칸을 받아 대조 — 원문 C9 「파싱조차 하지 않는다」 |
| **C-11** | **거절 갈래.** 422 `errors.*`: 칸 검사, 필수 약관 미동의(`errors.agreed_terms`). 422 문구: **살 수 없는 줄**(숨김·판매 중지·단가 불변식 밖·재고 부족) — 「구매할 수 없는 상품이 있습니다: 「티셔츠」(빨강 / L) 재고 2개, …」(앞 셋과 「외 n개」), 20억 초과. 409: 빈 장바구니(주인 없음 포함), 약관이 바뀜(C-20), 쇼핑몰이 닫힘(`site.type` ≠ shop). 403: CSRF, 인증 전 회원(「이메일을 확인한 뒤 주문할 수 있습니다」). 429: 한도(비회원 IP·회원 계정 — C-15). **살 수 없는 줄이 하나라도 있으면 아무것도 쓰지 않는다** | 원문 19 P-406 오류 표(확인), 3-B 담기의 422(재고)와 같은 코드, 원문 12 P-405 「주문서를 다 쓴 뒤에 거절하지 않는다」 — 화면은 GET 단계에서 막는다(C-24) | 살 수 있는 줄만 주문 — 고객이 본 합계와 다르다 |
| **C-12** | **멱등은 장바구니가 진다 — 두 겹이다.** ⓐ 같은 장바구니의 둘째 주문 생성은 ①에서 첫째의 커밋을 기다린다. ⓑ ①이 없어도 둘째는 ④에서 같은 조합을 기다린다. 그 뒤 **잠금 다음의 새 문장**(2.2 5)으로 줄을 읽어, 첫째가 지운 줄을 본다. 어느 쪽이든 둘째는 빈 장바구니를 보고 409 다. 응답을 잃고 다시 보내도, 두 번 눌러도 주문은 하나다. 따로 멱등 키를 두지 않는다. 한 겹만 빼도 다른 겹이 막는다(8.2). 대가: 첫 응답을 잃은 고객은 409 「장바구니가 비었습니다」를 본다. 화면은 이 409 에 「방금 주문했다면 접수된 것입니다」를 덧붙인다(R-5). 비회원에게는 반만 참이다 — 주문은 있으나 찾을 길이 없다(11절, 독립 검토 M-3) | 원문 `order.go` 「장바구니를 비운다. 남겨 두면 뒤로 가기 한 번이 같은 것을 또 주문한다」(확인), 3-B 장바구니 행 UPSERT 잠금(B-9) | 요청 멱등 키 표 — 새 표·만료·정리. 줄을 잠금 **앞에서** 읽어 그 값으로 쓰기 — 동시 제출 둘이 모두 줄을 읽어 재고가 넉넉하면 주문이 둘 생긴다(V2b) |
| **C-13** | **회원·비회원.** 둘 다 주문한다(FR-603, 원문 19 P-406 「공개 SC-6」). **회원**: `Unverified.blocks` 면 403 이다(원문 86 1.14). `orderer_email` 은 계정 주소다. **비회원**: 이메일 확인 메일이 없다(꼴만, R-9). 주문 행에 장바구니 키를 두지 않는다. **주문 생성은 세션을 만들지 않는다.** 주인(키)이 없으면 질의 없이 409 다. **비회원 주문이 커밋되면 `request.changeSessionId()` 를 부른다**(3-B R-19·10절 — 심어 둔 세션으로 남의 주문 뒤를 따라가지 못하게). **접근 키 설계**(구현은 3-D·3-F): 회원은 `user_id` 술어다. 비회원은 ⓐ 같은 세션의 grant 속성(주문 id 목록 — 3-D 결제 준비가 처음 쓴다), ⓑ 비회원 조회의 `order_no` + 전화(숫자만 저장했다 — C-10) 또는 이메일(3-F)이다. 장바구니 키와는 관계가 없다 | CQ3 (가), 원문 30 `orders.orderer_phone` 「회원도 받는다」(1077~1086행, 확인), 원문 12 P-501 술어 `user_id = $2 OR id = ANY($grant)`(확인). `Unverified`(`Unverified.java:17-25`, 확인). 장바구니 키는 세션 속성에만 있는 난수다(B-7 ③) | 장바구니 키를 주문에 복사 — 세션 비밀이 두 표에 생긴다(원문 30 `guest_key` 와 같은 논리). 비회원 주문 막기 — FR-603 위반 |
| **C-14** | **주문번호.** `yyyyMMdd-` 뒤에 10자를 붙인다. 알파벳은 `34679ACDEFGHJKMNPQRTUVWXY` 25자이고 `SecureRandom.nextInt(25)` 로 뽑는다. 날짜는 JVM 기본 시간대다(CQ22 (가)). 순번이 아니다. 25^10 ≈ 9.5×10¹³ 이다. `orders_order_no_key` 충돌(23505)은 재시도 없이 500 이다(R-22, `ponytail:`) | 원문 `orderno.go`(혼동 글자를 뺀 알파벳·10자, 확인), 원문 30 3-2 「32자 — 사람이 입력한다」, 토스 `orderId` 6~64자(개요 1.4) | 순번 — P-502 의 IDOR 표면(원문 19) |
| **C-15** | **한도.** 제한기는 **전용 인스턴스** 하나다(`Views` 꼴, 키 상한 10,000). 키는 둘이다. **비회원**은 IP 당 **분당 10회**다(`ondolithj.rate-limit.order-guest-ip`, 키 `order\|<ip>`). **회원**은 계정 당 **분당 10회**다(`ondolithj.rate-limit.order-member`, 키 `order\|u:<user_id>`). 셈 자리는 주인 판정·회원 `Unverified` 뒤, 트랜잭션 앞이다(2.2 0). 칸 검사 422 와 주인 없음 409 는 세지 않는다. 트랜잭션 안의 거절(422·409)은 센다. 넘으면 429·`Retry-After` 다 | 주문 행은 지워지지 않는다(C-5). 결제 없는 주문은 재고를 잡는다(C-17 — 재고 묶기). 익명 담기 한도(분당 60, B-8)만으로는 분당 60건이다. 회원 담기에도 한도가 없다(`CartController.java:239` 의 `actor == null`, 확인) — 회원 계정 하나가 지울 수 없는 행과 재고 묶기를 끝없이 만든다(독립 검토 I-4). 계정 키는 IP 와 무관해 프록시 뒤에서도 사이트 전체가 한 버킷이 되지 않는다. 비회원의 프록시 뒤 한 버킷 한계는 3-B R-4 와 같다(D86 1.12) | 한도 없음(원문 15 4.3-2 에 P-406 없음) — 지울 수 없는 행이 쌓인다. 회원을 IP 로 세기 — 프록시 뒤에서 사이트 전체가 막힌다. 회원은 세지 않기(첫 판) — 계정 하나가 재고를 묶는다 |
| **C-16** | **개인정보와 오류 로그.** 주문 생성 트랜잭션의 `DataAccessException` 을 잡는다. ERROR 한 줄에 SQLState·제약 이름만 남기고, 원인 없는 `IllegalStateException("주문을 만들지 못했습니다")` 를 던진다(500). 갈래는 둘이다: 23514 `product_variants_stock_check` 는 422 재고 문구, 그 밖은 위 500 이다. 23514 갈래는 조합 잠금(C-9 ④)이 있으면 닿지 않는 둑이다. 잠금만 뺀 변이(V1 ①)의 실행 기록이 이 갈래를 덮는다(독립 검토 M-11). 앱 로그·작업 로그·오류 응답에 이메일·전화·주소가 없다. 422 문구는 입력 값을 되풀이하지 않는다 | `ApiErrors.unexpected` 는 예외를 스택째 남긴다(`ApiErrors.java:109-118`, 확인). CHECK 위반 메시지 「Failing row contains (…)」에 행 값이 든다(3-A2 A2-9 의 이유와 같다). `recordInTx` 꼴(`OperationLog.java:96-104`, 확인). 원문 86 5.10 | 그대로 두기 — 주문 행의 이메일·주소가 서버 로그에 남는다 |
| **C-17** | **재고 예약과 만료.** 3-C 에는 **임시 처리가 없다.** 3-C 만 머지된 동안 결제 없는 주문이 재고를 잡고, 미완결 주문 때문에 shop → cms 가 거부된다(R-3). 배포는 Phase 4 이고 3-D 가 임계 경로의 다음이다. **만료 시각 칸도 두지 않는다.** CQ9 (가)의 기준은 `created_at + 10분` 이다. 만료 질의의 색인 `(status, created_at)` 은 3-D 가 더한다 | 개요 3-C 위험 「배포 전이라 받아들인다」(265행, 확인), CQ9 (가)·원문 `payment.go`(개요 확인) | 관리자 수동 취소 — `payment_pending → cancelled` 는 원문 표에 없다. `expires_at` 칸 — CQ9 (가)와 겹친다 |
| **C-18** | **할인 배분(CQ17 (가)).** `Money.apportion(List<Long> amounts, long discount)` 이다. 조건은 금액이 모두 0 이상, `Σ ≤ Money.MAX_AMOUNT`, `0 ≤ discount ≤ Σ` 다(어기면 `IllegalArgumentException`). `S = 0` 이면 `d = 0` 이고 모두 0 이다(0 으로 나누지 않는다). 셈: `몫ᵢ = ⌊d·aᵢ / S⌋` 이고 나머지 `d − Σ몫` 을 `d·aᵢ mod S` 가 큰 줄부터 1원씩 준다. 같으면 앞 줄이 먼저다. 결과 합 = d, `0 ≤ 몫ᵢ ≤ aᵢ`. 곱은 `multiplyExact` 다 — `d ≤ S ≤ MAX` 라 `d·aᵢ ≤ 2×10⁹ × 2×10⁹ < 9.2×10¹⁸` 이다. Σ 상한이 이 곱을 보증한다(독립 검토 I-2). 공개 주문 생성은 `d = 0` 을 넘긴다. 결과는 `order_items.discount_amount` 스냅샷이다 | 원문 50 「할인 배분 — 품목 금액 비례 + 최대 나머지법」(237행, 확인), 개요 1.4·4.4. 마지막 줄 보정은 품목 CHECK 를 깬다: 품목 `[999, 1, 1]`·할인 1000 이면 `[998, 0, 2]` 다(셋째 줄 금액 1 초과). 최대 나머지법은 `[998, 1, 1]` 이다 | 마지막 줄 보정(주 세션 지시(2026-12-12) 의 예) — 위 반례. 할인 출처 만들기(CQ17 (나)) — 사용자 몫 |
| **C-19** | **배송비(CQ19 (나)).** 설정 키는 `shipping.flat_fee`·`shipping.free_threshold` 이고, 행이 없으면 0 이다. 값은 `text` 다. 정수가 아니거나 `0 ~ MAX` 밖이면 `IllegalStateException`(500)이다 — 0(무료)으로 떨어지지 않게(독립 검토 M-13). 주문서·주문 생성·A-512 GET 이 같은 읽기를 쓴다. `Money.shippingFee(subtotal, flat, threshold)` = `threshold > 0 ∧ subtotal ≥ threshold ? 0 : flat`(기준액 0 = 늘 유료, 기준액과 같으면 무료). 주문의 `shipping_fee` 에 저장한다. `total_amount = subtotal − discount + shipping_fee` 는 **DB CHECK** 다(한 행 안 — `bigint` 로 셈). `subtotal = Σ line_amount`·`discount = Σ 품목 할인` 은 표를 건너 앱 불변식이고 시험이 본다(P3C-4). A-512 API 는 `GET`·`POST /api/admin/shop/policy` 다. 본문은 `{shipping_flat_fee, shipping_free_threshold}` 이고 둘 다 필수다. `BigDecimal` → `Money.priceError(v, 0, MAX)` 를 지난다. 권한은 `settings.update` 이고 **재인증하지 않는다**(R-13). 저장과 같은 트랜잭션에서 `recordInTx(SETTINGS_UPDATE, "shipping.flat_fee=3000,…")` 로 바뀐 키와 값을 남긴다. 바뀐 것이 없으면 남기지 않는다 | 원문 50 배송비 정책(236행)·원문 `amount.go:91-100` `Fee`(확인), 원문 19 A-512(3797~3830행 — 「장바구니·주문서가 요청마다 읽는다」, 확인), 원문 15 5.3-1 「정책 등 일상 편집」은 재인증하지 않는다(확인). CQ13 (가) 「가격」과 같은 부류 — 주문 금액의 입력이다 | 원문처럼 역산 — CQ19 에서 거부. 반품·확정 칸까지 지금 — 쓰는 단계(3-F·3-H)가 더한다(개요 1.2 A-512 행) |
| **C-20** | **약관.** **A-207 은 추가만 한다.** `POST /api/admin/shop/terms` `{kind(1~50), version(1~20), body(평문 1~20,000 코드 포인트, 탭·줄바꿈 밖 제어 문자 422), effective_at(없거나 null 이면 저장 시각), is_required(필수)}` → 201 `{id}`. 종류·버전은 앞뒤를 떼고 NFC 로 맞춘 뒤 본다(`SiteName.error` — 제어 문자 422). 「이용약관」과 「이용약관 」이 두 종류가 되지 않게(독립 검토 I-5). 23505 는 제약 이름으로 가른다: `terms_kind_version_key` 409 「같은 버전이 이미 있습니다」, `terms_kind_effective_key` 409 「같은 종류에 시행 시각이 같은 버전이 있습니다」. 23514 `terms_no_backdate` 는 422 `errors.effective_at` 「시행 시각은 지금 이후여야 합니다」. 고치기·지우기 API 는 없다(R-11). 저장 뒤 `record(TERMS_CREATE, "<kind> <version>")` 를 남긴다. 목록 `GET` 은 모든 버전(본문 포함)과 `in_force`·`retired_at` 이다. **폐기**: `terms.retired_at`(NULL = 살아 있음)이다. 트리거가 NULL → 값 한 번만 허용한다(C-5). 폐기는 SQL 로만 한다 — 관리자 API·화면은 이 단계 밖이다(R-11). **시행 중** 판정: `retired_at IS NULL` 이고 `effective_at ≤ clock_timestamp()` 인 행 가운데 종류마다 가장 늦은 한 행을 고르고, 그 행의 `is_required` 를 본다. 폐기 조건은 `DISTINCT ON` 앞의 `WHERE` 다 — 가장 늦은 버전을 폐기하면 앞 버전이 다시 시행 중이다. 종류를 없애려면 그 종류의 버전을 모두 폐기한다. 시각은 `now()` 가 아니라 `clock_timestamp()` 다. `now()` 는 트랜잭션 시작 시각이라, 잠금을 기다린 주문이 그사이 시행된 버전을 놓친다(독립 검토 M-4). **주문 때(⑤)**: 제출 집합 ⊄ 시행 중 집합이면 409 「약관이 바뀌었습니다. 다시 확인해 주세요」(옛 버전·시행 전·없는 id). 시행 중 필수 ⊄ 제출이면 422 `errors.agreed_terms`. 시행 중 선택 약관에 동의하면 함께 기록한다. **P-411**: `GET /api/shop/terms/{id}` 는 `effective_at ≤ clock_timestamp()` 인 행만 200 이다. 폐기된 행도 200 이다 — 동의 이력이 가리킨다. 시행 전·없음·UUID 아님은 같은 404 몸이다. 시드는 없다(R-10) | 원문 19 A-207(2329~2372행), 원문 30 `terms`(1314~1355행 — 「필수만 걸러 놓고 최신을 고르면 옛 필수본이 계속 요구된다」), 원문 12 P-411(277~282행), 원문 50 소급 거부(266행, 확인). 원문 코드는 제출 id 를 확인 없이 기록한다(`order.go`, 확인) — 둘째 검사를 더했다 | 시행 전 버전 고치기(원문 A-207 의 일부 문장) — 이 단계는 추가만(주 세션 지시(2026-12-12)). 본문을 동의 행에 복사 — 원문 30 「복사하지 않는다」 |
| **C-21** | **A-201 전환 거부(⑧, GAP-10 ②).** `SiteTypeController` 의 쓰기를 트랜잭션으로 바꾼다: `site.type` 행 `FOR UPDATE` → 목표가 `cms` 면 미완결 주문 수를 센다 → UPSERT. 0건이 아니면 되돌리고 409 「완결되지 않은 주문이 N건 있습니다. 완결된 뒤 다시 시도하세요」다. `SETTINGS_DENIED "site.type open_orders=N"` 을 남긴다(시도 기록). **미완결 = 종료 상태 넷이 아닌 모든 주문**(`status NOT IN (…)`)이다. 상태가 늘어도 이 문장은 그대로다. 종료 목록은 코어 상수 하나다(코어는 commerce enum 을 import 하지 못한다). 시험이 그 상수와 enum 의 종료 집합이 같음을 본다. **주문 쪽**은 C-9 ② 다. 같은 행을 `FOR SHARE` 로 잡고 값이 `shop` 인지 본다. 아니면 409 「쇼핑몰이 닫혀 주문할 수 없습니다」. 이것이 「처리기 안 유형 검사 없음」의 **유일한 예외**다. 그래서 `GatingTest` P3A1_3 을 좁힌다(R-16). commerce 소스 전체에서 `site.type` 글자는 정확히 한 번이고, 그 한 번은 주문 생성 파일의 문장 글자 `SELECT value FROM settings WHERE key = 'site.type' FOR SHARE` 안이다. 주석에도 `site.type` 을 쓰지 못한다. `SiteMode` 는 0 이다(독립 검토 M-15). 좁히기는 `FOR SHARE` 를 넣는 Task 의 커밋 안이다(독립 검토 I-1, 10절) | 원문 13 전환 규칙표·「미완결 = 종료 상태에 도달하지 않은 주문 전부, 배송완료도」(57~74행, 확인), 원문 19 A-201 동시성·「P-406 쪽 … 유일한 예외」·409 문구(1920~1951행, 확인), 원문 85 GAP-10 ②(확인). 전환이 202 를 보낸 뒤 컨텍스트가 닫힐 때까지 옛 shop 컨텍스트가 주문을 받는다 — 주문 쪽 확인이 없으면 그 틈의 주문이 cms 에 남는다. 지금 전환은 자동 커밋 UPSERT 한 문장이다(`SiteTypeController.java:85-87`, 3-A1 Ruling 2, 확인) | 주문 쪽 잠금을 코어 도우미로 감싸 글자 검사를 비켜 가기 — 검사의 뜻을 숨긴다. `orders` 표 잠금(`LOCK TABLE`) — 202 뒤의 틈을 막지 못한다 |
| **C-22** | **관리자 주문 목록·상세(A-504·A-505)는 범위 밖이다**(3-F). 3-C 만 머지된 동안 주문은 SQL 로만 본다 | 개요 1.5 W3-30 「주문 관리(A-504~506·510) → 3-F」, 개요 3-C 범위에 없음(확인). `order.view` 키도 3-F 가 심는다(CQ15) | 목록만 먼저 — 3-F 의 기간 조회·「주문 있음」 모드와 갈라진다 |
| **C-23** | **권한.** 새 권한 키가 없다. 주문서·주문 생성·P-411 은 `@PublicApi` 다. A-207·A-512 는 `@AdminPermission(SETTINGS_UPDATE)` 다(원문 15 2.2 의 `settings.update` 행). 두 POST 는 `ReauthTargetsTest` 의 NOT_TARGETS 다 | 원문 15 2.2(98행 — A-207·A-512 가 `settings.update`, 확인), 5.3-1(확인), CQ15 (가) | `order.manage` 같은 새 키 — 쓰는 화면이 없다 |
| **C-24** | **화면.** 주문서는 `/checkout` 이다(예약어 — `/cart` 와 같은 꼴, R-4). 약관 보기는 `/shop/terms/:id` 다. 둘 다 `ShopRoute` 아래이고 storefront chunk 의 화면이다. 장바구니에 「주문하기」를 둔다. 관리 화면은 「약관」·「커머스 정책」 둘이고 `shop` chunk 의 표에 든다. 6절 | CQ12 (가)·CQ18 (나), 3-B B-15. 예약 슬러그에 `checkout` 이 있다(`reserved-slugs.txt`, 확인) | `/shop/checkout` — 동작은 같고 원문 경로와 다르다 |

---

## 2. 동작 — 판정 순서와 잠금

처리기는 `TransactionTemplate` 을 쓴다(3-A1~3-B 와 같다). 주인 정하기는 장바구니와 같다(B-10). 회원은 `user_id` 이고, 비회원은 `getSession(false)` 의 `ondolithj.cart_key` 다.

### 2.1 주문서 `GET /api/shop/checkout`

1. 주인이 없으면 질의 없이 빈 응답이다. 세션을 만들지 않는다.
2. 질의 넷: 줄(장바구니 보기와 같은 줄 읽기·판정 — C-1)·라벨용 옵션·배송 설정 두 키·시행 중 약관이다. 약관 질의는 `SELECT DISTINCT ON (kind) id, kind, version, is_required FROM terms WHERE effective_at <= clock_timestamp() AND retired_at IS NULL ORDER BY kind, effective_at DESC` 다(C-20). 질의 수는 줄 수와 무관하다.
3. `subtotal_amount` 는 `ok` 줄의 합이다(장바구니 `total` 과 같다). `shipping_fee`·`total_amount` 는 C-19 식으로 셈한다. `over_limit` 은 `subtotal + fee > MAX` 다. 장바구니의 `over_limit`(상품 합계만)은 바꾸지 않는다(R-24).

### 2.2 주문 생성 `POST /api/shop/orders`

0. 트랜잭션 밖. 칸 검사(C-10) → 422. 주인이 없으면(키 없는 익명) 질의 없이 409 「장바구니가 비었습니다」 — 한도를 세지 않는다(독립 검토 M-6). 회원이면 `Unverified.blocks` → 403. 한도(C-15 — 비회원 IP·회원 계정) → 429.
1. `SELECT id FROM carts WHERE <주인> = ? FOR UPDATE` 다. 없으면 409(빈 장바구니). **같은 장바구니의 담기·병합·둘째 주문이 여기서 줄을 선다** — 그래서 5 의 줄이 4 가 잠근 조합 밖으로 늘지 않는다.
2. `SELECT value FROM settings WHERE key = 'site.type' FOR SHARE` 다. `shop` 이 아니거나 행이 없으면 409(쇼핑몰이 닫힘).
3. `SELECT p.id FROM products p WHERE p.id IN (SELECT v.product_id FROM cart_items ci JOIN product_variants v ON v.id = ci.variant_id WHERE ci.cart_id = ?) ORDER BY p.id FOR KEY SHARE` 다.
4. `SELECT v.id FROM product_variants v WHERE v.id IN (SELECT variant_id FROM cart_items WHERE cart_id = ?) ORDER BY v.id FOR NO KEY UPDATE` 다.
5. **잠금 뒤 새 문장으로** 줄을 읽는다. 장바구니 보기와 같은 줄 읽기(C-1)를 `c.id = ?`(1 의 장바구니)로 부른다. 칸은 보기의 칸에 `v.sku` 를 더한 것이고, 차례는 `ci.created_at, ci.id` 다. 옵션 질의 하나(라벨)가 따른다. 0줄이면 409(빈 장바구니).
   - 1 의 잠금이 담기·병합을 막으므로 줄이 늘지 않는다. 그사이 같은 주인의 수량 변경·빼기는 이 읽기에 반영된다. 그 뒤에 온 것은 늦은 쪽이 진다(R-5 — 자기 경쟁).
   - 조합 행은 4 가 쥐었다. 단가는 보기와 같은 `p.base_price::bigint + v.price_delta` 다. `integer` 끼리 더하지 않는다.
6. 판정(Java): 줄마다 차례로 본다.
   - 판매 여부: C-1 의 줄 판정(`p.is_visible ∧ v.is_visible ∧ unitPriceError 없음`)이다. 아니면 「판매하지 않음」이다.
   - 재고: `stock < quantity` 면 「재고 N개」(0 이면 「품절」)이다.
   - 하나라도 걸리면 422(C-11)이다.
   - 금액: `unit = base + delta`, `line = multiplyExact(unit, qty)`, `subtotal = Σ addExact` 다.
   - 배송비: `fee = shippingFee(subtotal, …)` 다. 설정 질의 하나를 쓴다. 값이 깨졌으면 500 이고 쓴 것이 없다(C-19).
   - 상한: `subtotal + fee > MAX` 면 422 다. `discount = 0` 이고 `shares = apportion(lines, 0)` 이다.
7. 약관: 시행 중 질의(2.1 과 같다) → C-20 의 두 검사 → 409 또는 422 다.
8. `INSERT INTO orders (order_no, user_id, status, subtotal_amount, discount_amount, shipping_fee, total_amount, orderer_email, orderer_phone, receiver_name, receiver_phone, postcode, address1, address2, delivery_memo) VALUES (…, 'payment_pending', …) RETURNING id` 다.
9. `order_items` 를 한 문장으로 넣는다(배열 `unnest`). 칸은 `product_name`·`option_label`(아래 표기)·`sku`·`unit_price`·`quantity`·`discount_amount` 다.
10. `order_agreements` 를 한 문장으로 넣는다(제출 집합 — 중복은 Java 에서 뺀다).
11. 재고 증감 한 문장: `UPDATE product_variants v SET stock = v.stock - d.q FROM unnest(?::uuid[], ?::int[]) AS d(id, q) WHERE v.id = d.id` 다. 조합은 장바구니에서 한 줄뿐이다(`cart_items_variant_key`). 그래서 `unnest` 에 같은 id 가 없다.
12. `DELETE FROM cart_items WHERE id = ANY(?::uuid[])` 다. 5 에서 읽은 줄만 지우고, 장바구니 행은 남긴다.
13. 커밋. 비회원이면 `request.changeSessionId()` 다(C-13). 응답 201 `{id, order_no, subtotal_amount, discount_amount, shipping_fee, total_amount}` 이다.
- 8~12 의 `DataAccessException` 은 C-16 이다. 질의 수는 줄 수와 무관하다(약 열셋).
- **옵션 표기(R-20)**: `option_label` 은 장바구니와 같은 `Options.label` 이다(「빨강 / L」). 옵션 없는 조합(`{}`)은 빈 글자다. 그룹은 셋까지이고 값은 50자까지라 200자 안이다(A2-2).

### 2.3 잠금 순서

| 경로 | 잡는 차례 |
|---|---|
| 주문 생성(C-9) | `carts`(한 행) → `settings`(`site.type`, SHARE) → `products`(id 순, KEY SHARE) → `product_variants`(id 순, NO KEY UPDATE) → 새 `orders`·`order_items`·`order_agreements` 행 → 조합 UPDATE(이미 쥠) → `cart_items` DELETE |
| 담기·병합·수량(3-B) | `carts` → `cart_items`(+조합 FK `KEY SHARE`) / `cart_items` 한 행 |
| 상품 고치기·옵션·조합 저장(3-A2) | `products`(NO KEY UPDATE) → `product_variants`(id 순) |
| 상품 지우기(3-A2) | `products`(FOR UPDATE) → CASCADE 로 조합·장바구니 줄 삭제 → `order_items` RESTRICT 검사 |
| 비우기(3-B) | `cart_items` 여럿 — 장바구니 행을 잡지 않는다 |
| 유형 전환(C-21) | `settings`(`site.type`, FOR UPDATE) → `orders` 세기(잠금 없음) |
| 전이(C-7, 3-D 이후) | `orders`(한 행) → … (A2-8 그대로) |

- 전체 순서는 `carts → settings(site.type) → orders → products → product_variants → order_items → payments` 다. 주문 생성의 `orders` 는 새 행이라 아무도 기다리지 않는다.
- **주문 ↔ 상품 지우기**: 둘 다 상품 행을 먼저 잡는다. 삭제가 먼저면 주문은 3 에서 기다린다. 삭제가 커밋되면 지워진 행은 잠금 결과에서 빠지고, CASCADE 로 줄도 사라져 5 가 보지 않는다. 그래서 여러 줄 장바구니는 남은 줄만으로 201 이다 — 손님이 주문서에서 본 줄과 다를 수 있고, 응답의 금액이 말한다(R-5, 독립 검토 M-19). 주문이 먼저면 삭제가 기다린다. 그 뒤 RESTRICT 23001 → 409 다(C-4).
- **주문 ↔ 조합 저장**: 상품은 `KEY SHARE`·`NO KEY UPDATE` 라 서로 막지 않는다. 조합은 양쪽 모두 id 오름차순이라 순환이 없다.
- **주문 ↔ 주문**: 장바구니가 다르면 조합 id 순에서만 줄을 선다. 같은 장바구니면 1 에서 줄을 선다.
- **주문 ↔ 비우기**(독립 검토 M-12): 비우기(3-B, `CartController.java:379-384`)는 장바구니 행을 잡지 않고 줄 여럿을 지운다. 주문의 12 도 줄 여럿을 지운다. 비우기가 5 와 12 사이에 커밋되면, 주문은 비우기 전에 읽은 줄로 만들어진다(자기 경쟁 — 늦은 쪽이 진다, R-5). 두 DELETE 가 줄을 다른 차례로 잡으면 교착이고 한쪽이 500 이다. 같은 주인의 동시 조작뿐이라 받아들인다.
- **주문 ↔ 전환**: `settings` 한 행뿐이다. 전환이 먼저 쥐고 `cms` 로 커밋하면, 주문의 `FOR SHARE` 가 기다린 뒤 새 판을 읽어 409 다(9절 5 실측). 주문이 먼저면 전환의 `FOR UPDATE` 가 기다린다. 그 뒤 세기가 새 주문을 보고 409 다.
- 시험 연결에만 `lock_timeout` 을 건다(3-A2 관례). 교착은 PostgreSQL 이 한쪽을 되돌려 500 이다. 재시도는 없다(Phase 2 와 같은 한계).

### 2.4 전이 한 문장(C-7)

```java
// OrderStatus 안. 부르는 쪽의 트랜잭션에서 돈다. 표 밖이면 코드 결함이다
static boolean move(JdbcClient jdbc, UUID id, OrderStatus from, OrderStatus to) {
    if (!from.canMove(to)) throw new IllegalStateException(from + " → " + to);
    return jdbc.sql("UPDATE orders SET status = ?, updated_at = now() WHERE id = ? AND status = ?")
        .params(to.code(), id, from.code()).update() == 1;
}
```

`orders.updated_at` 은 `move` 만 올린다. 진입 시각 칸(`delivered_at` 등)은 그 칸을 더하는 단계가 같은 문장에 더한다.

### 2.5 유형 전환(C-21)

`reauth.require` → 최고 관리자 → `type` 검사 → 트랜잭션: ① `SELECT value FROM settings WHERE key = 'site.type' FOR UPDATE`(행이 없으면 잠글 것이 없다 — 그때 뜬 모드는 cms 라 주문 생성이 없다) ② 목표가 `cms` 면 `SELECT count(*) FROM orders WHERE status NOT IN (<종료 넷>)`, 1 이상이면 예외로 되돌린다 ③ 기존 UPSERT. 커밋 뒤 기록과 202·204 는 3-A1 그대로다. 409 는 재기동하지 않는다.

### 2.6 약관·정책 저장

- 약관 추가는 자동 커밋 INSERT 한 문장이다. 종류·버전은 앞뒤를 떼고 NFC 로 맞춘 값이다(C-20). `effective_at` 이 없으면 `COALESCE(?, now())` 다. 소급은 DB CHECK 가 막고 23514 를 422 로 바꾼다. 앱 시계와 DB 시계를 견주지 않는다.
- 정책 저장은 한 트랜잭션이다: 키 둘 UPSERT(바뀐 키만 `RETURNING`) → 바뀐 것이 있으면 `recordInTx` 다. 기록이 실패하면 저장도 되돌린다(3-A2 P3A2-12 꼴).

---

## 3. API

모든 JSON 칸은 snake_case 다. 응답 코드는 기존 꼴대로 OpenAPI 애너테이션에 적는다.

| 메서드·경로 | 권한 | 요청 | 응답 | 오류 |
|---|---|---|---|---|
| `GET /api/shop/checkout` | `@PublicApi` | — | 200 `{items:[CartLine], subtotal_amount, shipping_fee, total_amount, over_limit, terms:[{id, kind, version, is_required}]}` | — |
| `POST /api/shop/orders` | `@PublicApi` | `{orderer_email?, orderer_phone, receiver_name, receiver_phone, postcode, address1, address2?, delivery_memo?, agreed_terms:[uuid]}` | 201 `{id, order_no, subtotal_amount, discount_amount, shipping_fee, total_amount}` | 400(JSON·UUID 꼴)·403(CSRF·인증 전)·409(빈 장바구니·약관 바뀜·쇼핑몰 닫힘)·422·429 |
| `GET /api/shop/terms/{id}` | `@PublicApi` | — | 200 `{id, kind, version, body, effective_at, is_required}` | 404(시행 전·없음·UUID 아님 — 같은 몸) |
| `GET /api/admin/shop/terms` | `settings.update` | — | 200 `[{id, kind, version, body, effective_at, is_required, in_force, retired_at}]`(종류, 시행 시각 내림차순) | 401·403·429 |
| `POST /api/admin/shop/terms` | `settings.update` | `{kind, version, body, effective_at?, is_required}` | 201 `{id}` | 401·403·409·422·429 |
| `GET /api/admin/shop/policy` | `settings.update` | — | 200 `{shipping_flat_fee, shipping_free_threshold}` | 401·403·429 |
| `POST /api/admin/shop/policy` | `settings.update` | `{shipping_flat_fee, shipping_free_threshold}` | 204 | 401·403·422·429 |
| `POST /api/admin/site-type`(기존) | 그대로 | 그대로 | 그대로 | **+409**(미완결 주문) |
| `POST /api/admin/shop/products/{id}/delete`(기존) | 그대로 | 그대로 | 그대로 | **+409**(주문된 상품) |

- 요청 레코드는 받을 칸만 갖는다. 금액 칸은 `@Schema(implementation = Integer.class) BigDecimal` 이다(3-A2 꼴). `agreed_terms` 는 `List<UUID>` 이고, 빠지면 빈 목록이다.
- 주문 생성 응답에 개인정보를 싣지 않는다. 화면은 자기가 보낸 값을 안다.

---

## 4. 데이터 — `V23__orders.sql`

```sql
-- Phase 3-C: 주문·품목·약관·동의(원문 30 「Phase 3 — 커머스」). 금액은 integer 정수 원이고 상한은 Money.MAX_AMOUNT 다(CQ6).
-- 칸은 이 단계가 쓰는 것만 둔다 — delivered_at(3-F)·settled_quantity(3-G)는 쓰는 단계가 더한다(C-3).
CREATE TABLE orders (
    id              uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    -- 서버가 만든 무작위 번호(C-14). 토스 orderId 규칙 안이고, 사람이 치므로 32자 이하(원문 30 3-2)
    order_no        text        NOT NULL CONSTRAINT orders_order_no_key UNIQUE
                                CONSTRAINT orders_order_no_check CHECK (order_no ~ '^[A-Za-z0-9_-]{6,32}$'),
    -- NULL = 비회원. 주문 이력이 있는 계정은 지울 수 없다(원문 30 3-1, FR-212)
    user_id         uuid        CONSTRAINT orders_user_fkey REFERENCES users(id) ON DELETE RESTRICT,
    -- 원문 14 5절의 16개 전부(C-6). 전이 표는 Java OrderStatus 하나이고 이 목록과 같다(P3C-2)
    status          text        NOT NULL CONSTRAINT orders_status_check CHECK (status IN (
                                    'payment_pending', 'awaiting_deposit', 'paid', 'payment_failed',
                                    'preparing', 'in_transit', 'delivered', 'confirmed', 'cancelled', 'refunded',
                                    'return_requested', 'return_collected',
                                    'exchange_requested', 'exchange_collected', 'exchange_payment_pending', 'exchange_shipped')),
    subtotal_amount integer     NOT NULL CONSTRAINT orders_subtotal_check CHECK (subtotal_amount BETWEEN 0 AND 2000000000),
    discount_amount integer     NOT NULL CONSTRAINT orders_discount_check CHECK (discount_amount BETWEEN 0 AND subtotal_amount),
    shipping_fee    integer     NOT NULL CONSTRAINT orders_shipping_fee_check CHECK (shipping_fee BETWEEN 0 AND 2000000000),
    -- P-408 금액 대조의 단일 출처(원문 30). integer 끼리 더하면 넘쳐 22003 이 되므로 bigint 로 견준다(CQ19)
    total_amount    integer     NOT NULL CONSTRAINT orders_total_check CHECK (total_amount BETWEEN 0 AND 2000000000
                                    AND total_amount::bigint = subtotal_amount::bigint - discount_amount + shipping_fee),
    -- 회원도 받는다 — 계정과 무관하게 남아야 주문이 열린다(원문 30)
    orderer_email   text        NOT NULL CHECK (length(orderer_email) BETWEEN 3 AND 254),
    -- 전화는 숫자만 저장한다(C-10 — 하이픈을 뗀다). 3-F 비회원 조회가 그대로 견준다
    orderer_phone   text        NOT NULL CHECK (orderer_phone ~ '^[0-9]{8,15}$'),
    receiver_name   text        NOT NULL CHECK (length(receiver_name) BETWEEN 1 AND 100),
    receiver_phone  text        NOT NULL CHECK (receiver_phone ~ '^[0-9]{8,15}$'),
    postcode        text        NOT NULL CHECK (length(postcode) BETWEEN 1 AND 10),
    address1        text        NOT NULL CHECK (length(address1) BETWEEN 1 AND 200),
    address2        text        NOT NULL DEFAULT '' CHECK (length(address2) <= 200),
    delivery_memo   text        NOT NULL DEFAULT '' CHECK (length(delivery_memo) <= 200),
    created_at      timestamptz NOT NULL DEFAULT now(),
    -- 전이(move)만 올린다
    updated_at      timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE order_items (
    id              uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id        uuid        NOT NULL CONSTRAINT order_items_order_fkey REFERENCES orders(id) ON DELETE RESTRICT,
    -- 링크·재고 복원용이다. 표시는 스냅샷 칸만 쓴다(FR-612). 주문된 상품·조합은 물리 삭제할 수 없다(원문 30 3-1)
    product_id      uuid        NOT NULL CONSTRAINT order_items_product_fkey REFERENCES products(id) ON DELETE RESTRICT,
    variant_id      uuid        NOT NULL CONSTRAINT order_items_variant_fkey REFERENCES product_variants(id) ON DELETE RESTRICT,
    -- 스냅샷. products.name·product_variants.sku 와 상한이 같다(원문 30 3-2)
    product_name    text        NOT NULL CHECK (length(product_name) BETWEEN 1 AND 200),
    option_label    text        NOT NULL CHECK (length(option_label) <= 200),
    sku             text        CHECK (length(sku) BETWEEN 1 AND 64),
    unit_price      integer     NOT NULL CONSTRAINT order_items_unit_price_check CHECK (unit_price BETWEEN 0 AND 2000000000),
    quantity        integer     NOT NULL CONSTRAINT order_items_quantity_check CHECK (quantity BETWEEN 1 AND 999),
    -- 단가와 수량의 어긋남을 구조로 없앤다. 21.4억을 넘으면 22003 으로 저장되지 않는다(fail closed). 앱이 그 전에 422 다(C-2)
    line_amount     integer     GENERATED ALWAYS AS (unit_price * quantity) STORED,
    -- 배분된 할인 스냅샷(FR-626, C-18). 생성 열을 참조하지 않고 같은 식을 bigint 로 쓴다
    discount_amount integer     NOT NULL CONSTRAINT order_items_discount_check
                                CHECK (discount_amount >= 0 AND discount_amount::bigint <= unit_price::bigint * quantity),
    created_at      timestamptz NOT NULL DEFAULT now()
);
-- 상품 지우기의 RESTRICT 검사가 쓴다(상품 하나에 조합 최대 2,000 — 색인이 없으면 조합마다 표를 훑는다)
CREATE INDEX order_items_product_idx ON order_items (product_id);
CREATE INDEX order_items_variant_idx ON order_items (variant_id);

CREATE TABLE terms (
    id           uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    -- 고객이 그대로 읽는 이름(예: 이용약관). 허용 목록이 없다 — 코드가 종류로 분기하지 않는다(원문 19 A-207)
    kind         text        NOT NULL CHECK (length(kind) BETWEEN 1 AND 50),
    version      text        NOT NULL CHECK (length(version) BETWEEN 1 AND 20),
    -- 평문(원문 50). 화면은 글자로만 그린다
    body         text        NOT NULL CHECK (length(body) BETWEEN 1 AND 20000),
    effective_at timestamptz NOT NULL,
    is_required  boolean     NOT NULL,
    -- 폐기 시각(NULL = 살아 있음). 잘못 넣은 버전·종류를 시행 중에서 빼는 유일한 길이다 — SQL 로만, 관리 화면은 후속(R-11)
    retired_at   timestamptz,
    -- updated_at 이 없다 — 개정은 새 행이다(아래 트리거)
    created_at   timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT terms_kind_version_key UNIQUE (kind, version),
    -- 시행 시각이 같은 버전이 둘이면 「시행 중」이 정해지지 않는다(원문 00023). 시행 중 질의도 이 색인을 쓴다
    CONSTRAINT terms_kind_effective_key UNIQUE (kind, effective_at),
    -- 소급 시행 금지(원문 50)
    CONSTRAINT terms_no_backdate CHECK (effective_at >= created_at)
);

CREATE TABLE order_agreements (
    order_id  uuid        NOT NULL CONSTRAINT order_agreements_order_fkey REFERENCES orders(id) ON DELETE RESTRICT,
    -- 본문을 복사하지 않는다 — terms 행은 고칠 수 없고 RESTRICT 가 지우기를 막는다(원문 30)
    terms_id  uuid        NOT NULL CONSTRAINT order_agreements_terms_fkey REFERENCES terms(id) ON DELETE RESTRICT,
    agreed_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (order_id, terms_id)
);

-- 돈·동의 기록은 지우지 않는다(원문 30 「돈·재고 불변식」 — RESTRICT 만으로는 자식이 없는 행을 막지 못했다, 원문 00023).
-- 한계(V3 와 같다): 표 소유자는 DROP TRIGGER 할 수 있다 — 우리 코드의 사고를 막는다. TRUNCATE 는 막지 않는다(C-5).
-- 이 표들의 FK 는 모두 RESTRICT 라 FK 동작이 내부 UPDATE 를 내지 않는다 — V3__admin_shell 의 WHEN(SET NULL 통과)이 여기에는 필요 없다.
CREATE FUNCTION commerce_refuse_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    RAISE EXCEPTION '% 행은 % 할 수 없습니다', TG_TABLE_NAME, TG_OP;
END;
$$;
CREATE TRIGGER orders_no_delete BEFORE DELETE ON orders FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
-- id·번호·주인·금액은 한 번 정해지면 그대로다(id 는 이후 단계의 FK 가 가리킨다). 목록 칸이 SET 에 있으면 값이 같아도 거부한다.
-- 상태·updated_at 과 이후 단계가 더하는 칸(delivered_at 등)은 목록 밖이다(원문 operation_logs_no_update_cols 꼴)
CREATE TRIGGER orders_no_update_cols
    BEFORE UPDATE OF id, order_no, user_id, subtotal_amount, discount_amount, shipping_fee, total_amount, created_at ON orders
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER order_items_no_delete BEFORE DELETE ON order_items FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
-- id·스냅샷·created_at 은 주문 때 값이다(FR-612). 이후 단계의 정산 칸(settled_quantity, 3-G)은 목록 밖이다
CREATE TRIGGER order_items_no_update_cols
    BEFORE UPDATE OF id, order_id, product_id, variant_id, product_name, option_label, sku, unit_price, quantity, discount_amount,
    created_at ON order_items FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
-- 동의는 어느 칸도 바뀌지 않는다 — terms_id 가 바뀌면 동의 이력이 거짓이 된다
CREATE TRIGGER order_agreements_no_change BEFORE UPDATE OR DELETE ON order_agreements
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
-- 배포된 약관은 고치지 않고 지우지 않는다 — 동의 이력이 가리키는 본문이 바뀌면 이력이 거짓이 된다(원문 50).
-- 바뀌는 것은 retired_at 의 NULL → 값 한 번뿐이다(C-20)
CREATE TRIGGER terms_no_delete BEFORE DELETE ON terms FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER terms_no_update_cols
    BEFORE UPDATE OF id, kind, version, body, effective_at, is_required, created_at ON terms
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER terms_retire_once BEFORE UPDATE ON terms
    FOR EACH ROW WHEN (OLD.retired_at IS NOT NULL OR NEW.retired_at IS NULL) EXECUTE FUNCTION commerce_refuse_change();
```

- 권한 행이 없다(C-23). 카드번호·유효기간·CVC 칸이 없다(DEC-3.7). 결제 표는 3-D(V24)다.
- 커머스 표는 유형과 무관하게 늘 만든다(원문 20). 그래서 코어 전환의 `orders` 세기가 cms 로 뜬 DB 에서도 돈다.
- **DB 가 막는 것**: 금액 범위, 합계 식, 품목 할인 ≤ 품목 금액, 수량 1~999, 품목 금액 생성 열, 상태 16개, 전화 꼴(숫자만), 행 지우기, 주문의 번호·주인·금액 칸과 품목 스냅샷 칸 고치기, 동의 고치기, 약관 고치기(폐기 표시 한 번 밖)·지우기·소급·중복, 주문된 상품·조합·계정 지우기.
- **앱 불변식으로 남는 것**(시험 대상): `subtotal = Σ line_amount`, `discount = Σ 품목 할인`, 판매 중 조합의 단가 범위, 전이 표, 동의 집합(C-20).

---

## 5. 상태머신

### 5.1 상태 값(CQ14 (나))

| 원문 | 코드 | 종료 | 3-C 가 쓰나 | 들어오는 단계 |
|---|---|---|---|---|
| 결제대기 | `payment_pending` | | ✔(생성) | 3-C |
| 입금대기 | `awaiting_deposit` | | | 3-D·3-E |
| 결제완료 | `paid` | | | 3-D |
| 결제실패 | `payment_failed` | ✔ | | 3-D(만료) |
| 배송준비·배송중·배송완료 | `preparing`·`in_transit`·`delivered` | | | 3-F |
| 구매확정 | `confirmed` | ✔ | | 3-F |
| 취소·환불 | `cancelled`·`refunded` | ✔ | | 3-G |
| 반품접수·반품수거 | `return_requested`·`return_collected` | | | 3-H |
| 교환접수·교환수거·차액결제대기·교환발송 | `exchange_requested`·`exchange_collected`·`exchange_payment_pending`·`exchange_shipped` | | | 3-H |

### 5.2 전이 표 — 허용 25개, 나머지 231쌍은 거부

| 현재 | 다음 | 원문 주체 |
|---|---|---|
| `payment_pending` | `paid`·`payment_failed`·`awaiting_deposit` | P-408·A-508 / 만료 / 가상계좌 발급 |
| `awaiting_deposit` | `paid`·`payment_failed` | P-905·A-508 / 입금 기한 |
| `paid` | `preparing`·`cancelled` | A-506 / P-506·A-507 |
| `preparing` | `in_transit`·`cancelled` | A-506 / P-506·A-507 |
| `in_transit` | `delivered`·`refunded` | A-506 / A-507 |
| `delivered` | `confirmed`·`refunded`·`return_requested`·`exchange_requested` | P-510·자동 / A-507 / P-511 / P-512 |
| `return_requested` | `return_collected`·`delivered` | A-511 / A-511 거부 |
| `return_collected` | `refunded`·`delivered` | A-511 / 부분 반품 정산 |
| `exchange_requested` | `exchange_collected`·`delivered` | A-511 / A-511 거부 |
| `exchange_collected` | `exchange_shipped`·`exchange_payment_pending` | A-511(차액 ≤ 0 / > 0) |
| `exchange_payment_pending` | `exchange_shipped` | P-514 |
| `exchange_shipped` | `delivered` | 재배송 도착 |
| 종료 넷 | (없음) | — |

### 5.3 원문 W3-07 규칙의 표 판정

| 규칙 | 표에서 | 시험(P3C-2) |
|---|---|---|
| 표 밖 전이 거부 | 25쌍 밖 231쌍이 `canMove` 거짓 | 16×16 전수 |
| 역전이 없음 | 정방향 사슬 `payment_pending → paid → preparing → in_transit → delivered → confirmed` 에서 뒤 → 앞이 없다. 반품·교환 상태의 `→ delivered` 는 거부·정산·교환 복귀로 원문 표에 있는 전이이고, 사슬의 역전이가 아니다 | 사슬 i > j 의 모든 쌍 거짓 |
| `반품수거` 없이 `환불` 거부 | `return_requested → refunded` 거짓, `return_collected → refunded` 참. `in_transit`·`delivered → refunded` 는 A-507 의 환불(반품 흐름 밖)로 원문 표에 있다 | 해당 쌍 |
| 구매확정 뒤 반품 거부 | `confirmed` 에서 나가는 전이가 없다 | `confirmed → return_requested`·`exchange_requested` 거짓 |
| 종료 상태 | 넷은 나가는 전이가 없다. 넷 밖은 나가는 전이가 하나 이상 있다 | 집합 단언 |

---

## 6. 화면

공개 화면은 `features/storefront/` 의 lazy chunk 하나에 더한다(B-15). 관리 화면은 `features/admin/shop/` chunk 다. 쿼리 키는 `["shop", …]` 아래다. 금액은 `won()` 이고 모든 이름·본문은 텍스트 노드다.

### 6.1 라우트

- `App.tsx` 공개 셸에 두 줄을 더한다: `/checkout` → `ShopRoute screen="checkout"`, `/shop/terms/:id` → `ShopRoute screen="terms"`. `/:slug` 앞이다. cms·읽기 실패면 `NotFound` 이고 chunk 를 받지 않는다(P3B-19 꼴).
- `ADMIN_SCREENS` 에 두 행을 더한다: `shop/terms`(「약관」)·`shop/policy`(「커머스 정책」). 둘 다 `perm: "settings.update"`, `menu: true`, `shop: true` 다.

### 6.2 장바구니(`CartPage`)

- 줄이 있고, 모두 `ok` 이고, `over_limit` 이 아니면 「주문하기」 링크(`/checkout`)를 보인다. 아니면 링크가 없다. 이미 보이는 문구(3-B 5.4)가 까닭을 말한다.

### 6.3 주문서(`CheckoutPage.tsx`)

- `GET /api/shop/checkout` 을 읽는다. 비었으면 「장바구니가 비었습니다」와 「상품 보러 가기」다. 줄 하나라도 `ok` 가 아니거나 `over_limit` 이면 「구매할 수 없는 상품이 있습니다」(또는 20억 문구)와 「장바구니로」 링크다. **폼을 그리지 않는다**(원문 12 P-405).
- 위: 줄 목록(이름·라벨·수량·소계), 「상품 합계」·「배송비」(0 이면 「무료」)·「결제 금액」이다.
- 폼은 react-hook-form + zod 다. 칸마다 `<label>` 이 있고, 오류는 `aria-describedby` 다. 「주문하는 분」: 비회원은 이메일·전화, 회원은 이메일을 글자로 보이고(`useMe`) 전화만 받는다. 「받는 분」: 이름·전화·우편번호(`inputmode="numeric"`)·주소·상세 주소·배송 요청사항.
- 약관은 `<fieldset><legend>약관 동의</legend>` 다. 약관마다 체크박스 「[필수] 이용약관 (1.0)」 또는 「[선택] …」를 둔다. 「본문 보기」 링크는 `/shop/terms/<id>` 이고 `target="_blank" rel="noopener noreferrer"` 다(쓰던 주문서가 남게 — 원문 12). 필수를 다 고르기 전에는 보내지 않고 칸 오류를 보인다.
- 「주문하기」 → `POST /api/shop/orders`. **본문 키는 C-10 의 아홉뿐이다.** 금액 키가 없다(P3C-21).
- **201**: 폼 자리에 「주문을 접수했습니다」 패널(`role="status"`, 초점 이동)을 그린다. 주문번호·상품 합계·배송비·결제 금액을 보이고, 결제 단추는 없다(R-19). `["shop", "cart"]`·`["shop", "checkout"]` 을 무효화한다.
- **409·422 문구**: 서버 `detail` 을 알림으로 보이고 주문서를 다시 읽는다. 폼 값은 남는다. 409 「장바구니가 비었습니다」에는 「방금 주문했다면 접수된 것입니다」를 덧붙인다(C-12 — 비회원에게는 반만 참이다, 11절). **422 `errors.*`** 는 칸 아래에 보인다. 403·429 는 `useSave` 의 기존 문구다.

### 6.4 약관 보기(`TermsView.tsx`)

- `GET /api/shop/terms/:id` 를 읽는다. `h1` 은 「<종류> (<버전>)」이다. 시행일(지역 날짜)과 본문(`whitespace-pre-line` 텍스트)을 보인다. 404 는 `NotFound` 다.

### 6.5 관리 화면

- **약관(A-207, `TermsPage.tsx`)** 목록 표: 종류·버전·시행 시각·필수·「시행 중」 표지, 폐기된 행은 「폐기」 표지(폐기 단추는 없다 — R-11). 본문은 `<details>` 안의 텍스트다. 시행 중인 필수 약관이 없으면 경고 한 줄 「시행 중인 필수 약관이 없습니다. 주문서에 동의 항목이 나오지 않습니다」(원문 19 A-207 「거부하지 않고 경고」). 추가 폼: 종류·버전·본문(`textarea`)·시행(「지금」 또는 `datetime-local` → ISO)·필수 체크다. 저장은 `ConfirmButton` 「추가한 약관은 고치거나 지울 수 없습니다. 추가할까요?」를 거친다.
- **커머스 정책(A-512, `PolicyPage.tsx`)**: 칸 둘(「주문 배송비」·「무료 배송 기준액(0 이면 늘 유료)」)이다. 정수 칸은 `wholeText(0, MAX_AMOUNT)` 를 다시 쓴다(`ProductEditPage.tsx:34`, 확인). 미리보기는 `won()` 이다.
- 작업 로그 이름표 하나: `terms.create` 「약관 추가」(`OplogPage`).

### 6.6 접근성·좁은 화면·싱크·묶음 예산

- 화면마다 `h1` 하나다. 첫 진입 초점은 `h1` 이다. 상태 알림은 `role="status"`, 오류는 `SaveAlert` 다. 「[필수]」는 글자다(색에 기대지 않는다).
- 320px 에서 가로 스크롤이 없다(E2E). 폼은 한 줄에 칸 하나다.
- 싱크: `dangerouslySetInnerHTML`·`localStorage` 가 0이다. 약관 본문도 텍스트 노드다. `tests/html-sinks.test.sh` 예외 표는 그대로다.
- 묶음 예산(3-B 값에 기댄 추정): `storefront` 는 11.53 kB 에서 ≤ 35 kB 다. `shop` 은 25.63 kB 에서 ≤ 35 kB 다. `index` 는 +0.5 kB 이하다(라우트 두 줄). `AdminGate` 는 +0.5 kB 이하다(표 두 행·이름표). 「larger than 500 kB」는 0줄이다. 넘으면 단언을 줄이지 않고 멈춰 보고한다.
- 표지: cms 공개 JS 에 `/api/shop/` 가 없다(P3B-23 그대로). `api/admin/shop/terms` 는 `shop-*.js` 에만 있다.

---

## 7. 보안 점검 — 원문 86 에서 이 단계에 닿는 행

| D86 | 이 단계 |
|---|---|
| 1.12 프록시 뒤 IP | 비회원 주문 한도가 `ClientIp`(`remoteAddr`)다. 프록시 뒤에서는 사이트 전체가 한 버킷이다(R-6). Phase 4 필수 목록에 더한다. 회원 한도는 계정 키라 프록시와 무관하다 |
| 1.14 인증 전 계정 | 주문 생성 403(`Unverified.blocks`, P3C-12, V11) |
| 2.1 처리기 표시 | 새 처리기 일곱 모두 `@PublicApi` 또는 `@AdminPermission(SETTINGS_UPDATE)` 이고 commerce 패키지다(`checkCommerce`) |
| 2.5 대량 할당 | 주문 요청은 아홉 칸이다. 금액·상태·주문번호·주인 칸이 없다(P3C-5). 정책·약관 레코드도 받을 칸만 둔다 |
| 2.6 소유권은 SQL 술어 | 주문은 `<주인> = ?` 의 장바구니에서만 만든다. 본문의 `cart_id` 는 무시한다(P3C-14) |
| 2.7 `{id}` UUID | P-411 은 UUID 가 아니면 404 다 |
| 3.4·3.5 출력 인코딩 | 약관 본문·상품명·주소는 텍스트 노드다 |
| 3.10 오류가 내부를 말하지 않음 | 주문 생성의 DB 오류는 SQLState·제약 이름만 로그에 남기고 원인 없는 500 이다(C-16, P3C-11) |
| 4.1 바인딩 | 모두 바인딩이다. 주인 칸은 상수 둘이다(B-10) |
| 5.1 금액 | 서버 계산, 정수 칸 CHECK, `*Exact`, 합계 상한 하나, 합계 식 CHECK(V3a·V3b·V4·V5) |
| 5.5 전이 | 표 하나 + 비교-교환(P3C-2·17, V6·V7) |
| 5.7 재고 | 상품 `KEY SHARE` → 조합 id 순 `NO KEY UPDATE` → 증감 한 문장 → CHECK(P3C-8, V1) |
| 5.10 개인정보·비밀이 로그에 없다 | 이메일·전화·주소가 로그·작업 로그·오류 응답에 없다(P3C-11) |
| 5.11 기록 append-only | 주문·품목·동의는 DELETE 거부, 주문의 번호·주인·금액 칸과 품목 스냅샷 칸·동의는 UPDATE 거부, 약관은 폐기 표시 한 번 밖의 UPDATE·DELETE 거부(P3C-1, V8·V18) |
| 7.1·7.3 질의 수 | 주문서 넷, 주문 생성은 줄 수와 무관(P3C-20·4) |
| SC-6 | 금액이 정해지는 한 곳(2.2) |
| FR-710 | 새 경로 일곱이 cms 에서 지어낸 경로와 같은 404 몸이다(P3C-22). 전환 잠금(C-21) |

닿지 않는 행: 5.2~5.4·5.6·5.8~5.9·5.12~5.22(결제·환불·반품·웹훅), 4.8·4.14(업로드), 8.4·8.5.

**위협·위험**

| 위협 | 처분 |
|---|---|
| 금액 위변조 | 금액 칸이 요청에 없다. 실어도 무시한다(P3C-5) |
| 이중 주문(새로고침·두 번 누름) | 장바구니 행 잠금, 조합 잠금 뒤 새로 읽기, 장바구니 비우기(C-12, V2a·V2b) |
| 주문 중에 담은 줄이 잠그지 않은 조합으로 주문에 든다 | 장바구니 행 잠금(C-9 ①, V2a) |
| 과판매 | 조합 잠금 + 증감 한 문장 + CHECK(V1) |
| 재고 묶기(결제 없는 주문) | 비회원 IP 한도·회원 계정 한도(C-15, P3C-13, V19). 단건 대량(999 × 100줄)은 3-D 의 10분 만료가 유일한 둑이다 — 원문 설계의 한계(R-3) |
| 주문 금액·스냅샷을 나중에 고치는 우리 코드의 사고 | `UPDATE OF` 트리거(C-5, P3C-1, V18) |
| 상품 지우기와 교착 | 상품 `KEY SHARE` 를 먼저 잡는다(C-9 ③, P3C-16) |
| 전환 중 주문 | `site.type` 행 잠금 두 방향(C-21, V9·V10) |
| 개인정보 로그 | C-16(P3C-11, V12) |
| 세션 고정으로 남의 비회원 주문 따라가기 | 비회원 주문 커밋 뒤 세션 ID 바꾸기(C-13, P3C-13) |
| 약관 위조·소급 | 본문은 행 참조, `terms` 고치기·지우기 거부(폐기 표시 한 번만), 동의 고치기 거부, 소급 CHECK, 제출 ⊆ 시행 중(P3C-1·10, V13) |

---

## 8. 시험 계획

### 8.1 완료 기준

개요 3-C 완료 기준은 ①=P3C-8, ②=P3C-5, ③=P3C-6, ④=P3C-3, ⑤=P3C-10, ⑥=P3C-2, ⑦=P3C-1, ⑧=P3C-15 다. 경쟁 시험은 원시 연결이 잠금을 쥐고 `awaitLockWaiters(n)` 로 기다림을 확인한다. 질의 수는 `pg_stat_statements` 로 센다.

**데이터·순수 함수**

- **P3C-1** (`MigrationTest` 「V23_…」, W3-05 — 위반 INSERT·UPDATE·DELETE 가 실패한다) 판 목록 끝이 `23` 이고 권한 수는 그대로다. 23514: 상태 16개 밖 값(제약 이름 `orders_status_check`), 금액 음수·20억 초과, `discount > subtotal`, 합계 식 어긋남(`orders_total_check`, 20억 + 20억도 22003 이 아니라 23514), 품목 수량 0·1000, 품목 할인 > 단가×수량, 주문번호 꼴, 전화 꼴(하이픈·`+` 가 든 값, 숫자 7개), 칸 길이. 23505: 주문번호 중복, `(kind, version)`·`(kind, effective_at)` 중복, 동의 PK 중복. 23514 `terms_no_backdate`: 시행 시각이 과거다. 23001: 주문된 상품·조합 지우기, 주문 있는 사용자 지우기. **트리거**(9절 3 의 SQLState): 품목·동의가 **없는** 주문 행의 DELETE, 품목 DELETE, 동의 UPDATE·DELETE, 약관 DELETE(동의 유무와 무관). `orders` 의 목록 칸 일곱과 `order_items` 의 목록 칸 아홉을 **하나씩 같은 값으로** `SET` 하는 UPDATE 가 모두 실패한다(값이 같아도 거부). 약관의 `retired_at` 밖 칸 UPDATE, `retired_at` 값 → NULL·값 → 다른 값도 실패한다. **지나는 것**: `UPDATE orders SET status = 'paid', updated_at = now()`, 약관 `retired_at` NULL → 값(독립 검토 I-3·I-5). `line_amount` 는 `unit_price × quantity` 다. `information_schema.columns` 로 네 표의 칼럼 집합이 4절 그대로임을 단언한다(카드 칸 없음, `terms.retired_at` 있음). `TRUNCATE products, categories CASCADE` 는 여전히 된다(C-5).
  - 결과(3-C): `MigrationTest` 「V23_이_주문_표의_제약과_고치기_거부_트리거를_건다」(판 목록 끝 `23`, 권한 수 그대로, 칸 집합·CHECK·23505·23001·트리거·`TRUNCATE products, categories CASCADE`). 판 목록은 `SystemApiTest` 도 `23`
- **P3C-2** (`OrderStatusTest`, ⑥) 16×16 전수에서 허용이 정확히 5.2 의 25쌍이다. 5.3 의 다섯 규칙. enum 코드 집합 = CHECK 목록이다(통합 — `pg_get_constraintdef` 또는 16값 INSERT). 코어 전환 상수의 종료 목록 = enum 의 종료 집합이다.
  - 결과(3-C): `OrderStatusTest` 「P3C_2_16x16_전수에서_허용은_정확히_25쌍이다」·「P3C_2_정방향_사슬에_역전이가_없다」·「P3C_2_반품수거_없이_환불은_없다」·「P3C_2_구매확정에서_나가는_전이가_없다」·「P3C_2_종료_넷은_나가는_전이가_없고_나머지는_하나_이상」·「P3C_2_enum_코드_집합은_CHECK_목록과_같다」, `SiteTypeApiTest` 「P3C_2_코어_종료_목록은_OrderStatus_의_종료_집합과_같다」
- **P3C-3** (`MoneyTest`, ④) `apportion` 표(손으로 셈한 값): `[999,1,1]`·1000 → `[998,1,1]`, `[1,1,1]`·2 → `[1,1,0]`(같으면 앞 줄), `[5,5,5,1]`·15 → `[5,5,4,1]`, `[1]`·1 → `[1]`, `[0,0]`·0 → `[0,0]`(S = 0), `[100]`·0 → `[0]`, `[2_000_000_000]`·`2_000_000_000` → 그대로, `[1_000_000_000, 1_000_000_000]`·`2_000_000_000` → 그대로(Σ = MAX). 무작위 100표(줄 1~100, 금액 ≥ 0, **Σ ≤ MAX**, d 는 0~Σ — 독립 검토 I-2). 모두에서 합 = d, `0 ≤ 몫 ≤ 금액` 이고, S > 0 이면 `|몫 − d·a/S| < 1` 이다. `d > Σ`(`[0,0]`·1 포함)·`d < 0`·금액 음수·`Σ > MAX`(`[2_000_000_000, 1]`·0)는 `IllegalArgumentException` 이다. `shippingFee` 경계: 기준액 0 이면 늘 유료, 기준액 −1 은 유료, 같으면 0, 큰 값은 0. 원문 W3-08 의 두 검사: `commerce` 소스에 `double`·`float` 낱말이 없다(지금 0 — 확인). 주문 요청 레코드의 칸 이름에 `amount`·`price`·`total`·`discount`·`fee` 가 없다(리플렉션).
  - 결과(3-C): `MoneyTest` 「P3C_3_apportion_표」·「P3C_3_무작위_100표에서_합과_범위와_비례가_맞다」·「P3C_3_계약_밖은_IllegalArgumentException」·「P3C_3_shippingFee_경계」·「P3C_3_commerce_소스에_double_float_낱말이_없다」·「P3C_3_주문_요청_레코드에_금액_칸이_없다」(리플렉션 — 칸 수 아홉까지)

**주문 생성(`OrderApiTest`)**

- **P3C-4** 회원·비회원 각 한 번 주문한다. 배송비 3,000·기준액 50,000 에서 상품 합계가 기준 아래다(12,000 × 2 + 5,000 × 1 = 29,000 → 합계 32,000 — 배송비가 0 이 아닌 값으로 식을 본다, 독립 검토 M-9). 201 이고 행은 `payment_pending` 이다. `subtotal = Σ line_amount = Σ 단가×수량`, `discount = 0 = Σ 품목 할인`, 배송비는 설정대로, `total` 은 식대로다. 품목 스냅샷(이름·라벨·SKU·단가·수량)이 맞다. 재고가 수량만큼 줄었다. 산 장바구니 줄은 없고 장바구니 행은 남았다. 동의 행 = 제출 집합이다. 주문번호 꼴이 맞다. 회원은 `user_id`·계정 이메일(본문의 `orderer_email` 무시)이다. 비회원은 `user_id NULL`·소문자 이메일이다. 질의 수는 줄 1개와 20개에서 같다.
  - 결과(3-C): `OrderApiTest` 「P3C_4_비회원_주문은_201_이고_금액_스냅샷_재고_장바구니_동의가_맞다」·「P3C_4_회원_주문은_user_id_와_계정_이메일이다」·「P3C_4_질의_수는_줄_1개와_20개에서_같다」. 기본 전화 `010-0000-0000` 은 `01000000000` 으로 저장된다(계획의 `00000000000` 은 오기 — 주 세션 승인)
- **P3C-5** (②) 같은 장바구니 둘을 만든다. 하나는 본문에 `amount:1`·`price:1`·`unit_price:1`·`discount:999`·`total:1`·`shipping_fee:0`·`status:"paid"`·`order_no`·`user_id`·`cart_id` 를 싣고, 하나는 싣지 않는다. 두 주문의 금액 칸·상태·주인이 같은 규칙의 값이다(주문번호만 다르다).
  - 결과(3-C): `OrderApiTest` 「P3C_5_금액_상태_주인_칸을_실어도_결과가_같다」
- **P3C-6** (③) 주문 뒤 다음을 바꾼다: 상품 이름·기본가, 조합 차액·SKU, 옵션 그룹 이름(조합 판매 중지), 상품 숨김. 그래도 `order_items` 의 스냅샷 칸이 그대로다.
  - 결과(3-C): `OrderApiTest` 「P3C_6_주문_뒤_상품을_바꿔도_스냅샷이_그대로」
- **P3C-7** 살 수 없는 줄: 숨긴 상품·판매 중지 조합·재고 부족·재고 0·단가 불변식 밖(SQL 로 만든다). 각각 422 이고 문구에 그 상품명이 있다. 섞인 장바구니(좋은 줄 + 나쁜 줄 하나)도 422 다. 모두 주문·품목·동의 행이 0이고, 재고·장바구니가 그대로다. **20억 경계**(기준액 0 — 늘 유료): 단가 999,999,000 × 2 + 배송비 2,000 = 정확히 2,000,000,000 → 201, 배송비 2,001 → 422 이고 쓴 것 없음(독립 검토 M-9). 배송 설정이 깨졌으면(`shipping.flat_fee = 'abc'`) 500 이고 쓴 것 없음(C-19).
  - 결과(3-C): `OrderApiTest` 「P3C_7_살_수_없는_줄은_422_이고_상품명이_있으며_쓴_것이_없다」·「P3C_7_20억_경계는_정확히_20억이면_201_하나_넘으면_422」·「P3C_7_배송_설정이_깨졌으면_500_이고_쓴_것이_없다」
- **P3C-8** (①, 경쟁) 재고 1 인 조합을 비회원 A·B 가 하나씩 담는다. 원시 연결이 그 조합 행을 `FOR NO KEY UPDATE` 로 쥐고 둘을 보낸다 → `awaitLockWaiters(2)` → 놓는다. 하나는 201, 하나는 422 재고다. 재고 0, 주문 하나. 시간에 기대지 않는다.
  - 결과(3-C): `OrderApiTest` 「P3C_8_재고_1_에_동시_주문_둘은_201_하나_422_하나」(V1 ① 아래 진 쪽은 23514 → `STOCK_RACE` 422 — 갈래 기록)
- **P3C-9** (C-9 ①·C-12) 같은 요청을 차례로 두 번 보내면 둘째가 409 「장바구니가 비었습니다」이고 주문은 하나다. **두 번 누름(경쟁)**: 재고가 넉넉한 조합 A 한 줄. 원시 연결이 A 의 조합 행을 `FOR NO KEY UPDATE` 로 쥐고 같은 세션의 주문 둘을 보낸다 → `awaitLockWaiters(2)` → 놓는다. 201 하나, 409 하나, 주문 하나다. 조합 행을 쥐므로 ①이 있든 없든 기다림이 둘이다 — 한 겹을 빼는 변이 아래서도 시한에 걸리지 않는다. **주문 중 담기(경쟁)**: 줄 A 만 있는 비회원 장바구니. 원시 연결이 A 의 조합 행을 쥐면 주문이 ④에서 기다린다(`awaitLockWaiters(1)`). 그사이 같은 세션이 조합 B 를 담는다. 담기가 끝나거나 기다림이 둘이 될 때까지 본 뒤 놓는다 — 정상이면 담기가 ①의 장바구니 행에서 기다리고, V2a 아래에서는 담기가 먼저 끝난다(시한에 기대지 않는 Red). 주문에는 A 만 들고, 담기는 그 뒤 204 이며 장바구니에 B 가 남는다.
  - 결과(3-C): `OrderApiTest` 「P3C_9_같은_요청을_두_번_보내면_둘째는_409」·「P3C_9_두_번_누름은_주문_하나」·「P3C_9_주문_중_담은_줄은_주문에_들지_않고_장바구니에_남는다」
- **P3C-10** (⑤, 약관) 필수 미동의 → 422 `errors.agreed_terms` 다. 주문서를 읽은 뒤 새 버전(시행 시각 지금)을 넣고 옛 id 로 보내면 409 다. 시행 전 버전 id·없는 uuid → 409 다. 선택 약관에 동의하면 기록되고, 동의하지 않아도 201 이다. 약관이 없으면 빈 목록으로 201 이다. 「필수 → 선택」으로 개정한 종류는 옛 필수본을 요구하지 않는다. **폐기**(SQL): 폐기된 필수 종류는 요구하지 않고, 폐기된 버전 id 를 보내면 409 다. 가장 늦은 버전을 폐기하면 앞 버전이 시행 중이다(I-5). `agreed_terms` 51개는 422 `errors.agreed_terms` 다(M-14). 모든 거절에서 쓴 행이 없다.
  - 결과(3-C): `OrderApiTest` 「P3C_10_필수_미동의는_422_errors_agreed_terms」·「P3C_10_주문서를_읽은_뒤_새_버전이_시행되면_옛_버전_id_는_409」·「P3C_10_조합_잠금을_기다린_사이_시행된_새_버전이면_옛_id_는_409」·「P3C_10_시행_전_버전과_없는_id_는_409」·「P3C_10_선택_약관은_동의하면_기록되고_하지_않아도_201」·「P3C_10_약관이_없으면_빈_목록으로_201」·「P3C_10_필수에서_선택으로_개정한_종류는_옛_필수본을_요구하지_않는다」·「P3C_10_폐기된_필수_종류는_요구하지_않고_폐기된_버전은_409_이며_가장_늦은_버전을_폐기하면_앞_버전이_시행_중」·「P3C_10_agreed_terms_51개는_422_이고_50개는_칸_오류가_아니다」
- **P3C-11** **칸 검사**(주문 생성 Task): 칸마다 빈 값·상한+1·제어 문자 → 422 `errors.<칸>` 이다. 전화 꼴(`+82-10-1234-5678`·`010 1234 5678`·`010-1234-567a`·숫자 7개)·우편번호(`1234`·`123456`)·비회원 이메일 꼴도 422 다. `010-1234-5678` 은 `01012345678` 로 저장된다(M-1). NFD 로 보낸 이름이 NFC 로 저장된다. **개인정보 로그**(한도·세션·정화 Task): 합계 CHECK 를 어기게 하는 시험 트리거(BEFORE INSERT 로 `total_amount` 를 1 더한다)를 걸면 500 이다. 서버 출력에 주문자 이메일·전화·주소가 0회 나온다(P3A2-12 꼴).
  - 결과(3-C): `OrderApiTest` 「P3C_11_칸마다_빈_값_상한_제어_문자는_422」·「P3C_11_전화_꼴과_우편번호와_이메일_꼴은_422_이고_전화는_숫자만_저장」·「P3C_11_NFD_이름은_NFC_로_저장」·「P3C_11_agreed_terms_원소가_UUID_가_아니면_400」·「P3C_11_DB_오류는_500_이고_출력에_이메일_전화_주소가_없다」
- **P3C-12** 인증 필수 켬 + 인증 전 회원 → 403 이고 쓴 것이 없다. 인증 필수 끔 → 201 이다.
  - 결과(3-C): `OrderApiTest` 「P3C_12_인증_필수_켬에_인증_전_회원은_403_이고_쓴_것이_없다」·「P3C_12_인증_필수_끔이면_201」
- **P3C-13** (한도·세션, `RateLimitTest` 꼴) 비회원 주문 한도를 작게 띄운다. 넘는 순간 429·`Retry-After` 이고 쓴 것이 없다. 트랜잭션 안의 거절(재고 422)도 센다. 칸 검사 422 와 키 없는 익명의 409 는 세지 않는다(M-6). **회원 한도**(`order-member` 를 작게): 같은 회원이 넘으면 429 이고 쓴 것이 없다. 다른 회원은 따로 센다. 회원 주문은 비회원 IP 버킷을 쓰지 않는다(I-4). 담기 제한기와 다른 인스턴스다. 비회원 201 뒤 응답 `Set-Cookie: SESSION` 의 ID 가 요청과 다르다. 새 세션에도 `ondolithj.cart_key` 가 남는다. 옛 ID 로는 그 세션을 읽지 못한다. 회원 주문·모든 거절은 세션 ID 를 바꾸지 않는다. 키 없는 익명은 409 이고 세션을 만들지 않는다.
  - 결과(3-C): `RateLimitTest` 「P3C_13_비회원_주문은_IP_분당_한도이고_넘으면_429_이며_쓴_것이_없다」·「P3C_13_회원_주문은_계정_분당_한도이고_다른_회원과_비회원_버킷은_따로다」·「P3C_13_담기_한도를_다_써도_주문은_막히지_않는다」, `OrderApiTest` 「P3C_13_비회원_201_뒤_세션_ID_가_바뀌고_키가_남으며_옛_ID_로는_못_읽는다」·「P3C_13_회원_주문과_모든_거절은_세션_ID_를_바꾸지_않는다」·「P3C_13_키_없는_익명은_409_이고_세션을_만들지_않는다」. 같은 세션의 동시 요청이 바꾼 ID 를 되쓰는 경쟁은 9절 8 결과·R-26
- **P3C-14** (IDOR) 비회원 A·B·회원 C 가 각자 줄을 갖는다. A 가 본문에 B 의 `cart_id`·C 의 `user_id` 를 실어 주문하면 A 의 장바구니로 만든다(A 가 비었으면 409). B·C 의 장바구니·재고가 그대로다.
  - 결과(3-C): `OrderApiTest` 「P3C_14_본문의_cart_id_user_id_는_무시하고_내_장바구니로_만든다」
- **P3C-15** (⑧) **전환 쪽**(`SiteTypeApiTest` — cms 로 뜬 컨텍스트다, `SiteTypeApiTest.java:52-55`): DB `site.type` 을 SQL 로 `shop` 으로 둔다. 미완결 주문 하나 → `{"type":"cms"}` 409 이고 문구에 「1건」이 있다. DB `site.type` 은 shop, 컨텍스트 그대로(재기동 없음)다. `settings.denied` 기록 하나다. 상태마다 한 행씩 16행을 넣으면 코어의 세기 문장은 12(16 − 4)를 낸다(HTTP 없이 문장을 바로 돈다 — 원문 13:69 의 「11」은 원문 오기, 독립 검토 M-8). **종료 상태 넷만 있으면 전환은 거부되지 않는다** — 204(cms 컨텍스트라 같은 유형 갈래, 재기동 없음)이고 DB `site.type` 이 cms 다. **경쟁 ①**: 원시 연결이 `site.type` 행을 `FOR SHARE` 로 쥐고(주문 생성 흉내) 전환을 보낸다 → `awaitLockWaiters(1)`. 원시 연결이 미완결 주문을 넣고 커밋하면 전환은 409 다. **주문 쪽 경쟁 ②**(`OrderApiTest` — shop 컨텍스트, 주문 생성 Task): 원시 연결이 `site.type` 을 `cms` 로 UPDATE 하고 쥔 채 주문을 보낸다 → 기다림이 하나 생기거나 주문이 끝날 때까지 본다(V10 아래에서는 주문이 먼저 끝난다) → 커밋. 주문은 409 「쇼핑몰이 닫혀…」이고 주문 행 0, 재고 그대로다. 뒤에 `shop` 으로 되돌린다.
  - 결과(3-C): `SiteTypeApiTest` 「P3C_15_미완결_주문이_있으면_cms_전환은_409_이고_DB_와_컨텍스트가_그대로며_denied_한_행」·「P3C_15_상태마다_한_행씩_16행이면_세기는_12」·「P3C_15_종료_상태_넷만_있으면_거부되지_않고_204」·「P3C_15_주문_생성이_site_type_을_쥔_동안_전환은_기다리고_그사이_생긴_주문으로_409」, `OrderApiTest` 「P3C_15_site_type_이_cms_로_바뀌는_중이면_주문은_기다린_뒤_409」
- **P3C-16** (C-4·C-9) 주문된 상품의 A-502 지우기 → 409 이고 상품·조합·사진이 그대로다. **경쟁**: 원시 연결이 상품 행을 `FOR UPDATE` 로 쥔다(지우기 흉내). 그 상품을 담은 주문이 상품 잠금에서 기다린다(`awaitLockWaiters(1)`). 장바구니 줄은 그 상품 하나다. 원시 연결이 상품을 지우고 커밋하면 주문은 409(빈 장바구니)이다. **주문 응답도, 원시 연결의 DELETE 도 40P01 을 받지 않는다** — 교착의 희생자는 어느 쪽이든 될 수 있다(9절 14, 독립 검토 M-10). ③을 빼면 주문이 조합을 쥔 채 FK 검사에서 기다리고, 지우기의 CASCADE 가 그 조합을 기다려 40P01 이다(V17 — 주문 500 또는 원시 연결의 예외).
  - 결과(3-C): `ProductsApiTest` 「P3C_16_주문된_상품_지우기는_409_이고_상품_조합_사진이_그대로」, `OrderApiTest` 「P3C_16_상품_지우기가_상품을_쥔_동안_주문은_기다리고_지우기가_커밋되면_409_이며_어느_쪽도_40P01_이_아니다」
- **P3C-17** (C-7, 경쟁) `paid` 주문(SQL)에서 시작한다. 원시 연결이 `paid → preparing` 을 UPDATE 하고 쥐면, `move(paid → cancelled)` 가 기다린다. 커밋하면 거짓이고 상태는 `preparing` 이다. 표 밖 `move` 는 `IllegalStateException` 이고 행이 그대로다. 성공하면 `updated_at` 이 오른다.
  - 결과(3-C): `OrderStatusTest` 「P3C_17_비교_교환은_먼저_커밋한_전이를_덮지_않는다」·「P3C_17_표_밖_move_는_IllegalStateException_이고_행이_그대로」·「P3C_17_성공하면_updated_at_이_오른다」

**약관·정책·주문서**

- **P3C-18** (`PolicyApiTest`) 다음을 본다. GET 기본값은 0·0 이다. POST 하면 저장되고 그 트랜잭션에서 기록 한 행이 남는다(요약에 값). 같은 값이면 기록이 없다. 음수·소수·`1e400`·20억 초과·빠짐은 422 다. SQL 로 값을 깨면(`'abc'`·`'-1'`·`'3000000000'`) GET 이 500 이다 — 0 으로 떨어지지 않는다(M-13). editor 는 403, CSRF 가 없으면 403 이다. `ReauthTargetsTest` 에서는 NOT_TARGETS 다. 시험 트리거로 기록이 실패하면 저장도 되돌아간다.
  - 결과(3-C): `PolicyApiTest` 「P3C_18_기본값은_0_0」·「P3C_18_저장하면_값이_바뀌고_바뀐_키만_기록_한_행」·「P3C_18_음수_소수_1e400_20억_초과_빠짐은_422」·「P3C_18_SQL_로_깨진_값은_GET_이_500」·「P3C_18_editor_는_403_CSRF_없으면_403」·「P3C_18_기록이_실패하면_저장도_되돌린다」, `ReauthTargetsTest` NOT_TARGETS
- **P3C-19** (`TermsApiTest`) 다음을 본다. 추가: 시행 시각을 비우면 저장 시각이다. 미래 시각이면 그 값이다. 과거면 422 `errors.effective_at` 이다. 중복 409 둘의 문구가 서로 다르다. 종류·버전은 앞뒤를 떼고 NFC 로 저장되고, 정규화 뒤 같으면 409 `terms_kind_version_key` 다(NFD·앞뒤 공백 — I-5). 칸 상한·제어 문자(본문의 탭·줄바꿈은 통과)는 422 다. 기록 `terms.create` 가 남는다. 목록 차례와 `in_force` 가 맞다(종류마다 하나). 목록은 `retired_at` 을 싣고, 폐기된 행(SQL)은 `in_force` 거짓이다. 권한·CSRF 는 P3C-18 과 같다. **P-411**: 시행 중·지난 버전·폐기된 버전은 200 이다. 시행 전·없음·`abc` 는 같은 404 몸이다.
  - 결과(3-C): `TermsApiTest` 「P3C_19_시행_시각을_비우면_저장_시각이고_미래면_그_값이며_과거면_422」·「P3C_19_중복_409_둘의_문구가_다르다」·「P3C_19_종류_버전은_앞뒤를_떼고_NFC_로_저장되고_정규화_뒤_같으면_409」·「P3C_19_칸_상한과_제어_문자는_422_본문의_탭_줄바꿈은_통과」·「P3C_19_공백만_있는_본문은_422」(주 세션 지시 — `trim()` 이라 NBSP·U+3000 만인 본문은 통과, Minor)·「P3C_19_추가는_terms_create_기록을_남긴다」·「P3C_19_목록_차례와_in_force_와_retired_at」·「P3C_19_editor_는_403_CSRF_없으면_403」·「P3C_19_P_411_은_시행_중_지난_폐기된_버전이_200_이고_시행_전_없음_abc_는_같은_404_몸」
- **P3C-20** (`CheckoutApiTest`) 다음을 본다. 줄·`status` 는 장바구니 보기와 같다. `subtotal` 은 장바구니 `total` 과 같다. 배송비 경계: 기준액 50,000 에서 상품 합계가 49,999 면 배송비, 50,000 이면 0 이다. `over_limit` 은 배송비를 포함해 판정한다. 약관 목록은 종류마다 시행 중 최신 하나다(미래 버전·폐기된 버전 없음). **단가 불변식 밖 공개 줄**(SQL — `base_price + price_delta < 0`)은 주문서와 장바구니 보기 모두 `unavailable` 이다(C-1, M-5). 배송 설정이 깨졌으면 500 이다(M-13). 키 없는 익명은 질의 없이 빈 응답이고 세션을 만들지 않는다. 질의 수는 넷이고 줄 수와 무관하다.
  - 결과(3-C): `CheckoutApiTest` 「P3C_20_줄과_status_는_장바구니_보기와_같고_subtotal_은_장바구니_total」·「P3C_20_배송비_경계는_기준액과_같으면_무료」·「P3C_20_over_limit_은_배송비를_포함한다」·「P3C_20_약관은_종류마다_시행_중_최신_하나이고_미래와_폐기는_없다」·「P3C_20_단가_불변식_밖_공개_줄은_주문서와_장바구니_보기_모두_unavailable」·「P3C_20_배송_설정이_깨졌으면_500」·「P3C_20_키_없는_익명은_질의_없이_빈_응답이고_세션을_만들지_않는다」·「P3C_20_질의는_넷이고_줄_수와_무관하다」

**화면(vitest)**

- **P3C-21** (`CheckoutPage.test`) 다음을 본다. 빈·살 수 없는·20억 상태에서는 폼이 없다. 회원은 이메일 칸이 없다. 필수 미동의면 보내지 않는다. **본문 키가 아홉뿐이고 금액 키가 없다.** 201 이면 패널·주문번호·금액이 보이고 결제 단추가 없다. 409 이면 문구가 보이고 다시 읽으며 폼 값이 남는다. 422 `errors.*` 는 칸 아래다. 「본문 보기」는 새 창 링크다. `CartPage.test` 「주문하기」 조건 셋, `TermsView.test`(본문 `<b>` 가 글자·404), `TermsPage.test`(경고·확인 뒤 보냄·지금/시각·「폐기」 표지), `PolicyPage.test`(쉼표·소수 칸 오류), `OplogPage.test` 이름표 하나.
  - 결과(3-C): `CheckoutPage.test` 「P3C_21_빈_장바구니는_안내와_상품_보러_가기이고_폼이_없다」·「P3C_21_살_수_없는_줄이나_20억이면_안내와_장바구니로_링크이고_폼이_없다」·「P3C_21_회원은_이메일_칸이_없고_계정_이메일이_글자로_보인다」·「P3C_21_필수_약관을_고르기_전에는_보내지_않고_칸_오류」·「P3C_21_본문_키는_아홉뿐이고_금액_키가_없다」·「P3C_21_201_이면_접수_패널에_주문번호와_금액이고_결제_단추가_없다」·「P3C_21_409_면_문구와_다시_읽기이고_폼_값이_남는다」·「P3C_21_422_errors_는_칸_아래에_보인다」·「P3C_21_본문_보기는_새_창_링크다」(그 밖에 Review Focus 다섯·「줄과_합계는_원_단위이고_배송비_0_은_무료」·「R_26_보내는_동안은_창_초점에도_요청이_없고_끝나면_장바구니와_주문서를_다시_읽는다」), `TermsView.test` 「P3C_21_제목은_종류와_버전이고_본문의_b_태그는_글자다」·「P3C_21_404_면_찾을_수_없습니다」, `CartPage.test` 「P3C_21_주문하기는_줄이_있고_모두_ok_이고_20억이_아닐_때만」, `TermsPage.test` 「P3C_21_시행_중_필수_약관이_없으면_경고」·「P3C_21_추가는_확인_뒤에만_보낸다」·「P3C_21_시행은_지금이면_effective_at_null_이고_시각이면_ISO」·「P3C_21_시행_중_표지와_폐기_표지」·「P3C_21_본문은_details_안의_글자다」, `PolicyPage.test` 「P3C_21_소수와_지수는_칸_오류이고_보내지_않으며_쉼표는_떼고_보낸다」(쉼표는 `wholeText` 가 뗀다 — 6.5 를 따랐다, Ruling)·「P3C_21_미리보기는_원_단위」·「P3C_21_기준액_0_안내」, `OplogPage.test` 「약관_추가_이름표」, `AdminLayout.test` 「shop_사이트에서_settings_update_면_약관과_커머스_정책_메뉴」, `useSave.test` 「422_에_errors_가_없으면_detail_알림이고_칸_오류는_없다」, `App.test` 「운영_상태에서_checkout_과_shop_terms_는_쇼핑몰_화면」

**게이팅·문서**

- **P3C-22** (`GatingTest`·`OpenApiFileTest`) 다음을 본다. cms 에서 새 경로 일곱 가운데 표본 다섯은 지어낸 경로와 같은 404 몸이다. P3A1_3 을 좁힌다(R-16, 주문 생성 Task). commerce 소스 전체에서 `site.type` 은 정확히 한 번이고(주석 포함), 그 한 번은 주문 생성 파일의 문장 글자 `SELECT value FROM settings WHERE key = 'site.type' FOR SHARE` 안이다(M-15). `SiteMode` 는 0 이다. OpenAPI 에 새 경로 일곱과 두 기존 경로의 409 가 있고, `schema.d.ts` 가 맞는다.
  - 결과(3-C): `GatingTest` 「P3C_22_cms_에서_주문_약관_정책_경로_다섯은_404_이고_몸은_경로_치환_뒤_지어낸_경로와_같다」·「P3A1_3_commerce_소스의_유형_글자는_주문_생성의_FOR_SHARE_한_문장뿐이다」(좁힘 — 문장 글자를 자바 따옴표째 본다), `OpenApiFileTest` 「문서가_세_경로를_담고_snake_case_이다」(새 경로 일곱·409 둘·429), `schema.d.ts` 를 Task 1~6 마다 `gen:api` 로 다시 만들었다

**E2E·빌드**

- **P3C-23** (`e2e/shop-checkout.spec.ts`, 실제 jar) 관리자가 상품·약관(필수 하나·선택 하나)·배송비(3,000, 기준 50,000)를 넣는다. 익명이 담고 → `/cart` 「주문하기」 → `/checkout` 에서 칸·필수 약관을 채우고 → 「본문 보기」가 새 창으로 열린다 → 「주문하기」 → 접수 패널에서 주문번호를 본다. SQL 로 주문 행·재고 감소·동의 행 둘을 본다. 320px 에서 `/checkout`·`/shop/terms/<id>` 의 가로 스크롤이 없다. CSP 위반이 0이다. cms 표지 돌기(P3B-23)에 `/checkout`·`/shop/terms/x` 를 더한다.
  - 결과(3-C): E2E `shop-checkout.spec` 「쇼핑몰 손님이 담은 상품을 주문서에서 받는 분·필수 약관을 채워 주문하면 접수 패널에 주문번호가 보이고, 주문 행·재고 감소·동의 둘이 남으며, 320px 에서 가로 스크롤이 없다」(주문 행 `payment_pending`·24,000 + 3,000 = 27,000·전화 숫자만·우편번호 `01234`·재고 10 → 8·동의 둘·장바구니 줄 0, 「본문 보기」 새 창, 손님 문맥 CSP 위반 0), `shop-storefront.spec` cms 돌기에 `/checkout`·`/shop/terms/x`(둘 다 「찾을 수 없습니다」) — 쇼핑몰 표지에 「주문을 접수했습니다」를 더하고 양성 대조는 표지마다
- **P3C-24** (빌드) `npm run build` 의 묶음 표를 결과에 적는다(6.6 예산). `api/admin/shop/terms` 는 `grep -l` 이 `shop-*.js` 하나다. html-sinks 예외 표는 그대로다.
  - 결과(3-C): `npm run build`(Task 8): `storefront` 19.34 kB·`shop` 32.20 kB(예산 35 안), `index` 318.82 kB(+0.16), `AdminGate` 97.93 kB(+0.26), `useSave` 2.86 kB(+0.01), 「larger than 500 kB」 0줄. `grep -l "api/admin/shop/terms"` 는 `shop-*.js` 하나, 표지 `/api/shop/`·「장바구니에 담기」·「주문을 접수했습니다」는 `storefront-*.js` 하나에만 있다. html-sinks 예외 표 그대로(58/0)

### 8.2 변이 — 금액·재고·상태 전이·IDOR·권한·트리거만

고친 뒤 해당 시험이 Red 인지 실제로 돌린다. 원복 뒤 원본 사본과 `cmp` 로 같음을 본다(3-A2 관례). **겹이 둘인 곳은 함께 뺀다.** V1 은 잠금만 빼면 증감 한 문장과 CHECK 가 막아 Green 이다 — 이 Green 을 실행 기록으로 남긴다(V1 ①). V2a 만 빼면 두 번 누름은 ⓑ가 막아 Green 이다(C-12). 한 겹만 뺀 Green 은 결함이 아니다. **표는 21행이다**(V1, V2a·V2b, V3a·V3b, V4~V19). 첫 판은 18행이었다. 반영 뒤 V3 을 둘로 나누고 V18·V19 를 더했다(독립 검토 M-16). Task 배정은 10절이다.

| # | 변이 | Red 가 나야 할 시험 |
|---|---|---|
| V1 | 두 단계. ① 조합 잠금(2.2 4)만 뺀다 → P3C-8 은 **Green** 이고, 진 쪽은 C-16 의 23514 갈래로 422 재고 문구다. 이 갈래가 도는 유일한 실행이라 결과를 기록한다(독립 검토 M-11). ② 더해서 재고 쓰기를 「읽은 값 − 수량」 절대값으로 | ② 에서 P3C-8(201 둘, 재고 0 에 주문 둘) |
| V2a | 장바구니 행 `FOR UPDATE`(2.2 1)를 빼고 `SELECT id` 만 | P3C-9 주문 중 담기(주문에 B 가 든다). 두 번 누름은 Green — ⓑ 겹이 막는다(C-12) |
| V2b | V2a 에 더해, 줄을 3 앞에서 한 번만 읽고 그 값으로 판정·쓰기 | P3C-9 두 번 누름(주문 둘) |
| V3a | 주문서 GET 의 `total_amount` 에 배송비를 더하지 않는다 | P3C-20 |
| V3b | 주문 생성의 합계에 배송비를 더하지 않는다 | P3C-4(합계 식 CHECK 23514 → 500, 또는 합계가 다름) |
| V4 | 상한 검사를 빼고 저장 | P3C-7(422 자리 500 — 22003·23514) |
| V5 | `apportion` 을 마지막 줄 보정으로 | P3C-3(`[999,1,1]`) |
| V6 | `move` 의 `AND status = ?` 를 뺀다 | P3C-17(참·`cancelled`) |
| V7 | 표에 `in_transit → preparing` 을 더한다 | P3C-2 |
| V8 | V23 의 `orders_no_delete` 를 뺀다 | P3C-1(자식 없는 주문 DELETE 성공) |
| V9 | 전환의 `FOR UPDATE` 를 뺀다 | P3C-15 경쟁 ①(409 자리 204 — cms 컨텍스트라 재기동이 없다, 8.4) |
| V10 | 주문 쪽 `site.type` `FOR SHARE` 를 뺀다 | P3C-15 경쟁 ②(`OrderApiTest`, 409 자리 201) |
| V11 | `Unverified.blocks` 를 뺀다 | P3C-12 |
| V12 | C-16 정화를 빼고 예외를 그대로 던진다 | P3C-11(출력에 이메일) |
| V13 | 약관 검사에서 「제출 ⊆ 시행 중」을 뺀다 | P3C-10(옛 버전 201) |
| V14 | 장바구니 주인 술어를 본문 `cart_id` 로 | P3C-14 |
| V15 | 정책·약관 처리기를 `ADMIN_ACCESS` 로 | P3C-18·19(editor 403 자리 2xx) |
| V16 | 상품 지우기의 23001 갈래를 뺀다 | P3C-16(409 자리 500) |
| V17 | 주문 생성의 상품 `KEY SHARE`(2.2 3)를 뺀다 | P3C-16 경쟁(40P01 — 주문 500 또는 원시 연결의 예외) |
| V18 | V23 의 `orders_no_update_cols` 를 뺀다 | P3C-1(금액 칸 UPDATE 성공) |
| V19 | 회원 한도 셈(`order\|u:`)을 뺀다 | P3C-13 회원 한도(429 자리 201) |

### 8.3 바뀌는 기존 시험(스펙 변경 — 단언 완화가 아니다)

| 시험 | 바꿈 | 근거 |
|---|---|---|
| `MigrationTest` | 판 목록·마지막 판 `"23"`, 새 시험 「V23_…」 | V23 |
| `admin/SystemApiTest` | 판 목록에 `"23"` | V23 |
| `OpenApiFileTest` | 경로 일곱·새 스키마·409 둘 | C-1 |
| `commerce/GatingTest` | **P3A1_3 을 좁힌다**(빈 목록 → 「commerce 전체에서 `site.type` 한 번(주석 포함), 주문 생성 파일의 `FOR SHARE` 문장 글자 안」, `SiteMode` 0 그대로). 좁히기는 `FOR SHARE` 를 넣는 주문 생성 Task 의 커밋 안이다. cms 404 행 다섯 | C-21, R-16, 독립 검토 I-1·M-15 |
| `auth/ReauthTargetsTest` | NOT_TARGETS 에 `POST /api/admin/shop/terms`·`POST /api/admin/shop/policy` | C-23 |
| `admin/SiteTypeApiTest` | 새 시험(P3C-15 의 전환 쪽 — 409·세기 12·종료 주문만이면 204·경쟁 ①). 기존 시험은 무수정 | C-21 |
| `commerce/catalog/ProductsApiTest` | 새 시험(P3C-16) | C-4 |
| `auth/AuthFixture` 기본 인자 | `--ondolithj.rate-limit.order-guest-ip=100000`·`--ondolithj.rate-limit.order-member=100000` 두 줄 | C-15 |
| `auth/RateLimiterTest:104` | `new RateLimitProperties(…)` 인자 둘 더(컴파일만, 단언 그대로) | 레코드 칸 둘 |
| 프런트 `CartPage.test`·`App.test`·`OplogPage.test`·`AdminLayout.test` | 새 시험만(링크·라우트·이름표·메뉴) | C-24 |
| `e2e/shop-storefront.spec.ts` | cms 돌기에 두 경로 | P3C-23 |

`MeTest`·`RolesApiTest`·권한 수는 바뀌지 않는다(새 키 없음). 기존 상품·장바구니 시험의 `TRUNCATE … CASCADE` 는 무수정 통과해야 한다(C-5, 9절 4). 줄 판정을 하나로 모아도 `CartApiTest` 는 무수정이다(C-1).

### 8.4 불안정 위험

- 경쟁 시험(P3C-8·9·15·16·17)은 `awaitLockWaiters` 로 기다림을 본다. `sleep` 에 기대지 않는다. 시험 풀에만 `lock_timeout`(20s)을 건다.
- `SiteTypeApiTest` 는 cms 로 뜬다(`SiteTypeApiTest.java:52-55`, 확인). 그래서 V9 아래 전환은 같은 유형 갈래(`SiteTypeController.java:88`)로 204 이고 재기동이 없다 — Red 는 「409 자리 204」다. 그 시험과 변이 실행은 `finally` 에서 DB `site.type` 을 되돌린다(첫 판의 「202 로 지나 재기동」은 틀렸다 — 14절 자체 정정).
- P3C-15 경쟁 ② 는 shop 으로 뜬 `OrderApiTest` 에 있다. DB `site.type` 을 `cms` 로 커밋한다. `finally` 에서 `shop` 으로 되돌린다. 뜬 모드는 바뀌지 않는다(재기동 없음).
- 한도 시험은 `RateLimitTest.withinOneWindow` 를 쓴다. 다른 시험은 100000 으로 띄운다.
- 주문 시험 클래스의 정리는 `TRUNCATE orders, order_items, order_agreements, terms, carts, products, categories CASCADE` 다(트리거가 없는 길 — C-5). 클래스마다 컨테이너가 따로라(`CartApiTest.java:55-64`, 확인) 주문 행이 다른 클래스로 새지 않는다.

---

## 9. 구현 첫 Task 에서 실측

1~7·9~11·13~15 는 Task 1 이 V23 을 넣은 직후 임시 시험으로 잰다(9 는 앱의 `JsonMapper` 빈으로 본다). 8 은 세션 ID 바꾸기가 생기는 Task 5 가 잰다. 12 는 화면 Task 가 잰다(라우터는 Task 7, `SiteTypeCard` 는 Task 8). 결과는 ledger 에 적고, 마지막 Task 가 각 항목 아래 「결과(3-C)」 줄로 옮긴다(3-B 8절 꼴). 결과가 추정과 다르면 그 결정의 처분을 다시 정한다. 사용자 확인 전 항목이면 보고한다. 판·API 는 context7 로 확인한다.

1. **잠금 호환.** 상품 행 `FOR KEY SHARE` 를 쥔 동안 다음을 본다. 상품 고치기(`FOR NO KEY UPDATE`)는 기다리지 않는다. 상품 지우기(`FOR UPDATE`)는 기다린다. 같은 트랜잭션의 `order_items` INSERT FK 검사는 막히지 않는다. 주문이 조합을 쥔 채 지우기와 겹쳐도 40P01 이 없다(C-9 ③).
   - 결과(3-C): 추정과 같다. 상품 `KEY SHARE` 동안 `FOR NO KEY UPDATE NOWAIT` 는 기다리지 않고 `FOR UPDATE NOWAIT` 는 55P03, 같은 트랜잭션의 `order_items` INSERT(FK 검사)는 바로 끝난다. 주문이 상품 `KEY SHARE` → 조합 `NO KEY UPDATE` 를 쥔 채 지우기와 겹치면 지우기가 기다린 뒤 23001 `order_items_product_fkey` 이고 40P01 이 없다. 고정: `OrderApiTest` 「P3C_16_상품_지우기가_…」·「P3C_8_…」
2. **RESTRICT 위반의 제약 이름.** 주문된 상품 지우기에서 먼저 오는 것이 `order_items_product_fkey` 인지, CASCADE 로 간 `order_items_variant_fkey` 인지 본다. SQLState 는 23001 로 추정한다. 둘 다 409 로 받으므로 동작은 같다.
   - 결과(3-C): 추정과 같다(23001). 주문된 상품 지우기에서 먼저 오는 것은 `order_items_product_fkey` 다. 조합을 직접 지우면 `order_items_variant_fkey`. 고정: `MigrationTest` 「V23_…」(제약 이름까지)·`ProductsApiTest` 「P3C_16_주문된_…」
3. **트리거 RAISE 의 SQLState**(P0001 로 추정)와 메시지. 품목이 없는 주문 행의 DELETE 도 막히는지 본다. 목록 칸을 같은 값으로 `SET` 해도 막히는지(문서는 그렇다고 한다), `status` UPDATE 와 `terms.retired_at` NULL → 값은 지나는지 본다(C-5).
   - 결과(3-C): 추정과 같다. SQLState P0001, 메시지 「orders 행은 DELETE 할 수 없습니다」·「orders 행은 UPDATE 할 수 없습니다」(TG_TABLE_NAME·TG_OP). 품목이 없는 주문 행의 DELETE, 목록 칸을 같은 값으로 `SET` 하는 UPDATE, 동의 UPDATE, 약관 본문 UPDATE, `retired_at` 값 → NULL 이 막힌다. `status` UPDATE 와 `retired_at` NULL → 값은 지난다. 고정: `MigrationTest` 「V23_…」
4. **`TRUNCATE products … CASCADE` 가 `order_items` 를 비우고, 행 DELETE 트리거를 부르지 않는가.** 기존 여섯 클래스의 정리가 그대로 되는지 본다(C-5).
   - 결과(3-C): 추정과 같다. 주문·품목·동의가 있는 채 `TRUNCATE products, categories CASCADE` 가 되고 `order_items` 가 비며 주문·동의는 남는다(행 트리거를 부르지 않는다). 기존 정리 클래스가 무수정 통과(A1 범위·백엔드 전체)
5. **`site.type` 행 `FOR SHARE` 가 다른 트랜잭션의 UPDATE 커밋을 기다린 뒤 새 판(`cms`)을 돌려주는가**(READ COMMITTED). 전환의 `FOR UPDATE` 가 `FOR SHARE` 를 기다리는가.
   - 결과(3-C): 추정과 같다. 전환이 `UPDATE … 'cms'` 를 쥔 동안 주문의 `FOR SHARE` 가 기다리고, 커밋 뒤 새 판 `cms` 를 읽는다. 거꾸로 `FOR SHARE` 동안 전환의 `FOR UPDATE` 가 기다린다. 고정: `OrderApiTest` 「P3C_15_site_type_이_cms_로_…」·`SiteTypeApiTest` 「P3C_15_주문_생성이_…」
6. **CHECK 의 `::bigint` 식**: `subtotal 2,000,000,000 + fee 2,000,000,000` 이 22003 이 아니라 23514 `orders_total_check` 인가. 품목 `unit_price 2,000,000,000 × 2` 는 생성 열에서 22003 인가(fail closed).
   - 결과(3-C): 추정과 같다. subtotal 20억 + shipping 20억은 23514 `orders_total_check`(22003 아님), 품목 20억 × 2 는 생성 열에서 22003(fail closed). 고정: `MigrationTest` 「V23_…」
7. **`UPDATE … FROM unnest(?::uuid[], ?::int[])`** 한 문장의 증감과, 음수가 될 때의 23514 `product_variants_stock_check`. JDBC 배열 바인딩 꼴도 본다(`?::uuid[]` 는 3-A2 가 썼다).
   - 결과(3-C): 추정과 같다. 재고 3·1 에 {2,1} → 1·0, 0 에서 빼면 23514 `product_variants_stock_check`. 원시 `createArrayOf` 와 앱 `JdbcClient` 의 `UUID[]`·`int[]` 바인딩 모두 된다. 고정: `OrderApiTest` 「P3C_4_비회원_…」·「P3C_8_…」
8. **`request.changeSessionId()` 뒤 Spring Session JDBC 가 속성을 남기고 새 쿠키를 내는가**(3-B 실측 1 의 로그인 꼴과 같다고 추정). 또 ID 를 바꾸는 동안 같은 세션의 다른 요청(예: P3C-9 의 주문 중 담기)이 끝나며 옛 ID 로 세션을 저장해, 바꾼 ID 가 되돌아가거나 장바구니 키를 잃지 않는지 본다(추정 — 확인하지 않음. 3-B 의 로그인 회전에도 같은 꼴이 있다). 3-D 의 grant 가 이 회전에 기댄다. 결과가 나빠도 결정은 바꾸지 않고 보고한다.
   - 결과(3-C): **추정과 다르다(R-26 — 사용자 확인 전).** 회전 자체는 추정대로다 — 비회원 201 뒤 새 `SESSION` 쿠키, 새 세션에 `ondolithj.cart_key` 가 남고 옛 ID 로는 못 읽는다(「P3C_13_비회원_201_뒤_…」). 그러나 같은 세션으로 주문 생성과 담기를 함께 보내기를 20회 하면 **19회**는 새 ID 쿠키의 세션 행이 없고 옛 ID 행이 되살아난다 — 다음 요청부터 장바구니 키를 잃는다(주문은 정상 생성, 담은 줄은 옛 장바구니에 든다). 원인(확인): spring-session-jdbc 4.1.1 의 갱신 문장 `UPDATE … SET SESSION_ID = ?, … WHERE PRIMARY_ID = ?` 가 같은 세션으로 동시에 돈 다른 요청이 끝날 때 자기 메모리의 옛 ID 를 되쓴다. 담기는 주문의 장바구니 행 `FOR UPDATE` 에서 기다리므로 거의 늘 주문 커밋·ID 바꾸기 뒤에 끝난다(추정 — 저장 순서는 직접 재지 않았다). 세션을 읽지 않는 GET 도 세션 행을 쓰므로(3-B 실측 2) 겹친 GET 도 옛 ID 를 되쓸 수 있다(추정 — 재지 않음). 설계는 바꾸지 않는다. 화면은 제출 시작 때 진행 중인 조회를 취소하고 제출 중 새로 시작하는 조회를 멈춰 겹침을 줄인다(`CheckoutPage.test` 「R_26_…」 둘) — 취소는 브라우저 쪽뿐이라 이미 서버에 닿은 GET 은 세션을 쓸 수 있고(추정), 다른 탭·새 창·이미지 요청은 막지 못한다. **3-D 의 grant 가 이 회전에 기대므로 3-D 가 이 경쟁을 고려해야 한다.** 3-B 로그인 회전에도 같은 꼴이 있을 수 있다(추정)
9. **Jackson 3**: `agreed_terms` 의 UUID 아닌 원소가 400 인가. 모르는 칸(`amount`·`status` 등)은 무시되는가(3-A2 P3A2-2 가 확인).
   - 결과(3-C): 추정과 같다. 앱 `JsonMapper` 로 `agreed_terms` 원소 `"x"` 는 400, 모르는 칸(`amount`·`status`)은 무시, 빠진 `agreed_terms` 는 null(처리기가 빈 목록으로). 고정: `OrderApiTest` 「P3C_11_agreed_terms_원소가_…」·「P3C_10_약관이_없으면_…」·「P3C_5_…」
10. **`now()` 와 `clock_timestamp()`.** `effective_at = now()`(자동 커밋 INSERT)로 넣은 행이 `terms_no_backdate` 를 지나는가. 잠금을 기다린 트랜잭션 안에서 `effective_at <= now()` 는 기다리는 동안 시행된 버전을 놓치고 `clock_timestamp()` 는 보는가(C-20 이 `clock_timestamp()` 인 까닭, 독립 검토 M-4).
   - 결과(3-C): 추정과 같다. `COALESCE(NULL, now())` 자동 커밋 INSERT 가 `terms_no_backdate` 를 지난다. 잠금을 기다린 트랜잭션에서 그사이 시행된 버전은 `<= now()` 가 놓치고 `<= clock_timestamp()` 가 본다 — 판정을 `now()` 로 바꾸면 시험이 409 자리 201. 고정: `TermsApiTest` 「P3C_19_시행_시각을_비우면_…」, `OrderApiTest` 「P3C_10_조합_잠금을_기다린_사이_…」
11. **CHECK 위반 메시지에 행 값이 드는가**(「Failing row contains」 — C-16 의 이유). `ApiErrors` 가 그것을 로그에 쓰는가.
   - 결과(3-C): 추정과 같다. 23514 의 `getServerErrorMessage().getDetail()`·`getMessage()` 에 「Failing row contains」와 이메일 값이 들고, `ApiErrors.unexpected` 는 예외를 스택째 남긴다 — C-16 정화의 이유. 고정: `OrderApiTest` 「P3C_11_DB_오류는_500_이고_…」
12. **화면**: 3-A1 의 `SiteTypeCard` 가 409 를 `useSave` 의 `detail` 알림으로 보이는지 본다(추정 — 아니면 그 카드에 갈래 하나). React Router 가 `/checkout`·`/shop/terms/:id` 를 `/:slug` 보다 먼저 고르는지도 본다(3-B 실측과 같은 꼴).
   - 결과(3-C): 추정과 같다. ① `SiteTypeCard` 는 409 `detail` 을 알림(`role="alert"`)으로 보이고 대기 화면으로 가지 않는다(Task 8 임시 시험 — 결과를 적고 지움, 카드 변경 없음, `useSave` 의 `DETAILED` 에 409 가 이미 있다). ② React Router 는 `/checkout`·`/shop/terms/:id` 를 `/:slug` 보다 먼저 고른다. 고정: `App.test` 「운영_상태에서_checkout_과_shop_terms_는_쇼핑몰_화면」(`/api/pages` 를 부르지 않는다). 묶음: P3C-24 결과 줄
13. **SKU NULL 을 담은 `text[]` 바인딩.** 2.2 9 의 `unnest` 에 `sku` 가 NULL 인 원소가 섞여도 NULL 로 들어가는가(빈 글자가 아니라 — `sku` CHECK 는 1~64자다). JDBC 배열 꼴(`createArrayOf("text", …)` 또는 `?::text[]`)을 본다(독립 검토 M-18).
   - 결과(3-C): 추정과 같다. `sku` 배열의 null 원소는 NULL 로 들어간다(빈 글자가 아니다) — 원시 `createArrayOf("text")`·앱 `String[]` 모두. 고정: `OrderApiTest` 「P3C_4_비회원_…」(SKU 없는 줄 null)
14. **교착의 희생자.** ③ 없이 1 의 꼴(주문이 조합을 쥔 채 `order_items` FK 검사에서 기다림 ↔ 지우기의 CASCADE 가 그 조합을 기다림)을 원시 연결 둘로 만들면 어느 쪽이 40P01 을 받는가. 원시 연결 쪽일 수 있다 — 그래서 P3C-16 은 원시 연결의 DELETE 가 40P01 없이 끝남까지 단언한다(독립 검토 M-10).
   - 결과(3-C): 추정과 같다(원시 쪽일 수 있다). 상품 `KEY SHARE` 없이 만든 교착 5회 모두 희생자는 원시 연결의 DELETE(40P01)였다. Task 4 의 V17 실행에서는 앱의 `order_items` INSERT 가 희생자였다(먼저 기다린 쪽이 교착 검사를 먼저 돈다 — 추정). P3C-16 이 두 경우 모두 실패로 본다
15. **`… WHERE id IN (부질의) ORDER BY id FOR KEY SHARE`(·`FOR NO KEY UPDATE`)가 정렬한 차례로 잠그는가.** 3-A2 실측은 부질의 없는 꼴이었다. `EXPLAIN` 에서 `LockRows` 가 `Sort` 위에 있는지 본다. 그리고 c0 이 작은 id 를 쥔 동안 c1 의 문장이 기다리고, c2 가 큰 id 를 `FOR UPDATE NOWAIT` 로 잡을 수 있는지(c1 이 아직 큰 id 를 잡지 않았는지) 본다(독립 검토 M-18).
   - 결과(3-C): 추정과 같다. `EXPLAIN` 에서 `LockRows` 가 `Sort` 위에 있고, c0 이 작은 id 를 쥔 동안 c1 의 문장이 기다리며 c2 가 큰 id 를 `FOR UPDATE NOWAIT` 로 잡는다(정렬 차례로 잠금). 고정: `OrderApiTest` 「P3C_8_…」·「P3C_9_두_번_누름…」

---

## 10. Task 나누기 — 여덟

PR 은 하나다(`feat/phase3c-orders`, V23). Task 마다 TDD 로 돌고, 그 Task 의 변이를 그 Task 에서 돌린다. 경로를 더하는 Task 는 그 커밋 안에서 `OpenApiFileTest`·`openapi.json`·`schema.d.ts` 를 맞춘다. **잠금·검사를 넣는 Task 는 그것을 Red 로 만드는 시험과 변이를 같은 커밋에 둔다.** 그래서 주문 쪽 `site.type` `FOR SHARE` 는 Task 4 가 `GatingTest` P3A1_3 좁히기·P3C-15 경쟁 ②·V10 과 함께 넣는다. 첫 판은 `FOR SHARE` 를 넣는 커밋에서 기존 P3A1_3 이 Red 가 되고, 그 잠금이 실패하는 시험 없이 들어갔다(독립 검토 I-1). 첫 판의 Task 3 은 셋으로 나눴다(독립 검토 M-17). 화면은 공개·관리 둘로 나눴다(Task 하나의 크기).

| Task | 내용 | 먼저 실패시킬 시험 | 변이 |
|---|---|---|---|
| 1 | V23(트리거 포함), 9절 실측 1~7·9~11·13~15, `OrderStatus`(표·`move`), `Money.apportion`·`shippingFee`, 상품 지우기 409 | P3C-1·2(표·CHECK 대조)·3·16(409)·17 | V5·V6·V7·V8·V16·V18 |
| 2 | 약관 API 셋·정책 API 둘(배송 설정 읽기 하나), `TERMS_CREATE`, `GatingTest` cms 행 | P3C-18·19·22(cms 404) | V15 |
| 3 | 줄 판정 하나(장바구니 보기도 쓴다), 주문서 GET | P3C-20 | V3a |
| 4 | 주문 생성 — 칸 검사, 잠금 ①~④(`site.type` `FOR SHARE` 포함), 판정·금액, INSERT 셋, 재고, 줄 지우기, 23514 갈래. `GatingTest` P3A1_3 좁히기. 9절 9 를 시험으로 고정 | P3C-4~10·11(칸)·14·15(경쟁 ②)·16(경쟁)·22(좁히기) | V1·V2a·V2b·V3b·V4·V10·V13·V14·V17 |
| 5 | `Unverified`·한도 둘·세션 ID 바꾸기·정화, `AuthFixture` 인자, 9절 8 | P3C-11(로그)·12·13 | V11·V12·V19 |
| 6 | `SiteTypeController` 트랜잭션·세기, 종료 목록 대조, `./mvnw -q -B test` 전체 | P3C-2(종료 목록 대조)·15(전환 쪽) | V9 |
| 7 | 공개 화면(주문서·접수 패널·약관 보기·「주문하기」·라우트), 9절 12(라우터) | P3C-21(공개) | — |
| 8 | 관리 화면 둘·이름표·메뉴, 9절 12(`SiteTypeCard`), E2E, 빌드, `mise run test` 전체, 문서(`docs/decisions.md` 「Phase 3-C 구현 결과」, 부록 A FR-604·613·619·626, 부록 B P-405·P-406·P-411·A-207·A-512) | P3C-21(관리)·23·24 | — |

---

## 11. 이후 단계가 기대는 것

| 뼈대 | 3-C 가 만든 것 | 다음 단계가 더할 것 |
|---|---|---|
| 상태 | 16개 CHECK, 전이 표, `move` | 3-D 승인·만료가 `move` 를 처음 부른다. 만료는 `orders` 행 → 조합 id 순으로 재고를 되돌린다. 관리 전이의 같은 트랜잭션 기록은 3-F 다(C-8) |
| 만료 | `created_at`(CQ9 (가)) | 3-D: 색인 `orders (status, created_at)`, 시스템 전이의 기록 갈래 |
| 비회원 접근 | 주문 생성 뒤 세션 ID 바꾸기 | 3-D: 같은 처리기가 세션 grant(주문 id)를 둔다. 3-F: 비회원 조회 grant, 전화는 숫자만 저장했으니 숫자로 견준다 |
| 비회원 첫 응답 유실 | 409 에 「방금 주문했다면 접수된 것입니다」 | **3-D 입력**(독립 검토 M-3). 바뀐 세션 ID 는 잃은 201 의 `Set-Cookie` 에 실린다. 다음 요청은 옛 ID 라 세션이 없고, 키가 없어 질의 없는 409 다. 손님은 주문번호도 모른다. 3-D 의 세션 grant 도 같이 잃는다(추정). 그래서 위 문구는 비회원에게 반만 참이다 — 주문은 있으나 찾을 길이 없다. 3-D 가 회복 길(접수 메일 등)을 정한다 |
| 금액 | `total_amount`(P-408 대조의 단일 출처), 품목 할인 스냅샷 | 3-D 금액 대조, 3-G 수량 환불액 식(`line_amount − discount_amount`). **3-D 입력**: 합계 0원 주문을 막지 않는다(R-25) — PG 최소 금액·0원 결제 처리는 3-D 가 정한다(독립 검토 M-2) |
| 칸 | — | 3-F `delivered_at`·`confirmed_at`·`(user_id, created_at)` 색인, 3-G `settled_quantity` |
| 고칠 수 없는 칸 | `UPDATE OF` 트리거의 칸 목록(C-5) | 이후 단계는 목록 칸을 `SET` 에 넣지 않는다 — 값이 같아도 거부된다. 원문의 이후 단계 UPDATE(`status`·`updated_at`·`delivered_at`·`confirmed_at`, 품목의 `settled_quantity`·`updated_at`)는 모두 목록 밖이다(14절 I-3) |
| 약관 폐기 | `terms.retired_at` 과 트리거(SQL 로만) | 관리 화면의 폐기 단추·API(R-11) |
| 정책 | A-512 배송 칸 둘 | 3-F 자동 확정, 3-H 반품 칸 넷 — 같은 화면·API 에 칸을 더한다 |
| 전환 | 미완결 세기·잠금 | 3-F 「cms + 주문 있음」 모드(GAP-10 ①) |
| 권한 | 없음 | 3-F `order.view`·`order.update`(CQ15) |

---

## 12. 원문·개요와 달라지는 곳

| 원문·개요 | 이 스펙 | 근거 |
|---|---|---|
| 상태 값 한국어 16개 | 영문 코드 16개 | CQ14 (나) |
| 배송비 칸 없음(역산) | `orders.shipping_fee`, 합계 식 CHECK | CQ19 (나) |
| 원문 `subtotal` 칸 없음 | `subtotal_amount` 칸 — 합계 식을 한 행 CHECK 로 걸려고 | C-19 |
| 조합만 `FOR UPDATE` | 장바구니 → `site.type` → 상품 KEY SHARE → 조합 NO KEY UPDATE | C-9(교착·멱등) |
| 제출 약관 id 를 확인 없이 기록(원문 코드) | 제출 ⊆ 시행 중이 아니면 409 | C-20 |
| 약관 미동의·버전 불일치 400 | 422·409 | 1-B Q3 관례 |
| 이메일 미인증 주문 400 + P-113 | 403 | 개요 5.1, 2-B 꼴 |
| P-406 한도 없음 | 비회원 IP 분당 10·회원 계정 분당 10 | C-15, 독립 검토 I-4 |
| 설치 때 약관 넷 시드 | 시드 없음 | R-10 |
| `option_label` 「색상: 검정 / 사이즈: L」 | 장바구니와 같은 「검정 / L」 | R-20 |
| `order_items` 에 SKU 없음 | SKU 스냅샷 칸 | R-21 |
| 주문·품목·결제·환불의 행 DELETE 트리거만(`schema.sql:2044`·`:2051`). 동의·약관 트리거와 주문 표의 `UPDATE OF` 없음 | 주문의 번호·주인·금액 칸과 품목 스냅샷 칸 `UPDATE OF` 거부, 동의 UPDATE·DELETE 거부, 약관 UPDATE·DELETE 거부(폐기 표시 한 번 밖) | C-5, 독립 검토 I-3·I-5 |
| 약관 폐기 없음 | `terms.retired_at`(SQL 로만 — 화면은 후속) | C-20, R-11 |
| 전화 20자 「국가번호·하이픈 포함」(원문 30:189) | 숫자·하이픈만 받고 숫자만 저장, `+` 없음 | R-7, 독립 검토 M-1 |
| 원문 13:69 「나머지 11개 상태가 미완결」 | 12개(16 − 4) — 원문 오기 | P3C-15, 독립 검토 M-8 |
| P-405 경로 `/checkout`, 주 세션 지시(2026-12-12) 의 예 `/shop/checkout` | `/checkout` | R-4 |
| 할인 배분 「마지막 줄 보정」(주 세션 지시(2026-12-12) 의 예) | 최대 나머지법(원문 50) | C-18 |
| 약관·정책 저장의 재인증(주 세션 지시(2026-12-12)) | 재인증하지 않음(원문 15 5.3-1) | R-13 |

---

## 13. 승인 전 해석(Ruling 후보)·사용자 확인 전·Review Focus

| # | 해석 | 이유 | 바꾸면 |
|---|---|---|---|
| R-1 | 상태 16개를 지금 CHECK 에 모두 둔다 | 단계마다 돈 표를 고치지 않는다 | 3-C 값만 — 3-D~3-H 가 CHECK 를 갈아 끼운다 |
| R-2 | `move` 를 운영 호출처 없이 3-C 에 둔다 | 개요 3-C 범위, 비교-교환의 뜻을 3-D 전에 시험으로 고정 | 3-D 의 첫 호출과 함께 |
| R-3 | **결제 없는 주문이 재고를 잡고, 3-C 만 머지된 동안 shop → cms 가 사실상 늘 거부된다**(주문이 하나라도 있으면). 임시 처리 없음 | 배포는 Phase 4, 3-D 가 다음. 결제대기 10분 만료가 재고 묶기의 유일한 둑이다(원문 설계의 한계) | 관리자 수동 취소 — 원문 표 밖 전이 |
| R-4 | 주문서 경로 `/checkout` | 예약어, `/cart` 와 같은 꼴, 원문 경로 | `/shop/checkout` — 라우트 한 줄 |
| R-5 | 주문은 POST 때의 장바구니다. 주문서를 연 뒤 바뀐 가격·줄은 응답 금액이 말하고, 결제(3-D) 전에 다시 보인다. 같은 주인의 동시 수량 변경은 늦은 쪽이 진다. 첫 응답을 잃으면 둘째는 409 「장바구니가 비었습니다」다 | 원문 C9(기대 금액도 받지 않는다), 멱등을 장바구니가 진다(C-12) | 기대 합계를 받아 대조 — C9 와 부딪힌다 |
| R-6 | **주문 한도 — 비회원 IP 분당 10, 회원 계정 분당 10.** Phase 4 전 프록시 뒤에서는 비회원이 사이트 전체 한 버킷이다. 가짜 요청 10번이면 1분 동안 모든 비회원 주문이 429 다. 회원 한도는 계정마다라 프록시와 무관하다 | 지울 수 없는 행·재고 묶기. 회원 계정 하나도 묶을 수 있다(독립 검토 I-4) | 설정 `ondolithj.rate-limit.order-guest-ip`·`order-member` |
| R-7 | 우편번호는 숫자 5자리, 전화는 숫자·`-` 만(`+` 없음) 숫자 8~15개이고 **숫자만 저장한다** | 원화 고정·국내 배송(원문 30 3-2 「한국 5자리」). 3-F 비회원 조회가 숫자로 그대로 견준다(독립 검토 M-1) | 국제 번호 — `+` 와 저장 꼴을 다시 정한다. 꼴을 보지 않고 길이만 |
| R-8 | 회원도 주문자 전화를 받는다. 회원 이메일은 계정 값이다 | 원문 30 `orderer_phone` NOT NULL 의 이유 | — |
| R-9 | 비회원 이메일은 확인 메일 없이 꼴만 본다(소문자) | 원문 같음. 오타면 비회원 조회는 전화로 한다(3-F) | 확인 메일 — 메일 큐·토큰 |
| R-10 | 약관 시드가 없다. 0건이면 동의 없이 주문되고 관리 화면이 경고한다 | 공개 저장소에 법률 본문을 지어 넣지 않는다. 시드는 지울 길이 없다(R-11) | 설치 때 종류 넷을 빈칸 없이 시드 |
| R-11 | 약관은 추가만 한다. 잘못 넣은 버전·종류는 **폐기 표시(`terms.retired_at`)로 시행 중에서 뺀다. 폐기는 SQL 로만 가능하고, 관리 화면·API 는 후속이다.** 가장 늦은 버전을 폐기하면 앞 버전이 다시 시행 중이다. 잘못 넣은 미래 버전도 폐기로 뺀다 | 주 세션 지시(2026-12-12) 「수정·삭제 금지」, 원문 19 A-207 「삭제 — 이 화면에 없다」. 뺄 길이 없으면 잘못 넣은 필수 종류가 영원히 요구된다(독립 검토 I-5). 행은 남아 동의 이력이 그대로다 | 폐기 API·단추 — 처리기 하나와 `recordInTx` |
| R-12 | 시행 시각을 비우면 저장 시각, 과거는 DB CHECK 로 422 | 앱·DB 시계를 견주지 않는다 | — |
| R-13 | 약관 추가·정책 저장은 재인증하지 않는다 | 원문 15 5.3-1 「약관·정책 등 일상 편집」 | TARGETS 로 — 표 하나 |
| R-14 | 정책 저장 기록은 같은 트랜잭션, 요약에 금액 값을 싣는다 | CQ13 (가) 「가격」과 같은 부류 | 커밋 뒤 `record` |
| R-15 | 주문 표의 TRUNCATE 는 막지 않는다 | 앱 길이 없다. 시험 정리가 쓴다 | TRUNCATE 트리거 + 시험 정리 갈아 끼우기 |
| R-16 | **`GatingTest` P3A1_3 을 「주문 생성의 `FOR SHARE` 한 문장」만 허용하도록 좁힌다** — 문장 글자 전체로, commerce 전체에서 한 번(주석 포함)(독립 검토 M-15) | 원문 19 A-201 「유일한 예외」. 202 뒤 옛 컨텍스트가 받는 주문을 막을 다른 길이 없다(C-21) | 코어 도우미로 감싸기 — 검사가 뜻을 잃는다 |
| R-17 | 판매 중지 조합 지우기는 3-C 밖 | 개요 3-C 범위 밖. RESTRICT 가 나중 길을 지킨다 | 3-C 에 한 API — A2-2 `ponytail:` 해소 |
| R-18 | 관리자 주문 목록·상세는 3-F | 개요 W3-30 | — |
| R-19 | 접수 패널에 결제 단추가 없다. 주문번호·금액만 보인다 | 결제는 3-D | 「결제 준비 중」 꺼진 단추 |
| R-20 | `option_label` 은 장바구니와 같은 `Options.label`(값만), 옵션 없으면 빈 글자 | 규칙 한 벌(A2-2) | 원문 「그룹: 값」 꼴 — 새 함수 |
| R-21 | `order_items.sku` 스냅샷 | 주 세션 지시(2026-12-12), 관리 상세·피킹(3-F·3-I) | 칸 없이 조합에서 읽기 |
| R-22 | 주문번호 날짜는 서버 시간대, 충돌은 재시도 없이 500 | CQ22 (가). 하루 1만 건에서 충돌 확률 약 5×10⁻⁷(계산) | 한 번 다시 뽑기 |
| R-23 | 주문된 상품 지우기 409 문구 「주문된 상품은 지울 수 없습니다. 숨기세요」 | 원문 19 A-502 「물리 삭제 경로가 아예 없다」 | — |
| R-24 | 장바구니 `over_limit` 은 그대로(상품 합계만), 주문서 `over_limit` 은 배송비 포함 | 3-B 시험을 건드리지 않는다. 주문 생성이 최종 판정 | 장바구니에도 배송비 — 질의 하나·3-B 단언 변경 |
| R-25 | **합계 0원 주문(0원 상품만 + 배송비 0)을 막지 않는다** | 원문 규정이 없다(원문 50·19·30, `grep`). 금액 CHECK 는 0 을 허용한다. PG 최소 금액·0원 결제는 3-D 가 정한다(11절, 독립 검토 M-2) | 합계 0원이면 422 — 판정 한 줄 |
| R-26 | **비회원 주문 뒤 세션 ID 바꾸기(C-13)는 같은 세션의 동시 요청에 되돌려질 수 있다** — 설계는 그대로 두고, 화면은 제출 시작 때 진행 중인 조회를 취소하고 제출 중 새로 시작하는 조회를 멈췄다가 끝난 뒤 다시 읽는다(다른 탭·새 창·이미지 요청은 못 막음) | 9절 8 실측(구현 Task 5): 주문 생성과 같은 세션의 담기를 함께 보내면 20회 중 19회 spring-session-jdbc 4.1.1 이 다른 요청 종료 때 옛 ID 를 행에 되써 새 ID 쿠키의 세션 행이 없고 옛 ID 행이 되살아난다 — 다음 요청부터 장바구니 키를 잃는다(주문은 정상). 주 세션 결정(2026-12-12) — 사용자 확인 전, **3-D 의 grant 가 이 경쟁을 고려해야 한다** | 세션 저장소 쪽 해결(ID 바꾸기와 같은 세션의 다른 저장을 줄 세우기)·grant 를 세션 밖 표에 두기 — 3-D 가 정한다 |

**최종 보고 항목**(사용자 확인 전 — 주 세션이 사용자에게 올린다)

- 권고안을 따른 결정: **CQ3 (가)**·**CQ6 (가)**(상한 `MAX_AMOUNT` 하나 — 상품 합계 + 배송비)·**CQ9 (가)**·**CQ13 (가)**·**CQ14 (나)**(코드 16개 — 5.1)·**CQ15 (가)**·**CQ17 (가)**·**CQ18 (나)**·**CQ19 (나)**.
- 이 스펙의 추천:
  - **R-3** 결제 없는 주문의 재고 묶기, 3-C 만 머지된 동안의 전환 거부
  - **R-6** 비회원 주문 한도와 프록시 뒤 한 버킷, 회원 계정 한도(분당 10)
  - **R-10·R-11** 약관 시드 없음·추가만. 잘못 넣은 버전·종류는 폐기 표시로 뺀다 — **폐기는 SQL 로만 가능하고, 화면은 후속이다**
  - **R-25** 합계 0원 주문을 막지 않는다(3-D 가 PG 쪽을 정한다)
  - **R-7** 전화는 숫자와 `-` 만 받고(`+` 없음, 숫자 8~15개) **숫자만 저장한다** — 원문 30:189 「20자, 국가번호·하이픈 포함」과 다르다. 우편번호는 숫자 5자리
  - **C-1** 줄 판정을 하나로 모으며 **장바구니 보기의 동작이 바뀐다** — 단가 불변식(`0 ≤ 기본가 + 차액 ≤ 20억`) 밖의 공개 줄이 `ok` 에서 `unavailable` 이 된다(3-B 와 달라지는 유일한 곳, 기존 시험 무수정)
  - **R-13** 약관·정책은 재인증하지 않음 — 주 세션 지시(2026-12-12) 와 다르고 원문 15 를 따랐다
  - **R-16** `GatingTest` P3A1_3 좁히기
  - **C-18** 주 세션 지시(2026-12-12) 의 「마지막 줄 보정」 대신 원문의 최대 나머지법
  - **R-26**(구현 뒤 추가, 9절 8 실측) 비회원 주문 뒤 세션 ID 바꾸기가 같은 세션의 동시 요청에 되돌려져 장바구니 키를 잃을 수 있다 — 설계는 그대로, 화면 완화만. **3-D 의 grant 가 이 경쟁을 고려해야 한다**
  - **비회원 응답 유실**(C-12·11절 M-3, 3-C 독립 최종 검토 Important 1) 비회원 `POST /api/shop/orders` 가 커밋된 뒤 201 응답과 새 세션 쿠키를 함께 잃으면, 재시도는 질의 없는 409 「장바구니가 비었습니다」(`CheckoutController.java:209-211`)라 손님은 주문번호를 모른다. 3-C 에는 조회·메일이 없고 재고는 잡힌 채다(R-3 과 겹침) — 3-D 입력(접수 메일 등), 코드는 그대로

**Review Focus**(독립 검토 fable 에게)

1. **주문 생성의 잠금 차례**(C-9, 2.2·2.3)
   - 상품 `KEY SHARE` 가 상품 지우기와의 교착을 정말 없애는지 본다.
   - 장바구니 행 잠금이 담기·병합을 줄 세워, 5 의 줄이 4 가 잠근 조합 밖으로 늘지 않는지 본다. 수량·빼기는 장바구니 행을 잡지 않는다(3-B 2.2) — 줄기만 하는지 본다.
   - 멱등의 두 겹(C-12 ⓐⓑ)이 정말 서로를 대신하는지 본다. ①만 멱등을 진다고 볼 수 있으나, 이 스펙은 줄을 잠금 뒤 새 문장으로 읽으므로 ⓑ도 막는다고 판단했다(V2a·V2b).
2. **금액**: CHECK 식의 `::bigint`, 상한 검사 하나가 모든 칸을 `integer` 안에 두는지, `apportion` 의 반례와 동률 규칙, `shippingFee` 경계(기준액 0).
3. **상태**: CHECK 16개와 enum 의 일치, 5.2 의 25쌍이 원문 14 다이어그램과 같은지, 5.3 「역전이」 정의(`→ delivered` 복귀)가 W3-07 의 뜻과 맞는지.
4. **전환 ↔ 주문 생성**(C-21): 두 방향 잠금과 202 뒤 옛 컨텍스트의 틈, 코어 종료 목록 상수와 enum 의 대조, `GatingTest` 좁히기의 정당성.
5. **개인정보**: 정화가 덮는 범위(8~12 의 모든 문장인가, 판정 단계의 예외는), 422 문구에 입력 값이 없는지, 세션 ID 바꾸기의 자리(커밋 뒤).
6. **약관 판정**: 「종류별 최신 → 필수」, 409·422 갈래, `now()` 하나로 판정·기록이 맞는지.
7. **삭제 트리거 범위**(TRUNCATE 제외)가 기존 시험 정리와 원문 00023 의 교훈 사이에서 옳은 선인지.

---

## 14. 독립 검토 반영(2026-12-12)

검토의 각 항목을 `파일:줄`·원문·이 스펙의 해당 절로 다시 확인한 뒤 처분했다. 판정은 주 세션이 내렸다. 거부한 항목은 없다. 검토가 「확인함」으로 적은 것은 손대지 않았다. 줄 번호는 이 작업에서 직접 연 것이다.

| 항목 | 확인 | 처분 |
|---|---|---|
| I-1 Task 순서 — `FOR SHARE` 를 넣는 첫 판 Task 3 커밋에서 기존 P3A1_3 이 Red 가 되고, 그 잠금을 Red 로 만드는 시험(P3C-15 경쟁 ②)·변이(V10)는 Task 4 에 있었다 | `GatingTest.java:182-188` — commerce 소스에 `site.type`·`SiteMode` 글자가 하나라도 있으면 실패한다(확인). 첫 판 10절 | 채택. 좁히기·경쟁 ②·V10 을 `FOR SHARE` 를 넣는 주문 생성 Task(새 Task 4)로 옮겼다. 경쟁 ②는 shop 으로 뜬 `OrderApiTest` 에 둔다 — `SiteTypeApiTest` 는 cms 로 떠(`SiteTypeApiTest.java:52-55`, 확인) 주문 경로가 없다. Task 를 다시 매겼다(10절 — M-17 과 함께 여덟). C-21, 8.3 `GatingTest` 행, 8.4, P3C-15·22 |
| I-2 `apportion` 의 곱이 넘칠 수 있다 | 첫 판 C-18 의 「≤ 2×10⁹ × 2×10⁹」는 d ≤ 2×10⁹ 를 가정했다. 첫 판 P3C-3 무작위 표(줄 100·금액 0~MAX)는 Σ 가 2×10¹¹ 까지라 d·a 가 4×10²⁰ 이다 | 채택. 계약에 「금액 ≥ 0, Σ ≤ MAX_AMOUNT, 0 ≤ d ≤ Σ — 어기면 IllegalArgumentException」과 「S = 0 이면 모두 0」을 적었다. 무작위 표는 Σ ≤ MAX 로 만든다. 손으로 셈한 `[999,1,1]`·1000 → `[998,1,1]`, `[1,1,1]`·2 → `[1,1,0]`, `[5,5,5,1]`·15 → `[5,5,4,1]` 를 표에 넣었다(C-18, P3C-3) |
| I-3 DELETE 만 막으면 동의의 `terms_id`·품목 단가·수량·이름·주문 금액 넷·`order_no`·`user_id` 가 UPDATE 로 바뀐다 | 첫 판 4절 트리거는 DELETE 셋과 약관 UPDATE 하나였다. 원문 `schema.sql:2037` `operation_logs_no_update_cols`(`BEFORE UPDATE OF …`) 꼴(확인). PostgreSQL 문서: `UPDATE OF` 는 목록 칸이 `SET` 대상이면 값이 같아도 발화한다(context7, 확인). 이 표들의 FK 는 모두 RESTRICT 라 FK 동작의 내부 UPDATE 가 없다 — `V3__admin_shell.sql:38-43` 의 `WHEN` 이 필요 없다. **이후 단계 점검**: 원문의 주문 표 UPDATE 는 `internal/commerce/queries/order.sql:107`(`delivered_at`)·`:110`(`confirmed_at`)·`:167`(`status`·`updated_at`)과 `refund.sql:16·39·63`(`order_items.settled_quantity`·`updated_at`)뿐이다. 모두 목록 밖이다(확인). 환불 한도는 `payments.refunded_amount` 에 있다(원문 13:443, 확인) — 주문 금액 칸을 고치지 않는다 | 채택. 같은 함수로 `orders_no_update_cols`·`order_items_no_update_cols`(검토의 목록 그대로)·`order_agreements_no_change`(UPDATE OR DELETE)를 걸었다. C-5 거부한 대안의 「칸별로 갈라야 한다 … 합계 CHECK 가 이미 막는다」를 고쳤다 — CHECK 는 칸끼리의 어긋남만 막고, 넷을 함께 고친 행은 막지 못한다. 상태·이후 단계 칸은 목록 밖이라 3-D~3-H 의 UPDATE 가 막히지 않는다. 이후 단계는 목록 칸을 `SET` 에 넣지 않는다(11절). P3C-1 에 「칸 하나씩 같은 값 UPDATE → 거부, status UPDATE → 통과」를, 8.2 에 V18 을 더했다(C-5, 4절, 7절 5.11·위협, 12절) |
| I-4 회원 주문에 한도가 없다 | `CartController.java:239` — 담기 한도도 `actor == null` 일 때만 센다(확인). 첫 판 C-15 「회원은 세지 않는다」 | 채택. 같은 제한기에 키 `order\|u:<user_id>`, 설정 `ondolithj.rate-limit.order-member`(기본 10 — 비회원과 같은 값)를 둔다. 계정 키라 프록시와 무관하다. 그래서 거부한 대안 「회원까지 — 프록시 뒤 사이트 전체」는 「회원을 IP 로 세기」로 고쳤다. `RateLimitProperties` 칸이 둘이 된다(8.3 `AuthFixture` 두 줄, `RateLimiterTest:104` 인자 둘). P3C-13 에 회원 한도, 8.2 에 V19 를 더했다(C-15, R-6, 7절 1.12·위협, 12절) |
| I-5 약관 종류·버전의 정규화가 없고, 잘못 넣은 종류를 없앨 길이 없다 | 첫 판 C-10 의 trim·NFC 는 주문 칸만이다. C-20 은 추가만이고 첫 판 R-11 은 「지울 길이 없다」였다 | 채택(작게). 종류·버전은 앞뒤를 떼고 NFC 로 맞춘 뒤 본다. V23 에 `terms.retired_at timestamptz NULL` 을 둔다. `terms` 트리거는 DELETE, `retired_at` 밖 칸의 UPDATE, `retired_at` 의 값 → NULL·다른 값 UPDATE 를 거부한다 — NULL → 값 한 번만 지난다. 시행 중 질의는 `WHERE … AND retired_at IS NULL` 이고 `DISTINCT ON` 앞이다. 가장 늦은 버전을 폐기하면 앞 버전이 다시 시행 중이다. 잘못 넣은 미래 버전도 폐기로 빠진다 — 첫 판 R-11 의 「그 시각에 시행된다」가 풀린다. 폐기된 행도 P-411 은 200 이다(동의 이력). A-207 목록은 `retired_at` 을 싣는다. 폐기 API·화면은 범위 밖이다 — R-11 과 최종 보고 항목에 「SQL 로만 가능, 화면은 후속」을 적었다. P3C-1·10·19·20 에 시험을 더했다(C-5, C-20, 2.1, 2.6, 3절, 4절, 6.5, 11절, 12절) |
| M-1 국내 배송인데 전화의 `+` 를 받고 꼴 그대로 저장한다 | 첫 판 C-10 「맨 앞 `+` 하나 허용」과 4절 길이 CHECK. 원문 30:189 「20 — 국가번호·하이픈 포함」(확인) | 채택. 숫자·하이픈만 받고 숫자만 저장한다. 4절 CHECK 를 `~ '^[0-9]{8,15}$'` 로 바꿨다(C-10, C-13, R-7, P3C-1·11, 11절, 12절) |
| M-2 합계 0원 주문 | 원문 50·19·30 에 「0원」·「최소 금액」 규정이 없다(`grep`, 확인). 금액 CHECK 는 0 을 허용한다 | 채택. 이번엔 허용하고 R-25 로 올렸다. 3-D 입력(PG 최소 금액·0원 처리)으로 11절에 적었다 |
| M-3 비회원이 첫 응답을 잃으면 | C-13 — 세션 ID 는 커밋 뒤 바뀐다. 바뀐 ID 는 잃은 201 의 `Set-Cookie` 에 실린다 | 채택(기록). 다음 요청은 옛 ID 라 세션이 없고, 키가 없어 질의 없는 409 다. 주문번호도 모른다. 3-D 의 세션 grant 도 같이 잃는다(추정). 「방금 주문했다면 접수된 것입니다」는 비회원에게 반만 참이다. 3-D 입력으로 11절에 적었다(C-12, 6.3) |
| M-4 `now()` 는 트랜잭션 시작 시각이다 | 첫 판 2.1·C-20 의 시행 판정이 `now()` 였다. 주문 트랜잭션은 ①~④ 에서 기다릴 수 있다 | 채택. 시행 판정은 모두 `clock_timestamp()` 다(2.1, C-20, P-411). 9절 10 을 고쳤다 |
| M-5 장바구니 보기는 단가 불변식을 보지 않는다 | `CartController.java:171-177` — `sellable` 은 공개 둘뿐이다(확인). 첫 판 C-1 은 주문서 GET 이 보기와 같은 판정을 쓴다고 했다 | 채택. 줄 판정 하나(공개 둘 ∧ `unitPriceError` 없음)를 보기·주문서·주문 생성이 함께 쓴다. 3-B 와 달라지는 곳은 불변식 밖 공개 줄이 `unavailable` 이 되는 것 하나다. 그런 줄을 심은 3-B 시험이 없어(`CartApiTest.java:451-473`, 확인) 기존 시험은 무수정이다. 보기만 3-B 판정으로 두면 장바구니의 「주문하기」 링크가 주문서에서 막히는 줄에 보인다 — 그래서 셋을 맞췄다. P3C-20 에 시험을 더했다(C-1, 2.1, 2.2 5·6, 8.3) |
| M-6 주인 없음 409 가 한도 셈 뒤에 있었다 | 첫 판 2.2 0 | 채택. 칸 검사 → 주인 없음 409(질의·셈 없음) → 회원 `Unverified` → 한도 차례다. 칸 검사 422 와 주인 없음 409 는 세지 않고, 트랜잭션 안의 거절은 센다(C-15, P3C-13) |
| M-7 12절 「트리거가 TRUNCATE 도 막음」은 원문과의 차이가 아니다 | 원문 `schema.sql` 의 TRUNCATE 트리거는 `operation_logs` 하나다(`:2023`). 주문 표는 행 DELETE 만이다(`:2044`·`:2051`, 확인) | 채택. 그 행을 지우고, 실제 차이(`UPDATE OF`·동의·약관 트리거 — I-3·I-5)를 새 행으로 적었다 |
| M-8 P3C-15 의 「종료 상태 넷만 있는 주문 16행」 | 문장이 스스로 어긋난다. 상태는 16개다(원문 `schema.sql` `orders_status_known`, 확인). 미완결은 16 − 4 = 12 다. 원문 13:69 「나머지 11개」는 원문 오기다(확인) | 채택. 「상태마다 한 행씩 16행 → 12」로 고쳤다. 종료 넷만 있으면 전환이 거부되지 않는 양성 시험(cms 컨텍스트라 204)을 더했다. 원문 오기는 12절에 적었다 |
| M-9 경계값 | 첫 판 P3C-7 은 「20억 초과」만, P3C-4 는 배송비 값이 없었다 | 채택. P3C-7 은 기준액 0 에서 정확히 20억 → 201, 20억 + 1 → 422 다. P3C-4 는 배송비 3,000 을 실은 합계 32,000 이다 |
| M-10 V17 의 희생자가 원시 연결의 DELETE 일 수 있다 | PostgreSQL 은 교착을 찾은 쪽 하나를 되돌린다. 어느 쪽인지는 기다리기 시작한 때에 달린다(추정) | 채택. P3C-16 은 원시 연결의 DELETE 도 40P01 없이 끝남까지 단언한다. 9절 14 로 잰다 |
| M-11 23514 재고 갈래를 도는 시험이 없다 | 조합 잠금이 있으면 이 갈래에 닿지 않는다(C-9 ④) | 채택. V1 을 두 단계로 했다. ① 잠금만 빼면 P3C-8 은 Green 이고 진 쪽이 23514 갈래의 422 다(실행 기록). ② 절대값 쓰기까지 빼면 Red 다(C-16, 8.2) |
| M-12 비우기와 2.2 12 의 줄 여럿 삭제 | 3-B 비우기는 장바구니 행을 잡지 않는다(`CartController.java:379-384`, 확인) | 받아들임. 2.3 에 자기 경쟁(늦은 쪽이 진다)과 교착 때 한쪽 500 을 적었다 |
| M-13 배송 설정 값은 `text` 다 | `settings.value text`(`V1__init.sql:50-55`, 확인) | 채택. 정수가 아니거나 범위 밖이면 500 이다 — 0(무료)으로 떨어지지 않는다. 주문서·주문 생성·A-512 GET 이 같은 읽기를 쓴다(C-19, 2.2 6, P3C-7·18·20) |
| M-14 `agreed_terms` 개수 상한 | 첫 판 C-10 에 상한이 없다 | 채택. 50개까지, 넘으면 422 `errors.agreed_terms` 다(C-10, P3C-10) |
| M-15 좁힌 P3A1_3 이 「FOR SHARE 포함」만 보면 같은 파일의 다른 문장에 `site.type` 을 끼울 수 있다 | 첫 판 P3C-22·8.3 | 채택. 문장 글자 전체와 commerce 전체 등장 1회(주석 포함)로 고정한다(C-21, R-16, P3C-22, 8.3) |
| M-16 표기와 변이 수 | 0절 머리의 「변이 `V-n`」과 표의 `V1` | 채택. `Vn` 으로 통일했다. 첫 판 표는 18행(V2a·V2b 포함)이다. 반영 뒤 21행이다(V3a·V3b, V18·V19) — 8.2 머리에 적었다 |
| M-17 첫 판 Task 3 이 크다 | 첫 판 10절 Task 3 | 채택. 주문서 GET·줄 판정 / 주문 생성 / `Unverified`·한도·세션·정화 셋으로 나눴다. 화면도 공개·관리 둘로 나눠 모두 여덟이다(10절) |
| M-18 9절 실측 보강 | 첫 판 9절 1~12 | 채택. 13 SKU NULL `text[]` 바인딩, 14 교착 희생자, 15 `IN (부질의) ORDER BY … FOR KEY SHARE` 의 잠금 차례를 더했다 |
| M-19 상품 지우기가 먼저 커밋되면 남은 줄만으로 201 | 2.3 「주문 ↔ 상품 지우기」 | 받아들임(명시). 2.3 에 한 줄 — 응답의 금액이 말한다(R-5) |
| 자체 정정(검토 밖) | 첫 판 8.4·8.2 「V9 는 202 로 지나 재기동이 걸린다」. `SiteTypeApiTest` 는 cms 로 떠, 목표 cms 는 같은 유형 갈래(`SiteTypeController.java:88`)의 204 다(확인) | V9 의 Red 를 「409 자리 204」로 고치고 8.4 를 고쳤다. V3 은 주문서 GET(Task 3)과 주문 생성(Task 4)이 따로 셈하므로 V3a·V3b 로 나눴다 |
