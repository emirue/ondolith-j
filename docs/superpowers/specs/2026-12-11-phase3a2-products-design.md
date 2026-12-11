# Phase 3-A2 설계 — 상품·옵션 조합·재고·상품 사진 관리(관리자)

작성 2026-12-11, 스펙 담당(역할 에이전트). **사용자 확인 전.** 같은 날 독립 검토를 반영했다(14절). 브랜치 `feat/phase3a2-products`(main `402fea8`). 원문 ondolith(`~/projects/emirue/ondolith`, `1e16a43`)는 읽기만 했다.

- **결정의 정본**: `docs/decisions.md` 끝의 「Phase 3 커머스 — 기획 결정 (2026-12-10)」이다. 채택한 추천안을 뒤집지 않는다. 이 단계에 닿는 것은 다음이다.
  - CQ6(금액 `integer` 정수 원, 계산 `long`·넘침 검사)
  - CQ11(상품 사진은 기존 사진 처리 재사용 + 별도 표, 숨긴 상품 사진 404)
  - CQ12(관리자 커머스 화면은 chunk 하나)
  - CQ13(돈·재고 작업만 같은 트랜잭션 기록)
  - CQ15(권한은 처음 쓰는 단계에서)
  - 잠금 순서 `orders → product_variants(id 순) → order_items(id 순) → payments`
- **범위·위험의 출처**: 개요 `2026-12-10-phase3-commerce-overview.md` 의 3-A2 절, 2.0 제약 8·9·10, 3절, 4.5-8·12, 5.2 「동시 이미지 개수 상한」·「상품 이미지 상한」 행.
- **뼈대**: 3-A1 이 만든 것 위에 쌓는다 — `commerce` 패키지·`CommerceModule`·`CategoriesController`·`product.manage`·V20·관리자 `shop` chunk·메뉴 게이트(「Phase 3-A1 구현 결과」·「독립 최종 검토」).
- **기능 상세의 단일 출처**: 원문 `docs/` 다. 원문과 같은 것은 문서 이름·절만 적는다.
- **표기**: 「확인」은 이 작업에서 파일·코드를 직접 연 사실이다(`파일:줄`). 「추정」은 보지 않은 판단이다. 「미확인」은 13절에 모았다.
- **이 작업은 문서만 썼다.** 코드·빌드·시험·Docker 는 돌리지 않았다. 측정 Task 는 두지 않는다(Phase 3 끝에 한 번 — 개요 6절).
- 번호: 완료 기준 `P3A2-n`, 이 스펙의 결정 `A2-n`, 승인 전 해석 `R-n`, 변이 `V-n`.

---

## 0. 목표·범위

### 0.1 목표

이 단계가 끝나면 다음이 성립한다.

- 쇼핑몰(shop) 관리자가 상품을 만들고, 고치고, 숨기고, 지운다. 상품 목록에서 찾아 상세로 간다(A-501·A-502).
- 옵션 그룹과 값을 넣으면 서버가 값의 곱으로 조합을 만든다. 조합마다 SKU·바코드·가격 차액·재고·판매 중지를 고친다(A-503).
- 재고는 증감으로만 움직인다. 동시 두 증감은 둘 다 반영된다. 재고는 음수가 될 수 없다(DB CHECK).
- 상품 사진을 올리고 지운다. 사진은 1-C3 처리(재인코딩·EXIF 제거·1920·480 썸네일)를 지난다. 숨긴 상품의 사진은 공개 주소에서 404 다(P-306).
- 가격·재고를 바꾸는 저장은 작업 로그와 같은 트랜잭션이다. 기록이 실패하면 저장도 되돌린다(CQ13 의 첫 적용).
- 3-B(공개 상품·장바구니)와 3-C(주문)가 기댈 표·불변식·잠금 순서가 생긴다.

### 0.2 범위

| 항목 | 이 단계가 만드는 것 |
|---|---|
| FR-601 | 상품 CRUD, 노출(기본 숨김), 상품 사진 올리기·지우기·서빙(P-306) |
| FR-602 | 옵션 그룹·값, 조합 생성(값의 곱), 조합별 가격 차액·재고·품절·판매 중지 |
| FR-615 나머지 | `product_categories`(N:M), 상품 저장의 카테고리 집합 교체, 상품이 연결된 카테고리 지우기 409 |
| FR-627 | 조합 바코드 칸(DB 유일). 스캔·식별은 3-I |
| FR-706 일부 | A-501 행 링크·「다음」 링크 |
| 권한 | `product.view` 시드(operator 전역). 쓰기는 3-A1 의 `product.manage` |
| CQ13 | `OperationLog` 의 같은 트랜잭션 기록 길(가격·재고) |
| 데이터 | `V21__products.sql` — `products`·`product_options`·`product_variants`·`product_categories`·`product_images` |

### 0.3 범위 밖 — 이 단계는 만들지 않는다

- **공개 상품 화면과 그 API**(P-301~P-305 — 목록·카테고리별·상세·조합 조회·검색), **공개 `/shop/**` lazy 트리**, **cms 공개 JS 표지 E2E**. 모두 3-B 다. 공개 쪽에서 이 단계가 만드는 것은 P-306 사진 서빙 둘뿐이다(A2-6).
- **장바구니**(3-B), **주문·주문 품목 스냅샷·약관·배송비**(3-C), **결제**(3-D 이후).
- **주문이 상품·조합을 가리킬 때 지우기를 막는 FK 와 그 409**. `order_items` 표가 3-C 에 생긴다(A2-5, 10절).
- **공개 검색 질의**(FR-614). `search_vector` 열과 GIN 은 V21 에 만들지만 읽는 곳은 3-B 다(A2-11).
- **재고 작업 화면**(A-513~A-517 — QR·입고·실사·피킹·재고 목록)과 식별 함수. 3-I 다. 바코드 칸만 이 단계가 받는다.
- **주문 할인**(FR-626, 3-C). 상품 단위 할인가 칸도 두지 않는다 — 음수 가격 차액이 할인 조합이다(A2-1).
- **사진 순서 바꾸기·대표 지정**(원문 13 A-502 「순서를 바꾸는 동작은 두지 않는다」).
- 상품 메타·OG·sitemap(Phase 4), 메모리 측정(Phase 3 끝).

### 0.4 결정 → 절

| 결정 | 요지 | 이 스펙 |
|---|---|---|
| CQ6 (가) | DB `integer` 정수 원, 계산 `long` + 넘침 검사 | A2-1. 상한은 원문 `MaxAmount` 20억 |
| CQ11 (가) | 처리는 1-C3 그대로, 표는 따로, 숨긴 상품 404 | A2-6. 처리 자리를 「파일 만들기」와 「행 넣기」로 나눈다 |
| CQ12 (가) | 관리자 커머스 화면은 `shop` chunk 하나 | A2-13, 5절 |
| CQ13 (가) | 돈·재고 동작만 같은 트랜잭션 기록 | A2-9. 이 단계가 첫 적용이다 |
| CQ15 (가) | 권한은 처음 쓰는 단계에서 | A2-10(`product.view`) |
| 잠금 순서 | `orders → product_variants → order_items → payments` | A2-8. `products` 한 행을 `orders` 와 `product_variants` 사이에 둔다 |

---

## 1. 결정(번호·근거)

