# Phase 1-E3 회원가입(두 방식)·이메일 확인·로그인 미인증 403·가입 닫기 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 가입을 닫지 않았고 메일이 설정된 사이트(또는 이메일 인증을 끈 사이트)에서는 누구나 `/signup` 에서 가입한다. 인증이 켜져 있으면 관리자가 고른 방식으로 첫 로그인 전에 메일함을 증명한다. 링크 방식(기본)은 메일 링크에서 비밀번호를 정하고, 비밀번호 방식은 `/verify` 에서 가입 비밀번호를 다시 넣는다. 확인 전 로그인은 403 이고 확인 메일을 다시 보낸다. 관리자는 A-201 에서 인증·방식·가입 닫기를 고르고, A-402 에서 「이메일을 확인하지 않은 계정」을 본다.

**Architecture:**
- 서버
  - `shared/AuthSettings`: 설정 키 셋을 3.1 규칙으로 읽는 순수 함수 하나(N-28). `MailSettings.state` 꼴이다.
  - `account/EmailVerification`: 확인 표(V12)의 수명을 맡는다 — 발급·읽기·소모, 편지, 「가입 확인」 일감, 로그인 403 갈래.
  - `account/SignupController`(P-103 세 갈래), `account/VerifyController`(P-112).
  - 1-E2 부품을 그대로 쓴다: `PasswordReset`(가입 링크 발급 하나 더함)·`MailQueue`(종류 셋)·`MailTexts`(1·2·7번)·`EmailCheck`·`hourlyLimiter`·`CountingEncoder`·`FakeSmtp`·`drainMail`.
  - 로그인은 대조가 맞은 뒤·세션 전략 앞에서 미인증 403 을 낸다. 공유 `AuthenticationManager` 에는 넣지 않는다.
  - A-201 저장에는 칸 셋·조건부 재인증·켜기 세션 끊기·요청자 409 가 더해진다.
- 프런트
  - 조각 모듈이 `/verify` 도 옮긴다. `/signup`·`/verify` 는 `PublicShell` 안의 `lazy` 화면이다.
  - 로그인·공개 머리글에 「회원가입」 링크, A-201 칸 셋, A-402 경고 줄을 더한다.
- 마이그레이션은 `V12__signup.sql` 하나(인덱스·확인 표·백필)이고 권한 수는 20 그대로다. **새 의존성이 없다**(서버·프런트·시험 모두 — `MockHttpServletRequest` 는 이미 있는 `spring-boot-starter-webmvc-test` 의 spring-test 다).

**Tech Stack:** Spring Boot 4.1.2, Java 25, Spring Security 7.1.2, Spring Session JDBC, Angus Mail 2.0.5, PostgreSQL 18, React 19.3.1, React Router 8.5.1, TanStack Query 5.107.1, react-hook-form 7.92.0 + zod 4.6.7, Vitest 5.1.0, Playwright 1.65.0. 판은 1-E2 계획과 같다(이 계획은 판을 바꾸지 않는다).

**Spec:** `docs/superpowers/specs/2026-12-05-phase1e-accounts-design.md`
- 범위는 **7절(1-E3 전체)**이다.
- 함께 보는 절
  - 0.2 의 1-E3 줄과 배치 조건, 3.1(키 셋)·3.4(「가입 가능」)·3.5(`signup-ip`·`verify-resend`)·3.6(1-E3 행)·3.7(A-201·P-112)
  - 5.4 의 「1-E3 부터」 열, 6.2.2 끝·6.2.3·6.2.4 의 P-103·P-112 행, 6.3 일감 표의 1-E3 행, 6.7 끝·6.13.4 의 가입 문장, 6.13.5·9.2 의 1-E3 문장
  - 8절 1·2·7번, 9.1·9.2 의 1-E3 행, 10절, 11절(T1·T2·T3·T5·T6·T8·T9·T10·T18·T19·T23·T24·T25·T31·T33·T34·T35)
  - 13.2 「1-E3」, 13.3 의 1-E3 행, 14절 E3-1~15, 15절, 16절 N-17·N-20·N-21·N-23~N-32, 19·20(13·14·21~31)·21~23절
- 결정 문서 `docs/decisions.md`
  - 「Phase 1-E 결정」의 「머지된 동작을 바꾸는 스펙 변경」 표. 로그인·A-201·로그인 성공 기록(U-E4) 행이 이미 있다.
  - 「보안 재결정 2」
  - 「Phase 1-E2 구현 결과」의 해석 25·26, 20절 26, 「1-E2 최종 검토」 Minor 1
- 사용자 확인 임시 기본값(19절)으로 시작한다: S-3a 끄기 남김, S-3b 확인 화면이 비밀번호를 받고 P-113 없음, S-3c 기본 링크 방식, U-E4 `admin.access` 보유자만 기록.
- Task 에이전트는 먼저 ledger 의 dev-rules.md 를 읽는다.

**메모리 측정은 Phase 1 이 끝난 뒤 한 번에 한다**(사용자 지시 2026-12-03). 이 계획에 측정 Task 는 없다.

## Global Constraints

이어받는 것(1-E2 계획 Global Constraints 그대로 — 여기에는 줄이기만 했다)
- 저장소는 PUBLIC 이다. 시험 주소는 소문자 `*@ondolith.test` 다. 대소문자 벡터도 최상위 도메인은 소문자로 쓴다(`A@Ondolith.test`). 서버 거절 문장 속 주소는 `someone@example.test` 다.
  - 비밀번호: `AuthFixture.PASSWORD`, 새 값은 `signup-pass-3f9a-not-real`·`other-pass-8d2c-not-real`. E2E 는 `e2e-signup-pass-not-real`·`e2e-other-pass-not-real`.
  - 토큰 원문은 시험이 받은 메일에서만 꺼낸다. 단위 함수 시험(`EmailVerificationTest`·`PasswordResetTest`)만 `issue` 의 반환값을 쓴다.
- TDD 로 한다: Red 를 눈으로 본 뒤 구현한다. 단언 완화·skip 은 금지다.
- **시험 범위(사용자 지시)**
  - Task 는 자기 Step 이 적은 클래스·파일만 돌린다. 백엔드 전체·프런트 전체·E2E 전체는 Task 13 에서만 돈다.
  - 변이는 각 Task 의 「변이」 줄에 적은 보안 논리에만 건다: 토큰·인증·열거 방지·제한기·CSRF·미인증 로그인 차단·조건부 재인증. 문구·UI 에는 걸지 않는다. 처음부터 Green 인 보안 시험은 그 변이로 Red 를 한 번 본다.
- 무거운 작업(빌드·Testcontainers·브라우저)은 한 번에 하나만, `nice -n 19` 로 돌린다. Java 명령은 `mise x --` 를 붙인다.
- 시험 명령
  - 백엔드: `cd src/back && nice -n 19 mise x -- ./mvnw -q -B test -Dtest='<클래스,…>'`
  - 프런트: `cd src/front && nice -n 19 npx vitest run <경로…>`, 그다음 `npm run typecheck`
  - E2E: `cd src/back && nice -n 19 mise x -- ./mvnw -q -B -DskipTests package` 를 먼저 한 뒤 `cd src/front && nice -n 19 npx playwright test <파일…>`
- 불안정 시험 `MediaApiTest`·`InstallApiTest` 는 고치지 않는다. 실패하면 그 클래스만 한 번 다시 돌리고 결과를 적는다.
- 시험 HTTP·가짜 SMTP 는 `127.0.0.1` 에서만 쓴다.
- 오류는 Problem Details, JSON 은 snake_case, 422 는 `errors{칸: 문구}` 다. `detail` 은 코드 상수다.
- `operation_logs` 는 지울 수 없다. 행 단언은 새 계정으로, 증분으로 한다. 기록기를 부르는 처리기에는 `@Transactional` 을 달지 않는다(쓰기는 `TransactionTemplate`, 기록·큐는 커밋 뒤).
- **`auth.%` 설정 행을 바꾸는 시험은 `finally` 에서 그 행을 지운다**(SQL 이든 A-201 이든). `mail.%` 를 `finally` 에서 `f.mail(…)` 로 돌리는 1-E2 규칙과 같은 꼴이다.
  - 고정물이 클래스마다 하나라, 남긴 값은 같은 클래스의 뒤 시험을 닫힌 사이트·인증 끔 사이트에서 돌게 한다(차례에 기대는 실패).
  - A-201 의 「켜는 저장」은 DB 의 모든 미확인 계정 세션을 끊는다. 같은 클래스에서 미확인 계정의 살아 있는 세션을 기대하는 시험은 켠 뒤에 그 세션을 만든다.
- **고정 창 경계**: 시간 창·분 창 한도를 세는 시나리오는 기존 꼴로 경계를 넘은 실패만 한 번 다시 돈다.
  - 시간 창: `MailApiTest.withinOneHour`. 분 창: `RateLimitTest.withinOneWindow`.
  - 도우미는 패키지 전용이라 `account` 시험에는 `PasswordResetLimitTest:67` 처럼 열 줄을 옮겨 둔다.
  - 시나리오는 계정·주소를 스스로 새로 만든다(다시 돌 때 겹치지 않게).
- **API 모양을 바꾸는 커밋은 그 커밋 안에서 맞춘다.** `OpenApiFileTest` 의 목록을 고치고 `OpenApiFileTest` 실행 → `cd src/front && npm run gen:api` 로 `openapi.json`·`schema.d.ts` 를 다시 만든다.
- 작업 파일(빌드 출력·grep 결과)은 저장소 밖 스크래치에 두고 끝나면 지운다.
- 커밋
  - 메시지는 `가입 N: …`(한국어)다. 커밋 전에 `bash scripts/check-public.sh <바뀐 파일>` 이 exit 0 이어야 한다. push 하지 않는다.
  - 트레일러는 실행 세션 지시가 이 계획보다 우선한다. 지시가 없으면 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>` 를 단다.

1-E3 에서 정한 것(스펙 그대로)
- 마이그레이션 `V12__signup.sql` = 스펙 7.1 의 SQL(목록 인덱스·`email_verification_tokens`·백필). 첫 줄은 `-- Phase 1-E3: …` 주석이다. 권한 수 20 그대로.
- 경로(N-1): `POST /api/account/signup`(P-103), `POST /api/account/verify`(P-112), 화면 `/signup`·`/verify`. 둘 다 `@PublicApi` 다.
- 설정 키(3.1): `auth.email_verification_required`·`auth.signup_method`·`auth.signup_closed`.
  - 읽기 규칙: 행이 없으면 켬·`link`·받음. 그 밖의 값은 강한 쪽인 켬·`link`·닫힘이다.
  - 읽는 곳 넷(`/api/site`·가입·로그인 403·A-201 견주기)은 모두 `AuthSettings.of` 하나로 읽는다.
- `/api/site` 새 칸(7.6): `signup_open`·`email_verification_required`·`signup_method`·`signup_closed`. 같은 `IN (…)` 한 질의 안이다.
- 버킷(3.5)
  - `signup-ip:<IP>` 시간당 5. 속성 `ondolithj.rate-limit.signup-ip-per-hour`.
  - `verify-resend:<사용자 id>` 시간당 3. 속성 `ondolithj.rate-limit.verify-resend-per-hour`.
  - P-112 는 로그인 키(`login-ip:<IP>`·`login-account:<이메일>`, 분 창)를 같은 문자열로 쓴다.
- 확인 토큰: 재설정 토큰과 같은 모양(43자, SHA-256 만 저장)이다. 만료는 DB 시계로 `now() + interval '24 hours'`, 상수 `EmailVerification.HOURS = 24`. 링크는 `{기준}/verify#{토큰}`, 쿠키·옮기기 없이 확인 POST 본문으로 간다.
- 로그인 미인증 403: problem `type` 은 `urn:ondolithj:problem:email-unverified`, `detail` 은 9.2 의 그 행이다. 세션 전략·`saveContext`·`reauth.stamp`·`auth.login` 이 없다.
- 메일 종류 낱말(`MailQueue.Kind.key()`): `signup_link`·`signup_exists`·`signup_verify`. 셋 다 `recordsDrop` 이 거짓이다.
- 작업 로그
  - `auth.login` 은 로그인 시점 `actor.permissions()` 에 `admin.access` 가 있을 때만 남긴다(EQ25).
  - A-201 의 `settings.update` 요약은 바뀐 키 이름을 3.1 표 차례로 `,` 로 잇는다.
  - 남기지 않는 것: P-103(세 갈래), P-112, 로그인 403·재발송, 회원 로그인 성공.
