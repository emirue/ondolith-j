# Phase 2-D 댓글 — P-208~210 공개, A-308 관리(V16) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 글 보기 아래에 댓글과 한 단계 답글을 쓰고, 고치고, 지운다. 지울 때 답글이 달린 댓글은 툼스톤으로 남는다. 조정자는 A-308 에서 자기 범위의 댓글을 고치거나 한꺼번에 지운다. 비밀글·숨긴 글·비공개 게시판의 댓글은 목록·건수·단건·관리 응답 어디에도 새지 않는다.

**Architecture:**
- 마이그레이션은 `V16__comments.sql` 하나다. `comments` 표(FK·CHECK 에 이름을 단다)와 `boards.allow_comments` 를 더한다.
- 읽기 술어는 `auth/BoardAccess` 한 곳에 있다. 2-D 는 여기에 몇 가지를 더한다.
  - `bd` CTE 를 만드는 함수 `readable(boardWhere)`. 슬러그 경로와 댓글 id 경로가 같은 `postVisible` 을 쓴다.
  - 조정 조각 `moderatable`·`postModeratable`·`postVisibleOn`. 2-E2·2-F 가 다시 쓴다.
- `board/CommentsController` 는 공개 쪽이다: 목록·작성(P-208), 본인 수정(P-209), 본인 삭제(P-210).
- `board/CommentsModController` 는 A-308 이다: 목록·수정·일괄 삭제.
  - 일괄 삭제는 `TransactionTemplate` 하나에서 한다: `FOR UPDATE OF c`(id 순) → 답글 DELETE → 자식 없는 최상위 DELETE → 나머지 툼스톤.
- 기존 문장에 칸을 더한다. 글 목록 쪽 질의에 `comment_count` 부질의, 정의 API 에 `allow_comments`·`can.comment` 다. 문장 수는 늘지 않는다.
- 프런트
  - 공개: `features/boards/Comments.tsx` 는 `PostView` 아래에 정적으로 둔다. 확인 대화상자는 lazy `DeleteCommentButton.tsx` 에 둔다.
  - 관리: `features/admin/CommentsModPage.tsx`(A-308), A-305 「댓글 받기」, 작업 로그 이름표 둘.
- **새 의존성이 없다**(서버·프런트·시험).

**Tech Stack:** Spring Boot 4.1.2, Java 25, Spring Security 7.1.2, PostgreSQL 18, Jackson 3(`tools.jackson`), React 19.3.1, React Router 8.5.1, TanStack Query 5.107.1, Vitest 5.1.0, Playwright 1.65.0. 판은 2-C 와 같고 이 계획은 판을 바꾸지 않는다.

**Spec:** `docs/superpowers/specs/2026-12-07-phase2-boards-design.md`
- 범위: **5절 2-D 전부**(5.1~5.5, 5.6 P2D-1~14)
- 함께 보는 절
  - 1.2: 술어, 주소 묶음, 질의 수를 익명·로그인 둘로 잰다
  - 1.5: `@BoardScope` 값, WARN 집합
  - 1.6: 댓글 목록·A-308 열, 다른 슬러그, 손으로 쓴 조정 표
  - 1.7: 관례, ⓐⓑⓒ, 여러 id
  - 1.8: `comment.*` 행
  - 1.9: NOT_TARGETS 둘
  - 1.10: 판정 순서·관문
  - 9절 S-3·S-14·S-15·S-29·S-30·S-31·S-33
  - 10절 R2-2·R2-11·R2-25~27, 11절, 12절 5·6·7, 13절(FK 잠금 모드)
- 결정 문서 `docs/decisions.md`(정본)
  - 「Phase 2 결정」: BQ2 (라), BQ8 (가)(글·댓글에 속도 제한 없음), BQ11, BQ25, BQ26
  - 「2-A2 최종 검토」: 관리 경로의 404, CI 320px 교훈
  - 「2-B 최종 검토」: 수정 요청의 칸이 빠졌을 때의 뜻, M-3 lazy `.catch`
  - 「Phase 2-C 구현 결과」의 「2-D 에 넘기는 것」, 「2-C 최종 검토」 M-1
- 원문(읽기만)
  - `ondolith/docs/12-screens-public.md` P-208~210
  - `13-screens-admin.md` A-307·A-308
  - `19-screen-io.md` P-208·P-209·P-210·A-308
  - `30-data-model.md` 「comments」·3-1(`parent_id` NO ACTION 실측)
  - `15-access-control.md` 2.2·2.4·7절
- Task 에이전트는 ledger 에 dev-rules.md 가 있으면 먼저 읽는다.

**메모리 측정은 2-G 뒤 Phase 2 끝에 한 번 한다**(BQ10). 이 계획에 측정 Task 는 없다.

## Global Constraints

이어받는 것(2-C 계획 Global Constraints 를 줄였다)
- 저장소는 PUBLIC 이다. 시험 주소는 소문자 `*@ondolith.test`, 비밀번호는 `AuthFixture.PASSWORD` 다. 본문·슬러그는 누가 봐도 시험 값이다(`cm-pub`·「첫 댓글」).
- TDD 로 한다. Red 를 눈으로 본 뒤 구현한다. 단언 완화·skip 은 금지다. 바뀌는 기존 시험은 해석 1 의 표에 있는 것뿐이고, 새 정확한 값으로 고친다.
- **시험 범위(사용자 지시)**
  - Task 는 자기 Step 이 적은 클래스·파일만 돌린다. 단, 처리기를 더하거나 바꾸는 Task 는 **전역 집합 시험**도 함께 돈다. `BoardReadMatrixTest`(대조), `OpenApiFileTest`, 관리 POST 를 더하면 `ReauthTargetsTest`, WARN 이 바뀌면 `LauncherTest` 다.
  - 백엔드 전체는 묶음 A2 끝(Task 5 Step 6)에서 한 번 돈다. 프런트 전체·E2E 전체는 Task 8 에서만 돈다.
  - 변이는 각 Task 의 「변이」 줄에만 건다. 대상은 보안 논리다.
    - 모든 읽기 경로가 같은 술어(댓글 목록·`comment_count`·A-308 목록)
    - 주소 묶음, 쓰기 판정 순서, 본인·조정자 권한의 구분
    - 툼스톤·행 삭제 판정과 일괄 삭제의 원자성
    - 글자로만 그리기, 인증 전 쓰기 거절, 재인증 분류, 작업 로그
    - 깊이·길이 상한, 조정 권한만 가진 사람(C)의 범위
  - 문구·배치에는 걸지 않는다. 처음부터 Green 인 보안 시험은 그 변이로 Red 를 한 번 본다.
- 무거운 작업(빌드·Testcontainers·브라우저)은 한 번에 하나만, `nice -n 19` 로 돌린다. Java 명령은 `mise x --` 를 붙인다.
- 시험 명령
  - 백엔드: `cd src/back && nice -n 19 mise x -- ./mvnw -q -B test -Dtest='<클래스,…>'`
  - 프런트: `cd src/front && nice -n 19 npx vitest run <경로…>`, 그다음 `npm run typecheck`
  - 셸: `bash tests/html-sinks.test.sh`
  - E2E: `cd src/back && nice -n 19 mise x -- ./mvnw -q -B -DskipTests package` 뒤 `cd src/front && nice -n 19 npx playwright test <spec>`
