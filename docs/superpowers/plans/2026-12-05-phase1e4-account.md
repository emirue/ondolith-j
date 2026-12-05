# Phase 1-E4 내 계정 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 회원(역할 없음 포함)이 `/me` 에서 표시 이름을 바꾸고 `/me/password` 에서 현재 비밀번호로 비밀번호를 바꾼다. 다른 기기의 로그인은 끊기고 이 기기는 새 세션 ID·새 CSRF 토큰으로 이어진다. 관리자는 A-402 에서 남의 표시 이름을 고친다. 표시 이름 상한은 어디서나 100 이다.

**Architecture:**
- 서버: 넷째 처리기 표시 `@SignedIn`(로그인만 요구)을 기동 점검이 센다. 본인 전용 API 둘은 기존 `auth/MeController` 에 넣는다(`/api/me` 무리, `SessionContextRepository.token`·`AUTH_AT` 이 패키지 안이다).
- P-109 의 한 문장 쓰기는 작은 `@Component` `auth/PasswordChange` 로 뗀다. 스펙이 정한 「직접 호출」 시험의 이음매이고, 1-E2 가 이 문장을 CTE 로 넓힌다. A-402 수정은 `admin/UsersController` 에 한 처리기를 더한다.
- 프런트: `/me`·`/me/password` 는 `PublicShell` 안의 `lazy` 화면이다. 머리글 `UserMenu` 에 「내 정보」 링크를 단다. A-402 상세에 작은 폼을 단다.
- 마이그레이션이 없다. 새 의존성이 없다. 메일·토큰 표(V11)·`user.reset_password` 에 기대지 않는다.

**Tech Stack:** Spring Boot 4.1.2, Java 25, Spring Security 7.1.2(메서드 보안·`csrf.spa()`), Spring Session JDBC, PostgreSQL 18, React 19.3.1, React Router 8.5.1, TanStack Query 5.107.1, react-hook-form + zod(기존 `lazy` 묶음), Vitest(jsdom), Playwright(빌드 산출물 + 실제 jar).

**Spec:** `docs/superpowers/specs/2026-12-05-phase1e-accounts-design.md`
- 이 계획의 범위는 4절(1-E4)이다. 기대는 절은 0.2·3.6·3.7·4.1~4.6·9.1·9.2·10절·13.2 「1-E4」·13.3·14절 E4-1~11·15절·16절 N-1·N-5·N-8·N-19·20절 9·10·22·23 이다.
- 사용자 확인 임시 기본값(19절)이 다른 절보다 우선한다. 1-E4 에 닿는 것은 **U-E2**(표시 이름 상한 100, 임시 (b))뿐이다.
- Task 에이전트는 먼저 ledger 의 dev-rules.md 를 읽는다.

**메모리 측정은 Phase 1 이 끝난 뒤 한 번에 한다**(사용자 지시 2026-12-03, 스펙 머리말). 이 계획에 측정 Task 는 없다. 빌드의 chunk kB 기록은 측정이 아니라 빌드 출력이다.

## Global Constraints

이어받는 것(1-D 계획 그대로)
- 저장소는 PUBLIC 이다. 실제 메일·홈 경로·비밀을 쓰지 않는다. 시험 값은 누가 봐도 가짜다: `*@ondolith.test`, 비밀번호 `AuthFixture.PASSWORD`(`login-pass-4b2e`)와 새 값 `me-new-pass-7c1d`·`wrong-pass-0000` 꼴.
- TDD 로 한다. 실패를 눈으로 본 뒤 구현한다. 단언 완화·skip 은 금지다. 처음부터 통과하는 시험은 Task 의 「변이」로 Red 를 한 번 보고 되돌린다.
- 무거운 작업(빌드·Testcontainers·브라우저)은 한 번에 하나만, `nice -n 19` 로 돌린다. Java 명령은 `mise x --` 를 붙인다.
- 시험 명령
  - 백엔드 한 클래스: `cd src/back && nice -n 19 mise x -- ./mvnw -q -B test -Dtest=<클래스>`
  - 프런트: `cd src/front && nice -n 19 npx vitest run <경로>`, 타입은 `npm run typecheck`
  - E2E 한 파일: `cd src/back && nice -n 19 mise x -- ./mvnw -q -B -DskipTests package` 뒤 `cd src/front && nice -n 19 npx playwright test e2e/<파일>`
  - 전체: `nice -n 19 mise run test`, `mise run e2e`
- 시험 HTTP 는 `127.0.0.1` 로 보낸다.
- 오류는 Problem Details, JSON 은 snake_case, 422 는 최상위 `errors{칸: 문구}` 다. 404·409·403 의 `detail` 은 코드 상수다.
- `operation_logs` 는 지울 수 없다. 행 단언은 새 계정으로 증분으로 한다. 기록기를 부르는 처리기에 `@Transactional` 을 달지 않는다.
- **API 모양을 바꾸는 커밋은 같은 커밋에서 맞춘다**: `OpenApiFileTest:69` 의 경로 목록(정렬 자리)을 고치고, `src/front/openapi.json`·`src/front/src/shared/api/schema.d.ts` 를 다시 만든다(`OpenApiFileTest` 실행 → `cd src/front && npm run gen:api`).
- 빌드 출력·grep 결과 같은 작업 파일은 저장소 밖 스크래치 폴더에 두고 끝나면 지운다. `dist/`·`test-results/` 는 커밋하지 않는다.

1-E4 에서 정한 것(스펙 그대로)
- 경로(N-1)
  - `POST /api/me/display-name`(P-108, `@SignedIn`)
  - `POST /api/me/password`(P-109, `@SignedIn`)
  - `POST /api/admin/users/{id}/display-name`(A-402, `@AdminPermission(Permission.USER_UPDATE)`)
  - 화면 `/me`·`/me/password`
  - `GET /api/me` 는 **바뀌지 않는다**(4.1).
- 표시 이름 상한 **100** — 서버 `SiteName.DISPLAY_NAME_MAX`, 프런트 `DISPLAY_NAME_MAX`(`shared/lib/siteName.ts`) 각 한 곳. 검사는 `SiteName.error(값, DISPLAY_NAME_MAX)`, 저장값은 `SiteName.strip`.
- P-109
  - 현재 비밀번호 1000자 상한.
  - 버킷 키는 `"reauth:" + actor.id()`, 한도 `limits.reauth()`(5/분)다. **재인증 API 와 같은 키**다.
  - 재인증 대상 표 밖이다. 매번 현재 비밀번호를 묻는다.
- 작업 로그(3.6)
  - `auth.password_change`: 본인, `user`/본인 id, 요약 `''`.
  - `user.update`: 관리자, `user`/대상 id, 요약 `display_name`.
  - P-108·P-109 실패·429 는 남기지 않는다.
- 고정 문구 — API
  - 422 `errors.current_password`: 「필수입니다」·「1000자 이하」·「현재 비밀번호가 올바르지 않습니다」
  - 422 `errors.new_password`: `Password.error` 문구 + 「현재 비밀번호와 다르게 정하세요」
  - 422 `errors.display_name`: `SiteName.error` 문구
  - 0행 401: 「로그인이 필요합니다」(진입점과 같은 문구)
  - A-402 404: 「사용자를 찾을 수 없습니다」(기존 `NOT_FOUND`)
  - 429: 「잠시 뒤 다시 시도하세요」(기존 `LoginController.tooMany`)
- 고정 문구 — 앱 로그 INFO(사용자 id 만): P-108 「표시 이름 수정: 사용자 <id>」
- 고정 문구 — 화면(4.6·9.1)
  - 머리글 링크 「내 정보」
  - `/me`
    - `h1` 「내 정보」
    - 「이메일」(글) + 설명 「이메일 주소는 바꿀 수 없습니다.」
    - 칸 「표시 이름」 + 설명 「100자 이하」, 단추 「저장」
    - 알림 「표시 이름을 저장했습니다」
    - 링크 「비밀번호 변경」
    - 읽기 실패 「내 정보를 불러오지 못했습니다」
  - `/me/password`
    - `h1` 「비밀번호 변경」
    - 칸 「계정」·「현재 비밀번호」·「새 비밀번호」·「새 비밀번호 확인」
    - 새 비밀번호 설명 「10자 이상, 72바이트 이하(한글은 약 24자). 바꾸면 다른 기기의 로그인은 모두 끊기고 이 기기는 그대로입니다.」
    - 단추 「비밀번호 바꾸기」
    - 성공 알림(`/me` 에서) 「비밀번호를 바꿨습니다. 다른 기기의 로그인은 모두 끊겼습니다.」
    - 확인 칸 오류 「비밀번호 확인이 다릅니다」
  - 새 폼의 연결 실패 「서버에 연결하지 못했습니다」
  - A-402: 칸 「표시 이름」, 단추 「표시 이름 저장」, 알림 「표시 이름을 저장했습니다」
  - 작업 로그 이름표: `user.update` 「사용자 정보 수정」, `auth.password_change` 「비밀번호 변경」
  - 화면을 받지 못할 때(`LoadFailed`) `name`: 「내 정보」·「비밀번호 변경」
- 접근성(10절)
  - 첫 그리기 초점은 `h1` 이다.
  - 공개 계정 화면의 실패 `role="alert"` 는 초점을 받는다. A-402 는 기존 `SaveAlert` 그대로 초점을 옮기지 않는다.
  - 422 는 칸 옆 오류 + 첫 오류 칸 초점이고 `role="alert"` 가 없다.
  - 비밀번호 칸: `maxLength` 없음, 붙여넣기 허용, 표시 토글 없음.
  - 확인 칸은 프런트만 대조한다. 요청 본문에 확인 값을 싣지 않는다.
  - 422·연결 실패 뒤 입력을 지우지 않는다.
  - 폼은 `useSave`(동기 잠금, `aria-disabled` + 「처리 중…」)를 쓰고 `useMutation` 은 쓰지 않는다.
