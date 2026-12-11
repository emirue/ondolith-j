# Phase 3-B 설계 — 공개 상품 화면·장바구니

작성 2026-12-12, 스펙 담당(역할 에이전트). **사용자 확인 전.** 브랜치 `feat/phase3b-storefront`(main `1792864`). 원문 ondolith(`~/projects/emirue/ondolith`, `1e16a43`)는 읽기만 했다.

- **결정의 정본**: `docs/decisions.md` 「Phase 3 커머스 — 기획 결정 (2026-12-10)」이다. 채택한 추천안을 뒤집지 않는다. 이 단계에 닿는 것은 다음이다.
  - CQ3 (가) — 비회원 상태는 상태를 만드는 POST 에서만 세션을 만든다. 사용자 정보가 없는 세션을 무효화하는 코드를 고친다(사용자 확인 전)
  - CQ6 (가) — 금액은 `integer` 정수 원, 계산은 `long`·넘침 검사, 합계 상한
  - CQ12 (가) — 쇼핑몰 공개 화면은 lazy 트리 하나, cms 공개 JS 에 표지가 없다
  - CQ16 (가) — 상위 카테고리 목록에 자손 상품
  - Q22 — 공개 API 캐시 없음. 3-A2 R-22 가 상품 사진의 `no-store` 를 「3-B 스펙 전에 다시 묻는다」로 넘겼다(B-14)
  - 잠금 순서 `orders → products(한 행) → product_variants(id 순) → order_items → payments`(3-A2 A2-8)
- **범위·위험의 출처**: 개요 `2026-12-10-phase3-commerce-overview.md` 의 3-B 절(251~257행), 2.0 제약 4·10, 4.5 위험 11, 1.2 의 P-301~P-305·P-401~P-404 행, 1.3 의 `carts`·`cart_items` 행, 5.2 「1회 담기 수량 상한」 행.
- **뼈대**: 3-A1·3-A2 위에 쌓는다 — `CommerceModule`·`checkCommerce`·V20·V21·`Money`·`Options`·공개 사진 서빙 둘·관리자 `shop` chunk(「Phase 3-A2 구현 결과」·「독립 최종 검토」).
- **기능 상세의 단일 출처**: 원문 `docs/` 다. 원문과 같은 것은 문서 이름·절만 적는다.
- **표기**: 「확인」은 이 작업에서 파일·코드를 직접 연 사실이다(`파일:줄`). 「추정」은 보지 않은 판단이다. 실측이 필요한 가정은 8절에 모았다.
- **이 작업은 문서만 썼다.** 코드·빌드·시험·Docker 는 돌리지 않았다. 측정 Task 는 두지 않는다(Phase 3 끝에 한 번 — 개요 6절).
- 번호: 완료 기준 `P3B-n`, 결정 `B-n`, 승인 전 해석 `R-n`, 변이 `V-n`. Task 는 `Task 1~5` 다(결정 번호와 섞이지 않게 글자를 붙이지 않는다).

---

## 0. 목표·범위

### 0.1 목표

이 단계가 끝나면 다음이 성립한다.

- shop 사이트 방문자가 공개 상품을 카테고리(자손 포함)·검색어로 찾는다. 상세에서 옵션을 골라 장바구니에 담는다(P-301~P-305).
- 장바구니의 주인은 회원이면 `user_id`, 비회원이면 세션 속성의 별도 난수 키다. 익명 GET 은 세션을 만들지 않는다. 세션은 **성공한 비회원 담기**에서만 생긴다(CQ3).
- 장바구니 보기는 늘 현재 단가로 셈한다. 가격은 어디에도 저장하지 않는다(P-402).
- 로그인하면 비회원 장바구니가 회원 장바구니에 합쳐지고, 비회원 쪽은 사라진다(원문 50).
- 남의 장바구니 줄을 고치거나 빼면 404 다. 판정은 SQL 술어다(P-403·P-404).
- cms 사이트 방문자는 쇼핑몰 코드를 받지 않는다(CQ12, 개요 ⑤).

### 0.2 범위

| 항목 | 이 단계가 만드는 것 |
|---|---|
| P-301·P-302·P-305 | 공개 목록 API 하나(카테고리·검색어·정렬·쪽). 화면은 `/shop`·`/shop/c/:slug`·`/shop?q=` |
| P-303·P-304 | 상세 API(옵션·판매 중 조합·사진). 화면은 `/shop/p/:slug`. P-304 는 상세 응답에 흡수한다(부록 B) |
| P-401~P-404 + 비우기 | 장바구니 API 다섯, 화면 `/cart` |
| FR-603 | 비회원 장바구니(세션 키), 로그인 병합, 비회원 장바구니 정리 작업 |
| FR-614 | 공개 상품 검색(`SearchTerms` 재사용) |
| FR-615 나머지 | 공개 카테고리 목록, 상위 카테고리에 자손 상품 |
| 코어 | `SessionContextRepository` 판정 좁히기, `LoginController` 의 로그인 이벤트 한 줄과 이벤트 레코드, `SearchTerms` 공개, `RateLimitProperties` 칸 하나 |
| 데이터 | `V22__carts.sql` — `carts`·`cart_items` |

### 0.3 범위 밖 — 이 단계는 만들지 않는다

- **주문·재고 차감·약관·배송비**(3-C). 장바구니 화면의 「주문하기」와 배송비 줄도 3-C 가 더한다. **결제**(3-D 이후). **비회원 주문 조회**(3-F).
- **쿠폰·적립금·위시리스트·재입고 알림·상품 리뷰·Q&A**(원문 50 「제외」, 개요 1.6).
- 상품 메타·OG·JSON-LD·sitemap(Phase 4 — D-2 ①, 사용자 답 Q2).
- 공개 GET 의 요청 한도. 게시판 공개 목록·검색처럼 Phase 4 의 IP 한도가 잇는다(`SearchController` 의 `ponytail:`, 확인).
- 공개 머리글의 장바구니 배지. 진입 메뉴는 운영자가 1-C4 메뉴에 `/shop`·`/cart` 를 단다(R-15).
- 메모리 측정(Phase 3 끝).

### 0.4 결정 → 절

| 결정 | 요지 | 이 스펙 |
|---|---|---|
| CQ3 (가) | 상태를 만드는 POST 에서만 세션. 사용자 정보 없는 세션 무효화를 고친다 | B-7·B-8·B-12·B-13. 세션은 「성공한 비회원 담기」 한 자리에서만 생긴다 |
| CQ6 (가) | 정수 원, `long`, 합계 상한 | B-11. 판매하지 않는 줄은 합계에서 뺀다 |
| CQ12 (가) | 쇼핑몰 공개 화면은 lazy 트리 하나, 표지 E2E | B-15, P3B-23 |
| CQ16 (가) | 상위 카테고리에 자손 상품 | B-2 |
| Q22 | 공개 API 캐시 없음 | B-14 — 사진 `no-store` 유지가 기본, 사용자 확인 전 |
| 잠금 순서 | 3-A2 A2-8 | B-17 — 장바구니 행이 따로 줄을 선다 |

---

## 1. 결정(번호·근거·거부한 대안)

