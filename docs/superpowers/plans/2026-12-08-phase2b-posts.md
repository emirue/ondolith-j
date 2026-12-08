# Phase 2-B 글 — 목록·보기·쓰기·수정·삭제·조회수·비밀글(V14) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 회원이 공개 게시판에서 글을 쓰고 고치고 지운다. 방문자는 목록(정렬·쪽 이동·「전체 N건」)과 글을 본다. 비공개 게시판·비밀글·숨긴 글은 읽을 수 없는 사람에게 목록·건수·단건·조회수·오류 응답 어디에도 없다. 관리자는 A-304 에서 글 수를 보고, A-305 에서 비밀글 허용을 고르고, 삭제 대화상자에서 함께 지워질 글 수를 본다.

**Architecture:**
- 마이그레이션 `V14__posts.sql` 하나: `posts`(평문 `body`·`is_secret`·`search_vector` 생성 열·GIN·정렬 부분 인덱스 셋) + `boards.allow_secret`.
- `auth/BoardAccess`
  - 2-A 의 `ACTOR`·`canOn` 위에 `READABLE` 을 더한다. 「슬러그의 읽을 수 있는 게시판」 CTE `bd` 이고, 비밀 판정 `canOn(POST_READ_SECRET)` 을 게시판마다 한 번 칸으로 계산한다.
  - 공개 모드 글 조각 `postVisible(p)` 를 더한다.
  - 목록·건수·단건·수정·삭제가 이 둘을 쓴다. 판정은 늘 SQL WHERE 다.
- `board/PostsController`: 공개 글 API 다섯. 작성의 관문은 `shared/Unverified` 이고, 조회수는 `board/Views`(전용 제한기 + 30초 모아 쓰기)다.
- `board/BoardController`(정의 API)는 `allowSecret`·`can.write` 를 더한다. `board/BoardsController`(A-304·A-305)는 `postCount`·`allowSecret` 을 더한다.
- 프런트
  - 새 화면 `features/boards/`: 목록 `BoardListPage`, 보기 `PostView`, 쪽 이동 `Pagination`, 쓰기·수정 `PostEditPage`(lazy), 쿼리 키 `queries.ts`
  - `RichEditor` 를 `shared/ui` 로 옮긴다.
  - 로그인·로그아웃이 `["boards"]` 캐시를 지운다.
- **새 의존성이 없다**(서버·프런트·시험).

**Tech Stack:** Spring Boot 4.1.2, Java 25, Spring Security 7.1.2, Spring Session JDBC, PostgreSQL 18, jsoup(기존), React 19.3.1, React Router 8.5.1, TanStack Query 5.107.1, react-hook-form·zod(기존), Tiptap 3.35.0(기존), DOMPurify 3.5.0(기존), Vitest 5.1.0, Playwright 1.65.0. 판은 2-A2 와 같다(이 계획은 판을 바꾸지 않는다).

**Spec:** `docs/superpowers/specs/2026-12-07-phase2-boards-design.md`
- 범위: **3절 2-B 전부** — 3.1~3.5, 3.6 P2B-1~14.
- 함께 보는 절
  - 0.2 의 `RichEditor`·「인증 전 계정」·로그인 요청자 행, 0.3 의 2-B 행
  - 1.2(술어·주소 묶음·질의 수), 1.5(2-B WARN 집합), 1.6(목록·건수·단건·`can.write`·「다른 슬러그」 열), 1.7(관례), 1.10(관문·판정 순서)
  - 9절 S-3·S-9·S-10·S-11·S-12·S-19·S-22·S-24·S-25, 10절 R2-2·R2-3·R2-6·R2-7·R2-11·R2-13·R2-19·R2-22·R2-24·R2-25, 11절, 12절 1·4·5·6·8, 13절(`to_tsquery` 재확인)
- 결정 문서 `docs/decisions.md`(정본)
  - 「Phase 2 결정」: BQ2 (라)·BQ4·BQ6·BQ20·BQ21·BQ25·BQ26·BQ27·BQ28·4.3-12
  - 「Phase 2-A1 구현 결과」의 T6-3(「다른 슬러그」 열을 2-B 에서 채운다)
  - 「2-A1 최종 검토」 Minor 6(`@BoardScope` 점검 강화 — 해석 20)
  - 「Phase 2-A2 구현 결과」의 「2-B 가 할 일」, 「2-A2 최종 검토」의 CI 320px 교훈
- 원문(읽기만)
  - `ondolith/docs/12-screens-public.md` P-203~P-207
  - `19-screen-io.md` P-205~P-207(받지 않는 필드·오류 표)
  - `30-data-model.md` 「posts」·「측정한 것」
  - `15-access-control.md` 2.4 CanOn·4.3·4.4
  - `86-security-performance-checklist.md` 1.14·2.6·2.9·3.7·4.1·4.8·7.3·7.11~7.13
- Task 에이전트는 ledger 에 dev-rules.md 가 있으면 먼저 읽는다.

**메모리 측정은 2-G 뒤 Phase 2 끝에 한 번 한다**(BQ10). 이 계획에 측정 Task 는 없다.

## Global Constraints

이어받는 것(2-A2 계획 Global Constraints 그대로 — 여기에는 줄이기만 했다)
- 저장소는 PUBLIC 이다.
  - 시험 주소는 소문자 `*@ondolith.test`, 비밀번호는 `AuthFixture.PASSWORD` 다.
  - 슬러그·제목·이름은 누가 봐도 시험 값이다(`ps-pub`·「시험 글」).
- TDD 로 한다. Red 를 눈으로 본 뒤 구현한다. 단언 완화·skip 은 금지다.
  - 바뀌는 기존 시험은 해석 1 의 표에 있는 것뿐이다. 새 정확한 값으로 고친다.
- **시험 범위(사용자 지시)**
  - Task 는 자기 Step 이 적은 클래스·파일만 돌린다.
  - 백엔드 전체는 묶음 A·B 끝에서 한 번씩 돈다. 프런트 전체·E2E 전체는 Task 9 에서만 돈다.
  - 변이는 각 Task 의 「변이」 줄에만 건다. 대상은 보안 논리다: 술어·주소 묶음·소유·관문·`allow_secret`·정화·글쓴이 이름·조회수 셈·정렬과 쪽 입력·캐시. 문구·화면 배치에는 걸지 않는다.
  - 처음부터 Green 인 보안 시험은 그 변이로 Red 를 한 번 본다.
- 무거운 작업(빌드·Testcontainers·브라우저)은 한 번에 하나만, `nice -n 19` 로 돌린다. Java 명령은 `mise x --` 를 붙인다.
- 시험 명령
  - 백엔드: `cd src/back && nice -n 19 mise x -- ./mvnw -q -B test -Dtest='<클래스,…>'`
  - 프런트: `cd src/front && nice -n 19 npx vitest run <경로…>`, 그다음 `npm run typecheck`
  - E2E: `cd src/back && nice -n 19 mise x -- ./mvnw -q -B -DskipTests package` 뒤 `cd src/front && nice -n 19 npx playwright test <spec>`
- 시험 postgres 는 `TestPostgres`(127.0.0.1 게시)다. 새 시험도 `AuthFixture` 를 쓰고 컨테이너를 직접 만들지 않는다. 시험 HTTP 는 `127.0.0.1` 이다.
- 불안정 시험 `MediaApiTest`·`InstallApiTest`·`SignupLimitTest`·프런트 `MePage.test` 초점 시험은 고치지 않는다. 실패하면 그 클래스만 한 번 다시 돌리고 결과를 적는다.
- 오류는 Problem Details 다. 422 는 `errors{칸: 문구}` 이고, `detail` 은 코드 상수다. JSON 은 snake_case 다.
- `operation_logs` 는 지울 수 없다. 행 단언은 새 계정으로, 증분으로 한다. 기록기를 부르는 처리기에는 `@Transactional` 을 달지 않는다.
- **시험이 SQL·API 로 만든 게시판·글·부여·트리거·설정 행은 그 시험의 `finally` 에서 되돌린다.**
  - 게시판을 지우면 글·범위 행은 CASCADE 로 간다.
  - 예외는 `BoardReadMatrixTest` 의 `@BeforeAll` 고정 데이터다.
- **API 모양을 바꾸는 커밋은 그 커밋 안에서 맞춘다.** `OpenApiFileTest` 를 고쳐 돌린 뒤 `cd src/front && npm run gen:api` 로 `openapi.json`·`schema.d.ts` 를 다시 만든다.
- **조회수는 배경에서 30초마다 쓰인다(Task 4 뒤).**
  - 「행이 바뀌지 않는다」 단언은 `view_count` 를 빼고 본다.
  - 조회수를 단언하는 HTTP 시험은 `Views.flush()` 를 직접 부른 **뒤의 값만** 본다(타이머가 먼저 돌았든 아니든 같다). 시험마다 새 글을 쓴다(제한기 키가 (IP, 글)이다).
  - 질의 수 시험은 flush 문장(`view_count = view_count`)을 세지 않는다 — 목록 질의는 `%bd AS MATERIALIZED%` 로 센다.
