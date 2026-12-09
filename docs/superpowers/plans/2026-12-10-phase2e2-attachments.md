# Phase 2-E2 첨부·A-309(V18) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 회원이 자기 글에 파일을 한 개씩 첨부하고(글마다 10개, 한 파일 20 MiB), 그 글을 읽을 수 있는 사람만 내려받는다(P-211). 첨부는 확장자·선언 MIME·내용 판별(Apache Tika core)이 모두 맞아야 저장된다. 글 삭제·게시판 삭제·A-309·자기 첨부 지우기는 파일 실물까지 지운다. 조정자는 A-309 에서 조정할 수 있는 게시판의 첨부만 보고 지운다.

**Architecture:**
- **첫 Task 는 BQ23 관문이다**(스펙 6.4). `tika-core` 3.3.1 을 `pom.xml` 에 정확한 판으로 넣고, 확장자 9개 대조표를 실제 Tika 판별 시험으로 고정한다. 조건(해석 6)에 걸리면 이 PR 을 멈추고 주 세션에 올린다.
- 마이그레이션은 `V18__attachments.sql` 하나다(스펙 6.2 그대로).
- 새 백엔드 파일 넷(모두 `board` 패키지)
  - `AttachmentTypes` — 대조표와 판별. 순수 함수라 Spring 없이 시험한다.
  - `AttachmentFiles` — 빈. 월 폴더·디스크 여유·임시 파일·경로 겹·실물 삭제.
  - `AttachmentsController` — 올리기·내려받기·자기 첨부 지우기.
  - `AttachmentsModController` — A-309(A-308 꼴).
- **첨부 올리기는 사진 처리 자리(`PhotoStore`)를 쓰지 않는다.** 본문을 힙에 싣지 않고 임시 파일로 흘려 쓴다(스펙 6.5 ⑧). 시간당 한도는 사진과 같은 `uploadLimiter`·키 `upload:<userId>` 다(합산, P2E-16).
- 읽기 술어
  - 글 경로(올리기)는 `READABLE`(슬러그의 `bd`)을 쓴다. `bd` 에 `allow_attachments` 칸을 더한다.
  - 첨부 id 경로(내려받기·자기 지우기)는 `readable(첨부 → 글 → 게시판)` 을 쓴다. 댓글 id 경로와 같은 꼴이다.
- 파일 실물 삭제: 같은 트랜잭션에서 `stored_path` 를 모으고, 커밋 뒤 `AttachmentFiles.remove` 가 지운다. 실패해도 DB 를 되돌리지 않고 WARN 한 줄이다(S-18).
- 프런트
  - 공개: `PostEditPage`(파일 고르기·저장 뒤 하나씩 올리기·실패 알림·기존 첨부 지우기), `PostView`(첨부 목록), `BoardListPage`(「첨부」 글자)
  - 관리: A-305 「파일 첨부 허용」, A-309 `AttachmentsModPage`, 메뉴 「첨부 관리」
- **새 의존성**: 서버 `org.apache.tika:tika-core:3.3.1`(런타임 간접 `commons-io`·`slf4j-api`). 프런트는 없다.

**Tech Stack:** Spring Boot 4.1.2, Java 25, Spring Security 7.1.2, PostgreSQL 18, Jackson 3(`tools.jackson`), jsoup 1.24.1, TwelveMonkeys imageio-jpeg 3.15.3, **Apache Tika core 3.3.1(새)**, React 19.3.1, React Router 8.5.1, TanStack Query 5.107.1, Tiptap 3.35.0, Vitest 5.1.0, Playwright 1.65.0. Tika 밖의 판은 2-E1 과 같다.

**Spec:** `docs/superpowers/specs/2026-12-07-phase2-boards-design.md`
- 범위: **6절 가운데 2-E2**
  - 6.1 둘째 항목, 6.2 V18, 6.3 2-E2 행, 6.4 첫 Task
  - 6.5: 요청 크기, 첨부 올리기 순서 ①~⑪, 내려받기, 자기 첨부 지우기, 파일 실물 삭제, A-309
  - 6.6: 쓰기·수정·보기·A-305·A-309, 6.7: P2E-8~20
- 함께 보는 절
  - 0.2 「요청 크기 예외」 행, 1.2 읽기 술어·주소 묶음·질의 수
  - 1.5 `@BoardScope` 값과 WARN 집합(2-E2 뒤 {}), 1.6 「첨부 다운로드」·「A-309」 열과 대조 시험
  - 1.7 관리 경로의 거절 셋(ⓐ·ⓑ·ⓒ), 1.8 `attachment.*`, 1.9 NOT_TARGETS, 1.10 판정 순서·관문·올리기 한도
  - 9절 S-16·S-17·S-18·S-29·S-30·S-35, 10절 R2-8·R2-9·R2-14·R2-15·R2-16·R2-25·R2-26, 11절, 12절 5·6·7·8, 13절(ContentDisposition·선언 MIME), 15절 5
- 결정 문서 `docs/decisions.md`(정본)
  - 「Phase 2 결정」 BQ22 (나)·BQ23 (가)·BQ24 (나)·BQ8 (가)+·BQ26
  - 「Phase 2 스펙 해석…과 검토 반영」 10(대조표)
  - 「Phase 2-E1 구현 결과」의 「2-E2 에 넘기는 것」과 「2-E1 독립 최종 검토」 I-1(느린 본문 점유)
- 원문(읽기만)
  - `ondolith/docs/12-screens-public.md` P-205·P-206·P-211
  - `19-screen-io.md` P-205·P-207·P-211·A-305·A-309, `30-data-model.md` 「attachments」
  - `60-security.md` 「파일 업로드」(허용 목록·4중 검증), `15-access-control.md` 8절(1순위 — 다운로드가 부모 글을 다시 본다)
  - `81-work-breakdown.md` 「지우면 게이트가 통과하지 않게」
- Task 에이전트는 ledger 에 dev-rules.md 가 있으면 먼저 읽는다.

**메모리 측정은 2-G 뒤 Phase 2 끝에 한 번 한다**(BQ10). 이 계획에 측정 Task 는 없다.

## Global Constraints

이어받는 것(2-E1 계획 Global Constraints 를 줄였다)
- 저장소는 PUBLIC 이다. 시험 주소는 소문자 `*@ondolith.test`, 비밀번호는 `AuthFixture.PASSWORD` 다. 슬러그·제목·파일 이름은 누가 봐도 시험 값이다(`at-pub`·「첨부 글」·`메모 1.txt`).
- **시험 파일은 코드로 만든 작은 바이트다.**
  - JPEG·PNG·GIF 는 ImageIO, ZIP 은 `ZipOutputStream`, PDF 는 최소 `%PDF-1.4 … %%EOF` 글자, TXT·CSV 는 문자열 인코딩이다.
  - WEBP 만 1×1 무손실 바이트를 16진 상수 하나로 둔다(출처를 주석에 적는다).
  - 저장소에 바이너리 파일을 넣지 않는다.
- TDD 로 한다. Red 를 눈으로 본 뒤 구현한다. 단언 완화·skip 은 금지다. 바뀌는 기존 시험은 해석 1 의 표에 있는 것뿐이고, 새 정확한 값으로 고친다.
- **시험 범위(사용자 지시 — 속도·토큰 규칙)**
  - Task 는 자기 Step 이 적은 클래스·파일만 돌린다. 처리기를 더하거나 바꾸는 Task 는 **전역 집합 시험**도 함께 돈다: `BoardReadMatrixTest`(대조), `OpenApiFileTest`, WARN 이 바뀌면 `LauncherTest`.
  - 백엔드 전체는 묶음 A 끝(Task 4 Step 7)에서 한 번 돈다. 프런트 전체·E2E 전체는 Task 6 에서 한 번 돈다.
  - **변이는 보안 논리에만 건다** — 각 Task 의 「변이」 줄이 전부다. 대상:
    - 판정 순서와 본문 전 판정, 권한·주소 묶음·소유
    - 4중 검증과 판별(이름 힌트 없음), 저장 경로는 서버가 만든 UUID 뿐
    - 다운로드 헤더, 파일 이름의 헤더·HTML 주입 방어
    - A-309 존재 노출(404·403·`attachment.denied`)
    - 고아 파일·교착·`FOR UPDATE` 순서, 한도·읽기 시한
  - 문구·배치에는 걸지 않는다. 처음부터 Green 인 보안 시험은 그 변이로 Red 를 한 번 본다.
- 무거운 작업(빌드·Testcontainers·브라우저)은 한 번에 하나만, `nice -n 19` 로 돌린다.
- 시험 명령
  - 백엔드: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test -Dtest='<클래스,…>'`
  - 프런트: `cd src/front && nice -n 19 npx vitest run <경로…>`, 그다음 `npm run typecheck`
  - 셸: `bash tests/html-sinks.test.sh`
  - E2E: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B -DskipTests package` 뒤 `cd src/front && nice -n 19 npx playwright test <spec>`
