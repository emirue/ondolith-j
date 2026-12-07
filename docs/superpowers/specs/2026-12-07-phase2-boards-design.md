# Phase 2 설계 — 게시판(2-A~2-G)

작성 2026-12-07, 스펙 담당(역할 에이전트). **사용자 확인 전.** 브랜치 `docs/phase2-boards-survey`(`d3f0e91`, main `4ee1dd4`). 원문 ondolith(`~/projects/emirue/ondolith`, `174a6b5`)는 읽기만 했다.

- **결정의 정본**: `docs/decisions.md` 맨 끝 「Phase 2 결정 (2026-12-07, 역할 에이전트 결정 — 사용자 확인 전)」 절이다(BQ1~BQ28, 4.3 12행, 하위 단계 확정, Review Focus 셋). 개요 `docs/superpowers/specs/2026-12-07-phase2-boards-overview.md` 는 범위·위험의 출처다. 이 스펙은 그 결정을 구현할 수 있는 모양으로 옮긴다. 결정이 비워 둔 자리는 이 스펙이 정했고 9절에 번호를 달아 모았다.
- **기능 상세의 단일 출처**: 원문 `docs/` 다. 원문과 같은 것은 문서 이름·절만 적고 옮기지 않는다(예: `ondolith 19-screen-io.md A-305`). 구조 가정(서버가 HTML 을 그린다)은 이 저장소 결정이 이긴다.
- **표기**: 「확인」은 이 작업에서 파일·코드를 직접 읽은 사실이고, 「추정」은 보지 않은 판단이다. 「구현 때 확인」은 13절에 모았다.
- **이 작업은 문서만 썼다.** 코드·빌드·시험·Docker 는 돌리지 않았다. `docs/decisions.md` 는 고치지 않았다 — 이 스펙의 해석(9절)을 결정 문서에 옮기는 일은 주 세션 몫이다.
- **측정**: 하위 단계 개발 중에는 재지 않는다. Phase 2 메모리 측정은 2-G 뒤 한 번 한다(사용자 지시 2026-12-03, BQ10). 스펙·계획에 측정 Task 를 두지 않는다.
- **완료 기준 번호**는 `P2A-n` ~ `P2G-n`(Phase 2 + 단계 글자)이다. `E2…` 꼴은 1-E2 의 `E2-n` 과, 2-E 의 `E2E-n` 이 브라우저 시험 「E2E」와 헷갈려서 쓰지 않았다.

---

## 0. 결정 대응·달라지는 곳·나누기

### 0.1 결정 → 스펙 절

| 결정 | 요지 | 스펙 절 |
|---|---|---|
| BQ1 (다) | FR-215 만 2-G, FR-212 는 Phase 3 | 8절, 0.2 |
| BQ2 (라) | 비밀글은 못 읽는 사람에게 어디에도 없다 | 1.2, 1.6, 3절 |
| BQ3 (가) | 갤러리·480px 썸네일·`cover_media_id` — 2-E | 6절 |
| BQ4 (나) | 정렬 키 셋(최신·조회수·제목), 기본 방향만, 필터는 `q` | 3절, 7절 |
| BQ5 (나) | `boards.skin` = 페이지 모양 셋(`PageTemplates`) | 2절 |
| BQ6 (가) | 글 허용 목록 = 페이지와 같음, 평문은 jsoup `text()` | 3절 |
| BQ7 (가) | 공개 메뉴가 못 읽는 게시판 링크를 뺀다 | 2절, 0.2 |
| BQ8 (가)+ | 글·댓글 한도 없음, 사진·첨부 올리기만 계정 한도 | 1.10, 6절 |
| BQ9 (나) | 역할 생성 없음, 범위 부여는 내장 다섯 역할에 | 0.2, 2절 |
| BQ10 | 측정 프로필은 Phase 끝에 정한다 | 14절 |
| BQ11 (나) | 판정은 SQL 술어 조각 하나, 모드 둘(공개 읽기·조정) | 1.2 |
| BQ12 (가) | `@BoardScope` 표시, `GuardCheck` 가 셈, 시험 표 대조 | 1.5 |
| BQ13 (다) | 요청자는 전역 보유만 센다, R2 는 범위 행도 키로 | 1.3, 1.4 |
| BQ14 (나) | 프리셋에도 R4 | 2절 |
| BQ15 (다) | 게시판 응답 `can` = 이 게시판, `/api/me` = 전역 또는 어느 게시판 | 1.3, 3·5절 |
| BQ16 (나) | `Permission.scoped` enum 칸, 여섯 | 1.5 |
| BQ17 (가) | V13 에 여덟 + 전역 시드, 단계별 WARN 집합 단언 | 1.5, 각 단계 완료 기준 |
| BQ18 (가) | 모르는 커스텀 필드 키 422, 안 보낸 키는 기존 값 유지 | 4절 |
| BQ19 (가) | 필드별 상한 없음, JSONB 16,384바이트만 | 4절 |
| BQ20 | 쪽 번호 10개·상한 없음·요청마다 셈, `q` 면 10,000건 상한 | 3절, 7절 |
| BQ21 (다) | 쿠키 없음, (IP, 글) 1시간 거르기 + 30초 모아 쓰기 | 3절 |
| BQ22 (나) | 글 먼저 저장, 첨부는 글 경로로 한 파일씩·스트리밍·행 잠금 | 6절 |
| BQ23 (가) | 검증된 판별 라이브러리(후보 Tika core), 2-E 첫 Task 에서 확인 | 6절, 13절 |
| BQ24 (나) | 게시판 삭제가 메뉴를 건드리지 않음, 확인은 대화상자 + 재인증 | 2·3절 |
| BQ25 (가) | 빈 표시 이름은 고정 문구, `Cf` 는 그대로(`ponytail:`) | 3절 |
| BQ26 (가) | 쓰기 지점 넷에 인증 전 거부, R10 없음 | 1.10 |
| BQ27 (나) | `rel` 붙이지 않음, Phase 4 에서 다시 | 0.2 |
| BQ28 (가)(가) | `search_vector`·GIN 은 V14, 비밀글은 읽을 수 있는 사람의 검색에만 | 3절, 7절 |
| 4.3-1 | V13 + SQL 넷 같은 PR | 1.4, 2절 |
| 4.3-2~7·9·10 | 각 BQ 로 | 위 행 |
| 4.3-8 | 로그인 기록·P-109 상한 바꾸지 않음 | 0.2 |
| FR-702 | 대시보드 위젯은 Phase 3 | 0.2 |
| 4.3-12 | 편집기는 공개 쓰기·수정 화면 lazy 뒤, E2E 셋 | 3절 |
| 표시만 둘 | 사진 공개 범위, 공개 API `no-store` | 11절 |
| Review Focus 1~3 | 시험 표, SQL 넷, 허용 방향 | 1.6, 1.4, 2절, 12절 |

### 0.2 Phase 1 과 달라지는 곳

| 무엇이 | Phase 1 | Phase 2 | 근거 |
|---|---|---|---|
| 회원 탈퇴 FR-212·P-110 | 1-E 스펙 45행 「Phase 2(원문 배정)」 | **Phase 3** | BQ1 Ruling |
| 역할 생성·삭제·이름 변경 | 1-B Q7 「Phase 2(게시판별 권한이 생길 때)」 | **넣지 않는다** — 범위 부여는 내장 역할에 | BQ9 Ruling |
| 대시보드 위젯 FR-702 | 1-B 미룬 표 「Phase 2 이후」 | **Phase 3**(최근 글·주문 요약을 함께) | FR-702 Ruling |
| 공개 메뉴 `GET /api/menus` | 「세션·권한을 읽지 않는다, 바이트까지 같다」(1-C4 스펙 47·52행) | 게시판 링크 항목은 요청자 권한에 따라 빠진다 — **같은 권한이면 같다** | BQ7 Ruling |
| `Actor.permissions`·authority | 역할 부여 키 전부 | **전역 부여(`board_id IS NULL`)만**. 새 칸 `anyBoard` = 전역 ∪ 범위 부여 키 | 4.3-1 ①, BQ13 |
| `/api/me` 의 `can` | 유효 권한 | `anyBoard` — 범위 가능 키 여섯은 「전역 또는 어느 게시판에서든」 | BQ15 |
| 익명 요청의 권한 | 질의하지 않음(1-A) | 여전히 `ActorQuery` 를 부르지 않는다. 게시판·메뉴 데이터 질의 하나가 `anonymous` 부여를 술어로 함께 읽는다(1.2) | BQ11, 1-A 스펙 77행 |
| `role_permissions` 유일성 | `UNIQUE (role_id, permission_id)` | `UNIQUE NULLS NOT DISTINCT (role_id, permission_id, board_id)` | 4.3-1 |
| R2·R4 `covers` | `RolesController` 의 static 함수 | `Actor.covers(Set<Permission>)` 로 옮긴다 — 프리셋(`board` 패키지)도 같은 함수를 쓴다 | BQ14, 9절 S-7 |
| V2 「쓰는 권한만 심는다」 | 미사용 WARN 0 | 2-A~2-D 동안 정해진 WARN 집합이 남고 2-E 뒤 0(단계마다 시험) | BQ17 |
| 요청 크기 예외 | 정확히 한 경로(`POST /api/admin/pages/media`) | 세 경로(사진 둘·첨부 하나), 경로 변수는 정확한 꼴의 정규식 | BQ22, 6절 |
| 사진 처리 자리 | `MediaUploadController` 안 `Semaphore(1)` | 공용 빈 하나를 A-310·P-214 가 함께 쓴다. A-310 도 480px 썸네일을 만든다 | BQ3, BQ8 |
| `media` 썸네일 | V6 이 뺐다 | V17 `thumb_mime` 로 되살린다 | BQ3 |
| `RichEditor` | `features/admin/`, 사진 올리기 경로 고정 | 2-B 에서 `shared/ui/` 로 옮기고, 2-E 에서 올리기를 함수 prop 으로 | 9절 S-22 |
| 재인증 대상 표 | 1-B2·1-E 행 | `POST /api/admin/boards/{id}/delete` 가 더해진다 | BQ24, 1.9 |
| 「인증 전 계정은 글쓰기 불가」 | 막을 지점이 없었다(1-E 0.1) | 쓰기 지점 넷에서 막는다 | BQ26 |
| `nofollow` 재검토 | 1-C1 「Phase 2 게시판에서」 | Phase 4 로 넘긴다 | BQ27 |
| 회원 로그인 기록·P-109 상한 | U-E4·1-E 3.6 | 바꾸지 않는다 | 4.3-8 |

### 0.3 하위 단계 — 단계마다 PR 하나, 이 순서로 머지

| 단계 | 이름 | 마이그레이션 | 의존 | 고치는 기존 코드(요지) |
|---|---|---|---|---|
| 2-A | 게시판 정의·범위 권한 | `V13__boards.sql` | Phase 1 | `ActorQuery`·`Actor`·`RolesController`·`UsersController`(covers)·`MeController`·`GuardCheck`·`ops/MenuController`·`RolesPage.tsx`·`AdminLayout.tsx` |
| 2-B | 글 | `V14__posts.sql` | 2-A | A-304·A-305(글 수·`allow_secret`), `RichEditor` 이동, `App.tsx` 공개 경로 |
| 2-C | 커스텀 필드 | `V15__board_fields.sql` | 2-B | 2-B 글 API(쓰기·목록·보기) |
| 2-D | 댓글 | `V16__comments.sql` | 2-B | 2-B 목록(댓글 수)·게시판 응답(`can.comment`)·A-305(`allow_comments`) |
| 2-E | 첨부·회원 사진·갤러리 | `V17__attachments.sql` | 2-B | `MediaUploadController`·`Photo`·`RequestSizeLimit`·`ops/MediaController`·P-207·A-305 삭제(파일 실물)·`RichEditor` |
| 2-F | 글 관리·검색 | 없음(BQ28 (가)) | 2-B, 2-E | 2-B 목록(`q`) |
| 2-G | 회원 프로필 항목(FR-215) | `V18__user_fields.sql` | 2-C | `SignupController`(세 갈래)·`/me`·`SignupPage.tsx`·`MePage.tsx` |

- 마이그레이션 번호는 이 머지 순서대로다. 순서를 바꾸면 번호도 머지 차례로 다시 매긴다(결정 「하위 단계 나누기 확정」).
- 표의 칸은 그 칸을 쓰는 단계의 마이그레이션이 더한다. 미리 두지 않는다.
- 2-D·2-E 는 서로 독립이지만 순서는 고정이다(무거운 작업은 한 번에 하나).

---

## 1. 공통

### 1.1 자리

- **백엔드**: 새 패키지 `dev.ondolithj.board`(요청서 6절 「board」)에 공개·관리 처리기, 프리셋, 조회수, 첨부 저장을 둔다. 관리 처리기도 여기 둔다 — 경로가 `/api/admin/...` 이면 기동 점검이 관리자 규칙을 건다(패키지가 아니라 경로로 본다, `GuardCheck.checkAdminPaths`).
- 읽기 술어 조각과 `@BoardScope` 는 `auth` 에 둔다(`auth/BoardAccess.java`·`auth/BoardScope.java`). `ActorQuery` 의 R9 방문자 키·superuser 술어를 다시 쓰고, `ops/MenuController`(공개 메뉴)도 쓴다. `auth → board` import 는 만들지 않는다.
- 커스텀 필드 검증기는 `shared/CustomFields.java`(2-C) — 2-G 의 `account` 가 쓴다(`account → board` import 를 만들지 않는다).
- **프런트**: 공개 화면은 `src/front/src/features/boards/`(요청서 5절 「boards」), 관리 화면은 기존 관례대로 `features/admin/`. 동적 폼은 `shared/ui/CustomFieldsForm.tsx` + `shared/lib/customFields.ts`(2-C, 2-G 재사용). 쿼리 키는 `features/boards/queries.ts` 한 곳.

### 1.2 읽기 규칙 — 술어 조각 하나(BQ11)

`auth/BoardAccess.java` 가 SQL 조각을 만드는 상수·정적 함수만 갖는다. **모든 공개 읽기·쓰기 질의와 조정 질의가 이 조각을 WHERE 에 넣는다. 조회한 뒤 Java 에서 거르지 않는다**(원문 12-screens-public.md P-201 「조회 후 거르면 건수로 존재가 샌다」).

- **머리 CTE**: `WITH actor AS MATERIALIZED (SELECT ?::uuid AS uid, ?::boolean AS su)` — 바인드는 늘 이 둘이 먼저다(uid 는 익명이면 NULL, su 는 `Actor.superuser()`). 본 질의는 `CROSS JOIN actor a` 로 읽는다. MATERIALIZED 는 `OperationLog` 의 선례와 같은 이유(바인드 값을 상수로 접지 않게)다.
- **`canOn(Permission p, String boardId)`** — 원문 15-access-control.md 2.4 `CanOn`:
  ```sql
  (a.su OR EXISTS (
     SELECT 1 FROM role_permissions rp
     JOIN roles r ON r.id = rp.role_id
     JOIN permissions pm ON pm.id = rp.permission_id
     WHERE pm.key = '<p.key()>'
       AND (rp.board_id IS NULL OR rp.board_id = <boardId>)
       AND (r.key = 'anonymous'
            OR (a.uid IS NOT NULL AND (r.key = 'member'
                OR r.id IN (SELECT ur.role_id FROM user_roles ur WHERE ur.user_id = a.uid))))
       AND (r.key NOT IN ('anonymous', 'member') OR pm.key = ANY(<ActorQuery.VISITOR_KEYS>))))
  ```
  유효 역할은 익명 `{anonymous}`, 로그인 `{anonymous, member} ∪ user_roles` 다(D15 1.1). R9 줄은 `ActorQuery` 의 `VISITOR_KEYS` 상수를 그대로 쓴다(지금 private — public 으로 바꾼다). `p.scoped()` 가 아니면 `IllegalArgumentException`(범위 판정을 전역 키에 쓰지 않는다). 키는 enum 에서 오므로 SQL 에 그대로 넣는다(`ActorQuery` 와 같은 근거).
