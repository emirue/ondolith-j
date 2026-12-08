# Phase 2-A1 범위 권한 기반 — V13·범위 부여 SQL 넷·읽기 술어·게시판 정의 API·A-403/A-404 범위 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 게시판 표와 게시판 범위 부여(`role_permissions.board_id`)를 들인다. 범위 부여가 전역 권한으로 새지 않도록, 권한을 읽고 쓰는 SQL 넷을 같은 PR 에서 고친다. 공개 `GET /api/boards/{slug}` 는 읽을 수 있는 요청자에게만 200 이고, 그 밖은 없는 게시판과 같은 404 다. 관리자는 A-403 에서 범위 부여를 보고, A-404 에서 게시판을 골라 주고 뺀다.

**Architecture:**
- DB: `V13__boards.sql` 하나 — `boards`, `role_permissions.board_id`(FK CASCADE)·유일성 교체·부분 인덱스, 권한 여덟 + editor·operator 전역 시드. 기존 부여 행은 `board_id` NULL(전역)로 남는다. 권한 20 → 28.
- `auth`
  - `Permission` 에 `scoped` 칸, 키 여덟(그중 방문자 셋).
  - `BoardAccess`: 머리 CTE + `canOn` 조각 — 판정은 SQL 술어 하나(BQ11). `BoardScope`: 표시만. `GuardCheck` 가 값을 검사하고 센다.
  - `Actor` 에 `anyBoard`·`covers`. `ActorQuery` 한 질의가 집계 셋(전역 `perms`·`any_board`·`held`)을 COALESCE 로 낸다. authority 는 전역만, `/api/me` 는 `anyBoard`, 활성화 R2 의 대상은 `held`.
- `board/BoardController`: 공개 정의 API 하나. 술어로 질의 하나, 익명은 `ActorQuery` 를 부르지 않는다.
- `admin/RolesController`: ROLES·부여·빼기가 `board_id` 를 안다. A-403 에 `board_id`·`board_name`·`boards`·`scoped`, A-404 본문은 `{permission, board_id}`.
- 프런트: `RolesPage.tsx` 에 범위 표시·게시판 고르기·빼기의 `board_id`.
- **새 의존성이 없다**(서버·프런트·시험).

**Tech Stack:** Spring Boot 4.1.2, Java 25, Spring Security 7.1.2, Spring Session JDBC, PostgreSQL 18(`UNIQUE NULLS NOT DISTINCT` 는 15 이상), React 19.3.1, React Router 8.5.1, TanStack Query 5.107.1, Vitest 5.1.0, Playwright 1.65.0. 판은 1-E3 계획과 같다(이 계획은 판을 바꾸지 않는다).

**Spec:** `docs/superpowers/specs/2026-12-07-phase2-boards-design.md`
- 범위: **2절 중 2-A1 몫** — 2.1 첫 항목, 2.2, 2.3 의 2-A1 행, 2.4 A-403·A-404, 2.5 P2A-1~11.
- 함께 보는 절
  - 0.2 의 2-A1 행(`Actor`·`/api/me`·활성화 R2·로그인 요청자의 공개 API·유일성·`covers`), 0.3 의 2-A1 행
  - 1.1~1.5 전부, 1.6(정의 API 열·판정 함수·손으로 쓴 표 셋·대조), 1.7 의 404·관례, 1.9(2-A1 은 새 POST 없음)
  - 9절 S-1·S-4~S-7·S-24, 10절 R2-1~R2-5·R2-17·R2-18, 12절 1~4·8, 13절, 15절 2·4
- 결정 문서 `docs/decisions.md`
  - 「Phase 2 결정」 BQ11~BQ17·4.3-1
  - 「Phase 2 스펙 해석(S-1~S-28)과 검토 반영」 Ruling 3·6·7·8·11·12
- 시험 글자의 출처: 원문 `ondolith/docs/15-access-control.md` 2.4 「프리셋의 정확한 구성」 표와 2.5 시드 표. 읽기만 한다.
- Task 에이전트는 ledger 에 dev-rules.md 가 있으면 먼저 읽는다.

**메모리 측정은 2-G 뒤 Phase 2 끝에 한 번 한다**(스펙 머리말, BQ10). 이 계획에 측정 Task 는 없다.

## Global Constraints

이어받는 것(1-E3 계획 Global Constraints — 여기에는 줄이기만 했다)
- 저장소는 PUBLIC 이다.
  - 시험 주소는 소문자 `*@ondolith.test`, 비밀번호는 `AuthFixture.PASSWORD` 다.
  - 게시판 슬러그·이름·역할 키는 누가 봐도 시험 값이다(`mx-public`·「시험 공개」·`mx_o`).
- TDD 로 한다. Red 를 눈으로 본 뒤 구현한다. 단언 완화·skip 은 금지다.
  - 바뀌는 기존 시험은 해석 2 의 표에 있는 것뿐이다. 새 정확한 값으로 고친다.
- **시험 범위(사용자 지시)**
  - Task 는 자기 Step 이 적은 클래스·파일만 돌린다. 백엔드 전체·프런트 전체·E2E 는 Task 8 에서만 돈다.
  - 변이는 각 Task 의 「변이」 줄에만 건다. 대상은 보안 논리다: 범위 부여 SQL 넷이 `board_id` 를 아는지, 읽기 술어, 익명 요청의 `anonymous` 부여 읽기, 허용 방향, 존재 비누설 404. 문구·UI 에는 걸지 않는다.
  - 처음부터 Green 인 보안 시험은 그 변이로 Red 를 한 번 본다.
- 무거운 작업(빌드·Testcontainers·브라우저)은 한 번에 하나만, `nice -n 19` 로 돌린다. Java 명령은 `mise x --` 를 붙인다.
- 시험 명령
  - 백엔드: `cd src/back && nice -n 19 mise x -- ./mvnw -q -B test -Dtest='<클래스,…>'`
  - 프런트: `cd src/front && nice -n 19 npx vitest run <경로…>`, 그다음 `npm run typecheck`
  - E2E: `cd src/back && nice -n 19 mise x -- ./mvnw -q -B -DskipTests package` 를 먼저 한 뒤 `cd src/front && nice -n 19 npx playwright test <파일…>`
- 시험 postgres 는 `TestPostgres`(127.0.0.1 게시)다. 새 시험도 `AuthFixture` 를 쓰고 컨테이너를 직접 만들지 않는다. 시험 HTTP 는 `127.0.0.1` 이다.
- 불안정 시험 `MediaApiTest`·`InstallApiTest` 는 고치지 않는다. 실패하면 그 클래스만 한 번 다시 돌리고 결과를 적는다.
- 오류는 Problem Details, 422 는 `errors{칸: 문구}`, `detail` 은 코드 상수다.
  - JSON 은 snake_case 다(`spring.jackson.property-naming-strategy=SNAKE_CASE`). Java record 칸 `boardId` 가 선 위에서는 `board_id` 다.
- `operation_logs` 는 지울 수 없다. 행 단언은 새 계정으로, 증분으로 한다.
  - 기록기를 부르는 처리기에는 `@Transactional` 을 달지 않는다.
- **시험이 SQL 로 넣은 게시판·역할 부여·`anonymous`·`member` 행은 그 시험의 `finally` 에서 지운다.**
  - 게시판을 지우면 범위 행은 CASCADE 로 간다.
  - 까닭: 같은 클래스의 다른 시험이 `member`·`anonymous` 의 부여 목록과 `can` 을 정확히 본다(`RolesApiTest:419`, `MeTest`).
  - 예외: `BoardReadMatrixTest` 의 `@BeforeAll` 고정 데이터.