- 작업 파일(빌드 출력·grep 결과)은 저장소 밖 스크래치에 두고, 끝나면 지운다.
- 커밋
  - 메시지는 `글 N: …`(한국어)다. 커밋 전에 `bash scripts/check-public.sh <바뀐 파일>` 이 exit 0 이어야 한다. push 하지 않는다.
  - 트레일러는 실행 세션 지시가 우선한다. 지시가 없으면 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>` 를 단다.

2-B 에서 정한 것
- 경로(스펙 3.3 — `@BoardScope` 값은 해석 2)

  | 메서드·경로 | 표시 | 성공 | 404 몸 `detail` |
  |---|---|---|---|
  | `GET /api/boards/{slug}` | `@PublicApi @BoardScope({POST_READ, POST_WRITE})` | 200 | 「게시판을 찾을 수 없습니다」(그대로) |
  | `GET /api/boards/{slug}/posts?page=&sort=` | `@PublicApi @BoardScope({POST_READ, POST_READ_SECRET})` | 200 | 「게시판을 찾을 수 없습니다」 |
  | `GET /api/boards/{slug}/posts/{id}` | 같음 | 200 | 「글을 찾을 수 없습니다」 |
  | `POST /api/boards/{slug}/posts` | `@SignedIn @BoardScope({POST_READ, POST_WRITE})` | 201 `{id}` | 「게시판을 찾을 수 없습니다」 |
  | `POST /api/boards/{slug}/posts/{id}` | `@SignedIn @BoardScope({POST_READ, POST_READ_SECRET})` | 204 | 「글을 찾을 수 없습니다」 |
  | `POST /api/boards/{slug}/posts/{id}/delete` | 같음 | 204 | 「글을 찾을 수 없습니다」 |

- 응답 칸(snake_case, 정확히 이것만)
  - 정의: `slug, name, skin, per_page, allow_secret, can{write}`
  - 목록: `items[{id, title, author_name, created_at, view_count, pinned, secret}], total, page, last_page`
  - 보기: `id, title, body_html, author_name, created_at, updated_at, view_count, pinned, secret, can{edit}`
- 고정 문구(서버)
  - 관문 403 「이메일을 확인한 뒤 쓸 수 있습니다」(스펙 1.10)
  - `errors.title`: `SiteName.error(raw, 200)` 의 문구
  - `errors.body_html`: `RichText.forSave` 의 문구, 평문이 넘치면 「50,000자 이하」
  - `errors.secret`: 「비밀글을 받지 않는 게시판입니다」
- 작업 로그: 새 동작이 없다. 본인 글의 수정·삭제는 남기지 않는다(스펙 1.8). `board.update` summary 의 칸 순서에 `allow_secret` 이 붙는다(해석 12).
- 2-B 뒤 **미사용 WARN 집합**(정확히): `comment.write`, `comment.moderate`, `post.moderate`(스펙 1.5). 2-A2 의 다섯에서 `post.write`(정의 API·작성)·`post.read_secret`(목록)이 빠진다 — 둘 다 Task 2 에서다.
- 2-B 가 **하지 않는 것**: 커스텀 필드(2-C), 댓글·`can.comment`(2-D), 사진 올리기·썸네일·갤러리·첨부(2-E — 편집기 사진 단추는 끈다), 게시판 안 검색 `q`·통합 검색·A-307·`search_vector` 사용(2-F), 「전체 N건」 기억(BQ20 `ponytail:`), 측정.

## 스펙 해석(스펙이 침묵하거나 코드와 갈리는 곳 — 「Ruling 후보」는 사용자 확인 전)

1. **바뀌는 기존 시험**(스펙 변경이며 단언 완화가 아니다). 결정 문서 「바뀐 기존 시험」에 옮긴다.

   | 시험 | 줄 | 바꿈 | Task |
   |---|---|---|---|
   | `MigrationTest` | :75·:272 | 판 목록·마지막 판에 `"14"` | 1 |
   | `SystemApiTest` | :61 | 판 목록에 `"14"` | 1 |
   | `BoardsApiTest` | :363·:378 | 목록 항목 칸에 `post_count`, 상세 칸에 `allow_secret`·`post_count` | 1 |
   | `OpenApiFileTest` | :265~:278 | `BoardItem`·`BoardDetail`·`CreateBoard`·`BoardInput` 칸(Task 1), `PublicBoard` 칸(Task 2), 경로 목록 :69 에 글 경로 셋(Task 2·3) | 1·2·3 |
   | `BoardsPage.test` | :13·:42 | 고정 데이터에 `post_count`, 열 `["이름", "주소", "글", "부여"]` | 1 |
   | `BoardEditPage.test` | :16·:79·:121·:136 | 고정 데이터에 `allow_secret`·`post_count`, 만들기·수정 본문에 `allow_secret`, 삭제 대화상자 문구(해석 17) | 1 |
   | `LauncherTest` | :69 | WARN 다섯 → 셋 | 2 |
   | `BoardReadMatrixTest` | `PATHS`·`OTHER_SLUG`·대조 시험 | 경로 열에 글 경로(Task 2), 쓰기 목록 `WRITE_PATHS`(Task 3), 「정의_API_는…」에 `can.write` 단언(Task 5) | 2·3·5 |
   | `Expect` | `grants()` | S-25 행 `anonymous post.write PUBLIC` 하나(데이터 — 손으로 쓴 기존 표 셋은 그대로) | 5 |
   | `PageEditPage.test` | :12·:13 | `vi.mock("./RichEditor")` → `vi.mock("@/shared/ui/RichEditor")` — 고치지 않으면 mock 이 말없이 빗나간다 | 7 |
   | `PageEditPageLoadFailed.test` | :8 | 같은 mock 경로 | 7 |
   | `RichEditor.test`·`RichEditorField.test` | 파일 | `shared/ui/` 로 옮긴다(내용 그대로) | 7 |

   - 이 표에 없는 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.
   - `ReauthTargetsTest` 는 바꾸지 않는다. 새 `/api/admin` POST 가 없다(스펙 1.9). 수정 본문의 `allow_secret` 이 없으면 그대로라 기존 호출이 지난다(해석 12).
2. **`@BoardScope` 값은 스펙 1.5 규칙(「그 처리기의 질의가 `canOn` 으로 보는 키 전부」)으로 정한다.**
   - 작성: 스펙 3.3 표는 `POST_WRITE` 만 적었다. 그러나 3.4 의 작성 질의는 게시판 읽기와 쓰기를 함께 본다 → `{POST_READ, POST_WRITE}`.
   - 수정·삭제: `READABLE` CTE 가 `POST_READ_SECRET` 칸도 계산하므로 표 그대로 `{POST_READ, POST_READ_SECRET}`.
   - 내부 표시라 사용자 확인 대상이 아니다.
   - 되돌리는 비용: 표시 값 한 줄(작성의 `POST_READ` 빼기). 대조 시험은 그대로 지난다.
3. **술어 조각의 모양**(스펙 1.2 「게시판 단위로 한 번 판정」, S-19)
   - `BoardAccess.READABLE` 은 머리 CTE 뒤에 붙는 `bd` CTE(MATERIALIZED)다.
     - 슬러그로 게시판 하나를 찾아 `canOn(POST_READ)` 로 거른다.
     - `canOn(POST_READ_SECRET, b.id)` 를 칸 `read_secret` 으로 한 번 계산한다.
   - `postVisible(p)` 는 `p.status = 'published' AND (NOT p.is_secret OR p.author_id = a.uid OR bd.read_secret)` 다. 부분 인덱스의 칸(`status`·`is_secret`·`author_id`)과 상수 칸만 본다 → Index Only Scan 이 가능하다.
   - 글을 읽는 질의(목록 셋·보기·수정·삭제)는 모두 `ACTOR + READABLE` 로 시작하고 `posts p JOIN bd ON bd.id = p.board_id CROSS JOIN actor a` 를 쓴다.
     - 슬러그로 거른 `bd` 와 잇는 것 자체가 주소 묶음(스펙 1.2)이다. 다른 게시판의 슬러그·옮긴 글의 옛 슬러그는 행이 없다.
   - Java 에서 계산한 불리언을 바인드로 넘기지 않는다(스펙 1.2).
   - 되돌리는 비용: 조각 둘을 `canOn` 직접 호출로 펼치면 질의 여섯이 바뀐다. 시험은 그대로다.
4. **쪽·정렬은 문자열로 받는다**(S-9).
   - `Integer` 형 `@RequestParam` 은 `ApiErrors` 가 400 으로 낸다. 스펙은 「고쳐 받는다(200)」다.
   - `sort` 가 `latest`·`views`·`title` 이 아니면 `latest` 다.
   - `page`
     - ASCII 숫자 1~18자리: 그 값을 `[1, last_page]` 로 자른다.
     - ASCII 숫자 19자리 이상: `last_page`.
     - 그 밖(빈 값·`+2`·`-1`·`1.5`·`1e3`·전각 `２`): 1.
   - `last_page = max(1, ceil(total / per_page))`.
   - 되돌리는 비용: `page` 함수 하나와 시험 벡터.
5. **목록 질의 셋**(스펙 3.4)
   - ① `SELECT bd.per_page FROM bd` — 0행이면 404 「게시판을 찾을 수 없습니다」.
   - ② `count(*)`.
   - ③ 쪽: 안쪽이 `p.id` 만 골라 `ORDER BY` + `LIMIT per_page OFFSET (page-1)*per_page` 한다. 바깥이 `posts`·`users` 를 잇고 같은 키로 다시 `ORDER BY` 한다.
   - 정렬 조각은 `p.is_pinned DESC` 뒤에 붙는다(고정 글이 맨 앞).
     - latest: `p.created_at DESC, p.id DESC`
     - views: `p.view_count DESC, p.id DESC`
     - title: `p.title, p.id`
   - 목록은 본문을 싣지 않는다(원문 86 7.12).
   - 되돌리는 비용: `Sort` 의 조각 셋. 질의 수를 줄이려면 ①·② 를 한 문장으로 합친다(P2B-1 의 3 이 2 로).
6. **글쓴이 이름**은 `NULLIF(u.display_name, '')` 다. `author_id` 가 NULL 이면 LEFT JOIN 으로 NULL 이다.
   - 이메일은 어떤 질의도 읽지 않는다(BQ25, NFR-212).
   - 화면 문구는 「이름 없음」이다.
7. **404 몸은 경로마다 하나다.**
   - 목록·작성: 「게시판을 찾을 수 없습니다」(`BoardController.NOT_FOUND`).
   - 보기·수정·삭제: 「글을 찾을 수 없습니다」(`PostsController.NOT_FOUND`). 질의 하나가 게시판 읽기·주소 묶음·공개 모드를 함께 보므로, 못 읽는 게시판도 같은 몸이다.
   - UUID 가 아닌 `{id}` 는 기존 관례대로 「찾을 수 없습니다」다(스펙 1.7). 존재를 가르지 않는다.
   - 되돌리는 비용: 문구 상수 하나(글 404 를 게시판 404 와 같은 문구로).
8. **조회수 응답은 DB 값이다.** 모아 쓰기 전의 셈을 더하지 않는다 — 원문 P-203 「최대 30초 늦게 보인다」와 같다.
   - 되돌리는 비용: 보기 응답에 메모리 셈을 더하는 한 줄.
9. **`Views` 의 모양**
   - `MailQueue` 의 수명 꼴을 따른다: `DisposableBean`, 데몬 플랫폼 스레드 하나.
   - 셈은 `ConcurrentHashMap<UUID, Long>` 의 `merge`·`remove` 다. 키마다 더하기와 꺼내기가 원자적이라 꺼내는 사이의 셈을 잃지 않는다. 스펙의 `LongAdder`·`@PreDestroy` 와 뜻은 같다.
   - 제한기는 `Views` 가 스스로 만든다: `new RateLimiter(Clock.systemUTC(), Duration.ofHours(1), 20_000)`. 시험은 그 인스턴스가 `rateLimiter`·`hourlyLimiter` 빈과 다른지를 직접 본다. 프로세스 안에서 키 2만 개를 채우는 것보다 결정적이고, 같은 클래스의 다른 조회수 시험을 막지 않는다.
   - flush 의 DB 오류는 WARN 하나를 남기고 그 셈을 버린다(`ponytail:` — 조회수는 정확성 요구가 낮다. 잃는 몫이 문제가 되면 다시 넣는다).
   - 되돌리는 비용: `Views` 한 파일 안.
10. **관문(`Unverified.blocks`)은 정상 흐름으로는 닿지 않는 겹이다.**
    - 인증 필수가 켜져 있으면 미인증 계정은 로그인이 403 이다(`LoginController`·`EmailVerification.loginBlocked`).
    - 끔 → 켬 저장은 미인증 계정의 세션을 끊는다(`SettingsController.CUT_UNVERIFIED`).
    - 그래서 닿는 길은 SQL 로 바뀐 설정·인증 상태와 경쟁뿐이다. 시험 준비는 이렇다(설정 행이 없으면 켬이 기본값 — `AuthSettings.of`).
      1. 인증한 계정으로 로그인한다.
      2. SQL 로 `email_verified_at = NULL` 로 바꾼다.
      3. 같은 세션으로 작성하면 403 이다.
      4. 설정 행 `('auth.email_verification_required', 'false')` 를 넣으면 201 이다.
      5. `finally` 에서 그 행을 지운다.
    - 결정 BQ26 의 「쓰기 지점에서 막는다」를 그대로 구현한다. 원문 86 1.14 의 겹이다.
11. **Ruling 후보(사용자 확인 전) — `allow_secret` 을 끈 게시판의 기존 비밀글 수정**(S-12 의 문언과 수정 화면이 부딪힌다)
    - 문언대로 하면 두 길 모두 나쁘다.
      - 수정의 `secret: true` 를 늘 422 로 하면, 기존 비밀글은 손대지 않은 저장도 422 다.
      - 화면이 체크 칸을 숨겨 `secret: false` 를 보내면, 비밀이 말없이 풀린다(BQ2 누설).
    - 정한 것
      - 서버: 수정의 422 는 「비밀이 아닌 글을 비밀로 바꿀 때」(`secret ∧ ¬allow_secret ∧ ¬p.is_secret`)만 낸다. 이미 비밀인 글은 `true` 면 그대로 비밀(204)이고, `false` 면 작성자가 푼다(204).
      - 화면: 수정 화면은 `allow_secret ∨ post.secret` 일 때 체크 칸을 보이고 지금 값으로 채운다.
    - 작성은 문언 그대로다(`secret ∧ ¬allow_secret` → 422).
    - 되돌리는 비용: 서버 조건 한 줄과 화면 조건 한 줄, 시험 둘.
12. **`allow_secret` 칸의 null**
    - 생성의 null 은 false 다.
    - 수정의 null 은 그대로다(`COALESCE(?::boolean, o.allow_secret)`, `SettingsController` N-21 과 같은 규칙). 그래서 기존 수정 본문(`BoardsApiTest`·`ReauthTargetsTest`)이 그대로 지난다.
    - `board.update` summary 의 칸 순서는 `name,slug,skin,per_page,allow_secret` 이다.
    - 되돌리는 비용: `COALESCE` 한 줄(null 을 false 로 — 그러면 기존 수정 본문이 비밀글 허용을 끈다).
13. **작성 중 게시판이 지워지는 경쟁은 404 다**(2-A2 해석 6 과 같은 처리).
    - INSERT 의 SQLState `23503` 만 404 「게시판을 찾을 수 없습니다」로 바꾼다. 다른 무결성 오류는 다시 던진다.
    - 시험은 `posts` 에 `BEFORE INSERT` 트리거를 달아 그 게시판을 지운다.
    - 되돌리는 비용: catch 하나(500 으로).
14. **칸 검사는 한 번에 모은다**(`BoardsController.errors` 와 같은 꼴, 판정 순서 1.10 의 422 칸 안).
    - `title`: `SiteName.error(raw, 200)`. 저장은 `SiteName.strip`.
    - `body_html`: `RichText.forSave`. 「본문을 입력하세요」(평문도 `img` 도 없음)는 이미 그 안에 있다.
      - 그 결과의 평문 `Jsoup.parseBodyFragment(html).body().text()` 가 50,000자를 넘으면 「50,000자 이하」다.
      - 저장하는 `body` 가 그 평문이다(BQ6).
    - `secret`: 해석 11.
    - 요청 레코드는 `title, bodyHtml, secret` 뿐이다. `secret` 의 null 은 false 다.
    - 되돌리는 비용: 평문 상한 문구 하나.
15. **`can.edit` 은 작성자만 참이다**(`COALESCE(p.author_id = a.uid, false)`). superuser 도 거짓이다 — 남의 글은 A-307(2-F) 몫이다. 수정·삭제의 SQL 술어도 같은 조건이다.
    - 되돌리는 비용: 술어 한 줄 — superuser 에게 열면 수정·삭제 WHERE 에도 같은 갈래를 더한다.
16. **`post_count` 는 `grant_count` 와 같은 상관 부질의다**(`SELECT count(*) FROM posts p WHERE p.board_id = b.id`). 스펙 3.4 는 「`GROUP BY`」라 적었으나 문장 하나라는 뜻은 같고, 기존 질의 모양을 따른다. 상태·비밀을 거르지 않는다 — 삭제 대화상자의 「함께 지워질 글」은 숨긴 글·비밀글까지다.
    - 되돌리는 비용: 부질의 한 줄.
17. **A-305 삭제 대화상자 문구**: 「/board/<slug> 게시판을 지웁니다. 글 <N>개와 범위 부여 <M>행이 함께 지워집니다. 이 주소를 가리키는 메뉴 항목은 남지만 공개 메뉴에서는 빠집니다」.
    - 서버 쪽 건수 검사·409 는 없다(BQ24).
    - 읽기 전용 `dl` 에는 「비밀글 허용」(예·아니요)과 「글」(N개)이 더해진다.
18. **`RichEditor` 이동 뒤 공개 쓰기 chunk 에 관리자 올리기 경로 글자가 실린다.**
    - `/api/admin/pages/media` 가 `RichEditor.tsx` 안에 있다. `canUpload` 가 거짓이라 닿지 않고, 2-E1(S-22)이 올리기를 함수 prop 으로 빼면 사라진다.
    - 기존 E2E 「올리기 표지가 든 공개 JS 0」은 `/`·`/about`·`/login` 만 본다. 그래서 그대로 지난다.
    - P2B-11 은 목록·보기에 두 표지가 없음을, 쓰기 화면에 편집기 표지가 있음을 단언한다.
    - `RichEditor.tsx` 머리 주석 「공개 묶음에 올리기 경로가 실리지 않게」는 「공개 목록·보기 묶음에」로 고친다.
19. **공개 글 캐시는 로그인·로그아웃이 지운다**(2-A2 해석 16 과 같은 빈칸 — 서버 `no-store` 만으로는 SPA 캐시가 남는다).
    - 쿼리 키는 모두 `["boards", …]` 아래에 둔다.
    - `useLogout`·`LoginPage` 가 `["menus"]` 옆에서 `removeQueries({ queryKey: ["boards"] })` 를 부른다. 두 곳 모두 그 뒤 다른 주소로 옮기므로 떠 있는 게시판 화면이 없다(`reset` 이 필요 없다).
    - 되돌리는 비용: 두 줄.
20. **2-A1 최종 검토 Minor 6(점검 강화)의 답 — 클래스 단위 소스 대조 하나.**
    - 처리기 매핑의 빈 형 가운데 소스 파일에 `BoardAccess.` 가 있는 클래스 집합이, `@BoardScope` 처리기를 가진 클래스 집합과 같다.
    - 표시 없이 술어를 쓰는 새 처리기 클래스(예: 2-F 검색)와 표시만 단 클래스를 잡는다.
    - 메서드·값 단위의 대조는 하지 않는다(`ponytail:` — 한 클래스 안에서 표시를 빠뜨린 처리기는 경로 대조 시험이 잡는다).
    - 되돌리는 비용: 시험 하나.
21. **「다른 슬러그」 열**(스펙 1.6, 2-A1 T6-3)
    - `OTHER_SLUG` 필터(`{slug}` 말고 `{` 가 하나 더 있는 경로)는 단건 GET 과 수정·삭제 POST 셋을 잡는다. 셋을 모두 넣는다.
    - 단건은 `BoardReadMatrixTest` 가 단언한다. 쓰기 둘은 `PostsApiTest` 「P2B_4_…」가 단언한다 — 쓰기 목록 `WRITE_PATHS` 에 경로 → 시험 클래스 이름으로 적는다(스펙 1.6 대조 시험 문장).
    - 「옮긴 글의 옛 슬러그」 칸은 공유 고정 데이터를 바꾸면 도착 게시판의 건수가 달라진다. 그래서 그 시험 안에서 옮기고 `finally` 에서 되돌린다.
    - 되돌리는 비용: 시험 데이터·목록 하나.
22. **목록 화면 모양** — 스펙 3.5 「표(휴대폰 폭은 줄 묶음)」.
    - `<ul>` 항목 하나가 글 하나다.
    - `sm` 이상에서는 CSS grid 로 제목·글쓴이·날짜·조회 네 칸이 표처럼 줄을 맞춘다. 머리 줄은 `aria-hidden` 이고, 칸마다 `sr-only` 이름표가 있다.
    - 그보다 좁으면 `flex flex-wrap` 으로 줄을 묶는다.
    - 제목과 글쓴이 이름(표시 이름은 100자까지)은 `[overflow-wrap:anywhere]` 다. 보기 화면의 제목·글쓴이 줄도 같다(`UsersPage` 선례, 2-A2 CI 320px 교훈 — Linux 글꼴에서만 넘친 일이 있다).
    - 되돌리는 비용: 목록 표시 부품 하나. `<table>` 로 바꾸면 휴대폰 폭의 줄 묶음을 따로 만들어야 한다.
23. **쪽 이동**(원문 P-203 「쪽 번호를 열 개씩」)
    - 번호는 10개 묶음이다(1–10, 11–20, …). 「처음」(1), 「이전」(쪽−1), 「다음」(쪽+1), 「마지막」이 있다.
    - 닿을 수 없는 단추(1쪽의 처음·이전, 마지막 쪽의 다음·마지막)는 그리지 않는다. 한 쪽뿐이면 쪽 이동이 없다.
    - 현재 쪽은 `aria-current="page"` 링크다. 목록은 `flex flex-wrap` 이다.
    - 링크는 `sort` 를 유지한다. 화면은 응답의 `page`(고친 값)를 현재 쪽으로 그린다.
    - 되돌리는 비용: `Pagination` 하나(창을 미끄러지게 바꾸면 번호 계산 한 줄).
24. **쓰기·수정 화면의 진입**
    - 익명(`me.data.user` 가 null)이면 요청 없이 `/login?next=<지금 경로>` 로 바꾼다(`MePage` 꼴).
    - 게시판이 404 이거나 `can.write` 가 거짓이면 「찾을 수 없습니다」다(서버 404 와 같은 뜻).
    - 수정은 글이 404 이거나 `can.edit` 이 거짓이면 같다.
    - 저장 중 401 은 `useSave` 의 기존 로그인 안내다.
    - 되돌리는 비용: 화면 분기 둘.
25. **편집기는 `PostEditPage` 의 lazy 경계 하나 뒤에 있다.** `App.tsx` 가 `PostEditPage` 를 lazy 로 싣고, 그 안에서 `RichEditorField` 는 정적 import 다. `PageEditPage` 처럼 둘째 경계를 두지 않는다 — 공개 index 묶음에 편집기가 없다는 것이 4.3-12 의 요구다.
    - 되돌리는 비용: lazy 한 줄(`PageEditPage` 꼴로 둘째 경계를 더한다).
26. **R1(로그인 요청자가 공개 API 에서 세션·`ActorQuery` 를 읽는다)이 글 API 로도 넓어진다.** 2-A1 R1·2-A2 R1 확장과 같은 항목이고 새 Ruling 이 아니다. 익명은 그대로 0 이다(P2B-1 이 본다). PR 메모에 함께 적는다.
27. **E2E 의 회원 계정은 SQL 로 만든다.** 설치한 admin 의 비밀번호 해시를 복사해 `email_verified_at = now()` 인 행을 넣는다. 메일함 흐름이 필요 없다.
    - IME 도우미 `compose` 는 `editor.spec.ts` 에서 `e2e/stack.ts` 로 옮겨 export 한다. Playwright 는 다른 `*.spec.ts` 를 import 하면 그 시험을 다시 등록한다.
    - 되돌리는 비용: E2E 준비 한 줄. 메일함 흐름(`setPasswordByLink`)으로 바꾸면 시험이 길어진다.

## 스펙·결정의 자리 가정 정정(코드에서 확인)

| 가정 | 실제 | 이 계획 |
|---|---|---|
| 3.3 작성 `@BoardScope(POST_WRITE)` | 작성 질의가 게시판 읽기도 본다(3.4). 1.5 규칙과 어긋난다 | 해석 2 |
| 3.4 「평문이 비고 `img` 도 없으면 422 「본문을 입력하세요」」 | `RichText.forSave` 가 이미 그 검사를 한다 | 해석 14 — 평문 50,000자만 더한다 |
| 1.10 관문 「미인증 계정의 작성은 403」 | 인증 필수가 켜져 있으면 미인증 계정은 로그인부터 403 이고, 켤 때 세션을 끊는다 | 해석 10 — 겹으로 두고 시험은 SQL 로 준비 |
| S-12 「`secret: true` 는 422, 기존 비밀글은 그대로」 | 수정 화면과 함께 보면 손대지 않은 저장이 422 이거나 비밀이 말없이 풀린다 | 해석 11(Ruling 후보) |
| 3.4 조회수 `LongAdder`·`@PreDestroy` | `MailQueue` 가 `DisposableBean`·데몬 스레드 꼴이다 | 해석 9 |
| 3.4 「`page` 가 정수가 아니면 1」 | 형 있는 질의 매개변수는 `ApiErrors` 가 400 이다 | 해석 4 |
| 3.4 A-304 「`GROUP BY`」 | 기존 `grant_count` 가 상관 부질의다 | 해석 16 |
| 3.5 「`RichEditor` 이동 — 동작 변경 없음」 | 공개 쓰기 chunk 에 관리자 올리기 경로 글자가 실린다 | 해석 18 |
| 1.6 「다른 슬러그」 열 = 단건 | 대조 시험의 필터가 수정·삭제 POST 도 잡는다 | 해석 21 |
| 12절 8항 바뀌는 시험 목록 | `BoardsApiTest`·`BoardsPage.test`·`BoardEditPage.test`·`PageEditPage*.test` 의 mock 경로가 없다 | 해석 1 |

## Review Focus

스펙이 함의하지만 완료 기준 시험이 직접 다루지 않는 다섯이다. 각 시험은 소유 Task 에 넣었다.

1. **같은 탭에서 로그아웃·로그인한 뒤 앞 사람의 게시판 캐시가 남지 않는다.**
   - 편집자가 본 비공개 게시판 목록·비밀글 제목이 다음 방문자에게 캐시로 보이면 BQ2 가 화면에서 무너진다.
   - → Task 6 「로그아웃하면_게시판_캐시가_지워진다」(`PublicShell.test`), 「로그인하면_게시판_캐시를_지운다」(`LoginPage.test`)
2. **`X-Forwarded-For` 를 바꿔 보내도 같은 IP 의 같은 글은 한 번만 센다**(조회수 부풀리기, `ClientIp` 한 곳). → Task 4 「X_Forwarded_For_를_바꿔_보내도_한_번만_센다」
3. **`page` 꼴 변형** — `+2`·`1e3`·전각 `２`·`-1`·`1.5`·빈 값은 1쪽이고, 25자리 수는 마지막 쪽이다. 어느 것도 400·500 이 아니다. → Task 2 「쪽_꼴_변형은_1쪽_또는_마지막_쪽이고_200」
4. **비밀글을 받지 않게 된 게시판의 기존 비밀글을 작성자가 고친다** — 그대로 저장하면 비밀이 유지되고(422 아님), 수정 화면은 체크된 칸을 보인다(해석 11). → Task 3 「비밀글을_받지_않게_된_게시판의_기존_비밀글은…」, Task 7 「비밀글을_받지_않게_된_게시판의_기존_비밀글_수정은_체크된_칸을_보인다」
5. **익명에게 게시판 범위 `post.write` 를 준다**(방문자 키라 R9 를 지난다) — `can.write` 는 거짓이고 작성은 401 이다(S-25). 고정 데이터에 이 행이 없으면 `a.uid IS NOT NULL` 을 빼는 변이가 Green 이다. → Task 2 「익명에게_post_write_를_줘도_can_write_는_거짓」, Task 3 「익명의_작성_수정_삭제는_401」

---

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리**
  - `git status` 가 깨끗하다.
  - `git branch --show-current` 는 `feat/phase2b-posts` 다(main `21f09e3` 에서 갈라짐, 이 계획 커밋 위). rebase·reset 하지 않는다.
- [ ] **Step 2: 번호·의존성**
  - `ls src/back/src/main/resources/db/migration` 의 마지막이 `V13__boards.sql` 이다. 이 PR 의 마이그레이션은 `V14__posts.sql` 하나다.
  - `git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 가 이 PR 동안 비어 있어야 한다.
- [ ] **Step 3: 기준선 빌드**
  - `cd src/front && nice -n 19 npm run build` 의 `index-*.js`·`AdminGate-*.js`·`RichEditor-*.js` kB 와 「larger than 500 kB」 줄 수를 스크래치에 적는다.
  - `dist/` 는 지운다.

---

## 백엔드 — 묶음 A(기반)

### Task 1: V14·관리 칸 — `posts`·`allow_secret`, A-304 글 수, A-305 비밀글 허용·삭제 문구 (스펙 3.2, 3.3 관리 두 행, 3.4 A-304·A-305, P2B-13·14, 해석 1·12·16·17)

**Files:**
- Create: `src/back/src/main/resources/db/migration/V14__posts.sql` — 스펙 3.2 의 SQL 그대로
- Modify
  - `board/BoardsController.java`
    - `SELECT` 에 `b.allow_secret` 과 `post_count` 부질의를 더한다.
    - 레코드 넷에 칸을 더한다. INSERT·UPDATE 에 `allow_secret` 을 넣는다.
    - summary 칸 순서를 해석 12 대로 한다. 삭제 주석의 「글 건수 확인(2-B)」을 「건수 확인은 화면 대화상자(BQ24)」로 고친다.
  - `src/front/src/features/admin/BoardsPage.tsx` — 열 「글」(「주소」 다음)
  - `src/front/src/features/admin/BoardEditPage.tsx` — 체크 「비밀글 허용」(만들기·편집), 읽기 전용 `dl` 두 줄, 삭제 대화상자 문구(해석 17)
- 시험
  - `MigrationTest.java` — :75·:272, 새 하나
  - `admin/SystemApiTest.java:61`
  - `board/BoardsApiTest.java` — :363·:378, 새 둘
  - `OpenApiFileTest.java:269-278`
  - `BoardsPage.test.tsx`·`BoardEditPage.test.tsx` — 해석 1 의 줄, 새 하나
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Produces
  - 표 `posts`(스펙 3.2 칸·인덱스 그대로), `boards.allow_secret boolean NOT NULL DEFAULT false`
  - `BoardItem(UUID id, String slug, String name, long grantCount, long postCount)`
  - `BoardDetail(UUID id, String slug, String name, String skin, int perPage, long grantCount, boolean allowSecret, long postCount)`
  - `CreateBoard(…, Boolean allowSecret)`, `BoardInput(…, Boolean allowSecret)` — null 규칙은 해석 12
  - 프런트 폼 칸 `allow_secret: boolean`(기본 false)

- [ ] **Step 1: 실패하는 시험**
  - `MigrationTest`
    - :75·:272 에 `"14"`.
    - 「P2B_14_공개_목록_부분_인덱스_셋은_INCLUDE_를_갖고_게시판_접두_질의가_조사_붙은_글을_찾는다」
      - `pg_get_indexdef` 로 `posts_board_pub_created_idx`·`_views_idx`·`_title_idx` 셋이 `INCLUDE (is_secret, author_id)` 와 `WHERE (status = 'published'::text)` 를 담는다.
      - 글 하나(제목 「공지」, 본문 「게시판을 새로 열었습니다」)를 SQL 로 넣는다.
      - `search_vector @@ to_tsquery('simple', '게시판:*')` 는 1건, `to_tsquery('simple', '게시판')` 은 0건이다(원문 30 실측 재확인 — 스펙 13절).
  - `SystemApiTest:61` 에 `"14"`.
  - `BoardsApiTest`
    - :363 의 기대는 `id, slug, name, grant_count, post_count` 다.
    - :378 의 기대는 `id, slug, name, skin, per_page, grant_count, allow_secret, post_count` 다.
    - 「P2B_13_목록과_상세의_글_수이고_게시판_삭제는_글을_CASCADE_로_지운다」
      - SQL 게시판 하나에 글 셋을 넣는다(숨김 하나 포함 — 관리 건수는 상태를 거르지 않는다).
      - 목록·상세의 `post_count` 는 3 이다.
      - 재인증 창 안에서 지우면 204 이고, 그 게시판의 `posts` 는 0행이다.
    - 「비밀글_허용은_만들기에서_기본_거짓이고_수정에서_빠지면_그대로_바뀌면_요약에_allow_secret」
      - `allow_secret` 없이 만들면 상세가 false 다.
      - `true` 로 수정하면 summary 가 `allow_secret` 이다.
      - 칸 없이 다시 수정하면 true 그대로이고, summary 는 `""` 다.
  - `OpenApiFileTest`
    - `BoardItem` 에 `post_count`, `BoardDetail` 에 `allow_secret`·`post_count`
    - `CreateBoard`·`BoardInput` 에 `allow_secret`
  - `BoardsPage.test` — 해석 1 줄. 기존 「목록은_이름_링크_주소_부여_행_수」는 「목록은_이름_링크_주소_글_수_부여_행_수」로 이름과 열 기대를 바꾼다.
  - `BoardEditPage.test`
    - 해석 1 줄: :79 본문 `{…, allow_secret: false}`, :121 본문 `{…, allow_secret: false}`, :136 문구는 해석 17(N=3·M=6).
    - 새 「비밀글_허용_체크는_상세의_값으로_채워지고_바꾸면_보낸다」
- [ ] **Step 2: Red** — `-Dtest='MigrationTest,SystemApiTest,BoardsApiTest'`
  - Expected: 판 13·`posts` 없음·칸 없음.
  - 프런트 두 파일은 열·체크·문구가 없어 실패한다.
- [ ] **Step 3: 구현 → Green**
  - `-Dtest='MigrationTest,SystemApiTest,BoardsApiTest,ReauthTargetsTest,OpenApiFileTest'`, `gen:api`
  - 프런트 두 파일 + `typecheck`
  - Expected: 실패 0.
- [ ] **Step 4: 변이** — 없음. 스키마와 관리 칸이다. 보안 판정이 없고, CASCADE 는 FK 가 한다.
- [ ] **Step 5: 커밋** `글 1: V14 posts·allow_secret, A-304 글 수, A-305 비밀글 허용과 삭제 대화상자의 글 수`

### Task 2: 공개 읽기 — 술어 조각·정의 API 칸·목록·보기 (스펙 1.2 ①·주소 묶음, 3.3 GET 셋, 3.4 목록·보기·보기 응답, P2B-1·2·9·10, P2B-7 의 `Set-Cookie`, S-25, 해석 2~8·15·26, Review Focus 3·5)

**Files:**
- Modify
  - `auth/BoardAccess.java` — `READABLE`, `postVisible`
  - `board/BoardController.java`
    - 질의에 `b.allow_secret` 과 `(a.uid IS NOT NULL AND <canOn(POST_WRITE, "b.id")>) AS can_write` 를 더한다.
    - 레코드를 바꾸고, 표시를 `@BoardScope({POST_READ, POST_WRITE})` 로 한다.
- Create: `board/PostsController.java`(GET 둘 — 쓰기는 Task 3, 조회수는 Task 4)
- 시험
  - Create `board/PostsApiTest.java`
  - Modify
    - `LauncherTest.java:69` — 셋
    - `board/BoardReadMatrixTest.java`
      - `PATHS` 에 `"GET /api/boards/{slug}/posts"`·`"GET /api/boards/{slug}/posts/{id}"`
      - `OTHER_SLUG` 에 `"GET /api/boards/{slug}/posts/{id}"`
      - 대조 시험을 Green 으로 유지한다(열은 Task 5).
    - `OpenApiFileTest.java`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: `BoardAccess.ACTOR`·`canOn`·`binds`, `BoardController.NOT_FOUND`, `RichText.clean`
- Produces
  - `public static final String READABLE` — 바인드는 `binds(actor, slug, …)` 순서다.
    ```
    , bd AS MATERIALIZED (SELECT b.id, b.per_page, b.allow_secret, <canOn(POST_READ_SECRET, "b.id")> AS read_secret
                          FROM boards b CROSS JOIN actor a WHERE b.slug = ? AND <canOn(POST_READ, "b.id")>)
    ```
  - `public static String postVisible(String p)` — 해석 3 의 식. 별칭 `bd`·`a` 가 본 질의에 있어야 한다.
  - `BoardController`: `record BoardCan(boolean write)`, `record PublicBoard(String slug, String name, String skin, int perPage, boolean allowSecret, BoardCan can)`
  - `PostsController`(패키지 전용 `@RestController`)
    - `static final String NOT_FOUND = "글을 찾을 수 없습니다"`
    - `enum Sort { LATEST, VIEWS, TITLE; String orderBy(); static Sort of(String raw) }` — 조각은 해석 5
    - `static long page(String raw, long lastPage)` — 해석 4
    - 레코드
      - `PostItem(UUID id, String title, String authorName, Instant createdAt, int viewCount, boolean pinned, boolean secret)`
      - `PostList(List<PostItem> items, long total, long page, long lastPage)`
      - `PostCan(boolean edit)`
      - `PostDetail(UUID id, String title, String bodyHtml, String authorName, Instant createdAt, Instant updatedAt, int viewCount, boolean pinned, boolean secret, PostCan can)`
    - `GET /api/boards/{slug}/posts` — `@RequestParam(required = false) String page, @RequestParam(required = false) String sort`. 질의 셋(해석 5)이다.
      - 건수·쪽 질의의 WHERE 는 `postVisible("p")` 하나다.
    - `GET /api/boards/{slug}/posts/{id}` — `@PathVariable UUID id`. 질의 하나 `ACTOR + READABLE + SELECT … FROM posts p JOIN bd … LEFT JOIN users u … CROSS JOIN actor a WHERE p.id = ? AND postVisible("p")` 다.
      - 0행이면 404 「글을 찾을 수 없습니다」다.
      - `body_html` 은 `RichText.clean` 을 지나 나간다.
      - `can.edit` 은 해석 15 다.
    - 404·응답 문구는 Global Constraints 표 그대로다. OpenAPI 에 200·404 를 단다.

- [ ] **Step 1: 실패하는 시험** — `PostsApiTest`
  - 고정물
    - `AuthFixture` 에 `pg_stat_statements` 를 올린다(`BoardsApiTest` 꼴).
    - 도우미
      - `board(slug, rows…)`: SQL 게시판 + 원문 15 2.4 공개·회원전용 행(글자)
      - `post(board, author, title, Map 칸)`: SQL INSERT RETURNING id. `body`·`body_html` 을 채운다.
      - `list(http, slug, query)`, `view(http, slug, id)`
  - 「목록은_발행된_글만_고정_글이_먼저이고_칸이_정확하다」
    - 응답 칸은 `items, total, page, last_page` 다.
    - 항목 칸은 `id, title, author_name, created_at, view_count, pinned, secret` 정확히다(본문·`search_vector`·이메일 없음 — 원문 86 7.12).
  - 「숨긴_글과_남의_비밀글은_목록_건수_보기에_없고_작성자와_read_secret_보유자에게는_있다」
    - 공개 게시판의 발행·숨김·비밀(작성자 W) 셋을 본다.
    - 익명·다른 회원: 목록 1건, `total` 1, 숨김·비밀 보기 404.
    - W: 2건·비밀 200.
    - 시험 역할(SQL, 그 게시판 범위 `post.read_secret`): 2건.
  - 「P2B_1_목록_한_쪽의_질의_수는_글_1개와_30개에서_같다_익명과_로그인_둘_다」
    - 쪽 20, 고정 글 셋이 섞인다.
    - 앱 질의 중 `%bd AS MATERIALIZED%` 를 담은 calls 증분이 1개·30개에서 같고 정확히 3 이다(목록 질의 셋은 모두 `READABLE` 로 시작한다. Task 4 뒤의 flush 문장은 잡히지 않는다).
    - 로그인 요청자는 `ActorQuery` 1 이 더해진다(`BoardReadMatrixTest.actorQueries` 꼴).
  - 「P2B_2_정렬은_허용_목록이고_밖이면_최신순이며_쪽은_고쳐_받는다」
    - `views`·`title` 순서. 고정 글이 1쪽 맨 앞이다.
    - `sort=created_at;drop` 은 200 최신순이다.
    - `page=0`·`abc` 는 1쪽이다. `999999999` 는 `page` 가 `last_page` 이고 항목이 그 쪽 것이다.
  - 「쪽_꼴_변형은_1쪽_또는_마지막_쪽이고_200」(Review Focus 3)
    - `+2`·`1e3`·`２`·`-1`·`1.5`·빈 값 → `page` 1
    - 25자리 → `last_page`
    - 모두 200
  - 「보기는_정화된_본문과_정확한_칸을_내보내고_DB_에_넣은_옛_HTML_도_정화된다」
    - SQL 로 `body_html` 에 `<p onclick="x">a</p><script>alert(1)</script>` 를 넣는다 → 응답 `body_html` 이 `<p>a</p>` 다.
    - 칸은 Global Constraints 의 보기 칸 정확히다. `can` 은 `{edit}` 하나다.
  - 「보기는_다른_게시판_슬러그와_옮긴_글의_옛_슬러그에서_없는_글과_같은_404」
    - 공개 게시판 A·회원전용 게시판 B. A 의 글을 B 슬러그로 → 404.
    - `UPDATE posts SET board_id = B` 뒤 A 슬러그로 → 404, B 슬러그로 → 200.
    - superuser 도 같다.
    - 404 몸(`instance` 뺌)은 없는 UUID 의 404 와 같다.
  - 「P2B_9_표시_이름이_빈_글쓴이와_지워진_글쓴이는_author_name_null_이고_응답에_이메일이_없다」
    - 이 시험 전용 계정을 만든다(공유 계정의 이름을 바꾸면 다른 시험과 얽힌다). 그 계정은 `display_name = ''` 이다. 다른 글은 SQL 로 `author_id = NULL` 로 둔다.
    - 목록·보기의 `author_name` 이 null 이다.
    - 응답 본문 문자열에 그 계정의 이메일이 없다.
  - 「게시판_응답의_allow_secret_과_can_write_는_이_게시판에서다」
    - 공개 프리셋 게시판: 회원은 `can.write` 참, 익명은 거짓.
    - `member post.read` 만 준 게시판: 회원도 거짓.
    - `allow_secret` 은 저장값이다.
  - 「익명에게_post_write_를_줘도_can_write_는_거짓」(Review Focus 5, S-25)
    - 그 게시판에 `anonymous post.read`·`post.write` 범위 행을 SQL 로 넣는다.
    - 익명 `can.write` 가 거짓이다. 같은 조각을 직접 돌리면 익명의 `canOn(POST_WRITE)` 은 참이다(시험이 뜻이 있다는 대조).
  - 「목록과_보기_응답에_Set_Cookie_가_없다」(P2B-7 의 일부) — 익명 요청의 응답 헤더에 `Set-Cookie` 가 없다.
  - 「can_edit_은_작성자만이고_superuser_도_거짓」
  - 기존
    - `LauncherTest:69` 를 `comment.write, comment.moderate, post.moderate` 로 바꾼다.
    - `OpenApiFileTest`
      - 경로 목록에 `/api/boards/{slug}/posts`·`/api/boards/{slug}/posts/{id}` 를 정렬 자리에 넣는다.
      - `PublicBoard` 칸은 `slug, name, skin, per_page, allow_secret, can` 이고, `BoardCan(write)` 이다.
      - `PostList`·`PostItem`·`PostDetail`·`PostCan` 칸, 두 경로의 200·404 를 단언한다.
- [ ] **Step 2: Red** — `-Dtest='PostsApiTest,LauncherTest'`. Expected: 경로 없음 404·칸 없음·WARN 다섯.
- [ ] **Step 3: 구현 → Green** — `-Dtest='PostsApiTest,LauncherTest,BoardReadMatrixTest,OpenApiFileTest'`, `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩, 되돌린다)
  - `postVisible` 에서 `p.status = 'published' AND` 빼기 → 숨김 시험 Red
  - `p.author_id = a.uid OR` 빼기 → W 의 비밀글 Red
  - `READABLE` 의 `read_secret` 을 `canOn(POST_READ, …)` 로 → 다른 회원에게 비밀글 Red
  - 건수 질의의 WHERE 를 `p.status = 'published'` 만으로 → `total` Red
  - `Sort.of` 를 거치지 않고 요청 문자열을 `ORDER BY` 에 → P2B_2 Red
  - `page` 고치기를 빼고 요청 값으로 OFFSET → P2B_2 Red
  - 보기 질의를 `bd` 대신 `p.id = ?` + 게시판 읽기만으로 → 다른 슬러그 시험 Red
  - 보기의 `RichText.clean` 빼기 → 정화 시험 Red
  - `can_write` 의 `a.uid IS NOT NULL AND` 빼기 → Review Focus 5 Red
  - 글쓴이 이름을 `coalesce(NULLIF(u.display_name, ''), u.email)` 로 → P2B_9 Red
- [ ] **Step 5: 커밋** `글 2: 공개 읽기 — 게시판 CTE·공개 모드 조각 하나, 목록(정렬·쪽 고쳐 받기·전체 N건)과 보기(주소 묶음·정화), 정의 API 의 allow_secret·can.write`
- [ ] **Step 6: 묶음 A 끝 — 백엔드 전체** `cd src/back && nice -n 19 mise x -- ./mvnw -q -B test`. 통과·실패 숫자를 적는다. 해석 1 표 밖의 기존 시험이 깨지면 멈추고 보고한다.

## 백엔드 — 묶음 B(흐름)

### Task 3: 쓰기 — 관문·작성·수정·삭제 (스펙 1.10, 3.3 POST 셋, 3.4 작성·수정·삭제, P2B-3·4·5 끝·6·8, S-3·S-11·S-12, BQ6·BQ26, 해석 10·11·13·14·21, Review Focus 4·5)

**Files:**
- Create: `src/back/src/main/java/dev/ondolithj/shared/Unverified.java`
- Modify: `board/PostsController.java` — POST 셋
- 시험
  - `board/PostsApiTest.java` — 새 열둘
  - `board/BoardReadMatrixTest.java` — `WRITE_PATHS`, `OTHER_SLUG` 에 쓰기 둘, 대조 시험이 `PATHS ∪ WRITE_PATHS.keySet()` 과 비교
  - `OpenApiFileTest.java`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: `READABLE`·`postVisible`·`binds`(Task 2), `RichText.forSave`, `SiteName`, `AuthSettings.read`, `FieldErrors`·`Refused`
- Produces
  - `public final class Unverified`
    - `public static final String MESSAGE = "이메일을 확인한 뒤 쓸 수 있습니다"`
    - `public static boolean blocks(JdbcClient jdbc, UUID userId)` = `AuthSettings.read(jdbc).verificationRequired()` ∧ 그 계정의 `email_verified_at IS NULL`
  - 레코드: `PostInput(String title, String bodyHtml, Boolean secret)`, `PostCreated(UUID id)`
  - `POST /api/boards/{slug}/posts` → 201 `PostCreated`. 차례(스펙 1.10)
    1. `ACTOR SELECT b.id, b.allow_secret FROM boards b CROSS JOIN actor a WHERE b.slug = ? AND <canOn(POST_READ)> AND <canOn(POST_WRITE)>` — 0행이면 404 「게시판을 찾을 수 없습니다」
    2. `Unverified.blocks(jdbc, actor.id())` 이면 403 `MESSAGE`
    3. 칸 검사 422(해석 14·11)
    4. `INSERT INTO posts (board_id, author_id, title, body, body_html, is_secret) … RETURNING id` — `board_id` 는 ① 의 값, `author_id` 는 세션이다. SQLState `23503` 은 404(해석 13).
  - `POST /api/boards/{slug}/posts/{id}` → 204
    1. `ACTOR + READABLE + SELECT p.is_secret, bd.allow_secret FROM posts p JOIN bd ON bd.id = p.board_id CROSS JOIN actor a WHERE p.id = ? AND p.author_id = a.uid AND postVisible("p")` — 0행이면 404
    2. 칸 검사 422
    3. `ACTOR + READABLE + UPDATE posts p SET title = ?, body = ?, body_html = ?, is_secret = ?, updated_at = now() FROM bd CROSS JOIN actor a WHERE p.board_id = bd.id AND p.id = ? AND p.author_id = a.uid AND postVisible("p")` — 0행이면 404(그사이 지워지거나 숨겨짐)
    - 관문은 부르지 않는다(BQ26 의 목록, S-11).
  - `POST /api/boards/{slug}/posts/{id}/delete` → 204
    - `ACTOR + READABLE + DELETE FROM posts p USING bd, actor a WHERE p.board_id = bd.id AND p.id = ? AND p.author_id = a.uid AND postVisible("p") RETURNING p.id` — 0행이면 404
  - 작업 로그를 부르지 않는다(스펙 1.8). 그래서 `@Transactional` 규칙에 닿지 않는다 — 문장 하나씩이다.
  - `BoardReadMatrixTest.WRITE_PATHS = Map.of("POST /api/boards/{slug}/posts", "PostsApiTest", "POST /api/boards/{slug}/posts/{id}", "PostsApiTest", "POST /api/boards/{slug}/posts/{id}/delete", "PostsApiTest")` — 대조 시험이 값의 클래스가 `dev.ondolithj.board` 에 있는지도 본다.

- [ ] **Step 1: 실패하는 시험** — `PostsApiTest`(공개 프리셋 게시판 `ps-w`·회원전용 `ps-m`·비공개, 회원 W·다른 회원 M)
  - 「P2B_6_인증_필수_켬_미인증_계정의_작성은_403_끄면_201_인증한_계정은_켬에도_201」(해석 10)
    - 인증한 W 로 로그인 → SQL `email_verified_at = NULL` → 작성 403 `MESSAGE`, 글 0행
    - 설정 `false` 행 → 같은 세션 201
    - `finally` 에서 설정 행을 지우고 `email_verified_at = now()` 로 되돌린다.
    - 다른 인증한 회원은 켬(기본)에서 201 이다.
  - 「판정_순서는_404_관문_422이고_못_쓰는_게시판은_미인증_계정에게도_틀린_본문에도_404」
    - 미인증으로 만든 세션(위와 같은 준비)으로 비공개 게시판에 틀린 본문(제목 빈 값)을 보낸다 → 404 「게시판을 찾을 수 없습니다」.
    - 같은 세션으로 `ps-w` 에 틀린 본문 → 403(관문이 422 보다 앞이다).
  - 「읽기만_되는_게시판의_작성은_404」 — `member post.read` 만 있는 게시판. 404 몸이 없는 슬러그의 404 와 같다.
  - 「P2B_8_저장된_본문은_forSave_를_지난_것이고_평문은_text_이며_넘치는_값은_422」
    - 저장된 `body_html` 이 `RichText.forSave` 의 `Ok.html()` 과 같다. `body` 는 그 jsoup 평문이다.
    - 422 칸
      - 평문 50,001자(`<p>` + 「가」×50,001 + `</p>`) → `body_html` 「50,000자 이하」
      - `<p> </p>` → 「본문을 입력하세요」
      - 제목 201자, 제목 `"a\u0007"` → `title`
    - 거절 뒤 글 행 수가 그대로다.
  - 「벡터_입력을_저장하면_저장값과_보기_응답이_server_와_같다」(BQ6 짝 시험, `PagesApiTest` 「벡터_입력을_저장하면…」 꼴)
    - `vectors.json` 줄마다 `"<p>z</p>" + input` 으로 작성한다.
    - 저장값과 보기 응답이 `"<p>z</p>" + server` 와 같다.
  - 「P2B_3_작성과_수정_본문의_board_id_author_id_status_is_pinned_view_count_는_반영되지_않는다」
    - 본문에 다섯 칸(다른 게시판 id, 다른 회원 id, `hidden`, `true`, 99)을 더해 보낸다.
    - 행이 `ps-w`·W·`published`·false·0 이다.
  - 「P2B_4_남의_글_없는_글_다른_게시판_경로_옮긴_자기_글의_옛_슬러그_숨긴_자기_글_못_읽게_된_게시판의_자기_글의_수정_삭제는_같은_404이고_행이_그대로」
    - 수정·삭제마다 여섯 경우를 본다. 404 몸(`instance` 뺌)이 하나다.
    - 행(`view_count` 뺀 칸)이 그대로다.
    - superuser(admin)의 다른 슬러그 수정·삭제도 404 다.
    - 「못 읽게 된」은 그 게시판의 `member post.read` 행을 SQL 로 지운다(S-3).
  - 「비밀글을_받지_않는_게시판에_secret_true_작성은_422」(P2B-5 끝) — `errors.secret` 「비밀글을 받지 않는 게시판입니다」, 글 0행.
  - 「비밀글을_받지_않게_된_게시판의_기존_비밀글은_secret_true_로_고쳐도_비밀이고_false_면_풀리며_비밀_아닌_글을_비밀로는_422」(Review Focus 4, 해석 11)
    - `allow_secret` true 에서 비밀글을 쓴다 → SQL 로 false.
    - 그 글을 `secret: true` 로 수정 → 204, 그대로 비밀
    - `secret: false` → 204, 풀림
    - 비밀 아닌 다른 글을 `secret: true` 로 → 422
  - 「작성_중_게시판이_지워지면_500_이_아니라_404」(해석 13)
    - `BEFORE INSERT ON posts FOR EACH ROW WHEN (NEW.board_id = '<X>')` 트리거 함수가 `DELETE FROM boards WHERE id = NEW.board_id` 다.
    - 작성 → 404 「게시판을 찾을 수 없습니다」, 글 0행
    - `finally` 에서 트리거·함수를 지운다.
  - 「본인_수정은_204_updated_at_이_바뀌고_본인_삭제는_204_행이_없으며_둘_다_작업_로그가_없다」
  - 「익명의_작성_수정_삭제는_401」(Review Focus 5 — Task 2 의 익명 `post.write` 게시판에서도 401)
  - `BoardReadMatrixTest`
    - `WRITE_PATHS` 를 더한다.
    - `OTHER_SLUG` = 단건 GET·수정 POST·삭제 POST.
    - 대조 시험이 `scoped == PATHS ∪ WRITE_PATHS.keySet()` 이고, 각 값이 `Class.forName("dev.ondolithj.board." + 값)` 으로 있다.
  - `OpenApiFileTest`
    - 경로 목록에 `/api/boards/{slug}/posts/{id}/delete` 를 더한다. `/api/boards/{slug}/posts` 는 이제 get·post 다.
    - `PostInput(title, body_html, secret)`·`PostCreated(id)` 칸을 단언한다.
- [ ] **Step 2: Red** — `-Dtest='PostsApiTest,BoardReadMatrixTest'`. Expected: POST 처리기가 없어 실패, 대조 시험이 쓰기 경로를 못 찾는다.
- [ ] **Step 3: 구현 → Green** — `-Dtest='PostsApiTest,BoardReadMatrixTest,OpenApiFileTest'`, `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩)
  - 작성의 `Unverified.blocks` 호출 빼기 → P2B_6 Red
  - 관문을 존재 확인 앞으로 → 판정 순서 시험 Red
  - `blocks` 가 설정을 보지 않음 → P2B_6 「끄면 201」 Red
  - `blocks` 가 인증 여부를 보지 않음 → P2B_6 「인증한 계정 201」 Red
  - 작성 질의의 `canOn(POST_WRITE)` → `canOn(POST_READ)` → 읽기만 되는 게시판 Red
  - 수정·삭제의 `p.author_id = a.uid` 빼기 → P2B_4 남의 글 Red
  - 수정·삭제를 `bd` 대신 `posts` 를 id 로만 → P2B_4 다른 경로·옛 슬러그 Red
  - 수정의 `postVisible` 빼기 → P2B_4 숨긴 자기 글 Red
  - `forSave` 결과 대신 요청 문자열 저장 → 벡터 시험 Red
  - `body` 에 HTML 저장 → P2B_8 Red
  - 작성의 `allow_secret` 검사 빼기 → 422 시험 Red
  - 수정 비밀 규칙을 문언대로(`secret ∧ ¬allow_secret`) → Review Focus 4 Red
  - `23503` 처리 빼기 → 경쟁 시험 500 Red
