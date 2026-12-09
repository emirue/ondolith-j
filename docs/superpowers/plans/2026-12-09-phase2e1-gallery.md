# Phase 2-E1 회원 사진·480px 썸네일·갤러리 목록(V17) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 회원이 글 쓰기 화면에서 사진을 올린다(P-214). 올린 사진과 관리자 사진(A-310)은 긴 변 480px 썸네일을 한 벌 더 만든다. 게시판을 「갤러리」로 두면 목록이 글마다 표지 썸네일 카드로 나온다. 비공개 게시판·비밀글의 표지는 목록 술어를 그대로 따른다. 사진 주소 자체는 「주소를 아는 누구나」다(사용자 승인 결정) — 이것을 시험으로 고정한다.

**Architecture:**
- 마이그레이션은 `V17__gallery.sql` 하나다(스펙 6.2 그대로): `boards.list_style`, `media.thumb_mime`, `posts.cover_media_id` + 부분 인덱스.
- 사진 처리 자리는 공용 빈 `shared/PhotoStore` 하나로 옮긴다. `Semaphore(1)`·디스크 검사·임시 파일·`Photo.process`·원자 이동·INSERT 가 여기에 있다. A-310(`MediaUploadController`)과 P-214 가 권한을 본 뒤 이 빈을 부른다.
- 썸네일은 `Photo` 가 긴 변 1920 결과(방향 반영 뒤)에서 한 번 더 줄여 인코딩한다. 파일은 `stored_path + "-thumb"` 이고, 서빙은 `ops/MediaController` 의 `GET /api/media/{id}/thumb` 다.
- P-214 는 `PostsController` 의 처리기 하나다(`POST /api/boards/{slug}/media`). 글 작성의 `WRITABLE` 술어를 그대로 쓴다. 올리기 한도는 전용 제한기 빈 `uploadLimiter` 다(2-E2 첨부가 합산한다).
- 표지는 글 작성·수정 때 정화된 본문의 첫 `img` 로 정한다(같은 INSERT·UPDATE 의 부분 질의). 목록은 바깥 SELECT 의 `LEFT JOIN media` 로 `cover` 를 낸다 — 문장 수가 늘지 않는다.
- 프런트
  - `RichEditor` 는 올리기를 함수 prop(`upload`)으로 받는다. 경로 글자는 부르는 화면에만 있다 — 관리자 경로는 `PageEditPage`(관리자 chunk), 회원 경로는 `PostEditPage`(공개 쓰기 chunk).
  - `BoardListPage` 에 갤러리 카드 분기, `BoardEditPage` 에 「목록 모양」.
- **새 의존성이 없다**(서버·프런트·시험).

**Tech Stack:** Spring Boot 4.1.2, Java 25, Spring Security 7.1.2, PostgreSQL 18, Jackson 3(`tools.jackson`), jsoup 1.24.1, TwelveMonkeys imageio-jpeg 3.15.3, React 19.3.1, React Router 8.5.1, TanStack Query 5.107.1, Tiptap 3.35.0, Vitest 5.1.0, Playwright 1.65.0. 판은 2-D 와 같고 이 계획은 판을 바꾸지 않는다.

**Spec:** `docs/superpowers/specs/2026-12-07-phase2-boards-design.md`
- 범위: **6절 가운데 2-E1**(6.1 첫 항목, 6.2 V17, 6.3 2-E1 행, 6.5 요청 크기·사진 처리 자리·썸네일·P-214·표지·편집기, 6.6 목록·A-305, 6.7 P2E-1~7)
- 함께 보는 절
  - 0.2: 요청 크기 예외·사진 처리 자리·`media` 썸네일·`RichEditor` 행
  - 1.2: 읽기 술어, 질의 수를 익명·로그인 둘로 잰다
  - 1.5: `@BoardScope` 값(처리기 질의가 `canOn` 으로 보는 키 전부), WARN 집합
  - 1.6: 「갤러리 표지」 열, 대조 시험
  - 1.7·1.10: 판정 순서, 관문, 올리기 한도
  - 9절 S-10·S-16·S-22, 10절 R2-8·R2-9·R2-10·R2-24, 11절(사진 공개 범위·고아 사진), 12절 5·6·8
- 결정 문서 `docs/decisions.md`(정본)
  - 「Phase 2 결정」: BQ3 (가), BQ8 (가)+, BQ6 (가), BQ26, 4.1 끝 「표시만」(사진 공개 범위)
  - 「Phase 1-C 사용자 결정」 사진 공개 범위(사용자 승인 — 「주소를 아는 누구나」)
  - 「Phase 2-B 구현 결과」 해석 18(공개 쓰기 chunk 의 관리자 올리기 경로 글자)
  - 「Phase 2-D 구현 결과」의 「2-E1 에 넘기는 것」, 「2-D 최종 검토」 M-1
- 1-C3 스펙 `docs/superpowers/specs/2026-11-25-phase1c3-media-design.md`(2·4·5·6절, 결정 4.8 고아 사진)
- 원문(읽기만)
  - `ondolith/docs/12-screens-public.md` P-203(갤러리)·P-213·P-214
  - `19-screen-io.md` P-214·A-310
  - `30-data-model.md` 「media」(`-thumb`, 「지우는 경로는 디스크가 문제가 될 때」)·`posts.cover_media_id`
  - `60-security.md` 「파일 업로드」, `10-requirements.md` FR-514·FR-515
- Task 에이전트는 ledger 에 dev-rules.md 가 있으면 먼저 읽는다.

**메모리 측정은 2-G 뒤 Phase 2 끝에 한 번 한다**(BQ10, R2-10 썸네일 메모리 포함). 이 계획에 측정 Task 는 없다.

## Global Constraints

이어받는 것(2-D 계획 Global Constraints 를 줄였다)
- 저장소는 PUBLIC 이다. 시험 주소는 소문자 `*@ondolith.test`, 비밀번호는 `AuthFixture.PASSWORD` 다. 슬러그·제목은 누가 봐도 시험 값이다(`gl-pub`·「사진 글」).
- **시험 이미지는 코드로 만든 작은 합성 이미지다**: `MediaApiTest.jpeg(w,h)`·`png(w,h)`·`noise(n)`(이 계획에서 public 으로 연다), `PhotoTest` 도우미, E2E 는 캔버스 `toBlob`(`editor.spec.ts:646` 꼴). 저장소에 이미지 파일을 넣지 않는다.
- TDD 로 한다. Red 를 눈으로 본 뒤 구현한다. 단언 완화·skip 은 금지다. 바뀌는 기존 시험은 해석 1 의 표에 있는 것뿐이고, 새 정확한 값으로 고친다.
- **시험 범위(사용자 지시)**
  - Task 는 자기 Step 이 적은 클래스·파일만 돌린다. 처리기를 더하거나 바꾸는 Task 는 **전역 집합 시험**도 함께 돈다: `BoardReadMatrixTest`(대조), `OpenApiFileTest`, WARN 이 바뀌면 `LauncherTest`.
  - 백엔드 전체는 묶음 A 끝(Task 4 Step 7)에서 한 번 돈다. 프런트 전체·E2E 전체는 Task 7 에서만 돈다.
  - 변이는 각 Task 의 「변이」 줄에만 건다. 대상은 보안 논리다.
    - 업로드 검증을 새로 만들지 않고 1-C3 경로를 다시 쓰는가(형식 판별·재인코딩·크기·화소 상한·EXIF 제거)
    - 회원 올리기의 권한(로그인·관문·`post.write`·게시판)과 판정 순서, 본문을 권한 뒤에만 읽는가
    - 한도(전용 제한기·계정 키·A-310 제외), 요청 크기 정규식의 정확한 꼴, 처리 자리와 읽기 시한
    - 썸네일의 크기 상한·메타데이터 없음, 썸네일 서빙의 `thumb_mime`·경로 겹
    - 표지가 정화된 본문에서 오고 목록 술어를 따르는가(사진 URL 자체는 「주소를 아는 누구나」)
  - 문구·배치에는 걸지 않는다. 처음부터 Green 인 보안 시험은 그 변이로 Red 를 한 번 본다.
- 무거운 작업(빌드·Testcontainers·브라우저)은 한 번에 하나만, `nice -n 19` 로 돌린다. Java 명령은 `mise x --` 를 붙인다.
- 시험 명령
  - 백엔드: `cd src/back && nice -n 19 mise x -- ./mvnw -q -B test -Dtest='<클래스,…>'`
  - 프런트: `cd src/front && nice -n 19 npx vitest run <경로…>`, 그다음 `npm run typecheck`
  - 셸: `bash tests/html-sinks.test.sh`
  - E2E: `cd src/back && nice -n 19 mise x -- ./mvnw -q -B -DskipTests package` 뒤 `cd src/front && nice -n 19 npx playwright test <spec>`
