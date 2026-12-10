# Phase 2 설계 — 게시판(2-A~2-G)

작성 2026-12-07, 스펙 담당(역할 에이전트). **사용자 확인 전.** 브랜치 `docs/phase2-boards-survey`(`d3f0e91`, main `4ee1dd4`). 원문 ondolith(`~/projects/emirue/ondolith`, `174a6b5`)는 읽기만 했다.

- **결정의 정본**: `docs/decisions.md` 맨 끝 「Phase 2 결정 (2026-12-07, 역할 에이전트 결정 — 사용자 확인 전)」 절이다(BQ1~BQ28, 4.3 12행, 하위 단계 확정, Review Focus 셋). 개요 `docs/superpowers/specs/2026-12-07-phase2-boards-overview.md` 는 범위·위험의 출처다. 이 스펙은 그 결정을 구현할 수 있는 모양으로 옮긴다. 결정이 비워 둔 자리는 이 스펙이 정했고 9절에 번호를 달아 모았다.
- **기능 상세의 단일 출처**: 원문 `docs/` 다. 원문과 같은 것은 문서 이름·절만 적고 옮기지 않는다(예: `ondolith 19-screen-io.md A-305`). 구조 가정(서버가 HTML 을 그린다)은 이 저장소 결정이 이긴다.
- **표기**: 「확인」은 이 작업에서 파일·코드를 직접 읽은 사실이고, 「추정」은 보지 않은 판단이다. 「구현 때 확인」은 13절에 모았다.
- **이 작업은 문서만 썼다.** 코드·빌드·시험·Docker 는 돌리지 않았다.
- **독립 검토 반영(2026-12-07)**: 검토 결과와 주 세션 결정 13항을 반영했다(2-A·2-E 를 PR 둘씩으로 나눔, 주소의 게시판과 글 묶기, 관리 경로의 404·403 가르기, 활성화 R2 의 범위 행, A-308 일괄 삭제의 잠금, 판정 순서 통일, 원문 기능을 줄인 두 곳 되돌림 등). 9절 해석 S-1~S-35 와 반영 13항은 `docs/decisions.md` 「Phase 2 스펙 해석(S-1~S-28)과 검토 반영」에 옮겼다.
- **측정**: 하위 단계 개발 중에는 재지 않는다. Phase 2 메모리 측정은 2-G 뒤 한 번 한다(사용자 지시 2026-12-03, BQ10). 스펙·계획에 측정 Task 를 두지 않는다.
- **완료 기준 번호**는 `P2A-n` ~ `P2G-n`(Phase 2 + 단계 글자)이다. `E2…` 꼴은 1-E2 의 `E2-n` 과, 2-E 의 `E2E-n` 이 브라우저 시험 「E2E」와 헷갈려서 쓰지 않았다.

---

## 0. 결정 대응·달라지는 곳·나누기

### 0.1 결정 → 스펙 절

| 결정 | 요지 | 스펙 절 |
|---|---|---|
| BQ1 (다) | FR-215 만 2-G, FR-212 는 Phase 3 | 8절, 0.2 |
| BQ2 (라) | 비밀글은 못 읽는 사람에게 어디에도 없다 | 1.2, 1.6, 3절 |
| BQ3 (가) | 갤러리·480px 썸네일·`cover_media_id` — 2-E1 | 6절 |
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
| BQ23 (가) | 검증된 판별 라이브러리(후보 Tika core), 2-E2 첫 Task 에서 확인 | 6절, 13절 |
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
| 검토 반영 Ruling 1~13 | PR 나눔, 주소 묶음, 관리 404·403, 활성화 R2, A-308 잠금, `boards` 칸, 판정 함수 글자, 판정 순서, 선언 MIME, 공개 API 의 권한 읽기, 시험 칸 둘, A-308 수정·2-G 모르는 키 | 0.3, 1.2, 1.3, 1.6, 1.7, 1.10, 5.4, 6.4, 8.4, 15절 |

### 0.2 Phase 1 과 달라지는 곳

| 무엇이 | Phase 1 | Phase 2 | 근거 |
|---|---|---|---|
| 회원 탈퇴 FR-212·P-110 | 1-E 스펙 45행 「Phase 2(원문 배정)」 | **Phase 3** | BQ1 Ruling |
| 역할 생성·삭제·이름 변경 | 1-B Q7 「Phase 2(게시판별 권한이 생길 때)」 | **넣지 않는다** — 범위 부여는 내장 역할에 | BQ9 Ruling |
| 대시보드 위젯 FR-702 | 1-B 미룬 표 「Phase 2 이후」 | **Phase 3**(최근 글·주문 요약을 함께) | FR-702 Ruling |
| 공개 메뉴 `GET /api/menus` | 「세션·권한을 읽지 않는다, 바이트까지 같다」(1-C4 스펙 47·52행) | 게시판 링크 항목은 요청자 권한에 따라 빠진다 — **같은 권한이면 같다** | BQ7 Ruling · **2-A2 구현** |
| `Actor.permissions`·authority | 역할 부여 키 전부 | **전역 부여(`board_id IS NULL`)만**. 새 칸 `anyBoard` = 전역 ∪ 범위 부여 키 | 4.3-1 ①, BQ13 · **2-A1 구현** |
| `/api/me` 의 `can` | 유효 권한 | `anyBoard` — 범위 가능 키 여섯은 「전역 또는 어느 게시판에서든」 | BQ15 · **2-A1 구현** |
| Q20 활성화 R2 의 대상 쪽(`ActorQuery.permissions(UUID)`) | 유효 권한(지금은 모두 전역) | **전역 + 그 계정의 역할(`user_roles`)이 가진 범위 행의 키**. `anonymous`·`member` 의 범위 행(프리셋의 방문자 부여)은 세지 않는다 | BQ13, 검토 반영 3(1.3) · **2-A1 구현** |
| 익명 요청의 권한 | 질의하지 않음(1-A) | 여전히 `ActorQuery` 를 부르지 않는다. 게시판·메뉴 데이터 질의 하나가 `anonymous` 부여를 술어로 함께 읽는다(1.2) | BQ11, 1-A 스펙 77행 · **2-A1 구현**(게시판 정의 API) · **2-A2 구현**(공개 메뉴) |
| **로그인 요청자의 공개 API** | 「공개 API 는 읽지 않는다」(1-A 스펙 3.4 76행 — **사용자 승인 스펙**) | 게시판·메뉴 공개 API 는 로그인 요청자면 세션과 `ActorQuery` 를 읽는다(`@AuthenticationPrincipal` 지연 로드, 요청당 한 번 — uid·superuser 와 비활성 세션 거르기에 필요). 익명은 그대로 읽지 않고, `/api/health` 등 다른 공개 API 도 그대로다. 요청당 상수라 NFR-105 와 무관하고, 질의 수 시험은 익명·로그인 요청자 둘로 돈다(1.2) | BQ11·BQ7, 검토 반영 11. **사용자 승인 스펙의 문장을 좁힌다** — 15절 · **2-A1 구현**(게시판 정의 API) · **2-A2 구현**(공개 메뉴 — 모든 공개 화면 머리글이라 로그인 요청자는 모든 공개 화면에서 읽는다, 사용자 확인 전) |
| A-402 상세 `GET /api/admin/users/{id}` | 계정 칸·역할 | 2-G 에서 `customFields`(지금 정의된 회원 항목의 값, 읽기 전용)가 더해진다 | 원문 13 A-406 연계, 검토 반영 13(8.4) |
| `role_permissions` 유일성 | `UNIQUE (role_id, permission_id)` | `UNIQUE NULLS NOT DISTINCT (role_id, permission_id, board_id)` | 4.3-1 · **2-A1 구현** |
| R2·R4 `covers` | `RolesController` 의 static 함수 | `Actor.covers(Set<Permission>)` 로 옮긴다 — 프리셋(`board` 패키지)도 같은 함수를 쓴다 | BQ14, 9절 S-7 · **2-A1 구현** |
| V2 「쓰는 권한만 심는다」 | 미사용 WARN 0 | 2-A1~2-E1 동안 정해진 WARN 집합이 남고 2-E2 뒤 0(PR 마다 시험) | BQ17 · **2-A1 구현**(WARN 일곱) |
| 요청 크기 예외 | 정확히 한 경로(`POST /api/admin/pages/media`) | 세 경로(사진 둘 — 2-E1, 첨부 하나 — 2-E2), 경로 변수는 정확한 꼴의 정규식 | BQ22, 6절 · **결과(2-E2)**: 첨부 `POST /api/boards/<slug>/posts/<소문자 uuid>/attachments` 정확한 꼴만 20 MiB(20,971,520바이트). 대문자 UUID·끝 `/`·`;x`·GET 은 1 MiB 413, `%2F` 변형은 Tomcat 400(`RequestSizeLimitTest` 「첨부_경로의_정확한_꼴만_20MiB_이고_변형은_1MiB」) |
| 사진 처리 자리 | `MediaUploadController` 안 `Semaphore(1)` | 공용 빈 하나를 A-310·P-214 가 함께 쓴다. A-310 도 480px 썸네일을 만든다 | BQ3, BQ8 |
| `media` 썸네일 | V6 이 뺐다 | V17 `thumb_mime` 로 되살린다 | BQ3 |
| `RichEditor` | `features/admin/`, 사진 올리기 경로 고정 | 2-B 에서 `shared/ui/` 로 옮기고, 2-E1 에서 올리기를 함수 prop 으로 | 9절 S-22 · **2-B 구현**(`shared/ui/RichEditor.tsx`, 공개 쓰기 chunk 에 올리기 경로 글자가 실리나 닿지 않음 — 2-E1 이 뺀다) |
| 재인증 대상 표 | 1-B2·1-E 행 | `POST /api/admin/boards/{id}/delete` 가 더해진다(2-A2) | BQ24, 1.9 · **2-A2 구현** |
| 「인증 전 계정은 글쓰기 불가」 | 막을 지점이 없었다(1-E 0.1) | 쓰기 지점 넷에서 막는다 | BQ26 · **2-B 구현**(글 작성 — `Unverified.blocks`. 나머지 지점은 2-D·2-E) |
| `nofollow` 재검토 | 1-C1 「Phase 2 게시판에서」 | Phase 4 로 넘긴다 | BQ27 |
| 회원 로그인 기록·P-109 상한 | U-E4·1-E 3.6 | 바꾸지 않는다 | 4.3-8 |

### 0.3 하위 단계 — PR 아홉, 이 순서로 머지

단계는 일곱(2-A~2-G)이고, 2-A 와 2-E 는 PR 둘로 나눈다(검토 반영 7 — 결정 「단계마다 PR 하나」를 PR 단위로 정교화). 완료 기준 번호는 단계 안에서 이어 쓰고, 각 단계의 완료 기준 절에 PR 별 묶음을 표시한다.

| PR | 이름 | 마이그레이션 | 의존 | 고치는 기존 코드(요지) |
|---|---|---|---|---|
| 2-A1 | 범위 권한 기반 — V13·범위 부여 SQL 넷·`Actor`·`BoardAccess`·게시판 정의 API·A-403/A-404 범위 | `V13__boards.sql` | Phase 1 | `ActorQuery`·`Actor`·`RolesController`·`UsersController`(covers·활성화 R2)·`MeController`·`GuardCheck`·`RolesPage.tsx` |
| 2-A2 | 게시판 관리 — A-304·A-305·프리셋·공개 메뉴 숨김 | 없음(V13 의 표를 쓴다) | 2-A1 | `ops/MenuController`·`AdminLayout.tsx` |
| 2-B | 글 | `V14__posts.sql` | 2-A2 | A-304·A-305(글 수·`allow_secret`), `RichEditor` 이동, `App.tsx` 공개 경로 |
| 2-C | 커스텀 필드 | `V15__board_fields.sql` | 2-B | 2-B 글 API(쓰기·목록·보기) |
| 2-D | 댓글 | `V16__comments.sql` | 2-B | 2-B 목록(댓글 수)·게시판 응답(`can.comment`)·A-305(`allow_comments`) |
| 2-E1 | 회원 사진·썸네일·갤러리 | `V17__gallery.sql` | 2-B | `MediaUploadController`·`Photo`·`RequestSizeLimit`·`ops/MediaController`·A-305(`listStyle`)·`RichEditor` |
| 2-E2 | 첨부·A-309 | `V18__attachments.sql` | 2-E1(올리기 한도·요청 크기 예외 틀) | `RequestSizeLimit`·P-207·A-305(`allowAttachments`·삭제 때 파일 실물) |
| 2-F | 글 관리·검색 | 없음(BQ28 (가)) | 2-B, 2-E2(A-307 이 첨부 파일까지 지운다) | 2-B 목록(`q`) |
| 2-G | 회원 프로필 항목(FR-215) | `V19__user_fields.sql` | 2-C | `SignupController`(세 갈래)·`/me`·`UsersController`(A-402 상세)·`SignupPage.tsx`·`MePage.tsx`·`UserDetailPage.tsx` |

- 마이그레이션 번호는 이 머지 순서대로다. 순서를 바꾸면 번호도 머지 차례로 다시 매긴다(결정 「하위 단계 나누기 확정」). 나눔으로 번호가 는 것은 2-E2 하나다(첨부 표가 필요하다). 2-A2 는 V13 의 표만 쓰므로 마이그레이션이 없고, 그래서 2-G 가 V18 에서 **V19** 로 밀렸다.
- 표의 칸은 그 칸을 쓰는 PR 의 마이그레이션이 더한다. 미리 두지 않는다 — 그래서 2-E1(`thumb_mime`·`cover_media_id`·`list_style`)과 2-E2(`attachments`·`allow_attachments`)가 마이그레이션을 하나씩 갖는다.
- 2-A1 에는 게시판을 만드는 API 가 없다. 2-A1 시험은 게시판과 프리셋 부여 행을 SQL 로 넣는다(원문 15 2.4 표를 글자로 옮긴 행 — `board/Preset.java` 를 쓰지 않는다).
- 2-D·2-E1 은 서로 독립이지만 순서는 고정이다(무거운 작업은 한 번에 하나).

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
- **없음과 못 읽음은 같다**: 없는 게시판·못 읽는 게시판·없는 글·못 읽는 글은 같은 404, 같은 건수다. 403 을 내지 않는다(SC-1 4항). 예외는 관리 경로에서 **요청자에게 보이는** 대상의 「범위 밖 조작」 403(1.7).
- **주소의 게시판과 글을 묶는다**(검토 반영 1): 경로에 슬러그와 글 id 가 함께 있는 처리기 — 글 보기·수정·삭제(3.4), 댓글 목록·작성(5.4), 첨부 올리기 ②와 ⑪의 잠금 안 재확인(6.5) — 는 글을 `posts p JOIN boards b ON b.id = p.board_id WHERE p.id = ? AND b.slug = ?` 로 찾는다. 글의 게시판이 주소의 게시판이 아니면 없는 글과 같은 404 다(superuser 도 — `canOn` 을 지나도 행이 없다). 글이 다른 게시판으로 옮겨진 뒤(A-307 이동) 옛 슬러그로 오는 요청도 404 다. 그래서 `canOn(…, b.id)`·`allow_comments`·`allow_attachments`·`allow_secret` 판정은 늘 **글의 게시판**(`p.board_id` 로 이은 `b`)으로 한다 — 주소의 슬러그로 따로 읽은 게시판 행으로 판정하지 않는다.
- **질의 수(1-A·NFR-105)**: 익명 요청은 지금처럼 `ActorQuery` 를 부르지 않는다. 게시판·메뉴 API 의 데이터 질의 하나가 `anonymous` 부여를 EXISTS 로 함께 읽으므로 요청당 질의가 늘지 않는다. 로그인 요청자는 세션 복원의 `ActorQuery` 한 번이 더해진다(uid·superuser 와 비활성 세션 거르기에 필요, 0.2) — 요청당 상수라 NFR-105 와 무관하다. **질의 수 시험(P2A-16·P2B-1·P2C-8·P2D-8·P2E-6·P2E-19·P2F-8)은 익명과 로그인 요청자 둘로 돈다.** 한 게시판 목록은 게시판 단위로 한 번 판정하고, 여러 게시판을 걸치는 질의(검색·관리 목록·메뉴)는 「읽을 수 있는 게시판」 CTE 를 먼저 만든 뒤 글과 잇는다 — 판정이 글 행마다 돌지 않는다. **결과(2-F)**: A-307 목록은 관리 경로라 익명이 401 이므로 P2F-8 의 A-307 쪽은 로그인 요청자만 잰다(`PostsModApiTest` 「P2F_8_A307_목록은_100행씩_이전_다음으로_끝까지_넘기고_질의_수가_쪽마다_같다」). 통합 검색·게시판 안 `q` 는 둘 다 잰다(`SearchApiTest` 「P2F_8_통합_검색_한_쪽의_질의_수는_결과_수와_무관하다_익명과_로그인_둘_다」·「게시판_안_q_한_쪽의_질의_수는_결과_수와_무관하다_익명과_로그인_둘_다」).

### 1.3 유효 권한 — `Actor`·`ActorQuery`·`/api/me`

- `ActorQuery.SQL`(4.3-1 ①)은 집계 셋을 낸다. 질의는 하나 그대로다(R9 필터는 지금처럼 JOIN 조건에 있다 — `load`·`permissions` 가 같은 질의라 R9 가 한 곳에 남는다).
  - `perms`(전역, authority) = `COALESCE(array_remove(array_agg(DISTINCT p.key) FILTER (WHERE rp.board_id IS NULL), NULL), '{}')`
  - `any_board`(`/api/me`) = `COALESCE(array_remove(array_agg(DISTINCT p.key), NULL), '{}')`
  - `held`(Q20 활성화 R2 의 대상 쪽) = `COALESCE(array_remove(array_agg(DISTINCT p.key) FILTER (WHERE rp.board_id IS NULL OR r.key NOT IN ('anonymous', 'member')), NULL), '{}')` — 전역 행 전부 + 그 계정이 `user_roles` 로 가진 역할의 범위 행. `anonymous`·`member` 의 범위 행(프리셋의 방문자 부여)은 세지 않는다.
  - **`COALESCE` 를 빼면 안 된다**(셋 모두) — `FILTER` 가 행을 모두 거르면 `array_agg` 는 빈 배열이 아니라 NULL 이다. 공개 프리셋 게시판이 하나라도 생기면 역할 없는 회원의 JOIN 행은 모두 범위 행(`anonymous`·`member` 의 ◐)이라 `perms`·`held` 가 NULL 이 되고, `rs.getArray(…).getArray()` 가 NPE 로 그 회원의 모든 요청을 500 으로 만든다(P2A-9).
- `Actor` 에 `Set<Permission> anyBoard` 를 더한다(superuser 면 전부). authority(`SessionContextRepository.token`)는 `permissions`(전역)만 — 범위 부여만 가진 사람은 `@AdminPermission(POST_MODERATE)` 를 지나지 못한다. 그래서 범위 권한 API 는 그 표시를 쓰지 않는다(1.5).
- `ActorQuery.permissions(UUID)`(Q20 활성화의 R2 — `UsersController.activate` 가 `covers` 에 넘기는 대상의 권한)는 **`held`** 를 돌려준다(superuser 면 전부, 지금처럼). 결정 4.3-1 ① 이 전역으로 정한 것은 authority — 요청자 쪽이다. 대상 쪽은 결정이 정하지 않았고, BQ13 이 역할 부여 R2 에서 범위 행을 키로 세므로(보수적) 활성화 R2 도 같게 센다(검토 반영 3 — 4.3-1 ① 을 정교화하는 Ruling). 그래서 「범위 `post.moderate` 만 가진 비활성 계정」을 `post.moderate` 를 전역으로 갖지 않은 사람이 다시 열지 못한다. 대상 쪽을 `any_board` 로 세면 안 된다 — 공개 프리셋의 `member` 범위 방문자 부여 때문에 방문자 키를 전역으로 갖지 않은 요청자가 아무 회원도 다시 열지 못한다(P2A-8 이 두 방향을 본다).
- `Actor.covers(Set<Permission> needed)` = `superuser || permissions.containsAll(needed)` — `RolesController.covers` 를 옮긴다. 요청자 쪽은 늘 전역 `permissions` 다. R2·R4(BQ13)·Q20·프리셋 R4(BQ14)가 이것 하나를 쓴다.
- `/api/me` 의 `can` 은 `anyBoard` 로 만든다(익명은 1-A 대로 모두 false). 범위 가능 키 여섯은 「전역 또는 어느 게시판에서든」이다 — 관리자 메뉴 A-307~309 표시용이고, 회원은 프리셋의 범위 부여 때문에 `post.read` 등이 true 다. OpenAPI 설명에 이 뜻을 적는다. 공개 화면의 단추는 이 값이 아니라 게시판 응답의 `can`(이 게시판에서)을 쓴다.
- `MeController` 의 P-109 재발급(`new Actor(...)`)과 시험 고정 데이터가 새 칸을 넘기도록 고친다.

### 1.4 범위 부여 SQL 넷 — V13 과 같은 PR(4.3-1)

`role_permissions` 를 읽거나 쓰는 Java SQL 은 넷이다(grep 확인: `ActorQuery.java:44`, `RolesController.java:59·165·184`).

| # | 자리 | 바꾸는 것 |
|---|---|---|
| ① | `ActorQuery.SQL` | 1.3 — 전역 `perms`, `any_board`, 활성화 R2 의 `held` 세 집계 |
| ② | `RolesController.ROLES`(LIST·ONE) | 부여를 (키, `board_id`, 게시판 이름)으로 모은다(`boards` LEFT JOIN, 키·이름 순, `FILTER (WHERE p.key IS NOT NULL)` + `COALESCE(…, '[]')` — 부여 없는 역할이 NULL 이 되지 않게, ①과 같은 부류). 응답 `Grant(key, boardId, boardName, effective)`, 목록 응답에 `boards: [{id, name}]`(A-404 고르기용). R2 의 「역할이 주는 권한」(`perms`)은 범위 행도 키로 센다(BQ13) — 기존 `permissionsOf` 그대로 |
| ③ | 부여 INSERT | `INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT ?, id, ? FROM permissions WHERE key = ? ON CONFLICT DO NOTHING` — 새 유일성이 전역 중복도 막는다 |
| ④ | 빼기 DELETE | `… AND board_id IS NOT DISTINCT FROM ?` — 전역 빼기가 범위 행을, 범위 빼기가 전역 행을 지우지 않는다 |

- 요청 본문은 `{permission, boardId?}`. 기존 순서(칸 없음 → 역할 없음 → 모르는 키 → R5 → R9 → R4) 뒤에 `boardId` 가 있으면 ① 게시판이 없으면 422 `errors.board_id` 「없는 게시판입니다」 ② `!p.scoped()` 면 422 `errors.board_id` 「게시판 범위로 줄 수 없는 권한입니다」를 본다(둘 다 `role.denied` 행). **두 검사는 부여만이다. 빼기는 두 검사를 건너뛰고, 0행이면 404 「그런 부여가 없습니다」(R9 와 같이 빼기는 막지 않는다 — 2-A2 정정, 2-A1 최종 검토 Minor 1).** 프리셋도 ②와 같은 `Permission.scoped()` 를 지난다(D15 2.4 「부여 처리기와 시드가 같은 함수」).
- 작업 로그 summary: `<key>` 또는 `<key> board=<uuid>`(DB 에서 읽은 id).
- 시험 고정 데이터를 바꾼다: `ReauthTargetsTest.state()` 의 `role_permissions` 해시에 `coalesce(board_id::text, '')` 를 넣고 `boards` 해시를 더한다. 기존 단언은 그대로다.

### 1.5 `@BoardScope` 와 기동 점검(BQ12·BQ16·BQ17)

- `Permission` 에 `scoped` 칸을 더한다: `post.read`·`post.write`·`post.moderate`·`post.read_secret`·`comment.write`·`comment.moderate` 여섯(원문 15 2.4). 방문자 칸(`visitor`)은 `post.read`·`post.write`·`comment.write` 를 켠다 — **켜지 않으면 R9 가 프리셋의 `anonymous`·`member` 부여를 버려 모든 공개 게시판이 404 다**(2-A1 의 P2A-5·P2A-10, 2-A2 의 P2A-12 가 지킨다).
- `auth/BoardScope.java`: `@Target(METHOD) @Retention(RUNTIME) Permission[] value()`, `@PreAuthorize` 없음. 기존 보안 표시 「정확히 하나」(`@PublicApi`·`@SignedIn`·`@RequiresPermission(ADMIN_ACCESS)`) 위에 붙는다.
- `GuardCheck`: ① 값이 모두 `scoped()` 가 아니면 기동 실패 ② `used()` 가 값을 센다. 표시 값은 그 처리기의 질의가 `canOn` 으로 보는 키 전부다(예: 게시판 정의 API 는 2-B 에서 `POST_WRITE`, 2-D 에서 `COMMENT_WRITE` 가 더해진다 — `can` 계산).
- 범위 권한을 쓰는 관리 API(A-307~309)는 `@RequiresPermission(ADMIN_ACCESS) @BoardScope(...)` 다. 처리기 첫 줄이 「`actor.anyBoard()` 에 그 조정 키가 없으면 403 「권한이 없습니다」」를 본다(어디에서도 조정 못 하는 사람). 게시판마다의 판정은 술어가 한다.
- **PR 별 남는 미사용 WARN**(`GuardCheckTest` 가 집합을 정확히 단언한다): 2-A1 뒤 {`board.view`, `board.manage`, `post.write`, `post.read_secret`, `comment.write`, `post.moderate`, `comment.moderate`} → 2-A2 뒤 {`post.write`, `post.read_secret`, `comment.write`, `post.moderate`, `comment.moderate`} → 2-B 뒤 {`comment.write`, `comment.moderate`, `post.moderate`} → 2-C 뒤 같음 → 2-D 뒤 {`post.moderate`} → 2-E1 뒤 같음 → 2-E2 뒤 {}. 2-A1 뒤의 `board.view`·`board.manage` 는 나눔 때문에 생긴다(A-304·A-305 가 2-A2 에 있다 — 결정 BQ17 의 「2-A 에서 쓰는 것」은 2-A2 가 끝나야 맞는다). **결과(2-E2)**: {} — A-309 목록·삭제가 `post.moderate` 를 쓴다(`LauncherTest` 「미사용_권한_WARN_은_정해진_집합이다」가 `isEmpty()`).

### 1.6 읽기 시험 표 — 경로 × 게시판 상태 × 글 상태 × 요청자(Review Focus 1)

`board/BoardReadMatrixTest` 하나가 고정 데이터를 한 번 만들고(`@BeforeAll`, SQL 로 직접 넣는다 — 역할 생성 API 가 없다, `SuperuserLadderTest` 의 `ladder_*` 선례) 모든 칸을 돈다. PR 마다 자기 경로의 열을 더한다(2-A1 에서 생긴다).

**게시판 상태(5)**: 공개, 회원전용, 비공개(셋 다 원문 15 2.4 「프리셋의 정확한 구성」 표의 행을 SQL 로 넣는다 — `board/Preset.java` 를 쓰지 않는다), 부여 없음(공개 행을 넣지 않은 게시판), 없음(없는 슬러그·없는 id).

**글 상태(4)**: 발행, 숨김(`status='hidden'`), 비밀(작성자 W), 지움(지운 id — 물리 삭제라 「없는 id」와 같다). 각 게시판에 네 상태를 하나씩 둔다(작성자는 모두 W).