- [ ] **Step 5: 커밋** `글 3: 쓰기 — 작성(404·관문 403·422 차례, 정화·평문, 비밀글 허용), 본인 수정·삭제(주소 묶음·소유·공개 모드 술어), 인증 전 계정 관문`

### Task 4: 조회수 — 전용 제한기와 30초 모아 쓰기 (스펙 3.4 조회수, P2B-7, BQ21, S-10, R2-6·R2-22, 해석 8·9, Review Focus 2)

**Files:**
- Create: `board/Views.java`
- Modify: `board/PostsController.java` — 보기가 행을 찾은 뒤 `views.hit(ClientIp.of(request), id)`
- 시험: `board/PostsApiTest.java` — 새 일곱

**Interfaces:**
- Produces: `@Component class Views implements DisposableBean`
  - `Views(JdbcClient jdbc)` — 전용 제한기 `final RateLimiter limiter`(패키지 전용)와 데몬 스레드 하나의 `ScheduledExecutorService`(`Thread.ofPlatform().daemon().name("view-flush")`, 30초 고정 간격으로 `flush()`)를 만든다.
  - `void hit(String ip, UUID postId)` — 키 `ip + "|" + postId`, `limiter.hit(key, 1).allowed()` 일 때만 `counts.merge(postId, 1L, Long::sum)`
  - `void flush()`(패키지 전용) — 키마다 `counts.remove` 로 꺼내 `jdbc` 일괄 `UPDATE posts SET view_count = view_count + ? WHERE id = ?`. 오류는 WARN(해석 9).
  - `destroy()` — 스케줄러 `shutdown` + 짧은 `awaitTermination` 뒤 마지막 `flush()`
  - 클래스 주석에 `ponytail:` 두 줄
    - 비정상 종료 때 최대 30초 몫을 잃는다.
    - IP 는 `ClientIp` 한 곳이고, 프록시 뒤에서는 한 IP 로 뭉친다(D86 1.12, Phase 4 배포 전).

