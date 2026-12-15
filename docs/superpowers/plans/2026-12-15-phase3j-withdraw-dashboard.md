# Phase 3-J 탈퇴·사용자 삭제·대시보드 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 회원이 비밀번호를 넣고 스스로 탈퇴(비활성화)하고, 관리자가 주문 기록이 없는 계정을 지우고, 관리자 첫 화면이 사업자 경고·최근 글·최근 주문을 보인다.
- P-110 탈퇴: 비활성화만(RJ-1 (가)), 매번 비밀번호, 재인증과 한 버킷, 마지막 관리자 409.
- A-402 삭제: `user.delete` + 재인증, 주문 RESTRICT 는 DB 가 막고 409, 삭제와 그 기록은 한 트랜잭션.
- A-101 대시보드: 최근 글은 읽기 술어 그대로, 최근 주문은 화면이 조건이 참일 때만 기존 목록을 부른다.
- 작성의 23503 은 게시판 FK 만 404.

**Architecture:**
- **마이그레이션 하나** `V32__user_delete.sql`(권한 한 행, 부여 없음). **새 의존성 없음.**
- 새 백엔드 클래스 하나: `account.WithdrawController`(P-110). 고치는 것: `admin.LastAdmin`(`DEACTIVATE` 상수를 옮겨 받음), `admin.UsersController`(삭제), `admin.AdminController`(대시보드), `account.EmailVerification`(`revoke`), `board.PostsController`(제약 이름), `auth.Permission`·`shared.OperationLog`(키 하나씩).
- 프런트: `features/auth/MeDeletePage.tsx`·`features/admin/DashboardPage.tsx`·`features/admin/shop/DashboardOrders.tsx`(+시험) 새로, `useMe.ts`·`MePage.tsx`·`App.tsx`·`UserDetailPage.tsx`·`AdminLayout.tsx`·`shop/index.tsx`·`OplogPage.tsx` 고침.

**Tech Stack:** 3-I 와 같고 판을 바꾸지 않는다.

**Spec:** `docs/superpowers/specs/2026-12-15-phase3j-withdraw-dashboard-design.md`(검토 반영 확정본)
- 결정 PJ-1~9, 화면·API 2절, 데이터 3절, 완료 기준 P3J-1~10, 실측 5절, 사용자 확인 6절(RJ-1~8·한계).
- Task 에이전트는 실행 세션이 준 지침 파일과 ledger 를 먼저 읽는다.

**메모리 측정은 Phase 3 끝(이 단계 뒤)에 한 번 한다.** 이 계획에 측정 Task 는 없다.

## Global Constraints

**이어받는 것**: 3-I 계획(`docs/superpowers/plans/2026-12-15-phase3i-stock.md`) Global Constraints 를 따른다. 다른 곳은 아래 굵은 글자다.
- `rm` 금지(임시 파일은 저장소 밖 scratchpad 에 두고 지우지 않는다).
- **변이 원복은 cp + cmp 다**(`git restore` 를 쓰지 않는다).
  1. `cp <파일> "$SCRATCH/<파일 이름>.orig"`(`$SCRATCH` 는 실행 세션의 scratchpad — 저장소 밖)
  2. 변이 → 그 시험만 돌려 Red 확인
  3. `cp "$SCRATCH/<파일 이름>.orig" <파일>` → `cmp <파일> "$SCRATCH/<파일 이름>.orig"` 가 0
  4. `git diff --stat` 이 변이 전과 같다
