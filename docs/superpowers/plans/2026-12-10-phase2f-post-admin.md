# Phase 2-F 글 관리(A-307)·공지·게시판 안 검색·통합 검색(P-212) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 조정자는 A-307 에서 조정할 수 있는 게시판의 글을 숨기고·보이고·고정(공지)하고·풀고·지우고·옮긴다. 이동은 양쪽 게시판의 범위가 있어야 한다. 방문자는 게시판 안에서 `q` 로, 사이트 전체에서 P-212 로 글을 찾는다. 결과와 건수에는 그 사람이 읽을 수 있는 글만 있다.

**Architecture:**
- **마이그레이션도 새 의존성도 없다.** 확인한 근거는 셋이다.
  - V14 에 `search_vector` 생성 열과 `posts_search_idx`(GIN)가 이미 있다.
  - V3 `operation_logs` 의 CHECK 는 꼴만 본다. `post.hide` 같은 새 동작 이름도 그 꼴에 맞는다.
  - `BoardAccess.readable(boardWhere)` 가 여러 게시판을 걸치는 「읽을 수 있는 게시판」 CTE 를 이미 만든다.
- 새 백엔드 파일 셋(모두 `board` 패키지)
  - `SearchTerms` — 검색어를 tsquery 글자로 바꾸는 순수 함수와 상한. Spring 없이 시험한다.
  - `SearchController` — P-212 `GET /api/search`.
  - `PostsModController` — A-307 목록·동작. 꼴은 A-308·A-309 를 따른다.
- 고치는 백엔드 파일
  - `PostsController.list` 에 `q`·`capped` 를 더한다. `q` 가 없는 문장은 글자 그대로 둔다.
  - `BoardAccess.readable` 의 `bd` 에 `slug`·`name` 칸을 더한다.
  - `OperationLog.Action` 에 `post.*` 일곱을 더한다.
- **공지는 이미 있다.** 2-B 의 `Sort.orderBy` 가 `is_pinned DESC` 를 맨 앞에 두고, `BoardListPage` 가 「공지」 글자를 그린다. 2-F 가 더하는 것은 A-307 의 `pin`·`unpin` 동작뿐이다.
- 프런트
  - 공개: 머리글 검색 칸 `SiteSearch`, `/search` `SearchPage`, 게시판 목록의 검색 칸
  - 관리: A-307 `PostsModPage`, 메뉴 「글 관리」, 작업 로그 라벨 일곱

**Tech Stack:** Spring Boot 4.1.2, Java 25, Spring Security 7.1.2, PostgreSQL 18(전문검색 `to_tsquery('simple', …)`), Jackson 3(`tools.jackson`), jsoup 1.24.1, React 19.3.1, React Router 8.5.1, TanStack Query 5.107.1, Vitest 5.1.0, Playwright 1.65.0. 판은 2-E2 와 같고 바꾸지 않는다.

**Spec:** `docs/superpowers/specs/2026-12-07-phase2-boards-design.md`
- 범위: **7절 2-F**(7.1~7.5, P2F-1~10)
- 함께 보는 절
  - 1.2 읽기 술어·주소 묶음·질의 수, 1.5 `@BoardScope`(2-F 뒤 WARN 집합 {} 그대로)
  - 1.6 「통합 검색」·「게시판 안 `q`」·「A-307 목록」·「A-307 동작」 열과 「다른 슬러그」 열의 A-307 move 칸
  - 1.7 관리 경로의 거절 셋(ⓐⓑⓒ)과 이동 대상 게시판(S-32), 1.8 `post.*`, 1.9 NOT_TARGETS(`/posts/action`), 1.10 판정 순서와 예외 ②
  - 3.2 `search_vector`·`posts_search_idx`·`posts_board_idx`·`is_pinned`, 3.4 정렬·쪽 규칙, 5.4 A-308 의 모양(A-307 이 같다), 6.5 파일 실물 삭제
  - 9절 S-2·S-13·S-29·S-30·S-32, 10절 R2-2·R2-13·R2-20·R2-25·R2-26·R2-27, 12절 1·5·6·7, 14절
  - 부록 A FR-507·508·509, 부록 B P-203·P-212·A-307
- 결정 문서 `docs/decisions.md`(정본)
  - 「Phase 2 결정」 BQ4 (나)·BQ20·BQ28 (가)(가)
  - 「Phase 2 스펙 해석…과 검토 반영」
  - 「Phase 2-E2 구현 결과」의 「2-F 에 넘기는 것」
- 원문(읽기만)
  - `ondolith/docs/19-screen-io.md` A-307, `12-screens-public.md` P-201·P-203·P-212, `30-data-model.md` 「전문검색」, `86-security-performance-checklist.md` 4.2
  - `ondolith/docs/80-roadmap.md` Phase 2 완료 기준, `81-work-breakdown.md` W2-16·W2-26
  - `ondolith/internal/app/handler_search.go`(쪽 크기 20)
- Task 에이전트는 ledger 에 dev-rules 가 있으면 먼저 읽는다.

**메모리 측정은 2-G 뒤 Phase 2 끝에 한 번 한다**(BQ10). 검색 비용(R2-20)도 그때 잰다. 이 계획에 측정 Task 는 없다.

## Global Constraints

이어받는 것(2-E2 계획 Global Constraints 를 줄였다)
- 저장소는 PUBLIC 이다. 시험 주소는 소문자 `*@ondolith.test`, 비밀번호는 `AuthFixture.PASSWORD` 다. 슬러그·제목·검색어는 누가 봐도 시험 값이다(`pm-pub`·「관리 글」·`mxfind`).
- TDD 로 한다. Red 를 눈으로 본 뒤 구현한다. 단언 완화·skip 은 금지다. 바뀌는 기존 시험은 해석 1 의 표에 있는 것뿐이고, 새 정확한 값으로 고친다.
- **시험 범위(사용자 지시 — 속도·토큰 규칙)**
  - Task 는 자기 Step 이 적은 클래스·파일만 돌린다. 처리기를 더하거나 바꾸는 Task 는 **전역 집합 시험**도 함께 돈다: `BoardReadMatrixTest`(대조), `OpenApiFileTest`.
  - 백엔드 전체는 묶음 A 끝(Task 4 Step 7)에서 한 번 돈다. 프런트 전체·E2E 전체는 Task 6 에서 한 번 돈다.
  - **변이는 보안 논리에만 건다** — 각 Task 의 「변이」 줄이 전부다. 대상:
    - 읽기 술어와 존재 노출(결과·건수·요약·404·403·`post.denied`)
    - tsquery 구문 주입(검색어 벗기기)
    - 범위 판정(원래·대상 양쪽, 전부 아니면 무)
    - 잠금 순서와 고아 파일, 화면이 보내는 id
  - 문구·배치에는 걸지 않는다. 처음부터 Green 인 보안 시험은 그 변이로 Red 를 한 번 본다.
- 무거운 작업(빌드·Testcontainers·브라우저)은 한 번에 하나만, `nice -n 19` 로 돌린다.
- 시험 명령
  - 백엔드: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test -Dtest='<클래스,…>'`
  - 프런트: `cd src/front && nice -n 19 npx vitest run <경로…>`, 그다음 `npm run typecheck`
  - 셸: `bash tests/html-sinks.test.sh`
  - E2E: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B -DskipTests package` 뒤 `cd src/front && nice -n 19 npx playwright test <spec>`
- 시험 postgres 는 `TestPostgres`(127.0.0.1)다. 새 시험도 `AuthFixture` 를 쓰고 컨테이너를 직접 만들지 않는다. 질의 수를 세는 클래스는 `PostsApiTest:57-60` 꼴로 `pg_stat_statements` 를 올린다. 시험 HTTP 는 `127.0.0.1` 로 보낸다.
- 불안정 시험(`MediaApiTest`·`InstallApiTest`·`SignupLimitTest`·`CommentLockTest` 시험 4·프런트 `MePage.test`·`useSave.test` 초점 시험, E2E `gallery.spec`·`layout.spec:134`)은 고치지 않는다. 실패하면 그 클래스만 한 번 다시 돌리고 결과를 적는다.
- 오류는 Problem Details 다. 422 는 `errors{칸: 문구}`(평평한 맵), `detail` 은 코드 상수다. **JSON 은 요청·응답 모두 snake_case 다**(`target_board_id`·`board_slug`·`last_page`).
- 기록기를 부르는 처리기는 `@Transactional` 을 달지 않는다. 쓰기는 `TransactionTemplate` 안에서 하고, 기록은 커밋 뒤에 남긴다. **제목·본문·검색어는 어떤 로그에도 남기지 않는다.**
- 시험이 만든 게시판·글·역할 행·설정 행은 그 시험의 `finally` 에서 되돌린다. 예외는 `BoardReadMatrixTest` 의 `@BeforeAll` 고정 데이터다. 그 고정 글을 옮기거나 바꾼 시험은 `finally` 에서 되돌린다.
- **API 모양을 바꾸는 커밋은 그 커밋 안에서 맞춘다.** `OpenApiFileTest` 를 고쳐 돌린 뒤 `cd src/front && npm run gen:api` 로 `openapi.json`·`schema.d.ts` 를 다시 만든다.
- **질의 수 시험은 `like` 로 고른 문장만 센다**(조회수 모아 쓰기·세션 정리 문장이 섞인다).
- 작업 파일(빌드 출력·grep 결과)은 저장소 밖 스크래치에 두고, 끝나면 지운다.
- 커밋
  - 메시지는 Task 마다 적힌 `글 관리 N: …`(한국어)다. 커밋 전에 `bash scripts/check-public.sh <바뀐 파일>` 이 exit 0 이어야 한다. push 하지 않는다.
  - 트레일러는 실행 세션 지시가 우선한다.
  - Task 마다 커밋하고, 실행 세션의 ledger 에 한 줄을 쓴다: `Task N: complete (commit <hash>) — <돌린 클래스·통과 수>, 변이 <Red 수>/<건 수>, Ruling <있으면 한 줄>`.

2-F 에서 정한 것
- 경로

  | 메서드·경로 | 표시 | 성공 | 오류 |
  |---|---|---|---|
  | `GET /api/boards/{slug}/posts?q=` | 2-B 그대로 `@PublicApi @BoardScope({POST_READ, POST_READ_SECRET})` | 200 + `capped` | 404 |
  | `GET /api/search?q=&page=` | `@PublicApi @BoardScope({POST_READ, POST_READ_SECRET})` | 200 | 422 |
  | `GET /api/admin/posts?board=&before=` | `@RequiresPermission(ADMIN_ACCESS) @BoardScope({POST_MODERATE, POST_READ_SECRET})` | 200 | 400·401·403·429 |
  | `POST /api/admin/posts/action` | `@RequiresPermission(ADMIN_ACCESS) @BoardScope({POST_MODERATE, POST_READ_SECRET, POST_READ})`(해석 2) | 204 | 400·401·403·404·422·429 |

- 응답·요청 칸(snake_case, 정확히 이것만)
  - 글 목록: `items, total, capped, page, last_page`. `capped` 는 늘 있고, `q` 가 없으면 거짓이다.
  - 통합 검색: `{items:[{board_slug, board_name, id, title, snippet, author_name, created_at}], total, capped, page, last_page}`
  - A-307 목록: `{boards:[{id, name}], items:[{id, board_id, title, author_name, status, pinned, secret, created_at}], next}`
  - A-307 동작 요청: `{ids, action, target_board_id}`
- 고정 문구(서버)
  - A-307 403: 「권한이 없습니다」
  - A-307 404: 글은 `PostsController.NOT_FOUND` 「글을 찾을 수 없습니다」, 이동 대상 게시판은 `BoardController.NOT_FOUND` 「게시판을 찾을 수 없습니다」
  - 422: `errors.ids` 「글을 1~100개 고르세요」, `errors.action` 「알 수 없는 동작입니다」, `errors.target_board_id` 「옮길 게시판을 고르세요」, `errors.q` 「검색어를 입력하세요」
- 상수
  - `SearchTerms.CAP = 10_000`, `MAX_WORDS = 10`, `MAX_WORD = 50`(코드 포인트)
  - `SearchController.PER_PAGE = 20`(해석 5)
  - A-307 목록은 100행, `ids` 는 1~100개다.
- 작업 로그 동작(target_type `post`, target_id 는 글 id)

  | 동작 | summary |
  |---|---|
  | `post.hide`·`post.show`·`post.pin`·`post.unpin`·`post.delete` | `board=<글의 게시판 uuid>` |
  | `post.move` | `from=<uuid> to=<uuid>` |
  | `post.denied` | `<동작> scope`(글이 범위 밖) / `move target_scope`(대상 게시판이 범위 밖 — 해석 10) |

- WARN 집합: 2-F 뒤 {} 그대로다(`post.moderate` 는 2-E2 A-309 가 이미 쓴다).
- 2-F 가 **하지 않는 것**
  - A-307 「수정」(S-13), 검색 정렬 고르기, 검색 하이라이트(`ts_headline`)
  - 검색 요청 한도(해석 5), 「개수로 모양 고르기」 질의(7.3 `ponytail:`)
  - 고아 파일 정리, 측정

## 스펙 해석(스펙이 침묵하거나 코드와 갈리는 곳 — 「Ruling 후보」는 사용자 확인 전)

