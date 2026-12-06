# Phase 1-E2 비밀번호 재설정·강제 재설정·링크 방식 생성·Q21 해제 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 누구나 `/password/reset` 에서 재설정 링크를 받아 `/password/new` 에서 비밀번호를 정한다. 관리자가 만든 계정의 주인은 받은 메일의 링크로 비밀번호를 처음 정한다 — **관리자는 비밀번호를 모른다(1-E 완료 조건)**. 관리자는 남의 비밀번호를 비우고 재설정 메일을 보낸다. `user.create` 는 superuser 가 아니어도 효력이 난다(1-B Q21 해제, S-2 승인).

**Architecture:**
- 서버
  - 새 패키지 `account`
    - `PasswordReset`: 재설정 표(V11)와 그 표에 묶인 자격증명 쓰기 — 발급·지우기·읽기 검사·소모+갱신·생성·강제 재설정과 메일 편지 만들기.
    - `PasswordResetController`: P-104·옮기기·P-105.
  - `mail` 에 더하는 것
    - `MailQueue`: 발송 스레드 하나·상한 있는 큐·세 번 시도·`mail.failed`. **`Executor` 빈이 아니다** — 해석 6.
    - `MailLinks.link`, 메일 문구 3·4·5.
  - `shared/EmailCheck`: 사용자 주소의 서버 판정 하나(6.12·M-7).
  - 빈 해시 처리(T3)는 `AuthConfig`·`LoginUser` 한 곳이고, 인코더는 빈 하나다.
  - 관리자 생성은 링크 방식이 된다. 강제 재설정은 `UsersController` 에 처리기 하나를 더한다. 비활성화·P-109 는 재설정 토큰을 같은 트랜잭션에서 지운다(I-7).
- 프런트
  - 조각(`#`) 읽기·지우기는 `main.tsx` 가 React 를 그리기 전에 한다(`features/account/resetToken.ts`).
  - `/password/new`·`/password/reset` 은 `PublicShell` 안의 `lazy` 화면이다.
  - A-402 새 사용자 폼에서 비밀번호 칸이 빠진다. 상세에 「비밀번호」 줄과 「비밀번호 재설정」 단추를 단다. 공용 이메일 스키마는 `shared/lib/email.ts` 하나다.
- 시험
  - 가짜 SMTP(Java)를 공개 클래스로 바꾸고 「인사 전 멈춤」·「QUIT 무응답」 각본을 더한다. 큐 장벽은 `AuthFixture.drainMail()` 이다.
  - E2E 는 Node 가짜에 `link(to)`·`useMailbox`·`setPasswordByLink` 를 더하고, 메일 링크를 빈 새 브라우저 문맥에서 연다.
- 마이그레이션은 V11 하나(표 + 권한 행), 권한 19 → 20. **새 의존성이 없다**(서버·프런트·시험 모두).

**Tech Stack:** Spring Boot 4.1.2, Java 25, Spring Security 7.1.2(`csrf.spa()`, `DaoAuthenticationProvider`), Spring Session JDBC, Angus Mail 2.0.5(1-E1), PostgreSQL 18, React 19.3.1, React Router 8.5.1, TanStack Query 5.107.1, react-hook-form 7.92.0 + zod 4.6.7, Vitest 5.1.0(jsdom 31.0.1), Playwright 1.65.0(빌드 산출물 + 실제 jar).

**Spec:** `docs/superpowers/specs/2026-12-05-phase1e-accounts-design.md`
- 이 계획의 범위는 **6절(1-E2 전체)**이다.
- 기대는 절
  - 0.2·0.3 의 1-E2 줄·3.1(메일 키)·3.4·3.5 `reset-ip`·3.6 의 1-E2 행·3.7 의 1-E2 행
  - 8절 3·4·5번·9.1·9.2 의 1-E2 행·10절·11절(T1~T10·T13·T16·T17·T20~T24·T30)·12절
  - 13.1(「인사 전 멈춤」·장벽·Node `link`·`useMailbox`)·13.2 「1-E2」·13.3 의 1-E2 행·14절 E2-1~18·15절·16절 N-1·N-2·N-3·N-8·N-12·N-14·N-15·N-18·N-20
  - 18절 C-2·C-3·C-7·19절 S-1·S-2·20절 11~14·17·22·23·25·26·21절·23절 M-1~M-4·24절
- 결정 문서 `docs/decisions.md` 의 다음 절을 함께 읽는다.
  - 「Phase 1-E 결정」의 「머지된 동작을 바꾸는 스펙 변경」 표. 1-E2 행 여섯(관리자 생성·비활성화·P-109·생성 이메일 검사·이메일 공백·「새 사용자」 링크)과 권한 수 행이 **이미 적혀 있다** — 바뀌는 기존 시험의 근거다. 이 계획이 더하는 행은 Task 2·4 의 Step 0 이 먼저 적는다.
  - 「Phase 1-E1 구현 결과」의 「1-E2 로 넘김」과 「1-E1 최종 검토」 I-1.
- 사용자 확인 임시 기본값(19절) 가운데 1-E2 에 닿는 것은 없다(19절 「1-E4·1-E1·1-E2 는 남은 확인 없이 시작할 수 있다」). U-E2 는 1-E4 가 이미 적용했다(표시 이름 상한 100).
- Task 에이전트는 먼저 ledger 의 dev-rules.md 를 읽는다.

**독립 검토 반영(2026-12-07)**: 독립 검토(fable)의 Important I-1~I-6 과 Minor 를 반영했다(아래 「독립 검토 반영 대조」). Task 5 를 「가짜 SMTP·system 행 기록기」(5)와 「발송 큐」(6)로 나눠 **Task 가 23개**이고, 그 뒤 번호가 하나씩 밀렸다. 해석 4 는 주 세션이 대안(봉투에 실을 수 없는 주소의 강제 재설정은 409)으로 정했다.

**메모리 측정은 Phase 1 이 끝난 뒤 한 번에 한다**(사용자 지시 2026-12-03, 스펙 머리말). 이 계획에 측정 Task 는 없다. 빌드의 chunk kB 기록은 측정이 아니라 빌드 출력이다. 발송 스레드 하나와 큐가 그 측정의 새 대상이다.

## Global Constraints

이어받는 것(1-E1 계획 그대로)
- 저장소는 PUBLIC 이다. 실제 메일·홈 경로·비밀을 쓰지 않는다. 시험 값은 누가 봐도 가짜다.
  - 주소: `*@ondolith.test`. 서버 거절 문장 속 주소는 `someone@example.test`, 발신은 `noreply@ondolith.test` 다.
  - 대소문자 벡터도 최상위 도메인은 소문자 `.test` 로 쓴다(`A@Ondolith.test`). `scripts/check-public.sh` 가 `.TEST` 를 실제 주소로 본다(이 계획을 쓰며 확인).
  - 비밀번호: `AuthFixture.PASSWORD`(`login-pass-4b2e`), 새 값 `reset-pass-7c1d-not-real`, E2E 는 기존 `USER_PASSWORD`(`e2e-user-pass-not-real`).
  - 토큰 원문은 시험이 받은 메일에서만 꺼낸다. 알려진 토큰의 해시를 DB 에 넣는 꼴은 쓰지 않는다(18절 C-2). 단위 함수 시험은 예외다 — `PasswordReset.issue` 의 돌려준 값과 `PasswordReset.hash` 를 쓴다.
- TDD 로 한다. 실패를 눈으로 본 뒤 구현한다. 단언 완화·skip 은 금지다. 처음부터 통과하는 시험은 Task 의 「변이」로 Red 를 한 번 보고 되돌린다.
- 무거운 작업(빌드·Testcontainers·브라우저)은 한 번에 하나만, `nice -n 19` 로 돌린다. Java 명령은 `mise x --` 를 붙인다.
- 시험 명령
  - 백엔드 한 클래스: `cd src/back && nice -n 19 mise x -- ./mvnw -q -B test -Dtest=<클래스>`
  - 프런트: `cd src/front && nice -n 19 npx vitest run <경로>`, 타입은 `npm run typecheck`
  - E2E 파일: `cd src/back && nice -n 19 mise x -- ./mvnw -q -B -DskipTests package` 뒤 `cd src/front && nice -n 19 npx playwright test e2e/<파일>`
  - 전체: `nice -n 19 mise run test`, `mise run e2e`
- 불안정 시험 `MediaApiTest`·`InstallApiTest` 는 고치지 않는다. 실패하면 그 클래스만 한 번 다시 돌리고 결과를 적는다.
- 시험 HTTP 는 `127.0.0.1` 로 보낸다. 가짜 SMTP 도 `127.0.0.1:0` 에서만 연다. 외부 SMTP·실제 주소로는 보내지 않는다.
- 오류는 Problem Details, JSON 은 snake_case, 422 는 최상위 `errors{칸: 문구}` 다. 400·403·409 의 `detail` 은 코드 상수다(요청 값을 되비추지 않는다).
- `operation_logs` 는 지울 수 없다. 행 단언은 새 계정으로, 증분으로 한다.
  - 기록기를 부르는 처리기에 `@Transactional` 을 달지 않는다. 쓰기는 `TransactionTemplate` 이고, 기록과 큐에 넣기는 커밋 뒤다.