**R9 로 효력이 없어야 할 행**(검토 반영 12, 고정 데이터에 늘 있다 — SQL 로 직접 넣는다. A-404 는 422 로 막으므로): `member` 에 공개 게시판 범위 `post.read_secret`, `member` 에 회원전용 게시판 범위 `post.moderate`·`comment.moderate`, `anonymous` 에 비공개 게시판 범위 `post.read_secret`. 효력이 생기면 아래 표의 M·W·O·S·C 칸(공개·비밀, C 의 회원전용·비공개 비밀)이 바뀐다.

**요청자(9 + 1)**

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
| I | 비활성 계정(검토 반영 12) | editor 역할 계정으로 세션을 연 뒤 SQL 로 `is_active=false`. 그 세션으로 보낸 첫 요청이 **모든 표에서 N 과 같다**(관리 경로는 401). 첫 요청이 세션을 지우므로 경로마다 세션을 새로 연다 — 여는 방법(로그인 한도)은 기존 시험 도구를 따른다(구현 때 확인) |

**기대값은 독립 판정 함수가 낸다.** 시험의 `Expect` 는 `canOn` 과 두 모드를 Java 로 계산한다 — `BoardAccess` 의 SQL 을 부르지 않는다(같은 조각으로 기대값을 내면 항진 시험이다). **함수의 입력은 모두 함수 안의 글자다**(검토 반영 6): 방문자 키 `{post.read, post.write, comment.write}`(원문 15 5.1 R9 — `Permission.visitor()` 를 읽지 않는다), editor·operator 의 게시판 권한 전역 시드(원문 15 2.5 표 — DB `role_permissions` 를 읽지 않는다), 프리셋 행(원문 15 2.4 표 — `Preset` 을 import 하지 않는다), 위 시험 역할·R9 행. 출처가 구현과 같으면(`Permission`·V13 시드·`Preset`) 같은 실수를 함께 한다. 고정 데이터를 넣는 SQL 은 이 글자 목록에서 만들어도 된다(데이터이지 판정이 아니다). 그 함수가 맞는지는 아래 손으로 쓴 표 셋으로 따로 단언한다.

게시판 읽기(`post.read`, ○ 200 · × 404):

| 게시판 | N | M | W | O | S | C | E | P | A |
|---|---|---|---|---|---|---|---|---|---|
| 공개 | ○ | ○ | ○ | ○ | ○ | ○ | ○ | ○ | ○ |
| 회원전용 | × | ○ | ○ | ○ | ○ | ○ | ○ | ○ | ○ |
| 비공개 | × | × | × | × | ○ | × | ○ | ○ | ○ |
| 부여 없음 | × | × | × | × | × | × | ○ | ○ | ○ |
| 없음 | × | × | × | × | × | × | × | × | × |

공개 모드 글(○ 목록·건수에 있음·단건 200 · × 없음·404):

| 게시판 · 글 | N | M | W | O | S | C | E | P | A |
|---|---|---|---|---|---|---|---|---|---|
| 공개 · 발행 | ○ | ○ | ○ | ○ | ○ | ○ | ○ | ○ | ○ |
| 공개 · 숨김 | × | × | × | × | × | × | × | × | × |
| 공개 · 비밀 | × | × | ○ | × | × | × | ○ | ○ | ○ |
| 회원전용 · 발행 | × | ○ | ○ | ○ | ○ | ○ | ○ | ○ | ○ |
| 회원전용 · 숨김 | × | × | × | × | × | × | × | × | × |
| 회원전용 · 비밀 | × | × | ○ | × | × | × | ○ | ○ | ○ |
| 비공개 · 발행 | × | × | × | × | ○ | × | ○ | ○ | ○ |
| 비공개 · 숨김 | × | × | × | × | × | × | × | × | × |
| 비공개 · 비밀 | × | × | × | × | ○ | × | ○ | ○ | ○ |
| 부여 없음 · 발행 | × | × | × | × | × | × | ○ | ○ | ○ |
| 부여 없음 · 숨김 | × | × | × | × | × | × | × | × | × |
| 부여 없음 · 비밀 | × | × | × | × | × | × | ○ | ○ | ○ |
| 지움(모든 게시판) | × | × | × | × | × | × | × | × | × |

조정 모드 글 — A-307·A-309(`post.moderate`)와 A-308(`comment.moderate`, 대상은 그 글의 댓글)이 같은 표를 쓴다(고정 부여가 두 키를 늘 함께 준다). N 은 401, M·W·O·S 는 403(`admin.access` 없음 — 표 밖). 「목록」은 ○ 있음 · × 없음, 「동작」은 관리 동작(A-307 동작·A-308 삭제·수정·A-309 삭제)의 판정이다: 통과, 403(보이는 대상의 범위 밖 — `*.denied` 행), 404(보이지 않는 대상 — `*.denied` 행), 404·행 없음(없는 대상)(1.7).

| 게시판 · 글 | C 목록 | C 동작 | E·P·A 목록 | E·P·A 동작 |
|---|---|---|---|---|
| 공개 · 발행 | × | 403 | ○ | 통과 |
| 공개 · 숨김 | × | 404 | ○ | 통과 |
| 공개 · 비밀 | × | 404 | ○ | 통과 |
| 회원전용 · 발행 | × | 403 | ○ | 통과 |
| 회원전용 · 숨김 | × | 404 | ○ | 통과 |
| 회원전용 · 비밀 | × | 404 | ○ | 통과 |
| 비공개 · 발행 | ○ | 통과 | ○ | 통과 |
| 비공개 · 숨김 | ○ | 통과 | ○ | 통과 |
| 비공개 · 비밀 | × | 404 | ○ | 통과 |
| 부여 없음 · 발행 | × | 404 | ○ | 통과 |
| 부여 없음 · 숨김 | × | 404 | ○ | 통과 |
| 부여 없음 · 비밀 | × | 404 | ○ | 통과 |
| 지움(모든 게시판) | × | 404·행 없음 | × | 404·행 없음 |

**경로**(PR 에 생긴다). 「다른 슬러그」 열(검토 반영 1): 슬러그와 글 id 를 함께 받는 경로를 **글의 게시판이 아닌 슬러그**로도 보낸다(공개 게시판의 글은 회원전용 슬러그로, 나머지 글은 공개 슬러그로 — 대부분의 요청자가 둘 다 읽는다). 기대값은 모든 칸 404 다. 2-B 부터 같은 열에 「옮긴 글의 옛 슬러그」 칸(고정 데이터에서 `UPDATE posts SET board_id` 로 옮긴 글을 옛 슬러그로)을, 2-F 에서 A-307 `move` 로 옮긴 글의 칸을 더한다.

| 경로 | PR | 판정 | 단언 | 다른 슬러그 |
|---|---|---|---|---|
| 게시판 정의 `GET /api/boards/{slug}` | 2-A1 | 게시판 읽기 | 200·404 | — |
| 공개 메뉴 `GET /api/menus` 의 `/board/<slug>` 항목 | 2-A2 | 게시판 읽기 | 항목 있음·없음 | — |
| 게시판 응답 `can.write` | 2-B | 로그인 ∧ `canOn(post.write)` | 참·거짓 | — |
| 목록 항목 | 2-B | 공개 모드 | 그 글 id 있음·없음 | — |
| 목록 「전체 N건」 | 2-B | 공개 모드 | 기대 개수와 같음 | — |
| 단건 | 2-B | 공개 모드 | 200·404 | 404 |
| 댓글 목록 | 2-D | 부모 글 공개 모드 | 200·404 | 404 |
| A-308 목록·`boards` 칸 | 2-D | 조정 모드(`comment.moderate`) | 있음·없음·401·403, `boards` = 조정할 수 있는 게시판 | — |
| A-308 삭제·수정 | 2-D | 조정 모드 동작 | 거절 칸만: 403·404·`comment.denied` 행·데이터 그대로 | — |
| 갤러리 표지 | 2-E1 | 목록과 같음 | 표지 주소 있음·없음 | — |
| 첨부 다운로드 `GET /api/attachments/{id}` | 2-E2 | 부모 글 공개 모드 | 200·404 | — |
| A-309 목록·`boards` 칸 | 2-E2 | 조정 모드(`post.moderate`) | A-308 목록과 같음 | — |
| A-309 삭제 | 2-E2 | 조정 모드 동작 | 거절 칸만(`attachment.denied`) | — |
| 통합 검색 결과·건수 | 2-F | 공개 모드 | 있음·없음, 개수 | — |
| 게시판 안 `q` 결과·건수 | 2-F | 공개 모드 | 같음 | — |
| A-307 목록·`boards` 칸 | 2-F | 조정 모드(`post.moderate`) | A-308 목록과 같음 | — |
| A-307 동작 | 2-F | 조정 모드 동작 | 거절 칸만(`post.denied`) | — |

- A-307·A-308 의 「숨김」·「비밀」 칸은 따로 단언한다(조정 모드는 숨긴 글을 보이고, 비밀글은 `post.read_secret` 이 있어야 보인다).
- 관리 동작 행은 **거절 칸만** HTTP 로 단언한다(응답·`*.denied` 행, 데이터가 그대로인지). 통과 칸은 데이터를 바꾸므로 그 PR 의 완료 기준이 본다(P2D-3·P2D-12·P2E-17·P2F-5).
- 쓰기 경로 중 슬러그와 글 id 를 함께 받는 것(글 수정·삭제, 댓글 작성, 첨부 올리기)의 「다른 슬러그」 404 는 각 PR 완료 기준이 단언한다(P2B-4·P2D-7·P2E-12).
- 같은 클래스에 **대조 시험**: 실행 중 컨텍스트에서 `@BoardScope` 가 붙은 처리기의 (메서드, 경로) 집합이 이 표의 경로 집합(쓰기 경로는 각 PR 시험 클래스 이름과 함께 따로 적은 목록)과 같다(BQ12).
- 첨부 다운로드 행은 원문 81-work-breakdown.md 가 「이 시험을 지우면 게이트가 통과하지 않게」라고 적은 시험이다. 대조 시험이 그 메서드 이름까지 요구한다.
- 크기: 10 요청자 × 5 게시판 × 4 글 × 경로 열 — 2-F 에서 HTTP 요청 수천 번이다(계산). 컨테이너·고정 데이터는 한 번만 만든다.
- **결과(2-F)**: `BoardReadMatrixTest` 「게시판_안_q_는_요청자_열_모두에서_판정_함수와_같다」·「통합_검색은_요청자_열_모두에서_판정_함수와_같고_보이지_않는_글은_응답_어디에도_없다」·「A307_목록은_요청자_열_모두에서_판정_함수와_같다」·「A307_동작의_거절_칸은_판정_함수와_같고_행과_파일이_그대로다」·「A307_이동_대상의_거절_칸은_판정_함수와_같고_글이_그대로다」, 「다른 슬러그」 열의 move 칸은 「A307_로_옮긴_글의_옛_슬러그는_모든_칸_404이고_새_슬러그는_판정_함수와_같다」. 이동 대상 판정 함수 `Expect.moveTarget` 은 손으로 쓴 표와 대조한다(「판정_함수가_손으로_쓴_이동_대상_표와_같다」). 새 경로 셋(`GET /api/search`·`GET /api/admin/posts`·`POST /api/admin/posts/action`)은 `PATHS` 에 들고 `WRITE_PATHS` 는 9쌍 그대로다. 검색 열은 고정 글 제목의 낱말로 보내 고정 데이터를 바꾸지 않았다.

### 1.7 API 관례

- 성공은 201 `{id}`·204·200. 칸 오류는 422 Problem Details `errors.<칸>`(`FieldErrors`), 거절은 403·404·409·413·415·429·503 Problem Details(`Refused`, detail 은 코드 상수). 공개 응답은 기존 기본값대로 `Cache-Control: no-store`(Q22).
- 경로의 슬러그가 형식에 맞지 않거나 UUID 가 아니면 404(400 아님, 기존 관례).
- 요청 본문 record 는 받을 칸만 갖는다. `board_id`·`author_id`·`status`·`is_pinned`·`view_count`·`post_id`·`parent_id`(수정)는 record 에 없다 — 보내도 읽지 않는다(원문 19-screen-io.md 각 화면 「받지 않는 필드」).
- 문자열 칸은 `SiteName.error(raw, max)`(앞뒤 공백 떼기, 보이지 않는 문자만이면 「필수입니다」, 제어 문자 거부)를 쓴다: 게시판 이름 100, 글 제목 200, 필드 라벨 100, 첨부 원본 이름 255. 댓글 본문은 줄바꿈을 받아야 하므로 5.4 규칙.
- **관리 경로의 거절**(A-307~309, 검토 반영 2): 처리기 첫 줄의 `anyBoard` 검사(1.5) 뒤 대상마다 셋으로 가른다. 「보인다」 = 공개 모드 술어 **또는** 조정 술어를 지난다.
  - ⓐ 조정 술어를 지난다 → 처리.
  - ⓑ 조정 술어는 못 지나지만 보인다(공개 모드로 읽히는 글·그 댓글·그 첨부) → 403 「권한이 없습니다」 + `<대상>.denied` 행(원문 19 A-307~309 「게시판 스코프 밖 403·남김」).
  - ⓒ 보이지 않는다(비밀 조건을 못 지나는 비밀글, 조정할 수 없는 게시판의 숨긴 글, 읽지도 조정하지도 못하는 게시판의 글) → **없는 대상과 같은 404** 「찾을 수 없습니다」 + `<대상>.denied` 행(요약 `scope`). 없는 대상은 404 이고 행을 남기지 않는다. 응답은 같고 기록만 다르다 — 기록은 요청자가 아니라 `log.view` 보유자가 읽는다(결정 BQ2 (라) 「없는 글과 같은 404」).
  - 여러 id 는 ⓒ·없음이 하나라도 있으면 404, 아니면 ⓑ 가 하나라도 있으면 403 이고, 어느 쪽이든 아무것도 바꾸지 않는다(원문 「복수 선택 중 일부만 권한 → 전체 거부」). 404 가 403 보다 앞이라(1.10 순서) 섞어 보내도 보이지 않는 대상의 존재가 응답으로 갈리지 않는다(S-29).
  - 게시판을 가리키는 입력도 같은 규칙이다: A-307 이동 대상 게시판이 읽지도 조정하지도 못하는 게시판이면 없는 게시판과 같은 404 + `post.denied`(`move target_scope`), 읽을 수 있지만 조정할 수 없으면 403(S-32). 목록의 `?board=` 는 5.4 의 규칙(S-30).
- 소유권은 SQL 술어다(`WHERE id = ? AND author_id = a.uid AND …`). 읽은 뒤 Java 에서 비교하지 않는다(원문 15 8절 2순위).

### 1.8 작업 로그 동작(`OperationLog.Action` 에 더한다)

| 동작 | target_type | 단계 | 언제 | summary |
|---|---|---|---|---|
| `board.create`·`board.update`·`board.delete` | board | 2-A2 | A-305 | 슬러그(DB 값). update 는 바뀐 칸 이름 |
| `board.denied` | board | 2-A2 | 프리셋 R4 거절 | `preset r4` |
| `board.field_create`·`_update`·`_delete` | board_field | 2-C | A-306 | 키(DB 값), 타입이 바뀌면 ` type_changed` |
| `comment.delete`·`comment.denied` | comment | 2-D | A-308 남의 댓글 삭제·거절(삭제·수정, 1.7 ⓑⓒ) | 글 id / `<동작> scope` |
| `attachment.delete`·`attachment.denied` | attachment | 2-E2 | A-309 | 글 id / `scope` |
| `post.hide`·`post.show`·`post.pin`·`post.unpin`·`post.delete`·`post.move`·`post.denied` | post | 2-F | A-307 | move 는 `from=<uuid> to=<uuid>`, denied 는 `<동작> scope` |
| `user.field_create`·`_update`·`_delete` | user_field | 2-G | A-406 | 키(DB 값) |

- **결과(2-G)**: `user.field_*` 셋은 타입을 바꿔도 요약이 키뿐이다(2-C 의 ` type_changed` 꼬리 없음 — 사용자 확인 전). 라벨·선택지·회원 값은 어느 행에도 없다 — `UserFieldsApiTest` 「P2G_6_정의_변경_셋이_user_field_행으로_남고_요약은_키뿐이며_라벨_선택지_값이_없다」. 내 정보 항목 저장(`/api/me/fields`)은 남기지 않는다(본인 수정). A-406 이름표는 「회원 항목 추가·수정·삭제」(`OplogPage.test` 「회원_항목_동작_셋의_이름표」).

- 본문·제목·필드 값·파일 이름은 남기지 않는다. 자기 글·댓글·첨부의 수정·삭제(P-206·207·209·210, 첨부 지우기)는 남기지 않는다(원문 19 P-207 「본인 삭제에는 요구사항이 없다」).
- A-308 「수정」의 성공은 남기지 않는다 — 원문 15 7절 「반드시 기록」 표는 「남의 글·댓글 **삭제**」만 적고, 「이 표에 없는 SC-5 화면은 기록하지 않는다. 판단이 갈리면 화면이 아니라 이 표를 고친다」고 한다. 거절(범위 밖)은 원문 19 A-308 대로 `comment.denied` 로 남긴다.
- 기존 `role.grant_permission`·`role.revoke_permission` 은 summary 만 바뀐다(1.4).
- 기록은 커밋 뒤(기존 「기록기를 부르므로 @Transactional 을 달지 않는다 — 쓰기는 TransactionTemplate 안」 관례).

### 1.9 재인증 대상 분류(`ReauthTargetsTest` 완전성 단언)

새 `/api/admin` POST 는 그 단계에서 둘 중 하나에 넣는다.
- **TARGETS**: `POST /api/admin/boards/{id}/delete`(2-A2, 원문 15 5.3-1 「A-305 게시판 삭제」).
- **NOT_TARGETS**: `POST /api/admin/boards`·`/boards/{id}`(2-A2), `/boards/{id}/fields`·`/boards/{id}/fields/{fieldId}`·`…/delete`(2-C), `/comments/delete`·`/comments/{id}`(2-D, A-308 삭제·수정), `/attachments/{id}/delete`(2-E2), `/posts/action`(2-F), `/user-fields`·`/user-fields/{id}`·`…/delete`(2-G). **결과(2-G)**: `ReauthTargetsTest` 의 `NOT_TARGETS` 에 셋을 더했고 「관리자_경로의_GET_이_아닌_처리기는_모두_분류되고_표의_키는_모두_있다」·「대상_아님은_창이_닫혀도_재인증_type_을_내지_않는다」가 지난다(기준점 `rt_uf`·`rt_doomed_uf` — 키는 밑줄).원문 5.3-1 표에 없는 동작이다. 2-A1 은 새 `/api/admin` POST 가 없다(역할 부여·빼기는 기존 분류 그대로).

### 1.10 쓰기 관문과 올리기 한도(BQ26·BQ8)

- `shared/Unverified.java` — `static boolean blocks(JdbcClient jdbc, UUID userId)` = `AuthSettings.read(jdbc).verificationRequired()` ∧ 그 계정의 `email_verified_at IS NULL`. 참이면 403 「이메일을 확인한 뒤 쓸 수 있습니다」. 부르는 곳은 넷: P-205 글 작성(2-B), P-208 댓글 작성(2-D), P-214 사진(2-E1), 첨부 올리기(2-E2). 수정은 부르지 않는다(결정 BQ26 의 목록). R10 은 두지 않는다.
- **판정 순서 — 모든 Phase 2 쓰기·관리 경로가 하나로 쓴다**(검토 반영 9): 로그인(401) → **존재**(404 — 없음·못 읽음·주소 묶음·1.7 ⓒ) → **권한**(403 — 관문, 1.7 ⓑ) → **상태**(409 — `allow_comments`·`allow_attachments` 끔, 툼스톤 수정) → 한도(429) → 자원(503 — 디스크 여유) → **입력 검증**(413·415·422). 404 가 관문보다 앞이다 — 미인증 계정에게도 못 쓰는 게시판의 존재를 알리지 않는다.
  - 예외 셋: ① 대상과 무관한 권한 검사(보안 표시 `@SignedIn`·`@RequiresPermission(ADMIN_ACCESS)`·`@AdminPermission` 의 401·403, 관리 처리기 첫 줄의 `anyBoard` 403)는 존재보다 먼저다 — 대상에 대해 아무것도 알리지 않는다(1.6 의 M·W·O·S 가 관리 경로에서 대상과 무관하게 403 인 까닭). ② 요청 봉투의 모양(JSON 해석, `ids` 배열 1~100개·UUID, `action` 허용 목록, `move` 의 `targetBoardId`)은 존재를 찾기 전에 본다 — 대상을 찾을 수 없는 요청이다. ③ 첨부 「글마다 10개」 409 는 맨 끝이다 — 글 행을 잠근 트랜잭션 안에서만 확정된다(6.5 ⑪).
- **올리기 한도**(2-E1 부터): 기존 시간 창 제한기(`hourlyLimiter`)의 키 `upload:<userId>`, 한도 `ondolithj.rate-limit.upload-per-hour` 기본 60(사진·첨부 합산 — 2-E2 가 첨부를 더한다, 원문에 없는 정책값). A-310(관리자 페이지 사진)은 세지 않는다. **결과(2-E1)**: `hourlyLimiter` 가 아니라 전용 제한기 빈 `uploadLimiter`(`AuthConfig`, 한 시간 창·키 상한 1만)다 — 키 상한을 가입·재설정과 함께 세면 한 시간에 1만 계정이 올릴 때 가입·재설정이 막힌다(S-10 과 같은 이유). 키 `upload:<userId>`, 기본 60 은 그대로다. 한도가 415·422 보다 앞이라 형식이 틀린 시도도 하나로 센다(사용자 확인 전). A-310 은 부르지 않는다. 시험: `BoardMediaApiTest` 「P2E_2_61번째_올리기는_429_이고_다른_회원은_201_이며_A310_은_세지도_막히지도_않는다」·「올리기_제한기는_가입_재설정의_hourlyLimiter_와_다른_인스턴스」. **결과(2-E2)**: 첨부도 같은 빈 `uploadLimiter`·키 `upload:<userId>` 로 사진과 합산한다. 한도가 422 앞이라 형식이 틀린 첨부 시도도 센다(사용자 확인 전). 본문 읽기 시한(408)을 넘긴 첨부 시도는 열 번으로 센다(2-E1 I-1 과 같은 `PostsController.SLOW_WEIGHT`). 시험: `AttachmentsApiTest` 「P2E_16_사진과_첨부를_합쳐_61번째는_429」·「본문을_조금씩_끝없이_보내는_첨부는_시한_뒤_임시_파일이_사라지고_열_번으로_센다」.

---

## 2. 2-A 게시판 정의와 범위 권한 — `V13__boards.sql`(2-A1)·마이그레이션 없음(2-A2)

### 2.1 범위

PR 둘로 나눈다(0.3).

- **2-A1** — `V13__boards.sql`(`boards`(이름·슬러그·스킨·쪽당 글 수), `role_permissions.board_id`·유일성 교체, 권한 여덟 + 전역 시드), `Permission.scoped`·방문자 칸, `Actor`(`anyBoard`·`covers`)와 `ActorQuery` 세 집계(1.3, 활성화 R2 포함), 1.4 의 SQL 넷(4.3-1 「같은 PR」), 읽기 술어 조각 `BoardAccess`(게시판 읽기까지), 공개 게시판 정의 API, `@BoardScope`·`GuardCheck`, `/api/me` 의 `anyBoard`, A-403·A-404 범위 표시·부여·빼기(API·화면), 시험 표(1.6)의 첫 열.
- **2-A2** — 마이그레이션 없음. 프리셋 셋(생성과 같은 트랜잭션·R4), A-304, A-305(삭제 재인증), 공개 메뉴 숨김(BQ7), `ADMIN_SCREENS`.
- 공개 게시판 화면은 2-B 다.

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

| PR | 메서드·경로 | 표시 | 요청 | 응답 | 오류 |
|---|---|---|---|---|---|
| 2-A1 | `GET /api/boards/{slug}` | `@PublicApi @BoardScope(POST_READ)` | — | 200 `{slug, name, skin, perPage}` | 404 |
| 2-A1 | `GET /api/admin/roles` | 그대로 | — | `permissions[]` 에 `boardId`·`boardName`, 최상위 `boards` | 그대로 |
| 2-A1 | `POST /api/admin/roles/{id}/permissions`·`/revoke` | 그대로 | `{permission, boardId?}` | 204 | + 422 `errors.board_id` |
| 2-A1 | `POST /api/admin/users/{id}/activate` | 그대로 | — | 그대로 | R2 대상 쪽이 `held`(1.3) |
| 2-A1 | `GET /api/me` | 그대로 | — | `can` = `anyBoard` | — |
| 2-A2 | `GET /api/admin/boards` | `@AdminPermission(BOARD_VIEW)` | — | 200 `{items:[{id, slug, name, grantCount}]}` 이름 순 | 401·403·429 |
| 2-A2 | `GET /api/admin/boards/{id}` | `BOARD_VIEW` | — | 200 `{id, slug, name, skin, perPage, grantCount}` | 404 |
| 2-A2 | `POST /api/admin/boards` | `@AdminPermission(BOARD_MANAGE)` | `{name, slug, skin, perPage, preset}` | 201 `{id}` | 403 프리셋 R4, 409 슬러그, 422 |
| 2-A2 | `POST /api/admin/boards/{id}` | `BOARD_MANAGE` | `{name, slug, skin, perPage}` | 204 | 404·409·422 |
| 2-A2 | `POST /api/admin/boards/{id}/delete` | `BOARD_MANAGE`, 재인증 | — | 204 | 403(재인증 `type`)·404 |
| 2-A2 | `GET /api/menus` | `@PublicApi @BoardScope(POST_READ)` | — | 기존 모양, 게시판 항목이 빠질 수 있다 | — |

- **칸 검사**: 이름 `SiteName.error(raw, 100)`. 슬러그는 필수·64자 이하·`Slug.FORMAT` — 페이지 예약어 목록은 쓰지 않는다(`/board/` 아래라 이름 공간이 따로다, S-8). 스킨 `PageTemplates.valid`. 쪽당 글 수 정수 1~100. `preset` ∈ `public`·`members`·`private`(생성만). 중복 슬러그는 DB UNIQUE 위반을 409 「이미 사용 중인 주소입니다」로 바꾼다(동시 둘 중 하나만 201).
- **생성**(TransactionTemplate 하나): ① 프리셋 R4 — `actor.covers(프리셋 키 다섯)`이 거짓이면 403 「잘못된 요청입니다」 + `board.denied`, 쓰지 않는다(BQ14). 프리셋 셋은 모두 `post.read`·`post.write`·`comment.write`·`post.moderate`·`comment.moderate` 다섯 키를 넣는다. ② `INSERT boards` ③ 프리셋 행 INSERT(원문 15 2.4 「프리셋의 정확한 구성」 표 그대로 — 역할은 key 로 찾는다) ④ **넣은 행 수가 프리셋 표의 행 수와 다르면 예외로 롤백(500)** — 역할 key 가 바뀐 설치에서 INSERT … SELECT 가 조용히 덜 넣는 것을 막는다 ⑤ 커밋 뒤 `board.create`. 프리셋 정의는 `board/Preset.java`(enum 셋, 행 목록) 한 곳이고, 모든 키가 `scoped()` 인지 단위 시험이 본다.
- **수정**: 슬러그도 바꿀 수 있다(페이지와 같다). 옛 슬러그를 가리키는 메뉴 항목은 BQ7 규칙으로 공개 메뉴에서 빠진다.
- **삭제**: `reauth.require` 가 첫 줄. `DELETE FROM boards WHERE id = ? RETURNING slug` — `role_permissions` 범위 행이 CASCADE 로 간다. 메뉴는 건드리지 않는다(BQ24). 글 건수 확인(2-B)·파일 실물 삭제(2-E2)는 그 단계가 더한다.
- **게시판 정의 API**: 술어 조각으로 한 질의. 응답 칸은 단계마다 는다(`allowSecret`·`can.write` 2-B, `fields` 2-C, `allowComments`·`can.comment` 2-D, `listStyle` 2-E1, `allowAttachments` 2-E2). 스킨은 `orDefault` 로 내보낸다.
- **공개 메뉴(BQ7)**: `MenuController` 질의를 머리 CTE + 아래로 바꾼다. 행 하나에 게시판 판정 하나지만 질의는 하나다.
  ```sql
  … FROM menus m CROSS JOIN actor a
  LEFT JOIN boards b ON b.slug = substring(lower(m.url) FROM '^/board/([a-z0-9][a-z0-9-]*)(?:[/?#]|$)')
  WHERE substring(lower(m.url) FROM '^/board/([a-z0-9][a-z0-9-]*)(?:[/?#]|$)') IS NULL
     OR (b.id IS NOT NULL AND <canOn(POST_READ, b.id)>)
  ```
  빠진(hidden) 항목의 자식은 부모 자리로 올라온다(2-A2 최종 검토 I-1 — 원문 A-305 「하위 메뉴를 올림」과 같은 취급. 초안은 자식도 함께 빼는 것이었다: 읽을 수 있는 페이지로 가는 길이 사라지기 때문에 고쳤다). 숨긴 항목의 이름은 나오지 않는다. 클래스 주석의 「세션·권한을 읽지 않는다 — 같은 바이트」를 「같은 권한이면 같은 바이트」로 고친다.