- 시험 postgres 는 `TestPostgres`(127.0.0.1)다. 새 시험도 `AuthFixture` 를 쓰고 컨테이너를 직접 만들지 않는다. 시험 HTTP 는 `127.0.0.1` 로 보낸다.
- 불안정 시험(`MediaApiTest`·`InstallApiTest`·`SignupLimitTest`·프런트 `MePage.test` 초점 시험)은 고치지 않는다. 실패하면 그 클래스만 한 번 다시 돌리고 결과를 적는다.
- 오류는 Problem Details 다. 422 는 `errors{칸: 문구}` 이고(평평한 맵), `detail` 은 코드 상수다. JSON 은 snake_case 다.
- `operation_logs` 는 지울 수 없다. 행 단언은 새 계정으로, 증분으로 한다. 기록기를 부르는 처리기에는 `@Transactional` 을 달지 않는다. 쓰기는 `TransactionTemplate` 안에서 하고, 기록은 커밋 뒤에 남긴다.
- **시험이 만든 게시판·글·댓글·트리거·설정 행은 그 시험의 `finally` 에서 되돌린다.** 게시판을 지우면 글·댓글은 CASCADE 로 간다. 예외는 `BoardReadMatrixTest`·`ReauthTargetsTest` 의 `@BeforeAll` 고정 데이터다.
- **API 모양을 바꾸는 커밋은 그 커밋 안에서 맞춘다.** `OpenApiFileTest` 를 고쳐 돌린 뒤 `cd src/front && npm run gen:api` 로 `openapi.json`·`schema.d.ts` 를 다시 만든다.
- **질의 수 시험은 `like` 로 고른 문장만 센다.** 조회수 모아 쓰기·세션 정리 문장이 섞이므로 전체 문장 수는 세지 않는다.
- 작업 파일(빌드 출력·grep 결과)은 저장소 밖 스크래치에 두고, 끝나면 지운다.
- 커밋
  - 메시지는 `댓글 N: …`(한국어)다. 커밋 전에 `bash scripts/check-public.sh <바뀐 파일>` 이 exit 0 이어야 한다. push 하지 않는다.
  - 트레일러는 실행 세션 지시가 우선한다. 지시가 없으면 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>` 를 단다.

2-D 에서 정한 것
- 경로(스펙 5.3 + 해석 3)

  | 메서드·경로 | 표시 | 성공 | 404 몸 `detail` |
  |---|---|---|---|
  | `GET /api/boards/{slug}/posts/{id}/comments` | `@PublicApi @BoardScope({POST_READ, POST_READ_SECRET})` | 200 `{items}` | 「글을 찾을 수 없습니다」 |
  | `POST /api/boards/{slug}/posts/{id}/comments` | `@SignedIn @BoardScope({POST_READ, POST_READ_SECRET, COMMENT_WRITE})` | 201 `{id}` | 「글을 찾을 수 없습니다」 |
  | `POST /api/comments/{id}` | `@SignedIn @BoardScope({POST_READ, POST_READ_SECRET})` | 204 | 「댓글을 찾을 수 없습니다」 |
  | `POST /api/comments/{id}/delete` | 같음 | 204 | 「댓글을 찾을 수 없습니다」 |
  | `GET /api/admin/comments?board=&before=` | `@RequiresPermission(ADMIN_ACCESS) @BoardScope({COMMENT_MODERATE, POST_READ_SECRET})` | 200 `{boards, items, next}` | — |
  | `POST /api/admin/comments/delete` | `@RequiresPermission(ADMIN_ACCESS) @BoardScope({COMMENT_MODERATE, POST_READ_SECRET, POST_READ})` | 204 | 「댓글을 찾을 수 없습니다」 |
  | `POST /api/admin/comments/{id}` | 같음 | 204 | 「댓글을 찾을 수 없습니다」 |

- 응답·요청 칸(snake_case, 정확히 이것만)
  - 댓글 항목: `id, parent_id, author_name, body, created_at, updated_at, deleted, can` — `can` 은 `{edit}`
  - 작성 요청: `body, parent_id`. 본인 수정·A-308 수정 요청: `body`
  - A-308 목록: `boards[{id, name}]`, `items[{id, post_id, post_title, author_name, body, created_at, deleted}]`, `next`(UUID 또는 null)
  - A-308 삭제 요청: `ids`
  - 정의 API: `slug, name, skin, per_page, allow_secret, allow_comments, fields, can` — `can` 은 `{write, comment}`
  - 글 목록 항목: 2-C 의 여덟 + `comment_count`
  - A-305 상세: 2-B 의 칸 + `allow_comments`(`allow_secret` 뒤). 만들기·수정 요청: + `allow_comments`
- 고정 문구(서버)
  - 403: 관문 `Unverified.MESSAGE`. A-308 은 「권한이 없습니다」(첫 줄의 `anyBoard` 와 ⓑ)
  - 409: 「댓글을 받지 않는 게시판입니다」(스펙), 「삭제된 댓글은 고칠 수 없습니다」(스펙)
  - 422
    - `errors.body`: 「필수입니다」, 「쓸 수 없는 문자가 있습니다」, 「2,000자 이하」
    - `errors.parent_id`: 「답글을 달 수 없는 댓글입니다」(스펙)
    - `errors.ids`: 「댓글을 1~100개 고르세요」
- 작업 로그(스펙 1.8)
  - `Action.COMMENT_DELETE("comment.delete", "comment")`: `target_id` 는 댓글 id, summary 는 글 id 다.
  - `Action.COMMENT_DENIED("comment.denied", "comment")`: `target_id` 는 댓글 id, summary 는 `delete scope` 또는 `update scope` 다.
  - 본문은 남기지 않는다. 본인 쓰기와 A-308 수정 성공은 남기지 않는다.
- WARN 집합(스펙 1.5): Task 1 뒤 {`comment.moderate`, `post.moderate`}(정의 API 가 `COMMENT_WRITE` 를 쓴다), Task 4 뒤 {`post.moderate`}(P2D-10).
- 2-D 가 **하지 않는 것**
  - 댓글 쪽 나누기(스펙 11절 `ponytail:`)
  - 댓글 작성 속도 제한(BQ8 (가) — 제한기를 두지 않으니 변이도 없다)
  - 스팸 가드(FR-216, Phase 6), 수정 이력
  - 게시판 삭제 확인의 댓글 수(스펙에 없다 — 글 수만 보인다)
  - 측정

## 스펙 해석(스펙이 침묵하거나 코드와 갈리는 곳 — 「Ruling 후보」는 사용자 확인 전)

1. **바뀌는 기존 시험**(스펙 변경이며 단언 완화가 아니다). 결정 문서 「바뀐 기존 시험」에 옮긴다.

   | 시험 | 자리 | 바꿈 | Task |
   |---|---|---|---|
   | `MigrationTest` | :75·:272 | 판 목록·마지막 판에 `"16"` | 1 |
   | `admin/SystemApiTest` | :61 | 판 목록에 `"16"` | 1 |
   | `board/BoardsApiTest` | :378 | 상세 칸에 `allow_comments`(`allow_secret` 뒤) | 1 |
   | `LauncherTest` | :69 | WARN 집합. Task 1 에서 둘, Task 4 에서 하나 | 1·4 |
   | `board/PostsApiTest` | 정확한 칸 목록 둘 | 정의 칸에 `allow_comments`(`allow_secret` 뒤), 목록 항목 칸에 `comment_count`(끝) | 1·2 |
   | `OpenApiFileTest` | :69 경로 목록, 스키마 단언 | 경로 여섯(정렬 자리). `PublicBoard`·`BoardCan`·`PostItem`·`BoardDetail` 칸 | 1·2·3·4 |
   | `board/BoardReadMatrixTest` | `PATHS`·`WRITE_PATHS`·`OTHER_SLUG`·클래스 집합, 고정 데이터 | 해석 18·19, Task 2~4 | 1~4 |
   | `board/Expect` | `grants()` | 행 둘(해석 18) | 1 |
   | `auth/ReauthTargetsTest` | `NOT_TARGETS`·`Ids`·`@BeforeAll`·`call()` | A-308 POST 둘, 고정 댓글 둘 | 4 |
   | `AdminLayout.test` | :139 | 메뉴 링크 10 → 11 | 7 |
   | `BoardEditPage.test` | :80·:122·:156 | 보낸 본문에 `allow_comments` | 7 |
   | `PostView.test` | 소스 대조 시험 | `Comments.tsx` 도 같은 금지 import 를 본다 | 6 |

   - 이 표에 없는 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.
   - `PostView.test`·`BoardListPage.test`·E2E `boards.spec`·`fields.spec` 의 모의에는 댓글 경로가 없다. 댓글 요청은 404 나 실패를 받는다. `Comments` 는 404 면 아무것도 그리지 않고, 실패면 고정 문구 한 줄만 그린다. 응답에 `can.comment`·`allow_comments`·`comment_count` 가 없어도 깨지지 않는다(`?? false`·`?? 0`). 그래서 기존 단언은 그대로 지난다.
2. **2-C 최종 검토 M-1 정정**: `BoardFieldsController.errors` 의 타입 검사를 `in.type() == null || !TYPES.contains(in.type())` 로 바꾼다. 문구는 기존 「알 수 없는 타입입니다」 그대로다(같은 칸, 화면은 늘 보낸다). 다른 갈래(`"select".equals(in.type())`)는 이미 null 에 안전하다. 되돌리는 비용: 한 줄.
3. **`@BoardScope` 값은 처리기 질의가 `canOn` 으로 보는 키 전부다**(스펙 1.5 규칙). 스펙 5.3 표와 다르게 둘을 더한다.
   - 작성은 `READABLE`(읽기·비밀)을 지나므로 `{POST_READ, POST_READ_SECRET, COMMENT_WRITE}` 다(2-B 글 작성 `{POST_READ, POST_WRITE}` 와 같은 꼴).
   - A-308 동작은 ⓑ/ⓒ 를 가르려고 공개 모드 술어를 보므로 `POST_READ` 를 더한다.
   - 동작은 바뀌지 않는다(GuardCheck 의 셈과 대조 시험만). 스펙 5.3 표 문장을 Task 8 에서 고친다.
4. **술어 조각 — 같은 술어를 글자 그대로 다시 쓴다**(스펙 1.2, R2-2)
   - `readable(String boardWhere)` 는 `bd` CTE 를 만든다(칸 `id, per_page, allow_secret, allow_comments, read_secret`). `READABLE = readable("b.slug = ?")` 다.
   - 댓글 id 경로(본인 수정·삭제)는 `readable("b.id = (SELECT p.board_id FROM comments c JOIN posts p ON p.id = c.post_id WHERE c.id = ?)")` 다. 그래서 `postVisible("p")` 를 바꾸지 않고 쓴다. 주소에 슬러그가 없으니 묶음은 댓글 → 글 → 게시판의 FK 그대로다.
   - A-308 목록은 여러 게시판을 걸친다. 스펙 1.2 대로 게시판 CTE 를 먼저 만든다: `moderatable(m)` = `mb(id, name, read_secret)` 이고, 조건은 `canOn(m, b.id)` 다. `boards` 응답 칸도 같은 CTE 에서 읽는다(검토 반영 5). 비밀 조건은 `secretOk("p", "mb.read_secret")` 이고 상태는 거르지 않는다.
   - A-308 동작은 대상(≤100행)마다 판정한다.
     - `postModeratable(COMMENT_MODERATE, "p", "p.board_id")` 는 스펙 1.2 ②다.
     - `postVisibleOn("p", "p.board_id")` 는 ①을 CTE 없이 쓴 것이다: `canOn(POST_READ)` ∧ 발행 ∧ 비밀 조건.
   - `postVisible(p)` 는 `p.status = 'published' AND secretOk(p, "bd.read_secret")` 로 다시 쓴다. 글자는 같은 뜻이다(2-B·2-C 시험이 지킨다).
   - 되돌리는 비용: `BoardAccess` 안.
5. **404 몸**
   - 댓글 목록·작성의 404 는 글 404 와 같은 몸 「글을 찾을 수 없습니다」(`PostsController.NOT_FOUND`)다. 못 읽는 글·없는 글·쓸 수 없는 글·다른 슬러그를 가르지 않는다(원문 19 P-208 「같은 응답」).
   - 본인 수정·삭제와 A-308 의 404 는 「댓글을 찾을 수 없습니다」다.
6. **본문 규칙 `CommentsController.bodyError(String raw)`**(스펙 5.4. `SiteName.error` 는 줄바꿈을 막아서 쓸 수 없다)
   - 앞뒤는 `SiteName.strip` 으로 떼고, 저장도 뗀 값이다.
   - `[\p{Z}\p{C}]*` 뿐이면 「필수입니다」다(줄바꿈·영폭 공백만 있는 본문 포함). `null` 도 같다 — 2-B 「칸이 빠지면 그대로」는 칸이 여럿인 수정의 규칙이고, 댓글은 본문 하나라 빠지면 422 다.
   - `\t`·`\n`·`\r` 을 뺀 `\p{Cc}` 와 짝 없는 서로게이트 `\p{Cs}` 는 「쓸 수 없는 문자가 있습니다」다. NUL 은 text 가 받지 않아 500 이 된다(`SiteName` 의 NUL 사고). 서로게이트는 2-C 교훈이다.
   - 길이는 **코드 포인트**(`codePointCount`)로 2,000 이하다. DB CHECK `length(body)` 와 같은 단위다. 그래서 Java 가 받은 값이 DB 에서 500 이 되지 않고, DB 가 받을 값을 Java 가 막지 않는다. 화면 `<textarea>` 에는 `maxLength` 를 두지 않는다(브라우저는 UTF-16 으로 세서 이모지 경계가 갈린다). 판정은 서버 422 다.
   - 되돌리는 비용: 함수 하나.
7. **작성 판정 순서와 문장**(스펙 1.10·5.4)
   - 차례: 형식 틀린 슬러그 404 → `WRITABLE` 0행 404 → 관문 403 → `allow_comments` 거짓 409 → `bodyError` 422 → INSERT.
     - `WRITABLE` 은 `HEAD` 위에 `SELECT bd.allow_comments FROM posts p JOIN bd ON bd.id = p.board_id … WHERE p.id = ? AND postVisible(p) AND canOn(COMMENT_WRITE, "bd.id")` 다. 판정은 글의 게시판이다(주소 묶음).
   - INSERT 는 `INSERT INTO comments (post_id, parent_id, author_id, body) SELECT ?, ?, ?, ? WHERE <parent 가 없거나 EXISTS(같은 글 ∧ 최상위 ∧ 툼스톤 아님)> RETURNING id` 한 문장이다. `posts` 를 잇지 않는다(post_id 는 바인드). 그래서 0행은 「부모가 틀렸다」뿐이다 → 422 `errors.parent_id`.
   - **23503 은 FK 이름으로 가른다**(스펙은 「같은 422」 하나만 적었다). V16 이 FK 에 이름을 단다.
     - `comments_parent_fk` 면 422 `errors.parent_id` 다 — 부모가 그사이 지워졌다(A-308 잠금, P2D-13).
     - `comments_post_fk` 면 404 「글을 찾을 수 없습니다」다 — 글이 그사이 지워졌다. 2-B 해석 13·2-A2 M-5 의 「이름을 보지 않는 23503」을 되풀이하지 않는다.
     - 그 밖(`author_id` — 탈퇴는 Phase 3)은 500 그대로다.
     - 판별은 `CustomFields.violates` 와 같은 꼴의 SQLState·제약 이름 검사이고, `CommentsController` 안의 private 함수다.
   - `WRITABLE` 과 INSERT 사이에 글이 숨겨지는 경쟁은 받아들인다(2-B M-2 와 같은 창). 클래스 주석 `ponytail:` 한 줄을 단다.
8. **목록 문장**(스펙 5.4, P2D-8 「한 질의」)
   - `HEAD` 위에서 `FROM posts p JOIN bd … LEFT JOIN comments c ON c.post_id = p.id LEFT JOIN comments pc ON pc.id = c.parent_id LEFT JOIN users u ON u.id = c.author_id WHERE p.id = ? AND postVisible(p)` 다.
     - `ORDER BY COALESCE(pc.created_at, c.created_at), COALESCE(pc.id, c.id), c.parent_id IS NOT NULL, c.created_at, c.id` — 최상위 작성 순, 답글은 부모 아래 작성 순이다.
     - 0행이면 404 이고, `c.id` 가 NULL 인 한 행이면 빈 목록이다.
   - 툼스톤은 `author_name` NULL 이다(`CASE WHEN c.deleted_at IS NULL THEN NULLIF(u.display_name, '') END`). `body` 는 DB 가 `''` 다.
   - `can.edit` = `c.author_id = a.uid AND c.deleted_at IS NULL` 이다. 이메일은 읽지 않는다(BQ25).
9. **본인 삭제**(스펙 5.4·S-15)
   - `DELETE … WHERE <OWN>` 을 먼저 한다. 23503(`comments_parent_fk` — 자식이 있다)이면 같은 WHERE 로 `UPDATE … SET deleted_at = now(), body = ''` 한다. 둘 다 0행이면 404 다.
   - `OWN` = `c.id = ? AND c.author_id = a.uid AND c.deleted_at IS NULL AND postVisible(p)` 이다. 그래서 숨긴 글·못 읽게 된 게시판의 자기 댓글은 404 다(S-3).
   - **P2D-2 의 「DELETE 직전에 끼운 답글」은 시험 전용 트리거로 만든다.** 스펙은 「처리 함수 직접 호출」이라 적었지만, DELETE 먼저인 구현에는 확인과 지우기 사이에 끼울 틈이 없다.
     - 트리거: `BEFORE DELETE ON comments FOR EACH ROW`. 본문이 `'경쟁'` 인 행이면 그 행의 답글을 INSERT 한다. 그러면 바깥 DELETE 의 NO ACTION 검사가 23503 이다(추정 — 시험이 확인한다).
     - 「먼저 EXISTS 로 보고 지우기(23503 처리 없음)」 변이는 이 시험에서 500 으로 Red 다.
     - P2A-14 처럼 `finally` 에서 트리거·함수를 지운다.
     - **대체 길**: 트리거가 23503 이 아니라 SQLSTATE `27000`(「tuple to be deleted was already modified by an operation triggered by the current command」) 등을 내면 시험 방법이 안 되는 것이다. 스펙을 뒤집는 일이 아니므로 멈추지 않는다.
       - 증거는 「미리 넣은 답글이 있으면 툼스톤」 시험(P2D_2 첫 시험)으로 둔다.
       - 경쟁 주입이 안 됐다는 사실과 SQLSTATE 를 결과 절에 적는다.
       - Task 8 에서 스펙 P2D-2 문장(「처리 함수 직접 호출」)을 고친다.
10. **Ruling 후보 — 자식 없는 툼스톤이 남는다**
    - 본인 삭제로 툼스톤의 마지막 답글을 지워도 툼스톤은 남는다. S-33 은 A-308 의 같은 요청만 다룬다.
    - 목록에 「삭제된 댓글입니다」 한 줄이 답글 없이 보인다. 코드를 더하지 않는 가장 작은 쪽이다.
    - 되돌리는 비용: 본인 삭제 뒤 부모가 자식 없는 툼스톤이면 DELETE 하는 문장 하나.
11. **Ruling 후보 — A-308 커서**
    - `before` 는 앞 쪽 마지막 댓글의 id(UUID)다. 조건은 `(c.created_at, c.id) < (SELECT created_at, id FROM comments WHERE id = ?)` 이다.
    - `LIMIT 101` 로 읽는다. 101행이면 `next` = 100번째 id 이고, 아니면 null 이다.
    - UUID 꼴이 아니면 기존 관례대로 400 이다(`ApiErrors`).
    - `ponytail:` 커서 행이 그사이 행 삭제되면 그 쪽은 빈 목록이다(화면은 「처음으로」를 누르면 된다). 잦으면 `(created_at, id)` 두 값을 커서로 싣는다.
    - 「이전」은 화면이 커서를 쌓은 스택이다(해석 22).
    - 정렬 인덱스가 없다(원문 30 의 인덱스 셋 그대로) — `ponytail:` 줄 하나를 단다. Phase 끝 측정에서 본다.
12. **A-308 판정과 기록**(스펙 1.7·S-29)
    - 처리기 첫 줄: `actor.anyBoard()` 에 `COMMENT_MODERATE` 가 없으면 403 「권한이 없습니다」다. 행을 남기지 않는다(원문 19 A-308 「comment.moderate 없음 — 남기지 않음」). 대상에 대해 아무것도 알리지 않는다.
    - `CLASSIFY` 는 `WHERE c.id = ANY(?) ORDER BY c.id` 로 행마다 `(id, post_id, parent_id, deleted, moderatable, visible)` 을 읽는다. 삭제는 끝에 `FOR UPDATE OF c` 를 붙인다(`LOCK`).
    - 판정
      - 없는 id 가 하나라도 있거나, `!moderatable ∧ !visible` 이 하나라도 있으면 404 다.
      - 아니면 `!moderatable` 이 하나라도 있으면 403 이다.
      - 아니면 처리한다. 404 가 403 보다 앞이다.
    - 거절이면 `TransactionTemplate` 이 판정을 돌려주고 롤백한다. 커밋 밖에서 ⓑ·ⓒ 대상마다 `comment.denied` 를 한 행씩 남긴다. 없는 id 는 행이 없다.
    - 통과한 삭제는 커밋 뒤 요청의 id 마다 `comment.delete` 한 행이다. 이미 툼스톤이던 것, 요청자 자신의 댓글도 남긴다 — A-308 은 조정 경로다.
13. **A-308 일괄 삭제 봉투**(스펙 1.10 예외 ②)
    - `ids` 가 null·빈 배열·101개 이상·null 원소·중복이면 422 `errors.ids` 「댓글을 1~100개 고르세요」다. 화면은 중복을 보내지 않는다.
    - 원소가 UUID 꼴이 아니면 Jackson 오류라 400 이다(기존 관례. 스펙 5.3 표는 422 만 적었다).
    - `Set.copyOf` 를 쓰지 않는다(null 원소 NPE — M-1 과 같은 꼴). `new HashSet<>(ids)` 의 크기로 중복을 본다.
    - 일괄 문장(스펙 5.4 1~4): `LOCK` → `DELETE … WHERE id = ANY(?) AND parent_id IS NOT NULL` → `DELETE … c WHERE c.id = ANY(?) AND c.parent_id IS NULL AND NOT EXISTS(자식)` → `UPDATE … SET deleted_at = now(), body = '' WHERE id = ANY(?) AND deleted_at IS NULL`. 마지막 문장에 남는 행은 자식이 있는 최상위뿐이다.
    - `UUID[]` 바인드가 PgJDBC 에서 안 되면 `?::uuid[]` 에 `createArrayOf("uuid", …)` 를 쓴다. 고른 쪽을 결과 절에 적는다.
14. **Ruling 후보 — A-308 목록의 툼스톤 작성자**
    - 공개 목록의 툼스톤은 `author_name` null 이다(스펙). A-308 목록은 툼스톤에도 작성자 이름을 보인다 — 원문 30 「`author_id` 는 유지한다(A-308 의 분쟁 근거)」. 본문은 DB 가 `''` 다.
    - 되돌리는 비용: SELECT 의 CASE 하나.
15. **A-308 수정**(S-31)
    - 차례: 첫 줄 403 → `CLASSIFY`(한 id) → 404/403(해석 12, `update scope`) → 툼스톤 409 → `bodyError` 422 → UPDATE.
    - UPDATE 는 `WHERE c.id = ? AND c.deleted_at IS NULL AND <postModeratable>` 다. 0행(그사이 바뀜)이면 404 다.
    - `body`·`updated_at` 만 바꾼다. 요청 record 는 `body` 하나다(`author_id`·`parent_id` 를 받지 않는다).
16. **A-305 `allow_comments`**(2-B 해석 12 와 같은 규칙)
    - 만들기의 null 은 참이다(DB 기본값, 스펙 5.2). 수정의 null 은 그대로다.
    - 바뀌면 summary 칸 이름에 `allow_comments` 를 더한다(순서 `name,slug,skin,per_page,allow_secret,allow_comments`).
    - 끄면 작성만 막는다(S-14).
17. **정의 API `can.comment`** = `a.uid IS NOT NULL AND canOn(COMMENT_WRITE, "b.id") AND b.allow_comments` 다(스펙 5.4. 익명은 늘 거짓 — S-25 와 같은 이유).
18. **시험 표 고정 데이터 — 걸러지지 않는 판정을 막는 행 둘**(`Expect.grants()`)
    - `anonymous comment.write PUBLIC`: 방문자 키라 R9 를 지나 조각은 익명에게 참이다. 이 행이 없으면 `can.comment` 의 로그인 조건을 빼는 변이가 산다(S-25 행과 같은 이유).
    - `mx_s comment.write PRIVATE`: 이 행이 없으면 `can.comment` 표가 모든 칸에서 `can.write` 표와 같다. 그러면 `COMMENT_WRITE` 를 `POST_WRITE` 로 바꾸는 변이가 산다. 이 행으로 S·비공개 칸이 갈린다.
    - 다른 표(게시판 읽기·공개 모드·조정 모드)는 바뀌지 않는다 — 두 행 모두 `comment.write` 다.
19. **시험 표 — 댓글 열**(스펙 1.6)
    - 고정 글마다 댓글 하나를 둔다. 작성자는 W, 본문 표지는 `'댓글 ' || <게시판> || ' ' || <글 상태>` 다.
    - 지움 상태의 글은 댓글을 넣은 뒤 글을 지워 CASCADE 로 없앤다. 그 id 가 「없는 댓글」이다.
    - `COMMENTS: Map<Board, Map<Post, UUID>>` 로 둔다.
    - A-308 목록의 `boards` 는 id 집합으로 견준다. 고정 게시판의 이름은 모두 「시험」이다.
20. **공개 묶음을 키우지 않는다**(2-B 교훈, `index` 기준 309.40 kB)
    - `Comments.tsx` 는 `PostView` 가 정적으로 가져온다. 그러니 `shared/ui/confirm`·`react-hook-form`·`zod` 를 가져오지 않는다. 입력은 제어 `<textarea>` 와 `useSave` 다(`useSave` 는 `load.tsx` 를 거쳐 이미 `index` 에 있다).
    - 삭제 확인은 lazy `DeleteCommentButton.tsx`(`.catch` 대체 포함 — 2-B M-3)다.
    - 시험: `PostView.test` 의 소스 대조에 `Comments.tsx` 를 더한다.
21. **Ruling 후보 — 공개 댓글 화면의 동작·문구**
    - 답글은 최상위 댓글의 「답글」이 그 자리 아래에 폼을 연다. 원문의 `?reply=` 주소 대신이다(SPA, 자바스크립트 필수).
    - 수정은 그 자리 글상자다. 저장·취소 뒤 초점은 그 댓글(`li`, `tabIndex=-1`)로 간다. 답글 저장·취소 뒤에는 부모 댓글로 간다(P2D-11).
    - 문구
      - 툼스톤 「삭제된 댓글입니다」, 빈 목록 「댓글이 없습니다」
      - 알림 「댓글을 등록했습니다」·「댓글을 고쳤습니다」·「댓글을 지웠습니다」
      - 쓸 수 없을 때 한 줄: `allow_comments` 거짓이면 「댓글을 받지 않는 게시판입니다」, 로그인 전이면 「로그인하면 댓글을 쓸 수 있습니다」+ 링크 「로그인」(`/login?next=<지금 주소>`), 그 밖은 「댓글을 쓸 수 없습니다」
    - 글 목록의 댓글 수는 제목 뒤 「댓글 N」 글자다. 0 이면 없다.
22. **Ruling 후보 — A-308 화면**
    - 메뉴 「댓글 관리」(`comment.moderate` — `/api/me` 의 `can` 은 `anyBoard` 라 C 에게도 보인다)
    - 게시판 고르기(「모든 게시판」 + 응답 `boards`), 줄마다 고르기 칸과 「수정」(툼스톤에는 없음, 「삭제됨」 글자), 「선택 삭제」(확인 대화상자)
    - 「이전」·「다음」은 화면 상태의 커서 스택이다. 새로 고침하면 첫 쪽이다. 게시판을 바꾸면 스택·고름을 비운다.
23. **작업 로그 이름표**(`OplogPage.ACTIONS`): `comment.delete` 「댓글 삭제」, `comment.denied` 「댓글 조정 거절」.
24. **경쟁·교착은 Task 5 가 사실로 바꾼다**(스펙 5.4·13절 「추정」)
    - `pg_locks` 는 행 잠금의 모드를 보이지 않는다. 행 잠금은 튜플 머리에 있고, 기다리는 쪽만 `granted = false` 로 보인다. 그래서 둘로 본다.
      - 모드: `NOWAIT` 충돌 표로 정한다. `FOR NO KEY UPDATE` 는 지나고 `FOR UPDATE` 만 막히면 `FOR KEY SHARE` 다.
      - 표 수준: `pg_locks` 의 `RowShareLock` 으로 FK 검사가 잠그는 SELECT 를 했음을 본다.
    - 기다림은 잠들지 않고 `pg_locks` 의 `NOT granted` 를 돌아 본다. 원시 연결에 `lock_timeout` 을 걸어 버그가 시험을 멈추지 않게 한다.
    - **원시 연결에서 실패한 문장은 그 트랜잭션 전체를 중단시킨다**(다음 문장은 `25P02`). 그래서 실패를 기대하는 탐침(`NOWAIT` 등)은 그 연결의 마지막 문장이거나, 따로 연 셋째 연결에서 보낸다. 잇는 일이 있는 연결에서는 `SAVEPOINT`·`ROLLBACK TO SAVEPOINT` 로 감싼다.
    - DB 의 사실이 스펙 5.4 의 경쟁 모델과 어긋나면(예: FK 검사가 `FOR KEY SHARE` 가 아니어서 기다림이 생기지 않는다) 멈추고 보고한다. HTTP 결과가 500 이면 스펙은 422·201 을 요구하므로, Task 3·4 의 버그로 보고 고친다.
25. **질의 수**(P2D-8, 2-C 가 넘긴 단언 셋 그대로)
    - 목록 한 쪽의 증분
      - `%bd AS MATERIALIZED%` 3
      - 쪽 질의 안의 `%bd AS MATERIALIZED%board_fields%` 1
      - `%bd AS MATERIALIZED%FROM comments%` 1 — `bd` 의 `allow_comments` 는 「FROM comments」를 담지 않는다
    - 댓글 목록 한 번의 증분: `%bd AS MATERIALIZED%` 1, `%bd AS MATERIALIZED%JOIN comments%` 1
    - 둘 다 글·댓글 1개와 30개에서 같고, 익명·로그인 둘로 잰다. 로그인은 `ActorQuery` 1 이 더해진다.
26. **E2E 는 새 spec 하나다**(`e2e/comments.spec.ts`)
    - 게시판은 `adminPost` 로, 회원·글은 SQL 로 만든다(2-B 해석 27 꼴).
    - 댓글·답글·수정·삭제는 화면으로 한다.

## 스펙·결정의 자리 가정 정정(코드에서 확인)

| 가정 | 실제 | 이 계획 |
|---|---|---|
| 5.3 작성 `@BoardScope(COMMENT_WRITE)`, A-308 동작 `(COMMENT_MODERATE, POST_READ_SECRET)` | 1.5 규칙은 「질의가 `canOn` 으로 보는 키 전부」. 작성은 `READABLE`, A-308 동작은 공개 모드 술어도 본다 | 해석 3 |
| 1.2 `postVisible` 하나를 모든 경로가 | `postVisible` 은 `bd.read_secret` 를 쓰고 `READABLE` 은 슬러그에 묶였다. `/api/comments/{id}`·A-308 에는 슬러그가 없다 | 해석 4 — `readable(boardWhere)` |
| 1.2 `postModeratable(m, p, b)` | 아직 없다 | 해석 4 — 2-D 가 만들고 2-E2·2-F 가 쓴다 |
| 5.4 「FK 위반(23503)이면 같은 422」 | 작성 INSERT 의 23503 은 글 FK 와 부모 FK 두 가지다 | 해석 7 — 이름 단 FK 로 가른다 |
| 1.7 「문자열 칸은 `SiteName.error`」, 5.4 「1~2,000자」 | `SiteName` 은 줄바꿈을 막고 UTF-16 으로 센다. DB CHECK 는 코드 포인트 | 해석 6 |
| 5.3 A-308 `before` | 꼴이 없다 | 해석 11(Ruling 후보) |
| 5.3 A-308 삭제 오류 403·404·422 | UUID 가 아닌 원소는 Jackson 400 | 해석 13 |
| 5.6 P2D-2 「처리 함수 직접 호출」 | DELETE 먼저라 끼울 틈이 없다 | 해석 9 — 시험 트리거 |
| 13절 「`pg_locks` 로 확인」 | `pg_locks` 는 행 잠금 모드를 보이지 않는다 | 해석 24 — `NOWAIT` 충돌 표 + 표 수준 잠금 |
| 5.4 교착 경로 | A-308 의 2~4단계는 1단계가 잡은 행만 건드린다. 교착은 1단계(id 순)와 CASCADE(만든 순)가 서로 엇갈려 잠글 때뿐이다(추정) | Task 5 시험 4 |
| 1.6 A-308 목록 `boards` = 조정 가능 게시판 | 고정 게시판 이름이 모두 「시험」 | 해석 19 — id 로 견준다 |
| 2-C 최종 검토 M-1 | `TYPES.contains(null)` NPE | 해석 2 |

## Review Focus

스펙이 함의하지만 완료 기준 시험이 직접 다루지 않는 다섯이다. 각 시험은 소유 Task 에 넣었다.

1. **본문의 경계 입력**: 줄바꿈·영폭 공백·NBSP 만 있는 본문, NUL, 짝 없는 서로게이트, 이모지 2,000개·2,001개. 500 이 되거나 화면과 서버가 다르게 세면 안 된다.
   - → Task 3 「줄바꿈_영폭_공백만은_422_이고_CRLF_와_탭은_그대로_저장」·「NUL_과_짝_없는_서로게이트는_500_이_아니라_422」·「이모지_2000개는_201_2001개는_422」
2. **A-308 봉투**: `{ids:[null]}`, 중복, 0개, 101개. NPE·잘못된 404 가 되면 안 된다.
   - → Task 4 「ids_가_null_원소_중복_0개_101개면_422_이고_UUID_가_아니면_400」
3. **확인과 쓰기 사이에 글이 지워진다.** 404 여야 하고 422·500 이 아니다(해석 7).
   - → Task 3 「확인_뒤_글이_지워지면_작성은_404」 — 시험 트리거 `BEFORE INSERT ON comments` 가 본문이 `'글 지움'` 인 행일 때만 그 글을 지운다. `finally` 에서 지운다.
4. **`?board=` 와 `before` 를 함께 준다.** 다음 쪽도 그 게시판만이다.
   - → Task 4 「목록은_최신순_100행이고_next_로_다음_쪽을_받으며_board_와_함께여도_그_게시판만」
5. **낡은 화면**: 다른 곳에서 지워지거나 숨겨진 댓글을 고쳐 저장한다. 404 의 서버 문구가 보이고 목록을 다시 읽는다.
   - → Task 6 「수정_저장이_404_면_알림이고_목록을_다시_읽는다」

---

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리**
  - `git status` 가 깨끗하다.
  - `git branch --show-current` 는 `feat/phase2d-comments` 다(main `0c75392` 에서 갈라짐, 이 계획 커밋 위). rebase·reset 하지 않는다.
- [ ] **Step 2: 번호·의존성**
  - `ls src/back/src/main/resources/db/migration` 의 마지막이 `V15__board_fields.sql` 이다.
  - `git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 가 이 PR 동안 비어 있어야 한다.