- **API 모양을 바꾸는 커밋은 그 커밋 안에서 맞춘다.** `OpenApiFileTest` 의 목록을 고치고 실행한 뒤 `cd src/front && npm run gen:api` 로 `openapi.json`·`schema.d.ts` 를 다시 만든다.
- 작업 파일(빌드 출력·grep 결과)은 저장소 밖 스크래치에 두고, 끝나면 지운다.
- 커밋
  - 메시지는 `범위 권한 N: …`(한국어)다. 커밋 전에 `bash scripts/check-public.sh <바뀐 파일>` 이 exit 0 이어야 한다. push 하지 않는다.
  - 트레일러는 실행 세션 지시가 이 계획보다 우선한다. 지시가 없으면 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>` 를 단다.

2-A1 에서 정한 것(스펙 그대로)
- 마이그레이션 `V13__boards.sql`
  - 스펙 2.2 의 SQL 그대로다.
  - 권한 여덟을 심는다. 설명은 한국어 한 줄이다.
  - 전역 시드는 원문 2.5 의 ● 칸이다: editor 에 `board.manage` 를 뺀 일곱, operator 에 여덟.
  - 첫 줄은 `-- Phase 2-A1: …` 주석이다.
- `Permission` 새 키 여덟(칸 순서 `key, visitor, scoped`). 기존 스무 키는 두 칸 모두 거짓이다.

  | 상수 | 키 | 방문자 | 범위 가능 |
  |---|---|---|---|
  | `BOARD_VIEW` | `board.view` | | |
  | `BOARD_MANAGE` | `board.manage` | | |
  | `POST_READ` | `post.read` | ✓ | ✓ |
  | `POST_WRITE` | `post.write` | ✓ | ✓ |
  | `POST_MODERATE` | `post.moderate` | | ✓ |
  | `POST_READ_SECRET` | `post.read_secret` | | ✓ |
  | `COMMENT_WRITE` | `comment.write` | ✓ | ✓ |
  | `COMMENT_MODERATE` | `comment.moderate` | | ✓ |

- 공개 경로: `GET /api/boards/{slug}` — `@PublicApi @BoardScope(POST_READ)`.
  - 200 `{slug, name, skin, per_page}`. `skin` 은 `PageTemplates.orDefault` 로 내보낸다.
  - 404 는 해석 7.
- 고정 문구
  - 스펙: 422 `errors.board_id` 「없는 게시판입니다」·「게시판 범위로 줄 수 없는 권한입니다」. 화면: 부여 줄 「(게시판: 이름)」, 게시판 고르기 기본값 「모든 게시판」.
  - 이 계획이 정한 것: 정의 API 404 detail 「게시판을 찾을 수 없습니다」, 게시판 고르기 라벨 「게시판」. 나머지는 기존 상수를 쓴다.
- 작업 로그
  - 부여·빼기 summary: `<key>` 또는 `<key> board=<DB 에서 읽은 uuid>`.
  - 범위 검사 거절의 summary: 해석 5.
- 2-A1 뒤 **미사용 WARN 집합**(정확히): `board.view`, `board.manage`, `post.write`, `post.read_secret`, `comment.write`, `post.moderate`, `comment.moderate`.
- 2-A1 이 **하지 않는 것**: A-304·A-305(게시판 생성·수정·삭제 API), `board/Preset.java`, 공개 메뉴 숨김, `ADMIN_SCREENS`, 글·댓글, 재인증 분류 변경, 측정.

## 스펙 해석(스펙이 침묵하거나 코드와 갈리는 곳 — 「Ruling 후보」는 사용자 확인 전)

1. **P2A-1 「첫 시험」의 자리는 Task 2 Step 1 이다.**
   - V13 과 `Permission` 여덟은 한 커밋이어야 한다. `GuardCheck.checkDb` 는 DB 키와 코드 키가 같기를 요구하므로, 나누면 모든 `AuthFixture` 기동이 멈춘다. 그래서 Task 1 은 스키마·시드뿐이고 행동 시험이 없다.
   - `canOn` 은 uid·superuser 만 바인드하고 `ActorQuery` 집계에 기대지 않는다. 그래서 정의 API 를 집계(Task 3)보다 앞에 둘 수 있다.
   - Task 1~3 사이에는 범위 행을 넣는 API 가 없다(A-404 는 Task 4). 중간 커밋이 새지 않는다.
2. **바뀌는 기존 시험 — 스펙 P2A-4·12절 8항의 정정.**
   - 「`RolesApiTest` 는 그대로(`Permission.values().length`)」는 사실과 다르다. 그 클래스의 여섯 곳이 V13 시드·방문자 셋·A-403 응답 칸에 묶여 있다.
   - 스펙의 단언 의도(전역 부여의 동작)는 바뀌지 않는다. 새 정확한 값으로 고치고 결정 문서 「바뀐 기존 시험」에 적는다.

   | 시험 | 줄 | 바꿈 | Task |
   |---|---|---|---|
   | `MigrationTest` | :75·:272 | 판 목록·마지막 판 `"13"` | 1 |
   | `MigrationTest` | :143 주석·:144·:213·:241·:253·:299·:331 | 권한 수 `"28"` | 1 |
   | `MigrationTest` | :148 | editor `hasSize(13)` | 1 |
   | `SystemApiTest` | :61 | 판 목록 `"13"` — 스펙 목록에 없다 | 1 |
   | `LauncherTest` | :53-60 「어느_API_도_쓰지_않는_권한_WARN_이_없다」(E2-12) | 이름을 「미사용_권한_WARN_은_정해진_집합이다」로 바꾸고, 로그의 WARN 줄에서 뽑은 키 집합을 정확히 단언한다. Task 1 뒤 여덟, Task 2 뒤 일곱(해석 14) — 스펙 목록에 없다 | 1·2 |
   | `MeTest` | :84 | `can` 키 28 | 1 |
   | `MeTest` | :91 | 편집자 시험 — 해석 17 | 1 |
   | `RolesApiTest` | :193 R2 시험 | 시험 역할에 게시판 키 일곱을 더한다. 의도(「editor 는 덮고 operator 는 못 덮는다」)와 단언은 그대로 | 1 |
   | `RolesApiTest` | :404·:406 | editor `permKeys` 에 게시판 일곱 | 1 |
   | `RolesApiTest` | :450-452 | operator 목록에 게시판 여덟 | 1 |
   | `RolesApiTest` | :477-481 | `visitor` 는 정확히 방문자 셋만 참(주석 「1-C1 에는 방문자 권한이 없다」도 고친다) | 1 |
   | `RolesApiTest` | :427-430 | JSON 전체 문자열에 `board_id`·`board_name`(null). 실제 직렬화를 Red 에서 보고 정확한 문자열로 적는다 | 5 |
   | `RolesApiTest` | :496-497 | 질의 수 3 → 4 — 해석 9 | 5 |
   | `CoversTest` | :20·호출 넷 | `Actor` 7인자, `a.covers(…)`. 단언 그대로 | 3 |
   | `OperationLogTest` | :100·:111 | `Actor` 7인자 | 3 |
   | `ReauthTargetsTest` | :179 | 스펙 1.4 대로 해시에 `board_id`, `boards` 해시 한 줄 | 4 |
   | `OpenApiFileTest` | :69·:190·:194·:196·:198 | 경로·칸 목록 | 2·4·5 |

3. **A-403 의 `PermissionView` 에 `scoped` 칸을 더한다.** 프런트가 어떤 권한이 범위 가능인지 알 길이 없다. `visitor` 칸과 같은 꼴로 서버가 알려 준다. 되돌리는 비용: 칸 하나와 프런트 상수 하나.
4. **A-403 부여 모음의 순서와 모양**
   - 순서: 키 → 전역(게시판 NULL) 먼저 → 게시판 이름 → 게시판 id.
   - `boards` 는 이름·id 순이고, 칸은 `{id, name}`(record `BoardRef`)이다.
   - `Grant.boardId`·`boardName` 은 `@Schema(nullable = true)` 다(`MenuNode.url` 꼴).
5. **범위 검사 거절의 summary**
   - `<동작> <키> board_missing`(없는 게시판), `<동작> <키> not_scoped`.
   - 요청의 UUID 는 남기지 않는다. `RolesController` 머리 주석의 규칙(summary 는 enum·DB 값만)이다.
   - 검사 자리는 스펙 1.4 대로 R4 뒤, ① 없는 게시판 → ② 범위 불가 키 차례다. 빼기에도 같고, R9 는 기존대로 부여에만 건다.
6. **`board_id` 가 null 이거나 없으면 전역이다**(기존 요청 본문이 그대로 지난다). UUID 꼴이 아니면 Jackson 400 이다(기존 `RoleRequest.role_id` 와 같다).
7. **정의 API 의 404**
   - 슬러그가 `length ≤ 64 ∧ Slug.FORMAT` 이 아니면 DB 에 가지 않고 404 다(`PageController` 꼴). `Slug.valid` 는 100자 상한이라 쓰지 않는다.
   - 없음·못 읽음·형식 틀림이 모두 같은 몸이다. detail 은 「게시판을 찾을 수 없습니다」 하나다.
8. **`ActorQuery.permissions(UUID)` 는 이름을 두고 `held` 를 돌려준다.** Javadoc 만 고친다. 부르는 곳은 `UsersController.activate` 하나다.
9. **A-403 의 질의 수가 3 에서 4 로 는다.**
   - `boards` 목록은 따로 한 질의다. 역할 집계에 접으면 역할 행마다 같은 목록이 붙는다.
   - 「행 수와 무관하다」는 불변식은 그대로다. 「많을 때」 쪽에 게시판과 범위 부여를 더해 강하게 한다.
   - 되돌리는 비용: 스칼라 부분 질의로 접기.
10. **시험 표(1.6)의 2-A1 몫**
    - 2-A1 에는 글이 없다. 그래서 W 는 M 과 같은 결과이고, HTTP 는 정의 API 열만 돈다.
    - 판정 함수 `Expect` 는 세 모드(게시판 읽기·공개 모드 글·조정 모드 글)를 모두 갖는다. 스펙 1.6 의 손으로 쓴 표 셋과 대조한다(P2A-10 문언).
    - `Expect` 는 자기 파일 `board/Expect.java` 에 둔다. 소스 검사가 그 파일 하나만 보게 하려는 것이다. 매트릭스 클래스는 고정 데이터 SQL 때문에 `role_permissions` 를 쓴다.
11. **비활성 계정 I 는 요청마다 세션을 새로 연다**: SQL 활성 → `f.loginAs` → SQL 비활성 → 요청. `AuthFixture.start` 가 로그인 한도를 100000 으로 올려 둔다. 이것이 스펙 13절 「로그인 한도에 걸리지 않는지」의 답이다.
12. **2-A1 의 HTTP 열로는 Red 가 나지 않는 술어 줄이 있다.**
    - 정의 API 는 방문자 키 `post.read` 만 묻는다. 그래서 `canOn` 의 R9 줄과 `a.uid IS NOT NULL` 갈래 일부는 HTTP 표로 Red 가 나지 않는다.
    - 조각을 JdbcClient 로 직접 돌리는 시험을 둔다(Task 2 「canOn_조각을…」).
13. **COALESCE 변이의 사실**
    - `perms`·`held` 는 `anonymous`·`member` **둘 다** 범위 행만 가질 때만 NULL 이 된다. 행 없는 역할은 LEFT JOIN 의 NULL 행이 `rp.board_id IS NULL` FILTER 를 지나 빈 배열을 만든다. 그래서 P2A-9 고정 데이터는 공개 프리셋 행(둘 다에 있다)이다.
    - `any_board` 는 FILTER 가 없어 NULL 이 될 길이 없다. 스펙대로 COALESCE 를 두되, 변이 목록에서 빼고 사실로 적는다.
    - A-403 의 `grants` 는 부여 없는 역할에서 NULL 이 된다 — 변이 Red 가 난다.
14. **기동 점검**
    - `@BoardScope` 값 검사는 `check()`(처리기 고리, DataSource 와 무관)에 둔다. 단위 시험이 그 문제를 본다. 「문제가 있으면 기동이 멈춘다」는 기존 시험이 이미 보므로 새 `fixture.guard` 설정을 만들지 않는다.
    - WARN 집합의 단언은 기존 `LauncherTest:53-60`(E2-12) 한 곳에 둔다. 그 시험은 이미 `AuthFixture` 를 띄우고 실제 기동 로그를 캡처해 「WARN 이 없다」를 본다. V13 뒤 반드시 깨지므로, 로그의 「어느 API 도 쓰지 않는 권한: <key>」 줄에서 뽑은 키 집합을 정확히 단언하도록 바꾼다(스펙 0.2 「PR 마다 시험」).
    - 스펙 12절 4의 「`GuardCheckTest` 가 단언한다」는 자리만 다르다. `GuardCheckTest` 에는 단위 시험(값 검사·셈)만 두고, 같은 일을 하는 통합 시험을 하나 더 만들지 않는다. 되돌리는 비용: 시험 하나 옮기기.
15. **시험의 집**
    - P2A-2 와 P2A-9 의 로그인·`/api/me`·authority 는 `MeTest` 에 둔다. `auth` 패키지라 `SessionContextRepository.token` 을 부를 수 있다.
    - P2A-3·6·7·8 과 P2A-9 의 A-403·활성화는 `RolesApiTest` 에 둔다. `testRole`·`strings`·`active` 도우미가 있고, 역할 목록을 `contains` 로만 본다.
    - `UserStatusTest` 에는 두지 않는다. `:195` 가 역할 목록을 정확히 보고, `user_roles.role_id` 가 RESTRICT 라 시험 역할을 치우기 어렵다.
16. **A-404 화면**
    - 고르기에서 빠지는 것은 **전역으로** 가진 키뿐이다. 범위로만 가진 키는 다른 게시판이나 전역으로 다시 줄 수 있다. 기존 「가지지 않은 권한만」 시험은 고정 데이터가 전역이라 그대로 지난다.
    - 게시판 고르기는 고른 키가 `scoped` 일 때만 보인다. 기본은 「모든 게시판」이고(값 없음), 그때는 `board_id` 를 보내지 않는다.
    - 부여 줄의 React key 는 `키|board_id` 다. 「(게시판: 이름)」은 키와 다른 요소의 글자라, 기존 시험 도우미 `getByText(key)` 가 그대로 맞는다.
    - 빼기는 그 줄의 `board_id` 를 보낸다. `errors.board_id` 는 게시판 고르기 옆 칸 오류이고, 초점도 게시판 고르기로 간다.
17. **`MeTest` 편집자 시험**
    - 이름을 「편집자는_admin_access_와_페이지_다섯과_게시판_일곱이_true_이다」로 바꾼다.
    - true 목록에 게시판 일곱을, false 목록에 `board.manage` 를 더한다. 단언이 강해질 뿐이다(스펙 12절 8항 「이름도 고친다」).
18. **Ruling 후보(사용자 확인 전) R1 — 로그인 요청자의 공개 정의 API 가 세션과 `ActorQuery` 를 읽는다**(스펙 15절 4항, 검토 반영 11).
    - `@AuthenticationPrincipal` 지연 로드로 요청당 한 번이다.
    - 1-A 스펙(사용자 승인) 3.4 의 「공개 API 는 읽지 않는다」를 좁히는 첫 PR 이 2-A1 이다. 익명·`/api/health`·다른 공개 API 는 그대로다(Review Focus 1).
    - 사용자에게 알릴지는 주 세션이 고른다. PR 메모에 올린다.
19. **`BoardAccess` 에 바인드 도우미(`params(Actor)`)를 두지 않는다.** 2-A1 에서 부르는 곳이 하나다(CLAUDE.md 「쓰는 곳이 하나면 빼지 않는다」). 2-A2 에서 둘째가 생기면 그때 만든다.

## 스펙·지시문의 자리 가정 정정(코드에서 확인)

| 가정 | 실제 | 이 계획 |
|---|---|---|
| P2A-4·12절 8항 「`RolesApiTest` 단언은 바뀌지 않는다」 | 여섯 곳이 시드·방문자·응답 칸에 묶여 있다(`:193`·`:404`·`:427`·`:450`·`:477`·`:496`) | 해석 2 |
| 12절 8항 「판 목록은 `MigrationTest`」 | `SystemApiTest:61` 도 판 목록이다 | 해석 2 |
| 12절 4·P2A-10 「`GuardCheckTest` 가 WARN 집합을 단언한다」 | `GuardCheckTest` 에는 WARN 시험이 없다. WARN 을 단언하는 곳은 `LauncherTest:53-60`(「WARN 이 없다」) 하나이고, V13 뒤 깨진다 — 스펙 목록에 없다 | 해석 2·14 |
| 1.3 「`COALESCE` 를 빼면 안 된다(셋 모두)」 | `any_board` 는 NULL 이 될 수 없다. `perms`·`held` 는 `anonymous`·`member` 둘 다 범위 행일 때만 NULL 이다 | 해석 13 |
| 1.4 ② 의 `COALESCE(…, '[]')` | 기존 `perms`(text[], R2 용)는 FILTER 가 없어 `{}` 다 — 그대로 둔다. 새 `grants` 에만 COALESCE 를 건다 | Task 5 |
| 1.6 「W 는 모든 고정 글의 작성자」 | 2-A1 에 글이 없다 | 해석 10 |
| 2.4 「범위 가능일 때만 게시판 고르기」 | 프런트가 범위 가능을 알 칸이 없다 | 해석 3 |
| 지시문의 「P2A-17(COALESCE)」 | PR 나눔 뒤 번호가 바뀌어 지금은 **P2A-9** 다. P2A-17 은 2-A2 슬러그 검사다 | — |

## Review Focus

스펙이 함의하지만 완료 기준 시험이 직접 다루지 않는 다섯이다. 각 시험은 소유 Task 에 넣었다.

1. **익명 `GET /api/boards/{slug}` 는 `ActorQuery` 질의가 0 이고, 로그인 요청은 1 이다.** 1-A 「익명은 질의하지 않는다」를 지키고, R1 의 범위를 고정한다. → Task 6 「익명_정의_요청은_ActorQuery_를_부르지_않고_로그인은_한_번」
2. **형식이 틀린 슬러그**(대문자·65자·밑줄·`-a`)는 DB 에 가지 않고, 없는 게시판과 같은 404 몸이다. → Task 2 「형식이_틀린_슬러그는_DB_에_가지_않고_없는_게시판과_같은_404」
3. **A-404 의 `board_id` 가 UUID 꼴이 아니면 400 이다**(500 이 아니다). `board_id: null` 은 칸이 없을 때와 같은 전역 부여다. → Task 4 「board_id_가_UUID_가_아니면_400_null_은_전역」
4. **같은 키의 전역 줄과 범위 줄**
   - A-403 에 두 줄로 나오고 전역이 먼저다.
   - 화면에서 각 줄의 빼기는 자기 `board_id` 만 보낸다(전역 줄은 보내지 않는다).
   - → Task 5 「같은_키의_전역과_범위_부여는_두_줄이고_전역이_먼저」, Task 7 「같은_키의_전역_줄과_범위_줄은_따로_보이고_각_빼기가_자기_board_id_만_보낸다」
5. **SQL 로 넣은 범위 행이 범위 불가 키(`admin.access`)여도 관리자 경로를 열지 않는다**(authority 는 전역만).
   - `/api/me` 의 `can` 은 스펙 식(전역 ∪ 범위)대로 참일 수 있다. 표시일 뿐이라 단언하지 않는다.
   - → Task 3 「P2A_2_…」 안의 줄

---

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리**
  - `git status` 가 깨끗하다.
  - `git branch --show-current` 는 `feat/phase2a1-boards` 다(main `4ee1dd4` 에서 갈라짐, 스펙·결정 커밋과 이 계획 커밋 위). rebase·reset 하지 않는다.
- [ ] **Step 2: 번호·의존성**
  - `ls src/back/src/main/resources/db/migration` 의 마지막이 `V12__signup.sql` 이어야 한다. V13 이 이미 있으면 멈추고 보고한다.
  - `git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 가 이 PR 동안 비어 있어야 한다.
