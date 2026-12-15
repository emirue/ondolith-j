# Phase 3-I 재고 작업·QR — 재고 목록·입고·실사·QR 라벨·피킹 대조 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 창고 담당이 스캐너 없이도 재고 목록에서 조합을 찾아 입고·실사하고, 조합 id 를 담은 QR 라벨을 뽑고, 발송 전에 주문 품목을 스캔으로 대조한다.
- A-517 재고 목록(`q`·`product`·쪽)과 행 폼 둘(A-514 입고·A-515 조사), 조합별 「출고 대기」 수.
- A-513 QR 라벨(서버가 좌표, 화면이 `<svg>`), A-516 피킹 대조(서버는 아무 행도 바꾸지 않음).
- 식별 함수 하나(정확 일치 — QR·SKU·바코드). 이름 부분 일치는 A-517 에서만.

**Architecture:**
- **마이그레이션 없음**(V31 은 3-H3, 다음 번호 V32). **새 의존성은 `com.google.zxing:core` 하나**(Task 1 이 판·OSV 를 다시 보고 `pom.xml` 에 판을 명시).
- 새 백엔드 클래스 둘: `commerce.catalog.StockController`(A-517·A-514·A-515·A-513), `commerce.order.PickController`(A-516). 고치는 것: `OperationLog.Action` 한 줄(`ORDER_PICK`).
- 프런트: `shop/StockPage.tsx`·`LabelsPage.tsx`·`PickPage.tsx`(+시험) 새로, `shop/index.tsx`·`AdminLayout.tsx`·`ProductEditPage.tsx`·`OrderPage.tsx`·`OplogPage.tsx` 고침.

**Tech Stack:** 3-H3 와 같고 판을 바꾸지 않는다. ZXing core 를 더한다.

**Spec:** `docs/superpowers/specs/2026-12-15-phase3i-stock-design.md`(검토 반영 확정본)
- 결정 PI-1~11, 화면·API 2절, 데이터 3절, 완료 기준 P3I-1~12, 실측 5절, 사용자 확인 6절(RI-1~8·한계).
- Task 에이전트는 실행 세션이 준 지침 파일과 ledger 를 먼저 읽는다.

**메모리 측정은 Phase 3 끝에 한 번 한다.** 이 계획에 측정 Task 는 없다.

## Global Constraints

**이어받는 것**: 3-H3 계획(`docs/superpowers/plans/2026-12-14-phase3h3-split-return.md`) Global Constraints 를 따른다. 다른 곳은 아래 굵은 글자다.
- `rm` 금지(임시 파일은 저장소 밖 scratchpad 에 두고 지우지 않는다).
- **변이 원복은 cp + cmp 다**(`git restore` 를 쓰지 않는다).
  1. `cp <파일> "$SCRATCH/<파일 이름>.orig"`(`$SCRATCH` 는 실행 세션의 scratchpad — 저장소 밖)
  2. 변이 → 그 시험만 돌려 Red 확인
  3. `cp "$SCRATCH/<파일 이름>.orig" <파일>` → `cmp <파일> "$SCRATCH/<파일 이름>.orig"` 가 0
  4. `git diff --stat` 이 변이 전과 같다
- E2E 는 로컬에서 돌리지 않는다(`npm run typecheck` 로 컴파일만). 실행은 PR CI(push 는 사용자 승인 뒤). **이 계획은 새 E2E 를 더하지 않는다.**
- 명령: 백엔드 `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test -Dtest='<클래스,…>'`, 프런트 `cd src/front && nice -n 19 npx vitest run <경로>`·`npm run typecheck`·`npm run gen:api`. 무거운 일은 한 번에 하나다.
- 「스펙 해석 1」 표 밖의 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.
- **돈을 쓰는 통합 시험은 하나다** — Task 2 의 `P3I_2_…전체_취소_복원…` 끝에 `RefundFixture.ledgerHolds(f, orderId)` 를 부른다.
- 커밋 전 `bash scripts/check-public.sh <바뀐 파일>` exit 0, push 하지 않는다. Task 보고는 10줄 이내다.
- **커밋 메시지는 Task 마다 적힌 `재고 N: …`** 이고, 끝에 빈 줄과 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>` 을 붙인다.
- 변이는 「변이 번호 표」에만 건다.
- **백엔드 전체 시험은 Task 3 끝에 한 번이다.** Task 1·2 는 그 Task 의 클래스와 `OpenApiFileTest` 만 돌린다.
- **결정 문서 「Phase 3-I 구현 결과」 절은 「사용자 확인 항목」과 「미실행」 둘만** 적는다. 실측은 스펙 5절의 결과 줄, 변이·묶음 크기는 Task 보고에 적는다.
- **`docs/decisions.md` 는 통째로 읽지 않는다**(7천 줄이 넘는다). `grep -n '^## '` 로 절을 찾아 그 절만 읽는다.
- 사용자 확인 항목(스펙 6절 — RI-1~8, 한계)에 닿는 새 판단이 생기면 멈춰 보고한다. **RI-8 은 (나)로 만든다** — 출고 대기를 셈에 넣지 않는다(「조정 = 실측 − 장부」 그대로).
- **브랜치는 `feat/phase3i-stock` 이다.** 3-H3 브랜치(`feat/phase3h3-waive-split-return`) 위에 쌓였다. rebase·reset 하지 않는다.
- **새 의존성은 Task 1 의 ZXing 하나뿐이다.** 프런트 `package.json`·`package-lock.json` 은 바뀌지 않는다. 라이브러리 API 는 기억으로 쓰지 않고 context7 로 확인한다.

### 3-I 에서 정한 것

**경로**(응답 코드 집합은 스펙 2절 표, OpenAPI 애너테이션에 그대로)

| 경로 | 처리기 | 권한 |
|---|---|---|
| `GET /api/admin/shop/stock` | `StockController.list` | `PRODUCT_VIEW` |
| `POST /api/admin/shop/stock/receive` | `StockController.receive` | `PRODUCT_MANAGE` |
| `POST /api/admin/shop/stock/count` | `StockController.count` | `PRODUCT_MANAGE` |
| `GET /api/admin/shop/products/{id}/labels` | `StockController.labels` | `PRODUCT_VIEW` |
| `GET /api/admin/shop/orders/{orderNo}/pick` | `PickController.list` | `ORDER_UPDATE` |
| `POST /api/admin/shop/orders/{orderNo}/pick` | `PickController.scan` | `ORDER_UPDATE` |

**타입**(새 이름은 `openapi.json` 에 없다 — Task 1 이 `grep` 으로 확인)
- `StockController`
  - `public static List<UUID> exact(JdbcClient jdbc, String q)` — 「SQL 글자」 `EXACT`. `q` 는 부르는 쪽이 자르고 검사한 값.
  - `private static final String OUTBOUND` — 「SQL 글자」. 별칭 `v` 의 조합을 가리킨다(밖에서 쓰는 곳이 없다).
  - `private static final Pattern UUID_FORM = Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")`
  - `record StockRow(UUID variantId, UUID productId, String productName, String optionLabel, @Schema(nullable = true) String sku, @Schema(nullable = true) String barcode, int stock, long outbound, boolean visible)`
  - `record StockList(List<StockRow> items, int page, int pageSize, boolean hasNext, boolean exact)`
  - `record ReceiveInput(UUID variantId, @Schema(implementation = Integer.class) BigDecimal quantity)`
  - `record CountInput(UUID variantId, @Schema(implementation = Integer.class) BigDecimal counted, @Schema(implementation = Integer.class) BigDecimal ledger, @Schema(nullable = true) String memo)`
  - `record StockResult(int stock)` — 입고·조사 응답
  - `record Label(UUID variantId, String optionLabel, @Schema(nullable = true) String sku, int size, String path)`, `record LabelSheet(String productName, List<Label> labels)`