- [ ] **Step 3: 기준선 빌드**
  - `cd src/front && nice -n 19 npm run build` 의 `index-*.js`·`AdminGate-*.js`·`confirm-*.js` kB 와 「larger than 500 kB」 줄 수를 스크래치에 적는다.
  - `dist/` 는 지운다.

---

## 백엔드 — 묶음 A1(Task 1~3)·A2(Task 4~5)

### Task 1: M-1 정정·V16·A-305 `allow_comments`·정의 API `allow_comments`·`can.comment` (스펙 5.2, 5.3 정의·A-305, P2D-2 DB 부분·P2D-5 정의 부분, 해석 2·16·17·18)

**Files:**
- Create: `src/back/src/main/resources/db/migration/V16__comments.sql`
- Modify
  - `board/BoardFieldsController.java`(해석 2)
  - `board/BoardsController.java` — `allow_comments`(해석 16)
  - `board/BoardController.java` — `BOARD` 칸 둘, `PublicBoard`·`BoardCan`, `@BoardScope` 에 `COMMENT_WRITE`
- 시험
  - Modify: `MigrationTest`, `admin/SystemApiTest`, `board/BoardFieldsApiTest`, `board/BoardsApiTest`, `board/PostsApiTest`, `board/Expect`, `board/BoardReadMatrixTest`, `LauncherTest`, `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Produces
  - V16(원문 30 「comments」 + 스펙 5.2. 이름은 해석 7·9 가 Java 에서 쓴다)
    ```sql
    ALTER TABLE boards ADD COLUMN allow_comments boolean NOT NULL DEFAULT true;
    CREATE TABLE comments (
        id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
        post_id uuid NOT NULL CONSTRAINT comments_post_fk REFERENCES posts(id) ON DELETE CASCADE,
        parent_id uuid CONSTRAINT comments_parent_fk REFERENCES comments(id),          -- NO ACTION(원문 30 3-1)
        author_id uuid REFERENCES users(id) ON DELETE SET NULL,
        body text NOT NULL CHECK (length(body) <= 2000),
        deleted_at timestamptz,
        created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now(),
        CHECK (parent_id IS NULL OR parent_id <> id),
        CHECK (deleted_at IS NULL OR body = ''));
    -- 인덱스 셋은 원문 30 그대로: (post_id, created_at), (parent_id) WHERE parent_id IS NOT NULL, (author_id)
    ```
    - 머리 주석은 세 가지를 적는다. `parent_id` 가 NO ACTION 인 까닭(글 CASCADE 가 한 문장에서 부모·자식을 지운다), 깊이는 DB 가 아니라 작성 문장이 막는다는 것, 툼스톤은 `body=''` 를 DB 가 강제한다는 것이다.
  - `BoardController.BoardCan(boolean write, boolean comment)`, `PublicBoard(…, boolean allowSecret, boolean allowComments, List<PublicField> fields, BoardCan can)`
  - `BoardsController`
    - `BoardDetail` 은 `allowSecret` 뒤에 `boolean allowComments` 를 둔다.
    - `CreateBoard`·`BoardInput` 은 끝에 `Boolean allowComments` 를 둔다.
    - 수정 UPDATE 는 `allow_comments = COALESCE(?::boolean, o.allow_comments)` 이고, RETURNING 에 옛 값을 싣는다(`allow_secret` 꼴).
  - `Expect`
    - `grants()` 에 해석 18 의 두 행을 더한다.
    - `static boolean canComment(Who w, Board b)` = `w != N && w != I && canOn(w, "comment.write", b)`(고정 게시판은 모두 `allow_comments` 참)

- [ ] **Step 1: 실패하는 시험**
  - `BoardFieldsApiTest` 「type_이_빠지거나_null_이면_만들기_수정_모두_422_errors_type_이고_행이_그대로」(해석 2) — 만들기의 칸 없음·`"type": null`, 수정의 `null`. 수정 전에는 500 이다.
  - `MigrationTest`
    - :75·:272 에 `"16"`, `SystemApiTest:61` 에 `"16"` 을 넣는다.
    - 「P2D_2_자식_있는_댓글의_DELETE_는_23503_이고_글_DELETE_는_부모와_자식을_한_문장에서_지운다」 — SQL 로 글·부모·답글을 넣는다.
      - 부모 DELETE → SQLState `23503`, 제약 이름 `comments_parent_fk`
      - 글 DELETE → 1행, `comments` 0행
    - 「댓글_CHECK_셋은_23514」 — 2,001자, 툼스톤에 본문 `'x'`, 자기 자신을 부모로.
    - 「boards_allow_comments_는_기본_참」
  - `BoardsApiTest`
    - :378 상세 칸에 `allow_comments` 를 넣는다.
    - 「댓글_허용은_만들기에서_기본_참이고_수정에서_빠지면_그대로_바뀌면_요약에_allow_comments」 — 기존 「비밀글_허용은…」 꼴이다.
  - `PostsApiTest`
    - 정의 정확한 칸 목록에 `allow_comments` 를 넣는다.
    - 「P2D_5_allow_comments_끔이면_정의의_allow_comments_와_can_comment_가_거짓이고_로그인한_쓸_수_있는_회원도_거짓」 — 켬이면 참, 익명은 켬에도 거짓.
  - `BoardReadMatrixTest`
    - `CAN_COMMENT` 손 표를 둔다. 열은 COLS: PUBLIC `"×○○○○○○○○"`, MEMBERS `"×○○○○○○○○"`, PRIVATE `"××××○×○○○"`, NONE `"××××××○○○"`, MISSING `"×××××××××"`.
    - 「판정_함수가_손으로_쓴_can_comment_표와_같다」
    - 「정의_API_는…」 에 200 칸의 `can.comment == Expect.canComment(w, b)` 를 더한다.
  - `LauncherTest`: `containsExactlyInAnyOrder("comment.moderate", "post.moderate")`
  - `OpenApiFileTest`: `PublicBoard` 칸에 `allow_comments`, `BoardCan` 칸에 `comment`, `BoardDetail` 칸에 `allow_comments`(단언이 있는 것만)
- [ ] **Step 2: Red** — `-Dtest='BoardFieldsApiTest,MigrationTest,SystemApiTest,BoardsApiTest,PostsApiTest,BoardReadMatrixTest,LauncherTest'`. Expected 다섯 가지:
  - type null 이 500 이다.
  - 판 16 이 없다.
  - `allow_comments` 칸이 없다.
  - `CAN_COMMENT` 시험이 `canComment` 없음으로 컴파일 실패한다.
  - WARN 이 셋이다.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `OpenApiFileTest`, `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩, 되돌린다)
  - M-1 null 검사 빼기 → 500 Red
  - `can_comment` 에서 `a.uid IS NOT NULL` 빼기 → `CAN_COMMENT` PUBLIC·N 칸 Red(해석 18 첫 행 덕분)
  - `COMMENT_WRITE` → `POST_WRITE` → S·PRIVATE 칸 Red(둘째 행 덕분)
  - `AND b.allow_comments` 빼기 → P2D_5 Red
  - 수정의 `COALESCE` 빼기(null 이 거짓) → 「…빠지면_그대로…」 Red