- [ ] **Step 3: 기준선 빌드**
  - `cd src/front && nice -n 19 npm run build` 의 `index-*.js`·`AdminGate-*.js` kB 와 「larger than 500 kB」 줄 수를 스크래치에 적는다.
  - `dist/` 는 지운다.

---

## 백엔드

### Task 1: V13·권한 여덟(방문자·범위 칸)·시드에 묶인 기존 시험 (스펙 2.2·1.5 첫 항목, BQ16·BQ17·4.3-1 의 표 절반, 12절 8항, 해석 1·2·17)

**Files:**
- Create: `src/back/src/main/resources/db/migration/V13__boards.sql`
- Modify: `auth/Permission.java` — 생성자에 `scoped` 칸, 키 여덟(Global Constraints 표)
- 시험
  - `MigrationTest.java` — 새 시험 하나, 해석 2 의 Task 1 줄
  - `admin/SystemApiTest.java:61`
  - `LauncherTest.java:53-60`
  - `auth/MeTest.java:84`·`:91`
  - `admin/RolesApiTest.java:193`·`:404`·`:406`·`:450`·`:477`

**Interfaces:**
- Produces
  - `Permission(String key, boolean visitor, boolean scoped)`, `public boolean scoped()`
  - 표 `boards(id, slug, name, skin, per_page, created_at, updated_at)` — 스펙 2.2 의 CHECK 그대로
  - `role_permissions.board_id uuid REFERENCES boards(id) ON DELETE CASCADE`
  - 제약 `role_permissions_uniq` = `UNIQUE NULLS NOT DISTINCT (role_id, permission_id, board_id)`. 같은 이름이라 `DROP` 뒤 `ADD` 차례다.
  - 인덱스 `role_permissions_board_id_idx` — `WHERE board_id IS NOT NULL`