- E2E 는 로컬에서 돌리지 않는다(`npm run typecheck` 로 컴파일만). 실행은 PR CI(push 는 사용자 승인 뒤). **이 계획은 새 E2E 를 더하지 않는다.**
- 명령: 백엔드 `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test -Dtest='<클래스,…>'`, 프런트 `cd src/front && nice -n 19 npx vitest run <경로>`·`npm run typecheck`·`npm run gen:api`. 무거운 일은 한 번에 하나다.
- **「스펙 해석 1」 표의 기존 시험은 그 행의 Task 가 고치고, 그 Task 의 `-Dtest` 에 반드시 넣는다**(3-I 는 `ReauthTargetsTest` 가 Task `-Dtest` 에 없어 전체 시험에서야 드러나 멈췄다). 표 밖의 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.
- **돈을 쓰는 통합 시험은 없다.** 주문은 `RefundFixture.placed`(SQL 행)로만 만든다.
- 커밋 전 `bash scripts/check-public.sh <바뀐 파일>` exit 0, push 하지 않는다. Task 보고는 10줄 이내다.
- **커밋 메시지는 Task 마다 적힌 `탈퇴 N: …`** 이고, 끝에 빈 줄과 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>` 을 붙인다.
- 변이는 「변이 번호 표」에만 건다.
- **백엔드 전체 시험은 Task 2 끝에 한 번이다.** Task 1 은 그 Task 의 클래스와 해석 1 표의 Task 1 행만 돌린다.
- **결정 문서 「Phase 3-J 구현 결과」 절은 「사용자 확인 항목」과 「미실행」 둘만** 적는다. 실측은 스펙 5절의 결과 줄, 변이·묶음 크기는 Task 보고에 적는다.
- **`docs/decisions.md` 는 통째로 읽지 않는다**(7천 줄이 넘는다). `grep -n '^## '` 로 절을 찾아 그 절만 읽는다.
- 사용자 확인 항목(스펙 6절 — RJ-1~8, 한계)에 닿는 새 판단이 생기면 멈춰 보고한다. **RJ-1 은 (가)(비활성만), RJ-3 은 (가)(막지 않음 + 안내)로 만든다** — 사용자 확인 전이다.
- **브랜치는 `feat/phase3j-withdraw-dashboard` 다.** 3-I 브랜치(`feat/phase3i-stock`) 위에 쌓였다. rebase·reset 하지 않는다.
- **새 의존성 없음.** `pom.xml`·`package.json`·`package-lock.json` 은 바뀌지 않는다.

### 3-J 에서 정한 것

**경로**(응답 코드 집합은 스펙 2절 표, OpenAPI 애너테이션에 그대로)

| 경로 | 처리기 | 문 |
|---|---|---|
| `POST /api/admin/users/{id}/delete` | `UsersController.delete` | `@AdminPermission(Permission.USER_DELETE)` + 본문 첫 줄 `reauth.require` |
| `POST /api/me/withdraw` | `account.WithdrawController.withdraw` | `@SignedIn` |
| `GET /api/admin/dashboard` | `AdminController.dashboard` | 클래스의 `@RequiresPermission(ADMIN_ACCESS)` + 메서드 `@BoardScope({ Permission.POST_READ, Permission.POST_READ_SECRET })` |

**타입·상수**(새 이름은 `openapi.json` 에 없다 — Task 1·2 가 `grep` 으로 확인)
- `Permission.USER_DELETE("user.delete", false, false)` — `USER_RESET_PASSWORD` 뒤.
- `OperationLog.Action.USER_DELETE("user.delete", "user")` — `USER_RESET_PASSWORD` 뒤.
- `LastAdmin.DEACTIVATE` — `public static final String`. UsersController.java:85-88 의 글자·주석을 그대로 옮긴다. `UsersController` 는 `LastAdmin.DEACTIVATE` 를 쓴다.
- `UsersController`
  - `static final String ORDERED` = 「주문 기록이 있어 삭제할 수 없습니다. 결제 실패·취소된 주문도 주문 기록입니다. 비활성화하세요」(시험이 쓴다)
  - `private static final String ORDERS_FK = "orders_user_fkey"`
- `account.WithdrawController`
  - `record WithdrawInput(String password)` — `toString()` 이 `"WithdrawInput[]"`(MeController.java:66-70 꼴). 다른 칸은 읽지 않는다.
  - 주입: `JdbcClient`, `AuthenticationManager`, `RateLimiter`, `RateLimitProperties`, `LastAdmin`, `PasswordReset`, `EmailVerification`, `OperationLog`.
- `EmailVerification.revoke(UUID userId)` — `public void`, 있는 `DELETE` 상수(:27)를 쓴다(PasswordReset.java:189 `revoke` 꼴).
- `AdminController`
  - `record DashboardPost(String boardSlug, UUID id, String title, @Schema(nullable = true) String authorName, Instant createdAt)`
  - `record Dashboard(List<DashboardPost> posts)`
  - 생성자 주입 `JdbcClient` 하나.
- `PostsController`: `private static final String BOARD_FK = "posts_board_id_fkey"`(스펙 5절 3).
- 프런트
  - `src/front/src/features/auth/useMe.ts`: `export function useForget()` — `useLogout` 의 `removeQueries` 넷·`resetQueries` 하나·`navigate("/", { replace: true })` 를 옮긴 함수를 돌려준다. `useLogout` 은 `POST /api/auth/logout` 뒤 그것을 부른다(글자·주석 그대로 옮긴다).
  - `src/front/src/features/admin/shop/index.tsx` `SCREENS` 에 `dashboardOrders: DashboardOrders`.

**SQL 글자**
- V32: 주석 한 줄(「3-J 스펙 PJ-3 — 부여 행 없음, superuser 만 행 없이 통과」) + `INSERT INTO permissions (key, description) VALUES ('user.delete', '사용자를 지운다');`
- 삭제: `DELETE FROM users WHERE id = ?`
- 대시보드(스펙 PJ-5):
  `DASHBOARD = BoardAccess.ACTOR + BoardAccess.readable("TRUE") + " SELECT bd.slug AS board_slug, p.id, p.title, NULLIF(u.display_name, '') AS author_name, p.created_at FROM posts p JOIN bd ON bd.id = p.board_id CROSS JOIN actor a LEFT JOIN users u ON u.id = p.author_id WHERE " + BoardAccess.postVisible("p") + " ORDER BY p.created_at DESC, p.id DESC LIMIT 5"`, 바인드 `BoardAccess.binds(actor)`(익명은 401 이라 actor 는 늘 있다). 행 읽기는 SearchController.PAGE 꼴.
  - 옆에 `ponytail:` 「게시판을 건너는 created_at 색인이 없어 읽을 수 있는 발행 글을 모두 정렬한다 — 글이 많아 느려지면 색인(새 번호)」.

**처리기 차례**
- `UsersController.delete`(스펙 PJ-2)
  1. `reauth.require(request)`
  2. `refuse(id, actor, Action.USER_DELETE, SELF, request)`
  3. `String ip = ClientIp.of(request)` 를 잡고 `try { outcome = lastAdmin.run(id, actor.superuser(), () -> { int n = DELETE; if (n == 1) operationLog.recordInTx(actor, Action.USER_DELETE, id.toString(), "", ip); return n; }); } catch (DataIntegrityViolationException e) { … }` — catch 는 ProductsController.java:406-412 꼴로 `PSQLException` ∧ SQLState ∈ {23001, 23503} ∧ 제약 = `ORDERS_FK` 면 `Refused(CONFLICT, ORDERED)`, 아니면 `throw e`.
  4. `switch (outcome)` 는 `deactivate`(:279-296)와 같다 — R6 → `deny(…, USER_DELETE, id, "r6", …)`, REFUSED → `USER_DENIED` `user.delete last_admin` 기록 뒤 409(같은 문구), GONE → 404, DONE → 204. DONE 뒤에 따로 기록하지 않는다(3 에서 남겼다).
- `WithdrawController.withdraw`(스펙 PJ-1 ①~⑦)
  1. 칸: null·빈 값 `FieldErrors(password, "필수입니다")`, 1,000자 초과 「1000자 이하」.
  2. `limiter.hit("reauth:" + actor.id(), limits.reauth())` — 막히면 `ApiErrors.tooMany(d.retryAfterSeconds())`.
  3. `authentication.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(actor.email(), password))` — catch 둘은 MeController.java:172-180 그대로, 422 문구 「비밀번호가 올바르지 않습니다」.
  4. `lastAdmin.run(actor.id(), () -> { int n = jdbc.sql(LastAdmin.DEACTIVATE).param(actor.id()).update(); if (n == 1) { reset.revoke(actor.id()); verification.revoke(actor.id()); } return n; })` — **두 인자**. REFUSED → `Refused(CONFLICT, "마지막 관리자 계정은 탈퇴할 수 없습니다")`(기록 없음). GONE → 세션 버리고 401(MeController.java:213-220 의 몸 그대로). R6 은 두 인자라 오지 않는다 — `case R6` 은 `IllegalStateException`.
  5. `request.getSession(false)` 가 있으면 `invalidate()`, `SecurityContextHolder.clearContext()`.
  6. `operationLog.record(actor, Action.USER_DEACTIVATE, actor.id().toString(), "withdraw", ClientIp.of(request))`.
  7. 204.
- `PostsController` 작성 catch(:441-447): `tooBig(e)` 다음 조건을 `e.getMostSpecificCause() instanceof PSQLException x && "23503".equals(x.getSQLState()) && x.getServerErrorMessage() != null && BOARD_FK.equals(x.getServerErrorMessage().getConstraint())` 로 좁힌다(CommentsController.java:155-158 꼴). 주석은 「게시판 FK 만 — 작성자 FK(계정 삭제)는 500 그대로(3-J PJ-9)」.

**고정 문구**(스펙 2절 글자. 없는 것은 임의값 — 결정 문서 「사용자 확인 항목」에 올린다)

| 곳 | 글자 |
|---|---|
| 삭제 409(주문) | `ORDERED` |
| 삭제 409(마지막 관리자) | 「마지막 관리자는 비활성화·삭제할 수 없습니다」(기존) |
| 탈퇴 409 | 「마지막 관리자 계정은 탈퇴할 수 없습니다」 |
| 탈퇴 422 | 「필수입니다」·「1000자 이하」·「비밀번호가 올바르지 않습니다」 |
| 탈퇴 화면 안내 | 스펙 2절 네 문단(넷째는 `useSite().data?.order_view === true` 일 때) |
| 탈퇴 체크 | 「스스로는 되돌릴 수 없음을 이해했습니다」 |
| 탈퇴 화면 h1·단추·성공 | 「회원 탈퇴」(임의값 — 원문 11:91)·「탈퇴」(임의값)·「탈퇴했습니다」 |
| 내 정보 링크 | 「회원 탈퇴」 |
| 삭제 단추 | label 「삭제」, title 「사용자를 삭제할까요?」(임의값), description 스펙 2절, 성공 「사용자를 삭제했습니다」(임의값) |
| 대시보드 | h2 「대시보드」, h3 「최근 글」·「최근 주문」(임의값), 빈 안내 「위 메뉴에서 관리할 항목을 고르세요」, 작성자 없음 「이름 없음」, 경고는 SettingsPage.tsx:139 글자 그대로 + 링크 「사이트 설정」 |
| 작업 로그 요약 | 탈퇴 `withdraw`, 삭제 빈 글자, 거절 `user.delete self`·`user.delete r6`·`user.delete last_admin` |
| `OplogPage` 이름표 | `"user.delete": "사용자 삭제"` |

## 스펙 해석(스펙이 침묵하거나 코드와 갈리는 곳)

1. **바뀌는 기존 시험**(grep 으로 찾음). 그 Task 가 고치고 그 Task 의 `-Dtest`(또는 vitest 경로)에 넣는다. 표 밖이 깨지면 멈춘다.

   | 시험 | Task | 까닭 |
   |---|---|---|
   | `MigrationTest` :77 판 목록 + `"32"`, 마지막 판 `"31"` → `"32"`(274·1316·1477·1588·1672·1727·1789·1824행), 권한 수 `"36"` → `"37"`(146·215·243·255·301·333·413행) + 새 시험 | 1 | V32 |
   | `admin/SystemApiTest` :61 + `"32"` | 1 | V32 |
   | `auth/MeTest` :157 `can` 키 + `"user.delete"`, :88·:91 `hasSize(36)` → `37`(Task 1 실행 중 찾음 — 주 세션 승인) | 1 | 새 권한 |
   | **`auth/ReauthTargetsTest` `TARGETS` + `"POST /api/admin/users/{id}/delete"`(주석 「3-J: 되돌릴 수 없는 사용자 삭제(스펙 PJ-2)」), `call()` 에 case `new Call("/api/admin/users/" + ids.user() + "/delete", "")`** | 1 | 새 관리자 POST 의 분류 강제. `ids()` 가 매번 새 사용자를 만들어(:548-549) 지워도 다른 키에 닿지 않는다 |
   | `OpenApiFileTest` :71 + `/api/admin/users/{id}/delete`(`…/deactivate` 와 `…/display-name` 사이) | 1 | 삭제 |
   | 〃 :71 + `/api/admin/dashboard`(`/api/admin/comments/{id}` 뒤)·`/api/me/withdraw`(`/api/me/password` 뒤) | 2 | 대시보드·탈퇴 |
   | `board/BoardReadMatrixTest` `PATHS`(:59-63) + `"GET /api/admin/dashboard"`, :1582 `containsExactly` + `"AdminController"`(차례 맞춰) | 2 | `@BoardScope` 처리기·`BoardAccess` 를 쓰는 클래스가 늘었다 |
   | `AdminLayout.test.tsx` :363 「/admin 은 경고 없이 빈 대시보드(M-4)」 — h2 없음 단언을 h2 「대시보드」와 빈 안내로 바꾼다(경고 없음 단언은 그대로) | 3 | index 라우트 |
   | `/admin` 을 그리는 다른 프런트 시험(AdminLayout.test.tsx :195·214·234·254·266·281행의 그리기, AdminGate.test.tsx :24) — 새 GET 으로 깨지면 그 mock 에 `/api/admin/dashboard` → `{"posts": []}` 한 줄을 더하는 것까지만 표 안이다 | 3 | index 라우트가 요청을 보낸다 |

   - **그대로여야 하는 것**: `UsersApiTest`·`UserStatusTest`·`LastAdminTest` 의 기존 시험(`DEACTIVATE` 를 옮겨도 글자가 같다), `PostsApiTest.작성_중_게시판이_지워지면_500_이_아니라_404`(:1417), `MeApiTest`(P-109 — 같은 버킷을 쓰지만 고치지 않는다), `useMe.test.tsx`(`useLogout` 이 `useForget` 을 부른다), `RolesApiTest` :650·:663(`Permission.values().length` 를 따른다).
   - **처리기를 열거하는 시험**(grep `RequestMappingHandlerMapping` — `GatingTest`·`ReservedSlugsTest`·`ReauthTargetsTest`·`BoardReadMatrixTest`): `GatingTest` 는 commerce 패키지만 보고, `ReservedSlugsTest` 는 첫 마디 `api` 만 본다 — 새 경로 셋으로 바뀌지 않는다. 나머지 둘은 위 표다.
2. **탈퇴의 「계정을 읽지 못함」·GONE**: 대조(③) 뒤 `LastAdmin` 안에서 계정이 없거나 0행이면 GONE → 401 이다. 쓰기 0행(그 사이 관리자가 비활성화)도 401 이다 — P-109 의 `signedOut` 과 같다.
3. **`password_hash = ''` 인 계정**(비밀번호를 정하지 않은 가입 계정)은 로그인할 수 없어 탈퇴 요청에 닿지 않는다. 대조 실패 422 로 떨어지는 것으로 충분하다(시험하지 않는다).
4. **탈퇴 기록의 주체**는 세션의 `actor` 다(이메일 스냅샷). 세션을 버린 뒤에 기록해도 `actor` 객체는 남아 있다.
5. **대시보드 「위젯이 없다」**는 최근 글 응답이 와서 `posts` 가 비었고 주문 위젯 조건(`can["order.view"] && orderView`)이 거짓일 때다. 최근 글 읽기가 실패하면 「최근 글을 불러오지 못했습니다」(임의값) 한 줄이고 빈 안내는 보이지 않는다.
6. **사업자 경고의 링크**는 `can["settings.update"]` 일 때 `/admin/settings`. 경고 글자는 SettingsPage.tsx:139 와 같은 식(`missingRequired`)이다 — 글자를 함수로 빼지 않는다(쓰는 곳이 둘이 되지만 한 줄이다).
7. **삭제 단추의 자기 계정**: 화면은 자기 id 를 모른다. 단추 조건은 `can?.["user.delete"] === true && me.user?.email !== u.email`(둘 다 저장된 글자)이다. 막는 것은 서버 403 이고, 그 문구는 기존 흐름대로 보인다.
8. **탈퇴 화면의 로그인 전**: `MePasswordPage` 와 같이 `/login?next=/me/delete` 로 보낸다.

## Review Focus

1. **주문이 있는 계정은 DB 가 막고, 막히면 아무것도 바뀌지 않는다 — 결제 실패·취소 주문도.** 시험: Task 1 `P3J_1_*`. 변이 V1.
2. **삭제와 그 기록은 한 트랜잭션이다.** 시험: Task 1 `P3J_2_작업_로그_기록이_실패하면_500_이고_users_행이_그대로`. 변이 V2.
3. **마지막 관리자는 삭제·탈퇴로 사라지지 않는다.** 시험: Task 1 `LastAdminTest.P3J_3_*` 둘, Task 2 `P3J_4_마지막_활성_관리자는_409_…`. 변이 V3·V7.
4. **탈퇴는 매번 비밀번호·재인증과 한 버킷이고, 비활성화와 토큰 회수만 한다.** 시험: Task 2 `P3J_4_*`. 변이 V5·V6·V8.
5. **대시보드 최근 글은 읽기 술어 그대로이고, 주문 위젯은 조건이 거짓이면 요청이 0건이다.** 시험: Task 2 `DashboardApiTest.P3J_5_*`·`BoardReadMatrixTest.대시보드_…`, Task 3 `P3J_6_*`. 변이 V9·VF2.
6. **작성의 23503 은 게시판 FK 만 404 다.** 시험: Task 1 `PostsApiTest.P3J_8_*`. 변이 V4.

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리** — `git status` 가 깨끗하고 브랜치가 `feat/phase3j-withdraw-dashboard` 다(이 계획 커밋 위).
- [ ] **Step 2: 번호·이름** — `ls src/back/src/main/resources/db/migration | sort -V | tail -1` 이 `V31__return_split.sql` 이다. `grep -n 'user.delete\|USER_DELETE' -r src/back/src/main` 이 비어 있다. `grep -c '"Dashboard"\|"DashboardPost"\|"WithdrawInput"' src/front/openapi.json` 이 0 이다.
- [ ] **Step 3: 묶음 기준값** — `cd src/front && nice -n 19 npm run build` 를 한 번 돌려 `index`·`AdminGate`·`storefront`·`shop`·`won`·`pay` kB 를 적어 둔다(Task 4 가 견준다).

---

## 백엔드(Task 1~2)

### Task 1: V32·`user.delete`·A-402 삭제·`DEACTIVATE` 이동·작성의 23503 (스펙 PJ-2·3·4·9, 5절 1~3, P3J-1·2·3·8·9, Review Focus 1·2·3·6)

**Files:**
- Create
  - `src/back/src/main/resources/db/migration/V32__user_delete.sql`
  - `src/back/src/test/java/dev/ondolithj/admin/UserDeleteApiTest.java`(셋업 `new AuthFixture().start(false)` — `UsersApiTest` 꼴)
- Modify
  - `auth/Permission.java`, `shared/OperationLog.java`, `admin/LastAdmin.java`(`DEACTIVATE`), `admin/UsersController.java`(`delete`, `LastAdmin.DEACTIVATE`), `board/PostsController.java`(`BOARD_FK`)
  - 시험: `MigrationTest`, `admin/SystemApiTest`, `auth/MeTest`, `auth/ReauthTargetsTest`, `OpenApiFileTest`, `admin/LastAdminTest`, `board/PostsApiTest`
  - `src/front/openapi.json`·`src/front/src/shared/api/schema.d.ts`(`npm run gen:api`)
  - 스펙 5절 1~3 결과 줄(「결과(3-J): 시험 이름」 한 줄씩 덧붙인다)

**Interfaces:**
- Consumes: `LastAdmin.run`(셋 인자), `OperationLog.recordInTx`, `RefundFixture.placed`(public static — `commerce.payment` 시험 패키지), `LastAdminTest.race`·`afterCheck`·`login`·`user`·`holders`, `ReauthApiTest.reauthRequired`
- Produces: `Permission.USER_DELETE`, `Action.USER_DELETE`, `LastAdmin.DEACTIVATE`, `UsersController.ORDERED`

- [ ] **Step 1: 실패하는 시험**
  - `MigrationTest.V32_user_delete_를_심고_어느_역할에도_주지_않는다` — 전체 마이그레이션 뒤 `permissions` 에 `user.delete` 한 행, `role_permissions` 에 그 키의 행 0. 해석 1 표의 `MigrationTest` 행.
  - `UserDeleteApiTest`
    - `P3J_1_payment_failed_주문이_있는_회원_삭제는_409_이고_사용자_주문_역할_장바구니_토큰_둘이_그대로` — 회원에게 역할·장바구니(줄 하나)·재설정 토큰·확인 토큰(SQL 행)과 `RefundFixture.placed(f, "payment_failed", member, …)` 한 건. 409 detail = `ORDERED`. 그 뒤 여섯 표의 그 회원 행 수와 `orders.user_id` 가 처음과 같다. 작업 로그 건수가 같다.
    - `P3J_1_cancelled_주문도_409`
    - `P3J_2_주문_없는_회원을_지우면_글_댓글은_작성자_NULL_로_남고_자식_행은_0_작업_로그는_actor_NULL_이메일_그대로` — 글·댓글·툼스톤 댓글(`deleted_at`)·`media`(uploader)·장바구니·토큰 둘·역할을 SQL 로, P-109 작업 로그는 그 회원 세션의 `POST /api/me/password` 로 만든다. 204 뒤 스펙 P3J-2 의 단언 전부, 공개 글 응답의 `author_name` 이 null, `user.delete` 행 한 줄(대상 = id, 요약 ''). 지우기 전에 로그인해 둔 그 회원의 세션으로 지운 뒤 `POST /api/me/display-name` 을 보내면 401 이다(P3J-4 와 같은 꼴).
    - `P3J_2_작업_로그_기록이_실패하면_500_이고_users_행이_그대로` — `operation_logs` 에 `BEFORE INSERT … WHEN (NEW.action = 'user.delete')` 로 RAISE 하는 트리거(VariantsApiTest.java:560-566 꼴, `finally` 에서 DROP). 500, `users` 행 1.
    - `P3J_3_권한_재인증_자기_계정_R6_없는_사용자_꼴_틀린_id` — `user.delete` 없는 운영자 403(기록 0), 창 닫힘 403 재인증(기록 0 — `ReauthApiTest.reauthRequired`), 자기 계정 403 `user.denied`·`user.delete self` 한 줄, `admin.access`·`user.delete` 를 준 시험 역할이 superuser 보유자를 지우면 403 `user.delete r6` 한 줄, 없는 UUID·`not-a-uuid` 404.
  - `LastAdminTest`
    - `deleting(TestHttp, UUID)` 도우미 — `deactivating`(:106) 꼴로 `/delete`.
    - `P3J_3_두_관리자가_서로를_동시에_지우면_하나만_204_다른_하나는_409` — :223 시험 꼴(두 `users` 행 `FOR UPDATE`). `codes` = [204, 409], `holders()` = 1. **기록은 단언하지 않는다**(스펙 6절 한계).
    - `P3J_3_요청자가_잠금을_기다리는_사이_보유자가_아니게_되면_대상이_마지막_보유자라_409_기록_한_줄` — 보유자 A·B. 시험 연결이 `SELECT id FROM roles WHERE is_superuser FOR UPDATE` 를 잡고 A 의 `deleting(B)` 를 보낸 뒤 대기를 보고, 같은 트랜잭션에서 `UPDATE users SET is_active = false WHERE id = A` → 커밋(`afterCheck`(:292) 와 같은 꼴 — 그 함수는 x 에게 admin 을 주므로 같은 몸의 새 도우미를 두거나, 커밋 전 문장을 인자로 받게 넓힌다. 넓히면 기존 호출 둘이 그대로 Green 이어야 한다). 409 `LastAdminTest.LAST_ADMIN`, B 행 그대로, `user.denied`·`user.delete last_admin`·주체 A 한 줄.
  - `PostsApiTest.P3J_8_작성_중_작성자_계정이_지워지면_404_가_아니라_500_이고_롤백` — :1415-1436 꼴 트리거 `BEFORE INSERT ON posts … WHEN (NEW.board_id = '<b>') … DELETE FROM users WHERE id = NEW.author_id`. 응답 500, 몸이 `noBoard(…)` 와 다르다, 작성자 `users` 행 1·게시판 1·글 0.
  - 해석 1 표의 Task 1 행 넷(`SystemApiTest`·`MeTest`·`ReauthTargetsTest`·`OpenApiFileTest`).
- [ ] **Step 2: Red 확인** — `-Dtest='UserDeleteApiTest,LastAdminTest,PostsApiTest,MigrationTest,SystemApiTest,MeTest,ReauthTargetsTest,OpenApiFileTest'`. 새 시험이 경로 없음(404)·키 없음·404 몸 같음으로 실패하는지 본다. `ReauthTargetsTest` 는 `call()` 의 `default` 가 아니라 「표의 키가 모두 있다」 단언(:625)에서 실패해야 한다(경로가 아직 없다).
- [ ] **Step 3: 구현** — 「3-J 에서 정한 것」 그대로. V32 와 `Permission.USER_DELETE` 는 같은 커밋이다(기동 점검). `@ApiResponse` 는 204·401·403·404·409·429(스펙 2절). `DEACTIVATE` 를 옮긴 뒤 `UsersController` 에 그 이름의 private 상수가 남지 않는다.
- [ ] **Step 4: Green** — Step 2 의 클래스에 `UsersApiTest,UserStatusTest,ResetPasswordApiTest` 를 더해 돌리고 `npm run gen:api`·`npm run typecheck`.
- [ ] **Step 5: 변이** — V1~V4(표). 하나씩 걸고 하나씩 원복한다.
- [ ] **Step 6: 스펙 5절 결과 줄** — 1 에 「결과(3-J): `UserDeleteApiTest.P3J_1_…` 가 API 로 고정」, 2 에 「결과(3-J): `P3J_2_주문_없는_회원을_…`」, 3 에 「결과(3-J): `PostsApiTest.P3J_8_…`(작성자 FK 500)·`작성_중_게시판이_지워지면_…`(게시판 FK 404)」.
- [ ] **Step 7: 커밋** — `탈퇴 1: V32 user.delete(부여 없음), A-402 사용자 삭제 — 주문 RESTRICT 는 DB 가 막아 409(결제 실패·취소 포함), 삭제와 기록은 한 트랜잭션, 마지막 관리자 잠금, 작성의 23503 은 게시판 FK 만 404`

### Task 2: P-110 탈퇴·대시보드 API·백엔드 전체 (스펙 PJ-1·4·5, P3J-4·5·6 API 몫·9, Review Focus 3·4·5)

**Files:**
- Create
  - `src/back/src/main/java/dev/ondolithj/account/WithdrawController.java`
  - `src/back/src/test/java/dev/ondolithj/account/WithdrawApiTest.java`(셋업 `MeApiTest` 꼴)
  - `src/back/src/test/java/dev/ondolithj/admin/DashboardApiTest.java`(셋업은 pg_stat_statements 를 올린다 — ProductsApiTest.java:117-123 꼴)
- Modify
  - `account/EmailVerification.java`(`revoke`), `admin/AdminController.java`(`dashboard`·타입 둘)
  - 시험: `board/BoardReadMatrixTest`, `OpenApiFileTest`
  - `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 1 의 `LastAdmin.DEACTIVATE`·`Permission`, `PasswordReset.revoke`, `ApiErrors.tooMany`, `BoardAccess.ACTOR`·`readable`·`postVisible`·`binds`, `Expect.publicPost`
