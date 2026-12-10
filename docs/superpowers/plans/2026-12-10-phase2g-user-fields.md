# Phase 2-G 회원 프로필 항목(FR-215 — A-406·가입·내 정보·A-402 값) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 관리자는 A-406 에서 회원 프로필 항목(타입 8종·필수·선택지·순서)을 정의한다. 방문자는 가입(P-103, 세 갈래)에서, 회원은 내 정보(P-108)에서 그 항목에 값을 넣는다. 운영자는 A-402 상세에서 지금 정의된 항목의 값을 읽기만 한다. 값을 쓰는 길은 2-C 의 `CustomFields.merge` 하나이고, 회원 항목은 모르는 키를 조용히 버린다.

**Architecture:**
- 마이그레이션은 `V19__user_fields.sql` 하나다(`user_fields` 표, `users.custom_fields` 칸). **새 의존성은 없다.**
- 새 백엔드 파일 둘
  - `admin/UserFieldsController` — A-406 정의 API 넷(`@AdminPermission(USER_UPDATE)`).
  - `account/ProfileFieldsController` — 공개 정의 `GET /api/user-fields`, 내 값 `GET·POST /api/me/fields`, 가입이 함께 쓰는 정의 읽기 `defs(JdbcClient)`.
- 고치는 백엔드 파일
  - `shared/CustomFields` — `merge` 에 `boolean dropUnknown`, 정의 검사 `defErrors` 를 `BoardFieldsController.errors` 에서 옮긴다.
  - `board/BoardFieldsController` — `errors` 가 `defErrors` 에 위임하는 한 줄이 된다(동작 그대로).
  - `account/SignupController` — 세 갈래 모두 칸 검사와 함께 `custom_fields` 를 검증하고 INSERT 에 싣는다.
  - `admin/UsersController` — A-402 상세의 사용자 행 문장에 값 부질의를 더한다(질의 수 그대로).
  - `shared/OperationLog` — `user.field_*` 셋.
- 프런트
  - `shared/ui/CustomFieldsForm`(머리 줄 문구 prop)을 `SignupPage`·`MePage` 가 그대로 쓴다. 타입 분기를 새로 만들지 않는다.
  - `UserDetailPage` 는 2-C `CustomFieldValue` 로 값을 글자로 그린다.
  - A-406 화면은 `BoardFieldsPage` 의 본문을 `FieldDefsPage({ kind })` 로 꺼내 두 화면이 함께 쓴다(해석 15).
- `@BoardScope`·`BoardAccess` 를 쓰는 처리기가 없다. 그래서 읽기 시험 표(`BoardReadMatrixTest`)의 경로 열과 미사용 WARN 집합({})은 그대로다.

**Tech Stack:** Spring Boot 4.1.2, Java 25, Spring Security 7.1.2, PostgreSQL 18(jsonb), Jackson 3(`tools.jackson`), springdoc 3.2.0(시험 전용), React 19.3.1, React Router 8.5.1, TanStack Query 5.107.1, react-hook-form·zod(2-C 그대로), Vitest 5.1.0, Playwright 1.65.0. 판은 2-F 와 같고 바꾸지 않는다.

**Spec:** `docs/superpowers/specs/2026-12-07-phase2-boards-design.md`
- 범위: **8절 2-G**(8.1~8.6, P2G-1~9)
- 함께 보는 절
  - 1.1 자리(`account → board` import 금지, 검증기는 `shared`), 1.7 API 관례, 1.8 `user.field_*`, 1.9 NOT_TARGETS(`/user-fields` 셋)
  - 4.2~4.4 2-C 정의 검사·값 검증기·표시 규칙, 4.6 P2C-2·P2C-7·P2C-9 의 시험 꼴
  - 9절 S-20·S-21·S-26·S-28·S-34, 11절 「2-G 의 회원 값은 A-401 목록에 보이지 않는다」, 12절 8(1-E3 가입 시험 단언 무변경), 15절 1·5(줄인 곳·비대칭)
  - 부록 A FR-215, 부록 B P-103·P-108·A-402·A-406
- 결정 문서 `docs/decisions.md`(정본)
  - 「Phase 2 결정」 BQ1 (다), BQ18 (가), BQ19 (가)
  - 「Phase 2 스펙 해석…과 검토 반영」 13
  - 「Phase 2-C 구현 결과」의 「2-G 에 넘기는 것」과 2-C 최종 검토 M-1·M-4
  - 「Phase 2-F 구현 결과」의 「2-G 에 넘기는 것」(기준 숫자)
- 1-E 스펙 `docs/superpowers/specs/2026-12-05-phase1e-accounts-design.md` — 가입 세 갈래(7.4)·T2(새 주소·중복의 일 양)·T19(고정 레코드)·내 정보(4.2)
- 원문(읽기만)
  - `ondolith/docs/19-screen-io.md` A-406(3252행~)·P-103·P-108
  - `30-data-model.md` 「user_fields」(415행~)
  - `14-screen-flows.md` 3절 규칙 2·4
- Task 에이전트는 실행 세션이 준 지침 파일과 ledger(dev-rules·앞 Task 의 완료 줄)를 먼저 읽는다.

**메모리 측정은 이 PR 뒤 Phase 2 끝에 한 번 한다**(BQ10). 이 계획에 측정 Task 는 없다.

## Global Constraints

이어받는 것(2-F 계획 Global Constraints 를 줄였다)
- 저장소는 PUBLIC 이다. 시험 주소는 소문자 `*@ondolith.test`, 비밀번호는 `AuthFixture.PASSWORD` 다. 항목 키·값은 누가 봐도 시험 값이다(`region`·「서울」·`p2g-mark`).
- TDD 로 한다. Red 를 눈으로 본 뒤 구현한다. 단언 완화·skip 은 금지다. 바뀌는 기존 시험은 해석 1 의 표에 있는 것뿐이고, 새 정확한 값으로 고친다. **표 밖의 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.**
- **시험 이름은 글자로 시작한다**(`P2G_…`·한글). 숫자로 시작하지 않는다.
- **시험 범위(사용자 지시 — 속도·토큰 규칙)**
  - Task 는 자기 Step 이 적은 클래스·파일만 돌린다. API 모양을 바꾸는 Task 는 `OpenApiFileTest` 도 함께 돈다.
  - 백엔드 전체는 묶음 A 끝(Task 3 Step 6)에서 한 번, 프런트·E2E 전체는 Task 5 에서 한 번 돈다.
  - **변이는 보안 논리에만 건다** — 각 Task 의 「변이」 줄이 전부다. 대상:
    - 권한(`USER_UPDATE`)과 본인 행(`WHERE id = actor.id`)
    - 모르는 키 버림(대량 할당 방어)과 글 쪽 422 유지
    - 가입 검증이 계정 조회(INSERT)·BCrypt 보다 앞이라는 것, 계정 유무 비노출
    - XSS(값은 글자로만)와 `javascript:` 링크, 캐시 키(로그아웃이 지우는 자리)
  - 문구·배치에는 걸지 않는다. 처음부터 Green 인 보안 시험은 그 변이로 Red 를 한 번 본다.
  - **변이 원복에 `git checkout <파일>`·`git restore` 를 쓰지 않는다.** 같은 Task 의 커밋 전 변경까지 날아간다. 변이 전 사본을 스크래치에 두고 되돌린 뒤 `cmp`·`git diff --stat` 로 본다.
- 무거운 작업(빌드·Testcontainers·브라우저)은 한 번에 하나만, `nice -n 19` 로 돌린다.
- 시험 명령
  - 백엔드: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test -Dtest='<클래스,…>'`
  - 프런트: `cd src/front && nice -n 19 npx vitest run <경로…>`, 그다음 `npm run typecheck`
  - 셸: `bash tests/html-sinks.test.sh`
  - **E2E 는 jar 를 먼저 빌드한다**: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B -DskipTests package` 뒤 `cd src/front && nice -n 19 npx playwright test <spec>`. 빌드 없이 돌리면 앞 Task 의 서버로 돈다.
- 시험 postgres 는 `TestPostgres`(127.0.0.1)다. 새 시험도 `AuthFixture` 를 쓰고 컨테이너를 직접 만들지 않는다. 시험 HTTP 는 `127.0.0.1` 로 보낸다.
- **`user_fields` 는 전역 표다.** 정의 행을 넣은 시험은 그 시험의 `finally`(또는 `@AfterEach`)에서 `DELETE FROM user_fields` 로 지운다. 남기면 같은 클래스의 1-E3 가입 시험이 필수 항목 422 로 깨진다. 회원 값(`users.custom_fields`)을 바꾼 시험도 되돌린다.
- 불안정 시험(`MediaApiTest`·`InstallApiTest`·`SignupLimitTest`·`CommentLockTest` 시험 4·프런트 `MePage.test`·`useSave.test` 초점 시험, E2E `gallery.spec`·`layout.spec:134`)은 고치지 않는다. 실패하면 그 클래스만 한 번 다시 돌리고 결과를 적는다. **`MePage.test` 는 이 PR 이 고치는 파일이다** — 새 시험이 실패하면 불안정으로 넘기지 않고 원인을 본다.
- 오류는 Problem Details 다. 422 는 `errors{칸: 문구}`(평평한 맵), `detail` 은 코드 상수다. **JSON 은 요청·응답 모두 snake_case 다**(`custom_fields`·`sort_order`).
- 기록기를 부르는 처리기는 `@Transactional` 을 달지 않는다. 기록은 쓰기 뒤에 남긴다. **회원 값·라벨·선택지는 어떤 로그에도 남기지 않는다.**
- **API 모양을 바꾸는 커밋은 그 커밋 안에서 맞춘다.** `OpenApiFileTest` 를 고쳐 돌린 뒤 `cd src/front && npm run gen:api` 로 `openapi.json`·`schema.d.ts` 를 다시 만든다.
- **springdoc 은 스키마를 레코드의 짧은 이름으로 합친다**(`UsersController.UserDisplayNameInput` 주석). 새 레코드 이름은 「2-G 에서 정한 것」 표 그대로이고, 기존 `FieldItem`·`FieldInput`·`FieldList`·`FieldCreated`·`PublicField` 와 겹치지 않는다. `JsonNode` 칸은 `@Schema(implementation = Map.class)` 로 둔다 — `OpenApiFileTest` 가 `components/schemas/JsonNode` 가 없음을 단언한다.
- 작업 파일(빌드 출력·grep 결과·변이 사본)은 저장소 밖 스크래치에 두고, 끝나면 지운다.
- 커밋
  - 메시지는 Task 마다 적힌 `회원 항목 N: …`(한국어)다. 커밋 전에 `bash scripts/check-public.sh <바뀐 파일>` 이 exit 0 이어야 한다. push 하지 않는다.
  - 트레일러는 실행 세션 지시가 우선한다.
  - Task 마다 커밋하고, 실행 세션의 ledger 에 한 줄을 쓴다: `Task N: complete (commit <hash>) — <돌린 클래스·통과 수>, 변이 <Red 수>/<건 수>, Ruling <있으면 한 줄>`.

2-G 에서 정한 것
- 경로

  | 메서드·경로 | 표시 | 성공 | 오류(OpenAPI 응답 코드 집합) |
  |---|---|---|---|
  | `GET /api/admin/user-fields` | `@AdminPermission(USER_UPDATE)` | 200 `UserFieldList` | 200·401·403·429 |
  | `POST /api/admin/user-fields` | 같음 | 201 `Created`(`UsersController.Created` 재사용) | 201·400·401·403·409·422·429 |
  | `POST /api/admin/user-fields/{id}` | 같음 | 204 | 204·400·401·403·404·409·422·429 |
  | `POST /api/admin/user-fields/{id}/delete` | 같음 | 204 | 204·401·403·404·429 |
  | `GET /api/user-fields` | `@PublicApi`(`Actor` 를 받지 않는다) | 200 `ProfileFieldList` | 200 |
  | `GET /api/me/fields` | `@SignedIn` | 200 `MyFields` | 200·401 |
  | `POST /api/me/fields` | `@SignedIn` | 204 | 204·400·401·403·422 |
  | `POST /api/account/signup` | 그대로 | 그대로 204 | 그대로(422 설명에 `errors.custom_fields`·`errors['custom_fields.<키>']`) |
  | `GET /api/admin/users/{id}`(A-402) | 그대로 | + `custom_fields` | 그대로 |