- 고정 문구 — 스펙 문장을 **그대로** 쓴다(이 계획에 다시 적지 않는다)
  - API: 9.2 의 1-E3 행 넷 — P-103 닫힘 403, 로그인 403, P-112 비밀번호 422, A-201 켜기 409·방식 422. 생성 409 에는 1-E3 문장을 덧붙인다. P-112 400 은 `PasswordResetController.INVALID` 상수를 쓴다.
  - 메일: 8절 1·2·7번의 제목·본문. 토큰 링크는 첫 주소이고 그 줄에 혼자다.
  - 화면
    - `/signup` 세 모양·결과 다섯 갈래·오류: 7.9
    - `/verify` 상태 표: 7.9
    - A-201 칸·설명·경고: 7.6·7.8
    - A-402 경고 줄: 7.6
    - P-105 폼 설명의 가입 문장: 6.13.4
    - 새 사용자 메일 없음 안내의 1-E3 문장: 6.13.5
    - A-205 `missing` 의 「1-E3 부터」 열: 5.4
    - 알림: 9.1 의 1-E3 행
- 고정 문구 — 이 계획이 정한 것(해석 22 의 Ruling 후보 R1 에 묶는다)
  - A-201 재인증 대화상자: 제목 「사이트 설정을 저장할까요?」, 설명 「이메일 인증을 끄려면 비밀번호를 다시 확인합니다」
  - 앱 로그 INFO: 「가입 요청」(7.4)·「이메일 확인」(7.5)은 스펙 문구다. 로그인 403 은 「이메일 확인 전 로그인」(스펙이 「INFO 한 줄」만 정했다). 셋 다 주소·IP·토큰이 없다.
  - `/signup` 의 그 밖 상태: 1-E2 `/password/reset` 의 「요청을 처리하지 못했습니다. 새로 고침한 뒤 다시 시도하세요」를 다시 쓴다.
- 접근성(10절): 1-E2 계획의 「접근성」 줄 그대로다. 공개 화면의 실패 알림은 초점을 옮기고, 비밀번호 칸에 `maxLength` 를 달지 않고, `aria-disabled` + 「처리 중…」을 쓰고, 동기 잠금(`useRef`)을 두고, 비밀번호·토큰 POST 에 `useMutation` 을 쓰지 않는다. 링크는 `=== true` 일 때만, 폼은 `=== false` 일 때만 막는다(N-20).
- 1-E3 가 **하지 않는 것**: P-113, 가입 경로 칸, R10(미인증 계정 부여 거절), 소셜, 메일 정리 작업(M-6), 메모리 측정.

## 스펙 해석(스펙이 침묵하거나 코드와 갈리는 곳 — 「Ruling 후보」는 사용자 확인 전)

1. **확인 토큰 코드는 새 파일 `account/EmailVerification` 이다.**
   - `PasswordReset` 의 `newToken`·`wellFormed`·`hash`(패키지 static)를 다시 쓴다.
   - SQL 은 재설정 표와 같은 꼴이고 표 이름·만료만 다르다(6.2.2 「같은 문장이고 표 이름·만료만 다르다」).
   - 6.2.2 끝의 「토큰 코드를 표 이름·만료를 받게 넓힌다」를 매개변수화로 읽지 않는다. 읽기 검사가 확인 표에서는 (id, email) 을 돌려주고, 발급 조건도 다르다.
   - 되돌리는 비용: SQL 네 줄을 표 enum 하나로 모으기.
2. **설정 읽기 한 함수는 순수 함수 `AuthSettings.of(Map)` 다**(`MailSettings.state(values, seal)` 꼴).
   - `/api/site`·가입은 자기 한 질의의 값으로 부른다 — 질의 수가 늘지 않는다(N-25·E3-11).
   - 로그인 403·A-201 은 `AuthSettings.read(jdbc)`(키 셋 한 질의)를 쓴다.
   - 넷이 한 함수인지는 Task 7 의 E3-11 시험이 한 번에 본다.
3. **로그인 403 의 자리**
   - 계정 질의 한 곳(`AuthConfig`)에 `email_verified_at IS NOT NULL AS verified` 를 싣고 `LoginUser.verified()` 로 넘긴다. 질의가 늘지 않는다.
   - `authenticate` 성공 뒤 `!verified` 일 때만 `EmailVerification.loginBlocked(id)` 가 설정을 한 번 읽는다(7.3 「값은 대조가 맞은 뒤 한 번」).
   - 재발송은 「메일 설정 있음」 → `verify-resend` 버킷 → 일감 차례다. 메일이 없으면 버킷을 태우지 않는다.
   - 403 갈래는 공유 `AuthenticationManager` 밖이다.
   - `auth` → `account` import 가 생겨 패키지 순환이 된다(이미 `account` → `auth`). ArchUnit 이 없어 컴파일된다. 되돌리는 비용: `loginBlocked` 를 `auth` 로 옮기고 일감만 넘기는 함수 하나.
4. **세는 인코더는 컨텍스트 빈이 아니라 처리기 생성자로 넣는다.**
   - `Launcher.startRunning` 에는 빈을 바꾸는 길이 없다. 그래서 시험이 `SignupController` 를 `f.ctx` 의 빈 + `CountingEncoder` 로 직접 만들고 `MockHttpServletRequest`(원격 주소 `127.0.0.1`)로 부른다.
   - 새 인스턴스라 셈은 0 에서 시작한다. **1-E2 가 넘긴 「기동 +1·첫 인증 +1」(20절 26)은 이 셈에 닿지 않는다.** 그 기준값은 세는 인코더를 컨텍스트 빈으로 셀 때만 쓴다. 호출마다 `reset()` 뒤 증분을 본다.
   - 확인 API 의 「인코더를 부르지 않는다」(13.2 셈 ②)는 세는 `AuthenticationManager`(호출 수를 세는 람다)로 본다. `AuthConfig.manager` 는 `auth` 패키지 전용이라 `account` 시험이 닿지 않는다. 관리자를 부르지 않으면 BCrypt 도 없다.
5. **버킷 시험 고정물**(1-E2 해석 12 꼴)
   - 주 고정물(`SignupApiTest`·`VerifyApiTest`)은 `--ondolithj.rate-limit.signup-ip-per-hour=100000` 으로 띄운다. 시험 HTTP 가 모두 `127.0.0.1` 이라 기본 5 면 한 클래스 안에서 막힌다.
   - 「여섯째 429」와 T33(로그인 버킷 공유)은 기본 한도 고정물 `SignupLimitTest` 에 둔다. 그래서 `AuthFixture.startWith` 를 public 으로 바꾼다(한 낱말).
   - P-112 는 `LoginController.limit` 를 쓸 수 없다. 7.5 가 IP 검사와 계정 검사 사이에 토큰 검사를 둔다. 키 문자열을 같게 쓰고 T33 시험이 지킨다.
6. **「가입 처리기는 settings 를 한 번 읽는다」는 `pg_stat_statements` 로 센다.**
   - 발송 스레드도 일감마다 settings 를 읽는다. 그래서 `f.drainMail()` 로 앞 일감을 비운 뒤, 일감이 없는 「끔 갈래 새 주소」로 한 번 보낸다.
   - 기대: `FROM settings` 질의의 calls 증분이 1.
7. **가입 링크 일감은 사용자 행을 `FOR SHARE` 로 읽는다**(1-E2 해석 26 과 같은 경쟁 — 비활성화가 재설정 토큰을 지운다).
   - 쓰는 함수는 `PasswordReset.issueForSignup` 이다.
   - 확인 표 일감(`EmailVerification.issueFor`)에는 두지 않는다. 비활성화는 확인 표를 지우지 않는다(N-27).
8. **일감의 `target`**
   - 가입 링크·가입 확인은 새 계정 id 다. `recordsDrop` 이 거짓이라 넘침 행은 없다 — 1-E2 해석 25 가 지키는 꼴.
   - 가입 시도 알림은 null 이다. 요청 스레드가 계정을 보지 않고, 발송 스레드가 `SELECT id, email FROM users WHERE email = ?`(활성·비활성)로 찾아 저장된 주소로 보낸다.
9. **Ruling 후보(사용자 확인 전) R2 — 익명 가입 일감 셋의 최종 실패도 `mail.failed` 행을 남긴다.**
   - 사실: `MailQueue.failed` 는 `recordsDrop` 과 무관하게 편지의 userId 로 남긴다.
   - 3.6 의 종류 목록(`signup_*`)과는 맞고 11절 T24 「익명 요청은 작업 로그에 없다」와는 어긋난다. 1-E2 최종 검토 Minor 1 이 익명 종류 셋으로 넓어진 것이다.
   - 그대로 둔다. `signup-ip` 시간당 5·`verify-resend` 시간당 3 이 묶는다.
   - 되돌리는 비용: `failed` 의 조건 한 줄과 시험 하나.
10. **`MailQueue.Kind` 셋을 더하면 `PasswordReset.letter` 의 switch 가 컴파일되지 않는다.**
    - 같은 Task(3)에서 고친다. `SIGNUP_LINK` 만 그 함수가 만들고, `SIGNUP_EXISTS`·`SIGNUP_VERIFY` 는 `IllegalArgumentException` 이다(부르는 곳 없음).
11. **조각 모듈은 이름을 그대로 둔다.**
    - `captureResetToken` 이 `/verify` 의 조각도 옮긴다. 경로는 정확히 같을 때만 옮긴다.
    - 확인 토큰은 둘째 변수에 두고 `peekVerifyToken`·`clearVerifyToken` 으로 읽고 비운다. 재설정 화면은 확인 토큰을 읽지 않는다.
    - 기존 호출처·시험 스무 곳을 바꾸지 않으려는 것이다. 되돌리는 비용: 이름 바꾸기.
12. **`UserMenu` 는 관리자 머리글에도 쓰인다**(`App.tsx:74`). 7.9 는 관리자 머리글의 「회원가입」을 막는다. 그래서 `UserMenu({ signup })` prop 으로 공개 셸(`PublicShell`)만 켠다.
13. **A-201 재인증 대화상자는 지금 코드로는 열리지 않는다**(20절 28 의 결과).
    - `SettingsForm` 은 일반 `Button` 으로 보낸다. 대화상자는 `ConfirmButton` 만 그린다(`open = asked || save.reauthNeeded`).
    - `ConfirmButton submit`(`MailPage.tsx:181` 꼴)으로 바꾼다. 대화상자 문구는 R1 에 묶는다.
14. **A-201 의 참·거짓 칸에 다른 형이 오면**
    - `"maybe"`·객체는 400 을 단언한다.
    - `"true"`(문자열)·`1` 은 Jackson 3 의 강제 변환에 달렸다. 실제 상태를 사실로 적는다(400 이거나, 204 이고 저장값이 `true`/`false` 중 하나).
    - 스펙의 「아니면 400」은 그 사실과 함께 결정 문서에 적는다.
15. **A-201 저장 꼴**
    - `name` 은 지금처럼 필수다. 새 칸 셋만 「빠지거나 null 이면 그대로」다(N-21).
    - 저장 값은 문자열 `true`·`false`·`link`·`password` 이고, 키마다 「값이 바뀐 행만 돌려받는」 UPSERT 한 문장이다.
    - 손으로 넣은 `yes` 를 `true` 로 저장하면 값이 바뀐 것으로 보고 요약에 든다.
16. **`/signup`·`/verify` 는 한 마디라 `/:slug` 와 겨룬다** — 20절 14 가 이번에는 해당한다. `App.test` 두 줄이 화면을 본다. 두 낱말은 이미 예약 slug 다.
17. **업그레이드 시험은 `MigrationTest` 에 둔다**(13.2 의 자리). 차례:
    1. `AuthFixture` 의 컨테이너를 먼저 띄운다.
    2. Flyway `target("11")` 까지 올린다.
    3. 인증 시각 NULL 인 admin 계정을 넣는다.
    4. `f.start(false)` 로 띄운다 — 운영 컨텍스트가 V12 를 올린다.
    - 확인: testcontainers 2.0.5 의 `GenericContainer.start()` 는 이미 떠 있으면 곧바로 돌아온다(javap, `containerId != null → return`).
18. **`AuthFixture.user()` 기본 「인증됨」은 Task 1 에서 한다**(로그인 403 의 Task 5 보다 앞).
    - 인증 시각 NULL 계정은 시험이 `UPDATE users SET email_verified_at = NULL WHERE id = ?` 한 줄로 만든다. 고정물 인자를 늘리지 않는다.
    - 센 숫자(계획 작성 때, `src/back/src/test/java` 에서)

      | 무엇 | 숫자 | 명령 |
      |---|---|---|
      | `f.user(` 를 부르는 시험 파일 | 29개(호출 160) | `grep -rln '\.user(' --include='*.java' .`, `grep -rn '\.user(' --include='*.java' . \| wc -l` |
      | 그 가운데 로그인하는 파일 | 27개(`PasswordResetTest`·`PasswordResetLimitTest` 만 로그인하지 않는다) | 위 목록과 `grep -rln 'loginAs\|api/auth/login'` 의 교집합 |
      | 기본값 때문에 단언이 바뀌는 파일 | 1개 — `PasswordResetTest:138` 「…인증_시각은_비었을_때만_채운다」가 `f.user` 계정의 NULL 을 단언한다 | `grep -rn 'verified' …` |

    - 「약 24」는 맞지 않는다. 고정물 한 줄이 27개 파일을 지키고, 실제로 단언이 바뀌는 곳은 위 하나다.