- `PickController`(`commerce.order` — `OrderAdminController.ORDER_NO` 를 같은 패키지로 쓴다)
  - `record PickLine(UUID variantId, String productName, String optionLabel, int quantity)`, `record PickList(List<PickLine> lines)`
  - `record PickInput(String code, @Schema(implementation = Integer.class, nullable = true) BigDecimal quantity, Map<UUID, BigDecimal> counted)` — 값은 숫자 꼴로 받아 정수만 통과시킨다(MenusController.java:52-53 「Jackson 3 이 1.5 를 1 로 자른다」)
  - `record PickResult(Map<UUID, Integer> counted, boolean complete)`
- `OperationLog.Action`: `ORDER_PICK("order.pick", "order")`(`ORDER_RETURN` 뒤)
- 시험 도우미(`StockApiTest`, `static`)
  - `Result decoded(JsonNode label)` — `size`·`path` 를 격자로 되돌려 모듈당 4픽셀로 키우고 `RGBLuminanceSource` → `HybridBinarizer` → `QRCodeReader.decode`. API 는 context7 로 확인한다.
  - `Connection hold(String sql, Object... params)` — `OrderApiTest.hold`(:269) 꼴을 옮긴다(그쪽은 package-private).
  - `UUID variant(AuthFixture f, UUID productId, String sku, String barcode, int stock, boolean visible)` — SQL 한 행.

**SQL 글자**(뜻이 갈리는 곳만. 묶기는 위치 매개변수 — CartLines.java:115 의 `?::uuid[]` 꼴)
- `EXACT = "SELECT v.id FROM product_variants v WHERE v.id = ? OR v.sku = ? OR v.barcode = ? ORDER BY v.id"` — 첫 인자는 `UUID_FORM` 이 맞을 때만 `UUID.fromString(q)`, 아니면 null.
- `OUTBOUND`(스펙 PI-11 — 집계 부질의 둘의 합, 늘 한 행):
  `((SELECT coalesce(sum(i.quantity), 0) FROM order_items i JOIN orders o ON o.id = i.order_id WHERE i.variant_id = v.id AND o.status IN ('payment_pending', 'awaiting_deposit', 'paid', 'preparing')) + (SELECT coalesce(sum(ri.quantity), 0) FROM returns t JOIN return_items ri ON ri.return_id = t.id WHERE t.new_variant_id = v.id AND t.kind = 'exchange' AND t.status IN ('requested', 'collected') AND NOT EXISTS (SELECT 1 FROM shipments s WHERE s.return_id = t.id)))`
  - 옆에 `ponytail:` 「`returns.new_variant_id` 색인이 없어 행마다 `returns` 를 훑는다 — 교환이 많아 목록이 느려지면 부분 색인(V32)」.
- `ROWS`:
  `SELECT v.id, v.product_id, p.name, v.option_values, v.sku, v.barcode, v.stock, p.is_visible AND v.is_visible AS visible, <OUTBOUND> AS outbound FROM product_variants v JOIN products p ON p.id = v.product_id WHERE (?::uuid IS NULL OR v.product_id = ?::uuid) AND CASE WHEN cardinality(?::uuid[]) > 0 THEN v.id = ANY(?::uuid[]) ELSE (? = '' OR p.name ILIKE ?) END ORDER BY p.name, p.id, v.created_at, v.id LIMIT 51 OFFSET ?`
  - `q` 가 비면 `exact` 를 부르지 않고 빈 배열을 묶는다. 패턴·이스케이프는 ProductsController.java:225 그대로. 옆에 `ponytail:` 「이름 일치는 순차 탐색 — 상품 수만 개에서 느려지면 pg_trgm」.
- 옵션 그룹: CartLines.java:115-118 글자 그대로(`product_id = ANY(?::uuid[])`), 표기는 `Options.label`.
- `RECEIVE = "UPDATE product_variants SET stock = stock + ?, updated_at = now() WHERE id = ? RETURNING product_id, option_values, stock"`
- `COUNT = "UPDATE product_variants SET stock = stock + ?, updated_at = now() WHERE id = ? AND stock = ? RETURNING product_id, option_values, stock"`
  - 옆에 `ponytail:` 「값 비교라 10 → 9 → 10(ABA)을 잡지 못한다 — 판 칸(V32)이 필요해지면 올린다」.
  - 0행이면 `SELECT EXISTS (SELECT 1 FROM product_variants WHERE id = ?)` → 404 / 409.
  - 이어 같은 트랜잭션에서 `SELECT <OUTBOUND> FROM product_variants v WHERE v.id = ?`(잠그지 않음) → 기록.
- 기록 머리: `SELECT slug FROM products WHERE id = ?` + 그 상품의 옵션 그룹(입고·조사 둘 다).
- 피킹
  - 주문: `ORDER_NO` 가 아니면 404 → `SELECT id, status FROM orders WHERE order_no = ?`(잠그지 않음) → 없으면 404, `paid`·`preparing` 이 아니면 409.
  - `LINES = "SELECT i.variant_id, min(i.product_name) AS product_name, min(i.option_label) AS option_label, sum(i.quantity - i.settled_quantity)::int AS quantity FROM order_items i WHERE i.order_id = ? GROUP BY i.variant_id HAVING sum(i.quantity - i.settled_quantity) > 0 ORDER BY min(i.created_at), i.variant_id"`
  - ⑥ 의 이름: `SELECT p.name FROM product_variants v JOIN products p ON p.id = v.product_id WHERE v.id = ?`