| # | 결정 | 근거 | 거부한 대안 |
|---|---|---|---|
| **B-1** | **경로·표지·패키지.** 공개 API 는 모두 `/api/shop/**` 이고 처리기마다 `@PublicApi` 다. 상품 읽기 셋(목록·상세·카테고리)은 `commerce.catalog.StorefrontController` 에 둔다. 장바구니 다섯은 `commerce.cart.CartController`, 로그인 병합은 `commerce.cart.CartMerge`, 정리 작업은 `commerce.cart.CartSweep` 에 둔다. `Options` 의 `label`·`OptionGroup` 을 public 으로 한다 — `cart` 패키지가 줄 라벨에 쓴다. 코어 변경은 넷뿐이다: `SessionContextRepository` 판정(B-7), `LoginController` 의 이벤트 한 줄과 레코드 `auth/LoginSucceeded`(B-12), `SearchTerms` 공개(B-3), `RateLimitProperties` 칸 하나(B-8). 장바구니는 공개 처리기이고, 주인은 SQL 술어가 가른다(B-10) | `checkCommerce` 는 commerce 처리기를 `/api/shop`·`/api/admin/shop` 아래에만 허용한다(`GuardCheck.java:193-214`, 확인). 코어 → commerce import 는 `Launcher` 하나다(`GatingTest` 「P3A1_3_코어에서_commerce_를_import_하는_파일은_Launcher_하나다」, 확인). 원문 P-401 은 「공개 SC-2」, P-402 는 SC-1, P-403·P-404 는 「본인 SC-3」이다(원문 19, 확인) | `/api/cart` — 기동 점검이 멈춘다. 장바구니를 `@SignedIn` 으로 — 비회원 장바구니(FR-603)를 버린다 |
| **B-2** | **공개 목록 하나가 P-301·P-302·P-305 를 받는다.** `GET /api/shop/products?category=<slug>&q=<검색어>&sort=<new·price·price_desc·name>&page=<1~100>` 이다. 셋 다 쓸 수 있다(카테고리 안 검색). 한 쪽은 20개다. `LIMIT 21` 로 `has_next` 를 알고, 총수는 세지 않는다. `page` 가 정수가 아니거나 1~100 밖이면 422 `errors.page`, `sort` 가 허용 목록 밖이면 422 `errors.sort` 다. 행 칸은 다음이다: `id`, `slug`, `name`, `price`, `price_varies`, `sold_out`, `image_id`. `price` 는 판매 중 조합의 최저 단가이고, 판매 중 조합이 없으면 `null` 이다(화면은 「판매 준비 중」). `price_varies` 는 판매 중 조합의 단가가 둘 이상인지다. `sold_out` 은 「판매 중이면서 재고 > 0 인 조합이 없다」이다. `image_id` 는 첫 장이고 없으면 `null` 이다. 정렬은 넷이다: `new` 는 `created_at DESC, id`(기본), `price` 는 최저 단가 오름차순 `NULLS LAST, id`, `price_desc` 는 내림차순 `NULLS LAST, id`, `name` 은 `name, id` 다. 정렬·자르기는 안쪽 질의가 하고, 대표 사진은 바깥에서 고른 21행에만 붙인다(원문 꼴). 단가 식은 `p.base_price::bigint + v.price_delta` 다. **`p.is_visible` 술어는 SQL 안에 있다** — 숨긴 상품은 DB 밖으로 나오지 않는다. 카테고리가 있으면 그 slug 의 행을 먼저 읽는다. 없으면 404 이고, 있으면 `WITH RECURSIVE … UNION` 으로 자손까지 모은다. `UNION` 은 같은 행을 버리므로 순환이 끼어도 끝난다. 응답에 `category: {id, name, slug}` 또는 `null` 을 싣는다. **질의 수는 카테고리가 없으면 1, 있으면 2 다.** 상품·조합·사진 수와 무관하다(NFR-105, 개요 ⑥) | 원문 12 P-301 「노출 상품만, 한 쪽 20개, 전체 건수는 세지 않고 한 행 더 읽어 다음 쪽을 안다, 쪽 번호는 100쪽에서 접는다」(197~200행, 확인). 원문 `store.go` 의 정렬 허용 목록 `"" new price price_desc name`(78~80행, 확인), `queries/store.sql` `ListProducts` 의 LATERAL 꼴(조합 요약·대표 사진, 확인). CQ16 (가)와 원문 12 「자손 카테고리의 상품까지」(확인). `products.search_vector` 와 GIN 은 V21 에 있다 | 원문처럼 기본가로 가격 정렬 — 화면은 최저 단가를 보이는데 차례가 어긋난다(R-9). 검색을 따로 둔 API — 같은 술어가 두 벌이 된다(R-11). 총수 세기 — 화면이 쓰지 않는다 |
| **B-3** | **공개 검색의 비용.** `q` 가 있으면 `SearchTerms.tsquery` 로 tsquery 글자를 만든다(낱말 10개·낱말당 50자·접두·연산자 벗기기). 술어는 `p.search_vector @@ to_tsquery('simple', ?)` 다. 낱말이 없으면(빈 값·공백·연산자만) 422 `errors.q` 「검색어를 입력하세요」 — 게시판 검색과 같은 문구다. 정렬은 `sort` 를 그대로 쓰고 `ts_rank` 는 없다. 건수가 없고 쪽은 100까지라 `OFFSET` 은 1,980 이하다. `SearchTerms` 클래스와 `tsquery` 를 public 으로 한다(`board` 패키지 그대로). `SearchTerms.MATCH` 는 쓰지 않는다 — 게시판 질의의 별칭에 묶인 글자다 | `SearchTerms` 는 package-private 이다(`SearchTerms.java:19`·`:40`, 확인). `MATCH` 는 `p.search_vector` 를 박아 둔 글자다(`:30`, 확인). 게시판 검색은 요청 한도가 없다(`SearchController` 의 `ponytail:`, 확인). Phase 2 끝 측정은 구절 검색을 가장 비싸게 봤다(개요 3-B 위험) — 건수를 세지 않으면 그 몫(10,001행 세기)이 없다 | 원문 `SearchProducts` 의 `ts_rank` 순 — 맞는 행 전부의 순위를 셈한다(확인). `SearchTerms` 를 `shared` 로 옮기기 — 게시판 파일·시험을 건드린다 |
| **B-4** | **상세(P-303·P-304).** `GET /api/shop/products/{slug}` 이다. 질의는 넷이다(상품·옵션·판매 중 조합·사진). 상품이 없거나 숨김이면 같은 몸의 404 다. 응답 칸은 다음이다: `id`, `slug`, `name`, `description`(평문), `options:[{name, values}]`(그룹 차례), `variants:[{id, option_values, price, stock}]`, `images:[{id, width, height}]`(올린 차례, 첫 장이 대표). `variants` 는 **판매 중 조합만**이다. `price` 는 기본가 + 차액이다 — 판매 중 조합은 단가 불변식 안이다(A2-1 ③). **`stock` 은 재고 수다**(R-1 — 원문 P-304 「재고 N개」 그대로). 판매 중 조합은 곱 안에만 있다(A2-12 의 R-5). 그래서 화면은 `options` 로 선택지를 그리고 `variants` 에서 조합을 찾는다. 목록·상세·카테고리 처리기는 `Actor` 를 받지 않는다 — 세션을 읽지 않는다 | 원문 `variant.html` 「재고 {{.Stock}}개」·「품절」(확인), 원문 19 P-304 를 상세 응답으로 흡수(부록 B, 확인). 원문 `product.html` 「조합이 없으면 판매 준비 중입니다」(확인). 공개 API 가 권한을 읽지 않는 것은 1-A 의 시험이 지키는 성질이다(`RevocationTest` 「공개_API_는_권한을_읽지_않는다」, 확인) | 재고 유무만 내기 — 담기 422 문구(원문 「남은 수량 N개」)와 장바구니 수량 칸이 같은 정보를 다시 낸다. 한 정책으로 맞추면 화면의 쓸모가 준다(R-1) |
| **B-5** | **공개 카테고리.** `GET /api/shop/categories` 는 A-509 목록과 같은 SQL·같은 레코드(`CategoryItem` — `id, name, slug, parent_id, sort_order`)다. 질의 하나이고 전부 낸다. 카테고리에는 노출 칸이 없다. 화면이 트리를 그린다 | V20 에 노출 칸이 없다(`V20__categories.sql`, 확인). `CategoryItem` 레코드(`CategoriesController.java:61`, 확인) | 목록 응답에 트리 싣기 — 쪽마다 같은 트리를 다시 받는다 |
| **B-6** | **V22 `carts`·`cart_items`.** 4절 SQL 이다. 주인은 정확히 하나다(`CHECK ((user_id IS NULL) <> (guest_key IS NULL))`). 회원당 하나·비회원 키당 하나는 **보통 UNIQUE** 다(R-13). 비회원 키는 16~128자 CHECK 다. `UNIQUE (cart_id, variant_id)` 가 같은 조합 재담기를 한 행으로 강제한다. 수량 CHECK 는 1~999 다. **가격 칼럼이 없다.** FK 는 모두 CASCADE 다: `carts.user_id → users`, `cart_items.cart_id → carts`, `cart_items.variant_id → product_variants`. 조합 FK 를 찾는 색인 `cart_items (variant_id)` 를 둔다 — UNIQUE 의 앞 칸이 `cart_id` 라 CASCADE 삭제가 쓰지 못한다 | 원문 30 `carts`·`cart_items`(998~1033행), FK 표(84~85행: 「장바구니는 이력이 아니다 … RESTRICT 로 두면 익명 방문자가 담기만 해도 관리자의 조합 삭제를 막는다」, 확인). 3-A2 의 상품 지우기는 조합을 CASCADE 로 지운다(P3A2-6). 3-C 의 「판매 중지 조합 지우기」(A2-2 `ponytail:`)도 그 위다. 보통 UNIQUE 가 NULL 여럿을 받는 것은 3-A2 가 실측했다(SKU, P3A2-1) | 조합 FK RESTRICT — 누가 담아 둔 상품은 관리자가 지우지 못한다. 원문의 부분 UNIQUE 색인 — 뜻이 같고 `ON CONFLICT` 가 술어를 되풀이해야 한다 |
| **B-7** | **세션(CQ3).** ① 익명 GET(목록·상세·카테고리·장바구니 보기)은 세션을 만들지 않는다. 보기는 세션이나 키가 없으면 질의 없이 빈 장바구니다. ② **세션은 성공한 비회원 담기에서만 만든다.** 칸 검사·한도·조합 판정·트랜잭션이 모두 지나 커밋한 **뒤에** `getSession(true)` 에 키를 둔다. 실패(400·403·404·422·429)는 세션을 남기지 않는다. 수량·빼기·비우기는 세션을 만들지 않는다. ③ 키는 `SecureRandom` 32바이트를 base64url 로 적은 43자다. 세션 속성 `ondolithj.cart_key` 에만 둔다. 쿠키에는 없고, 세션 ID 의 사본도 아니다. DB 에는 그대로 둔다 — 키는 서버 밖으로 나가지 않는다. ④ `SessionContextRepository.authenticate` 를 좁힌다: **`USER_ID`·`AUTH_AT` 가 둘 다 없으면 익명이고 세션을 둔다.** 하나만 있거나 타입이 다르면 지금처럼 지운다. 1-A 의 불변식은 「익명 요청은 성공한 담기 전까지 세션을 만들지 않는다」로 좁아진다. ⑤ 쿠키는 기존 `SESSION` 그대로다 — HttpOnly, SameSite=Lax, Secure 는 설정을 따른다. 서버 수명은 12시간이고 요청마다 미끄러진다. 새 쿠키는 없다. ⑥ 담기·수량·빼기·비우기는 모두 POST + CSRF 다. CSRF 는 쿠키 저장소라 세션을 만들지 않는다 | `decisions.md` CQ3 (가)(사용자 확인 전). 지금 판정은 `USER_ID` 가 없는 세션을 지운다(`SessionContextRepository.java:64-70`, 확인) — 그대로 두면 비회원 세션이 다음 장바구니 요청에서 죽는다. 원문 `owner()` 는 GET(장바구니 보기)에서도 키를 만들어 세션에 넣는다(`internal/app/handler_shop.go:50-65`, 확인) — 그 꼴을 옮기지 않는다. 쿠키 속성(`Launcher.java:119-120`, 확인), 수명(`application.properties:12`, 확인). 원문 30 「`guest_key` 는 별도 난수 — 세션 토큰을 두 표에 두면 유출면이 하나 는다」(1029행, 확인). CSRF 는 `csrf.spa()` 쿠키 저장소다(개요 CQ3, 확인) | CQ3 (나) 전용 쿠키 + 서버 행 — CQ3 에서 거부했다. 원문처럼 GET 에서 키 만들기 — 크롤러가 세션 행을 만든다. 담기 처리기 첫 줄에서 세션 만들기 — 404·422·429 도 세션을 남긴다(V7) |
| **B-8** | **담기 한도(위험 11).** ① **새 세션을 만드는 담기**(익명이고 키가 없음)만 IP 당 분당 **10회**다. 넘으면 429 와 `Retry-After` 이고, 세션·행은 없다. 셈은 칸 검사 뒤·조합 판정 앞이다 — 실패할 시도도 세어 그 질의를 묶는다. 값은 `ondolithj.rate-limit.cart-guest-ip`(`RateLimitProperties` 의 새 칸)로 바꾼다. 제한기는 **전용 인스턴스**다(분 창, 키 상한 10,000 — `Views` 꼴). 키를 가진 비회원과 회원의 담기는 세지 않는다. ② **장바구니 하나는 100가지(행)까지다.** 새 줄이 101번째면 422 「장바구니에는 100가지까지 담을 수 있습니다」. 셈은 장바구니 행 잠금(B-9) 아래다 | 개요 4.5 위험 11 「크롤러가 POST 를 부르지 않는다는 가정에 기대지 않게, 담기에도 IP 한도를 둘지 3-B 스펙에서 본다(원문에는 없다)」. 원문 15 4.3-2 표에 장바구니가 없다(371~385행, 확인). 「임계값은 설정으로 바꿀 수 있어야 한다」(387행, 확인), `RateLimitProperties`(확인). 전용 인스턴스의 까닭은 S-10 이다 — 키 상한을 다른 버킷과 함께 세지 않는다(`Views.java` 주석, 확인). `ClientIp` 는 프록시 뒤에서 한 IP 로 뭉친다(D86 1.12, Phase 4 필수). 행 상한은 공개 GET 한 번의 응답 크기와 3-C 주문 생성이 잡을 조합 잠금 수를 묶는다 | 모든 담기 세기 — 사내망 손님이 담을수록 막힌다. 한도 없음 — 위험 11 이 그대로다. 행 상한 없음 — 공개 GET 이 묶이지 않는다 |
| **B-9** | **담기의 판정과 쓰기.** 2.1 의 차례다. 요점은 셋이다. ① 같은 조합 재담기는 **합산 UPSERT 한 문장**이다: `ON CONFLICT (cart_id, variant_id) DO UPDATE SET quantity = cart_items.quantity + EXCLUDED.quantity`. 읽고-더하고-쓰는 길이 없다. 999 초과는 CHECK(23514 `cart_items_quantity_check`)가 막는다. 같은 장바구니의 담기는 앞 문장의 장바구니 행 UPSERT 잠금에서도 줄을 선다 — **두 겹**이라 한 겹이 빠져도 수량을 잃지 않는다. ② 재고 판정은 **잠그지 않은 읽기**다 — 안내용이다. 담기는 재고를 잡지 않는다. 3-C 주문 생성이 잠그고 다시 본다. ③ 수량은 금액 칸처럼 `BigDecimal` 로 받아 `intValueExact()` 를 지난다. 금액·장바구니 id·상품 id·재고 칸은 요청 레코드에 없다 | 원문 `AddToCart` 는 담긴 수량을 읽고, `UpsertCartItem` 은 절대값 `quantity = $3` 을 쓴다(`cart.go`·`queries/cart.sql`, 확인). 원문이 맞는 것은 그 앞의 `CartIDForGuest`·`CartIDForUser` 가 `ON CONFLICT … DO UPDATE` 로 장바구니 행을 잠가 같은 장바구니의 담기를 줄 세우기 때문이다(추정 — READ COMMITTED 에서 뒤 요청의 읽기가 앞 요청의 커밋을 본다). 줄 쓰기 자체는 경쟁에 안전하지 않다 — 그 잠금을 빼는 고침이 생기면 동시 담기 둘이 하나를 잃는다. 원문 30 「UNIQUE 가 합산을 강제 — 별도 행이면 두 행이 각각 재고 검사를 통과」(확인). 원문 주석 「담기는 재고를 차감하지 않는다 — 장바구니가 재고를 잡으면 담아 두고 안 사는 사람이 품절을 만든다」(`cart.go`, 확인). `Integer` 칸은 Jackson 이 1.5 를 1 로 자른다(A2-1). 원문 19 P-401 「받지 않는 필드」(`price`·`cart_id`·`user_id`·`product_id`·`stock`, 확인) | 원문의 읽고-더하고-쓰기 — 장바구니 행 잠금 한 겹에만 기댄다(V4). 담을 때 재고 잠금 — 위 원문 주석 |
| **B-10** | **수량·빼기·비우기와 소유 술어.** 세 문장 모두 `… AND cart_id = (SELECT id FROM carts WHERE <주인>)` 을 갖는다. `<주인>` 은 상수 조각 둘 가운데 하나다 — 회원은 `user_id = ?`, 비회원은 `guest_key = ?`. 입력을 SQL 에 잇지 않는다. 0행이면 404 이고, 남의 줄·없는 줄·UUID 아님이 같은 몸이다. 비회원인데 세션이나 키가 없으면 수량·빼기는 질의 없이 404, 비우기는 204 다. 수량은 **절대값**이다(사용자가 칸에 적은 값, R-22). 판매하지 않는 줄의 수량 변경은 422 다(R-14). 2.2 | 원문 19 P-403·P-404 「`WHERE id=$1 AND cart_id=$세션장바구니` — SQL 술어」, 「남의 항목 / 없는 항목 — 404 같은 응답」(확인). 원문 `UpdateCartItem` 주석 「먼저 SELECT 해서 주인을 확인하는 방식은 그 사이에 주인이 바뀔 수 있는 데다 확인을 잊은 경로가 생긴다 — 한 문장이면 잊을 곳이 없다」(확인). D86 2.6 | 주인을 먼저 SELECT 하고 id 로만 쓰기 — 위 원문 주석(V1·V2) |
| **B-11** | **보기와 금액.** `GET /api/shop/cart` 이다. 질의는 줄이 없으면 하나, 있으면 둘이다(줄 + 라벨용 옵션). 줄 수와 무관하다. 줄마다 `status` 를 셋 가운데 하나로 정한다: 상품 숨김 또는 조합 판매 중지면 `unavailable`, 재고 < 수량이면 `short`, 나머지는 `ok` 다. `unavailable` 줄은 `unit_price`·`stock`·`line_amount`·`product_slug`·`image_id` 가 `null` 이다. **판매 중지 조합은 단가 불변식 밖이라** 그 값이 음수이거나 20억을 넘을 수 있다. `line_amount` 는 `ok` 줄에만 있다. `total` 은 `ok` 줄의 합이다(`long`, `Math.multiplyExact`·`addExact`). `over_limit` 은 `total > Money.MAX_AMOUNT` 다. 담기는 `over_limit` 을 막지 않는다 — 3-C 주문 생성이 422 로 막는다(CQ6). SQL 의 단가 식은 `p.base_price::bigint + v.price_delta` 다. `integer` 끼리 더하면 판매 중지 조합에서 넘칠 수 있다(22003 → 500). 줄 라벨은 `Options.label` 이다(관리 화면·작업 로그와 같은 규칙). 배송비는 3-C 다(CQ19) | 원문 12 P-402 「담긴 항목과 현재 가격으로 다시 계산한 합계 — 담을 때의 가격을 그대로 보여주면 결제 금액과 어긋난다」(230~234행, 확인). 원문 `cart.html` 은 「구매 불가」 배지를 달고 「주문하기」를 막는다(확인). 원문 `cartView` 는 모든 줄을 합한다(`handler_shop.go:319-337`, 확인) — 판매 중지 줄의 값도 든다. A2-1 ③ 은 판매 중 조합만 본다(확인). `Options.label`(`Options.java:121`, 확인) | 원문처럼 모든 줄 합산 — 판매하지 않는 줄의 값(음수일 수 있다)이 합계에 든다(V11) |
| **B-12** | **로그인 병합.** ① 코어 `LoginController` 가 세션 저장·재인증 도장 뒤에 `LoginSucceeded(UUID userId, HttpSession session)` 을 `ApplicationEventPublisher` 로 낸다. 레코드는 `auth` 패키지에 둔다. 코어는 장바구니를 모른다. cms 에는 듣는 빈이 없다. ② commerce `CartMerge` 의 `@EventListener` 가 세션 속성 `ondolithj.cart_key` 를 읽는다. 있으면 **한 트랜잭션**에서 합친다(2.4). ③ 성공·실패와 관계없이 그 속성을 지운다(`finally`). 실패하면 예외 이름만 담은 WARN 한 줄을 남기고 삼킨다 — 로그인은 204 그대로다. 그때 비회원 줄은 잃는다(행은 B-13 이 지운다). ④ 자르기는 원문 `MergeQuantity` 그대로다: 합 → 재고 → 999. 그래서 회원 쪽 수량도 재고까지 줄 수 있다. 재고 0 인 비회원 줄은 버린다. 판매하지 않는 조합의 줄도 옮긴다 — 보기에 `unavailable` 로 보인다. 병합은 행 상한(B-8 ②)을 보지 않는다(결과는 200행 이하, R-6). ⑤ 로그인의 세션 고정 방지(`ChangeSessionIdAuthenticationStrategy`)는 ID 만 바꾸고 속성은 남긴다(추정 — 8절 1). 그래서 키가 로그인을 건넌다 | 원문 50 「로그인 시 세션 장바구니를 회원 장바구니에 합친다. 같은 (상품, 옵션) 이면 수량을 더하되 재고 상한에서 자른다. 합친 뒤 세션 쪽은 비운다」(234행, 확인), 원문 `MergeQuantity`(`stock.go:81-93`, 확인). **원문 `MergeCarts` 는 호출처가 없다** — 정의와 시험에만 있다(`grep -rn MergeCarts internal/`, 확인). 원문은 실제로 합치지 않았다. 코어는 commerce 를 import 하지 못한다(`GatingTest`). 이벤트 듣기 꼴은 이미 있다(`MailSettings.java:108` `@EventListener`, 확인). 로그인 세션 전략(`AuthConfig.java:126`, 확인) | 로그인 뒤 첫 장바구니 요청에서 늦게 합치기 — GET 이 상태를 바꾼다. 로그인 뒤 장바구니를 보지 않고 로그아웃하면 잃는다. 3-C 주문 생성도 같은 호출을 해야 한다. 병합이 실패하면 로그인도 실패 — 장바구니가 로그인을 막는다 |
| **B-13** | **비회원 장바구니 정리.** commerce `CartSweep` 이다(`Views` 꼴: 데몬 스레드 하나의 `ScheduledExecutorService`, `DisposableBean`, 예외는 삼키고 WARN). 한 시간마다 `DELETE FROM carts WHERE user_id IS NULL AND updated_at < now() - interval '7 days'` 한 문장이다. 줄은 CASCADE 로 간다. `carts.updated_at` 은 담기·병합이 올린다. 수량·빼기는 올리지 않는다. 회원 장바구니는 지우지 않는다 — 계정 삭제(3-J) 때 CASCADE 로 간다. 사이트가 cms 인 동안에는 돌지 않는다. 다시 shop 이 되면 그때 지운다. `ponytail:` 한 문장으로 다 지운다 — 행이 수십만이면 묶음으로 나눈다 | NFR-103(같은 JVM 스케줄러), 개요 3.1 의 스케줄러 꼴(`Views.java:39-41`·`:67`, 확인), 위험 11. 원문에는 정리가 없다(`grep guest_key` — 정리 질의 없음, 확인). 세션은 12시간 미끄러짐이다. 세션이 살아 있는데 7일 동안 담기가 없는 장바구니는 드물다(추정, R-3) | 세션 수명(12시간)으로 지우기 — 세션은 미끄러지므로 살아 있는 장바구니를 지운다. 정리 없음(원문) — 행이 쌓인다 |
| **B-14** | **공개 상품 사진 캐시(Q22) — 지금 `no-store` 를 기본으로 둔다.** 사용자 확인 전이다(R-16). 갈래와 대가는 표 아래에 둔다 | 3-A2 A2-6·R-22(확인), 개요 4.1 「결정하지 않고 표시만 하는 것 — 공개 API 캐시 없음(Q22)」 | (나)·(다) — 아래 표 |
| **B-15** | **프런트 경로·chunk.** `App.tsx` 의 공개 셸 안에 네 줄을 **늘** 둔다: `/shop`·`/shop/c/:slug`·`/shop/p/:slug`·`/cart`. 요소는 `index` 안의 작은 문 `ShopRoute` 다. `useSite` 가 읽는 중이면 `null`, `type` 이 shop 이 아니면(실패 포함) `NotFound`, shop 이면 lazy `features/storefront`(chunk 하나)를 그린다. chunk 적재가 실패하면 `LoadFailed` 다. 검색은 `/shop?q=` 다 — 목록 화면이 `q` 를 읽는다. `index` 에는 쇼핑몰 표지(5.5)가 없어야 한다. 로그인·로그아웃은 `["shop"]` 쿼리를 지운다. 금액 표기 `won()` 을 `features/admin/shop/ProductEditPage.tsx` 에서 `shared/lib/won.ts` 로 옮긴다 | CQ12 (가). `AdminTree` 는 사이트를 읽는 동안 `null` 이다(`AdminGate.tsx`, 확인). 로그인·로그아웃의 쿼리 지우기 자리(`LoginPage.tsx:43-47`, `useMe.ts:18-28`, 확인). `won()` 은 관리 화면 파일에 있다(`ProductEditPage.tsx:28-33`, 확인) — 공개 chunk 가 그 파일을 import 하면 관리 화면 코드가 공개 묶음에 든다 | 사이트 유형으로 라우트를 조건부 등록 — 읽는 동안 `/:slug` 가 `/shop` 을 잡아 「찾을 수 없습니다」가 번쩍인다. 화면마다 lazy — chunk 와 `LoadFailed` 가 화면 수만큼 는다. `/shop/search` 따로 — 같은 화면이 둘이 된다(R-11) |
| **B-16** | **화면.** 5절이다. 요점: 옵션 조합 찾기는 서버가 준 판매 중 조합 표에서 클라이언트가 한다. 서버는 담기 때 조합을 다시 판정한다. 금액은 `12,000원` 꼴이다. 모든 이름·설명·라벨은 텍스트 노드다. 링크는 `<Link to>` 이고, 사진 `src` 는 서버가 준 uuid 로만 만든다. html-sinks 예외 표에 새 행이 없다 | 원문 `product.html` 「서버가 고른 조합만 hidden 으로 실린다」(확인) — SPA 는 응답의 조합 id 만 보낸다. `tests/html-sinks.test.sh` 예외 표(확인) | 조합 찾기를 서버 왕복으로(원문 P-304 htmx) — 선택마다 요청이 생긴다 |
| **B-17** | **잠금 순서.** 장바구니 쪽 순서는 `비회원 장바구니 행 → 회원 장바구니 행 → cart_items` 다. 담기는 `장바구니 행(UPSERT) → cart_items` 이고, FK 검사가 조합 행에 `KEY SHARE` 를 건다. 상품 지우기·3-C 의 조합 지우기는 `products → product_variants → (CASCADE) cart_items` 다. 담기가 `KEY SHARE` 를 쥐고 있으면 조합 지우기가 기다리고, 조합 지우기가 먼저면 담기의 FK 검사가 기다린 뒤 23503 이다(→ 404). 순환이 없다. 3-C 주문 생성은 장바구니 행을 `orders` 앞에 잡기를 권한다(10절) | 원문 30 「잠금 순서」·「재고 잠금은 `FOR NO KEY UPDATE` — 그 조합을 담는 INSERT 의 FK 검사를 막을 이유가 없다」(3-A2 A2-8 이 인용, 확인). `FOR NO KEY UPDATE` 와 `FOR KEY SHARE` 는 서로 막지 않는다(PostgreSQL 행 잠금 표 — 추정) | 담기에서 조합 행을 잠그기 — 3-C 주문 생성의 재고 잠금과 다툰다 |