- 시험 postgres 는 `TestPostgres`(127.0.0.1)다. 새 시험도 `AuthFixture` 를 쓰고 컨테이너를 직접 만들지 않는다. 시험 HTTP 는 `127.0.0.1` 로 보낸다.
- 불안정 시험(`MediaApiTest`·`InstallApiTest`·`SignupLimitTest`·`CommentLockTest` 시험 4·프런트 `MePage.test`·`useSave.test` 초점 시험)은 고치지 않는다. 실패하면 그 클래스만 한 번 다시 돌리고 결과를 적는다.
- 오류는 Problem Details 다. 422 는 `errors{칸: 문구}`(평평한 맵), `detail` 은 코드 상수다. JSON 은 snake_case 다.
- 회원 자기 쓰기(첨부 올리기·자기 첨부 지우기·글 삭제)는 작업 로그를 남기지 않는다(스펙 1.8). **본문·파일 이름은 어떤 로그에도 남기지 않는다.**
- **시험이 만든 게시판·글·첨부 행·설정 행은 그 시험의 `finally` 에서 되돌린다.** 업로드 파일은 픽스처의 임시 업로드 폴더에 남는다(픽스처가 지운다). 예외는 `BoardReadMatrixTest` 의 `@BeforeAll` 고정 데이터다. 폴더 권한을 바꾼 시험은 `finally` 에서 `rwx------` 로 되돌린다.
- **API 모양을 바꾸는 커밋은 그 커밋 안에서 맞춘다.** `OpenApiFileTest` 를 고쳐 돌린 뒤 `cd src/front && npm run gen:api` 로 `openapi.json`·`schema.d.ts` 를 다시 만든다.
- **질의 수 시험은 `like` 로 고른 문장만 센다**(조회수 모아 쓰기·세션 정리 문장이 섞인다).
- 작업 파일(빌드 출력·grep 결과)은 저장소 밖 스크래치에 두고, 끝나면 지운다.
- 커밋
  - 메시지는 `첨부 N: …`(한국어)다. 커밋 전에 `bash scripts/check-public.sh <바뀐 파일>` 이 exit 0 이어야 한다. push 하지 않는다.
  - 트레일러는 실행 세션 지시가 우선한다. 지시가 없으면 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>` 를 단다.
  - Task 마다 커밋하고, 실행 세션의 ledger 에 한 줄을 쓴다: `Task N: complete (commit <hash>) — <돌린 클래스·통과 수>, 변이 <Red 수>/<건 수>, Ruling <있으면 한 줄>`.

2-E2 에서 정한 것
- 경로

  | 메서드·경로 | 표시 | 성공 | 오류 |
  |---|---|---|---|
  | `POST /api/boards/{slug}/posts/{id}/attachments` | `@SignedIn @BoardScope({POST_READ, POST_READ_SECRET, POST_WRITE})` | 201 `{id, name, size}` | 401·403·404·408·409·413·422·429·503 |
  | `GET /api/attachments/{id}` | `@PublicApi @BoardScope({POST_READ, POST_READ_SECRET})` | 200 파일 | 404 |
  | `POST /api/attachments/{id}/delete` | `@SignedIn @BoardScope({POST_READ, POST_READ_SECRET})` | 204 | 401·403(CSRF)·404 |
  | `GET /api/admin/attachments?board=&before=` | `@RequiresPermission(ADMIN_ACCESS) @BoardScope({POST_MODERATE, POST_READ_SECRET})` | 200 | 400·401·403·429 |
  | `POST /api/admin/attachments/{id}/delete` | `@RequiresPermission(ADMIN_ACCESS) @BoardScope({POST_MODERATE, POST_READ_SECRET, POST_READ})` | 204 | 401·403·404·429 |

- 응답·요청 칸(snake_case, 정확히 이것만)
  - 정의 API: `slug, name, skin, per_page, allow_secret, allow_comments, list_style, allow_attachments, fields, can`
  - 글 목록 항목: 2-E1 열(…`comment_count`, `cover`) + `has_attachments`(끝)
  - 글 보기: `id, title, body_html, author_name, created_at, updated_at, view_count, pinned, secret, custom_fields, attachments, can`
  - 첨부 항목(올리기 201 몸·보기 `attachments`): `id, name, size`
  - A-305 상세: `…, list_style, allow_attachments, post_count`. 만들기·수정 요청: + `allow_attachments`(끝)
  - A-309: `{boards:[{id, name}], items:[{id, post_id, post_title, name, size, created_at}], next}`
- 고정 문구(서버)
  - 올리기 404: `PostsController.NOT_FOUND` 「글을 찾을 수 없습니다」(댓글 작성과 같은 몸)
  - 403 관문: `Unverified.MESSAGE`. A-309 403: 「권한이 없습니다」
  - 409: 「이 게시판에는 파일을 첨부할 수 없습니다」, 「첨부는 글마다 10개까지입니다」
  - 429: `ApiErrors.tooMany` 「잠시 뒤 다시 시도하세요」 + `Retry-After`
  - 503: 「서버 저장 공간이 모자랍니다. 관리자에게 알리세요」(사진과 같다)
  - 422 `errors.name`: SiteName 문구(「필수입니다」·「쓸 수 없는 문자가 있습니다」·「255자 이하」), 「파일 이름을 읽을 수 없습니다」, 「파일 이름에 / 와 \ 를 쓸 수 없습니다」
  - 422 `detail`: 「허용되지 않는 파일 형식입니다」(어느 검사인지 말하지 않는다)
  - 413(처리기): 「파일이 너무 큽니다 (한 파일에 20MB 까지)」. 필터의 413 몸(「요청 본문이 너무 큽니다」)은 그대로다
  - 408: 「파일을 받는 데 시간이 너무 걸립니다. 다시 시도하세요」(해석 4)
  - 첨부 404(내려받기·자기 지우기·A-309): 「첨부를 찾을 수 없습니다」
  - WARN(이름·본문 없음): `첨부 거부(형식): ext={} detected={}`, `첨부 파일 없음: id={}`, `첨부 파일을 지우지 못했습니다: {stored_path}`
- 설정 키(기본값)
  - 새 키 `ondolithj.attachments.read-limit` 300s(해석 4)
  - 다시 쓰는 키: `ondolithj.upload-dir`, `ondolithj.media.min-free`(같은 디스크), `ondolithj.rate-limit.upload-per-hour`(합산)
- WARN 집합: 2-E2 뒤 {}(P2E-18 — A-309 가 `post.moderate` 를 쓴다).
- 2-E2 가 **하지 않는 것**
  - A-307 글 삭제의 파일 실물 삭제(2-F — `AttachmentFiles.remove` 를 같이 부른다)
  - 고아 파일 정리, 계정별 총량, 바이러스 검사, 압축 안 내용 검사
  - 첨부 사진 다시 인코딩(해석 24), 첨부 썸네일, 내려받기 횟수
  - 측정

## 스펙 해석(스펙이 침묵하거나 코드와 갈리는 곳 — 「Ruling 후보」는 사용자 확인 전)

1. **바뀌는 기존 시험**(스펙 변경이며 단언 완화가 아니다). 결정 문서 「바뀐 기존 시험」에 옮긴다.

   | 시험 | 자리 | 바꿈 | Task |
   |---|---|---|---|
   | `MigrationTest` | :77·:274 | 판 목록·마지막 판에 `"18"` | 2 |
   | `admin/SystemApiTest` | :61 | 판 목록에 `"18"` | 2 |
   | `board/BoardsApiTest` | :379 상세 칸 | `allow_attachments`(`list_style` 뒤) | 2 |
   | `board/PostsApiTest` | :602 정의 칸, :219 목록 항목 칸, :466 보기 칸 | 정의에 `allow_attachments`(`list_style` 뒤), 목록 끝에 `has_attachments`, 보기에 `attachments`(`custom_fields` 뒤) | 2·3 |
   | `OpenApiFileTest` | :69 경로 목록, 스키마 단언 | 경로 다섯(정렬 자리), `PublicBoard`·`BoardDetail`·`CreateBoard`·`BoardInput`·`PostItem`·`PostDetail` 칸, 새 스키마 셋 | 2·3·4 |
   | `TestHttp` | `send`·`sendStream` | 끝에 `String... headers`(「이름: 값」 꼴 — `headersOnly` 와 같다). 기존 호출은 그대로 컴파일된다 | 2 |
   | `board/BoardReadMatrixTest` | `PATHS`·`WRITE_PATHS`·`OTHER_SLUG`·클래스 목록 :1140, 고정 데이터 | 첨부 경로 다섯, `ATTACHMENTS` 고정(해석 14) | 2·3·4 |
   | `auth/ReauthTargetsTest` | `NOT_TARGETS`, 요청 표, 고정 id | A-309 삭제 | 4 |
   | `LauncherTest` | :69 | `containsExactly("post.moderate")` → `isEmpty()`(P2E-18) | 4 |
   | `BoardEditPage.test` | 보낸 본문 단언 전부(2-E1 이 `list_style` 을 더한 곳) | `allow_attachments` | 5 |

   - 이 표에 없는 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.
   - 확인한 것
     - `WRITE_PATHS` 는 지금 7쌍이고 2-E2 가 2쌍을 더해 9쌍이다 — `Map.of` 한도(10) 안이라 `Map.ofEntries` 로 바꾸지 않는다.
     - `RateLimitProperties` 는 바뀌지 않는다(사진과 같은 `uploadPerHour`).
     - 공개 화면 모의(`PostView.test`·`BoardListPage.test`·E2E 모의)에는 `attachments`·`has_attachments`·`allow_attachments` 가 없다. 없으면 빈 목록·거짓으로 읽게 짠다.
2. **`@BoardScope` 값 정정**(1.5 규칙 「처리기 질의가 `canOn` 으로 보는 키 전부」 — 2-D·2-E1 과 같은 정정)
   - 올리기는 `{POST_READ, POST_READ_SECRET, POST_WRITE}` 다(스펙 6.3 은 `POST_WRITE` 만). ② 질의가 `bd`(`post.read`·`post.read_secret`)와 `canOn(POST_WRITE)` 를 본다.
   - A-309 삭제는 `{POST_MODERATE, POST_READ_SECRET, POST_READ}` 다(스펙 「같음」). ⓑ·ⓒ 를 가르려고 공개 모드 술어를 본다 — A-308 동작과 같다.
   - Task 6 에서 6.3 표 아래 「결과(2-E2)」 줄을 단다.
3. **올리기 판정 순서**(스펙 1.10·6.5 ①~⑪, 해석 5)
   1. `@SignedIn` 401, CSRF 403 — 보안 체인이 본다. 본문이 20 MiB 를 넘는다고 `Content-Length` 가 말하면 필터 413 이 이보다 앞이다(대상에 대해 아무것도 알리지 않는다).
   2. 슬러그 꼴(`BoardController.badSlug`)·UUID 아님 → 404. `WRITABLE` 0행 → 404 「글을 찾을 수 없습니다」. 질의 하나가 주소 묶음 ∧ 공개 모드 ∧ `p.author_id = a.uid` ∧ `canOn(POST_WRITE, bd.id)` 를 보고 `bd.allow_attachments` 를 돌려준다.
   3. 관문 403(`Unverified.blocks`).
   4. `allow_attachments` 거짓 → 409.
   5. 한도 429(`uploadLimiter`, 키 `upload:<userId>`).
   6. 월 폴더를 만든 뒤 그 FileStore 의 여유 < `min-free` → 503.
   7. 이름 → 422 `errors.name`(해석 25).
   8. **확장자·선언 MIME** → 422 `detail`(해석 5 — 본문 앞).
   9. 본문을 임시 파일로 흘려 쓴다 → 413·408(해석 4). 0바이트면 422 `detail`(해석 23).
   10. 임시 파일 앞 `PREFIX` 바이트로 내용 판별 → 422 `detail` + WARN.
   11. `attachments/YYYY/MM/<uuid>` 로 원자 이동.
   12. 트랜잭션: `LOCK`(②를 `FOR UPDATE OF p` 로 다시) 0행 → 404, 첨부 수 ≥ 10 → 409, 아니면 INSERT.
   - 11 뒤에 실패하면 옮긴 파일을 지운다. `finally` 가 임시 파일을 지운다.
   - 12 는 `allow_attachments` 를 다시 보지 않는다(스펙 「②를 다시 본 뒤」 그대로 — 사실로 적는다).
   - 1~8 은 본문을 읽기 전이다.
4. **Ruling 후보 — 첨부 본문 읽기 시한**(2-E1 I-1 교훈, 스펙에 없다)
   - 스펙을 읽은 결론: 6.5 ⑧ 이 「본문을 임시 파일로 스트리밍 — 힙에 싣지 않는다」이므로 첨부는 사진 처리 자리(`PhotoStore.slot`)를 쓸 까닭이 없다. 그 자리는 사진 한 장을 힙에서 펼치는 512MB 전제 때문에 있다. 그래서 느린 첨부는 다른 올리기를 막지 않는다 — 2-E1 I-1 의 피해(공용 자리 점유)가 없다.
   - 남는 것: 요청 하나가 Tomcat 작업 스레드 하나와 임시 파일(디스크 ≤ 20 MiB)을 쥔다. 바이트를 조금씩 보내면 커넥터 시한(바이트 사이 60초)에 걸리지 않아 끝이 없다.
   - 그래서 본문 읽기에 전체 시한 `ondolithj.attachments.read-limit`(기본 300s)을 둔다. 넘으면 408 이다. 시간당 한도에서 열 번으로 센다(`PostsController.SLOW_WEIGHT` 를 함께 쓴다 — package-private 으로 연다).
   - 판정은 읽기가 돌아온 뒤다(사진과 같다). 상한은 「시한 + 소켓 읽기 대기 한 번」이다.
   - 대가: 5분 안에 20 MiB 를 못 보내는(약 0.56 Mbps 미만) 망은 408 이다.
   - 남는 위험: 한도가 본문 앞이라 한 계정이 동시에 60개까지 스레드를 쥘 수 있다. 사진 I-1 과 같이 Phase 4 IP 단위 한도가 잇는다(`ponytail:` 한 줄).
   - 대안(택하지 않음): 사진의 60초 키를 같이 쓰기 — 20 MiB 에 약 2.8 Mbps 가 필요하다.
   - 되돌리는 비용: 고리 안의 시한 검사 한 줄과 설정 키 하나.
5. **Ruling 후보 — 확장자·선언 MIME 검사를 본문 앞으로**(스펙 6.5 ⑨ 는 본문 뒤에 셋을 함께 적었다)
   - 둘 다 머리만 보면 된다. `.exe` 나 틀린 선언으로 20 MiB 를 받은 뒤에 거절할 까닭이 없다.
   - 응답은 같다(같은 422 `detail`). 내용 판별만 본문 뒤다.
   - 그래서 머리만 보낸 `.exe` 도 5초 안에 422 다(시험이 고정한다).
   - 스펙 6.5 ⑨ 의 WARN(「확장자와 판별 결과」)은 내용 판별 거절에만 남는다. 본문 전 거절(확장자·선언)은 판별 결과가 없어 WARN 이 없다 — 이 Ruling 의 일부다.
   - 대가: 본문 전 거절은 큰 파일에서 브라우저에 네트워크 실패로 보일 수 있다(해석 18 의 사실 줄). 거절이 본문 뒤라도 같은 일은 413 에서 난다.
   - 되돌리는 비용: 검사 줄 하나를 옮긴다.
6. **대조표와 판별**(스펙 6.4, Task 1)
   - 판별은 `Tika.detect(byte[] prefix)` 하나다. 이름 힌트가 들어가는 꼴(`detect(Path)`·`detect(File)`·`detect(byte[], String)`·`TikaInputStream.get(Path)`)은 쓰지 않는다. Tika 는 내용이 모르는 바이너리일 때 이름의 형식을 돌려주기 때문이다(시험이 그 차이를 보인다).
   - `PREFIX` = 65,536 바이트(파일이 작으면 전부). 임시 파일에서 읽는다.
   - 확장자는 마지막 `.` 뒤를 `toLowerCase(Locale.ROOT)` 한 값이다. 점이 없거나 끝이 점이면 허용 목록 밖이다.
   - 선언은 소문자로 바꿔 정확히 비교한다. 매개변수가 붙은 값(`; charset=…`)·빈 값·없음은 집합 밖이다.
   - 표 가정(Task 1 이 실측·출처로 확정한다)

     | 확장자 | 판별(내용만) | 선언 집합 | 저장 MIME |
     |---|---|---|---|
     | jpg·jpeg | `image/jpeg` | `image/jpeg` | `image/jpeg` |
     | png | `image/png` | `image/png` | `image/png` |
     | gif | `image/gif` | `image/gif` | `image/gif` |
     | webp | `image/webp` | `image/webp` | `image/webp` |
     | pdf | `application/pdf` | `application/pdf` | `application/pdf` |
     | zip | `application/zip` | `application/zip`, `application/x-zip-compressed` | `application/zip` |
     | txt | `text/plain` | `text/plain` | `text/plain` |
     | csv | `text/plain` | `text/csv`, `application/vnd.ms-excel` | `text/csv` |

   - **Ruling 후보 — 빈 `File.type`**: 확장자를 모르는 OS 에서 `File.type` 이 빈 값이면 프런트는 `application/octet-stream` 을 보낸다. 표는 그 값을 어느 확장자에도 받지 않는다(422). 범용 값을 받으면 그 확장자의 선언 검사가 뜻을 잃는다.
   - **주 세션에 올리는 조건**(Task 1 이 멈춘다 — 사실을 결정 문서에 적어 커밋하고 Task 2 로 가지 않는다)
     - (가) `dependency:tree` 에 `slf4j-api`·`commons-io` 밖의 런타임 의존성이 있거나, 해석된 판이 확인한 판(tika-core 3.3.1·commons-io 2.22.0)과 다르고 그 판의 OSV 가 0건이 아니다.
     - (나) 같은 확장자의 정상 표본이 Tika 에서 서로 다른 값을 낸다(예: CP949·UTF-16LE BOM CSV 가 `text/plain` 이 아니다). 판별 칸 하나로 정할 수 없다.
     - (다) 주류 브라우저(Chromium·Firefox·Safari 현재 판)가 아홉 가운데 하나의 정상 파일에 빈 값이나 `application/octet-stream` 을 낸다는 출처가 있다. 받지 않으면 정상 파일이 막히고, 받으면 선언 검사가 뜻을 잃는다.
     - (라) 출처끼리 충돌해 한 확장자의 선언 집합을 고를 수 없다(스펙 6.4 「흩어지면」).
7. **저장과 파일**(스펙 6.2·6.5, S-17)
   - 경로는 `attachments/YYYY/MM/<uuid>`(UTC 달, 사진과 같다)다. `<uuid>` 는 서버가 만든 `UUID.randomUUID()` 다. 원본 이름은 경로에 닿지 않는다.
   - 폴더는 새로 만드는 단계만 0700 이다(이미 있는 폴더의 권한은 바꾸지 않는다 — 1-C3 과 같다). 임시 파일 `.up-*.tmp` 는 같은 폴더에 0600 이고, `ATOMIC_MOVE` 로 옮긴다.
   - 행: `mime_type` = 표의 저장 MIME(선언 값이 아니다, S-35), `original_name` = `SiteName.strip`(풀린 이름), `byte_size` = 쓴 바이트 수.
   - 경로 겹: V18 CHECK 와 `AttachmentFiles.resolve`(`normalize` 뒤 `startsWith(uploadDir)`)가 겹친다.
   - `ponytail:` POSIX 가 아닌 파일시스템은 500 이다(사진과 같다).
8. **내려받기**(스펙 6.5 P-211, R2-14·R2-15)
   - 질의 하나: `readable(첨부의 글의 게시판)` ∧ 글 `postVisible` ∧ `t.id = ?`. 없음·못 읽음은 같은 404 「첨부를 찾을 수 없습니다」다. UUID 아님은 기존 `ApiErrors` 404 다.
   - 헤더
     - `Content-Type` = 저장 MIME
     - `Content-Disposition` = `ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build().toString()`. Spring 이 내는 ASCII 대체 꼴은 구현 때 그대로 결과 절에 적는다(스펙 13절 미결)
     - `X-Content-Type-Options: nosniff`·`Cache-Control: no-store` 는 체인 기본이다. 시험이 값을 고정한다.
     - **Ruling 후보** `Cross-Origin-Resource-Policy: same-origin` — 사진 서빙과 같다. 다른 사이트가 첨부를 하위 자원으로 끼워 쓰지 못하게 한다.
   - `FileSystemResource` 로 흘려 보낸다. 디스크에 파일이 없으면 404(같은 몸) + WARN(id 만).
9. **자기 첨부 지우기**: 문장 하나 `DELETE … RETURNING t.stored_path`(자동 커밋)다. 조건은 주소 묶음 없는 id 경로의 `bd` ∧ 글 `postVisible` ∧ `p.author_id = a.uid` 다. 0행이면 404 다. 커밋 뒤 `remove`, 작업 로그 없음.
10. **파일 실물 삭제**(스펙 6.5, BQ24, S-18)
    - P-207 글 삭제는 TransactionTemplate 하나다.
      1. `LOCK_MINE`(지금의 `MINE` + `FOR UPDATE OF p`) 0행 → 404
      2. `SELECT stored_path FROM attachments WHERE post_id = ?`
      3. `DELETE FROM posts WHERE id = ?`
      4. 커밋 뒤 `remove`
      - 잠금이 먼저라 그 글에 올리는 중인 첨부(⑪ 이 글 행을 기다림·쥠)도 2 가 본다(Review Focus 4).
    - A-305 게시판 삭제: 같은 트랜잭션에서 `SELECT t.stored_path FROM attachments t JOIN posts p ON p.id = t.post_id WHERE p.board_id = ?` → `DELETE FROM boards … RETURNING slug` → 커밋 뒤 `remove`. `ponytail:` 경로를 모은 뒤 커밋된 동시 올리기의 파일은 남는다(R2-16 받아들임). 잦으면 그 게시판 글을 id 순으로 먼저 잠근다.
    - A-309·자기 지우기: `DELETE … RETURNING stored_path`.
    - `AttachmentFiles.remove` 는 파일마다 `deleteIfExists` 를 한다. `IOException` 이면 WARN 한 줄(`stored_path` 만)을 남기고 던지지 않는다. DB 는 이미 커밋됐다.
    - 댓글은 첨부가 없다. 회원 삭제는 글을 남긴다(`author_id` SET NULL). 그래서 이 넷 밖의 삭제 경로는 2-F A-307 하나다(「2-F 에 넘기는 것」).
11. **잠금 순서와 교착**(스펙 5.4·6.5 ⑪)
    - 잡는 것
      - 올리기 ⑪: 글 행 `FOR UPDATE OF p` → 첨부 INSERT(FK 검사는 자기가 쥔 글 행)
      - P-207: 글 행 `FOR UPDATE` → 첨부·댓글 CASCADE
      - A-309·자기 지우기: 첨부 행 하나. 자식 DELETE 는 부모를 잠그지 않는다
      - 게시판 삭제: boards → posts CASCADE(순서 임의) → 자식
    - 고리 검토
      - 올리기와 글 삭제는 같은 글 행 하나를 먼저 잡는 쪽이 이긴다(기다림).
      - 올리기는 댓글·다른 글을 기다리지 않는다. A-308(`FOR UPDATE OF c`)·조회수 모아 쓰기(여러 글 `UPDATE`)와 고리가 없다 — 그쪽이 잠깐 기다릴 뿐이다.
      - 새 교착 경로는 없다(**추정**). Review Focus 4 시험이 「올리기가 쥔 동안 글 삭제가 기다리고, 끝나면 둘 다 지운다」를 실제로 본다.
    - 10개 409 는 잠금 뒤 같은 트랜잭션의 `count(*)` 다(P2E-11).
12. **A-309**(스펙 6.5, 1.7, A-308 꼴)
    - 처리기 첫 줄: `actor.anyBoard()` 에 `POST_MODERATE` 가 없으면 403 「권한이 없습니다」(기록 없음).
    - 목록: `ACTOR + moderatable(POST_MODERATE)` 의 `mb`.
      - `boards` 는 `mb` 이름 순이다.
      - `ITEMS` 는 A-308 `ITEMS` 꼴이다(`secretOk(p, mb.read_secret)`, `?board=`, 커서 행도 같은 `mb`·비밀 조건). `ORDER BY t.created_at DESC, t.id DESC LIMIT 201` 로 200행과 `next` 를 낸다.
    - 삭제(한 id)
      - `CLASSIFY` 로 판정한다: 없음 404(기록 없음), ⓒ 404 + `attachment.denied`, ⓑ 403 + `attachment.denied`.
      - ⓐ 면 `DELETE … USING posts p, actor a WHERE t.id = ? AND p.id = t.post_id AND <postModeratable(POST_MODERATE)> RETURNING t.stored_path, t.post_id` 다. 0행(그사이 지워짐·범위 밖)은 404 다.
      - 커밋 뒤 `attachment.delete`(대상 첨부 id, 요약 글 id), 그 뒤 `remove`.
    - `attachment.denied` 요약은 `scope`(스펙 1.8 글자 그대로 — 동작이 삭제 하나다).
    - 마이그레이션이 더 필요 없다(확인): V3 `operation_logs` 의 `action`·`target_type` CHECK 는 열거가 아니라 형식(`^[a-z][a-z0-9]*\.[a-z][a-z0-9_]*$`·`^[a-z][a-z0-9_]*$`)만 본다. `attachment.delete`·`attachment.denied`·`attachment` 가 맞는다.
    - 응답 레코드: `ModBoard` 는 `CommentsModController.ModBoard` 를 다시 쓴다. 새 이름 `AttachmentModItem`·`AttachmentModList` — springdoc 스키마 이름이 A-308 의 `ModItem`·`ModList` 와 겹치지 않게.
    - NOT_TARGETS(스펙 1.9).
13. **정의·A-305·목록·보기 칸**
    - `BoardAccess.readable` 의 `bd` 에 `b.allow_attachments` 를 더한다.
    - `PublicBoard` 에 `listStyle` 뒤 `boolean allowAttachments` 를 더한다. `can` 키는 더하지 않는다 — 화면은 `allow_attachments ∧ can.write` 로 파일 칸을 보인다(서버 판정은 ②).
    - A-305(2-E1 해석 14 와 같은 규칙)
      - `BoardDetail` 에 `listStyle` 뒤 `boolean allowAttachments` 를 더한다. `CreateBoard`·`BoardInput` 끝에 `Boolean allowAttachments` 를 더한다.
      - 만들기의 null 은 거짓, 수정의 null 은 그대로(`COALESCE`)다.
      - 바뀌면 summary 칸 이름 끝에 `allow_attachments` 를 더한다.
    - 목록: `Sort.sql` 바깥 SELECT 에 `EXISTS (SELECT 1 FROM attachments t WHERE t.post_id = p.id) AS has_attachments` 를 더한다. `PostItem` 끝에 `boolean hasAttachments` 다. 늘 있다.
    - 보기: `VIEW` 에 `COALESCE((SELECT jsonb_agg(jsonb_build_object('id', t.id, 'name', t.original_name, 'size', t.byte_size) ORDER BY t.created_at, t.id) FROM attachments t WHERE t.post_id = p.id), '[]') AS attachments` 를 더한다. 같은 문장이라 글의 술어를 따른다. `PostDetail` 의 `customFields` 뒤 `List<AttachmentsController.AttachmentItem> attachments` 다.
14. **시험 표(1.6) 첨부 열**
    - 고정 데이터 `ATTACHMENTS: Map<Board, Map<Post, UUID>>` — 고정 글마다 SQL 행 하나와 파일 하나를 둔다.
      - 파일: `f.uploads/attachments/2026/12/<uuid>`, 내용 「첨부 <게시판> <글 상태>」 UTF-8
      - 행: `mime_type 'text/plain'`, `original_name 'mx.txt'`
      - DELETED 글의 첨부는 CASCADE 로 사라진다 — 그 id 가 「없는 첨부」다.
    - 기대값은 `Expect.publicPost`·`moderateList`·`moderate`·`canOn` 과 고정 id 글자로 만든다.
    - 대조 시험(BQ12, P2E-9)
      - `PATHS` + `GET /api/attachments/{id}`·`GET /api/admin/attachments`·`POST /api/admin/attachments/{id}/delete`
      - `WRITE_PATHS` + 올리기·자기 지우기 → `AttachmentsApiTest`
      - `OTHER_SLUG` + 올리기
      - 클래스 목록 + `AttachmentsController`·`AttachmentsModController`
      - `static final String DOWNLOAD_TEST = "첨부_다운로드는_요청자_열_모두에서_판정_함수와_같고_404_몸은_하나다"` — 그 이름의 `@Test` 메서드가 이 클래스에 있어야 한다(원문 81 「지우면 게이트가 통과하지 않게」)
15. **질의 수**(P2E-19): 목록 한 쪽의 증분은 2-E1 의 넷 그대로이고, `%bd AS MATERIALIZED%FROM attachments%` 1 이 더해진다. 글 1개·30개(모두 첨부 있음), 익명·로그인 둘로 잰다.
16. **요청 크기**(스펙 6.5, P2E-13)
    - `RequestSizeLimit.ATTACHMENT_MAX = 20_971_520`.
    - `BOARD_ATTACHMENTS = Pattern.compile("/api/boards/[a-z0-9][a-z0-9-]{0,63}/posts/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/attachments")`. `limit()` 은 POST ∧ `matches()` 면 20 MiB, 아니면 기존 갈래다.
    - 대문자 UUID 는 1 MiB 다(fail-closed — 프런트는 서버가 준 소문자 id 를 쓴다).
    - `%2F` 변형은 413 이 아니라 400 일 것이다(2-E1 실측: Tomcat 이 필터 앞에서 막는다). 한 번 돌려 나온 정확한 값을 단언하고, 스펙 P2E-13 문장을 정정한다(Task 6). 지킬 성질은 「20 MiB 로 받지 않고 처리기에 닿지 않는다」라 단언 완화가 아니다.
17. **한도 합산**(P2E-16): 같은 빈 `uploadLimiter`, 키 `upload:<userId>`, `limits.uploadPerHour()` 다. 형식이 틀린 시도도 센다(2-E1 해석 4 와 같다 — 한도가 422 앞이다).
18. **Ruling 후보 — 쓰기·수정 화면의 올리기 흐름**(스펙 6.6)
    - 파일 칸 `<input type="file" multiple accept=".jpg,.jpeg,.png,.gif,.webp,.pdf,.zip,.txt,.csv">`, 라벨 「첨부 파일」. `board.allow_attachments && board.can.write` 일 때만 보인다(수정 화면도 같다).
    - 새 글: 201 뒤 고른 파일을 **차례로 하나씩** 올린다(동시에 보내지 않는다 — 글당 10 잠금·한도). 모두 201 이면 글 보기로 간다. 하나라도 실패하면 `navigate("/board/<slug>/<id>/edit", { state: { failed: [{ name, reason }] } })` 로 가고, 수정 화면 머리에 `role="alert"` 목록 「<이름>: <이유>」를 보인다.
    - 수정: 204 뒤 같은 차례다. 실패하면 **수정 화면에 머문다**(스펙은 새 글만 적었다). 모두 성공하면 보기로 간다.
    - 올리는 동안 저장 단추는 「올리는 중…」이고 `aria-disabled` 다.
    - `file.size > 20_971_520` 인 파일은 요청 없이 「파일이 너무 큽니다 (한 파일에 20MB 까지)」로 실패에 넣는다.
      - **추정**(구현 때 Spring Boot 문서로 확인해 결과 절에 적는다): 서버가 본문을 다 읽기 전에 거절하면(404·403·409·429·503·본문 전 422·필터 413) Tomcat 은 남은 본문을 `server.tomcat.max-swallow-size`(기본 2MB)까지만 삼키고 연결을 닫는다.
      - 그러면 브라우저 fetch 가 응답 대신 연결 끊김을 볼 수 있다(추정) — 큰 파일에서 이유가 「보내지 못했습니다」로 보일 수 있다는 뜻이다.
      - 가장 흔한 「너무 큼」은 이 미리 검사로 막는다. 나머지는 받아들인다(`ponytail:` 한 줄 — 잦으면 거절 응답 뒤 본문을 끝까지 버리는 쪽을 잰다).
    - 이유 문구
      - 서버 `detail` 그대로(403·404·408·409·422·429·503). 422 `errors.name` 이면 그 값
      - 413 은 화면 고정 「파일이 너무 큽니다 (한 파일에 20MB 까지)」(필터 413 몸이 다르다)
      - 401 「로그인이 끝났습니다」, 네트워크 실패 「보내지 못했습니다」
    - 요청: `api.POST("/api/boards/{slug}/posts/{id}/attachments", { params: { path: { slug, id }, header: { "X-File-Name": encodeURIComponent(file.name) } }, body: file as unknown as string, bodySerializer: (b) => b, headers: { "Content-Type": file.type || "application/octet-stream" } })`
    - 수정 화면의 기존 첨부: 글 응답 `attachments` 목록, 줄마다 「지우기」(`ConfirmButton` 「첨부를 지울까요?」) → `/api/attachments/{id}/delete` → 글 쿼리를 다시 읽는다.
    - 이름은 텍스트 노드다. 공개 쓰기 JS 에 관리자 경로 글자가 없다는 단언(2-E1)을 지킨다.
19. **Ruling 후보 — 보기·목록 표시**
    - `PostView`: 본문 아래 `<section aria-labelledby>` 「첨부 파일」(h2) + `<ul>`. 줄마다 `<a href={"/api/attachments/" + id} download>` 이름(텍스트) + 크기다. `validId` 가 아닌 id 의 줄은 그리지 않는다(2-E1 해석 19 의 서버 꼴 선례). 첨부가 없으면 절이 없다.
    - 크기 `formatSize`: 1024 미만 「N B」, 1 MiB 미만 「N.N KB」, 그 위 「N.N MB」. `shared/lib/fileSize.ts` 하나를 셋(보기·수정·A-309)이 쓴다.
    - 목록 `TitleBlock`: `has_attachments` 면 「첨부」 글자(`ml-2 text-sm` — 색에만 기대지 않는다).
20. **Ruling 후보 — A-305 「파일 첨부 허용」**: 체크 칸이고 새 게시판의 기본은 끔이다. 읽기 전용 `dl` 에 「파일 첨부 허용함/안 함」 줄을 둔다.
21. **Ruling 후보 — A-309 화면**
    - `/admin/attachments`(`AttachmentsModPage.tsx`), 메뉴 「첨부 관리」(`post.moderate`, 「댓글 관리」 뒤)다.
    - 게시판 고르기(응답 `boards`)와 표(글 제목·파일 이름·크기·날짜·「삭제」)가 있다. 삭제는 줄마다 `ConfirmButton` 이다 — API 가 한 id 씩이다.
    - 이전·다음은 A-308 의 커서 스택 꼴이다. 이름·제목은 글자로만 그린다.
    - **내려받기 링크가 없다** — 공개 경로는 공개 모드 술어라 숨긴 글의 첨부는 관리자에게도 404 다.
    - `OplogPage` 라벨: `attachment.delete` 「첨부 삭제」, `attachment.denied` 「첨부 조정 거절」.
22. **E2E** `e2e/attachments.spec.ts` 하나(P2E-20) — Task 6.
23. **Ruling 후보 — 빈 파일**: 0바이트는 판별 전에 422 「허용되지 않는 파일 형식입니다」다. 스펙은 말하지 않는다. `byte_size > 0` CHECK 가 500 을 내지 않게 한다.
24. **Ruling 후보 — 첨부 사진은 다시 인코딩하지 않는다**(스펙 침묵)
    - jpg·png·gif·webp 첨부는 올린 바이트 그대로이고 `attachment` + `nosniff` 로만 내려준다. 본문 사진(P-214)과 달리 **EXIF(위치 등)가 남는다**.
    - 원문 60 의 4중 검증에 다시 인코딩이 없다. 사용자에게 알릴지 주 세션이 정한다.
    - 넣으려면 `Photo` 재사용과 처리 자리(메모리 전제)가 필요하다.
25. **이름 규칙**(⑦, P2E-14)
    - `X-File-Name` 이 없으면 「필수입니다」다(`required = false` 로 받는다 — 필수 머리면 Spring 400 이 404 보다 앞이 된다).
    - `URLDecoder.decode(raw, UTF_8)` 가 `IllegalArgumentException` 이면 「파일 이름을 읽을 수 없습니다」다. `+` 를 공백으로 바꾸지만, 프런트의 `encodeURIComponent` 는 `+` 를 `%2B` 로 보낸다.
    - 그 뒤 `SiteName.error(name, 255)`(빈 값·CR·LF·NUL 등 제어 문자·255자). `/`·`\` 가 있으면 「파일 이름에 / 와 \ 를 쓸 수 없습니다」.
    - 저장은 `SiteName.strip` 한 값이다.

## 스펙·결정의 자리 가정 정정(코드에서 확인)

| 가정 | 실제 | 이 계획 |
|---|---|---|
| 6.3 올리기 `@BoardScope(POST_WRITE)`, A-309 삭제 「같음」 | 1.5 규칙은 질의가 보는 키 전부 | 해석 2 |
| 6.5 ⑨ 확장자·선언·내용을 본문 뒤에 함께 | 확장자·선언은 머리만으로 된다 | 해석 5 |
| 6.5 첨부의 느린 본문 | 스펙이 말하지 않는다. 처리 자리를 쓰지 않아 2-E1 I-1 피해는 없고 스레드 점유가 남는다 | 해석 4 |
| P2E-12 「처리 함수 직접 호출」 | HTTP 로 본문을 보내는 중(임시 파일이 생긴 것을 본 뒤) SQL 로 옮긴다 — 2-D 가 P2D-2 를 트리거로 바꾼 것과 같은 정정 | Task 2, Task 6 문서 |
| P2E-13 「`%2F` 변형은 413」 | 2-E1 실측은 Tomcat 400 | 해석 16 |
| 「2-E2 에 넘기는 것」 `WRITE_PATHS` 가 10쌍에 다가감 | 2-E2 뒤 9쌍 | 해석 1 |
| 부록 B P-211 「권한 검사 후」 | 맞다(사진과 달리 첨부는 부모 글을 다시 본다) — 시험 이름만 더한다 | Task 6 |

## Review Focus

스펙이 함의하지만 완료 기준 시험이 직접 다루지 않는 다섯이다(앞 단계 교훈 포함). 각 시험은 소유 Task 에 넣었다.

1. **느린 본문으로 점유**(2-E1 I-1). 첨부는 처리 자리를 쓰지 않으니 느린 첨부가 사진 올리기를 막으면 안 된다. 스레드·임시 파일은 시한 뒤 놓여야 하고, 그 시도는 열 번으로 센다.
   - → Task 2 「본문을_조금씩_끝없이_보내는_첨부는_시한_뒤_임시_파일이_사라지고_열_번으로_센다」·「첨부를_올리는_동안에도_사진_처리_자리는_비어_있다」
2. **읽을 수 없는 글의 첨부 존재 노출.** 올리기·자기 지우기·내려받기의 404 몸이 없는 id 와 같아야 하고, A-309 커서로 남의 범위 첨부의 존재를 물을 수 없어야 한다.
   - → Task 2 「P2E_12_…」의 404 몸 비교, Task 3 「자기_첨부_지우기는_남의_것_못_읽는_것_없는_것이_같은_404_이고_행이_그대로」, Task 4 「조정할_수_없는_첨부를_before_로_주면_빈_목록이다」
3. **비밀글 첨부 다운로드 — 상태가 바뀐 뒤.** 글을 숨기거나 비밀로 바꾸면 이미 알려진 첨부 주소가 곧바로 막혀야 한다(캐시 없음). 작성자는 비밀글의 첨부를 받는다.
   - → Task 3 「글을_숨기거나_비밀로_바꾸면_같은_첨부_주소가_곧바로_404_이고_응답은_no_store」
4. **삭제 뒤 파일이 남는 경로.** 올리는 중 글이 지워지거나 옮겨지면 옮긴 파일을 지워야 한다. 글 삭제가 진행 중인 올리기의 첨부까지 지워야 한다. 댓글은 첨부가 없고, A-307 은 2-F 다.
   - → Task 2 「P2E_12_올리는_중_글을_다른_게시판으로_옮기면_404_이고_행도_파일도_남지_않는다」·「올리는_중_글이_지워지면_404_이고_행도_파일도_남지_않는다」, Task 3 「글_삭제는_진행_중인_올리기의_첨부_파일도_지운다」
5. **정상·경계 입력이 500 이나 엉뚱한 422 가 되지 않는다.** 0바이트 파일, 대문자 확장자(`REPORT.PDF`), 윈도 엑셀이 내보낸 CSV(CP949·UTF-16LE BOM), UTF-8 BOM 텍스트, 이모지·따옴표 이름이 대상이다.
   - → Task 1 「대조표_판별_칸은_실제_Tika_가_이름_없이_낸_값이다」의 표본, Task 2 「빈_파일은_500_이_아니라_422_이고_대문자_확장자는_받는다」, Task 3 「P2E_14_…」의 이모지 이름

---

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리**
  - `git status` 가 깨끗하다.
  - `git branch --show-current` 는 `feat/phase2e2-attachments` 다(main `b2afb53` 에서 갈라짐, 이 계획 커밋 위). rebase·reset 하지 않는다.
- [ ] **Step 2: 번호·의존성**
  - `ls src/back/src/main/resources/db/migration` 의 마지막이 `V17__gallery.sql` 이다.
  - Task 1 전에는 `git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 가 비어 있다. Task 1 뒤에는 `pom.xml` 의 `tika-core` 블록 하나만 있고, 프런트 둘은 PR 끝까지 비어 있다.