- 1-E4 가 **하지 않는 것**
  - 인코더 빈 꺼내기(6.10, 1-E2)
  - `OperationLog` 새 오버로드·`recordSystem`(3.6, 1-E1·1-E2)
  - 재설정 토큰 지우기(I-7, 1-E2)
  - `/api/me` 칸 추가, 마이그레이션
  - P-109 는 `UsersController` 처럼 `new BCryptPasswordEncoder()` 와 기존 `record(Actor, …)` 를 쓴다.

## 스펙 해석(스펙이 침묵하거나 두 문장이 갈리는 곳 — 스펙을 따르고 이렇게 읽었다)

1. **칸 검사는 처리기 본문 안의 `FieldErrors` 로 한다**(P-108·P-109 모두, `@Valid` 애너테이션 없음).
   - Spring MVC 는 `@Valid @RequestBody` 검증을 메서드 보안 프록시보다 먼저 한다.
   - 애너테이션으로 두면 익명 + 빈 본문이 422 가 되어 4.3 의 「1 `@SignedIn`(401) → 2 칸 검사」 순서가 뒤집힌다.
2. **표시 이름 상한은 상수 한 벌**이다.
   - 4.2 「새 상수를 늘리지 않는다」와 0.2 「표시 이름 상한(100)을 … 한 곳에 둔다」를 함께 지키는 읽기다: 값은 하나이고, 서버 `SiteName.DISPLAY_NAME_MAX` 한 곳·프런트 `DISPLAY_NAME_MAX` 한 곳에 둔다.
   - P-108·A-402 수정은 처음부터 이 상수를 쓴다. 생성 두 자리는 U-E2 Task(Task 8)가 옮긴다.
3. **E4-5 는 시험 둘로 증명한다.**
   - 스펙의 「처리 함수 직접 호출」은 `PasswordChange.write` 를 옛 `authAt` 으로 부르는 시험이다(빈 값·해시 그대로). 이 함수는 응답을 만들지 않는다.
   - 같은 기준의 「응답은 401」은 HTTP 시험으로 본다. `LastAdminTest` 의 활성화 경쟁 꼴(`LOCK TABLE users IN SHARE MODE` 로 쓰기 직전에 세운 뒤 기준 시각을 올린다)이다.
4. **`useSave`·`SaveAlert` 에 opt-in 옵션 둘을 더한다**(기존 관리자 화면 기본값과 `useSave.test:63,72,86,307` 단언은 그대로).
   - 9.1 「서버 연결 실패(새 폼 모두) — 서버에 연결하지 못했습니다」와 `useSave` 의 지금 문구 「저장하지 못했습니다」가 갈린다 → `offline` 옵션.
   - 10.2 「공개 계정 화면은 알림으로 초점을 옮긴다」와 `SaveAlert`(초점 없음)가 갈린다 → `focus` 옵션.
   - 1-E2·1-E3 공개 화면이 같은 옵션을 쓴다.
5. **`/me*` 의 「로그인 전」은 `/api/me` 의 `user === null` 이다.**
   - `GET /api/me` 는 익명에도 200 이라 `AdminGate` 처럼 401 로 가를 수 없다.
   - 그래서 갈래가 둘이다: `user === null` 이면 `/login?next=…` 로 보내고, 쿼리가 실패하면 「내 정보를 불러오지 못했습니다」 alert 를 보인다.
6. **E4-4·E4-10 의 「다음 요청 200 / 다른 세션 401」은 `@SignedIn` POST 로 단언한다.**
   - 이 세션은 P-108 저장 204, 다른 세션은 P-108 401 이다. admin 이면 `GET /api/admin` 도 된다.
   - `GET /api/me` 는 익명에도 200 이라 증명이 되지 않는다. P-108 저장 한 번이 새 세션 ID·새 CSRF 토큰을 함께 쓴다.
7. **E4-8 「기동이 멈춘다」**: `GuardCheck.check`·`checkAdminPaths` 단위 시험이 문제를 내는 것을 본다. 문제 목록이 비어 있지 않으면 `afterSingletonsInstantiated` 가 던지는 길은 기존 컨텍스트 시험(「관리자_경로에_admin_access_가_빠진_표시가_있으면_기동이_멈춘다」 등)이 이미 본다. 새 고정물을 두지 않는다.
8. **U-E2 Task 는 Task 8 이다**(E2E 뒤, 경계 Task 앞).
   - 스펙 4.5·0.2 가 「1-E4 의 마지막 Task(떼어 낼 것)」로 정했다. 받은 순서(백엔드 → 프런트 → E2E → 문서)와 여기서만 다르다.
   - 그 스펙 변경 행은 `docs/decisions.md` 「머지된 동작을 바꾸는 스펙 변경」 표에 이미 있다(「표시 이름 상한 | 생성 1~50자 | 어디서나 1~100자 | 1-E4 | U-E2 가 (b)일 때」).
9. **13.3 의 「`UserMenu` 를 그리는 시험」은 바뀌지 않고 늘기만 한다**(확인).
   - `PublicShell.test` 는 `UserMenu` 를 주석으로만 말하고, `SiteHeader.test` 는 넘겨받은 노드를 그린다. 머리글 내용을 정확히 단언하는 기존 시험이 없다.
   - 13.3 에 빠진 1-E4 행 둘도 이 계획이 맡는다: `ReauthTargetsTest`(3.7 이 NOT_TARGETS 에 A-402 수정을 더한다)와 `OplogPage.test`(3.6 의 이름표 둘).
10. **P-109 성공 때 재설정 토큰 지우기(I-7, 4.3 7번의 CTE)는 1-E2 에서 추가한다.** 이 계획의 문장에는 그 줄이 없다(토큰 표 V11 이 1-E2 에서 생긴다). 1-E2 는 `PasswordChange.write` 의 문장을 넓히고, `MeApiTest` 에 「P109_쓰기가_0행이면_재설정_토큰은_남는다」를 같은 직접 호출로 더한다.

11. **0.2 「순서의 근거」의 「(1-E2 빈 해시 Red) 로그인·재인증·P-109 가 모두 401」은 다른 절과 어긋난다.** 4.3·N-5 는 P-109 불일치를 422 `errors.current_password` 로, 6.10 은 「재인증 403·P-109 의 422」로 정했다. 13.2 의 시험 이름도 「모두_실패」다. 1-E4 는 4.3 을 따른다. 그 문장은 1-E2 계획에서 바로잡는다.

## Review Focus

스펙이 함의하지만 완료 기준 시험이 직접 다루지 않아, 사람이 쓰다 부딪히기 쉬운 다섯이다. 각 줄의 시험은 소유 Task 에 넣었다.

1. **익명이 빈 본문 `{}` 을 보내도 401** — 422 가 아니다(해석 1). → Task 1·2 「익명은_401_problem」
2. **P-109 뒤 옛 세션 ID 쿠키를 심어 보내면 401** — 세션 고정. 재발급이 ID 를 바꾸지 않으면 그 쿠키가 살아 있다. → Task 2
3. **표시 이름이 빈 계정**(설치 관리자는 `display_name` 이 빈 값) — `/me` 칸이 비어 열리고, 비워 저장하면 「필수입니다」이고 요청이 0 이다. → Task 4
4. **`/me/password` 의 401·429·연결 실패 뒤 입력이 남고 알림이 초점을 받는다** — 사용자가 같은 제출을 되풀이해 분당 한도를 태우지 않게(10.2·10.4). → Task 5
5. **관리 화면 머리글도 `UserMenu` 다**(`App.tsx:59`). 「내 정보」가 더해져도 관리 화면 320px 에서 가로 스크롤이 없다(`e2e/menus.spec.ts:122-128` 이 단언한다). → Task 4(줄바꿈 클래스)·Task 7(그 E2E 를 돌린다)

---

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리**
  - `git status` 가 깨끗하다.
  - `git branch --show-current` 는 주 세션이 정한 1-E4 브랜치다. 스펙 커밋 `d3a6d18` 위에 있다.
  - rebase·reset 하지 않는다.