- 시험 postgres 는 `TestPostgres`(127.0.0.1)다. 새 시험도 `AuthFixture` 를 쓰고 컨테이너를 직접 만들지 않는다. 시험 HTTP 는 `127.0.0.1` 로 보낸다.
- 불안정 시험(`MediaApiTest`·`InstallApiTest`·`SignupLimitTest`·`CommentLockTest` 시험 4·프런트 `MePage.test`·`useSave.test` 초점 시험)은 고치지 않는다. 실패하면 그 클래스만 한 번 다시 돌리고 결과를 적는다.
- 오류는 Problem Details 다. 422 는 `errors{칸: 문구}`(평평한 맵), `detail` 은 코드 상수다. JSON 은 snake_case 다.
- 회원 자기 쓰기(사진 올리기 포함)는 작업 로그를 남기지 않는다(스펙 1.8, 1-C3 A-310 과 같다).
- **시험이 만든 게시판·글·사진 행·설정 행은 그 시험의 `finally` 에서 되돌린다.** 업로드 파일은 픽스처의 임시 업로드 폴더에 남는다(픽스처가 지운다). 예외는 `BoardReadMatrixTest` 의 `@BeforeAll` 고정 데이터다.
- **API 모양을 바꾸는 커밋은 그 커밋 안에서 맞춘다.** `OpenApiFileTest` 를 고쳐 돌린 뒤 `cd src/front && npm run gen:api` 로 `openapi.json`·`schema.d.ts` 를 다시 만든다.
- **질의 수 시험은 `like` 로 고른 문장만 센다**(조회수 모아 쓰기·세션 정리 문장이 섞인다).
- 작업 파일(빌드 출력·grep 결과)은 저장소 밖 스크래치에 두고, 끝나면 지운다.
- 커밋
  - 메시지는 `갤러리 N: …`(한국어)다. 커밋 전에 `bash scripts/check-public.sh <바뀐 파일>` 이 exit 0 이어야 한다. push 하지 않는다.
  - 트레일러는 실행 세션 지시가 우선한다. 지시가 없으면 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>` 를 단다.

2-E1 에서 정한 것
- 경로

  | 메서드·경로 | 표시 | 성공 | 오류 |
  |---|---|---|---|
  | `POST /api/boards/{slug}/media` | `@SignedIn @BoardScope({POST_READ, POST_WRITE})` | 201 `{id, url}`(`MediaCreated`) | 401·403·404·408·413·415·422·429·503 |
  | `GET /api/media/{id}/thumb` | `@PublicApi` | 200 썸네일 바이트 | 404 |
  | `POST /api/admin/pages/media`(A-310) | 그대로 | 그대로 + 썸네일 저장 | + 408 |

- 응답·요청 칸(snake_case, 정확히 이것만)
  - 정의 API: `slug, name, skin, per_page, allow_secret, allow_comments, list_style, fields, can`
  - 글 목록 항목: 2-D 의 아홉 + `cover`(끝, 문자열 `/api/media/<uuid>/thumb` 또는 null)
  - A-305 상세: 2-D 의 칸 + `list_style`(`allow_comments` 뒤). 만들기·수정 요청: + `list_style`(끝)
  - 사진 올리기 응답: `id, url`(1-C3 그대로)
- 고정 문구(서버)
  - P-214 404: `BoardController.NOT_FOUND` 「게시판을 찾을 수 없습니다」(글 작성과 같은 몸)
  - 403 관문: `Unverified.MESSAGE`
  - 429: `ApiErrors.tooMany` 「잠시 뒤 다시 시도하세요」 + `Retry-After`
  - 408(해석 8): 「사진을 받는 데 시간이 너무 걸립니다. 다시 시도하세요」
  - 413·415·422·503: 1-C3 문구 그대로(`PhotoStore` 로 옮긴다)
  - 썸네일 404: 「사진을 찾을 수 없습니다」
  - 422 `errors.list_style`: 「사용할 수 없는 목록 모양입니다」
- 설정 키(기본값)
  - `ondolithj.rate-limit.upload-per-hour` 60(스펙 1.10)
  - `ondolithj.media.read-limit` 60s(해석 8)
- WARN 집합: 바뀌지 않는다 — {`post.moderate`}(P2E-5).
- 2-E1 이 **하지 않는 것**
  - 첨부·A-309·`allow_attachments`(2-E2)
  - 고아 사진 정리·계정별 총량·글당 사진 수(해석 10)
  - 옛 사진의 썸네일 채우기(옛 행은 `thumb_mime` NULL 그대로 — 스펙 6.5)
  - 글 보기 본문의 썸네일 사용, 썸네일 화질 개선(`ponytail:`)
  - 측정

## 스펙 해석(스펙이 침묵하거나 코드와 갈리는 곳 — 「Ruling 후보」는 사용자 확인 전)

1. **바뀌는 기존 시험**(스펙 변경이며 단언 완화가 아니다). 결정 문서 「바뀐 기존 시험」에 옮긴다.

   | 시험 | 자리 | 바꿈 | Task |
   |---|---|---|---|
   | `MigrationTest` | :77·:274 | 판 목록·마지막 판에 `"17"` | 1 |
   | `admin/SystemApiTest` | :61 | 판 목록에 `"17"` | 1 |
   | `board/BoardsApiTest` | :378 | 상세 칸에 `list_style`(`allow_comments` 뒤) | 1 |
   | `board/PostsApiTest` | :602 정의 칸, :219 목록 항목 칸 | 정의에 `list_style`(`allow_comments` 뒤), 목록 항목 끝에 `cover` | 1·4 |
   | `OpenApiFileTest` | :69 경로 목록, 스키마 단언 | 경로 둘(정렬 자리), `PublicBoard`·`BoardDetail`·`CreateBoard`·`BoardInput`·`PostItem` 칸 | 1·2·3·4 |
   | `OpenApiFileTest` | :470·:472 A-310 응답 코드 집합 | `"408"` 을 더한다(해석 8) | 3 |
   | `shared/PhotoTest`·`shared/PhotoHeapChild` | `Photo.process` 를 직접 부르는 곳 전부(`PhotoTest` 14곳·`PhotoHeapChild` 4곳, grep 확인) | 썸네일 임시 경로 인자를 더한다. 단언은 그대로 | 2 |
   | `admin/MediaApiTest` | 「없는_id_UUID_아님_thumb_는_404」 | 「매핑이 없어 404」 → 「없는 id·UUID 아님·옛 사진(`thumb_mime` NULL)·파일 없음이면 404」(해석 7) | 2 |
   | `admin/MediaApiTest` | 「바쁘면_503…」 | 리플렉션 대상 `MediaUploadController.slot` → `PhotoStore.slot` | 2 |
   | `admin/MediaApiTest` | `jpeg`·`png`·`noise`·`encode` | `public static` 으로 연다(`BoardMediaApiTest` 가 다시 쓴다) | 3 |
   | `auth/RateLimiterTest` | :104 | `new RateLimitProperties(…)` 에 `uploadPerHour` 인자 | 3 |
   | `board/BoardReadMatrixTest` | `WRITE_PATHS`, 고정 데이터 | P-214 경로, 고정 표지(해석 15) | 3·4 |
   | `RichEditor.test` | `Harness`·`setup` 의 `canUpload` | `upload` 함수 prop(A-310 경로를 부르는 시험 함수). 사진 시험 단언은 그대로 | 5 |
   | `PostEditPage.test` | :227 「편집기에_사진_단추가_없다」 | 「쓸 수 있으면 사진 단추가 있고 P-214 로 보낸다」(해석 17) | 5 |
   | `BoardEditPage.test` | :80·:122·:156 보낸 본문 | `list_style` | 6 |
   | E2E `boards.spec.ts` | 첫 시험 :52~54 | `console.log`(관리자 올리기 경로 글자) → 0 단언, 「사진」 단추 `toHaveCount(0)` → `1`(모의 `can.write: true`) | 7 |

   - 이 표에 없는 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.
   - 확인한 것: `MediaApiTest` 의 `files()` 증분 단언은 모두 「거부되면 그대로」라 썸네일 파일이 늘어도 깨지지 않는다. `BoardReadMatrixTest` 「BoardAccess_를_쓰는_처리기_클래스와…」의 목록은 P-214 가 `PostsController` 안이라 그대로다. 공개 화면 모의(`BoardListPage.test`·E2E `boards.spec`·`fields.spec`·`comments.spec`)에는 `list_style`·`cover` 가 없다 — `list_style !== "gallery"` 면 목록 그대로라 지난다.
2. **P-214 자리와 표시**
   - `PostsController` 의 처리기 하나다. 게시판 판정은 글 작성의 `WRITABLE`(`canOn(POST_READ) ∧ canOn(POST_WRITE)`, 스펙 6.5 「게시판 읽기 ∧ `canOn(POST_WRITE)`」)을 그대로 쓴다 — 술어가 한 곳에 남는다.
   - `@BoardScope({POST_READ, POST_WRITE})` 다. 스펙 6.3 표는 `(POST_WRITE)` 만 적었지만 1.5 규칙은 「질의가 `canOn` 으로 보는 키 전부」다(2-D 해석 3 과 같은 정정). Task 7 에서 6.3 표에 「결과(2-E1)」 줄을 단다.
   - 되돌리는 비용: 처리기를 새 클래스로 옮기면 클래스 대조 목록 한 줄.
3. **P-214 판정 순서**(스펙 1.10·6.5)
   - 형식 틀린 슬러그 404(DB 에 가지 않음) → `WRITABLE` 0행 같은 404 → 관문 403 → 한도 429 → `PhotoStore.store`.
   - `PhotoStore` 안은 1-C3 차례 그대로다: 415(`Content-Type` 이 정확히 `image/jpeg`·`image/png` 아님) → 디스크 503 → 자리 503 → 본문 읽기(413·408) → `Photo` 422 → 저장 201.
   - 1.10 의 「503 → 415」와 다르다. A-310 의 기존 순서를 바꾸지 않으려는 것이고, 둘 다 본문을 읽기 전이다. 결과 절에 적는다.
   - 401·404·403·429 는 본문을 읽기 전이다(헤더만 보내는 시험, 1-C3 「권한이_먼저…」 꼴).
4. **올리기 한도는 전용 제한기 빈이다**(스펙 1.10 은 `hourlyLimiter` 라 적었다)
   - `AuthConfig.uploadLimiter()` = `new RateLimiter(Clock.systemUTC(), Duration.ofHours(1), 10_000)`, 받는 쪽 `@Qualifier("uploadLimiter")`. 키는 `upload:<userId>`, 한도는 `RateLimitProperties.uploadPerHour`(기본 60).
   - 이유: S-10(`Views`)과 같다. `hourlyLimiter` 와 키 상한을 함께 세면, 한 시간에 1만 계정이 올릴 때 가입·재설정이 막힌다. 반대로 가입·재설정 키가 올리기를 막지도 않는다.
   - 2-E2 첨부가 같은 빈을 합산하므로 `PhotoStore` 필드가 아니라 빈이다. A-310 은 부르지 않는다(스펙 1.10).
   - **Ruling 후보 — 한도에 닿은 모든 시도를 센다**: 한도가 415·422 보다 앞이라(1.10 순서) 형식이 틀린 시도도 하나로 센다. 코드를 더하지 않는 쪽이다. 되돌리는 비용: 성공 뒤에만 세려면 한도를 확인·기록 둘로 나눈다.
   - 되돌리는 비용(빈): 주입 한 줄.
5. **`PhotoStore` 로 옮기는 것**(스펙 6.5 「사진 처리 자리」)
   - `MediaUploadController` 의 `slot`·`uploadDir`·`minFree`·`wait`·`AVAILABLE`·`DIR`·`FILE`·`refused(Bad)`·`ImageIO.setUseCache(false)`·`scanForPlugins()`·JPEG 리더 INFO 줄, `record MediaCreated(UUID id, String url)`(public, 이름 그대로 — OpenAPI 스키마 이름이 같다).
   - `MediaUploadController.upload` 는 `@AdminPermission(PAGE_UPDATE)` 뒤 `photos.store(type, body, actor.id())` 한 줄이다. OpenAPI 주석은 그대로 두고 408 줄만 더한다.
   - `ImageIO.setUseCache(false)` 는 「원본 EXIF 가 디스크에 닿지 않는다」(1-C3 4.1)를 지키는 장치다 — 빈 생성자에서 한 번.
   - `ponytail:` 주석 셋(클라이언트 끊김·느린 본문·POSIX)은 따라 옮기고, 느린 본문 줄은 해석 8 로 고친다.
6. **썸네일**(BQ3, 스펙 6.5)
   - `Photo` 안에서 본문용 결과 `dst`(긴 변 ≤ 1920, EXIF 방향 반영 뒤)를 한 번 더 줄인다. 원본을 다시 읽지 않는다.
   - 긴 변 ≤ 480(`Photo.THUMB_EDGE`). 결과가 480 이하면 같은 크기로 다시 인코딩한다. 짧은 변은 1 이상이다.
   - 형식은 본문용과 같다(JPEG → JPEG 0.85, PNG → PNG 알파 유지). `thumb_mime` = `mime_type`. 메타데이터 없이 쓴다(같은 `write`).
   - 줄이기는 한 번의 이중선형이다. `ponytail:` 4배 축소라 잔무늬가 생길 수 있다 — 화질이 모자라면 반씩 두 번.
   - 필요량 식(`Photo.need`)은 바꾸지 않는다. 썸네일 버퍼는 최대 480 × 480 × 4 = 921,600 바이트로 SLACK 8 MiB 안이다(`ponytail:` 한 줄, R2-10 대로 Phase 끝 측정에서 본다). 그래서 `PhotoTest` 의 필요량 정확한 값(23,641,808 등)과 55.5 MB 관문 시험이 바뀌지 않는다.
   - 파일: 같은 폴더의 임시 둘(`.up-*.tmp`, 0600) → 본문용 `media/YYYY/MM/<uuid>`, 썸네일 `…/<uuid>-thumb`(원문 30) 원자 이동 → `INSERT … thumb_mime`. INSERT 가 실패하면 두 파일을 지운다(고아 파일이 고아 행보다 낫다). `finally` 가 임시 둘을 지우고 자리를 놓는다.
7. **썸네일 서빙** `GET /api/media/{id}/thumb`(스펙 6.3)
   - `SELECT stored_path, thumb_mime FROM media WHERE id = ? AND thumb_mime IS NOT NULL` → 파일 `stored_path + "-thumb"`. `normalize`·`startsWith(uploadDir)` 겹을 그대로 둔다.
   - 헤더는 본 사진과 같다: `Content-Type` = `thumb_mime`, `Content-Disposition: inline`, `Cross-Origin-Resource-Policy: same-origin`, 체인 기본(`nosniff`·CSP·`X-Frame-Options`·`Cache-Control: no-store` — Q22). 세션을 읽지 않는다.
   - 없는 id·UUID 아님(기존 `ApiErrors` 404)·옛 사진·파일 없음은 404 다. 옛 행은 그 이름의 파일이 디스크에 있어도 404 다(`thumb_mime` 이 판정).
8. **Ruling 후보 — 사진 본문 읽기 시한**(스펙에 없다, BQ8 의 목적)
   - 1-C3 은 자리를 잡은 뒤 본문을 읽는다(원본을 디스크에 두지 않으려고 — 1-C3 4.1). 그래서 본문을 조금씩 보내는 요청 하나가 자리를 쥐면 다른 모든 사진 올리기가 503 이다. 1-C3 은 이것을 「`page.update` 편집자만 닿는다」로 받아들였다(`ponytail:`).
   - 2-E1 부터 공개 게시판의 아무 회원이 닿는다. BQ8 이 한도를 둔 이유가 「회원 하나가 자리를 붙잡아 A-310 까지 503」인데, 느린 요청 **하나**는 시간당 한도로 막지 못한다.
   - 그래서 `PhotoStore` 가 자리 안의 본문 읽기에 전체 시한 `ondolithj.media.read-limit`(기본 60s)을 둔다. 읽을 때마다 시한을 보고, 넘으면 408 「사진을 받는 데 시간이 너무 걸립니다. 다시 시도하세요」다. 413(10 MiB 초과)은 그대로다.
   - 상한은 「시한 + 소켓 읽기 대기 한 번」이다. 아무것도 보내지 않는 연결은 Tomcat 읽기 시한에서 끊긴다(값은 **추정** — 구현 때 확인해 결과 절에 적는다).
   - 대가: 60초 안에 10 MiB 를 못 보내는 느린 망(약 1.4 Mbps 미만)의 큰 사진은 408 이다. A-310 에도 같다.
   - 되돌리는 비용: 읽기 고리를 `readAllBytes()` 로, 설정 키 하나를 지운다.
9. **사진 공개 범위 「주소를 아는 누구나」를 고정한다**(사용자 승인 결정 — 1-C 「사진 공개 범위」, 원문 GAP-33, 스펙 11절)
   - 시험: `BoardMediaApiTest` 「GAP_33_…」. 비공개 게시판 비밀글 본문의 사진과 썸네일은 익명도 주소로 200 이다. 같은 익명에게 그 글은 404 이고, 목록에 그 글(과 표지)이 없다. 시험 주석에 「이 시험이 바뀌면 사용자 결정이 바뀐 것이다」를 적는다.
   - 문서: P-214·썸네일 OpenAPI 설명에 「uuid 를 아는 누구에게나 — 비밀글·비공개 게시판의 사진도」를 적는다. 결정 문서 결과 절, 부록 B P-213 정정(해석 23).
   - 표시: 해석 18 의 안내 한 줄.
10. **고아 정리·총량을 두지 않는다**
    - 스펙 11절 「저장하지 않고 떠난 글의 사진은 정리하지 않는다」, 1-C3 결정 4.8, 원문 30 「지우는 경로는 디스크가 문제가 될 때」. 정리 스케줄러가 없다.
    - 사진에는 `post_id` 가 없어 글당 개수 상한이 없다. 한 요청에 한 장(1-C3), 계정당 시간당 60(해석 4), 남은 디스크 `min-free` 503 이 막는다.
    - `ponytail:` 계정별 누적 총량이 없다 — 회원 하나가 시간당 60장 × 장당 최대 수 MB 를 쌓을 수 있다. 디스크가 문제가 되면 고아 정리와 함께 넣는다. 결과 절 「최종 검토에 넘길 것」에 적는다.
11. **요청 크기 예외**(스펙 6.5, P2E-4)
    - `RequestSizeLimit.BOARD_MEDIA` = `Pattern.compile("/api/boards/[a-z0-9][a-z0-9-]{0,63}/media")` 이다. `limit()` 은 POST ∧ 원본 `getRequestURI()` 가 `MEDIA_PATH` 와 같거나 `BOARD_MEDIA.matcher(uri).matches()` 일 때만 10 MiB 다.
    - 끝 `/`·`;x`·`//`·대문자·퍼센트 인코딩·65자 슬러그·GET 은 1 MiB 다(fail-closed).
    - 큰 상한은 익명에게도 걸린다. 그래서 처리기는 권한을 본 뒤에만 본문을 읽는다(해석 3).