- **게시판 읽기**: `canOn(POST_READ, b.id)`.
- **① 공개 모드 글**(`postVisible(p, b)`): `p.status = 'published' AND (NOT p.is_secret OR p.author_id = a.uid OR canOn(POST_READ_SECRET, b.id))` — 2-B 에서 더한다. 목록·「전체 N건」·단건·검색·댓글·첨부·갤러리가 「게시판 읽기 ∧ 공개 모드 글」을 쓴다. superuser 도 공개 모드에서는 숨긴 글을 보지 않는다(관리 화면에서 본다).
- **② 조정 모드 글**(`postModeratable(m, p, b)`): `canOn(m, b.id) AND (NOT p.is_secret OR p.author_id = a.uid OR canOn(POST_READ_SECRET, b.id))` — 상태를 거르지 않는다. `m` 은 경로마다 하나다: A-307·A-309 는 `POST_MODERATE`, A-308 은 `COMMENT_MODERATE`(9절 S-2).
- **없음과 못 읽음은 같다**: 없는 게시판·못 읽는 게시판·없는 글·못 읽는 글은 같은 404, 같은 건수다. 403 을 내지 않는다(SC-1 4항). 예외는 관리 경로의 「범위 밖 조작」 403(1.7).
- **질의 수(1-A·NFR-105)**: 익명 요청은 지금처럼 `ActorQuery` 를 부르지 않는다. 게시판·메뉴 API 의 데이터 질의 하나가 `anonymous` 부여를 EXISTS 로 함께 읽으므로 요청당 질의가 늘지 않는다. 한 게시판 목록은 게시판 단위로 한 번 판정하고, 여러 게시판을 걸치는 질의(검색·관리 목록·메뉴)는 「읽을 수 있는 게시판」 CTE 를 먼저 만든 뒤 글과 잇는다 — 판정이 글 행마다 돌지 않는다.

### 1.3 유효 권한 — `Actor`·`ActorQuery`·`/api/me`

- `ActorQuery.SQL`(4.3-1 ①): `perms` = `COALESCE(array_remove(array_agg(DISTINCT p.key) FILTER (WHERE rp.board_id IS NULL), NULL), '{}')`, `any_board` = `COALESCE(array_remove(array_agg(DISTINCT p.key), NULL), '{}')` (R9 필터는 지금처럼 JOIN 조건에 있다). 질의는 하나 그대로다. **`COALESCE` 를 빼면 안 된다** — `FILTER` 가 행을 모두 거르면 `array_agg` 는 빈 배열이 아니라 NULL 이다. 공개 프리셋 게시판이 하나라도 생기면 역할 없는 회원의 JOIN 행은 모두 범위 행(`anonymous`·`member` 의 ◐)이라 `perms` 가 NULL 이 되고, `rs.getArray("perms").getArray()` 가 NPE 로 그 회원의 모든 요청을 500 으로 만든다(P2A-17).
- `Actor` 에 `Set<Permission> anyBoard` 를 더한다(superuser 면 전부). authority(`SessionContextRepository.token`)는 `permissions`(전역)만 — 범위 부여만 가진 사람은 `@AdminPermission(POST_MODERATE)` 를 지나지 못한다. 그래서 범위 권한 API 는 그 표시를 쓰지 않는다(1.5).
- `ActorQuery.permissions(UUID)`(Q20 활성화의 R2)는 **전역**을 돌려준다 — 결정 4.3-1 ① 문언(「authority 는 `board_id IS NULL` 만」)을 따른다. 느슨해지는 칸은 10절 R2-17.
- `Actor.covers(Set<Permission> needed)` = `superuser || permissions.containsAll(needed)` — `RolesController.covers` 를 옮긴다. R2·R4(BQ13: 요청자는 전역만)·Q20·프리셋 R4(BQ14)가 이것 하나를 쓴다.
- `/api/me` 의 `can` 은 `anyBoard` 로 만든다(익명은 1-A 대로 모두 false). 범위 가능 키 여섯은 「전역 또는 어느 게시판에서든」이다 — 관리자 메뉴 A-307~309 표시용이고, 회원은 프리셋의 범위 부여 때문에 `post.read` 등이 true 다. OpenAPI 설명에 이 뜻을 적는다. 공개 화면의 단추는 이 값이 아니라 게시판 응답의 `can`(이 게시판에서)을 쓴다.
- `MeController` 의 P-109 재발급(`new Actor(...)`)과 시험 고정 데이터가 새 칸을 넘기도록 고친다.

### 1.4 범위 부여 SQL 넷 — V13 과 같은 PR(4.3-1)

`role_permissions` 를 읽거나 쓰는 Java SQL 은 넷이다(grep 확인: `ActorQuery.java:44`, `RolesController.java:59·165·184`).

| # | 자리 | 바꾸는 것 |
|---|---|---|
| ① | `ActorQuery.SQL` | 1.3 — 전역 `perms` 와 `any_board` 두 집계 |
| ② | `RolesController.ROLES`(LIST·ONE) | 부여를 (키, `board_id`, 게시판 이름)으로 모은다(`boards` LEFT JOIN, 키·이름 순, `FILTER (WHERE p.key IS NOT NULL)` + `COALESCE(…, '[]')` — 부여 없는 역할이 NULL 이 되지 않게, ①과 같은 부류). 응답 `Grant(key, boardId, boardName, effective)`, 목록 응답에 `boards: [{id, name}]`(A-404 고르기용). R2 의 「역할이 주는 권한」(`perms`)은 범위 행도 키로 센다(BQ13) — 기존 `permissionsOf` 그대로 |
| ③ | 부여 INSERT | `INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT ?, id, ? FROM permissions WHERE key = ? ON CONFLICT DO NOTHING` — 새 유일성이 전역 중복도 막는다 |
| ④ | 빼기 DELETE | `… AND board_id IS NOT DISTINCT FROM ?` — 전역 빼기가 범위 행을, 범위 빼기가 전역 행을 지우지 않는다 |

- 요청 본문은 `{permission, boardId?}`. 기존 순서(칸 없음 → 역할 없음 → 모르는 키 → R5 → R9 → R4) 뒤에 `boardId` 가 있으면 ① 게시판이 없으면 422 `errors.board_id` 「없는 게시판입니다」 ② `!p.scoped()` 면 422 `errors.board_id` 「게시판 범위로 줄 수 없는 권한입니다」를 본다(둘 다 `role.denied` 행). 프리셋도 ②와 같은 `Permission.scoped()` 를 지난다(D15 2.4 「부여 처리기와 시드가 같은 함수」).
- 작업 로그 summary: `<key>` 또는 `<key> board=<uuid>`(DB 에서 읽은 id).
- 시험 고정 데이터를 바꾼다: `ReauthTargetsTest.state()` 의 `role_permissions` 해시에 `coalesce(board_id::text, '')` 를 넣고 `boards` 해시를 더한다. 기존 단언은 그대로다.

### 1.5 `@BoardScope` 와 기동 점검(BQ12·BQ16·BQ17)

- `Permission` 에 `scoped` 칸을 더한다: `post.read`·`post.write`·`post.moderate`·`post.read_secret`·`comment.write`·`comment.moderate` 여섯(원문 15 2.4). 방문자 칸(`visitor`)은 `post.read`·`post.write`·`comment.write` 를 켠다 — **켜지 않으면 R9 가 프리셋의 `anonymous`·`member` 부여를 버려 모든 공개 게시판이 404 다**(P2A-5 가 지킨다).
- `auth/BoardScope.java`: `@Target(METHOD) @Retention(RUNTIME) Permission[] value()`, `@PreAuthorize` 없음. 기존 보안 표시 「정확히 하나」(`@PublicApi`·`@SignedIn`·`@RequiresPermission(ADMIN_ACCESS)`) 위에 붙는다.
- `GuardCheck`: ① 값이 모두 `scoped()` 가 아니면 기동 실패 ② `used()` 가 값을 센다. 표시 값은 그 처리기의 질의가 `canOn` 으로 보는 키 전부다(예: 게시판 정의 API 는 2-B 에서 `POST_WRITE`, 2-D 에서 `COMMENT_WRITE` 가 더해진다 — `can` 계산).
- 범위 권한을 쓰는 관리 API(A-307~309)는 `@RequiresPermission(ADMIN_ACCESS) @BoardScope(...)` 다. 처리기 첫 줄이 「`actor.anyBoard()` 에 그 조정 키가 없으면 403 「권한이 없습니다」」를 본다(어디에서도 조정 못 하는 사람). 게시판마다의 판정은 술어가 한다.
- **단계별 남는 미사용 WARN**(`GuardCheckTest` 가 집합을 정확히 단언한다): 2-A 뒤 {`post.write`, `post.read_secret`, `comment.write`, `post.moderate`, `comment.moderate`} → 2-B 뒤 {`comment.write`, `comment.moderate`, `post.moderate`} → 2-C 뒤 같음 → 2-D 뒤 {`post.moderate`} → 2-E 뒤 {}.

### 1.6 읽기 시험 표 — 경로 × 게시판 상태 × 글 상태 × 요청자(Review Focus 1)

`board/BoardReadMatrixTest` 하나가 고정 데이터를 한 번 만들고(`@BeforeAll`, SQL 로 직접 넣는다 — 역할 생성 API 가 없다, `SuperuserLadderTest` 의 `ladder_*` 선례) 모든 칸을 돈다. 단계마다 자기 경로의 열을 더한다.

**게시판 상태(5)**: 공개(프리셋 public), 회원전용(members), 비공개(private), 부여 없음(public 으로 만든 뒤 그 게시판의 부여 행을 지운다), 없음(없는 슬러그·없는 id).

**글 상태(4)**: 발행, 숨김(`status='hidden'`), 비밀(작성자 W), 지움(지운 id — 물리 삭제라 「없는 id」와 같다). 각 게시판에 네 상태를 하나씩 둔다(작성자는 모두 W).

**요청자(9)**

| 기호 | 누구 | 고정 부여 |
|---|---|---|
| N | 익명 | — |
| M | 회원 | 역할 없음 |
| W | 작성자 | 역할 없음, 모든 고정 글의 `author_id` |
| O | 다른 게시판만 | 시험 역할: 게시판 Z(표 밖) 범위 `post.read` |
| S | 범위 비밀 | 시험 역할: 비공개 게시판 범위 `post.read`·`post.read_secret` |
| C | 범위 조정만 | 시험 역할: **전역 `admin.access`** + 비공개 게시판 범위 `post.moderate`·`comment.moderate`(`post.read` 없음) |
| E·P | 전역 editor·operator | 시드 그대로 |
| A | superuser | admin |

**기대값은 독립 판정 함수가 낸다.** 시험의 `Expect` 는 위 고정 부여 목록을 Java 집합으로 들고 `canOn` 을 Java 로 계산한다 — `BoardAccess` 의 SQL 을 부르지 않는다(같은 조각으로 기대값을 내면 항진 시험이다). 그 함수가 맞는지는 아래 손으로 쓴 표로 따로 단언한다.

게시판 읽기(`post.read`, ○ 200 · × 404):

| 게시판 | N | M | W | O | S | C | E | P | A |
|---|---|---|---|---|---|---|---|---|---|
| 공개 | ○ | ○ | ○ | ○ | ○ | ○ | ○ | ○ | ○ |
| 회원전용 | × | ○ | ○ | ○ | ○ | ○ | ○ | ○ | ○ |
| 비공개 | × | × | × | × | ○ | × | ○ | ○ | ○ |
| 부여 없음 | × | × | × | × | × | × | ○ | ○ | ○ |
| 없음 | × | × | × | × | × | × | × | × | × |

글(게시판을 읽을 수 있을 때): 발행 ○ · 숨김 공개 모드에서 모두 × · 비밀 W·E·P·A, 그리고 비공개 게시판의 S 만 ○ · 지움 모두 ×. 조정 모드: C 는 비공개 게시판의 발행·숨김만 ○(비밀 ×), E·P·A 는 모든 게시판의 발행·숨김·비밀 ○, N 은 401, M·W·O·S 는 403(`admin.access` 없음).

**경로**(단계에 생긴다)

| 경로 | 단계 | 판정 | 단언 |
|---|---|---|---|
| 게시판 정의 `GET /api/boards/{slug}` | 2-A | 게시판 읽기 | 200·404 |
| 공개 메뉴 `GET /api/menus` 의 `/board/<slug>` 항목 | 2-A | 게시판 읽기 | 항목 있음·없음 |
| 게시판 응답 `can.write` | 2-B | 로그인 ∧ `canOn(post.write)` | 참·거짓 |
| 목록 항목 | 2-B | 공개 모드 | 그 글 id 있음·없음 |
| 목록 「전체 N건」 | 2-B | 공개 모드 | 기대 개수와 같음 |
| 단건 | 2-B | 공개 모드 | 200·404 |
| 댓글 목록 | 2-D | 부모 글 공개 모드 | 200·404 |
| A-308 목록 | 2-D | 조정 모드(`comment.moderate`) | 있음·없음·401·403 |
| 첨부 다운로드 `GET /api/attachments/{id}` | 2-E | 부모 글 공개 모드 | 200·404 |
| 갤러리 표지 | 2-E | 목록과 같음 | 표지 주소 있음·없음 |
| A-309 목록 | 2-E | 조정 모드(`post.moderate`) | 있음·없음·401·403 |
| 통합 검색 결과·건수 | 2-F | 공개 모드 | 있음·없음, 개수 |
| 게시판 안 `q` 결과·건수 | 2-F | 공개 모드 | 같음 |
| A-307 목록 | 2-F | 조정 모드(`post.moderate`) | 있음·없음·401·403 |

- A-307·A-308 의 「숨김」·「비밀」 칸은 따로 단언한다(조정 모드는 숨긴 글을 보이고, 비밀글은 `post.read_secret` 이 있어야 보인다).
- 같은 클래스에 **대조 시험**: 실행 중 컨텍스트에서 `@BoardScope` 가 붙은 처리기의 (메서드, 경로) 집합이 이 표의 경로 집합(쓰기 경로는 각 단계 시험 클래스 이름과 함께 따로 적은 목록)과 같다(BQ12).
- 첨부 다운로드 행은 원문 81-work-breakdown.md 가 「이 시험을 지우면 게이트가 통과하지 않게」라고 적은 시험이다. 대조 시험이 그 메서드 이름까지 요구한다.
- 크기: 9 요청자 × 5 게시판 × 4 글 × 경로 열 — 2-F 에서 HTTP 요청 수천 번이다(계산). 컨테이너·고정 데이터는 한 번만 만든다.

### 1.7 API 관례

