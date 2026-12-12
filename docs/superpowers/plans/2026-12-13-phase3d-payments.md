# Phase 3-D 결제 승인(FR-605~609·P-407~410·A-209) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** shop 사이트의 회원·비회원이 `payment_pending` 주문을 토스 결제창(카드)으로 결제한다. 금액은 서버가 정하고, 승인은 주문당 하나이며, 결과를 모르면 조회로 한 번 묻는다. 결제되지 않은 주문은 생성 10분 뒤 `payment_failed` 가 되고 재고가 돌아온다. 결제 키는 최고 관리자가 A-209 에서 넣는다.

**Architecture:**
- 마이그레이션은 `V24__payments.sql` 하나다(`payments`, 거부 트리거 셋, 색인 넷 — 스펙 4절 SQL 그대로). **새 의존성은 없다.** 토스 호출은 JDK `java.net.http.HttpClient` 다.
- 새 백엔드 코드는 `dev.ondolithj.commerce.payment` 의 여섯 파일이다(스펙 PD-1).
  - `PaymentGateway` — **public** 인터페이스(메서드 넷)와 중립 타입. 토스 이름이 없다
  - `TossGateway` — package-private 구현. 오류 49개 분류·상태 접기
  - `PaymentSettings` — **public** `@Component`. 설정 읽기·판정·어댑터 만들기. 3-C 의 `CheckoutController` 가 쓴다
  - `PaymentSettingsController` — A-209 셋
  - `PaymentController` — 결제 준비·승인, 원문 가림(`mask`)
  - `PaymentExpiry` — 결제대기 만료(`CartSweep` 꼴)
- 3-C 는 `commerce/order/CheckoutController` 하나를 고친다(503·0원 422·비회원 세션 옮기기와 grant).
- 코어에 닿는 곳은 `auth/RateLimitProperties` 칸 둘(`paymentOrder` 5, `paymentVerifyPerHour` 5)뿐이다. 코어는 commerce 를 import 하지 않는다.
- 가짜 PG 는 시험 소스 `src/test/java/fixture/payment/` 에만 있다. 시험 자원 `AutoConfiguration.imports` 로 들어가고 `@ConditionalOnBean(CommerceModule.class)` 로 shop 컨텍스트에만 생긴다(스펙 PD-26 — `fixture/guard/TestOnlyAllowance` 꼴).
- 프런트: 결제 문서는 Vite 둘째 입구 `src/front/pay.html` + `src/pay/main.ts`(React 없음)다. 성공·실패 화면은 storefront chunk, 「결제 설정」은 관리 `shop` chunk 다.

**Tech Stack:** Spring Boot 4.1.2, Java 25, Spring Security 7.1.2, Spring Session JDBC(4.1.1), PostgreSQL 18, Flyway(Boot 관리 판), Jackson 3(`tools.jackson`), JDK `HttpClient`·`com.sun.net.httpserver`(시험), springdoc 3.2.0(시험 전용), React 19.3.1, React Router 8.5.1, TanStack Query 5.107.1, Vite(기존 판), Vitest 5.1.0, Playwright 1.65.0. 판은 3-C 와 같고 바꾸지 않는다.

**Spec:** `docs/superpowers/specs/2026-12-13-phase3d-payments-design.md`(독립 검토 반영본 — 14절)
- 결정 PD-1~PD-26, 2절 동작(2.1 준비·2.2 승인·2.3 오류 49개·2.4 만료·2.5 잠금·2.6 A-209·2.7 3-C 고침), 3절 API, 4절 V24, 5절 어댑터, 6절 화면, 7절 대조표·위협, 8절 P3D-1~24·변이 V1~V23(24행)·바뀌는 기존 시험·불안정 위험·미실행, 9절 실측 1~14, 10절 Task 여덟
- 승인 전 해석 R-1~R-20, 13절 「최종 보고 항목」, 14절 검토 반영
- 결정 문서 `docs/decisions.md` 「Phase 3 커머스 — 기획 결정」(CQ1·CQ3·CQ7·CQ9·CQ10·CQ12·CQ13), 「Phase 3-C 구현 결과」·「Phase 3-C 독립 최종 검토」
- 원문(읽기만): `ondolith/docs/19-screen-io.md` P-407~410·A-209, `30-data-model.md` `payments`, `50-*`(PG), `86-*` 5.x, `internal/commerce/payment.go`·`toss.go`·`gateway.go`·`order.go`(`expireOne`)
- Task 에이전트는 실행 세션이 준 지침 파일(`.superpowers/sdd/2026-12-13-phase3d-payments/agent-brief.md`)과 ledger 를 먼저 읽는다.

**메모리 측정은 Phase 3 끝에 한 번 한다**(개요 6절). 이 계획에 측정 Task 는 없다.

## Global Constraints

이어받는 것(3-C 계획 Global Constraints 를 줄였다)
- 저장소는 PUBLIC 이다. 시험 값은 누가 봐도 시험 값이다.
  - 주소는 소문자 `*@ondolith.test`, 비밀번호는 `AuthFixture.PASSWORD`, 전화 `010-0000-0000`, 주소 「시험시 시험로 1」, 상품 「시험 상품」, 슬러그 `p3d-…`.
  - **결제 키는 `FAKE` 가 든 가짜 값만 쓴다**: 클라이언트 `test_ck_FAKE…`, 시크릿 `test_sk_FAKE…`, 결제 키 `tpay-FAKE-…`. 실제 토스 키(문서용 테스트 키 포함)를 코드·시험·문서·ledger·출력에 쓰지 않는다. 커밋 전 `git diff --cached | grep -nE '(test|live)_g?(ck|sk)_[0-9A-Za-z]{8,}' | grep -v FAKE` 가 비어야 한다(키 몸까지 본다 — 오류 문구·스펙의 접두사 글자 「test_ck_ 또는 …」는 걸리지 않는다).
  - 시크릿·결제 키 전체·카드 값·`Authorization`·응답 본문을 로그·예외 메시지·시험 출력에 찍지 않는다(결제 키는 앞 네 글자까지 — 스펙 5절).
- TDD 로 한다. Red 를 눈으로 본 뒤 구현한다. 단언 완화·skip 은 금지다. 바뀌는 기존 시험은 해석 1 의 표에 있는 것뿐이다. **표 밖의 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.**
- **시험 이름은 글자로 시작한다**(`P3D_…`·한글).
- 시험 범위
  - Task 는 자기 Step 이 적은 클래스·파일만 돌린다.
  - **경로를 더하거나 응답 코드를 바꾸는 백엔드 Task(3~5)는 그 커밋 안에서 `OpenApiFileTest` 를 고쳐 돌리고 `cd src/front && npm run gen:api` 로 `schema.d.ts` 를 다시 만든다**(스펙 10절).
  - 묶음 A1 끝(Task 3 Step 7)에서 A1 범위 클래스를 한 번 돈다. **백엔드 전체는 백엔드 마지막 Task(6) 끝에서 한 번만** 돈다. 프런트·E2E 전체는 Task 8 에서 한 번 돈다.
  - **변이는 계획의 「변이 번호 표」(스물네 행 — 스펙 8.2)에만 건다.** 문구·화면 게이트(막는 것은 서버)에는 걸지 않는다. 처음부터 Green 인 보안 시험은 그 변이로 Red 를 한 번 본다. **V2a 는 Green 이 기대다**(실행 기록에 적는다).
  - **변이 원복에 `git checkout <파일>`·`git restore` 를 쓰지 않는다.** 변이 전 사본을 스크래치에 두고 되돌린 뒤 `cmp`·`git diff --stat` 로 본다.
- 무거운 작업(빌드·Testcontainers·브라우저)은 한 번에 하나만, `nice -n 19` 로 돌린다.
- 시험 명령
  - 백엔드: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test -Dtest='<클래스,…>'`
  - 프런트: `cd src/front && nice -n 19 npx vitest run <경로…>`, 그다음 `npm run typecheck`
  - 셸: `bash tests/html-sinks.test.sh`
  - **E2E 는 jar 를 먼저 빌드한다**: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B -DskipTests package` 뒤 `cd src/front && nice -n 19 npx playwright test <spec>`
- 시험 postgres 는 `TestPostgres`(127.0.0.1)다. 시험 HTTP 는 `127.0.0.1` 로 보낸다. 선 시험의 `HttpServer` 는 `127.0.0.1:0` 에 띄운다.
- **시험 소스의 `dev.ondolithj.commerce` 아래에는 `@Component`·`@RestController`·`@Configuration` 을 두지 않는다**(shop 컨텍스트의 스캔이 닿는다). 가짜 PG 는 `fixture.payment` 다.
- 오류는 Problem Details 다. 422 칸 오류는 `errors{칸: 문구}` 이고 `detail` 은 `FieldErrors` 상수다. 403·404·409·422(문구)·502·503 은 `Refused(status, 상수)` 의 `detail` 이다 — 요청 값·PG `message` 를 문구에 섞지 않는다. **JSON 은 snake_case 다.**
- 처리기는 `@Transactional` 을 달지 않는다. 쓰기는 `TransactionTemplate` 안에서 한다. **PG 호출은 트랜잭션·DB 연결 밖이다**(스펙 PD-13).
- **돈**: 셈은 `long` 이다. 결제 행 금액은 선점 INSERT 가 `orders.total_amount` 를 옮긴다(Java 값이 아니다). commerce 소스에 `double`·`float` 낱말이 없다(3-C P3C-3 시험이 그대로 본다).
- Spring·Jackson·PostgreSQL·JDK 의 동작이 추정과 다르면(스펙 9절) context7(모자라면 공식 문서)로 확인하고 결과를 ledger 에 적는다. 기억으로 쓰지 않는다. 사용자 확인 전 항목(스펙 13절 최종 보고 항목)에 닿으면 멈춰 보고한다.
- **돌리지 않은 것을 돌린 것처럼 적지 않는다.** 다음은 이 계획 어디에서도 실행하지 않는다 — 결과 줄은 「미실행(CQ2 (나) — 사용자 몫)」이다(스펙 8.5).
  - 실제 토스 승인·조회·취소 왕복(바깥 망의 `api.tosspayments.com` 호출), 문서용 테스트 키 사용
  - 브라우저의 실제 결제창(실제 SDK·결제창 화면·`windowTarget: "self"` 이동·성공 이동이 최상위 창인지·`ANONYMOUS` 로 열림·실제 CSP 위반)
  - 거절 4xx 뒤 조회의 `status`(스펙 9절 14), 모바일 카드사 앱 복귀(R-6), 가상계좌·웹훅
  - 자동 시험은 가짜 어댑터·루프백 `HttpServer`·`page.route` 가짜 스크립트로만 돈다. 9절 9·10 은 공개 SDK 스크립트를 **읽기만** 한다(키 없음, 결제 호출 아님, 요청에 프로젝트 정보를 싣지 않는다).
- 작업 파일(빌드 출력·grep 결과·변이 사본·임시 시험·받은 SDK 스크립트)은 저장소 밖 스크래치에 두거나 끝나면 지운다.
- 커밋
  - 메시지는 Task 마다 적힌 `결제 N: …`(한국어)다. 커밋 전에 `bash scripts/check-public.sh <바뀐 파일>` 이 exit 0 이어야 한다. push 하지 않는다.
  - 트레일러는 실행 세션 지시가 우선한다.
  - Task 마다 커밋하고 ledger 에 한 줄을 남긴다: `Task N: complete (commit <hash>) — <돌린 클래스·통과 수>, 변이 <Red 수>/<건 수>, 실측 <있으면 한 줄>, Ruling <있으면 한 줄>`.
  - Task 보고는 15줄 이내다: 커밋 해시, 돌린 시험과 통과 수, 변이 결과 한 줄씩, 실측, 주 세션이 정할 것, 미실행.

3-D 에서 정한 것
- 경로. 응답 코드 집합은 OpenAPI 애너테이션에 그대로 적는다.

  | 메서드·경로 | 처리기 | 권한 | 성공 | 오류(OpenAPI 응답 코드 집합) | Task |
  |---|---|---|---|---|---|
  | `GET /api/admin/shop/payment` | `PaymentSettingsController.view` | `SETTINGS_UPDATE` | 200 `PaymentView` | 200·401·403·429 | 3 |
  | `POST /api/admin/shop/payment` | `PaymentSettingsController.save` | `SETTINGS_UPDATE` + 최고 관리자 + 재인증 | 204 | 204·400·401·403·422·429 | 3 |
  | `POST /api/admin/shop/payment/verify` | `PaymentSettingsController.verify` | `SETTINGS_UPDATE` | 200 `VerifyResult` | 200·401·403·409·429 | 3 |
  | `GET /api/shop/orders/{orderNo}/payment` | `PaymentController.start` | `@PublicApi` | 200 `PaymentStart` | 200·404·409·503 | 5 |
  | `POST /api/shop/payments/confirm` | `PaymentController.confirm` | `@PublicApi` | 200 `ConfirmResult` | 200·400·403·404·409·422·429·500·502·503 | 5 |
  | `GET /api/shop/checkout`(기존) | 그대로 | 그대로 | 그대로 | +503 | 4 |
  | `POST /api/shop/orders`(기존) | 그대로 | 그대로 | 그대로 | +503(422 설명에 「0원」) | 4 |

  - `OpenApiFileTest`(:71) 경로 목록(문자열 순)의 자리: `/api/admin/shop/payment`·`/api/admin/shop/payment/verify` 는 `/api/admin/shop/images/{id}/thumb` 뒤·`/api/admin/shop/policy` 앞. `/api/shop/orders/{orderNo}/payment`·`/api/shop/payments/confirm` 은 `/api/shop/orders` 뒤·`/api/shop/products` 앞(그 차례).
- 레코드(OpenAPI 스키마 이름 = 레코드 이름 — 기존 스키마와 겹치지 않음을 확인했다)
  - `PaymentSettingsController.PaymentView(String provider, String clientKey, boolean secretKeySet, @Schema(nullable = true) String mode, String state, boolean canManage)` — `provider` 는 `""`(사용 안 함)·`"toss"`, `clientKey` 는 없으면 `""`, `mode` 는 클라이언트 키 접두사 `"test"`·`"live"`·null, `state` 는 `"disabled"`·`"missing"`·`"unreadable"`·`"configured"`
  - `PaymentSettingsController.PaymentInput(String provider, String clientKey, String secretKey)` — `toString` 에 시크릿이 없다(`MailController.MailInput` 꼴)
  - `PaymentSettingsController.VerifyResult(String result)` — `"accepted"`·`"rejected"`·`"unreachable"`
  - `PaymentController.PaymentStart(String orderNo, String orderName, long amount, String clientKey, String successUrl, String failUrl)`
  - `PaymentController.ConfirmInput(String orderNo, @Schema(nullable = true) String paymentKey, @Schema(nullable = true) String amount)` — `toString` 은 결제 키 앞 네 글자만
  - `PaymentController.ConfirmResult(String orderNo, String status, long totalAmount)` — `status` 는 `"paid"`·`"awaiting_deposit"`
