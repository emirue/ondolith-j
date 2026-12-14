# Phase 3-I 설계 — 재고 작업·QR

작성 2026-12-14(초안), **2026-12-15 확정본** — 독립 검토(Critical 1·Important 6·Minor)를 코드에서 다시 확인해 반영했다. 6절 「사용자 확인 전」은 답을 받기 전이다. 코드·빌드·시험은 하지 않았다. 원문 ondolith 는 읽기만 했다.

- **입력**: 개요 3-I 절(`2026-12-10-phase3-commerce-overview.md:312-318`)·CQ21(:427)·화면 표(:103-105), 원문 10 FR-620~624·627(10:159-166), 13 「A-513~A-517 재고 관리」(13:583-732), 19 A-514~A-516(19:3840-3974), 50 「재고·QR」(50:271-279), 80 Phase 3 완료 기준(80:191-195), 81 W3-37~44(81:327-333), 86 5.18·5.21(86:132·136), 21 QR 행(21:72). 원문 코드는 근거로만 읽었다: `internal/commerce/scan.go`·`queries/scan.sql`, `internal/admin/handlers_scan.go:300-440`·`qr.go`·`qr_test.go`.
- **표기**: 「확인」 = 파일·응답을 직접 본 사실, 「추정」, 「미확인」. 원문 `NN:줄` = 원문 `docs/NN-*.md`. **번호**: 결정 `PI-n`, 완료 기준 `P3I-n`, 사용자 확인 전 `RI-n`.
- **검토 반영 자리**: C-1 → PI-11·RI-8·P3I-12 / I-1 → PI-5·2절 A-517·P3I-11 / I-2 → PI-7·2절 / I-3 → 0절·3절·RI-2 / I-4 → 3절·P3I-2 / I-5 → PI-6 / I-6 → RI-4·P3I-11 / Minor → PI-2·4·5·6·8, 5절, 6절 끝 「한계」. 초안의 `파일:줄` 어긋남은 다섯을 고쳤다: 개요 CQ21 :426 → :427, `VariantsController.java:61` → :62, `OrderViewModule.java:6-8` → :7-8, 「만료 복원 :44」 → RESTORE 정의 :44-45 와 부르는 곳 셋(3절), RI-3 의 「3-H2 PX-4」 → 3-H2 스펙 2.2 ③(:87).

## 0. 범위

- **한 PR**: A-517 재고 목록(상품 좁히기 포함)과 그 행 폼 둘(A-514 입고·A-515 조사), A-513 QR 라벨, A-516 피킹 대조, 식별 함수 하나, 조합별 출고 대기 수(PI-11).
- **마이그레이션 없음.** V31 은 3-H3 가 썼다(`V31__return_split.sql`, 확인). 다음 번호는 **V32** 다. 3-H2 스펙:25 의 「3-J 후보는 V31」은 지난 사실이다(그 문서는 고치지 않는다).
- 권한 셋은 이미 심겨 있다(확인): `product.manage`(V20:16), `product.view`(V21:75), `order.update`(V25:43).
- **새 의존성 하나**: `com.google.zxing:core`(PI-2). 프런트에는 의존성을 더하지 않는다.
- **브랜치**: `feat/phase3i-stock` 은 3-H3 브랜치(`feat/phase3h3-waive-split-return`) 위에 쌓였다. main 에는 3-H3 가 아직 없다(확인 — `git log main..HEAD`).
- **범위 밖**:
  - 카메라 디코더(50:279 「전용 스캐너 먼저」)
  - 라벨 매수·조합 고르기(RI-5)
  - 교환품 피킹(RI-3)
  - 피킹 진행의 서버 저장(RI-2)
  - 출고 대기를 서버가 빼서 조정하기(RI-8 (다))
  - A-501 행의 「재고」 링크(13:661 — A-501 → A-502 → 「이 상품의 재고」로 닿는다)
  - 세션형 실사(50:277)
  - 실제 스캐너·인쇄 실측(미실행 — 5절)
  - 메모리 측정(Phase 3 끝에 한 번 — 개요 6절)

## 1. 결정

