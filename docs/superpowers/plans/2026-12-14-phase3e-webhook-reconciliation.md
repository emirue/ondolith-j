# Phase 3-E 웹훅·결제 대사·입금 기한(P-905·A-508·A-603) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 토스가 보낸 웹훅만(서명·발송 시각 5분) 받아 기록하고, 결제 상태는 조회 API 가 답한 것으로만 바꾼다. 결과 불명·기록 실패·잘못 내린 실패를 A-508 이 PG 조회와 견줘 띄우고 「PG 결과로 반영」이 닫는다. 입금 기한(24시간과 PG 기한 중 이른 쪽)이 지난 가상계좌는 우리가 취소한 뒤에만 결제실패·재고 복원이다. A-603 이 받은 웹훅을 보인다.

**Architecture:**
- 마이그레이션은 `V25__webhooks.sql` 하나다(스펙 4절 SQL 그대로 — `webhook_events`, 트리거 셋, 색인 넷 + `payments_pending_idx`, 권한 둘 시드). **새 의존성은 없다.** 서명은 JDK `javax.crypto.Mac`·`MessageDigest.isEqual`·`HexFormat` 이다.
- 새 백엔드 코드는 `dev.ondolithj.commerce.payment` 의 넷이다(스펙 PE-1).
  - `PaymentLedger` — package-private `@Component`. 조회 결과를 장부에 적는 한 곳(`settle`·`record`·`release`)
  - `DepositExpiry` — package-private `@Component`, `DisposableBean`(`PaymentExpiry` 꼴)
  - `ReconcileController` — A-508 둘·A-603
  - `WebhookController` — P-905 수신과 처리 큐(스레드 하나·재시도·기동 재투입)
- 고치는 3-D 코드: `PaymentGateway`(웹훅 타입·`PgPayment.depositExpired`), `TossGateway`(서명·`PARTIAL_CANCELED` 접기), `PaymentSettings`(보안 키 읽기), `PaymentSettingsController`(칸 하나), `PaymentController`(M-1·M-2·가림 키 둘), `PaymentExpiry`(재고 문장 셋의 `private` 을 뗀다).
- 코어는 글자와 칸만: `SecurityConfig`(CSRF 제외 한 줄), `RequestSizeLimit`(64 KiB 갈래), `RateLimitProperties`(칸 하나), `Permission`(둘), `OperationLog.Action`(하나), `GuardCheck`(커머스 경로 접두 `/api/webhooks/payment` 하나 — 코어 변경 여섯째, Task 6 구현 중 주 세션 결정). 코어는 commerce 를 import 하지 않는다.
- 프런트: 관리 「결제 목록」·「웹훅 이력」은 `shop` chunk, 결제 설정에 보안 키 칸, 성공 화면 `awaiting_deposit` 문구.

**Tech Stack:** Spring Boot 4.1.2, Java 25, Spring Security 7.1.2, Spring Session JDBC(4.1.1), PostgreSQL 18, Flyway(Boot 관리 판), Jackson 3(`tools.jackson`), JDK `javax.crypto`·`HttpClient`, springdoc 3.2.0(시험 전용), React 19.3.1, React Router 8.5.1, TanStack Query 5.107.1, Vitest 5.1.0, Playwright 1.65.0. 판은 3-D 와 같고 바꾸지 않는다.

**Spec:** `docs/superpowers/specs/2026-12-14-phase3e-webhook-reconciliation-design.md`(독립 검토 반영본 — 14절)
- 결정 PE-1~PE-26, 2절 동작(2.1 수신·2.2 처리·2.3 `PaymentLedger`·2.4 입금 기한·2.5 A-508 과 차이 표·2.6 A-209·2.7 잠금·2.8 경쟁 28행·2.9 3-D 고침), 3절 API, 4절 V25, 5절 어댑터, 6절 화면, 7절 대조·위협, 8절 P3E-1~16·변이 V1~V35·바뀌는 기존 시험·불안정·미실행, 9절 실측 1~10, 10절 Task 여덟(묶음 셋)
- 승인 전 해석 R-1~R-19, CQ24, 13.2 「최종 보고 항목」, 14절 검토 반영
- 결정 문서 `docs/decisions.md` 「Phase 3-D 구현 결과」·「Phase 3-D 독립 최종 검토」(3-E 입력 둘·M-1·M-2)
- 3-D 계획 `docs/superpowers/plans/2026-12-13-phase3d-payments.md` 의 「3-D 에서 정한 것」(이름·문구·상수)은 그대로 쓴다
- Task 에이전트는 실행 세션이 준 지침 파일(`.superpowers/sdd/2026-12-14-phase3e-webhook-reconciliation/agent-brief.md`)과 ledger 를 먼저 읽는다.

**메모리 측정은 Phase 3 끝에 한 번 한다**(개요 6절). 이 계획에 측정 Task 는 없다.

## Global Constraints

이어받는 것(3-D 계획 Global Constraints 그대로 — 여기에는 바뀐 것만 적는다)
- 저장소는 PUBLIC 이다. 시험 값은 누가 봐도 시험 값이다(`*@ondolith.test`, `AuthFixture.PASSWORD`, 「시험 상품」, 슬러그 `p3e-…`).
  - **결제 키는 `FAKE` 가 든 가짜 값만**(3-D 그대로 — `test_ck_FAKE…`·`test_sk_FAKE…`·`tpay-FAKE-…`). 커밋 전 `git diff --cached | grep -nE '(test|live)_g?(ck|sk)_[0-9A-Za-z]{8,}' | grep -v FAKE` 가 빈 값.
  - **웹훅 보안 키는 64자 hex 라 `FAKE` 를 넣을 수 없다.** 시험의 보안 키는 `FakeGateway.WEBHOOK_KEY = "fa4e".repeat(16)` 와 시험 안에서 만든 `"0b".repeat(32)` 꼴뿐이다. 보안 키·서명 헤더 값·웹훅 본문·`secret` 을 로그·예외 메시지·시험 출력·ledger 에 찍지 않는다.
- TDD. Red 를 눈으로 본 뒤 구현한다. 단언 완화·skip 금지. 바뀌는 기존 시험은 해석 1 의 표에 있는 것뿐이다. **표 밖의 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.**
- 시험 이름은 글자로 시작한다(`P3E_…`·한글).
- 시험 범위
  - Task 는 자기 Step 이 적은 클래스(·메서드)만 돌린다.
  - **경로를 더하거나 응답 코드를 바꾸는 백엔드 Task(3·5·6)는 그 커밋 안에서 `OpenApiFileTest` 를 고쳐 돌리고 `cd src/front && npm run gen:api` 로 `schema.d.ts` 를 다시 만든다.**
  - 묶음 A1 끝(Task 3 Step 7)에 A1 범위 클래스를 한 번 돈다. **백엔드 전체는 Task 6 끝에서 한 번만.** 프런트·E2E 전체는 Task 8.
  - **변이는 「변이 번호 표」(서른다섯 행 — 스펙 8.2)에만 건다.** 화면·문구에는 걸지 않는다. 처음부터 Green 인 보안 시험은 그 변이로 Red 를 한 번 본다. **V29 는 9절 9 결과가 「처리기에 닿지 않음」이면 Red 대상이 없다** — 결과만 ledger 에 적는다.
  - **변이 원복에 `git checkout <파일>`·`git restore` 를 쓰지 않는다.** 스크래치 사본으로 되돌린 뒤 `cmp`·`git diff --stat` 로 본다.
- 무거운 작업(빌드·Testcontainers·브라우저)은 한 번에 하나, `nice -n 19`.
- 시험 명령(3-D 와 같다)
  - 백엔드: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test -Dtest='<클래스,…>'`(메서드 하나는 `'LauncherTest#P3A1_9_cms*'`)
  - 프런트: `cd src/front && nice -n 19 npx vitest run <경로…>`, 그다음 `npm run typecheck`
  - E2E 는 jar 를 먼저 빌드한다: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B -DskipTests package` 뒤 `cd src/front && nice -n 19 npx playwright test <spec>`
- 시험 postgres 는 `TestPostgres`(127.0.0.1), 시험 HTTP 는 `127.0.0.1`. 경쟁 시험 풀은 `connection-init-sql=SET lock_timeout = '20s'`.
- **시험 소스의 `dev.ondolithj.commerce` 아래에는 `@Component`·`@RestController`·`@Configuration` 을 두지 않는다.** 가짜 PG 는 `fixture.payment` 다. 진짜 서명 판정을 앱에 꽂는 시험(P3E-3 ⑥)은 `FakeGateway.onVerify` 훅에 같은 패키지 시험이 `TossGateway.verify` 를 넣는다.
- 오류는 Problem Details, JSON 은 snake_case. 403·404·409·422(문구)·502·503 은 `Refused(status, 상수)`. **웹훅 경로만 예외** — 200·400 은 빈 본문이다(스펙 PE-6).
- 처리기는 `@Transactional` 을 달지 않는다. 쓰기는 `TransactionTemplate` 안이고 **PG 호출은 트랜잭션·DB 연결 밖이다.** 결제 상태를 바꾸는 모든 문장은 주문 행 `FOR NO KEY UPDATE` 뒤에 있다(스펙 2.7).
- **돈**: 셈은 `long`. commerce 소스에 `double`·`float` 낱말이 없다(`MoneyTest`).
- Spring·Jackson·PostgreSQL·JDK 의 동작이 추정과 다르면(스펙 9절) context7(모자라면 공식 문서)로 확인하고 ledger 에 적는다. 사용자 확인 전 항목(스펙 13.2 최종 보고 항목)에 닿으면 멈춰 보고한다.
- **돌리지 않은 것을 돌린 것처럼 적지 않는다.** 다음은 이 계획 어디에서도 실행하지 않는다 — 결과 줄은 「미실행(CQ2 (나)·(다) — 사용자 몫)」이다(스펙 8.5).
  - 실제 토스 웹훅 수신·서명 실물 검증·보안 키 바이트 해석(R-4)·재전송 본문·재전송 `transmission-time`·실제 가상계좌(발급·입금·입금 전 취소·`expired` 시점·`dueDate` 꼴)·입금 오류 알림·오류 응답의 멱등 저장·조회 연속 요청 제한 문턱, 바깥 망의 `api.tosspayments.com` 호출, 문서용 테스트 키 사용
  - **서명 계산은 공식 예제 값이 없다**(스펙 부록 A·B — 확인). 시험은 시험이 `Mac` 으로 만든 서명과 구현의 판정이 맞는지만 본다(「공식 값과 같다」고 적지 않는다).
- 작업 파일(빌드 출력·grep 결과·변이 사본·임시 시험)은 저장소 밖 스크래치에 두거나 끝나면 지운다.
- 커밋
  - 메시지는 Task 마다 적힌 `결제 대사 N: …`(한국어). 커밋 전에 `bash scripts/check-public.sh <바뀐 파일>` 이 exit 0. push 하지 않는다. 트레일러는 실행 세션 지시가 우선한다.
  - ledger 한 줄: `Task N: complete (commit <hash>) — <돌린 클래스·통과 수>, 변이 <Red 수>/<건 수>, 실측 <있으면 한 줄>, Ruling <있으면 한 줄>`.
  - Task 보고는 15줄 이내: 커밋 해시, 돌린 시험과 통과 수, 변이 한 줄씩, 실측, 주 세션이 정할 것, 미실행.

3-E 에서 정한 것
- 경로. 응답 코드 집합은 OpenAPI 애너테이션에 그대로 적는다.

  | 메서드·경로 | 처리기 | 권한 | 성공 | 오류(OpenAPI 응답 코드 집합) | Task |
  |---|---|---|---|---|---|
  | `POST /api/webhooks/payment/{pg}` | `WebhookController.receive` | `@PublicApi`, CSRF 제외 | 200 빈 본문 | 200·400·404·413·500 | 6 |
  | `GET /api/admin/shop/payments` | `ReconcileController.payments` | `PAYMENT_VIEW` | 200 `PaymentList` | 200·401·403·422·429 | 5 |
  | `POST /api/admin/shop/payments/{paymentId}/resolve` | `ReconcileController.resolve` | `ORDER_UPDATE` + 처리기 안 `PAYMENT_VIEW` | 200 `ResolveResult` | 200·401·403·404·409·429·500·502·503 | 5 |
  | `GET /api/admin/shop/webhooks` | `ReconcileController.webhooks` | `PAYMENT_VIEW` | 200 `WebhookList` | 200·401·403·422·429 | 5 |
  | `GET`·`POST /api/admin/shop/payment`(기존) | 그대로 | 그대로 | `+webhook_key_set` | POST 422 설명에 `errors.webhook_key` | 3 |

  - `OpenApiFileTest`(:71) 경로 목록(문자열 순)의 자리: `/api/admin/shop/payments`·`/api/admin/shop/payments/{paymentId}/resolve` 는 `/api/admin/shop/payment/verify` 뒤·`/api/admin/shop/policy` 앞, `/api/admin/shop/webhooks` 는 `/api/admin/shop/terms` 뒤·`/api/admin/site-type` 앞, `/api/webhooks/payment/{pg}` 는 맨 끝(`/api/user-fields` 뒤).