19. **EQ25**: `OperationLogTest:61` 은 계정에 `operator` 를 준다(13.3 ★ 의 첫 갈래). 회원 시험은 `LoginTest` 에 새로 둔다.
20. **P-112 의 빈 값**
    - `password` 가 null 이면 빈 문자열로 대조한다(실패 → 422). 토큰 null·칸 없음은 400 이다.
    - 20절 29: 읽기 검사가 `u.is_active` 를 보므로 비활성 계정은 400 이다. 검사와 대조 사이에 비활성화되는 경쟁만 422 다 — 시험하지 않고 사실로 적는다.
21. **화면의 `useSave` 쓰임**
    - `/verify` 는 `useSave` 를 쓴다. P-105 꼴이고, 성공은 `/login` 의 알림이다. 그 밖 상태는 `useSave` 기본 문구다.
    - `/signup` 은 쓰지 않는다. 결과가 같은 주소의 새 `h1` 이다(1-E2 해석 17).
    - 로그인 화면의 `email-unverified` 403 은 지금 코드(204·429 가 아니면 서버 `detail` 알림 + 초점)가 이미 그린다. 시험만 더한다(처음부터 Green — 회귀 방지).
22. **Ruling 후보(사용자 확인 전) R1 — 문구 묶음.**
    - 20절 27 의 「UX 문구 — 구현 때 확인」 전부를 스펙 초안 그대로 쓴다.
      - 메일 7번·`/verify` 의 「가입할 때 정한 비밀번호」를 그대로 둔다. 다만 인증 끔 동안 가입한 뒤 P-109 로 바꾼 회원에게는 맞지 않는 문장이다.
      - 메일 2번에 「이메일 확인을 마치지 않았다면…」을 더하지 않는다.
    - 이 계획이 정한 문구 셋(Global Constraints)도 같은 묶음이다.
23. A-402 경고 둘째 문장의 조건은 `/api/site` 의 `email_verification_required === true` 다.
24. **E2E 공백**: Task 11 이 A-205 `missing` 문구와 `e2e/mail.spec.ts:24` 를 같은 커밋에서 바꾼다. E2E 는 Task 12 에서 돈다.

## 스펙·이전 문서의 자리 가정 정정(코드에서 확인)

| 가정 | 실제 | 이 계획 |
|---|---|---|
| 20절 28 「A-201 폼이 `useSave` 를 쓰면 대화상자가 열린다」 | `useSave` 는 쓰지만 대화상자는 `ConfirmButton` 만 그린다 | 해석 13 |
| 7.9 「공개 머리글 `UserMenu`」 | 관리자 머리글도 같은 컴포넌트 | 해석 12 |
| 13.2 「`MigrationTest` 업그레이드 로그인」 | `MigrationTest` 에는 앱이 없다 | 해석 17 |
| 13.2 「세는 인코더 셈 ②」(확인 API) | `AuthConfig.manager` 는 패키지 전용 | 해석 4 |
| 20절 26 「T2 기준값 기동 +1·첫 인증 +1」 | 컨텍스트 빈으로 셀 때만 | 해석 4 — 닿지 않는다 |
| 13.3 「`AuthFixture.user()` 를 바꾸면 …」(주 세션 「약 24」) | 29·27·1 | 해석 18 |
| 3.6 `mail.failed` 종류 목록 vs T24 | 익명 셋도 행을 남긴다 | 해석 9(R2) |
| 13.3 밖 | `MigrationTest:74,271`·`SystemApiTest:61` 버전 목록, `RateLimiterTest:104` 생성자 인자, `OpenApiFileTest:69,144`·Site 칸 목록 | 해당 Task 의 Files 에 적었다 |

## Review Focus

스펙이 함의하지만 완료 기준 시험이 직접 다루지 않는 다섯이다. 각 시험은 소유 Task 에 넣었다.

1. **대문자·앞뒤 공백이 섞인 기존 주소로 가입해도** 새 행이 생기지 않고, 저장된 주소로 「가입 시도 알림」이 간다(정규화가 중복을 잡는다). → Task 4 「대소문자와_앞뒤_공백이_섞인_기존_주소로_가입하면_행이_늘지_않고_저장된_주소로_가입_시도_알림」
2. **본문 칸이 빠지거나 null 이어도 500 이 아니다.**
   - 가입: `email`·`display_name`(세 갈래)과 비밀번호·끔 갈래의 `password` 는 422.
   - 확인: `token` 이 null 이거나 칸이 없으면 400, `password` null 은 422.
   - → Task 4 「본문_칸이_빠지거나_null_이면_500_이_아니라_422」, Task 6 「본문의_token_이나_password_가_null_이면_500_이_아니라_400_또는_422」
3. **표시 이름의 앞뒤 공백·NBSP 는 빼고 저장하고, 공백만이면 422 다.** → Task 4 「표시_이름은_앞뒤_공백과_NBSP_를_빼고_저장하고_공백만이면_422」
4. **끝내지 못한 링크 가입의 출구**: 다시 가입하면 알림이 오고, P-104 → 받은 링크 → P-105 → 로그인 204. → Task 4 「끝내지_못한_링크_가입은_다시_가입하면_알림이_가고_P104_로_새_링크를_받아_정한다」
5. **인증 끔 동안 가입한 회원이 켬 뒤에 돌아오는 길**(7.6 전환 표 마지막 행): 세션이 끊기고 → 로그인 403 + 재발송 → 받은 링크 + 지금 비밀번호 → 204 → 로그인 204. → Task 7 「끔_동안_가입한_계정은_켜면_세션이_끊기고_로그인_403_재발송_메일의_링크와_지금_비밀번호로_확인한_뒤_로그인_204」

---

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리**
  - `git status` 가 깨끗하다.
  - `git branch --show-current` 는 `feat/phase1e3-signup`(main `1556e12` 에서 갈라짐, 이 계획 커밋 위)이다. rebase·reset 하지 않는다.