- 라벨: `new QRCodeWriter().encode(id.toString(), BarcodeFormat.QR_CODE, 0, 0, Map.of(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M))` 한 줄. `path` 는 줄마다 검은 모듈의 가로 연속을 `M{x} {y}h{w}v1h-{w}z` 로 잇는다(빈 칸 없이 붙인다). 조합은 `ORDER BY v.created_at, v.id`, 숨긴 조합 포함.

**PickController.scan 차례**(스펙 PI-8 ①~⑦)
1. 주문 404·409.
2. 칸: `code` → `SiteName.strip`, 비면 422 `errors.code` 「코드를 넣으세요」, 200자 초과 「200자 이하」·NUL 「쓸 수 없는 문자가 있습니다」. `quantity` 없으면 1, `Money.priceError(q, 1, 999)` → `errors.quantity`. `counted` 는 null 이면 빈 맵, 키가 `LINES` 밖이거나 값이 `Money.priceError(v, 0, 남은)` 에 걸리면 `errors.counted` 「주문 품목이 바뀌었습니다. 처음부터 다시 세세요」. 이 단계는 기록하지 않는다.
3. `exact(code)` → ④ 0개 ⑤ 둘 이상 ⑥ 목록 밖 ⑦ `quantity > 남은 − counted` — 각각 `operationLog.record(actor, ORDER_PICK, orderNo, "피킹 거부 · " + 문구 + " · " + code, ip)` 뒤 422 detail.
4. 통과: 그 조합 `counted + quantity` 로 새 맵, 모든 줄이 남은 수량과 같으면 `complete` → `record(…, "피킹 대조 완료", ip)` 한 줄. 아니면 기록하지 않는다.

**고정 문구**(스펙 2절 글자. 없는 것은 임의값 — 결정 문서 「사용자 확인 항목」에 올린다)

| 곳 | 글자 |
|---|---|
| 입고 성공(`role="status"`) | 「{상품} {조합} 입고 +N → 현재 M개」 |
| 조사 성공 | 「{상품} {조합} 재고 조사 장부 a · 실측 b · 조정 c」 |
| 조사 409(서버 detail) | 「재고가 방금 바뀌었습니다. 다시 세어 실측을 넣으세요」 |
| 응답을 받지 못함(`role="alert"`) | 「응답을 받지 못했습니다. 재고 값으로 반영됐는지 확인하세요」 |
| 결과 없음 | 「일치하는 조합이 없습니다」 |
| 출고 대기 안내(n > 0) | 「출고 대기 n개 — 아직 보내지 않은 주문·교환 몫입니다. 선반에서 센 수에서 빼고 넣으세요」 |
| 상품 좁힘 | 「이 상품만 보는 중」 + 링크 「전체 보기」 |
| 입고 22003 | `errors.quantity` 「재고가 너무 큽니다」 |
| 피킹 409 | 「피킹할 수 있는 주문이 아닙니다」 |
| 피킹 ④·⑤·⑥·⑦ | 「이 주문에 없는 상품입니다」·「여러 상품에 해당하는 코드입니다. QR로 다시 스캔하세요」·「이 주문에 없는 상품입니다: {상품명}」·「주문 수량({n}개)을 넘었습니다」(n = 그 줄의 남은 수량) |
| 피킹 완료 | 「전 품목 대조 완료」 |
| 메뉴·링크·단추 | 「재고」, 「QR 라벨」, 「이 상품의 재고」, 「피킹 대조」, 「인쇄」 |
| 작업 로그 요약 | `{slug} {조합} 입고 +N→M`, `{slug} {조합} 조사 장부 a·실측 b·조정 c·출고 대기 p`(+ `·메모 m`), `피킹 거부 · {문구} · {code}`, `피킹 대조 완료` |
| `OplogPage` 이름표 | `"order.pick": "피킹 대조"` |

## 스펙 해석(스펙이 침묵하거나 코드와 갈리는 곳)

1. **바뀌는 기존 시험**(grep 으로 찾음). 표 밖이 깨지면 멈춘다.

   | 시험 | Task | 까닭 |
   |---|---|---|
   | `OpenApiFileTest` :71 경로 목록 + `/api/admin/shop/products/{id}/labels` | 1 | 라벨 |
   | 〃 :71 + `/api/admin/shop/stock`·`/stock/count`·`/stock/receive` | 2 | 목록·입고·조사 |
   | 〃 :71 + `/api/admin/shop/orders/{orderNo}/pick` | 3 | 피킹 |
   | 〃 새 스키마 칸 단언(`LabelSheet`·`Label` → T1, `StockList`·`StockRow`·`ReceiveInput`·`CountInput`·`StockResult` → T2, `PickList`·`PickLine`·`PickInput`·`PickResult` → T3) — 금액·수량 칸이 `integer` 인지(:652-655 꼴). `PickInput.counted` 의 맵 값 스키마를 springdoc 에서 integer 로 적는 법은 context7 로 확인하고, 안 되면 `number` 로 두고 그 칸만 단언에서 뺀다(Task 보고에 적는다) | 1·2·3 | 새 타입 |
   | `CmsOrdersModeTest` :108 목록 + 새 경로 여섯(방법·경로) | 3 | cms + 주문 있음 404 |
   | `ReauthTargetsTest` `NOT_TARGETS` + `stock/receive`·`stock/count`·`orders/{orderNo}/pick`, `call()` 의 case 셋(재인증 없이 2xx) | 3 | 새 POST 셋의 분류 강제. 입고·조사는 A-503 과 같은 재고 동작(PI-9), 피킹은 행을 바꾸지 않음(PI-8) — 돈이 오가지 않고 개요 재인증 행에 없다. 입고·조사는 Task 2 몫이지만 Task 2 는 전체를 돌리지 않아 Task 3 전체 시험에서 드러났다(구현 중 보정) |
   | `AdminLayout.test.tsx` :261·:294 메뉴 목록 + 「재고」(「상품」 바로 뒤) | 4 | 메뉴 행 |
   | `AdminGate.test.tsx` :158 `slice(-2)` → `["재고", "카테고리"]` | 4 | 메뉴 행 |

   - **그대로여야 하는 것**: `VariantsApiTest`(A-503 재고 경로를 고치지 않는다), `ExchangeRequestApiTest`·`ExchangeCompleteApiTest`(교환 예약·해제), `PaymentExpiryTest`·`RefundRequestApiTest`·`DepositExpiryTest`(RESTORE), `GatingTest` 의 기존 시험.