- [ ] **Step 3: 기준값** — 묶음 크기 기준은 결정 문서 「Phase 2-E1 구현 결과」의 표다(`index` 315.71 kB, `AdminGate` 81.83 kB, `PostEditPage` 7.87 kB). 다시 빌드하지 않는다.

---

## 백엔드 — 묶음 A(Task 1~4)

### Task 1: BQ23 관문 — `tika-core` 3.3.1, 확장자 아홉 대조표, 이름 없는 판별 (스펙 6.4, P2E-8, 해석 6, Review Focus 5)

**Files:**
- Modify: `src/back/pom.xml` — `org.apache.tika:tika-core` `<version>3.3.1</version>`(범위 표기 금지)
- Create: `src/back/src/main/java/dev/ondolithj/board/AttachmentTypes.java`
- Test(Create): `src/back/src/test/java/dev/ondolithj/board/AttachmentTypesTest.java`(Spring 없음)
- Modify: `docs/decisions.md` — 새 절 `## Phase 2-E2 첫 Task — BQ23 판별 라이브러리와 선언 MIME 대조표 (<날짜>)`

**Interfaces:**
- Produces(`final class AttachmentTypes`, package-private)
  - `record Type(String detected, Set<String> declared, String stored)`
  - `static final Map<String, Type> TYPES` — 키는 확장자 아홉(소문자)
  - `static final int PREFIX = 65_536`
  - `static Optional<Type> of(String name, String declared)` — 확장자가 표에 있고 선언(소문자)이 집합 안일 때만
  - `static String detect(byte[] prefix)` — `TIKA.detect(prefix)` 만(해석 6)
  - `private static final Tika TIKA = new Tika()` — 스레드 안전 근거(Tika 문서)를 결정 문서에 적는다