- [ ] **Step 5: 커밋** `댓글 1: V16 comments(이름 단 FK·CHECK)·allow_comments, A-305 댓글 받기, 정의 API allow_comments·can.comment, 2-C M-1 type null 422`

### Task 2: 공개 읽기 — 댓글 목록, 글 목록 `comment_count`, 시험 표 댓글 열 (스펙 5.3 목록·5.4 목록·댓글 수, P2D-8·P2D-9 댓글 목록, 해석 4·5·8·19·25)

**Files:**
- Create: `src/back/src/main/java/dev/ondolithj/board/CommentsController.java`
- Modify
  - `auth/BoardAccess.java` — `readable(String boardWhere)`, `bd` 에 `allow_comments`
  - `board/PostsController.java` — `Sort` 의 바깥 SELECT 에 `comment_count`, `PostItem`
- 시험
  - Create `board/CommentsApiTest.java`
  - Modify `board/PostsApiTest`(목록 칸 + P2D_8), `board/BoardReadMatrixTest`(해석 19), `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: V16(Task 1), `BoardAccess.ACTOR`·`binds`·`postVisible`, `BoardController.badSlug`, `PostsController.NOT_FOUND`
- Produces
  - `BoardAccess.readable(String boardWhere): String` — `READABLE = readable("b.slug = ?")`. 다른 글자는 그대로다.
  - `PostsController.PostItem` 은 끝에 `long commentCount` 를 둔다. 값은 `(SELECT count(*) FROM comments c WHERE c.post_id = p.id AND c.deleted_at IS NULL)` 이다(툼스톤 제외, 스펙 5.4).
  - 패키지 전용 `@RestController class CommentsController`
    - `static final String NOT_FOUND = "댓글을 찾을 수 없습니다"`
    - 레코드
      - `CommentCan(boolean edit)`
      - `CommentItem(UUID id, @Schema(nullable = true) UUID parentId, @Schema(nullable = true) String authorName, String body, Instant createdAt, Instant updatedAt, boolean deleted, CommentCan can)`
      - `CommentList(List<CommentItem> items)`
    - `GET /api/boards/{slug}/posts/{id}/comments` — 해석 8 의 문장 하나다. 형식 틀린 슬러그는 DB 에 가지 않고 404 다. 조회수를 세지 않는다.
  - `BoardReadMatrixTest`
    - `COMMENTS`(해석 19)를 둔다.
    - `PATHS`·`OTHER_SLUG` 에 `GET /api/boards/{slug}/posts/{id}/comments` 를 넣는다.
    - 클래스 집합에 `CommentsController` 를 넣는다.

- [ ] **Step 1: 실패하는 시험**
  - `BoardReadMatrixTest`
    - 「댓글_목록은_요청자_열_모두에서_판정_함수와_같고_404_몸은_글과_같다」 — `Who.values()` × `POSTS` 의 게시판 × 글 상태 넷
      - 200 ⇔ `Expect.publicPost` 다.
      - 200 이면 항목 id 집합이 정확히 `{COMMENTS[b][p]}` 이고, 본문이 그 표지다.
      - 404 면 `noPost(r)` 가 없는 글의 몸과 같다.
    - 「다른_슬러그로_부른_댓글_목록은_모든_칸_404」 — 단건과 같은 슬러그 고르기
    - 「옮긴_글의_옛_슬러그는…」 에 댓글 목록 옛 슬러그 404 를 더한다.
    - 「목록은…」 에 200 항목마다 `comment_count == 1` 을 더한다.
  - `CommentsApiTest`(SQL 로 공개 프리셋 게시판·글·댓글을 넣는다)
    - 「댓글_목록은_최상위_작성_순_답글은_부모_아래_작성_순이고_툼스톤은_빈_본문과_이름_null」
      - 최상위 A·B, A 의 답글 a1·a2, B 의 답글 b1, 툼스톤 C(답글 c1)
      - 순서는 `A a1 a2 B b1 C c1` 이다. C 는 `deleted: true`·`body: ""`·`author_name: null` 이다.
    - 「can_edit_은_자기_살아_있는_댓글만」
    - 「표시_이름이_빈_작성자는_null_이고_응답에_이메일이_없다」(BQ25)
    - 「글은_있고_댓글이_없으면_빈_목록」
    - 「P2D_5_allow_comments_를_꺼도_기존_댓글_목록은_200」
    - 「항목_칸이_정확하다」 — 해석의 댓글 항목 여덟
  - `PostsApiTest`
    - 목록 항목 정확한 칸 목록에 `comment_count` 를 넣는다.
    - 「P2D_8_댓글_수_열을_더해도_목록_질의_수가_같고_댓글_목록은_댓글_수와_무관하게_한_문장이다_익명과_로그인_둘_다」 — 해석 25 의 증분. 글 1개·30개, 댓글 1개·30개(툼스톤 섞임)
    - 「목록의_comment_count_는_툼스톤을_세지_않는다」
  - `OpenApiFileTest`: 경로 `/api/boards/{slug}/posts/{id}/comments`, `CommentItem` 칸(`parent_id`·`author_name` nullable), `PostItem` 칸에 `comment_count`
- [ ] **Step 2: Red** — `-Dtest='CommentsApiTest,PostsApiTest,BoardReadMatrixTest'`. Expected: 경로 없음 404·칸 없음·대조 시험의 경로 집합 불일치.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `OpenApiFileTest`, `gen:api`·`typecheck`. Expected: 실패 0. 2-B·2-C 의 질의 수 단언(P2B_1·P2C_8)이 바뀌지 않고 지난다.
- [ ] **Step 4: 변이**(하나씩)
  - 목록 문장에서 `postVisible(p)` 빼기 → 시험 표 숨김·비밀 칸 Red
  - `JOIN bd ON bd.id = p.board_id` → `CROSS JOIN bd` → 다른 슬러그 Red
  - 툼스톤 `author_name` 의 CASE 빼기 → 「…이름_null」 Red
  - `can_edit` 에서 `deleted_at IS NULL` 빼기 → Red
  - `comment_count` 에서 `deleted_at IS NULL` 빼기 → 「…툼스톤을_세지_않는다」 Red
  - 댓글 목록을 「글 확인 문장 + 댓글 문장」 둘로 나누기 → P2D_8 Red
- [ ] **Step 5: 커밋** `댓글 2: 댓글 목록(공개 모드·주소 묶음 한 문장), 글 목록 comment_count, 읽기 시험 표 댓글 열·다른 슬러그`

### Task 3: 공개 쓰기 — 작성·본인 수정·본인 삭제 (스펙 5.3 쓰기 셋, 5.4 작성·수정·삭제, P2D-1·2·5·6·7, 해석 5·6·7·9, Review Focus 1·3)

**Files:**
- Modify: `board/CommentsController.java`
- 시험: `board/CommentsApiTest`, `board/BoardReadMatrixTest`(`WRITE_PATHS`·`OTHER_SLUG`), `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: `BoardAccess.readable`(Task 2), `Unverified.blocks`·`MESSAGE`, `SiteName.strip`
- Produces(`CommentsController` 에 더한다)
  - `static final int BODY_MAX = 2000`
  - `static Optional<String> bodyError(String raw)` — 해석 6. Task 4 가 쓴다.
  - 레코드: `CommentInput(String body, UUID parentId)`, `CommentBody(String body)`(Task 4 가 쓴다), `CommentCreated(UUID id)`
  - `POST /api/boards/{slug}/posts/{id}/comments` → 201. 차례와 문장은 해석 7 이다.
  - 댓글 id 경로는 `ACTOR + readable("b.id = (SELECT p.board_id FROM comments c JOIN posts p ON p.id = c.post_id WHERE c.id = ?)")` 위에 `OWN`(해석 9)이다. 바인드는 `binds(actor, id, …, id)` 다.
  - `POST /api/comments/{id}` → 204. 존재 확인(`OWN`) 404 → `bodyError` 422 → UPDATE(`body`·`updated_at`, 같은 `OWN`) 0행 404. 관문은 부르지 않는다(BQ26 — 작성만).
  - `POST /api/comments/{id}/delete` → 204(해석 9)
  - `BoardReadMatrixTest`
    - `WRITE_PATHS` 에 셋을 넣는다. 값은 모두 `"CommentsApiTest"` 다.
    - `OTHER_SLUG` 에 `POST /api/boards/{slug}/posts/{id}/comments` 를 넣는다.