2. **조사 Δ = 0 의 성공 문구·기록**은 같은 글자에 「조정 0」이다(원문 「차이 없음」 글자를 따로 두지 않는다).
3. **`q` 가 비고 `product` 만 있으면** 그 상품의 조합 전부다(이름 갈래의 빈 패턴). `exact` 는 거짓.
4. **「응답을 받지 못함」 판정**은 fetch 가 실패(망 오류)했거나 5xx 다. 4xx(400·403·404·409·422·429)는 반영되지 않은 것이라 서버 문구만 띄운다(409 는 그 조합 한 행을 다시 읽는다).
5. **스캔 흐름의 「검색어 비우기」**는 주소를 `?`(있으면 `product` 만 남김)로 바꾼다. 「그 조합 한 행 다시 읽기」는 주소를 `?q=<variant_id>` 로 바꾼다 — 같은 조회 키 하나로 다시 그린다.
6. **피킹 POST 의 주문 404·409 는 칸 검사보다 먼저다**(스펙 PI-8 ①). `counted` 키의 UUID 꼴 오류는 Jackson 이 400 으로 끊는다.
7. **A-505 의 「피킹 대조」 링크**는 지금의 `actions`(OrderPage.tsx:129 — shop·`order.update` 가 참일 때만 상태)가 `paid`·`preparing` 일 때다.
8. **입고·조사 본문에 `variant_id` 가 없으면** 422 `errors.variant_id` 「필수입니다」다(`WHERE id = NULL` 의 0행이 404 로 떨어지지 않게 칸 검사에서 끊는다).

## Review Focus

1. **출고 대기는 송장으로 가르고 원래 수량으로 센다** — 차액결제대기·송장 전 교환발송은 들고, 송장 뒤·거부는 빠지고, 부분 환불한 `paid` 품목은 원래 수량이다. 시험: Task 2 `P3I_12_*` 넷. 변이 V4·V5.
2. **조사는 그 사이 팔린 몫·복원된 몫을 지우지 않는다** — `WHERE stock = 장부`. 시험: Task 2 `P3I_2_…주문이_가져가면_409…`·`P3I_2_…전체_취소_복원…`. 변이 V8. ABA 한계는 `ponytail:` 주석.
3. **피킹은 아무 행도 바꾸지 않고, 정확 일치만 받고, 모호하면 거부한다.** 시험: Task 3 `P3I_3_*`·`P3I_6_*`. 변이 V11.
4. **QR 내용은 조합 id 이고 ECC M 이며, 복호한 글자로 그 한 행을 찾는다.** 시험: Task 1 `P3I_5_라벨을_복호하면_…`, Task 2 `P3I_5_복호한_글자로_…`. 변이 V1.
5. **중복 제출을 화면이 막고, 응답을 받지 못하면 그 행을 다시 읽는다. 피킹 422·429 는 센 수량을 지우지 않는다.** 시험: Task 4 `StockPage.test`·`PickPage.test`. 변이 VF2·VF3.

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리** — `git status` 가 깨끗하고 브랜치가 `feat/phase3i-stock` 이다(이 계획 커밋 위).
- [ ] **Step 2: 번호·의존성** — `ls src/back/src/main/resources/db/migration | sort -V | tail -1` 이 `V31__return_split.sql` 이다. `grep -n zxing src/back/pom.xml` 이 비어 있다. `git diff main -- src/front/package.json` 이 비어 있다.
- [ ] **Step 3: 묶음 기준값** — `cd src/front && nice -n 19 npm run build` 를 한 번 돌려 `index`·`AdminGate`·`storefront`·`shop`·`won`·`pay` kB 를 적어 둔다(Task 5 가 견준다).

---

## 백엔드(Task 1~3)

### Task 1: ZXing 확인·`pom.xml`·A-513 라벨 GET (스펙 PI-2·3, 5절 1~3, P3I-5·10 의 라벨 몫, Review Focus 4)

**Files:**
- Modify: `src/back/pom.xml`(의존성 하나, 판 명시)
- Create
  - `src/back/src/main/java/dev/ondolithj/commerce/catalog/StockController.java`(이 Task 는 `labels` 와 타입 `Label`·`LabelSheet` 만)
  - `src/back/src/test/java/dev/ondolithj/commerce/catalog/StockApiTest.java`(셋업은 `ProductsApiTest.start` 꼴 — pg_stat_statements 포함, Task 2 가 쓴다)
- Modify: `OpenApiFileTest`, `openapi.json`·`schema.d.ts`, 스펙 5절(결과 줄)

**Interfaces:**
- Consumes: `ProductsApiTest.product`·`one`, `Options.label`
- Produces: `StockController`(뼈대), `StockApiTest.decoded`·`variant`, 의존성 ZXing core

- [ ] **Step 1: 판·OSV·라이선스 다시 보기**(스펙 5절 1)
  - `curl -s https://repo1.maven.org/maven2/com/google/zxing/core/maven-metadata.xml` 의 `<release>`.
  - OSV `POST https://api.osv.dev/v1/querybatch` — `{"queries":[{"package":{"ecosystem":"Maven","name":"com.google.zxing:core"},"version":"<판>"},{"package":{"ecosystem":"Maven","name":"com.google.zxing:core"}}]}` 가 둘 다 빈 결과.
  - 라이선스는 그 판의 `zxing-parent` POM.
  - `release` 가 3.5.4 가 아니면 그 판으로 OSV 를 다시 본다. **OSV 가 1건이라도 있거나 GA 가 아니면 멈춰 보고한다.**
- [ ] **Step 2: `pom.xml`** — `com.google.zxing:core` 를 Step 1 의 판으로 명시해 넣는다(기존 의존성 꼴 — `tika-core` 옆). `nice -n 19 mise exec -- ./mvnw -B dependency:tree -Dincludes=com.google.zxing` 로 ZXing 아래 전이 의존이 없는지 본다. 결과를 스펙 5절 1 에 「결과(3-I): 판·조회 시각·OSV 0·라이선스·전이 0·jar 크기」로 단다.
- [ ] **Step 3: 실패하는 시험**(`StockApiTest`)
  - `P3I_5_라벨을_복호하면_조합_id_ECC_M_size_37` — 조합 둘인 상품. 라벨마다 `decoded(label).getText()` 가 `variant_id`, 메타데이터 `ERROR_CORRECTION_LEVEL` 이 `"M"`, `size` 37.
  - `P3I_5_SKU_를_바꿔도_같은_QR_SKU_NULL_숨긴_조합_재고_0_도_라벨` — SKU 를 SQL 로 바꾼 뒤 `path` 가 같다. SKU NULL 이면 `sku` null.
  - `P3I_10_라벨_권한_product_view_없으면_403_없는_상품과_꼴_틀린_id_는_404`(`ProductsApiTest.P3A2_7_권한_표` 꼴)
  - `P3I_5_조합_2000_라벨이_모두_나온다` — `generate_series` 로 조합 2,000(`Options.MAX_ROWS`)을 넣고 200·2,000개. 응답 글자 수와 걸린 ms 를 `System.out.printf("P3I 라벨 2000: %d chars, %d ms%n", …)` 한 줄로 찍는다(재기만 한다 — 스펙 5절 3).
  - 해석 1 표의 Task 1 행(`OpenApiFileTest`).