| # | 결정 | 근거 | 버린 대안 |
|---|---|---|---|
| **PI-1** | **파일.** 새로 만드는 것: `commerce.catalog.StockController`(A-517·A-514·A-515·A-513. 식별 `exact` 는 `public static` — 피킹이 부른다. 출고 대기 SQL 조각 `OUTBOUND` 는 이 클래스 안에서만 쓴다), `commerce.order.PickController`(A-516). 프런트는 `shop/StockPage.tsx`·`LabelsPage.tsx`·`PickPage.tsx`(+시험). 고치는 것: `shop/index.tsx`, `AdminLayout.tsx`(`ADMIN_SCREENS` 세 행, h1·로그아웃·nav 에 `print:hidden`), `ProductEditPage.tsx`(링크 둘 「QR 라벨」·「이 상품의 재고」), `OrderPage.tsx`(「피킹 대조」 링크), `OplogPage.tsx`(문구 한 줄), `OperationLog.Action`(`ORDER_PICK`), `pom.xml` | 커머스 코드는 패키지째 shop 에서만 등록된다(CommerceModule.java:7-8 — 클래스마다 조건 표시가 없다). 피킹은 `orderview` 가 아니라 `order` 에 둔다 — cms + 주문 있음 모드는 A-504·A-505 의 GET 만 남긴다(OrderViewModule.java:7-8). 다른 패키지가 부르는 `public static` 은 선례가 있다(`Options.label`, Options.java:121 — `cart` 가 부른다) | 화면마다 컨트롤러 하나씩 — 식별 함수를 셋이 나눠 쓴다 |
| **PI-2** | **QR 라이브러리 = ZXing core**(CQ21 (가)의 확인 결과). 2026-12-14 조회 판은 3.5.4 다. Task 1 이 넣기 직전에 판·OSV 를 다시 조회하고, 더 새 GA 가 있으면 그 판을 쓴다(Tika·TwelveMonkeys 꼴 — decisions.md:1130).<br>**인코딩은 한 줄**: `new QRCodeWriter().encode(id.toString(), BarcodeFormat.QR_CODE, 0, 0, Map.of(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M))`.<br>context7 확인(2026-12-15): `QRCodeWriter.encode` 소스는 `MARGIN` 힌트가 없으면 여백 4, `ERROR_CORRECTION` 힌트가 없으면 L 이다 — 그래서 M 을 명시한다(원문 `qr.go` 가 `qr.M`). `renderResult` javadoc 은 width·height 가 양수가 아니면 배율을 두지 않는다고 적는다(0·0 이면 모듈당 1). 음수 크기는 쓰지 않는다(처리 방식 미확인).<br>결과 `BitMatrix` 는 여백을 포함해 **37×37(3판 29 + 8)** 이다 — 검토자 실측이고, Task 1 시험이 고정한다 | P3I-5 를 같은 라이브러리의 **복호**로 증명할 수 있다. 원문 시험은 격자를 라이브러리 인코딩과 견줬다(`qr_test.go` 「그림만 보고는 알 수 없다」). 대조 근거는 아래 표 | `Encoder.encode` + `renderResult` 두 단계 — 같은 결과를 두 줄로 쓴다. Nayuki `qrcodegen` 1.8.0 — 가장 작지만 판이 4년 8개월 없고(CLAUDE.md 「유지 상태」), 복호 시험에 둘째 의존성이 든다. 직접 만든 인코더(CQ21 (나)). 프런트 라이브러리(CQ21 (다)) — 원문이 거부한 까닭(「JS 없이 인쇄」, 50:278)은 SPA 에서 성립하지 않지만, 관리 chunk 가 커지고 개요 결정과 갈린다 |
| **PI-3** | **라벨은 서버가 좌표를, 화면이 `<svg>` 를 맡는다.** 서버는 조합마다 JSON 칸 둘을 싣는다. `size` 는 `BitMatrix` 너비(여백 포함 모듈 수)이고, `path` 는 검은 모듈의 가로 연속을 `M{x} {y}h{w}v1h-{w}z` 로 이은 글자다(원문 `qr.go` 의 가로 묶기 꼴). React 는 `<svg viewBox="0 0 {size} {size}" shape-rendering="crispEdges"><path d={path}/></svg>` 로 감싼다. 상품명·조합·SKU 는 SVG 밖의 React 글자다. 한 요청에 그 상품의 조합을 전부 싣고, 숨긴 조합·품절 조합도 넣는다(원문 `handlers_scan.go` 「품절 조합에도 라벨은 필요하다」) | **CSP 가 `img-src 'self'`** 라 `data:`·`blob:` 그림이 막힌다(vite.config.ts:10). 조합마다 `<img>` 를 부르면 관리자 IP 분당 60회(RateLimitProperties.java:13)에 걸린다. 조합 상한은 2,000 이다(VariantsController.java:141). HTML 주입 지점은 지금 `RichHtml` 하나뿐인데(RichHtml.tsx:17), 이 안은 그 수를 늘리지 않는다 — `path` 는 속성 값이라 React 가 이스케이프한다. 원문 「서버에서 SVG」와 글자로 다르다 → **RI-1** | SVG 글자를 `dangerouslySetInnerHTML` 로 넣기 — 주입 지점이 하나 는다. 조합별 `image/svg+xml` GET — 한도·요청 수. `data:` URI — CSP 를 넓혀야 한다 |
| **PI-4** | **식별 함수 하나 = 정확 일치**(FR-627, 13:604-622, 50:276, W3-43 「식별 함수 하나 … A-516·A-517 이 그 함수만 쓴다」).<br>`public static List<UUID> exact(JdbcClient jdbc, String q)` — `q` 는 부르는 쪽이 `SiteName.strip` 으로 가장자리를 자르고 1~200자·NUL 없음을 본 값이다(SKU·바코드 저장과 같은 자르기 — SiteName.java:24-25, VariantsController.java:91. NFC 변환은 없다, 확인).<br>SQL 한 문장: `SELECT v.id FROM product_variants v WHERE v.id = ? OR v.sku = ? OR v.barcode = ? ORDER BY v.id`. 첫 인자는 `q` 가 UUID 꼴(`8-4-4-4-12` 16진, 대소문자 무관 — 정규식)일 때만 `UUID.fromString(q)` 이고, 아니면 null 이다. 꼴 검사 없이 `::uuid` 로 바꾸면 22P02 로 500 이 난다. `UUID.fromString` 은 「1-1-1-1-1」 같은 짧은 꼴도 받으므로 정규식이 먼저다.<br>**A-516 은 이 함수만 부른다**(이름 일치 없음). A-517 은 이 함수가 빈 목록일 때만 이름 부분 일치로 내려간다(목록 전용 SQL — PI-7). 노출 여부로 거르지 않는다(13:667) | 원문 50:276, 13:615-620(SKU 끼리·바코드끼리만 DB 가 유일성을 막는다 — 한 조합의 SKU 와 다른 조합의 바코드가 같을 수 있다). 정확 일치는 셋 다 색인을 탄다(PK, V21:40-41 UNIQUE). 이름 일치는 products 를 순차 탐색한다 — `ponytail:` 에 「상품 수만 개에서 느려지면 pg_trgm」을 적는다(원문 scan.sql 과 같은 한계) | 개요 3.1 의 `SearchTerms`(접두 tsquery) — 관리 목록은 ILIKE 가 관례이고, 원문은 부분 일치다. 정확·이름을 CTE 하나로 — 피킹이 이름 갈래를 쓰지 않는다 |
| **PI-5** | **A-514 입고** `POST /api/admin/shop/stock/receive {variant_id, quantity}`.<br>칸: `variant_id` 꼴이 틀리면 **400**(본문 UUID 변환 실패 — 원문 19:3917 의 422 와 다르다. 이 저장소의 본문 바인딩 관례), 빠지면 422 `errors.variant_id`(조사도 같다). 수량은 1~10,000(19:3852), `BigDecimal` + `Money.priceError`(VariantsController.java:62·185 꼴).<br>한 트랜잭션: `UPDATE product_variants SET stock = stock + ?, updated_at = now() WHERE id = ? RETURNING product_id, option_values, stock` **한 문장**. 0행이면 404. 22003(int 넘침)은 422 「재고가 너무 큽니다」(VariantsController.java:235 문구). 이어 slug·옵션 그룹을 읽어 `recordInTx` 로 남긴다(CQ13). 응답 200 `{stock}`. 숨긴 조합도 받는다.<br>**중복 제출**: 서버에 멱등 키를 두지 않는다. 화면이 제출 중 폼을 잠그고, 응답을 받지 못하면 그 행을 다시 읽어 「반영됐는지 확인하세요」를 띄운다(2절) | 19:3880(단일 문장)·3881(건별 독립 트랜잭션), W3-38. 받지 않는 칸(재고 값·SKU·상품 id — 19:3857-3864)은 「모르는 칸은 읽지 않는다」 관례대로다(MenusController.java:52). 잡는 잠금은 조합 한 행뿐이라 잠금 순서(개요 2.0 8)를 벗어나지 않는다 | A-503 `variants` 경로를 다시 쓰기 — 상품 행 잠금·옵션 검사·행 목록 본문이 딸려 와 스캔 한 건에 무겁다. 멱등 키 표(V32) — 표·만료·정리가 딸려 오고, 입고는 사람이 결과 문구로 바로 확인한다 |
| **PI-6** | **A-515 조사** `POST /api/admin/shop/stock/count {variant_id, counted, ledger, memo?}`.<br>칸: `variant_id` 꼴 400(PI-5 와 같다). 실측 0~1,000,000(19:3898). **장부 0~2,147,483,647(int 칸) — 밖이면 422.** 메모 ≤ 200자(`SiteName.optionalError` — VariantsController.java:187 꼴).<br>`UPDATE product_variants SET stock = stock + ?, updated_at = now() WHERE id = ? AND stock = ? RETURNING product_id, option_values, stock` **한 문장**. 조정 Δ = 실측 − 장부는 서버가 셈하고, 본문에 `delta`·`stock` 이 실려도 읽지 않는다. Δ = 0 도 같은 문장을 탄다 — 원문의 따로 읽는 갈래(scan.go:195-209)를 두지 않는다.<br>0행이면 조합이 있는지 다시 읽어, 없으면 404, 있으면 409 「재고가 방금 바뀌었습니다. 다시 세어 실측을 넣으세요」(19:3919). **409 본문에 재고를 싣지 않는다** — 화면이 그 조합 한 행을 다시 읽는다(2절, 원문 「그 조합 한 행으로 다시 그린다」).<br>기록은 `recordInTx` 로 장부·실측·조정·출고 대기(PI-11)·메모를 남기고, Δ = 0 도 남긴다(19:3920·3922).<br>**한계(`ponytail:` 주석)**: 값 비교라 10 → 9 → 10(ABA — 세는 동안 팔리고 취소 복원으로 돌아옴 등)을 잡지 못한다. 판 칸(V32)이 필요해지면 올린다 | 19:3928-3929(delta 로 쓰고 WHERE 로 잠근다), W3-39. 23514 는 생기지 않는다(결과가 곧 실측 ≥ 0). Δ 는 int 안이다(실측 ≤ 10⁶, 장부 ≥ 0). 실측과 장부가 뜻하는 것이 다를 수 있다 → **RI-8** | 절대값 대입 — 세는 동안 팔린 몫을 지운다(13:706) |
| **PI-7** | **A-517 목록** `GET /api/admin/shop/stock?q=&product=&page=`(`product.view`).<br>`q` 는 PI-4 의 자르기·검사(200자 초과·NUL 은 422 — ProductsController.java:218-224 와 같다). `product` 는 UUID 질의 매개변수다 — 꼴이 틀리면 **400**(질의 매개변수 관례 — ApiErrors.java:54-61. 경로 변수만 404). `page` ≥ 1.<br>질의: `q` 가 있으면 `exact`(1)·행(2)·옵션 그룹(3), `q` 가 비면 `exact` 를 건너뛴다(둘). 행 SQL 은 하나다: `product` 거르기를 정확·이름 두 갈래 모두에 걸고, `exact` 결과가 있으면 `v.id = ANY(ids)`, 없으면 이름 ILIKE(빈 패턴이면 전부). 정확 일치가 이기고, 그것이 `product` 밖이면 결과가 없다(이름으로 내려가지 않는다). 차례는 `p.name, p.id, v.created_at, v.id`, 한 쪽 50행 + `has_next`(ProductsController.java:62·232 꼴). 옵션 그룹은 `product_id = ANY`(CartLines.java:115-118 꼴), 조합 표기는 `Options.label`.<br>행 칸: `variant_id, product_id, product_name, option_label, sku, barcode, stock, outbound, visible`(`visible` = 상품·조합 둘 다 노출). 목록 칸 `exact` = 정확 일치 갈래였는지. 상태를 바꾸지 않는다 | 13:657-687, 13:661-662(`product` 좁히기 — A-502 의 「이 상품의 재고」가 쓴다, 13:389), FR-624, NFR-105(질의 수가 행 수와 무관) | 행마다 옵션 그룹 질의 — N+1 |
| **PI-8** | **A-516 피킹**(`order.update`, 15:129). 서버는 **아무 행도 바꾸지 않는다**. 진행 상태는 화면이 들고 다닌다.<br>**GET** `/api/admin/shop/orders/{orderNo}/pick` → `{lines:[{variant_id, product_name, option_label, quantity}]}`. `GROUP BY i.variant_id` 로 `min(i.product_name)`·`min(i.option_label)`·`sum(i.quantity − i.settled_quantity)` 를 읽고 합이 0 보다 큰 줄만, 차례는 `min(i.created_at)`. 한 주문에 같은 조합 행이 둘일 수 없다는 DB 제약은 없다(V23:37-55). 지금은 장바구니의 `UNIQUE (cart_id, variant_id)`(V22:24) 덕에 생기지 않는다(추정). 주문번호 꼴이 틀리거나 없으면 404, 상태가 `paid`·`preparing` 이 아니면 409 「피킹할 수 있는 주문이 아닙니다」(RI-3).<br>**POST** 같은 경로 `{code, quantity?, counted:{variant_id:n}}`. 아래 차례로 본다.<br>① 주문 404 · 409(GET 과 같다)<br>② 칸 — `code` 는 PI-4 자르기 뒤 1~200자·NUL 없음(422 `errors.code`), 수량 1~999·없으면 1(422 `errors.quantity`), `counted` 는 키가 목록 안이고 값이 0~남은 수량(422 `errors.counted`). ② 는 기록하지 않는다 — 꾸민 입력이거나, 그 사이 환불로 남은 수량이 줄었다. `counted` 키의 UUID 꼴 오류는 400<br>③ `exact(code)` — **정확 일치만**<br>④ 0개 → 422 「이 주문에 없는 상품입니다」<br>⑤ 둘 이상 → 422 「여러 상품에 해당하는 코드입니다. QR로 다시 스캔하세요」<br>⑥ 목록 밖 조합 → 422 「이 주문에 없는 상품입니다: {상품명}」<br>⑦ `quantity > 남은 − counted` → 422 「주문 수량({n}개)을 넘었습니다」<br>④~⑦ 은 모두 `record` 로 남긴다. 통과하면 200 `{counted, complete}` 이고, `complete` 면 「피킹 대조 완료」를 `record` 로 **한 줄** 남긴다. 완료가 아닌 통과는 기록하지 않는다(0줄).<br>⑥ 의 상품명은 `product.view` 가 없는 `order.update` 에게 다른 상품(숨긴 상품 포함)의 이름을 알려준다 — **받아들인다**(관리 화면 안이고, 무엇을 잘못 집었는지 알려야 한다) | 19:3936-3974, W3-40, 14:200(대조는 확인이지 전이가 아니다). 목록은 남은 수량이다(V27:9-10, 원문 86 5.21 「환불한 물건까지 출고됐다」). 비교는 뺄셈으로 한다(86 5.18 — 덧셈 넘침). 진행을 화면에 두는 까닭은 원문 handlers_scan.go:329-330 「서버에 세션 상태를 두면 두 사람이 서로 덮어쓴다」. 잠그지 않는다 — 쓰는 행이 없다. 기록이 커밋 뒤 따로인 까닭: 상태를 바꾸지 않는 동작이라 CQ13 (가)의 「돈·재고 동작」 밖이다. 「이미 대조 완료 409」(19:3964)는 두지 않는다. **원문 코드에도 없다(확인)** → **RI-2** | 서버에 피킹 행(V32) → RI-2 (ㄷ). 이름 일치까지 받아 한 행이면 통과 — 상품명 일부가 우연히 맞는 오출고를 통과시킨다 |
| **PI-9** | **작업 로그.**<br>입고·조사 = `PRODUCT_VARIANT_UPDATE`(OperationLog.java:40)를 다시 쓴다. 대상은 조합 id, 요약은 `{slug} {조합} 입고 +N→M` / `{slug} {조합} 조사 장부 a·실측 b·조정 c·출고 대기 p[·메모 m]`(A-503 요약 꼴 `slug 조합 …` — VariantsController.java:277-278).<br>피킹 = 새 `ORDER_PICK("order.pick", "order")`, 대상은 주문번호. 요약은 거부 `피킹 거부 · {문구} · {code}`, 완료 `피킹 대조 완료`. `OplogPage.tsx` 문구 표에 「피킹 대조」 한 줄을 더한다(:37 꼴) | A-503 의 재고 수기 변경과 같은 동작이다(13:693 「A-503과 같은 delta 경로」). `operation_logs.action` 은 형식만 CHECK 한다 — 새 키에 마이그레이션이 없다(V3__admin_shell.sql:6·14). 요약 상한 2,000자(V3:18) 안이다(메모 200·코드 200). `order.update` 의 설명 문구(V26:37)에 피킹이 빠졌지만 고치지 않는다 — 문구 하나 때문에 마이그레이션이 생긴다 | 입고·조사에 새 키 둘(`stock.receive`·`stock.count`) — enum 두 줄과 문구 둘이 늘고, 요약 글자로 이미 갈린다 |
| **PI-10** | **관리자 한도는 그대로 둔다**(IP 당 분당 60, RateLimitProperties.java:13) | 바꾸면 모든 관리 경로에 닿는다 → **RI-4** | — |
| **PI-11** | **출고 대기(RI-8 (나), 사용자 확인 전).** 조합마다 「재고에서는 빠졌지만 아직 선반을 떠나지 않은 수」를 보인다. 셈에는 쓰지 않는다 — 원문 「조정 = 실측 − 장부」는 그대로다.<br>**정의** = ① + ②<br>① `orders.status IN ('payment_pending','awaiting_deposit','paid','preparing')` 주문의 `order_items.quantity` 합(**남은 수량이 아니라 원래 수량**)<br>② 교환 예약 중 **송장 전**: `returns.kind = 'exchange' AND status IN ('requested','collected') AND NOT EXISTS (SELECT 1 FROM shipments s WHERE s.return_id = t.id)` 인 행의 `return_items.quantity` 합, 조합은 `t.new_variant_id`<br>SQL 은 집계 부질의 둘의 합(늘 한 행) `OUTBOUND` 조각 하나이고, 목록 행 SQL 의 칸과 조사 기록이 같은 글자를 쓴다.<br>**보이는 곳**: A-517 행 칸 「출고 대기」, 조사 칸 안내(n > 0), 조사 기록 요약. 조사 POST 는 같은 트랜잭션에서 잠그지 않고 읽는다 — 참고값이다.<br>`ponytail:` `returns.new_variant_id` 에 색인이 없어 행마다 `returns` 를 훑는다. 교환이 많아 목록이 느려지면 부분 색인(V32) | ① 원래 수량인 까닭: 닫힐 때 원래 수량 전부를 복원한다 — RESTORE(PaymentExpiry.java:44-45)를 결제대기 만료(:93)·전체 취소(Refunds.java:353)·입금대기 실패(PaymentLedger.java:174 — `settle` :136·`release` :159)가 부른다. 부분 환불은 재고를 돌려주지 않는다(재고를 쓰는 문장 목록에 없다 — 3절, 확인).<br>② 송장으로 가르는 까닭: 예약은 P-512 의 `stock − q`(ExchangeController.java:268)이고 해제는 거부 하나다(:342). 교환 행은 수거 뒤 완료·P-514·직접 받음·면제 동안 내내 `collected` 이고 도착(A-506)에서만 `settled` 가 된다(OrderAdminController.java:111). 주문 상태 `exchange_shipped` 는 「보낼 차례·보냄」 둘 다다(3-H2 PX-14) — 상태로는 물건이 나갔는지 가르지 못한다. 교환 송장 행(`shipments.return_id`, V29:33 유일 색인)이 「나갔다」의 표지다. 일반 주문도 송장이 들어가야 배송중이 된다(OrderAdminController.java:162-163). 그래서 **차액결제대기와 송장 전 교환발송은 들고, 송장이 들어간 순간 빠진다.** 거부된 교환은 빠진다(재고를 풀었다) | 남은 수량(`quantity − settled_quantity`) — 그 주문이 취소되면 원래 수량이 돌아와 센 수와 어긋난다. 주문 상태로 교환을 가르기 — 송장 전 교환발송을 놓친다. 셋째 질의(`variant_id = ANY`) — 질의가 하나 늘고 조사 기록과 글자가 둘이 된다 |

