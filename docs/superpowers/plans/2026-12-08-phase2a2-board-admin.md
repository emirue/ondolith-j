# Phase 2-A2 게시판 관리 — A-304·A-305·프리셋 셋·공개 메뉴 숨김·2-A1 이월 넷 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 관리자가 A-304 에서 게시판을 보고 A-305 에서 프리셋과 함께 만들고 고치고 지운다(삭제는 재인증). 공개 메뉴는 요청자가 읽을 수 없는 게시판 링크를 뺀다. 2-A1 최종 검토가 넘긴 A-404 의 넷(빼기 검사·슬러그 표시·부여 경쟁·삭제 뒤 CASCADE)을 함께 닫는다.

**Architecture:**
- 마이그레이션 없음. V13 의 `boards`·`role_permissions.board_id` 를 쓴다.
- `board`
  - `Preset`: enum 셋과 행 목록. 행은 `Permission.scoped()` 를 지난다(A-404 와 같은 함수).
  - `BoardsController`: `/api/admin/boards` 다섯 경로. 생성은 `TransactionTemplate` 하나에서 게시판과 프리셋 행을 넣고, 행 수가 다르면 롤백한다. 삭제는 재인증 대상이다.
- `ops/MenuController`: 질의 하나에 머리 CTE·`canOn(POST_READ, b.id)` 를 넣는다. 요청자를 바인드하려고 `@AuthenticationPrincipal` 을 받는다.
- `auth/BoardAccess.binds`: 바인드 도우미. 호출처가 둘이 되었다(2-A1 해석 19).
- `admin/RolesController`: 빼기는 게시판 검사를 건너뛴다. 부여 INSERT 의 FK 위반은 404 다. `BoardRef` 에 `slug` 를 더한다.
- 프런트
  - 새 화면: `BoardsPage.tsx`(A-304), `BoardEditPage.tsx`(A-305)
  - 고치는 곳: `ADMIN_SCREENS`, 작업 로그 이름표, `RolesPage.tsx` 의 슬러그, 로그인·로그아웃의 `["menus"]` 캐시 초기화
- **새 의존성이 없다**(서버·프런트·시험).

**Tech Stack:** Spring Boot 4.1.2, Java 25, Spring Security 7.1.2, Spring Session JDBC, PostgreSQL 18, React 19.3.1, React Router 8.5.1, TanStack Query 5.107.1, react-hook-form·zod(기존), Vitest 5.1.0, Playwright 1.65.0. 판은 2-A1 과 같다(이 계획은 판을 바꾸지 않는다).

**Spec:** `docs/superpowers/specs/2026-12-07-phase2-boards-design.md`
- 범위: **2절 중 2-A2 몫** — 2.1 둘째 항목, 2.3 의 2-A2 행 일곱과 칸 검사·생성·수정·삭제·공개 메뉴 문단, 2.4 A-304·A-305·`ADMIN_SCREENS`, 2.5 P2A-12~19.
- 함께 보는 절
  - 0.2 의 공개 메뉴·로그인 요청자·재인증 대상 행
  - 1.1(자리), 1.2(술어·질의 수), 1.4(빼기 문장 정정), 1.5(2-A2 WARN 집합), 1.6(메뉴 열), 1.7(관례), 1.8(`board.*`), 1.9(TARGETS·NOT_TARGETS), 1.10(판정 순서)
  - 9절 S-8·S-27·S-28, 10절 R2-4·R2-21, 11절, 12절 3·4·6·7·8, 13절(트리거·정규식), 15절 4
- 결정 문서 `docs/decisions.md`(정본)
  - 「Phase 2 결정」 BQ7·BQ9·BQ13·BQ14·BQ17·BQ24
  - 「Phase 2-A1 구현 결과」, 「2-A1 최종 검토」의 Minor 1·3·4(이 계획이 닫는다)·2·5·6(기록만)
- 원문(읽기만): `ondolith/docs/15-access-control.md` 2.4 「프리셋의 정확한 구성」(시험 글자의 출처), `19-screen-io.md` A-305, `13-screens-admin.md` A-304·A-305
- Task 에이전트는 ledger 에 dev-rules.md 가 있으면 먼저 읽는다.

**메모리 측정은 2-G 뒤 Phase 2 끝에 한 번 한다**(BQ10). 이 계획에 측정 Task 는 없다.

## Global Constraints

이어받는 것(2-A1 계획 Global Constraints 그대로 — 여기에는 줄이기만 했다)
- 저장소는 PUBLIC 이다.
  - 시험 주소는 소문자 `*@ondolith.test`, 비밀번호는 `AuthFixture.PASSWORD` 다.
  - 게시판 슬러그·이름·역할 키는 누가 봐도 시험 값이다(`bd-public`·「시험 공개」·`bd_probe1`).
- TDD 로 한다. Red 를 눈으로 본 뒤 구현한다. 단언 완화·skip 은 금지다.
  - 바뀌는 기존 시험은 해석 1 의 표에 있는 것뿐이다. 새 정확한 값으로 고친다.
- **시험 범위(사용자 지시)**
  - Task 는 자기 Step 이 적은 클래스·파일만 돌린다. 백엔드 전체·프런트 전체·E2E 는 Task 6 에서만 돈다.
  - 변이는 각 Task 의 「변이」 줄에만 건다. 대상은 보안 논리다: 빼기·부여의 범위 검사, 프리셋 R4·원자성, 삭제 재인증, 메뉴 숨김 술어와 요청자 바인드, 메뉴 캐시. 문구·화면 배치에는 걸지 않는다.
  - 처음부터 Green 인 보안 시험은 그 변이로 Red 를 한 번 본다.
- 무거운 작업(빌드·Testcontainers·브라우저)은 한 번에 하나만, `nice -n 19` 로 돌린다. Java 명령은 `mise x --` 를 붙인다.
- 시험 명령
  - 백엔드: `cd src/back && nice -n 19 mise x -- ./mvnw -q -B test -Dtest='<클래스,…>'`
  - 프런트: `cd src/front && nice -n 19 npx vitest run <경로…>`, 그다음 `npm run typecheck`
  - E2E: `cd src/back && nice -n 19 mise x -- ./mvnw -q -B -DskipTests package` 뒤 `cd src/front && nice -n 19 npx playwright test`