- [ ] **Step 2: 번호·의존성**
  - `ls src/back/src/main/resources/db/migration` 의 마지막이 `V10__theme_upload.sql` 이다. 1-E4 는 새 파일을 만들지 않는다(20절 22).
  - `git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 가 비어 있다. 비어 있지 않으면 멈추고 보고한다.
- [ ] **Step 3: 기준선 빌드**
  - `cd src/front && nice -n 19 npm run build` 출력에서 공개 `index-*.js`·`AdminGate-*.js` kB 와 「larger than 500 kB」 줄 수를 스크래치에 적는다.
  - 기대: 336.15 kB · 84.54 kB · 0줄(`docs/decisions.md` 1-D 최종 빌드). 다르면 그 값을 새 기준선으로 적는다. `dist/` 는 지운다.

---

### Task 1: `@SignedIn`·기동 점검·P-108 본인 표시 이름 (스펙 3.7·4.1·4.2, E4-1·E4-8)

**Files:**
- Create: `src/back/src/main/java/dev/ondolithj/auth/SignedIn.java`, `src/back/src/test/java/dev/ondolithj/auth/MeApiTest.java`
- Modify: `auth/GuardCheck.java`, `auth/MeController.java`, `shared/SiteName.java`, `src/front/openapi.json`·`src/front/src/shared/api/schema.d.ts`(생성)
- Modify(시험): `auth/GuardCheckTest.java`, `auth/AuthFixture.java`, `OpenApiFileTest.java`

**Interfaces:**
- Produces
  - `@SignedIn`
    - `public @interface SignedIn` — `@Target({METHOD, TYPE})`·`@Retention(RUNTIME)`·`@Documented`·`@PreAuthorize("isAuthenticated()")`. `PublicApi` 와 같은 꼴이다.
    - `GuardCheck.check` 의 표시 목록에 넷째로 든다. 메서드·클래스를 합쳐 정확히 하나 규칙은 그대로다.
    - `checkAdminPaths` 는 `@PublicApi` 와 같이 `@SignedIn` 도 `/api/admin` 경로에서 문제로 센다. 문제 문구에 `@SignedIn` 을 넣고, 기존 「@PublicApi」 문구는 남긴다(기존 단언 `.contains("@PublicApi")`).
  - `SiteName.DISPLAY_NAME_MAX = 100`(`public static final int`).
  - `MeController`
    - `record DisplayNameInput(String displayName)` — 고정 레코드다. 본문의 다른 칸은 읽지 않는다.
    - `@SignedIn @PostMapping("/api/me/display-name") ResponseEntity<?> displayName(@RequestBody DisplayNameInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request)`
      - 순서(4.2): `SiteName.error(in.displayName(), DISPLAY_NAME_MAX)` → 422 `errors.display_name`(`FieldErrors`) → `UPDATE users SET display_name = ?, updated_at = now() WHERE id = ? AND is_active` → 0행이면 401 → INFO 로그 → 204.
      - 작업 로그를 남기지 않는다.
    - `private ResponseEntity<ProblemDetail> signedOut(HttpServletRequest request)` — 세션이 있으면 `invalidate()` 하고, 401 Problem Details 「로그인이 필요합니다」를 낸다. Task 2 도 쓴다.
    - `@ApiResponse` 는 4.1 표의 코드(204·400·401·403·422)를 기존 꼴로 단다.
  - `AuthFixture`
    - `public void awaitLockWaiters(int n)` — `LastAdminTest.awaitWaiters` 와 같은 질의(`SELECT count(DISTINCT pid) FROM pg_locks WHERE NOT granted`), 100ms 마다, 10초 상한이다. 그 시험은 패키지가 달라 부를 수 없다.
    - `LastAdminTest` 는 바꾸지 않는다.

- [ ] **Step 1: 실패하는 시험**
  - `GuardCheckTest` — 단위 시험용 클래스 `SignedInOnly`(메서드에 `@SignedIn`)·`SignedInAndClass`(클래스 `@RequiresPermission(ADMIN_ACCESS)` + 메서드 `@SignedIn`)를 더한다.
    - `SignedIn_하나는_통과`: `problems(SignedInOnly.class)` 가 비었다.
    - `SignedIn_이_다른_표시와_겹치면_문제`: `problems(SignedInAndClass.class)` 가 원소 하나이고 「둘 이상」을 담는다.
    - `admin_경로의_SignedIn_은_문제`: `adminPathProblems(SignedInOnly.class)` 가 원소 하나이고 `/api/admin`·`SignedInOnly#m` 을 담는다. `/api/x` 경로는 빈 목록이다.
  - `MeApiTest`(새, `AuthFixture.start(false)` 하나, `SEQ` 로 고유 이메일, `UsersApiTest` 의 `one(sql, …)`·`fieldError` 꼴 도우미)
    - `익명은_401_problem`: 새 클라이언트가 `{"display_name":"새 이름"}` 와 `{}` 를 보낸다. 둘 다 401, `Content-Type` 에 `problem+json`, `detail` 「로그인이 필요합니다」. **Red 에서 실제 상태를 기록한다. 403 이면 멈추고 보고한다**(20절 9).
    - `역할_없는_회원은_204_이고_api_me_의_display_name_이_바뀐다`: `f.user(email)`(역할 없음)로 로그인하고 `" 새 이름 "` 을 보낸다 → 204. `GET /api/me` 의 `user.display_name` 이 `"새 이름"`(앞뒤를 뺐다)이다.
    - `회수된_세션은_401`: 로그인 뒤 `UPDATE users SET sessions_valid_from = sessions_valid_from + interval '1 second' WHERE id = ?` → 401, 이름이 그대로다.
    - `CSRF_없으면_403`: `postRaw` → 403, 이름이 그대로다.
    - `표시_이름은_1자에서_100자`
      - `"가".repeat(101)`·`"   "`·`" "`·`"​"`·`"a\u0000b"`·`"a\nb"`·칸 없음(`{}`)은 각각 422 `errors.display_name` 이고 DB 값이 그대로다.
      - `"가".repeat(100)` 은 204 다.
    - `본문의_id_email_은_읽지_않는다`: `{"display_name":"내 이름","id":<다른 계정 id>,"email":<다른 이메일>}` → 204. 다른 계정의 이름은 그대로고 자기 이름만 바뀐다.
    - `요청_중에_비활성화되면_0행이고_401`
      - 시험 연결이 트랜잭션에서 `LOCK TABLE users IN SHARE MODE` 를 잡는다. 그 상태로 `postAsync` 로 보내고 `f.awaitLockWaiters(1)` 로 요청이 잠금을 기다리는지 본다.
      - 같은 트랜잭션에서 `UPDATE users SET is_active = false WHERE id = ?` 를 하고 커밋한다.
      - 응답은 401 이고 이름이 그대로다. `LastAdminTest.afterCheck` 꼴, `lock_timeout 5s`·`statement_timeout 30s` 를 건다.
    - `표시_이름_수정은_작업_로그를_남기지_않는다`: 그 계정의 `action <> 'auth.login'` 행 수가 0 이다.
  - `OpenApiFileTest` 경로 목록에 `/api/me/display-name` 을 정렬 자리(`/api/me` 바로 뒤)에 넣는다.
- [ ] **Step 2: Red** — `-Dtest='GuardCheckTest,MeApiTest,OpenApiFileTest'`
  - Expected: `SignedIn` 이 없어 컴파일 실패.
  - 애너테이션만 먼저 두면 `SignedIn_하나는_통과` 가 「표시가 없다」로, `MeApiTest` 가 404 로 실패한다(옳은 이유).
- [ ] **Step 3: 구현** — `SignedIn`, `GuardCheck` 두 자리, `SiteName.DISPLAY_NAME_MAX`, `MeController` 처리기·`signedOut`, `AuthFixture.awaitLockWaiters`, OpenAPI 재생성.
- [ ] **Step 4: Green**
  - 같은 명령, 그 뒤 `cd src/front && npm run gen:api && npm run typecheck`.
  - 백엔드 전체(`-Dtest` 없이)도 돌린다 — 표시 규칙이 다른 처리기를 막지 않는지 본다. Expected: 실패 0.
- [ ] **Step 5: 변이**(하나씩 Red 를 보고 되돌린다)
  - `check` 의 표시 목록에서 `SignedIn.class` 를 뺀다 → `SignedIn_하나는_통과` Red.
  - `checkAdminPaths` 의 `SignedIn` 을 뺀다 → `admin_경로의_SignedIn_은_문제` Red.
  - 처리기의 `@SignedIn` 을 `@PublicApi` 로 바꾼다 → `익명은_401_problem` Red.
  - UPDATE 의 0행 갈래를 지운다(늘 204) → `요청_중에_비활성화되면_0행이고_401` Red.
- [ ] **Step 6: 커밋** `내 계정 1: @SignedIn 표시·기동 점검과 본인 표시 이름 API(P-108)`

### Task 2: P-109 비밀번호 변경 (스펙 4.3·6.2.4 의 P-109 행(1-E4 꼴)·3.6, E4-2~E4-6, N-5·N-8)

**Files:**
- Create: `src/back/src/main/java/dev/ondolithj/auth/PasswordChange.java`
- Modify: `auth/MeController.java`, `shared/OperationLog.java`(`Action.AUTH_PASSWORD_CHANGE("auth.password_change", "user")`), `src/front/openapi.json`·`schema.d.ts`(생성)
- Modify(시험): `auth/MeApiTest.java`, `OpenApiFileTest.java`