- 고정 문구(서버)
  - 503: `PaymentSettings.OFF` 「지금은 결제를 받지 않습니다」(주문서·주문 생성·준비·승인), `PaymentController.BAD_KEY` 「지금은 결제를 처리할 수 없습니다. 잠시 뒤 다시 시도해 주세요」(키 거부 — M-5)
  - 409: `DONE` 「이미 처리된 주문입니다」, `LATE` 「결제 시간이 지났습니다. 장바구니에서 다시 주문해 주세요」, `BUSY` 「결제를 확인하고 있습니다」(준비), `OTHER` 「다른 결제를 확인하고 있습니다」(승인), `NO_PAYMENT` 「확인할 결제가 없습니다. 결제를 다시 진행해 주세요」, `USED_KEY` 「이미 쓴 결제 정보입니다. 다시 결제해 주세요」, 연결 확인 미설정 `PaymentSettingsController.NOT_CONFIGURED` 「결제 설정을 먼저 저장하세요」
  - 422 `detail`: `MISMATCH` 「결제 정보가 주문과 맞지 않습니다」, `DECLINED` 「결제가 승인되지 않았습니다. 다른 카드로 다시 시도해 주세요」, 주문 생성 `CheckoutController.ZERO` 「결제 금액이 0원인 주문은 받을 수 없습니다」
  - 422 칸(`errors.*`): 해석 11
  - 502 `UNKNOWN` 「결제 결과를 확인하지 못했습니다. 잠시 뒤 「다시 확인」을 누르세요」(502 도 `Refused(BAD_GATEWAY, …)` 다)
  - 500 `RECORD` 「결제는 완료되었으나 처리 중 오류가 발생했습니다. 고객센터로 문의해 주세요」(원문 19 #6) — `IllegalStateException` 이 아니라 `Refused(INTERNAL_SERVER_ERROR, RECORD)` 다(문구가 응답에 나가야 한다 — 해석 3)
  - 404: `ApiErrors` 의 경로 형식 불량 404 와 같은 글자 「찾을 수 없습니다」(남의 주문·없는 주문·꼴이 아닌 번호가 같은 몸)
  - 로그(스펙 5절): WARN·ERROR 한 줄에 동작·HTTP 상태·코드·결제 키 앞 네 글자·주문 id. 금액 불일치 WARN 은 주문 id·두 금액. 시크릿·`Authorization`·본문·예외 메시지·URI 가 없다
- 상수·설정
  - `PaymentSettings.PROVIDER = "payment.provider"`, `CLIENT_KEY = "payment.client_key"`, `SECRET_KEY = "payment.secret_key"`(봉인 AAD = 키 이름), `KEYS = List.of(셋)`
  - `TossGateway.BASE = URI.create("https://api.tosspayments.com")`, 연결 시한 10초, `TIMEOUT = Duration.ofSeconds(30)`, `MAX_BODY = 1_048_576`, 리다이렉트 `NEVER`, `DECLINED`(37)·`BAD_KEY`(3) 글자 집합 — 스펙 2.3 표 글자 그대로
  - `PaymentController.ORDER_NO = "^[0-9]{8}-[34679ACDEFGHJKMNPQRTUVWXY]{10}$"`, `PAYMENT_KEY`: 1~200자 `[!-~]` 이고 `/ ? # % \` 없음, `AMOUNT = "^(0|[1-9][0-9]{0,9})$"`
  - `PaymentController.ORDER_GRANT = "ondolithj.order_grant"` — `CheckoutController.ORDER_GRANT` 와 같은 글자를 둔다(다른 패키지의 package-private — 3-C 해석 7 꼴). 값은 `ArrayList<UUID>`(최근 10개). P3D-14·15 가 둘이 맞음을 본다
  - 한도: `PaymentController.limiter = new RateLimiter(Clock.systemUTC(), Duration.ofMinutes(1), 10_000)`, 키 `"pay|" + orderId`, `limits.paymentOrder()`. 연결 확인은 `@Qualifier("hourlyLimiter")` 빈에 `"payment-verify:" + actor.id()`, `limits.paymentVerifyPerHour()`(`MailController.java:300` 꼴)
  - 설정 `ondolithj.rate-limit.payment-order`(5)·`ondolithj.rate-limit.payment-verify-per-hour`(5)
  - `PaymentExpiry`: 데몬 스레드 `payment-expiry`, `scheduleWithFixedDelay(this::sweep, 1, 1, TimeUnit.MINUTES)`, 한 번에 100건
  - 연결 확인 탐침 키 `"ondolithj-probe-" + 16 hex`(`SecureRandom`)
- 3-D 가 **하지 않는 것**: 스펙 0.3 그대로다 — 웹훅 경로·`webhook_events`·`verifyWebhook` 구현(이름만 — `UnsupportedOperationException`)·A-508 대사·입금 기한 만료·가상계좌 안내 화면(3-E), 비회원 주문 조회·주문 상세(3-F), `cancel` 의 첫 호출·`refunded_amount`(3-G), `return_id`(3-H), 메모리 측정.

## 스펙 해석(스펙이 침묵하거나 코드와 갈리는 곳 — 「Ruling 후보」는 사용자 확인 전)

1. **바뀌는 기존 시험**(스펙 8.3 — 단언 완화가 아니다). 결정 문서 「바뀐 기존 시험」에 옮긴다.

   | 시험 | 자리(확인) | 바꿈 | Task |
   |---|---|---|---|
   | `MigrationTest` | :77 판 목록, :274 마지막 판 | `"24"` 를 더함, `"24"`. 새 시험 「V24_…」(:854 V23 시험 뒤) | 1 |
   | `admin/SystemApiTest` | :61 판 목록 | `"24"` 를 더함 | 1 |
   | `auth/RateLimitProperties`(본 코드)·`auth/RateLimiterTest` | :104 `new RateLimitProperties(…)` 13개 인자 | 끝에 `5, 5`. 단언 그대로 | 3 |
   | `auth/AuthFixture` | :57-60 기본 인자 | `--ondolithj.rate-limit.payment-order=100000`·`--ondolithj.rate-limit.payment-verify-per-hour=100000` | 3 |
   | `auth/ReauthTargetsTest` | :39 `TARGETS`, :49 `NOT_TARGETS`, `call()` 표 | TARGETS `"POST /api/admin/shop/payment"`, NOT_TARGETS `"POST /api/admin/shop/payment/verify"`, `call()` 에 두 요청 | 3 |
   | `commerce/GatingTest` | — | 새 시험만(P3D-24 Task 3, P3D-20 cms 404 Task 5) | 3·5 |
   | `OpenApiFileTest` | :71 경로 목록, 응답 코드 | 경로 다섯(Task 3·5), 503 둘·주문 생성 422 설명(Task 4) | 3·4·5 |
   | `commerce/order/OrderApiTest`·`CheckoutApiTest`, `auth/RateLimitTest` | 각 클래스의 기동 뒤(`@BeforeAll`·기동 도우미) | `FakeGateway.configure(f)` 한 줄(결제 설정 세 행). 단언 그대로 | 4 |
   | `CheckoutApiTest` | :243 「P3C_20_질의는_넷이고_줄_수와_무관하다」 | 이름을 「P3C_20_질의는_다섯이고_줄_수와_무관하다」로, 결제 설정 문장의 `reads` 증분 1 을 더한다(9절 12 결과 — 설정 문장 둘이 한 `like` 에 겹치면 패턴을 가른다). 줄 수와 무관은 그대로 | 4 |
   | `OrderApiTest` | :948 「P3C_13_비회원_201_뒤_…」 | 단언 그대로(새 ID·키 남음·옛 ID 못 읽음) — 구현만 세션 옮기기 | 4 |
   | `tests/html-sinks.test.sh` | `EXCEPTIONS` 표 | `"pay/main.ts\|createElement(\|1\|결제 준비 GET 200 뒤 상수 주소 https://js.tosspayments.com/v2/standard 스크립트 하나만(3-D PD-3)"` 한 줄. 검사 함수·다른 행 그대로 | 7 |
   | 프런트 `CheckoutPage.test.tsx` | :140 「P3C_21_201_이면_접수_패널에_주문번호와_금액이고_결제_단추가_없다」 | 이름을 「P3C_21_201_이면_접수_패널에_주문번호와_금액과_결제하기_단추」로, :153 의 「결제 단추 0」을 「결제하기 하나」로(3-C R-19 를 3-D PD-24 가 바꿈) | 7 |
   | 프런트 `App.test.tsx`·`AdminLayout.test.tsx` | — | 새 시험만 | 7·8 |
   | `e2e/shop-checkout.spec.ts` | :13 유형 전환 뒤 | 재인증 + A-209 저장(가짜 키) 두 줄. 단언 그대로 | 8 |
   | `e2e/shop-storefront.spec.ts` | :112 cms 돌기 | 돌 경로에 `/checkout/success`(해석 13) | 8 |

   - 그대로 지나야 하는 것: `CartApiTest`·`CartMergeTest`·`ProductsApiTest`·`TermsApiTest`·`PolicyApiTest`·`OrderStatusTest`·`MoneyTest`(commerce 의 `double`·`float` 0 — 새 파일 포함)·`SiteTypeApiTest`·`LoginTest`·`MeTest`·`RolesApiTest`·`LauncherTest`·`GuardCheckTest`·`MailApiTest`, 프런트 `AdminGate.test`·`CartPage.test`.
2. **가짜 PG**(스펙 PD-26, 5절) — `src/test/java/fixture/payment/` 두 파일, 시험 자원 `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` 에 `fixture.payment.FakeGatewayConfig` 한 줄.
   - `@AutoConfiguration @ConditionalOnBean(CommerceModule.class) public class FakeGatewayConfig { @Bean PaymentGateway.Factory fakePaymentGateway() }` — 공장은 받은 시크릿을 `FakeGateway.SECRETS` 에 더하고 `new FakeGateway()` 를 돌려준다.
   - `public final class FakeGateway implements PaymentGateway` — 정적 상태(시험마다 `reset()`):
     - `public static final String CLIENT_KEY = "test_ck_FAKE00000000000000"`, `SECRET_KEY = "test_sk_FAKE00000000000000"`
     - `public static final AtomicInteger CONFIRMS, LOOKUPS, CANCELS, WEBHOOKS`, `public static final List<String> SECRETS`, `public static final List<List<Object>> CONFIRM_ARGS`(`[paymentKey, orderNo, amount, idempotencyKey]`), `public static final List<String> LOOKUP_KEYS`
     - `public static volatile BiFunction<String, Long, Outcome> onConfirm`(결제 키·금액 → 결과. 기본은 `done(key, orderNo, amount, APPROVED)`), `public static volatile Function<String, Outcome> onLookup`(기본 `new NotFound()`)
     - `public static volatile CountDownLatch hold`(null 이 아니면 `confirm` 이 `ENTERED.countDown()` 뒤 `hold.await(30s)`), `public static volatile CountDownLatch ENTERED`
     - `public static Outcome.Done done(String paymentKey, String orderNo, long amount, PgState state)` — `secret` 은 `"fake-secret-0001"`, `raw` 는 가짜 원문 JSON(`paymentKey`·`orderId`·`status`·`totalAmount`·`secret`·`card.number` `"4330000000000000"`·`lastTransactionKey` 16진)
     - `public static void configure(AuthFixture f) throws SQLException` — 앱의 `Seal` 빈으로 시크릿을 봉인해 `payment.*` 세 행을 UPSERT(`provider` = `toss`)
     - `verifyWebhook` 은 `WEBHOOKS` 만 세고 빈 값, `cancel` 은 `CANCELS` 만 세고 `new Unknown("fake")`
3. **승인 몸**(스펙 2.2 — `PaymentController` 의 `private static final String` 상수, 글자 그대로)
   - `LOCK_ORDER = "SELECT o.id, o.status, o.total_amount, o.order_no FROM orders o WHERE o.order_no = ? AND (o.user_id = ? OR (o.user_id IS NULL AND o.id = ANY(?::uuid[]))) FOR NO KEY UPDATE"` — `:me` 가 없으면 `null` 바인드
   - `LIVE = "SELECT id, payment_key FROM payments WHERE order_id = ? AND kind = 'order' AND status = 'pending'"`
   - `OPEN = "SELECT created_at > clock_timestamp() - interval '10 minutes' FROM orders WHERE id = ?"`(잠금 뒤 별도 문장 — M-2)
   - `CLAIM` — 스펙 2.2 7 글자 그대로(`ON CONFLICT (order_id) WHERE kind = 'order' AND status <> 'failed' DO NOTHING RETURNING id`). 23505 이고 제약이 `payments_pg_key_key` 면 409 `USED_KEY`(제약 이름은 `PSQLException.getServerErrorMessage().getConstraint()`)
   - 트랜잭션 2(PD-16): `LOCK_STATUS = "SELECT status FROM orders WHERE id = ? FOR NO KEY UPDATE"` → 목표 상태와 같으면 쓰지 않고 그 결과 → `FINISH = "UPDATE payments SET status = ?, raw_response = ?::jsonb, secret = ?, approved_at = CASE WHEN ? = 'approved' THEN now() END, updated_at = now() WHERE id = ? AND status = 'pending'"`(0행이면 실패 갈래) → `OrderStatus.move(jdbc, id, PAYMENT_PENDING, 목표)`(거짓이면 실패 갈래). 입금 대기·결과 불명은 `status = 'pending'` 그대로 원문만 쓴다(같은 문장).
   - 실패 갈래(트랜잭션 2 가 0행·거짓·DB 오류): 되돌리고 **트랜잭션 3** `RAW_ONLY = "UPDATE payments SET raw_response = ?::jsonb, updated_at = now() WHERE id = ? AND status = 'pending'"` 한 문장 → ERROR 한 줄(주문 id·SQLState) → 500 `RECORD`.
   - 판정은 두 정적 함수다(스펙 2.2 8 그대로, 시험은 API 로 본다): `static Verdict afterConfirm(Outcome confirm, Supplier<Outcome> lookup, String orderNo, long total)`, `static Verdict afterLookup(Outcome lookup, String orderNo, long total)`. `record Verdict(Kind kind, PgPayment payment, String code)`, `enum Kind { PAID, WAITING, FAILED, BAD_KEY, MISMATCH, UNKNOWN }`. `Kind → (결제·주문·응답)` 은 스펙 2.2 8 의 표 그대로다.
   - 서블릿은 클라이언트가 끊어도 처리 스레드가 끝까지 돈다고 추정한다(스펙 2.2 끝) — Task 5 Step 4 가 잰다.
4. **결제 준비**(스펙 2.1) — 질의 하나(2.1 2 글자, 첫 품목 이름·품목 수는 `order_items` 부질의 — `ORDER BY created_at, id LIMIT 1`). `order_name` 은 첫 이름 + (품목 수 > 1 이면 `" 외 " + (n − 1) + "건"`), UTF-16 100자를 넘으면 100자에서 자르되 99번째가 high surrogate 면 99자. 주소는 `MailLinks.base()` + `/checkout/success`·`/checkout/fail`. **세션을 만들지 않는다** — grant 는 `request.getSession(false)` 에서만 읽는다.
5. **세션 옮기기와 grant**(스펙 PD-12, 2.7) — `CheckoutController` 에 `private static void moveSession(HttpServletRequest request, UUID orderId)`. 비회원 커밋 뒤 `request.changeSessionId()` 자리다. 차례: `getSession(false)` 의 속성 이름·값을 모두 복사 → `invalidate()` → `getSession(true)` → 복사한 속성을 넣는다 → grant(`ArrayList<UUID>`, 앞 값 + 이 주문, 최근 10개)를 `ORDER_GRANT` 로 넣는다. 회원은 바꾸지 않는다. Task 1 실측 1 이 추정과 다르면(0행 갱신이 예외·되살림) **멈추고 보고한다** — PD-12 (나) 전환은 사용자 몫이다.
6. **3-C 고침 자리**(스펙 2.7)
   - 주문서 `view`: `owner == null` 이면 지금처럼 질의 없는 빈 응답. 그 뒤 맨 앞에서 `paymentSettings.state() != CONFIGURED` 면 503 `OFF`.
   - 주문 생성 `create`: `owner == null` 409 뒤·`Unverified` 앞에서 같은 판정 → 503(한도 셈 앞 — 세지 않는다).
   - 0원: `place` 의 `OVER_LIMIT` 검사 옆에서 `total == 0` 이면 422 `ZERO`(쓴 것 없음).
   - `CheckoutController` 생성자에 `PaymentSettings paymentSettings` 를 더한다(직접 생성하는 시험은 없다 — grep 확인).
7. **A-209**(스펙 PD-8·9·10·23, 2.6) — `PaymentSettingsController`. 차례는 `MailController.save`(:172-) 꼴: `reauth.require(request)` → `!actor.superuser()` 면 `operationLog.record(actor, SETTINGS_DENIED, null, "settings.update superuser_only", ip)` 뒤 403(문구는 `MailController.SUPERUSER_ONLY` 와 같은 글자 — 다른 패키지라 글자를 둔다) → 칸(해석 11, 모아서 `FieldErrors`) → 한 트랜잭션.
   - 저장: `provider` `""` 면 `payment.provider` 행을 지우고 `toss` 면 UPSERT. 클라이언트 키 `""` 면 행을 지우고 값이면 UPSERT. 시크릿 `""` 면 그대로, 값이면 `seal.seal(SECRET_KEY, v)` UPSERT(봉인 값은 늘 바뀐 것으로 센다). UPSERT 는 `SettingsController.UPSERT` 와 같은 글자(값이 바뀐 행만 `RETURNING key`), DELETE 는 `RETURNING key`. 바뀐 키 이름을 `,` 로 이어 `operationLog.recordInTx(actor, SETTINGS_UPDATE, null, <이름들>, ip)` — 값·길이가 없다. 바뀐 것이 없으면 기록하지 않는다.
   - GET: `paymentSettings.read()` 하나로 `PaymentView`. `can_manage = actor.superuser()`.
   - verify: `state != CONFIGURED` 면 409 `NOT_CONFIGURED` → 시간당 한도(넘으면 `ApiErrors.tooMany`) → `active().gateway().lookup(probe)` → `NotFound`→`accepted`, `BadKey`→`rejected`, 그 밖→`unreachable`. 늘 200.
8. **`PaymentSettings`**(public `@Component`) — 생성자 `PaymentSettings(JdbcClient jdbc, Seal seal, ObjectProvider<PaymentGateway.Factory> factories)`. 공장은 `factories.getIfAvailable(() -> TossGateway.FACTORY)`(`GuardCheck.Allowed` 꼴). 판정 차례는 스펙 PD-9: 결제사 없음 → `DISABLED`, 시크릿 행이 있는데 열 수 없음 → `UNREADABLE`, 키 하나라도 없음 → `MISSING`, 아니면 `CONFIGURED`. 어댑터는 요청마다 만든다(다음 요청부터 반영).
9. **원문 가림**(스펙 PD-20, M-4) — `PaymentController.mask(JsonMapper json, String raw) → String`: JSON 트리를 돌며 키 이름(소문자) `cardnumber`·`number`·`pan`·`cvc`·`cvv`·`expirydate`·`expyear`·`expmonth`·`secret` 의 값을 `"[가림]"` 으로, 키가 `orderid`·`paymentkey` 이거나 `key` 로 끝나는 칸 밖의 문자열 값에서 `(?<![0-9])[0-9]{13,19}(?![0-9])` 를 `[가림]` 으로. 파싱 실패면 `{"masked":"파싱 실패로 원문을 버렸습니다"}`. 200 이 아닌 응답의 원문은 처리기가 `{"code": <코드>}` 로 만든다.
10. **만료**(스펙 PD-21, 2.4) — `PaymentExpiry` 의 문장 상수는 2.4 SQL 글자 그대로(`PICK`·`LOCK`·`BUSY`·`LOCK_PRODUCTS`·`LOCK_VARIANTS`·`RESTORE`). `void sweep()` — 고른 id 마다 `tx.execute`, 예외는 `log.warn("결제대기 만료 실패: {}", e.getClass().getSimpleName())` 뒤 다음 건. 반환값 없음(시험은 DB 상태를 본다 — 스펙 8.4).
11. **Ruling 후보 — 칸 문구**(스펙이 글자를 정하지 않은 곳. 결정 문서에 옮긴다)
    1. 승인 422 칸: `errors.payment_key` 「결제 정보가 올바르지 않습니다」, `errors.amount` 「금액이 올바르지 않습니다」. 둘 중 하나만 오면 빠진 칸에 「필수입니다」.
    2. A-209 422 칸: `errors.provider` 「사용 안 함 또는 토스페이먼츠만 고를 수 있습니다」, 위젯 키(`_gck_`·`_gsk_`)는 해당 칸에 스펙 글자 「결제창(구버전)·API 개별 연동 키(…_ck_…/…_sk_…)를 넣으세요」, 그 밖의 꼴 오류는 `errors.client_key` 「test_ck_ 또는 live_ck_ 로 시작하는 200자 이하 키를 넣으세요」·`errors.secret_key` 「test_sk_ 또는 live_sk_ 로 시작하는 200자 이하 키를 넣으세요」, 섞임은 `errors.secret_key` 「클라이언트 키와 시크릿 키의 test/live 가 다릅니다」, 열 수 없는 시크릿 + 빈 칸은 `errors.secret_key` 스펙 글자 「저장된 시크릿 키를 열 수 없습니다. 다시 입력하세요」.
    3. 클라이언트 키 빈 칸은 그 행을 지운다(상태 `missing`). 시크릿 빈 칸은 「그대로」(스펙).
    4. **cms 방문자가 `/pay.html` 을 직접 열면 `/api/shop/` 글자가 든 `pay` 입구 JS 를 받는다**(토스 스크립트는 받지 않는다 — 준비 GET 404). 3-B 「cms 방문자는 쇼핑몰 표지가 든 JS 를 받지 않는다」의 예외다. 그래서 스펙 P3D-22 의 「cms 돌기에 `/pay.html`」을 따로 된 시험으로 옮겼다(해석 13). 결정 문서·최종 보고에 올린다(사용자 확인 전)
12. **프런트 경로**(스펙 6절)
    - `App.tsx` 의 `/checkout`(:102) 뒤에 `/checkout/success` → `<ShopRoute screen="paySuccess" />`, `/checkout/fail` → `<ShopRoute screen="payFail" />`.
    - `features/storefront/index.tsx` `SCREENS` 에 `paySuccess: PaymentResult, payFail: PaymentFail`(둘 다 `PaymentResult.tsx` 에서 내보낸다 — 돌아오는 화면 한 파일).
    - `AdminLayout.tsx:36` 경로 형에 `"shop/payment"`, `:57`(약관) 앞에 `{ path: "shop/payment", name: "결제 설정", perm: "settings.update", menu: true, shop: true, element: <ShopScreen screen="payment" /> }`. `features/admin/shop/index.tsx` `SCREENS` 에 `payment: PaymentPage`. 자리는 약관 앞이다(3-C Ruling 28 — 상품·카테고리가 마지막 둘이어야 `AdminGate.test` 가 그대로다).
    - 쿼리 키: `["shop", "admin", "payment"]`. 결제 준비는 `pay.html` 의 `fetch` 라 TanStack Query 밖이다.
    - `pay.html` 마크업 id: `h1#pay-title` 「결제」, `#order-name`, `#amount`, `button#pay`(처음 `disabled`) 「결제하기」, `#alert`(`role="alert"`), `a[href="/cart"]` 「장바구니로」.
    - `src/pay/main.ts` 는 `export async function boot(): Promise<void>` 를 내보내고 모듈 끝에서 한 번 부른다(`#pay` 가 없으면 아무것도 하지 않는다 — 시험이 가져올 때). 상수 `TOSS_SDK = "https://js.tosspayments.com/v2/standard"`.
13. **E2E**(스펙 P3D-22) — A-209 저장은 `adminPost(page, "/api/admin/reauth", 204, { password: ADMIN_PASSWORD })` 뒤 `adminPost(page, "/api/admin/shop/payment", 204, { provider: "toss", client_key: "test_ck_FAKE…", secret_key: "test_sk_FAKE…" })`. 토스 스크립트는 `page.route("https://js.tosspayments.com/v2/standard", r => r.fulfill({ contentType: "application/javascript", body: <가짜 TossPayments — 받은 인자를 window 에 남김> }))`. **cms 의 `/pay.html` 확인은 `shop-storefront.spec` 의 cms 돌기에 넣지 않는다** — `pay` 입구 JS 에 `/api/shop/` 글자가 있어 그 시험의 `hasStorefront` 판정(`stack.ts:222`)이 쇼핑몰 표지로 센다. `shop-payment.spec` 에 따로 둔다(스펙 P3D-22 의 cms `/pay.html` 확인과 같은 단언).

## 스펙의 자리 가정 정정(코드에서 확인)

| 가정 | 실제 | 이 계획 |
|---|---|---|
| 스펙 10절 「Task 1 은 9절 1~3·8, Task 2 는 4~6」 | 실행 세션 지시(2026-12-12): 백엔드 실측은 첫 Task 에 모은다 | Task 1 이 9절 1(저장소 수준)·2·3·4·5·6·8 을 잰다. 1 의 HTTP 20회는 Task 4(P3D-15), 4 의 「서블릿 끊김」은 Task 5(래치가 있어야 한다), 12 는 Task 4(주문서 질의 수가 바뀌는 곳), 9~11 은 Task 7 이다 |
| 스펙 PD-12 의 grant 이름을 결제 처리기가 읽는다 | `CheckoutController` 는 package-private 클래스(`commerce.order`) | 같은 글자를 두 곳에 둔다(해석 「상수·설정」). P3D-14·15 가 맞물림을 본다 |
| 스펙 PD-26 「`fixture.payment`」 | 시험 픽스처는 `src/test/java/fixture/<이름>/`(패키지 `fixture.guard` — `TestOnlyAllowance.java`, 확인) | `src/test/java/fixture/payment/`(패키지 `fixture.payment`) |
| 스펙 PD-9 「주문서 질의 넷 → 다섯」 | `CheckoutApiTest:243` 은 문장 글자 `like` 로 센다. 결제 설정 문장(`… FROM settings WHERE key IN ('payment.…`)과 배송 설정 문장이 한 패턴에 함께 걸릴 수 있다 | Task 4 가 9절 12 로 보고 패턴을 가른다(해석 1 표) |
| 스펙 P3D-22 「cms 돌기에 `/pay.html`」 | `shop-storefront.spec` cms 돌기는 받은 모든 JS 에 쇼핑몰 표지가 0 이어야 한다(`stack.ts:222` — `/api/shop/` 포함) | cms `/pay.html` 확인은 `shop-payment.spec` 의 따로 된 시험(해석 13) |
| 스펙 2.2 「500 원문 19 #6 문구」 | 3-C 의 500 은 `IllegalStateException`(문구가 응답에 나가지 않는다 — `ApiErrors.unexpected`) | 결제 기록 실패 500 은 `Refused(INTERNAL_SERVER_ERROR, RECORD)` — 손님이 문의할 근거 문구가 응답에 있어야 한다(해석 「고정 문구」) |

## Review Focus

완료 기준 시험이 직접 다루지 않지만, 사람이 쓰다가 부딪힐 입력이다. 각 시험은 소유 Task 에 넣었다.

1. **같은 주문을 두 탭에서 「결제하기」를 눌러 둘 다 결제창을 끝까지 지난다.** 먼저 온 승인이 `paid` 로 만든 뒤, 둘째 탭의 승인(다른 키)은 PG 를 부르지 않고 200 `paid` 다 — 둘째 카드는 승인되지 않아 돈이 빠지지 않는다.
   - → Task 5 `PaymentApiTest` 「paid_주문에_다른_키로_승인하면_호출_없이_200_paid」
2. **결제창에서 「취소」(또는 거절) 뒤 실패 화면의 「다시 결제하기」로 같은 주문을 다시 결제한다.** `failed` 결제만 있는 주문의 준비는 200 이고, 새 키의 승인은 성공한다.
   - → Task 5 「failed_결제만_있으면_준비는_200_이고_새_키로_승인된다」, Task 7 `PaymentResult.test` 「실패_화면의_다시_결제하기는_pay_html_주문번호로」
3. **합계가 정확히 20억 원인 주문을 결제한다.** 금액 글자 `"2000000000"`(10자리)이 정규식을 지나고, `confirm` 이 받은 금액이 2,000,000,000 이다.
   - → Task 5 「합계_20억_주문의_승인은_금액_글자_열_자리를_받는다」
4. **결제 키에 `=`·`_`·`-` 가 들어 있다**(토스가 정하는 글자). 422 가 아니고, 조회는 그 키를 경로 한 조각으로 인코딩해 보낸다.
   - → Task 2 `TossGatewayTest` 「결제_키의_등호_밑줄_하이픈은_경로_조각으로_인코딩된다」, Task 5 「결제_키에_등호_밑줄_하이픈이_있어도_지난다」
5. **관리자가 키를 고친 뒤 저장하지 않고 「연결 확인」을 누른다.** 확인은 저장된 키로 한다는 것이 화면에 보이고, 요청 본문이 없다(폼 값을 보내지 않는다).
   - → Task 8 `PaymentPage.test` 「연결_확인은_저장된_키로_한다는_문구이고_요청_본문이_없다」

---

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리**
  - `git status` 가 깨끗하다.
  - `git branch --show-current` 는 `feat/phase3d-payments` 다(이 계획 커밋 위). rebase·reset 하지 않는다.
- [ ] **Step 2: 번호·의존성**
  - `ls src/back/src/main/resources/db/migration | sort -V | tail -1` 이 `V23__orders.sql` 이다. 이 PR 이 `V24__payments.sql` 하나를 더한다.
  - `git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 은 PR 끝까지 비어 있어야 한다.
- [ ] **Step 3: 기준값** — 결정 문서의 숫자를 쓴다(「Phase 3-C 구현 결과」 시험 표·묶음 표, 「Phase 3-C 독립 최종 검토」 수정 패스 줄). 다시 재지 않는다.
  - 시험: 셸 355, 백엔드 1,424(102 클래스), 프런트 1,007(80 파일), E2E 89
  - 묶음 크기: `index` 318.82 kB, `useSave` 2.86 kB, `AdminGate` 97.93 kB, `shop` 32.20 kB, `storefront` 19.34 kB

---

## 백엔드 — 묶음 A1(Task 1~3)

### Task 1: V24·실측·원문 가림 (스펙 PD-17~20, 4절, 9절 1~6·8, P3D-1·3, 해석 9)

**Files:**
- Create
  - `src/back/src/main/resources/db/migration/V24__payments.sql`(스펙 4절 SQL 그대로)
  - `src/back/src/main/java/dev/ondolithj/commerce/payment/PaymentController.java`(package-private `final class` — 이 Task 는 `mask` 와 가림 상수만. 처리기는 Task 5)
  - 시험: `src/back/src/test/java/dev/ondolithj/commerce/payment/PaymentMaskTest.java`
  - 임시(Step 2 뒤 지운다): `src/back/src/test/java/dev/ondolithj/commerce/payment/Measure3dTest.java`
- Modify 시험: `MigrationTest`(:77·:274, :854 뒤), `admin/SystemApiTest:61`

**Interfaces:**
- Consumes: `AuthFixture.startShop`·`db()`·`sql`·`awaitLockWaiters`, `MigrationTest` 의 `rows`·`exec`·`violates` 도우미(「V23_…」 꼴), V23 의 `commerce_refuse_change()`
- Produces
  - V24 의 표·제약 이름(스펙 4절): `payments_order_fkey`·`payments_kind_check`·`payments_status_check`·`payments_pg_check`·`payments_payment_key_check`·`payments_amount_check`·`payments_secret_check`·`payments_approved_at_check`, 색인 `payments_order_live_key`·`payments_pg_key_key`·`payments_order_idx`·`order_items_order_idx`·`orders_status_created_idx`·`orders_user_idx`, 트리거 `payments_no_delete`·`payments_no_update_cols`·`payments_final`
  - `static String PaymentController.mask(JsonMapper json, String raw)`(해석 9), `static final String MASKED = "[가림]"`, `static final String UNPARSED = "{\"masked\":\"파싱 실패로 원문을 버렸습니다\"}"`
  - ledger 의 실측 결과(스펙 9절 1~6·8)

- [ ] **Step 1: V24 — 실패하는 시험 → 구현 → Green**
  - `MigrationTest` 「V24_결제_표의_제약과_트리거와_색인이_스펙_그대로다」 — 스펙 P3D-1 목록 전부. 시드는 SQL(회원·상품·조합·주문 행 — 「V23_…」 꼴). 23514 갈래 일곱(칸마다 제약 이름까지), 23505 갈래(살아 있는 둘 — `pending`+`pending`·`pending`+`approved`, 같은 `(pg, payment_key)`)와 지나는 것(`failed` 둘·`failed`+`pending`), 결제 있는 주문 DELETE 는 P0001(V23 트리거), 트리거 P0001 갈래(결제 DELETE, 정해진 칸 일곱을 하나씩 같은 값 SET, `approved → failed`·`failed → pending`·`failed → approved`·끝난 결제의 `raw_response`), 지나는 것(`pending → approved`+`approved_at`, `pending → failed`, `pending` 의 원문·`secret`, 끝난 결제의 `updated_at` 만), `information_schema.columns` 로 칼럼 집합이 4절 그대로(카드 칸 없음), `pg_indexes` 로 색인 넷과 부분 유니크 술어. 판 목록·마지막 판 `"24"`, `admin/SystemApiTest` 판 목록.
  - Red: `-Dtest='MigrationTest,SystemApiTest'` — V24 가 없다. V24 를 넣고 같은 명령이 Green. 기존 「V23_…」 등 무수정 통과.
- [ ] **Step 2: 실측(스펙 9절 1~6·8) — 임시 시험 `Measure3dTest`**(`startShop` + `connection-init-sql=SET lock_timeout = '20s'`, 원시 연결 `f.db()` 둘·셋, 항목마다 시험 메서드 하나. 결과는 단언이 아니라 출력으로 본다. 출력에 키·세션 ID 전체를 찍지 않는다)
  1. 세션 옮기기(저장소 수준): `f.ctx.getBean(JdbcIndexedSessionRepository.class)`(빈 이름·형은 context7 로 확인). (ㄱ) 세션 `s` 에 `ondolithj.cart_key` 를 넣어 저장 → `findById` 로 판 `A` 를 쥔다(동시 요청의 메모리) → `deleteById(s)`(무효화) → `A` 의 마지막 접근 시각만 바꿔 `save(A)`: 예외 없이 0행 갱신인가, `spring_session` 에 그 ID 행이 되살아나지 않는가. (ㄴ) 같은 꼴에서 `A` 에 **새 속성**을 넣어 `save(A)`: 예외 형·SQLState(23503 추정)·되살림 여부(M-3). (ㄷ) `ArrayList<UUID>` 속성이 저장·읽기를 지나 같은 값인가(grant 직렬화).
  2. `CLAIM`(해석 3)을 원시 연결로: 살아 있는 결제가 있는 주문에 같은 문장 → 0행, 같은 `(pg, payment_key)` 만 겹침 → 23505 `payments_pg_key_key`, 둘 다 겹침 → 0행. 그리고 `CREATE TEMP TABLE p2 (LIKE payments INCLUDING ALL)` 에서 `payments_order_live_key` 에 해당하는 색인을 지운 뒤 같은 `ON CONFLICT` → SQLState(42P10 추정 — V2b 가 평범한 INSERT 로 바꾸는 까닭).
  3. 잠금: c1 이 `payment_failed` 로 UPDATE(커밋 전) → c2 의 `SELECT id FROM orders WHERE id = ? AND status = 'payment_pending' FOR NO KEY UPDATE` 가 기다린 뒤 0행인가(재평가). c1 이 주문 행 `FOR NO KEY UPDATE` 를 쥔 같은 트랜잭션에서 `payments` INSERT(FK 검사)가 바로 끝나는가. `payments_final` 이 같은 값 SET 에 발화하고 `updated_at` 만은 지나는가. **(M-2)** c1 이 주문 행을 `FOR NO KEY UPDATE` 로 쥐고 3초 뒤 **고치지 않고** 커밋, 그동안 c2 가 `SELECT clock_timestamp() FROM orders WHERE id = ? FOR NO KEY UPDATE` 로 기다림(`awaitLockWaiters(1)`) — c2 가 받은 시각이 기다리기 전인가 뒤인가, 같은 트랜잭션의 다음 문장 `SELECT clock_timestamp()` 와 몇 초 차이인가. **(M-1)** 조합 둘(A1 < A2, 같은 상품): c1 이 상품 `FOR UPDATE` → A2 `FOR UPDATE`, c2 가 상품 `FOR KEY SHARE` 로 기다리는가. 상품 `KEY SHARE` 없이 c2 가 `A1, A2` 차례로 `FOR NO KEY UPDATE`(A2 에서 기다림) 뒤 c1 이 A1 `FOR UPDATE` → 40P01 이 어느 쪽인가(다섯 번).
  4. JDK `HttpClient`(앱 없이): `HttpServer` 가 머리를 늦게 주면 `HttpRequest.timeout(1s)` 이 `HttpTimeoutException` 인가, 머리는 바로 주고 본문을 천천히 흘리면 `ofInputStream` 의 `readNBytes` 가 시한에 끊기는가(아니면 남은 시간을 본문 읽기에 따로 건다 — Task 2 가 따른다). `Authorization` 머리를 직접 넣을 수 있는가, `followRedirects(NEVER)` 면 302 를 그대로 주는가, `http://127.0.0.1` 에서 기본 판(HTTP/2 시도)이 `HttpServer` 와 문제 없는가(아니면 `HTTP_1_1` 고정을 Ruling 으로).
  5. `com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)` 이 시험 클래스패스(JDK 25)에서 뜨는가.
  6. Jackson 3: 앱 `JsonMapper` 빈으로 `Map.of("paymentKey", "k", "orderId", "o", "amount", 1)` 의 직렬화 키가 그대로인가. `record R(String orderNo, String paymentKey, String amount)` 로 `{"amount":1000}`·`{"amount":1000.0}`·`{"amount":1e3}`·`{"amount":"1000"}` 을 읽으면 각각 무엇인가(글자 강제·예외 형) — Task 5 의 P3D-8 단언이 이 결과를 고정한다.
  8. `Seal`: `seal("payment.secret_key", v)` 를 `open("mail.password", …)` 으로 열면 빈 값인가.
  - 결과를 ledger 의 Task 1 줄 아래 「실측」 들여쓴 줄로 적는다(항목 번호·실제 값·추정과 같은가). **추정과 다르면** 스펙 9절 머리 문장대로 그 결정의 처분을 다시 정한다. **1(ㄱ)이 예외·되살림이거나, 2 가 부분 유니크를 고르지 않거나, 3 의 M-1 에서 `KEY SHARE` 가 `FOR UPDATE` 를 기다리게 하지 않으면 멈춰 보고한다**(1 은 PD-12 (나) — 사용자 몫).
  - `Measure3dTest.java` 를 지우고 `git status` 에 남지 않음을 본다.
- [ ] **Step 3: 실패하는 시험** — `PaymentMaskTest`(앱 없이, `JsonMapper.builder().build()`)
  - 「P3D_3_카드_키_아홉은_대소문자와_중첩과_배열_안에서도_가린다」 — `cardNumber`·`NUMBER`·`Pan`·`cvc`·`CVV`·`expiryDate`·`expYear`·`expMonth`·`secret`, 깊이 셋·배열 원소
  - 「P3D_3_다른_칸의_숫자_13자리와_19자리_연속은_가리고_12자리와_20자리는_그대로」 — 문자열 `"메모 1234567890123 끝"` → `"메모 [가림] 끝"` 등
  - 「P3D_3_주문번호와_키_칸은_숫자가_많아도_그대로」 — `orderId` `"20261212-3467934679"`, `paymentKey` `"tpay-FAKE-1234567890123456"`, `lastTransactionKey` `"B7103F2049988134567890123C77C043"`, `status` `"DONE"`
  - 「P3D_3_파싱_실패는_대체_글자」 — `"not json"` → `UNPARSED`
- [ ] **Step 4: Red** — `-Dtest='PaymentMaskTest'`. Expected: `PaymentController`·`mask` 가 없어 컴파일 실패.
- [ ] **Step 5: 구현 → Green** — 해석 9. 같은 명령 + `MigrationTest,SystemApiTest,MoneyTest`. Expected: 실패 0(`MoneyTest` 의 `double`·`float` 0 이 새 파일에도 선다).
- [ ] **Step 6: 변이**(하나씩, 되돌린 뒤 `cmp`)
  - V13 V24 의 `payments_final` 줄 빼기 → 「V24_…」 Red(`approved → failed` 지남)
  - V15 `mask` 가 원문을 그대로 돌려준다 → 「P3D_3_카드_키_아홉…」 Red
- [ ] **Step 7: 커밋** `결제 1: V24 결제 표(주문당 살아 있는 결제 하나·결제 키 하나·금액 범위·승인 시각 짝, 지우기·정해진 칸·끝난 결제 고치기 거부 트리거, 색인 넷), 결제 원문 가림(카드 키 아홉·주문번호와 키 칸을 뺀 숫자 13~19자)` + ledger 줄(실측 줄 포함)

### Task 2: PG 어댑터 — `PaymentGateway`·`TossGateway` (스펙 PD-2·4~7, 2.3, 5절, P3D-2, Review Focus 4)

**Files:**
- Create
  - `src/back/src/main/java/dev/ondolithj/commerce/payment/PaymentGateway.java`(public)
  - `src/back/src/main/java/dev/ondolithj/commerce/payment/TossGateway.java`(package-private `final class`)
  - 시험: `commerce/payment/TossGatewayTest.java`

**Interfaces:**
- Consumes: Task 1 실측 4·5·6(시한·리다이렉트·HTTP 판·직렬화)
- Produces
  - `public interface PaymentGateway` — 스펙 5절 글자 그대로: `Outcome confirm(String paymentKey, String orderNo, long amount, String idempotencyKey)`, `Outcome cancel(String paymentKey, String reason, Long amount, String idempotencyKey)`, `Outcome lookup(String paymentKey)`, `Optional<WebhookEvent> verifyWebhook(Map<String, String> headers, byte[] body)`, `interface Factory { PaymentGateway create(String secretKey); }`, `enum PgState { APPROVED, WAITING, FAILED, CANCELLED, PENDING }`, `record PgPayment(String paymentKey, String orderNo, PgState state, long totalAmount, String secret, String raw)`(`toString` 은 `secret`·`raw` 를 싣지 않고 결제 키는 앞 네 글자), `sealed interface Outcome` 과 `record Done(PgPayment payment)`·`Declined(String code)`·`BadKey(String code)`·`NotFound()`·`Unknown(String reason)`, `record WebhookEvent(String eventKey, String type, String orderNo, String paymentKey, String secret)`(`toString` 에 `secret` 없음)
  - `TossGateway(HttpClient http, URI base, Duration timeout, String secret)`, `static final HttpClient HTTP`, `BASE`·`TIMEOUT`·`MAX_BODY`, `static final PaymentGateway.Factory FACTORY = s -> new TossGateway(HTTP, BASE, TIMEOUT, s)`, `static PgState state(String status)`(PD-7), `static final Set<String> DECLINED`·`BAD_KEY`

- [ ] **Step 1: 실패하는 시험** — `TossGatewayTest`(앱 없이. `@BeforeEach` 에 `HttpServer` 를 `127.0.0.1:0` 에 띄우고 받은 요청(메서드·경로·머리·본문)을 남긴다. 응답은 시험마다 정한다. `@AfterEach` 에 `stop(0)`. 시한 1초를 주입한다)
  - 「P3D_2_승인은_Basic_콜론_멱등키_JSON_본문을_보낸다」 — `Authorization` = `"Basic " + base64("test_sk_FAKE00000000000000:")`(`77u/` 로 시작하지 않음), `Content-Type: application/json`, `Idempotency-Key` = 넘긴 값, `POST /v1/payments/confirm`, 본문 키 `paymentKey`·`orderId`·`amount`(숫자)
  - 「P3D_2_조회는_경로_인코딩된_키로_GET_하고_멱등키가_없다」, 「P3D_2_취소는_cancelReason_과_멱등키이고_금액_null_이면_칸이_없다」
  - Review Focus 4 「결제_키의_등호_밑줄_하이픈은_경로_조각으로_인코딩된다」 — 키 `tpay-FAKE_a=b` → 서버가 받은 원시 경로가 그 조각의 인코딩
  - 「P3D_2_verifyWebhook_은_UnsupportedOperationException」(M-6)
  - 「P3D_2_승인_오류_49개는_스펙_2_3_표의_분류다」 — `@ParameterizedTest @CsvSource` 49행(`HTTP,코드,분류` — 스펙 2.3 표 글자 그대로. `Declined` 37·`BadKey` 3·`Unknown` 9). `Declined`·`BadKey` 는 `code()` 가 그 코드, `Unknown` 의 `reason` 은 HTTP 상태와 코드뿐
  - 「P3D_2_조회_오류_7개와_표_밖은_스펙_2_3_대로」 — 401 `UNAUTHORIZED_KEY`·403 `INCORRECT_BASIC_AUTH_FORMAT`·400 `INVALID_API_KEY` → `BadKey`, 404 `NOT_FOUND_PAYMENT`·`NOT_FOUND` → `NotFound`, 400 `NOT_SUPPORTED_MONTHLY_INSTALLMENT_PLAN_BELOW_AMOUNT`·403 `FORBIDDEN_CONSECUTIVE_REQUEST`·500 → `Unknown`
  - 「P3D_2_표_밖_코드와_409_멱등_처리중과_3xx_5xx_는_Unknown」 — 409 `IDEMPOTENT_REQUEST_PROCESSING`, 400 `SOMETHING_NEW`, 302, 503
  - 「P3D_2_상태_여덟과_모르는_값의_접기」 — PD-7 표 + `"WHATEVER"` → `PENDING`
  - 「P3D_2_200_본문은_Done_이고_raw_는_원문_그대로」 — 가짜 원문의 `paymentKey`·`orderId`·`status`·`totalAmount`·`secret`
  - 「P3D_2_머리를_늦게_주면_Unknown」, 「P3D_2_본문을_천천히_흘리면_Unknown」(서버 지연은 시한의 세 배 — 스펙 8.4), 「P3D_2_1MiB_더하기_1바이트는_Unknown_이고_정확히_1MiB_는_해석」, 「P3D_2_200_인데_JSON_이_아니면_Unknown」
  - 「P3D_2_toString_과_Outcome_글자와_잡은_출력에_시크릿과_결제_키_전체가_없다」 — `@ExtendWith(OutputCaptureExtension.class)`, 결과 불명·키 거부 갈래의 로그 줄 포함
- [ ] **Step 2: Red** — `-Dtest='TossGatewayTest'`. Expected: 클래스 없음(컴파일 실패).
- [ ] **Step 3: 구현 → Green** — 스펙 PD-5·2.3. 응답 본문은 `BodyHandlers.ofInputStream()` 에 `readNBytes(MAX_BODY + 1)`, Task 1 실측 4 의 결과대로 본문 읽기 시한을 지킨다. 요청 본문은 `Map` 을 `JsonMapper` 로, 응답은 `JsonNode` 트리로 읽는다(앱 SNAKE_CASE 를 피한다 — 이 클래스 안의 `JsonMapper.builder().build()`). 분류 차례: 3xx·5xx → `Unknown`, 4xx 에서 `BAD_KEY` → `BadKey`, (승인) `DECLINED` → `Declined`, (조회) 404 → `NotFound`, 그 밖 → `Unknown`. 예외 메시지·URI 를 로그에 쓰지 않는다. 같은 명령. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩)
  - V4 `state("WAITING_FOR_DEPOSIT")` 를 `APPROVED` 로 → 「P3D_2_상태_여덟…」 Red
  - V5 Basic 에서 `":"` 빼기 → 「P3D_2_승인은_Basic…」 Red
  - V6 `TossGateway.toString` 에 시크릿 → 「P3D_2_toString_과…」 Red