- 타입(OpenAPI 스키마 이름 = 레코드 이름. `PaymentRow`·`PaymentList`·`ResolveResult`·`WebhookRow`·`WebhookList` 는 기존 스키마와 겹치지 않음을 `openapi.json` 에서 확인했다)
  - `PaymentGateway`: `WebhookCheck verifyWebhook(String webhookKey, Map<String, String> headers, byte[] body, Instant now)`(3-D 의 `Optional<WebhookEvent> verifyWebhook(Map, byte[])` 를 바꾼다), `sealed interface WebhookCheck { record Verified(WebhookEvent event); record Ignored(String type); record Rejected(String reason); }`(`reason` ∈ `no_header`·`time`·`signature`·`shape`), `enum WebhookKind { PAYMENT, DEPOSIT }`, `record WebhookEvent(String eventKey, String type, WebhookKind kind, String orderNo, String paymentKey, String secret, String raw)`(`toString` 에 `secret`·`raw` 없음, 결제 키 앞 네 글자. `DEPOSIT` 의 `paymentKey` 는 null)
  - `PgPayment(String paymentKey, String orderNo, PgState state, long totalAmount, String secret, String raw, boolean depositExpired)` + 여섯 칸 생성자(`depositExpired` 거짓). `toString` 에 `depositExpired` 를 더한다
  - `PaymentSettingsController.PaymentView(…기존 여섯…, boolean webhookKeySet)`, `PaymentInput(String provider, String clientKey, String secretKey, String webhookKey)`(`toString` 에 `secretKey`·`webhookKey` 없음)
  - `ReconcileController.PaymentRow(UUID paymentId, String orderNo, String kind, OffsetDateTime createdAt, String status, String orderStatus, long amount, String keyHead, @Schema(nullable = true) String recordedStatus, @Schema(nullable = true) String pgStatus, @Schema(nullable = true) Long pgAmount, String diff, boolean resolvable, boolean webhookFailed)`, `PaymentList(LocalDate from, LocalDate to, int page, boolean hasNext, List<PaymentRow> items)`, `ResolveResult(String result)`(`paid`·`awaiting_deposit`·`failed`), `WebhookRow(UUID id, String pg, String eventType, String orderNo, String status, @Schema(nullable = true) String outcome, OffsetDateTime createdAt, String payloadHead, boolean payloadCut)`, `WebhookList(int page, boolean hasNext, List<WebhookRow> items)`
- 고정 문구(서버)
  - 409 `ReconcileController.NOTHING` 「반영할 것이 없습니다」, 502 `ReconcileController.LOOKUP_FAILED` 「결제사 조회에 실패했습니다」, 503 `PaymentSettings.OFF`(3-D 그대로), 처리기 안 `payment.view` 거부 403 「권한이 없습니다」(`SecurityConfig` 거부 처리기와 같은 글자 — `BoardsController.java:202` 꼴의 `Refused`), 404 「찾을 수 없습니다」(3-D `PaymentController.NOT_FOUND` 와 같은 글자 — 꼴이 UUID 가 아닌 결제 id·없는 결제, 웹훅의 `{pg}`·결제 설정 404)
  - 422 칸: 해석 8
  - 반영의 기록 DB 오류 500 은 `IllegalStateException`(문구 없음 — 관리자 화면은 일반 오류 문구. 해석 9)
  - 로그(스펙 PE-25): 거부 WARN 「웹훅 거부: 사유 {} pg {} 크기 {}」(10초에 한 줄)·다음 줄 「웹훅 거부 {}건을 줄였습니다」, 중복·무관 200 은 DEBUG, 처리 실패 ERROR 「웹훅 처리 실패: 행 {} {}」(클래스 이름), 넘침 WARN 「웹훅 큐가 넘쳤습니다: 행 {}」, 입금 기한 WARN 「입금 기한 확인 보류: 주문 {} {}」(고정 낱말 `lookup`·`cancel`·`pending`). 보안 키·헤더 값·본문·주문번호(400)·결제 키 전체가 없다
- 상수·설정
  - `PaymentSettings.WEBHOOK_KEY = "payment.webhook_key"`(봉인 AAD = 키 이름), `KEYS` 넷, `read()` 의 SQL 은 네 키를 한 문장으로
  - `TossGateway`: `TIME_HEADER = "tosspayments-webhook-transmission-time"`, `SIGNATURE_HEADER = "tosspayments-webhook-signature"`, `SKEW = Duration.ofMinutes(5)`, `STATUSES` 공식 여덟(`READY`·`IN_PROGRESS`·`WAITING_FOR_DEPOSIT`·`DONE`·`CANCELED`·`PARTIAL_CANCELED`·`ABORTED`·`EXPIRED`), `WEBHOOK_ORDER_ID = "^[A-Za-z0-9_=-]{6,64}$"`, 키 글자 `^[!-~]{1,200}$`, 이벤트 키 300자 이하
  - `WebhookController`: `MAX_BODY = 65_536`, `@Value("${ondolithj.webhook.retry-delays:2s,10s,60s}") Duration[] retryDelays`, `@Value("${ondolithj.webhook.queue-capacity:100}") int capacity`(`MailQueue.java:78-90` 꼴 — `ThreadPoolExecutor(1, 1, …, new ArrayBlockingQueue<>(capacity), 데몬 "webhook-worker")`), 거부 로그 창 10초, 기동 재투입은 생성 1분 지난 `received`
  - `RequestSizeLimit`: `WEBHOOK_PREFIX = "/api/webhooks/payment/"`, `WEBHOOK_MAX = 65_536`
  - `RateLimitProperties` 끝에 `@DefaultValue("10") int paymentReconcile`(분당 — 설정 `ondolithj.rate-limit.payment-reconcile`). 키 `"payment-reconcile:" + actor.id()`, `ReconcileController.limiter = new RateLimiter(Clock.systemUTC(), Duration.ofMinutes(1), 10_000)`. GET 목록·반영이 함께 센다. A-603 은 세지 않는다(PG 를 부르지 않는다)
  - `ReconcileController`: `PAGE = 20`, `volatile Duration budget = Duration.ofSeconds(20)`, `volatile Clock clock = Clock.systemDefaultZone()`(오늘·하루 경계 — 시험이 고정), 기본 7일·상한 31일, `WEBHOOK_PAGE = 100`, `HEAD = 4096`
  - `DepositExpiry`: `CAP_HOURS = 24`(`ponytail:` CQ24 — 사용자 확인 전), `PICK` 은 스펙 2.4 SQL 글자 그대로, `LIMIT 20`, 데몬 `deposit-expiry`·`scheduleWithFixedDelay(this::sweep, 1, 1, MINUTES)`, `volatile Clock clock = Clock.systemDefaultZone()`, 멱등키 `"deposit-expire-" + paymentId + "-" + DateTimeFormatter.BASIC_ISO_DATE.format(LocalDate.now(clock))`, 취소 사유 「입금 기한 만료」
  - `Permission` 끝(`PRODUCT_VIEW` 뒤): `PAYMENT_VIEW("payment.view", false, false, true)`, `ORDER_UPDATE("order.update", false, false, true)`. `OperationLog.Action`: `PAYMENT_RESOLVE("payment.resolve", "payment")`, 요약 `"<PG status 글자 또는 NOT_FOUND> → <result>"`
  - 원문 가림 `CARD_KEYS` 에 `"accountnumber"`·`"customername"`
- 3-E 가 **하지 않는 것**: 스펙 0.3 그대로 — 주문 상세·A-506·배송·FR-712 기간 조회(3-F), 환불·앱 안 환불 단추·부분 취소 잔액 대조(3-G), 교환차액의 반영(3-H), 메모리 측정.

## 스펙 해석(스펙이 침묵하거나 코드와 갈리는 곳 — 「Ruling 후보」는 사용자 확인 전)

1. **바뀌는 기존 시험**(스펙 8.3 — 단언 완화가 아니다). 결정 문서 「바뀐 기존 시험」에 옮긴다.

   | 시험 | 자리(확인) | 바꿈 | Task |
   |---|---|---|---|
   | `MigrationTest` | :77 판 목록, :274 마지막 판, 새 시험은 :1112(V24 시험 끝) 뒤 | `"25"` | 1 |
   | `admin/SystemApiTest` | :61 판 목록 | `"25"` 를 더함 | 1 |
   | `auth/MeTest` | :90 `hasSize(30)`, :157-161 `can` 키 | 32, `"payment.view"`·`"order.update"` | 1 |
   | `admin/RolesApiTest` | :633-636 operator 권한 | 키 둘을 더함 | 1 |
   | `LauncherTest` 「P3A1_9_cms_…」 | :79 | `"product.manage, product.view, payment.view, order.update"` | 1 |
   | `commerce/payment/TossGatewayTest` | :186 「P3D_2_verifyWebhook_은_UnsupportedOperationException」, :313 | 앞의 것을 지우고 P3E-2 로, `PARTIAL_CANCELED` → `PENDING` | 2 |
   | `commerce/payment/PaymentApiTest` | :1139 「P3D_12_Unknown_뒤_조회가_IN_PROGRESS_NotFound_Unknown_다른_주문번호면_502_pending_준비_409」 | 「다른 주문번호」 갈래만 떼어 같은 결제 키면 422·`failed`(P3E-11 새 시험), 다른 키는 그대로 502. 나머지 셋 그대로 | 2 |
   | `fixture/payment/FakeGateway` | :110-127 | 해석 2 | 2 |
   | `auth/RateLimitProperties`(본 코드)·`auth/RateLimiterTest` | :104 인자 15개 | 끝에 `10` | 3 |
   | `auth/AuthFixture` | :57-61 | `"--ondolithj.rate-limit.payment-reconcile=100000"` | 3 |
   | `commerce/payment/PaymentSettingsApiTest`, 프런트 `PaymentPage.test` | — | 보안 키 단언을 더한다. 기존 단언 그대로 | 3·7 |
   | `auth/ReauthTargetsTest` | :50 `NOT_TARGETS` | `"POST /api/admin/shop/payments/{paymentId}/resolve"` | 5 |
   | `commerce/GatingTest`·`OpenApiFileTest` | :71 경로 목록, 응답 코드 | 새 시험·경로 넷(5 에 셋, 6 에 하나), A-209 칸 둘(3) | 3·5·6 |
   | 프런트 `AdminLayout.test` | — | 메뉴 둘 | 7 |
   | 프런트 `OplogPage.tsx`(본 코드 `ACTIONS` 표 `:11-`)·`OplogPage.test` | — | `"payment.resolve": "PG 결과로 반영"` 한 줄(Ruling 후보 문구), 새 시험 「결제_반영_동작의_이름표」(카테고리·상품 시험 꼴). 기존 단언 그대로. 백엔드에는 `Action` 목록을 단언하는 시험이 없다(grep — `mail.failed` 글자 시험뿐) | 7 |
   | 프런트 `PaymentResult.test` | :94 `toHaveTextContent("입금을 기다리고 있습니다")` | 그대로 지난다(부분 일치). 새 문구 단언은 새 시험 | 7 |

   - 그대로 지나야 하는 것: `PaymentExpiryTest`(문장 셋은 `private` 만 뗀다), `CheckoutApiTest` 「P3C_20_…」(:229 의 `%FROM settings WHERE key IN%` 는 네 키 문장에도 한 번 — 셈이 같다), `RequestSizeLimitTest` 기존 열넷, `PaymentMaskTest` 기존 넷, `OrderApiTest`·`CartApiTest`·`MoneyTest`·`GuardCheckTest`·`MailApiTest`, 프런트 `AdminGate.test`(상품·카테고리가 마지막 둘 — 새 메뉴는 그 앞).
   - **`LauncherTest` 「P3A1_9_shop_기동은_WARN_도_INFO_줄도_없다」(:84)는 Task 1~4 동안 Red 다**(스펙 10절 — 권한 enum·시드가 Task 1, 두 권한을 애너테이션으로 쓰는 처리기가 Task 5). Task 1~4 는 그 메서드를 돌리지 않고 Task 5 가 Green 을 본다.
2. **가짜 PG 확장**(`fixture/payment/FakeGateway.java`) — 정적 상태, `reset()` 이 모두 되돌린다.
   - `public static final String WEBHOOK_KEY = "fa4e".repeat(16)`, `public static void configureWebhookKey(AuthFixture f)`(앱 `Seal` 로 `payment.webhook_key` UPSERT)
   - `public interface Verify { WebhookCheck apply(String webhookKey, Map<String, String> headers, byte[] body, Instant now); }`, `public static volatile Verify onVerify`(기본 `new Rejected("signature")`), `public static final List<String> VERIFY_KEYS`(받은 보안 키), `WEBHOOKS` 는 그대로 센다
   - `public static volatile Function<String, Outcome> onCancel`(기본 `new Unknown("fake")`), `public static final List<List<Object>> CANCEL_ARGS`(`Arrays.asList(paymentKey, reason, amount, idempotencyKey)` — `amount` null 이 들어간다)
   - `public static volatile CountDownLatch lookupHold`, `public static volatile CountDownLatch LOOKUP_ENTERED`(`confirm` 의 `hold`·`ENTERED` 와 같은 꼴 — 큐를 붙잡는 시험)
   - `public static Outcome.Done done(String paymentKey, String orderNo, long amount, PgState state, String status, boolean depositExpired)` — 원문의 `status` 가 주어진 글자이고 `virtualAccount.expired` 가 그 값이다(`PARTIAL_CANCELED`·`IN_PROGRESS` 를 `PENDING` 으로 만들 때). 기존 넷짜리 `done` 은 그대로