- [ ] **Step 2: 번호·의존성**
  - `ls src/back/src/main/resources/db/migration` 의 마지막이 `V11__password_reset.sql` 이어야 한다. V12 가 이미 있으면 멈추고 보고한다.
  - `git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 가 이 PR 동안 비어 있어야 한다.
- [ ] **Step 3: 기준선 빌드**
  - `cd src/front && nice -n 19 npm run build` 의 공개 `index-*.js`·`lib-*.js`·`AdminGate-*.js` kB 와 「larger than 500 kB」 줄 수를 스크래치에 적는다.
  - 기대(1-E2 최종): 300.24·37.62·97.48 kB, 0줄. 다르면 그 값을 새 기준선으로 한다. `dist/` 는 지운다.

---

## 백엔드

### Task 1: V12·설치 인증 시각·고정물 기본 「인증됨」 (스펙 7.1·7.2·13.3 ★, E3-1 의 표 절반·E3-2, T25, 해석 17·18)

**Files:**
- Create: `src/back/src/main/resources/db/migration/V12__signup.sql`
- Modify
  - `install/InstallService.java:187` — `INSERT INTO users (email, password_hash, email_verified_at) VALUES (?, ?, now())`
  - 시험: `auth/AuthFixture.java:84-90` — INSERT 에 `email_verified_at` 칸, 값 `now()`
  - 시험: `MigrationTest.java` — `:74`·`:271` 의 버전 목록을 `"12"` 까지, V12 시험
  - 시험: `admin/SystemApiTest.java:61` — 버전 목록
  - 시험: `account/PasswordResetTest.java:136-138` — 해석 18
  - 시험: `install/InstallApiTest.java`
  - `docs/decisions.md`(Step 0)

**Interfaces:**
- Produces
  - 표 `email_verification_tokens`(V11 표와 같은 칸)
  - 인덱스 `email_verification_tokens_user_id_idx`·`users_created_at_id_idx`
  - `AuthFixture.user()` 계정은 인증 시각이 있다.

- [ ] **Step 0: 근거 행** — 결정 문서 「머지된 동작을 바꾸는 스펙 변경」 표에 행 하나를 더한다: 「설치 관리자 INSERT | 인증 시각 NULL | `now()` | 1-E3 | EQ12」.
- [ ] **Step 1: 실패하는 시험**
  - `MigrationTest` 「V12_가_확인_표와_목록_인덱스를_만들고_인증_시각이_빈_행만_채운다」
    - `target("11")` 까지 올리고 세 행을 넣는다: 활성·NULL, 비활성·NULL, 값 `2026-01-02T03:04:05Z`.
    - 끝까지 올린 뒤: 앞의 둘은 NULL 이 아니고, 셋째는 값 그대로다.
    - 31바이트 `token_hash` → SQLState 23514, 같은 해시 두 번 → 23505.
    - 사용자를 지우면 토큰 행이 사라진다(CASCADE).
    - `pg_indexes` 에 인덱스 둘이 있다.
  - `InstallApiTest` 「새_설치_관리자의_인증_시각이_채워진다」(E3-2)
  - `PasswordResetTest`: 그 시험의 계정을 만든 직후 인증 시각을 NULL 로 바꾸는 한 줄. 이것만으로는 Red 가 아니다 — 고정물을 바꾸면 이 줄 없이 Red 가 된다.
- [ ] **Step 2: Red** — `-Dtest='MigrationTest,InstallApiTest'`. Expected: V12 가 없어 실패하고, 설치 관리자의 인증 시각이 NULL 이다.
- [ ] **Step 3: 구현 → Green** — `-Dtest='MigrationTest,SystemApiTest,InstallApiTest,InstallServiceTest,PasswordResetTest'`. Expected: 실패 0. `InstallServiceTest` 가 INSERT 칸을 단언해 깨지면 13.3 근거로 고친다.
- [ ] **Step 4: 변이** — 없음(Red → Green). 백필 변이는 Task 5 의 업그레이드 로그인 시험이 본다.
- [ ] **Step 5: 커밋** `가입 1: V12 확인 표·목록 인덱스·인증 시각 백필, 설치 관리자의 인증 시각, 시험 고정물 계정은 기본 인증됨`

### Task 2: 설정 읽기 한 함수·`/api/site` 칸 넷 (스펙 3.1·3.4·7.6 `/api/site`·N-17·N-28, E3-11 의 `/api/site` 절반, 해석 2)

**Files:**
- Create: `shared/AuthSettings.java`, 시험 `shared/AuthSettingsTest.java`
- Modify: `ops/SiteController.java`
- 시험: `ops/SiteThemeApiTest.java`(`names(site)`·새 시험), `OpenApiFileTest.java`(Site 칸 목록)
- 생성 파일: `src/front/openapi.json`·`src/front/src/shared/api/schema.d.ts`

**Interfaces:**
- Produces `public record AuthSettings(boolean verificationRequired, String method, boolean closed)`
  - `public enum Branch { LINK, PASSWORD, OFF }`
  - `public static final List<String> KEYS` — 3.1 표 차례의 키 셋
  - `public static AuthSettings of(Map<String, String> values)` — 3.1 규칙
    - `verificationRequired` = 값이 정확히 `"false"` 가 아니면 참
    - `method` = 값이 정확히 `"password"` 면 `"password"`, 아니면 `"link"`
    - `closed` = 값이 있고 정확히 `"false"` 가 아니면 참
  - `public static AuthSettings read(JdbcClient jdbc)` — `KEYS` 한 질의
  - `public boolean signupOpen(boolean mailConfigured)` = `!closed && (!verificationRequired || mailConfigured)`
  - `public Branch branch()` — 끔이면 `OFF`(방식을 읽지 않는다), 아니면 방식대로
- `SiteController.Site` 에 칸 넷을 더한다(이 차례): `boolean signupOpen, boolean emailVerificationRequired, String signupMethod, boolean signupClosed`. 같은 `IN (…)` 에 키 셋을 더한다.

- [ ] **Step 1: 실패하는 시험**
  - `AuthSettingsTest`
    - `행이_없으면_켬_link_받음`
    - `알_수_없는_값은_켬_link_닫힘` — 매개변수 `yes`·`PASSWORD`·`1`·`TRUE`·`FALSE`·`''`. 대문자 `FALSE` 도 켬이다.
    - `가입_가능은_닫히지_않았고_인증_끔이거나_메일_있음` — 여덟 줄 진리표
    - `끔이면_방식을_읽지_않고_OFF`
  - `SiteThemeApiTest`
    - `names(site)` 에 칸 넷을 더한다.
    - 「signup_open_은_닫히지_않았고_인증_끔_또는_메일_있음」 — SQL 로 키·메일 행을 바꿔 가며
    - 「가입_칸은_키가_없으면_켬_link_닫히지_않음」
- [ ] **Step 2: Red** — `-Dtest='AuthSettingsTest,SiteThemeApiTest'`. Expected: 컴파일 실패 / 칸 없음.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `OpenApiFileTest`, `cd src/front && npm run gen:api && npm run typecheck`. Expected: 실패 0. 기존 질의 수·쿠키별 바이트 시험이 그대로 통과한다.
- [ ] **Step 4: 변이**(미인증 로그인 차단의 뿌리) — `of` 의 켬 판정을 `"true".equals(v)` 로 바꾼다 → 「알_수_없는_값…」 Red. 되돌린다.
- [ ] **Step 5: 커밋** `가입 2: 인증·가입 설정을 강한 쪽으로 읽는 한 함수와 /api/site 의 가입 칸 넷(같은 한 질의)`

### Task 3: 확인 토큰·메일 종류 셋·문구 1·2·7·가입 링크 발급 (스펙 6.2·6.3 일감 표 1-E3 행·7.4 일감·8절 1·2·7·N-24·N-27, E3-7 의 표 절반·E3-3 의 일감 조건, T5·T6, 해석 1·7·10)

**Files:**
- Create: `account/EmailVerification.java`, 시험 `account/EmailVerificationTest.java`
- Modify
  - `mail/MailQueue.java` — `Kind` 셋
  - `mail/MailTexts.java`
  - `account/PasswordReset.java` — `issueForSignup`, `letter` 의 case
- 시험: `mail/MailTextsTest.java`, `account/PasswordResetTest.java`

**Interfaces:**
- Produces
  - `MailQueue.Kind`: `SIGNUP_LINK("signup_link", false)`·`SIGNUP_EXISTS("signup_exists", false)`·`SIGNUP_VERIFY("signup_verify", false)`
  - `MailTexts` — 셋 다 8절 그대로
    - `public static Text signupLink(String siteName, URI link, URI resetPage, int minutes)` — 1번, `TOKEN_MAIL` 꼴
    - `public static Text signupExists(String siteName, URI loginPage, URI resetPage)` — 2번
    - `public static Text signupVerify(String siteName, URI link, URI resetPage, int hours)` — 7번
  - `PasswordReset`
    - `public Optional<Issued> issueForSignup(UUID userId)` — `SELECT id, email FROM users WHERE id = ? AND is_active AND password_hash = '' FOR SHARE` → `issue`. 한 트랜잭션.
    - `letter` 의 switch: `case SIGNUP_LINK -> MailTexts.signupLink(…, MINUTES)`. `SIGNUP_EXISTS`·`SIGNUP_VERIFY` 는 던진다.
  - `@Component public class EmailVerification` — 생성자 `(JdbcClient, TransactionTemplate, MailLinks)`
    - `public static final int HOURS = 24;`
    - `public record Verifying(UUID id, String email)`
    - `public String issue(UUID userId)` — 그 사용자 행 지우기 → 넣기(`now() + interval '24 hours'`), 한 트랜잭션
    - `public Optional<PasswordReset.Issued> issueFor(UUID userId)` — `is_active AND email_verified_at IS NULL AND password_hash <> ''` 일 때만 발급(6.3)
    - `public Optional<Verifying> check(String token)` — `PasswordReset.wellFormed` 가 아니면 빈 값. 아니면 미사용·미만료·활성 계정의 `(t.user_id, u.email)`
    - `public boolean confirm(String token)` — 한 트랜잭션. 6.2.4 P-112 행의 소모 → `email_verified_at = COALESCE(email_verified_at, now()), updated_at = now() WHERE id = ? AND is_active`. 어느 쪽이든 0행이면 `setRollbackOnly()` 하고 거짓. 기준 시각·해시는 건드리지 않는다.
    - `public MailQueue.Letter letter(UUID userId, String to, String token, String siteName)` — 링크 `links.link("/verify", token)`, 만료 `HOURS`

- [ ] **Step 1: 실패하는 시험**
  - `EmailVerificationTest`(`AuthFixture().start(false)`, 빈을 직접 부른다)
    - 「확인_토큰은_43자이고_확인_표_어느_칸에도_원문이_없다」(T6)
    - 「재발급하면_이전_확인_토큰은_무효이고_행은_하나」 — 열 번(E3-7)
    - 「만료는_24시간이고_30초_전은_되고_1초_뒤는_무효_DB_시계」 — `expires_at - created_at = 24 hours`, 1-E2 해석 29 의 여유(E3-7)
    - 「확인은_한_번만이고_인증_시각은_비었을_때만_채우고_기준_시각과_해시는_그대로」
    - 「같은_토큰으로_동시에_두_번_확인하면_참은_하나」(T5)
    - 「비활성_계정의_확인_토큰은_읽기_검사가_무효이고_확인되지_않는다」 — 토큰 행이 남는다
    - 「확인_발급은_활성_미인증_비밀번호_있는_계정에만」 — 인증됨·빈 해시·비활성이면 빈 값이고 행이 없다(E3-3)
    - 「확인_표와_재설정_표는_서로의_토큰을_받지_않는다」 — `PasswordReset.check(확인 토큰)`·`check(재설정 토큰)` 모두 빈 값(N-27 단위 짝)
    - 「확인_편지는_text_plain_첫_주소가_verify_링크이고_24시간」
  - `PasswordResetTest`
    - 「가입_링크_발급은_활성이고_비밀번호가_빈_계정에만」 — 비밀번호를 정한 계정·비활성이면 빈 값(N-24)
    - 「가입_링크_발급은_사용자_행을_FOR_SHARE_로_읽는다」 — 1-E2 「issueFor_는_사용자_행을_FOR_SHARE_로_읽는다」 꼴
  - `MailTextsTest` 「가입_메일_셋의_제목과_주소」
    - 1·7번: 첫 `http` 줄이 토큰 링크이고 그 줄에 혼자, 둘째가 `/password/reset`.
    - 2번: 토큰 링크가 없고 첫 주소가 `/login`.
    - 빈 사이트 이름이면 「이 사이트」이고 제목 머리말이 없다. 7번 본문에 「24시간」.
- [ ] **Step 2: Red** — `-Dtest='EmailVerificationTest,PasswordResetTest,MailTextsTest'`. Expected: 컴파일 실패.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `MailQueueTest`(종류가 늘었다). Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩, 되돌린다)
  - 소모 문장의 `used_at IS NULL` 빼기 → 「한 번만」 Red
  - 발급의 지우기 빼기 → 「행은 하나」 Red
  - `issueFor` 의 `password_hash <> ''` 빼기 → 발급 조건 Red
  - `issueForSignup` 의 `password_hash = ''` 빼기 → Red
  - `FOR SHARE` 빼기 → Red
  - 원문을 `token_hash` 에 넣기 → Red
- [ ] **Step 5: 커밋** `가입 3: 확인 토큰 표 함수(24시간, 해시만), 가입 메일 종류 셋과 문구 1·2·7, 가입 링크 발급(활성·빈 해시, FOR SHARE)`

### Task 4: P-103 회원가입 세 갈래 (스펙 7.4·3.4·3.5 `signup-ip`·6.2.4 P-103 행·N-8·N-25, E3-3·E3-4·E3-12 의 POST 절반, T1·T2·T19·T23·T24·T31, 해석 4·5·6·8, Review Focus 1~4)

**Files:**
- Create
  - `account/SignupController.java`
  - 시험 `account/SignupApiTest.java`, `account/SignupLimitTest.java`
- Modify
  - `auth/RateLimitProperties.java` — `@DefaultValue("5") int signupIpPerHour` 를 끝에
  - `account/EmailVerification.java` — 생성자에 `MailQueue`, 함수 `send`
- 시험: `auth/AuthFixture.java`(`startWith` → `public`), `auth/RateLimiterTest.java:104`(인자 하나), `OpenApiFileTest.java:69`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: `AuthSettings`(Task 2), `PasswordReset.issueForSignup`·`letter`·`EmailVerification`(Task 3), `MailSettings.KEYS`·`MailSettings.state`, `EmailCheck`, `SiteName.error`·`strip`, `Password.error`
- Produces
  - `EmailVerification.send(UUID userId)` — `queue.enqueue(SIGNUP_VERIFY, userId, site -> issueFor(userId).map(i -> letter(i.userId(), i.email(), i.token(), site)))`
  - `class SignupController` — `@RestController`, 생성자는 패키지 공개
    - 생성자 `(JdbcClient jdbc, Seal seal, MailQueue queue, MailLinks links, PasswordReset reset, EmailVerification verification, EmailCheck emails, @Qualifier("hourlyLimiter") RateLimiter hourly, RateLimitProperties limits, PasswordEncoder encoder)`
    - `static final String CLOSED` — 9.2 「지금은 회원가입을 받지 않습니다.」
    - `record SignupInput(String email, String displayName, String password)` — `toString` 은 `"SignupInput[]"`
    - `@PublicApi @PostMapping("/api/account/signup") ResponseEntity<?> signup(@RequestBody SignupInput in, HttpServletRequest request)`
  - 처리 차례(7.4)
    1. `settings` 한 질의(`MailSettings.KEYS` + `AuthSettings.KEYS`) → `MailSettings.state`·`AuthSettings.of`
    2. `!signupOpen` 이면 403 `Refused(CLOSED)`
    3. `signup-ip:` 버킷 → 429
    4. 칸 검사를 한 422 로 모은다: `email`, `display_name`(필수·100), 갈래가 `LINK` 가 아니면 `password`
    5. 갈래별 일 — 아래
    6. INFO 「가입 요청」 → 204
  - 갈래별 일(INSERT 는 셋 다 `INSERT INTO users (email, display_name, password_hash) VALUES (?, ?, ?) ON CONFLICT (email) DO NOTHING RETURNING id`)
    - `LINK`: 해시 `''`. 새 행이면 `SIGNUP_LINK` 일감(`target` = 새 id, `reset.issueForSignup` → `reset.letter`). 아니면 「가입 시도 알림」.
    - `PASSWORD`: 먼저 `encoder.encode` 를 **늘** 한 번 한다. 새 행이면 `verification.send(id)`, 아니면 알림.
    - `OFF`: 먼저 인코딩을 늘 한 번 한다. 새 행이면 일감 없음, 아니면 메일 설정이 있을 때만 알림.
  - 「가입 시도 알림」 일감: `SIGNUP_EXISTS`, `target` null. 발송 스레드가 `SELECT id, email FROM users WHERE email = ?` → `MailTexts.signupExists` → `Letter`(저장된 주소).

- [ ] **Step 1: 실패하는 시험**
  - 고정물
    - `SignupApiTest`: `pg_stat_statements` 를 올리고(`SiteThemeApiTest:52-55` 꼴) `start(false, "--ondolithj.rate-limit.signup-ip-per-hour=100000", "--ondolithj.mail.retry-delays=50ms,50ms")`, `FakeSmtp` 받기, `f.mail(port)`.
    - 갈래는 SQL 로 키를 넣어 바꾸고, 시험 끝에 지운다.
  - `SignupApiTest` — 서버 흐름
    - 「세_갈래_각각_새_중복_비활성_중복의_상태_본문_Set_Cookie_이름이_같고_세션_행이_늘지_않는다」(E3-3, T1, EQ14) — 작업 로그 행 수도 그대로(T24)
    - 「BCrypt_인코딩은_링크_0_비밀번호_1_끔_1_새_중복_모두」(T2)
      - 해석 4: 처리기를 `CountingEncoder` 로 직접 만들고, 호출마다 `reset()` 뒤 `encodes()` 를 본다.
      - 링크 갈래에 `password` 를 실어도 0, 끔의 중복도 1.
    - 「링크_갈래의_요청_스레드는_토큰을_발급하지_않는다」(E3-3)
      - `MailQueue.enqueue` 로 래치를 기다리는 일감을 먼저 넣어 발송 스레드를 멈춘다.
      - POST 204 직후 그 계정의 `password_reset_tokens` 행은 0 이다.
      - 래치를 풀고 장벽을 넣으면 1 이다.
    - 「새_주소는_링크면_가입_링크_비밀번호면_확인_메일_중복은_가입_시도_알림」(E3-3)
      - 디코딩한 본문의 첫 주소: 링크 갈래는 `…/password/new#…`, 비밀번호 갈래는 `…/verify#…`.
      - 중복은 2번 제목이 저장된 주소로 간다.
    - 「가입_처리기는_settings_를_한_번_읽는다」(N-25, 해석 6)
    - 「메일이_없고_인증_필수면_403_이고_행이_늘지_않는다」(E3-3)
    - 「가입을_닫으면_세_갈래_모두_403_이고_행이_늘지_않으며_다른_검사보다_먼저」(E3-12) — 틀린 이메일·빈 표시 이름을 실어도 422 가 아니라 403
    - 「표시_이름에_링크와_줄바꿈을_넣어도_받은_메일에_없다」 — 새 주소·중복, 링크·확인 메일, 디코딩한 제목·본문
    - 「본문의_역할_is_active_인증_시각_id_는_무시된다」(T19) — 인증 시각 NULL, `user_roles` 0행
  - `SignupApiTest` — C-1(링크)
    - 「링크_방식_가입은_password_를_실어_보내도_그_값으로_로그인_재인증이_되지_않는다」(E3-4, **C-1 Red**)
    - 「링크_방식_남의_주소로_가입한_계정은_빈_문자열_userNotFoundPassword_아무_10자로_로그인이_모두_401」(E3-4)
    - 「링크_방식_가입_링크로_정한_비밀번호로_로그인_204_이고_인증_시각이_채워진다」(E3-4·E3-8 절반)
  - `SignupApiTest` — 로그·CSRF
    - 「요청_레코드의_toString_은_비밀번호를_가리고_앱_로그에_주소와_비밀번호가_없다」(T23) — `OutputCaptureExtension`, INFO 「가입 요청」 한 줄
    - 「CSRF_헤더_없이_보내면_403_이고_행이_늘지_않는다」
  - Review Focus 1·2·3·4
    - 「대소문자와_앞뒤_공백이_섞인_기존_주소로_가입하면_행이_늘지_않고_저장된_주소로_가입_시도_알림」
    - 「본문_칸이_빠지거나_null_이면_500_이_아니라_422」
    - 「표시_이름은_앞뒤_공백과_NBSP_를_빼고_저장하고_공백만이면_422」
    - 「끝내지_못한_링크_가입은_다시_가입하면_알림이_가고_P104_로_새_링크를_받아_정한다」
  - `SignupLimitTest`(`AuthFixture.startWith(false, "--ondolithj.mail.retry-delays=50ms,50ms")` — 기본 한도, 받기 가짜 + `f.mail`, 비밀번호 방식은 SQL)
    - 「여섯째는_429_이고_인코더를_부르지_않으며_닫힘은_버킷보다_먼저」(E3-3·E3-12) — `withinOneHour` 꼴(Global Constraints)
      - 비밀번호 갈래, 직접 만든 처리기로 다섯 번 보낸다 → `encodes` 5.
      - SQL 로 가입을 닫고 한 번 → **403**(429 가 아니다), 셈 5. 닫힘이 버킷보다 앞이라 버킷을 태우지 않는다.
      - 닫힘 행을 지우고 한 번 → 429 + `Retry-After`, 셈 5 그대로.