- 시험 postgres 는 `TestPostgres`(127.0.0.1 게시)다. 새 시험도 `AuthFixture` 를 쓰고 컨테이너를 직접 만들지 않는다. 시험 HTTP 는 `127.0.0.1` 이다.
- 불안정 시험 `MediaApiTest`·`InstallApiTest`·프런트 `MePage.test` 초점 시험은 고치지 않는다. 실패하면 그 클래스만 한 번 다시 돌리고 결과를 적는다.
- 오류는 Problem Details 다. 422 는 `errors{칸: 문구}` 이고, `detail` 은 코드 상수다. JSON 은 snake_case 다.
- `operation_logs` 는 지울 수 없다. 행 단언은 새 계정으로, 증분으로 한다. 기록기를 부르는 처리기에는 `@Transactional` 을 달지 않는다(쓰기는 `TransactionTemplate`, 기록은 커밋 뒤).
- **시험이 SQL·API 로 만든 게시판, SQL 로 넣은 부여·트리거·역할 키 변경은 그 시험의 `finally` 에서 되돌린다.** 게시판을 지우면 범위 행은 CASCADE 로 간다. 예외는 `BoardReadMatrixTest` 의 `@BeforeAll` 고정 데이터와 `ReauthTargetsTest` 의 `@BeforeAll` 게시판 둘이다.
- **API 모양을 바꾸는 커밋은 그 커밋 안에서 맞춘다.** `OpenApiFileTest` 를 고쳐 돌린 뒤 `cd src/front && npm run gen:api` 로 `openapi.json`·`schema.d.ts` 를 다시 만든다.
- 작업 파일(빌드 출력·grep 결과)은 저장소 밖 스크래치에 두고, 끝나면 지운다.
- 커밋
  - 메시지는 `게시판 관리 N: …`(한국어)다. 커밋 전에 `bash scripts/check-public.sh <바뀐 파일>` 이 exit 0 이어야 한다. push 하지 않는다.
  - 트레일러는 실행 세션 지시가 우선한다. 지시가 없으면 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>` 를 단다.

2-A2 에서 정한 것
- 경로(스펙 2.3 그대로)
  - `GET /api/admin/boards` — `@AdminPermission(BOARD_VIEW)`
  - `GET /api/admin/boards/{id}` — `BOARD_VIEW`
  - `POST /api/admin/boards` — `@AdminPermission(BOARD_MANAGE)`, NOT_TARGETS
  - `POST /api/admin/boards/{id}` — `BOARD_MANAGE`, NOT_TARGETS
  - `POST /api/admin/boards/{id}/delete` — `BOARD_MANAGE`, **TARGETS**
  - `GET /api/menus` — `@PublicApi @BoardScope(POST_READ)`
- 작업 로그 동작(`OperationLog.Action`, target_type `board`)

  | 상수 | 키 | 언제 | target_id | summary |
  |---|---|---|---|---|
  | `BOARD_CREATE` | `board.create` | 생성 커밋 뒤 | 게시판 id | 슬러그(DB 값) |
  | `BOARD_UPDATE` | `board.update` | 수정 뒤 | 게시판 id | 바뀐 칸 이름을 쉼표로(해석 11) |
  | `BOARD_DELETE` | `board.delete` | 삭제 뒤 | 게시판 id | 슬러그(`RETURNING slug`) |
  | `BOARD_DENIED` | `board.denied` | 프리셋 R4 거절 | null(해석 8) | `preset r4` |

- 고정 문구
  - 스펙: 409 「이미 사용 중인 주소입니다」, 403 「잘못된 요청입니다」(프리셋 R4), A-304 「부여 없음 — 관리자만 봅니다」
  - 이 계획이 정한 것: 해석 10(칸 문구)·해석 6(경쟁 404), Task 5 의 화면 문구
  - 404 는 정의 API 와 같은 「게시판을 찾을 수 없습니다」(`BoardController.NOT_FOUND` 를 패키지 전용으로 넓혀 쓴다)
- 2-A2 뒤 **미사용 WARN 집합**(정확히): `post.write`, `post.read_secret`, `comment.write`, `post.moderate`, `comment.moderate`(스펙 1.5).
- 2-A2 가 **하지 않는 것**
  - 글·글 건수(2-B)
  - 게시판 삭제의 409 확인 단계, 메뉴 행 지우기 — 결정 BQ24 (나)가 뺐다(해석 2)
  - 첨부 파일 실물 삭제(2-E2)
  - A-304 쪽 나누기(S-28)
  - 역할 생성(BQ9), 측정

## 스펙 해석(스펙이 침묵하거나 지시문·코드와 갈리는 곳 — 「Ruling 후보」는 사용자 확인 전)

1. **바뀌는 기존 시험**(스펙 변경이며 단언 완화가 아니다). 결정 문서 「바뀐 기존 시험」에 옮긴다.

   | 시험 | 줄 | 바꿈 | Task |
   |---|---|---|---|
   | `RolesApiTest` P2A_6 | :481·:483 | 빼기 두 줄 422 → 404 「그런 부여가 없습니다」(해석 3) | 1 |
   | `RolesApiTest` P2A_6 | :490-492 | 거절 행 목록에서 `revoke_permission … not_scoped`·`… board_missing` 두 줄이 빠진다 | 1 |
   | `RolesApiTest` 「같은_키의_전역과_범위_부여는…」 | :691 | `boards` 문자열에 `"slug"` | 1 |
   | `OpenApiFileTest` | :198 | `BoardRef` 칸 `id, name, slug` | 1 |
   | `OpenApiFileTest` | :69 | 경로 목록에 `/api/admin/boards`·`/api/admin/boards/{id}`(Task 2), `…/{id}/delete`(Task 3) | 2·3 |
   | `RolesPage.test` | :38·:222 | `BOARDS` 에 `slug`, 게시판 고르기 글자가 「이름 (/board/슬러그)」 | 1 |
   | `LauncherTest` | :69 | WARN 일곱 → 다섯 | 2 |
   | `ReauthTargetsTest` | :39·:48·`Ids`·`call`·`@BeforeAll` | 새 경로 셋의 분류·요청, 게시판 둘 | 2·3 |
   | `BoardReadMatrixTest` | :54 | `PATHS` 에 `GET /api/menus` | 4 |
   | `e2e/admin.spec.ts` | :4·:8 | 메뉴 아홉 → 열(「페이지」 다음 「게시판」), 시험 이름의 「아홉」 → 「열」 | 5 |
   | `e2e/users.spec.ts` | :108 | 운영자의 메뉴 아홉 → 열(operator 는 `board.view` 를 전역으로 갖는다) | 5 |

   - `MenusApiTest` 의 기존 단언은 그대로다(스펙 12절 8항 — 게시판 링크 없는 데이터). 새 시험만 더한다.
2. **삭제와 메뉴·확인 단계는 결정 BQ24 (나)가 정본이다.**
   - 지시문의 「`/board/{slug}` 메뉴를 같은 트랜잭션에서 지우고 하위 메뉴를 올림」과 「글 있으면 409 확인 단계」는 원문 19 A-305 의 동작이다.
   - BQ24 (나)는 그것을 뒤집었다: 메뉴를 건드리지 않고, 409 확인 단계를 두지 않는다. 확인은 화면 대화상자이고, 서버는 재인증을 건다. 지시문도 「결정 문서에서 정해진 대로」라 적었으므로 결정을 따른다.
   - 지운 게시판을 가리키는 항목은 BQ7 술어로 공개 메뉴에서 빠지고, 자식은 조립에서 함께 빠진다(올리지 않는다).
   - 시험: 메뉴 행이 바이트까지 그대로(Task 3), 공개 응답에서 항목과 자식이 빠짐(Task 4), 범위 행은 CASCADE 로 0.
   - 그래서 삭제 쪽 변이는 재인증과 메뉴 무변경에만 건다. 건수·409 변이는 없다.
3. **A-404 빼기는 게시판 검사를 건너뛴다**(2-A1 최종 검토 Minor 1 의 Ruling, R9 「빼기는 막지 않는다」와 같은 방향).
   - 빼기 차례: 칸 없음 → 역할 없음 → 모르는 키 → R5 → R4 → DELETE. 게시판 존재·범위 가능 검사는 부여에만 건다. R4 는 빼기에도 그대로다(BQ13).
   - DELETE 가 0행이면 기존 404 「그런 부여가 없습니다」이고, 거절 행을 남기지 않는다(기존 관례).
   - 성공 summary 의 게시판 id 는 요청 값이 아니라 `RETURNING` 으로 받은 DB 값이다(`RolesController` 머리 주석 규칙).
   - 스펙 1.4 의 문장은 Task 6 에서 고친다.
4. **프런트의 빼기 422 는 코드를 바꾸지 않는다.**
   - 해석 3 뒤로 화면이 보낼 수 있는 값으로는 빼기 422 가 나지 않는다. 남는 422 는 칸 null·모르는 키뿐인데, 화면은 읽어 온 키만 보낸다.
   - 낡은 줄(지운 게시판)은 404 다. `useSave` 가 detail 알림을 띄우고, `failure` 가 대화상자를 닫는다. 이것을 시험으로 고정한다.
   - `confirm.tsx` 머리 주석에는 「낡은 줄은 404 — 실패 알림」을 더한다.
   - 되돌리는 비용: 대화상자가 422 를 그리게 하는 일.
5. **게시판의 슬러그는 `BoardRef` 에만 더한다.**
   - `Grant` 는 그대로 둔다. `RolesApiTest` 의 JSON 문자열 단언 넷(`:551`·`:553`·`:662`·`:687`)이 바뀌지 않는다.
   - 부여 줄은 자기 `board_id` 로 `boards` 에서 슬러그를 찾는다. 같은 응답이라 늘 있다.
   - 표기
     - 고르기: 「이름 (/board/슬러그)」
     - 부여 줄: 기존 「(게시판: 이름)」 **다음의 별도 요소** 「/board/슬러그」 — 기존 `getByText`·부분 일치 단언이 그대로 지난다
     - 빼기 대화상자 문구는 그대로다
6. **부여와 게시판 삭제의 경쟁은 404 다**(2-A1 최종 검토 Minor 4 의 처리 칸 그대로).
   - 부여 INSERT 의 `DataIntegrityViolationException` 가운데 SQLState `23503` 만 404 「없는 게시판입니다」로 바꾼다. 거절 행은 남기지 않는다(없는 대상의 404 관례, 스펙 1.7). 다른 무결성 오류는 다시 던진다(500).
   - 사전 검사(422 `board_missing`)는 그대로다. 그래서 같은 「없는 게시판」이 시점에 따라 422 와 404 로 갈린다. 검토 표의 문언을 따랐다.
   - 되돌리는 비용: 한 줄(422 로).
7. **판정 순서**(스펙 1.10, 12절 6)
   - 생성: `@AdminPermission` → 프리셋 R4 403 → 422 → INSERT 의 409.
     - 프리셋 셋은 키 다섯이 같다. 그래서 R4 는 입력과 무관하게(`Preset.KEYS`) 422 보다 먼저 본다.
   - 수정: 404(`SELECT EXISTS`) → 422 → UPDATE 의 409.
   - 삭제: 재인증 403(첫 줄) → 404.
   - 슬러그 중복 409 는 입력이 맞아야 DB 가 아는 충돌이라 422 뒤다(페이지와 같다). 1.10 의 「409 상태」는 `allow_*` 같은 상태 거절이다.
   - 경계마다 시험이 하나씩 있다(Task 2·3).
8. **프리셋 R4 의 거절 행**
   - target_id 는 null 이다. 게시판이 아직 없다(`MailController` 의 null 선례).
   - summary `preset r4`, 게시판·부여 행은 만들지 않는다.
9. **`per_page` 는 `@Schema(implementation = Integer.class) BigDecimal` + `intValueExact()` 다**(A-204 `sort_order` 선례, `MenusApiTest:323` 의 탐침).
   - `Integer` 칸이면 Jackson 3 이 `20.5` 를 20 으로 잘라 저장한다.
   - 숫자가 아닌 형(`"abc"`·`true`)은 기존대로 400 이다.
10. **칸 문구**(한 번에 모은다, `errors.<칸>`)

    | 칸 | 조건 | 문구 |
    |---|---|---|
    | `name` | `SiteName.error(raw, 100)` | 그 함수의 문구. 저장은 `SiteName.strip` |
    | `slug` | null·빈 값 | 「필수입니다」 |
    | `slug` | 65자 이상 | 「64자 이하」 |
    | `slug` | `Slug.FORMAT` 아님 | 「소문자·숫자·하이픈만 쓸 수 있습니다」 |
    | `skin` | `!PageTemplates.valid` | 「사용할 수 없는 모양입니다」 |
    | `per_page` | null | 「필수입니다」 |
    | `per_page` | 소수·int 밖 | 「정수로 입력하세요」 |
    | `per_page` | 1 미만·100 초과 | 「1 이상 100 이하」 |
    | `preset`(생성만) | null | 「필수입니다」 |
    | `preset`(생성만) | 셋 밖 | 「알 수 없는 프리셋입니다」 |

    - 슬러그는 페이지 예약어를 보지 않는다(S-8). 고치지 않고(소문자화 없음) 거부한다.
11. **`board.update` summary** 는 바뀐 칸 이름을 `name,slug,skin,per_page` 순서로 쉼표로 잇는다(`SettingsController` 선례). 바뀐 것이 없으면 빈 문자열이고, 행은 남긴다.
    - 옛 값은 한 문장으로 읽는다: `UPDATE boards b SET … FROM boards o WHERE b.id = ? AND o.id = b.id RETURNING o.name, o.slug, o.skin, o.per_page`.
12. **관리 처리기는 `board/BoardsController.java` 다**(스펙 1.1).
    - 201 몸은 `BoardCreated(id)` 다. `UsersController.Created` 는 `admin` 패키지 전용이라 `board → admin` import 를 만들지 않는다(S-7 과 같은 이유). 이름이 달라 OpenAPI 스키마도 겹치지 않는다.
13. **프리셋 행 넣기**
    - 행마다 `INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT r.id, p.id, ? FROM roles r, permissions p WHERE r.key = ? AND p.key = ?` 를 보내고 update 수를 더한다. 합이 `rows().size()` 와 다르면 `IllegalStateException` 으로 롤백한다(500).
    - `Preset.Row` 의 compact 생성자가 `permission.scoped()` 를 부른다 — 「부여 처리기와 시드가 같은 함수」(원문 D15 2.4)를 글자로 지킨다.
14. **`BoardAccess.binds(Actor actor, Object... rest)`** — `[uid(익명 null), superuser, …rest]` 를 돌려준다.
    - 메뉴가 둘째 호출처라 2-A1 해석 19 대로 이번에 만든다. `BoardController` 도 이것으로 바꾼다(한 줄).
    - JdbcClient 의 `params` 가 앞 값에 덧붙는지에 기대지 않는다.
15. **Ruling 후보(사용자 확인 전) R1 확장** — 로그인 요청자의 공개 메뉴가 세션과 `ActorQuery` 를 읽는다.
    - 메뉴는 모든 공개 화면의 머리글에 있다. 그래서 2-A1 의 R1(게시판 정의 API 하나)이 사실상 「로그인 요청자의 모든 공개 화면」으로 넓어진다. 스펙 0.2·15절 4 가 예고한 것이다.
    - 익명은 그대로 질의 0 이다(Task 4 시험).
    - 공개 화면은 이미 `/api/me` 로 세션을 읽는다(`PublicShell.test` 「형식이_틀린_주소에서_요청은_site_menus_me_뿐」). 그래서 세션 유휴 시각에 새 영향은 없다고 추정한다. Task 4 에서 로그인 요청 전후의 `spring_session.last_access_time` 을 보고 결과에 적는다(동작은 바꾸지 않는다).
    - PR 메모 맨 위에 R1 과 함께 둔다.
16. **공개 메뉴의 클라이언트 캐시** — 스펙에 없는 빈칸이다(R2-21 은 서버 `no-store` 만 다룬다).
    - `SiteMenu` 의 `["menus"]` 는 로그인·로그아웃이 지우지 않는다. 공개 머리글에서 로그아웃하면(`UserMenu` 와 `SiteMenu` 가 함께 떠 있다) 앞 사람(편집자)의 비공개 게시판 링크 제목이 다음 방문자에게 남는다.
    - `useLogout`·`LoginPage` 가 `["me"]`·`["admin"]` 옆에서 `resetQueries({ queryKey: ["menus"] })` 를 부른다(두 줄). `removeQueries` 는 마운트된 옵저버에게 알리지 않아 화면이 남을 수 있다. `resetQueries` 는 활성 쿼리를 초기 상태로 돌리고 다시 읽는다.
    - 시험은 캐시가 아니라 **화면**을 본다(Review Focus 1).
17. **삭제 대화상자의 「건수」** — 2-A2 에는 글이 없다(V14).
    - 대화상자는 함께 지워지는 범위 부여 행 수(`grant_count`)를 보인다. 글 건수는 2-B 가 더한다(스펙 0.3 「A-304·A-305(글 수…)」).
    - 서버 쪽 건수 검사는 없다(BQ24 「확인은 클라이언트」).
18. **`grant_count` 와 「부여 없음 — 관리자만 봅니다」**
    - `grant_count` 는 그 게시판의 범위 행 수다.
    - V13 시드로 editor·operator 도 전역 `post.read` 를 가져, 부여 없는 게시판을 읽는다. 스펙 문구는 그대로 두고, 「관리자」를 관리자 화면 역할로 읽는다. 원문의 「아무도 못 보는 상태」도 같은 근사다.
19. **시험 표 메뉴 열**(P2A-16)
    - `BoardReadMatrixTest` 의 고정 게시판 여섯 슬러그(없음 `mx-nope`, 표 밖 `mx-z` 포함)마다 `/board/<slug>` 항목 하나와 자식 하나를 SQL 로 넣는다.
    - 요청자 열 열 개의 공개 메뉴에서 그 항목과 자식이 있는지가 `Expect.boardRead` 와 같아야 한다.
    - 메뉴 행은 그 시험의 `finally` 에서 지운다. `Expect` 는 바꾸지 않는다(메뉴 판정 = 게시판 읽기).
20. **정규식의 묶음**(스펙 13절 「비포획 묶음과 `lower()`」의 답)
    - `'^/board/([a-z0-9][a-z0-9-]*)(?:[/?#]|$)'` 에서 캡처 묶음이 비포획 묶음보다 앞이다. 그래서 `substring(… FROM …)` 이 돌려주는 첫 묶음은 슬러그다.
    - 꼴 변형 시험(Review Focus 2)이 실제 동작을 단언한다.
21. **A-305 화면**
    - 프리셋 라디오는 기본값이 없다. 고르지 않으면 「필수입니다」다. 설치자 대신 공개 범위를 고르지 않는다.
    - 저장·삭제 단추는 `can["board.manage"]` 일 때만 보인다. `board.view` 만 가진 editor 는 읽기만 한다(`PageEditPage` 관례).
22. **E2E** — 새 spec 은 없다.
    - 흐름은 API 시험(서버)과 컴포넌트 시험(화면)이 덮는다.
    - 기존 `admin.spec`·`users.spec` 의 메뉴 목록만 바뀐다. 전체 E2E 는 Task 6 에서 한 번 돈다.

## 스펙·지시문의 자리 가정 정정(코드에서 확인)

| 가정 | 실제 | 이 계획 |
|---|---|---|
| 지시문 「BQ24: 메뉴를 같은 트랜잭션에서 지우고 하위 메뉴를 올림」「글 있으면 409 확인」 | 원문 19 A-305 문장이다. 결정 BQ24 (나)와 스펙 2.3 은 메뉴 무변경·409 없음 | 해석 2 |
| 2.4·BQ24 「대화상자에 함께 지워질 글 건수」 | 2-A2 에 글이 없다 | 해석 17 |
| 2.3 「`perPage` 정수 1~100」 | `Integer` 칸이면 Jackson 3 이 소수를 잘라 받는다 | 해석 9 |
| 1.4 「② `!p.scoped()` … 422」(부여·빼기 구분 없음) | 빼기에도 걸려 SQL 로 잘못 들어간 행을 못 뺀다(2-A1 최종 검토 Minor 1) | 해석 3, Task 6 문장 정정 |
| 0.2·12절 8항 「`MenusApiTest` 는 새 시험 추가만」 | 맞다. 그러나 `e2e/admin.spec.ts:8`·`e2e/users.spec.ts:108` 의 관리자 메뉴 아홉 정확 단언이 「게시판」으로 깨진다 — 스펙 목록에 없다 | 해석 1 |
| R2-21 「공개 API 는 `no-store`」 | 서버만이다. SPA 캐시 `["menus"]` 가 로그인·로그아웃을 넘어 남는다 | 해석 16 |
| `UsersController.Created` 를 201 몸으로 | `admin` 패키지 전용이다 | 해석 12 |

## Review Focus

스펙이 함의하지만 완료 기준 시험이 직접 다루지 않는 다섯이다. 각 시험은 소유 Task 에 넣었다.

1. **같은 탭에서 로그아웃·로그인한 뒤 머리글 메뉴가 앞 요청자의 응답을 보이지 않는다.**
   - 편집자의 비공개 게시판 링크가 다음 익명 방문자에게 남으면 BQ7 이 화면에서 무너진다.
   - → Task 4 「로그아웃하면_머리글_메뉴에서_앞_사람의_게시판_링크가_사라진다」(`PublicShell.test` — 화면), 「로그인하면_사이트_메뉴_캐시를_초기화한다」(`LoginPage.test` — 남는 것이 익명 메뉴라 캐시 수준)
2. **게시판 링크의 꼴 변형**
   - `/board/<비공개>/`·`?a=1`·`#x`·`/BOARD/<비공개>` 는 `/board/<비공개>` 와 같은 판정이다.
   - `/boards/<비공개>`·`/board-<비공개>`·`/board/` 는 게시판 링크가 아니라 그대로 보인다.
   - → Task 4 「게시판_링크_꼴_변형은_같은_판정이고_비슷한_주소는_판정_밖이다」