3. **`PaymentLedger`**(스펙 2.3) — 이름·시그니처
   - `record Settled(String outcome, Outcome lookup)` — `outcome` ∈ `paid`·`awaiting_deposit`·`failed`·`unchanged`·`unknown`·`mismatch`·`disabled`·`error`, `lookup` 은 부른 조회의 결과(부르지 않았으면 null). 반영이 409·502 를 가르는 근거다(해석 9)
   - `Settled settle(UUID paymentId, boolean byAdmin, BiConsumer<String, String> inTx)` — `inTx(pgStatus, outcome)` 는 `paid`·`awaiting_deposit`·`failed` 를 쓴 트랜잭션 안에서 부른다(웹훅은 `(a, b) -> {}`)
   - `String record(UUID paymentId, UUID orderId, PaymentController.Verdict v, String pgStatus, BiConsumer<String, String> inTx)` — 2.3 4 의 표. `DataAccessException`·`TransactionException` 은 되돌림 뒤 `error`
   - `boolean release(UUID orderId, UUID paymentId, String raw)` — 2.4 4(자기 트랜잭션). 참 = 풀었다
   - `static String pgStatus(JsonMapper json, Outcome lookup)` — `Done` 의 원문 `status` 글자(없거나 다른 결과면 null). A-508 의 `pg_status` 도 이것이다
   - 판정은 `PaymentController.afterLookup(lookup, paymentKey, orderNo, total)` 이고 `byAdmin` 의 ①②(스펙 2.3)는 `settle` 안에서 판정 뒤에 덧씌운다. ②의 「40분」·「원문 상태 없음」·「주문 `payment_pending`」은 1 의 읽기 한 문장이 싣는다(`created_at <= clock_timestamp() - interval '40 minutes' AS aged`)
4. **웹훅 수신의 자리**(스펙 2.1) — `ResponseEntity<Void> receive(@PathVariable String pg, @RequestBody(required = false) byte[] body, HttpServletRequest request)`. `body` null 은 빈 배열. 헤더는 `request.getHeader` 로 두 이름만 읽어 소문자 이름 지도에 넣는다(없는 헤더는 넣지 않는다). 처리 차례: 크기(413) → `pg`(404) → `settings.read()` 한 번 → `settings.active(values)`(없으면 404) → `settings.webhookKey(values)`(없으면 400 `no_key`) → `verifyWebhook` → 주문번호 꼴(`PaymentController.ORDER_NO`, 아니면 400 `order_no`) → 수신 트랜잭션(2.1 4 의 SQL 글자) → 커밋 뒤 200 → 일감. 입금 알림의 `secret` 비교는 `MessageDigest.isEqual(UTF-8 바이트)` 이다.
5. **`PaymentSettings` 의 둘**(스펙 2.1 「질의 하나」) — `public Optional<Active> active(Map<String, String> values)`(기존 `active()` 는 `active(read())`), `public Optional<String> webhookKey(Map<String, String> values)`(행이 없거나 열 수 없으면 빈 값). `state()` 판정은 그대로다(보안 키는 판정 밖 — R-5).
6. **처리 큐**(스펙 2.2) — `void enqueue(UUID webhookId)`(넘치면 WARN·행은 `received`), 일감 몸 `void process(UUID webhookId)`(재시도 포함 — 같은 패키지 시험이 바로 부를 수 있다), `@EventListener(ApplicationReadyEvent.class) void requeue()`, `destroy()` 는 `shutdownNow` 뒤 5초 기다림(기다리는 일감은 인터럽트로 끝나고 행은 `received` — 스펙 2.2 4).
7. **A-508 차이·반영 가능**(스펙 PE-18·2.5) — `static String diff(String status, String orderStatus, String orderNo, String paymentKey, long total, Outcome lookup)`(lookup null 이면 `not_checked`), `static boolean resolvable(String kind, String status, String diff, String orderStatus, String recorded, boolean aged)`. 앱 없이 2.5 차이 표의 칸마다 한 행(`@ParameterizedTest`)으로 본다. **`other_order` 는 조회의 결제 키가 물은 키와 같고 주문번호만 다를 때뿐이다**(M-1 조건 — 그래야 우리 `pending` 의 반영이 `failed` 로 닫힌다). 결제 키까지 다른 `Done` 은 판정이 UNKNOWN 이라 반영이 409 이므로 `lookup_failed` 로 둔다 — 늘 실패하는 반영 단추를 만들지 않는다(스펙 PE-18 「사람」과 2.5 「우리 `pending` 만 ⓡ」 사이를 이렇게 정한다. Ruling 후보).
8. **Ruling 후보 — 칸 문구**(스펙이 글자를 정하지 않은 곳)
   1. A-209 `errors.webhook_key` 「보안 키는 64자 16진수입니다」. 작업 로그 화면의 동작 이름 `payment.resolve` 「PG 결과로 반영」(해석 1)
   2. A-508 `errors.from`·`errors.to`: 꼴 「날짜를 YYYY-MM-DD 로 넣으세요」, 시작 > 끝 `errors.from` 「시작일이 종료일보다 늦습니다」, 31일 초과 `errors.to` 「기간은 31일까지입니다」. `status` 가 셋 밖이면 `errors.status` 「상태가 올바르지 않습니다」
   3. A-508·A-603 `page` 가 0 이상 정수가 아니면 422 `errors.page` 「쪽 번호가 올바르지 않습니다」. 넘치는 쪽은 빈 `items`·`has_next` 거짓(Review Focus 4)
9. **반영의 응답 가르기**(스펙 PE-19) — `Settled.outcome`: `paid`·`awaiting_deposit`·`failed` → 200, `unchanged` → 409, `unknown` → `lookup` 이 `Unknown`·`BadKey`·`Declined` 면 502 아니면 409, `mismatch` → 502, `disabled` → 503, `error` → 500(`IllegalStateException`). 반영 앞 차례는 꼴(404) → 한도(429) → `payment.view`(403) → 행 없음(404) → `kind`·`status`(409). 반영은 GET 목록과 같은 관리자 한도에 센다.
10. **A-603 의 429** — 스펙 3절은 401·403 만 적었으나 관리자 경로 IP 한도(`adminIp`)는 모든 관리자 경로에 걸린다(3-D A-209 GET 이 429 를 적은 꼴). 422(`page`)와 함께 OpenAPI 에 적는다.
11. **프런트 경로**(스펙 6절)
    - `AdminLayout.tsx:36` 경로 형에 `"shop/payments" | "shop/webhooks"`, `:38` 권한 형에 `"payment.view"`. `:57`(결제 설정) 뒤에 `{ path: "shop/payments", name: "결제 목록", perm: "payment.view", menu: true, shop: true, element: <ShopScreen screen="payments" /> }`, `{ path: "shop/webhooks", name: "웹훅 이력", perm: "payment.view", menu: true, shop: true, element: <ShopScreen screen="webhooks" /> }` — 상품·카테고리가 마지막 둘(3-C Ruling 28).
    - `features/admin/shop/index.tsx` `SCREENS` 에 `payments: PaymentsPage, webhooks: WebhooksPage`.
    - 쿼리 키: `["shop", "admin", "payments", from, to, status, page]`, `["shop", "admin", "webhooks", page]`. 반영 성공 뒤 `["shop", "admin", "payments"]` 를 무효화한다.
    - 반영 단추는 `resolvable && can?.["order.update"] === true` 일 때만(서버가 막는다 — 화면은 게이트).
12. **9절 실측의 자리**(스펙 10절 Task 1 행) — Task 1 은 처리기 없이 잴 수 있는 1(API·매처 단위)·3·4·5·6·7·8·9(매처·필터·방화벽 대리)·10 과 계획이 더한 11 을 잰다. 처리기가 있어야 하는 2(`byte[]` 변환기)와 9 의 「처리기에 닿는가」는 Task 6 Step 1 이다.

## 스펙의 자리 가정 정정(코드에서 확인)

| 가정 | 실제 | 이 계획 |
|---|---|---|
| 스펙 PE-26 「`csrf.spa()` 에 `ignoringRequestMatchers(POST …)` 한 줄」 | Spring Security 7 의 `PathPatternRequestMatcher.pathPattern(HttpMethod, String)`(= `withDefaults().matcher(…)`, 패키지 `org.springframework.security.web.servlet.util.matcher`) — context7 `/spring-projects/spring-security` 에서 확인. `spa()` 뒤에 이어 부를 수 있는지는 Task 1 실측 1 | `.csrf(c -> c.spa().ignoringRequestMatchers(PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/api/webhooks/payment/{pg}")))` |
| 스펙 2.3 `release` 의 재고 문장 공유 | `PaymentExpiry.java:38-45` 의 `LOCK_PRODUCTS`·`LOCK_VARIANTS`·`RESTORE` 는 `private static final` | `static final`(package-private)로만 바꾼다. 글자 그대로 |
| 스펙 PE-4 의 가짜 어댑터 「결과를 시험이 정한다」 | `FakeGateway.verifyWebhook`(:124-127)은 빈 `Optional`, `cancel`(:110-114)은 늘 `Unknown` | 해석 2 |
| 스펙 P3E-3 ⑥ 「토스 판정을 쓰는 시험 공장」 | 시험 소스의 `dev.ondolithj.commerce` 아래 `@Configuration` 금지(3-D Global Constraints), `TossGateway` 는 package-private | `TossGateway.verify(…)` 를 package-private static 으로 두고 인스턴스 메서드가 부른다. 시험은 `FakeGateway.onVerify = TossGateway::verify` |
| 스펙 PE-17 「관리자마다 분당 10쪽」의 한도 장치 | `PaymentController.limiter`(분당 `RateLimiter` 필드 — `:194`) 꼴이 있다. `hourlyLimiter` 빈은 시간당 | `ReconcileController.limiter` 필드(상수·설정) |
| 스펙 PE-24 성공 화면 문구 | `PaymentResult.tsx:63` 은 「입금을 기다리고 있습니다」 한 줄 | 그 줄을 스펙 PE-24 의 두 문장으로. `PaymentResult.test:94` 는 부분 일치라 그대로 |

## Review Focus

완료 기준 시험이 직접 다루지 않지만 사람이 쓰다가 부딪힐 입력이다. 각 시험은 소유 Task 에 넣었다.

1. **관리자가 「PG 결과로 반영」을 빠르게 두 번 누른다.** 요청 중에는 단추가 꺼져 POST 가 한 번이고, 서버는 두 요청이 와도 전이·작업 로그가 한 번이다(P3E-8 동시 반영).
   - → Task 7 `PaymentsPage.test` 「반영_중에는_단추가_꺼지고_POST_는_한_번」
2. **기간을 같은 날 하루(`from = to`)나 오늘 뒤의 날짜로 고른다.** 그날 0시~다음날 0시 행이 나오고 미래 날짜도 422 가 아니다.
   - → Task 5 `ReconcileApiTest` 「같은_날_from_to_는_그날_하루이고_미래_날짜도_200」
3. **서명은 맞는데 본문이 JSON 배열·UTF-8 BOM 으로 시작한다.** 400(`shape`)이고 500 이 아니다.
   - → Task 2 `TossGatewayTest` 「서명이_맞은_JSON_배열과_BOM_은_shape」
4. **쪽 번호를 손으로 고친다**(`page=999`·`-1`·`abc`). 넘치면 빈 목록 200, 음수·글자는 422 `errors.page`(해석 8-3) — A-508·A-603 모두.
   - → Task 5 「쪽_번호가_넘치면_빈_목록이고_음수와_글자는_422」
5. **관리자가 보안 키를 대문자 16진수로 붙여 넣는다.** 저장되고(칸 검사 `[0-9a-fA-F]`), hex 해석의 서명은 소문자 키와 같아 통과한다.
   - → Task 2 「대문자_hex_보안_키도_hex_해석_서명이_통과」, Task 3 「보안_키는_대문자_16진수도_저장된다」