| # | 결정 | 근거 |
|---|---|---|
| **A2-1** | **금액.** 금액은 DB `integer` 정수 원이다. API 는 JSON 숫자를 `BigDecimal` 로 받는다. 저장 전에 `intValueExact()` 를 지나야 한다 — 소수부가 있거나 int 밖이면 422 다. 범위는 셋이다. ① `base_price` 는 0 이상 `MAX_AMOUNT = 2,000,000,000` 이하다. 0원은 받는다(사은품). ② `price_delta` 는 `±MAX_AMOUNT` 다. 음수가 할인 조합이다. ③ **판매 중(`is_visible`) 조합의 단가 `base_price + price_delta` 는 0 이상 `MAX_AMOUNT` 이하다.** ③은 상품 저장과 조합 저장 **둘 다** 상품 행 잠금 아래에서 본다(A2-8). 상품 고치기는 잠금을 잡은 **뒤에** 판매 중 조합의 차액을 읽는다. 잠금 없이 읽으면 동시 조합 저장과 서로 옛 값을 보고 둘 다 통과한다(P3A2-13·V11). 셈은 `long` 이다. 순수 함수 `commerce/Money`(`MAX_AMOUNT`, `priceError`, `unitPriceError`)에 둔다. DB 는 ①②를 CHECK 로 한 번 더 막는다. ③은 표 둘에 걸쳐 CHECK 로 막지 못한다 — 애플리케이션 불변식이고 3-C 가 주문 때 다시 본다 | CQ6 (가), 원문 50 「금액」, 원문 30 「DB가 막지 못해 애플리케이션 불변식으로 남는 것」의 `base_price + price_delta >= 0`(`30-data-model.md:1469`, 확인), 원문 `amount.go` 의 `MaxAmount = 2_000_000_000`(「금액 컬럼(integer, 약 21.4억)에 들어가는 가장 큰 둥근 수」, 18~23행 확인). `Integer` 로 받으면 Jackson 이 `1.5` 를 1 로 자른다 — 그래서 카테고리 순서 칸이 `BigDecimal` 이다(`CategoriesController.java:67-70`, 확인). 원문은 ③을 주문 때만 본다(`amount.go:47-51`, 확인). 저장 때 막아야 팔 수 없는 조합이 공개되지 않는다(R-2) |
| **A2-2** | **옵션·조합 모델.** 옵션 그룹은 `product_options`(이름 1~50자, 값 1~50개, 값 1~50자, 상품 안에서 이름 유일)다. **그룹은 상품당 3개까지다**(R-3). 조합은 `product_variants` 이고, `option_values` 는 그룹명을 키로 한 JSON 객체다(`{"색상":"빨강","사이즈":"L"}`). 조합은 **서버가 값의 곱으로 만든다** — 클라이언트는 조합을 만들거나 id 를 지정하지 못한다. 곱이 500 을 넘으면 아무것도 쓰지 않고 422 다. **상품당 조합 행 총수는 2,000 이 상한이다**(R-21). 조합은 지우지 않고 판매 중지만 하므로, 그룹 이름을 바꿀 때마다 최대 500행이 쌓인다. 옵션 저장이 넣은 뒤 행 수가 2,000 을 넘으면 422 이고 전부 되돌린다. 이름·값은 앞뒤 공백을 뗀 뒤 NFC 로 맞춘다 — 맥의 NFD 한글 입력이 다른 키·다른 값이 되지 않게. 글자와 섞인 영폭 문자(`\p{Cf}`)는 받아들인다(3-A1 R-18 과 같은 처분). 옵션 저장은 그룹 목록 **통째 교체**다. 다음 넷이 따른다. ① 곱에 새로 든 조합은 재고 0·차액 0·판매 중으로 생긴다. ② 곱에서 빠진 판매 중 조합은 **판매 중지**로 바뀐다. 행·재고는 남는다. ③ 곱에 다시 들어와도 되살리지 않는다. ④ 그룹 이름이나 값을 바꾸면 「빼고 더하기」다. 옛 조합은 판매 중지되고(재고는 거기 남는다), 새 조합이 재고 0 으로 생긴다(R-4). **옵션 없는 상품은 조합 `{}` 하나다.** 상품을 만들 때 같은 트랜잭션에서 만든다(R-7). 첫 그룹을 넣으면 `{}` 는 곱에 없어 판매 중지가 된다. 그룹이 있는 상품을 빈 목록으로 저장하면 422 다. 판정 함수(정규화·곱·상한·라벨)는 순수 함수 `commerce/catalog/Options` 다. 라벨은 곱 안 조합이면 옵션 순서대로 값을 잇는다. 곱 밖 조합은 지금 옵션에 그 키의 순서가 없으므로 키의 UTF-16 코드 단위 순(Java `String.compareTo`·JS 기본 `sort()`)으로 값을 잇는다. 화면과 작업 로그가 같은 규칙을 쓴다. `ponytail:` 조합을 지우는 경로가 없어 2,000 에 닿은 상품은 새 조합을 만드는 옵션 저장을 못 한다 — 3-C 가 「주문이 가리키지 않는 판매 중지 조합 지우기」를 더할 때 올린다 | 원문 30 「`option_values`의 키는 그룹명 문자열이다」(931행, 확인), 원문 19 A-503 「조합은 옵션 값의 곱으로 서버가 만든다」·「모두 비우면 `{}` 하나」·「이미 그룹이 있는 상품은 비울 수 없다(422)」(확인). 원문 `SetOptions` 는 곱 상한 `maxVariants = 500` 을 먼저 세고, 이미 있는 조합은 건드리지 않으며, 빠진 조합은 판매 중지만 하고, 다시 든 조합은 되살리지 않는다(`product_admin.go` 「SetOptions」·「maxVariants」, 확인). 원문에는 그룹 수 상한이 없다 — 값 50개·곱 500·4,096바이트만 있다(R-3). 원문 30 은 「그룹명 변경 시 같은 트랜잭션에서 조합 키를 함께 갱신」이라 쓰지만 원문 코드는 그렇게 하지 않는다. 통째 교체 API 는 이름 바꾸기와 빼고 더하기를 가를 수 없다(R-4) |
| **A2-3** | **재고는 증감(delta)으로만 움직인다.** 조합 저장의 `stock_delta` 는 금액 칸처럼 `BigDecimal` 로 받아 `intValueExact()` 를 지나야 한다. `1.5`·`1e400` 은 422 이고, `null`·빠짐은 0 이다. 쓰기는 `UPDATE … SET stock = stock + ?` 한 문장이다. 읽고-더하고-쓰는 경로가 코드에 없다. **절대값 칸 `stock` 이 실리면 422 다.** 무시하지 않는다(R-6). 값이 `null` 이어도 실린 것이다. 그래서 숨긴 칸을 `JsonNode` 로 받아 명시 `null`(`NullNode`)과 빠짐(Java `null`)을 가른다. `PagesController` 의 `Object status` 꼴은 둘을 가르지 못한다(추정 — P3A2-10 이 고정). 판정에 쓰는 현재 재고는 잠금(A2-8) 아래에서 읽는다. 그 값으로는 「재고가 부족합니다. 현재 재고: N」 문구와 `0 ≤ 현재 + delta ≤ Integer.MAX_VALUE` 판정만 한다. 쓰기는 늘 증감 문장이다. `CHECK (stock >= 0)` 이 마지막 둑이다 — 제약 이름 `product_variants_stock_check` 위반을 같은 422 로 받는다. **원문의 재고 버전(낙관적 잠금) 칸은 두지 않는다**(R-6 — 사용자 확인 전 Ruling. 대가 둘과 대안은 R-6). 화면은 연결 실패·5xx 뒤에 상세를 다시 읽고 조정 칸을 비운다(5.4). 품절과 판매 중지는 다르다. 품절은 판매 중이면서 재고가 0 인 조합이다. 판매 중지는 `is_visible = false` 다. 상품이 「품절」인 것은 판매 중 조합의 재고 합이 0 일 때다. 백오더는 없다 | 원문 30 「재고는 delta 갱신만 하고 절대값 UPDATE 경로를 만들지 않는다 — delta 두 건은 순서와 무관하게 둘 다 맞다」(935행, 확인). 원문 19 A-503 「재고 절대값 — 필드 자체를 두지 않는다. 실려 오면 거부 — 무시는 조용해서 오조작을 놓친다」(확인). 이 저장소에도 같은 꼴이 있다: 실리면 422 로 거절하려는 숨긴 칸(`PagesController.java:66` 의 `@Schema(hidden = true) Object status`, 확인). 개요 3-A2 완료 기준 ② 「재고 수기 변경 동시 두 건이 합산된다」. 원문 `EditVariants` 의 `Version` 은 선택 칸이다 — 보내면(0 이상) 화면이 읽은 재고와 지금이 다를 때 409 다(`product_admin.go:190-194`, 확인). 화면이 늘 보내면 동시 두 증감 중 하나가 409 라 ②와 맞선다. 보내지 않는 요청끼리는 합산된다(R-6 의 대안이 이 꼴이다). 원문 50 「백오더 없음. 품절 처리」(39행, 확인) |
| **A2-4** | **SKU·바코드.** 둘 다 선택 칸이다. 앞뒤 공백을 떼고, 빈 값은 NULL 로 둔다. 64자 이하이고 제어 문자가 있으면 422 다(`SiteName.optionalError(raw, 64)` — 3-A1 이 만든 선택 칸 규칙). 형식은 보지 않는다. **전역 유일**이다. NULL 은 여럿이어도 된다. 제약에 이름을 단다(`product_variants_sku_key`·`product_variants_barcode_key`). 23505 를 그 이름으로 갈라 409 「이미 쓰이는 SKU 입니다」·「이미 쓰이는 바코드입니다」로 낸다. 칸 키는 `variants.<조합 id>.sku`·`.barcode` 다. **한 요청에서 두 조합의 SKU(또는 바코드)를 맞바꾸면 409 다.** 행마다 id 순으로 UPDATE 하고 UNIQUE 는 즉시 검사라, 첫 행이 둘째 행의 옛 값과 부딪힌다. 요청 전체가 되돌아간다. 화면 문구는 서버 409 그대로이고, 한쪽을 비워 저장한 뒤 다시 넣으면 된다 | 원문 19 A-503 「형식은 검사하지 않는다」·「64자 상한 + UNIQUE … WHERE … IS NOT NULL」·「빈 칸은 NULL」(확인). 원문 코드도 두 위반을 제약 이름으로 가른다 — 「한 오류로 접으면 바코드가 겹쳤는데 『이미 쓰이는 SKU』라고 답한다」(`product_admin.go`, 확인). 제약 이름으로 가르는 꼴이 이미 있다(`CustomFields.java:194-197`·`CommentsController.java:156-159`, 확인). PostgreSQL 의 보통 UNIQUE 는 NULL 끼리 겹치지 않으므로 부분 인덱스가 필요 없다(추정 — P3A2-1 이 「NULL 둘」을 넣어 고정한다) |
| **A2-5** | **상품 CRUD.** 이름은 `SiteName.error(raw, 200)` 이다. 주소(슬러그)는 `Slug.error` 이고 **바꿀 수 있다**(R-9). 중복은 409 「이미 사용 중인 주소입니다」다. 설명은 **평문**이다. 빈 값이어도 된다. 상한은 20,000자(코드 포인트)다. 탭·줄바꿈 밖의 제어 문자와 짝 잃은 대리 문자가 있으면 422 다 — 댓글 본문과 같은 정규식이다(R-18). 정화기를 쓰지 않는다. **만들기 본문에는 `is_visible` 이 없다.** 새 상품은 늘 숨김이다(R-8). 카테고리는 `category_ids` 이고 **보낸 집합이 저장되는 집합**이다. 칸은 필수다 — 빠지면 422 「필수입니다」이고, 빈 배열이 미분류다(빠진 칸이 집합을 조용히 비우지 않게, R-19). 상품 칸 쓰기와 같은 트랜잭션에서 **빠진 것만 지우고 새 것만 넣는다** — `DELETE FROM product_categories WHERE product_id = ? AND category_id <> ALL(?)` 뒤 `INSERT … SELECT ?, unnest(?::uuid[]) ON CONFLICT DO NOTHING` 이다. 그대로인 연결 행은 건드리지 않는다. 전부 지우고 넣으면 교착할 수 있다: 상품 저장은 연결 행을 쥔 채 카테고리 FK 검사를 기다리고, A-509 지우기는 카테고리 행을 쥔 채 그 연결 행의 RESTRICT 검사를 기다린다(`CategoriesController.java:225-231`, 추정 — P3A2-4 의 경쟁 시험이 「그대로인 연결은 잠금을 기다리지 않는다」를 고정한다). 없는 카테고리가 있으면 FK 위반이고, 422 `errors.category_ids` 「없는 카테고리입니다」다. 상품 칸도 그대로 남는다. **지우기는 물리 삭제다.** 아직 상품을 가리키는 주문이 없다. 옵션·조합·카테고리 연결·사진 행은 CASCADE 로 간다. 사진 파일은 커밋 뒤 지운다. 3-C 가 `order_items` → `products`·`product_variants` 를 RESTRICT 로 걸면 주문된 상품의 지우기가 DB 에서 막힌다. 그 409 갈래는 그 위반을 Red 로 만들 수 있는 3-C 가 더한다(R-15) | 원문 19 A-502 입력 표(이름 200자, 설명 20,000자, 「보낸 집합이 저장되는 집합 — 한 트랜잭션」, 「존재하지 않는 카테고리 … 상품의 다른 필드도 저장되지 않는다」, 「주문된 상품의 삭제 409 — 물리 삭제 경로가 아예 없다」, 확인). 원문 30 3-1 FK 표: `product_*` → `products` CASCADE, `product_categories.category_id` RESTRICT, `order_items.*` RESTRICT(77~88행, 확인). 원문 상품 화면은 설명을 `nl2br` 로 그린다 — 평문이다(`product.html:18`, 확인). `SiteName.error` 는 `\n` 을 제어 문자로 막아 설명에 쓸 수 없다(`SiteName.java:15-16`, 확인). 댓글 본문 규칙 `[\p{Cc}&&[^\t\n\r]]|\p{Cs}`(`CommentsController.java:59`, 확인). 원문 `UpdateProduct` 는 슬러그를 고친다(`queries/product_admin.sql` 7~10행, 확인) |
| **A2-6** | **상품 사진.** 처리는 1-C3 의 처리 자리 `PhotoStore` 를 **그대로 함께 쓴다.** 자리 하나·재인코딩 jpg·png·EXIF 제거·긴 변 1920·480 썸네일·10 MiB·4천만 화소·본문 읽기 시한이 모두 같다. 표는 `product_images` 로 따로 둔다. 폴더도 `products/YYYY/MM` 으로 따로 둔다. 지금 `PhotoStore.store` 는 `media` 행을 넣고 `/api/media/{id}` 를 돌려준다. 그 주소는 세션을 보지 않고 아무 uuid 나 내준다. 그래서 그대로 쓰면 숨긴 상품 사진이 공개된다. 이렇게 나눈다. ① `public Stored store(String type, InputStream body, String root, Consumer<Stored> insert)` 가 자리·본문 읽기·`Photo.process`·원자 이동까지 하고, 행 넣기는 부르는 쪽의 콜백 `insert` 에 맡긴다. `Stored(UUID id, String storedPath, String mime, int width, int height, long bytes)` 는 새 레코드다. 콜백이 던지면 파일 둘을 지우고 그 예외를 그대로 던진다(지금의 「고아 파일이 고아 행보다 낫다」 갈래 그대로). ② 기존 `MediaCreated store(String type, InputStream body, UUID uploaderId)` 는 시그니처·반환형이 그대로이고, `root = "media"` 와 `media` INSERT 콜백으로 같은 동작을 한다. 자리 칸 이름 `slot` 도 그대로다(`MediaApiTest:352-353`·`BoardMediaApiTest:186-188` 이 이름으로 읽는다). ③ 서빙 함수 `serve` 를 `MediaController` 에서 `PhotoStore` 로 옮겨 둘이 쓴다. 「폴더 밖이면 404」 판정은 정규화한 업로드 폴더로 본다. 지금은 `MediaController` 만 `normalize()` 하고(`MediaController.java:47`) `PhotoStore` 는 하지 않는다(`PhotoStore.java:85`). 그래서 `PhotoStore` 생성자가 한 번 정규화한다 — 저장 쪽 경로는 같은 폴더를 가리킨다. ④ 파일 지우기 `remove(paths)` 를 더한다(본 파일과 `-thumb`, 실패는 WARN 한 줄). **A-310·P-214 의 기존 시험이 무수정 통과하는 것이 나누기가 동작을 바꾸지 않았다는 증거다.** 상품당 **10장**이다. 판정은 둘이다. 본문을 읽기 전에 한 질의로 존재 404·개수 409 를 먼저 본다. 넣기 콜백 안에서는 상품 행 잠금 아래에서 다시 센다(GAP-41). 콜백은 자리를 쥔 채 돌므로 상품 사진의 세기·넣기는 이미 자리 하나로 줄을 선다(`PhotoStore.java:111-113`·`:179-191`). 상품 행 잠금의 몫은 둘이다: 상품 지우기와의 차례(2.5), 그리고 자리가 넓어져도 개수가 맞는 것. 순서는 올린 순서(`created_at, id`)이고 **첫 장이 대표**다. 순서 바꾸기는 없다. 원본 이름은 받지 않는다(본문이 파일 바이트 그대로다). 서빙은 셋이다. 공개 `GET /api/shop/images/{id}` 와 `…/thumb` 은 **부모 상품이 공개일 때만** 200 이고, 숨김·없음·UUID 아님은 같은 404 다. 본 사진과 썸네일의 **두 질의 모두** `AND p.is_visible` 을 갖는다(V2 가 둘을 따로 본다). 관리 `GET /api/admin/shop/images/{id}/thumb` 은 숨긴 상품의 미리보기다(`product.view`, V12). 헤더는 `/api/media` 와 같다 — inline, CORP same-origin, `no-store`(Q22). 3-B 의 공개 목록·상세는 상품 사진을 매번 다시 받게 되어 대역폭 영향이 있다. 3-A2 는 Q22 를 그대로 따르고, **3-B 스펙 전에 사용자에게 다시 묻는다**(R-22, 최종 보고 항목) | CQ11 (가), 원문 30 `product_images`(「서빙 규칙이 부모에 달려 있어 별도 표」, 「mime_type 을 값 집합으로」, 확인), 원문 12 P-306(「상품의 노출 여부를 여기서 다시 본다 — 숨긴 상품의 이미지는 404」, 확인), 원문 13 A-502(10장·올린 순서·첫 장 대표·순서 바꾸기 없음, 확인). 확인한 코드: `PhotoStore.java:77-78`(공정한 자리 하나), `:99-192`(차례), `:160-163`(`media` INSERT), `:177`(`/api/media/` 주소), `MediaController.java:26-29`(세션·권한을 읽지 않음), `:82-97`(서빙). 개수 잠금의 꼴은 첨부의 「글 행 잠금 안의 count」다(`AttachmentsController.java:94`·`:244-252`, 확인). 첨부의 파일 지우기 `AttachmentFiles` 는 `board` 의 package-private 라 커머스가 쓸 수 없다(`AttachmentFiles.java:26`, 확인). 캐시: 원문 P-306 의 `private, max-age=86400` 대신 Q22 「공개 API 캐시 없음」(개요 4.1)을 따른다. 원문은 P-306 이 `product.manage` 로그인 사용자에게 숨긴 사진을 내준다. 이 스펙은 관리 경로를 따로 둔다 — 공개 경로가 세션을 읽지 않게(R-13) |
| **A2-7** | **요청 크기 예외는 코어 `RequestSizeLimit` 에 정확 일치 패턴 하나로 둔다.** `PRODUCT_IMAGES = "/api/admin/shop/products/<소문자 uuid>/images"` 다. POST 이고 원본 `getRequestURI()` 가 전체 일치할 때만 10 MiB(`MEDIA_MAX`)다. 끝 `/`·대문자 UUID·인코딩 변형은 1 MiB 다(fail-closed). 경로 글자가 코어에 있지만 import 가 아니므로 A1-4 ② 「코어 → 커머스 import 는 `Launcher` 하나」는 그대로다. cms 에서는 그 경로에 처리기가 없다. 필터를 10 MiB 로 지나도 MVC 가 본문을 읽지 않고 404 를 낸다 | 개요 2.0 제약 9 「요청 크기 필터가 권한 검사보다 앞이다 — 상품 이미지는 큰 쪽 예외」. 필터는 서블릿 맨 앞이고, 예외는 경로 정확 일치뿐이다(`RequestSizeLimit.java:24-35`·`:44-50`·`:101-110`, 확인). 첨부 패턴과 같은 꼴이다(`BOARD_ATTACHMENTS`). multipart 해석기가 꺼져 있어 한 요청에 사진 한 장이다(`application.properties:17`, 확인) |
| **A2-8** | **잠금 순서.** 상품 범위의 쓰기 트랜잭션은 **첫 잠금으로 그 상품 행**을 잡는다. 옵션 저장·조합 저장·상품 고치기·사진 넣기 콜백은 `SELECT … FROM products WHERE id = ? FOR NO KEY UPDATE` 를 쓰고, 지우기는 `FOR UPDATE` 를 쓴다. 조합을 잡는 경로는 그다음 `… WHERE product_id = ? AND id = ANY(?) ORDER BY id FOR NO KEY UPDATE` 한 문장으로 id 오름차순으로 잡는다. 그래서 순서는 `orders → products(한 행) → product_variants(id 순) → order_items → payments` 다 — 원문 순서의 `orders` 와 `product_variants` 사이에 `products` 가 든다. 같은 상품의 관리 쓰기는 상품 행에서 줄을 선다. 그래서 옵션 저장과 조합 저장이 조합 행을 엇갈려 잡지 않는다. 사진 넣기와 지우기도 겹치지 않는다(2.5) | 원문 30 「잠금 순서」(1475~1487행, 「재고 잠금은 `FOR NO KEY UPDATE` — 갱신이 키를 바꾸지 않으므로 그 조합을 담는 INSERT 의 FK 검사를 막을 이유가 없다」, 확인). 상품 행도 같은 이유로 `NO KEY` 다 — 3-C 의 `order_items` INSERT 가 `products` 에 거는 FK 검사(KEY SHARE)를 막지 않는다. 원문 `EditVariants` 는 조합을 id 순으로 잡는다(「순서를 요청자가 정하면 역순 요청 두 건이 교착한다」, 확인). 원문 `SetOptions` 는 상품 행을 잠그지 않는다. 동시 옵션 저장 둘이 `product_options` 를 지우고 넣으면 23505 로 깨질 수 있다(추정) — 상품 행 잠금이 그 길을 닫는다 |
| **A2-9** | **작업 로그 — 가격·재고 칸을 싣는 요청은 같은 트랜잭션에서 남긴다.** 대상은 셋이다: 상품 만들기·상품 고치기(둘 다 `base_price`)와 조합 저장(`price_delta`·`stock_delta`). `OperationLog` 에 `recordInTx(actor, action, targetId, summary, ip)` 를 더한다. 이 함수는 예외를 삼키지 않는다. `DataAccessException` 을 받으면 동작 이름과 SQLState 만 담은 ERROR 한 줄을 남기고, 원인 없는 `IllegalStateException("작업 로그를 남기지 못해 저장을 되돌립니다")` 를 던진다 — 트랜잭션이 되돌아가고 500 이다. 원인을 떼는 이유가 있다. CHECK 위반 메시지 「Failing row contains (…)」 에는 `actor_email` 이 든다. `ApiErrors` 는 500 예외를 스택째 로그에 쓴다. 나머지(지우기·옵션 저장·사진 넣기·지우기)는 지금처럼 커밋 뒤 `record` 로 남긴다. **요약에는 가격·재고 숫자를 싣는다.** 설명 글·SKU·바코드 값은 싣지 않고 칸 이름만 싣는다(R-10). 조합 저장은 **바뀐 조합마다 한 행**이다 — 500행을 한 요약에 담으면 `summary` CHECK(2,000자)를 넘어 저장 전체가 되돌아간다. 바뀐 것이 없는 저장은 행을 남기지 않는다. 형식은 6절 | CQ13 (가). 지금의 `record` 는 「본 작업이 끝난 뒤 문장 하나로 남기고, 실패해도 요청을 실패시키지 않는다」이고, 예외를 삼킨다(`OperationLog.java:12-16`·`:93-101`, 확인). 그 `ponytail:` 이 「돈 작업(Phase 3) 전에 같은 트랜잭션 기록으로 올릴지 다시 본다」다 — 이 단계가 그 답을 적용한다(주석을 고친다). 확인한 것: `summary` CHECK(`V3__admin_shell.sql:18`), 500 로그(`ApiErrors.java:116`). 원문 15 7절 「상품 가격 변경 — 『그때 얼마였나』의 근거」·「재고 수기 변경 — 재고 차감이 곧 주문 예약」(확인). 숫자를 남기는 것이 기록의 목적이다. 3-A1 R-10 도 공개·감사용 값(`site.type=<새 값>`)은 싣고 개인정보는 싣지 않았다 |
| **A2-10** | **권한.** `product.view`(목록·상세·관리 썸네일)를 V21 에서 심는다. 시드는 operator 전역이다. `Permission.PRODUCT_VIEW("product.view", false, false, true)` 는 enum 끝에 더한다(쇼핑몰 전용). 쓰기 일곱은 모두 `product.manage` **하나**다. 가격·재고·사진에 따로 키를 두지 않는다. **재인증하지 않는다**(NOT_TARGETS). enum·V21 시드·그 키를 쓰는 처리기는 **같은 Task** 에 넣는다 — 갈라 넣으면 `checkDb`·shop 기동 WARN 이 깨진다(`GuardCheck.java:86-90`). 그래서 A-1 이 V21·enum 과 함께 읽기 처리기 둘(목록·상세, `PRODUCT_VIEW`)을 넣는다(9절) | 원문 15 2.2: `product.view` 는 A-501·A-513·A-517, `product.manage` 는 A-502·A-503·A-509·A-514·A-515(126~127행, 확인). 2.5 operator ●(262~263행, 확인). 원문 19 A-502 「편집·생성·삭제 — 단일 `product.manage`」(확인). 원문 15 5.3-1 「재인증하지 않는 것 — 그 밖의 저장·삭제(…상품·카테고리…) 일상 편집」(확인). 원문은 A-502 의 GET 도 `product.manage` 다. 이 스펙은 읽기를 `product.view` 로 둔다(R-11). 3-A1 I-2 의 교훈 — `checkDb` 는 코드에만 있는 키로 기동을 멈춘다 |
| **A2-11** | **관리자 목록(A-501).** `GET /api/admin/shop/products?page&q&visible` 이다. 쪽은 50행이다. `LIMIT 51` 로 `has_next` 를 안다. 정렬은 `created_at DESC, id` 다 — 저장해도 쪽이 흔들리지 않는다. `q` 는 이름·주소의 부분 일치다(`ILIKE`, `\ % _` 이스케이프, 200자, NUL 422). 사용자 목록과 같은 꼴이다. `visible` 은 `true`·`false`·없음이다. 카테고리 필터는 없다(R-14). 행은 **SQL 한 문장**으로 얻는다. 칸은 id·이름·주소·기본가·공개, 대표 사진 id(첫 장, 없으면 null), 판매 중 조합 수, 판매 중 조합의 재고 합(`bigint`)이다. 쪽 크기 50 은 그대로다. 화면은 행마다 대표 썸네일을 관리 썸네일 경로로 받아 한 쪽이 최대 51요청이다. 그래서 그 GET 한 경로만 관리자 IP 한도 셈에서 뺀다(A2-14). 공개 검색은 3-B 다. 다만 `search_vector`(V14 와 같은 이름·식) 생성 열과 GIN 은 V21 에서 표와 함께 만든다 | 원문 13 A-501(행 링크·쪽 링크, 확인), 원문 86 7.3(목록 N+1 없음, 확인), 개요 1.3 「생성 열은 표를 만들 때 함께(Phase 2 BQ28 의 교훈)」. 쪽·이스케이프 꼴(`PagesController.java:51-55`·`UsersController.java:188`, 확인). 생성 열의 식(`V14__posts.sql:15-16`·`:26`, 확인). 원문 쪽 크기는 20 이다. 이 저장소의 관리 목록은 50 이다(R-14) |
| **A2-12** | **상세(A-502·A-503 한 응답).** `GET /api/admin/shop/products/{id}` 하나가 편집 화면 전부를 낸다: 상품 칸, `category_ids`, `categories`, `options`, `variants`, `images`. 질의 수는 **여섯으로 고정**이다(상품·카테고리 연결·옵션·조합·사진·카테고리 전체). `categories` 는 체크박스를 그릴 전체 카테고리다. 칸과 차례는 A-509 목록과 같다 — 같은 레코드 `CategoryItem` 이고 `ORDER BY sort_order, created_at, id` 다(화면의 `tree` 가 서버 차례에 기댄다). 카테고리 GET 은 `product.manage` 라(`CategoriesController.java:135-136`) `product.view` 만 가진 역할의 편집 화면은 그것을 부를 수 없다. 그 GET 의 권한은 내리지 않는다. 새 상품 화면(`product.manage` 전용)은 기존 카테고리 GET 을 쓴다. 조합은 `in_options` 를 함께 낸다 — 지금 그룹의 곱에 드는지이고 `Options` 가 계산한다. 「옵션에서 빠진 조합」은 판매를 다시 열 수 없다. `in_options = false` 조합을 `hidden: false` 로 저장하면 422 다(R-5). 재고·SKU 는 고칠 수 있다 | 원문 13 A-502 상세에서 A-503 으로 간다. 화면 하나가 편집 전부를 그리면 왕복이 하나다. 원문 `SetOptions` 주석 「화면은 정의가 아니라 조합에서 선택지를 만든다」(확인). 곱 밖 조합을 다시 팔면 공개 상품 화면(3-B)에 옵션 정의에 없는 선택지가 생긴다 |
| **A2-13** | **관리자 화면.** 3-A1 의 `shop` chunk 표(`features/admin/shop/index.tsx` 의 `SCREENS`)에 화면 셋을 더한다: 목록·새 상품·상품 편집. `ADMIN_SCREENS` 에 세 행(`shop: true`)을 더한다. 편집 화면은 칸 넷(기본 정보·사진·옵션·조합)을 각각 다른 폼으로 둔다. 묶음 예산: `shop` chunk 35 kB 이하, `index`·`AdminGate` 에 커머스 표지 0, `AdminGate` 증가 +1 kB 이하. 넘으면 멈추고 보고한다(5.5) | CQ12 (가), 3-A1 A1-14(「화면이 늘면 그 모듈의 표에 더한다」). 확인: `AdminLayout.tsx:29`(lazy 하나), `:36-40`(`path`·`perm` 리터럴·`shop` 칸), `:57`(카테고리 행), `shop/index.tsx:4-9`(표). 예산 셈은 5.5 |
| **A2-14** | **관리 썸네일 GET 하나만 관리자 IP 한도에서 뺀다**(R-20). `AdminRateLimitFilter.shouldNotFilter` 가 「메서드가 GET 이고 원본 `getRequestURI()` 가 `/api/admin/shop/images/<소문자 uuid>/thumb` 에 전체 일치」일 때 세지 않는다. `RequestSizeLimit` 의 예외와 같은 꼴이다 — 끝 `/`·대문자 UUID·`;x`·퍼센트 인코딩·뒤에 붙은 조각·GET 밖의 메서드는 일치하지 않아 **센다**(fail-closed). 같은 접두의 형제 경로(`GET …/images/<uuid>`, `POST …/thumb`)도 센다(V13). 인증과 `@AdminPermission(PRODUCT_VIEW)` 은 그대로다(V12). 셈만 빠지고, 그 요청은 다른 관리 요청의 셈을 쓰지 않는다 | 목록 한 쪽 = 목록 GET 1 + 썸네일 ≤ 50 이다. 관리자 경로 한도는 IP 당 분당 60 이고(`RateLimitProperties.java:9`, 확인), 필터는 `/api/admin` 과 `/api/admin/**` 를 모두 센다(`AdminRateLimitFilter.java:34-49`, 확인). 썸네일은 `no-store` 라 브라우저가 매번 다시 받는다. 그래서 목록을 두 번 열면 그 IP 의 관리 화면 전체가 1분 동안 429 다. 기존 매처는 디코딩한 경로 조각으로 센다(`:33-35`) — 예외는 그 반대쪽, 즉 날 URI 정확 일치여야 변형이 예외를 얻지 못한다. 대안(목록에서 썸네일 빼기, 쪽 20 + 캐시)은 화면 기능이나 Q22 를 바꾼다. 원문 D15 4.3-2 와 다르다(11절) |

