# 부록 A. 요구사항(FR·NFR) 처리표

ondolith `docs/10-requirements.md` 의 FR·NFR 행을 기계적으로 뽑았다. 요구사항 문장·완료 기준의 단일 출처는 원문이다.

- 행 수: FR 115 + NFR 33 = 148(2026-11-14 ondolith 가 FR-720~725 를 더해 6행, 2026-11-21 빠져 있던 FR-726·727 을 더해 2행 추가). 원문이 2026-11-16·17 에 더한 FR-728~730 은 아직 옮기지 않았다. 요청서의 대조 개수 151 에는 영역 색인 행 11개(`FR-1xx`~`NFR-4xx`)가 섞여 있었다.
- 「처리」: 그대로 / 재설계(결정됨, 메모에 근거) / 재설계(결정 필요) / 사용자 승인 후 제외. 「그대로」는 요청서의 사전 표시가 없는 행의 기본값이고, 각 Phase 스펙에서 다시 본다.

| ID | 요구사항 | 우선 | Phase | 처리 | 메모 |
|---|---|---|---|---|---|
| FR-101 | 미설치 상태로 기동하면 모든 요청이 `/install`로 유도된다 | 필수 | 0 | 재설계 | D-3 재작성 문장 승인(`docs/decisions.md`). 미설치면 설치 API 만 있고 SPA 가 설치 화면으로 보낸다 |
| FR-102 | 설치 폼에서 DB 접속정보·관리자 계정·사이트 이름을 받는다 | 필수 | 0 | 그대로 |  |
| FR-103 | 마이그레이션은 바이너리에 내장되어 자동 실행된다 | 필수 | 0 | 재설계 | embed+goose → Flyway 무료판(NFR-303 결정, `docs/decisions.md`) |
| FR-104 | 첫 관리자 계정을 생성한다 | 필수 | 0 | 그대로 |  |
| FR-105 | 설정 파일을 기록하고 설치 완료로 표시한다 | 필수 | 0 | 그대로 |  |
| FR-106 | 설치 후 재시작 없이 운영 모드로 전환된다 | 필수 | 0 | 재설계 | 같은 프로세스 안의 컨텍스트 교체(Phase 0 스펙 2.3) |
| FR-107 | 설치 실패 시 원인을 사용자에게 그대로 보여준다 | 필수 | 0 | 그대로 |  |
| FR-108 | 이미 사용 중인 DB에 덮어쓰지 않는다 | 필수 | 0 | 그대로 |  |
| FR-109 | 설치 마법사가 콘솔 토큰을 요구하지 않는다 | 필수 | 0 | 그대로 |  |
| FR-110 | 설정 파일이 깨졌을 때 설치 모드로 되돌아가지 않는다 | 필수 | 0 | 그대로 |  |
| FR-201 | 이메일+비밀번호 로그인 | 필수 | 1 | 그대로 | 1-A 구현(`LoginTest`: 없는 계정·틀린 비밀번호·비활성·72바이트 초과가 같은 401) |
| FR-202 | 서버측 세션 (`scs` + `pgxstore`) | 필수 | 1 | 그대로 | 1-A: Spring Session JDBC. 세션에는 사용자 ID·authAt 만 |
| FR-203 | 로그아웃 시 세션을 파기한다 | 필수 | 1 | 그대로 | 1-A 구현(`SPRING_SESSION` 행 삭제 시험) |
| FR-204 | 로그인 시 세션 ID를 재발급한다 | 필수 | 1 | 그대로 | 1-A 구현(심은 쿠키·재로그인 시험, CSRF 토큰도 교체) |
| FR-205 | 역할 기반 접근 제어(RBAC) | 필수 | 1 | 그대로 | 1-A: 표·시드·판정·기동 점검·R9. 역할 관리 화면은 1-B, 게시판 범위는 Phase 2 |
| FR-206 | ~~회원 레벨 개념 병행~~ | 폐기 | – | 그대로 | 원문에서 폐기된 행. 폐기 유지 |
| FR-207 | 비밀번호 재설정 (이메일) | 선택 | 1 | 그대로 | 1-E2: P-104 `/password/reset`(어느 주소에나 같은 204, IP 시간당 3) → 메일 링크 `/password/new#토큰` → HttpOnly 쿠키 옮기기 → P-105(30분 1회, 세션을 만들지 않음). 관리자 생성은 링크 방식, A-402 강제 재설정(`user.reset_password`). 시험: `PasswordResetApiTest` 「있는_주소_없는_주소_비활성_주소에_같은_204」·「옮기기는_토큰을_쓰지_않는다_두_번_204」·「같은_토큰으로_동시에_두_번_보내면_204_는_하나」·「성공하면_그_계정의_세션은_401_새_비밀번호로_로그인_204_옛_비밀번호_401_세션을_만들지_않는다」, `PasswordResetLimitTest` 「큐가_넘쳐도_응답이_같고_WARN_한_줄_넷째부터는_있는_주소_없는_주소_모두_429」, `PasswordResetTest`, `ResetPasswordApiTest` 「활성_대상은_204_해시가_비고_세션이_끊기고_재설정_메일이_간다_요약_mail_queued」, `UsersApiTest` 「만든_계정은_링크로_정한_비밀번호로_로그인되고_역할이_없다」, `PasswordResetPage.test`·`PasswordNewPage.test`, E2E `password.spec`·`users.spec` |
| FR-208 | 소셜 로그인 (`goth`) | 선택 | 1 | 그대로 | goth → Spring 의 OAuth2 클라이언트 등 |
| FR-209 | 관리자 경로 rate limiting | 필수 | 1 | 그대로 | 1-A 구현. **CloudFront 뒤 실제 IP 판정은 Phase 4 배포 전 필수**(D86 1.12) |
| FR-210 | 회원가입 | 필수 | 1 | 그대로 | 1-E3: `/signup`(P-103) 세 갈래 — 인증 켬 ∧ 링크 방식(기본, 메일 링크에서 비밀번호를 정함)·켬 ∧ 비밀번호 방식(가입 폼 비밀번호 + 확인 링크)·인증 끔(가입 폼 비밀번호, 곧바로 로그인). 새 주소·중복·비활성 중복에 같은 204, 세션을 만들지 않음, IP 시간당 5, 발급은 발송 스레드. 시험: `SignupApiTest`, `SignupLimitTest`, `SignupPage.test`, E2E `signup.spec` |
| FR-211 | 내 정보 조회·수정 | 필수 | 1 | 그대로 | 1-E4: `/me` 표시 이름(P-108), `/me/password` 비밀번호 변경(P-109 — 매번 현재 비밀번호, 재인증 버킷 공유, 다른 세션 끊김), 이메일 변경 없음(EQ21). 시험: `MeApiTest` 「역할_없는_회원은_204_이고_api_me_의_display_name_이_바뀐다」·「로그인_직후에도_현재_비밀번호_없이는_422」·「재인증을_틀린_비밀번호로_5번_보낸_뒤_맞는_P109_는_429」·「성공하면_다른_세션은_401_이_세션은_새_ID_로_이어지고_새_CSRF_토큰」, `MePage.test`·`MePasswordPage.test`, E2E `me.spec` |
| FR-212 | 회원 탈퇴 | 선택 | 2 | 그대로 |  |
| FR-213 | 소셜 계정 연결·해제 | 선택 | 1 | 그대로 |  |
| FR-214 | 이메일 인증 | 필수 | 1 | 그대로 | 1-E3: A-201 「이메일 인증 필수」(기본 켬, 끄는 저장은 재인증). 켬이면 확인 전 로그인은 대조 뒤 403 + 확인 메일 재발송(계정 시간당 3), 비밀번호 방식 확인은 `/verify`(P-112, 토큰 + 가입 비밀번호, 24시간 1회). V12 가 1-E 이전 계정의 인증 시각을 채운다. 시험: `LoginTest`, `VerifyApiTest`, `EmailVerificationTest`, `MigrationTest`, `VerifyPage.test`, E2E `signup.spec` |
| FR-215 | 회원 프로필 항목 정의 | 필수 | 2 | 그대로 | 2-G 구현(`V19__user_fields.sql`): A-406 정의 API 넷(`user.update` — 시드에서는 관리자만, 재인증 대상 아님) — 키 꼴·타입 여덟·선택지는 2-C 와 같은 검사(`CustomFields.defErrors`), 예약 키 여덟(`id`·`email`·`password`·`display_name`·`is_active`·`is_admin`·`email_verified_at`·`custom_fields`), 키는 전역 유일(409), 정의를 지워도 값은 남는다. 공개 정의 `GET /api/user-fields`(정의만). 값(`users.custom_fields`, 16,384바이트)은 가입 세 갈래(BCrypt·INSERT 앞 검증, 기존 주소는 저장 안 함)와 내 정보 `POST /api/me/fields`(본인 행만)에서 `CustomFields.merge(…, dropUnknown)` 로만 쓴다 — 모르는 키는 조용히 버린다(글은 422 그대로). A-402 상세에 지금 정의된 항목의 값(읽기 전용). A-401 목록 열(`show_in_list`)은 없다(S-20). 작업 로그 `user.field_*` 셋(요약은 키). 시험: `UserFieldsApiTest`, `SignupApiTest`, `CustomFieldsTest`, `UserFieldsPage.test`·`SignupPage.test`·`MePage.test`·`UserDetailPage.test`, E2E `user-fields.spec` |
| FR-216 | 공개 폼 스팸 방지 | 필수 | 6 | 그대로 |  |
| FR-217 | 회원가입 닫기 | 필수 | 6 | 그대로 | 1-E3(U-E1 승인으로 앞당김): A-201 「회원가입 받지 않음」 — 가입 POST 가 다른 검사보다 먼저 403, 로그인 화면·공개 머리글의 「회원가입」 링크가 사라짐. 이미 보낸 가입 링크·확인 링크·비밀번호 찾기는 그대로 된다. 시험: `SignupApiTest` 「가입을_닫으면_세_갈래_모두_403_이고_행이_늘지_않으며_다른_검사보다_먼저」, `VerifyApiTest` 「가입을_닫아도_가입_링크_P105_P104_로그인_403_재발송은_된다」, E2E `signup.spec` 「가입 닫기: …」 |
| FR-218 | 아이디 저장 | 선택 | 6 | 그대로 |  |
| FR-301 | 기본 테마는 바이너리에 내장된다 | 필수 | 1 | 재설계 | D-1 (가) 런타임 토큰·레이아웃으로 결정. 1-D: 내장 `default`·`dark` 는 코드 상수(재설계, DB 행 없음) |
| FR-302 | 디스크의 사용자 테마가 내장 테마를 오버라이드한다 | 필수 | 1 | 재설계 | D-1 (가) 런타임 토큰·레이아웃으로 결정. 1-D: 사용자 정의 테마는 내장 키를 덮어쓰지 못한다(409) — 사용자 확인 U7 |
| FR-303 | 테마 교체에 재컴파일·재시작이 필요 없다 | 필수 | 1 | 재설계 | D-1 (가) 런타임 토큰·레이아웃으로 결정. 1-D: `settings.theme.active` 한 행을 바꾸면 다음 요청부터(`ThemesApiTest`, E2E `theme.spec`) |
| FR-304 | 코어가 템플릿 함수맵을 제공한다 | 필수 | 1 | 사용자 승인 후 제외 | D-1 (가) 런타임 토큰·레이아웃으로 결정. 함수맵은 없어진다(D-1 영향표로 승인). 1-D: 함수맵 없음(승인대로) |
| FR-305 | 테마에 비즈니스 로직을 넣을 수 없다 | 필수 | 1 | 재설계 | D-1 (가) 런타임 토큰·레이아웃으로 결정. 1-D: 선언은 닫힌 어휘 데이터뿐(`ThemeSpecTest`) |
| FR-306 | 개발 모드에서 템플릿 캐시를 끈다 | 필수 | 1 | 재설계 | D-1 (가) 런타임 토큰·레이아웃으로 결정. 1-D: 해당 없음(템플릿이 없고 서버는 요청마다 읽는다) |
| FR-307 | 테마 업로드(zip) | 선택 | 2 | 재설계 | D-1 (가) 런타임 토큰·레이아웃으로 결정. 1-D: JSON 선언 한 파일(zip 아님), 재인증·`theme.upload`(admin 만) 유지 — 사용자 확인 U3 |
| FR-308 | 테마가 요구하는 템플릿 목록이 문서화된다 | 필수 | 1 | 재설계 | D-1 (가) 런타임 토큰·레이아웃으로 결정. 1-D: 요구 어휘는 1-D 스펙 3절, 없는 칸은 `base` 의 내장 값으로 폴백 |
| FR-309 | 테마 정적 자산(CSS·JS·이미지)을 서빙한다 | 필수 | 1 | 재설계 | D-1 (가) 런타임 토큰·레이아웃으로 결정. 1-D: 테마 자산 없음(U13) |
| FR-310 | 테마의 로고·파비콘 | 선택 | 6 | 재설계 | D-1 (가) 런타임 토큰·레이아웃으로 결정. 1-D: 후속(U2) |
| FR-311 | 테마가 관리자 화면을 선언한다 (`admin.json`) | 필수 | 6 | 재설계 | D-1 (가) 런타임 토큰·레이아웃으로 결정. 1-D: 후속(U1) — 선언 v1 은 `screens` 를 거부한다 |
| FR-312 | 테마 템플릿이 실패하면 잘린 페이지 대신 500 과 코어 내장 오류 화면이 나간다 | 필수 | 6 | 재설계 | D-1 (가) 런타임 토큰·레이아웃으로 결정. 1-D: 깨진 값은 기본 테마로 대체(200), 렌더가 던지면 오류 경계의 고정 화면(1-D2) |
| FR-313 | 부팅 때 활성 테마의 `requires` 를 검사한다 | 필수 | 6 | 재설계 | D-1 (가) 런타임 토큰·레이아웃으로 결정. 1-D: 내보낼 때 검사(`requires` 가 코어보다 높으면 기본 테마), A-202 가 「선택됨」·경고를 보인다(U7) |
| FR-401 | 정적 페이지 CRUD | 필수 | 1 | 그대로 | 1-C1 은 API 만: 목록(A-301, 쪽당 50)·상세·작성·수정·삭제(A-302), 권한 `page.view`·`page.create`·`page.update`·`page.delete`(`PagesApiTest`). 1-C2 화면: A-301 목록(`PagesPage`)·A-302 작성·수정(`PageEditPage`), 메뉴 「페이지」는 `page.view`. 상세 GET 은 `page.view` 로 바꿨다(원문 D19:2632 는 `page.update`, 1-C2 스펙 16절 1 — 역할 에이전트 결정, 사용자 확인 전). 고칠 권한이 없으면 편집기 대신 공개 렌더러로 본문을 보인다(`PageEditPage.test`, E2E `editor.spec` 「쓰기에서 공개까지」) |
| FR-402 | 슬러그 기반 URL | 필수 | 1 | 그대로 | 1-C1 구현: 공개 화면 `/:slug` + `GET /api/pages/{slug}`, 형식 `^[a-z0-9][a-z0-9-]*$` 1~100자(한글 슬러그 없음), 중복 409, 예약어 24개는 작성·수정 422·발행 409(`SlugTest`·`ReservedSlugsTest`·`PagesApiTest`, E2E `pages.spec`). 없는 주소는 SPA 「찾을 수 없습니다」 + noindex(문서 상태 200, HTML 404 는 Phase 4) |
| FR-403 | 초안/발행 상태 | 필수 | 1 | 그대로 | 1-C1 구현: 발행·발행 취소(A-303, `page.publish`), 초안은 비로그인뿐 아니라 로그인한 편집자에게도 공개 조회 404. 발행된 페이지의 수정·슬러그 변경에 `page.publish` 도 요구한다(원문과 다르다, 1-C1 스펙 17절 1 — 역할 에이전트 결정, 사용자 확인 전)(`PagesApiTest` 「초안은_익명_로그인_모두_404」·「발행_권한_없는_역할은_발행된_페이지를_고칠_수_없다_403」). 1-C2: 발행 요청에 승인자가 읽은 `updated_at` 을 싣고 그사이 바뀌었으면 409(「읽은_뒤_본문이_바뀌면_발행이_409_이고_상태와_기록이_그대로」, E2E 「I-2: 승인자…」). 발행본 삭제에 `page.publish` 도 요구한다(원문 D19:2635 와 다르다, 1-C2 스펙 16절 3 — 역할 에이전트 결정, 사용자 확인 전)(「page_delete_만_가진_역할은_발행된_페이지를_지울_수_없다_403_이고_행과_기록이_그대로」). 발행·발행 취소·삭제는 A-302 화면의 확인 대화상자이고 발행 대화상자에 본문 미리보기가 있다(원문 A-303 은 따로 주소) |
| FR-404 | 페이지별 템플릿 지정 | 선택 | 1 | 그대로 | 1-D2: 코어가 만든 모양 셋(`default`·`wide`·`centered`), 발행본의 변경은 `page.publish`(역할 에이전트 결정, 사용자 확인 전 — U6) |
| FR-405 | 메뉴 관리 | 필수 | 1 | 그대로 | 1-C4 구현: A-204 API 넷(목록·추가·수정·삭제, 권한 `menu.manage` 는 operator 에게만)과 화면 `/admin/menus`(트리 목록·추가·고치기 폼·삭제 확인에 하위 메뉴 수), 공개 `GET /api/menus`(세션 무관, 내보낼 때 링크 재검사)와 모든 공개 화면의 머리글 사이트 메뉴·바닥글 사이트 이름 한 줄(`PublicShell`·`SiteMenu`). 트리는 전역 advisory 잠금 아래 순환·깊이 10·서브트리 높이를 검사한다. **메뉴 100개 상한(추가에만)은 원문에 없는 정책값이고, 바닥글 한 줄·`/login` lazy(1-C 결정 Q21 을 바꿈)와 함께 역할 에이전트 결정 — 사용자 확인 전**(1-C4 스펙 18절). 방문자 권한별 숨김(FR-405 뒷부분)은 **2-A2 구현**: 요청자가 읽을 수 없는 게시판 링크(`/board/<slug>`, 대소문자·꼴 변형 포함)와 그 자식을 공개 메뉴에서 뺀다 — 질의 하나의 술어, 같은 권한이면 같은 바이트(Phase 2 BQ7, `MenusApiTest`·`BoardReadMatrixTest` 메뉴 열). 로그인·로그아웃이 화면의 메뉴 캐시를 다시 읽는다. 끌어 놓기·깨진 링크 표시도 미룬다. 시험: `MenusApiTest`·`MigrationTest`(V7)·`ReauthTargetsTest`, `MenusPage.test`·`SiteMenu.test`·`PublicShell.test`·`AdminLayout.test`, `tests/html-sinks.test.sh`, E2E `menus.spec` |
| FR-501 | 관리자에서 게시판을 생성·설정한다 | 필수 | 2 | 그대로 | 2-A2 구현: A-304 목록(부여 행 수, 0 이면 「부여 없음 — 관리자만 봅니다」)·A-305 만들기(이름·주소·모양·쪽당 글 수, 프리셋 셋 공개·회원전용·비공개 — 같은 트랜잭션에서 범위 부여 행, 프리셋 R4)·수정(슬러그 변경 가능)·삭제(재인증, 범위 부여 CASCADE, 메뉴는 그대로 — BQ24). 권한 `board.view`·`board.manage`, 작업 로그 `board.*` 넷. 2-B: A-304 글 수, A-305 비밀글 허용·삭제 대화상자의 글 수(글은 CASCADE). 게시판 칸·댓글·첨부 설정은 2-C 이후. 시험: `BoardsApiTest`·`PresetTest`·`ReauthTargetsTest`, `BoardsPage.test`·`BoardEditPage.test`. 2-E2: A-305 「파일 첨부 허용」(`allow_attachments`, 새 게시판 기본 끔 — 사용자 확인 전), 게시판 삭제가 그 게시판 글의 첨부 파일 실물까지 지운다 |
| FR-502 | 게시판별 커스텀 필드 스키마를 정의한다 | 필수 | 2 | 그대로 | 2-C 구현: A-306 필드 정의 API 넷(`board.manage`, 재인증 대상 아님) — 키 `^[a-z][a-z0-9_]{0,31}$`·예약 키 다섯, 타입 여덟, 선택형 선택지 1~50개 × 1~100자(총량 4,096바이트는 DB CHECK 를 422 로), 같은 키 409, 키·타입을 바꾸거나 지워도 글의 값은 남는다. 작업 로그 `board.field_*` 셋(요약은 키, 타입이 바뀌면 ` type_changed` — 라벨·선택지·값 없음). V15 `board_fields`·`posts.custom_fields`(GIN 없음 — 필드 정렬·필터 없음, BQ4). 시험: `BoardFieldsApiTest`·`CustomFieldsTest`, `BoardFieldsPage.test` |
| FR-503 | 템플릿이 필드 스키마를 읽어 폼·목록을 동적 렌더링한다 | 필수 | 2 | 그대로 | 2-C 구현: 정의 API 의 `fields` 로 쓰기·수정 폼(`CustomFieldsForm`, 타입별 분기 하나, 이름·id 는 정의 순번), 목록(목록 표시 필드는 제목 아래 「라벨 값」 줄 — 사용자 확인 전)·보기(지금 정의된 키만)가 코드 수정 없이 그린다. 값은 글자로만, `url` 은 `linkHref` 를 지난 것만 링크. 글의 `custom_fields` 는 `CustomFields.merge` 하나로만 쓰인다(모르는 키 422 — BQ18, 보내지 않은 키는 그대로, 총량 16,384바이트). 시험: `PostsApiTest`·`BoardReadMatrixTest`, `CustomFieldsForm.test`·`CustomFieldValue.test`·`features/boards` 시험, E2E `fields.spec` |
| FR-504 | 글 CRUD | 필수 | 2 | 그대로 | 2-B 구현: 목록·보기·쓰기·본인 수정·삭제(P-203~P-207). 본문은 서버가 정화해 저장하고 평문(`body`, 50,000자)을 함께 둔다. 읽기 판정은 SQL 술어 하나(게시판 읽기 ∧ 공개 모드 글, 주소 묶음). 인증 전 계정의 작성은 403(BQ26). 조회수는 전용 제한기 + 30초 모아 쓰기(BQ21). 시험: `PostsApiTest`·`BoardReadMatrixTest`, `features/boards` 시험 넷, E2E `boards.spec` |
| FR-505 | 댓글 (대댓글 포함) | 필수 | 2 | 그대로 | 2-D 구현(`V16__comments.sql`): 글 보기 아래 댓글과 한 단계 답글(P-208~210 — 작성·본인 수정·본인 삭제, 답글 있는 댓글은 툼스톤), 목록의 댓글 수, A-305 「댓글 받기」(끄면 작성만 409, 기존 댓글은 보임), 게시판 정의의 `can.comment`, A-308 조정 화면(목록·수정·일괄 삭제, 작업 로그 `comment.delete`·`comment.denied`). 비밀글·숨긴 글·못 읽는 게시판의 댓글은 목록·건수·관리 응답에 나오지 않는다(같은 읽기 술어). 속도 제한·스팸 가드·수정 이력·댓글 쪽 나누기는 없다(BQ8 (가)·Phase 6·스펙 11절). 시험: `CommentsApiTest`·`CommentsModApiTest`·`CommentLockTest`·`BoardReadMatrixTest`·`PostsApiTest`·`MigrationTest`, `Comments.test`·`CommentsModPage.test`, E2E `comments.spec` |
| FR-506 | 첨부파일 | 필수 | 2 | 그대로 | 2-E2 구현(`V18__attachments.sql`): 회원이 자기 글에 파일을 한 개씩 첨부한다(`POST /api/boards/{slug}/posts/{id}/attachments`, 본문 = 파일 바이트, 이름은 `X-File-Name`). 글마다 10개, 한 파일 20 MiB, 시간당 60(사진과 합산). 허용 확장자 아홉(jpg·jpeg·png·gif·webp·pdf·zip·txt·csv), 확장자·선언 MIME·내용 판별(`tika-core` 3.3.1, 이름 힌트 없음)이 대조표에 모두 맞아야 저장(0600 파일·0700 폴더, 서버 UUID 이름). 판별 집합의 txt·csv octet-stream 허용·csv 의 `application/vnd.ms-excel`·첨부 사진의 EXIF 유지·본문 읽기 시한 5분은 사용자 확인 전. 그 글을 읽을 수 있는 사람만 `GET /api/attachments/{id}` 로 받는다(`attachment`·`nosniff`·`no-store`). 자기 첨부 지우기, 글·게시판 삭제와 A-309 가 파일 실물까지 지운다(디스크 실패는 WARN). 시험: `AttachmentTypesTest`·`AttachmentsApiTest`·`AttachmentsModApiTest`·`BoardReadMatrixTest`·`RequestSizeLimitTest`, `PostEditPage.test`·`PostView.test`·`AttachmentsModPage.test`, E2E `attachments.spec` |
| FR-507 | 검색 | 필수 | 2 | 그대로 | 2-F 구현(마이그레이션 없음 — V14 `search_vector`·`posts_search_idx`): 공개 머리글 검색 칸 → `/search`(P-212). 읽을 수 있는 게시판의 공개 모드 글 가운데 제목·본문에 낱말이 모두 든 것(접두, `to_tsquery('simple', ?)` 바인드), 최신순 20개씩, 요약은 평문 앞 150자(하이라이트 없음). 검색어는 NFC 로 모은 뒤 글자·숫자 낱말 10개·낱말당 50 코드 포인트(연산자 글자는 구분자로 사라진다 — NFC·쪽 크기 20 은 사용자 확인 전). 낱말이 없으면 422 「검색어를 입력하세요」. 비밀글은 작성자·`post.read_secret` 보유자의 검색에만 있다(BQ28). 검색 정렬 고르기·하이라이트·검색 요청 한도는 없다(한도는 Phase 4). 시험: `SearchTermsTest`·`SearchApiTest`·`BoardReadMatrixTest`, `SearchPage.test`·`PublicShell.test`, E2E `search.spec` |
| FR-508 | 페이지네이션 | 필수 | 2 | 그대로 | 2-B 구현: 게시판 `per_page` 만 쓰고, `page` 는 고쳐 받는다(정수가 아니거나 1 미만이면 1, 마지막 너머면 마지막). 「전체 N건」은 요청마다 센다(BQ20 `ponytail:`). 화면은 쪽 번호 열 개 묶음·처음·이전·다음·마지막. 시험: `PostsApiTest` 「P2B_2_…」·「쪽_꼴_변형은…」, `Pagination.test`, E2E `boards.spec`. 2-F: 통합 검색·게시판 안 `q` 의 건수는 10,000 에서 멈추고(`capped`, 화면 「전체 10,000건 이상」) 마지막 쪽은 거기까지다. 통합 검색은 쪽 크기 20(요청에서 받지 않는다). 시험: `SearchApiTest` 「P2F_4_…」, `SearchPage.test`·`BoardListPage.test` |
| FR-509 | 목록 정렬·필터 | 선택 | 2 | 그대로 | 2-B 구현: 정렬 `latest`·`views`·`title`(허용 목록 밖은 최신), 고정 글이 먼저. 필터·검색은 2-F. 시험: `PostsApiTest` 「P2B_2_…」, `BoardListPage.test`. 2-F: 게시판 안 검색 `q`(정렬 키 그대로·고정 글 먼저, 낱말 없는 `q` 는 `q` 없음과 같다), 목록의 「게시판 안 검색」 칸, 쪽 링크·정렬 바꾸기가 `q` 를 지킨다. 고정(공지)은 A-307 `pin`·`unpin`. 시험: `SearchApiTest` 「게시판_안_q_…」·「P2F_3_게시판_안_q_…」, `BoardReadMatrixTest`, `BoardListPage.test` |
| FR-510 | `sitemap.xml` | 필수 | 2 | 재설계 | D-2 ① 서버가 HTML 껍데기에 메타를 넣는 것으로 결정 |
| FR-511 | 메타태그·OG태그 | 필수 | 2 | 재설계 | D-2 ① 서버가 HTML 껍데기에 메타를 넣는 것으로 결정 |
| FR-512 | 비밀글 | 선택 | 2 | 그대로 | 2-B 구현: 게시판 `allow_secret`(A-305), 받지 않는 게시판의 `secret: true` 작성은 422. 비밀글은 작성자와 `post.read_secret` 보유자에게만 목록·건수·단건에 있다(BQ2 (라)). 끈 게시판의 기존 비밀글 수정은 해석 11(사용자 확인 전 — 이미 비밀이면 그대로 비밀). 시험: `PostsApiTest`, `BoardReadMatrixTest`, `PostEditPage.test` |
| FR-513 | 리치 텍스트 본문 | 필수 | 1-C | 재설계(결정됨) | 에디터 재선정, 한글 IME 조합 입력 필수. 원문 Phase 6 을 1-C 로 앞당겼다(사용자 답 Q1). 편집기 Tiptap(실패하면 Lexical), 정화기 jsoup — 역할 에이전트 결정, 사용자 확인 전. 1-C1 구현: 서버 정화(저장·내보낼 때, 허용 `p br strong em h2 h3 ul ol li blockquote a img`)와 공개 표시(`RichHtml` + DOMPurify, 빌드 CSP)(`RichTextTest`·`LinkCheckTest`·`RichHtml.test`, E2E `pages.spec`). 1-C2 구현: 편집기 Tiptap 3.35.0 — 굵게·기울임·h2·h3·글머리 목록·번호 목록·인용·링크(확장 = 서버 허용 목록, 편집기 출력 = 서버 `clean` = DOMPurify 짝 시험). 한글 IME 관문 자동 시험 다섯 장면 통과(CDP 흉내, `editor.spec` 「IME I-1」~「IME I-5」), 사용자 수동 확인(맥 한글 입력기, Chrome·Safari)은 미실행. 1-C3 구현: 사진 — 편집기 `Image`(서버 꼴 주소 `/api/media/<소문자 uuid>` 만. 붙여넣은 외부·`data:` 주소와 마크다운 입력 규칙은 버린다), 대체 글 칸(`<`·`>` 가 든 `alt` 는 서버가 지운다), 「사진」 단추로 올리기(`POST /api/admin/pages/media`, `page.update`)(`PhotoTest`·`MediaApiTest`·`RichEditor.test`, E2E `editor.spec` 「사진: …」). 아직 없다: 원문의 표·유튜브·지도(허용 목록 밖), 평문 검색·요약 |
| FR-514 | 본문 사진 자동 축소·썸네일 | 필수 | 6 | 그대로 | 1-C3 에서 자동 축소를 구현했다: 긴 변 1920px(원본이 더 작으면 원본)·EXIF 방향 반영·재인코딩(EXIF 제거)·디코드 전 메모리 검사. 512MB 서버(앱 180m)에서 4000×3000 이 처리되도록 줄 단위(띠)로 읽는다(사용자 결정 7.2, `docs/decisions.md`). 점진식 JPEG 4000×3000 과 극단 폭 PNG 는 422 로 남는다. **썸네일은 Phase 2 갤러리(FR-515)에서.** 단계 칸(6)은 원문 그대로 둔다. 2-E1: 긴 변 480px 썸네일 — 본문용 결과(방향 반영 뒤)에서 한 번 더 줄여 같은 형식으로 저장(A-310·P-214 둘 다). 2-E1 앞에 올린 사진은 썸네일이 없다(채우지 않는다) |
| FR-515 | 갤러리 목록 | 선택 | 6 | 그대로 | 2-E1 구현: A-305 「목록 모양」을 「갤러리」로 두면 목록(P-203)이 카드 격자(표지 썸네일, 없으면 그림 없는 카드). 표지는 글 저장 때 정화된 본문의 첫 사진 |
| FR-601 | 상품 CRUD | 필수 | 3 | 그대로 | 3-A2 구현(`V21__products.sql`): 관리 API `/api/admin/shop/products…` — 목록(50행·`created_at DESC`·이름·주소 부분 일치·공개 거르기, 질의 하나)·상세(질의 여섯)는 `product.view`(operator 시드), 만들기·고치기·지우기는 `product.manage`. 금액은 정수 원 `BigDecimal → intValueExact`(0~2,000,000,000), 판매 중 조합의 단가(기본가 + 차액)는 상품 행 잠금 아래에서 본다. 새 상품은 숨김이고 조합 `{}` 하나가 생긴다(R-7·R-8). 주소는 페이지 규칙이고 바꿀 수 있다(R-9). 지우기는 물리 삭제이고 사진 파일도 지운다. 상품 사진(최대 10장, 첫 장이 대표)은 1-C3 처리를 지나 `products/` 에 두고, 숨긴 상품의 공개 사진은 404 다. 작업 로그 `product.*` 일곱, 가격·재고를 바꾸는 셋은 같은 트랜잭션 기록. 시험: `MigrationTest`, `MoneyTest`, `ProductsApiTest`, `ProductImagesApiTest`, `RequestSizeLimitTest`, `RateLimitTest`, `GatingTest`, 화면 `ProductsPage.test`·`ProductEditPage.test`·`ProductImages.test`, E2E `shop-products.spec` |
| FR-602 | 상품 옵션·재고 | 필수 | 3 | 그대로 | 3-A2 구현: 옵션 그룹 3개·값 1~50개·곱 500, 저장은 통째 교체이고 조합은 서버가 값의 곱으로 만든다(새 조합은 재고 0, 곱에서 빠진 조합은 판매 중지 — 행·재고는 남고 다시 열 수 없다, R-4·R-5). 상품당 조합 행 2,000(R-21). 조합 저장은 바뀐 행만, 재고는 `stock_delta` 증감 한 문장(절대값 칸은 422, 낙관적 잠금 없음 — R-6 사용자 확인 전), id 순 잠금·`CHECK (stock >= 0)`. 화면은 연결 실패·5xx 뒤 다시 읽고 조정 칸을 비운다. 시험: `OptionsTest`, `VariantsApiTest`, `ProductOptions.test`·`ProductVariants.test`, E2E `shop-products.spec` |
| FR-603 | 장바구니 | 필수 | 3 | 그대로 | 3-B 구현(`V22__carts.sql`): 공개 장바구니 API 다섯 `/api/shop/cart…`(`@PublicApi`) — 보기(늘 현재 단가, 판매하지 않는 줄은 값 없음, 합계는 `ok` 줄만, 20억 초과 `over_limit`)·담기(같은 조합 합산, 1~999, 재고 판정은 안내, 100가지)·수량(절대값)·빼기·비우기. 주인은 회원 `user_id` 또는 비회원 키(세션 속성 `ondolithj.cart_key`, 32바이트 난수 — 세션은 성공한 비회원 담기에서만 생긴다, 1-A 문장이 좁아짐 — 사용자 확인 전)이고, 주인 술어가 SQL 안이라 남의 줄은 어떤 수량이든 404 다. 익명 담기 IP 한도 둘(새 세션 분당 10·익명 전체 분당 60 — R-4). 로그인하면 비회원 장바구니를 회원 장바구니에 한 트랜잭션으로 합친다(재고·999 자르기, 새 줄은 100가지까지, 잠금 3초·실패는 삼킨다 — R-2). 마지막 담기 7일 지난 비회원 장바구니는 한 시간마다 지운다(R-3). 화면 `/cart`(storefront chunk). 시험: `CartApiTest`, `CartMergeTest`, `RevocationTest`, `RateLimitTest`, `CartPage.test`, E2E `shop-storefront.spec` |
| FR-604 | 주문 상태머신 | 필수 | 3 | 그대로 | 3-C 구현(`V23__orders.sql`): 상태 16개(원문 14 5절, 영문 코드 — CHECK 와 enum `OrderStatus` 가 같다), 허용 전이 25개의 표 하나와 비교-교환 한 문장 `OrderStatus.move`(`… WHERE id = ? AND status = ?`, 진 쪽은 거짓). 주문은 `payment_pending` 으로 시작한다. 운영 호출처는 3-D 부터(R-2). 미완결 주문(종료 넷 밖)이 있으면 shop → cms 전환이 409 다(코어 `SiteTypeController.TERMINAL`, 전환과 주문 생성은 `site.type` 행에서 줄을 선다). 시험: `OrderStatusTest`, `SiteTypeApiTest` 「P3C_2_…」·「P3C_15_…」, `OrderApiTest` 「P3C_15_…」 |
| FR-605 | PG 어댑터 인터페이스 | 필수 | 3 | 그대로 | 3-D 구현: `PaymentGateway`(승인 `confirm`·취소 `cancel`·조회 `lookup`·웹훅 검증 `verifyWebhook` — 결과는 봉인 타입 다섯, 토스 이름이 없다)와 토스 구현 `TossGateway`(JDK `HttpClient`, Basic `시크릿:`·멱등키 = 결제 행 id·연결 10초·요청 30초·본문 1 MiB, 승인 오류 49개를 거절 37·키 거부 3·불명 9 로, 조회 오류 7개, 상태 여덟 접기, 재시도 없음). `cancel` 은 선 시험까지(첫 호출 3-G), `verifyWebhook` 은 이름만(`UnsupportedOperationException` — 3-E). 기본 주소는 코드 상수이고 설정으로 덮지 않는다. 가짜 PG 는 시험 소스 `fixture.payment` 에만 있다. 시험: `TossGatewayTest`, `GatingTest` 「P3D_24_…」 |
| FR-606 | 결제 승인 | 필수 | 3 | 그대로 | 3-D 구현(`V24__payments.sql`) `POST /api/shop/payments/confirm`(`@PublicApi`, CSRF): 주문 행 잠금(주인 술어) → 상태 → 금액 → 주문별 한도(분당 5) → 살아 있는 결제(창보다 먼저) → 생성 10분 창 → 선점 INSERT → 커밋 → 트랜잭션 밖 PG 승인 → 거절·불명은 조회 한 번 → 비교-교환 기록(`DONE` 만 `paid`, 입금 대기는 `awaiting_deposit`). 기록이 실패하면 원문만 `pending` 행에 남기고 500. 원문은 카드 칸·`secret` 을 가려 보관한다. 키 없는 「다시 확인」은 저장된 키로 조회한다. 화면 `/checkout/success`. 시험: `PaymentApiTest`, `PaymentMaskTest`, `PaymentResult.test`, E2E `shop-payment.spec` |
| FR-607 | **금액 위변조 검증** | 필수 | 3 | 그대로 | 3-D 구현: 결제창에 넘기는 금액과 승인 API 에 보내는 금액은 `orders.total_amount`(서버 값)이고, 콜백 `amount` 는 정수 글자(`^(0\|[1-9][0-9]{0,9})$`)로만 받아 대조한다 — 다르면 PG 호출 0·결제 행 없음·422. 선점 행 금액은 같은 INSERT 가 주문 합계를 옮긴다. 승인 응답의 금액·주문번호가 다르면 결제는 `pending`·502. 합계 0원 주문은 주문 생성에서 422. 시험: `PaymentApiTest` 「P3D_8_…」·「P3D_10_…」·「P3D_15_합계_0원…」, `main.test`, E2E `shop-payment.spec`(금액 + 1 → 422·결제 행 0) |
| FR-608 | **승인 멱등성** | 필수 | 3 | 그대로 | 3-D 구현: 부분 유니크 `payments_order_live_key`(주문당 살아 있는 주문결제 하나)·`payments_pg_key_key`(실패 행도 센다)와 끝난 결제 고치기 거부 트리거, 선점을 커밋한 뒤에만 PG 를 부른다. 같은 키 다시 보내기·두 탭·응답 유실은 PG 승인 1회(진 쪽은 조회만 또는 409). 시험: `MigrationTest` 「V24_…」, `PaymentApiTest` 「P3D_11_…」·「P3D_12_…」 |
| FR-609 | 승인 실패 복구 흐름 | 필수 | 3 | 그대로 | 3-D 구현: 거절은 조회로 승인·입금 대기가 아님을 본 뒤에만 `failed`·422 이고 같은 주문을 새 결제 키로 다시 결제할 수 있다(실패 화면 「다시 결제하기」). 키 거부는 조회 없이 `failed`·503. 결과 불명은 `pending`·502 「다시 확인」(10분이 지나도 조회로 닫는다). 결제되지 않은 주문은 생성 10분 뒤 `PaymentExpiry`(1분마다 100건)가 `payment_failed` 로 바꾸고 재고를 돌려준다(진행 중 결제가 있으면 건너뜀). `pending` 결제를 닫는 대사·웹훅은 3-E. 시험: `PaymentApiTest` 「P3D_10_…」·「P3D_12_…」, `PaymentExpiryTest`, `PaymentResult.test` |
| FR-610 | 웹훅 수신 (가상계좌 입금 등) | 필수 | 3 | 그대로 |  |
| FR-611 | 취소·부분환불 | 필수 | 3 | 그대로 |  |
| FR-612 | 주문서·영수증 | 선택 | 3 | 그대로 |  |
| FR-613 | 배송비 정책 | 선택 | 3 | 그대로 | 3-C 구현: 주문 배송비(정액)와 무료 배송 기준액 두 칸(설정 키 `shipping.flat_fee`·`shipping.free_threshold`, 없으면 0). 기준액 0 이면 늘 유료, 상품 합계 ≥ 기준액이면 무료(`Money.shippingFee`). 주문서와 주문 생성이 같은 판정이고 주문의 `shipping_fee` 칸에 남는다. 상한은 상품 합계 + 배송비 ≤ 20억 하나(CQ6). 관리 화면은 「커머스 정책」(A-512). 시험: `MoneyTest` 「P3C_3_shippingFee_경계」, `PolicyApiTest`, `CheckoutApiTest` 「P3C_20_배송비_경계는_…」, `PolicyPage.test` |
| FR-614 | 상품 검색 | 필수 | 3 | 그대로 | 3-B 구현: 공개 목록의 `q` — 이름·설명의 낱말 접두(게시판 검색과 같은 `SearchTerms` 를 공개해 함께 쓴다, 연산자·따옴표는 글자, 낱말 10개), 숨긴 상품은 없다, 카테고리와 함께 쓴다, 낱말이 없으면 422 `errors.q`. 순위는 없다(R-11). 화면은 쇼핑몰 띠의 검색 칸(`/shop?q=`)과 「‘q’ 검색 결과」. 시험: `StorefrontApiTest` 「P3B_4_…」, `ProductList.test` |
| FR-615 | 상품 카테고리 | 필수 | 3 | 그대로 | 3-A1 구현(일부, `V20__categories.sql`): A-509 카테고리 API 넷 `/api/admin/shop/categories…`(`product.manage` — operator 시드, 재인증 대상 아님) — 계층(상위 `parent_id` RESTRICT), 순환·깊이 10(뿌리 1단계, 만들기에도, 판정은 메뉴와 같은 `shared/Tree`, advisory 잠금 아래), 하위가 있으면 삭제 409(RESTRICT 위반 실측 `23001`), 슬러그는 페이지 규칙·중복 409·만든 뒤 바꾸지 않음, 목록은 질의 하나의 평면(`sort_order, created_at, id`). 작업 로그 `category.*` 셋(요약은 슬러그). 상품과의 연결·자손 포함 목록은 3-A2·3-B. 시험: `CategoriesApiTest`, `TreeTest`, `CategoriesPage.test`. 3-A2 구현(나머지): 상품 ↔ 카테고리 연결 `product_categories`(카테고리 쪽 RESTRICT — 연결된 카테고리 지우기는 409, 실측 `23001`). 상품 저장의 `category_ids` 가 연결 집합을 통째로 바꾸되 빠진 것만 지우고 새 것만 넣는다(그대로인 연결은 잠금을 기다리지 않는다). 편집 화면은 카테고리 트리 체크박스. 시험: `ProductsApiTest` 「P3A2_4_…」, `ProductEditPage.test`. 3-B 구현(공개): `GET /api/shop/categories`(관리 목록과 같은 칸·차례), 카테고리 목록은 자손 카테고리의 상품까지(`WITH RECURSIVE`, 질의 둘), 화면은 쇼핑몰 띠의 트리 링크 `/shop/c/<slug>`. 시험: `StorefrontApiTest` 「P3B_3_…」·「P3B_6_…」, `ProductList.test`, E2E `shop-storefront.spec` |
| FR-616 | 배송 정보·송장 관리 | 필수 | 3 | 그대로 |  |
| FR-617 | 반품 | 필수 | 3 | 그대로 |  |
| FR-618 | 교환 | 필수 | 3 | 그대로 |  |
| FR-619 | 약관 관리와 주문 시 동의 | 필수 | 3 | 그대로 | 3-C 구현: 약관 표 `terms`(종류·버전·본문·시행 시각·필수). 추가만 한다 — 고치기·지우기는 트리거가 막고, 잘못 넣은 버전은 폐기 표시 `retired_at` 으로 빼며 폐기는 SQL 로만이다(R-11, 사용자 확인 전). 시행 중은 종류마다 폐기 아닌 최신 하나다(`clock_timestamp()`). 주문 생성이 필수 미동의 422·바뀐 버전 409 로 판정하고 동의한 버전을 `order_agreements` 에 남긴다(고치기·지우기 거부). 화면은 관리 「약관」(A-207 — 시행 중 필수가 없으면 경고), 공개 약관 보기 `/shop/terms/:id`(P-411), 주문서의 「약관 동의」(본문 보기는 새 창). 약관 시드는 없다(R-10). 시험: `TermsApiTest`, `OrderApiTest` 「P3C_10_…」, `MigrationTest` 「V23_…」, `TermsPage.test`, `TermsView.test`, `CheckoutPage.test`, E2E `shop-checkout.spec` |
| FR-620 | QR 라벨 발행 | 필수 | 3 | 그대로 |  |
| FR-621 | 재고 입고 | 필수 | 3 | 그대로 |  |
| FR-622 | 재고 실사 | 필수 | 3 | 그대로 |  |
| FR-623 | 출고 피킹 대조 | 필수 | 3 | 그대로 |  |
| FR-624 | 재고 목록·조회 | 필수 | 3 | 그대로 |  |
| FR-625 | 품목 단위 부분 취소·환불 | 필수 | 3 | 그대로 |  |
| FR-626 | 주문 할인 | 필수 | 3 | 그대로 | 3-C 구현(뼈대): 주문·품목의 할인액 칸 `discount_amount` 와 품목 배분 함수 `Money.apportion`(최대 나머지법, 합 = 할인액 — C-18, 사용자 확인 전). 3-C 의 할인은 늘 0 이다(쿠폰은 범위 밖). 합계 식 CHECK `total = subtotal − discount + shipping`. 시험: `MoneyTest` 「P3C_3_apportion_표」·「P3C_3_무작위_100표에서_…」, `MigrationTest` 「V23_…」 |
| FR-627 | 조합 바코드 | 필수 | 3 | 그대로 | 3-A2 구현: 조합마다 SKU·바코드(각 64자, 앞뒤 공백을 떼고 빈 값은 NULL, 전역 UNIQUE — 겹치면 409 이고 칸 키 `variants.<id>.sku`·`.barcode` 를 싣는다. 한 요청 안의 맞바꾸기도 409). 값은 작업 로그에 남기지 않는다(칸 이름만). 시험: `VariantsApiTest` 「P3A2_10_…」, `ProductVariants.test` |
| FR-701 | 관리자 셸 (레이아웃·메뉴·권한별 노출) | 필수 | 1 | 그대로 | 1-B1 구현: 메뉴는 `/api/me` 의 `can` 이 true 인 항목만 DOM 에 그린다(`AdminLayout.test`), 주소를 직접 치면 서버 403·화면 「권한이 없습니다」 |
| FR-702 | 대시보드 | 선택 | 1 | 그대로 |  |
| FR-703 | 사이트 설정 | 필수 | 1 | 그대로 | 1-B1 은 사이트 이름(`site.name`)만(`SettingsApiTest`). 기본 메타·테마 선택과 그 밖의 칸은 아직 없다(Q5). 테마 선택은 A-202(1-D3) |
| FR-704 | 사용자·역할 관리 | 필수 | 1 | 그대로 | 1-B2 구현: 사용자 목록·검색(A-401)·생성·상세·비활성·활성(A-402), 역할 화면(A-403), 권한 부여·빼기(A-404), 역할 부여·빼기(A-405), R1~R6·R9 거절과 기록, 마지막 관리자 잠금(`UsersApiTest`·`UserStatusTest`·`RolesApiTest`·`LastAdminTest`, E2E `users.spec`). 1-E4: A-402 표시 이름 수정(`user.update`, 재인증 대상 아님 — `UsersApiTest` 「표시_이름_수정은_NOT_TARGETS_요약은_display_name」·「표시_이름_수정은_운영자가_403_이고_행이_늘지_않는다」, `ReauthTargetsTest`, `UserDetailPage.test`). 1-E2: 생성은 링크 방식(비밀번호 칸 없음, 메일 설정이 없으면 409), Q21 해제(`UsersApiTest` 「비superuser_가_user_create_를_받으면_201」), A-402 강제 재설정·「비밀번호」 줄(`ResetPasswordApiTest`). 삭제는 미룬다 2-A1: 범위 부여 — A-404 가 게시판을 골라 범위째 주고 그 범위만 빼며(`board_id`), A-403 이 부여를 (키, 게시판)으로 보인다. R2·R4 는 요청자의 전역 보유로 센다(BQ13). 시험 `RolesApiTest` 「P2A_3_…」·「P2A_6_…」·「P2A_7_…」, `RolesPage.test` |
| FR-705 | 게시판 설정 UI | 필수 | 2 | 그대로 |  |
| FR-706 | 상품·주문 관리 UI | 필수 | 3 | 그대로 | 3-A2 구현(일부 — 상품): 관리자 커머스 chunk `shop` 에 화면 셋(A-501 목록·새 상품·A-502/A-503 편집 — 칸 넷 기본 정보·사진·옵션·조합). 이름은 늘 편집 링크, `product.manage` 가 없으면 입력이 꺼지고 저장 단추가 없다. 주문 관리는 3-C 이후. 시험: `ProductsPage.test`, `ProductEditPage.test`, `AdminGate.test`, E2E `shop-products.spec` |
| FR-707 | 작업 로그 (operation log) | 선택 | 1-B1 | 그대로 | 원문 Phase 2 를 앞당겼다(첫 관리 작업이 1-B). 기록은 `auth.login`·`settings.update`, append-only 트리거, A-601 목록(쪽당 100). 기간 조회(FR-712)는 Phase 3 |
| FR-708 | 메일 발송 설정 | 필수 | 1 | 그대로 | 1-E1: A-205 `/admin/mail`(SMTP 저장 — superuser + 재인증, 비밀번호는 `seal.key` 봉인·응답에 없음, 목적지를 바꾸면 비밀번호 다시), 시험 발송(요청자 본인 주소, 시간당 5), 전송 규칙(STARTTLS 필수·이름 검증·169.254 차단·교환 마감). 시험: `MailApiTest` 「GET_은_값과_상태와_기준_주소를_주고_비밀번호는_password_set_뿐」·「호스트_포트_tls_사용자_중_하나만_바꾸고_비밀번호를_비우면_422_이고_아무_키도_바뀌지_않는다」·「시험_발송은_요청자_본인_주소_하나로만_간다」·「시험_발송_여섯째는_429_이고_다른_관리자는_보낼_수_있다」, `SmtpTransportTest` 「STARTTLS_를_광고하지_않으면_중단하고_AUTH_MAIL_DATA_를_보내지_않는다」·「인증서_이름이_맞으면_성공_틀리면_tls_실패_tls_와_starttls_각각」·「주소_169_254_는_세_모드_모두_blocked_이고_접속하지_않는다」·「DATA_뒤_한_바이트씩_흘리면_교환_마감에서_끊고_timeout」, `SealTest`, `MailPage.test`, E2E `mail.spec`. 발송 큐·재시도·`mail.failed` 는 1-E2 |
| FR-709 | 소셜 로그인 프로바이더 설정 | 선택 | 1 | 그대로 |  |
| FR-710 | **사이트 유형 설정 (일반 사이트 / 쇼핑몰)** | 필수 | 1 | 그대로 | 3-A1 구현(CQ5 (가) — 장치는 R-15): 운영 컨텍스트를 띄우기 전에 `site.type` 을 읽어(`SiteMode`, 표·행 없음·모르는 값은 cms) shop 일 때만 `commerce` 패키지째(`CommerceModule`)를 소스로 더한다 — cms 에는 커머스 처리기·빈이 존재하지 않고 경로는 404 다. 기동 점검이 「`/api/shop/**`·`/api/admin/shop/**` ⇔ `commerce` 패키지」를 강제하고, cms 기동은 쓰지 않는 쇼핑몰 권한을 INFO 한 줄로 접는다. 전환 `POST /api/admin/site-type` 은 최고 관리자만·늘 재인증(R-4·R-16), 202 뒤 같은 포트에서 운영 컨텍스트를 다시 띄운다(몇 초 끊김, 메일 큐·제한기 셈 초기화, 원문 「재시작 없음」과 다름 — 실패는 종료 1·SQL 복구, R-3). `/api/site.type` 은 뜬 모드. 「cms + 주문 있음」 모드는 3-C·3-F. 시험: `GatingTest`, `SiteModeTest`, `RestartTest`, `LauncherTest`, `SwitchTest`, `SiteTypeApiTest`, `GuardCheckTest`, `AdminGate.test`, `SettingsPage.test`, E2E `shop-gating.spec` |
| FR-711 | 사업자 정보 설정 | 필수 | 3 | 그대로 | 3-A1 구현: `settings` 의 `business.*` 열 칸(원문 `terms.go` 키·순서), 저장은 `POST /api/admin/settings` 의 `business`(칸 `null`·빠짐은 그대로, 200자·글자 사이 제어 문자 422, 보이지 않는 문자만이면 지움, 작업 로그는 키 이름만), 읽기는 `/api/site` 의 `business`(공개 값, 관리 GET 없음). 공개 바닥글은 값이 있는 칸만 글자로, 유형과 무관. shop 이면 A-201 이 의무 8칸의 빈 칸을 경고(화면 계산, 저장은 막지 않음). 대시보드 경고는 3-J. 시험: `SettingsApiTest`, `SiteNameTest`, `SiteFooter.test`·`PublicShell.test`·`SettingsPage.test` |
| FR-712 | 관리자 목록 기간 조회 | 필수 | 3 | 그대로 |  |
| FR-713 | 백업 내려받기 | 필수 | 6 | 그대로 |  |
| FR-714 | 방문 통계 연동 | 선택 | 6 | 그대로 |  |
| FR-715 | 자동 백업 | 필수 | 6 | 그대로 |  |
| FR-716 | 지도 삽입 (네이버·카카오·구글) | 필수 | 6 | 그대로 |  |
| FR-717 | 파일 저장소 — 로컬 / S3 호환 | 필수 | 6 | 그대로 |  |
| FR-718 | 검색 노출 설정 | 선택 | 6 | 재설계 | D-2 ① 서버가 HTML 껍데기에 메타를 넣는 것으로 결정 |
| FR-719 | 구조화 데이터 | 선택 | 6 | 재설계 | D-2 ① 서버가 HTML 껍데기에 메타를 넣는 것으로 결정 |
| FR-720 | 관리자 메뉴 숨김 | 선택 | 6 | 그대로 | 2026-11-14 ondolith 추가 |
| FR-721 | 관리자 파일 칸 끌어다 놓기 | 선택 | 6 | 그대로 | 2026-11-14 ondolith 추가. React 의 끌어다 놓기로 같은 완료 기준 |
| FR-722 | 파일 저장소가 S3 면 자동 백업도 그 버킷으로 | 선택 | 6 | 그대로 | 2026-11-14 ondolith 추가 |
| FR-723 | 역할·권한 빼기와 모두가 갖는 역할 보호 | 필수 | 6 | 그대로 | 2026-11-14 ondolith 추가. R9 의 불러오기 쪽은 1-A, 빼기·거절·「효력 없음」은 1-B2 구현: 모두가 갖는 역할에 방문자 권한 밖 부여는 422(`RolesApiTest` 「R9_member_에_user_view_는_422_r9_행」), 빼기는 R9 를 걸지 않는다(「이미_들어간_member_의_user_view_는_뺄_수_있다」), 효력 없는 부여는 「효력 없음 — 빼세요」(`RolesPage.test`) |
| FR-724 | 관리자 저장 성공 알림 | 필수 | 6 | 재설계(결정됨) | 2026-11-14 ondolith 추가. 원문은 세션에 실어 리다이렉트를 건너는 방식 — SPA 는 응답 뒤 화면 상태로 한 번만 보인다(Q3, 사용자 확인 전). 1-B1 구현: 늘 그려 둔 `role="status"` 칸, 문구는 프런트 상수, 다른 화면에 갔다 오면 없다(`notice.test`·`SettingsPage.test`) |
| FR-725 | 관리자 파괴적 동작 확인 | 필수 | 6 | 그대로 | 2026-11-14 ondolith 추가. 확인 창은 권한·재인증을 대신하지 않는다. 1-B2 구현: 대상은 비활성화·역할 빼기·권한 빼기(활성화·부여는 묻지 않고 보낸다). `ConfirmButton`(AlertDialog), 취소면 요청 0, 확인 두 번에 POST 하나(`confirm.test`, E2E 「확인 단추를 두 번 눌러도 POST 는 하나」) |
| FR-726 | 관리자 비밀번호 재확인 통일 | 필수 | 6 | 재설계(결정됨) | 2026-11-14 ondolith 추가. 1-B2. 원문은 폼 칸으로 받는다 — 403 + 재인증 전용 `type` → 대화상자의 비밀번호 칸 → `POST /api/admin/reauth` 뒤 원 요청을 다시 보낸다(Q16, 사용자 확인 전). 1-B2 구현: 창 15분(`ondolithj.reauth_at`), 대상 여섯(A-402 비활성·활성, A-404·A-405 부여·빼기), 계정당 5회/분(`ReauthTest`·`ReauthApiTest`·`ReauthTargetsTest`, E2E 「재인증 창이 닫히면 …」·「키보드만으로 대화상자를 …」) |
| FR-727 | 관리자 폼 두 번 보내기 방지 | 필수 | 6 | 그대로 | 2026-11-15 ondolith 추가. 1-B1 구현: 공용 `useSave` 의 동기 잠금, 「처리 중…」·`aria-disabled`, 끝나면 풀림, 필수 칸이 빈 제출은 잠그지 않음(`useSave.test`·`SettingsPage.test`, E2E 「저장 단추를 두 번 눌러도 POST 는 하나」). 내려받기·확인 창 취소는 대상이 생길 때 |
| NFR-101 | AWS Lightsail 최저가 티어(1 vCPU / 512MB~1GB)에서 기동·동작 | 필수 | – | 재설계(결정 필요) | D-4 티어는 설치 시험 뒤로 보류. 사용자·Claude 모두 1GB 쪽 |
| NFR-102 | 외부 런타임 의존 없음 | 필수 | – | 재설계 | D-3 재작성 문장 승인(`docs/decisions.md`) |
| NFR-103 | 크론·큐·백그라운드 작업은 고루틴으로 내장 | 필수 | – | 재설계 | D-3 재작성 문장 승인(`docs/decisions.md`) |
| NFR-104 | 운영 모드에서 템플릿을 캐시한다 | 필수 | – | 재설계(결정 필요) | D-1 (가)로 서버 템플릿이 없어짐 — 무엇을 캐시할지 해당 Phase 스펙에서 정함 |
| NFR-105 | 목록 조회에 N+1 쿼리가 없다 | 필수 | – | 그대로 |  |
| NFR-106 | 리버스 프록시 없이도 동작한다 | 필수 | – | 재설계 | D-3 재작성 문장 승인(`docs/decisions.md`) |
| NFR-201 | 인증·세션·CSRF·업로드 검증을 자작하지 않는다 | 필수 | – | 그대로 |  |
| NFR-202 | SQL은 항상 파라미터 바인딩 | 필수 | – | 그대로 |  |
| NFR-203 | 템플릿 출력은 기본 이스케이프 | 필수 | – | 재설계 | React 이스케이프 + `dangerouslySetInnerHTML` 규칙 |
| NFR-204 | 세션 쿠키 `HttpOnly` + `SameSite=Lax` + (TLS 시) `Secure` | 필수 | – | 그대로 | 1-A 시험으로 확인 |
| NFR-205 | CSRF 방어가 모든 상태 변경 요청에 적용된다 | 필수 | – | 그대로 |  |
| NFR-206 | 업로드 검증: 확장자·MIME·매직바이트, 실행권한 제거, 웹루트 밖 저장, 파일명 재생성 | 필수 | – | 그대로 |  |
| NFR-207 | 관리자 경로 rate limiting | 필수 | – | 그대로 |  |
| NFR-208 | 비밀번호는 bcrypt 이상으로만 저장 | 필수 | – | 그대로 |  |
| NFR-209 | 의존성 추가 전 취약점 조회 | 필수 | – | 그대로 |  |
| NFR-210 | 오류 메시지가 내부 구조를 노출하지 않는다 | 필수 | – | 그대로 |  |
| NFR-211 | 모든 응답이 프레임 금지·MIME 스니핑 금지·Referrer 축소·CSP를 진다 | 필수 | – | 그대로 |  |
| NFR-212 | 관리자의 공개 표시 이름에 로그인 이메일을 쓰지 않는다 | 필수 | – | 그대로 |  |
| NFR-301 | 업그레이드 = **바이너리 교체 + 재시작**. 그 외 수동 절차 없음 | 필수 | – | 재설계 | D-3 재작성 문장 승인(`docs/decisions.md`) |
| NFR-302 | 대기 중인 마이그레이션이 부팅 시 자동 적용된다 | 필수 | – | 그대로 |  |
| NFR-303 | 마이그레이션은 되돌릴 수 있다 | 필수 | – | 재설계 | 앞으로만 가고 실패는 자동 원복, 되돌리기는 백업 복원으로 재작성 승인(`docs/decisions.md`) |
| NFR-304 | 업그레이드가 설정 파일·업로드 파일·테마를 건드리지 않는다 | 필수 | – | 재설계 | D-3 재작성 문장 승인(`docs/decisions.md`) |
| NFR-305 | 바이너리가 자기 버전을 보고한다 | 필수 | – | 재설계 | D-3 재작성 문장 승인(`docs/decisions.md`) |
| NFR-306 | 릴리즈 바이너리는 크로스 컴파일된다 | 필수 | – | 재설계 | D-3 재작성 문장 승인(`docs/decisions.md`) |
| NFR-307 | 변경 이력이 유지된다 | 필수 | – | 그대로 |  |
| NFR-308 | 다운그레이드 경로가 문서화된다 | 필수 | – | 그대로 |  |
| NFR-401 | 코어에 훅 포인트를 정의한다. **로더는 만들지 않는다** | 필수 | – | 그대로 |  |
| NFR-402 | Go `plugin` 패키지를 쓰지 않는다 | 필수 | – | 재설계(결정 필요) | Go 도구를 Java·React 게이트로 옮김 |
| NFR-403 | i18n 구조만 열어둔다 (한국어 우선) | 필수 | – | 그대로 |  |
| NFR-404 | 품질 게이트를 통과해야 완료 | 필수 | – | 재설계(결정 필요) | Go 도구를 Java·React 게이트로 옮김 |
| NFR-405 | 비자명한 로직에 테스트가 하나 이상 있다 | 필수 | – | 재설계(결정 필요) | Go 도구를 Java·React 게이트로 옮김 |
| NFR-406 | 문서가 인덱스에 등록된다 | 필수 | – | 그대로 |  |
| NFR-407 | 문서 규칙이 기계로 강제된다 | 필수 | – | 재설계(결정 필요) | Go 도구를 Java·React 게이트로 옮김 |