- [ ] **Step 1: 라이브러리 확인 넷과 트리**
  - 이미 확인된 사실(주 세션, 그대로 적는다)
    - Apache Tika core **3.3.1** — Maven Central 2026-05-21, 최신 GA. 4.0.0-alpha-1 은 알파라 쓰지 않는다
    - OSV 취약점 0건, jar 797 KB
    - 런타임 의존성은 `slf4j-api`(이미 있음)와 `commons-io` 2.22.0(OSV 0건, 최신 GA, 609 KB)뿐
  - `pom.xml` 에 판을 정확히 적는다.
  - 실제 트리: `cd src/back && nice -n 19 mise exec -- ./mvnw -B dependency:tree -Dincludes=org.apache.tika,commons-io,org.slf4j` 와 tika 아래 전체(`-Dverbose` 없이 `dependency:tree` 출력에서 `tika-core` 아래 줄). 해석된 판·범위(compile/runtime)를 스크래치에 적는다.
  - Spring Boot 의 판 관리가 `commons-io` 판을 바꿨으면 그 판의 OSV 를 다시 본다. 조건 (가)에 걸리면 멈춘다(해석 6).
- [ ] **Step 2: 실패하는 시험** — `AttachmentTypesTest`
  - 「허용_확장자는_정확히_아홉이고_저장_MIME_은_확장자마다_하나」 — `TYPES.keySet()` = {jpg, jpeg, png, gif, webp, pdf, zip, txt, csv}. 저장 칸이 손으로 쓴 표와 같다.
  - 「대조표_판별_칸은_실제_Tika_가_이름_없이_낸_값이다」 — 표본마다 `detect(표본) == TYPES.get(ext).detected()` 다.
    - jpg·jpeg: ImageIO JPEG 8×8. png·gif: ImageIO
    - webp: 1×1 무손실 16진 상수
    - pdf: 최소 PDF 글자. zip: 항목 `a.txt` 하나
    - txt: UTF-8 한글, UTF-8 BOM 한글
    - csv: UTF-8 `이름,값\n가,1\n`, 같은 글자의 `MS949`, `UTF-16LE` + BOM
    - 한 표본이라도 표와 다르면 조건 (나) — 표나 시험을 고치지 않고 멈춘다
  - 「선언_집합은_손으로_쓴_표와_같다」 — Step 3 출처로 채운 손 표 글자와 `TYPES` 의 선언 칸이 같다.
  - 「이름_힌트가_없어서_모르는_바이너리를_pdf_이름으로_줘도_판별은_octet_stream」
    - `new Random(1)` 4,096 바이트 → `detect` 는 `application/octet-stream`
    - 대조로 `new Tika().detect(같은 바이트, "x.pdf")` 는 `application/pdf` — 이름을 주면 내용 검사가 무너지는 까닭을 시험이 보인다
  - 「위장_내용은_판별이_표의_어느_값과도_다르거나_그_확장자_값과_다르다」
    - PNG 바이트 → `image/png` ≠ csv 의 `text/plain`. ZIP 바이트 → ≠ `image/png`
    - `<html><script>alert(1)</script>` → `text/html`(표 밖)
    - `MZ` 머리 바이트 → 표의 판별 값 집합 밖
    - `<svg xmlns="http://www.w3.org/2000/svg"/>` → 표 밖
  - 「of_는_확장자와_선언_집합만_본다」
    - 있음: `("a.PNG","image/png")`, `("a.png","IMAGE/PNG")`, `("a.zip","application/x-zip-compressed")`(저장 `application/zip`), `("a.csv","application/vnd.ms-excel")`(저장 `text/csv`)
    - 없음: `("a.png","application/pdf")`, `("a.exe","application/octet-stream")`, `("noext","text/plain")`, `("a.","text/plain")`, `("a.png", null)`, `("a.png","")`, `("a.png","image/png; charset=x")`, `("a.txt","application/octet-stream")`
- [ ] **Step 3: 브라우저 선언 출처** — 아래를 읽고 URL·확인 날짜를 결정 문서에 적는다. 해석 6 의 가정 표를 고치거나 확정한다.
  - Chromium `net/base/mime_util.cc` 의 `kPrimaryMappings`·`kSecondaryMappings`(플랫폼 표와의 순서 포함)
  - Firefox 기본 확장자 표(`nsExternalHelperAppService` 의 기본 항목)
  - Windows 기본 연결(`.zip` → `application/x-zip-compressed`, Excel 이 있을 때 `.csv` → `application/vnd.ms-excel`)
  - MDN 「Common MIME types」
  - 조건 (다)·(라)에 걸리면 멈춘다.
- [ ] **Step 4: Red** — `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test -Dtest=AttachmentTypesTest`. Expected: `AttachmentTypes` 없음(컴파일 실패).
- [ ] **Step 5: 구현 → Green** — 같은 명령. Expected: 실패 0.
- [ ] **Step 6: 변이**(하나씩, 되돌린 뒤 `git status`)
  - `detect` 를 `TIKA.detect(prefix, "f.pdf")` 로(이름 힌트) → 「이름_힌트가_없어서…」 Red
  - `of` 의 선언 검사를 「저장 MIME 과 같음」으로 → `.zip` + `x-zip-compressed` Red
  - `of` 의 선언 검사 빼기 → `("a.png","application/pdf")` Red
  - `TYPES` 에 `html` 한 줄 더하기 → 「…정확히_아홉…」 Red
- [ ] **Step 7: 결정 문서** — 새 절에 담는다.
  - 넷(판·Maven Central 날짜·OSV 0건·jar 크기·실제 트리)
  - 대조표 9행(판별·선언 집합·저장 MIME)
  - 출처 목록, 표본별 Tika 결과(CP949·UTF-16LE·BOM 포함)
  - `Tika` 스레드 안전 근거
  - 해석 6 의 빈 `File.type` Ruling 후보
  - **P2E-8: 넷 모두 통과**(또는 멈춘 조건과 사실)
- [ ] **Step 8: 커밋** `첨부 1: BQ23 판별 라이브러리 tika-core 3.3.1, 확장자 아홉 대조표(판별·선언 집합·저장 MIME)와 이름 없는 실물 판별 시험` + ledger 줄
  - **멈춤 조건에 걸리면** 결정 문서만 커밋하고 Task 2 로 가지 않는다. 주 세션에 조건과 사실을 보고한다.

### Task 2: V18·첨부 허용·첨부 올리기 — 판정 순서, 4중 검증, 스트리밍, 잠금 안 10개, 요청 크기, 합산 한도, 읽기 시한 (스펙 6.2, 6.3 올리기·정의·A-305, 6.5 ①~⑪·요청 크기, 1.10, P2E-10·11·12·13·16, 해석 2~7·11·13·16·17·23·25, Review Focus 1·2·4·5)

**Files:**
- Create
  - `src/back/src/main/resources/db/migration/V18__attachments.sql`
  - `board/AttachmentFiles.java`
  - `board/AttachmentsController.java`(올리기만 — 나머지는 Task 3)
- Modify
  - `auth/BoardAccess.java` — `readable` 의 `bd` 에 `b.allow_attachments`
  - `board/BoardController.java` — 정의 `allow_attachments`
  - `board/BoardsController.java` — A-305 칸만(삭제는 Task 3)
  - `board/PostsController.java` — `SLOW_WEIGHT` 를 package-private 으로
  - `shared/RequestSizeLimit.java`
- 시험
  - Create `board/AttachmentsApiTest.java`
  - Modify `MigrationTest`, `admin/SystemApiTest`, `board/BoardsApiTest`, `board/PostsApiTest`(:602), `shared/RequestSizeLimitTest`, `board/BoardReadMatrixTest`, `OpenApiFileTest`, `TestHttp`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes
  - `AttachmentTypes.of`·`detect`·`PREFIX`·`Type`(Task 1)
  - `PostsController.NOT_FOUND`·`SLOW_WEIGHT`, `BoardController.badSlug`, `Unverified.blocks`·`MESSAGE`
  - 빈 `uploadLimiter`, `RateLimitProperties.uploadPerHour`, `ApiErrors.tooMany`
  - `BoardMediaApiTest.board`·`login`·`slot`, `PostsApiTest.PUBLIC`(시험 도우미)