**Interfaces:**
- Consumes: Task 1 의 `@SignedIn`·`signedOut`·`AuthFixture.awaitLockWaiters`, 기존 빈(`AuthenticationManager`, `RateLimiter rateLimiter`, `RateLimitProperties`, `SessionAuthenticationStrategy loginSessionStrategy`, `SecurityContextRepository`, `OperationLog`), `LoginController.tooMany(Decision)`, `SessionContextRepository.token(Actor)`, `Password.error`, `ClientIp.of`.
- Produces
  - `@Component class PasswordChange`(`auth` 패키지, 생성자로 `JdbcClient`)
    - `Optional<Instant> write(UUID id, String hash, Instant authAt)` — 4.3 7번 문장 그대로. 0행이면 빈 값이다. 1-E2 가 이 문장을 CTE 로 넓힌다.
      ```sql
      UPDATE users SET password_hash = ?,
          sessions_valid_from = GREATEST(now(), sessions_valid_from + interval '1 microsecond'), updated_at = now()
      WHERE id = ? AND is_active AND sessions_valid_from <= ?
      RETURNING sessions_valid_from
      ```
  - `MeController`
    - `record PasswordInput(String currentPassword, String newPassword)` — `toString()` 은 `"PasswordInput[]"`(`ReauthRequest` 꼴).
    - `@SignedIn @PostMapping("/api/me/password") ResponseEntity<?> password(@RequestBody PasswordInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request, HttpServletResponse response)` — 4.3 의 1~13 순서를 따른다.
      - 2번: `current_password` 가 null·빈 값이면 「필수입니다」, 1000자를 넘으면 「1000자 이하」 → 422 `errors.current_password`. 버킷 앞이다.
      - 3번: `limiter.hit("reauth:" + actor.id(), limits.reauth())`, 막히면 `LoginController.tooMany(d)`.
      - 4번: `authentication.authenticate(unauthenticated(actor.email(), current))`.
        - `InternalAuthenticationServiceException` 은 `IllegalStateException` 으로 감싸 500 이다.
        - `AuthenticationException | IllegalArgumentException` 은 422 「현재 비밀번호가 올바르지 않습니다」 + INFO(사용자 id 만)다.
      - 5번: `Password.error(new)`, 이어서 `new.equals(current)` 면 「현재 비밀번호와 다르게 정하세요」 → 422 `errors.new_password`.
      - 6번: 트랜잭션 밖에서 `encoder.encode`(필드 `new BCryptPasswordEncoder()`).
      - 7~8번: `passwordChange.write(actor.id(), hash, actor.authAt())` 가 비면 `signedOut(request)`.
      - 9~12번: `sessionStrategy.onAuthentication` → 돌려받은 시각을 `authAt` 으로 한 새 `Actor` → `SecurityContextHolder`·`contexts.saveContext`. `reauth.stamp` 는 부르지 않는다. 마지막에 `csrf.getToken()`.
      - 9~12번은 `LoginController` 의 같은 줄 순서다.
      - 13번: `operationLog.record(actor, AUTH_PASSWORD_CHANGE, actor.id().toString(), "", ClientIp.of(request))` → 204.
    - `@ApiResponse`: 204·400·401·403·422·429.
  - I-7(재설정 토큰 지우기)은 **1-E2 에서 추가한다**(스펙 해석 10). 이 Task 에는 그 줄이 없다.

- [ ] **Step 1: 실패하는 시험** — 모두 `MeApiTest`. 새 비밀번호 상수는 `me-new-pass-7c1d`.
  - `익명은_401_problem` 을 넓힌다: `/api/me/password` 에 맞는 꼴의 본문과 `{}` 둘 다 401(Review Focus 1).
  - `CSRF_없으면_403_해시가_그대로다`
  - `로그인_직후에도_현재_비밀번호_없이는_422`(E4-2)
    - 로그인 직후(재인증 창 열림) `{"new_password": NEW}` → 422 「필수입니다」.
    - `"current_password": ""` → 「필수입니다」, 1001자 → 「1000자 이하」.
    - 해시가 그대로다(`SELECT password_hash` 전후 비교).
  - `현재_비밀번호가_틀리면_422_이고_행도_새_비밀번호_오류도_없다`(E4-2·E4-6)
    - `wrong-pass-0000` + 9자 새 비밀번호 → 422. `errors` 키가 `current_password` 하나이고 문구는 「현재 비밀번호가 올바르지 않습니다」다.
    - 응답 본문에 두 비밀번호 문자열이 없다. `action <> 'auth.login'` 행이 0, 해시가 그대로다.
  - `새_비밀번호는_Password_규칙이고_현재와_같으면_422`
    - 맞는 현재 + 9자 → 「10자 이상」.
    - 73바이트 → 「72바이트 이하(한글은 약 24자)」.
    - `PASSWORD` 그대로 → 「현재 비밀번호와 다르게 정하세요」.
  - `칸_검사는_버킷을_쓰지_않는다`: `RateLimitTest.withinOneWindow` 안에서 현재 비밀번호 없는 요청 6번이 모두 422 이고, 이어서 맞는 변경이 204 다.
  - `재인증을_틀린_비밀번호로_5번_보낸_뒤_맞는_P109_는_429`(E4-3)
    - `withinOneWindow` 안이다. 계정은 `admin.access` 보유자(`operator`)다 — 재인증 API 가 `@RequiresPermission(ADMIN_ACCESS)`다.
    - `POST /api/admin/reauth` 틀린 비밀번호 5번이 각각 `ReauthApiTest.reauthRequired`. 이어서 맞는 P-109 가 `RateLimitTest.problem429` 이고 해시가 그대로다.
  - `성공하면_다른_세션은_401_이_세션은_새_ID_로_이어지고_새_CSRF_토큰`(E4-4, Review Focus 2)
    - 같은 계정으로 A·B 두 번 로그인한다. A 의 `cookie("SESSION")`·`xsrf()`(먼저 `/api/health`)를 적어 둔다.
    - A 의 P-109 가 204 이고 응답 `Set-Cookie` 에 값이 빈 값이 아닌 `XSRF-TOKEN=` 가 있다.
    - A 의 SESSION·`xsrf()` 가 바뀌었다.
    - A 의 P-108 저장이 204 다(다음 요청, 새 CSRF 토큰).
    - B 의 P-108 이 401 이다.
    - 옛 ID 를 `plant("SESSION", 옛 값)` 한 새 클라이언트의 P-108 이 401 이다.
    - 새 비밀번호 로그인 204, 옛 비밀번호 401.
  - `P109_성공은_auth_password_change_한_행_요약_비움`(E4-6): `target_type='user' AND target_id=본인 AND summary=''` 이 1행이다.
  - `본문의_id_email_역할은_읽지_않는다`(E4-6)
    - 본문에 `id`·`email`(다른 계정)·`roles: ["admin"]`·`is_active: false`·`sessions_valid_from` 을 싣는다 → 204.
    - 다른 계정은 `PASSWORD` 로 로그인 204, 본인은 역할 0·활성이다.
  - `대조_뒤_쓰기_전에_기준_시각이_오르면_쓰기는_빈_값이고_해시가_그대로다`(E4-5, 직접 호출)
    - 로그인한 계정의 `sessions_valid_from` 을 읽어 `authAt` 으로 둔다. SQL 로 1초 올린 뒤 `f.ctx.getBean(PasswordChange.class).write(id, "$2a$10$…가짜", authAt)` 를 부른다.
    - 빈 값이고 해시가 그대로다.
  - `대조_뒤_쓰기_전에_기준_시각이_오르면_응답은_401_이고_해시가_그대로다`(E4-5, 해석 3)
    - Task 1 의 잠금 경쟁 꼴이다. 기다리는 요청을 본 뒤 같은 트랜잭션에서 `sessions_valid_from` 을 1초 올리고 커밋한다.
    - 응답은 401 이고 해시가 그대로다. `auth.password_change` 행이 없다.
  - `성공해도_재인증_창은_열려_있던_대로다`(4.3 11번)
    - admin 둘을 쓴다. 대상은 `f.user(...)` 로 만든 역할 없는 계정이다.
    - (가) 창이 열린 채 P-109 → `POST /api/admin/users/{대상}/deactivate` 204.
    - (나) `f.reauthAt(http, null)` 뒤 P-109 → 같은 요청이 `ReauthApiTest.reauthRequired`.
  - `요청_레코드의_toString_은_비밀번호를_가린다`(단위)
  - `비밀번호가_앱_로그와_응답에_없다(CapturedOutput out)`
    - `ReauthApiTest.비밀번호가_앱_로그와_작업_로그에_없다` 꼴이다. 틀린 시도·성공 뒤 `out` 에 두 비밀번호와 이메일이 없다.
    - 응답 본문에도 두 비밀번호가 없다.
  - `OpenApiFileTest` 경로 목록에 `/api/me/password` 를 넣는다.
- [ ] **Step 2: Red** — `-Dtest='MeApiTest,OpenApiFileTest'`
  - Expected: `PasswordChange` 가 없어 컴파일 실패.
  - 빈 껍데기로 컴파일하면 새 HTTP 시험이 404 로, 직접 호출 시험이 빈 값 아님으로 실패한다.
- [ ] **Step 3: 구현** — `PasswordChange`, `MeController` 처리기·레코드, `Action.AUTH_PASSWORD_CHANGE`, OpenAPI 재생성.
- [ ] **Step 4: Green** — 같은 명령, `cd src/front && npm run gen:api && npm run typecheck`. 그 뒤 `-Dtest='ReauthApiTest,LoginTest,RevocationTest,OperationLogTest'`(같은 버킷·세션 부품을 쓰는 시험). Expected: 실패 0.
- [ ] **Step 5: 변이**(하나씩)
  - 버킷 키 `"reauth:"` → `"password:"` → E4-3 시험 Red.
  - WHERE 의 `AND sessions_valid_from <= ?` 를 뺀다 → 두 E4-5 시험 Red.
  - `sessionStrategy.onAuthentication` 을 지운다 → E4-4(같은 SESSION·옛 ID 살아 있음) Red.
  - `saveContext` 에 옛 `actor` 를 넘긴다 → E4-4 의 A 다음 요청 401 로 Red.
  - 버킷을 칸 검사 앞으로 옮긴다 → `칸_검사는_버킷을_쓰지_않는다` Red.
  - 재인증 창이 열려 있으면 대조를 건너뛴다 → `로그인_직후에도…`(틀린 현재로 204) Red. 「재인증 창으로 대신하면」 변이다.
  - `reauth.stamp(request)` 를 더한다 → `성공해도_재인증_창은…`(나) Red.
  - `toString` 재정의를 지운다 → 단위 시험 Red.
- [ ] **Step 6: 멈추고 보고하는 조건**
  - 잠금 경쟁 시험에서 `awaitLockWaiters(1)` 이 10초 안에 기다리는 연결을 보지 못한다(요청이 잠금 전에 끝났거나 다른 곳에서 막힌다). 이때 시한을 늘리지 않는다.
  - 재발급 뒤에도 SESSION 값이 그대로다.