- **API 모양을 바꾸는 커밋은 같은 커밋에서 맞춘다.** `OpenApiFileTest:69` 의 경로 목록(정렬 자리)을 고치고 `src/front/openapi.json`·`src/front/src/shared/api/schema.d.ts` 를 다시 만든다(`OpenApiFileTest` 실행 → `cd src/front && npm run gen:api`).
- 빌드 출력·grep 결과 같은 작업 파일은 저장소 밖 스크래치 폴더에 두고 끝나면 지운다. `dist/`·`test-results/` 는 커밋하지 않는다.
- 커밋
  - 메시지는 `재설정 N: …`(한국어)다. 커밋 전에 `bash scripts/check-public.sh <바뀐 파일>` 이 exit 0 이다. push 하지 않는다.
  - 트레일러와 PR 본문의 attribution 은 **실행 세션이 받은 지시가 이 계획보다 우선한다**(해석 31). 따로 지시가 없으면 끝에 빈 줄과 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>` 를 둔다.

1-E2 에서 정한 것(스펙 그대로)
- 마이그레이션 `V11__password_reset.sql`: 스펙 6.1 의 표·인덱스·권한 행. 기존 관례대로 첫 줄은 `-- Phase 1-E2: …` 주석이다. 권한은 어느 역할에도 주지 않는다.
  - `Permission.USER_RESET_PASSWORD("user.reset_password", false)` 를 같은 커밋에 더한다. 넣지 않으면 기동 점검(`GuardCheck.checkDb`)이 멈춘다.
- 경로(N-1)
  - `POST /api/account/password/forgot`(P-104)
  - `POST /api/account/password/token`(옮기기)
  - `POST /api/account/password/complete`(P-105)
  - `POST /api/admin/users/{id}/reset-password`(강제 재설정)
  - 화면 `/password/reset`·`/password/new`
- 쿠키(6.6): 이름 `ondolithj_reset`, 값은 토큰 원문이다.
  - 속성은 `HttpOnly`, `SameSite=Strict`, `Path=/api/account/password/complete`, `Max-Age=1800` 이다.
  - `Secure` 는 `server.servlet.session.cookie.secure` 값을 따른다(`Launcher` 가 넘긴다). 지울 때는 같은 속성에 빈 값·`Max-Age=0` 이다.
- 토큰(6.2)
  - `SecureRandom` 32바이트를 URL 안전 base64(덧붙임 없음)로 바꾼 **43자**다.
  - 형식은 정확히 43자, `[A-Za-z0-9_-]` 만이다. 저장은 `token_hash` = SHA-256(원문의 ASCII 바이트)뿐이다.
  - 만료는 DB 시계 `now() + interval '30 minutes'` 다. 상수 `PasswordReset.MINUTES = 30` 이 SQL 과 메일 문구에 함께 쓰인다.
- 속성(N-14, 코드 기본값 — 시험만 `--` 로 줄인다)
  - `ondolithj.mail.retry-delays`(`1s,2s` → 시도 셋)
  - `ondolithj.mail.queue-capacity`(100)
  - `ondolithj.rate-limit.reset-ip-per-hour`(3)
- 메일 종류 낱말(3.6·N-22, 코드에서는 `MailQueue.Kind.key()`): `password_reset`·`password_reset_forced`·`account_created`. 분류 낱말은 1-E1 의 일곱에 넘침 `dropped` 를 더한다.
- 작업 로그(3.6, 1-E2 행)

  | `action` | 언제 | 주체 | 대상 | `summary` | A-601 이름표 |
  |---|---|---|---|---|---|
  | `auth.password_reset` | P-105 성공 | 토큰의 계정(id·`RETURNING email` 스냅샷) | `user`/그 id | `''` | 비밀번호 재설정 |
  | `user.reset_password` | 강제 재설정 204 | 관리자 | `user`/대상 id | `mail_queued`·`inactive_no_mail` | 비밀번호 재설정 강제 |
  | `user.denied`(기존) | 강제 재설정 자기 계정·R6 | 관리자 | `user`/대상 id | `user.reset_password self`·`user.reset_password r6` | (기존) |
  | `mail.failed` | 세 번 시도 뒤 최종 실패, 보낼 때 설정 없음(관리자 두 종류), 관리자 두 종류의 넘침 | **system**(`actor_user_id` NULL·`actor_email` `''`·`ip` NULL) | `user`/받는 계정 id | `<종류> <분류>`·`<종류> <분류> <세 자리>`·`<종류> dropped` | 메일 발송 실패 |
  | `user.create`(기존) | 링크 방식 생성 201 | 관리자 | `user`/새 id | `''` | (기존) |

  - 남기지 않는 것: P-104, 옮기기, 익명 일감의 넘침·설정 없음, 토큰 무효, 강제 재설정 409 둘.
- 고정 문구 — API(9.2·6.6)
  - P-104 409: 「이 사이트는 아직 메일을 보낼 수 없어 비밀번호를 재설정할 수 없습니다. 사이트 관리자에게 문의하세요.」
  - 옮기기·P-105 400: 「링크가 유효하지 않거나 만료되었습니다」
  - 생성 409(메일 없음, 1-E2 판): 「메일 설정이 없어 계정을 만들 수 없습니다. 비밀번호를 정하는 링크를 메일로 보내야 합니다. 관리자 메뉴 「메일 설정」에서 먼저 설정하세요.」
  - 생성 409(중복, 기존): 「이미 사용 중인 이메일입니다」
  - 강제 재설정 409(메일 없음): 「메일 설정이 없어 비밀번호를 재설정할 수 없습니다. 주인이 돌아올 길이 메일뿐이라 막았습니다. 관리자 메뉴 「메일 설정」에서 먼저 설정하세요.」
  - 강제 재설정 409(봉투에 실을 수 없는 주소, **주 세션 결정 — 스펙 9.2 에 없는 문구**, 해석 4·19): 「이 계정의 이메일 주소로는 메일을 보낼 수 없어 재설정할 수 없습니다」
  - 강제 재설정 자기 계정 403: 「자기 계정은 여기서 재설정할 수 없습니다. 「내 정보」의 「비밀번호 변경」을 쓰세요.」. R6 403 은 기존 「권한이 없습니다」다.
  - 이메일 422(6.12 순서): 「필수입니다」·「254자 이하」·「이메일 형식이 아닙니다」. P-105 비밀번호 422 는 `Password.error` 의 문구 그대로다.
  - 429 는 `Retry-After`(창 끝까지 초) + 「잠시 뒤 다시 시도하세요」.
- 고정 문구 — 앱 로그(주소·IP·토큰·서버 문장 없음)
  - INFO 「재설정 요청」(6.5)
  - ERROR 「메일 발송 실패: 종류 {종류} 시도 {n} 분류 {분류} 코드 {세 자리|-}」(보낼 때 설정이 없으면 시도 0, 분류 `other`)
  - WARN 「메일 큐가 넘쳐 버렸습니다: 종류 {종류}」
  - ERROR 「메일 일감이 실패했습니다: 종류 {종류}」(일감 안의 예외. 예외 메시지·스택을 남기지 않는다)
  - ERROR·WARN 세 줄의 문구는 스펙이 정하지 않아 이 계획이 정했다(해석 19).
- 고정 문구 — 메일: 8절 3·4·5번 제목·본문 **그대로**(서버의 한 파일 `MailTexts`).
  - `{사이트}` 가 비면 본문은 「이 사이트」로 쓰고 제목은 머리말을 뺀다(N-12). 만료 숫자는 `PasswordReset.MINUTES` 에서 넣는다.
  - 토큰 링크는 본문의 첫 주소이고 그 줄에 혼자다.
- 고정 문구 — 화면(6.13·9.1·5.4)
  - **A-205 상태 `missing`(1-E2 판)**: 「설정되지 않음 — 비밀번호 찾기 메일이 나가지 않습니다」
  - 로그인 화면 폼 아래 링크 「비밀번호 찾기」(`/password/reset`)
  - `/password/reset`
    - `h1` 「비밀번호 찾기」, 설명 「가입한 이메일 주소를 넣으면 비밀번호를 새로 정하는 링크를 보냅니다.」, 칸 「이메일」, 단추 「링크 받기」(처리 중 「처리 중…」)
    - 메일 없음(`mail_available === false`)과 409: 「이 사이트는 아직 메일을 보낼 수 없어 비밀번호를 재설정할 수 없습니다. 사이트 관리자에게 문의하세요.」
    - 결과: 새 `h1` 「메일을 확인하세요」 + 「그 주소로 가입한 계정이 있으면 비밀번호를 새로 정하는 링크를 보냅니다(이용이 중지된 계정은 빼고). 링크는 30분 동안 한 번 쓸 수 있습니다.」 + 「메일이 오지 않으면 스팸함을 확인하세요. 주소를 잘못 넣었다면 다시 요청하세요.」
    - 어느 상태에서나 링크 「로그인으로 돌아가기」
    - 429: 「요청이 너무 많습니다. 시간을 두고 다시 시도하세요(길면 한 시간).」. 연결 실패: 「서버에 연결하지 못했습니다」
    - 그 밖 상태: 「요청을 처리하지 못했습니다. 새로 고침한 뒤 다시 시도하세요」(**Ruling 후보 — 스펙에 없는 문구**, 해석 19)
  - `/password/new`
    - `h1` 「새 비밀번호 정하기」, 확인 중 「링크를 확인하는 중입니다…」
    - 칸 「새 비밀번호」(설명 「10자 이상, 72바이트 이하(한글은 약 24자). 정하면 이 계정의 다른 로그인은 모두 끊깁니다.」)·「새 비밀번호 확인」, 단추 「비밀번호 정하기」
    - 무효(조각 없음·옮기기 400·제출 400): 「링크가 유효하지 않거나 만료되었습니다.」 + 「아직 쓰지 않은 링크라면 메일의 링크를 다시 여세요. 아니면 비밀번호 찾기에서 새 링크를 받으세요.」 + 링크 「비밀번호 찾기」
    - 옮기기의 그 밖 상태·연결 실패: 「링크를 확인하지 못했습니다. 연결을 확인한 뒤 메일의 링크를 다시 여세요.」(해석 28). 제출 연결 실패: 「서버에 연결하지 못했습니다」
    - 확인 칸 불일치: 「비밀번호 확인이 다릅니다」
    - 성공(`/login` 의 알림): 「비밀번호를 정했습니다. 새 비밀번호로 로그인하세요.」
  - A-402 새 사용자
    - 설명 「계정을 만들면 그 주소로 비밀번호를 정하는 메일을 보냅니다. 링크는 30분 동안 쓸 수 있습니다. 관리자는 비밀번호를 정하지 않습니다.」
    - 메일 없음: 「메일 설정이 없어 계정을 만들 수 없습니다. 관리자 메뉴 「메일 설정」에서 먼저 설정하세요.」
    - 성공: 「사용자를 만들었습니다. 비밀번호를 정하는 메일을 그 주소로 보냅니다.」
  - A-402 상세
    - 「비밀번호」 줄: 참이면 「정함」이다.
      - 거짓이고 단추를 그릴 수 있으면 「아직 정하지 않음 — 메일의 링크를 기다립니다. 메일이 닿지 않았으면 「비밀번호 재설정」으로 다시 보내세요.」
      - 거짓이고 `can_reset_password` 가 거짓이면 「아직 정하지 않음 — 메일의 링크를 기다립니다. 주인에게 「비밀번호 찾기」를 안내하세요.」
    - 단추 「비밀번호 재설정」. 메일 없음이면 단추 대신 「메일 설정이 없어 비밀번호 재설정을 쓸 수 없습니다(관리자 메뉴 「메일 설정」).」
    - 대화상자 제목 「비밀번호를 재설정할까요?」, 설명은 6.13.6 의 활성·비활성 두 문장
    - 성공 알림: 활성 「비밀번호를 재설정했습니다. 계정 주인에게 메일을 보냅니다.」 / 비활성 「비밀번호를 비웠습니다. 비활성 계정이라 메일은 보내지 않았습니다.」
    - 서버 409(봉투에 실을 수 없는 주소)는 `useSave` 가 `detail` 을 그대로 보인다(지금 꼴).
- 접근성(10절)
  - 첫 그리기 초점은 공개 `h1`·관리자 `h2` 다. 같은 주소에서 결과로 바뀌면 새 `h1` 이 초점을 받는다. 폼이 무효 안내로 바뀌면 알림(`tabIndex=-1`)이 초점을 받는다.
  - 공개 계정 화면의 실패 알림은 초점을 옮긴다. 관리자 화면은 `SaveAlert` 그대로다.
  - `autocomplete`: 새 비밀번호·확인은 `new-password`, `/password/reset` 의 이메일은 `username`, 새 사용자 칸은 `off`.
  - 비밀번호 칸은 `maxLength` 를 달지 않고, 붙여넣기를 막지 않고, 표시 토글을 두지 않는다. 확인 칸은 프런트만 대조하고 본문에 싣지 않는다.
  - 단추는 `aria-disabled` + 처리 중 문구다. 두 번 눌러도 POST 하나(동기 잠금 `useRef`)다. 비밀번호·토큰 POST 에 `useMutation` 을 쓰지 않는다.
  - 422·연결 실패 뒤 입력을 지우지 않는다. 320px 에서 가로 스크롤이 없다.
  - **`/api/site` 의 `mail_available` 은 정확히 `false` 일 때만 막는다**(N-20). 없거나 읽기에 실패하면 폼을 그린다.
- 1-E2 가 **하지 않는 것**(1-E3 몫)
  - 가입 P-103·`/signup`, 확인 P-112·`/verify`, V12, 확인 표, 로그인 403·재발송, A-201 새 칸, `/api/site` 의 칸 넷
  - 조각 모듈의 `/verify` 경로, 메일 1·2·7번, `PasswordReset` 의 표 이름·만료 일반화(6.2.2 「1-E2 는 미리 일반화하지 않는다」)
  - P-105 폼의 가입 문장, 새 사용자 409·안내의 1-E3 문장, `AuthFixture.user()` 기본 「인증됨」, `signup-ip`·`verify-resend` 버킷

## 스펙 해석(스펙이 침묵하거나 두 문장이 갈리는 곳 — 「Ruling 후보」는 사용자 확인 전)

1. **① 받아진 메일은 `sent` 다 — Ruling 후보(사용자 확인 전).**
   - 사실(코드 확인)
     - `SmtpTransport.send` 는 `try (Transport t = …)` 안에서 `sendMessage` 뒤에 `return` 한다. 그 뒤 `close()`(QUIT)가 던지면 catch 가 결과를 `timeout`(마감)·사슬 분류로 바꾼다.
     - 그래서 DATA 끝의 250 을 받은 뒤 QUIT 이 막히면 메일은 이미 갔는데 `sent=false` 다. 1-E2 의 재시도(세 번)는 같은 메일을 다시 보낸다(1-E1 「1-E2 로 넘김」).
   - 정한 것
     - `sendMessage` 가 돌아오면(서버가 DATA 끝에 2xx 로 답함) 그 뒤 QUIT·`close()` 의 실패와 교환 마감은 결과를 바꾸지 않는다 → `Result(true, null, null)`.
     - 마감은 그대로 소켓을 닫아 시간을 묶는다(D86 8.4 는 지켜진다). 고치는 자리는 `send` 한 곳이다 — 시험 발송(A-205)과 발송 큐가 모두 이 함수를 지난다.
   - 근거: SMTP 에서 DATA 끝의 2xx 는 「받는 서버가 책임을 넘겨받았다」는 뜻이다. 그 뒤의 QUIT 실패를 실패로 세면 사실과 다른 결과를 낸다. 고치지 않고 알려진 한계로 두는 것보다 고치는 쪽이 코드가 짧다.
   - 남는 한계(`ponytail:` 주석 + 21절에 한 줄): 서버가 받았는데 그 2xx 가 우리에게 닿지 않으면(흘리기·끊김) 결과는 `timeout` 이고 재시도가 같은 메일을 다시 보낼 수 있다. SMTP 에는 중복을 막는 장치가 없다.
   - 함께 바뀌는 것: A-205 시험 발송이 같은 경우에 「보냈습니다」로 답한다(더 정확해진다). 기존 시험 「DATA_뒤_한_바이트씩_흘리면_교환_마감에서_끊고_timeout」은 2xx 전에 끊기므로 그대로 `timeout` 이다.
   - 머지된 동작을 바꾸므로 Task 4 Step 0 이 결정 문서에 먼저 적는다.
   - 되돌리는 비용: `send` 의 플래그 한 줄과 시험 하나. 되돌리면 재시도 중복이 남는다(알려진 한계로 적는다).
2. **재시도는 분류와 무관하게 세 번이다**(6.3 「모두 3회」, 13.2 의 550 시험이 이를 전제한다). `blocked`·`auth`·`other` 도 세 번 시도한다. 시도 사이 대기는 일감 안에서 잔다(장벽이 재시도까지 기다린다).
3. **③ 사용자 주소의 서버 판정에 봉투 안전(출력 가능한 ASCII)을 넣는다 — 스펙 6.12 끝 문장을 뒤집는다. Ruling 후보(사용자 확인 전).**
   - 충돌: 스펙 6.12 끝 문장은 「새 엄격 규칙(ASCII 만 등)은 머지된 동작을 근거 없이 넓혀 고르지 않았다」이고, 결정 문서 「머지된 동작 변경」 표의 생성 이메일 행에도 ASCII 가 없다.
   - 그 뒤의 근거
     - 1-E1 최종 검토 I-1 이 「봉투에는 글자의 하위 바이트만 나가 다른 주소가 된다」를 확인했다. 그래서 `SmtpTransport` 가 접속 전에 출력 가능한 ASCII(0x21~0x7E) 밖의 주소를 `other` 로 끝낸다. 같은 절은 「가입 때 거르는 것은 6.12 의 몫」이라고 적었다.
     - 거르지 않으면 관리자 생성이 비 ASCII 주소(로컬 부분의 `š`·U+2028·NBSP 등 — `@Email` 이 통과시킨다)를 201 로 받는다. 그 계정은 빈 해시로 남고 생성 메일·P-104·강제 재설정이 모두 `other` 로 실패한다 — 주인이 영영 들어오지 못한다.
     - 프런트 `z.email()`(zod 4.6.7)은 이미 이 값들을 막는다(1-E1 결정 문서). 서버가 프런트와 같아진다.
   - 정한 것: `EmailCheck.error` 는 `strip` → 필수 → 254자 → 제어 문자(`\p{Cc}`) → **봉투 안전** → `@Email` 차례다. 봉투 안전에 걸리면 문구는 「이메일 형식이 아닙니다」다.
   - 사실(변이로 확인할 것): 봉투 안전이 있으면 `\p{Cc}` 검사가 잡는 벡터(CR·LF·탭·NUL·C1)는 모두 봉투 안전도 잡는다. 명시 검사는 스펙(6.12 「걸러도 명시 검사를 둔다」)대로 둔다. 변이 결과(명시 검사만 빼면 Green)를 사실로 적는다.
   - 기록: Task 2 Step 0 이 결정 문서 「머지된 동작을 바꾸는 스펙 변경」 표에 「스펙 6.12 끝 문장을 뒤집는다」를 분명히 적고, Task 23 의 PR 메모에도 같은 문장을 넣는다.
   - 되돌리는 비용: `EmailCheck.error` 의 한 조건과 `EmailCheckTest`·`UsersApiTest` 의 벡터 몇 줄. 되돌리면 A-205 발신 주소는 봉투 검사를 `MailController` 에 따로 다시 둔다(1-E1 I-1 을 지키려고).
4. **② 봉투에 실을 수 없는 주소를 가진 기존 계정의 강제 재설정은 409 다 — 주 세션 결정(2026-12-07, 대안 채택).**
   - 대상: 1-E2 앞에 API 로 만든 계정이나 API 로 설치한 관리자다(설치 서버 검사는 바꾸지 않는다, 6.12). 해석 3 을 사용자가 되돌리면 새 계정도 생길 수 있다.
   - 그대로 두면: P-104 는 입력 판정에서 422 라 닿지 않는다. 강제 재설정은 204(해시가 비고 세션이 끊김) 뒤 메일이 `other` 로 세 번 실패한다 — 그 계정은 메일로 돌아올 길이 없어 **되돌릴 수 없는 잠금**이 된다(이메일 변경이 없다, EQ21).
   - 정한 것: 강제 재설정 처리기는 메일 설정 409 뒤에 대상의 저장된 주소를 읽어 `EmailCheck.envelopeSafe` 가 거짓이면 409 「이 계정의 이메일 주소로는 메일을 보낼 수 없어 재설정할 수 없습니다」다. 해시·세션·토큰을 건드리지 않고 작업 로그를 남기지 않는다(메일 없음 409 와 같은 꼴). 비활성 대상도 같다(돌아올 길이 메일뿐이다).
   - 문구는 스펙 9.2 에 없어 이 계획이 정했다(해석 19).
   - 되돌리는 비용: 처리기의 판정 한 줄·문구 상수·시험 하나.
5. **판정과 정규화를 나눈다.**
   - `EmailCheck.error(raw)` 는 판정만 하고, `EmailCheck.normalize(raw)`(= `strip` + 소문자)는 계정 주소를 쓰는 곳(P-104·생성)만 부른다.
   - A-205 발신 주소는 판정만 공용으로 바꾸고 저장 값은 지금처럼 `strip` 한 값이다(대소문자를 바꾸지 않는다 — 머지된 저장 값을 건드리지 않는다).
   - 공용 판정은 254자를 형식보다 먼저 본다(6.12 순서). A-205 는 지금 형식을 먼저 본다(1-E1). 그래서 「형식도 틀리고 255자 이상」인 발신 주소의 문구만 「254자 이하」로 바뀐다. 이것을 단언하는 기존 시험은 없다(grep 확인 — `MailApiTest:332` 의 255자 값은 형식이 맞는 주소다).
   - 메일을 보내는 주소는 늘 **저장된(정규화된) 값**이다: P-104 는 조회한 행의 `email`, 생성은 `RETURNING id, email`, 강제 재설정은 `RETURNING u.email` 이다(검토 I-4).
6. **발송 큐는 `Executor` 빈이 아니다 — 장벽은 공개 함수 `enqueue` 로 만든다.**
   - 사실(javap 로 확인): Boot 4.1.2 `TaskExecutorConfigurations$OnExecutorCondition$ExecutorBeanCondition` 은 `@ConditionalOnMissingBean(Executor.class)` 다. 메일 실행기를 `ExecutorService` 타입 빈으로 두면 Boot 의 `applicationTaskExecutor` 가 조용히 사라진다.
   - 정한 것: 빈은 `mail/MailQueue`(`Executor` 를 구현하지 않는다)이고, 실행기(`ThreadPoolExecutor` 1·1, `ArrayBlockingQueue(capacity)`)는 그 안의 비공개 필드다.
   - 스펙 6.3·13.1 의 「빈 일감을 넣고 끝나기를 기다리는 장벽」은 `AuthFixture.drainMail()` 이다. `enqueue` 로 「래치를 세고 빈 편지를 돌려주는」 일감을 넣고 래치를 기다린다. 스레드 하나·FIFO 라, 그 일감이 돌 때 앞 일감(재시도·실패 행 포함)은 끝나 있다.
   - **장벽은 메일 설정이 있을 때만 선다.** 일감은 설정을 먼저 판정하고 비면 편지 함수를 부르지 않는다(해석 7). 그래서 설정이 없는 동안 넣은 장벽은 래치를 세지 못한다(독립 검토 반영 뒤 이 계획이 찾은 충돌).
   - 규칙: `mail.%` 행을 지우는 시험은 `finally` 에서 `f.mail(…)` 로 돌린 뒤에만 장벽을 넣는다. 설정을 지운 채 끝나면 같은 클래스의 다음 `drainMail` 이 멈춘다. 설정이 없는 동안 일감이 끝나기를 기다려야 하면 FIFO 로 뒤에 넣은 일감의 결과(행)를 상한 있게 기다린다(Task 6).
   - **`enqueue` 는 `void` 그대로다**(검토 I-1 의 두 갈래 가운데 고른 것). 받아졌는지 `boolean` 을 돌려주는 꼴은 운영 호출처가 그 값을 쓰지 않는다(P-104 는 넘쳐도 응답이 같다) — 시험만 쓰는 반환값이라 시험용 갈래에 가깝다. 대신 넘침이 일어나는 시험의 차례를 정한다(해석 25).
   - 운영 코드에 시험용 갈래를 두지 않는다. 시험 `Boot_applicationTaskExecutor_빈이_남는다` 가 이 결정을 지킨다(Review Focus 2).
7. **보낼 때 메일 설정이 없으면 편지를 만들지 않는다 — Ruling 후보(사용자 확인 전).** 요청 때는 「메일 설정 있음」이었는데 일감이 돌 때 사라진 경우다(스펙이 말하지 않는다).
   - 차례(검토 M-2): 일감은 **먼저 설정을 읽고 판정한다.** 비었으면 편지 함수를 부르지 않는다 — P-104 는 계정을 찾지도, 토큰을 발급하지도 않는다.
   - 그때 ERROR 한 줄(시도 0, 분류 `other`)을 남긴다. 관리자 두 종류(`target` 이 있는 일감)는 `mail.failed <종류> other` 한 행을 `target` 으로 남긴다. 익명 일감(P-104)은 행이 없다(T24).
   - 근거: 관리자가 보낸 두 종류는 흔적이 있어야 한다(I-2). 분류 낱말을 늘리지 않으려고 `other` 다.
   - 되돌리는 비용: `MailQueue` 의 갈래 하나와 시험 하나.
8. **일감 안의 예외와 종료**
   - 일감(편지 만들기 포함)이 던지면 잡아서 ERROR 「메일 일감이 실패했습니다: 종류 …」 한 줄만 남긴다(행 없음, 스택 없음). 스레드는 다음 일감을 계속 받는다. 기본 처리기는 스택을 stderr 로 내고 거기에 주소가 섞일 수 있다(Review Focus 5).
   - 종료(`@PreDestroy`)는 `shutdownNow()` 뒤 교환 마감 + 1초까지 기다린다(6.3·20절 17). 재시도 대기 중 끊기면(인터럽트) 더 시도하지 않고 행도 남기지 않는다 — 재시작으로 사라진 메일과 같게 다룬다(6.3 「대기 중인 메일은 사라진다」).
   - 스레드는 데몬 플랫폼 스레드 `mail-sender` 다(컨텍스트가 닫힌 뒤 JVM 종료를 막지 않는다). 20절 17 의 결과로 적는다.
9. **재설정 표와 그에 묶인 자격증명 쓰기는 `account/PasswordReset` 한 파일이다**(6.2.4 의 P-105·생성·강제 재설정 행과 발급·읽기·지우기).
   - 한 가지 일은 「재설정 링크의 수명 — 만들고, 편지에 싣고, 쓰고」다.
   - P-109 CTE(`auth/PasswordChange`)와 비활성화(`UsersController` 의 `LastAdmin` 쓰기 람다)는 제자리에 두고 지우기만 더한다. 비활성화는 `PasswordReset.revoke` 를 부른다.
   - 호출자 원칙(0.2)에 따라 함수는 첫 호출자의 Task 에 더한다.
     - `issue`·`revoke`·`check`·`complete`·`hash` 는 Task 1
     - `letter` 는 Task 7, `issueFor` 는 Task 8, `create` 는 Task 10, `force` 는 Task 11
10. **`tooMany` 를 `shared/ApiErrors` 로 모은다** — `MailController` 의 `ponytail:`(「셋째 패키지(1-E2 의 account)가 같은 꼴을 쓰면 shared 로 모은다」)를 따른다.
    - `ApiErrors.tooMany(long retryAfterSeconds)` 를 public static 으로 둔다. `LoginController.tooMany(d)` 는 그것을 부르게 하고 그 호출처(Login·Me·Reauth)는 그대로 둔다.
    - `MailController` 의 사본과 그 `ponytail:` 을 지운다.
11. **`FakeSmtp` 를 공개 클래스로 바꾼다(Task 5).** 생성·강제 재설정 흐름 시험이 `admin`·`account` 패키지에 있어 받은 메일이 필요하다(13.1 「흐름 시험」).
    - 공개로 바꾸는 것: `public final class`, `Script`·`Received`·`start`·`port`·`connections`·`commands`·`await`·`close`.
    - `Received` 에 디코딩 도우미를 둔다: `MimeMessage message()`·`String text()`(디코딩, 줄 끝 `\n`)·`String firstLink()`(본문의 첫 `http` 줄).
    - `MailApiTest` 의 자기 도우미(`read`·`text`)는 그대로 둔다(인접 코드를 고치지 않는다).
12. **P-104 버킷 시험은 고정물 둘이다.** 시험 HTTP 는 모두 `127.0.0.1` 에서 나가 같은 `reset-ip` 키를 쓴다.
    - 주 고정물(`PasswordResetApiTest`)은 `--ondolithj.rate-limit.reset-ip-per-hour=100000` 으로 띄운다(`AuthFixture.start` 가 로그인 한도를 올리는 꼴).
    - 「넷째 429」와 「넘쳐도 응답이 같다」는 기본 한도(3)·`queue-capacity=1` 로 띄운 `PasswordResetLimitTest` 의 **한 시험**이 함께 본다(한 시간에 셋만 허용되므로 나누면 서로 막는다). 정시를 넘는 경계는 `MailApiTest.withinOneHour` 꼴로 한 번 다시 돈다. 차례는 해석 25 를 따른다.
13. **형식 벡터의 10KB 는 옮기기 본문에만 쓴다.** 쿠키에 10KB 를 실으면 요청 헤더 상한(기본 8KB)에 걸려 우리 처리기에 닿지 않는다. 쿠키 경로는 42자·44자·`+`·`/`·`=` 벡터로 본다.
14. **T3 의 「만든 계정은 … 로그인·재인증·P-109 가 모두 실패」를 둘로 나눈다.** 링크를 쓰기 전의 만든 계정은 세션을 가질 수 없어 재인증·P-109 에 닿지 못한다.
    - Task 3: 살아 있는 세션을 가진 operator 계정의 해시를 SQL 로 `''` 로 바꾼 뒤 로그인·재인증·P-109 를 본다(기준 시각을 옮기지 않으므로 세션이 산다).
    - Task 10: 만든 계정의 로그인을 본다.
15. **스펙 0.2 의 문장 「1-E2 의 빈 해시 Red(「로그인·재인증·P-109 가 모두 401」)」을 바로잡는다**(1-E4 해석 11·결정 문서 「1-E4 최종 검토에 넘길 것」).
    - 실제 응답(대조에 닿는 값): 로그인 401, 재인증 403(`reauth-required` type), P-109 422 `errors.current_password` 「현재 비밀번호가 올바르지 않습니다」. 6.10 의 「응답은 지금의 401(로그인)·재인증 403·P-109 의 422 와 같고」가 맞다.
    - 빈 문자열은 처리기마다 다르다(검토 I-2, 코드 확인): 로그인은 `@NotNull` 이라 대조에 닿아 401, 재인증은 `ReauthRequest` 의 `@NotEmpty` 라 422 「필수입니다」(대조·버킷 앞), P-109 는 칸 검사 422 「필수입니다」(대조·버킷 앞)다.
    - 스펙 본문은 이 계획에서 고치지 않는다. PR 경계 Task 가 0.2 문장 옆에 정정 한 줄을 단다(1-E1 이 20절에 결과를 단 꼴).
16. **I-2 의 `password_set`·`can_reset_password` 는 기존 상세 질의의 칸이다.** 사용자 행 질의에 `password_hash <> '' AS password_set`·`HOLDS_SUPERUSER AS holder` 를 더한다. 「상세_질의_수는_역할_수와_관계없이_같다」가 그대로 통과해야 한다.
    - `can_reset_password` 와 처리기 거절은 함수 `UsersController.refusal(Actor, UUID, boolean holder) → Optional<String>`(`"self"`·`"r6"`) 하나로 정한다(1-C1 M-12 선례). 기존 `refuse()` 도 이 함수를 쓴다.
17. **P-104 화면은 `useSave` 를 쓰지 않는다**(1-E1 해석 14 꼴).
    - `useSave` 는 성공마다 주소별 알림을 띄운다. 결과가 같은 주소의 새 `h1` 인 화면에서는 같은 말을 두 번 읽힌다(10.1). 429 문구도 고정이다.
    - 화면이 동기 잠금(`useRef`)·`aria-disabled`·일반 함수 POST 를 직접 지킨다.
    - P-105 화면은 `useSave` 를 쓴다 — 성공이 `/login` 으로 옮기고 그 주소의 알림이라 `useSave` 의 꼴과 같다(`noticePath`·`offline`·`SaveAlert focus`). 400 은 `send` 가 상태를 「무효」로 바꾸고 응답을 그대로 돌려준다.
18. **`/password/new` 의 토큰 모듈**: 「꺼내면 비운다」가 아니라 「응답 뒤 비운다」(6.13.2). 화면의 첫 상태는 모듈 변수로 정한다 — 없으면 곧바로 「무효」이고 요청을 보내지 않는다.
19. **스펙이 정하지 않은 문구**: 앱 로그 ERROR·WARN 세 줄, `/password/reset` 의 「그 밖 상태」 문구(Ruling 후보 — 문구), 강제 재설정의 봉투 주소 409 문구(주 세션 결정, 해석 4). Global Constraints 에 한 벌로 적었다.
20. **E2E 공백 구간**: Task 10 이 생성을 링크 방식으로 바꾸면 E2E `users`·`themes`·`editor` 의 생성 도우미(폼·API 로 비밀번호를 넣는다)가 깨진다.
    - Task 19(새 사용자 폼)와 Task 21(E2E 이전)이 고친다. 그 사이에는 E2E 전체를 돌리지 않는다.
    - Task 16 의 A-205 상태 문구 변경으로 `e2e/mail.spec.ts:24` 도 깨진다. Task 21 이 고친다.
    - 공백 동안의 조기 확인: Task 17 이 「빈 새 브라우저 문맥의 첫 POST CSRF(20절 13)」를 E2E 한 시험으로 먼저 본다(생성 흐름에 기대지 않는 가짜 토큰 링크).
21. **「어느 API 도 쓰지 않는 권한: user.reset_password」 WARN** 은 Task 1(권한 행·enum)부터 Task 11(처리기) 앞까지 기동마다 난다. 그 시험은 Task 11 에 둔다.
22. **`ReauthTargetsTest.state()` 는 발송 큐를 비운 뒤 센다.**
    - 이 시험은 `operation_logs` 전체 건수를 센다. Task 10 뒤 NOT_TARGETS 의 생성 호출은 닫힌 포트로 메일을 보내, 1초+2초 뒤 `mail.failed` 행을 비동기로 쓴다.
    - `state()` 첫 줄에 `f.drainMail()` 을 둔다. 이 고정물은 재시도 대기를 줄이지 않는다(Review Focus 1 의 시험이 기댄다).
23. **13.3 밖에서 바뀌는 시험·고정물**(단언 완화가 아니다 — 근거 행을 PR 경계 Task 가 결정 문서에 모은다)
    - 더하기만: `TestHttp.post(String, String, Map<String,String>)`, `AuthFixture.drainMail()`, `FakeSmtp` 의 각본 셋·`Received` 도우미·공개, `CountingEncoder`, `OperationLogTest`, `SmtpTransportTest`, `MailLinksTest`, `LauncherTest`
    - 단언이 아닌 변경: `RateLimiterTest:104` 의 `new RateLimitProperties(1, 1, 60, 5, 5)` 에 인자 하나(새 칸)
    - 스펙이 정한 문구 변경
      - `MailPage.test.tsx:31`·`e2e/mail.spec.ts:24` 의 `missing` 문구 — 5.4 표의 「1-E2 부터」 열이다
      - `LoginPage.test` 의 「비밀번호 찾기」 링크 — 13.3 에 있다
    - `UsersApiTest:371` 「이메일은_소문자로_저장하고_중복은_대소문자가_달라도_409」에 봉투 RCPT 단언을 더한다(검토 I-4, Task 10)
24. **「메일 설정 있음」 인스턴스 함수**: `MailSettings.configured()` = `state(read(), seal) == CONFIGURED`. P-104·생성·강제 재설정 세 곳이 쓴다. `/api/site` 는 자기 `IN (…)` 한 질의의 값으로 `state` 를 부른다(질의 수를 늘리지 않는다).
25. **넘침이 일어나는 시험의 차례와 고정물**(검토 I-1)
    - `MailQueueTest` 의 고정물은 기본 큐 상한(100)이다. 넘침 시험만 같은 DB 로 띄운 **둘째 운영 컨텍스트**(`--ondolithj.mail.queue-capacity=1`, `MailSettingsTest` 의 둘째 컨텍스트 꼴)에서 돈다. 상한 1 이 다른 시험의 장벽을 거부하지 않게 한다.
    - 차례
      1. 일감 A 를 넣는다.
      2. 가짜의 `connections()` 가 1이 될 때까지 상한 있게 기다린다 — A 가 실행기 스레드에 올라 인사에서 멈춘 것을 확인한다.
      3. 그다음 B(대기열에 들어간다)를 넣고, 넘칠 일감을 넣는다.
      4. `release()` 뒤 **A·B 의 수신을 먼저 기다린다**(`await(to)`).
      5. 그다음 장벽을 넣는다.
    - 넘침 행·WARN 은 넣는 쪽 스레드에서 곧바로 쓰이므로 장벽 없이 단언한다.
    - `PasswordResetLimitTest`(Task 8)도 같은 차례다(첫 P-104 뒤 `connections()==1` 을 기다린 뒤 둘째, 풀고 수신을 먼저 기다린 뒤 장벽).
26. **`issueFor` 는 사용자 행을 `FOR SHARE` 로 읽는다**(검토 M-3).
    - `SELECT id, email FROM users WHERE email = ? AND is_active FOR SHARE` 다.
    - 막는 경쟁: 발송 스레드가 활성 계정을 읽은 뒤 관리자가 비활성화하면, 비활성화의 토큰 지우기(I-7)는 아직 없는 토큰을 지운다. 그 뒤 발급이 토큰을 넣어 비활성 계정에 살아 있는 링크가 남는다(재활성화 뒤 쓸 수 있다).
    - 행 잠금이 있으면 비활성화의 `UPDATE` 는 발급 트랜잭션이 끝날 때까지 기다리고, 그 뒤 같은 트랜잭션에서 토큰을 지운다.
    - 시험: Task 8 의 한 줄.
27. **P-105 완료는 그 사용자의 다른(형제) 재설정 토큰도 지운다**(검토 M-5).
    - `complete` 의 한 트랜잭션이 소모 → 사용자 갱신 → `revoke(userId)` 다.
    - 형제 토큰은 동시 발급 둘(6.2.2 `ponytail:`)로만 생긴다. 남겨 두면 비밀번호를 정한 뒤에도 다른 링크가 30분 산다.
    - 지우면 소모한 행도 사라진다. 「한 번만」은 소모 문장의 `used_at IS NULL` 과 행이 없음이 함께 지킨다.
28. **옮기기 응답의 상태 나눔**(검토 M-8): `/password/new` 는 옮기기 POST 가 **400 일 때만** 「무효」 상태다. 그 밖의 상태(403 CSRF·5xx)와 던짐은 「연결 실패」 상태다(「링크를 확인하지 못했습니다…」). 23절 M-2(403·5xx 화면 안내)를 이 화면에서는 이렇게 닫는다.
29. **만료 경계 시험은 여유를 둔다**(검토 M-10). DB 시계는 주입할 수 없다. 그래서 「1초 전」 대신 **30초 전(유효)·1초 뒤(무효)**로 `expires_at` 을 SQL 로 옮긴다. 「1초 전」은 느린 CI 에서 문장 사이에 1초가 흐르면 맞는 구현이 Red 가 된다. 판정이 DB 시계(`expires_at > now()`)인지는 SQL 꼴과 변이로 본다.
30. **알려진 한계**(고치지 않는다 — Task 23 이 결정 문서·21절로 옮길 목록에 적는다)
    - 잠금 순서 교착(검토 M-4)
      - P-105 는 토큰 행 → 사용자 행 순으로 잠근다(소모 → 갱신).
      - 강제 재설정·비활성화·P-109 는 사용자 행 → 토큰 행 순이다(갱신 → 지우기).
      - 같은 계정에 동시에 오면 PostgreSQL 이 교착을 찾아 한쪽(40P01)을 되돌려 500 이 될 수 있다. 데이터는 일관되고 다시 하면 된다.
    - 시간 창 키 상한 공유(검토 M-6): `hourlyLimiter` 를 익명 버킷(`reset-ip`)과 관리자 버킷(`mail-test`)이 함께 쓴다. 익명이 IP 를 바꿔 가며 키 10,000 을 채우면 그 시간 동안 새 키(관리자 시험 발송 포함)가 닫힌다.
      - D86 1.12 가 풀리기 전에는 CloudFront 뒤 IP 가 하나라 채우기 어렵다(추정).
      - 기존 `ponytail:` 주석 자리: `auth/RateLimiter.java:15`(「한 버킷이 아니라 한 인스턴스가 상한을 센다」), 23절 M-4. 고치지 않는다.
    - 스펙 수준 잔여 셋(21절 위험으로 옮길 항목)
      1. P-104 는 이전 토큰을 지운다 — 남이 그 주소로 P-104 를 보내 주인이 받아 둔 링크를 무효로 만들 수 있다(IP 시간당 3 이 묶는다).
      2. 발송 스레드의 지연(조회·발급·SMTP)은 응답 밖이지만, 같은 IP 의 연속 요청과 큐 지연을 엮으면 계정 유무를 추정할 여지가 남는다(23절 M-1 과 같은 부류).
      3. 재설정 쿠키 값이 토큰 원문이다 — Phase 4 에서 CDN·프록시의 쿠키 로깅을 꺼야 한다.
31. **attribution(커밋 트레일러·PR 본문의 생성 표시 줄)은 실행 세션이 받은 지시가 우선한다**(검토 M-14). 이 계획의 트레일러 문장(Global Constraints)과 Task 23 PR 메모는 기본값이다.
32. **A-205 저장 뒤 `["site"]` 도 다시 읽는다**(검토 M-9). `mail_available` 이 바뀌므로 같은 탭의 새 사용자·상세·비밀번호 찾기 화면이 낡은 값으로 막지 않게 한다(Task 16).
33. **T3 의 두 겹과 「기동 난수」 층의 시험**(검토 I-3)
    - 빈 해시 계정은 기동 난수 BCrypt(층 1)와 `credentialsNonExpired = false`(층 2) 두 겹으로 막는다. 한 겹만 빼는 변이는 HTTP 시험에서 Green 이다(다른 겹이 막는다) — 이것을 사실로 적는다.
    - 층 1 을 따로 지키려고 `AuthConfig.standIn(PasswordEncoder)` 함수를 두고 단위 시험한다. 부를 때마다 다른 32바이트 난수로 만들고 알려진 원문이 아니어야 한다(Task 3).

## 스펙·이전 문서의 자리 가정 정정(이 계획을 쓰며 실제 코드에서 확인)

| 스펙의 가정 | 실제(확인) | 이 계획 |
|---|---|---|
| 0.2 「로그인·재인증·P-109 가 모두 401」 | 401·403·422(6.10 이 맞다). 빈 문자열은 로그인 401·재인증 422(`@NotEmpty`)·P-109 422 | 해석 15 |
| 6.8 「상세는 `user.view` 를 가진 … 화면」 | 상세 GET 은 `@AdminPermission(Permission.USER_UPDATE)`(`UsersController.detail`) | 권한은 코드 그대로. `can_reset_password` 는 그 위에 더하는 칸 |
| 6.3 「실행기를 빈으로 둔다」 | `Executor` 빈은 Boot `applicationTaskExecutor` 를 끈다(javap) | 해석 6 |
| 6.12 「ASCII 만 등 엄격 규칙은 고르지 않았다」 | 1-E1 I-1 이 봉투를 ASCII 로 막았고 `SmtpTransport.envelopeSafe` 가 있다 | 해석 3(Ruling 후보), `envelopeSafe` 를 `shared/EmailCheck` 로 옮긴다 |
| 13.1 흐름 시험이 가짜 SMTP 를 쓴다 | `FakeSmtp` 는 `mail` 패키지 전용 | 해석 11·Task 5 |
| 13.1 「인사 전 멈춤」 | 없다(1-E1 이 미뤘다) | Task 5 |
| 13.3 `UsersApiTest` 생성 도우미 `:108` | `body()` `:99`, `create()` `:107` | 줄 번호만 다르다 |
| 13.3 `RolesApiTest:501` | 시험 메서드 `:499`(POST `:501`) | 같다 |
| 13.3 `ReauthTargetsTest` 생성 호출 `:110-111` | `:120-121` | 같다. 더해 `state()` 에 장벽(해석 22) |
| 13.3 `MigrationTest:143,212,240,252` | 같다(`"19"` 넷) | Task 1 |
| `LoginController.tooMany` 를 다른 패키지가 쓴다 | 패키지 전용, `MailController` 에 사본 | 해석 10 |
| 6.10 「인코더를 빈으로」 | `new BCryptPasswordEncoder()` 가 `AuthConfig`·`MeController`·`UsersController`·`InstallService` 넷에 있다 | 앞 둘은 빈으로 바꾼다. `UsersController` 의 것은 Task 10 이 지운다(생성이 인코딩하지 않는다). 설치는 다른 컨텍스트라 그대로 둔다 |
| 5.4 A-205 상태 문장이 PR 마다 는다 | 1-E1 문구가 `MailPage.tsx:23`·`MailPage.test.tsx:31`·`e2e/mail.spec.ts:24` 에 있다 | Task 16·21 |
| 20절 14 「정적 라우트가 `/:slug` 보다 먼저 잡히는지」 | `/password/new`·`/password/reset` 은 두 마디라 한 마디 `/:slug` 와 겨루지 않는다(검토 M-12) | 해는 없다. Task 17 의 `App.test` 는 그대로 두고 그 사실을 20절 14 결과로 적는다(Task 23) |
| 6.8 R6 경쟁 「함수를 직접 부르는 시험」 | 처리기의 0행 갈래(403 r6·404)는 함수 직접 호출로 닿지 않는다. `LastAdminTest` 「처리기가_R6_을_본_뒤에_보유자가_된_대상의_활성화는_403_r6」의 `LOCK TABLE users IN SHARE MODE` 꼴이 HTTP 로 닿는다 | Task 11 (검토 I-6) |

## 독립 검토 반영 대조(2026-12-07, 검토 fable — Critical 없음)

| 지적 | 반영 자리 |
|---|---|
| I-1 넘침 시험의 고정물·차례 | 해석 6·25, Task 6(둘째 컨텍스트·차례·멈춤 조건 「장벽이 거부되거나 서지 않는다」), Task 8 한도 시험. 반영하며 찾은 충돌(장벽 × M-2 차례)은 해석 6 의 전제·규칙과 Task 6 의 설정 없음 시험(FIFO 기다림)으로 고쳤다 |
| I-2 재인증 빈 문자열 422 | 해석 15, Task 3 시험(벡터와 버킷 셈 4) |
| I-3 T3 변이 예측·기동 난수 층 시험 | 해석 33, Task 3(`AuthConfig.standIn`·시험·변이 사실) |
| I-4 생성 메일은 저장된 주소로 | 해석 5, Task 10(`NewAccount(id, email, token)`·RCPT 단언) |
| I-5 CSRF 없는 공개 POST 셋 | Task 9 시험 |
| I-6 강제 재설정 0행 갈래 | Task 11(함수 시험 이름 정정 + HTTP 경쟁 시험 둘) |
| M-1 `kind.key()` | Global Constraints, Task 6 |
| M-2 설정 판정을 먼저 | 해석 7, Task 6 |
| M-3 `issueFor` 의 `FOR SHARE` | 해석 26, Task 8 |
| M-4 잠금 순서 교착 | 해석 30(알려진 한계) |
| M-5 P-105 가 형제 토큰을 지운다 | 해석 27, Task 1 |
| M-6 시간 창 키 상한 공유 | 해석 30(알려진 한계, `RateLimiter.java:15`) |
| M-7 Task 11 마지막 변이 예측 | Task 11 Step 5 |
| M-8 옮기기의 400 과 그 밖 | 해석 28, Global Constraints 화면 문구, Task 17 |
| M-9 A-205 저장 뒤 `["site"]` | 해석 32, Task 16 |
| M-10 만료 경계의 여유 | 해석 29, Task 1 |
| M-11 되풀이 시험의 기준값 앞 장벽 | Task 8 |
| M-12 `/password/new` 와 `/:slug` 의 순위 | `/password/new` 는 두 마디라 한 마디 `/:slug` 와 겨루지 않는다(해는 없다). 자리 가정 정정 표, Task 17 의 `App.test` 줄, Task 21 의 멈춤 조건에서 뺌, Task 23 Step 1 의 20절 14 결과 |
| M-13 Task 2 의 부수 변화 | `@Valid` 를 빼면 비-superuser + 틀린 이메일이 422 에서 403 + `user.denied` 행으로 바뀐다(Task 15 까지). Task 2 Interfaces·Step 4 의 대조 |
| M-14 attribution 은 실행 세션 지시가 우선 | 해석 31, Global Constraints, Task 23 Step 9 |
| M-15 Task 5 나누기 | Task 5(가짜·기록기)·Task 6(큐), 뒤 번호를 모두 하나씩 밀고 대조표·참조를 맞췄다 |
| 스펙 수준 잔여 셋 | 해석 30, Task 23 Step 1 |
| Task 17 의 CSRF 조기 확인 | 해석 20, Task 17 Step 6 |
| 해석 4 대안 채택(주 세션) | 해석 4·19, Global Constraints, Task 11 |

## Review Focus

스펙이 함의하지만 완료 기준 시험이 직접 다루지 않아 쓰다 부딪히기 쉬운 다섯이다. 각 줄의 시험은 소유 Task 에 넣었다.

1. **비동기 `mail.failed` 행이 작업 로그 전체 건수를 세는 시험을 흔든다**(`ReauthTargetsTest.state()`). → Task 10 `ReauthTargetsTest` 「state_는_발송_큐를_비운_뒤에_센다」: 닫힌 포트로 생성한 직후 `state()` 를 부르고 나면 그 계정의 `mail.failed` 행이 이미 있다. 장벽이 없으면 행이 1초+2초 뒤라 Red 다.
2. **메일 큐를 `Executor` 빈으로 두면 Boot `applicationTaskExecutor` 가 사라진다.** → Task 6 「Boot_applicationTaskExecutor_빈이_남는다」.
3. **P-104 에 대문자·앞뒤 공백이 섞인 주소를 넣어도 그 계정에 메일이 간다**(로그인과 같은 정규화). → Task 8 「대소문자와_앞뒤_공백이_섞인_주소도_그_계정에_간다」.
4. **같은 브라우저에 그 계정의 옛 로그인이 있을 때 P-105 성공 뒤 머리글이 낡은 로그인을 보이지 않는다**(`["me"]` 다시 읽기). → Task 17 `PasswordNewPage.test` 「성공하면_me_를_다시_읽고_login_으로_간다」.
5. **일감이 던져도 발송 스레드는 다음 일감을 보내고, 스택·주소가 출력되지 않는다.** → Task 6 「일감이_던져도_다음_일감은_보내고_스택과_주소가_출력되지_않는다」.

---

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리**
  - `git status` 가 깨끗하다.
  - `git branch --show-current` 는 `feat/phase1e2-reset`(main `daa5447` 에서 갈라짐, 이 계획 커밋 위)이다. rebase·reset 하지 않는다.
- [ ] **Step 2: 번호·의존성**
  - `ls src/back/src/main/resources/db/migration` 의 마지막이 `V10__theme_upload.sql` 이다(20절 22). V11 이 이미 있으면 멈추고 보고한다.
  - `git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 가 비어 있다. 이 PR 동안 비어 있어야 한다(새 의존성 없음).