### 2.4 화면

- **A-403·A-404**(2-A1) `RolesPage.tsx`: 부여 줄에 「(게시판: 이름)」. 부여 폼은 고른 권한이 범위 가능일 때만 게시판 고르기(기본 「모든 게시판」)를 보인다.
- **A-304**(2-A2) `/admin/boards`(`BoardsPage.tsx`, 메뉴 「게시판」, `board.view`): 이름·주소·부여 행 수. 0 이면 「부여 없음 — 관리자만 봅니다」를 글자로 보인다(색에만 기대지 않는다). 「새 게시판」 링크.
- **A-305**(2-A2) `/admin/boards/new`·`/admin/boards/:id`(`BoardEditPage.tsx`): 이름·주소·모양(페이지와 같은 셋)·쪽당 글 수, 새로 만들 때만 프리셋 라디오 셋(설명 한 줄씩). 삭제는 `ConfirmButton` + 기존 재인증 흐름.
- `ADMIN_SCREENS`(2-A2)에 `boards`(board.view, 메뉴)·`boards/new`(board.manage)·`boards/:id`(board.view)를 더하고 `perm` 형식을 넓힌다.

### 2.5 완료 기준

**2-A1 (PR — `V13__boards.sql`)**: P2A-1 ~ P2A-11

- **P2A-1** (첫 시험, 원문 W2-12) SQL 로 넣은 부여 없는 게시판 A·B 에서 시험 역할에 A 범위 `post.read` 만 준다. 그 보유자는 `GET /api/boards/A` 200, `GET /api/boards/B` 404 다. 같은 키를 전역으로 주면 B 도 200 이다. — **결과(2-A1)**: `BoardReadMatrixTest` 「P2A_1_게시판_A_범위_부여로는_B_가_404_이고_전역으로_주면_B_도_200」.
- **P2A-2** 범위 부여만 가진 사용자의 authority 에 `POST_READ` 가 없고(`SessionContextRepository.token`), `/api/me` 의 `can["post.read"]` 는 true 다. superuser 는 둘 다 전부다. — **결과(2-A1)**: `MeTest` 「P2A_2_범위_부여만_가진_사용자는_authority_에_없고_me_의_can_은_참이다」.
- **P2A-3** 범위 부여를 빼도 같은 키의 전역 부여가 남고, 전역을 빼도 범위 부여가 남는다. 같은 (역할, 권한, 게시판)과 같은 전역 부여를 두 번 주면 각각 한 행이다. — **결과(2-A1)**: `RolesApiTest` 「P2A_3_범위_빼기는_전역을_전역_빼기는_범위를_지우지_않고_두_번_줘도_한_행」.
- **P2A-4** 기존 `RolesApiTest`·`UsersApiTest`·`AdminPermissionTest`·`RevocationTest`·`CoversTest`·`MenusApiTest` 의 단언이 바뀌지 않고 지난다(`covers` 이동은 호출만 바뀐다). `MigrationTest`·`MeTest` 의 해당 단언은 12절 8항대로 바뀐다(스펙 변경). — **결과(2-A1)**: 백엔드 전체 852 통과, 계획 밖 파손 없음. 단 `RolesApiTest` 의 여섯 곳(과 `:363`)·`SystemApiTest:61`·`LauncherTest` 도 V13 시드·응답 칸에 묶여 새 정확한 값으로 바뀌었다(스펙 변경 — `docs/decisions.md` 「Phase 2-A1 구현 결과」의 「바뀐 기존 시험」).
- **P2A-5** (허용 방향, Review Focus 3) 원문 15 2.4 공개·회원전용 프리셋 행을 SQL 로 넣은 게시판을 익명·회원이(공개), 회원이(회원전용) `GET /api/boards/{slug}` 200 으로 읽는다. 익명은 회원전용이 404 다. `Permission` 의 방문자 칸을 끄는 변이로 Red 다. — **결과(2-A1)**: `BoardReadMatrixTest` 「P2A_5_공개_프리셋은_익명과_회원이_회원전용은_회원만_읽는다」, 방문자 칸 변이 Red.
- **P2A-6** 범위 부여 검사: `board.manage` 에 `boardId` 422 `errors.board_id`, 없는 `boardId` 422, `anonymous` 에 범위 `post.moderate` 422(R9), 요청자가 전역으로 갖지 않은 키는 범위로도 403(R4·BQ13) — 거절은 모두 `role.denied` 행이다. — **결과(2-A1)**: `RolesApiTest` 「P2A_6_범위_불가_키와_없는_게시판은_422_R9_는_422_R4_는_403_이고_모두_role_denied」.
- **P2A-7** (R2·BQ13 — 역할 부여) 범위 `post.moderate` 행만 가진 역할을, `post.moderate` 를 전역으로 갖지 않은 `role.assign` 보유자가 사용자에게 주면 403 「보유하지 않은 권한이 포함된 역할입니다」다. — **결과(2-A1)**: `RolesApiTest` 「P2A_7_범위_조정_행만_가진_역할을_전역으로_갖지_않은_요청자가_주면_403_r2_이고_A403_에는_범위_줄이다」.
- **P2A-8** (Q20 활성화 R2, 검토 반영 3) ① 범위 `post.moderate` 행만 가진 역할을 가진 비활성 계정을, `post.moderate` 를 전역으로 갖지 않은 `user.update` 보유자(시험 역할)가 활성화하면 403 「권한이 없습니다」이고 `user.denied` 행의 요약이 `user.activate r2` 다. ② `member` 에 공개 프리셋 행(SQL)이 있어도, 역할 없는 비활성 회원은 방문자 키를 전역으로 갖지 않은 같은 보유자가 204 로 다시 연다. ③ `held` 를 전역만 세는 변이로 ①이, `any_board` 로 세는 변이로 ②가 Red 다. — **결과(2-A1)**: `RolesApiTest` 「P2A_8_범위_조정_행만_가진_역할의_비활성_계정은_전역으로_갖지_않은_요청자가_못_연다」·「P2A_8_공개_프리셋의_member_범위_행이_있어도_역할_없는_비활성_회원은_다시_연다」, 변이 둘 Red.
- **P2A-9** (`COALESCE`) `member`·`anonymous` 에 공개 프리셋 행(SQL)이 있는 상태에서 역할 없는 회원의 로그인·`/api/me`·`GET /api/boards/{공개}` 가 200 이고 authority 는 빈 집합이다. 그 회원의 활성화 판정도 500 이 아니다. 부여가 하나도 없는 역할도 A-403 목록에서 `permissions: []` 다(1.3·1.4 의 `COALESCE` 를 빼는 변이로 Red). — **결과(2-A1)**: `MeTest` 「P2A_9_공개_프리셋_행만_있어도_역할_없는_회원의_로그인과_me_가_200_이고_authority_는_비었다」, `RolesApiTest` 「P2A_9_부여_없는_역할도_permissions_는_빈_배열」. `any_board` 의 COALESCE 는 NULL 이 될 길이 없어 변이로 Red 를 만들 수 없다(사실로 기록).
- **P2A-10** 1.6 시험 표의 2-A1 열(정의 API) × 게시판 다섯 × 요청자 열(I 포함, R9 행이 있는 고정 데이터)이 독립 판정 함수와 같고, 그 함수가 손으로 쓴 표 셋과 같다. 판정 함수 소스가 `Permission`·`Preset`·DB `role_permissions` 를 읽지 않는다(소스 검사 한 줄). `@BoardScope(BOARD_VIEW)` 를 단 처리기가 있으면 기동이 멈추고, `@BoardScope` 처리기 집합이 시험 표와 같다(대조 시험). 2-A1 뒤 미사용 WARN 집합이 1.5 의 2-A1 집합과 같다. — **결과(2-A1)**: `BoardReadMatrixTest` 표 시험 다섯·「BoardScope_처리기_집합이_시험_표의_경로와_같다」, `GuardCheckTest` 단위 둘, `LauncherTest` 「미사용_권한_WARN_은_정해진_집합이다」(일곱).
- **P2A-11** A-404 에서 게시판을 골라 범위 부여·빼기를 화면으로 한다(컴포넌트 시험). 범위 가능이 아닌 권한을 고르면 게시판 고르기가 없다. A-403 부여 줄에 「(게시판: 이름)」이 글자로 보인다. — **결과(2-A1)**: `RolesPage.test` 새 일곱(계획 여섯 + 재인증 경로 하나).

**2-A2 (PR — 마이그레이션 없음)**: P2A-12 ~ P2A-19

- **P2A-12** (허용 방향, 끝에서 끝) A-305 로 만든 공개 프리셋 게시판은 익명·회원이, 회원전용은 회원이 `GET /api/boards/{slug}` 200 으로 읽는다. 익명은 회원전용이 404 다. — **결과(2-A2)**: `BoardsApiTest` 「P2A_12_만든_공개_게시판은_익명과_회원이_회원전용은_회원만_읽는다」 + `POST_READ` 방문자 칸 변이 Red.
- **P2A-13** 프리셋 셋이 넣는 행이 원문 15 2.4 표와 정확히 같다(역할·키·`board_id`, 다른 행 없음). 프리셋 키가 모두 `scoped()` 다. — **결과(2-A2)**: `BoardsApiTest` 「P2A_13_프리셋_셋이_넣는_행은_원문_표와_정확히_같다」, `PresetTest` 「프리셋_키는_모두_범위_가능이고_합집합은_다섯」.
- **P2A-14** (원문 W2-09) 시험 전용 트리거로 `board_id IS NOT NULL` 인 `role_permissions` INSERT 를 실패시키면 생성은 500 이고 `boards` 행이 없다. operator 역할의 key 를 바꿔 프리셋 행이 모자라도 500·`boards` 0 이다. — **결과(2-A2)**: `BoardsApiTest` 「P2A_14_범위_부여_INSERT_가_실패하면_500_이고_게시판이_없다」·「P2A_14_operator_키가_바뀌어_프리셋_행이_모자라면_500_이고_게시판이_없다」 + 변이 둘(행 수 비교 빼기·프리셋 INSERT 를 트랜잭션 밖으로) Red.
- **P2A-15** 전역 `post.moderate` 가 없는 `board.manage` 보유자(시험 역할)의 생성은 403 「잘못된 요청입니다」, `board.denied` 한 행, 게시판 없음이다. 시드 operator 는 201 이다. — **결과(2-A2)**: `BoardsApiTest` 「P2A_15_전역_post_moderate_가_없는_board_manage_보유자는_403_board_denied_한_행이고_operator_는_201」.
- **P2A-16** 공개 메뉴: `/board/<비공개>` 항목과 그 자식은 익명·회원 응답에 없고 editor 응답에는 있다. 없는 게시판(`/board/nope`)·대문자(`/Board/<비공개>`) 항목도 같은 판정이다. 게시판 링크가 없는 메뉴에서는 기존 「바이트까지 같다」 시험이 그대로 지난다. 질의 수가 메뉴 행 수와 무관하다(익명·로그인 요청자 둘 다). 1.6 시험 표의 메뉴 열이 독립 판정 함수와 같다. — **결과(2-A2)**: `MenusApiTest` 「P2A_16_비공개_게시판_링크와_자식은_익명_회원에게_없고_editor_에게_있으며_없는_게시판과_대문자도_같다」·「P2A_16_게시판_링크가_섞여도_질의는_하나이고_행_수와_무관_익명_로그인_둘_다」, `BoardReadMatrixTest` 「공개_메뉴는_요청자_열_모두에서_판정_함수와_같다」.
- **P2A-17** 슬러그 65자·대문자·`-a`·빈 값 422, 중복 409(동시 생성 둘 중 하나만 201), `admin` 은 201(페이지 예약어를 쓰지 않는다), 모양 `fancy` 422, 쪽당 0·101 422. — **결과(2-A2)**: `BoardsApiTest` 「P2A_17_슬러그_이름_모양_쪽당_프리셋_검사는_422_admin_은_201」·「P2A_17_같은_슬러그를_동시에_만들면_하나만_201_나머지는_409_이고_남는_행이_없다」·「P2A_17_수정은_같은_검사이고_다른_게시판의_슬러그면_409_자기_슬러그는_204」.
- **P2A-18** 삭제: 재인증 창 밖 403(재인증 `type`)이고 아무것도 바뀌지 않는다(`ReauthTargetsTest.state()`), 창 안 204·범위 부여 행 CASCADE·`board.delete` 행. TARGETS 에 있다. — **결과(2-A2)**: `BoardsApiTest` 「P2A_18_창_밖_삭제는_재인증_403_이고_게시판과_부여가_그대로」·「P2A_18_창_안_삭제는_204_범위_부여는_CASCADE_board_delete_한_행_메뉴_행은_그대로」, `ReauthTargetsTest`.
- **P2A-19** A-304 가 부여 없는 게시판을 글자로 표시한다(컴포넌트 시험). 2-A2 뒤 미사용 WARN 집합이 1.5 의 2-A2 집합과 같고, 대조 시험에 공개 메뉴 처리기가 더해진다. — **결과(2-A2)**: `BoardsPage.test` 「P2A_19_부여_없는_게시판은_부여_없음_관리자만_봅니다를_글자로_보인다」, `LauncherTest` 「미사용_권한_WARN_은_정해진_집합이다」(다섯), `BoardReadMatrixTest` 「BoardScope_처리기_집합이_시험_표의_경로와_같다」.

---

## 3. 2-B 글 — `V14__posts.sql`

### 3.1 범위

`posts`(평문 `body`·`is_secret`·`search_vector` 생성 열과 GIN·정렬 인덱스) + `boards.allow_secret`, P-203~P-207, 공개 화면 넷, 쪽 이동과 요청마다 세기, 조회수(모아 쓰기), 비밀글 술어, 쓰기 관문, 편집기 lazy 경계·IME E2E, 빈 글쓴이 이름, A-304 글 수·A-305 `allow_secret`·삭제 확인 건수. 편집기의 사진 단추는 2-E1 전까지 끈다(`canUpload` 거짓).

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
| `GET /api/admin/boards`·`/{id}` | 2-A2 그대로 | — | + `postCount`, `allowSecret` | — |
| `POST /api/admin/boards`·`/{id}` | 2-A2 그대로 | + `allowSecret` | — | — |

### 3.4 규칙

- **목록**: 질의는 게시판·「전체 N건」·쪽 셋으로 글 수와 무관하다. 쪽 질의는 지연 조인 — 안쪽이 부분 인덱스만 읽어 id 를 고르고(`ORDER BY is_pinned DESC, <정렬 키>, id … LIMIT per_page OFFSET …`), 바깥이 `posts`·`users`(표시 이름)를 잇는다(원문 30 「측정한 것」). 고정 글이 맨 앞이다.
- **정렬·쪽은 고쳐 받는다**(오류 아님): `sort` ∈ `latest`(기본)·`views`·`title`, 밖이면 `latest`. `page` 가 정수가 아니거나 1 미만이면 1, 마지막 너머면 마지막 쪽. 쪽 크기는 게시판의 `per_page` 만 쓴다(요청에서 받지 않는다). `lastPage = max(1, ceil(total / per_page))`, 오프셋은 고친 쪽으로 셈한다.
- **「전체 N건」**: 요청마다 술어로 `count(*)`(BQ20). `ponytail:` 50만 건 게시판 183ms(원문 실측) — Phase 끝 측정에서 문제가 되면 비밀글 아닌 발행 글 수만 게시판별로 기억한다.
- **작성**(1.10 순서): 슬러그 질의 하나가 「게시판 읽기 ∧ `canOn(POST_WRITE)`」을 보고 게시판 id·`allow_secret` 을 돌려준다 — 0행이면 404 → 관문 403 → 제목 `SiteName.error(raw, 200)` → `RichText.forSave(bodyHtml)`(Bad 면 422 `errors.body_html`) → 평문 `Jsoup.parse(html).text()` 가 50,000자 넘으면 422, 평문이 비고 `img` 도 없으면 422 「본문을 입력하세요」 → `secret` 이 참인데 `allow_secret` 이 거짓이면 422 `errors.secret` → INSERT(`board_id` 는 슬러그 질의 결과, `author_id` 는 세션).
- **보기**: 질의 하나가 주소 묶음(1.2 — `b.id = p.board_id AND b.slug = ?`) ∧ 게시판 읽기 ∧ 공개 모드 글을 본다. 0행이면 404 다(다른 게시판의 슬러그·옮긴 글의 옛 슬러그 포함).
- **수정·삭제**: `UPDATE|DELETE posts p … WHERE p.id = ? AND p.board_id = <슬러그의 게시판> AND p.author_id = a.uid AND p.status = 'published' AND <게시판 읽기>` — 주소 묶음(1.2)이 같은 WHERE 에 있다. 0행이면 404(남의 글·없는 글·다른 게시판 경로·숨긴 자기 글·읽을 수 없게 된 게시판의 자기 글, S-3). 수정은 `updated_at = now()`. 게시판 `allow_secret` 을 끈 뒤의 수정에서 `secret: true` 는 422, 기존 비밀글은 비밀로 남는다(S-12).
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

- **P2B-1** (NFR-105) 목록 한 쪽의 질의 수가 글 1개와 30개(쪽 20, 고정 글 섞임)에서 같다(`pg_stat_statements`). 익명과 로그인 요청자 둘 다 본다(로그인은 세션 복원 한 번이 더해진 상수, 1.2). — **결과(2-B)**: `PostsApiTest` 「P2B_1_목록_한_쪽의_질의_수는_글_1개와_30개에서_같다_익명과_로그인_둘_다」.
- **P2B-2** `sort=views`·`title` 이 그 순서이고, `sort=created_at;drop` 은 최신순 200 이다. `page=0`·`abc` 는 1쪽, `999999999` 는 마지막 쪽이다. 고정 글이 1쪽 맨 앞이다. — **결과(2-B)**: `PostsApiTest` 「P2B_2_정렬은_허용_목록이고_밖이면_최신순이며_쪽은_고쳐_받는다」·「쪽_꼴_변형은_1쪽_또는_마지막_쪽이고_200」.
- **P2B-3** 작성·수정 본문에 `board_id`·`author_id`·`status`·`is_pinned`·`view_count` 를 넣어도 저장된 행에 반영되지 않는다. — **결과(2-B)**: `PostsApiTest` 「P2B_3_작성과_수정_본문의_board_id_author_id_status_is_pinned_view_count_는_반영되지_않는다」.
- **P2B-4** 남의 글·없는 글·다른 게시판 경로의 글·옮긴 자기 글의 옛 슬러그(`UPDATE posts SET board_id` 로 옮김)·숨긴 자기 글의 수정·삭제가 같은 404 이고 행이 바뀌지 않는다. superuser 도 다른 게시판 경로는 404 다. — **결과(2-B)**: `PostsApiTest` 「P2B_4_남의_글_없는_글_다른_게시판_경로_옮긴_자기_글의_옛_슬러그_숨긴_자기_글_못_읽게_된_게시판의_자기_글의_수정_삭제는_같은_404이고_행이_그대로」.
- **P2B-5** (BQ2 (라)) 1.6 시험 표의 2-B 열(목록·「전체 N건」·단건·`can.write`, 단건의 「다른 슬러그」·옛 슬러그 칸)이 독립 판정 함수와 같다. `allow_secret` 이 거짓인 게시판에 `secret: true` 는 422 다. — **결과(2-B)**: `BoardReadMatrixTest` 「목록은_요청자_열_모두에서_판정_함수와_같다」·「단건은_요청자_열_모두에서_판정_함수와_같고_404_몸은_하나다」·「다른_슬러그로_부른_단건은_모든_칸_404」·「옮긴_글의_옛_슬러그는_모든_칸_404이고_새_슬러그는_판정_함수와_같다」·「정의_API_는_요청자_열_모두에서_판정_함수와_같다」, `PostsApiTest` 「비밀글을_받지_않는_게시판에_secret_true_작성은_422」.
- **P2B-6** 인증 필수 켬 + 미인증 계정의 작성은 403 이고, 끄면 201 이다. 익명은 401 이다. 쓰기 지점이 `Unverified.blocks` 하나를 부른다. — **결과(2-B)**: `PostsApiTest` 「P2B_6_인증_필수_켬_미인증_계정의_작성은_403_끄면_201_인증한_계정은_켬에도_201」·「판정_순서는_404_관문_422이고_못_쓰는_게시판은_미인증_계정에게도_틀린_본문에도_404」·「익명의_작성_수정_삭제는_401」.
- **P2B-7** 조회수: 같은 IP 가 한 시간 안에 같은 글을 두 번 열면 1 만 오르고, 404 인 글은 세지 않는다. 30초 모아 쓰기 뒤 DB 값이 오르고, 빈을 닫으면 남은 셈이 쓰인다. 조회 키로 상한을 채워도 가입은 429 가 아니다(다른 인스턴스). 목록·보기 응답에 `Set-Cookie` 가 없다. — **결과(2-B)**: `PostsApiTest` 「P2B_7_같은_IP_가_같은_글을_두_번_열면_flush_뒤_1_만_오른다」 외 다섯(404 안 셈·`destroy`·다른 인스턴스 등)·「목록과_보기_응답에_Set_Cookie_가_없다」(토큰 쿠키를 받은 뒤 0 — `docs/decisions.md` 「Phase 2-B 구현 결과」 T2-1).
- **P2B-8** 저장된 `body_html` 은 `forSave` 를 지난 것이고 `body` 는 그 평문이다. 평문 50,001자·빈 본문(평문 없음·`img` 없음)·제목 201자·제어 문자 제목은 422 다. — **결과(2-B)**: `PostsApiTest` 「P2B_8_저장된_본문은_forSave_를_지난_것이고_평문은_text_이며_넘치는_값은_422」·「벡터_입력을_저장하면_저장값과_보기_응답이_server_와_같다」.
- **P2B-9** 표시 이름이 빈 글쓴이의 `authorName` 은 `null` 이고 화면은 「이름 없음」이다. 목록·보기·작성 응답 어디에도 이메일이 없다. — **결과(2-B)**: `PostsApiTest` 「P2B_9_표시_이름이_빈_글쓴이와_지워진_글쓴이는_author_name_null_이고_응답에_이메일이_없다」, `BoardListPage.test` 「이름_없는_글쓴이는_이름_없음」.
- **P2B-10** 2-B 뒤 미사용 WARN 집합이 1.5 의 2-B 집합과 같다. — **결과(2-B)**: `LauncherTest` 「미사용_권한_WARN_은_정해진_집합이다」(셋).
- **P2B-11** E2E: 공개 목록·보기에서 받은 JS 에 편집기 표지(`ProseMirror`·`tiptap`)가 없고 쓰기 화면에는 있다. 공개 쓰기 화면에서 한글 IME(ㅎ→하→한)가 그대로 남는다. 세 화면에 CSP 위반이 0건이다. — **결과(2-B)**: `e2e/boards.spec.ts` 「공개 목록·보기 JS 에는 편집기·올리기 표지가 없고 쓰기 화면에는 편집기 표지가 있다」·「공개 쓰기 화면에서 한글 IME 조합(ㅎ→하→한)이 그대로 남는다」, 세 시험의 CSP 감시.
- **P2B-12** E2E: 회원이 키보드만으로 글을 쓰고, 목록 1쪽에서 보고, 지운다. 쪽 이동이 번호·마지막으로 간다. 320px 에서 가로 스크롤이 없다. — **결과(2-B)**: `e2e/boards.spec.ts` 「회원이 키보드만으로 글을 쓰고 목록 1쪽에서 보고 지우며, 쪽 이동은 번호·마지막으로 가고, 320px 에서 가로 스크롤이 없다」, `Pagination.test` 「목록은_줄바꿈된다」.
- **P2B-13** A-304 에 글 수, A-305 삭제 확인에 함께 지워질 글 수가 보이고, 게시판 삭제가 글을 CASCADE 로 지운다. — **결과(2-B)**: `BoardsApiTest` 「P2B_13_목록과_상세의_글_수이고_게시판_삭제는_글을_CASCADE_로_지운다」, `BoardsPage.test`·`BoardEditPage.test`.
- **P2B-14** `MigrationTest`: 부분 인덱스 셋이 `INCLUDE (is_secret, author_id)` 를 갖고, `to_tsquery('simple','게시판:*')` 가 「게시판을 …」 글을 찾는다(원문 실측 재확인). — **결과(2-B)**: `MigrationTest` 「P2B_14_공개_목록_부분_인덱스_셋은_INCLUDE_를_갖고_게시판_접두_질의가_조사_붙은_글을_찾는다」.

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
- 원문 19 P-205 「조용히 버린다」와 다르다(BQ18 (가), 원문끼리 어긋남). 2-G 의 회원 항목은 원문 19 A-406 대로 모르는 키를 버린다(8.4 — `merge` 에 갈래를 더한다). 원문 A-406 의 이유(「거부하면 폼에 무엇이 더 실렸느냐로 정상 요청이 422 가 된다」 — 예: 쓰기 폼을 연 사이 관리자가 필드를 지운다)는 글에도 그대로 있다. 글은 BQ18 그대로 두고 비대칭을 15절에 적는다.

### 4.5 화면

A-306 `/admin/boards/:id/fields`(`BoardFieldsPage.tsx`, A-305 에서 링크): 필드 목록(순서), 추가·고치기·지우기. 지우기 확인 문구는 「이미 쓴 글의 값은 남고 화면에만 보이지 않습니다」. 타입을 바꾸면 저장 전 경고.

### 4.6 완료 기준