1. **바뀌는 기존 시험**(스펙 변경이며 단언 완화가 아니다). 결정 문서 「바뀐 기존 시험」에 옮긴다.

   | 시험 | 자리 | 바꿈 | Task |
   |---|---|---|---|
   | `board/PostsApiTest` | :212 `names(l)` | `containsExactly("items", "total", "capped", "page", "last_page")` | 1 |
   | `OpenApiFileTest` | :69 경로 목록, :282 `PostList` | `/api/search`(`/api/pages/{slug}` 뒤), `/api/admin/posts`·`/api/admin/posts/action`(`/api/admin/pages/{id}/unpublish` 뒤), `PostList` 에 `capped`, 새 스키마 | 1·2·3 |
   | `board/BoardReadMatrixTest` | `PATHS`, 클래스 목록 :1301 | `PATHS` 에 `GET /api/search`(2), `GET /api/admin/posts`·`POST /api/admin/posts/action`(3). 클래스 목록에 `SearchController`(2), `PostsModController`(3) | 2·3 |
   | `board/Expect` | 새 함수 | `moveTarget` 하나(해석 14). 기존 함수는 그대로 | 4 |
   | `auth/ReauthTargetsTest` | `NOT_TARGETS`, `call`, `Ids`·`ids()` | 아래 「확인한 것」 | 3 |
   | `AdminLayout.test` | :146·:152 | `["글 관리", "첨부 관리"]`, `["글 관리", "댓글 관리", "첨부 관리"]` | 6 |
   | E2E `admin.spec:8`·`users.spec:108` | 관리자 메뉴 배열 | 「게시판」 뒤 「글 관리」 | 6 |

   - `ReauthTargetsTest` 의 바꿈
     - `NOT_TARGETS` 에 `POST /api/admin/posts/action` 을 더한다.
     - 요청 표에 `{"ids": ["<ids.post()>"], "action": "pin"}` 을 더한다. 고정은 다시 보내도 204 다.
     - `Ids` 끝에 `UUID post` 를 더한다. `ids()` 가 `(SELECT post_id FROM comments WHERE body = 'rt-c')` 로 읽는다.
     - 이 기준점은 `NOT_TARGETS` 를 어떤 차례로 돌아도 그대로다(확인 — A-308 수정 호출 :197 이 본문을 `rt-c` 그대로 다시 쓰고, A-308 삭제는 `doomedComment` 만 지운다).
   - 이 표에 없는 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.
   - 확인한 것
     - 그대로 지나는 시험
       - `MigrationTest`·`SystemApiTest` — 마이그레이션이 없다.
       - `LauncherTest` — WARN {} 그대로다.
       - `GuardCheckTest` — `/api/search`·`/api/admin/posts…` 가 경로 규칙 안이다.
       - `OTHER_SLUG` — 슬러그와 글 id 를 함께 받는 새 경로가 없다.
       - `SiteHeader.test`·`PublicShell.test` — 새 prop 은 선택이다. 기존 단언은 그대로 지나고, 시험을 더하기만 한다.
       - `BoardReadMatrixTest` 고정 데이터 — 바꾸지 않는다. 검색 열은 고정 글 제목의 낱말을 쓴다(해석 14).
     - **`WRITE_PATHS` 는 9쌍 그대로다.** 새 경로 셋은 A-308·A-309 처럼 `PATHS` 에 든다. 2-E2 「2-F 에 넘기는 것」의 `Map.ofEntries` 는 필요 없다.
     - `BoardListPage.test` 의 기존 정렬·쪽 링크 단언은 `q` 가 없는 경우다. 그대로 지나고, `q` 를 싣는 시험만 더한다(Task 5).
     - `features/page/reservedSlugs.test` 는 `/search` 라우트를 더해도 지난다(`search` 가 이미 예약어다, `reserved-slugs.txt`).
2. **`@BoardScope` 값**(1.5 규칙 「처리기 질의가 `canOn` 으로 보는 키 전부」 — 2-D·2-E2 와 같은 정정)
   - A-307 동작은 `{POST_MODERATE, POST_READ_SECRET, POST_READ}` 다(스펙 7.2 는 「같음」). 까닭은 둘이다.
     - ⓑ·ⓒ 를 가르려고 `postVisibleOn` 을 본다.
     - 이동 대상 게시판의 「보인다」가 `canOn(POST_READ)` 다.
   - 목록·검색·게시판 목록은 스펙 값 그대로다.
   - Task 6 에서 7.2 표 아래 「결과(2-F)」 줄을 단다.
3. **검색어 → tsquery**(스펙 7.3, BQ28 — `SearchTerms.tsquery`)
   - **`websearch_to_tsquery`·`plainto_tsquery` 를 쓰지 않는다.** 스펙 7.3 이 구문을 정했고, P2F-3(「게시판을」이 `게시판` 으로 찾힌다)은 접두 `:*` 가 있어야 된다. 둘 다 접두 질의를 만들지 않는다.
   - 차례
     1. `null` 이면 빈 값이다.
     2. **Ruling 후보** — NFC 로 정규화한다(2-E2 I-1 교훈 — macOS 에서 붙여 넣은 분해형 한글). 저장된 글은 정규화하지 않으므로, 분해형으로 저장된 글은 조합형 검색어로 찾히지 않는다(`ponytail:` 한 줄).
     3. `[\p{L}\p{N}]+` 묶음을 앞에서부터 찾는다. 그 밖의 글자는 모두 구분자다 — `& | ! : * ' ( ) \ < - >` 와 NUL·공백·이모지가 여기에 든다.
     4. 앞 `MAX_WORDS`(10)개만 쓴다.
     5. 낱말마다 앞 `MAX_WORD`(50)개 **코드 포인트**만 쓴다. `String.substring` 으로 자르면 보조 평면 글자(예: U+20000)의 서로게이트가 갈린다.
     6. `<낱말>:*` 를 ` & ` 로 잇는다. 낱말이 없으면 `Optional.empty()` 다.
   - 결과는 바인드 값이다. SQL 조각은 `SearchTerms.MATCH = "p.search_vector @@ to_tsquery('simple', ?)"` 하나를 두 처리기가 함께 쓴다. 설정 `'simple'` 은 V14 생성 열과 같은 글자다.
   - 연산자 글자가 바인드 값에 남지 않으므로 tsquery 구문 오류(500)가 날 수 없다.
     - 낱말 하나가 어휘소를 내지 않는 경우(예: `²`)도 있다. 그때 PostgreSQL 은 오류가 아니라 NOTICE 를 내고 그 항을 버린다(**추정** — Task 1·2 의 경계 입력 시험이 실제로 본다).
4. **게시판 안 `q`**(스펙 7.2·7.3, BQ4 (나))
   - **`q` 가 없는 문장은 글자 그대로 둔다.** `q` 가 있을 때만 쓰는 문장 둘을 따로 더한다.
     - 까닭 ① `(? IS NULL OR …)` 한 문장으로 합치면 일반 계획이 GIN 을 버릴 수 있다.
     - 까닭 ② 글자가 그대로여야 P2B-1·P2E-19 질의 수 시험의 `like` 셈이 바뀌지 않는다.
   - 더하는 문장
     - `Sort` 의 쪽 문장: 안쪽 `SELECT p.id … WHERE postVisible AND SearchTerms.MATCH ORDER BY <같은 정렬> LIMIT ? OFFSET ?`. 바인드는 `binds(actor, slug, tsquery, limit, offset)` 다.
     - `COUNT_Q = HEAD + " SELECT count(*) FROM (SELECT 1" + VISIBLE + " AND " + SearchTerms.MATCH + " LIMIT 10001) k"`
   - 정렬은 2-B 키 그대로이고 고정 글이 먼저다(스펙 7.3 「게시판 안 `q` 는 2-B 정렬 키를 그대로」).
   - 건수
     - `n` 이 10,001 이면 `total = 10000`·`capped = true` 다. 쪽 수는 `lastPage = max(1, ceil(total / per_page))` 이고, `page` 는 2-B `page()` 로 고쳐 받는다.
     - `q` 가 없으면 건수는 지금처럼 상한 없는 `COUNT` 이고 `capped = false` 다(BQ20).
   - 낱말 없는 `q` 는 `q` 가 없는 것과 같다(스펙 7.3).
   - 질의는 셋(게시판·건수·쪽)이고 결과 수와 무관하다.
5. **통합 검색**(스펙 7.2·7.3, P-212)
   - `HEAD = ACTOR + BoardAccess.readable("TRUE")`
     - `readable` 의 `bd` 에 `b.slug, b.name` 을 더한다. 바인드가 늘지 않아 기존 `READABLE`·댓글·첨부 `BY_ID` 는 그대로다.
     - 부르는 곳은 `PostsController`·`CommentsController`·`AttachmentsController` 셋뿐이다(grep 확인). 그 질의들이 `bd` 와 잇는 표(`posts`·`comments`·`attachments`·`users`)에는 `slug`·`name` 칸이 없어 이름이 겹치지 않는다.
     - `"TRUE"` 는 「모든 게시판 가운데 읽을 수 있는 것」이다. 게시판마다 한 번 판정하고, 글 행마다 판정하지 않는다(스펙 1.2).
   - 꼬리는 `FROM posts p JOIN bd ON bd.id = p.board_id CROSS JOIN actor a … WHERE postVisible("p") AND SearchTerms.MATCH` 다.
   - `COUNT` 는 `count(*) FROM (SELECT 1 … LIMIT 10001) k` 다.
   - `PAGE` 칸: `bd.slug, bd.name, p.id, p.title, left(p.body, 150) AS snippet, NULLIF(u.display_name, '') AS author_name, p.created_at`
     - 정렬: `ORDER BY p.created_at DESC, p.id DESC LIMIT ? OFFSET ?`. 고정 글을 앞에 두지 않는다(스펙 7.3 「최신순」).
     - `users` 는 LEFT JOIN 이다. 이메일은 읽지 않는다.
   - 쪽: **Ruling 후보** 쪽 크기 20(스펙은 말하지 않는다 — 원문 `handler_search.go` 의 기본값). 요청에서 받지 않는다. `page` 는 `PostsController.page` 로 고쳐 받는다.
   - 낱말이 없으면 422 `errors.q` 「검색어를 입력하세요」다. 질의를 보내지 않는다.
   - 질의는 둘(건수·쪽)이다. 익명은 `ActorQuery` 를 부르지 않고, 로그인 요청자는 세션 복원의 한 번이 더해진다.
   - 요약은 평문 `body` 앞 150자다. **하이라이트는 없다**(`ts_headline` 을 쓰지 않는다). 요약은 글 행과 같은 술어를 지난 행에서만 나온다(해석 6).
   - **Ruling 후보 — 검색 요청 한도 없음.** 공개 목록과 같다. 흔한 낱말의 비용(R2-20)은 Phase 끝 측정에서 보고, 요청 한도는 Phase 4 IP 단위 한도가 잇는다(`ponytail:` 한 줄).
6. **검색의 존재 노출**(BQ2 (라)·BQ28, R2-2)
   - 건수 문장과 쪽 문장이 같은 `bd` JOIN·`postVisible`·`MATCH` 를 쓴다. 읽은 뒤 Java 에서 거르지 않는다.
   - 그래서 보이지 않는 글은 결과·건수·요약 어디에도 없다. 대상은 숨긴 글, 읽을 수 없는 비밀글, 읽을 수 없는 게시판의 글, 없는 게시판이다.
   - 게시판 안 `q` 가 읽을 수 없는 게시판에 오면 `q` 가 없을 때와 같은 404 다(`PER_PAGE` 질의가 먼저다).
7. **검색 비용 — GIN**(스펙 7.3 `ponytail:`, R2-20, 14절)
   - 스펙은 비용을 Phase 끝 측정으로 미뤘고, 완료 기준에 실행 계획 단언이 없다. 작은 시험 데이터에서는 플래너가 순차 탐색을 골라도 정상이다.
   - 그래서 2-F 는 **「인덱스를 쓸 수 있는 꼴」만 시험으로 지킨다**(구조 시험, Task 2).
     - 검색 문장 넷(`SearchController.COUNT`·`PAGE`, `PostsController.COUNT_Q`·`Sort` 의 `q` 문장)이 `p.search_vector @@ to_tsquery('simple', ?)` 를 담는다.
     - `to_tsvector(` 를 담지 않는다 — 다시 계산하면 GIN 을 조용히 버린다.
   - **Ruling 후보 — 실행 계획 시험은 두지 않는다.** 주 세션이 원하면 시험 하나를 더한다: 2,000행 + 드문 낱말 1행 + `ANALYZE` 에서 통합 검색 `EXPLAIN` 이 `posts_search_idx` 를 담는다. JDBC 바인드로 `EXPLAIN` 이 되는지 먼저 확인해야 한다.
8. **A-307 목록**(스펙 7.2, A-308·A-309 꼴, S-30)
   - 처리기 첫 줄: `actor.anyBoard()` 에 `POST_MODERATE` 가 없으면 403 「권한이 없습니다」(기록 없음)다.
   - `HEAD = ACTOR + BoardAccess.moderatable(POST_MODERATE)`. `BOARDS` 는 `mb` 이름 순이다.
   - `ITEMS` 칸: `p.id, p.board_id, p.title, NULLIF(u.display_name, '') AS author_name, p.status, p.is_pinned, p.is_secret, p.created_at`
     - 조건: `JOIN mb ON mb.id = p.board_id` 와 `secretOk("p", "mb.read_secret")`. 상태는 거르지 않는다 — 숨긴 글이 보인다.
     - `?board=` 와 `before` 커서 행은 A-308 `ITEMS` 와 같은 꼴이다. 커서 행도 같은 `mb`·비밀 조건으로 찾는다.
     - `ORDER BY p.created_at DESC, p.id DESC LIMIT 101` 로 100행과 `next` 를 낸다.
   - 질의 둘(`BOARDS`·`ITEMS`)이고 행 수와 무관하다(P2F-8 — 관리 경로라 로그인 요청자만 잰다).
   - `ponytail:` 「모든 게시판」 쪽은 `(created_at, id)` 전역 인덱스가 없다(A-308 과 같다). Phase 끝 측정에서 본다.