**B-14 의 갈래**(공개 `GET /api/shop/images/{id}`·`…/thumb` 의 `Cache-Control`)

| 갈래 | 헤더 | 좋은 점 | 대가 |
|---|---|---|---|
| (가) 지금 그대로 — **기본** | `no-store` | 숨기면 곧바로 모두에게 404 다. 바꿀 코드가 없다 | 목록 한 쪽이 썸네일을 최대 20번 받고, 뒤로 가기에도 다시 받는다. 대역폭과 서버 일이 쪽 보기 수에 비례한다(썸네일 한 장의 크기는 재지 않았다). CloudFront 를 API 앞에 두어도 가장자리 캐시를 쓰지 못한다 |
| (나) 원문 P-306 | 공개 상품 사진만 `private, max-age=86400` | 사진 id 는 올릴 때마다 새로 생겨 내용이 바뀌지 않는다 — 브라우저가 하루 들고 있다. 공유 캐시는 들지 않아 숨김이 남에게는 곧바로 반영된다(원문 12, 확인) | 같은 브라우저는 숨긴 뒤에도 하루 동안 본다. 가장자리 캐시는 여전히 없다 |
| (다) | `public, max-age=…, immutable` | CDN 가장자리까지 캐시한다 | 숨긴 상품(출시 전 상품)의 사진이 그 시간 동안 누구에게나 나간다 |

(나)·(다)를 고르면 바뀌는 것은 공개 처리기 둘의 헤더와 시험 하나다. 관리 썸네일은 `no-store` 그대로다.

---

## 2. 동작 — 판정 순서와 잠금

처리기는 `TransactionTemplate` 을 쓰고 `@Transactional` 을 달지 않는다(3-A1·3-A2 와 같다). 주인 정하기: `Actor` 가 있으면 회원(`user_id`)이다. 없으면 `request.getSession(false)` 의 `ondolithj.cart_key` 를 본다 — `String` 이고 16~128자일 때만 키다.