- [ ] **Step 5: 커밋** `결제 2: PG 어댑터 인터페이스(승인·취소·조회·웹훅 검증 — 웹훅은 이름만)와 토스 구현(JDK HttpClient, Basic·멱등키·30초·1 MiB, 승인 오류 49개를 거절 37·키 거부 3·불명 9 로, 조회 오류 7개, 상태 여덟 접기)` + ledger 줄

### Task 3: 결제 설정 — `PaymentSettings`·A-209·가짜 공장 (스펙 PD-8~10·23·26, 2.6, P3D-4·5·24, 해석 2·7·8·11, Review Focus 5 서버 쪽)

**Files:**
- Create
  - `src/back/src/main/java/dev/ondolithj/commerce/payment/PaymentSettings.java`(public `@Component`)
  - `src/back/src/main/java/dev/ondolithj/commerce/payment/PaymentSettingsController.java`(package-private)
  - `src/back/src/test/java/fixture/payment/FakeGateway.java`·`FakeGatewayConfig.java`(해석 2)
  - 시험: `commerce/payment/PaymentSettingsApiTest.java`
- Modify
  - `src/back/src/main/java/dev/ondolithj/auth/RateLimitProperties.java` — 끝에 `@DefaultValue("5") int paymentOrder, @DefaultValue("5") int paymentVerifyPerHour`. 클래스 주석에 「결제 둘은 3-D PD-22·PD-10 — 승인 주문별 분당, 연결 확인 관리자별 시간당」 한 구절
  - `src/back/src/test/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` — `fixture.payment.FakeGatewayConfig` 한 줄
  - 시험: `auth/AuthFixture.java:57-60`, `auth/RateLimiterTest.java:104`, `auth/ReauthTargetsTest`, `commerce/GatingTest`, `OpenApiFileTest`