- [ ] **Step 1: 실패하는 시험** — `PostsApiTest`(시험마다 새 글)
  - 「P2B_7_같은_IP_가_같은_글을_두_번_열면_flush_뒤_1_만_오른다」 — HTTP 두 번 → `flush()` → 1(그 전 값은 단언하지 않는다 — 배경 타이머와 경주한다)
  - 「hit_는_바로_쓰지_않고_flush_가_쓴다」 — `new Views(jdbc)` 따로 만든 인스턴스에 `hit` → DB 그대로 → `flush()` → +1 → `destroy()`(새 인스턴스의 첫 타이머는 30초 뒤라 결정적이다)
  - 「못_읽는_요청자의_404_는_세지_않고_제한기_키도_쓰지_않는다」 — W 의 비밀글
    - 익명이 열면 404다. 그다음 W 가 같은 IP 로 열면 200 이다.
    - `flush()` 뒤 1 이다(404 가 셌으면 2, 키를 썼으면 0).
  - 「X_Forwarded_For_를_바꿔_보내도_한_번만_센다」(Review Focus 2) — 익명이 `X-Forwarded-For: 10.0.0.1`·`10.0.0.2` 로 두 번 → `flush()` 뒤 1
  - 「다른_IP_와_다른_글은_따로_센다」 — 빈의 `hit("10.0.0.1", a)`·`hit("10.0.0.2", a)`·`hit("10.0.0.1", b)` → `flush()` 뒤 a 2, b 1
  - 「destroy_는_남은_셈을_쓴다」
    - `new Views(jdbc)` 에 `hit` 하고 `destroy()` → DB +1
    - `DisposableBean.class.isAssignableFrom(Views.class)` 다(스프링이 닫을 때 부르는 근거).
  - 「조회수_제한기는_가입_재설정의_제한기와_다른_인스턴스다」(S-10, R2-6) — 컨텍스트 `Views` 의 `limiter` 가 `rateLimiter`·`hourlyLimiter` 빈과 `isNotSameAs`