- **P2C-1** (원문 80 기준 ①) E2E: A-305 로 게시판을 만들고 A-306 에서 필수 `select` 필드(목록 표시)를 더하면, 코드 수정 없이 P-205 폼·P-203 목록 열·P-204 보기에 나온다. — **결과(2-C)**: `e2e/fields.spec.ts` 「관리자가 A-306 에서 필수 고르기 필드를 더하면 코드 수정 없이 쓰기 폼·목록·보기에 나오고, 320px 에서 가로 스크롤이 없다」(`PostEditPage` 에서 동적 폼을 빼는 변이로 Red).
- **P2C-2** 모르는 키는 422 `errors.custom_fields.<key>`, 키 꼴이 아닌 키는 `errors.custom_fields` 다. 숫자 자리의 `"1"`, 선택지 밖 값, `2026-02-30`, `javascript:alert(1)`, `multiselect` 중복·선택지 밖도 422 다. — **결과(2-C)**: `PostsApiTest` 「P2C_2_모르는_키는_custom_fields_점_키이고_꼴이_아닌_키는_custom_fields_이며_형_위반은_422」, `CustomFieldsTest` 「P2C_10_…」 표·「모르는_키는_그_키로_꼴이_아닌_키는_custom_fields_로」.
- **P2C-3** 필수 필드가 없거나 빈 문자열·빈 배열·`false` 면 422, 수정에서 그 키를 보내지 않았는데 기존 값이 있으면 204 다. — **결과(2-C)**: `PostsApiTest` 「P2C_3_필수가_없거나_빈_문자열_빈_배열_false_면_422_수정에서_보내지_않으면_기존_값으로_204」, `CustomFieldsTest` 「필수는_병합_결과로_본다」.
- **P2C-4** 예약 키 422, 같은 키 409(동시 둘 중 하나), 선택형에 선택지 없음·선택형 아닌데 선택지·51개·101자 선택지 422 다. — **결과(2-C)**: `BoardFieldsApiTest` 「P2C_4_예약_키_키_꼴_타입_라벨_선택지_순서_검사는_422_이고_행이_없다」·「P2C_4_같은_키를_동시에_만들면_하나만_201_나머지는_409」.
- **P2C-5** 필드를 지워도 기존 글의 JSONB 값이 남고, 수정 폼이 그 키를 보내지 않아도 남는다. 보기 응답에는 지운 필드가 없다. — **결과(2-C)**: `PostsApiTest` 「P2C_5_필드를_지워도_값이_남고_수정이_그_키를_보내지_않아도_남는다」·「P2C_5_보기의_custom_fields_는_지금_정의된_키만」, `CustomFieldsTest` 「지운_필드의_옛_값은_남고_existing_은_바뀌지_않는다」.
- **P2C-6** 타입 변경은 204 이고 `board.field_update` 요약이 `<key> type_changed` 다. 정의 변경 셋이 작업 로그에 남고 값은 남지 않는다. — **결과(2-C)**: `BoardFieldsApiTest` 「P2C_6_타입_변경은_204_이고_요약이_key_type_changed_이며_정의_변경_셋이_남고_값은_남지_않는다」.
- **P2C-7** 병합 결과 16,385바이트는 422 다(DB 오류 500 이 아니다). — **결과(2-C)**: `PostsApiTest` 「P2C_7_병합_결과_16385바이트는_422_이고_16384바이트는_201」·「압축_JSON_으로는_이하지만_PG_텍스트로는_넘는_값도_422」(총량은 PG 가 잰 jsonb 텍스트 — 13절).
- **P2C-8** (NFR-105) 목록 열 둘을 더해도 질의 수가 P2B-1 과 같다. — **결과(2-C)**: `PostsApiTest` 「P2C_8_목록_열_둘을_더해도_질의_수가_같고_board_fields_문장은_하나다_익명과_로그인_둘_다」.
- **P2C-9** 컴포넌트 시험: 값 `<img src=x onerror=alert(1)>` 가 목록·보기에 글자로 보이고, `url` 값 `javascript:x` 는 링크가 아니다. — **결과(2-C)**: `CustomFieldValue.test` 「P2C_9_값은_글자로만_그리고_url_은_linkHref_를_지난_것만_링크」, `BoardListPage.test` 「P2C_9_목록_표시_필드는_제목_아래_라벨_값이고_글자로_그린다」, `PostView.test` 「P2C_9_지금_필드의_값을_정의_순서로_dl_에_글자로」.
- **P2C-10** `CustomFields.merge` 단위 시험이 타입 8종 × (맞음·틀림·없음·null)을 표로 돈다. — **결과(2-C)**: `CustomFieldsTest` 「P2C_10_타입_여덟_곱하기_맞음_틀림_없음_null」.

---

## 5. 2-D 댓글 — `V16__comments.sql`

### 5.1 범위

`comments` + `boards.allow_comments`, P-208~P-210(수정은 인라인), 답글 한 단계, 툼스톤, 목록의 댓글 수, A-308(삭제·수정 — 수정은 검토 반영 13 으로 되살렸다, 원문 19 A-308), 게시판 응답 `can.comment`.

### 5.2 데이터

`comments` 는 원문 30-data-model.md 「comments」 그대로다(`post_id` CASCADE, `parent_id` **NO ACTION**, `author_id` SET NULL, CHECK 둘, 인덱스 셋). 본문 상한 CHECK `length(body) <= 2000` 을 더한다(원문 3-2). `ALTER TABLE boards ADD COLUMN allow_comments boolean NOT NULL DEFAULT true`.

### 5.3 API

| 메서드·경로 | 표시 | 요청 | 응답 | 오류 |
|---|---|---|---|---|
| `GET /api/boards/{slug}/posts/{id}/comments` | `@PublicApi @BoardScope(POST_READ, POST_READ_SECRET)` | — | 200 `{items:[{id, parentId, authorName, body, createdAt, updatedAt, deleted, can:{edit}}]}` | 404 |
| `POST /api/boards/{slug}/posts/{id}/comments` | `@SignedIn @BoardScope(POST_READ, POST_READ_SECRET, COMMENT_WRITE)` | `{body, parentId?}` | 201 `{id}` | 401·403·404·409·422 |
| `POST /api/comments/{id}` | `@SignedIn @BoardScope(POST_READ, POST_READ_SECRET)` | `{body}` | 204 | 401·404·422 |
| `POST /api/comments/{id}/delete` | 같음 | — | 204 | 401·404 |
| `GET /api/admin/comments?board=&before=` | `@RequiresPermission(ADMIN_ACCESS) @BoardScope(COMMENT_MODERATE, POST_READ_SECRET)` | — | 200 `{boards:[{id, name}], items:[{id, postId, postTitle, authorName, body, createdAt, deleted}], next}` 100행. `boards` 는 요청자가 조정할 수 있는 게시판만 | 400(`board` 가 UUID 아님)·401·403 |
| `POST /api/admin/comments/delete` | `@RequiresPermission(ADMIN_ACCESS) @BoardScope(COMMENT_MODERATE, POST_READ_SECRET, POST_READ)` | `{ids: uuid[1..100]}` | 204 | 403·404·422 |
| `POST /api/admin/comments/{id}` | 같음(삭제와) | `{body}` | 204 | 403·404·409·422 |
| 게시판 정의·목록 | 정의의 `@BoardScope` 에 `COMMENT_WRITE` 를 더한다 | — | + `allowComments`·`can.comment`, 목록 항목 + `commentCount` | — |
| A-305 | 그대로 | + `allowComments` | — | — |

**결과(2-D)** — `@BoardScope` 값은 처리기 질의가 `canOn` 으로 보는 키 전부다(1.5 규칙). 작성은 읽기 술어(`READABLE`)를 지나므로 `POST_READ`·`POST_READ_SECRET` 를, A-308 동작은 ⓑ/ⓒ 를 가르려고 공개 모드 술어를 보므로 `POST_READ` 를 더했다. 판정은 바뀌지 않는다(기동 점검의 셈과 `BoardReadMatrixTest` 클래스 대조). 2-D 앞 이 표의 값은 `(COMMENT_WRITE)`·`(COMMENT_MODERATE, POST_READ_SECRET)` 였다.

### 5.4 규칙

- **목록**: 부모 글이 주소 묶음(1.2) ∧ 공개 모드로 보일 때만, 한 질의로 그 글의 댓글 전부(최상위는 작성 순, 답글은 부모 아래 작성 순). 쪽을 나누지 않는다(원문 30 「P-204 가 한 화면에 전부」, `ponytail:` 댓글 수천이면 나눈다). 툼스톤은 `deleted: true`·`body: ""`·`authorName: null`.
- **작성**(1.10 순서): 부모 글이 주소 묶음 ∧ 공개 모드 ∧ `canOn(COMMENT_WRITE, 글의 게시판)`(아니면 404) → 관문 403 → **글의 게시판**의 `allow_comments` 가 거짓이면 409 「댓글을 받지 않는 게시판입니다」 → 본문: 앞뒤 공백 떼고 1~2,000자, 공백만 422, NUL 등 줄바꿈·탭 밖의 제어 문자 422 → `parentId` 가 있으면 같은 글의 **최상위·툼스톤 아닌** 댓글이어야 한다(아니면 422 `errors.parent_id` 「답글을 달 수 없는 댓글입니다」 — 다른 글·없음·2단계·툼스톤을 구분하지 않는다). 확인과 넣기는 한 문장이다(`INSERT … SELECT … WHERE EXISTS(부모 조건)`, 0행이면 422). 그 문장이 FK 위반(`23503` — 부모가 그 사이 지워졌다, 아래 A-308 잠금)이면 같은 422 다(500 이 아니다).
- **수정·삭제(본인)**: `WHERE c.id = ? AND c.author_id = a.uid AND c.deleted_at IS NULL AND <부모 글 공개 모드>` — 0행이면 404. 수정은 `body`·`updated_at` 만 바꾼다.
- **본인 삭제(P-210)**: `DELETE` 를 먼저 하고, FK 위반(SQLState `23503` — 자식이 있다)이면 `UPDATE … SET deleted_at = now(), body = ''`. 확인과 지우기 사이에 답글이 생겨도 500 이 아니라 툼스톤이다. 댓글 하나라 트랜잭션 밖 문장 둘(자동 커밋)이다(9절 S-15).
- **`allow_comments` 끔**: 작성만 막는다. 기존 댓글은 보인다(S-14). `can.comment` = 로그인 ∧ `canOn(COMMENT_WRITE)` ∧ `allow_comments`(모두 글의 게시판).
- **댓글 수**: 목록 쪽 질의에 `(SELECT count(*) FROM comments c WHERE c.post_id = p.id AND c.deleted_at IS NULL)` — 질의 수는 그대로다.
- **A-308 공통**: 처리기 첫 줄이 `anyBoard` 의 `comment.moderate` 를 본다(1.5). 대상 판정은 1.7 의 셋(ⓐ 처리 · ⓑ 보이는 대상의 범위 밖 403 + `comment.denied` · ⓒ 보이지 않는 대상 404 + `comment.denied`, 없음 404)이고, 대상 댓글의 「보인다」는 부모 글로 판정한다.
- **A-308 목록**: 조정 모드(`COMMENT_MODERATE`) — 숨긴 글의 댓글은 보이고 비밀글의 댓글은 `post.read_secret` 이 있어야 보인다. 최신순 100행, `before` 는 (created_at, id) 커서(관리 목록 관례 「이전·다음」). **`boards` 칸은 요청자가 조정할 수 있는 게시판만**(`canOn(COMMENT_MODERATE, b.id)`, 이름 순)이다 — 아니면 `board.view` 없는 범위 조정자에게 비공개 게시판 이름이 샌다(검토 반영 5). `board` 를 주지 않으면 조정 가능한 모든 게시판. **`?board=` 가 없는 게시판이거나 조정할 수 없는 게시판이면 같은 응답 — 200, `boards` 는 그대로, `items: []`, `next: null`**(S-30). UUID 꼴이 아니면 기존 관례대로 400 이다(`ApiErrors` 는 경로 변수만 404 로 바꾼다 — 확인).
- **A-308 수정**(검토 반영 13, 원문 19 A-308 「동작 = 수정·삭제」): 한 댓글씩. 1.7 판정 → 툼스톤이면 409 「삭제된 댓글은 고칠 수 없습니다」 → 본문 규칙은 작성과 같다(422). `body`·`updated_at` 만 바꾸고 작성자는 그대로다. 성공은 작업 로그에 남기지 않는다(1.8, 원문 15 7절). 수정 이력을 남기지 않는다(원문에 요구사항 없음).
- **A-308 일괄 삭제**(검토 반영 4): ids 전부가 ⓐ 여야 하고 하나라도 걸리면 아무것도 지우지 않는다(1.7). 「DELETE 먼저, FK 위반이면 툼스톤」은 여기서 쓸 수 없다 — 트랜잭션 안의 오류는 트랜잭션 전체를 중단시킨다. 그래서 TransactionTemplate 하나에서:
  1. `SELECT c.id, c.parent_id, … FROM comments c JOIN posts p … WHERE c.id = ANY(?) ORDER BY c.id FOR UPDATE OF c` 로 대상 댓글 행만 잠그고(`OF c` — 글 행은 잠그지 않는다, 조회수 모아 쓰기를 막지 않게), 같은 결과로 1.7 판정을 한다. 걸리면 롤백한다.
  2. 답글(`parent_id IS NOT NULL`)을 `DELETE` — 답글에는 자식이 없다(한 단계).
  3. 최상위 중 `NOT EXISTS (SELECT 1 FROM comments k WHERE k.parent_id = c.id)` 는 `DELETE`, 자식이 있으면 `UPDATE … SET deleted_at = now(), body = '' WHERE deleted_at IS NULL`(원문 규칙 — 툼스톤). 같은 요청에 부모와 그 답글 전부가 있으면 2 가 답글을 먼저 지우므로 부모는 행 삭제다(S-33).
  4. 커밋 뒤 지운 댓글마다 `comment.delete`.
  - 2·3 은 1 과 다른 문장이라 READ COMMITTED 의 새 스냅숏으로 본다 — 1 이 잠금을 기다리는 동안 커밋된 답글까지 본다. 같은 문장(잠그는 SELECT 의 부분 질의)에서 `EXISTS` 를 보면 그 답글을 놓칠 수 있다.
  - **답글과의 경쟁**(PostgreSQL 문서 13.3.2 「Row-Level Locks」·13.2.1 확인 — `FOR UPDATE` 는 다른 트랜잭션의 `SELECT FOR KEY SHARE` 를 막고, 이미 그것을 한 트랜잭션은 끝날 때까지 기다린다. `FOR KEY SHARE` 는 `DELETE` 를 막는다. Read Committed 는 문장마다 새 스냅숏이다): 답글 INSERT 의 FK 검사는 부모 행에 `FOR KEY SHARE` 를 잡는다(**추정** — 문서의 이 절은 모드만 적고 FK 검사가 어느 모드를 잡는지는 적지 않는다. 구현 때 `pg_locks` 로 확인한다 — **결과(2-D)**: 사실이다. 아래 13절). 그러면 ⓐ 1 뒤에 온 답글 INSERT 는 A-308 커밋까지 기다린다. 부모가 지워졌으면 FK 위반 → 422 `errors.parent_id`, 툼스톤이 됐으면 답글이 툼스톤 아래 생긴다(한계 — 「툼스톤에는 답글 없음」 확인을 지난 뒤의 경쟁이고, 화면은 자식 있는 툼스톤과 같다). ⓑ 1 전에 FK 검사를 마친 답글이 있으면 1 이 그 커밋을 기다리고, 3 이 그 답글을 자식으로 본다(툼스톤).
  - **교착**: 1 은 id 순으로 잠가 A-308 끼리는 고리가 생기지 않는다(문서 13.3.4 「같은 순서로 잠근다」). 답글 INSERT 는 한 문장으로 글 행과 부모 행만 잡는다. 교착 경로는 둘이다 — ① 글 삭제(P-207·A-307)의 CASCADE 가 그 글의 댓글을 id 순이 아닌 순서로 잠그면서 같은 댓글들을 A-308 이 잡고 있을 때 ② 본인 댓글 삭제(`DELETE_OWN`)가 부모 행을 지우며 `comments_parent_fk`(NO ACTION) 검사로 답글을 기다리는 동안, A-308 `LOCK` 이 id 순으로 답글을 먼저 잡고 부모를 기다릴 때(답글 id < 부모 id). PostgreSQL 이 한쪽을 `40P01` 로 끊는다. 앞에 `40P01` 처리기가 없어 끊긴 요청은 500 이고 재시도하지 않는다. 롤백되므로 데이터는 일관된다. `ponytail:` 재시도하지 않는다(저장소 관례) — 같은 글·같은 댓글에 관리 동작과 삭제가 겹치는 드문 경우이고, 다시 누르면 된다. 잦아지면 글 삭제도 그 글의 댓글을 id 순으로 먼저 잠근다. **결과(2-D 최종 검토 M-1)**: ②는 검토자가 재현했다. 2-D 까지 이 문장은 「남는 길은 하나다」(①만)였다.
- **표시**: 본문은 텍스트 노드로만, 줄바꿈은 CSS `white-space: pre-wrap`. `dangerouslySetInnerHTML` 없음.

### 5.5 화면

P-204 아래 `Comments.tsx`: 목록, 최상위 댓글마다 「답글」, 자기 댓글은 「수정」(그 자리에서 글상자로)·「삭제」(확인). `can.comment` 가 거짓이면 폼 대신 안내 한 줄(로그인 안 함이면 로그인 링크). A-308 `/admin/comments`(`CommentsModPage.tsx`, 메뉴 「댓글 관리」, `comment.moderate`): 게시판 고르기(응답의 `boards`), 고르기 칸 + 「선택 삭제」, 댓글마다 「수정」(그 자리에서 글상자로, 툼스톤에는 없다), 이전·다음.

### 5.6 완료 기준

- **P2D-1** `parentId` 가 다른 글의 댓글·답글(2단계)·툼스톤·없는 id 면 같은 422 `errors.parent_id` 다. — **결과(2-D)**: `CommentsApiTest` 「P2D_1_parent_id_가_다른_글의_댓글_답글_툼스톤_없는_id_면_같은_422」·「확인_뒤_부모가_지워지면_작성은_같은_422」.
- **P2D-2** 자식 있는 댓글의 본인 삭제는 툼스톤(`body=''`, `deleted_at`), 자식 없는 댓글은 행 삭제다. `DELETE` 직전에 답글을 끼워 넣은 경쟁(시험 전용 `BEFORE DELETE` 트리거가 답글을 넣어 바깥 `DELETE` 가 `comments_parent_fk` 의 23503 을 낸다 — 2-D 에서 「처리 함수 직접 호출」을 바꿈. DELETE 먼저인 구현에는 확인과 지우기 사이에 끼울 틈이 없다)도 툼스톤으로 끝난다. 글을 지우면 부모·자식 댓글이 한 문장에서 사라진다(`MigrationTest`, 원문 실측 2026-08-03 재확인). — **결과(2-D)**: `CommentsApiTest` 「P2D_2_자식_있는_댓글의_본인_삭제는_툼스톤_자식_없으면_행_삭제」·「P2D_2_DELETE_직전에_끼운_답글도_500_이_아니라_툼스톤」, `MigrationTest` 「P2D_2_자식_있는_댓글의_DELETE_는_23503_이고_글_DELETE_는_부모와_자식을_한_문장에서_지운다」.
- **P2D-3** C(비공개 게시판 범위 조정)가 A-308 로 공개 게시판의 (발행 글) 댓글을 지우면 403 + `comment.denied` 이고, ids 에 범위 안·밖이 섞이면 아무것도 지워지지 않는다. 범위 안은 204 + `comment.delete` 다. C 가 비공개 게시판 비밀글의 댓글·공개 게시판 숨긴 글의 댓글·부여 없는 게시판의 댓글을 지우거나 고치면 없는 댓글과 같은 404 이고 `comment.denied` 행이 남는다. 없는 id 는 404 이고 행이 없다. 404 대상과 403 대상이 섞이면 404 다. — **결과(2-D)**: `CommentsModApiTest` 「P2D_3_C_가_공개_게시판_발행_글의_댓글을_지우면_403_comment_denied_이고_섞이면_아무것도_지워지지_않는다」·「P2D_3_보이지_않는_대상은_없는_댓글과_같은_404_이고_denied_가_남으며_없는_id_는_행이_없다」, `BoardReadMatrixTest` 「A308_삭제_수정의_거절_칸은_판정_함수와_같고_데이터가_그대로다」.
- **P2D-4** 컴포넌트 시험: 본문 `<script>alert(1)</script>` 가 글자로 보인다. `features/boards` 에 `dangerouslySetInnerHTML` 이 없다. — **결과(2-D)**: `Comments.test` 「P2D_4_본문과_이름의_script_는_글자로_보인다」, `tests/html-sinks.test.sh`(예외 표에 댓글 없음).
- **P2D-5** `allow_comments` 끔: 작성 409, `can.comment` 거짓, 기존 댓글 목록 200. 미인증 계정이면 409 가 아니라 관문 403 이다(1.10 순서). — **결과(2-D)**: `PostsApiTest` 「P2D_5_allow_comments_끔이면_정의의_allow_comments_와_can_comment_가_거짓이고_로그인한_쓸_수_있는_회원도_거짓」, `CommentsApiTest` 「P2D_5_allow_comments_끔은_작성_409_이고_미인증은_409_가_아니라_관문_403」·「P2D_5_allow_comments_를_꺼도_기존_댓글_목록은_200」.
- **P2D-6** 미인증 작성 403, 익명 401, 2,001자·공백만·NUL 422. — **결과(2-D)**: `CommentsApiTest` 「P2D_6_미인증_작성_403_익명_401_2001자_공백만_NUL_422」.
- **P2D-7** 남의 댓글 수정·삭제, 숨긴 글·읽을 수 없게 된 게시판의 자기 댓글 수정은 404 이고 행이 그대로다. 글의 게시판이 아닌 슬러그·옮긴 글의 옛 슬러그로 보낸 댓글 작성은 404 이고 행이 생기지 않는다. — **결과(2-D)**: `CommentsApiTest` 「P2D_7_남의_댓글_숨긴_글_못_읽게_된_게시판의_자기_댓글_수정_삭제는_404이고_행이_그대로」·「P2D_7_다른_슬러그_옮긴_글의_옛_슬러그로_보낸_작성은_404이고_행이_없다」.
- **P2D-8** (NFR-105) 댓글 수 열을 더해도 목록 질의 수가 P2B-1 과 같고, 댓글 목록은 댓글 수와 무관하게 한 질의다(익명·로그인 요청자 둘 다). — **결과(2-D)**: `PostsApiTest` 「P2D_8_댓글_수_열을_더해도_목록_질의_수가_같고_댓글_목록은_댓글_수와_무관하게_한_문장이다_익명과_로그인_둘_다」.
- **P2D-9** 1.6 시험 표의 댓글 목록(「다른 슬러그」 칸 포함)·A-308 목록·A-308 삭제·수정의 거절 칸이 독립 판정 함수와 같다(A-308 은 숨김·비밀 칸 따로). — **결과(2-D)**: `BoardReadMatrixTest` 「댓글_목록은_요청자_열_모두에서_판정_함수와_같고_404_몸은_글과_같다」·「다른_슬러그로_부른_댓글_목록은_모든_칸_404」·「A308_목록은_요청자_열_모두에서_판정_함수와_같다」·「A308_삭제_수정의_거절_칸은_판정_함수와_같고_데이터가_그대로다」.
- **P2D-10** 2-D 뒤 미사용 WARN 집합이 {`post.moderate`} 다. — **결과(2-D)**: `LauncherTest`(WARN 집합 {`post.moderate`}).
- **P2D-11** E2E: 키보드만으로 댓글·답글을 쓰고, 인라인 수정 뒤 초점이 그 댓글로 돌아오고, 지우면 툼스톤 문구가 보인다. — **결과(2-D)**: `e2e/comments.spec.ts` 「회원이 키보드만으로 댓글과 답글을 쓰고, 답글을 고치면 초점이 그 댓글로 돌아오며, 답글 달린 댓글을 지우면 삭제된 댓글입니다가 보이고, 320px 에서 가로 스크롤이 없다」(`PostView` 에서 `<Comments>` 를 빼는 변이로 Red), `Comments.test` 「인라인_수정_저장_뒤_초점이_그_댓글로_돌아오고_취소도_같다」·「답글은_그_자리_폼이고_parent_id_를_보낸다」.
- **P2D-12** A-308 수정: C 가 비공개 게시판 댓글의 본문을 고치면 204 이고 작성자·`created_at` 은 그대로, 작업 로그에 성공 행이 없다. 툼스톤 409, 2,001자·공백만 422. NOT_TARGETS 에 있다. — **결과(2-D)**: `CommentsModApiTest` 「P2D_12_C_의_수정은_204_이고_작성자_created_at_그대로_성공_행이_없다」, `ReauthTargetsTest`(`NOT_TARGETS`).
- **P2D-13** A-308 일괄 삭제: 자식 있는 최상위는 툼스톤, 자식 없는 최상위와 답글은 행 삭제, 같은 요청에 부모와 그 답글 전부가 있으면 부모도 행 삭제다. 두 연결로 재현한 경쟁 — A-308 이 1단계 잠금을 잡은 동안 그 부모에 답글을 넣으면 답글 요청이 커밋까지 기다리고, 부모가 지워졌으면 422 `errors.parent_id`(500 이 아니다), 툼스톤이 됐으면 201 이다. 대상 하나가 거절이면 아무 행도 바뀌지 않는다. — **결과(2-D)**: `CommentsModApiTest` 「P2D_13_자식_있는_최상위는_툼스톤_자식_없는_최상위와_답글은_행_삭제_부모와_답글_전부면_부모도_행_삭제」, `CommentLockTest` 「A308_이_잠근_부모에_보낸_답글은_커밋까지_기다리고_부모가_지워지면_422_툼스톤이면_201」·「먼저_FK_검사를_마친_답글이_있으면_A308_삭제가_그_커밋을_기다리고_부모는_툼스톤」.
- **P2D-14** (검토 반영 5) A-308 목록의 `boards` 가 C 에게는 비공개 게시판 하나, E 에게는 모든 게시판이다. C 의 `?board=<공개 게시판>`·`?board=<없는 UUID>` 는 같은 200 빈 목록이고, `?board=abc` 는 400 이다. — **결과(2-D)**: `CommentsModApiTest` 「P2D_14_boards_는_C_에게_비공개_하나_E_에게_모든_게시판이고_조정할_수_없는_board_와_없는_board_는_같은_200_빈_목록_abc_는_400」.

---

## 6. 2-E 회원 사진·갤러리(2-E1)와 첨부(2-E2) — `V17__gallery.sql`·`V18__attachments.sql`

### 6.1 범위

PR 둘로 나눈다(0.3).

- **2-E1** — `V17__gallery.sql`(`boards.list_style`, `media.thumb_mime`, `posts.cover_media_id`), P-214 회원 사진, 사진 처리 자리 공유(`PhotoStore`), 480px 썸네일(A-310 포함)·갤러리 카드, 올리기 계정 한도, 사진 경로의 요청 크기 예외, `RichEditor` 올리기 prop.
- **2-E2** — **첫 Task 는 BQ23 라이브러리 확인이다**(6.4). `V18__attachments.sql`(`attachments` + `boards.allow_attachments`), 첨부 올리기(글 경로·한 파일씩), P-211(부모 글 재검사), 자기 첨부 지우기, A-309, 글·게시판 삭제 때 파일 실물 삭제, 첨부 경로의 요청 크기 예외, 올리기 한도에 첨부를 더한다.

### 6.2 데이터

2-E1 `V17__gallery.sql`:

```sql
ALTER TABLE boards ADD COLUMN list_style text NOT NULL DEFAULT 'list' CHECK (list_style IN ('list', 'gallery'));
ALTER TABLE media  ADD COLUMN thumb_mime text CHECK (thumb_mime IN ('image/jpeg', 'image/png'));   -- NULL = 썸네일 없음(옛 사진)
ALTER TABLE posts  ADD COLUMN cover_media_id uuid REFERENCES media(id) ON DELETE SET NULL;
CREATE INDEX posts_cover_media_id_idx ON posts (cover_media_id) WHERE cover_media_id IS NOT NULL;
```