---

## 2. 동작 — 판정 순서와 잠금

모든 쓰기는 다음 차례로 판정한다. ① 칸 검사 422 — 잠금 전이다. ② 트랜잭션 첫 문장이 상품 행 잠금이다(없으면 404). ③ 잠금 아래 판정 ④ 쓰기 ⑤ 같은 트랜잭션 기록(A2-9 대상만) ⑥ 커밋 ⑦ 커밋 뒤 기록과 파일 지우기. 3-A1 의 카테고리와 같은 꼴이다(`CategoriesController.java:111-114`·`:166-173`, 확인). 처리기는 `TransactionTemplate` 을 쓰고 `@Transactional` 을 달지 않는다.

### 2.1 상품 만들기·고치기

1. 칸 검사: 이름·주소·설명·`base_price`(필수·`Money.priceError(v, 0, MAX)`)·`category_ids`(필수 UUID 배열, 빈 배열이 미분류, 중복은 하나로 친다). 고치기는 `is_visible`(빠지면 `false` — 숨김 쪽으로 닫힌다)도 받는다.
2. 만들기: `INSERT products … RETURNING id`. 같은 트랜잭션에서 `{}` 조합 하나와 카테고리 연결을 넣고, `recordInTx(product.create)`.
3. 고치기: `SELECT name, slug, description, base_price, is_visible FROM products WHERE id = ? FOR NO KEY UPDATE`(없으면 404). **그 잠금 뒤에** 판매 중 조합의 `min(price_delta)`·`max(price_delta)` 를 읽어 단가 불변식을 본다(조합 저장도 같은 행을 먼저 잡으므로 둘은 줄을 선다 — A2-1). 어기면 422 `errors.base_price` 「판매 중인 조합의 가격(기본가 + 차액)이 0원 아래이거나 상한을 넘습니다」다. 그다음 `UPDATE products …`, `DELETE FROM product_categories WHERE product_id = ? AND category_id <> ALL(?)`, `INSERT INTO product_categories (product_id, category_id) SELECT ?, unnest(?::uuid[]) ON CONFLICT DO NOTHING` 차례다(A2-5). 바뀐 칸이 있으면 `recordInTx(product.update)` 를 부른다.
4. 23505 `products_slug_key` → 409. 23503 `product_categories_category_fkey` → 422 `errors.category_ids`. 다른 무결성 오류는 500 그대로다.

### 2.2 옵션 저장(A-503 앞 절반)

1. 칸 검사(`Options.normalize`): 그룹 0~3개, 이름 `SiteName.error(raw, 50)`, 값은 앞뒤 공백을 떼고 1~50자(같은 규칙)·1~50개, 이름·값은 NFC 로 맞춘 뒤 그룹 안 값 중복·그룹 이름 중복 422, 곱 > 500 이면 422. 오류 키는 `options` 하나다(첫 문제 문구).
2. 잠금: 상품 행 `FOR NO KEY UPDATE`.
3. 새 목록이 비었는데 기존 그룹이 있으면 422 「옵션 그룹이 있는 상품은 옵션을 비울 수 없습니다」.
4. `DELETE FROM product_options WHERE product_id = ?` 뒤에 새 그룹을 넣는다(`sort_order` = 목록 순).
5. 조합 전체를 `ORDER BY id FOR NO KEY UPDATE` 로 잡는다. 곱에 없는 판매 중 조합을 `is_visible = false` 로 바꾼다.
6. 곱 전체를 JSON 배열 하나로 넘긴다. `INSERT … SELECT … FROM jsonb_array_elements(?::jsonb) ON CONFLICT (product_id, option_values) DO NOTHING` 한 문장이다.
7. `SELECT count(*) FROM product_variants WHERE product_id = ?` 가 2,000 을 넘으면 422 `errors.options` 「조합이 상품마다 2,000개를 넘습니다. 옵션을 줄이거나 새 상품으로 만드세요」를 던진다. 트랜잭션이 그룹·판매 중지·새 조합을 모두 되돌린다(A2-2, R-21).
8. 커밋 뒤 `record(product.options)` 를 남긴다. 판정·쓰기에 가격·재고 입력이 없어 같은 트랜잭션 대상이 아니다.

### 2.3 조합 저장(A-503 뒤 절반)

1. 칸 검사: 행 1~500개, 조합 id 중복 422. 행마다 다음을 본다.
   - `price_delta` 필수, `±MAX`.
   - `stock_delta` 는 `BigDecimal` → `intValueExact()` 다. `1.5`·`1e400` 은 422 이고, `null`·빠짐은 0 이다.
   - `stock` 칸이 실리면 값이 `null` 이어도 422 다(A2-3).
   - SKU·바코드는 A2-4 규칙이다.
   - `hidden` 은 **필수** 불리언이다. 빠지면 422 「필수입니다」다. 원문은 빠지면 판매 중으로 읽는다(옛 폼이 조합을 몰래 내리지 않게). 이 API 는 `price_delta` 도 필수라 늘 행 전체를 보낸다. 빠진 `hidden` 은 고장 난 클라이언트뿐이고, 그것을 판매 중으로 읽으면 판매 중지한 조합이 조용히 다시 열린다(R-19).
   - 오류 키는 `variants.<id>.<칸>` 이다.
2. 상품 행을 `FOR NO KEY UPDATE` 로 잡고 `base_price` 를 읽는다. 옵션을 읽어 곱을 만든다.
3. `SELECT id, option_values, sku, barcode, price_delta, stock, is_visible FROM product_variants WHERE product_id = ? AND id = ANY(?) ORDER BY id FOR NO KEY UPDATE` 다. 받은 행 수가 보낸 id 수보다 적으면 404 다 — 다른 상품의 조합 id 도 여기서 걸린다(소유는 SQL 술어).
4. 행마다(id 순) 다음을 판정한다.
   - 판매 중으로 남을 행은 곱 안이어야 한다(422, R-5).
   - 판매 중으로 남을 행은 `Money.unitPriceError(base, delta)` 를 지나야 한다(422).
   - `0 ≤ stock + stock_delta ≤ Integer.MAX_VALUE` 여야 한다. 아래로 넘으면 422 「재고가 부족합니다. 현재 재고: N」, 위로 넘으면 422 「재고가 너무 큽니다」.
5. 행마다(id 순) `UPDATE product_variants SET stock = stock + ?, price_delta = ?, sku = ?, barcode = ?, is_visible = ?, updated_at = now() WHERE id = ? AND product_id = ?` 를 낸다. 23505(SKU·바코드)는 그 행 칸의 409 이고(맞바꾸기도 여기서 409 — A2-4), 23514 `product_variants_stock_check` 는 422 다. 바뀐 것이 있는 행이면 `recordInTx(product.variant_update)` 를 부른다.
6. 커밋. 응답은 204 다.

### 2.4 사진 올리기·지우기·서빙

| 순서 | 올리기 `POST /api/admin/shop/products/{id}/images` | 실패하면 |
|---|---|---|
| 0 | 요청 크기 필터(정확 일치일 때만 10 MiB, A2-7) | 413 |
| 1 | `@AdminPermission(PRODUCT_MANAGE)`, CSRF | 401·403 |
| 2 | `{id}` 가 UUID | 404 |
| 3 | `SELECT count(i.id) FROM products p LEFT JOIN product_images i ON i.product_id = p.id WHERE p.id = ? GROUP BY p.id` | 행 없음 404, 10 이상 409 「사진은 상품마다 10장까지입니다」 — 본문을 읽기 전 |
| 4 | `PhotoStore.store(type, body, "products", insert)` 의 차례(415 → 디스크 503 → 자리 503 → 413·408 → 422) | 그 코드 그대로 |
| 5 | `insert` 콜백 = 트랜잭션: 상품 행 `FOR NO KEY UPDATE` → `count(*)` → `INSERT product_images` | 상품이 그사이 지워졌으면 404, 10 이상이면 409. 어느 쪽이든 파일 둘은 `PhotoStore` 가 지운다 |
| 6 | 201 `{id}`(`CategoriesController.Created` — 같은 패키지), 커밋 뒤 `record(product.image_add)` | — |

- 지우기 `POST /api/admin/shop/images/{id}/delete` 는 `DELETE FROM product_images i USING products p WHERE i.id = ? AND p.id = i.product_id RETURNING i.stored_path, p.id, p.slug` 한 문장이다(자동 커밋). 0행이면 404 다. 그 뒤 `PhotoStore.remove` 를 부르고 `record(product.image_delete)` 를 남긴다. 상품 행을 잠그지 않는다 — 개수를 줄이는 쪽은 상한과 다투지 않는다.
- 공개 서빙: `SELECT i.stored_path, i.mime_type FROM product_images i JOIN products p ON p.id = i.product_id WHERE i.id = ? AND p.is_visible` 다. 본 사진과 썸네일이 이 질의를 따로 낸다 — 둘 다 `AND p.is_visible` 을 갖는다(V2). 썸네일 파일은 `stored_path + "-thumb"` 이고 형식은 본 사진과 같다(`PhotoStore` 가 늘 같은 형식으로 쓴다 — `PhotoStore.java:155-159`, 확인). 그래서 `thumb_mime` 칸이 없다.
- 관리 썸네일: 같은 질의에서 `AND p.is_visible` 만 없다. 관리자 IP 한도에서 빠진다(A2-14).

### 2.5 상품 지우기와 사진 넣기가 겹칠 때

지우기 트랜잭션의 차례는 `SELECT slug FROM products WHERE id = ? FOR UPDATE` → `SELECT stored_path FROM product_images WHERE product_id = ?` → `DELETE FROM products WHERE id = ?` → 커밋 → `PhotoStore.remove(paths)` → `record(product.delete)` 다. 넣기 콜백은 상품 행을 `FOR NO KEY UPDATE` 로 잡으므로 지우기의 `FOR UPDATE` 뒤에 줄을 선다. 지우기가 커밋되면 콜백의 잠금 질의는 0행이다. 그러면 404 이고 파일도 지워진다. 경로를 먼저 읽고 그다음 지우므로 고아 행·고아 파일이 생기지 않는다. 원문 `DeleteProduct` 주석이 같은 이유를 적는다 — 「행이 사라진 뒤에는 어느 파일이 그 상품의 것이었는지 알 방법이 없다」(`image.go`, 확인).

---

## 3. API

모든 관리 경로는 `/api/admin/shop/**`, 공개 경로는 `/api/shop/**` 다(A1-3 — `commerce.catalog` 패키지). JSON 칸 이름은 snake_case 다. 응답 코드 집합은 기존 꼴대로 OpenAPI 애너테이션에 적는다.

| 메서드·경로 | 표시 | 요청 | 응답 | 오류 |
|---|---|---|---|---|
| `GET /api/admin/shop/products` | `@AdminPermission(PRODUCT_VIEW)` | `page`(1~), `q`, `visible` | 200 `{items:[{id, name, slug, base_price, is_visible, image_id, variant_count, stock_total}], page, page_size, has_next}` | 400·401·403·422(`page`·`q`)·429 |
| `GET /api/admin/shop/products/{id}` | `PRODUCT_VIEW` | — | 200 `{id, name, slug, description, base_price, is_visible, category_ids, categories:[CategoryItem], options:[{name, values}], variants:[{id, option_values, sku, barcode, price_delta, stock, is_visible, in_options}], images:[{id, width, height}]}` | 401·403·404·429 |
| `POST /api/admin/shop/products` | `PRODUCT_MANAGE` | `{name, slug, description?, base_price, category_ids}` — `is_visible` 없음 | 201 `{id}` | 400·409(주소)·422 |
| `POST /api/admin/shop/products/{id}` | `PRODUCT_MANAGE` | `{name, slug, description?, base_price, is_visible, category_ids}` | 204 | 400·404·409·422 |
| `POST /api/admin/shop/products/{id}/delete` | `PRODUCT_MANAGE` | — | 204 | 404 |
| `POST /api/admin/shop/products/{id}/options` | `PRODUCT_MANAGE` | `{options:[{name, values:[…]}]}` | 204 | 400·404·422 |
| `POST /api/admin/shop/products/{id}/variants` | `PRODUCT_MANAGE` | `{variants:[{id, sku?, barcode?, price_delta, stock_delta?, hidden}]}` — `stock` 이 실리면 422 | 204 | 400·404·409(SKU·바코드)·422 |
| `POST /api/admin/shop/products/{id}/images` | `PRODUCT_MANAGE` | 본문 = 사진 바이트, `Content-Type` `image/jpeg`·`image/png` | 201 `{id}` | 401·403·404·408·409(10장)·413·415·422·429·503 |
| `POST /api/admin/shop/images/{id}/delete` | `PRODUCT_MANAGE` | — | 204 | 404 |
| `GET /api/admin/shop/images/{id}/thumb` | `PRODUCT_VIEW` | — | 200 썸네일(숨긴 상품 포함). 관리자 IP 한도에서 빠진다(A2-14) | 401·403·404 |
| `GET /api/shop/images/{id}` | `@PublicApi` | — | 200 사진(공개 상품만) | 404(없음·숨김·UUID 아님 — 같은 몸) |
| `GET /api/shop/images/{id}/thumb` | `@PublicApi` | — | 200 썸네일(공개 상품만) | 404 |

- 요청 레코드는 받을 칸만 갖는다. `id`·시각·`stock`(숨긴 거절 칸)·`option_values`·`variant` 생성 칸은 없다(D86 2.5). 금액 칸은 `@Schema(implementation = Integer.class) BigDecimal` 이다(카테고리 순서 칸 꼴).
- 사진 올리기는 `consumes` 를 쓰지 않는다 — 쓰면 415 가 권한 앞이 된다(`MediaUploadController` 의 주석과 같다).
- 공개 사진 둘은 이 저장소의 첫 공개 `/api/shop/**` 처리기다. 세션·권한을 읽지 않는다(`MediaController` 와 같다).