- [ ] **Step 1: 실패하는 시험**
  - `MigrationTest` 「V13_이_boards_와_범위_부여를_만들고_기존_부여는_전역으로_남는다」 — 기존 데이터 이행
    1. `target("12")` 까지 올리고, 시험 역할 `mig_probe` 를 넣는다. 그 역할에 `log.view` 전역 행을 넣는다.
    2. 끝까지 올린다.
    3. 단언
       - 그 행은 `board_id IS NULL` 이다. 같은 전역 행을 다시 넣으면 SQLState 23505 다.
       - `pg_get_constraintdef` 로 본 `role_permissions` 의 유일성 제약은 `role_permissions_uniq` 하나이고, 정의가 `UNIQUE NULLS NOT DISTINCT (role_id, permission_id, board_id)` 다.
       - 게시판을 하나 넣고 같은 역할·같은 키의 범위 행을 넣으면 들어간다(전역과 공존). 같은 범위 행을 다시 넣으면 23505 다. 게시판을 지우면 범위 행은 0 이고 전역 행은 1 이다.
       - `boards` CHECK
         - 23514: 슬러그 65자·`Ab`·`-a`·빈 값, 이름 빈 값·101자, 모양 `Wide`, 쪽당 0·101
         - 23505: 같은 슬러그
       - `pg_indexes` 에 `role_permissions_board_id_idx` 가 있다.
       - 권한은 28 이다.
       - editor 의 키는 정확히 열셋이다: `admin.access`, `page.*` 다섯, `board.view`·`post.read`·`post.write`·`post.moderate`·`post.read_secret`·`comment.write`·`comment.moderate`.
       - operator 는 게시판 여덟을 전역으로 갖는다. `anonymous`·`member`·`admin` 에는 부여가 없다.
  - 해석 2 의 Task 1 줄을 새 값으로 고친다. `LauncherTest` 의 기대 집합은 이 Task 뒤 새 키 여덟 전부다(아직 쓰는 처리기가 없다).
- [ ] **Step 2: Red** — `-Dtest='MigrationTest,LauncherTest'`. Expected: V13 이 없어 실패하고, WARN 줄이 없어 집합 단언이 실패한다.
- [ ] **Step 3: 구현 → Green** — `-Dtest='MigrationTest,SystemApiTest,LauncherTest,MeTest,RolesApiTest'`. Expected: 실패 0.
- [ ] **Step 4: 변이** — 없음(스키마·시드다. 범위 SQL 은 Task 2~5 가 본다).
- [ ] **Step 5: 커밋** `범위 권한 1: V13 게시판 표·범위 부여 칸과 유일성 교체, 권한 여덟과 편집자·운영자 전역 시드, 시드에 묶인 기존 시험`

### Task 2: 읽기 술어 `BoardAccess`·`@BoardScope`·기동 점검·공개 정의 API (스펙 1.2·1.5·2.3 첫 행·S-1, P2A-1·P2A-5, P2A-10 의 기동·WARN 절반, 해석 1·7·12·14·19, Review Focus 2)

**Files:**
- Create
  - `auth/BoardAccess.java`, `auth/BoardScope.java`, `board/BoardController.java`
  - 시험 `board/BoardReadMatrixTest.java` — 고정물만 이 Task 에서 만들고, 표는 Task 6 에서 채운다
- Modify
  - `auth/ActorQuery.java` — `VISITOR_KEYS` 를 `public` 으로
  - `auth/GuardCheck.java` — `check`·`used`
- 시험: `auth/GuardCheckTest.java`, `LauncherTest.java`(기대 집합 여덟 → 일곱), `OpenApiFileTest.java:69`(경로 하나), 새 스키마 `PublicBoard` 칸
- 생성 파일: `src/front/openapi.json`·`src/front/src/shared/api/schema.d.ts`

**Interfaces:**
- Consumes: `Permission.scoped()`·`visitor()`(Task 1), `ActorQuery.SUPERUSER_ROLE`
- Produces
  - `public static final String ActorQuery.VISITOR_KEYS` — 지금 꼴 그대로 `ARRAY['post.read', …]::text[]`
  - `public final class BoardAccess`
    - `public static final String ACTOR = "WITH actor AS MATERIALIZED (SELECT ?::uuid AS uid, ?::boolean AS su)"` — 바인드는 늘 (uid 또는 익명 null, `Actor.superuser()`)가 먼저다. 본 질의는 `CROSS JOIN actor a` 로 읽는다.
    - `public static String canOn(Permission p, String boardId)`
      - 스펙 1.2 의 조각 그대로다. 핵심 조건: `a.su OR EXISTS(…)` / `rp.board_id IS NULL OR rp.board_id = <boardId>` / 유효 역할 `anonymous` 또는 (`a.uid IS NOT NULL` ∧ (`member` 또는 `user_roles`)) / R9 줄 `r.key NOT IN ('anonymous','member') OR pm.key = ANY(VISITOR_KEYS)`.
      - `!p.scoped()` 면 `IllegalArgumentException`.
  - `@Target(METHOD) @Retention(RUNTIME) @Documented public @interface BoardScope { Permission[] value(); }` — `@PreAuthorize` 없음
  - `GuardCheck`
    - `check`: `@BoardScope` 값 가운데 `scoped()` 가 아닌 것이 있으면 문제 「<처리기>: @BoardScope 는 범위 가능 권한만 된다(<key>)」
    - `used`: `@BoardScope` 값도 넣는다
  - `board.BoardController`(패키지 전용, `@RestController`)
    - `record PublicBoard(String slug, String name, String skin, int perPage)`
    - `@PublicApi @BoardScope(Permission.POST_READ) @GetMapping("/api/boards/{slug}") PublicBoard board(@PathVariable String slug, @AuthenticationPrincipal Actor actor)` — 익명이면 `actor` 는 null 이다.
    - 질의 하나: `ACTOR + SELECT b.slug, b.name, b.skin, b.per_page FROM boards b CROSS JOIN actor a WHERE b.slug = ? AND <canOn(POST_READ, "b.id")>`
    - `@ApiResponse` 200·404 는 `PageController` 꼴이다.

- [ ] **Step 1: 실패하는 시험**
  - `BoardReadMatrixTest` 고정물
    - `AuthFixture` 에 `pg_stat_statements` 를 올리고(`SiteThemeApiTest:52-55` 꼴) `start(false)` 로 띄운다.
    - 이 Task 의 시험은 게시판·역할을 스스로 SQL 로 넣고, `finally` 에서 지운다.
  - `BoardReadMatrixTest` — 첫 시험(원문 W2-12) 「P2A_1_게시판_A_범위_부여로는_B_가_404_이고_전역으로_주면_B_도_200」
    - 부여 없는 게시판 `w12-a`·`w12-b` 와 시험 역할 `w12_probe` 를 넣는다. 그 역할에 A 범위 `post.read` 를 준다.
    - 보유자: A 200, B 404. 역할 없는 회원: 둘 다 404.
    - SQL 로 같은 역할에 전역 `post.read` 를 더하면 보유자의 B 도 200 이다.
  - 「P2A_5_공개_프리셋은_익명과_회원이_회원전용은_회원만_읽는다」(허용 방향)
    - 원문 2.4 의 공개·회원전용 행을 글자 그대로 SQL 로 넣는다.
    - 익명: 공개 200, 회원전용 404. 회원: 둘 다 200.
  - 「형식이_틀린_슬러그는_DB_에_가지_않고_없는_게시판과_같은_404」(Review Focus 2)
    - `MX-Public`·65자·`a_b`·`-a` 가 모두 404 이고, 몸(`detail`)이 `mx-nope` 의 404 와 같다.
    - `FROM boards` 질의의 calls 증분이 0 이다.
  - 「canOn_조각을_직접_돌리면_R9_범위_superuser_가_맞다」(해석 12)
    - 실행할 문장: 컨텍스트의 `JdbcClient` 로 `ACTOR + " SELECT " + canOn(p, "b.id") + " FROM boards b CROSS JOIN actor a WHERE b.slug = ?"`
    - `member` 에 SQL 로 넣은 범위 `post.moderate` → 회원 uid 로 거짓
    - `anonymous` 에 넣은 범위 `post.read_secret` → uid null 로 거짓
    - 시험 역할의 X 범위 `post.moderate` → X 는 참, Y 는 거짓. 전역으로 바꾸면 둘 다 참
    - `su = true` → 부여 없는 게시판도 참
    - `canOn(Permission.ADMIN_ACCESS, …)` → `IllegalArgumentException`
  - `GuardCheckTest`
    - 「BoardScope_값이_범위_가능이_아니면_문제다」
      - 단위 처리기 `@PublicApi @BoardScope(BOARD_VIEW)` → `check` 의 문제 한 줄에 `@BoardScope` 와 `board.view` 가 있다.
      - `@BoardScope(POST_READ)` 는 문제가 없다.
    - 「BoardScope_값도_쓰는_권한으로_센다」 — `used` 가 `POST_READ` 를 담는다.
  - `LauncherTest` 「미사용_권한_WARN_은_정해진_집합이다」의 기대를 Global Constraints 의 일곱으로 바꾼다(해석 14).
  - `OpenApiFileTest`: 경로 목록에 `/api/boards/{slug}` 를 더하고(`/api/auth/logout` 다음), `PublicBoard` 칸이 `slug, name, skin, per_page` 다.