- Produces: `WithdrawController`, `EmailVerification.revoke`, `AdminController.dashboard`

- [ ] **Step 1: 실패하는 시험**
  - `WithdrawApiTest`
    - `P3J_4_재인증_창이_열려_있어도_비밀번호를_받고_빈_값_1001자_틀린_값은_422` — `f.reauthAt(http, Instant.now())`(SettingsApiTest.java:366 꼴)로 창을 연 뒤에도 빈 본문 비밀번호는 422 `errors.password`. 세 경우 모두 `is_active` 참.
    - `P3J_4_재인증을_다섯_번_틀린_뒤_맞는_탈퇴는_429` — `POST /api/admin/reauth` 틀린 비밀번호 다섯 번(관리자 계정) → 맞는 P-110 429·`Retry-After`, 계정 그대로.
    - `P3J_4_성공하면_비활성_같은_쿠키와_다른_기기_401_토큰_둘_0행_로그인은_틀린_비밀번호와_같다_기록_한_줄` — 두 세션(두 로그인), 재설정·확인 토큰 행. 204 뒤 두 세션의 다음 `POST /api/me/display-name` 401, 토큰 0행, 로그인 응답 몸이 틀린 비밀번호의 몸과 같다, 작업 로그 `user.deactivate`·`withdraw`·주체 = 대상 한 줄.
    - `P3J_4_본문의_user_id_is_active_hard_delete_는_효과가_없다` — 다른 사람 id 를 실어도 그 사람은 활성, 본인만 비활성. `hard_delete: true` 여도 행이 남는다.
    - `P3J_4_마지막_활성_관리자는_409_그대로_기록_없음_보유자가_둘이면_하나는_탈퇴된다` — 관리자 하나만 활성일 때 409·활성·작업 로그 0. 관리자를 하나 더 만든 뒤 그 둘 중 하나의 탈퇴는 204(R6 없음).
    - `P3J_4_주문이_있는_회원의_탈퇴는_204_이고_주문_행이_그대로` — `placed(…, "paid", member, …)`. `orders` 행을 `row(o.*)::text` 로 전후 비교.
    - `P3J_4_A_402_활성화로_열면_다시_로그인되고_옛_세션은_살아나지_않는다`
    - `P3J_4_로그인_전은_401_CSRF_없으면_403`
  - `DashboardApiTest`
    - `P3J_5_일곱_글_가운데_최신_다섯이_created_at_id_내림차순_숨김_지움_남의_비밀_못_읽는_게시판은_빠진다` — 게시판 둘에 `created_at` 을 SQL 로 정한 글. **요청자는 시험 역할**이다(LastAdminTest.java:54-56 `probe_users` 꼴): `admin.access` 는 전역, `post.read` 는 읽을 게시판 **하나에만** `board_id` 로, `post.read_secret` 는 주지 않는다. 다른 게시판에는 프리셋도 부여도 두지 않는다. 편집자는 쓰지 않는다 — 시드가 `post.read`·`post.read_secret` 를 전역으로 준다(Expect.java:45-48). 비밀글의 작성자는 다른 회원이고, **그 비밀글의 `created_at` 을 가장 늦게** 둔다(V9 가 그 글을 첫 줄에 올리게). 작성자를 지운 글은 `author_name` null.
    - `P3J_5_질의는_글_게시판_수와_무관하게_하나` — 글 2개·30개 두 상태에서 `reads("%FROM posts p JOIN bd%")` 의 증가분이 둘 다 1(ProductsApiTest.java:191-200 `reads` 꼴).
    - `P3J_5_admin_access_없으면_403_익명_401`
    - `P3J_6_대시보드_API_소스에_orders_가_없다` — `Files.readString(Path.of("src/main/java/dev/ondolithj/admin/AdminController.java"))` 에 `orders` 0건(BoardReadMatrixTest.java:1576 의 소스 경로 꼴).
  - `BoardReadMatrixTest.대시보드_최근_글은_요청자_열_모두에서_판정_함수와_같고_보이지_않는_글은_응답_어디에도_없다` — 스펙 P3J-5 첫 단락. 기대 코드는 A307 시험(:1330-1337)과 같은 switch(N·I 401, M·W·O·S 403, 나머지 200). 200 이면 응답의 id 가운데 고정 글(`POSTS`)인 것은 모두 `Expect.publicPost(w, b, p)` 가 참이고, 거짓인 고정 글의 id·제목(`b + " " + p`)은 몸에 없다. `posts` 길이 ≤ 5. 「최신 다섯」은 여기서 단언하지 않는다(다른 시험이 글을 더한다 — `DashboardApiTest`).
  - 해석 1 표의 Task 2 행(`BoardReadMatrixTest`·`OpenApiFileTest`).