---

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리** — `git status` 가 깨끗하고 `git branch --show-current` 가 `feat/phase3e-webhook-recon` 이다(이 계획 커밋 위). rebase·reset 하지 않는다.
- [ ] **Step 2: 번호·의존성** — `ls src/back/src/main/resources/db/migration | sort -V | tail -1` 이 `V24__payments.sql`. `git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 은 PR 끝까지 비어 있어야 한다.
- [ ] **Step 3: 기준값** — 결정 문서 「Phase 3-D 구현 결과」 숫자를 쓴다(다시 재지 않는다).
  - 시험: 셸 355, 백엔드 1,573(107 클래스), 프런트 1,035(83 파일), E2E 91
  - 묶음: `index` 318.36 kB, `useSave` 2.86 kB, `AdminGate` 98.08 kB, `shop` 36.83 kB, `storefront` 22.47 kB, `pay` 1.49 kB

---

## 백엔드 — 묶음 A1(Task 1~3)

### Task 1: 실측·V25·권한 (스펙 9절, 4절, PE-23, P3E-1, 해석 1·12)

**Files:**
- Create: `src/back/src/main/resources/db/migration/V25__webhooks.sql`(스펙 4절 SQL 그대로), 임시 `src/back/src/test/java/dev/ondolithj/commerce/payment/Measure3eTest.java`(Step 2 뒤 지운다)
- Modify: `auth/Permission.java`(끝 둘), `shared/OperationLog.java:54`(뒤에 `PAYMENT_RESOLVE`)
- Modify 시험: `MigrationTest`(:77·:274, :1112 뒤), `admin/SystemApiTest:61`, `auth/MeTest:90`·`:157-161`, `admin/RolesApiTest:633-636`, `LauncherTest:79`

**Interfaces:**
- Consumes: `AuthFixture.startShop`·`db()`·`sql`·`awaitLockWaiters`, `MigrationTest` 의 `rows`·`exec`·`violates`(「V24_…」 꼴), V23 `commerce_refuse_change()`
- Produces: V25 표·제약(`webhook_events_pg_check`·`_event_id_check`·`_event_type_check`·`_status_check`·`_outcome_check`·`_outcome_status_check`·`_order_fkey`·`_payment_fkey`), 색인(`webhook_events_pg_event_key`·`_received_idx`·`_created_idx`·`_failed_idx`·`payments_pending_idx`), 트리거(`webhook_events_no_delete`·`_no_update_cols`·`_final`), `Permission.PAYMENT_VIEW`·`ORDER_UPDATE`, `Action.PAYMENT_RESOLVE`, ledger 의 실측 결과

- [ ] **Step 1: V25 — 실패하는 시험 → 구현 → Green**
  - `MigrationTest` 「V25_웹훅_표의_제약과_트리거와_색인과_권한이_스펙_그대로다」 — 스펙 P3E-1 목록 전부(시드는 SQL — 주문·결제 행은 「V24_…」 꼴). 23514 갈래(제약 이름까지), 23505(같은 `(pg, event_id)` — 다른 `pg` 는 지남), 23503 둘, P0001(DELETE, 정해진 칸 여덟을 하나씩 같은 값으로, `done → received`·`failed → done`·끝난 행의 `outcome`), 지나는 것(`received → done`+`outcome`, `received → failed`, 끝난 행의 `updated_at`), `pg_indexes` 로 색인 다섯과 부분 색인 술어, `payment.view`·`order.update` 가 operator 에만 있다.
  - 판 목록 `"25"`(`MigrationTest`·`SystemApiTest`), `MeTest`·`RolesApiTest`·`LauncherTest#P3A1_9_cms*`(해석 1).
  - Red: `-Dtest='MigrationTest,SystemApiTest'` — V25 가 없다. V25·`Permission` 둘·`Action` 하나를 넣고 `-Dtest='MigrationTest,SystemApiTest,MeTest,RolesApiTest,LauncherTest#P3A1_9_cms*'` Green. 기존 「V24_…」 등 무수정 통과.
- [ ] **Step 2: 실측(스펙 9절 + 해석 12) — 임시 `Measure3eTest`**(항목마다 메서드 하나, 결과는 출력으로 본다. 키·서명·본문을 찍지 않는다)
  1. CSRF: `PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/api/webhooks/payment/{pg}")` 가 컴파일되고 `MockHttpServletRequest`(POST, URI `/api/webhooks/payment/toss`)에 참·`/api/webhooks/payment/toss/x`·GET 에 거짓인가. `spa()` 의 반환형에 `ignoringRequestMatchers` 가 있는가(context7 와 함께).
  3. JDK 25 `Mac.getInstance("HmacSHA256")`·`HexFormat.of().parseHex` 가 대문자 hex 를 받는가, 64 KiB 본문 서명 비용(`System.nanoTime` 열 번 평균 — 숫자를 적는다).
  4. 원시 연결 c1 이 주문 행 `FOR NO KEY UPDATE` 를 쥔 동안 c2 의 `webhook_events` INSERT(주문·결제 FK)가 기다리지 않고 끝나는가.
  5. 트랜잭션 관리자 빈의 형(`f.ctx.getBean(PlatformTransactionManager.class).getClass()`), 지연 제약 트리거(`CREATE CONSTRAINT TRIGGER … DEFERRABLE INITIALLY DEFERRED` — 임시 표)의 커밋 실패가 `TransactionTemplate` 밖으로 어떤 형(`DataAccessException` 하위인가 `TransactionSystemException` 인가)으로 나오는가. 결과로 Task 2 의 M-2 시험 꼴(트리거 / 풀 고갈)을 정한다(스펙 9절 5).
  6. `OffsetDateTime.parse("2024-09-05T12:19:21+09:00")`·소수 초·오프셋 없는 글자.
  7. `SELECT left(?::jsonb::text, 4096)` 에 한글 5,000자 원문 — 글자 단위인가.
  8. `make_interval(hours => ?)` 에 `int` 매개변수.
  9. 퍼센트 인코딩(대리): (ㄱ) 1 의 매처가 `requestURI = "/api/webhook%73/payment/toss"`(`servletPath` 는 디코딩한 값)에 참인가. (ㄴ) `RequestSizeLimit.limit` 가 그 URI 에 `MAX` 인가. (ㄷ) 앱에 `GET /api/shop/car%74`(기존 처리기 `/api/shop/cart` 의 인코딩 변형)를 보내 방화벽·MVC 가 지나 그 처리기에 닿는가(응답 코드).
  10. 스펙 2.4 `PICK` 의 PG 기한 가드: `dueDate` 가 `now`·`infinity`·`2026-13-45T00:00:00+09:00`·숫자·없음인 행과 정상 행을 함께 넣고 질의가 오류 없이 정상 행만 기한으로 고르는가, `LEAST(x, NULL)` 이 `x` 인가.
  11. (계획이 더함) `@Value` 로 `Duration[]` 에 `0s,0s,0s` 가 바인딩되는가(`MailQueue` 꼴 — `ConversionService` 로 직접 바꿔 본다).
  - 결과를 ledger 의 Task 1 줄 아래 「실측」 들여쓴 줄로 적는다. **추정과 다르면** 스펙 9절 머리 문장대로 그 결정의 처분을 다시 정한다. **4 가 기다리면(웹훅 수신이 승인·만료를 기다린다), 10 이 질의 오류이면 멈춰 보고한다.**
  - `Measure3eTest.java` 와 임시 표를 지우고 `git status` 에 남지 않음을 본다.
- [ ] **Step 3: 변이** — V16 V25 의 `webhook_events_final` 줄 빼기 → 「V25_…」 Red(`done → received` 지남).
- [ ] **Step 4: 커밋** `결제 대사 1: V25 웹훅 수신 이력(pg·이벤트 키 UNIQUE·상태는 received 에서 한 번만·지우기와 정해진 칸 고치기 거부, received·실패 행 부분 색인, 결과 불명 결제 색인), 권한 payment.view·order.update 시드(operator), 작업 로그 payment.resolve` + ledger 줄(실측 포함)

### Task 2: 어댑터·가짜 확장·3-D 고침 (스펙 PE-4·5·7·12·13·16·23, 2.9, 5절, P3E-2·11, 해석 2, Review Focus 3·5)

**Files:**
- Modify: `commerce/payment/PaymentGateway.java`, `TossGateway.java`, `PaymentController.java`(`:108-109`, `:299`, `:316-320`, `:392-423`, `:470`)
- Modify 시험: `TossGatewayTest`(:186 지움, :313), `PaymentApiTest`(:1139 — 해석 1), `PaymentMaskTest`, `fixture/payment/FakeGateway.java`

**Interfaces:**
- Consumes: Task 1 실측 3·5·6
- Produces
  - 「3-E 에서 정한 것」의 `WebhookCheck`·`WebhookKind`·`WebhookEvent`·`verifyWebhook`, `PgPayment.depositExpired`
  - `static WebhookCheck TossGateway.verify(String webhookKey, Map<String, String> headers, byte[] body, Instant now)`(package-private — 인스턴스 `verifyWebhook` 이 부른다), `TIME_HEADER`·`SIGNATURE_HEADER`·`SKEW`
  - `static Verdict PaymentController.afterLookup(Outcome lookup, String paymentKey, String orderNo, long total)`, `static Verdict afterConfirm(Outcome confirm, Supplier<Outcome> lookup, String paymentKey, String orderNo, long total)` — 같은 결제 키·다른 주문번호면 `new Verdict(Kind.FAILED, null, "OTHER_ORDER")`
  - `FakeGateway` 확장(해석 2) — Task 4~6 이 쓴다

- [ ] **Step 1: 실패하는 시험**
  - `TossGatewayTest`(앱 없이. 서명은 시험 도우미 `static String sign(byte[] key, byte[] body, String time)` = `"v1:" + base64(HMAC-SHA256(key, body ‖ ":" ‖ time))`)
    - 「P3E_2_서명_하나_통과_둘_가운데_둘째만_맞아도_통과」, 「P3E_2_v2_만_base64_아님_빈_헤더는_signature_또는_no_header」, 「P3E_2_본문_한_바이트나_시각_한_자를_바꾸면_signature」
    - 「P3E_2_시각은_4분59초_통과_5분1초는_앞뒤_모두_time」(`now` 주입), 「P3E_2_오프셋_없는_시각과_헤더_없음은_Rejected」
    - 「P3E_2_hex_를_푼_32바이트와_글자_그대로_키의_서명이_모두_통과하고_다른_키는_signature」(R-4), Review Focus 5 「대문자_hex_보안_키도_hex_해석_서명이_통과」
    - 「P3E_2_서명이_틀린_본문이_JSON_이_아니어도_사유는_signature」, Review Focus 3 「서명이_맞은_JSON_배열과_BOM_은_shape」
    - 「P3E_2_결제_상태_알림은_PAYMENT_이고_이벤트_키에_결제_키와_상태」, 「P3E_2_입금_알림은_DEPOSIT_이고_이벤트_키에_주문번호_거래_키_상태」, 「P3E_2_CANCEL_STATUS_CHANGED_와_BILLING_DELETED_는_Ignored」, 「P3E_2_orderId_5자_65자_슬래시와_모르는_status_와_301자_키는_shape」
    - 「P3E_2_입금_대기_더하기_expired_참만_depositExpired_이고_상태는_WAITING」(거짓·없음·`DONE`+참은 거짓), :313 을 `PENDING` 으로(해석 1)
    - 「P3E_2_WebhookEvent_와_PgPayment_의_toString_에_secret_과_결제_키_전체가_없다」, 「P3E_2_비교는_MessageDigest_isEqual_이다」(`TossGateway.java` 소스에 `isEqual` 이 있고 `Arrays.equals`·`.equals(` 로 서명 바이트를 견주지 않는다 — grep)
  - `PaymentApiTest`(P3E-11)
    - 「P3E_11_조회가_같은_키_다른_주문번호면_failed_OTHER_ORDER_422_이고_새_키로_다시_승인하면_200」(`afterConfirm` 거절 뒤 조회 갈래와 키 없는 확인 갈래 둘), 「P3E_11_조회가_다른_키를_답하면_그대로_502_pending」
    - M-2: 중첩 클래스 「기록_연결_실패」 — Task 1 실측 5 의 꼴(지연 제약 트리거 또는 `--spring.datasource.hikari.maximum-pool-size=2`·`--spring.datasource.hikari.connection-timeout=250` 으로 띄워 `FakeGateway.hold` 동안 원시 연결로 풀을 쥔다)로 「P3E_11_승인_기록이_TransactionException_이면_500_RECORD_이고_pending_과_ERROR_한_줄」(`OutputCaptureExtension` — ERROR 줄에 주문 id, 원문이 남는지는 단언하지 않는다)
  - `PaymentMaskTest` 「P3E_11_accountNumber_와_customerName_은_대소문자와_중첩에서도_가린다」
- [ ] **Step 2: Red** — `-Dtest='TossGatewayTest,PaymentApiTest,PaymentMaskTest'`. Expected: 웹훅 타입 없음(컴파일), `OTHER_ORDER` 자리 502, 계좌번호가 그대로.
- [ ] **Step 3: 구현 → Green** — 스펙 PE-5 ①~⑦(본문 바이트 ‖ `:` ‖ 시각 글자, 키 두 해석, 서명 뒤에만 JSON — `TossGateway.JSON` 트리)·PE-7·5절, PE-16(`done()` 이 `depositExpired` 를 채운다, `state` 의 `PARTIAL_CANCELED` → `PENDING`), PE-12(호출처 `:316`·`:319-320`·`:408-409` 에 결제 키를 넘긴다)·PE-13(`:299`·`:470` 에 `TransactionException` — `failed` 의 인자형을 `RuntimeException` 으로 넓힌다), `CARD_KEYS` 둘. `FakeGateway` 는 해석 2(인터페이스 변경으로 `verifyWebhook` 시그니처가 바뀐다). 같은 명령 + `PaymentSettingsApiTest,PaymentExpiryTest,MoneyTest`. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩)
  - V1 `verify` 의 서명 비교가 늘 참 → 「P3E_2_본문_한_바이트…」 Red
  - V2 시각 5분 검사 빼기 → 「P3E_2_시각은…」 Red
  - V17 M-1 되돌리기(같은 키·다른 번호를 UNKNOWN 으로) → 「P3E_11_조회가_같은_키…」 Red
  - V18 M-2 되돌리기(`TransactionException` 을 잡지 않음) → 「P3E_11_승인_기록이…」 Red
- [ ] **Step 5: 커밋** `결제 대사 2: 웹훅 서명 검증(본문 바이트·발송 시각 5분·v1 여럿·보안 키 hex와 글자 둘 다·서명 뒤에만 해석, 결제·입금 알림과 무관한 종류), 가상계좌 만료는 depositExpired 칸으로·부분 취소는 정하지 못함, 3-D 고침(같은 키 다른 주문번호는 failed, 기록의 TransactionException, 계좌번호·예금주 가림), 가짜 PG 확장` + ledger 줄

### Task 3: A-209 보안 키·코어 셋 (스펙 PE-3·17·26, 2.6, P3E-10, P3E-3 ④⑤의 처리기 없는 쪽, 해석 5·8-1, Review Focus 5 서버 쪽)