- [ ] **Step 2: Red** — `-Dtest='BoardReadMatrixTest,GuardCheckTest,LauncherTest'`. Expected: 컴파일 실패 → 처리기가 생기면 단언 실패(`used` 가 `@BoardScope` 를 세기 전에는 WARN 에 `post.read` 가 남는다).
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `OpenApiFileTest`, `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩, 되돌린다)
  - `canOn` 의 `(rp.board_id IS NULL OR rp.board_id = …)` → `TRUE` → P2A-1 Red
  - `POST_READ` 의 방문자 칸 끄기 → P2A-5 Red(스펙 P2A-5)
  - R9 줄 빼기 → `canOn` 직접 시험 Red
  - `a.uid IS NOT NULL AND` 빼기 → `canOn` 직접 시험과 P2A-5 의 익명 회원전용 Red
  - `a.su OR` 빼기 → `canOn` 직접 시험 Red
  - `check` 의 `@BoardScope` 값 검사 빼기 → 단위 Red
  - `used` 에서 `@BoardScope` 빼기 → 단위와 `LauncherTest` 의 WARN 집합 Red
- [ ] **Step 5: 커밋** `범위 권한 2: 읽기 술어 조각 하나(머리 CTE·canOn)와 @BoardScope, 기동 점검이 값을 검사하고 세며, 공개 게시판 정의 API(못 읽으면 없는 것과 같은 404)`

### Task 3: `Actor`(anyBoard·covers)·`ActorQuery` 집계 셋·`/api/me`·활성화 R2 (스펙 1.3·0.2 의 해당 행·S-5·S-6·S-7, P2A-2·P2A-8, P2A-9 의 로그인·활성화 절반, 해석 8·13·15, Review Focus 5)

**Files:**
- Modify
  - `auth/Actor.java`
  - `auth/ActorQuery.java` — SQL·`load`·`permissions`
  - `auth/MeController.java` — `me()` 의 `can`, P-109 재발급의 `new Actor`, `me()` 의 OpenAPI 설명
  - `admin/RolesController.java` — static `covers` 를 지우고 `actor.covers` 를 부른다
  - `admin/UsersController.java:299`
- 시험: `auth/MeTest.java`, `admin/RolesApiTest.java`, `admin/CoversTest.java`, `shared/OperationLogTest.java:100·:111`
- 생성 파일: `openapi.json`·`schema.d.ts`(설명만 바뀐다)

**Interfaces:**
- Produces
  - `public record Actor(UUID id, String email, String displayName, Instant authAt, boolean superuser, Set<Permission> permissions, Set<Permission> anyBoard)`
    - `public boolean covers(Set<Permission> needed)` = `superuser || permissions.containsAll(needed)` — 요청자 쪽은 늘 전역이다.
  - `ActorQuery.SQL` 은 질의 하나 그대로다. 집계 셋을 내고, 셋 다 `COALESCE(…, '{}')` 다. 식은 스펙 1.3 그대로다.
    - `perms`: `FILTER (WHERE rp.board_id IS NULL)`
    - `any_board`: FILTER 없음
    - `held`: `FILTER (WHERE rp.board_id IS NULL OR r.key NOT IN ('anonymous', 'member'))`
  - `load` 는 `Actor(…, perms, any_board)` 를 만든다. `permissions(UUID)` 는 `held` 를 돌려준다. superuser 면 셋 다 코드의 권한 전부다.
  - `/api/me` 의 `can` 은 `actor.anyBoard()` 로 만든다. 익명은 지금처럼 모두 false 다.
  - OpenAPI `me()` 200 설명: 범위 가능 키 여섯은 「전역 또는 어느 게시판에서든」(BQ15), 공개 화면 단추는 게시판 응답의 `can` 을 쓴다.
  - authority(`SessionContextRepository.token`)는 코드를 바꾸지 않는다. `permissions` 가 이제 전역만이다.

- [ ] **Step 1: 실패하는 시험**
  - `MeTest` 「P2A_2_범위_부여만_가진_사용자는_authority_에_없고_me_의_can_은_참이다」
    - 준비: SQL 로 게시판 하나, 시험 역할, 그 역할의 범위 `post.read` 를 넣는다. 그 역할의 새 계정으로 로그인한다.
    - `/api/me` 의 `can["post.read"]` 가 true 다.
    - `SessionContextRepository.token(f.ctx.getBean(ActorQuery.class).load(id, 지금 + 60초).orElseThrow()).getAuthorities()` 에 `POST_READ` 가 없다.
    - admin 은 `can` 28개가 모두 true 이고 authorities 도 28개다.
    - Review Focus 5: 같은 역할에 범위 `admin.access` 행을 SQL 로 더한다(API 는 422 로 막는다). 같은 세션의 `GET /api/admin` 은 403 이다.
  - `MeTest` 「P2A_9_공개_프리셋_행만_있어도_역할_없는_회원의_로그인과_me_가_200_이고_authority_는_비었다」
    - 준비: 게시판 하나와 원문 공개 프리셋의 `anonymous`·`member` 행(해석 13).
    - 새 회원의 로그인이 204, `/api/me` 가 200 이다.
    - `can["post.read"]` 는 true, `can["post.read_secret"]` 은 false 다. `load(…).permissions()` 는 빈 집합이다.
  - `RolesApiTest` 「P2A_8_범위_조정_행만_가진_역할의_비활성_계정은_전역으로_갖지_않은_요청자가_못_연다」
    - 준비: 게시판 X, `testRole()`(빈 역할)에 X 범위 `post.moderate`(SQL), 그 역할을 가진 비활성 계정.
    - 요청자 `testRole("admin.access", "user.update")` 의 `POST /api/admin/users/{id}/activate` → 403 「권한이 없습니다」
    - 작업 로그 `user.denied|<대상>|user.activate r2` 한 행. 대상은 비활성 그대로다.
  - `RolesApiTest` 「P2A_8_공개_프리셋의_member_범위_행이_있어도_역할_없는_비활성_회원은_다시_연다」
    - 같은 요청자가 204 로 연다. P2A-9 의 「활성화 판정도 500 이 아니다」를 함께 본다.
  - `CoversTest`·`OperationLogTest`: 생성자·호출만 바꾼다(단언 그대로).
- [ ] **Step 2: Red** — `-Dtest='MeTest,RolesApiTest,CoversTest'`. Expected
  - 컴파일 실패 → P2A-2(Review Focus 5 포함)·P2A-9 의 authority·둘째 P2A-8 이 Red 다. 지금 집계는 범위 행을 키로 모두 센다.
  - 첫째 P2A-8 은 처음부터 Green 이다(지금도 범위 `post.moderate` 를 센다) — 변이로 본다.
- [ ] **Step 3: 구현 → Green** — `-Dtest='MeTest,MeApiTest,RolesApiTest,CoversTest,OperationLogTest,UserStatusTest,BoardReadMatrixTest,OpenApiFileTest'`, `gen:api`·`typecheck`. Expected: 실패 0. `MeApiTest` 가 P-109 재발급을 덮는다.
- [ ] **Step 4: 변이**(하나씩)
  - `perms` 의 FILTER 빼기 → P2A-2·Review Focus 5 Red
  - `token` 이 `anyBoard` 를 쓰게 → P2A-2 Red
  - `/api/me` 를 `permissions` 로 → P2A-2 의 `can` Red
  - `held` 를 전역만으로 → 첫째 P2A-8 Red
  - `held` 를 `any_board` 로 → 둘째 P2A-8 Red
  - `perms` 의 COALESCE 빼기 → P2A-9 로그인 500 Red
  - `held` 의 COALESCE 빼기 → 둘째 P2A-8 500 Red
  - `any_board` 의 COALESCE: Red 를 만들 수 없다(해석 13). 사실로 적는다.
- [ ] **Step 5: 커밋** `범위 권한 3: Actor 에 anyBoard·covers, ActorQuery 한 질의가 전역·어느 게시판·활성화 대상 집계 셋을 COALESCE 로, authority 는 전역만, /api/me 는 어느 게시판에서든`

### Task 4: A-404 범위 부여·빼기 — SQL ③④와 범위 검사 (스펙 1.4 ③④·요청 본문·summary, 2.3 A-404 행, P2A-3·P2A-6, 해석 5·6, Review Focus 3)

**Files:**
- Modify: `admin/RolesController.java` — `PermissionRequest`, `permission(…)` 의 끝, 부여·빼기 SQL·summary, 422 의 `@ApiResponse` 설명
- 시험: `admin/RolesApiTest.java`, `auth/ReauthTargetsTest.java:179`, `OpenApiFileTest.java:198`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: `Permission.scoped()`(Task 1), `Actor.covers`(Task 3)
- Produces
  - `record PermissionRequest(String permission, UUID boardId)`
  - `permission(…)` 은 `private record Asked(Permission permission, UUID boardId)` 를 돌려준다. `boardId` 는 DB 에서 읽은 값이거나 null 이다.
  - 검사 차례: 기존(칸 없음 → 역할 없음 → 모르는 키 → R5 → R9 → R4) 뒤, `boardId` 가 있으면
    1. `SELECT id FROM boards WHERE id = ?` 가 비면 422 `errors.board_id` 「없는 게시판입니다」. `role.denied` 행, summary `<동작> <키> board_missing`
    2. `!p.scoped()` 면 422 「게시판 범위로 줄 수 없는 권한입니다」. `role.denied` 행, summary `<동작> <키> not_scoped`
  - ③ `INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT ?, id, ? FROM permissions WHERE key = ? ON CONFLICT DO NOTHING`
  - ④ `DELETE … WHERE role_id = ? AND permission_id = (…) AND board_id IS NOT DISTINCT FROM ?`
  - 성공 summary: `<key>` 또는 `<key> board=<uuid>`
  - `ReauthTargetsTest.state()`
    - `role_permissions` 해시: `… || coalesce(board_id::text, '')`, 정렬은 `role_id, permission_id, board_id`
    - `boards` 해시 한 줄(모든 칸)을 더한다. 기존 단언은 그대로다.

- [ ] **Step 1: 실패하는 시험** — 모두 `RolesApiTest`
  - 「P2A_3_범위_빼기는_전역을_전역_빼기는_범위를_지우지_않고_두_번_줘도_한_행」
    - 준비: 게시판 X, `testRole()` R.
    - admin 이 R 에 `post.read` 전역과 X 범위를 준다 → 행 둘
    - 범위를 빼면 전역 하나가 남는다. 범위를 다시 주고 전역을 빼면 범위 하나가 남는다.
    - 같은 범위를 두 번, 같은 전역을 두 번 주면 각각 한 행이다.
    - 작업 로그 summary 는 `post.read board=<X>` 와 `post.read` 다.
  - 「P2A_6_범위_불가_키와_없는_게시판은_422_R9_는_422_R4_는_403_이고_모두_role_denied」
    - `board.manage` + `board_id` → 422 「게시판 범위로…」, summary `role.grant_permission board.manage not_scoped`
    - 없는 UUID → 422 「없는 게시판입니다」, summary `role.grant_permission post.read board_missing`(UUID 없음). 빼기도 같다.
    - `anonymous` 에 범위 `post.moderate` → 422 `errors.permission`, summary `… r9`
    - 요청자 `testRole("admin.access", "role.manage")` 가 범위 `post.read` 를 주면 → 403 「보유하지 않은 권한은 부여할 수 없습니다」, summary `… r4`
    - 거절마다 행 증분이 정확히 1 이고, `role_permissions` 는 그대로다.
  - 「board_id_가_UUID_가_아니면_400_null_은_전역」(Review Focus 3) — `"board_id": "x"` → 400·행 없음, `"board_id": null` → 전역 한 행
  - `OpenApiFileTest`: `PermissionRequest` 칸이 `permission, board_id` 다.
- [ ] **Step 2: Red** — `-Dtest='RolesApiTest'`. Expected: 범위째 넣지 못하고(칸 없음), 범위 검사가 없다.
- [ ] **Step 3: 구현 → Green** — `-Dtest='RolesApiTest,ReauthTargetsTest,OpenApiFileTest'`, `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩)
  - ③ 에서 `board_id` 빼기(전역으로 들어간다) → P2A-3 Red
  - ④ 를 `board_id = ?` 로 → 전역 빼기 404 → Red. ④ 조건 빼기 → 둘 다 지운다 → Red
  - `!scoped` 검사 빼기 → P2A-6 Red
  - 게시판 존재 검사 빼기 → FK 위반 500 → P2A-6 Red