- [ ] **Step 7: 커밋** `내 계정 2: 비밀번호 변경 API(P-109) — 매번 현재 비밀번호, 재인증 버킷 공유, 한 문장 쓰기와 세션 재발급`

### Task 3: A-402 표시 이름 수정 API (스펙 4.4·3.7 NOT_TARGETS·N-19, E4-7)

**Files:**
- Modify: `admin/UsersController.java`, `shared/OperationLog.java`(`Action.USER_UPDATE("user.update", "user")`), `src/front/openapi.json`·`schema.d.ts`(생성)
- Modify(시험): `admin/UsersApiTest.java`, `auth/ReauthTargetsTest.java`, `OpenApiFileTest.java`

**Interfaces:**
- Consumes: `SiteName.DISPLAY_NAME_MAX`(Task 1).
- Produces
  - `record UserDisplayNameInput(String displayName)`(`UsersController` 안, 고정). `MeController.DisplayNameInput` 과 단순 이름이 겹치면 OpenAPI 스키마 하나로 합쳐질 수 있어 이름을 가른다(같은 단순 이름의 요청 레코드는 저장소에 선례가 없다, 확인)
  - `@AdminPermission(Permission.USER_UPDATE) @PostMapping("/api/admin/users/{id}/display-name") ResponseEntity<Void> displayName(@PathVariable UUID id, @RequestBody UserDisplayNameInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request)`
    - 순서: `SiteName.error(…, DISPLAY_NAME_MAX)` 422 → `UPDATE users SET display_name = ?, updated_at = now() WHERE id = ?` → 0행 404(`NOT_FOUND`) → `operationLog.record(actor, USER_UPDATE, id.toString(), "display_name", ClientIp.of(request))` → 204.
    - `reauth.require` 없음. 자기 계정·R6 검사 없음. 같은 값도 204·기록(N-19).
    - `@ApiResponse`: 204·400·401·403·404·422·429.

- [ ] **Step 1: 실패하는 시험**
  - `UsersApiTest`
    - `표시_이름_수정은_NOT_TARGETS_요약은_display_name`
      - admin 이 `f.reauthAt(http, null)` 로 창을 닫은 채 `" 새 이름 "` → 204.
      - DB 값이 `"새 이름"` 이다. `action='user.update' AND target_type='user' AND target_id=<대상> AND actor_user_id=<admin> AND summary='display_name'` 이 1행이다.
    - `운영자는_403_이고_행이_늘지_않는다`: operator 는 `user.view` 는 있고 `user.update` 는 없다.
    - `없는_id_와_UUID_가_아닌_경로는_404`
    - `수정_표시_이름은_1자에서_100자`: 101자·공백만·제어 문자는 422 `errors.display_name`, 100자는 204.
    - `같은_값도_204_이고_기록한다_자기_계정과_비활성_계정도_된다`(N-19, Review Focus 밖이지만 스펙 결정): 같은 값을 두 번 저장하면 행이 둘이다. 자기 id 는 204, 비활성 대상도 204.
    - `CSRF_없으면_403_익명은_401`
  - `ReauthTargetsTest`
    - `NOT_TARGETS` 에 `"POST /api/admin/users/{id}/display-name"` 을 더한다.
    - `call()` 에 case 를 더한다: `new Call("/api/admin/users/" + ids.user() + "/display-name", "{\"display_name\": \"시험 이름\"}")`. `default -> throw` 라 case 가 없으면 깨진다.
  - `OpenApiFileTest` 경로 목록에 `/api/admin/users/{id}/display-name` 을 넣는다(`/api/admin/users/{id}/deactivate` 뒤, `/api/admin/users/{id}/roles` 앞 — 문자열 정렬).
- [ ] **Step 2: Red** — `-Dtest='UsersApiTest,ReauthTargetsTest,OpenApiFileTest'`. Expected: 새 시험이 404(처리기 없음)로 실패한다. 표만 먼저 고치면 `관리자_경로의_GET_이_아닌_처리기는_모두_분류되고_표의_키는_모두_있다` 가 「표의 키가 없다」로 실패한다.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령, `cd src/front && npm run gen:api && npm run typecheck`. Expected: 실패 0.
- [ ] **Step 5: 변이**(하나씩)
  - `@AdminPermission(USER_UPDATE)` → `USER_VIEW` → 운영자 시험 Red.
  - NOT_TARGETS 줄을 지운다 → 분류 시험 Red.
  - 처리기에 `reauth.require(request)` 를 더한다 → `대상_아님은_창이_닫혀도…`·`표시_이름_수정은_NOT_TARGETS…` Red.
  - 요약을 `""` 로 → Red.
- [ ] **Step 6: 커밋** `내 계정 3: 관리자의 표시 이름 수정 API(A-402, user.update, 재인증 대상 아님)`

### Task 4: `/me` 화면과 머리글 「내 정보」 (스펙 4.6·10절·9.1, E4-9 의 `/me` 절반)

**Files:**
- Create: `src/front/src/features/auth/MePage.tsx`, `MePage.test.tsx`
- Modify: `src/front/src/shared/lib/siteName.ts`, `src/front/src/shared/api/useSave.tsx`·`useSave.test.tsx`, `src/front/src/features/auth/UserMenu.tsx`, `src/front/src/features/site/PublicShell.test.tsx`, `src/front/src/app/App.tsx`·`App.test.tsx`

**Interfaces:**
- Consumes: `POST /api/me/display-name`(Task 1, 생성 타입), `useMe()`, `nameSchema`, `useFocusOnMount`, `LocationProbe`·`renderWithQuery`·`mockApi`(`test-api.tsx`).
- Produces
  - `siteName.ts`: `export const DISPLAY_NAME_MAX = 100;`. 주석의 「사용자 표시 이름은 nameSchema(50)」을 고친다.
  - `useSave` 옵션 `offline?: string` — 연결 실패(`send` 가 던짐) 문구다. 없으면 지금처럼 「저장하지 못했습니다」.
  - `SaveAlert({ failure, focus }: { failure: SaveFailure | null; focus?: boolean })` — `focus` 면 알림 `p` 가 `tabIndex={-1}` 이고 `failure` 가 바뀔 때 초점을 받는다. 없으면 지금 그대로.
  - **1-E2·1-E3 공개 화면이 이 두 옵션을 그대로 쓴다.**
  - `UserMenu`: 로그인 뒤 이메일 · `<Link to="/me">내 정보</Link>` · 「로그아웃」. 감싸는 `div` 에 `flex-wrap`, 이메일에 `break-all` 을 단다(Review Focus 5).
  - `export function MePage()`(react-hook-form + zod, 이 파일은 `lazy` 로만 가져온다). 문구는 모두 Global Constraints 의 `/me` 줄이다.
    - `h1` 은 늘 그려 첫 그리기 초점을 받는다.
    - `useMe()` 가 실패하면 `role="alert"` 읽기 실패 문구.
    - `data.user === null` 이면 `<Navigate to="/login?next=%2Fme" replace />`.
    - 사용자가 있으면 자식 폼 부품을 그린다. 현재 값으로 `defaultValues` 를 정하려고 데이터가 온 뒤 마운트한다.
      - 이메일은 칸이 아닌 읽기 전용 글(`[overflow-wrap:anywhere]`)과 설명이다.
      - 표시 이름 칸: `autoComplete="nickname"`, `aria-describedby` 로 설명(오류가 있으면 설명 id + 오류 id). 스키마는 `nameSchema(DISPLAY_NAME_MAX)`.
      - 단추는 `aria-disabled` + 「처리 중…」.
      - `useSave({ send, success, offline, onSuccess: invalidate ["me"], focus })`, `SaveAlert focus`.
      - 링크는 `/me/password`.
  - `App.tsx`
    - `const MePage = lazy(…)` 를 `LoginPage` 꼴로 두고 실패하면 `<LoadFailed name="내 정보" />` 를 보인다.
    - `PublicShell` 안에 `<Route path="/me" element={<Suspense fallback={null}><MePage /></Suspense>} />` 를 `/:slug` 앞에 둔다.

- [ ] **Step 1: 실패하는 시험**
  - `useSave.test`
    - `offline_을_주면_연결_실패_문구가_그것`
    - `SaveAlert_focus_면_실패_알림이_초점을_받고_없으면_받지_않는다`
    - 기존 「저장하지 못했습니다」 단언은 고치지 않는다.
  - `PublicShell.test`: `로그인했으면_머리글에_내_정보_링크와_로그아웃` — `/api/me` 모의에 `user` 를 준다. 링크 「내 정보」 `href="/me"`.
  - `MePage.test`(`renderWithQuery(…, "/me", { notice: true })`, `Routes` 에 `/me`·`/login`·`LocationProbe`)
    - `로그인_전이면_login_next_me_로_간다`(user null → `/login?next=%2Fme`)
    - `첫_그리기에_h1_초점_이메일은_글과_설명`(이메일이 `textbox` 가 아니다)
    - `표시_이름_칸은_nickname_현재_값_설명_100자_이하`(`toHaveAccessibleDescription` 에 「100자 이하」)
    - `저장은_두_번_눌러도_POST_하나_알림과_me_다시_읽기`(본문 `{display_name}`, status 문구, `GET /api/me` 호출 수 증가)
    - `빈_표시_이름이면_칸이_비어_열리고_비워_저장하면_필수입니다_요청_0`(Review Focus 3)
    - `101자면_100자_이하_요청_0`
    - `422_errors_display_name_은_칸_오류와_초점_alert_없음`
    - `연결_실패면_서버에_연결하지_못했습니다_알림이_초점`
    - `401_이면_로그인이_끝났습니다와_새_탭_로그인_링크`
    - `api_me_가_실패하면_내_정보를_불러오지_못했습니다`
    - `비밀번호_변경_링크는_me_password`
  - `App.test`: `내_정보_chunk_를_받지_못하면_대체_문구`(기존 「로그인_chunk_를_받지_못하면_대체_문구」 꼴, `vi.doMock("@/features/auth/MePage")`)