- 생성 파일: `src/front/openapi.json`·`src/front/src/shared/api/schema.d.ts`

**Interfaces:**
- Consumes: Task 2 의 `PaymentGateway`·`Factory`·`Outcome`·`TossGateway.FACTORY`, `Seal.seal`·`open`, `Reauth.require`, `OperationLog.record`·`recordInTx`, `@Qualifier("hourlyLimiter") RateLimiter`, `ApiErrors.tooMany`, `MailController` 꼴(`:172-`), `AuthFixture.user`·`loginAs`
- Produces
  - `public final class PaymentSettings`: `PROVIDER`·`CLIENT_KEY`·`SECRET_KEY`·`KEYS`·`OFF`, `public enum State { DISABLED, MISSING, UNREADABLE, CONFIGURED; public String code() }`(소문자), `public static State state(Map<String, String> values, Seal seal)`, `public Map<String, String> read()`(문장 하나), `public State state()`, `public record Active(PaymentGateway gateway, String clientKey)`, `public Optional<Active> active()` — Task 4·5 가 쓴다
  - 「3-D 에서 정한 것」의 `PaymentView`·`PaymentInput`·`VerifyResult`, `NOT_CONFIGURED`
  - `RateLimitProperties.paymentOrder()`·`paymentVerifyPerHour()` — Task 5 가 쓴다
  - `fixture.payment.FakeGateway`(해석 2) — Task 4~6 이 쓴다