3. **슬러그를 바꾸면** 옛 주소 메뉴는 공개에서 빠지고 새 주소 메뉴는 보인다(스펙 2.3 수정 문장 — 완료 기준에 없다). → Task 4 「슬러그를_바꾸면_옛_주소_메뉴는_빠지고_새_주소_메뉴가_보인다」
4. **게시판을 지운 뒤 열어 둔 A-404**
   - 낡은 범위 줄의 빼기는 404 알림이다(표시 없이 멈추지 않는다).
   - 낡은 고르기로 주면 422 `errors.board_id` 「없는 게시판입니다」다.
   - → Task 3 「게시판을_지운_뒤_열어_둔_A_404_의_낡은_줄_빼기는_404_낡은_고르기_부여는_422」, Task 1 「낡은_범위_줄을_빼서_404_면_알림이_뜨고_대화상자가_닫힌다」
5. **`per_page` 의 값이 바뀌는 변환**(`20.5`·`"1.5"`·`1e100`·`2147483648`)은 422 「정수로 입력하세요」이고, 게시판이 생기지 않는다. → Task 2 「쪽당_글_수가_소수_큰_지수_문자열_소수면_422_이고_게시판이_없다」

---

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리**
  - `git status` 가 깨끗하다.
  - `git branch --show-current` 는 `feat/phase2a2-board-admin` 이다(main `edd6c1c` 에서 갈라짐, 이 계획 커밋 위). rebase·reset 하지 않는다.