---

## 4. 데이터 — `V21__products.sql`

```sql
-- Phase 3-A2: 상품·옵션·조합·카테고리 연결·상품 사진(원문 30 「Phase 3 — 커머스」). 금액은 integer 정수 원(CQ6),
-- 상한 2,000,000,000 은 원문 MaxAmount 다. 단가(base_price + price_delta)는 표 둘에 걸쳐 CHECK 로 막지 못한다 — 앱 불변식(A2-1).
-- 주문이 상품·조합을 가리키는 RESTRICT FK 는 order_items 를 만드는 3-C 가 건다.
CREATE TABLE products (
    id            uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    slug          text        NOT NULL CONSTRAINT products_slug_key UNIQUE
                              CHECK (length(slug) <= 100 AND slug ~ '^[a-z0-9][a-z0-9-]*$'),
    name          text        NOT NULL CHECK (length(name) BETWEEN 1 AND 200),
    description   text        NOT NULL DEFAULT '' CHECK (length(description) <= 20000),
    base_price    integer     NOT NULL CHECK (base_price BETWEEN 0 AND 2000000000),
    -- fail-closed: 옵션·재고를 넣기 전에 팔리지 않게(원문 30)
    is_visible    boolean     NOT NULL DEFAULT false,
    -- 3-B 가 쓴다. 생성 열은 표를 만들 때 함께(BQ28 — 나중에 더하면 표를 다시 쓴다). V14 와 같은 식
    search_vector tsvector    GENERATED ALWAYS AS (to_tsvector('simple'::regconfig, name || ' ' || description)) STORED,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX products_search_idx ON products USING GIN (search_vector);

CREATE TABLE product_options (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    product_id uuid        NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    name       text        NOT NULL CHECK (length(name) BETWEEN 1 AND 50),
    values     jsonb       NOT NULL,
    sort_order integer     NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT product_options_name_key UNIQUE (product_id, name),
    -- 배열이 아니면 jsonb_array_length 가 CHECK 위반이 아니라 오류를 내므로 CASE 로 먼저 가른다
    CONSTRAINT product_options_values_shape CHECK (
        CASE WHEN jsonb_typeof(values) = 'array' THEN jsonb_array_length(values) BETWEEN 1 AND 50 ELSE false END)
);

CREATE TABLE product_variants (
    id            uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    product_id    uuid        NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    -- 키는 그룹명 문자열(원문 30). FK 가 아니다. {} 는 옵션 없는 상품의 조합
    option_values jsonb       NOT NULL CONSTRAINT product_variants_option_values_shape
                              CHECK (jsonb_typeof(option_values) = 'object' AND octet_length(option_values::text) <= 4096),
    sku           text        CONSTRAINT product_variants_sku_key UNIQUE CHECK (length(sku) BETWEEN 1 AND 64),
    barcode       text        CONSTRAINT product_variants_barcode_key UNIQUE CHECK (length(barcode) BETWEEN 1 AND 64),
    price_delta   integer     NOT NULL DEFAULT 0 CHECK (price_delta BETWEEN -2000000000 AND 2000000000),
    -- 백오더 없음(원문 50). 재고는 증감 문장으로만 바꾼다(A2-3)
    stock         integer     NOT NULL DEFAULT 0 CONSTRAINT product_variants_stock_check CHECK (stock >= 0),
    is_visible    boolean     NOT NULL DEFAULT true,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT product_variants_option_values_key UNIQUE (product_id, option_values)
);

CREATE TABLE product_categories (
    product_id  uuid        NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    category_id uuid        NOT NULL CONSTRAINT product_categories_category_fkey REFERENCES categories(id) ON DELETE RESTRICT,
    created_at  timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (product_id, category_id)
);
CREATE INDEX product_categories_category_idx ON product_categories (category_id);

-- 상품 사진(CQ11). 1-C3 처리를 지난 jpg·png 만. 썸네일은 stored_path 옆 -thumb, 형식은 본 사진과 같다.
-- 폴더는 media/ 와 다른 products/ 다 — /api/media 는 media 표로만 찾으므로 여기 사진을 내주지 않는다.
-- 상품당 10장은 상품 행 잠금 아래의 count 다(첨부와 같은 꼴, 원문 GAP-41).
CREATE TABLE product_images (
    id          uuid        PRIMARY KEY,
    product_id  uuid        NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    stored_path text        NOT NULL UNIQUE CHECK (stored_path ~ '^products/[0-9]{4}/[0-9]{2}/[0-9a-f-]{36}$'),
    mime_type   text        NOT NULL CHECK (mime_type IN ('image/jpeg', 'image/png')),
    width       integer     NOT NULL CHECK (width > 0),
    height      integer     NOT NULL CHECK (height > 0),
    byte_size   bigint      NOT NULL CHECK (byte_size > 0),
    created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX product_images_product_idx ON product_images (product_id, created_at, id);

-- 원문 D15 2.5: operator 전역 ●. 쓰기 키 product.manage 는 V20 이 심었다(CQ15).
INSERT INTO permissions (key, description) VALUES ('product.view', '상품 목록과 상품을 본다');
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p WHERE r.key = 'operator' AND p.key = 'product.view';
```

- 슬러그 CHECK 는 V20·V5 와 같은 마지막 둑이다(`V20__categories.sql:7`, 확인).
- `products` 의 목록 인덱스는 두지 않는다. 페이지 목록과 같은 처분이다(`V5__pages.sql` 의 `ponytail:`, 확인) — 관리자 전용 목록이다. 3-B 의 공개 목록이 `(is_visible, created_at DESC)` 를 정한다.
- 조합의 `product_id` 조회는 `UNIQUE (product_id, option_values)` 의 앞 칸이 받는다(추정). 사진은 `product_images_product_idx` 가 받는다. 카테고리 RESTRICT 검사는 `product_categories_category_idx` 가 받는다.
- `sku`·`barcode` 의 보통 UNIQUE 는 NULL 을 여럿 받는다(추정 — P3A2-1). 원문의 부분 인덱스와 뜻이 같다.
- `jsonb` UNIQUE 는 키 순서와 무관하게 같은 객체를 같다고 본다(추정 — P3A2-1 이 키 순서를 바꾼 INSERT 로 고정한다).
- 원문 `product_images` 의 `original_name`·gif·webp 는 없다(A2-6). `width`·`height` 는 `media` 와 같은 칸이다. 처리 결과에 이미 있고(`Photo.Ok`), 3-B 의 `<img>` 크기 칸이 쓴다(원문 30 은 원본을 그대로 내보내 크기를 몰랐다 — 995행, 확인).
- 커머스 표는 유형과 무관하게 늘 만든다(원문 20, 개요 1.3).

---

## 5. 화면

모든 화면은 `features/admin/shop/` 에 두고 `shop` chunk 에 든다(A2-13). 쿼리 키는 모두 `["admin", "shop", …]` 아래다. 로그인·로그아웃이 지운다(3-A1 5.3). 꼴은 기존 관리 화면을 따른다: `useSave`·`SaveAlert`·`LoadFailure`·zod 폼·`ConfirmButton`·`useFocusOnMount`.

### 5.1 셸·라우트

- `ADMIN_SCREENS` 에 세 행:
  - `{ path: "shop/products", name: "상품", perm: "product.view", menu: true, shop: true }` — 「카테고리」 앞
  - `{ path: "shop/products/new", name: "새 상품", perm: "product.manage", menu: false, shop: true }`
  - `{ path: "shop/products/:id", name: "상품 편집", perm: "product.view", menu: false, shop: true }`
  - `path`·`perm` 리터럴 형식을 넓힌다.
- `shop/index.tsx` 의 `SCREENS` 에 `products`·`productNew`·`product` 를 더한다. 화면마다 lazy 를 두지 않는다.
- `OplogPage.tsx` 의 `ACTIONS` 이름표 일곱(6절)을 더한다.

### 5.2 A-501 상품 목록(`ProductsPage.tsx`)

- 위: 「새 상품」 링크(`can["product.manage"]` 일 때), 검색 칸(`q`), 공개 선택(전체·공개·숨김). 둘 다 주소의 `?q=&visible=&page=` 에 둔다 — 뒤로 가기가 된다(`PagesPage` 의 `?page=` 꼴).
- 표 `aria-label="상품 목록"`. 열은 사진·이름·주소·기본가·공개·판매 중 조합·재고다.
  - 사진: 대표 썸네일(관리 썸네일 주소, `alt=""` — 이름이 옆 링크에 있다). 없으면 빈 칸이다.
  - 이름은 늘 편집 링크다(FR-706).
  - 기본가는 `12,000원` 꼴이다(`Intl.NumberFormat("ko-KR")`).
  - 공개 칸은 「공개」·「숨김」 글자다.
  - 재고 칸은 숫자다. 판매 중 조합이 있고 합이 0 이면 「품절」, 판매 중 조합이 없으면 「판매할 조합 없음」 글자다. 색에만 기대지 않는다.
- 「이전」·「다음」 링크는 `PagesPage` 와 같다(`has_next`, 범위 밖 쪽은 「첫 쪽으로」).

### 5.3 A-502 상품 편집(`ProductEditPage.tsx`)

- `new` 와 `:id` 를 한 부품이 그린다.
- 새 상품 화면에는 기본 정보만 있다. 201 을 받으면 `/admin/shop/products/<id>` 로 간다. 사진·옵션은 상품 id 에 붙으므로 저장한 뒤에 나온다(원문 19 A-502). 카테고리는 기존 카테고리 GET 으로 읽는다(이 화면은 `product.manage` 전용 — A2-12).
- **`product.manage` 만 있고 `product.view` 가 없는 역할**(R-11): 편집 화면의 perm 은 `product.view` 그대로다. 새 상품 화면과 카테고리 화면에 안내 한 줄을 둔다: 「상품 목록과 편집 화면을 열려면 「상품 보기」(product.view) 권한도 있어야 합니다」. 그 역할이 새 상품을 만들면 편집 주소로 가지 않는다 — 성공 알림만 보이고 폼을 비운다(편집 화면에서 403 을 보지 않게).
- **기본 정보 폼**: 이름·주소·설명(`textarea`)·기본가(정수, 0~2,000,000,000)·공개(체크 — 편집에서만)·카테고리다.
  - 카테고리는 체크박스 목록이다. 편집 화면은 상세의 `categories`, 새 상품 화면은 카테고리 GET 을 쓴다. 둘 다 `CategoryItem` 이다. `CategoriesPage` 의 `tree`(`CategoriesPage.tsx:38`, 확인)를 export 해 들여쓴 순서로 그린다. `fieldset`·`legend` 「카테고리」로 묶는다.
  - 공개 칸 옆에 안내 한 줄: 「판매 중인 조합이 있어야 공개 화면에서 살 수 있습니다」.
  - 서버 422 `errors.base_price`(단가 불변식)는 그 칸 옆에 보인다.
- `can["product.manage"]` 가 거짓이면 네 폼 모두 `<fieldset disabled>` 로 그리고 저장·지우기 단추를 두지 않는다(R-11). 사진 올리기 칸도 없다.
- 「상품 지우기」(`ConfirmButton`): 「상품과 옵션·조합·재고·사진이 함께 지워집니다」. 204 면 목록으로 간다.

### 5.4 A-503 옵션·조합·사진(편집 화면의 칸 셋)

- **옵션 칸**(`ProductOptions.tsx`)
  - 그룹 줄은 최대 셋이다. 줄마다 그룹 이름 `Input` 과 값 `textarea`(「한 줄에 값 하나」)를 둔다. 쉼표로 가르지 않는다 — 값에 쉼표가 들 수 있다.
  - 「그룹 더하기」 단추는 셋이면 꺼지고, 그 이유를 글자로 보인다(「옵션 그룹은 3개까지입니다」).
  - 저장은 `ConfirmButton` 이다: 「옵션에서 뺀 값의 조합은 판매를 멈춥니다. 재고는 그 조합에 남습니다. 그룹 이름을 바꾸면 새 조합이 재고 0 으로 생깁니다.」(R-4)
  - 서버 `errors.options` 는 칸 위에 보인다.
- **조합 표**(`ProductVariants.tsx`)
  - 열은 조합·SKU·바코드·가격 차액·단가·재고·재고 조정·판매 중지다.
  - 조합 라벨은 옵션 순서대로 `빨강 / L` 꼴이다. `{}` 는 「옵션 없음」이다. 곱 밖 조합은 키의 UTF-16 코드 단위 순으로 값을 잇는다(A2-2 — 서버 `Options.label` 과 같은 규칙).
  - 단가는 `base_price + price_delta` 를 화면이 계산해 글자로 보인다(참고값).
  - 재고가 0 이고 판매 중이면 「품절」 글자가 붙는다.
  - 재고 조정 칸은 빈 값이면 0 이다. 음수를 받는다.
  - 저장은 **바뀐 행만** 보낸다. 재고는 `stock_delta` 로만 보낸다 — 본문에 `stock` 키가 없다(컴포넌트 시험이 본문을 단언한다).
  - 성공하면 상세를 다시 읽고 조정 칸을 비운다.
  - **연결 실패(응답 없음)와 5xx 도 상세를 다시 읽고 조정 칸을 비운다**(R-6). 저장됐는지 알 수 없기 때문이다 — 프록시의 502·504 는 커밋 뒤에도 난다. 알림은 「저장했는지 확인하지 못했습니다. 다시 읽은 재고를 확인한 뒤 조정하세요」다. 같은 조정을 그대로 다시 보내 두 번 반영되는 길을 줄인다. 4xx 는 서버가 거절했다는 뜻이라 칸을 남긴다. `useSave` 는 고치지 않는다 — 화면의 `send` 가 던지거나 5xx 를 받으면 다시 읽기·비우기를 한 뒤 던지고, 문구는 `useSave` 의 `offline` 이다.
  - `errors["variants.<id>.<칸>"]` 는 그 행의 그 칸 옆에 보인다. 409 는 알림이다(SKU 맞바꾸기 포함 — A2-4).
  - `in_options = false` 행은 표 아래 `<details>` 「옵션에서 빠진 조합(판매 중지)」에 같은 열로 둔다. 판매 중지 칸은 꺼져 있고, 재고 조정·SKU·바코드는 고칠 수 있다.
- **사진 칸**(`ProductImages.tsx`)
  - 썸네일 격자, `alt="<상품 이름> 사진 n"`. 첫 장에는 「대표」 글자가 붙는다.
  - 사진마다 「지우기」(`ConfirmButton` 「사진을 지울까요」)를 둔다.
  - `<input type="file" accept="image/jpeg,image/png" multiple>` 에 라벨 「사진 올리기 (jpg·png, 한 장 10MB, 상품마다 10장)」을 단다.
  - 고른 파일을 **차례로 하나씩** 보낸다(서버 자리가 하나다). 진행은 `role="status"` 「사진 2/3 올리는 중」이다.
  - 한 장이 거절되면 그 파일 이름과 서버 문구를 알림으로 보이고 다음 장으로 간다. 끝나면 상세를 다시 읽는다.
  - 10장이면 입력을 끄고 이유를 글자로 보인다.
  - 보내기는 기존 사진 올리기와 같은 꼴이다(`PageEditPage.tsx:248` 의 `bodySerializer: (b) => b`, `Content-Type: file.type`, 확인).

### 5.5 접근성·좁은 화면·묶음 예산

- **접근성**
  - 머리말 차례: 화면 `h2`, 칸 넷 `h3`.
  - 표는 `aria-label` 과 `<th scope="col">` 을 쓴다.
  - 표 안 입력은 행마다 `aria-label="<조합 라벨> 재고 조정"` 꼴이다.
  - 상태 알림은 `role="status"`, 오류는 기존 `SaveAlert` 다.
  - 모든 이름·설명·값은 텍스트 노드로만 그린다 — `dangerouslySetInnerHTML` 0(`tests/html-sinks.test.sh` 예외 표 그대로).
- **좁은 화면**: 조합 표는 `overflow-x-auto` 상자 안에 두고, 그 상자에 `tabIndex={0}`·`role="region"`·`aria-label="조합 표"` 를 준다. 키보드로도 옆으로 움직일 수 있어야 한다. 쪽 전체는 320px 에서 가로 스크롤이 없다(E2E).
- **음수 칸**: 음수를 받는 칸(가격 차액·재고 조정)에는 `inputMode="numeric"` 을 쓰지 않는다. iOS 숫자 자판에 빼기가 없다(추정).
- **묶음 예산**(계산 — 줄 수에 기댄 추정)
  - 지금 `shop` chunk 는 5.55 kB 이고, `CategoriesPage` 약 200줄 몫이다(3-A1 결과 표).
  - 이 단계는 화면 파일 다섯, 약 900줄을 더할 것으로 본다(추정). 같은 밀도면 +25 kB 안팎이다.
  - 예산은 셋이다. ① `shop` ≤ 35 kB. ② `index`·`AdminGate` 에 커머스 표지(`api/admin/shop/products`·「조합 표」·「옵션 그룹은 3개까지입니다」)가 0 이다. ③ `AdminGate` 증가 ≤ +1 kB — `ADMIN_SCREENS` 세 행과 이름표 일곱이 몫이다.
  - 넘으면 단언을 줄이지 않고 멈춰 보고한다.

---

## 6. 작업 로그·재인증 분류