**PI-2 대조 근거**(조회 2026-12-14T13:18Z — Task 1 이 다시 조회해 5절에 결과 줄을 단다):

| | ZXing `com.google.zxing:core` | Nayuki `io.nayuki:qrcodegen` |
|---|---|---|
| 판 | **3.5.4** — Maven Central `maven-metadata.xml` 의 `release`·`latest`, jar `Last-Modified` 2025-11-11 | 1.8.0 — 같은 출처, 2022-04-17 |
| 유지 | README: 「Project in Maintenance Mode Only … changes are driven by contributed patches」. 마지막 커밋 2026-12-10, 보관(archived) 아님 | 마지막 커밋 2026-11-03, 보관 아님. 판은 4년 8개월 없다 |
| OSV | 0건(`querybatch`, 판 3.5.4 · 판 없음 둘 다) | 0건(같음) |
| 라이선스 | Apache-2.0(`zxing-parent` 3.5.4 POM, GitHub spdx) | MIT(POM) |
| jar · 전이 의존 | 610,364 B · 실행 의존 없음(junit 은 test scope) | 38,132 B · 없음 |
| 복호 | `QRCodeReader`·`HybridBinarizer`·`RGBLuminanceSource`·`BinaryBitmap` 이 core jar 에 있다(jar 목록으로 확인, sha1 이 Maven Central 값과 같다) | 없다(생성만) |