- [ ] **Step 2: 번호·의존성**
  - `ls src/back/src/main/resources/db/migration` 의 마지막이 `V13__boards.sql` 이다. 이 PR 은 마이그레이션을 만들지 않는다.
  - `git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 가 이 PR 동안 비어 있어야 한다.
- [ ] **Step 3: 기준선 빌드**
  - `cd src/front && nice -n 19 npm run build` 의 `index-*.js`·`AdminGate-*.js` kB 와 「larger than 500 kB」 줄 수를 스크래치에 적는다.
  - `dist/` 는 지운다.

---

## 백엔드

### Task 1: A-404 정리 — 빼기는 게시판 검사를 건너뛰고, 부여 경쟁은 404, 고르기·부여 줄에 슬러그 (2-A1 최종 검토 Minor 1·3·4, 해석 3~6, Review Focus 4 화면)

**Files:**
- Modify
  - `src/back/src/main/java/dev/ondolithj/admin/RolesController.java` — `permission(…)` 의 끝(범위 검사는 부여만), `revokePermission` 의 DELETE, `grantPermission` 의 INSERT, `BoardRef`·게시판 목록 질의, 두 처리기의 `@ApiResponse` 404·422 설명, `permission` 머리 주석
  - `src/front/src/features/admin/RolesPage.tsx` — 고르기 글자, 부여 줄의 슬러그 요소
  - `src/front/src/shared/ui/confirm.tsx` — 머리 주석 한 문장(해석 4)
- 시험
  - `admin/RolesApiTest.java` — 새 셋, 해석 1 의 Task 1 줄
  - `OpenApiFileTest.java:198`
  - `src/front/src/features/admin/RolesPage.test.tsx` — 새 둘, `:38`·`:222`
- 생성 파일: `src/front/openapi.json`·`src/front/src/shared/api/schema.d.ts`

**Interfaces:**
- Produces
  - `record BoardRef(UUID id, String name, String slug)` — `SELECT id, name, slug FROM boards ORDER BY name, id`
  - 빼기 SQL: 기존 DELETE 에 `RETURNING coalesce(board_id::text, '')` 를 붙인다.
    - 행이 없으면 404 「그런 부여가 없습니다」다.
    - 받은 값이 `''` 면 summary 는 `<key>`, 아니면 `<key> board=<값>` 이다.
  - 부여 INSERT 를 `try` 로 감싼다. 원인의 SQLState 가 `23503` 이면 `Refused(NOT_FOUND, "없는 게시판입니다")`, 아니면 다시 던진다.

- [ ] **Step 1: 실패하는 시험**
  - `RolesApiTest` 「빼기는_게시판_검사를_건너뛰어_SQL_로_넣은_범위_불가_키의_범위_행도_뺀다」
    - 준비: SQL 게시판 X, `testRole()` R, R 에 X 범위 `admin.access` 행(SQL).
    - admin 의 빼기 `{admin.access, X}` → 204, 행 0.
    - 작업 로그는 `role.revoke_permission|<R>|admin.access board=<X>` 한 행이고, `role.denied` 행은 없다.
  - 「없는_게시판이나_없는_범위_부여의_빼기는_404_이고_role_denied_가_없다」
    - 없는 UUID 로 `post.read` 빼기, 행 없는 X 로 `board.manage` 빼기 → 둘 다 404 「그런 부여가 없습니다」
    - 요청자 행 증분 0
  - 「부여_중에_게시판이_지워지면_500_이_아니라_404_이고_행이_없다」(해석 6)
    - 시험 전용 `BEFORE INSERT ON role_permissions FOR EACH ROW WHEN (NEW.board_id = '<X>')` 트리거를 단다. 함수는 `DELETE FROM boards WHERE id = NEW.board_id; RETURN NEW` 다 — 사전 검사를 지난 뒤 게시판이 사라진 상태를 결정적으로 만든다.
    - 부여 `{post.read, X}` → 404 「없는 게시판입니다」. R 의 부여 행 0, 요청자 `role.denied` 증분 0.
    - `finally` 에서 트리거·함수를 지운다.
    - 이 꼴이 23503 이 아닌 오류를 내면 함수를 `RAISE EXCEPTION USING ERRCODE = 'foreign_key_violation'` 으로 바꾼다(처리기가 보는 것은 SQLState 다). 바꿨으면 결과 절에 적는다.
  - 기존 P2A_6 의 `:481`·`:483` 을 `refused(…, 404, "그런 부여가 없습니다")` 로 바꾸고, `:490-492` 목록에서 빼기 두 줄을 지운다. R4 빼기 줄은 그대로다.
  - `:691` 의 `boards` 문자열에 슬러그를 넣는다(`rf4-ga`·`rf4-na`). `OpenApiFileTest:198` 은 `id, name, slug`.
  - `RolesPage.test`
    - `BOARDS` 에 `slug`, `:222` 기대값은 `["모든 게시판", "시험 공개 (/board/t-public)", "시험 회원 (/board/t-members)"]`
    - 「같은_이름의_게시판_둘은_고르기와_부여_줄에서_주소로_갈린다」 — 이름이 「공지」인 게시판 둘(`notice-a`·`notice-b`)과 `notice-b` 범위 부여 줄 하나
      - 고르기 글자 둘이 다르다.
      - 부여 줄에 「/board/notice-b」가 있고 「/board/notice-a」는 없다.
    - 「낡은_범위_줄을_빼서_404_면_알림이_뜨고_대화상자가_닫힌다」
      - 빼기 응답 404 `{detail: "그런 부여가 없습니다"}` → 대화상자가 없다(`queryByRole("alertdialog")` null).
      - 「그런 부여가 없습니다」가 알림으로 보인다.
- [ ] **Step 2: Red** — `-Dtest='RolesApiTest'`. Expected
  - 새 첫째·둘째는 422 라 실패한다. 경쟁 시험은 500 이다.
  - 프런트 `npx vitest run src/features/admin/RolesPage.test.tsx` 는 고르기 글자와 슬러그 요소가 없어 실패한다.
  - 낡은 줄 시험은 처음부터 Green 일 수 있다(화면 회귀 고정 — 변이 없음).
- [ ] **Step 3: 구현 → Green**
  - 백엔드: `-Dtest='RolesApiTest,ReauthTargetsTest,OpenApiFileTest'`, 그다음 `gen:api`
  - 프런트: `RolesPage.test.tsx`, `typecheck`(`confirm.tsx` 는 주석만 바뀐다)
  - Expected: 실패 0
- [ ] **Step 4: 변이**(하나씩, 되돌린다)
  - 빼기에도 범위 검사를 다시 건다 → 첫 시험 Red
  - 빼기에서 R4 까지 건너뛴다(검사 블록 전체를 부여만으로) → P2A_6 의 R4 빼기 줄 Red
  - 23503 catch 를 뺀다 → 경쟁 시험 500 Red
- [ ] **Step 5: 커밋** `게시판 관리 1: A-404 빼기는 게시판 검사를 건너뛰고(없으면 404), 부여 중 지워진 게시판은 404, 게시판 고르기·부여 줄에 주소`

### Task 2: 프리셋 셋·A-304 목록·상세·A-305 만들기 (스펙 2.3 생성·칸 검사, 2.5 P2A-12·13·14·15, P2A-17 생성 몫, P2A-19 WARN, BQ14·BQ17, 해석 7~10·12·13, Review Focus 5)

**Files:**
- Create
  - `src/back/src/main/java/dev/ondolithj/board/Preset.java`
  - `src/back/src/main/java/dev/ondolithj/board/BoardsController.java`
  - 시험 `board/BoardsApiTest.java`, `board/PresetTest.java`
- Modify
  - `shared/OperationLog.java` — `Action` 넷(Global Constraints 표)
  - `board/BoardController.java` — `NOT_FOUND`·`SLUG_MAX` 를 패키지 전용으로
- 시험: `LauncherTest.java:69`, `auth/ReauthTargetsTest.java`(NOT_TARGETS·`call`), `OpenApiFileTest.java`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: `Actor.covers(Set<Permission>)`, `Permission.scoped()`, `SiteName`·`Slug.FORMAT`·`PageTemplates`, `Refused`·`FieldErrors`, `TransactionTemplate`
- Produces
  - `enum Preset { PUBLIC, MEMBERS, PRIVATE }`
    - `String key()` — `public`·`members`·`private`
    - `static Optional<Preset> ofKey(String key)`
    - `record Row(String role, Permission permission)` — compact 생성자에서 `!permission.scoped()` 면 `IllegalArgumentException`
    - `List<Row> rows()` — 원문 D15 2.4 「프리셋의 정확한 구성」 표 그대로(공개 여섯, 회원전용 다섯, 비공개 여섯 행)
    - `static final Set<Permission> KEYS` — 세 프리셋 행 키의 합집합
  - `BoardsController`(패키지 전용 `@RestController`)
    - `record BoardItem(UUID id, String slug, String name, long grantCount)`, `record BoardList(List<BoardItem> items)`
    - `record BoardDetail(UUID id, String slug, String name, String skin, int perPage, long grantCount)` — `skin` 은 저장값 그대로
    - `record CreateBoard(String name, String slug, String skin, @Schema(implementation = Integer.class) BigDecimal perPage, String preset)`
    - `record BoardCreated(UUID id)`
    - `static Map<String, String> errors(String name, String slug, String skin, BigDecimal perPage)` — 해석 10. Task 3 의 수정이 같은 함수를 쓴다.
    - `GET /api/admin/boards`: 질의 하나 `SELECT b.id, b.slug, b.name, (SELECT count(*) FROM role_permissions rp WHERE rp.board_id = b.id) AS grant_count FROM boards b ORDER BY b.name, b.slug`
    - `GET /api/admin/boards/{id}`: 같은 칸 + `skin`·`per_page`. 없으면 404 「게시판을 찾을 수 없습니다」
    - `POST /api/admin/boards` → 201 `BoardCreated`. 차례는 해석 7 이다.
      - `!actor.covers(Preset.KEYS)` 면 `board.denied`(해석 8) 뒤 403 「잘못된 요청입니다」
      - `errors` + `preset` 칸 → 422
      - `tx.execute`: `INSERT boards … RETURNING id`, 프리셋 행(해석 13), 행 수 확인
      - `DuplicateKeyException` 은 `tx.execute` **밖에서** 잡아 409 「이미 사용 중인 주소입니다」
      - 커밋 뒤 `board.create`(summary = 넣은 슬러그)

- [ ] **Step 1: 실패하는 시험**
  - `BoardsApiTest` 고정물
    - `AuthFixture` 에 `pg_stat_statements` 를 올리고 `connection-init-sql=SET lock_timeout = '20s'` 로 띄운다(`MenusApiTest:64-71` 꼴).
    - 도우미: `create(http, Map)`, `count(slug)`, `rows(boardId)` — `role.key || ' ' || permission.key` 목록
  - `PresetTest` 「프리셋_키는_모두_범위_가능이고_합집합은_다섯」
    - 모든 `rows()` 의 키가 `scoped()` 다.
    - `KEYS` 는 정확히 `POST_READ, POST_WRITE, COMMENT_WRITE, POST_MODERATE, COMMENT_MODERATE` 다.
  - 「P2A_12_만든_공개_게시판은_익명과_회원이_회원전용은_회원만_읽는다」
    - operator 가 `bd-p12-pub`(public)·`bd-p12-mem`(members)을 만든다.
    - 익명: 공개 200, 회원전용 404. 역할 없는 회원: 둘 다 200.
  - 「P2A_13_프리셋_셋이_넣는_행은_원문_표와_정확히_같다」
    - 기대 행은 **시험 안의 글자**다(원문 2.4 — `Preset` 을 읽지 않는다, R2-3).
      - 공개: `anonymous post.read`, `member post.read`·`post.write`·`comment.write`, `operator post.moderate`·`comment.moderate`
      - 회원전용: 공개에서 `anonymous` 줄을 뺀 다섯
      - 비공개: `editor post.read`·`post.write`·`comment.write`, `operator post.read`·`post.moderate`·`comment.moderate`
    - 게시판마다 `rows(id)` 가 `containsExactlyInAnyOrder` 로 같다.
    - 전역 행(`board_id IS NULL`) 수는 그대로다.
  - 「P2A_14_범위_부여_INSERT_가_실패하면_500_이고_게시판이_없다」
    - 시험 전용 트리거 `BEFORE INSERT ON role_permissions FOR EACH ROW WHEN (NEW.board_id IS NOT NULL)` 가 `RAISE EXCEPTION` 한다.
    - admin 의 생성 → 500, 그 슬러그의 `boards` 0, `board.create` 증분 0.
    - `finally` 에서 트리거를 지운다.
  - 「P2A_14_operator_키가_바뀌어_프리셋_행이_모자라면_500_이고_게시판이_없다」
    - `UPDATE roles SET key = 'operator_p2a14' WHERE key = 'operator'` 뒤 public 생성 → 500, `boards` 0.
    - `finally` 에서 키를 되돌린다(같은 클래스의 다른 시험이 operator 시드에 기댄다 — 스펙 13절의 답).
  - 「P2A_15_전역_post_moderate_가_없는_board_manage_보유자는_403_board_denied_한_행이고_operator_는_201」
    - 보유자 역할(SQL)
      - 전역: `admin.access`, `board.manage`, `post.read`, `post.write`, `comment.write`, `comment.moderate`
      - SQL 게시판 X 범위: `post.moderate` — `anyBoard` 변이가 Red 가 나게
    - 슬러그가 틀린 본문(`"Bad"`)이어도 403 「잘못된 요청입니다」다(R4 가 422 보다 먼저 — 해석 7).
    - 보유자의 행 증분이 정확히 하나다: action `board.denied`, target_type `board`, target_id null, summary `preset r4`. `boards` 는 그대로다.
    - 같은 본문을 바로잡아 operator 가 보내면 201 이다.
  - 「P2A_17_슬러그_이름_모양_쪽당_프리셋_검사는_422_admin_은_201」
    - 해석 10 의 문구를 칸마다 하나씩 단언한다.
      - slug: 65자, `Ab`, `-a`, `""`
      - name: 공백만, 101자
      - skin: `fancy`
      - per_page: `0`, `101`
      - preset: `open`, null
    - 슬러그 `admin` 은 201 이다(예약어를 보지 않는다).
    - 거절 뒤 `boards` 행 수 그대로, 작업 로그 증분 0.
  - 「P2A_17_같은_슬러그를_동시에_만들면_하나만_201_나머지는_409_이고_남는_행이_없다」
    - 시험 연결에서 `BEGIN; LOCK TABLE role_permissions IN SHARE MODE` 를 쥔다.
    - 같은 슬러그 생성 둘을 스레드로 보낸다 → `f.awaitLockWaiters(2)`(하나는 프리셋 INSERT 에서, 하나는 슬러그 유일성에서 기다린다) → `COMMIT`.
    - 상태 집합이 `{201, 409}` 다. 그 슬러그의 `boards` 1, 범위 행은 그 게시판의 프리셋 행 수와 같다.
  - 「쪽당_글_수가_소수_큰_지수_문자열_소수면_422_이고_게시판이_없다」(Review Focus 5)
    - `20.5`·`"1.5"`·`1e100`·`2147483648` → 422 `per_page` 「정수로 입력하세요」
    - `"abc"` → 400
    - `boards` 0
  - 「목록은_이름_순이고_부여_행_수를_싣고_질의는_하나_상세는_같은_칸」
    - SQL 게시판 둘(「나」 부여 0, 「가」 범위 행 둘)
    - 목록 순서는 가, 나. `grant_count` 는 2, 0.
    - 게시판을 셋 더 넣어도 `FROM boards` calls 증분이 1 이다.
    - 상세 200 의 칸은 `id, slug, name, skin, per_page, grant_count` 다. 없는 id 와 UUID 가 아닌 경로는 404 「게시판을 찾을 수 없습니다」다.
  - 「editor_는_목록과_상세가_되고_만들기는_403_이며_게시판이_없다」 — editor 는 `board.view` 만 있다. 익명 목록은 401 이다.
  - `LauncherTest:69` 기대를 Global Constraints 의 다섯으로 바꾼다.
  - `ReauthTargetsTest`
    - NOT_TARGETS 에 `"POST /api/admin/boards"` 를 더한다.
    - `call` 의 본문: `{"name":"시험","slug":"rt-b<seq>","skin":"default","per_page":20,"preset":"private"}`
  - `OpenApiFileTest`
    - 경로 목록에 `/api/admin/boards`·`/api/admin/boards/{id}` 를 정렬 자리(`/api/admin` 다음)에 넣는다.
    - 스키마 칸
      - `BoardList(items)`
      - `BoardItem(id, slug, name, grant_count)`
      - `BoardDetail(id, slug, name, skin, per_page, grant_count)`
      - `CreateBoard(name, slug, skin, per_page, preset)`
      - `BoardCreated(id)`
- [ ] **Step 2: Red** — `-Dtest='BoardsApiTest,PresetTest,LauncherTest'`. Expected: 컴파일 실패 → 처리기가 없어 404·WARN 일곱.
- [ ] **Step 3: 구현 → Green** — `-Dtest='BoardsApiTest,PresetTest,LauncherTest,ReauthTargetsTest,OpenApiFileTest'`, `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩)
  - R4 줄 빼기 → P2A-15 Red
  - `covers` 대신 `actor.anyBoard().containsAll(Preset.KEYS)` → P2A-15 Red
  - 행 수 비교 빼기 → P2A-14 operator Red
  - 프리셋 INSERT 를 `tx.execute` 밖으로(게시판 INSERT 만 트랜잭션) → P2A-14 트리거 Red(게시판이 남는다)
  - `Permission.POST_READ` 의 방문자 칸 끄기 → P2A-12 Red(허용 방향, R2-4)
  - 공개 프리셋에 `member post.read_secret` 한 행 더하기 → P2A-13 Red
  - 비공개 한 행을 `board.view` 로 → `PresetTest` Red(클래스 초기화 실패)