### 2.1 담기 `POST /api/shop/cart/items`

1. 본문 `{variant_id, quantity}`. `quantity` 는 필수이고 `BigDecimal` → `intValueExact()`, 1~999 다. 밖이면 422 `errors.quantity` 「1~999 사이의 정수로 입력하세요」. `variant_id` 가 빠지면 422 「필수입니다」다. UUID 가 아닌 글자의 응답(400 또는 422)은 8절 7 이 고정한다. 모르는 칸(`price`·`cart_id` 등)은 무시된다(3-A2 P3A2-2 가 이 앱의 Jackson 설정에서 확인).
2. 주인을 정한다. 익명이고 키가 없으면 **새 키를 메모리에만** 만든다(세션은 아직 없다).
3. 새 키면 한도(B-8 ①)를 센다. 넘으면 429.
4. 조합 판정(잠그지 않음): `SELECT v.stock, (p.is_visible AND v.is_visible) AS sellable FROM product_variants v JOIN products p ON p.id = v.product_id WHERE v.id = ?`. 행이 없거나 `sellable` 이 거짓이면 404 「판매하지 않는 상품입니다」 — 없음·숨김·판매 중지가 같은 몸이다. 재고 0 이면 422 「품절된 상품입니다」.
5. 트랜잭션:
   1. 장바구니 UPSERT — `INSERT INTO carts (user_id) VALUES (?) ON CONFLICT (user_id) DO UPDATE SET updated_at = now() RETURNING id`(비회원은 `guest_key`). 충돌한 행을 잠근다 — 같은 장바구니의 담기·병합이 여기서 줄을 선다.
   2. 행 상한: `SELECT count(*), bool_or(variant_id = ?) FROM cart_items WHERE cart_id = ?`. 새 줄인데 100 이상이면 422.
   3. 줄 UPSERT — `INSERT INTO cart_items (cart_id, variant_id, quantity) VALUES (?, ?, ?) ON CONFLICT (cart_id, variant_id) DO UPDATE SET quantity = cart_items.quantity + EXCLUDED.quantity, updated_at = now() RETURNING quantity`.
   4. 돌려받은 수량이 4 의 재고보다 크면 예외로 되돌리고 422 「재고가 부족합니다. (남은 수량 N개)」. 이미 담긴 M 이 있으면 「, 장바구니에 이미 M개」를 붙인다(원문 19 P-401 문구).
   - 23514 `cart_items_quantity_check` → 422 「한 상품은 999개까지 담을 수 있습니다」(이미 담긴 수를 붙인다). 23503 `cart_items_variant_fkey`(그사이 조합이 지워짐) → 404. 다른 무결성 오류는 500 그대로다.
6. 커밋 뒤, 새 키면 `request.getSession(true).setAttribute("ondolithj.cart_key", key)` — **세션이 생기는 유일한 자리**다. 응답 204.

### 2.2 수량·빼기·비우기

- 수량 `POST /api/shop/cart/items/{id}` `{quantity}`:
  1. `quantity` 검사(2.1 1 과 같다).
  2. 비회원인데 키가 없으면 404.
  3. `SELECT ci.quantity, v.stock, (p.is_visible AND v.is_visible) AS sellable FROM cart_items ci JOIN product_variants v ON v.id = ci.variant_id JOIN products p ON p.id = v.product_id WHERE ci.id = ? AND ci.cart_id = (SELECT id FROM carts WHERE <주인>)`. 0행이면 404.
  4. `sellable` 이 거짓이면 422 「판매하지 않는 상품입니다. 장바구니에서 빼세요」. 새 수량 > 재고면 422 재고 문구(재고 0 이면 「품절된 상품입니다」).
  5. `UPDATE cart_items SET quantity = ?, updated_at = now() WHERE id = ? AND cart_id = (SELECT id FROM carts WHERE <주인>)`. 0행이면 404(그사이 빠짐). 204.
- 빼기 `POST /api/shop/cart/items/{id}/delete`: `DELETE FROM cart_items WHERE id = ? AND cart_id = (SELECT id FROM carts WHERE <주인>)`. 0행이면 404. 204.
- 비우기 `POST /api/shop/cart/clear`: `DELETE FROM cart_items WHERE cart_id = (SELECT id FROM carts WHERE <주인>)`. 늘 204 다(빈 장바구니·키 없음 포함). 장바구니 행은 남긴다.
- 셋 모두 자동 커밋 한 문장이다. 장바구니 행을 잠그지 않는다 — 수량을 늘리는 길이 아니다(행 상한과 다투지 않는다).

### 2.3 보기 `GET /api/shop/cart`

1. 비회원인데 키가 없으면 질의 없이 `{items: [], total: 0, over_limit: false}`.
2. 줄 질의 하나:
   ```sql
   SELECT ci.id, ci.variant_id, ci.quantity, v.option_values, v.stock, v.is_visible AS variant_visible,
          p.id AS product_id, p.name, p.slug, p.is_visible AS product_visible,
          p.base_price::bigint + v.price_delta AS unit_price,
          (SELECT i.id FROM product_images i WHERE i.product_id = p.id ORDER BY i.created_at, i.id LIMIT 1) AS image_id
   FROM cart_items ci
   JOIN carts c ON c.id = ci.cart_id
   JOIN product_variants v ON v.id = ci.variant_id
   JOIN products p ON p.id = v.product_id
   WHERE c.<주인>
   ORDER BY ci.created_at, ci.id
   ```
3. 줄이 있으면 라벨용 옵션 질의 하나: `SELECT product_id, name, values FROM product_options WHERE product_id = ANY(?) ORDER BY product_id, sort_order`.
4. 줄마다 `status`·라벨·금액을 Java 에서 정한다(B-11). `total` 이 `MAX_AMOUNT` 를 넘으면 `over_limit`.

### 2.4 로그인 병합(`CartMerge`, 로그인 요청 안)

`LoginController` 가 `contexts.saveContext` 와 `reauth.stamp` 뒤에 이벤트를 낸다(`LoginController.java:125-131` 의 차례, 확인). 듣는 쪽은 세션 속성에 키가 있을 때만 다음 한 트랜잭션을 돈다.

1. `SELECT id FROM carts WHERE guest_key = ? FOR UPDATE` — 없으면(정리됨) 끝. 동시에 도는 둘째 병합은 여기서 기다렸다가 0행을 본다.
2. 회원 장바구니 UPSERT(2.1 5.1 과 같은 문장) — 회원 장바구니 행을 잠근다. 같은 회원의 담기와 줄을 선다. 다음 문장의 회원 줄 읽기는 이 잠금 **뒤의** 스냅숏이다(READ COMMITTED 의 문장 단위 스냅숏 — 추정, 8절 6).
3. 합치기 한 문장:
   ```sql
   INSERT INTO cart_items (cart_id, variant_id, quantity)
   SELECT :member, g.variant_id, LEAST(g.quantity + COALESCE(m.quantity, 0), v.stock, 999)
   FROM cart_items g
   JOIN product_variants v ON v.id = g.variant_id
   LEFT JOIN cart_items m ON m.cart_id = :member AND m.variant_id = g.variant_id
   WHERE g.cart_id = :guest AND LEAST(g.quantity + COALESCE(m.quantity, 0), v.stock, 999) >= 1
   ON CONFLICT (cart_id, variant_id) DO UPDATE SET quantity = EXCLUDED.quantity, updated_at = now()
   ```
4. `DELETE FROM carts WHERE id = :guest` — 줄은 CASCADE 로 간다.
5. 커밋. `finally` 에서 세션 속성을 지운다.

### 2.5 정리(`CartSweep`)

기동 뒤 1시간에 처음, 그 뒤 1시간마다 B-13 의 한 문장이다. 예외는 삼키고 WARN 한 줄이다(던지면 타이머가 멈춘다 — `Views` 주석과 같다). 종료 때 `shutdown` 하고 5초 기다린다.

### 2.6 잠금 순서

B-17. 장바구니 표의 모든 쓰기는 「장바구니 행 → 줄」이다. 병합만 장바구니 행을 둘 잡고, 비회원 → 회원 차례로 잡는다. 비회원 장바구니 둘을 한 회원에 동시에 합쳐도(두 브라우저가 같은 계정으로 동시에 로그인) 각자 자기 비회원 행 → 같은 회원 행 차례라 순환이 없다.

---

## 3. API

모든 경로는 `/api/shop/**`(`commerce.catalog`·`commerce.cart`)이고 `@PublicApi` 다. JSON 칸은 snake_case 다. 응답 코드는 기존 꼴대로 OpenAPI 애너테이션에 적는다.

| 메서드·경로 | 요청 | 응답 | 오류 |
|---|---|---|---|
| `GET /api/shop/products` | `category?`(slug), `q?`, `sort?`, `page?` | 200 `{items:[{id, slug, name, price, price_varies, sold_out, image_id}], page, has_next, category}` | 404(없는 카테고리)·422(`page`·`sort`·`q`) |
| `GET /api/shop/products/{slug}` | — | 200 `{id, slug, name, description, options:[{name, values}], variants:[{id, option_values, price, stock}], images:[{id, width, height}]}` | 404(없음·숨김 — 같은 몸) |
| `GET /api/shop/categories` | — | 200 `[CategoryItem]` | — |
| `GET /api/shop/cart` | — | 200 `{items:[{id, variant_id, product_name, product_slug, image_id, option_label, quantity, status, unit_price, stock, line_amount}], total, over_limit}` | — |
| `POST /api/shop/cart/items` | `{variant_id, quantity}` | 204(비회원 첫 담기면 `Set-Cookie: SESSION`) | 400·403(CSRF)·404·422·429 |
| `POST /api/shop/cart/items/{id}` | `{quantity}` | 204 | 400·403·404·422 |
| `POST /api/shop/cart/items/{id}/delete` | — | 204 | 403·404 |
| `POST /api/shop/cart/clear` | — | 204 | 403 |

- 요청 레코드는 받을 칸만 갖는다. 수량은 `@Schema(implementation = Integer.class) BigDecimal` 이다(3-A2 금액 칸 꼴).
- 쓰기의 응답은 204 이고 장바구니를 싣지 않는다. 화면이 다시 읽는다(R-17).
- 장바구니 처리기는 `@AuthenticationPrincipal Actor` 를 받는다(로그인 여부). 상품 읽기 셋은 받지 않는다.
- 작업 로그를 남기지 않는다 — 관리 동작이 아니고, 원문 15 7절 대상도 아니다. 앱 로그에 비회원 키를 쓰지 않는다. 거절(404·422·429)은 남기지 않는다.

---

## 4. 데이터 — `V22__carts.sql`

```sql
-- Phase 3-B: 장바구니(원문 30 「carts · cart_items」). 가격 칼럼이 없다 — 보기가 늘 현재 단가로 셈한다(P-402).
-- 비회원 키는 세션 속성에만 있는 별도 난수다 — 세션 ID 의 사본이 아니다(원문 30).
-- 보통 UNIQUE 는 NULL 여럿을 받는다(3-A2 P3A2-1 실측) — 원문의 부분 색인과 뜻이 같다.
CREATE TABLE carts (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id    uuid        CONSTRAINT carts_user_id_key UNIQUE REFERENCES users(id) ON DELETE CASCADE,
    guest_key  text        CONSTRAINT carts_guest_key_key UNIQUE CHECK (length(guest_key) BETWEEN 16 AND 128),
    created_at timestamptz NOT NULL DEFAULT now(),
    -- 담기·병합이 올린다. 비회원 장바구니 정리(7일)의 기준이다
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT carts_owner_check CHECK ((user_id IS NULL) <> (guest_key IS NULL))
);

-- 장바구니는 이력이 아니다 — 조합이 지워지면 줄도 간다(원문 30 FK 표). RESTRICT 면 담기만으로 관리자의 상품 지우기를 막는다.
CREATE TABLE cart_items (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    cart_id    uuid        NOT NULL REFERENCES carts(id) ON DELETE CASCADE,
    variant_id uuid        NOT NULL CONSTRAINT cart_items_variant_fkey REFERENCES product_variants(id) ON DELETE CASCADE,
    -- 1~999(원문 86 5.1). 합산이 넘으면 이 CHECK 가 마지막 둑이다
    quantity   integer     NOT NULL CONSTRAINT cart_items_quantity_check CHECK (quantity BETWEEN 1 AND 999),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    -- 같은 조합은 한 행 — 별도 행이면 두 행이 각각 재고 검사를 통과한다(원문 30)
    CONSTRAINT cart_items_variant_key UNIQUE (cart_id, variant_id)
);
-- 조합 지우기의 CASCADE 가 쓴다. UNIQUE 의 앞 칸은 cart_id 라 이 길에 쓰이지 않는다
CREATE INDEX cart_items_variant_idx ON cart_items (variant_id);
```