9. **A-307 동작**(스펙 7.3, 1.7, 1.10, S-29)
   - 판정 순서
     1. 보안 표시 401·403·CSRF.
     2. 첫 줄 `anyBoard` 403.
     3. **봉투**(1.10 예외 ② — 대상을 찾기 전)
        - `ids` 가 1~100개이고 null·중복이 없어야 한다. 어긋나면 `errors.ids` 다.
        - `action` 은 `hide`·`show`·`pin`·`unpin`·`delete`·`move` 가운데 하나다(대소문자 정확히). 밖이면 `errors.action` 이다. 원문의 「수정」(`edit`)도 밖이다(S-13).
        - `move` 면 `target_board_id` 가 필수다. 없으면 `errors.target_board_id` 다.
        - UUID 꼴이 아닌 원소는 Jackson 400 이다(A-308 과 같다).
     4. `TransactionTemplate` 하나 — `LOCK`(해석 12)으로 대상 글 행을 잠그며 대상마다 ⓐ·ⓑ·ⓒ 를 읽는다. `move` 면 `TARGET` 으로 대상 게시판도 읽는다(해석 10).
     5. 판정: **글 404 → 대상 게시판 404 → 글 403 → 대상 게시판 403.** 404 가 403 보다 앞이다(S-29).
        - 글 404: 없는 id 가 있거나 ⓒ 가 하나라도 있다. 몸은 「글을 찾을 수 없습니다」다.
        - 대상 게시판 404: 없거나 ⓒ(읽지도 조정하지도 못함)다. 몸은 「게시판을 찾을 수 없습니다」다.
        - 글 403: ⓑ 가 하나라도 있다.
        - 대상 게시판 403: 읽을 수 있지만 조정할 수 없다.
        - 걸리면 롤백한다 — 아무것도 바뀌지 않는다(「복수 선택 중 일부만 권한 → 전체 거부」).
     6. 적용(같은 트랜잭션, 잠근 행) → 커밋.
     7. 기록. `delete` 면 그 뒤 파일을 지운다(해석 11).
   - 거절 기록은 커밋 밖이다. 범위 밖(ⓑ·ⓒ)인 글마다 `post.denied` `<동작> scope` 한 행이다. 대상 게시판 행은 해석 10 이다. 없는 글·없는 게시판은 행이 없다.
   - 적용 문장(바인드 `ids` 배열 하나 — 잠근 행이라 술어를 다시 보지 않는다, A-308 과 같다)
     - `hide`: `UPDATE posts SET status = 'hidden' WHERE id = ANY(?::uuid[])`
     - `show`: `status = 'published'`, `pin`·`unpin`: `is_pinned = true`·`false`
     - `move`: `board_id = ?`
     - `delete`: 해석 11
   - **Ruling 후보 — 조정 동작은 그 칸만 바꾼다.**
     - `updated_at`·비밀·고정·상태는 동작이 가리킨 칸이 아니면 그대로다. 조정은 내용 수정이 아니다.
     - 이미 그 상태인 글(숨긴 글 숨기기)도 204 이고 기록이 남는다(A-308 이 이미 툼스톤인 댓글도 남기는 것과 같다).
   - **Ruling 후보** — `move` 가 아닌 동작의 `target_board_id` 는 읽지 않는다(422 아님).
10. **이동**(스펙 7.3, S-32, R2-13)
    - `TARGET = ACTOR + " SELECT " + canOn(POST_MODERATE, "b.id") + " AS moderatable, " + canOn(POST_READ, "b.id") + " AS visible FROM boards b CROSS JOIN actor a WHERE b.id = ?"`
    - 원래 게시판의 범위는 글의 ⓐ(`postModeratable(POST_MODERATE, "p", "p.board_id")`)가 본다. 대상 게시판은 `canOn(POST_MODERATE, 대상)` 이다. 양쪽이 모두 있어야 한다.
    - **Ruling 후보 — `move target_scope` 행의 모양.**
      - 대상 게시판이 있고 범위 밖이면 요청의 있는 글마다 `post.denied` 한 행이다. target_id 는 글 id, 요약은 스펙 글자 그대로 `move target_scope` 다.
      - 대상 게시판 id 는 남기지 않는다. 대안은 요약에 ` to=<uuid>` 를 붙이거나 행 하나에 target_id 를 게시판 id 로 두는 것이다(target_type 이 `post` 라 택하지 않음).
    - 글의 `custom_fields`·댓글·첨부·표지·조회수는 그대로다 — `posts.id` 가 그대로라 따라간다.
      - 커스텀 필드 값은 남고, 보기·목록은 대상 게시판의 정의로만 보인다(`shown()`, S-26).
      - 대상 게시판에 같은 키·다른 타입이 있으면 그 상태는 A-306 타입 변경 뒤와 같다(2-C 해석 13). 서버 보기는 jsonb 값 그대로 200 이다. 화면은 값 모양으로 그린다(`CustomFieldValue`). 수정 폼은 맞지 않는 옛 값을 빈 칸으로 둔다(부록 B P-206 2-C 줄).
      - 작성자가 그 키를 보내지 않은 수정은 204 이고 값이 남는다(BQ18). 대상 게시판의 필수 필드가 비어 있으면 작성자의 다음 수정이 422 다 — 2-C 에서 필수 필드를 새로 더한 것과 같다.
    - **Ruling 후보** — 비밀글을 `allow_secret` 이 거짓인 게시판으로 옮겨도 비밀로 남는다(S-12 「비밀을 풀지 않는다」와 같은 방향). `allow_comments`·`allow_attachments` 가 거짓인 대상으로 옮겨도 기존 댓글·첨부는 남는다(S-14). 같은 게시판으로 옮기기는 204 + `post.move`(`from` = `to`)다.
    - **Ruling 후보 — 대상 게시판이 그사이 지워지면 404.**
      - 판정 뒤 `UPDATE … SET board_id` 의 FK 검사(대상 게시판 행 `FOR KEY SHARE`)가 지워진 행을 만나면 `23503` 이다.
      - 처리기가 이를 대상 게시판 404 로 바꾼다(500 이 아니다 — 2-B 작성의 해석 13 과 같다). 롤백되므로 아무것도 바뀌지 않는다.
    - 옮긴 뒤 옛 슬러그로 오는 단건·댓글 목록·댓글 작성·첨부 올리기는 404 다(1.2 주소 묶음 — 이미 있는 술어, P2F-5 가 A-307 API 로 다시 본다).
11. **삭제와 파일 실물**(스펙 7.3, 6.5, 2-E2 「2-F 에 넘기는 것」)
    - `LOCK` 으로 글 행을 잠근다(id 순). 그다음 `SELECT stored_path FROM attachments WHERE post_id = ANY(?::uuid[])` 로 경로를 모으고, `DELETE FROM posts WHERE id = ANY(?::uuid[])` 로 지운다. 댓글·첨부는 CASCADE 로 함께 간다.
    - 커밋 뒤 글마다 `post.delete` 를 남기고 `AttachmentFiles.remove(paths)` 를 부른다.
      - 기록이 파일 삭제보다 앞이다(A-309 와 같다). 2-E2 최종 검토 M-3 의 창(기록이 던지면 파일이 남는다)도 같다.
      - 디스크 실패는 WARN 한 줄이고 DB 를 되돌리지 않는다(S-18).
    - 잠금이 먼저라 그 글에 올리는 중인 첨부(⑪ 이 글 행을 쥐거나 기다림)도 경로 모으기가 본다. P-207 과 같다(Review Focus 7).
12. **잠금 순서와 교착**(스펙 5.4·6.5, R2-27)
    - 문장: `LOCK = ACTOR + " SELECT p.id, p.board_id, " + postModeratable(POST_MODERATE, "p", "p.board_id") + " AS moderatable, " + postVisibleOn("p", "p.board_id") + " AS visible FROM posts p CROSS JOIN actor a WHERE p.id = ANY(?::uuid[]) ORDER BY p.id FOR UPDATE OF p"`
    - `LockRows` 가 `Sort` 위라 행을 `p.id` 순서로 잠근다. 그래서 A-307 끼리는 고리가 생기지 않는다.
    - 다른 경로와의 짝
      - P-207 과 첨부 ⑪ 은 글 행 하나만 잡는다 — 기다림만 있다.
      - 조회수 모아 쓰기는 글마다 자동 커밋 문장이다(`Views.flush`) — 고리가 없다.
      - 대상 게시판은 FK 검사가 `FOR KEY SHARE` 로 잡는다. A-305 수정(`FOR NO KEY UPDATE`)과 충돌하지 않고, A-305 삭제와는 해석 10 의 404 다.
    - 남는 고리는 R2-27 과 같은 부류다. A-307 `delete` 의 CASCADE 가 댓글을 id 순이 아닌 순서로 잠근다. 그래서 같은 댓글을 A-308 이 쥐고 있거나 답글 INSERT 의 FK 검사와 엇갈리면 `40P01`·500 이다.
      - 일괄 삭제(글 100개)는 그 창을 넓힌다. 받아들인다 — `ponytail:` 한 줄, 재시도 없음(저장소 관례).
      - 잦아지면 삭제 앞에 그 글들의 댓글을 id 순으로 잠근다. 새 고리가 없다는 것은 **추정**이다.
    - **Ruling 후보 — A-305 게시판 삭제와 A-307 이동이 겹치면 옮겨 간 글의 첨부 파일이 지워진다**(2-F 가 이동을 더해 새로 생긴 창이다)
      - 확인: `BoardsController` 삭제(:330-334)는 잠금 없는 `SELECT t.stored_path … WHERE p.board_id = ?` 로 경로를 모은 뒤 `DELETE FROM boards` 한다.
      - 차례
        1. A-307 이 게시판 A 의 글을 잠근다(B 로 옮기는 중).
        2. A-305 가 A 를 지우며 그 글들의 첨부 경로를 모은다(잠금을 기다리지 않는다).
        3. A-305 의 CASCADE 는 A-307 의 잠금을 기다린다.
        4. A-307 이 커밋한다. 다시 본 `board_id = A` 가 거짓이라 옮긴 글은 CASCADE 에서 빠진다.
        5. A-305 가 커밋하고 그 파일을 지운다.
      - 결과: 행은 게시판 B 에 남고 파일만 없다(내려받기 404 + WARN). R2-16 이 받아들인 것은 반대 방향(고아 파일)이고, 저장소 규칙은 「고아 파일이 고아 행보다 낫다」다.
      - (가) 받아들인다 — `ponytail:` 한 줄과 결정 문서 기록뿐이다.
      - (나) `BoardsController` 삭제가 경로를 모으기 전에 `SELECT p.id FROM posts p WHERE p.board_id = ? ORDER BY p.id FOR UPDATE` 로 그 게시판 글을 잠근다.
        - 기존 `ponytail:` 주석(:330)이 이미 적어 둔 올림 길이다.
        - A-307 과 같은 id 순이라 새 고리가 없다.
        - 시험은 Task 4 의 FK 경쟁 꼴로 둔다: 원시 연결이 A-307 처럼 원래 게시판 글을 잠그고 옮긴다 → A-305 삭제(재인증 창 안)를 비동기로 보낸다 → 잠금 대기 1 → `COMMIT` → 옮긴 글의 첨부 파일이 남아 있다.
      - 2-E2 코드를 건드리므로 **주 세션이 고른다.** (나)면 Task 4 에 `board/BoardsController.java` 와 그 시험(「게시판_삭제와_겹친_이동은_옮긴_글의_첨부_파일을_지우지_않는다」)을 더하고, 변이 하나(잠금 빼기 → Red)를 건다.
13. **작업 로그**(스펙 1.8)
    - `OperationLog.Action` 에 일곱을 더한다: `POST_HIDE("post.hide", "post")`·`POST_SHOW`·`POST_PIN`·`POST_UNPIN`·`POST_DELETE`·`POST_MOVE`·`POST_DENIED`. Task 3 이 여섯을, Task 4 가 `POST_MOVE` 를 더한다.
    - 요약은 「2-F 에서 정한 것」 표다. 스펙 7.3 「`post.delete` 행(요약 글 id 와 게시판 id)」은 target_id = 글 id, summary = `board=<uuid>` 로 읽는다. Task 6 에서 「결과(2-F)」 줄로 적는다.
    - 제목·본문은 남기지 않는다(P2F-7). 원문 19 A-307 「`post.moderate` 없음 403 은 남기지 않음」 그대로다(첫 줄 403).
14. **시험 표(1.6) 열**(P2F-1, 2-F 몫)
    - **고정 데이터는 바꾸지 않는다.** 검색어는 고정 글 제목(`b + " " + p`, 예: `PUBLIC SECRET`)의 낱말이다. 이 클래스에서 글을 넣는 곳은 `@BeforeAll` 하나뿐이다(확인).
      - `simple` 설정이 낱말을 소문자로 만든다.
      - 접두 질의끼리 겹치지 않는다: `public`·`members`·`private`·`none`·`z`·`published`·`hidden`·`secret`.
    - 게시판 안 `q` 열(Task 1): 요청자 열 10 × 게시판 6(MISSING 포함)에 `q = <게시판 enum 이름 소문자>` 를 보낸다.
      - 200 인지가 `Expect.boardRead` 와 같다. 404 몸은 없는 게시판과 같다.
      - 항목 id 집합은 `Expect.publicPost` 인 고정 글이다. `total` 은 `Expect.listed` 이고 `capped` 는 거짓이다.
    - 통합 검색 열(Task 2): 요청자 열 10 × 낱말 셋(`published`·`hidden`·`secret`)을 보낸다.
      - 늘 200 이다. 항목 id 집합은 「모든 고정 게시판 × 그 상태」 가운데 `Expect.publicPost` 인 고정 글이고, `total` 이 그 수다. `hidden` 은 모든 칸에서 0 이다.
      - **응답 글자 어디에도 보이지 않는 고정 글의 id·제목이 없다.** 2-E1 갤러리 표지 열과 같은 단언이다 — 요약·순서로 새지 않는다.
    - A-307 목록 열(Task 3): A-309 목록 꼴로 키는 `post.moderate`, 항목은 `POSTS` 다(DELETED 는 없다). `boards` 칸도 본다.
    - A-307 동작 거절 열(Task 3 다섯 동작, Task 4 가 `move` 를 더함)
      - 대상: C·E·P·A × `Expect.moderate(…, "post.moderate")` 가 통과가 아닌 칸 × 동작.
      - 상태가 그 함수와 같고, 404 몸은 없는 id 의 몸과 같다.
      - 글 행(`board_id, status, is_pinned, is_secret, updated_at`)과 첨부 파일이 그대로다.
      - `post.denied` 가 대상이 있으면 1, 지움 칸이면 0 늘어난다.
      - `move` 는 `target_board_id` 를 PRIVATE 로 보낸다 — 네 요청자가 모두 조정하는 게시판이라 판정이 글에서만 갈린다.
    - 이동 대상 열(Task 4)
      - 새 함수 `Expect.moveTarget(Who w, Board b)`: `canOn(w, "post.moderate", b)` 면 PASS, 아니고 `boardRead(w, b)` 면 FORBIDDEN, 아니면 NOT_FOUND 다. 입력은 기존 글자뿐이다.
      - 손으로 쓴 표로 검증한다. C: PUBLIC 403·MEMBERS 403·PRIVATE 통과·NONE 404·MISSING 404·Z 404. E·P: MISSING 만 404. A: MISSING 만 404.
      - 글은 `POSTS[PRIVATE][PUBLISHED]`(네 요청자 모두 ⓐ)다. 통과가 아닌 칸만 보낸다.
    - 「다른 슬러그」 열의 A-307 move 칸(Task 4): 기존 「옮긴_글의_옛_슬러그는…」(SQL 이동)과 같은 단언을 A-307 API 이동(E)으로 한 번 더 한다. `finally` 에서 API 로 되돌린다.
    - `BoardScope_처리기_집합이…` 대조와 `BoardAccess_를_쓰는_처리기_클래스…` 대조가 새 경로·클래스를 요구한다(해석 1).