- [ ] **Step 5: 커밋** `게시판 관리 2: 프리셋 셋(원문 표 그대로·범위 가능 키만), A-304 목록·상세, A-305 만들기(R4·한 트랜잭션·행 수 확인·슬러그 409)`

### Task 3: A-305 수정·삭제 — 재인증·CASCADE·메뉴 무변경 (스펙 2.3 수정·삭제, P2A-17 수정 몫, P2A-18, BQ24, 이월 넷째, 해석 2·7·11, Review Focus 4 서버)

**Files:**
- Modify: `board/BoardsController.java`
- 시험: `board/BoardsApiTest.java`, `auth/ReauthTargetsTest.java`(TARGETS·NOT_TARGETS·`Ids`·`call`·`@BeforeAll`), `OpenApiFileTest.java`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: `BoardsController.errors(…)`(Task 2), `Reauth.require(HttpServletRequest)`
- Produces
  - `record BoardInput(String name, String slug, String skin, @Schema(implementation = Integer.class) BigDecimal perPage)`
  - `POST /api/admin/boards/{id}` → 204
    - 차례: `SELECT EXISTS` 없으면 404 → `errors` 422 → 해석 11 의 UPDATE
    - UPDATE 가 0행이면 404(그사이 지워짐), `DuplicateKeyException` 은 409
    - `board.update`(summary 해석 11)
  - `POST /api/admin/boards/{id}/delete` → 204
    - 첫 줄 `reauth.require(request)`
    - `DELETE FROM boards WHERE id = ? RETURNING slug` 가 없으면 404 「게시판을 찾을 수 없습니다」, 기록 없음
    - `board.delete`(summary = 받은 슬러그)
    - `menus` 를 읽거나 쓰지 않는다(BQ24)