- [ ] **Step 1: 실패하는 시험**
  - `PaymentSettingsApiTest`(`startShop`. `@BeforeEach` `FakeGateway.reset()`, `@AfterEach` `DELETE FROM settings WHERE key LIKE 'payment.%'`. superuser·운영자(`settings.update` 만)는 `f.user` + `f.loginAs`)
    - 「P3D_4_기본은_disabled_이고_시크릿이_없다」
    - 「P3D_4_최고_관리자가_재인증_뒤_저장하면_204_이고_시크릿은_봉인되며_다시_보이지_않는다」 — 행이 `v1:` 로 시작하고 `Seal.open` 이 같은 값, GET 에 시크릿 글자 0회, `secret_key_set` 참, `mode` `"test"`, `state` `"configured"`
    - 「P3D_4_시크릿_빈_칸은_봉인_값을_그대로_둔다」, 「P3D_4_사용_안_함으로_바꿔도_키_행이_남는다」, 「P3D_4_클라이언트_키_빈_칸은_행을_지우고_missing」(해석 11-3)
    - 「P3D_4_운영자는_403_이고_settings_denied_한_행」, 「P3D_4_재인증이_없으면_403_재인증_형식」, 「P3D_4_CSRF_없으면_403」
    - 「P3D_4_422_칸들」 — 위젯 키 둘(`test_gck_FAKE…`·`test_gsk_FAKE…`), 접두사 없음, 공백·`\u0000`, 201자, 테스트·라이브 섞음(입력끼리·저장된 시크릿과), 결제사 `paypal`, 열 수 없는 시크릿(봉인 키를 바꾼 값을 SQL 로) + 빈 칸 — 해석 11-2 의 문구
    - 「P3D_4_기록은_같은_트랜잭션이고_요약은_바뀐_키_이름뿐이며_기록이_실패하면_저장도_되돌린다」 — 요약 `payment.provider,payment.client_key,payment.secret_key` 꼴(값·길이 없음). 시험 트리거 `BEFORE INSERT ON operation_logs … WHEN (NEW.action = 'settings.update')` → 500·설정 그대로, `finally` 에서 지움(3-C P3C-18 꼴)
    - 「P3D_5_연결_확인은_저장된_시크릿으로_탐침_키를_조회한다」 — `FakeGateway.SECRETS` 마지막이 저장 값, `LOOKUP_KEYS` 가 `ondolithj-probe-` + 16 hex
    - 「P3D_5_조회_결과가_NotFound_BadKey_Unknown_이면_accepted_rejected_unreachable」, 「P3D_5_미설정은_409」, 「P3D_5_운영자도_200」
    - 「P3D_5_같은_관리자의_셋째_확인은_429_이고_다른_관리자는_따로다」 — 기동 인자 `--ondolithj.rate-limit.payment-verify-per-hour=2`(따로 기동하는 중첩 클래스 — 3-C `RateLimitTest` 꼴), 셋째 `lookup` 증분 0
  - `ReauthTargetsTest` — 해석 1 의 두 행. 기존 「모든_관리자_POST_는_둘_중_하나에_있다」 꼴이 새 경로로 Red
  - `GatingTest` 「P3D_24_본_소스의_PaymentGateway_구현은_TossGateway_하나이고_공장_빈이_없다」 — `src/main/java` 의 `.java` 에서 `implements PaymentGateway` 가 `TossGateway.java` 한 곳, `@Bean` 이 있는 파일에 `PaymentGateway.Factory` 0회, `src/main` 아래에 `fixture` 폴더 0
  - `OpenApiFileTest` — 경로 둘(`/api/admin/shop/payment`·`/verify`), 스키마 `PaymentView`·`PaymentInput`·`VerifyResult` 칸 snake_case, 응답 코드 집합, **`openapi.json` 에 `example` 이 없는 새 스키마**(키 모양 값이 문서에 실리지 않게 — 스펙 3절)
- [ ] **Step 2: Red** — `-Dtest='PaymentSettingsApiTest,ReauthTargetsTest,GatingTest,OpenApiFileTest'`. Expected: 경로 404, 미분류 경로, OpenAPI 경로 없음. `P3D_24_…` 는 컴파일되면 처음부터 Green 일 수 있다(본 소스에 공장 빈이 없다 — 회귀 방지).
- [ ] **Step 3: 구현 → Green** — 해석 7·8·11. `AuthFixture` 두 인자, `RateLimiterTest:104` 두 인자. 같은 명령 + `RateLimiterTest,RateLimitTest,MailApiTest,GuardCheckTest`, `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 4: 변이** — V11 저장의 `actor.superuser()` 검사 빼기 → 「P3D_4_운영자는_403…」 Red(403 자리 204)
- [ ] **Step 5: 커밋** `결제 3: 결제 설정(사용 안 함·키 없음·열 수 없음·사용 중 판정 한 곳, 시크릿 봉인·다시 보이지 않음, 최고 관리자 + 재인증 저장과 같은 트랜잭션 기록, 연결 확인 — 저장된 키로 탐침 조회·관리자별 시간당 5회), 시험 전용 가짜 PG 공장` + ledger 줄
- [ ] **Step 6: 실측 결과 대조** — ledger 의 Task 1 실측 줄 가운데 Task 1~3 시험이 고정한 것(2·3 의 트리거·4·5·8)에 「시험 <이름>이 고정」을 덧붙인다.
- [ ] **Step 7: (묶음 A1 끝) A1 범위 시험** — `-Dtest='MigrationTest,SystemApiTest,PaymentMaskTest,TossGatewayTest,PaymentSettingsApiTest,ReauthTargetsTest,RateLimiterTest,RateLimitTest,GatingTest,OpenApiFileTest,MoneyTest'`. Expected: 실패 0. 숫자를 ledger 에 적는다.

## 백엔드 — 묶음 A2(Task 4~6)

### Task 4: 3-C 고침 — 503·0원·세션 옮기기와 grant (스펙 2.7, PD-9·12, R-4·R-5, P3D-6(주문서·주문 생성)·15, 9절 1(HTTP)·12, 해석 5·6)

**Files:**
- Modify
  - `src/back/src/main/java/dev/ondolithj/commerce/order/CheckoutController.java` — `view`(:177-)·`create`(:205-)·`place` 의 `OVER_LIMIT` 옆·:236-238 의 `changeSessionId`, 생성자, 상수 `ZERO`·`ORDER_GRANT`
  - 시험: `commerce/order/OrderApiTest`·`CheckoutApiTest`·`auth/RateLimitTest`(설정 픽스처 — 해석 1), `OpenApiFileTest`
- Create 시험: `commerce/payment/PaymentApiTest.java`(이 Task 는 P3D-6 의 두 경로와 P3D-15)
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 3 의 `PaymentSettings.state()`·`State.CONFIGURED`·`OFF`, `FakeGateway.configure`, Task 1 실측 1(ㄱ)(ㄴ)(ㄷ), 3-C 의 `CartLines.owner`·`EMPTY`·`OVER_LIMIT`
- Produces
  - `CheckoutController.ZERO`, `static final String ORDER_GRANT = "ondolithj.order_grant"`, `private static void moveSession(HttpServletRequest request, UUID orderId)`(해석 5)
  - 비회원 주문 뒤 세션 속성 `ondolithj.order_grant`(`ArrayList<UUID>`, 최근 10개) — Task 5 가 읽는다

- [ ] **Step 1: 실패하는 시험**
  - `PaymentApiTest`(`startShop` + `connection-init-sql=SET lock_timeout = '20s'` + `pg_stat_statements`. `@BeforeEach` `site.type` 을 `shop` 으로·`FakeGateway.reset()`·`FakeGateway.configure(f)`, `@AfterEach` `TRUNCATE orders, order_items, order_agreements, payments, terms, carts, products, categories CASCADE` 와 `DELETE FROM settings WHERE key LIKE 'payment.%' OR key LIKE 'shipping.%'`. 상품·장바구니·주문 도우미는 `OrderApiTest` 꼴)
    - P3D-6 「P3D_6_사용_안_함_키_없음_열_수_없음이면_주인_있는_주문서와_주문_생성이_503_이고_쓴_것이_없다」 — 세 상태를 SQL 로(열 수 없음은 봉인 키를 바꾼 값), 문구 `OFF`, 주문 행 0
    - 「P3D_6_키_없는_익명의_주문서는_여전히_질의_없는_빈_응답」, 「P3D_6_저장_뒤_다음_요청부터_200_과_201」
    - P3D-15 「P3D_15_비회원_201_뒤_새_SESSION_에_장바구니_키와_grant_가_있고_옛_ID_로는_못_읽는다」 — **새 응답 쿠키의 세션 ID 로 `spring_session` 행을 찾고**(3-C 「P3C_13_…」 꼴), 그 행의 `spring_session_attributes` 에 `ondolithj.order_grant`·`ondolithj.cart_key` 가 있다. 속성 이름만으로 찾지 않는다 — `changeSessionId()`(V12)는 같은 `PRIMARY_ID` 아래 속성을 남기므로 이름만 보면 Green 으로 지난다. 이 Task 에는 결제 준비가 없다 — Task 5 가 HTTP 로 다시 본다
    - 「P3D_15_같은_세션으로_주문_생성과_담기를_함께_보내기_20회」(`@Timeout(180)`) — 스펙 P3D-15 그대로. **단언은 회마다 새 응답 쿠키의 세션 행(위와 같은 찾기)에 grant·장바구니 키가 있음(20/20)과 옛 ID 행이 되살아나지 않음**이고, 함께 보낸 담기의 결과(204·오류 코드)와 담은 줄의 행방은 세어서 출력한다(M-3)
    - 「P3D_15_합계_0원_주문은_422_이고_쓴_것이_없다」 — 0원 상품 + 배송비 0, 문구 `ZERO`
    - 「P3D_15_회원_주문은_세션을_바꾸지_않는다」, 「P3D_15_grant_는_최근_10개다」(같은 세션 비회원 주문 열하나)
  - `CheckoutApiTest` — 해석 1 의 질의 수 시험(9절 12 를 먼저 보고 패턴을 정한다)
  - `OpenApiFileTest` — 두 기존 경로의 503, 주문 생성 422 설명에 「0원」
- [ ] **Step 2: Red** — `-Dtest='PaymentApiTest,CheckoutApiTest'`. Expected: 503 자리 200·201, grant 행 없음, 0원 201.
- [ ] **Step 3: 구현 → Green** — 해석 5·6. 구현 뒤 `OrderApiTest,RateLimitTest` 를 픽스처 없이 한 번 돌려 503 으로 깨짐을 본다(해석 1 의 까닭을 실행으로 확인). 그다음 `FakeGateway.configure(f)` 한 줄을 넣고 같은 명령 + `OrderApiTest,RateLimitTest,CartApiTest,CartMergeTest,OpenApiFileTest`, `gen:api`·`typecheck`. Expected: 실패 0. 기존 단언은 무수정이고 `OrderApiTest` 「P3C_13_비회원_201_뒤_…」 도 무수정 통과.
- [ ] **Step 4: 실측(스펙 9절 1 HTTP·12)** — 「P3D_15_…20회」의 출력(담기 결과 분포)을 ledger 에 적는다. 임시 메서드 하나(커밋하지 않고 결과를 적은 뒤 지운다): 비회원 주문 201 직후, **옛 쿠키**로 담기를 보내면 새 세션이 생기는가·장바구니 키를 잃는가(M-3 (ㄴ)). 9절 12 의 결과(어느 `like` 에 겹쳤나)도 적는다. 추정과 다르면 해석 5 의 「멈추고 보고」를 따른다.
- [ ] **Step 5: 변이**(하나씩)
  - V9 주문 생성의 결제 설정 판정 빼기 → 「P3D_6_사용_안_함…」 Red(503 자리 201)
  - V12 `moveSession` 을 `request.changeSessionId()` + grant 넣기로 되돌리기 → 「P3D_15_…20회」 Red — **확률적**이다. 20회 가운데 grant 를 잃은 횟수를 ledger 에 적는다(3-C 실측은 19/20)
  - V18 0원 422 빼기 → 「P3D_15_합계_0원…」 Red(201)
- [ ] **Step 6: 커밋** `결제 4: 결제 사용 안 함·키 없음·열 수 없음이면 주문서와 주문 생성 503, 합계 0원 주문 422, 비회원 주문 뒤 새 세션으로 옮기고 주문 접근 grant(최근 10개)` + ledger 줄

### Task 5: ▶ 결제 준비·승인 (스펙 PD-11·13~16·22·25, 2.1·2.2·2.3, P3D-6(준비·승인)·7~14·18·19·20, 9절 4(서블릿), 해석 3·4·11, Review Focus 1~4)

**Files:**
- Modify
  - `commerce/payment/PaymentController.java`(`@RestController` — 준비·승인·판정·기록)
  - 시험: `commerce/payment/PaymentApiTest`, `commerce/GatingTest`, `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 1 의 `mask`·V24 제약 이름, Task 2 의 `Outcome`·`PgPayment`·`PgState`, Task 3 의 `PaymentSettings.active()`·`OFF`·`RateLimitProperties.paymentOrder()`, Task 4 의 grant 속성, `OrderStatus.move`·`PAYMENT_PENDING`·`PAID`·`AWAITING_DEPOSIT`, `MailLinks.base()`, `FakeGateway`, `AuthFixture.awaitLockWaiters`, `OutputCaptureExtension`