- [ ] **Step 2: Red** — `-Dtest='PostsApiTest'`. Expected: `Views` 가 없어 컴파일 실패 → 셈이 오르지 않는다.
- [ ] **Step 3: 구현 → Green** — 같은 명령. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩)
  - `hit` 를 질의 앞으로(행 유무와 무관하게) → 404 시험 Red
  - 키를 `ip` 만 → 다른 글 Red
  - 키를 `postId` 만 → 다른 IP Red
  - 생성자가 `@Qualifier("hourlyLimiter") RateLimiter` 를 받아 쓰기 → 인스턴스 시험 Red
  - `destroy` 의 `flush()` 빼기 → destroy 시험 Red
  - `ClientIp.of` 대신 `X-Forwarded-For` 첫 값 → Review Focus 2 Red
- [ ] **Step 5: 커밋** `글 4: 조회수 — (IP, 글) 한 시간 거르기를 전용 제한기로, 30초 모아 쓰기, 닫을 때 남은 셈 쓰기, 읽은 글만 센다`

### Task 5: 읽기 시험 표 2-B 열 — 목록·건수·단건·`can.write`·다른 슬러그·옮긴 글, 점검 강화 (스펙 1.6, P2B-5, Review Focus(스펙 12절) 1, 2-A1 T6-3·Minor 6, 해석 20·21)