- 성공은 201 `{id}`·204·200. 칸 오류는 422 Problem Details `errors.<칸>`(`FieldErrors`), 거절은 403·404·409·413·415·429·503 Problem Details(`Refused`, detail 은 코드 상수). 공개 응답은 기존 기본값대로 `Cache-Control: no-store`(Q22).
- 경로의 슬러그가 형식에 맞지 않거나 UUID 가 아니면 404(400 아님, 기존 관례).
- 요청 본문 record 는 받을 칸만 갖는다. `board_id`·`author_id`·`status`·`is_pinned`·`view_count`·`post_id`·`parent_id`(수정)는 record 에 없다 — 보내도 읽지 않는다(원문 19-screen-io.md 각 화면 「받지 않는 필드」).
- 문자열 칸은 `SiteName.error(raw, max)`(앞뒤 공백 떼기, 보이지 않는 문자만이면 「필수입니다」, 제어 문자 거부)를 쓴다: 게시판 이름 100, 글 제목 200, 필드 라벨 100, 첨부 원본 이름 255. 댓글 본문은 줄바꿈을 받아야 하므로 5.4 규칙.
- 관리 경로의 거절: 대상이 있는데 조정 술어를 지나지 못하면 403 「권한이 없습니다」 + `<대상>.denied` 행, 대상이 없으면 404(원문 19 A-307~309 「게시판 스코프 밖 403·남김」). 여러 id 중 하나라도 걸리면 전체를 거부한다.
- 소유권은 SQL 술어다(`WHERE id = ? AND author_id = a.uid AND …`). 읽은 뒤 Java 에서 비교하지 않는다(원문 15 8절 2순위).

### 1.8 작업 로그 동작(`OperationLog.Action` 에 더한다)

| 동작 | target_type | 단계 | 언제 | summary |
|---|---|---|---|---|
| `board.create`·`board.update`·`board.delete` | board | 2-A | A-305 | 슬러그(DB 값). update 는 바뀐 칸 이름 |
| `board.denied` | board | 2-A | 프리셋 R4 거절 | `preset r4` |
| `board.field_create`·`_update`·`_delete` | board_field | 2-C | A-306 | 키(DB 값), 타입이 바뀌면 ` type_changed` |
| `comment.delete`·`comment.denied` | comment | 2-D | A-308 남의 댓글·범위 밖 | 글 id / `scope` |
| `attachment.delete`·`attachment.denied` | attachment | 2-E | A-309 | 글 id / `scope` |
| `post.hide`·`post.show`·`post.pin`·`post.unpin`·`post.delete`·`post.move`·`post.denied` | post | 2-F | A-307 | move 는 `from=<uuid> to=<uuid>`, denied 는 `<동작> scope` |
| `user.field_create`·`_update`·`_delete` | user_field | 2-G | A-406 | 키(DB 값) |

- 본문·제목·필드 값·파일 이름은 남기지 않는다. 자기 글·댓글·첨부의 수정·삭제(P-206·207·209·210, 첨부 지우기)는 남기지 않는다(원문 19 P-207 「본인 삭제에는 요구사항이 없다」).
- 기존 `role.grant_permission`·`role.revoke_permission` 은 summary 만 바뀐다(1.4).
- 기록은 커밋 뒤(기존 「기록기를 부르므로 @Transactional 을 달지 않는다 — 쓰기는 TransactionTemplate 안」 관례).

### 1.9 재인증 대상 분류(`ReauthTargetsTest` 완전성 단언)

새 `/api/admin` POST 는 그 단계에서 둘 중 하나에 넣는다.
- **TARGETS**: `POST /api/admin/boards/{id}/delete`(2-A, 원문 15 5.3-1 「A-305 게시판 삭제」).
- **NOT_TARGETS**: `POST /api/admin/boards`·`/boards/{id}`(2-A), `/boards/{id}/fields`·`/boards/{id}/fields/{fieldId}`·`…/delete`(2-C), `/comments/delete`(2-D), `/attachments/{id}/delete`(2-E), `/posts/action`(2-F), `/user-fields`·`/user-fields/{id}`·`…/delete`(2-G). 원문 5.3-1 표에 없는 동작이다.

### 1.10 쓰기 관문과 올리기 한도(BQ26·BQ8)

- `shared/Unverified.java` — `static boolean blocks(JdbcClient jdbc, UUID userId)` = `AuthSettings.read(jdbc).verificationRequired()` ∧ 그 계정의 `email_verified_at IS NULL`. 참이면 403 「이메일을 확인한 뒤 쓸 수 있습니다」. 부르는 곳은 넷: P-205 글 작성, P-208 댓글 작성, P-214 사진, 첨부 올리기. 수정은 부르지 않는다(결정 BQ26 의 목록). R10 은 두지 않는다.
- 판정 순서: 로그인(401, `@SignedIn`) → 게시판·글을 읽고 쓸 수 있는가(404) → 관문(403) → 올리기 한도(429) → 칸 검사(422). 404 가 관문보다 앞이다 — 미인증 계정에게도 못 쓰는 게시판의 존재를 알리지 않는다.
- **올리기 한도**: 기존 시간 창 제한기(`hourlyLimiter`)의 키 `upload:<userId>`, 한도 `ondolithj.rate-limit.upload-per-hour` 기본 60(사진·첨부 합산, 원문에 없는 정책값). A-310(관리자 페이지 사진)은 세지 않는다.

---

## 2. 2-A 게시판 정의와 범위 권한 — `V13__boards.sql`

### 2.1 범위

`boards`(이름·슬러그·스킨·쪽당 글 수), `role_permissions.board_id`·유일성 교체, 권한 여덟 + 전역 시드, `Permission.scoped`·방문자 칸, 읽기 술어 조각(게시판 읽기까지), 프리셋 셋(생성과 같은 트랜잭션·R4), A-304, A-305(삭제 재인증), A-403·A-404 범위 표시·부여·빼기, 공개 게시판 정의 API, 공개 메뉴 숨김(BQ7), `@BoardScope`·`GuardCheck`, `/api/me` 의 `anyBoard`. 1.4 의 SQL 넷을 같은 PR 에서 고친다. 공개 게시판 화면은 2-B 다.

### 2.2 데이터

```sql
CREATE TABLE boards (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    slug       text        NOT NULL UNIQUE CHECK (length(slug) <= 64 AND slug ~ '^[a-z0-9][a-z0-9-]*$'),
    name       text        NOT NULL CHECK (length(name) BETWEEN 1 AND 100),
    skin       text        NOT NULL DEFAULT 'default' CHECK (length(skin) <= 64 AND skin ~ '^[a-z][a-z0-9-]*$'),
    per_page   integer     NOT NULL DEFAULT 20 CHECK (per_page BETWEEN 1 AND 100),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
ALTER TABLE role_permissions ADD COLUMN board_id uuid REFERENCES boards(id) ON DELETE CASCADE;
ALTER TABLE role_permissions DROP CONSTRAINT role_permissions_uniq;            -- V2 의 (role_id, permission_id)
ALTER TABLE role_permissions ADD CONSTRAINT role_permissions_uniq
    UNIQUE NULLS NOT DISTINCT (role_id, permission_id, board_id);
CREATE INDEX role_permissions_board_id_idx ON role_permissions (board_id) WHERE board_id IS NOT NULL;
```

- 권한 여덟을 심는다: `board.view`·`board.manage`·`post.read`·`post.write`·`post.moderate`·`post.read_secret`·`comment.write`·`comment.moderate`(설명은 한국어 한 줄).
- 전역 시드는 원문 15 2.5 의 ● 칸 그대로다: editor 에 `board.manage` 를 뺀 일곱, operator 에 여덟. `anonymous`·`member` 에는 전역 부여가 없다(◐ 는 프리셋이 넣는다).
- `skin` 은 형식만 CHECK 하고 허용 목록은 코드 `PageTemplates` 다(BQ5, `pages.template` 과 같은 규칙: 저장 때 422, 내보낼 때 `orDefault`).
- 게시판 표에 권한 칸이 없고 프리셋 이름을 저장하지 않는다(원문 15 2.4).

### 2.3 API

| 메서드·경로 | 표시 | 요청 | 응답 | 오류 |
|---|---|---|---|---|
| `GET /api/admin/boards` | `@AdminPermission(BOARD_VIEW)` | — | 200 `{items:[{id, slug, name, grantCount}]}` 이름 순 | 401·403·429 |
| `GET /api/admin/boards/{id}` | `BOARD_VIEW` | — | 200 `{id, slug, name, skin, perPage, grantCount}` | 404 |
| `POST /api/admin/boards` | `@AdminPermission(BOARD_MANAGE)` | `{name, slug, skin, perPage, preset}` | 201 `{id}` | 403 프리셋 R4, 409 슬러그, 422 |
| `POST /api/admin/boards/{id}` | `BOARD_MANAGE` | `{name, slug, skin, perPage}` | 204 | 404·409·422 |
| `POST /api/admin/boards/{id}/delete` | `BOARD_MANAGE`, 재인증 | — | 204 | 403(재인증 `type`)·404 |
| `GET /api/boards/{slug}` | `@PublicApi @BoardScope(POST_READ)` | — | 200 `{slug, name, skin, perPage}` | 404 |
| `GET /api/menus` | `@PublicApi @BoardScope(POST_READ)` | — | 기존 모양, 게시판 항목이 빠질 수 있다 | — |
| `GET /api/admin/roles` | 그대로 | — | `permissions[]` 에 `boardId`·`boardName`, 최상위 `boards` | 그대로 |
| `POST /api/admin/roles/{id}/permissions`·`/revoke` | 그대로 | `{permission, boardId?}` | 204 | + 422 `errors.board_id` |
| `GET /api/me` | 그대로 | — | `can` = `anyBoard` | — |

- **칸 검사**: 이름 `SiteName.error(raw, 100)`. 슬러그는 필수·64자 이하·`Slug.FORMAT` — 페이지 예약어 목록은 쓰지 않는다(`/board/` 아래라 이름 공간이 따로다, S-8). 스킨 `PageTemplates.valid`. 쪽당 글 수 정수 1~100. `preset` ∈ `public`·`members`·`private`(생성만). 중복 슬러그는 DB UNIQUE 위반을 409 「이미 사용 중인 주소입니다」로 바꾼다(동시 둘 중 하나만 201).
- **생성**(TransactionTemplate 하나): ① 프리셋 R4 — `actor.covers(프리셋 키 다섯)`이 거짓이면 403 「잘못된 요청입니다」 + `board.denied`, 쓰지 않는다(BQ14). 프리셋 셋은 모두 `post.read`·`post.write`·`comment.write`·`post.moderate`·`comment.moderate` 다섯 키를 넣는다. ② `INSERT boards` ③ 프리셋 행 INSERT(원문 15 2.4 「프리셋의 정확한 구성」 표 그대로 — 역할은 key 로 찾는다) ④ **넣은 행 수가 프리셋 표의 행 수와 다르면 예외로 롤백(500)** — 역할 key 가 바뀐 설치에서 INSERT … SELECT 가 조용히 덜 넣는 것을 막는다 ⑤ 커밋 뒤 `board.create`. 프리셋 정의는 `board/Preset.java`(enum 셋, 행 목록) 한 곳이고, 모든 키가 `scoped()` 인지 단위 시험이 본다.
- **수정**: 슬러그도 바꿀 수 있다(페이지와 같다). 옛 슬러그를 가리키는 메뉴 항목은 BQ7 규칙으로 공개 메뉴에서 빠진다.
- **삭제**: `reauth.require` 가 첫 줄. `DELETE FROM boards WHERE id = ? RETURNING slug` — `role_permissions` 범위 행이 CASCADE 로 간다. 메뉴는 건드리지 않는다(BQ24). 글 건수 확인(2-B)·파일 실물 삭제(2-E)는 그 단계가 더한다.
- **게시판 정의 API**: 술어 조각으로 한 질의. 응답 칸은 단계마다 는다(`allowSecret`·`can.write` 2-B, `fields` 2-C, `allowComments`·`can.comment` 2-D, `allowAttachments`·`listStyle` 2-E). 스킨은 `orDefault` 로 내보낸다.
- **공개 메뉴(BQ7)**: `MenuController` 질의를 머리 CTE + 아래로 바꾼다. 행 하나에 게시판 판정 하나지만 질의는 하나다.
  ```sql
  … FROM menus m CROSS JOIN actor a
  LEFT JOIN boards b ON b.slug = substring(lower(m.url) FROM '^/board/([a-z0-9][a-z0-9-]*)(?:[/?#]|$)')
  WHERE substring(lower(m.url) FROM '^/board/([a-z0-9][a-z0-9-]*)(?:[/?#]|$)') IS NULL
     OR (b.id IS NOT NULL AND <canOn(POST_READ, b.id)>)
  ```
  빠진 항목의 자식은 기존 조립(뿌리에서 내려감)이 저절로 뺀다. 클래스 주석의 「세션·권한을 읽지 않는다 — 같은 바이트」를 「같은 권한이면 같은 바이트」로 고친다.

### 2.4 화면

- **A-304** `/admin/boards`(`BoardsPage.tsx`, 메뉴 「게시판」, `board.view`): 이름·주소·부여 행 수. 0 이면 「부여 없음 — 관리자만 봅니다」를 글자로 보인다(색에만 기대지 않는다). 「새 게시판」 링크.
- **A-305** `/admin/boards/new`·`/admin/boards/:id`(`BoardEditPage.tsx`): 이름·주소·모양(페이지와 같은 셋)·쪽당 글 수, 새로 만들 때만 프리셋 라디오 셋(설명 한 줄씩). 삭제는 `ConfirmButton` + 기존 재인증 흐름.
- **A-403·A-404** `RolesPage.tsx`: 부여 줄에 「(게시판: 이름)」. 부여 폼은 고른 권한이 범위 가능일 때만 게시판 고르기(기본 「모든 게시판」)를 보인다.
- `ADMIN_SCREENS` 에 `boards`(board.view, 메뉴)·`boards/new`(board.manage)·`boards/:id`(board.view)를 더하고 `perm` 형식을 넓힌다.

### 2.5 완료 기준