- [ ] **Step 1: 실패하는 시험** — `CommentsApiTest`(인증 필수 켜기·끄기는 `PostsApiTest` 「P2B_6_…」 꼴)
  - 「P2D_1_parent_id_가_다른_글의_댓글_답글_툼스톤_없는_id_면_같은_422」 — 넷 모두 `errors.parent_id` 「답글을 달 수 없는 댓글입니다」, 몸이 같고(`instance` 를 빼고) 행이 늘지 않는다. 같은 글의 살아 있는 최상위에는 201 이다.
  - 「P2D_2_자식_있는_댓글의_본인_삭제는_툼스톤_자식_없으면_행_삭제」 — 툼스톤은 `body=''`, `deleted_at` 있음, `author_id` 그대로다. 목록에서 툼스톤 아래 답글이 그대로다.
  - 「P2D_2_DELETE_직전에_끼운_답글도_500_이_아니라_툼스톤」(해석 9, 시험 트리거)
  - 「P2D_5_allow_comments_끔은_작성_409_이고_미인증은_409_가_아니라_관문_403」 — 409 몸은 「댓글을 받지 않는 게시판입니다」다. 끈 게시판의 본인 수정·삭제는 그대로 된다(S-14 — 작성만 막는다).
  - 「P2D_6_미인증_작성_403_익명_401_2001자_공백만_NUL_422」 — 2,000자는 201 이다. 미인증 계정의 본인 수정은 204 다(관문 밖).
  - 「P2D_7_남의_댓글_숨긴_글_못_읽게_된_게시판의_자기_댓글_수정_삭제는_404이고_행이_그대로」 — 못 읽게 된 게시판은 SQL 로 `anonymous`·`member` 부여를 지운다.
  - 「P2D_7_다른_슬러그_옮긴_글의_옛_슬러그로_보낸_작성은_404이고_행이_없다」 — superuser 도 같다.
  - 「판정_순서는_404_관문_409_422_이고_쓸_수_없는_글은_미인증에게도_틀린_본문에도_404」
    - `comment.write` 없는 게시판(SQL 부여: 읽기만)에서 미인증 + 빈 본문 → 404
    - 숨긴 글·읽을 수 없는 비밀글도 404
    - 끈 게시판 + 미인증 → 403
    - 끈 게시판 + 인증 + 빈 본문 → 409
  - 「툼스톤의_본인_수정_삭제는_404」
  - 「작성_본문의_post_id_author_id_deleted_at_은_반영되지_않고_수정의_parent_id_도_읽지_않는다」(원문 19 「받지 않는 필드」)
  - 「익명의_작성_수정_삭제는_401」
  - Review Focus 1
    - 「줄바꿈_영폭_공백만은_422_이고_CRLF_와_탭은_그대로_저장」(`"\n\n"`, `"​"`, `" "` → 「필수입니다」. `"가\r\n\t나"` 는 그대로 저장)
    - 「NUL_과_짝_없는_서로게이트는_500_이_아니라_422」
    - 「이모지_2000개는_201_2001개는_422」
  - Review Focus 3 「확인_뒤_글이_지워지면_작성은_404」 — 시험 트리거 `BEFORE INSERT ON comments` 가 본문이 `'글 지움'` 인 행일 때만 `NEW.post_id` 의 글을 지운다. 그러면 `comments_post_fk` 위반이 나고(추정 — 시험이 본다), 응답은 404 「글을 찾을 수 없습니다」다. `finally` 에서 트리거·함수를 지운다.
  - `OpenApiFileTest`: 경로 `/api/comments/{id}`·`/api/comments/{id}/delete`, `CommentInput` 칸 `body`·`parent_id`
- [ ] **Step 2: Red** — `-Dtest='CommentsApiTest,BoardReadMatrixTest'`. Expected: 경로 없음·대조 불일치.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `OpenApiFileTest`, `gen:api`·`typecheck`. Expected: 실패 0. 트리거 시험이 23503 을 못 만들면(예: `27000`) 해석 9 의 대체 길로 간다 — 멈추지 않는다.
- [ ] **Step 4: 변이**(하나씩)
  - `WRITABLE` 에서 `canOn(COMMENT_WRITE)` 빼기 → 판정 순서 시험 Red
  - `WRITABLE` 의 `postVisible` 빼기 → 숨긴 글 칸 Red
  - `JOIN bd ON bd.id = p.board_id` → `CROSS JOIN bd` → P2D_7 다른 슬러그 Red
  - 관문과 409 의 차례 바꾸기 → P2D_5 Red
  - 관문 빼기 → P2D_6 Red
  - 부모 EXISTS 의 조건(`k.post_id = ?`·`k.parent_id IS NULL`·`k.deleted_at IS NULL`)을 하나씩 빼기 → P2D_1 Red(각각)
  - 23503 을 이름 없이 모두 422 로 → Review Focus 3 Red
  - 본인 삭제의 23503 처리 빼기, 「EXISTS 먼저 보고 DELETE」로 바꾸기 → P2D_2 트리거 시험 Red(각각)
  - `OWN` 에서 `c.author_id = a.uid`·`postVisible`·`c.deleted_at IS NULL` 을 하나씩 빼기 → P2D_7·툼스톤 시험 Red
  - `bodyError` 의 제어 문자·서로게이트·길이 검사를 하나씩 빼기, 길이를 `length()` 로 → Review Focus 1 Red
- [ ] **Step 5: 커밋** `댓글 3: 댓글 작성(404→관문→409→422, 답글은 같은 글 최상위만, FK 이름으로 422·404), 본인 수정·삭제(자식 있으면 툼스톤)`

### Task 4: A-308 API — 목록·수정·일괄 삭제, 조정 조각, 작업 로그, 시험 표 A-308 열 (스펙 5.3·5.4 A-308, 1.7, 1.8, 1.9, P2D-3·9·10·12·13·14, 해석 4·11~15·19, Review Focus 2·4)

**Files:**
- Create: `src/back/src/main/java/dev/ondolithj/board/CommentsModController.java`
- Modify
  - `auth/BoardAccess.java` — `secretOk`·`moderatable`·`postModeratable`·`postVisibleOn`, `postVisible` 을 `secretOk` 로
  - `shared/OperationLog.java` — `Action` 둘