- Produces
  - V18: 스펙 6.2 그대로. 머리 주석 둘 — 경로는 서버가 만든 uuid 뿐이고 확장자가 없다(CHECK), `mime_type` 은 대조표의 저장 값이다(선언 값이 아니다).
  - `AttachmentFiles`(`@Component final class`)
    - 생성자 `(@Value("${ondolithj.upload-dir}") Path uploadDir, @Value("${ondolithj.media.min-free:1073741824}") long minFree)`
    - `Path monthDir() throws IOException` — 오늘(UTC) `attachments/YYYY/MM`, 새 단계 0700
    - `boolean lowOnSpace(Path dir) throws IOException`
    - `Path temp(Path dir) throws IOException` — `.up-*.tmp` 0600
    - `String stored(Path file)` — `uploadDir` 기준 상대 경로 글자
    - `Optional<Path> resolve(String storedPath)` — 해석 7 의 겹
    - `void remove(Collection<String> storedPaths)` — 해석 10, 던지지 않는다
  - `AttachmentsController`(`@RestController`, package-private)
    - `record AttachmentItem(UUID id, String name, long size)`
    - `static final String NOT_FOUND = "첨부를 찾을 수 없습니다"`
    - 생성자: `JdbcClient`, `TransactionTemplate`, `AttachmentFiles`, `@Qualifier("uploadLimiter") RateLimiter`, `RateLimitProperties`, `@Value("${ondolithj.attachments.read-limit:300s}") Duration readLimit`
    - SQL `WRITABLE` = `HEAD + " SELECT bd.allow_attachments FROM posts p JOIN bd ON bd.id = p.board_id CROSS JOIN actor a WHERE p.id = ? AND p.author_id = a.uid AND " + postVisible("p") + " AND " + canOn(POST_WRITE, "bd.id")`, `LOCK` = 같은 조건의 `SELECT p.id … FOR UPDATE OF p`. 바인드는 `binds(actor, slug, id)`.
    - `ResponseEntity<?> upload(@PathVariable String slug, @PathVariable UUID id, @Parameter(hidden = true) @RequestHeader(value = "Content-Type", required = false) String type, @RequestHeader(value = "X-File-Name", required = false) String fileName, @Parameter(hidden = true) InputStream body, @AuthenticationPrincipal Actor actor)`
      - `@SignedIn @BoardScope({POST_READ, POST_READ_SECRET, POST_WRITE}) @PostMapping("/api/boards/{slug}/posts/{id}/attachments")`
      - `consumes` 를 쓰지 않는다(415 가 권한 앞이 된다 — 1-C3 2.3)
      - requestBody 문서는 `application/octet-stream` binary
      - 판정 순서는 해석 3. 본문은 64 KiB 버퍼 고리로 임시 파일에 쓴다(`readAllBytes` 금지). 읽을 때마다 시한(408)·누적 크기(20 MiB 초과 413)를 본다. `RequestSizeLimit.TooLarge` 도 413 이다.
      - 408 이면 `SLOW_WEIGHT - 1` 번 더 센다(사진 처리기와 같은 꼴).
  - `RequestSizeLimit.ATTACHMENT_MAX`·`BOARD_ATTACHMENTS`·`limit()`(해석 16)
  - `PublicBoard`·`BoardDetail`·`CreateBoard`·`BoardInput` 칸(해석 13)
  - `TestHttp.send(…, boolean csrf, String... headers)`·`sendStream(…, boolean csrf, String... headers)`
  - `BoardReadMatrixTest`: `WRITE_PATHS` + `"POST /api/boards/{slug}/posts/{id}/attachments", "AttachmentsApiTest"`, `OTHER_SLUG` + 같은 경로, 클래스 목록 + `AttachmentsController`

- [ ] **Step 1: 실패하는 시험**
  - `MigrationTest`
    - :77·:274 에 `"18"`, `SystemApiTest:61` 에 `"18"`
    - 「V18_첨부는_글을_지우면_함께_가고_저장_경로는_머리와_uuid_꼴만_받는다」
      - `boards.allow_attachments` 기본 거짓
      - `stored_path` 가 `attachments/2026/12/<uuid>.png`·`attachments/../x`·`media/2026/12/<uuid>` 면 `23514`, 같은 경로 두 번이면 `23505`
      - `byte_size 0`·`original_name ''` 면 `23514`
      - 글을 DELETE 하면 첨부 행이 없다. `pg_indexes` 에 `attachments_post_id_idx` 가 있다
  - `BoardsApiTest`
    - :379 상세 칸에 `allow_attachments`(`list_style` 뒤)
    - 「첨부_허용은_만들기에서_기본_끔이고_수정에서_빠지면_그대로_바뀌면_요약에_allow_attachments」
  - `PostsApiTest`
    - :602 정의 칸에 `allow_attachments`(`list_style` 뒤)
    - 「정의_API_의_allow_attachments_는_게시판_값이다」
  - `AttachmentsApiTest`(문맥 `start(false)`. 게시판은 `BoardMediaApiTest.board(…, PUBLIC)` 뒤 SQL `allow_attachments = true`, 글은 HTTP 로 쓴다)
    - 「P2E_10_정상_첨부는_201_이고_행_파일_권한이_맞으며_작업_로그가_없다」
      - 「메모 1.txt」(UTF-8 한글) → 201 `{id, name, size}`
      - 행 `mime_type 'text/plain'`, `stored_path` 가 `^attachments/[0-9]{4}/[0-9]{2}/[0-9a-f-]{36}$`(확장자 없음)
      - 파일 바이트가 같고 `rw-------`, 달 폴더 `rwx------`, `.up-` 파일 없음, `operation_logs` 증분 0
    - 「P2E_10_네_겹_검증은_각각_422_이고_문구가_같다」(OutputCapture)
      - 각 갈래: `a.exe`+`application/octet-stream`, `a.png`+`application/pdf`, `a.png` 이름 + ZIP 내용, `a.csv`+`text/csv` 이름 + PNG 내용
      - 모두 422 이고 `detail` 이 「허용되지 않는 파일 형식입니다」로 같다. `errors` 가 없다
      - 행·파일 증분 0
      - 내용 갈래 둘만 WARN 한 줄씩이다(`ext=png detected=application/zip`). 그 줄에 파일 이름이 없다
    - 「P2E_10_비표준_선언은_지나고_저장_MIME_은_표_값이다」 — `a.zip` + `application/x-zip-compressed` → 201, 행 `mime_type 'application/zip'`
    - Review Focus 5 「빈_파일은_500_이_아니라_422_이고_대문자_확장자는_받는다」 — 0바이트 `a.txt` → 422 같은 문구, `REPORT.PDF` + `application/pdf` → 201 `application/pdf`
    - 「P2E_11_20MiB_는_201_이고_한_바이트_넘으면_413_이며_chunked_도_413_이고_임시_파일이_없다」
      - 정확히 20,971,520 바이트 `big.txt` → 201
      - +1 바이트를 길이 있게 → 413(필터)
      - +1 바이트를 chunked 로 → 413
      - 행 증분 1, `.up-` 파일 없음
    - 「P2E_11_열한_번째는_409_이고_옮긴_파일이_남지_않는다」 — 10개 201 뒤 11번째 409 「첨부는 글마다 10개까지입니다」, 달 폴더 파일 수 10
    - 「P2E_11_아홉_개일_때_동시_두_요청은_하나만_201_이고_열_개를_넘지_않는다」
      - 원시 연결이 `BEGIN; SELECT id FROM posts WHERE id = ? FOR UPDATE` 로 글 행을 쥔다
      - 두 올리기를 비동기로 보낸다. 잠금 대기 2(`pg_stat_activity` 의 `wait_event_type = 'Lock'`, `CommentLockTest` 꼴)를 본다
      - 원시 연결 `COMMIT` → 응답 {201, 409}, 첨부 10, 파일 10
    - 「P2E_12_익명_401_남의_글_못_읽는_글_다른_슬러그_404_미인증_403_끔_409_이고_모두_본문_전」
      - 공통: `headersOnly`, `Content-Type: text/plain`, `X-File-Name: a.txt`, `Content-Length: 20971520`. 모두 5초 안(-1 아님)
      - 익명 401
      - 404: 남의 글, 숨긴 자기 글, 쓰기 부여를 뺀 게시판의 자기 글, 쓸 수 있는 다른 게시판 슬러그, SQL 로 옮긴 자기 글의 옛 슬러그, 없는 글
      - 404 몸이 모두 없는 글의 몸과 같다(`instance` 를 뺀다, Review Focus 2)
      - 미인증 403. 미인증이어도 쓸 수 없는 글은 404(존재가 관문 앞)
      - `allow_attachments` 끔 409. 끔 + 미인증은 403(관문이 409 앞)
      - 머리만 보낸 `a.exe` 422(해석 5)
      - 행·파일 증분 0
    - 「P2E_12_한도_429_와_디스크_503_은_본문_전이다」 — 한도 2 문맥(`--ondolithj.rate-limit.upload-per-hour=2`)에서 작은 첨부 둘(201) 뒤 셋째 `headersOnly` 429 + `Retry-After`, `--ondolithj.media.min-free=9223372036854775807` 문맥의 `headersOnly` 503. 둘 다 5초 안(앞 둘을 `headersOnly` 로 보내면 본문을 기다려 -1 이 된다)
    - 「P2E_12_올리는_중_글을_다른_게시판으로_옮기면_404_이고_행도_파일도_남지_않는다」
      - `sendStream` 이 첫 조각을 보내고 래치에서 멈춘다
      - 달 폴더에 `.up-*.tmp` 가 생기면(②~⑦ 을 지났다) SQL 로 글을 쓸 수 있는 다른 게시판으로 옮긴다
      - 래치를 풀어 나머지를 보낸다 → 404 「글을 찾을 수 없습니다」, 행 0, 달 폴더 파일 증분 0(임시·옮긴 것 모두)
    - Review Focus 4 「올리는_중_글이_지워지면_404_이고_행도_파일도_남지_않는다」 — 위와 같고, SQL `DELETE FROM posts`
    - 「P2E_14_이름의_CR_LF_제어_문자_슬래시는_422_errors_name_이고_한글_따옴표_이모지는_그대로_저장」
      - `a%0D%0Ab.txt`·`a%00.txt` → 「쓸 수 없는 문자가 있습니다」
      - `a%2Fb.txt`·`a%5Cb.txt` → 「파일 이름에 / 와 \ 를 쓸 수 없습니다」
      - 머리 없음 → 「필수입니다」, `%E0%A4%A` → 「파일 이름을 읽을 수 없습니다」, 256자 → 「255자 이하」
      - `encodeURIComponent` 꼴의 `"따옴표" 문서 😀.txt` → 201, `original_name` 이 같다
    - 「P2E_16_사진과_첨부를_합쳐_61번째는_429」 — 같은 회원이 P-214 작은 PNG 30장 + 첨부 30개 모두 201, 61번째 첨부 429(`Retry-After`), 사진도 429
    - Review Focus 1, 문맥 `--ondolithj.attachments.read-limit=PT1S --ondolithj.rate-limit.upload-per-hour=20`(`BoardMediaApiTest` 시한 시험 꼴)
      - 「본문을_조금씩_끝없이_보내는_첨부는_시한_뒤_임시_파일이_사라지고_열_번으로_센다」
        - 200ms 마다 1바이트를 보내는 첨부: 5초 안에 `.up-` 파일이 없다. 그 요청은 201 이 아니다(408 이거나 연결 끊김)
        - 두 번 되풀이 뒤 다음 시도는 429 다(20 = 2 × 10)
      - 「첨부를_올리는_동안에도_사진_처리_자리는_비어_있다」 — 느린 첨부의 `.up-` 파일이 있는 동안 `BoardMediaApiTest.slot(fx).availablePermits() == 1` 이고, 같은 회원의 P-214 사진이 201 이다
  - `RequestSizeLimitTest`
    - 「첨부_경로의_정확한_꼴만_20MiB_이고_변형은_1MiB」(P2E-13)
      - `/api/boards/mx/posts/<소문자 uuid>/attachments` + `Content-Length` 20 MiB 머리만 → 필터를 지나 401·403. 20 MiB + 1 → 413
      - 2 MiB 에서 413: 끝 `/`·`;x`·`//api/…`·대문자 UUID·`ATTACHMENTS`·65자 슬러그·`not-a-uuid`·GET
      - `/api/boards/mx%2Fy/posts/<uuid>/attachments` 는 한 번 돌려 나온 정확한 값(400 일 것 — 해석 16)
      - 사진 경로 `/api/boards/mx/media` 11 MiB → 413(사진 상한 그대로)
    - 「설치_컨텍스트의_첨부_경로_2MiB_는_404_이고_본문을_읽지_않는다」(사진 시험 꼴)
  - `BoardReadMatrixTest` — `WRITE_PATHS`·`OTHER_SLUG`·클래스 목록(처리기가 없어 대조 Red)
  - `OpenApiFileTest`
    - 경로 `/api/boards/{slug}/posts/{id}/attachments`, 응답 코드 집합 `201·401·403·404·408·409·413·422·429·503`, 201 `$ref` = `AttachmentItem`(`id, name, size`), 머리 매개변수 `X-File-Name`
    - `PublicBoard`·`BoardDetail`·`CreateBoard`·`BoardInput` 에 `allow_attachments`