- [ ] **Step 2: Red** — `-Dtest='SignupApiTest,SignupLimitTest'`. Expected: 컴파일 실패 → 처리기가 생기면 단언 실패.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `EmailVerificationTest,RateLimiterTest,OpenApiFileTest`, `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩)
  - 성공에 `request.getSession(true)` → 세션 시험 Red
  - 중복일 때 인코딩 건너뛰기 → T2 Red
  - 링크 갈래 요청 스레드에서 `reset.issue` → 발급 시험 Red
  - 닫힘 검사를 칸 검사 뒤로 → 닫힘 시험 Red
  - 닫힘 검사를 버킷 뒤로 → `SignupLimitTest` 의 닫힘 줄이 429 로 Red(13.2 의 「429 로 빨개진다」)
  - settings 를 두 번 읽기 → 한 번 시험 Red
  - 링크 갈래에 BCrypt(password) 저장 → C-1 Red
  - `signup-ip` 버킷 빼기 → 여섯째 Red
- [ ] **Step 5: 멈추고 보고하는 조건** — `ON CONFLICT (email)` 이 V1 의 UNIQUE 와 맞지 않는다. 직접 만든 처리기가 컨텍스트 밖에서 `@Value`·프록시 없이 서지 않는다(빈 대체 길을 묻는다).
- [ ] **Step 6: 커밋** `가입 4: P-103 회원가입 세 갈래(설정 한 번 읽기, 닫힘이 먼저, IP 시간당 5, 갈래마다 같은 일 양, 발급은 발송 스레드)`

### Task 5: 로그인 미인증 403·재발송·로그인 기록 범위·업그레이드 로그인 (스펙 7.3·7.7·7.1 잠김 방지, E3-1·E3-6·E3-9, T3·T18·T25, 해석 3·17·19)

**Files:**
- Modify
  - `auth/LoginController.java`
  - `auth/AuthConfig.java:86-91` — 질의에 `email_verified_at IS NOT NULL AS verified`
  - `auth/LoginUser.java`
  - `auth/RateLimitProperties.java` — `@DefaultValue("3") int verifyResendPerHour` 를 끝에
  - `account/EmailVerification.java` — 생성자에 `MailSettings`·`@Qualifier("hourlyLimiter") RateLimiter`·`RateLimitProperties`, 함수 `loginBlocked`
- 시험
  - `auth/LoginTest.java` — 받기 가짜와 `f.mail`
  - `auth/EmptyHashTest.java:36-37` — `of` 인자
  - `auth/RateLimiterTest.java:104`
  - `shared/OperationLogTest.java:61-63` — `f.user(email, "operator")`
  - `MigrationTest.java`

**Interfaces:**
- Consumes: `AuthSettings.read`(Task 2), `EmailVerification.send`(Task 4)
- Produces
  - `LoginUser.of(UUID id, String email, String passwordHash, Instant validFrom, boolean verified, String standIn)`, `boolean verified()`
  - `public boolean loginBlocked(UUID userId)` — `AuthSettings.read(jdbc)` 가 끔이면 거짓. 켬이면 `settings.configured() && hourly.hit("verify-resend:" + userId, limits.verifyResendPerHour()).allowed()` 일 때 `send(userId)` 하고 참.
  - `LoginController`
    - 생성자에 `EmailVerification verification` 을 더한다.
    - `authenticate` 뒤·`actors.load` 앞: `if (!user.verified() && verification.loginBlocked(user.id()))` → INFO 「이메일 확인 전 로그인」 → 403(`type` `urn:ondolithj:problem:email-unverified`, 9.2 `detail`)
    - 끝의 기록: `actor.permissions().contains(Permission.ADMIN_ACCESS)` 일 때만 `auth.login`

- [ ] **Step 0: 근거 확인** — 결정 문서 「머지된 동작을 바꾸는 스펙 변경」의 로그인 행과 로그인 성공 기록 행(U-E4)이 이미 있다. 더 적지 않는다. `OperationLogTest:61` 의 근거는 13.3 ★ 다.
- [ ] **Step 1: 실패하는 시험**
  - `LoginTest` — 계정은 `f.user` 뒤 `email_verified_at = NULL`
    - 「미확인_계정이_맞는_비밀번호로_로그인하면_403_email_unverified_세션_행_세션_쿠키_auth_login_없음」(E3-6)
    - 「미확인_계정에_틀린_비밀번호면_401_이고_403_이_아니다」(E3-6)
    - 「빈_해시_미확인_계정은_어떤_비밀번호로도_401_이고_403_이_아니다」(E3-4, T3 가 먼저)
    - 「로그인_403_은_확인_메일_일감을_넣고_넷째는_넣지_않는다_응답은_같다」(E3-6) — 셋은 7번 메일 수신, 넷째는 장벽 뒤에도 없고, 네 응답의 상태·본문이 같다
    - 「메일이_없어도_403_응답이_같다」(E3-6) — `finally` 에서 `f.mail` 로 돌린다(1-E2 해석 6)
    - 「인증이_꺼져_있으면_미확인_계정도_로그인_204」
    - 「공유_인증_관리자는_미확인_계정의_맞는_비밀번호를_통과시킨다」 — 빈 `AuthenticationManager` 를 직접 부른다. 403 이 관리자 밖에 있다는 직접 증거다(7.3)
    - 「회원_로그인은_auth_login_을_남기지_않고_admin_access_보유자는_남긴다_superuser_포함」(E3-9) — 역할 없음 0행, `operator` 1행, `admin` 1행
  - `MigrationTest` 「업그레이드_뒤_설치_관리자가_403_없이_로그인_204」(E3-1, T25, 해석 17) — 그 계정의 인증 시각이 NULL 이 아니다
  - `OperationLogTest:61-63`: 계정에 `operator`(단언 그대로)
- [ ] **Step 2: Red** — `-Dtest='LoginTest,MigrationTest,OperationLogTest'`. Expected: 미확인 계정이 204 라 403 시험들이 실패하고, 회원 로그인 행이 남아 E3-9 가 실패한다. 업그레이드 시험은 지금도 204 라 Green 이다 — Step 4 의 백필 변이가 Red 를 본다.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `EmptyHashTest,RateLimiterTest,EmailVerificationTest`. 그리고 `auth.login` 행이나 회원 로그인에 기대는 시험(grep 으로 찾음): `ReauthApiTest,SettingsApiTest,OplogApiTest,UsersApiTest,RolesApiTest,PasswordResetApiTest,MeApiTest`. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩)
  - 403 갈래를 `authenticate` 앞(계정 질의 결과로)에 → 틀린 비밀번호 시험 Red
  - `LoginUser` 의 `isEnabled` 로 막기(공유 관리자 post-check) → 「공유_인증_관리자는…」 Red
  - `verify-resend` 버킷 빼기 → 넷째 Red
  - 기록 조건을 `role_permissions` 직접 조회로(superuser 빠짐) → E3-9 의 admin 줄 Red
  - V12 의 백필 UPDATE 빼기 → 업그레이드 시험 Red
- [ ] **Step 5: 멈추고 보고하는 조건** — 위 목록 밖의 기존 시험이 403·EQ25 로 깨진다(20절 23). 업그레이드 시험이 「컨테이너를 먼저 띄우기」로 서지 않는다(고정물을 바꾸기 전에 보고).
- [ ] **Step 6: 커밋** `가입 5: 로그인 — 이메일 확인 전이면 대조 뒤 403 과 확인 메일 재발송(계정 시간당 3), 로그인 성공 기록은 admin.access 보유자만, 업그레이드 뒤 설치 관리자 로그인`

### Task 6: P-112 이메일 확인 API (스펙 7.5·6.2.4 P-112 행·N-27·N-31, E3-5·E3-7·E3-12 의 서버 절반, T5·T9·T31·T33, 해석 4·5·20, Review Focus 2)

**Files:**
- Create: `account/VerifyController.java`, 시험 `account/VerifyApiTest.java`
- 시험: `account/SignupLimitTest.java`(T33 하나), `OpenApiFileTest.java:69`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: `EmailVerification.check`·`confirm`(Task 3), `PasswordResetController.INVALID`
- Produces `class VerifyController`
  - 생성자 `(EmailVerification verification, RateLimiter limiter, RateLimitProperties limits, AuthenticationManager authentication)` — `limiter` 는 `@Primary` 분 창
  - `static final String WRONG` — 9.2 「비밀번호가 올바르지 않습니다」
  - `record VerifyInput(String token, String password)` — `toString` 은 `"VerifyInput[]"`
  - `@PublicApi @PostMapping("/api/account/verify") ResponseEntity<?> verify(@RequestBody VerifyInput in, HttpServletRequest request)`
  - 차례(7.5)
    1. `login-ip:` 버킷 → 429
    2. `check` 가 비면 400
    3. `login-account:<그 이메일>` 버킷 → 429
    4. `authenticate(그 이메일, password ?? "")` 실패면 422 `errors.password`(토큰 그대로). `InternalAuthenticationServiceException` 은 로그인처럼 500
    5. `confirm` 이 거짓이면 400
    6. INFO 「이메일 확인」 → 204. 세션·쿠키 없음

- [ ] **Step 1: 실패하는 시험**
  - `VerifyApiTest`
    - 고정물: Task 4 꼴. 비밀번호 방식은 SQL 로 바꾼다.
    - 토큰은 가입 또는 로그인 403 재발송으로 받은 메일에서 꺼낸다.
  - `VerifyApiTest` — C-1·흐름
    - 「비밀번호_방식_남의_주소로_가입한_뒤_링크를_연_사람이_빈_값_userNotFoundPassword_아무_10자를_넣으면_모두_422_토큰_그대로_인증_시각_NULL」(E3-5, **C-1 Red**) — 토큰만 보낸 요청(`password` 칸 없음)도 소모되지 않는다
    - 「확인_링크에_맞는_비밀번호면_204_인증_시각이_채워지고_같은_토큰_두_번째는_400_그_뒤_로그인_204」(E3-5) — 세션 행·`SESSION` 쿠키가 없고, 기준 시각·해시가 그대로다
    - 「주인이_P104_P105_로_정하면_인증_시각이_채워지고_가입자_비밀번호는_401」(E3-5)
  - `VerifyApiTest` — 표 나눔·무효 토큰
    - 「확인_토큰으로_옮기기_POST_는_400_재설정_토큰으로_확인_POST_는_400」(E3-7, N-27 HTTP 짝)
    - 「확인_토큰이_무효면_인증_관리자를_부르지_않는다」(E3-7, 해석 4) — 직접 만든 처리기 + 세는 관리자. 형식 틀림·모르는 토큰·쓴 토큰·만료 토큰 모두 400 이고 호출 0
    - 「형식이_틀린_토큰은_같은_400_같은_문구」 — 42·44자, `+`·`/`·`=`, `{"token": null}`, `{}`, 10KB
    - 「비활성_계정의_확인_링크는_400_이다」(해석 20 의 사실)
  - `VerifyApiTest` — 설정이 바뀐 뒤
    - 「방식을_링크로_바꾼_뒤_인증을_끈_뒤_가입을_닫은_뒤에도_받아_둔_확인_링크로_확인된다」(E3-7, N-31) — 토큰 셋을 받아 두고 SQL 로 바꾼다
    - 「가입을_닫아도_가입_링크_P105_P104_로그인_403_재발송은_된다」(E3-12 서버 절반)
  - `VerifyApiTest` — Review Focus 2·로그·CSRF
    - 「본문의_token_이나_password_가_null_이면_500_이_아니라_400_또는_422」(Review Focus 2)
    - 「CSRF_헤더_없이_보내면_403_이고_토큰은_소모되지_않는다」
    - 「확인_흐름_뒤_앱_로그에_토큰과_비밀번호가_없고_작업_로그_행이_늘지_않는다」(T23·T24)
  - `SignupLimitTest` 「확인_API_는_로그인_버킷을_공유한다_로그인을_틀린_비밀번호로_보낸_같은_분_안에서_맞는_확인은_429」(E3-7, T33) — 분 창이라 `RateLimitTest.withinOneWindow` 꼴(Global Constraints). 시나리오가 계정을 새로 만든다
    - `f.user` → NULL → 맞는 비밀번호 로그인 403(재발송 메일에서 토큰)
    - → 틀린 비밀번호 로그인 넷 → 맞는 확인 429
    - → 토큰 행은 미사용 그대로
- [ ] **Step 2: Red** — `-Dtest='VerifyApiTest,SignupLimitTest'`. Expected: 404·컴파일 실패.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `EmailVerificationTest,PasswordResetApiTest,OpenApiFileTest`, `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩)
  - 대조 전에 `confirm`(원문 P-112) → C-1 Red
  - 읽기 검사를 대조 뒤로 → 세는 관리자 Red
  - 버킷 키를 `verify-ip:` 로 → T33 Red
  - `PasswordReset.check` 가 확인 표도 보게 → 짝 Red
  - 확인이 지금 설정을 보게(`AuthSettings.read` 로 끔이면 400) → 설정 뒤 시험 Red