- 시험
  - Create `board/CommentsModApiTest.java`
  - Modify `board/BoardReadMatrixTest`, `auth/ReauthTargetsTest`, `LauncherTest`, `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: `CommentsController.bodyError`·`CommentBody`·`NOT_FOUND`(Task 3), `TransactionTemplate`, `OperationLog`, `Actor.anyBoard()`
- Produces
  - `BoardAccess`
    - `public static String secretOk(String p, String readSecret)` = `(NOT p.is_secret OR p.author_id = a.uid OR <readSecret>)`
    - `public static String moderatable(Permission m)` — `, mb AS MATERIALIZED (SELECT b.id, b.name, <canOn(POST_READ_SECRET, b.id)> AS read_secret FROM boards b CROSS JOIN actor a WHERE <canOn(m, b.id)>)`
    - `public static String postModeratable(Permission m, String p, String boardId)` = `canOn(m, boardId) AND secretOk(p, canOn(POST_READ_SECRET, boardId))`
    - `public static String postVisibleOn(String p, String boardId)` = `canOn(POST_READ, boardId) AND p.status = 'published' AND secretOk(p, canOn(POST_READ_SECRET, boardId))`
  - `Action.COMMENT_DELETE`·`COMMENT_DENIED`(Global Constraints)
  - 패키지 전용 `@RestController class CommentsModController`
    - 상수(패키지 전용 — Task 5 가 원시 연결로 돌린다): `CLASSIFY`, `LOCK = CLASSIFY + " FOR UPDATE OF c"`, `DELETE_REPLIES`, `DELETE_LEAVES`, `TOMBSTONE`(해석 12·13)
    - 레코드
      - `ModBoard(UUID id, String name)`
      - `ModItem(UUID id, UUID postId, String postTitle, @Schema(nullable = true) String authorName, String body, Instant createdAt, boolean deleted)`
      - `ModList(List<ModBoard> boards, List<ModItem> items, @Schema(nullable = true) UUID next)`
      - `CommentIds(List<UUID> ids)`
    - `GET /api/admin/comments` — `@RequestParam(required = false) UUID board, @RequestParam(required = false) UUID before`
      - 첫 줄 403 → `boards`(`mb` 이름·id 순) → `items`(해석 4·11·14)
      - 문장 둘이 모두 `ACTOR + moderatable(COMMENT_MODERATE)` 로 시작한다.
    - `POST /api/admin/comments/{id}`(해석 15), `POST /api/admin/comments/delete`(해석 12·13)
    - 셋 모두 `@Transactional` 이 없다. OpenAPI 응답은 `PostsController` 꼴로 단다(200·204·400·401·403·404·409·422·429).
  - `ReauthTargetsTest`
    - `@BeforeAll` 이 `rt-board` 에 글 하나와 댓글 둘(`rt-c`·`rt-doomed-c` — 본문으로 찾는다)을 넣는다.
    - `Ids` 에 `comment`·`doomedComment` 를 더한다.
    - `call()`
      - `POST /api/admin/comments/delete` → `{"ids":["<doomedComment>"]}`
      - `POST /api/admin/comments/{id}` → 같은 본문으로 고친다(`{"body":"rt-c"}`)

- [ ] **Step 1: 실패하는 시험**
  - `CommentsModApiTest`(SQL 로 공개·비공개·부여 없는 게시판과 글 상태별 댓글을 넣는다. C 꼴 시험 역할: 전역 `admin.access` + 비공개 범위 `comment.moderate`·`post.moderate`)
    - 「P2D_3_C_가_공개_게시판_발행_글의_댓글을_지우면_403_comment_denied_이고_섞이면_아무것도_지워지지_않는다」
      - 범위 안 하나만 → 204 + `comment.delete` 한 행(summary 글 id)
      - 범위 안·밖 섞임 → 403, 두 댓글이 그대로, `comment.denied` 는 밖의 것 하나(`delete scope`)
    - 「P2D_3_보이지_않는_대상은_없는_댓글과_같은_404_이고_denied_가_남으며_없는_id_는_행이_없다」
      - 대상: 비공개 비밀글·공개 숨긴 글·부여 없는 게시판의 댓글. 404 몸이 없는 id 와 같다.
      - 404 대상 + 403 대상 섞임 → 404
    - 「P2D_12_C_의_수정은_204_이고_작성자_created_at_그대로_성공_행이_없다」
      - 요청에 `author_id`·`parent_id` 를 넣어도 반영되지 않는다.
      - 툼스톤 409 「삭제된 댓글은 고칠 수 없습니다」, 2,001자·공백만 422
      - 수정 거절도 `update scope` 행이다.
    - 「P2D_13_자식_있는_최상위는_툼스톤_자식_없는_최상위와_답글은_행_삭제_부모와_답글_전부면_부모도_행_삭제」
    - 「P2D_14_boards_는_C_에게_비공개_하나_E_에게_모든_게시판이고_조정할_수_없는_board_와_없는_board_는_같은_200_빈_목록_abc_는_400」 — 빈 목록의 `next` 는 null 이고 `boards` 는 그대로다.
    - 「comment_moderate_가_어디에도_없으면_대상과_무관하게_403_이고_행이_없다」 — `admin.access` 만 가진 역할. 보이는 대상·없는 id 모두 403 이고 `comment.denied` 0 이다.
    - 「익명_401_admin_access_없으면_403」
    - 「목록_항목은_숨긴_글의_댓글을_보이고_툼스톤에도_작성자_이름이며_이메일이_없다」(해석 14)
    - Review Focus 2 「ids_가_null_원소_중복_0개_101개면_422_이고_UUID_가_아니면_400」 — 행이 그대로다.
    - Review Focus 4 「목록은_최신순_100행이고_next_로_다음_쪽을_받으며_board_와_함께여도_그_게시판만」 — 두 게시판에 SQL 로 105·3개를 넣는다.
  - `BoardReadMatrixTest`
    - `PATHS` 에 `GET /api/admin/comments`·`POST /api/admin/comments/delete`·`POST /api/admin/comments/{id}` 를 넣는다.
    - 클래스 집합에 `CommentsModController` 를 넣는다.
    - 「A308_목록은_요청자_열_모두에서_판정_함수와_같다」
      - N·I 는 401, M·W·O·S 는 403 이다.
      - C·E·P·A 는 200 이다.
        - `items` 중 고정 댓글 id 집합 = `{COMMENTS[b][p] | Expect.moderateList(w, b, p, "comment.moderate")}`
        - `boards` id 집합 = `{BOARD_ID[b] | Expect.canOn(w, "comment.moderate", b)}`
    - 「A308_삭제_수정의_거절_칸은_판정_함수와_같고_데이터가_그대로다」
      - C·E·P·A × 고정 글 칸 가운데 `Expect.moderate(…) != PASS` 인 칸마다 삭제(`ids` 하나)·수정(정상 본문)을 보낸다.
      - 응답은 403/404 이고, 댓글 행(본문 표지)이 그대로다.
      - 그 요청자의 `comment.denied` 증분은 대상이 있으면 1, 지움 칸이면 0 이다.
      - 통과 칸은 보내지 않는다(스펙 1.6).
  - `ReauthTargetsTest`: `NOT_TARGETS` 에 둘을 넣는다. 기존 시험 다섯이 그대로 지난다.
  - `LauncherTest`: `containsExactly("post.moderate")`(P2D-10)
  - `OpenApiFileTest`: 경로 셋, `ModList`·`ModItem` 칸
- [ ] **Step 2: Red** — `-Dtest='CommentsModApiTest,BoardReadMatrixTest,ReauthTargetsTest,LauncherTest'`. Expected: 경로 없음·분류 표의 키 없음·WARN 둘.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `OpenApiFileTest,PostsApiTest,CommentsApiTest`(`postVisible` 을 다시 썼다), `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩)
  - 첫 줄 `anyBoard` 검사 빼기 → 「…어디에도_없으면…」 Red(없는 id 가 404 가 된다)
  - `moderatable` 의 `canOn(m)` 을 `canOn(POST_READ)` 로 → 시험 표 A-308 목록 Red
  - `boards` 를 모든 게시판으로 → P2D_14 Red
  - 목록의 `secretOk` 빼기 → 시험 표 비공개·비밀 C 칸 Red
  - `postVisibleOn` 을 늘 참으로(ⓒ 를 403 으로) → 시험 표 404 칸 Red
  - 403 판정을 404 판정보다 앞에 → P2D_3 섞임 Red
  - 판정을 잠그는 SELECT 밖·지우기 뒤로 옮기기(자동 커밋) → P2D_3 「섞이면 아무것도…」 Red
  - 답글 DELETE 와 최상위 문장 차례 바꾸기 → P2D_13 「부모도 행 삭제」 Red
  - `comment.denied` 빼기 → P2D_3 Red
  - 수정 성공에 `comment.delete` 남기기 → P2D_12 Red
  - 수정의 툼스톤 409 빼기 → P2D_12 Red
  - 삭제 첫 줄에 `reauth.require` → `ReauthTargetsTest` 「대상_아님은…」 Red
  - `Set.copyOf(ids)` 로 → Review Focus 2 Red(500)
  - `ORDER BY c.id` 빼기는 기능 Red 가 없다(교착만) — Task 5 에서 다룬다는 사실만 적는다.
- [ ] **Step 5: 커밋** `댓글 4: A-308 목록(조정 가능 게시판 CTE·커서)·수정(툼스톤 409)·일괄 삭제(한 트랜잭션 FOR UPDATE OF c, 답글 먼저), 보이지 않는 대상 404·범위 밖 403·denied 행, 읽기 시험 표 A-308 열`

### Task 5: 경쟁·교착을 사실로 — FK 잠금 모드, A-308 과 답글, 글 CASCADE 와 40P01 (스펙 5.4 경쟁·교착, 13절, P2D-13 경쟁, R2-27, 해석 24) + 백엔드 전체

**Files:**
- Create: `src/back/src/test/java/dev/ondolithj/board/CommentLockTest.java`(제품 코드는 바꾸지 않는다. DB 사실이 스펙의 경쟁 모델과 어긋나면 멈추고 보고, HTTP 500 은 Task 3·4 를 고친다 — 해석 24)

**Interfaces:**
- Consumes: `CommentsModController.LOCK`·`DELETE_LEAVES`·`TOMBSTONE`(Task 4), `AuthFixture.db()`, `TestHttp`
- 도우미(시험 안)
  - `waitBlocked()` — `SELECT count(*) FROM pg_locks WHERE NOT granted` 가 0 보다 클 때까지 돈다(최대 10초, 넘으면 실패).
  - 원시 연결은 `autoCommit=false`, `SET lock_timeout = '10s'` 다. 모두 `finally` 에서 롤백·닫는다.
  - HTTP 는 `CompletableFuture` 로 띄우고 `get(15, SECONDS)` 로 받는다.

- [ ] **Step 1: 시험 넷**(SQL 로 공개 프리셋 게시판·글·최상위 X 를 넣는다)
  1. 「답글_INSERT_의_FK_검사는_부모_행에_FOR_KEY_SHARE_를_잡는다」
     - 연결 A 가 X 의 답글을 INSERT 하고 커밋하지 않는다.
     - `pg_locks` 에서 A 의 pid 가 `comments` 에 `RowShareLock` 을 가졌다.
     - 연결 B 의 `SELECT 1 FROM comments WHERE id = X FOR NO KEY UPDATE NOWAIT` 는 지난다.
     - 같은 꼴의 `FOR UPDATE NOWAIT` 는 SQLState `55P03` 이다. 이 탐침은 B 의 마지막 문장이라 B 가 중단돼도 괜찮다(해석 24) — 이 꼴을 시험 4 에 옮기지 않는다.
  2. 「A308_이_잠근_부모에_보낸_답글은_커밋까지_기다리고_부모가_지워지면_422_툼스톤이면_201」(P2D-13)
     - (가) 자식 없는 X
       - 원시 연결이 `LOCK`([X])을 잡는다.
       - 회원의 HTTP 답글을 띄운다 → `waitBlocked()` → 원시 연결이 `DELETE_LEAVES`([X]) 뒤 커밋한다.
       - 답글은 422 `errors.parent_id` 다(500 아님).
     - (나) 자식이 있는 X
       - 같은 흐름에서 원시 연결이 `TOMBSTONE`([X]) 뒤 커밋한다.
       - 답글은 201 이고, 새 답글의 부모는 툼스톤이다(스펙 5.4 「한계」).
  3. 「먼저_FK_검사를_마친_답글이_있으면_A308_삭제가_그_커밋을_기다리고_부모는_툼스톤」(스펙 5.4 ⓑ)
     - 원시 연결이 X 의 답글을 INSERT 하고 커밋하지 않는다.
     - admin 의 HTTP `POST /api/admin/comments/delete {ids:[X]}` 를 띄운다 → `waitBlocked()` → 원시 연결이 커밋한다.
     - 204 이고, X 는 툼스톤이며 답글은 남는다.
  4. 「글_삭제_CASCADE_와_A308_잠금이_엇갈리면_한쪽이_40P01」(R2-27)
     - 한 글에 X(먼저 만든, id `…f`)와 Y(나중에 만든 X 의 답글, id `…1`)를 **id 를 지정해** 넣는다. id 순과 만든 순이 반대다.
     - 원시 A 가 `LOCK`([Y])을 잡는다. A-308 1단계(id 순)가 Y 를 먼저 잡은 중간이다.
     - 원시 B 가 스레드에서 `DELETE FROM posts WHERE id = ?` 한다 → `waitBlocked()`.
     - **셋째 연결 C** 의 `SELECT 1 FROM comments WHERE id = X FOR UPDATE NOWAIT` 가 `55P03` 이어야 한다(B 가 X 를 먼저 잡았다). A 에서 보내면 안 된다 — 실패한 탐침이 A 의 트랜잭션을 중단시켜, 다음 `LOCK` 이 `40P01` 이 아니라 `25P02` 가 된다.
     - 그 뒤 A 가 `LOCK`([X])을 건다. A·B 가운데 정확히 하나가 SQLState `40P01` 이다.
     - NOWAIT 가 지나면(CASCADE 가 Y 를 먼저 잡는다) 교착을 억지로 만들지 않는다. 관찰한 사실(교착 없음·차례)을 단언하는 시험으로 바꾸고 결과 절에 적는다.
- [ ] **Step 2: 실행** — `-Dtest='CommentLockTest'`. Expected: 넷 통과.
  - 제품 코드에 기대는 2·3 은 Task 3·4 의 구현이 이미 있어 처음부터 Green 일 수 있다. 그러면 변이로 Red 를 본다.
    - 2(가): 작성의 23503 을 이름 없이 404 로 → Red
    - 3: `LOCK` 에서 `FOR UPDATE OF c` 빼기 → 부모가 행 삭제를 시도해 23503 이 500 → Red
  - 1·4 는 PostgreSQL 의 사실이라 변이가 없다. 관찰값을 결과 절에 적는다.
- [ ] **Step 3: 결과 메모** — 스크래치에 둔다(Task 8 이 결정 문서·스펙 13절·R2-27 에 옮긴다).
  - 잠금 모드: `FOR KEY SHARE` 인가
  - 기다림이 생긴 자리
  - 40P01 이 어느 쪽에 났는가, 또는 교착이 없었는가
- [ ] **Step 4: 커밋** `댓글 5: 경쟁·교착 사실 시험 — 답글 FK 는 FOR KEY SHARE, A-308 잠금 중 답글은 커밋을 기다려 422·201, 글 CASCADE 와 엇갈린 잠금은 40P01`
- [ ] **Step 5: (묶음 A2 끝) 셸 시험** — `for t in tests/*.test.sh; do bash "$t" || exit 1; done`
- [ ] **Step 6: (묶음 A2 끝) 백엔드 전체** — `cd src/back && nice -n 19 mise x -- ./mvnw -q -B test`
  - Expected: 실패 0. 숫자를 적는다(2-C 기록 950 + 새 시험).
  - 해석 1 표 밖의 실패는 고치기 전에 멈추고 보고한다.

---

## 프런트·마감 — 묶음 B

### Task 6: 공개 댓글 화면 — `Comments`·lazy 삭제 단추·목록의 댓글 수 (스펙 5.5 공개, P2D-4, P2D-11 의 컴포넌트 부분, 해석 20·21, Review Focus 5)

**Files:**
- Create
  - `src/front/src/features/boards/Comments.tsx`, `Comments.test.tsx`
  - `src/front/src/features/boards/DeleteCommentButton.tsx`(default export, lazy)
- Modify
  - `features/boards/queries.ts` — `useComments`
  - `features/boards/PostView.tsx` — 링크 줄 뒤 `<Comments>`
  - `features/boards/BoardListPage.tsx` — 「댓글 N」
  - 시험 `PostView.test.tsx`(소스 대조), `BoardListPage.test.tsx`(새 하나)