- [ ] **Step 2: Red 확인** — `-Dtest='WithdrawApiTest,DashboardApiTest,BoardReadMatrixTest,OpenApiFileTest'`. Task 1 시험은 건드리지 않는다.
- [ ] **Step 3: 구현** — 「처리기 차례」와 SQL 글자 그대로. `WithdrawController` 에 `@Transactional` 을 달지 않는다(기록은 커밋 뒤). `@ApiResponse` 는 스펙 2절 표(탈퇴 204·400·401·403·409·422·429, 대시보드 200·401·403·429). 클래스 주석에 「account → admin(`LastAdmin`) — 스펙 PJ-1 의 패키지 순환 설명」 한 줄.
- [ ] **Step 4: Green** — Step 2 의 클래스에 `MeApiTest,ReauthApiTest,EmailVerificationTest,SearchApiTest` 를 더해 돌리고 `npm run gen:api`·`npm run typecheck`.
- [ ] **Step 5: 변이** — V5~V9(표).
- [ ] **Step 6: 백엔드 전체 한 번** — `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test`.
  - 실패가 해석 1 표 밖이면 멈춰 보고한다.
  - 클래스·통과 수(surefire 보고서로 셈)를 Task 보고에 적는다.
- [ ] **Step 7: 커밋** — `탈퇴 2: P-110 탈퇴 — 매번 비밀번호·재인증과 한 버킷, 비활성화와 토큰 둘 회수만, 마지막 관리자 409, A-101 최근 글 API — 읽기 술어 그대로 다섯 줄·질의 하나`

