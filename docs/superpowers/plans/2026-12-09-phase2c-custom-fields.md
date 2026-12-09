# Phase 2-C 커스텀 필드 — A-306 편집기, 글 쓰기·보기의 동적 폼(V15) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 관리자가 A-306 에서 게시판 필드(타입 8종·필수·선택지·목록 표시·순서)를 더하면, 코드 수정 없이 글 쓰기·수정 폼, 목록, 보기에 나온다. 글의 `custom_fields` 는 검증기 하나만 거쳐 쓰인다. 모르는 키는 422 이고, 보내지 않은 키(지운 필드의 값 포함)는 그대로 남는다. 값은 화면에 글자로만 그려지고, 비밀글·비공개 게시판의 값은 읽기 술어를 그대로 따른다.

**Architecture:**
- 마이그레이션은 `V15__board_fields.sql` 하나다. `board_fields` 표와 `posts.custom_fields` 칸을 더하고, 제약에는 이름을 단다(해석 5).
- `shared/CustomFields`(순수 함수): `Def` 레코드와 `merge(defs, input, existing)`. `custom_fields` 에 쓰는 길은 이것 하나다(BQ18).
- `board/BoardFieldsController`: A-306 API 넷. 권한은 `@AdminPermission(BOARD_MANAGE)`, 작업 로그 셋을 남기고 재인증 대상이 아니다.
- 읽기는 기존 문장에 상관 부질의를 더한다. 문장 수는 늘지 않는다(해석 8).
  - 정의 API 에 `fields`
  - 목록 쪽 질의에 `fields`(목록 표시 필드의 값)
  - 보기에 `custom_fields`(지금 정의된 키만)
- 쓰기: 작성·수정이 정의를 읽어 `merge` 한 결과를 저장한다. 총량은 DB CHECK 가 PG 기준으로 재고, 넘으면 422 로 바꾼다(해석 5).
- 프런트
  - `shared/lib/customFields.ts`: 처음 값·보낼 값·zod 스키마. 동적 폼만 쓴다.
  - `shared/ui/CustomFieldsForm.tsx`: 타입별 분기가 하나다.
  - `shared/ui/CustomFieldValue.tsx`: 값 표시. zod 를 가져오지 않는다.
  - 쓰기·수정(lazy), 목록, 보기가 이것들을 쓴다.
  - A-306 화면은 `features/admin/BoardFieldsPage.tsx` 로, 관리자 트리의 lazy 경계 안에 둔다.
- **새 의존성이 없다**(서버·프런트·시험).

**Tech Stack:** Spring Boot 4.1.2, Java 25, Spring Security 7.1.2, PostgreSQL 18, Jackson 3(`tools.jackson`), React 19.3.1, React Router 8.5.1, TanStack Query 5.107.1, react-hook-form 7.92.0, zod 4.6.7, Vitest 5.1.0, Playwright 1.65.0. 판은 2-B 와 같고, 이 계획은 판을 바꾸지 않는다.

**Spec:** `docs/superpowers/specs/2026-12-07-phase2-boards-design.md`
- 범위: **4절 2-C 전부** — 4.1~4.5, 4.6 P2C-1~10.
- 함께 보는 절
  - 1.1(`shared/CustomFields`·`CustomFieldsForm`·`customFields.ts` 의 자리)
  - 1.2(술어·질의 수 — 익명·로그인 둘), 1.6(목록·단건 열이 값까지 술어를 따른다), 1.7(관례·`SiteName`), 1.8(`board.field_*` 행), 1.9(NOT_TARGETS 셋), 1.10(판정 순서 — 422 칸 안)
  - 9절 S-23·S-26·S-28, 10절 R2-11·R2-12, 11절, 12절 5(P2C-8)·8, 15절 5(BQ18 과 2-G 의 비대칭)
- 결정 문서 `docs/decisions.md`(정본)
  - 「Phase 2 결정」 BQ18·BQ19·BQ4(커스텀 필드 정렬·필터 없음)·BQ28
  - 「Phase 2-B 구현 결과」의 「2-C 에 넘기는 것」과 해석 14·22·25, 「2-B 최종 검토」(수정의 `null` 은 그대로 — 같은 규칙을 `custom_fields` 에도)
  - 「2-A2 최종 검토」의 CI 320px 교훈
- 원문(읽기만): `ondolith/docs/13-screens-admin.md` A-306, `19-screen-io.md` A-306·P-205·P-206, `30-data-model.md` 「board_fields」·「posts」(`custom_fields` 에 GIN 없음), `10-requirements.md` FR-502·FR-503
- Task 에이전트는 ledger 에 dev-rules.md 가 있으면 먼저 읽는다.

**메모리 측정은 2-G 뒤 Phase 2 끝에 한 번 한다**(BQ10). 이 계획에 측정 Task 는 없다.

## Global Constraints

이어받는 것(2-B 계획 Global Constraints 를 줄였다)
- 저장소는 PUBLIC 이다.
  - 시험 주소는 소문자 `*@ondolith.test`, 비밀번호는 `AuthFixture.PASSWORD` 다.
  - 슬러그·키·라벨은 누가 봐도 시험 값이다(`cf-pub`·`color`·「색」).
- TDD 로 한다. Red 를 눈으로 본 뒤 구현한다. 단언 완화·skip 은 금지다.
  - 바뀌는 기존 시험은 해석 1 의 표에 있는 것뿐이다. 새 정확한 값으로 고친다.
- **시험 범위(사용자 지시)**
  - Task 는 자기 Step 이 적은 클래스·파일만 돌린다.
  - 백엔드 전체는 묶음 A 끝(Task 4 Step 6)에서 한 번 돈다. 프런트 전체·E2E 전체는 Task 7 에서만 돈다.
  - 변이는 각 Task 의 「변이」 줄에만 건다. 대상은 보안 논리다.
    - 값 검증 우회: 타입 강제, 총량 16,384바이트, 모르는 키, 중첩 객체, 프로토타입 키, NUL, 수의 무한·오버플로
    - 필드 편집이 기존 글 값을 깨지 않음
    - 값이 글자로만 그려짐
    - 정의 변경 권한(`board.manage`)·재인증 분류
    - 값이 읽기 술어를 따름
    - 키 꼴
  - 문구·화면 배치에는 걸지 않는다. 처음부터 Green 인 보안 시험은 그 변이로 Red 를 한 번 본다.
- 무거운 작업(빌드·Testcontainers·브라우저)은 한 번에 하나만, `nice -n 19` 로 돌린다. Java 명령은 `mise x --` 를 붙인다.
- 시험 명령
  - 백엔드: `cd src/back && nice -n 19 mise x -- ./mvnw -q -B test -Dtest='<클래스,…>'`
  - 프런트: `cd src/front && nice -n 19 npx vitest run <경로…>`, 그다음 `npm run typecheck`
  - 셸: `bash tests/html-sinks.test.sh`
  - E2E: `cd src/back && nice -n 19 mise x -- ./mvnw -q -B -DskipTests package` 뒤 `cd src/front && nice -n 19 npx playwright test <spec>`