- 권한 행이 없다. 장바구니는 공개 처리기이고, 쓰는 권한 키가 없다.
- 공개 목록 색인(`products (created_at DESC) WHERE is_visible`)은 두지 않는다(R-20). 3-A2 가 「3-B 가 정한다」로 넘겼다(V21 의 메모, 확인). `ponytail:` 공개 상품이 수만 개면 부분 색인 하나다.
- 정리 질의(`user_id IS NULL AND updated_at < …`)의 색인도 두지 않는다 — 한 시간에 한 번 훑는다.
- 커머스 표는 유형과 무관하게 늘 만든다(원문 20, 개요 1.3).

---

## 5. 화면

공개 쇼핑몰 화면은 모두 `features/storefront/` 에 두고 lazy chunk 하나에 든다(B-15). 쿼리 키는 `["shop", …]` 아래다. 꼴은 기존 공개 화면을 따른다: `PublicShell` 안, `useSave`·`SaveAlert`·`LoadFailure`·`ConfirmButton`. 관리자 `shop` chunk 와 다른 chunk 다.

### 5.1 셸·라우트

- `App.tsx` 의 `Running()` 공개 셸 안, `/:slug` 앞에 네 줄을 둔다. React Router 는 정적 마디를 동적 마디보다 앞에 둔다(추정 — P3B-19 가 「`/shop` 이 `PageView` 로 가지 않는다」로 고정).
- `ShopRoute({screen})`(`features/site/ShopRoute.tsx`, `index`): `useSite()` 가 읽는 중이면 `null`, shop 이 아니면 `<NotFound />`, shop 이면 `<Suspense fallback={null}><Storefront screen={screen} /></Suspense>`. `Storefront = lazy(() => import("@/features/storefront").catch(() => ({ default: () => <LoadFailed name="쇼핑몰" /> })))`.
- `features/storefront/index.tsx` 는 화면 표 `SCREENS = { list, category, product, cart }` 다(관리자 `shop/index.tsx` 꼴, 확인).
- 쇼핑몰 화면 위에 띠 하나: 카테고리 트리 링크, 검색 칸, 「장바구니 (n)」 링크. n 은 `GET /api/shop/cart` 의 줄 수다. 이 띠는 chunk 안이다 — 공개 머리글(`SiteHeader`, `index`)은 바꾸지 않는다.
- `LoginPage.tsx`·`useMe.ts` 의 쿼리 지우기에 `queries.removeQueries({ queryKey: ["shop"] })` 한 줄씩. 로그인 뒤 병합된 장바구니를 다시 읽는다.

### 5.2 목록·카테고리·검색(`ProductList.tsx` 하나)

- `list` 와 `category` 를 한 부품이 그린다. 주소의 `?q=&sort=&page=` 를 읽고 쓴다 — 뒤로 가기가 된다.
- 제목: 「상품」, 카테고리면 그 이름, 검색이면 「‘q’ 검색 결과」. 404(없는 카테고리)는 `NotFound` 다. 422 `errors.q` 는 칸 아래 문구다.
- 정렬 `<select aria-label="정렬">`: 신상품순·낮은 가격순·높은 가격순·이름순.
- 카드 목록 `<ul aria-label="상품 목록">`. 카드는 썸네일(`/api/shop/images/<id>/thumb`, `alt=""` — 이름이 바로 옆 링크다, `width`·`height` 없음 → CSS 비율 상자), 이름 링크(`/shop/p/<slug>`), 가격, 「품절」 글자(색에만 기대지 않는다)다. 가격은 `won(price)`, `price_varies` 면 뒤에 「~」, `null` 이면 「판매 준비 중」이다.
- 「이전」·「다음」 링크(`has_next`, 1쪽에는 「이전」이 없다). 빈 목록은 「상품이 없습니다」.

### 5.3 상세(`ProductDetail.tsx`)

- 사진: 첫 장은 본 사진(`/api/shop/images/<id>`, `width`·`height` 를 응답에서), 나머지는 `loading="lazy"` 다. `alt` 는 첫 장이 상품 이름, 나머지는 「상품 이름 사진 n」이다.
- 이름 `h1`, 설명은 `whitespace-pre-line` 의 텍스트 노드(평문 — 3-A2 R-18).
- 옵션: 그룹마다 `<label>` 과 `<select>`(첫 항목 「선택하세요」). 그룹이 없으면(조합 `{}` 하나) 선택 칸이 없다. 모든 그룹을 고르면 `variants` 에서 `option_values` 의 모든 키가 맞는 조합을 찾는다. 없으면 「판매하지 않는 조합입니다」(담기 단추가 꺼진다). 판매 중 조합이 없으면 「판매 준비 중입니다」.
- 고른 조합: 가격 `won(price)`, 「재고 N개」 또는 「품절」. 수량 `<input type="number" min=1 max=min(stock, 999)>`(기본 1). 정수 검사는 칸에서 하지만 막는 것은 서버다.
- 「장바구니에 담기」 단추 → `POST /api/shop/cart/items` `{variant_id, quantity}` — 본문에 다른 키가 없다. 204 면 `role="status"` 의 「장바구니에 담았습니다」와 「장바구니 보기」 링크, `["shop", "cart"]` 를 다시 읽는다. 404 는 「판매하지 않는 상품입니다」, 422 는 서버 `detail`, 429 는 `useSave` 의 기존 문구다.

### 5.4 장바구니(`CartPage.tsx`)

- 줄 목록 `<ul aria-label="장바구니">`. 줄마다 썸네일(`image_id` 가 있을 때), 이름(`product_slug` 가 있으면 링크, 없으면 글자), 라벨, 단가, 수량 칸과 「변경」 단추, 「빼기」(`ConfirmButton` 「장바구니에서 뺄까요?」)다.
- 수량 칸은 `aria-label="<이름> <라벨> 수량"`, `max` 는 `min(stock, 999)` 다. 「변경」은 `POST …/items/<id>` `{quantity}` 만 보낸다.
- `status` 글자: `unavailable` 은 「판매하지 않는 상품입니다 — 빼 주세요」(단가·수량 칸 없음, 「빼기」만), `short` 는 「재고가 부족합니다(남은 수량 N개)」 또는 재고 0 이면 「품절」이다.
- 아래: 「상품 합계」 `won(total)`. `over_limit` 이면 「한 번에 주문할 수 있는 금액(20억 원)을 넘습니다. 수량을 줄이세요」. 「장바구니 비우기」(`ConfirmButton`). 「주문하기」와 배송비는 3-C 가 더한다.
- 비었으면 「장바구니가 비었습니다」와 「상품 보러 가기」(`/shop`).

### 5.5 접근성·좁은 화면·싱크·묶음 예산

- **접근성**: 화면마다 `h1` 하나. 목록·장바구니는 `aria-label` 이 있는 목록이다. 상태 알림은 `role="status"`, 오류는 `SaveAlert`. 「품절」·「판매하지 않는 상품」은 글자다. 단추 이름에 상품 이름을 넣는다(「<이름> 빼기」). 초점은 첫 진입에 `h1`(`useFocusOnMount`).
- **좁은 화면**: 320px 에서 가로 스크롤이 없다(E2E). 카드는 한 줄 하나, 장바구니 줄은 세로로 쌓인다. 옵션 `<select>` 는 `w-full` 이다.
- **싱크**: `dangerouslySetInnerHTML`·`href={`·`style=`·`localStorage` 0 — 비회원 장바구니를 브라우저 저장소에 두지 않는다. `tests/html-sinks.test.sh` 예외 표 그대로.
- **묶음 예산**(계산 — 3-A2 의 화면 다섯이 25.48 kB 였던 것에 기댄 추정): `storefront` ≤ 35 kB. `index` 증가 ≤ +1 kB(`ShopRoute`·라우트 네 줄·`won` 옮김). `AdminGate`·관리자 `shop` 은 `won` 을 옮긴 몫만 바뀐다. 「larger than 500 kB」 0줄. 넘으면 단언을 줄이지 않고 멈춰 보고한다.
- **표지**: `"/api/shop/"` 와 「장바구니에 담기」. 지금 `src/front/src` 에 둘 다 없다(`grep`, `schema.d.ts` 제외 — 확인). 관리자 화면은 `/api/admin/shop/…` 만 쓴다 — `/api/shop/` 를 품지 않는다. `index` 의 chunk 파일 이름(`storefront-….js` 로 추정)·`LoadFailed name="쇼핑몰"`·쿼리 키 `"shop"` 은 표지가 아니다.

---

## 6. 보안 점검 — 원문 86 에서 이 단계에 닿는 행(Java·React 판)

| D86 | 원문 항목 | 이 단계 |
|---|---|---|
| 1.12 | 프록시 뒤 IP | 새 세션 담기 한도가 `ClientIp` 를 쓴다 — 프록시 뒤에서는 한 IP 로 뭉친다. Phase 4 필수 목록에 이 한도를 더한다 |
| 2.1 | 처리기가 자기 표시를 갖는다 | 새 처리기 여덟 모두 `@PublicApi`, commerce 패키지·`/api/shop` 아래(`checkCommerce`) |
| 2.5 | 대량 할당 | 담기 레코드는 `variant_id`·`quantity` 둘, 수량 변경은 `quantity` 하나. 금액·`cart_id`·`user_id` 칸이 없다. 시험이 `price` 를 보내 효과가 없음을 단언한다(P3B-7) |
| 2.6 | 소유권은 SQL 술어 | 수량·빼기·비우기 세 문장의 `cart_id = (SELECT … WHERE <주인>)`(V1·V2) |
| 2.7 | `{id}` 는 UUID | `@PathVariable UUID` — 형식 불량 404 |
| 3.4·3.5 | 출력 인코딩 | 이름·설명·라벨은 텍스트 노드만. 싱크 예외 0 |
| 4.1 | 바인딩 | 모두 바인딩. 정렬은 허용 목록 넷의 상수 조각, 주인 술어는 상수 조각 둘 |
| 5.1 | 금액·수량 | 수량 1~999(앱 + CHECK), 금액은 받지 않는다, 보기 합계는 `long`·`*Exact`, 20억 초과 표시 |
| 5.7 | 재고 | 담기는 재고를 바꾸지 않는다. 판정은 안내다 — 3-C 가 잠그고 다시 본다 |
| 7.1·7.3 | 질의 수 | 목록 1(카테고리 2), 상세 4, 카테고리 1, 보기 ≤ 2 |
| SC-1 | 미노출 404 | 목록·상세·담기의 `is_visible` 술어가 SQL 안(V3a~V3d) |
| SC-2 | 공개 쓰기 한도 | 새 세션 담기 IP 분당 10(B-8) |
| SC-3 | 본인 | 주인 술어(B-10) |
| FR-710 | cms 에 없다 | 새 경로 여덟은 모두 commerce 패키지라 cms 에 매핑이 없다. 표본 다섯이 지어낸 경로와 같은 404 몸(P3B-18) |

닿지 않는 행: 1.13(재인증 — 공개 처리기), 4.8·4.14(업로드), 5.2~5.6·5.8~5.22(주문·결제·환불), 8.4·8.5.

**위협·위험**

