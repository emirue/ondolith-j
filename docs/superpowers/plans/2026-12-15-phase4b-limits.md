# Phase 4-B 시한·IP 한도 구현 계획

**목표**: 스펙 `docs/superpowers/specs/2026-12-15-phase4b-limits-design.md` 의 PB-1·3~9 를 만든다. RB-n 은 추천안이고 「사용자 확인 전」이다.

**범위**: 서버 코드와 시험, E2E 기동 인자 한 줄, 생성 파일(`openapi.json`·`schema.d.ts`)만 바꾼다. 마이그레이션·의존성·프런트 손 코드·`.github/`·빌드 설정은 바꾸지 않는다.

## 전역 제약

- 4-A 계획의 전역 제약을 이어받는다.
  - `rm` 금지. 변이는 `cp` → `-Dtest` 로 Red → `cp` 로 복원 → `cmp` 0.
  - 명령: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test -Dtest='<클래스,…>'`. 무거운 일은 한 번에 하나다.
  - 커밋 전 `git add` 한 뒤 `bash scripts/check-public.sh $(git diff --cached --name-only)` 가 exit 0 이다.
  - push 하지 않는다. 트레일러는 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- E2E 는 로컬에서 돌리지 않는다. `stack.ts` 의 인자만 맞추고 「미실행」으로 적는다.
- 새 설정 키는 명령줄 인자로만 시험에 들어가므로 컴파일 Red 가 없다. `lookup(String, Duration)` 만 기본 메서드 스텁을 먼저 넣는다.
- 1분 고정 창: 셈을 다 쓰는 시험은 창이 바뀌어 실패하면 새 컨텍스트로 한 번 다시 돈다(`RateLimitTest.withinOneWindow` 꼴을 새 시험 파일 안에 둔다).
- 한도 시험은 `startWith` 로 띄운다. `start` 의 100000 과 같은 키를 명령줄에 두 번 주지 않는다.

## 파일

| 파일 | 할 일 |
|---|---|
| `src/main/resources/application.properties` | `connection-timeout=20s`·`max-swallow-size=0` 과 까닭 주석, PB-2 를 뺀 `ponytail:` |
| `shared/ApiErrors.java` | 중첩 예외 `TooMany(long)`(스택 없음)과 `@ExceptionHandler` → 기존 `tooMany` |
| `auth/RateLimitProperties.java` | `publicReadIp`(120)·`postIp`(10)·`uploadIpPerHour`(300) |
| `auth/AuthConfig.java` | `@Primary` 주입 곳 주석 |
| `board/SearchController.java`·`commerce/catalog/StorefrontController.java` | 기본 제한기·한도 주입, 처리기 맨 앞 `read-ip`, `@ApiResponse(429)`, 낡은 `ponytail:` |
| `board/PostsController.java` | 목록 `read-ip`, 작성 `post-ip`(403 뒤 422 앞), 사진 `upload-ip`(408 이면 두 키 10번) |
| `board/AttachmentsController.java` | `upload-ip`, 인스턴스 `Semaphore(8)`, 503 설명 |
| `commerce/payment/PaymentGateway.java`·`TossGateway.java`·`ReconcileController.java` | `lookup(String, Duration)`, `call` 시한 인자, 목록 5초 |
| `shared/PhotoStore.java` | 낡은 `ponytail:`(60초 → 20초) |
| 시험 | `AuthFixture.start` 키 셋, `board/IpLimitTest.java`(새), `BoardMediaApiTest`·`RequestSizeLimitTest`·`OpenApiFileTest`·`TossGatewayTest`·`ReconcileApiTest`·`FakeGateway` |
| `src/front/e2e/stack.ts` | jar 인자에 새 키 셋 100000 |

## Task 1 — Tomcat 두 줄(P4B-1, PB-1·8)

1. `RequestSizeLimitTest` 에 C-1 행동 시험을, `BoardMediaApiTest:459` 에 20000 단언 둘을 쓴다. Red: health 지연, 60000.
2. 설정 두 줄. Green 에 더해 `maxSwallowSize` 0 단언.
3. 본문을 실은 거절 시험이 많은 여섯 클래스(`RequestSizeLimitTest`·`AttachmentsApiTest`·`BoardMediaApiTest`·`MediaApiTest`·`ProductImagesApiTest`·`OriginCheckTest`)를 돌린다. 끊기는 시험은 스펙 P4B-8 의 예외 꼴로만 고치고 두 번 더 돌린다.

## Task 2 — 429 예외와 읽기·작성 IP 한도(P4B-3·4·7)

1. `AuthFixture.start` 와 `stack.ts` 에 키 셋 100000.
2. `IpLimitTest`: shop 으로 표시한 DB 를 `startWith(origin.secret, public-read-ip=3, post-ip=2)` 로 띄운다. P4B-3·4·7 을 쓴다. Red: 429 대신 200·201, 제한기 칸 없음.
3. `ApiErrors.TooMany`, 속성 셋, 처리기 넷. Green.

## Task 3 — 올리기 IP 키와 첨부 동시 수(P4B-5·9)

1. `IpLimitTest` 에 P4B-5(첨부·사진 408 → 셋째 계정 429), P4B-9(느린 첨부 8 → 머리만 보낸 아홉째 503). Red: 201·`-1`(본문 대기).
2. 사진·첨부 `upload-ip`, 408 반복에 한 줄씩, `Semaphore`. Green.
3. `AttachmentsApiTest`·`BoardMediaApiTest` 를 다시 돈다.

## Task 4 — A-508 조회 시한(P4B-6)

1. `PaymentGateway.lookup(String, Duration)` 기본 메서드 스텁, `FakeGateway` override(기록·`reset`).
2. `TossGatewayTest` 에 200ms 시험, `ReconcileApiTest` 에 5초 기록·25초 단언. Red: 1초 경과, 기록 없음.
3. `TossGateway` override·`call` 시한 인자, `ReconcileController` 5초. Green.

## Task 5 — 문서 생성 파일과 마무리

1. `OpenApiFileTest` 의 응답 코드 목록(검색·글 목록·상품 목록)에 429. 돌려 `openapi.json` 을 다시 쓴다. `src/front` 에서 `npm run gen:api`·`npm run typecheck`·`npm test`.
2. 백엔드 전체 시험 한 번(`nice -n 19 mise exec -- ./mvnw -q -B test`), 셸 시험(`for t in tests/*.test.sh; do bash "$t" || exit 1; done`).
3. 변이 셋(Red 확인 뒤 `cp` 복원·`cmp`):
   - swallow 줄 제거 → `RequestSizeLimitTest` C-1 시험
   - `Semaphore` 의 `tryAcquire` 제거 → P4B-9
   - IP 한도 제거(검색·목록·상품 목록의 `read-ip`, 작성의 `post-ip`, 사진·첨부 408 의 IP 반복) → P4B-3·4·5
4. `docs/decisions.md` 끝에 「Phase 4-B 구현 결과」(「사용자 확인 항목」·「미실행」 두 절), 개요 4-B 에 결과 한 줄.

## 커밋

스펙·계획 → Task 1 → Task 2 → Task 3 → Task 4 → Task 5(생성 파일) → 결과 문서. 메시지에 Red·Green 명령과 숫자를 적는다.