- 시험 postgres 는 `TestPostgres`(127.0.0.1 게시)다. 새 시험도 `AuthFixture` 를 쓰고 컨테이너를 직접 만들지 않는다. 시험 HTTP 는 `127.0.0.1` 이다.
- 불안정 시험 `MediaApiTest`·`InstallApiTest`·`SignupLimitTest`·프런트 `MePage.test` 초점 시험은 고치지 않는다. 실패하면 그 클래스만 한 번 다시 돌리고 결과를 적는다.
- 오류는 Problem Details 다. 422 는 `errors{칸: 문구}` 이고, `detail` 은 코드 상수다. JSON 은 snake_case 다(`spring.jackson.property-naming-strategy=SNAKE_CASE`).
- `operation_logs` 는 지울 수 없다. 행 단언은 새 계정으로, 증분으로 한다. 기록기를 부르는 처리기에는 `@Transactional` 을 달지 않는다.
- **시험이 SQL·API 로 만든 게시판·필드·글·트리거·설정 행은 그 시험의 `finally` 에서 되돌린다.** 게시판을 지우면 필드·글은 CASCADE 로 간다. 예외는 `BoardReadMatrixTest`·`ReauthTargetsTest` 의 `@BeforeAll` 고정 데이터다.
- **API 모양을 바꾸는 커밋은 그 커밋 안에서 맞춘다.** `OpenApiFileTest` 를 고쳐 돌린 뒤 `cd src/front && npm run gen:api` 로 `openapi.json`·`schema.d.ts` 를 다시 만든다.
- **조회수는 배경에서 30초마다 쓰인다.** 질의 수 시험은 `like` 로 고른 문장만 센다(아래 해석 8). 전체 문장 수를 세지 않는다 — flush·세션 정리 문장이 섞인다.
- **필드 키·값은 SQL 문자열에 넣지 않는다.** 바인드나 칸 값(`f.key`)만 쓴다. jsonb `?` 연산자는 쓰지 않는다 — JDBC 자리표시자와 겹친다(해석 8).
- 작업 파일(빌드 출력·grep 결과)은 저장소 밖 스크래치에 두고, 끝나면 지운다.
- 커밋
  - 메시지는 `필드 N: …`(한국어)다. 커밋 전에 `bash scripts/check-public.sh <바뀐 파일>` 이 exit 0 이어야 한다. push 하지 않는다.
  - 트레일러는 실행 세션 지시가 우선한다. 지시가 없으면 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>` 를 단다.

2-C 에서 정한 것
- 경로(스펙 4.3). 공개 경로는 늘지 않는다 — `@BoardScope` 대조와 R1 은 그대로다.

  | 메서드·경로 | 표시 | 성공 | 404 몸 `detail` |
  |---|---|---|---|
  | `GET /api/admin/boards/{id}/fields` | `@AdminPermission(BOARD_MANAGE)` | 200 `{items}` | 「게시판을 찾을 수 없습니다」 |
  | `POST /api/admin/boards/{id}/fields` | 같음 | 201 `{id}` | 「게시판을 찾을 수 없습니다」 |
  | `POST /api/admin/boards/{id}/fields/{fieldId}` | 같음 | 204 | 「필드를 찾을 수 없습니다」 |
  | `POST /api/admin/boards/{id}/fields/{fieldId}/delete` | 같음 | 204 | 「필드를 찾을 수 없습니다」 |

- 응답·요청 칸(snake_case, 정확히 이것만)
  - 관리 항목: `id, key, label, type, required, show_in_list, options, sort_order`
  - 관리 요청: `key, label, type, required, show_in_list, options, sort_order`
  - 정의 API: `slug, name, skin, per_page, allow_secret, fields, can` — `fields[]` 는 `key, label, type, required, show_in_list, options`
  - 목록 항목: 2-B 의 일곱 + `fields`(객체)
  - 보기: `id, title, body_html, author_name, created_at, updated_at, view_count, pinned, secret, custom_fields, can`
  - 글 요청: `title, body_html, secret, custom_fields`
- 고정 문구(서버)
  - 값 검증
    - `errors["custom_fields.<key>"]`
      - 「알 수 없는 항목입니다」(스펙)
      - 「입력해 주세요」(스펙)
      - 「올바른 값이 아닙니다」(형·꼴·선택지 위반)
    - `errors["custom_fields"]`: 「올바른 값이 아닙니다」(객체가 아님·키 꼴이 아님), 「16,384바이트 이하」(총량)
  - 정의 검사
    - `errors.key`: 「필수입니다」, 「소문자로 시작하는 소문자·숫자·밑줄 32자 이하」, 「쓸 수 없는 키입니다」(예약)
    - `errors.label`: `SiteName.error(raw, 100)` 의 문구
    - `errors.type`: 「알 수 없는 타입입니다」
    - `errors.options`
      - 「선택지를 1~50개 넣으세요」
      - 「이 타입은 선택지를 받지 않습니다」
      - 「선택지는 1~100자 글자입니다」
      - 「같은 선택지가 있습니다」
      - 「선택지가 너무 깁니다(4,096바이트 이하)」
    - `errors.sort_order`: 「정수로 입력하세요」
  - 409: 「같은 이름의 필드가 있습니다」(스펙)
- 작업 로그(스펙 1.8)
  - 동작: `board.field_create`·`board.field_update`·`board.field_delete`, `target_type` `board_field`, `target_id` 필드 id
  - summary: 고친 뒤의 키(DB 값). 수정에서 타입이 바뀌면 뒤에 ` type_changed`
  - 라벨·선택지·값은 남기지 않는다.
- WARN 집합은 2-B 와 같다(`comment.write`·`comment.moderate`·`post.moderate`). `LauncherTest` 가 바뀌면 멈추고 보고한다.
- 2-C 가 **하지 않는 것**
  - 커스텀 필드 정렬·필터·검색(BQ4) — GIN 도 없다
  - 필드별 길이·범위 상한(BQ19)
  - 회원 항목(2-G — `merge` 의 `dropUnknown` 도 2-G 가 더한다)
  - A-306 쪽 나누기(S-28)
  - 측정

## 스펙 해석(스펙이 침묵하거나 코드와 갈리는 곳 — 「Ruling 후보」는 사용자 확인 전)

1. **바뀌는 기존 시험**(스펙 변경이며 단언 완화가 아니다). 결정 문서 「바뀐 기존 시험」에 옮긴다.

   | 시험 | 줄·자리 | 바꿈 | Task |
   |---|---|---|---|
   | `MigrationTest` | :75·:272 | 판 목록·마지막 판에 `"15"` | 1 |
   | `SystemApiTest` | :61 | 판 목록에 `"15"` | 1 |
   | `ReauthTargetsTest` | `NOT_TARGETS`·`Ids`·`@BeforeAll`·`call()` | 필드 경로 POST 셋(스펙 1.9), 고정 필드 행 둘(고칠 것·지울 것) | 2 |
   | `OpenApiFileTest` | :69 경로 목록, 스키마 단언 | 필드 경로 셋(Task 2). `PublicBoard`·`PostItem`·`PostDetail`(Task 3), `PostInput`(Task 4) 칸 | 2·3·4 |
   | `PostsApiTest` | :217·:382·:519 | 목록 항목 칸에 `fields`, 보기 칸에 `custom_fields`(`secret` 과 `can` 사이), 정의 칸에 `fields`(`allow_secret` 과 `can` 사이) | 3 |
   | `BoardReadMatrixTest` | `@BeforeAll`·「목록은…」·「단건은…」·「정의_API_는…」 | 고정 데이터에 표지 필드·값(해석 21), 세 시험이 값까지 본다 | 3 |
   | `tests/html-sinks.test.sh` | `EXCEPTIONS` | `shared/ui/CustomFieldValue.tsx\|href={\|1\|…` 한 줄(해석 13) | 5 |

   - 이 표에 없는 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.
   - `PostEditPage.test` 의 본문 단언 셋(:100·:115·:146)은 **바뀌지 않는다**. 필드가 없거나 고친 칸이 없으면 `custom_fields` 를 보내지 않는다(해석 11).
   - E2E `boards.spec` 의 모의 게시판에는 `fields` 가 없다. 화면이 `board.fields ?? []` 로 견뎌서 그대로 지난다.
   - `BoardsApiTest`·`LauncherTest`·`MeTest` 는 바뀌지 않는다.
2. **오류 키는 평평한 맵 키다.** `ApiErrors` 의 `errors` 는 `Map<String, String>` 이다. 그래서 스펙의 `errors.custom_fields.<key>` 는 `errors["custom_fields.<key>"]` 이고, 칸 하나를 가리키지 않는 오류는 `errors["custom_fields"]` 다.
   - 키 꼴(`CustomFields.KEY`)이 아닌 입력 키는 오류 키로 되돌리지 않는다(스펙 4.4).
   - 되돌리는 비용: 중첩 맵으로 바꾸려면 `FieldErrors`·`useSave` 를 함께 바꾼다.
3. **`custom_fields` 요청 칸의 없음·null**(2-B 최종 검토의 「수정의 `null` 은 그대로」와 같은 규칙)
   - 칸이 빠지면 Java `null` 이고, JSON `null` 이면 `NullNode` 로 들어온다고 추정한다(Jackson 3 `JsonNodeDeserializer.getNullValue`). 구현 때 시험이 둘 다 본다. 둘 다 빈 입력이다.
     - 작성은 `{}` 를 저장한다(필수 필드가 있으면 422 「입력해 주세요」).
     - 수정은 그대로다.
   - 그 밖에 객체가 아닌 값(배열·문자열·수)은 422 `errors["custom_fields"]` 다.
   - Java 형은 `JsonNode` 이고, OpenAPI 는 `@Schema(type = "object", additionalProperties = Schema.AdditionalPropertiesValue.TRUE)` 다. `schema.d.ts` 의 형이 키·값을 받는 객체인지 `typecheck` 로 본다.
   - 그래서 2-B 클라이언트·시험(칸 없음)이 그대로 지난다.
   - 되돌리는 비용: `null` 을 422 로 하려면 갈래 하나.
4. **값 규칙**(스펙 4.4 를 칸마다 정한 것)
   - `null` 값은 「값 없음」이다. 병합 결과에서 그 키를 뺀다. JSON `null` 을 저장하지 않는다.
   - 문자열 타입(`text`·`textarea`·`select`·`date`·`url`)은 JSON 문자열만 받는다. 수·불리언을 글자로 바꿔 받지 않는다.
     - `text`·`textarea` 는 `SiteName.strip` 으로 앞뒤 공백을 뗀다.
     - `text` 는 `\p{Cc}` 를 거부하고, `textarea` 는 `\n`·`\r`·`\t` 를 뺀 `\p{Cc}` 를 거부한다. 둘 다 짝 없는 서로게이트 `\p{Cs}` 도 거부한다.
       - 이유: jsonb 는 `\u0000` 을 받지 않아(22P05) 저장이 500 이 된다. `SiteName` 주석의 NUL 사고와 같은 꼴이다.
       - 길이 상한이 아니므로 BQ19 와 부딪히지 않는다.
   - `number`: JSON 수이고 `doubleValue()` 가 유한하다. `1e400`·자릿수 400의 정수는 거부한다(JS 가 `Infinity` 로 읽는다).
   - `select`: 선택지와 정확히 같은 문자열이다.
   - `checkbox`: JSON 불리언이다.
   - `multiselect`: 문자열 배열이고, 중복이 없고, 모두 선택지 안에 있다. `[]` 는 받는다.
   - `date`: `^[0-9]{4}-[0-9]{2}-[0-9]{2}$`(ASCII) 뒤 `LocalDate.parse`(ISO, STRICT)가 된다.
   - `url`: `LinkCheck.ok` 다.
   - 객체 값은 어느 타입에서도 「올바른 값이 아닙니다」다(중첩 객체를 저장하지 않는다).
   - 필수는 병합 결과로 본다. 없음·`""`·`[]`·`false` 는 「입력해 주세요」다.
     - 지금 타입과 맞지 않는 옛 값은 비어 있지 않으면 필수를 지난다 — 손대지 않은 키를 남기는 규칙과 같다.
   - `merge` 는 `existing` 을 바꾸지 않는다(사본에 덮는다). 오류는 `FieldErrors` 로 한 번에 모아 던진다.
   - 되돌리는 비용: `CustomFields` 한 파일 안.
5. **총량 두 CHECK 는 PG 가 잰 대로 422 다**(스펙 4.4 「DB CHECK 전에」와 다른 길, 같은 응답)
   - CHECK 는 `octet_length(x::text)` 이다. PG jsonb 텍스트는 `": "`·`", "` 에 공백을 넣고 수를 다시 쓴다.
     - 그래서 Jackson 압축 출력의 바이트로 미리 재면, 경계에서 Java 검사를 지난 값이 DB 에서 500 이 된다. 키가 k 개면 PG 쪽이 대략 2k−1 바이트 길다(추정 — Task 4 시험이 실제 값으로 본다).
   - 정한 것: V15 의 두 CHECK 에 이름을 단다(`posts_custom_fields_shape`·`board_fields_options_shape`). 쓰기 문장의 `DataIntegrityViolationException` 가운데 SQLState `23514` 이면서 그 제약 이름(`PSQLException.getServerErrorMessage().getConstraint()` — 드라이버가 compile 범위임을 `pom.xml` 에서 확인)인 것만 422 로 바꾼다.
     - 글: `errors["custom_fields"]` 「16,384바이트 이하」
     - 필드: `errors.options` 「선택지가 너무 깁니다(4,096바이트 이하)」
   - **선택지 총량은 스펙의 빈칸이다.** 스펙 규칙(1~50개 × 1~100자)을 지킨 값도 4,096바이트를 넘는다(ASCII 50 × 100 = 5,000바이트를 넘고, 한글은 그 세 배). 원문 30 도 「항목 수·길이는 핸들러가, 총량은 DB 가」라 적었다.
   - 총량 오류는 INSERT·UPDATE 때 생기므로 다른 칸 오류와 한 번에 모이지 않는다. 그래도 같은 422 다.
   - 되돌리는 비용: 미리 재려면 `SELECT octet_length(CAST(? AS jsonb)::text)` 문장 하나를 쓰기 앞에 더한다.
6. **정의 검사(A-306)** — 스펙 4.4 + 위 문구
   - `key`
     - `null`·빈 값은 「필수입니다」다.
     - `CustomFields.KEY`(`[a-z][a-z0-9_]{0,31}`, `matches()`)가 아니면 꼴 문구다.
     - 예약 `id`·`title`·`body`·`author_id`·`board_id` 는 「쓸 수 없는 키입니다」다.
   - `label`: `SiteName.error(raw, 100)`, 저장은 `SiteName.strip`
   - `type`: `CustomFields.TYPES` 여덟
   - `options`
     - `null` 은 `[]` 다.
     - `select`·`multiselect` 는 1~50개, 그 밖은 0개다.
     - 항목마다 `SiteName.error(opt, 100)` 가 비어 있어야 한다(아니면 「선택지는 1~100자 글자입니다」). 저장은 `strip` 한 값이다.
     - `strip` 한 값끼리 중복이 있으면 422 다.
   - `sort_order`: `BigDecimal` 로 받는다. `null` 은 0 이고, `intValueExact` 가 던지면 「정수로 입력하세요」다(`MenusController` 꼴 — Jackson 3 이 1.5 를 1 로 자르지 않게).
   - `required`·`show_in_list`: `null` 은 거짓이다. 정의는 PUT 꼴로 칸 전부를 받는다 — 되돌릴 수 있는 설정이라 2-B 의 `secret` 규칙이 필요 없다.
   - 판정 순서: 대상 존재 404 → 422 → 409(`23505`) → 경쟁 404(`23503`) → 총량 422(`23514`, 해석 5).
   - **키를 바꿀 수 있다**(스펙 4.3 이 수정에 409 를 둔다). 바꾸면 기존 글의 값은 옛 키에 남아 보이지 않는다 — 필드를 지운 것과 같다(값을 옮기지 않는다). 화면은 저장 전에 묻는다(해석 17).
   - summary 의 키는 고친 뒤의 DB 값이다(스펙 1.8). 옛 키를 남기려면 summary 꼴을 바꿔야 한다 — 스펙에 없어 하지 않는다.
   - 되돌리는 비용: 키를 못 바꾸게 하려면 수정에 422 갈래 하나와 화면의 읽기 전용 칸.
7. **관리 경로의 주소 묶음**: 필드 수정·삭제의 문장은 `WHERE id = ? AND board_id = ?` 다. 다른 게시판의 `fieldId` 를 이 게시판 경로로 보내면 404 이고 행이 그대로다. 존재 확인 문장도 같은 조건이다.
8. **읽기 쪽 SQL — 문장 수를 늘리지 않는다**(NFR-105, P2C-8, R2-2)
   - 정의 API(`BoardController.BOARD`)에 칸 하나:
     `COALESCE((SELECT jsonb_agg(jsonb_build_object('key', f.key, 'label', f.label, 'type', f.field_type, 'required', f.is_required, 'show_in_list', f.show_in_list, 'options', f.options) ORDER BY f.sort_order, f.key) FROM board_fields f WHERE f.board_id = b.id), '[]') AS fields`
     - 주입한 Spring `JsonMapper`(snake_case)로 `List<PublicField>` 로 읽는다.
   - 목록 쪽 질의(`Sort.sql` 의 바깥 SELECT)에 칸 하나:
     `COALESCE((SELECT jsonb_object_agg(f.key, p.custom_fields -> f.key) FROM board_fields f WHERE f.board_id = p.board_id AND f.show_in_list AND p.custom_fields -> f.key IS NOT NULL), '{}') AS fields`
   - 보기(`VIEW`)에 같은 꼴에서 `f.show_in_list` 를 뺀 `custom_fields`(S-26 — 지금 정의된 키만).
   - 값 칸은 `Map<String, Object>` 로 읽어 내보낸다.
   - `jsonb_agg`·`jsonb_object_agg` 는 0행이면 NULL 이다 — `COALESCE` 를 빼면 안 된다(P2A-9 와 같은 부류). 필드 없는 게시판은 `[]`·`{}` 다.
   - jsonb `?` 연산자는 쓰지 않는다. PgJDBC 가 자리표시자로 읽는다. `-> key IS NOT NULL` 로 같은 뜻을 쓴다.
   - 값이 글과 같은 행에 실리므로, 목록·건수·단건의 술어(BQ2 (라))가 값에도 그대로 걸린다. 값만 따로 읽는 문장을 두지 않는다.
   - 질의 수 시험은 두 가지를 센다. `bd AS MATERIALIZED` 문장 셋(2-B 그대로)과, `board_fields` 를 담은 문장 하나(쪽 질의)다. 정의 API 도 `FROM boards` 하나·`board_fields` 하나다. 따로 낸 `FROM board_fields` 문장은 2-B 의 두 질의 수 시험을 모두 지나가므로 이 시험이 막는다.
   - 되돌리는 비용: 부질의 셋.
9. **쓰기 쪽**
   - 정의를 읽는 문장 `defs(UUID boardId)` 를 하나 둔다: `SELECT key, field_type, is_required, options::text FROM board_fields WHERE board_id = ?`.
     - 작성은 `WRITABLE` 뒤, 수정은 `FIND_MINE` 뒤에 부른다.
     - 쓰기 질의 수는 NFR-105 대상이 아니라 문장을 합치지 않는다.
   - `FIND_MINE` 은 `secret_ok`·`bd.id`·`p.custom_fields::text` 를 돌려준다.
   - `checked(...)` 가 `CustomFields.merge` 의 `FieldErrors` 를 받아 같은 422 맵에 모은다(판정 순서 404 → 관문 403 → 422 그대로).
   - 저장은 `CAST(? AS jsonb)` 바인드다. 작성은 INSERT 에 칸을 더하고, 수정은 UPDATE 에 `custom_fields = CAST(? AS jsonb)` 를 더한다.
   - 정의를 읽은 뒤 쓰기 전에 정의가 바뀌는 경쟁, 같은 글을 두 탭에서 고치는 경쟁은 받아들인다. 제목·본문과 같은 「나중에 쓴 쪽」이다(2-B M-6). 클래스 주석에 `ponytail:` 한 줄을 단다.
   - 되돌리는 비용: 정의를 부질의로 합치면 문장 하나가 준다.
10. **동적 폼의 이름·id 는 정의 순번이다 — 키를 쓰지 않는다**
    - RHF 이름은 `cf.f<i>`, 요소 id 는 `cf-<i>`, 오류 id 는 `cf-<i>-error` 다.
    - 이유 둘(확인)
      - react-hook-form 7.92.0 의 `get`·`set` 은 경로 마디 `__proto__`·`constructor`·`prototype` 을 버린다(`PROTOTYPE_KEYWORDS`, `dist/index.esm.mjs:118`). `constructor`·`prototype` 은 키 꼴을 지난다. 키를 이름으로 쓰면 필수 필드 `constructor` 는 영원히 채울 수 없다.
      - 키 `secret` 은 예약이 아니다. 키를 id 로 쓰면 비밀글 칸 `id="secret"` 과 부딪힌다.
    - 값 읽기는 `Object.hasOwn` 이다. `{}["constructor"]` 는 `Object` 함수다.
    - 폼의 정의는 폼을 열 때의 사본이다(`useState` 초기값). 게시판 쿼리가 창 초점으로 다시 읽혀 정의가 바뀌어도, 순번 이름과 값이 어긋나지 않는다.
    - 예약 키를 늘리지 않는다(스펙 그대로). 되돌리는 비용: 서버 예약 키에 둘을 더하면 화면 순번은 그대로 둬도 된다.
11. **보내는 값은 고친 칸(dirty)만이다** — Ruling 후보(해석 12 와 함께, 사용자 확인 전)
    - `toPayload` 는 `formState.dirtyFields.cf` 에 있는 칸만 싣는다. 빈 값은 `null` 이다(빈 글자·빈 수·고르지 않음·빈 날짜·빈 주소·빈 배열). `number` 는 `Number(v)` 다.
    - 하나도 없으면 `custom_fields` 칸 자체를 보내지 않는다.
    - 효과
      - 빈 선택 칸이 `""` 로 가서 `url`·`date` 꼴 검사에 걸리는 일이 없다(Review Focus 1).
      - 손대지 않은 칸은 서버 병합이 남긴다.
      - 폼을 연 사이 지워진 필드도, 손대지 않았으면 422 가 나지 않는다 — BQ18 비대칭(스펙 15절 5)이 「고친 칸」으로 줄어든다.
    - 작성에서 손대지 않은 필수 칸은 zod 가 먼저 막는다(서버도 「입력해 주세요」).
    - 되돌리는 비용: 모든 칸을 보내는 한 줄(그러면 해석 12 의 옛 값이 저장 때 지워진다).
12. **Ruling 후보(사용자 확인 전) — 타입·선택지가 바뀐 뒤의 옛 값**
    - 보기·목록은 옛 값을 실제 JSON 모양대로 글자로 그린다(해석 13).
    - 수정 폼의 처음 값은 지금 타입과 맞을 때만 채운다.
      - 문자열 타입 ↔ `string`, `number` ↔ 유한한 `number`, `checkbox` ↔ `boolean`, `multiselect` ↔ `string[]`
      - `select`·`multiselect` 는 모든 값이 지금 선택지 안에 있을 때만
      - 그 밖은 빈 칸이다(빈 글자·`false`·`[]`).
    - 손대지 않고 저장하면 보내지 않으므로(해석 11) 옛 값이 남는다. 빈 칸을 고쳐 저장하면 새 값으로 덮인다.
    - **필수 필드의 맞지 않는 옛 값은 다시 입력해야 저장된다.** 빈 칸이라 zod 가 「입력해 주세요」로 먼저 막는다. 서버는 병합 결과가 비어 있지 않아 통과시키지만, 화면이 서버보다 엄격한 쪽이다. 가장 작은 쪽이라 코드를 더하지 않는다.
    - 그래서 사용자는 「보기에는 값이 있는데 수정 폼에는 빈 칸」을 본다. 선택 필드는 값을 잃지 않고, 필수 필드는 다시 입력을 요구받는다. 필드 편집 경고 문구(해석 17)가 둘을 말한다.
    - 되돌리는 비용
      - 맞지 않는 값을 글자 칸으로 보이려면 타입별 분기 하나.
      - 필수도 서버처럼 통과시키려면 `customFieldsSchema(defs, existing)` 로 시그니처를 바꾼다.
13. **표시 — 글자로만, 실제 모양으로**(스펙 4.4, R2-11)
    - `CustomFieldValue({ type, value })` 는 선언된 타입이 아니라 값의 모양으로 가른다(옛 값에 `.join` 을 부르면 공개 화면이 오류 경계로 넘어간다).
      - `string`·`number` → 글자
      - `boolean` → 「예」·「아니요」
      - 문자열·수 배열 → `", "` 로 이은 글자
      - 그 밖(객체·`null`·없음) → 그리지 않는다
    - `date` 는 글자 그대로다. `new Date("2026-02-28")` 는 UTC 자정이라 음수 시간대에서 하루 앞이 된다.
    - `url` 타입의 문자열은 `linkHref` 가 통과시키면 `<a href={…}>값</a>`, 아니면 글자다(`SiteMenu` 꼴).
      - 서버는 `url` 값을 `LinkCheck` 로 거르지만, text 필드를 url 로 바꾸면 거르지 않은 옛 값이 url 이 된다. 그래서 그릴 때 다시 본다.
    - `dangerouslySetInnerHTML` 을 쓰지 않는다.
    - `href={` 는 `tests/html-sinks.test.sh` 가 센다(2-B T6-4). 예외 표에 `shared/ui/CustomFieldValue.tsx|href={|1|linkHref 가 통과시킨 url 필드 값만(2-C 스펙 4.4)` 한 줄을 더한다.
    - `fieldValue(values, key)` = `values != null && Object.hasOwn(values, key) ? values[key] : undefined`.
14. **Ruling 후보(사용자 확인 전) — 목록 「열」은 제목 칸 아래 줄이다**
    - 목록의 `GRID` 는 글자 그대로 쓴 Tailwind 4열이다. 필드 수만큼 열을 늘리려면 동적 클래스(빌드가 만들지 않는다)나 `style=`(html-sinks 금지)가 필요하다.
    - 정한 것: `show_in_list` 필드는 제목 칸 안 둘째 줄에 「라벨 값」 짝으로 그린다.
      - 정의 순서이고, 값이 있는 것만 그린다.
      - 줄은 `flex flex-wrap gap-x-3 text-sm [overflow-wrap:anywhere]`, 라벨은 `font-medium` 글자다.
    - 머리 줄은 그대로다.
    - 되돌리는 비용: 목록 표시 한 덩이. 열로 바꾸려면 필드 수별 글자 클래스 몇 벌이나 `<table>` 이 필요하다.
15. **보기 표시**: 메타 줄과 본문 사이 `<dl className="mb-4 grid gap-x-4 gap-y-1 sm:grid-cols-[max-content_minmax(0,1fr)] [overflow-wrap:anywhere]">` 에, 정의 순서로 값이 있는 필드만 `<dt>라벨</dt><dd>값</dd>` 이다. 정의는 이미 읽는 `useBoard` 의 `fields` 다(T6-1 — 보기도 정의를 읽는다).
16. **짝 없는 서버 오류는 글자로 보인다**(말없는 저장 실패를 막는다)
    - 동적 폼 머리에 `<p id="cf-error" tabIndex={-1}>` 한 줄을 둔다. 정의가 없어도 그린다.
      - `errors["custom_fields"]` 가 있으면 그 서버 문구(「16,384바이트 이하」 등)다.
      - 폼 정의에 없는 키의 `custom_fields.<key>` 가 있으면 고정 문구 「게시판 항목이 바뀌었습니다. 새로 고침하세요」다.
    - 초점: 첫 오류 키가 정의에 있으면 `form.setFocus("cf.f<i>")`, 없으면 `#cf-error` 다(`useSave` M-1 꼴).
    - `["boards", slug]` 를 무효화하지 않는다. 정의가 바뀌면 순번 이름이 어긋난다(해석 10). `ponytail:` 한 줄 — 새로 고침하면 쓴 본문을 잃는다. 잦으면 정의 사본을 바꾸며 값을 키로 옮긴다.
17. **A-306 저장 전 확인**(스펙 4.5 「타입을 바꾸면 저장 전 경고」 + 키 바꿈)
    - 수정에서 타입이나 키가 불러온 값과 다르면 저장 단추가 묻는다(`ConfirmButton` 의 `ask`). 제목은 「필드를 바꿀까요?」다.
    - 설명: 「키나 타입을 바꾸면 이미 쓴 글의 값이 화면에 보이지 않거나 새 타입과 맞지 않을 수 있습니다. 값은 지우지 않습니다. 맞지 않는 값은 글 수정 화면에서 빈 칸으로 보이고, 필수 항목이면 다시 입력해야 저장됩니다」
    - 지우기 설명은 스펙 문구 「이미 쓴 글의 값은 남고 화면에만 보이지 않습니다」(제목 「필드를 지울까요?」)다.
18. **A-306 화면 자리**
    - 경로 `/admin/boards/:id/fields`, `ADMIN_SCREENS` 에 `{ path: "boards/:id/fields", name: "게시판 필드", perm: "board.manage", menu: false }`.
    - A-305 편집 화면(`id` 가 있고 `can["board.manage"]` 참)에 링크 「필드 관리」를 둔다.
    - 쿼리 키는 `["admin", "board", id, "fields"]`(로그인·로그아웃이 지우는 `["admin"]` 아래)다.
    - 타입 이름표
      - `text` 「한 줄 글」, `textarea` 「여러 줄 글」, `number` 「숫자」, `select` 「하나 고르기」
      - `checkbox` 「체크」, `multiselect` 「여러 개 고르기」, `date` 「날짜」, `url` 「주소」
    - 선택지는 `<textarea>` 한 줄에 하나다. `select`·`multiselect` 일 때만 보이고, 다른 타입을 고르면 `[]` 를 보낸다.
    - 알림은 「필드를 저장했습니다」·「필드를 지웠습니다」다.
19. **작업 로그 이름표**(`OplogPage.ACTIONS`): `board.field_create` 「게시판 필드 추가」, `board.field_update` 「게시판 필드 수정」, `board.field_delete` 「게시판 필드 삭제」.
20. **재인증**: 필드 POST 셋은 `NOT_TARGETS` 다(스펙 1.9). `BoardFieldsController` 는 `BoardAccess` 를 참조하지 않는다 — 2-B 해석 20 의 소스 대조(`BoardAccess` 를 쓰는 처리기 클래스 = `@BoardScope` 처리기 클래스)가 그대로 지나야 한다.
21. **읽기 시험 표에 값 표지**(스펙 1.6 — 값이 술어를 따르는지. 기대값은 `Expect` 의 글자다)
    - 고정 데이터
      - 표 안의 다섯 게시판마다 필드 하나: `('mark', '표지', 'text', show_in_list true)`
      - 고정 글마다 `custom_fields = jsonb_build_object('mark', '<게시판> <글 상태>', 'gone', 'gone-<게시판>-<글 상태>')` — `gone` 은 정의가 없는 키(지운 필드의 값)다.
    - 단언
      - 목록: 200 이면 항목의 `(id, fields.mark)` 집합이 `{(POSTS[b][p], b + " " + p) | Expect.publicPost}` 와 같다.
      - 단건: 200 이면 `custom_fields` 가 정확히 `{mark: b + " " + p}` 다.
      - 정의 API: 200 이면 `fields` 의 키가 정확히 `["mark"]` 다.
      - 셋 모두 어떤 응답 본문에도 `gone-` 이 없다.
    - 건수·id 집합은 2-B 와 같아 `Expect` 를 바꾸지 않는다.
22. **공개 묶음을 키우지 않는다**(2-B 교훈)
    - `CustomFieldValue.tsx` 는 `linkHref` 만 가져오고 `zod`·`shared/lib/customFields` 를 가져오지 않는다.
    - `CustomFieldsForm`·`customFields.ts` 는 `PostEditPage`(lazy)와 관리자 트리만 가져온다.
    - 시험: `PostView`·`BoardListPage`·`CustomFieldValue` 소스에 그 import 가 없다(2-B 「PostView 는 확인 대화상자를 정적으로 가져오지 않는다」 꼴). Task 7 이 `index` 를 2-B 최종 308.35 kB 와 견준다.
23. **E2E 는 새 spec 하나다**(`e2e/fields.spec.ts`). 관리자는 A-306 **화면**으로 필드를 더하고(게시판은 2-B 처럼 `adminPost`), 회원은 SQL 로 만든다(2-B 해석 27).

## 스펙·결정의 자리 가정 정정(코드에서 확인)

| 가정 | 실제 | 이 계획 |
|---|---|---|
| 4.3 `errors.custom_fields.<key>` | `ApiErrors` 의 `errors` 가 평평한 `Map<String, String>` | 해석 2 |
| 4.4 「16,384바이트를 넘으면 422 (DB CHECK 전에)」 | CHECK 는 PG jsonb 텍스트(공백·수 정규화)로 잰다. Java 압축 출력은 더 짧다 | 해석 5 — 이름 단 제약의 `23514` |
| 4.4 선택지 1~50개 × 1~100자 | 원문 CHECK 4,096바이트보다 크다(스펙 빈칸) | 해석 5 — 422 |
| 4.4 값 규칙 | jsonb 는 `\u0000` 을 받지 않는다(500) | 해석 4 — `\p{Cc}`·`\p{Cs}` 거부 |
| 4.4 키 `^[a-z][a-z0-9_]{0,31}$` | `constructor`·`prototype` 이 지나고, RHF 7.92 가 그 경로를 버린다. 키 `secret` 은 요소 id 와 부딪힌다 | 해석 10 |
| 4.3 목록 「열」 | 목록 `GRID` 는 글자 4열이고 `style=` 은 html-sinks 금지 | 해석 14(Ruling 후보) |
| 4.4 「`url` 은 `linkHref` 를 지난 것만 `<a>`」 | html-sinks 가 `href={` 를 센다 | 해석 13 — 예외 표 한 줄 |
| 4.3 정의 API·목록에 칸 | jsonb `?` 는 JDBC 자리표시자, `jsonb_object_agg` 0행은 NULL | 해석 8 |
| 4.5 「타입을 바꾸면 저장 전 경고」 | 수정이 키도 바꾼다(409) — 값이 화면에서 사라진다 | 해석 6·17 |
| 12절 8항 바뀌는 시험 | 2-C 몫이 적혀 있지 않다 | 해석 1 |

## Review Focus

스펙이 함의하지만 완료 기준 시험이 직접 다루지 않는 다섯이다. 각 시험은 소유 Task 에 넣었다.

1. **비워 둔 선택 칸(`url`·`date`·`number`·`select`)이 있는 글을 저장한다.** 빈 글자 `""` 가 가면 `LinkCheck`·날짜 꼴에 걸려 저장이 422 다.
   - → Task 5 「비워_둔_선택_칸은_null_로_보내고_저장된다」
   - → Task 4 「비워_둔_선택_칸의_null_은_201_이고_수정의_null_은_키를_뺀다」
2. **NUL·짝 없는 서로게이트·`1e400` 값.** jsonb 가 거부하거나 `Infinity` 를 써서 500 이 된다.
   - → Task 1 표의 틀림 칸
   - → Task 4 「값의_NUL_짝_없는_서로게이트_1e400_중첩_객체는_500_이_아니라_422」
   - → Task 2 「라벨과_선택지의_NUL_은_422」
3. **압축 JSON 으로는 16,384바이트 이하지만 PG 텍스트로는 넘는 값**(키 여럿), **선택지 50개 × 한글 100자**. 둘 다 500 이 아니라 422 다.
   - → Task 4 「압축_JSON_으로는_이하지만_PG_텍스트로는_넘는_값도_422」
   - → Task 2 「선택지_50개_한글_100자는_500_이_아니라_422」
4. **타입·선택지가 바뀐 뒤의 옛 값.** 보기는 글자로 그린다(배열이 아닌 값에 `.join` 없음, 날짜는 글자 그대로). 수정 폼은 빈 칸이고, 손대지 않은 저장은 값을 남긴다(해석 11·12).
   - → Task 5 「실제_모양으로_그린다…」·「수정의_맞지_않는_옛_값은_빈_칸이고_손대지_않으면_보내지_않는다」
   - → Task 2 「키_타입_바꿈과_삭제는_기존_글의_값을_바꾸지_않는다」
5. **폼을 연 사이 관리자가 필드를 지우거나 필수 필드를 더한다.** 서버 422 의 키가 폼에 없다. 아무것도 보이지 않으면 말없는 저장 실패다.
   - → Task 5 「짝_없는_서버_오류는_머리_줄_글자로_보이고_초점이_간다」

---

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리**
  - `git status` 가 깨끗하다.
  - `git branch --show-current` 는 `feat/phase2c-custom-fields` 다(main `519db05` 에서 갈라짐, 이 계획 커밋 위). rebase·reset 하지 않는다.
- [ ] **Step 2: 번호·의존성**
  - `ls src/back/src/main/resources/db/migration` 의 마지막이 `V14__posts.sql` 이다. 이 PR 의 마이그레이션은 `V15__board_fields.sql` 하나다.
  - `git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 가 이 PR 동안 비어 있어야 한다.
- [ ] **Step 3: 기준선 빌드**
  - `cd src/front && nice -n 19 npm run build` 의 `index-*.js`·`AdminGate-*.js`·`PostEditPage-*.js` kB 와 「larger than 500 kB」 줄 수를 스크래치에 적는다.
  - `dist/` 는 지운다.

---

## 백엔드 — 묶음 A

### Task 1: V15·값 검증기 `shared/CustomFields` (스펙 4.2, 4.4 값 검증기, P2C-10, 해석 2·3·4·5, Review Focus 2)

**Files:**
- Create: `src/back/src/main/resources/db/migration/V15__board_fields.sql`
- Create: `src/back/src/main/java/dev/ondolithj/shared/CustomFields.java`
- Test
  - Create `src/back/src/test/java/dev/ondolithj/shared/CustomFieldsTest.java`(순수 JUnit — Spring·DB 없음)
  - Modify `MigrationTest.java:75·272`, `admin/SystemApiTest.java:61`

**Interfaces:**
- Produces
  - V15(원문 30 「board_fields」 + 스펙 4.2, 제약 이름은 해석 5 가 Java 에서 쓴다)
    ```sql
    CREATE TABLE board_fields (
        id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
        board_id uuid NOT NULL REFERENCES boards(id) ON DELETE CASCADE,
        key text NOT NULL CHECK (key ~ '^[a-z][a-z0-9_]{0,31}$'),
        label text NOT NULL CHECK (length(label) BETWEEN 1 AND 100),
        field_type text NOT NULL CHECK (field_type IN ('text','textarea','number','select','checkbox','multiselect','date','url')),
        is_required boolean NOT NULL DEFAULT false, show_in_list boolean NOT NULL DEFAULT false,
        options jsonb NOT NULL DEFAULT '[]', sort_order integer NOT NULL DEFAULT 0,
        created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now(),
        CONSTRAINT board_fields_key_uniq UNIQUE (board_id, key),
        CONSTRAINT board_fields_options_shape CHECK (jsonb_typeof(options) = 'array' AND octet_length(options::text) <= 4096),
        CONSTRAINT board_fields_options_when CHECK ((field_type IN ('select','multiselect')) = (options <> '[]'::jsonb)));
    ALTER TABLE posts ADD COLUMN custom_fields jsonb NOT NULL DEFAULT '{}'
        CONSTRAINT posts_custom_fields_shape CHECK (jsonb_typeof(custom_fields) = 'object' AND octet_length(custom_fields::text) <= 16384);
    ```
    - 머리 주석은 두 가지를 적는다. 예약 키는 DB 로 막지 않는다(원문 30). `custom_fields` 에 GIN 을 두지 않는다(BQ4·원문 30).
  - `public final class CustomFields`
    - `public static final Pattern KEY = Pattern.compile("[a-z][a-z0-9_]{0,31}")` — 늘 `matches()`
    - `public static final List<String> TYPES` — 여덟, 위 CHECK 와 같은 순서
    - `public static final String UNKNOWN = "알 수 없는 항목입니다", REQUIRED = "입력해 주세요", INVALID = "올바른 값이 아닙니다"`
    - `public record Def(String key, String type, boolean required, List<String> options)`
    - `public static ObjectNode merge(List<Def> defs, JsonNode input, ObjectNode existing)` — 해석 3·4. 오류는 `FieldErrors`(키 `custom_fields`·`custom_fields.<key>`)로 던진다. 2-G 가 `boolean dropUnknown` 을 더한다(스펙 8.4) — 지금 두지 않는다.

- [ ] **Step 1: 실패하는 시험** — `CustomFieldsTest`(입력은 `JsonMapper.builder().build().readTree(…)` 글자, 정의는 키 `f` 하나 — 선택형 선택지는 「가」·「나」)
  - 「P2C_10_타입_여덟_곱하기_맞음_틀림_없음_null」 — 표 하나를 돈다. 맞음은 결과에 그 값(text 는 strip)이고, 틀림은 `errors == {"custom_fields.f": INVALID}` 이다. 없음은 `existing` 의 `{"f": <맞음>}` 이 남고, `null` 은 키가 빠진다.

    | 타입 | 맞음 | 틀림 |
    |---|---|---|
    | text | `"  가  "`(→ `"가"`) | `1`, `{"a":1}`, `"a\u0000b"`, `"\ud800"`, `"a\nb"` |
    | textarea | `"가\n나"` | `"a\u0000"`, `[]` |
    | number | `1.5`, `-3`, `12345678901234567890` | `"1"`, `1e400`, `true` |
    | select | `"가"` | `"다"`, `["가"]` |
    | checkbox | `false` | `"true"`, `0` |
    | multiselect | `["나","가"]`, `[]` | `["가","가"]`, `["다"]`, `"가"`, `[1]` |
    | date | `"2024-02-29"` | `"2026-02-30"`, `"2026-2-1"`, `"+2026-01-01"`, `"２０２６-01-01"`, `""` |
    | url | `"/a"`, `"https://x.test/"` | `"javascript:alert(1)"`, `"//evil.test"`, `""` |

    - `1e400` 은 읽은 노드의 종류(`DoubleNode` Infinity 인지 BigDecimal 인지)를 시험 이름 옆 주석에 사실로 적는다. 어느 쪽이든 INVALID 다.
  - 「필수는_병합_결과로_본다」(필수 text·checkbox·multiselect)
    - 입력 `{}`·기존 `{"f":"a"}` → 통과
    - 입력 `{"f":""}`·기존 `{"f":"a"}` → REQUIRED
    - 입력 `{"f":null}` → REQUIRED, 둘 다 없음 → REQUIRED
    - checkbox `false` → REQUIRED, multiselect `[]` → REQUIRED
  - 「모르는_키는_그_키로_꼴이_아닌_키는_custom_fields_로」
    - `{"zz":1}` → `{"custom_fields.zz": UNKNOWN}`
    - 키 `__proto__`·`A`·`a-b`·`a.b`·`a'b`·33자·`""` → 오류 키가 정확히 `["custom_fields"]` 이고, 어떤 오류 키에도 그 글자가 없다.
  - 「입력이_객체가_아니면_custom_fields_이고_null_과_NullNode_는_빈_입력」
    - `[]`·`"x"`·`1` → `custom_fields`
    - Java `null`·`NullNode` → 결과가 `existing` 과 같다.
  - 「지운_필드의_옛_값은_남고_existing_은_바뀌지_않는다」
    - 기존 `{"gone":"x","f":"a"}`, 입력 `{"f":"b"}` → `{"gone":"x","f":"b"}`
    - 성공한 호출 뒤에도, 오류로 끝난 호출 뒤에도 `existing` 이 `{"gone":"x","f":"a"}` 그대로다.
  - 「여러_오류를_한_번에_모은다」 — 키 둘이 틀리면 오류 키 둘이다.
  - `MigrationTest:75·272`, `SystemApiTest:61` 에 `"15"`.
- [ ] **Step 2: Red** — `-Dtest='CustomFieldsTest,MigrationTest,SystemApiTest'`. Expected: `CustomFields` 가 없어 컴파일 실패. 판 15 가 없다.
- [ ] **Step 3: 구현 → Green** — 같은 명령. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩, 되돌린다)
  - 모르는 키 검사 빼기 → 「모르는_키…」 Red
  - 꼴이 아닌 키도 `custom_fields.<key>` 로 → 같은 시험 Red
  - `number` 가 글자 수(`"1"`)를 받기 → 표 Red
  - `isFinite` 빼기 → `1e400` Red
  - 제어 문자 검사 빼기 → NUL Red
  - 서로게이트 검사 빼기 → `"\ud800"` Red
  - `multiselect` 중복 검사 빼기 → Red
  - 날짜를 `ResolverStyle.LENIENT` 로 → `2026-02-30` Red
  - `url` 에서 `LinkCheck.ok` 빼기 → `javascript:` Red
  - 필수를 입력만으로 보기 → 「필수는…」 첫 칸 Red
  - 필수를 기존만으로 보기 → 둘째 칸 Red
  - 사본 없이 `existing` 에 덮기 → 「…existing_은_바뀌지_않는다」 Red
  - 객체 값을 `asString()` 으로 받기 → text 의 `{"a":1}` Red
- [ ] **Step 5: 커밋** `필드 1: V15 board_fields·posts.custom_fields(제약 이름), 값 검증기 CustomFields.merge — 타입 여덟·필수는 병합 결과·모르는 키 422·보내지 않은 키는 그대로`

### Task 2: A-306 API `board/BoardFieldsController` (스펙 4.3 관리 넷, 4.4 정의 검사, 1.8, 1.9, P2C-4·6, 해석 5·6·7·20, Review Focus 2·3·4)

**Files:**
- Create: `src/back/src/main/java/dev/ondolithj/board/BoardFieldsController.java`
- Modify
  - `src/back/src/main/java/dev/ondolithj/shared/OperationLog.java` — `Action` 셋
  - `src/back/src/main/java/dev/ondolithj/shared/CustomFields.java` — 제약 판별 `violates`(해석 5. Task 4·2-G 가 같은 함수를 쓴다)
- 시험
  - Create `src/back/src/test/java/dev/ondolithj/board/BoardFieldsApiTest.java`
  - Modify `auth/ReauthTargetsTest.java`(해석 1), `OpenApiFileTest.java`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: `CustomFields.KEY`·`TYPES`(Task 1), `SiteName`, `FieldErrors`·`Refused`, `OperationLog`, `BoardController.NOT_FOUND`
- Produces
  - `Action.BOARD_FIELD_CREATE("board.field_create", "board_field")`·`BOARD_FIELD_UPDATE(…)`·`BOARD_FIELD_DELETE(…)`
  - `CustomFields.violates(DataIntegrityViolationException e, String constraint): boolean` — 가장 안쪽 원인이 SQLState `23514` 이고 `PSQLException.getServerErrorMessage().getConstraint()` 가 그 이름이다.
  - 패키지 전용 `@RestController class BoardFieldsController`
    - `static final String NOT_FOUND = "필드를 찾을 수 없습니다"`, `static final Set<String> RESERVED = Set.of("id", "title", "body", "author_id", "board_id")`
    - 레코드
      - `FieldItem(UUID id, String key, String label, String type, boolean required, boolean showInList, List<String> options, int sortOrder)`
      - `FieldList(List<FieldItem> items)`
      - `FieldInput(String key, String label, String type, Boolean required, Boolean showInList, List<String> options, @Schema(implementation = Integer.class) BigDecimal sortOrder)`
      - `FieldCreated(UUID id)`
    - `static Map<String, String> errors(FieldInput in)` — 해석 6(바꿀 수 있는 맵)
    - `GET /api/admin/boards/{id}/fields`
      - 게시판 존재 확인(없으면 404) 뒤 `… FROM board_fields WHERE board_id = ? ORDER BY sort_order, key`
      - `options` 는 `options::text` 를 `List<String>` 으로 읽는다.
    - `POST /api/admin/boards/{id}/fields` → 201
      - 차례: 게시판 존재 404 → `errors` 422 → INSERT `RETURNING id, key`
      - `23505` → 409, `23503` → 404 「게시판을 찾을 수 없습니다」, `board_fields_options_shape` 의 `23514` → 422 `errors.options`(해석 5)
      - 커밋 뒤 `board.field_create`(summary = DB 키)
    - `POST /api/admin/boards/{id}/fields/{fieldId}` → 204
      - 존재 `SELECT EXISTS (… WHERE id = ? AND board_id = ?)` → 404 → 422
      - `UPDATE board_fields f SET …, updated_at = now() FROM board_fields o WHERE f.id = ? AND f.board_id = ? AND o.id = f.id RETURNING f.key, o.field_type <> f.field_type AS type_changed` — 0행 404, 위반 처리는 만들기와 같다.
      - summary = `key` 또는 `key + " type_changed"`
    - `POST /api/admin/boards/{id}/fields/{fieldId}/delete` → 204
      - `DELETE FROM board_fields WHERE id = ? AND board_id = ? RETURNING key` — 0행 404
      - `board.field_delete`(summary = 키)
    - 넷 모두 `@AdminPermission(Permission.BOARD_MANAGE)` 다. `@Transactional` 이 없고, `BoardAccess` 를 참조하지 않는다(해석 20). OpenAPI 에 200·201·204·400·401·403·404·409·422·429 를 `BoardsController` 꼴로 단다.
  - `ReauthTargetsTest`
    - `@BeforeAll` 이 `rt-board` 에 필드 `('rt-f', …)`·`('rt-doomed-f', …)` 를 넣는다. `Ids` 에 `field`·`doomedField` 를 더한다.
    - `call()` 의 세 분기
      - 만들기는 키를 매번 새로 `rt_f<SEQ>`
      - 수정은 같은 값으로
      - 삭제는 `doomedField`

- [ ] **Step 1: 실패하는 시험** — `BoardFieldsApiTest`(admin 로그인, 게시판은 SQL `INSERT INTO boards`)
  - 「P2C_4_예약_키_키_꼴_타입_라벨_선택지_순서_검사는_422_이고_행이_없다」
    - `errors.key`
      - `id`·`title`·`body`·`author_id`·`board_id` → 「쓸 수 없는 키입니다」
      - `__proto__`·`A1`·`1a`·`a-b`·33자 → 꼴 문구
      - 빈 값 → 「필수입니다」
    - `errors.type`: `color`
    - `errors.label`: `""`·101자
    - `errors.options`
      - `select` 에 `[]` → 「선택지를 1~50개 넣으세요」
      - `text` 에 `["가"]` → 「이 타입은 선택지를 받지 않습니다」
      - 51개 → 「선택지를 1~50개 넣으세요」
      - 101자·`" "` → 「선택지는 1~100자 글자입니다」
      - `["가", " 가 "]` → 「같은 선택지가 있습니다」
    - `errors.sort_order`: `1.5`·`2147483648`
    - 각 거절 뒤 `board_fields` 행 수가 그대로다.
  - 「P2C_4_같은_키를_동시에_만들면_하나만_201_나머지는_409」 — `BoardsApiTest` 「P2A_17_같은_슬러그를_동시에…」 꼴이다. 409 몸 `detail` 은 「같은 이름의 필드가 있습니다」, 남는 행은 하나다.
  - 「선택지_50개_한글_100자는_500_이_아니라_422」(Review Focus 3) — `errors.options` 「선택지가 너무 깁니다(4,096바이트 이하)」, 행 없음.
  - 「라벨과_선택지의_NUL_은_422」(Review Focus 2) — 라벨 `"a\u0000"` → `errors.label`, 선택지 `"a\u0000"` → `errors.options` 「선택지는 1~100자 글자입니다」. 둘 다 500 이 아니고 행이 없다.
  - 「P2C_6_타입_변경은_204_이고_요약이_key_type_changed_이며_정의_변경_셋이_남고_값은_남지_않는다」
    - 새 admin 계정(`f.user(…, "admin")`)으로 만들기(라벨 「비밀 라벨」, 선택지 「비밀 선택지」), 같은 타입 수정, 타입 바꾼 수정, 삭제를 한다.
    - 그 계정의 `operation_logs` 증분이 넷이다(`board.field_create`·`_update`·`_update`·`_delete`, `target_type` `board_field`, `target_id` 필드 id).
    - summary 는 `color`·`color`·`color type_changed`·`color` 다.
    - 어떤 summary 에도 「비밀」이 없다.
  - 「목록은_순서_키_순이고_칸이_정확하다」
    - 순서 2·1·1 인 `b`·`c`·`a` → `a`·`c`·`b`
    - 항목 칸은 해석의 관리 항목 여덟 정확히다.
    - 필드 없는 게시판은 `items: []` 다.
  - 「다른_게시판의_필드_id_는_수정_삭제가_404_이고_행이_그대로」(해석 7) — 게시판 A·B, B 의 필드를 A 경로로 보낸다.
  - 「없는_게시판과_UUID_가_아닌_경로는_404」 — 넷 모두, `detail` 은 Global Constraints 표대로다.
  - 「board_view_만_가진_editor_는_조회와_쓰기_모두_403_익명은_401」 — 시드 editor 는 `board.manage` 가 없다.
  - 「키_타입_바꿈과_삭제는_기존_글의_값을_바꾸지_않는다」(Review Focus 4, 「필드 편집이 기존 글 값을 깨지 않음」)
    - SQL 글 하나: `custom_fields = '{"color": "빨강", "n": "3"}'`
    - 필드 `color`(select)를 `colour` 로, `n` 을 text → number 로 바꾼 뒤 둘 다 지운다.
    - 매번 `custom_fields::text` 가 처음과 같다.
  - `ReauthTargetsTest`: 해석 1 의 바꿈. 기존 시험 다섯이 그대로 지난다.
  - `OpenApiFileTest`
    - 경로 목록에 `/api/admin/boards/{id}/fields`·`/api/admin/boards/{id}/fields/{fieldId}`·`/api/admin/boards/{id}/fields/{fieldId}/delete` 를 정렬 자리에 넣는다.
    - `FieldItem`·`FieldInput` 칸을 단언한다.
- [ ] **Step 2: Red** — `-Dtest='BoardFieldsApiTest,ReauthTargetsTest'`. Expected: 경로 없음 404·분류 표의 키가 없다.
- [ ] **Step 3: 구현 → Green** — `-Dtest='BoardFieldsApiTest,ReauthTargetsTest,OpenApiFileTest,BoardReadMatrixTest'`(소스 대조 — 해석 20), `gen:api`·`typecheck`. Expected: 실패 0.
- [ ] **Step 4: 변이**(하나씩)
  - 만들기의 `BOARD_MANAGE` → `BOARD_VIEW` → editor 시험 Red
  - 예약 키 검사 빼기 → Red
  - `KEY.matcher(k).matches()` → `find()` → `a-b`·`A1` 칸 Red
  - 수정 WHERE 의 `board_id = ?` 빼기, 삭제 WHERE 의 `board_id = ?` 빼기 → 해석 7 시험 Red(각각)
  - `23514` 처리 빼기 → 선택지 총량 500 Red
  - `23505` 처리 빼기 → 동시 만들기 500 Red
  - `intValueExact` → `intValue` → `2147483648` 칸 Red
  - `type_changed` 빼기 → P2C_6 Red
  - summary 에 라벨을 붙이기 → P2C_6 「비밀」 Red
  - 삭제 첫 줄에 `reauth.require(request)` → `ReauthTargetsTest` 「대상_아님은…」 Red
- [ ] **Step 5: 커밋** `필드 2: A-306 필드 정의 API — 예약 키·키 꼴·선택지·순서 검사, 409, 다른 게시판 필드 404, 선택지 총량 422, 작업 로그 셋, 재인증 대상 아님`

### Task 3: 읽기 — 정의 API `fields`, 목록 `fields`, 보기 `custom_fields`, 시험 표의 값 표지 (스펙 4.3 공개 셋, S-26, P2C-5 보기·P2C-8, 1.6, 해석 8·21)

**Files:**
- Modify
  - `src/back/src/main/java/dev/ondolithj/board/BoardController.java` — `BOARD` 에 `fields` 칸(해석 8), `JsonMapper` 주입, 레코드
  - `src/back/src/main/java/dev/ondolithj/board/PostsController.java` — `VIEW`·`Sort.sql` 바깥 SELECT, 레코드, `JsonMapper` 주입
- 시험: `board/PostsApiTest.java`(:217·:382·:519 + 새 넷), `board/BoardReadMatrixTest.java`(해석 21), `OpenApiFileTest.java`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: V15(Task 1), `BoardAccess.READABLE`·`postVisible`(2-B)
- Produces
  - `BoardController`
    - `record PublicField(String key, String label, String type, boolean required, boolean showInList, List<String> options)`
    - `record PublicBoard(String slug, String name, String skin, int perPage, boolean allowSecret, List<PublicField> fields, BoardCan can)`
  - `PostsController`
    - `PostItem(UUID id, String title, String authorName, Instant createdAt, int viewCount, boolean pinned, boolean secret, Map<String, Object> fields)`
    - `PostDetail(UUID id, String title, String bodyHtml, String authorName, Instant createdAt, Instant updatedAt, int viewCount, boolean pinned, boolean secret, Map<String, Object> customFields, PostCan can)`
    - 값 칸 OpenAPI: `type: object`, `additionalProperties` 가 있고 `false` 가 아니다(`OpenApiFileTest` 가 고정한다 — springdoc 이 `true`·`{}` 어느 꼴을 내도 된다)

- [ ] **Step 1: 실패하는 시험**
  - `PostsApiTest`(필드는 SQL 도우미 `field(board, key, type, required, showInList, options…)` 로 넣고, 글 값은 기존 `post(…, Map.of("custom_fields", …))` 꼴 — `::jsonb` 캐스트가 필요하면 도우미가 건다)
    - 기존 :217·:382·:519 를 해석 1 대로 바꾼다.
    - 「P2C_8_목록_열_둘을_더해도_질의_수가_같고_board_fields_문장은_하나다_익명과_로그인_둘_다」(P2B_1 꼴)
      - 게시판 둘(글 1개·30개)에 목록 표시 필드 둘과 목록 밖 필드 하나를 두고, 글마다 세 값을 넣는다.
      - 익명·회원 모두 이렇다.
        - `%bd AS MATERIALIZED%` 증분이 3 이다.
        - `%board_fields%` 증분이 1 이다(1개·30개 같음).
        - `ActorQuery` 증분은 0·1 이다.
      - 같은 게시판의 정의 API 한 번은 `%FROM boards%` 1·`%board_fields%` 1 이다.
    - 「목록_fields_는_목록_표시_필드의_지금_값만이고_필드가_없으면_빈_객체」
      - 항목 `fields` 키가 목록 표시 둘뿐이다. 목록 밖 필드와 정의 없는 키 `gone` 은 없다.
      - 필드 없는 게시판의 항목 `fields` 는 `{}` 이고(null 아님), 정의 API `fields` 는 `[]` 다.
    - 「P2C_5_보기의_custom_fields_는_지금_정의된_키만」(`color` 는 목록 밖 필드다)
      - `{color, gone}` → `{color}`
      - SQL 로 `color` 정의를 지우면 `{}` 이고, DB 값은 그대로다.
    - 「정의_API_의_fields_는_순서_키_순이고_칸이_정확하다」 — 칸 `key, label, type, required, show_in_list, options` 정확히(`id`·`sort_order` 없음), 순서는 `sort_order, key` 다.
  - `BoardReadMatrixTest`: 해석 21 의 고정 데이터와 세 시험의 단언
  - `OpenApiFileTest`
    - `PublicBoard` 칸에 `fields`(`PublicField` `$ref` 배열), `PublicField` 칸
    - `PostItem` 에 `fields`, `PostDetail` 에 `custom_fields`(둘 다 `type` object, `additionalProperties` 가 있고 `false` 가 아니다)
- [ ] **Step 2: Red** — `-Dtest='PostsApiTest,BoardReadMatrixTest'`. Expected: 칸이 없다(이름 단언·값 표지 단언 실패).
- [ ] **Step 3: 구현 → Green** — `-Dtest='PostsApiTest,BoardReadMatrixTest,OpenApiFileTest'`, `gen:api`·`typecheck`. Expected: 실패 0. `BoardReadMatrixTest` 의 클래스 시간을 스크래치에 적는다(R2-18 — 2-B 15.30초).
- [ ] **Step 4: 변이**(하나씩)
  - 목록 부질의의 `f.show_in_list` 빼기 → 「목록_fields_는…」 Red
  - 보기가 `p.custom_fields` 를 그대로 내보내기 → P2C_5 Red, 시험 표 `gone-` Red
  - 목록 값을 쪽 질의 밖의 문장 하나(`SELECT id, custom_fields FROM posts WHERE id = ANY(?)` 뒤 Java 로 거르기)로 → P2C_8 의 `%board_fields%`·문장 수 Red
  - `COALESCE` 빼기 → 빈 객체 시험 Red
  - 보기 부질의를 `show_in_list` 필드만으로 → P2C_5 의 `color`(목록 밖으로 둔다) Red
- [ ] **Step 5: 커밋** `필드 3: 읽기 — 정의 API 의 fields, 목록의 fields(목록 표시 필드만)·보기의 custom_fields(지금 정의된 키만)를 기존 문장의 부질의로, 시험 표가 값까지 술어를 본다`

### Task 4: 쓰기 — 작성·수정의 병합, 총량 422 (스펙 4.4 값 검증기 호출, BQ18·BQ19, P2C-2·3·5 수정·7, 해석 3·5·9, Review Focus 1·2·3)

**Files:**
- Modify: `src/back/src/main/java/dev/ondolithj/board/PostsController.java`
  - `PostInput`
  - `checked`, `FIND_MINE`
  - 작성·수정
  - `defs`, 제약 판별
- 시험: `board/PostsApiTest.java`(새 일곱), `OpenApiFileTest.java`(`PostInput`)
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: `CustomFields.merge`·`Def`(Task 1), Task 3 의 보기 `custom_fields`(시험이 읽는다)
- Produces
  - `record PostInput(String title, String bodyHtml, Boolean secret, @Schema(type = "object", additionalProperties = Schema.AdditionalPropertiesValue.TRUE) JsonNode customFields)`
  - `private List<CustomFields.Def> defs(UUID boardId)` — 해석 9
  - `private static Saved checked(PostInput in, boolean secretOk, List<CustomFields.Def> defs, ObjectNode existing)` — `Saved` 에 `String customFields`(병합 결과 JSON) 칸을 더한다.
  - `FIND_MINE` → `record Mine(boolean secretOk, UUID boardId, String customFields)`
  - 제약 판별은 Task 2 의 `CustomFields.violates` 를 쓴다.
  - 작성 INSERT 칸에 `custom_fields`(`CAST(? AS jsonb)`), 수정 UPDATE 에 `custom_fields = CAST(? AS jsonb)`
    - `posts_custom_fields_shape` 위반 → 422 `errors["custom_fields"]` 「16,384바이트 이하」
    - 작성의 `23503`(2-B 해석 13)은 그대로다.

- [ ] **Step 1: 실패하는 시험** — `PostsApiTest`(공개 프리셋 게시판, 회원 W)
  - 「P2C_2_모르는_키는_custom_fields_점_키이고_꼴이_아닌_키는_custom_fields_이며_형_위반은_422」
    - 모르는 키 `zz` → `errors["custom_fields.zz"]` 「알 수 없는 항목입니다」
    - `{"__proto__": 1}` → `errors` 키가 `custom_fields` 하나다.
    - 다음 칸은 각각 `errors["custom_fields.<key>"]` 「올바른 값이 아닙니다」다.
      - number 의 `"1"`
      - select 의 선택지 밖
      - date `2026-02-30`
      - url `javascript:alert(1)`
      - multiselect 중복·선택지 밖
    - 거절마다 글 행 수가 그대로다.
  - 「값의_NUL_짝_없는_서로게이트_1e400_중첩_객체는_500_이_아니라_422」(Review Focus 2) — HTTP 본문 글자로 `"a\u0000b"`·`"\ud800"`·`1e400`·`{"x":{"y":1}}` 를 보낸다. 앱 `JsonMapper` 를 지난 실제 경로다.
  - 「P2C_3_필수가_없거나_빈_문자열_빈_배열_false_면_422_수정에서_보내지_않으면_기존_값으로_204」
    - 필수 text·multiselect·checkbox 를 둔다.
    - 작성에서 칸 없음·`""`·`[]`·`false` → 각각 「입력해 주세요」
    - 모두 채워 201 을 받은 뒤, `custom_fields` 없이 제목만 고치면 204 이고 DB 값이 그대로다.
  - 「비워_둔_선택_칸의_null_은_201_이고_수정의_null_은_키를_뺀다」(Review Focus 1)
    - 선택 url·date·number·select 를 모두 `null` 로 → 201, 값 `{}`
    - 값을 넣은 뒤 `{"site": null}` 로 고치면 그 키만 빠진다.
  - 「custom_fields_가_빠지거나_null_이면_작성은_빈_객체_수정은_그대로이고_객체가_아니면_422」(해석 3)
    - 빠짐·`null` 의 작성 → `{}`
    - 수정 → 그대로
    - `[]`·`"x"` → `errors["custom_fields"]`
  - 「P2C_5_필드를_지워도_값이_남고_수정이_그_키를_보내지_않아도_남는다」
    - `color` 값으로 쓴 뒤 A-306 API(admin)로 `color` 를 지운다.
    - 작성자가 다른 필드만 보내 고치면 204 이고, DB 에 `color` 가 남는다. 보기에는 없다.
  - 「P2C_7_병합_결과_16385바이트는_422_이고_16384바이트는_201」
    - text 필드 `t` 하나 — PG 텍스트는 `{"t": "` + s + `"}` 라 9 + n 바이트다.
    - n = 16,375 → 201 이고, `SELECT octet_length(custom_fields::text)` 가 16,384 다.
    - n = 16,376 → 422 「16,384바이트 이하」이고 행이 없다.
    - 수정으로 넘겨도 422 이고 값이 그대로다.
  - 「압축_JSON_으로는_이하지만_PG_텍스트로는_넘는_값도_422」(Review Focus 3)
    - text 필드 둘을 둔다. Jackson 압축 출력 바이트가 16,384 이하이고 PG 텍스트가 넘도록 길이를 고른다.
    - 시험 안에서 `JsonMapper` 로 압축 바이트를 재어 그 전제를 단언하고, 기대는 422 다.
  - `OpenApiFileTest`: `PostInput` 칸 `title, body_html, secret, custom_fields`, `custom_fields` 는 object·`additionalProperties` 가 있고 `false` 가 아니다.
- [ ] **Step 2: Red** — `-Dtest='PostsApiTest'`. Expected: 모르는 키가 그대로 지나 201, 필수가 없다, 총량이 500.
- [ ] **Step 3: 구현 → Green** — `-Dtest='PostsApiTest,OpenApiFileTest,CustomFieldsTest'`, `gen:api`·`typecheck`. Expected: 실패 0. 2-B 의 `PostsApiTest` 기존 시험이 바뀌지 않고 지난다.
- [ ] **Step 4: 변이**(하나씩)
  - 병합 없이 요청 `customFields.toString()` 저장 → P2C_2 모르는 키 201 Red
  - 수정이 `{}` 위에 병합 → P2C_3 「보내지 않으면 기존 값」·P2C_5 Red
  - 작성의 `defs` 를 빈 목록으로 → P2C_2·P2C_3 Red
  - `posts_custom_fields_shape` 처리 빼기 → P2C_7 500 Red
  - 처리 대신 Java 압축 바이트 미리 재기만 → Review Focus 3 시험 500 Red
  - 작성의 catch 가 `violates` 대신 모든 `DataIntegrityViolationException` 을 422 로 → 2-B 「작성_중_게시판이_지워지면_500_이_아니라_404」 Red
- [ ] **Step 5: 커밋** `필드 4: 쓰기 — 작성·수정이 CustomFields.merge 하나로 custom_fields 를 쓴다(모르는 키 422·보내지 않은 키 그대로·null 은 키 빼기), 총량은 PG 가 잰 16,384바이트로 422`
- [ ] **Step 6: 묶음 A 끝 — 백엔드 전체** `cd src/back && nice -n 19 mise x -- ./mvnw -q -B test`.
  - 통과·실패 숫자를 적는다(2-B 기준 920).
  - `BoardReadMatrixTest` 클래스 시간을 적는다.
  - 해석 1 표 밖의 기존 시험이 깨지면 멈추고 보고한다.

## 프런트 — 묶음 B(화면·마감)

### Task 5: 공개 화면 — 동적 폼·값 표시, 쓰기·수정·목록·보기 (스펙 4.4 표시·동적 폼, P2C-9, 해석 10~16·22, Review Focus 1·4·5)

**Files:**
- Create
  - `src/front/src/shared/lib/customFields.ts`, `customFields.test.ts`
  - `src/front/src/shared/ui/CustomFieldsForm.tsx`, `CustomFieldsForm.test.tsx`
  - `src/front/src/shared/ui/CustomFieldValue.tsx`, `CustomFieldValue.test.tsx`
- Modify
  - `src/front/src/features/boards/PostEditPage.tsx`·`BoardListPage.tsx`·`PostView.tsx`
  - 시험 `PostEditPage.test.tsx`·`BoardListPage.test.tsx`·`PostView.test.tsx` — 새 시험만, 기존 단언은 그대로
  - `tests/html-sinks.test.sh` — `EXCEPTIONS` 한 줄(해석 13)

**Interfaces:**
- Consumes: `schema.d.ts` 의 `PublicField`·`PublicBoard.fields`·`PostItem.fields`·`PostDetail.custom_fields`·`PostInput.custom_fields`(Task 3·4), `linkHref`, `useSave.fieldErrors`, RHF `UseFormReturn`
- Produces
  - `customFields.ts`(zod 를 가져온다 — 동적 폼만 쓴다)
    - `export type FieldDef = components["schemas"]["PublicField"]`
    - `export type FieldValue = string | boolean | string[]`
    - `export const slot = (i: number) => \`f${i}\`` — RHF 이름은 `` `cf.${slot(i)}` ``
    - `export function initialValues(defs: FieldDef[], existing?: Record<string, unknown>): Record<string, FieldValue>` — 해석 12. 값은 `Object.hasOwn` 으로 읽는다.
    - `export function toPayload(defs: FieldDef[], values: Record<string, FieldValue>, dirty: Record<string, unknown> | undefined): Record<string, unknown>` — 해석 11
    - `export function customFieldsSchema(defs: FieldDef[])` — `z.object`(키 `f<i>`). 필수 빈 값은 「입력해 주세요」, `number` 가 비지 않았는데 유한한 수가 아니면 「올바른 값이 아닙니다」. 그 밖은 서버가 본다(편의).
    - `export function errorSlot(defs: FieldDef[], serverKey: string): number | null` — `custom_fields.<key>` → 순번. 짝이 없으면 null.
  - `CustomFieldsForm({ defs, form, errors }: { defs: FieldDef[]; form: UseFormReturn<any>; errors: Record<string, string> })`
    - 칸마다 라벨(필수면 뒤에 글자 「(필수)」), id `cf-<i>`, `aria-invalid`·`aria-describedby="cf-<i>-error"`
    - 오류는 클라이언트(zod) 또는 `errors["custom_fields.<key>"]` 다.
    - 타입별 분기 하나
      - `text` → `Input`
      - `textarea` → `<textarea>`
      - `number` → `Input type="number"`(글자로 쥔다)
      - `select` → `<select>`(맨 앞 「선택 안 함」 `""`)
      - `checkbox` → 체크 하나
      - `multiselect` → `<fieldset><legend>` + 선택지마다 체크(`flex flex-wrap`, 처음 값이 배열이라 선택지가 하나여도 배열)
      - `date` → `Input type="date"`
      - `url` → `Input type="url"`
    - 머리 줄 `#cf-error`(해석 16), 라벨·선택지는 `[overflow-wrap:anywhere]`
  - `CustomFieldValue({ type, value }: { type: string; value: unknown })`, `fieldValue(values: Record<string, unknown> | undefined, key: string): unknown` — 해석 13. zod·`customFields.ts` 를 가져오지 않는다.
  - `PostEditPage`
    - 폼 정의 사본은 `useState(() => board.fields ?? [])`(해석 10)다.
    - 스키마는 `postSchema.extend({ cf: customFieldsSchema(defs) })`, `defaultValues.cf = initialValues(defs, post?.custom_fields)` 다.
    - 보낼 본문은 `{ title, body_html, secret, ...(Object.keys(cf).length ? { custom_fields: cf } : {}) }` 다(`cf = toPayload(defs, values.cf, form.formState.dirtyFields.cf)`).
    - `focus` 는 `body_html` → 편집기, `custom_fields*` → `errorSlot` 이 있으면 `form.setFocus("cf.f<i>")` 아니면 `#cf-error`, 그 밖 → 그대로다.
    - `<CustomFieldsForm>` 은 비밀글 칸과 본문 사이에 둔다.
  - `BoardListPage`: 해석 14. 목록 표시 정의는 `board.fields`, 값은 `fieldValue(item.fields, key)` 다.
  - `PostView`: 해석 15.

- [ ] **Step 1: 실패하는 시험**
  - `customFields.test`
    - 「처음_값은_지금_타입과_맞는_값만이고_나머지는_빈_칸」 — 해석 12 의 짝마다 한 칸
      - 선택지에서 빠진 `select` 값
      - text 였다가 number 가 된 `"abc"`
      - `constructor`·`prototype` 키에 기존 `{}` → 빈 글자(함수 아님)
    - 「보내는_값은_고친_칸만이고_빈_값은_null_수는_수」
      - dirty 가 없으면 `{}` 다.
      - dirty `f0`(빈 url) → `{site: null}`
      - `f1`(number `"12"`) → `12`
      - `f2`(multiselect `[]`) → `null`
    - 「스키마는_필수와_수_꼴만_본다」
  - `CustomFieldsForm.test`
    - 「타입_여덟을_제_입력으로_그리고_필수는_글자로_표시」 — 역할·`type` 속성을 단언한다. 「(필수)」는 글자다.
    - 「키가_constructor_prototype_secret_인_필드도_채워지고_오류가_제_칸에_붙는다」(해석 10)
      - 세 칸에 입력하면 `toPayload` 결과가 `{constructor: "a", prototype: "b", secret: "c"}` 다.
      - `errors["custom_fields.secret"]` 가 그 칸의 `aria-describedby` 로 읽힌다.
      - 문서에 `id="secret"` 인 요소가 없다.
    - 「짝_없는_서버_오류는_머리_줄_글자로_보이고_초점이_간다」(Review Focus 5)
      - `errors["custom_fields.gone"]` → 「게시판 항목이 바뀌었습니다. 새로 고침하세요」
      - `errors["custom_fields"]` 「16,384바이트 이하」 → 그 글자
      - 정의가 없어도 그린다.
    - 「라벨과_선택지는_줄바꿈된다」 — `[overflow-wrap:anywhere]`, 선택지 묶음 `flex-wrap`
  - `CustomFieldValue.test`
    - 「P2C_9_값은_글자로만_그리고_url_은_linkHref_를_지난_것만_링크」
      - 값 `<img src=x onerror=alert(1)>` 이 글자로 보이고 `img` 요소가 없다.
      - `url` 의 `javascript:x` 는 링크가 아닌 글자다.
      - `https://x.test/` 은 `href` 가 그 값인 링크다.
    - 「실제_모양으로_그린다_배열이_아닌_값에_join_하지_않고_날짜는_글자_그대로」(Review Focus 4)
      - multiselect 타입의 문자열 → 글자
      - text 타입의 배열 → 「a, b」
      - `true` → 「예」
      - 객체 → 아무것도 없음
      - date `2026-02-28` → 글자 그대로
    - 「fieldValue_는_자기_칸만_읽는다」 — `fieldValue({}, "constructor") === undefined`
  - `PostEditPage.test`
    - 「필드가_있으면_폼에_나오고_고친_값만_custom_fields_로_보낸다」 — 본문 `toEqual({ title, body_html, secret: false, custom_fields: { color: "파랑" } })`
    - 「비워_둔_선택_칸은_null_로_보내고_저장된다」(Review Focus 1) — url·date 를 채웠다 지우면 `null` 이다.
    - 「수정의_맞지_않는_옛_값은_빈_칸이고_손대지_않으면_보내지_않는다」(Review Focus 4, 해석 12)
      - 선택 number 의 옛 값 `{n: "abc"}` → 칸이 비어 있고, 제목만 고쳐 저장하면 본문에 `custom_fields` 가 없다.
      - 필수 number 의 옛 값 `"abc"` → 칸이 비어 있고, 저장하면 칸 옆에 「입력해 주세요」가 보이며 요청이 나가지 않는다.
    - 「서버_422_custom_fields_점_키는_그_칸_옆이고_초점이_간다」
    - 「필드가_없는_게시판은_custom_fields_를_보내지_않는다」 — 기존 :100·:115·:146 이 그대로 지나는 것과 같은 뜻을 이름으로 둔다.
    - 「게시판_정의가_다시_읽혀도_폼의_칸은_그대로다」(해석 10) — 쿼리 데이터를 바꿔도 칸 이름표가 그대로다.
  - `BoardListPage.test`
    - 「P2C_9_목록_표시_필드는_제목_아래_라벨_값이고_글자로_그린다」
    - 「fields_가_없는_응답도_그린다」 — 정의·항목에 `fields` 가 없다(E2E 모의와 같은 꼴).
  - `PostView.test`
    - 「P2C_9_지금_필드의_값을_정의_순서로_dl_에_글자로」
    - 「PostView_BoardListPage_CustomFieldValue_는_동적_폼과_zod_를_가져오지_않는다」(해석 22, 2-B 의 소스 대조 꼴)
  - `html-sinks`: 예외 줄 없이 `bash tests/html-sinks.test.sh` 가 `CustomFieldValue.tsx: href={` 로 실패함을 본 뒤 줄을 더한다.
- [ ] **Step 2: Red** — `npx vitest run src/shared/lib/customFields.test.ts src/shared/ui/CustomFieldsForm.test.tsx src/shared/ui/CustomFieldValue.test.tsx src/features/boards`. Expected: 모듈 없음·칸 없음.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `npm run typecheck` + `bash tests/html-sinks.test.sh`. Expected: 실패 0. 2-B 의 `features/boards` 기존 시험이 바뀌지 않고 지난다.
  - 「고친_값만_custom_fields_로_보낸다」가 Red 로 남을 수 있다. RHF `formState` 는 Proxy 라, 그리는 중에 읽지 않은 `dirtyFields` 가 갱신되지 않을 수 있다(7.92 에서 그런지는 확인하지 않았다). 그러면 RHF 에 기대지 않는다. `toPayload` 의 셋째 인자를 `initialValues` 사본(이미 들고 있다)으로 바꾸고, 칸마다 값을 견준다(배열은 원소 비교). 고른 쪽을 결과 절에 적는다.
- [ ] **Step 4: 변이**(하나씩)
  - `CustomFieldValue` 가 `dangerouslySetInnerHTML` → P2C_9 Red(html-sinks 도 Red)
  - url 에서 `linkHref` 빼기 → P2C_9 Red
  - `fieldValue` 가 `values[key]` → 「fieldValue_는…」 Red
  - RHF 이름을 `` `cf.${def.key}` `` 로 → constructor 시험 Red
  - `toPayload` 가 dirty 를 보지 않고 모든 칸 → Review Focus 4 시험 Red
  - 빈 값을 `""` 로 → Review Focus 1 시험 Red
  - `PostView` 가 `CustomFieldsForm` 을 정적 import → 소스 대조 Red
- [ ] **Step 5: 커밋** `필드 5: 동적 폼(순번 이름·고친 칸만·빈 값 null)과 값 표시(글자로만, url 은 linkHref), 쓰기·수정·목록·보기에 필드`

### Task 6: A-306 화면·A-305 링크·작업 로그 이름표 (스펙 4.5, 해석 17·18·19)

**Files:**
- Create: `src/front/src/features/admin/BoardFieldsPage.tsx`, `BoardFieldsPage.test.tsx`
- Modify
  - `src/front/src/features/admin/AdminLayout.tsx` — `ADMIN_SCREENS` 한 줄, `path` 형에 `"boards/:id/fields"`
  - `BoardEditPage.tsx`(링크), `BoardEditPage.test.tsx`(새 하나)
  - `OplogPage.tsx`(`ACTIONS` 셋), `OplogPage.test.tsx`(새 하나)

**Interfaces:**
- Consumes: `schema.d.ts` 의 `FieldItem`·`FieldInput`(Task 2), `useSave`·`SaveAlert`·`ConfirmButton`(`ask`·`submit`)·`useNotice`, `nameSchema(100)`
- Produces
  - `export function BoardFieldsPage()` — `/admin/boards/:id/fields`
    - h1 「게시판 필드」, 링크 「게시판 설정」(→ `/admin/boards/:id`)
    - 목록 `<ul aria-label="필드 목록">` — 항목마다 라벨·키·타입 이름표·「필수」·「목록에 보임」(참일 때 글자)·「순서 N」, 단추 「고치기」·「지우기」
    - 폼 h2 는 「새 필드」/「필드 고치기」. 칸은 「키」·「라벨」·「타입」·「필수」·「목록에 보임」·「선택지(한 줄에 하나)」·「순서」, 단추는 「저장」이고 고치는 중이면 「새로 쓰기」가 더해진다.
    - 폼 값: `{ key, label, type, required, show_in_list, options: string(줄), sort_order: string }`
    - 보내는 본문: `{ key, label, type, required, show_in_list, options: 줄을 strip 해 빈 줄을 뺀 배열(선택형이 아니면 []), sort_order: sort_order === "" ? 0 : Number(sort_order) }`
    - zod(편의): 키 꼴·예약, 라벨 `nameSchema(100)`, 순서는 `MenusPage` 의 정수 글자 규칙. 문구는 서버와 같다.
    - 서버 422 는 칸 옆 오류다(`key`·`label`·`type`·`options`·`sort_order`). 409 는 `SaveAlert`(서버 `detail`)다.
    - 성공 뒤 `["admin", "board", id, "fields"]` 를 무효화하고 폼을 비운다.
    - 레이아웃: 목록 항목과 단추 줄은 `flex flex-wrap`, 라벨·키는 `[overflow-wrap:anywhere]`(2-A2 CI 교훈).
  - 문구는 해석 17·18·19 그대로다.

- [ ] **Step 1: 실패하는 시험**
  - `BoardFieldsPage.test`
    - 「목록은_서버_순서대로_라벨_키_타입_필수_목록표시를_글자로」
    - 「새_필드는_칸을_정확히_보내고_목록을_다시_읽는다」 — 본문 `toEqual({ key: "color", label: "색", type: "select", required: true, show_in_list: true, options: ["빨강", "파랑"], sort_order: 0 })`
    - 「선택지_칸은_고르기_타입일_때만_있고_다른_타입은_빈_배열을_보낸다」
    - 「고치기에서_타입이나_키를_바꾸면_저장_전에_묻고_같으면_묻지_않는다」(해석 17 문구)
    - 「지우기는_문구를_보이고_POST_하나_뒤_알림」 — 설명 「이미 쓴 글의 값은 남고 화면에만 보이지 않습니다」
    - 「서버_422_는_칸_옆이고_409_는_실패_알림」
    - 「목록과_단추는_줄바꿈된다」 — 클래스
  - `BoardEditPage.test` 「편집_화면은_board_manage_면_필드_관리_링크가_있고_새_게시판과_board_view_만이면_없다」
  - `OplogPage.test` 「게시판_필드_동작_셋의_이름표」(기존 「게시판 동작 넷의 이름표」 꼴)
- [ ] **Step 2: Red** — `npx vitest run src/features/admin/BoardFieldsPage.test.tsx src/features/admin/BoardEditPage.test.tsx src/features/admin/OplogPage.test.tsx`. Expected: 모듈 없음·링크 없음·이름표가 동작 키 그대로.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `src/features/admin/AdminLayout.test.tsx` + `npm run typecheck`. Expected: 실패 0.
- [ ] **Step 4: 변이** — 저장 단추의 `ask` 조건 빼기 → 해석 17 시험 Red(필드 값을 바꾼다는 경고는 사용자 보호라 하나만 건다). 판정은 서버다.
- [ ] **Step 5: 커밋** `필드 6: A-306 필드 편집 화면(키·타입 바꿈과 지우기는 묻는다), A-305 의 필드 관리 링크, 작업 로그 이름표 셋`

### Task 7: ▶ E2E·PR 2-C 경계 — 새 spec, 문서, 전체 시험·빌드·공개 점검·PR 메모 (P2C-1, 해석 23)

**Files:**
- Create: `src/front/e2e/fields.spec.ts`
- Modify
  - `docs/decisions.md`
  - `docs/appendix-a.md` — FR-502·FR-503 비고(2-C 구현)
  - `docs/appendix-b.md` — A-306 비고, P-203~P-206 비고에 필드
  - 스펙: 4.6 P2C-1~10 끝에 「결과(2-C): <시험 이름>」 한 줄씩, 13절에 해석 5(총량은 PG 텍스트)를 「결과(2-C)」로

**Interfaces:**
- Consumes: `installSite`·`loginAdmin`·`login`·`watch`(`stack.ts`), `adminPost`(`mailbox.ts`), `stack.sql`

- [ ] **Step 1: E2E** — `e2e/fields.spec.ts` 하나: 「관리자가 A-306 에서 필수 고르기 필드를 더하면 코드 수정 없이 쓰기 폼·목록·보기에 나오고, 320px 에서 가로 스크롤이 없다」(P2C-1)
  - 준비
    - `installSite`·`loginAdmin` 뒤 `adminPost` 로 공개 프리셋 게시판 `e2e-cf` 를 만든다.
    - 회원은 SQL 로 만든다(2-B 해석 27 꼴).
  - 관리자 화면
    - `/admin/boards/<id>` 에서 「필드 관리」로 간다.
    - 키 `color`, 라벨 「색」, 타입 「하나 고르기」, 선택지 「빨강」·「파랑」, 필수·목록에 보임을 넣고 저장한다.
    - 목록에 「색」이 보인다.
    - 둘째 필드로 선택 `url` 「누리집」(목록 밖)을 더한다.
  - 회원
    - `/board/e2e-cf/write` 에서 제목·본문을 넣는다.
    - 「색」 없이 저장하면 칸 옆에 「입력해 주세요」가 보인다(zod).
    - 「파랑」을 고르고 「누리집」은 비운 채 저장한다.
    - 보기에 「색」·「파랑」이 있고 「누리집」은 없다.
    - 목록 첫 줄 아래에 「색 파랑」이 있다.
  - 320px: 쓰기·목록·보기 세 화면에서 `scrollWidth - clientWidth ≤ 0` 이다(긴 라벨 하나 — 공백 없는 100자 — 를 SQL 로 바꿔 넣고 본다).
  - CSP 예외를 받지 않는다(`guard`).
- [ ] **Step 2: E2E 실행**
  - `cd src/back && nice -n 19 mise x -- ./mvnw -q -B -DskipTests package`
  - `cd src/front && nice -n 19 npx playwright test e2e/fields.spec.ts e2e/boards.spec.ts`
  - Expected: 실패 0. `boards.spec` 은 모의에 `fields` 가 없어도 그대로 지난다.
  - Red 확인은 하나로 한다: `PostEditPage` 에서 `<CustomFieldsForm>` 을 빼면 새 시험이 Red 다. 결과를 적고 되돌린다.
- [ ] **Step 3: 결정 문서** — `## Phase 2-C 구현 결과 (<날짜>)` 절을 「2-B 최종 검토」 뒤에 둔다. 담는 것:
  - 기본 사실
    - Task 별 커밋
    - 마이그레이션 `V15__board_fields.sql` 하나
    - 새 의존성 없음(`git diff main -- …` 빈 값)
  - 이 계획 「스펙 해석」 1~23 의 실제 결과
    - 해석 11·12·14 는 Ruling 후보다.
    - 해석 3 의 `null`·`NullNode` 와 Task 1 의 `1e400` 노드 종류를 사실로 적는다.
  - 바뀐 기존 시험: 해석 1 의 표와 `git diff main...HEAD --numstat` 으로 삭제가 있는 시험 파일 전부
  - 변이 결과: Task 별 개수, 처음부터 Green 이던 것과 대신한 변이
  - 수치
    - 시험 숫자
    - 묶음 크기: 기준선과 최종(`index`·`AdminGate`·`PostEditPage`). `index` 는 2-B 최종 308.35 kB 와 견준다.
    - `BoardReadMatrixTest` 걸린 시간
  - 대조
    - P2C-1~10 — 아래 대조표의 시험 이름
    - 계획 Review Focus 다섯
    - 원문 86 점검표 가운데 2-C 에 닿는 행
      - 2.6 읽기는 술어 — 값도 같은 행
      - 4.1 바인딩 — 키·값을 SQL 에 넣지 않음
      - 4.5 대량 할당 — 쓰는 길 하나
      - 4.8 본문 상한 1 MiB 안의 16,384바이트
      - 4.11 XSS — 글자로만
      - 7.3 목록 질의 상수
      - 3.7 보안 헤더 — 새 경로 단언 여부를 사실대로
  - 최종 검토에 넘길 것
    - 해석 16 의 새로 고침 손실(`ponytail:`)
    - 해석 9 의 정의·쓰기 경쟁
    - BQ18 비대칭이 「고친 칸」으로 줄었다는 사실(스펙 15절 5)
    - 2-B 최종 검토 Minor 그대로
    - 320px 는 클래스 단언과 로컬 E2E 뿐(Linux 글꼴은 CI 몫)
  - 2-G 에 넘기는 것
    - `CustomFields.merge` 에 `dropUnknown` 을 더하는 자리
    - `CustomFieldsForm`·`CustomFieldValue` 재사용(같은 부품 — P2G-8)
    - 정의 검사는 `BoardFieldsController.errors` 에 있다 — 2-G 가 예약 키만 바꿔 꺼낸다.
  - 사용자 확인 목록
    - 해석 11·12(옛 값)
    - 해석 14(목록 「열」)
    - 「Phase 2 결정」의 「사용자 확인 전」 항목 그대로
- [ ] **Step 4: 전체 시험·빌드**
  - 명령
    - `nice -n 19 mise run test`
    - `nice -n 19 mise run e2e`(전체 — PR 경계에서 한 번)
    - `cd src/front && nice -n 19 npm run build`
  - 셸·백엔드·프런트·E2E 의 통과·실패 숫자를 적는다. 못 돌린 것은 「미실행」과 이유를 적는다.
  - 빌드는 「larger than 500 kB」 0줄이어야 한다. `index`·`AdminGate`·`PostEditPage` 증분을 적는다.
  - 계획에 없던 기존 시험이 깨지면, 고치기 전에 멈추고 보고한다.
- [ ] **Step 5: 공개 점검**
  - `bash scripts/check-public.sh $(git diff --name-only main...HEAD)` 가 exit 0 이다.
  - `git config user.email` 이 noreply 다.
  - 스크래치·`dist/`·`test-results/` 를 정리한다.
- [ ] **Step 6: 커밋** `필드 7: E2E fields.spec, 2-C 구현 결과를 결정 문서로, 부록 A·B, 스펙 완료 기준 결과`
- [ ] **Step 7: 완료 기준 대조** — P2C-1~10 이 모두 시험 이름을 가진다. 빈 줄이 있으면 그 시험을 먼저 만든다.
- [ ] **Step 8: advisor** — 커밋한 뒤, 끝났다고 말하기 전에 부른다.
- [ ] **Step 9: PR 본문 초안**(주 세션에 넘긴다 — push·PR 은 사용자 승인 뒤). 반드시 넣는 것:
  - 맨 위: 사용자 확인 전
    - 해석 11·12 — 타입·선택지가 바뀐 뒤 수정 폼은 맞지 않는 옛 값을 빈 칸으로 보이고, 손대지 않으면 값이 남는다.
    - 해석 14 — 목록의 필드는 열이 아니라 제목 아래 「라벨 값」 줄이다.
  - 머지된 동작 변경
    - A-306(`/admin/boards/:id/fields`, `board.manage`)
    - 쓰기·수정 폼·목록·보기에 필드
    - 모르는 키는 422(BQ18)
    - 지운 필드의 값은 남고 보이지 않는다
    - 작업 로그 셋
  - 메모리 측정은 2-G 뒤에 한다
  - 묶음 크기 한 줄
  - 끝에 `🤖 Generated with [Claude Code](https://claude.com/claude-code)`

---

## 완료 기준 대조표 (스펙 4.6)

| 기준 | 시험 | Task |
|---|---|---|
| P2C-1 A-306 → 폼·목록·보기(E2E) | `fields.spec` 하나 | 7 |
| P2C-2 모르는 키·키 꼴·형 위반 422 | `PostsApiTest` 「P2C_2_…」, `CustomFieldsTest` 표·「모르는_키…」 | 1·4 |
| P2C-3 필수 422, 수정에서 보내지 않으면 204 | `PostsApiTest` 「P2C_3_…」, `CustomFieldsTest` 「필수는_병합_결과로_본다」 | 1·4 |
| P2C-4 예약 키·409(동시)·선택지 422 | `BoardFieldsApiTest` 「P2C_4_…」 둘 | 2 |
| P2C-5 지운 필드 값이 남고 보기에 없다 | `PostsApiTest` 「P2C_5_보기의…」·「P2C_5_필드를_지워도…」, `CustomFieldsTest` 「지운_필드의_옛_값은…」 | 1·3·4 |
| P2C-6 타입 변경 204·`type_changed`·로그 셋·값 없음 | `BoardFieldsApiTest` 「P2C_6_…」 | 2 |
| P2C-7 16,385바이트 422 | `PostsApiTest` 「P2C_7_…」·「압축_JSON_으로는…」 | 4 |
| P2C-8 목록 열 둘을 더해도 질의 수 같음 | `PostsApiTest` 「P2C_8_…」 | 3 |
| P2C-9 값이 글자로·`javascript:` 링크 아님 | `CustomFieldValue.test`·`BoardListPage.test`·`PostView.test` 「P2C_9_…」 | 5 |
| P2C-10 타입 8 × 맞음·틀림·없음·null | `CustomFieldsTest` 「P2C_10_…」 | 1 |

## 묶음 경계 제안(구현 에이전트가 한 번에 돌리는 단위)

| 묶음 | Task | 산출물 | 묶음 끝의 확인 |
|---|---|---|---|
| A 백엔드 | 1·2·3·4 | V15·검증기, A-306 API, 읽기 칸·시험 표, 쓰기 병합·총량 | 백엔드 전체(Task 4 Step 6) |
| B 프런트·마감 | 5·6·7 | 동적 폼·값 표시·공개 화면 넷, A-306 화면, E2E·문서·PR | 전체(`mise run test`·`mise run e2e`·빌드) |

- 차례는 바꾸지 않는다.
  - Task 2·3·4 는 Task 1 의 V15·`CustomFields` 를 쓴다.
  - Task 4 의 P2C-5 는 Task 2 의 삭제 API 와 Task 3 의 보기 `custom_fields` 를 읽는다.
  - Task 5 는 Task 3·4 의 `schema.d.ts`, Task 6 은 Task 2 의 것에 기댄다.
  - Task 7 의 실제 jar 는 Task 1~4 를 담아야 한다.
- 묶음 A 의 시험 실행은 Task 마다 자기 클래스뿐이다(`BoardReadMatrixTest` 는 Task 2·3 에서 돈다 — 소스 대조와 값 표지). 백엔드 전체는 Task 4 끝 한 번이다.

## 자체 검토

1. **스펙 범위** — 4절 2-C 를 Task 1~7 이 덮는다.
   - 4.2: Task 1.
   - 4.3: 관리 넷은 Task 2. 정의 API·목록·보기는 Task 3. 작성·수정은 Task 4.
   - 4.4
     - 정의 검사는 Task 2, 값 검증기는 Task 1, 병합 호출·총량은 Task 4.
     - 표시는 Task 5, 동적 폼은 Task 5.
   - 4.5: Task 6. 4.6: 위 대조표. 1.8 로그 셋·1.9 분류: Task 2. 1.6 값 표지: Task 3.
   - 경계: 필드 정렬·필터·회원 항목·측정은 어느 Task 에도 없다 — 의도다.
2. **보안 Red**(변이를 거는 곳)
   - 값 검증 우회(타입 강제·NUL·서로게이트·무한·중첩·모르는 키·키 꼴·필수·사본): Task 1
   - 정의 권한(`BOARD_MANAGE`)·재인증 분류·예약 키·키 꼴·주소 묶음·선택지 총량·로그에 값 없음: Task 2
   - 값이 술어를 따름·지금 정의만·목록 표시만·문장 수: Task 3
   - 쓰는 길 하나·병합 위치·총량(PG 기준)·제약 이름: Task 4
   - 글자로만·`linkHref`·`hasOwn`·순번 이름·고친 칸만·빈 값 null·공개 묶음 import: Task 5
   - 필드 편집이 기존 글 값을 깨지 않음: Task 2(DB 값 그대로) + Task 5(손대지 않은 저장이 보내지 않음)
3. **이름 일치** — Task 사이에서 맞춘 이름
   - shared: `CustomFields.KEY`·`TYPES`·`Def`·`merge`·`UNKNOWN`·`REQUIRED`·`INVALID`(Task 1 → 2·4), `CustomFields.violates`(Task 2 → 4)
   - board
     - `BoardFieldsController.NOT_FOUND`·`RESERVED`·`FieldItem`·`FieldList`·`FieldInput`·`FieldCreated`(Task 2 → 6)
     - `BoardController.PublicField`·`PublicBoard.fields`(Task 3 → 5)
     - `PostsController.PostItem.fields`·`PostDetail.customFields`(Task 3 → 5), `PostInput.customFields`·`defs`·`checked`·`Mine`(Task 4)
   - 제약 이름: `posts_custom_fields_shape`·`board_fields_options_shape`(Task 1 → 2·4)
   - 작업 로그: `BOARD_FIELD_CREATE`·`_UPDATE`·`_DELETE`(Task 2 → 6 이름표)
   - 프런트
     - `customFields.ts` 의 `FieldDef`·`FieldValue`·`slot`·`initialValues`·`toPayload`·`customFieldsSchema`·`errorSlot`
     - `CustomFieldsForm`, `CustomFieldValue`·`fieldValue`(Task 5)
     - `BoardFieldsPage`, 키 `["admin", "board", id, "fields"]`(Task 6)
4. **기존 호출처**
   - `PublicBoard`·`PostItem`·`PostDetail` 생성은 처리기 하나씩이다(Task 3).
   - `PostInput` 을 만드는 곳은 Jackson 뿐이다(Task 4).
   - `FIND_MINE` 은 수정 하나가 쓴다(Task 4).
   - `ADMIN_SCREENS` 의 `path` 형이 넓어진다(Task 6).
   - E2E 모의 `BOARD` 는 `fields` 없이 그대로 지난다(해석 1).
5. **분량** — Task 일곱이다. 시그니처·SQL 의 핵심 조건·시험 이름·단언·명령만 적었다. SQL 은 V15 와 읽기 부질의 셋만 옮겼다(제약 이름과 `COALESCE`·`?` 금지가 결정이라서).