- **P2A-1** (첫 시험, 원문 W2-12) 비공개 게시판 A·B 를 만들고 시험 역할에 A 범위 `post.read` 만 준다. 그 보유자는 `GET /api/boards/A` 200, `GET /api/boards/B` 404 다. 같은 키를 전역으로 주면 B 도 200 이다.
- **P2A-2** 범위 부여만 가진 사용자의 authority 에 `POST_READ` 가 없고(`SessionContextRepository.token`), `/api/me` 의 `can["post.read"]` 는 true 다. superuser 는 둘 다 전부다.
- **P2A-3** 범위 부여를 빼도 같은 키의 전역 부여가 남고, 전역을 빼도 범위 부여가 남는다. 같은 (역할, 권한, 게시판)과 같은 전역 부여를 두 번 주면 각각 한 행이다.
- **P2A-4** 기존 `RolesApiTest`·`UsersApiTest`·`AdminPermissionTest`·`RevocationTest`·`CoversTest`·`MenusApiTest` 의 단언이 바뀌지 않고 지난다(`covers` 이동은 호출만 바뀐다).
- **P2A-5** (허용 방향) 공개 프리셋 게시판은 익명·회원이, 회원전용은 회원이 `GET /api/boards/{slug}` 200 으로 읽는다. 익명은 회원전용이 404 다. `Permission` 의 방문자 칸을 끄는 변이로 Red 다.
- **P2A-6** 프리셋 셋이 넣는 행이 원문 15 2.4 표와 정확히 같다(역할·키·`board_id`, 다른 행 없음). 프리셋 키가 모두 `scoped()` 다.
- **P2A-7** (원문 W2-09) 시험 전용 트리거로 `board_id IS NOT NULL` 인 `role_permissions` INSERT 를 실패시키면 생성은 500 이고 `boards` 행이 없다. operator 역할의 key 를 바꿔 프리셋 행이 모자라도 500·`boards` 0 이다.
- **P2A-8** 전역 `post.moderate` 가 없는 `board.manage` 보유자(시험 역할)의 생성은 403 「잘못된 요청입니다」, `board.denied` 한 행, 게시판 없음이다. 시드 operator 는 201 이다.
- **P2A-9** 범위 부여 검사: `board.manage` 에 `boardId` 422 `errors.board_id`, 없는 `boardId` 422, `anonymous` 에 범위 `post.moderate` 422(R9), 요청자가 전역으로 갖지 않은 키는 범위로도 403(R4·BQ13) — 거절은 모두 `role.denied` 행이다.
- **P2A-10** (R2·BQ13) 범위 `post.moderate` 행만 가진 역할을, `post.moderate` 를 전역으로 갖지 않은 `role.assign` 보유자가 사용자에게 주면 403 「보유하지 않은 권한이 포함된 역할입니다」다.
- **P2A-11** 공개 메뉴: `/board/<비공개>` 항목과 그 자식은 익명·회원 응답에 없고 editor 응답에는 있다. 없는 게시판(`/board/nope`)·대문자(`/Board/<비공개>`) 항목도 같은 판정이다. 게시판 링크가 없는 메뉴에서는 기존 「바이트까지 같다」 시험이 그대로 지난다. 질의 수가 메뉴 행 수와 무관하다.
- **P2A-12** 슬러그 65자·대문자·`-a`·빈 값 422, 중복 409(동시 생성 둘 중 하나만 201), `admin` 은 201(페이지 예약어를 쓰지 않는다), 모양 `fancy` 422, 쪽당 0·101 422.
- **P2A-13** 삭제: 재인증 창 밖 403(재인증 `type`)이고 아무것도 바뀌지 않는다(`ReauthTargetsTest.state()`), 창 안 204·범위 부여 행 CASCADE·`board.delete` 행. TARGETS 에 있다.
- **P2A-14** `@BoardScope(BOARD_VIEW)` 를 단 처리기가 있으면 기동이 멈춘다. 2-A 뒤 미사용 WARN 집합이 1.5 의 2-A 집합과 같다. `@BoardScope` 처리기 집합이 시험 표와 같다(1.6 대조 시험).
- **P2A-15** 1.6 시험 표의 2-A 열(정의 API·공개 메뉴) × 게시판 다섯 × 요청자 아홉이 독립 판정 함수와 같고, 그 함수가 손으로 쓴 게시판 읽기 표와 같다.
- **P2A-16** A-304 가 부여 없는 게시판을 글자로 표시하고, A-404 에서 게시판을 골라 범위 부여·빼기를 화면으로 한다(컴포넌트 시험). 범위 가능이 아닌 권한을 고르면 게시판 고르기가 없다.
- **P2A-17** 공개 프리셋 게시판이 있는 상태에서 역할 없는 회원의 로그인·`/api/me`·공개 게시판 요청이 200 이고 authority 는 빈 집합이다. 부여가 하나도 없는 역할도 A-403 목록에서 `permissions: []` 다(1.3·1.4 의 `COALESCE` 를 빼는 변이로 Red).

---

## 3. 2-B 글 — `V14__posts.sql`

### 3.1 범위

`posts`(평문 `body`·`is_secret`·`search_vector` 생성 열과 GIN·정렬 인덱스) + `boards.allow_secret`, P-203~P-207, 공개 화면 넷, 쪽 이동과 요청마다 세기, 조회수(모아 쓰기), 비밀글 술어, 쓰기 관문, 편집기 lazy 경계·IME E2E, 빈 글쓴이 이름, A-304 글 수·A-305 `allow_secret`·삭제 확인 건수. 편집기의 사진 단추는 2-E 전까지 끈다(`canUpload` 거짓).

### 3.2 데이터

```sql
ALTER TABLE boards ADD COLUMN allow_secret boolean NOT NULL DEFAULT false;
CREATE TABLE posts (
    id            uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    board_id      uuid        NOT NULL REFERENCES boards(id) ON DELETE CASCADE,
    author_id     uuid        REFERENCES users(id) ON DELETE SET NULL,
    title         text        NOT NULL CHECK (length(title) BETWEEN 1 AND 200),
    body          text        NOT NULL CHECK (length(body) <= 50000),     -- body_html 의 평문(BQ6)
    body_html     text        NOT NULL CHECK (length(body_html) <= 200000),
    status        text        NOT NULL DEFAULT 'published' CHECK (status IN ('published', 'hidden')),
    is_pinned     boolean     NOT NULL DEFAULT false,
    is_secret     boolean     NOT NULL DEFAULT false,
    view_count    integer     NOT NULL DEFAULT 0 CHECK (view_count >= 0),
    search_vector tsvector    GENERATED ALWAYS AS (to_tsvector('simple'::regconfig, title || ' ' || body)) STORED,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now()
);
-- 공개 목록: 정렬 키마다 발행 글 부분 인덱스(BQ4 — 기본 방향만). INCLUDE 는 비밀글 술어가 표를 읽지 않게(9절 S-19).
CREATE INDEX posts_board_pub_created_idx ON posts (board_id, is_pinned DESC, created_at DESC, id DESC) INCLUDE (is_secret, author_id) WHERE status = 'published';
CREATE INDEX posts_board_pub_views_idx   ON posts (board_id, is_pinned DESC, view_count DESC, id DESC) INCLUDE (is_secret, author_id) WHERE status = 'published';
CREATE INDEX posts_board_pub_title_idx   ON posts (board_id, is_pinned DESC, title, id) INCLUDE (is_secret, author_id) WHERE status = 'published';
CREATE INDEX posts_board_idx     ON posts (board_id, created_at DESC, id DESC);   -- FK + A-307(2-F, 숨긴 글 포함)
CREATE INDEX posts_author_id_idx ON posts (author_id);                           -- FK(SET NULL)
CREATE INDEX posts_search_idx    ON posts USING GIN (search_vector);             -- 2-F 가 쓴다(BQ28)
```

- 원문 30-data-model.md 「posts」에서 `custom_fields`(V15)·`cover_media_id`(V17)는 그 단계가 더한다. 고정 글이 공지다(`is_pinned`, 개요 2-F).
- `title || ' ' || body` 와 2인자 `to_tsvector` 는 원문 실측(30 「전문검색」) 그대로다.

### 3.3 API

| 메서드·경로 | 표시 | 요청 | 응답 | 오류 |
|---|---|---|---|---|
| `GET /api/boards/{slug}` | `@BoardScope` 에 `POST_WRITE` 를 더한다 | — | + `allowSecret`, `can: {write}` | 404 |
| `GET /api/boards/{slug}/posts?page=&sort=` | `@PublicApi @BoardScope(POST_READ, POST_READ_SECRET)` | — | 200 `{items:[{id, title, authorName, createdAt, viewCount, pinned, secret}], total, page, lastPage}` | 404 |
| `GET /api/boards/{slug}/posts/{id}` | 같음 | — | 200 `{id, title, bodyHtml, authorName, createdAt, updatedAt, viewCount, pinned, secret, can: {edit}}` | 404 |
| `POST /api/boards/{slug}/posts` | `@SignedIn @BoardScope(POST_WRITE)` | `{title, bodyHtml, secret}` | 201 `{id}` | 401·403(관문)·404·422 |
| `POST /api/boards/{slug}/posts/{id}` | `@SignedIn @BoardScope(POST_READ, POST_READ_SECRET)` | `{title, bodyHtml, secret}` | 204 | 401·404·422 |
| `POST /api/boards/{slug}/posts/{id}/delete` | 같음 | — | 204 | 401·404 |
| `GET /api/admin/boards`·`/{id}` | 2-A 그대로 | — | + `postCount`, `allowSecret` | — |
| `POST /api/admin/boards`·`/{id}` | 2-A 그대로 | + `allowSecret` | — | — |

### 3.4 규칙

- **목록**: 질의는 게시판·「전체 N건」·쪽 셋으로 글 수와 무관하다. 쪽 질의는 지연 조인 — 안쪽이 부분 인덱스만 읽어 id 를 고르고(`ORDER BY is_pinned DESC, <정렬 키>, id … LIMIT per_page OFFSET …`), 바깥이 `posts`·`users`(표시 이름)를 잇는다(원문 30 「측정한 것」). 고정 글이 맨 앞이다.
- **정렬·쪽은 고쳐 받는다**(오류 아님): `sort` ∈ `latest`(기본)·`views`·`title`, 밖이면 `latest`. `page` 가 정수가 아니거나 1 미만이면 1, 마지막 너머면 마지막 쪽. 쪽 크기는 게시판의 `per_page` 만 쓴다(요청에서 받지 않는다). `lastPage = max(1, ceil(total / per_page))`, 오프셋은 고친 쪽으로 셈한다.
- **「전체 N건」**: 요청마다 술어로 `count(*)`(BQ20). `ponytail:` 50만 건 게시판 183ms(원문 실측) — Phase 끝 측정에서 문제가 되면 비밀글 아닌 발행 글 수만 게시판별로 기억한다.
- **작성**(1.10 순서): 슬러그 질의 하나가 「게시판 읽기 ∧ `canOn(POST_WRITE)`」을 보고 게시판 id·`allow_secret` 을 돌려준다 — 0행이면 404 → 관문 403 → 제목 `SiteName.error(raw, 200)` → `RichText.forSave(bodyHtml)`(Bad 면 422 `errors.body_html`) → 평문 `Jsoup.parse(html).text()` 가 50,000자 넘으면 422, 평문이 비고 `img` 도 없으면 422 「본문을 입력하세요」 → `secret` 이 참인데 `allow_secret` 이 거짓이면 422 `errors.secret` → INSERT(`board_id` 는 슬러그 질의 결과, `author_id` 는 세션).
- **수정·삭제**: `UPDATE|DELETE posts p … WHERE p.id = ? AND p.board_id = <슬러그의 게시판> AND p.author_id = a.uid AND p.status = 'published' AND <게시판 읽기>` — 0행이면 404(남의 글·없는 글·다른 게시판 경로·숨긴 자기 글·읽을 수 없게 된 게시판의 자기 글, S-3). 수정은 `updated_at = now()`. 게시판 `allow_secret` 을 끈 뒤의 수정에서 `secret: true` 는 422, 기존 비밀글은 비밀로 남는다(S-12).
- **보기 응답**: `bodyHtml` 은 `RichText.clean` 으로 내보낸다(페이지와 같다). `authorName` 은 표시 이름이 비었거나 `author_id` 가 NULL 이면 `null` — 화면 문구 「이름 없음」(BQ25). 어떤 응답에도 이메일이 없다(NFR-212). `can.edit` = `author_id = a.uid`. `can.write`(게시판 응답) = 로그인 ∧ `canOn(POST_WRITE)` — 익명은 늘 거짓(비회원 쓰기는 범위 밖, S-25).
- **조회수(BQ21)**: `board/Views.java` 빈. 상세 GET 이 글을 돌려줄 때만 키 `<ClientIp>|<postId>` 로 **전용** `RateLimiter(Clock, 1시간, 20,000키)` 에 `hit(key, 1)` — 허용이면 메모리 `ConcurrentHashMap<UUID, LongAdder>` 에 더한다. 키 상한에 닿으면 세지 않는다. 빈 안의 단일 스레드 `ScheduledExecutorService` 가 30초마다 글당 한 번 `UPDATE posts SET view_count = view_count + ? WHERE id = ?`(일괄)하고, `@PreDestroy` 가 남은 셈을 쓰고 멈춘다. 비정상 종료 때는 최대 30초 몫을 잃는다. **가입·재설정의 `hourlyLimiter` 를 쓰지 않는다** — 같은 인스턴스는 키 상한을 함께 써서 크롤러 하나가 한 시간 동안 가입을 막는다(`RateLimiter` 의 `ponytail:`). 쿠키를 쓰지 않는다(공개 응답에 `Set-Cookie` 없음). IP 는 `ClientIp` 한 곳(D86 1.12 와 같은 한계).
- **A-304·A-305**: 목록·상세에 `postCount`(게시판마다 `count(*)` 한 질의, `GROUP BY`). 삭제 확인 대화상자가 「글 N개가 함께 지워집니다」를 보인다(BQ24, 409 단계 없음).

### 3.5 화면

- 공개 경로(`App.tsx`, `/:slug` 보다 위): `/board/:slug`(목록, `BoardListPage.tsx`), `/board/:slug/write`(`PostEditPage.tsx`, lazy), `/board/:slug/:id`(`PostView.tsx`), `/board/:slug/:id/edit`(`PostEditPage.tsx`, lazy).
- 목록: 제목·글쓴이·날짜·조회수 표(휴대폰 폭은 줄 묶음), 「공지」·「비밀글」 표시는 글자로, 정렬 고르기, 쪽 이동 `Pagination.tsx`(번호 10개·처음·이전·다음·마지막, 현재 쪽 `aria-current="page"`), `can.write` 면 「글쓰기」. 게시판 `<main>` 은 페이지와 같은 모양 클래스(`features/page/pageTemplates.ts`).
- 보기: `RichHtml`(DOMPurify), `can.edit` 면 수정·삭제(`ConfirmButton`). 404 는 `NotFound`.
- 쓰기·수정: 제목, 비밀글 체크(`allowSecret` 일 때), 편집기. 쓰기 화면에서 401 이면 `/login?next=…`. 편집기는 이 화면의 lazy 경계 뒤에만 싣는다(4.3-12).
- **`RichEditor` 이동**: `features/admin/RichEditor.tsx`(+ 시험 둘)를 `shared/ui/RichEditor.tsx` 로 옮긴다(동작 변경 없음, import 경로만). 관리 페이지 편집과 공개 쓰기가 함께 쓴다.

### 3.6 완료 기준