- [ ] **Step 2: Red** — `cd src/front && nice -n 19 npx vitest run src/shared/api/useSave.test.tsx src/features/auth/MePage.test.tsx src/features/site/PublicShell.test.tsx src/app/App.test.tsx`. Expected: `MePage` 모듈이 없어 실패하고, 옵션·링크 시험이 실패한다. 기존 시험은 통과한다.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령 + `npm test && npm run typecheck`. Expected: 실패 0.
- [ ] **Step 5: 변이**(하나씩)
  - `Navigate` 줄을 지운다 → 로그인 전 시험 Red.
  - `SaveAlert` 에 `focus` 를 넘기지 않는다 → 연결 실패 초점 Red.
  - `offline` 을 빼면 문구 Red.
  - `UserMenu` 의 링크를 지운다 → `PublicShell.test` Red.
- [ ] **Step 6: 커밋** `내 계정 4: /me 화면과 머리글 「내 정보」 — 공개 계정 화면의 알림 초점·연결 실패 문구 옵션`

### Task 5: `/me/password` 화면 (스펙 4.6·10.4·10.5·9.1, E4-9)

**Files:**
- Create: `src/front/src/features/auth/MePasswordPage.tsx`, `MePasswordPage.test.tsx`
- Modify: `src/front/src/app/App.tsx`·`App.test.tsx`

**Interfaces:**
- Consumes: `POST /api/me/password`(Task 2), `useSave`·`SaveAlert` 옵션(Task 4), `passwordSchema`, `useMe()`.
- Produces: `export function MePasswordPage()`. 문구는 모두 Global Constraints 의 `/me/password` 줄이다.
  - `h1` 은 늘 그려 첫 초점을 받는다. `user === null` 이면 `/login?next=%2Fme%2Fpassword`, 읽기 실패면 `/me` 와 같은 읽기 실패 문구.
  - 칸 순서(DOM = Tab 순서)
    - 계정: `id="account"`, `readOnly`, 값은 `user.email`, `autoComplete="username"`, 폼에 등록하지 않음.
    - 현재 비밀번호: `current_password`, `type="password"`, `current-password`.
    - 새 비밀번호: `new_password`, `new-password`. 설명 id 를 늘 `aria-describedby` 에 둔다.
    - 새 비밀번호 확인: `new_password_confirm`, `new-password`.
    - 단추.
  - 스키마
    - `current_password: z.string().min(1, "필수입니다").max(1000, "1000자 이하")`
    - `new_password: passwordSchema`
    - `new_password_confirm` 이 다르면 그 칸에 확인 칸 오류 문구.
    - 어느 칸에도 `maxLength` 속성이 없다.
  - `useSave`
    - `send: ({ new_password_confirm: _, ...body }) => api.POST("/api/me/password", { body })`
    - `success`(성공 알림 문구), `noticePath: () => "/me"`, `onSuccess: () => navigate("/me")`
    - `offline`, `focus: form.setFocus`, `SaveAlert focus`
    - 422 서버 문구는 칸 오류로 보인다.
  - `App.tsx`: `/me/password` 를 `lazy` 로 두고 `LoadFailed name="비밀번호 변경"` 을 보인다.

- [ ] **Step 1: 실패하는 시험** — `MePasswordPage.test`
  - `로그인_전이면_login_next_me_password_로_간다`
  - `첫_그리기_h1_초점_칸_순서와_autocomplete`(계정 `username`·`readonly`, 현재 `current-password`, 새·확인 `new-password`)
  - `새_비밀번호_칸의_접근_가능한_설명에_10자_이상`
  - `비밀번호_칸에_maxlength_가_없다`(세 칸 모두 `not.toHaveAttribute("maxlength")`)
  - `확인이_다르면_요청_0_이고_확인_칸_오류`
  - `보낸_본문의_키는_current_password_와_new_password_뿐`(확인 키 없음)
  - `두_번_눌러도_POST_하나_처리_중`
  - `422_current_password_는_그_칸의_aria_describedby_와_초점`
  - `422_new_password_는_설명_id_와_오류_id_를_함께`
  - `성공하면_me_로_가고_그_주소에_알림`(`Routes` 에 `/me` 탐침, status 문구)
  - `캐시에_비밀번호가_없다`
    - `useSave.test.tsx:130-133` 꼴로 `useQueryClient()` 를 잡는 탐침 부품을 함께 그린다.
    - 성공·실패 뒤 변경 캐시의 `variables` 와 쿼리 캐시 직렬화에 두 비밀번호가 없다.
  - `429_401_연결_실패_뒤_입력이_남고_알림이_초점`(Review Focus 4)
    - 각 갈래에서 세 칸 값이 그대로고 `document.activeElement` 가 `role="alert"` 다.
    - 문구: 429 「잠시 뒤 다시 시도하세요」, 401 「로그인이 끝났습니다」 + 새 탭 링크, 연결 실패 「서버에 연결하지 못했습니다」.
  - `App.test`: `비밀번호_변경_chunk_를_받지_못하면_대체_문구`
- [ ] **Step 2: Red** — `cd src/front && nice -n 19 npx vitest run src/features/auth/MePasswordPage.test.tsx src/app/App.test.tsx`. Expected: 모듈이 없어 실패한다.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령 + `npm test && npm run typecheck`. Expected: 실패 0.
- [ ] **Step 5: 변이**(하나씩)
  - 새 비밀번호 칸에 `maxLength={72}` → Red.
  - `useSave` 대신 `useMutation` 으로 보낸다 → 캐시 시험 Red.
  - `send` 의 확인 키 제거를 지운다 → 본문 키 시험 Red.
  - 실패 때 `form.reset()` → 입력 유지 시험 Red.
  - 설명 id 를 `aria-describedby` 에서 뺀다 → 설명 시험 Red.
- [ ] **Step 6: 빌드 판정**
  - `cd src/front && nice -n 19 npm run build`: 「larger than 500 kB」 0줄. 공개 `index-*.js`·`AdminGate-*.js`·새 `MePage-*`·`MePasswordPage-*` kB 를 스크래치에 적는다.
  - 스크래치 폴더로 `npx vite build --sourcemap --outDir <스크래치>/sm` 를 한 번 더 돌린다. 공개 `index-*.js.map` 의 `sources` 에 `react-hook-form`·`@hookform`·`zod/v4/classic` 이 **없다**. 있으면 멈추고 보고한다(10.6·N-9).
  - 끝나면 `dist/`·스크래치 산출물을 지운다.
- [ ] **Step 7: 커밋** `내 계정 5: /me/password 화면 — 현재 비밀번호·확인 칸, 캐시에 비밀번호 없음`

### Task 6: A-402 표시 이름 폼과 작업 로그 이름표 (스펙 4.6 A-402·4.5 줄바꿈·3.6 이름표)

**Files:**
- Modify: `src/front/src/features/admin/UserDetailPage.tsx`·`UserDetailPage.test.tsx`, `src/front/src/features/admin/UsersPage.tsx`, `src/front/src/features/admin/OplogPage.tsx`·`OplogPage.test.tsx`

**Interfaces:**
- Consumes: `POST /api/admin/users/{id}/display-name`(Task 3), `DISPLAY_NAME_MAX`(Task 4).
- Produces
  - `UserDetailPage` 안 `function DisplayNameForm({ id, value, done }: { id: string; value: string; done: Done })`
    - `dl` 아래, `can?.["user.update"] === true` 일 때만 그린다. 문구는 Global Constraints 의 A-402 줄이다.
    - 칸은 `autoComplete="off"` 이고 현재 값으로 연다.
    - `useSave({ success, offline, onSuccess: () => done(false), focus })`. 확인 대화상자·재인증 없음, `SaveAlert` 는 초점 없이(관리 화면).
    - 스키마 `nameSchema(DISPLAY_NAME_MAX)`.
  - A-402 `dl` 의 표시 이름 `dd` 와 A-401 표의 표시 이름 칸에 `[overflow-wrap:anywhere]` 를 단다(4.5).
  - `OplogPage` `ACTIONS` 에 이름표 둘(Global Constraints)을 더한다.

- [ ] **Step 1: 실패하는 시험**
  - `UserDetailPage.test`
    - `표시_이름_폼은_현재_값_autocomplete_off_저장하면_POST_하나_알림과_다시_읽기`(두 번 눌러 POST 하나, 본문 `{display_name}`, status 문구, 상세 GET 다시)
    - `can_user_update_가_false_면_표시_이름_폼이_없다`
    - `422_errors_display_name_은_칸_오류와_초점`
    - `101자면_요청_0`
    - 기존 「칸: 이메일·표시 이름·상태·만든 날」은 고치지 않는다.
  - `OplogPage.test`: `1-E4 동작 둘의 이름표(스펙 3.6)` — 기존 이름표 시험 꼴이다.
- [ ] **Step 2: Red** — `cd src/front && nice -n 19 npx vitest run src/features/admin/UserDetailPage.test.tsx src/features/admin/OplogPage.test.tsx`. Expected: 폼·이름표가 없어 실패한다.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령 + `npm test && npm run typecheck`.
- [ ] **Step 5: 변이** — `can` 조건을 지운다 → 「false 면 없다」 Red. 이름표 한 줄을 지운다 → Red.
- [ ] **Step 6: 커밋** `내 계정 6: 사용자 상세의 표시 이름 폼과 작업 로그 이름표 둘`