- [ ] **Step 3: 기준선 빌드**
  - `cd src/front && nice -n 19 npm run build` 출력에서 공개 `index-*.js`·`AdminGate-*.js` kB 와 「larger than 500 kB」 줄 수를 스크래치에 적는다.
  - 기대: 336.92 kB · 95.68 kB · 0줄(`docs/decisions.md` 1-E1 최종). 다르면 그 값을 새 기준선으로 적는다. `dist/` 는 지운다.

---

## 백엔드

### Task 1: V11·권한 20·재설정 토큰 함수 (스펙 6.1·6.2.1·6.2.2·6.2.4 P-105 행, E2-5·E2-12 의 표·권한 절반, T4·T5·T6, S-1, 해석 27·29)

**Files:**
- Create: `src/back/src/main/resources/db/migration/V11__password_reset.sql`, `src/back/src/main/java/dev/ondolithj/account/PasswordReset.java`
- Create(시험): `src/back/src/test/java/dev/ondolithj/account/PasswordResetTest.java`
- Modify: `auth/Permission.java`
- Modify(시험): `MigrationTest.java`(`"19"` 넷 → `"20"`, V11 시험), `auth/MeTest.java:76,84-86,96-97`

**Interfaces:**
- Produces
  - V11 = 스펙 6.1 의 SQL(표 `password_reset_tokens`·인덱스 `password_reset_tokens_user_id_idx`·권한 행). 주석은 V10 꼴로 다듬는다.
  - `Permission.USER_RESET_PASSWORD("user.reset_password", false)` — `USER_UPDATE` 바로 뒤, 문서 주석 「타인 비밀번호 재설정 강제(A-402).」.
  - `@Component public class PasswordReset`(생성자 `(JdbcClient jdbc, TransactionTemplate tx)`)
    - `public static final int MINUTES = 30;`
    - `static String newToken()` — 32바이트 `SecureRandom` → `Base64.getUrlEncoder().withoutPadding()`.
    - `static boolean wellFormed(String token)` — null 이 아니고 43자이고 `[A-Za-z0-9_-]` 만.
    - `static byte[] hash(String token)` — SHA-256(US-ASCII 바이트).
    - `public String issue(UUID userId)` — 6.2.2 발급(그 사용자 행 지우기 → 넣기, `now() + interval '30 minutes'`)을 `tx.execute` 안에서. 부른 쪽 트랜잭션이 있으면 거기에 합류한다(전파 `REQUIRED`). 원문을 돌려준다. `ponytail:` 주석: 같은 사용자의 동시 발급 둘이 둘 다 살아남을 수 있다(6.2.2 — 형제는 `complete` 가 지운다).
    - `public void revoke(UUID userId)` — 그 사용자 행을 지운다.
    - `public Optional<UUID> check(String token)` — `wellFormed` 가 아니면 빈 값(해시하지 않는다). 아니면 6.2.2 「읽기만」 한 문장.
    - `public Optional<Completed> complete(String token, String passwordHash)` — 한 트랜잭션
      1. 6.2.2 소모. 0행이면 빈 값이다.
      2. 6.2.4 P-105 행의 사용자 갱신(`… email_verified_at = COALESCE(email_verified_at, now()) … WHERE id = ? AND is_active RETURNING email`). 0행이면 `setRollbackOnly()` 하고 빈 값이다(토큰이 살아남는다).
      3. `revoke(userId)` — 형제 토큰까지 지운다(해석 27).
    - `public record Completed(UUID id, String email)`
- 쓰지 않는 것: BCrypt 로 토큰 해시, 앱 시계 비교, Spring One-Time Token(6.2.1).

- [ ] **Step 1: 실패하는 시험**
  - `MigrationTest`
    - `V11_이_재설정_토큰_표와_user_reset_password_를_만들고_어느_역할에도_주지_않는다`(V10 시험 꼴, `clean()` 뒤 끝까지)
      - 31바이트 `token_hash` 넣기 → CHECK 위반
      - 같은 해시 두 번 → UNIQUE 위반
      - 사용자를 지우면 토큰 행이 사라진다(CASCADE)
      - `pg_indexes` 에 `password_reset_tokens_user_id_idx` 가 있다
      - `permissions` 20행, `user.reset_password` 의 `role_permissions` 0행
    - `:143,212,240,252` 의 `"19"` → `"20"`(근거: 결정 문서 「머지된 동작을 바꾸는 스펙 변경」의 권한 수 행)
  - `MeTest`: `can_의_키가_권한_열이다` 에 `user.reset_password`. 운영자·편집자의 false 목록 둘에 `user.reset_password`(13.3).
  - `PasswordResetTest`(`AuthFixture().start(false)`, 빈 `PasswordReset` 을 직접 부른다. 계정은 `f.user(…)`)
    - `토큰은_43자_URL_안전_글자이고_DB_어느_칸에도_원문이_없다`(T6, E2-5)
      - `issue` 의 값이 `^[A-Za-z0-9_-]{43}$`
      - `SELECT row_to_json(t)::text FROM password_reset_tokens t` 에 원문이 없다
      - `token_hash` 가 SHA-256(원문)과 같다
    - `새로_발급하면_이전_토큰은_무효_열_번_발급해도_행은_하나`(E2-5): 열 번 `issue` → 그 사용자 행 1, 처음 아홉 개는 `check` 가 빈 값, 마지막은 값.
    - `만료_30초_전은_되고_1초_뒤는_무효_DB_시계`(E2-5, 해석 29): `UPDATE … SET expires_at = now() + interval '30 seconds'` → `check` 값 있음. `now() - interval '1 second'` → 빈 값.
    - `비활성_계정의_토큰은_읽기_검사가_무효`: `is_active = false` → `check` 빈 값.
    - `사용자_갱신을_실패시키면_토큰이_소모되지_않는다`(E2-5): 발급 뒤 비활성화 → `complete` 빈 값, `used_at` NULL, `password_hash` 그대로.
    - `완료는_한_번만이고_해시_기준_시각을_바꾸고_인증_시각은_비었을_때만_채운다`
      - 인증 시각 NULL 계정: `complete` → 값(id·이메일), `password_hash` = 넘긴 값, `sessions_valid_from` 이 앞으로 갔다, `email_verified_at` 이 채워졌다.
      - 같은 토큰 둘째 `complete` 는 빈 값이다.
      - 인증 시각이 있는 계정은 그 값이 그대로다(`COALESCE`, N-23).
    - `완료하면_그_사용자의_형제_토큰도_지운다`(해석 27): `issue` 로 t1 → 같은 사용자에 SQL 로 형제 행(`PasswordReset.hash` 로 만든 t2 의 해시, 30분)을 넣는다 → `complete(t1, …)` 뒤 `check(t2)` 빈 값, 그 사용자 행 0.
    - `형식_검사는_43자_URL_안전_글자만`(단위): 42자·44자·`+`·`/`·`=`·공백·null·10,000자 → 거짓, 맞는 값 → 참.
- [ ] **Step 2: Red** — `-Dtest='MigrationTest,MeTest,PasswordResetTest'`. Expected: V11 이 없어 마이그레이션 시험이 19로 실패하고, `PasswordReset` 이 없어 컴파일 실패.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령, 그 뒤 백엔드 전체(enum·DB 대조 기동 점검). Expected: 실패 0. 기동 로그의 「어느 API 도 쓰지 않는 권한: user.reset_password」 WARN 은 Task 11 까지 남는다(해석 21).
- [ ] **Step 5: 변이**(하나씩)
  - 소모 문장의 `used_at IS NULL` 을 빼고 `revoke` 도 뺀다 → 「한 번만」 Red. `revoke` 만 빼면 → 형제 시험 Red.
  - 만료를 앱 시계(`Instant.now()` 인자)로 비교한다 → 만료 시험이 Red 인지 본다. 같은 기계라 Green 일 수 있다 — 결과를 사실로 적는다(해석 29).
  - 발급의 지우기를 뺀다 → 「열 번 발급해도 행은 하나」 Red.
  - 갱신 0행에 롤백하지 않는다 → 「소모되지 않는다」 Red.
  - 원문을 `token_hash` 에 넣는다 → T6 시험 Red.
- [ ] **Step 6: 멈추고 보고하는 조건** — V11 번호가 이미 쓰였다. 기동 점검이 enum·DB 불일치로 멈춘다. 이때 시험을 고치지 않는다.
- [ ] **Step 7: 커밋** `재설정 1: V11 재설정 토큰 표·user.reset_password(권한 20), 토큰 발급·읽기·소모 함수`

### Task 2: 사용자 주소의 서버 판정 `EmailCheck` — 관리자 생성·A-205 발신 주소 (스펙 6.12 서버 판정·M-7, 해석 3·5, 20절 12·24, ③)

**Files:**
- Create: `src/back/src/main/java/dev/ondolithj/shared/EmailCheck.java`, `src/back/src/test/java/dev/ondolithj/shared/EmailCheckTest.java`
- Modify: `admin/UsersController.java`(생성의 이메일 검사), `mail/MailController.java`(발신 주소 검사), `mail/SmtpTransport.java`(`envelopeSafe` 이동), `docs/decisions.md`(Step 0)
- Modify(시험): `admin/UsersApiTest.java`

**Interfaces:**
- Produces: `@Component public class EmailCheck`(생성자 `(jakarta.validation.Validator validator)`)
  - `public Optional<String> error(String raw)` — 해석 3 의 차례. `strip()` 한 값으로 본다.
    - null·빈 값 → 「필수입니다」
    - 254자 초과 → 「254자 이하」
    - `\p{Cc}` → 「이메일 형식이 아닙니다」
    - `!envelopeSafe` → 「이메일 형식이 아닙니다」(Ruling 후보)
    - `@Email` 판정(Hibernate Validator, 관리자 생성이 쓰던 것과 같다 — 작은 레코드에 `@Email` 을 달고 `validator.validateValue`) → 「이메일 형식이 아닙니다」
  - `public static String normalize(String raw)` — `raw.strip().toLowerCase(Locale.ROOT)`.
  - `public static boolean envelopeSafe(String address)` — `SmtpTransport.envelopeSafe` 를 본문·주석(`ponytail:` 포함) 그대로 옮긴다. `SmtpTransport.send` 는 이것을 부른다.
- `UsersController.create`
  - `@Valid` 와 `CreateUser.email` 의 `@NotBlank`·`@Email`·`@Size` 를 지운다.
  - superuser 검사 뒤의 칸 검사에 `emailCheck.error(req.email())` 를 `errors.put("email", …)` 로 더한다. 저장은 `EmailCheck.normalize(req.email())` 다.
  - 칸 오류는 한 번의 422 에 모인다(지금처럼 `FieldErrors`).
  - **부수 변화(검토 M-13)**: `@Valid` 는 처리기 앞에서 돌았으므로 지금은 비-superuser + 틀린 이메일이 422 다. 칸 검사가 처리기 안 superuser 검사 뒤로 옮겨 가면 같은 요청이 **403 「지금은 관리자만 계정을 만들 수 있습니다」 + `user.denied user.create superuser_only` 행**이 된다. Task 15(Q21 해제)가 superuser 검사를 지우면 다시 422 다. 그 사이 몇 Task 동안의 동작이고 화면은 비-superuser 에게 이 폼을 열어 두지 않는다(링크는 열려 있어도 1-B2 부터 403 이었다).
- `MailController`
  - 비어 있지 않은 발신 주소는 `emailCheck.error(from)` 의 문구다.
  - `MailInput.from` 의 `@Email` 과 이 변경으로 쓰지 않게 된 `Validator` 주입을 지운다(내가 만든 고아만 지운다).

- [ ] **Step 0: 근거 행을 먼저 적는다**(이 저장소의 「먼저 적고 바꾼다」)
  - `docs/decisions.md` 「Phase 1-E 결정」 → 「머지된 동작을 바꾸는 스펙 변경」 표의 「관리자 생성의 이메일 검사」 행에 한 줄을 보탠다.
  - 보탤 내용: 「→ 1-E2 계획 해석 3: **스펙 6.12 끝 문장(ASCII 만 받는 규칙은 고르지 않았다)을 뒤집는다.** 제어 문자 뒤에 봉투 안전(출력 가능한 ASCII, 1-E1 I-1) 판정을 더해 비 ASCII 주소는 422 다. Ruling 후보, 사용자 확인 전」. A-205 발신 주소가 같은 판정을 쓴다는 것도 그 줄에 적는다.
  - 이 문서 변경을 Task 의 커밋에 함께 넣는다.
- [ ] **Step 1: 실패하는 시험**
  - `EmailCheckTest`(단위. 검증기는 Hibernate Validator 를 `ParameterMessageInterpolator` 로 만든다 — EL 없이. 부트스트랩이 안 되면 컨텍스트의 빈으로 바꾸고 적는다)
    - `판정_차례와_문구`(표)
      - 통과: `someone@ondolith.test`, `" someone@ondolith.test "`, `"　someone@ondolith.test　"`, `a+b@ondolith.test`
      - 「필수입니다」: null, `""`, `"   "`
      - 「254자 이하」: 형식이 맞는 255자
      - 「이메일 형식이 아닙니다」
        - 제어 문자: `"a\r\nb@ondolith.test"`, `"a\tb@ondolith.test"`, `"a\u0000b@ondolith.test"`, `"a\u0085b@ondolith.test"`, `"a@ondolith.test\r\nBcc: someone@example.test"`
        - 봉투 안전(Ruling): `" someone@ondolith.test"`, `"﻿someone@ondolith.test"`, `"š@ondolith.test"`, `"a b@ondolith.test"`, `"a@š.test"`
        - 형식: `"a b@ondolith.test"`, `not-an-email`
    - `Java_strip_은_U3000_은_빼고_NBSP_와_BOM_은_남긴다`(20절 12 의 사실): `"　a@ondolith.test".strip()` 은 빠지고 NBSP·BOM 은 남는다. 단언으로 적고 결과를 Task 23 이 옮긴다.
    - `정규화는_strip_뒤_소문자`: `" A@Ondolith.test "` → `a@ondolith.test`.
  - `UsersApiTest.생성_이메일에_CR_LF_탭_C1_U2028_NBSP_가_있으면_422_이고_행이_늘지_않는다`
    - 위 「형식」 벡터 가운데 제어·봉투 여섯을 생성 본문에 넣는다(지금 본문 꼴 — 비밀번호 포함, admin 요청자).
    - 각각 422 `errors.email` 이고 `users` 행 수가 그대로다.
  - 기존 `이메일은_설치와_같은_검사`(null·빈 값·형식·255자)와 `MailApiTest` 의 발신 주소 시험들은 바뀌지 않고 통과해야 한다.
- [ ] **Step 2: Red** — `-Dtest='EmailCheckTest,UsersApiTest'`. Expected: `EmailCheck` 가 없어 컴파일 실패. 껍데기면 표가 실패하고, 생성 시험은 C1·U+2028·NBSP 줄이 201 로 실패한다(`@Email` 이 로컬 부분에서 통과시킨다 — 1-E1 20절 24).
- [ ] **Step 3: 구현** → **Step 4: Green** — `-Dtest='EmailCheckTest,UsersApiTest,MailApiTest,SmtpTransportTest'`, 그 뒤 백엔드 전체. Expected: 실패 0.
  - 부수 변화 대조(검토 M-13): 비-superuser 가 틀린 이메일로 생성하는 기존 시험이 있는지 `grep` 으로 본다.
    - 계획을 쓰며 확인한 것: `UsersApiTest:325` 「비superuser_가_user_create_를_받아도…」는 **맞는** 이메일이라 403·행 하나 그대로다. 이메일 칸 시험(「이메일은_설치와_같은_검사」·새 시험)은 admin 요청자라 422 그대로다.
    - 그 밖의 시험이 이 부수 변화로 기대가 바뀌면 멈추고 보고한다(이 계획이 센 바뀌는 시험이 아니다).
    - 결과(바뀌는 시험 0 또는 그 목록)를 스크래치에 적는다 — Task 23 이 옮긴다.
- [ ] **Step 5: 변이**(하나씩, 결과를 스크래치에 적는다 — Task 23 이 옮긴다)
  - 봉투 안전을 뺀다 → `š`·U+2028·NBSP·BOM 줄 Red.
  - `\p{Cc}` 만 뺀다 → **Green 일 것**(봉투 안전이 같은 벡터를 잡는다). 실제 결과를 사실로 적는다(20절 24 「명시 검사가 실제로 무엇을 잡는지」).
  - 둘 다 뺀다 → C1·탭 줄의 결과를 적는다(`@Email` 이 무엇을 거르는지의 사실).
  - `strip` 을 뺀다 → 앞뒤 공백 줄 Red.
- [ ] **Step 6: 멈추고 보고하는 조건** — `MailApiTest` 의 발신 주소 시험이 문구·차례 때문에 깨진다(해석 5 가 예상하지 않은 단언). 이때 시험을 고치지 않는다.
- [ ] **Step 7: 커밋** `재설정 2: 사용자 주소의 서버 판정 하나(strip·필수·254·제어 문자·봉투 안전·@Email) — 관리자 생성·A-205 발신 주소`

### Task 3: 빈 해시 계정(T3)·인코더 빈 (스펙 6.10, E2-9·E2-2 의 재인증·P-109 절반, 20절 11·26, 해석 14·15·33)

**Files:**
- Modify: `auth/AuthConfig.java`, `auth/LoginUser.java`, `auth/MeController.java`(인코더 주입)
- Create(시험): `src/back/src/test/java/dev/ondolithj/auth/CountingEncoder.java`, `src/back/src/test/java/dev/ondolithj/auth/EmptyHashTest.java`
- Modify(시험): `auth/LoginTest.java`

**Interfaces:**
- Produces
  - `AuthConfig`
    - `@Bean PasswordEncoder passwordEncoder()` = `new BCryptPasswordEncoder()`.
    - `static String standIn(PasswordEncoder encoder)` — 32바이트 `SecureRandom` 의 base64 를 인코딩해 돌려준다. 난수 원문은 이 함수의 지역 변수에서만 산다(해석 33).
    - `@Bean AuthenticationManager loginAuthentication(JdbcClient jdbc, PasswordEncoder encoder)` — 기동 때 한 번 `standIn(encoder)` 를 부르고, 계정 질의의 행을 `LoginUser.of(…, standIn)` 으로 만든다.
    - `static AuthenticationManager manager(UserDetailsService users, PasswordEncoder encoder)` — `DaoAuthenticationProvider(users)` + `setPasswordEncoder(encoder)` + `ProviderManager`. 빈과 단위 시험이 함께 부른다.
  - `LoginUser`
    - 생성자가 `credentialsNonExpired` 를 받는다(`User` 의 7인자 생성자).
    - `static LoginUser of(UUID id, String email, String passwordHash, Instant validFrom, String standIn)` — 해시가 빈 문자열이면 `standIn` 을 넘기고 `credentialsNonExpired = false` 다. 아니면 지금과 같다.
  - `MeController` 의 `new BCryptPasswordEncoder()` 필드를 생성자 주입 `PasswordEncoder` 로 바꾼다(6.10 「처리기가 함께 쓴다」).
- Produces(시험): `public final class CountingEncoder implements PasswordEncoder` — 실제 `BCryptPasswordEncoder` 에 위임한다.
  - `int encodes()`
  - `int bcryptMatches()` — `matches` 가운데 `$2` 로 시작하는 해시가 넘어온 호출(I-1)
  - `List<String> encodedRaw()` — `encode` 에 넘어온 원문(시험 메모리에만)
  - `void reset()`
  - 1-E3 가입 시험(T2)이 `encodes` 를 쓴다.