12. **표지 저장**(스펙 6.5, P2E-3)
    - `checked()` 가 정화한 HTML 을 한 번 파싱한 문서에서 평문(`text()`)과 첫 `img` 를 함께 읽는다. 정화가 `RichText.MEDIA` 꼴 밖의 `img` 를 지우므로, 첫 `img` 의 `src` 꼬리가 uuid 다.
    - 첫 `img` 만 본다. 그 media 행이 없으면 NULL 이고 뒤의 사진으로 넘어가지 않는다(스펙 「첫 `img[src]` 가 … 그 media 행이 있을 때만」).
    - SQL: INSERT·UPDATE 의 값 `(SELECT m.id FROM media m WHERE m.id = CAST(? AS uuid))`. FK 23503 이 나지 않는다. UPDATE 는 늘 다시 정한다(본문이 늘 오므로).
    - 올린 사람을 보지 않는다 — 남의 사진 주소를 본문에 넣는 것과 같다(사진은 주소를 아는 누구나).
13. **목록 `cover` 는 늘 있다**(스펙 6.3 「갤러리면 + `cover`」)
    - 값은 `list_style` 과 무관하게 「표지가 있고 그 media 에 썸네일이 있으면 `/api/media/<id>/thumb`, 아니면 null」이다. 화면이 갤러리일 때만 쓴다. 게시판마다 응답 모양이 갈리지 않고, `bd` CTE 에 칸을 더하지 않는다.
    - 바깥 SELECT 의 `LEFT JOIN media m ON m.id = p.cover_media_id` 라 표지는 그 글 행과 같은 술어를 따른다. 읽을 수 없는 비밀글·숨긴 글은 행째 없다(BQ2 (라)).
    - 읽을 수 있는 사람(작성자·`post.read_secret`)의 비밀글은 표지가 보인다 — BQ2 (라) 「보통 글처럼」. 원문 P-203 「비밀글은 사진 없이」와 다르다(원문은 못 읽는 사람에게도 제목을 보였다).
    - 되돌리는 비용: 「갤러리면」으로 좁히려면 `bd` 에 `list_style` 칸과 CASE 하나.
14. **A-305 `list_style`**(2-D 해석 16 과 같은 규칙)
    - 만들기의 null 은 `list`, 수정의 null 은 그대로(`COALESCE(?, o.list_style)`)다. 그 밖의 값(`""`·`"grid"`·`"LIST"`)은 422 `errors.list_style` 이다.
    - 허용 목록은 `BoardsController.LIST_STYLES = Set.of("list", "gallery")` 이고, DB CHECK 와 같다.
    - 바뀌면 summary 칸 이름에 `list_style` 을 더한다(순서 `name,slug,skin,per_page,allow_secret,allow_comments,list_style`).
15. **시험 표 — 갤러리 표지 열**(스펙 1.6, P2E-5)
    - 고정 글마다 서로 다른 media 행 하나를 SQL 로 넣는다: `stored_path` 꼴만 맞추고(파일 없음) `thumb_mime 'image/jpeg'`. `posts.cover_media_id` 로 잇고 `COVERS: Map<Board, Map<Post, UUID>>` 에 둔다.
    - 단언은 목록 열과 같은 칸이다. 200 항목마다 `cover` 가 정확히 `/api/media/<COVERS[b][p]>/thumb` 다. `Expect.publicPost` 가 거짓인 글의 COVERS id 는 응답 몸 어디에도 없다.
    - 기대값은 판정 함수와 고정 id 글자로 만든다 — 구현의 SQL 을 부르지 않는다.
16. **질의 수**(P2E-6, 2-D 가 넘긴 단언 넷 + 하나)
    - 목록 한 쪽의 증분: `%bd AS MATERIALIZED%` 3, `%bd AS MATERIALIZED%board_fields%` 1, `%bd AS MATERIALIZED%FROM comments%` 1, `%bd AS MATERIALIZED%JOIN media%` 1.
    - 글 1개·30개(모두 표지 있음), 익명·로그인 둘. 로그인은 `ActorQuery` 1 이 더해진다.
17. **편집기 올리기 prop**(스펙 6.5 「편집기」, S-22)
    - `RichEditor` 의 `canUpload` 를 `upload?: PhotoUpload` 로 바꾼다. `PhotoUpload = (file: File) => Promise<{ data?: { url?: string }; error?: unknown; response: Response }>` — openapi-fetch 결과 그대로다.
    - 스펙의 `Promise<{url} | {error: string}>` 과 다르다. 401 「로그인」 링크·413 문구·서버 `detail` 처리를 `RichEditor` 한 곳에 두고, 두 호출처를 한 줄로 두려는 것이다.
    - 요청 모양 세 줄(`body`·`bodySerializer`·`Content-Type`)은 두 호출처에 각각 적는다. **`RichEditor.tsx` 에서 값을 꺼내 공용으로 두지 않는다** — `PageEditPage` 는 `RichEditor` 를 `lazy(() => import(…))` 로만 부른다. 같은 모듈에서 값을 하나라도 정적으로 가져오면 Tiptap 전체가 `AdminGate` chunk 로 들어온다(1-D3 Task 16 교훈, 결정 문서 1666행). 2-D 의 `AdminGate` 81.01 kB + `RichEditor` 418.85 kB 는 499.86 kB 라 「larger than 500 kB」 경고 없이 회귀할 수 있다. `PhotoUpload` 는 `import type` 이라 괜찮다.
    - `RichEditor.tsx` 에는 API 경로 글자가 하나도 없다.
    - `upload` 가 없으면 사진 단추·파일 칸·대체 글 칸이 없다(1-C3 그대로).
    - 되돌리는 비용: prop 형 하나와 호출처 둘.
18. **공개 쓰기 화면의 사진 단추와 안내**
    - 「사진」 단추는 `board.can.write` 가 참일 때다(새 글·수정 모두). 수정 화면에서 쓰기 권한을 잃은 작성자에게는 없다(P-214 가 404 일 테니).
    - **Ruling 후보 — 공개 범위 안내 한 줄**: 편집기 아래 「올린 사진은 주소를 아는 누구나 볼 수 있습니다. 비밀글·비공개 게시판에 넣어도 같습니다」(`text-sm`). 사진 단추가 있을 때만 보인다. 되돌리는 비용: 한 줄.
19. **Ruling 후보 — 갤러리 카드**(스펙 6.6)
    - `list_style === "gallery"` 면 `<ul aria-label="글 목록">` 가 `grid grid-cols-2 gap-4 sm:grid-cols-3` 이다. 표 머리 줄은 없다.
    - 카드(`li.min-w-0`)는 링크 하나 = 썸네일 + 제목이다. 그 아래 공지·비밀글·「댓글 N」·목록 표시 필드·글쓴이·날짜를 목록과 같은 글자로 둔다.
    - 썸네일 `<img src={cover} alt="" loading="lazy" className="aspect-[4/3] w-full object-cover">`. 표지가 없으면 같은 틀의 `aria-hidden` 빈 칸이다(그림 없는 카드).
    - **`alt` 는 빈 값이다**(스펙 6.6 은 「`alt` 는 제목」). 같은 링크 안에 제목 글자가 있어, `alt` 를 제목으로 두면 화면 낭독기가 제목을 두 번 읽는다(WCAG H2). 되돌리는 비용: 속성 하나.
    - 정렬·쪽 이동·「전체 N건」·「글쓰기」는 목록과 같다.
20. **Ruling 후보 — A-305 「목록 모양」**
    - `<select id="list_style">` 라벨 「목록 모양」, 「목록」(`list`)·「갤러리」(`gallery`)다. 새 게시판의 기본은 「목록」이다.
    - 읽기 전용 `dl` 에 「목록 모양 목록/갤러리」 줄을 둔다.