| 위협·위험 | 처분 |
|---|---|
| 익명 세션 증가(위험 11) | 세션은 성공한 비회원 담기에서만(V7), 새 세션 담기 IP 한도(V8), 장바구니 행 정리(V13). 세션 행은 Spring Session 의 만료 정리에 기댄다(8절 3 — 실측) |
| 남의 장바구니 줄 고치기·빼기(IDOR) | 주인 술어(V1·V2). 줄 id 는 `gen_random_uuid()` 이고 응답이 같은 404 몸이다 |
| 비회원 키 추측 | 32바이트 난수, 서버 밖으로 나가지 않는다. 세션 쿠키를 훔치면 그 세션의 장바구니를 본다 — 세션 자체의 위험과 같다 |
| 세션 고정으로 심은 장바구니(cart poisoning) | 공격자가 피해자 브라우저에 자기 세션 쿠키를 심으면(하위 도메인 등) 로그인 전까지 같은 장바구니를 보고, 로그인하면 그 줄이 피해자 회원 장바구니로 합쳐진다. 로그인은 세션 ID 를 바꾸므로 그 뒤에는 닿지 않는다. 장바구니에 개인정보가 없어 받아들인다(R-19). **3-C 의 비회원 주문은 주문 생성 때 세션 ID 를 바꿔야 한다**(10절) |
| 동시 담기가 수량을 잃는다 | 장바구니 행 잠금 + 합산 UPSERT 한 문장, 두 겹(V4). 원문은 앞 겹 하나다 |
| 판매 중지 조합의 단가 넘침 | SQL 단가 식 `::bigint`, 판매하지 않는 줄은 금액 없음(V11) |
| 숨긴 상품이 목록·검색·상세·담기로 샌다 | 네 질의의 `is_visible` 술어(V3a~V3d). 장바구니 보기는 담은 사람에게 이름만 보이고, 링크·사진·가격이 없다 |
| 공개 검색 비용 | 낱말 10·50자, 건수 없음, 쪽 ≤ 100, 순위 없음(B-3). 요청 한도는 Phase 4 |
| 공개 목록의 가격 정렬 비용 | 공개 상품 전부의 최저 단가를 셈한 뒤 정렬한다 — 상품 수에 비례한다(추정). Phase 3 끝 측정의 부하 후보에 더한다 |
| 병합과 로그인 경계의 경쟁 | 로그인 직전의 비회원 수량 변경이 병합 스냅숏에 들지 않을 수 있다 — 장바구니는 안내라 받아들인다. 병합 둘은 비회원 행 잠금이 하나로 만든다 |

---

## 7. 시험 계획

### 7.1 완료 기준

개요 3-B 의 완료 기준 ①~⑥ 은 P3B-7(①)·P3B-12(②)·P3B-8(③)·P3B-15(④)·P3B-23(⑤)·P3B-2·P3B-3(⑥)이다. 질의 수는 기존 `pg_stat_statements` 꼴로 센다(`CategoriesApiTest` 의 질의 세기, 3-A2 P3A2-5 가 인용).

**데이터**

- **P3B-1** (`MigrationTest` 「V22_…」, W3-05 — 위반 INSERT 가 실패한다) 판 목록 끝이 `22` 다. 주인 둘 다 NULL·둘 다 있음 → 23514 `carts_owner_check`. 같은 `user_id` 둘·같은 `guest_key` 둘 → 23505(제약 이름 둘). `guest_key` 15자·129자 → 23514. 같은 `(cart_id, variant_id)` → 23505 `cart_items_variant_key`. 수량 0·1000 → 23514 `cart_items_quantity_check`. 조합·사용자·장바구니를 지우면 줄·장바구니가 함께 간다. `information_schema.columns` 로 두 표의 칼럼 집합이 4절 그대로임을 단언한다 — 가격 칼럼이 없다.

**상품 읽기**

- **P3B-2** (`StorefrontApiTest`, ⑥) 숨긴 상품은 없다. `price` 는 판매 중 조합의 최저 단가, `price_varies`·`sold_out`·`image_id`(첫 장)가 맞다. 판매 중 조합이 없는 공개 상품은 `price: null`·`sold_out: true` 다. 정렬 넷의 차례(값이 같으면 `id`), 21번째 상품의 `has_next` 와 2쪽, `page` 0·101·`x`·`sort=price; DROP` → 422. **목록 한 번은 질의 하나**이고, 상품 1개와 25개·조합·사진 수에서 같다.
- **P3B-3** (카테고리, ⑥) 부모·자식·손자 카테고리에 상품을 하나씩 두면 부모 목록에 셋, 자식 목록에 둘이다. 없는 slug 는 404. 질의 둘이다.
- **P3B-4** (검색) 이름·설명의 접두(「셔츠」가 「셔츠를」을 찾는다), 연산자·따옴표는 글자, 숨긴 상품은 맞아도 없다, 카테고리와 함께 쓴다. 공백·연산자만이면 422 `errors.q`. 낱말 11개째는 버려진다(`SearchTerms` 기존 시험이 함수를, 이 시험은 연결을 본다).
- **P3B-5** (상세) 판매 중 조합만 있고 숨긴 조합은 없다. `price`·`stock`·옵션 차례·사진 차례가 맞다. 숨긴 상품과 없는 slug 는 같은 404 몸이다. 질의 넷이다. **목록·상세·카테고리는 세션을 읽지 않는다** — 비활성으로 바꾼 회원 세션으로 셋을 불러도 세션 행이 남는다(`RevocationTest` 꼴).
- **P3B-6** (카테고리 목록) 칸·차례가 관리 A-509 목록과 같다.

**장바구니**

- **P3B-7** (`CartApiTest`, ①) 없는 조합·숨긴 상품의 조합·판매 중지 조합 담기는 셋 다 404 이고 몸이 같다. 재고 0 은 422 「품절된 상품입니다」. 수량 0·1000·1.5·`"x"` → 422. 재고 3 에 4 → 422 「남은 수량 3개」. 본문에 `price: 1`·`cart_id`·`user_id` 를 실어도 보기의 단가가 서버 값이고 다른 장바구니가 바뀌지 않는다.
- **P3B-8** (③) 같은 조합을 2·3 담으면 한 행 5다. 합이 999 를 넘으면 422 이고 행이 그대로다. 합이 재고를 넘으면 422 이고 행이 그대로다. **경쟁**: 재고 20 인 조합의 줄을 5 로 미리 만들고, 원시 연결이 **그 줄 행**을 `FOR UPDATE` 로 쥔다. 같은 세션으로 담기 둘(3·4)을 동시에 보내면 하나는 줄 행을, 하나는 장바구니 행을 기다린다(`awaitLockWaiters(2)`). 놓으면 둘 다 204 이고 12다 — 시간에 기대지 않는다. 장바구니 행을 쥐는 꼴로 짜면 V4(장바구니 잠금을 없앤다) 아래에서 아무도 그 행을 기다리지 않아 시한에 걸린다 — 틀린 이유의 Red 다.
- **P3B-9** (세션, CQ3) 익명 GET 넷(목록·상세·카테고리·보기)은 `Set-Cookie: SESSION` 이 없고 세션 행 수가 그대로다. 익명 담기의 400·403(CSRF 없음)·404·422·429 도 그렇다. 익명 담기 204 는 세션 행 하나와 `Set-Cookie: SESSION`(HttpOnly·SameSite=Lax)을 만든다. 그 세션의 속성은 `ondolithj.cart_key` 하나이고, 값은 43자이며, 세션 ID 와 다르고, `carts.guest_key` 와 같다. 그 세션으로 `GET /api/me` 는 익명이고 `GET /api/admin` 은 401 이며, 그 뒤에도 세션 행과 장바구니 줄이 남는다.
- **P3B-10** (한도, `RateLimitTest` 꼴 `withinOneWindow`) 한도 10 으로 띄워(`--ondolithj.rate-limit.cart-guest-ip=10`) 쿠키 없는 담기 11번째가 429·`Retry-After` 이고 세션 행이 10이다. 키를 가진 세션의 담기 12번과 회원 담기는 세지 않는다. 이 제한기는 로그인 제한기와 다른 인스턴스다. 다른 시험의 고정 인자에 `cart-guest-ip=100000` 을 더한다(7.3).
- **P3B-11** (행 상한) 99줄 장바구니에 새 조합 둘: 100번째는 204, 101번째는 422. 100줄에서 있는 줄에 더 담기는 된다.
- **P3B-12** (IDOR, ②) 비회원 A·비회원 B·회원 C 가 각자 줄을 갖는다. A 가 B 의 줄과 C 의 줄을 수량 변경·빼기 하면 404 이고, 없는 id·UUID 아님과 몸이 같으며, DB 가 그대로다. C 가 A 의 줄도 같다. A 의 비우기는 A 만 비운다. 키 없는 익명의 수량·빼기는 404, 비우기는 204 이고 세션을 만들지 않는다.
- **P3B-13** (수량) 1~999 밖 422, 재고 초과 422(행 그대로), 판매 중지 줄은 422 「…빼세요」이고 빼기는 된다. 바꾼 수량이 보기에 보인다.
- **P3B-14** (보기·금액) 담은 뒤 기본가를 바꾸면 보기의 단가·합계가 새 값이다. 상품을 숨기면 그 줄은 `unavailable` 이고 단가·재고·소계·slug·사진이 `null` 이며 합계에 들지 않는다. 재고를 수량 아래로 줄이면 `short` 이고 합계에 들지 않는다. **판매 중지 조합의 차액이 단가를 20억 위로 올려도**(`base 2,000,000,000`, 판매 중지 조합 차액 `+2,000,000,000`) 500 이 아니라 `unavailable` 이다. 단가 1,000,000,000 × 3 이면 `total` 3,000,000,000·`over_limit: true` 다. 라벨은 그룹 차례다. 질의 수는 줄 1개와 20개에서 같다(둘).
- **P3B-15** (병합, ④) 비회원이 A×2·B×1 을 담고, 회원은 A×1·C×1 을 이미 갖고, 로그인한다. **로그인 응답(204) 직후** 회원 장바구니는 A×3·B×1·C×1 이고, 비회원 장바구니 행이 없으며, 세션 속성 `ondolithj.cart_key` 가 없다. 세션 ID 가 로그인 전과 다르다. 자르기: 재고 2 인 A 는 2, 합이 999 를 넘으면 999, 재고 0 인 비회원 줄은 옮겨지지 않는다(회원 쪽 그 줄은 그대로). **경쟁**(따로 차린다 — 회원은 A 없이 C×1 만 갖는다): 비회원이 A×2 를 담는다. 원시 연결이 회원 장바구니 행을 `FOR UPDATE` 로 쥐고 회원 줄 A×1 을 넣은 채(커밋 전) 기다린다. 로그인의 병합이 그 행에서 기다리고(`awaitLockWaiters(1)`), 원시 연결이 커밋하면 회원 쪽 A 는 3 이다(A×2 로 덮지 않는다). 병합 질의가 실패하도록 시험 트리거를 걸어도 로그인은 204 이고, 출력에 비회원 키·이메일이 없으며, 속성은 지워진다. cms 사이트의 로그인은 그대로다(듣는 빈 없음).
- **P3B-16** (정리) `updated_at` 을 8일 전으로 고친 비회원 장바구니와 그 줄은 정리 함수를 부르면 사라진다. 6일 전 비회원 장바구니와 8일 전 회원 장바구니는 남는다. 정리 질의가 실패해도 함수는 던지지 않는다.
- **P3B-17** (코어, `RevocationTest`) 사용자 속성 없이 다른 속성만 있는 세션은 `/api/me` 에서 익명이고 남는다. `USER_ID` 만 있고 `AUTH_AT` 가 없는 세션은 지워진다. 기존 「세션_속성의_타입이_다르면_익명이_되고_세션이_지워진다」는 무수정 통과한다.

**게이팅·문서**

- **P3B-18** (`GatingTest`·`OpenApiFileTest`) cms 에서 새 경로 여덟 가운데 표본 다섯(GET 셋·POST 둘)은 지어낸 경로와 같은 404 몸이다. shop 기동의 `GuardCheck` 가 통과한다. OpenAPI 파일에 새 경로 여덟이 있고 `schema.d.ts` 가 맞는다.

**화면(vitest)**

- **P3B-19** (`ShopRoute.test`) 사이트를 읽는 동안 아무것도 그리지 않는다. cms·실패면 「찾을 수 없습니다」이고 storefront 모듈을 불러오지 않는다(동적 import 가짜가 0회). shop 이면 화면을 그린다. `/shop` 이 `PageView` 로 가지 않는다.
- **P3B-20** (`ProductList.test`·`ProductDetail.test`) 가격 표기(`12,000원`·「~」·「판매 준비 중」), 「품절」 글자, 정렬·쪽이 주소에 남는다. 그룹 둘을 고르면 맞는 조합의 가격·재고가 보이고, 판매 중 조합이 없는 조합은 「판매하지 않는 조합입니다」이고 단추가 꺼진다. 담기 본문은 `{variant_id, quantity}` 뿐이다. 204·404·422·429 의 문구.
- **P3B-21** (`CartPage.test`) 세 `status` 의 글자, 「변경」 본문이 `{quantity}` 뿐이다, 「빼기」는 확인 뒤 보낸다, 비우기, `over_limit` 문구, 빈 장바구니. 로그인·로그아웃이 `["shop"]` 쿼리를 지운다(`LoginPage.test`·`useMe` 시험에 한 줄씩).

**E2E·빌드**