2-E2 `V18__attachments.sql`:

```sql
ALTER TABLE boards ADD COLUMN allow_attachments boolean NOT NULL DEFAULT false;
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
- `mime_type` 은 6.4 대조표가 확장자마다 정한 저장 MIME 한 값이다 — 브라우저가 선언한 값을 저장하지 않는다(`application/x-zip-compressed` 같은 값을 내려받기 응답에 되돌리지 않는다).

### 6.3 API

| PR | 메서드·경로 | 표시 | 요청 | 응답 | 오류 |
|---|---|---|---|---|---|
| 2-E1 | `POST /api/boards/{slug}/media` | `@SignedIn @BoardScope(POST_WRITE)` | 본문 = 사진 바이트(`image/jpeg`·`image/png`) | 201 `{id, url}` | 401·403·404·413·415·422·429·503 |
| 2-E1 | `GET /api/media/{id}/thumb` | `@PublicApi` | — | 200 썸네일 | 404(없음·`thumb_mime` NULL) |
| 2-E1 | 목록 | 그대로 | — | 갤러리면 + `cover`(썸네일 주소 또는 null) | — |
| 2-E1 | 게시판 정의·A-305 | 그대로 | + `listStyle` | — | — |
| 2-E2 | `POST /api/boards/{slug}/posts/{id}/attachments` | `@SignedIn @BoardScope(POST_WRITE)` | 본문 = 파일 바이트, `Content-Type` = 선언 MIME, `X-File-Name` = 퍼센트 인코딩 UTF-8 원본 이름 | 201 `{id, name, size}` | 401·403·404·409·413·422·429·503 |
| 2-E2 | `GET /api/attachments/{id}` | `@PublicApi @BoardScope(POST_READ, POST_READ_SECRET)` | — | 200 파일 | 404 |
| 2-E2 | `POST /api/attachments/{id}/delete` | `@SignedIn @BoardScope(POST_READ, POST_READ_SECRET)` | — | 204 | 401·404 |
| 2-E2 | `GET /api/admin/attachments?board=&before=` | `@RequiresPermission(ADMIN_ACCESS) @BoardScope(POST_MODERATE, POST_READ_SECRET)` | — | 200 `{boards, items:[{id, postId, postTitle, name, size, createdAt}], next}` 200행. `boards` 는 요청자가 조정할 수 있는 게시판만 | 400·401·403 |
| 2-E2 | `POST /api/admin/attachments/{id}/delete` | 같음 | — | 204 | 403·404 |
| 2-E2 | 글 보기 | 그대로 | — | + `attachments:[{id, name, size}]` | — |
| 2-E2 | 목록 | 그대로 | — | + `hasAttachments` | — |
| 2-E2 | 게시판 정의·A-305 | 그대로 | + `allowAttachments` | — | — |

**결과(2-E1)** — P-214 의 표시는 `@SignedIn @BoardScope({POST_READ, POST_WRITE})` 다(1.5 규칙 — 처리기가 글 작성의 `WRITABLE` 술어 `canOn(POST_READ) ∧ canOn(POST_WRITE)` 를 그대로 쓴다). 오류에 408(사진 본문 읽기 시한 — 6.5 결과)이 더해졌고 A-310 에도 408 이 있다. 목록 항목의 `cover` 는 `list_style` 과 무관하게 늘 있다(표지에 썸네일이 있으면 `/api/media/<id>/thumb`, 아니면 null) — 게시판마다 응답 모양이 갈리지 않고, 화면이 갤러리일 때만 쓴다. JSON 칸 이름은 `list_style`(snake_case)이다.

**결과(2-E2)** — 표시 값은 1.5 규칙(처리기 질의가 `canOn` 으로 보는 키 전부)대로 고쳤다. 첨부 올리기는 `@SignedIn @BoardScope({POST_READ, POST_READ_SECRET, POST_WRITE})`(② 질의가 `bd` 의 읽기 술어와 `canOn(POST_WRITE)` 를 본다), A-309 삭제는 `@RequiresPermission(ADMIN_ACCESS) @BoardScope({POST_MODERATE, POST_READ_SECRET, POST_READ})`(ⓑ·ⓒ 를 가르려고 공개 모드 술어를 본다 — A-308 과 같다). 올리기 오류에 408(본문 읽기 시한 — 6.5 결과)이 더해졌다. 올리기의 404 몸은 「글을 찾을 수 없습니다」(댓글 작성과 같은 몸), 첨부 id 경로의 404 몸은 「첨부를 찾을 수 없습니다」 하나다. JSON 칸은 snake_case(`allow_attachments`·`has_attachments`·`post_id`·`post_title`·`created_at`)이고, A-309 목록의 응답 스키마 이름은 `AttachmentModList`·`AttachmentModItem`(A-308 의 `ModList`·`ModItem` 과 겹치지 않게)이다.

### 6.4 첫 Task(2-E2) — 형식 판별 라이브러리(BQ23)와 선언 MIME 대조표

후보 Apache Tika core(판별만, 파서 모듈 없음). 확인할 넷: OSV 취약점(그 판), 최근 GA 릴리스(유지 상태), jar 크기, 간접 의존성(트리). 판은 context7·Maven Central 로 확인해 `pom.xml` 에 정확히 적는다. **하나라도 실패하면 이 PR 을 멈추고 사용자 확인으로 올린다** — 대안 (나) 시그니처 직접 대조는 CLAUDE.md 「업로드 검증을 직접 만들지 않는다」에, (다) 이미지로 좁히기는 원문 허용 목록에 닿는다.

같은 Task 의 둘째 산출물(검토 반영 10)은 **확장자 9개 × (라이브러리 판별 결과, 브라우저 선언 MIME, 저장 MIME) 대조표**다.
- 라이브러리 판별은 **파일 이름 힌트 없이** 내용만으로 한다(Tika 는 이름을 주면 확장자로 판별을 돕는다 — 그러면 내용 검사가 확장자 검사로 무너진다). 그래서 `.txt`·`.csv` 는 판별이 같은 값(평문)일 수 있다(원문 `allowedUploads` 도 둘 다 `text/plain`).
- 브라우저 선언은 브라우저·OS 마다 다르다 — 예: 윈도 브라우저는 csv 를 `application/vnd.ms-excel`, zip 을 `application/x-zip-compressed` 로 낸다(**추정** — 이 Task 가 출처로 확인한다), 확장자를 모르는 OS 에서는 `File.type` 이 빈 문자열이다(그때 프런트가 보낼 값도 표가 정한다).
- 6.5 ⑨ 의 선언 MIME 검사는 「확장자의 MIME 과 같다」가 아니라 **「표가 그 확장자에 받아들이는 선언 집합 안에 있다」**다. 저장 MIME 은 확장자마다 한 값이다.
- 결과(넷과 대조표)는 `docs/decisions.md` 에 남긴다.
- 원문은 선언 MIME 을 보지 않는다(원문 60 「클라이언트가 보낸 `Content-Type` 을 믿지 않는다」, 원문 코드 `content/upload.go` — 확장자와 내용 판별만 대조한다). 선언 검사는 결정 BQ23 이 더한 것이다. 대조표가 선언 집합을 정하지 못할 만큼 흩어지면 그 사실을 decisions 에 적고 주 세션에 올린다.

**결과(2-E2)** — `docs/decisions.md` 「Phase 2-E2 첫 Task — BQ23 판별 라이브러리와 선언 MIME 대조표」. `tika-core` 3.3.1 이 넷을 통과했다. 처음 실행은 조건 (나)로 멈췄다(CP949 텍스트가 크기에 따라 `application/octet-stream`). 주 세션 Ruling 1(txt·csv 의 판별 집합 {`text/plain`, `application/octet-stream`})·Ruling 2(csv 선언 집합에 `application/vnd.ms-excel` 유지)로 풀었다(사용자 확인 전). 윈도 브라우저의 csv 선언(위 **추정**)은 현재 Chromium·Firefox 소스에서 `text/csv` 였다. 빈 `File.type` 은 프런트가 `application/octet-stream` 으로 보내고, 어느 확장자의 선언 집합에도 없어 422 다(사용자 확인 전).

### 6.5 규칙

- **요청 크기(`RequestSizeLimit.limit`)**: POST 이고 원본 `getRequestURI()` 가 정확히 맞을 때만 큰 상한이다 — `/api/admin/pages/media`(10 MiB, 그대로), `^/api/boards/[a-z0-9][a-z0-9-]{0,63}/media$`(10 MiB, 2-E1), `^/api/boards/[a-z0-9][a-z0-9-]{0,63}/posts/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/attachments$`(20 MiB = 20,971,520바이트 — 본문이 파일 그대로라 여유를 두지 않는다, 2-E2). 끝 `/`·`;x`·`//`·대문자·퍼센트 인코딩 변형은 1 MiB 다(fail-closed, 1-C1 과 같다). 큰 상한은 익명에게도 걸리므로 처리기는 권한을 본 뒤에만 본문을 읽는다.
- **첨부 올리기 순서**(1.10 순서): ① `@SignedIn`(401) ② 한 질의로 글이 주소 묶음(1.2) ∧ 공개 모드 ∧ `author_id = a.uid` ∧ `canOn(POST_WRITE, 글의 게시판)` 인지(아니면 404) ③ 관문 403 ④ **글의 게시판**의 `allow_attachments` 가 거짓이면 409 「이 게시판에는 파일을 첨부할 수 없습니다」 ⑤ 올리기 한도 429 ⑥ 디스크 여유(`ondolithj.media.min-free`) 503 ⑦ 원본 이름: `X-File-Name` 을 UTF-8 로 풀고 `SiteName.error(raw, 255)`, `/`·`\` 거부(422 `errors.name`) ⑧ 본문을 임시 파일(0600, 같은 폴더)로 스트리밍 — 힙에 싣지 않는다, 20 MiB 넘으면 413 ⑨ 확장자가 허용 목록(`.jpg .jpeg .png .gif .webp .pdf .zip .txt .csv`, 원문 60)에 있고, 선언 MIME 이 6.4 대조표의 그 확장자 선언 집합 안에 있고, 라이브러리가 임시 파일 앞부분으로(이름 힌트 없이) 판별한 형식이 그 확장자의 판별 값과 같아야 한다 — 하나라도 어긋나면 422 「허용되지 않는 파일 형식입니다」(어느 검사인지 말하지 않는다, WARN 한 줄에 확장자와 판별 결과만) ⑩ 임시 파일을 `attachments/YYYY/MM/<uuid>` 로 원자 이동(폴더 0700, 파일 0600) ⑪ 트랜잭션: 글 행을 `FOR UPDATE` 로 잡고 ②를 다시 본 뒤(주소 묶음 포함 — ②와 ⑪ 사이에 A-307 이동이 끼면 404) 첨부 수가 10 이면 409 「첨부는 글마다 10개까지입니다」(원문 GAP-41, 1.10 예외 ③), 아니면 INSERT(`mime_type` 은 대조표의 저장 MIME). 실패하면 옮긴 파일을 지운다(고아 파일이 고아 행보다 낫다).
- **내려받기(P-211)**: 한 질의로 첨부 → 글 → 게시판을 잇고 공개 모드 술어를 건다(원문 15 8절 1순위). 응답 `Content-Type` = 저장된 `mime_type`, `Content-Disposition: attachment` + `filename*=UTF-8''…`(ASCII 대체 이름 포함 — Spring `ContentDisposition` 의 인코딩은 구현 때 확인), `X-Content-Type-Options: nosniff`, `Cache-Control: no-store`. 스트리밍으로 보낸다. 디스크에 파일이 없으면 404 + WARN.
- **자기 첨부 지우기**: 글 공개 모드 ∧ 글 작성자 = 나 → `DELETE … RETURNING stored_path` → 커밋 뒤 파일 삭제.
- **파일 실물 삭제**(2-E2): P-207 글 삭제, A-305 게시판 삭제, A-309, 자기 첨부 지우기가 같은 요청에서 지운다. 같은 트랜잭션에서 `stored_path` 를 모으고(글: `DELETE … RETURNING` 전에 `SELECT … FOR UPDATE`, 게시판: 그 게시판 글의 첨부 전부), 커밋 뒤 하나씩 지운다. 디스크 실패는 DB 를 되돌리지 않고 `stored_path` 만 담은 WARN 한 줄이다(BQ24, S-18).
- **사진 처리 자리**(2-E1): `MediaUploadController` 의 `Semaphore(1)`·디스크·임시 파일·`Photo.process`·INSERT 를 공용 빈 `shared/PhotoStore.java` 로 옮긴다. A-310 과 P-214 처리기는 권한·관문·한도를 본 뒤 이 빈 하나를 부른다 — 자리가 하나라 두 장이 동시에 펼쳐지지 않는다(512MB 전제).
- **썸네일(BQ3, 2-E1)**: `Photo` 가 긴 변 1920 결과에서 긴 변 480 이하를 한 벌 더 인코딩한다(원본이 480 이하면 같은 크기로). `media.thumb_mime` 을 채운다. A-310 도 같다. 썸네일 없는 옛 사진은 `thumb_mime` NULL.
- **P-214(2-E1)**: `@SignedIn` → 게시판 읽기 ∧ `canOn(POST_WRITE)`(아니면 404, 원문 19 P-214) → 관문 → 한도 → `PhotoStore`. 응답·오류 문구는 A-310 과 같다(Problem Details, 1-C3 선례).
- **표지(`cover_media_id`, 2-E1)**: 글 작성·수정 때 정화된 본문의 첫 `img[src]` 가 `/api/media/<uuid>` 꼴이면 그 media 행이 있을 때만 그 id, 아니면 NULL(같은 INSERT·UPDATE 의 부분 질의). 목록은 본문을 파싱하지 않는다. 갤러리 카드 `cover` = 표지에 썸네일이 있으면 `/api/media/<id>/thumb`, 아니면 null.
- **A-309(2-E2)**: A-308 과 같은 모양(첫 줄 `anyBoard` 의 `post.moderate`, 조정 모드 `POST_MODERATE`, 200행, 1.7 의 셋 — 보이는 대상의 범위 밖 403 + `attachment.denied`, 보이지 않는 대상 404 + `attachment.denied`, `boards` 는 조정할 수 있는 게시판만, `?board=` 규칙은 5.4 와 같다). 요청에 저장 경로를 싣지 않는다 — 경로는 DB 에서만 얻는다. 부모 글이 없는 고아 행은 FK CASCADE 라 생기지 않는다.
- **편집기(2-E1)**: `RichEditor` 의 `canUpload` 를 `upload?: (file: File) => Promise<{url: string} | {error: string}>` 로 바꾼다. 관리 페이지 편집은 A-310 을, 공개 쓰기는 P-214 를 넘긴다. 없으면 사진 단추가 없다.
- **결과(2-E1)**
  - 415 의 자리: P-214 는 404(형식·`WRITABLE`) → 관문 403 → 한도 429 → `PhotoStore`(415 → 디스크 503 → 자리 503 → 본문 읽기 413·408 → 422 → 201)다. 1.10 의 「503 → 415」와 달리 A-310 의 기존 순서를 그대로 썼다(둘 다 본문을 읽기 전이다).
  - 사진 본문 읽기 시한: 자리 안의 본문 읽기에 전체 시한 `ondolithj.media.read-limit`(기본 60초)을 두고, 넘으면 408 「사진을 받는 데 시간이 너무 걸립니다. 다시 시도하세요」다(A-310 에도 — 사용자 확인 전). 2-E1 부터 아무 회원이 공용 자리에 닿으므로, 본문을 조금씩 보내는 요청 하나가 모든 올리기를 503 으로 만들지 않게 했다. 판정은 읽기가 돌아온 뒤라 상한은 「시한 + 소켓 읽기 대기 한 번」이다. 커넥터 `connectionTimeout` 은 60000ms(시험이 고정)이고, 그 값이 본문 읽기 대기에도 걸리는지는 재지 않았다.
  - 편집기 prop 의 모양은 `upload?: PhotoUpload` = `(file: File) => Promise<{ data?: { url?: string }; error?: unknown; response: Response }>`(openapi-fetch 결과 그대로)다 — 401 로그인 링크·413 문구·서버 `detail` 처리를 `RichEditor` 한 곳에 둔다. 요청 경로는 부르는 화면에만 있다(관리 편집 A-310, 공개 쓰기 P-214). `RichEditor.tsx` 에는 API 경로 글자가 없다.
  - 썸네일은 본문용 결과(방향 반영 뒤)에서 한 번 더 줄인다(한 번의 이중선형 — `ponytail:` 잔무늬). 필요량 식(`Photo.need`)은 바꾸지 않았다 — 썸네일 버퍼(최대 480 × 480 × 4 = 921,600바이트)는 식 밖의 SLACK 8 MiB 안이라는 가정이고, `PhotoHeapTest` 가 그대로 지난다.
- **결과(2-E2)**
  - ⑨ 의 확장자·선언 MIME 검사는 본문 앞(⑦ 이름 다음)이다 — 머리만 보면 되고, `.exe` 나 틀린 선언으로 20 MiB 를 받은 뒤 거절할 까닭이 없다(사용자 확인 전). 응답은 같은 422 이고, WARN(확장자·판별 결과)은 본문 뒤의 내용 판별 거절에만 남는다. 내용 판별은 임시 파일 앞 65,536바이트(작으면 전부)를 이름 힌트 없이(`Tika.detect(byte[])`) 본다. 0바이트 파일은 판별 전에 422 「허용되지 않는 파일 형식입니다」다(`byte_size > 0` CHECK 가 500 을 내지 않게 — 사용자 확인 전).
  - 첨부는 사진 처리 자리(`PhotoStore`)를 쓰지 않는다 — 본문을 힙에 싣지 않으므로 그 자리(512MB 전제)가 필요 없고, 느린 첨부가 사진 올리기를 막지 않는다(`AttachmentsApiTest` 「첨부를_올리는_동안에도_사진_처리_자리는_비어_있다」). 대신 본문 읽기에 전체 시한 `ondolithj.attachments.read-limit`(기본 300초)을 두고, 넘으면 408 「파일을 받는 데 시간이 너무 걸립니다. 다시 시도하세요」, 그 시도는 시간당 한도에서 열 번으로 센다(사용자 확인 전). 시험은 「201 이 아님·임시 파일이 5초 안에 사라짐·열 번 셈」을 고정하고, 그 요청이 408 을 받았는지 연결이 끊겼는지는 가르지 않는다(미확인). 남는 위험: 한도가 본문 앞이라 한 계정이 동시에 여러 요청 스레드를 쥘 수 있다(`ponytail:` — Phase 4 IP 단위 한도).
  - ⑪ 은 `allow_attachments` 를 다시 보지 않는다(「②를 다시 본 뒤」 그대로 — ②와 ⑪ 사이에 첨부를 끄면 그 올리기는 201 이다).
  - 내려받기 헤더(확인): `Content-Type` = 저장 MIME, `Content-Disposition` = `ContentDisposition.attachment().filename(name, UTF_8)`, `X-Content-Type-Options: nosniff`, `Cache-Control: no-cache, no-store, max-age=0, must-revalidate`(체인 기본), `Cross-Origin-Resource-Policy: same-origin`(사진 서빙과 같다 — 사용자 확인 전). Spring 7.0.10 의 ASCII 대체 꼴은 이름을 NFD 로 풀어 비 ASCII 글자(한글은 자모 하나하나, 이모지)를 `_` 로, `"` 를 `\"` 로 바꾼 `filename="…"` 이고, 그 뒤에 `filename*=UTF-8''<퍼센트 인코딩>` 이 붙는다. ASCII 이름에도 `filename*` 이 붙는다. 예(jshell 로 확인): `메모 1.txt` → `attachment; filename="____ 1.txt"; filename*=UTF-8''%EB%A9%94%EB%AA%A8%201.txt`, `"따옴표" 문서 😀.txt` → `attachment; filename="\"_______\" _____ _.txt"; filename*=UTF-8''%22%EB%94%B0%EC%98%B4%ED%91%9C%22%20%EB%AC%B8%EC%84%9C%20%F0%9F%98%80.txt`. Chromium 은 `filename*` 의 이름으로 저장한다(E2E `suggestedFilename()` 「메모 1.txt」).
  - 첨부 사진(jpg·png·gif·webp)은 다시 인코딩하지 않는다 — 본문 사진(P-214)과 달리 EXIF(위치 등)가 남고, `attachment` + `nosniff` 로만 내려준다(사용자 확인 전).
  - 파일 실물 삭제: P-207 은 글 행 `FOR UPDATE` → 첨부 경로 모으기 → `DELETE` → 커밋 뒤 삭제다. 잠금이 먼저라 그 글에 올리는 중인 첨부도 지운다(`AttachmentsApiTest` 「글_삭제는_진행_중인_올리기의_첨부_파일도_지운다」). A-305 게시판 삭제는 작업 로그 기록 뒤 파일을 지우고, 경로를 모은 뒤 커밋된 동시 올리기의 파일은 남는다(R2-16 받아들임, `ponytail:`). A-307 글 삭제의 파일 실물 삭제는 2-F 몫이다.

### 6.6 화면

- 쓰기·수정(`PostEditPage.tsx`, 2-E2): `allowAttachments` 면 파일 고르기(여럿). 새 글은 저장(201) 뒤 고른 파일을 하나씩 올리고 글 보기로 간다. 하나라도 실패하면 그 글의 수정 화면으로 가서 실패한 파일 이름과 이유를 `role="alert"` 로 보인다. 수정 화면은 기존 첨부 목록·지우기.
- 보기(2-E2): 첨부 목록(이름·크기, 내려받기 링크). 이름은 텍스트 노드.
- 목록(2-E1): `listStyle = gallery` 면 카드 격자(표지 썸네일, 없으면 그림 없는 카드, `alt` 는 제목). **결과(2-E1)**: 카드 썸네일의 `alt` 는 빈 값이다 — 제목이 같은 링크 안에 글자로 있어, `alt` 를 제목으로 두면 화면 낭독기가 제목을 두 번 읽는다(사용자 확인 전). 격자는 `grid-cols-2`(넓으면 3)이고, 서버 썸네일 꼴(`/api/media/<uuid>/thumb`)이 아니면 그림 없는 카드다. A-305 「목록 모양」은 「목록」·「갤러리」이고 새 게시판의 기본은 「목록」이다.
- A-305: 목록 모양(2-E1)·첨부 허용(2-E2). A-309 `/admin/attachments`(`AttachmentsModPage.tsx`, 메뉴 「첨부 관리」, `post.moderate`, 2-E2).
- **결과(2-E2)**(모두 사용자 확인 전)
  - 쓰기·수정: 「첨부 파일」 칸(`multiple`, `accept` 아홉 확장자)은 `allow_attachments ∧ can.write` 일 때만이다(수정도 같다). 고른 파일은 글 저장이 성공한 뒤 같은 저장 동작 안에서 차례로 하나씩 올린다(동시에 보내지 않는다 — 글당 10개 잠금·한도). 올리는 동안 저장 단추는 「올리는 중…」·`aria-disabled` 이고 다시 눌러도 보내지 않는다. 20 MiB 를 넘는 파일은 요청 없이 「파일이 너무 큽니다 (한 파일에 20MB 까지)」로 실패에 넣는다. 이름은 `X-File-Name` 에 `encodeURIComponent` 로, 빈 `File.type` 은 `application/octet-stream` 으로 보낸다. 이유는 서버 `detail`(422 는 `errors.name` 먼저), 413 은 화면 문구, 401 「로그인이 끝났습니다」, 연결 실패 「보내지 못했습니다」, 그 밖의 상태 「올리지 못했습니다」.
  - 하나라도 실패하면 새 글은 그 글의 수정 화면으로 가고, **수정은 그 화면에 머문다**(스펙은 새 글만 적었다). 화면 머리의 `role="alert"` 는 「글은 저장했지만 첨부하지 못한 파일이 있습니다」와 줄마다 「이름: 이유」(글자로만)다. 머물면 고른 파일을 비우고 글을 다시 읽는다.
  - 수정 화면의 올린 첨부는 `allow_attachments` 와 무관하게 보이고, 줄마다 「지우기」(확인 대화상자 「첨부를 지울까요?」) → 자기 첨부 지우기 → 글을 다시 읽는다.
  - 보기: 본문 아래 「첨부 파일」 절(h2 + 목록). `validId` 를 지난 id 의 줄만 `<a href="/api/attachments/<id>" download>` 이름(글자) + 크기(B·KB·MB, `shared/lib/fileSize.ts`). 이 `href` 하나가 html-sinks 예외 표에 있다. 첨부가 없으면 절이 없다. 목록: `has_attachments` 면 제목 덩어리에 「첨부」 글자(목록·갤러리 둘 다).
  - A-305: 「파일 첨부 허용」 체크(새 게시판 기본 끔), 읽기 전용 줄은 이웃과 같은 「예」·「아니요」. A-309: 게시판 고르기 + 줄 목록(글 제목·파일 이름·크기·시각·「삭제」 — 320px 에서 줄바꿈되게 표 대신 A-308 과 같은 줄 목록), 삭제는 줄마다 확인 대화상자, 「이전」·「다음」은 커서 스택. **내려받기 링크가 없다** — 공개 내려받기는 공개 모드 술어라 숨긴 글의 첨부는 관리자에게도 404 다. 작업 로그 이름표 「첨부 삭제」·「첨부 조정 거절」.

### 6.7 완료 기준

**2-E1 (PR — `V17__gallery.sql`)**: P2E-1 ~ P2E-7

- **P2E-1** P-214: 쓸 수 없는 게시판 404, 미인증 403. A-310 과 P-214 를 동시에 보내면 하나는 자리를 기다린다(공용 자리 하나). 썸네일이 긴 변 480 이하로 만들어지고 `/api/media/{id}/thumb` 가 준다. A-310 도 썸네일을 만든다. — **결과(2-E1)**: `BoardMediaApiTest` 「P2E_1_회원이_쓸_수_있는_게시판에_올리면_201_이고_행_파일_썸네일이_있으며_작업_로그가_없다」·「P2E_1_쓸_수_없는_없는_형식이_틀린_게시판은_같은_404_이고_미인증은_403_익명은_401」·「P2E_1_A310_이_자리를_쥔_동안_P214_는_503_이고_A310_은_마저_201」(시험 문맥은 기다림 0초라 기다리는 대신 503 — 자리가 하나임을 보인다), `MediaApiTest` 「A310_도_썸네일을_만들어_thumb_mime_과_0600_파일을_남긴다」·「썸네일_서빙은_200_이고_헤더가_본_사진과_같다」·「썸네일은_없는_id_UUID_아님_옛_사진_파일_없음이면_404」, `PhotoTest` 「썸네일은_결과에서_긴_변_480_이고_형식과_방향이_같고_메타데이터가_없다」.
- **P2E-2** 올리기 한도: 시간당 61번째 사진 429, A-310 은 세지 않는다. — **결과(2-E1)**: `BoardMediaApiTest` 「P2E_2_61번째_올리기는_429_이고_다른_회원은_201_이며_A310_은_세지도_막히지도_않는다」·「올리기_제한기는_가입_재설정의_hourlyLimiter_와_다른_인스턴스」.
- **P2E-3** 갤러리: 표지는 정화된 본문의 첫 `/api/media/<uuid>` 이고, 없는 media id·썸네일 없는 옛 사진이면 `cover` 가 null 이다. — **결과(2-E1)**: `PostsApiTest` 「P2E_3_표지는_정화된_본문의_첫_사진이고_없는_사진_썸네일_없는_옛_사진이면_cover_가_null」, `BoardListPage.test` 「갤러리는_카드_격자이고_썸네일은_cover_이며_표지가_없으면_그림이_없다」.
- **P2E-4** 요청 크기: `/api/boards/{slug}/media` 의 정확한 꼴만 10 MiB 이고, 끝 `/`·`;x`·대문자·`%2F` 변형은 1 MiB 에서 413 이다. — **결과(2-E1)**: `RequestSizeLimitTest` 「게시판_사진_경로의_정확한_꼴만_10MiB_이고_변형은_1MiB」. `%2F` 변형(`/api/boards/mx%2Fy/media`)은 413 이 아니라 400 이다 — Tomcat 이 필터 앞에서 막는다(실측).
- **P2E-5** 1.6 시험 표의 갤러리 표지 열이 독립 판정 함수와 같다. 2-E1 뒤 미사용 WARN 집합이 {`post.moderate`} 다. — **결과(2-E1)**: `BoardReadMatrixTest` 「갤러리_표지는_요청자_열_모두에서_목록과_같고_보이지_않는_글의_표지는_응답에_없다」, `LauncherTest` 「미사용_권한_WARN_은_정해진_집합이다」.
- **P2E-6** (NFR-105) 표지 열을 더해도 목록 질의 수가 P2B-1 과 같다(익명·로그인 요청자 둘 다). — **결과(2-E1)**: `PostsApiTest` 「P2E_6_표지_열을_더해도_목록_질의_수가_같다_익명과_로그인_둘_다」.
- **P2E-7** E2E: 회원이 사진 넣은 글을 쓰고, 갤러리 목록 카드에 그 썸네일이 보인다. — **결과(2-E1)**: `e2e/gallery.spec.ts` 「회원이 사진을 넣은 글을 쓰면 갤러리 카드에 그 썸네일이 보이고, 320px 에서 가로 스크롤이 없다」(`PostEditPage` 의 `upload` 를 빼는 변이로 Red).

**2-E2 (PR — `V18__attachments.sql`)**: P2E-8 ~ P2E-20

- **P2E-8** (첫 Task) BQ23 확인 넷(OSV·릴리스·jar 크기·간접 의존성) 결과와 확장자 9개 대조표(판별·선언 집합·저장 MIME)가 `docs/decisions.md` 에 있고 넷이 모두 통과다. 아니면 이 PR 은 사용자 확인 전까지 멈춘다. — **결과(2-E2)**: `docs/decisions.md` 「Phase 2-E2 첫 Task」 절(처음 멈춤 → 주 세션 Ruling 1·2, 사용자 확인 전), `AttachmentTypesTest` 「대조표_판별_칸은_실제_Tika_가_이름_없이_낸_값이다」·「판별_집합은_손으로_쓴_표와_같고_octet_stream_은_txt_csv_에만」·「선언_집합은_손으로_쓴_표와_같다」·「MS949_텍스트는_Tika_결과가_크기에_따라_갈려도_세_크기_모두_txt_csv_로_받는다」·「허용_확장자는_정확히_아홉이고_저장_MIME_은_확장자마다_하나」.
- **P2E-9** (원문 81 「지우면 게이트가 통과하지 않게」) 비공개 게시판 첨부·남의 비밀글 첨부·숨긴 글 첨부를 id 로 직접 요청하면 404 다. 1.6 대조 시험이 이 메서드 이름을 요구한다. — **결과(2-E2)**: `BoardReadMatrixTest` 「첨부_다운로드는_요청자_열_모두에서_판정_함수와_같고_404_몸은_하나다」(`DOWNLOAD_TEST` 상수로 이름을 요구), `AttachmentsApiTest` 「글을_숨기거나_비밀로_바꾸면_같은_첨부_주소가_곧바로_404_이고_응답은_no_store」.
- **P2E-10** 4중 검증이 각각 독립 시험이다: `.exe` 422, `.png` + 선언 `application/pdf` 422, `.png` 이름에 zip 내용 422, 저장 파일 0600·폴더 0700·이름에 확장자 없음. 거부 문구는 셋 다 같다. 대조표의 비표준 선언(예: `.zip` + `application/x-zip-compressed`)은 지나고, 저장된 `mime_type` 과 내려받기 `Content-Type` 은 저장 MIME 이다. 판별에 파일 이름을 넘기지 않는다(`.csv` 이름의 PNG 내용은 422). — **결과(2-E2)**: `AttachmentsApiTest` 「P2E_10_정상_첨부는_201_이고_행_파일_권한이_맞으며_작업_로그가_없다」·「P2E_10_네_겹_검증은_각각_422_이고_문구가_같다」·「P2E_10_비표준_선언은_지나고_저장_MIME_은_표_값이다」·「P2E_10_비표준_선언_zip_의_내려받기_Content_Type_은_application_zip」, `AttachmentTypesTest` 「이름_힌트가_없어서_모르는_바이너리를_pdf_이름으로_줘도_판별은_octet_stream」·「아는_시그니처의_내용을_txt_csv_이름으로_올리면_판별에서_거절된다」.
- **P2E-11** 20 MiB + 1바이트 413, 11번째 첨부 409, 같은 글에 동시 두 요청(9개 있을 때)이 10개를 넘기지 않는다. — **결과(2-E2)**: `AttachmentsApiTest` 「P2E_11_20MiB_는_201_이고_한_바이트_넘으면_413_이며_chunked_도_413_이고_임시_파일이_없다」·「P2E_11_열한_번째는_409_이고_옮긴_파일이_남지_않는다」·「P2E_11_아홉_개일_때_동시_두_요청은_하나만_201_이고_열_개를_넘지_않는다」.
- **P2E-12** 익명 401, 남의 글·읽을 수 없는 글·글의 게시판이 아닌 슬러그 404, 미인증 403, `allow_attachments` 끔 409(미인증이면 403 이 먼저) — 모두 본문을 읽기 전이다(읽으면 실패하는 시험 스트림). ②와 ⑪ 사이에 글을 다른 게시판으로 옮기면(HTTP 로 본문을 보내는 도중 — 임시 파일이 생긴 것을 본 뒤 — SQL 로 옮긴다) 404 이고 행·파일이 남지 않는다. — **결과(2-E2)**: 「처리 함수 직접 호출」을 위 방법으로 바꿨다(2-D 가 P2D-2 를 트리거로 바꾼 것과 같은 정정). `AttachmentsApiTest` 「P2E_12_익명_401_남의_글_못_읽는_글_다른_슬러그_404_미인증_403_끔_409_이고_모두_본문_전」·「P2E_12_한도_429_와_디스크_503_은_본문_전이다」·「P2E_12_올리는_중_글을_다른_게시판으로_옮기면_404_이고_행도_파일도_남지_않는다」·「올리는_중_글이_지워지면_404_이고_행도_파일도_남지_않는다」.
- **P2E-13** 요청 크기: 첨부 경로의 정확한 꼴만 20 MiB 이고, 끝 `/`·`;x`·대문자 변형은 1 MiB 에서 413, `%2F` 변형은 400 이다(Tomcat 이 필터 앞에서 막는다 — 20 MiB 로 받지 않고 처리기에 닿지 않는다). — **결과(2-E2)**: 실측 400 으로 문장을 고쳤다(2-E1 P2E-4 와 같다). `RequestSizeLimitTest` 「첨부_경로의_정확한_꼴만_20MiB_이고_변형은_1MiB」·「설치_컨텍스트의_첨부_경로_2MiB_는_404_이고_본문을_읽지_않는다」.
- **P2E-14** 내려받기 응답에 `Content-Disposition: attachment` 와 `filename*=UTF-8''`, `nosniff`, `no-store` 가 있다. 이름의 CR·LF·제어 문자는 올리기에서 422 다. 한글·따옴표 이름이 헤더를 깨지 않는다. — **결과(2-E2)**: `AttachmentsApiTest` 「P2E_14_내려받기는_attachment_filename_star_nosniff_no_store_이고_바이트가_같다」·「P2E_14_이름의_CR_LF_제어_문자_슬래시는_422_errors_name_이고_한글_따옴표_이모지는_그대로_저장」(실제 헤더 꼴은 6.5 결과).
- **P2E-15** P-207·A-305 게시판 삭제·A-309·자기 첨부 지우기가 파일 실물을 지운다. 폴더 권한을 없애 디스크 삭제가 실패해도 DB 삭제는 커밋되고 WARN 한 줄이다. — **결과(2-E2)**: `AttachmentsApiTest` 「P2E_15_글_삭제_게시판_삭제_자기_지우기가_파일_실물을_지운다」·「P2E_15_폴더_권한을_없애_파일_삭제가_실패해도_DB_삭제는_커밋되고_WARN_한_줄」·「글_삭제는_진행_중인_올리기의_첨부_파일도_지운다」, `AttachmentsModApiTest` 「P2E_15_A309_삭제는_204_이고_파일이_사라지며_attachment_delete_요약은_글_id」.
- **P2E-16** 올리기 한도: 시간당 61번째(사진·첨부 합산) 429. — **결과(2-E2)**: `AttachmentsApiTest` 「P2E_16_사진과_첨부를_합쳐_61번째는_429」.
- **P2E-17** 1.6 시험 표의 첨부 다운로드·A-309 목록(`boards` 칸 포함)·A-309 삭제 거절 칸이 독립 판정 함수와 같다. C 가 범위 밖 공개 게시판 첨부를 지우면 403 + `attachment.denied`, 비공개 게시판 비밀글의 첨부면 404 + `attachment.denied` 이고 파일·행이 그대로다. — **결과(2-E2)**: `BoardReadMatrixTest` 「첨부_다운로드는_요청자_열_모두에서_판정_함수와_같고_404_몸은_하나다」·「A309_목록은_요청자_열_모두에서_판정_함수와_같다」·「A309_삭제의_거절_칸은_판정_함수와_같고_행과_파일이_그대로다」, `AttachmentsModApiTest` 「P2E_17_C_가_범위_밖_공개_게시판_첨부를_지우면_403_attachment_denied_이고_행과_파일이_그대로」·「P2E_17_비공개_게시판_비밀글_첨부는_없는_첨부와_같은_404_이고_denied_가_남으며_없는_id_는_행이_없다」.
- **P2E-18** 2-E2 뒤 미사용 WARN 이 없다. — **결과(2-E2)**: `LauncherTest` 「미사용_권한_WARN_은_정해진_집합이다」(`isEmpty()`).
- **P2E-19** (NFR-105) 첨부 유무 열을 더해도 목록 질의 수가 P2B-1 과 같다(익명·로그인 요청자 둘 다). — **결과(2-E2)**: `PostsApiTest` 「P2E_19_첨부_유무_열을_더해도_목록_질의_수가_같다_익명과_로그인_둘_다」(목록 한 쪽의 증분 단언 다섯 — `%bd AS MATERIALIZED%FROM attachments%` 1 이 더해짐).
- **P2E-20** E2E: 회원이 첨부 둘을 단 글을 올리고, 보기의 첨부 링크로 내려받는다. — **결과(2-E2)**: `e2e/attachments.spec.ts` 「회원이 첨부 둘을 단 글을 올리고 보기의 첨부 링크로 내려받으며, 320px 에서 가로 스크롤이 없다」(`PostEditPage` 의 `uploadAll` 호출을 빼는 변이로 Red — 첨부 요청 0건).

---

## 7. 2-F 글 관리와 검색 — 마이그레이션 없음

### 7.1 범위

A-307(숨김·보이기·고정·고정 풀기·삭제·이동 — 이동은 양쪽 범위, 하나라도 권한이 없으면 전체 거부), P-212 통합 검색과 게시판 안 `q`(10,000건 상한·연산자 벗기기), 원문 W2-26 완료 기준 대조(④ 제외).

### 7.2 API

| 메서드·경로 | 표시 | 요청 | 응답 | 오류 |
|---|---|---|---|---|
| `GET /api/admin/posts?board=&before=` | `@RequiresPermission(ADMIN_ACCESS) @BoardScope(POST_MODERATE, POST_READ_SECRET)` | — | 200 `{boards, items:[{id, boardId, title, authorName, status, pinned, secret, createdAt}], next}` 100행. `boards` 는 요청자가 조정할 수 있는 게시판만(이동 대상 고르기도 이것을 쓴다) | 400·401·403 |
| `POST /api/admin/posts/action` | 같음 | `{ids: uuid[1..100], action, targetBoardId?}` | 204 | 403·404·422 |
| `GET /api/search?q=&page=` | `@PublicApi @BoardScope(POST_READ, POST_READ_SECRET)` | — | 200 `{items:[{boardSlug, boardName, id, title, snippet, authorName, createdAt}], total, capped, page, lastPage}` | 422 `errors.q` |
| `GET /api/boards/{slug}/posts?q=` | 2-B 그대로 | — | + `capped` | — |

**결과(2-F)** — 표시 값은 1.5 규칙(처리기 질의가 `canOn` 으로 보는 키 전부)대로 고쳤다. A-307 동작은 `@RequiresPermission(ADMIN_ACCESS) @BoardScope({POST_MODERATE, POST_READ_SECRET, POST_READ})`(ⓑ·ⓒ 를 가르려고 공개 모드 술어를 보고, 이동 대상의 「보인다」가 `canOn(POST_READ)` 다 — A-308·A-309 와 같은 정정). 목록·통합 검색·게시판 목록은 표 그대로다. JSON 칸은 snake_case 다 — 요청 `{ids, action, target_board_id}`, 응답 `board_id`·`author_name`·`created_at`·`board_slug`·`board_name`·`last_page`. 글 목록의 `capped` 는 늘 있고 `q` 가 없으면 거짓이다. 통합 검색은 쪽 크기 20(요청에서 받지 않는다, 원문 `handler_search.go` 의 기본값)이고 `page` 는 고쳐 받는다(사용자 확인 전). 오류는 A-307 목록 400·401·403·429, 동작 400(JSON 아님·UUID 아닌 원소)·401·403·404·422·429 다. 응답 스키마 이름은 `SearchList`·`SearchItem`·`PostModList`·`PostModItem`·`PostAction` 이다. 깨진 퍼센트 인코딩·UTF-8 질의(`%ZZ`·`%E0%A4`·`%ED%A0%80`)는 통합 검색·게시판 목록 모두 400 「요청 형식이 올바르지 않습니다」다 — Tomcat 11 이 처리기의 매개변수 읽기에서 던지는 `InvalidParameterException` 을 `shared/ApiErrors` 가 400 으로 바꾼다(2-B 게시판 목록부터 500 이던 것, 모든 `@RequestParam` 경로에 걸린다). 공통 오류 꼴이라 경로마다 OpenAPI 에 400 을 적지 않았다(주 세션 결정).

### 7.3 규칙

- **A-307 동작**: `hide`·`show`·`pin`·`unpin`·`delete`·`move`(밖이면 422 `errors.action`). 원문의 「수정」은 두지 않는다(결정 2-F 행 네 동작, S-13).
  - 대상: ids 전부가 조정 술어(`POST_MODERATE`)를 지나야 한다. 1.7 의 셋 — 보이는 대상의 범위 밖 403 + `post.denied`(`<동작> scope`), 보이지 않는 대상(비밀 조건을 못 지나는 비밀글, 조정할 수 없는 게시판의 숨긴 글, 읽지도 조정하지도 못하는 게시판의 글) 404 + `post.denied`, 없으면 404 — 이고, 하나라도 걸리면 아무것도 바꾸지 않는다(원문 19 A-307 「복수 선택 중 일부만 권한 → 전체 거부」, 404 가 403 보다 앞).
  - `move`: `targetBoardId` 필수(봉투 모양 — 1.10 예외 ②, 422). 대상 게시판이 없거나 읽지도 조정하지도 못하면 같은 404(못 하는 쪽은 `post.denied` `move target_scope`), 읽을 수 있지만 `canOn(POST_MODERATE, 대상)` 이 거짓이면 403 + `post.denied`(`move target_scope`)(S-32). 원래·대상 양쪽 범위가 있어야 한다(스코프 빠져나가기 방지). 글의 `custom_fields`·댓글·첨부는 따라간다(값은 남고 대상 게시판의 정의로만 보인다). 옮긴 뒤 옛 슬러그로 오는 글·댓글·첨부 요청은 404 다(1.2 주소 묶음).
  - `delete`: 물리 삭제, 첨부 파일 실물까지(2-E2). 글마다 `post.delete` 행(요약 글 id 와 게시판 id). 그 밖의 동작도 글마다 한 행.
  - 판정·쓰기는 한 트랜잭션(대상 글 행 `FOR UPDATE`), 기록은 커밋 뒤.
- **검색어(`q`)**: 공백·제어 문자·`'`·`\` 로 나눈 덩어리 가운데 유니코드 글자·숫자(`\p{L}\p{N}`)가 든 것을 낱말로 뽑는다(2-F 독립 최종 검토 I-1 로 바꿈 — 처음에는 `\p{L}\p{N}` 묶음만 낱말로 봐 `2026-12-10`·`node.js` 가 글에 있어도 0건이었다). 낱말 10개·낱말당 50자까지. 각 낱말을 따옴표 구절 `'<낱말>':*` 로 `&` 로 잇고 `to_tsquery('simple', ?)` 에 바인드한다 — 구절 안은 `search_vector` 를 만든 PG 파서가 가르고, 구절 안의 연산자(`&`·`|`·`!`·`:`·`*`·`(`)는 글자일 뿐이다(원문 86 4.2). 낱말이 없으면 통합 검색은 422 `errors.q` 「검색어를 입력하세요」, 게시판 목록은 `q` 가 없는 것과 같다.
- **검색 질의**: 「읽을 수 있는 게시판」 CTE(게시판 읽기 + 게시판별 `post.read_secret` 여부)를 먼저 만들고 `posts` 와 잇는다. 술어는 공개 모드와 같다(비밀글은 읽을 수 있는 사람의 검색에만, BQ28). 순서는 최신순(`created_at DESC, id DESC`). 게시판 안 `q` 는 2-B 정렬 키를 그대로 쓴다.
- **건수 상한**: `SELECT count(*) FROM (SELECT 1 … LIMIT 10001)` — 10,001 이면 `total = 10000`·`capped = true`, 쪽도 거기까지.
- **요약(`snippet`)**: 평문 `body` 앞 150자. 비밀글은 읽을 수 있는 사람에게만 결과에 있으므로 따로 가리지 않는다.
- `ponytail:` 질의 모양은 하나다. 흔한 낱말에서 GIN 으로 다 모아 정렬하는 비용(원문 실측 957ms, 100만 건)이 Phase 끝 측정에서 문제가 되면 원문의 「개수로 모양 고르기」(`content.gatherSearch`)와 최신순 발행 글 부분 인덱스(마이그레이션 하나)를 더한다.
- **결과(2-F)**(「사용자 확인 전」은 Ruling 후보)
  - 검색어 벗기기(`SearchTerms.tsquery`): NFC 로 정규화한 뒤(사용자 확인 전 — macOS 에서 붙여 넣은 분해형 한글) `[^\p{Z}\p{Cc}\p{Cs}'\\]+` 덩어리마다 앞 50 **코드 포인트**(보조 평면 글자를 가르지 않는다)를 잘라 글자·숫자가 든 것을 앞에서부터 10개, `'<낱말>':*` 로 ` & ` 로 잇는다(독립 최종 검토 I-1 — 결정 문서 「Phase 2-F 독립 최종 검토」). 저장된 글은 정규화하지 않아 분해형으로 저장된 글은 조합형 검색어로 찾히지 않는다(`ponytail:`). 바인드 값만 바뀌므로 SQL 조각은 `SearchTerms.MATCH = "p.search_vector @@ to_tsquery('simple', ?)"` 하나다. `websearch_to_tsquery`·`plainto_tsquery` 는 접두 질의를 만들지 않아 쓰지 않았다.
  - 어휘소를 내지 않는 낱말(실측, PostgreSQL 18): `²` 하나뿐이면 빈 tsquery 와 NOTICE 「text-search query contains only stop words or doesn't contain lexemes, ignored」(pgjdbc `SQLWarning`)이고 결과는 0건이다. 다른 낱말과 함께면 그 항만 NOTICE 없이 버린다(`w & ²:*` → `'w'`). `²½Ⅻ①` 한 묶음은 파서가 `'ⅻ':*` 만 남긴다. 어느 쪽도 오류(500)가 아니다.
  - P2F-3 의 「`'`·`\`·`(` 가 오류 없이」는 「500·구문 오류가 없다」로 읽었다 — 단독이면 낱말이 없어 통합 검색 422(게시판 목록은 `q` 없음), 낱말을 붙인 `'x`·`x\`·`(x` 는 200 이다(주 세션 Ruling — 같은 절의 「낱말이 없으면 422」와 맞춘다).
  - 조정 동작은 가리킨 칸만 바꾼다 — `hide`·`show` 는 `status`, `pin`·`unpin` 은 `is_pinned`, `move` 는 `board_id`. `updated_at`·비밀·고정·상태는 그대로다. 이미 그 상태인 글도 204 이고 기록이 남는다. `move` 가 아닌 동작의 `target_board_id` 는 읽지 않는다(422 아님). 같은 게시판으로 옮기기는 204 + `post.move`(`from` = `to`)다(사용자 확인 전).
  - 거절 기록: 범위 밖 사실은 어느 거절이 이기든 모두 남긴다 — 글 ⓑ·ⓒ 마다 `post.denied` `<동작> scope`, 대상 게시판이 있고 범위 밖이면 요청의 있는 글마다 `post.denied` `move target_scope`(target_id 는 글 id, 대상 게시판 id 는 남기지 않는다). 없는 글·없는 게시판은 행이 없다(사용자 확인 전).
  - 작업 로그 요약: `post.hide`·`show`·`pin`·`unpin`·`delete` 는 target_id 글 id, summary `board=<글의 게시판 uuid>`(이 절의 「요약 글 id 와 게시판 id」를 target_id 칸과 요약으로 나눴다), `post.move` 는 `from=<uuid> to=<uuid>` 다. 제목·본문은 남기지 않는다.
  - 판정 뒤 대상 게시판이 지워지면 `UPDATE … SET board_id` 의 FK 검사가 `23503` 이고 처리기가 대상 게시판 404 로 바꾼다 — 롤백되어 아무것도 바뀌지 않는다(사용자 확인 전). 비밀글을 `allow_secret` 이 거짓인 게시판으로 옮겨도 비밀로 남고, 댓글·첨부는 받지 않는 게시판으로 옮겨도 남는다(사용자 확인 전).
  - 잠금 순서: A-307 은 `ORDER BY p.id FOR UPDATE OF p` 로 글을 id 순으로 잠그고, 대상 게시판은 FK 검사(`FOR KEY SHARE`)가 그 뒤에 잡는다. A-305 게시판 삭제와 이동이 겹치면 옮겨 간 글의 첨부 파일이 지워지는 창은 주 세션이 (나)로 고쳤다 — 게시판 삭제 트랜잭션이 그 게시판 글을 `SELECT p.id FROM posts p WHERE p.board_id = ? ORDER BY p.id FOR UPDATE` 로 먼저 잠근 뒤 경로를 모은다. 잠근 뒤 그 게시판으로 새로 들어온 글(작성·이동)의 첨부 파일은 CASCADE 로 행만 지워지고 파일이 남는다(R2-16 과 같은 고아 파일, `ponytail:`). 이동이 대상 게시판을 글보다 먼저 잡으면 교착이라 차례를 시험이 고정한다. `delete` 의 CASCADE 가 댓글을 id 순이 아닌 순서로 잠그는 창(R2-27)은 받아들인다(`ponytail:`, 재시도 없음).
  - 실행 계획(`EXPLAIN`) 시험은 두지 않았다(주 세션 Ruling) — 작은 시험 데이터에서는 플래너가 순차 탐색을 골라도 정상이라, 「GIN 을 쓸 수 있는 꼴」만 구조 시험으로 지킨다(10절 R2-20 결과). 검색 요청 한도는 없다(공개 목록과 같다, `ponytail:` — Phase 4 IP 단위 한도).

### 7.4 화면

P-212 `/search`(`features/boards/SearchPage.tsx`, 공개 머리글에 검색 칸): 결과 목록(게시판 이름·제목·요약·날짜), 「전체 N건」(상한이면 「10,000건 이상」), 쪽 이동. 게시판 목록에 검색 칸(`q`). A-307 `/admin/posts`(`PostsModPage.tsx`, 메뉴 「글 관리」, `post.moderate`): 게시판 고르기, 상태 표시, 고르기 칸 + 동작 단추(이동은 대상 게시판 고르기), 삭제는 확인.

### 7.5 완료 기준

- **P2F-1** 1.6 시험 표의 통합 검색 결과·건수, 게시판 안 `q` 결과·건수, A-307 목록(`boards` 칸 포함)·A-307 동작 거절 칸이 독립 판정 함수와 같다(권한 없는 게시판·비밀글·숨긴 글이 결과와 **건수**에 없다). — **결과(2-F)**: `BoardReadMatrixTest` 「게시판_안_q_는_요청자_열_모두에서_판정_함수와_같다」·「통합_검색은_요청자_열_모두에서_판정_함수와_같고_보이지_않는_글은_응답_어디에도_없다」·「A307_목록은_요청자_열_모두에서_판정_함수와_같다」·「A307_동작의_거절_칸은_판정_함수와_같고_행과_파일이_그대로다」·「A307_이동_대상의_거절_칸은_판정_함수와_같고_글이_그대로다」.
- **P2F-2** (BQ28) 비밀글 본문에만 있는 낱말로 찾으면 작성자·`post.read_secret` 보유자에게만 나오고, 다른 사람의 건수는 0 이다. — **결과(2-F)**: `SearchApiTest` 「P2F_2_비밀글_본문에만_있는_낱말은_작성자와_read_secret_보유자에게만_나오고_다른_사람의_건수는_0」.
- **P2F-3** `a & !b | c:*`·`'`·`\`·`(` 가 오류 없이 낱말로만 찾고, 「게시판을」이 든 글이 `게시판` 으로 찾힌다. 낱말 없는 `q` 는 통합 검색 422, 게시판 목록은 `q` 없음과 같다. — **결과(2-F)**: `SearchApiTest` 「P2F_3_게시판_안_q_는_연산자를_벗기고_낱말_없는_q_는_q_없음과_같다」·「P2F_3_연산자_따옴표_백슬래시_괄호는_오류_없이_낱말로만_찾고_게시판을이_게시판으로_찾힌다」·「q_의_경계_입력은_500_이_아니다」, `SearchTermsTest` 「낱말은_글자와_숫자_묶음이고_연산자는_사라진다」·「낱말은_열_개_낱말당_오십_코드_포인트까지이고_서로게이트를_가르지_않는다」·「분해형은_조합형으로_모은_뒤_자른다」. `'`·`\`·`(` 단독은 422, 낱말을 붙인 꼴은 200 이다(7.3 결과).
- **P2F-4** 맞는 글이 10,001건이면 `total` 10,000·`capped` 참이고 마지막 쪽이 거기까지다. — **결과(2-F)**: `SearchApiTest` 「P2F_4_맞는_글이_10001건이면_total_10000_capped_이고_마지막_쪽이_거기까지」(통합 검색·게시판 안 `q` 둘 다).
- **P2F-5** A-307: C 가 공개 게시판 발행 글을 섞어 숨기면 403 + `post.denied` 이고, 공개 게시판의 비밀글·숨긴 글을 섞으면 404 + `post.denied` 이며, 어느 쪽이든 아무것도 바뀌지 않는다. 이동 대상이 C 가 읽을 수 있지만 조정할 수 없는 게시판(공개)이면 403, 읽지도 조정하지도 못하는 게시판(부여 없음)이면 없는 게시판과 같은 404 다. 양쪽 범위가 있으면 옮겨지고 `post.move` 요약이 `from=… to=…` 다. 옮긴 글은 옛 슬러그의 단건·댓글 목록·댓글 작성·첨부 올리기가 404 이고 새 슬러그로는 1.6 표대로다(1.6 「다른 슬러그」 열의 move 칸). — **결과(2-F)**: `PostsModApiTest` 「P2F_5_C_가_공개_게시판_발행_글을_섞어_숨기면_403_post_denied_이고_아무것도_바뀌지_않는다」·「P2F_5_C_가_공개_게시판의_비밀글_숨긴_글을_섞으면_404_post_denied_이고_없는_id_는_행이_없다」·「P2F_5_이동_대상이_읽을_수_있지만_조정할_수_없으면_403_읽지도_못하면_없는_게시판과_같은_404_이며_post_denied_가_남는다」·「P2F_5_양쪽_범위가_있으면_옮겨지고_post_move_요약이_from_to_이다」·「P2F_5_옮긴_글은_옛_슬러그의_단건_댓글_목록_댓글_작성_첨부_올리기가_404이고_새_슬러그로는_200」, `BoardReadMatrixTest` 「A307_로_옮긴_글의_옛_슬러그는_모든_칸_404이고_새_슬러그는_판정_함수와_같다」.
- **P2F-6** 숨김 → 공개 목록·건수·검색에서 빠지고 A-307 에는 남는다. 보이기 → 돌아온다. 고정 → 공개 목록 1쪽 맨 앞. 삭제 → 첨부 파일까지 사라진다. — **결과(2-F)**: `PostsModApiTest` 「P2F_6_숨기면_공개_목록_건수_검색_게시판_안_q_단건_댓글_첨부에서_빠지고_A307_에는_남으며_보이면_돌아온다」·「P2F_6_고정하면_공개_목록_1쪽_맨_앞이고_풀면_제자리다」·「P2F_6_삭제는_댓글_첨부_행과_첨부_파일까지_지운다」.
- **P2F-7** 남의 글 삭제·이동이 작업 로그에 남고 요약에 제목·본문이 없다. — **결과(2-F)**: `PostsModApiTest` 「P2F_7_동작은_글마다_한_행이고_요약에_제목과_본문이_없다」·「P2F_5_양쪽_범위가_있으면_옮겨지고_post_move_요약이_from_to_이다」.
- **P2F-8** A-307 목록을 100행씩 이전·다음으로 끝까지 넘기고, 질의 수가 쪽마다 같다. 통합 검색 한 쪽의 질의 수가 결과 수와 무관하다(NFR-105, 익명·로그인 요청자 둘 다). — **결과(2-F)**: `PostsModApiTest` 「P2F_8_A307_목록은_100행씩_이전_다음으로_끝까지_넘기고_질의_수가_쪽마다_같다」(관리 경로라 로그인 요청자만 — 1.2 결과), `SearchApiTest` 「P2F_8_통합_검색_한_쪽의_질의_수는_결과_수와_무관하다_익명과_로그인_둘_다」·「게시판_안_q_한_쪽의_질의_수는_결과_수와_무관하다_익명과_로그인_둘_다」.
- **P2F-9** 원문 80-roadmap.md Phase 2 기준 ①~③(필드 → 폼·목록 E2E, 첨부 4중 검증, 목록 질의 수 상수)의 시험 이름 대조표가 `docs/decisions.md` 에 있고 모두 통과한다. ④(sitemap)는 Phase 4 로 적는다. — **결과(2-F)**: `docs/decisions.md` 「Phase 2-F 구현 결과」의 「P2F-9 대조표」.
- **P2F-10** E2E: 머리글 검색 칸에서 키보드로 찾고 결과에서 글로 간다. — **결과(2-F)**: `e2e/search.spec.ts` 「방문자가 머리글 검색 칸에서 키보드로 찾고 결과에서 글로 가며, 320px 에서 가로 스크롤이 없다」(`PublicShell` 에서 검색 칸을 빼는 변이로 Red — 머리글 searchbox 없음).

---

## 8. 2-G 회원 프로필 항목(FR-215) — `V19__user_fields.sql`

### 8.1 범위

`user_fields`·`users.custom_fields`, A-406, P-103 가입(세 갈래)·P-108 내 정보의 동적 칸(2-C 의 검증기·부품), A-402 상세의 값 표시(읽기 전용, 검토 반영 13). FR-212 탈퇴는 Phase 3(BQ1).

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
| `GET /api/admin/users/{id}`(A-402) | 그대로(`@AdminPermission(USER_UPDATE)`) | — | + `customFields:[{key, label, type, value}]`(지금 정의된 항목만, 정의 순) | 그대로 |

- **결과(2-G)**
  - JSON 칸은 요청·응답 모두 snake_case 다 — 가입·내 정보 요청 `custom_fields`, A-402 응답 `custom_fields`, 422 키 `custom_fields`·`custom_fields.<키>`, 정의 칸 `sort_order`. 표의 `customFields`·`showInList` 는 Java 이름이다.
  - 응답 코드 집합(OpenAPI): A-406 목록 200·401·403·429, 만들기 201·400·401·403·409·422·429(만들기에는 404 가 없다), 수정 204·400·401·403·404·409·422·429, 삭제 204·401·403·404·429. 공개 정의 200, 내 값 GET 200·401, 내 값 저장 204·400·401·403·422. 가입 성공은 세 갈래 모두 204 다.
  - 스키마 이름: `UserFieldItem`·`UserFieldList`·`UserFieldInput`(A-406, `show_in_list` 없음), `ProfileField`·`ProfileFieldList`(공개 정의 — 칸 다섯, `id`·`sort_order` 없음. 2-C `PublicField` 와 이름이 달라 합쳐지지 않는다), `MyFields`·`MyFieldsInput`, `UserFieldValue`(`value` 는 형을 묶지 않는다 — 생성 형 `unknown`). 만들기 응답은 `UsersController.Created` 를 다시 쓴다.
  - 처리기 자리: A-406 은 `admin/UserFieldsController`, 공개 정의·내 값은 `account/ProfileFieldsController`(`auth/MeController` 가 아니다 — 검증기를 `account` 가 쓴다).

### 8.4 규칙

- 정의 검사는 2-C 와 같고, 예약 키는 `id`·`email`·`password`·`display_name`·`is_active`·`is_admin`·`email_verified_at`·`custom_fields`(원문 19 A-406 「계정 기본 항목」), 키 중복은 409(전역 유일).
- 값은 `CustomFields.merge` 하나로 검증한다 — **모르는 키는 조용히 버린다**(원문 19 A-406 「스키마에 없는 키가 P-103·P-109 로 들어와도 거부하지 않고 조용히 버린다 … 거부하면 폼에 무엇이 더 실렸느냐로 정상 요청이 422 가 된다」, 검토 반영 13 — S-20 을 되돌렸다). 2-G 가 `merge` 에 `boolean dropUnknown` 인자를 더한다(2-C 의 글 호출은 `false` — BQ18 의 422 그대로). 버린 키는 저장되지 않는다 — 쓰는 길이 이 함수 하나라 대량 할당 방어(원문 14 3절 규칙 2)는 그대로다. 키 꼴이 아닌 키도 버린다.
- **가입**: 세 갈래(링크·비밀번호·인증 끔) 모두 기존 칸 검사 뒤 `customFields` 를 검증하고, 실패하면 422 로 계정을 만들지 않고 메일도 보내지 않는다. 계정 유무를 드러내지 않는 기존 응답 규칙(1-E3)은 그대로다 — 검증은 계정 조회보다 앞이다. 기존 주소로의 가입(가입 시도 알림 갈래)은 값을 저장하지 않는다.
- **P-108**: `POST /api/me/fields` 는 본인 행만(`WHERE id = actor.id`) 고친다. 필수는 병합 결과로 본다. 표시 이름 API(`/api/me/display-name`)는 그대로다.
- 정의를 지워도 회원 값은 남는다(원문 14 3절 규칙 4). 관리자 생성(A-402)·설치는 프로필 칸을 받지 않는다.
- **A-402 상세의 값 표시**(검토 반영 13): 원문 13 A-406 「A-401 목록의 추가 열도 여기서 정해진다」는 운영자가 회원 값을 본다는 뜻이다. 가장 작은 노출로 A-402 상세(`user.update` — A-406 정의와 같은 권한, 시드에서는 admin 만)에 **지금 정의된 항목의 값만** 읽기 전용으로 싣는다(지운 정의의 값은 싣지 않는다 — S-26 과 같다). 값은 텍스트 노드로만 그린다(`url` 은 `linkHref` 를 지난 것만 링크). A-402 에서 값을 고치지 않는다(원문 19 A-406 「회원별 값 — 여기서 받으면 정의 화면이 남의 정보를 바꾸는 창구가 된다」).
- A-401 목록 열(`show_in_list`)은 두지 않는다 — 주 세션 결정(검토 반영 13). 원문 기능을 줄인 것이라 15절에 적는다. 넣으려면 `user_fields.show_in_list` 열(마이그레이션)·A-401 질의·목록 화면이 필요하다.
- **결과(2-G)**(「사용자 확인 전」은 Ruling 후보)
  - 정의 검사는 `BoardFieldsController.errors` 를 `shared/CustomFields.defErrors(…, reserved)` 로 옮겨 두 화면이 함께 쓴다(문구·칸 이름 그대로, `BoardFieldsApiTest` 무수정 통과). 정의 개수 상한은 없고 A-406 은 쪽을 나누지 않는다(사용자 확인 전 — 원문 A-406·2-C 와 같다).
  - `merge(…, dropUnknown)`: 참이면 키 꼴이 아닌 키와 정의에 없는 키를 **값과 상관없이** 건너뛴다 — `null` 을 보내도 그 키의 옛 값은 지워지지 않는다. 객체가 아닌 입력(`"x"`·`[1]`·`1`)은 `dropUnknown` 이어도 422 `errors.custom_fields` 이고(사용자 확인 전), 정의된 키의 형 위반(NUL·짝 없는 서로게이트 포함)·필수는 그대로 422 다.
  - 가입: 검증 자리는 칸 검사 바로 뒤, BCrypt·INSERT 앞이다(「계정 조회보다 앞」의 계정 조회는 `INSERT … ON CONFLICT DO NOTHING` 이다). 칸 오류와 항목 오류는 422 하나의 `errors` 맵에 함께 온다(사용자 확인 전). 링크 갈래도 값을 검증·저장한다. 기존 주소는 `ON CONFLICT (email) DO NOTHING` 이 그대로 「값을 저장하지 않는다」다.
  - **16 KiB 와 ON CONFLICT 의 실제 순서**: 가입 값이 PG jsonb 텍스트로 16,385바이트(압축 JSON 으로는 16,384)면 새 주소·기존 활성·기존 비활성 모두 같은 422 `errors.custom_fields` 「16,384바이트 이하」이고 행이 늘지 않는다 — PostgreSQL 18 이 CHECK 를 ON CONFLICT 판정보다 먼저 본다(시험으로 확인). 그래서 INSERT 앞에 미리 재는 길((나)안)은 넣지 않았다. INSERT 예외가 메일 일감보다 앞이라 일감도 없다.
  - 내 정보 GET 은 지금 정의된 키의 값만 싣는다(사용자 확인 전 — S-26·S-34 와 같다). 같은 회원의 동시 저장은 나중에 쓴 쪽이 이긴다(`ponytail:`, 2-C 해석 9 와 같다).
  - 정의를 지운 뒤 같은 키로 다시 만들면 옛 값이 되살아난다 — 값 보존의 귀결이다(2-C 최종 검토 M-4 와 같은 부류, 11절). 지우기 확인 문구가 「회원이 넣은 값은 남고 화면에만 보이지 않습니다」를 말한다.
  - 남의 주소(아직 계정이 없는 주소)로 가입하면 가입자가 넣은 표시 이름·회원 항목 값이 그 계정 행에 남는다. 링크 갈래는 주인이 메일 링크로 비밀번호를 정할 때, 비밀번호 갈래는 주인이 P-104 → P-105 로 가져갈 때 그 값을 물려받는다. 기존 주소에는 저장되지 않는다. 받아들인다는 기록은 1-E 스펙·결정 문서에 없다 — **사용자 확인 전**(결정 문서 「Phase 2-G 구현 결과」 Ruling 후보 1).

### 8.5 화면

A-406 `/admin/user-fields`(`UserFieldsPage.tsx`, 메뉴 「회원 항목」, `user.update` — 2-C `BoardFieldsPage` 와 같은 모양). 가입(`SignupPage.tsx`)과 `/me`(`MePage.tsx`)에 `CustomFieldsForm`. A-402 상세(`UserDetailPage.tsx`)에 「회원 항목」 읽기 전용 목록(라벨·값).

- **결과(2-G)**(사용자 확인 전)
  - A-406: `BoardFieldsPage` 의 본문을 `features/admin/FieldDefsPage.tsx` 의 `FieldDefsPage({ kind, boardId })` 로 꺼내 두 화면이 함께 쓴다. 갈래마다 다른 것은 파일 안 표 하나(API 넷·쿼리 키·예약 키·「목록에 보임」 칸·문구)다. 회원 쪽은 게시판 설정 링크와 「목록에 보임」 칸이 없고 `show_in_list` 를 보내지 않는다. 메뉴 「회원 항목」은 「사용자」 바로 뒤다.
  - 가입: 폼은 사이트 설정과 정의(`["user-fields"]`)가 모두 온 뒤 그린다. 정의 읽기에 실패하면 항목 없이 그린다(서버가 막는다). 항목 칸은 비밀번호(링크 모양은 표시 이름) 칸 뒤, 「가입」 단추 앞이다. 고른 항목이 없으면 `custom_fields` 칸 자체를 보내지 않는다. 머리 줄 문구는 「회원 항목이 바뀌었습니다. 새로 고침하세요」(`CustomFieldsForm` 의 선택 prop `changed`).
  - 내 정보: 표시 이름 폼 아래 h2 「회원 항목」, 단추 「회원 항목 저장」, 알림 「회원 항목을 저장했습니다」. 쿼리 키는 `["me", "fields"]` — 로그인·로그아웃이 지우는 `["me"]` 아래다. 정의가 없으면 절이 없고, 읽기 실패는 `role` 없는 글자 「회원 항목을 불러오지 못했습니다」다. 저장 성공 뒤 다시 읽은 값으로 폼을 새로 연다.
  - A-402: 계정 `<dl>` 바로 뒤 h3 「회원 항목」과 `<dl>`(라벨 `dt`, 값 `dd` — 2-C `CustomFieldValue`). 값이 없으면 절이 없다.

### 8.6 완료 기준

- **P2G-1** E2E: A-406 에서 필수 `select` 항목을 더하면 가입 화면에 나오고, 가입한 회원의 `/me` 에 그 값이 보이며 고칠 수 있다. — **결과(2-G)**: `e2e/user-fields.spec.ts` 「관리자가 A-406 에서 필수 고르기 항목을 더하면 가입 화면에 나오고, 가입한 회원이 내 정보에서 그 값을 보고 고치며, 320px 에서 가로 스크롤이 없다」(`SignupPage` 에서 `CustomFieldsForm` 을 빼는 변이로 Red — 「지역 (필수)」 칸 없음).
- **P2G-2** 예약 키(`email` 등) 422, 같은 키 409 다. 가입·`/me` 저장의 모르는 값 키(지운 정의의 키, 키 꼴이 아닌 키 포함)는 오류 없이 지나고(201·204) 저장되지 않는다. 같은 `merge` 의 글 호출은 여전히 422 다(P2C-2 그대로). — **결과(2-G)**: 성공은 가입·`/me` 모두 204 다(201 없음). `UserFieldsApiTest` 「P2G_2_예약_키_여덟과_키_꼴_타입_라벨_선택지_순서_검사는_422_이고_행이_없다」·「P2G_2_같은_키는_409_이고_수정으로_다른_항목의_키로_바꿔도_409_동시에_만들면_하나만_201」·「P2G_2_내_정보_저장의_모르는_키와_꼴이_아닌_키는_204_이고_저장되지_않는다」, `SignupApiTest` 「P2G_2_가입의_모르는_키와_꼴이_아닌_키는_204_이고_저장되지_않으며_정의된_값은_저장된다」, `CustomFieldsTest` 「dropUnknown_은_모르는_키와_꼴이_아닌_키를_오류_없이_버리고_옛_값을_남긴다」·「dropUnknown_이어도_객체가_아닌_입력과_정의된_키의_형_위반_필수는_422」, `PostsApiTest` 「P2C_2_모르는_키는_custom_fields_점_키이고_꼴이_아닌_키는_custom_fields_이며_형_위반은_422」(그대로).
- **P2G-3** 가입 세 갈래 모두 필수 항목이 빠지면 422 이고 계정·메일 일감이 생기지 않는다. 항목 정의가 없으면 `customFields` 없는 요청이 지금처럼 지난다(1-E3 시험 단언 변경 없음). — **결과(2-G)**: `SignupApiTest` 「P2G_3_세_갈래_모두_필수_항목이_빠지면_새_주소와_기존_주소가_같은_422_이고_행_메일_BCrypt_가_없다」·「가입_값_16385바이트는_새_주소와_기존_주소_모두_같은_422_이고_16384는_204」, 1-E3 가입 시험 단언 무변경(바뀐 것은 레코드 칸이 는 `direct`·`toString` 시험의 생성자 인자뿐).
- **P2G-4** 정의를 지워도 회원 값이 남고, `/me` 저장에서 그 키를 보내지 않아도 남는다. — **결과(2-G)**: `UserFieldsApiTest` 「P2G_4_정의를_지워도_회원_값이_남고_없는_id_의_수정_삭제는_404」·「P2G_4_정의를_지워도_값이_남고_내_정보_저장이_그_키를_보내지_않아도_남는다」.
- **P2G-5** `/me` 저장 본문의 `id`·`email`·역할 칸은 읽지 않는다. 남의 값은 바뀌지 않는다. — **결과(2-G)**: `UserFieldsApiTest` 「P2G_5_내_정보_저장_본문의_id_email_역할_칸은_읽지_않고_남의_값은_그대로다」.
- **P2G-6** `user.field_*` 행이 남고 값은 남지 않는다. NOT_TARGETS 에 셋이 있다. — **결과(2-G)**: `UserFieldsApiTest` 「P2G_6_정의_변경_셋이_user_field_행으로_남고_요약은_키뿐이며_라벨_선택지_값이_없다」, `ReauthTargetsTest` 「관리자_경로의_GET_이_아닌_처리기는_모두_분류되고_표의_키는_모두_있다」.
- **P2G-7** `GET /api/user-fields` 가 익명에게 정의만 주고 어떤 회원 값도 없다. — **결과(2-G)**: `UserFieldsApiTest` 「P2G_7_익명_GET_api_user_fields_는_정의만_주고_회원_값이_없다」(로그인 요청자에게도 같은 몸).
- **P2G-8** 동적 폼은 2-C 와 같은 부품이다(새 타입 분기를 만들지 않는다 — 컴포넌트 시험이 같은 부품을 두 곳에서 그린다). — **결과(2-G)**: `CustomFieldsForm.test` 「P2G_8_가입과_내_정보는_같은_부품을_쓰고_타입_분기를_새로_만들지_않는다」, `SignupPage.test` 「정의가_있으면_필수_고르기_칸을_그리고_고른_값을_custom_fields_로_보낸다」·`MePage.test` 「회원_항목이_있으면_지금_값으로_채워_보이고_고친_칸만_보낸다」(둘 다 `#cf-0`).
- **P2G-9** A-402 상세가 지금 정의된 항목의 값을 글자로 보인다(값 `<img src=x onerror=alert(1)>` 가 글자, `url` 값 `javascript:x` 는 링크가 아니다 — 컴포넌트 시험). 지운 정의의 값은 응답에 없다. `user.update` 없는 요청자는 403 이고, A-401 목록 응답에는 값이 없다. — **결과(2-G)**: `UserFieldsApiTest` 「P2G_9_A402_상세는_지금_정의된_항목의_값만_정의_순으로_싣고_지운_정의의_값은_없다」·「P2G_9_A402_상세는_user_update_가_없으면_403_이고_A401_목록에는_값이_없다」, `UserDetailPage.test` 「P2G_9_회원_항목_값은_글자로만_그리고_url_은_linkHref_를_지난_것만_링크」.

---

## 9. 스펙이 정한 해석(결정 문서가 비워 둔 자리)

| # | 해석 | 이유 |
|---|---|---|
| S-1 | 읽기 조각은 `auth/BoardAccess`, 머리 CTE 로 바인드 둘을 고정 | `ActorQuery` 상수 재사용, `auth → board` import 없음, 바인드 순서 실수 방지 |
| S-2 | 조정 모드 권한은 경로마다 하나(A-307·309 `post.moderate`, A-308 `comment.moderate`) | BQ11 ② 「또는」을 경로별로 읽었다(원문 19 A-307~309) |
| S-3 | 공개 쪽 쓰기(수정·삭제 포함)도 공개 술어를 먼저 지난다 — 숨긴 자기 글, 못 읽게 된 게시판의 자기 글·댓글은 수정·삭제 404 | 숨김은 조정자 몫(원문 19 P-205 「노출은 A-307 영역」), 쓰기 응답으로 존재가 새지 않게 |
| S-4 | 범위 조정 API 는 `@RequiresPermission(ADMIN_ACCESS)` + `anyBoard` 검사 | authority 가 전역만이라 `@AdminPermission(POST_MODERATE)` 로는 범위 조정자가 막힌다 |
| S-5 | Q20 R2(활성화)의 대상 쪽은 `held` — 전역 + 사용자 역할의 범위 행, `anonymous`·`member` 의 범위 행은 빼고(1.3). 요청자 쪽은 전역 | **검토 반영 3 으로 바뀜**(처음은 「전역으로 비교」). 결정 4.3-1 ① 이 전역으로 정한 것은 authority(요청자 쪽)이고 대상 쪽은 정하지 않았다. BQ13 의 역할 부여 R2 와 같게 센다 |
| S-6 | `/api/me` 의 `can` 은 `anyBoard` 전체 — 회원은 `post.read` 등이 true | BQ15 (다) 「전역 또는 어느 게시판에서든」 문언 |
| S-7 | `covers` 를 `Actor` 로 옮긴다 | 프리셋(board)이 같은 함수를 쓰되 `board → admin` import 를 만들지 않는다 |
| S-8 | 게시판 슬러그 64자, 페이지 예약어 목록을 쓰지 않음, 바꿀 수 있음 | 원문 3-2, `/board/` 아래 이름 공간, 페이지와 같은 동작 |
| S-9 | 쪽·정렬 값은 고쳐 받고 오류를 내지 않는다, 쪽 크기는 요청에서 받지 않는다 | 원문 W2-08 「절삭」, 원문 12 「마지막 너머는 마지막」 |
| S-10 | 조회수 제한기는 전용 인스턴스, 키 상한 20,000 | `hourlyLimiter` 상한 공유가 가입을 막는다 |
| S-11 | 관문 403 문구, 지점 넷, 수정은 관문 밖, 404 가 관문보다 앞 | BQ26 목록, 존재 비누설 |
| S-12 | `allow_secret` 끈 게시판의 `secret: true` 는 422, 기존 비밀글은 그대로 비밀 | 조용히 바꾸지 않는다, 비밀을 풀지 않는다 |
| S-13 | A-307 에 「수정」 동작 없음. A-308 은 「수정」을 둔다(5.4) | **검토 반영 13 으로 바뀜**(처음은 A-308 에도 없었다). 결정 2-F 행은 A-307 만 다룬다(네 동작). A-308 수정을 뺄 근거가 결정에 없어 원문 19 A-308 대로 되살렸다 |
| S-14 | `allow_comments` 끔은 작성만 막는다 | 데이터를 숨기지 않는 가장 작은 동작 |
| S-15 | **본인** 댓글 삭제(P-210)는 DELETE → FK 위반이면 툼스톤(자동 커밋 문장 둘). A-308 일괄 삭제는 한 트랜잭션에서 `FOR UPDATE OF c`(id 순) → 답글 DELETE → 최상위는 `EXISTS(자식)` 로 행 삭제·툼스톤을 가른다(5.4) | 본인 삭제는 댓글 하나라 확인-지우기 사이 경쟁 없음. **A-308 쪽은 검토 반영 4 로 바뀜** — 자동 커밋 문장 둘로는 「하나라도 걸리면 아무것도 지우지 않는다」를 지킬 수 없고, 트랜잭션 안의 FK 위반은 트랜잭션을 중단시킨다 |
| S-16 | 올리기 한도 시간당 60(사진·첨부 합산), 설정 키로 바꿀 수 있음 | BQ8 「값은 2-E 스펙」 |
| S-17 | 첨부 저장 경로 `attachments/YYYY/MM/<uuid>` | `media/` 와 같은 뿌리, 갈래 분리 |
| S-18 | 디스크 삭제 실패는 작업 로그가 아니라 WARN | BQ24 「경고만」, 원문 A-309 는 로그 — 경로를 사용자 행에 남기지 않는다 |
| S-19 | 공개 목록 부분 인덱스에 `INCLUDE (is_secret, author_id)` | BQ2 (라)의 술어가 표를 읽으면 원문 실측(Index Only Scan 13ms)이 무너진다 |
| S-20 | 2-G: 모르는 키는 조용히 버린다(`merge` 의 `dropUnknown`), A-402 상세에 값 표시(읽기 전용), `show_in_list`·A-401 열 없음 | **검토 반영 13 으로 바뀜**(처음은 모르는 키 422·A-402 표시 없음). 원문 19 A-406 의 이유(거부하면 정상 요청이 422)에 답하지 못해 원문대로 되돌렸다. A-401 열은 주 세션 결정으로 뺐다(15절) |
| S-21 | `user_fields` 에 선택형 ⇔ 선택지 CHECK 를 바로 건다 | 새 표라 원문 00023 의 NOT VALID 사정이 없다 |
| S-22 | `RichEditor` 를 2-B 에서 `shared/ui` 로 옮기고 2-E1 에서 올리기를 함수 prop 으로 | 두 기능이 쓰는 부품은 shared(요청서 5절) |
| S-23 | 검증기·동적 폼을 2-C 에서 shared 에 둔다 | 2-G 가 재사용 — 옮기는 diff 를 만들지 않는다 |
| S-24 | 게시판 응답 칸·`can` 키는 그 API 가 생기는 단계에서 더한다 | 「표의 칸은 그 칸을 쓰는 단계가」와 같은 원칙 |
| S-25 | 익명의 `can.write` 는 늘 거짓 | 비회원 쓰기는 범위 밖(개요 1.5) |
| S-26 | 글 보기의 `customFields` 는 지금 정의된 키만 | 원문 「표시만 중단」 |
| S-27 | 공개 메뉴 판정은 `lower(url)` 이 `/board/<slug>` 로 시작하는 내부 링크만 | 절대 주소(`https://내도메인/board/x`)는 판정 밖 — 한계 11절 |
| S-28 | A-304·A-305·A-306 에 페이지 나누기 없음 | 게시판·필드 수는 작다(`ponytail:` 수백이면 나눈다) |
| S-29 | 관리 동작의 「보인다」 = 공개 모드 술어 또는 조정 술어를 지난다. 보이지 않는 대상은 없는 대상과 같은 404(`*.denied` 는 남김), 보이는 대상의 범위 밖은 403. 여러 id 는 404 가 403 보다 앞 | 검토 반영 2 를 구현할 수 있는 모양으로 — P2D-3·P2F-5 의 403(공개 게시판 발행 글)을 지키면서 비밀글·숨긴 글·못 읽는 게시판이 응답으로 갈리지 않게 |
| S-30 | 조정 목록의 `?board=` 가 없는·조정할 수 없는 게시판이면 같은 200 빈 목록, UUID 꼴이 아니면 400(기존 `ApiErrors`) | 검토 반영 5 「없는 게시판과 같은 응답」. 따로 찾는 질의를 두지 않는다 — 조정 가능 게시판 CTE 의 WHERE 하나 |
| S-31 | A-308 수정은 한 댓글씩 `POST /api/admin/comments/{id}`, 툼스톤은 409, 성공은 작업 로그에 남기지 않는다(거절만) | 원문 19 A-308 은 복수 id 에 본문 하나라 여럿을 같은 본문으로 고칠 이유가 없다. 원문 15 7절 표는 「남의 댓글 삭제」만 적는다 |
| S-32 | A-307 이동 대상 게시판도 S-29 규칙 — 읽지도 조정하지도 못하면 없는 게시판과 같은 404, 읽을 수 있지만 조정 못 하면 403 | 게시판 존재도 「못 읽음 = 없음」(1.2) |
| S-33 | A-308 일괄 삭제는 답글을 먼저 지운 뒤 최상위의 자식 유무를 본다 — 같은 요청에 부모와 그 답글 전부가 있으면 부모도 행 삭제 | 자식 없는 툼스톤을 남기지 않는다. 문장 수는 그대로(집합 문장 셋) |
| S-34 | A-402 상세의 회원 값은 지금 정의된 항목만, 읽기 전용, `user.update` | 가장 작은 노출(검토 반영 13). 지운 정의의 값은 S-26 과 같게 숨긴다 |
| S-35 | 첨부 형식 판별은 파일 이름 힌트 없이, 저장 `mime_type` 은 확장자마다 대조표가 정한 한 값(선언 값을 저장하지 않는다) | 이름 힌트를 주면 내용 검사가 확장자 검사가 된다. 선언 값을 저장하면 비표준 MIME 이 내려받기 응답으로 돌아간다 |

---

## 10. 위험과 시험 대응

| # | 위험 | 대응·시험 |
|---|---|---|
| R2-1 | 범위 부여가 전역으로 새는 이행(`board_id` 를 모르는 SQL), 또는 이행이 기존 요청을 깨는 것(전역 부여가 없는 회원의 집계가 NULL → 500) | SQL 넷을 V13 과 같은 PR(2-A1), P2A-1 이 첫 시험, P2A-2·3·9 |
| R2-2 | 비공개·비밀·숨김이 목록·건수·단건·검색·댓글·첨부·갤러리·메뉴·`can` 중 한 곳으로 샌다 | 술어 조각 하나(1.2), 시험 표 하나(1.6), `@BoardScope` 대조 |
| R2-3 | 시험 표가 구현과 같은 조각으로 기대값을 내 항진이 된다 | 독립 판정 함수(입력은 함수 안 글자 — `Permission`·`Preset`·DB 를 읽지 않는다) + 손으로 쓴 표 셋(P2A-10) |
| R2-4 | 허용 방향의 조용한 실패 — 방문자 칸을 안 켜면 모든 공개 게시판 404 | P2A-5(2-A1, 변이로 Red 확인)·P2A-12(2-A2) |
| R2-5 | 범위 조정자가 관리 경로 보안 층에서 막히거나, 반대로 전역 표시로 범위가 무시된다 | S-4, 시험 표 C 행(전역 `admin.access` 포함) |
| R2-6 | 조회 키가 공유 제한기 상한을 채워 가입·재설정이 막힌다 | 전용 인스턴스(P2B-7) |
| R2-7 | 깊은 쪽 목록이 비밀글 술어 때문에 표를 읽는다 | INCLUDE(P2B-14), Phase 끝 측정에서 Heap Fetches 확인 |
| R2-8 | 큰 상한 경로가 익명·권한 없는 요청에도 열린다 | 정확한 꼴 정규식(P2E-4·P2E-13), 권한 뒤 읽기(P2E-12) |
| R2-9 | 20 MiB 를 힙에 싣거나 디스크를 채운다 | 스트리밍 임시 파일, 계정 한도(P2E-2·P2E-16), `min-free` 503, 글당 10(행 잠금, P2E-11) |
| R2-10 | 사진 처리 두 장이 동시에 펼쳐진다(512MB 전제), 썸네일이 메모리를 더 쓴다 | 공용 자리 하나(P2E-1). 썸네일 메모리는 Phase 끝 측정 |
| R2-11 | XSS — 첫 회원 UGC | 글: 정화 + `RichHtml`, 댓글·필드·첨부 이름: 텍스트 노드(P2C-9·P2D-4), `url` 필드: `LinkCheck`·`linkHref` |
| R2-12 | JSONB 대량 할당 | 쓰는 길이 `CustomFields.merge` 하나(P2C-2), 모르는 키 422 |
| R2-13 | A-307 이동·폼의 `board_id` 로 범위를 빠져나간다 | 양쪽 범위(P2F-5), 글 폼은 `board_id` 를 받지 않는다(P2B-3) |
| R2-14 | 첨부 다운로드가 부모 글을 다시 보지 않는다(원문 15 8절 1순위) | P2E-9, 대조 시험이 그 메서드를 요구 |
| R2-15 | 첨부 이름의 헤더 주입 | 저장 때 제어 문자 422, `filename*` 인코딩(P2E-14) |
| R2-16 | 게시판·글 삭제와 동시 올리기가 고아 파일을 남긴다 | 받아들인다(원문 「고아 파일이 고아 행보다 낫다」). 정리 경로 없음 |
| R2-17 | Q20 활성화 R2 가 대상의 **범위** 부여를 세지 않으면 범위 조정 권한만 가진 비활성 계정을 그 권한 없이 다시 열 수 있다. 반대로 `any_board` 로 세면 `member` 의 범위 방문자 부여 때문에 아무 회원도 다시 열지 못한다 | **막았다**(검토 반영 3): 셋째 집계 `held`(1.3, S-5). P2A-8 이 두 방향을 변이로 본다 |
| R2-18 | 시험 표 규모(HTTP 수천 번)가 시험 시간을 키운다 | 고정 데이터 한 번, 컨테이너 하나. 커지면 경로 열을 단계 클래스로 나누되 판정 함수는 하나 |
| R2-19 | 요청마다 `count(*)`(50만 건 183ms, 원문 실측) | `ponytail:`(3.4), Phase 끝 측정 |
| R2-20 | 검색 흔한 낱말 비용(원문 957ms) | `ponytail:`(7.3), Phase 끝 측정 **결과(2-F)**: 검색 문장 여섯(`SearchController.COUNT`·`PAGE`, `PostsController.COUNT_Q`, `Sort` 셋의 `q` 문장 `searched`)이 생성 열 술어 `p.search_vector @@ to_tsquery('simple', ?)` 를 담고 `to_tsvector(` 를 다시 계산하지 않는다(`SearchApiTest` 「검색_술어는_생성_열_search_vector_를_쓴다」 — 구조 시험, GIN 을 쓸 수 있는 꼴). 실행 계획 시험은 두지 않았고(주 세션 Ruling) 비용은 Phase 끝 측정에서 본다. 검색 요청 한도는 없다(`ponytail:`) |
| R2-21 | 공개 메뉴 응답이 요청자마다 달라져 캐시하면 샌다 | 공개 API 는 `no-store`(Q22). Phase 4 CDN 설정에서 다시 본다 |
| R2-22 | 조회수·올리기 한도가 프록시 뒤에서 한 IP 로 뭉친다 | D86 1.12(Phase 4 배포 전 필수) 목록에 조회수 키를 더한다 |
| R2-23 | 마이그레이션 번호가 머지 순서와 어긋난다 | 순서 고정(0.3), Flyway `outOfOrder` 기본값은 구현 때 확인 |
| R2-24 | 공개 쓰기 편집기가 목록·보기 묶음에 섞인다 | lazy 경계, 표지 E2E(P2B-11) |
| R2-25 | 주소의 슬러그와 글 id 가 따로 판정돼, 쓸 수 있는 게시판의 슬러그로 다른 게시판의 글에 댓글·첨부를 단다(`comment.write`·`allow_*` 를 주소의 게시판으로 판정) | 주소 묶음(1.2), 판정은 글의 게시판. 「다른 슬러그」 열(1.6)·P2B-4·P2D-7·P2E-12·P2F-5 |
| R2-26 | 관리 경로의 403 이 보이지 않는 비밀글·숨긴 글·못 읽는 게시판의 존재를 알린다 | 1.7 ⓒ 404(S-29), 시험 표 조정 모드의 「동작」 칸(P2D-3·P2D-9·P2E-17·P2F-5) |
| R2-27 | A-308 일괄 삭제와 글 삭제 CASCADE 가 같은 댓글들을 다른 순서로 잠가 교착한다 | 받아들인다(`ponytail:`, 5.4) — PostgreSQL 이 한쪽을 `40P01` 로 끊고 500, 재시도 없음. 잦아지면 글 삭제가 댓글을 id 순으로 먼저 잠근다. **결과(2-D)**: 교착이 실제로 난다 — 원시 연결이 나중 댓글을 잠근 동안 작성자의 HTTP 글 삭제 CASCADE 가 기다리고, 원시 연결이 먼저 댓글을 잠그면 앱 쪽이 `40P01` 로 끊겨 HTTP 500 이며 재시도하지 않는다. 롤백 뒤 글·댓글은 그대로다(`CommentLockTest` 「글_삭제_CASCADE_와_A308_잠금이_엇갈리면_한쪽이_40P01」). 운영에서 두 쪽 모두 앱 연결이면 먼저 검출한 쪽이 500 이라는 것은 추정이다. **결과(2-D 최종 검토 M-1)**: 둘째 경로가 있다 — 본인 댓글 삭제의 NO ACTION 검사와 A-308 `LOCK`(답글 id < 부모 id)이 엇갈린다(재현 확인). 같은 500, 재시도 없음(5.4) **결과(2-F)**: A-307 은 대상 글을 id 순으로 잠근다(`PostsModApiTest` 「A307_은_대상_글을_id_순으로_잠근다」). A-307 `delete` 의 CASCADE 가 댓글을 id 순이 아닌 순서로 잠그는 창은 같은 부류이고 일괄 삭제(글 100개)가 그 창을 넓힌다 — 받아들인다(`ponytail:`, 재시도 없음, 시험 없음). 2-F 가 새로 연 A-305 게시판 삭제·A-307 이동 경쟁은 (나)로 고쳤다(7.3 결과, 「게시판_삭제와_겹친_이동은_옮긴_글의_첨부_파일을_지우지_않는다」·「이동과_대상_게시판_삭제가_겹쳐도_교착이_아니다」) |

## 11. 알려진 한계(받아들인 것)

- 사진 공개 범위: 비밀글·지운 글의 본문 사진(썸네일 포함)도 주소를 알면 열린다(사용자 답, 원문 GAP-33). 주소를 얻는 길은 그 글을 읽을 권한뿐이다.
- 저장하지 않고 떠난 글의 사진, 삭제 실패로 남은 첨부 파일은 정리하지 않는다.
- 조회수는 비정상 종료 때 최대 30초 몫을 잃고, 재시작하면 같은 IP 의 중복 억제가 풀린다.
- 공개 메뉴 숨김은 `/board/<slug>` 내부 링크만 본다(S-27).
- 표시 이름의 방향 문자(`Cf`) 사칭은 그대로다(BQ25, `ponytail:` — 신고가 생기면 가입·A-402·P-108 검증을 함께 좁힌다).
- 댓글은 쪽을 나누지 않는다. A-304~306 도 나누지 않는다(S-28).
- 2-G 의 회원 값은 A-401 목록에 보이지 않는다 — A-402 상세에서만 본다(S-20·S-34).
- 2-G 의 회원 항목 정의를 지운 뒤 같은 키로 다시 만들면 회원 값이 되살아난다(값 보존의 귀결 — 2-C 최종 검토 M-4 와 같은 부류, 사용자 확인 전).

## 12. Review Focus — 구현 계획이 시험으로 옮길 입력

1. **시험 표 하나**(1.6): 경로 열이 PR 마다 는다. 기대값은 독립 판정 함수(입력은 함수 안 글자 — `Permission`·`Preset`·DB 를 읽지 않는다), 그 함수는 손으로 쓴 표 셋(게시판 읽기·공개 모드 글·조정 모드 글)으로 검증. R9 로 효력 없어야 할 행과 비활성 계정 I 가 고정 데이터에 있다. 「다른 슬러그」 열. 관리 동작의 거절 칸(403·404·`*.denied`). `@BoardScope` 처리기 ↔ 표 대조. A-307·A-308 의 숨김·비밀 칸 따로. 첨부 다운로드 행의 메서드 이름 고정.
2. **SQL 넷**(1.4): `ActorQuery` 세 집계(전역·`any_board`·`held`), ROLES 의 (키, 범위) 모음과 R2 의 키 셈이 다르다는 것을 시험으로 드러낸다(P2A-7). 활성화 R2 의 두 방향(P2A-8). 범위·전역 빼기가 서로를 지우지 않는다(P2A-3). 집계가 NULL 이 되지 않는다(P2A-9). 기존 시험 무변경(P2A-4).
3. **허용 방향**(P2A-5·P2A-12): 방문자 칸 변이로 Red 를 확인한다.
4. **PR 별 WARN 집합**(1.5): `GuardCheckTest` 가 집합을 정확히 단언한다.
5. **질의 수**(NFR-105): 2-B 의 시험 하나에 2-C·2-D·2-E1·2-E2 가 열을 더해도 수가 같아야 한다(P2B-1·P2C-8·P2D-8·P2E-6·P2E-19). 익명과 로그인 요청자 둘로 돈다(1.2).
6. **판정 순서**(1.10): 401 → 404(존재·주소 묶음·1.7 ⓒ) → 403(관문·1.7 ⓑ) → 409(상태) → 429 → 503 → 413/415/422. 예외 셋(대상과 무관한 권한 검사·봉투 모양이 먼저, 첨부 10개 409 는 잠금 안 맨 끝). 올리기는 본문을 읽기 전 — 각 경계에 시험 하나.
7. **경쟁**: 슬러그 중복(P2A-17), 첨부 개수(P2E-11), 첨부 ②~⑪ 사이 이동(P2E-12), 본인 댓글 삭제(P2D-2), A-308 일괄 삭제와 답글(P2D-13), 생성 롤백(P2A-14).
8. **바뀌는 기존 시험**(스펙 변경이며 단언 완화가 아니다): `ReauthTargetsTest`(분류·`state()` 해시), `GuardCheckTest`(WARN 집합), `MenusApiTest`(새 시험 추가 — 기존 「바이트까지 같다」는 게시판 링크 없는 데이터라 그대로), `MediaApiTest`(썸네일·공용 자리), `RequestSizeLimitTest`(예외 경로), 1-E3 가입 시험(2-G, 단언 무변경 확인), **`MigrationTest`**(검토 반영 8 — 줄은 확인했다):
   - 판 목록 `containsExactly("1", …, "12")`(75행)과 마지막 판 `getLast()).isEqualTo("12")`(272행) — 마이그레이션이 있는 PR 마다(2-A1 V13 … 2-G V19) 그 번호로 바뀐다.
   - 권한 수 `containsExactly("20")` 여섯(144·213·241·253·299·331행) — 2-A1(V13)에서 28 로. 144행 위 주석(「… 까지 20」)도 고친다.
   - editor 권한 수 `hasSize(6)`(148행) — 2-A1 에서 13(`admin.access` + `page.*` 다섯 + 원문 15 2.5 의 게시판 ● 일곱). 같은 시험의 `admin`·`member`·`anonymous` 「전역 부여 없음」(149~151행)은 그대로 지난다(◐ 는 게시판이 생길 때 프리셋이 넣는다).
   - **`MeTest.can_의_키가_권한_열이다`**(84행): `can` 의 키 20개를 정확히 단언한다 — 2-A1 에서 게시판 키 여덟을 더한다. 같은 클래스의 편집자·운영자 시험은 나열한 키만 보므로 그대로 지난다(편집자 시험 이름의 「만」은 2-A1 뒤 사실과 어긋난다 — 이름도 고친다).
   - 확인한 나머지: `RolesApiTest` 의 권한 목록 단언은 `Permission.values().length` 라 그대로 지난다. 프런트 시험의 `can` 은 `Record<string, boolean>` 고정 데이터라 영향이 없다(grep 확인).

## 13. 알려진 미결·구현 때 확인

- **새 의존성(BQ23)**: 2-E2 첫 Task(6.4). 실패하면 사용자 확인 — 이 스펙의 유일한 조건부 사용자 확인이다. 프런트는 새 의존성이 없다(추정 — react-hook-form·zod·Tiptap 그대로).
- **PostgreSQL 판**: `UNIQUE NULLS NOT DISTINCT` 는 PG 15 이상이다. 이 저장소는 이미 `pg_input_is_valid`(`OperationLog`, PG 16 이상 — 구현 때 공식 문서로 확인)를 쓰므로 최소 판을 올리지 않는다(추정). 최소 판 선언이 문서에 없다 — 배포 문서(Phase 4)에 적을 일이다.
- **FK 검사의 잠금 모드**(5.4): 답글 INSERT 의 FK 검사가 부모 행에 `FOR KEY SHARE` 를 잡는다는 것은 추정이다. 2-D 에서 `pg_locks` 로 확인하고 P2D-13 의 경쟁 시험이 실제 동작을 단언한다. — **결과(2-D): 사실이다.** `pg_locks` 는 행 잠금의 모드를 보이지 않아 둘로 봤다. ① `NOWAIT` 충돌: 커밋 전 답글 INSERT 의 부모 행에 다른 연결의 `FOR NO KEY UPDATE NOWAIT` 는 지나고 `FOR UPDATE NOWAIT` 는 `55P03` — 그 둘을 가르는 모드는 `FOR KEY SHARE` 뿐이다. ② 표 수준: 그 연결이 `comments` 에 `RowShareLock` 을 가졌다. A-308 1단계(`FOR UPDATE OF c`) 뒤의 답글 HTTP 는 FK 검사에서 A-308 커밋까지 기다리고(`pg_locks` 의 기다림 1), 부모가 행 삭제되면 422 `errors.parent_id`, 툼스톤이 되면 201 이다. 거꾸로 FK 검사를 먼저 마친 답글이 있으면 A-308 이 그 커밋을 기다리고 부모는 툼스톤이다. 시험: `CommentLockTest` 넷(「답글_INSERT_의_FK_검사는_부모_행에_FOR_KEY_SHARE_를_잡는다」 외 셋).
- `substring(… FROM '…(?:…)…')` 의 비포획 묶음과 `lower()` 비교(2.3) — **결과(2-A2): 캡처 묶음이 비포획 묶음보다 앞이라 `substring` 은 슬러그를 돌려준다. 꼴 변형·대문자 시험(`MenusApiTest`)이 실제 동작을 단언하고 `lower(` 빼기 변이가 Red** —, Spring `ContentDisposition` 의 `filename*` 인코딩(6.5), Flyway `outOfOrder` 기본값, `to_tsquery` 접두 질의의 조사 처리(P2B-14 로 재확인 — **결과(2-B): `to_tsquery('simple','게시판:*')` 가 「게시판을 …」 글을 찾는다. `MigrationTest` 「P2B_14_…」**), 브라우저 선언 MIME(6.4 대조표의 출처).
  - **결과(2-E2) — Spring `ContentDisposition` 의 `filename*`**: 7.0.10 은 `filename="<ASCII 대체>"; filename*=UTF-8''<퍼센트 인코딩>` 을 낸다. 대체 꼴은 NFD 로 푼 비 ASCII 글자를 `_` 로, 따옴표를 `\"` 로 바꾼 값이고 헤더 값은 ASCII 뿐이다(실제 값은 6.5 결과, `AttachmentsApiTest` 「P2E_14_내려받기는_…」이 `ContentDisposition.parse` 로 원래 이름을 되찾는다).
  - **결과(2-E2) — 브라우저 선언 MIME**: 결정 문서 「Phase 2-E2 첫 Task」의 「선언 MIME 출처」(Chromium·Firefox 소스, MDN). csv 는 두 브라우저 모두 `text/csv`, zip 의 `application/x-zip-compressed` 는 MDN 이 출처다. Windows 레지스트리 기본 연결과 Safari(WebKit) 표는 미확인이다.
- **결과(2-C) — 커스텀 필드 총량은 PG 가 잰다**: 4.4 의 「16,384바이트를 넘으면 422 (DB CHECK 전에)」는 Java 로 미리 재지 않는다. CHECK 는 `octet_length(x::text)` 이고 PG jsonb 텍스트는 `": "`·`", "` 에 공백을 넣어 Jackson 압축 출력보다 길다 — 압축 바이트로 재면 경계의 값이 DB 에서 500 이 된다. V15 의 두 CHECK 에 이름을 달고(`posts_custom_fields_shape`·`board_fields_options_shape`), 쓰기의 `23514` 가운데 그 이름인 것만 422 로 바꾼다(글 `errors["custom_fields"]` 「16,384바이트 이하」, 필드 `errors.options` 「선택지가 너무 깁니다(4,096바이트 이하)」). 선택지 총량은 스펙의 빈칸이었다(1~50개 × 1~100자가 4,096바이트를 넘는다). 시험: `PostsApiTest` 「압축_JSON_으로는_이하지만_PG_텍스트로는_넘는_값도_422」, `BoardFieldsApiTest` 「선택지_50개_한글_100자는_500_이_아니라_422」.
- 시험 전용 트리거로 INSERT 를 실패시키는 방법(P2A-14)이 Testcontainers 고정 데이터와 섞이지 않는지. 비활성 계정 I 의 세션을 경로마다 여는 방법이 로그인 한도에 걸리지 않는지(1.6). — **결과(2-A1): 걸리지 않는다.** 경로마다 SQL 활성 → 로그인 → SQL 비활성 → 요청이고, 시험 기동이 로그인 한도를 100000 으로 올려 둔다(정의 API 열 요청 60·로그인 14). **트리거(2-A2)**: `BoardsApiTest` 「P2A_14_범위_부여_INSERT_가_실패하면…」이 시험 함수·트리거를 만들고 그 시험의 `finally` 에서 `DROP TRIGGER`·함수를 지운다 — 다른 시험·고정 데이터와 섞이지 않는다.

## 14. 측정·문서·보안 점검

- **측정**: 하위 단계 중에는 재지 않는다. 2-G 뒤 Phase 2 끝 측정 한 번 — 부하에 게시판 경로를 넣을지(BQ10), 썸네일 메모리(R2-10), 목록 깊은 쪽·`count(*)`·검색(R2-7·19·20), 익명 질의(개요 4.5-11)를 그때 정한다. Phase 1 의 S6·S7·M7 「미실행」 조건(Docker VM swap)이 다시 걸릴 수 있다.
- **문서**: PR 마다 부록 A·B 의 처리 칸(FR-501~515·FR-705·FR-215, P-203~214·A-304~309·A-406)을 그 행을 구현한 PR 이 고친다. FR-510·511 행은 「Phase 4(사용자 답 Q2)」, FR-212 는 「Phase 3(BQ1)」. 9절 해석과 검토 반영은 `docs/decisions.md` 「Phase 2 스펙 해석(S-1~S-28)과 검토 반영」에 옮겼다.
- **보안 점검**: PR 마다 원문 86-security-performance-checklist.md 의 닿는 행(1.14·2.2·2.6·2.9·3.7·4.1·4.2·4.5·4.8·4.11·4.14·7.3·7.5·7.11~7.14)을 Java·React 판으로 대조한다(요청서 7절).

## 15. 결정 문서·원문과 어긋난 곳

처음 판은 「없음」이라 적었지만 독립 검토에서 원문 기능을 줄인 곳 둘과 결정을 잘못 읽은 곳 하나가 나왔다. 검토 반영(2026-12-07)으로 고친 뒤의 상태를 적는다.

1. **원문 기능을 줄였던 두 곳 — 되돌렸다**
   - S-13: A-308 「수정」을 뺐었다. 결정 2-F 행(네 동작)은 A-307 만 다루므로 A-308 을 줄일 근거가 없었다. 원문 19 A-308 대로 2-D 에 되살렸다(5.4). A-307 「수정」은 결정 2-F 행대로 없다.
   - S-20: 2-G 의 모르는 키를 422 로 했었다. 원문 19 A-406 의 이유(거부하면 폼에 무엇이 더 실렸느냐로 정상 요청이 422)에 답하지 못했으므로 원문대로 버린다(8.4). 운영자는 A-402 상세에서 값을 본다(원문 13 A-406 연계, 가장 작은 노출).
   - **남은 줄이기 하나**: A-401 목록 열(`show_in_list`, 원문 13 A-406 「A-401 목록의 추가 열」)은 주 세션 결정으로 두지 않는다.
2. **Q20 활성화 R2(S-5·R2-17) — 결정을 잘못 읽었다**: 처음 판은 「결정 4.3-1 ① 문언 때문에 대상 쪽도 전역」이라 적었다. 4.3-1 ① 이 전역으로 정한 것은 authority(요청자 쪽)뿐이고 대상 쪽은 정하지 않았다. 대상 쪽은 `held` 로 센다(1.3 — 4.3-1 ① 을 정교화하는 Ruling, BQ13 과 같은 방향). 「셋째 집계가 필요해 주 세션이 고를 일」이던 비대칭은 없어졌다.
3. **PR 나눔(Ruling — 결정 「단계마다 PR 하나」의 정교화)**: 2-A·2-E 를 PR 둘씩으로. 그 결과 (가) 2-G 마이그레이션이 V18 에서 V19 로 (나) BQ17 의 「2-A 에서 쓰는 것」(`board.view`·`board.manage`)은 2-A2 가 끝나야 맞고, 2-A1 뒤 WARN 집합에 둘이 더 있다 (다) 결정 표의 2-F 의존 「2-E」는 2-E2 다 (라) BQ23 첫 Task 는 2-E2 의 첫 Task 다.
4. **사용자 승인 스펙의 문장을 좁힌다(0.2)**: 1-A 스펙(머리말 「설계 전체」 사용자 승인) 3.4 76행 「공개 API 는 읽지 않는다」 — 게시판·메뉴 공개 API 는 로그인 요청자의 세션과 `ActorQuery` 를 읽는다. 익명 무질의, `/api/health` 무질의, 「공개 API 마다 DB 를 치지 않는다」(1-A 8절 시험)는 그대로다. BQ11 은 익명 쪽만 적었고 로그인 쪽은 적지 않았다. 결정 문서 기준 2(「사용자 승인은 뒤집지 않았다」)에 닿으므로 **사용자에게 알릴지 주 세션이 고른다**.
5. **그대로 두는 비대칭 둘**
   - BQ18 과 2-G: 글의 모르는 커스텀 필드 키는 422(BQ18 (가)), 회원 항목은 버린다(S-20). 원문 A-406 의 이유는 글에도 그대로 있다(쓰기 폼을 연 사이 필드를 지우면 정상 저장이 422). 결정을 바꾸지 않고 적어 둔다.
   - BQ23 의 선언 MIME 검사는 원문에 없다(원문 60 「클라이언트가 보낸 `Content-Type` 을 믿지 않는다」, `content/upload.go` 는 확장자와 내용 판별만 본다). 6.4 대조표가 받아들이는 선언 집합을 정하고, 흩어지면 주 세션에 올린다.