21. **공개 묶음**(2-B 교훈, 기준 `index` 2-D 314.64 kB)
    - `BoardListPage` 는 `index` 에 정적으로 있다. 갤러리 분기는 작은 JSX 라 lazy 로 떼지 않는다. 증분이 +15 kB 를 넘으면 sourcemap 으로 나눠 적는다.
    - 사진 올리기 코드는 `RichEditor` chunk(lazy)와 `PostEditPage` chunk(lazy)에만 있다.
    - 320px 줄바꿈은 클래스 단언(`grid-cols-2`·`min-w-0`·`[overflow-wrap:anywhere]`)과 E2E 하나로 본다.
22. **E2E 는 새 spec 하나다**(`e2e/gallery.spec.ts`, P2E-7)
    - 게시판은 `adminPost` 로(`list_style: "gallery"`, 공개 프리셋), 회원은 SQL 로(2-B 해석 27 꼴) 만든다.
    - 사진은 화면에서 올린다(캔버스 JPEG + `setFiles`). 저장 뒤 목록 카드의 `img` 가 `/thumb` 를 받는지 본다.
23. **문서 정정**(Task 7)
    - 2-D 최종 검토 M-1: 스펙 5.4 「남는 길은 하나다」를 사실로 고친다. 교착 경로는 둘이다 — ① 글 삭제 CASCADE ② 본인 댓글 삭제(`DELETE_OWN`)의 NO ACTION 검사와 A-308 `LOCK`(답글 id < 부모 id 일 때). 앞 40P01 처리기가 없어 끊긴 쪽은 500 이다. 10절 R2-27 에도 ②를 한 줄 더한다.
    - **P2D-2 의 「처리 함수 직접 호출」은 이미 고쳐져 있다(확인)** — 스펙 626행이 「시험 전용 `BEFORE DELETE` 트리거 … 2-D 에서 「처리 함수 직접 호출」을 바꿈」이고, 결정 문서 4224행이 「고쳤다」고 적었다. 다시 고치지 않는다. 남은 「직접 호출」(P2E-12)은 2-E2 몫이다.
    - 부록 B P-213 「파일은 API 가 권한 검사 후 내려줌」은 사용자 결정(「주소를 아는 누구나」)과 반대다 — 고친다.
24. **공용 자리 시험의 「기다린다」**(P2E-1): 시험 문맥은 `ondolithj.media.wait=PT0S`(1-C3 시험과 같다)라 기다리지 않고 바로 503 이다. A-310 이 쥔 자리에서 P-214 가 503 「잠시 뒤 다시 시도하세요」이면 자리가 하나임을 보인 것이다. 기본값 10s 의 기다림은 1-C3 이 이미 본다.

## 스펙·결정의 자리 가정 정정(코드에서 확인)

| 가정 | 실제 | 이 계획 |
|---|---|---|
| 「1-C3 미디어 코드 `media/`」 | 패키지가 없다. `admin/MediaUploadController`·`ops/MediaController`·`shared/Photo`·`shared/RequestSizeLimit` | 해석 5 |
| 6.3 P-214 `@BoardScope(POST_WRITE)` | 1.5 규칙은 질의가 보는 키 전부 | 해석 2 |
| 1.10 「`hourlyLimiter` 의 키」 | 키 상한을 가입·재설정과 함께 센다(S-10 의 위험) | 해석 4 |
| 1.10 순서 503 → 415 | A-310 은 415 → 503 | 해석 3 |
| 6.3 「갤러리면 + `cover`」 | 칸이 게시판마다 갈린다 | 해석 13 |
| 6.5 `upload` 반환 `{url} \| {error}` | 401 로그인 링크·413 문구가 호출처로 흩어진다 | 해석 17 |
| 6.6 「`alt` 는 제목」 | 링크 안 제목과 겹친다 | 해석 19 |
| 1-C3 「느린 본문은 편집자만」 | 2-E1 부터 회원이 닿는다 | 해석 8 |
| `MediaApiTest` 「thumb 는 404」 | 매핑이 생긴다 | 해석 1·7 |
| 2-D M-1·P2D-2 정정 요청 | P2D-2 는 이미 정정됨 | 해석 23 |
| 부록 B P-213 「권한 검사 후」 | 결정은 「주소를 아는 누구나」 | 해석 23 |

## Review Focus

스펙이 함의하지만 완료 기준 시험이 직접 다루지 않는 다섯이다. 각 시험은 소유 Task 에 넣었다.

1. **수정 저장이 표지를 따라 바꾼다.** 첫 사진을 바꾸거나 사진을 모두 지운 글의 카드가 옛 사진을 계속 보이면 안 된다.
   - → Task 4 「수정에서_첫_사진을_바꾸면_표지가_바뀌고_사진을_모두_지우면_null」
2. **아주 작거나 길쭉한 사진의 썸네일**: 300×200 은 늘리지 않고, 4000×5 같은 그림도 짧은 변이 0 이 되지 않는다(0 이면 `BufferedImage` 예외 → 422 로 정상 사진이 거부된다).
   - → Task 2 「작은_사진의_썸네일은_같은_크기이고_길쭉한_사진도_짧은_변이_1_이상」
3. **썸네일 없는 옛 사진**(1-C3 때 올린 A-310 사진)을 첫 사진으로 쓴 글은 그림 없는 카드다 — 깨진 그림이 아니다.
   - → Task 4 「P2E_3_…」의 옛 사진 갈래(`cover` null), Task 6 「갤러리는_카드_격자이고…표지가_없으면_그림이_없다」
4. **갤러리의 공백 없는 긴 제목·이름이 320px 에서 넘친다.**
   - → Task 6 「갤러리_카드는_좁은_화면에서_줄바꿈된다」, Task 7 E2E 의 320px 단언
5. **올리는 중 세션이 끝난다(P-214 401).** 로그인 링크 알림이 보이고 쓰던 글이 남아야 한다(1-C3 은 A-310 경로만 봤다).
   - → Task 5 「P214_올리기가_401_이면_로그인_링크_알림이고_본문이_남는다」

---

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리**
  - `git status` 가 깨끗하다.
  - `git branch --show-current` 는 `feat/phase2e1-gallery` 다(main `6a9e5b1` 에서 갈라짐, 이 계획 커밋 위). rebase·reset 하지 않는다.