15. **질의 수**(P2F-8, NFR-105, 스펙 1.2)
    - 게시판 안 `q`: 같은 낱말이 든 글 1개·30개에서 `%bd AS MATERIALIZED%search_vector%` 문장 증분이 같다(2 — 건수·쪽). 익명·로그인 둘로 잰다.
    - 통합 검색: 결과 1개·30개에서 같은 증분(2)이다. 익명은 `ActorQuery` 증분 0, 로그인은 1 이다(`BoardReadMatrixTest.actorQueries` 와 같은 `like`).
    - A-307 목록: 201행에서 쪽 셋(100·100·1)의 `%mb AS MATERIALIZED%` 증분이 쪽마다 같다(2).
16. **재인증 분류**(스펙 1.9): `POST /api/admin/posts/action` 은 NOT_TARGETS 다(원문 15 5.3-1 표에 없다).
17. **Ruling 후보 — 공개 검색 화면**(스펙 7.4)
    - 머리글: `features/site/SiteSearch.tsx`
      - `<form role="search" aria-label="사이트 검색">` 안에 `<label class="sr-only">검색어</label>`, `<input type="search" name="q">`(역할 searchbox — 기존 시험의 이름 없는 textbox 질의와 겹치지 않는다), 「검색」 단추가 있다.
      - 제출하면 `navigate("/search?" + new URLSearchParams({ q }))` 다. 빈 값도 간다 — 검색 화면이 안내한다.
      - `SiteHeader` 에 선택 prop `search?: ReactNode` 를 더하고 메뉴와 사용자 칸 사이에 둔다. `PublicShell` 이 `<SiteSearch />` 를 넘긴다.
      - 입력 칸은 `min-w-0` 이다. 320px 에서 가로 스크롤이 없어야 한다(`layout.spec` 이 본다).
    - `/search`: `features/boards/SearchPage.tsx`. `App.tsx` 에서 `/:slug` 보다 위에 둔다(정적 묶음 — `BoardListPage` 와 같다).
      - h1 「검색」, 같은 검색 칸(처음 값 = 주소의 `q`)
      - 「전체 N건」, 상한이면 「전체 10,000건 이상」
      - 결과 줄: 게시판 이름(글자), 제목, 요약(글자), 날짜
        - 제목은 `validSlug(board_slug) && validId(id)` 일 때만 `<Link to="/board/<slug>/<id>">` 다(`href={` 를 새로 쓰지 않는다 — html-sinks). 아니면 글자다.
      - 쪽 이동 `Pagination`, 링크 `?q=…&page=n`
      - 빈 `q` 는 요청하지 않고 「검색어를 입력하세요」, 422 는 서버 `errors.q` 를 `role="alert"` 로, 결과 0 은 「검색 결과가 없습니다」다.
    - 쿼리 키 `["boards", "search", q, page]` — 로그인·로그아웃이 `["boards"]` 를 통째로 지운다(`queries.ts` 머리 주석).
    - 게시판 목록(P-203)
      - 검색 칸: `<form role="search" aria-label="게시판 안 검색">`, 라벨 「게시판 안 검색」. 제출하면 `setParams({ q, sort? })` 다(쪽은 1로).
      - 쪽 링크와 정렬 바꾸기가 `q` 를 지킨다. 지금은 둘 다 `q` 를 버린다.
      - 상한이면 「전체 10,000건 이상」, `q` 결과 0 은 「검색 결과가 없습니다」다.
      - `usePosts(slug, page, sort, q)` 의 키 끝에 `q ?? ""` 를 더한다.
18. **Ruling 후보 — A-307 화면**(스펙 7.4)
    - `/admin/posts`(`PostsModPage.tsx`). 메뉴 「글 관리」(`post.moderate`)는 `ADMIN_SCREENS` 에서 「게시판」 뒤, 「댓글 관리」 앞이다.
    - 꼴은 `CommentsModPage` 다: 게시판 고르기(응답 `boards`, 「모든 게시판」), 커서 스택 이전·다음, `gcTime: 0`, `keepPreviousData`.
    - 줄마다
      - 고르기 칸, 게시판 이름(`boards` 의 이름 — 없으면 빈 칸), 제목(글자), 글쓴이(없으면 「이름 없음」), 상태 「게시됨」·「숨김」, 「공지」·「비밀글」 글자, 날짜
      - 줄 목록(`ul`, `flex-wrap`) — 320px 에서 넘치지 않게 A-308 과 같다.
    - 동작 단추: 고른 글이 있을 때만 「숨기기」·「보이기」·「고정」·「고정 풀기」·「옮기기」·「삭제」가 보인다.
      - 「옮기기」는 「옮길 게시판」 고르기(응답 `boards` 만)를 고른 뒤에만 보낸다. 확인 대화상자는 없다.
      - 「삭제」는 `ConfirmButton` 「글을 지울까요?」·「고른 글 N개와 그 댓글·첨부 파일이 함께 지워집니다」다.
      - 성공 알림: 「글을 숨겼습니다」·「글을 보이게 했습니다」·「글을 고정했습니다」·「고정을 풀었습니다」·「글을 옮겼습니다」·「글을 지웠습니다」. 그 뒤 고름을 비우고 h2 로 초점을 옮기고 다시 읽는다.
    - **보내는 id 는 지금 화면에 있는 줄만이다**(`picked = selected ∩ shown` — 2-D A-308 화면 수정 교훈). `target_board_id` 는 응답 `boards` 의 id 만이다.
    - 공개 글 링크가 없다. 응답에 슬러그가 없고, 숨긴 글은 공개 경로에서 404 다(A-309 와 같은 이유).
    - 작업 로그 라벨: `post.hide` 「글 숨김」, `post.show` 「글 보이기」, `post.pin` 「글 고정」, `post.unpin` 「글 고정 풀기」, `post.delete` 「글 삭제」, `post.move` 「글 이동」, `post.denied` 「글 조정 거절」.
19. **E2E**(P2F-10): `e2e/search.spec.ts` 하나 — Task 6. A-307 은 컴포넌트·API 시험이 덮는다(스펙에 E2E 기준이 없다).

## 스펙·결정의 자리 가정 정정(코드에서 확인)

| 가정 | 실제 | 이 계획 |
|---|---|---|
| 7.2 A-307 동작 `@BoardScope` 「같음」 | 1.5 규칙은 질의가 보는 키 전부 | 해석 2 |
| 7.2 요청 `targetBoardId` | JSON 은 snake_case | `target_board_id`(「2-F 에서 정한 것」) |
| 7.3 `post.delete` 「요약 글 id 와 게시판 id」 | 작업 로그는 target_id 칸이 따로 있다 | target_id 글 id, summary `board=<uuid>`(해석 13) |
| 7.3 검색 쪽 크기 | 말하지 않는다 | 20(해석 5 Ruling 후보) |
| 1.2 「질의 수 시험(P2F-8)은 익명과 로그인 둘」 | A-307 은 관리 경로라 익명이 401 | A-307 은 로그인만, 통합 검색·게시판 안 `q` 는 둘(해석 15) |
| 개요·결정 「2-F 공지」 | 정렬·「공지」 글자는 2-B 에 있다 | A-307 `pin`·`unpin` 만 더한다(Architecture) |
| 2-E2 「넘기는 것」 `WRITE_PATHS` 10쌍 넘으면 `Map.ofEntries` | 새 경로가 모두 `PATHS` | 9쌍 그대로(해석 1) |
| 부록 B P-212·A-307 빈 칸 | 2-F 가 채운다 | Task 6 |

## Review Focus

사용자 지시로 다섯이 아니라 여덟이다. 완료 기준 시험이 직접 다루지 않거나 앞 단계에서 실제로 문제가 된 입력이고, 각 시험은 소유 Task 에 넣었다.

1. **검색의 존재 노출 — 요약·순서·건수.** 보이지 않는 글은 결과 id 뿐 아니라 응답 글자 어디에도 없어야 한다(요약·제목). 건수는 보이는 글의 수와 정확히 같아야 한다. 게시판 안 `q` 가 읽을 수 없는 게시판에 오면 `q` 없을 때와 같은 404 여야 한다.
   - → Task 2 「통합_검색은_요청자_열_모두에서_판정_함수와_같고_보이지_않는_글은_응답_어디에도_없다」, Task 1 「게시판_안_q_는_요청자_열_모두에서_판정_함수와_같다」
