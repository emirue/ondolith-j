# Phase 3-E 설계 — 웹훅·결제 대사·가상계좌 입금 기한

작성 2026-12-12(파일 이름의 날짜는 주 세션이 정했다), 스펙 담당(역할 에이전트). **사용자 확인 전.** 브랜치 `feat/phase3e-webhook-recon`(3-D 끝 `c680e5b` 위 — 3-D PR #37 머지 전). 원문 ondolith(`~/projects/emirue/ondolith`)는 읽기만 했다. 토스페이먼츠 공식 문서는 2026-12-12 에 원문(`.md`)을 직접 받아 문장을 대조했다(부록 A·B).

- **3-D 가 남긴 구멍을 닫는 단계다.** 결과 불명(`pending`) 결제·「승인 성공 + 기록 실패」·「`failed` 인데 PG 는 `DONE`」·`awaiting_deposit` 주문이 재고를 잡은 채 남는 길을 웹훅·A-508 대사·입금 기한 만료가 닫는다. 3-D R-9 ① 「3-D 와 3-E 를 함께 낸다」의 나머지 절반이다.
- **조사가 CQ4 의 전제를 뒤집었다.** 공식 문서는 「토스페이먼츠가 지원하는 모든 웹훅 이벤트에는 서명 헤더가 있습니다」라고 적는다(부록 A). 원문 50·15 SC-8(2026-08-05 「서명이 없다」)과 다르다. 그래서 **서명을 검증하고, 상태는 그래도 조회 API 로 정한다**(이중 방어 — R-1, 사용자 확인 전).
- **운영에 내기 전 필수 조건**(3-D R-9 에 더한다): 웹훅 서명의 실물 검증은 이 저장소에서 할 수 없다. 외부에서 닿는 주소와 상점 키가 필요하고 AWS 자원을 만들지 않는다(CQ2 (다)). 그래서 서명 키 해석(R-4)이 틀릴 수 있다. 틀리면 모든 웹훅이 400 이 된다(fail-closed). 돈은 잘못 움직이지 않고 A-508·입금 기한이 주문을 닫는다. 운영 첫 주에 A-603 에 행이 생기는지 본다(사용자 몫 — 8.5).
- **결정의 정본**: `docs/decisions.md` 「Phase 3 커머스 — 기획 결정 (2026-12-10)」·「Phase 3-D 구현 결과」·「Phase 3-D 독립 최종 검토」. CQ1 (가)+(ㄴ)·CQ3·CQ7·CQ9·CQ10·CQ12 (가)와 3-C·3-D 결정은 뒤집지 않는다. 3-D 의 동작을 바꾸는 곳은 3-D 검토가 3-E 입력으로 넘긴 둘(M-1·M-2)뿐이다(PE-12·13, 8.3).
- **입력**: 3-D 스펙 0.3·11·13·14절(R-1·R-9·R-16·I-3·I-8·M-6), 개요 3-E 절·4.5 위험 3·5·8·12·16·CQ4·CQ8, `docs/decisions.md` 3-D 결과의 「3-E A-508 입력 둘」, 3-D 검토 M-1·M-2. 원문 19 P-905·A-508, 13 A-508·A-603, 50 「웹훅」·「입금 기한 만료」·「Phase 3 정책값」, 15 SC-8, 85 GAP-03·GAP-16, 81 W3-19·W3-32·W3-34, 86 5.8·5.15·5.19·5.20, 코드 `internal/commerce/webhook.go`·`toss.go` `VerifyWebhook`·`internal/app/handler_webhook.go`·마이그레이션 `00013`.
- **표기**: 「확인」은 이 작업에서 파일·코드·문서를 직접 연 사실이다(`파일:줄` 또는 URL). 「추정」은 보지 않은 판단이고, 9절에서 재거나 8.5 에 미실행으로 남긴다. 「미확인」은 찾았으나 공식 출처에 없는 것이다. 「임의값」은 근거 없이 정한 정책 수치이고 설정으로 바꿀 수 있게 둔다.
- **문서만 썼다.** 코드·빌드·시험·Docker·토스 호출은 하지 않았다. 측정 Task 는 없다(Phase 3 끝에 한 번 — 개요 6절).
- **번호**: 결정 `PE-n`, 완료 기준 `P3E-n`, 승인 전 해석 `R-n`, 변이 `Vn`, 새 사용자 질문 `CQ24`(개요 번호를 잇는다), 마이그레이션 「V25」.

---

## 0. 목표·범위

### 0.1 목표

- 토스가 보낸 웹훅만 받는다. **서명(HMAC-SHA256, 보안 키)과 발송 시각 5분**을 본 뒤에야 본문을 해석한다. 웹훅은 「지금 물어볼 때」라는 신호다 — 결제·주문 상태는 **조회 API 가 답한 것**으로만 바꾼다.
- 같은 알림이 몇 번 와도 결과가 같다(`(pg, event_id)` UNIQUE). 응답은 10초 안에 낸다 — 기록만 하고 200, 조회·전이는 큐 하나에서 따로 돈다(CQ8 (가)).
- 결과 불명·기록 실패·잘못 내린 실패를 **A-508 결제 목록**이 PG 조회와 견줘 띄운다. 「PG 결과로 반영」 하나로 `pending` 을 닫는다. 기간은 기본 1주·상한 31일이고 쪽으로 나눈다(원문 GAP-16 의 500건 자름이 없다).
- 입금 기한이 지난 가상계좌 주문은 **코어 상한**(PG `dueDate` 가 아니다 — 3-D I-8)에서 PG 에 묻고, 입금 전이면 우리가 그 계좌를 취소한 뒤 결제실패·재고 복원한다. **PG 가 `DONE` 이면 놓지 않는다.**
- A-603 이 받은 웹훅과 처리 결과를 보인다(원문 앞 4,096자).

### 0.2 범위

| 항목 | 이 단계가 만드는 것 |
|---|---|
| P-905 웹훅 수신 | `POST /api/webhooks/payment/{pg}` — CSRF 제외 경로 정확히 하나, 64 KiB, 서명·시각, 기록 전 대조, 즉시 200 + 처리 큐 |
| 어댑터 | `verifyWebhook` 구현(3-D 는 이름만 — M-6)과 시그니처 확정(5절), 가상계좌 `expired` 접기(R-8) |
| A-209 | 보안 키 칸 하나(봉인·최고 관리자·재인증) |
| A-508 | `GET /api/admin/shop/payments`(PG 조회 대조), `POST …/{paymentId}/resolve`(PG 결과로 반영) |
| A-603 | `GET /api/admin/shop/webhooks` |
| 입금 기한 | `DepositExpiry`(데몬 스레드 하나, 1분마다) — `cancel` 의 첫 호출(R-7) |
| 3-D 고침 | M-1(조회가 다른 주문번호를 답한 결제), M-2(`TransactionException`) |
| 데이터 | `V25__webhooks.sql` — `webhook_events`·트리거 셋·색인 셋, `payments (status, created_at) WHERE status = 'pending'`, 권한 `payment.view`·`order.update` 시드 |
| 화면 | 관리 「결제 목록」(A-508)·「웹훅 이력」(A-603)·결제 설정의 보안 키 칸, 성공 화면 `awaiting_deposit` 문구 |

### 0.3 범위 밖 — 3-F~3-H 와의 경계

- **3-F**: 주문 상세·A-506 전이·배송. `order.update` 의 화면 쪽 뜻(A-506)은 3-F 가 채운다 — 3-E 는 키를 심고 A-508 반영에만 쓴다(R-10). A-603 의 기간 조회(FR-712)는 A-504·A-601 과 함께 3-F 다(R-12). **`paid` 인데 PG 가 다시 `WAITING_FOR_DEPOSIT`(입금 오류)이 된 주문을 발송 전에 거르는 일은 3-F 의 발송 화면이 A-508 차이를 보는 운영 절차다(PE-21).**
- **3-G**: 환불(`refunds`·`refunded_amount`)·A-507. 3-E 가 `cancel` 을 처음 부르지만 **입금 전 가상계좌의 전액 취소 하나뿐이다**(환불 계좌·부분 취소 없음 — R-7). 「`failed` 인데 PG 는 `DONE`」의 앱 안 환불 단추는 3-G 다 — 3-E 는 띄우고 토스 상점관리자에서 취소하라고 안내한다(PE-20).
- **3-H**: 교환차액 결제(`kind = 'exchange_diff'`)의 웹훅·대사. 3-E 의 처리·반영은 `kind = 'order'` 만 닫는다 — 교환차액 행은 A-508 에 보이되 반영 단추가 없다.
- 실제 토스 웹훅 수신·실제 가상계좌·서명 실물 검증(CQ2 (다) — 8.5 「미실행」), 메모리 측정(Phase 3 끝).

### 0.4 결정 → 절

| 결정 | 이 스펙 |
|---|---|
| CQ4 재결정(R-1) | PE-2~8, 2.1, P3E-2·3 |
| CQ8 (가) | PE-9·10, 2.2 |
| CQ9 (가)(만료 작업 모양) | PE-14, 2.4 — `PaymentExpiry` 꼴, 기준 시각은 결제 행 생성 |
| CQ10 (가) | 가짜 어댑터가 `verifyWebhook` 결과를 정한다, 선 시험은 `TossGatewayTest`(8.1) |
| CQ13 (가) | PE-19 — 대사 반영은 같은 트랜잭션 작업 로그 |
| CQ15 (가) | PE-23·R-10 — `payment.view`·`order.update` 를 처음 쓰는 3-E 가 심는다 |
| CQ22 (가) | PE-17 — 하루 경계는 서버 시간대 |
| 잠금 순서 | 2.7 — `orders → products(KEY SHARE, id 순) → product_variants(id 순) → payments` |

---

## 1. 결정(번호·근거·버린 대안)

| # | 결정 | 근거 | 버린 대안 |
|---|---|---|---|
| **PE-1** | **파일.** 새 파일은 `commerce.payment` 의 넷이다: `WebhookController`(P-905 수신과 처리 큐 — 큐는 이 클래스의 스레드 하나), `PaymentLedger`(조회 결과를 장부에 적는 한 곳 — 웹훅 처리·A-508 반영·입금 기한이 함께 쓴다, 2.3), `DepositExpiry`(입금 기한), `ReconcileController`(A-508·A-603). 고치는 것: `PaymentGateway`·`TossGateway`(5절), `PaymentSettings`(보안 키 읽기), `PaymentSettingsController`(칸 하나), `PaymentController`(M-1·M-2), `PaymentExpiry`(재고 되돌리기 문장을 패키지 안에서 공유). **코어 변경은 경로 글자와 칸만이다**: `SecurityConfig`(CSRF 제외 한 줄), `RequestSizeLimit`(64 KiB 한 갈래), `RateLimitProperties`(칸 하나), `Permission`(둘), `OperationLog.Action`(하나). 코어는 커머스를 import 하지 않는다 | 3-D PD-1 의 나눔, `RequestSizeLimit` 이 상품 사진 경로를 글자로만 둔 선례(`RequestSizeLimit.java:32`, 확인) | 처리 큐를 `MailQueue` 처럼 따로 — 넣는 곳이 하나다. 판정·기록을 웹훅·A-508·입금 기한에 따로 — 같은 비교-교환이 셋이 된다 |
| **PE-2** | **CQ4 재결정(R-1): 서명 필수 + 조회 API 확인.** 웹훅은 보안 키로 서명을 검증한 뒤에만 기록하고, 결제·주문 상태는 그래도 조회 API 가 답한 것으로만 바꾼다. 서명이 맞아도 본문의 상태·금액은 쓰지 않는다. 보안 키가 저장되지 않았으면 웹훅을 받지 않는다(400 — PE-6) | 공식: 「모든 웹훅 이벤트에는 서명 헤더가 있습니다」, 「서명을 검증한 뒤에도 결제 조회 API 로 금액과 상태를 한 번 더 확인하세요」, 보안 점검표 4번 「서명은 토스페이먼츠가 보낸 웹훅이 맞는지만 보장해요. 금액과 상태는 결제 조회 API 교차 확인이 기본 방어선」(부록 A, 확인). 요청서 3.6·FR-610 「서명·출처 검증」을 이제 글자대로 지킬 수 있다 | CQ4 (가) 그대로(`secret` 대조만) — 결제 상태 알림에는 `secret` 이 없을 수 있고(공식 예시에 없음), 형태만 맞으면 아무나 행을 채운다(원문이 기록 전 대조로 막던 것). 서명만 믿기 — 보안 키가 새면 끝이다. 웹훅 없음(CQ4 (나)) — FR-610 을 뺀다 |
| **PE-3** | **보안 키 칸(A-209).** 설정 키 `payment.webhook_key`, `Seal` 봉인(AAD = 키 이름), 저장은 시크릿과 같은 장치(최고 관리자 + 재인증, 빈 칸은 「그대로 두라」, 같은 트랜잭션 작업 로그 — PD-8·PD-23). 칸 검사 `^[0-9a-fA-F]{64}$`. 응답은 `webhook_key_set` 뿐이다. **`PaymentSettings.state()` 에 넣지 않는다** — 보안 키가 없어도 카드 결제는 `configured` 이고 주문·결제가 열린다. 보안 키는 웹훅 경로만 막는다. 「연결 확인」은 보안 키를 확인하지 못한다(토스에 그런 호출이 없다 — 화면 문구로 알린다) | 공식: 「보안 키는 64자의 Hexadecimal 문자열」(지급대행 가이드), 「API 개별 연동 키에만 발급」·「재발급하면 웹훅 검증 코드의 키도 함께 교체」(api-keys, 확인). 3-D PD-2 가 개별 연동 키(`ck`/`sk`)를 고른 덕에 보안 키가 있다. 3-D 11절 「보안 키가 필요하면 그때 칸 하나」 | 판정에 넣기 — 웹훅을 안 쓰는 카드 전용 상점이 503 이 된다(3-D 퇴행). 시크릿 키로 서명 검증 — 공식이 보안 키라고 적는다. 설정 파일 — CQ1 에서 거부 |
| **PE-4** | **`verifyWebhook` 시그니처 확정**(3-D M-6 이 열어 둔 자리). `WebhookCheck verifyWebhook(String webhookKey, Map<String, String> headers, byte[] body, Instant now)` — 헤더 이름은 부르는 쪽이 소문자로 넣는다. 결과는 봉인 타입 셋: `Verified(WebhookEvent)`(서명·시각·꼴이 맞고 처리하는 종류), `Ignored`(서명은 맞고 처리하지 않는 종류), `Rejected(reason)`(서명·시각·꼴 — `reason` 은 고정 낱말). 3-D 의 `Optional<WebhookEvent>` 는 「서명은 맞으나 처리하지 않는 종류」를 나타내지 못해 바꾼다. `WebhookEvent(eventKey, type, kind(PAYMENT\|DEPOSIT), orderNo, paymentKey, secret, raw)` — 토스 이름(`eventType`·`DEPOSIT_CALLBACK`)은 `type` 글자로만 나가고 판단은 `kind` 로 한다 | 3-D PD-4·M-6 「보안 키 파라미터·헤더 대소문자·Optional 빈 값의 뜻은 3-E 가 정한다」(확인), 3-D Review Focus 7. 발송 시각 5분 판정에 지금 시각이 필요하다 — 주입해야 경계 시험이 선다 | 보안 키를 공장에서 묶기(`Factory.create(secret, key)`) — 공장과 시험 가짜가 바뀌고 보안 키 없는 결제 경로까지 키를 끈다. `Optional` 유지 — 「처리하지 않는 종류」를 400 으로 보내게 된다(PE-6) |
| **PE-5** | **서명 검증**(`TossGateway`). ① `tosspayments-webhook-transmission-time` 글자와 `tosspayments-webhook-signature` 가 없으면 `Rejected`. ② 시각은 `OffsetDateTime` 으로 읽고(오프셋 없으면 `Rejected` — fail-closed), `now` 와 5분 넘게 차이 나면 `Rejected`. ③ 서명 대상은 **받은 본문 바이트 그대로** ‖ `:` ‖ 시각 헤더 글자의 UTF-8 바이트다 — 본문을 글자로 풀었다 다시 만들지 않는다. ④ 서명 헤더를 `,` 로 나눠 `v1:` 으로 시작하는 것만 base64 로 푼다(풀 수 없으면 그 조각만 버린다). ⑤ JDK `Mac("HmacSHA256")` 값과 `MessageDigest.isEqual` 로 견주고 **하나라도** 같으면 통과. ⑥ **키 바이트 해석은 공식 문서에 없다(미확인)** — 보안 키 64자 hex 를 푼 32바이트와 글자 그대로의 UTF-8 64바이트를 모두 견주고 어느 쪽이든 맞으면 통과한다(R-4). ⑦ 서명이 맞은 뒤에만 JSON 을 해석한다 | 공식 서명 절차 1~3·「5분 넘게 차이 나면 처리하지 않는 것을 권장」·「2개 이상을 처리할 수 있도록」·「모르는 헤더는 무시」(webhook-events, 확인). 원문 19 P-905 「서명 검증 전에 파싱하지 않는다. 서명 대상은 원문 바이트다」(확인). 인증·검증은 직접 만들지 않는다(CLAUDE.md) — 서명 판정은 JDK 표준 `javax.crypto.Mac` 과 상수 시간 비교 하나라 새 장치가 아니다 | 본문을 `String` 으로 받기 — 문자 집합 해석이 바이트를 바꾸면 진짜 웹훅이 400. 키 해석 하나만 고르기 — 틀리면 운영 첫날 모든 웹훅이 400 이고 이 저장소에서 미리 알 길이 없다(R-4) |
| **PE-6** | **응답 규칙 하나: 400 은 「확인할 수 없거나 설정이 어긋났다 — 재전송이 뜻이 있다」, 200 은 「받았거나, 토스가 보냈지만 우리와 무관하다」.** 404: `{pg}` 가 `toss` 가 아님·결제 설정이 `configured` 가 아님(경로가 없는 것과 같다). 413: 본문 64 KiB 초과. 400(빈 본문): 보안 키 없음·열 수 없음, 서명·시각 헤더 없음·꼴 불량, 시각 5분 초과, 서명 불일치, (서명이 맞은 뒤) JSON·칸 꼴 불량, **우리 주문번호가 없음**(서명이 맞은 진짜 알림인데 우리 주문이 없다 = 다른 환경의 주소가 같은 상점아이디에 등록된 설정 어긋남 — 재전송·실패 메일이 운영자에게 알린다), 입금 알림의 `secret` 이 아직 없음·어느 결제와도 맞지 않음. 200(기록 없음): 처리하지 않는 종류(`Ignored`), 우리 주문이지만 모르는 결제 키(버려진 결제창의 `EXPIRED` 등). 200: 같은 이벤트(중복), 기록 성공. 500: 기록이 DB 오류로 실패(재전송이 뜻이 있다). 응답 본문은 늘 비어 있다 | 공식 재전송: 200 만 성공, 7회(1·4·16·64·256·1024·4096분, 「최초 전송으로부터 3일 19시간」), 실패하면 상점에 메일(guides/v2/webhook, 확인). 원문 19 P-905 「400 이면 우리 secret 설정이 틀렸을 때 운영자가 고칠 3일 19시간의 창」(확인). 버려진 결제창: 「결제창이 유효한 30분 안에 인증하지 않으면 `EXPIRED`」 — 그 웹훅도 간다(webhook-events 흐름도, 확인). 개요 완료 기준 ②(지어낸 주문번호 400·행 없음) | 원문처럼 처리하지 않는 종류·맞지 않는 결제를 모두 400 — 서명이 없던 때의 규칙이다. 지금은 진짜 알림에 재전송 일곱 번과 실패 메일만 산다. 모두 200 — 보안 키 설정 실수가 조용히 사라진다 |
| **PE-7** | **이벤트 키**(`webhook_events.event_id`)는 어댑터가 본문에서 만든다: 결제 상태 알림 `PAYMENT_STATUS_CHANGED:<paymentKey>:<status>`, 입금 알림 `DEPOSIT_CALLBACK:<orderId>:<transactionKey>:<status>`. `status` 는 공식 여덟 값 밖이면 `Rejected`. 300자 이하 | 공식: `transmission-id` 는 「보낼 때마다 새로 발급되므로 중복 처리에 쓰지 마세요」, `eventId` 는 「`PAYMENT_STATUS_CHANGED` 처럼 본문에 `eventId` 가 없는 웹훅도 있습니다」(webhook-events, 확인 — 결제·입금 예시에 `eventId` 가 없다). 원문 키 `eventType:orderId:paymentKey`(`toss.go`, 확인)는 같은 결제의 다른 상태 알림(`WAITING_FOR_DEPOSIT` → `DONE`)을 중복으로 버린다 — 진실은 조회라 피해는 작지만 처리가 한 번 빠진다 | `transmission-id` — 재전송마다 달라 멱등이 깨진다. 본문 해시 — 재전송 본문이 바이트까지 같은지 공식 문서에 없다(미확인). 본문 `eventId` 를 먼저 — 두 종류 모두 없다(YAGNI, 생기면 그때) |
| **PE-8** | **기록 전 대조**(같은 트랜잭션, 잠금 없음): 주문은 `order_no` 로만 찾는다(없으면 400). 결제 상태 알림은 `payments (pg, payment_key)` 가 그 주문의 행이어야 한다(아니면 200·기록 없음). 입금 알림은 그 주문의 `kind = 'order'` 결제 가운데 `secret` 이 있는 행과 **상수 시간 비교**로 맞아야 한다 — 살아 있는 결제에 `secret` 이 아직 없거나 어느 행과도 맞지 않으면 400(승인 기록 전에 온 알림은 재전송이 다시 가져온다). 본문의 금액·상태·내부 id 는 읽지 않는다 | 공식 입금 알림 `secret`: 「결제 승인 API 의 응답으로 돌아온 `secret` 과 같으면 정상」·「`secret` 비교와 함께 서명도 검증하세요」(확인). 원문 `matchWebhook`(`webhook.go`, 확인 — 상수 시간, 기록 앞에 둔다), 원문 19 P-905 「받지 않는 필드」(확인) | 본문 금액 대조(원문 「금액 불일치 200 + 대사」) — 처리가 조회의 금액으로 대조하므로 겹이 하나 더일 뿐이고, 본문 금액이 없는 입금 알림과 규칙이 갈린다 |
| **PE-9** | **즉시 200 + 처리 분리**(CQ8 (가) 그대로). 수신 트랜잭션은 대조와 `INSERT … ON CONFLICT (pg, event_id) DO NOTHING RETURNING id` 만 한다. 0행이면 중복 200. 커밋 뒤 처리 일감을 `WebhookController` 의 단일 스레드 실행기(상한 있는 큐 100 — `MailQueue` 기본과 같은 값)에 넣는다. 큐가 넘치거나 프로세스가 죽으면 행은 `received` 로 남고 A-603 맨 위에 뜬다 — **자동 재처리 없음**(원문 결정). 처리 시한은 따로 두지 않는다 — 조회 시한 30초(PD-5)와 짧은 트랜잭션이 묶는다 | 공식 「10초 이내로 200」·보안 점검표 「처리는 비동기로」(확인). 원문 50 「실패 웹훅 재처리 — 자동 재처리 루프를 만들지 않는다」(확인). `MailQueue.java:80`(기본 100, 확인). 원문 `handler_webhook.go` 의 1분 시한(확인) | 동기 처리(CQ8 (나)) — 조회 30초가 10초를 넘는다. 기동 때 `received` 를 다시 넣기 — CQ8 (가) 「자동 재처리 없음」과 어긋난다 |
| **PE-10** | **처리**: 행의 결제가 `pending` 이 아니면 조회 없이 `done`·`unchanged`. `pending` 이면 `PaymentLedger.settle`(2.3)이 조회 한 번 → 판정 → 기록한다. 결과 낱말을 `outcome` 에, 상태를 `done`(판정이 났다)·`failed`(조회 불명·예외)로 적는다. 결제 사용 안 함으로 바뀌었으면 `failed`·`disabled`. 예외는 클래스 이름만 ERROR 한 줄 | 개요 3-E 「입금 확인은 조회 API 가 `DONE` 을 답할 때만」, 원문 `processWebhook`(확인 — 결제가 대기가 아니면 끝) | 웹훅 본문의 `status` 로 바로 전이 — 위조·순서 뒤바뀜에 그대로 노출 |
| **PE-11** | **`settle` 은 APPROVED·WAITING·FAILED 셋만 적는다.** 판정은 3-D 의 `afterLookup`(+ M-1)이다. APPROVED(주문번호·금액 같음) → 결제 `approved`, 주문 `payment_pending`·`awaiting_deposit` → `paid`. WAITING → 주문이 `payment_pending` 이면 `awaiting_deposit`(결제는 `pending`·`secret` 저장), 이미 `awaiting_deposit` 이면 바꿀 것 없음. FAILED → 결제 `failed`, 주문이 `awaiting_deposit` 이면 `payment_failed` + 재고 복원(같은 트랜잭션), `payment_pending` 이면 그대로(결제대기 만료가 다음 회차에 푼다). **CANCELLED(전액·부분)·PENDING·MISMATCH·UNKNOWN 은 적지 않는다** — `unknown` 으로 남고 A-508 이 띄운다 | 원문 `ResolvePendingPayment`(확인 — 승인·실패만, 대기·취소는 `ErrNothingToResolve`, 입금대기 실패는 재고까지). PD-7 이 `PARTIAL_CANCELED` 를 CANCELLED 로 접는다(확인) — 부분 취소된 결제를 실패로 적으면 남은 돈이 있는데 재고를 모두 푼다 | CANCELLED 를 실패로(이 스펙 첫 생각) — 부분 취소를 가르지 못한다. 입금대기 실패를 결제만 내리기 — 어느 만료도 그 주문을 집지 않아 재고가 영원히 잡힌다(원문 2026-10-21 이 고친 것) |
| **PE-12** | **M-1: 조회가 다른 주문번호를 답한 결제는 `failed` 다**(R-6). 조건은 조회 응답의 `paymentKey` 가 물은 키와 같고 `orderId` 만 다를 때다. 원문에는 `{"code":"OTHER_ORDER"}` 만 남긴다(남의 주문의 원문·`secret` 을 이 행에 넣지 않는다). 3-D 의 `afterLookup`(`PaymentController.java:417`)과 `afterConfirm` 의 거절 뒤 조회(`:401`)에 같은 규칙이 든다 — P-408 은 422 「결제가 승인되지 않았습니다…」가 되어 손님이 새 키로 다시 결제할 수 있다 | 3-D 검토 M-1(확인 — 「failed 로 내리는 것이 안전해 보인다(추정 — 토스가 주문번호가 다른 승인을 거절한다는 전제)」). 결제 키는 결제 하나에 발급되고 그 결제는 `orderId` 하나를 갖는다 — 그 키는 이 주문의 결제가 될 수 없다(추정 — 공식 문서에 문장은 없다. 다만 주문번호 표기가 달라 생기는 오판이면 3-D 의 승인 응답 대조(`MISMATCH`)도 같이 깨지므로 CQ2 (나) 수동 실측이 함께 드러낸다). 남는 위험(그 키가 실제로 남의 주문에서 승인됐는데 그 주문에 결제 행이 없음)은 A-508 이 이 `failed` 행을 조회해 「`failed` 인데 PG 는 `DONE`」으로 띄운다 | 그대로 `pending`(3-D) — 주문 A 로 인증만 한 키를 주문 B 에 보내면 B 의 재고가 3-E 대사까지 묶인다(M-1). A-508 에서 사람이 반영 — 같은 결론을 사람이 누르게 할 뿐이다 |
| **PE-13** | **M-2: 기록 트랜잭션은 `DataAccessException` 과 `TransactionException` 을 함께 잡는다**(`PaymentController.java:470`). 승인 뒤 연결을 못 얻거나 커밋이 실패해도 트랜잭션 3(원문만)·ERROR 한 줄(주문 id)·500 「결제는 완료되었으나…」로 간다. `PaymentLedger` 도 같다 | 3-D 검토 M-2(확인 — 「승인 뒤 풀 고갈이면 문구·주문 id 줄·원문 저장이 없다」). Spring 의 커밋 실패는 `TransactionSystemException`(`TransactionException` 의 하위)이다(추정 — 9절 5) | 미룸 — 바꿀 곳이 `catch` 한 줄이고 3-E 의 `PaymentLedger` 가 같은 꼴을 새로 쓴다 |
| **PE-14** | **입금 기한 만료**(`DepositExpiry`, 2.4). `PaymentExpiry` 꼴(데몬 스레드 하나, `scheduleWithFixedDelay` 1분, `DisposableBean`). 고르기: `awaiting_deposit` 주문의 `pending` 주문결제 가운데 **결제 행 생성 + 코어 상한(CQ24)** 이 지난 것, 확인 시각(`payments.updated_at`) 오름차순 20건. 주문마다 **트랜잭션 밖에서** 조회 → (입금 대기면) 우리가 `cancel` → 결과가 불명·거절이면 조회 한 번 더. 로컬 만료는 PG 가 `CANCELED` 또는 실패(만료 접기 포함 — PE-16)를 답했을 때만이다. PG 가 `DONE` 이면 `settle` 이 `paid` 로 적는다(놓지 않는다). 그 밖은 아무것도 바꾸지 않고 확인 시각만 민다. 결제 설정이 `configured` 가 아니면 PG 단계를 통째로 건너뛴다(로컬 만료도 없다) | 3-D 14절 I-8(확인 — 클라이언트 키는 공개, `validHours` 최대 2160시간). 공식: 입금 기한이 지나도 상태는 `WAITING_FOR_DEPOSIT` 그대로이고 웹훅이 없다(DEPOSIT_CALLBACK 흐름도, 확인), 「구매자가 가상계좌에 입금을 아직 안 했다면 … 환불 계좌 파라미터를 추가할 필요가 없습니다. 입금 전에는 부분 취소를 할 수 없고 전체 금액 취소만」(reference 취소, 확인). 원문 50 「입금 기한 만료」(확인 — 확인 시각 밀기, 결제사가 없으면 건너뜀, 한 번에 20건) | PG `dueDate` 를 기준으로(원문) — 구매자가 `validHours` 를 정한다(I-8). 취소 없이 로컬만 만료 — 그 뒤 입금이 들어오면 돈은 받았는데 주문은 실패다(「`failed` 인데 PG 는 `DONE`」을 우리가 만든다). 기준을 주문 생성으로 — 계좌 발급(결제 행 생성) 뒤 시간이 상한보다 짧아질 수 있다(최대 10분) |
| **PE-15** | **`cancel` 의 첫 호출은 입금 기한이다**(R-7). `cancel(paymentKey, "입금 기한 만료", null, "deposit-expire-" + payments.id)` — 전액(`cancelAmount` 없음), 환불 계좌 없음, 멱등키는 결제마다 고정이라 다음 회차의 재시도가 같은 키다. 입금 뒤 취소는 환불 계좌가 필수라 거절된다 — 그때 조회가 `DONE` 을 보고 `paid` 로 적는다 | 3-D PD-4 의 `cancel` 은 공식 경로·칸으로 구현·선 시험됐다(확인). 공식 멱등키 15일·300자(3-D 부록 A), 가상계좌 취소의 환불 계좌 필수·입금 전 예외(reference, 확인) | 3-G 까지 미룸 — 입금 기한을 PG 취소 없이 닫으면 PE-14 의 버린 대안이 된다 |
| **PE-16** | **가상계좌 `expired` 접기**(R-8): `TossGateway` 의 상태 접기에 한 줄 — `status = WAITING_FOR_DEPOSIT` 이고 `virtualAccount.expired = true` 이면 FAILED. 그 밖은 PD-7 그대로 | 공식: 입금 기한 만료 뒤에도 상태는 `WAITING_FOR_DEPOSIT`(흐름도), `virtualAccount.expired` 「가상계좌의 만료 여부」, `dueDate` 「지난 시점에 입금을 시도하면 실패」(reference, 확인). 접지 않으면 PG 쪽 기한이 먼저 지난 계좌를 우리 취소가 거절당할 때(추정) 그 행이 영원히 남는다 | 접지 않기 — 위 경우가 막힌다. `PgPayment` 에 칸을 더하기 — 중립 타입이 커진다. **`expired` 의 정확한 뜻(기한 순간 참이 되는가)은 미확인** — CQ2 (다) |
| **PE-17** | **A-508 목록**(`GET /api/admin/shop/payments`). 기간 `from`·`to`(날짜, 서버 시간대 하루 경계 `from 00:00 ≤ t < to+1 00:00` — `ZoneId` 를 인자로 받아 시험에서 고정), 기본 최근 1주, `to − from ≤ 31일`(넘으면 422), 한쪽만 오면 빈 쪽을 채운다(`to` = 오늘, `from` = `to − 7일`). 선택 `status`(`pending`·`approved`·`failed`). 행은 **`pending` 이 기간과 무관하게 맨 앞**, 그다음 `created_at` 내림차순·`id`. **쪽 크기 20**, `LIMIT 21` 로 「다음 쪽」만 알린다(합계 없음). 쪽의 행마다 조회 API 를 부른다 — 차례대로, 시작 전 경과가 **예산 20초**를 넘었으면 남은 행은 `not_checked`. 조회가 `BadKey` 면 그 행부터 남은 행을 부르지 않는다. 결제 설정이 `configured` 가 아니면 조회 0·모두 `not_checked`. **관리자마다 분당 10쪽**(`ondolithj.rate-limit.payment-reconcile`, 키 `payment-reconcile:<actor id>` — 임의값). 넘으면 429·조회 0 | 원문 50 「대사 조회 기간 — 기본 최근 1주일 / 상한 31일」·「자동 루프를 만들지 않는다. A-508 을 열었을 때 조회」, 원문 `PaymentsToReconcile`(확인 — 「대기」는 기간과 무관하게 먼저), 원문 `ReconcileBudget` 20초(확인 — CloudFront 기본 응답 시한 30초 안, 원문 D72. 이 저장소의 Phase 4 배포가 같은지는 추정), 원문 GAP-16(확인 — 500건 자름). 조회 오류 표에 403 `FORBIDDEN_CONSECUTIVE_REQUEST` 가 있다(3-D 2.3, 확인) — 관리자 IP 한도 60/분(`RateLimitProperties`, 확인) × 20 이면 손님의 「다시 확인」과 같은 키로 분당 천 번대가 된다. 하루 경계 CQ22 (가) | 쪽 없이 상한 500(원문) — GAP-16. 화면을 열지 않고 백그라운드로 대조 — 원문이 거부(멈춘 것을 알려 줄 장치가 또 필요). 조회 호출마다 짧은 시한(원문 5초) — 공장 시그니처가 바뀐다. `ponytail:` 한 호출이 30초까지 걸리면 그 쪽은 예산 + 30초다 — CloudFront 뒤에서 끊기면 그때 공장에 시한 인자를 더한다 |
| **PE-18** | **차이 분류**(행마다 `diff` 낱말 하나 — 화면이 문구로 바꾼다): `match`, `paid_not_recorded`(우리 `pending` · PG 승인 — **가장 위험**, 반영 가능), `pg_failed`(우리 `pending` · PG 실패·만료 — 반영 가능), `pg_waiting`(우리 `pending`·주문 `payment_pending` · PG 입금 대기 — 반영 가능), `pg_cancelled`(우리 `pending` · PG 취소됨 — 사람), `pg_not_found`(우리 `pending` · PG 에 그런 결제가 없음 — 결제 행 생성 40분 뒤부터 반영 가능, R-18), `failed_but_done`(우리 `failed` · PG 승인 — 토스에서 취소, PE-20), `approved_not_done`(우리 `approved` · PG 취소됨·입금 대기 — 사람, PE-21), `amount_mismatch`, `other_order`, `lookup_failed`(불명), `bad_key`, `not_checked`. 우리 `failed` · PG 실패·없음·대기·취소됨, 우리 `approved` · PG 승인(같은 금액), 우리 `pending`·주문 `awaiting_deposit` · PG 입금 대기는 `match`. **조회하지 않은 행을 `match` 로 그리지 않는다.** 행에는 저장된 원문의 `status`(`raw_response ->> 'status'`)도 싣는다 — PG 가 닿지 않을 때도 「기록 실패 흔적」(우리 `pending` 인데 저장 원문이 `DONE`)이 보인다 | 원문 `Reconcile`(확인 — 「PG 는 승인, 우리는 대기 — 돈이 나갔는데 주문에 반영되지 않았다」, 「조회하지 않은 것을 일치로 그리지 않는다」, 원문 시험 `TestReconcileWithoutGatewayMarksRowsInsteadOfPanicking`) | 차이 유형 필터(원문 입력 칸) — 쪽마다 조회하므로 차이로 거르려면 기간 전체를 조회해야 한다 |
| **PE-19** | **PG 결과로 반영**(`POST /api/admin/shop/payments/{paymentId}/resolve`, 본문 없음). 권한은 `payment.view`(애너테이션) + **처리기 안에서 `order.update`**(없으면 403 — `@AdminPermission` 은 권한 하나를 받는다). **재인증 없음**(R-11). 결제가 `kind = 'order'`·`pending` 이 아니면 409 「반영할 것이 없습니다」. 조회 → `settle` → 결과: `paid`·`awaiting_deposit`·`failed` 면 200 `{result}` 이고 **같은 트랜잭션** `recordInTx(PAYMENT_RESOLVE, 결제 id, "<PG 상태> → <결과>")`(기록이 실패하면 반영도 되돌린다). **반영에서만** 조회가 「없음」(`NotFound`)이고 결제 행이 40분 넘게 묵었으면 `failed`(원문 `{"code":"NOT_FOUND"}` — R-18). 대기·취소됨·40분 안의 없음은 409 「반영할 것이 없습니다」, 조회 실패·금액 다름은 502 「결제사 조회에 실패했습니다」, 결제 설정이 `configured` 가 아니면 503, 기록 DB 오류는 500(모두 작업 로그 없음). 다른 주문번호는 M-1 규칙대로 `failed` 다(PE-12). 관리자 한도(PE-17)에 센다 | 원문 19 A-508(확인 — 폼은 결제 id 만, 금액을 받지 않는다, `payment.view` + `order.update`, 주문 행 잠금, 「PG 조회 실패 상태에서 추정 반영」 거부). CQ13 (가)가 「대사 반영」을 같은 트랜잭션 기록으로 묶었다(개요, 확인). `AdminPermission.java`(확인 — 값 하나) | 재인증 — 결과를 관리자가 고르지 못하고 PG 가 정한다(우리 장부를 PG 에 맞출 뿐). 원문의 거부 403 기록 — 이 저장소의 권한 거부는 표준 403 이고 `*_DENIED` 는 최고 관리자 검사에만 있다 |
| **PE-20** | **「`failed` 인데 PG 는 `DONE`」의 처분(3-G 전).** A-508 이 `failed_but_done` 으로 띄우고 「토스페이먼츠 상점관리자에서 이 결제를 취소(환불)하세요」를 보인다. 앱 안에서는 고치지 않는다 — `payments_final` 이 `failed → approved` 를, `payments_pg_key_key` 가 같은 키의 새 행을 막고(V24, 확인), 주문은 대개 이미 `payment_failed`(종료 상태)이고 재고도 풀렸다. 상점관리자에서 취소하면 다음 조회가 `CANCELED` 라 그 행은 `match` 로 바뀐다 — 「확인함」 칸이 따로 필요 없다 | 3-D 11절·`docs/decisions.md` 3-D 결과 「3-E A-508 입력 ②」(확인 — 500 `RECORD`, 원문이 남지 않음, 만료가 재고를 돌려줌). `OrderStatus.java:32-33`(확인 — `payment_failed` 는 나가는 전이가 없다) | 3-E 에서 앱 안 환불(`cancel` + 금액) — 3-G 의 환불 표·멱등·재시도 규칙을 앞당긴다. 새 결제로 표시 — 트리거·전이 표를 뚫는다 |
| **PE-21** | **입금 오류(`DONE → WAITING_FOR_DEPOSIT`)의 처분.** 우리가 이미 `paid`·`approved` 로 적은 뒤 PG 가 입금 오류로 되돌리면 앱은 되돌리지 못한다(`payments_final`·전이 표). 웹훅 처리는 그 결제가 `pending` 이 아니라 `unchanged` 로 끝나므로 **조회 없이** 지나간다 — 대신 A-508 이 `approved_not_done` 으로 띄운다. 발송(3-F) 전에 A-508 을 보는 것은 운영 절차다 | 공식: 「입금 오류가 일어나면 결제 상태가 `DONE` 에서 `WAITING_FOR_DEPOSIT` 으로 변경 … 구매자에게 다시 입금하도록 안내」(DEPOSIT_CALLBACK, 확인). 우리 화면은 가상계좌를 열지 않는다(3-D R-2 — 이 길은 SDK 를 직접 부른 경우뿐) | 처리가 `approved` 결제의 웹훅마다 조회 — 정상 결제의 모든 상태 알림이 조회 하나씩을 더 부른다. 주문을 되돌리는 새 전이 — 3-C 전이 표를 바꾼다 |
| **PE-22** | **A-603**(`GET /api/admin/shop/webhooks?page=`). `payment.view`. 행은 `received` 가 먼저, 그다음 수신 시각 내림차순, 쪽 100, `LIMIT 101` 로 다음 쪽. 칸은 `id, pg, event_type, order_no, status, outcome, created_at, payload_head(앞 4,096자 — left(payload::text, 4096)), payload_cut`. 재처리 단추 없음 — 남은 행의 결제는 A-508 반영이 닫는다. 기간 조회는 3-F(R-12) | 원문 13 A-603·86 5.8 「원문 앞 4,096자만 읽는다」·W3-45 「100건씩」(확인), 원문 `WebhookPayloadHead`(확인) | 원문 통째 — 64 KiB × 100 이 한 쪽이 된다 |
| **PE-23** | **V25**(4절): `webhook_events`(서명이 맞고 우리 결제와 맞은 알림만), 삭제·정해진 칸 고치기·끝난 행의 상태 고치기를 거부하는 트리거(V23 `commerce_refuse_change()` 재사용 — **append-only, 상태만 `received` 에서 한 번 바뀐다**), 색인 `(pg, event_id)` UNIQUE·`received` 부분 색인·수신 시각, `payments (status, created_at) WHERE status = 'pending'`. 원문은 가린 뒤 넣는다(PD-20 가림 재사용 — 결제 상태 알림의 `data` 는 Payment 객체라 `secret`·카드 칸이 섞일 수 있다). 행 수 상한은 두지 않는다(R-13). 권한 `payment.view`·`order.update` 를 심고 operator 에 준다 | 원문 `00013`(확인 — `(pg, event_id)` UNIQUE 「두 PG 가 같은 ID 를 발급하면 단일 칼럼 UNIQUE 는 정상 이벤트를 중복으로 버린다」, 「수신」 부분 색인), 원문 15 2.5(operator 전역, 3-A2 V21 시드 꼴 — 확인), CQ15 (가) | `error` 500자 칸(원문) — 예외 메시지에 결제 키가 섞일 수 있다. 낱말 `outcome` 만 둔다 |
| **PE-24** | **가상계좌 안내 화면은 따로 두지 않는다.** 성공 화면의 `awaiting_deposit` 문구만 「입금을 기다리고 있습니다. 입금 기한 안에 입금하지 않으면 주문이 취소됩니다」로 바꾼다. 계좌번호·은행·기한을 우리 화면에 그리지 않는다(R-14) | 우리 결제창은 카드만 연다(3-D R-2·PD-2) — 가상계좌는 SDK 를 직접 부른 사람만 만들고, 그 사람은 토스 결제창에서 계좌를 이미 봤다. 저장 원문은 PD-20 이 13~19자리 숫자를 가린다 — 계좌번호가 그 길이면 원문에 남지 않는다(추정) | 원문 `virtualAccount` 를 읽어 안내 화면 — 가림을 풀어야 하고, 쓰는 사람이 없는 화면이다 |
| **PE-25** | **로그.** 400 거부는 WARN — 10초에 한 줄, 그동안 삼킨 수를 다음 줄에(처리기 안의 시각·셈 두 칸, 새 클래스 없음). 줄에는 고정 낱말 사유·`{pg}`·본문 크기만 싣는다(헤더 값·본문·주문번호 없음 — 주문번호 400 은 사유 낱말만). 중복 200 은 DEBUG. 처리 실패는 ERROR 에 행 id·클래스 이름. 결제 키는 앞 네 글자(3-D 5절) | 원문 `logThrottle`(확인 — 「인증 없는 주소에서 거부마다 한 줄이면 밖에서 로그를 채운다」), 개요 4.5-5(확인) | 원격 IP 를 싣기 — 프록시 뒤에서 한 IP 로 뭉친다(D86 1.12), 시각·사유로 충분하다 |
| **PE-26** | **게이팅·CSRF·크기.** 처리기는 `/api/webhooks/payment/{pg}` 하나이고 커머스 패키지라 cms 에는 매핑이 없다(지어낸 경로와 같은 404). CSRF 는 `csrf.spa()` 에 `ignoringRequestMatchers(POST /api/webhooks/payment/{pg})` 한 줄 — **접두 일치로 넓히지 않는다.** 요청 크기는 **`/api/webhooks/payment/` 로 시작하는 POST 면 64 KiB** — 다른 예외는 올리는 쪽이라 정확히 일치만 받지만, 이것은 내리는 쪽이라 접두로 넓히는 것이 fail-closed 다. 처리기는 세션을 읽지도 만들지도 않는다(`@PublicApi`, `getSession` 없음) | 개요 4.5-5 「CSRF 제외는 정확히 그 경로 하나 — 접두 일치로 넓히면 다른 POST 가 CSRF 없이 열린다」(확인), `SecurityConfig.java:53`·`RequestSizeLimit.java:105-114`(확인), 원문 `maxWebhookBody` 64 KiB(확인) | 웹훅을 별도 필터 체인으로 — 체인 둘의 순서·헤더를 다시 맞춘다. 64 KiB 를 정확히 일치로 — 변형 경로(끝 `/`)가 1 MiB 를 받는다. **남는 흔적**: cms 에서 64 KiB~1 MiB 본문은 413, 작은 본문은 404 다 — 상품 사진 예외(3-A2)와 같은 부류의 FR-710 흔적이고 받아들인다(R-15) |

---

## 2. 동작

처리기는 `TransactionTemplate` 을 쓴다. PG 호출은 언제나 트랜잭션·DB 연결 밖이다(CQ7). 시각은 DB 시계(`clock_timestamp()`)이고 발송 시각 5분만 앱 시계다(PG 가 준 글자와 견주므로).

### 2.1 웹훅 수신 `POST /api/webhooks/payment/{pg}` — 본문 `byte[]`

0. 요청 크기 필터가 64 KiB 를 먼저 본다(413). CSRF 는 이 경로만 건너뛴다.
1. `{pg}` 가 `toss` 가 아니면 404. 설정을 질의 하나로 읽고 `configured` 가 아니면 404.
2. 보안 키 행이 없거나 열 수 없으면 400(`no_key`).
3. `verifyWebhook(key, {소문자 이름 둘}, body, Instant.now())`. `Rejected` → 400. `Ignored` → 200·기록 없음(DEBUG).
4. `Verified(e)`: 주문번호 꼴(3-D `ORDER_NO`)이 아니면 400. **수신 트랜잭션**:
   ```sql
   SELECT id FROM orders WHERE order_no = ?;                                   -- 없으면 400(no_order)
   -- 결제 상태 알림
   SELECT id FROM payments WHERE pg = 'toss' AND payment_key = ? AND order_id = ?;   -- 없으면 200·기록 없음
   -- 입금 알림: 그 주문의 주문결제 가운데 secret 이 있는 행(앱에서 상수 시간 비교). 맞는 행이 없으면 400(no_secret·secret)
   SELECT id, secret FROM payments WHERE order_id = ? AND kind = 'order' AND secret IS NOT NULL;
   INSERT INTO webhook_events (pg, event_id, event_type, order_id, payment_id, payload)
     VALUES ('toss', ?, ?, ?, ?, ?::jsonb) ON CONFLICT (pg, event_id) DO NOTHING RETURNING id;   -- 0행 = 중복 200
   ```
   `payload` 는 `PaymentController.mask` 를 거친 본문이다. DB 오류면 500(ERROR 한 줄).
5. 커밋 뒤 200, 그다음 처리 일감(행 id)을 큐에 넣는다. 넘치면 WARN 한 줄이고 행은 `received` 로 남는다.

- 응답 본문은 늘 비어 있다. `Set-Cookie` 가 없다(세션·`XSRF-TOKEN` 모두 — P3E-3).
- 질의는 서명 검증 앞에 하나(설정), 뒤에 셋 이하다. 서명이 틀린 요청은 설정 질의 하나와 HMAC(본문 64 KiB 이하) 하나만 쓴다 — 공개 결제 준비 GET(질의 하나)과 같은 부류다.

### 2.2 웹훅 처리(큐 스레드)

1. `SELECT w.payment_id, p.status, p.kind FROM webhook_events w JOIN payments p ON p.id = w.payment_id WHERE w.id = ? AND w.status = 'received'` — 0행이면 끝.
2. 결제가 `pending` 이 아니거나 `kind` 가 `order` 가 아니면 `done`·`unchanged`.
3. `PaymentLedger.settle(paymentId)`(2.3) → 결과 낱말.
4. `UPDATE webhook_events SET status = ?, outcome = ?, updated_at = now() WHERE id = ? AND status = 'received'`. 판정이 났으면(`paid`·`awaiting_deposit`·`failed`·`unchanged`) `done`, 그 밖(`unknown`·`mismatch`·`disabled`·`error`)은 `failed`.
5. 예외는 삼키고 ERROR(행 id·클래스 이름). 스레드는 다음 일감을 받는다.

### 2.3 `PaymentLedger` — 조회 결과를 장부에 적는 한 곳

`settle(paymentId, byAdmin)` 는 웹훅 처리(`false`)·A-508 반영(`true`)이 부른다. 입금 기한은 `release(…)`(아래)와 `record(…)` 를 직접 쓴다. `byAdmin` 이 바꾸는 것은 하나다 — 조회가 `NotFound` 이고 결제 행이 40분 넘게 묵었으면 판정을 FAILED(`NOT_FOUND`)로 둔다(R-18). 그 밖은 아래 표 그대로다.

1. 읽기(잠금 없음): 결제(`status`·`kind`·`payment_key`)와 주문(`id`·`order_no`·`total_amount`). `pending`·`order` 가 아니면 `unchanged`.
2. `PaymentSettings.active()` 가 없으면 `disabled`. 있으면 **트랜잭션 밖에서** `lookup(payment_key)` 한 번.
3. 판정 = `PaymentController.afterLookup(outcome, orderNo, total)`(3-D 판정 + M-1). `BadKey` 는 `afterLookup` 이 UNKNOWN 으로 접는다.
4. `record(verdict)` — **트랜잭션**: `SELECT status FROM orders WHERE id = ? FOR NO KEY UPDATE` → 결제가 아직 `pending` 인지 본다(아니면 `unchanged`) → 아래 표.

| 판정 | 주문(잠근 뒤) | 쓰기 | 결과 |
|---|---|---|---|
| PAID | `payment_pending`·`awaiting_deposit` | 결제 비교-교환 `→ approved`(원문 가림·`secret`·`approved_at`) → `move(… → paid)` | `paid` |
| WAITING | `payment_pending` | 결제 원문·`secret`(상태 `pending` 그대로) → `move(payment_pending → awaiting_deposit)` | `awaiting_deposit` |
| WAITING | `awaiting_deposit` | 없음 | `unchanged` |
| FAILED | `payment_pending` | 결제 `→ failed`(원문) | `failed`(결제대기 만료가 다음 회차에 재고를 푼다) |
| FAILED | `awaiting_deposit` | `release`: `move(awaiting_deposit → payment_failed)` → 상품 id 순 `FOR KEY SHARE` → 조합 id 순 `FOR NO KEY UPDATE` → 재고 증감 → 결제 `→ failed` | `failed` |
| MISMATCH | — | 없음, ERROR(주문 id·두 금액) | `mismatch` |
| UNKNOWN(대기·취소됨·없음·불명·키 거부) | — | 없음 | `unknown` |

- 결제 비교-교환은 3-D 의 `FINISH`(`WHERE id = ? AND status = 'pending'`)를 그대로 쓴다. 0행·`move` 거짓이면 되돌리고 `unchanged`(다른 경로가 먼저 닫았다).
- `release` 의 재고 문장은 `PaymentExpiry` 의 `LOCK_PRODUCTS`·`LOCK_VARIANTS`·`RESTORE`(`PaymentExpiry.java:38-45`) 그대로이고 패키지 안에서 공유한다 — 재고를 돌려주는 SQL 은 한 벌이다.
- `DataAccessException`·`TransactionException` 은 되돌림 뒤 `error`(PE-13). A-508 반영은 이것을 500 으로 바꾼다.

### 2.4 입금 기한 만료(`DepositExpiry.sweep`)

```sql
-- 고르기(잠금 없음). 확인 시각(updated_at)이 오랜 것부터 — 늘 실패하는 앞줄이 나머지를 막지 않는다(원문 50)
SELECT p.id, p.order_id, p.payment_key, o.order_no, o.total_amount
  FROM payments p JOIN orders o ON o.id = p.order_id
 WHERE p.status = 'pending' AND p.kind = 'order' AND o.status = 'awaiting_deposit'
   AND p.created_at <= clock_timestamp() - make_interval(hours => ?)          -- CQ24 상한
 ORDER BY p.updated_at, p.id LIMIT 20;
```

결제 설정이 `configured` 가 아니면 고르지도 않는다. 행마다(트랜잭션 밖):

1. `lookup` → 판정(2.3 3). PAID → `record`(`paid` — 놓지 않는다). FAILED(실패·만료·`expired` 접기) → 4. WAITING·CANCELLED → 2. PENDING·UNKNOWN·MISMATCH → 3.
2. `cancel(key, "입금 기한 만료", null, "deposit-expire-" + id)`. 응답이 `Done` 이고 주문번호가 같고 상태가 CANCELLED → 4. 그 밖(`Declined`·`BadKey`·`Unknown`·다른 상태) → 조회 한 번 더: PAID → `record`(`paid`), CANCELLED·FAILED → 4, 그 밖 → 3.
3. 아무것도 바꾸지 않는다. `UPDATE payments SET updated_at = now() WHERE id = ? AND status = 'pending'`(확인 시각 밀기 — V24 트리거 목록 밖의 칸) → WARN 한 줄(주문 id·고정 낱말).
4. `release` 트랜잭션: `SELECT id FROM orders WHERE id = ? AND status = 'awaiting_deposit' FOR NO KEY UPDATE`(0행이면 끝 — 다른 경로가 먼저 바꿨다) → 결제가 아직 `pending` 인지(아니면 되돌림) → `move(awaiting_deposit → payment_failed)` → 상품 → 조합 → 재고 → 결제 비교-교환 `→ failed`(원문은 취소 응답·조회 응답을 가린 것). 비교-교환 0행이면 되돌린다.

- **로컬 만료는 PG 가 취소·실패를 답한 뒤에만 있다.** 취소가 불명·거절이면 결코 로컬로 만료하지 않는다 — 조회와 취소 사이에 입금이 들어올 수 있고, 입금 뒤 취소는 우리가 보내지 않는 환불 계좌를 요구해 거절된다(공식, 확인) → 다시 조회가 `DONE` → `paid`.
- 처음 조회가 CANCELLED 여도 곧장 4 로 가지 않고 2 를 거친다 — 우리가 부른 취소의 응답 또는 그 뒤 조회만 로컬 만료의 근거다. 상점관리자가 입금 전에 취소한 계좌는 우리 취소가 거절되고(이미 취소 — 코드는 미확인) 그 뒤 조회가 CANCELLED 라 4 로 간다. 공식은 입금 전 부분 취소가 없다고 적는다(확인).
- **남는 위험**(R-9): PD-7 이 `PARTIAL_CANCELED` 를 CANCELLED 로 접으므로, 입금(`DONE`)을 우리가 끝내 적지 못한 채 상점관리자가 부분 취소까지 한 계좌는 4 로 가 재고가 풀리고 남은 돈이 PG 에 있다. 웹훅·조회를 모두 놓치고 상한 안에 사람이 부분 취소까지 한 경우뿐이다. A-508 은 그 행을 `failed` · PG 취소됨으로 보여 `match` 로 그린다 — 3-G 가 PG 잔액(`balanceAmount`)을 대조할 때 드러난다.
- 예외는 주문마다 삼키고 WARN(클래스 이름) 뒤 다음 행이다. 고르기 질의의 예외도 삼킨다(타이머가 멈추지 않게 — 3-D `PaymentExpiry` 와 같다).
- `ponytail:` 한 회차 20건 × 최악 호출 셋 × 30초 — PG 가 멈추면 한 회차가 길어지고 다음 회차가 밀린다(고정 지연). 입금 기한은 분 단위 정밀도가 필요 없다.

### 2.5 A-508

**GET** `?from&to&status&page`:

1. 권한 `payment.view`. 기간 검사(PE-17) → 422 `errors.from`·`errors.to`(시작 > 끝, 31일 초과, 날짜 꼴 아님).
2. 관리자 한도(PE-17) — 넘으면 429·`Retry-After`, 질의·조회 0.
3. 질의 하나:
   ```sql
   SELECT p.id, p.kind, p.status, p.amount, p.payment_key, p.created_at, p.raw_response ->> 'status' AS recorded,
          o.order_no, o.status AS order_status, o.total_amount
     FROM payments p JOIN orders o ON o.id = p.order_id
    WHERE (p.status = 'pending' OR (p.created_at >= ? AND p.created_at < ?)) AND (? IS NULL OR p.status = ?)
    ORDER BY (p.status = 'pending') DESC, p.created_at DESC, p.id DESC LIMIT 21 OFFSET ?;
   ```
4. 앞 20행을 차례대로 조회(예산·`BadKey`·설정 — PE-17) → 차이 분류(PE-18).
5. 200 `{from, to, page, has_next, items[]}`. 행: `{payment_id, order_no, kind, created_at, status, order_status, amount, key_head(앞 네 글자), recorded_status, pg_status, pg_amount, diff, resolvable}`. 결제 키 전체·`secret`·원문·카드 값이 없다. `resolvable` = `kind = 'order'` 이고 `diff` ∈ {`paid_not_recorded`, `pg_failed`, `pg_waiting`} 이거나, `pg_not_found` 이고 결제 행이 40분 넘게 묵었을 때.

**POST** `/{paymentId}/resolve`(PE-19). 꼴이 UUID 가 아니면 404. 한도 → 권한(`order.update`) → 행이 `order`·`pending` 인지(409) → `settle` → 결과별 응답·같은 트랜잭션 작업 로그. 작업 로그를 같은 트랜잭션에 넣으려고 `PaymentLedger.record` 는 「쓰기 뒤에 같은 트랜잭션에서 부를 콜백」 하나를 받는다(웹훅·입금 기한은 빈 콜백).

### 2.6 A-209 바뀌는 곳

- `GET` 응답에 `webhook_key_set`. `POST` 본문에 `webhook_key`(빈 칸 = 그대로). 칸 검사·봉인·같은 트랜잭션 기록은 시크릿과 같은 줄을 탄다(3-D 2.6). 작업 로그 요약은 바뀐 키 이름(`payment.webhook_key`)뿐이다.
- 화면 문구: 「웹훅 보안 키 — 개발자센터 API 키 메뉴의 보안 키. 웹훅 서명 검증에만 쓰고, 연결 확인으로는 확인하지 못합니다. 비워 두면 웹훅을 받지 않습니다(결제는 됩니다).」

### 2.7 잠금 순서

| 경로 | 잡는 차례 |
|---|---|
| 웹훅 수신 | 잠금 없음. `webhook_events` INSERT 의 FK 가 주문·결제 행에 `KEY SHARE` 를 건다 — `FOR NO KEY UPDATE` 와 호환이라 승인·`settle`·만료를 기다리지 않는다(추정 — 9절 4) |
| `settle`(PAID·WAITING·FAILED + `payment_pending`) | `orders`(한 행) → `payments`(한 행) — 3-D 승인 트랜잭션 2 와 같다 |
| `settle`(FAILED + `awaiting_deposit`)·입금 기한 `release` | `orders` → `products`(id 순, KEY SHARE) → `product_variants`(id 순) → `payments` |
| A-508 반영 | `settle` 과 같고 끝에 `operation_logs` INSERT |
| 확인 시각 밀기 | `payments`(한 행)만 — 다른 것을 쥐지 않는다 |
| 3-D 의 승인·결제대기 만료·트랜잭션 3 | 그대로(3-D 2.5) |

- **결제 상태를 바꾸는 모든 문장은 그 주문 행 잠금 뒤에 있다**(3-D 트랜잭션 3·확인 시각 밀기는 상태를 바꾸지 않는다). 그래서 같은 주문의 승인·웹훅·반영·두 만료는 주문 행에서 줄을 서고, 늦은 쪽은 비교-교환 0행으로 끝난다.
- `release` 는 결제대기 만료와 같은 상품·조합 차례다 — 상품 지우기(상품 `FOR UPDATE` → CASCADE)와 상품 행에서 줄을 선다(3-D 14절 M-1).
- 시험 연결에만 `lock_timeout`. 교착은 한쪽 500(재시도 없음 — Phase 2 와 같은 한계).

### 2.8 돈·보안 경로의 경쟁과 위조

| # | 상황 | 결과 | 시험·변이 |
|---|---|---|---|
| 1 | 위조 웹훅(보안 키 모름) | 서명 불일치 400, 기록·조회 0 | P3E-3, V1 |
| 2 | 진짜 웹훅을 5분 안에 다시 보냄 | 같은 이벤트 키 — 200 중복, 처리 0 | P3E-3 ①, V3 |
| 3 | 진짜 웹훅을 5분 뒤에 다시 보냄 / 시각 헤더만 바꿈 | 400 / 서명 불일치 400 | P3E-2, V2 |
| 4 | 보안 키 유출 | 위조는 되지만 상태는 조회가 정한다 — 돈이 움직이지 않는다. 우리 주문·결제와 맞는 행만 생기고 조회를 더 부르게 할 수 있다(입금 알림 거래 키는 마음대로 지을 수 있다) → 운영이 보안 키를 재발급(R-13) | — |
| 5 | 순서 뒤바뀜(`DONE` 알림 뒤 `WAITING` 알림) | 처리마다 지금 상태를 조회 — 늦은 알림은 `unchanged` | P3E-4 |
| 6 | 같은 이벤트 두 건이 동시에 | UNIQUE 가 하나만 — 진 쪽 200 중복 | P3E-3 ①, V3 |
| 7 | 다른 이벤트 둘이 같은 결제에(상태 알림 + 입금 알림 — 공식 「두 번 전송」) | 행 둘, 처리는 한 스레드 차례 — 둘째는 `pending` 이 아니라 조회 0 | P3E-4 |
| 8 | 웹훅 처리 ↔ 승인 트랜잭션 2(3-D) | 주문 행에서 줄 — 진 쪽은 같은 결과(`paid`)를 보고 쓰지 않는다 | P3E-5, V11 |
| 9 | 웹훅 처리 ↔ 결제대기 만료 | 만료는 `pending` 결제가 있는 주문을 건너뛴다. 웹훅이 `failed` 로 내리면 다음 회차 만료가 푼다 — 재고 한 번 | P3E-5 |
| 10 | 웹훅 처리 ↔ 입금 기한 | 둘 다 주문 행이 먼저. 입금 기한은 PG 가 취소·실패를 답한 뒤에만 로컬 만료 — `DONE` 과 함께 참일 수 없다. 늦은 쪽 0행 | P3E-6, V10 |
| 11 | 입금 기한의 조회와 취소 사이에 입금 | 취소가 환불 계좌 없음으로 거절 → 다시 조회 `DONE` → `paid` | P3E-6, V8 |
| 12 | 입금 기한의 취소가 결과 불명 | 다시 조회 → `WAITING` 이면 아무것도 안 함·확인 시각 밂, 다음 회차 같은 멱등키 | P3E-6, V8·V19 |
| 13 | A-508 반영 ↔ 웹훅 처리 / 두 관리자 동시 반영 | 주문 행 + 비교-교환 — 한 번만 전이·작업 로그 한 행. 진 쪽 409 | P3E-8 |
| 14 | 승인 성공 + 기록 실패(3-D 트랜잭션 3) | `pending` + 원문 `DONE` — 상태 알림이 오면 처리가 닫고, 아니면 A-508 `paid_not_recorded` → 반영 | P3E-4·7 |
| 15 | 「`failed` 인데 PG 는 `DONE`」 | A-508 `failed_but_done`, 상점관리자 취소 안내(PE-20) | P3E-7 |
| 16 | 다른 주문의 결제 키(M-1) | 조회 주문번호가 다르면 `failed` → 재결제·만료가 연다 | P3E-11, V17 |
| 17 | 입금 오류(`DONE → WAITING_FOR_DEPOSIT`) 뒤 | 우리 `paid` 그대로, A-508 `approved_not_done`, 사람(PE-21) | P3E-7 |
| 18 | 상품 지우기 ↔ `release` | 상품 `KEY SHARE` 먼저 — 40P01 없음(3-D P3D-17 ③ 꼴) | P3E-6 |
| 19 | 거부 요청 폭주 | WARN 10초에 한 줄, 기록·큐·조회 0 | P3E-3 |
| 20 | 큰 본문 | 64 KiB 초과는 읽기 전(길이 있음)·읽는 중(chunked) 413 | P3E-3 ⑤, V6 |
| 21 | 처리 큐 넘침·프로세스 죽음 | `received` 로 남음 → A-603 맨 위 → A-508 반영 | P3E-4·9 |
| 22 | 키 해석이 틀림(R-4) | 모든 웹훅 400 → 토스 재전송·실패 메일, A-603 이 빔. 돈은 움직이지 않고 A-508·입금 기한이 닫는다 | 8.5 미실행 |
| 23 | 승인 결과 불명 뒤 조회가 「없음」(지어낸 결제 키 + 일시 오류 등) | 웹훅이 오지 않고 `settle` 은 UNKNOWN, 결제대기 만료는 `pending` 이 있는 주문을 건너뛴다 — 그대로면 재고가 영원히 잡힌다. A-508 이 `pg_not_found` 로 띄우고 결제 행 생성 40분 뒤부터 반영이 `failed` 로 닫는다 → 다음 회차 결제대기 만료가 재고를 푼다(R-18) | P3E-7·8, V26 |

### 2.9 3-D 의 바뀌는 곳(`PaymentController`)

- `afterLookup`(`:414-423`)·`afterConfirm` 의 거절 뒤 조회(`:398-406`): `Done` 의 `paymentKey` 가 물은 키와 같고 `orderNo` 가 다르면 `Verdict(FAILED, null, "OTHER_ORDER")`(PE-12). 물은 키를 인자로 하나 더 받는다.
- `record` 의 `catch (DataAccessException e)`(`:470`)와 `confirm` 의 선점 `catch`(`:299`)에 `TransactionException` 을 더한다(PE-13). 선점 쪽은 지금처럼 일반 500 이다(PG 호출 전 — 커밋이 실제로 됐다면 남은 `pending` 은 키 없는 확인·웹훅·A-508 이 닫는다).

---

## 3. API

| 메서드·경로 | 권한 | 요청 | 응답 | 오류 |
|---|---|---|---|---|
| `POST /api/webhooks/payment/{pg}` | `@PublicApi`, CSRF 제외 | 본문 바이트(64 KiB), 헤더 `tosspayments-webhook-transmission-time`·`tosspayments-webhook-signature` | 200 빈 본문 | 400(빈 본문)·404·413·500 |
| `GET /api/admin/shop/payments` | `payment.view` | `from?, to?(날짜), status?, page?` | 200 `{from, to, page, has_next, items[]}` | 401·403·422·429 |
| `POST /api/admin/shop/payments/{paymentId}/resolve` | `payment.view` + `order.update` | — | 200 `{result("paid"\|"awaiting_deposit"\|"failed")}` | 401·403(CSRF 포함)·404·409·429·500·502·503 |
| `GET /api/admin/shop/webhooks` | `payment.view` | `page?` | 200 `{page, has_next, items[]}` | 401·403 |
| `GET`·`POST /api/admin/shop/payment`(기존) | 그대로 | `+webhook_key` | `+webhook_key_set` | 그대로 |

- OpenAPI 에 `example` 을 달지 않는다. 웹훅 경로의 설명에 「응답 본문이 없다, 400 사유를 알리지 않는다」를 적는다.

---

## 4. 데이터 — `V25__webhooks.sql`

```sql
-- Phase 3-E: 웹훅 수신 이력(원문 30 webhook_events). 서명이 맞고 우리 결제와 맞은 알림만 들어온다(PE-6·8)
CREATE TABLE webhook_events (
    id          uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    pg          text        NOT NULL CONSTRAINT webhook_events_pg_check CHECK (pg ~ '^[a-z][a-z0-9_]{0,31}$'),
    -- 중복 판정 키. 토스 결제·입금 알림에는 eventId 가 없어 어댑터가 본문에서 만든다(PE-7)
    event_id    text        NOT NULL CONSTRAINT webhook_events_event_id_check CHECK (length(event_id) BETWEEN 1 AND 300),
    event_type  text        NOT NULL CONSTRAINT webhook_events_event_type_check CHECK (length(event_type) BETWEEN 1 AND 64),
    order_id    uuid        NOT NULL CONSTRAINT webhook_events_order_fkey REFERENCES orders(id) ON DELETE RESTRICT,
    payment_id  uuid        NOT NULL CONSTRAINT webhook_events_payment_fkey REFERENCES payments(id) ON DELETE RESTRICT,
    -- received = 기록됨·처리 전. 처리 중 프로세스가 죽으면 남는다 — A-603 맨 위(자동 재처리 없음)
    status      text        NOT NULL DEFAULT 'received'
                            CONSTRAINT webhook_events_status_check CHECK (status IN ('received', 'done', 'failed')),
    -- 처리 결과 낱말. 예외 메시지를 싣지 않는다(결제 키가 섞일 수 있다)
    outcome     text        CONSTRAINT webhook_events_outcome_check CHECK (outcome ~ '^[a-z_]{1,32}$'),
    -- 가린 본문(PD-20). 크기는 요청 필터가 64 KiB 로 묶는다
    payload     jsonb       NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT webhook_events_outcome_status_check CHECK ((status = 'received') = (outcome IS NULL))
);
-- 재전송 멱등(FR-610). 복합인 이유: 두 PG 가 같은 ID 를 쓰면 단일 칼럼은 정상 이벤트를 버린다(원문 00013)
CREATE UNIQUE INDEX webhook_events_pg_event_key ON webhook_events (pg, event_id);
-- A-603 맨 위
CREATE INDEX webhook_events_received_idx ON webhook_events (created_at) WHERE status = 'received';
CREATE INDEX webhook_events_created_idx ON webhook_events (created_at);
-- A-508 이 결과 불명을 기간과 무관하게 맨 앞에 두고, 입금 기한이 고른다
CREATE INDEX payments_pending_idx ON payments (status, created_at) WHERE status = 'pending';

-- 수신 이력은 지우지도 고치지도 않는다. 상태는 received 에서 한 번만 바뀐다. 함수는 V23 의 것이다. TRUNCATE 는 막지 않는다(시험 정리)
CREATE TRIGGER webhook_events_no_delete BEFORE DELETE ON webhook_events FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER webhook_events_no_update_cols
    BEFORE UPDATE OF id, pg, event_id, event_type, order_id, payment_id, payload, created_at ON webhook_events
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER webhook_events_final
    BEFORE UPDATE OF status, outcome ON webhook_events
    FOR EACH ROW WHEN (OLD.status <> 'received') EXECUTE FUNCTION commerce_refuse_change();

-- 원문 D15 2.5: operator 전역. CQ15 (가) — 처음 쓰는 단계가 심는다(order.update 의 A-506 쪽 뜻은 3-F)
INSERT INTO permissions (key, description) VALUES
    ('payment.view', '결제 목록·웹훅 이력을 본다'),
    ('order.update', '주문 상태를 바꾼다(3-E 는 결제 목록의 PG 결과로 반영)');
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p WHERE r.key = 'operator' AND p.key IN ('payment.view', 'order.update');
```

- **DB 가 막는 것**: 같은 이벤트 두 행, 이력 지우기, 정해진 칸 고치기, 끝난 이력 다시 고치기, 지운 주문·결제를 가리키는 이력.
- **앱 불변식으로 남는 것**(시험 대상): 서명이 맞은 것만 기록, 본문 상태·금액 불신, 처리는 `pending` 결제에만 조회, 입금 기한의 로컬 만료는 PG 취소·실패 뒤에만.
- `Permission` 에 `PAYMENT_VIEW("payment.view", false, false, true)`·`ORDER_UPDATE("order.update", false, false, true)`(커머스 전용 표시 — 3-A1 꼴), `OperationLog.Action` 에 `PAYMENT_RESOLVE("payment.resolve", "payment")`.

---

## 5. 어댑터

```java
// PaymentGateway — 바뀌는 것만(3-D 5절에 더한다). 토스 이름은 TossGateway 밖으로 나가지 않는다
/** 서명·발송 시각·꼴을 본다(PE-4·5). headers 는 소문자 이름. 서명이 맞기 전에는 본문을 해석하지 않는다. */
WebhookCheck verifyWebhook(String webhookKey, Map<String, String> headers, byte[] body, Instant now);

sealed interface WebhookCheck {
    record Verified(WebhookEvent event) implements WebhookCheck {}
    record Ignored(String type) implements WebhookCheck {}        // 서명은 맞고 처리하지 않는 종류
    record Rejected(String reason) implements WebhookCheck {}     // reason: no_header·time·signature·shape 같은 고정 낱말
}
enum WebhookKind { PAYMENT, DEPOSIT }
/** toString 은 secret·raw 를 싣지 않고 결제 키는 앞 네 글자. raw 는 가리기 전 본문 글자다 — 저장하는 쪽이 가린다. */
record WebhookEvent(String eventKey, String type, WebhookKind kind, String orderNo, String paymentKey, String secret, String raw) { … }
```

- **토스 구현**: 서명(PE-5) → JSON 트리 → `eventType` 이 `PAYMENT_STATUS_CHANGED` 면 `data.paymentKey`·`data.orderId`·`data.status`(+`data.secret` 있으면)로 `PAYMENT`, `eventType` 이 없고 `transactionKey`·`orderId`·`secret`·`status` 가 있으면 `DEPOSIT`, 그 밖의 `eventType` 이면 `Ignored`. `orderId` 는 공식 꼴(영문·숫자·`-`·`_`·`=` 6~64자), `paymentKey`·`transactionKey` 는 200자 이하 `[!-~]`, `status` 는 공식 여덟 값 — 아니면 `Rejected("shape")`.
- 상태 접기에 `expired` 한 줄(PE-16).
- 로그: 서명·시각 거부는 어댑터가 쓰지 않는다(처리기의 10초 한 줄이 쓴다 — 두 줄이 되지 않게).
- **가짜 어댑터**(`fixture.payment`): `verifyWebhook` 의 결과를 시험이 정하고 받은 인자를 센다. 서명 계산 자체는 `TossGatewayTest`(앱 없이)가 맡는다. `cancel` 결과도 시험이 정한다.
- `TossGateway` 의 `cancel` 은 3-D 그대로다(선 시험 완료). 3-E 는 부르는 쪽만 더한다.

---

## 6. 화면

- **관리 「결제 목록」(A-508, `PaymentsPage.tsx`, `shop` chunk)**: `ADMIN_SCREENS` 한 행(`shop/payments`, `perm: "payment.view"`, `menu: true`, `shop: true`). 시작일·종료일 `<input type="date">` 와 「1주일」·「1개월」 단추(1개월 = 31일 안 — 3개월 단추 없음), 상태 고르기. 표: 생성 시각·주문번호·우리 상태(결제·주문)·금액·저장 원문 상태·PG 상태·PG 금액·차이 문구·「PG 결과로 반영」(`resolvable` 이고 `order.update` 가 있을 때만). `paid_not_recorded` 행은 맨 위 강조, `failed_but_done` 은 「토스페이먼츠 상점관리자에서 이 결제를 취소(환불)하세요」, `approved_not_done` 은 「PG 에서 취소됐거나 입금이 되돌려졌습니다. 발송 전에 확인하세요」, `not_checked` 는 「조회하지 않았습니다 — 기간을 줄이거나 다음 쪽에서 다시 보세요」. 반영은 확인 대화 뒤 POST, 결과는 `role="status"`. 결제 키 전체를 그리지 않는다(앞 네 글자).
- **관리 「웹훅 이력」(A-603, `WebhooksPage.tsx`)**: `received` 행 강조와 「처리되지 않았습니다 — 결제 목록에서 PG 결과로 반영하세요」, 원문 앞부분은 `<pre>` 에 `textContent` 로(잘렸으면 「앞 4,096자」 표지), 다음 쪽.
- **결제 설정**: 보안 키 칸(`type="password"`·`autocomplete="new-password"`·늘 빈 칸, 「저장됨 — 바꿀 때만 입력」), 2.6 의 문구.
- **성공 화면**: `awaiting_deposit` 문구(PE-24).
- 접근성·좁은 화면은 3-D 6.5 그대로(화면마다 `h1` 하나, 320px 가로 스크롤 없음 — 표는 가로 스크롤 상자 안). 싱크(`dangerouslySetInnerHTML`·`localStorage`·`sessionStorage`·`href={`·`createElement(`) 0 — html-sinks 예외 표는 바뀌지 않는다.
- 예산(추정): `shop` chunk +8 kB 이하, `storefront`·`index`·`AdminGate` +0.5 kB 이하. 넘으면 단언을 줄이지 않고 멈춰 보고한다.

---

## 7. 보안 점검 — 원문 86 에서 이 단계에 닿는 행

| D86 | 이 단계 |
|---|---|
| 5.8 웹훅 멱등·64 KiB·A-603 앞 4,096자·secret 상수 시간·본문 불신 | `(pg, event_id)` UNIQUE, 64 KiB 413, `left(…, 4096)`, `MessageDigest.isEqual`, 처리는 조회만(P3E-1·3·4·9) — **서명 검증을 더한다**(PE-2) |
| 5.15 서명 실패 400 | PE-6 — 400 의 뜻을 「재전송이 뜻이 있다」로 넓히고 진짜지만 무관한 알림은 200 |
| 5.19 입금 확인이 조회한 결제의 주문번호를 대조 | 3-D 판정(주문번호·금액) 그대로 + M-1(P3E-4·11) |
| 5.20 기한 지난 가상계좌 → 결제실패·재고, A-508 실패 반영도 같은 정리 | `release` 한 곳을 입금 기한·`settle` 이 함께 쓴다(P3E-6·8) |
| 2.6 소유권·4.8 본문 상한·5.10 시크릿 | 보안 키도 봉인·응답·로그·OpenAPI 에 없음(P3E-10·16) |

**위협**

| 위협 | 처분 |
|---|---|
| 위조 입금·결제 알림으로 상품 발송 | 서명 + 조회 API 이중 방어(PE-2). 서명이 맞아도 본문 상태·금액을 쓰지 않는다 |
| 재생 공격 | 발송 시각 5분 + 이벤트 키 UNIQUE(PE-5·7) |
| CSRF 제외가 넓어짐 | 경로 하나의 정확한 패턴, 다른 공개 POST 는 여전히 403(P3E-3 ④, V5) |
| 인증 없는 경로로 로그·표 채우기 | 서명 앞에는 질의 하나·기록 0, 거부 로그 10초 한 줄(PE-25) |
| 웹훅 하나로 바깥 조회 폭주 | 서명이 맞고 우리 `pending` 결제와 맞을 때만 조회 한 번(PE-10) |
| A-508 이 PG 호출을 폭주시켜 손님의 「다시 확인」까지 막음 | 쪽 20·예산 20초·관리자마다 분당 10쪽·`BadKey` 에서 멈춤(PE-17) |
| 관리자가 대사로 상태를 임의로 바꿈 | 반영은 결제 id 만 받고 결과는 PG 조회가 정한다, 전이 표·주문 행 잠금·같은 트랜잭션 작업 로그(PE-19) |
| 가상계좌로 재고 묶기(I-8) | 코어 상한 + 우리 취소(PE-14·15, CQ24) |
| 보안 키 유출 | 돈은 움직이지 않는다(조회가 진실). 운영이 재발급 — 화면이 「재발급하면 여기에도 새 키를 넣으세요」를 보인다 |
| 웹훅 원문의 카드·`secret` | 저장 전 가림(PD-20), A-603 은 앞부분만 |

---

## 8. 시험 계획

### 8.1 완료 기준

개요 3-E 완료 기준은 ①=P3E-3 ①, ②=P3E-3 ②, ③=P3E-4, ④=P3E-3 ④, ⑤=P3E-3 ⑤, ⑥=P3E-7, ⑦=P3E-6 이다. 두 층(CQ10 (가)): 앱 시험은 가짜 어댑터(`verifyWebhook`·`lookup`·`cancel` 의 결과를 정하고 호출 횟수를 센다), `TossGatewayTest` 는 앱 없이 서명·접기를 본다. 경쟁 시험은 원시 연결이 잠금을 쥐고 `awaitLockWaiters(n)` 로 기다림을 확인한다. 시간이 지난 행은 `created_at` 을 과거로 넣은 SQL 행이다.

**데이터·어댑터**

- **P3E-1** (`MigrationTest` 「V25_…」) 판 목록 끝 `25`(`SystemApiTest` 도). 23514: `pg` 꼴, `event_id` 0자·301자, `event_type` 0자·65자, `status` 넷째 값, `outcome` 대문자·33자, `received` 인데 `outcome` 있음·`done` 인데 없음. 23505: 같은 `(pg, event_id)` 둘(다른 `pg` 면 지난다). 23503: 없는 주문·결제. 트리거 P0001: DELETE, 정해진 칸 여덟을 하나씩 같은 값으로, `done → received`·`failed → done`·끝난 행의 `outcome`. 지나는 것: `received → done`(+`outcome`), `received → failed`, 끝난 행의 `updated_at`. 색인 넷(UNIQUE·`received`·수신 시각·`payments_pending_idx`). 권한 둘이 operator 에 있다.
- **P3E-2** (`TossGatewayTest`, 앱 없이) 시험이 `Mac` 으로 만든 서명으로: 서명 하나 통과, 둘 가운데 둘째만 맞음 통과, `v2:` 만·base64 아님·빈 헤더 `Rejected`, 본문 한 바이트·시각 글자 한 자를 바꾸면 `Rejected`. 시각: `now` 와 4분 59초 차 통과·5분 1초 차 `Rejected`(앞·뒤 모두), 오프셋 없는 글자·헤더 없음 `Rejected`. 키 해석 둘(hex 푼 32바이트·글자 그대로) 각각으로 만든 서명이 모두 통과하고 다른 키는 `Rejected`(R-4). 서명이 틀린 본문이 JSON 이 아니어도 사유는 `signature`(해석 전에 끊는다). 꼴: `PAYMENT_STATUS_CHANGED` → `Verified(PAYMENT)`·이벤트 키 `…:<key>:<status>`, 입금 알림 → `Verified(DEPOSIT)`·`…:<orderId>:<transactionKey>:<status>`, `CANCEL_STATUS_CHANGED`·`BILLING_DELETED` → `Ignored`, `orderId` 5자·65자·`/` 포함·`status` 모르는 값 → `Rejected`. 접기: `WAITING_FOR_DEPOSIT` + `virtualAccount.expired` 참 → FAILED, 거짓·없음 → WAITING. `toString` 에 `secret`·결제 키 전체가 없다. 상수 시간 비교는 `MessageDigest.isEqual` 이다(소스 grep).

**웹훅 수신·처리(`WebhookApiTest` — 가짜 어댑터)**

- **P3E-3** ① 같은 본문을 두 번 → 둘 다 200, 행 하나, 가짜 `lookup` 한 번. 같은 이벤트를 원시 연결이 INSERT 를 쥔 채 하나 더 보냄 → `awaitLockWaiters(1)` → 커밋 → 둘째 200 중복, 행 하나. ② `Rejected`(서명·시각) → 400·빈 본문·행 0·조회 0. 보안 키 없음 → 400. 서명이 맞고 주문번호가 없음 → 400·행 0. 입금 알림의 `secret` 이 다름·아직 없음 → 400·행 0. 서명이 맞고 우리 주문의 모르는 결제 키 → 200·행 0. `Ignored` → 200·행 0. ④ 토큰 없이 200. 같은 순간 토큰 없는 `POST /api/shop/payments/confirm`·`POST /api/shop/cart/items` 는 403, `POST /api/webhooks/payment/toss/x` 는 403(CSRF 가 먼저). `SecurityConfig` 의 CSRF 제외는 정확히 하나(소스 grep). ⑤ 서명이 맞은 64 KiB 정확히 → 200, 64 KiB + 1 → 413(길이 있음·chunked 둘), `/api/webhooks/payment/toss/` 변형도 64 KiB 에서 413. 404: `{pg}` = `paypal`, 결제 사용 안 함·키 없음. 모든 응답에 `Set-Cookie` 없음, `SPRING_SESSION` 행 수 그대로. 거부 30번을 1초 안에 → WARN 한 줄(+ 다음 줄의 삼킨 수), 출력에 본문·헤더 값·결제 키 전체가 없다. ⑥(진짜 서명 판정 끝까지 — PE-5 ③) 가짜 어댑터 대신 **토스 판정을 그대로 쓰는 시험 공장**(`commerce.payment` 시험 패키지 — `TossGateway` 는 패키지 안에서만 만든다)으로 띄운 경우: 한글·`é`·줄바꿈·탭·키 사이 빈칸 둘이 섞인 본문을 시험이 `Mac` 으로 서명해 보내면 200·행 하나이고 저장 원문의 한글이 그대로다. 같은 본문의 빈칸 하나를 지우고 원래 서명을 보내면 400.
- **P3E-4** (③) `pending` 결제의 상태 알림 → 가짜 `lookup` 한 번. 조회 `DONE`(같은 번호·금액) → `paid`·`approved`·행 `done`/`paid`. 조회 `WAITING` → `awaiting_deposit`. 조회 `IN_PROGRESS`·`Unknown` → 그대로·행 `failed`/`unknown`. **본문 `status: DONE` 인 입금 알림인데 조회가 `WAITING` 이면 `paid` 가 아니다.** 조회 `DONE` 인데 금액이 다르면 그대로·`mismatch`·ERROR. 결제가 이미 `approved` → 조회 0·`unchanged`. 같은 결제에 상태 알림과 입금 알림 → 행 둘, 조회 한 번. 처리 예외(시험 트리거) → 응답은 이미 200, 행 `failed`/`error`. 큐 용량 1 로 띄우고 처리를 붙잡은 채 둘을 더 → 셋째는 `received` 로 남고 WARN.
- **P3E-5** (경쟁) 원시 연결이 주문 행을 쥔 채 승인 트랜잭션 2 를 흉내내 `paid` 로 바꿔 둠 → 웹훅 처리 `awaitLockWaiters(1)` → 커밋 → 처리는 `unchanged`, 결제 `approved` 한 번, 주문 전이 한 번. `awaiting_deposit` 주문에 조회 `ABORTED` 를 주는 웹훅과 A-508 반영을 함께 → 재고는 한 번만 복원. `pending` 결제를 `failed` 로 내린 뒤 결제대기 만료 `sweep()` → 재고 복원 한 번.

**입금 기한(`DepositExpiryTest`)**

- **P3E-6** (⑦) 상한(시험 인자) 지난 `awaiting_deposit` 셋: 조회 `WAITING` → 가짜 `cancel` 한 번(멱등키 `deposit-expire-<결제 id>`·금액 `null`) → `CANCELED` → 주문 `payment_failed`·결제 `failed`·재고 정확히 복원. 조회 `DONE` → `paid`·재고 그대로·`cancel` 0. `cancel` `Unknown` → 조회 `WAITING` → 아무것도 안 바뀜·`updated_at` 밀림, 다음 `sweep()` 의 `cancel` 멱등키가 같다. `cancel` `Declined` → 조회 `DONE` → `paid`(입금이 사이에 들어온 경우). 처음 조회 `CANCELED` → 그 회차는 `cancel` 을 부르고 그 응답으로 판정. 조회 `WAITING`+`expired` → `cancel` 0·로컬 만료. 상한 전 행·`payment_pending` 주문·결제 사용 안 함 → 호출 0·그대로. 21건 가운데 앞 20건이 늘 `Unknown` → 다음 회차에 21번째가 처리된다. 경쟁: 원시 연결이 주문 행을 쥔 채 `paid` 로 바꿈 → `release` 기다린 뒤 0행·재고 그대로. 상품 지우기 흉내(상품 `FOR UPDATE` + 조합 하나) → `release` 가 상품에서 기다리고 40P01 없음. 한 행의 예외(시험 트리거) → 나머지 처리·WARN 한 줄.

**A-508·A-603(`ReconcileApiTest`)**

- **P3E-7** (⑥) 기본 기간은 오늘까지 7일(`ZoneId` 고정), 31일 통과·32일 422, `from > to` 422, `to` 만 → `from = to − 7일`. 기간 밖의 `pending` 이 맨 앞. 45행 → 쪽 셋(20·20·5), 「다음 쪽」 표지 — 자름 없음. **기록 실패 꼴**(`pending` + 저장 원문 `DONE`, 조회 `DONE`) → `paid_not_recorded`·`resolvable`. `failed` + 조회 `DONE`(같은 번호) → `failed_but_done`. `approved` + 조회 `WAITING`·`CANCELED` → `approved_not_done`. `pending` + 조회 `NotFound` → `pg_not_found`, `resolvable` 은 결제 행 39분이면 거짓·41분이면 참. 조회 `BadKey` → 그 행 `bad_key`, 뒤 행은 조회 0·`not_checked`. 가짜 조회 지연으로 예산(시험 인자) 초과 → 뒤 행 `not_checked`. 결제 사용 안 함 → 조회 0·모두 `not_checked`. 한도(인자 2) → 셋째 GET 429·조회 0, 다른 관리자는 따로. 응답에 결제 키 전체·`secret`·원문이 없다. `payment.view` 없음 403.
- **P3E-8** 반영: `pending` + 조회 `DONE` → 200 `paid`, 작업 로그 한 행(같은 트랜잭션 — 시험 트리거로 기록을 실패시키면 반영도 되돌려진다). `awaiting_deposit` + 조회 `ABORTED` → `failed`·주문 `payment_failed`·재고 복원. `payment_pending` 주문의 `pending` + 조회 `NotFound`: 결제 행 41분 → 200 `failed`(원문 `{"code":"NOT_FOUND"}`) → 결제대기 만료 `sweep()` 이 재고를 푼다, 39분 → 409·쓴 것 없음. 같은 `NotFound` 를 웹훅 처리가 받으면 `unknown`(반영에서만 닫는다). `order.update` 없는 관리자 → 403·쓴 것·조회 0. 끝난 결제·교환차액 409. 조회 `IN_PROGRESS`·`CANCELED` 409, `Unknown` 502, 같은 키·다른 주문번호는 200 `failed`(M-1). 결제 사용 안 함 503·조회 0. CSRF 없음 403. 두 관리자 동시(원시 연결이 주문 행을 쥔 채 둘) → 하나만 전이·작업 로그 한 행.
- **P3E-9** A-603: `received` 가 먼저, 쪽 100·「다음 쪽」, 원문 5,000자 행은 앞 4,096자·`payload_cut` 참, 저장된 원문의 `secret` 은 `[가림]`, `payment.view` 없음 403.

**설정·3-D 고침·게이팅**

- **P3E-10** A-209: 보안 키 저장(최고 관리자 + 재인증) → 봉인 `v1:`·`Seal.open` 같음·GET `webhook_key_set` 참·값 없음. 63자·65자·hex 아닌 글자 422. 빈 칸은 그대로. **보안 키가 없어도 결제 준비·승인이 200**(판정 밖 — V21). 운영자 403·`settings.denied`. `ReauthTargetsTest` 그대로(같은 경로).
- **P3E-11** M-1: 조회가 같은 키·다른 주문번호 → 결제 `failed`·원문 `{"code":"OTHER_ORDER"}`·P-408 422 → 새 키로 다시 승인 200. 조회가 다른 키를 답하면 그대로 `unknown`. M-2: 승인 트랜잭션 2 가 `TransactionException` 을 받게 한다(9절 5 가 정한 꼴 — 지연 제약 트리거의 커밋 실패가 `DataAccessException` 으로 오면 연결 얻기 실패) → 500 「결제는 완료되었으나…」·결제 `pending`·ERROR 한 줄(주문 id). 연결을 못 얻는 꼴이면 트랜잭션 3 도 실패할 수 있어 원문이 남는지는 단언하지 않고 ERROR 줄의 SQLState 칸으로 센다. 변이 V18 이 Red 인지 이 시험으로 본다.
- **P3E-12** cms 에서 새 경로 넷이 지어낸 경로와 같은 404 몸. `GuardCheck` 통과, `GatingTest` P3A1_3 그대로. OpenAPI 새 경로 넷·A-209 칸, `schema.d.ts` 일치.

**화면·E2E·빌드·누설**

- **P3E-13** (vitest) `PaymentsPage.test`: 기간 단추가 날짜를 채움·1개월은 31일 안, `diff` 문구 넷, 반영 단추는 `resolvable` 이고 `order.update` 일 때만·확인 대화 뒤 POST, 결제 키 전체를 그리지 않음. `WebhooksPage.test`: `received` 안내, 원문은 글자(태그가 그려지지 않음), 잘림 표지. `PaymentPage.test`: 보안 키 칸은 늘 빔·문구. `PaymentResult.test`: `awaiting_deposit` 문구. `AdminLayout.test`: 메뉴 둘(`payment.view`).
- **P3E-14** (E2E `shop-reconcile.spec.ts`) 결제 행이 없는 상태에서만 연다(바깥 호출 0): 관리자가 결제 목록·웹훅 이력을 열면 빈 목록 문구, 320px 가로 스크롤 없음, 결제 설정에 보안 키 칸. cms 돌기에 두 관리 경로가 없다.
- **P3E-15** (빌드) 묶음 표(6절 예산), html-sinks 예외 표 그대로.
- **P3E-16** (누설·격리) 고유한 가짜 보안 키를 저장·웹훅 수신(서명 맞음·틀림)·처리를 거치는 동안 서버 출력·응답·`operation_logs`·`openapi.json`·`webhook_events` 에 0회. 본 소스의 `PaymentGateway` 구현은 여전히 `TossGateway` 하나(P3D-24 그대로).

### 8.2 변이 — 위조·멱등·전이·재고·권한에만

고친 뒤 해당 시험이 Red 인지 실제로 돌리고, 원복 뒤 `cmp` 로 같음을 본다(3-A2 관례).

| # | 변이 | Red 가 나야 할 시험 |
|---|---|---|
| V1 | `TossGateway` 의 서명 비교가 늘 참 | P3E-2(틀린 서명·바꾼 본문이 통과) |
| V2 | 발송 시각 5분 검사를 뺀다 | P3E-2 |
| V3 | V25 UNIQUE 를 빼고 INSERT 를 `ON CONFLICT` 없이 | P3E-3 ①(행 둘·조회 둘), P3E-1 |
| V4 | 처리가 조회를 건너뛰고 본문 `status` 로 전이 | P3E-4 ③ |
| V5 | CSRF 제외를 `/api/**` 로 넓힘 | P3E-3 ④ |
| V6 | 64 KiB 갈래를 뺀다 | P3E-3 ⑤ |
| V7 | 입금 알림 `secret` 대조를 뺀다 | P3E-3 ② |
| V8 | 입금 기한: `cancel` 이 불명·거절이면 로컬 만료 | P3E-6 |
| V9 | 입금 기한: 조회 `DONE` 이어도 취소·만료로 | P3E-6(⑦) |
| V10 | `release` 의 주문 행 잠금·상태 술어를 뺀다 | P3E-6 경쟁(재고 두 번) |
| V11 | `settle` 의 주문 행 잠금과 결제 비교-교환 술어를 뺀다 | P3E-5 |
| V12 | 반영의 `order.update` 검사를 뺀다 | P3E-8 |
| V13 | A-508 의 `pending OR` 를 기간 안으로 | P3E-7 |
| V14 | A-508 관리자 한도를 뺀다 | P3E-7 |
| V15 | A-508 예산 검사를 뺀다 | P3E-7(`not_checked` 없음) |
| V16 | V25 `webhook_events_final` 을 뺀다 | P3E-1 |
| V17 | M-1 을 되돌린다 | P3E-11 |
| V18 | M-2 를 되돌린다 | P3E-11 |
| V19 | 입금 기한의 확인 시각 밀기를 뺀다 | P3E-6(21번째가 처리되지 않음) |
| V20 | `expired` 접기를 뺀다 | P3E-2·6 |
| V21 | 보안 키를 `PaymentSettings.state()` 의 `configured` 조건에 넣는다 | P3E-10(결제 503) |
| V22 | 처리가 `pending` 이 아닌 결제도 조회 | P3E-4(조회 0 단언) |
| V23 | 「서명이 맞고 주문번호 없음」을 200 으로 | P3E-3 ② |
| V24 | `settle` 이 CANCELLED 를 FAILED 로 | P3E-8(조회 `CANCELED` 409 자리에 `failed`) |
| V25 | 처리기가 본문을 `String` 으로 받아 UTF-8 로 다시 바이트로 만든다(정규화 한 번 — 예: JSON 트리로 읽어 다시 씀) | P3E-3 ⑥(서명 맞은 본문이 400) |
| V26 | 반영의 「없음 + 40분」 조건을 뺀다(없음이면 바로 `failed`) | P3E-8(39분 행이 `failed`) |

### 8.3 바뀌는 기존 시험(스펙 변경 — 단언 완화가 아니다)

| 시험 | 바꿈 | 근거 |
|---|---|---|
| `MigrationTest`·`admin/SystemApiTest` | 판 목록 끝 `25`, 새 시험 「V25_…」 | V25 |
| `PaymentApiTest` 「P3D_12_Unknown_뒤_조회가_IN_PROGRESS_NotFound_Unknown_다른_주문번호면_502_pending_준비_409」 | 「다른 주문번호」 갈래만 떼어 422·`failed` 로(같은 결제 키 조건). 나머지 셋은 그대로 | PE-12(3-D 검토 M-1) |
| `TossGatewayTest` 「P3D_2_verifyWebhook_은_UnsupportedOperationException」 | 지우고 P3E-2 로 바꾼다 | PE-4(3-D M-6 이 예고) |
| `PaymentSettingsApiTest`·`PaymentPage.test` | 보안 키 칸 단언을 더한다. 기존 단언 그대로 | PE-3 |
| `GatingTest`·`OpenApiFileTest` | 새 경로 넷 | 3절 |
| `auth/AuthFixture` 기본 인자·`RateLimiterTest` | `--ondolithj.rate-limit.payment-reconcile=100000`, `RateLimitProperties` 칸 하나 | PE-17 |
| `fixture.payment` 가짜 어댑터 | `verifyWebhook` 이 시험이 정한 `WebhookCheck` 를 돌려준다(3-D 는 빈 값) | PE-4 |
| `AdminLayout.test` | 메뉴 둘 | 6절 |

### 8.4 불안정 위험

- 처리는 큐 스레드라 시험은 행의 `status` 가 바뀔 때까지 짧게 기다린다(상한 있는 폴링 — `sleep` 한 번에 기대지 않는다). 처리를 붙잡는 래치는 `finally` 에서 놓는다.
- 발송 시각 경계는 `now` 를 인자로 주입한다(벽시계에 기대지 않는다). HTTP 시험의 서명은 그 순간 시각으로 만든다.
- `DepositExpiry`·`PaymentExpiry` 는 1분 뒤 스스로도 돈다 — 시험은 `sweep()` 을 바로 부르고 DB 상태를 단언한다(3-D 8.4 와 같다).
- 3-D M-3(「9분 59초」 경계 여유 1초)은 3-E 가 건드리지 않는다 — 불안정 후보 그대로.

### 8.5 미실행으로 남길 것(CQ2 (가)·(다))

실제 토스 웹훅 수신, **서명 실물 검증과 보안 키 바이트 해석**(R-4), 재전송 본문이 바이트까지 같은지, `virtualAccount.expired` 가 기한 순간 참이 되는지(PE-16), 실제 가상계좌 발급·입금·입금 전 취소, 입금 오류(`DONE → WAITING`) 알림, 조회 연속 요청 제한(`FORBIDDEN_CONSECUTIVE_REQUEST`)의 문턱, 메모리 측정. 결과 줄은 「미실행(CQ2 (다) — 사용자 몫)」이다. 문서용 테스트 키로는 가상계좌·웹훅이 안 되고 외부에서 닿는 주소가 필요하다(원문 GAP-03, 확인).

**운영에 내기 전 필수 조건(사용자 확인 전·최종 보고 항목)**: ① 3-D R-9 그대로. ② 상점관리자 개발자센터에 웹훅 주소를 등록하고(이벤트는 `PAYMENT_STATUS_CHANGED` 와 `DEPOSIT_CALLBACK` 둘 다 — 카드 결제의 결과 불명은 `secret` 이 없어 앞의 것으로만 닫힌다) A-209 에 보안 키를 넣은 뒤, 첫 실결제 하나가 A-603 에 `done` 행을 남기는지 본다 — 남지 않고 토스가 실패 메일을 보내면 서명 키 해석(R-4)이나 시계 차이(5분)를 의심한다. 그동안에도 결제·A-508·입금 기한은 돈다.

**측정 영향(추정 — Phase 3 끝 측정에서 잰다)**: 상주 스레드 둘(웹훅 처리·입금 기한)과 상한 100 의 큐, 수신 한 건당 64 KiB 이하 바이트 배열 하나. 3-D 와 같은 방법으로 다시 잰다.

---

## 9. 구현 첫 Task 에서 실측

임시 시험으로 재고 결과를 실행 기록에 적은 뒤 지운다. 마지막 Task 가 각 항목 아래 「결과(3-E)」 줄로 옮긴다. 추정과 다르면 그 결정의 처분을 다시 정하고, 사용자 확인 전 항목이면 보고한다. 판·API 는 context7 로 확인한다.

1. **CSRF 제외 한 줄**: Spring Security 7 의 `csrf.spa()` 뒤 `ignoringRequestMatchers(PathPatternRequestMatcher…(POST, "/api/webhooks/payment/{pg}"))` 의 정확한 API. 제외된 경로의 응답에 `XSRF-TOKEN` 쿠키가 생기지 않는가.
2. **`@RequestBody byte[]`**: `Content-Type: application/json` 에서도 바이트 변환기가 받는가(Jackson 이 가로채지 않는가), 64 KiB 세는 스트림을 지나는가.
3. **HMAC**: JDK 25 `Mac.getInstance("HmacSHA256")`·`HexFormat.of().parseHex`, 64 KiB 본문 서명 비용(한 번 재고 숫자를 적는다 — 추정하지 않는다).
4. **FK 잠금 호환**: 원시 연결이 주문 행 `FOR NO KEY UPDATE` 를 쥔 동안 `webhook_events` INSERT(주문·결제 FK)가 기다리지 않는가.
5. **M-2 의 예외 형**: 먼저 Boot 가 엮은 트랜잭션 관리자의 종류를 본다(`spring-boot-starter-data-jpa` 가 있어 `JpaTransactionManager` 추정 — `pom.xml`, 확인). 지연 제약 트리거로 커밋을 실패시켰을 때 그 관리자가 `DataAccessException` 으로 바꿔 던지면 3-D 의 `catch` 가 이미 잡으므로 그 시험은 V18 을 잡지 못한다. 그때 P3E-11 의 M-2 시험은 3-D 검토가 이름 댄 **연결 얻기 실패**(`CannotCreateTransactionException` — `TransactionException` 의 하위)를 흉내낸다: 이 시험 클래스만 풀 크기·연결 시한을 작게 띄우고, 가짜 `confirm` 을 붙잡은 동안 원시 연결로 풀을 모두 쥔 뒤 놓아 준다.
6. **시각 글자**: 공식 예시 `2024-09-05T12:19:21+09:00` 이 `OffsetDateTime.parse` 로 읽히는가, 소수 초가 붙어도 읽히는가.
7. **`left(payload::text, 4096)`**: PG 18 에서 글자 단위인가(한글 원문).
8. **`make_interval(hours => ?)`** 에 정수 매개변수가 그대로 들어가는가.

---

## 10. Task 나누기 — 여덟

PR 은 하나다(`feat/phase3e-webhook-recon`, V25). Task 마다 TDD 로 돌고 그 Task 의 변이를 그 Task 에서 돌린다. 경로를 더하는 Task 는 그 커밋 안에서 `OpenApiFileTest`·`openapi.json`·`schema.d.ts` 를 맞춘다.

| Task | 내용 | 먼저 실패시킬 시험 | 변이 |
|---|---|---|---|
| 1 | 9절 1~8, V25, 권한·작업 로그 이름 | P3E-1 | V3(색인 쪽)·V16 |
| 2 | 어댑터 `verifyWebhook`·`expired` 접기, 가짜 어댑터 | P3E-2 | V1·V2·V20 |
| 3 | A-209 보안 키, 코어 셋(CSRF·64 KiB·한도 칸) | P3E-10, P3E-3 ④⑤ | V5·V6·V21 |
| 4 | `PaymentLedger`(`settle`·`release`·`record`), 3-D 고침 M-1·M-2 | P3E-5·11 | V11·V17·V18·V24 |
| 5 | `WebhookController` 수신·처리 큐 | P3E-3·4·16 | V3·V4·V7·V22·V23·V25 |
| 6 | `DepositExpiry` | P3E-6 | V8·V9·V10·V19 |
| 7 | `ReconcileController`(A-508·A-603) | P3E-7·8·9·12 | V12·V13·V14·V15·V26 |
| 8 | 화면·E2E·빌드·`mise run test` 전체·문서(`docs/decisions.md` 「Phase 3-E 구현 결과」·CQ4 재결정 기록, 부록 A FR-610) | P3E-13~15 | — |

---

## 11. 이후 단계가 기대는 것

| 뼈대 | 3-E 가 만든 것 | 다음 단계 |
|---|---|---|
| `PaymentLedger` | 조회 결과를 장부에 적는 한 곳, `release`(입금대기 → 결제실패 + 재고) | 3-G 취소·환불의 재고 복원이 같은 상품·조합 차례를 쓴다. 3-H 교환차액 결제는 `kind` 갈래를 더한다 |
| `cancel` | 입금 전 가상계좌 전액 취소, 멱등키 `deposit-expire-<id>` | 3-G 의 환불(부분·환불 계좌)·A-507 재시도(같은 멱등키 14일) |
| A-508 | 차이 분류·반영·관리자 한도 | 3-G 가 `refunded_amount` 와 PG 잔액을 대조하는 갈래와 「`failed_but_done`」의 앱 안 환불 단추를 더한다 |
| 권한 | `payment.view`·`order.update` 시드 | 3-F 가 `order.view` 를 심고 `order.update` 를 A-506 전이에 쓴다 |
| A-603 | 쪽·`received` 먼저 | 3-F 의 FR-712 기간 조회(A-504·A-601·A-603) |
| 웹훅 | 결제·입금 알림, `Ignored` 갈래 | 3-G 가 `CANCEL_STATUS_CHANGED`(해외 간편결제 전용 — 공식) 가 필요하면 그때 종류를 더한다 |

---

## 12. 원문·개요와 달라지는 곳

| 원문·개요 | 이 스펙 | 근거 |
|---|---|---|
| 토스 웹훅에 서명이 없다(원문 50·15 SC-8, 개요 CQ4) | 서명 필수 + 조회 | PE-2, R-1, 부록 A |
| 이벤트 ID `eventType:orderId:paymentKey` | 상태까지 넣는다 | PE-7 |
| 처리하지 않는 종류·맞지 않는 결제 400 | 서명이 맞으면 200(주문 없음·`secret` 불일치만 400) | PE-6 |
| 금액 불일치 200 + 대사(본문 금액 대조) | 본문 금액을 읽지 않는다 — 조회 금액만 | PE-8 |
| 처리 시한 1분 | 조회 30초가 묶는다 | PE-9 |
| 입금 기한 = PG `dueDate` + 10분, PG 를 취소하지 않음 | 결제 행 + 코어 상한, 우리가 취소 | PE-14·15, CQ24 |
| A-508 500건 자름·차이 유형 필터 | 쪽 20, 필터 없음(상태 필터만) | PE-17·18 |
| A-508 조회 하나 5초 | 시한은 그대로 30초, 예산만 | PE-17 |
| A-508 거부 403·조회 실패 502 도 작업 로그 | 반영 성공만 같은 트랜잭션 기록 | PE-19 |
| A-603 기간 버튼(W3-45) | 3-F | R-12 |
| `webhook_events.error` 500자 | `outcome` 낱말 | PE-23 |
| `order.update` 는 3-F 시드(개요) | 3-E 가 처음 써서 심는다 | R-10 |
| `cancel` 첫 호출은 3-G(3-D 0.3) | 입금 전 가상계좌 취소만 3-E | R-7 |

---

## 13. 결정 CQ·승인 전 해석(Ruling 후보)·Review Focus

### 13.1 사용자 몫

| # | 질문 | 선택지 | 추천 |
|---|---|---|---|
| **CQ24** | **가상계좌 입금 기한의 코어 상한**(결제 행 생성부터) | (가) **168시간** — 토스 가상계좌 발급의 `validHours` 기본값과 같다(reference, 확인 — 근거가 있는 유일한 수치). 비용: 가상계좌를 직접 만든 사람이 주문 하나의 재고를 최대 7일 묶는다(주문 한도 3-C C-15 안에서). (나) 24시간·72시간 같은 더 짧은 값 — 임의값(근거 없음). 묶는 시간이 짧아지고, 우리 화면은 가상계좌를 열지 않으므로(3-D R-2) 정상 손님이 다칠 일이 거의 없다(추정). (다) 2160시간(토스 최대) — 상한의 뜻이 사라진다 | **(가)** — 사용자 확인 전. 정책 값이라 상수 하나(`ponytail:` 와 바꾸는 곳)로 둔다 |

### 13.2 승인 전 해석

| # | 해석 | 이유 | 바꾸면 |
|---|---|---|---|
| **R-1** | **CQ4 재결정 — 웹훅은 서명을 검증하고(보안 키), 상태는 조회 API 로 확인한다(이중 방어). 보안 키가 없으면 웹훅을 받지 않는다.** 요청서 3.6·FR-610 「서명·출처 검증」을 글자대로 지키게 된다. 요청서 4.2 「CSRF 는 모든 상태 변경 요청에」의 예외(경로 하나)는 CQ4 (가) 그대로다 | 공식 문서가 서명을 적는다(부록 A). 서명은 출처만, 조회는 상태를 보장한다 | 서명 없이 `secret` 만(CQ4 (가) 원안) — 보안 키 칸이 없어지고 위조 행을 기록 전 대조로만 막는다 |
| R-2 | 400 은 「확인할 수 없거나 설정이 어긋남」, 진짜지만 무관한 알림은 200(PE-6) | 재전송 일곱 번·실패 메일을 뜻 있는 곳에만 | 원문처럼 모두 400 |
| R-3 | 이벤트 키는 본문에서 만든다(상태 포함, PE-7) | `eventId` 가 없고 `transmission-id` 는 금지(공식) | 본문 해시 |
| **R-4** | **보안 키의 HMAC 키 바이트는 hex 를 푼 32바이트와 글자 그대로 둘 다 받는다**(PE-5 ⑥) | 공식 문서에 없다(미확인 — 지급대행 JWE 만 hex 를 푼다고 적는다). 둘 다 보안 키에서만 나오는 키라 위조 난도가 같다. 하나만 고르면 틀렸을 때 운영 첫날 모든 웹훅이 400 이다(fail-closed 이지만 이 저장소에서 미리 알 길이 없다) | 하나만(실물로 확인한 뒤 — CQ2 (다)) |
| R-5 | 보안 키는 결제 판정 밖이고 웹훅 경로만 막는다(PE-3) | 카드 전용 상점이 웹훅 없이도 결제한다 | 판정에 넣기 |
| **R-6** | **M-1 — 조회가 같은 결제 키·다른 주문번호를 답하면 `failed`**(3-D 판정 변경, P-408 은 422) | 3-D 검토 M-1, 키는 주문 하나에 묶인다(추정). 남는 위험은 A-508 이 띄운다 | 그대로 `pending`(3-D) 또는 A-508 에서 사람이 반영 |
| **R-7** | **`cancel` 의 첫 호출이 3-E(입금 전 가상계좌 전액 취소)다** — 3-D 0.3 「`cancel` 의 첫 호출은 3-G」를 당긴다 | 취소 없이 로컬 만료하면 늦은 입금이 「`failed` 인데 PG 는 `DONE`」이 된다 | 3-G 까지 미뤄 입금 기한을 로컬만(늦은 입금은 A-508 에서 사람이) |
| R-8 | `WAITING_FOR_DEPOSIT` + `virtualAccount.expired` 참 → 실패로 접는다(PE-16) | 기한이 지나도 상태가 그대로다(공식). `expired` 의 정확한 시점은 미확인 | 접지 않기 — 우리 취소가 거절되는 계좌가 남는다(추정) |
| R-9 | `settle` 은 승인·입금 대기·실패만 적고 취소됨은 사람에게(PE-11). 입금 기한만 우리 취소 뒤의 취소됨을 닫는 근거로 쓴다(2.4 — 남는 위험 한 줄) | 부분 취소를 가르지 못한다(PD-7) | 취소됨도 실패로, 또는 `PgState` 에 부분 취소를 나눈다(3-G 와 함께) |
| **R-10** | **`order.update` 를 3-E 가 심는다**(A-508 반영에만 쓴다 — A-506 의 뜻은 3-F). 반영은 `payment.view` 애너테이션 + 처리기 안 `order.update` 검사 | 원문 D13·19 A-508(두 권한), CQ15 (가) 「처음 쓰는 단계」. 개요는 3-F 시드로 적었다 | 반영을 `payment.view` + 최고 관리자로(새 시드 없음) |
| R-11 | 반영은 재인증하지 않는다(PE-19) | 결과를 PG 가 정한다. 원문 18 #10 이 열어 둔 질문 | 재인증(돈이 움직이는 화면이라는 쪽) |
| R-12 | A-603 의 기간 조회는 3-F(FR-712 묶음) | 개요 3-F 가 FR-712 를 맡는다. A-603 은 쪽만 | 3-E 에서 |
| R-13 | 웹훅 행 수 상한을 두지 않는다 — 서명이 행을 막는다. 보안 키 유출은 재발급으로 닫는다 | 서명 없이 행을 만들 길이 없다. 결제마다 상태 알림 키는 상태 수로 묶인다 | 결제당 행 상한(유출 대비) |
| R-14 | 가상계좌 안내 화면은 문구 한 줄(PE-24) | 우리 화면은 가상계좌를 열지 않는다(3-D R-2·R-20) | `virtualAccount` 안내 화면 |
| R-15 | cms 에서 64 KiB~1 MiB 본문의 웹훅 경로가 413(그 밖 404)인 흔적을 받아들인다(PE-26) | 상품 사진 예외와 같은 부류, 코어는 커머스 등록 여부를 모른다 | 64 KiB 갈래를 커머스 등록 때만 — 필터가 모드를 알아야 한다 |
| R-16 | A-508 관리자 한도 분당 10쪽(임의값), 예산 20초(원문), 쪽 20 | 조회 연속 요청 제한이 손님 확인까지 막지 않게(PE-17) | `ondolithj.rate-limit.payment-reconcile` |
| R-17 | 「`failed` 인데 PG 는 `DONE`」은 띄우고 상점관리자 취소 안내까지(PE-20), 입금 오류 뒤 `paid` 는 사람이(PE-21) | 앱이 고칠 길이 트리거·전이 표에 없다 | 3-G 의 앱 안 환불 |
| **R-18** | **조회가 「없음」인 `pending` 결제는 A-508 반영에서만, 결제 행 생성 40분 뒤부터 `failed` 로 닫는다**(웹훅·입금 기한·P-408 은 그대로 「정하지 못함」) | 그대로 두면 닫을 길이 없어 재고가 영원히 잡힌다(2.8 #23). 40분 = 공식 「결제창이 유효한 30분」 + 「결제 인증이 유효한 10분」(webhook-events, 확인) — 그 뒤의 진짜 결제는 최소한 `EXPIRED` 로 조회된다(추정). 사람이 누르고 시간이 지났으므로 토스 기록이 늦게 생기는 경우는 드물다(추정). 틀려도 그 `failed` 행을 다음 대사가 조회해 `failed_but_done` 으로 띄운다 | 그대로 둔다(재고가 묶인 채 — 받아들이는 이유를 적는다), 또는 결제대기 만료가 `NotFound` 를 스스로 닫는다(자동 루프에 조회가 들어간다) |

**최종 보고 항목**(사용자 확인 전 — 주 세션이 사용자에게 올린다)

- **CQ4 재결정(R-1)** — 사용자가 확인 전으로 둔 CQ4 의 전제가 바뀌었다. 추천은 서명 + 조회 이중 방어.
- **CQ24** 입금 기한 코어 상한(추천 168시간).
- 이 스펙의 추천: **R-4** 서명 키 해석 둘 다, **R-6** M-1 처분(3-D 동작 변경), **R-7** `cancel` 첫 호출을 3-E 로, **R-10** `order.update` 를 3-E 가 시드, **R-11** 반영 재인증 없음, **R-18** 조회 「없음」인 `pending` 을 반영으로 닫기(40분 뒤), **R-2** 400/200 규칙, **R-8** `expired` 접기, **R-17** 앱이 고치지 못하는 두 꼴은 사람 몫.
- 운영 전 조건: 8.5 ② — 웹훅 등록·보안 키 입력 뒤 A-603 에 첫 `done` 행.

### 13.3 Review Focus(독립 검토에게)

1. **이중 방어의 빈틈**(2.1·2.2·PE-6~10): 서명이 틀린 요청이 DB 에 닿는 것이 설정 질의 하나뿐인지, 서명이 맞아도 본문이 상태를 바꾸는 길이 정말 없는지, 400/200 규칙이 진짜 알림을 조용히 잃지 않는지(특히 「우리 주문의 모르는 결제 키」 200).
2. **입금 기한의 바깥 호출 순서**(2.4): 조회 → 취소 → 조회 사이의 입금, 취소 불명, 상점관리자가 먼저 취소한 계좌, `expired` 접기가 돈을 잘못 움직이는 순서가 있는지.
3. **`settle` 을 셋이 공유할 때의 잠금**(2.3·2.7): `release` 의 차례가 결제대기 만료·상품 지우기·승인과 고리를 만들지 않는지, 비교-교환 0행의 처분이 경로마다 맞는지.
4. **M-1 의 전제**(PE-12): 조회 주문번호가 다를 때 `failed` 로 내리는 것이 이중 청구 길을 다시 열지 않는지.
5. **A-508 의 호출 한도**(PE-17): 쪽·예산·관리자 한도·`BadKey` 멈춤이 손님 경로와 같은 키의 PG 한도를 지키는지, `not_checked` 가 「일치」로 읽히는 화면이 없는지.
6. **V25 트리거**(4절): `received → done` 한 번만, 3-F~3-H 가 이 표에 쓸 칸과 부딪히지 않는지.

---

## 부록 A. 토스 공식 문서 대조(2026-12-12)

공식 `.md` 원문을 받아 문장을 직접 읽었다(요약 도구를 거치지 않았다). 3-D 부록 A 의 웹훅 행을 넓힌다.

| 항목 | 원문(50·19, 2026-08~10) | 공식(2026-12-12) | 이 스펙 |
|---|---|---|---|
| 서명 | 없다 | **있다.** 헤더 `tosspayments-webhook-signature: v1:<base64>,v1:<base64>`(서명이 늘면 48자씩 길어진다), 「`{WEBHOOK_PAYLOAD}:{tosspayments-webhook-transmission-time}` 값을 보안 키로 HMAC SHA-256 해싱」, 「디코딩한 값 중 **하나**가 일치하면」, 「서명 검증에 실패하면 요청을 거부하세요」(webhook-events·guides/v2/webhook, 확인) | PE-2·5 |
| 서명 범위 | — | 「토스페이먼츠가 지원하는 **모든** 웹훅 이벤트에는 서명 헤더가 있습니다」, 입금 알림 `secret` 설명에 「이 웹훅에도 서명 헤더가 있으니 `secret` 비교와 함께 서명도 검증하세요」(확인) | PE-2·8 |
| 재생 | — | `tosspayments-webhook-transmission-time` 이 「수신 시각과 5분 넘게 차이 나면 처리하지 않는 것을 권장」(확인) | PE-5 |
| 중복 처리 | 우리가 만든 키 | `transmission-id` 는 「보낼 때마다 새로 발급되므로 중복 처리에 쓰지 마세요」, 본문 `eventId` 는 지급대행·에스크로 등에 있고 「`PAYMENT_STATUS_CHANGED` 처럼 본문에 `eventId` 가 없는 웹훅도 있습니다」(확인) | PE-7 |
| 보안 키 | — | 「64자의 Hexadecimal 문자열」, 지급대행 JWE 는 hex 를 풀어 쓴다(payouts), 「API 개별 연동 키에만 발급」·「재발급하면 웹훅 검증 코드의 키도 함께 교체」(api-keys, 확인). **웹훅 HMAC 에서 키를 hex 로 푸는지는 문서에 없다(미확인)** — 공식 블로그 가상계좌 웹훅 글·context7 문서 묶음에도 서명 코드 예제가 없다 | PE-3·5, R-4 |
| 재전송 | 10초 안 200, 7회 | 같음 — 「10 초 이내로 200 응답」, 1·4·16·64·256·1024·4096분, 「최초 전송으로부터 3일 19시간」, 1~6회 실패는 「전송 중」·7회 실패는 「실패」, 실패하면 이메일. 개발자센터에서 「다시 시도」(확인) | PE-6·9 |
| 발신 IP | (없음) | 인바운드 IP 목록이 「방화벽 및 보안 프로토콜」 한 페이지에 공개(확인 — 값은 이 문서에 옮기지 않는다). 「IP 허용은 네트워크 접근 통제일 뿐 요청의 진위를 보장하지 않아요」(network-requirements, 확인) | 앱은 IP 로 거르지 않는다(프록시 뒤 IP — D86 1.12). 방화벽은 Phase 4 운영 |
| 본문 모양 | 두 가지 | 같음 — 결제 상태 `{eventType, createdAt, data: Payment}`, 입금 `{createdAt, secret, status, transactionKey, orderId}`(확인). `createdAt` 은 `yyyy-MM-dd'T'HH:mm:ss.SSSSSS` | 5절 |
| 이벤트 종류 | 넷 | 열둘(결제 상태·입금·취소 상태·빌링 삭제·브랜드페이 둘·링크페이·지급대행 둘·에스크로 둘·ARS). `CANCEL_STATUS_CHANGED` 는 「해외 간편결제 전용」(확인) | 결제·입금만 처리, 나머지 `Ignored` |
| 상태와 웹훅 | — | 카드: `EXPIRED`·`DONE`·`ABORTED`·`CANCELED`·`PARTIAL_CANCELED` 에 웹훅, `READY`·`IN_PROGRESS` 에는 없음. 「결제창이 유효한 30분 안에 … 인증을 하지 않거나 … 10분 안에 승인 API 를 호출하지 않으면 `EXPIRED`」. 「결제창을 닫으면 … 웹훅도 전송되지 않습니다」(확인) | PE-6(버려진 결제창의 `EXPIRED` 는 200) |
| 가상계좌 기한 | `dueDate` + 10분에 조회 | **「입금 기한 만료」 뒤에도 상태는 `WAITING_FOR_DEPOSIT` 이고 웹훅이 없다**(흐름도), `virtualAccount.expired`(만료 여부), 「`dueDate` 이 지난 시점에 입금을 시도하면 실패」, 발급 API `validHours` 기본 168시간·최대 2160시간(reference, 확인). 같은 문서의 `validHours` 설명은 「입금을 하지 않으면 주문은 취소됩니다」라고 적어 흐름도와 어긋난다 | PE-14·16, CQ24 |
| 입금 오류 | — | 「`DONE` 에서 `WAITING_FOR_DEPOSIT` 으로 변경」(1.4 판까지는 `CANCELED`)(확인) | PE-21 |
| 입금 전 취소 | — | 「입금을 아직 안 했다면 … 환불 계좌 파라미터를 추가할 필요가 없습니다. 입금 전에는 부분 취소를 할 수 없고 전체 금액 취소만」, 입금 전 취소는 `CANCELED`(reference, 확인) | PE-15 |
| 교차 확인 | 조회로 | 보안 점검표 4번 — 「`orderId`·`totalAmount` 와 함께 `mId`, `status` 도 같이 대조」(확인) | 3-D 판정은 주문번호·금액·상태. `mId` 는 대조하지 않는다 — 시크릿 키 하나가 상점 하나라 조회 응답의 `mId` 는 늘 그 상점이다(추정) |

**미확인**: HMAC 키 바이트 해석(R-4), 재전송 본문이 바이트까지 같은지, `expired` 가 참이 되는 시점, 서명이 하나 넘게 오는 때(키 교체 중으로 추정), 조회 연속 요청 제한의 문턱, 문서용 테스트 키로 웹훅을 받을 수 있는지(원문 GAP-03 은 「안 된다」).

## 부록 B. 읽은 공식 문서(2026-12-12)

- https://docs.tosspayments.com/guides/v2/webhook.md — 이벤트 종류·재전송·서명 검증 절
- https://docs.tosspayments.com/reference/using-api/webhook-events.md — 웹훅 헤더 넷·서명 절차·이벤트 본문·상태 흐름도·`eventId`
- https://docs.tosspayments.com/reference/using-api/api-keys.md — 보안 키(발급 대상·재발급)
- https://docs.tosspayments.com/guides/v2/payouts.md — 보안 키 꼴(64자 hex)·JWE 의 hex 풀기
- https://docs.tosspayments.com/reference/using-api/security.md — 인바운드 IP·포트
- https://docs.tosspayments.com/reference/using-api/security-checklist.md — 보안 점검표 4번(웹훅)
- https://docs.tosspayments.com/reference/using-api/network-requirements.md — F2(발신 IP 는 진위를 보장하지 않음)
- https://docs.tosspayments.com/reference.md — 가상계좌 `dueDate`·`expired`·`validHours`, 취소 `refundReceiveAccount`
- https://docs.tosspayments.com/blog/virtual-account-webhook.md — 입금 알림 `secret`(서명 코드 예제 없음)
- context7 `/llmstxt/tosspayments_llms_txt` 질의 둘(서명 코드 예제 — 없음)