- Produces
  - 「3-D 에서 정한 것」의 `PaymentStart`·`ConfirmInput`·`ConfirmResult`, 문구 상수, `ORDER_NO`·`PAYMENT_KEY`·`AMOUNT`·`ORDER_GRANT`, `final RateLimiter limiter`
  - `PaymentStart start(@PathVariable String orderNo, @AuthenticationPrincipal Actor actor, HttpServletRequest request)` — 스펙 2.1
  - `ResponseEntity<?> confirm(@RequestBody ConfirmInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request)` — 스펙 2.2 0~9, 해석 3
  - `static Verdict afterConfirm(…)`·`afterLookup(…)`(해석 3)
  - 생성자 `PaymentController(JdbcClient jdbc, JsonMapper json, TransactionTemplate tx, PaymentSettings settings, MailLinks links, RateLimitProperties limits)`

- [ ] **Step 1: 실패하는 시험** — `PaymentApiTest` 에 더한다(`@ExtendWith(OutputCaptureExtension.class)` 는 누설 시험만). 10분 지난 주문은 `created_at` 을 과거로 넣은 SQL 행이다(고칠 수 없는 칸 — V23). 회원·비회원 주문은 API 로 만든다(grant 가 생긴다)
  - P3D-6 「P3D_6_세_상태에서_준비와_승인도_503_이고_결제_행이_없다」
  - P3D-7 「P3D_7_회원_비회원_준비는_200_이고_금액은_합계_주소는_site_url」, 「P3D_7_order_name_은_첫_이름_외_N건이고_100자에서_자른다」(200자 이름), 「P3D_7_남의_주문_grant_없는_비회원_주문_없는_번호_꼴_아닌_번호는_같은_404_몸」, 「P3D_7_paid_는_409_창_지남은_409」, 「P3D_7_pending_결제가_있으면_10분이_지나도_결제를_확인하고_있습니다」(I-1), 「P3D_7_응답에_SESSION_쿠키가_없고_질의_수가_상수다」
  - 불안정 위험(1분 주기 만료): 「P3D_7_paid_는_409_창_지남은_409」의 창 지남 주문은 주기 회차가 먼저 `payment_failed` 로 바꾸면 준비의 문구가 `LATE` 가 아니라 `DONE` 이 된다(스펙 2.1 3). 그래서 준비 GET 동안 원시 연결이 그 주문 행을 `FOR SHARE` 로 쥔다 — 준비는 잠그지 않는 읽기라 지나고, 만료의 `FOR NO KEY UPDATE` 는 그 행에서 기다린다. 단언은 `LATE` 그대로다. 승인 쪽(P3D-9)은 `payment_failed` 도 409 `LATE`·호출 0·행 0 이라 흔들리지 않는다
  - P3D-8 「P3D_8_콜백_금액이_합계_더하기_1_빼기_1_이면_422_이고_호출_0_행_0」, 「P3D_8_금액_글자_1000_0_더하기1000_1e3_은_422」, 「P3D_8_JSON_숫자_토큰은_<Task 1 실측 6 의 결과>」(`1000.0`·`1e3`·합계와 같은 정수 — 결과를 이름과 단언으로 고정한다), 「P3D_8_키만_금액만_보내면_422_이고_호출_0」, 「P3D_8_본문의_status_total_amount_는_무시」
  - P3D-9 「P3D_9_생성_9분_59초_주문은_호출_1회_10분_1초는_409_호출_0_행_0」
  - P3D-10 「P3D_10_DONE_이면_paid_approved_approved_at_secret_원문_가림」, 「P3D_10_WAITING_FOR_DEPOSIT_이면_awaiting_deposit_결제_pending」, 「P3D_10_ABORTED_는_failed_422」, 「P3D_10_승인인데_주문번호나_금액이_다르면_502_pending」, 「P3D_10_승인_뒤_같은_요청은_200_같은_결과_호출_늘지_않음」
    - `Declined`(I-3): 「P3D_10_Declined_는_조회를_한_번_부르고_NotFound_ABORTED_IN_PROGRESS_면_failed_422_재고_그대로」, 「P3D_10_Declined_뒤_새_키로_다시_승인하면_paid」, 「P3D_10_Declined_인데_조회가_DONE_이면_paid」, 「P3D_10_Declined_인데_조회가_WAITING_이면_awaiting_deposit」, 「P3D_10_Declined_인데_조회가_Unknown_이면_502_pending」
    - 「P3D_10_BadKey_는_조회_없이_failed_503_ERROR_한_줄」(M-5)
  - P3D-11(②, `@Timeout(60)`) 「P3D_11_주문_행을_쥔_동안_같은_키_승인_둘은_confirm_1회」·「P3D_11_다른_키_승인_둘은_confirm_1회_하나는_409」 — 원시 연결 `FOR NO KEY UPDATE` → `postAsync` 둘 → `awaitLockWaiters(2)` → 커밋. 「P3D_11_실패한_결제_키를_다시_보내면_409_호출_0」. **③** 「P3D_11_첫_confirm_을_붙잡은_동안_둘째_요청은_confirm_을_부르지_않는다」 — `FakeGateway.hold`·`ENTERED` 로 첫 요청의 `confirm` 안에서 붙잡고(선점은 커밋됨), 같은 키 둘째 → 조회만, 다른 키 둘째 → 409 를 끝까지 받은 뒤 `finally` 에서 놓는다. `CONFIRMS` 1, 살아 있는 결제 하나
  - P3D-12 「P3D_12_Unknown_뒤_조회가_DONE_이면_paid」, 「P3D_12_Unknown_뒤_조회가_IN_PROGRESS_NotFound_Unknown_다른_주문번호면_502_pending_준비_409」, 「P3D_12_같은_키로_다시_보내면_confirm_은_그대로이고_조회만_한_번_더」, 「P3D_12_다른_키는_409」, **「P3D_12_10분이_지난_뒤_같은_키로_다시_보내면_조회_1회로_paid」**(I-1), **「P3D_12_키_없는_확인은_저장된_키로_조회해_paid_이고_10분이_지나도_같다」**, 「P3D_12_키_없는_확인에_살아_있는_결제가_없으면_409_호출_0」, 「P3D_12_키_없는_확인은_paid_면_호출_없이_200_이고_남의_주문은_404」(I-4)
  - P3D-13 「P3D_13_기록이_실패하면_500_문구이고_결제는_pending_원문이_남으며_출력에_키_전체_이메일_카드_값이_없다」 — 시험 트리거 `BEFORE UPDATE ON payments FOR EACH ROW WHEN (NEW.status = 'approved') EXECUTE FUNCTION …RAISE`, `finally` 에서 지움
  - P3D-14 「P3D_14_비회원_A_의_주문을_B_세션_익명_회원_C_가_준비_승인하면_404_호출_0」, 「P3D_14_비회원으로_주문한_뒤_같은_세션에서_로그인해도_grant_로_200」, 「P3D_14_CSRF_없는_승인은_403」, 「P3D_14_주문_생성의_grant_로_준비가_200」(Task 4 의 grant 를 HTTP 로 — 두 글자 상수가 맞물림)
  - P3D-18 「P3D_18_한도_2_면_같은_주문의_셋째_승인은_429_행_없음_다른_주문은_따로_404_는_세지_않음」 — 인자 `--ondolithj.rate-limit.payment-order=2` 로 따로 기동하는 중첩 클래스. 키 없는 확인도 센다
  - P3D-19 「P3D_19_고유한_가짜_시크릿이_출력_응답_작업_로그_openapi_에_0회」 — 저장·연결 확인·승인·결과 불명·기록 실패를 지나는 동안. `openapi.json` 에 키 모양 값 0회 — 모양 값은 `_(ck|sk)_[0-9A-Za-z]{8,}` 이다(422 설명의 접두사 글자는 세지 않는다)
  - P3D-20 `GatingTest` 「P3D_20_cms_에서_결제_경로_다섯은_지어낸_경로와_같은_404_몸」 — GET 준비·A-209 GET, CSRF 를 실은 POST 승인·A-209 저장·확인. cms 쪽은 처리기가 없어 처음부터 Green — 회귀 방지
  - Review Focus 1 「paid_주문에_다른_키로_승인하면_호출_없이_200_paid」, 2 「failed_결제만_있으면_준비는_200_이고_새_키로_승인된다」, 3 「합계_20억_주문의_승인은_금액_글자_열_자리를_받는다」, 4 「결제_키에_등호_밑줄_하이픈이_있어도_지난다」
  - `OpenApiFileTest` — 경로 둘, 스키마 `PaymentStart`·`ConfirmInput`(`payment_key`·`amount` nullable)·`ConfirmResult`, 응답 코드 집합