### Task 7: E2E `me.spec.ts` (스펙 13.2 「1-E4」, E4-9 의 320px·E4-10, 20절 10)

**Files:**
- Create: `src/front/e2e/me.spec.ts`

**Interfaces:**
- Consumes: `installSite`·`loginAdmin`·`ADMIN_EMAIL`·`ADMIN_PASSWORD`·`test`·`expect`(`e2e/stack.ts`), `guard`.
- 설치한 admin 계정만 쓴다. 「새 사용자」 폼으로 계정을 만들지 않는다 — 1-E2 가 바꿔야 할 호출처를 13.3 밖에 늘리지 않으려는 것이다.

- [ ] **Step 1: 시험 쓰기**
  - `키보드만으로 비밀번호를 바꾸면 /me 알림, 같은 탭의 다음 저장은 되고 다른 문맥은 401`
    - 준비: 설치 → 문맥 A 에서 `loginAdmin`. `browser.newContext()` 의 문맥 B 에서도 같은 계정으로 `loginAdmin`.
    - A: `page.goto("/me/password")` → `h1` 초점.
    - A: 키보드만 쓴다. `Tab` 마다 `toBeFocused` 로 순서(계정 → 현재 → 새 → 확인)를 보고 `keyboard.type` 으로 넣은 뒤 `Enter` 로 보낸다.
    - A: 주소가 `/me` 이고 `getByRole("status")` 가 성공 문구다.
    - A 의 다음 요청(20절 10): 같은 페이지에서 표시 이름을 넣고 `Enter` → status 「표시 이름을 저장했습니다」.
    - B: `page.request.get("/api/admin")` 이 401 이다.
    - 새 비밀번호로 `loginAdmin` 이 된다.
  - `긴 표시 이름도 320px 에서 가로 스크롤이 없다`
    - admin 의 표시 이름을 `/me` 에서 `"a".repeat(100)` 으로 저장한다.
    - `setViewportSize({ width: 320, height: 700 })` 에서 `/me`·`/me/password`·`/admin/users`·`/admin/users/<admin id>`(목록 링크로 이동)의 `documentElement.scrollWidth ≤ clientWidth` 를 본다(`menus.spec.ts:122` 꼴).
- [ ] **Step 2: 실행**
  - jar 를 만든 뒤 `nice -n 19 npx playwright test e2e/me.spec.ts e2e/menus.spec.ts e2e/admin.spec.ts e2e/login.spec.ts e2e/users.spec.ts`. `UserMenu` 를 쓰는 화면과 관리 화면 320px 단언을 함께 본다.
  - 실패가 구현 결함이면 앞 Task 로 돌아간다.
  - **멈추고 보고**: A 의 다음 저장이 403 이다(20절 10 추정이 틀림 — 프런트가 새 `XSRF-TOKEN` 을 쓰지 않는다). 또는 320px 이 표시 이름이 아닌 다른 칸 때문에 넘친다(1-E4 전부터의 문제 — Ruling 후보).
- [ ] **Step 3: 변이(E2E Red)** — P-109 처리기의 `saveContext` 에 옛 `actor` 를 넘기면 A 의 다음 저장이 「로그인이 끝났습니다」로 Red 다. `UserMenu` 의 `flex-wrap` 을 지우고 `menus.spec.ts` 를 돌려 넘치는지 한 번 본다. 넘치지 않으면 그 사실을 적는다. 둘 다 되돌린다.
- [ ] **Step 4: 기록** — 스펙 20절 9(Task 1 Step 2 의 익명 상태)·10(이 Task)의 결과를 한 줄씩 적어 둔다(Task 9 가 스펙·결정 문서로 옮긴다).
- [ ] **Step 5: 커밋** `내 계정 7: 내 계정 E2E — 키보드로 비밀번호 변경, 다른 문맥 401, 320px`

### Task 8: U-E2 — 관리자 생성의 표시 이름 상한 50 → 100 (스펙 4.5·19절 U-E2, E4-11) — 떼어 낼 마지막 Task

U-E2 답이 (e)(생성만 50)면 이 Task 만 빠지고 상수가 둘이 된다.

**Files:**
- Modify: `admin/UsersController.java:187`, `src/front/src/features/admin/UserNewPage.tsx:24`
- Modify(시험): `admin/UsersApiTest.java:404`, `src/front/src/features/admin/UserNewPage.test.tsx:106-109`

**Interfaces:**
- Consumes: `SiteName.DISPLAY_NAME_MAX`(Task 1), `DISPLAY_NAME_MAX`(Task 4).
- 근거: `docs/decisions.md` 「머지된 동작을 바꾸는 스펙 변경」 표의 「표시 이름 상한」 행. 이미 적혀 있으므로 「먼저 적는다」는 인용으로 끝난다. 시작 전에 그 행이 있는지 본다.

- [ ] **Step 1: 시험을 스펙대로 바꾼다** — 단언 완화가 아니다. 위 스펙 변경 행이 근거다.
  - `UsersApiTest`: `표시_이름은_1자에서_50자` → `표시_이름은_1자에서_100자`. 나쁜 값의 51자를 101자로 바꾸고, 끝 단언을 `"가".repeat(100)` 201 로 바꾼다.
  - `UserNewPage.test`: 「표시 이름 101자·공백만은 보내지 않는다」로 바꾸고 문구를 「100자 이하」로 바꾼다.
- [ ] **Step 2: Red** — `-Dtest=UsersApiTest`(100자가 422) 와 `npx vitest run src/features/admin/UserNewPage.test.tsx`(「50자 이하」가 보임). 이것이 이 Task 의 변이 Red 다.
- [ ] **Step 3: 구현** — 두 자리를 상수로 바꾼다. → **Step 4: Green** — 같은 두 명령 + `npm run typecheck`.
- [ ] **Step 5: 커밋** `내 계정 8: 관리자 생성의 표시 이름 상한을 100 으로(U-E2 임시 기본값)`

### Task 9: ▶ PR 1-E4 경계 — 문서·전체 시험·빌드 판정·공개 점검·PR 메모

**Files:**
- Modify: `docs/decisions.md`, `docs/appendix-a.md`, `docs/appendix-b.md`, `docs/superpowers/specs/2026-12-05-phase1e-accounts-design.md`(20절 9·10 결과 한 줄씩)

**Interfaces:**
- Consumes: 앞 Task 의 기록(20절 9·10 결과, 빌드 kB, 변이 결과, Ruling 후보). 이 Task 는 코드가 없다.

- [ ] **Step 1: 결정 문서** — `## Phase 1-E4 구현 결과 (<날짜>)` 절을 「Phase 1-E 결정」 절 뒤에 둔다. 담는 것:
  - 이 계획 「스펙 해석」 1~11 의 실제 결과
  - 20절 9·10·22·23 결과
  - 바뀐 기존 시험 목록: `GuardCheckTest`·`OpenApiFileTest`·`ReauthTargetsTest`·`UsersApiTest:404`·`UserNewPage.test`. 그 밖에 전체 시험에서 나온 것이 있으면 스펙 변경으로 여기에 먼저 적는다.
  - 묶음 크기 표(기준선 / Task 5 / 최종)
  - D86 대조(아래 표의 각 행: ✓·시험 이름·한계)
  - E4-1~11 대조(아래 표 그대로, 확정한 시험 이름)
  - Review Focus 다섯의 시험 이름
  - 최종 검토에 넘길 것: 고치지 않은 것, Red 를 따로 보지 못한 시험, 확인하지 못한 것(Linux CI 첫 실행·Safari·Firefox)
  - **「1-E2 에서 추가: P-109 쓰기 문장의 재설정 토큰 지우기(I-7)」** 한 줄
  - 사용자 확인 목록 재게시: U-E2 를 맨 위에 두고 U-E4·S-3a·S-3b·S-3c 를 잇는다(S-1·S-2·U-E1 은 2026-12-05 사용자 승인, S-3 은 사용자 답 「두 방식 모두」 — 스펙 19절 기준).
- [ ] **Step 2: 부록**
  - `appendix-a.md`
    - FR-211 비고: 「1-E4: `/me` 표시 이름(P-108), `/me/password` 비밀번호 변경(P-109 — 매번 현재 비밀번호, 재인증 버킷 공유, 다른 세션 끊김), 이메일 변경 없음(EQ21)」 + 시험 이름
    - FR-704 비고: 「표시 이름 수정은 미룬다」를 「1-E4: A-402 표시 이름 수정(`user.update`, 재인증 대상 아님)」으로 바꾼다. 「삭제·비밀번호 재설정은 미룬다」는 남긴다.
  - `appendix-b.md` P-108·P-109·A-402 비고에 1-E4 를 적는다.
- [ ] **Step 3: 전체 시험·빌드**
  - `nice -n 19 mise run test`, `mise run e2e`, `cd src/front && nice -n 19 npm run build`.
  - 셸·백엔드·프런트·E2E 의 통과·실패 숫자를 결정 문서에 적는다. 못 돌린 것은 「미실행」과 이유를 적는다.
  - 빌드: 「larger than 500 kB」 0줄, 공개 `index`·`AdminGate` kB 를 기준선과 나란히 적는다.
  - 계획에 없던 기존 시험이 깨지면 고치기 전에 멈추고 보고한다(20절 23).
- [ ] **Step 4: 공개 점검**
  - `bash scripts/check-public.sh $(git diff --name-only main...HEAD)` → exit 0.
  - `git config user.email` 이 noreply 다.
  - 스크래치·`dist/`·`test-results/` 를 정리한다.
  - 만든 컨테이너·볼륨이 남지 않았는지 `docker ps -a`·`docker volume ls` 를 읽기만 해서 본다.