- **P2B-1** (NFR-105) 목록 한 쪽의 질의 수가 글 1개와 30개(쪽 20, 고정 글 섞임)에서 같다(`pg_stat_statements`).
- **P2B-2** `sort=views`·`title` 이 그 순서이고, `sort=created_at;drop` 은 최신순 200 이다. `page=0`·`abc` 는 1쪽, `999999999` 는 마지막 쪽이다. 고정 글이 1쪽 맨 앞이다.
- **P2B-3** 작성·수정 본문에 `board_id`·`author_id`·`status`·`is_pinned`·`view_count` 를 넣어도 저장된 행에 반영되지 않는다.
- **P2B-4** 남의 글·없는 글·다른 게시판 경로의 글·숨긴 자기 글의 수정·삭제가 같은 404 이고 행이 바뀌지 않는다.
- **P2B-5** (BQ2 (라)) 1.6 시험 표의 2-B 열(목록·「전체 N건」·단건·`can.write`)이 독립 판정 함수와 같다. `allow_secret` 이 거짓인 게시판에 `secret: true` 는 422 다.
- **P2B-6** 인증 필수 켬 + 미인증 계정의 작성은 403 이고, 끄면 201 이다. 익명은 401 이다. 쓰기 지점이 `Unverified.blocks` 하나를 부른다.
- **P2B-7** 조회수: 같은 IP 가 한 시간 안에 같은 글을 두 번 열면 1 만 오르고, 404 인 글은 세지 않는다. 30초 모아 쓰기 뒤 DB 값이 오르고, 빈을 닫으면 남은 셈이 쓰인다. 조회 키로 상한을 채워도 가입은 429 가 아니다(다른 인스턴스). 목록·보기 응답에 `Set-Cookie` 가 없다.
- **P2B-8** 저장된 `body_html` 은 `forSave` 를 지난 것이고 `body` 는 그 평문이다. 평문 50,001자·빈 본문(평문 없음·`img` 없음)·제목 201자·제어 문자 제목은 422 다.
- **P2B-9** 표시 이름이 빈 글쓴이의 `authorName` 은 `null` 이고 화면은 「이름 없음」이다. 목록·보기·작성 응답 어디에도 이메일이 없다.
- **P2B-10** 2-B 뒤 미사용 WARN 집합이 1.5 의 2-B 집합과 같다.
- **P2B-11** E2E: 공개 목록·보기에서 받은 JS 에 편집기 표지(`ProseMirror`·`tiptap`)가 없고 쓰기 화면에는 있다. 공개 쓰기 화면에서 한글 IME(ㅎ→하→한)가 그대로 남는다. 세 화면에 CSP 위반이 0건이다.
- **P2B-12** E2E: 회원이 키보드만으로 글을 쓰고, 목록 1쪽에서 보고, 지운다. 쪽 이동이 번호·마지막으로 간다. 320px 에서 가로 스크롤이 없다.
- **P2B-13** A-304 에 글 수, A-305 삭제 확인에 함께 지워질 글 수가 보이고, 게시판 삭제가 글을 CASCADE 로 지운다.
- **P2B-14** `MigrationTest`: 부분 인덱스 셋이 `INCLUDE (is_secret, author_id)` 를 갖고, `to_tsquery('simple','게시판:*')` 가 「게시판을 …」 글을 찾는다(원문 실측 재확인).

---

## 4. 2-C 커스텀 필드 — `V15__board_fields.sql`

### 4.1 범위

`board_fields`, `posts.custom_fields`, A-306 편집기, 서버 검증기(정의된 키만·타입 8종·필수·선택지, 지운 필드 값 보존), P-205·P-206 동적 폼(타입별 분기는 부품 하나), P-203 목록 열(`show_in_list`)·P-204 표시, 타입 변경 경고와 작업 로그.

### 4.2 데이터

`board_fields` 는 원문 30-data-model.md 「board_fields」 그대로다(키 형식·32자, 라벨 100, 타입 8종 CHECK, `options` 배열 4,096바이트, 선택형 ⇔ 선택지 CHECK, `UNIQUE (board_id, key)`, `board_id` CASCADE). 더하는 것:

```sql
ALTER TABLE posts ADD COLUMN custom_fields jsonb NOT NULL DEFAULT '{}'
    CHECK (jsonb_typeof(custom_fields) = 'object' AND octet_length(custom_fields::text) <= 16384);
```

### 4.3 API

| 메서드·경로 | 표시 | 요청 | 응답 | 오류 |
|---|---|---|---|---|
| `GET /api/admin/boards/{id}/fields` | `@AdminPermission(BOARD_MANAGE)` | — | 200 `{items:[{id, key, label, type, required, showInList, options, sortOrder}]}` 순서·키 순 | 404 |
| `POST /api/admin/boards/{id}/fields` | `BOARD_MANAGE` | 위 칸(id 빼고) | 201 `{id}` | 404·409(키 중복)·422 |
| `POST /api/admin/boards/{id}/fields/{fieldId}` | `BOARD_MANAGE` | 같음 | 204 | 404·409·422 |
| `POST /api/admin/boards/{id}/fields/{fieldId}/delete` | `BOARD_MANAGE` | — | 204 | 404 |
| `GET /api/boards/{slug}` | 그대로 | — | + `fields:[{key, label, type, required, showInList, options}]` | — |
| 글 목록·보기 | 그대로 | — | 목록 항목 + `fields`(`show_in_list` 인 지금 필드의 값), 보기 + `customFields`(지금 정의된 키의 값만) | — |
| 글 작성·수정 | 그대로 | + `customFields` 객체 | — | 422 `errors.custom_fields.<key>` |

### 4.4 규칙

- **정의 검사(A-306)**: 키 `^[a-z][a-z0-9_]{0,31}$`, 예약 키 `id`·`title`·`body`·`author_id`·`board_id`(원문 19 A-306) 422, 라벨 `SiteName.error(raw, 100)`, 타입 8종 허용 목록, 선택형(`select`·`multiselect`)은 선택지 1~50개, 그 밖은 0개, 선택지는 1~100자 문자열·중복 없음, 순서는 정수. 키 중복은 DB UNIQUE 를 409 「같은 이름의 필드가 있습니다」로. 타입 변경은 거부하지 않고 저장 응답 204 + 작업 로그 요약 ` type_changed`, 화면은 저장 전 확인 대화상자.
- **값 검증기** `shared/CustomFields.java` — `ObjectNode merge(List<Def> defs, JsonNode input, ObjectNode existing)`. `custom_fields` 에 쓰는 길은 이 함수 하나다(BQ18, 원문 81 위험표).
  - 입력이 객체가 아니면 422 `errors.custom_fields`. 키가 정의에 없으면 422 `errors.custom_fields.<key>` 「알 수 없는 항목입니다」(키가 키 형식이 아니면 `errors.custom_fields` — 요청 문자열을 오류 키로 되돌리지 않는다).
  - 타입: `text`·`textarea` 문자열(앞뒤 공백 뗌), `number` 유한한 JSON 수, `select` 선택지 안의 문자열, `checkbox` 불리언, `multiselect` 선택지 안의 중복 없는 문자열 배열, `date` `YYYY-MM-DD` 로 실제 있는 날짜, `url` `LinkCheck.ok`(http·https 절대 주소와 `/` 로 시작하는 사이트 안 주소). `null` 은 「값 없음」이다.
  - 병합: 결과 = `existing` 에 입력 키를 덮은 것. 보내지 않은 키(지운 필드의 옛 값 포함)는 남는다. 필수는 병합 결과로 본다 — 빈 문자열·빈 배열·`false`·없음은 「입력해 주세요」.
  - 필드별 길이·범위 상한은 없다(BQ19). 결과가 16,384바이트를 넘으면 422 `errors.custom_fields` (DB CHECK 전에).
- **표시**: 값은 텍스트 노드로만 그린다. `url` 은 `linkHref` 를 지난 것만 `<a>`, 아니면 글자. `dangerouslySetInnerHTML` 을 쓰지 않는다.
- **동적 폼**: `shared/lib/customFields.ts` 가 정의로 zod 스키마를 만들고(편의), `shared/ui/CustomFieldsForm.tsx` 가 타입별 분기 하나로 그린다(원문 W2-19 의 「partials/field.html 하나」를 부품 하나로). 서버 422 를 칸 오류로 보인다.
- 원문 19 P-205 「조용히 버린다」와 다르다(BQ18 (가), 원문끼리 어긋남).

### 4.5 화면

A-306 `/admin/boards/:id/fields`(`BoardFieldsPage.tsx`, A-305 에서 링크): 필드 목록(순서), 추가·고치기·지우기. 지우기 확인 문구는 「이미 쓴 글의 값은 남고 화면에만 보이지 않습니다」. 타입을 바꾸면 저장 전 경고.

### 4.6 완료 기준

- **P2C-1** (원문 80 기준 ①) E2E: A-305 로 게시판을 만들고 A-306 에서 필수 `select` 필드(목록 표시)를 더하면, 코드 수정 없이 P-205 폼·P-203 목록 열·P-204 보기에 나온다.
- **P2C-2** 모르는 키는 422 `errors.custom_fields.<key>`, 키 꼴이 아닌 키는 `errors.custom_fields` 다. 숫자 자리의 `"1"`, 선택지 밖 값, `2026-02-30`, `javascript:alert(1)`, `multiselect` 중복·선택지 밖도 422 다.
- **P2C-3** 필수 필드가 없거나 빈 문자열·빈 배열·`false` 면 422, 수정에서 그 키를 보내지 않았는데 기존 값이 있으면 204 다.
- **P2C-4** 예약 키 422, 같은 키 409(동시 둘 중 하나), 선택형에 선택지 없음·선택형 아닌데 선택지·51개·101자 선택지 422 다.
- **P2C-5** 필드를 지워도 기존 글의 JSONB 값이 남고, 수정 폼이 그 키를 보내지 않아도 남는다. 보기 응답에는 지운 필드가 없다.
- **P2C-6** 타입 변경은 204 이고 `board.field_update` 요약이 `<key> type_changed` 다. 정의 변경 셋이 작업 로그에 남고 값은 남지 않는다.
- **P2C-7** 병합 결과 16,385바이트는 422 다(DB 오류 500 이 아니다).
- **P2C-8** (NFR-105) 목록 열 둘을 더해도 질의 수가 P2B-1 과 같다.
- **P2C-9** 컴포넌트 시험: 값 `<img src=x onerror=alert(1)>` 가 목록·보기에 글자로 보이고, `url` 값 `javascript:x` 는 링크가 아니다.
- **P2C-10** `CustomFields.merge` 단위 시험이 타입 8종 × (맞음·틀림·없음·null)을 표로 돈다.

---

## 5. 2-D 댓글 — `V16__comments.sql`

### 5.1 범위

`comments` + `boards.allow_comments`, P-208~P-210(수정은 인라인), 답글 한 단계, 툼스톤, 목록의 댓글 수, A-308(삭제), 게시판 응답 `can.comment`.

### 5.2 데이터

`comments` 는 원문 30-data-model.md 「comments」 그대로다(`post_id` CASCADE, `parent_id` **NO ACTION**, `author_id` SET NULL, CHECK 둘, 인덱스 셋). 본문 상한 CHECK `length(body) <= 2000` 을 더한다(원문 3-2). `ALTER TABLE boards ADD COLUMN allow_comments boolean NOT NULL DEFAULT true`.

### 5.3 API

| 메서드·경로 | 표시 | 요청 | 응답 | 오류 |
|---|---|---|---|---|
| `GET /api/boards/{slug}/posts/{id}/comments` | `@PublicApi @BoardScope(POST_READ, POST_READ_SECRET)` | — | 200 `{items:[{id, parentId, authorName, body, createdAt, updatedAt, deleted, can:{edit}}]}` | 404 |
| `POST /api/boards/{slug}/posts/{id}/comments` | `@SignedIn @BoardScope(COMMENT_WRITE)` | `{body, parentId?}` | 201 `{id}` | 401·403·404·409·422 |
| `POST /api/comments/{id}` | `@SignedIn @BoardScope(POST_READ, POST_READ_SECRET)` | `{body}` | 204 | 401·404·422 |
| `POST /api/comments/{id}/delete` | 같음 | — | 204 | 401·404 |
| `GET /api/admin/comments?board=&before=` | `@RequiresPermission(ADMIN_ACCESS) @BoardScope(COMMENT_MODERATE, POST_READ_SECRET)` | — | 200 `{boards:[{id, name}], items:[{id, postId, postTitle, authorName, body, createdAt, deleted}], next}` 100행 | 401·403 |
| `POST /api/admin/comments/delete` | 같음 | `{ids: uuid[1..100]}` | 204 | 403·404·422 |
| 게시판 정의·목록 | 정의의 `@BoardScope` 에 `COMMENT_WRITE` 를 더한다 | — | + `allowComments`·`can.comment`, 목록 항목 + `commentCount` | — |
| A-305 | 그대로 | + `allowComments` | — | — |

### 5.4 규칙

- **목록**: 부모 글이 공개 모드로 보일 때만, 한 질의로 그 글의 댓글 전부(최상위는 작성 순, 답글은 부모 아래 작성 순). 쪽을 나누지 않는다(원문 30 「P-204 가 한 화면에 전부」, `ponytail:` 댓글 수천이면 나눈다). 툼스톤은 `deleted: true`·`body: ""`·`authorName: null`.
- **작성**(1.10 순서): 부모 글 공개 모드 ∧ `canOn(COMMENT_WRITE)`(아니면 404) → 관문 403 → `allow_comments` 거짓이면 409 「댓글을 받지 않는 게시판입니다」 → 본문: 앞뒤 공백 떼고 1~2,000자, 공백만 422, NUL 등 줄바꿈·탭 밖의 제어 문자 422 → `parentId` 가 있으면 같은 글의 **최상위·툼스톤 아닌** 댓글이어야 한다(SQL 로 확인, 아니면 422 `errors.parent_id` 「답글을 달 수 없는 댓글입니다」 — 다른 글·없음·2단계·툼스톤을 구분하지 않는다).
- **수정·삭제(본인)**: `WHERE c.id = ? AND c.author_id = a.uid AND c.deleted_at IS NULL AND <부모 글 공개 모드>` — 0행이면 404. 수정은 `body`·`updated_at` 만 바꾼다.
- **삭제 두 갈래**: `DELETE` 를 먼저 하고, FK 위반(SQLState `23503` — 자식이 있다)이면 `UPDATE … SET deleted_at = now(), body = ''`. 확인과 지우기 사이에 답글이 생겨도 500 이 아니라 툼스톤이다. 트랜잭션 밖 문장 둘(자동 커밋)이다(9절 S-15).
- **`allow_comments` 끔**: 작성만 막는다. 기존 댓글은 보인다(S-14). `can.comment` = 로그인 ∧ `canOn(COMMENT_WRITE)` ∧ `allow_comments`.
- **댓글 수**: 목록 쪽 질의에 `(SELECT count(*) FROM comments c WHERE c.post_id = p.id AND c.deleted_at IS NULL)` — 질의 수는 그대로다.
- **A-308**: 처리기 첫 줄이 `anyBoard` 의 `comment.moderate` 를 본다(1.5). 목록은 조정 모드(`COMMENT_MODERATE`) — 숨긴 글의 댓글은 보이고 비밀글의 댓글은 `post.read_secret` 이 있어야 보인다. `board` 를 주지 않으면 조정 가능한 모든 게시판, 최신순 100행, `before` 는 (created_at, id) 커서(관리 목록 관례 「이전·다음」). 삭제는 ids 전부가 조정 술어를 지나야 한다 — 하나라도 있는데 못 지나면 403 + `comment.denied`, 없으면 404, 아무것도 지우지 않는다. 지우기는 위의 두 갈래, 댓글마다 `comment.delete` 행. 원문의 「수정」 동작은 두지 않는다(S-13).
- **표시**: 본문은 텍스트 노드로만, 줄바꿈은 CSS `white-space: pre-wrap`. `dangerouslySetInnerHTML` 없음.

### 5.5 화면

P-204 아래 `Comments.tsx`: 목록, 최상위 댓글마다 「답글」, 자기 댓글은 「수정」(그 자리에서 글상자로)·「삭제」(확인). `can.comment` 가 거짓이면 폼 대신 안내 한 줄(로그인 안 함이면 로그인 링크). A-308 `/admin/comments`(`CommentsModPage.tsx`, 메뉴 「댓글 관리」, `comment.moderate`): 게시판 고르기, 고르기 칸 + 「선택 삭제」, 이전·다음.

### 5.6 완료 기준