## 2. 화면·API

| 방법 · 경로 | 권한 | 입력 | 성공 | 거부 |
|---|---|---|---|---|
| `GET /api/admin/shop/stock` | `product.view` | `q`(≤ 200), `product`(uuid), `page`(≥ 1) | 200 `{items, page, page_size, has_next, exact}` | 400 `product` 꼴 · 422 `q`·`page` |
| `POST /api/admin/shop/stock/receive` | `product.manage` | `{variant_id, quantity}` | 200 `{stock}` | 400 `variant_id` 꼴 · 404 · 422 |
| `POST /api/admin/shop/stock/count` | `product.manage` | `{variant_id, counted, ledger, memo?}` | 200 `{stock}` | 400 · 404 · 409 · 422 |
| `GET /api/admin/shop/products/{id}/labels` | `product.view` | — | 200 `{product_name, labels:[{variant_id, option_label, sku, size, path}]}` | 404(없음·경로 꼴 — ApiErrors 관례) |
| `GET /api/admin/shop/orders/{orderNo}/pick` | `order.update` | — | 200 `{lines}` | 404 · 409 |
| `POST /api/admin/shop/orders/{orderNo}/pick` | `order.update` | `{code, quantity?, counted}` | 200 `{counted, complete}` | 400 · 404 · 409 · 422(④~⑦ 은 기록 남음 — PI-8) |