| 동작 | target_type·id | 언제 | 트랜잭션 | 요약 |
|---|---|---|---|---|
| `product.create` | product·상품 id | 만들기 성공 | **같은** | `<slug> base_price=<n>` |
| `product.update` | product·상품 id | 바뀐 칸이 있을 때 | **같은** | `<slug> ` + 바뀐 칸을 쉼표로. `base_price` 는 `base_price=<옛>→<새>`, 나머지는 이름만(`name`·`slug`·`description`·`is_visible`·`categories`) |
| `product.variant_update` | product_variant·조합 id | 바뀐 조합마다 | **같은** | `<slug> <라벨> ` + 바뀐 것. `price_delta=<옛>→<새>`, `stock=<+d>→<결과>`, `hidden=<옛>→<새>`, `sku`·`barcode` 는 이름만 |
| `product.delete` | product·상품 id | 지우기 성공 | 커밋 뒤 | `<slug>` |
| `product.options` | product·상품 id | 옵션 저장 성공 | 커밋 뒤 | `<slug> <그룹 이름들>` |
| `product.image_add`·`product.image_delete` | product·상품 id | 성공 | 커밋 뒤 | `<slug>` |

- 이름표(`OplogPage`): 상품 추가·상품 수정·조합 수정·상품 삭제·상품 옵션 저장·상품 사진 추가·상품 사진 삭제.
- 거절(422·409·404·415·413)은 남기지 않는다(3-A1 6절과 같다).
- `operation_logs.action`·`target_type` 은 형식만 CHECK 한다. `product.variant_update`·`product_variant` 는 그 형식에 맞는다(`V3__admin_shell.sql:14-15`, 확인). 마이그레이션이 필요 없다.
- 요약의 최댓값은 셈으로 본다. 슬러그 100자 + 라벨(그룹 3 × (이름 50 + 값 50) + 구분자) + 숫자 칸 몇 개다. 2,000자 CHECK 안이다.
- **재인증 분류**(`ReauthTargetsTest`)
  - TARGETS 는 그대로다.
  - NOT_TARGETS 에 POST 일곱을 더한다: 만들기·고치기·지우기·옵션·조합·사진 올리기·사진 지우기.
  - `call()` 에 본문과 id 를 더한다. 사진 올리기는 `pages/media` 와 같이 png 바이트로 보낸다(`ReauthTargetsTest.java:363-369`, 확인).
  - 이 시험은 3-A1 부터 shop 으로 띄운다.

---

## 7. 보안 점검 — 원문 86 에서 이 단계에 닿는 행(Java·React 판)

| D86 | 원문 항목 | 이 단계 |
|---|---|---|
| 1.13 | 재인증 | 상품 쓰기는 대상이 아니다(원문 15 5.3-1 「일상 편집」). NOT_TARGETS 일곱 |
| 2.1 | 처리기가 자기 권한 확인, 기동 점검 | 관리 처리기 열 개가 `@AdminPermission(PRODUCT_VIEW·PRODUCT_MANAGE)`, 공개 둘 `@PublicApi`. `GuardCheck` 기존 규칙 + `checkCommerce`(패키지·경로) |
| 2.5 | 대량 할당 — 고정 레코드 | 만들기에 `is_visible` 없음, 조합 저장에 `stock` 은 거절 칸, 조합 생성 칸 없음, `id`·시각 없음 |
| 2.6 | 소유권은 SQL 술어 | 조합 저장의 `product_id = ? AND id = ANY(?)` — 다른 상품의 조합 id 는 404(V10). 사진 지우기·서빙은 부모 상품과 조인 |
| 2.7 | `{id}` 는 UUID, 형식 불량 404 | `@PathVariable UUID`(기존 `ApiErrors`) |
| 2.8 | 관리자 경로 IP 한도 | 새 관리 경로 모두 `/api/admin/**` 이고 한도 안이다. **관리 썸네일 GET 하나만 뺀다**(A2-14) — 날 URI 정확 일치·GET 만, 인증·권한은 그대로(V12·V13, P3A2-26). 공개 사진 둘은 `/api/media` 와 같이 한도 밖 |
| 3.4·3.5 | 출력 인코딩 | 이름·설명·옵션 값·SKU 는 텍스트 노드만. 설명은 평문이고 정화기를 지나지 않는다(HTML 로 그리지 않는다) |
| 3.10 | 오류가 내부를 말하지 않는다 | 23505·23503·23514 는 제약 이름으로 갈라 고정 문구, 같은 트랜잭션 기록 실패는 원인을 뗀 예외(A2-9) |
| 4.1 | SQL 바인딩 | 모두 바인딩. 곱은 `jsonb` 인자 하나, id 목록은 `uuid[]` 인자 |
| 4.8 | 본문 상한 | 새 예외 하나 — 상품 사진 경로 정확 일치 10 MiB(A2-7). 나머지는 1 MiB 그대로 |
| 4.14 | 업로드 파일은 앱 계정만(0600·0700) | `PhotoStore` 그대로(새 폴더 단계도 0700) |
| 5.1 | 금액 | 관리자가 정하는 가격은 정수·범위·단가 불변식을 본다(A2-1). 주문 금액 계산은 3-C |
| 5.7 | 재고: 정렬 잠금 + `CHECK (stock >= 0)` | id 순 `FOR NO KEY UPDATE` + 증감 한 문장 + CHECK(A2-3·A2-8) |
| 5.10 | 시크릿·개인정보가 로그에 없다 | 같은 트랜잭션 기록 실패의 로그에 이메일이 없다(P3A2-12) |
| 5.11 | 작업 로그 append-only | 새 길도 INSERT 만 한다 |
| 7.1 | 요청당 고정 질의 | 상세 여섯 |
| 7.3 | 목록 N+1 없음 | 상품 목록 한 문장(P3A2-5) |
| SC-7 1항 | 업로드 4중 검증 | 이 저장소의 사진 처리 그대로: 선언 `Content-Type` 허용목록(415) + 디코더 판별과 선언 대조(`Photo` MISMATCH 422) + 업로드 폴더(웹 루트 밖)·서버 uuid 이름 + 0600. 확장자는 받지 않는다(이름 칸이 없다) |
| SC-7 2항 | 내려받기가 부모 권한을 다시 본다 | 공개 사진은 부모 `is_visible` 을 같은 질의에서 본다(V2) |
| SC-7 4항 | SVG | 받지 않는다(jpg·png 만, DB CHECK) |
| FR-710(3-A1 새 행) | 커머스 경로는 cms 에 없다 | 새 처리기 열둘 모두 `commerce.catalog` 다. cms 에서 공개 사진 경로도 404 몸이 지어낸 경로와 같다(P3A2-19) |

닿지 않는 행: 4.13·5.2~5.6·5.8·5.9·5.12~5.22(결제·주문·환불), 8.4·8.5(바깥 호출·비동기).

**위협·위험**

| 위협·위험 | 처분 |
|---|---|
| 재고 절대값 덮어쓰기가 동시 주문의 판매분을 지운다(원문 D13) | 절대값 칸 없음·실리면 422, 증감 한 문장, 경쟁 시험(P3A2-11, V5) |
| 숨긴 상품의 사진이 공개 주소로 샌다 | 별도 표·폴더, 공개 질의의 `is_visible`(V2), `/api/media/{상품 사진 id}` 404(P3A2-16) |
| 상품 관리자에게 열리는 새 큰 상한 경로(개요 3-A2 위험) | 경로 정확 일치(V3), 권한·존재·개수 판정이 본문 읽기 앞, 처리 자리 하나를 공유한다 |
| 상품 사진이 처리 자리를 쥐면 페이지·게시판 사진이 기다린다(10초 뒤 503) | 받아들인다 — 자리 하나가 512MB 전제의 결정이다(1-C3). 넣기 콜백의 잠금 대기도 자리를 쥔 채다. 상품 행을 오래 쥐는 경로가 없다(모두 짧은 트랜잭션) |
| 같은 트랜잭션 기록이 실패하면 가격·재고 저장이 500 | 의도다(CQ13 — 감사 없는 돈 작업보다 실패한 저장이 낫다). 로그에 이메일이 없다 |
| 그룹 이름을 바꾸면 재고가 판매 중지된 옛 조합에 남는다 | 확인 대화가 미리 말한다. 옛 조합의 재고를 새 조합으로 옮기는 동작은 두지 않는다(R-4, 최종 보고 항목) |
| 썸네일 경로의 한도 예외로 관리자 한도를 비켜 간다 | 예외는 날 URI 정확 일치·GET 하나다. 변형·형제 경로·다른 메서드는 센다(V13). 그 경로는 인증·`product.view` 뒤에 파일 하나를 내줄 뿐이다(V12) |
| 동시 두 관리자의 조합 저장 — 옛 화면이 다른 관리자의 가격·판매 중지·SKU 를 되돌린다, 응답 유실 뒤 재저장이 재고를 두 번 더한다 | 낙관적 잠금을 두지 않는다(R-6 — 사용자 확인 전). 화면은 연결 실패·5xx 뒤에 다시 읽고 조정 칸을 비운다(5.4). 되돌림은 막지 않는다 |
| 상품 저장과 카테고리 지우기의 교착 | 그대로인 연결 행은 건드리지 않는다(A2-5, P3A2-4) |
| 상품 지우기와 3-C 주문 생성의 교착 | 지우기는 `products` → 조합(CASCADE)이고, 주문 생성은 조합 → `products`(FK KEY SHARE)일 수 있다(추정). 3-C 스펙이 순서를 정한다(10절) |

---

## 8. 시험 계획

### 8.1 완료 기준

**데이터·권한**

- **P3A2-1** (`MigrationTest`, W3-05 — 위반 INSERT 가 실패한다) 표마다 다음을 넣어 본다.
  - `products`: 대문자·101자 슬러그, 빈·201자 이름, 20,001자 설명, `base_price` −1·2,000,000,001 → 23514. 같은 슬러그 → 23505.
  - `product_options`: `values` 가 `[]`·51개·객체 → 23514(오류가 아니라 CHECK). 같은 이름 → 23505.
  - `product_variants`
    - 재고 −1 → 23514 `product_variants_stock_check`.
    - `option_values` 가 배열이거나 4,097바이트 → 23514.
    - 키 순서만 바꾼 같은 객체 → 23505 `product_variants_option_values_key`.
    - SKU·바코드 중복 → 23505(제약 이름 둘). 빈 SKU·65자 → 23514. NULL SKU 둘은 들어간다.
    - 차액 범위 밖 → 23514.
  - `product_categories`: 없는 카테고리 → 23503. 상품이 연결된 카테고리 DELETE → 실측 SQLState 를 고정한다(3-A1 은 `23001` 을 봤다). 상품 DELETE 는 연결·옵션·조합·사진 행을 함께 지운다.
  - `product_images`: `media/…`·`../` 경로, `image/gif` → 23514.
  - 권한: `product.view` 는 operator 만 갖는다.
  - 결과(3-A2): `MigrationTest` 「V21_이_상품_표의_제약과_product_view_를_심는다」. 실측: RESTRICT 위반 `23001`(`product_categories_category_fkey`), `jsonb` UNIQUE 가 키 순서를 무시, NULL SKU 둘이 들어감, `CASE` CHECK 가 23514
- **P3A2-7** (권한, `ProductsApiTest`) 익명은 401, `product.*` 없는 editor 는 모든 경로 403 이다. `product.view` 만 준 역할은 GET 셋이 200 이고 POST 일곱이 403 이다. **이 기준은 Task 마다 자란다** — A-1 은 읽기(GET 둘), A-2 는 상품 쓰기(POST 셋), A-3 은 옵션·조합(POST 둘), A-4 는 사진(POST 둘·관리 썸네일 GET)을 같은 표에 더한다(9절). 시드 operator 와 superuser 는 된다. 성공마다 6절의 행이 남고, 거절은 행이 없다.
  - 결과(3-A2): `ProductsApiTest` 「P3A2_7_권한_표」(A-1~A-4 에서 자람)·「P3A2_7_성공마다_6절의_행이_남고_거절은_행이_없다」, `VariantsApiTest` 「P3A2_7_옵션_조합_성공마다_행이_남고_거절은_행이_없다」, `ProductImagesApiTest` 「P3A2_7_성공마다_6절의_행이_남고_거절은_행이_없다」. `product.view` 만 준 시험 역할은 `admin.access` 도 받는다 — `@AdminPermission` 이 둘 다 요구한다

**상품**

- **P3A2-2** 칸 검사 422: 이름 빈·201자, 주소 규칙(대문자·`-a`·예약어), 설명 20,001자·NUL·`\u0001`. 설명의 `\n`·`\t` 는 저장된다. 같은 주소는 409 이고, 동시에 만들면 하나만 201 이다. 만들기 본문의 `is_visible: true`·`id` 는 무시된다 — 새 상품은 숨김이고 조합 `{}` 하나(재고 0·차액 0·판매 중)가 있다.
  - 결과(3-A2): `ProductsApiTest` 「P3A2_2_칸_검사는_422_이고_행이_없다」·「P3A2_2_설명의_줄바꿈과_탭은_저장된다」·「P3A2_2_같은_주소는_409_이고_동시에_만들면_하나만_201」·「P3A2_2_만들기_본문의_is_visible_과_id_는_무시되고_새_상품은_숨김이며_빈_조합_하나」
- **P3A2-3** (금액) `base_price` 0·2,000,000,000 은 된다. −1·`1.5` 는 422 다. **만들기**의 2,000,000,001 은 422 다 — 만들기에는 단가 불변식 판정이 없어 이 칸이 V8 을 잡는다(고치기에서는 `{}` 조합의 단가 판정이 먼저 422 를 낸다). `1000.0`·`1e3`·`"1000"` 의 실제 동작은 시험이 고정한다(R-1, 13절). 단가 불변식: 판매 중 조합의 차액이 −500 일 때 기본가를 400 으로 바꾸면 422 `errors.base_price` 이고 DB 가 그대로다. 같은 조합이 판매 중지면 된다. 차액 +1,000 이고 기본가가 1,999,999,001 이면 422 다(상한).
  - 결과(3-A2): `MoneyTest`, `ProductsApiTest` 「P3A2_3_기본가_경계와_정수」·「P3A2_3_단가_불변식은_판매_중_조합만_보고_DB_가_그대로다」. 실측: `1000.0`·`1e3`·JSON 문자열 `"1000"` 은 201(1000 저장 — 문자열은 Jackson 3 기본 스칼라 강제 변환), `1e400` 은 422 「정수로 입력하세요」
- **P3A2-4** (카테고리) 저장이 집합을 통째로 바꾼다. 없는 카테고리가 섞이면 422 `errors.category_ids` 이고 이름·가격도 그대로다. 상품이 연결된 카테고리를 A-509 로 지우면 409 이고 두 행이 그대로다(기존 `CategoriesController` 의 23503·23001 갈래). **경쟁**(A2-5): 원시 연결이 연결 행 `(P, C)` 를 `FOR UPDATE` 로 쥔다. 그동안 상품 저장(`category_ids` = C 유지 + D 추가)은 기다리지 않고 5초 안에 204 다. 그다음 C 를 A-509 로 지우면 기다린다(`awaitLockWaiters(1)`). 원시 연결을 놓으면 지우기는 409 이고 `(P, C)`·`(P, D)` 가 남는다. 전부 지우고 넣는 꼴이면 상품 저장이 그 잠금에 막혀 시한에 걸린다.
  - 결과(3-A2): `ProductsApiTest` 「P3A2_4_카테고리_집합을_통째로_바꾸고_없는_카테고리면_422_이고_다른_칸도_그대로」·「P3A2_4_category_ids_가_빠지면_422_필수」·「P3A2_4_연결된_카테고리를_지우면_409_이고_두_행이_그대로」·「P3A2_4_그대로인_연결은_잠금을_기다리지_않고_카테고리_지우기는_놓은_뒤_409」, Review Focus 2 「같은_카테고리_id_가_두_번이면_한_행이다」
- **P3A2-5** (목록·상세)
  - `q` 는 이름·주소의 부분 일치다. `%`·`_` 는 글자로 찾는다.
  - `visible` 거르기, 51번째 상품의 `has_next`·2쪽을 본다. 정렬은 `created_at DESC, id` 다.
  - 대표 사진 id 는 첫 장이다. 판매 중 조합 수·재고 합은 판매 중지 조합을 빼고 센다.
  - 목록 한 번의 GET 은 질의 하나이고, 상품·조합·사진 수와 무관하다(`CategoriesApiTest.java:56-60`·`:187-188` 의 `pg_stat_statements` 꼴, 확인).
  - 상세는 질의 여섯이다. `categories` 는 카테고리 목록 GET 과 같은 칸·같은 차례다. `product.view` 만 가진 역할이 상세로 카테고리 이름을 받는다.
  - 결과(3-A2): `ProductsApiTest` 「P3A2_5_…」 여덟(q 부분 일치·q 와 page 의 422·visible 과 2쪽·대표 사진과 판매 중 합·목록 질의 하나·상세 질의 여섯·`in_options`·404)
- **P3A2-6** (지우기) 옵션·조합·카테고리 연결·사진이 있는 상품을 지우면 204 이고, 행이 모두 사라지며 사진 파일(본·썸네일)도 사라진다. 없는 id 는 404 다.
  - 결과(3-A2): `ProductsApiTest` 「P3A2_6_지우면_옵션_조합_연결_사진_행이_사라지고_없는_id_는_404」, `ProductImagesApiTest` 「P3A2_6_상품을_지우면_사진_파일도_사라진다」

**옵션·조합·재고**

- **P3A2-8** (옵션 칸 검사 422, 아무것도 쓰지 않음) 그룹 4개, 값 0개·51개, 그룹 안 같은 값, 같은 그룹 이름, 이름 51자·제어 문자, 곱의 경계(50 × 10 = 500 은 된다, 12 × 42 = 504 는 422 — 그룹당 값이 50개까지라 정확히 501 은 만들 수 없다), 그룹이 있는 상품을 빈 목록으로 저장, NFC·NFD 로만 다른 두 값(「빨강」)은 같은 값이라 422. `Options` 순수 함수의 표 시험이 같은 값을 돈다.
  - 결과(3-A2): `OptionsTest` 「P3A2_8_칸_검사_표」·「P3A2_8_통과하는_입력은_앞뒤_공백을_떼고_NFC_로_맞추며_섞인_영폭_문자는_그대로」, `VariantsApiTest` 「P3A2_8_옵션_칸_검사는_422_이고_아무것도_쓰지_않는다」