- [ ] **Step 2: 번호·의존성**
  - `ls src/back/src/main/resources/db/migration` 의 마지막이 `V16__comments.sql` 이다.
  - `git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 가 이 PR 동안 비어 있어야 한다.
- [ ] **Step 3: 기준선 빌드**
  - `cd src/front && nice -n 19 npm run build` 의 `index-*.js`·`AdminGate-*.js`·`RichEditor-*.js`·`PostEditPage-*.js` kB 와 「larger than 500 kB」 줄 수를 스크래치에 적는다.
  - `grep -l '/api/admin/pages/media' dist/assets/*.js` 의 파일 이름을 적는다(`RichEditor` chunk 하나일 것 — 2-B 해석 18).
  - `dist/` 는 지운다.

---

## 백엔드 — 묶음 A(Task 1~4)

### Task 1: V17·목록 모양 — 마이그레이션, A-305 `list_style`, 정의 API `list_style` (스펙 6.2, 6.3 정의·A-305, 해석 1·14)

**Files:**
- Create: `src/back/src/main/resources/db/migration/V17__gallery.sql`
- Modify: `board/BoardsController.java`, `board/BoardController.java`
- 시험(Modify): `MigrationTest`, `admin/SystemApiTest`, `board/BoardsApiTest`, `board/PostsApiTest`, `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Produces
  - V17: 스펙 6.2 의 네 문장 그대로. 머리 주석 셋 — `thumb_mime` NULL 은 썸네일 없는 옛 사진, 썸네일 파일은 `stored_path` 옆 `-thumb`(원문 30), `cover_media_id` 는 글 저장 때 정하고 사진이 지워지면 NULL.
  - `BoardsController`
    - `static final Set<String> LIST_STYLES = Set.of("list", "gallery")`
    - `BoardDetail(…, boolean allowComments, String listStyle, long postCount)`
    - `CreateBoard`·`BoardInput` 끝에 `String listStyle`
    - INSERT 는 null 이면 `'list'`, UPDATE 는 `list_style = COALESCE(?, o.list_style)` 이고 RETURNING 에 옛 값을 싣는다(`allow_comments` 꼴)
  - `BoardController.PublicBoard(slug, name, skin, perPage, allowSecret, allowComments, String listStyle, fields, can)` — `BOARD` 에 `b.list_style`

- [ ] **Step 1: 실패하는 시험**
  - `MigrationTest`
    - :77·:274 에 `"17"`, `SystemApiTest:61` 에 `"17"`
    - 「V17_목록_모양과_썸네일_형식은_CHECK_이고_표지는_사진을_지우면_NULL_이며_옛_사진은_썸네일이_없다」
      - 게시판 `list_style` 기본값 `list`, `'grid'` → SQLState `23514`
      - media `thumb_mime 'image/gif'` → `23514`. V17 전 꼴로 넣은 행(칸 없이 INSERT)은 `thumb_mime` NULL
      - 글 `cover_media_id` 에 없는 uuid → `23503`. 표지 media 를 DELETE 하면 글의 `cover_media_id` NULL, 글은 그대로
      - `pg_indexes` 에 `posts_cover_media_id_idx`
  - `BoardsApiTest`
    - :378 상세 칸에 `list_style`(`allow_comments` 뒤)
    - 「목록_모양은_만들기에서_기본_list_이고_수정에서_빠지면_그대로_바뀌면_요약에_list_style_밖의_값은_422」 — `""`·`"grid"`·`"LIST"` 는 만들기·수정 모두 422 `errors.list_style` 「사용할 수 없는 목록 모양입니다」이고 행이 그대로다
  - `PostsApiTest`
    - :602 정의 칸 `"slug", "name", "skin", "per_page", "allow_secret", "allow_comments", "list_style", "fields", "can"`
    - 「정의_API_의_list_style_은_게시판_값이다」 — SQL 로 `gallery` 게시판
  - `OpenApiFileTest`: `PublicBoard`·`BoardDetail`·`CreateBoard`·`BoardInput` 칸에 `list_style`
- [ ] **Step 2: Red** — `-Dtest='MigrationTest,SystemApiTest,BoardsApiTest,PostsApiTest'`. Expected: 판 17 없음·칸 없음.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `OpenApiFileTest,BoardReadMatrixTest`(정의 API 열이 그대로 지난다), `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩, 되돌린다)
  - `LIST_STYLES` 검사 빼기 → 422 시험이 500(DB CHECK)으로 Red
  - 수정의 `COALESCE` 빼기 → 「…빠지면_그대로…」 Red
- [ ] **Step 5: 커밋** `갤러리 1: V17(list_style·thumb_mime·cover_media_id), A-305 목록 모양, 정의 API list_style`

### Task 2: 썸네일·공용 처리 자리 — `Photo` 480px, `PhotoStore`, A-310 전환, `GET /api/media/{id}/thumb` (스펙 6.5 사진 처리 자리·썸네일, P2E-1 의 A-310 부분, 해석 5·6·7, Review Focus 2)

**Files:**
- Create: `src/back/src/main/java/dev/ondolithj/shared/PhotoStore.java`
- Modify: `shared/Photo.java`, `admin/MediaUploadController.java`(얇게), `ops/MediaController.java`(처리기 하나)
- 시험(Modify): `shared/PhotoTest.java`, `shared/PhotoHeapChild.java`, `admin/MediaApiTest.java`, `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: V17 `media.thumb_mime`(Task 1)
- Produces
  - `Photo`
    - `static final int THUMB_EDGE = 480`
    - `public static Result process(byte[] in, String declared, LongSupplier available, Path out, Path thumbOut)` — `Ok` 는 그대로(본문용 형식·크기·바이트). 썸네일은 해석 6.
  - `PhotoStore`(`@Component public final class`)
    - `public record MediaCreated(UUID id, String url)`
    - `public MediaCreated store(String type, InputStream body, UUID uploaderId) throws IOException, InterruptedException` — 거절은 `Refused`
    - 필드 `slot`(`new Semaphore(1, true)`) — 시험이 리플렉션으로 읽는다
    - 생성자: `JdbcClient`, `ondolithj.upload-dir`, `ondolithj.media.min-free`(1 GiB), `ondolithj.media.wait`(10s) — 1-C3 값 그대로
  - `MediaUploadController(PhotoStore photos)` — `upload` 는 `photos.store(type, body, actor.id())` 를 201 로 돌려준다
  - `MediaController.thumb(@PathVariable UUID id): ResponseEntity<Resource>` — `@PublicApi @GetMapping("/api/media/{id}/thumb")`, 해석 7

- [ ] **Step 1: 실패하는 시험**
  - `PhotoTest`·`PhotoHeapChild`(`process` 를 부르는 곳마다 썸네일 임시 경로를 넘긴다. 기존 단언은 그대로)
    - 「썸네일은_결과에서_긴_변_480_이고_형식과_방향이_같고_메타데이터가_없다」
      - 4000×3000 JPEG → 썸네일 480×360 JPEG, APP1·COM 표지 없음
      - EXIF 방향 6 인 4000×3000 → 썸네일 360×480(본문용과 같은 방향)
      - 알파 있는 PNG → 썸네일 PNG, 투명 화소가 남는다
    - Review Focus 2 「작은_사진의_썸네일은_같은_크기이고_길쭉한_사진도_짧은_변이_1_이상」 — 300×200 → 300×200, 4000×5 → 짧은 변 ≥ 1
    - 「거부되면_썸네일_파일에_쓰지_않는다」 — MISMATCH·PIXELS 입력에서 `thumbOut` 크기 0
  - `MediaApiTest`
    - 「A310_도_썸네일을_만들어_thumb_mime_과_0600_파일을_남긴다」 — 편집자 4000×3000 JPEG → 행 `thumb_mime = 'image/jpeg'`, 파일 `<stored_path>-thumb` 이 `rw-------`, ImageIO 로 읽으면 480×360, 달 폴더에 `.up-` 파일 없음
    - 「썸네일_서빙은_200_이고_헤더가_본_사진과_같다」 — JPEG·PNG 각각 `Content-Type`·`Content-Length`·`inline`·CORP·`nosniff`·CSP(`SecurityConfig.API_CSP`)·`X-Frame-Options`·`Cache-Control` = `CACHE`, 바이트가 파일과 같다, 익명 응답에 `SESSION=` 쿠키 없음
    - 기존 「없는_id_UUID_아님_thumb_는_404」 → 「썸네일은_없는_id_UUID_아님_옛_사진_파일_없음이면_404」
      - 없는 id·`x` → 404(몸 「사진을 찾을 수 없습니다」·「찾을 수 없습니다」)
      - SQL 로 넣은 옛 행(`thumb_mime` NULL)은 `<stored_path>-thumb` 파일을 심어 두어도 404
      - 새 행의 `-thumb` 파일을 지우면 404
    - 기존 「바쁘면_503…」 의 리플렉션 대상을 `f.ctx.getBean(PhotoStore.class)` 의 `slot` 으로
  - `OpenApiFileTest`: 경로 목록에 `/api/media/{id}/thumb`. A-310 201 `$ref` 는 `MediaCreated` 그대로(:471·:476)
- [ ] **Step 2: Red** — `-Dtest='PhotoTest,MediaApiTest'`. Expected: `process` 인자 수 컴파일 실패, 그 뒤 thumb 404·`thumb_mime` NULL.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `PhotoHeapTest,RequestSizeLimitTest,OpenApiFileTest`, `gen:api`·`typecheck`. Expected: 실패 0. `PhotoTest` 의 필요량 정확한 값이 바뀌지 않는다(해석 6).
  - `PhotoHeapTest`(`-Xmx64m` 자식, 「가용량이_필요량_5_4_바로_위여도_처리된다」)가 썸네일 버퍼 때문에 실패하면 해석 6 의 대안으로 간다 — 멈추지 않는다. `process` 가 `need(…)` 의 결과 화소에 썸네일 화소를 더하고(4000×3000 이면 +480×360×4 = +691,200), `PhotoTest` 「관문의_필수_넷…」·「경계는…」의 기대값을 새 정확한 값으로 고친다. 고른 쪽을 결과 절에 적는다.
- [ ] **Step 4: 변이**(하나씩)
  - 썸네일 긴 변 상한 빼기(결과 그대로 쓰기) → 480 시험 Red
  - 썸네일 짧은 변의 `max(1, …)` 빼기 → Review Focus 2 Red
  - INSERT 에서 `thumb_mime` 빼기 → 「A310_도…」 Red
  - 서빙 SQL 의 `thumb_mime IS NOT NULL` 빼기 → 옛 행 심은 파일 시험 Red
  - 서빙의 `startsWith(uploadDir)` 빼기는 CHECK 가 막아 Red 가 없다 — 사실만 적는다(1-C3 과 같은 겹)
  - `PhotoStore` 생성자에서 `ImageIO.setUseCache(false)` 빼기 → 기존 임시 폴더 시험(`PhotoTest` 「원본이_임시_폴더에_닿지_않는다」·`MediaApiTest` `tmpFiles`)의 결과를 적는다. Red 가 없으면 그 사실을 적고 넘어간다
- [ ] **Step 5: 커밋** `갤러리 2: 480px 썸네일(Photo, 결과에서 한 벌 더), 공용 처리 자리 PhotoStore, A-310 썸네일 저장, GET /api/media/{id}/thumb`

### Task 3: P-214 회원 사진 올리기 — 권한·순서·한도·요청 크기·읽기 시한·공개 범위 (스펙 6.3 P-214, 6.5 요청 크기·P-214, 1.10, P2E-1·2·4, 해석 2·3·4·8·9·11·24)

**Files:**
- Modify
  - `board/PostsController.java` — 처리기 `photo`, 생성자에 `PhotoStore`·`uploadLimiter`·`RateLimitProperties`
  - `shared/PhotoStore.java` — 읽기 시한(해석 8)
  - `shared/RequestSizeLimit.java` — `BOARD_MEDIA`
  - `auth/AuthConfig.java` — `uploadLimiter` 빈, `auth/RateLimitProperties.java` — `uploadPerHour`
  - `admin/MediaUploadController.java` — OpenAPI 408 줄
- 시험
  - Create `board/BoardMediaApiTest.java`
  - Modify `shared/RequestSizeLimitTest.java`, `board/BoardReadMatrixTest.java`(`WRITE_PATHS`), `auth/RateLimiterTest.java:104`, `admin/MediaApiTest.java`(도우미 public), `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: `PhotoStore.store`·`MediaCreated`·`slot`(Task 2), `PostsController.WRITABLE`, `BoardController.badSlug`·`NOT_FOUND`, `Unverified.blocks`·`MESSAGE`, `ApiErrors.tooMany`
- Produces
  - `RateLimitProperties` 끝에 `@DefaultValue("60") int uploadPerHour`
  - `AuthConfig.uploadLimiter()` — 해석 4
  - `RequestSizeLimit.BOARD_MEDIA`·`limit()` — 해석 11
  - `PhotoStore` 생성자에 `@Value("${ondolithj.media.read-limit:60s}") Duration readLimit`. 본문은 자리 안에서 읽을 때마다 시한을 보며 읽는다(초과 408, 10 MiB 초과 413 그대로)
  - `PostsController.photo(@PathVariable String slug, @RequestHeader(value = "Content-Type", required = false) String type, InputStream body, @AuthenticationPrincipal Actor actor): ResponseEntity<?>`
    - `@SignedIn @BoardScope({POST_READ, POST_WRITE}) @PostMapping("/api/boards/{slug}/media")`
    - 반환형은 `ResponseEntity<?>` 다(429 가 `ApiErrors.tooMany` — `SignupController` 꼴). 201 스키마는 `@ApiResponse` 로 `PhotoStore.MediaCreated` 를 단다. requestBody 주석은 A-310 꼴(`image/jpeg`·`image/png` binary)
    - `consumes` 를 쓰지 않는다 — 쓰면 415 가 권한보다 앞이 된다(1-C3 2.3)
  - `BoardReadMatrixTest.WRITE_PATHS` 에 `"POST /api/boards/{slug}/media", "BoardMediaApiTest"`

- [ ] **Step 1: 실패하는 시험** — `BoardMediaApiTest`(문맥 `start(false, "--ondolithj.media.wait=PT0S")`, 게시판은 SQL 로 `PostsApiTest.PUBLIC` 꼴 프리셋 행, 인증 필수 켜기·끄기는 `PostsApiTest` 「P2B_6_…」 꼴)
  - 「P2E_1_회원이_쓸_수_있는_게시판에_올리면_201_이고_행_파일_썸네일이_있으며_작업_로그가_없다」 — `uploader_id` = 회원, `url` = `/api/media/<id>`, 본문용·썸네일 파일 0600, `operation_logs` 증분 0
  - 「P2E_1_쓸_수_없는_없는_형식이_틀린_게시판은_같은_404_이고_미인증은_403_익명은_401」
    - 읽기만 되는 게시판(SQL: `post.read` 만)·부여 없는 게시판·없는 슬러그·`MX`(대문자) → 몸이 같은 404 「게시판을 찾을 수 없습니다」(`instance` 를 뺀다)
    - **미인증 계정이어도 쓸 수 없는 게시판은 404**(존재가 관문보다 앞), 쓸 수 있는 게시판이면 403 `Unverified.MESSAGE`
    - 익명 401
    - 모두 `media` 행·파일 증분 0
  - 「권한이_먼저_본문을_보내지_않아도_5초_안에_401_404_403_이고_CSRF_없으면_403」 — `headersOnly`(`Content-Type: image/jpeg`, `Content-Length: 10485760`, 본문 없음). 읽었다면 -1
  - 「P2E_1_A310_이_자리를_쥔_동안_P214_는_503_이고_A310_은_마저_201」 — `MediaApiTest` 「바쁘면_503…」 꼴, 자리는 `PhotoStore.slot`(해석 24)
  - 「P2E_2_61번째_올리기는_429_이고_다른_회원은_201_이며_A310_은_세지도_막히지도_않는다」
    - 편집자 역할도 가진 회원 R: A-310 1장 201 → P-214 60장 모두 201(작은 PNG) → 61번째를 `text/plain` 으로 보내면 415 가 아니라 429 + `Retry-After`(해석 4 Ruling 후보 — 한도가 형식 검사보다 앞) → 헤더만 보낸 요청도 5초 안에 429 → A-310 201
    - 다른 회원은 같은 때 201
  - 「올리기_제한기는_가입_재설정의_hourlyLimiter_와_다른_인스턴스」 — `getBean("uploadLimiter")` 가 `hourlyLimiter`·`rateLimiter` 와 다르고, `PostsController` 에 주입된 것과 같다(`PostsApiTest:1575` 꼴)
  - 「형식_위장과_폴리글랏은_1C3_검증으로_막히고_다시_인코딩된다」
    - `image/png` + JPEG 바이트 → 422 「사진 형식이 맞지 않습니다」
    - HTML 바이트(`<html><script>…`)를 `image/jpeg` 로, SVG 바이트를 `image/png` 로 → 422 「사진을 읽을 수 없습니다」
    - `image/gif`·`image/jpeg; charset=utf-8` → 415
    - 위 넷은 행·파일 증분 0
    - JPEG 의 COM 표지에 `<html><script>alert(1)</script>` 를 넣고 EOI 뒤에도 같은 글자를 붙인 폴리글랏 → 201. 저장된 본문용·썸네일 바이트에 `<script`·`<html` 이 없다. 서빙 `Content-Type: image/jpeg`·`nosniff`
  - 「GAP_33_비공개_게시판_비밀글_본문의_사진과_썸네일은_익명도_주소로_200_이고_그_글은_404」(해석 9)
    - SQL 비공개 프리셋 게시판. 범위 `post.read`·`post.write`·`post.read_secret` 를 가진 회원이 P-214 로 올리고 그 사진으로 비밀글을 HTTP 로 쓴다
    - 익명: 글 404, 목록에 그 글 없음, `/api/media/<id>`·`/api/media/<id>/thumb` 200
  - 읽기 시한(해석 8, 별도 문맥 `--ondolithj.media.wait=PT0S --ondolithj.media.read-limit=PT1S`) 「본문을_조금씩_끝없이_보내는_회원은_시한_뒤_자리를_놓고_관리자_올리기는_201」
    - 회원이 200ms 마다 1바이트 보내는 스트림으로 P-214 를 띄운다
    - 3초 안에 `slot.availablePermits() == 1`
    - 그 요청의 결과는 201 이 아니다(408 이거나 연결 끊김 — 클라이언트가 아직 보내는 중이라 응답을 못 받을 수 있다)
    - 이어 편집자 A-310 201. `media` 행 증분은 편집자 것 1
  - `RequestSizeLimitTest` 「게시판_사진_경로의_정확한_꼴만_10MiB_이고_변형은_1MiB」(P2E-4)
    - `/api/boards/mx/media` + `Content-Length` 2 MiB 헤더만 → 필터를 지나 401·403
    - `…/media/`·`…/media;x`·`//api/boards/mx/media`·`/api/boards/MX/media`·`/api/boards/mx/MEDIA`·65자 슬러그·`GET /api/boards/mx/media` → 413
    - `/api/boards/mx%2Fy/media` 는 413 일 것이다(스펙 P2E-4). 다만 1-C3 은 `%2F` 를 실측하지 않았다(`..%2F` 는 400 이었고 어느 층이 막는지 가르지 않았다). Tomcat 이 인코딩된 `/` 를 필터 앞에서 400 으로 막으면, 한 번 돌려 나온 정확한 값(400)을 단언하고 결과 절·스펙 결과 줄에 적는다. 지킬 성질은 「10 MiB 로 받지 않고 처리기에 닿지 않는다」이고 400 도 그 성질이라 단언 완화가 아니다 — 멈추지 않는다
  - `BoardReadMatrixTest` `WRITE_PATHS` 한 줄(처리기가 없어 대조 시험 Red)
  - `OpenApiFileTest`: 경로 `/api/boards/{slug}/media`, 그 201 `$ref` = `MediaCreated`, requestBody 형 `image/jpeg`·`image/png`, 응답 코드 집합 `201·401·403·404·408·413·415·422·429·503`(A-310 :470 꼴). A-310 :470·:472 의 집합에 `408`
- [ ] **Step 2: Red** — `-Dtest='BoardMediaApiTest,RequestSizeLimitTest,BoardReadMatrixTest'`. Expected: 경로 없음(404·405)·10 MiB 가 413·대조 불일치.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `MediaApiTest,RateLimiterTest,RateLimitTest,LauncherTest,OpenApiFileTest`(WARN 은 {`post.moderate`} 그대로), `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩)
  - `WRITABLE` 대신 `canOn(POST_READ)` 만 → 읽기만 게시판 Red
  - 관문을 `WRITABLE` 앞으로 → 「미인증이어도 쓸 수 없는 게시판은 404」 Red
  - 관문 빼기 → 403 Red
  - 처리기 첫 줄에서 본문 읽기(`body.readAllBytes()`) → 5초 시험 Red
  - `hourlyLimiter` 주입 → 인스턴스 시험 Red
  - 키를 계정 없이 `"upload"` 로 → 「다른 회원은 201」 Red
  - 한도를 `PhotoStore` 안(415 뒤)으로 → 61번째 `text/plain` 이 415 로 Red
  - A-310 에도 한도 → 「A310_은…」 Red
  - `BOARD_MEDIA` 의 `matches()` → `find()`, `{0,63}` → `*`, `CASE_INSENSITIVE` → P2E-4 Red(각각)
  - 읽기 시한 검사 빼기 → 시한 시험 Red
  - 썸네일 서빙에 `@SignedIn` → GAP_33 Red
- [ ] **Step 5: 커밋** `갤러리 3: P-214 회원 사진 올리기(쓰기 술어 404→관문 403→한도 429→공용 자리), 전용 올리기 제한기, 게시판 사진 경로 10 MiB, 사진 읽기 시한, 공개 범위 고정 시험`

### Task 4: 표지와 목록 `cover` — 저장 때 표지, 목록 열, 시험 표 표지 열, 질의 수 (스펙 6.5 표지, 6.3 목록, P2E-3·5·6, 해석 12·13·15·16, Review Focus 1·3) + 백엔드 전체

**Files:**
- Modify: `board/PostsController.java`
- 시험(Modify): `board/PostsApiTest.java`, `board/BoardReadMatrixTest.java`, `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: V17 `posts.cover_media_id`·`media.thumb_mime`(Task 1)
- Produces
  - `Saved` 끝에 `UUID cover` — 해석 12
  - INSERT·UPDATE 의 `cover_media_id` = `(SELECT m.id FROM media m WHERE m.id = CAST(? AS uuid))`
  - `Sort.sql` 바깥: `LEFT JOIN media m ON m.id = p.cover_media_id`, `CASE WHEN m.thumb_mime IS NOT NULL THEN m.id END AS cover`
  - `PostItem` 끝에 `@Schema(nullable = true) String cover`(`/api/media/<uuid>/thumb` 또는 null). Task 6 이 쓴다
  - `BoardReadMatrixTest.COVERS`(해석 15)

- [ ] **Step 1: 실패하는 시험**
  - `PostsApiTest`
    - :219 목록 항목 칸 끝에 `cover`
    - 「P2E_3_표지는_정화된_본문의_첫_사진이고_없는_사진_썸네일_없는_옛_사진이면_cover_가_null」(사진 행은 SQL, 글은 HTTP)
      - `<img src="/api/media/A"><img src="/api/media/B">`(둘 다 썸네일 있음) → 목록 `cover` = `/api/media/A/thumb`, DB `cover_media_id` = A
      - 첫 img 가 없는 uuid, 둘째가 B → 201(23503 아님), `cover` null, `cover_media_id` NULL
      - 첫 img 가 옛 사진 O(`thumb_mime` NULL) → `cover` null, `cover_media_id` = O
      - 보낸 HTML 의 첫 img 가 `https://evil.example/x.png`, 둘째가 A → 정화가 앞을 지워 `cover` = A
      - 사진 없는 글 → null
    - Review Focus 1 「수정에서_첫_사진을_바꾸면_표지가_바뀌고_사진을_모두_지우면_null」
    - 「P2E_6_표지_열을_더해도_목록_질의_수가_같다_익명과_로그인_둘_다」 — 해석 16
  - `BoardReadMatrixTest`
    - `@BeforeAll` 에 고정 표지(해석 15)
    - 「갤러리_표지는_요청자_열_모두에서_목록과_같고_보이지_않는_글의_표지는_응답에_없다」(P2E-5)
  - `OpenApiFileTest`: `PostItem` 칸에 `cover`, `cover` 는 nullable
- [ ] **Step 2: Red** — `-Dtest='PostsApiTest,BoardReadMatrixTest'`. Expected: 칸 없음·`cover` 없음.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `OpenApiFileTest`, `gen:api`·`typecheck`. Expected: 실패 0. P2B_1·P2C_8·P2D_8 이 바뀌지 않고 지난다.
- [ ] **Step 4: 변이**(하나씩)
  - 표지를 정화 전 HTML(`in.bodyHtml()`)에서 고르기 → evil 갈래 Red
  - 존재 부질의 없이 uuid 를 그대로 넣기 → 없는 사진 갈래가 500(23503)으로 Red
  - 「첫 img」 대신 「media 행이 있는 첫 img」 → 없는-첫 갈래 Red
  - `thumb_mime IS NOT NULL` 빼기 → 옛 사진 갈래 Red
  - UPDATE 에서 `cover_media_id` 빼기 → Review Focus 1 Red
  - 표지를 「그 게시판 최근 글의 표지」 부질의로 → 시험 표 Red
  - 표지를 쪽 질의 밖의 문장으로 → P2E_6 Red
- [ ] **Step 5: 커밋** `갤러리 4: 표지는 정화된 본문의 첫 사진(같은 문장의 존재 부질의), 목록 cover(바깥 LEFT JOIN media), 읽기 시험 표 표지 열, 목록 질의 수 그대로`
- [ ] **Step 6: (묶음 A 끝) 셸 시험** — `for t in tests/*.test.sh; do bash "$t" || exit 1; done`
- [ ] **Step 7: (묶음 A 끝) 백엔드 전체** — `cd src/back && nice -n 19 mise x -- ./mvnw -q -B test`
  - Expected: 실패 0. 숫자를 적는다(2-D 기록 1000 + 새 시험).
  - 해석 1 표 밖의 실패는 고치기 전에 멈추고 보고한다.

---

## 프런트·마감 — 묶음 B(Task 5~7)

### Task 5: 편집기 분리 — `RichEditor` 의 `upload` prop, 관리자·회원 올리기 함수, 공개 범위 안내 (스펙 6.5 편집기, S-22, 2-B 해석 18, 해석 17·18, Review Focus 5)

**Files:**
- Modify
  - `src/front/src/shared/ui/RichEditor.tsx` — `canUpload` → `upload`, `api` import 삭제(다른 쓰임이 없으면)
  - `src/front/src/features/admin/PageEditPage.tsx` — A-310 함수
  - `src/front/src/features/boards/PostEditPage.tsx` — P-214 함수, 안내 한 줄
- 시험(Modify): `shared/ui/RichEditor.test.tsx`(`Harness`·`setup`), `features/boards/PostEditPage.test.tsx`(:227 + 새), `features/admin/PageEditPage.test.tsx`(소스 대조 하나를 더한다. 기존 사진 시험은 그대로 지나야 한다)

**Interfaces:**
- Consumes: `schema.d.ts` 의 `/api/boards/{slug}/media`·`MediaCreated`(Task 3), `PublicBoard.can.write`
- Produces
  - `export type PhotoUpload` — 해석 17(호출처는 `import type` 으로만 가져온다)
  - `RichEditor({ editor, label, labelId, error, errorId, upload }: { …; upload?: PhotoUpload })` — `RichEditorField` 는 그대로 넘긴다
  - `PageEditPage`: `upload={can?.["page.update"] === true ? (file) => api.POST("/api/admin/pages/media", { body: file as unknown as string, bodySerializer: (b) => b, headers: { "Content-Type": file.type } }) : undefined}`
  - `PostEditPage`: `upload={board.can?.write === true ? (file) => api.POST("/api/boards/{slug}/media", { params: { path: { slug } }, body: …, bodySerializer: …, headers: … }) : undefined}`(요청 모양은 위와 같다), 사진 단추가 있을 때만 편집기 아래 안내(해석 18)

- [ ] **Step 1: 실패하는 시험**
  - `RichEditor.test`
    - `Harness`·`setup` 의 `canUpload` → `upload`(시험 안에서 A-310 경로를 부르는 함수). 「canUpload_가_없으면…」은 이름을 「upload_가_없으면_사진_단추가_없다」로. 사진 시험 단언은 그대로
    - 「RichEditor_소스에는_API_경로_글자가_없다」 — `readFileSync("src/shared/ui/RichEditor.tsx")` 에 `/api/admin/`·`/api/boards/` 가 없다(`PostView.test` 소스 대조 꼴)
  - `PostEditPage.test`
    - :227 「편집기에_사진_단추가_없다」 → 「쓸_수_있으면_사진_단추가_있고_P214_경로로_파일_바이트를_보낸다」 — 요청 경로 `/api/boards/free/media`, `Content-Type: image/png`, 본문이 파일 바이트, 응답 `url` 의 사진이 편집기 본문에 들어간다
    - 「can_write_가_거짓인_수정_화면에는_사진_단추도_안내도_없다」
    - 「사진_공개_범위_안내가_사진_단추와_함께_보인다」 — 해석 18 문구
    - Review Focus 5 「P214_올리기가_401_이면_로그인_링크_알림이고_본문이_남는다」 — 알림 「로그인이 끝났습니다」·링크 `/login?next=…`, 편집기에 친 글이 남는다
    - 「공개_쓰기_화면_소스에_관리자_올리기_경로가_없다」 — `PostEditPage.tsx` 에 `/api/admin/` 이 없다
  - `PageEditPage.test` 「PageEditPage_는_RichEditor_를_타입과_lazy_로만_가져온다」 — `readFileSync("src/features/admin/PageEditPage.tsx")` 에서 `@/shared/ui/RichEditor` 를 가리키는 줄은 `import type …` 과 `lazy(() => import(…))` 뿐이다(해석 17)
- [ ] **Step 2: Red** — `npx vitest run src/shared/ui/RichEditor.test.tsx src/features/boards/PostEditPage.test.tsx`. Expected: 소스 대조 실패, 사진 단추 없음.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `src/features/admin/PageEditPage.test.tsx src/shared/ui/RichEditorField.test.tsx`, `npm run typecheck`, `bash tests/html-sinks.test.sh`. Expected: 실패 0. `PageEditPage.test` 「사진 단추」 시험이 바뀌지 않고 지난다.
  - `cd src/front && nice -n 19 npm run build` 한 번: `AdminGate-*.js` 가 기준선(시작 전 Step 3)과 몇 kB 안이고 `RichEditor-*.js` 가 따로 있다(Tiptap 이 `AdminGate` 로 들어오지 않았다). `grep -l '/api/admin/pages/media' dist/assets/*.js` 에 `RichEditor`·`PostEditPage` chunk 가 없다. 값을 스크래치에 적고 `dist/` 를 지운다.
- [ ] **Step 4: 변이**(보안·경계만)
  - `RichEditor.tsx` 에 A-310 `api.POST` 를 되돌리기 → 소스 대조 Red
  - `PostEditPage` 가 A-310 경로 함수를 넘기기 → 경로 시험·소스 대조 Red
  - `board.can.write` 조건 빼기 → 「can_write_가_거짓인…」 Red
  - `PageEditPage` 가 `RichEditor.tsx` 에서 값 하나를 정적으로 가져오기 → 「…타입과_lazy_로만…」 Red
- [ ] **Step 5: 커밋** `갤러리 5: 편집기 올리기를 함수 prop 으로(RichEditor 에 경로 글자 없음), 공개 쓰기는 P-214, 관리 편집은 A-310, 사진 공개 범위 안내`

### Task 6: 갤러리 목록·A-305 「목록 모양」 (스펙 6.6 목록·A-305, P2E-3 표시, 해석 19·20·21, Review Focus 3·4)

**Files:**
- Modify: `src/front/src/features/boards/BoardListPage.tsx`, `src/front/src/features/admin/BoardEditPage.tsx`
- 시험(Modify): `features/boards/BoardListPage.test.tsx`(새), `features/admin/BoardEditPage.test.tsx`(:80·:122·:156 + 새)

**Interfaces:**
- Consumes: `PublicBoard.list_style`(Task 1), `PostItem.cover`(Task 4), `BoardDetail.list_style`·`BoardInput.list_style`·`CreateBoard.list_style`(Task 1)
- Produces
  - `BoardListPage`: `board.data.list_style === "gallery"` 분기 — 해석 19. 제목 덩어리(제목 링크·공지·비밀글·「댓글 N」·목록 표시 필드)는 목록 줄과 카드가 함께 쓰는 모듈 안 함수 하나다
  - `BoardEditPage`: 해석 20. zod `list_style: z.enum(["list", "gallery"])`, 새 게시판 기본 `"list"`, `input()` 에 `list_style`

- [ ] **Step 1: 실패하는 시험**
  - `BoardListPage.test`
    - 「갤러리는_카드_격자이고_썸네일은_cover_이며_표지가_없으면_그림이_없다」 — `img` 의 `src` = `cover`, `alt=""`, 카드 링크의 접근 이름 = 제목, `cover` null 인 카드에 `img` 없음(Review Focus 3)
    - 「갤러리_카드는_좁은_화면에서_줄바꿈된다」 — `ul` 에 `grid-cols-2`, `li` 에 `min-w-0`, 제목·글쓴이에 `[overflow-wrap:anywhere]`, `img` 에 `w-full`(Review Focus 4)
    - 「목록_모양이면_cover_가_있어도_그림이_없다」
    - 「갤러리의_제목과_이름은_글자로만_그린다」 — 제목 `<b>x</b>`·이름 `<script>` 의 `textContent` 가 같고 요소가 없다
  - `BoardEditPage.test`
    - :80·:122·:156 보낸 본문에 `list_style`(새 게시판 `"list"`, 편집은 불러온 값)
    - 「목록_모양은_새_게시판에서_목록이고_갤러리를_고르면_gallery_를_보낸다」, 읽기 전용 `dl` 의 「목록 모양 갤러리」
- [ ] **Step 2: Red** — `npx vitest run src/features/boards/BoardListPage.test.tsx src/features/admin/BoardEditPage.test.tsx`. Expected: 카드 없음·칸 없음.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `npx vitest run src/features/boards`, `npm run typecheck`, `bash tests/html-sinks.test.sh`. Expected: 실패 0.
- [ ] **Step 4: 변이** — 카드 제목을 `dangerouslySetInnerHTML` 로 → 「…글자로만…」·html-sinks Red. 판정은 서버라 다른 변이는 걸지 않는다.
- [ ] **Step 5: 커밋** `갤러리 6: 갤러리 카드 목록(표지 썸네일, 없으면 그림 없는 카드), A-305 목록 모양`

### Task 7: ▶ E2E·PR 2-E1 경계 — 새 spec, `boards.spec` 단언, 문서, 전체 시험·빌드·공개 점검·PR 메모 (P2E-7, 해석 22·23)

**Files:**
- Create: `src/front/e2e/gallery.spec.ts`
- Modify
  - `src/front/e2e/boards.spec.ts`(첫 시험 :52~54)
  - `docs/decisions.md`
  - `docs/appendix-a.md` — FR-514(썸네일)·FR-515(갤러리)
  - `docs/appendix-b.md` — P-203(갤러리)·P-213(정정)·P-214·A-305(목록 모양)·A-310(썸네일)
  - 스펙
    - 6.7 P2E-1~7 끝에 「결과(2-E1): <시험 이름>」 한 줄씩
    - 6.3 표 아래 「결과(2-E1)」: P-214 `@BoardScope` 값(해석 2), `cover` 는 늘 있음(해석 13), 408(해석 8)
    - 1.10 올리기 한도 줄 「결과(2-E1)」: 전용 제한기(해석 4), 실패한 시도도 셈
    - 6.5 「결과(2-E1)」: 415 의 자리(해석 3), 읽기 시한(해석 8), 편집기 prop 모양(해석 17), 필요량 식 그대로(해석 6)
    - 6.6 「결과(2-E1)」: `alt=""`(해석 19)
    - 5.4 교착 문장과 10절 R2-27(해석 23)

**Interfaces:**
- Consumes: `installSite`·`loginAdmin`·`login`·`watch`·`hasUpload`(`stack.ts`), `adminPost`(`mailbox.ts`), `stack.sql`, 캔버스 JPEG(`editor.spec.ts:646` 꼴)

- [ ] **Step 1: E2E** — `e2e/gallery.spec.ts` 하나: 「회원이 사진을 넣은 글을 쓰면 갤러리 카드에 그 썸네일이 보이고, 320px 에서 가로 스크롤이 없다」(P2E-7)
  - 준비: `installSite`·`loginAdmin` 뒤 `adminPost` 로 공개 프리셋 갤러리 게시판 `e2e-gl`(`list_style: "gallery"`). 회원은 SQL(2-B 해석 27 꼴).
  - 회원이 `/board/e2e-gl/write` 에서 제목을 쓰고 「사진」 → 파일 고르기(캔버스 1200×900 JPEG)로 올린다. 편집기에 `img` 가 생기면 「저장」.
  - 목록의 카드 `img` 가 `src` `^/api/media/[0-9a-f-]{36}/thumb$` 이고, 불러진 그림의 `naturalWidth` 가 1 이상 480 이하다.
  - 320px: 공백 없는 긴 제목 글(SQL)이 섞인 갤러리 목록에서 `scrollWidth - clientWidth ≤ 0`.
  - CSP 예외를 받지 않는다(`watch`).
- [ ] **Step 2: `boards.spec` 첫 시험**(해석 1) — `console.log("올리기 표지가 든 쓰기 JS", …)` 를 `expect(written.filter(hasUpload).length, "관리자 올리기 경로가 든 공개 쓰기 JS").toBe(0)` 으로, 「사진」 단추 `toHaveCount(0)` 을 `toHaveCount(1)` 로. 2-B 해석 18 주석을 고친다.
- [ ] **Step 3: E2E 실행**
  - `cd src/back && nice -n 19 mise x -- ./mvnw -q -B -DskipTests package`
  - `cd src/front && nice -n 19 npx playwright test e2e/gallery.spec.ts e2e/boards.spec.ts e2e/editor.spec.ts`
  - Expected: 실패 0. `editor.spec` 은 A-310 올리기 흐름이 prop 분리 뒤에도 같은지 본다.
  - Red 확인은 하나로 한다: `PostEditPage` 의 `upload` 를 빼면 새 시험이 Red 다. 결과를 적고 되돌린다.
- [ ] **Step 4: 문서 정정**(해석 23)
  - 스펙 5.4 「교착」 줄: 「남는 길은 하나다」를 두 경로(글 삭제 CASCADE, 본인 삭제의 NO ACTION 검사 ↔ A-308 `LOCK`)와 「앞 40P01 처리기가 없어 500, 재시도 없음」으로 고친다. 「결과(2-D 최종 검토 M-1)」 꼬리를 단다. R2-27 에 둘째 경로 한 줄.
  - P2D-2: 이미 고쳐짐을 확인만 한다(스펙 626행). 결과 절에 「확인 — 이미 반영」.
  - 부록 B P-213: 「주소를 아는 누구나(비밀글·비공개 게시판 포함, 사용자 결정)」로.
- [ ] **Step 5: 결정 문서** — `## Phase 2-E1 구현 결과 (<날짜>)` 절을 「2-D 최종 검토」 뒤에 둔다. 담는 것:
  - 기본 사실: Task 별 커밋, 마이그레이션 `V17__gallery.sql` 하나, 새 의존성 없음(`git diff main -- …` 빈 값)
  - 이 계획 「스펙 해석」 1~24 의 실제 결과
    - Ruling 후보: 해석 4(실패한 시도도 셈)·8(읽기 시한)·18(안내 문구)·19(갤러리 카드·`alt`)·20(A-305 문구)
    - 사실로 적을 것: 해석 8 의 Tomcat 읽기 시한 값과 시한 시험의 실제 응답(408 인가 연결 끊김인가), 해석 6 의 썸네일 줄이기 방법
  - 바뀐 기존 시험: 해석 1 의 표와 `git diff main...HEAD --numstat` 으로 삭제 줄이 있는 시험 파일 전부
  - 변이 결과: Task 별 개수, 처음부터 Green 이던 것과 대신한 변이
  - 수치
    - 시험 숫자
    - 묶음 크기: `index`·`AdminGate`·`RichEditor`·`PostEditPage`. `index` 는 2-D 314.64 kB 와 견준다. `grep -l '/api/admin/pages/media' dist/assets/*.js` 가 `AdminGate`(또는 `PageEditPage` 쪽) chunk 만인지
  - 대조
    - P2E-1~7 — 아래 대조표의 시험 이름
    - 계획 Review Focus 다섯
    - 원문 86 점검표 가운데 2-E1 에 닿는 행: 2.1 처리기 권한, 2.9 남용(한도·자리·시한), 3.7 보안 헤더(썸네일 서빙 단언), 4.1 바인딩, 4.8 본문 상한(10 MiB·정확한 꼴), 4.11 XSS(카드 글자로만), 4.14 파일 업로드(네 겹 — 확장자 대신 선언 MIME + 내용 판별 + 재인코딩, 0600·0700), 7.3 목록 질의 상수
  - 최종 검토에 넘길 것
    - 해석 10 의 계정별 총량 없음, 고아 사진
    - 해석 6 의 썸네일 화질(`ponytail:`)과 필요량 식 밖의 921,600 바이트
    - 해석 8 의 아무것도 보내지 않는 연결 상한(Tomcat 시한)
    - 320px 는 클래스 단언과 로컬 E2E 뿐(Linux 글꼴은 CI 몫)
    - 2-D 최종 검토 Minor M-2~M-6 그대로
  - 2-E2 에 넘기는 것
    - `uploadLimiter` 빈과 키 `upload:<userId>`(첨부가 합산), `RequestSizeLimit.limit()` 의 예외 갈래 꼴
    - 목록 항목 칸 열(`cover` 끝), 목록 질의 수 단언 다섯(해석 16)
    - `WRITE_PATHS` 가 `Map.of` 한도(10쌍)에 다가간다 — 2-E2 가 넘으면 `Map.ofEntries`
    - 공개 `index` 기준값
  - 사용자 확인 목록: 해석 4·8·18·19·20, 「Phase 2 결정」의 「사용자 확인 전」 항목 그대로
- [ ] **Step 6: 전체 시험·빌드**
  - 명령
    - `nice -n 19 mise run test`
    - `nice -n 19 mise run e2e`(전체 — PR 경계에서 한 번)
    - `cd src/front && nice -n 19 npm run build`
  - 셸·백엔드·프런트·E2E 의 통과·실패 숫자를 적는다(기준: 백엔드 1000, 프런트 777, 셸 322, E2E 80). 못 돌린 것은 「미실행」과 이유를 적는다.
  - 빌드는 「larger than 500 kB」 0줄이어야 한다. `index` 증분이 +15 kB 를 넘으면 sourcemap 으로 몫을 나눠 적는다.
  - 계획에 없던 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.
- [ ] **Step 7: 공개 점검**
  - `bash scripts/check-public.sh $(git diff --name-only main...HEAD)` 가 exit 0 이다.
  - `git config user.email` 이 noreply 다.
  - 스크래치·`dist/`·`test-results/` 를 정리한다.
- [ ] **Step 8: 커밋** `갤러리 7: E2E gallery.spec·boards.spec 올리기 경로 단언, 2-E1 구현 결과, 스펙 결과 줄·5.4 교착 정정, 부록 A·B`
- [ ] **Step 9: 완료 기준 대조** — P2E-1~7 이 모두 시험 이름을 가진다. 빈 줄이 있으면 그 시험을 먼저 만든다.
- [ ] **Step 10: advisor** — 커밋한 뒤, 끝났다고 말하기 전에 부른다.
- [ ] **Step 11: PR 본문 초안**(주 세션에 넘긴다 — push·PR 은 사용자 승인 뒤). 반드시 넣는 것:
  - 맨 위: 사용자 확인 전
    - 해석 8: 사진 본문 읽기 시한 60초(넘으면 408, A-310 에도)
    - 해석 19: 갤러리 카드 모양, `alt=""`(스펙은 「제목」)
    - 해석 18: 공개 쓰기 화면 공개 범위 안내 문구
    - 해석 4: 형식이 틀린 시도도 시간당 60에 센다
    - 해석 20: A-305 「목록 모양」 문구
  - 머지된 동작 변경
    - 회원이 글 쓰기 화면에서 사진을 올린다(`POST /api/boards/{slug}/media`, 시간당 60)
    - A-310·P-214 가 480px 썸네일을 만든다(`/api/media/{id}/thumb`), 옛 사진은 없음
    - 갤러리 목록, A-305 「목록 모양」, 목록 항목 `cover`
    - 공개 쓰기 JS 에 관리자 올리기 경로 글자가 없다(2-B 의 약속)
  - 사진 주소는 「주소를 아는 누구나」 그대로(사용자 결정, 시험으로 고정) 한 줄
  - 메모리 측정은 2-G 뒤에 한다(썸네일 메모리 포함).
  - 묶음 크기 한 줄
  - 끝에 `🤖 Generated with [Claude Code](https://claude.com/claude-code)`

---

## 완료 기준 대조표 (스펙 6.7 2-E1)

| 기준 | 시험 | Task |
|---|---|---|
| P2E-1 P-214 404·403, 공용 자리, 썸네일 480·서빙, A-310 썸네일 | `BoardMediaApiTest` 「P2E_1_…」 넷, `MediaApiTest` 「A310_도_썸네일을…」·「썸네일_서빙은…」, `PhotoTest` 「썸네일은_결과에서…」 | 2·3 |
| P2E-2 61번째 429, A-310 은 세지 않음 | `BoardMediaApiTest` 「P2E_2_…」·「올리기_제한기는…」 | 3 |
| P2E-3 표지는 첫 `/api/media/<uuid>`, 없는 id·옛 사진이면 null | `PostsApiTest` 「P2E_3_…」, `BoardListPage.test` 「갤러리는_카드_격자이고…」 | 4·6 |
| P2E-4 요청 크기 정확한 꼴 | `RequestSizeLimitTest` 「게시판_사진_경로의_정확한_꼴만…」 | 3 |
| P2E-5 시험 표 표지 열, WARN {`post.moderate`} | `BoardReadMatrixTest` 「갤러리_표지는…」·대조 시험, `LauncherTest` | 3·4 |
| P2E-6 목록 질의 수 | `PostsApiTest` 「P2E_6_…」 | 4 |
| P2E-7 E2E | `gallery.spec` 하나(`upload` 빼는 변이로 Red) | 7 |

## 묶음 경계 제안(구현 에이전트가 한 번에 돌리는 단위)

| 묶음 | Task | 산출물 | 묶음 끝의 확인 |
|---|---|---|---|
| A 백엔드 | 1·2·3·4 | V17·A-305/정의 `list_style`, 썸네일·`PhotoStore`·썸네일 서빙, P-214·한도·요청 크기·읽기 시한, 표지·목록 `cover`·시험 표 | Task 별 클래스 + 전역 집합 시험, 끝에 셸 + 백엔드 전체(Task 4 Step 6·7) |
| B 프런트·마감 | 5·6·7 | 편집기 분리·안내, 갤러리·A-305 화면, E2E·문서·PR | 전체(`mise run test`·`mise run e2e`·빌드) |

- 묶음 A 가 넷이라 실행 크기(3~4 Task)의 위쪽이다. 가장 위험한 Task 2·3 이 같은 묶음이고, 백엔드 전체는 A 끝 한 번이다.
- 차례는 바꾸지 않는다.
  - Task 2 는 Task 1 의 `thumb_mime`, Task 3 은 Task 2 의 `PhotoStore`(`store`·`slot`·`MediaCreated`), Task 4 는 Task 1 의 `cover_media_id` 를 쓴다.
  - Task 5 는 Task 3 의 `schema.d.ts`(P-214 경로), Task 6 은 Task 1·4 의 칸에 기댄다.
  - Task 7 의 jar 는 Task 1~4 를 담아야 한다.

## 자체 검토

1. **스펙 범위** — 6절의 2-E1 을 Task 1~7 이 덮는다.
   - 6.2 V17: Task 1
   - 6.3 2-E1 행: P-214 는 Task 3, 썸네일 GET 은 Task 2, 목록 `cover` 는 Task 4, 정의·A-305 `listStyle` 은 Task 1
   - 6.5: 요청 크기는 Task 3, 사진 처리 자리·썸네일은 Task 2, P-214 는 Task 3, 표지는 Task 4, 편집기는 Task 5
   - 6.6: 목록은 Task 6, A-305 목록 모양은 Task 1(API)·6(화면)
   - 6.7: 위 대조표
   - 1.6 갤러리 표지 열은 Task 4, 1.10 한도는 Task 3, 0.2 의 행 넷(요청 크기·처리 자리·썸네일·`RichEditor`)은 Task 2·3·5
   - 경계: 첨부·고아 정리·총량·측정은 어느 Task 에도 없다 — 의도다.
2. **보안 Red**(변이를 거는 곳)
   - 1-C3 검증 재사용·재인코딩·폴리글랏: Task 2(썸네일 상한·메타데이터)·3(형식 위장·폴리글랏 — 같은 `PhotoStore` 경로)
   - 권한·판정 순서·본문 전 판정: Task 3
   - 한도·키·제한기 분리·A-310 제외: Task 3
   - 요청 크기 정규식: Task 3
   - 처리 자리·읽기 시한: Task 2(자리 이동)·3(시한·공용 자리)
   - 썸네일 서빙 `thumb_mime`·공개 범위 고정: Task 2·3
   - 표지가 정화된 본문에서·목록 술어를 따름: Task 4
   - 경로 순회: 슬러그는 `badSlug`·요청 크기 변형(Task 3), 파일 경로는 행의 `stored_path` 만(Task 2, 1-C3 겹 그대로)
   - XSS: Task 6(카드 글자로만), Task 5(편집기 정화는 1-C2 그대로)
3. **이름 일치** — Task 사이에서 맞춘 이름
   - V17 칸 `list_style`·`thumb_mime`·`cover_media_id`, 인덱스 `posts_cover_media_id_idx`(Task 1 → 2·4)
   - `Photo.process(…, Path out, Path thumbOut)`·`THUMB_EDGE`(Task 2)
   - `PhotoStore.store(type, body, uploaderId)`·`MediaCreated`·`slot`(Task 2 → 3)
   - `AuthConfig.uploadLimiter`·`RateLimitProperties.uploadPerHour`·`RequestSizeLimit.BOARD_MEDIA`(Task 3)
   - `PostsController.photo`·`Saved.cover`·`PostItem.cover`(Task 3·4 → 6)
   - `BoardsController.LIST_STYLES`·`BoardDetail.listStyle`·`PublicBoard.listStyle`(Task 1 → 6)
   - `BoardReadMatrixTest.COVERS`(Task 4), `WRITE_PATHS` 의 `BoardMediaApiTest`(Task 3)
   - 프런트: `PhotoUpload`(`import type` 으로만)·`upload` prop(Task 5)
4. **기존 호출처**
   - `Photo.process` 를 부르는 곳은 `MediaUploadController` 하나와 `PhotoTest`·`PhotoHeapChild`(grep 으로 확인해 함께 고친다)다.
   - `RichEditor` 의 `canUpload` 를 넘기는 곳은 `PageEditPage` 와 시험 둘이다. `PostEditPage` 는 넘기지 않았다.
   - `PublicBoard`·`PostItem`·`BoardDetail` 생성은 처리기 하나씩이다. `CreateBoard`·`BoardInput` 은 Jackson 뿐이다.
   - `RateLimitProperties` 생성자 호출은 `RateLimiterTest:104` 하나다.
5. **분량** — Task 일곱(7~9 안)이다. 시그니처·SQL 핵심 조건·시험 이름·단언·명령만 적었다. 코드 덩어리는 V17 이 스펙 6.2 를 그대로 쓰므로 옮기지 않았다.