- [ ] **Step 1: 실패하는 시험**
  - `EmptyHashTest`(단위)
    - 준비
      - `CountingEncoder enc`. `standIn = enc.encode("stand-in-원문-시험")` — 시험만 원문을 안다.
      - `UserDetailsService`: `empty@ondolith.test` → `LoginUser.of(…, "", …, standIn)`, `set@ondolith.test` → BCrypt(`AuthFixture.PASSWORD`) 계정, 나머지 → `UsernameNotFoundException`.
      - `m = AuthConfig.manager(users, enc)`.
    - `빈_해시_없는_계정_틀린_비밀번호는_각각_BCrypt_모양_해시로_한_번_대조한다`(E2-9, I-1)
      - 셋 각각 `reset()` 뒤 틀린 비밀번호 `wrong-pass-0000` 으로 `authenticate` → `AuthenticationException`.
      - 셋 모두 `bcryptMatches() == 1` 이다.
    - `빈_해시_계정은_기동_더미의_원문을_맞혀도_자격증명_만료로_실패한다`(층 2): `empty@` 에 `"stand-in-원문-시험"` → `CredentialsExpiredException`.
    - `기동_더미는_부를_때마다_다른_32바이트_난수로_만든다`(층 1, 해석 33): `AuthConfig.standIn(enc)` 두 번 → `encodedRaw()` 의 두 원문이 다르고, 각각 base64 로 풀면 32바이트이며, `userNotFoundPassword`·`""` 가 아니다. 돌려준 값은 `$2` 로 시작한다.
  - `LoginTest.빈_해시_계정은_빈_문자열_userNotFoundPassword_아무_10자로_로그인_재인증_P109_가_모두_실패하고_BCrypt_경고가_없다(CapturedOutput out)`(E2-2·E2-9 의 HTTP 짝, 해석 14·15)
    - operator 계정을 만들고 로그인한다(세션). `UPDATE users SET password_hash = '' WHERE id = ?`(기준 시각은 그대로 — 세션이 산다).
    - 로그인: `""`·`userNotFoundPassword`·`any-ten-chars-1` → 셋 다 401.
    - 재인증
      - `userNotFoundPassword`·`any-ten-chars-1` → 403, `type` `urn:ondolithj:problem:reauth-required`
      - `""` → 422 「필수입니다」(`@NotEmpty` — 대조·버킷 앞, 검토 I-2)
    - P-109
      - `current_password` 가 `userNotFoundPassword`·`any-ten-chars-1` → 422 「현재 비밀번호가 올바르지 않습니다」
      - `""` → 422 「필수입니다」(칸 검사, 버킷을 쓰지 않는다)
    - 버킷 셈: `reauth:<id>` 는 재인증 둘 + P-109 둘 = 4회로 한도(5) 안이다.
    - `out` 에 「Encoded password does not look like BCrypt」가 없다.
- [ ] **Step 2: Red** — `-Dtest='EmptyHashTest,LoginTest'`. Expected
  - `LoginUser.of`·`AuthConfig.manager`·`AuthConfig.standIn` 이 없어 컴파일 실패.
  - 껍데기(`of` 가 해시를 그대로 넘김)면 `empty@` 의 `bcryptMatches` 가 0 이라 첫 시험이 Red(옳은 이유 — I-1)이고, 둘째는 `BadCredentialsException` 이라 Red.
  - `LoginTest` 의 새 시험은 **고치기 전에도 Green** 이다(빈 해시는 경고 없이 `false` — I-1). 이 시험의 Red 는 Step 5 의 셋째 변이로 본다.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령, 그 뒤 백엔드 전체(인코더 빈이 다른 곳의 주입·자동 구성을 바꾸지 않는지). Expected: 실패 0.
- [ ] **Step 5: 변이**(하나씩 — 두 겹이라 한 겹만 빼면 HTTP 시험은 Green 이다. 결과를 사실로 적는다, 해석 33)
  - 층 1 만: `standIn` 을 `encoder.encode("userNotFoundPassword")` 로 고정 → `기동_더미는…` Red. `LoginTest` 는 Green(층 2 가 자격증명 만료로 막는다).
  - 층 2 만: `credentialsNonExpired` 를 참으로 → `빈_해시_계정은_기동_더미의…` Red. `LoginTest` 는 Green(원문이 난수라 맞힐 수 없다).
  - 둘 다: 고정 + 참 → `LoginTest` 의 `userNotFoundPassword` 줄이 204 로 Red(13.2 의 옳은 이유).
  - `standIn` 을 BCrypt 모양이 아닌 값(`"x"`)으로 → `LoginTest` 의 경고 줄 Red, 단위 첫 시험 Red.
- [ ] **Step 6: 멈추고 보고하는 조건**(20절 11·26)
  - `DaoAuthenticationProvider` 가 `credentialsNonExpired = false` 를 대조 **앞**(pre-check)에서 거절해 빈 해시 계정의 `bcryptMatches` 가 0 이다.
  - 없는 계정의 셈이 1 이 아니다(`userNotFoundPassword` 준비 방식이 다르다).
  - 이때 단언을 바꾸지 않는다.
- [ ] **Step 7: 커밋** `재설정 3: 빈 해시 계정은 기동 난수 BCrypt 로 대조하고 자격증명 만료로 거절(T3), 인코더 빈 하나`

### Task 4: 전송 — 받아진 메일은 `sent` (해석 1·①, 스펙 5.1 교환 마감·6.3 재시도)

**Files:**
- Modify: `mail/SmtpTransport.java`, `docs/decisions.md`(Step 0)
- Modify(시험): `mail/SmtpTransportTest.java`, `mail/FakeSmtp.java`(각본 하나)

**Interfaces:**
- Produces
  - `SmtpTransport.send` 는 `sendMessage` 가 돌아온 뒤의 예외(QUIT·`close()`)와 마감을 `Result(true, null, null)` 로 다룬다(지역 플래그 하나). 그 자리에 `ponytail:` 주석: 2xx 가 닿지 않은 경우의 재시도 중복(해석 1).
  - `FakeSmtp.Script silentQuit()` — `QUIT` 을 기록하고 답하지 않은 채 연결이 닫힐 때까지 읽는다.

- [ ] **Step 0: 근거 행을 먼저 적는다**
  - `docs/decisions.md` 「머지된 동작을 바꾸는 스펙 변경」 표에 행 하나를 더한다.
    - 바뀌는 것: SMTP 전송 결과(1-E1)
    - 지금: DATA 끝 2xx 뒤 QUIT 실패·교환 마감이면 `timeout`
    - 1-E2 뒤: `sent` — A-205 시험 발송도 같다
    - PR: 1-E2
    - 조건: 「계획 해석 1, Ruling 후보, 사용자 확인 전」
  - 이 문서 변경을 Task 의 커밋에 함께 넣는다.
- [ ] **Step 1: 실패하는 시험** — `SmtpTransportTest.메일이_받아진_뒤_QUIT_에_답하지_않아도_sent_이고_한_통이다`
  - 가짜는 `silentQuit()` 이다. 두 줄을 본다.
    - 조작 시한 먼저: 생성자 io 1초·마감 5초
    - 교환 마감 먼저: io 5초·마감 1초
  - 둘 다 `sent=true` 이고, 가짜의 `await(to)` 가 한 통을 준다. 그 뒤 같은 주소로 더 오지 않는다(받은 통 수 1).
  - 기존 「DATA_뒤_한_바이트씩_흘리면_교환_마감에서_끊고_timeout」은 그대로 `timeout` 이다.
- [ ] **Step 2: Red** — `-Dtest=SmtpTransportTest`. Expected: 새 시험의 두 줄이 `sent=false`·`timeout` 으로 실패한다(옳은 이유 — 1-E1 기록). 처음부터 Green 이면(라이브러리 `close()` 가 QUIT 실패를 삼킨다) 그 사실을 적고, 구현을 바꾸지 않은 채 시험을 회귀 방지로 남긴다. 그다음 해석 1 의 결과 줄과 Step 0 의 행을 「바꿀 필요 없음」으로 고쳐 보고한다.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령, 그 뒤 `-Dtest=MailApiTest`(시험 발송이 같은 함수를 쓴다). Expected: 실패 0.
- [ ] **Step 5: 변이** — 플래그를 지운다 → 새 시험 두 줄 Red. 되돌린 뒤 흘리기 시험이 그대로 `timeout` 인지 본다.
- [ ] **Step 6: 커밋** `재설정 4: SMTP 전송 — DATA 끝의 2xx 뒤 QUIT·마감 실패는 sent(재시도 중복 방지)`

### Task 5: 가짜 SMTP 공개·「인사 전 멈춤」과 system 행 기록기 (스펙 13.1·3.6, 해석 11, ⑤의 앞 절반, 검토 M-15)

**Files:**
- Modify: `shared/OperationLog.java`(`recordSystem`, `Action.MAIL_FAILED`)
- Modify(시험): `mail/FakeSmtp.java`(공개·각본·도우미), `mail/SmtpTransportTest.java`, `shared/OperationLogTest.java`

**Interfaces:**
- Produces
  - `OperationLog`
    - `Action.MAIL_FAILED("mail.failed", "user")`
    - `public void recordSystem(Action action, String targetId, String summary)` — `actor_user_id` NULL, `actor_email` `''`, `ip` NULL. 실패해도 던지지 않는 기존 꼴이다.
- Produces(시험): `FakeSmtp`
  - 해석 11 의 공개
  - `Script holdGreeting()` — 220 을 보내기 전에 래치를 기다린다
  - `void release()` — 래치를 푼다. `close()` 도 먼저 부른다(2초 안 스레드 종료 규칙과 맞춘다)
  - `Received.message()·text()·firstLink()`

- [ ] **Step 1: 실패하는 시험**
  - `OperationLogTest.system_행은_주체_NULL_이메일_빈_값_IP_NULL`: `recordSystem(MAIL_FAILED, id, "account_created rejected 550")` → 그 행의 다섯 칸.
  - `SmtpTransportTest.인사_전_멈춤이면_풀기_전에는_받지_못하고_풀면_받는다`
    - `holdGreeting()` 가짜에 다른 스레드에서 보낸다(io 10초).
    - `connections()` 가 1이 될 때까지 상한 있게 기다린 뒤, `await(to, 1초)` 가 실패한다(아직 수신 없음).
    - `release()` 뒤 `await(to)` 가 메일을 주고, 그 `Received.text()` 와 `firstLink()` 가 보낸 본문·첫 `http` 줄과 같다.
- [ ] **Step 2: Red** — `-Dtest='SmtpTransportTest,OperationLogTest'`. Expected: `recordSystem`·`holdGreeting` 이 없어 컴파일 실패.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령, 그 뒤 `mail` 패키지 시험 넷(`MailApiTest`·`SmtpTransportTest`·`MailSettingsTest`·`MailLinksTest`). Expected: 실패 0.
- [ ] **Step 5: 변이** — 멈춤이 220 을 늦추지 않게 한다 → 새 시험의 「아직 수신 없음」 줄 Red. 되돌린다.
- [ ] **Step 6: 커밋** `재설정 5: 가짜 SMTP 를 공개하고 인사 전 멈춤·디코딩 도우미, 작업 로그의 system 행`

### Task 6: 발송 큐 `MailQueue`·재시도·`mail.failed`·`dropped` (스펙 6.3·3.6·13.1 장벽, E2-10, T13·T24, N-14·N-22, 해석 2·6·7·8·25, ⑤)

**Files:**
- Create: `src/back/src/main/java/dev/ondolithj/mail/MailQueue.java`, `src/back/src/test/java/dev/ondolithj/mail/MailQueueTest.java`
- Modify: `mail/MailSettings.java`(`configured()`)
- Modify(시험): `auth/AuthFixture.java`(`drainMail`)

**Interfaces:**
- Consumes: Task 5 의 `recordSystem`·`Action.MAIL_FAILED`·`FakeSmtp`(공개·멈춤).
- Produces
  - `MailSettings.configured()` — 해석 24.
  - `@Component public class MailQueue`(`Executor` 를 구현하지 않는다 — 해석 6)
    - `public enum Kind { PASSWORD_RESET("password_reset", false), PASSWORD_RESET_FORCED("password_reset_forced", true), ACCOUNT_CREATED("account_created", true); public String key(); public boolean recordsDrop(); }` — 요약·로그의 종류 낱말은 늘 `key()` 다(enum 이름이 아니다, 검토 M-1).
    - `public record Letter(UUID userId, String to, String subject, String body)` — `toString()` 은 `userId` 만 보인다(주소·본문 가림, 5.2).
    - 생성자 `(SmtpTransport transport, MailSettings settings, Seal seal, OperationLog log, @Value("${ondolithj.mail.retry-delays:1s,2s}") Duration[] retryDelays, @Value("${ondolithj.mail.queue-capacity:100}") int capacity, @Value("${ondolithj.mail.exchange-timeout:30s}") Duration exchangeTimeout)`
      - 실행기는 비공개 `ThreadPoolExecutor(1, 1, …, new ArrayBlockingQueue<>(capacity), Thread.ofPlatform().daemon().name("mail-sender").factory())` 이고 기본 거부 정책이다.
      - 쉼표 변환이 안 되면 `String` 을 받아 나눈다. 고른 것을 적는다.
    - `public void enqueue(Kind kind, UUID target, Function<String, Optional<Letter>> letter)` — 인자는 사이트 이름(행이 없으면 빈 값)이다. 일감 차례(해석 7):
      1. `values = settings.read()`, `config = MailSettings.config(values, seal)`
      2. `config` 가 비면 ERROR 한 줄(시도 0, `other`). `target` 이 있으면 `recordSystem(MAIL_FAILED, target, kind.key() + " other")`. 편지 함수를 부르지 않고 끝.
      3. `letter.apply(values.getOrDefault("site.name", ""))` → 비면 끝
      4. 시도 `retryDelays.length + 1` 번 — 성공이면 끝, 실패면 다음 대기를 일감 안에서 잔다. 인터럽트면 행 없이 끝(해석 8).
      5. 마지막 실패면 ERROR 한 줄 + `recordSystem(MAIL_FAILED, userId, kind.key() + " " + 분류 [+ " " + 코드])`
      - 일감 전체를 `RuntimeException` 으로 감싸 ERROR 「메일 일감이 실패했습니다」 한 줄(해석 8).
      - **넘침**(`RejectedExecutionException`): WARN 한 줄(`kind.key()` 만). `kind.recordsDrop()` 이고 `target` 이 있으면 `recordSystem(MAIL_FAILED, target, kind.key() + " dropped")`. 응답에 영향이 없다(던지지 않는다).
    - `@PreDestroy void stop()` — 해석 8.
- Produces(시험): `AuthFixture.drainMail()` — 해석 6. 60초 안에 래치가 풀리지 않으면 「메일 큐가 비지 않았습니다」로 실패. **전제: 메일 설정이 있을 때만 부른다**(설정 판정이 편지 함수보다 먼저다 — 해석 7).

- [ ] **Step 1: 실패하는 시험** — `MailQueueTest`
  - 고정물: `AuthFixture().start(false, "--ondolithj.mail.retry-delays=50ms,50ms", "--ondolithj.mail.connect-timeout=2s", "--ondolithj.mail.io-timeout=10s", "--ondolithj.mail.exchange-timeout=10s")` — 큐 상한은 기본(100)이다(해석 25).
  - 받기 가짜 하나 + `f.mail(port)`. 각본이 필요한 시험은 자기 가짜로 `f.mail` 을 바꾸고, `@BeforeEach` 에서 돌려놓는다. 받는 주소는 시험마다 고유한 `…@ondolith.test` 다. 편지는 시험이 `new Letter(…)` 로 만든다.
  - `일감은_받는_주소로_한_통_가고_실패가_없으면_행이_없다`: 장벽 뒤 가짜 수신 1, 그 계정의 `mail.failed` 0.
  - `세_번_시도_뒤_mail_failed_system_행_하나_주소와_서버_문장_없음(CapturedOutput out)`(E2-10)
    - 각본 RCPT `550 5.1.1 <someone@example.test>: Recipient address rejected`, `ACCOUNT_CREATED`.
    - 장벽 뒤 가짜 연결 증분 3, 행 하나(system 다섯 칸, `target_id` = id, 요약 `account_created rejected 550`).
    - `out` 의 ERROR 줄 하나(종류 `account_created`·시도 3·분류·코드), `out` 에 받는 주소·`someone@example.test`·`Recipient address rejected` 가 없다.
  - `큐가_넘치면_생성과_강제_재설정은_mail_failed_dropped_행_하나_재설정_요청은_행이_없다(CapturedOutput out)`(E2-10, I-2, 해석 25)
    - 같은 DB 로 **둘째 운영 컨텍스트**를 `--ondolithj.mail.queue-capacity=1` 로 띄우고, 그 컨텍스트의 `MailQueue` 빈을 쓴다. 멈춤 가짜로 `f.mail` 을 바꾼다.
    - 차례
      1. 일감 A 를 넣는다.
      2. `connections() == 1` 을 기다린다.
      3. 일감 B(대기)를 넣는다.
      4. 넘치는 C=`ACCOUNT_CREATED`(대상 X)·D=`PASSWORD_RESET_FORCED`(대상 Y)·E=`PASSWORD_RESET`(대상 null)를 넣는다.
    - 넣은 직후: X·Y 에 `<종류> dropped` 행 하나씩이고 E 는 행이 없다. WARN 줄이 셋이고 종류 낱말만 있다(주소 없음).
    - `release()` → A·B 수신을 `await` 로 기다린다 → 둘째 컨텍스트를 닫는다.
  - `보낼_때_메일_설정이_없으면_편지를_만들지_않고_관리자_종류만_other_행`(해석 7, 검토 M-2)
    - `mail.%` 행을 지운다(`finally` 에서 `f.mail` 로 돌린다).
    - 편지 함수의 호출 수를 세는 일감 둘을 **익명 먼저** 넣는다: `PASSWORD_RESET`(대상 null) → `ACCOUNT_CREATED`(대상 X).
    - 장벽을 쓰지 않는다(설정이 없으면 장벽이 서지 않는다 — 해석 6). X 의 `account_created other` 행이 생길 때까지 상한 있게(10초) 기다린다. FIFO 라 그때 앞선 익명 일감도 이미 돌았다.
    - 단언: 두 함수 모두 호출 0, 연결 증분 0, X 에 행 하나, 익명 일감은 행이 없다.
  - `일감이_던져도_다음_일감은_보내고_스택과_주소가_출력되지_않는다(CapturedOutput out)`(Review Focus 5)
    - 편지 함수가 `IllegalStateException("throwing-" + 주소)` 를 던지는 일감, 이어 보통 일감.
    - 장벽 뒤 둘째가 수신된다. `out` 에 「메일 일감이 실패했습니다」 한 줄이 있고 `throwing-`·`at dev.ondolithj` 가 없다.
  - `Boot_applicationTaskExecutor_빈이_남는다`(Review Focus 2): `f.ctx.containsBean("applicationTaskExecutor")` 참.
  - `컨텍스트를_닫으면_대기_일감을_버리고_교환_마감_안에_끝난다`(20절 17)
    - 같은 DB 로 둘째 운영 컨텍스트를 `--ondolithj.mail.exchange-timeout=2s` 로 띄운다(`MailSettingsTest` 의 둘째 컨텍스트 꼴).
    - 멈춤 가짜에 일감 셋을 넣고 `close()` 가 5초 안에 끝난다(`assertTimeoutPreemptively`). 가짜 연결은 1이다.
  - `Letter_의_toString_은_주소와_본문을_가린다`(단위)
- [ ] **Step 2: Red** — `-Dtest=MailQueueTest`. Expected: `MailQueue`·`configured`·`drainMail` 이 없어 컴파일 실패. 껍데기 `enqueue`(곧바로 한 번 보냄)면 연결 수·행·넘침 시험이 단언에서 실패한다.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령, 그 뒤 백엔드 전체. Expected: 실패 0. 20절 17(종료 동작·데몬)의 결과를 스크래치에 적는다.
- [ ] **Step 5: 변이**(하나씩)
  - `MailQueue implements Executor`(또는 실행기를 `@Bean` 으로 낸다) → `Boot_applicationTaskExecutor…` Red.
  - 넘침에 `recordsDrop` 을 보지 않고 모두 쓴다 → 넘침 시험의 E 줄 Red. 아예 쓰지 않는다 → C·D 줄 Red.
  - 설정 판정을 편지 함수 뒤로 → 설정 없음 시험의 호출 수 줄 Red.
  - 요약에 `kind.name()` 을 쓴다 → 요약 줄 Red.
  - 대기를 일감 밖(예약 실행)으로 → 장벽 뒤 연결 수가 3 이 아니라 Red.
  - 실패 행 요약에 `Result.toString()` 이나 받는 주소를 싣는다 → Red.
  - 일감 예외를 잡지 않는다 → 「다음 일감」 또는 출력 줄 Red.
- [ ] **Step 6: 멈추고 보고하는 조건**
  - `applicationTaskExecutor` 가 이 앱에서 원래 없다(Boot 가 만들지 않는다) — 해석 6 의 근거가 바뀐다.
  - `holdGreeting` 중 클라이언트가 io 시한 안에 끊겨 멈춤이 서지 않는다.
  - **장벽이 거부되거나 서지 않는다**(`drainMail` 의 래치가 풀리지 않는다). 원인 후보 둘: 일감이 넘침으로 버려졌다(기본 상한 고정물에서 일어나면 해석 25 의 차례가 틀렸다), 메일 설정이 없는 동안 장벽을 넣었다(해석 6 의 규칙 — 그 시험이 `finally` 에서 설정을 돌리지 않았다).
  - 둘째 컨텍스트 종료가 마감을 넘는다(진행 중 한 통이 마감을 무시한다).
  - 이때 단언을 바꾸지 않는다.
- [ ] **Step 7: 커밋** `재설정 6: 메일 발송 큐 — 스레드 하나·큐 상한·세 번 시도·mail.failed system 행·관리자 두 종류 넘침 dropped`

### Task 7: 메일 링크 `MailLinks.link`·메일 문구 3·4·5·「이 사이트」 (스펙 3.2·5.2·8절 3·4·5번·N-12, E2-11 의 문구 절반, T7, ④)

**Files:**
- Modify: `mail/MailLinks.java`, `mail/MailTexts.java`, `account/PasswordReset.java`(`letter`, 생성자에 `MailLinks`)
- Modify(시험): `mail/MailLinksTest.java`, `account/PasswordResetTest.java`
- Create(시험): `src/back/src/test/java/dev/ondolithj/mail/MailTextsTest.java`

**Interfaces:**
- Produces
  - `MailLinks.link(String path, String fragment) → URI` = `new URI(scheme, null, host, port, path, null, fragment)`(3.2). `fragment` 가 null 이면 `#` 이 없다. 요청 객체를 받지 않는다.
  - `MailTexts`
    - `public record Text(String subject, String body)`
    - `static String siteOrDefault(String siteName)` — 빈 값이면 「이 사이트」(N-12).
    - 세 함수 `passwordReset`·`passwordResetForced`·`accountCreated`, 모두 `(String siteName, URI link, URI resetPage, int minutes) → Text` 다.
      - 제목은 기존 `subject(siteName, title)` 이다. 제목 낱말은 8절 표, 본문은 8절 3·4·5번 그대로다.
      - 「30분」 자리는 `minutes` 다. 링크 줄·재설정 줄은 `URI.toString()` 이다.
  - `PasswordReset.letter(MailQueue.Kind kind, UUID userId, String to, String token, String siteName) → MailQueue.Letter`
    - `links.link("/password/new", token)`·`links.link("/password/reset", null)`·`MINUTES` 로 종류의 문구를 고른다.
    - 1-E2 의 편지는 모두 이 함수로 만든다(만료 숫자가 한 곳에서 온다). `to` 는 부르는 쪽이 넘기는 **저장된 주소**다(해석 5).

- [ ] **Step 1: 실패하는 시험**
  - `MailLinksTest.링크는_기준_주소_뒤에_경로와_조각만_붙는다`
    - `https://u@site.ondolith.test/sub/?q=1#x` 에 `link("/password/new", "AbC-_x9")` → `"https://site.ondolith.test/password/new#AbC-_x9"`
    - `http://[::1]:8080/a` 에 `link("/password/reset", null)` → `"http://[::1]:8080/password/reset"`
  - `MailTextsTest`(단위)
    - `토큰_메일_셋은_첫_주소가_토큰_링크이고_그_줄에_혼자다`: 세 함수 각각, 본문에서 `http` 로 시작하는 첫 줄 == `link.toString()` 이고, 그 줄의 앞뒤에 다른 글자가 없다. 둘째 주소 줄 == `resetPage.toString()`.
    - `사이트_이름이_비면_본문은_이_사이트_제목은_머리말_없음`: `""`·null → 본문에 「이 사이트」, 제목이 `[` 로 시작하지 않는다. `시험 사이트` → 제목 `[시험 사이트] 비밀번호 재설정` 등 셋.
    - `만료_분은_인자에서_온다`: `minutes` 17 → 본문에 「17분」, 「30분」 없음.
  - `PasswordResetTest.편지는_종류마다_제목과_토큰_링크와_재설정_주소를_싣는다`: 셋 각각 `to`·`userId` 그대로. 본문의 첫 링크가 `http://site.ondolith.test/password/new#<토큰>`(`AuthFixture` 의 `site.url`)이고 30분이다.
- [ ] **Step 2: Red** — `-Dtest='MailLinksTest,MailTextsTest,PasswordResetTest'`. Expected: 함수가 없어 컴파일 실패.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령. Expected: 실패 0.
- [ ] **Step 5: 변이**(하나씩)
  - `link` 를 문자열 이어 붙이기로 → IPv6·`user@` 줄 Red.
  - 본문에서 토큰 링크 앞에 「: 」를 붙인다 → 「그 줄에 혼자다」 Red.
  - 「30분」을 문구에 박는다 → 「만료_분은_인자에서_온다」 Red.
- [ ] **Step 6: 커밋** `재설정 7: 메일 링크 함수와 재설정·강제 재설정·계정 생성 메일 문구(이 사이트 대체, 만료는 토큰 상수)`

### Task 8: P-104 비밀번호 찾기 API (스펙 6.4·6.5·3.5 `reset-ip`, E2-3·E2-10 의 응답 절반·E2-11 재설정 메일, T1·T2·T7·T10·T13·T24, N-2·N-8, 해석 10·12·24·25·26, M-7)

**Files:**
- Create: `src/back/src/main/java/dev/ondolithj/account/PasswordResetController.java`
- Create(시험): `src/back/src/test/java/dev/ondolithj/account/PasswordResetApiTest.java`, `src/back/src/test/java/dev/ondolithj/account/PasswordResetLimitTest.java`
- Modify: `account/PasswordReset.java`(`issueFor`), `auth/RateLimitProperties.java`(`resetIpPerHour`), `shared/ApiErrors.java`(`tooMany`), `auth/LoginController.java`(`tooMany` 위임), `mail/MailController.java`(사본 지움), `src/front/openapi.json`·`schema.d.ts`(생성)
- Modify(시험): `TestHttp.java`(`post` 헤더 꼴), `auth/RateLimiterTest.java:104`(인자 하나), `OpenApiFileTest.java`, `account/PasswordResetTest.java`