- **P3A2-9** (옵션 결과)
  - 2 × 2 를 넣으면 판매 중 조합 넷이 생기고 `{}` 는 판매 중지다.
  - 같은 저장을 다시 해도 조합 id·재고가 같다.
  - 값 하나를 빼면 그 조합 둘이 판매 중지되고 행·재고가 남는다. 다시 넣어도 판매 중지 그대로다.
  - 그룹 이름을 바꾸면 옛 조합 넷이 판매 중지되고 새 조합 넷이 재고 0 으로 생긴다.
  - 조합 행 총수(R-21, `{}` 를 포함한 총수): 총 1,500행인 상품에 새 조합 500개를 만드는 옵션 저장은 204 다(2,000). 총 1,501행이면 422 `errors.options` 이고 옵션·조합·판매 중지가 모두 그대로다.
  - 결과(3-A2): `VariantsApiTest` 「P3A2_9_…」 다섯(2×2·같은 저장 다시·값 빼기·이름 바꾸기·2,000 넘음)
- **P3A2-10** (조합 저장)
  - 재고: `stock_delta` +5 → 5, 이어서 −6 → 422 「재고가 부족합니다. 현재 재고: 5」이고 같은 요청의 다른 행도 그대로다. 본문에 `stock` 키 → 422 이고, `"stock": null` 도 422 다. `stock_delta` 의 `1.5`·`1e400` 은 422 `errors["variants.<id>.stock_delta"]` 이고 재고가 그대로다. `"stock_delta": null` 은 빠진 것과 같다(0).
  - SKU 맞바꾸기(A2-4): 두 조합의 SKU 를 한 요청에서 맞바꾸면 409 「이미 쓰이는 SKU 입니다」이고 두 행이 그대로다.
  - SKU·바코드: 앞뒤 공백이 떨어지고 빈 값은 NULL 이다. 65자·제어 문자는 422 다. 다른 상품이 쓰는 바코드는 409 「이미 쓰이는 바코드입니다」, SKU 는 409 「이미 쓰이는 SKU 입니다」다.
  - 다른 상품의 조합 id 는 404 다.
  - 단가가 0 아래가 되는 차액(판매 중)은 422 다.
  - `in_options = false` 조합을 판매 중으로 → 422(R-5).
  - 행 501개·같은 id 두 번·`hidden` 빠짐 → 422(R-19).
  - 결과(3-A2): `VariantsApiTest` 「P3A2_10_…」 아홉(증감·`stock` 칸·`stock_delta` 소수와 1e400·SKU 바코드·맞바꾸기·다른 상품 404·단가·빠진 조합·행 501). 실측: Jackson 3 은 `JsonNode` 칸의 명시 `null` 을 `NullNode`, 빠짐을 Java `null` 로 준다(`"stock": null` 422, 빠짐 204 — 해석 3 의 대안 불필요)
- **P3A2-11** (재고 경쟁 — 원문 W3-38) 원시 연결이 조합 행을 `FOR NO KEY UPDATE` 로 쥔다(시험 연결에만 `lock_timeout`). 그 사이 HTTP 로 `+5` 둘을 보내고 `pg_locks` 로 둘이 기다리는 것을 본다. 원시 연결이 `stock = stock - 3` 뒤 커밋한다(판매 흉내). 둘 다 204 이고 최종 재고는 `처음 − 3 + 10` 이다. `MenusApiTest` 의 동시 시험 꼴이다.
  - 결과(3-A2): `VariantsApiTest` 「P3A2_11_원시_연결이_조합을_쥔_동안_더하기_둘과_판매_차감이_모두_반영된다」
- **P3A2-12** (같은 트랜잭션 기록 — CQ13)
  - 기본가를 바꾸면 `product.update` 요약에 `base_price=<옛>→<새>` 가 있다. 재고 +5 는 `product.variant_update` 요약에 `stock=+5→<결과>` 가 있다. 설명 글·SKU 값은 어느 요약에도 없다.
  - 시험 전용 트리거가 `product.variant_update` INSERT 에서 `NEW.actor_email` 을 담은 예외를 던진다. 그러면 조합 저장은 500 이고 재고·차액이 그대로다. 출력에 그 이메일이 없다. 트리거는 시험 끝에 지운다.
  - 같은 꼴로 `product.update` 가 실패하면 기본가가 그대로다.
  - 같은 트리거를 `product.options` 에 걸면 옵션 저장은 204 이고 조합이 바뀐다 — 커밋 뒤 기록이다.
  - 결과(3-A2): `ProductsApiTest` 「P3A2_12_기본가를_바꾸면_요약에_옛값과_새값이_있고_설명_글은_없다」·「P3A2_12_product_update_기록이_실패하면_500_이고_기본가가_그대로이며_출력에_이메일이_없다」, `VariantsApiTest` 「P3A2_12_재고_조정_요약에_증감과_결과가_있고_SKU_값은_없다」·「P3A2_12_조합_기록이_실패하면_500_이고_재고와_차액이_그대로이며_출력에_이메일이_없다」·「P3A2_12_옵션_기록이_실패해도_204_이고_조합이_바뀐다」
- **P3A2-13** (잠금 순서) 원시 연결이 상품 행을 쥔 동안 상품 고치기·옵션 저장·조합 저장·사진 넣기를 보낸다. 넷이 모두 `products` 행에서 기다리는 것을 `pg_locks` 로 본다. 놓으면 넷이 모두 2xx 로 끝난다.
  - **고치기와 조합 저장의 경쟁**(A2-1 ③, V11): 기본가 1,000, 판매 중 조합 하나(차액 0). 원시 연결이 상품 행을 `FOR UPDATE` 로 쥔다. 조합 저장(차액 −500 — 기본가 1,000 이면 된다)을 먼저 보내 기다리게 하고(`awaitLockWaiters(1)`), 고치기(기본가 400 — 차액 0 이면 된다)를 둘째로 보낸다(`awaitLockWaiters(2)`). 놓으면 조합 저장은 204, 고치기는 422 `errors.base_price` 이고, DB 는 기본가 1,000·차액 −500 이다. 고치기가 잠금 앞에서 차액을 읽으면 둘 다 2xx 이고 단가가 −100 이 된다.
  - 결과(3-A2): `VariantsApiTest` 「P3A2_13_상품_행을_쥔_동안_고치기_옵션_조합_저장이_상품_행에서_기다린다」·「P3A2_13_조합_저장이_먼저_기다리고_고치기가_둘째면_고치기는_422_이고_단가가_0_이상이다」, `ProductImagesApiTest` 「P3A2_13_상품_행을_쥔_동안_사진_넣기도_상품_행에서_기다린다」

**사진**

- **P3A2-14** (올리기)
  - jpg·png 는 201 이다. 행이 하나 생기고 파일 둘(`products/YYYY/MM/<id>`·`-thumb`)이 0600 이다.
  - gif 선언은 415, 10 MiB + 1 바이트는 413 이다.
  - 없는 상품은 404 이고 본문을 읽지 않는다. editor 는 403 이다.
  - 10장 뒤의 11번째는 409 이고 행·파일이 늘지 않는다.
  - 원시 연결이 상품 행을 `FOR UPDATE` 로 쥔 동안 올리기를 보내고, 원시 연결이 상품을 지우고 커밋한다. 그러면 404 이고 남는 파일이 없다(2.5). 콜백은 23503 을 따로 받지 않는다 — 잠금이 그 길을 닫는다. 잠금을 빼면 맨 `count` 는 기다리지 않고, `INSERT` 의 FK 검사가 지워진 상품에 걸려 500 이다(V4).
  - 결과(3-A2): `ProductImagesApiTest` 「P3A2_14_…」 다섯(jpg·png 201·gif 415 와 413·없는 상품 404·11번째 409·잠금 아래 지우기 경쟁)
- **P3A2-15** (동시 개수 — 동작 시험, 변이 없음) 9장인 상품에 올리기 둘을 동시에 보낸다. 하나는 201, 하나는 409 다. 행은 10, 파일은 20(본·썸네일)이다. 처리 자리가 하나라(`PhotoStore.java:77-78`) 둘은 자리에서 줄을 선다. 그래서 상품 행 잠금을 빼도 이 시험은 Green 이다 — 잠금의 몫은 P3A2-14 의 지우기 경쟁이 본다(V4).
  - 결과(3-A2): `ProductImagesApiTest` 「P3A2_15_9장에_동시_둘이면_201_하나_409_하나이고_행_10_파일_20」(변이 없음)
- **P3A2-16** (서빙)
  - 공개 상품: 공개 GET 은 200 이다. `Content-Type` 은 행의 값, `inline`, CORP `same-origin`, `no-store` 다. 썸네일도 같다.
  - 숨긴 상품: 공개 GET 은 본 사진·썸네일 **둘 다** 404 이고, 몸이 없는 id 의 404 와 같은 바이트다. 관리 썸네일은 200 이다(`product.view`). 관리 썸네일에 익명은 401, editor 는 403 이다(V12).
  - 상품 사진 id 로 `/api/media/{id}` 는 404 다.
  - 결과(3-A2): `ProductImagesApiTest` 「P3A2_16_…」 넷(공개 200 과 헤더·숨긴 상품 404 같은 바이트·관리 썸네일 200/401/403·`/api/media` 404)
- **P3A2-17** (지우기) 사진 지우기는 204 이고 파일 둘이 사라진다. 다시 지우면 404 다. 남은 사진의 첫 장이 대표가 된다(목록의 `image_id`).
  - 결과(3-A2): `ProductImagesApiTest` 「P3A2_17_사진을_지우면_파일_둘이_사라지고_다시_지우면_404_남은_첫_장이_대표」
- **P3A2-18** (요청 크기, `RequestSizeLimitTest` 에 행 더하기) 정확한 경로의 POST 는 10 MiB 다. 끝 `/`, 대문자 UUID, `products/x/images`, GET, `/api/admin/shop/products/<uuid>/images/1` 은 1 MiB 다(2 MiB 본문 413).
  - 결과(3-A2): `RequestSizeLimitTest` 「P3A2_18_상품_사진_경로의_정확한_꼴만_10MiB_이고_변형은_1MiB」
- **P3A2-19** (cms, `GatingTest`) cms 에서 다음 둘은 404 이고, 몸이 지어낸 경로의 404 와 경로 치환 뒤 같은 바이트다(P3A1-2 꼴): 익명 GET `/api/admin/shop/products`, 익명 GET `/api/shop/images/<uuid>`. shop 에서는 같은 요청이 401 / 404(처리기의 「사진을 찾을 수 없습니다」)다.
  - 결과(3-A2): `GatingTest` 「P3A2_19_cms_에서_상품_목록과_공개_사진은_404_이고_몸은_경로_치환_뒤_지어낸_경로와_같다」
- **P3A2-26** (관리자 한도 예외, `RateLimitTest` — A2-14) shop 사이트를 기본 한도(관리자 분당 60)로 띄운다.
  - 사진 한 장씩 있는 상품 50개(SQL·파일로 심는다)의 목록을 두 번 연다: 목록 GET 200 과 썸네일 GET 50개 200, 이것을 두 번. 429 가 없다. 이어서 목록 GET 58번이 200 이고 59번째가 429 다 — 썸네일 100번은 세지 않았고 목록은 센다.
  - 한도에서 빠지는 것은 하나뿐이다: `GET …/images/<uuid>`·`GET …/thumb/`·`GET …/<대문자 UUID>/thumb`·`GET …/thumb/x`·`POST …/thumb`·`GET /api/admin/shop/products` 를 돌려 가며 60번 보내면 429 가 없고, 61번째가 429 다. 그 뒤에도 `GET …/<uuid>/thumb` 은 200 이다.
  - 결과(3-A2): `RateLimitTest` 「관리_썸네일_GET_은_관리자_한도를_세지_않아_사진_있는_상품_50개_목록을_두_번_열어도_429_가_없다」·「관리자_한도에서_빠지는_것은_관리_썸네일_GET_하나뿐이다」

**프런트(컴포넌트)·묶음·E2E**

- **P3A2-20** (`ProductsPage.test`) 이름이 편집 링크다. 판매 중 재고 합 0 이면 「품절」 글자, 판매 중 조합이 없으면 「판매할 조합 없음」이다. `has_next` 면 「다음」이 있다. 검색·공개 선택이 주소에 실린다. `product.manage` 가 없으면 「새 상품」이 없다.
  - 결과(3-A2): `ProductsPage.test` 「P3A2_20_…」 넷과 「대표_썸네일은_관리_썸네일_주소이고_alt_는_빈_값」
- **P3A2-21** (`ProductEditPage.test`)
  - 새 상품 201 이면 편집 주소로 간다.
  - 카테고리 체크박스가 트리 순서로 들여 그려진다.
  - 기본가 −1·1.5 는 칸 오류다. 서버 422 `base_price` 는 칸 옆에 보인다.
  - `product.manage` 가 없으면 입력이 꺼지고 저장 단추가 없다.
  - `product.manage` 만 있고 `product.view` 가 없으면 새 상품 화면과 카테고리 화면에 안내 한 줄이 있고, 새 상품 201 뒤 편집 주소로 가지 않는다(5.3).
  - 편집 화면은 카테고리 GET 을 부르지 않고 상세의 `categories` 로 그린다.
  - 이름 `<b>x</b>` 는 글자다.
  - 결과(3-A2): `ProductEditPage.test` 「P3A2_21_…」 일곱, Review Focus 1 「기본가의_쉼표는_떼고_보내고_지수와_소수는_칸_오류」, `CategoriesPage.test` 「product_view_가_없으면_안내_한_줄」
- **P3A2-22** (`ProductOptions.test`·`ProductVariants.test`)
  - 옵션: 그룹 셋이면 「그룹 더하기」가 꺼지고 이유 글자가 있다. 값은 줄 단위로 보낸다.
  - 조합: 바뀐 행만 보낸다. 재고 조정 3 은 본문에 `stock_delta: 3` 이고 `stock` 키가 없다.
  - 오류: `errors["variants.<id>.barcode"]` 가 그 행 칸 옆에 보인다.
  - 빠진 조합: `in_options: false` 행은 「옵션에서 빠진 조합」 안에 있고 판매 중지 칸이 꺼져 있다. 라벨은 키 정렬 순이다.
  - 응답 유실(R-6): 연결 실패와 503 뒤에는 상세를 다시 읽고 조정 칸이 비며 「저장했는지 확인하지 못했습니다」 알림이 있다. 409·422 뒤에는 조정 칸이 남는다.
  - 결과(3-A2): `ProductOptions.test` 「P3A2_22_그룹이_셋이면_더하기가_꺼지고_이유_글자」·「P3A2_22_값은_줄_단위로_보낸다」·「저장은_확인_대화의_문장_뒤_보내고_errors_options_는_칸_위」, `ProductVariants.test` 「P3A2_22_…」 다섯(바뀐 행만·`stock` 키 없음, 바코드 칸 오류, 빠진 조합, 연결 실패와 503, 409 와 422). 바뀐 행은 SKU·바코드·차액·판매 중지를 통째로 싣는다(빠진 SKU 는 서버에서 지움이다)
- **P3A2-23** (`ProductImages.test`) 세 장을 고르면 요청 셋을 차례로 보낸다(둘째는 첫째 응답 뒤). 둘째가 415 면 알림에 그 파일 이름이 있고 셋째를 보낸다. 첫 장에 「대표」가 있다. 10장이면 입력이 꺼진다.
  - 결과(3-A2): `ProductImages.test` 「P3A2_23_세_장은_차례로_보내고_둘째_415_면_파일_이름_알림_뒤_셋째를_보낸다」·「P3A2_23_첫_장에_대표_글자_10장이면_입력이_꺼지고_이유_글자」
- **P3A2-24** (빌드 출력) 다음을 확인하고, 묶음 크기 표(`index`·`AdminGate`·`shop`)를 결과에 적는다.
  - `npm run build` 에서 커머스 표지 셋(5.5)은 `shop-*.js` 에만 있다.
  - 「larger than 500 kB」 는 0줄이다.
  - 5.5 예산 안이다.
  - 결과(3-A2): `npm run build`(B-2) 「larger than 500 kB」 0줄, 표지 셋은 `shop-*.js` 에만 있다. `index` 317.93 kB(그대로)·`useSave` 2.85 kB·`AdminGate` 97.64 kB(+0.64)·`shop` 25.48 kB(+19.93) — 예산 셋 안
- **P3A2-25** (E2E `e2e/shop-products.spec.ts`, 실제 jar) 320px 에서 가로 스크롤이 없다.
  1. shop 사이트에서 관리자가 카테고리 하나와 상품을 만든다.
  2. 옵션 「색상」 빨강·파랑과 「사이즈」 S·M 을 저장해 조합 넷을 본다.
  3. 한 조합에 재고 +5 를 저장하고 표에서 5 를 본다.
  4. 사진 한 장을 올려 대표로 본다.
  5. 공개 사진 주소가 숨김일 때 404, 공개로 바꾼 뒤 200 이다(`page.request`).
  6. 작업 로그 화면에 「조합 수정」이 있다.
  - 결과(3-A2): `e2e/shop-products.spec.ts` 하나(320px 의 편집 화면은 조합 `fieldset` 의 기본 `min-width` 가 표 상자를 넓혀 처음에 271px 넘쳤다 — `min-w-0` 으로 고침)

### 8.2 변이 시험 — 보안·금액 논리만

다음 열세 가지는 고친 뒤 해당 시험이 Red 인지 실제로 돌려 본다. 원복 뒤 원본과 `cmp` 로 같음을 본다. 그 밖(옵션 칸 검사·목록 거르기·화면)은 일반 시험만 두고 변이를 돌리지 않는다.