- [ ] **Step 1: 실패하는 시험** — `BoardsApiTest`
  - 「P2A_17_수정은_같은_검사이고_다른_게시판의_슬러그면_409_자기_슬러그는_204」
    - 해석 10 의 벡터 가운데 슬러그 셋과 per_page 하나 → 422
    - 다른 게시판의 슬러그 → 409
    - 같은 값으로 다시 보내면 204
  - 「수정의_404_가_422_보다_먼저이고_UUID_가_아니면_404」 — 없는 id + 틀린 본문 → 404, `/api/admin/boards/x` → 404
  - 「수정_요약은_바뀐_칸_이름이고_슬러그를_바꿀_수_있다」
    - 이름·슬러그를 바꾸면 행 summary 가 `name,slug` 다. `GET /api/boards/<새 슬러그>` 를 operator 로 보내면 200 이다.
    - 같은 값이면 summary 가 `""` 다.
  - 「P2A_18_창_안_삭제는_204_범위_부여는_CASCADE_board_delete_한_행_메뉴_행은_그대로」
    - 준비
      - 게시판을 API 로 만든다(public — 범위 행 여섯).
      - `/board/<slug>` 메뉴 항목과 그 자식을 SQL 로 넣는다(`MenusApiTest.insert` 꼴).
      - 메뉴 두 행의 `row_to_json` 을 적어 둔다.
    - 삭제 → 204
    - `role_permissions WHERE board_id = <id>` 0, `board.delete|board|<id>|<slug>` 한 행
    - 메뉴 두 행이 바이트까지 같고, `menu.*` 행 증분 0
    - 다시 지우면 404, 행 증분 0
  - 「P2A_18_창_밖_삭제는_재인증_403_이고_게시판과_부여가_그대로」
    - `f.reauthAt(http, null)` 뒤 403(`ReauthApiTest.reauthRequired`)
    - 게시판·범위 행 수 그대로
  - 「게시판을_지운_뒤_열어_둔_A_404_의_낡은_줄_빼기는_404_낡은_고르기_부여는_422」(Review Focus 4, 이월 넷째)
    - 준비: SQL 시험 역할 R, admin 이 API 로 R 에 게시판 X 범위 `post.read` 를 준다.
    - X 를 API 로 지운다 → R 의 범위 행 0(CASCADE)
    - 빼기 `{post.read, X}` → 404 「그런 부여가 없습니다」
    - 부여 `{post.read, X}` → 422 `errors.board_id` 「없는 게시판입니다」
  - `ReauthTargetsTest`
    - `@BeforeAll` 에 `INSERT INTO boards (slug, name) VALUES ('rt-board', '시험'), ('rt-doomed-board', '시험')`, `Ids` 에 `board`·`doomedBoard`
    - TARGETS 에 `"POST /api/admin/boards/{id}/delete"`(`rt-doomed-board`), NOT_TARGETS 에 `"POST /api/admin/boards/{id}"`(같은 값 `{"name":"시험","slug":"rt-board","skin":"default","per_page":20}`)
    - 기존 「대상은_창이_닫히면_재인증_403_이고_DB_가_그대로다」가 `state()`(`boards`·`role_permissions` 해시 포함)로 P2A-18 의 「아무것도 바뀌지 않는다」를 본다.
  - `OpenApiFileTest`: 경로 `/api/admin/boards/{id}/delete`, `BoardInput(name, slug, skin, per_page)`
- [ ] **Step 2: Red** — `-Dtest='BoardsApiTest,ReauthTargetsTest'`. Expected: 수정·삭제 처리기가 없어 실패, 분류 시험이 표의 키를 못 찾는다.
- [ ] **Step 3: 구현 → Green** — `-Dtest='BoardsApiTest,ReauthTargetsTest,OpenApiFileTest,RolesApiTest'`, `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩)
  - `reauth.require` 빼기 → `ReauthTargetsTest` 대상 시험·P2A_18 창 밖 Red
  - `reauth.require` 를 DELETE 뒤로 → 대상 시험의 `state()` Red
  - 삭제가 `DELETE FROM menus WHERE lower(url) LIKE '/board/' || <slug> || '%'` 도 보내게 → P2A_18 메뉴 줄 Red(BQ24)
- [ ] **Step 5: 커밋** `게시판 관리 3: A-305 수정(404 → 422 → 409, 바뀐 칸 요약)과 삭제(재인증 첫 줄·범위 부여 CASCADE·메뉴는 그대로)`

### Task 4: 공개 메뉴 숨김(BQ7) — 질의 하나의 술어·바인드 도우미·시험 표 메뉴 열·사이트 메뉴 캐시 (스펙 2.3 공개 메뉴, P2A-16, P2A-19 대조, S-27, R2-21, 해석 14~16·19·20, Review Focus 1·2·3)

**Files:**
- Modify
  - `auth/BoardAccess.java` — `binds`
  - `board/BoardController.java` — `binds` 로 바인드
  - `ops/MenuController.java` — `@BoardScope(POST_READ)`, `@AuthenticationPrincipal Actor actor`, 질의, 클래스 주석(「같은 권한이면 같은 바이트」)
  - `src/front/src/features/auth/useMe.ts`(`useLogout`), `src/front/src/features/auth/LoginPage.tsx` — `resetQueries({ queryKey: ["menus"] })` 한 줄씩(해석 16)
- 시험
  - `admin/MenusApiTest.java` — 새 다섯
  - `board/BoardReadMatrixTest.java` — `PATHS`, 새 둘
  - `src/front/src/features/site/PublicShell.test.tsx`·`src/front/src/features/auth/LoginPage.test.tsx` — 새 하나씩

**Interfaces:**
- Produces
  - `public static Object[] binds(Actor actor, Object... rest)` — `[actor == null ? null : actor.id(), actor != null && actor.superuser(), rest…]`
  - 공개 메뉴 질의(스펙 2.3 그대로, 정렬은 기존 `m.sort_order, m.created_at, m.id`)
    ```
    BoardAccess.ACTOR + SELECT m.id, m.parent_id, m.title, m.url FROM menus m CROSS JOIN actor a
    LEFT JOIN boards b ON b.slug = substring(lower(m.url) FROM '^/board/([a-z0-9][a-z0-9-]*)(?:[/?#]|$)')
    WHERE substring(lower(m.url) FROM <같은 식>) IS NULL OR (b.id IS NOT NULL AND <canOn(POST_READ, "b.id")>)
    ```
    - 바인드는 `binds(actor)` 다. 조립(`nodes`)은 그대로다 — 빠진 항목의 자식은 뿌리에서 닿지 않는다.

- [ ] **Step 1: 실패하는 시험**
  - `MenusApiTest` — 게시판·부여는 SQL 로 넣고 `finally` 에서 게시판을 지운다. 비공개 프리셋 행은 원문 2.4 글자다.
    - 「P2A_16_비공개_게시판_링크와_자식은_익명_회원에게_없고_editor_에게_있으며_없는_게시판과_대문자도_같다」
      - 비공개 게시판 `mn-priv`. 항목: 「비공개」 `/board/mn-priv`(자식 「비공개-1」), 「대문자」 `/Board/MN-PRIV`, 「없음」 `/board/mn-nope`, 「소개」 `/about`.
      - 익명·역할 없는 회원: 정확히 `["소개"]`
      - editor: `["비공개", "대문자", "소개"]` 이고 「비공개」의 자식이 「비공개-1」이다.
      - admin: editor 와 같다. 「없음」은 누구에게도 없다.
    - 「P2A_16_게시판_링크가_섞여도_질의는_하나이고_행_수와_무관_익명_로그인_둘_다」
      - 기존 질의 수 시험 꼴: 3행·30행. 절반은 `/board/mn-priv` 링크다.
      - 익명과 editor 각각 `queries("%menus%")` 증분이 1 이다.
    - 「게시판_링크_꼴_변형은_같은_판정이고_비슷한_주소는_판정_밖이다」(Review Focus 2)
      - `/board/mn-priv/`·`/board/mn-priv?a=1`·`/board/mn-priv#x`·`/BOARD/mn-priv/x` 는 익명에게 없다.
      - `/boards/mn-priv`·`/board-mn-priv`·`/board/` 는 익명에게 보인다(제목으로 확인).
    - 「슬러그를_바꾸면_옛_주소_메뉴는_빠지고_새_주소_메뉴가_보인다」(Review Focus 3)
      - 회원전용 게시판 `mn-old`(원문 글자 SQL), 항목 `/board/mn-old`·`/board/mn-new`
      - 회원에게 `["옛"]` → `UPDATE boards SET slug = 'mn-new'` → 회원에게 `["새"]`
    - 「지운_게시판의_메뉴_항목과_자식은_공개에서_빠지고_A_204_목록에는_남는다」 — editor 에게 보이던 「비공개」와 자식이 SQL 삭제 뒤 공개에서 없고, operator 의 `GET /api/admin/menus` 에는 두 행이 있다.
  - `BoardReadMatrixTest`
    - `PATHS` = `{"GET /api/boards/{slug}", "GET /api/menus"}`
    - 「공개_메뉴는_요청자_열_모두에서_판정_함수와_같다」(해석 19)
      - `Who` 열 개(I 는 요청마다 세션), 게시판 여섯(`MISSING`·`Z` 포함)
      - 최상위 제목 집합 = `{b | Expect.boardRead(w, b)}` 이고, 있는 항목마다 자식이 하나다. 어긋난 칸을 모아 비었음을 단언한다.
      - `finally` 에서 메뉴 행을 지운다.
    - 「익명_메뉴_요청은_ActorQuery_를_부르지_않고_로그인은_한_번」(해석 15) — `actorQueries()` 증분이 익명 0, M 1. `%FROM menus%` 증분은 둘 다 1.
  - 프런트(Review Focus 1)
    - `PublicShell.test` 「로그아웃하면_머리글_메뉴에서_앞_사람의_게시판_링크가_사라진다」
      - 모의 API: `/api/me` 는 로그아웃 전 로그인 사용자, 뒤 익명. `/api/menus` 는 로그아웃 전 `[{title: "편집자 전용", url: "/board/priv", children: []}]`, 뒤 `[]`.
      - 머리글의 「로그아웃」을 누르면, 「편집자 전용」이 **화면에서** 사라진다(`waitFor` + `queryByText` null).
    - `LoginPage.test` 「로그인하면_사이트_메뉴_캐시를_초기화한다」 — `QueryClient` 에 `["menus"]` 데이터를 미리 넣고, 로그인 204 뒤 `client.getQueryData(["menus"])` 가 `undefined` 다.
- [ ] **Step 2: Red**
  - `-Dtest='MenusApiTest,BoardReadMatrixTest'`. Expected: 게시판 링크가 모두 보이고, 대조 집합에 메뉴가 없고, 로그인 요청의 ActorQuery 가 0 이다.
  - 프런트 두 파일: 로그아웃 뒤 제목이 화면에 남고, 로그인 뒤 캐시가 남는다.