- [ ] **Step 5: 커밋** `가입 6: P-112 이메일 확인 — 토큰과 지금 비밀번호가 함께 맞을 때만 소모, 로그인 버킷 공유, 표 나눔, 세션 없음`

### Task 7: A-201 저장 — 칸 셋·조건부 재인증·켜기 세션 끊기·요청자 409 (스펙 7.6 A-201 저장·7.8·3.7·N-21·N-29·N-30, E3-10·E3-11, T34·T35, 해석 2·14·15, Review Focus 5)

**Files:**
- Modify: `admin/SettingsController.java`
- 시험: `admin/SettingsApiTest.java` — 받기 가짜와 `f.mail` 를 더한다
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: `AuthSettings.read`, `Reauth.require`
- Produces
  - `record SettingsRequest(String name, Boolean emailVerificationRequired, String signupMethod, Boolean signupClosed)`
  - 생성자에 `Reauth reauth, TransactionTemplate tx` 를 더한다.
  - 상수
    - `UNVERIFIED_SELF` — 9.2 「이 계정의 이메일 확인이 끝나지 않아…」
    - `BAD_METHOD` — 9.2 「고를 수 있는 값이 아닙니다」
  - 차례(7.6)
    1. 칸 검사(422 `name`·`signup_method`)
    2. 저장된 값 = `AuthSettings.read(jdbc)`
    3. 저장 켬 ∧ 요청 `FALSE` → `reauth.require(request)`
    4. 저장 끔 ∧ 요청 `TRUE` ∧ 요청자 인증 시각 NULL → 409
    5. `tx`: 키마다 UPSERT(바뀐 행만 `RETURNING key`). 끔 → 켬이면 `UPDATE users SET sessions_valid_from = GREATEST(now(), sessions_valid_from + interval '1 microsecond') WHERE email_verified_at IS NULL`
    6. 커밋 뒤 바뀐 키가 있으면 `settings.update`
  - 처리기에 `ponytail:` 주석을 단다: 「인증 끄기만 조건부 재인증 — ReauthTargetsTest 밖, 전용 시험 둘이 지킨다」

- [ ] **Step 1: 실패하는 시험** — `SettingsApiTest`
  - 저장
    - 「키_셋을_저장하면_바뀐_키_이름이_요약이고_빠지면_그대로」(E3-10)
    - 「signup_method_가_틀리면_422_이고_값이_그대로」
    - 「참거짓_칸에_참거짓이_아닌_값이면_400_이고_값이_그대로」(해석 14) — `"maybe"`·객체는 단언, `"true"`·`1` 은 상태를 출력해 사실로 적는다
    - 「가입_닫기와_열기는_재인증_없이_204」
  - 조건부 재인증(T34)
    - 「인증을_끄는_저장은_재인증_창이_닫혀_있으면_403_reauth_required_이고_값이_그대로」
    - 「이름만_저장은_창이_닫혀도_204」
    - 「이미_끈_사이트에서_끔을_다시_실어_보내도_재인증_없이_204」
    - 「방식만_바꾸는_저장은_재인증_없이_204_요약은_auth_signup_method」
  - 켜기(T35)
    - 「켜는_저장은_인증_시각_없는_계정의_세션을_끊고_확인된_계정의_세션은_둔다」
    - 「요청자_본인의_인증_시각이_NULL_이면_켜는_저장은_409_이고_값이_그대로」
    - 「재인증_403_과_409_는_작업_로그를_남기지_않는다」
  - 「알_수_없는_설정_값은_켬_링크_닫힘으로_읽는다」(E3-11, 해석 2) — `yes`·`PASSWORD`·`1` 을 SQL 로 넣고 네 곳을 본다
    - `/api/site`: 켬·`link`·닫힘·`signup_open` 거짓
    - 가입 POST: 403
    - 인증 시각 NULL 계정의 로그인: 403
    - 창이 닫힌 끄는 저장: 403 `reauth-required`
  - Review Focus 5 「끔_동안_가입한_계정은_켜면_세션이_끊기고_로그인_403_재발송_메일의_링크와_지금_비밀번호로_확인한_뒤_로그인_204」
- [ ] **Step 2: Red** — `-Dtest=SettingsApiTest`. Expected: 새 칸을 읽지 않아 값이 그대로 → 실패.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `ReauthTargetsTest,SiteThemeApiTest,OpenApiFileTest`, `gen:api`·`typecheck`. Expected: 실패 0. `ReauthTargetsTest` 는 바뀌지 않는다(NOT_TARGETS, 이름만 보내는 호출 204).
- [ ] **Step 4: 변이**(하나씩)
  - 늘 재인증 → 「이름만」 Red
  - 재인증 빼기 → 「끄는 저장」 Red
  - 요청 값만 보고 재인증 → 「이미 끈」 Red
  - 세션 끊기 빼기 → T35 첫째 Red
  - 409 빼기 → T35 둘째 Red
  - 저장 값을 `"true".equals` 로 읽기 → E3-11 Red
- [ ] **Step 5: 커밋** `가입 7: A-201 이메일 인증·가입 방식·가입 닫기 저장 — 끌 때만 조건부 재인증, 켤 때 미확인 계정 세션 끊기·요청자 409`

### Task 8: A-402 상세의 `email_verified_at`·생성 409 의 1-E3 문장 (스펙 7.6 A-402·9.2 생성 행, E3-1 의 상세 절반·E3-8 의 서버 절반)

**Files:**
- Modify: `admin/UsersController.java` — `UserRow`·`UserDetail` 에 칸, 생성 409 상수에 문장
- 시험: `admin/UsersApiTest.java`(`:46` 상수, 새 시험), `OpenApiFileTest.java:144`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Produces: `UserDetail` 에 `@Schema(nullable = true) Instant emailVerifiedAt`(`passwordSet` 앞). 같은 상세 질의에서 읽는다 — 질의 수 그대로.

- [ ] **Step 1: 실패하는 시험** — `UsersApiTest`
  - 「관리자가_만든_계정과_기본_고정물_계정의_상세는_email_verified_at_이_있다」(E3-1)
  - 「인증_끔_가입_계정과_비밀번호_방식_미확인_계정은_상세_email_verified_at_이_null_이고_password_set_참」(E3-8) — 가입 API 로 만든다
  - 「링크_방식_가입_직후_상세는_password_set_거짓이고_email_verified_at_null_링크로_정한_뒤_채워진다」(E3-8)
  - `:46` 상수에 9.2 의 1-E3 문장을 더한다 — 「메일_설정이_없으면_409…」가 Red
- [ ] **Step 2: Red** — `-Dtest=UsersApiTest`.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `OpenApiFileTest`, `gen:api`·`typecheck`. Expected: 실패 0. 「상세_질의_수는_역할_수와_관계없이_같다」가 그대로 통과한다.
- [ ] **Step 4: 변이** — 없음(읽기 칸·문구).
- [ ] **Step 5: 커밋** `가입 8: A-402 상세에 email_verified_at(같은 질의), 새 사용자 메일 없음 409 에 가입 출구 문장`

## 프런트

### Task 9: 조각 모듈의 `/verify`·`/verify` 화면·P-105 가입 문장 (스펙 7.9 `/verify`·6.13.2·6.13.4, E3-14·E3-13 의 P-105 줄, T8, 20절 14·30, 해석 11·16·21)

**Files:**
- Create: `src/front/src/features/account/VerifyPage.tsx`, `VerifyPage.test.tsx`
- Modify
  - `features/account/resetToken.ts`, `resetToken.test.ts`
  - `app/App.tsx` — `lazy` 라우트 `/verify`
  - `app/App.test.tsx`
  - `features/account/PasswordNewPage.tsx`, `PasswordNewPage.test.tsx`

**Interfaces:**
- Produces
  - `resetToken.ts`
    - `captureResetToken()` 이 경로가 정확히 `/verify` 인 조각도 둘째 변수로 옮기고 `replaceState` 한다.
    - `export function peekVerifyToken(): string | null`, `export function clearVerifyToken(): void`
  - `export function VerifyPage()`
    - `useSave` + `noticePath: "/login"` + 성공 문구 9.1, `send` 래퍼(P-105 꼴)
    - 204·400 뒤 `clearVerifyToken`. 400 이면 「무효」 상태
    - 422 는 칸 오류이고 토큰을 남긴다
    - 그 밖 상태는 `useSave` 기본

- [ ] **Step 1: 실패하는 시험**
  - `resetToken.test`
    - 「/verify 의 조각은 확인 토큰으로 옮기고 재설정 토큰과 섞이지 않는다」
    - 「/verifyx·/verify/x·/signup 의 조각은 건드리지 않는다」(20절 30)
  - `VerifyPage.test`(13.2 제안·E3-14)
    - 「조각이_없으면_요청_없이_무효_알림에_초점」
    - 「StrictMode_로_감싸도_폼이_나온다」
    - 「폼은_h1_초점_설명_current_password_칸_확인_단추_비밀번호_찾기_링크」
    - 「422_면_폼과_토큰을_남기고_칸_초점_다시_보내면_같은_토큰」
    - 「400_이면_폼이_사라지고_무효_알림이_초점_토큰을_비운다」
    - 「429_와_연결_실패는_폼_위_알림_초점_폼_유지」
    - 「204_면_login_으로_가고_그_주소의_알림」
    - 「토큰과_비밀번호가_저장소_쿼리_캐시_변경_캐시_콘솔에_없다」
    - 「두_번_눌러도_POST_하나」
  - `App.test` 「운영_상태에서_verify_는_페이지_본문이_아니라_이메일_확인_화면」(20절 14)
  - `PasswordNewPage.test` 「폼_설명에_가입_문장」(6.13.4)
- [ ] **Step 2: Red** — `cd src/front && nice -n 19 npx vitest run src/features/account src/app/App.test.tsx`. Expected: 모듈 함수·화면이 없어 실패.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `npm run typecheck`. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩)
  - `peekVerifyToken` 이 읽으며 비움 → StrictMode Red
  - 400 뒤 토큰 남김 → Red
  - 경로 비교를 `startsWith("/verify")` 로 → 다른 경로 Red
  - `/verify` 의 `replaceState` 빼기 → Red
- [ ] **Step 5: 커밋** `가입 9: 조각 모듈이 /verify 도 그리기 전에 옮기고, /verify 이메일 확인 화면, 새 비밀번호 폼의 가입 문장`

### Task 10: `/signup` 화면·로그인과 공개 머리글의 「회원가입」 (스펙 7.9 `/signup`·라우트·링크, E3-13 의 가입·로그인 줄, T1, 10.5, 해석 12·16·21)

**Files:**
- Create: `features/account/SignupPage.tsx`, `SignupPage.test.tsx`
- Modify
  - `app/App.tsx` — `lazy` 라우트 `/signup`
  - `app/App.test.tsx`
  - `features/auth/LoginPage.tsx`·`LoginPage.test.tsx`
  - `features/auth/UserMenu.tsx`
  - `features/site/PublicShell.tsx`·`PublicShell.test.tsx`