- [ ] **Step 2: Red** — `-Dtest='MigrationTest,SystemApiTest,BoardsApiTest,PostsApiTest,AttachmentsApiTest,RequestSizeLimitTest,BoardReadMatrixTest'`. Expected: 판 18 없음·칸 없음·경로 없음(404·405)·20 MiB 가 413·대조 불일치.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `OpenApiFileTest,BoardMediaApiTest`, `gen:api`·`typecheck`. Expected: 실패 0. `BoardMediaApiTest` 가 바뀌지 않고 지난다(`SLOW_WEIGHT` 공개만 바뀜).
- [ ] **Step 4: 변이**(하나씩, 되돌린 뒤 `git status`)
  - 판정 순서
    - `WRITABLE` 에서 `p.author_id = a.uid` 빼기 → 남의 글 404 Red
    - `WRITABLE` 을 슬러그로 따로 읽은 게시판과 글 id 로(주소 묶음 깨기) → 다른 슬러그 404 Red
    - `canOn(POST_WRITE)` 빼기 → 쓰기 부여를 뺀 게시판 404 Red
    - 관문을 `WRITABLE` 앞으로 → 「미인증이어도 쓸 수 없는 글은 404」 Red
    - 409 를 관문 앞으로 → 「끔 + 미인증은 403」 Red
    - 한도를 내용 판별 뒤로 → P2E-16 의 61번째(머리만 보낸 형식 오류도 센다)와 429 본문 전 시험 Red
    - 처리기 첫 줄에서 본문 읽기 → 5초 시험 Red
    - 확장자·선언 검사를 본문 뒤로(해석 5) → 머리만 보낸 `a.exe` 422 Red(-1)
  - 4중 검증·경로
    - 선언 검사 빼기 → `a.png`+`application/pdf` Red
    - 내용 판별 빼기 → ZIP 내용 갈래 Red
    - 저장 MIME 대신 선언 값 저장 → 비표준 선언 시험 Red
    - 저장 경로에 원본 확장자 붙이기 → 정상 첨부 201 이 아니게(CHECK 23514) Red
    - `temp` 의 0600 속성 빼기 → 권한 단언 Red
    - 이름의 `/`·`\` 검사 빼기 → P2E-14 Red
  - 고아·잠금
    - `LOCK` 의 `FOR UPDATE OF p` 빼기 → 동시 둘 시험 Red(11개)
    - `LOCK` 을 `SELECT … FROM posts WHERE id = ? FOR UPDATE`(②를 다시 보지 않음)로 → 이동 시험 Red
    - ⑪ 실패 때 옮긴 파일 지우기 빼기 → 409·이동·삭제 시험의 파일 증분 Red
    - `finally` 의 임시 파일 지우기 빼기 → 413·422 갈래의 `.up-` 단언 Red
  - 한도·시한·크기
    - 키를 `attach:` 로 → P2E-16 Red
    - 읽기 시한 검사 빼기 → 시한 시험 Red
    - `SLOW_WEIGHT` 셈 빼기 → 열 번 시험 Red
    - `BOARD_ATTACHMENTS` 의 `matches()` → `find()`, `{0,63}` → `*`, `CASE_INSENSITIVE` → P2E-13 Red(각각)
    - 사진 경로에 20 MiB 를 주기(`limit()` 갈래 합치기) → 사진 11 MiB 단언 Red
  - `resolve` 의 `startsWith` 겹 빼기는 CHECK 가 막아 Red 가 없다 — 사실만 적는다(사진과 같은 겹)
- [ ] **Step 5: 커밋** `첨부 2: V18, 첨부 허용 칸, 첨부 올리기(글 묶음 404→관문 403→끔 409→한도 429→디스크 503→이름·형식 422→본문 413·408→내용 판별→잠금 안 10개 409), 첨부 경로 20 MiB, 사진과 합산 한도, 첨부 읽기 시한` + ledger 줄

### Task 3: 내려받기·자기 지우기·보기와 목록 칸·글과 게시판 삭제의 실물 삭제·시험 표 다운로드 열 (스펙 6.3·6.5 P-211·자기 지우기·파일 실물 삭제, P2E-9·10·14·15·19, 해석 8~11·13~15, Review Focus 2·3·4)

**Files:**
- Modify
  - `board/AttachmentsController.java` — `download`·`deleteOwn`
  - `board/PostsController.java` — `VIEW` 의 `attachments`, `Sort` 의 `has_attachments`, 삭제를 트랜잭션 + 파일로
  - `board/BoardsController.java` — 삭제를 트랜잭션 + 파일로
- 시험(Modify): `board/AttachmentsApiTest`, `board/PostsApiTest`(:219·:466 + 새), `board/BoardReadMatrixTest`, `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: `AttachmentFiles`·`AttachmentItem`·`NOT_FOUND`(Task 2), `PostsController.MINE`·`HEAD`, `BoardsController.tx`
- Produces
  - SQL
    - `BY_ID = ACTOR + readable("b.id = (SELECT p.board_id FROM attachments t JOIN posts p ON p.id = t.post_id WHERE t.id = ?)")`
    - `DOWNLOAD = BY_ID + " SELECT t.stored_path, t.original_name, t.mime_type FROM attachments t JOIN posts p ON p.id = t.post_id JOIN bd ON bd.id = p.board_id CROSS JOIN actor a WHERE t.id = ? AND " + postVisible("p")`
    - `DELETE_OWN = BY_ID + " DELETE FROM attachments t USING posts p, bd, actor a WHERE t.id = ? AND p.id = t.post_id AND p.board_id = bd.id AND p.author_id = a.uid AND " + postVisible("p") + " RETURNING t.stored_path"`
    - 바인드는 `binds(actor, id, id)`
  - `ResponseEntity<Resource> download(@PathVariable UUID id, @AuthenticationPrincipal Actor actor)` — `@PublicApi @BoardScope({POST_READ, POST_READ_SECRET}) @GetMapping("/api/attachments/{id}")`, 헤더는 해석 8
  - `ResponseEntity<Void> deleteOwn(@PathVariable UUID id, @AuthenticationPrincipal Actor actor)` — `@SignedIn @BoardScope({POST_READ, POST_READ_SECRET}) @PostMapping("/api/attachments/{id}/delete")`
  - `PostsController`
    - 생성자에 `TransactionTemplate`·`AttachmentFiles`
    - `LOCK_MINE = HEAD + " SELECT p.id FROM posts p, bd, actor a WHERE " + MINE + " FOR UPDATE OF p"`, 삭제는 해석 10
    - `PostItem` 끝 `boolean hasAttachments`, `PostDetail` 의 `customFields` 뒤 `List<AttachmentsController.AttachmentItem> attachments`
  - `BoardsController` 생성자에 `AttachmentFiles`, 삭제는 해석 10
  - `BoardReadMatrixTest.ATTACHMENTS`·`DOWNLOAD_TEST`(해석 14), `PATHS` + `GET /api/attachments/{id}`, `WRITE_PATHS` + `"POST /api/attachments/{id}/delete", "AttachmentsApiTest"`

- [ ] **Step 1: 실패하는 시험**
  - `AttachmentsApiTest`
    - 「P2E_14_내려받기는_attachment_filename_star_nosniff_no_store_이고_바이트가_같다」
      - 이름 「"따옴표" 문서 😀.txt」·「보고서.pdf」(익명, 공개 게시판) → 200, `Content-Type` = 저장 MIME
      - `Content-Disposition` 이 `attachment` 로 시작하고 `filename*=UTF-8''` 을 담는다. `ContentDisposition.parse(값).getFilename()` 이 원본 이름과 같다
      - 머리 값의 글자가 모두 0x20~0x7E 다(CR·LF·비 ASCII 없음)
      - `X-Content-Type-Options: nosniff`, `Cache-Control` = `no-cache, no-store, max-age=0, must-revalidate`, `Cross-Origin-Resource-Policy: same-origin`(해석 8)
      - 몸 바이트가 올린 것과 같다. 익명 응답에 `SESSION=` 쿠키가 없다
    - 「P2E_10_비표준_선언_zip_의_내려받기_Content_Type_은_application_zip」
    - 「내려받기는_디스크에_파일이_없으면_404_이고_WARN_한_줄」 — 파일을 지운 행 → 404 몸이 없는 id 와 같다. WARN 에 id 가 있고 이름이 없다
    - Review Focus 3 「글을_숨기거나_비밀로_바꾸면_같은_첨부_주소가_곧바로_404_이고_응답은_no_store」
      - 작성자 W 의 공개 글 첨부: 익명 200
      - SQL `status = 'hidden'` → 익명·W 404
      - 되돌린 뒤 `is_secret = true` → 익명·다른 회원 404, W 200(`no-store`)
    - 「자기_첨부_지우기는_204_이고_파일이_사라지며_작업_로그가_없다」
    - Review Focus 2 「자기_첨부_지우기는_남의_것_못_읽는_것_없는_것이_같은_404_이고_행이_그대로」 — 남의 글의 첨부, 숨긴 자기 글의 첨부, 없는 id 가 같은 404 몸이고 행·파일이 그대로다. 익명은 401
    - 「P2E_15_글_삭제_게시판_삭제_자기_지우기가_파일_실물을_지운다」
      - P-207 → 그 글의 첨부 파일이 모두 없다
      - A-305 삭제(재인증 창 안, `BoardsApiTest` 꼴) → 그 게시판 글들의 첨부 파일이 모두 없다
      - 자기 지우기 → 그 파일이 없다
    - 「P2E_15_폴더_권한을_없애_파일_삭제가_실패해도_DB_삭제는_커밋되고_WARN_한_줄」(OutputCapture)
      - 달 폴더를 `r-x------` 로 바꾼다
      - 자기 지우기 → 204, 행 없음, 파일 남음, WARN 에 `stored_path` 가 정확히 한 번이고 이름이 없다
      - P-207 도 같다(204, 행 없음, WARN)
      - `finally` 에서 `rwx------` 로 되돌린다
    - Review Focus 4 「글_삭제는_진행_중인_올리기의_첨부_파일도_지운다」
      - 원시 연결: `BEGIN` → 글 행 `FOR UPDATE` → 첨부 행 INSERT와 그 경로의 파일 쓰기(⑪ 을 흉내)
      - 작성자의 P-207 을 비동기로 보낸다. 잠금 대기 1 을 본다
      - 원시 연결 `COMMIT` → 204, 행 없음, 그 파일도 없음
  - `PostsApiTest`
    - :219 목록 항목 끝에 `has_attachments`, :466 보기 칸에 `attachments`(`custom_fields` 뒤)
    - 「보기의_attachments_는_만든_순서이고_목록의_has_attachments_는_첨부가_있는_글만_참」
    - 「P2E_19_첨부_유무_열을_더해도_목록_질의_수가_같다_익명과_로그인_둘_다」 — 해석 15
  - `BoardReadMatrixTest`
    - `@BeforeAll` 에 `ATTACHMENTS` 고정(해석 14)
    - `DOWNLOAD_TEST` 이름의 시험(P2E-9)
      - 모든 요청자 열(I 포함) × 고정 게시판 × 글 상태에 `GET /api/attachments/<id>`
      - `Expect.publicPost` 면 200 이고 몸이 고정 내용이다. 아니면 404 이고 몸이 없는 id 의 404 몸과 같다
    - 대조 시험에 `assertThat(BoardReadMatrixTest.class.getDeclaredMethod(DOWNLOAD_TEST).isAnnotationPresent(Test.class)).isTrue()`
  - `OpenApiFileTest` — 경로 `/api/attachments/{id}`·`/api/attachments/{id}/delete`, `PostItem` 에 `has_attachments`, `PostDetail` 에 `attachments`(`AttachmentItem` 배열)
- [ ] **Step 2: Red** — `-Dtest='AttachmentsApiTest,PostsApiTest,BoardReadMatrixTest'`. Expected: 경로 없음·칸 없음·파일이 남음.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `BoardsApiTest,OpenApiFileTest`, `gen:api`·`typecheck`. Expected: 실패 0. P2B-4(글 삭제 404 갈래)·P2B-13(게시판 삭제 CASCADE)·P2E-6 이 바뀌지 않고 지난다.
- [ ] **Step 4: 변이**(하나씩)
  - 내려받기 질의에서 `postVisible` 빼기(게시판 읽기만) → 시험 표의 숨김·비밀 칸 Red
  - 내려받기를 `readable` 없이 첨부 id 로만 → 시험 표의 비공개·부여 없음 칸 Red
  - `attachment()` → `inline()` → P2E-14 Red
  - `filename(name, UTF_8)` → `filename(name)` → ASCII 단언 Red
  - 자기 지우기에서 `p.author_id = a.uid` 빼기 → Review Focus 2 Red
  - P-207 에서 잠금 없이 경로를 먼저 모으기 → Review Focus 4 Red
  - P-207 에서 경로를 DELETE 뒤에 모으기 → P2E-15 Red
  - 게시판 삭제의 `remove` 빼기 → P2E-15 Red
  - `remove` 를 트랜잭션 안에서 하고 실패면 던지기 → 폴더 권한 시험 Red(500·행 남음)
- [ ] **Step 5: 커밋** `첨부 3: 내려받기(부모 글 공개 모드, attachment·filename*·nosniff·no-store), 자기 첨부 지우기, 보기 attachments·목록 has_attachments, 글·게시판 삭제가 파일 실물까지(글 행 잠금 먼저), 시험 표 다운로드 열` + ledger 줄

### Task 4: A-309 — 목록·삭제, 거절 셋, 재인증 분류, WARN 0 + 백엔드 전체 (스펙 6.3·6.5 A-309, 1.7·1.8·1.9, P2E-15(A-309)·17·18, 해석 12, Review Focus 2)

**Files:**
- Create: `board/AttachmentsModController.java`
- Modify: `shared/OperationLog.java` — `ATTACHMENT_DELETE("attachment.delete", "attachment")`, `ATTACHMENT_DENIED("attachment.denied", "attachment")`
- 시험
  - Create `board/AttachmentsModApiTest.java`
  - Modify `board/BoardReadMatrixTest`, `auth/ReauthTargetsTest`, `LauncherTest`, `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: `AttachmentFiles.remove`(Task 2), `AttachmentsController.NOT_FOUND`, `CommentsModController.ModBoard`, `BoardAccess.moderatable`·`postModeratable`·`postVisibleOn`·`secretOk`, `OperationLog`
- Produces
  - `record AttachmentModItem(UUID id, UUID postId, String postTitle, String name, long size, Instant createdAt)`
  - `record AttachmentModList(List<CommentsModController.ModBoard> boards, List<AttachmentModItem> items, @Schema(nullable = true) UUID next)`
  - `AttachmentModList list(@RequestParam(required = false) UUID board, @RequestParam(required = false) UUID before, @AuthenticationPrincipal Actor actor)` — `@RequiresPermission(ADMIN_ACCESS) @BoardScope({POST_MODERATE, POST_READ_SECRET}) @GetMapping("/api/admin/attachments")`
  - `ResponseEntity<Void> delete(@PathVariable UUID id, @AuthenticationPrincipal Actor actor, HttpServletRequest request)` — `@RequiresPermission(ADMIN_ACCESS) @BoardScope({POST_MODERATE, POST_READ_SECRET, POST_READ}) @PostMapping("/api/admin/attachments/{id}/delete")`
  - SQL `HEAD`·`BOARDS`·`ITEMS`·`CLASSIFY`·`DELETE` — 해석 12. 기록기를 부르므로 `@Transactional` 을 달지 않는다.

- [ ] **Step 1: 실패하는 시험**
  - `AttachmentsModApiTest`(고정 역할 C 는 `BoardReadMatrixTest` 꼴: 전역 `admin.access` + 비공개 게시판 범위 `post.moderate`)
    - 「P2E_17_C_가_범위_밖_공개_게시판_첨부를_지우면_403_attachment_denied_이고_행과_파일이_그대로」 — 몸 「권한이 없습니다」, `attachment.denied` 한 행(요약 `scope`, 대상 첨부 id)
    - 「P2E_17_비공개_게시판_비밀글_첨부는_없는_첨부와_같은_404_이고_denied_가_남으며_없는_id_는_행이_없다」 — 404 몸 둘이 같다. denied 는 비밀글 갈래만 1 이다
    - 「P2E_15_A309_삭제는_204_이고_파일이_사라지며_attachment_delete_요약은_글_id」 — C 가 비공개 게시판 발행 글의 첨부를 지운다. 작업 로그에 파일 이름이 없다
    - 「어디에서도_post_moderate_가_없는_admin_access_보유자는_목록과_삭제가_403_이고_기록이_없다」
    - 「boards_는_C_에게_비공개_하나_E_에게_모든_게시판이고_조정할_수_없는_board_와_없는_board_는_같은_200_빈_목록_abc_는_400」(P2D-14 꼴)
    - Review Focus 2 「조정할_수_없는_첨부를_before_로_주면_빈_목록이다」 — C 가 공개 게시판 첨부 id 를 `before` 로 주면 200 `items: []`·`next: null` 이다. 없는 id 와 같다
    - 「목록은_200행씩_이전_다음으로_넘기고_숨긴_글의_첨부가_있다」 — SQL 201행 → 첫 쪽 200 + `next`, 둘째 쪽 1. 숨긴 글의 첨부가 있다
  - `BoardReadMatrixTest`
    - `PATHS` + `GET /api/admin/attachments`·`POST /api/admin/attachments/{id}/delete`, 클래스 목록 + `AttachmentsModController`
    - 「A309_목록은_요청자_열_모두에서_판정_함수와_같다」 — A-308 꼴, 키 `post.moderate`, 고정 `ATTACHMENTS`
    - 「A309_삭제의_거절_칸은_판정_함수와_같고_행과_파일이_그대로다」 — C·E·P·A × 통과가 아닌 칸. 403·404 가 `Expect.moderate(…, "post.moderate")` 와 같고, 404 몸은 없는 첨부와 같다. 행·파일이 그대로이고 `attachment.denied` 가 대상이 있으면 1, 지움 칸이면 0 늘어난다
  - `ReauthTargetsTest` — `NOT_TARGETS` + `POST /api/admin/attachments/{id}/delete`, 요청 표에 `ids.doomedAttachment()`(고정 글 아래 SQL 행. 파일이 없어도 204 이고, `deleteIfExists` 라 WARN 도 없다)
  - `LauncherTest` :69 → `assertThat(unused).isEmpty()`(P2E-18)
  - `OpenApiFileTest` — 경로 둘, `AttachmentModItem`·`AttachmentModList` 칸, 응답 코드 집합(목록 `200·400·401·403·429`, 삭제 `204·401·403·404·429`)
- [ ] **Step 2: Red** — `-Dtest='AttachmentsModApiTest,BoardReadMatrixTest,ReauthTargetsTest,LauncherTest'`. Expected: 경로 없음·분류 없음·WARN 에 `post.moderate`.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `OpenApiFileTest`, `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩)
  - 첫 줄 `anyBoard` 검사 빼기 → 「어디에서도…」 Red
  - ⓒ 를 403 으로 → 시험 표 404 칸·P2E-17 404 Red
  - ⓑ 를 404 로 → P2E-17 403 Red
  - `attachment.denied` 기록 빼기 → P2E-17·시험 표 Red
  - `DELETE` 술어를 `postVisibleOn`(공개 모드)으로 → C 의 공개 게시판 칸이 통과로 Red
  - `boards` 를 `mb` 대신 모든 게시판으로 → 시험 표 `boards`·P2D-14 꼴 Red
  - `ITEMS` 에서 `secretOk` 빼기 → 시험 표 목록 비밀 칸 Red
  - 커서 행의 `mb`·비밀 조건 빼기 → Review Focus 2 Red