모든 경로에 401·403·429 를 관례대로 두고, POST 에는 CSRF 를 건다. 응답 코드는 `@ApiResponse` 로 적는다.

### A-517 「재고」 `/admin/shop/stock`

- 메뉴에 있다(`product.view`, `shop: true`). 자리는 「상품」 바로 뒤다(AdminLayout.tsx:59-76 의 행 꼴).
- **검색**: 검색창에 `autoFocus` 를 둔다. 주소는 `?q=&product=&page=`(ProductsPage.tsx:13 꼴). `product` 가 있으면 「이 상품만 보는 중」과 풀기 링크를 보인다.
- **행**: 상품명·조합·SKU·바코드·재고·출고 대기, 그리고 숨김 표시.
- **행 폼**: `can["product.manage"]` 일 때만 그린다(13:663). 따로 제출하는 폼 둘이다(13:670).
  - 「입고 수량 + [입고]」
  - 「실측 + 메모 + [조사 반영]」 — 장부 값은 그 행을 그릴 때 읽은 `stock` 을 화면이 싣는다. 출고 대기 n > 0 이면 칸 옆에 「출고 대기 n개 — 아직 보내지 않은 주문·교환 몫입니다. 선반에서 센 수에서 빼고 넣으세요」.
- **제출 중**: 그 행의 두 폼을 잠근다(입력·단추 `disabled`). 응답을 받지 못하면(망 오류·5xx) 그 조합 한 행(`?q=<variant_id>`)을 다시 읽고 `role="alert"` 「응답을 받지 못했습니다. 재고 값으로 반영됐는지 확인하세요」. 4xx 는 반영되지 않은 것이라 문구만 띄운다.
- **스캔 흐름**(13:675-678):
  - `exact` 이고 한 행이면 그 행의 입고 칸에 `autoFocus` 가 간다.
  - 입고·조사가 성공하면 `role="status"` 로 「{상품} {조합} 입고 +N → 현재 M개」 / 「{상품} {조합} 재고 조사 장부 a · 실측 b · 조정 c」(13:681-682)를 띄운다. 스캔 흐름(정확히 한 행)이면 검색어를 비우고 검색창에 포커스를 둔다. 그 밖의 경우(이름 검색·상품 좁히기)에는 같은 목록을 다시 읽는다.
- **조사 409**: 문구를 띄우고 그 조합 한 행(`?q=<variant_id>`)을 다시 읽는다 — 새 장부·출고 대기를 행이 다시 싣는다(19:3919).
- **맞는 것이 없으면** 「일치하는 조합이 없습니다」를 띄운다. 오류가 아니라 검색 결과다(13:685).

### A-513 「QR 라벨」 `/admin/shop/products/:id/labels`

- 메뉴에 없다. A-502 의 「QR 라벨」 링크로 들어온다(13:389).
- **라벨 하나**: QR(PI-3)·상품명·조합·SKU. SKU 가 없으면 그 칸을 비운다(13:654).
- **인쇄**: 「인쇄」 단추가 `window.print()` 를 부르고, 단추에는 `print:hidden` 을 붙인다(Receipt.tsx:78 꼴).
- **셸 숨기기**: `AdminLayout` 의 h1·로그아웃·nav 에도 `print:hidden` 을 붙인다(AdminLayout.tsx:106-108). 붙이지 않으면 메뉴가 라벨 종이에 찍힌다.
- 용지 규격·PDF·발행 이력은 두지 않는다(13:650-653).

### A-502 링크 둘(상품 편집, 있는 상품만)

- 「QR 라벨」 → `/admin/shop/products/{id}/labels`
- 「이 상품의 재고」 → `/admin/shop/stock?product={id}`(13:389·661-662)

### A-516 「피킹 대조」 `/admin/shop/orders/:orderNo/pick`

- 메뉴에 없고, `shop: true` 일 때만 있다.
- **A-505 의 링크**: 셋이 모두 참일 때만 그린다 — shop 이다, `order.update` 가 있다, 상태가 `paid`·`preparing` 이다. `OrderPage` 는 `orders: true` 라 cms + 주문 있음 모드에서도 열리기 때문이다(AdminLayout.tsx:76·82). 지금의 `actions`(OrderPage.tsx:129 — shop·`order.update`·상태)를 쓴다.
- **화면**:
  - 품목 표: 남은 수량과 센 수량.
  - 스캔 칸(`autoFocus`)과 수량 칸(기본 1). Enter 로 보낸다. 보낸 뒤 스캔 칸을 비우고 수량을 1로 되돌리고 스캔 칸에 포커스를 둔다.
- **422**: `role="alert"` 로 문구를 띄우고, 센 수량은 그대로 두고, 스캔 칸에 포커스를 되돌리고, GET 을 다시 읽는다(그 사이 남은 수량이 바뀌었을 수 있다). `errors.counted` 면 센 수량을 비우고 「주문 품목이 바뀌었습니다. 처음부터 다시 세세요」.
- **429**: 문구를 띄우고 센 수량은 그대로다(RI-4 — 사무실이 IP 하나를 나눠 쓴다).
- **409**: 문구를 띄우고 GET 을 다시 읽는다.
- **완료**: 「전 품목 대조 완료」.
- **한계**: 새로 고치면 센 수량이 사라진다(RI-2).

공개 화면에는 바뀌는 것이 없다.

## 3. 데이터