**Interfaces:**
- Produces
  - `export function SignupPage()`
    - 1-E2 `PasswordResetPage` 꼴: `useSave` 없이 동기 잠금, `aria-disabled`, 일반 함수 POST
    - react-hook-form + zod: `emailSchema`, `siteNameSchema` 100, 비밀번호는 `shared/lib/password.ts` + 확인 칸
    - 모양과 결과 갈래는 `useSite()` 의 칸 셋으로 정한다(7.9 두 표)
  - `export function UserMenu({ signup = false }: { signup?: boolean })` — 로그인 전이고 `signup` 이면 「로그인」 뒤에 「회원가입」 링크
  - `PublicShell` 이 `signup={site.data?.signup_open === true}` 를 넘긴다. `App.tsx:74` 관리자 머리글은 그대로다.
  - `LoginPage` 폼 아래 「회원가입 · 비밀번호 찾기」 순서. 「회원가입」은 `signup_open === true` 일 때만

- [ ] **Step 1: 실패하는 시험**
  - `SignupPage.test`(13.2 제안·E3-13) — 모양
    - 「켬_link_면_칸_둘과_설명」
    - 「켬_password_면_칸_넷과_설명」
    - 「끔이거나_값을_모르면_칸_넷_설명_없음」 — 끔, 방식 칸 없음, 읽기 실패 셋
    - 「닫히면_폼_대신_안내」
    - 「칸의_autocomplete_는_username_nickname_new_password_둘」
  - `SignupPage.test` — 보내기·결과
    - 「링크_모양이면_password_를_보내지_않는다」
    - 「확인_칸이_다르면_보내지_않는다」
    - 「결과_다섯_갈래의_h1_과_본문이고_새_h1_이_초점」
    - 「켬_결과는_입력한_주소를_되비춘다」
    - 「두_번_눌러도_POST_하나」
    - 「비밀번호가_쿼리_캐시와_변경_캐시에_없다」
  - `SignupPage.test` — 오류
    - 「칸_없는_422_password_는_알림_초점」
    - 「429_403_연결_실패_그_밖_상태의_알림_초점_폼_유지」
  - `App.test`
    - 「운영_상태에서_signup_은_페이지_본문이_아니라_회원가입_화면」(20절 14)
    - 「관리자_머리글에는_회원가입_링크가_없다」(해석 12)
  - `LoginPage.test`
    - 「회원가입_링크는_signup_open_이_true_일_때만_순서는_회원가입_비밀번호_찾기」
    - 「email_unverified_403_이면_서버_문구_알림_초점」 — 처음부터 Green, 회귀 방지(해석 21)
  - `PublicShell.test` 「공개_머리글의_회원가입_링크는_signup_open_이_true_일_때만」
- [ ] **Step 2: Red** — `npx vitest run src/features/account/SignupPage.test.tsx src/app/App.test.tsx src/features/auth/LoginPage.test.tsx src/features/site/PublicShell.test.tsx`.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `npm run typecheck`. Expected: 실패 0.
  - `LoginPage` 가 `useSite()` 를 읽게 되면, `/api/site` 를 모의하지 않던 기존 `LoginPage.test` 의 시험이 시험 하네스의 미모의 요청 처리 때문에 깨질 수 있다.
  - 그때는 렌더 도우미에 `/api/site` 모의를 더한다. 단언 변경이 아니므로 결정 문서의 「바뀐 기존 시험」에 적는다.
- [ ] **Step 4: 변이** — 「가입」 잠금 빼기 → POST 둘 Red(시간당 버킷을 태운다, 10.5). 되돌린다.
- [ ] **Step 5: 커밋** `가입 10: /signup 회원가입 화면(세 모양·결과 다섯 갈래), 로그인 화면과 공개 머리글의 회원가입 링크`

### Task 11: A-201 화면·A-402 경고 줄·PR 마다 느는 문장 (스펙 7.6 화면·7.8·6.13.5·5.4 「1-E3 부터」, E3-8·E3-13 의 A-201·A-402 줄, I-6, 해석 13·23·24)

**Files:**
- Modify
  - `features/admin/SettingsPage.tsx`·`SettingsPage.test.tsx`
  - `features/admin/UserDetailPage.tsx`·`UserDetailPage.test.tsx`
  - `features/admin/UserNewPage.tsx:58`·`UserNewPage.test.tsx:73,123`
  - `features/admin/MailPage.tsx:24`·`MailPage.test.tsx:32`
  - `src/front/e2e/mail.spec.ts:24`

**Interfaces:**
- Produces
  - `SettingsForm`
    - 칸: 체크박스 「이메일 인증 필수」, 라디오 「가입 방식」(인증이 꺼져 있으면 `disabled`), 체크박스 「회원가입 받지 않음」
    - 처음 값은 `/api/site` 의 원래 값 칸이다(`signup_open` 을 쓰지 않는다).
    - 설명은 지금 폼 값과 저장된 값을 견줘 바뀐다(7.6 — 끌 때·켤 때 경고). `aria-describedby` 로 잇는다.
    - 저장 본문은 칸 넷이다.
    - 단추는 `<ConfirmButton submit label="저장" …>`(해석 13). 대화상자 문구는 Global Constraints.
  - `UserDetailPage` 경고 줄
    - `email_verified_at === null && password_set === true` 일 때만 `dl` 위에 그린다.
    - 인증이 켜져 있으면 둘째 문장을 잇는다(해석 23).
    - 경고 줄의 id 를 「줄 역할」 `select` 의 `aria-describedby` 에 더한다.

- [ ] **Step 1: 실패하는 시험**
  - `SettingsPage.test`
    - 「끔이면_방식_라디오를_고를_수_없다」
    - 「켬_끔_설명_끌_때_켤_때_경고_방식_설명_메일_없음_경고가_칸의_접근_가능한_설명에_든다」(I-6)
    - 「회원가입_받지_않음_값은_signup_closed_로_읽는다」
    - 「저장_본문은_칸_넷이고_site_를_다시_읽는다」
    - 「끄는_저장의_재인증_403_이면_대화상자가_열린다」 — **지금 코드로 Red**(해석 13)
    - 「켜는_저장의_409_는_서버_detail」
  - `UserDetailPage.test`
    - 「경고_줄은_email_verified_at_null_이고_password_set_참일_때만」
    - 「경고_문장이_줄_역할_칸의_접근_가능한_설명에_든다」
    - 「인증이_켜져_있으면_둘째_문장을_잇는다」
    - 「값이_있으면_확인됨_글자가_없다」
    - 「password_set_거짓이면_경고_없이_아직_정하지_않음만」
  - 문구 시험: `UserNewPage.test:73,123`(6.13.5·9.2 의 1-E3 문장), `MailPage.test:32`(5.4 「1-E3 부터」)
- [ ] **Step 2: Red** — `npx vitest run src/features/admin/SettingsPage.test.tsx src/features/admin/UserDetailPage.test.tsx src/features/admin/UserNewPage.test.tsx src/features/admin/MailPage.test.tsx`.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `npm run typecheck`. Expected: 실패 0. `e2e/mail.spec.ts:24` 문구는 같은 커밋에서 바꾸고 Task 12 에서 돈다(해석 24).
- [ ] **Step 4: 변이**(하나씩)
  - 경고 조건을 `email_verified_at === null` 하나로 → Red
  - `ConfirmButton` 을 `Button` 으로 → 대화상자 Red
- [ ] **Step 5: 멈추고 보고하는 조건** — `ConfirmButton submit` 으로 A-201 의 재인증 대화상자를 열 수 없다(공용 `confirm.tsx`·`useSave` 를 바꿔야 한다).
- [ ] **Step 6: 커밋** `가입 11: A-201 이메일 인증·가입 방식·회원가입 받지 않음과 끌 때 재인증 대화상자, A-402 이메일 미확인 경고, 메일 없음 안내의 1-E3 문장`

## E2E

### Task 12: E2E `signup.spec.ts` (스펙 13.2 E2E 두 줄, E3-15·E3-5 의 E2E·E3-12 의 화면 절반, T8, D86 1.16)

**Files:**
- Create: `src/front/e2e/signup.spec.ts`
  - `mailbox` 고정물·`useMailbox`·`adminPost`·`loginAdmin`·`installSite` 를 쓴다.
  - 설정은 `adminPost(page, "/api/admin/settings", 204, { name: "E2E 사이트", … })` 로 바꾼다. 로그인 직후라 재인증 창이 열려 있다.

**Interfaces:**
- Consumes: `e2e/mailbox.ts` 의 `link(to)`. 1·7번 메일의 첫 주소가 토큰 링크다.