- 레코드(OpenAPI 스키마 이름 = 레코드 이름, 칸은 snake_case 로 정확히 이것만)
  - `UserFieldItem(UUID id, String key, String label, String type, boolean required, List<String> options, int sortOrder)`
  - `UserFieldList(List<UserFieldItem> items)`
  - `UserFieldInput(String key, String label, String type, Boolean required, List<String> options, @Schema(implementation = Integer.class) BigDecimal sortOrder)` — `show_in_list` 없음(S-20)
  - `ProfileField(String key, String label, String type, boolean required, List<String> options)`, `ProfileFieldList(List<ProfileField> items)`
  - `MyFields(List<ProfileField> fields, @Schema(implementation = Map.class) Map<String, Object> values)`
  - `MyFieldsInput(@Schema(implementation = Map.class) JsonNode customFields)` — 받을 칸은 이것 하나
  - `SignupController.SignupInput(String email, String displayName, String password, @Schema(implementation = Map.class) JsonNode customFields)` — `toString` 은 그대로 가린다
  - `UsersController.UserFieldValue(String key, String label, String type, Object value)`, `UserDetail` 끝에 `List<UserFieldValue> customFields`
- 고정 문구(서버)
  - 예약 키 422 `errors.key` 「쓸 수 없는 키입니다」(2-C 와 같다 — `defErrors` 가 낸다)
  - 409 「같은 이름의 항목이 있습니다」, 404 「회원 항목을 찾을 수 없습니다」
  - 선택지 총량 422 `errors.options` 「선택지가 너무 깁니다(4,096바이트 이하)」, 값 총량 422 `errors.custom_fields` 「16,384바이트 이하」(2-C 와 같다)
  - `/me` 저장 0행 401 「로그인이 필요합니다」(`MeController.signedOut` 과 같은 몸)
- 예약 키(`UserFieldsController.RESERVED`): `id`·`email`·`password`·`display_name`·`is_active`·`is_admin`·`email_verified_at`·`custom_fields`(스펙 8.4 글자 그대로 — `users` 에 `is_admin` 칸은 없지만 원문 A-406 목록이라 둔다)
- 작업 로그 동작(target_type `user_field`, target_id 는 항목 id, summary 는 DB 의 키뿐)
  - `USER_FIELD_CREATE("user.field_create", "user_field")`·`USER_FIELD_UPDATE("user.field_update", …)`·`USER_FIELD_DELETE("user.field_delete", …)`
- 화면 문구(프런트) — 해석 14·15·16
- WARN 집합: {} 그대로다(`user.update` 는 1-B2 부터 쓴다).
- 2-G 가 **하지 않는 것**
  - A-401 목록 열·`show_in_list`(S-20), A-402 에서 값 고치기(원문 A-406 「받지 않는 필드」), 관리자 생성·설치의 프로필 칸
  - 정의 개수 상한·A-406 쪽 나누기(해석 7)
  - FR-212 탈퇴(BQ1 — Phase 3), 측정

## 스펙 해석(스펙이 침묵하거나 코드와 갈리는 곳 — 「Ruling 후보」는 사용자 확인 전)

1. **바뀌는 기존 시험**(스펙 변경이며 단언 완화가 아니다). 결정 문서 「바뀐 기존 시험」에 옮긴다.

   | 시험 | 자리 | 바꿈 | Task |
   |---|---|---|---|
   | `MigrationTest` | :77 판 목록, :274 마지막 판 | `"19"` 를 더함, `getLast()` 가 `"19"` | 1 |
   | `admin/SystemApiTest` | :61 판 목록 | `"19"` 를 더함 | 1 |
   | `auth/ReauthTargetsTest` | `NOT_TARGETS`, `Ids`·`ids()`, `@BeforeAll`, `call` | 아래 | 1 |
   | `OpenApiFileTest` | :69 경로 목록, :145 `UserDetail`, 새 스키마 | 아래 | 1·2·3 |
   | `shared/CustomFieldsTest` | `merge` 호출 12곳(:39·71·76·79·85·109·116·118·139·140·147·149) | 넷째 인자 `false` 를 더함. 단언 그대로 | 2 |
   | `account/SignupApiTest` | :218 `direct`, :511 `toString` 시험 | `new SignupInput(…, null)` — 레코드 칸이 하나 늘었다. 단언 그대로 | 2 |
   | `AdminLayout.test` | :175 | `["사이트 설정", "메일 설정", "작업 로그", "시스템 정보", "사용자", "회원 항목", "역할"]` | 5 |
   | E2E `admin.spec` | :8 | 「사용자」 뒤에 「회원 항목」 | 5 |

   - `OpenApiFileTest` 경로 목록의 자리(문자열 순서 — 확인: `-`(0x2D)가 `s` 보다 작다)
     - `/api/admin/user-fields`·`/api/admin/user-fields/{id}`·`/api/admin/user-fields/{id}/delete` 는 `/api/admin/themes/{key}/delete` 뒤, `/api/admin/users` 앞
     - `/api/me/fields` 는 `/api/me/display-name` 과 `/api/me/password` 사이
     - `/api/user-fields` 는 맨 끝 `/api/site` 뒤
   - `ReauthTargetsTest` 의 바꿈
     - `NOT_TARGETS` 에 `POST /api/admin/user-fields`·`POST /api/admin/user-fields/{id}`·`POST /api/admin/user-fields/{id}/delete` 를 더한다.
     - `@BeforeAll`: `INSERT INTO user_fields (key, label, field_type) VALUES ('rt_uf', '시험', 'text'), ('rt_doomed_uf', '시험', 'text')`. 키는 밑줄이다(2-C 교훈 — 하이픈은 키 꼴 위반).
     - `Ids` 끝에 `UUID userField, UUID doomedUserField`, `ids()` 가 키로 읽는다.
     - `call`: 만들기는 키가 전역 유일이라 `rt_uf` + `SEQ` 로 매번 새로, 수정은 `userField` 를 같은 값(`rt_uf`)으로, 삭제는 `doomedUserField`. 본문은 `{"key","label":"시험","type":"text","required":false,"options":[],"sort_order":0}`.
   - 그대로 지나는 것(확인)
     - `e2e/users.spec.ts:108` — 그 줄은 운영자 로그인 뒤의 메뉴다. `user.update` 를 부여하는 시드 행이 없어(V4 :11 은 정의뿐, :20 운영자는 `user.view`·`role.view`) 운영자에게 「회원 항목」이 없다.
     - `AdminLayout.test` :64·:159·:167 — `can` 에 `user.update` 가 없다.
     - `BoardReadMatrixTest`(`PATHS` 14·`WRITE_PATHS` 9·두 대조 시험), `LauncherTest`(WARN {}), `GuardCheckTest`(새 처리기는 표시가 하나씩이고 `/api/admin/**` 은 `@AdminPermission` 이다), `ReservedSlugsTest`(첫 마디가 `api`).
     - `UsersApiTest` 「상세_질의_수는_역할_수와_관계없이_같다」(`%users%`·`%roles%` 문장 4) — 값을 사용자 행 문장의 부질의로 싣는다(해석 11).
     - `BoardFieldsApiTest`·`BoardFieldsPage.test`·`PostsApiTest`·`PostEditPage.test`·`CustomFieldsForm.test` — 정의 검사·화면 본문을 옮기거나 prop 을 더해도 동작이 같아야 한다(회귀 지킴).
     - `SignupPage.test` — 다른 경로에 404 를 준다. 정의 읽기 실패면 항목 없이 폼을 그리고 `custom_fields` 를 보내지 않으므로 :131·:139 본문 단언이 그대로다(해석 14).
     - `MePage.test` — 다른 경로에 404·500 을 주고 `findByRole("alert")` 를 쓴다(:128·:138·:147). 항목 읽기 실패를 `role="alert"` 로 그리지 않고, 저장 단추 이름이 「저장」과 다르므로 그대로다(해석 14).
2. **정의 검사 꺼내기**(2-C 「넘기는 것」 「`BoardFieldsController.errors` … 예약 키만 바꿔 꺼낸다」)
   - 그대로는 쓸 수 없다. `board` 패키지의 package-private static 이고 `FieldInput`(`showInList` 포함)을 받는다. `admin`·`account → board` import 도 만들지 않는다(스펙 1.1).
   - `shared/CustomFields` 에 `public static Map<String, String> defErrors(String key, String label, String type, List<String> options, BigDecimal sortOrder, Set<String> reserved)` 를 둔다. 본문·문구·칸 이름(`key`·`label`·`type`·`options`·`sort_order`)·바꿀 수 있는 `HashMap` 반환은 `BoardFieldsController.errors`(:99-146) 그대로다. `type == null` 을 먼저 보는 줄(2-C M-1)도 옮긴다.
   - `BoardFieldsController.errors(in)` 는 `CustomFields.defErrors(in.key(), in.label(), in.type(), in.options(), in.sortOrder(), RESERVED)` 한 줄이 된다. `OPTIONS_COUNT`·`OPTION_TEXT`·`REQUIRED` 상수도 함께 옮긴다(쓰는 곳이 없어지면 지운다).
3. **`merge(…, boolean dropUnknown)`**(스펙 8.4, 검토 반영 13)
   - 시그니처: `public static ObjectNode merge(List<Def> defs, JsonNode input, ObjectNode existing, boolean dropUnknown)`. 3인자 판은 남기지 않는다 — 쓰는 길이 하나라는 것을 호출처에서 보인다. 글 호출(`PostsController:334`)은 `false` 다.
   - `dropUnknown` 이 참이면 키 꼴이 아닌 키와 정의에 없는 키를 **값과 상관없이 건너뛴다.** 값이 `null` 이어도 지우지 않는다 — 그 키의 옛 값은 남는다.
   - 그래서 지운 정의의 키로 새 값을 보내도 옛 값이 바뀌지 않는다(「저장되지 않는다」, P2G-2·P2G-4).
   - **Ruling 후보 — 객체가 아닌 입력은 `dropUnknown` 이어도 422 `errors.custom_fields` 다.** 키를 버리는 규칙이지 봉투를 받는 규칙이 아니다. 정의된 키의 형 위반·필수도 그대로 422 다.
4. **가입**(스펙 8.4, 1-E 스펙 7.4·T2·T19)
   - 자리: `SignupController.signup` 의 칸 검사(:129-135) 바로 뒤, `if (!errors.isEmpty()) throw`(:136) 앞이다. 그래서 BCrypt(:141)·INSERT(:142)보다 앞이다.
   - `CustomFields.merge(ProfileFieldsController.defs(jdbc), in.customFields(), <빈 객체>, true)` 의 `FieldErrors` 는 같은 `errors` 맵에 모은다(2-C `PostsController.checked` 꼴). **Ruling 후보** — 칸 오류와 항목 오류가 422 하나에 함께 온다.
   - 세 갈래 모두 같은 자리다. 링크 갈래도 값을 검증하고 저장한다(값은 계정 행에 붙고, 비밀번호는 나중에 정한다).
   - 저장: INSERT 에 `custom_fields` 칸 하나(`CAST(? AS jsonb)`)를 더한다. **`ON CONFLICT (email) DO NOTHING` 이 그대로 「기존 주소로의 가입은 값을 저장하지 않는다」다** — 갈래 코드를 따로 두지 않는다.
   - 일 양(T2): 정의 SELECT 는 새 주소·중복 모두 한 번이고 검증도 같다. 422 는 둘 다 BCrypt·INSERT 앞에서 끝난다.
   - **계정 유무와 16 KiB**(Review Focus 1·4): 총량 CHECK `users_custom_fields_shape` 는 INSERT 에서 난다.
     - PostgreSQL 이 CHECK 를 ON CONFLICT 판정보다 먼저 본다는 것은 **추정**이다(기억). 그렇다면 새 주소·중복 모두 23514 → 같은 422 다.
     - Task 2 시험이 실제로 본다. 중복 주소가 204 로 지나면(계정 유무가 응답으로 갈린다) **(나)** INSERT 앞에 `SELECT octet_length(CAST(? AS jsonb)::text) <= 16384` 로 재고 같은 422 를 낸다. 결과를 결정 문서에 사실로 적는다.
     - 23514 는 제약 이름이 `users_custom_fields_shape` 일 때만 422 로 바꾼다(`CustomFields.violates`). 다른 무결성 오류는 그대로 던진다.
   - 남의 주소로 링크 가입하면 가입자가 고른 값이 그 계정에 남는다. 표시 이름과 같은 부류이고 1-E3 이 받아들였다(C-1). 새 결정이 아니다 — 한 줄로 적어 둔다.