- [ ] **Step 5: 커밋** `첨부 4: A-309 첨부 관리(조정 가능 게시판만, 보이지 않는 대상 404·범위 밖 403 + attachment.denied, 파일 실물 삭제), 재인증 분류, 미사용 권한 WARN 0` + ledger 줄
- [ ] **Step 6: (묶음 A 끝) 셸 시험** — `for t in tests/*.test.sh; do bash "$t" || exit 1; done`
- [ ] **Step 7: (묶음 A 끝) 백엔드 전체** — `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test`
  - Expected: 실패 0. 숫자를 적는다(2-E1 기록 1022 + 새 시험).
  - 해석 1 표 밖의 실패는 고치기 전에 멈추고 보고한다. Testcontainers 잔여 0 을 확인한다.

---

## 프런트·마감 — 묶음 B(Task 5~6)

### Task 5: 공개 화면과 A-305 — 파일 고르기·저장 뒤 올리기·실패 알림·기존 첨부 지우기, 보기 첨부 목록, 목록 「첨부」, 「파일 첨부 허용」 (스펙 6.6 쓰기·수정·보기·A-305, 해석 18·19·20)

**Files:**
- Create: `src/front/src/shared/lib/fileSize.ts`, `src/front/src/shared/lib/fileSize.test.ts`
- Modify
  - `src/front/src/features/boards/PostEditPage.tsx`, `PostView.tsx`, `BoardListPage.tsx`
  - `src/front/src/features/admin/BoardEditPage.tsx`
- 시험(Modify): `features/boards/PostEditPage.test.tsx`, `PostView.test.tsx`, `BoardListPage.test.tsx`, `features/admin/BoardEditPage.test.tsx`

**Interfaces:**
- Consumes(`schema.d.ts`, Task 2~3)
  - `PublicBoard.allow_attachments`, `PostDetail.attachments`, `PostItem.has_attachments`, `AttachmentItem`
  - 경로 `/api/boards/{slug}/posts/{id}/attachments`·`/api/attachments/{id}/delete`
  - `BoardDetail`·`BoardInput`·`CreateBoard` 의 `allow_attachments`
- Produces
  - `export function formatSize(bytes: number): string` — 해석 19
  - `PostEditPage` 안의 모듈 함수 `uploadAll(slug: string, id: string, files: File[]): Promise<{ name: string; reason: string }[]>` — 차례로 보내고 실패만 모은다(해석 18)
  - 라우터 상태 `{ failed: { name: string; reason: string }[] }`(새 글 → 수정 화면)
  - `BoardEditPage`: zod `allow_attachments: z.boolean()`, 새 게시판 기본 `false`, `input()` 에 `allow_attachments`

- [ ] **Step 1: 실패하는 시험**
  - `fileSize.test` 「크기는_B_KB_MB_로_읽힌다」 — 0 → 「0 B」, 1023 → 「1023 B」, 1536 → 「1.5 KB」, 20971520 → 「20.0 MB」
  - `PostEditPage.test`
    - 「첨부_허용_게시판의_쓰기_화면에만_파일_칸이_있다」 — `allow_attachments` 거짓이면 없음, 수정 화면에서 `can.write` 거짓이면 없음
    - 「새_글은_저장_뒤_고른_파일을_하나씩_올리고_보기로_간다」
      - 요청 차례: 글 POST → 첨부 POST 둘째는 첫째가 끝난 뒤
      - `Content-Type` = 파일 형, `X-File-Name` = `encodeURIComponent("보고서 1.pdf")`, 몸이 파일 바이트
      - `/board/free/<id>` 로 간다
    - 「빈_type_의_파일은_application_octet_stream_으로_보낸다」(해석 6)
    - 「하나라도_실패하면_그_글의_수정_화면에서_실패한_이름과_이유를_alert_로_보인다」
      - 둘째 첨부 422 `detail`, 셋째 413 → 수정 화면 `role="alert"` 에 「a.exe: 허용되지 않는 파일 형식입니다」·「big.zip: 파일이 너무 큽니다 (한 파일에 20MB 까지)」
      - 이름 `<img src=x onerror=alert(1)>.txt` 가 글자다(요소 없음)
    - 「수정_저장_뒤_올리기가_실패하면_수정_화면에_머물러_알린다」(해석 18)
    - 「수정_화면은_기존_첨부를_보이고_지우면_묻고_보낸_뒤_다시_읽는다」 — `ConfirmButton` → POST `/api/attachments/<id>/delete` → 글 쿼리를 다시 읽는다
    - 「올리는_동안_저장_단추는_올리는_중이고_aria_disabled」
    - 「20MiB_를_넘는_파일은_요청_없이_고정_문구로_실패에_넣는다」 — `size` 가 20,971,521 인 `File`(내용 없이 `size` 만 크게 — `Object.defineProperty`)에 첨부 요청이 없고, 알림에 「<이름>: 파일이 너무 큽니다 (한 파일에 20MB 까지)」
    - 기존 「공개_쓰기_화면_소스에_관리자_올리기_경로가_없다」는 그대로 지나야 한다
  - `PostView.test` 「첨부_목록은_이름과_크기를_글자로_보이고_내려받기_링크는_서버_id_로만」
    - 링크 `href` = `/api/attachments/<id>`, `download` 속성
    - 이름 `<script>alert(1)</script>.txt` 가 글자, 크기 「1.5 KB」
    - `validId` 가 아닌 id 의 줄은 없다. `attachments` 가 비었거나 없으면 절이 없다
  - `BoardListPage.test` 「첨부가_있는_글은_첨부를_글자로_보인다」(목록·갤러리 둘 다)
  - `BoardEditPage.test`
    - 보낸 본문 단언 전부에 `allow_attachments`(새 게시판 `false`, 편집은 불러온 값)
    - 「파일_첨부_허용은_새_게시판에서_끔이고_켜면_true_를_보낸다」, 읽기 전용 `dl` 의 「파일 첨부 허용함」
- [ ] **Step 2: Red** — `cd src/front && nice -n 19 npx vitest run src/shared/lib/fileSize.test.ts src/features/boards src/features/admin/BoardEditPage.test.tsx`. Expected: 모듈 없음·파일 칸 없음·칸 없음.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `npm run typecheck`, `bash tests/html-sinks.test.sh`. Expected: 실패 0.
- [ ] **Step 4: 변이**(보안만)
  - 첨부 이름을 `dangerouslySetInnerHTML` 로(보기·실패 알림 각각) → 글자 시험·html-sinks Red
  - 내려받기 `href` 를 `validId` 없이 → 「…서버_id_로만」 Red
  - `X-File-Name` 을 `encodeURIComponent` 없이 → 「새_글은…」 머리 단언 Red
  - `PostEditPage` 에 관리자 경로 글자 → 기존 소스 대조 Red
- [ ] **Step 5: 커밋** `첨부 5: 쓰기·수정 화면 파일 고르기(저장 뒤 하나씩, 실패는 수정 화면 알림), 기존 첨부 지우기, 보기 첨부 목록, 목록 「첨부」, A-305 파일 첨부 허용` + ledger 줄

### Task 6: ▶ A-309 화면·E2E·PR 2-E2 경계 — `AttachmentsModPage`, 메뉴, 작업 로그 라벨, `attachments.spec`, 문서 정정, 전체 시험·빌드·공개 점검·PR 메모 (스펙 6.6 A-309, P2E-20, 해석 21·22, 「자리 가정 정정」 표)

**Files:**
- Create
  - `src/front/src/features/admin/AttachmentsModPage.tsx`, `AttachmentsModPage.test.tsx`
  - `src/front/e2e/attachments.spec.ts`
- Modify
  - `src/front/src/features/admin/AdminLayout.tsx` — `ADMIN_SCREENS` 한 줄, `perm` 형에 `"post.moderate"`
  - `AdminLayout.test.tsx`(새 시험), `OplogPage.tsx`(라벨 둘)
  - `docs/decisions.md`, `docs/appendix-a.md`, `docs/appendix-b.md`, 스펙(Step 5)

**Interfaces:**
- Consumes
  - `/api/admin/attachments`·`/api/admin/attachments/{id}/delete`(Task 4), `formatSize`(Task 5)
  - `CommentsModPage` 의 꼴(커서 스택·`keepPreviousData`·`gcTime: 0`·`useSave`·`ConfirmButton`)
  - E2E: `installSite`·`loginAdmin`·`login`·`watch`(`stack.ts`), `adminPost`(`mailbox.ts`), `stack.sql`

- [ ] **Step 1: 실패하는 시험**
  - `AttachmentsModPage.test`
    - 「목록은_게시판_고르기와_첨부_줄을_글자로_그린다」 — 글 제목·이름 `<b>x</b>` 가 글자, 크기 `formatSize`
    - 「게시판을_고르면_board_로_다시_읽고_다음은_next_를_이전은_앞_커서를_보낸다」
    - 「삭제는_묻고_그_id_로_보내고_다시_읽는다」
    - 「삭제의_403_404_는_서버_detail_알림」
    - 「줄과_단추는_줄바꿈된다」(320px 클래스 단언)
    - 「불러오기_403_은_권한이_없습니다」
    - 「내려받기_링크가_없다」(해석 21)
  - `AdminLayout.test` 「post_moderate_만_있으면_첨부_관리만_보인다」 — 링크 `/admin/attachments`. `comment.moderate` 도 있으면 차례가 「댓글 관리」·「첨부 관리」다
- [ ] **Step 2: Red** — `npx vitest run src/features/admin/AttachmentsModPage.test.tsx src/features/admin/AdminLayout.test.tsx`. Expected: 모듈 없음·메뉴 없음.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `npm run typecheck`, `bash tests/html-sinks.test.sh`. 변이 하나: 이름을 `dangerouslySetInnerHTML` 로 → 글자 시험·html-sinks Red.
- [ ] **Step 4: E2E** — `e2e/attachments.spec.ts` 하나: 「회원이 첨부 둘을 단 글을 올리고 보기의 첨부 링크로 내려받으며, 320px 에서 가로 스크롤이 없다」(P2E-20)
  - 준비
    - `installSite`·`loginAdmin` 뒤 `adminPost` 로 공개 프리셋 게시판 `e2e-at`(`allow_attachments: true`)을 만든다
    - 회원은 SQL 로 만든다(2-B 해석 27 꼴)
  - 회원 흐름
    - `/board/e2e-at/write` 에서 제목·본문을 쓴다
    - 「첨부 파일」에 `setInputFiles([{ name: "메모 1.txt", mimeType: "text/plain", buffer }, { name: "표.csv", mimeType: "text/csv", buffer }])` 를 넣고 저장한다
  - 보기
    - 첨부 링크 둘이 보인다
    - 첫 링크를 누르면 `page.waitForEvent("download")` 의 `suggestedFilename()` 이 「메모 1.txt」이고, 저장된 바이트가 같다
  - 320px 에서 쓰기 화면(파일 칸 포함)·보기의 `scrollWidth - clientWidth ≤ 0`
  - CSP 예외를 받지 않는다(`watch`)
  - Red 확인은 하나로 한다: `PostEditPage` 의 `uploadAll` 호출을 빼면 Red 다. 결과를 적고 되돌린다.
  - 실행: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B -DskipTests package`, 그다음 `cd src/front && nice -n 19 npx playwright test e2e/attachments.spec.ts e2e/boards.spec.ts`. Expected: 실패 0. `boards.spec` 첫 시험(공개 쓰기 JS 에 관리자 경로 글자 0)이 그대로 지난다.
- [ ] **Step 5: 문서 정정**(「자리 가정 정정」 표)
  - 스펙 6.3 표 아래 「결과(2-E2)」: 올리기·A-309 삭제의 `@BoardScope` 값(해석 2), 올리기 408(해석 4)
  - 스펙 6.4 「결과(2-E2)」: 결정 문서의 BQ23 절을 가리키는 한 줄
  - 스펙 6.5 「결과(2-E2)」
    - 확장자·선언 검사가 본문 앞(해석 5)
    - 처리 자리를 쓰지 않음과 읽기 시한(해석 4)
    - 12 가 `allow_attachments` 를 다시 보지 않음(해석 3)
    - 내려받기 헤더와 Spring 이 낸 ASCII 대체 꼴의 실제 값(해석 8)
  - 스펙 P2E-12 의 「처리 함수 직접 호출」을 실제 방법(본문을 보내는 중 임시 파일이 생긴 것을 본 뒤 SQL 로 옮김)으로 고친다. 「결과(2-E2)」 꼬리를 단다
  - 스펙 P2E-13 의 「`%2F` 변형은 1 MiB 에서 413」을 실측값으로 고친다(2-E1 P2E-4 와 같다)
  - 스펙 P2E-8~20 끝에 「결과(2-E2): <시험 이름>」 한 줄씩
  - 스펙 1.5 WARN 집합 「결과(2-E2): {}」, 1.10 올리기 한도 「결과(2-E2): 첨부 합산·형식 오류도 셈」, 0.2 「요청 크기 예외」 행 「결과(2-E2)」
  - 스펙 13절 「Spring `ContentDisposition` 의 `filename*` 인코딩」·「브라우저 선언 MIME」에 결과
  - 부록 A FR-506(첨부)·FR-501(A-305 첨부 허용)
  - 부록 B
    - P-205·P-206(파일 고르기), P-207(파일 실물 삭제)
    - P-211(부모 글 재검사 시험 이름 — 「권한 검사 후」는 맞다)
    - A-305(첨부 허용), A-309
- [ ] **Step 6: 결정 문서** — `## Phase 2-E2 구현 결과 (<날짜>)` 절을 「Phase 2-E1 독립 최종 검토」 뒤(BQ23 절 다음)에 둔다. 담는 것:
  - 기본 사실: Task 별 커밋, 마이그레이션 `V18__attachments.sql` 하나, 새 의존성은 `tika-core` 하나(`git diff main -- src/back/pom.xml` 의 그 블록, 프런트 둘은 빈 값)
  - 이 계획 「스펙 해석」 1~25 의 실제 결과
    - Ruling 후보: 해석 4·5·6(빈 `File.type`)·8(CORP)·18·19·20·21·23·24
    - 사실로 적을 것: 시한 시험의 실제 응답(408 인가 연결 끊김인가), Spring 의 `Content-Disposition` 실제 값, `%2F` 실측값, 해석 11 교착 「추정」이 시험으로 어떻게 됐는지
  - 바뀐 기존 시험: 해석 1 의 표와 `git diff main...HEAD --numstat` 으로 삭제 줄이 있는 시험 파일 전부
  - 변이 결과: Task 별 개수, 처음부터 Green 이던 것과 대신한 변이, Red 가 없던 것(경로 겹)
  - 수치
    - 시험 숫자
    - 묶음 크기: `index`·`AdminGate`·`PostEditPage`, 2-E1 값과 견준다
    - `grep -l '/api/admin/' dist/assets/PostEditPage-*.js` 가 빈 값인지
  - 대조
    - P2E-8~20 — 아래 대조표의 시험 이름
    - 계획 Review Focus 다섯
    - 원문 86 점검표 가운데 2-E2 에 닿는 행
      - 2.1 처리기 권한, 2.9 남용(한도·시한·10개)
      - 3.7 보안 헤더(내려받기), 4.1 바인딩
      - 4.8 본문 상한(20 MiB·정확한 꼴), 4.11 XSS(이름 글자로만)
      - 4.14 파일 업로드(4중 검증·0600·0700·확장자 없는 이름·`attachment`), 7.3 목록 질의 상수
  - 최종 검토에 넘길 것
    - 해석 4 의 남는 위험(계정당 동시 60 스레드 — Phase 4 IP 한도)
    - 해석 10 의 게시판 삭제 고아 창(R2-16)
    - 해석 24 의 EXIF
    - 320px 는 클래스 단언과 로컬 E2E 뿐(Linux 글꼴은 CI 몫)
    - 2-E1 최종 검토 Minor M-1~M-5 그대로
  - 2-F 에 넘기는 것
    - A-307 `delete` 가 같은 트랜잭션에서 그 글들의 `stored_path` 를 모으고, 커밋 뒤 `AttachmentFiles.remove` 를 부른다(글 행 `FOR UPDATE` 먼저 — 해석 10·11)
    - A-307 이동 뒤 옛 슬러그의 첨부 올리기는 404(이미 시험이 있다 — P2F-5 가 이동 API 로 다시 본다)
    - `WRITE_PATHS` 9쌍 — 2-F 가 더하면 `Map.ofEntries`
    - 목록 질의 수 단언 다섯(해석 15)
  - 사용자 확인 목록: 해석 4·5·6·8·18·19·20·21·23·24, 「Phase 2 결정」의 「사용자 확인 전」 항목 그대로