**Interfaces:**
- Produces
  - `RateLimitProperties` 끝에 `@DefaultValue("3") int resetIpPerHour`(`ondolithj.rate-limit.reset-ip-per-hour`).
  - `ApiErrors.tooMany(long retryAfterSeconds) → ResponseEntity<ProblemDetail>`(해석 10).
  - `PasswordReset.issueFor(String email) → Optional<Issued>` — 한 트랜잭션: `SELECT id, email FROM users WHERE email = ? AND is_active FOR SHARE`(해석 26) → 있으면 `issue`.
  - `public record Issued(UUID userId, String email, String token)` — `toString()` 은 `userId` 만.
  - `@RestController class PasswordResetController`(생성자 `(MailSettings settings, MailQueue queue, PasswordReset reset, EmailCheck emails, @Qualifier("hourlyLimiter") RateLimiter hourly, RateLimitProperties limits)`)
    - `record ForgotInput(String email)`
    - `@PublicApi @PostMapping("/api/account/password/forgot") ResponseEntity<?> forgot(@RequestBody ForgotInput in, HttpServletRequest request)` — N-8 차례
      1. `!settings.configured()` → 409(Global Constraints 문구, 토큰·일감 없음)
      2. `hourly.hit("reset-ip:" + ClientIp.of(request), limits.resetIpPerHour())` 거절 → `ApiErrors.tooMany`
      3. `emails.error(in.email())` → 422 `errors.email`
      4. `email = EmailCheck.normalize(…)`
      5. `queue.enqueue(PASSWORD_RESET, null, site -> reset.issueFor(email).map(i -> reset.letter(PASSWORD_RESET, i.userId(), i.email(), i.token(), site)))`
      6. INFO 「재설정 요청」
      7. 204
      - 요청 스레드는 `users` 를 읽지 않는다(T2). `@ApiResponse` 204·400·403·409·422·429.
- Produces(시험): `TestHttp.post(String path, String json, Map<String, String> headers)` — `post` 와 같고 헤더를 더한다(`Host` 는 argLine 의 `allowRestrictedHeaders=host` 로 된다).

- [ ] **Step 1: 실패하는 시험**
  - `PasswordResetTest.issueFor_는_사용자_행을_FOR_SHARE_로_읽는다`(해석 26, 검토 M-3)
    - 시험 연결이 트랜잭션에서 `UPDATE users SET updated_at = now() WHERE id = ?`(행 잠금)를 잡는다.
    - 다른 스레드에서 `issueFor(그 주소)` 를 부르고 `f.awaitLockWaiters(1)` 가 대기자 하나를 본다. 되돌리면 `issueFor` 가 값을 준다.
    - 잠금 없는 `SELECT` 면 대기자가 생기지 않아 Red 다.
  - `PasswordResetApiTest`
    - 고정물
      - `new AuthFixture()` 에 `f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements")`(`SiteThemeApiTest:49-52` 꼴). `start(false, "--ondolithj.rate-limit.reset-ip-per-hour=100000", "--ondolithj.mail.retry-delays=50ms,50ms", "--ondolithj.mail.io-timeout=10s", "--ondolithj.mail.exchange-timeout=10s")` 뒤 `CREATE EXTENSION pg_stat_statements`.
      - 받기 가짜 + `f.mail(port)`, `site.name` = `재설정 사이트`(SQL).
    - `있는_주소_없는_주소_비활성_주소에_같은_204`(E2-3, T1): 세 응답의 상태·본문·`Set-Cookie` 이름 목록이 같다. 장벽 뒤 있는 주소만 수신하고 없는·비활성 주소는 가짜 수신이 없다.
    - `재설정_메일은_text_plain_한_파트_첫_주소가_토큰_링크이고_그_줄_전체가_링크`(E2-11): **디코딩한** 본문(`Received.text()`) 기준.
      - 소문자로 바꾼 content type 이 `text/plain; charset=utf-8` 로 시작하고 Multipart 가 아니다.
      - 제목은 `[재설정 사이트] 비밀번호 재설정` 이다.
      - `firstLink()` 가 `http://site.ondolith.test/password/new#` + 43자이고 그 줄 전체와 같다.
    - `Host_와_X_Forwarded_를_바꿔도_링크는_site_url_로_시작한다`(T7, E2-3): `Host: evil.test`, `X-Forwarded-Host: evil.test`, `X-Forwarded-Proto: http`, `Origin: https://evil.test` → 204, 받은 링크가 `http://site.ondolith.test/` 로 시작하고 `evil` 이 없다.
    - `요청_스레드는_계정을_보지_않는다`(T2, E2-3)
      1. 멈춤 가짜로 바꾼다. 있는 주소 A 의 P-104 → 발송 스레드가 A 를 조회·발급한 뒤 가짜에 접속해 인사에서 멈춘다. **가짜의 `connections()` 가 1이 될 때까지 상한 있게(10초) 기다린 뒤** 다음 단계로 간다 — 그 전에 기준값을 읽으면 A 의 조회가 기준값 뒤에 들어가 맞는 구현이 Red 가 된다.
      2. 기준값 `q0` = `pg_stat_statements` 에서 `users` 를 이메일로 찾는 질의 `calls` 합(`SiteThemeApiTest.queries` 꼴, 패턴 `%from users%where%email%`)을 읽는다.
      3. 있는 주소 B·없는 주소 C 로 P-104 를 보낸다. 두 응답이 같고, `q0` 이 그대로이며, B 의 토큰 행이 0이다.
      4. `release()` 뒤 장벽을 지나면 `calls` 가 2 늘었다(패턴이 맞는 질의를 센다는 증거).
    - `대소문자와_앞뒤_공백이_섞인_주소도_그_계정에_간다`(Review Focus 3): 본문 `"  Reset-Case@Ondolith.test "` → 봉투 RCPT 가 저장된 `reset-case@ondolith.test` 하나다.
    - `메일_설정이_없으면_409_이고_토큰도_일감도_없다`(N-2, E2-3): `mail.%` 행을 지우고 있는 주소·없는 주소 → 같은 409·문구, 토큰 행 0. `f.mail` 로 돌린 뒤 장벽을 지나도 수신이 없다.
    - `P104_와_관리자_생성의_이메일에_CR_LF_탭이_있으면_422_이고_일감이_없다`(M-7, E2-3)
      - P-104 와 관리자 생성(admin, 지금 본문 꼴)에 `"a\r\nb@ondolith.test"`·`"a\tb@ondolith.test"`·`"a@ondolith.test\r\nBcc: someone@example.test"` 를 넣는다.
      - 모두 422 `errors.email` 이고 장벽 뒤 수신이 없다. 생성은 `users` 행 수가 그대로다.
    - `P104_를_되풀이해도_작업_로그_행이_늘지_않는다`(T24, E2-3): **기준값을 읽기 전에 `drainMail()`**(앞 시험의 일감이 남긴 행이 끼지 않게, 검토 M-11) → 있는·없는 주소 각각 다섯 번 → 장벽 뒤 `operation_logs` 전체 건수가 그대로다(이 클래스는 다른 쓰기 처리기를 부르지 않는다).
    - `흐름_뒤_앱_로그에_토큰과_받는_주소가_없다(CapturedOutput out)`(T23): 위 흐름 뒤 `out` 에 받은 토큰·받는 주소가 없고 「재설정 요청」 줄이 있다.
  - `PasswordResetLimitTest`(기본 `reset-ip` 3, `--ondolithj.mail.queue-capacity=1`, 멈춤 가짜)
    - `큐가_넘쳐도_응답이_같고_WARN_한_줄_넷째부터는_있는_주소_없는_주소_모두_429`(E2-3·E2-10, 해석 12·25, 이 파일 안의 `withinOneHour`)
      1. 있는 주소 P-104 첫째 → `connections() == 1` 을 기다린다(실행기에 올라 멈춤).
      2. 둘째(대기)·셋째(넘침 — WARN 「메일 큐가 넘쳐 버렸습니다: 종류 password_reset」 한 줄). 셋 다 같은 204 이고 넘침에 행이 없다.
      3. 넷째(있는 주소)·다섯째(없는 주소)는 429, `Retry-After` 1~3600, 같은 본문이다.
      4. `mail.%` 행을 지우고 한 번 더 → 429 가 아니라 409 다(N-8 — 메일 없음이 버킷보다 먼저). `f.mail` 로 돌린다.
      5. `release()` → 첫째·둘째의 수신을 먼저 기다린다 → 장벽.
  - `OpenApiFileTest`: `"/api/account/password/forgot"` 를 정렬 자리에.
  - `RateLimiterTest:104`: `(1, 1, 60, 5, 5)` → `(1, 1, 60, 5, 5, 3)`.
- [ ] **Step 2: Red** — `-Dtest='PasswordResetTest,PasswordResetApiTest,PasswordResetLimitTest,OpenApiFileTest'`. Expected: `issueFor`·처리기가 없어 컴파일 실패·404, 경로 목록이 실패한다.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령 + `RateLimiterTest,MailApiTest,LoginTest,MeApiTest,ReauthApiTest`(`tooMany` 이동), `cd src/front && npm run gen:api && npm run typecheck`, 그 뒤 백엔드 전체. Expected: 실패 0.
- [ ] **Step 5: 변이**(하나씩)
  - 처리기에서 계정을 찾아(있을 때만 큐에 넣기) → `요청_스레드는_계정을_보지_않는다` Red.
  - 링크 기준을 요청의 `Host` 로 → Host 시험 Red.
  - 메일 없음 409 를 버킷 뒤로 → 한도 시험의 넷째 단계가 429 로 Red(N-8).
  - 버킷 키를 이메일로 → 한도 시험의 다섯째(없는 주소) 줄 Red.
  - 넘침에서 예외를 다시 던진다 → 셋째 204 가 500 으로 Red.
  - 정규화를 뺀다 → 대소문자 시험 Red.
  - `FOR SHARE` 를 뺀다 → `issueFor_는…` Red.
- [ ] **Step 6: 멈추고 보고하는 조건**
  - `pg_stat_statements` 를 이 이미지에서 올릴 수 없다.
  - `Origin` 헤더가 다른 출처의 POST 를 CORS 로 막는다(Host 시험이 403).
  - 이때 단언을 바꾸지 않는다.
- [ ] **Step 7: 커밋** `재설정 8: P-104 비밀번호 찾기 — 어느 주소에나 같은 204, 계정 조회·발급은 발송 스레드(FOR SHARE), IP 시간당 셋, 429 꼴을 shared 로`

### Task 9: 토큰 옮기기·P-105 재설정 수행 API (스펙 6.6·6.7·6.2.4 P-105 행·3.6, E2-4·E2-5·E2-6, T5·T8·T9·T16·T23·T30, D86 3.1, N-15, 해석 13·27, ⑤의 세션 없는 주체)

**Files:**
- Modify: `account/PasswordResetController.java`, `shared/OperationLog.java`(`record(UUID, String, …)`, `Action.AUTH_PASSWORD_RESET`), `src/front/openapi.json`·`schema.d.ts`(생성)
- Modify(시험): `account/PasswordResetApiTest.java`, `account/PasswordResetLimitTest.java`, `shared/OperationLogTest.java`, `OpenApiFileTest.java`

**Interfaces:**
- Produces
  - `OperationLog`
    - `Action.AUTH_PASSWORD_RESET("auth.password_reset", "user")`
    - `public void record(UUID actorId, String actorEmail, Action action, String targetId, String summary, String ip)` — 지금의 `record(Actor, …)` 는 이것을 부른다(3.6).
  - `PasswordResetController` 생성자에 `PasswordEncoder encoder`, `OperationLog operationLog`, `@Value("${server.servlet.session.cookie.secure:false}") boolean secureCookie` 를 더한다.
    - `record TokenInput(String token)`·`record CompleteInput(String password)` — 둘 다 `toString()` 이 값을 가린다.
    - `@PublicApi @PostMapping("/api/account/password/token") ResponseEntity<?> token(@RequestBody TokenInput in)` — `reset.check(in.token())` 가 있으면 204 + 쿠키, 아니면 400(문구) + 쿠키 지움. 소모하지 않고, 세션을 만들지 않고, 로그를 남기지 않는다.
    - `@PublicApi @PostMapping("/api/account/password/complete") ResponseEntity<?> complete(@CookieValue(name = "ondolithj_reset", required = false) String token, @RequestBody CompleteInput in, HttpServletRequest request)` — 6.7 차례
      1. `check` 가 비면 400 + 지움(BCrypt 를 부르지 않는다)
      2. `Password.error` → 422 `errors.password`(쿠키 남김)
      3. `encoder.encode`
      4. `reset.complete` 가 비면 400 + 지움(형제 토큰까지 지우는 것은 `complete` 몫 — 해석 27)
      5. 지움 + `operationLog.record(done.id(), done.email(), AUTH_PASSWORD_RESET, done.id().toString(), "", ClientIp.of(request))` → 204
      - 본문의 `token`·`email`·`user_id` 는 받지 않는다(고정 레코드).
    - 쿠키는 `ResponseCookie` 로 Global Constraints 의 속성이다. 지움은 같은 속성에 `maxAge(0)`·빈 값이다.

- [ ] **Step 1: 실패하는 시험**
  - `OperationLogTest.세션_없는_주체의_행은_id_와_이메일_스냅샷`
  - `PasswordResetApiTest`(도우미 `token(email)`: P-104 → 장벽 → `firstLink()` 의 조각)
    - `옮기기는_토큰을_쓰지_않는다_두_번_204`(T9, E2-4): 같은 토큰 두 번 204, `used_at` NULL.
    - `쿠키는_HttpOnly_SameSite_Strict_Path_하나_Max_Age_1800_이하`(T30, E2-4): `Set-Cookie` 를 속성별로 나눠 본다. `Secure` 가 없다(이 고정물은 `false`). 400 응답은 같은 이름·경로에 `Max-Age=0` 이다.
    - `재설정_수행은_쿠키에서만_토큰을_읽는다_본문만이면_400`(E2-4): 새 클라이언트가 본문 `{"token": <토큰>, "password": …}` 만 보낸다 → 400, 해시 그대로.
    - `본문의_email_user_id_는_읽지_않는다`: 쿠키는 A 의 토큰, 본문에 B 의 `email`·`user_id` → A 만 바뀐다.
    - `비밀번호_칸_오류_422_뒤에는_쿠키가_남고_고치면_204`(E2-4): `"short"` → 422 `errors.password`, `Set-Cookie` 없음. 이어 맞는 값 → 204.
    - `CSRF_헤더_없이_보내면_세_경로_모두_403_이고_토큰은_소모되지_않는다`(D86 3.1, 검토 I-5)
      - `TestHttp.postRaw`(헤더 없음)로 `forgot`·`token`·`complete`(옮기기로 쿠키를 받아 둔 클라이언트)를 보낸다 → 셋 다 403.
      - 토큰의 `used_at` NULL·해시 그대로다. 장벽 뒤 `forgot` 의 수신이 없다.
      - 같은 클라이언트가 헤더를 붙여 `complete` 를 보내면 204 다.
    - `같은_토큰으로_동시에_두_번_보내면_204_는_하나`(T5, E2-5): 두 클라이언트에 같은 쿠키를 `plant`(경로 `/`)하고 `postAsync` 둘 → 상태 {204, 400}.
    - `형식이_틀린_토큰은_같은_400_같은_문구`(E2-6, 해석 13)
      - 옮기기 본문: 42자·44자·`+`·`/`·`=` 를 섞은 43자·10,000자·`null`·칸 없음
      - P-105 쿠키: 42자·44자·`+`·`=`
      - 모두 400 이고 `detail` 이 Global Constraints 문구다. 500 이 없다.
    - `비활성_계정의_토큰은_무효이고_소모되지_않는다`(E2-5): 받은 뒤 비활성화 → 옮기기 400, P-105(심은 쿠키) 400, `used_at` NULL.
    - `사용자_갱신이_0행이면_400_이고_토큰은_남는다`(E2-5, API 짝)
      - 시험이 SQL 로 `BEFORE UPDATE ON users FOR EACH ROW WHEN (OLD.id = '<id>') EXECUTE FUNCTION …` (`RETURN NULL`) 트리거를 만든다.
      - 옮기기 204 → P-105 400, `used_at` NULL. `finally` 에서 트리거·함수를 지운다.
    - `성공하면_그_계정의_세션은_401_새_비밀번호로_로그인_204_옛_비밀번호_401_세션을_만들지_않는다`(T16, D86 1.4)
      - 로그인한 세션이 있는 계정이 P-105 204 다.
      - 응답에 `SESSION` 쿠키가 없고 `spring_session` 행 수가 그대로다.
      - 옛 세션의 `@SignedIn` 요청(`POST /api/me/display-name`)은 401 이고 `/api/me` 의 `user` 는 null 이다. 새 비밀번호 로그인 204, 옛 비밀번호 401.
      - `auth.password_reset` 한 행(주체 id·이메일, 요약 `''`).
    - `흐름_뒤_앱_로그에_토큰_링크_비밀번호가_없다(CapturedOutput out)`(T23).
  - `PasswordResetLimitTest`(`start(false, "--server.servlet.session.cookie.secure=true", …)` 를 이 클래스 고정물 인자에 더한다)
    - `설치_값이_secure_면_재설정_쿠키에_Secure`: `PasswordReset.issue` 의 토큰으로 옮기기 → `Set-Cookie` 에 `Secure`. 버킷을 쓰지 않는 경로라 한도 시험과 간섭하지 않는다.
    - 이 인자 때문에 한도 시험이 깨지면(예: CSRF 쿠키가 `Secure` 가 되어 `TestHttp` 가 보내지 않는다) 이 시험만 따로 띄운 고정물로 옮기고 그 사실을 적는다.
  - `OpenApiFileTest`: 두 경로를 정렬 자리에.
- [ ] **Step 2: Red** — `-Dtest='PasswordResetApiTest,PasswordResetLimitTest,OperationLogTest,OpenApiFileTest'`. Expected: 두 경로가 없어 404, 오버로드가 없어 컴파일 실패.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령 + `gen:api`·`typecheck`, 그 뒤 백엔드 전체. Expected: 실패 0.
- [ ] **Step 5: 변이**(하나씩)
  - 옮기기가 소모한다 → 「두 번 204」 Red.
  - `Path` 를 `/` 로 → 쿠키 시험 Red.
  - 소모를 `SELECT` 후 `UPDATE` 둘로 → 동시 시험이 흔들리거나 Red 인지 본다(결과를 적는다).
  - 422 에서 쿠키를 지운다 → 422 시험 Red.
  - P-105 가 세션을 만든다(`saveContext`) → 세션 행 줄 Red.
  - 본문의 `token` 을 읽는다 → 「쿠키에서만」 Red.
- [ ] **Step 6: 멈추고 보고하는 조건** — 자바 `CookieManager` 가 `SameSite=Strict`·경로 쿠키를 P-105 에 싣지 않아 흐름이 서지 않는다(시험 도우미가 `plant` 로 우회해야 하는지 판단을 묻는다).
- [ ] **Step 7: 커밋** `재설정 9: 토큰 옮기기(HttpOnly 경로 쿠키, 소모 없음)와 P-105 재설정 수행(원자 소모·형제 토큰 지움·한 트랜잭션·세션 없음), auth.password_reset`

### Task 10: 링크 방식 관리자 생성·메일 없음 409 (스펙 6.9.1·6.9.2 전제 1·5·6.2.4 생성 행, E2-2·E2-1 의 서버 절반·E2-10 의 롤백·E2-11 생성 메일, EQ17·EQ18, T21, 해석 5·14·20·22, Review Focus 1)

**Files:**
- Modify: `admin/UsersController.java`(생성), `account/PasswordReset.java`(`create`), `src/front/openapi.json`·`schema.d.ts`(생성)
- Modify(시험): `admin/UsersApiTest.java`, `auth/ReauthTargetsTest.java`, `admin/RolesApiTest.java:499`

**Interfaces:**
- Produces
  - `PasswordReset.create(String email, String displayName) → NewAccount` — 한 트랜잭션: 6.2.4 링크 생성 행의 `INSERT … password_hash = '', email_verified_at = now() RETURNING id, email` → `issue(id)`. 중복은 `DuplicateKeyException` 이 그대로 나간다.
  - `public record NewAccount(UUID id, String email, String token)` — `email` 은 **저장된 값**(해석 5, 검토 I-4). `toString()` 은 `id` 만.
  - `UsersController.CreateUser(String email, String displayName)` — `password` 칸과 비밀번호를 가리던 `toString` 을 지운다.
  - `create` 차례(6.9.1)
    1. superuser 검사 — 그대로, Task 15 가 지운다
    2. 칸 검사(이메일·표시 이름 → 422)
    3. `!mailSettings.configured()` → 409(1-E2 문구, INSERT 앞)
    4. `n = reset.create(EmailCheck.normalize(email), SiteName.strip(displayName))`, `DuplicateKeyException` → 409 「이미 사용 중인 이메일입니다」
    5. `queue.enqueue(ACCOUNT_CREATED, n.id(), site -> Optional.of(reset.letter(ACCOUNT_CREATED, n.id(), n.email(), n.token(), site)))`
    6. `user.create` 기록(요약 `''`)
    7. 201 `{id}`
  - `UsersController` 의 `BCryptPasswordEncoder` 필드는 이 변경으로 고아가 되어 지운다. `@ApiResponse` 설명을 새 동작으로 고친다(201·409 둘·422 `errors.email`·`errors.display_name`).

- [ ] **Step 1: 실패하는 시험**(바뀌는 기존 시험의 근거: 결정 문서 「머지된 동작을 바꾸는 스펙 변경」의 「관리자 생성」 행)
  - `UsersApiTest`
    - 고정물: 받기 `FakeSmtp` + `f.mail(port)`, `--ondolithj.mail.retry-delays=50ms,50ms`. 도우미 `body(email, displayName, password)` → `body(email, displayName)`(`:99`).
    - `생성은_비밀번호_칸_없이_201_이고_그_주소로_계정_생성_메일이_간다`(E2-11)
      - 장벽 뒤 수신이 있다. 디코딩 본문은 `text/plain; charset=UTF-8` 한 파트이고 제목은 `… 계정이 만들어졌습니다` 다.
      - `firstLink()` 가 토큰 링크이고 그 줄 전체다. DB `password_hash = ''`, `email_verified_at` 이 있다.
    - `생성_응답_작업_로그_앱_로그에_토큰과_링크가_없다(CapturedOutput out)`(전제 1, E2-1): 받은 토큰·링크가 응답 본문·그 계정의 작업 로그 행(`row_to_json`)·`out` 어디에도 없다.
    - `본문의_password_로는_로그인되지_않는다`(E2-2, `:357` 의 본문이 바뀐다): 본문에 `"password": "created-pass-5e8b"` → 201, 그 값으로 로그인 401.
    - `메일_설정이_없으면_409_이고_users_행이_늘지_않는다`(EQ18, E2-2): `mail.%` 행을 지우고 → 409·1-E2 문구, `users` 행 수 그대로, 토큰 행 그대로. `finally` 에서 `f.mail` 로 돌린다(해석 6).
    - `만든_계정은_빈_문자열_userNotFoundPassword_아무_10자로_로그인이_모두_401`(T3, E2-2, 해석 14)
    - `만든_계정은_링크로_정한_비밀번호로_로그인되고_역할이_없다`(`:340` 「만든_계정은_인증됐고_역할이_없고_그_비밀번호로_로그인된다」를 바꾼다): 링크 → 옮기기 → P-105 → 로그인 204, 역할 0, 인증 시각 있음.
    - `롤백된_트랜잭션의_토큰_메일은_장벽_뒤에도_없다`(E2-10)
      - `password_reset_tokens` 에 `CREATE CONSTRAINT TRIGGER … AFTER INSERT … DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION <RAISE>` 를 만든다. 커밋에서 실패한다.
      - 생성 → 500, 장벽 뒤 그 주소 수신 없음, `users` 행 그대로. `finally` 에서 지운다.
    - 바뀌는 기존 시험(본문에서 `password` 를 뺀다)
      - `:304` 「생성은_관리자_201…」, `:352` 「본문의_활성_상태와_역할…」, `:390` 동시 생성, `:404` 표시 이름
      - `:371` 「이메일은_소문자로_저장하고_중복은_대소문자가_달라도_409」: 대문자가 섞인 입력(`Mixed.Case@Ondolith.test`)으로 만들고, 장벽 뒤 받은 메일의 봉투 RCPT 가 **소문자 저장 값 하나**(`mixed.case@ondolith.test`)라는 단언을 더한다(검토 I-4).
      - `:416` 「비밀번호는_10자_이상_72바이트_이하」 → `생성_본문의_password_는_검사하지도_저장하지도_않는다`(3자 `password` 로 201, 해시 `''`)
      - `:438` 「요청_레코드의_toString_은_비밀번호를_가린다」 → `생성_레코드에는_비밀번호_칸이_없다`(`CreateUser.class.getRecordComponents()` 의 이름이 정확히 `email`·`displayName`)
  - `ReauthTargetsTest`
    - `call()` 의 생성 본문에서 `password` 를 뺀다(`:120-121`). `state()` 첫 줄에 `f.drainMail()`(해석 22). 이 고정물은 재시도 대기를 줄이지 않는다.
    - `state_는_발송_큐를_비운_뒤에_센다`(Review Focus 1): 닫힌 포트 설정에서 생성 201 → `state()` → 그 id 의 `mail.failed`(`account_created refused`) 행이 이미 1이다.
  - `RolesApiTest.생성_재인증_부여_흐름_뒤_작업_로그에_비밀번호_세션_토큰이_없다`(`:499`): 받기 가짜와 `f.mail` 을 두고 생성 본문의 `password` 를 뺀다. 비밀 목록의 생성 비밀번호를 받은 메일의 토큰·링크로 바꾼다(13.3).
- [ ] **Step 2: Red** — `-Dtest='UsersApiTest,ReauthTargetsTest,RolesApiTest'`. Expected
  - 새 시험은 메일이 없어(수신 시한 초과) 실패하고, 409 시험은 201 로 실패한다.
  - 바꾼 기존 시험은 서버가 아직 비밀번호를 요구해 422 로 실패한다.
  - `state_는…` 은 생성 메일이 없어 `mail.failed` 0 으로 실패한다.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령 + `gen:api`·`typecheck`, 그 뒤 백엔드 전체. Expected: 실패 0. **E2E 는 돌리지 않는다**(해석 20).
- [ ] **Step 5: 변이**(하나씩)
  - 큐에 넣기를 트랜잭션 안으로 → 롤백 시험 Red.
  - 메일 없음 409 를 INSERT 뒤로 → 409 시험의 행 수 Red.
  - 해시를 본문 비밀번호의 BCrypt 로 → `본문의_password_로는…` Red.
  - 편지의 받는 주소를 요청 본문의 이메일(정규화 전)로 → `:371` 의 RCPT 단언 Red.
  - `state()` 의 장벽을 지운다 → `state_는…` Red.
  - 작업 로그 요약에 토큰을 싣는다 → 토큰 없음 시험 Red.
- [ ] **Step 6: 멈추고 보고하는 조건**
  - 지연 제약 트리거가 커밋에서 던진 예외가 `TransactionTemplate` 밖에서 다른 꼴(예: 404)로 바뀐다.
  - 13.3 밖의 기존 시험이 깨진다(20절 23) — 고치기 전에 멈춘다.
- [ ] **Step 7: 커밋** `재설정 10: 관리자 생성을 링크 방식으로 — 비밀번호 칸 없음·빈 해시·같은 트랜잭션의 토큰·저장된 주소로 메일·메일 없음 409`

### Task 11: 강제 재설정 API `user.reset_password` (스펙 6.8·6.2.4 강제 재설정 행·3.6·3.7, E2-7 의 강제 재설정·E2-11 강제 메일·E2-12, T20, C-3·N-18, R6, 해석 4·16·21)