| # | 변이 | Red 가 나야 할 시험 |
|---|---|---|
| V1 | 상품 쓰기 처리기 하나의 `@AdminPermission(PRODUCT_MANAGE)` 를 `PRODUCT_VIEW` 로 | P3A2-7(view 만 가진 역할의 POST 403 자리 2xx) |
| V2 | 공개 사진 질의 둘(본 사진·썸네일) 가운데 하나에서 `AND p.is_visible` 을 뺀다 — 둘 각각 돌린다 | P3A2-16(숨긴 상품 404 자리 200) |
| V3 | `RequestSizeLimit` 의 상품 사진 판정 `matches()` 를 `find()` 로 | P3A2-18(`…/images/1` 1 MiB 자리 10 MiB) |
| V4 | 사진 넣기 콜백의 상품 행 잠금을 뺀다(count 만) | P3A2-14 의 지우기 경쟁(404 자리 500). P3A2-15 는 처리 자리가 줄을 세워 Red 가 나지 않는다 |
| V5 | 재고를 잠금 없이 읽은 값 + delta 의 절대값 `SET stock = ?` 로 쓴다 | P3A2-11(판매분 −3 이 사라진다) |
| V6 | 조합 저장의 기록을 커밋 뒤 `record` 로 옮긴다 | P3A2-12(500 자리 204, 재고가 바뀐다) |
| V7 | 단가 불변식 검사(`Money.unitPriceError` 호출)를 두 곳에서 뺀다 | P3A2-3·10(422 자리 204 — DB 가 막지 못한다) |
| V8 | `base_price` 상한의 앱 검사를 뺀다 | P3A2-3(422 자리 500 — DB CHECK 가 잡는다) |
| V9 | 절대값 `stock` 칸의 거절을 뺀다 | P3A2-10(422 자리 204) |
| V10 | 조합 잠금·갱신 문장의 `product_id = ?` 술어를 뺀다 | P3A2-10(다른 상품 조합 404 자리 204) |
| V11 | 상품 고치기의 `FOR NO KEY UPDATE` 를 뺀다(잠금 없이 읽고 단가를 본다) | P3A2-13 의 고치기·조합 저장 경쟁(422 자리 204, 단가 −100) |
| V12 | 관리 썸네일의 `@AdminPermission(PRODUCT_VIEW)` 를 `@RequiresPermission(ADMIN_ACCESS)` 로 | P3A2-16(editor 403 자리 200) |
| V13 | 한도 예외의 `matches()` 를 `find()` 로, 또 따로 GET 조건을 뺀다 | P3A2-26 「하나뿐이다」(`…/thumb/x`·`POST …/thumb` 이 세지 않아 61번째 429 자리 2xx·4xx) |

### 8.3 바뀌는 기존 시험(스펙 변경 — 단언 완화가 아니다)

- `MigrationTest`
  - 판 목록·마지막 판을 `"21"` 까지로 한다.
  - 권한 수 29 → 30 이다. 3-A1 이 28 → 29 로 고친 자리들이다.
  - editor 권한 수는 그대로다.
  - V21 시험 하나를 더한다(P3A2-1). 기존 V20 시험(`:672-681`, 확인)은 그대로다.
- `admin/SystemApiTest`: 판 목록에 `"21"`.
- `auth/MeTest`: `can` 키 수 29 → 30, 키 목록(`:161`, 확인)에 `product.view`.
- `admin/RolesApiTest:636`(확인): operator 권한 목록에 `product.view`. 3-A1 이 표 밖에서 걸린 자리다 — 이번에는 미리 적는다.
- `LauncherTest:72-79`(확인): cms INFO 줄의 끝이 `product.manage, product.view` 다. enum 순서이고, `GuardCheck` 가 `String.join(", ", …)` 으로 잇는다(`GuardCheck.java:87-90`, 확인). shop 기동은 WARN 0·INFO 줄 없음 그대로다 — `product.view` 를 쓰는 처리기가 같은 Task 에 있다(A2-10).
- `auth/ReauthTargetsTest`: NOT_TARGETS 일곱과 `call()`(6절).
- `OpenApiFileTest`: 경로 열 개(동작 열둘)·새 스키마. 커밋된 `src/front/openapi.json` 과 `schema.d.ts` 를 다시 만든다.
- `RequestSizeLimitTest`: 행을 더한다(P3A2-18). 기존 행은 그대로다.
- `auth/RateLimitTest`: 시험 둘을 더한다(P3A2-26). 기존 시험 넷(`/api/admin` 60번 등)은 그대로다.
- `CategoriesPage.test`: 「product.view 가 없으면 안내 한 줄」 시험을 더한다(5.3). 기존 시험은 그대로다.
- **바뀌지 않는다 — `PhotoStore` 나누기의 증거**: `admin/MediaApiTest`, `board/BoardMediaApiTest`, `Photo` 시험, `BoardReadMatrixTest`. `MediaController` 가 `serve` 를 위임해도 헤더·404 가 같다.
- **바뀌지 않는다**: `CategoriesApiTest`(3-A1), `GatingTest` 의 기존 단언(처리기 ≥ 4 는 더 많아질 뿐 — `GatingTest.java:88-90`, 확인), `MenusApiTest`, `AdminLayout.test`(shop 거짓이면 메뉴 그대로), `SettingsApiTest`.
- `OplogPage.test`: 이름표 일곱(더하기만).

---

## 9. Task 나누기 — 구현 묶음 둘, Task 여섯

PR 하나(`feat/phase3a2-products`, V21)다. 묶음 A 가 끝나면 백엔드 시험이 서고, 묶음 B 가 화면을 붙인다. Task 마다 TDD 로 돈다. 그 Task 의 변이를 그 Task 에서 돌린다. **경로를 더하는 백엔드 Task 는 넷 모두 그 커밋 안에서 `OpenApiFileTest`·`openapi.json`·`schema.d.ts` 를 맞춘다**(3-A1 Global Constraints). 독립 검토 M-15 로 옛 A-1 을 「V21·권한·읽기」와 「상품 쓰기」로 갈랐다 — `product.view` 를 쓰는 처리기가 V21 과 같은 Task 에 있어야 shop 기동 WARN 이 없다(A2-10).

**묶음 A — 백엔드**

| Task | 내용 | 먼저 실패시킬 시험 |
|---|---|---|
| A-1 | V21 전체, `Permission.PRODUCT_VIEW`, 8.3 의 권한·판 시험 갱신, `catalog/Options`(순수), `ProductsController` 의 읽기 둘(목록·상세 — 데이터는 시험이 SQL 로 심는다) | P3A2-1·5·7(GET 둘)·8(`Options` 표 시험) |
| A-2 | `commerce/Money`(순수), `OperationLog.recordInTx`·동작 일곱·`ponytail:` 정정, `ProductsController` 의 쓰기 셋(만들기·고치기·지우기 — 파일 지우기는 A-4), 카테고리 연결 교체(A2-5), NOT_TARGETS 셋 | P3A2-2·3·4·6(행)·7(POST 셋)·12(상품 부분). 변이 V1·V7(상품 쪽)·V8 |
| A-3 | `VariantsController`(옵션 저장·조합 저장), 잠금 순서, 같은 트랜잭션 기록(조합), 조합 행 상한, NOT_TARGETS 둘 | P3A2-7(POST 둘)·8~13(사진 넣기 칸은 A-4). 변이 V5·V6·V7(조합 쪽)·V9·V10·V11 |
| A-4 | `PhotoStore` 나누기(`store` 콜백·`root`, `serve`, `remove`)·`MediaController` 위임, `RequestSizeLimit` 패턴, `AdminRateLimitFilter` 의 썸네일 예외, `ProductImagesController`(올리기·지우기·관리 썸네일·공개 둘), 상품 지우기의 파일 정리, NOT_TARGETS 둘, `./mvnw -q -B test` 전체 | P3A2-6(파일)·7(사진)·13(사진 칸)·14~19·26, 「바뀌지 않는다」 목록 무수정 통과. 변이 V2·V3·V4·V12·V13 |

**묶음 B — 프런트·E2E·문서**

| Task | 내용 | 먼저 실패시킬 시험 |
|---|---|---|
| B-1 | `ADMIN_SCREENS` 세 행, `shop/index.tsx` 표, `ProductsPage`, `ProductEditPage`(기본 정보·카테고리·지우기·읽기 전용·`product.view` 없는 역할 안내), `CategoriesPage` 의 `tree` export·안내 한 줄, `OplogPage` 이름표 | P3A2-20·21, `OplogPage.test`, `AdminGate.test` 에 「shop 이면 상품 화면이 뜬다」 |
| B-2 | `ProductOptions`·`ProductVariants`·`ProductImages`, E2E `shop-products.spec.ts`, 빌드 출력(P3A2-24), `mise run test` 전체, 문서(`docs/decisions.md` 「Phase 3-A2 구현 결과」, 부록 A FR-601·602·615·627·706 행, 부록 B A-501~503·P-306 행) | P3A2-22~25 |

---

## 10. 이후 단계가 기대는 것

| 뼈대 | 3-A2 가 만든 것 | 다음 단계가 더할 것 |
|---|---|---|
| 표 | `products`·`product_options`·`product_variants`·`product_categories`·`product_images`, `search_vector` + GIN | 3-B: 공개 목록 인덱스. 3-C: `order_items.product_id`·`variant_id` → RESTRICT, 상품 지우기의 409 갈래(23503·23001), 「조합은 지우지 않고 판매 중지만」 규칙 위에서 주문된 조합의 옵션 재편은 여전히 판매 중지로만 |
| 금액 | `commerce/Money`(`MAX_AMOUNT`, 가격·단가 판정) | 3-C: 품목·합계·할인 배분을 같은 클래스에 `long`·`Math.*Exact` 로. 주문 때 단가 불변식을 다시 본다(저장 때 막았어도 — 앱 불변식) |
| 재고 | 증감 한 문장·`CHECK (stock >= 0)`·id 순 `FOR NO KEY UPDATE` | 3-C: 주문 생성의 차감(`orders → (products) → product_variants`). **주문 생성이 상품 행을 잠근다면 조합보다 앞이어야 한다** — 상품 지우기(`products` FOR UPDATE → 조합 CASCADE)와의 교착을 그 스펙이 본다. 3-I: 입고는 같은 증감, 실사는 `WHERE stock = 장부` |
| 품절·판매 | 「판매 중 조합 ∧ 재고 0 = 품절」, 「`is_visible` 거짓 = 판매 중지」, 상품 숨김 | 3-B: 담기·상세가 같은 판정(상품 공개 ∧ 조합 판매 중 ∧ 재고 > 0) |
| 사진 | `PhotoStore` 의 콜백·`products/` 폴더·공개 서빙 둘 | 3-B: 목록 썸네일·상세 사진이 공개 경로를 쓴다. 대표 = 첫 장. **3-B 스펙 전에 공개 사진의 `no-store`(Q22)를 사용자에게 다시 묻는다**(R-22) |
| 작업 로그 | `recordInTx` — 같은 트랜잭션 기록 | 3-C 이후 전이·취소·환불·반품·대사·결제 설정이 같은 함수를 쓴다(CQ13) |
| 권한 | `product.view`·`product.manage` | 3-I 의 A-513·A-517(`product.view`)·A-514·A-515(`product.manage`) 그대로 |

---

## 11. 원문·개요와 달라지는 곳

| 원문·개요 | 이 스펙 | 근거 |
|---|---|---|
| 원문 상품 이미지: 원본 그대로(gif·webp), 64 MiB, 썸네일 없음, `original_name` | 1-C3 처리(jpg·png 재인코딩, 10 MiB, 480 썸네일), 이름 칸 없음, `width`·`height` | CQ11 (가), 요청서 3.5 |
| 원문 P-306: `product.manage` 로그인 사용자에게 숨긴 사진도, 보이는 상품은 `private, max-age=86400` | 관리 썸네일 경로를 따로(`product.view`), 공개 경로는 세션을 읽지 않음, 모두 `no-store` | Q22 「공개 API 캐시 없음」, `MediaController` 의 「세션·권한을 읽지 않는다」(R-13). 공개 사진의 `no-store` 는 3-B 스펙 전에 다시 묻는다(R-22) |
| 원문 D15 4.3-2: `/api/admin/**` 전부 IP 한도 | 관리 썸네일 GET 하나는 세지 않는다(날 URI 정확 일치·GET) | 목록 한 쪽이 51요청이라 두 번 열면 429(A2-14, R-20) |
| 원문 A-503 조합 수 상한: 곱 500 만 | 곱 500 + 상품당 조합 행 2,000 | 조합을 지우지 않아 이름 바꾸기마다 쌓인다(R-21) |
| 원문 A-502 GET 은 `product.manage` | 읽기 셋은 `product.view` | R-11 |
| 원문 30 「그룹명 변경 시 같은 트랜잭션에서 조합 키를 함께 갱신」 | 빼고 더하기 — 옛 조합 판매 중지, 새 조합 재고 0(원문 코드 `SetOptions` 와 같다) | 통째 교체 API 는 이름 바꾸기를 가를 수 없다(R-4) |
| 원문 그룹 수 상한 없음 | 3개 | R-3 |
| 원문 A-503 재고 버전(선택 칸 낙관적 잠금 — 보내면 화면 재고 ≠ 현재일 때 409, `product_admin.go:190-194`·`19-screen-io.md:3374`·`:3415`) | 없음 — 동시 증감은 합산. 화면은 연결 실패·5xx 뒤 다시 읽고 조정 칸을 비운다 | 개요 3-A2 완료 기준 ②. 사용자 확인 전 Ruling(R-6) |
| 원문 `base_price + price_delta >= 0` 은 주문 때만 | 상품·조합 저장 때도(판매 중 조합만), 상한도 | R-2 |
| 원문 옵션 없는 `{}` 조합은 옵션 저장 때 | 상품 만들 때 | R-7 — 원문은 「조합이 없어 아무것도 팔 수 없었다」(`SetOptions` 주석, 확인) |
| 원문 `EditVariants` 는 곱 밖 조합의 판매 재개를 막지 않는다 | 422 | R-5 |
| 원문 A-503 「판매 중지」 칸은 비어 있으면 판매 중 | `hidden` 필수(빠지면 422), `category_ids` 도 필수 | R-19 |
| 원문 A-501 쪽 20 | 50 | 이 저장소 관리 목록 관례(R-14) |
| 원문 「절대값 필드 포함 — 422 + 남김」, 「업로드 4중 검증 실패 — 남김」 | 422·415·413 등 거절은 남기지 않음 | 이 저장소 관례(3-A1 6절) |
| 원문 15 7절은 상품의 「가격 변경」·「재고 수기 변경」만 적는다 | 상품·조합·옵션·사진의 성공을 모두 남기고, 가격·재고 칸을 싣는 셋만 같은 트랜잭션 | 원문 19 A-502 「저장·삭제 성공 — 남김」, CQ13 (가)(R-10) |
| 개요 1.3 `search_tsv` | `search_vector` | V14 와 같은 이름 |
| 원문 `RequestSizeLimit` 격(64 MiB, multipart 여러 장) | 정확 일치 10 MiB, 한 요청 한 장 | 1-C3 관례, multipart 꺼짐 |

---

## 12. 승인 전 해석 목록(Ruling 후보)