- **P3B-22** (`e2e/shop-storefront.spec.ts`, 실제 jar)
  1. shop 사이트에서 관리자가 카테고리 둘(부모·자식)과 옵션 상품(색상 둘 × 사이즈 둘, 재고)을 만들어 공개한다.
  2. 다른 브라우저 문맥(익명)이 `/shop` → 부모 카테고리(자식 카테고리 상품이 보인다) → 상세로 간다. 옵션을 골라 2개 담는다. 「장바구니 (1)」을 본다.
  3. `/cart` 에서 수량을 3 으로 바꾸고 합계를 본다.
  4. 같은 문맥에서 회원으로 로그인해 `/cart` 에 그 줄이 그대로 있다(병합).
  5. 320px 에서 `/shop`·`/shop/p/<slug>`·`/cart` 의 가로 스크롤이 없다.
- **P3B-23** (같은 spec, ⑤) cms 사이트에서 익명이 `/`·게시판·`/shop`·`/shop/p/x`·`/cart` 를 돈다. 받은 JS 에 표지(`"/api/shop/"`·「장바구니에 담기」)가 든 것이 0이고, `/shop` 은 「찾을 수 없습니다」다. shop 사이트의 상세에서는 표지가 든 JS 가 하나 이상이다(양성 대조). 표지 함수 `hasStorefront` 를 `e2e/stack.ts` 에 둔다(`hasEditor` 꼴, 확인).
- **P3B-24** (빌드 출력) `npm run build` 에서 표지 둘은 `storefront-*.js` 에만 있다. 「larger than 500 kB」 0줄, 5.5 예산 안. `tests/html-sinks.test.sh` 예외 표 그대로. 묶음 크기 표(`index`·`AdminGate`·`shop`·`storefront`)를 결과에 적는다.

### 7.2 변이 시험 — 보안·재고·IDOR 논리만

고친 뒤 해당 시험이 Red 인지 실제로 돌려 본다. 원복 뒤 원본 사본과 `cmp` 로 같음을 본다(`git checkout` 을 쓰지 않는다 — 3-A2 관례). 그 밖(정렬·화면 문구)은 일반 시험만 둔다. **V1·V4 는 지키는 겹이 둘이다**(수량 변경의 읽기·쓰기 술어, 장바구니 행 잠금·합산 UPSERT). 한 겹만 빼면 다른 겹이 막아 Green 이다 — 그래서 함께 뺀다. 한 겹만 뺀 Green 은 결함이 아니다.

| # | 변이 | Red 가 나야 할 시험 |
|---|---|---|
| V1 | 수량 변경의 `cart_id = (…)` 술어를 **읽기·UPDATE 두 문장에서 함께** 뺀다 | P3B-12(남의 줄 404 자리 204) |
| V2 | 빼기 DELETE 의 주인 술어를 뺀다 | P3B-12 |
| V3a·V3b·V3c·V3d | 목록·상세 상품·상세 조합(`v.is_visible`)·담기 판정의 공개 술어를 하나씩 뺀다 | P3B-2·5·5·7 |
| V4 | **두 겹을 함께** 뺀다 — 장바구니 행 UPSERT 를 잠그지 않는 꼴(`ON CONFLICT DO NOTHING` 뒤 다시 읽기)로, 줄 쓰기를 원문처럼 「읽고 더해 절대값」으로 | P3B-8 경쟁(12 자리 8 또는 9) |
| V5 | 담기의 재고 비교를 뺀다 | P3B-7·8(422 자리 204) |
| V6 | `SessionContextRepository` 를 옛 판정(사용자 속성 없으면 지움)으로 | P3B-9·17(장바구니 줄이 `/api/me` 뒤에 사라진다) |
| V7 | 세션 만들기를 담기 처리기 첫 줄로 | P3B-9(404·422·429 뒤 세션 행) |
| V8 | 한도 셈을 뺀다 | P3B-10 |
| V9 | 병합의 비회원 장바구니 DELETE 를 뺀다 | P3B-15(비회원 행이 남는다) |
| V10 | 병합에서 회원 줄을 회원 장바구니 잠금 **앞에** 읽는다(합칠 값을 미리 계산) | P3B-15 경쟁(A×3 자리 A×2) |
| V11 | 합계에 `ok` 아닌 줄을 넣는다 / 단가 식의 `::bigint` 를 뺀다 | P3B-14(합계 값 / 500) |
| V12 | 정리 질의의 `user_id IS NULL` 을 뺀다 | P3B-16(회원 장바구니가 사라진다) |

### 7.3 바뀌는 기존 시험(스펙 변경 — 단언 완화가 아니다)

| 시험 | 바꿈 | 근거 |
|---|---|---|
| `MigrationTest` | 판 목록·마지막 판 `"22"`, 새 시험 「V22_…」 | V22 |
| `admin/SystemApiTest` | 판 목록에 `"22"` | V22 |
| `OpenApiFileTest` | 경로 여덟, 새 스키마 | B-1 |
| `commerce/GatingTest` | cms 404 행 다섯 | P3B-18 |
| `auth/AuthFixture` 의 기본 인자 | `--ondolithj.rate-limit.cart-guest-ip=100000` 한 줄 | 다른 시험이 127.0.0.1 에서 비회원 세션을 많이 만든다 |
| `auth/RevocationTest` | 새 시험 둘(P3B-17). 기존 시험은 무수정 | B-7 ④ |
| `auth/RateLimitTest` | 새 시험(P3B-10) | B-8 |
| 프런트 `LoginPage.test`·`useMe` 의 시험 | `["shop"]` 지우기 한 줄 | B-15 |
| 관리자 shop 화면의 `won` import | 경로만 바뀐다. 시험 단언은 그대로 | B-15 |
| `e2e/stack.ts` | `hasStorefront` 더하기 | P3B-23 |

권한 수·`MeTest`·`RolesApiTest`·`ReauthTargetsTest`(관리자 경로만 분류한다 — `ReauthTargetsTest` 「관리자_경로의_GET_이_아닌_처리기는_모두_분류되고…」, 확인)는 바뀌지 않는다.

### 7.4 불안정 위험

- 경쟁 시험(P3B-8·P3B-15)은 원시 연결이 잠금을 쥐고 `awaitLockWaiters(n)` 로 기다림을 확인한다. `sleep` 에 기대지 않는다. 시험 연결에만 `lock_timeout` 을 건다(3-A2 관례).
- 한도 시험은 분 창 경계에 걸리면 틀린다 — `RateLimitTest.withinOneWindow` 를 쓴다. 다른 시험은 한도를 100000 으로 띄운다(7.3).
- 정리 시험은 스케줄러 스레드를 기다리지 않고 함수를 바로 부른다.
- 병합 시험은 로그인의 CSRF 토큰 교체(`CsrfAuthenticationStrategy`) 뒤 새 토큰을 쓴다.
- E2E 는 익명 문맥과 관리자 문맥을 나눈다. 로그인 뒤의 `["shop"]` 쿼리 지우기가 없으면 옛 장바구니가 보일 수 있다 — P3B-21 이 먼저 잡는다.

---

## 8. 구현 첫 Task 에서 실측

Task 1 의 첫 Step 에서 임시 시험으로 재고, 결과를 이 절의 각 항목 아래 「결과(3-B)」 줄에 적는다(3-A2 13절 꼴). 결과가 추정과 다르면 그 결정의 처분을 다시 정하고, 사용자 확인 전 항목이면 보고한다. 판·API 는 context7 로 확인한다(CLAUDE.md).

1. **Spring Session JDBC 의 로그인 ID 바꾸기가 속성을 남기는가.** `ChangeSessionIdAuthenticationStrategy` 뒤에도 `ondolithj.cart_key` 가 그 세션에 있고 ID 만 바뀐다고 추정한다. B-12 가 여기에 기댄다. 다르면 로그인 처리기가 세션 전략 **앞에서** 키를 읽어 이벤트에 싣는다.
2. **`getSession(false)` 로 읽은 세션의 만료가 미끄러지는가.** 요청마다 마지막 접근 시각이 갱신된다고 추정한다. R-3(7일)의 「살아 있는 장바구니를 지우지 않는다」가 여기에 기댄다.
3. **만료된 `SPRING_SESSION` 행이 이 앱에서 실제로 지워지는가.** 앱 코드에 `@EnableScheduling` 이 없다(개요 3.1, 확인). Spring Session JDBC 가 자기 정리 작업을 따로 건다고 추정한다(주기 미확인). 위험 11 의 처분이 여기에 기댄다. 지워지지 않으면 회원 세션에도 있는 기존 결함이므로 따로 보고하고, 3-B 에서 고치지 않는다.
4. **비회원 `SESSION` 쿠키의 속성.** HttpOnly·SameSite=Lax 는 로그인 세션과 같은 직렬화기라 같다고 추정한다. `Max-Age` 가 없다(브라우저 세션 쿠키)고 추정한다 — R-3 에 적는다.
5. **`ON CONFLICT (user_id) DO UPDATE … RETURNING id`** 가 충돌 때 기존 id 를 돌려주고 그 행을 잠가 둘째 UPSERT 가 기다리는가.
6. **병합 한 문장**(2.4 3)의 결과와, 회원 장바구니 행 잠금 뒤의 문장이 그 뒤 커밋된 회원 줄을 보는가(READ COMMITTED 문장 스냅숏). V10 이 Red 가 되는지로도 본다.
7. **Jackson 3**: `variant_id` 의 UUID 아닌 글자가 400 인가 422 인가. `quantity` 의 `"3"`·`3.0`·`1e3` 은 3-A2 R-1 의 결과(문자열도 받는다)와 같다고 추정한다.
8. **합산 UPSERT 가 999 를 넘길 때** 23514 와 제약 이름 `cart_items_quantity_check` 가 오는가. 그사이 조합이 지워졌을 때 23503 과 `cart_items_variant_fkey` 가 오는가.
9. **Rollup 의 chunk 이름**: `features/storefront/index.tsx` 가 `storefront-*.js` 인가(관리자 `shop/index.tsx` 가 `shop-*.js` 였다 — 3-A2 결과). 5.5 표지 판정은 파일 이름이 아니라 내용이라 결과와 무관하다.

---

## 9. Task 나누기 — Task 다섯

PR 하나(`feat/phase3b-storefront`, V22)다. Task 마다 TDD 로 돌고, 그 Task 의 변이를 그 Task 에서 돌린다. **경로를 더하는 백엔드 Task 는 그 커밋 안에서 `OpenApiFileTest`·`openapi.json`·`schema.d.ts` 를 맞춘다**(3-A1·3-A2 관례).

| Task | 내용 | 먼저 실패시킬 시험 |
|---|---|---|
| 1 | 8절 실측(임시 시험, 결과는 8절에), V22, `SearchTerms` 공개, `StorefrontController`(목록·상세·카테고리), `GatingTest` 행 | P3B-1~6·18(상품 읽기 몫). 변이 V3a·V3b·V3c |
| 2 | `SessionContextRepository` 판정, `RateLimitProperties.cartGuestIp`·전용 제한기, `Options` 공개, `CartController` 의 보기·담기, `AuthFixture` 인자 | P3B-7~11·14·17·18(장바구니 몫). 변이 V3d·V4·V5·V6·V7·V8·V11 |
| 3 | 수량·빼기·비우기, `LoginSucceeded`·`LoginController` 한 줄·`CartMerge`, `CartSweep`, `./mvnw -q -B test` 전체 | P3B-12·13·15·16. 변이 V1·V2·V9·V10·V12 |
| 4 | `won` 옮기기, `ShopRoute`·`App.tsx` 네 줄, storefront chunk(목록·상세·띠), 로그인·로그아웃 쿼리 지우기 | P3B-19·20, P3B-21 의 쿼리 지우기 몫 |
| 5 | `CartPage`, E2E `shop-storefront.spec.ts`(P3B-22·23), 빌드 출력(P3B-24), `mise run test` 전체, 문서(`docs/decisions.md` 「Phase 3-B 구현 결과」 — 1-A 문장 「익명 요청은 성공한 담기 전까지 세션을 만들지 않는다」 포함, 부록 A FR-603·614·615 행, 부록 B P-301~P-305·P-401~P-404 행) | P3B-21~24 |

---

## 10. 이후 단계가 기대는 것