**Files:**
- Modify: `admin/UsersController.java`, `account/PasswordReset.java`(`force`), `shared/OperationLog.java`(`Action.USER_RESET_PASSWORD`), `src/front/openapi.json`·`schema.d.ts`(생성)
- Create(시험): `src/back/src/test/java/dev/ondolithj/admin/ResetPasswordApiTest.java`
- Modify(시험): `auth/ReauthTargetsTest.java`, `LauncherTest.java`, `OpenApiFileTest.java`

**Interfaces:**
- Produces
  - `Action.USER_RESET_PASSWORD("user.reset_password", "user")`
  - `PasswordReset.force(UUID target, boolean requesterSuperuser) → Optional<Forced>` — 한 트랜잭션(6.2.4)
    1. `UPDATE users u SET password_hash = '', sessions_valid_from = GREATEST(…), updated_at = now() WHERE u.id = ? AND (? OR NOT ` + `ActorQuery.HOLDS_SUPERUSER` + `) RETURNING u.email, u.is_active` — 0행이면 빈 값
    2. `revoke`(늘)
    3. 활성이면 `issue`
  - `public record Forced(String email, boolean active, String token)` — 비활성이면 `token` null. `toString()` 은 `active` 만.
  - `UsersController`
    - `static Optional<String> refusal(Actor actor, UUID target, boolean holder)` — 자기 계정 `"self"`, 그다음 `holder && !actor.superuser()` 면 `"r6"`(해석 16).
    - `refuse(UUID id, Actor actor, Action action, String selfDetail, HttpServletRequest request)` — `refusal` 을 쓴다. 비활성·활성은 지금 문구 「자기 계정에는 이 작업을 할 수 없습니다」를 넘긴다(C-3).
    - `@AdminPermission(Permission.USER_RESET_PASSWORD) @PostMapping("/api/admin/users/{id}/reset-password") ResponseEntity<Void> resetPassword(@PathVariable UUID id, @AuthenticationPrincipal Actor actor, HttpServletRequest request)` — 6.8 차례
      1. `reauth.require`
      2. `refuse(…, 강제 재설정 자기 계정 문구)`
      3. `!mailSettings.configured()` → 409(남기지 않음, 비활성 대상도)
      4. 대상의 저장된 주소(`SELECT email FROM users WHERE id = ?`)가 `!EmailCheck.envelopeSafe` → 409 봉투 문구(남기지 않음, 비활성 대상도 — 해석 4)
      5. `reset.force(id, actor.superuser())` 가 비면 대상이 있으면 `deny(… "r6")`, 없으면 404
      6. 활성이면 `queue.enqueue(PASSWORD_RESET_FORCED, id, site -> Optional.of(reset.letter(…, f.email(), f.token(), site)))`
      7. `user.reset_password` 기록(`mail_queued`·`inactive_no_mail`)
      8. 204
      - R2 는 걸지 않는다. `@ApiResponse` 204·401·403·404·409(메일 없음·주소)·429.
- `ReauthTargetsTest`
  - `TARGETS` 에 `"POST /api/admin/users/{id}/reset-password"`, `call()` 에 그 경로·빈 본문.
  - `state()`
    - 사용자 md5 줄에 `password_hash` 를 잇는다.
    - 줄 하나를 더한다: `password_reset_tokens` 의 `user_id`·`encode(token_hash,'hex')`·`used_at` md5(I-4).

- [ ] **Step 1: 실패하는 시험**
  - `ResetPasswordApiTest`
    - 고정물: 받기 `FakeSmtp` + `f.mail(port)`, `--ondolithj.mail.retry-delays=50ms,50ms`.
    - 시험 역할 `resetter`(`admin.access`·`user.view`·`user.update`·`user.reset_password`)를 SQL 로 만든다(`editor.spec` 의 역할 만들기 꼴). 재인증 창은 `f.reauthAt`.
    - `활성_대상은_204_해시가_비고_세션이_끊기고_재설정_메일이_간다_요약_mail_queued`(E2-7·E2-11)
      - 대상의 다른 세션의 `@SignedIn` 요청(`POST /api/me/display-name`)이 401, 옛 비밀번호 로그인 401(D86 1.18)이다.
      - 장벽 뒤 디코딩 메일: 제목 `… 비밀번호를 다시 정하세요`, 첫 줄 토큰 링크.
      - 받은 메일의 봉투 RCPT 가 대상의 **저장된 주소** 하나다(6.9.2 전제 3 — 링크를 다시 보내는 길은 저장된 주소로만 간다).
      - 행 `user.reset_password mail_queued` 하나.
      - 받은 링크로 P-105 를 마치면 로그인 204 다.
    - `비활성_대상은_204_이고_큐가_비어_있다_재활성화_뒤_옛_링크는_무효`(EQ20, E2-7)
      - 먼저 `PasswordReset.issue` 로 토큰을 받아 둔 뒤 비활성화한다(이 클래스는 `reset-ip` 버킷을 쓰지 않는다. Task 13 의 지우기와 구별하려고 SQL `is_active = false`).
      - 강제 재설정 204, 요약 `inactive_no_mail`, 장벽 뒤 수신 0.
      - SQL 로 재활성화한 뒤 받아 둔 토큰의 옮기기가 400 이다.
    - `강제_재설정_비superuser_가_superuser_보유자를_하면_403_r6_해시_기준_시각_그대로`(R6, E2-7): `resetter` → admin 대상 → 403 「권한이 없습니다」, `user.denied user.reset_password r6`, 해시·`sessions_valid_from` 그대로.
    - `강제_재설정_쓰기는_보유자가_된_대상에_0행이고_해시가_그대로`(E2-7, 함수 — 검토 I-6 로 이름을 단언에 맞췄다): 대상에 admin 을 준 뒤 `reset.force(대상, false)` 가 빈 값이고 해시·기준 시각·토큰 행이 그대로다.
    - `처리기의_R6_판정_뒤_쓰기_전에_admin_을_받으면_403_r6_이고_user_denied_행`(E2-7, HTTP — 검토 I-6)
      - `LastAdminTest` 「처리기가_R6_을_본_뒤에_보유자가_된_대상의_활성화는_403_r6」의 `afterCheck` 꼴을 이 클래스에 둔다.
      - 시험 연결이 `LOCK TABLE users IN SHARE MODE` 를 잡는다. `resetter` 의 요청(`postAsync`)이 처리기의 읽기를 지나 `force` 의 `UPDATE` 에서 멈춘 것을 `f.awaitLockWaiters(1)` 로 본다.
      - 같은 트랜잭션에서 대상에 admin 을 주고 커밋한다.
      - 응답 403 「권한이 없습니다」, `user.denied user.reset_password r6` 행 하나, `user.reset_password` 행 0, 해시 그대로.
    - `처리기_판정_뒤_대상이_지워지면_404_이고_행이_없다`(검토 I-6 의 다른 갈래): 같은 꼴로 잠금 뒤 같은 트랜잭션에서 대상 행을 `DELETE` 하고 커밋한다. 응답 404, 요청자의 행 0.
    - `봉투에_실을_수_없는_주소의_계정은_409_이고_DB_그대로`(해석 4, 주 세션 결정)
      - SQL 로 저장 주소가 `"a b@ondolith.test"` 인 계정(활성 하나·비활성 하나)을 만든다.
      - 각각 409 봉투 문구, 해시·기준 시각·토큰 행 그대로, 작업 로그 행 없음, 장벽 뒤 수신 없음.
    - `자기_계정이면_403_self_DB_그대로`(C-3): 문구가 강제 재설정 자기 계정 문구, 행 `user.reset_password self`.
    - `재인증_창이_닫히면_404_self_R6_보다_재인증_403_이_먼저`(E2-7): 없는 id·자기 계정·R6 대상 각각 `reauth-required` 403, 행 없음.
    - `메일_설정이_없으면_409_이고_DB_그대로_비활성_대상도`(N-2 꼴): 409·문구, 해시·토큰 그대로, 행 없음. `finally` 에서 `f.mail` 로 돌린다(해석 6).
    - `토큰_넣기를_실패시키면_해시가_비워지지_않는다`(E2-7, 한 트랜잭션)
      - SQL `BEFORE INSERT ON password_reset_tokens … RAISE` 트리거 → 500.
      - 해시·`sessions_valid_from` 그대로, 장벽 뒤 수신 0. `finally` 에서 지운다.
    - `운영자는_403_이고_행이_없다`(권한 없음).
  - `ReauthTargetsTest`
    - 위 표 변경. 기존 「대상은_창이_닫히면_재인증_403_이고_DB_가_그대로다」가 새 대상을 돈다.
    - `상태_문자열은_비밀번호_해시나_재설정_토큰이_바뀌면_달라진다`(I-4): SQL 로 해시를 바꾸면, 토큰 행을 넣으면 각각 달라진다.
  - `LauncherTest.어느_API_도_쓰지_않는_권한_WARN_이_없다(CapturedOutput out)`(E2-12): 시험 안에서 `new AuthFixture().start(false)` 를 띄우고 닫는다. `out` 에 「어느 API 도 쓰지 않는 권한」이 없다.
  - `OpenApiFileTest`: 경로 하나.
- [ ] **Step 2: Red** — `-Dtest='ResetPasswordApiTest,ReauthTargetsTest,LauncherTest,OpenApiFileTest'`. Expected: 처리기가 없어 404(권한·재인증 시험), `ReauthTargetsTest` 는 「표의 키가 없다」, WARN 시험은 `user.reset_password` 줄로 실패한다(해석 21 의 옳은 이유).
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령 + `UserStatusTest`(`refuse` 시그니처), `gen:api`·`typecheck`, 그 뒤 백엔드 전체. Expected: 실패 0.
- [ ] **Step 5: 변이**(하나씩)
  - 쓰기 문장의 R6 WHERE 를 뺀다 → 함수 시험과 HTTP 경쟁 시험이 Red.
  - 0행 갈래에서 존재를 보지 않고 늘 404 → HTTP 경쟁 시험 Red. 늘 `r6` → 지워진 대상 시험 Red.
  - 봉투 판정을 뺀다 → 봉투 409 시험이 204 로 Red.
  - 토큰 지우기를 활성 대상에만 → 비활성 시험의 재활성화 줄 Red.
  - 회수와 발급을 두 트랜잭션으로 → 토큰 실패 시험 Red.
  - 메일 없음 409 를 비활성 대상에 건너뛴다 → 409 시험 Red.
  - `state()` 넓히기의 이유(검토 M-7)
    - 처리기 맨 앞, `reauth.require` 앞에 **해시만 비우는** 문장(`UPDATE users SET password_hash = '' WHERE id = ?`)을 넣는다. 넓힌 `state()` 로는 대상 시험이 Red 이고, `password_hash` 줄을 뺀 `state()` 로는 Green 이다 — 기준 시각을 건드리지 않아 옛 줄이 보지 못한다.
    - 토큰만 넣는 문장으로 같은 꼴을 한 번 더 본다(토큰 md5 줄).
    - 되돌린다.
- [ ] **Step 6: 커밋** `재설정 11: A-402 비밀번호 재설정 강제 — 재인증·자기 계정·R6 두 번·메일 없음과 봉투 주소 409, 회수와 발급 한 트랜잭션`

### Task 12: A-402 상세의 `can_reset_password`·`password_set` (스펙 6.8 끝 두 항목, E2-8 의 서버 절반, I-2, 1-C1 M-12 선례, 해석 16)

**Files:**
- Modify: `admin/UsersController.java`(`detail`, `UserDetail`·`UserRow`), `src/front/openapi.json`·`schema.d.ts`(생성)
- Modify(시험): `admin/ResetPasswordApiTest.java`, `admin/UsersApiTest.java`(상세 시험의 칸 목록이 정확히 단언되면)

**Interfaces:**
- Produces
  - `UserRow` 에 `boolean passwordSet, boolean holder`. 질의는 하나로 둔다(해석 16).
  - `UserDetail` 끝에 `boolean passwordSet, boolean canResetPassword`(JSON `password_set`·`can_reset_password`).
  - `canResetPassword = actor.permissions().contains(Permission.USER_RESET_PASSWORD) && refusal(actor, id, holder).isEmpty()`.

- [ ] **Step 1: 실패하는 시험** — `ResetPasswordApiTest`
  - `상세의_password_set_은_생성_직후_거짓_P105_뒤_참_강제_재설정_뒤_거짓`(E2-8): 생성 → 상세 거짓 → 받은 링크로 P-105 → 참 → 강제 재설정 → 거짓.
  - `상세의_can_reset_password_는_처리기_거절과_같다`(1-C1 M-12 선례)
    - admin → 다른 계정 참, 자기 계정 거짓
    - 운영자 → 거짓(권한 없음)
    - `resetter` → 보통 계정 참, admin 대상 거짓(R6)
    - 각 거짓 줄은 같은 요청자·대상의 POST 가 403 이고, 참 줄은 204 다(짝).
  - 기존 `UsersApiTest.상세_질의_수는_역할_수와_관계없이_같다` 가 그대로 통과한다.
- [ ] **Step 2: Red** — `-Dtest='ResetPasswordApiTest,UsersApiTest'`. Expected: 칸이 없어 `password_set`·`can_reset_password` 단언이 실패한다.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령 + `UserStatusTest`, `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 5: 변이**(하나씩)
  - `can_reset_password` 에서 R6 을 뺀다 → `resetter`·admin 줄 Red.
  - 상세에서 칸을 따로 질의한다 → 질의 수 시험 Red.
- [ ] **Step 6: 커밋** `재설정 12: A-402 상세에 password_set·can_reset_password(처리기 거절과 같은 함수, 질의 수 그대로)`

### Task 13: 비활성화·P-109 의 재설정 토큰 지우기 (스펙 6.2.4 비활성화·P-109 행·4.3 7번, E2-7 의 I-7 줄, T16, 20절 25, ⑥)

**Files:**
- Modify: `admin/UsersController.java`(`deactivate` 의 쓰기 람다), `auth/PasswordChange.java`(CTE)
- Modify(시험): `admin/UserStatusTest.java`, `auth/MeApiTest.java`. `admin/LastAdminTest.java` 는 쓰기 람다를 자기가 넘기므로 바뀌지 않을 것이다 — grep 으로 확인해 적는다.

**Interfaces:**
- Produces
  - `deactivate` 의 람다: `DEACTIVATE` 가 1행이면 같은 트랜잭션에서 `reset.revoke(id)` 를 하고 행 수를 돌려준다. 활성화는 지우지 않는다.
  - `PasswordChange.SQL` = 6.2.4 P-109 행의 CTE. `write` 의 시그니처·돌려주는 값은 그대로다. 클래스 주석의 「1-E2 가 이 문장을 CTE 로 넓혀…」를 지금 시제로 고친다.
- 근거 행: 결정 문서 「머지된 동작을 바꾸는 스펙 변경」의 「비활성화」·「P-109 비밀번호 변경」 행(이미 있다).

- [ ] **Step 1: 실패하는 시험**
  - `UserStatusTest.비활성화하면_재설정_토큰이_지워지고_재활성화_뒤_옛_링크는_무효`(I-7, E2-7): `PasswordReset.issue` 로 토큰 → API 비활성화 → 토큰 행 0 → API 활성화 → 그 토큰의 `check` 빈 값.
  - `MeApiTest`
    - `P109_성공_뒤_그_전에_받은_재설정_링크는_무효`(I-7, E2-7)
    - `P109_쓰기가_0행이면_재설정_토큰은_남는다`(E2-7)
      - `issue` 뒤 `sessions_valid_from` 을 SQL 로 올린다(대조 뒤 강제 재설정이 끼운 꼴).
      - `PasswordChange.write(id, hash, 옛 authAt)` 가 빈 값이고 토큰 행이 1이다(1-E4 「함수를 직접 부르는 시험」 꼴).
- [ ] **Step 2: Red** — `-Dtest='UserStatusTest,MeApiTest'`. Expected: 앞 둘은 토큰 행이 남아 실패. 셋째는 고치기 전에도 Green 이다 — 지우기가 아직 없다. Step 5 의 변이가 Red 를 본다.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령 + `LastAdminTest`, 그 뒤 백엔드 전체. Expected: 실패 0. 20절 25(0행 CTE 의 지우기 없음)의 결과를 적는다.
- [ ] **Step 5: 변이**(하나씩)
  - CTE 의 `USING u` 조건 없이 `WHERE user_id = ?` 로 늘 지운다 → 셋째 Red.
  - 비활성화의 지우기를 뺀다 → 첫째 Red.
- [ ] **Step 6: 멈추고 보고하는 조건** — 0행일 때도 CTE 가 지운다(데이터 수정 CTE 의 실행 순서가 예상과 다르다). 이때 두 문장 + 행 수 확인 꼴로 바꾸기 전에 보고한다.
- [ ] **Step 7: 커밋** `재설정 13: 비활성화와 P-109 가 같은 트랜잭션에서 재설정 토큰을 지운다(P-109 는 쓰기 1행일 때만, I-7)`

### Task 14: `/api/site` 의 `mail_available` (스펙 6.11·3.4, E2-13, N-20)

**Files:**
- Modify: `ops/SiteController.java`, `src/front/openapi.json`·`schema.d.ts`(생성)
- Modify(시험): `ops/SiteThemeApiTest.java:114`

**Interfaces:**
- Produces
  - `SiteController` 생성자에 `Seal` 을 더한다.
  - 기존 `IN (…)` 한 질의에 `mail.host`·`mail.port`·`mail.from`·`mail.password` 를 더한다.
  - `record Site(String name, String type, SiteTheme theme, boolean mailAvailable)` — `MailSettings.state(values, seal) == CONFIGURED`. 세션을 읽지 않는다.

- [ ] **Step 1: 실패하는 시험** — `SiteThemeApiTest`
  - `:114` `names(site)` → `"name", "type", "theme", "mail_available"`(13.3).
  - `mail_available_은_메일_설정_있음과_같다`
    - 행 없음 → `false`
    - `f.mail(아무 포트)` → `true`
    - 다른 키로 봉인한 `mail.password` → `false`(`unreadable`)
  - 기존 「질의_수는_내장_1_사용자_정의_2_테마_수와_무관」과 쿠키별 바이트 동일 시험이 그대로 통과한다(E2-13). 그 시험이 메일 설정 있음일 때도 도는지 보고, 없으면 `f.mail` 을 둔 상태로 한 번 더 돈다.
- [ ] **Step 2: Red** — `-Dtest=SiteThemeApiTest`. Expected: 칸 목록과 새 시험이 실패한다.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령 + `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 5: 변이** — 메일 키를 따로 한 질의로 읽는다 → 질의 수 시험 Red.
- [ ] **Step 6: 커밋** `재설정 14: /api/site 에 mail_available(같은 한 질의, 세션 무관)`

### Task 15: 1-B Q21 해제 (스펙 6.9.4, E2-17 의 API 절반, S-2 승인)

**Files:**
- Modify: `admin/UsersController.java`(생성의 superuser 검사·`ponytail:`·403 설명), `src/front/openapi.json`·`schema.d.ts`(설명이 바뀌면 생성)
- Modify(시험): `admin/UsersApiTest.java:325`

**Interfaces:**
- 처리기 첫 줄의 superuser 검사와 그 작업 로그 행(`user.denied user.create superuser_only`)·주석을 지운다. 403 응답 설명에서 「superuser 아님(1-E 전, Q21)」을 뺀다.
- 근거 행: 결정 문서 「머지된 동작을 바꾸는 스펙 변경」의 「관리자 생성」·「「새 사용자」 링크 403」 행.

- [ ] **Step 0: 해제 전제 다섯(6.9.2) 대조** — 지우기 전에 각 전제를 지키는 시험이 있고 Green 인지 본다. 하나라도 없거나 Red 면 멈추고 보고한다(전제가 깨지면 Q21 을 다시 연다).
  1. 만든 사람에게 토큰·링크가 보이지 않는다 → Task 10 「생성_응답_작업_로그_앱_로그에_토큰과_링크가_없다」
  2. 링크가 가는 주소를 바꿀 길이 없다 → 이메일 변경 API 가 없다(`OpenApiFileTest` 경로 목록에 없음 — 그 목록이 증명한다)
  3. 다시 보내는 길은 저장된 주소로만 → Task 11 「활성_대상은_204_…」의 RCPT 단언, Task 8 「대소문자와_앞뒤_공백이_섞인_주소도_그_계정에_간다」(저장된 주소로 수신), Task 10 `:371` 의 RCPT 단언
  4. 메일 경로·기준 주소를 만든 사람이 못 바꾼다 → 1-E1 `ReauthTargetsTest`(A-205 저장 TARGETS)·`MailApiTest` 「superuser_아닌_settings_update_보유자는_…_저장_403…」
  5. 빈 해시로 로그인되지 않는다 → Task 3 `LoginTest` 「빈_해시_계정은_…」, Task 10 「만든_계정은_빈_문자열_…_로그인이_모두_401」
- [ ] **Step 1: 시험 반전** — `UsersApiTest:325` 「비superuser_가_user_create_를_받아도_계정을_만들면_403_이고_행이_늘지_않는다」 → `비superuser_가_user_create_를_받으면_201`(E2-17)
  - 같은 요청자(지금 시험의 비-superuser 꼴) → 201, `user.create` 행 하나.
  - `user.denied … superuser_only` 행이 없다.
  - 장벽 뒤 생성 메일이 간다.
- [ ] **Step 2: Red** — `-Dtest=UsersApiTest`. Expected: 403 으로 실패(옳은 이유 — 아직 superuser 만).
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령 + `OpenApiFileTest`, 그 뒤 백엔드 전체. Expected: 실패 0.
- [ ] **Step 5: 커밋** `재설정 15: 1-B Q21 해제 — user.create 권한 그대로 효력(S-2 승인, 링크 방식 전제 다섯)`

## 프런트

### Task 16: 공용 이메일 스키마 — 설치·새 사용자·A-205 발신 주소, A-205 상태 문구·`["site"]` 다시 읽기 (스펙 6.12 프런트·5.4 상태 표 「1-E2 부터」, E2-14, EQ28, 해석 23·32)

**Files:**
- Create: `src/front/src/shared/lib/email.ts`, `src/front/src/shared/lib/email.test.ts`
- Modify: `src/front/src/features/install/installSchema.ts`, `src/front/src/features/admin/UserNewPage.tsx`(이메일 칸만), `src/front/src/features/admin/MailPage.tsx`(발신 주소·`missing` 문구·저장 성공의 무효화)
- Modify(시험): `InstallPage.test.tsx`, `UserNewPage.test.tsx`, `MailPage.test.tsx:31`

**Interfaces:**
- Produces: `export const emailSchema` — JS `trim`(NBSP·U+3000·BOM 포함) 뒤 `z.email("이메일 형식이 아닙니다")` → `.max(254, "254자 이하")`.
  - 뺀 값이 폼의 출력 값이다(zod 의 변환 출력 — `zodResolver` 가 넘긴다).
  - zod 4.6.7 의 꼴(`z.string().trim().pipe(…)` 등)은 context7 로 확인한다.
- 쓰는 곳
  - `installSchema.admin_email`, 새 사용자 `email`
  - A-205 발신 주소: 빈 값(뺀 뒤 `""`)을 허용하도록 같은 스키마와 합친다
  - 로그인 칸은 바꾸지 않는다(6.12)
- `MailPage`
  - `STATE_TEXT.missing` → Global Constraints 의 1-E2 문구.
  - 저장 성공(`MailPage.tsx:135` 의 `onSuccess`)에서 `["admin", "mail"]` 에 더해 `["site"]` 도 무효화한다(해석 32).

- [ ] **Step 1: 실패하는 시험**(ASCII 공백으로 시험하지 않는다 — jsdom 이 지워 거짓 초록, 6.12)
  - `email.test.ts`
    - `" someone@example.test　"`·`"﻿someone@example.test"` → 성공, 값 `someone@example.test`
    - `"a b@example.test"` → 「이메일 형식이 아닙니다」
    - 255자 → 「254자 이하」
  - `InstallPage.test`·`UserNewPage.test`: 이메일 칸에 `" someone@example.test　"` → 칸 오류 없이 제출되고, 보낸 본문의 이메일이 `someone@example.test` 다(E2-14).
  - `MailPage.test`
    - 발신 주소 같은 벡터 → 본문의 `from` 이 뺀 값.
    - `상태_문구는_세_갈래` 의 `missing` 기대 문구(`:31`)를 1-E2 판으로.
    - `저장하면_site_도_다시_읽는다`: 저장 성공 뒤 `/api/site` 읽기 수가 는다.
- [ ] **Step 2: Red** — `cd src/front && nice -n 19 npx vitest run src/shared/lib/email.test.ts src/features/install/InstallPage.test.tsx src/features/admin/UserNewPage.test.tsx src/features/admin/MailPage.test.tsx`. Expected
  - `email.ts` 가 없어 실패한다.
  - 설치·새 사용자 시험은 고치기 전 「이메일 형식이 아닙니다」로 실패한다(E2-14 「고치기 전 빨갛던 것을 본다」).
  - `missing` 문구가 다르고, `site` 다시 읽기가 없다.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령 + `npm test && npm run typecheck`. Expected: 실패 0.
- [ ] **Step 5: 변이** — `trim` 을 뺀다 → 세 화면 시험 Red. `["site"]` 무효화를 뺀다 → 다시 읽기 시험 Red. 되돌린다.
- [ ] **Step 6: 커밋** `재설정 16: 공용 이메일 스키마(JS trim 뒤 형식·254) — 설치·새 사용자·A-205 발신 주소, A-205 미설정 문구 1-E2 판과 저장 뒤 site 다시 읽기`

### Task 17: 조각 모듈과 `/password/new`(P-105 화면), 빈 새 문맥 CSRF 조기 확인 (스펙 6.13.2·6.13.4·10절, E2-15, T8, C-7, 20절 13·14, 해석 17·18·20·28, Review Focus 4)

**Files:**
- Create: `src/front/src/features/account/resetToken.ts`, `resetToken.test.ts`, `PasswordNewPage.tsx`, `PasswordNewPage.test.tsx`, `src/front/e2e/password.spec.ts`(조기 확인 한 시험)
- Modify: `src/front/src/main.tsx`, `src/front/src/app/App.tsx`(lazy 라우트), `src/front/src/app/App.test.tsx`(라우트 등록 — 20절 14 는 해당 없음, 검토 M-12)