**Files:**
- Modify
  - `src/back/src/test/java/dev/ondolithj/board/Expect.java`
    - `canWrite`, `listed` 를 더한다.
    - `grants()` 에 S-25 행 하나를 더한다: `anonymous post.write PUBLIC`(방문자 키라 R9 를 지난다). 이 행이 없으면 N·I 조건이 판정에 아무 일도 하지 않아, 구현의 `a.uid IS NOT NULL` 빼기와 `canWrite` 의 N·I 빼기가 모두 Green 이다(Review Focus 5). 손으로 쓴 기존 표 셋은 `post.read` 만 보므로 그대로다.
    - 클래스 주석에 「`can.write` 는 로그인 ∧ `post.write`(S-25)」를 적는다.
  - `src/back/src/test/java/dev/ondolithj/board/BoardReadMatrixTest.java`
    - 고정 글, 손으로 쓴 `CAN_WRITE` 표, 열 다섯, 소스 대조 하나
    - 「정의_API_는…」에 `can.write` 단언

**Interfaces:**
- Consumes: Task 2·3 의 경로와 응답 칸
- Produces(시험 안)
  - `static boolean canWrite(Who w, Board b)` = `w != N ∧ w != I ∧ canOn(w, "post.write", b)` — 입력은 모두 `Expect` 안의 글자다(R2-3).
  - `static long listed(Who w, Board b)` = `{PUBLISHED, HIDDEN, SECRET}` 가운데 `publicPost(w, b, p)` 인 수(게시판마다 셋을 하나씩 둔 고정 데이터의 건수. MISSING 은 `boardRead` 가 거짓이라 0)
  - 고정 글 `Map<Board, Map<Post, UUID>> POSTS`
    - `start()` 에서 계정 뒤에 넣는다.
    - 대상 게시판: MISSING 을 뺀 다섯(PUBLIC·MEMBERS·PRIVATE·NONE·Z). Z 에도 넣어야 O 의 Z 목록 건수가 `listed` 와 맞는다.
    - 글: PUBLISHED, HIDDEN(`status = 'hidden'`), SECRET(`is_secret`). 작성자는 모두 W 다.
    - DELETED 는 넣은 뒤 지운 id 다.
  - 손으로 쓴 표 `CAN_WRITE`(열 `COLS`)
    - PUBLIC `×○○○○○○○○`
    - MEMBERS `×○○○○○○○○`
    - PRIVATE `××××××○○○`
    - NONE `××××××○○○`
    - MISSING `×××××××××`

- [ ] **Step 1: 시험**(구현이 이미 있으므로 Green 으로 시작한다 — Red 는 Step 3 의 변이로 본다)
  - 「판정_함수가_손으로_쓴_can_write_표와_같다」
  - 「정의_API_는_요청자_열_모두에서_판정_함수와_같다」 — 200 이면 `can.write == Expect.canWrite(w, b)` 를 더한다.
  - 「목록은_요청자_열_모두에서_판정_함수와_같다」
    - 요청자 열 열 개(I 는 요청마다 세션) × 게시판 여섯을 돈다.
    - 200 은 `Expect.boardRead` 와 같다. 404 몸은 없는 게시판의 몸과 같다.
    - 200 이면 항목 id 집합 = `{POSTS[b][p] | publicPost}` 이고, `total == listed(w, b)` 다.
    - 어긋난 칸을 모아 비었음을 단언한다.
  - 「단건은_요청자_열_모두에서_판정_함수와_같고_404_몸은_하나다」
    - 다섯 게시판 × 네 상태다. 200 은 `Expect.publicPost` 와 같다.
    - 404 몸은 「없는 UUID」 404 와 같다.
  - 「다른_슬러그로_부른_단건은_모든_칸_404」
    - PUBLIC 의 글은 MEMBERS 슬러그로, 나머지는 PUBLIC 슬러그로 부른다(스펙 1.6).
    - 요청자 열 열 개 × 고정 글 전부(지운 id 포함)다.
  - 「옮긴_글의_옛_슬러그는_모든_칸_404이고_새_슬러그는_판정_함수와_같다」(해석 21)
    - 시험 안에서 PUBLIC·PUBLISHED 글을 `UPDATE posts SET board_id = <MEMBERS>` 로 옮긴다.
    - `mx-public` 은 모든 칸이 404 다. `mx-members` 는 `publicPost(w, MEMBERS, PUBLISHED)` 와 같다.
    - `finally` 에서 되돌린다.
  - 「BoardAccess_를_쓰는_처리기_클래스와_BoardScope_처리기_클래스가_같다」(해석 20)
    - `RequestMappingHandlerMapping` 의 처리기 빈 형마다 `src/main/java/<패키지 경로>/<이름>.java` 를 읽는다.
    - `BoardAccess.` 를 담은 집합과 `@BoardScope` 메서드를 가진 집합이 같다.
    - 지금은 `BoardController`·`PostsController`·`MenuController` 다.
- [ ] **Step 2: 실행** — `-Dtest='BoardReadMatrixTest'`. Expected: 모두 통과. 걸린 시간을 스크래치에 적는다(R2-18).
- [ ] **Step 3: 변이**(구현에 하나씩 — 시험 표가 독립으로 잡는지)
  - `postVisible` 의 status 빼기 → 목록·단건 열 Red
  - 비밀 조건의 작성자 갈래 빼기 → W 열 Red
  - `read_secret` 을 `canOn(POST_READ, …)` 로 → M·O 의 공개·비밀 칸 Red
  - 보기 질의를 `bd` 대신 id 로만 → 다른 슬러그·옛 슬러그 Red
  - `PostsController` 보기의 `@BoardScope` 지우기 → 경로 대조·소스 대조 Red
  - 정의 API `can_write` 의 `a.uid IS NOT NULL AND` 빼기 → 정의 API 열의 N·I 공개 칸 Red
  - `Expect.canWrite` 에서 N·I 조건 빼기 → 손으로 쓴 `CAN_WRITE` 표의 PUBLIC N 칸 Red
- [ ] **Step 4: 멈추고 보고하는 조건**
  - 손으로 쓴 표 넷은 판정 함수와 같은데 HTTP 열이 어긋나면, 표나 `Expect` 를 고치지 않는다.
  - 원인이 2-B 코드의 술어 실수로 분명하면 이 Task 에서 고치고 결과 절에 적는다.
  - 스펙과 부딪히면 멈추고 보고한다.
- [ ] **Step 5: 커밋** `글 5: 읽기 시험 표 — 목록·전체 N건·단건·can.write·다른 슬러그·옮긴 글 열, can.write 손 표, BoardAccess 와 BoardScope 클래스 대조`
- [ ] **Step 6: 묶음 B 끝 — 백엔드 전체** `cd src/back && nice -n 19 mise x -- ./mvnw -q -B test`. 숫자를 적는다. `BoardReadMatrixTest` 의 클래스 시간을 적는다.

## 프런트 — 묶음 C(화면·마감)

### Task 6: 공개 목록·보기 화면, 쪽 이동, 게시판 캐시 (스펙 3.5 목록·보기·경로 둘, P2B-9 화면, 해석 19·22·23, Review Focus 1)

**Files:**
- Create
  - `src/front/src/features/boards/queries.ts`
  - `src/front/src/features/boards/Pagination.tsx`, `Pagination.test.tsx`
  - `src/front/src/features/boards/BoardListPage.tsx`, `BoardListPage.test.tsx`
  - `src/front/src/features/boards/PostView.tsx`, `PostView.test.tsx`
- Modify
  - `src/front/src/app/App.tsx` — `/:slug` 위에 `/board/:slug`·`/board/:slug/:id`
  - `src/front/src/features/auth/useMe.ts`(`useLogout`)·`LoginPage.tsx` — `removeQueries({ queryKey: ["boards"] })` 한 줄씩
  - 시험: `App.test.tsx`·`LoginPage.test.tsx`·`PublicShell.test.tsx` 에 하나씩

**Interfaces:**
- Consumes: `schema.d.ts` 의 `PublicBoard`·`PostList`·`PostDetail`(Task 2), `PAGE_TEMPLATES`·`templateOf`, `RichHtml`, `NotFound`, `useSite`, `useSave`·`ConfirmButton`·`useNotice`(기존)
- Produces
  - `queries.ts`
    - `validSlug(s: string): boolean` — 64자 이하, `^[a-z0-9][a-z0-9-]*$`
    - `validId(s: string): boolean` — 소문자 UUID 꼴
    - `useBoard(slug)` → 키 `["boards", slug]`, 404 면 `null`
    - `usePosts(slug, page: string | null, sort: string | null)` → `["boards", slug, "posts", page ?? "", sort ?? ""]`
    - `usePost(slug, id)` → `["boards", slug, "post", id]`, 404 면 `null`
  - `Pagination({ page, lastPage, href }: { page: number; lastPage: number; href: (p: number) => string })` — 해석 23
  - 화면 문구(고정)
    - 목록
      - h1 = 게시판 이름. `<title>` 은 `이름 – 사이트`.
      - 「전체 N건」, 정렬 고르기 이름표 「정렬」(「최신순」·「조회순」·「제목순」)
      - 글이 없으면 「글이 없습니다」
      - 머리 줄 「제목」「글쓴이」「날짜」「조회」(해석 22). 날짜는 `toLocaleDateString()`.
      - 표시 「공지」·「비밀글」(글자), 이름이 없으면 「이름 없음」
      - `can.write` 면 「글쓰기」 링크(`/board/<slug>/write`)
      - 쪽 이동 `nav` 이름 「쪽 이동」
      - 불러오기 실패는 「게시판을 불러오지 못했습니다」
    - 보기
      - h1 = 제목. 글쓴이·`toLocaleString()`·「조회 N」, 「비밀글」 글자, 「목록」 링크
      - `can.edit` 면 「수정」 링크와 「삭제」 `ConfirmButton`
        - 대화상자 제목 「글을 지울까요?」, 설명 「이 글을 지웁니다. 되돌릴 수 없습니다」
        - 성공하면 목록으로, 알림 「글을 지웠습니다」
      - 불러오기 실패는 「글을 불러오지 못했습니다」
    - 형식이 틀린 슬러그·id 와 404 는 `NotFound` 다(요청하지 않는다 — `PageView` 꼴).
  - 게시판 `<main>` 은 `PAGE_TEMPLATES[templateOf(board.skin)].main` 이다.