- [ ] **Step 7: 전체 시험·빌드**
  - 명령
    - `nice -n 19 mise run test`
    - `nice -n 19 mise run e2e`(전체 — PR 경계에서 한 번)
    - `cd src/front && nice -n 19 npm run build`
  - 셸·백엔드·프런트·E2E 의 통과·실패 숫자를 적는다. 기준은 셸 322, 백엔드 Task 4 Step 7 숫자, 프런트 791, E2E 81 이다. 백엔드는 `git diff --stat <Task 4 커밋> -- src/back` 이 비어 있으면 다시 돌리지 않고 그 사실을 적는다. 못 돌린 것은 「미실행」과 이유를 적는다.
  - 빌드는 「larger than 500 kB」 0줄이어야 한다. `index` 증분이 +15 kB 를 넘으면 sourcemap 으로 몫을 나눠 적는다.
  - 계획에 없던 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.
- [ ] **Step 8: 공개 점검**
  - `bash scripts/check-public.sh $(git diff --name-only main...HEAD)` 가 exit 0 이다.
  - `git config user.email` 이 noreply 다.
  - 스크래치·`dist/`·`test-results/` 를 정리한다.
- [ ] **Step 9: 커밋** `첨부 6: A-309 화면·메뉴 「첨부 관리」, E2E attachments.spec, 2-E2 구현 결과, 스펙 결과 줄·P2E-12·13 정정, 부록 A·B` + ledger 줄
- [ ] **Step 10: 완료 기준 대조** — P2E-8~20 이 모두 시험 이름을 가진다. 빈 줄이 있으면 그 시험을 먼저 만든다.
- [ ] **Step 11: advisor** — 커밋한 뒤, 끝났다고 말하기 전에 부른다.
- [ ] **Step 12: PR 본문 초안**(주 세션에 넘긴다 — push·PR 은 사용자 승인 뒤). 반드시 넣는 것:
  - 맨 위: 사용자 확인 전
    - 해석 24: 첨부 사진은 다시 인코딩하지 않아 EXIF(위치 등)가 남는다
    - 해석 4: 첨부 본문 읽기 시한 5분(넘으면 408, 열 번으로 셈)
    - 해석 6: 빈 `File.type` 은 받지 않는다, 대조표의 선언 집합
    - 해석 5: 확장자·선언 검사가 본문 앞
    - 해석 8: 내려받기 `Cross-Origin-Resource-Policy: same-origin`
    - 해석 18·19·20·21·23: 화면 흐름과 문구, 빈 파일 422
  - 새 의존성 한 줄: `tika-core` 3.3.1(OSV 0, 797 KB, 간접 `commons-io` 2.22.0)
  - 머지된 동작 변경
    - 회원이 자기 글에 첨부한다(`POST /api/boards/{slug}/posts/{id}/attachments`, 글마다 10, 20 MiB, 사진과 합산 시간당 60)
    - 읽을 수 있는 사람만 `GET /api/attachments/{id}` 로 내려받는다(`attachment`·`nosniff`·`no-store`)
    - 글·게시판 삭제와 A-309 가 파일까지 지운다
    - A-305 「파일 첨부 허용」, A-309 「첨부 관리」, 미사용 권한 WARN 0
  - 메모리 측정은 2-G 뒤에 한다.
  - 묶음 크기 한 줄
  - 끝에 `🤖 Generated with [Claude Code](https://claude.com/claude-code)`

---

## 완료 기준 대조표 (스펙 6.7 2-E2)

| 기준 | 시험 | Task |
|---|---|---|
| P2E-8 BQ23 넷·대조표 | `AttachmentTypesTest` 다섯, 결정 문서 BQ23 절 | 1 |
| P2E-9 비공개·남의 비밀글·숨긴 글 첨부 404, 대조 시험이 이름 요구 | `BoardReadMatrixTest` 「첨부_다운로드는_요청자_열_모두에서_판정_함수와_같고_404_몸은_하나다」·대조 시험 | 3 |
| P2E-10 4중 검증, 0600·0700·확장자 없음, 비표준 선언, 이름 힌트 없음 | `AttachmentsApiTest` 「P2E_10_…」 넷, `AttachmentTypesTest` 「이름_힌트가_없어서…」 | 1·2·3 |
| P2E-11 20 MiB + 1 413, 11번째 409, 동시 둘 | `AttachmentsApiTest` 「P2E_11_…」 셋 | 2 |
| P2E-12 401·404·403·409 본문 전, ②~⑪ 이동 | `AttachmentsApiTest` 「P2E_12_…」 셋 | 2 |
| P2E-13 요청 크기 정확한 꼴 | `RequestSizeLimitTest` 「첨부_경로의_정확한_꼴만…」 | 2 |
| P2E-14 내려받기 헤더, 이름 제어 문자 422, 한글·따옴표 | `AttachmentsApiTest` 「P2E_14_…」 둘 | 2·3 |
| P2E-15 네 경로의 실물 삭제, 디스크 실패 WARN | `AttachmentsApiTest` 「P2E_15_…」 둘, `AttachmentsModApiTest` 「P2E_15_A309_…」 | 3·4 |
| P2E-16 합산 61번째 429 | `AttachmentsApiTest` 「P2E_16_…」 | 2 |
| P2E-17 시험 표 셋, C 의 403·404 + denied | `BoardReadMatrixTest` 다운로드·A309 둘, `AttachmentsModApiTest` 「P2E_17_…」 둘 | 3·4 |
| P2E-18 WARN 없음 | `LauncherTest` 「미사용_권한_WARN_은_정해진_집합이다」 | 4 |
| P2E-19 목록 질의 수 | `PostsApiTest` 「P2E_19_…」 | 3 |
| P2E-20 E2E | `attachments.spec` 하나(`uploadAll` 빼는 변이로 Red) | 6 |

## 묶음 경계(구현 에이전트가 한 번에 돌리는 단위)와 PR 경계

| 묶음 | Task | 산출물 | 묶음 끝의 확인 |
|---|---|---|---|
| A 백엔드 | 1·2·3·4 | BQ23 관문·대조표, V18·올리기·요청 크기·한도·시한, 내려받기·자기 지우기·칸·실물 삭제·시험 표, A-309·재인증 분류·WARN 0 | Task 별 클래스 + 전역 집합 시험, 끝에 셸 + 백엔드 전체(Task 4 Step 6·7) |
| B 프런트·마감 | 5·6 | 공개 화면·A-305, A-309 화면·메뉴·E2E·문서·PR 메모 | 전체(`mise run test`·`mise run e2e`·빌드) |

- **Task 1 은 관문이다.** 멈춤 조건(해석 6)에 걸리면 묶음 A 를 거기서 끊고 주 세션에 올린다. 통과하면 같은 에이전트가 Task 2 로 간다.
- 차례는 바꾸지 않는다.
  - Task 2 는 Task 1 의 `AttachmentTypes` 를, Task 3 은 Task 2 의 `AttachmentFiles`·`AttachmentItem`·고정 경로를, Task 4 는 Task 2 의 `AttachmentFiles` 와 Task 3 의 `ATTACHMENTS` 고정을 쓴다.
  - Task 5 는 Task 2~3 의 `schema.d.ts`, Task 6 은 Task 4 의 경로와 Task 5 의 `formatSize` 에 기댄다.
  - Task 6 의 jar 는 Task 1~4 를 담아야 한다.
- **PR 경계는 Task 6 Step 9 커밋이다.** PR 하나(2-E2), 마이그레이션 V18 하나. push·PR 생성은 주 세션이 사용자 승인 뒤에 한다.

## 자체 검토

1. **스펙 범위** — 6절의 2-E2 를 Task 1~6 이 덮는다.
   - 6.2 V18 은 Task 2
   - 6.3 2-E2 행
     - 올리기는 Task 2, 내려받기·자기 지우기는 Task 3, A-309 둘은 Task 4
     - 보기 `attachments`·목록 `hasAttachments` 는 Task 3, 정의·A-305 `allowAttachments` 는 Task 2
   - 6.4 는 Task 1
   - 6.5
     - 요청 크기·①~⑪ 은 Task 2, 내려받기·자기 지우기·파일 실물 삭제(P-207·A-305)는 Task 3
     - A-309 는 Task 4(실물 삭제 포함)
   - 6.6: 쓰기·수정·보기·A-305 는 Task 5, A-309 는 Task 6
   - 6.7: 위 대조표
   - 그 밖의 절
     - 1.6 다운로드·A-309 열은 Task 3·4, 1.8 은 Task 4, 1.9 는 Task 4
     - 1.10 순서·관문·한도는 Task 2, 1.5 WARN 은 Task 4, 0.2 요청 크기 행은 Task 2
   - 경계: A-307 삭제·고아 정리·총량·EXIF·측정은 어느 Task 에도 없다 — 의도다(해석 10·24, 「하지 않는 것」).
2. **보안 Red**(변이를 거는 곳)
   - 판정 순서·본문 전 판정: Task 2
   - 4중 검증과 이름 없는 판별: Task 1·2
   - 저장 경로는 서버 uuid 뿐(CHECK·`resolve` 겹·확장자 없음): Task 2
   - 다운로드 술어·헤더: Task 3
   - 파일 이름: 헤더 주입은 Task 2(이름 검사)·Task 3(`filename*`)·Task 5(`X-File-Name` 인코딩), HTML 은 Task 5·6(글자로만)
   - A-309 존재 노출(404·403·denied·`boards`·커서): Task 4
   - 고아·교착·`FOR UPDATE`: Task 2(⑪ 잠금·이동·실패 정리), Task 3(글 삭제 잠금 먼저·경로 모으기 순서·디스크 실패)
   - 한도·시한·요청 크기: Task 2
3. **이름 일치** — Task 사이에서 맞춘 이름
   - V18 칸 `allow_attachments`·`attachments.*`, 인덱스 `attachments_post_id_idx`(Task 2 → 3·4)
   - `AttachmentTypes.of`·`detect`·`PREFIX`·`Type`·`TYPES`(Task 1 → 2)
   - `AttachmentFiles.monthDir`·`lowOnSpace`·`temp`·`stored`·`resolve`·`remove`(Task 2 → 3·4)
   - `AttachmentsController.AttachmentItem`·`NOT_FOUND`(Task 2 → 3·4), `PostsController.SLOW_WEIGHT`(→ Task 2)
   - `RequestSizeLimit.ATTACHMENT_MAX`·`BOARD_ATTACHMENTS`(Task 2)
   - `PostItem.hasAttachments`·`PostDetail.attachments`·`PublicBoard.allowAttachments`·`BoardDetail.allowAttachments`(Task 2·3 → 5)
   - `AttachmentModItem`·`AttachmentModList`·`OperationLog.Action.ATTACHMENT_*`(Task 4 → 6)
   - `BoardReadMatrixTest.ATTACHMENTS`·`DOWNLOAD_TEST`(Task 3 → 4)
   - 프런트 `formatSize`(Task 5 → 6), `uploadAll`(Task 5 → E2E Red)
4. **기존 호출처**
   - `BoardAccess.readable` 을 부르는 곳은 `READABLE` 과 댓글 `BY_ID` 다 — 칸 하나를 더해도 바인드가 바뀌지 않는다.
   - `PostsController`·`BoardsController` 생성자는 Spring 만 부른다.
   - `TestHttp.send`·`sendStream` 은 varargs 를 끝에 더해 기존 호출이 그대로다.
   - `PublicBoard`·`PostItem`·`PostDetail`·`BoardDetail` 생성은 처리기 하나씩이다.
5. **분량** — Task 여섯(요청 4~6 안), 묶음 둘이다. 시그니처·SQL 핵심 조건·시험 이름·단언·명령·변이만 적었다. 코드 덩어리는 옮기지 않았다(V18 은 스펙 6.2 그대로).