**Interfaces:**
- Produces
  - `resetToken.ts`
    - `export function captureResetToken(): void` — `location.pathname === "/password/new"` 이고 `location.hash.length > 1` 이면 조각을 모듈 변수 하나에 옮긴다. 그리고 `history.replaceState(history.state, "", pathname + search)` 로 조각만 지운다. 다른 경로·조각은 건드리지 않는다.
    - `export function peekResetToken(): string | null`
    - `export function clearResetToken(): void`
    - 저장소·쿼리 캐시·콘솔에 두지 않는다.
  - `main.tsx`: 가져오기 뒤·`createRoot` 앞에 `captureResetToken()` 한 줄.
  - `App.tsx`: `const PasswordNewPage = lazy(…)`(실패하면 `LoadFailed name="새 비밀번호"`), `PublicShell` 안 `/password/new`.
  - `export function PasswordNewPage()`
    - 첫 상태는 `peekResetToken()` 이 있으면 「확인 중」, 없으면 「무효」(요청 없음)다.
    - 효과(effect)가 토큰이 있을 때 `api.POST("/api/account/password/token", { body: { token } })` 를 일반 함수로 보낸다. **204 → 「폼」, 400 → 「무효」, 그 밖 상태·던짐 → 「연결 실패」**(해석 28)이고, 어느 경우든 응답 뒤 `clearResetToken()` 이다.
    - 폼: react-hook-form + zod(`passwordSchema`·확인 칸 refine). `useSave` 에 다음을 넘긴다.
      - `send`: POST complete `{password}`. 400 이면 상태를 「무효」로 바꾸고 응답을 그대로 돌려준다.
      - `success`: 성공 문구
      - `noticePath: () => "/login"`
      - `onSuccess: () => { invalidate ["me"]; navigate("/login") }`
      - `focus: setFocus`, `offline: "서버에 연결하지 못했습니다"`
      - 실패 알림은 `SaveAlert focus` 다.
    - 무효·연결 실패 알림은 `role="alert"`·`tabIndex=-1` 이고 그릴 때 초점을 받는다. 무효 안에 링크 「비밀번호 찾기」(`/password/reset`).
    - 첫 그리기 `h1` 초점(`useFocusOnMount`), 폼 상태로 바뀌어도 초점을 옮기지 않는다(6.13.4).

- [ ] **Step 1: 실패하는 시험**
  - `resetToken.test.ts`
    - `/password/new#abc` 에서 `capture` → `peek` `"abc"`, `location.hash` 가 비고 `pathname` 그대로다.
    - `/other#abc` 는 그대로이고 `peek` 이 null 이다.
    - `clear` 뒤 null 이다.
  - `PasswordNewPage.test`(시험이 `history.replaceState` 로 주소를 만든 뒤 `captureResetToken()` 으로 모듈 변수를 채운다, `mockApi`)
    - `조각이_없으면_옮기기_요청_없이_무효_알림에_초점`(E2-15)
    - `StrictMode_로_감싸도_폼이_나온다`(E2-15): `<StrictMode>` 로 그려 옮기기 204 → 「새 비밀번호」 칸이 보인다.
    - `옮기기_400_이면_무효_그_밖_상태와_연결_실패면_연결_알림이_초점`(`it.each` — 400 / 403 / 500 / 던짐, 해석 28)
    - `폼은_new_password_둘_설명_maxlength_없음_첫_그리기_h1_초점`
    - `확인_칸이_다르면_요청_0_본문에_password_confirm_없음`
    - `제출_400_이면_폼과_단추가_사라지고_무효_알림이_초점`(E2-15)
    - `제출_422_는_칸_오류와_초점_입력이_남는다`
    - `성공하면_me_를_다시_읽고_login_으로_간다`(Review Focus 4): `/api/me` 읽기 수가 는다. 주소는 `/login`, 그 주소의 알림이 성공 문구다.
    - `두_번_눌러도_POST_하나`
    - `토큰과_비밀번호가_저장소와_캐시에_없다`: `localStorage`·`sessionStorage`·쿼리 캐시·변경 캐시(`useSave.test` 꼴)에 토큰·비밀번호 원문이 없다. 응답 뒤 `peekResetToken()` 이 null 이다.
  - `App.test`: `/password/new` 가 페이지 본문이 아니라 이 화면을 그린다. 두 마디 경로라 한 마디 `/:slug` 와 겨루지 않는다(검토 M-12) — 이 시험은 라우트 등록을 지키고, 순위 다툼이 없다는 사실은 20절 14 결과로 Task 23 이 적는다.
- [ ] **Step 2: Red** — `npx vitest run src/features/account src/app/App.test.tsx`. Expected: 모듈·화면이 없어 실패.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령 + `npm test && npm run typecheck`. Expected: 실패 0.
- [ ] **Step 5: 변이**(하나씩)
  - 「꺼내면 비운다」(`peek` 대신 꺼낼 때 비움) → StrictMode 시험 Red(13.2 의 옳은 이유).
  - 조각이 없어도 옮기기를 부른다 → 「요청 0」 Red.
  - 무효 알림에 초점을 주지 않는다 → Red.
  - 400 밖의 상태도 「무효」로 → 연결 알림 줄 Red.
  - `["me"]` 무효화를 뺀다 → Review Focus 4 시험 Red.
  - `maxLength={72}` → Red.
- [ ] **Step 6: 빈 새 문맥 CSRF 조기 확인**(20절 13, 해석 20 — E2E 공백 동안 먼저 본다)
  - `e2e/password.spec.ts` 에 시험 하나: `빈 새 문맥에서 형식만 맞는 가짜 토큰 링크를 열면 무효 안내다(옮기기가 CSRF 403 이 아니라 400)`.
    - 설치 뒤 빈 새 문맥에서 `/password/new#` + `A`×43 을 연다.
    - `/api/account/password/token` 응답이 400(`waitForResponse`)이고, 무효 알림이 초점을 받는다. 연결 실패 문구가 아니다.
  - 실행: jar 를 만든 뒤 `nice -n 19 npx playwright test e2e/password.spec.ts`(이 파일만 — 해석 20).
  - **멈추고 보고하는 조건**: 응답이 403 이다(첫 API 응답 뒤에도 `XSRF-TOKEN` 쿠키가 없다). 6.13.2 의 처방(옮기기 앞에 쿠키를 받는 요청 하나)을 넣기 전에 보고한다.
- [ ] **Step 7: 커밋** `재설정 17: 토큰 조각은 그리기 전에 모듈로 옮겨 지우고, /password/new 는 옮기기 POST 뒤 폼·무효·연결 실패 상태, 빈 새 문맥 CSRF 확인`

### Task 18: `/password/reset`(P-104 화면)·로그인의 「비밀번호 찾기」 (스펙 6.13.1·6.13.3·10.1·10.5, E2-14 의 찾기 폼·E2-16 의 화면 절반, T1, 해석 17·19, N-20)

**Files:**
- Create: `src/front/src/features/account/PasswordResetPage.tsx`, `PasswordResetPage.test.tsx`
- Modify: `src/front/src/app/App.tsx`(lazy 라우트), `src/front/src/features/auth/LoginPage.tsx`·`LoginPage.test.tsx`

**Interfaces:**
- Produces
  - `export function PasswordResetPage()`
    - `useSite().data?.mail_available === false` 면 폼 대신 메일 없음 문장이다.
    - 폼: `emailSchema`, 칸 `autocomplete="username"`. 자체 동기 잠금(`useRef`)·`aria-disabled`·「처리 중…」, POST 는 일반 함수다(해석 17).
    - 결과 갈래
      - 204 → 같은 주소에서 새 `h1` 「메일을 확인하세요」(초점) + 두 문단. 입력한 주소를 되비추지 않는다.
      - 409 → 메일 없음 문장 알림
      - 429 → 시간 단위 문구 알림
      - 422 → 칸 오류·초점
      - 던짐 → 「서버에 연결하지 못했습니다」
      - 그 밖 → 해석 19 문구
      - 알림은 `role="alert"`·`tabIndex=-1`·초점이다(공개 계정 화면, 10.2).
    - 어느 상태에서나 링크 「로그인으로 돌아가기」.
  - `App.tsx`: `/password/reset` lazy 라우트(`LoadFailed name="비밀번호 찾기"`).
  - `LoginPage`: 폼 아래 `<Link to="/password/reset">비밀번호 찾기</Link>`(늘 보인다).

- [ ] **Step 1: 실패하는 시험**
  - `PasswordResetPage.test`
    - `메일이_없으면_폼_없이_안내_mail_available_이_없으면_폼`(N-20)
    - `결과는_새_h1_초점이고_입력한_주소가_없다`(T1)
    - `409_429_연결_실패_그_밖은_각자_알림이_초점이고_입력이_남는다`(`it.each`)
    - `422_는_칸_오류와_초점`
    - `두_번_눌러도_POST_하나`
    - `이메일_칸은_username_이고_NBSP_를_빼고_보낸다`
    - `로그인으로_돌아가기_링크는_어느_상태에서나`
  - `LoginPage.test`: `비밀번호_찾기_링크가_폼_아래에_있다`(13.3).
- [ ] **Step 2: Red** — `npx vitest run src/features/account/PasswordResetPage.test.tsx src/features/auth/LoginPage.test.tsx`. Expected: 화면이 없어 실패, 링크 시험 실패.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령 + `npm test && npm run typecheck`. Expected: 실패 0.
- [ ] **Step 5: 변이**(하나씩)
  - 결과에 입력한 주소를 넣는다 → Red.
  - `mail_available` 이 없을 때 막는다(`!data?.mail_available`) → Red.
  - 잠금을 뺀다 → POST 둘로 Red.
  - 결과 `h1` 초점을 뺀다 → Red.
- [ ] **Step 6: 커밋** `재설정 18: /password/reset 비밀번호 찾기 화면(어느 주소에나 같은 결과, 메일 없음 안내)과 로그인 화면의 링크`

### Task 19: A-402 새 사용자 폼 — 비밀번호 칸 없음·메일 없음 안내 (스펙 6.13.5, E2-1 의 화면 절반, 13.3 `UserNewPage.test`)

**Files:**
- Modify: `src/front/src/features/admin/UserNewPage.tsx`, `UserNewPage.test.tsx`

**Interfaces:**
- 폼
  - 칸은 「이메일」(`emailSchema`)·「표시 이름」 둘이다. 비밀번호·확인 칸과 `passwordSchema` 가져오기를 지운다.
  - `useSave` 의 `send` 는 `{ email, display_name }` 만 보낸다.
  - 제목 아래 설명이 있다. 성공 알림은 새 문구다.
- `useSite().data?.mail_available === false` 면 폼 대신 메일 없음 안내다. 서버 409 는 `useSave` 가 `detail` 을 보인다(지금 꼴).
- 근거 행: 결정 문서 「관리자 생성」 행(13.3 의 `UserNewPage.test`).

- [ ] **Step 1: 실패하는 시험** — `UserNewPage.test`
  - `비밀번호_칸이_없고_설명이_있고_본문은_email_과_display_name_뿐`
  - `메일이_없으면_폼_없이_안내`
  - `성공_알림은_메일을_보낸다는_문구`
  - `409_는_서버_detail_을_보인다`
  - 지금의 비밀번호 칸 시험(10자·72바이트·확인 칸)을 지우거나 바꾼다 — 근거 행을 커밋 메시지 본문에 적는다.
- [ ] **Step 2: Red** — `npx vitest run src/features/admin/UserNewPage.test.tsx`. Expected: 비밀번호 칸이 있어 실패.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령 + `npm test && npm run typecheck`. Expected: 실패 0.
- [ ] **Step 5: 커밋** `재설정 19: 새 사용자 폼에서 비밀번호 칸을 빼고 메일 없음 안내 — 비밀번호는 주인이 링크로 정한다`

### Task 20: A-402 상세 「비밀번호」 줄·「비밀번호 재설정」 단추·작업 로그 이름표·빌드 판정 (스펙 6.13.6·3.6 이름표, E2-8 의 화면 절반·E2-18, 1-C1 M-12 선례)

**Files:**
- Modify: `src/front/src/features/admin/UserDetailPage.tsx`, `UserDetailPage.test.tsx`, `src/front/src/features/admin/OplogPage.tsx`, `OplogPage.test.tsx`

**Interfaces:**
- `dl` 에 `<dt>비밀번호</dt>` 줄(Global Constraints 세 문구)
- `function ResetPasswordButton({ id, active, done }: { id: string; active: boolean; done: Done })`
  - `can_reset_password === true` 일 때만 그린다.
  - `mail_available === false` 면 단추 대신 안내 문장이다.
  - `ConfirmButton destructive label="비밀번호 재설정" title=… description={active ? … : …} save={save} values={null}`. 재인증은 지금 꼴이다.
  - `useSave` 의 `success` 는 `active` 로 고른다. 성공 뒤 상세를 다시 읽는다(`password_set` 이 바뀐다). 서버 409(메일 없음·봉투 주소)는 `detail` 을 그대로 보인다.
  - `key` 는 지금 `StatusButton` 꼴이다(상태가 바뀌면 새 단추).
- `OplogPage` `ACTIONS` 에 `auth.password_reset`·`user.reset_password`·`mail.failed` 세 이름표(Global Constraints 표). `mail.failed` 행의 주체 칸은 기존 「이메일이 비면 시스템」 규칙이 그린다.

- [ ] **Step 1: 실패하는 시험**
  - `UserDetailPage.test`
    - `비밀번호_줄은_password_set_참이면_정함_거짓이면_아직_정하지_않음과_단추_유무에_맞는_둘째_문장`(E2-8)
    - `can_reset_password_가_거짓이면_단추가_없다`(1-C1 M-12 선례)
    - `메일이_없으면_단추_대신_안내`
    - `대화상자_설명은_활성_비활성_두_문장`
    - `성공_알림은_활성_비활성에_맞고_상세를_다시_읽는다`
    - `409_는_서버_detail_을_보인다`(봉투 주소 문구 모의)
    - `재인증_403_이면_같은_대화상자가_비밀번호를_묻는다`(지금 꼴)
  - `OplogPage.test`: `1-E2 동작 셋의 이름표(스펙 3.6)`(기존 이름표 시험 꼴).
- [ ] **Step 2: Red** — `npx vitest run src/features/admin/UserDetailPage.test.tsx src/features/admin/OplogPage.test.tsx`. Expected: 줄·단추·이름표가 없어 실패.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령 + `npm test && npm run typecheck`. Expected: 실패 0.
- [ ] **Step 5: 변이** — 단추 조건을 `can["user.reset_password"]` 로 → `resetter`·자기 계정 꼴 모의에서 Red. 되돌린다.
- [ ] **Step 6: 빌드 판정**(E2-18)
  - `cd src/front && nice -n 19 npm run build`: 「larger than 500 kB」 0줄.
  - 공개 `index-*.js` 가 기준선과 같거나 조각 모듈만큼(1 kB 안)만 늘었는지 본다.
  - 새 chunk 둘(`PasswordNewPage`·`PasswordResetPage`)과 `AdminGate` kB 를 스크래치에 적는다.
  - 공개 `index` sourcemap 에 `react-hook-form`·`@hookform` 이 없다(1-E4 Task 5 꼴). `dist/` 를 지운다.
- [ ] **Step 7: 커밋** `재설정 20: A-402 상세의 비밀번호 줄과 비밀번호 재설정 단추, 작업 로그 이름표 셋`

## E2E

### Task 21: E2E 도우미·`users.spec`(E2-1 완료 조건)·생성 도우미 셋 이전·Q21 화면 (스펙 13.1 Node·13.2 E2E·13.3 e2e 행, E2-1·E2-17, C-2, 20절 13, 해석 20·⑦)

**Files:**
- Modify: `src/front/e2e/mailbox.ts`, `src/front/e2e/users.spec.ts`, `src/front/e2e/themes.spec.ts`, `src/front/e2e/editor.spec.ts`, `src/front/e2e/mail.spec.ts:24`

**Interfaces:**
- Produces(`e2e/mailbox.ts`)
  - `Mailbox` 에 `link(to: string, timeoutMs?: number): Promise<string>` — `next(to)` 본문의 첫 `http` 주소다. 그 줄 전체가 주소인지 단언한다.
  - `export async function useMailbox(page: Page, mailbox: Mailbox): Promise<void>`
    - 관리자 쿠키의 `XSRF-TOKEN` 으로 `POST /api/admin/reauth`(`ADMIN_PASSWORD`) 204.
    - 이어 `POST /api/admin/mail` 을 보내고 204 를 단언한다. 본문은 `{host: "127.0.0.1", port, tls: "none", username: "", password: "", from: "noreply@ondolith.test", from_name: ""}` 다(`activateTheme` 꼴).
  - `export async function setPasswordByLink(browser: Browser, mailbox: Mailbox, email: string, password: string): Promise<void>`
    - **빈 새 문맥**에서 `link(email)` 을 연다.
    - 「새 비밀번호 정하기」 → 두 칸 → 「비밀번호 정하기」 → `/login` 의 성공 status 뒤 문맥을 닫는다.
- 생성 도우미 셋
  - `users.spec.createUser`·`themes.spec.createUserWith`: 비밀번호 칸 채우기를 지우고 새 성공 문구를 기다린다. 그 계정으로 로그인하는 시험만 `setPasswordByLink` 를 부른다.
  - `editor.spec:537`: API 본문에서 `password` 를 빼고 `setPasswordByLink` 를 부른다.
  - 이 셋을 쓰는 시험은 `test` 를 `./mailbox` 에서 가져오고, `loginAdmin` 뒤 `useMailbox` 를 부른다.
- `mail.spec.ts:24`: `missing` 문구를 1-E2 판으로(해석 23).

- [ ] **Step 1: 시험 쓰기**
  - `users.spec.ts` 의 **첫 시험** `관리자가 만든 계정의 주인이 받은 링크로 비밀번호를 정하고 로그인한다 — 관리자는 비밀번호를 모른다`(E2-1, 1-E 완료 조건)
    1. 설치 → 관리자 로그인 → `useMailbox` 를 마친다. 관리자 `page` 의 모든 응답 본문을 `page.on("response")` 로 모은다.
    2. `createUser(page, "owner@ondolith.test")` 를 부른다. 폼에 「비밀번호」 라벨 칸이 없음을 단언한다.
    3. `link = await mailbox.link(…)`, `token = new URL(link).hash.slice(1)`.
    4. 빈 새 문맥에서 `goto(link)` 한다.
       - 첫 그리기 뒤 `page.url()` 에 `#` 이 없다.
       - `h1` 「새 비밀번호 정하기」가 초점을 받는다(`toBeFocused`).
       - 폼이 뜬 뒤 Tab 으로 새 비밀번호 → 확인 → 단추 순서다. 키보드로 입력하고 Enter 로 낸다.
       - `/login` 의 status 「비밀번호를 정했습니다. 새 비밀번호로 로그인하세요.」를 본다.
    5. 그 문맥의 `/api/me` 의 `user` 가 null 이다. 새 비밀번호로 로그인 API 가 204 다(XSRF 헤더, 그 문맥의 `request`).
    6. 관리자 쪽에서 모은 응답 본문과 관리자 화면 글(`page.content()`)에 `token`·새 비밀번호가 없다.
  - `user.create 만 받은 비-superuser 가 새 사용자를 만든다`(E2-17)
    - SQL 로 역할 `creator`(`admin.access`·`user.view`·`user.create`·`user.update`)를 만든다. 관리자가 계정을 만들어 그 역할을 주고, `setPasswordByLink` 로 비밀번호를 정한다.
    - 그 계정으로 로그인 → 메뉴 「사용자」 → 「새 사용자」 → 폼 → 만들기 → 상세 제목과 성공 알림을 본다.
  - 기존 시험(`users`·`themes`·`editor`)은 도우미만 바뀌고 단언은 그대로다.
- [ ] **Step 2: 실행** — jar 를 만든 뒤 `nice -n 19 npx playwright test e2e/users.spec.ts e2e/themes.spec.ts e2e/editor.spec.ts e2e/mail.spec.ts e2e/login.spec.ts e2e/menus.spec.ts e2e/password.spec.ts`. 실패가 구현 결함이면 앞 Task 로 돌아간다.
- [ ] **Step 3: 변이(E2E Red)** — `PasswordNewPage` 의 성공 문구를 한 글자 바꾸면 첫 시험이 Red 다. 되돌린다.
- [ ] **Step 4: 멈추고 보고하는 조건**
  - 받은 메일이 multipart 이거나 풀 수 없는 전송 인코딩이다.
- [ ] **Step 5: 커밋** `재설정 21: E2E — 받은 링크로 비밀번호를 정하는 1-E 완료 조건, mailbox.link·useMailbox·setPasswordByLink, 생성 도우미 셋 이전, Q21 화면`

### Task 22: E2E `password.spec.ts` (스펙 13.2 E2E·10.5·10.6, E2-15·E2-16·E2-7 의 화면 흐름, T8, D86 1.16)

**Files:**
- Modify: `src/front/e2e/password.spec.ts`(Task 17 이 만든 파일에 시험을 더한다)

**Interfaces:**
- Consumes: Task 21 의 `mailbox`·`useMailbox`·`setPasswordByLink`, `stack.ts` 의 `installSite`·`loginAdmin`·`watch`.

- [ ] **Step 1: 시험 쓰기**
  - `재설정: 받은 링크로 새 비밀번호를 정해 로그인하고, 같은 링크를 다시 열면 무효 알림이 초점이며, 주소·요청·Referer·저장소에 토큰이 없다`(E2-15·E2-16, T8)
    - 관리자가 만든 계정의 비밀번호를 정해 둔다(Task 21 도우미). 빈 새 문맥에서 로그인 화면 → 「비밀번호 찾기」 링크 → 주소 입력 → 「링크 받기」 → 결과 `h1` 초점.
    - 받은 링크를 다른 빈 새 문맥에서 연다. 그 문맥의 모든 요청 주소와 `Referer` 헤더를 `page.on("request")` 로 모은다.
    - 첫 그리기 뒤 `location.href`, 모은 주소·`Referer`, `localStorage`·`sessionStorage` 의 모든 값에 토큰 원문이 없다.
    - 새 비밀번호를 정해 로그인 204 다.
    - 같은 링크를 새 문맥에서 다시 열면 무효 알림이 초점을 받는다.
  - `「링크 받기」를 두 번 눌러도 POST 는 하나`(10.5): 단추를 빠르게 두 번 누르고 `/api/account/password/forgot` POST 가 하나다.
  - `강제 재설정: 대상의 다른 문맥 세션이 끊기고 받은 링크로 다시 정한다`(E2-7 화면)
    - 대상 계정이 다른 문맥에서 로그인해 있다. 관리자 상세 → 「비밀번호 재설정」 → 재인증 대화상자 → 확인 → 활성 성공 알림. 「비밀번호」 줄이 「아직 정하지 않음 …」이다.
    - 대상 문맥의 다음 `/api/me` 는 `user` 가 없다. 받은 링크로 다시 정하고 로그인한다.
  - `좁은 화면에서 /password/reset·/password/new 가로 스크롤이 없다`(10.6): 320px, `scrollWidth ≤ clientWidth`.
- [ ] **Step 2: 실행** — `nice -n 19 npx playwright test e2e/password.spec.ts`. 실패가 구현 결함이면 앞 Task 로 돌아간다.
- [ ] **Step 3: 변이(E2E Red)**
  - `captureResetToken` 을 `main.tsx` 에서 빼고 화면의 효과에서 읽게 한다 → `location.href` 단언이 Red 인지 본다(결과를 적는다).
  - 「링크 받기」 잠금을 뺀다 → POST 둘로 Red.
  - 되돌린다.
- [ ] **Step 4: 커밋** `재설정 22: E2E 비밀번호 찾기·재설정·강제 재설정 흐름과 토큰 누출 검사`

### Task 23: ▶ PR 1-E2 경계 — 문서·전체 시험·빌드 판정·공개 점검·PR 메모

**Files:**
- Modify: `docs/decisions.md`, `docs/appendix-a.md`, `docs/appendix-b.md`, `docs/superpowers/specs/2026-12-05-phase1e-accounts-design.md`(0.2 정정 한 줄, 20절 11·12·13·14·17·25·26 결과 한 줄씩)

**Interfaces:**
- Consumes: 앞 Task 의 기록(Red·변이 결과, 20절 결과, 빌드 kB, Ruling 후보). 이 Task 는 코드가 없다.