- [ ] **Step 3: 구현 → Green**
  - 백엔드: `-Dtest='MenusApiTest,BoardReadMatrixTest,OpenApiFileTest'`. `OpenApiFileTest` 는 `menus()` 응답 모양이 그대로인지 본다.
  - 프런트: 두 파일과 `SiteMenu.test.tsx`, `typecheck`
  - Expected: 실패 0. 기존 「쿠키가_있어도_없어도_본문이_바이트까지_같다」가 그대로 지난다.
- [ ] **Step 4: 변이**(하나씩)
  - 메뉴 술어의 `canOn` → `TRUE` → 메뉴 열(N·M 의 비공개)·P2A_16 Red
  - `lower(` 빼기 → 대문자·꼴 변형 줄 Red
  - `b.id IS NOT NULL AND` 빼기 → 「없음」 항목이 editor·admin 에게 보여 Red
  - `binds(null)`(늘 익명으로 바인드) → editor 줄·메뉴 열 E·P·A Red
  - `MenuController` 의 `@BoardScope` 지우기 → 「BoardScope_처리기_집합이_시험_표의_경로와_같다」 Red
  - 로그아웃의 `["menus"]` 줄 빼기 → `PublicShell.test` Red(제목이 화면에 남는다). 로그인 쪽도 같게 → `LoginPage.test` Red
  - `resetQueries` 를 `removeQueries` 로 → `PublicShell.test` 가 Red 인지 보고 결과에 적는다(해석 16 의 근거 확인)
- [ ] **Step 5: 멈추고 보고하는 조건** — 메뉴 열이 `Expect.boardRead` 와 어긋나는데 정의 API 열은 맞는다(메뉴와 정의 API 가 다른 판정을 한다). 표나 `Expect` 를 고치지 말고 보고한다.
- [ ] **Step 6: 커밋** `게시판 관리 4: 공개 메뉴가 읽을 수 없는 게시판 링크와 자식을 뺀다(질의 하나, 같은 권한이면 같은 바이트), 시험 표 메뉴 열, 로그인·로그아웃이 메뉴 캐시를 초기화한다`

## 프런트

### Task 5: A-304·A-305 화면, `ADMIN_SCREENS`, 작업 로그 이름표 (스펙 2.4, P2A-19 화면, 해석 17·18·21·22)

**Files:**
- Create: `src/front/src/features/admin/BoardsPage.tsx`, `BoardsPage.test.tsx`, `BoardEditPage.tsx`, `BoardEditPage.test.tsx`
- Modify
  - `features/admin/AdminLayout.tsx` — `ADMIN_SCREENS` 세 줄, `path`·`perm` 형식에 `"boards" | "boards/new" | "boards/:id"`·`"board.view" | "board.manage"`
  - `features/admin/OplogPage.tsx` — 이름표 넷
  - 시험: `AdminLayout.test.tsx`, `OplogPage.test.tsx`, `adminCache.test.tsx`, `e2e/admin.spec.ts:4·:8`, `e2e/users.spec.ts:108`

**Interfaces:**
- Consumes: `schema.d.ts` 의 `BoardList`·`BoardItem`·`BoardDetail`·`CreateBoard`·`BoardInput`·`BoardCreated`(Task 2·3), `PAGE_TEMPLATES`·`PAGE_TEMPLATE_KEYS`·`templateOf`(`features/page/pageTemplates`), `useSave`·`ConfirmButton`·`LoadFailure`
- Produces(화면 안)
  - 쿼리 키 `["admin", "boards"]`·`["admin", "board", id]`, `gcTime: 0`(기존 관리 화면 관례)
  - `ADMIN_SCREENS`(「페이지」 줄 바로 다음)
    - `{ path: "boards", name: "게시판", perm: "board.view", menu: true }`
    - `{ path: "boards/new", name: "새 게시판", perm: "board.manage", menu: false }`
    - `{ path: "boards/:id", name: "게시판 편집", perm: "board.view", menu: false }`
  - 작업 로그 이름표: `board.create` 「게시판 만들기」, `board.update` 「게시판 수정」, `board.delete` 「게시판 삭제」, `board.denied` 「게시판 작업 거절」
- 화면 문구(고정)
  - A-304
    - h2 「게시판」, 표 `aria-label` 「게시판 목록」, 열 「이름」「주소」「부여」
    - 이름은 `/admin/boards/:id` 링크, 주소는 「/board/슬러그」 글자, 부여는 숫자 또는 0 이면 「부여 없음 — 관리자만 봅니다」
    - `can["board.manage"]` 면 「새 게시판」 링크
    - 실패 「게시판 목록을 불러오지 못했습니다」
  - A-305
    - h2 「새 게시판」/「게시판 편집」
    - 칸 「이름」, 「주소」(앞에 「/board/」 글자), 「모양」(`PAGE_TEMPLATES` 이름표), 「쪽당 글 수」(`type=number`)
    - 생성만 fieldset 「권한 프리셋」 라디오 셋, 기본값 없음
      - 「공개」 — 「누구나 읽고, 회원이 글·댓글을 씁니다」
      - 「회원전용」 — 「회원만 읽고 씁니다」
      - 「비공개」 — 「편집자·운영자만 읽고 씁니다」
    - 단추 「만들기」/「저장」, 「삭제」
    - 알림 「게시판을 만들었습니다」·「게시판을 저장했습니다」·「게시판을 지웠습니다」
    - 삭제 대화상자: 제목 「게시판을 지울까요?」, 설명 「/board/<slug> 게시판과 이 게시판의 범위 부여 <N>행을 지웁니다. 이 주소를 가리키는 메뉴 항목은 남지만 공개 메뉴에서는 빠집니다」
    - 불러오기 실패 「게시판을 불러오지 못했습니다」
  - zod: 이름 필수·100자, 주소 `^[a-z0-9][a-z0-9-]*$`·64자, 모양 `PAGE_TEMPLATE_KEYS`, 쪽당 정수 1~100, 프리셋 셋 중 하나(생성만). 서버 422 는 칸 옆 오류이고, 초점은 첫 오류 칸이다(`PageEditPage` 꼴).
  - 만들기 성공은 `/admin/boards/<id>` 로, 삭제 성공은 `/admin/boards` 로 간다. 둘 다 `["admin", "boards"]` 를 무효화한다.

- [ ] **Step 1: 실패하는 시험**
  - `BoardsPage.test`
    - 「P2A_19_부여_없는_게시판은_부여_없음_관리자만_봅니다를_글자로_보인다」
    - 「목록은_이름_링크_주소_부여_행_수」
    - 「board_manage_가_있을_때만_새_게시판_링크」
  - `BoardEditPage.test`
    - 「새로_만들기는_프리셋_라디오_셋과_설명이_있고_고른_값과_칸을_보내고_만든_게시판으로_간다」 — 본문이 정확히 `{name, slug, skin, per_page, preset}` 이다.
    - 「프리셋을_고르지_않으면_필수입니다이고_보내지_않는다」
    - 「서버_422_는_칸_옆_오류이고_초점은_첫_오류_칸」 — `per_page` 「정수로 입력하세요」
    - 「409_는_실패_알림_이미_사용_중인_주소입니다」
    - 「편집은_프리셋이_없고_저장하면_POST_하나_204_알림」 — 본문에 `preset` 이 없다.
    - 「삭제는_부여_행_수를_말하는_확인_대화상자이고_재인증_403_이면_비밀번호를_물은_뒤_지우고_목록으로」
    - 「board_manage_가_없으면_저장_삭제_단추가_없다」
  - `AdminLayout.test` 「can['board.view'] 가 true 일 때만 메뉴에 「게시판」, 자리는 「페이지」 바로 뒤」
  - `OplogPage.test` 「게시판 동작 넷의 이름표」
  - `adminCache.test` — 렌더 목록에 `BoardsPage`·`BoardEditPage`, `toContainEqual(["admin", "boards"])`·`["admin", "board", ID]`. 「admin 키 밖은 `["me"]` 하나」 단언은 그대로다.
  - `e2e/admin.spec.ts`·`e2e/users.spec.ts:108` — 메뉴 목록 `[…, "페이지", "게시판", "메뉴", "테마"]`, `admin.spec` 시험 이름 「메뉴 열」(실행은 Task 6).
- [ ] **Step 2: Red** — `npx vitest run src/features/admin/BoardsPage.test.tsx src/features/admin/BoardEditPage.test.tsx src/features/admin/AdminLayout.test.tsx src/features/admin/OplogPage.test.tsx src/features/admin/adminCache.test.tsx`. Expected: 모듈 없음·메뉴 없음·이름표 없음.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `npm run typecheck`. Expected: 실패 0.
- [ ] **Step 4: 변이** — 없음(화면이다. 판정은 서버가 한다 — R4·재인증·검사는 Task 2·3 이 변이로 본다).
- [ ] **Step 5: 커밋** `게시판 관리 5: A-304 게시판 목록(부여 없음 글자 표시)·A-305 만들기·편집·삭제 화면, 관리자 메뉴 「게시판」, 작업 로그 이름표`

## 마감

### Task 6: ▶ PR 2-A2 경계 — 문서·전체 시험·E2E·빌드·공개 점검·PR 메모

**Files:**
- Modify
  - `docs/decisions.md`
  - `docs/appendix-a.md` — FR-501(2-A2 구현), FR-405 비고(「방문자 권한별 숨김은 미룬다」 → 2-A2 구현)
  - `docs/appendix-b.md` — A-304·A-305 비고
  - 스펙
    - 1.4 의 범위 검사 문장에 「부여만. 빼기는 두 검사를 건너뛰고, 0행이면 404 「그런 부여가 없습니다」(R9 와 같이 빼기는 막지 않는다)」
    - 0.2 의 공개 메뉴·로그인 요청자·재인증 대상 행에 「2-A2 구현」
    - 2.5 P2A-12~19 끝에 「결과(2-A2): <시험 이름>」 한 줄씩
    - 13절의 트리거·정규식 줄에 답(해석 20, P2A-14 의 `finally`)