- **P2D-1** `parentId` 가 다른 글의 댓글·답글(2단계)·툼스톤·없는 id 면 같은 422 `errors.parent_id` 다.
- **P2D-2** 자식 있는 댓글 삭제는 툼스톤(`body=''`, `deleted_at`), 자식 없는 댓글은 행 삭제다. `DELETE` 직전에 답글을 끼워 넣은 경쟁(처리 함수 직접 호출)도 툼스톤으로 끝난다. 글을 지우면 부모·자식 댓글이 한 문장에서 사라진다(`MigrationTest`, 원문 실측 2026-08-03 재확인).
- **P2D-3** C(비공개 게시판 범위 조정)가 A-308 로 공개 게시판의 댓글을 지우면 403 + `comment.denied` 이고, ids 에 범위 안·밖이 섞이면 아무것도 지워지지 않는다. 범위 안은 204 + `comment.delete` 다.
- **P2D-4** 컴포넌트 시험: 본문 `<script>alert(1)</script>` 가 글자로 보인다. `features/boards` 에 `dangerouslySetInnerHTML` 이 없다.
- **P2D-5** `allow_comments` 끔: 작성 409, `can.comment` 거짓, 기존 댓글 목록 200.
- **P2D-6** 미인증 작성 403, 익명 401, 2,001자·공백만·NUL 422.
- **P2D-7** 남의 댓글 수정·삭제, 숨긴 글·읽을 수 없게 된 게시판의 자기 댓글 수정은 404 이고 행이 그대로다.
- **P2D-8** (NFR-105) 댓글 수 열을 더해도 목록 질의 수가 P2B-1 과 같고, 댓글 목록은 댓글 수와 무관하게 한 질의다.
- **P2D-9** 1.6 시험 표의 댓글 목록·A-308 열이 독립 판정 함수와 같다(A-308 은 숨김·비밀 칸 따로).
- **P2D-10** 2-D 뒤 미사용 WARN 집합이 {`post.moderate`} 다.
- **P2D-11** E2E: 키보드만으로 댓글·답글을 쓰고, 인라인 수정 뒤 초점이 그 댓글로 돌아오고, 지우면 툼스톤 문구가 보인다.

---

## 6. 2-E 첨부·회원 사진·갤러리 — `V17__attachments.sql`

### 6.1 범위

**첫 Task 는 BQ23 라이브러리 확인이다**(6.4). `attachments` + `boards.allow_attachments`·`list_style`, `media.thumb_mime`, `posts.cover_media_id`, P-211(부모 글 재검사), P-214, 첨부 올리기(글 경로·한 파일씩), 올리기 계정 한도, 480px 썸네일·갤러리 카드, A-309, 글·게시판 삭제 때 파일 실물 삭제, 요청 크기 예외 경로, 사진 처리 자리 공유.

### 6.2 데이터

```sql
ALTER TABLE boards ADD COLUMN allow_attachments boolean NOT NULL DEFAULT false,
                   ADD COLUMN list_style text NOT NULL DEFAULT 'list' CHECK (list_style IN ('list', 'gallery'));
ALTER TABLE media  ADD COLUMN thumb_mime text CHECK (thumb_mime IN ('image/jpeg', 'image/png'));   -- NULL = 썸네일 없음(옛 사진)
ALTER TABLE posts  ADD COLUMN cover_media_id uuid REFERENCES media(id) ON DELETE SET NULL;
CREATE INDEX posts_cover_media_id_idx ON posts (cover_media_id) WHERE cover_media_id IS NOT NULL;
CREATE TABLE attachments (
    id            uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    post_id       uuid        NOT NULL REFERENCES posts(id) ON DELETE CASCADE,
    stored_path   text        NOT NULL UNIQUE CHECK (stored_path ~ '^attachments/[0-9]{4}/[0-9]{2}/[0-9a-f-]{36}$'),
    original_name text        NOT NULL CHECK (length(original_name) BETWEEN 1 AND 255),
    mime_type     text        NOT NULL CHECK (length(mime_type) <= 128),
    byte_size     bigint      NOT NULL CHECK (byte_size > 0),
    created_at    timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX attachments_post_id_idx ON attachments (post_id, created_at);
```

- 원문 30 「attachments」와 같고, 저장 경로에 `attachments/` 머리를 붙인다(`media/` 와 같은 뿌리 `upload.dir` 아래 갈래, S-17). 확장자 없는 이름·`../` 거부는 CHECK 가 한다. 썸네일 파일은 원문처럼 `stored_path + "-thumb"` 이다.

### 6.3 API

| 메서드·경로 | 표시 | 요청 | 응답 | 오류 |
|---|---|---|---|---|
| `POST /api/boards/{slug}/posts/{id}/attachments` | `@SignedIn @BoardScope(POST_WRITE)` | 본문 = 파일 바이트, `Content-Type` = 선언 MIME, `X-File-Name` = 퍼센트 인코딩 UTF-8 원본 이름 | 201 `{id, name, size}` | 401·403·404·409·413·422·429·503 |
| `GET /api/attachments/{id}` | `@PublicApi @BoardScope(POST_READ, POST_READ_SECRET)` | — | 200 파일 | 404 |
| `POST /api/attachments/{id}/delete` | `@SignedIn @BoardScope(POST_READ, POST_READ_SECRET)` | — | 204 | 401·404 |
| `POST /api/boards/{slug}/media` | `@SignedIn @BoardScope(POST_WRITE)` | 본문 = 사진 바이트(`image/jpeg`·`image/png`) | 201 `{id, url}` | 401·403·404·413·415·422·429·503 |
| `GET /api/media/{id}/thumb` | `@PublicApi` | — | 200 썸네일 | 404(없음·`thumb_mime` NULL) |
| `GET /api/admin/attachments?board=&before=` | `@RequiresPermission(ADMIN_ACCESS) @BoardScope(POST_MODERATE, POST_READ_SECRET)` | — | 200 `{boards, items:[{id, postId, postTitle, name, size, createdAt}], next}` 200행 | 401·403 |
| `POST /api/admin/attachments/{id}/delete` | 같음 | — | 204 | 403·404 |
| 글 보기 | 그대로 | — | + `attachments:[{id, name, size}]` | — |
| 목록 | 그대로 | — | + `hasAttachments`, 갤러리면 `cover`(썸네일 주소 또는 null) | — |
| 게시판 정의·A-305 | 그대로 | + `allowAttachments`·`listStyle` | — | — |

### 6.4 첫 Task — 형식 판별 라이브러리(BQ23)

후보 Apache Tika core(판별만, 파서 모듈 없음). 확인할 넷: OSV 취약점(그 판), 최근 GA 릴리스(유지 상태), jar 크기, 간접 의존성(트리). 판은 context7·Maven Central 로 확인해 `pom.xml` 에 정확히 적는다. 결과는 `docs/decisions.md` 에 남긴다. **하나라도 실패하면 이 단계를 멈추고 사용자 확인으로 올린다** — 대안 (나) 시그니처 직접 대조는 CLAUDE.md 「업로드 검증을 직접 만들지 않는다」에, (다) 이미지로 좁히기는 원문 허용 목록에 닿는다.

### 6.5 규칙

- **요청 크기(`RequestSizeLimit.limit`)**: POST 이고 원본 `getRequestURI()` 가 정확히 맞을 때만 큰 상한이다 — `/api/admin/pages/media`(10 MiB, 그대로), `^/api/boards/[a-z0-9][a-z0-9-]{0,63}/media$`(10 MiB), `^/api/boards/[a-z0-9][a-z0-9-]{0,63}/posts/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/attachments$`(20 MiB = 20,971,520바이트 — 본문이 파일 그대로라 여유를 두지 않는다). 끝 `/`·`;x`·`//`·대문자·퍼센트 인코딩 변형은 1 MiB 다(fail-closed, 1-C1 과 같다). 큰 상한은 익명에게도 걸리므로 처리기는 권한을 본 뒤에만 본문을 읽는다.
- **첨부 올리기 순서**: ① `@SignedIn`(401) ② 한 질의로 글이 공개 모드 ∧ `author_id = a.uid` ∧ `canOn(POST_WRITE)` 인지(아니면 404) ③ `allow_attachments` 거짓이면 409 「이 게시판에는 파일을 첨부할 수 없습니다」 ④ 관문 403 ⑤ 올리기 한도 429 ⑥ 디스크 여유(`ondolithj.media.min-free`) 503 ⑦ 원본 이름: `X-File-Name` 을 UTF-8 로 풀고 `SiteName.error(raw, 255)`, `/`·`\` 거부(422 `errors.name`) ⑧ 본문을 임시 파일(0600, 같은 폴더)로 스트리밍 — 힙에 싣지 않는다, 20 MiB 넘으면 413 ⑨ 확장자가 허용 목록(`.jpg .jpeg .png .gif .webp .pdf .zip .txt .csv`, 원문 60)에 있고, 선언 MIME 이 그 확장자의 MIME 과 같고, 라이브러리가 임시 파일 앞부분으로 판별한 형식도 같아야 한다 — 하나라도 어긋나면 422 「허용되지 않는 파일 형식입니다」(어느 검사인지 말하지 않는다, WARN 한 줄에 확장자와 판별 결과만) ⑩ 임시 파일을 `attachments/YYYY/MM/<uuid>` 로 원자 이동(폴더 0700, 파일 0600) ⑪ 트랜잭션: 글 행을 `FOR UPDATE` 로 잡고 ②를 다시 본 뒤 첨부 수가 10 이면 409 「첨부는 글마다 10개까지입니다」(원문 GAP-41), 아니면 INSERT. 실패하면 옮긴 파일을 지운다(고아 파일이 고아 행보다 낫다).
- **내려받기(P-211)**: 한 질의로 첨부 → 글 → 게시판을 잇고 공개 모드 술어를 건다(원문 15 8절 1순위). 응답 `Content-Type` = 저장된 `mime_type`, `Content-Disposition: attachment` + `filename*=UTF-8''…`(ASCII 대체 이름 포함 — Spring `ContentDisposition` 의 인코딩은 구현 때 확인), `X-Content-Type-Options: nosniff`, `Cache-Control: no-store`. 스트리밍으로 보낸다. 디스크에 파일이 없으면 404 + WARN.
- **자기 첨부 지우기**: 글 공개 모드 ∧ 글 작성자 = 나 → `DELETE … RETURNING stored_path` → 커밋 뒤 파일 삭제.
- **파일 실물 삭제**: P-207 글 삭제, A-305 게시판 삭제, A-309, 자기 첨부 지우기가 같은 요청에서 지운다. 같은 트랜잭션에서 `stored_path` 를 모으고(글: `DELETE … RETURNING` 전에 `SELECT … FOR UPDATE`, 게시판: 그 게시판 글의 첨부 전부), 커밋 뒤 하나씩 지운다. 디스크 실패는 DB 를 되돌리지 않고 `stored_path` 만 담은 WARN 한 줄이다(BQ24, S-18).
- **사진 처리 자리**: `MediaUploadController` 의 `Semaphore(1)`·디스크·임시 파일·`Photo.process`·INSERT 를 공용 빈 `shared/PhotoStore.java` 로 옮긴다. A-310 과 P-214 처리기는 권한·관문·한도를 본 뒤 이 빈 하나를 부른다 — 자리가 하나라 두 장이 동시에 펼쳐지지 않는다(512MB 전제).
- **썸네일(BQ3)**: `Photo` 가 긴 변 1920 결과에서 긴 변 480 이하를 한 벌 더 인코딩한다(원본이 480 이하면 같은 크기로). `media.thumb_mime` 을 채운다. A-310 도 같다. 썸네일 없는 옛 사진은 `thumb_mime` NULL.
- **P-214**: `@SignedIn` → 게시판 읽기 ∧ `canOn(POST_WRITE)`(아니면 404, 원문 19 P-214) → 관문 → 한도 → `PhotoStore`. 응답·오류 문구는 A-310 과 같다(Problem Details, 1-C3 선례).
- **표지(`cover_media_id`)**: 글 작성·수정 때 정화된 본문의 첫 `img[src]` 가 `/api/media/<uuid>` 꼴이면 그 media 행이 있을 때만 그 id, 아니면 NULL(같은 INSERT·UPDATE 의 부분 질의). 목록은 본문을 파싱하지 않는다. 갤러리 카드 `cover` = 표지에 썸네일이 있으면 `/api/media/<id>/thumb`, 아니면 null.
- **A-309**: A-308 과 같은 모양(첫 줄 `anyBoard` 의 `post.moderate`, 조정 모드 `POST_MODERATE`, 200행, 범위 밖 403 + `attachment.denied`). 요청에 저장 경로를 싣지 않는다 — 경로는 DB 에서만 얻는다. 부모 글이 없는 고아 행은 FK CASCADE 라 생기지 않는다.
- **편집기**: `RichEditor` 의 `canUpload` 를 `upload?: (file: File) => Promise<{url: string} | {error: string}>` 로 바꾼다. 관리 페이지 편집은 A-310 을, 공개 쓰기는 P-214 를 넘긴다. 없으면 사진 단추가 없다.

### 6.6 화면

- 쓰기·수정(`PostEditPage.tsx`): `allowAttachments` 면 파일 고르기(여럿). 새 글은 저장(201) 뒤 고른 파일을 하나씩 올리고 글 보기로 간다. 하나라도 실패하면 그 글의 수정 화면으로 가서 실패한 파일 이름과 이유를 `role="alert"` 로 보인다. 수정 화면은 기존 첨부 목록·지우기.
- 보기: 첨부 목록(이름·크기, 내려받기 링크). 이름은 텍스트 노드.
- 목록: `listStyle = gallery` 면 카드 격자(표지 썸네일, 없으면 그림 없는 카드, `alt` 는 제목).
- A-305: 첨부 허용·목록 모양. A-309 `/admin/attachments`(`AttachmentsModPage.tsx`, 메뉴 「첨부 관리」, `post.moderate`).

### 6.7 완료 기준

- **P2E-1** (첫 Task) BQ23 확인 넷(OSV·릴리스·jar 크기·간접 의존성) 결과가 `docs/decisions.md` 에 있고 모두 통과다. 아니면 이 단계는 사용자 확인 전까지 멈춘다.
- **P2E-2** (원문 81 「지우면 게이트가 통과하지 않게」) 비공개 게시판 첨부·남의 비밀글 첨부·숨긴 글 첨부를 id 로 직접 요청하면 404 다. 1.6 대조 시험이 이 메서드 이름을 요구한다.
- **P2E-3** 4중 검증이 각각 독립 시험이다: `.exe` 422, `.png` + 선언 `application/pdf` 422, `.png` 이름에 zip 내용 422, 저장 파일 0600·폴더 0700·이름에 확장자 없음. 거부 문구는 셋 다 같다.
- **P2E-4** 20 MiB + 1바이트 413, 11번째 첨부 409, 같은 글에 동시 두 요청(9개 있을 때)이 10개를 넘기지 않는다.
- **P2E-5** 익명 401, 남의 글·읽을 수 없는 글 404, `allow_attachments` 끔 409, 미인증 403 — 모두 본문을 읽기 전이다(읽으면 실패하는 시험 스트림).
- **P2E-6** 요청 크기: 세 예외 경로의 정확한 꼴만 큰 상한이고, 끝 `/`·`;x`·대문자·`%2F` 변형은 1 MiB 에서 413 이다.
- **P2E-7** 내려받기 응답에 `Content-Disposition: attachment` 와 `filename*=UTF-8''`, `nosniff`, `no-store` 가 있다. 이름의 CR·LF·제어 문자는 올리기에서 422 다. 한글·따옴표 이름이 헤더를 깨지 않는다.
- **P2E-8** P-207·A-305 게시판 삭제·A-309·자기 첨부 지우기가 파일 실물을 지운다. 폴더 권한을 없애 디스크 삭제가 실패해도 DB 삭제는 커밋되고 WARN 한 줄이다.
- **P2E-9** P-214: 쓸 수 없는 게시판 404, 미인증 403. A-310 과 P-214 를 동시에 보내면 하나는 자리를 기다린다(공용 자리 하나). 썸네일이 긴 변 480 이하로 만들어지고 `/api/media/{id}/thumb` 가 준다. A-310 도 썸네일을 만든다.
- **P2E-10** 올리기 한도: 시간당 61번째(사진·첨부 합산) 429, A-310 은 세지 않는다.
- **P2E-11** 갤러리: 표지는 정화된 본문의 첫 `/api/media/<uuid>` 이고, 없는 media id·썸네일 없는 옛 사진이면 `cover` 가 null 이다.
- **P2E-12** 1.6 시험 표의 첨부 다운로드·갤러리 표지·A-309 열이 독립 판정 함수와 같다.
- **P2E-13** 2-E 뒤 미사용 WARN 이 없다.
- **P2E-14** (NFR-105) 첨부 유무·표지 열을 더해도 목록 질의 수가 P2B-1 과 같다.
- **P2E-15** E2E: 회원이 사진 넣은 글과 첨부 둘을 올리고, 갤러리 목록 카드와 보기의 첨부 링크로 내려받는다.

---

## 7. 2-F 글 관리와 검색 — 마이그레이션 없음

### 7.1 범위

A-307(숨김·보이기·고정·고정 풀기·삭제·이동 — 이동은 양쪽 범위, 하나라도 권한이 없으면 전체 거부), P-212 통합 검색과 게시판 안 `q`(10,000건 상한·연산자 벗기기), 원문 W2-26 완료 기준 대조(④ 제외).

### 7.2 API

| 메서드·경로 | 표시 | 요청 | 응답 | 오류 |
|---|---|---|---|---|
| `GET /api/admin/posts?board=&before=` | `@RequiresPermission(ADMIN_ACCESS) @BoardScope(POST_MODERATE, POST_READ_SECRET)` | — | 200 `{boards, items:[{id, boardId, title, authorName, status, pinned, secret, createdAt}], next}` 100행 | 401·403 |
| `POST /api/admin/posts/action` | 같음 | `{ids: uuid[1..100], action, targetBoardId?}` | 204 | 403·404·422 |
| `GET /api/search?q=&page=` | `@PublicApi @BoardScope(POST_READ, POST_READ_SECRET)` | — | 200 `{items:[{boardSlug, boardName, id, title, snippet, authorName, createdAt}], total, capped, page, lastPage}` | 422 `errors.q` |
| `GET /api/boards/{slug}/posts?q=` | 2-B 그대로 | — | + `capped` | — |

### 7.3 규칙

- **A-307 동작**: `hide`·`show`·`pin`·`unpin`·`delete`·`move`(밖이면 422 `errors.action`). 원문의 「수정」은 두지 않는다(결정 2-F 행 네 동작, S-13).
  - 대상: ids 전부가 조정 술어(`POST_MODERATE`)를 지나야 한다. 있는데 못 지나면 403 + `post.denied`(`<동작> scope`), 없으면 404, 아무것도 바꾸지 않는다(원문 19 A-307 「복수 선택 중 일부만 권한 → 전체 거부」).
  - `move`: `targetBoardId` 필수(422), 대상 게시판이 없으면 404, `canOn(POST_MODERATE, 대상)` 이 거짓이면 403 + `post.denied`(`move target_scope`). 원래·대상 양쪽 범위가 있어야 한다(스코프 빠져나가기 방지). 글의 `custom_fields`·댓글·첨부는 따라간다(값은 남고 대상 게시판의 정의로만 보인다).
  - `delete`: 물리 삭제, 첨부 파일 실물까지(2-E). 글마다 `post.delete` 행(요약 글 id 와 게시판 id). 그 밖의 동작도 글마다 한 행.
  - 판정·쓰기는 한 트랜잭션(대상 글 행 `FOR UPDATE`), 기록은 커밋 뒤.
- **검색어(`q`)**: 앞뒤 공백을 떼고, 유니코드 글자·숫자(`\p{L}\p{N}`) 묶음만 낱말로 뽑는다(그 밖의 글자는 구분자 — `&`·`|`·`!`·`:`·`*`·`'`·`(`·`\` 가 사라진다, 원문 86 4.2). 낱말 10개·낱말당 50자까지. 각 낱말을 `<낱말>:*` 로 `&` 로 잇고 `to_tsquery('simple', ?)` 에 바인드한다. 낱말이 없으면 통합 검색은 422 `errors.q` 「검색어를 입력하세요」, 게시판 목록은 `q` 가 없는 것과 같다.
- **검색 질의**: 「읽을 수 있는 게시판」 CTE(게시판 읽기 + 게시판별 `post.read_secret` 여부)를 먼저 만들고 `posts` 와 잇는다. 술어는 공개 모드와 같다(비밀글은 읽을 수 있는 사람의 검색에만, BQ28). 순서는 최신순(`created_at DESC, id DESC`). 게시판 안 `q` 는 2-B 정렬 키를 그대로 쓴다.
- **건수 상한**: `SELECT count(*) FROM (SELECT 1 … LIMIT 10001)` — 10,001 이면 `total = 10000`·`capped = true`, 쪽도 거기까지.
- **요약(`snippet`)**: 평문 `body` 앞 150자. 비밀글은 읽을 수 있는 사람에게만 결과에 있으므로 따로 가리지 않는다.
- `ponytail:` 질의 모양은 하나다. 흔한 낱말에서 GIN 으로 다 모아 정렬하는 비용(원문 실측 957ms, 100만 건)이 Phase 끝 측정에서 문제가 되면 원문의 「개수로 모양 고르기」(`content.gatherSearch`)와 최신순 발행 글 부분 인덱스(마이그레이션 하나)를 더한다.

