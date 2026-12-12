# Phase 3-D 설계 — 결제 승인(PG 어댑터·토스·A-209·결제대기 만료)

작성 2026-12-12(파일 이름의 날짜는 주 세션이 정했다), 스펙 담당(역할 에이전트). **사용자 확인 전.** 브랜치 `feat/phase3d-payments`(main `0e05f81`). 원문 ondolith(`~/projects/emirue/ondolith`, `8151c6f`)는 읽기만 했다. 토스페이먼츠 공식 문서는 2026-12-12 에 웹에서 직접 대조했다(부록 A·B). 같은 날 독립 검토를 반영했다(14절).

- **돈이 실제로 움직이는 첫 경로다.** 승인 멱등·금액 대조·상태 전이·키 보관은 DB 제약과 SQL 술어에 둔다. 애플리케이션 검사를 지워도 DB 가 막는 곳은 변이로 확인한다(8.2).
- **운영에 내기 전 필수 조건 둘**(R-9).
  - 3-D 와 3-E 가 모두 머지돼야 한다. 결과 불명(`pending`)인 결제를 닫는 길(A-508)·웹훅·입금 기한은 3-E 다. 3-D 만으로는 그런 주문과 `awaiting_deposit` 주문이 재고를 잡은 채 남는다.
  - CQ2 (나) 수동 실측 한 번(문서용 테스트 키, 사용자 몫 — 자동화할 수 없다). 실제 결제창이 열리고 브라우저 콘솔의 CSP 위반이 0, 성공 이동이 최상위 창이어야 한다(8.5, 14절 I-7).
- **결정의 정본**: `docs/decisions.md` 「Phase 3 커머스 — 기획 결정 (2026-12-10)」. 채택한 추천안 CQ1 (가)+(ㄴ)·CQ3 (가)·CQ7 (가)·CQ9 (가)·CQ10 (가)·CQ12 (가)는 뒤집지 않는다. CQ4 는 3-E 몫이고, 전제가 바뀐 것만 올린다(R-16).
- **입력**: 개요 `2026-12-10-phase3-commerce-overview.md` 3-D 절(267~273행)·3-E 절·4.5 위험 1~7·15·16, 3-C 스펙 11절·13절(R-3·R-25·R-26·비회원 응답 유실), `docs/decisions.md` 「Phase 3-C 독립 최종 검토」 M-4·M-5·M-11.
- **표기**: 「확인」은 이 작업에서 파일·코드·문서를 직접 연 사실이다(`파일:줄` 또는 URL). 「추정」은 보지 않은 판단이고, 9절에서 실측한다. 「미확인」은 찾았으나 공식 출처에 없는 것이다.
- **문서만 썼다.** 코드·빌드·시험·Docker·토스 호출은 하지 않았다. 측정 Task 는 없다(Phase 3 끝에 한 번 — 개요 6절).
- **번호**: 결정 `PD-n`(저장소 결정 D-1~D-4 와 섞이지 않게), 완료 기준 `P3D-n`, 승인 전 해석 `R-n`, 변이 `Vn`, 마이그레이션은 「V24」.

---

## 0. 목표·범위

### 0.1 목표

- shop 사이트의 회원과 비회원이 3-C 에서 만든 `payment_pending` 주문을 토스 결제창(카드·간편결제)으로 결제한다. 서버가 승인 API 를 부르고, 승인되면 주문이 `paid` 가 된다.
- **금액은 서버가 정한다.** 결제창에 넘기는 금액도, 승인 API 에 보내는 금액도 `orders.total_amount` 다. 콜백의 `amount` 는 대조에만 쓴다. 다르면 승인 API 를 부르지 않는다.
- **주문당 살아 있는 결제는 하나다.** 부분 유니크가 막는다. 선점 행을 커밋한 뒤, 트랜잭션·DB 연결 밖에서 PG 를 부른다.
- **HTTP 200 은 승인이 아니다.** 응답의 상태가 `DONE` 일 때만 `paid` 다. 결과를 모르면 조회 API 로 한 번 묻고, 승인 API 를 다시 부르지 않는다. 거절 코드도 조회로 `DONE` 이 아님을 본 뒤에 실패로 적는다.
- 결제되지 않은 주문은 생성 10분 뒤 `payment_failed` 가 되고 재고가 돌아온다. 만료와 승인 선점이 겹쳐도 재고가 두 번 풀리지 않고, 결제된 주문이 만료되지 않는다.
- 결제 키는 최고 관리자가 A-209 에서 넣는다. 시크릿 키는 봉인해 저장하고 다시 보이지 않는다. 「사용 안 함」이면 주문서·주문 생성·결제 경로가 503 이다.

### 0.2 범위

| 항목 | 이 단계가 만드는 것 |
|---|---|
| FR-605 PG 어댑터 | `PaymentGateway`(승인·취소·조회·웹훅 검증 넷 — PD-4)와 토스 구현 `TossGateway`(JDK `HttpClient`). 3-D 가 부르는 것은 승인·조회다. 웹훅 검증은 이름만 두고 구현은 3-E 다 |
| A-209 결제 설정 | `GET`·`POST /api/admin/shop/payment`, 연결 확인 `POST /api/admin/shop/payment/verify`, 관리 화면 「결제 설정」 |
| P-407 결제 준비 | `GET /api/shop/orders/{orderNo}/payment`, 결제 문서 `pay.html`(토스 SDK — PD-3) |
| P-408 승인 | `POST /api/shop/payments/confirm`, 화면 `/checkout/success`(P-410 완료 화면을 겸한다) |
| P-409 실패 | 화면 `/checkout/fail`. 아무것도 쓰지 않는다 |
| FR-609 만료 | `PaymentExpiry`(데몬 스레드 하나, 1분마다) |
| 3-C 고침 | 주문서·주문 생성의 503(「사용 안 함」), 합계 0원 422(R-4), 비회원 주문 뒤 grant 와 세션 옮기기(PD-12) |
| 데이터 | `V24__payments.sql` — `payments`, 삭제·고치기 거부 트리거, 색인 넷 |

### 0.3 범위 밖 — 3-E 와의 경계

- **3-E**: 웹훅 경로 `POST /api/webhooks/payment/{pg}` 와 그 CSRF 제외·64 KiB 상한, `webhook_events`(V25), `verifyWebhook` 의 구현·첫 호출·서명 판정(R-16, 14절 M-6), A-508 대사(`pending` 결제 닫기·「승인 성공 + 기록 실패」 띄우기·「`failed` 인데 PG 는 `DONE`」 띄우기), A-603, 입금 기한 만료(코어 상한 — 11절), 가상계좌 안내 화면, `payment.view` 시드, `payments (status, created_at) WHERE status = 'pending'` 색인.
- **3-F**: 비회원 주문 조회(grant 를 다시 쓴다)·주문 상세. **3-G**: `cancel` 의 첫 호출·`refunded_amount` 칸. **3-H**: `return_id`·교환차액 부분 유니크. 쿠폰은 원문 50 「제외」.
- 실제 토스 왕복·가상계좌 웹훅·브라우저 결제창(CQ2 (가) — 8.5 「미실행」), 메모리 측정(Phase 3 끝).

### 0.4 결정 → 절

| 결정 | 이 스펙 |
|---|---|
| CQ1 (가)+(ㄴ) | PD-8·PD-9·PD-10, 2.6, P3D-4·5·19 |
| CQ3 (가) | PD-12 — 결제 준비·승인은 세션을 만들지 않는다. grant 는 주문 생성의 세션 속성 |
| CQ7 (가) | PD-13·PD-15·PD-16, 2.2, P3D-8~13 |
| CQ9 (가) | PD-21, 2.4, P3D-16·17 |
| CQ10 (가) | PD-5·PD-26, 8절 두 층 |
| CQ12 (가) | PD-3, 6절 |
| CQ13 (가) | PD-23 — A-209 저장만 같은 트랜잭션 기록 |
| 잠금 순서 | 2.5 — `orders → products → product_variants(id 순) → order_items → payments` |

---

## 1. 결정(번호·근거·거부한 대안)