| 뼈대 | 3-B 가 만든 것 | 다음 단계가 더할 것 |
|---|---|---|
| 장바구니 | `carts`·`cart_items`, 주인 술어, 줄 `status` 판정 | 3-C: 주문서(P-405)가 같은 줄 질의·`status` 로 「살 수 없는 품목이면 장바구니로」(원문 19). 주문 생성 뒤 산 줄을 지운다. **장바구니 행을 `orders` 앞에 잠그기를 권한다** — 주문서를 쓰는 동안 담기와 줄을 선다. 장바구니 화면에 「주문하기」·배송비 |
| 세션 | 성공한 비회원 담기에서만 세션, `SessionContextRepository` 의 익명 세션 | 3-C·3-D: 비회원 주문 생성·결제 대기(`pending_order_id`)도 같은 「상태를 만드는 POST」 규칙. **비회원 주문을 만들 때 세션 ID 를 바꾼다**(세션 고정 — R-19). 3-F: 비회원 조회 grant 도 같은 세션 |
| 병합 | `LoginSucceeded` 이벤트 | 다른 상태(결제 대기 등)를 로그인 때 옮겨야 하면 같은 이벤트를 듣는다 |
| 금액 | 보기의 `long` 합계·`over_limit` | 3-C: 주문 생성이 같은 단가 식(`::bigint`)과 `Money` 로 다시 셈하고, 20억 초과는 422(CQ6). 판매 중 조합의 단가 불변식을 잠금 아래에서 다시 본다(A2-1) |
| 재고 | 담기·수량의 안내 판정 | 3-C: 주문 생성이 조합을 id 순 `FOR NO KEY UPDATE` 로 잠그고 다시 본다. 담기의 FK `KEY SHARE` 와 다투지 않는다(B-17) |
| 조합 지우기 | `cart_items.variant_id` CASCADE·색인 | 3-C: 「주문이 가리키지 않는 판매 중지 조합 지우기」(A2-2 `ponytail:`)가 장바구니 줄을 함께 지운다 — 막히지 않는다 |
| 정리 작업 | `CartSweep`(`Views` 꼴) | 3-D·3-E·3-F 의 만료 작업이 같은 꼴(CQ9 (ㄱ)) |
| 공개 화면 | storefront chunk, `ShopRoute`, `won` | 3-C~3-H 의 공개 화면(주문서·결제·주문 조회)이 같은 chunk 의 표에 행을 더한다 |
| 측정 | — | Phase 3 끝: 익명 목록·상세·검색(가격 정렬 포함), 담기(세션 행 비용), 장바구니 행 수 |

---

## 11. 원문·개요와 달라지는 곳

| 원문·개요 | 이 스펙 | 근거 |
|---|---|---|
| 원문 `owner()` 는 장바구니 보기(GET)에서도 키를 만들어 세션에 넣는다 | 성공한 비회원 담기에서만 | CQ3 (가), B-7 |
| 원문 담기는 장바구니 행 잠금 아래에서 읽고-더하고-절대값 쓰기 | 장바구니 행 잠금 + 합산 UPSERT 한 문장 | 줄 쓰기만으로도 경쟁에 안전하다 — 두 겹(B-9) |
| 원문 `MergeCarts` 는 호출처가 없다(로그인 때 합치지 않는다) | 로그인 이벤트로 합친다 | 원문 50 결정(B-12) |
| 원문 부분 UNIQUE 색인 둘 | 보통 UNIQUE | 뜻이 같다(R-13) |
| 원문 정렬 `price` 는 기본가 | 판매 중 조합의 최저 단가 | 화면 가격과 같은 값(R-9) |
| 원문 검색 `ts_rank` 순, 경로 `/shop/search` | 목록 API·화면의 `q`, 정렬은 `sort` 그대로 | 비용·화면 하나(B-3, R-11) |
| 원문 쪽 번호는 100쪽에서 접는다 | 1~100 밖은 422 | 세지 않는 목록이라 마지막 쪽을 모른다(R-10) |
| 원문 장바구니 합계는 모든 줄 | `ok` 줄만, 20억 초과 표시 | 판매 중지 조합은 단가 불변식 밖(B-11) |
| 원문 장바구니 정리 없음 | 비회원 장바구니 7일 정리 | 위험 11(B-13) |
| 원문 15 4.3-2 에 장바구니 한도 없음 | 새 세션 담기 IP 분당 10 | 위험 11(B-8) |
| 원문 장바구니 행 상한 없음 | 100가지 | B-8 ② |
| 원문 P-401 「1회 담기 수량 상한 미확정」 | 1~999(원문 86 5.1), 줄 합도 999 | 개요 5.2 |
| 원문 P-306 공개 사진 `private, max-age=86400` | `no-store`(Q22) | 사용자 확인 전(B-14) |
| 원문 P-401 응답은 배지 조각 또는 302 | 204, 화면이 다시 읽는다 | 이 저장소 쓰기 관례(R-17) |
| 원문 P-403·P-404 는 `PATCH`·`DELETE`(폼은 `_method`) | `POST …/items/{id}`·`POST …/items/{id}/delete` | 이 저장소 관례(3-A2 의 `…/delete`) |
| 개요 1.2 P-305 `/shop/search` | `/shop?q=` | R-11 |
| 1-A 「익명 요청은 세션을 만들지 않는다」 | 「성공한 담기 전까지」 | CQ3 (가) — `decisions.md` 에 적는다(Task 5) |

---

## 12. 승인 전 해석(Ruling 후보)·사용자 확인 전·Review Focus 후보

| # | 해석 | 이유 | 바꾸면 |
|---|---|---|---|
| R-1 | **재고 수를 공개한다** — 상세 `stock`, 담기 422 「남은 수량 N개」, 장바구니 `stock`·수량 칸 `max` | 원문 P-304·P-401 그대로. 셋 가운데 하나만 숨기면 나머지가 같은 정보를 낸다 — 한 정책이어야 한다 | 유무만: 상세 `sold_out` 불리언, 422 문구에서 N 을 빼고, 장바구니 `max` 는 999. 경쟁사가 판매 속도를 재지 못하지만 「몇 개까지 살 수 있나」를 손님이 모른다 |
| R-2 | **병합은 로그인 이벤트에서 한다.** 실패하면 로그인은 그대로이고 비회원 줄을 잃는다 | 원문 50 「로그인 시」. 코어 두 줄. GET 이 상태를 바꾸지 않는다 | 로그인 뒤 첫 장바구니 요청에서(코어 무수정, GET 쓰기, 로그아웃하면 잃는다) |
| R-3 | **비회원 장바구니 수명**: 세션(12시간 미끄러짐, 브라우저를 닫으면 끝나는 쿠키 — 8절 4)이 살아 있는 동안 닿는다. 행은 마지막 담기 7일 뒤 지운다 | 세션이 끝나면 행에 닿을 길이 없다. 7일은 미끄러지는 세션이 담기 없이 살아 있을 기간보다 넉넉하다(추정) | 일수 상수 하나. 세션 쿠키에 `Max-Age` 를 주면 회원 세션도 바뀐다(1-A) |
| R-4 | **새 세션을 만드는 담기만 IP 분당 10** | 위험 11 의 행은 새 세션에서 생긴다. 사내망 손님의 첫 담기 10명/분 | 설정 `ondolithj.rate-limit.cart-guest-ip`. 모든 담기를 세면 사내망이 막힌다 |
| R-5 | 장바구니 100가지 | 공개 GET 응답·3-C 잠금 수를 묶는다 | 상수 하나 |
| R-6 | 병합 자르기는 원문 `MergeQuantity` 그대로 — 회원 줄도 재고까지 준다, 재고 0 인 비회원 줄은 버린다, 판매하지 않는 줄도 옮긴다, 행 상한을 보지 않는다(최대 200) | 원문 결정·코드 | 재고 0 줄을 수량 1 로 남기기 / 병합에도 상한 |
| R-7 | 합계는 `ok` 줄만, 20억 초과는 `over_limit`. 담기는 막지 않는다 | 3-C 가 주문 때 막는다(CQ6) | 담기에서 합계 상한 422 |
| R-8 | `unavailable` 줄은 단가·재고·소계·slug·사진이 `null` 이다. 이름·라벨·수량만 | 판매 중지 조합은 단가 불변식 밖이고, 숨긴 상품은 링크·사진이 404 다 | 단가를 보이면 음수·20억 초과가 보일 수 있다 |
| R-9 | 가격 정렬·표시는 판매 중 조합의 최저 단가 | 화면이 보이는 값과 차례가 같다 | 원문처럼 기본가 — 표시와 차례가 어긋난다 |
| R-10 | 쪽 20개, `page` 1~100 밖 422 | 원문 「100쪽에서 접는다」를 API 로 옮긴 것 | 고쳐 받기(게시판 검색 꼴) |
| R-11 | 검색은 목록 API·화면의 `q` 다. 최신순이 기본이고 순위가 없다 | 술어 한 벌, `ts_rank` 비용 없음 | `/shop/search` 경로 하나 더 |
| R-12 | 판매 중 조합이 없는 공개 상품도 목록에 보인다(「판매 준비 중」) | 원문 그대로 | 목록 술어에 「판매 중 조합 있음」 |
| R-13 | 보통 UNIQUE(원문 부분 색인 대신) | NULL 여럿을 받는다 — 3-A2 실측 | — |
| R-14 | 판매하지 않는 줄의 수량 변경은 422, 빼기만 된다 | 숨긴 상품의 수량을 늘릴 까닭이 없다 | 줄이기는 허용 |
| R-15 | 쇼핑몰·장바구니 진입 메뉴는 운영자가 1-C4 메뉴에 단다. 공개 머리글은 바꾸지 않는다. 「장바구니 (n)」는 쇼핑몰 화면 위 띠에만 | 머리글은 cms 와 같은 `index` 다(CQ12) | 머리글 배지를 lazy 로 |
| R-16 | **공개 상품 사진 `no-store` 유지**(B-14 표) | Q22 를 바꾸는 것은 사용자 몫이다 | (나) 원문 `private, max-age=86400` 이 가장 작은 바꿈이다 |
| R-17 | 장바구니 쓰기는 204 이고 장바구니를 싣지 않는다 | 이 저장소의 쓰기 관례, 화면이 다시 읽는다 | 200 + 장바구니(왕복 하나 줄인다) |
| R-18 | 담기·수량의 재고 판정은 잠그지 않은 읽기다 | 원문 그대로 — 안내용, 3-C 가 잠그고 다시 본다 | — |
| R-19 | 세션 고정으로 심은 비회원 장바구니가 로그인 때 합쳐지는 것을 받아들인다 | 장바구니에 개인정보가 없다. 로그인은 ID 를 바꾼다 | 로그인 때 병합 대신 버리기(원문 50 과 어긋난다) |
| R-20 | 공개 목록 색인을 두지 않는다 | 상품 수천 개 안팎은 정렬이 싸다(추정, 원문 12 「2,000개를 넘는 상점은 드물다」) | 부분 색인 하나 |
| R-21 | 공개 GET 에 요청 한도가 없다 | 게시판 공개 목록·검색과 같다 — Phase 4 | 검색만 IP 한도 |
| R-22 | 수량 변경은 절대값이다. 같은 줄의 동시 두 변경은 늦은 쪽이 남는다 | 사용자가 칸에 적은 값을 그대로 둔다(원문) | 증감 칸 |

**최종 보고 항목**(사용자 확인 전 — 주 세션이 사용자에게 올린다): **R-1**(재고 수 공개), **R-2**(병합 시점·실패 처분), **R-3**(비회원 장바구니 수명 7일), **R-4**(새 세션 담기 IP 분당 10), **R-16**(공개 상품 사진 `no-store` — 3-A2 R-22 의 답). CQ3 자체가 사용자 확인 전이므로 B-7 ④(1-A 문장 좁히기)도 그 안이다.

**Review Focus 후보**(독립 검토에게)

1. **세션이 생기는 자리가 하나뿐인가**(B-7 ②, 2.1 6). 실패 다섯 갈래(400·403·404·422·429)와 GET 넷, 수량·빼기·비우기에서 세션 행이 0인지, `@AuthenticationPrincipal` 해석이 세션을 만들지 않는지.
2. **`SessionContextRepository` 를 좁힌 판정**(B-7 ④). 짝이 없는 세션·타입이 다른 세션은 여전히 지워지는지, 익명 세션이 어디서도 로그인 상태로 읽히지 않는지(`Reauth`·`containsContext`).
3. **병합**(B-12, 2.4). 이벤트를 내는 자리(세션 전략 뒤), 잠금 순서, 합치기 SQL 의 자르기, 실패를 삼키는 범위, 8절 1 의 가정.
4. **소유 술어**(B-10). 수량의 읽기·쓰기 두 문장과 빼기·비우기 모두에 술어가 있는지, 키 없는 익명이 질의 없이 끝나는지.
5. **공개 목록 질의**(B-2). 최저 단가 정렬의 비용, `WITH RECURSIVE … UNION`, `::bigint`, `NULLS LAST` 와 `id` 보조 정렬로 쪽이 흔들리지 않는지.
6. **표지 E2E**(P3B-23). 표지 둘이 `index` 에 우연히 들어갈 길(공용 모듈로 끌려간 코드)이 없는지.