- [ ] **Step 5: 커밋** `범위 권한 4: A-404 부여·빼기가 board_id 를 안다(범위째 넣고 그 범위만 뺀다), 없는 게시판·범위 불가 키 422`

### Task 5: A-403 목록 — SQL ②, `board_id`·`board_name`·`boards`·`scoped`, R2 의 키 셈 (스펙 1.4 ②, 2.3 A-403 행, BQ13, P2A-7, P2A-9 의 A-403 절반, 해석 3·4·9·13, Review Focus 4 서버)

**Files:**
- Modify: `admin/RolesController.java` — ROLES, `Role`, `Grant`, `RolesView`, `PermissionView`, `list()`, 생성자에 `JsonMapper`
- 시험: `admin/RolesApiTest.java`(새 셋, `:427-430`·`:477-481`·`:496-497`), `OpenApiFileTest.java:190·:194·:196`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Produces
  - ROLES
    - `LEFT JOIN boards b ON b.id = rp.board_id` 를 더한다.
    - 새 칸 `grants` = `COALESCE(json_agg(json_build_object('key', p.key, 'board_id', rp.board_id, 'board_name', b.name) ORDER BY p.key, b.name NULLS FIRST, rp.board_id) FILTER (WHERE p.key IS NOT NULL), '[]')`
    - 기존 `perms`(R2 의 `permissionsOf` 입력, 범위 행도 키로 센다 — BQ13)는 그대로다.
  - 응답 record
    - `record Grant(String key, @Schema(nullable = true) UUID boardId, @Schema(nullable = true) String boardName, boolean effective)` — `effective` 는 지금 함수 그대로다(키로 본다)
    - `record BoardRef(UUID id, String name)`
    - `record RolesView(List<RoleView> roles, List<PermissionView> permissions, List<BoardRef> boards)`
    - `record PermissionView(String key, String description, boolean visitor, boolean scoped)`
  - `list()` 의 셋째 질의: `SELECT id, name FROM boards ORDER BY name, id`
  - `grants` 는 생성자로 받은 앱 `JsonMapper` 로 읽는다(`AuthConfig` 선례).

- [ ] **Step 1: 실패하는 시험** — 모두 `RolesApiTest`
  - 「P2A_7_범위_조정_행만_가진_역할을_전역으로_갖지_않은_요청자가_주면_403_r2_이고_A403_에는_범위_줄이다」
    - 준비: 게시판 X, `testRole()` R 에 X 범위 `post.moderate`(SQL).
    - 요청자 `testRole("admin.access", "role.assign")` 의 `grantRole` → 403 「보유하지 않은 권한이 포함된 역할입니다」, summary `user.grant_role <R> r2`
    - operator 의 A-403 에서 R 의 `permissions` 는 `[{key: post.moderate, board_id: X, board_name: <이름>, effective: true}]` 다. 모음과 R2 셈이 다르다는 것을 드러낸다(스펙 12절 2).
  - 「P2A_9_부여_없는_역할도_permissions_는_빈_배열」 — `testRole()` 의 `permissions` 가 배열이고 비었다.
  - 「같은_키의_전역과_범위_부여는_두_줄이고_전역이_먼저」(Review Focus 4)
    - R 에 `post.read` 전역과 게시판 「나」·「가」 범위를 준다 → 순서는 전역, 가, 나.
    - `boards` 에 두 게시판이 이름 순으로 있다.
  - 기존 줄
    - `:427-430` 문자열
    - `:477-481` 에 「`scoped` 는 정확히 여섯이 참」
    - `:496-497` 은 4. 「많을 때」에 게시판 하나와 범위 부여 하나를 더한다.
  - `OpenApiFileTest`
    - `RolesView` 칸 `roles, permissions, boards`
    - `Grant` 칸 `key, board_id, board_name, effective`
    - `PermissionView` 에 `scoped`
    - `BoardRef` 칸 `id, name`
- [ ] **Step 2: Red** — `-Dtest='RolesApiTest'`. Expected: 칸 없음.
  - 처음부터 Green 인 것은 변이로 본다: P2A-7 의 403 절반(지금 `perms` 가 범위 행을 센다), P2A-9 의 빈 배열(지금 목록은 `perms` text[] 라 `{}` 다).
- [ ] **Step 3: 구현 → Green** — `-Dtest='RolesApiTest,OpenApiFileTest'`, `gen:api`·`typecheck`. Expected: 실패 0. 프런트 타입은 칸이 늘기만 한다.
- [ ] **Step 4: 변이**(하나씩)
  - R2 의 `perms` 에 `FILTER (WHERE rp.board_id IS NULL)` → P2A-7 Red
  - `grants` 의 COALESCE 빼기 → P2A-9 Red
- [ ] **Step 5: 커밋** `범위 권한 5: A-403 목록이 부여를 (키, 게시판)으로 보이고 게시판·범위 가능 표시를 싣는다, R2 는 범위 행도 키로 센다`

### Task 6: 읽기 시험 표 — 판정 함수·손으로 쓴 표 셋·정의 API 열·대조·익명 무질의 (스펙 1.6, P2A-10, P2A-9 의 정의 API 절반, R2-2·R2-3·R2-18, 해석 10·11, Review Focus 1)