| # | 해석 | 이유 | 바꾸면 |
|---|---|---|---|
| R-1 | 금액 칸은 `BigDecimal` → `intValueExact`. `1000.0`·`1e3` 처럼 값이 정수인 숫자는 받는다. JSON 문자열 `"1000"` 을 받는지는 Jackson 3 기본값에 달렸고 시험이 고정한다(13절) | 관리자가 정하는 값이고 범위·정수·단가 검사는 같다. P-408 의 엄격 파싱(CQ6)은 콜백 금액 대조라 다른 자리다 | 엄격하게 하려면 원시 토큰을 보는 역직렬화기 하나 |
| R-2 | 단가 불변식 `0 ≤ base + delta ≤ 20억` 을 판매 중 조합에 대해 상품·조합 저장 때 본다 | 팔 수 없는 조합이 공개되지 않는다. 판매 중지 조합은 다시 열 때 본다 | 빼면 3-C 주문 때만 걸린다(원문) |
| R-3 | 옵션 그룹은 상품당 3개까지 | 조합 표 열이 그룹 수만큼 는다. 국내 오픈마켓의 조합형 옵션이 흔히 3개다(추정). 원문에는 없다 | 상수 하나·시험 값 하나 |
| R-4 | 옵션 저장은 통째 교체이고, 그룹 이름·값 바꾸기는 빼고 더하기다. 옛 조합의 재고는 거기 남고 새 조합은 0 이다 | 원문 코드와 같다. 이름 바꾸기를 가르려면 그룹 id 를 주고받아야 한다 | 그룹 id·이름 바꾸기 경로 하나와 같은 트랜잭션의 키 갱신 |
| R-5 | 곱 밖 조합은 판매를 다시 열 수 없다(422). 재고·SKU 는 고칠 수 있다 | 옵션 정의에 없는 선택지가 공개 화면에 생기지 않게 | 빼면 원문과 같다 |
| R-6 | **사용자 확인 전 Ruling.** 재고는 증감만이다. 절대값 칸은 422 이고(값이 `null` 이어도), 낙관적 잠금은 두지 않는다 — 원문 A-503 의 「(또는) 재고 버전」 선택 칸(`19-screen-io.md:3374`, `product_admin.go:190-194`)과 다르다. 대가 둘: ① 응답이 유실된 뒤 같은 조정을 다시 저장하면 두 번 반영된다(+5 → +10). 화면이 연결 실패·5xx 뒤 상세를 다시 읽고 조정 칸을 비워 이 길을 줄인다(5.4, P3A2-22). ② 두 관리자가 같은 상품을 열어 두면, 늦게 저장한 옛 화면의 행이 `price_delta`·`hidden`·SKU·바코드를 통째로 보내 다른 관리자의 가격·판매 중지를 되돌린다. **②는 막지 않는다** | 동시 두 증감 합산(개요 ②). 화면은 저장 뒤 새로 읽어 실제 재고를 보인다 | 대안: 행마다 선택 칸 `expected_stock`(또는 조합 `updated_at`)을 받아 다르면 409 「다른 변경이 먼저 반영됐습니다. 새로고침 후 다시 시도하세요」(원문 문구, `:3415`). 칸을 보내지 않는 요청끼리는 합산된다. 화면이 늘 보내면 ①②가 막히고 동시 증감 하나가 409 다 |
| R-7 | `{}` 조합을 상품 만들 때 같은 트랜잭션에서 만든다 | 상품은 늘 조합이 하나 이상이다. 단일 상품은 옵션 칸을 거치지 않는다 | 원문처럼 옵션 저장 때 |
| R-8 | 상품 만들기 본문에 `is_visible` 이 없다 — 새 상품은 늘 숨김 | 원문 30 fail-closed. 공개는 고치기에서 | 칸 하나 |
| R-9 | 상품 주소는 `Slug.error`(예약어 포함·100자)이고 바꿀 수 있다. 카테고리(못 바꿈)와 다르다 | 원문 코드가 바꾼다. 아직 공개 상품 화면이 없다 | 못 바꾸게 하려면 고치기 레코드에서 칸을 뺀다 |
| R-10 | 같은 트랜잭션 기록은 가격·재고 칸을 싣는 셋(만들기·고치기·조합 저장)이다. 요약에 가격·재고 숫자는 싣고, 설명·SKU·바코드 값은 싣지 않는다. 조합마다 한 행이다 | CQ13 (가)의 「가격·재고 수기」, 원문 15 7절 「그때 얼마였나」, `summary` 2,000자 | 모두 같은 트랜잭션으로 하면 「나머지는 지금처럼」(CQ13)을 넓힌다 |
| R-11 | 읽기 셋(목록·상세·관리 썸네일)은 `product.view`, 쓰기 일곱은 `product.manage` 하나다. `product.view` 없이 `product.manage` 만 준 역할은 상품 메뉴가 없고, 새 상품·카테고리 화면에 안내 한 줄이 있다(5.3) | 원문 15 2.2 의 `product.view`(A-501). 원문 A-502 GET 은 manage 였다 | 상세를 manage 로 두면 view 역할은 목록만 본다 |
| R-12 | 사진은 순서 바꾸기·대표 지정이 없다(첫 장이 대표). 원본 이름을 받지 않는다 | 원문 13 A-502 그대로. 본문이 파일 바이트다 | `sort_order` 칸과 경로 하나 |
| R-13 | 숨긴 상품 미리보기는 관리 썸네일 경로(`product.view`)다. 공개 경로는 세션을 읽지 않는다. 모두 `no-store` | 공개 처리기 안의 권한 갈래를 없앤다. Q22 | 원문처럼 공개 경로가 세션을 읽는다 |
| R-14 | 관리 목록은 50행, `created_at DESC`, 카테고리 필터 없음, 이름·주소 부분 일치 검색 | 이 저장소 관리 목록 관례. 원문 A-501 에 필터·검색이 없다 | 필터 칸 하나 |
| R-15 | 상품 지우기는 지금 물리 삭제다. 주문된 상품의 409 는 3-C 가 더한다 | `order_items` 가 없어 그 갈래를 Red 로 만들 수 없다 | — |
| R-16 | 상품 사진 폴더는 `products/`(사진 `media/`·첨부 `attachments/` 와 다른 갈래) | 표마다 CHECK·서빙이 달라 섞이지 않게 | `media/` 를 함께 쓰면 CHECK 하나 |
| R-17 | cms 에서도 `product.view` 가 `/api/me` 의 `can`·A-403 목록에 보인다. cms INFO 줄에 두 키 | 3-A1 R-17 과 같다 | — |
| R-18 | 설명은 평문이고, 탭·줄바꿈만 제어 문자로 허용한다(댓글 본문 규칙) | 원문 `nl2br`. 정화기·편집기를 들이지 않는다 | 서식이 필요하면 1-C2 편집기 + `RichText` |
| R-19 | 조합 저장의 `hidden` 과 상품 저장의 `category_ids` 는 필수다(빠지면 422). 원문은 빠진 `hidden` 을 판매 중으로 읽는다. 상품 고치기의 `is_visible` 은 빠지면 숨김이다(닫히는 쪽) | 빠진 칸이 판매 중지한 조합을 다시 열거나 카테고리 집합을 비우지 않게 — 모두 닫히는 쪽 | 원문처럼 하면 `hidden` 기본값 한 줄 |

| R-20 | 관리 썸네일 GET 하나를 관리자 IP 한도 셈에서 뺀다. 날 URI 정확 일치·GET 만이고, 인증·`product.view` 는 그대로다 | 목록 한 쪽 51요청 + `no-store` → 두 번 열면 관리 화면 전체 429(A2-14) | 목록에서 썸네일을 빼거나, 쪽 20 + 썸네일 캐시(Q22 를 바꾼다) |
| R-21 | 상품당 조합 행 총수 2,000(넘으면 옵션 저장 422, 전부 되돌림) | 조합을 지우지 않아 그룹 이름을 바꿀 때마다 최대 500행이 쌓인다 | 상수 하나. 3-C 에서 「주문이 가리키지 않는 판매 중지 조합 지우기」를 더하면 올린다 |
| R-22 | 공개 상품 사진도 `no-store` 다(Q22). 3-B 스펙 전에 사용자에게 다시 묻는다 | 3-A2 에는 공개 상품 화면이 없어 영향이 없다. 3-B 의 공개 목록은 썸네일을 매번 다시 받는다 | 공개 상품 사진만 `public, max-age=…` — 숨김으로 바꾼 뒤에도 캐시가 그 시간만큼 내준다 |

**최종 보고 항목**(주 세션이 사용자에게 올린다): R-3(그룹 3개), R-4(이름을 바꾸면 재고가 옛 조합에 남는다), R-6(낙관적 잠금 없음 — 원문 선택 칸과 다르다. 대가 ①②, 대안 `expected_stock`), R-10(작업 로그에 가격·재고 숫자), R-13(숨긴 상품 미리보기 경로), R-22(공개 상품 사진 `no-store` — 3-B 스펙 전에 다시 묻는다, 독립 검토 I-8).

---

## 13. 확인 못 한 것·구현 때 확인

- **Jackson 3 의 숫자 받기**: `BigDecimal` 칸이 JSON 문자열 `"1000"`·`1e3`·`1000.0` 을 어떻게 받는지 미확인이다. 스칼라 강제 변환의 기본값을 이 판에서 보지 않았다. P3A2-3 이 실제 동작을 고정한다. 문자열이 받혀도 값 검사는 같다(R-1). 판·API 는 구현 때 context7 로 확인한다(CLAUDE.md).
  - 결과(3-A2): `1000.0`·`1e3` 은 201(1000 저장), JSON 문자열 `"1000"` 도 201 — Jackson 3 의 기본 스칼라 강제 변환이 받는다. `1e400` 은 422 「정수로 입력하세요」(Task A-2 실측). 값 검사는 같다(R-1)
- **`ORDER BY id FOR NO KEY UPDATE` 의 잠금 차례**: 행을 정렬한 뒤 그 차례로 잠근다고 추정한다(이 저장소의 「id 순 FOR UPDATE」 관례 — 개요 3.1). 공식 문서로 확인하지 않았다. P3A2-13 이 같은 상품의 쓰기가 상품 행에서 먼저 줄을 서는 것을 보므로, 조합 차례가 틀려도 같은 상품 안에서는 교착하지 않는다.
  - 결과(3-A2): 정렬한 차례로 잠근다(Task A-3 실측 — A 가 큰 id 를 쥔 동안 B 의 정렬 잠금이 기다릴 때 C 가 작은 id 를 `NOWAIT` 로 잡으면 55P03, 계획의 `LockRows` 가 `Sort` 위다). 실측은 임시 시험으로 보고 지웠다
- **PostgreSQL 제약 동작(추정 — P3A2-1 이 고정)**: ① `jsonb` UNIQUE 가 키 순서를 무시한다. ② 보통 UNIQUE 가 NULL 여럿을 받는다. ③ `product_categories ... RESTRICT` 위반의 SQLState 가 `23001` 이다(3-A1 의 `categories` 실측과 같을 것). ④ `CASE` 로 감싼 `jsonb_array_length` CHECK 가 객체 값에 오류가 아니라 23514 를 낸다.
  - 결과(3-A2): ①②④ 는 추정대로다. ③ 은 `23001`(`product_categories_category_fkey`)이다(`MigrationTest` 「V21_…」, Task A-1 실측)
- **같은 트랜잭션 기록의 예외 길**: `TransactionTemplate` 안에서 `JdbcClient` 가 같은 연결을 쓴다고 추정한다(3-A1 의 카테고리 쓰기가 이미 그 꼴이다). 기록 실패 뒤 되돌림은 P3A2-12 가 본다. 지금의 `record` 를 트랜잭션 안에서 부르면 예외를 삼킨 뒤 커밋이 실패한 트랜잭션을 만난다. 그때 pgjdbc 가 어떻게 하는지는 미확인이고, 이 스펙은 그 길을 쓰지 않는다.
  - 결과(3-A2): 같은 연결이다 — 기록 실패(시험 트리거, ERROR 줄의 SQLState `P0001`)면 500 이고 기본가·재고·차액이 그대로이며 출력에 이메일이 0회다(P3A2-12). 트랜잭션 안의 `record` 길은 쓰지 않았다
- **`PhotoStore` 콜백이 자리를 쥔 채 상품 행을 기다리는 시간**: 재지 않았다. 상품 행을 쥐는 트랜잭션은 모두 짧다고 본다(추정).
  - 결과(3-A2): 재지 않았다(그대로 추정)
- **iOS 숫자 자판의 빼기**: 추정이다(5.5). E2E 는 데스크톱 Chromium 이라 보지 못한다.
  - 결과(3-A2): 확인하지 않았다. 음수 칸(가격 차액·재고 조정)에는 `inputMode` 를 두지 않았다
- **react-hook-form 의 배열 칸(`useFieldArray`)**: 이 저장소에서 쓰는 곳을 찾지 못했다. 쓸지는 구현 때 판과 API 를 context7 로 확인하고 정한다. 쓰지 않으면 행 상태를 `useState` 로 둔다.
  - 결과(3-A2): `useFieldArray` 는 쓰지 않았다. 옵션 칸은 `useState` 행 목록, 조합 표는 react-hook-form 의 레코드 칸 `variants.<id>.<칸>`(서버 422 키와 같은 이름 — 그 칸 옆에 보이고 초점이 간다)이다
- **묶음 크기**: 5.5 의 +25 kB 는 줄 수에 기댄 추정이다. P3A2-24 가 잰다.
  - 결과(3-A2): `shop` 은 5.55 → 25.48 kB(+19.93 kB)로 추정 +25 kB 보다 작다. `AdminGate` +0.64 kB(P3A2-24)
- 원문 `options_integration_test.go` 등 원문 시험은 읽지 않았다. 원문 동작은 `product_admin.go`·`image.go`·`amount.go`·`stock.go`·`queries/product_admin.sql` 의 코드와 주석으로만 봤다.
- **`JsonNode` 숨긴 칸의 `null`**: Jackson 3 이 `JsonNode` 칸의 JSON `null` 을 `NullNode` 로, 빠진 칸을 Java `null` 로 주는지는 추정이다(A2-3). P3A2-10 의 `"stock": null` 이 고정한다. 둘이 같게 오면 조합 행을 `JsonNode` 로 받아 `has("stock")` 을 본다. 구현 때 context7 로 확인한다.
  - 결과(3-A2): 추정대로다 — 명시 `null` 은 `NullNode`, 빠짐은 Java `null`(`"stock": null` 422, 빠짐 204, Task A-3). 행을 `JsonNode` 로 받는 대안은 쓰지 않았다
- **`ON CONFLICT DO NOTHING` 이 다른 트랜잭션의 행 잠금(`FOR UPDATE`)을 기다리지 않는다**: 추정이다(A2-5). P3A2-4 의 경쟁 시험이 고정한다.
  - 결과(3-A2): 추정대로다 — 다른 연결이 `FOR UPDATE` 로 쥔 같은 연결 행을 기다리지 않고 5초 안에 204, 카테고리 지우기는 그 행에서 기다린 뒤 409(P3A2-4, Task A-2)
- **카테고리 연결 교체의 교착**: 옛 꼴(전부 지우고 넣기)이 A-509 지우기와 교착한다는 것은 추정이다(독립 검토 I-7). 새 꼴이 그대로인 연결의 잠금을 기다리지 않는다는 것만 시험한다.
  - 결과(3-A2): 옛 꼴의 교착은 재현하지 않았다(그대로 추정). 새 꼴은 P3A2-4 가 본다

---

## 14. 독립 검토 반영(2026-12-11)

검토의 각 항목을 `파일:줄` 로 확인한 뒤 처분했다. 판정은 주 세션이 내렸다.

| 항목 | 확인 | 처분 |
|---|---|---|
| C-1 관리 썸네일 51요청이 관리자 IP 한도(분당 60)에 걸린다 | `RateLimitProperties.java:9`(60), `AdminRateLimitFilter.java:34-49`(`/api/admin/**` 전부 셈) | 그 GET 한 경로만 날 URI 정확 일치로 셈에서 뺀다. 쪽 50 유지(A2-14, R-20, P3A2-26, V12·V13, 7절 2.8·위협 행, 11절 행) |
| I-2 `product.view` 편집 화면이 카테고리 GET(`product.manage`)에 막힌다 | `CategoriesController.java:135-136` | 상세에 전체 카테고리(`CategoryItem`)를 싣는다. 카테고리 GET 권한은 그대로. 질의 여섯(A2-12, 3절, P3A2-5·21, 7.1) |
| I-3 단가 불변식 ③ — 고치기가 잠금 없이 읽으면 깨진다 | 2.1 3(잠금은 있었으나 시험·변이가 없었다) | 「잠금 뒤에 읽는다」를 A2-1·2.1 에 못 박고, P3A2-13 에 고치기와 두 저장 경쟁 시험, V11 |
| I-4 `stock_delta` 의 형이 없다 | 2.3 1 | `BigDecimal` → `intValueExact`, `1.5`·`1e400`·`"stock": null`·`"stock_delta": null` 시험(A2-3, 2.3, P3A2-10) |
| I-5 낙관적 잠금을 뺀 손실 둘 | `product_admin.go:190-194`(선택 칸), `19-screen-io.md:3374`·`:3415` | 잠금은 넣지 않는다. 연결 실패·5xx 뒤 다시 읽고 조정 칸 비우기(5.4, P3A2-22). R-6 을 대가 ①②·대안과 함께 사용자 확인 전 Ruling 으로(12절, 11절 행). **5xx 를 넣은 것은 주 세션 판정(「연결 실패 뒤」) 밖이다 — 확인 필요**(프록시 502·504 는 커밋 뒤에도 난다. 계획 해석 9 Ruling 후보 1) |
| I-2 의 칸 | — | 판정은 「id·이름·parent_id」였다. 같은 패키지의 `CategoryItem` 을 다시 써서 `slug`·`sort_order` 가 따라온다(공개 값, 화면 `tree` 의 형과 같다) — 확인 필요 |
| I-6 조합 삭제 길이 없어 행이 쌓인다 | A2-2 ②~④ | 상품당 2,000 상한, 넘으면 422·전부 되돌림, `ponytail:`(A2-2, 2.2 7, R-21, P3A2-9) |
| I-7 카테고리 연결 전부 지우고 넣기가 A-509 지우기와 교착할 수 있다 | `CategoriesController.java:225-231` | 빠진 것만 DELETE(`<> ALL(?)`)·새 것만 `ON CONFLICT DO NOTHING`, 경쟁 시험 하나(A2-5, 2.1 3, P3A2-4) |
| I-8 공개 상품 사진 `no-store` 의 3-B 대역폭 | 개요 4.1 Q22 | 3-A2 는 Q22 그대로. 3-B 스펙 전에 사용자에게 다시 묻는다(A2-6, R-22, 10·11절, 최종 보고 항목) |
| M-9 `product.manage` 만 가진 역할 | R-11 | 편집 화면 perm 은 `product.view` 유지. 새 상품·카테고리 화면 안내 한 줄, 201 뒤 편집으로 가지 않음(5.3, P3A2-21) |
| M-10 SKU 맞바꾸기 | 2.3 5(행마다 UPDATE) | 409 이고 요청 전체가 되돌아간다고 명시, 시험(A2-4, P3A2-10) |
| M-11 곱 밖 조합 라벨 | 5.4 | 키의 UTF-16 코드 단위 순(A2-2, 5.4, P3A2-22) |
| M-12 숨긴 상품 404 의 범위·관리 썸네일 권한 변이 | 2.4 | 본 사진·썸네일 두 질의 모두, V2 를 둘 각각, V12 추가(A2-6, 2.4, P3A2-16) |
| M-13 `serve` 이동·`store` 반환형 | `MediaController.java:47`(정규화), `PhotoStore.java:85`(정규화 없음) | 생성자에서 한 번 정규화, `Stored`·`Consumer<Stored>` 시그니처, 칸 이름 `slot` 유지(A2-6) |
| M-14 옵션 이름·값 정규화 | `SiteName.java:13-16`(`\p{Cf}` 는 막지 않음) | NFC 한 줄, 섞인 영폭 문자는 받아들인다(A2-2, 2.2 1, P3A2-8) |
| M-15 A-1 Task 가 크다 | 9절 | 「V21·권한·읽기」와 「상품 쓰기」로 갈라 Task 여섯. 경로를 더하는 Task 마다 OpenAPI 를 맞춘다(9절, A2-10, P3A2-7) |