5. **`/api/me/fields`**(스펙 8.3·8.4 P-108, P2G-4·5)
   - GET: 질의 둘(정의 `DEFS`, 값). 값은 **지금 정의된 키만** 싣는다(**Ruling 후보** — S-26·S-34 와 같다): `SELECT COALESCE((SELECT jsonb_object_agg(f.key, u.custom_fields -> f.key) FROM user_fields f WHERE u.custom_fields -> f.key IS NOT NULL), '{}')::text FROM users u WHERE u.id = ?`
   - POST 차례
     1. `SELECT custom_fields::text FROM users WHERE id = ? AND is_active` — 없으면 401.
     2. `merge(defs, in.customFields(), existing, true)` — 필수는 병합 결과로 본다.
     3. `UPDATE users SET custom_fields = CAST(? AS jsonb), updated_at = now() WHERE id = ? AND is_active` — 바인드 id 는 늘 `actor.id()` 다. 0행이면 세션을 버리고 401(`MeController.signedOut` 과 같은 몸 — 다른 패키지라 다섯 줄을 따로 둔다).
     4. `users_custom_fields_shape` 23514 → 422 `errors.custom_fields`.
   - 작업 로그를 남기지 않는다(1-E4 3.6 — 본인 수정). 표시 이름 API 는 그대로다.
   - **Ruling 후보 — 같은 회원의 동시 저장은 나중에 쓴 쪽이 이긴다**(2-C 해석 9 와 같다, `ponytail:` 한 줄).
   - `custom_fields` 가 빠지거나 `null` 이면 빈 입력이다 — 기존 값 그대로 필수만 본다(2-C 해석 3).
6. **공개 정의 `GET /api/user-fields`**(P2G-7)
   - `DEFS = "SELECT key, label, field_type, is_required, ARRAY(SELECT e FROM jsonb_array_elements_text(options) WITH ORDINALITY AS t(e, n) ORDER BY n) AS options FROM user_fields ORDER BY sort_order, key"`. 배열로 읽으므로 가입 처리기에 `JsonMapper` 를 넣지 않는다(생성자 그대로 — `SignupApiTest.handler` 가 그대로다).
   - `static List<CustomFields.Def> defs(JdbcClient jdbc)` 가 같은 문장을 `Def` 로 바꾼다. 가입·`/me` 가 쓴다.
   - 처리기는 `@AuthenticationPrincipal` 을 받지 않는다. 받으면 로그인 요청자마다 세션 복원 `ActorQuery` 가 붙는다.
   - `users` 를 읽는 문장이 없다. 그래서 응답에 회원 값이 들어갈 길이 없다.
7. **정의 개수 상한·쪽**(스펙 침묵)
   - 원문 A-406 「항목 개수 상한 — 상한이 없다(FR-215)」, 2-C 도 필드 개수 상한이 없다. **Ruling 후보 — 상한 없음, A-406 목록은 쪽을 나누지 않는다**(S-28 과 같다, `ponytail:` 수백이면 나눈다).
   - 값의 총량은 16,384바이트 하나다(BQ19 와 같다). 항목이 많아 총량을 넘으면 가입·저장이 422 다.
8. **A-406 판정 순서와 키**(2-C 해석 6·7 꼴)
   - 만들기: 422(`defErrors`) → 409(`user_fields_key_uniq`, `DuplicateKeyException`) → 선택지 총량 422(`user_fields_options_shape`). 게시판이 없으므로 404 가 없다.
   - 수정: 존재 404 → 422 → 409 → 경쟁 404(UPDATE 0행) → 총량 422. **Ruling 후보 — 요약은 키뿐이다**(스펙 1.8 글자 그대로). 2-C 의 ` type_changed` 꼬리는 붙이지 않는다.
   - 삭제: `DELETE FROM user_fields WHERE id = ? RETURNING key`. 회원 값은 건드리지 않는다(스펙 8.4, 원문 14 3절 규칙 4).
   - 키 중복은 **전역 유일**이다(`UNIQUE (key)`, 스펙 8.4). 수정으로 다른 항목의 키로 바꿔도 409 다.
   - 재인증 대상이 아니다(스펙 1.9).
9. **정의를 지운 뒤 같은 키로 다시 만들면 옛 값이 되살아난다**(2-C 최종 검토 M-4 와 같은 부류). 값 보존(스펙 8.4)의 귀결이다. **Ruling 후보** — 지우기 확인 문구에 「회원이 넣은 값은 남고 화면에만 보이지 않습니다」를 적고, 되살아남은 받아들인다. 스펙 11절에 한 줄 더한다(Task 5).
10. **V19**(스펙 8.2, S-21) — 제약에 이름을 단다(2-C 교훈 — 이름으로 23514 를 가른다).
    - `user_fields`: `key` CHECK `'^[a-z][a-z0-9_]{0,31}$'`, `label` 1~100, `field_type` 8종(V15 와 같은 목록·순서), `is_required`, `options jsonb DEFAULT '[]'`, `sort_order integer DEFAULT 0`, `created_at`·`updated_at`
    - `CONSTRAINT user_fields_key_uniq UNIQUE (key)`, `user_fields_options_shape`(배열 ∧ 4,096바이트 이하), `user_fields_options_when`(선택형 ⇔ 선택지 있음)
    - `ALTER TABLE users ADD COLUMN custom_fields jsonb NOT NULL DEFAULT '{}' CONSTRAINT users_custom_fields_shape CHECK (jsonb_typeof(custom_fields) = 'object' AND octet_length(custom_fields::text) <= 16384)`
    - 머리 주석: 예약 키는 DB 로 막지 않는다(정의 검사의 몫), GIN 없음(회원 값으로 찾지 않는다), `show_in_list` 없음(S-20).
11. **A-402 상세의 값**(스펙 8.4, S-34, P2G-9)
    - 사용자 행 문장(`UsersController.detail`, :234)에 칸 하나를 더한다: `COALESCE((SELECT jsonb_agg(jsonb_build_object('key', f.key, 'label', f.label, 'type', f.field_type, 'value', u.custom_fields -> f.key) ORDER BY f.sort_order, f.key) FROM user_fields f WHERE u.custom_fields -> f.key IS NOT NULL), '[]')::text AS custom_fields`
    - 따로 문장을 두면 `UsersApiTest` 「상세_질의_수는…」의 4 가 5 가 된다. 부질의라 질의 수가 그대로다.
    - `UserRow` 끝에 `String customFields`, 응답에서 `JsonMapper`(생성자에 더한다 — 이 클래스를 직접 만드는 시험은 없다, 확인)로 `List<UserFieldValue>` 로 읽는다.
    - **Ruling 후보** — 값이 있는 항목만, 정의 순이다. 값이 없는 회원은 `custom_fields: []` 다.
    - A-401 목록(`LIST`·`UserItem`)은 그대로다. 값이 없다(P2G-9, 11절).
    - `value` 칸의 스키마는 형을 묶지 않아야 한다. Task 3 Step 3 에서 `schema.d.ts` 의 `UserFieldValue.value` 형을 결과 줄에 적는다. 화면은 `CustomFieldValue({ value: unknown })` 로 그린다.
12. **재인증 분류**(스펙 1.9): A-406 POST 셋은 NOT_TARGETS 다(원문 15 5.3-1 표에 없다).
13. **`@BoardScope`·질의 수·의존성**
    - `@BoardScope`·`BoardAccess` 를 쓰는 새 처리기가 없다. 시험 표 경로 열·WARN 집합이 그대로다(해석 1).
    - 질의 수
      - A-402 상세는 그대로다(해석 11).
      - 가입은 요청마다 정의 SELECT 하나가 늘고, 새 주소·중복에 같다. `SignupApiTest` 「가입_처리기는_settings_를_한_번_읽는다」는 `settings` 문장만 센다 — 그대로다.
      - `/api/me/fields` GET 은 둘, 공개 정의는 하나다. 모두 요청당 상수이고 목록이 아니다(NFR-105 대상 아님).
    - 새 의존성이 없다. `pom.xml`·`package.json`·`package-lock.json` 이 바뀌지 않는다.
14. **Ruling 후보 — 가입·내 정보 화면**(스펙 8.5)
    - `CustomFieldsForm` 에 선택 prop `changed?: string` 을 더한다. 없으면 지금 글자(「게시판 항목이 바뀌었습니다. 새로 고침하세요」)다. 회원 화면 둘은 「회원 항목이 바뀌었습니다. 새로 고침하세요」를 넘긴다.
    - 가입(`SignupPage`)
      - 정의는 `useQuery(["user-fields"], GET /api/user-fields)` 다. 요청자와 무관한 공개 정의라 `["boards"]`·`["me"]` 밖이다.
      - 폼은 사이트 설정과 정의가 **둘 다 끝난 뒤** 그린다(`settled`). 정의 읽기에 실패하면 항목 없이 그린다 — 서버가 막는다(:155 주석과 같은 규칙).
      - 정의는 폼을 연 때의 사본(`useState`)이다. 스키마는 `linkSchema.extend({ cf: customFieldsSchema(defs) })` 를 먼저 만들고 비밀번호 판은 그 위에 `.extend(…).refine(…)` 한다(`refine` 뒤에는 `extend` 할 수 없다).
      - 칸은 표시 이름(비밀번호) 칸 뒤, 「가입」 단추 앞이다.
      - 본문 `custom_fields` 는 `toPayload(defs, values.cf, initial)` 이다. **비었으면 칸 자체를 보내지 않는다**(2-C 해석 1 — 기존 본문 단언이 그대로다).
      - 422 의 `custom_fields.*` 는 `CustomFieldsForm errors` 로 넘긴다. 초점은 이메일·표시 이름·비밀번호 오류가 없을 때 `errorSlot` 의 칸, 짝이 없으면 `#cf-error` 다.
    - 내 정보(`MePage`) — 같은 파일 안 `ProfileFields` 부품, 표시 이름 폼 아래
      - `useQuery(["me", "fields"], GET /api/me/fields)` 다. **키는 `["me"]` 아래다** — 로그인·로그아웃이 `["me"]` 를 지운다(`LoginPage:44`, `useMe:23`). 앞 사람의 값이 같은 탭의 다음 사람에게 남지 않는다.
      - `fields` 가 비었으면 절을 그리지 않는다(`me.spec`·`layout.spec` 그대로).
      - 읽기 실패는 `role` 없는 글자 한 줄 「회원 항목을 불러오지 못했습니다」다(해석 1 — `MePage.test` 의 alert 단언).
      - h2 「회원 항목」, 단추 「회원 항목 저장」(「저장」과 겹치지 않게), 성공 알림 「회원 항목을 저장했습니다」
      - 보내는 몸은 `{ custom_fields: toPayload(...) }` 다. 성공하면 다시 읽은 값으로 폼을 새로 연다(`BoardFieldsPage` 의 `fresh` 꼴 — 처음 값 사본이 새 값이 된다).