---

## 프런트(Task 3)

### Task 3: 탈퇴 화면·삭제 단추·대시보드·캐시 정리 함수 (스펙 2절, PJ-6·7·8, P3J-6·7·10, Review Focus 5)

**Files:**
- Create
  - `src/front/src/features/auth/MeDeletePage.tsx`(+`.test.tsx`)
  - `src/front/src/features/admin/DashboardPage.tsx`(+`.test.tsx`)
  - `src/front/src/features/admin/shop/DashboardOrders.tsx`
- Modify
  - `src/front/src/features/auth/useMe.ts`(`useForget`) + `useMe.test.tsx`
  - `src/front/src/features/auth/MePage.tsx`(링크) + `MePage.test.tsx`
  - `src/front/src/app/App.tsx`(lazy `MeDeletePage`, 라우트 `/me/delete` — `/me/password` 꼴)
  - `src/front/src/features/admin/UserDetailPage.tsx`(`DeleteButton`) + `UserDetailPage.test.tsx`
  - `src/front/src/features/admin/AdminLayout.tsx`(index `element={<DashboardPage site={site} orders={<ShopScreen screen="dashboardOrders" />} />}`, 주석의 「빈 대시보드」 고침) + `AdminLayout.test.tsx`
  - `src/front/src/features/admin/shop/index.tsx`(`dashboardOrders`)
  - `src/front/src/features/admin/OplogPage.tsx`(`user.delete`) + `OplogPage.test.tsx`