**Files:**
- Modify: `commerce/payment/PaymentSettings.java`(`WEBHOOK_KEY`·`KEYS`·`read()` SQL·`active(Map)`·`webhookKey(Map)`), `PaymentSettingsController.java`(`PaymentView`·`PaymentInput`·`view`·`save`·422), `shared/SecurityConfig.java:53`, `shared/RequestSizeLimit.java:105-114`(·상수·클래스 주석 한 구절), `auth/RateLimitProperties.java`(끝 칸·주석 한 구절)
- Create 시험: `commerce/payment/WebhookApiTest.java`(이 Task 는 ④⑤의 처리기 없는 쪽만)
- Modify 시험: `PaymentSettingsApiTest`, `shared/RequestSizeLimitTest`, `auth/AuthFixture:57-61`, `auth/RateLimiterTest:104`, `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 2 의 `FakeGateway.WEBHOOK_KEY`·`configureWebhookKey`, Task 1 실측 1·9, 3-D `PaymentSettingsController.save` 의 차례(`:162-211`)
- Produces: `PaymentSettings.WEBHOOK_KEY`·`active(Map)`·`webhookKey(Map)`(해석 5), `RateLimitProperties.paymentReconcile()`, `RequestSizeLimit.WEBHOOK_PREFIX`·`WEBHOOK_MAX`

- [ ] **Step 1: 실패하는 시험**
  - `PaymentSettingsApiTest`(P3E-10)
    - 「P3E_10_보안_키_저장은_봉인되고_GET_은_webhook_key_set_뿐이다」(행이 `v1:` 로 시작·`Seal.open` 이 같은 값·응답에 키 글자 0회), 「P3E_10_보안_키_빈_칸은_그대로」, 「P3E_10_63자_65자_hex_아닌_글자는_422_webhook_key」, Review Focus 5 「보안_키는_대문자_16진수도_저장된다」
    - 「P3E_10_보안_키가_없어도_state_는_configured」(V21 이 Red 로 볼 시험 — 결제 준비·승인 200 은 `PaymentApiTest` 의 기존 시험이 이미 키 없이 돈다), 「P3E_10_운영자는_403_settings_denied」, 요약에 `payment.webhook_key` 이름만
  - `RequestSizeLimitTest` 「P3E_3_웹훅_접두_POST_는_64KiB_이고_인코딩_변형은_1MiB」(`limit` 단위 — `/api/webhooks/payment/toss`·`/api/webhooks/payment/toss/` 64 KiB, GET 1 MiB, `/api/webhook%73/payment/toss` 1 MiB — 실측 9 그대로 고정)
  - `WebhookApiTest`(`startShop`, `FakeGateway.configure`·`configureWebhookKey`. 처리기가 아직 없으므로 **처리기와 무관하게 참인 단언만** — Task 6 뒤에도 그대로 선다)
    - 「P3E_3_④_토큰_없는_웹훅_POST_는_CSRF_403_이_아니다_다른_공개_POST_와_변형은_403」(`POST /api/shop/payments/confirm`·`/api/shop/cart/items`·`/api/webhooks/payment/toss/x` 는 403), 「P3E_3_④_CSRF_제외는_SecurityConfig_에_정확히_하나」(소스 grep: `ignoringRequestMatchers` 1회·`"/api/webhooks/payment/{pg}"` 글자)
    - 「P3E_3_⑤_Content_Length_64KiB_더하기_1_은_413」, 「P3E_3_⑤_끝_슬래시_변형도_Content_Length_64KiB_더하기_1_에서_413」, 「P3E_3_⑤_정확히_64KiB_는_413_이_아니다」, 「P3E_3_응답에_SESSION_쿠키가_없고_세션_행이_그대로다」 — **chunked 는 이 Task 에 두지 않는다**: 필터는 chunked 를 읽힌 바이트로만 세는데 처리기가 없으면 본문을 읽지 않고 404 다(`RequestSizeLimitTest:293` 「설치_컨텍스트의_첨부_경로_2MiB_는_404_이고_본문을_읽지_않는다」와 같은 까닭). chunked 는 Task 6 이다
  - `OpenApiFileTest` — A-209 스키마의 `webhook_key`·`webhook_key_set`, 422 설명
- [ ] **Step 2: Red** — `-Dtest='PaymentSettingsApiTest,RequestSizeLimitTest,WebhookApiTest,OpenApiFileTest'`. Expected: 칸 없음, 403·1 MiB.
- [ ] **Step 3: 구현 → Green** — 해석 5·8-1, 자리 가정 정정 첫 행(CSRF 한 줄). `AuthFixture`·`RateLimiterTest` 인자. 「P3E_3_응답에_SESSION_쿠키가_없고_세션_행이_그대로다」는 스펙 9절 1 의 뒷부분을 잰 자리다 — 제외 경로에도 `XSRF-TOKEN` 이 실려(9절 1 결과) 주 세션 결정 (가)로 세션 쿠키 없음·세션 행 수 그대로만 본다. 같은 명령 + `RateLimiterTest,RateLimitTest,PaymentApiTest,CheckoutApiTest,MailApiTest,GuardCheckTest`, `gen:api`·`typecheck`. Expected: 실패 0(`CheckoutApiTest` 「P3C_20_…」 무수정).
- [ ] **Step 4: 변이**(하나씩)
  - V5 CSRF 제외를 `/api/**` 로 → 「P3E_3_④_토큰_없는…」 Red(다른 공개 POST 가 403 이 아님)
  - V6 64 KiB 갈래 빼기 → 「P3E_3_⑤_64KiB_더하기_1…」 Red
  - V21 보안 키를 `PaymentSettings.state` 의 `CONFIGURED` 조건에 넣기 → 「P3E_10_보안_키가_없어도…」 Red(그리고 `PaymentApiTest` 기존 시험이 503 으로 깨짐을 본다)
- [ ] **Step 5: 커밋** `결제 대사 3: 결제 설정의 웹훅 보안 키(64자 16진수·봉인·다시 보이지 않음·판정 밖), 웹훅 경로 하나만 CSRF 제외, 웹훅 접두 POST 64 KiB, 결제 대사 관리자 한도 칸` + ledger 줄
- [ ] **Step 6: 실측 결과 대조** — ledger 의 Task 1 실측 줄 가운데 Task 1~3 시험이 고정한 것(1·3·6·9 의 (ㄴ))에 「시험 <이름>이 고정」을 덧붙인다.
- [ ] **Step 7: (묶음 A1 끝) A1 범위 시험** — `-Dtest='MigrationTest,SystemApiTest,MeTest,RolesApiTest,LauncherTest#P3A1_9_cms*,TossGatewayTest,PaymentApiTest,PaymentMaskTest,PaymentSettingsApiTest,RequestSizeLimitTest,WebhookApiTest,RateLimiterTest,RateLimitTest,OpenApiFileTest,MoneyTest'`. Expected: 실패 0. 숫자를 ledger 에.

## 백엔드 — 묶음 A2(Task 4~6)

### Task 4: `PaymentLedger`·`DepositExpiry` (스펙 PE-11·14·15·16, 2.3·2.4·2.7, P3E-5·6, 해석 3)

**Files:**
- Create: `commerce/payment/PaymentLedger.java`, `commerce/payment/DepositExpiry.java`
- Modify: `commerce/payment/PaymentExpiry.java:38-45`(`private` 만 뗀다)
- Create 시험: `commerce/payment/PaymentLedgerTest.java`(P3E-5), `commerce/payment/DepositExpiryTest.java`(P3E-6)

**Interfaces:**
- Consumes: Task 2 의 `afterLookup(…, paymentKey, …)`·`Verdict`·`Kind`·`depositExpired`·`FakeGateway`(`onLookup`·`onCancel`·`CANCEL_ARGS`·`hold`·`ENTERED`·`done` 여섯 칸), Task 3 의 `PaymentSettings.active()`, 3-D `PaymentController.mask`·`FINISH` 글자, `OrderStatus.move`, `PaymentExpiry.LOCK_PRODUCTS`·`LOCK_VARIANTS`·`RESTORE`·`sweep()`, `AuthFixture.awaitLockWaiters`
- Produces: 해석 3 의 `PaymentLedger`(`Settled`·`settle`·`record`·`release`·`pgStatus`), `DepositExpiry.sweep()`·`clock`·`CAP_HOURS`·`PICK`

- [ ] **Step 1: 실패하는 시험**(`startShop` + `lock_timeout`, 시간이 지난 행은 `created_at` 을 과거로 넣은 SQL 행, `@AfterEach` TRUNCATE·`FakeGateway.reset()`. `sweep()`·`settle()` 을 바로 부르고 **DB 상태를 단언한다**)
  - `PaymentLedgerTest`(P3E-5 — 웹훅 대신 `settle(id, false, …)` 을 바로 부른다. 같은 문장이다 — 스펙 10절)
    - 「P3E_5_원시_연결이_주문을_쥐고_paid_로_바꾸면_settle_은_기다린_뒤_unchanged_이고_전이는_한_번」(`awaitLockWaiters(1)`)
    - 「P3E_5_awaiting_deposit_에_ABORTED_를_웹훅과_반영이_함께_적어도_재고는_한_번」(`settle(…, false)` 과 `settle(…, true)` 를 원시 연결이 주문을 쥔 동안 둘 다 기다리게 한 뒤 놓는다)
    - 「P3E_5_settle_이_failed_로_내린_뒤_결제대기_만료가_재고를_한_번_푼다」
    - **「P3E_5_settle_먼저_paid_뒤_승인_요청은_200_paid_confirm_1회」**(V35 — `FakeGateway.hold` 로 `confirm` 을 붙잡은 동안 `settle` 이 조회 `DONE` 으로 적고 놓는다. 결제 `approved` 한 번·주문 전이 한 번·ERROR 0)
    - 「P3E_5_WAITING_은_payment_pending_을_awaiting_deposit_으로_secret_을_남기고_이미_awaiting_이면_unchanged」, 「P3E_5_byAdmin_의_전액_취소는_failed_이고_awaiting_deposit_이면_재고까지_웹훅은_unknown」, 「P3E_5_부분_취소와_WAITING_더하기_만료_칸은_어느_쪽도_적지_않는다」, 「P3E_5_기록_DB_오류는_error_이고_되돌린다」(시험 트리거)
  - `DepositExpiryTest`(P3E-6 그대로. `f.ctx.getBean(DepositExpiry.class).clock = Clock.fixed(…, ZoneId.of("Asia/Seoul"))`)
    - 「P3E_6_상한_지난_셋_WAITING_이면_cancel_한_번_CANCELED_면_payment_failed_와_재고」(멱등키 `deposit-expire-<id>-<yyyyMMdd>`·금액 null), 「P3E_6_조회_DONE_이면_paid_재고_그대로_cancel_0」
    - 「P3E_6_cancel_Unknown_뒤_WAITING_이면_그대로_updated_at_밀림_같은_날_같은_키_하루_넘기면_다른_키」, 「P3E_6_cancel_Declined_뒤_DONE_이면_paid」, 「P3E_6_처음_조회_CANCELED_도_cancel_을_부른다」
    - 「P3E_6_처음_만료_칸도_cancel_을_먼저_부르고_재조회_만료_칸이면_로컬_만료_아니면_그대로」(I-2), 「P3E_6_재조회_PARTIAL_CANCELED_는_그대로」(I-3)
    - 「P3E_6_PG_기한이_상한보다_이르면_그때_골라지고_늦으면_상한이며_꼴이_아닌_기한은_질의를_깨지_않는다」(I-5 — 저장 원문 `virtualAccount.dueDate`)
    - 「P3E_6_상한_전_payment_pending_결제_사용_안_함은_호출_0」, 「P3E_6_21건_가운데_앞_20건이_늘_Unknown_이면_다음_회차에_21번째」
    - 경쟁: 「P3E_6_원시_연결이_주문을_쥐고_paid_로_바꾸면_release_는_0행_재고_그대로」, 「P3E_6_상품_지우기가_상품과_조합을_쥔_동안_release_는_상품에서_기다리고_40P01_이_없다」, 「P3E_6_한_행의_예외는_삼키고_나머지를_처리하며_WARN_한_줄」
- [ ] **Step 2: Red** — `-Dtest='PaymentLedgerTest,DepositExpiryTest'`. Expected: 클래스 없음.
- [ ] **Step 3: 구현 → Green** — 스펙 2.3 표·2.4 차례 그대로, 해석 3. `PaymentLedger.release` 와 `record` 의 FAILED + `awaiting_deposit` 은 같은 private 몸(주문 잠금 → 결제 `pending` 확인 → `move` → 상품 → 조합 → 재고 → 비교-교환)을 쓴다. 같은 명령 + `PaymentExpiryTest,PaymentApiTest`. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩)
  - V8 취소가 불명·거절이면 로컬 만료 → 「P3E_6_cancel_Declined_뒤_DONE…」 Red(`paid` 자리 `payment_failed`)
  - V9 조회 `DONE` 이어도 취소·만료로 → 「P3E_6_조회_DONE…」 Red
  - V10 `release` 의 주문 행 잠금·상태 술어 빼기 → 「P3E_6_원시_연결이…」 Red(재고 두 번)
  - V11 `settle` 의 주문 행 잠금과 결제 비교-교환 술어 빼기 → 「P3E_5_awaiting_deposit_에_ABORTED…」 Red
  - V19 확인 시각 밀기 빼기 → 「P3E_6_21건…」 Red
  - V20 재조회의 「입금 대기 + `depositExpired` → 로컬 만료」 빼기 → 「P3E_6_처음_만료_칸도…」 Red
  - V33 `PICK` 의 `LEAST` 둘째 항 빼기 → 「P3E_6_PG_기한이…」 Red
  - V34 멱등키의 날짜 빼기 → 「P3E_6_cancel_Unknown…하루_넘기면_다른_키」 Red
  - V35 3-D `record` 의 「이미 `paid`·`awaiting_deposit` 면 그 결과」(`PaymentController.java:458-460`) 빼기 → 「P3E_5_settle_먼저…」 Red(200 자리 500)
- [ ] **Step 5: 커밋** `결제 대사 4: 장부 한 곳(조회 한 번 → 3-D 판정 → 주문 행 잠금 뒤 비교-교환, 입금대기 실패는 재고까지 같은 트랜잭션, 반영만 전액 취소와 조건부 없음을 닫음), 입금 기한(24시간과 PG 기한 중 이른 쪽, 조회 → 우리 취소 → 재조회, 날짜 멱등키, PG 답 뒤에만 결제실패·재고)` + ledger 줄

### Task 5: ▶ A-508·A-603 (스펙 PE-17~22, 2.5, P3E-7·8·9·12, 해석 7~11, Review Focus 2·4)

**Files:**
- Create: `commerce/payment/ReconcileController.java`, 시험 `commerce/payment/ReconcileApiTest.java`
- Modify 시험: `auth/ReauthTargetsTest:50`, `commerce/GatingTest`, `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 4 의 `PaymentLedger.settle`·`pgStatus`·`Settled`, Task 3 의 `limits.paymentReconcile()`·`PaymentSettings.active()`, Task 1 의 `PAYMENT_VIEW`·`ORDER_UPDATE`·`PAYMENT_RESOLVE`·V25, `OperationLog.recordInTx`, `ApiErrors.tooMany`, `ClientIp.of`
- Produces: 「3-E 에서 정한 것」의 레코드 다섯·문구, `ReconcileController.diff`·`resolvable`(해석 7), `budget`·`clock`·`limiter`

- [ ] **Step 1: 실패하는 시험** — `ReconcileApiTest`(`startShop` + `lock_timeout`. `clock` 은 `Clock.fixed(…, ZoneId.of("Asia/Seoul"))`, 행은 SQL)
  - P3E-7: 「P3E_7_기본은_오늘까지_7일_31일_통과_32일_from_뒤집힘_422_to_만이면_7일_전」, 「P3E_7_기간_밖_pending_이_맨_앞」, 「P3E_7_45행은_20_20_5_이고_다음_쪽_표지」, 「P3E_7_기록_실패_꼴은_paid_not_recorded_resolvable」, 「P3E_7_차이_표의_칸마다」(`@ParameterizedTest` — `diff`·`resolvable` 를 앱 없이, 2.5 표 스물넷 칸 + `other_order`·`amount_mismatch`·`lookup_failed`·`bad_key`·`not_checked`), 「P3E_7_pg_not_found_의_resolvable_은_payment_pending_원문_상태_없음_41분만」, 「P3E_7_pg_pending_의_pg_status_는_조회_원문_글자」, 「P3E_7_BadKey_뒤_행은_not_checked_이고_조회_0」, 「P3E_7_예산을_넘으면_뒤_행은_not_checked」(`budget` 을 짧게·가짜 조회 지연), 「P3E_7_결제_사용_안_함이면_조회_0_모두_not_checked」, 「P3E_7_한도_2_면_셋째_GET_은_429_조회_0_다른_관리자는_따로」(중첩 클래스 — `--ondolithj.rate-limit.payment-reconcile=2`), 「P3E_7_재시도까지_실패한_웹훅이_있으면_webhook_failed」, 「P3E_7_응답에_결제_키_전체_secret_원문이_없다」, 「P3E_7_payment_view_없으면_403」
  - P3E-8: 「P3E_8_pending_DONE_반영은_200_paid_와_작업_로그_한_행이고_기록이_실패하면_되돌린다」(시험 트리거 `BEFORE INSERT ON operation_logs … WHEN (NEW.action = 'payment.resolve')`), 「P3E_8_awaiting_ABORTED_는_failed_와_재고」, 「P3E_8_NotFound_41분_payment_pending_은_failed_NOT_FOUND_뒤_만료가_재고를_39분은_409」, **「P3E_8_awaiting_deposit_과_원문_DONE_의_NotFound_41분은_409_그대로」**(I-1), **「P3E_8_전액_CANCELED_는_200_failed_부분_취소와_IN_PROGRESS_는_409」**(I-3), **「P3E_8_WAITING_더하기_만료_칸은_409_재고_그대로」**(I-2), 「P3E_8_Unknown_502_같은_키_다른_번호는_200_failed」, 「P3E_8_order_update_없으면_403_조회_0」, 「P3E_8_payment_view_없으면_403」, 「P3E_8_끝난_결제_교환차액_409_없는_결제_꼴_아닌_id_404」, 「P3E_8_결제_사용_안_함_503_조회_0」, 「P3E_8_CSRF_없으면_403」, 「P3E_8_두_관리자_동시는_하나만_전이와_작업_로그」(원시 연결이 주문 행을 쥔 채 둘 → `awaitLockWaiters(2)`)
  - P3E-9: 「P3E_9_received_가_먼저_failed_는_강조만_쪽_100_다음_쪽」, 「P3E_9_원문_5000자는_앞_4096자와_payload_cut」, 「P3E_9_저장된_secret_은_가림」, 「P3E_9_payment_view_없으면_403」
  - Review Focus 2 「같은_날_from_to_는_그날_하루이고_미래_날짜도_200」, 4 「쪽_번호가_넘치면_빈_목록이고_음수와_글자는_422」(A-508·A-603)
  - `ReauthTargetsTest` — 해석 1 의 한 줄(기존 분류 시험이 새 경로로 Red)
  - `GatingTest` 「P3E_12_cms_에서_대사_경로_셋은_지어낸_경로와_같은_404_몸」(GET 둘·CSRF 를 실은 POST 반영)
  - `OpenApiFileTest` — 경로 셋·스키마 다섯·응답 코드 집합(해석 10), `example` 없음
- [ ] **Step 2: Red** — `-Dtest='ReconcileApiTest,ReauthTargetsTest,GatingTest,OpenApiFileTest'`. Expected: 경로 404, 미분류 POST. `P3E_12_…` 는 처음부터 Green(회귀 방지).
- [ ] **Step 3: 구현 → Green** — 스펙 2.5 질의 글자, 해석 7~10. 같은 명령 + `LauncherTest`(**「P3A1_9_shop_…」 이 여기서 Green** — 해석 1), `PaymentLedgerTest`, `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩)
  - V12 반영의 `order.update` 검사 빼기(애너테이션을 `PAYMENT_VIEW` 로) → 「P3E_8_order_update_없으면…」 Red
  - V13 `pending OR` 를 기간 안으로 → 「P3E_7_기간_밖_pending…」 Red
  - V14 관리자 한도 빼기 → 「P3E_7_한도_2…」 Red
  - V15 예산 검사 빼기 → 「P3E_7_예산을_넘으면…」 Red
  - V24 `TossGateway.state` 의 `PARTIAL_CANCELED` 를 CANCELLED 로 → 「P3E_8_전액_CANCELED…부분_취소…」 Red(409 자리 200), `TossGatewayTest` :313 도 Red 임을 본다
  - V26 「없음 + 40분」 빼기 → 「P3E_8_NotFound_41분…39분은_409」 Red
  - V27 「`payment_pending`·원문 상태 없음」 빼기 → 「P3E_8_awaiting_deposit_과_원문_DONE…」 Red
  - V28 `depositExpired` 를 `settle` 에서도 FAILED 로 → 「P3E_8_WAITING_더하기_만료_칸…」 Red
  - V32 반영의 전액 취소 → FAILED 빼기 → 「P3E_8_전액_CANCELED…」 Red(200 자리 409)
- [ ] **Step 5: 커밋** `결제 대사 5: 결제 목록 A-508(기간 기본 1주·상한 31일·결과 불명 맨 앞·쪽 20·예산 20초·키 거부에서 멈춤·관리자 분당 10쪽, 차이 표 전 칸, PG 결과로 반영 — order.update·같은 트랜잭션 작업 로그·전액 취소와 조건부 없음만 닫음), 웹훅 이력 A-603(received 먼저·앞 4,096자)` + ledger 줄

### Task 6: ▶ 웹훅 수신·처리 큐·백엔드 전체 (스펙 PE-2~10·25·26, 2.1·2.2, P3E-3·4·16·12(웹훅), 9절 2·9 끝, 해석 4·6)

**Files:**
- Create: `commerce/payment/WebhookController.java`(`@RestController`, `DisposableBean`)
- Modify 시험: `commerce/payment/WebhookApiTest`(Task 3 의 클래스에 더한다), `commerce/GatingTest`, `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 2 의 `verifyWebhook`·`WebhookCheck`·`FakeGateway.onVerify`·`TossGateway.verify`·`lookupHold`, Task 3 의 `PaymentSettings.read`·`active(Map)`·`webhookKey(Map)`, Task 4 의 `PaymentLedger.settle`, Task 5 의 A-508 `webhook_failed`, 3-D `PaymentController.ORDER_NO`·`mask`
- Produces: `receive`·`enqueue`·`process`·`requeue`(해석 4·6), 처리기 첫 줄 `MAX_BODY`

- [ ] **Step 1: 실측(스펙 9절 2·9 끝)** — 임시 메서드(결과를 적은 뒤 지운다): `Content-Type: application/json` 본문이 `byte[]` 로 바이트 그대로 오는가(Jackson 이 가로채지 않는가), `/api/webhook%73/payment/toss`·`/api/webhooks/payment/tos%73` 이 이 처리기에 닿는가·CSRF 가 먼저인가. 결과로 P3E-3 ⑤ 의 `%73` 단언 코드와 V29 의 기대를 정해 ledger 에 적는다. **`byte[]` 가 바뀌어 오면 멈춰 보고한다**(PE-5 ③).
- [ ] **Step 2: 실패하는 시험** — `WebhookApiTest` 에 더한다(시험 서명은 `FakeGateway.onVerify` 가 정한다. ⑥·누설만 진짜 판정. 처리 결과는 행의 `status` 를 **상한 있는 폴링**으로 기다린다 — 10초, 50ms 간격, `sleep` 한 번에 기대지 않는다)
  - P3E-3: 「P3E_3_①_같은_본문_두_번은_둘_다_200_행_하나_조회_한_번」, 「P3E_3_①_원시_연결이_INSERT_를_쥔_동안_같은_이벤트는_기다린_뒤_200_중복」(`awaitLockWaiters(1)`), 「P3E_3_②_Rejected_는_400_빈_본문_행_0_조회_0」, 「P3E_3_②_보안_키_없음_400」, 「P3E_3_②_서명이_맞고_주문번호가_없으면_400_행_0」, 「P3E_3_②_입금_알림의_secret_다름_아직_없음은_400」, 「P3E_3_②_우리_주문의_모르는_결제_키와_Ignored_는_200_행_0」, 「P3E_3_⑤_정확히_64KiB_는_200」, 「P3E_3_⑤_chunked_64KiB_더하기_1_은_413」(처리기가 `byte[]` 를 읽어야 필터의 셈이 413 을 낸다. 끝 슬래시 변형은 처리기에 닿지 않아 Task 3 의 Content-Length 갈래로만 본다), 「P3E_3_⑤_인코딩_경로의_64KiB_더하기_1_은_<Step 1 결과>」, 「P3E_3_404_는_pg_paypal_과_결제_사용_안_함」, 「P3E_3_응답에_SESSION_쿠키_없고_세션_행_수_그대로」(XSRF-TOKEN 은 실릴 수 있다 — 스펙 9절 1 결과), 「P3E_3_거부_30번은_WARN_한_줄과_삼킨_수_한_줄이고_본문_헤더_결제_키가_없다」(`OutputCaptureExtension`), 「P3E_3_⑥_진짜_서명은_한글_é_줄바꿈_탭_빈칸_둘_본문을_200_행_하나로_빈칸_하나를_지우면_400」(`FakeGateway.onVerify = TossGateway::verify`)
  - P3E-4: 「P3E_4_pending_결제의_DONE_은_paid_approved_행_done_paid」, 「P3E_4_WAITING_은_awaiting_deposit」, 「P3E_4_본문_status_DONE_인_입금_알림인데_조회_WAITING_이면_paid_가_아니다」, 「P3E_4_금액이_다르면_그대로_mismatch_ERROR_다시_시도_없음」, 「P3E_4_이미_approved_면_조회_0_unchanged」, 「P3E_4_상태_알림과_입금_알림은_행_둘_조회_한_번」, 「P3E_4_처리_예외는_응답_200_이고_행_failed_error」, 「P3E_4_WAITING_더하기_만료_칸은_awaiting_deposit_재고_그대로」, 「P3E_4_전액_CANCELED_는_그대로_unknown」
  - 중첩 클래스 「재시도_간격_0」(`--ondolithj.webhook.retry-delays=0s,0s,0s`): 「P3E_4_Unknown_둘_뒤_DONE_은_paid_조회_셋」, 「P3E_4_늘_Unknown_이면_조회_넷_행_failed_unknown_A508_webhook_failed」, 「P3E_4_requeue_는_2분_묵은_received_만_처리한다」(30초 된 행은 그대로)
  - 중첩 클래스 「용량_1」(`--ondolithj.webhook.queue-capacity=1`): 「P3E_4_처리를_붙잡은_채_둘을_더하면_셋째는_received_와_WARN」(`lookupHold`·`LOOKUP_ENTERED`, `finally` 에서 놓는다)
  - P3E-16 「P3E_16_고유한_가짜_보안_키가_출력_응답_작업_로그_openapi_webhook_events_에_0회」(저장·서명 맞음·틀림·처리를 지나는 동안 — 진짜 판정)
  - `GatingTest` 「P3E_12_cms_에서_토큰_없는_웹훅_POST_의_404_몸은_토큰을_실은_지어낸_경로_POST_와_같다」(cms 에서도 CSRF 제외는 걸리므로 웹훅 쪽은 토큰 없이 404 다. 지어낸 경로를 토큰 없이 보내면 403 이라 비교 대상은 토큰을 실은 POST — 경로 치환 뒤 같은 몸), `GatingTest` 「P3D_24_…」 그대로(본 소스 구현은 `TossGateway` 하나)
  - `OpenApiFileTest` — 웹훅 경로(맨 끝)·응답 코드 집합·설명 「응답 본문이 없다, 400 사유를 알리지 않는다」
- [ ] **Step 3: Red** — `-Dtest='WebhookApiTest,GatingTest,OpenApiFileTest'`. Expected: 경로 404(Task 3 의 단언은 그대로 Green), 스키마 없음.
- [ ] **Step 4: 구현 → Green** — 스펙 2.1·2.2 차례 그대로, 해석 4·6, 로그 PE-25(처리기 안의 시각·셈 두 칸 — 새 클래스 없음). 같은 명령 + `ReconcileApiTest,PaymentLedgerTest,RequestSizeLimitTest`, `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 5: 변이**(하나씩)
  - V3 V25 UNIQUE 를 빼고 INSERT 를 `ON CONFLICT` 없이 → 「P3E_3_①_같은_본문…」 Red(행 둘·조회 둘), `MigrationTest` 「V25_…」 도 Red
  - V4 처리가 조회를 건너뛰고 본문 `status` 로 전이 → 「P3E_4_본문_status_DONE…」 Red
  - V7 입금 알림 `secret` 대조 빼기 → 「P3E_3_②_입금_알림의_secret…」 Red
  - V22 `pending` 이 아닌 결제도 조회 → 「P3E_4_이미_approved…」 Red
  - V23 「서명이 맞고 주문번호 없음」을 200 으로 → 「P3E_3_②_서명이_맞고_주문번호…」 Red
  - V25 본문을 `String` 으로 받아 JSON 트리로 읽어 다시 바이트로 → 「P3E_3_⑥_진짜_서명…」 Red
  - V29 처리기 첫 줄 64 KiB 검사 빼기 → 「P3E_3_⑤_인코딩_경로…」 Red(Step 1 이 「닿지 않음」이면 결과만 적는다)
  - V30 재시도 빼기 → 「P3E_4_Unknown_둘_뒤_DONE…」 Red
  - V31 `requeue` 몸 비우기 → 「P3E_4_requeue…」 Red
- [ ] **Step 6: 커밋** `결제 대사 6: 웹훅 수신(64 KiB·서명과 발송 시각·주문번호 없음 400·입금 secret 상수 시간·이벤트 키 UNIQUE·즉시 200), 처리 큐(조회로만 전이·결과 불명은 세 번까지 다시·기동 때 남은 행 다시 넣기·넘침 WARN), 거부 로그 10초 한 줄` + ledger 줄
- [ ] **Step 7: 실측 결과 대조** — ledger 의 Task 1·6 실측 줄 가운데 Task 4~6 시험이 고정한 것(4·5·7·8·10·2·9)에 「시험 <이름>이 고정」을 덧붙인다.
- [ ] **Step 8: (묶음 A2 끝 — 백엔드 마지막 Task) 셸 + 백엔드 전체 — 여기서 한 번만**
  - `for t in tests/*.test.sh; do bash "$t" || exit 1; done`, `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test`
  - Expected: 실패 0. 숫자를 적는다(기준 1,573 + 새 시험). 해석 1 표 밖의 실패는 고치기 전에 멈추고 보고한다. Testcontainers 잔여 0.

---

## 프런트·마감 — 묶음 B(Task 7~8)

### Task 7: 관리 화면 — 결제 목록·웹훅 이력·보안 키 칸·성공 문구 (스펙 6절, PE-24, P3E-13, 해석 11, Review Focus 1)

**Files:**
- Create: `src/front/src/features/admin/shop/PaymentsPage.tsx`·`PaymentsPage.test.tsx`, `WebhooksPage.tsx`·`WebhooksPage.test.tsx`
- Modify: `features/admin/shop/index.tsx`(`SCREENS`), `features/admin/AdminLayout.tsx:36`·`:38`·`:57` 뒤·`AdminLayout.test.tsx`, `features/admin/OplogPage.tsx`(`ACTIONS`)·`OplogPage.test.tsx`(해석 1), `features/admin/shop/PaymentPage.tsx`·`PaymentPage.test.tsx`(보안 키 칸), `features/storefront/PaymentResult.tsx:63`·`PaymentResult.test.tsx`

**Interfaces:**
- Consumes(`schema.d.ts`): `PaymentList`·`PaymentRow`·`ResolveResult`·`WebhookList`·`WebhookRow`, `PaymentView.webhook_key_set`·`PaymentInput.webhook_key`. `api.GET`·`api.POST`(CSRF), `useSave`·`SaveAlert`(`PaymentPage` 꼴), 시험 `mockApi`·`json`·`renderWithQuery`
- Produces: `export function PaymentsPage()`, `export function WebhooksPage()`

- [ ] **Step 1: 실패하는 시험**
  - `PaymentsPage.test` — 「P3E_13_1주일_1개월_단추가_날짜를_채우고_1개월은_31일_안」, 「P3E_13_diff_문구_일곱과_pg_status_글자와_webhook_failed_표지」(스펙 6절 글자 그대로), 「P3E_13_not_checked_는_일치로_그리지_않는다」, 「P3E_13_반영_단추는_resolvable_이고_order_update_일_때만_확인_대화_뒤_POST_결과는_role_status」, Review Focus 1 「반영_중에는_단추가_꺼지고_POST_는_한_번」, 「P3E_13_결제_키_전체를_그리지_않는다」(앞 네 글자), 「P3E_13_422_는_칸_오류」
  - `WebhooksPage.test` — 「P3E_13_received_와_failed_안내」, 「P3E_13_원문은_글자이고_태그가_그려지지_않는다」(`<img src=x onerror=…>` 본문), 「P3E_13_잘림_표지와_다음_쪽」
  - `PaymentPage.test` — 「P3E_13_보안_키_칸은_늘_비고_저장됨이면_바꿀_때만_입력_문구」(`type="password"`·`autocomplete="new-password"`, 스펙 2.6 문구), 「P3E_13_보안_키_64자_hex_가_아니면_칸_오류이고_보내지_않는다」
  - `PaymentResult.test` — 「P3E_13_awaiting_deposit_은_입금_기한_안내」(PE-24 두 문장)
  - `AdminLayout.test` 「shop_사이트에서_payment_view_면_결제_목록과_웹훅_이력_메뉴」(cms 에는 없다)
  - `OplogPage.test` 「결제_반영_동작의_이름표」(`payment.resolve` → 「PG 결과로 반영」)
- [ ] **Step 2: Red** — `cd src/front && nice -n 19 npx vitest run src/features/admin src/features/storefront`. Expected: 모듈 없음, 칸·메뉴 없음.
- [ ] **Step 3: 구현 → Green** — 스펙 6절, 해석 11. 같은 명령 + `npm run typecheck`, `bash tests/html-sinks.test.sh`(예외 표는 바뀌지 않는다 — 위반 0). Expected: 실패 0. 변이는 없다(화면 — 막는 것은 서버).
- [ ] **Step 4: 커밋** `결제 대사 7: 관리 결제 목록(기간·상태·차이 문구·PG 상태 글자·반영 확인 대화)·웹훅 이력(received·failed 안내·원문 앞부분 글자), 결제 설정의 웹훅 보안 키 칸, 입금 대기 성공 문구` + ledger 줄

### Task 8: ▶ E2E·빌드 출력·문서·전체 시험 (스펙 P3E-14·15, 8.5, 9절 결과 줄, 부록 A)

**Files:**
- Create: `src/front/e2e/shop-reconcile.spec.ts`
- Modify: `docs/decisions.md`, `docs/appendix-a.md`(FR-610 행), `docs/appendix-b.md`(P-905·A-508·A-603 행), 스펙(Step 4)

**Interfaces:**
- Consumes: E2E `installSite`·`loginAdmin`·`watch`·`scripts`(`stack.ts`)·`adminPost`(`mailbox.ts:125`), Task 7 화면
- Produces: 없음(마감)

- [ ] **Step 1: E2E·빌드 출력**
  - `e2e/shop-reconcile.spec.ts`(**결제 행이 없는 상태에서만 — 바깥 호출 0**, 결제 설정은 `shop-payment.spec` 과 같은 가짜 키 저장)
    - 「관리자가 결제 목록과 웹훅 이력을 열면 빈 목록 문구이고 320px 에서 가로 스크롤이 없으며 결제 설정에 보안 키 칸이 있다」 — `watch` CSP 위반 0
    - 「cms 사이트에서는 결제 목록·웹훅 이력 메뉴가 없고 두 관리 경로가 화면을 그리지 않는다」
  - `cd src/front && nice -n 19 npm run build` 뒤(P3E-15): 「larger than 500 kB」 0줄, 크기를 적는다. 예산(스펙 6절): `shop` +10 kB 이하(실측 +10.01, gzip +2.57 — 3-E 가 화면 셋을 더함. 첫 판 +8 kB 는 추정이었고 구현 Task 8 에서 넘어 주 세션 결정 (가)로 고쳤다 — 사용자 확인 전), `storefront`·`index`·`AdminGate` +0.5 kB 이하. 넘으면 단언을 줄이지 않고 멈춰 보고한다. `tests/html-sinks.test.sh` 예외 표 그대로.
  - 실행: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B -DskipTests package` 뒤 `cd src/front && nice -n 19 npx playwright test e2e/shop-reconcile.spec.ts e2e/shop-payment.spec.ts e2e/shop-gating.spec.ts`. Expected: 실패 0
- [ ] **Step 2: 미실행 확인** — Global Constraints 의 「미실행」 목록이 ledger·결정 문서에 「미실행(CQ2 (나)·(다) — 사용자 몫)」으로 적혔고 시험한 것처럼 쓴 곳이 없음을 본다(특히 서명 — 「공식 값과 같다」가 없다).
- [ ] **Step 3: 전체 시험·빌드** — `nice -n 19 mise run test`, `nice -n 19 mise run e2e`(jar 를 이 브랜치에서 다시 빌드). 셸·백엔드·프런트·E2E 숫자를 적는다(기준 셸 355, 백엔드 Task 6 Step 8, 프런트 1,035, E2E 91). 백엔드는 `git diff --stat <Task 6 커밋> -- src/back` 이 비면 다시 돌리지 않고 그 사실을 적는다. 계획에 없던 기존 시험이 깨지면 멈추고 보고한다.
- [ ] **Step 4: 문서 정정**
  - 스펙 P3E-1~16 끝에 「결과(3-E): <시험 이름>」 한 줄씩. 9절 1~10 아래 「결과(3-E)」 줄(ledger 실측 — 11 은 계획이 더한 것이라 ledger 에만).
  - 부록 A FR-610(서명·출처 검증 — CQ4 재결정)·부록 B P-905·A-508·A-603 행.
- [ ] **Step 5: 결정 문서** — `## Phase 3-E 구현 결과 (<날짜>)` 절을 「Phase 3-D 독립 최종 검토」 뒤에 둔다. 담는 것:
  - 기본 사실: Task 별 커밋, `V25__webhooks.sql` 하나, 새 의존성 없음(빈 `git diff main -- …`), 코어 변경 여섯(CSRF 한 줄·64 KiB 갈래·한도 칸·권한 둘·작업 로그 하나·기동 점검의 커머스 경로 접두 하나)
  - **CQ4 재결정 기록**(R-1 — 사용자 확인 전), 스펙 R-1~R-19·CQ24 와 이 계획 Ruling 후보(해석 8·9·10, 실측에서 생긴 것)의 실제 결과, 9절 실측 요약(V29 의 결과 포함)
  - 바뀐 기존 시험: 해석 1 의 표, `git diff main...HEAD --numstat` 에서 삭제 줄이 있는 시험 파일 전부
  - 변이 결과: 「변이 번호 표」 서른다섯 행 — Task 별 개수
  - 수치: 시험 숫자와 묶음 크기(3-D 값과 견준다)
  - 대조: P3E-1~16, Review Focus 다섯, 스펙 7절 대조표, 2.8 경쟁 28행의 시험
  - **미실행**: Global Constraints 목록 그대로
  - 최종 보고 항목(스펙 13.2 그대로): CQ4(R-1), **CQ24(추천 24시간·min(PG 기한) — 첫 판 168시간에서 바뀜)**, **R-19(웹훅 재시도·기동 재투입 — CQ8 (가)를 좁힘)**, R-4·R-6·R-7·R-10·R-11·R-18·R-2·R-8·**R-9**·R-17, 운영 전 조건 8.5 ②③(웹훅 등록·보안 키 뒤 A-603 첫 `done` 행, 운영 첫 주 재전송 400 점검), 3-D R-9 운영 전 필수 조건(3-D·3-E 함께 — 이 PR 로 조건 ① 이 채워진다)
- [ ] **Step 6: 공개 점검** — `bash scripts/check-public.sh $(git diff --name-only main...HEAD)` 가 exit 0, `git diff main...HEAD | grep -nE '(test|live)_g?(ck|sk)_[0-9A-Za-z]{8,}' | grep -v FAKE` 빈 값, `git config user.email` 이 noreply. 스크래치·`dist/`·`test-results/` 정리.
- [ ] **Step 7: 커밋** `결제 대사 8: E2E shop-reconcile.spec(결제 목록·웹훅 이력·보안 키 칸·cms 에 없음), 3-E 구현 결과·CQ4 재결정 기록, 스펙 결과 줄·부록 A·B` + ledger 줄
- [ ] **Step 8: 완료 기준 대조** — P3E-1~16 이 모두 시험 이름(또는 빌드 출력 결과 줄)을 가진다. 빈 줄이 있으면 그 시험을 먼저 만든다.
- [ ] **Step 9: advisor** — 커밋한 뒤, 끝났다고 말하기 전에 부른다.
- [ ] **Step 10: PR 본문 초안**(주 세션에 넘긴다 — push·PR 은 사용자 승인 뒤). 맨 위 「사용자 확인 전」(Step 5 의 최종 보고 항목 그대로), 「미실행」 목록, `V25__webhooks.sql`·새 의존성 없음 한 줄, 코어 변경 여섯, 묶음 크기 한 줄, 끝에 `🤖 Generated with [Claude Code](https://claude.com/claude-code)`.

---

## 변이 번호 표 (스펙 8.2 — 서른다섯 행)

| # | 변이 | Red 가 나야 할 시험 | Task |
|---|---|---|---|
| V1 | 서명 비교가 늘 참 | 「P3E_2_본문_한_바이트…」 | 2 |
| V2 | 발송 시각 5분 검사 빼기 | 「P3E_2_시각은…」 | 2 |
| V3 | V25 UNIQUE 빼고 평범한 INSERT | 「P3E_3_①_같은_본문…」, 「V25_…」 | 6 |
| V4 | 본문 `status` 로 전이 | 「P3E_4_본문_status_DONE…」 | 6 |
| V5 | CSRF 제외를 `/api/**` 로 | 「P3E_3_④_토큰_없는…」 | 3 |
| V6 | 64 KiB 갈래 빼기 | 「P3E_3_⑤_64KiB_더하기_1…」 | 3 |
| V7 | 입금 `secret` 대조 빼기 | 「P3E_3_②_입금_알림의_secret…」 | 6 |
| V8 | 취소 불명·거절이면 로컬 만료 | 「P3E_6_cancel_Declined…」 | 4 |
| V9 | 조회 `DONE` 이어도 취소·만료 | 「P3E_6_조회_DONE…」 | 4 |
| V10 | `release` 잠금·상태 술어 빼기 | 「P3E_6_원시_연결이…」 | 4 |
| V11 | `settle` 잠금·비교-교환 술어 빼기 | 「P3E_5_awaiting_deposit_에_ABORTED…」 | 4 |
| V12 | 반영의 `order.update` 빼기 | 「P3E_8_order_update_없으면…」 | 5 |
| V13 | `pending OR` 를 기간 안으로 | 「P3E_7_기간_밖_pending…」 | 5 |
| V14 | 관리자 한도 빼기 | 「P3E_7_한도_2…」 | 5 |
| V15 | 예산 검사 빼기 | 「P3E_7_예산을_넘으면…」 | 5 |
| V16 | `webhook_events_final` 빼기 | 「V25_…」 | 1 |
| V17 | M-1 되돌리기 | 「P3E_11_조회가_같은_키…」 | 2 |
| V18 | M-2 되돌리기 | 「P3E_11_승인_기록이…」 | 2 |
| V19 | 확인 시각 밀기 빼기 | 「P3E_6_21건…」 | 4 |
| V20 | 재조회의 만료 칸 → 로컬 만료 빼기 | 「P3E_6_처음_만료_칸도…」 | 4 |
| V21 | 보안 키를 결제 판정에 | 「P3E_10_보안_키가_없어도…」 | 3 |
| V22 | `pending` 아닌 결제도 조회 | 「P3E_4_이미_approved…」 | 6 |
| V23 | 주문번호 없음을 200 | 「P3E_3_②_서명이_맞고_주문번호…」 | 6 |
| V24 | `PARTIAL_CANCELED` → CANCELLED | 「P3E_8_전액_CANCELED…」, `TossGatewayTest` :313 | 5 |
| V25 | 본문을 `String` 으로 다시 만들기 | 「P3E_3_⑥_진짜_서명…」 | 6 |
| V26 | 「없음 + 40분」 빼기 | 「P3E_8_NotFound_41분…」 | 5 |
| V27 | 「`payment_pending`·원문 상태 없음」 빼기 | 「P3E_8_awaiting_deposit_과_원문_DONE…」 | 5 |
| V28 | `depositExpired` 를 `settle` 에서도 FAILED | 「P3E_8_WAITING_더하기_만료_칸…」 | 5 |
| V29 | 처리기 64 KiB 검사 빼기 | 「P3E_3_⑤_인코딩_경로…」(Task 6 Step 1 결과에 따라) | 6 |
| V30 | 웹훅 재시도 빼기 | 「P3E_4_Unknown_둘_뒤_DONE…」 | 6 |
| V31 | `requeue` 몸 비우기 | 「P3E_4_requeue…」 | 6 |
| V32 | 반영의 전액 취소 → FAILED 빼기 | 「P3E_8_전액_CANCELED…」 | 5 |
| V33 | PG 기한(`LEAST` 둘째 항) 빼기 | 「P3E_6_PG_기한이…」 | 4 |
| V34 | 멱등키 날짜 빼기 | 「P3E_6_cancel_Unknown…」 | 4 |
| V35 | 3-D `record` 의 「이미 paid 면 그 결과」 빼기 | 「P3E_5_settle_먼저…」 | 4 |

## 완료 기준 대조표 (스펙 8.1)

| 기준 | 시험 | Task |
|---|---|---|
| P3E-1 V25 | `MigrationTest` 「V25_…」 | 1 |
| P3E-2 어댑터 | `TossGatewayTest` | 2 |
| P3E-3 수신 | `WebhookApiTest`(④ 와 ⑤ 의 Content-Length 갈래 3, chunked·200·나머지 6), `RequestSizeLimitTest` | 3·6 |
| P3E-4 처리 | `WebhookApiTest`(중첩 둘 포함) | 6 |
| P3E-5 경쟁 | `PaymentLedgerTest` | 4 |
| P3E-6 입금 기한 | `DepositExpiryTest` | 4 |
| P3E-7·8·9 A-508·A-603 | `ReconcileApiTest` | 5 |
| P3E-10 A-209 | `PaymentSettingsApiTest` | 3 |
| P3E-11 3-D 고침 | `PaymentApiTest`·`PaymentMaskTest` | 2 |
| P3E-12 게이팅·문서 | `GatingTest` 「P3E_12_…」 둘, `OpenApiFileTest` | 5·6(문서 3·5·6) |
| P3E-13 화면 | `PaymentsPage.test`·`WebhooksPage.test`·`PaymentPage.test`·`PaymentResult.test`·`AdminLayout.test` | 7 |
| P3E-14 E2E | `e2e/shop-reconcile.spec.ts` | 8 |
| P3E-15 빌드 | Task 8 Step 1 결과 줄, `html-sinks` | 8 |
| P3E-16 누설·격리 | `WebhookApiTest` 「P3E_16_…」, `GatingTest` 「P3D_24_…」 | 6 |

## 묶음 경계와 PR 경계

| 묶음 | Task | 산출물 | 묶음 끝의 확인 |
|---|---|---|---|
| A1 백엔드 | 1~3 | 실측·V25·권한, 어댑터·3-D 고침, 보안 키·코어 셋 | Task 별 클래스, 끝에 A1 범위(Task 3 Step 7) |
| A2 백엔드 | 4~6 | 장부·입금 기한, A-508·A-603, 웹훅 | Task 별 클래스, **끝에 셸 + 백엔드 전체 한 번**(Task 6 Step 8) |
| B 프런트·E2E·문서 | 7·8 | 관리 화면, E2E·문서 | 전체(`mise run test`·`mise run e2e`·빌드) |

- 에이전트 한 번에 묶음 하나(Task 셋 이하)를 맡긴다. 차례는 바꾸지 않는다. 각 Task 가 앞에서 받는 것:
  - 2: 1 의 실측 3·5·6. 3: 2 의 `FakeGateway.WEBHOOK_KEY`, 1 의 실측 1·9
  - 4: 2 의 `afterLookup`·`depositExpired`·`FakeGateway`, 3 의 `active()`. 5: 4 의 `settle`·`pgStatus`, 3 의 한도 칸, 1 의 권한·V25
  - 6: 2 의 `verify`·훅, 3 의 `read`·`active(Map)`·`webhookKey(Map)`, 4 의 `settle`, 5 의 `webhook_failed`
  - 7·8: 1~6 의 `schema.d.ts`. 8 은 7 의 화면. Task 8 의 jar 는 1~6 을 담아야 한다.
- **PR 경계는 Task 8 Step 7 커밋이다.** PR 하나(3-E), 마이그레이션 V25 하나. push·PR 생성은 주 세션이 사용자 승인 뒤에 한다. 3-D PR #37 이 먼저 머지되면 이 브랜치를 그 위로 옮기는 일은 주 세션 몫이다.

## 자체 검토

1. **스펙 범위** — 0.2 의 열 줄이 Task 에 다음처럼 나뉜다. 0.3 범위 밖은 어느 Task 에도 없다.
   - P-905 수신은 3(CSRF·64 KiB)·6, 어댑터는 2, A-209 는 3·7, A-508·A-603 은 5·7, 입금 기한은 4, 3-D 고침은 2, 데이터는 1, 화면은 7, 성공 문구는 7
   - 코어 여섯: CSRF·64 KiB·한도 칸은 3, 권한·작업 로그는 1(권한 시드는 5 — R-A1-1), 기동 점검의 커머스 경로 접두는 6(구현 중 결정)
2. **보안·돈 Red** — Task 별 변이: 1 은 V16, 2 는 V1·V2·V17·V18, 3 은 V5·V6·V21, 4 는 V8·V9·V10·V11·V19·V20·V33·V34·V35, 5 는 V12·V13·V14·V15·V24·V26·V27·V28·V32, 6 은 V3·V4·V7·V22·V23·V25·V29·V30·V31. 합 서른다섯(스펙 10절 표와 같다).
3. **이름 일치** — 앞 Task 가 정하고 뒤 Task 가 쓰는 이름
   - 1 → 5·6: `Permission.PAYMENT_VIEW`·`ORDER_UPDATE`, `Action.PAYMENT_RESOLVE`, V25 표·색인 이름
   - 2 → 3~6: `WebhookCheck.Verified/Ignored/Rejected`·`WebhookKind`·`WebhookEvent`·`verifyWebhook(String, Map, byte[], Instant)`·`TossGateway.verify`·`PgPayment.depositExpired()`·`afterLookup(Outcome, String, String, long)`·`FakeGateway`(`WEBHOOK_KEY`·`configureWebhookKey`·`onVerify`·`VERIFY_KEYS`·`onCancel`·`CANCEL_ARGS`·`lookupHold`·`LOOKUP_ENTERED`·`done` 여섯 칸)
   - 3 → 5·6: `PaymentSettings.WEBHOOK_KEY`·`active(Map)`·`webhookKey(Map)`, `RateLimitProperties.paymentReconcile()`, `RequestSizeLimit.WEBHOOK_PREFIX`·`WEBHOOK_MAX`
   - 4 → 5·6: `PaymentLedger.Settled(outcome, lookup)`·`settle(UUID, boolean, BiConsumer<String, String>)`·`pgStatus(JsonMapper, Outcome)`
   - 1~6 → 7·8: `PaymentList`·`PaymentRow`·`ResolveResult`·`WebhookList`·`WebhookRow`·`PaymentView.webhook_key_set`·`PaymentInput.webhook_key`(`schema.d.ts`)
4. **기존 호출처**(grep 확인)
   - `verifyWebhook` 을 부르는 본 코드는 없다(3-D). 구현은 `TossGateway`·`FakeGateway` 둘이다.
   - `afterLookup`·`afterConfirm` 호출처는 `PaymentController.java:316`·`:319-320`·`:408-409` 뿐이다.
   - `new PgPayment(` 는 `TossGateway.java:190`·`FakeGateway.java:79` 둘이다. `TossGateway.done` 은 일곱 칸으로 `depositExpired` 를 채우고(Task 2), `FakeGateway` 의 기존 넷짜리 `done` 은 여섯 칸 생성자가 남아 고치지 않는다.
   - `RateLimitProperties` 를 직접 만드는 곳은 `RateLimiterTest.java:104` 하나다. `PaymentSettings.KEYS` 를 쓰는 곳은 없다.
   - 권한 목록을 글자로 단언하는 시험은 `MeTest`·`RolesApiTest`·`LauncherTest` 셋이고 `MigrationTest` 「V21_…」 은 `product.view` 만 본다.
5. **분량** — Task 여덟, 묶음 셋. 시그니처·문장 자리·문구·시험 이름·명령·변이만 적었다. 함수 몸은 스펙 2절 차례와 해석에 맡긴다.