- [ ] **Step 4: Red 확인** — 경로가 없어 404 로 실패하는지 본다(`-Dtest='StockApiTest,OpenApiFileTest'`).
- [ ] **Step 5: 구현** — `labels`: 상품(404) → 조합 전부 → 옵션 그룹 → 「SQL 글자」의 인코딩 한 줄 → `path`. `@ApiResponse` 200·401·403·404·429.
- [ ] **Step 6: Green** — `-Dtest='StockApiTest,OpenApiFileTest'`, 이어 `npm run gen:api`·`npm run typecheck`.
- [ ] **Step 7: 변이** — V1(표). 원복은 Global 의 cp + cmp.
- [ ] **Step 8: 스펙 5절 결과 줄** — 2 에 「결과(3-I): `P3I_5_라벨을_복호하면_…` — 37×37·M」, 3 에 「결과(3-I): 조합 2,000 라벨 <n> chars · <m> ms(시험 한 번, 로컬 Testcontainers)」. 대안(쪽 나눔 등)은 적지 않는다 — Task 5 가 사용자 확인 항목에 「실측 뒤 고를 것」으로만 올린다.
- [ ] **Step 9: 커밋** — `재고 1: ZXing core 의존성(판 명시·OSV 0), A-513 QR 라벨 GET — 서버가 조합 id 의 QR 좌표(ECC M)를 싣고 복호 시험으로 고정`

### Task 2: 식별·A-517 목록(상품 좁히기·출고 대기)·A-514 입고·A-515 조사 (스펙 PI-4~7·9·11, 3절, P3I-1·2·4·5·6·9·10·12, Review Focus 1·2)

**Files:**
- Modify
  - `commerce/catalog/StockController.java`(`exact`·`OUTBOUND`·`list`·`receive`·`count`, 타입 다섯)
  - 시험: `StockApiTest`, `OpenApiFileTest`
  - `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 1 의 `StockController`·`decoded`·`variant`·`hold`, `RefundFixture.placed`·`exchangeRow`·`variant`·`ledgerHolds`(public), `SiteName.strip`·`optionalError`, `Money.priceError`, `OperationLog.recordInTx`
- Produces: `StockController.exact`(Task 3 이 쓴다)

- [ ] **Step 1: 실패하는 시험**(`StockApiTest`)
  - 식별(P3I-6)
    - `P3I_6_SKU_가_다른_상품_이름의_일부여도_그_조합만_exact`
    - `P3I_6_SKU_와_다른_조합의_바코드가_같으면_둘_다_exact`
    - `P3I_6_UUID_꼴이_아닌_값은_500_이_아니고_대문자_UUID_는_그_조합` — `zz`·`1-1-1-1-1` 은 200(이름 갈래), 대문자 UUID 는 한 행·`exact`.
    - `P3I_6_퍼센트와_밑줄은_글자다`, `P3I_6_q_200자_초과와_NUL_은_422`
  - `P3I_5_복호한_글자로_찾으면_그_한_행이고_exact`(`decoded` → `?q=`)
  - 좁히기·흐름(P3I-4)
    - `P3I_4_product_로_좁히면_그_상품의_조합만_꼴이_틀리면_400` — 다른 상품의 SKU 를 `q` 로 줘도 결과 0.
    - `P3I_4_이름_일부와_SKU_로_찾아_입고와_조사를_마친다`
  - `P3I_9_질의_수는_q_있으면_셋_없으면_둘_조합_수와_무관` — 조합 3개·60개 두 상품(ProductsApiTest.java:194 의 셈 꼴).
  - 출고 대기(P3I-12 — Review Focus 1)
    - `P3I_12_출고_대기_주문_네_상태는_들고_배송중_취소_결제실패는_빠진다`(`placed` 를 상태마다, 같은 조합 — `order_items.variant_id` 를 SQL 로 맞춘다)
    - `P3I_12_부분_환불한_paid_품목은_원래_수량으로_센다`(2개 중 `settled_quantity` 1 → 2)
    - `P3I_12_교환_예약_차액결제대기_1_송장_전_교환발송_1_송장_뒤_0_거부_0` — `exchangeRow`(`collected`) + 주문 상태를 SQL 로. 송장은 `INSERT INTO shipments (order_id, kind, return_id, carrier, tracking_no)` 한 행. 거부는 `exchangeRow(…, "rejected", …)`.
    - `P3I_12_목록_outbound_와_조사_기록의_출고_대기가_같다`
  - 입고(P3I-1)
    - `P3I_1_동시_입고_둘은_합산된다` — `hold("SELECT 1 FROM product_variants WHERE id = ? FOR UPDATE", v)` 를 쥔 채 +5 둘을 스레드로 보내고, 둘이 기다리는 것을 `pg_stat_activity` 로 본 뒤 놓는다 → 재고 +10.
    - `P3I_1_수량_0_10001_1_5_는_422_꼴_오류_400_없는_조합_404_숨긴_조합은_받는다`(`variant_id` 없음 422 — 해석 8)
    - `P3I_1_int_넘침은_422_재고가_너무_큽니다`
    - `P3I_1_기록이_실패하면_재고도_그대로`(VariantsApiTest.java:563 의 트리거 꼴, `product.variant_update`)
    - `P3I_1_StockController_에_재고_절대값_대입이_없다` — 소스에서 `stock = ?`·`stock = :` 꼴 0건(`stock = stock +` 만).
  - 조사(P3I-2 — Review Focus 2)
    - `P3I_2_본문의_delta_stock_은_읽지_않는다`
    - `P3I_2_장부를_읽은_뒤_주문이_가져가면_409_재고_그대로` — 목록으로 장부 10 → SQL `stock = stock - 1` → 실측 10 → 409·재고 9.
    - `P3I_2_장부를_읽은_뒤_전체_취소_복원이_끼어들면_409_재고는_복원된_값` — `placed(f, "paid", …)` 의 조합 장부를 읽고 → 관리 전체 취소 `POST /api/admin/shop/orders/{no}/cancel`(3-G 시험의 재인증·사유 꼴)로 RESTORE → 옛 장부로 조사 409 → 재고 = 장부 + q. 끝에 `ledgerHolds`.
    - `P3I_2_Δ_0_은_200_기록_한_줄_재고_그대로`
    - `P3I_2_칸_경계_422` — 실측 −1·1,000,001, 장부 −1·2,147,483,648, 메모 201자. `variant_id` 꼴 오류 400.
  - 권한: `P3I_10_목록은_product_view_입고_조사는_product_manage`
  - 해석 1 표의 Task 2 행(`OpenApiFileTest`).
- [ ] **Step 2: Red 확인** — `-Dtest='StockApiTest,OpenApiFileTest'`. 새 시험이 경로 없음(404)·값 차이로 실패하는지 본다. Task 1 시험은 Green 그대로다.
- [ ] **Step 3: 구현** — 「3-I 에서 정한 것」의 타입·SQL 글자 그대로. `ponytail:` 셋(`OUTBOUND`·`ROWS` 이름 갈래·`COUNT` ABA). 입고·조사는 `tx.execute` 한 트랜잭션에 UPDATE → 머리 → (조사는 `OUTBOUND`) → `recordInTx`. 22003 은 입고만 잡는다(조사는 결과가 곧 실측). `@ApiResponse` 는 스펙 2절 표.
- [ ] **Step 4: Green** — `-Dtest='StockApiTest,OpenApiFileTest,VariantsApiTest,ProductsApiTest'` 를 돌리고 `npm run gen:api`·`npm run typecheck` 한다.
- [ ] **Step 5: 변이** — V2~V8(표). 하나씩 걸고 하나씩 원복한다.
- [ ] **Step 6: 커밋** — `재고 2: 식별 함수(정확 일치), A-517 재고 목록(상품 좁히기·조합별 출고 대기), A-514 입고·A-515 조사를 delta 한 문장으로 — 조사는 장부가 바뀌면 409`

### Task 3: A-516 피킹·작업 로그 키·게이팅·백엔드 전체 (스펙 PI-8·9, P3I-3·6·7·8·10, Review Focus 3)

**Files:**
- Create
  - `src/back/src/main/java/dev/ondolithj/commerce/order/PickController.java`
  - `src/back/src/test/java/dev/ondolithj/commerce/order/PickApiTest.java`
- Modify
  - `shared/OperationLog.java`(`ORDER_PICK`)
  - 시험: `commerce/GatingTest`, `CmsOrdersModeTest`, `OpenApiFileTest`
  - `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: `StockController.exact`, `OrderAdminController.ORDER_NO`, `RefundFixture.placed`, `OperationLog.record`