**Interfaces:**
- Consumes: `schema.d.ts` 의 `PublicBoard`·`CommentItem`·`CommentInput`·`CommentBody`(Task 1~3), `useSave`·`SaveAlert`, `useMe`, `ConfirmButton`(lazy 쪽만)
- Produces
  - `useComments(slug: string, id: string)` — 키 `["boards", slug, "post", id, "comments"]`. 404 면 null, 그 밖 실패는 `LoadError` 다.
  - `export function Comments({ slug, id, board }: { slug: string; id: string; board: PublicBoard })`
    - `<section aria-labelledby>` 안에 h2 「댓글」을 둔다.
    - 최상위 `<ul>` 이고, 답글은 그 `li` 안 `<ul className="ml-4 …">` 다. 서버 차례를 `parent_id` 로 묶는다.
    - 댓글 `li` 는 `id="comment-<id>" tabIndex={-1}` 다. 작성자(「이름 없음」)·시각·본문이 있다. 본문은 `whitespace-pre-wrap [overflow-wrap:anywhere]` 텍스트 노드다.
    - 툼스톤은 「삭제된 댓글입니다」 글자뿐이다.
    - 단추 줄은 `flex flex-wrap gap-2` 다.
      - 「답글」: 최상위 ∧ 툼스톤 아님 ∧ `can.comment`
      - 「수정」·「삭제」: `can.edit`
    - 폼(모듈 안 함수 하나 — 작성·답글·수정이 같이 쓴다): 제어 `<textarea>`(라벨 「댓글」·「답글」·「댓글 수정」), 「등록」 또는 「저장」, 답글·수정은 「취소」.
      - 422 `errors.body`·`errors.parent_id` 는 칸 옆에 보인다(`aria-describedby`·`aria-invalid`). 초점은 칸이다.
      - 409·404 는 `SaveAlert`(서버 `detail`)다.
    - 보내는 본문
      - 작성 `{ body }`, 답글 `{ body, parent_id }` — `POST /api/boards/{slug}/posts/{id}/comments`
      - 수정 `{ body }` — `POST /api/comments/{id}`
    - 성공하면 `["boards", slug, "post", id, "comments"]` 와 `["boards", slug, "posts"]` 를 무효화한다. 작성 칸은 비운다. 수정·답글 저장과 취소 뒤 초점은 해석 21 이다.
    - 404 실패(Review Focus 5)는 알림을 보이고 댓글 쿼리를 무효화한다.
    - `can.comment` 가 거짓이면 폼 대신 해석 21 의 안내 한 줄이다(`useMe().data?.user` 로 로그인 여부를 본다).
    - 쿼리가 null 이면 아무것도 그리지 않는다. 실패면 「댓글을 불러오지 못했습니다」다.
  - `DeleteCommentButton({ commentId, onDone })`
    - `ConfirmButton` 이다. 단추 「삭제」, 제목 「댓글을 지울까요?」, 설명 「이 댓글을 지웁니다. 답글이 달린 댓글은 「삭제된 댓글입니다」로 남습니다」.
    - `POST /api/comments/{id}/delete` 뒤 `onDone` 을 부른다.
    - 가져오는 쪽은 `lazy(() => import("./DeleteCommentButton").catch(() => ({ default: () => null })))` 다.
  - `BoardListPage`: `comment_count > 0` 이면 비밀글 표시 뒤에 `<span className="ml-2 text-sm">댓글 {n}</span>` 를 둔다.

- [ ] **Step 1: 실패하는 시험**
  - `Comments.test`
    - 「P2D_4_본문과_이름의_script_는_글자로_보인다」 — 본문 `<script>alert(1)</script>`, 이름 `<b>x</b>` 의 `textContent` 가 같고 `script` 요소가 0 이다.
    - 「최상위_아래에_답글을_그리고_툼스톤은_삭제된_댓글입니다」
    - 「작성은_body_를_보내고_칸을_비우며_목록과_글_목록을_다시_읽는다」 — `toEqual({ body: "첫 댓글" })`
    - 「답글은_그_자리_폼이고_parent_id_를_보낸다」 — 툼스톤·답글에는 「답글」이 없다.
    - 「can_comment_가_거짓이면_폼_대신_안내_한_줄」 — 셋: 끈 게시판, 익명(로그인 링크 `next`), 그 밖. 응답에 `can.comment` 가 없어도 깨지지 않는다.
    - 「자기_댓글만_수정_삭제가_있고_툼스톤에는_없다」
    - 「인라인_수정_저장_뒤_초점이_그_댓글로_돌아오고_취소도_같다」
    - 「서버_422_body_는_칸_옆이고_초점이_가며_409_는_서버_문구_알림」
    - Review Focus 5 「수정_저장이_404_면_알림이고_목록을_다시_읽는다」
    - 「삭제는_묻고_POST_하나_뒤_목록을_다시_읽는다」(lazy — 비동기 대기)
    - 「목록_404_면_아무것도_그리지_않는다」
  - `PostView.test` 「PostView 는 확인 대화상자를…」 를 넓힌다 — `PostView.tsx`·`Comments.tsx` 둘 다 `shared/ui/confirm`·`react-hook-form`·`zod` 를 정적으로 가져오지 않는다. `Comments.tsx` 는 `DeleteCommentButton` 을 `lazy(` 로만 부른다.
  - `BoardListPage.test` 「댓글_수는_제목_뒤_글자이고_0_이면_없다」
- [ ] **Step 2: Red** — `npx vitest run src/features/boards`. Expected: 모듈 없음·칸 없음.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `npm run typecheck` + `bash tests/html-sinks.test.sh`. Expected: 실패 0. 기존 `features/boards` 시험이 바뀌지 않고 지난다(해석 1).
- [ ] **Step 4: 변이**(보안만)
  - 본문을 `dangerouslySetInnerHTML` 로 → P2D_4 Red(html-sinks 도 Red)
  - `Comments.tsx` 가 `DeleteCommentButton` 을 정적 import → 소스 대조 Red
- [ ] **Step 5: 커밋** `댓글 6: 글 보기 아래 댓글(답글 한 단계·인라인 수정·툼스톤, 글자로만), 삭제 확인은 lazy, 목록의 댓글 수`

### Task 7: 관리 화면 — A-308 `CommentsModPage`, 메뉴, 작업 로그 이름표, A-305 「댓글 받기」 (스펙 5.5 A-308, 해석 16·22·23)

**Files:**
- Create: `src/front/src/features/admin/CommentsModPage.tsx`, `CommentsModPage.test.tsx`
- Modify
  - `features/admin/AdminLayout.tsx` — `ADMIN_SCREENS` 한 줄(「게시판」 뒤), `path` 형에 `"comments"`, `perm` 형에 `"comment.moderate"`
  - `AdminLayout.test.tsx`(:139)
  - `OplogPage.tsx`(`ACTIONS` 둘), `OplogPage.test.tsx`(새 하나)
  - `BoardEditPage.tsx`(칸·읽기 전용 줄), `BoardEditPage.test.tsx`(:80·:122·:156 + 새 하나)

**Interfaces:**
- Consumes: `schema.d.ts` 의 `ModList`·`ModItem`·`CommentIds`·`CommentBody`·`BoardDetail`(Task 1·4), `useSave`·`SaveAlert`·`ConfirmButton`·`useNotice`
- Produces
  - `export function CommentsModPage()` — `/admin/comments`, h2 「댓글 관리」
    - 쿼리 키는 `["admin", "comments", board, before]` 다(로그인·로그아웃이 지우는 `["admin"]` 아래).
    - 상태: `board`(""=모두), `stack: string[]`(커서), `selected: Set<string>`, `editing: string | null`
    - 「게시판」 `<select>` 는 「모든 게시판」 + `boards` 다. 바꾸면 `stack`·`selected` 를 비운다.
    - 줄 `<li className="flex flex-wrap gap-x-3 gap-y-1 …">`
      - 고르기 칸: `aria-label` = 「<작성자> 댓글 고르기」
      - 글 제목·작성자(「이름 없음」)·시각
      - 본문: `whitespace-pre-wrap [overflow-wrap:anywhere]` 텍스트
      - 툼스톤은 「삭제됨」 글자이고 「수정」이 없다.
    - 「선택 삭제」 `ConfirmButton`(destructive)
      - 제목 「댓글을 지울까요?」, 설명 「고른 댓글 N개를 지웁니다. 답글이 달린 댓글은 내용만 지워집니다」
      - 본문 `{ ids }` 를 보낸다. 성공하면 알림 「댓글을 지웠습니다」, `["admin", "comments"]` 무효화, 고름을 비운다.
      - 403·404 는 서버 `detail` 알림이다.
    - 「수정」은 그 자리 `<textarea>`(라벨 「댓글 수정」)·「저장」·「취소」다. 본문 `{ body }` 를 보내고, 422 는 칸 옆이다. 성공하면 「댓글을 고쳤습니다」다.
    - 「이전」(스택이 비면 없음)·「다음」(`next` 가 null 이면 없음)
  - `BoardEditPage`
    - 체크 칸 「댓글 받기」(`id="allow_comments"`)를 둔다. 새 게시판의 기본은 참이다.
    - 읽기 전용 `dl` 에 「댓글 받기 예/아니요」를 둔다.
    - 보내는 본문에 `allow_comments` 를 싣는다.
  - `OplogPage.ACTIONS`: 해석 23

- [ ] **Step 1: 실패하는 시험**
  - `CommentsModPage.test`
    - 「목록은_게시판_고르기와_댓글_줄을_글자로_그리고_툼스톤에는_수정이_없다」 — 본문 `<script>` 는 글자다.
    - 「게시판을_고르면_board_로_다시_읽고_다음은_next_를_이전은_앞_커서를_보낸다」 — 요청 주소의 `board`·`before`
    - 「선택_삭제는_묻고_ids_를_보내고_다시_읽는다」 — `toEqual({ ids: [A, B] })`
    - 「삭제의_403_404_는_서버_detail_알림」
    - 「수정은_그_자리_글상자로_body_를_보내고_422_는_칸_옆」
    - 「줄과_단추는_줄바꿈된다」 — 클래스
  - `AdminLayout.test` :139 → 11, 「comment_moderate_만_있으면_댓글_관리만_보인다」
  - `OplogPage.test` 「댓글_동작_둘의_이름표」
  - `BoardEditPage.test`
    - :80·:122·:156 에 `allow_comments` 를 넣는다(새 게시판은 `true`, 편집은 불러온 값).
    - 「댓글_받기는_새_게시판에서_켜져_있고_끄면_false_를_보낸다」
- [ ] **Step 2: Red** — `npx vitest run src/features/admin/CommentsModPage.test.tsx src/features/admin/AdminLayout.test.tsx src/features/admin/OplogPage.test.tsx src/features/admin/BoardEditPage.test.tsx`. Expected: 모듈 없음·링크 10·이름표가 키 그대로·칸 없음.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `npm run typecheck` + `bash tests/html-sinks.test.sh`. Expected: 실패 0.
- [ ] **Step 4: 변이** — 본문을 `dangerouslySetInnerHTML` 로 → 첫 시험 Red. 판정은 서버라 다른 변이는 걸지 않는다.
- [ ] **Step 5: 커밋** `댓글 7: A-308 댓글 관리 화면(게시판 고르기·선택 삭제·인라인 수정·커서), 관리자 메뉴, 작업 로그 이름표, A-305 댓글 받기`

### Task 8: ▶ E2E·PR 2-D 경계 — 새 spec, 문서, 전체 시험·빌드·공개 점검·PR 메모 (P2D-11, 해석 26)

**Files:**
- Create: `src/front/e2e/comments.spec.ts`
- Modify
  - `docs/decisions.md`
  - `docs/appendix-a.md` — FR-505 비고(2-D 구현)
  - `docs/appendix-b.md` — P-208·P-209·P-210·A-308 비고
  - 스펙(셋, 해석 9 의 대체 길이면 넷)
    - 5.6 P2D-1~14 끝에 「결과(2-D): <시험 이름>」 한 줄씩
    - 5.3 표의 `@BoardScope` 값(해석 3)
    - 13절 FK 잠금 모드와 10절 R2-27 에 Task 5 결과를 「결과(2-D)」로
    - 해석 9 의 대체 길로 갔으면 P2D-2 의 「처리 함수 직접 호출」 문장

**Interfaces:**
- Consumes: `installSite`·`loginAdmin`·`login`·`watch`(`stack.ts`), `adminPost`(`mailbox.ts`), `stack.sql`

- [ ] **Step 1: E2E** — `e2e/comments.spec.ts` 하나: 「회원이 키보드만으로 댓글과 답글을 쓰고, 답글을 고치면 초점이 그 댓글로 돌아오며, 답글 달린 댓글을 지우면 삭제된 댓글입니다가 보이고, 320px 에서 가로 스크롤이 없다」(P2D-11)
  - 준비: `installSite`·`loginAdmin` 뒤 `adminPost` 로 공개 프리셋 게시판 `e2e-cm` 을 만든다. 회원과 글은 SQL 로 넣는다.
  - 회원은 키보드만 쓴다(Tab·Enter·입력).
    1. 「댓글」 칸에 쓰고 「등록」한다.
    2. 그 댓글의 「답글」 → 「답글」 칸 → 「등록」한다.
    3. 답글의 「수정」 → 「댓글 수정」 칸을 고친 뒤 「저장」하면, 초점이 그 답글 `li` 다(`toBeFocused`).
    4. 부모의 「삭제」 → 대화상자 「확인」 → 「삭제된 댓글입니다」가 보이고 답글이 남는다.
  - 320px: 공백 없는 긴 댓글(SQL)이 있는 보기 화면에서 `scrollWidth - clientWidth ≤ 0` 이다.
  - CSP 예외를 받지 않는다(`watch`).