- [ ] **Step 1: 실패하는 시험**
  - `Pagination.test`
    - 「번호는_열_개씩_묶음이고_현재_쪽은_aria_current」 — 15/37 → 번호 11~20. 처음→1·이전→14·다음→16·마지막→37 의 `href`.
    - 「첫_쪽과_마지막_쪽에서는_닿을_수_없는_단추를_그리지_않는다」
    - 「한_쪽뿐이면_쪽_이동이_없다」
    - 「목록은_줄바꿈된다」 — `flex`·`flex-wrap`(2-A2 CI 교훈)
  - `BoardListPage.test`
    - 「목록은_제목_링크_글쓴이_날짜_조회이고_공지와_비밀글은_글자」
    - 「이름_없는_글쓴이는_이름_없음」(P2B-9 화면)
    - 「제목은_글자로_그리고_제목과_글쓴이는_줄바꿈된다」 — 제목 `<img src=x onerror=alert(1)>` 이 글자로 보이고 `img` 요소가 없다. 제목 링크와 글쓴이 칸이 `[overflow-wrap:anywhere]` 다.
    - 「can_write_면_글쓰기_링크가_있고_아니면_없다」
    - 「주소의_page_sort_를_그대로_보내고_응답의_page_를_현재_쪽으로_그린다」 — `?page=999` → 응답 page 4 → `aria-current` 가 4
    - 「정렬을_고르면_주소의_sort_가_바뀌고_page_가_빠진다」
    - 「게시판_404_면_찾을_수_없습니다이고_형식이_틀린_슬러그는_요청하지_않는다」
    - 「모양은_게시판_skin_의_main_클래스」
  - `PostView.test`
    - 「본문은_RichHtml_로_정화해_그린다」 — `<script>` 가 없다.
    - 「can_edit_이면_수정_링크와_삭제_삭제는_묻고_POST_하나_뒤_목록으로_알림」
    - 「can_edit_이_거짓이면_수정_삭제가_없다」
    - 「404_면_찾을_수_없습니다이고_형식이_틀린_id_는_요청하지_않는다」
  - `App.test` 「운영_상태에서_board_슬러그는_페이지가_아니라_게시판_목록이다」 — `/api/pages/…` 요청이 없다.
  - `LoginPage.test` 「로그인하면_게시판_캐시를_지운다」 — `["boards", "x"]` 데이터를 미리 넣고, 로그인 204 뒤 `getQueryData` 가 `undefined` 다.
  - `PublicShell.test` 「로그아웃하면_게시판_캐시가_지워진다」(Review Focus 1) — 같은 꼴.
- [ ] **Step 2: Red** — `npx vitest run src/features/boards src/app/App.test.tsx src/features/auth/LoginPage.test.tsx src/features/site/PublicShell.test.tsx`. Expected: 모듈 없음·경로 없음·캐시가 남음.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `npm run typecheck`. Expected: 실패 0.
- [ ] **Step 4: 변이** — 로그아웃의 `["boards"]` 줄 빼기 → `PublicShell.test` Red. 로그인 쪽도 같게 → `LoginPage.test` Red. 화면 배치에는 걸지 않는다.
- [ ] **Step 5: 커밋** `글 6: 공개 목록(정렬·전체 N건·쪽 번호 열 개)·보기(정화·수정·삭제) 화면, 로그인·로그아웃이 게시판 캐시를 지운다`

### Task 7: 쓰기·수정 화면, `RichEditor` 이동 (스펙 3.5 쓰기·수정·`RichEditor` 이동, 4.3-12, S-22, 해석 11·18·24·25, Review Focus 4 화면)

**Files:**
- Move(`git mv`, 내용 그대로)
  - `src/front/src/features/admin/RichEditor.tsx` → `src/front/src/shared/ui/RichEditor.tsx`
  - `RichEditor.test.tsx`·`RichEditorField.test.tsx` → `src/front/src/shared/ui/`
- Modify
  - `features/admin/PageEditPage.tsx:22-24` — `import("@/shared/ui/RichEditor")`
  - `PageEditPage.test.tsx:12-13`·`PageEditPageLoadFailed.test.tsx:8` — mock 경로
  - `shared/ui/RichEditor.tsx` 머리 주석 한 문장(해석 18)
  - `app/App.tsx` — lazy `PostEditPage`, `LoadFailed name="글쓰기"`, 경로 `/board/:slug/write`·`/board/:slug/:id/edit`
  - `App.test.tsx` — 새 하나
- Create: `src/front/src/features/boards/PostEditPage.tsx`, `PostEditPage.test.tsx`

**Interfaces:**
- Consumes: `useBoard`·`usePost`(Task 6), `RichEditorField`(옮긴 것), `nameSchema(200)`, `useSave`·`SaveAlert`, `useMe`
- Produces
  - `export function PostEditPage()` — 두 경로를 한 부품으로 그린다. id 마다 다시 마운트한다(`key`).
  - 폼: zod `{ title: nameSchema(200), secret: z.boolean() }`. 본문은 편집기가 쥔다(`PageEditPage` 꼴 — 폼에 사본 없음).
  - 보내는 본문은 정확히 `{ title, body_html, secret }` 이다.
  - 작성 성공(201)
    - `["boards", slug, "posts"]` 를 무효화한다.
    - `/board/<slug>/<id>` 로 간다. 알림 「글을 저장했습니다」
  - 수정 성공(204)
    - `["boards", slug]` 를 무효화한다.
    - 글 보기로 간다. 알림은 같다.
  - 서버 422 는 칸 옆 오류다(`title` 은 제목 칸, `body_html` 은 편집기 `errorId`, `secret` 은 체크 칸). 초점은 첫 오류 칸이다.
  - 관문 403 은 `SaveAlert` 다(서버 `detail`).
  - 화면 문구: h1 「글쓰기」/「글 수정」, 칸 「제목」·「비밀글」·편집기 이름표 「본문」, 단추 「저장」
  - 비밀글 칸의 조건(해석 11)
    - 작성: `board.allow_secret`
    - 수정: `board.allow_secret || post.secret`
  - `canUpload` 는 넘기지 않는다(거짓 — 2-E1 전까지).

- [ ] **Step 1: 옮기기와 기존 시험**
  - `git mv` 셋, import·mock 경로를 고친다.
  - `npx vitest run src/shared/ui/RichEditor.test.tsx src/shared/ui/RichEditorField.test.tsx src/features/admin/PageEditPage.test.tsx src/features/admin/PageEditPageLoadFailed.test.tsx` + `typecheck`. Expected: 옮기기 전과 같은 통과 수.
  - mock 경로만 옛 값으로 되돌리면 `PageEditPageLoadFailed.test` 가 Red 인지 본다(경로 변경이 뜻이 있다는 확인). 결과를 적는다.
- [ ] **Step 2: 실패하는 시험** — `PostEditPage.test`
  - 「새_글은_제목_비밀글_본문을_보내고_만든_글로_가서_알림」 — 본문 `toEqual({ title, body_html, secret: true })`
  - 「allow_secret_이_거짓이면_비밀글_칸이_없고_secret_false_를_보낸다」
  - 「비밀글을_받지_않게_된_게시판의_기존_비밀글_수정은_체크된_칸을_보인다」(Review Focus 4)
  - 「수정은_불러온_제목_본문_비밀글을_싣고_저장은_POST_하나_204_뒤_글로」
  - 「서버_422_는_칸_옆_오류이고_초점은_첫_오류_칸」 — `title`·`body_html`
  - 「로그인_전이면_login_next_로_간다」 — `next` 는 지금 경로이고, 게시판 요청이 없다.
  - 「관문_403_은_실패_알림이고_쓴_내용이_남는다」
  - 「게시판이_없거나_can_write_가_거짓이면_찾을_수_없습니다이고_수정은_can_edit_이_거짓이면_같다」
  - 「편집기에_사진_단추가_없다」
  - `App.test` 「글쓰기_chunk_를_받지_못하면_대체_문구」(기존 「로그인_chunk_…」 꼴)
- [ ] **Step 3: Red** — `npx vitest run src/features/boards/PostEditPage.test.tsx src/app/App.test.tsx`. Expected: 모듈 없음·경로 없음.
- [ ] **Step 4: 구현 → Green** — 같은 명령 + Step 1 의 넷 + `typecheck`. Expected: 실패 0.
- [ ] **Step 5: 변이** — 없음. 화면이고, 판정은 서버가 한다(관문·비밀 규칙·소유는 Task 3 이 변이로 본다).
- [ ] **Step 6: 커밋** `글 7: 쓰기·수정 화면(편집기는 그 화면 lazy 뒤에만, 비밀글 칸은 허용이거나 이미 비밀일 때), RichEditor 를 shared/ui 로 옮김`

### Task 8: E2E `boards.spec` — 편집기 표지·IME·CSP, 키보드로 쓰고 보고 지우기, 쪽 이동, 320px (P2B-11·12, 4.3-12, 해석 18·27)

**Files:**
- Create: `src/front/e2e/boards.spec.ts`
- Modify
  - `src/front/e2e/stack.ts` — `compose(cdp, steps)` 를 옮겨 export
  - `src/front/e2e/editor.spec.ts` — 로컬 `compose` 를 지우고 import(해석 27)

**Interfaces:**
- Consumes: `offline`·`watch`·`installSite`·`loginAdmin`·`login`(`stack.ts`), `adminPost`(`mailbox.ts`)
- Produces(시험 안): 모의 응답 고정값
  - 게시판 `e2e` = `{slug: "e2e", name: "E2E 게시판", skin: "default", per_page: 20, allow_secret: false, can: {write: true}}`
  - 글 하나 `U`

- [ ] **Step 1: 시험**
  - (오프라인) 「공개 목록·보기 JS 에는 편집기·올리기 표지가 없고 쓰기 화면에는 편집기 표지가 있다」(P2B-11 ①, 해석 18)
    - `offline(page, {})` + 게시판·목록·글 모의 → `/board/e2e`·`/board/e2e/<U>` 의 JS 에 `hasEditor`·`hasUpload` 가 0 이다(`editor.spec` 의 두 판별을 같은 식으로).
    - 새 문맥에서 `/board/e2e/write` 의 JS 에 `hasEditor` 가 하나 이상이다.
  - (오프라인) 「공개 쓰기 화면에서 한글 IME 조합(ㅎ→하→한)이 그대로 남는다」(P2B-11 ②)
    - `compose(cdp, ["ㅎ", "하", "한"])` 를 한다.
    - 조합 이벤트 셈이 0 보다 크다(흉내가 조합 경로를 탔다는 대조, `editor.spec` 꼴).
    - 편집 영역 글자가 「한」이다.
  - (실제 jar) 「회원이 키보드만으로 글을 쓰고 목록 1쪽에서 보고 지우며, 쪽 이동은 번호·마지막으로 가고, 320px 에서 가로 스크롤이 없다」(P2B-12)
    - 준비
      - `installSite`·`loginAdmin` 뒤 `adminPost` 로 공개 프리셋 게시판 `e2e`(쪽당 2)를 만든다.
      - `stack.sql` 로 회원을 만든다(해석 27). 표시 이름은 공백 없는 「a」×100 이다(긴 글쓴이 이름도 320px 에서 넘치지 않는지 본다 — 2-A2 `me.spec` 꼴).
      - 회원 글 22개를 넣고(`generate_series`), 그 뒤 공백 없는 200자 제목 글 하나를 따로 넣는다 — 가장 최근이라 목록 1쪽 첫 줄이다(한 문장으로 넣은 글은 `created_at` 이 같아 id 순으로 흩어진다).
    - 흐름
      - 회원이 `/board/e2e` 에서 Tab 으로 「글쓰기」 → Enter → 제목 입력 → Tab 으로 편집기 → 본문 입력 → Tab 으로 「저장」 → Enter 를 한다.
      - 보기의 h1 이 그 제목이다.
      - 목록 1쪽 첫 줄이 그 글이다.
      - 보기 → 「삭제」 → 대화상자에서 확인한다 → 목록에서 사라지고 알림 「글을 지웠습니다」가 뜬다.
    - 쪽: 「2」 → 주소 `page=2`·`aria-current` 2, 「마지막」 → `aria-current` 12
    - 320px: 목록(긴 제목이 있는 쪽)·보기(긴 제목 글)·쓰기 세 화면에서 `scrollWidth - clientWidth ≤ 0` 이다.
  - 세 시험 모두 CSP 예외를 받지 않는다. 기본 문맥은 `guard`, 새 문맥은 `watch(...).check()` 다(P2B-11 ③).