- Produces: `PickController`, `OperationLog.Action.ORDER_PICK`

- [ ] **Step 1: 실패하는 시험**(`PickApiTest` — 주문은 `RefundFixture.placed`, SKU·바코드는 SQL)
  - `P3I_3_거부는_주문_상태_updated_at_재고_그대로_기록_한_줄_칸_거부는_0줄` — 주문에 없는 조합·초과·모호·맞는 것 없음 넷, 칸 거부(`quantity` 0) 하나. 끝에 모든 조합 재고·주문 행이 처음과 같다.
  - `P3I_3_완료는_기록_한_줄_완료가_아닌_통과는_0줄_주문_재고_그대로`
  - `P3I_6_SKU_와_바코드가_겹치는_코드는_모호_422`
  - `P3I_6_이름_일부만_맞는_코드는_이_주문에_없는_상품_422`
  - `P3I_6_QR_SKU_바코드_셋_모두로_대조된다`
  - `P3I_7_부분_환불한_품목은_남은_수량만_센다`(2개·settled 1 → 목록 1, 둘째 스캔 422)
  - `P3I_7_남은_999_센_998_에서_수량_2_는_422_1_은_complete`
  - `P3I_8_paid_preparing_만_200_나머지_409`(`in_transit`·`delivered`·`payment_pending`·`cancelled`)
  - `P3I_8_counted_가_목록_밖이거나_남은_수량을_넘으면_422_counted`, `P3I_8_없는_주문과_꼴_틀린_번호는_404`
  - `P3I_10_피킹은_order_update_없으면_403`
  - `GatingTest.P3I_10_cms_에서_재고_라벨_피킹_경로_여섯은_지어낸_경로와_같은_404_몸`(:190 `P3D_20_…` 꼴)
  - 해석 1 표의 Task 3 행(`CmsOrdersModeTest`·`OpenApiFileTest`).
- [ ] **Step 2: Red 확인** — `-Dtest='PickApiTest,GatingTest,CmsOrdersModeTest,OpenApiFileTest'`.
- [ ] **Step 3: 구현** — 「PickController.scan 차례」와 SQL 글자 그대로. 잠그지 않고 트랜잭션을 열지 않는다. `@ApiResponse` 는 스펙 2절 표.
- [ ] **Step 4: Green** — 같은 클래스에 `StockApiTest` 를 더해 돌리고 `npm run gen:api`·`npm run typecheck`.
- [ ] **Step 5: 변이** — V9~V11(표).
- [ ] **Step 6: 백엔드 전체 한 번** — `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test`.
  - 실패가 해석 1 표 밖이면 멈춰 보고한다.
  - 클래스·통과 수(surefire 보고서로 셈)를 Task 보고에 적는다.
- [ ] **Step 7: 커밋** — `재고 3: A-516 피킹 대조 — 남은 수량 목록과 정확 일치 스캔, 거부·완료만 작업 로그(order.pick), 주문·재고는 그대로, cms 에는 재고·피킹 경로 없음`

---

## 프런트(Task 4)

### Task 4: A-517 재고·A-513 라벨·A-516 피킹 화면, 링크 셋, 인쇄 숨김, 작업 로그 이름표 (스펙 2절, P3I-4·11·12 화면, Review Focus 5)

**Files:**
- Create: `src/front/src/features/admin/shop/StockPage.tsx`·`LabelsPage.tsx`·`PickPage.tsx`(+ 각 `.test.tsx`)
- Modify
  - `shop/index.tsx`(`SCREENS` 에 `stock`·`labels`·`pick`)
  - `features/admin/AdminLayout.tsx`(`ADMIN_SCREENS` 세 행 — 「재고」는 「상품」 바로 뒤 `menu: true, shop: true`, 라벨·피킹은 `menu: false, shop: true`. h1·로그아웃·nav 에 `print:hidden`) + `AdminLayout.test.tsx`, `features/auth/AdminGate.test.tsx`
  - `shop/ProductEditPage.tsx`(+`.test.tsx`) — 있는 상품에 「QR 라벨」·「이 상품의 재고」
  - `shop/OrderPage.tsx`(+`.test.tsx`) — 「피킹 대조」(해석 7)
  - `features/admin/OplogPage.tsx`(+`.test.tsx`) — `order.pick`

**Interfaces:**
- Consumes: Task 1~3 의 `schema.d.ts`
- Produces: 화면 셋