- [ ] **Step 5: 커밋** `내 계정 9: 1-E4 결정·구현 결과를 결정 문서로, D86 대조, 부록 A·B`
- [ ] **Step 6: 완료 기준 대조** — E4-1~11 이 결정 문서 대조표에서 모두 시험 이름을 가진다. 빈 줄이 있으면 그 기준의 시험을 먼저 만든다.
- [ ] **Step 7: advisor** — 커밋해서 결과를 남긴 뒤, 끝났다고 말하기 전에 부른다.
- [ ] **Step 8: PR 메모**(주 세션에 넘긴다 — push·PR 은 사용자 승인 뒤). 반드시 넣는 것:
  - 「사용자 확인 요청: U-E2(표시 이름 상한 어디서나 100 — 답이 (e)면 Task 8 만 되돌린다)」
  - 다음 PR 의 시작 조건: 1-E1 은 답 없이 시작한다. 1-E2 는 **S-1 답이 필요**하다.
  - 묶음 크기 한 줄(기준선 → 최종, 경고 0)
  - 새 의존성·마이그레이션 없음
  - **D86 1.12 미해결(Phase 4 배포 전 필수)**
  - **메모리 측정은 Phase 1 끝난 뒤(1-E 포함)**

---

## 완료 기준 대조표 (스펙 14절 1-E4)

| 기준 | 시험 | Task |
|---|---|---|
| E4-1 표시 이름 204·`/api/me` 반영, 익명 401, CSRF 403, 101자·공백만·제어 문자 422 | `MeApiTest` 「익명은_401_problem」·「역할_없는_회원은_204_이고_api_me_의_display_name_이_바뀐다」·「CSRF_없으면_403」·「표시_이름은_1자에서_100자」 | 1 |
| E4-2 매번 현재 비밀번호(없음 422·틀림 422 문구) | `MeApiTest` 「로그인_직후에도_현재_비밀번호_없이는_422」·「현재_비밀번호가_틀리면_422_이고_행도_새_비밀번호_오류도_없다」 | 2 |
| E4-3 재인증 5번 실패 뒤 P-109 429 | `MeApiTest` 「재인증을_틀린_비밀번호로_5번_보낸_뒤_맞는_P109_는_429」 | 2 |
| E4-4 다른 세션 401·이 세션 새 ID·다음 요청 성공·새 XSRF 쿠키·새/옛 비밀번호 로그인 | `MeApiTest` 「성공하면_다른_세션은_401_이_세션은_새_ID_로_이어지고_새_CSRF_토큰」 | 2 |
| E4-5 대조 뒤·쓰기 전 기준 시각 상승 → 0행·해시 그대로·401 | `MeApiTest` 「…쓰기는_빈_값이고_해시가_그대로다」(직접 호출) + 「…응답은_401_이고_해시가_그대로다」(잠금 경쟁) — 해석 3 | 2 |
| E4-6 성공 행 하나(요약 `''`)·불일치 행 없음·본문 `id`·`email`·역할 무시 | `MeApiTest` 「P109_성공은_auth_password_change_한_행_요약_비움」·「현재_비밀번호가_틀리면…」·「본문의_id_email_역할은_읽지_않는다」(P-108 은 「본문의_id_email_은_읽지_않는다」) | 2(1) |
| E4-7 A-402 수정 204·`user.update`(`display_name`)·운영자 403·없는 id 404·NOT_TARGETS | `UsersApiTest` 「표시_이름_수정은_NOT_TARGETS_요약은_display_name」·「운영자는_403_이고_행이_늘지_않는다」·「없는_id_와_UUID_가_아닌_경로는_404」, `ReauthTargetsTest` 분류·NOT_TARGETS 시험 | 3 |
| E4-8 `@SignedIn` 통과, 겹침·관리자 경로면 기동 멈춤 | `GuardCheckTest` 「SignedIn_하나는_통과」·「SignedIn_이_다른_표시와_겹치면_문제」·「admin_경로의_SignedIn_은_문제」 + 기존 「…기동이_멈춘다」 경로(해석 7) | 1 |
| E4-9 로그인 전 `/login?next=…`·`h1` 초점·캐시에 비밀번호 없음·`maxlength` 없음·POST 하나·320px | `MePage.test`·`MePasswordPage.test`(로그인 전·초점·캐시·maxlength·POST 하나), E2E 「긴 표시 이름도 320px 에서 가로 스크롤이 없다」 | 4·5·7 |
| E4-10 키보드로 변경·`/me` status·다른 문맥 401 | E2E 「키보드만으로 비밀번호를 바꾸면 /me 알림, 같은 탭의 다음 저장은 되고 다른 문맥은 401」 | 7 |
| E4-11 (U-E2) 생성 100자 201·101자 422 | `UsersApiTest` 「표시_이름은_1자에서_100자」, `UserNewPage.test` | 8 |

## D86 대조 — 1-E4 에 닿는 행 (스펙 15절)

| D86 | 1-E4 에서 | 시험 |
|---|---|---|
| 1.2 세션 재발급 | P-109 성공 때 세션 ID·CSRF 토큰 재발급 | 「성공하면_다른_세션은_401_이_세션은_새_ID_로…」 |
| 1.4 매 요청 기준 시각 | P-109 가 `GREATEST` 로 기준 시각을 옮긴다 | 같은 시험의 B 401 |
| 1.11 속도 제한 | 재인증 버킷을 P-109 와 공유 | 「재인증을_틀린_비밀번호로_5번…429」 |
| 1.13 재인증 대상 | A-402 수정은 NOT_TARGETS, P-109 는 표 밖 | `ReauthTargetsTest`, 「로그인_직후에도…」 |
| 1.17 P-109 매번 비밀번호·같은 버킷 | 4.3 | 「로그인_직후에도…」·「재인증을_틀린…429」 |
| 1.19 자격증명 쓰기 한 문장·세션 유효 확인·`GREATEST` | P-109 의 `WHERE … sessions_valid_from <= authAt`. 토큰 지우기는 1-E2 | E4-5 두 시험 |
| 2.1 처리기 표시·기동 점검 | 넷째 표시 `@SignedIn` | `GuardCheckTest` |
| 2.5 대량 할당 | 새 요청 레코드 셋이 고정 | 「본문의_id_email…」 둘 |
| 3.1 CSRF | 새 POST 셋 모두 `csrf.spa()` | 「CSRF_없으면_403…」 셋 |
| 5.10·6.6 비밀이 로그·응답에 없다 | P-109 레코드 `toString` 가림, 응답에 비밀번호 없음 | 「요청_레코드의_toString…」·「비밀번호가_앱_로그와_응답에_없다」 |

## 자체 검토

1. **스펙 범위**
   - 0.2 의 1-E4 줄(`@SignedIn`·P-108·P-109·A-402 수정·상한 100·`/me`·`/me/password`·A-402 칸·머리글 「내 정보」·U-E2 Task)과 E4-1~11 이 위 표에서 Task 를 가진다.
   - 3.6 의 1-E4 행 둘(`user.update`·`auth.password_change`)과 이름표, 3.7 의 `@SignedIn`·NOT_TARGETS 행, 4.5 의 줄바꿈, 13.2 「1-E4」 후보 전부(`MePasswordPage.test` 포함)가 Task 1~7 에 있다.
   - 경계: V11·메일·`user.reset_password`·인코더 빈·토큰 지우기는 어느 Task 에도 없다 — 의도다(해석 10).
2. **멈춤 조건**
   - 익명 403(Task 1)
   - 잠금 경쟁이 서지 않음·SESSION 그대로(Task 2)
   - 공개 묶음에 폼 라이브러리(Task 5)
   - 다음 저장 403·다른 원인의 320px 넘침(Task 7)
   - 계획 밖 기존 시험 깨짐(Task 9)
3. **이름 일치**: `SignedIn`·`SiteName.DISPLAY_NAME_MAX`·`DISPLAY_NAME_MAX`·`MeController.DisplayNameInput`·`PasswordInput`·`signedOut`·`PasswordChange.write`·`Action.AUTH_PASSWORD_CHANGE`·`Action.USER_UPDATE`·`UsersController.UserDisplayNameInput`·`AuthFixture.awaitLockWaiters`·`MePage`·`MePasswordPage`·`DisplayNameForm`·`useSave` 의 `offline`·`SaveAlert` 의 `focus` 를 Task 사이에서 맞췄다.
4. **Review Focus**: 다섯 줄 모두 소유 Task 의 시험 단계에 이름으로 들어 있다.
5. **분량**
   - 전체 644줄, Task 9개다. 전체를 Task 수로 나누면 약 71줄, Task 절만 세면 Task 하나에 약 48줄이다. 1-D 계획(525줄, Task 22개)은 전체 기준 약 24줄이었다 — 이 계획이 Task 당 두 배 이상 길다.
   - 길어진 까닭: 보안 Red 시험(13.2 「1-E4」)의 이름·단언과 Task 마다의 변이·멈춤 조건을 넣었다. 1-E4 Task 가 1-D Task 보다 시험 수가 많다(P-109 Task 하나에 시험 열다섯 — 하나는 Task 1 시험을 넓힌 것).
   - 스펙 해석 열하나·Review Focus·D86 표가 Task 밖 분량의 대부분이다.
   - 코드 블록은 스펙이 고정한 SQL 하나뿐이다. 나머지는 시그니처·시험 이름·단언·명령이다.
   - 화면·API 문구는 Global Constraints 한 곳에만 두고 Task 는 가리킨다(두 곳을 따로 고치는 일을 막는다).
   - 스펙 표(9.1 문구·13.2·15절)는 필요한 값만 옮기고 나머지는 절 번호로 가리켰다.