**Files:**
- Create: 시험 `board/Expect.java`
- Modify: 시험 `board/BoardReadMatrixTest.java` — `@BeforeAll` 고정 데이터, 시험

**Interfaces:**
- Consumes: 정의 API(Task 2), 집계(Task 3)
- Produces(시험 전용)
  - `final class Expect` — 입력은 모두 이 파일 안의 글자다.
    - 열거
      - `enum Board { PUBLIC, MEMBERS, PRIVATE, NONE, MISSING, Z }` — `Z` 는 O 의 표 밖 게시판
      - `enum Post { PUBLISHED, HIDDEN, SECRET, DELETED }`
      - `enum Who { N, M, W, O, S, C, E, P, A, I }`
      - `enum Act { PASS, FORBIDDEN, NOT_FOUND }`
    - 글자 목록
      - 방문자 키 셋(원문 5.1 R9)
      - editor·operator 의 게시판 키 전역 시드(원문 2.5)
      - 프리셋 행 셋(원문 2.4)
      - 시험 역할 행: O = Z 범위 `post.read` / S = 비공개 범위 `post.read`·`post.read_secret` / C = 전역 `admin.access` + 비공개 범위 `post.moderate`·`comment.moderate`
      - R9 로 효력이 없어야 할 행 넷(스펙 1.6)
    - `record Grant(String role, String key, Board board)` — `board` null 은 전역. `static List<Grant> grants()`: 고정 데이터 SQL 이 같은 목록으로 넣는다(데이터이지 판정이 아니다).
    - `static boolean canOn(Who w, String key, Board b)` — A 는 참, I 는 N 과 같다. 유효 역할은 N `{anonymous}`, 그 밖 `{anonymous, member} ∪ 시험 역할` 이다.
    - `static boolean boardRead(Who w, Board b)`
    - `static boolean publicPost(Who w, Board b, Post p)`
    - `static boolean moderateList(Who w, Board b, Post p, String key)`
    - `static Act moderate(Who w, Board b, Post p, String key)` — 「보인다」= 공개 모드 또는 조정 술어(스펙 1.7 ⓐⓑⓒ)
  - 고정 데이터(`@BeforeAll`, SQL)
    - 게시판: `mx-public`·`mx-members`·`mx-private`·`mx-none`·`mx-z`. 없음은 `mx-nope` 이다.
    - 시험 역할 `mx_o`·`mx_s`·`mx_c` 와 `Expect.grants()` 를 넣는다(역할은 key 로 찾는다).
    - 계정 아홉(`f.user`): M·W 역할 없음, O·S·C 시험 역할, E editor, P operator, A admin, I editor.
  - `static final Set<String> PATHS = Set.of("GET /api/boards/{slug}")` — 표의 경로 열

- [ ] **Step 1: 실패하는 시험**
  - 「판정_함수가_손으로_쓴_게시판_읽기_표와_같다」 — 스펙 1.6 첫 표(5 × 9)를 글자로 적는다
  - 「판정_함수가_손으로_쓴_공개_모드_글_표와_같다」 — 13행 × 9
  - 「판정_함수가_손으로_쓴_조정_모드_글_표와_같다」 — C 와 E·P·A 의 목록·동작 13행. 키 둘(`post.moderate`·`comment.moderate`) 모두
  - 「판정_함수_소스는_구현의_권한_출처를_읽지_않는다」 — `Files.readString(Path.of("src/test/java/dev/ondolithj/board/Expect.java"))` 에 `import dev.ondolithj`·`Permission`·`Preset`·`role_permissions` 가 없다
  - 「정의_API_는_요청자_열_모두에서_판정_함수와_같다」
    - `Who` 열 열 개 × 게시판 다섯에 `GET /api/boards/<slug>` 를 보낸다.
    - 200 이면 `boardRead` 가 참이고, 404 의 몸은 모두 같다.
    - I 는 해석 11 대로 연다. O 는 `mx-z` 200 이다(표 밖 확인).
    - P2A-9 의 「역할 없는 회원의 `GET /api/boards/{공개}` 200」이 M 열이다.
  - 「BoardScope_처리기_집합이_시험_표의_경로와_같다」 — `f.ctx` 의 처리기 중 `@BoardScope` 가 붙은 것의 「메서드 경로」 집합이 `PATHS` 와 같다
  - 「익명_정의_요청은_ActorQuery_를_부르지_않고_로그인은_한_번」(Review Focus 1)
    - `pg_stat_statements` 로 `ActorQuery` 질의(`FROM users u` 와 `user_roles` 를 함께 담은 문장)의 calls 증분을 본다: 익명 0, 로그인한 M 1.
    - `FROM boards` 질의 증분은 둘 다 1 이다.
- [ ] **Step 2: Red** — `-Dtest='BoardReadMatrixTest'`. Expected: `Expect` 가 없어 컴파일 실패.
  - 손으로 쓴 표와 `Expect` 가 어긋나면 `Expect` 를 고친다(표가 기준이다).
  - HTTP 시험은 Task 2·3 구현 위에서 처음부터 Green 이다 — 변이로 본다.
- [ ] **Step 3: Green** — 같은 명령. Expected: 실패 0. 걸린 시간을 적는다(R2-18).
- [ ] **Step 4: 변이**(하나씩)
  - `canOn` 범위 조건 → `TRUE` → O·S 열 Red
  - `a.uid IS NOT NULL AND` 빼기 → N 의 회원전용 Red
  - `a.su OR` 빼기 → A 의 부여 없음 Red
  - `ActorQuery.load` 의 `is_active` 검사 빼기 → I 열 Red(E 와 같아진다)
  - `Expect` 의 R9 적용 빼기 → 손으로 쓴 공개 모드 표 Red(판정 함수 자체의 검증)
  - `BoardController` 의 `@BoardScope` 지우기 → 대조 Red
- [ ] **Step 5: 멈추고 보고하는 조건** — 스펙 1.6 의 손으로 쓴 표가 스펙 1.2 규칙으로 계산한 값과 어긋난다(표나 규칙 한쪽이 틀렸다). 표를 고치지 말고 보고한다.
- [ ] **Step 6: 커밋** `범위 권한 6: 읽기 시험 표 — 독립 판정 함수와 손으로 쓴 표 셋, 정의 API 열(비활성 세션 포함), @BoardScope 대조, 익명 요청은 권한 질의 없음`

## 프런트

### Task 7: A-403·A-404 화면 — 범위 표시·게시판 고르기·빼기의 `board_id` (스펙 2.4 A-403·A-404, P2A-11, 해석 16, Review Focus 4 화면)

**Files:**
- Modify: `src/front/src/features/admin/RolesPage.tsx`
- 시험: `src/front/src/features/admin/RolesPage.test.tsx`

**Interfaces:**
- Consumes: `schema.d.ts` 의 `Grant.board_id`·`board_name`, `RolesView.boards`, `PermissionView.scoped`, `PermissionRequest.board_id`(Task 4·5)
- Produces(화면 안)
  - `RoleSection({ role, all, scoped, boards, manage, done })`
  - `GrantPermission({ id, options, scoped, boards, done })`
  - `RevokePermission({ id, permission, boardId, boardName, done })`
  - 규칙은 해석 16 이다.

- [ ] **Step 1: 실패하는 시험** — 고정 데이터 `PERMISSIONS` 에 `post.read`(`scoped: true`)를, 응답에 `boards` 둘을 더한다
  - 「범위_가능_권한을_고르면_게시판_고르기가_보이고_고른_게시판의_board_id_를_보낸다」 — 기본 「모든 게시판」이면 본문에 `board_id` 가 없다
  - 「범위_가능이_아닌_권한을_고르면_게시판_고르기가_없고_board_id_를_보내지_않는다」
  - 「범위_부여_줄은_키_옆에_게시판_이름을_글자로_보인다」 — 「(게시판: 이름)」
  - 「같은_키의_전역_줄과_범위_줄은_따로_보이고_각_빼기가_자기_board_id_만_보낸다」(Review Focus 4)
  - 「전역으로_가진_키만_고르기에서_빠지고_범위로만_가진_키는_남는다」
  - 「board_id_422_는_게시판_고르기_옆_칸_오류이고_초점은_게시판_고르기」
- [ ] **Step 2: Red** — `npx vitest run src/features/admin/RolesPage.test.tsx`. Expected: 고르기·글자가 없다.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `npm run typecheck`. Expected: 실패 0, 기존 열셋 시험 그대로.
- [ ] **Step 4: 변이** — 없음(화면이다. 판정은 서버가 한다 — Task 4 의 ④ 변이가 그 쪽을 본다).
- [ ] **Step 5: 커밋** `범위 권한 7: A-403 부여 줄의 (게시판: 이름), A-404 범위 가능 권한의 게시판 고르기, 빼기는 그 줄의 board_id`

## 마감

### Task 8: ▶ PR 2-A1 경계 — 문서·전체 시험·빌드·공개 점검·PR 메모

**Files:**
- Modify
  - `docs/decisions.md`
  - `docs/appendix-a.md` — FR-704 비고에 「2-A1: 범위 부여」
  - `docs/appendix-b.md` — A-403·A-404 비고
  - 스펙
    - 2.5 P2A-1~11 끝에 「결과(2-A1): <시험 이름>」 한 줄씩
    - 0.2 표의 2-A1 행에 「2-A1 구현」
    - 13절의 I 세션·로그인 한도 줄에 답(해석 11)