- [ ] **Step 1: 실패하는 시험**
  - `StockPage.test`
    - `P3I_11_product_manage_없으면_행_폼이_없다`
    - `P3I_11_정확히_한_행이면_입고_칸에_포커스_입고_뒤_검색어가_비고_검색창에_포커스`
    - `P3I_11_입고_조사_성공_문구에_상품_조합_수`(고정 문구 둘)
    - `P3I_11_제출_중에는_행_폼이_잠기고_응답을_못_받으면_그_조합_한_행을_다시_읽고_확인_문구` — 응답을 미룬 채 두 번 눌러 요청이 하나인지, 이어 망 오류로 끝내 `?q=<variant_id>` 요청과 문구.
    - `P3I_11_조사_409_뒤_그_조합_한_행을_다시_읽어_장부가_바뀐다` — 다시 읽은 행의 `stock` 이 다음 조사 본문의 `ledger` 다.
    - `P3I_12_출고_대기_칸과_n_이_있을_때만_조사_안내`
    - `P3I_4_product_주소는_API_에_product_를_싣고_좁힘_안내와_전체_보기`
    - `P3I_11_맞는_것이_없으면_일치하는_조합이_없습니다`
  - `LabelsPage.test`: `P3I_11_라벨은_svg_path_와_상품명_조합_SKU_인쇄_단추는_print_hidden`(SKU null 이면 칸이 비고 `path` 는 속성으로만 들어간다)
  - `PickPage.test`
    - `P3I_11_스캔하면_센_수량이_늘고_스캔_칸이_비고_수량이_1_완료면_전_품목_대조_완료`
    - `P3I_11_422_429_뒤_센_수량이_그대로이고_422_뒤_GET_을_다시_읽는다`
    - `P3I_11_errors_counted_면_센_수량이_빈다`
  - `OrderPage.test`: `P3I_11_피킹_대조_링크는_shop_order_update_paid_preparing_일_때만`(cms + 주문 있음·`in_transit`·권한 없음은 없다)
  - `ProductEditPage.test`: `P3I_4_있는_상품에_QR_라벨과_이_상품의_재고_링크_새_상품에는_없다`
  - `AdminLayout.test`: `P3I_4_재고_메뉴는_product_view_와_shop_일_때_상품_뒤`, `P3I_11_셸의_h1_로그아웃_nav_는_print_hidden` + 해석 1 표의 Task 4 행
  - `OplogPage.test`: `피킹_대조_이름표`
- [ ] **Step 2: Red 확인**
- [ ] **Step 3: 구현**
  - 기존 꼴을 따른다: 쪽 링크 `ProductsPage.tsx:13`, 저장·실패 문구 `ProductVariants.tsx`·`SaveAlert`, 인쇄 `Receipt.tsx:78`.
  - `StockPage`: 해석 4·5, 고정 문구 표. 행 폼은 행마다 하나의 `pending` 으로 두 폼을 잠근다. 장부는 그 행을 그릴 때 읽은 `stock`.
  - `LabelsPage`: `<svg viewBox={`0 0 ${size} ${size}`} shapeRendering="crispEdges" role="img" aria-label={`${상품} ${조합} QR`}><path d={path} /></svg>`. HTML 로 넣지 않는다.
  - `PickPage`: 센 수량은 서버 응답 `counted` 로 바꾼다(화면이 더하지 않는다). 새로 고치면 사라진다(RI-2).
  - 모든 값은 글자로 그린다.
- [ ] **Step 4: Green** — `npx vitest run src/features/admin src/features/auth` 와 `npm run typecheck`.
- [ ] **Step 5: 변이** — VF1~VF3(표).
- [ ] **Step 6: 커밋** — `재고 4: 재고·QR 라벨·피킹 대조 화면 — 스캔 흐름 포커스, 제출 중 잠금과 응답 실패 뒤 그 행 다시 읽기, 출고 대기 안내, A-502·A-505 링크, 인쇄 때 셸 숨김`

---

## 마감(Task 5)

### Task 5: 빌드 예산·프런트·셸 전체·문서 (스펙 5절 4·6·7, 6절)

**Files:**
- Modify
  - `docs/decisions.md`(새 절 「Phase 3-I 구현 결과 (날짜)」 — 「Phase 3-H3 구현 결과」 절 뒤, 파일 끝)
  - `docs/appendix-b.md`(A-513~A-517 행 — 지금 빈 칸, A-502 링크 둘, A-505 「피킹 대조」 링크)
  - 이 계획의 스펙(5절 결과 줄), 개요 `2026-12-10-phase3-commerce-overview.md` 3-I 절 결과 줄

**Interfaces:**
- Consumes: 모든 Task

- [ ] **Step 1: 빌드 예산** — `cd src/front && nice -n 19 npm run build`, 「larger than 500 kB」 0줄. 「시작 전」 Step 3 값과 견준다.
  - 예산(추정): `shop` +6 kB(화면 셋), `AdminGate` +0.4 kB(메뉴 세 행·`print:hidden`·이름표). `index`·`storefront`·`pay`·`won` 은 0 이다.
  - `index`·`storefront`·`pay` 가 늘면 멈추고 주 세션에 보고한다.
  - `shop`·`AdminGate` 가 넘으면 멈추지 않는다. 결정 문서 「사용자 확인 항목」에 RI-7 과 함께 적는다.
- [ ] **Step 2: 프런트·셸 전체** — 셸 `for t in tests/*.test.sh; do bash "$t" || exit 1; done`, 프런트 `cd src/front && nice -n 19 npm test && npm run typecheck`. 백엔드는 Task 3 의 결과를 쓰고 다시 돌리지 않는다.
- [ ] **Step 3: 스캔 한 건의 요청 수**(스펙 5절 6) — `StockPage.test` 의 스캔 흐름 시험이 본 요청 수(검색 GET·입고 POST·검색어를 비운 뒤 GET)를 세어 5절 6 에 결과 줄로 단다. 실제 창고 속도는 재지 않는다.
- [ ] **Step 4: 문서**
  - 결정 문서 절에는 둘만 적는다.
    - **사용자 확인 항목**
      - 스펙 6절 전부: RI-1~8(RI-8 은 (나)로 만들었다), 한계 셋(숫자 SKU 의 수량 칸, 조사 ABA, 피킹 ⑥ 의 상품명).
      - 라벨 응답 크기(Task 1 결과 줄) — 대안(쪽 나눔·조합 고르기)은 「실측 뒤 고를 것」으로만.
      - 화면 글자(고정 문구 표의 임의값), 이 계획의 해석 2~5.
      - 예산을 넘은 묶음, 구현 중 멈춰 보고한 판단.
    - **미실행**
      - E2E — 새 시험을 더하지 않았다. 기존 E2E 는 로컬에서 돌리지 않았고 PR CI 에서 확인한다(push 는 사용자 승인 뒤).
      - 실제 키보드 웨지 스캐너로 인쇄한 라벨 읽기, 용지별 인쇄 배치, 한글 입력 상태의 스캐너 입력.
      - Task 5 의 백엔드 전체 시험 — Task 3 에서 한 번 돌렸고 그 뒤 백엔드 변경이 없다.
      - 메모리 측정 — Phase 3 끝에 한 번.
  - 부록 B 세 곳, 스펙 5절 결과 줄(4·6·7), 개요 3-I 절 결과 줄.