- [ ] **Step 2: Red** — `-Dtest='PaymentApiTest,GatingTest,OpenApiFileTest'`. Expected: 경로 404·405, 스키마 없음. `P3D_20_…` 만 Green.
- [ ] **Step 3: 구현 → Green** — 해석 3·4, 스펙 2.2 차례 그대로(잠금 → 상태 → 금액 → 한도 → 살아 있는 결제 → 창 → 선점 → 커밋 → PG → 판정 → 트랜잭션 2·3). 같은 명령 + `OrderApiTest,CheckoutApiTest,PaymentSettingsApiTest,RateLimitTest`, `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 4: 실측(스펙 9절 4 끝 — 서블릿 끊김)** — 임시 메서드 하나(결과를 적은 뒤 지운다): `FakeGateway.hold` 로 `confirm` 을 붙잡고, 클라이언트가 시한 1초로 요청을 끊은 뒤 놓는다 → 결제 `approved`·주문 `paid` 까지 가는가. 아니면 멈춰 보고한다(원문 `moneyCtx` 꼴이 필요해진다).
- [ ] **Step 5: 변이**(하나씩)
  - V1 금액 대조 빼기 → 「P3D_8_콜백_금액…」 Red(호출 1·행 1)
  - V2a 주문 행 잠금(`FOR NO KEY UPDATE` 를 평범한 `SELECT` 로)과 **2.2 5 의 사전 확인 호출만** 빼기 — 7 의 `ON CONFLICT` 0행 갈래(살아 있는 결제를 다시 읽어 같은 판정)는 남긴다. 그 갈래가 「색인이 막는다」의 경로다 → 「P3D_11_첫_confirm_을_붙잡은…」 **Green 기대**. 이 기대는 Task 1 실측 2(두 유니크가 함께 겹치면 0행)에 기댄다 — 실측이 다르면 기대를 다시 정해 ledger 에 적는다. 「P3D_11_주문_행을_쥔…」 둘은 기다림이 없어 시험 형태가 맞지 않으므로 결과만 적는다
  - V2b V2a 에 더해 V24 의 `payments_order_live_key` 를 빼고 `CLAIM` 을 `ON CONFLICT` 없는 평범한 INSERT 로 → 「P3D_11_첫_confirm…」 Red(`CONFIRMS` 2). V24 를 고친 변이라 `MigrationTest` 「V24_…」 도 Red 임을 본다
  - V3 창 검사(`OPEN`) 빼기 → 「P3D_9_…」 Red
  - V10 주인 술어를 `o.order_no = ?` 만으로 → 「P3D_14_비회원_A…」·「P3D_7_남의_주문…」 Red
  - V14 `Unknown` 을 조회 없이 `failed` 로 → 「P3D_12_Unknown_뒤_조회가_DONE…」 Red
  - V17 주문별 한도 빼기 → 「P3D_18_…」 Red
  - V19 같은 키 재확인이 `confirm` 을 부른다 → 「P3D_12_같은_키로_다시…」 Red(`CONFIRMS` 2)
  - V20 트랜잭션 3 빼기 → 「P3D_13_…」 Red(원문 없음)
  - V21 `Declined` 를 조회 없이 `failed` 로 → 「P3D_10_Declined_인데_조회가_DONE…」 Red(`paid` 자리 422)
  - V23 살아 있는 결제 확인을 창 검사 뒤로 옮기기(첫 판 차례) → 「P3D_12_10분이_지난_뒤…」 Red(`paid` 자리 409)
- [ ] **Step 6: 커밋** `결제 5: 결제 준비(주인 술어·금액은 주문 합계·세션 없음)와 승인(잠금 → 상태 → 금액 → 주문별 한도 → 살아 있는 결제를 창보다 먼저 → 창 → 선점 커밋 → PG 호출 → 거절·불명은 조회 한 번 → 비교-교환 기록, 기록 실패는 원문만 남기고 500, 키 없는 다시 확인)` + ledger 줄

### Task 6: 결제대기 만료·백엔드 전체 (스펙 PD-21, 2.4·2.5, P3D-16·17, 해석 10)

**Files:**
- Create
  - `src/back/src/main/java/dev/ondolithj/commerce/payment/PaymentExpiry.java`(package-private `@Component`, `DisposableBean`)
  - 시험: `commerce/payment/PaymentExpiryTest.java`

**Interfaces:**
- Consumes: Task 1 의 V24·색인, `OrderStatus.move`·`PAYMENT_PENDING`·`PAYMENT_FAILED`, `CartSweep` 꼴, `AuthFixture.awaitLockWaiters`, Task 1 실측 3(M-1)
- Produces: `void PaymentExpiry.sweep()`(같은 패키지 시험이 바로 부른다), 문장 상수(해석 10)

- [ ] **Step 1: 실패하는 시험** — `PaymentExpiryTest`(`startShop` + `lock_timeout`, 주문·품목은 SQL(10분 지난 `created_at`), `@AfterEach` TRUNCATE. `f.ctx.getBean(PaymentExpiry.class).sweep()` 을 바로 부르고 **DB 상태를 단언한다** — 스펙 8.4)
  - P3D-16 「P3D_16_10분_지난_결제대기_셋은_한_번에_payment_failed_이고_재고가_정확히_돌아온다」(품목 둘씩), 「P3D_16_다시_sweep_해도_재고가_그대로」, 「P3D_16_pending_결제_paid_awaiting_deposit_9분_59초는_건드리지_않고_failed_결제만_있으면_만료된다」, 「P3D_16_고르기는_한_번에_100건」(101건을 넣고 `PICK` 상수를 `JdbcClient` 로 바로 돌려 100행 — `sweep()` 으로 보면 1분 주기 회차가 겹쳐 101건이 모두 만료될 수 있다), 「P3D_16_한_주문의_예외는_삼키고_나머지를_처리하며_WARN_한_줄」(시험 트리거로 한 주문의 `move` 를 실패시킴, `OutputCaptureExtension`)
  - P3D-17(`@Timeout(60)`) 「P3D_17_승인_선점이_주문_행을_쥔_동안_만료는_기다린_뒤_건너뛴다」(①), 「P3D_17_만료가_쥔_동안_승인은_기다린_뒤_409_호출_0_재고는_한_번만」(②), **「P3D_17_상품_지우기가_상품과_조합_하나를_쥔_동안_만료는_상품에서_기다리고_40P01_이_없다」**(③ — 스펙 P3D-17 ③ 그대로, 원시 연결의 예외를 삼키지 않는다)
- [ ] **Step 2: Red** — `-Dtest='PaymentExpiryTest'`. Expected: 클래스 없음.
- [ ] **Step 3: 구현 → Green** — 해석 10. 같은 명령 + `PaymentApiTest`. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩)
  - V7 잠금 뒤 `BUSY` 재확인 빼기 → 「P3D_17_승인_선점이…」 Red(재고 풀림)
  - V8 주문 행 `LOCK` 을 빼고 고르기 술어만 믿기 → 같은 시험 Red
  - V16 `move` 결과를 보지 않고 재고 되돌리기 + `LOCK` 의 상태 술어 빼기 → 「P3D_16_다시_sweep…」 Red
  - V22 상품 `FOR KEY SHARE`(`LOCK_PRODUCTS`) 빼기 → 「P3D_17_상품_지우기가…」 Red(40P01 — 만료 쪽이 희생자면 주문이 `payment_pending` 으로 남아 Red)
- [ ] **Step 5: 커밋** `결제 6: 결제대기 만료(1분마다 100건, 주문 행 잠금 뒤 진행 중 결제 재확인, 상품 KEY SHARE → 조합 id 순 잠금, 재고는 전이가 참일 때만 한 번)` + ledger 줄
- [ ] **Step 6: 실측 결과 대조** — ledger 의 Task 1 실측 줄 가운데 Task 4~6 시험이 고정한 것(1·2·3 의 M-1·M-2·6)에 「시험 <이름>이 고정」을 덧붙인다.
- [ ] **Step 7: (묶음 A2 끝 — 백엔드 마지막 Task) 셸 + 백엔드 전체 — 여기서 한 번만**
  - `for t in tests/*.test.sh; do bash "$t" || exit 1; done`
  - `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test`
  - Expected: 실패 0. 숫자를 적는다(기준 1,424 + 새 시험). 해석 1 표 밖의 실패는 고치기 전에 멈추고 보고한다. Testcontainers 잔여 0 을 확인한다.

---

## 프런트·마감 — 묶음 B(Task 7~8)

### Task 7: 공개 화면 — 결제 문서·성공·실패·접수 패널 (스펙 PD-3·24, 6.1~6.3·6.5, P3D-21(공개), 9절 9~11, 해석 12, Review Focus 2 화면 쪽)

**Files:**
- Create
  - `src/front/pay.html`, `src/front/src/pay/main.ts`·`main.test.ts`
  - `src/front/src/features/storefront/PaymentResult.tsx`(`PaymentResult`·`PaymentFail`)·`PaymentResult.test.tsx`
- Modify
  - `src/front/vite.config.ts`(입구 둘, `csp` 플러그인이 `pay.html` 에만 결제 CSP — `index.html` 의 CSP 글자는 그대로)
  - `features/storefront/index.tsx`(`SCREENS`), `features/storefront/CheckoutPage.tsx`·`CheckoutPage.test.tsx`(「결제하기」·10분 문구·503)
  - `app/App.tsx`(:102 뒤 두 줄)·`app/App.test.tsx`
  - `tests/html-sinks.test.sh`(`EXCEPTIONS` 한 줄 — 해석 1)

**Interfaces:**
- Consumes(`schema.d.ts`): `PaymentStart`·`ConfirmInput`·`ConfirmResult`. `api.POST`(CSRF — `CheckoutPage` 꼴), `won`, `useFocusOnMount`, `ShopRoute`, 시험 `mockApi`·`json`·`renderWithQuery`
- Produces: `export function PaymentResult()`, `export function PaymentFail()`, `ShopScreen` 에 `"paySuccess" | "payFail"`, `boot()`·`TOSS_SDK`(해석 12)

- [ ] **Step 1: 실측(스펙 9절 9~11)** — 결과를 ledger 에 적는다.
  - 9: `curl -sS -o <스크래치>/toss-standard.js https://js.tosspayments.com/v2/standard`(키 없음·헤더에 프로젝트 정보 없음)로 받아 스크립트가 싣거나 부르는 출처(`https://…` 글자)·`form` 쓰기·`style` 속성 쓰기를 찾는다. 그 결과로 스펙 6.2 의 결제 CSP 출발점(`script-src`·`connect-src`·`form-action` 에 토스 출처)을 정한다. **실제 결제창의 위반은 미실행이다**(Global Constraints).
  - 10: 같은 소스에서 `ANONYMOUS` 가 `payment({customerKey})` 에 쓰이는가. 아니면 `main.ts` 가 `crypto.randomUUID()` 를 쓴다(Ruling).
  - 11: `transformIndexHtml(html, ctx)` 의 `ctx.path`(또는 `ctx.filename`)로 `pay.html` 만 가를 수 있는가, `vite preview` 가 `/pay.html` 을 내는가, Tailwind 가 `pay.html` 의 클래스를 잡는가.
- [ ] **Step 2: 실패하는 시험**
  - `src/pay/main.test.ts`(jsdom. `document.body` 에 `pay.html` 의 본문 마크업을 넣고 `history.replaceState` 로 `?order=`, `fetch` 를 가짜로, 붙은 `<script>` 에 `load`·`error` 를 손으로 보낸다, `window.TossPayments` 는 받은 인자를 남기는 가짜)
    - 「P3D_21_준비_200_이면_이름과_금액을_글자로_채우고_스크립트_하나를_상수_주소로_붙인다」
    - 「P3D_21_스크립트_load_전에는_단추가_꺼져_있고_error_면_결제창을_열지_못했습니다」
    - 「P3D_21_단추는_서버_값으로_requestPayment_를_부른다」 — `method: "CARD"`, `windowTarget: "self"`, `amount: { currency: "KRW", value: <응답 amount> }`, `orderId`·`orderName`·`successUrl`·`failUrl` 이 응답 값, 주소창에 `&amount=1` 을 넣어도 무시, `customerKey` 는 9절 10 결과
    - 「P3D_21_404_409_503_은_문구이고_스크립트를_붙이지_않는다」 — 404 「찾을 수 없습니다」, 409·503 은 서버 `detail`
    - 「P3D_21_주문번호_꼴이_아니면_요청도_스크립트도_없다」
    - 「P3D_21_SDK_가_던지면_코드만_알림에_있고_메시지는_없다」
  - `PaymentResult.test.tsx`
    - 「P3D_21_replaceState_가_POST_보다_먼저이고_주소는_order_만_남는다」 — 바뀐 주소 `/checkout/success?order=<번호>`, `paymentKey`·`amount` 글자 0
    - 「P3D_21_본문_키는_셋이고_두_번_마운트해도_POST_한_번」
    - 「P3D_21_order_만_있으면_키_없는_확인_한_번」(I-4) — 본문 키 집합이 `{order_no}`
    - 「P3D_21_주문번호_꼴이_아니면_order_를_남기지_않는다」
    - 「P3D_21_200_paid_와_awaiting_deposit_문구와_주문번호_금액」, 「P3D_21_502_는_다시_확인이고_같은_본문을_다시_보낸다」, 「P3D_21_409_422_는_서버_detail_과_장바구니로」, 「P3D_21_결제_키를_그리지_않는다」, 「P3D_21_값이_없으면_결제_정보를_찾을_수_없습니다」
    - 실패 화면: 「P3D_21_실패_화면은_code_문구만이고_message_를_그리지_않는다」(`message=<img src=x onerror=alert(1)>`), Review Focus 2 「실패_화면의_다시_결제하기는_pay_html_주문번호로」(주문번호 꼴일 때만 보임)
  - `CheckoutPage.test` — 해석 1 의 바뀐 시험(「결제하기」 하나), 「P3D_21_결제하기는_location_assign_으로_pay_html_주문번호」, 「P3D_21_접수_패널에_10분_안내」(「10분 안에 결제하지 않으면 주문이 취소되고 상품은 다시 판매됩니다」), 「P3D_21_주문서_503_이면_지금은_주문을_받지_않습니다_이고_폼이_없다」
  - `App.test` 「P3D_21_checkout_success_와_fail_은_쇼핑몰_화면」 — `/api/pages` 를 부르지 않는다
- [ ] **Step 3: Red** — `cd src/front && nice -n 19 npx vitest run src/pay src/features/storefront src/app/App.test.tsx`. Expected: 모듈 없음, 「결제하기」 없음, `/checkout/success` 가 `PageView`.
- [ ] **Step 4: 구현 → Green** — 스펙 6.1~6.3·6.5, 해석 12. 같은 명령 + `npm run typecheck`, `bash tests/html-sinks.test.sh`(예외 한 줄을 더한 뒤 — 다른 위반 0). Expected: 실패 0. 변이는 없다(화면 — 막는 것은 서버).
- [ ] **Step 5: 커밋** `결제 7: 결제 문서 pay.html(준비 200 뒤에만 토스 SDK 적재·결제 CSP·카드 결제창 self), 결제 성공 화면(주소에 주문번호만 남김·한 번 승인·키 없는 다시 확인)·실패 화면(코드 문구만), 접수 패널의 결제하기와 10분 안내, 주문서 503` + ledger 줄

### Task 8: ▶ 관리 화면·E2E·빌드 출력·문서·전체 시험 (스펙 6.4·6.5, P3D-21(관리)·22·23, 8.3, 해석 12·13, Review Focus 5)

**Files:**
- Create
  - `src/front/src/features/admin/shop/PaymentPage.tsx`·`PaymentPage.test.tsx`
  - `src/front/e2e/shop-payment.spec.ts`
- Modify
  - `features/admin/shop/index.tsx`(`SCREENS`), `features/admin/AdminLayout.tsx:36`·`:57` 앞(해석 12)·`AdminLayout.test.tsx`
  - `e2e/shop-checkout.spec.ts:13` 뒤(해석 1), `e2e/shop-storefront.spec.ts:112`
  - `docs/decisions.md`, `docs/appendix-a.md:75-79`, `docs/appendix-b.md:51-54·86`, 스펙(Step 6)

**Interfaces:**
- Consumes: `schema.d.ts` 의 `PaymentView`·`PaymentInput`·`VerifyResult`, `useSave`(403 재인증 흐름 — `MailPage` 꼴)·`SaveAlert`, E2E `installSite`·`loginAdmin`·`login`·`watch`·`scripts`·`hasStorefront`(`stack.ts`)·`adminPost`(`mailbox.ts:125`)
- Produces: `export function PaymentPage()`

- [ ] **Step 1: 실패하는 시험**
  - `PaymentPage.test`
    - 「P3D_21_시크릿_칸은_늘_비고_저장_뒤에도_비며_응답에_없는_값을_그리지_않는다」 — `type="password"`·`autocomplete="new-password"`, 저장됨이면 「저장됨 — 바꿀 때만 입력」
    - 「P3D_21_위젯_키는_칸_오류이고_보내지_않는다」(`test_gck_FAKE…`)
    - 「P3D_21_can_manage_거짓이면_칸과_저장이_꺼지고_최고_관리자만_저장할_수_있습니다」
    - 「P3D_21_상태_표지_넷과_테스트_키_표지」
    - 「P3D_21_연결_확인_세_문구는_role_status」 — 「연결되었습니다」·「키가 거부되었습니다」·「토스에 닿지 못했습니다」(Ruling 후보 — 결정 문서에 옮긴다)
    - Review Focus 5 「연결_확인은_저장된_키로_한다는_문구이고_요청_본문이_없다」 — 문구 「연결 확인은 저장된 키로 합니다」
  - `AdminLayout.test` 「shop_사이트에서_settings_update_면_결제_설정_메뉴」(cms 에서는 없다)
- [ ] **Step 2: Red** — `npx vitest run src/features/admin`. Expected: 모듈 없음, 메뉴 없음.
- [ ] **Step 3: 구현 → Green** — 스펙 6.4, 해석 12. 같은 명령 + `src/features/storefront src/pay src/app`, `npm run typecheck`, `bash tests/html-sinks.test.sh`. Expected: 실패 0. 변이는 없다.
- [ ] **Step 4: E2E 와 빌드 출력**
  - `e2e/shop-payment.spec.ts`(해석 13)
    - 「관리자가 가짜 키로 결제 설정을 저장하면 손님이 주문 뒤 결제하기로 결제 문서를 열고, 가짜 결제창이 서버 값을 받으며, 금액을 바꾼 성공 주소는 422 이고 결제 행이 없으며, 실패 주소는 우리 문구만 보이고, 320px 에서 가로 스크롤이 없다」 — 스펙 P3D-22 그대로(연결 확인은 누르지 않는다 — 바깥 호출). `pay.html`·성공·실패 화면 CSP 위반 0(`watch`), 주소창에 `paymentKey` 없음, SQL 로 결제 행 0
    - 「cms 사이트에서 결제 문서를 열면 준비가 404 이고 토스 스크립트 요청이 0회다」 — `page.route` 로 토스 주소 요청을 센다
  - `e2e/shop-checkout.spec.ts` — 해석 1(재인증 + A-209 저장). 단언 그대로
  - `e2e/shop-storefront.spec.ts:112` — 돌 경로에 `/checkout/success`. `filter(hasStorefront).length` 0, 「찾을 수 없습니다」
  - `cd src/front && nice -n 19 npm run build` 뒤(P3D-23)
    - `dist/index.html` 의 CSP `content` 가 빌드 전 `vite.config.ts` 의 `CSP` 글자 그대로
    - `dist/pay.html` 에 결제 CSP 가 있고 `<script src="https://js.tosspayments.com` 태그 0
    - `grep -l tosspayments dist/assets/*.js` 가 `pay` 입구 chunk 하나, `dist/index.html` 0
    - 「larger than 500 kB」 0줄
    - 크기를 적는다. 예산(스펙 6.5): `pay` 입구 JS ≤ 10 kB, `storefront` +4 kB 이하, `shop` +5 kB 이하, `index`·`AdminGate` +0.5 kB 이하. 넘으면 단언을 줄이지 않고 멈춰 보고한다
  - 실행: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B -DskipTests package` 뒤 `cd src/front && nice -n 19 npx playwright test e2e/shop-payment.spec.ts e2e/shop-checkout.spec.ts e2e/shop-storefront.spec.ts e2e/shop-gating.spec.ts`. Expected: 실패 0
- [ ] **Step 5: 미실행 확인** — Global Constraints 의 「미실행」 목록이 ledger·결정 문서에 「미실행(CQ2 (나) — 사용자 몫)」으로 적혔고, 시험한 것처럼 쓴 곳이 없음을 본다.
- [ ] **Step 6: 문서 정정**
  - 스펙 P3D-1~24 끝에 「결과(3-D): <시험 이름>」 한 줄씩 단다.
  - 스펙 9절 1~6·8~12 아래 「결과(3-D)」 줄 — ledger 의 실측 줄을 옮긴다. 13 은 그대로(확인됨), 14 는 「미실행(CQ2 (나) — 사용자 몫)」.
  - 부록 A FR-605~609 행과 부록 B P-407~410·A-209 행을 고친다.
- [ ] **Step 7: 결정 문서** — `## Phase 3-D 구현 결과 (<날짜>)` 절을 「Phase 3-C 독립 최종 검토」 묶음 뒤에 둔다. 담는 것:
  - 기본 사실: Task 별 커밋, 마이그레이션 `V24__payments.sql` 하나, 새 의존성 없음(`git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 빈 값), 코어 변경 하나(`RateLimitProperties` 칸 둘)
  - 스펙 R-1~R-20 과 이 계획 Ruling 후보(해석 11 의 1~3, 연결 확인 문구, Task 실측에서 생긴 것)의 실제 결과, 스펙 9절 실측 요약(V2a 의 Green·V12 의 확률적 Red 횟수 포함)
  - 바뀐 기존 시험: 해석 1 의 표, 그리고 `git diff main...HEAD --numstat` 으로 삭제 줄이 있는 시험 파일 전부
  - 변이 결과: 「변이 번호 표」 스물네 행 — Task 별 개수, Green 이 기대인 단계(V2a)
  - 수치: 시험 숫자와 묶음 크기(3-C 값과 견준다)
  - 대조: P3D-1~24, Review Focus 다섯, 스펙 7절 대조표 행
  - **미실행**: Global Constraints 의 목록 그대로 — 「CQ2 (나) 수동 실측은 사용자 몫」
  - 최종 보고 항목(스펙 13절): 해석 11-4(cms 의 `pay` 입구 JS), CQ 권고안 여섯, R-2·R-4·R-5·R-6·R-9(**운영 전 필수 조건 둘 — 3-D·3-E 함께, CQ2 (나) 수동 실측 한 번**)·R-13·R-16·R-7·R-1
- [ ] **Step 8: 전체 시험·빌드**
  - `nice -n 19 mise run test`, `nice -n 19 mise run e2e`(jar 를 이 브랜치에서 다시 빌드), `cd src/front && nice -n 19 npm run build`
  - 셸·백엔드·프런트·E2E 의 통과·실패 숫자를 적는다. 기준은 셸 355(+ html-sinks 증분), 백엔드 Task 6 Step 7 의 숫자, 프런트 1,007, E2E 89.
  - 백엔드는 `git diff --stat <Task 6 커밋> -- src/back` 이 비어 있으면 다시 돌리지 않고 그 사실을 적는다. 못 돌린 것은 「미실행」과 이유를 적는다.
  - 계획에 없던 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.
- [ ] **Step 9: 공개 점검** — `bash scripts/check-public.sh $(git diff --name-only main...HEAD)` 가 exit 0, `git diff main...HEAD | grep -nE '(test|live)_g?(ck|sk)_[0-9A-Za-z]{8,}' | grep -v FAKE` 가 빈 값, `git config user.email` 이 noreply 다. 스크래치·`dist/`·`test-results/`·받은 SDK 스크립트를 정리한다.
- [ ] **Step 10: 커밋** `결제 8: 관리 결제 설정 화면(시크릿 늘 빈 칸·최고 관리자만 저장·연결 확인), E2E shop-payment.spec(가짜 키·가짜 결제창·금액 위조 422·실패 문구·cms 의 결제 문서), 주문 E2E 앞에 결제 설정, 3-D 구현 결과, 스펙 결과 줄·부록 A·B` + ledger 줄
- [ ] **Step 11: 완료 기준 대조** — P3D-1~24 가 모두 시험 이름(또는 빌드 출력 결과 줄)을 가진다. 빈 줄이 있으면 그 시험을 먼저 만든다.
- [ ] **Step 12: advisor** — 커밋한 뒤, 끝났다고 말하기 전에 부른다.
- [ ] **Step 13: PR 본문 초안**(주 세션에 넘긴다 — push·PR 은 사용자 승인 뒤). 반드시 넣는 것:
  - 맨 위 「사용자 확인 전」 — 스펙 13절 최종 보고 항목 그대로, **운영에 내기 전 필수 조건 둘**(3-D·3-E 함께, CQ2 (나) 수동 실측 한 번 — 사용자 몫), 그 밖의 R-n·Ruling 후보
  - 「미실행」 목록(Global Constraints)
  - 마이그레이션 `V24__payments.sql`·새 의존성 없음 한 줄, 코어 변경 하나(한도 칸 둘)
  - 묶음 크기 한 줄
  - 끝에 `🤖 Generated with [Claude Code](https://claude.com/claude-code)`

---

## 변이 번호 표 (스펙 8.2 — 스물네 행)

| # | 변이 | Red 가 나야 할 시험 | Task |
|---|---|---|---|
| V1 | 금액 대조 빼기 | 「P3D_8_콜백_금액…」(호출 1·행 1) | 5 |
| V2a | 주문 행 잠금과 2.2 5 의 사전 확인만 빼기(`ON CONFLICT` 0행 갈래는 남김) | **Green 기대** — 「P3D_11_첫_confirm_을_붙잡은…」 `CONFIRMS` 1(실측 2 에 기댄다) | 5 |
| V2b | V2a + `payments_order_live_key` 빼고 평범한 INSERT | 「P3D_11_첫_confirm…」(`CONFIRMS` 2), 「V24_…」 | 5 |
| V3 | 창 검사 빼기 | 「P3D_9_…」 | 5 |
| V4 | `WAITING_FOR_DEPOSIT → APPROVED` | 「P3D_2_상태_여덟…」 | 2 |
| V5 | Basic 콜론 빼기 | 「P3D_2_승인은_Basic…」 | 2 |
| V6 | `toString` 에 시크릿 | 「P3D_2_toString_과…」 | 2 |
| V7 | 만료의 잠금 뒤 재확인 빼기 | 「P3D_17_승인_선점이…」 | 6 |
| V8 | 만료의 주문 행 잠금 빼기 | 「P3D_17_승인_선점이…」 | 6 |
| V9 | 주문 생성의 결제 설정 판정 빼기 | 「P3D_6_사용_안_함…」 | 4 |
| V10 | 주인 술어를 `order_no = ?` 만으로 | 「P3D_14_비회원_A…」·「P3D_7_남의_주문…」 | 5 |
| V11 | A-209 저장의 최고 관리자 검사 빼기 | 「P3D_4_운영자는_403…」 | 3 |
| V12 | 세션 옮기기를 `changeSessionId()` 로 | 「P3D_15_…20회」(확률적 — 횟수 기록) | 4 |
| V13 | `payments_final` 빼기 | 「V24_…」 | 1 |
| V14 | `Unknown` 을 조회 없이 `failed` | 「P3D_12_Unknown_뒤_조회가_DONE…」 | 5 |
| V15 | 원문 가림 빼기 | 「P3D_3_카드_키_아홉…」 | 1 |
| V16 | `move` 결과를 안 보고 재고 복원 + 상태 술어 빼기 | 「P3D_16_다시_sweep…」 | 6 |
| V17 | 주문별 한도 빼기 | 「P3D_18_…」 | 5 |
| V18 | 0원 422 빼기 | 「P3D_15_합계_0원…」 | 4 |
| V19 | 같은 키 재확인이 `confirm` 을 부름 | 「P3D_12_같은_키로_다시…」 | 5 |
| V20 | 트랜잭션 3 빼기 | 「P3D_13_…」 | 5 |
| V21 | `Declined` 를 조회 없이 `failed` | 「P3D_10_Declined_인데_조회가_DONE…」 | 5 |
| V22 | 만료의 상품 `KEY SHARE` 빼기 | 「P3D_17_상품_지우기가…」 | 6 |
| V23 | 살아 있는 결제 확인을 창 뒤로 | 「P3D_12_10분이_지난_뒤…」 | 5 |

## 완료 기준 대조표 (스펙 8.1)

| 기준 | 시험 | Task |
|---|---|---|
| P3D-1 V24 | `MigrationTest` 「V24_…」 | 1 |
| P3D-2 어댑터 | `TossGatewayTest` | 2 |
| P3D-3 가림 | `PaymentMaskTest` | 1 |
| P3D-4·5 A-209 | `PaymentSettingsApiTest` | 3 |
| P3D-6 사용 안 함 503 | `PaymentApiTest` 「P3D_6_…」(주문서·주문 생성 4, 준비·승인 5) | 4·5 |
| P3D-7~14·18·19 준비·승인 | `PaymentApiTest` | 5 |
| P3D-15 세션·grant·0원 | `PaymentApiTest` 「P3D_15_…」, `OrderApiTest` 「P3C_13_…」 무수정 | 4 |
| P3D-16·17 만료 | `PaymentExpiryTest` | 6 |
| P3D-20 게이팅·문서 | `GatingTest` 「P3D_20_…」, `OpenApiFileTest` | 5(문서 3~5) |
| P3D-21 화면 | `main.test`·`PaymentResult.test`·`CheckoutPage.test`·`App.test`(7), `PaymentPage.test`·`AdminLayout.test`(8) | 7·8 |
| P3D-22 E2E | `e2e/shop-payment.spec.ts`, `shop-checkout.spec`·`shop-storefront.spec` | 8 |
| P3D-23 빌드 출력 | Task 8 Step 4 결과 줄, `html-sinks` | 7·8 |
| P3D-24 가짜 격리 | `GatingTest` 「P3D_24_…」 | 3 |

## 묶음 경계와 PR 경계

| 묶음 | Task | 산출물 | 묶음 끝의 확인 |
|---|---|---|---|
| A1 백엔드 | 1~3 | V24·실측·가림, 어댑터, 결제 설정·가짜 공장 | Task 별 클래스 + `OpenApiFileTest`, 끝에 A1 범위 클래스(Task 3 Step 7) |
| A2 백엔드 | 4~6 | 3-C 고침, 준비·승인, 만료 | Task 별 클래스, **끝에 셸 + 백엔드 전체 한 번**(Task 6 Step 7) |
| B 프런트·E2E·문서 | 7·8 | 공개 화면, 관리 화면·E2E·문서 | 전체(`mise run test`·`mise run e2e`·빌드) |

- 에이전트 한 번에 묶음 하나(Task 셋 이하)를 맡긴다. 차례는 바꾸지 않는다. 각 Task 가 앞 Task 에서 받는 것:
  - 2: 1 의 실측 4·5·6. 3: 2 의 `PaymentGateway`·`TossGateway.FACTORY`
  - 4: 3 의 `PaymentSettings`·`FakeGateway`, 1 의 실측 1
  - 5: 1 의 `mask`·V24, 2 의 `Outcome`, 3 의 `active()`·한도 칸, 4 의 grant. 6: 1 의 V24·실측 3, 5 의 `PaymentApiTest` 도우미
  - 7·8: 1~6 의 `schema.d.ts`. 8 은 7 의 `SCREENS`·`pay.html`
  - Task 8 의 jar 는 1~6 을 담아야 한다.
- **PR 경계는 Task 8 Step 10 커밋이다.** PR 하나(3-D)이고 마이그레이션은 V24 하나다. push·PR 생성은 주 세션이 사용자 승인 뒤에 한다. **운영 배포는 3-E 머지와 CQ2 (나) 수동 실측 뒤다**(스펙 R-9).

## 자체 검토

1. **스펙 범위** — 0.2 의 여덟 줄이 Task 에 다음처럼 나뉜다. 0.3 범위 밖은 어느 Task 에도 없다(의도).
   - FR-605 는 2(어댑터)·3(공장·격리), A-209 는 3·8, P-407 은 5·7, P-408 은 5·7, P-409 는 7, FR-609 만료는 6, 3-C 고침은 4, 데이터는 1
   - 코어 하나(한도 칸 둘)는 3
2. **보안·금액 Red** — 각 변이를 도는 Task: 1 은 V13·V15, 2 는 V4·V5·V6, 3 은 V11, 4 는 V9·V12·V18, 5 는 V1·V2a·V2b·V3·V10·V14·V17·V19·V20·V21·V23, 6 은 V7·V8·V16·V22. 합 스물넷(스펙 10절 표와 같다).
3. **이름 일치** — 앞 Task 가 정하고 뒤 Task 가 쓰는 이름이다.
   - 1 → 5: `PaymentController.mask`·`MASKED`·`UNPARSED`, V24 제약 `payments_pg_key_key`·`payments_order_live_key`
   - 2 → 3·5·6: `PaymentGateway`·`Factory`·`Outcome.Done/Declined/BadKey/NotFound/Unknown`·`PgPayment`·`PgState`, `TossGateway.FACTORY`
   - 3 → 4·5: `PaymentSettings.state()`·`State.CONFIGURED`·`active()`·`Active`·`OFF`, `RateLimitProperties.paymentOrder()`·`paymentVerifyPerHour()`, `FakeGateway`(`configure`·`reset`·`CONFIRMS`·`LOOKUPS`·`onConfirm`·`onLookup`·`hold`·`ENTERED`·`done`)
   - 4 → 5: grant 속성 `ondolithj.order_grant`(`ArrayList<UUID>`). 1~6 → 7·8: `PaymentStart`·`ConfirmInput`·`ConfirmResult`·`PaymentView`·`PaymentInput`·`VerifyResult`(`schema.d.ts`)
4. **기존 호출처**(grep 확인)
   - `/api/shop/checkout`·`/api/shop/orders` 를 부르는 백엔드 시험은 `OrderApiTest`·`CheckoutApiTest`·`RateLimitTest`·`GatingTest`(cms — 404 그대로)·`OpenApiFileTest` 다. 앞의 셋이 설정 픽스처를 받는다(해석 1).
   - `RateLimitProperties` 를 직접 생성하는 곳은 `RateLimiterTest.java:104` 하나다. 레코드라 칸을 끝에 더해도 기존 접근자가 그대로다.
   - `CheckoutController` 를 직접 생성하는 시험은 없다. `request.changeSessionId()` 는 `CheckoutController.java:237` 한 곳이다.
   - E2E 에서 주문서를 여는 것은 `shop-checkout.spec` 하나다.
5. **분량** — Task 여덟, 묶음 셋. 시그니처·문장·문구·시험 이름·단언·명령·변이만 적었다. 함수 몸은 스펙 2절 차례와 해석에 맡긴다.