- [ ] **Step 1: 결정 문서** — `## Phase 1-E2 구현 결과 (<날짜>)` 절을 「Phase 1-E1 구현 결과」 절(그 최종 검토 소절 포함) 뒤에 둔다. 담는 것:
  - Task 별 커밋 목록, 새 의존성 없음(`git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 빈 값), 마이그레이션 V11 하나
  - 이 계획 「스펙 해석」 1~33 의 실제 결과(Ruling 후보는 그대로 「사용자 확인 전」, 해석 4 는 「주 세션 결정」)
  - 스펙 20절 11·12·13·14·17·22·23·25·26 결과. 14 는 「해당 없음 — `/password/new`·`/password/reset` 은 두 마디라 한 마디 `/:slug` 와 겨루지 않는다(검토 M-12)」로 적는다
  - Task 2 의 부수 변화(검토 M-13): Q21 해제(Task 15) 전까지 비-superuser + 틀린 이메일이 403 + `user.denied` 였다는 사실과 기대가 바뀐 기존 시험의 대조 결과
  - 바뀐 기존 시험 목록(13.3 + 해석 23). `git diff main...HEAD --numstat` 으로 삭제가 있는 시험 파일을 모두 본다.
  - 묶음 크기 표(기준선 / Task 20 / 최종)
  - D86 대조(아래 표의 각 행: ✓·시험 이름·한계)
  - E2-1~18 대조(아래 표, 코드에서 grep 으로 확정한 시험 이름)
  - Review Focus 다섯의 시험
  - 변이 결과(Task 별 개수와 처음부터 Green 이던 시험, Task 3 의 두 겹 사실)
  - 최종 검토에 넘길 것
    - 고치지 않은 것: 해석 1 의 남는 중복, 해석 30 의 알려진 한계 둘(잠금 순서 교착·시간 창 키 상한 공유), 동시 발급 둘(6.2.2), M-1~M-4(23절 — 기록만)
    - 21절 위험으로 옮길 항목: 해석 30 의 스펙 수준 잔여 셋(P-104 의 이전 링크 무효화, 발송 스레드 지연으로 계정 유무 추정 여지, 재설정 쿠키 값이 토큰 원문 — Phase 4 CDN 쿠키 로깅 끄기)과 해석 1 의 남는 중복
    - Red 를 따로 보지 못한 시험
    - 확인하지 못한 것: Linux CI 첫 실행·Safari·Firefox·실제 메일 업체
  - 사용자 확인 목록 재게시: 1-E2 가 새로 올린 Ruling 후보(해석 1·3·7·19 의 문구)와 주 세션 결정(해석 4), 남은 확인(U-E2·U-E4·S-3a·S-3b·S-3c)
- [ ] **Step 2: 부록**
  - `appendix-a.md` FR-207 비고
    - 「1-E2: P-104 `/password/reset`(어느 주소에나 같은 204, IP 시간당 3) → 메일 링크 `/password/new#토큰` → HttpOnly 쿠키 옮기기 → P-105(30분 1회, 세션을 만들지 않음). 관리자 생성은 링크 방식, A-402 강제 재설정(`user.reset_password`)」
    - 시험 이름을 붙인다.
  - `appendix-b.md`
    - P-104·P-105 비고: 원문과 다른 곳(16.2 — 조각 → 소모 없는 옮기기 → 쿠키, 발급 때 이전 행 지움, 계정 조회는 발송 스레드)
    - A-402 비고: 1-E2 의 비밀번호 줄·강제 재설정(봉투에 실을 수 없는 주소는 409)·생성 링크
- [ ] **Step 3: 스펙 메모** — 0.2 「순서의 근거」의 「1-E2 의 빈 해시 Red(「로그인·재인증·P-109 가 모두 401」)」 옆에 「→ 1-E2: 로그인 401·재인증 403·P-109 422(6.10 이 맞다), 빈 문자열은 재인증·P-109 가 422」 한 줄. 20절 각 항목 끝에 「결과(1-E2): …」 한 줄씩(1-E1 꼴).
- [ ] **Step 4: 전체 시험·빌드**
  - `nice -n 19 mise run test`, `mise run e2e`, `cd src/front && nice -n 19 npm run build`.
  - 셸·백엔드·프런트·E2E 의 통과·실패 숫자를 결정 문서에 적는다. 못 돌린 것은 「미실행」과 이유를 적는다. 불안정 시험은 Global Constraints 대로 다룬다.
  - 빌드: 「larger than 500 kB」 0줄, 공개 `index`·`AdminGate`·새 chunk kB 를 기준선과 나란히 적는다.
  - 계획에 없던 기존 시험이 깨지면 고치기 전에 멈추고 보고한다(20절 23).
- [ ] **Step 5: 공개 점검**
  - `bash scripts/check-public.sh $(git diff --name-only main...HEAD)` → exit 0. 시험 인증서·키 저장소가 저장소 안에 없다(`git ls-files | grep -iE '\.(p12|jks|pem)$'` 빈 값).
  - `git config user.email` 이 noreply 다.
  - 스크래치·`dist/`·`test-results/` 를 정리한다. 남은 컨테이너·볼륨은 `docker ps -a`·`docker volume ls` 로 읽기만 해서 본다.
- [ ] **Step 6: 커밋** `재설정 23: 1-E2 결정·구현 결과를 결정 문서로, D86 대조, 부록 A·B, 스펙 0.2 정정`
- [ ] **Step 7: 완료 기준 대조** — E2-1~18 이 결정 문서 대조표에서 모두 시험 이름을 가진다. 빈 줄이 있으면 그 기준의 시험을 먼저 만든다.
- [ ] **Step 8: advisor** — 커밋해서 결과를 남긴 뒤, 끝났다고 말하기 전에 부른다.
- [ ] **Step 9: PR 메모**(주 세션에 넘긴다 — push·PR 은 사용자 승인 뒤, PR 본문의 attribution 은 실행 세션 지시를 따른다 — 해석 31). 반드시 넣는 것:
  - 마이그레이션 V11(권한 19 → 20), 새 의존성 없음
  - 머지된 동작 변경
    - 관리자 생성이 링크 방식(비밀번호 칸 없음·메일 없음 409)이 되었다.
    - Q21 이 풀렸다.
    - 비활성화·P-109 가 재설정 토큰을 지운다.
    - 생성 이메일 판정이 바뀌었다 — **스펙 6.12 끝 문장(ASCII 만 받는 규칙은 고르지 않았다)을 뒤집어** 봉투 안전을 넣었다(Ruling 후보).
    - SMTP 전송 결과: DATA 끝 2xx 뒤의 QUIT 실패는 `sent`(Ruling 후보 — A-205 시험 발송도 같다).
    - A-205 미설정 문구가 바뀌었다.
  - Ruling 후보(사용자 확인 전): 해석 1·3·7·19(문구). 주 세션 결정: 해석 4(봉투에 실을 수 없는 주소의 강제 재설정 409). 남은 확인(U-E2·U-E4·S-3a·S-3b·S-3c)은 그대로다.
  - 알려진 한계: 해석 30(잠금 순서 교착·시간 창 키 상한 공유)과 21절로 옮긴 잔여 셋
  - 운영 메모(22절): 업그레이드 직후 메일 미설정이면 비밀번호 찾기는 안내, 강제 재설정·관리자 생성은 409. 재시작하면 대기 중 메일이 사라진다.
  - 묶음 크기 한 줄(기준선 → 최종, 경고 0)
  - **D86 1.12 미해결(Phase 4 배포 전 필수 — `reset-ip` 버킷이 CloudFront 뒤에서는 사이트 전체 한도)**
  - **메모리 측정은 Phase 1 끝난 뒤(발송 스레드·큐 포함)**
  - 다음 PR(1-E3)의 시작 조건: 이 PR 머지. S-3a·S-3b·S-3c·U-E4 는 임시 기본값으로 시작한다.

---

## 완료 기준 대조표 (스펙 14절 1-E2)

| 기준 | 시험 | Task |
|---|---|---|
| E2-1 관리자가 만든 계정의 주인이 받은 링크(빈 새 문맥, `#` 없음, `/login` status)로 정한 비밀번호로 로그인 204. 응답·작업 로그·앱 로그·관리자 화면에 비밀번호·토큰·링크 없음 | E2E `users.spec` 「관리자가 만든 계정의 주인이 받은 링크로 비밀번호를 정하고 로그인한다 — 관리자는 비밀번호를 모른다」, `UsersApiTest` 「생성_응답_작업_로그_앱_로그에_토큰과_링크가_없다」·「만든_계정은_링크로_정한_비밀번호로_로그인되고_역할이_없다」 | 10·21 |
| E2-2 생성 본문의 `password` 로 로그인 안 됨, 링크 전 빈 문자열·`userNotFoundPassword`·아무 10자로 로그인·재인증 실패, 메일 없음 409·행 그대로 | `UsersApiTest` 「본문의_password_로는_로그인되지_않는다」·「만든_계정은_빈_문자열_userNotFoundPassword_아무_10자로_로그인이_모두_401」·「메일_설정이_없으면_409_이고_users_행이_늘지_않는다」, `LoginTest` 「빈_해시_계정은_…_로그인_재인증_P109_가_모두_실패하고_BCrypt_경고가_없다」(해석 14) | 3·10 |
| E2-3 P-104 같은 204·요청 스레드가 계정을 안 봄·넷째 429·메일 없음 409·행 안 늚·CR LF 탭 422 일감 없음·헤더를 바꿔도 `site.url` | `PasswordResetApiTest` 「있는_주소_없는_주소_비활성_주소에_같은_204」·「요청_스레드는_계정을_보지_않는다」·「메일_설정이_없으면_409_이고_토큰도_일감도_없다」·「P104_를_되풀이해도_작업_로그_행이_늘지_않는다」·「P104_와_관리자_생성의_이메일에_CR_LF_탭이_있으면_422_이고_일감이_없다」·「Host_와_X_Forwarded_를_바꿔도_링크는_site_url_로_시작한다」, `PasswordResetLimitTest` 「큐가_넘쳐도_응답이_같고_WARN_한_줄_넷째부터는_있는_주소_없는_주소_모두_429」 | 8 |
| E2-4 옮기기 두 번 204, 쿠키 속성, 쿠키에서만 토큰, 422 뒤 쿠키 남음 | `PasswordResetApiTest` 「옮기기는_토큰을_쓰지_않는다_두_번_204」·「쿠키는_HttpOnly_SameSite_Strict_Path_하나_Max_Age_1800_이하」·「재설정_수행은_쿠키에서만_토큰을_읽는다_본문만이면_400」·「비밀번호_칸_오류_422_뒤에는_쿠키가_남고_고치면_204」 | 9 |
| E2-5 원문 없음·동시 204 하나·만료 경계(DB 시계)·재발급 무효·행 하나·비활성 무효·갱신 실패 시 미소모 | `PasswordResetTest` 「토큰은_43자_URL_안전_글자이고_DB_어느_칸에도_원문이_없다」·「새로_발급하면_이전_토큰은_무효_열_번_발급해도_행은_하나」·「만료_30초_전은_되고_1초_뒤는_무효_DB_시계」(해석 29 — 스펙의 「1초 전」을 여유 값으로)·「사용자_갱신을_실패시키면_토큰이_소모되지_않는다」, `PasswordResetApiTest` 「같은_토큰으로_동시에_두_번_보내면_204_는_하나」·「비활성_계정의_토큰은_무효이고_소모되지_않는다」·「사용자_갱신이_0행이면_400_이고_토큰은_남는다」 | 1·9 |
| E2-6 형식이 틀린 토큰은 같은 400·같은 문구 | `PasswordResetApiTest` 「형식이_틀린_토큰은_같은_400_같은_문구」, `PasswordResetTest` 「형식_검사는_43자_URL_안전_글자만」 | 1·9 |
| E2-7 강제 재설정 R6·R6 경쟁·self·재인증 먼저·세션 401·비활성 큐 비고 옛 링크 무효·토큰 실패 시 해시 그대로, 비활성화·P-109 의 토큰 지우기·0행이면 남김 | `ResetPasswordApiTest` 「강제_재설정_비superuser_가_superuser_보유자를_하면_403_r6_해시_기준_시각_그대로」·「강제_재설정_쓰기는_보유자가_된_대상에_0행이고_해시가_그대로」·「처리기의_R6_판정_뒤_쓰기_전에_admin_을_받으면_403_r6_이고_user_denied_행」·「처리기_판정_뒤_대상이_지워지면_404_이고_행이_없다」·「자기_계정이면_403_self_DB_그대로」·「재인증_창이_닫히면_404_self_R6_보다_재인증_403_이_먼저」·「활성_대상은_204_해시가_비고_세션이_끊기고_재설정_메일이_간다_요약_mail_queued」·「비활성_대상은_204_이고_큐가_비어_있다_재활성화_뒤_옛_링크는_무효」·「토큰_넣기를_실패시키면_해시가_비워지지_않는다」·「봉투에_실을_수_없는_주소의_계정은_409_이고_DB_그대로」(해석 4), `UserStatusTest` 「비활성화하면_재설정_토큰이_지워지고_재활성화_뒤_옛_링크는_무효」, `MeApiTest` 「P109_성공_뒤_그_전에_받은_재설정_링크는_무효」·「P109_쓰기가_0행이면_재설정_토큰은_남는다」, E2E `password.spec` 「강제 재설정: …」 | 11·13·22 |
| E2-8 `password_set` 생성 거짓·P-105 참·강제 거짓, 화면의 「비밀번호」 줄 | `ResetPasswordApiTest` 「상세의_password_set_은_생성_직후_거짓_P105_뒤_참_강제_재설정_뒤_거짓」, `UserDetailPage.test` 「비밀번호_줄은_password_set_참이면_정함_…」 | 12·20 |
| E2-9 세는 인코더 — BCrypt 모양 대조 한 번씩, 경고 없음 | `EmptyHashTest` 「빈_해시_없는_계정_틀린_비밀번호는_각각_BCrypt_모양_해시로_한_번_대조한다」·「기동_더미는_부를_때마다_다른_32바이트_난수로_만든다」(해석 33), `LoginTest` 「빈_해시_계정은_…_BCrypt_경고가_없다」 | 3 |
| E2-10 넘쳐도 응답 같음·WARN, 롤백 메일 없음, 세 번 뒤 `mail.failed`, 넘침 `dropped`(관리자 둘만) | `PasswordResetLimitTest` 「큐가_넘쳐도_응답이_같고_WARN_한_줄_…」, `UsersApiTest` 「롤백된_트랜잭션의_토큰_메일은_장벽_뒤에도_없다」, `MailQueueTest` 「세_번_시도_뒤_mail_failed_system_행_하나_주소와_서버_문장_없음」·「큐가_넘치면_생성과_강제_재설정은_mail_failed_dropped_행_하나_재설정_요청은_행이_없다」 | 6·8·10 |
| E2-11 세 메일 `text/plain` 한 파트, 디코딩 본문의 첫 주소가 토큰 링크·그 줄 전체 | `PasswordResetApiTest` 「재설정_메일은_text_plain_한_파트_첫_주소가_토큰_링크이고_그_줄_전체가_링크」, `UsersApiTest` 「생성은_비밀번호_칸_없이_201_이고_그_주소로_계정_생성_메일이_간다」, `ResetPasswordApiTest` 「활성_대상은_204_…_재설정_메일이_간다_…」, `MailTextsTest` 「토큰_메일_셋은_첫_주소가_토큰_링크이고_그_줄에_혼자다」 | 7·8·10·11 |
| E2-12 권한 20·어느 역할에도 없음·미사용 WARN 없음·TARGETS·창 닫힘에 해시·토큰 그대로 | `MigrationTest` 「V11_이_재설정_토큰_표와_user_reset_password_를_만들고_어느_역할에도_주지_않는다」, `LauncherTest` 「어느_API_도_쓰지_않는_권한_WARN_이_없다」, `ReauthTargetsTest` 「대상은_창이_닫히면_재인증_403_이고_DB_가_그대로다」(넓힌 `state()`)·「상태_문자열은_비밀번호_해시나_재설정_토큰이_바뀌면_달라진다」 | 1·11 |
| E2-13 `/api/site` 의 `mail_available`, 쿠키별 바이트 동일, 질의 수 그대로 | `SiteThemeApiTest` 「mail_available_은_메일_설정_있음과_같다」 + 기존 바이트·질의 수 시험 | 14 |
| E2-14 설치·새 사용자·비밀번호 찾기 폼의 NBSP·U+3000 | `email.test.ts`, `InstallPage.test`·`UserNewPage.test`(Task 16), `PasswordResetPage.test` 「이메일_칸은_username_이고_NBSP_를_빼고_보낸다」 | 16·18 |
| E2-15 조각 없으면 요청 없음, StrictMode 폼, 제출 400 알림 초점, E2E 토큰 누출 없음 | `PasswordNewPage.test` 「조각이_없으면_옮기기_요청_없이_무효_알림에_초점」·「StrictMode_로_감싸도_폼이_나온다」·「제출_400_이면_폼과_단추가_사라지고_무효_알림이_초점」, E2E `password.spec` 「재설정: …토큰이 없다」 | 17·22 |
| E2-16 E2E 재설정 흐름·다시 열면 무효 초점·두 번 눌러도 POST 하나 | E2E `password.spec` 「재설정: …」·「「링크 받기」를 두 번 눌러도 POST 는 하나」 | 22 |
| E2-17 비-superuser `user.create` 201, 「새 사용자」로 폼을 연다 | `UsersApiTest` 「비superuser_가_user_create_를_받으면_201」, E2E `users.spec` 「user.create 만 받은 비-superuser 가 새 사용자를 만든다」 | 15·21 |
| E2-18 「larger than 500 kB」 0줄, 공개 `index` kB 기록 | Task 20 Step 6·Task 23 Step 4 의 빌드 기록 | 20·23 |

## D86 대조 — 1-E2 에 닿는 행 (스펙 15절)

| D86 | 1-E2 에서 | 시험 |
|---|---|---|
| 1.1 세션 쿠키 속성 | 새 쿠키 `ondolithj_reset` 의 `HttpOnly`·`Strict`·경로 하나·1800·`Secure` 는 설치 값 | 「쿠키는_HttpOnly_…」, 「설치_값이_secure_면_재설정_쿠키에_Secure」 |
| 1.2 세션 재발급 | 재설정은 세션을 만들지 않는다(EQ32) | 「성공하면_…_세션을_만들지_않는다」 |
| 1.4 매 요청 기준 시각 | P-105·강제 재설정이 `GREATEST` 로 옮긴다 | 「성공하면_그_계정의_세션은_401…」, 「활성_대상은_204_해시가_비고_세션이_끊기고…」 |
| 1.5 없는 계정도 같은 비교 | 빈 해시도 BCrypt 한 번, P-104 요청 스레드는 계정을 안 본다 | 「빈_해시_없는_계정_틀린_비밀번호는…」, 「요청_스레드는_계정을_보지_않는다」 |
| 1.6 토큰 32바이트·SHA-256·1회·만료 | 재설정 표(1-E2 는 표 하나), 발급 때 이전 행 지움, 완료 때 형제 지움 | Task 1·9 의 T5·T6 시험, 「완료하면_그_사용자의_형제_토큰도_지운다」. 한계: 동시 발급 둘(`ponytail:`) |
| 1.7 재설정 응답이 계정·SMTP 와 무관 | 같은 204, 커밋 뒤 큐, 넘쳐도 같다 | 「있는_주소_없는_주소_비활성_주소에_같은_204」, 「큐가_넘쳐도_응답이_같고…」. 한계: 「메일 가능」은 공개(사이트 성질), 발송 지연의 추정 여지(해석 30) |
| 1.11 속도 제한 | `reset-ip:<IP>` 3/시간 | 「…넷째부터는_있는_주소_없는_주소_모두_429」. 한계: 시간 창 키 상한 공유(해석 30) |
| **1.12 프록시 뒤 IP** | **미해결 — Phase 4 배포 전 필수.** `reset-ip` 버킷과 새 작업 로그 행의 `ip` 가 같은 한계 | 없음 |
| 1.13 재인증 대상 | 강제 재설정 TARGETS, 생성 NOT_TARGETS 그대로, `state()` 넓힘 | `ReauthTargetsTest` |
| 1.16 비밀이 든 주소에서 그리지 않는다 | 조각 + 그리기 전 `replaceState`, 정적 라우트(1-E2 는 `/password/new` 하나) | E2E `password.spec` 「재설정: …토큰이 없다」, `resetToken.test`. 한계: 지우기 전 브라우저 기록(추정) |
| 1.18 강제 재설정이 비밀번호를 비우고 세션을 끊는다 | ✓. 「소셜 끊기」는 해당 없음 | 「활성_대상은_204_…」 |
| 1.19 자격증명 쓰기 한 문장·한 트랜잭션·`GREATEST` | P-105·생성·강제 재설정·비활성화·P-109(CTE) | 「사용자_갱신이_0행이면_400…」, 「토큰_넣기를_실패시키면…」, 「P109_쓰기가_0행이면…」. 한계: 잠금 순서 교착(해석 30) |
| 2.1 처리기 표시·기동 점검 | 공개 셋 `@PublicApi`, 강제 재설정 `@AdminPermission` | 기동 점검(백엔드 전체), 「어느_API_도_쓰지_않는_권한_WARN_이_없다」 |
| 2.3 R6 | 처리기 + 쓰기 WHERE 두 번 | 「…403_r6…」 셋 |
| 2.5 대량 할당 | `ForgotInput`·`TokenInput`·`CompleteInput`·`CreateUser` 고정 레코드 | 「본문의_email_user_id_는_읽지_않는다」, 「본문의_password_로는…」 |
| 3.1 CSRF | 새 POST 넷 모두 `csrf.spa()` | 「CSRF_헤더_없이_보내면_세_경로_모두_403_이고_토큰은_소모되지_않는다」(검토 I-5), E2E 빈 새 문맥(Task 17 Step 6, 20절 13) |
| 3.9 `Host`·`X-Forwarded-*` 불신 | 메일 링크는 `site.url` 만 | 「Host_와_X_Forwarded_를_바꿔도…」 |
| 5.10·6.6 비밀이 로그·화면에 없다 | 12절 표, `Letter`·`Issued`·`NewAccount`·`Forced`·입력 레코드 `toString` 가림 | 「흐름_뒤_앱_로그에_…」 둘, 「생성_응답_작업_로그_앱_로그에…」, 「세_번_시도_뒤…」, 「토큰과_비밀번호가_저장소와_캐시에_없다」. 한계: 재설정 쿠키 값이 토큰 원문(Phase 4 CDN 쿠키 로깅, 해석 30) |
| 7.16 무한 증가 | 재설정 표는 사용자 수 상한, 익명 행 없음, `dropped` 는 관리자 동작만 | 「열_번_발급해도_행은_하나」, 「P104_를_되풀이해도…」, 넘침 시험 |
| 8.5 외부 동시 수 | 발송 스레드 하나·큐 100 | `MailQueueTest` |

## 1-E3 에 넘기는 인터페이스

| 이름 | 1-E2 가 두는 것 | 1-E3 이 더하는 것 |
|---|---|---|
| `PasswordReset` | 재설정 표 하나의 `issue`·`revoke`·`check`·`complete`·`hash`·`issueFor`·`create`·`force`·`letter`, `MINUTES` | 표 이름·만료를 받게 넓혀 확인 표(V12, 24시간)를 쓴다(6.2.2). 가입 링크 일감의 「활성 ∧ 빈 해시」 발급 |
| `MailQueue.Kind`·`enqueue` | 세 종류, 편지 함수, 설정 판정 먼저, 넘침 규칙 | `signup_link`·`signup_exists`·`signup_verify`(익명 — `recordsDrop` 거짓) |
| `MailTexts` | 3·4·5번, `siteOrDefault` | 1·2·7번 |
| `EmailCheck` | 서버 판정 하나 | P-103 이 쓴다 |
| `resetToken.ts` | `/password/new` 하나 | `/verify` 경로(모듈 변수 → 확인 POST 본문) |
| `PasswordNewPage` | 상태 넷(옮기기 400 만 무효) | 폼 설명의 가입 문장(N-26) |
| `CountingEncoder`·`LoginUser.of`·`AuthConfig.manager`·`AuthConfig.standIn` | T3 | 가입 BCrypt 셈(T2), 로그인 403 |
| `hourlyLimiter`·`RateLimitProperties` | `resetIpPerHour` | `signupIpPerHour`·`verifyResendPerHour` |
| `/api/site` | `mail_available` | 칸 넷 |
| `FakeSmtp`(공개)·`AuthFixture.drainMail()`·E2E `link`·`useMailbox`·`setPasswordByLink` | 받기·멈춤·QUIT 무응답·디코딩 도우미 | 가입 흐름 시험 |

## 자체 검토

1. **스펙 범위**
   - 0.2 의 1-E2 줄을 Task 1~22 가 덮는다.
     - V11·토큰·발송 큐·재시도·`mail.failed`(`dropped`)·P-104·옮기기·P-105·강제 재설정·링크 생성·메일 없음 409
     - Q21 해제·T3·I-7·`password_set`·M-7·`/api/site`·이메일 공용 스키마·프런트 화면 넷·로그인 링크
   - 3.6 의 1-E2 행 다섯과 이름표, 3.7 의 1-E2 행(권한·R6·자기 계정·`ReauthTargetsTest` TARGETS·`state()`), 13.2 「1-E2」 후보 전부, 13.3 의 1-E2 행 전부가 있다.
   - 넘어온 ①~⑧
     - ① Task 4·해석 1, ② 해석 4·Task 11, ③ Task 2·해석 3, ④ Task 7
     - ⑤ Task 5(`recordSystem`)·Task 6(큐)·Task 9(`record(UUID,…)`), ⑥ Task 13·해석 15·Task 23 Step 3
     - ⑦ Task 21, ⑧ Global Constraints
   - 경계: 가입·확인·V12·A-201·메일 1·2·7번은 어느 Task 에도 없다 — 의도다.
2. **보안 Red 시험**(Task 마다 하나 이상)
   - 한 번만 소모·`UPDATE … RETURNING` 원자성·형제 지움: 1·9
   - 해시만 저장: 1
   - 존재 비노출(같은 204·요청 스레드·넘쳐도 같다): 8
   - IP 제한기: 8
   - 링크 호스트 `site.url`: 7·8
   - CSRF 없는 공개 POST: 9
   - 강제 재설정 세션 무효화·R6(함수·HTTP 경쟁)·한 트랜잭션·봉투 주소 409: 11
   - Q21 해제 전제 1~5: 10·3·11·8, 대조는 Task 15 Step 0
   - 빈 해시 로그인 불가(두 겹 각각): 3·10
   - I-7: 13, 비활성화 경쟁(`FOR SHARE`): 8
   - 토큰 누출: 17·22
3. **멈춤 조건**
   - V11 번호(1), 봉투·문구 충돌(2), pre-check 순서(3)
   - 실행기 근거·멈춤·장벽 거부·종료(6)
   - `pg_stat_statements`·CORS(8), `CookieManager`(9), 지연 트리거·계획 밖 시험(10), CTE 순서(13)
   - 해제 전제(15), 빈 새 문맥 CSRF(17), multipart(21), 계획 밖 시험(23)
4. **이름 일치**: Task 사이에서 다음 이름을 맞췄다.
   - 서버
     - `PasswordReset.MINUTES`·`issue`·`revoke`·`check`·`complete`·`Completed`·`hash`·`issueFor`·`Issued`·`create`·`NewAccount(id, email, token)`·`force`·`Forced`·`letter`·`wellFormed`
     - `EmailCheck.error`·`normalize`·`envelopeSafe`
     - `MailQueue.Kind`(`key()`·`recordsDrop()`)·`Letter`·`enqueue`·`MailSettings.configured`·`MailLinks.link`·`MailTexts.Text`·`siteOrDefault`
     - `OperationLog.recordSystem`·`record(UUID, …)`·`Action.MAIL_FAILED`·`AUTH_PASSWORD_RESET`·`USER_RESET_PASSWORD`·`ApiErrors.tooMany(long)`
     - `RateLimitProperties.resetIpPerHour`·`AuthConfig.manager`·`AuthConfig.standIn`·`LoginUser.of`·`UsersController.refusal`
   - 시험: `CountingEncoder`(`encodes`·`bcryptMatches`·`encodedRaw`·`reset`)·`AuthFixture.drainMail`·`FakeSmtp.Script.holdGreeting`·`silentQuit`·`release`·`Received.text`·`firstLink`·`TestHttp.post(…, Map)`
   - 프런트·E2E: `emailSchema`·`captureResetToken`·`peekResetToken`·`clearResetToken`·`PasswordNewPage`·`PasswordResetPage`·`ResetPasswordButton`·`Mailbox.link`·`useMailbox`·`setPasswordByLink`
5. **Task 번호 정합**: 검토 M-15 로 Task 5 를 나눠 6 이후가 하나씩 밀렸다. 해석(9·11·14·20·21·22·23·26)·자리 가정 정정 표·Review Focus·각 Task 의 상호 참조·완료 기준 대조표·D86 표·멈춤 조건 목록의 번호를 새 번호로 다시 맞췄다.
6. **시험 이름**
   - 모든 Java 시험 이름이 글자(한글·영문)로 시작하는 Java 식별자다(숫자로 시작하는 이름 없음 — 1-E1 의 `169_254_…`·`1E1_흐름_…` 교훈).
   - 검토가 찾은 `422_면_…` 은 `비밀번호_칸_오류_422_뒤에는_쿠키가_남고_고치면_204` 로 바꿨다.
   - 프런트 `it("…")`·E2E `test("…")` 이름은 문자열이라 숫자로 시작해도 된다.
7. **기존 호출처**: 공용 타입은 바꾸지 않는다(`ConfirmButton`·`useSave` 그대로). `MailQueue.enqueue` 는 `void` 로 둔다(해석 6). 시그니처가 바뀌는 서버 함수는 셋이다.
   - `refuse` — 호출처 둘을 같은 Task 에서 고친다
   - `LoginUser` 생성자 — 호출처 `of` 하나
   - `CreateUser` 레코드 — 시험 도우미를 같은 Task 에서 고친다
8. **분량**
   - Task 23개다. 스펙 24절 가늠(15, 독립 검토로 늘어남)보다 많다. 큰 단위를 나눴기 때문이다: 가짜·기록기와 큐, 큐와 문구, P-104 와 P-105, 강제 재설정과 상세 칸, 조각 화면과 찾기 화면, E2E 둘.
   - 코드 블록은 없다. 시그니처·SQL 자리(스펙 절 번호로 가리킨다)·시험 이름·단언·명령만 적었다.
   - 화면·API·로그·메일 문구는 Global Constraints 한 곳에만 두고 Task 는 가리킨다.