### 7.4 화면

P-212 `/search`(`features/boards/SearchPage.tsx`, 공개 머리글에 검색 칸): 결과 목록(게시판 이름·제목·요약·날짜), 「전체 N건」(상한이면 「10,000건 이상」), 쪽 이동. 게시판 목록에 검색 칸(`q`). A-307 `/admin/posts`(`PostsModPage.tsx`, 메뉴 「글 관리」, `post.moderate`): 게시판 고르기, 상태 표시, 고르기 칸 + 동작 단추(이동은 대상 게시판 고르기), 삭제는 확인.

### 7.5 완료 기준

- **P2F-1** 1.6 시험 표의 통합 검색 결과·건수, 게시판 안 `q` 결과·건수, A-307 목록 열이 독립 판정 함수와 같다(권한 없는 게시판·비밀글·숨긴 글이 결과와 **건수**에 없다).
- **P2F-2** (BQ28) 비밀글 본문에만 있는 낱말로 찾으면 작성자·`post.read_secret` 보유자에게만 나오고, 다른 사람의 건수는 0 이다.
- **P2F-3** `a & !b | c:*`·`'`·`\`·`(` 가 오류 없이 낱말로만 찾고, 「게시판을」이 든 글이 `게시판` 으로 찾힌다. 낱말 없는 `q` 는 통합 검색 422, 게시판 목록은 `q` 없음과 같다.
- **P2F-4** 맞는 글이 10,001건이면 `total` 10,000·`capped` 참이고 마지막 쪽이 거기까지다.
- **P2F-5** A-307: C 가 공개 게시판 글을 섞어 숨기면 403 + `post.denied` 이고 아무것도 바뀌지 않는다. 이동 대상에 범위가 없으면 403 이고, 양쪽 범위가 있으면 옮겨지고 `post.move` 요약이 `from=… to=…` 다.
- **P2F-6** 숨김 → 공개 목록·건수·검색에서 빠지고 A-307 에는 남는다. 보이기 → 돌아온다. 고정 → 공개 목록 1쪽 맨 앞. 삭제 → 첨부 파일까지 사라진다.
- **P2F-7** 남의 글 삭제·이동이 작업 로그에 남고 요약에 제목·본문이 없다.
- **P2F-8** A-307 목록을 100행씩 이전·다음으로 끝까지 넘기고, 질의 수가 쪽마다 같다. 통합 검색 한 쪽의 질의 수가 결과 수와 무관하다(NFR-105).
- **P2F-9** 원문 80-roadmap.md Phase 2 기준 ①~③(필드 → 폼·목록 E2E, 첨부 4중 검증, 목록 질의 수 상수)의 시험 이름 대조표가 `docs/decisions.md` 에 있고 모두 통과한다. ④(sitemap)는 Phase 4 로 적는다.
- **P2F-10** E2E: 머리글 검색 칸에서 키보드로 찾고 결과에서 글로 간다.

---

## 8. 2-G 회원 프로필 항목(FR-215) — `V18__user_fields.sql`

### 8.1 범위

`user_fields`·`users.custom_fields`, A-406, P-103 가입(세 갈래)·P-108 내 정보의 동적 칸(2-C 의 검증기·부품). FR-212 탈퇴는 Phase 3(BQ1).

### 8.2 데이터

`user_fields` 는 원문 30-data-model.md 「user_fields」에서 `show_in_list` 를 뺀 것이다(키 UNIQUE·형식·32자, 라벨 100, 타입 8종 — `board_fields` 와 같은 목록, `is_required`, `options` 배열 4,096바이트, `sort_order`). 새 표라 원문의 `NOT VALID` 사정이 없으므로 모양 CHECK 와 선택형 ⇔ 선택지 CHECK 를 바로 건다(S-21). `ALTER TABLE users ADD COLUMN custom_fields jsonb NOT NULL DEFAULT '{}' CHECK (jsonb_typeof(custom_fields) = 'object' AND octet_length(custom_fields::text) <= 16384)`.

### 8.3 API

| 메서드·경로 | 표시 | 요청 | 응답 | 오류 |
|---|---|---|---|---|
| `GET /api/admin/user-fields` | `@AdminPermission(USER_UPDATE)` | — | 200 `{items}` | 401·403 |
| `POST /api/admin/user-fields`·`/{id}`·`/{id}/delete` | `USER_UPDATE` | 2-C 정의 칸(`showInList` 없음) | 201·204·204 | 404·409·422 |
| `GET /api/user-fields` | `@PublicApi` | — | 200 `{items:[{key, label, type, required, options}]}`(정의만) | — |
| `POST /api/account/signup` | 그대로 | + `customFields` | 그대로 | + 422 `errors.custom_fields.<key>` |
| `GET /api/me/fields` | `@SignedIn` | — | 200 `{fields, values}` | 401 |
| `POST /api/me/fields` | `@SignedIn` | `{customFields}` | 204 | 401·422 |

### 8.4 규칙

- 정의 검사는 2-C 와 같고, 예약 키는 `id`·`email`·`password`·`display_name`·`is_active`·`is_admin`·`email_verified_at`·`custom_fields`(원문 19 A-406 「계정 기본 항목」), 키 중복은 409(전역 유일).
- 값은 `CustomFields.merge` 하나로 검증한다 — **모르는 키 422**(BQ18 재사용). 원문 19 A-406 은 「조용히 버린다」다(S-20).
- **가입**: 세 갈래(링크·비밀번호·인증 끔) 모두 기존 칸 검사 뒤 `customFields` 를 검증하고, 실패하면 422 로 계정을 만들지 않고 메일도 보내지 않는다. 계정 유무를 드러내지 않는 기존 응답 규칙(1-E3)은 그대로다 — 검증은 계정 조회보다 앞이다. 기존 주소로의 가입(가입 시도 알림 갈래)은 값을 저장하지 않는다.
- **P-108**: `POST /api/me/fields` 는 본인 행만(`WHERE id = actor.id`) 고친다. 필수는 병합 결과로 본다. 표시 이름 API(`/api/me/display-name`)는 그대로다.
- 정의를 지워도 회원 값은 남는다(원문 14 3절 규칙 4). 관리자 생성(A-402)·설치는 프로필 칸을 받지 않는다.
- A-401 목록 열과 A-402 상세의 값 표시는 두지 않는다(결정 2-G 범위 밖, S-20).

### 8.5 화면

A-406 `/admin/user-fields`(`UserFieldsPage.tsx`, 메뉴 「회원 항목」, `user.update` — 2-C `BoardFieldsPage` 와 같은 모양). 가입(`SignupPage.tsx`)과 `/me`(`MePage.tsx`)에 `CustomFieldsForm`.

### 8.6 완료 기준

- **P2G-1** E2E: A-406 에서 필수 `select` 항목을 더하면 가입 화면에 나오고, 가입한 회원의 `/me` 에 그 값이 보이며 고칠 수 있다.
- **P2G-2** 예약 키(`email` 등) 422, 같은 키 409, 모르는 값 키 422 다.
- **P2G-3** 가입 세 갈래 모두 필수 항목이 빠지면 422 이고 계정·메일 일감이 생기지 않는다. 항목 정의가 없으면 `customFields` 없는 요청이 지금처럼 지난다(1-E3 시험 단언 변경 없음).
- **P2G-4** 정의를 지워도 회원 값이 남고, `/me` 저장에서 그 키를 보내지 않아도 남는다.
- **P2G-5** `/me` 저장 본문의 `id`·`email`·역할 칸은 읽지 않는다. 남의 값은 바뀌지 않는다.
- **P2G-6** `user.field_*` 행이 남고 값은 남지 않는다. NOT_TARGETS 에 셋이 있다.
- **P2G-7** `GET /api/user-fields` 가 익명에게 정의만 주고 어떤 회원 값도 없다.
- **P2G-8** 동적 폼은 2-C 와 같은 부품이다(새 타입 분기를 만들지 않는다 — 컴포넌트 시험이 같은 부품을 두 곳에서 그린다).

---

## 9. 스펙이 정한 해석(결정 문서가 비워 둔 자리)

| # | 해석 | 이유 |
|---|---|---|
| S-1 | 읽기 조각은 `auth/BoardAccess`, 머리 CTE 로 바인드 둘을 고정 | `ActorQuery` 상수 재사용, `auth → board` import 없음, 바인드 순서 실수 방지 |
| S-2 | 조정 모드 권한은 경로마다 하나(A-307·309 `post.moderate`, A-308 `comment.moderate`) | BQ11 ② 「또는」을 경로별로 읽었다(원문 19 A-307~309) |
| S-3 | 공개 쪽 쓰기(수정·삭제 포함)도 공개 술어를 먼저 지난다 — 숨긴 자기 글, 못 읽게 된 게시판의 자기 글·댓글은 수정·삭제 404 | 숨김은 조정자 몫(원문 19 P-205 「노출은 A-307 영역」), 쓰기 응답으로 존재가 새지 않게 |
| S-4 | 범위 조정 API 는 `@RequiresPermission(ADMIN_ACCESS)` + `anyBoard` 검사 | authority 가 전역만이라 `@AdminPermission(POST_MODERATE)` 로는 범위 조정자가 막힌다 |
| S-5 | Q20 R2(활성화)는 전역 권한으로 비교 | 결정 4.3-1 ① 문언. 위험 R2-17 |
| S-6 | `/api/me` 의 `can` 은 `anyBoard` 전체 — 회원은 `post.read` 등이 true | BQ15 (다) 「전역 또는 어느 게시판에서든」 문언 |
| S-7 | `covers` 를 `Actor` 로 옮긴다 | 프리셋(board)이 같은 함수를 쓰되 `board → admin` import 를 만들지 않는다 |
| S-8 | 게시판 슬러그 64자, 페이지 예약어 목록을 쓰지 않음, 바꿀 수 있음 | 원문 3-2, `/board/` 아래 이름 공간, 페이지와 같은 동작 |
| S-9 | 쪽·정렬 값은 고쳐 받고 오류를 내지 않는다, 쪽 크기는 요청에서 받지 않는다 | 원문 W2-08 「절삭」, 원문 12 「마지막 너머는 마지막」 |
| S-10 | 조회수 제한기는 전용 인스턴스, 키 상한 20,000 | `hourlyLimiter` 상한 공유가 가입을 막는다 |
| S-11 | 관문 403 문구, 지점 넷, 수정은 관문 밖, 404 가 관문보다 앞 | BQ26 목록, 존재 비누설 |
| S-12 | `allow_secret` 끈 게시판의 `secret: true` 는 422, 기존 비밀글은 그대로 비밀 | 조용히 바꾸지 않는다, 비밀을 풀지 않는다 |
| S-13 | A-307·A-308 에 「수정」 동작 없음 | 결정 2-F 행 네 동작에 맞춤. 남의 글·댓글은 숨기거나 지운다 |
| S-14 | `allow_comments` 끔은 작성만 막는다 | 데이터를 숨기지 않는 가장 작은 동작 |
| S-15 | 댓글 삭제는 DELETE → FK 위반이면 툼스톤(자동 커밋 문장 둘) | 확인-지우기 사이 경쟁 없음, 트랜잭션 중단을 피한다 |
| S-16 | 올리기 한도 시간당 60(사진·첨부 합산), 설정 키로 바꿀 수 있음 | BQ8 「값은 2-E 스펙」 |
| S-17 | 첨부 저장 경로 `attachments/YYYY/MM/<uuid>` | `media/` 와 같은 뿌리, 갈래 분리 |
| S-18 | 디스크 삭제 실패는 작업 로그가 아니라 WARN | BQ24 「경고만」, 원문 A-309 는 로그 — 경로를 사용자 행에 남기지 않는다 |
| S-19 | 공개 목록 부분 인덱스에 `INCLUDE (is_secret, author_id)` | BQ2 (라)의 술어가 표를 읽으면 원문 실측(Index Only Scan 13ms)이 무너진다 |
| S-20 | 2-G: 모르는 키 422, `show_in_list`·A-401 열·A-402 값 표시 없음 | BQ18 재사용, 결정 2-G 범위 |
| S-21 | `user_fields` 에 선택형 ⇔ 선택지 CHECK 를 바로 건다 | 새 표라 원문 00023 의 NOT VALID 사정이 없다 |
| S-22 | `RichEditor` 를 2-B 에서 `shared/ui` 로 옮기고 2-E 에서 올리기를 함수 prop 으로 | 두 기능이 쓰는 부품은 shared(요청서 5절) |
| S-23 | 검증기·동적 폼을 2-C 에서 shared 에 둔다 | 2-G 가 재사용 — 옮기는 diff 를 만들지 않는다 |
| S-24 | 게시판 응답 칸·`can` 키는 그 API 가 생기는 단계에서 더한다 | 「표의 칸은 그 칸을 쓰는 단계가」와 같은 원칙 |
| S-25 | 익명의 `can.write` 는 늘 거짓 | 비회원 쓰기는 범위 밖(개요 1.5) |
| S-26 | 글 보기의 `customFields` 는 지금 정의된 키만 | 원문 「표시만 중단」 |
| S-27 | 공개 메뉴 판정은 `lower(url)` 이 `/board/<slug>` 로 시작하는 내부 링크만 | 절대 주소(`https://내도메인/board/x`)는 판정 밖 — 한계 11절 |
| S-28 | A-304·A-305·A-306 에 페이지 나누기 없음 | 게시판·필드 수는 작다(`ponytail:` 수백이면 나눈다) |

---

## 10. 위험과 시험 대응

| # | 위험 | 대응·시험 |
|---|---|---|
| R2-1 | 범위 부여가 전역으로 새는 이행(`board_id` 를 모르는 SQL), 또는 이행이 기존 요청을 깨는 것(전역 부여가 없는 회원의 집계가 NULL → 500) | SQL 넷을 V13 과 같은 PR, P2A-1 이 첫 시험, P2A-2·3·17 |
| R2-2 | 비공개·비밀·숨김이 목록·건수·단건·검색·댓글·첨부·갤러리·메뉴·`can` 중 한 곳으로 샌다 | 술어 조각 하나(1.2), 시험 표 하나(1.6), `@BoardScope` 대조 |
| R2-3 | 시험 표가 구현과 같은 조각으로 기대값을 내 항진이 된다 | 독립 판정 함수 + 손으로 쓴 게시판 읽기 표(P2A-15) |
| R2-4 | 허용 방향의 조용한 실패 — 방문자 칸을 안 켜면 모든 공개 게시판 404 | P2A-5(변이로 Red 확인) |
| R2-5 | 범위 조정자가 관리 경로 보안 층에서 막히거나, 반대로 전역 표시로 범위가 무시된다 | S-4, 시험 표 C 행(전역 `admin.access` 포함) |
| R2-6 | 조회 키가 공유 제한기 상한을 채워 가입·재설정이 막힌다 | 전용 인스턴스(P2B-7) |
| R2-7 | 깊은 쪽 목록이 비밀글 술어 때문에 표를 읽는다 | INCLUDE(P2B-14), Phase 끝 측정에서 Heap Fetches 확인 |
| R2-8 | 큰 상한 경로가 익명·권한 없는 요청에도 열린다 | 정확한 꼴 정규식(P2E-6), 권한 뒤 읽기(P2E-5) |
| R2-9 | 20 MiB 를 힙에 싣거나 디스크를 채운다 | 스트리밍 임시 파일, 계정 한도(P2E-10), `min-free` 503, 글당 10(행 잠금, P2E-4) |
| R2-10 | 사진 처리 두 장이 동시에 펼쳐진다(512MB 전제), 썸네일이 메모리를 더 쓴다 | 공용 자리 하나(P2E-9). 썸네일 메모리는 Phase 끝 측정 |
| R2-11 | XSS — 첫 회원 UGC | 글: 정화 + `RichHtml`, 댓글·필드·첨부 이름: 텍스트 노드(P2C-9·P2D-4), `url` 필드: `LinkCheck`·`linkHref` |
| R2-12 | JSONB 대량 할당 | 쓰는 길이 `CustomFields.merge` 하나(P2C-2), 모르는 키 422 |
| R2-13 | A-307 이동·폼의 `board_id` 로 범위를 빠져나간다 | 양쪽 범위(P2F-5), 글 폼은 `board_id` 를 받지 않는다(P2B-3) |
| R2-14 | 첨부 다운로드가 부모 글을 다시 보지 않는다(원문 15 8절 1순위) | P2E-2, 대조 시험이 그 메서드를 요구 |
| R2-15 | 첨부 이름의 헤더 주입 | 저장 때 제어 문자 422, `filename*` 인코딩(P2E-7) |
| R2-16 | 게시판·글 삭제와 동시 올리기가 고아 파일을 남긴다 | 받아들인다(원문 「고아 파일이 고아 행보다 낫다」). 정리 경로 없음 |
| R2-17 | Q20 활성화 R2 가 대상의 **범위** 부여를 세지 않는다 — 범위 조정 권한만 가진 비활성 계정을 그 권한 없이 다시 열 수 있다 | 결정 4.3-1 문언을 따랐다(S-5). 시드에서는 범위 조정만 가진 계정이 없다. 세려면 대상 쪽만 `anyBoard` 로 비교하면 되지만, 그러면 `member` 의 범위 방문자 부여 때문에 방문자 키를 전역으로 갖지 않은 요청자가 누구도 다시 열지 못한다 — 사용자 역할의 범위 행만 세는 셋째 집계가 필요하다. 주 세션 판단으로 남긴다 |
| R2-18 | 시험 표 규모(HTTP 수천 번)가 시험 시간을 키운다 | 고정 데이터 한 번, 컨테이너 하나. 커지면 경로 열을 단계 클래스로 나누되 판정 함수는 하나 |
| R2-19 | 요청마다 `count(*)`(50만 건 183ms, 원문 실측) | `ponytail:`(3.4), Phase 끝 측정 |
| R2-20 | 검색 흔한 낱말 비용(원문 957ms) | `ponytail:`(7.3), Phase 끝 측정 |
| R2-21 | 공개 메뉴 응답이 요청자마다 달라져 캐시하면 샌다 | 공개 API 는 `no-store`(Q22). Phase 4 CDN 설정에서 다시 본다 |
| R2-22 | 조회수·올리기 한도가 프록시 뒤에서 한 IP 로 뭉친다 | D86 1.12(Phase 4 배포 전 필수) 목록에 조회수 키를 더한다 |
| R2-23 | 마이그레이션 번호가 머지 순서와 어긋난다 | 순서 고정(0.3), Flyway `outOfOrder` 기본값은 구현 때 확인 |
| R2-24 | 공개 쓰기 편집기가 목록·보기 묶음에 섞인다 | lazy 경계, 표지 E2E(P2B-11) |

## 11. 알려진 한계(받아들인 것)

- 사진 공개 범위: 비밀글·지운 글의 본문 사진(썸네일 포함)도 주소를 알면 열린다(사용자 답, 원문 GAP-33). 주소를 얻는 길은 그 글을 읽을 권한뿐이다.
- 저장하지 않고 떠난 글의 사진, 삭제 실패로 남은 첨부 파일은 정리하지 않는다.
- 조회수는 비정상 종료 때 최대 30초 몫을 잃고, 재시작하면 같은 IP 의 중복 억제가 풀린다.
- 공개 메뉴 숨김은 `/board/<slug>` 내부 링크만 본다(S-27).
- 표시 이름의 방향 문자(`Cf`) 사칭은 그대로다(BQ25, `ponytail:` — 신고가 생기면 가입·A-402·P-108 검증을 함께 좁힌다).
- 댓글은 쪽을 나누지 않는다. A-304~306 도 나누지 않는다(S-28).
- 2-G 의 회원 값은 A-401·A-402 에 보이지 않는다(S-20).

## 12. Review Focus — 구현 계획이 시험으로 옮길 입력

1. **시험 표 하나**(1.6): 경로 열이 단계마다 는다. 기대값은 독립 판정 함수, 그 함수는 손으로 쓴 표로 검증. `@BoardScope` 처리기 ↔ 표 대조. A-307·A-308 의 숨김·비밀 칸 따로. 첨부 다운로드 행의 메서드 이름 고정.
2. **SQL 넷**(1.4): `ActorQuery` 전역·`any_board` 두 집계, ROLES 의 (키, 범위) 모음과 R2 의 키 셈이 다르다는 것을 시험으로 드러낸다(P2A-10). 범위·전역 빼기가 서로를 지우지 않는다(P2A-3). 집계가 NULL 이 되지 않는다(P2A-17). 기존 시험 무변경(P2A-4).
3. **허용 방향**(P2A-5): 방문자 칸 변이로 Red 를 확인한다.
4. **단계별 WARN 집합**(1.5): `GuardCheckTest` 가 집합을 정확히 단언한다.
5. **질의 수**(NFR-105): 2-B 의 시험 하나에 2-C·2-D·2-E 가 열을 더해도 수가 같아야 한다(P2B-1·P2C-8·P2D-8·P2E-14).
6. **판정 순서**: 401 → 404 → 403(관문) → 429 → 413/422, 올리기는 본문을 읽기 전 — 각 경계에 시험 하나.
7. **경쟁**: 슬러그 중복(P2A-12), 첨부 개수(P2E-4), 댓글 삭제(P2D-2), 생성 롤백(P2A-7).
8. **바뀌는 기존 시험**(스펙 변경이며 단언 완화가 아니다): `ReauthTargetsTest`(분류·`state()` 해시), `GuardCheckTest`(WARN 집합), `MenusApiTest`(새 시험 추가 — 기존 「바이트까지 같다」는 게시판 링크 없는 데이터라 그대로), `MediaApiTest`(썸네일·공용 자리), `RequestSizeLimitTest`(예외 경로), 1-E3 가입 시험(2-G, 단언 무변경 확인).

## 13. 알려진 미결·구현 때 확인

- **새 의존성(BQ23)**: 2-E 첫 Task(6.4). 실패하면 사용자 확인 — 이 스펙의 유일한 조건부 사용자 확인이다. 프런트는 새 의존성이 없다(추정 — react-hook-form·zod·Tiptap 그대로).
- **PostgreSQL 판**: `UNIQUE NULLS NOT DISTINCT` 는 PG 15 이상이다. 이 저장소는 이미 `pg_input_is_valid`(`OperationLog`, PG 16 이상 — 구현 때 공식 문서로 확인)를 쓰므로 최소 판을 올리지 않는다(추정). 최소 판 선언이 문서에 없다 — 배포 문서(Phase 4)에 적을 일이다.
- `substring(… FROM '…(?:…)…')` 의 비포획 묶음과 `lower()` 비교(2.3), Spring `ContentDisposition` 의 `filename*` 인코딩(6.5), Flyway `outOfOrder` 기본값, `to_tsquery` 접두 질의의 조사 처리(P2B-14 로 재확인).
- 시험 전용 트리거로 INSERT 를 실패시키는 방법(P2A-7)이 Testcontainers 고정 데이터와 섞이지 않는지.

## 14. 측정·문서·보안 점검

- **측정**: 하위 단계 중에는 재지 않는다. 2-G 뒤 Phase 2 끝 측정 한 번 — 부하에 게시판 경로를 넣을지(BQ10), 썸네일 메모리(R2-10), 목록 깊은 쪽·`count(*)`·검색(R2-7·19·20), 익명 질의(개요 4.5-11)를 그때 정한다. Phase 1 의 S6·S7·M7 「미실행」 조건(Docker VM swap)이 다시 걸릴 수 있다.
- **문서**: 단계마다 부록 A·B 의 처리 칸(FR-501~515·FR-705·FR-215, P-203~214·A-304~309·A-406)을 그 행을 구현한 PR 이 고친다. FR-510·511 행은 「Phase 4(사용자 답 Q2)」, FR-212 는 「Phase 3(BQ1)」. 이 스펙의 9절 해석은 주 세션이 `docs/decisions.md` 에 옮긴다.
- **보안 점검**: 단계마다 원문 86-security-performance-checklist.md 의 닿는 행(1.14·2.2·2.6·2.9·3.7·4.1·4.2·4.5·4.8·4.11·4.14·7.3·7.5·7.11~7.14)을 Java·React 판으로 대조한다(요청서 7절).

## 15. 결정 문서와 어긋난 곳

**없음.** 결정 표 40행을 그대로 옮겼다. 결정이 말하지 않은 자리는 9절 해석으로 채웠고, 그중 결정 문언 때문에 생기는 비대칭 하나를 적어 둔다.

- **Q20 활성화 R2(S-5·R2-17)**: 결정 4.3-1 ① 은 `ActorQuery.permissions` 를 전역으로 정한다. BQ13 의 역할 부여 R2 는 범위 행도 키로 센다. 그래서 「역할을 줄 때」는 범위 조정 권한을 세고 「계정을 다시 열 때」는 세지 않는다. 결정 문언을 따랐고, 세려면 셋째 집계(사용자 역할의 범위 행)가 필요하다. 주 세션이 고를 일이다.