- **마이그레이션 없음.** V31 은 3-H3 가 썼고, 다음 번호는 V32 다.
- **읽고 쓰는 칸**:
  - `product_variants.stock` — 증감 문장으로만 쓴다(V21:44 `CHECK (stock >= 0)`).
  - `sku`·`barcode` — UNIQUE 라 정확 일치가 색인을 탄다(V21:40-41).
  - `order_items.quantity`·`settled_quantity`(V23:48, V27:9-10), `orders.order_no`·`status`, 출고 대기의 `returns`·`return_items`·`shipments.return_id`(V29:33).
- **쓰는 문장은 입고·조사의 UPDATE 둘뿐이다.** 목록·라벨·피킹은 SELECT 와 작업 로그 INSERT 만 한다.
- **재고를 쓰는 기존 길**(손대지 않는다, 확인 — `grep -n stock` 로 본 전부):
  - A-503(VariantsController.java:250)
  - 주문(CheckoutController.java:132 `TAKE_STOCK`)
  - 교환 예약·해제(ExchangeController.java:268·342)
  - RESTORE(PaymentExpiry.java:44-45)를 부르는 셋: 결제대기 만료(PaymentExpiry.java:93), **전체 취소(Refunds.java:353)**, **입금대기 실패(PaymentLedger.java:174)**
  - 조사의 `WHERE stock = 장부` 는 이 모두와 겨룬다 — 줄이는 길(주문·교환 예약)과 늘리는 길(입고·복원·교환 해제) 둘 다 409 를 만든다(P3I-2).
- **의존성**: `pom.xml` 에 `com.google.zxing:core` 를 판을 명시해 넣는다(범위 표기 금지).

## 4. 완료 기준

| # | 단언 |
|---|---|
| **P3I-1** | **입고는 delta 한 문장이다.**<br>동시에 들어온 두 건(+5, +5)이 +10 으로 합산된다(조합 행을 쥔 채 둘을 보내고 놓는다). 소스 검사로 `StockController` 에 재고 절대값 대입이 없음을 본다.<br>0 · 10,001 · 1.5 는 422, `variant_id` 꼴 오류는 400, 없는 조합은 404. 숨긴 조합도 받는다.<br>기록이 실패하면 재고도 그대로다(같은 트랜잭션 — 작업 로그 트리거 꼴, VariantsApiTest.java:563) |
| **P3I-2** | **실사 조정값은 서버가 `실측 − 장부` 로 셈한다.**<br>본문에 `delta`·`stock` 을 실어도 결과가 같다.<br>장부 10 을 읽은 뒤 주문이 1을 가져가면, 실측 10 제출은 409 이고 재고 9 가 그대로다 — 판매분이 지워지지 않는다(W3-39).<br>**장부를 읽은 뒤 전체 취소 복원(Refunds — 관리 취소 API)이 끼어들면 409 이고 재고는 복원된 값 그대로다**(이 시험은 끝에 `RefundFixture.ledgerHolds`).<br>Δ = 0 은 200, 기록 한 줄, 재고 그대로. 실측 −1 · 1,000,001 · 장부 −1 · 2,147,483,648 · 메모 201자는 422 |
| **P3I-3** | **피킹이 거부되면 주문 상태·`updated_at`·모든 조합의 재고가 그대로다**(W3-40). 대상은 주문에 없는 조합·초과·모호한 코드·맞는 것 없는 코드이고, 각 거부는 작업 로그를 한 줄 남긴다. 칸 거부(②)는 0줄이다.<br>통과·완료 때도 주문과 재고는 그대로다. **완료는 기록 한 줄, 완료가 아닌 통과는 0줄**이다 |
| **P3I-4** | **스캐너 없이 끝난다**: 이름 일부·SKU 로 A-517 에서 조합을 찾아 입고·조사를 마친다(API 시험과 화면 시험).<br>링크로 닿는다: 메뉴 「재고」, A-502 → A-513, **A-502 → A-517(`product` 로 좁힘 — 다른 상품의 조합이 나오지 않는다)**, A-505 → A-516(80:195) |
| **P3I-5** | **QR 내용 = 조합 id.** 라벨 응답의 `size`·`path` 를 격자로 되돌려 ZXing `QRCodeReader` 로 복호한 글자가 그 조합 id 와 같고, 복호 결과의 ECC 는 M, `size` 는 37 이다.<br>**복호한 글자로 A-517 을 찾으면 그 한 행이고 `exact` 다.**<br>SKU 를 바꾼 뒤에도 같다. SKU 가 NULL 인 조합, 숨긴 조합, 재고 0 조합도 라벨이 나온다(81:327) |
| **P3I-6** | **식별은 정확 일치가 먼저다.**<br>값 X 가 한 조합의 SKU 이면서 다른 상품 이름의 일부여도 그 조합만 나오고 `exact` 다.<br>한 조합의 SKU 가 다른 조합의 바코드와 같으면 A-517 은 둘 다 보여주고, A-516 은 모호함으로 422 다.<br>UUID 꼴이 아닌 값(`zz`, `1-1-1-1-1`)은 500 이 아니고, 대문자 UUID 는 그 조합을 찾는다. `%`·`_` 는 글자 그대로 찾는다.<br>**A-516 은 이름 일부만 맞는 코드를 422 「이 주문에 없는 상품입니다」로 거부한다**(정확 일치만) |
| **P3I-7** | **피킹 목록은 남은 수량이다.** 2개 주문에서 부분 환불로 `settled_quantity` 가 1이면 1개만 세고, 2개째는 초과로 422 다(86 5.21).<br>비교는 뺄셈 꼴로 한다(86 5.18). 수량이 1~999 라 int 넘침은 생기지 않으므로, 경계로 고정한다: 남은 999·센 998 에서 수량 2 는 422, 1 은 통과하고 `complete` |
| **P3I-8** | **피킹 상태**: `paid`·`preparing` 만 200 이고, `in_transit`·`delivered` 등은 409 다.<br>`counted` 에 목록 밖 조합을 넣거나 남은 수량을 넘기면 422 `errors.counted` 다 |
| **P3I-9** | **A-517 한 쪽의 질의 수는 `q` 가 있으면 셋, 없으면 둘**이다 — 조합 수와 상품 수에 무관하다(pg_stat_statements 꼴 — ProductsApiTest.java:117-123·194) |
| **P3I-10** | **권한·게이팅.** 권한이 없으면 403 이다: A-517·A-513 은 `product.view`, 입고·조사는 `product.manage`, 피킹은 `order.update`.<br>cms 와 cms + 주문 있음에서는 여섯 경로가 모두 없다(`GatingTest`·`CmsOrdersModeTest` 의 「지어낸 경로와 같은 404」 꼴) |
| **P3I-11** | **화면**:<br>`product.manage` 가 없으면 행 폼을 그리지 않는다.<br>스캔 흐름의 포커스: 정확히 한 행이면 입고 칸으로, 입고 뒤에는 검색창으로 가고 검색어가 빈다.<br>입고·조사 성공 문구에 상품·조합·수가 있다(2절 글자).<br>**제출 중에는 그 행의 폼이 잠기고(두 번째 제출이 나가지 않는다), 응답을 받지 못하면 그 조합 한 행을 다시 읽고 「반영됐는지 확인하세요」가 보인다.**<br>조사 409 뒤 그 조합 한 행을 다시 읽어 장부 값이 바뀐다.<br>A-516 422·**429** 뒤 센 수량이 그대로이고, 422 뒤 GET 을 다시 읽는다. `errors.counted` 면 센 수량이 빈다.<br>A-505 의 「피킹 대조」 링크는 shop·`order.update`·`paid`/`preparing` 일 때만 있다.<br>A-513 의 인쇄 단추와 셸에 `print:hidden` 이 있다 |
| **P3I-12** | **출고 대기(PI-11)**: 한 조합에 대해<br>(a) `payment_pending`·`awaiting_deposit`·`paid`·`preparing` 주문 품목은 들고, `in_transit`·`cancelled`·`payment_failed` 는 빠진다<br>(b) **부분 환불한 `paid` 주문 품목(2개 중 1개 환불)은 2로 센다**<br>(c) 교환 예약 넷: **차액결제대기 1, 송장 전 교환발송 1, 송장 뒤 0, 거부 0**<br>(d) A-517 행 `outbound` 와 조사 기록 요약의 `출고 대기 p` 가 같은 값이다 |