- [ ] **Step 1: 결정 문서** — `## Phase 2-A1 구현 결과 (<날짜>)` 절을 「Phase 2 스펙 해석(S-1~S-28)과 검토 반영」 뒤에 둔다. 담는 것:
  - 기본 사실
    - Task 별 커밋
    - V13 하나. 기존 부여는 전역으로 이행했다
    - 새 의존성 없음(`git diff main -- …` 빈 값)
  - 이 계획 「스펙 해석」 1~19 의 실제 결과. R1 은 「사용자 확인 전」 그대로 둔다.
  - 바뀐 기존 시험
    - 해석 2 의 표
    - `git diff main...HEAD --numstat` 으로 삭제가 있는 시험 파일을 모두 본다
  - 변이 결과
    - Task 별 개수
    - 처음부터 Green 이던 것
    - Red 를 만들 수 없던 것(`any_board` 의 COALESCE)
  - 수치
    - 시험 숫자
    - 묶음 크기: 기준선과 최종
    - `BoardReadMatrixTest` 걸린 시간
  - 대조
    - P2A-1~11 — 아래 완료 기준표의 시험 이름
    - Review Focus 다섯
    - 원문 86 점검표 가운데 2-A1 에 닿는 행(2.2 「범위째 저장」 등, 스펙 14절)
  - 최종 검토에 넘길 것: 해석 13 의 사실, 2-A2 가 할 일(WARN 의 `board.*` 둘, 프리셋, 메뉴)
  - 사용자 확인 목록: R1, 「Phase 2 결정」의 「사용자 확인 전」 항목 그대로
- [ ] **Step 2: 전체 시험·빌드**
  - 명령
    - `nice -n 19 mise run test`
    - `nice -n 19 mise run e2e`(전체 — PR 경계에서 한 번)
    - `cd src/front && nice -n 19 npm run build`
  - 셸·백엔드·프런트·E2E 의 통과·실패 숫자를 적는다. 못 돌린 것은 「미실행」과 이유를 적는다.
  - 빌드는 「larger than 500 kB」 0줄이어야 한다.
  - 계획에 없던 기존 시험이 깨지면, 고치기 전에 멈추고 보고한다.
- [ ] **Step 3: 공개 점검**
  - `bash scripts/check-public.sh $(git diff --name-only main...HEAD)` 가 exit 0 이다.
  - `git config user.email` 이 noreply 다.
  - 스크래치·`dist/`·`test-results/` 를 정리한다.
- [ ] **Step 4: 커밋** `범위 권한 8: 2-A1 결정·구현 결과를 결정 문서로, 부록 A·B, 스펙 완료 기준 결과`
- [ ] **Step 5: 완료 기준 대조** — P2A-1~11 이 모두 시험 이름을 가진다. 빈 줄이 있으면 그 시험을 먼저 만든다.
- [ ] **Step 6: advisor** — 커밋한 뒤, 끝났다고 말하기 전에 부른다.
- [ ] **Step 7: PR 메모**(주 세션에 넘긴다 — push·PR 은 사용자 승인 뒤). 반드시 넣는 것:
  - V13: 기존 부여의 전역 이행, 유일성 교체
  - 머지된 동작 변경
    - authority 는 전역만
    - `/api/me` 의 `can` 은 어느 게시판에서든
    - 활성화 R2 의 대상은 `held`
    - A-403 응답 칸과 질의 수 4
    - A-404 본문
  - Ruling 후보 R1
  - 남는 WARN 일곱 — 2-A2 에서 `board.*` 둘이 빠진다
  - 메모리 측정은 2-G 뒤에 한다
  - 묶음 크기 한 줄

---

## 완료 기준 대조표 (스펙 2.5 의 2-A1 묶음)

| 기준 | 시험 | Task |
|---|---|---|
| P2A-1 A 범위로 B 404, 전역이면 200 | `BoardReadMatrixTest` 「P2A_1_…」 | 2 |
| P2A-2 범위만 가진 사람의 authority·`can` | `MeTest` 「P2A_2_…」 | 3 |
| P2A-3 범위·전역 빼기가 서로를 지우지 않고, 두 번 줘도 한 행 | `RolesApiTest` 「P2A_3_…」 | 4 |
| P2A-4 기존 시험 | 해석 2 의 표 + Task 8 전체 시험 | 1·3·4·5·8 |
| P2A-5 허용 방향 | `BoardReadMatrixTest` 「P2A_5_…」 + 방문자 칸 변이 | 2 |
| P2A-6 범위 검사 | `RolesApiTest` 「P2A_6_…」 | 4 |
| P2A-7 R2 가 범위 행도 키로 센다 | `RolesApiTest` 「P2A_7_…」 | 5 |
| P2A-8 활성화 R2 두 방향 | `RolesApiTest` 「P2A_8_…」 둘 + 변이 둘 | 3 |
| P2A-9 COALESCE | `MeTest` 「P2A_9_…」, `RolesApiTest` 「P2A_8_공개_프리셋…」·「P2A_9_부여_없는_역할…」, 매트릭스 M 열 | 3·5·6 |
| P2A-10 시험 표·소스 검사·기동·대조·WARN | `BoardReadMatrixTest` 표 시험 다섯과 대조, `GuardCheckTest` 단위 둘, `LauncherTest` 「미사용_권한_WARN_은_정해진_집합이다」 | 1·2·6 |
| P2A-11 A-404 화면 | `RolesPage.test` 새 여섯 | 7 |

## 묶음 경계 제안(구현 에이전트가 한 번에 돌리는 단위)

| 묶음 | Task | 산출물 | 묶음 끝의 확인 |
|---|---|---|---|
| A 기반 | 1~3 | V13·권한 여덟, 읽기 술어·정의 API·기동 점검, 주체 집계 셋 | 각 Task 의 클래스. 백엔드 전체는 돌리지 않는다 |
| B 역할 API·시험 표 | 4~6 | A-404 ③④, A-403 ②, 읽기 시험 표 | 각 Task 의 클래스 |
| C 화면·마감 | 7~8 | A-403·A-404 화면, 문서·전체 시험·빌드·공개 점검 | 전체(`mise run test`·`mise run e2e`·빌드) |

- A 안의 차례는 바꾸지 않는다. Task 2 가 첫 행동 시험이다(해석 1). Task 3 의 Green 이 Task 2 의 `BoardReadMatrixTest` 를 다시 돈다.
- B 는 A 의 `Actor.covers` 와 `canOn` 에 기댄다. C 의 화면은 B 의 `schema.d.ts`(Task 4·5)에 기댄다.

## 자체 검토

1. **스펙 범위** — 2-A1 행을 Task 1~7 이 덮는다.
   - 2.2 는 Task 1. 1.2·1.5·2.3 의 정의 API 는 Task 2. 1.3·0.2 의 `Actor`·`/api/me`·활성화 행은 Task 3. 1.4 ③④ 는 Task 4, ② 는 Task 5. 1.6 은 Task 6(정의 API 열), 2.4 화면은 Task 7.
   - 12절 1~4·8 의 시험은 Task 2·3·4·5·6 에 있다. 12절 5~7(질의 수 표·판정 순서·경쟁)은 2-A1 에 해당하는 것이 없다 — 2-A1 은 쓰기 경로가 A-404 하나이고, 그 차례는 스펙 1.4 가 정했다.
   - 경계: 2-A2 몫(A-304·A-305·프리셋·메뉴·`ADMIN_SCREENS`)은 어느 Task 에도 없다 — 의도다.
2. **보안 Red**(변이를 거는 곳)
   - 범위 조건·R9·익명 갈래·superuser·방문자 칸·`@BoardScope` 검사와 셈(단위·`LauncherTest`): Task 2
   - 집계 FILTER·authority·`can`·`held` 두 방향·COALESCE: Task 3
   - ③ 의 `board_id`·④ 의 `IS NOT DISTINCT FROM`·범위 검사·게시판 존재: Task 4
   - R2 의 키 셈·`grants` 의 COALESCE: Task 5
   - 표 열 넷(O·S·N·A)·I·대조: Task 6
3. **이름 일치** — Task 사이에서 맞춘 이름
   - auth: `Permission.scoped()`, `BoardAccess.ACTOR`·`canOn`, `BoardScope`, `ActorQuery.VISITOR_KEYS`·`permissions(UUID)`, `Actor.anyBoard`·`covers`
   - board: `BoardController.PublicBoard`
   - admin: `RolesController.PermissionRequest(permission, boardId)`·`Asked`·`Grant(key, boardId, boardName, effective)`·`BoardRef`·`RolesView.boards`·`PermissionView.scoped`
   - 시험: `Expect`(`Board`·`Post`·`Who`·`Act`·`Grant`·`grants`·`canOn`·`boardRead`·`publicPost`·`moderateList`·`moderate`), `BoardReadMatrixTest.PATHS`
4. **기존 호출처** — 시그니처가 바뀌는 것은 셋이다. 호출처는 모두 같은 Task 에서 고친다.
   - `Permission` 생성자: enum 안뿐, Task 1
   - `Actor` 생성자: `ActorQuery`·`MeController`·`CoversTest`·`OperationLogTest`, Task 3
   - `RolesController.covers` 제거: `RolesController` 둘·`UsersController:299`·`CoversTest`, Task 3
5. **분량** — Task 여덟이다. 코드 블록이 없다. 시그니처·SQL 의 핵심 조건·시험 이름·명령만 적었다. SQL 본문은 스펙 1.2·1.3·1.4·2.2 를 가리킨다.