2. **`q` 입력 검증 — 500 이 없다.** 대상 입력은 다음과 같다.
   - 빈 값·공백·연산자만
   - `a & !b | c:*`·`'`·`\`·`(`·`<->`
   - `%00`, 깨진 UTF-8(`%E0%A4`·`%ED%A0%80`)
   - ZWSP·`²½Ⅻ①`·전각 글자·분해형 é·U+20000 × 60
   - 낱말 11개·5,000자 `q`
   - → Task 1 `SearchTermsTest` 표, Task 2 「q_의_경계_입력은_500_이_아니다」
3. **검색 비용 — GIN 을 쓸 수 있는 꼴.** 술어가 생성 열 `search_vector` 를 쓰고 `to_tsvector` 를 다시 계산하지 않는다(해석 7).
   - → Task 2 「검색_술어는_생성_열_search_vector_를_쓴다」
4. **이동의 양쪽 범위와 순서.** 대상 게시판이 읽을 수 있지만 조정할 수 없으면 403, 읽지 못하면 없는 게시판과 같은 404 다. 글 ⓑ + 대상 ⓒ 는 404, 글 ⓐ + 대상 ⓑ 는 403 이다. 어느 쪽이든 아무것도 바뀌지 않는다.
   - → Task 4 「P2F_5_이동_대상이…」, 시험 표 이동 대상 열
5. **이동 뒤 데이터.** 대상 게시판이 그사이 지워져도 500 이 아니다. 커스텀 필드는 남고 타입이 달라도 보기가 200 이다. 비밀글은 비밀로 남는다. 댓글·첨부가 따라간다.
   - → Task 4 「이동_중_대상_게시판이_지워지면…」·「옮긴_글의_커스텀_필드_값은…」·「비밀글을_비밀글을_받지_않는_게시판으로…」
6. **숨긴 글은 모든 공개 길에서 빠진다** — 목록·건수·게시판 안 `q`·통합 검색·단건·댓글 목록·첨부 내려받기. A-307 에는 남는다. 숨긴 글은 고정해도 공개 목록에 없다.
   - → Task 3 「P2F_6_숨기면…」(일곱 길 + 고정한 숨긴 글)
7. **교착·잠금 순서·고아 파일.** A-307 은 대상 글을 id 순으로 잠근다. A-307 삭제는 진행 중인 첨부 올리기의 파일까지 지운다.
   - → Task 3 「A307_은_대상_글을_id_순으로_잠근다」·「A307_삭제는_진행_중인_올리기의_첨부_파일도_지운다」
8. **일괄 범위와 화면 전송.** `ids` 는 1~100개다(101 은 422, 대상을 찾기 전이다). 하나라도 걸리면 전부 거부다. 화면은 다시 읽은 목록에 없는 id 를 보내지 않는다. 커서로 조정할 수 없는 글의 존재를 물을 수 없다.
   - → Task 3 「봉투가_틀리면_422_이고_대상을_찾기_전이다」·「조정할_수_없는_글을_before_로_주면_빈_목록이다」, Task 6 「다시_읽은_목록에서_빠진_글은_동작에_실리지_않는다」

---

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리**
  - `git status` 가 깨끗하다.
  - `git branch --show-current` 는 `feat/phase2f-post-admin` 이다(main `a6a4f84` 에서 갈라짐, 이 계획 커밋 위). rebase·reset 하지 않는다.
- [ ] **Step 2: 번호·의존성** — PR 끝까지 바뀌지 않아야 한다.
  - `ls src/back/src/main/resources/db/migration` 의 마지막이 `V18__attachments.sql` 이다.
  - `git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 가 비어 있다.
- [ ] **Step 3: 기준값** — 결정 문서 「Phase 2-E2 구현 결과」의 숫자를 쓴다. 다시 재지 않는다.
  - 시험: 셸 322, 백엔드 1073 + 최종 검토 I-1 시험 1, 프런트 812, E2E 82
  - 묶음 크기: `index` 316.49 kB, `AdminGate` 84.99 kB

---

## 백엔드 — 묶음 A(Task 1~4)

### Task 1: 검색어 벗기기와 게시판 안 `q` — `SearchTerms`, 목록 `q`·`capped`, 10,000 상한, 시험 표 「게시판 안 q」 열 (스펙 7.2·7.3, P2F-1(게시판 안 q)·3·4·8(게시판 안 q), 해석 3·4·6·14·15, Review Focus 1·2)

**Files:**
- Create: `src/back/src/main/java/dev/ondolithj/board/SearchTerms.java`
- Modify: `board/PostsController.java` — `list` 의 `q`, `COUNT_Q`, `Sort` 의 `q` 문장, `PostList.capped`
- 시험
  - Create `board/SearchTermsTest.java`(Spring 없음), `board/SearchApiTest.java`(`pg_stat_statements` 문맥)
  - Modify `board/PostsApiTest`(:212), `board/BoardReadMatrixTest`, `OpenApiFileTest`(:282)
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: `PostsController.HEAD`·`VISIBLE`·`COUNT`·`PER_PAGE`·`Sort`·`page()`, `BoardController.badSlug`·`NOT_FOUND`
- Produces
  - `final class SearchTerms`(package-private)
    - `static final int CAP = 10_000`, `MAX_WORDS = 10`, `MAX_WORD = 50`
    - `static final String MATCH = "p.search_vector @@ to_tsquery('simple', ?)"`
    - `static Optional<String> tsquery(String raw)` — 해석 3
  - `PostsController`
    - `PostList(List<PostItem> items, long total, boolean capped, long page, long lastPage)`
    - `list(…, @RequestParam(required = false) String q, …)`
    - `Sort` 에 `q` 문장(이름은 구현이 정한다 — 예: `searched`), `COUNT_Q`
  - `SearchApiTest` 도우미(Task 2·3 이 쓴다): `board(String slug, List<String> rows)`·`post(UUID board, UUID author, String title, String body, String status, boolean secret)`·`reads(String like)` — `AttachmentsModApiTest`·`PostsApiTest` 꼴

- [ ] **Step 1: 실패하는 시험**
  - `SearchTermsTest`
    - 「낱말은_글자와_숫자_묶음이고_연산자는_사라진다」 — 표
      - `"a & !b | c:*"` → `"a:* & b:* & c:*"`
      - `"게시판을 찾기"` → `"게시판을:* & 찾기:*"`
      - `"x\u0000y"` → `"x:* & y:*"`
      - `"²½Ⅻ①"` → `"²½Ⅻ①:*"`(`\p{N}` 묶음 하나)
      - `"ＡＢＣ"`(전각) → `"ＡＢＣ:*"`
      - `"a​b"`(ZWSP) → `"a:* & b:*"`
      - `"<->"`·`"'"`·`"\\"`·`"("`·`"   "`·`""`·`null` → 빈 값
    - 「낱말은_열_개_낱말당_오십_코드_포인트까지이고_서로게이트를_가르지_않는다」
      - 낱말 11개 → 앞 10개
      - `"a".repeat(60)` → `"a".repeat(50) + ":*"`
      - `"𠀀".repeat(60)`(U+20000) → 결과의 `codePointCount` 가 50 + 2(`:*`)이고, 짝 없는 서로게이트가 없다
    - 「분해형은_조합형으로_모은_뒤_자른다」(해석 3 Ruling 후보) — `"é"` → `"é:*"`(U+00E9), 분해형 「한」(`"한"`) → `"한:*"`
  - `SearchApiTest`(게시판은 `CommentsModApiTest.PUBLIC` 행으로 SQL 로 만들고, 글은 SQL 로 넣는다)
    - 「게시판_안_q_는_정렬_키를_그대로_쓰고_고정_글이_먼저이며_capped_가_거짓이다」
      - 「검색 낱말」이 든 글 셋(하나는 `is_pinned`)과 낱말이 없는 글 하나를 둔다
      - `?q=낱말` → 항목 셋, 고정 글이 첫째, `total` 3, `capped` 거짓
      - `&sort=title` 이면 고정 다음 제목순이다
    - 「P2F_3_게시판_안_q_는_연산자를_벗기고_낱말_없는_q_는_q_없음과_같다」
      - 「게시판을 소개합니다」 글이 `?q=게시판` 으로 찾힌다
      - `?q=a%20%26%20!b%20%7C%20c%3A*`·`'`·`\`·`(` 는 200 이다
      - `?q=!!!` 는 `q` 없는 응답과 몸이 같다
    - 「P2F_4_맞는_글이_10001건이면_total_10000_capped_이고_마지막_쪽이_거기까지」
      - `INSERT … SELECT generate_series(1, 10001)` 로 한 게시판(`per_page` 20)에 「상한낱말」 글을 넣는다
      - `?q=상한낱말` → `total` 10000·`capped` 참·`last_page` 500
      - `&page=999999` → `page` 500·항목 20
      - 한 행을 지워 10,000 이면 `total` 10000·`capped` 거짓이다
      - `finally` 에서 지운다
    - 「게시판_안_q_한_쪽의_질의_수는_결과_수와_무관하다_익명과_로그인_둘_다」(해석 15) — 1개·30개, 증분이 같다(2)
    - 「읽을_수_없는_게시판의_q_는_q_없을_때와_같은_404」 — 부여 없는 게시판 `?q=x` 의 404 몸이 없는 게시판과 같다
  - `PostsApiTest:212` 에 `capped`(해석 1)
  - `BoardReadMatrixTest` 「게시판_안_q_는_요청자_열_모두에서_판정_함수와_같다」(해석 14)
  - `OpenApiFileTest` — `PostList` 에 `capped`
- [ ] **Step 2: Red** — `-Dtest='SearchTermsTest,SearchApiTest,PostsApiTest,BoardReadMatrixTest'`. Expected: `SearchTerms` 없음(컴파일 실패) → 만든 뒤 `q` 를 무시해 항목·`capped` 가 다름.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `OpenApiFileTest`, `gen:api`·`typecheck`. Expected: 실패 0. P2B-1·P2E-19 의 질의 수 단언이 바뀌지 않고 지난다(`q` 없는 문장 글자가 그대로).
- [ ] **Step 4: 변이**(하나씩, 되돌린 뒤 `git status`)
  - `tsquery` 가 `raw.strip() + ":*"` 를 돌려준다(벗기기 없음) → P2F-3 200 단언 Red(500)
  - `COUNT_Q` 에서 `postVisible` 빼기 → 시험 표 `total` Red
  - `q` 문장에서 `bd` JOIN 을 `boards` 로(읽기 술어 없음) → 시험 표 비공개·부여 없음 칸 Red
  - `LIMIT 10001` 빼기 → P2F-4 `capped` Red
- [ ] **Step 5: 커밋** `글 관리 1: 검색어 벗기기(글자·숫자 낱말 10개·50코드포인트, 접두 & 결합), 게시판 안 q(정렬 그대로·고정 먼저·10,000 상한·capped), 시험 표 게시판 안 q 열` + ledger 줄

### Task 2: 통합 검색 P-212 — `GET /api/search`, 존재 노출, 경계 입력, GIN 꼴, 시험 표 「통합 검색」 열 (스펙 7.2·7.3, P2F-1(통합 검색)·2·3·4·8(통합 검색), 해석 5·6·7·14·15, Review Focus 1·2·3)

**Files:**
- Create: `board/SearchController.java`
- Modify: `auth/BoardAccess.java` — `readable` 의 `bd` 에 `b.slug, b.name`
- 시험(Modify): `board/SearchApiTest`, `board/BoardReadMatrixTest`, `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: `SearchTerms.tsquery`·`MATCH`·`CAP`(Task 1), `PostsController.page`, `BoardAccess.ACTOR`·`readable`·`postVisible`·`binds`
- Produces
  - `@RestController class SearchController`
    - `static final int PER_PAGE = 20`
    - SQL `HEAD`·`COUNT`·`PAGE`(해석 5) — package-private(구조 시험이 읽는다)
    - `record SearchItem(String boardSlug, String boardName, UUID id, String title, String snippet, @Schema(nullable = true) String authorName, Instant createdAt)`
    - `record SearchList(List<SearchItem> items, long total, boolean capped, long page, long lastPage)`
    - `SearchList search(@RequestParam(required = false) String q, @RequestParam(required = false) String page, @AuthenticationPrincipal Actor actor)` — `@PublicApi @BoardScope({POST_READ, POST_READ_SECRET}) @GetMapping("/api/search")`
    - `@ApiResponse` 200·422
  - `BoardReadMatrixTest`: `PATHS` + `GET /api/search`, 클래스 목록 + `SearchController`

- [ ] **Step 1: 실패하는 시험**
  - `SearchApiTest`
    - 「P2F_2_비밀글_본문에만_있는_낱말은_작성자와_read_secret_보유자에게만_나오고_다른_사람의_건수는_0」
      - 공개 프리셋 게시판에 W 의 비밀글 하나를 둔다. 본문에만 「비밀낱말」이 있다
      - W·`post.read_secret` 범위 보유자는 `total` 1 이고 그 글이 있다
      - 익명·다른 회원은 `total` 0·`items` 빈 값이다. 응답 글자에 그 글 id·제목·본문 조각이 없다
    - 「P2F_3_연산자_따옴표_백슬래시_괄호는_오류_없이_낱말로만_찾고_게시판을이_게시판으로_찾힌다」
      - `a & !b | c:*`·`'`·`\`·`(` 가 200 이다
      - 「게시판을 …」 글이 `q=게시판` 으로 나온다
      - `q` 없음·`q=` ·`q=!!!` 는 422 이고 `errors.q` 가 「검색어를 입력하세요」다
    - 「P2F_4_…」(Task 1 시험에 더한다) — 같은 고정 데이터로 `/api/search?q=상한낱말` → `total` 10000·`capped` 참·`last_page` 500, `page=999999` → 500·20항목. 10,000 이면 `capped` 거짓
    - 「P2F_8_통합_검색_한_쪽의_질의_수는_결과_수와_무관하다_익명과_로그인_둘_다」(해석 15)
    - 「통합_검색은_최신순이고_요약은_평문_앞_150자이며_응답에_이메일이_없다」
      - 세 게시판의 글이 `created_at` 내림차순이다(고정 글도 시간 자리)
      - 평문 200자 글의 `snippet` 은 앞 150자다
      - 응답에 `@ondolith.test` 가 없다. 글쓴이가 지워진 글은 `author_name` 이 null 이다
    - Review Focus 2 「q_의_경계_입력은_500_이_아니다」
      - 원시 질의 문자열로 보낸다(`TestHttp.get` 에 그대로)
      - 대상: `%00`, `%E0%A4`, `%ED%A0%80`, `%ZZ`, `%E2%80%8B`, `%C2%B2%C2%BD%E2%85%AB%E2%91%A0`, 전각, 분해형 é, U+20000 × 60, 낱말 11개, 5,000자 ASCII 낱말들
      - 모두 500 이 아니다. 올바른 UTF-8 인 것은 200 또는 422 다. 400 이 나오면 그 입력과 몸을 결과 절에 사실로 적는다(Tomcat 이 처리기 앞에서 막는다)
      - 같은 입력을 게시판 목록 `?q=` 로도 보낸다
    - Review Focus 3 「검색_술어는_생성_열_search_vector_를_쓴다」(해석 7)
      - `SearchController.COUNT`·`PAGE`, `PostsController` 의 `COUNT_Q`·`Sort.values()` 의 `q` 문장 모두가 `SearchTerms.MATCH` 를 담는다
      - 그 어느 것도 `to_tsvector(` 를 담지 않는다
  - `BoardReadMatrixTest` 「통합_검색은_요청자_열_모두에서_판정_함수와_같고_보이지_않는_글은_응답_어디에도_없다」(해석 14)
  - `OpenApiFileTest`
    - 경로 `/api/search`(정렬 자리), 응답 코드 집합 `200·422`
    - `SearchList`(`items, total, capped, page, last_page`)·`SearchItem` 칸
- [ ] **Step 2: Red** — `-Dtest='SearchApiTest,BoardReadMatrixTest'`. Expected: `/api/search` 404·대조 시험 불일치.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `OpenApiFileTest,PostsApiTest,CommentsApiTest,AttachmentsApiTest`(`readable` 칸이 바뀐 호출처), `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩)
  - `HEAD` 를 `readable` 없이 `boards` 전부로 → 시험 표 비공개·부여 없음 칸 Red
  - `postVisible` 을 `p.status = 'published'` 만으로(비밀 조건 없음) → P2F-2·시험 표 `secret` Red
  - `COUNT` 에서만 `bd` JOIN 을 빼기(건수로 새기) → 시험 표 `total` Red
  - `MATCH` 대신 `to_tsvector('simple', p.title || ' ' || p.body) @@ …` → 구조 시험 Red(결과는 같다 — 이 시험만 지킨다)
  - `tsquery` 대신 원문 `q` 를 바인드 → P2F-3·경계 입력 Red(500)
- [ ] **Step 5: 커밋** `글 관리 2: 통합 검색 P-212(읽을 수 있는 게시판 CTE·공개 모드·최신순·요약 150자·10,000 상한·쪽 20), 경계 입력 500 없음, 생성 열 술어 구조 시험, 시험 표 통합 검색 열` + ledger 줄

### Task 3: A-307 목록·동작(숨김·보이기·고정·고정 풀기·삭제) — 거절 셋, 잠금 순서, 파일 실물 삭제, 작업 로그, 재인증 분류, 시험 표 A-307 열 (스펙 7.2·7.3, 1.7·1.8·1.9, P2F-1(A-307)·5(숨김)·6·7·8(A-307), 해석 8·9·11~16, Review Focus 6·7·8)

**Files:**
- Create: `board/PostsModController.java`
- Modify: `shared/OperationLog.java` — `POST_HIDE`·`POST_SHOW`·`POST_PIN`·`POST_UNPIN`·`POST_DELETE`·`POST_DENIED`
- 시험
  - Create `board/PostsModApiTest.java`(`pg_stat_statements` 문맥)
  - Modify `board/BoardReadMatrixTest`, `auth/ReauthTargetsTest`, `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes
  - `BoardAccess.moderatable`·`postModeratable`·`postVisibleOn`·`secretOk`, `CommentsModController.ModBoard`
  - `AttachmentFiles.remove`, `PostsController.NOT_FOUND`, `OperationLog`
  - 시험: `AttachmentsApiTest` 의 올리기 흉내 꼴, `AuthFixture.awaitLockWaiters`
- Produces
  - `record PostModItem(UUID id, UUID boardId, String title, @Schema(nullable = true) String authorName, String status, boolean pinned, boolean secret, Instant createdAt)`
  - `record PostModList(List<CommentsModController.ModBoard> boards, List<PostModItem> items, @Schema(nullable = true) UUID next)`
  - `record PostAction(List<UUID> ids, String action, UUID targetBoardId)` — 받을 칸만. `target_board_id` 는 Task 4 가 쓴다
  - `PostModList list(@RequestParam(required = false) UUID board, @RequestParam(required = false) UUID before, @AuthenticationPrincipal Actor actor)` — `@RequiresPermission(ADMIN_ACCESS) @BoardScope({POST_MODERATE, POST_READ_SECRET}) @GetMapping("/api/admin/posts")`
  - `ResponseEntity<Void> act(@RequestBody PostAction in, @AuthenticationPrincipal Actor actor, HttpServletRequest request)` — `@RequiresPermission(ADMIN_ACCESS) @BoardScope({POST_MODERATE, POST_READ_SECRET, POST_READ}) @PostMapping("/api/admin/posts/action")`
  - SQL `HEAD`·`BOARDS`·`ITEMS`(해석 8), `LOCK`(해석 12) — 기록기를 부르므로 `@Transactional` 을 달지 않는다
  - 이 Task 의 동작 허용 목록은 `hide`·`show`·`pin`·`unpin`·`delete` 다. `move` 는 Task 4 까지 422 `errors.action` 이다
  - `BoardReadMatrixTest`: `PATHS` + 경로 둘, 클래스 목록 + `PostsModController`

- [ ] **Step 1: 실패하는 시험**
  - `PostsModApiTest`
    - 고정 역할은 `pm_c` 다(전역 `admin.access` + 비공개 게시판 범위 `post.moderate` — `AttachmentsModApiTest` 꼴).
    - 게시판은 공개(`CommentsModApiTest.PUBLIC`)·비공개(`pm_c` 범위)·부여 없음을 SQL 로 둔다.
    - 「P2F_5_C_가_공개_게시판_발행_글을_섞어_숨기면_403_post_denied_이고_아무것도_바뀌지_않는다」
      - ids = [비공개 발행 글, 공개 발행 글], `hide` → 403 「권한이 없습니다」
      - 두 글 모두 `status` 가 그대로다
      - `post.denied` 는 공개 글에 한 행(요약 `hide scope`)이다
    - 「P2F_5_C_가_공개_게시판의_비밀글_숨긴_글을_섞으면_404_post_denied_이고_없는_id_는_행이_없다」
      - [비공개 발행, 공개 비밀글] → 404, [비공개 발행, 공개 숨긴 글] → 404
      - [비공개 발행, 공개 발행, 공개 비밀글] → 404(404 가 403 보다 앞)
      - 404 몸 셋이 없는 id 의 몸과 같다(`instance` 를 뺀다)
      - `post.denied` 는 범위 밖 글마다 한 행이고, 없는 id 는 행이 없다. 아무것도 바뀌지 않는다
    - Review Focus 6 「P2F_6_숨기면_공개_목록_건수_검색_게시판_안_q_단건_댓글_첨부에서_빠지고_A307_에는_남으며_보이면_돌아온다」
      - E 가 공개 게시판의 「숨김낱말」 글(댓글·첨부 행 하나씩)을 `hide` 한다
      - 익명 기준으로 일곱 길에서 빠진다: 목록 항목·`total`, `?q=숨김낱말`, `/api/search?q=숨김낱말`, 단건·댓글 목록·첨부 내려받기 404
      - A-307 목록에는 `status` 「hidden」으로 있다
      - `show` 뒤 일곱 길이 모두 돌아온다
      - 숨긴 채로 `pin` 해도 공개 목록에 없다
    - 「P2F_6_고정하면_공개_목록_1쪽_맨_앞이고_풀면_제자리다」 — 글 25개(`per_page` 20)에서 가장 오래된 글을 `pin` → 1쪽 첫 항목. `unpin` → 2쪽 끝
    - 「P2F_6_삭제는_댓글_첨부_행과_첨부_파일까지_지운다」 — 첨부 둘·댓글 둘인 글 둘을 한 요청으로 `delete` → 204, 글·댓글·첨부 행과 파일이 없다
    - 「P2F_7_동작은_글마다_한_행이고_요약에_제목과_본문이_없다」
      - 글 둘에 다섯 동작을 차례로 보낸다(이미 숨긴 글 숨기기 포함 — 해석 9 Ruling 후보)
      - 동작마다 글 수만큼 행이 생긴다. target_id 는 글 id 이고 요약은 `board=<그 글의 게시판 id>` 다
      - 어느 행에도 제목·본문 글자가 없다
      - 조정 동작 뒤 `updated_at` 이 그대로다(해석 9)
    - 「어디에서도_post_moderate_가_없는_admin_access_보유자는_목록과_동작이_403_이고_기록이_없다」
    - Review Focus 8 「봉투가_틀리면_422_이고_대상을_찾기_전이다」
      - 각 갈래: `ids` 빈 배열·101개·null 원소·중복, `action` `edit`·`HIDE`·없음
      - 모두 422 이고 `errors` 의 칸 이름이 맞다
      - 101개 갈래의 id 는 모두 없는 id 다 — 404 가 아니라 422 로 봉투가 먼저임을 보인다
      - `ids` 원소가 `abc` 면 400 이다. 행·기록 증분이 0 이다
    - 「boards_는_C_에게_비공개_하나_E_에게_모든_게시판이고_조정할_수_없는_board_와_없는_board_는_같은_200_빈_목록_abc_는_400」(P2D-14 꼴)
    - Review Focus 8 「조정할_수_없는_글을_before_로_주면_빈_목록이다」 — C 가 공개 게시판 글 id 를 `before` 로 주면 200 `items: []`·`next: null` 이다. 없는 id 와 같다
    - 「P2F_8_A307_목록은_100행씩_이전_다음으로_끝까지_넘기고_질의_수가_쪽마다_같다」 — 201행(숨긴 글 섞임) → 100·100·1, `next` 마지막 null, 쪽마다 증분이 같다
    - Review Focus 7 「A307_은_대상_글을_id_순으로_잠근다」
      - 글 둘의 순서를 SQL `ORDER BY id` 로 정한다(`lo` < `hi`)
      - 원시 연결 1 이 `BEGIN` 뒤 `hi` 를 `FOR UPDATE` 로 쥔다
      - E 가 `{ids: [hi, lo], action: hide}` 를 비동기로 보낸다. `awaitLockWaiters(1)` 을 기다린다
      - 원시 연결 2 의 `SELECT 1 FROM posts WHERE id = lo FOR UPDATE NOWAIT` 가 `55P03` 이다(A-307 이 `lo` 를 이미 쥐었다)
      - 연결 1 `ROLLBACK` → 204
    - Review Focus 7 「A307_삭제는_진행_중인_올리기의_첨부_파일도_지운다」 — 2-E2 「글_삭제는_진행_중인_올리기의…」 꼴
      - 원시 연결: 글 행 `FOR UPDATE` → 첨부 행 INSERT와 파일 쓰기
      - E 의 A-307 `delete` 를 비동기로 보낸다. 잠금 대기 1 을 본 뒤 `COMMIT`
      - 204 이고 행·파일이 없다
  - `BoardReadMatrixTest`
    - 「A307_목록은_요청자_열_모두에서_판정_함수와_같다」(해석 14)
    - 「A307_동작의_거절_칸은_판정_함수와_같고_행과_파일이_그대로다」(다섯 동작 — 해석 14)
  - `ReauthTargetsTest`(해석 1·16)
  - `OpenApiFileTest`
    - 경로 둘(정렬 자리)
    - 응답 코드: 목록 `200·400·401·403·429`, 동작 `204·400·401·403·404·422·429`
    - `PostModItem`·`PostModList`·`PostAction`(`ids, action, target_board_id`) 칸
- [ ] **Step 2: Red** — `-Dtest='PostsModApiTest,BoardReadMatrixTest,ReauthTargetsTest'`. Expected: 경로 없음(404·405)·분류 없음·대조 불일치.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `OpenApiFileTest`, `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩)
  - 첫 줄 `anyBoard` 검사 빼기 → 「어디에서도…」 Red
  - ⓒ 를 403 으로 → 시험 표 404 칸·P2F-5 404 Red
  - ⓑ 를 404 로 → P2F-5 403 Red
  - `post.denied` 기록 빼기 → P2F-5·시험 표 Red
  - 판정을 글마다 따로 해 통과한 것만 적용(전부 아니면 무를 깨기) → P2F-5 「아무것도 바뀌지 않는다」 Red
  - `LOCK` 의 ⓐ 술어를 `postVisibleOn`(공개 모드)으로 → C 의 공개 게시판 칸이 통과로 Red
  - `ITEMS` 에서 `secretOk` 빼기 → 시험 표 목록 비밀 칸 Red
  - `boards` 를 `mb` 대신 모든 게시판으로 → 시험 표 `boards`·P2D-14 꼴 Red
  - 커서 행의 `mb`·비밀 조건 빼기 → 「조정할_수_없는_글을_before_로…」 Red
  - `ORDER BY p.id` → `ORDER BY p.id DESC` → 잠금 순서 시험 Red
  - 경로 모으기를 `LOCK` 앞으로(잠금 없이) → 진행 중 올리기 시험 Red
  - `delete` 의 `remove` 빼기 → P2F-6 파일 Red
  - `ids` 상한 검사 빼기 → 101개 갈래 Red(404)
- [ ] **Step 5: 커밋** `글 관리 3: A-307 글 관리 목록·숨김·보이기·고정·고정 풀기·삭제(조정 가능 게시판만, 보이지 않는 대상 404·범위 밖 403 + post.denied, 전부 아니면 무, id 순 잠금, 첨부 파일 실물 삭제), 재인증 분류` + ledger 줄

### Task 4: A-307 이동 — 양쪽 범위, 대상 게시판 404·403, 커스텀 필드·비밀·댓글·첨부, FK 경쟁, 옛 슬러그, 시험 표 이동 칸 + 백엔드 전체 (스펙 7.3 move, S-32, P2F-5(이동)·7(이동), 해석 10·13·14, Review Focus 4·5)

**Files:**
- Modify
  - `board/PostsModController.java` — `move`, `TARGET`, 23503 → 404
  - `shared/OperationLog.java` — `POST_MOVE`
- 시험(Modify): `board/PostsModApiTest`, `board/Expect`, `board/BoardReadMatrixTest`

**Interfaces:**
- Consumes: Task 3 의 `PostsModController`·`PostAction.targetBoardId`·`LOCK`, `BoardController.NOT_FOUND`, `BoardAccess.canOn`
- Produces
  - SQL `TARGET`(해석 10)
  - 동작 허용 목록에 `move`
  - `Expect.moveTarget(Who w, Board b): Act`(해석 14)

- [ ] **Step 1: 실패하는 시험**
  - `PostsModApiTest`
    - Review Focus 4 「P2F_5_이동_대상이_읽을_수_있지만_조정할_수_없으면_403_읽지도_못하면_없는_게시판과_같은_404_이며_post_denied_가_남는다」
      - 모두 C 가 비공개 게시판 발행 글을 옮긴다
      - 대상 공개 게시판 → 403 「권한이 없습니다」. `post.denied` 가 글마다 한 행이고 요약은 `move target_scope` 다
      - 대상 부여 없는 게시판 → 404 「게시판을 찾을 수 없습니다」. 몸이 없는 UUID 대상과 같고, `post.denied` 가 한 행 늘어난다
      - 대상 없는 UUID → 404, 행이 없다
      - 섞기: [공개 발행 글(ⓑ)] + 대상 부여 없음(ⓒ) → 404. [비공개 발행(ⓐ)] + 대상 공개(ⓑ) → 403
      - 어느 갈래든 글의 `board_id` 가 그대로다
    - 「P2F_5_양쪽_범위가_있으면_옮겨지고_post_move_요약이_from_to_이다」 — C 에게 두 비공개 게시판의 범위를 주고 옮긴다. 204, `board_id` 가 바뀌었고 `post.move` 요약이 `from=<원래> to=<대상>` 이다
    - 「P2F_5_옮긴_글은_옛_슬러그의_단건_댓글_목록_댓글_작성_첨부_올리기가_404이고_새_슬러그로는_200」
      - W 의 공개 게시판 글(첨부 허용)을 E 가 회원전용 게시판으로 옮긴다
      - 옛 슬러그: 단건·댓글 목록·W 의 댓글 작성·W 의 첨부 올리기(머리만)가 모두 404 다
      - 새 슬러그: 단건·댓글 목록이 200 이다
    - 「move_에_target_board_id_가_없으면_422_이고_다른_동작의_target_board_id_는_읽지_않는다」
      - `move` + `target_board_id` 없음 → 422 `errors.target_board_id`
      - `hide` + 없는 게시판 id 의 `target_board_id` → 204(해석 9 Ruling 후보)
    - Review Focus 5 「옮긴_글의_커스텀_필드_값은_남고_대상_정의의_키만_보이며_타입이_달라도_보기는_200_이고_보내지_않은_수정은_204」
      - 원래 게시판 필드 `price`(text)·`color`(select) → 대상 게시판 필드 `price`(number)
      - 옮긴 뒤 행의 `custom_fields` 는 바뀌지 않았다
      - 보기 `custom_fields` 는 `{price: "<원래 문자열>"}` 만이고 200 이다
      - 목록 200
      - W 의 수정(`customFields` 없음) → 204, 행 값이 그대로다
    - Review Focus 5 「비밀글을_비밀글을_받지_않는_게시판으로_옮겨도_비밀이고_댓글과_첨부가_따라간다」 — `allow_secret`·`allow_comments`·`allow_attachments` 가 거짓인 대상. `is_secret` 이 참으로 남고, 댓글 목록·첨부 내려받기가 작성자에게 200 이다
    - Review Focus 5 「이동_중_대상_게시판이_지워지면_404_이고_아무것도_바뀌지_않는다」(해석 10)
      - 원시 연결: `BEGIN` → 대상 게시판 `DELETE`(커밋 전)
      - E 의 `move` 를 비동기로 보낸다. 잠금 대기 1 을 본 뒤 `COMMIT`
      - 404 「게시판을 찾을 수 없습니다」다. 글의 `board_id` 가 그대로이고 `post.move` 가 없다
  - `BoardReadMatrixTest`
    - 「판정_함수가_손으로_쓴_이동_대상_표와_같다」(해석 14)
    - 「A307_이동_대상의_거절_칸은_판정_함수와_같고_글이_그대로다」
    - 「A307_동작의_거절_칸은…」(Task 3 시험)에 `move` 를 더한다
    - 「A307_로_옮긴_글의_옛_슬러그는_모든_칸_404이고_새_슬러그는_판정_함수와_같다」
- [ ] **Step 2: Red** — `-Dtest='PostsModApiTest,BoardReadMatrixTest'`. Expected: `move` 가 422 `errors.action`·`moveTarget` 없음(컴파일 실패).
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `OpenApiFileTest`. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩)
  - 대상 게시판 판정 빼기(원래 범위만) → P2F-5 403·404 Red(R2-13 스코프 빠져나가기)
  - 대상 판정을 `canOn(POST_READ)` 로 → 공개 대상 403 Red
  - 대상 ⓒ 를 403 으로(읽지 못하는 게시판의 존재 노출) → 부여 없음 404 Red
  - 판정 순서를 글 403 → 대상 404 로 → 섞기 갈래 Red
  - `23503` 처리 빼기 → FK 경쟁 시험 Red(500)
  - `move target_scope` 기록 빼기 → P2F-5 행 수 Red
- [ ] **Step 5: 커밋** `글 관리 4: A-307 이동(원래·대상 양쪽 범위, 대상 게시판 404·403 + post.denied move target_scope, 커스텀 필드·비밀·댓글·첨부 그대로, 그사이 지워진 대상 404), 시험 표 이동 대상·API 이동 옛 슬러그 칸` + ledger 줄
- [ ] **Step 6: (묶음 A 끝) 셸 시험** — `for t in tests/*.test.sh; do bash "$t" || exit 1; done`
- [ ] **Step 7: (묶음 A 끝) 백엔드 전체** — `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test`
  - Expected: 실패 0. 숫자를 적는다(기준 1074 + 새 시험).
  - 해석 1 표 밖의 실패는 고치기 전에 멈추고 보고한다. Testcontainers 잔여 0 을 확인한다.

---

## 프런트·마감 — 묶음 B(Task 5~6)

### Task 5: 공개 검색 — 머리글 검색 칸, `/search` 결과 화면, 게시판 목록 검색 칸·`q` 쪽 링크·「10,000건 이상」 (스펙 7.4 P-212·게시판 목록, 해석 17)

**Files:**
- Create
  - `src/front/src/features/site/SiteSearch.tsx`
  - `src/front/src/features/boards/SearchPage.tsx`, `SearchPage.test.tsx`
- Modify
  - `features/site/SiteHeader.tsx`(선택 prop `search`), `features/site/PublicShell.tsx`
  - `features/boards/BoardListPage.tsx`, `features/boards/queries.ts`, `app/App.tsx`(`/search` 라우트)
- 시험(Modify): `features/site/PublicShell.test.tsx`, `features/boards/BoardListPage.test.tsx`

**Interfaces:**
- Consumes(`schema.d.ts`, Task 1·2): `SearchList`·`SearchItem`, `PostList.capped`, 경로 `/api/search`·`/api/boards/{slug}/posts`(`q`)
- Produces
  - `export function useSearch(q: string, page: string | null)` — `queries.ts`. 키는 `["boards", "search", q, page ?? ""]`, `enabled: q.trim() !== ""`. 422 면 `{ invalid: string }`(서버 `errors.q`)을 돌려준다
  - `usePosts(slug, page, sort, q: string | null)` — 키 끝에 `q ?? ""`
  - `export function SearchPage()`, `export function SiteSearch()`
  - `SiteHeader({ …, search?: ReactNode })`

- [ ] **Step 1: 실패하는 시험**
  - `SearchPage.test`
    - 「검색어가_없으면_요청하지_않고_입력_칸과_안내만_보인다」
    - 「결과는_게시판_이름_제목_요약_날짜를_글자로_그리고_제목은_글로_가는_링크다」
      - 제목 `<b>x</b>`·요약 `<script>alert(1)</script>`·게시판 이름 `<i>y</i>` 가 글자다(요소 없음)
      - 링크 `href` = `/board/free/<id>`
    - 「서버_꼴이_아닌_슬러그나_id_는_링크가_아니다」 — `board_slug` `../x`·`id` `abc` 줄은 제목이 글자다
    - 「상한이면_전체_10000건_이상이고_쪽_링크에_q_가_실린다」 — `capped` 참 → 「전체 10,000건 이상」, 둘째 쪽 링크의 `q`·`page`
    - 「422_면_서버_문구를_alert_로_알린다」
    - 「다시_검색하면_q_로_다시_읽고_1쪽이다」
    - 「결과가_없으면_검색_결과가_없습니다」
    - 「검색_쿼리_키는_boards_아래다」 — 결과가 요청자마다 달라 로그인·로그아웃이 지우는 `["boards", …]` 아래에 있어야 한다(`queries.ts` 머리 주석)
  - `PublicShell.test`
    - 「머리글_검색_칸에서_Enter_면_q_를_싣고_search_로_간다」 — searchbox 「검색어」에 `게시판 소개` 입력 → 주소 `/search?q=게시판+소개`(URLSearchParams 꼴)
    - 「머리글_검색_칸은_banner_안의_search_역할이다」
  - `BoardListPage.test`
    - 「게시판_안_검색은_q_로_다시_읽고_쪽_링크와_정렬_바꾸기가_q_를_지킨다」
    - 「q_결과가_상한이면_전체_10000건_이상이고_없으면_검색_결과가_없습니다」
    - 기존 정렬·쪽 시험은 그대로 지나야 한다
- [ ] **Step 2: Red** — `cd src/front && nice -n 19 npx vitest run src/features/boards src/features/site/PublicShell.test.tsx`. Expected: 모듈 없음·검색 칸 없음.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `npm run typecheck`, `bash tests/html-sinks.test.sh`. Expected: 실패 0. html-sinks 예외 표는 바뀌지 않는다(`<Link to>` 만 쓴다).
- [ ] **Step 4: 변이**(보안만)
  - 요약을 `dangerouslySetInnerHTML` 로 → 글자 시험·html-sinks Red
  - 제목 링크에서 `validSlug`·`validId` 빼기 → 「서버_꼴이_아닌…」 Red
  - 검색 쿼리 키를 `["search", …]`(로그인·로그아웃이 지우지 않는 자리)로 → 「검색_쿼리_키는_boards_아래다」 Red
- [ ] **Step 5: 커밋** `글 관리 5: 공개 검색 — 머리글 검색 칸, /search 결과(게시판·제목·요약·날짜, 10,000건 이상), 게시판 목록 검색 칸과 q 를 지키는 쪽·정렬` + ledger 줄

### Task 6: ▶ A-307 화면·E2E·PR 2-F 경계 — `PostsModPage`, 메뉴 「글 관리」, 작업 로그 라벨, `search.spec`, 문서 정정, 전체 시험·빌드·공개 점검·PR 메모 (스펙 7.4 A-307, P2F-9·10, 해석 18·19, 「자리 가정 정정」 표)

**Files:**
- Create
  - `src/front/src/features/admin/PostsModPage.tsx`, `PostsModPage.test.tsx`
  - `src/front/e2e/search.spec.ts`
- Modify
  - `features/admin/AdminLayout.tsx` — `ADMIN_SCREENS` 한 줄(`path` 형에 `"posts"`)
  - `AdminLayout.test.tsx`(:146·:152), `features/admin/OplogPage.tsx`·`OplogPage.test.tsx`(라벨 일곱)
  - E2E `e2e/admin.spec.ts:8`·`e2e/users.spec.ts:108`
  - `docs/decisions.md`, `docs/appendix-a.md`, `docs/appendix-b.md`, 스펙(Step 5)

**Interfaces:**
- Consumes
  - `/api/admin/posts`·`/api/admin/posts/action`(Task 3·4), `PostModItem`·`PostModList`·`PostAction`
  - `CommentsModPage` 의 꼴(커서 스택·`keepPreviousData`·`gcTime: 0`·`useSave`·`ConfirmButton`·`picked`)
  - E2E: `installSite`·`loginAdmin`·`watch`(`stack.ts`), `adminPost`(`mailbox.ts`), `stack.sql`

- [ ] **Step 1: 실패하는 시험**
  - `PostsModPage.test`
    - 「목록은_게시판_이름_제목_글쓴이_상태_공지_비밀글을_글자로_그린다」 — 제목 `<b>x</b>` 가 글자, `hidden` → 「숨김」, `pinned` → 「공지」
    - 「게시판을_고르면_board_로_다시_읽고_다음은_next_를_이전은_앞_커서를_보낸다」
    - 「고른_글에_숨기기_보이기_고정_고정_풀기를_보내고_다시_읽는다」 — 몸 `{ids, action}`, 성공 알림 문구(해석 18)
    - 「옮기기는_옮길_게시판을_고른_뒤에만_보내고_target_board_id_는_응답의_boards_에서만」
    - 「삭제는_묻고_보낸다」
    - Review Focus 8 「다시_읽은_목록에서_빠진_글은_동작에_실리지_않는다」 — 두 줄을 고른 뒤 다시 읽은 목록에서 하나가 빠지면 보낸 `ids` 는 남은 하나다
    - 「동작의_403_404_는_서버_detail_알림」
    - 「불러오기_403_은_권한이_없습니다」
    - 「줄과_단추는_줄바꿈된다」(320px 클래스 단언)
    - 「공개_글_링크가_없다」(해석 18)
  - `AdminLayout.test` :146·:152(해석 1)
  - `OplogPage.test` 「post_동작_일곱의_라벨」
- [ ] **Step 2: Red** — `npx vitest run src/features/admin/PostsModPage.test.tsx src/features/admin/AdminLayout.test.tsx src/features/admin/OplogPage.test.tsx`. Expected: 모듈 없음·메뉴 없음·라벨 없음.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `npm run typecheck`, `bash tests/html-sinks.test.sh`. 변이(보안만)는 둘이다. 각각 되돌린 뒤 `git status` 를 본다.
  - 보낼 때 `picked` 대신 `selected` → 「다시_읽은_목록에서…」 Red
  - 제목을 `dangerouslySetInnerHTML` 로 → 글자 시험·html-sinks Red
- [ ] **Step 4: E2E** — `e2e/search.spec.ts` 하나(P2F-10): 「방문자가 머리글 검색 칸에서 키보드로 찾고 결과에서 글로 가며, 320px 에서 가로 스크롤이 없다」
  - 준비
    - `installSite`·`loginAdmin` 뒤 `adminPost` 로 공개 프리셋 게시판 `e2e-sr`(`allow_secret: true`)를 만든다
    - 그 게시판에 「검색낱말 소개」 글을 `adminPost` 로 쓴다(관리자는 superuser)
    - 비밀글 「검색낱말 비밀」도 하나 쓴다
  - 익명 문맥
    - `/` 에서 searchbox 「검색어」에 초점을 두고 `검색낱말` 을 쳐 Enter
    - `/search?q=…` 에 「전체 1건」, 결과 링크 「검색낱말 소개」가 있고 비밀글 제목이 없다
    - 결과 링크에 초점을 두고 Enter → 글 보기 h1 「검색낱말 소개」
  - 320px 에서 `/` 머리글·`/search` 의 `scrollWidth - clientWidth ≤ 0`
  - CSP 예외를 받지 않는다(`watch`)
  - Red 확인: `PublicShell` 에서 `search={<SiteSearch />}` 를 빼면 Red 다. 결과를 적고 되돌린다.
  - E2E 메뉴 배열 둘(`admin.spec:8`·`users.spec:108`)에 「글 관리」를 더한다(해석 1).
  - 실행: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B -DskipTests package`, 그다음 `cd src/front && nice -n 19 npx playwright test e2e/search.spec.ts e2e/admin.spec.ts e2e/users.spec.ts e2e/layout.spec.ts e2e/themes.spec.ts`. Expected: 실패 0. `layout.spec`·`themes.spec` 은 머리글 배치를 단언한다 — 검색 칸 때문에 깨지면 고치기 전에 멈추고 보고한다.
- [ ] **Step 5: 문서 정정**(「자리 가정 정정」 표)
  - 스펙 7.2 표 아래 「결과(2-F)」
    - A-307 동작의 `@BoardScope` 값(해석 2)
    - JSON `target_board_id`, 응답 `capped`, 통합 검색 쪽 크기 20(해석 5)
  - 스펙 7.3 「결과(2-F)」
    - 검색어 벗기기의 실제 규칙(NFC·코드 포인트 — 해석 3)
    - 조정 동작이 바꾸는 칸(해석 9)
    - 거절 기록 모양(`move target_scope` — 해석 10)
    - `post.delete` 요약(해석 13), 대상 게시판 그사이 삭제 404(해석 10)
    - 잠금 순서와 남는 교착(해석 12)
    - 실행 계획 시험을 두지 않은 까닭(해석 7)
  - 스펙 1.6 경로 표 2-F 행 「결과(2-F)」 — 시험 이름
  - 스펙 1.2 질의 수 문장 — A-307 은 로그인만(「자리 가정 정정」)
  - 스펙 P2F-1~10 끝에 「결과(2-F): <시험 이름>」 한 줄씩
  - 스펙 10절 R2-20·R2-27 「결과(2-F)」(구조 시험·일괄 삭제 창)
  - 부록 A FR-507(검색)·FR-508(검색 쪽·상한)·FR-509(게시판 안 `q`)
  - 부록 B P-203(검색 칸), P-212, A-307
- [ ] **Step 6: 결정 문서** — `## Phase 2-F 구현 결과 (<날짜>)` 절을 「Phase 2-E2 독립 최종 검토」 뒤에 둔다. 담는 것:
  - 기본 사실: Task 별 커밋. 마이그레이션 없음·새 의존성 없음은 `git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 가 빈 값이고 `ls …/db/migration` 마지막이 V18 인 것으로 보인다
  - 이 계획 「스펙 해석」 1~19 의 실제 결과
    - Ruling 후보: 해석 3(NFC)·5(쪽 20·한도 없음)·7(실행 계획 시험 없음)·9·10·12(게시판 삭제·이동 경쟁)·17·18
    - 사실로 적을 것
      - 경계 입력 가운데 400 이 나온 입력과 몸(Tomcat)
      - 어휘소 없는 낱말(`²`)이 실제로 NOTICE 인지 — 해석 3 「추정」
      - 해석 12 「새 고리가 없다」가 시험으로 어떻게 됐는지
  - **P2F-9 대조표**(원문 `80-roadmap.md` Phase 2 완료 기준 — 원문 W2-26)
    - ① 게시판 + 필드 → 코드 수정 없이 폼·목록: `e2e/fields.spec.ts` 「관리자가 A-306 에서 필수 고르기 필드를 더하면…」(P2C-1)
    - ② 4중 검증: `AttachmentsApiTest` 「P2E_10_네_겹_검증은_각각_422_이고_문구가_같다」(확장자 위조 + 다른 매직바이트 갈래 포함)·`AttachmentTypesTest` 「대조표_판별_칸은…」
    - ③ 목록 1쪽 질의 수 상수: `PostsApiTest` 「P2B_1_…」·「P2C_8_…」·「P2D_8_…」·「P2E_6_…」·「P2E_19_…」, 2-F 「게시판_안_q_한_쪽의_질의_수는…」
    - ④ `sitemap.xml`: Phase 4(FR-510·511, 사용자 답 Q2)
    - 각 시험이 Step 7 전체 실행에서 통과했음을 적는다
  - 바뀐 기존 시험: 해석 1 의 표와 `git diff main...HEAD --numstat` 으로 삭제 줄이 있는 시험 파일 전부
  - 변이 결과: Task 별 개수, 처음부터 Green 이던 것과 대신한 변이
  - 수치
    - 시험 숫자
    - 묶음 크기: `index`·`AdminGate`, 2-E2 값과 견준다
    - `grep -l 'api/admin/posts' dist/assets/index-*.js` 가 빈 값인지
  - 대조
    - P2F-1~10 — 아래 대조표의 시험 이름
    - 계획 Review Focus 여덟
    - 원문 86 점검표 가운데 2-F 에 닿는 행
      - 2.1 처리기 권한, 4.1 바인딩(tsquery 는 바인드 + 벗기기)
      - 4.2 검색어(연산자 벗기기·상한), 4.11 XSS(제목·요약 글자로만)
      - 7.3 목록 질의 상수, 7.10 정렬 허용 목록
  - 최종 검토에 넘길 것
    - 해석 12 의 일괄 삭제 교착 창(R2-27)과 게시판 삭제·이동 경쟁(고른 쪽과 시험)
    - 해석 5 의 검색 요청 한도 없음과 R2-20 비용
    - 해석 3 의 분해형 저장 글
    - 320px 는 클래스 단언과 로컬 E2E 뿐(Linux 글꼴은 CI 몫)
  - 2-G 에 넘기는 것: 시험 표 경로 열(2-F 뒤 `PATHS`·`WRITE_PATHS` 수), 기준 숫자, `index` 기준값
  - 사용자 확인 목록: 해석 3·5·7·9·10·12·17·18, 「Phase 2 결정」의 「사용자 확인 전」 항목 그대로
- [ ] **Step 7: 전체 시험·빌드**
  - 명령
    - `nice -n 19 mise run test`
    - `nice -n 19 mise run e2e`(전체 — PR 경계에서 한 번)
    - `cd src/front && nice -n 19 npm run build`
  - 셸·백엔드·프런트·E2E 의 통과·실패 숫자를 적는다. 기준은 셸 322, 백엔드 Task 4 Step 7 숫자, 프런트 812, E2E 82 다.
  - 백엔드는 `git diff --stat <Task 4 커밋> -- src/back` 이 비어 있으면 다시 돌리지 않고 그 사실을 적는다. 못 돌린 것은 「미실행」과 이유를 적는다.
  - 빌드는 「larger than 500 kB」 0줄이어야 한다. `index` 증분이 +15 kB 를 넘으면 sourcemap 으로 몫을 나눠 적는다.
  - 계획에 없던 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.
- [ ] **Step 8: 공개 점검**
  - `bash scripts/check-public.sh $(git diff --name-only main...HEAD)` 가 exit 0 이다.
  - `git config user.email` 이 noreply 다.
  - 스크래치·`dist/`·`test-results/` 를 정리한다.
- [ ] **Step 9: 커밋** `글 관리 6: A-307 화면·메뉴 「글 관리」, 작업 로그 라벨, E2E search.spec·메뉴 배열, 2-F 구현 결과·P2F-9 대조표, 스펙 결과 줄·정정, 부록 A·B` + ledger 줄
- [ ] **Step 10: 완료 기준 대조** — P2F-1~10 이 모두 시험 이름을 가진다. 빈 줄이 있으면 그 시험을 먼저 만든다.
- [ ] **Step 11: advisor** — 커밋한 뒤, 끝났다고 말하기 전에 부른다.
- [ ] **Step 12: PR 본문 초안**(주 세션에 넘긴다 — push·PR 은 사용자 승인 뒤). 반드시 넣는 것:
  - 맨 위: 사용자 확인 전
    - 해석 9·10: 조정 동작이 바꾸는 칸, 이미 그 상태여도 기록, 비밀글은 옮겨도 비밀, `move target_scope` 행 모양
    - 해석 12: 게시판 삭제와 이동이 겹칠 때의 첨부 파일 — 주 세션이 고른 (가)·(나)
    - 해석 5: 통합 검색 쪽 크기 20, 검색 요청 한도 없음(Phase 4)
    - 해석 3: 검색어 NFC 정규화
    - 해석 7: 실행 계획 시험 없음(비용은 Phase 끝 측정)
    - 해석 17·18: 화면 자리와 문구
  - 마이그레이션·새 의존성 없음 한 줄
  - 머지된 동작 변경
    - A-307 「글 관리」: 숨김·보이기·고정(공지)·고정 풀기·삭제(첨부 파일까지)·이동(양쪽 범위)
    - 게시판 안 `q` 와 「전체 10,000건 이상」, 머리글 검색 칸과 `/search`
    - 작업 로그 `post.*` 일곱
  - 메모리 측정은 2-G 뒤에 한다(검색 비용 R2-20 포함).
  - 묶음 크기 한 줄
  - 끝에 `🤖 Generated with [Claude Code](https://claude.com/claude-code)`

---

## 완료 기준 대조표 (스펙 7.5)

| 기준 | 시험 | Task |
|---|---|---|
| P2F-1 시험 표: 통합 검색·게시판 안 `q`·A-307 목록·동작 거절 | `BoardReadMatrixTest` 「게시판_안_q_는…」·「통합_검색은…」·「A307_목록은…」·「A307_동작의_거절_칸은…」·「A307_이동_대상의_거절_칸은…」 | 1·2·3·4 |
| P2F-2 비밀글 본문 낱말 | `SearchApiTest` 「P2F_2_…」 | 2 |
| P2F-3 연산자·「게시판을」·낱말 없는 `q` | `SearchApiTest` 「P2F_3_게시판_안_q_는…」·「P2F_3_연산자…」, `SearchTermsTest` | 1·2 |
| P2F-4 10,001건 | `SearchApiTest` 「P2F_4_…」 | 1·2 |
| P2F-5 A-307 거절·이동 양쪽 범위·옛 슬러그 | `PostsModApiTest` 「P2F_5_…」 다섯, 시험 표 이동 칸 | 3·4 |
| P2F-6 숨김·보이기·고정·삭제 | `PostsModApiTest` 「P2F_6_…」 셋 | 3 |
| P2F-7 작업 로그 | `PostsModApiTest` 「P2F_7_…」·「P2F_5_양쪽_범위가…」 | 3·4 |
| P2F-8 질의 수 | `PostsModApiTest` 「P2F_8_…」, `SearchApiTest` 「P2F_8_…」·「게시판_안_q_한_쪽의…」 | 1·2·3 |
| P2F-9 원문 기준 ①~③ 대조, ④ Phase 4 | `docs/decisions.md` 「Phase 2-F 구현 결과」 대조표 | 6 |
| P2F-10 E2E | `search.spec` 하나(`SiteSearch` 빼는 변이로 Red) | 6 |

## 묶음 경계(구현 에이전트가 한 번에 돌리는 단위)와 PR 경계

| 묶음 | Task | 산출물 | 묶음 끝의 확인 |
|---|---|---|---|
| A 백엔드 | 1·2·3·4 | 검색어 벗기기·게시판 안 `q`, 통합 검색, A-307 다섯 동작·재인증 분류, 이동 | Task 별 클래스 + 전역 집합 시험, 끝에 셸 + 백엔드 전체(Task 4 Step 6·7) |
| B 프런트·마감 | 5·6 | 공개 검색 화면, A-307 화면·메뉴·E2E·문서·PR 메모 | 전체(`mise run test`·`mise run e2e`·빌드) |

- 차례는 바꾸지 않는다.
  - Task 2 는 Task 1 의 `SearchTerms`·`SearchApiTest` 도우미·`P2F_4` 고정 데이터를 쓴다.
  - Task 4 는 Task 3 의 `PostsModController`·`LOCK`·`PostAction` 을 쓴다.
  - Task 5 는 Task 1·2 의 `schema.d.ts` 에, Task 6 은 Task 3·4 의 경로에 기댄다.
  - Task 6 의 jar 는 Task 1~4 를 담아야 한다.
- **PR 경계는 Task 6 Step 9 커밋이다.** PR 하나(2-F)이고 마이그레이션은 없다. push·PR 생성은 주 세션이 사용자 승인 뒤에 한다.

## 자체 검토

1. **스펙 범위** — 7절을 Task 1~6 이 덮는다.
   - 7.1: A-307 여섯 동작은 Task 3·4, 통합 검색과 게시판 안 `q` 는 Task 1·2, W2-26 대조는 Task 6
   - 7.2
     - A-307 목록·동작은 Task 3(이동 Task 4)
     - `/api/search` 는 Task 2, 목록 `capped` 는 Task 1
   - 7.3
     - 동작·거절·전부 아니면 무는 Task 3, `move` 는 Task 4, `delete` 실물은 Task 3
     - 검색어는 Task 1, 검색 질의·상한·요약은 Task 1·2, `ponytail:` 은 해석 5·7
   - 7.4: 공개 검색은 Task 5, A-307 화면은 Task 6
   - 7.5: 위 대조표
   - 그 밖의 절
     - 1.6 네 열과 move 칸은 Task 1~4, 1.8 은 Task 3·4, 1.9 는 Task 3
     - 1.10 예외 ②(봉투)는 Task 3·4
   - 경계: A-307 「수정」·검색 정렬·하이라이트·검색 한도·측정은 어느 Task 에도 없다 — 의도다(「하지 않는 것」).
2. **보안 Red**(변이를 거는 곳)
   - 검색 존재 노출(읽기 술어·비밀 조건·건수 문장): Task 1·2
   - tsquery 구문 주입: Task 1·2
   - GIN 꼴: Task 2(보안이 아니라 비용이지만 사용자 지시로 넣었다)
   - A-307 존재 노출(404·403·`post.denied`·`boards`·커서): Task 3
   - 전부 아니면 무·잠금 순서·고아 파일: Task 3
   - 이동 양쪽 범위·대상 게시판 존재 노출·FK 경쟁: Task 4
   - 화면 전송 id·글자로만 그리기·링크 꼴: Task 5·6
3. **이름 일치** — Task 사이에서 맞춘 이름
   - `SearchTerms.tsquery`·`MATCH`·`CAP`(Task 1 → 2)
   - `PostList.capped`(Task 1 → 5), `SearchController.PER_PAGE`·`COUNT`·`PAGE`·`SearchList`·`SearchItem`(Task 2 → 5)
   - `PostsModController.LOCK`·`PostAction(ids, action, targetBoardId)`·`PostModItem`·`PostModList`(Task 3 → 4·6)
   - `OperationLog.Action.POST_*`(Task 3·4 → 6 라벨)
   - `Expect.moveTarget`(Task 4)
   - 프런트 `useSearch`·`usePosts(…, q)`·`SiteSearch`·`SearchPage`(Task 5), `PostsModPage`(Task 6)
4. **기존 호출처**
   - `BoardAccess.readable` 은 `READABLE`·댓글 `BY_ID`·첨부 `BY_ID` 가 부른다 — 칸 둘을 더해도 바인드가 바뀌지 않는다(Task 2 Step 3 이 세 클래스를 돈다).
   - `PostList` 생성은 `PostsController.list` 하나다.
   - `usePosts` 는 `BoardListPage` 만 부른다.
   - `SiteHeader` 는 `PublicShell` 만 부른다(새 prop 은 선택).
5. **분량** — Task 여섯(요청 4~6 안), 묶음 둘이다. 시그니처·SQL 핵심 조건·시험 이름·단언·명령·변이만 적었다. 코드 덩어리는 옮기지 않았다.