- [ ] **Step 5: 커밋** — `재고 5: 3-I 구현 결과(사용자 확인 항목·미실행), 부록 B A-513~A-517·A-502·A-505, 결과 줄`

---

## 변이 번호 표

| # | Task | 변이 | Red 시험 |
|---|---|---|---|
| V1 | 1 | 인코딩의 ECC 힌트를 뺌(기본 L) | `P3I_5_라벨을_복호하면_조합_id_ECC_M_size_37` |
| V2 | 2 | `ROWS` 의 `CASE` 를 `OR` 로(정확 일치가 있어도 이름 일치를 더함) | `P3I_6_SKU_가_다른_상품_이름의_일부여도_그_조합만_exact` |
| V3 | 2 | `exact` 가 `UUID_FORM` 없이 `?::uuid` 에 `q` 글자를 묶음 | `P3I_6_UUID_꼴이_아닌_값은_500_이_아니고_…` |
| V4 | 2 | `OUTBOUND` 의 `NOT EXISTS (… shipments …)` 를 뺌 | `P3I_12_교환_예약_…_송장_뒤_0_…` |
| V5 | 2 | `OUTBOUND` ① 을 `i.quantity - i.settled_quantity` 로 | `P3I_12_부분_환불한_paid_품목은_원래_수량으로_센다` |
| V6 | 2 | 옵션 그룹을 행마다 읽음 | `P3I_9_질의_수는_…` |
| V7 | 2 | 입고를 읽고-쓰기로(`SELECT stock` 뒤 `SET stock = ?`) | `P3I_1_동시_입고_둘은_합산된다`·`P3I_1_StockController_에_재고_절대값_대입이_없다` |
| V8 | 2 | `COUNT` 의 `AND stock = ?` 를 뺌 | `P3I_2_…주문이_가져가면_409…`·`P3I_2_…전체_취소_복원…409…` |
| V9 | 3 | `LINES` 를 `sum(i.quantity)` 로 | `P3I_7_부분_환불한_품목은_남은_수량만_센다` |
| V10 | 3 | ⑦ 비교를 `>` → `>=` | `P3I_7_남은_999_센_998_에서_…` |
| V11 | 3 | ⑤ 에서 첫 조합을 고름(둘 이상이어도 통과) | `P3I_6_SKU_와_바코드가_겹치는_코드는_모호_422` |
| VF1 | 4 | 스캔 흐름 입고 성공 뒤 검색어를 비우지 않음 | `P3I_11_정확히_한_행이면_…_검색어가_비고_…` |
| VF2 | 4 | 제출 중 잠금(`disabled`)을 뺌 | `P3I_11_제출_중에는_행_폼이_잠기고_…` |
| VF3 | 4 | 피킹 422 에 센 수량을 비움 | `P3I_11_422_429_뒤_센_수량이_그대로이고_…` |

- 뺄셈 꼴 비교(86 5.18)는 변이로 걸지 않는다 — 수량 ≤ 999 라 덧셈 꼴도 넘치지 않아 Red 가 나지 않는다. 경계(V10)로 고정한다.
- V4·V5 는 같은 조각의 다른 항이다. 하나씩 걸고 하나씩 원복한다.

## 완료 기준 대조표 (스펙 4절)

| P3I | Task | P3I | Task |
|---|---|---|---|
| 1 | 2 | 7 | 3 |
| 2 | 2 | 8 | 3 |
| 3 | 3 | 9 | 2 |
| 4 | 2(API)·4(화면·링크) | 10 | 1(라벨)·2(재고)·3(피킹·게이팅) |
| 5 | 1(복호)·2(한 행) | 11 | 4 |
| 6 | 2(목록)·3(피킹) | 12 | 2(API)·4(화면) |

## 묶음 경계와 PR 경계

- PR 은 하나다(3-I). **3-H3 PR 이 먼저 합쳐진 뒤에 올린다** — 이 브랜치는 3-H3 위에 쌓였고 rebase 하지 않는다. 커밋은 이 계획 + 다섯 + 보정이다.
- 백엔드 Task 1·2·3 은 차례가 있다. 2 는 1 의 `StockController`·`decoded` 를, 3 은 2 의 `exact` 를 쓴다.
- 프런트 Task 4 는 Task 3 의 `schema.d.ts` 위에서 한다.
- Task 2 가 가장 크다(시험 스물넷 안팎·변이 일곱). 쪼개야 하면 입고·조사(P3I-1·2, V7·V8)를 Task 3 앞으로 옮긴다. 식별·목록·출고 대기는 함께 둔다 — 조사 기록이 `OUTBOUND` 를 쓴다.
- Task 4 가 크면 `PickPage`·`OrderPage` 링크·`OplogPage` 를 Task 5 앞의 새 Task 로 뗀다(커밋 메시지는 `재고 4b: …`).

## 자체 검토

1. **스펙 덮기**
   - PI-1 → Task 1~4 의 Files. PI-2·3 → Task 1. PI-4·5·6·7·11 → Task 2. PI-8·9 → Task 3(+ Task 2 의 입고·조사 기록). PI-10 → 바꾸지 않음(RI-4 는 Task 5 문서).
   - 2절 화면 → Task 4. 3절 「재고를 쓰는 기존 길」 → Task 2 `P3I_2_*` 둘. 5절 1~3 → Task 1, 4·6·7 → Task 5. 6절 → Task 5 문서.
2. **이름 대조** — 아래 이름이 Task 사이에 같은 글자다.
   - `StockController.exact`·`OUTBOUND`·`UUID_FORM`·`StockRow.outbound`, `StockApiTest.decoded`·`variant`·`hold`
   - `PickController`·`PickInput.counted`·`PickResult.complete`, `OperationLog.Action.ORDER_PICK`(`order.pick`)
3. **바뀌는 기존 시험**: 해석 1 표뿐이다(grep `"/api/admin/shop/products/{id}/variants"`·`"상품", "카테고리"`·`slice(-2)`·`/api/admin/shop/policy", madeAdmin`). 표 밖이 깨지면 멈춘다.
4. **Review Focus**: 다섯 모두 소유 Task 에 시험 이름과 변이가 있다.
5. **스펙과 달라진 곳**: 없다(이 계획은 스펙 확정본과 같은 커밋에서 썼다). 스펙이 침묵한 곳은 해석 2~8 이다.