**Interfaces:**
- Consumes: Task 1·2 의 `schema.d.ts`, `useSave`·`ConfirmButton`·`useSite`·`missingRequired`·`orderStatusLabel`·`won`
- Produces: 화면 셋

- [ ] **Step 1: 실패하는 시험**
  - `useMe.test`: `useForget_은_shop_쿼리를_지우고_요청을_보내지_않는다`(fetch 0건).
  - `MeDeletePage.test`
    - `P3J_10_체크_전에는_제출이_disabled_이고_요청_0`
    - `P3J_10_성공하면_shop_캐시가_지워지고_홈에서_탈퇴했습니다` — 본문 키는 `password` 하나. `client.getQueryData(["shop", "cart"])` 가 undefined(검토 I-3 — 단언 한 줄).
    - `P3J_10_주문_문장은_order_view_일_때만`
    - `P3J_10_409_422_429_문구`(422 는 칸 오류)
    - `P3J_10_로그인_전이면_login_next_me_delete`
  - `MePage.test`: `회원_탈퇴_링크가_비밀번호_변경_아래`
  - `UserDetailPage.test`: `P3J_10_삭제_단추는_user_delete_이고_자기_계정이_아닐_때만_409_문구_성공하면_목록에서_알림`
  - `DashboardPage.test`
    - `P3J_6_order_view_거짓이거나_order_view_권한이_없으면_주문_요청이_0건`(두 경우, `vi.mocked(fetch)` 의 URL 로 센다)
    - `P3J_6_권한과_order_view_면_다섯_줄_주문번호는_A_505_링크`(목록 mock 은 20행 중 7행)
    - `P3J_5_최근_글은_제목_링크_작성자_없으면_이름_없음`
    - `P3J_7_shop_에_빈_의무_칸이면_경고_cms_와_팩스_업무시간만_빈_것은_없음`
    - `P3J_10_위젯이_없으면_위_메뉴에서_안내`
  - `AdminLayout.test`: 해석 1 표의 Task 3 행.
  - `OplogPage.test`: `사용자_삭제_이름표`