- [ ] **Step 1: 시험 쓰기**(메일 링크는 빈 새 문맥에서 연다)
  - 「링크 방식: 빈 새 문맥에서 가입(비밀번호 칸 없음) → 받은 링크 → 새 비밀번호 → /login → 로그인」
  - 「비밀번호 방식: 가입 → 로그인 403 알림 → 받은 링크 → /verify(주소에 # 없음) → 비밀번호 → /login 알림 → 로그인」 — `/verify` 의 `location.href`·요청 주소·`Referer`·`localStorage`·`sessionStorage` 에 토큰이 없다(D86 1.16)
  - 「C-1: 다른 문맥이 받은 확인 링크에 다른 비밀번호를 넣으면 칸 오류이고 가입자의 로그인은 403」
  - 「인증 끔: 가입(비밀번호 칸) → 로그인 → 관리자 상세에 이메일 미확인 경고 줄」
  - 「「가입」을 두 번 눌러도 POST 는 하나」 — `offline` 모의(1-E2 `password.spec` 꼴)
  - 「어두운 테마에서 /signup 의 html 에 dark 와 lang=ko, 320px 에서 /signup·/verify 가로 스크롤 없음」
  - 「가입 닫기: A-201 화면에서 「회원가입 받지 않음」 저장 → 로그인 화면·공개 머리글에 「회원가입」 없음, /signup 은 안내」
- [ ] **Step 2: 실행** — jar 를 만든 뒤 `nice -n 19 npx playwright test e2e/signup.spec.ts e2e/mail.spec.ts e2e/login.spec.ts e2e/install.spec.ts e2e/password.spec.ts`. 실패가 구현 결함이면 앞 Task 로 돌아간다.
- [ ] **Step 3: 변이** — 없음(보안 논리는 서버 시험이 변이로 본다).
- [ ] **Step 4: 멈추고 보고하는 조건** — 빈 새 문맥의 확인 POST 가 CSRF 403 이다(20절 13 의 1-E2 결과와 다르다).
- [ ] **Step 5: 커밋** `가입 12: E2E 회원가입 두 방식·C-1·인증 끔·가입 닫기, 확인 링크의 토큰 누출 검사`

### Task 13: ▶ PR 1-E3 경계 — 문서·전체 시험·빌드·공개 점검·PR 메모

**Files:**
- Modify
  - `docs/decisions.md`
  - `docs/appendix-a.md` — FR-210·FR-214·FR-217 비고
  - `docs/appendix-b.md` — P-101·P-103·P-112·P-113·A-201·A-402 비고
  - 스펙 20절 — 14·21·22·23·26·27·28·29·30·31 끝에 「결과(1-E3): …」 한 줄씩

- [ ] **Step 1: 결정 문서** — `## Phase 1-E3 구현 결과 (<날짜>)` 절을 「1-E2 최종 검토」 뒤에 둔다. 담는 것:
  - 기본 사실
    - Task 별 커밋
    - 마이그레이션 V12 하나, 새 의존성 없음(`git diff main -- …` 빈 값)
  - 결과
    - 이 계획 「스펙 해석」 1~24 의 실제 결과. R1·R2 는 「사용자 확인 전」 그대로 둔다
    - 해석 14 의 Jackson 사실, 해석 18 의 숫자, 20절 결과
  - 바뀐 기존 시험
    - 13.3 과 「자리 가정 정정」 표의 13.3 밖 줄
    - `git diff main...HEAD --numstat` 으로 삭제가 있는 시험 파일을 모두 본다
  - 표
    - 묶음 크기 표: 기준선과 최종. 새 chunk `SignupPage`·`VerifyPage` kB 를 함께 적는다
    - D86 대조: 스펙 15절의 1-E3 열(1.2·1.5·1.6·1.7·1.11·1.13·1.14·1.16·2.5·3.1·7.16)을 아래 완료 기준표의 시험 이름으로 채운다
    - E3-1~15 대조: 코드에서 grep 으로 확정한 시험 이름
    - Review Focus 다섯의 시험
    - 변이 결과: Task 별 개수, 처음부터 Green 이던 것
  - 최종 검토에 넘길 것
    - R2(익명 `mail.failed`)·패키지 순환(해석 3)
    - 21절의 남는 위험 그대로
    - 확인하지 못한 것: Linux CI·Safari·Firefox·실제 메일 업체
  - 사용자 확인 목록 재게시: R1·R2, 남은 S-3a·S-3b·S-3c·U-E4, 1-E2 의 남은 Ruling 후보
- [ ] **Step 2: 전체 시험·빌드**
  - 명령: `nice -n 19 mise run test`, `mise run e2e`, `cd src/front && nice -n 19 npm run build`.
  - 셸·백엔드·프런트·E2E 의 통과·실패 숫자를 적는다. 못 돌린 것은 「미실행」과 이유를 적는다.
  - 빌드는 「larger than 500 kB」 0줄이어야 한다.
  - 계획에 없던 기존 시험이 깨지면 고치기 전에 멈추고 보고한다(20절 23).
- [ ] **Step 3: 공개 점검**
  - `bash scripts/check-public.sh $(git diff --name-only main...HEAD)` 가 exit 0 이다.
  - `git config user.email` 이 noreply 다.
  - 스크래치·`dist/`·`test-results/` 를 정리한다.
- [ ] **Step 4: 커밋** `가입 13: 1-E3 결정·구현 결과를 결정 문서로, D86 대조, 부록 A·B, 스펙 20절 결과`
- [ ] **Step 5: 완료 기준 대조** — E3-1~15 가 모두 시험 이름을 가진다. 빈 줄이 있으면 그 시험을 먼저 만든다.
- [ ] **Step 6: advisor** — 커밋한 뒤, 끝났다고 말하기 전에 부른다.
- [ ] **Step 7: PR 메모**(주 세션에 넘긴다 — push·PR 은 사용자 승인 뒤). 반드시 넣는 것:
  - V12(백필)
  - 머지된 동작 변경: 로그인 403, `auth.login` 범위, A-201 칸 셋, 설치 인증 시각, 문구 셋
  - Ruling 후보 R1·R2
  - 운영 메모(22절 2·3·4·9~12)
  - D86 1.12 미해결(`signup-ip` 포함)
  - 메모리 측정은 Phase 1 끝에 한다
  - 묶음 크기 한 줄

---

## 완료 기준 대조표 (스펙 14절 1-E3)

| 기준 | 시험 | Task |
|---|---|---|
| E3-1 V12·업그레이드 로그인·상세 인증 시각 | `MigrationTest` 「V12_가_확인_표와…」·「업그레이드_뒤_설치_관리자가_403_없이_로그인_204」, `UsersApiTest` 「관리자가_만든_계정과_기본_고정물_계정의_상세는_email_verified_at_이_있다」 | 1·5·8 |
| E3-2 설치 인증 시각 | `InstallApiTest` 「새_설치_관리자의_인증_시각이_채워진다」 | 1 |
| E3-3 세 갈래 같은 응답·T2·발급 위치·메일·429·닫힘·한 번 읽기·표시 이름·일감 조건 | `SignupApiTest` 첫 아홉, `SignupLimitTest` 「여섯째는_429…」, `EmailVerificationTest` 「확인_발급은…」, `PasswordResetTest` 「가입_링크_발급은…」 | 3·4 |
| E3-4 C-1 링크 | `SignupApiTest` C-1 셋, `LoginTest` 「빈_해시_미확인_계정은…」 | 4·5 |
| E3-5 C-1 비밀번호 | `VerifyApiTest` C-1·흐름 셋, E2E 「C-1: …」 | 6·12 |
| E3-6 로그인 403 | `LoginTest` 403 넷 | 5 |
| E3-7 확인 API | `SignupLimitTest` T33, `VerifyApiTest` 표 나눔·세는 관리자·설정 뒤, `EmailVerificationTest` 원문·만료·재발급 | 3·6 |
| E3-8 A-402 경고 조건 | `UsersApiTest` E3-8 둘, `UserDetailPage.test` 경고 다섯 | 8·11 |
| E3-9 로그인 기록 범위 | `LoginTest` 「회원_로그인은…」 | 5 |
| E3-10 A-201 저장 | `SettingsApiTest` 저장·재인증·켜기 | 7 |
| E3-11 모르는 값·`/api/site` | `SettingsApiTest` 「알_수_없는_설정_값은…」, `AuthSettingsTest`, `SiteThemeApiTest` 새 둘 + 기존 바이트·질의 수 | 2·7 |
| E3-12 가입 닫기 | `SignupApiTest` 「가입을_닫으면…」, `SignupLimitTest` 「…닫힘은_버킷보다_먼저」, `VerifyApiTest` 「가입을_닫아도…」, E2E 「가입 닫기: …」 | 4·6·12 |
| E3-13 화면 | `SignupPage.test`, `PasswordNewPage.test` 가입 문장, `SettingsPage.test`, `LoginPage.test` | 9·10·11 |
| E3-14 `/verify` | `VerifyPage.test`, `resetToken.test` | 9 |
| E3-15 E2E | `signup.spec` 링크·비밀번호·끔·두 번·어둠·320px | 12 |

## 묶음 경계 제안(구현 에이전트가 한 번에 돌리는 단위)

| 묶음 | Task | 산출물 | 묶음 끝의 확인 |
|---|---|---|---|
| A 백엔드 기반 | 1~4 | V12·고정물 기본, 설정 한 함수·`/api/site`, 확인 토큰·메일, P-103 | 각 Task 의 클래스. 백엔드 전체는 돌리지 않는다 |
| B 백엔드 흐름 | 5~8 | 로그인 403·재발송·EQ25, P-112, A-201 저장, 상세 칸 | 각 Task 의 클래스(Task 5 의 로그인 영향 목록 포함) |
| C 프런트 | 9~11 | `/verify`, `/signup`·링크, A-201·A-402 화면·문구 | 각 Task 의 vitest + typecheck |
| D 마감 | 12~13 | E2E, 문서·전체 시험·빌드·공개 점검 | 전체(`mise run test`·`mise run e2e`·빌드) |

- A 와 B 사이: Task 4 가 `AuthFixture.startWith` 를 공개로 바꾼다. Task 5 는 Task 4 의 `EmailVerification.send` 를 쓴다.
- C 는 B 의 `schema.d.ts` 에 기댄다. 그래서 B 다음에 돈다.

## 자체 검토

1. **스펙 범위**
   - 7.0~7.9 를 Task 1~12 가 덮는다.
     - 7.1·7.2 는 Task 1, 7.3 은 5, 7.4 는 3·4, 7.5 는 3·6
     - 7.6 서버는 2·7·8, 화면은 11. 7.7 은 5, 7.8 은 2·4·7·10·11·12, 7.9 는 9·10·11
   - 따라오는 절
     - 3.1·3.4: Task 2. 3.5 의 버킷 둘: Task 4·5. 3.6 의 1-E3 행: Task 5·7
     - 5.4·6.13.5·9.2 의 PR 별 문장: Task 8·11. 6.13.4 의 가입 문장: Task 9
     - 8절 1·2·7: Task 3
     - 13.3 의 1-E3 행 전부: Task 1·2·5·6·7·8·9·10·11. `ReauthTargetsTest` 는 그대로이고 Task 7 이 돌린다
   - 경계: P-113·R10·가입 경로 칸·정리 작업은 어느 Task 에도 없다 — 의도다.
2. **보안 Red**(변이를 거는 곳)
   - 토큰 원문·한 번·재발급·`FOR SHARE`: 3
   - 같은 응답·발급 위치·T2·닫힘 차례·한 번 읽기·C-1(링크)·버킷: 4
   - 403 의 자리(대조 뒤·관리자 밖)·재발송 버킷·EQ25·백필: 5
   - C-1(비밀번호)·표 나눔·로그인 버킷 공유·읽기 검사 차례: 6
   - 조건부 재인증·세션 끊기·409·강한 쪽 읽기: 2·7
   - 토큰 조각: 9. 두 번 보내기: 10. 경고 조건·재인증 대화상자: 11
3. **이름 일치**: Task 사이에서 다음 이름을 맞췄다.
   - 서버
     - `AuthSettings`(`KEYS`·`of`·`read`·`signupOpen`·`branch`·`Branch`)
     - `EmailVerification`(`HOURS`·`Verifying`·`issue`·`issueFor`·`check`·`confirm`·`letter`·`send`·`loginBlocked`)
     - `PasswordReset.issueForSignup`, `MailQueue.Kind.SIGNUP_LINK`·`SIGNUP_EXISTS`·`SIGNUP_VERIFY`
     - `MailTexts.signupLink`·`signupExists`·`signupVerify`
     - `SignupController.SignupInput`·`CLOSED`, `VerifyController.VerifyInput`·`WRONG`
     - `LoginUser.verified`, `RateLimitProperties.signupIpPerHour`·`verifyResendPerHour`
     - `SettingsController.SettingsRequest`·`UNVERIFIED_SELF`·`BAD_METHOD`, `UserDetail.emailVerifiedAt`
   - 프런트: `peekVerifyToken`·`clearVerifyToken`·`VerifyPage`·`SignupPage`·`UserMenu({ signup })`
4. **기존 호출처**: 시그니처가 바뀌는 것은 넷이다. 호출처는 모두 같은 Task 에서 고친다.
   - `LoginUser.of`: `AuthConfig`·`EmptyHashTest`, Task 5
   - `RateLimitProperties` 생성자: `RateLimiterTest:104`, Task 4·5
   - `EmailVerification` 생성자: 빈 주입, Task 4·5
   - `SettingsRequest`: 기존 이름만 보내는 호출은 N-21 로 그대로
5. **분량**
   - Task 13개다(스펙 24절 가늠 13 — 보안 재결정 2 뒤에도 묶어서 그대로).
   - 코드 블록이 없다. 시그니처·SQL 자리(스펙 절 번호)·시험 이름·명령만 적었다.
   - 문구는 스펙 절을 가리키고, 계획이 정한 문구만 Global Constraints 에 적었다.

---

## 독립 검토 반영 (2026-12-07, 구현 전 — 위 본문과 충돌하면 이 절이 우선)

독립 검토자가 스펙·코드로 대조했다. 보안 구멍은 없고, 구현을 막는 것 하나와 권고 여섯이 나왔다.

- **필수 R-1 (Task 3)**: `account/PasswordResetTest` 「편지는_종류마다…」(`:187` 근처)가 `Kind.values()` 전부로 `reset.letter` 를 부른다. 해석 10 대로 `SIGNUP_EXISTS`·`SIGNUP_VERIFY` 가 예외를 던지면 이 시험이 깨진다. Task 3 에서 이 루프를 `letter` 가 만드는 네 종류로 좁힌다(단언은 약해지지 않는다 — 대상 종류만 줄고, 새 종류는 `EmailVerification` 시험이 따로 지킨다). 결정 문서 「바뀐 기존 시험」에 적는다. `SIGNUP_LINK` 는 스펙 8절 1번 문구로 그 루프의 단언(`/password/new#`·`/password/reset` 두 줄, 「30분」)을 통과한다.
- **R-2 (Task 5)**: `loginBlocked` 의 계약은 「인증 켬이면 늘 참, 메일·버킷은 **재발송을 보내는지만** 가른다」다. 메일이 없거나 버킷이 막혀도 로그인은 403 이다(스펙 7.3·7.6, C-1). Step 4 변이에 「메일 없으면 거짓」과 「버킷 막히면 거짓」 둘을 더하고 각각 Red 를 확인한다.
- **R-3 (Task 4, 해석 8)**: 익명 일감 셋(`SIGNUP_EXISTS`·`SIGNUP_VERIFY`·`SIGNUP_LINK` 중 익명인 것)이 설정 없음 갈래에서 `mail.failed … other` 행을 남기지 않게 한다. 먼저 `MailQueue.deliver` 의 갈래를 읽어 target 을 null 로 주면 행이 안 생기는지 확인한다. 안 생기면 익명 일감의 target 은 null 로 한다(관리자 종류만 행을 남긴다는 1-E2 해석 7·`MailQueueTest:223` 와 같게). 그렇지 않으면 이 갈래를 R2 에 적고 사용자 확인으로 올린다.
- **R-4 (Task 11, 해석 13)**: A-201 의 `ConfirmButton submit` 이 제출 알림을 그리므로 `SettingsPage.tsx` 의 기존 `SaveAlert` 는 지운다. 시험으로 `role="alert"` 가 하나뿐임을 단언한다.
- **R-5 (Task 4, 해석 6)**: 「설정 한 번 읽기」 시험은 끔·새 주소 갈래만이 아니라 **세 갈래 × 새/중복 모두**에서 `MailSettings` 읽기 증분 1 을 본다(Task 4 의 래치 일감으로 발송 스레드를 멈춘 채). 끔·중복에서 두 번째 읽기(`configured()`)를 쓰는 구현이 Red 여야 한다.
- **R-6 (해석 14)**: A-201 의 참·거짓 칸에 `"true"`·`1` 이 오면 Jackson 3 이 변환해 204 가 될 수 있다. 실제 상태를 사실로 적되, 스펙 7.6 「아니면 400」보다 약한 것이면 **Ruling 후보(사용자 확인 전)** 로 결정 문서에 올린다. 보안 영향은 없다(변환 값도 재인증을 거치고 저장된 값과 견준다).
- **R-7 (Task 6 차례 4)**: 로그인 호출의 `catch` 는 `LoginController` 와 같게 한다 — `InternalAuthenticationServiceException` 은 500, `AuthenticationException`·`IllegalArgumentException` 은 422.