15. **Ruling 후보 — A-406 화면**(스펙 8.5 「2-C `BoardFieldsPage` 와 같은 모양」)
    - `BoardFieldsPage.tsx` 의 본문(목록·`DeleteField`·`FieldForm`·변경 확인 대화상자)을 `features/admin/FieldDefsPage.tsx` 의 `FieldDefsPage({ kind, boardId }: { kind: "board" | "user"; boardId?: string })` 로 옮긴다.
    - `kind` 별로 갈리는 것은 파일 안 표 하나다: API 경로 넷, 쿼리 키(`["admin", "board", id, "fields"]`·`["admin", "user-fields"]`), 예약 키, `show_in_list` 칸 유무, 문구.
    - `BoardFieldsPage` 는 `<FieldDefsPage kind="board" boardId={id} />` 한 줄, 새 `UserFieldsPage` 는 `<FieldDefsPage kind="user" />` 다. `BoardFieldsPage.test` 를 고치지 않고 Green 이어야 한다.
    - 회원 쪽 문구: h2 「회원 항목」(게시판 설정 링크 없음), 읽기 실패 「회원 항목을 불러오지 못했습니다」, 목록 이름 「회원 항목 목록」, 폼 제목 「새 회원 항목」·「회원 항목 고치기」, 지우기 「회원 항목을 지울까요?」·「회원이 넣은 값은 남고 화면에만 보이지 않습니다」, 알림 「회원 항목을 저장했습니다」·「회원 항목을 지웠습니다」, 바꿈 확인 「회원 항목을 바꿀까요?」·「키나 타입을 바꾸면 회원이 넣은 값이 화면에 보이지 않거나 새 타입과 맞지 않을 수 있습니다. 값은 지우지 않습니다. 맞지 않는 값은 내 정보 화면에서 빈 칸으로 보이고, 필수 항목이면 다시 입력해야 저장됩니다」
    - 대안(주 세션이 고르면): 복사한 `UserFieldsPage` 하나(약 200줄). 본문 규칙이 두 곳에 생긴다.
    - 메뉴: `ADMIN_SCREENS` 에 `{ path: "user-fields", name: "회원 항목", perm: "user.update", menu: true }` 를 「사용자」 바로 뒤에 둔다(**Ruling 후보** — A-4xx 묶음). `path` 형에 `"user-fields"` 를 더한다.
    - 작업 로그 라벨: `user.field_create` 「회원 항목 추가」, `user.field_update` 「회원 항목 수정」, `user.field_delete` 「회원 항목 삭제」
16. **Ruling 후보 — A-402 화면**(스펙 8.5): `UserDetailPage` 의 계정 `<dl>` 바로 뒤에 h3 「회원 항목」과 `<dl>`(라벨 `dt`, `CustomFieldValue` `dd`)을 둔다. `custom_fields` 가 비었으면 절이 없다. 고치는 칸·단추가 없다.
17. **E2E**(P2G-1): `e2e/user-fields.spec.ts` 하나 — Task 5. 인증 끔 갈래(`signup.spec` :140 꼴)라 메일 없이 가입 → 로그인 → `/me` 가 된다.

## 스펙·결정의 자리 가정 정정(코드에서 확인)

| 가정 | 실제 | 이 계획 |
|---|---|---|
| 0.3 「`SignupController`(세 갈래)」, 작업 지시 「가입 컨트롤러 세 갈래 `account/*`」 | 처리기는 `account/SignupController.signup` 하나이고 갈래는 `AuthSettings.Branch`(LINK·PASSWORD·OFF) `switch`(:146) | 검증 자리 하나가 세 갈래를 덮는다(해석 4) |
| P2G-2 「(201·204)」 | 가입 성공은 세 갈래 모두 204, `/me` 저장도 204 | 시험은 204(해석 4·5) |
| 8.3 `customFields` 칸 이름 | JSON 은 snake_case | 요청 `custom_fields`, A-402 응답 `custom_fields`, 422 키 `custom_fields.<키>` |
| 8.3 A-406 오류 「401·403」·「404·409·422」 | 관리 경로는 429(관리자 요청 한도)·400(본문)이 붙고, 만들기에는 404 가 없다 | 「2-G 에서 정한 것」 경로 표 |
| 8.3 `GET /api/user-fields` 항목 칸 | 2-C 공개 정의 스키마 `PublicField` 는 `show_in_list` 가 있고 springdoc 은 짧은 이름으로 합친다 | `ProfileField`(칸 다섯). 프런트 `FieldDef`(= `PublicField`, 칸이 모두 선택)에 그대로 들어간다(확인 — `schema.d.ts:1694`) |
| 2-C 「넘기는 것」 정의 검사 「예약 키만 바꿔 꺼낸다」 | `BoardFieldsController.errors` 는 `board` 의 package-private, `FieldInput` 을 받는다 | `CustomFields.defErrors(…, reserved)`(해석 2) |
| 2-C 「넘기는 것」 머리 줄 문구 | `CustomFieldsForm.tsx:7` `CHANGED` 상수 | prop `changed`(해석 14) |
| 8.1 「P-108 내 정보」 vs 원문 A-406 「P-103·P-109」 | 원문 P-109 는 비밀번호 변경이다. 원문 19 :1657 이 P-108 에 「`display_name` 외 편집 가능한 프로필 항목」을 둔다 | 스펙대로 P-108. `/me` 처리기는 `auth/MeController` 가 아니라 `account/ProfileFieldsController`(스펙 1.1 — 검증기는 `account` 가 쓴다) |
| 8.4 「검증은 계정 조회보다 앞」 | 계정 조회는 `INSERT … ON CONFLICT DO NOTHING`(:54)이다. 발송 스레드의 `FIND`(:58)는 응답 뒤다 | 「앞」 = BCrypt·INSERT 앞(해석 4) |
| 작업 지시 「관리자 메뉴 배열 `e2e/users.spec.ts:108`」 | 운영자 메뉴다. 운영자에게 `user.update` 가 없다(V4 :20) | 바뀌는 것은 `admin.spec:8`·`AdminLayout.test:175` 둘(해석 1) |
| 작업 지시 「시험 표 경로 열」 | 새 처리기가 `@BoardScope`·`BoardAccess` 를 쓰지 않는다 | `BoardReadMatrixTest` 무변경(해석 1·13) |
| 8.2 `users` 칸 | V1 에 `is_admin` 칸이 없다(머리 주석) | 예약 키에는 남긴다(원문 목록, 스펙 8.4 글자) |
| 원문 30 「`user_fields_options_when` 에 해당하는 제약은 없다」 | 원문은 옛 행 사정(00023)이다 | S-21 대로 V19 에 건다 |
| 부록 B A-406 빈 칸, P-103·P-108·A-402 에 2-G 줄 없음 | 2-G 가 채운다 | Task 5 |

## Review Focus

완료 기준 시험이 직접 다루지 않거나 앞 단계에서 실제로 문제가 된 입력이다. 각 시험은 소유 Task 에 넣었다.

1. **가입의 계정 유무 비노출 — 422 도 같아야 한다.** 필수 빠짐·형 위반·16,385바이트 값이 새 주소·기존 주소(활성)·기존 주소(비활성)에 **같은 상태·같은 몸**이어야 한다. 어느 쪽도 행·메일 일감이 생기지 않고, 항목 422 는 BCrypt 도 돌지 않는다. 16 KiB 는 CHECK 와 ON CONFLICT 의 순서에 달렸다(해석 4 추정).
   - → Task 2 「P2G_3_세_갈래_모두_필수_항목이_빠지면_새_주소와_기존_주소가_같은_422_이고_행_메일_BCrypt_가_없다」·「가입_값_16385바이트는_새_주소와_기존_주소_모두_같은_422_이고_16384는_204」
2. **익명 `GET /api/user-fields` 는 정의만이다.** 항목 칸은 정확히 다섯(`key, label, type, required, options`)이고 `id`·`sort_order` 도 없다. 회원 값 표지가 응답 어디에도 없다. 로그인 요청자에게도 같은 몸이다.
   - → Task 1 「P2G_7_익명_GET_api_user_fields_는_정의만_주고_회원_값이_없다」
3. **`/me` 저장 본문의 다른 칸.** `id`·`user_id`·`email`·`roles`·`is_active`·`password_hash` 를 실어도 읽지 않는다. 남의 값·내 이메일·역할·활성이 그대로다. 값 안의 `email` 키(예약 키라 정의될 수 없다)는 버려진다.
   - → Task 2 「P2G_5_내_정보_저장_본문의_id_email_역할_칸은_읽지_않고_남의_값은_그대로다」
4. **값 16 KiB CHECK 경계 — PG 텍스트 기준.** 압축 JSON 으로는 이하인데 PG jsonb 텍스트로 넘는 값이 500 이 아니라 422 다. 가입과 `/me` 둘 다다(2-C P2C-7 교훈).
   - → Task 2 「내_정보_저장_16385바이트는_422_이고_16384는_204」·「가입_값_16385바이트는…」
5. **`dropUnknown` 의 경계.** 키 꼴이 아닌 키(`__proto__`·`a-b`·`""`·33자), 지운 정의의 키로 새 값·`null` 보내기(옛 값이 남는다), 정의된 키의 NUL·짝 없는 서로게이트(422), 객체가 아닌 입력(422). 같은 입력의 글 호출은 여전히 422 다.
   - → Task 2 `CustomFieldsTest` 「dropUnknown_은_모르는_키와_꼴이_아닌_키를_오류_없이_버리고_옛_값을_남긴다」·「dropUnknown_이어도_객체가_아닌_입력과_정의된_키의_형_위반_필수는_422」
6. **값 표시의 XSS 와 캐시.** A-402·`/me` 의 값 `<img src=x onerror=alert(1)>` 는 글자이고 `javascript:x`(url 타입)는 링크가 아니다. `/me` 값 쿼리 키는 로그아웃이 지우는 `["me"]` 아래다.
   - → Task 4 `UserDetailPage.test` 「P2G_9_…」, `MePage.test` 「회원_항목_쿼리_키는_me_아래다」

---

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리**
  - `git status` 가 깨끗하다.
  - `git branch --show-current` 는 `feat/phase2g-user-fields` 다(main `c7a2e13` 에서 갈라짐, 이 계획 커밋 위). rebase·reset 하지 않는다.