- [ ] **Step 2: Red 확인** — `npx vitest run src/features/auth src/features/admin`.
- [ ] **Step 3: 구현**
  - 기존 꼴을 따른다: 탈퇴 폼은 `MePasswordPage.tsx`(h1 초점·`useSave`·두 번 눌러도 POST 하나), 삭제 단추는 `UserDetailPage.tsx:167-184` `StatusButton`(`ConfirmButton destructive`) + `noticePath`(UserNewPage.tsx:36), 주문 줄은 `shop/OrdersPage.tsx`(같은 GET·같은 쿼리 키 접두 `["admin", …]`).
  - `MeDeletePage`: 성공 `useSave({ success: "탈퇴했습니다", noticePath: () => "/", onSuccess: forget })`. 비밀번호 칸 `autoComplete="current-password"`.
  - `DashboardPage({ site, orders }: { site: AdminSite; orders: ReactElement })`: `useMe`·`useSite`(사업자 칸)·`["admin", "dashboard"]` 쿼리. 주문 위젯은 `can?.["order.view"] === true && site.orderView` 일 때만 `orders` 를 그린다. `site`·`orders` 는 `adminRoutes(site)` 가 넘긴다 — DashboardPage 가 AdminLayout 을 import 하면 모듈 순환이고, 판정(`adminSite`)과 lazy 경계(`ShopScreen`)를 두 벌 두지 않는다. 엘리먼트는 그려질 때만 chunk 를 받는다.
  - 모든 값은 글자로 그린다.
- [ ] **Step 4: Green** — `npx vitest run src/features/admin src/features/auth src/app` 와 `npm run typecheck`.
- [ ] **Step 5: 변이** — VF1~VF3(표).
- [ ] **Step 6: 커밋** — `탈퇴 3: 탈퇴 화면(체크·안내·로그아웃과 같은 캐시 정리), 사용자 삭제 단추, 대시보드 — 사업자 경고·최근 글·주문 위젯은 권한과 주문 보기일 때만 커머스 chunk 에서`

---

## 마감(Task 4)

### Task 4: 빌드 예산·프런트·셸 전체·문서 (스펙 5절 4~6, 6절)

**Files:**
- Modify
  - `docs/decisions.md`(새 절 「Phase 3-J 구현 결과 (날짜)」 — 「Phase 3-I 구현 결과」 절 뒤, 파일 끝)
  - `docs/appendix-b.md`(P-110 :21, A-101 :77, A-402 :101 행)
  - 이 계획의 스펙(5절 결과 줄 4·5·6), 개요 `2026-12-10-phase3-commerce-overview.md` 3-J 절 결과 줄

**Interfaces:**
- Consumes: 모든 Task

- [ ] **Step 1: 빌드 예산** — `cd src/front && nice -n 19 npm run build`, 「larger than 500 kB」 0줄. 「시작 전」 Step 3 값과 견준다.
  - 예산(추정): `AdminGate` +1.5 kB(대시보드·삭제 단추·이름표), `shop` +1 kB(주문 위젯), 새 `MeDeletePage` chunk, `index` +0.2 kB(라우트·링크·`useForget`). `storefront`·`pay`·`won` 은 0 이다.
  - `storefront`·`pay` 가 늘거나 `AdminGate` 가 `won`·`orderStatus` 를 끌어오면(스펙 5절 5) 멈추고 주 세션에 보고한다.
  - `shop`·`AdminGate`·`index` 가 넘으면 멈추지 않는다. 결정 문서 「사용자 확인 항목」에 적는다.
- [ ] **Step 2: 프런트·셸 전체** — 셸 `for t in tests/*.test.sh; do bash "$t" || exit 1; done`, 프런트 `cd src/front && nice -n 19 npm test && npm run typecheck`. 백엔드는 Task 2 의 결과를 쓰고 다시 돌리지 않는다.
- [ ] **Step 3: 대시보드 질의 계획**(스펙 5절 4) — 이 계획은 글이 많은 상태를 만들지 않는다. 스펙 5절 4 에 「결과(3-J): 미실행 — 큰 데이터의 계획·시간은 재지 않았다. 질의가 하나인 것은 `DashboardApiTest.P3J_5_질의는_…` 가 고정」을 단다.
- [ ] **Step 4: 문서**
  - 결정 문서 절에는 둘만 적는다.
    - **사용자 확인 항목**
      - 스펙 6절 전부: RJ-1(가)·RJ-3(가)로 만들었다는 것과 BQ1 이 역할 Ruling 이라는 것, RJ-2·4~8, 한계 다섯.
      - 화면 글자(고정 문구 표의 임의값), 이 계획의 해석 2~8.
      - 패키지 순환(account ↔ admin — 스펙 PJ-1).
      - 예산을 넘은 묶음, 구현 중 멈춰 보고한 판단.
    - **미실행**
      - E2E — 새 시험을 더하지 않았다. 기존 E2E(관리자 첫 화면이 바뀐다)는 로컬에서 돌리지 않았고 PR CI 에서 확인한다(push 는 사용자 승인 뒤).
      - Task 4 의 백엔드 전체 시험 — Task 2 에서 한 번 돌렸고 그 뒤 백엔드 변경이 없다.
      - 대시보드 질의의 큰 데이터 계획·시간(Step 3).
      - 메모리 측정 — Phase 3 끝(이 단계 뒤)에 한 번.
  - 부록 B 세 행, 스펙 5절 결과 줄(4·5·6), 개요 3-J 절 결과 줄.