- [ ] **Step 1: 결정 문서** — `## Phase 2-A2 구현 결과 (<날짜>)` 절을 「2-A1 최종 검토」 뒤에 둔다. 담는 것:
  - 기본 사실
    - Task 별 커밋
    - 마이그레이션 없음
    - 새 의존성 없음(`git diff main -- …` 빈 값)
  - 이 계획 「스펙 해석」 1~22 의 실제 결과
    - 해석 2: 지시문과 BQ24 의 어긋남을 결정대로 처리한 사실
    - 해석 3: 2-A1 「구현하며 정한 것」 T4-1 을 대체한다
  - 바뀐 기존 시험
    - 해석 1 의 표
    - `git diff main...HEAD --numstat` 으로 삭제가 있는 시험 파일을 모두 본다
  - 변이 결과: Task 별 개수, 처음부터 Green 이던 것
  - 수치
    - 시험 숫자
    - 묶음 크기: 기준선과 최종
    - `BoardReadMatrixTest` 걸린 시간
  - 대조
    - P2A-12~19 와 2-A1 이월 넷 — 아래 대조표의 시험 이름
    - Review Focus 다섯
    - 원문 86 점검표 가운데 2-A2 에 닿는 행: 2.2(프리셋이 범위째 저장), 2.6(메뉴 판정은 술어), 4.1(바인딩·enum 키), 7.3(A-304 목록 질의 하나)
  - 최종 검토에 넘길 것
    - 2-A1 Minor 2·5·6 은 그대로다.
    - 클라이언트 메뉴 캐시는 로그인·로그아웃만 초기화한다(세션 만료·다른 탭 로그인은 다음 다시 읽기까지 남는다).
    - 2-B 가 할 일: 글 건수를 대화상자·A-304 에 더하고, 삭제 대화상자 문구를 바꾼다.
  - 사용자 확인 목록: R1 과 그 확장(해석 15), 「Phase 2 결정」의 「사용자 확인 전」 항목 그대로
- [ ] **Step 2: 전체 시험·빌드**
  - 명령
    - `nice -n 19 mise run test`
    - `nice -n 19 mise run e2e`(전체 — PR 경계에서 한 번)
    - `cd src/front && nice -n 19 npm run build`
  - 셸·백엔드·프런트·E2E 의 통과·실패 숫자를 적는다. 못 돌린 것은 「미실행」과 이유를 적는다.
  - 빌드는 「larger than 500 kB」 0줄이어야 한다. `AdminGate` 증분을 적는다.
  - 계획에 없던 기존 시험이 깨지면, 고치기 전에 멈추고 보고한다.
- [ ] **Step 3: 공개 점검**
  - `bash scripts/check-public.sh $(git diff --name-only main...HEAD)` 가 exit 0 이다.
  - `git config user.email` 이 noreply 다.
  - 스크래치·`dist/`·`test-results/` 를 정리한다.
- [ ] **Step 4: 커밋** `게시판 관리 6: 2-A2 결정·구현 결과를 결정 문서로, 부록 A·B, 스펙 1.4 빼기 문장·완료 기준 결과`
- [ ] **Step 5: 완료 기준 대조** — P2A-12~19 와 이월 넷이 모두 시험 이름을 가진다. 빈 줄이 있으면 그 시험을 먼저 만든다.
- [ ] **Step 6: advisor** — 커밋한 뒤, 끝났다고 말하기 전에 부른다.
- [ ] **Step 7: PR 메모**(주 세션에 넘긴다 — push·PR 은 사용자 승인 뒤). 반드시 넣는 것:
  - 맨 위: Ruling 후보 R1 과 그 확장 — 로그인 요청자의 공개 메뉴(모든 공개 화면 머리글)가 세션·`ActorQuery` 를 읽는다
  - 지시문과 BQ24 의 어긋남(해석 2), 결정대로 했다는 것
  - 머지된 동작 변경
    - 공개 메뉴가 요청자마다 다르다
    - A-404 빼기는 게시판 검사 없이 404
    - `BoardRef.slug`
    - 관리자 메뉴 「게시판」
  - 남는 WARN 다섯
  - 메모리 측정은 2-G 뒤에 한다
  - 묶음 크기 한 줄

---

## 완료 기준 대조표 (스펙 2.5 의 2-A2 묶음 + 2-A1 이월)

| 기준 | 시험 | Task |
|---|---|---|
| P2A-12 허용 방향(끝에서 끝) | `BoardsApiTest` 「P2A_12_…」 + 방문자 칸 변이 | 2 |
| P2A-13 프리셋 행이 원문 표와 같다, 키가 범위 가능 | `BoardsApiTest` 「P2A_13_…」, `PresetTest` | 2 |
| P2A-14 생성 롤백 둘 | `BoardsApiTest` 「P2A_14_…」 둘 | 2 |
| P2A-15 프리셋 R4 | `BoardsApiTest` 「P2A_15_…」 | 2 |
| P2A-16 공개 메뉴 숨김·질의 수·메뉴 열 | `MenusApiTest` 「P2A_16_…」 둘, `BoardReadMatrixTest` 「공개_메뉴는_요청자_열_모두에서_판정_함수와_같다」 | 4 |
| P2A-17 칸 검사·동시 생성·`admin` | `BoardsApiTest` 「P2A_17_…」 셋 | 2·3 |
| P2A-18 삭제 재인증·CASCADE·기록·TARGETS | `BoardsApiTest` 「P2A_18_…」 둘, `ReauthTargetsTest` | 3 |
| P2A-19 A-304 글자 표시·WARN 다섯·대조 | `BoardsPage.test` 「P2A_19_…」, `LauncherTest`, `BoardReadMatrixTest` 「BoardScope_처리기_집합이…」 | 2·4·5 |
| 이월 1 빼기 검사·화면·주석·스펙 문장 | `RolesApiTest` 새 둘, `RolesPage.test` 「낡은_범위_줄을…」 | 1·6 |
| 이월 2 슬러그 표시 | `RolesPage.test` 「같은_이름의_게시판_둘은…」 | 1 |
| 이월 3 부여·삭제 경쟁 | `RolesApiTest` 「부여_중에_게시판이_지워지면…」 | 1 |
| 이월 4 삭제 뒤 CASCADE·메뉴 | `BoardsApiTest` 「P2A_18_창_안…」·「게시판을_지운_뒤_열어_둔_A_404…」, `MenusApiTest` 「지운_게시판의_메뉴_항목과…」 | 3·4 |

## 묶음 경계 제안(구현 에이전트가 한 번에 돌리는 단위)

| 묶음 | Task | 산출물 | 묶음 끝의 확인 |
|---|---|---|---|
| A 관리 API | 1~3 | A-404 정리, 프리셋·A-304·A-305 API | 각 Task 의 클래스. 백엔드 전체는 돌리지 않는다 |
| B 메뉴·화면·마감 | 4~6 | 공개 메뉴 숨김·캐시, A-304·A-305 화면, 문서·전체 시험 | 전체(`mise run test`·`mise run e2e`·빌드) |

- A 안의 차례는 바꾸지 않는다. Task 3 은 Task 2 의 `errors`·`BoardsApiTest` 고정물을 쓰고, Task 3 의 낡은 A-404 시험은 Task 1 의 빼기 동작을 단언한다.
- B 의 Task 5 는 A 의 `schema.d.ts`(Task 2·3)에 기댄다. Task 4 는 A 와 독립이지만, 슬러그 변경 시험은 SQL 로 해 Task 3 에 기대지 않는다.

## 자체 검토

1. **스펙 범위** — 2-A2 행을 Task 1~5 가 덮는다.
   - 2.3: 목록·상세·생성은 Task 2, 수정·삭제는 Task 3, 공개 메뉴는 Task 4.
   - 2.4: A-304·A-305·`ADMIN_SCREENS` 는 Task 5.
   - 1.8 `board.*` 넷은 Task 2·3. 1.9 분류는 Task 2·3. 1.5 WARN 다섯은 Task 2. 1.6 메뉴 열은 Task 4. 1.10 순서는 Task 2·3.
   - 12절 7 의 경쟁 둘(슬러그 중복·생성 롤백)은 Task 2 에 있다.
   - 경계: 글·건수·첨부(2-B·2-E2)는 어느 Task 에도 없다 — 의도다.
2. **보안 Red**(변이를 거는 곳)
   - 빼기 범위 검사·R4 유지·FK 404: Task 1
   - 프리셋 R4(`covers`·`anyBoard`)·원자성 둘·허용 방향·프리셋 글자·범위 가능: Task 2
   - 재인증 둘·메뉴 무변경: Task 3
   - 메뉴 술어·`lower`·`b.id`·요청자 바인드·`@BoardScope` 대조·캐시 둘: Task 4
3. **이름 일치** — Task 사이에서 맞춘 이름
   - admin: `RolesController.BoardRef(id, name, slug)`
   - board: `Preset`(`key`·`ofKey`·`Row`·`rows`·`KEYS`), `BoardsController`(`BoardItem`·`BoardList`·`BoardDetail`·`CreateBoard`·`BoardInput`·`BoardCreated`·`errors`), `BoardController.NOT_FOUND`·`SLUG_MAX`(패키지 전용)
   - auth: `BoardAccess.binds`
   - shared: `OperationLog.Action.BOARD_CREATE`·`BOARD_UPDATE`·`BOARD_DELETE`·`BOARD_DENIED`
   - 시험: `BoardsApiTest`·`PresetTest`, `BoardReadMatrixTest.PATHS`
   - 프런트: 쿼리 키 `["admin", "boards"]`·`["admin", "board", id]`
4. **기존 호출처** — 바뀌는 것은 셋이다. 모두 같은 Task 에서 고친다.
   - `BoardRef` 생성: `RolesController.list` 의 `query(BoardRef.class)` 하나(Task 1)
   - `MenuController.menus()` 에 인자: 스프링이 넣는다, 호출처 없음(Task 4)
   - 바인드: `BoardController` 의 `params(…)` 한 줄이 `binds(actor, slug)` 로(Task 4 — 정의 API 열이 지킨다)
5. **분량** — Task 여섯이다. 시그니처·SQL 의 핵심 조건·시험 이름·단언·명령만 적었다. 공개 메뉴 SQL 은 스펙 2.3 을 옮겼다(정렬만 더함).