- [ ] **Step 2: 번호·의존성**
  - `ls src/back/src/main/resources/db/migration | sort -V | tail -1` 이 `V18__attachments.sql` 이다. 이 PR 이 `V19__user_fields.sql` 하나를 더한다.
  - `git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 가 PR 끝까지 비어 있어야 한다.
- [ ] **Step 3: 기준값** — 결정 문서 「Phase 2-F 구현 결과」의 숫자를 쓴다. 다시 재지 않는다.
  - 시험: 셸 322, 백엔드 1117 + 2-F 최종 검토 I-1 시험(`SearchApiTest`·`SearchTermsTest` 하나씩 — 정확한 수는 Task 3 Step 6 전체 실행으로 확정), 프런트 835(63 파일), E2E 83
  - 묶음 크기: `index` 319.64 kB, `AdminGate` 89.45 kB

---

## 백엔드 — 묶음 A(Task 1~3)

### Task 1: V19·정의 검사 꺼내기·A-406 정의 API·공개 정의·작업 로그·재인증 분류 (스펙 8.2·8.3·8.4, 1.8·1.9, P2G-2(정의)·4(정의 삭제)·6·7, 해석 2·6·7·8·9·10·12, Review Focus 2)

**Files:**
- Create
  - `src/back/src/main/resources/db/migration/V19__user_fields.sql`
  - `src/back/src/main/java/dev/ondolithj/admin/UserFieldsController.java`
  - `src/back/src/main/java/dev/ondolithj/account/ProfileFieldsController.java`(이 Task 는 `DEFS`·`defs`·`GET /api/user-fields`)
- Modify
  - `shared/CustomFields.java` — `defErrors`
  - `board/BoardFieldsController.java` — `errors` 위임(:99-146), 옮긴 상수 정리
  - `shared/OperationLog.java` — `USER_FIELD_*` 셋(:38 `BOARD_FIELD_*` 뒤)
- 시험
  - Create `src/back/src/test/java/dev/ondolithj/account/UserFieldsApiTest.java`
  - Modify `MigrationTest`(:77·:274), `admin/SystemApiTest`(:61), `auth/ReauthTargetsTest`, `OpenApiFileTest`
- 생성 파일: `src/front/openapi.json`·`src/front/src/shared/api/schema.d.ts`

**Interfaces:**
- Consumes: `CustomFields.KEY`·`TYPES`·`violates`, `SiteName.error`·`strip`, `UsersController.Created`, `OperationLog.record(Actor, Action, String targetId, String summary, String ip)`, `ClientIp.of`
- Produces
  - V19 표·칸·제약 넷(해석 10)
  - `CustomFields.defErrors(String key, String label, String type, List<String> options, BigDecimal sortOrder, Set<String> reserved): Map<String, String>`
  - `admin/UserFieldsController`(package-private) — `RESERVED`, `NOT_FOUND`, `UserFieldItem`·`UserFieldList`·`UserFieldInput`, 처리기 넷(경로 표)
  - `account/ProfileFieldsController` — `static final String DEFS`, `static List<CustomFields.Def> defs(JdbcClient jdbc)`, `ProfileField`·`ProfileFieldList`, `ProfileFieldList list()`(`@PublicApi @GetMapping("/api/user-fields")`)
  - `OperationLog.Action.USER_FIELD_CREATE`·`USER_FIELD_UPDATE`·`USER_FIELD_DELETE`
  - `UserFieldsApiTest` 도우미(Task 2·3 이 쓴다)
    - `static UUID field(String key, String type, boolean required, int sortOrder, String... options)` — SQL INSERT
    - `static void values(UUID user, String json)` — `UPDATE users SET custom_fields = ?::jsonb`
    - `@AfterEach` 가 `DELETE FROM user_fields` 와 시험 회원 값 되돌리기를 한다

- [ ] **Step 1: 실패하는 시험**
  - `UserFieldsApiTest`(로그인: admin(superuser), operator 역할 회원 — `user.view` 만, editor, 익명)
    - 「P2G_2_예약_키_여덟과_키_꼴_타입_라벨_선택지_순서_검사는_422_이고_행이_없다」
      - `id`·`email`·`password`·`display_name`·`is_active`·`is_admin`·`email_verified_at`·`custom_fields` 각각 422 `errors.key` 「쓸 수 없는 키입니다」
      - 글의 예약 키 `title`·`body` 는 201 이다(회원 항목에서는 예약이 아니다)
      - `type` 없음·`"color"` → `errors.type`, `select` 에 선택지 없음·`text` 에 선택지·51개·101자 → `errors.options`, `sort_order` 1.5 → `errors.sort_order`, 라벨 공백만·NUL → `errors.label`
      - 422 마다 `user_fields` 행 수 증분 0
    - 「P2G_2_같은_키는_409_이고_수정으로_다른_항목의_키로_바꿔도_409_동시에_만들면_하나만_201」 — 동시 만들기는 2-C 「P2C_4_같은_키를_동시에_만들면…」 꼴(둘 중 201 하나·409 하나, 행 하나)
    - 「선택지_50개_한글_100자는_500_이_아니라_422」 — `user_fields_options_shape`, 몸 `errors.options` 「선택지가 너무 깁니다(4,096바이트 이하)」
    - 「P2G_4_정의를_지워도_회원_값이_남고_없는_id_의_수정_삭제는_404」 — 회원 값 `{"region":"서울"}` → 삭제 204 → `users.custom_fields` 그대로. 없는 UUID 수정·삭제 404 「회원 항목을 찾을 수 없습니다」, `abc` 는 404
    - 「P2G_6_정의_변경_셋이_user_field_행으로_남고_요약은_키뿐이며_라벨_선택지_값이_없다」 — 만들기·수정(타입 바꿈 포함)·삭제 → `operation_logs` 세 행, `target_type` `user_field`, `target_id` 항목 id, `summary` = 키(타입을 바꿔도 키뿐 — 해석 8). 어느 행에도 라벨·선택지 글자가 없다
    - 「A406_은_user_update_가_없으면_403_이고_익명은_401」 — operator·editor 는 네 경로 모두 403, 익명은 401. 행·기록 증분 0
    - Review Focus 2 「P2G_7_익명_GET_api_user_fields_는_정의만_주고_회원_값이_없다」
      - 정의 셋(`sort_order` 2·1·1, 키 `b`·`a`·`c` 꼴)과 회원 값 `{"a":"p2g-mark"}`
      - 익명 200, 항목 순서가 `sort_order, key` 다
      - 항목마다 칸 이름이 정확히 `key, label, type, required, options`, `options` 는 넣은 순서 그대로다
      - 응답 글자에 `p2g-mark`·`@ondolith.test`·`sort_order`·`"id"` 가 없다
      - 로그인 회원의 응답 몸이 익명과 같다
  - `MigrationTest`·`SystemApiTest` — `"19"`(해석 1)
  - `ReauthTargetsTest` — 해석 1 의 바꿈
  - `OpenApiFileTest`
    - 경로 넷(해석 1 의 자리), 응답 코드 집합은 「2-G 에서 정한 것」 표
    - `UserFieldList`(`items`)·`UserFieldItem`(`id, key, label, type, required, options, sort_order`)·`UserFieldInput`(`key, label, type, required, options, sort_order`)·`ProfileFieldList`(`items`)·`ProfileField`(`key, label, type, required, options`)
    - `FieldInput`·`PublicField` 의 칸 단언(:269·:400)이 그대로 지난다 — 이름이 합쳐지지 않았다는 증거
- [ ] **Step 2: Red** — `-Dtest='UserFieldsApiTest,MigrationTest,SystemApiTest,ReauthTargetsTest'`. Expected: 경로 없음(404)·판 목록 불일치·분류 없음.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `BoardFieldsApiTest,OpenApiFileTest`(정의 검사를 옮겼다), `gen:api`·`typecheck`. Expected: 실패 0. `BoardFieldsApiTest` 는 고치지 않고 지난다.
- [ ] **Step 4: 변이**(하나씩, 되돌린 뒤 `cmp`)
  - 목록 처리기의 `USER_UPDATE` → `USER_VIEW` → 「A406_은_user_update…」 Red(운영자 200)
  - 만들기 처리기의 `USER_UPDATE` → `USER_VIEW` → 같은 시험 Red
  - `RESERVED` 를 2-C 의 글 예약 키로 → P2G_2 Red(`email` 이 201)
  - `defErrors` 에서 `reserved` 검사 빼기 → P2G_2 Red + `BoardFieldsApiTest` P2C_4 Red(한 곳이 두 화면을 지킨다)
- [ ] **Step 5: 커밋** `회원 항목 1: V19 user_fields·users.custom_fields, 정의 검사를 CustomFields.defErrors 로(예약 키 인자), A-406 정의 API 넷(user.update, 전역 유일 키, 값 보존), 공개 정의 GET /api/user-fields, user.field_* 작업 로그, 재인증 분류` + ledger 줄

### Task 2: 값 쓰기 — `merge(dropUnknown)`, `/api/me/fields`, 가입 세 갈래 검증·저장·16 KiB (스펙 8.3·8.4, P2G-2(값)·3·4·5, 해석 3·4·5, Review Focus 1·3·4·5)

**Files:**
- Modify
  - `shared/CustomFields.java` — `merge` 넷째 인자
  - `board/PostsController.java:334` — `merge(…, false)`
  - `account/ProfileFieldsController.java` — `GET·POST /api/me/fields`
  - `account/SignupController.java` — `SignupInput.customFields`, 검증(:136 앞), INSERT 칸, 23514
- 시험(Modify): `shared/CustomFieldsTest`, `account/UserFieldsApiTest`, `account/SignupApiTest`, `OpenApiFileTest`
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 1 의 `ProfileFieldsController.defs`·`DEFS`·`ProfileField`, `UserFieldsApiTest.field`·`values`, `CustomFields.violates`, `SignupApiTest` 의 `branch`·`email`·`users`·`errorKeys`·`rcpt`·`handler`·`direct`·`CountingEncoder`·`f.drainMail`·`f.user`
- Produces
  - `CustomFields.merge(List<Def> defs, JsonNode input, ObjectNode existing, boolean dropUnknown): ObjectNode`
  - `ProfileFieldsController`: `MyFields mine(@AuthenticationPrincipal Actor actor)`(`@SignedIn @GetMapping("/api/me/fields")`), `ResponseEntity<?> save(@RequestBody MyFieldsInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request)`(`@SignedIn @PostMapping("/api/me/fields")`), `MyFields`·`MyFieldsInput`
  - `SignupController.SignupInput` 넷째 칸 `customFields`
  - `SignupApiTest.direct(SignupController c, String email)` 는 `customFields` 에 `null` 을 넘긴다(해석 1)

- [ ] **Step 1: 실패하는 시험**
  - `CustomFieldsTest`
    - 기존 호출 12곳에 `, false`(해석 1)
    - Review Focus 5 「dropUnknown_은_모르는_키와_꼴이_아닌_키를_오류_없이_버리고_옛_값을_남긴다」 — 정의 `f`(text), `existing = {"gone":"old","f":"a"}`
      - `{"nope":"x"}`·`{"__proto__":"x"}`·`{"a-b":1}`·`{"":1}`·`{"<33자 키>":1}`·`{"gone":"new"}`·`{"gone":null}` → 결과가 `existing` 과 같다
      - `{"f":"b","nope":"x"}` → `{"gone":"old","f":"b"}`
      - 같은 입력을 `false` 로 → `FieldErrors`(키 꼴 → `custom_fields`, 정의 없음 → `custom_fields.<키>`) — P2C_2 그대로
    - Review Focus 5 「dropUnknown_이어도_객체가_아닌_입력과_정의된_키의_형_위반_필수는_422」 — `"x"`·`[1]`·`1` → `errors.custom_fields`, `{"f":1}`·`{"f":"a\u0000b"}`·`{"f":"\ud800"}` → `custom_fields.f`, 필수 `f` 가 비면 「입력해 주세요」
  - `UserFieldsApiTest`(`/me` — 정의 `region`(select 필수, 「서울」·「부산」)·`note`(text))
    - 「내_정보_GET_은_정의와_지금_정의된_키의_값만」 — 값 `{"region":"서울","gone":"x"}` → `fields` 둘(정의 순), `values` 는 `{"region":"서울"}` 뿐(해석 5)
    - 「P2G_2_내_정보_저장의_모르는_키와_꼴이_아닌_키는_204_이고_저장되지_않는다」 — `{"custom_fields":{"region":"부산","nope":"x","a-b":1,"email":"x@ondolith.test"}}` → 204, 행 값 `{"region":"부산"}`
    - 「P2G_4_정의를_지워도_값이_남고_내_정보_저장이_그_키를_보내지_않아도_남는다」 — `note` 값을 둔 뒤 `note` 정의 삭제 → `region` 만 보내 204 → 행에 `note` 옛 값이 있다. `{"note":"새 값"}` 을 보내도 옛 값 그대로
    - Review Focus 3 「P2G_5_내_정보_저장_본문의_id_email_역할_칸은_읽지_않고_남의_값은_그대로다」
      - 본문 `{"id":<남>,"user_id":<남>,"email":"other@ondolith.test","roles":["admin"],"is_active":false,"password_hash":"x","custom_fields":{"region":"서울"}}`
      - 204, 내 값만 바뀐다. 남의 `custom_fields`, 내 `email`·`is_active`·`password_hash`·`user_roles` 가 그대로다
    - 「내_정보_필수는_병합_결과로_보고_형_위반은_422」 — 값 없는 회원이 `{}` → 422 `custom_fields.region` 「입력해 주세요」, `{"region":"대구"}` → 「올바른 값이 아닙니다」, 이미 `region` 이 있으면 `{}` → 204
    - Review Focus 4 「내_정보_저장_16385바이트는_422_이고_16384는_204」 — `note` 값 길이로 PG `octet_length(custom_fields::text)` 를 정확히 맞춘다(2-C 「P2C_7_…」 꼴). 압축 JSON 으로는 16,384 이하인데 PG 텍스트로 넘는 값도 422(500 아님)
    - 「익명은_내_정보_항목_GET_POST_가_401_이고_CSRF_없으면_403」
    - 「요청_중에_비활성화되면_0행이고_401」 — `MeApiTest:188` 꼴: 원시 연결이 `LOCK TABLE users IN SHARE MODE` → 저장을 비동기로 보냄 → `f.awaitLockWaiters(1)`(UPDATE 가 기다린다 — 앞의 SELECT 는 막히지 않는다) → 그 회원 `is_active = false` → `COMMIT` → 401, 값 그대로
  - `SignupApiTest`(정의는 시험마다 넣고 `finally` 에서 지운다 — Global Constraints)
    - Review Focus 1 「P2G_3_세_갈래_모두_필수_항목이_빠지면_새_주소와_기존_주소가_같은_422_이고_행_메일_BCrypt_가_없다」
      - 필수 `region` 정의. 갈래마다(`Branch.values()`) 새 주소·기존 활성·기존 비활성(`f.user` 뒤 SQL 비활성)에 `custom_fields` 없이 보낸다
      - 세 응답의 상태·몸이 같다(422, `errorKeys` = `["custom_fields.region"]`)
      - `users()` 증분 0, `f.drainMail()` 뒤 `rcpt` 가 셋 모두 거짓
      - `handler(f, new CountingEncoder())` + `direct` 로 새 주소·기존 주소 각각 `FieldErrors` 가 던져지고 인코딩 수 0
    - 「P2G_2_가입의_모르는_키와_꼴이_아닌_키는_204_이고_저장되지_않으며_정의된_값은_저장된다」 — 끔 갈래, 새 주소 `{"region":"서울","nope":"x","a-b":1}` → 204, 행 값 `{"region":"서울"}`. 링크·비밀번호 갈래도 행 값이 같다
    - 「기존_주소로의_가입은_값을_저장하지_않는다」 — 기존 주소(값 `{"region":"부산"}`)에 `{"region":"서울"}` 로 가입 → 204, 행 값 `{"region":"부산"}` 그대로
    - 「가입의_칸_오류와_항목_오류는_한_422_에_모인다」 — 틀린 이메일 + 필수 빠짐 → `errorKeys` 에 `email`·`custom_fields.region` 둘(해석 4 Ruling 후보)
    - Review Focus 1·4 「가입_값_16385바이트는_새_주소와_기존_주소_모두_같은_422_이고_16384는_204」 — 끔 갈래, `note`(text) 정의
      - 16,385바이트: 새 주소·기존 활성·기존 비활성이 같은 422 `errors.custom_fields` 「16,384바이트 이하」, 행 증분 0
      - 16,384바이트: 새 주소 204, 행 값의 `octet_length` 가 16384
      - **기존 주소가 204 면 Red 이고 해석 4 (나)로 고친다** — 그 결과를 Step 3 결과 줄에 사실로 적는다
  - `OpenApiFileTest`
    - `/api/me/fields`(get·post), 응답 코드 집합은 경로 표
    - `MyFields`(`fields, values`)·`MyFieldsInput`(`custom_fields`)·`SignupInput`(`email, display_name, password, custom_fields`)
    - 가입 422 설명에 `custom_fields` 가 든다
- [ ] **Step 2: Red** — `-Dtest='CustomFieldsTest,UserFieldsApiTest,SignupApiTest'`. Expected: `merge` 인자 수(컴파일 실패) → 고친 뒤 `/api/me/fields` 404·가입이 `custom_fields` 를 무시(새 주소 204·행 값 `{}`).
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `PostsApiTest,OpenApiFileTest`, `gen:api`·`typecheck`. Expected: 실패 0. `SignupApiTest` 의 1-E3 시험은 단언을 고치지 않고 지난다(P2G-3 둘째 문장).
- [ ] **Step 4: 변이**(하나씩)
  - `dropUnknown` 갈래가 정의 없는 키를 `out.set` → P2G_2 둘 Red(대량 할당)
  - 키 꼴이 아닌 키도 저장 → `CustomFieldsTest` dropUnknown 시험 Red
  - 글 호출(`PostsController`)을 `true` 로 → `PostsApiTest` 「P2C_2_…」 Red
  - `MyFieldsInput` 에 `UUID id` 를 더하고 UPDATE 바인드를 `in.id() != null ? in.id() : actor.id()` 로 → P2G_5 Red
  - 가입 `merge` 를 INSERT 뒤로 → P2G_3 Red(행 +1, 인코딩 1)
  - 가입 INSERT 를 `ON CONFLICT (email) DO UPDATE SET custom_fields = EXCLUDED.custom_fields` 로 → 「기존_주소로의…」 Red
  - `users_custom_fields_shape` 매핑 빼기 → 16 KiB 시험 둘 Red(500)
- [ ] **Step 5: 커밋** `회원 항목 2: merge 에 dropUnknown(회원 항목은 모르는 키를 버리고 글은 422 그대로), 내 정보 항목 GET·POST /api/me/fields(본인 행만·필수는 병합 결과), 가입 세 갈래의 항목 검증(BCrypt·INSERT 앞, 기존 주소는 저장 안 함)·16 KiB 422` + ledger 줄

### Task 3: A-402 상세의 값(읽기 전용) + 백엔드 전체 (스펙 8.3·8.4 A-402, S-34, P2G-9(서버), 해석 11)

**Files:**
- Modify: `admin/UsersController.java` — `UserRow`·`UserDetail` 칸, 상세 문장 부질의(:234), 생성자에 `JsonMapper`, `UserFieldValue`
- 시험(Modify): `account/UserFieldsApiTest`, `OpenApiFileTest`(:145)
- 생성 파일: `openapi.json`·`schema.d.ts`

**Interfaces:**
- Consumes: Task 1 의 V19·`UserFieldsApiTest.field`·`values`
- Produces
  - `record UserFieldValue(String key, String label, String type, Object value)`(`UsersController` 안)
  - `UserDetail(…, boolean canResetPassword, List<UserFieldValue> customFields)` — JSON `custom_fields`

- [ ] **Step 1: 실패하는 시험**
  - `UserFieldsApiTest`
    - 「P2G_9_A402_상세는_지금_정의된_항목의_값만_정의_순으로_싣고_지운_정의의_값은_없다」
      - 정의 `a`(number, 순서 2)·`b`(multiselect, 순서 1)·`c`(text, 지움)·`d`(checkbox, 값 없음)
      - 회원 값 `{"a":3,"b":["x"],"c":"gone","x":"stray"}`
      - 상세 `custom_fields` 가 정확히 `[{key:"b",label,type:"multiselect",value:["x"]},{key:"a",…,value:3}]` 다. JSON 형(수·배열)이 그대로다
    - 「값이_없는_회원의_상세는_custom_fields_가_빈_배열」
    - 「P2G_9_A402_상세는_user_update_가_없으면_403_이고_A401_목록에는_값이_없다」 — 운영자(`user.view` 만)의 상세 403. admin 의 `GET /api/admin/users?q=<주소>` 몸에 값 표지(`p2g-mark`)가 없고 항목 칸이 그대로다
  - `OpenApiFileTest`
    - `UserDetail`(:145)에 `custom_fields`
    - `UserFieldValue`(`key, label, type, value`)
    - `components/schemas/JsonNode` 없음(기존 단언)
- [ ] **Step 2: Red** — `-Dtest='UserFieldsApiTest'`. Expected: `custom_fields` 칸 없음.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `UsersApiTest,ResetPasswordApiTest,UserStatusTest,OpenApiFileTest`, `gen:api`·`typecheck`. Expected: 실패 0. `UsersApiTest` 「상세_질의_수는_역할_수와_관계없이_같다」가 4 그대로 지난다. `schema.d.ts` 의 `UserFieldValue.value` 형을 결과 줄에 적는다(해석 11).
- [ ] **Step 4: 변이**(하나씩)
  - 부질의를 `jsonb_each(u.custom_fields)` 로(정의와 잇지 않음) → P2G_9 첫 시험 Red(지운 정의·`stray` 가 실린다)
  - A-401 `LIST`·`UserItem` 에 `custom_fields` 칸 → P2G_9 셋째 시험·`OpenApiFileTest` Red
- [ ] **Step 5: 커밋** `회원 항목 3: A-402 상세에 지금 정의된 회원 항목의 값(읽기 전용, 정의 순, 사용자 행 문장의 부질의 — 질의 수 그대로), A-401 목록은 그대로` + ledger 줄
- [ ] **Step 6: (묶음 A 끝) 셸 + 백엔드 전체**
  - `for t in tests/*.test.sh; do bash "$t" || exit 1; done`
  - `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test`
  - Expected: 실패 0. 숫자를 적는다(기준 + 새 시험). 해석 1 표 밖의 실패는 고치기 전에 멈추고 보고한다. Testcontainers 잔여 0 을 확인한다.

---

## 프런트·마감 — 묶음 B(Task 4~5)

### Task 4: 동적 폼 재사용 — `CustomFieldsForm` 문구 prop, 가입·내 정보 항목, A-402 값 표시 (스펙 8.5, P2G-8·9(화면), 해석 14·16, Review Focus 6)

**Files:**
- Modify
  - `src/front/src/shared/ui/CustomFieldsForm.tsx` — `changed?: string`
  - `src/front/src/features/account/SignupPage.tsx`
  - `src/front/src/features/auth/MePage.tsx` — `ProfileFields` 부품
  - `src/front/src/features/admin/UserDetailPage.tsx`
- 시험(Modify): `shared/ui/CustomFieldsForm.test.tsx`, `features/account/SignupPage.test.tsx`, `features/auth/MePage.test.tsx`, `features/admin/UserDetailPage.test.tsx`

**Interfaces:**
- Consumes(`schema.d.ts`, Task 1~3): `ProfileField`·`ProfileFieldList`·`MyFields`·`MyFieldsInput`·`SignupInput.custom_fields`·`UserDetail.custom_fields`·`UserFieldValue`, 경로 `/api/user-fields`·`/api/me/fields`. `shared/lib/customFields.ts` 의 `customFieldsSchema`·`initialValues`·`toPayload`·`errorSlot`·`slot`·`FieldValue`(그대로), `shared/ui/CustomFieldValue`
- Produces
  - `CustomFieldsForm({ defs, form, errors, changed }: { …; changed?: string })`
  - 쿼리 키 `["user-fields"]`(가입), `["me", "fields"]`(내 정보)

- [ ] **Step 1: 실패하는 시험**
  - `CustomFieldsForm.test`
    - 「머리_줄_문구는_changed_로_바꿀_수_있고_없으면_게시판_문구」
    - 「P2G_8_가입과_내_정보는_같은_부품을_쓰고_타입_분기를_새로_만들지_않는다」(`readFileSync` — `PostView.test` 「…가져오지_않는다」 꼴)
      - `SignupPage.tsx`·`MePage.tsx` 가 `@/shared/ui/CustomFieldsForm` 과 `@/shared/lib/customFields` 를 가져온다
      - 두 파일에 `case "multiselect"`·`case "checkbox"`·`type="checkbox"` 가 없다
      - `UserDetailPage.tsx` 가 `@/shared/ui/CustomFieldValue` 를 가져오고 `dangerouslySetInnerHTML` 이 없다
  - `SignupPage.test`(정의: `region` select 필수 「지역」, 선택지 「서울」·「부산」)
    - 「정의가_있으면_필수_고르기_칸을_그리고_고른_값을_custom_fields_로_보낸다」 — `#cf-0` 이 「지역 (필수)」 라벨의 combobox, 링크 모양 본문 `{email, display_name, custom_fields: {region: "서울"}}`
    - 「항목_필수를_비우면_요청_0_이고_입력해_주세요」
    - 「서버_422_custom_fields_점_키는_그_칸_옆이고_초점이_간다_짝_없는_키는_회원_항목이_바뀌었습니다」
    - 「정의가_0개면_custom_fields_를_보내지_않는다」 — `/api/user-fields` 200 `{items: []}` → 본문 칸이 `email, display_name` 뿐
    - 기존 시험(정의 읽기 404)은 그대로 지나야 한다
  - `MePage.test`(`/api/me/fields` 를 경로로 가르는 처리기)
    - 「회원_항목이_있으면_지금_값으로_채워_보이고_고친_칸만_보낸다」 — 값 `{region: "서울", note: "a"}`, `region` 만 바꿔 「회원 항목 저장」 → 몸 `{custom_fields: {region: "부산"}}`
    - 「저장하면_알림이고_다시_읽은_값이_처음_값이다」 — 알림 「회원 항목을 저장했습니다」, 다시 읽은 뒤 바로 저장하면 몸이 `{custom_fields: {}}`
    - 「서버_422_는_그_칸_옆이다」
    - 「정의가_없으면_회원_항목_절이_없다」 — h2 「회원 항목」 없음, 「회원 항목 저장」 없음
    - 「회원_항목_읽기_실패는_alert_가_아닌_글자다」 — 500 → 글자 「회원 항목을 불러오지 못했습니다」, `queryAllByRole("alert")` 0
    - Review Focus 6 「회원_항목_쿼리_키는_me_아래다」 — 캐시에 `["me", "fields"]` 가 있고, `removeQueries({ queryKey: ["me"] })` 뒤에는 없다
    - 기존 시험은 그대로 지나야 한다
  - `UserDetailPage.test`
    - Review Focus 6 「P2G_9_회원_항목_값은_글자로만_그리고_url_은_linkHref_를_지난_것만_링크」 — `custom_fields` `[{key:"bio",label:"소개",type:"text",value:"<img src=x onerror=alert(1)>"},{key:"home",label:"누리집",type:"url",value:"javascript:x"},{key:"site",label:"사이트",type:"url",value:"https://example.test/"}]`
      - h3 「회원 항목」 아래 `dt`·`dd`, 첫 값은 글자 그대로이고 `img` 요소가 없다
      - `javascript:x` 는 링크가 아니다. `https://example.test/` 는 링크다
      - 고치는 입력 칸이 그 절에 없다
    - 「회원_항목_값이_없으면_절이_없다」 — `custom_fields: []`·칸 없음 둘 다
- [ ] **Step 2: Red** — `cd src/front && nice -n 19 npx vitest run src/shared/ui/CustomFieldsForm.test.tsx src/features/account/SignupPage.test.tsx src/features/auth/MePage.test.tsx src/features/admin/UserDetailPage.test.tsx`. Expected: 칸·절 없음, prop 무시.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `src/features/boards/PostEditPage.test.tsx`(머리 줄 기본 문구), `npm run typecheck`, `bash tests/html-sinks.test.sh`. Expected: 실패 0. html-sinks 예외 표는 바뀌지 않는다(새 `href={`·`dangerouslySetInnerHTML` 없음).
- [ ] **Step 4: 변이**(보안만, 하나씩)
  - `UserDetailPage` 값을 `dangerouslySetInnerHTML` 로 → P2G_9 Red + html-sinks Red
  - `UserDetailPage` 에서 `CustomFieldValue` 대신 `type === "url" ? <a href={value}>` → P2G_9 Red(`javascript:x` 링크) + html-sinks Red
  - 내 정보 쿼리 키를 `["profile-fields"]` 로 → 「회원_항목_쿼리_키는_me_아래다」 Red
- [ ] **Step 5: 커밋** `회원 항목 4: 가입·내 정보에 같은 동적 폼 부품(머리 줄 문구 prop, 정의 0개면 보내지 않음, 내 정보 값 키는 me 아래), A-402 상세에 회원 항목 값 읽기 전용(글자로만)` + ledger 줄

### Task 5: ▶ A-406 화면·메뉴·E2E·PR 2-G 경계 — `FieldDefsPage` 추출, `UserFieldsPage`, 메뉴 「회원 항목」, 작업 로그 라벨, `user-fields.spec`, 문서·결정 문서, 전체 시험·빌드·공개 점검·PR 본문 초안 (스펙 8.5 A-406, P2G-1, 해석 9·15·17, 「자리 가정 정정」 표)

**Files:**
- Create
  - `src/front/src/features/admin/FieldDefsPage.tsx`
  - `src/front/src/features/admin/UserFieldsPage.tsx`, `UserFieldsPage.test.tsx`
  - `src/front/e2e/user-fields.spec.ts`
- Modify
  - `features/admin/BoardFieldsPage.tsx`(한 줄 감싸기), `features/admin/AdminLayout.tsx`(`ADMIN_SCREENS` 한 줄·`path` 형)
  - `AdminLayout.test.tsx`(:175 + 새 시험), `features/admin/OplogPage.tsx`·`OplogPage.test.tsx`(라벨 셋)
  - E2E `e2e/admin.spec.ts:8`
  - `docs/decisions.md`, `docs/appendix-a.md`, `docs/appendix-b.md`, 스펙(Step 5)

**Interfaces:**
- Consumes: `/api/admin/user-fields…`(Task 1), `UserFieldItem`·`UserFieldList`·`UserFieldInput`·`Created`, `BoardFieldsPage` 의 지금 본문(:57-227), E2E `installSite`·`loginAdmin`·`login`·`watch`(`stack.ts`), `adminPost`(`mailbox.ts`)
- Produces
  - `export function FieldDefsPage({ kind, boardId }: { kind: "board" | "user"; boardId?: string })`
  - `export function UserFieldsPage()`, 라우트 `/admin/user-fields`

- [ ] **Step 1: 실패하는 시험**
  - `UserFieldsPage.test`
    - 「목록은_라벨_키_타입_필수_순서를_글자로_그리고_목록에_보임_칸이_없다」 — 라벨 `<b>x</b>` 가 글자, 「목록에 보임」 체크 칸·글자가 없다
    - 「새_항목을_만들면_show_in_list_없이_보낸다」 — 몸의 칸이 정확히 `key, label, type, required, options, sort_order`
    - 「예약_키_email_은_요청_전에_쓸_수_없는_키입니다」 — 요청 0
    - 「키나_타입을_바꾸면_회원_값_안내로_묻고_보낸다」 — 대화상자 「회원 항목을 바꿀까요?」
    - 「지우기는_회원이_넣은_값은_남는다고_묻는다」
    - 「409_는_서버_문구를_알린다」
  - `BoardFieldsPage.test` — 고치지 않고 지나야 한다(추출의 회귀 지킴)
  - `AdminLayout.test` :175(해석 1), 새 「can_user_update_면_회원_항목이_사용자_바로_뒤」(`href` `/admin/user-fields`)
  - `OplogPage.test` 「회원_항목_동작_셋의_이름표」
- [ ] **Step 2: Red** — `npx vitest run src/features/admin/UserFieldsPage.test.tsx src/features/admin/AdminLayout.test.tsx src/features/admin/OplogPage.test.tsx`. Expected: 모듈 없음·메뉴 없음·라벨 없음.
- [ ] **Step 3: 구현 → Green** — 같은 명령 + `src/features/admin/BoardFieldsPage.test.tsx`, `npm run typecheck`, `bash tests/html-sinks.test.sh`. Expected: 실패 0. 변이는 없다(보안 논리가 아니다 — 판정은 서버).
- [ ] **Step 4: E2E** — `e2e/user-fields.spec.ts` 하나(P2G-1): 「관리자가 A-406 에서 필수 고르기 항목을 더하면 가입 화면에 나오고, 가입한 회원이 내 정보에서 그 값을 보고 고치며, 320px 에서 가로 스크롤이 없다」
  - 준비: `installSite`·`loginAdmin` 뒤 `adminPost(page, "/api/admin/settings", 204, { name: "E2E 사이트", email_verification_required: false, signup_method: "password", signup_closed: false })`(인증 끔 — `signup.spec` :15 꼴)
  - 관리자: 메뉴 「회원 항목」 → 키 `region`·라벨 「지역」·타입 「하나 고르기」·필수·선택지 「서울」「부산」 저장 → 목록에 「지역」
  - 방문자 문맥(`watch`): `/signup` 에 「지역 (필수)」 칸 → 비우고 「가입」이면 「입력해 주세요」 → 「서울」 고르고 가입 → 「가입 신청을 받았습니다」
  - 그 회원으로 `login` → `/me` 에 h2 「회원 항목」, 「지역」 칸 값 「서울」 → 「부산」으로 바꿔 「회원 항목 저장」 → 알림 → 새로 고침 뒤 「부산」
  - 320px 에서 `/signup`·`/me` 의 `scrollWidth - clientWidth ≤ 0`, CSP 예외 없음(`seen.check()`)
  - Red 확인: `SignupPage` 에서 `CustomFieldsForm` 을 빼면(`false && …` — 빌드의 `noUnusedLocals`) Red 다. 결과를 적고 되돌린다.
  - `admin.spec:8` 메뉴 배열(해석 1)
  - 실행: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B -DskipTests package`, 그다음 `cd src/front && nice -n 19 npx playwright test e2e/user-fields.spec.ts e2e/admin.spec.ts e2e/users.spec.ts e2e/signup.spec.ts e2e/me.spec.ts e2e/fields.spec.ts`. Expected: 실패 0. `users.spec` 은 바꾸지 않고 지나야 한다(해석 1).
- [ ] **Step 5: 문서 정정**(「자리 가정 정정」 표)
  - 스펙 8.3 표 아래 「결과(2-G)」 — snake_case 칸, 응답 코드 집합, 스키마 이름(`ProfileField` 등), `/me` 처리기 자리
  - 스펙 8.4 「결과(2-G)」 — `dropUnknown` 규칙(null 도 무시, 객체 아닌 입력 422), 가입 검증 자리와 한 422 맵, 16 KiB 와 ON CONFLICT 의 실제 순서(Task 2 결과), 정의 다시 만들기의 값 되살아남(해석 9), 요약은 키뿐(해석 8)
  - 스펙 1.8·1.9 2-G 행 「결과(2-G)」 — 시험 이름
  - 스펙 11절 — 「정의를 지운 뒤 같은 키로 다시 만들면 회원 값이 되살아난다」 한 줄
  - 스펙 P2G-1~9 끝에 「결과(2-G): <시험 이름>」 한 줄씩
  - 부록 A FR-215, 부록 B P-103·P-108·A-402·A-406
- [ ] **Step 6: 결정 문서** — `## Phase 2-G 구현 결과 (<날짜>)` 절을 「Phase 2-F 독립 최종 검토」 뒤에 둔다. 담는 것:
  - 기본 사실: Task 별 커밋, 마이그레이션 `V19__user_fields.sql` 하나, 새 의존성 없음(`git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 빈 값)
  - 이 계획 「스펙 해석」 1~17 의 실제 결과
    - Ruling 후보: 해석 3(객체 아닌 입력)·4(한 422 맵)·5(지금 정의된 키만·나중 쓴 쪽)·7(상한 없음)·8(요약 키뿐)·9·11·14·15·16
    - 사실로 적을 것: 16 KiB 와 ON CONFLICT 순서(해석 4 추정의 결과와 고른 (가)·(나)), `UserFieldValue.value` 의 생성 형
  - 바뀐 기존 시험: 해석 1 의 표와 `git diff main...HEAD --numstat` 으로 삭제 줄이 있는 시험 파일 전부
  - 변이 결과: Task 별 개수, 처음부터 Green 이던 것과 대신한 변이
  - 수치
    - 시험 숫자
    - 묶음 크기: `index`·`AdminGate`·`SignupPage`·`MePage` chunk, 2-F 값과 견준다
    - `grep -l 'user-fields' dist/assets/index-*.js` 가 빈 값인지(가입·내 정보는 lazy chunk, A-406 은 `AdminGate`)
  - 대조
    - P2G-1~9 — 아래 대조표의 시험 이름
    - 계획 Review Focus 여섯
    - 원문 86 점검표 가운데 2-G 에 닿는 행: 2.1 처리기 권한, 2.5 대량 할당(고정 레코드·`dropUnknown`), 4.1 바인딩(키는 칸 값으로만), 4.5 대량 할당, 4.8 본문 상한(16 KiB), 4.11 XSS
  - 최종 검토에 넘길 것
    - 해석 9 값 되살아남(2-C M-4 부류), 해석 5 동시 저장
    - 필수 항목을 나중에 더하면 기존 회원은 다음 내 정보 저장에서 채워야 한다(가입·표시 이름은 막지 않는다)
    - 320px 는 클래스 단언과 로컬 E2E 뿐(Linux 글꼴은 CI 몫)
  - Phase 2 끝 측정에 넘기는 것: 기준 숫자, `index` 기준값, 가입 요청의 정의 SELECT 하나
  - 사용자 확인 목록: 위 Ruling 후보, 「Phase 2 결정」의 「사용자 확인 전」 항목 그대로
- [ ] **Step 7: 전체 시험·빌드**
  - 명령
    - `nice -n 19 mise run test`
    - `nice -n 19 mise run e2e`(전체 — PR 경계에서 한 번, jar 를 이 브랜치에서 다시 빌드한다)
    - `cd src/front && nice -n 19 npm run build`
  - 셸·백엔드·프런트·E2E 의 통과·실패 숫자를 적는다. 기준은 셸 322, 백엔드 Task 3 Step 6 숫자, 프런트 835, E2E 83 이다.
  - 백엔드는 `git diff --stat <Task 3 커밋> -- src/back` 이 비어 있으면 다시 돌리지 않고 그 사실을 적는다. 못 돌린 것은 「미실행」과 이유를 적는다.
  - 빌드는 「larger than 500 kB」 0줄이어야 한다. `index` 증분이 +15 kB 를 넘으면 sourcemap 으로 몫을 나눠 적는다.
  - 계획에 없던 기존 시험이 깨지면 고치기 전에 멈추고 보고한다.
- [ ] **Step 8: 공개 점검**
  - `bash scripts/check-public.sh $(git diff --name-only main...HEAD)` 가 exit 0 이다.
  - `git config user.email` 이 noreply 다.
  - 스크래치·`dist/`·`test-results/` 를 정리한다.
- [ ] **Step 9: 커밋** `회원 항목 5: A-406 화면(게시판 필드 화면 본문을 FieldDefsPage 로 꺼내 함께 씀)·메뉴 「회원 항목」, 작업 로그 라벨, E2E user-fields.spec·메뉴 배열, 2-G 구현 결과, 스펙 결과 줄·정정, 부록 A·B` + ledger 줄
- [ ] **Step 10: 완료 기준 대조** — P2G-1~9 가 모두 시험 이름을 가진다. 빈 줄이 있으면 그 시험을 먼저 만든다.
- [ ] **Step 11: advisor** — 커밋한 뒤, 끝났다고 말하기 전에 부른다.
- [ ] **Step 12: PR 본문 초안**(주 세션에 넘긴다 — push·PR 은 사용자 승인 뒤). 반드시 넣는 것:
  - 맨 위: 사용자 확인 전
    - 해석 3·4: 회원 항목은 모르는 키를 버린다(글은 422 — 비대칭, 스펙 15절 5), 객체 아닌 입력은 422, 가입은 칸 오류와 항목 오류를 한 422 로
    - 해석 4: 16 KiB 와 계정 유무 — 고른 (가)·(나)
    - 해석 5·8·9: 지금 정의된 키만 보임, 동시 저장은 나중 쓴 쪽, 요약은 키뿐, 정의를 다시 만들면 값이 되살아남
    - 해석 7: 정의 개수 상한 없음
    - 해석 14·15·16: 화면 자리·문구, `FieldDefsPage` 추출, 메뉴 자리
  - 마이그레이션 `V19__user_fields.sql`·새 의존성 없음 한 줄
  - 머지된 동작 변경
    - A-406 「회원 항목」(user.update — 시드에서는 관리자만)
    - 가입 세 갈래의 항목 칸과 검증(기존 주소는 값 저장 안 함, 응답은 새 주소와 같다)
    - 내 정보 「회원 항목」, A-402 상세의 읽기 전용 값
    - 작업 로그 `user.field_*` 셋
  - 줄인 것: A-401 목록 열 없음(S-20). Phase 2 끝 메모리 측정은 이 PR 뒤에 한다.
  - 묶음 크기 한 줄
  - 끝에 `🤖 Generated with [Claude Code](https://claude.com/claude-code)`

---

## 완료 기준 대조표 (스펙 8.6)

| 기준 | 시험 | Task |
|---|---|---|
| P2G-1 E2E | `e2e/user-fields.spec.ts`(`CustomFieldsForm` 빼는 변이로 Red) | 5 |
| P2G-2 예약 키·409·모르는 값 키·글 422 그대로 | `UserFieldsApiTest` 「P2G_2_예약_키…」·「P2G_2_같은_키는_409…」·「P2G_2_내_정보_저장의_모르는_키…」, `SignupApiTest` 「P2G_2_가입의_모르는_키…」, `CustomFieldsTest` dropUnknown 둘, `PostsApiTest` 「P2C_2_…」(그대로) | 1·2 |
| P2G-3 가입 세 갈래 422·정의 없으면 그대로 | `SignupApiTest` 「P2G_3_…」, 1-E3 시험 단언 무변경 | 2 |
| P2G-4 정의 삭제 뒤 값 보존 | `UserFieldsApiTest` 「P2G_4_정의를_지워도_회원_값이…」·「P2G_4_정의를_지워도_값이_남고_내_정보…」 | 1·2 |
| P2G-5 `/me` 다른 칸 무시·남의 값 | `UserFieldsApiTest` 「P2G_5_…」 | 2 |
| P2G-6 작업 로그·NOT_TARGETS | `UserFieldsApiTest` 「P2G_6_…」, `ReauthTargetsTest` | 1 |
| P2G-7 공개 정의만 | `UserFieldsApiTest` 「P2G_7_…」 | 1 |
| P2G-8 같은 부품 | `CustomFieldsForm.test` 「P2G_8_…」, `SignupPage.test`·`MePage.test` 의 `#cf-0` 시험 | 4 |
| P2G-9 A-402 값·403·A-401 없음 | `UserFieldsApiTest` 「P2G_9_…」 둘, `UserDetailPage.test` 「P2G_9_…」 | 3·4 |

## 묶음 경계(구현 에이전트가 한 번에 돌리는 단위)와 PR 경계

| 묶음 | Task | 산출물 | 묶음 끝의 확인 |
|---|---|---|---|
| A 백엔드 | 1·2·3 | V19·A-406 API·공개 정의·작업 로그·재인증 분류, `merge(dropUnknown)`·`/me` 값·가입 검증, A-402 값 | Task 별 클래스 + `OpenApiFileTest`, 끝에 셸 + 백엔드 전체(Task 3 Step 6) |
| B 프런트·마감 | 4·5 | 가입·내 정보 항목·A-402 표시, A-406 화면·메뉴·라벨·E2E·문서·PR 메모 | 전체(`mise run test`·`mise run e2e`·빌드) |

- 차례는 바꾸지 않는다.
  - Task 2 는 Task 1 의 `ProfileFieldsController.defs`·`UserFieldsApiTest` 도우미·V19 를 쓴다.
  - Task 3 은 Task 1 의 V19·도우미를 쓴다.
  - Task 4 는 Task 1~3 의 `schema.d.ts` 에, Task 5 는 Task 1 의 A-406 경로와 Task 4 의 가입·내 정보 화면에 기댄다.
  - Task 5 의 jar 는 Task 1~3 을 담아야 한다.
- **PR 경계는 Task 5 Step 9 커밋이다.** PR 하나(2-G)이고 마이그레이션은 V19 하나다. push·PR 생성은 주 세션이 사용자 승인 뒤에 한다.

## 자체 검토

1. **스펙 범위** — 8절을 Task 1~5 가 덮는다.
   - 8.2 V19 는 Task 1(해석 10)
   - 8.3: A-406 넷·공개 정의는 Task 1, 가입·`/me` 둘은 Task 2, A-402 는 Task 3
   - 8.4: 정의 검사·전역 유일은 Task 1, `dropUnknown`·가입·`/me`·값 보존은 Task 1·2, A-402 표시는 Task 3·4, A-401 열 없음은 「하지 않는 것」
   - 8.5: 가입·내 정보·A-402 화면은 Task 4, A-406 화면·메뉴는 Task 5
   - 8.6: 위 대조표
   - 그 밖의 절: 1.8 은 Task 1(기록)·5(라벨), 1.9 는 Task 1, 11절 한 줄은 Task 5
   - 경계: A-401 열·A-402 값 고치기·관리자 생성의 프로필 칸·정의 개수 상한·측정은 어느 Task 에도 없다 — 의도다(「하지 않는 것」).
2. **보안 Red**(변이를 거는 곳)
   - 권한(`USER_UPDATE`)과 예약 키: Task 1
   - 대량 할당(`dropUnknown`·글 422 유지)·본인 행·가입 검증 자리·기존 주소 무저장·16 KiB: Task 2
   - 정의와 이은 값만·A-401 무노출: Task 3
   - XSS·`javascript:` 링크·캐시 키: Task 4
3. **이름 일치** — Task 사이에서 맞춘 이름
   - `CustomFields.defErrors`(Task 1 → `BoardFieldsController`), `CustomFields.merge(…, dropUnknown)`(Task 2 → `PostsController`·가입·`/me`)
   - `ProfileFieldsController.DEFS`·`defs`·`ProfileField`(Task 1 → 2·4), `MyFields`·`MyFieldsInput`(Task 2 → 4)
   - `UserFieldItem`·`UserFieldList`·`UserFieldInput`(Task 1 → 5), `UserFieldValue`·`UserDetail.customFields`(Task 3 → 4)
   - `OperationLog.Action.USER_FIELD_*`(Task 1 → 5 라벨)
   - `UserFieldsApiTest.field`·`values`(Task 1 → 2·3)
   - 프런트 `CustomFieldsForm` 의 `changed`(Task 4), `FieldDefsPage`·`UserFieldsPage`(Task 5)
4. **기존 호출처**
   - `CustomFields.merge` 는 `PostsController:334` 와 `CustomFieldsTest` 뿐이다(grep 확인).
   - `BoardFieldsController.errors` 는 그 클래스 안 `create`·`update` 둘이다.
   - `SignupInput` 생성은 처리기 바인딩과 `SignupApiTest` :218·:511 둘이다. `SignupController` 생성자는 바뀌지 않는다(해석 6).
   - `UsersController` 를 직접 만드는 시험이 없다(grep 확인 — `Created` 만 다른 컨트롤러가 쓴다).
   - `CustomFieldsForm` 은 `PostEditPage` 가 부르고, 새 prop 은 선택이다.
5. **분량** — Task 다섯(요청 4~6 안), 묶음 둘이다. 시그니처·SQL 핵심 조건·시험 이름·단언·명령·변이만 적었다. 코드 덩어리는 옮기지 않았다.