- [ ] **Step 5: 커밋** — `탈퇴 4: 3-J 구현 결과(사용자 확인 항목·미실행), 부록 B P-110·A-101·A-402, 결과 줄`

---

## 변이 번호 표

| # | Task | 변이 | Red 시험 |
|---|---|---|---|
| V1 | 1 | `ORDERS_FK` 글자를 `orders_user_fkey_x` 로 | `P3J_1_payment_failed_주문이_있는_회원_삭제는_409_…`(500) |
| V2 | 1 | `recordInTx` 를 람다에서 빼 DONE 뒤 `record` 로 | `P3J_2_작업_로그_기록이_실패하면_500_이고_users_행이_그대로`(204·행 없음) |
| V3 | 1 | 삭제를 `lastAdmin.run` 없이 `jdbc` 로 바로 | `LastAdminTest.P3J_3_요청자가_잠금을_기다리는_사이_…`(204) |
| V4 | 1 | `PostsController` 의 `BOARD_FK` 비교를 뺌(옛 조건) | `PostsApiTest.P3J_8_작성_중_작성자_계정이_지워지면_…`(404) |
| V5 | 2 | 탈퇴 ③ 대조를 뺌 | `P3J_4_재인증_창이_열려_있어도_…_틀린_값은_422` |
| V6 | 2 | 버킷 키를 `"withdraw:" + id` 로 | `P3J_4_재인증을_다섯_번_틀린_뒤_맞는_탈퇴는_429` |
| V7 | 2 | 탈퇴 쓰기를 `lastAdmin.run` 없이 `jdbc` 로 바로 | `P3J_4_마지막_활성_관리자는_409_…` |
| V8 | 2 | `verification.revoke` 를 뺌 | `P3J_4_성공하면_…_토큰_둘_0행_…` |
| V9 | 2 | 대시보드 SQL 의 `postVisible("p")` 를 `p.status = 'published'` 로 | `DashboardApiTest.P3J_5_일곱_글_가운데_…`(가장 늦은 남의 비밀글이 첫 줄). 행렬 시험은 공유 고정 데이터 위의 `LIMIT 5` 라 그 글이 다섯 줄 안에 든다는 보장이 없어 Red 시험으로 쓰지 않는다 — 상태 코드와 누설 경비로 둔다 |
| VF1 | 3 | 탈퇴 성공 뒤 `forget` 대신 `navigate("/")` 만 | `P3J_10_성공하면_shop_캐시가_지워지고_…` |
| VF2 | 3 | 주문 위젯 조건에서 `orderView` 를 뺌 | `P3J_6_order_view_거짓이거나_…_요청이_0건` |
| VF3 | 3 | 체크 전 `disabled` 를 뺌 | `P3J_10_체크_전에는_제출이_disabled_이고_요청_0` |

- V3·V7 은 같은 잠금의 다른 처리기다. 하나씩 걸고 하나씩 원복한다.

## 완료 기준 대조표 (스펙 4절)

| P3J | Task | P3J | Task |
|---|---|---|---|
| 1 | 1(삭제)·2(탈퇴 몫) | 6 | 2(소스)·3(화면) |
| 2 | 1 | 7 | 3 |
| 3 | 1 | 8 | 1 |
| 4 | 2 | 9 | 1(권한·재인증 표·삭제 경로)·2(OpenAPI 둘) |
| 5 | 2 | 10 | 3 |

## 묶음 경계와 PR 경계

- PR 은 하나다(3-J). **3-I PR 이 먼저 합쳐진 뒤에 올린다** — 이 브랜치는 3-I 위에 쌓였고 rebase 하지 않는다. 커밋은 이 계획 + 넷 + 보정이다.
- 백엔드 Task 1·2 는 차례가 있다. 2 는 1 의 `LastAdmin.DEACTIVATE`·V32 를 쓴다.
- 프런트 Task 3 은 Task 2 의 `schema.d.ts` 위에서 한다.
- 탈퇴·삭제와 대시보드는 서로 닿지 않는다(스펙 0절). PR 을 둘로 나눠야 하면 Task 2 의 대시보드 몫·Task 3 의 `DashboardPage`·`DashboardOrders` 를 떼어 뒤 PR 로 보낸다.
- Task 2 가 크면(시험 열넷 안팎) 대시보드 몫(`DashboardApiTest`·`BoardReadMatrixTest`·V9)을 Task 3 앞의 새 Task 로 뗀다(커밋 메시지 `탈퇴 2b: …`). 백엔드 전체 시험은 그 새 Task 끝으로 옮긴다.

## 자체 검토

1. **스펙 덮기**
   - PJ-1 → Task 2(+ Task 1 의 `DEACTIVATE` 이동). PJ-2·3·4·9 → Task 1(PJ-4 의 이름표는 Task 3). PJ-5 → Task 2. PJ-6·7·8 → Task 3.
   - 2절 화면 → Task 3. 3절 표 → Task 1 `P3J_2_*`(삭제)·Task 2 `P3J_4_*`(탈퇴). 5절 1~3 → Task 1, 4~6 → Task 4. 6절 → Task 4 문서.
2. **이름 대조** — 아래 이름이 Task 사이에 같은 글자다.
   - `LastAdmin.DEACTIVATE`, `UsersController.ORDERED`·`ORDERS_FK`, `PostsController.BOARD_FK`, `Permission.USER_DELETE`·`Action.USER_DELETE`(`user.delete`)
   - `WithdrawController`·`WithdrawInput`, `EmailVerification.revoke`, `AdminController.dashboard`·`Dashboard`·`DashboardPost`
   - `useForget`, `MeDeletePage`, `DashboardPage`, `DashboardOrders`(`dashboardOrders`)
3. **바뀌는 기존 시험**: 해석 1 표뿐이다(grep `getLast()).isEqualTo("31")`·`FROM permissions")).containsExactly("36")`·`"29", "30", "31")`·`"user.reset_password", "board.view"`·`static final Set<String> TARGETS`·`containsExactly("AttachmentsController"`·`빈 대시보드`). 표 밖이 깨지면 멈춘다. **`ReauthTargetsTest` 는 Task 1 의 `-Dtest` 에 있다.**
4. **Review Focus**: 여섯 모두 소유 Task 에 시험 이름과 변이가 있다.
5. **스펙과 달라진 곳**: 없다(이 계획은 스펙 확정본과 같은 커밋에서 썼다). 스펙이 침묵한 곳은 해석 2~8 이다.