- [ ] **Step 2: E2E 실행**
  - `cd src/back && nice -n 19 mise x -- ./mvnw -q -B -DskipTests package`
  - `cd src/front && nice -n 19 npx playwright test e2e/comments.spec.ts e2e/boards.spec.ts e2e/fields.spec.ts`
  - Expected: 실패 0. 기존 둘은 모의에 댓글 경로가 없어도 그대로 지난다(해석 1).
  - Red 확인은 하나로 한다: `PostView` 에서 `<Comments>` 를 빼면 새 시험이 Red 다. 결과를 적고 되돌린다.
- [ ] **Step 3: 결정 문서** — `## Phase 2-D 구현 결과 (<날짜>)` 절을 「2-C 최종 검토」 뒤에 둔다. 담는 것:
  - 기본 사실
    - Task 별 커밋
    - 마이그레이션 `V16__comments.sql` 하나
    - 새 의존성 없음(`git diff main -- …` 빈 값)
  - 이 계획 「스펙 해석」 1~26 의 실제 결과
    - 해석 10·11·14·21·22 는 Ruling 후보다.
    - 해석 9(트리거가 23503 을 냈는가), 해석 13(`UUID[]` 바인드 방법)을 사실로 적는다.
  - **Task 5 결과**: 잠금 모드, 기다림, 40P01 또는 교착 없음 — 스펙 13절·R2-27 의 「추정」을 사실로 바꾼 문장
  - 바뀐 기존 시험: 해석 1 의 표와 `git diff main...HEAD --numstat` 으로 삭제 줄이 있는 시험 파일 전부
  - 변이 결과: Task 별 개수, 처음부터 Green 이던 것과 대신한 변이
  - 수치
    - 시험 숫자
    - 묶음 크기: `index`·`AdminGate`·`confirm`. `index` 는 2-C 최종 309.40 kB 와 견준다.
    - `BoardReadMatrixTest` 걸린 시간(2-C 16.29초)
  - 대조
    - P2D-1~14 — 아래 대조표의 시험 이름
    - 계획 Review Focus 다섯
    - 원문 86 점검표 가운데 2-D 에 닿는 행
      - 2.6 소유권·읽기는 SQL 술어
      - 2.9 남용 — BQ8 로 제한 없음
      - 4.1 바인딩
      - 4.5 대량 할당 — 받는 칸
      - 4.8 본문 상한
      - 4.11 XSS — 글자로만
      - 7.3 목록 질의 상수
      - 3.7 보안 헤더 — 새 경로 단언 여부를 사실대로
  - 최종 검토에 넘길 것
    - 해석 7 의 확인·INSERT 사이 숨김 경쟁(`ponytail:`)
    - 해석 11 의 커서 행 삭제 빈 쪽
    - 해석 10 의 자식 없는 툼스톤
    - A-308 목록 정렬 인덱스 없음
    - 2-C 최종 검토 Minor M-2~M-7 그대로
    - 320px 는 클래스 단언과 로컬 E2E 뿐(Linux 글꼴은 CI 몫)
  - 2-E1 에 넘기는 것
    - 정의 API·목록 항목의 칸 수
    - 질의 수 단언 넷(해석 25)
    - `BoardAccess` 의 새 조각(A-309 가 `postModeratable(POST_MODERATE, …)`·`moderatable` 을 쓴다)
    - 공개 `index` 기준값
  - 사용자 확인 목록
    - 해석 10·11·14·21·22
    - 「Phase 2 결정」의 「사용자 확인 전」 항목 그대로
- [ ] **Step 4: 전체 시험·빌드**
  - 명령
    - `nice -n 19 mise run test`
    - `nice -n 19 mise run e2e`(전체 — PR 경계에서 한 번)
    - `cd src/front && nice -n 19 npm run build`
  - 셸·백엔드·프런트·E2E 의 통과·실패 숫자를 적는다. 못 돌린 것은 「미실행」과 이유를 적는다.
  - 빌드는 「larger than 500 kB」 0줄이어야 한다. `index` 증분이 +15 kB 를 넘으면 sourcemap 으로 몫을 나눠 적는다.
  - 계획에 없던 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.
- [ ] **Step 5: 공개 점검**
  - `bash scripts/check-public.sh $(git diff --name-only main...HEAD)` 가 exit 0 이다.
  - `git config user.email` 이 noreply 다.
  - 스크래치·`dist/`·`test-results/` 를 정리한다.
- [ ] **Step 6: 커밋** `댓글 8: E2E comments.spec, 2-D 구현 결과·경쟁 사실을 결정 문서로, 부록 A·B, 스펙 완료 기준 결과`
- [ ] **Step 7: 완료 기준 대조** — P2D-1~14 가 모두 시험 이름을 가진다. 빈 줄이 있으면 그 시험을 먼저 만든다.
- [ ] **Step 8: advisor** — 커밋한 뒤, 끝났다고 말하기 전에 부른다.
- [ ] **Step 9: PR 본문 초안**(주 세션에 넘긴다 — push·PR 은 사용자 승인 뒤). 반드시 넣는 것:
  - 맨 위: 사용자 확인 전
    - 해석 21: 답글은 그 자리 폼, 초점 규칙, 「댓글 N」
    - 해석 22: A-308 화면, 커서 스택
    - 해석 10: 자식 없는 툼스톤이 남는다
    - 해석 14: A-308 의 툼스톤 작성자
    - 해석 11: 커서 행이 지워지면 빈 쪽
  - 머지된 동작 변경
    - 글 보기의 댓글·답글·툼스톤
    - A-308(`/admin/comments`, `comment.moderate` — 범위 조정자에게도 메뉴)
    - A-305 「댓글 받기」, 목록의 댓글 수
    - 작업 로그 둘, WARN 이 `post.moderate` 하나
  - Task 5 의 사실 한 줄(교착은 500 이고 재시도하지 않는다 — R2-27)
  - 메모리 측정은 2-G 뒤에 한다.
  - 묶음 크기 한 줄
  - 끝에 `🤖 Generated with [Claude Code](https://claude.com/claude-code)`

---

## 완료 기준 대조표 (스펙 5.6)

| 기준 | 시험 | Task |
|---|---|---|
| P2D-1 `parent_id` 넷이 같은 422 | `CommentsApiTest` 「P2D_1_…」 | 3 |
| P2D-2 툼스톤·행 삭제, 경쟁, 글 CASCADE | `CommentsApiTest` 「P2D_2_…」 둘, `MigrationTest` 「P2D_2_…」 | 1·3 |
| P2D-3 C 의 403·404·섞임·denied | `CommentsModApiTest` 「P2D_3_…」 둘, `BoardReadMatrixTest` 「A308_삭제_수정의_거절_칸…」 | 4 |
| P2D-4 본문 script 는 글자 | `Comments.test` 「P2D_4_…」, html-sinks | 6 |
| P2D-5 `allow_comments` 끔 | `PostsApiTest` 「P2D_5_…」, `CommentsApiTest` 「P2D_5_…」 둘 | 1·2·3 |
| P2D-6 미인증 403·익명 401·422 | `CommentsApiTest` 「P2D_6_…」 | 3 |
| P2D-7 남의·숨긴·못 읽는·다른 슬러그·옛 슬러그 404 | `CommentsApiTest` 「P2D_7_…」 둘 | 3 |
| P2D-8 질의 수 | `PostsApiTest` 「P2D_8_…」 | 2 |
| P2D-9 시험 표 댓글 목록·A-308 열 | `BoardReadMatrixTest` 「댓글_목록은…」·「다른_슬러그로_부른_댓글_목록은…」·「A308_목록은…」·「A308_삭제_수정의_거절_칸…」 | 2·4 |
| P2D-10 WARN {`post.moderate`} | `LauncherTest` | 4 |
| P2D-11 키보드 E2E | `comments.spec` 하나, `Comments.test` 초점 시험 | 6·8 |
| P2D-12 A-308 수정 | `CommentsModApiTest` 「P2D_12_…」, `ReauthTargetsTest` | 4 |
| P2D-13 일괄 삭제·경쟁 | `CommentsModApiTest` 「P2D_13_…」, `CommentLockTest` 2·3 | 4·5 |
| P2D-14 `boards`·`?board=` | `CommentsModApiTest` 「P2D_14_…」 | 4 |

## 묶음 경계 제안(구현 에이전트가 한 번에 돌리는 단위)

| 묶음 | Task | 산출물 | 묶음 끝의 확인 |
|---|---|---|---|
| A1 백엔드 공개 | 1·2·3 | V16·M-1·A-305 칸·정의 API, 댓글 목록·`comment_count`, 작성·본인 수정·삭제 | Task 별 클래스 + 전역 집합 시험 |
| A2 백엔드 조정·경쟁 | 4·5 | A-308, 경쟁·교착 사실 | 셸 + 백엔드 전체(Task 5 Step 5·6) |
| B 프런트·마감 | 6·7·8 | 공개 댓글 화면, A-308 화면·메뉴·이름표·A-305 칸, E2E·문서·PR | 전체(`mise run test`·`mise run e2e`·빌드) |

- 백엔드/프런트 경계는 그대로이고, 백엔드를 실행 크기(3~4 Task)에 맞춰 둘로 나눴다. 가장 위험한 Task 4·5 가 한 묶음이다. 백엔드 전체는 A2 끝 한 번이다.
- 차례는 바꾸지 않는다.
  - Task 2·3 은 Task 1 의 V16, Task 3 은 Task 2 의 `readable`, Task 4 는 Task 3 의 `bodyError`·`CommentBody`, Task 5 는 Task 3·4 의 처리기와 `LOCK`·`DELETE_LEAVES`·`TOMBSTONE` 을 쓴다.
  - Task 6 은 Task 1~3 의 `schema.d.ts`, Task 7 은 Task 1·4 의 것에 기댄다.
  - Task 8 의 jar 는 Task 1~5 를 담아야 한다.
- 묶음 A1·A2 의 시험 실행은 Task 마다 자기 클래스와 전역 집합 시험뿐이다(Global Constraints).

## 자체 검토

1. **스펙 범위** — 5절 2-D 를 Task 1~8 이 덮는다.
   - 5.2: Task 1
   - 5.3: 정의·A-305 칸은 Task 1. 목록은 Task 2. 쓰기 셋은 Task 3. A-308 셋은 Task 4.
   - 5.4
     - 목록·댓글 수는 Task 2. 작성·본인 수정·삭제·`allow_comments` 는 Task 3. A-308 공통·목록·수정·일괄 삭제는 Task 4.
     - 경쟁·교착은 Task 4(동작)와 Task 5(사실). 표시는 Task 6.
   - 5.5: Task 6·7. 5.6: 위 대조표.
   - 1.6 열은 Task 1(`can.comment`)·2·4, 1.8 은 Task 4, 1.9 는 Task 4, 1.10 은 Task 3·4.
   - 경계: 쪽 나누기·속도 제한·스팸 가드·측정은 어느 Task 에도 없다 — 의도다.
2. **보안 Red**(변이를 거는 곳)
   - 같은 술어(목록·`comment_count`·A-308 목록·`boards`): Task 2·4
   - 주소 묶음(다른 슬러그·옛 슬러그·댓글 id 경로): Task 2·3
   - 쓰기 판정 순서·관문: Task 3
   - 본인·조정자 구분(`OWN`·`anyBoard`·ⓐⓑⓒ): Task 3·4
   - 툼스톤·행 삭제·원자성·답글 먼저: Task 3·4·5
   - XSS: Task 6·7. 재인증 분류·작업 로그: Task 4
   - 깊이(최상위만)·길이(코드 포인트): Task 3
   - C 의 범위: Task 4(시험 표 C 열)
3. **이름 일치** — Task 사이에서 맞춘 이름
   - V16 의 `comments_post_fk`·`comments_parent_fk`(Task 1 → 3·5)
   - `BoardAccess.readable`(Task 2 → 3), `secretOk`·`moderatable`·`postModeratable`·`postVisibleOn`(Task 4)
   - `CommentsController.NOT_FOUND`·`CommentItem`·`CommentList`·`CommentCan`(Task 2 → 6), `bodyError`·`BODY_MAX`·`CommentInput`·`CommentBody`·`CommentCreated`(Task 3 → 4·6)
   - `CommentsModController.CLASSIFY`·`LOCK`·`DELETE_REPLIES`·`DELETE_LEAVES`·`TOMBSTONE`·`ModList`·`ModItem`·`ModBoard`·`CommentIds`(Task 4 → 5·7)
   - `BoardController.BoardCan(write, comment)`·`PublicBoard.allowComments`, `PostItem.commentCount`, `BoardDetail.allowComments`(Task 1·2 → 6·7)
   - `Expect.canComment`·`CAN_COMMENT`(Task 1), `COMMENTS`(Task 2 → 4)
   - 작업 로그 `COMMENT_DELETE`·`COMMENT_DENIED`(Task 4 → 7 이름표)
   - 프런트: `useComments`·키 `["boards", slug, "post", id, "comments"]`·`Comments`·`DeleteCommentButton`(Task 6), `CommentsModPage`·키 `["admin", "comments", …]`(Task 7)
4. **기존 호출처**
   - `READABLE` 을 쓰는 `PostsController` 문장 넷은 글자가 바뀌지 않는다(`bd` 칸 하나 더함). `postVisible` 은 같은 뜻으로 다시 쓴다.
   - `BoardCan`·`PublicBoard` 생성은 처리기 하나다. `PostItem` 생성은 목록 하나다.
   - `CreateBoard`·`BoardInput` 을 만드는 곳은 Jackson 뿐이다.
   - E2E·컴포넌트 모의에는 댓글 경로가 없다(해석 1).
5. **분량** — Task 여덟(7~9 안)이다. 시그니처·SQL 핵심 조건·시험 이름·단언·명령만 적었다. SQL 은 V16 과 조각의 정의만 옮겼다 — FK 이름·NO ACTION·`OF c` 가 결정이라서다.