| # | 결정 | 근거 | 거부한 대안 |
|---|---|---|---|
| **PD-1** | **패키지·파일.** 새 코드는 `commerce.payment` 의 여섯 파일이다: `PaymentGateway`(인터페이스·중립 타입), `TossGateway`, `PaymentSettings`(설정 읽기·판정·어댑터 만들기), `PaymentSettingsController`(A-209), `PaymentController`(준비·승인·원문 가림), `PaymentExpiry`. 3-C 는 `CheckoutController` 하나를 고친다(2.7). 코어 변경은 `auth/RateLimitProperties` 칸 둘이다(승인 주문별 — PD-22, 연결 확인 시간당 — PD-10). 모든 처리기는 `/api/shop`·`/api/admin/shop` 아래다 | `checkCommerce`(`GuardCheck.java:193-210`, 확인), `MailSettings`·`MailController` 의 나눔(확인) | 기존 `order` 패키지에 섞기 — 결제 설정·어댑터가 주문 처리기와 한 패키지가 된다 |
| **PD-2** | **결제 제품은 결제창(구버전)·API 개별 연동 하나다.** 키는 `test_ck_`/`live_ck_`·`test_sk_`/`live_sk_` 만 받는다. 결제창은 `payment({customerKey}).requestPayment({method: "CARD", windowTarget: "self", …})` 다. 카드·간편결제만 열리고 가상계좌는 우리 화면에 나오지 않는다. 서버는 그래도 `WAITING_FOR_DEPOSIT` 을 `awaiting_deposit` 으로 옮긴다(P3D-10 ④ — 클라이언트 키는 공개 값이라 누구나 다른 수단으로 SDK 를 부를 수 있다) | 공식: `method` 값에 `CARD`·`VIRTUAL_ACCOUNT` 등이 있고 수단을 코드가 고른다(sdk/v2/js/payment). 주문서형·결제창형(위젯)은 `gck`/`gsk` 키이고 수단을 토스 어드민이 정한다(api-keys, payment-widget). 보안 키(웹훅 서명)는 「API 개별 연동 키에만 발급돼요」(api-keys, 확인). 원문 73 도 `test_ck`/`test_sk` 다 | 위젯(`gck`) — 공식 권장이지만 코어가 수단을 강제하지 못해 3-D 에 가상계좌(입금 안내 화면·웹훅)가 들어온다. 두 갈래 모두 — 프런트 호출이 둘이 된다. **사용자 확인 전(R-2)** |
| **PD-3** | **토스 SDK 는 별도 HTML 입구 `pay.html` 에서만 싣는다.** SPA 의 CSP 는 `vite.config.ts` 의 `<meta>` 하나다(`:10-11`, 확인). meta CSP 는 더 넣으면 좁아질 뿐 넓어지지 않는다. 그래서 라우트 하나만 넓힐 수 없다. `pay.html` 은 Vite 의 둘째 입구이고 자기 CSP meta(6.2)를 갖는다. **토스 스크립트는 정적 태그로 두지 않는다.** 모듈이 결제 준비 GET 200 을 받은 뒤에만 상수 주소 `https://js.tosspayments.com/v2/standard` 의 `<script>` 하나를 만들어 붙인다(`createElement(` — html-sinks 예외 한 줄, 6.5). 프런트 빌드는 하나라 `pay.html` 은 cms 배포에도 있다. cms 에서는 준비 GET 이 404 라 스크립트가 실리지 않는다(14절 I-6). 화면은 정적 마크업에 `textContent` 만 채우는 작은 모듈이다(React 없음). `windowTarget: "self"` 라 결제창은 전체 이동이다. `frame-src 'none'` 을 그대로 둔다 | 공식: 스크립트 주소 `https://js.tosspayments.com/v2/standard`, npm `@tosspayments/tosspayments-sdk` 의 `loadTossPayments`(sdk/v2/js/environment). `windowTarget` 기본은 PC `iframe`, 모바일 `self`(sdk/v2/js/payment). html-sinks 가 `src/front/src` 의 `createElement(` 를 센다 — `pay.html` 자체는 그 밖이다(`tests/html-sinks.test.sh`, 확인). 사이트 유형은 실행 중에 정해진다(`VITE_` 변수 없음, 확인). 개요 4.5-15 「그 화면에만 CSP 출처를 넓힌다」 | 정적 `<script>` 태그(첫 판) — cms 배포에서도 `/pay.html` 을 열면 토스 스크립트가 실린다(I-6). 전역 CSP 넓히기 — cms 사이트·관리 화면까지 토스 스크립트 출처가 열린다. npm 로더 — 새 의존성(OSV·판 확인), 원격 스크립트를 결국 싣는지 미확인. `iframe` 창 — `frame-src` 를 넓히고 성공 이동이 최상위인지 미확인 |
| **PD-4** | **어댑터 인터페이스는 넷이다: 승인 `confirm`·취소 `cancel`·조회 `lookup`·웹훅 검증 `verifyWebhook`.** 3-D 가 부르는 것은 `confirm`·`lookup`(연결 확인 포함 — PD-10)이다. `cancel(paymentKey, reason, amount, idempotencyKey)` 는 공식 경로·칸(`cancelReason` 200자 이하, `cancelAmount` 생략 = 전액)으로 토스 구현과 선 시험까지 두고 첫 호출은 3-G 다 — 카드만 받으므로(PD-2) 가상계좌 환불 계좌 칸은 쓰지 않는다. **`verifyWebhook` 은 이름만 둔다.** 3-D 의 토스 구현은 `UnsupportedOperationException` 을 던지고, 부르는 곳이 없다. 보안 키 파라미터, 헤더 이름의 대소문자 처리, `Optional` 빈 값의 뜻(모르는 모양인가, 서명 불일치인가)은 3-E 가 정한다. 그때 시그니처가 바뀔 수 있다(14절 M-6). 토스 고유 이름(`paymentKey`·`orderId`·`DONE`)은 `TossGateway` 밖으로 나가지 않는다. 결과는 봉인 타입 다섯 갈래다(5절) | 개요 3-D 범위·FR-605 「메서드 넷」, CQ10 (가) 「메서드 넷, 호출 횟수를 센다」, 원문 `gateway.go:31-41`(확인 — 넷). 구현이 토스·가짜 둘이라 인터페이스가 정당하다. 공식 취소 칸(reference, 확인). 공식 웹훅 서명(부록 A)은 보안 키·발송 시각이 필요하다 — 3-D 에는 그 칸이 없다 | 호출처가 있는 둘만(이 스펙 첫 판) — 요청서·승인된 CQ10 의 「넷」을 줄인다. 3-D 에 본문 해석을 구현(첫 판) — 서명 판정 없는 해석기가 「검증」이라는 이름으로 남고, 3-E 가 보안 키·헤더를 더하며 어차피 고친다(M-6) |
| **PD-5** | **토스 구현.** JDK `java.net.http.HttpClient` 하나를 정적 필드로 공유한다(연결 시한 10초, 리다이렉트 따르지 않음). 기본 주소는 코드 상수 `https://api.tosspayments.com` 이다. 요청마다 `Authorization: Basic base64(UTF-8(시크릿 + ":"))`, 승인 POST 에 `Idempotency-Key: <payments.id>`, 요청 시한 30초. 본문은 `ofInputStream` 으로 받아 `readNBytes(1 MiB + 1)` — 넘으면 결과 불명. 요청 본문은 `Map` 으로, 응답은 `JsonNode` 트리로 읽는다(앱 `JsonMapper` 는 SNAKE_CASE — 레코드로 쓰면 `payment_key` 가 된다). `paymentKey` 는 경로 한 조각으로 인코딩한다. `toString` 은 시크릿을 싣지 않는다. 예외 메시지·URI 를 로그에 쓰지 않는다(경로에 결제 키가 있다). 승인은 재시도하지 않는다 | 원문 50 사양·86 8.4(30초)·4.8(1 MiB), 원문 `toss.go:39·221-284`(확인). 공식: Basic 은 「시크릿 키 뒤에 `:`을 추가하고 base64로 인코딩」, BOM 이면 `77u/`(authorization), 멱등키 300자·15일(idempotency-key). `application.properties` 의 SNAKE_CASE(확인) | 토스 SDK·WebClient — 새 의존성. `ofByteArray` — 상한 없이 다 읽는다. 기본 주소를 설정 키로 — 운영 설정이 승인 요청을 임의 주소로 보낸다(원문 19 A-209 「받지 않는 필드」) |
| **PD-6** | **응답 해석은 fail-safe 다**(2.3 표 — 공식 승인 오류 49개를 모두 분류했다). `Declined`(거절이 확실한 코드)도 **조회 한 번으로 `DONE`·입금 대기가 아님을 본 뒤에만** `failed` 로 내린다(14절 I-3). `BadKey`(인증 단계 거부 — 승인 처리 전)는 조회 없이 `failed` 다(같은 키로 조회해도 인증에서 막힌다). 그 밖(5xx·`ALREADY_PROCESSED_PAYMENT`·`ALREADY_PROCESSING_REQUEST`·`PROVIDER_ERROR`·`CARD_PROCESSING_ERROR`·`UNAPPROVED_ORDER_ID`·`IDEMPOTENT_REQUEST_PROCESSING`·시한·1 MiB 초과·파싱 실패·표 밖 코드)은 결과 불명이고, 조회 API 를 한 번 부른다. 조회가 정하지 못하면 결제는 `pending` 으로 남는다(3-E 가 닫는다) | 모르는 것을 `failed` 로 접으면 부분 유니크가 재결제를 열어 이중 청구가 된다(원문 30 주석의 거울). 원문 50 「결과 불명 → 조회로 한 번, 승인·실패만」(확인). 공식 승인 오류 표 49개·조회 오류 표 7개(error-codes 의 `apiSpec.core`, 확인 — 부록 A). `EXPIRED_PAYMENT` 는 표에 없고 세션 만료는 `NOT_FOUND_PAYMENT_SESSION`(404)이다 | 원문 `apiError` 의 「5xx 밖 4xx 는 거부」 — `PROVIDER_ERROR`(400, 「잠시 후 다시 시도」)를 확정 실패로 읽는다. 원문 50 「네트워크 오류는 10분 안에서 즉시 재시도」 — 공식은 오류 뒤 원인 확인을 권하고 재시도는 이중 승인 위험만 더한다(R-8) |
| **PD-7** | **상태 접기**: `DONE` → 승인, `WAITING_FOR_DEPOSIT` → 입금 대기, `ABORTED`·`EXPIRED` → 실패, `CANCELED`·`PARTIAL_CANCELED` → 취소됨, `READY`·`IN_PROGRESS`·모르는 값 → 대기 | 공식 Payment `status` 여덟 값(reference, 확인), 원문 `toss.go:304-322`(확인 — 모르는 값은 대기) | 모르는 값을 실패로 — 실제 승인을 실패로 적어 물건이 안 나가고 재결제가 열린다 |
| **PD-8** | **A-209 저장.** 설정 키 셋: `payment.provider`(`toss` 또는 행 없음 = 사용 안 함), `payment.client_key`(평문 — 공개 값), `payment.secret_key`(`Seal`, AAD = 키 이름). 저장은 `settings.update` + **최고 관리자 + 재인증**이다. 차례는 `MailController` 와 같다: 재인증 → 최고 관리자(아니면 `SETTINGS_DENIED` 기록·403) → 칸 → 저장. 시크릿 빈 칸은 「그대로 두라」다. 칸 검사: 결제사 ∈ {``, `toss`}, 클라이언트 키 `^(test\|live)_ck_[!-~]{1,190}$`, 시크릿 `^(test\|live)_sk_[!-~]{1,190}$`, 두 키의 `test`/`live` 가 같다(저장된 시크릿은 열어서 접두사만 본다). 위젯 키(`_gck_`·`_gsk_`)는 422 「결제창(구버전)·API 개별 연동 키(…_ck_…/…_sk_…)를 넣으세요」. 사용 안 함으로 바꿔도 키는 남는다. 응답·OpenAPI 에 시크릿 값이 없다(`secret_key_set` 뿐). 저장 레코드의 `toString` 은 시크릿을 가린다 | CQ1 (가)+(ㄴ)(사용자 확인 전), `MailController.java:88-101·172-260`(확인 — 같은 장치), 원문 19 A-209(확인 — 테스트/라이브 플래그를 받지 않는다, 키가 말한다). 공식: 「세트가 아닌 키를 사용하거나 테스트 또는 라이브 키를 섞어 사용하면 `INVALID_API_KEY`」(api-keys, 확인) | 접두사를 보지 않기 — 섞인 키가 구매자가 카드를 넣은 뒤에야 드러난다(원문 19 「가장 나쁜 순서」). 키를 설정 파일·환경변수로 — CQ1 에서 거부 |
| **PD-9** | **판정은 한 곳이다**: `PaymentSettings.state(values, seal)` = 결제사 없음 → `disabled`, 저장된 시크릿을 열 수 없음 → `unreadable`, 키 하나라도 없음 → `missing`, 아니면 `configured`(`MailSettings.state` 꼴). 어댑터는 `configured` 일 때만 요청마다 만든다 — 다음 요청부터 반영된다. 어댑터가 없으면 주문서(주인이 있을 때)·주문 생성·결제 준비·승인이 **503** 「지금은 결제를 받지 않습니다」다 | 원문 19 A-209 「어댑터가 없는 것이 곧 사용 안 함」·「반영 시점: 다음 요청부터」(확인), 개요 3-D ⑧ | 라벨·경로만 닫기 — 원문이 거부(「관리자는 껐다고 믿는데 고객은 결제를 끝까지 완료한다」). 시크릿 없이 클라이언트 키만이면 경고만(원문) — 결제창은 열리고 승인이 실패한다. 503 이 더 이르다 |
| **PD-10** | **연결 확인**: 저장된 시크릿으로 존재할 수 없는 결제 키(`ondolithj-probe-<무작위 16 hex>`)를 `lookup` 한다. 없음(404) → `accepted`, 키 거부 → `rejected`, 그 밖 → `unreachable`. 늘 200 `{result}`(메일 시험 발송 꼴). 결제 설정이 `configured` 가 아니면 409. 권한은 `settings.update`(운영자도), 재인증·작업 로그 없음. **관리자마다 시간당 5회**(`ondolithj.rate-limit.payment-verify-per-hour`, 키 `payment-verify:<actor id>`, 넘으면 429·`Retry-After` — 14절 M-7) | 원문 `toss.go:178-219` 의 `VerifyCredentials`(확인 — 404 `NOT_FOUND_PAYMENT` 면 키가 맞다), CQ1 「연결 확인·상태 보기는 `settings.update`」, 메일 시험 발송 200 꼴(`MailController.java:264-`, 확인). 한도는 메일 시험 발송의 `hourly.hit("mail-test:" + actor.id(), limits.mailTestPerHour())`(`MailController.java:300`, 확인) 꼴 — 누를 때마다 바깥 호출이 하나다 | 실제 결제 — 돈이 든다. 422·502 로 가르기(원문) — 이 저장소의 시험 발송은 실패도 200 이다 |
| **PD-11** | **결제 준비(P-407)** 는 `GET` 이고 아무것도 쓰지 않는다. 세션을 만들지 않는다. 주문은 주인 술어로만 찾는다(2.1). 응답은 `{order_no, order_name, amount, client_key, success_url, fail_url}` 이고 금액은 `orders.total_amount` 다. 성공·실패 주소는 설정 파일 `ondolithj.site-url`(`MailLinks.base()`)로 서버가 만든다. `order_name` 은 첫 품목 스냅샷 이름(+「 외 N건」)이고 UTF-16 100자 이하로 자른다. 고객 이메일·이름·전화는 토스에 넘기지 않는다(R-12) | 원문 19 P-407 「받지 않는 필드」(`amount`·`successUrl`·`failUrl` — 확인). 공식 `orderName` 100자, `customerEmail` 등 선택(sdk/v2/js/payment). `MailLinks.java:14-25`(확인) | 원문의 세션 `pending_order_id` — 주인 술어가 같은 일을 하고 세션 쓰기가 생긴다(CQ3). `Host` 헤더로 주소 만들기 — 열린 리다이렉트 |
| **PD-12** | **비회원 접근(grant).** 비회원 주문이 커밋되면 세션 속성 `ondolithj.order_grant`(주문 id, 최근 10개)에 그 주문을 더한다. 그리고 3-C 의 `request.changeSessionId()` 를 **세션 옮기기**로 바꾼다: 속성을 복사 → 옛 세션 `invalidate()`(행이 바로 지워진다 — 추정) → `getSession(true)` → 복사한 속성과 grant. 같은 세션으로 동시에 돈 다른 요청이 끝나며 저장해도 옛 `PRIMARY_ID` 행이 없어 0행 갱신이라 되살아나지 않는다(추정 — 9절 1). 결제 준비·승인의 주인 술어는 `o.user_id = :me OR (o.user_id IS NULL AND o.id = ANY(:grant))` 다. **실측이 추정과 다르면** (나) 전용 HttpOnly 쿠키 + DB 해시로 바꾸고 사용자에게 올린다 | 3-C R-26 실측: 20회 중 19회 옛 ID 되쓰기(`docs/decisions.md` 3-C 결과, 확인). 3-C C-13 「grant 는 3-D 결제 준비가 처음 쓴다」(확인). 결제는 토스로 갔다 돌아오는 전체 이동을 건너야 한다 — 세션 쿠키는 건너고 메모리는 건너지 못한다. html-sinks 가 `localStorage`·`sessionStorage` 를 센다(확인) | (나) 전용 쿠키 — R-26 과 이동을 모두 견디나 CQ3 (가) 「세션 기반」과 어긋나고 키·만료를 직접 만든다. (다) `changeSessionId` 그대로 — R-26 에서 grant 를 잃는다(20회 중 19회). (라) 응답의 일회용 토큰 — 이동을 건너려면 주소나 저장소를 지나야 한다(비밀이 든 주소, 싱크 금지). (마) 콜백 `orderId` 만 믿기 — 원문 19 P-408 이 거부(남의 주문 상태를 바꾼다). **R-5 — 사용자 확인 전** |
| **PD-13** | **승인(P-408) 순서**(2.2): 트랜잭션 1 — 주문 행 `FOR NO KEY UPDATE`(주인 술어) → 상태 → 금액(키가 있을 때) → 주문별 한도 → **살아 있는 `pending` 결제**(같은 키·키 없음 → 조회만, 다른 키 → 409) → 10분 창(새 선점에만, 잠금 뒤 별도 문장) → 선점 `INSERT … ON CONFLICT … DO NOTHING` → **커밋**. 그다음 트랜잭션·DB 연결 밖에서 `confirm`. 결과 불명·거절이면 `lookup` 한 번(PD-6). 트랜잭션 2 — 주문 행 잠금 → 결제 비교-교환 → `OrderStatus.move`. 창은 DB 시계 `clock_timestamp()` 이고 만료 작업과 같은 경계다(`>` 와 `<=`). 금액 불일치·창 초과면 결제 행도 PG 호출도 없다. **살아 있는 결제를 창보다 먼저 본다** — 9분 50초에 승인이 결과 불명으로 끝난 뒤 10분 30초에 「다시 확인」하면 조회로 닫혀야 한다. 창이 먼저면 409 「장바구니에서 다시 주문해 주세요」가 되어 손님이 두 번 산다(14절 I-1) | CQ7 (가), 원문 19 P-408 ①~⑥·`payment.go:69-222`(확인 — 잠금 안 상태 검사, 선점 뒤 커밋), 3-C M-4(`now()` 는 트랜잭션 시작 시각). 잠금 문장 안의 `clock_timestamp()` 는 잠금을 기다리기 전 시각일 수 있다(14절 M-2, 9절 3) | 한 트랜잭션 안에서 호출 — 30초 동안 연결을 쥐어 풀이 마른다(개요 4.5-4). 금액 대조를 선점 뒤로 — 위조 금액이 행을 만든다. 창을 살아 있는 결제보다 먼저(첫 판) — I-1 |
| **PD-14** | **금액 대조.** 요청 `amount` 는 `payment_key` 와 함께만 오고(2.2 0), 칸은 `String` 이며 `^(0\|[1-9][0-9]{0,9})$` 만 받는다(글자 `"1000.0"`·`"+1000"`·`"1e3"` 은 422). JSON 숫자 토큰은 Jackson 이 글자로 바꿔 받을 수 있다(9절 6) — 그러면 `1000` 은 `"1000"` 과 같고 `1000.0`·`1e3` 은 정규식이 막는다. 어느 쪽이든 받는 값은 정규식을 지난 정수 글자뿐이다(14절 M-9). `long` 으로 읽어 `orders.total_amount` 와 견준다. 선점 행의 금액은 같은 INSERT 가 `orders.total_amount` 를 옮긴다(Java 값이 아니다). 승인 응답의 `totalAmount`·`orderId` 가 다르면 결제를 `pending` 으로 두고 원문을 남기며 ERROR(3-E A-508 몫) 다. 대조의 단일 출처는 `orders.total_amount` 다 — 그 칸은 `subtotal − discount + shipping_fee` CHECK 로 묶였다. 품목 합 불변식(3-C M-5 — DB 가 묶지 않음)은 결제 대조에 쓰지 않는다. **합계 0원 주문은 주문 생성에서 422 다**(3-C 고침, R-4). 1~99원은 카드 최소 금액(100원) 아래라 토스가 거절하고 만료가 닫는다 | CQ6·원문 19 C9, 3-C `orders_total_check`(V23, 확인), 공식 최소 금액: 카드 100원·계좌이체 200원·가상계좌 1원·휴대폰 300원(payment-methods, 확인) | 0원을 그대로 두기(3-C R-25) — 결제할 길 없는 주문이 10분씩 재고를 잡는다. 코어에 카드 최소 금액 상수 — PG 고유 값이 코어로 샌다. 0원 주문을 PG 없이 `paid` 로 — 무료 주문 정책은 사용자 몫 |
| **PD-15** | **살아 있는 결제와 선점 충돌.** 선점 전에(창보다 먼저 — PD-13) 살아 있는 `pending` 주문결제를 읽는다. 같은 `payment_key` 이거나 본문에 키가 없으면(「다시 확인」 — 6.3) **승인이 아니라 저장된 키로 조회 한 번**으로 닫는다(새로고침·응답 유실·첫 요청의 결과 불명). 다른 키의 `pending` 이면 409 「다른 결제를 확인하고 있습니다」. 키가 없는데 살아 있는 결제도 없으면 409 「확인할 결제가 없습니다. 결제를 다시 진행해 주세요」(호출 0). 주문 행 잠금이 있으므로 선점의 `ON CONFLICT` 0행은 닿지 않는 겹이다 — 닿으면 같은 판정이다(8.2 V2a). `(pg, payment_key)` 위반(23505 `payments_pg_key_key` — 실패한 키를 다시 보냄)은 409 「이미 쓴 결제 정보입니다. 다시 결제해 주세요」 | 원문 `paymentConflict`(`payment.go:226-247`, 확인 — 두 유니크를 가른다), 원문 86 5.14(실패 행도 키를 점유 — 확인) | 409 만 — 결과 불명 결제가 3-E 전에는 닫힐 길이 없다. 다시 승인 — CQ7 「재승인 금지」 |
| **PD-16** | **기록(트랜잭션 2)은 비교-교환 둘이다.** 주문 행을 잠그고 상태를 본다: 목표 상태와 같으면 쓰지 않고 그 결과를 돌려준다(같은 결과의 두 번째 기록). `payment_pending` 이면 `UPDATE payments … WHERE id = ? AND status = 'pending'` → `move`. 어느 쪽이 0행·거짓이거나 DB 오류면 되돌리고, **트랜잭션 3** 에서 원문만 `pending` 행에 남긴 뒤 ERROR 와 500 「결제는 완료되었으나 처리 중 오류가 발생했습니다. 고객센터로 문의해 주세요」(원문 19 #6). 결제는 `pending` 이라 3-E 가 띄운다 | 원문 50 「승인 성공 + 우리 DB 기록 실패 — 가장 위험」·「원문 응답을 통째로 보관」(확인), 3-C C-7 `move`(`OrderStatus.java:61-68`, 확인) | 기록 실패를 삼키고 200 — 고객은 냈는데 주문이 대기다. 원문을 남기지 않기 — 사후 대조의 근거가 없다 |
| **PD-17** | **V24 `payments`**(4절). 칸은 3-D 가 쓰는 것만 둔다(3-C C-3). 금액 칸 이름은 `amount`(선점 때 정해진다 — 승인 전에도 있다). `kind` CHECK 에는 `order`·`exchange_diff` 둘을 지금 넣는다(C-6 과 같은 이유 — 돈 표의 CHECK 를 단계마다 갈지 않는다). `return_id`·짝 CHECK·교환 부분 유니크는 3-H, `refunded_amount` 는 3-G 다. 부분 유니크 둘: 살아 있는 주문결제 하나(`WHERE kind = 'order' AND status <> 'failed'`), `(pg, payment_key)`. `amount BETWEEN 1 AND 2000000000`. `secret` 200자 이하(공식은 50 — 기록 실패를 만들지 않게 넉넉히). `(status = 'approved') = (approved_at IS NOT NULL)`. 카드 칸이 없다 | 원문 30 `payments`(1122~1162행, 확인), 3-C C-3·C-6, 공식 `secret` 최대 50(reference) | `return_id` 를 지금 — 가리킬 `returns` 표가 없다(원문도 그 단계가 FK 를 건다). 교환 값을 3-H 에서 — `payments_kind_check` 를 돈 표에서 갈아 끼운다 |
| **PD-18** | **트리거**(V23 의 `commerce_refuse_change()` 재사용): 행 DELETE 거부, 정해지면 그대로인 칸(`id, order_id, kind, pg, payment_key, amount, created_at`)의 `UPDATE OF` 거부, **끝난 결제의 칸(`status, raw_response, secret, approved_at`)은 `OLD.status <> 'pending'` 이면 거부.** 그래서 `approved → failed` 처럼 부분 유니크를 다시 여는 고치기를 DB 가 막는다. `updated_at` 과 이후 단계가 더하는 칸(`refunded_amount`)은 목록 밖이다. 같은 이유로 `failed → approved` 도 막힌다 — 잘못 `failed` 로 내린 결제(PG 는 `DONE`)는 앱이 고칠 수 없다. 그래서 거절도 조회로 확인한 뒤 내리고(PD-6), 남는 경우는 3-E 대사가 띄운다(11절, 14절 I-3) | 3-C C-5(확인), 원문 이후 단계 UPDATE: 실패 내리기·원문 갱신은 `pending` 행에만, 확인 시각 갱신은 `updated_at` 만(`queries/payment.sql`·`order.sql`, 확인) | DELETE 만 — `approved` 를 `failed` 로 고친 행은 두 번째 결제를 연다(이중 청구) |
| **PD-19** | **색인 넷**: `payments (order_id)`, `order_items (order_id)`(상품 이름·재고 복원이 읽는다), `orders (status, created_at)`(만료가 고른다 — 3-C C-17), `orders (user_id)`(3-F 내 주문이 읽는다 — 3-C 검토가 3-D 로 넘겼다, R-17) | 3-C 독립 최종 검토 M-4(`order_items(order_id)`·`orders(user_id)`·`orders(status)` — 확인), 요청서 명시 | `orders (user_id)` 를 3-F 로(3-C C-3 「그 단계의 질의만」) — 검토가 넘긴 Minor 를 다시 미룬다 |
| **PD-20** | **원문 보관과 가림.** 200 본문은 JSON 트리로 읽어 키 이름(소문자 비교) `cardnumber`·`number`·`pan`·`cvc`·`cvv`·`expirydate`·`expyear`·`expmonth`·**`secret`** 의 값을 `"[가림]"` 으로 바꾼다. 그리고 키 이름이 `orderid`·`paymentkey` 이거나 `key` 로 끝나는 칸(소문자 비교 — `lastTransactionKey` 등) **밖**의 문자열 값에서, 앞뒤가 숫자가 아닌 숫자만 13~19자(`(?<![0-9])[0-9]{13,19}(?![0-9])`)를 `[가림]` 으로 바꾼 뒤 `raw_response` 에 넣는다(14절 M-4 — 첫 판의 `\d[\d \-]{10,}\d` 는 주문번호 `yyyyMMdd-` + 숫자 섞인 10자와 16진 키의 숫자 줄까지 가려 원문 대조를 망친다). 파싱이 실패하면 `{"masked":"파싱 실패로 원문을 버렸습니다"}` 다. 200 이 아닌 응답은 `{"code": <코드>}` 만 남긴다. `secret` 은 자기 칸에만 둔다 | DEC-3.7, 원문 `payment.go:272-330`(확인 — 키와 모양 둘 다), 원문 15 7절 「마스킹 여부를 확인」(확인). 공식 `card.number` 는 부분 가림(reference) — 그래도 가린다 | 원문 그대로 저장 — 카드 칸이 섞인다. `secret` 을 원문에도 — A-508 이 원문을 보이면 웹훅 위조 재료가 화면에 나간다 |
| **PD-21** | **결제대기 만료**(CQ9 (가)): `PaymentExpiry` 는 `CartSweep` 꼴(데몬 스레드 하나, `scheduleWithFixedDelay` 1분·첫 지연 1분, `DisposableBean`)이다. 한 번에 100건을 고르고 주문마다 따로 트랜잭션이다: 주문 행 `FOR NO KEY UPDATE`(`status = 'payment_pending'` 술어 — 기다린 뒤 새 판으로 다시 본다) → 살아 있는 `pending` 주문결제가 있으면 끝 → `move(payment_pending → payment_failed)` → **상품 id 순 `FOR KEY SHARE`** → 조합 id 순 `FOR NO KEY UPDATE` → 증감 한 문장. 예외는 주문마다 삼키고 WARN(클래스 이름만) 뒤 다음 주문이다 | 원문 `order.go:789-816` `expireOne`(확인 — 잠금 안에서 진행 중 결제 재확인), 원문 86 5.13 △·GAP-09(확인), `CartSweep.java:23-45`(확인). 상품 지우기는 상품 `FOR UPDATE`(`ProductsController.java:396`, 확인) 뒤 CASCADE 로 조합을 지우고, 그 차례는 id 순이 아니다 — 같은 상품의 조합 둘을 만료와 엇갈려 잡으면 교착이다. 3-C 주문 생성의 상품 `KEY SHARE`(`CheckoutController.java:102-104`, 확인 — C-9 ③)와 같은 장치로 지우기와 상품 행에서 줄을 세운다(14절 M-1) | `@Scheduled` — 이 저장소에 없는 관례(CQ9 (ㄴ)). `UPDATE … FROM order_items` 의 조인에 잠금 차례를 맡기기 — 주문 생성의 조합 id 순과 엇갈려 교착할 수 있다 |
| **PD-22** | **한도.** 승인은 주문마다 분당 5회(전용 제한기, 키 `pay\|<order id>`, `ondolithj.rate-limit.payment-order`). 셈 자리는 주인 술어·상태·금액을 지난 뒤, 살아 있는 결제 확인 앞(트랜잭션 1 안)이다 — 주문번호만 아는 남이 주인의 몫을 쓰지 못하고, 조회만 하는 「다시 확인」도 센다(바깥 호출이 하나다). 결제 준비는 읽기 하나라 한도가 없다(주문서 GET 과 같다). 연결 확인은 관리자마다 시간당 5회다(PD-10) | 결제 행은 지워지지 않는다(PD-18). 승인마다 바깥 호출이 하나 있다. 주문 수는 이미 3-C 한도(C-15) | IP 한도 — 프록시 뒤 한 버킷(D86 1.12). 한도 없음 — 주문 하나가 지울 수 없는 실패 행을 끝없이 만든다 |
| **PD-23** | **작업 로그.** A-209 저장은 같은 트랜잭션 `recordInTx(SETTINGS_UPDATE, "<바뀐 키 이름들>")` — 값·길이가 없다(`MailController` 는 커밋 뒤 `record` 다 — CQ13 이 결제 설정을 돈 동작으로 묶었다). 승인(손님)·만료(시스템)는 작업 로그 대상이 아니다. 결제 행과 원문이 기록이다 | CQ13 (가)(개요 413행 — 「결제 설정」), 원문 15 7절 표는 관리자의 전이·환불·대사 반영만이다(확인), 원문 `moveOrder` 도 남기지 않는다(`payment.go:249-270`, 확인) | 시스템 주체 같은 트랜잭션 기록 — `recordSystem`(`OperationLog.java:108-110`, 확인)은 커밋 뒤·실패를 삼키는 꼴이라 같은 트랜잭션 갈래를 새로 만들어야 하고, 그 기록이 실패하면 승인된 결제가 트랜잭션 3(`pending`)으로 밀린다. **R-7** |
| **PD-24** | **화면.** `pay.html`(PD-3), SPA 의 `/checkout/success`(승인 POST·완료 표시)·`/checkout/fail`(문구만) — `ShopRoute` 아래 storefront chunk. 주문서의 접수 패널에 「결제하기」(3-C R-19 를 이 단계가 바꾼다)와 「10분 안에 결제하지 않으면 주문이 취소됩니다」. 관리 화면 「결제 설정」은 `shop` chunk. 6절 | CQ12 (가), 3-C R-19(확인), 예약 슬러그 `checkout`(확인) | 성공 화면을 `pay.html` 에 — 토스 스크립트가 있는 문서에서 승인 POST 를 하게 된다 |
| **PD-25** | **CSRF·보안 표시.** 승인 POST 는 CSRF 를 받는다(`csrf.spa()`). CSRF 제외는 3-E 웹훅 하나뿐이다. 결제 준비·승인은 `@PublicApi`, A-209 셋은 `@AdminPermission(SETTINGS_UPDATE)`. 처리기 안에 사이트 유형 검사가 없다 — `GatingTest` P3A1_3 은 그대로다 | 개요 5.1(P-408 은 SPA 가 POST), 3-C R-16(확인) | 승인을 GET 으로(원문 P5 예외) — 요청서 4.3 |
| **PD-26** | **가짜 PG 격리.** 본 코드는 `ObjectProvider<PaymentGateway.Factory>` 에서 공장을 찾고, 없으면 토스 공장(상수 주소)을 쓴다(`GuardCheck.Allowed` 꼴). 가짜 어댑터와 그 공장은 `src/test` 의 `fixture.payment` 에만 있고, 시험 자원 `AutoConfiguration.imports` 로 들어가며 `@ConditionalOnBean(CommerceModule.class)` 로 shop 컨텍스트에만 생긴다. 시험이 본 소스에서 `PaymentGateway` 구현이 `TossGateway` 하나뿐이고 `Factory` 빈 정의가 없음을 본다(P3D-24) | CQ10 (가) 「가짜는 시험 소스에만 — 운영 jar 에 들어가면 아무 결제나 승인」, `fixture/guard/TestOnlyAllowance.java`(확인) | 시험 프로파일 — 운영 설정 한 줄로 켜진다. 기본 주소를 설정으로 덮기 — PD-5 |

---

## 2. 동작

처리기는 `TransactionTemplate` 을 쓴다(3-A1~3-C 와 같다). 주인 술어의 `:me` 는 로그인 회원 id(없으면 NULL), `:grant` 는 `getSession(false)` 의 `ondolithj.order_grant`(없으면 빈 배열)다. 결제 준비·승인은 세션을 만들지 않는다.

### 2.1 결제 준비 `GET /api/shop/orders/{orderNo}/payment`

1. 어댑터가 없으면 503(PD-9). 경로 값이 주문번호 꼴(`^[0-9]{8}-[34679ACDEFGHJKMNPQRTUVWXY]{10}$`)이 아니면 질의 없이 404 다.
2. 질의 하나: `SELECT o.id, o.status, o.total_amount, o.created_at > clock_timestamp() - interval '10 minutes' AS open, EXISTS (SELECT 1 FROM payments p WHERE p.order_id = o.id AND p.kind = 'order' AND p.status = 'pending') AS busy, (첫 품목 이름), (품목 수) FROM orders o WHERE o.order_no = ? AND (o.user_id = ? OR (o.user_id IS NULL AND o.id = ANY(?::uuid[])))`. 없으면 404(남의 주문·없는 주문 같은 몸).
3. 차례대로: `status ≠ payment_pending` 이면 409 「이미 처리된 주문입니다」, `busy` 면 409 「결제를 확인하고 있습니다」, `!open` 이면 409 「결제 시간이 지났습니다. 장바구니에서 다시 주문해 주세요」. `busy` 를 `open` 앞에 본다 — 결과 불명 결제가 있으면 10분이 지나도 「확인하고 있습니다」다(승인의 차례와 같다 — 14절 I-1). 읽기 하나라 잠금이 없어 `open` 을 같은 문장에서 셈해도 된다.
4. 200. `client_key` 는 설정 값, `success_url` = `<site-url>/checkout/success`, `fail_url` = `<site-url>/checkout/fail` 이다.

### 2.2 승인 `POST /api/shop/payments/confirm` — 본문 `{order_no, payment_key?, amount?}`

0. 어댑터가 없으면 503. `payment_key` 와 `amount` 는 함께 있거나 함께 없다 — 하나만 있으면 422 `errors.*`. 둘 다 없으면 **확인만**(새 선점·`confirm` 을 하지 않는다 — 6.3 「다시 확인」, 14절 I-4). 칸: `payment_key` 1~200자, `[!-~]` 만이고 `/ ? # % \` 가 없음, `amount` 는 PD-14 의 글자 → 아니면 422 `errors.*`. 주문번호 꼴이 아니면 404.
1. **트랜잭션 1**: `SELECT o.id, o.status, o.total_amount FROM orders o WHERE o.order_no = ? AND (<주인 술어>) FOR NO KEY UPDATE`. 없으면 404.
2. 상태: `paid`·`awaiting_deposit` 이면 쓰지 않고 200 그 상태(같은 결과의 두 번째 요청). `payment_failed` 면 409 「결제 시간이 지났습니다…」. 그 밖(`payment_pending` 아님)은 409 「이미 처리된 주문입니다」.
3. 금액(키가 있을 때): `amount ≠ total_amount` 면 422 「결제 정보가 주문과 맞지 않습니다」(차이를 말하지 않는다). WARN 에 주문 id·두 금액. **PG 호출 0회, 결제 행 없음.**
4. 한도(PD-22): 넘으면 되돌리고 429·`Retry-After`.
5. **살아 있는 결제**(창보다 먼저 — PD-13·15): `SELECT id, payment_key FROM payments WHERE order_id = ? AND kind = 'order' AND status = 'pending'`.
   - 있고 본문 키가 같거나 없다 → **커밋** → 저장된 키로 `lookup` 한 번 → 8(조회만). `confirm` 은 부르지 않는다. 창과 무관하다.
   - 있고 본문 키가 다르다 → 409 「다른 결제를 확인하고 있습니다」.
   - 없고 본문 키도 없다 → 409 「확인할 결제가 없습니다. 결제를 다시 진행해 주세요」. **PG 호출 0회.**
6. 창(새 선점에만 — 잠금 뒤 별도 문장): `SELECT created_at > clock_timestamp() - interval '10 minutes' FROM orders WHERE id = ?`. 거짓이면 409(2 의 「결제 시간이 지났습니다…」). **PG 호출 0회, 결제 행 없음.** 잠금 문장 안에서 셈하면 잠금을 기다리기 전 시각일 수 있다(14절 M-2 — 9절 3).
7. 선점: `INSERT INTO payments (order_id, kind, status, pg, payment_key, amount) SELECT o.id, 'order', 'pending', 'toss', ?, o.total_amount FROM orders o WHERE o.id = ? ON CONFLICT (order_id) WHERE kind = 'order' AND status <> 'failed' DO NOTHING RETURNING id`. 23505 `payments_pg_key_key` 면 409(PD-15). 0행이면(주문 행 잠금이 있어 닿지 않는 겹이다) 살아 있는 결제를 다시 읽어 5 의 판정으로 간다.
   **커밋**(잠금을 놓는다). 트랜잭션 밖에서 `confirm(paymentKey, orderNo, total_amount, idempotencyKey = 결제 행 id)`.
8. 판정(2.3 의 분류 뒤). 조회 결과(`Done`)는 `orderNo` 가 우리 주문번호와 같을 때만 쓴다(다르면 「정하지 못함」).
   - `confirm` 이 `Done(p)` → p 로 판정.
   - `confirm` 이 `Declined(code)` → `lookup` 한 번. `Done(p)` 이고 p 가 승인·입금 대기면 p 로 판정한다. 그 밖의 `Done`(실패·대기·취소됨)·`NotFound` 는 **거절 확정**이다. `Unknown`·`BadKey` 는 「정하지 못함」(14절 I-3).
   - `confirm` 이 `BadKey(code)` → **조회 없이** 키 거부(인증 단계 거부는 승인 처리 전이다. 같은 키로 조회해도 인증에서 막힌다).
   - `confirm` 이 `Unknown` → `lookup` 한 번. `Done(p)` 면 p 로, `NotFound`·`Unknown`·`BadKey` 는 「정하지 못함」.
   - 조회만(5) → `lookup` 결과가 `Done(p)` 면 p 로, 그 밖은 「정하지 못함」.

   | 판정 | 결제 | 주문 | 응답 |
   |---|---|---|---|
   | p 가 승인, `orderNo`·금액이 같음 | `approved`, `approved_at = now()`, 원문·`secret` | `move(payment_pending → paid)` | 200 `paid` |
   | p 가 입금 대기 | `pending` 그대로, 원문·`secret` | `move(payment_pending → awaiting_deposit)` | 200 `awaiting_deposit` |
   | p 가 실패(`ABORTED`·`EXPIRED`), 또는 거절 확정 | `failed`, 원문(200 이면 가린 본문, 아니면 `{"code": …}`) | 그대로(10분 안 재결제 가능) | 422 「결제가 승인되지 않았습니다. 다른 카드로 다시 시도해 주세요」 |
   | 키 거부(`BadKey`) | `failed`, `{"code": …}`, ERROR 한 줄 | 그대로 | 503 「지금은 결제를 처리할 수 없습니다. 잠시 뒤 다시 시도해 주세요」(14절 M-5) |
   | p 가 승인인데 `orderNo`·금액이 다름 | `pending`, 원문 | 그대로 | 502, ERROR |
   | 정하지 못함(p 가 대기·취소됨, 조회 `NotFound`·`Unknown`·`BadKey`) | `pending`, 원문(있으면) | 그대로 | 502 「결제 결과를 확인하지 못했습니다. 잠시 뒤 「다시 확인」을 누르세요」 |

9. **트랜잭션 2**(PD-16): `SELECT status FROM orders WHERE id = ? FOR NO KEY UPDATE` → 목표 상태와 같으면 쓰지 않고 그 결과 → `UPDATE payments SET status = ?, raw_response = ?::jsonb, secret = ?, approved_at = …, updated_at = now() WHERE id = ? AND status = 'pending'`(0행이면 실패 갈래) → `move`. 실패 행 내리기·원문만 남기기도 `WHERE id = ? AND status = 'pending'` 한 문장이다. 실패하면 트랜잭션 3·500.

- 응답 본문은 `{order_no, status, total_amount}` 뿐이다. PG 오류 원문·결제 키·카드 값을 싣지 않는다(원문 19 P-408 #5).
- 서블릿은 클라이언트가 끊어도 처리 스레드를 멈추지 않는다 — 원문 `moneyCtx`(요청 취소에서 떼어 냄, `payment.go:45-55`)가 막던 「탭을 닫으면 기록 실패」가 여기에는 없다(추정 — 9절 4 에서 함께 본다).

### 2.3 토스 응답 해석(`TossGateway`)

공통: 200 + 본문 해석 → `Done(PgPayment)`(상태는 PD-7). 3xx·표 밖 코드·시한·연결 실패·1 MiB 초과·200 인데 해석 실패 → `Unknown(reason)`.

**승인(`confirm`) — 공식 승인 오류 표 49개 전부**(2026-12-12 — 부록 A. `Declined` 37·`BadKey` 3·`Unknown` 9). 코드·HTTP·분류만 적는다(메시지는 PG 가 정하는 글자다).

| 분류 | HTTP | 코드 |
|---|---|---|
| `Declined` — 거절이 확실한 코드. 그래도 조회 한 번 뒤에만 `failed`(2.2 8) | 400(25) | `EXCEED_MAX_CARD_INSTALLMENT_PLAN`, `INVALID_REQUEST`, `NOT_ALLOWED_POINT_USE`, `INVALID_REJECT_CARD`, `BELOW_MINIMUM_AMOUNT`, `INVALID_CARD_EXPIRATION`, `INVALID_STOPPED_CARD`, `EXCEED_MAX_DAILY_PAYMENT_COUNT`, `NOT_SUPPORTED_INSTALLMENT_PLAN_CARD_OR_MERCHANT`, `INVALID_CARD_INSTALLMENT_PLAN`, `NOT_SUPPORTED_MONTHLY_INSTALLMENT_PLAN`, `EXCEED_MAX_PAYMENT_AMOUNT`, `NOT_FOUND_TERMINAL_ID`, `INVALID_AUTHORIZE_AUTH`, `INVALID_CARD_LOST_OR_STOLEN`, `RESTRICTED_TRANSFER_ACCOUNT`, `INVALID_CARD_NUMBER`, `INVALID_UNREGISTERED_SUBMALL`, `NOT_REGISTERED_BUSINESS`, `EXCEED_MAX_ONE_DAY_WITHDRAW_AMOUNT`, `EXCEED_MAX_ONE_TIME_WITHDRAW_AMOUNT`, `EXCEED_MAX_AMOUNT`, `INVALID_ACCOUNT_INFO_RE_REGISTER`, `NOT_AVAILABLE_PAYMENT`, `EXCEED_MAX_MONTHLY_PAYMENT_AMOUNT` |
| | 403(10) | `REJECT_ACCOUNT_PAYMENT`, `REJECT_CARD_PAYMENT`, `REJECT_CARD_COMPANY`, `FORBIDDEN_REQUEST`, `REJECT_TOSSPAY_INVALID_ACCOUNT`, `EXCEED_MAX_AUTH_COUNT`, `EXCEED_MAX_ONE_DAY_AMOUNT`, `NOT_AVAILABLE_BANK`, `INVALID_PASSWORD`, `FDS_ERROR` |
| | 404(2) | `NOT_FOUND_PAYMENT`, `NOT_FOUND_PAYMENT_SESSION` |
| `BadKey` — 인증에서 거부(승인 처리 전). 조회 없이 `failed`, 503(2.2 8) | 400·401·403 | `INVALID_API_KEY`, `UNAUTHORIZED_KEY`, `INCORRECT_BASIC_AUTH_FORMAT` |
| `Unknown` — 결과 불명. 조회 한 번 | 400(5) | `ALREADY_PROCESSED_PAYMENT`(이미 처리 — 승인됐을 수 있다), `PROVIDER_ERROR`(「잠시 후 다시 시도」), `ALREADY_PROCESSING_REQUEST`(처리 중), `CARD_PROCESSING_ERROR`(카드사 오류 — 카드사 쪽 결과를 모른다), `UNAPPROVED_ORDER_ID`(「아직 승인되지 않은 주문번호」 — 공식 문서에 뜻이 없다, 미확인) |
| | 500(4) | `FAILED_PAYMENT_INTERNAL_SYSTEM_PROCESSING`, `FAILED_INTERNAL_SYSTEM_PROCESSING`, `FAILED_CARD_COMPANY_RESPONSE`, `UNKNOWN_PAYMENT_ERROR` |
| `Unknown` — 승인 표 밖 | 409·400 | 멱등키 절의 `IDEMPOTENT_REQUEST_PROCESSING`(앞 요청 처리 중)·`INVALID_IDEMPOTENCY_KEY`(우리 키는 36자 UUID 라 오지 않는다), 그 밖의 모든 코드 |

**조회(`lookup`) — 공식 조회 오류 표 7개 전부**: 401 `UNAUTHORIZED_KEY`·403 `INCORRECT_BASIC_AUTH_FORMAT`(그리고 승인 표의 400 `INVALID_API_KEY` — 키 코드는 어느 호출이든 같다) → `BadKey`. 404 `NOT_FOUND_PAYMENT`·`NOT_FOUND` → `NotFound`(인증은 지났다 — 연결 확인 PD-10 이 「accepted」로 읽는다). 400 `NOT_SUPPORTED_MONTHLY_INSTALLMENT_PLAN_BELOW_AMOUNT`·403 `FORBIDDEN_CONSECUTIVE_REQUEST`·500 `FAILED_PAYMENT_INTERNAL_SYSTEM_PROCESSING`·표 밖 코드 → `Unknown`.

- `reason` 은 HTTP 상태와 코드뿐이다(본문 `message` 는 PG 가 정하는 글자라 싣지 않는다 — 원문 `toss.go:286-302`).
- 조회 결과는 `orderNo` 가 우리 주문번호와 같을 때만 쓴다(원문 50 「조회는 결제키만 받으므로 응답의 주문번호를 대조한다」).
- **`INVALID_REQUEST`·`FORBIDDEN_REQUEST`·`NOT_FOUND_PAYMENT` 를 `Declined` 로 두는 근거**(Review Focus 2, 14절 I-2). 이중 청구가 되는 길은 둘이다.
  - 같은 결제 키가 두 번 승인되는 길(새로고침·두 탭·되돌아온 콜백): 실패로 내린 행도 `payments_pg_key_key` 가 키를 쥐고 있다. 그래서 그 키는 다시 선점되지 않고(23505 → 409), 우리가 그 키로 승인 API 를 다시 부르지 않는다. 이 제약이 막는 것은 이 길뿐이다.
  - 첫 키가 실제로는 승인됐는데 `failed` 로 내려 재결제가 열리고, 손님이 새 키로 또 내는 길: 거절도 조회로 `DONE`·입금 대기가 아님을 본 뒤에야 내린다(2.2 8). 남는 것은 조회까지 틀린 경우다 — 3-E 대사가 띄운다(11절).
- 거절 4xx 뒤 조회가 실제로 어떤 `status`(또는 404)를 주는지는 공식 문서에 없다. 문서용 테스트 키로만 볼 수 있다(9절 14 — CQ2 (나), 사용자 몫). 자동 시험은 가짜 어댑터가 조회 결과를 정해 갈래마다 돈다(P3D-10).

### 2.4 결제대기 만료(`PaymentExpiry.sweep`)

```sql
-- 고르기(잠금 없음). 경계는 승인의 창(2.2 6, `>`)과 짝이다
SELECT o.id FROM orders o WHERE o.status = 'payment_pending' AND o.created_at <= clock_timestamp() - interval '10 minutes'
  AND NOT EXISTS (SELECT 1 FROM payments p WHERE p.order_id = o.id AND p.kind = 'order' AND p.status = 'pending')
ORDER BY o.created_at LIMIT 100;
-- 주문마다 트랜잭션: 0행·참·거짓이면 그 자리에서 끝(되돌림)
SELECT id FROM orders WHERE id = ? AND status = 'payment_pending' FOR NO KEY UPDATE;
SELECT EXISTS (SELECT 1 FROM payments WHERE order_id = ? AND kind = 'order' AND status = 'pending');
-- OrderStatus.move(jdbc, id, PAYMENT_PENDING, PAYMENT_FAILED)
-- 상품을 먼저 — 상품 지우기(상품 FOR UPDATE → CASCADE 조합)와 상품 행에서 줄을 선다(PD-21, 14절 M-1)
SELECT p.id FROM products p WHERE p.id IN (SELECT product_id FROM order_items WHERE order_id = ?) ORDER BY p.id FOR KEY SHARE;
SELECT v.id FROM product_variants v WHERE v.id IN (SELECT variant_id FROM order_items WHERE order_id = ?) ORDER BY v.id FOR NO KEY UPDATE;
UPDATE product_variants v SET stock = v.stock + i.q
  FROM (SELECT variant_id, sum(quantity)::int AS q FROM order_items WHERE order_id = ? GROUP BY variant_id) i WHERE v.id = i.variant_id;
```

- **경쟁(개요 ⑦)**: 승인의 트랜잭션 1 과 만료는 같은 주문 행을 잡는다. 승인이 먼저면 만료는 기다린 뒤 `pending` 결제를 보고 끝난다. 만료가 먼저면 승인은 기다린 뒤 `payment_failed` 를 보고 409 이고 PG 를 부르지 않는다. 재고는 `move` 가 참인 트랜잭션에서만 돌아온다 — 두 번 풀리지 않는다. `paid`·`awaiting_deposit` 은 고르는 술어 밖이다.
- **확정 실패(PD-6)는 재고를 풀지 않는다.** 주문은 창 안에서 다시 결제할 수 있다. 푸는 것은 만료뿐이다(원문 19 P-409 「예약 유지」).
- **R-3 처분**: 결제 없는 주문은 10분 남짓 뒤 종료 상태가 된다. 그래서 「주문이 하나라도 있으면 영구 409」는 결제되지 않은 주문에서 풀린다. 결과 불명(`pending`) 주문과 `awaiting_deposit` 주문은 3-E 까지, `paid` 주문은 3-F(배송·구매확정)·3-G(취소)까지 미완결이다(R-14).
- `ponytail:` 한 건이 늘 실패해도 다음 건으로 간다. 그러나 늘 실패하는 100건이 앞줄을 채우면 뒤가 밀린다(원문 50 의 교훈) — 그때 확인 시각 칸을 더한다.

### 2.5 잠금 순서

| 경로 | 잡는 차례 |
|---|---|
| 결제 준비 | 없음(읽기) |
| 승인 트랜잭션 1 | `orders`(한 행, NO KEY UPDATE) → `payments` 새 행(FK 는 같은 트랜잭션의 주문 행 — KEY SHARE 와 맞는다) |
| 승인 트랜잭션 2·3 | `orders`(한 행) → `payments`(한 행) |
| 만료 | `orders`(한 행) → `products`(id 순, KEY SHARE) → `product_variants`(id 순) |
| 주문 생성(3-C) | `carts` → `settings` → `products` → `product_variants` → 새 `orders` 행 |
| 상품 지우기(3-A2·3-C) | `products`(FOR UPDATE) → CASCADE `product_variants`(차례 보장 없음) |

- 주문 생성은 있는 주문 행을 잡지 않는다 — 만료와는 상품(KEY SHARE 끼리 호환)·조합 id 순에서만 만나고 양쪽이 같은 차례다.
- 상품 지우기의 CASCADE 는 조합을 id 순으로 잠그지 않는다. 그래서 만료가 상품을 먼저 KEY SHARE 로 잡는다 — 지우기의 `FOR UPDATE` 와 상품 행에서 줄을 서므로 조합에서 엇갈리지 않는다(14절 M-1). 지우기가 먼저면 만료가 기다리고, 주문된 상품의 지우기는 23001 → 409 로 되돌려진다(3-C C-4). 만료가 먼저면 지우기가 기다린다.
- 시험 연결에만 `lock_timeout` 을 건다. 교착은 한쪽 500 이고 재시도는 없다(Phase 2 와 같은 한계).

### 2.6 A-209

- `GET`: 질의 하나(`payment.*` 세 키). `{provider, client_key, secret_key_set, mode("test"\|"live"\|null — 클라이언트 키 접두사), state, can_manage(= 최고 관리자)}`.
- `POST`(PD-8): 칸 오류는 한 번에 모은다. 저장은 한 트랜잭션이다 — 세 키 UPSERT(값이 바뀐 행만 `RETURNING`, 봉인 값은 늘 바뀐 것으로 센다 — `MailController.java:252`) → 바뀐 것이 있으면 `recordInTx`. 기록이 실패하면 저장도 되돌린다. 열 수 없는 시크릿이 있는데 시크릿 칸이 비었으면 422 「저장된 시크릿 키를 열 수 없습니다. 다시 입력하세요」.
- `POST …/verify`(PD-10): 저장된 설정으로만 한다(폼 값으로 하지 않는다). 관리자마다 시간당 5회 — 셈은 권한·설정 판정(409) 뒤, 바깥 호출 앞이다.

### 2.7 주문 생성의 바뀌는 곳(3-C `CheckoutController`)

- 주문서 `GET`: 주인이 없으면 지금처럼 질의 없이 빈 응답. 주인이 있으면 맨 앞에서 PD-9 판정 → 503.
- 주문 생성: 주인 판정 뒤·`Unverified` 앞에서 PD-9 판정 → 503. 트랜잭션 안 상한 검사 옆에서 `total == 0` 이면 422 「결제 금액이 0원인 주문은 받을 수 없습니다」(R-4).
- 커밋 뒤 비회원이면 `changeSessionId()` 대신 PD-12 의 세션 옮기기와 grant 를 둔다. 회원은 그대로다(바꾸지 않는다).

---

## 3. API

| 메서드·경로 | 권한 | 요청 | 응답 | 오류 |
|---|---|---|---|---|
| `GET /api/shop/orders/{orderNo}/payment` | `@PublicApi` | — | 200 `{order_no, order_name, amount, client_key, success_url, fail_url}` | 404·409·503 |
| `POST /api/shop/payments/confirm` | `@PublicApi` | `{order_no, payment_key?, amount?(글자)}` — 키·금액은 함께 있거나 함께 없다(없으면 확인만) | 200 `{order_no, status("paid"\|"awaiting_deposit"), total_amount}` | 400·403(CSRF)·404·409·422·429·500·502·503 |
| `GET /api/admin/shop/payment` | `settings.update` | — | 200 `{provider, client_key, secret_key_set, mode, state, can_manage}` | 401·403·429 |
| `POST /api/admin/shop/payment` | `settings.update` + 최고 관리자 + 재인증 | `{provider, client_key, secret_key}` | 204 | 400·401·403·422·429 |
| `POST /api/admin/shop/payment/verify` | `settings.update` | — | 200 `{result("accepted"\|"rejected"\|"unreachable")}` | 401·403·409·429 |
| `GET /api/shop/checkout`·`POST /api/shop/orders`(기존) | 그대로 | 그대로 | 그대로 | **+503**, 주문 생성 **+422**(0원) |

- 요청 레코드는 받을 칸만 갖는다. A-209 입력·`PgPayment` 의 `toString` 은 시크릿·원문을 싣지 않는다. OpenAPI 에 `example` 을 달지 않는다(키 모양 값이 문서에 실리지 않게).

---

## 4. 데이터 — `V24__payments.sql`

```sql
-- Phase 3-D: 결제(원문 30 payments). 금액은 integer 정수 원(CQ6). 카드번호·유효기간·CVC 칸이 없다(DEC-3.7).
-- 칸은 3-D 가 쓰는 것만 — refunded_amount(3-G)·return_id(3-H)는 그 단계가 더한다(PD-17)
CREATE TABLE payments (
    id           uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id     uuid        NOT NULL CONSTRAINT payments_order_fkey REFERENCES orders(id) ON DELETE RESTRICT,
    -- 교환차액(3-H)의 짝 CHECK·부분 유니크는 그 단계가 더한다. 값은 지금 둘 다 둔다(3-C C-6 과 같은 이유)
    kind         text        NOT NULL DEFAULT 'order' CONSTRAINT payments_kind_check CHECK (kind IN ('order', 'exchange_diff')),
    -- pending = 선점·결과 불명·입금 대기. 끝난 결제(approved·failed)는 고치지 않는다(아래 트리거)
    status       text        NOT NULL DEFAULT 'pending' CONSTRAINT payments_status_check CHECK (status IN ('pending', 'approved', 'failed')),
    pg           text        NOT NULL CONSTRAINT payments_pg_check CHECK (pg ~ '^[a-z][a-z0-9_]{0,31}$'),
    -- PG 가 정한 값(토스 200자 이하). 비밀은 아니지만 로그에는 앞 네 글자만 쓴다
    payment_key  text        NOT NULL CONSTRAINT payments_payment_key_check CHECK (length(payment_key) BETWEEN 1 AND 200),
    -- 선점하는 INSERT 가 orders.total_amount 를 옮긴다(앱 값이 아니다). 0원 결제는 뜻이 없다(R-4)
    amount       integer     NOT NULL CONSTRAINT payments_amount_check CHECK (amount BETWEEN 1 AND 2000000000),
    -- 웹훅 대조용(원문 30). 공식은 50자 이하 — 길다고 기록이 실패하지 않게 넉넉히 둔다
    secret       text        CONSTRAINT payments_secret_check CHECK (length(secret) <= 200),
    -- PG 응답 원문. 카드 칸·secret 을 가린 뒤 넣는다(PD-20)
    raw_response jsonb,
    approved_at  timestamptz,
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT payments_approved_at_check CHECK ((status = 'approved') = (approved_at IS NOT NULL))
);
-- 주문당 살아 있는 주문결제 하나(FR-608). 실패를 빼야 재결제가 열린다(원문 30). 선점의 ON CONFLICT 가 이 술어를 그대로 쓴다
CREATE UNIQUE INDEX payments_order_live_key ON payments (order_id) WHERE kind = 'order' AND status <> 'failed';
-- 같은 승인이 두 행이 되지 않는다. 실패 행도 센다 — 실패한 키로 다시 승인하지 않는다(원문 86 5.14)
CREATE UNIQUE INDEX payments_pg_key_key ON payments (pg, payment_key);
CREATE INDEX payments_order_idx ON payments (order_id);
-- 결제 준비의 상품 이름·만료의 재고 복원이 읽는다(3-C 독립 최종 검토 M-4)
CREATE INDEX order_items_order_idx ON order_items (order_id);
-- 결제대기 만료가 고른다(3-C C-17)
CREATE INDEX orders_status_created_idx ON orders (status, created_at);
-- 3-F 내 주문이 읽는다 — 3-C 독립 최종 검토 M-4 가 3-D 로 넘겼다(R-17)
CREATE INDEX orders_user_idx ON orders (user_id);

-- 돈 기록은 지우지 않는다(원문 30 00023). 함수는 V23 의 것이다. TRUNCATE 는 막지 않는다(3-C C-5 — 시험 정리)
CREATE TRIGGER payments_no_delete BEFORE DELETE ON payments FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER payments_no_update_cols
    BEFORE UPDATE OF id, order_id, kind, pg, payment_key, amount, created_at ON payments
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
-- 끝난 결제는 그대로다 — approved → failed 는 부분 유니크를 다시 열어 두 번째 결제를 받는다(이중 청구)
CREATE TRIGGER payments_final
    BEFORE UPDATE OF status, raw_response, secret, approved_at ON payments
    FOR EACH ROW WHEN (OLD.status <> 'pending') EXECUTE FUNCTION commerce_refuse_change();
```

- 설정 행·권한 행이 없다(설정은 A-209 가 쓰고, `settings.update` 는 있다).
- **DB 가 막는 것**: 주문당 살아 있는 주문결제 하나, 같은 결제 키 두 행, 금액 범위, 승인 시각 짝, 결제 행 지우기, 정해진 칸 고치기, 끝난 결제 고치기, 주문 지우기(V23 트리거 + RESTRICT).
- **앱 불변식으로 남는 것**(시험 대상): 결제 금액 = 주문 합계(같은 INSERT 가 옮긴다), PG 확정 금액 대조, 상태 접기, 원문 가림, 주문 상태 전이 표.

---

## 5. 어댑터

```java
// commerce.payment.PaymentGateway — 토스 고유 이름이 없다. 메서드 넷(PD-4). 3-D 가 부르는 것은 confirm·lookup
public interface PaymentGateway {
    Outcome confirm(String paymentKey, String orderNo, long amount, String idempotencyKey);
    /** amount 가 null 이면 전액. 첫 호출은 3-G 다. */
    Outcome cancel(String paymentKey, String reason, Long amount, String idempotencyKey);
    Outcome lookup(String paymentKey);
    /** 이름만 둔다(14절 M-6). 3-D 의 토스 구현은 UnsupportedOperationException, 부르는 곳이 없다.
     *  보안 키 파라미터·헤더 대소문자·Optional 빈 값의 뜻·WebhookEvent 의 칸은 3-E 가 정한다(시그니처가 바뀔 수 있다). */
    Optional<WebhookEvent> verifyWebhook(Map<String, String> headers, byte[] body);

    interface Factory { PaymentGateway create(String secretKey); }      // 본 코드에는 빈이 없다(PD-26)

    enum PgState { APPROVED, WAITING, FAILED, CANCELLED, PENDING }
    /** toString 은 secret·raw 를 싣지 않는다. raw 는 가리기 전 원문이다 — 저장하는 쪽이 가린다(PD-20). */
    record PgPayment(String paymentKey, String orderNo, PgState state, long totalAmount, String secret, String raw) { … }
    sealed interface Outcome {
        record Done(PgPayment payment) implements Outcome {}
        record Declined(String code) implements Outcome {}   // 승인 안 됨이 확정
        record BadKey(String code) implements Outcome {}     // 키를 거부
        record NotFound() implements Outcome {}              // 조회: 그런 결제가 없다(인증은 지났다)
        record Unknown(String reason) implements Outcome {}  // 결과 불명 — reason 은 HTTP 상태·코드뿐
    }
    /** 자리만 둔다 — 칸은 3-E 가 정한다(M-6). toString 은 secret 을 싣지 않는다. */
    record WebhookEvent(String eventKey, String type, String orderNo, String paymentKey, String secret) { … }
}
```

- 가짜 어댑터(`fixture.payment`)는 넷을 모두 구현하고 메서드마다 호출 횟수·받은 인자를 센다(CQ10 (가)). `confirm`·`lookup` 의 결과는 시험이 미리 정하고, `confirm` 안에서 래치로 기다리게 할 수 있다(P3D-11 ③). `verifyWebhook` 은 세기만 하고 빈 값이다.
- `TossGateway(HttpClient http, URI base, Duration timeout, String secret)` 는 패키지 안에서만 만든다. 기본 공장은 `TossGateway.HTTP`·`BASE`·30초다. 선 시험(8.1 P3D-2)은 같은 패키지에서 루프백 주소·짧은 시한으로 바로 만든다.
- 로그: 결과 불명·키 거부는 WARN·ERROR 한 줄에 동작·HTTP 상태·코드·결제 키 앞 네 글자다. 시크릿·`Authorization`·본문·예외 메시지·URI 가 없다.

---

## 6. 화면

### 6.1 결제 문서 `pay.html`

- Vite 입구 둘(`build.rollupOptions.input`: `index.html`·`pay.html`). `pay.html` 은 정적 마크업이다: `h1` 「결제」, 상품 이름·결제 금액 자리, 「결제하기」 단추(처음에는 꺼짐), 알림 자리(`role="alert"`), 「장바구니로」 링크(정적 `href`). 토스 `<script>` 태그가 없다. 모듈 `src/pay/main.ts` 가 `?order=` 를 읽어 꼴을 보고, 결제 준비 GET → `textContent` 로 채운다. **200 일 때만** 상수 `TOSS_SDK = "https://js.tosspayments.com/v2/standard"` 로 `<script>` 하나를 만들어 `head` 에 붙이고(`createElement(` — 6.5 예외 한 줄), 그 `onload` 뒤에 단추를 켠다. `onerror` 면 「결제창을 열지 못했습니다」이고 단추는 꺼진 채다. 404·409·503 이면 스크립트를 만들지 않는다(14절 I-6). 단추 → `TossPayments(client_key).payment({customerKey: TossPayments.ANONYMOUS}).requestPayment({method: "CARD", amount: {currency: "KRW", value: amount}, orderId: order_no, orderName: order_name, successUrl: success_url, failUrl: fail_url, windowTarget: "self"})`. 금액·주소는 모두 서버 응답 값이다(주소창 값을 쓰지 않는다). `ANONYMOUS` 가 `payment()` 에서 되는지는 9절 10 이다.
- 404 「찾을 수 없습니다」, 409·503 은 서버 `detail`, SDK 가 던진 오류는 「결제창을 열지 못했습니다」(코드만 알림에, 메시지는 쓰지 않는다).
- 토스 출처를 허용하는 CSP 는 이 문서만 갖는다. SPA·관리 화면은 토스 스크립트를 싣지 않는다. 프런트 빌드는 하나라 cms 배포에도 `pay.html` 이 있다. 거기서는 준비 GET(`/api/shop/…`)이 404 라 스크립트가 실리지 않는다(P3D-22 cms 돌기). 판 없는 주소라 SRI 를 걸 수 없다 — 이 문서의 무결성은 토스 CDN 에 기댄다(7절 위협).

### 6.2 CSP

- SPA(`index.html`)의 CSP 는 **글자 그대로** 둔다(`vite.config.ts:10-11`). `csp` 플러그인의 `transformIndexHtml` 이 `pay.html` 에만 결제 CSP 를 넣는다.
- 결제 CSP 출발점(추정 — 9절 9 가 정한다): SPA CSP 에서 `script-src 'self' https://js.tosspayments.com`, `connect-src 'self' https://*.tosspayments.com`, `form-action 'self' https://*.tosspayments.com` 셋만 넓힌다. `frame-src 'none'` 은 그대로다(`windowTarget: "self"`). **공식 문서에는 CSP 출처 목록이 없다**(network-requirements 는 서버 간 `api.tosspayments.com` 만 말한다 — 확인).
- Phase 4: CloudFront 응답 헤더(`frame-ancestors`)는 `/pay.html` 을 같은 규칙으로 덮는다(`vite.config.ts:9` 의 메모).

### 6.3 SPA 화면(storefront chunk)

- **주문서 접수 패널**: 「결제하기」 단추 → `location.assign('/pay.html?order=' + encodeURIComponent(order_no))`(JSX `href={` 싱크를 쓰지 않는다). 「10분 안에 결제하지 않으면 주문이 취소되고 상품은 다시 판매됩니다」. 주문서 GET 503 이면 「지금은 주문을 받지 않습니다」만 보이고 폼이 없다.
- **`/checkout/success`(`PaymentResult.tsx`)**: 마운트 때 `paymentKey`·`orderId`·`amount` 를 읽고 **곧바로 `history.replaceState` 로 주소를 `/checkout/success?order=<orderId>` 로 바꾼다** — 결제 키·금액은 주소창에서 지우고(요청서 4.3), 주문번호는 꼴(2.1 1)이 맞을 때만 남긴다. ref 로 한 번만 POST 한다(본문 키 셋). 주소에 `order` 만 있으면(새로고침·응답 유실 뒤 다시 연 경우) **키 없는 확인** `{order_no}` 를 한 번 POST 한다 — 서버가 저장된 키로 조회한다(2.2 5, 14절 I-4). 200 `paid` → 「결제를 마쳤습니다」·주문번호·결제 금액(`won()`), `awaiting_deposit` → 「입금을 기다리고 있습니다」, 502 → 문구와 「다시 확인」(메모리에 키가 있으면 같은 셋, 없으면 키 없는 확인 — PD-15), 그 밖(409 「확인할 결제가 없습니다…」 등)은 서버 `detail` 과 「장바구니로」. 둘 다 없으면 「결제 정보를 찾을 수 없습니다」. 결제 키는 화면에 그리지 않는다.
- **`/checkout/fail`**: `code` 만 우리 문구로 바꾼다 — `PAY_PROCESS_CANCELED` 「결제를 취소했습니다」, `PAY_PROCESS_ABORTED`·`REJECT_CARD_COMPANY` 「결제가 승인되지 않았습니다. 다른 카드로 다시 시도해 주세요」, 그 밖 「결제를 마치지 못했습니다」. **`message` 는 읽지 않는다**(원문 19 P-409). 「다시 결제하기」는 `orderId` 가 주문번호 꼴일 때만 보인다. 쓰는 것이 없다.

### 6.4 관리 화면 「결제 설정」(`PaymentPage.tsx`, `shop` chunk)

- `ADMIN_SCREENS` 한 행(`shop/payment`, `perm: "settings.update"`, `menu: true`, `shop: true`). 칸: 결제사(사용 안 함·토스페이먼츠), 클라이언트 키, 시크릿 키(`type="password"`, `autocomplete="new-password"`, 늘 빈 칸 — 저장돼 있으면 「저장됨 — 바꿀 때만 입력」), 상태 표지(사용 안 함·키 없음·열 수 없음·사용 중)와 「테스트 키」 표지. `can_manage` 가 거짓이면 칸·저장이 꺼지고 「최고 관리자만 저장할 수 있습니다」. 저장은 기존 재인증 흐름(`useSave` 403 재인증)을 탄다. 저장 뒤 시크릿 칸을 비운다. 「연결 확인」은 결과 세 문구 가운데 하나를 `role="status"` 로 보인다.
- 작업 로그 이름표는 기존 `settings.update` 그대로다.

### 6.5 접근성·좁은 화면·묶음

- 화면마다 `h1` 하나, 첫 초점은 `h1`, 결과는 `role="status"`, 오류는 `role="alert"`. 320px 에서 가로 스크롤이 없다(`pay.html` 포함).
- 싱크: `dangerouslySetInnerHTML`·`localStorage`·`sessionStorage`·`href={` 0. `createElement(` 는 `pay/main.ts` 한 번뿐이고, `tests/html-sinks.test.sh` 예외 표에 한 줄을 더한다 — `"pay/main.ts|createElement(|1|결제 준비 GET 200 뒤 상수 주소 https://js.tosspayments.com/v2/standard 스크립트 하나만(3-D PD-3)"`(14절 I-6). 예외 표의 다른 행은 그대로다.
- 예산(추정): `pay` 입구 JS ≤ 10 kB, `storefront` +4 kB 이하, `shop` +5 kB 이하, `index`·`AdminGate` +0.5 kB 이하. 넘으면 단언을 줄이지 않고 멈춰 보고한다.

---

## 7. 보안 점검 — 원문 86 에서 이 단계에 닿는 행

| D86 | 이 단계 |
|---|---|
| 2.5 대량 할당 | 승인 본문 셋, 준비는 경로 값 하나. 금액·상태·주소·키 칸을 받지 않는다(P3D-8·21) |
| 2.6 소유권 SQL 술어 | 준비·승인은 주인 술어 한 문장 — 남의 주문·없는 주문 같은 404(P3D-14, V10) |
| 4.8 본문 상한 | 토스 응답 1 MiB(P3D-2). 요청은 전역 1 MiB 그대로 |
| 5.2 금액 대조 | 승인 전 콜백 금액 ≠ 주문 합계면 호출 0회, 승인 뒤 PG 확정 금액 대조(P3D-8·10, V1) |
| 5.3 상태로 판정 | `DONE` 만 `paid`, 입금 대기 → `awaiting_deposit`(P3D-10, V4) |
| 5.4 이중 승인 DB | 부분 유니크 + 선점 커밋 + 끝난 결제 트리거(P3D-1·11, V2a·V2b·V13) |
| 5.5 전이 | `move` 비교-교환(승인 트랜잭션 2·만료) |
| 5.10 시크릿·카드 | 봉인, 응답·로그·작업 로그·OpenAPI·`toString` 에 없음, 원문 가림(P3D-2·3·4·19, V6·V15) |
| 5.13 만료 경쟁 | 원시 연결 경쟁 두 방향 + 상품 지우기(P3D-17, V7·V8·V22) — 원문 GAP-09 가 실행하지 못한 것 |
| 5.14 결제 키 유일 | 실패 행도 센다(P3D-11) |
| 8.4 바깥 시한 | 토스 30초, 연결 10초(P3D-2) |
| SC-6 1~7 | 1 금액 서버(PD-11·14), 2 대조, 3 DB 멱등, 4 창이 지나면 호출 없음(P3D-9), 6 카드 칸 없음, 7 원문 보관 |

닿지 않는 행: 5.6·5.12·5.16·5.18(환불 — 3-G), 5.8·5.15·5.19·5.20(웹훅·입금 — 3-E), 5.9·5.17(반품 — 3-H).

**위협**

| 위협 | 처분 |
|---|---|
| 금액 위변조(콜백·결제창 인자) | 결제창 금액은 서버 응답, 승인 금액은 DB, 콜백은 대조만(P3D-8) |
| 이중 승인(새로고침·두 탭·동시 콜백) | 부분 유니크 선점 → 진 쪽은 PG 에 닿지 않음, 토스 멱등키는 결제 행 id(P3D-11) |
| 결과 불명을 실패로 적어 재결제 → 이중 청구 | fail-safe 해석(PD-6), 거절도 조회로 확인한 뒤 `failed`(I-3), 끝난 결제 트리거(P3D-10·12, V14·V21·V13). 남는 것(조회까지 틀림)은 3-E 대사 |
| 결과 불명 뒤 창이 지나 「다시 주문」 → 이중 구매 | 살아 있는 결제를 창보다 먼저 본다, 키 없는 확인(P3D-12, V23) |
| 승인 성공 + 기록 실패 | 원문을 `pending` 행에 남김, 500 문구, 3-E 가 띄움(P3D-13) |
| 남의 주문 결제·승인(IDOR) | 주인 술어, grant 는 그 세션의 주문만(P3D-14) |
| 세션 고정으로 남의 grant 따라가기 | 비회원 주문 뒤 새 세션(PD-12) |
| 시크릿 누설 | PD-5·PD-8·PD-20, P3D-19 |
| 위조 결제 키로 주인 주문 묶기 | 확정 실패는 `failed`(재결제 열림), 주문별 한도(P3D-18) |
| 토스 스크립트 침해 | 결제 문서에서 준비 GET 200 뒤에만 싣는다(cms 배포·남의 주문에서는 싣지 않는다). 그 문서는 우리 출처라 침해되면 그 사용자 권한으로 API 를 부를 수 있다 — SRI 불가, 받아들이는 위험(관리자는 결제 문서를 열 일이 없다) |
| 가상계좌로 재고 묶기(클라이언트 키는 공개 — `validHours` 최대 2160시간) | 3-D 만으로는 `awaiting_deposit` 이 재고를 잡은 채 남는다 — 운영 금지(R-9). 3-E 입금 기한은 PG 의 기한이 아니라 코어 상한(11절, 14절 I-8) |
| 연결 확인 연타(바깥 호출) | 관리자마다 시간당 5회(PD-10, P3D-5) |
| 가짜 PG 가 운영에 | 시험 소스에만, 본 소스 스캔(P3D-24) |

---

## 8. 시험 계획

### 8.1 완료 기준

개요 3-D 완료 기준은 ①=P3D-8, ②=P3D-1·11, ③=P3D-9, ④=P3D-10, ⑤=P3D-2, ⑥=P3D-2·4·19, ⑦=P3D-17, ⑧=P3D-6 이다. 두 층(CQ10 (가)): 앱 시험은 가짜 어댑터(호출 횟수·받은 인자를 센다)를, `TossGatewayTest` 는 JDK `HttpServer` 를 `127.0.0.1:0` 에 띄운 선 시험을 쓴다. 경쟁 시험은 원시 연결이 잠금을 쥐고 `awaitLockWaiters(n)` 로 기다림을 확인한다. 10분 지난 주문은 `created_at` 을 과거로 넣은 SQL 행이다(`orders.created_at` 은 고칠 수 없다 — V23).

**데이터·어댑터**

- **P3D-1** (`MigrationTest` 「V24_…」, ②) 판 목록 끝 `24`. 23514: `kind`·`status`·`pg` 꼴, 금액 0·20억+1, 결제 키 0자·201자, `secret` 201자, `approved` 인데 `approved_at` NULL. 23505: 같은 주문에 살아 있는 주문결제 둘(`pending`+`pending`, `pending`+`approved`) — `failed` 둘과 `failed`+`pending` 은 지난다, 같은 `(pg, payment_key)` 둘. 결제 있는 주문 DELETE 는 V23 트리거가 먼저 막는다(P0001 — RESTRICT 23001 이 아니다). 트리거: 결제 DELETE, 정해진 칸 일곱을 하나씩 같은 값으로 SET, `approved → failed`·`failed → pending`·끝난 결제의 `raw_response` 고치기 — 모두 P0001. 지나는 것: `pending → approved`(+`approved_at`), `pending → failed`, `pending` 의 원문·`secret`, 끝난 결제의 `updated_at`. 칼럼 집합이 4절 그대로(카드 칸 없음). 색인 넷 있음.
  - 결과(3-D): `MigrationTest` 「V24_결제_표의_제약과_트리거와_색인이_스펙_그대로다」(판 목록 끝 `24`, 칸 집합·CHECK·부분 유니크·트리거·색인 넷), 판 목록은 `SystemApiTest` 도 `24`. 변이 V13 Red
- **P3D-2** (`TossGatewayTest`, ⑤⑥, 앱 없이) 루프백 서버가 받은 것: `Authorization` = `"Basic " + base64("test_sk_FAKE0000:")`(콜론 포함, `77u/` 로 시작하지 않음), 승인의 `Content-Type: application/json`·`Idempotency-Key` = 넘긴 값·본문 키 `paymentKey`·`orderId`·`amount`(숫자), 조회는 `GET /v1/payments/<경로 인코딩된 키>`·멱등키 없음, 취소는 `POST /v1/payments/<키>/cancel`·멱등키·본문 `cancelReason`(+`cancelAmount` — `null` 이면 칸이 없다). `verifyWebhook` 은 `UnsupportedOperationException`(M-6). 2.3 의 승인 오류 49개를 코드마다 하나씩(매개변수 시험 — 표의 분류 그대로), 조회 오류 7개, 409 `IDEMPOTENT_REQUEST_PROCESSING`·표 밖 코드·5xx·3xx → `Unknown`. PD-7 의 여덟 상태 + 모르는 값. 시한: 머리를 늦게 주는 서버 → `Unknown`(시한 1초 주입), 본문을 천천히 흘리는 서버(9절 4). 1 MiB + 1 바이트 → `Unknown`, 정확히 1 MiB 는 해석. `toString`·모든 `Outcome` 의 글자·잡은 출력에 시크릿과 결제 키 전체가 없다.
  - 결과(3-D): `TossGatewayTest` 「P3D_2_상태_여덟과_모르는_값의_접기」·「P3D_2_조회는_경로_인코딩된_키로_GET_하고_멱등키가_없다」·「P3D_2_표_밖_코드와_409_멱등_처리중과_3xx_5xx_는_Unknown」·「P3D_2_머리를_늦게_주면_Unknown」·「P3D_2_본문을_천천히_흘리면_Unknown」·「P3D_2_승인_오류_49개는_스펙_2_3_표의_분류다」·「P3D_2_조회_오류_7개와_표_밖은_스펙_2_3_대로」·「P3D_2_승인은_Basic_콜론_멱등키_JSON_본문을_보낸다」·「P3D_2_취소는_cancelReason_과_멱등키이고_금액_null_이면_칸이_없다」·「P3D_2_1MiB_더하기_1바이트는_Unknown_이고_정확히_1MiB_는_해석」·「P3D_2_200_본문은_Done_이고_raw_는_원문_그대로」·「P3D_2_200_인데_JSON_이_아니면_Unknown」·「P3D_2_toString_과_Outcome_글자와_잡은_출력에_시크릿과_결제_키_전체가_없다」·「P3D_2_verifyWebhook_은_UnsupportedOperationException」(49개는 스펙 2.3 표 글자에서 기계로 뽑은 매개변수 행 — 거절 37·키 거부 3·불명 9). 본문 시한·상한은 `BodyHandlers.limiting(ofByteArray, 1 MiB)` + `sendAsync(…).get(30초)`(9절 4 의 대안 갈래 — Ruling). 변이 V4·V5·V6 Red
- **P3D-3** (`PaymentMaskTest`) 키 이름 아홉(대소문자 섞어)·깊은 중첩·배열 안의 값이 `[가림]`. 다른 칸의 문자열 안 숫자 13자리·19자리 연속은 `[가림]`, 12자리·20자리 연속은 그대로. 파싱 실패는 대체 글자, `secret` 은 가린다. **그대로 남는 것**: `orderId` 의 주문번호(숫자가 많이 섞인 가짜 값 — 예 `20261212-3467934679`), `paymentKey`·`lastTransactionKey` 의 16진 키(숫자 13자리 이상이 이어진 가짜 값 포함), `status`(14절 M-4).
  - 결과(3-D): `PaymentMaskTest` 「P3D_3_파싱_실패는_대체_글자」·「P3D_3_주문번호와_키_칸은_숫자가_많아도_그대로」·「P3D_3_카드_키_아홉은_대소문자와_중첩과_배열_안에서도_가린다」·「P3D_3_다른_칸의_숫자_13자리와_19자리_연속은_가리고_12자리와_20자리는_그대로」. 가림 정규식은 문자열 값에만 건다(숫자 노드의 13~19자리는 키 이름으로만 — Ruling). 변이 V15 Red

**A-209**

- **P3D-4** (`PaymentSettingsApiTest`) GET 기본 `disabled`. 최고 관리자 + 재인증 저장 → 204, `payment.secret_key` 행이 `v1:` 봉인이고 `Seal.open` 으로 같은 값. 다시 GET 에 시크릿이 없고 `secret_key_set` 참·`mode` `test`. 시크릿 빈 칸 저장은 봉인 값이 그대로. 운영자(`settings.update` 만)는 403 이고 `settings.denied` 한 행, 재인증 없으면 403 재인증 형식, CSRF 없으면 403. 422: 위젯 키 둘, 접두사 없음, 공백·제어 문자, 201자, 테스트·라이브 섞음(저장된 시크릿과도), 결제사 `paypal`, 열 수 없는 시크릿 + 빈 칸. 같은 트랜잭션 기록: 요약은 바뀐 키 이름뿐이고, 시험 트리거로 기록이 실패하면 저장도 되돌린다. 사용 안 함으로 바꿔도 키 행이 남는다. `ReauthTargetsTest` TARGETS·NOT_TARGETS 행.
  - 결과(3-D): `PaymentSettingsApiTest` 「P3D_4_시크릿_빈_칸은_봉인_값을_그대로_둔다」·「P3D_4_사용_안_함으로_바꿔도_키_행이_남는다」·「P3D_4_기록은_같은_트랜잭션이고_요약은_바뀐_키_이름뿐이며_기록이_실패하면_저장도_되돌린다」·「P3D_4_저장된_시크릿을_열_수_없어도_사용_안_함_저장은_204_이고_사용은_여전히_422」·「P3D_4_클라이언트_키_빈_칸은_행을_지우고_missing」·「P3D_4_최고_관리자가_재인증_뒤_저장하면_204_이고_시크릿은_봉인되며_다시_보이지_않는다」·「P3D_4_재인증이_없으면_403_재인증_형식」·「P3D_4_운영자는_403_이고_settings_denied_한_행」·「P3D_4_기본은_disabled_이고_시크릿이_없다」·「P3D_4_422_칸들」·「P3D_4_CSRF_없으면_403」, `ReauthTargetsTest` TARGETS·NOT_TARGETS 행. 「사용 안 함」 저장은 저장된 시크릿을 열 수 없어도 204(스펙 2.6 글자와 다름 — 주 세션 Ruling). 키 꼴 문구는 「198자 이하」(정규식 최대 198자). 변이 V11 Red
- **P3D-5** 연결 확인: 가짜 공장이 받은 시크릿이 저장 값과 같다. `lookup` 이 `NotFound`/`BadKey`/`Unknown` 이면 `accepted`/`rejected`/`unreachable`, 시험 키 모양이 `ondolithj-probe-` 로 시작. 미설정 409. 운영자도 200. 한도(인자로 2)를 넘은 같은 관리자의 셋째 확인은 429·`Retry-After`·`lookup` 0회, 다른 관리자는 따로다(M-7).
  - 결과(3-D): `PaymentSettingsApiTest` 「P3D_5_연결_확인은_저장된_시크릿으로_탐침_키를_조회한다」·「P3D_5_같은_관리자의_셋째_확인은_429_이고_다른_관리자는_따로다」·「P3D_5_조회_결과가_NotFound_BadKey_Unknown_이면_accepted_rejected_unreachable」·「P3D_5_운영자도_200」·「P3D_5_미설정은_409」

**결제 경로(`PaymentApiTest` — 가짜 어댑터)**

- **P3D-6** (⑧) `disabled`·`missing`·`unreadable`(봉인 키를 바꾼 값) 각각에서 주문서(주인 있음)·주문 생성·준비·승인이 503 이고 주문·결제 행이 없다. 키 없는 익명의 주문서는 여전히 질의 없는 빈 응답. 저장 뒤 다음 요청부터 200.
  - 결과(3-D): `PaymentApiTest` 「P3D_6_키_없는_익명의_주문서는_여전히_질의_없는_빈_응답」·「P3D_6_사용_안_함_키_없음_열_수_없음이면_주인_있는_주문서와_주문_생성이_503_이고_쓴_것이_없다」·「P3D_6_저장_뒤_다음_요청부터_200_과_201」·「P3D_6_세_상태에서_준비와_승인도_503_이고_결제_행이_없다」. 3-C 의 `OrderApiTest`·`CheckoutApiTest`·`RateLimitTest` 는 결제 설정 픽스처 한 줄(`FakeGateway.configure`)을 받았다. 변이 V9 Red
- **P3D-7** (P-407) 회원·비회원 각 200 이고 `amount` = 주문 합계, 주소 둘이 설정 `site-url` 로 시작, `order_name` 은 「첫 이름 외 N건」·100자 자름(200자 이름). 남의 회원 주문·grant 없는 비회원 주문·없는 번호·꼴이 아닌 번호는 같은 404 몸. `paid` 409, 창 지남 409, `pending` 결제 있음 409 — 10분이 지난 주문이라도 `pending` 결제가 있으면 「결제를 확인하고 있습니다」다(I-1). 응답에 `Set-Cookie: SESSION` 이 없다(세션 없는 요청). 질의 수 상수.
  - 결과(3-D): `PaymentApiTest` 「P3D_7_회원_비회원_준비는_200_이고_금액은_합계_주소는_site_url」·「P3D_7_남의_주문_grant_없는_비회원_주문_없는_번호_꼴_아닌_번호는_같은_404_몸」·「P3D_7_응답에_SESSION_쿠키가_없고_질의_수가_상수다」·「P3D_7_order_name_은_첫_이름_외_N건이고_100자에서_자른다」·「P3D_7_paid_는_409_창_지남은_409」·「P3D_7_pending_결제가_있으면_10분이_지나도_결제를_확인하고_있습니다」. 변이 V10 Red
- **P3D-8** (①) 콜백 금액 = 합계 + 1, 합계 − 1, 글자 `"1000.0"`·`"+1000"`·`"1e3"` → 422 이고 **가짜 호출 0회·결제 행 0**. JSON 숫자 `1000.0`·`1e3` 은 400 또는 422(9절 6 결과로 고정)이고 호출 0회. 합계와 같은 JSON 정수는 9절 6 결과대로 고정한다(글자로 받으면 대조를 지난다 — M-9). 키만·금액만 보내면 422·호출 0회. 본문에 `status:"paid"`·`total_amount` 를 실어도 무시.
  - 결과(3-D): `PaymentApiTest` 「P3D_8_콜백_금액이_합계_더하기_1_빼기_1_이면_422_이고_호출_0_행_0」·「P3D_8_키만_금액만_보내면_422_이고_호출_0」·「P3D_8_금액_글자_1000_0_더하기1000_1e3_은_422」·「P3D_8_본문의_status_total_amount_는_무시」·「P3D_8_JSON_숫자_토큰_1000_0_과_1e3_은_글자로_받아_422_이고_합계와_같은_정수는_대조를_지난다」(9절 6 — 정수 글자는 대조를 지나고 `1000.0`·`1e3`·`true` 는 422). 변이 V1 Red
- **P3D-9** (③) 생성 10분 1초 전 주문은 호출 1회, 10분 1초 지난 주문은 409·호출 0회·행 0.
  - 결과(3-D): `PaymentApiTest` 「P3D_9_생성_9분_59초_주문은_호출_1회_10분_1초는_409_호출_0_행_0」. 변이 V3 Red
- **P3D-10** (④) 가짜가 `DONE` → `paid`·`approved`·`approved_at`·`secret` 칸·원문 가림. `WAITING_FOR_DEPOSIT` → 주문 `awaiting_deposit`·결제 `pending`. `ABORTED` → 결제 `failed`·422. 승인인데 `totalAmount`·`orderId` 가 다름 → 502·결제 `pending`·주문 그대로. 승인 응답 뒤 같은 요청을 다시 보내면 200 같은 결과·호출 늘지 않음.
  - 결과(3-D): `PaymentApiTest` 「P3D_10_승인_뒤_같은_요청은_200_같은_결과_호출_늘지_않음」·「P3D_10_승인인데_주문번호나_금액이_다르면_502_pending」·「P3D_10_ABORTED_는_failed_422」·「P3D_10_BadKey_는_조회_없이_failed_503_ERROR_한_줄」·「P3D_10_Declined_는_조회를_한_번_부르고_NotFound_ABORTED_IN_PROGRESS_면_failed_422_재고_그대로」·「P3D_10_Declined_뒤_새_키로_다시_승인하면_paid」·「P3D_10_Declined_인데_조회가_DONE_이면_paid」·「P3D_10_Declined_인데_조회가_Unknown_이면_502_pending」·「P3D_10_Declined_인데_조회가_WAITING_이면_awaiting_deposit」·「P3D_10_DONE_이면_paid_approved_approved_at_secret_원문_가림」·「P3D_10_WAITING_FOR_DEPOSIT_이면_awaiting_deposit_결제_pending」. 변이 V21 Red(V4 는 `TossGatewayTest`)
  - `Declined`(I-3): 가짜 `lookup` 을 꼭 한 번 부른다(`confirm` 1·`lookup` 1). 조회가 `NotFound`·`ABORTED`·`IN_PROGRESS` → 결제 `failed`·422, 주문 `payment_pending`, 재고 그대로, 같은 주문의 **새 결제 키**로 다시 승인하면 성공. 조회가 `DONE`(같은 `orderNo`·금액) → `paid`. 조회가 `WAITING_FOR_DEPOSIT` → `awaiting_deposit`. 조회가 `Unknown` → 502·`pending`.
  - `BadKey`: `lookup` 0회, 결제 `failed`, 503 「지금은 결제를 처리할 수 없습니다…」(M-5), ERROR 한 줄(코드만).
- **P3D-11** (②, 경쟁) 원시 연결이 주문 행을 `FOR NO KEY UPDATE` 로 쥐고 같은 주문의 승인 둘(같은 키·다른 키 각각)을 보낸다 → `awaitLockWaiters(2)` → 놓는다. 가짜 `confirm` 은 1회, 결제 행은 살아 있는 것 하나, 진 쪽은 409 또는 같은 결과의 200 이다. 실패한 결제 키를 다시 보내면 409(23505 `payments_pg_key_key`)·호출 0회. ③(색인 겹 — I-5) 첫 요청의 가짜 `confirm` 을 래치로 붙잡은 동안(선점은 커밋됨) 같은 주문의 둘째 요청(같은 키·다른 키 각각)을 끝까지 보낸 뒤 놓는다 → `confirm` 1회, 살아 있는 결제 하나, 둘째는 조회만(같은 키) 또는 409(다른 키). `awaitLockWaiters` 가 필요 없다 — 주문 행 잠금을 뺀 변이(V2a)에서도 같은 단언이 돈다.
  - 결과(3-D): `PaymentApiTest` 「P3D_11_주문_행을_쥔_동안_같은_키_승인_둘은_confirm_1회」·「P3D_11_실패한_결제_키를_다시_보내면_409_호출_0」·「P3D_11_다른_키_승인_둘은_confirm_1회_하나는_409」·「P3D_11_첫_confirm_을_붙잡은_동안_둘째_요청은_confirm_을_부르지_않는다」. 변이 V2a **Green(기대대로)**, V2b Red(`confirm` 2회 + `MigrationTest` 「V24_…」)
- **P3D-12** (PD-6·15) 가짜 `confirm` 이 `Unknown`: 조회가 `DONE`·같은 `orderNo` → `paid`. 조회가 `IN_PROGRESS`·`NotFound`·`Unknown`·다른 `orderNo` → 502·결제 `pending`·주문 그대로·준비 409. 그 뒤 같은 키로 승인을 다시 보내면 `confirm` 은 늘지 않고 `lookup` 만 한 번 더 — 이번에 `DONE` 이면 `paid`. 다른 키는 409.
  - 결과(3-D): `PaymentApiTest` 「P3D_12_키_없는_확인에_살아_있는_결제가_없으면_409_호출_0」·「P3D_12_키_없는_확인은_저장된_키로_조회해_paid_이고_10분이_지나도_같다」·「P3D_12_같은_키로_다시_보내면_confirm_은_그대로이고_조회만_한_번_더」·「P3D_12_키_없는_확인은_paid_면_호출_없이_200_이고_남의_주문은_404」·「P3D_12_다른_키는_409」·「P3D_12_10분이_지난_뒤_같은_키로_다시_보내면_조회_1회로_paid」·「P3D_12_Unknown_뒤_조회가_DONE_이면_paid」·「P3D_12_Unknown_뒤_조회가_IN_PROGRESS_NotFound_Unknown_다른_주문번호면_502_pending_준비_409」. 변이 V14·V19·V23 Red
  - **10분이 지난 뒤**(I-1): 결과 불명으로 `pending` 이 남은 주문(`created_at` 을 10분 1초 전으로 넣은 SQL 행 + `pending` 결제)에 같은 키로 다시 보내면 409 가 아니라 `lookup` 1회 → `DONE` 이면 `paid`. `confirm` 은 늘지 않는다.
  - **키 없는 확인**(I-4): `{order_no}` 만 보내면 저장된 키로 `lookup` 1회 → `DONE` 이면 `paid`, `confirm` 0회, 결제 행 늘지 않음. 10분이 지나도 같다. 살아 있는 결제가 없으면(결제 없음·`failed` 만) 409 「확인할 결제가 없습니다…」·호출 0회. 이미 `paid` 면 호출 없이 200 `paid`. 남의 주문은 404.
- **P3D-13** (PD-16) 시험 트리거로 트랜잭션 2 의 `payments` UPDATE 를 실패시킨다 → 500 원문 19 #6 문구, 결제 `pending` 이고 `raw_response` 가 남음(트랜잭션 3), 주문 `payment_pending`, 서버 출력에 결제 키 전체·이메일·카드 값 없음.
  - 결과(3-D): `PaymentApiTest` 「P3D_13_기록이_실패하면_500_문구이고_결제는_pending_원문이_남으며_출력에_키_전체_이메일_카드_값이_없다」. 변이 V20 Red
- **P3D-14** (IDOR·grant·CSRF) 비회원 A 의 주문을 B 세션·익명·회원 C 가 준비·승인하면 404 이고 호출 0회. 회원이 비회원 때 만든 주문(같은 세션에서 로그인)은 grant 로 200. CSRF 없는 승인 403.
  - 결과(3-D): `PaymentApiTest` 「P3D_14_비회원으로_주문한_뒤_같은_세션에서_로그인해도_grant_로_200」·「P3D_14_주문_생성의_grant_로_준비가_200」·「P3D_14_비회원_A_의_주문을_B_세션_익명_회원_C_가_준비_승인하면_404_호출_0」·「P3D_14_CSRF_없는_승인은_403」. 변이 V10 Red
- **P3D-15** (PD-12·R-4) 비회원 201 뒤 새 `SESSION` 에 장바구니 키와 grant 가 있고 옛 ID 로는 못 읽는다. **같은 세션으로 주문 생성과 담기를 함께 보내기를 20회**(3-C 실측 8 의 꼴) — 20회 모두 새 쿠키로 준비가 200 이고(grant) 장바구니 키가 남으며 옛 ID 행이 되살아나지 않는다. 함께 보낸 담기의 결과(204·오류)와 담은 줄의 행방은 단언하지 않고 실행 기록에 센다 — 옛 세션이 지워진 뒤 끝나는 요청이 새 속성을 더하면 실패할 수 있다(9절 1, M-3). 합계 0원 주문은 422 이고 쓴 것 없음.
  - 결과(3-D): `PaymentApiTest` 「P3D_15_회원_주문은_세션을_바꾸지_않는다」·「P3D_15_같은_세션으로_주문_생성과_담기를_함께_보내기_20회」·「P3D_15_합계_0원_주문은_422_이고_쓴_것이_없다」·「P3D_15_비회원_201_뒤_새_SESSION_에_장바구니_키와_grant_가_있고_옛_ID_로는_못_읽는다」·「P3D_15_grant_는_최근_10개다」, `OrderApiTest` 「P3C_13_비회원_201_뒤_…」 무수정. 20회는 실패 0/20(세 번). 변이 V12 는 확률적 Red — 실패 7/20·4/20·8/20, V18 Red
- **P3D-16** (만료) 10분 지난 `payment_pending` 주문 셋(품목 둘씩) → `sweep()` 한 번에 `payment_failed`·재고 정확히 복원. 다시 `sweep()` 해도 재고 그대로. 건드리지 않는 것: `pending` 결제가 있는 주문, `paid`·`awaiting_deposit`, 9분 59초 주문, `failed` 결제만 있는 주문은 만료됨. 101건이면 한 번에 100. 한 주문에서 예외(시험 트리거)가 나도 나머지가 처리되고 WARN 한 줄.
  - 결과(3-D): `PaymentExpiryTest` 「P3D_16_한_주문의_예외는_삼키고_나머지를_처리하며_WARN_한_줄」·「P3D_16_고르기는_한_번에_100건」·「P3D_16_다시_sweep_해도_재고가_그대로」·「P3D_16_10분_지난_결제대기_셋은_한_번에_payment_failed_이고_재고가_정확히_돌아온다」·「P3D_16_pending_결제_paid_awaiting_deposit_9분_59초는_건드리지_않고_failed_결제만_있으면_만료된다」(시험은 기동 뒤 1분 주기 타이머만 멈추고 `sweep()` 을 바로 부른다 — DB 상태를 단언). 변이 V16 Red(두 스레드)
- **P3D-17** (⑦, 경쟁 두 방향) ① 원시 연결이 승인 선점을 흉내내 주문 행 `FOR NO KEY UPDATE` + `pending` 결제 INSERT 를 쥔 채 → 만료 `sweep()` 을 다른 스레드로 → `awaitLockWaiters(1)` → 커밋. 주문 `payment_pending`·재고 그대로. ② 원시 연결이 만료를 흉내내 주문 행을 잡고 `payment_failed` + 재고 복원을 쥔 채 → 승인 요청 → `awaitLockWaiters(1)` → 커밋. 승인 409·호출 0회·결제 행 0·재고는 한 번만 복원. ③(상품 지우기 — M-1) 10분 지난 주문의 품목이 같은 상품의 조합 둘(A1 < A2)일 때, 원시 연결이 상품 지우기를 흉내내 상품 행 `FOR UPDATE` → A2 `FOR UPDATE` 를 쥔다 → 만료 `sweep()` 을 다른 스레드로 → `awaitLockWaiters(1)`(만료가 상품 행에서 기다림) → 원시 연결이 A1 `FOR UPDATE` 를 잡고 되돌린다 → 만료가 끝나 주문 `payment_failed`·재고 복원, **어느 쪽도 40P01 이 아니다**(원시 연결의 예외를 삼키지 않는다 — 3-C P3C-16 꼴).
  - 결과(3-D): `PaymentExpiryTest` 「P3D_17_승인_선점이_주문_행을_쥔_동안_만료는_기다린_뒤_건너뛴다」·「P3D_17_상품_지우기가_상품과_조합_하나를_쥔_동안_만료는_상품에서_기다리고_40P01_이_없다」·「P3D_17_만료가_쥔_동안_승인은_기다린_뒤_409_호출_0_재고는_한_번만」. 변이 V7·V8 Red, V22 3/3 Red(만료 쪽 40P01 희생)
- **P3D-18** (PD-22) 한도를 2 로 띄우면 같은 주문의 셋째 승인이 429·`Retry-After`·행 없음. 다른 주문은 따로. 404(남의 주문)는 세지 않는다.
  - 결과(3-D): `PaymentApiTest` 「P3D_18_한도_2_면_같은_주문의_셋째_승인은_429_행_없음_다른_주문은_따로_404_는_세지_않음」. 변이 V17 Red
- **P3D-19** (⑥ 누설 훑기) 고유한 가짜 시크릿을 저장·연결 확인·승인·결과 불명·기록 실패를 거치는 동안 잡은 서버 출력, 모든 응답 본문, `operation_logs`, `openapi.json` 에 그 시크릿이 0회. `openapi.json` 에 `_sk_`·`_ck_` 모양 값이 0회.
  - 결과(3-D): `PaymentApiTest` 「P3D_19_고유한_가짜_시크릿이_출력_응답_작업_로그_openapi_에_0회」
- **P3D-20** (게이팅·문서) cms 에서 새 경로 넷이 지어낸 경로와 같은 404 몸. `GuardCheck` 기동 통과, P3A1_3 그대로. OpenAPI 에 새 경로 넷·두 기존 경로의 503·주문 생성 422, `schema.d.ts` 일치.
  - 결과(3-D): `GatingTest` 「P3D_20_cms_에서_결제_경로_다섯은_지어낸_경로와_같은_404_몸」, `OpenApiFileTest`(새 경로 다섯·503 둘·주문 생성 422 설명), `cd src/front && npm run gen:api` 로 다시 만든 `schema.d.ts` 와 `npm run typecheck` 통과

**화면·E2E·빌드**

- **P3D-21** (vitest) `src/pay/main.test.ts`: 준비 응답으로 이름·금액을 채우고, 단추가 가짜 `TossPayments` 에 정확한 인자(`method`·`windowTarget`·금액·주소는 응답 값 — 주소창에 `amount` 를 넣어도 무시)를 넘긴다, 404·409·503 문구, 주문번호 꼴이 아니면 요청 없음. `main.test` 는 또 — 토스 `<script>` 는 준비 200 뒤에만 하나 생기고 주소가 상수다(404·409·503·꼴 아님은 0개), `onload` 전에는 단추가 꺼져 있고 `onerror` 면 「결제창을 열지 못했습니다」(I-6). `PaymentResult.test`: `replaceState` 가 POST 보다 먼저이고 바뀐 주소는 `?order=<주문번호>` 뿐(결제 키·금액 없음), 본문 키 셋, 두 번 마운트해도 POST 한 번, `?order=` 만 있으면 키 없는 확인 `{order_no}` 한 번(I-4), 주문번호 꼴이 아니면 `order` 를 남기지 않음, 200 두 갈래·502 「다시 확인」 같은 본문·409·422 문구, 결제 키를 그리지 않음, 실패 화면은 `message=<img src=x onerror=alert(1)>` 를 그리지 않고 코드 문구만. `CheckoutPage.test`: 접수 패널 「결제하기」가 `location.assign` 에 주문번호를 넘김, 주문서 503 은 폼 없음. `PaymentPage.test`: 시크릿 칸은 늘 비고 저장 뒤에도 비며 응답에 없는 값을 그리지 않음, 위젯 키 칸 오류, `can_manage` 거짓이면 꺼짐, 연결 확인 세 문구. `App.test`: `/checkout/success`·`/checkout/fail` 이 쇼핑몰 화면. `AdminLayout.test`: 「결제 설정」 메뉴.
  - 결과(3-D): `src/pay/main.test.ts` 「P3D_21_준비_200_이면_이름과_금액을_글자로_채우고_스크립트_하나를_상수_주소로_붙인다」·「P3D_21_스크립트_load_전에는_단추가_꺼져_있고_error_면_결제창을_열지_못했습니다」·「P3D_21_단추는_서버_값으로_requestPayment_를_부른다」·「P3D_21_404_409_503_은_문구이고_스크립트를_붙이지_않는다」·「P3D_21_주문번호_꼴이_아니면_요청도_스크립트도_없다」·「P3D_21_SDK_가_던지면_코드만_알림에_있고_메시지는_없다」, `PaymentResult.test` 「P3D_21_replaceState_가_POST_보다_먼저이고_주소는_order_만_남는다」·「P3D_21_본문_키는_셋이고_두_번_마운트해도_POST_한_번」·「P3D_21_order_만_있으면_키_없는_확인_한_번」·「P3D_21_주문번호_꼴이_아니면_order_를_남기지_않는다」·「P3D_21_200_paid_와_awaiting_deposit_문구와_주문번호_금액」·「P3D_21_502_는_다시_확인이고_같은_본문을_다시_보낸다」·「P3D_21_409_422_는_서버_detail_과_장바구니로」·「P3D_21_결제_키를_그리지_않는다」·「P3D_21_값이_없으면_결제_정보를_찾을_수_없습니다」·「P3D_21_실패_화면은_code_문구만이고_message_를_그리지_않는다」·「실패_화면의_다시_결제하기는_pay_html_주문번호로」, `CheckoutPage.test` 「P3C_21_201_이면_접수_패널에_주문번호와_금액과_결제하기_단추」(바뀐 시험)·「P3D_21_결제하기는_location_assign_으로_pay_html_주문번호」·「P3D_21_접수_패널에_10분_안내」·「P3D_21_주문서_503_이면_지금은_주문을_받지_않습니다_이고_폼이_없다」, `App.test` 「P3D_21_checkout_success_와_fail_은_쇼핑몰_화면」, `PaymentPage.test` 「P3D_21_시크릿_칸은_늘_비고_저장_뒤에도_비며_응답에_없는_값을_그리지_않는다」·「P3D_21_위젯_키는_칸_오류이고_보내지_않는다」·「P3D_21_can_manage_거짓이면_칸과_저장이_꺼지고_최고_관리자만_저장할_수_있습니다」·「P3D_21_상태_표지_넷과_테스트_키_표지」·「P3D_21_연결_확인_세_문구는_role_status」·「연결_확인은_저장된_키로_한다는_문구이고_요청_본문이_없다」, `AdminLayout.test` 「shop_사이트에서_settings_update_면_결제_설정_메뉴」. 성공 화면은 `useNavigate` replace 로 주소를 바꾼다(라우터와 어긋나지 않게 — 시험은 `BrowserRouter` 에서 `window.location` 으로 POST 전에 바뀌었음을 본다)
- **P3D-22** (E2E `shop-payment.spec.ts`, 실제 jar) 관리자가 A-209 에 누가 봐도 가짜인 키(`test_ck_FAKE…`·`test_sk_FAKE…`)를 넣는다(연결 확인은 누르지 않는다 — 바깥 호출). `page.route` 로 `https://js.tosspayments.com/v2/standard` 를 가짜 스크립트로 채운다(바깥 망 없음). 익명 주문 → 「결제하기」 → `pay.html` 에 이름·금액 → 단추 → 가짜가 받은 인자가 서버 값. `/checkout/success?…&amount=<합계+1>` → 422 문구·SQL 로 결제 행 0·주소창에 `paymentKey` 없음. `/checkout/fail?code=PAY_PROCESS_CANCELED&message=<script>` → 「결제를 취소했습니다」·`message` 없음. `pay.html`·성공·실패 화면 CSP 위반 0, 320px 가로 스크롤 없음. `shop-checkout.spec` 은 A-209 설정 단계를 앞에 더한다(8.3). cms 돌기에 `/checkout/success` 와 `/pay.html?order=<꼴이 맞는 가짜 번호>` — 후자는 준비 GET 404 이고 `js.tosspayments.com` 요청이 0회다(`page.route` 셈 — I-6).
  - 결과(3-D): `e2e/shop-payment.spec.ts` 「관리자가 가짜 키로 결제 설정을 저장하면 손님이 주문 뒤 결제하기로 결제 문서를 열고, 가짜 결제창이 서버 값을 받으며, 금액을 바꾼 성공 주소는 422 이고 결제 행이 없으며, 실패 주소는 우리 문구만 보이고, 320px 에서 가로 스크롤이 없다」·「cms 사이트에서 결제 문서를 열면 준비가 404 이고 토스 스크립트 요청이 0회다」(cms `/pay.html` 확인은 계획 해석 13 대로 `shop-storefront.spec` 의 cms 돌기 밖 — 그 돌기에는 `/checkout/success` 를 더했다), `shop-checkout.spec` 은 유형 전환 뒤 재인증 + 결제 설정 저장 두 줄. 가짜 결제창이 받은 인자는 `method: "CARD"`·`windowTarget: "self"`·금액 15,000·`customerKey` `@@ANONYMOUS`·주소 `http://127.0.0.1:4173/checkout/success`·`…/fail`
- **P3D-23** (빌드) `npm run build` 묶음 표(6.5 예산). `dist/index.html` 의 CSP 가 빌드 전 글자 그대로, `dist/pay.html` 에 결제 CSP 가 있고 `<script src="https://js.tosspayments.com…">` 태그는 없다. `tosspayments` 글자는 `pay` 입구 chunk 하나에만 있고 `index.html`·SPA chunk 에 0회. html-sinks 예외 표는 `pay/main.ts|createElement(` 한 줄만 늘었다(6.5).
  - 결과(3-D): `npm run build`(Task 8, 마지막 코드) — `pay` 1.49 kB, `storefront` +3.13 kB, `shop` +4.63 kB, `index` −0.46 kB(두 입구 공유 chunk 0.67 kB 를 더하면 +0.21), `AdminGate` +0.15 kB(모두 6.5 예산 안), 「larger than 500 kB」 0. `dist/index.html` CSP 는 빌드 전 `CSP` 글자 그대로, `dist/pay.html` 은 결제 CSP(`script-src` + `https://js.tosspayments.com`, `connect-src` + `https://*.tosspayments.com`)이고 토스 `<script src>` 태그 0. `tosspayments` 글자는 `pay-*.js` 하나와 `dist/pay.html` 뿐. html-sinks 예외 표는 `pay/main.ts|createElement(` 한 줄만 늘었다(58/0)

**격리**(번호 차례 — M-10. 시험은 Task 3)

- **P3D-24** (가짜 격리) 본 소스에서 `PaymentGateway` 를 구현한 클래스는 `TossGateway` 하나, `PaymentGateway.Factory` 를 돌려주는 `@Bean` 이 없다. `fixture.payment` 는 시험 소스에만.
  - 결과(3-D): `GatingTest` 「P3D_24_본_소스의_PaymentGateway_구현은_TossGateway_하나이고_공장_빈이_없다」

### 8.2 변이 — 금액·멱등·선점·만료 경쟁·상태 전이·키 노출·IDOR·권한에만

고친 뒤 해당 시험이 Red 인지 실제로 돌리고, 원복 뒤 `cmp` 로 같음을 본다(3-A2 관례). 겹이 둘인 곳은 함께 뺀다. 스물네 행이다(독립 검토 반영 — V2 를 V2a·V2b 로 나누고 V21~V23 을 더했다). **V2a 는 Green 이 기대다**(3-C V1 ① 꼴 — 실행 기록에 적는다).

| # | 변이 | Red 가 나야 할 시험 |
|---|---|---|
| V1 | 2.2 3 의 금액 대조를 뺀다 | P3D-8(호출 1회·행 1) |
| V2a | 2.2 1 의 주문 행 잠금(`FOR NO KEY UPDATE` → 평범한 `SELECT`)과 2.2 5 의 살아 있는 결제 확인을 뺀다 | **Green 기대** — P3D-11 ③ 의 `confirm` 1회(색인 `payments_order_live_key` + `ON CONFLICT` 가 막는다 — I-5) |
| V2b | V2a 에 더해 V24 의 `payments_order_live_key` 를 빼고 선점을 `ON CONFLICT` 없는 평범한 INSERT 로 바꾼다(색인만 빼면 `ON CONFLICT` 가 42P10 으로 500 — 엉뚱한 Red) | P3D-11 ③(`confirm` 2회), P3D-1 |
| V3 | 2.2 6 의 창 검사를 뺀다 | P3D-9 |
| V4 | 상태 접기에서 `WAITING_FOR_DEPOSIT → APPROVED` | P3D-10·2 |
| V5 | Basic 에서 콜론을 뺀다 | P3D-2 |
| V6 | `TossGateway.toString` 에 시크릿 | P3D-2·19 |
| V7 | 만료의 잠금 뒤 `pending` 재확인을 뺀다 | P3D-17 ① |
| V8 | 만료의 주문 행 잠금을 빼고 고르기 술어만 믿는다 | P3D-17 ①(대기한 `move` 가 지나 재고가 풀린다) |
| V9 | PD-9 판정을 주문 생성에서 뺀다 | P3D-6 |
| V10 | 주인 술어를 `order_no = ?` 만으로 | P3D-14·7 |
| V11 | A-209 저장의 최고 관리자 검사를 뺀다 | P3D-4 |
| V12 | 세션 옮기기를 `changeSessionId()` 로 되돌린다 | P3D-15(20회 가운데 실패 — 3-C 실측이 19/20) |
| V13 | V24 의 `payments_final` 을 뺀다 | P3D-1(`approved → failed` 지남) |
| V14 | `Unknown` 을 조회 없이 `failed` 로 | P3D-12 |
| V15 | 원문 가림을 뺀다 | P3D-3·10 |
| V16 | 만료가 `move` 결과를 보지 않고 재고를 되돌린다 + 잠금 문장의 상태 술어를 뺀다 | P3D-16(두 번째 `sweep` 이 재고를 또 올림 — 두 스레드) |
| V17 | 주문별 한도를 뺀다 | P3D-18 |
| V18 | 0원 422 를 뺀다 | P3D-15(0원 주문 201 → 결제 행 CHECK) |
| V19 | PD-15 의 같은 키 재확인이 `confirm` 을 부른다 | P3D-12(`confirm` 2회) |
| V20 | 트랜잭션 3(원문만 남기기)을 뺀다 | P3D-13 |
| V21 | `Declined` 를 조회 없이 `failed` 로(I-3) | P3D-10(조회 `DONE` → `paid` 자리 422·`lookup` 0회) |
| V22 | 만료의 상품 `FOR KEY SHARE` 를 뺀다(M-1) | P3D-17 ③(40P01 — 만료 쪽이면 주문이 `payment_pending` 으로 남는다) |
| V23 | 2.2 5 의 살아 있는 결제 확인을 6 의 창 검사 뒤로 옮긴다(첫 판 차례 — I-1) | P3D-12(10분 지난 뒤 같은 키 → `paid` 자리 409) |

### 8.3 바뀌는 기존 시험(스펙 변경 — 단언 완화가 아니다)

| 시험 | 바꿈 | 근거 |
|---|---|---|
| `MigrationTest`·`admin/SystemApiTest` | 판 목록 끝 `24`, 새 시험 「V24_…」 | V24 |
| `commerce/order/OrderApiTest`·`CheckoutApiTest` | 앞에 결제 설정 픽스처(`payment.*` 세 행 — 시크릿은 시험 봉인 키로 봉인). 주문서 질의 수 단언에 설정 질의 하나(넷 → 다섯, 줄 수와 무관은 그대로) | PD-9 |
| `OrderApiTest` 「P3C_13_비회원_201_뒤_…」 | 단언 그대로(새 ID·키 남음·옛 ID 못 읽음) — 구현만 세션 옮기기 | PD-12 |
| `OpenApiFileTest` | 새 경로 넷·503·422 | 3절 |
| `auth/ReauthTargetsTest` | TARGETS `POST /api/admin/shop/payment`, NOT_TARGETS `POST /api/admin/shop/payment/verify`(이 시험은 `/api/admin` 경로만 센다 — `ReauthTargetsTest.java:138`, 확인), `call()` 표에 두 요청 | PD-8 |
| `auth/AuthFixture` 기본 인자·`RateLimiterTest` | `--ondolithj.rate-limit.payment-order=100000`·`--ondolithj.rate-limit.payment-verify-per-hour=100000`, `RateLimitProperties` 칸 둘 | PD-22·PD-10 |
| `tests/html-sinks.test.sh` | 예외 표 `EXCEPTIONS` 에 `pay/main.ts\|createElement(\|1\|…` 한 줄(6.5). 검사 함수·다른 행 그대로 | PD-3, 14절 I-6 |
| 프런트 `CheckoutPage.test` 「P3C_21_201_이면_접수_패널에_…_결제_단추가_없다」 | 「결제하기」가 있다로 바꾼다 | PD-24(3-C R-19 를 바꿈) |
| `App.test`·`AdminLayout.test` | 새 시험만 | 6절 |
| `e2e/shop-checkout.spec.ts` | 주문 앞에 A-209 설정 | PD-9 |

### 8.4 불안정 위험

- 경쟁 시험은 `awaitLockWaiters` 로 본다. `sleep` 에 기대지 않는다. 시험 풀에만 `lock_timeout`(20s).
- `PaymentExpiry` 는 1분 뒤 스스로도 돈다. 시험은 `sweep()` 을 바로 부르고 **반환 수가 아니라 DB 상태를 단언한다** — 백그라운드 회차가 먼저 처리해도 결과가 같다.
- P3D-15 의 20회는 시간에 기대는 경쟁이다(3-C 실측 8 과 같은 꼴). Green 은 「grant·장바구니 키 20/20」이고 담기의 결과는 세기만 한다(M-3). 변이 V12 의 Red 는 확률적이다 — 실행 기록에 실패 횟수를 적는다.
- P3D-11 ③ 은 래치로 차례를 정한다(시간에 기대지 않는다). 래치를 놓지 않고 끝나는 시험이 없게 `finally` 에서 놓는다.
- 선 시험의 시한은 1초로 주입하고, 「천천히 흘리기」는 서버 쪽 지연이 시한보다 넉넉히 길게 잡는다.
- 가짜 어댑터는 시험 사이에 초기화한다(정적 상태). 클래스마다 컨테이너가 따로다.

### 8.5 미실행으로 남길 것(CQ2 (가))

실제 토스 승인·조회 왕복, 브라우저 결제창(실제 SDK·결제창 화면·`windowTarget: "self"` 이동·성공 이동이 최상위 창인지), 결제 CSP 의 실제 출처(9절 9 는 SDK 소스 읽기까지), 거절 4xx 뒤 조회의 `status`(9절 14), 모바일 카드사 앱 복귀(R-6), 가상계좌·웹훅, 메모리 측정. 구현 Task 는 이것들을 시험한 것처럼 적지 않는다 — 결과 줄은 「미실행(CQ2 (나) — 사용자 몫)」이다.

**운영에 내기 전 필수 조건(14절 I-7 — 사용자 확인 전·최종 보고 항목)**: CQ2 (나) 문서용 테스트 키로 수동 실측을 한 번 한다(원문 73 2절 — `test_` 접두사가 아니면 거부, 키는 환경변수로만). 최소한 ① 실제 결제창이 열리고 `pay.html`·성공·실패 화면에서 브라우저 콘솔의 CSP 위반이 0(PC·모바일 각 한 번), ② 성공 이동이 최상위 창(PC `windowTarget: "self"`), ③ `TossPayments.ANONYMOUS` 로 결제창이 열림, ④ 거절 카드 뒤 조회의 `status`(9절 14)를 본다. 자동화할 수 없고 사용자 몫이다.

---

## 9. 구현 첫 Task 에서 실측

공식 문서로 할 수 있는 토스 사양 대조는 이 스펙에서 했다(부록 A — 승인 오류 49개 포함). 공식 문서가 말하지 않는 것은 남았다: 거절 뒤 조회의 `status`, CSP 출처, `ANONYMOUS`, PC `windowTarget: "self"` 의 실제 동작. 9·10 은 SDK 소스 읽기까지이고, 14 는 수동 실측(사용자 몫)이다. 나머지는 PG·JDK·Spring 의 동작이다. 임시 시험으로 재고 결과를 ledger 에 적은 뒤 지운다. 마지막 Task 가 각 항목 아래 「결과(3-D)」 줄로 옮긴다. 추정과 다르면 그 결정의 처분을 다시 정하고, 사용자 확인 전 항목이면 보고한다. 판·API 는 context7 로 확인한다.

1. **세션 옮기기(PD-12 — 가장 먼저).** Spring Session JDBC 에서 `invalidate()` → `getSession(true)` → 속성 복사가 새 `SESSION` 쿠키를 내고, 옛 행이 그 자리에서 지워지는가. 같은 세션으로 먼저 시작한 다른 요청이 끝나며 저장할 때 0행 갱신으로 끝나고(예외·되살림 없음) 새 세션이 남는가. 3-C 실측 8 의 20회를 그대로 돈다. 두 경우를 더 본다(14절 M-3). (ㄱ) 옛 세션이 지워진 뒤 끝나는 동시 요청이 **새 속성을 더하면**(`SPRING_SESSION_ATTRIBUTES` INSERT) FK 23503 인가. 그 요청은 어떻게 끝나는가(500·삼킴). (ㄴ) 무효화 직후 옛 쿠키로 온 담기가 새 세션을 만들어 장바구니 키를 잃는가. 첫 Task 는 저장소 수준에서 잰다(옛 판 하나를 쥔 채 지운 뒤 그 판을 저장). HTTP 20회는 옮기기를 넣는 Task 4 가 P3D-15 로 잰다. **추정과 다르면 PD-12 (나)로 가고 사용자에게 올린다.**
   - 결과(3-D): 저장소 수준(Task 1 임시 시험 — 결과를 적은 뒤 지움): 저장소는 `JdbcIndexedSessionRepository`. 판 하나를 쥔 채 지운 뒤 그 판을 저장하면 예외 없이 0행이고 옛 ID 행이 되살아나지 않는다(기존 속성 값만 바꾼 저장도 같다 — PD-12 (가) 유지). (ㄱ) 새 속성을 더한 저장은 23503 이 아니라 **예외 없이 그 속성이 버려진다**(속성 행 0). `ArrayList<UUID>` 속성은 같은 형·값으로 읽힌다. HTTP 20회(Task 4 — `PaymentApiTest` 「P3D_15_같은_세션으로_…20회」, 구현 뒤 세 번): 실패 0/20 매번, 담기 204 20/20, 담은 줄은 「주문에 듦」 14·15·16 / 「같은 키 장바구니」 6·5·4, 장바구니 키 20/20. 변이 V12(`changeSessionId` 로 되돌림)는 실패 7/20·4/20·8/20(담기가 주문 뒤로 줄 선 횟수와 같다 — 3-C 의 19/20 보다 적은 것은 담기를 주문 직후 보내는 타이밍 차). (ㄴ) 비회원 주문 201 뒤 **옛 쿠키**로 담기 → 204·새 `SESSION` 쿠키·새 장바구니 키·grant 없음, 옛 ID 행 0·grant 세션 행 그대로 — 그 브라우저는 grant·장바구니 키를 잃는다(돈은 안전 — 승인 404·PG 호출 0·만료가 재고를 돌려준다). PD-12 (나) 로 바꾸지 않고 사용자 확인 전 항목으로 올렸다(`docs/decisions.md` 「Phase 3-D 구현 결과」). 옛 쿠키 장바구니 GET 은 200·빈 목록·새 세션 없음
2. **부분 유니크 추론.** `ON CONFLICT (order_id) WHERE kind = 'order' AND status <> 'failed' DO NOTHING` 이 `payments_order_live_key` 를 고르는가. 두 유니크에 함께 걸리면 `DO NOTHING`(0행)인가, `(pg, payment_key)` 만 걸리면 23505 `payments_pg_key_key` 인가. 맞는 부분 유니크가 없으면 이 문장이 42P10 인가(추정 — 그래서 V2b 는 선점을 평범한 INSERT 로 바꾼다, 14절 I-5).
   - 결과(3-D): 추정과 같다 — 첫 선점 1행, 살아 있는 결제 + 다른 키 0행(`DO NOTHING`), `(pg, payment_key)` 만 겹치면 23505 `payments_pg_key_key`, 둘 다 겹치면 0행, 맞는 부분 유니크가 없는 표는 42P10. V2a 는 Green(「둘 다 겹치면 0행」이 막는다), V2b(색인 + 평범한 INSERT)는 Red
3. **잠금.** `… WHERE id = ? AND status = 'payment_pending' FOR NO KEY UPDATE` 가 기다린 뒤 바뀐 행을 빼는가(READ COMMITTED 재평가). 같은 트랜잭션의 `payments` INSERT FK 검사가 자기 주문 행 잠금에 막히지 않는가. `payments_final` 이 같은 값 SET 에도 발화하고 `updated_at` 만의 UPDATE 는 지나는가. (M-2) 같은 `FOR NO KEY UPDATE` 문장의 출력 칸 `clock_timestamp()` 는 잠금을 기다리기 전 시각인가 — 다른 트랜잭션이 주문 행을 고치지 않고 쥐었다 놓으면(재평가 없음) 기다린 시간이 셈에 들어가지 않는가. 결과와 무관하게 2.2 6 의 창은 잠금 뒤 별도 문장이다. (M-1) 만료가 상품 `KEY SHARE` 를 쥔 동안 상품 지우기의 `FOR UPDATE` 가 기다리는가. 상품 `KEY SHARE` 없이 같은 상품의 조합 둘을 엇갈려 잡으면 40P01 인가(P3D-17 ③ 의 꼴).
   - 결과(3-D): 재평가: 다른 트랜잭션이 `payment_failed` 로 고친 채 `… status = 'payment_pending' FOR NO KEY UPDATE` 는 기다린 뒤 0행. 주문 행을 쥔 같은 트랜잭션의 `payments` INSERT 는 막히지 않는다(1행·1ms). `payments_final` 은 끝난 행의 같은 값 SET 에 P0001, `updated_at` 만은 지난다. (M-2) 잠금 문장의 `clock_timestamp()` 는 잠금을 기다리기 전 시각이다(다음 문장과 3.01초 차) — 창은 잠금 뒤 별도 문장(스펙 그대로). (M-1) 상품 `FOR UPDATE` 동안 `FOR KEY SHARE` 는 기다린다. `KEY SHARE` 없이 같은 상품의 조합 둘을 엇갈려 잡으면 5회 모두 40P01 이고 만료 쪽(먼저 기다린 쪽)이 희생 — V22 3/3 Red
4. **JDK `HttpClient`.** `HttpRequest.timeout` 이 본문 읽기까지 덮는가(본문을 천천히 흘리는 `HttpServer`). 아니면 본문 읽기에 남은 시간을 따로 건다. `Authorization` 을 직접 넣을 수 있는가, 리다이렉트 `NEVER` 면 3xx 를 그대로 주는가, `http://` 루프백에서 h2c 업그레이드가 `HttpServer` 와 문제 없는가, 클라이언트가 끊어도 서블릿 스레드가 끝까지 도는가(2.2 끝).
   - 결과(3-D): `timeout(1s)` + 머리 3초 지연 → `HttpTimeoutException`(1004ms). **`timeout` 은 본문 읽기를 덮지 않는다**(본문 0.5초마다 1바이트 — `ofInputStream`·`ofByteArray` 모두 3초 넘게 예외 없음) → 본문 시한·상한은 `BodyHandlers.limiting(ofByteArray, 1 MiB)` + `sendAsync(…).get(30초)`(시간 넘으면 cancel)로 건다(대안 갈래 — Ruling). `Authorization` 을 직접 넣을 수 있다. 리다이렉트 `NEVER` 면 302 그대로. `http://` 루프백의 h2c `Upgrade` 는 `HttpServer` 가 무시해 HTTP/1.1 200. 서블릿 끊김(Task 5 — `FakeGateway.hold` 로 `confirm` 을 붙잡고 클라이언트 시한·원시 소켓 close): 처리 스레드가 끝까지 돌아 주문 `paid`·결제 `approved`·`confirm` 1회 — 추정과 같다(`moneyCtx` 꼴 불필요)
5. **`com.sun.net.httpserver`** 가 시험 클래스패스(JDK 25)에서 열리는가, `127.0.0.1:0` 으로 뜨는가.
   - 결과(3-D): `HttpServer.create(127.0.0.1:0)` 이 JDK 25 시험 클래스패스에서 뜬다
6. **Jackson 3**: 앱 `JsonMapper`(SNAKE_CASE)로 `Map.of("paymentKey", …)` 직렬화가 키를 그대로 두는가. `String amount` 칸에 JSON 숫자(`1000`·`1000.0`·`1e3`)가 오면 400 인가, 글자로 바꿔 받는가(어느 쪽이든 정규식이 소수·지수를 막는다). 결과로 P3D-8 의 JSON 숫자 단언을 고정한다(14절 M-9).
   - 결과(3-D): `Map` 키는 그대로(`paymentKey`·`orderId`·`amount`). `String amount` 칸에 JSON 숫자 `1000` → `"1000"`, `1000.0` → `"1000.0"`, `1e3` → `"1e3"`, `true` → `"true"`(모두 글자로 받는다, 400 아님) — P3D-8 은 정수는 대조를 지나고 `1000.0`·`1e3`·`true` 는 정규식이 막아 422 로 고정했다
7. (삭제 — 14절 M-8) `Launcher.java:119` 가 이미 `server.servlet.session.cookie.same-site=lax` 를 건다(확인). 다른 절이 번호로 가리키므로 자리만 남긴다.
8. **`Seal` 재사용**: AAD `payment.secret_key` 로 봉인한 값을 다른 이름으로 열면 빈 값인가(1-E 와 같다고 추정).
   - 결과(3-D): 추정과 같다 — `payment.secret_key` 로 봉인한 값을 다른 이름으로 열면 빈 값
9. **결제 CSP 출처**: `https://js.tosspayments.com/v2/standard` 를 내려받아(키 없음·결제 호출 아님) 스크립트가 싣거나 부르는 출처·`form` 사용·`style` 속성 쓰기를 찾는다. 그 결과로 6.2 의 출발점을 고친다. 실제 결제창의 위반은 미실행(8.5).
   - 결과(3-D): 2026-12-12 에 받은 SDK(머리의 `Version: ccd3a401bc65e256c5244db9ebeae9b87ce8129a`, 557,940 B — 판 없는 주소라 결과는 이 판에 묶인다, 받은 파일은 읽은 뒤 지웠다): 스크립트를 더 싣지 않는다(`createElement("script")`·`import(`·`eval`·`new Function` 0). fetch·XHR 대상은 `apigw`·`apigw-sandbox`·`log`·`event`.tosspayments.com. `form` 생성·`.submit()` 0이고 결제창(`self`)은 `location.href` 이동이다. `setAttribute("style")` 3·`iframe` 3·`style` 요소 1 은 위젯·브랜드페이 경로다. → 결제 CSP 는 SPA CSP 에서 `script-src` 에 `https://js.tosspayments.com`, `connect-src` 에 `https://*.tosspayments.com` 둘만 넓힌다. **`form-action` 은 넓히지 않았다**(6.2 출발점보다 좁음 — Ruling). `frame-src 'none'`·`style-src-attr 'none'` 그대로. 실제 결제창의 위반은 미실행(CQ2 (나) — 사용자 몫)
10. **`TossPayments.ANONYMOUS`** 가 `payment({customerKey})` 에 쓰이는가(같은 소스에서 본다). 아니면 결제 문서가 매번 UUID 를 만든다(22~255자 규칙 — sdk/v2/js/payment).
   - 결과(3-D): `TossPayments.ANONYMOUS` 는 `"@@ANONYMOUS"` 이고 customerKey 생성자의 꼴 검사 `^[A-Za-z0-9-_=.@]{2,255}$` 를 지나며 22자 경고를 건너뛰고 비회원(`NON_MEMBER`)으로 쓰인다(SDK 소스 읽기) → `pay/main.ts` 는 `ANONYMOUS` 를 쓴다(UUID 를 만들지 않는다). 실제 결제창은 미실행(CQ2 (나) — 사용자 몫)
11. **Vite 두 입구**: `transformIndexHtml` 의 `ctx.path` 로 `pay.html` 만 가를 수 있는가, `vite preview` 가 `/pay.html` 을 내는가, Tailwind 가 `pay.html` 의 클래스를 잡는가.
   - 결과(3-D): `transformIndexHtml(html, ctx)` 의 `ctx.path` 가 `"/pay.html"` 이라 결제 문서만 가른다(빌드 산출물 `dist/pay.html` 에 결제 CSP, `dist/index.html` 은 CSP 글자 그대로). `vite preview` 가 `/pay.html` 을 낸다(E2E `shop-payment.spec` 이 그 위에서 돈다). Tailwind 는 `pay.html` 의 클래스를 잡는다(`pay.html` 에만 둔 임시 클래스가 빌드 CSS 에 실림 — 확인 뒤 되돌림). 입구는 `build.rolldownOptions.input`(`rollupOptions` 는 Vite 8 의 별칭 — Ruling)
12. **질의 수**: 주문서 GET 의 설정 질의가 3-C 의 `like` 넷 가운데 무엇과 겹치는가(8.3 의 「다섯」을 확정).
   - 결과(3-D): PG 18 `pg_stat_statements` 가 `IN` 상수 목록을 접어 배송·결제 설정 읽기가 같은 queryid 한 항목이다(`calls=2`) — `like` 로 가를 수 없다(추정 「글자로 가른다」와 다름). 시험은 그 칸 값 2 로 고정했다(`OrderApiTest` 「P3C_4_질의_수는_…」·`CheckoutApiTest` 「P3C_20_질의는_다섯…」 — 해석 1 표 밖 변경, 주 세션 승인)
13. **토스 오류 코드 두 개 — 확인됨(독립 검토 반영 때, 14절 I-2).** `BELOW_MINIMUM_AMOUNT` 는 공식 승인 오류 표에 있다(`Declined`). `BELOW_ZERO_AMOUNT` 는 전체 목록에만 있고 승인 표에는 없다 — 2.3 에 적지 않았고, 오면 표 밖 `Unknown` 이다. 구현 Task 의 실측 대상이 아니다.
14. **거절 4xx 뒤 조회의 `status`**(14절 I-2·I-3). 문서용 테스트 키로 거절 카드를 낸 뒤 `GET /v1/payments/{paymentKey}` 가 무엇을 주는가(`ABORTED`·`IN_PROGRESS`·404 등). 2.2 8 은 `DONE`·입금 대기가 아니면 어느 값이든 거절 확정으로 읽으므로 동작은 같다. 확인할 것은 「거절 뒤 `DONE`」이 실제로 없는지다. **구현 Task 의 대상이 아니다** — CQ2 (나) 수동 실측이고 사용자 몫이다(8.5). 자동 시험은 가짜 어댑터로 갈래를 돈다(P3D-10).
   - 결과(3-D): 미실행(CQ2 (나) — 사용자 몫)

---

## 10. Task 나누기 — 여덟

PR 은 하나다(`feat/phase3d-payments`, V24). Task 마다 TDD 로 돌고 그 Task 의 변이를 그 Task 에서 돌린다. 경로를 더하는 Task 는 그 커밋 안에서 `OpenApiFileTest`·`openapi.json`·`schema.d.ts` 를 맞춘다. 잠금·검사를 넣는 Task 는 그것을 Red 로 만드는 시험과 변이를 같은 커밋에 둔다.

| Task | 내용 | 먼저 실패시킬 시험 | 변이 |
|---|---|---|---|
| 1 | 9절 1~3·8(7 은 삭제), V24, 원문 가림 | P3D-1·3 | V13·V15(가림 함수) |
| 2 | `PaymentGateway`(넷 — `verifyWebhook` 은 이름만)·`TossGateway`(오류 49개 분류), 9절 4~6 | P3D-2 | V4·V5·V6 |
| 3 | `PaymentSettings`·A-209 셋·가짜 공장 픽스처 | P3D-4·5·24 | V11 |
| 4 | 3-C 고침(503·0원·세션 옮기기·grant), 3-C 시험 픽스처 | P3D-6·15 | V9·V12·V18 |
| 5 | 결제 준비·승인(트랜잭션 1·2·3, 살아 있는 결제 먼저·키 없는 확인, 한도) | P3D-7~14·18·19 | V1·V2a·V2b·V3·V10·V14·V17·V19·V20·V21·V23 |
| 6 | `PaymentExpiry`(상품 `KEY SHARE` 포함) | P3D-16·17 | V7·V8·V16·V22 |
| 7 | `pay.html`(준비 200 뒤 SDK 적재)·CSP·html-sinks 예외 한 줄·성공(`?order=`·키 없는 확인)·실패 화면·접수 패널, 9절 9~12 | P3D-21(공개)·23 | — |
| 8 | 관리 화면·E2E·빌드·`mise run test` 전체·문서(`docs/decisions.md` 「Phase 3-D 구현 결과」, 부록 A FR-605~609, 부록 B P-407~410·A-209) | P3D-20·21(관리)·22 | — |

---

## 11. 이후 단계가 기대는 것

| 뼈대 | 3-D 가 만든 것 | 다음 단계 |
|---|---|---|
| 결과 불명 | `pending` 결제(원문 있음·없음), 주문 `payment_pending` 그대로, 만료가 건너뜀. 손님의 「다시 확인」(키 있음·없음)이 조회로 닫을 수 있다 | **3-E A-508**: 조회로 닫기(승인 → `paid`, 실패 → `failed` 후 만료가 재고를 푼다), 「승인 성공 + 기록 실패」 띄우기, `pending` 색인 |
| 잘못 내린 실패 | 거절도 조회로 확인한 뒤 `failed`(I-3). 그래도 조회까지 틀리면 「`failed` 인데 PG 는 `DONE`」이 남는다. `payments_final` 이 `failed → approved` 를 막고 `payments_pg_key_key` 가 같은 키의 새 행을 막아 앱은 고칠 수 없다 | **3-E A-508**: PG 조회와 견줘 띄우고 처분(환불 또는 관리자 확인 뒤 새 결제 표시 — 그때 정한다) |
| 입금 대기 | `awaiting_deposit` + `pending` 결제 + `secret`. 재고를 잡은 채다(R-9) | 3-E 웹훅·입금 기한 만료(잠금 차례 `orders → payments`, 재고는 만료와 같은 `orders → products → product_variants` 와 같은 증감 문장). **입금 기한은 PG 의 `dueDate` 가 아니라 코어 상한으로 둔다** — 클라이언트 키는 공개 값이라 누구나 `validHours` 최대 2160시간(90일, sdk/v2/js/payment 확인)짜리 가상계좌로 재고를 묶을 수 있다(14절 I-8) |
| 어댑터 | 메서드 넷(`cancel` 은 선 시험까지, `verifyWebhook` 은 이름만), 상태 접기, 오류 49개 분류 | 3-E `verifyWebhook` 의 구현·파라미터(보안 키)·첫 호출·서명 판정(R-16, M-6), 3-G `cancel` 의 첫 호출(멱등키 = 환불 요청 키) |
| 결제 행 | 끝난 결제 트리거, 정해진 칸 | 3-G `refunded_amount`(목록 밖 — 끝난 결제에도 쓸 수 있다), 3-H `return_id`·교환 부분 유니크 |
| grant | 세션 `ondolithj.order_grant`, 세션 옮기기 | 3-F 비회원 조회가 같은 속성에 더한다(같은 옮기기) |
| 설정 | `payment.*` 세 키, 판정 한 곳 | 3-E 웹훅 404(「사용 안 함」), 보안 키가 필요하면 그때 칸 하나 |

---

## 12. 원문·개요와 달라지는 곳

| 원문·개요 | 이 스펙 | 근거 |
|---|---|---|
| `VerifyWebhook(body)`(원문 `gateway.go:40`) | `verifyWebhook` 은 이름만 — 구현·서명 판정은 3-E | PD-4, R-1, 14절 M-6 |
| 토스 웹훅에 서명이 없다(원문 50·15 SC-8, 2026-08-05) | **공식 문서는 모든 웹훅에 서명 헤더가 있다고 적는다** — 3-E 가 CQ4 를 다시 본다 | 부록 A, R-16 |
| 승인 오류 `EXPIRED_PAYMENT` 를 만료로(원문 `toss.go:292`) | 공식 표에 없음 — `NOT_FOUND_PAYMENT_SESSION`(404)이 확정 실패 | PD-6 |
| 「5xx 밖 4xx 는 거부」(원문 `toss.go:286-302`) | 공식 승인 오류 49개를 `Declined` 37·`BadKey` 3·`Unknown` 9 로 나눈다. 거절도 조회로 확인한 뒤 실패로 적는다 | PD-6, 2.3, 14절 I-2·I-3 |
| 네트워크 오류는 10분 창 안에서 즉시 재시도(원문 50) | 승인 재시도 없음, 조회 한 번 | PD-6, R-8 |
| 세션 `pending_order_id`(원문 19 P-407) | 주인 술어 + 세션 grant | PD-11·12 |
| 10분은 successUrl 이동부터(원문 19)·공식 「인증 유효 10분」 | 주문 생성 + 10분(CQ9 (가)) — 더 이르다 | R-19 |
| P-408 은 GET successUrl 이 승인(원문) | SPA 가 받아 POST(CSRF) | 개요 5.1 |
| 결제창 SDK 적재·CSP 미정(개요 CQ12) | 별도 입구 `pay.html`·`windowTarget: "self"` | PD-3 |
| 결제위젯(원문 50 의 SDK 설명) | 결제창(구버전)·`ck`/`sk`·카드만 | PD-2, R-2 |
| 0원 주문 허용(3-C R-25) | 주문 생성 422 | R-4 |
| 원문 칸 `approved_amount`·`refunded_amount`·`return_id` | `amount`, 나머지는 그 단계 | PD-17 |
| 결제 DELETE 트리거만(원문 00023) | 정해진 칸·끝난 결제 고치기도 거부 | PD-18 |
| 원문 `secret` 을 원문 응답에도 보관 | 원문에서 가리고 칸에만 | PD-20, R-15 |
| A-209 연결 확인 422·502(원문 19) | 늘 200 `{result}` | PD-10 |
| A-209 저장 `settings.update` + 재인증(원문) | 최고 관리자 + 재인증(CQ1 (ㄴ)) | PD-8 |
| 주문 생성 `changeSessionId`(3-C C-13) | 비회원은 세션 옮기기 | PD-12, R-5 |

---

## 13. 승인 전 해석(Ruling 후보)·사용자 확인 전·Review Focus

| # | 해석 | 이유 | 바꾸면 |
|---|---|---|---|
| R-1 | 어댑터는 넷이고 `cancel`·`verifyWebhook` 은 3-D 에 호출처가 없다. `cancel` 은 선 시험까지, `verifyWebhook` 은 이름만 둔다(토스 구현은 `UnsupportedOperationException`) — 파라미터·뜻은 3-E 가 정하고 시그니처가 바뀔 수 있다(14절 M-6) | CQ10 (가)·개요의 「넷」. 서명 판정에 필요한 보안 키·발송 시각이 3-D 에 없다 | 호출처가 생기는 단계에서 더하기 |
| R-2 | **결제창(구버전)·`ck`/`sk`·카드만·`windowTarget: "self"`** | 코어가 수단을 강제한다, 3-D 에 가상계좌가 들어오지 않는다, 보안 키는 이 키에만 | 위젯(`gck`) — 공식 권장, 수단은 토스 어드민, 가상계좌 화면이 3-D·3-E 에 든다 |
| R-3 | 결제 문서는 별도 HTML(React 없음) | meta CSP 는 라우트 하나만 넓힐 수 없다 | 전역 CSP 에 토스 출처 |
| R-4 | **합계 0원 주문은 주문 생성 422**, 1~99원은 PG 가 거절하고 만료가 닫는다 | 결제할 길 없는 주문이 재고를 잡지 않게, 코어에 PG 최소 금액을 두지 않는다 | 0원을 PG 없이 `paid`(무료 주문 정책 — 사용자 몫) |
| R-5 | **비회원 grant 는 세션 속성이고, 비회원 주문 뒤 세션 ID 바꾸기를 「새 세션으로 옮기기」로 바꾼다** — 실측 1 이 실패하면 전용 쿠키 + DB 해시 | R-26 의 옛 ID 되쓰기를 견디면서 CQ3 (가)를 지킨다 | 전용 쿠키 — CQ3 와 어긋난다(사용자 몫) |
| R-6 | **비회원 응답 유실에 새 복구 장치(메일 등)를 두지 않는다** | 주문 생성 응답을 잃어 grant 를 잃으면 승인 404 → 토스 미승인 → 10분 만료가 재고를 되돌린다(돈은 빠지지 않는다). **승인 응답을 잃거나 성공 화면을 새로고침하면** 주소에 남은 `?order=` 로 키 없는 확인을 보내 저장된 키로 조회한다(6.3, 14절 I-4 — 첫 판의 「승인 뒤에는 성공 화면이 주문번호를 보인다」는 응답이 닿을 때만 참이었다). 세션(grant·로그인)은 남아 있어야 한다. **모바일에서 카드사 앱을 거쳐 성공 주소가 다른 브라우저로 열리면** 세션이 없다 — 비회원은 grant 가, 회원은 로그인이 없어 승인이 404 다. 승인 API 를 부르지 않았으므로 돈은 빠지지 않고 만료가 재고를 되돌린다(추정 — 실제 앱 복귀는 CQ2 (나) 실측, 14절 M-10) | 접수 메일·재시도 키 — 새 칸·메일 경로 |
| R-7 | 손님 승인·만료는 작업 로그를 남기지 않는다 | 원문 15 7절은 관리자 동작만, 결제 행이 기록이다 | 시스템 주체 같은 트랜잭션 기록 |
| R-8 | 승인은 재시도하지 않는다 | 공식 「정확한 오류 원인을 확인한 다음에」, 멱등키가 있어도 위험만 는다 | 연결 오류만 한 번 — 같은 멱등키 |
| R-9 | **운영에 내기 전 필수 조건 둘**: ① 3-D·3-E 를 함께 낸다 — 결과 불명 주문과 `awaiting_deposit` 주문은 3-E 까지 재고를 잡는다. ② CQ2 (나) 수동 실측 한 번(CSP 위반 0·성공 이동이 최상위 창 — 8.5, 사용자 몫) | 재승인 금지(CQ7), 닫는 길은 A-508·입금 기한(코어 상한 — 11절, 14절 I-8). 결제창이 실제로 열리는지는 자동 시험이 볼 수 없다(14절 I-7) | — |
| R-10 | 승인 한도 주문당 분당 5 | 지울 수 없는 실패 행·바깥 호출 | `ondolithj.rate-limit.payment-order` |
| R-11 | 연결 확인은 운영자도, 작업 로그 없음, 관리자마다 시간당 5회 | 상태를 바꾸지 않는다, 메일 시험 발송 꼴(`mailTestPerHour` — 14절 M-7) | 최고 관리자만 · `ondolithj.rate-limit.payment-verify-per-hour` |
| R-12 | 고객 이메일·이름·전화를 토스에 넘기지 않는다 | 선택 칸, 개인정보 흐름을 줄인다 | 영수증 메일을 토스가 보내게 — 칸 셋 |
| R-13 | 「사용 안 함」이면 주문서(주인 있음)·주문 생성도 503 | 결제 못 할 주문이 재고를 잡지 않게(원문 19) | 결제 경로만 503 |
| R-14 | R-3(3-C)은 결제되지 않은 주문에서만 풀린다 | `paid` 는 3-F·3-G 까지, 결과 불명 `payment_pending` 과 `awaiting_deposit` 은 3-E 까지 미완결(14절 M-10) | — |
| R-15 | `secret` 은 원문 응답에서 가리고 칸에만 둔다 | 원문을 보이는 화면(3-E)에 웹훅 위조 재료가 나가지 않게 | 원문에도 둔다(원문) |
| R-16 | **토스 공식 문서가 「모든 웹훅 이벤트에는 서명 헤더가 있습니다」(HMAC SHA-256, 보안 키 — API 개별 연동 키에만 발급)라고 적는다.** CQ4 의 전제(서명 없음)가 바뀌었다. 3-D 는 칸을 더하지 않고 3-E 가 다시 정한다 | 부록 A(좁은 질문으로 다시 읽어 원문 문장 확인) | 3-D 에 보안 키 칸 — 쓰는 곳이 없다 |
| R-17 | `orders(user_id)` 색인을 3-D 에 둔다 — 쓰는 질의는 3-F 다 | 3-C 독립 최종 검토 M-4 가 3-D 로 넘겼고 요청서가 이름을 댔다. 3-C C-3 「그 단계의 질의만」의 예외 | 3-F 에서 |
| R-18 | `kind` 값 둘을 지금, `return_id` 는 3-H | C-6, 가리킬 표가 없다 | — |
| R-19 | 결제 창은 주문 생성 + 10분 — 토스의 10분(인증부터)보다 이르다 | CQ9 (가), 접수 패널이 알린다 | 결제창 진입 시각을 저장(CQ9 (나)) |
| R-20 | 우리 화면은 가상계좌를 열지 않는다. 그래도 오면 `awaiting_deposit` 이고 계좌 안내 화면이 없다 | R-2 | 3-E 에서 안내 화면 |

**최종 보고 항목**(사용자 확인 전 — 주 세션이 사용자에게 올린다)

- 권고안을 따른 결정: **CQ1 (가)+(ㄴ)**(봉인 저장·최고 관리자 + 재인증)·**CQ3 (가)**·**CQ7 (가)**·**CQ9 (가)**·**CQ10 (가)**·**CQ12 (가)**(별도 입구로 구현).
- 이 스펙의 추천: **R-2** 결제 제품·키 종류·카드만, **R-4** 0원 422(3-C R-25 처분), **R-5** grant·세션 옮기기(3-C 동작 변경), **R-6** 주문 생성 응답 유실은 만료에 맡김(승인 응답 유실·새로고침은 `?order=` 키 없는 확인이 닫는다, 모바일 카드사 앱이 다른 브라우저로 돌아오면 세션이 없다), **R-9** 운영 전 필수 조건 둘(3-D·3-E 함께, **CQ2 (나) 수동 실측 한 번 — 사용자 몫, 14절 I-7**), **R-13** 「사용 안 함」 503 범위, **R-16** 웹훅 서명 — CQ4 재결정 필요(3-E), **R-7** 손님 승인·만료 작업 로그 없음, **R-1** 호출처 없는 어댑터 메서드 둘(`cancel` 은 선 시험까지, `verifyWebhook` 은 이름만 — 구현은 3-E).

**Review Focus**(독립 검토 fable 에게)

1. **선점과 만료의 경쟁**(2.2·2.4, P3D-17): 같은 주문 행 잠금 + 잠금 뒤 재확인이 두 방향 모두를 닫는지, 창 경계(`>`·`<=`)가 같은 시계인지, 재고가 `move` 참일 때만 돌아오는지.
2. **fail-safe 해석**(2.3): `failed` 로 내리는 코드가 정말 「승인 안 됨」이 확정인지 — 특히 `INVALID_REQUEST`·`FORBIDDEN_REQUEST`·`NOT_FOUND_PAYMENT`. 하나라도 틀리면 이중 청구 길이다.
3. **세션 옮기기**(PD-12): 0행 갱신 추정, 옛 세션 삭제와 동시 요청, 회원 로그인 회전(3-B)과의 관계, grant 술어 `user_id IS NULL` 조건.
4. **끝난 결제 트리거**(PD-18): 3-E 대사·3-G 환불이 쓰는 칸과 충돌하지 않는지, `UPDATE OF` 목록이 빠짐없는지.
5. **CSP 와 결제 문서**(PD-3·6.2): 별도 입구의 이득이 작은 모듈 하나의 비용보다 큰지, `windowTarget: "self"` 가 PC 에서 되는지(미확인), 토스 스크립트가 우리 출처에서 도는 위험의 크기.
6. **금액**: 콜백 글자 파싱, 선점 INSERT 의 `SELECT … total_amount`, PG 확정 금액 대조 뒤의 `pending` 남기기.
7. **PD-4·R-1**: `verifyWebhook(headers, body)` 의 모양이 3-E 의 서명 판정(보안 키·발송 시각 5분)을 시그니처 변경 없이 받을 수 있는지, 해석만 하는 3-D 구현이 「검증」이라는 이름으로 오해되지 않는지. → 독립 검토 뒤 구현을 3-E 로 미뤘다(14절 M-6).

## 14. 독립 검토 반영(2026-12-12)

검토(fable)의 각 항목을 코드(`파일:줄`)·토스 공식 문서·이 스펙의 해당 절로 다시 확인한 뒤 처분했다. 판정은 주 세션이 내렸다. **거부한 항목은 없다.** 조정한 곳은 처분 칸에 「조정」으로 적었다. 검토가 「확인함」으로 적은 것은 손대지 않았다. 줄 번호와 공식 문서는 이 작업에서 직접 연 것이다(토스 문서는 공개 문서를 받기만 했다).

| 항목 | 확인 | 처분 |
|---|---|---|
| I-1 창 검사(첫 판 2.2 3)가 선점 충돌 판정(6)보다 앞이다 — 9분 50초 승인이 결과 불명 502 로 끝난 뒤 10분 30초에 「다시 확인」하면 409 「장바구니에서 다시 주문해 주세요」가 되어 손님이 두 번 산다 | 만료는 `pending` 결제가 있는 주문을 건너뛴다(2.4 고르기 술어). 그래서 주문은 `payment_pending` 으로 남고 창만 닫힌다(스펙 안 논리, 확인). 첫 판 2.1 도 `!open` 을 `busy` 앞에 보았다 | 채택. 2.2 를 잠금 → 상태 → 금액 → 한도 → **살아 있는 결제**(같은 키·키 없음 → 조회, 창과 무관) → 창(새 선점에만) → 선점으로 바꿨다. 2.1 은 `busy` 를 `open` 앞에 본다. PD-13·15·22, P3D-7, P3D-12 에 「10분 지난 뒤 같은 키 → 조회 1회 → `paid`」, V23, 7절 위협 |
| I-2 공식 승인 오류 표 49개 가운데 14개만 분류했다 — `INVALID_STOPPED_CARD`·`INVALID_CARD_LOST_OR_STOLEN`·`FDS_ERROR` 등 일상적 거절이 「모르는 코드 → Unknown → 조회」로 가서 주문을 잠근다 | error-codes 를 다시 받아 셌다. `.md` 판은 API 별 표가 비어 있고, HTML 의 `__NEXT_DATA__` `apiSpec.core` 에서 `POST /v1/payments/confirm` 이 49개, `GET /v1/payments/{paymentKey}` 가 7개다(확인). 첫 판 2.3 은 승인 표 49개 가운데 13개와, 표 밖 멱등키 절의 `IDEMPOTENT_REQUEST_PROCESSING` 하나를 적었다(멱등키 절은 `authorization#멱등키-헤더`, 확인). 검토가 든 코드는 모두 승인 표에 있다 | 채택. 49개 전부를 `Declined` 37·`BadKey` 3·`Unknown` 9 로 2.3 표에 적었다. 조정: `CARD_PROCESSING_ERROR`(카드사 오류 — 결과를 모른다)·`UNAPPROVED_ORDER_ID`(뜻이 문서에 없다)는 `Unknown` 이다. `ALREADY_PROCESSING_REQUEST`·5xx 넷·표 밖 멱등키 코드를 `Unknown` 으로 명시했다. 조회 표 7개도 분류했다(404 둘 → `NotFound`). `BELOW_MINIMUM_AMOUNT` 는 확인됨, `BELOW_ZERO_AMOUNT` 는 승인 표 밖이다(9절 13). 9절 머리의 「사양 대조는 끝냈다」를 사실대로 고쳤고, 거절 4xx 뒤 조회 `status` 를 9절 14(CQ2 (나) — 사용자 몫)로 두었다. `INVALID_REQUEST`·`FORBIDDEN_REQUEST`·`NOT_FOUND_PAYMENT` 를 `Declined` 로 두는 근거를 2.3 에 적었다 — `payments_pg_key_key` 가 막는 것은 같은 키의 재승인뿐이고, 첫 키가 실제로 승인된 경우는 I-3 의 조회가 닫는다. P3D-2(49개 매개변수 시험), 12절 |
| I-3 PD-18 — 잘못 `failed` 로 내린 결제를 바로잡을 길이 없다 | V24 `payments_final`(`OLD.status <> 'pending'` 이면 status 고치기 거부)과 부분이 아닌 `payments_pg_key_key`(4절, 스펙 안) — `failed → approved` 도, 같은 키의 새 행도 막힌다 | 채택(권고 방식). `Declined` 도 조회 한 번으로 `DONE`·입금 대기가 아님을 본 뒤 `failed` 다. 조회가 `DONE` 이면 승인, 입금 대기면 `awaiting_deposit`, 조회 자체가 실패(`Unknown`·`BadKey`)하면 `pending`·502 다(2.2 8). 조정: `BadKey` 는 조회하지 않는다 — 인증 단계 거부는 승인 처리 전이고, 같은 키로 조회해도 인증에서 막혀 모든 키 오류가 주문을 `pending` 으로 잠근다. 남는 「`failed` 인데 PG 는 `DONE`」(조회까지 틀린 경우)은 3-E 대사가 띄운다(0.3, PD-18, 11절 새 행). P3D-10 갈래 넷, V21, 7절 위협 |
| I-4 6.3 이 `replaceState` 로 주소를 다 지워, 승인이 `paid` 까지 갔는데 응답 유실·새로고침이면 「결제 정보를 찾을 수 없습니다」 | 첫 판 6.3 은 키·주문번호·금액 셋을 지웠다. 첫 판 R-6 「승인 뒤에는 성공 화면이 주문번호를 보인다」는 응답이 닿을 때만 참이다 | 채택. 주소에 `?order=<주문번호>` 만 남긴다(결제 키·금액은 지운다 — 요청서 4.3 그대로). 승인 본문의 키·금액은 선택 칸(함께 있거나 함께 없다)이다. 키 없는 확인은 주인 술어 뒤, `pending` 결제가 있으면 저장된 키로 조회하고 없으면 409 「확인할 결제가 없습니다…」·호출 0 이다. 주문별 한도에 센다. 2.2 0·5, 3절, 6.3, R-6, P3D-12·21 |
| I-5 8.2 V2 변이가 Red 를 못 낸다 | 주문 행 잠금이 트랜잭션 1 을 줄 세우므로, 색인을 빼고 앱 검사만 남겨도 호출 1회다(스펙 안 논리). 색인만 빼면 `ON CONFLICT … WHERE …` 가 맞는 제약을 못 찾아 오류로 500 이 된다 — 엉뚱한 Red(42P10 추정 — 9절 2) | 채택. 변이를 짝으로 바꿨다 — V2a(주문 행 잠금과 앱 검사를 빼도 호출 1회 — 색인이 막는다, **Green 기대**), V2b(색인까지 빼고 선점을 평범한 INSERT 로 → 2회). 잠금 없이도 도는 P3D-11 ③(가짜 `confirm` 래치)을 더했다 |
| I-6 「cms 사이트는 토스 스크립트를 싣지 않는다」는 거짓 | 프런트 빌드는 하나이고 사이트 유형은 실행 중에 정해진다(`ShopRoute` — `App.tsx:98`, `VITE_` 사이트 변수 없음, 확인). 정적 `pay.html` 은 cms 배포에서도 열린다. html-sinks 는 `src/front/src` 만 본다(`tests/html-sinks.test.sh:149`, 확인) — `pay.html` 은 그 밖이고 `src/pay/main.ts` 는 안이다 | 채택. 정적 `<script>` 태그를 없앴다. 준비 GET 이 200 일 때만 `pay/main.ts` 가 상수 주소의 스크립트 하나를 만든다 — html-sinks 예외 한 줄(`pay/main.ts\|createElement(\|1`)이 필요하다. `onload` 전에는 단추가 꺼져 있다. PD-3(거부한 대안 뒤집음), 6.1·6.5, 7절, 8.3, P3D-21, P3D-22(cms 돌기에 `/pay.html` — 토스 요청 0), P3D-23 |
| I-7 결제창이 실제로 열리는지(CSP 출처·`frame-src 'none'`·PC `self`·`ANONYMOUS`)가 통째로 미실행 | 8.5·부록 A 「미확인」 — 공식 문서에 CSP 출처가 없다(확인) | 채택. 「운영에 내기 전 필수 조건」으로 CQ2 (나) 수동 실측 한 번(콘솔 CSP 위반 0, 성공 이동이 최상위 창, `ANONYMOUS`, 거절 뒤 조회)을 머리말·8.5·R-9·최종 보고 항목에 올렸다. 자동화할 수 없고 사용자 몫이다 |
| I-8 가상계좌로 재고를 오래 묶을 수 있다 | 공식 `validHours` 최대 2160시간(90일), `dueDate` 와 둘 중 하나(sdk/v2/js/payment.md·reference.md, 확인). 클라이언트 키는 공개 값이라 SDK 를 직접 부를 수 있다(PD-2) | 채택. R-9 운영 조건과 R-14 에 `awaiting_deposit` 을 넣었다. 3-E 입금 기한은 PG 의 `dueDate` 가 아니라 코어 상한으로 둔다고 0.3·11절·7절 위협에 적었다. 부록 A 에 행 하나 |
| M-1 만료와 상품 지우기(CASCADE)의 교착 | 상품 지우기는 상품 `FOR UPDATE`(`ProductsController.java:396`, 확인) 뒤 CASCADE 로 조합을 지운다 — 차례 보장이 없다. 3-C 주문 생성은 상품 `KEY SHARE` 를 먼저 잡는다(`CheckoutController.java:102-104`, 확인). 첫 판 2.5 「만료는 상품을 기다리지 않는다」는 맞지만, 같은 상품의 조합 둘에서 생기는 고리를 놓쳤다 | 채택(잡는 쪽). 만료가 `move` 뒤 상품 id 순 `FOR KEY SHARE` → 조합 id 순이다. PD-21, 2.4 SQL, 2.5, P3D-17 ③, V22, 9절 3 |
| M-2 `open` 이 잠금 문장의 출력이라 기다리기 전 시각일 수 있다 | 첫 판 2.2 1. 재평가는 행이 바뀌었을 때만이다(추정 — 9절 3) | 채택. 창은 잠금 뒤 별도 문장이다(2.2 6). 9절 3 에 실측. 준비 GET 은 잠금이 없어 그대로다 |
| M-3 9절 1 실측 보강, P3D-15 「20/20」 보장 | 첫 판 P3D-15 는 담은 줄까지 20/20 을 단언했다. 옛 세션이 지워진 뒤 끝나는 요청이 새 속성을 더하면 FK 로 실패할 수 있다(추정) | 채택. 두 경우(23503·무효화 직후 담기)를 9절 1 에 더했다. P3D-15 는 grant·장바구니 키 20/20 만 단언하고 담기 결과는 센다(8.4) |
| M-4 카드번호 가림 정규식이 넓다 | 주문번호 알파벳에 숫자 다섯(`3 4 6 7 9`)이 있다(2.1 1, 확인) — `20261212-3467934679` 꼴은 첫 판 `\d[\d \-]{10,}\d` 에 걸린다. 16진 키의 숫자 줄도 걸릴 수 있다 | 채택. `orderId`·`paymentKey`·`…Key` 칸을 빼고 숫자만 13~19자로 좁혔다(PD-20). P3D-3 픽스처에 주문번호·16진 키를 넣었다 |
| M-5 `BadKey` 가 「다른 카드로 다시 시도」 422 | 첫 판 2.2 8 표 — 키 거부는 손님 카드와 무관하다 | 채택. 503 「지금은 결제를 처리할 수 없습니다. 잠시 뒤 다시 시도해 주세요」 + ERROR 다(2.2 8, P3D-10) |
| M-6 `verifyWebhook` 구현은 3-E 로 | 첫 판 PD-4 는 본문 해석만 하는 구현을 3-D 에 두었다. 서명 판정에 필요한 보안 키·발송 시각이 3-D 에 없다(부록 A) | 채택. 메서드 이름은 두고 토스 구현은 `UnsupportedOperationException` 이다. 보안 키 파라미터·헤더 대소문자·`Optional` 의 뜻은 3-E 가 바꿀 수 있다. 3-D 는 부르지 않는다. PD-4, 0.2·0.3, 5절, P3D-2, R-1, 11·12절, Review Focus 7 |
| M-7 연결 확인에 전용 한도 | 메일 시험 발송은 `hourly.hit("mail-test:" + actor.id(), limits.mailTestPerHour())`(`MailController.java:300`, 기본 5 — `RateLimitProperties.java:12`, 확인) | 채택. `paymentVerifyPerHour` 기본 5, 키 `payment-verify:<actor id>`. `RateLimitProperties` 칸이 둘이 된다. PD-1·10·22, 2.6, R-11, 8.3, P3D-5 |
| M-8 9절 7(쿠키 `SameSite`)은 이미 되어 있다 | `Launcher.java:119` `"server.servlet.session.cookie.same-site", "lax"`(확인) | 채택. 9절 7 을 지우고 자리만 남겼다(다른 절이 번호로 가리킨다) |
| M-9 `String` 금액 칸에 JSON 숫자 토큰이 오면 지날 수 있다 | Jackson 이 숫자 토큰을 글자로 바꿔 받을 수 있다(추정 — 9절 6) | 채택. PD-14·P3D-8 의 「숫자 토큰은 422」를 고쳤다. 받는 값은 어느 쪽이든 정규식을 지난 정수 글자뿐이고, 단언은 9절 6 결과로 고정한다 |
| M-10 번호·문장 | P3D-24 가 P3D-20 과 21 사이에 있었다. R-14 에 `awaiting_deposit` 이 없었다. 모바일 카드사 앱 복귀가 빠졌다 | 채택. P3D-24 를 끝(「격리」)으로 옮겼다(번호는 그대로 — PD-26·10절이 가리킨다). R-14·2.4 에 `awaiting_deposit` 을 넣었다. 모바일 카드사 앱이 다른 브라우저로 돌아오면 세션이 없다는 한 줄을 R-6 에 넣었다 |
| 자체 정정(검토 밖) | 2.2 단계 번호가 바뀌었다(금액 3·창 6). 부록 B 의 멱등키 주소가 308 이동한다(확인) | 8.2 V1·V3 의 「2.2 n」을 맞췄다. 10절 변이 배정(Task 5 에 V2a·V2b·V21·V23, Task 6 에 V22)을 고쳤다. 9절 2 에 42P10 확인을 더했다. 부록 B 주소를 고쳤다 |

---

## 부록 A. 토스 공식 문서 대조(2026-12-12)

원문 73·50 은 2026-08-05 대조다. 공식 문서가 기준이다. 「확인」은 아래 URL 을 이 작업에서 읽은 것이다(WebFetch 요약을 거쳤다 — 웹훅 서명 범위·보안 키 두 곳은 좁은 질문으로 다시 읽어 문장을 확인했다).

| 항목 | 원문(73·50) | 공식(2026-12-12) | 이 스펙 |
|---|---|---|---|
| 승인 | `POST /v1/payments/confirm`, `paymentKey` ≤200·`orderId` 6~64·`amount` | 같음. `orderId` 는 영문·숫자·`-`·`_`·**`=`** | 주문번호는 그 안(차이 없음) |
| 인증 창 | 인증 후 10분, 넘기면 `EXPIRED` | 승인 절 「결제 인증이 유효한 10분 안에」, 그러나 `EXPIRED` 설명은 「결제 유효 시간 30분」(문서 안에서 어긋남) | 주문 생성 + 10분(R-19) |
| 오류 코드 | `EXPIRED_PAYMENT` 를 씀 | 승인 오류 표에 없음. **승인 오류 표는 49개, 조회 오류 표는 7개다**(독립 검토 반영 때 다시 셌다 — error-codes 의 `.md` 판은 API 별 표가 비어 있어 HTML 의 `__NEXT_DATA__` `apiSpec.core` 에서 셌다). `NOT_FOUND_PAYMENT_SESSION`(404) 「결제 시간이 만료되어…」, `BELOW_MINIMUM_AMOUNT`(400)은 승인 표에 있고 `BELOW_ZERO_AMOUNT` 는 전체 목록에만 있다. 멱등키 오류(`IDEMPOTENT_REQUEST_PROCESSING` 409·`INVALID_IDEMPOTENCY_KEY` 400)는 승인 표 밖 멱등키 절에 있다 | 2.3(49개 전부 분류) |
| 인증 | Basic `시크릿:`, BOM `77u/` | 같음 | PD-5 |
| 멱등키 | 모든 POST, ≤300, 15일, 400·409 | 같음 + 중복 판정은 「멱등키·API 키·URL·메서드」, 오류 응답 재생 여부는 적지 않음, 오류 뒤에는 원인 확인 후 재요청 | 승인 재시도 없음(R-8) |
| 조회 | `/v1/payments/{paymentKey}`·`/orders/{orderId}` | 같음. `/orders/{orderId}` 는 `test_gsk`·`live_gsk` 로 못 부름 | 결제 키 조회만 |
| 상태 | 대기·승인·실패로 접음 | 여덟 값(`READY`·`IN_PROGRESS`·`WAITING_FOR_DEPOSIT`·`DONE`·`CANCELED`·`PARTIAL_CANCELED`·`ABORTED`·`EXPIRED`) | PD-7 |
| `secret` | 칸 ≤200, 웹훅 대조 | Payment `secret` 최대 50, 가상계좌 입금·결제 상태 웹훅의 `secret` 과 같으면 정상 | 칸 ≤200(PD-17) |
| 웹훅 서명 | **없다** | **「토스페이먼츠가 지원하는 모든 웹훅 이벤트에는 서명 헤더가 있습니다.」** `tosspayments-webhook-signature`(`v1:<base64>` 여럿), HMAC SHA-256(대상 `{payload}:{transmission-time}`), 키는 보안 키 — 「API 개별 연동 키에만 발급돼요」. 발송 시각과 5분 넘게 차이 나면 처리하지 않기를 권함. `PAYMENT_STATUS_CHANGED` 예시에 `secret` 없음 | 3-E(R-16) |
| 웹훅 재전송 | 10초 안 200, 7회 1~4096분 | 같음. 이벤트 종류가 더 많다(`CUSTOMER_STATUS_CHANGED`·`BILLING_DELETED` 등) | 3-E |
| 키 종류 | `test_ck`/`test_sk` | 주문서형·결제창형 `gck`/`gsk`, API 개별 연동(결제창(구버전)) `ck`/`sk`, 세트가 아니거나 테스트·라이브 섞음 → `INVALID_API_KEY` | PD-2·8 |
| 결제 제품 | 결제위젯 | 「결제위젯」이 주문서형·결제창형으로 이름이 바뀜, 「통합결제창」이 결제창(구버전)으로 이름이 바뀜(폐기 표시 없음), 신규는 주문서형·결제창형 권장 | R-2 |
| SDK | (없음) | 스크립트 `https://js.tosspayments.com/v2/standard`, npm `@tosspayments/tosspayments-sdk`·`loadTossPayments`, `windowTarget` PC 기본 `iframe`·모바일 `self`(모바일 iframe 불가), successUrl 에 `paymentKey`·`orderId`·`amount`(+`paymentType`), failUrl 에 `code`·`message`·`orderId` | PD-3, 6절 |
| 최소 금액 | (없음) | 카드 100원, 계좌이체 200원, 가상계좌 1원, 휴대폰 300원 | R-4 |
| 가상계좌 기한 | (없음) | `validHours` 최대 2160시간(90일), `dueDate` 와 둘 중 하나(sdk/v2/js/payment·reference) | 3-E 입금 기한은 코어 상한(11절, I-8) |
| 취소 | `cancelReason` ≤200·`cancelAmount` | + 가상계좌는 `refundReceiveAccount` 필수, `cancelRequestId`(비동기) | 3-G |
| CSP | (없음) | **문서에 없음** | 9절 9(미확인) |
| 기본 주소 | `https://api.tosspayments.com` | network-requirements 「설정 파일에 `api.tosspayments.com`을 적어요」, TLS 1.2 이상 | PD-5 |

**미확인**: CSP 출처, `payment()` 에서 `TossPayments.ANONYMOUS`, PC `windowTarget: "self"` 의 실제 동작과 성공 이동이 최상위 창인지, 거절 4xx 뒤 조회의 `status`(9절 14), `UNAPPROVED_ORDER_ID` 의 뜻(표의 문구 「아직 승인되지 않은 주문번호」뿐), 문서용 테스트 키로 가상계좌·웹훅이 되는지(공식 테스트 환경 문서는 「테스트 결제내역 메뉴에서 입금처리」만 말한다 — 원문 GAP-03 과 맞는지 미확인).

## 부록 B. 읽은 공식 문서(2026-12-12)

- https://docs.tosspayments.com/reference — 코어 API(승인·취소·조회·Payment 객체·`status`·`secret`)
- https://docs.tosspayments.com/reference/using-api/authorization — Basic 인증
- https://docs.tosspayments.com/reference/using-api/authorization#멱등키-헤더 — 멱등키(옛 주소 `…/idempotency-key` 는 2026-12-12 에 이 주소로 308 이동한다)
- https://docs.tosspayments.com/reference/error-codes — 오류 코드(API 별 표는 HTML 의 `__NEXT_DATA__` `apiSpec.core` — 승인 49·조회 7)
- https://docs.tosspayments.com/reference/using-api/api-keys.md — 키 종류·세트·보안 키
- https://docs.tosspayments.com/reference/using-api/webhook-events.md — 웹훅 헤더·서명·본문
- https://docs.tosspayments.com/guides/v2/webhook.md — 웹훅 연결·재전송
- https://docs.tosspayments.com/reference/using-api/network-requirements.md — 도메인·TLS
- https://docs.tosspayments.com/sdk/v2/js — SDK 환경(요약)
- https://docs.tosspayments.com/sdk/v2/js/environment.md — 스크립트·npm
- https://docs.tosspayments.com/sdk/v2/js/payment.md — 결제창(구버전) `requestPayment`
- https://docs.tosspayments.com/sdk/v2/js/payment-window.md — 결제창형(위젯)
- https://docs.tosspayments.com/guides/v2/payment-widget.md — 연동 방식 선택
- https://docs.tosspayments.com/sdk/v2/error-codes.md — SDK·failUrl 오류 코드
- https://docs.tosspayments.com/guides/v2/get-started/environment.md — 테스트 환경
- https://docs.tosspayments.com/guides/v2/get-started/payment-methods — 결제수단별 최소 금액
- https://docs.tosspayments.com/llms.txt — 문서 목록(찾기용)
- 웹 검색 두 번(CSP·최소 금액) — 공식 CSP 문서를 찾지 못했다. 검색 결과의 개별 프로젝트 글은 근거로 쓰지 않았다.