## 5. 실측해야 할 것(1~3 은 첫 Task — 결과 줄은 각 항목 아래)

1. ZXing 을 넣기 직전에 판(Maven Central `release`)·OSV(판·판 없음)·라이선스를 다시 조회하고, 전이 의존이 0 인지 `dependency:tree` 로 확인한다.
   - 결과(3-I): 판 **3.5.4**(`release`·`latest` 둘 다, 조회 2026-12-14T16:06Z) · OSV 0건(`querybatch`, 판 3.5.4 · 판 없음 둘 다 `{}`) · Apache-2.0(`zxing-parent` 3.5.4 POM) · 전이 의존 0(필터 없는 `dependency:tree` 에서 `com.google.zxing:core:jar:3.5.4:compile` 아래 줄이 없다. core POM 의 의존은 junit test scope 하나) · jar 610,364 B
2. 인코딩 한 줄이 37×37·ECC M 인지, 복호 시험이 실제로 도는지 본다(격자를 픽셀로 키워 `RGBLuminanceSource` 에 넣는다). 시험으로 고정한다(P3I-5).
   - 결과(3-I): `P3I_5_라벨을_복호하면_조합_id_ECC_M_size_37` — 37×37·M(복호 메타데이터 `ERROR_CORRECTION_LEVEL` 이 문자열 `"M"`). ECC 힌트를 빼면 크기는 37 그대로이고 `"L"` 로 실패한다(변이 V1)
3. 조합 2,000 인 상품의 라벨 응답 크기와 시간을 잰다. **재기만 한다** — 지금은 재지 않았으므로 숫자를 적지 않는다. 쪽 나눔·조합 고르기 같은 대안은 실측 뒤 사용자에게 고를 것으로만 올린다.
   - 결과(3-I): 조합 2,000 라벨 6,174,791 chars · 379 ms / 6,175,869 chars · 370 ms(시험 두 번 — Green·변이 원복 뒤 Green, 로컬 Testcontainers. 조합 id 가 매번 달라 글자 수가 조금 다르다)
4. `shop` chunk 의 증가분(화면 셋)을 잰다. 3-H 이후 예산을 계속 넘었다(decisions.md:7392). 예산은 계획에서 추정한다.
   - 결과(3-I): 기준(계획 「시작 전」 Step 3, 고치기 전 빌드) 대비 `shop` 78.90 → 89.72 kB(**+10.82**, 계획 예산 +6 초과 — Task 4 에서 +10.72, 보정 `06ad801` 이 +0.10). `AdminGate` 100.57 → 101.02 kB(+0.45, 예산 +0.4 초과). `index` 318.97·`storefront` 48.09·`won` 1.96·`pay` 1.69 kB 그대로, 「larger than 500 kB」 0줄. 새 라이브러리는 없고 화면 셋의 자기 코드다(esbuild 단독 압축 추정 `StockPage` 6,188 · `PickPage` 3,426 · `LabelsPage` 1,500 B). RI-7 은 결정 문서 「Phase 3-I 구현 결과」에 올렸다
5. 대문자 UUID 글자가 `uuid` 묶기로 맞는지 본다(추정: 맞는다). 시험으로 고정한다(P3I-6).
   - 결과(3-I): `P3I_6_UUID_꼴이_아닌_값은_500_이_아니고_대문자_UUID_는_그_조합` — 대문자 글자는 `UUID_FORM` 을 지나 `UUID.fromString` 값으로 묶여 그 한 행·`exact`. `zz`·`1-1-1-1-1` 은 200·0행(꼴 검사 없이 `?::uuid` 에 글자를 묶으면 500 — 변이 V3)
6. 스캔 한 건의 요청 수를 잰다: 검색 GET + 입고 POST 에, 검색어를 비운 뒤의 목록 GET 이 하나 더 붙을 수 있다. RI-4 와 견준다.
   - 결과(3-I): 스캔 한 건 = **3 요청**(검색 GET `?q=<코드>` · 입고 POST · 검색어를 비운 뒤 목록 GET). 근거 둘 — `StockPage.test` 「P3I_11_정확히_한_행이면_…」 가 본 재고 GET 둘(`q` = 코드, 없음)과 POST 하나, 그리고 화면 코드(성공하면 `go` 가 주소를 한 번 바꿔 조회 키가 하나 바뀐다 — 같은 키를 다시 읽지 않고, 저장 도우미 `useSave` 에 쿼리 무효화가 없다). 시험의 `waitFor` 는 GET 이 둘이 되는 순간 통과하므로 뒤늦은 셋째 GET(넷째 요청)은 시험만으로는 잡지 못한다. `/api/me` 는 시험이 세지 않았다. RI-4 와 견주면 IP 하나에서 분당 약 20건(60 ÷ 3 — 계산, 창고 속도는 재지 않았다)
7. **미실행으로 남길 것**:
   - 실제 키보드 웨지 스캐너로 인쇄한 라벨을 읽는 것
   - 용지별 브라우저 인쇄 배치
   - 한글 입력 상태에서의 스캐너 입력(자모로 들어올 수 있다 — 추정)
   - E2E(새 시험 없음 — 로컬 실행 금지, PR CI)
   - 메모리 측정(Phase 3 끝)
   - 결과(3-I): 다섯 모두 미실행 그대로다(결정 문서 「Phase 3-I 구현 결과」의 「미실행」). E2E 는 새 spec 을 쓰지 않았고, 기존 spec 은 `npm run typecheck` 로 컴파일만 보고 셀렉터를 화면 코드와 대조했다