- [ ] **Step 2: 실행**
  - `cd src/back && nice -n 19 mise x -- ./mvnw -q -B -DskipTests package`
  - `cd src/front && nice -n 19 npx playwright test e2e/boards.spec.ts e2e/editor.spec.ts`
  - Expected: 실패 0. `editor.spec` 은 `compose` 를 옮긴 뒤에도 그대로 지난다.
  - 새 시험의 Red 확인은 하나로 한다: `PostEditPage` 를 lazy 대신 정적 import 로 바꾸면 첫 시험이 Red 다(편집기가 공개 묶음에 섞인다 — R2-24). 결과를 적고 되돌린다.
- [ ] **Step 3: 커밋** `글 8: E2E — 공개 목록·보기에 편집기 표지 없음, 공개 쓰기 IME, 키보드로 쓰고 보고 지우기, 쪽 이동, 320px`

### Task 9: ▶ PR 2-B 경계 — 문서·전체 시험·E2E 전체·빌드·공개 점검·PR 메모

**Files:**
- Modify
  - `docs/decisions.md`
  - `docs/appendix-a.md` — FR-504·FR-508·FR-509·FR-512 비고(2-B 구현), FR-501 비고에 글 수·비밀글 허용
  - `docs/appendix-b.md` — P-203~P-207 비고
  - 스펙
    - 3.6 P2B-1~14 끝에 「결과(2-B): <시험 이름>」 한 줄씩
    - 0.2 의 `RichEditor`·「인증 전 계정」 행에 「2-B 구현」
    - 13절 `to_tsquery` 줄에 답(P2B-14)

- [ ] **Step 1: 결정 문서** — `## Phase 2-B 구현 결과 (<날짜>)` 절을 「2-A2 최종 검토」 뒤에 둔다. 담는 것:
  - 기본 사실
    - Task 별 커밋
    - 마이그레이션 `V14__posts.sql` 하나
    - 새 의존성 없음(`git diff main -- …` 빈 값)
  - 이 계획 「스펙 해석」 1~27 의 실제 결과
    - 해석 11 은 Ruling 후보다.
    - 해석 10 의 「정상 흐름으로 닿지 않는 겹」을 사실로 적는다.
  - 바뀐 기존 시험: 해석 1 의 표와 `git diff main...HEAD --numstat` 으로 삭제가 있는 시험 파일 전부
  - 변이 결과: Task 별 개수, 처음부터 Green 이던 것과 대신한 변이
  - 수치
    - 시험 숫자
    - 묶음 크기: 기준선과 최종(`index`·`AdminGate`·`RichEditor`·새 `PostEditPage` chunk)
    - `BoardReadMatrixTest` 걸린 시간
  - 대조
    - P2B-1~14 — 아래 대조표의 시험 이름
    - 계획 Review Focus 다섯
    - 원문 86 점검표 가운데 2-B 에 닿는 행
      - 1.14 관문
      - 2.6 소유·읽기는 술어
      - 2.9 글 작성 한도 없음
      - 3.7 보안 헤더(새 경로의 단언 여부를 사실대로)
      - 4.1 바인딩·정렬 허용 목록
      - 4.8 본문 상한(`RequestSizeLimit` 1 MiB)
      - 7.3 목록 질의 상수
      - 7.11 지연 조인·부분 인덱스
      - 7.12 목록에 본문 없음
      - 7.13 요청마다 `count(*)`(`ponytail:`)
  - 최종 검토에 넘길 것
    - 2-A1 Minor 2·5 는 그대로다. Minor 6 은 해석 20 으로 닫는다.
    - 공개 쓰기 chunk 의 올리기 경로 글자(해석 18) — 2-E1 이 뺀다.
    - 조회수의 비정상 종료 손실·프록시 IP(R2-22)
    - 「전체 N건」 요청마다 세기(R2-19)
  - 사용자 확인 목록
    - 해석 11(Ruling 후보)
    - R1 이 글 API 로 넓어짐(해석 26 — 같은 항목)
    - 「Phase 2 결정」의 「사용자 확인 전」 항목 그대로
- [ ] **Step 2: 전체 시험·빌드**
  - 명령
    - `nice -n 19 mise run test`
    - `nice -n 19 mise run e2e`(전체 — PR 경계에서 한 번)
    - `cd src/front && nice -n 19 npm run build`
  - 셸·백엔드·프런트·E2E 의 통과·실패 숫자를 적는다. 못 돌린 것은 「미실행」과 이유를 적는다.
  - 빌드는 「larger than 500 kB」 0줄이어야 한다. `index` 증분(목록·보기 화면)과 새 chunk 를 적는다.
  - 계획에 없던 기존 시험이 깨지면, 고치기 전에 멈추고 보고한다.
- [ ] **Step 3: 공개 점검**
  - `bash scripts/check-public.sh $(git diff --name-only main...HEAD)` 가 exit 0 이다.
  - `git config user.email` 이 noreply 다.
  - 스크래치·`dist/`·`test-results/` 를 정리한다.
- [ ] **Step 4: 커밋** `글 9: 2-B 구현 결과를 결정 문서로, 부록 A·B, 스펙 완료 기준 결과`
- [ ] **Step 5: 완료 기준 대조** — P2B-1~14 가 모두 시험 이름을 가진다. 빈 줄이 있으면 그 시험을 먼저 만든다.
- [ ] **Step 6: advisor** — 커밋한 뒤, 끝났다고 말하기 전에 부른다.
- [ ] **Step 7: PR 본문 초안**(주 세션에 넘긴다 — push·PR 은 사용자 승인 뒤). 반드시 넣는 것:
  - 맨 위: 사용자 확인 전
    - 해석 11(비밀글을 받지 않게 된 게시판의 기존 비밀글 수정)
    - R1 이 글 목록·보기로 넓어짐(익명은 그대로 0)
  - 머지된 동작 변경
    - 공개 게시판 글 화면 넷(`/board/<slug>`·`/write`·`/<id>`·`/<id>/edit`)
    - 비밀글은 못 읽는 사람의 목록·건수에 없다(BQ2 (라))
    - 조회수는 30초 늦게 보인다
    - 인증 전 계정의 글쓰기 403
    - A-304 글 수·A-305 비밀글 허용
    - `RichEditor` 가 `shared/ui` 로 옮겨졌다
  - 남는 WARN 셋
  - 메모리 측정은 2-G 뒤에 한다
  - 묶음 크기 한 줄
  - 끝에 `🤖 Generated with [Claude Code](https://claude.com/claude-code)`

---

## 완료 기준 대조표 (스펙 3.6)

| 기준 | 시험 | Task |
|---|---|---|
| P2B-1 질의 수(익명·로그인) | `PostsApiTest` 「P2B_1_…」 | 2 |
| P2B-2 정렬·쪽 고쳐 받기·고정 글 | `PostsApiTest` 「P2B_2_…」·「쪽_꼴_변형은…」 | 2 |
| P2B-3 받지 않는 칸 | `PostsApiTest` 「P2B_3_…」 | 3 |
| P2B-4 수정·삭제 404 여섯·superuser | `PostsApiTest` 「P2B_4_…」 | 3 |
| P2B-5 시험 표 2-B 열·`allow_secret` 422 | `BoardReadMatrixTest` 새 다섯·「정의_API_는…」·손 표, `PostsApiTest` 「비밀글을_받지_않는_게시판에…」 | 3·5 |
| P2B-6 관문 | `PostsApiTest` 「P2B_6_…」·「판정_순서는…」 | 3 |
| P2B-7 조회수·전용 제한기·`Set-Cookie` 없음 | `PostsApiTest` 「P2B_7_…」 외 다섯, 「목록과_보기_응답에_Set_Cookie_가_없다」 | 2·4 |
| P2B-8 저장 정화·평문·422 | `PostsApiTest` 「P2B_8_…」·「벡터_입력을…」 | 3 |
| P2B-9 빈 글쓴이·이메일 없음 | `PostsApiTest` 「P2B_9_…」, `BoardListPage.test` 「이름_없는_글쓴이는_이름_없음」 | 2·6 |
| P2B-10 WARN 셋 | `LauncherTest` 「미사용_권한_WARN_은_정해진_집합이다」 | 2 |
| P2B-11 편집기 표지·IME·CSP | `boards.spec` 오프라인 둘 + `guard` | 8 |
| P2B-12 키보드 흐름·쪽 이동·320px | `boards.spec` 실제 jar 하나, `Pagination.test` 「목록은_줄바꿈된다」 | 6·8 |
| P2B-13 글 수·삭제 확인·CASCADE | `BoardsApiTest` 「P2B_13_…」, `BoardsPage.test`·`BoardEditPage.test` | 1 |
| P2B-14 INCLUDE·접두 질의 | `MigrationTest` 「P2B_14_…」 | 1 |

## 묶음 경계 제안(구현 에이전트가 한 번에 돌리는 단위)

| 묶음 | Task | 산출물 | 묶음 끝의 확인 |
|---|---|---|---|
| A 백엔드 기반 | 1·2 | V14·관리 칸·관리 화면 칸, 술어 조각·정의 API·목록·보기 | 백엔드 전체(Task 2 Step 6) |
| B 백엔드 흐름 | 3·4·5 | 쓰기·관문, 조회수, 시험 표 열·점검 강화 | 백엔드 전체(Task 5 Step 6) |
| C 프런트·마감 | 6·7·8·9 | 목록·보기·쪽 이동·캐시, 쓰기·수정·`RichEditor` 이동, E2E, 문서·PR | 전체(`mise run test`·`mise run e2e`·빌드) |

- 묶음 A 는 Task 둘이다. Task 2 가 가장 크고(술어 조각·목록·보기), Task 3 을 A 로 올리면 B 가 둘이 된다.
- 차례는 바꾸지 않는다.
  - Task 2 는 Task 1 의 표를 쓴다.
  - Task 3 은 Task 2 의 `READABLE`·`postVisible` 를 쓴다.
  - Task 4 는 Task 2 의 보기 처리기에 한 줄을 더한다.
  - Task 5 는 2~4 가 만든 경로를 독립 판정으로 본다.
- C 의 Task 6·7 은 A·B 의 `schema.d.ts` 에 기댄다. Task 8 은 실제 jar 가 Task 1~5 를 담아야 한다.

## 자체 검토

1. **스펙 범위** — 3절 2-B 를 Task 1~8 이 덮는다.
   - 3.2: Task 1.
   - 3.3·3.4
     - 목록·보기·정의 API 는 Task 2.
     - 작성·수정·삭제·관문은 Task 3.
     - 조회수는 Task 4.
     - A-304·A-305 는 Task 1.
   - 3.5: 목록·보기는 Task 6, 쓰기·`RichEditor` 이동은 Task 7.
   - 1.5 WARN 셋은 Task 2. 1.6 열은 Task 2·3(경로 목록)·5(열). 1.10 순서는 Task 3. 4.3-12 는 Task 7·8.
   - 경계: 커스텀 필드·댓글·사진·첨부·검색·A-307 은 어느 Task 에도 없다 — 의도다.
2. **보안 Red**(변이를 거는 곳)
   - 공개 모드 조각·건수·정렬·쪽·주소 묶음(읽기)·정화(읽기)·`can.write`·글쓴이 이름: Task 2
   - 관문 넷·쓰기 권한·소유·주소 묶음(쓰기)·숨긴 자기 글·정화(쓰기)·평문·`allow_secret`·수정 비밀 규칙·경쟁: Task 3
   - 조회수 셈 시점·키 둘·전용 제한기·닫을 때 쓰기·`X-Forwarded-For`: Task 4
   - 시험 표가 독립으로 잡는지·`@BoardScope` 대조·판정 함수: Task 5
   - 캐시 둘: Task 6
   - 편집기 lazy 경계: Task 8
3. **이름 일치** — Task 사이에서 맞춘 이름
   - auth: `BoardAccess.READABLE`·`postVisible(String)`(Task 2 → 3·5)
   - shared: `Unverified.blocks`·`MESSAGE`(Task 3)
   - board
     - `PostsController.NOT_FOUND`·`Sort`·`page`
     - `PostItem`·`PostList`·`PostDetail`·`PostCan`·`PostInput`·`PostCreated`(Task 2·3)
     - `BoardController.BoardCan`·`PublicBoard`(Task 2)
     - `Views.hit`·`flush`·`limiter`(Task 4)
   - 시험: `PostsApiTest`, `BoardReadMatrixTest.PATHS`·`WRITE_PATHS`·`OTHER_SLUG`·`POSTS`·`CAN_WRITE`, `Expect.canWrite`·`listed`
   - 프런트
     - `features/boards/queries.ts` 의 `validSlug`·`validId`·`useBoard`·`usePosts`·`usePost`, 키 `["boards", …]`(Task 6 → 7)
     - `Pagination`, `PostEditPage`
     - `shared/ui/RichEditor`(Task 7 → `PageEditPage`)
4. **기존 호출처**
   - `BoardController.PublicBoard` 생성은 처리기 하나다(Task 2).
   - `BoardsController` 레코드 넷은 그 클래스 안뿐이다(Task 1).
   - `RichEditor` 를 import 하는 곳은 `PageEditPage`·시험 넷이다(Task 7 — grep 으로 확인).
   - `compose` 는 `editor.spec` 하나다(Task 8).
5. **분량** — Task 아홉이다. 시그니처·SQL 의 핵심 조건·시험 이름·단언·명령만 적었다. SQL 은 `READABLE` CTE 와 쓰기 문장의 WHERE 만 옮겼다(스펙 1.2·3.4 를 조각 모양으로 바꾼 것).