## 6. 사용자 확인 전 — 위험

| # | 무엇 | 선택지 | 추천 |
|---|---|---|---|
| **RI-1** | 라벨 `<svg>` 껍데기를 화면이 그린다(PI-3). 원문 50:278·개요 CQ21 「서버에서 SVG」와 글자로 다르다 | (가) 이대로 — 좌표는 서버가 만들고, CSP 와 주입 지점은 그대로다<br>(나) 서버가 SVG 글자를 만들어 화면이 inline 으로 넣는다 — DOMPurify SVG 설정이나 「정수 좌표만」 시험이 필요하다<br>(다) 조합별 SVG GET + 관리자 한도 예외(AdminRateLimitFilter.java:19 의 썸네일 예외 꼴) | (가) |
| **RI-2** | **피킹 진행을 서버에 두지 않는다.**<br>원문 19:3964 의 「이미 대조가 끝난 주문 409」가 없다(원문 코드에도 없다 — 확인).<br>새로 고치면 센 수량이 사라진다.<br>`order.update` 를 가진 사람은 `counted` 를 꾸며 「완료」 기록을 남길 수 있다(원문도 같다) | (ㄱ) 이대로<br>(ㄴ) 작업 로그를 질의해 409<br>(ㄷ) `orders.picked_at` — V32 가 생기고 3-J 는 V33 으로 밀린다 | (ㄱ) |
| **RI-3** | **피킹할 수 있는 상태를 `paid`·`preparing` 으로 정한다.** 원문 문서는 「피킹 가능한 단계」의 목록이 없고, 원문 코드는 상태를 보지 않는다.<br>교환품 피킹은 범위 밖이다. 교환은 `order_items.variant_id` 를 바꾸지 않고(3-H2 스펙 2.2 ③ 「고정 칸」 — :87) 새 조합은 `returns.new_variant_id` 에만 있다 | (가) `paid`·`preparing`<br>(나) 상태를 보지 않는다(원문 코드)<br>(다) (가) + 교환품 목록(`returns.new_variant_id`) | (가) |
| **RI-4** | **관리자 한도는 IP 당 분당 60 이고, 입고·조사·피킹이 모두 이것을 쓴다.** 사무실·창고가 IP 하나를 나눠 쓰면 사람 수와 무관하게 합이 60 이다. A-517 스캔 한 건이 2~3 요청이라 분당 약 20~30건, 피킹은 스캔 한 건이 POST 하나(422 뒤 GET 하나 더)라 분당 30~60건에서 429 가 난다(계산 — 실제 창고 속도는 모른다). 429 때 피킹의 센 수량은 화면에 남는다(P3I-11). 설치처는 `ondolithj.rate-limit.admin-ip` 로 올릴 수 있다 | (가) 그대로 두고 Phase 4 운영 문서에 한 줄<br>(나) 재고·피킹 경로를 한도에서 뺀다<br>(다) 기본값을 올린다 | (가) |
| **RI-5** | **A-513 은 상품 하나의 조합 전부를 한 장씩 뽑는다.** 원문 13:648 의 「조합 선택, 조합별 매수」는 원문 코드에 없다(handlers_scan.go:403-440 — 확인). 여러 장은 브라우저 인쇄 매수로 뽑는다 | (가) 이대로<br>(나) 조합 고르기·매수 칸 | (가) |
| **RI-6** | **새 의존성 ZXing 은 maintenance mode 다**(기여 패치로만 바뀐다). 대안 Nayuki 는 판이 4년 8개월 없다. 둘 다 OSV 0건이다. CQ21 은 역할 몫이지만 「유지 상태」 판단이 들어가므로 올린다 | (가) ZXing<br>(나) Nayuki + 복호 없는 격자 대조 시험(원문 꼴) | (가) |
| **RI-7** | **`shop` chunk 에 화면이 셋 더해진다.** 앞 단계처럼 예산을 넘을 수 있다(추정) | (가) 받는다<br>(나) 재고 화면을 별도 lazy chunk 로 뗀다 — 「관리 커머스는 chunk 하나」 관례가 바뀐다 | 잰 뒤에 정한다 |
| **RI-8** | **실사의 「실측」과 장부(`stock`)가 뜻하는 것이 다르다 — 원문은 이 점에 말이 없다.** `stock` 은 주문 때 이미 빠진 판매 가능 수량이다(CheckoutController.java:132). 그래서 아직 나가지 않은 물건이 선반에 남아 있다(PI-11 의 ①·②). 선반을 센 수를 그대로 넣으면 **팔린 몫이 다시 팔 수 있는 재고가 된다**(추정 — 원문 13:703·19:3898 은 실측을 그대로 쓴다) | (가) 원문대로 두고, 조사 칸에 「아직 보내지 않은 주문 몫은 빼고 세세요」 문구만<br>(나) (가) + 조합별 「출고 대기 n」을 목록·조사 칸에 보이고 조사 기록에 남긴다<br>(다) 서버가 출고 대기를 빼서 조정한다 — 원문 「조정 = 실측 − 장부」가 바뀐다 | **(나)로 만든다**(검토 C-1, 사용자 확인 전). 사람이 빼야 하는 수를 화면이 준다. 막지는 않는다 — 빼지 않고 넣으면 여전히 팔린 몫이 재고가 되고, 기록의 출고 대기로 나중에 찾는다. 막으려면 (다) |

**한계**(위험 표에 올리지 않고 받아들이는 것):

- **숫자 SKU·바코드가 수량 칸에 들어간다.** 포커스가 입고 수량 칸(스캔 흐름의 `autoFocus`)이나 피킹 수량 칸에 있을 때 다음 물건을 스캔하면 그 글자가 수량으로 들어가고 Enter 로 제출된다. 10,000(입고)·999(피킹)를 넘는 값(EAN-13 등)은 422 로 막히지만, 그 아래 숫자 SKU 는 그 수량으로 입고된다. 결과 문구(「입고 +N」)와 작업 로그로 알아챈다.
- **조사의 ABA**: PI-6.
- **피킹 ⑥ 의 상품명 노출**: PI-8.

---

- **이 문서가 하지 않은 것**: 코드·빌드·시험. 구현 계획은 `docs/superpowers/plans/2026-12-15-phase3i-stock.md`.
- **조회 기록**: Maven Central `maven-metadata.xml`·POM·jar 머리글, OSV `querybatch`, GitHub API(인증 없이), ZXing README, context7(`/zxing/zxing`·`/nayuki/qr-code-generator`), 2026-12-14. context7(`/zxing/zxing` — `QRCodeWriter.encode` 0·0, 기본 여백, ECC 기본값) 2026-12-15.
