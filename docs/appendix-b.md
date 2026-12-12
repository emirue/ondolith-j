# 부록 B. 화면(P·A) 처리표

ondolith `docs/11-screens.md` 의 P-·A- 행을 기계적으로 뽑았다. 경로·접근·관련 FR 은 원문을 본다.

- 행 수: 공개(P) 67 + 관리자(A) 50 = 117.
- 「처리」의 뜻은 부록 A 와 같다. 「그대로」는 기본값이고 각 Phase 스펙에서 다시 본다.

| ID | 화면 | 처리 | 메모 |
|---|---|---|---|
| P-001 | 설치 마법사 | 재설계 | D-3 재작성 문장 승인(`docs/decisions.md`). Phase 0 스펙 |
| P-002 | 설치 유도 리다이렉트 | 재설계 | SPA 가 health 를 보고 설치 화면으로 보냄. API 는 설치 트리만(Phase 0 스펙) |
| P-101 | 로그인 | 그대로 | 1-E3: 이메일 확인 전 계정이 맞는 비밀번호로 로그인하면 403(`urn:ondolithj:problem:email-unverified`, 세션 없음)이고 확인 메일을 다시 보낸다(계정 시간당 3, 메일이 없어도 같은 응답). 틀린 비밀번호는 401. 로그인 성공 작업 로그는 `admin.access` 보유자만(EQ25). 폼 아래 「회원가입」 링크(가입 가능할 때만). 시험: `LoginTest`, `LoginPage.test` |
| P-102 | 로그아웃 | 그대로 |  |
| P-103 | 회원가입 | 그대로 | 1-E3: `/signup` — `/api/site` 의 인증·방식으로 칸 둘(링크) 또는 넷(비밀번호·끔), 결과는 같은 주소의 새 `h1`(새 주소·중복에 같은 문장). 닫히면 폼 대신 안내. 원문과 다른 곳(1-E 스펙 16절): 링크 방식은 가입 때 비밀번호를 받지 않는다(C-1). 시험: `SignupApiTest`, `SignupLimitTest`, `SignupPage.test`, E2E `signup.spec` 2-G: 회원 항목 정의(`GET /api/user-fields`)가 있으면 비밀번호(링크 모양은 표시 이름) 칸 뒤에 같은 동적 폼(`CustomFieldsForm`)을 그린다 — 정의 읽기 실패면 항목 없이, 고른 항목이 없으면 `custom_fields` 를 보내지 않는다. 서버는 세 갈래 모두 BCrypt·INSERT 앞에서 검증해 칸 오류와 한 422 로 모으고, 모르는 키는 버리며, 기존 주소에는 값을 저장하지 않는다(응답은 새 주소와 같다). 시험: `SignupApiTest` 「P2G_3_…」·「P2G_2_가입의_…」, `SignupPage.test`, E2E `user-fields.spec` |
| P-104 | 비밀번호 재설정 요청 | 그대로 | 1-E2: `/password/reset`(로그인 화면 폼 아래 「비밀번호 찾기」 링크). 어느 주소에나 같은 204·같은 결과 화면, IP 시간당 3, 메일 설정이 없으면 폼 대신 안내. 원문과 다른 곳(1-E 스펙 16.2): 계정 조회·토큰 발급은 요청 안이 아니라 발송 스레드, 발급 때 그 사용자의 이전 토큰을 지운다. 시험: `PasswordResetApiTest`, `PasswordResetLimitTest`, `PasswordResetPage.test`, E2E `password.spec` |
| P-105 | 비밀번호 재설정 수행 | 그대로 | 1-E2: `/password/new`. 원문과 다른 곳(1-E 스펙 16.2): 메일 링크의 토큰은 조각(`#`)이고, SPA 가 그리기 전에 조각을 옮겨 지운 뒤 소모하지 않는 POST(옮기기)로 HttpOnly 경로 쿠키에 싣는다(원문: 경로의 토큰을 API GET 이 쿠키로 옮기고 303). 완료는 30분 1회이고 그 사용자의 다른 토큰도 지우며 세션을 만들지 않는다. 시험: `PasswordResetApiTest`, `PasswordResetTest`, `PasswordNewPage.test`, `resetToken.test`, E2E `password.spec` |
| P-106 | 소셜 로그인 시작 | 그대로 |  |
| P-107 | 소셜 로그인 콜백 | 그대로 |  |
| P-108 | 내 정보 | 그대로 | 1-E4: `/me` 표시 이름(`POST /api/me/display-name`, `@SignedIn`, 상한 100). 이메일은 글이고 바꿀 수 없다(EQ21). 시험: `MeApiTest` 「익명은_401_problem」·「표시_이름은_1자에서_100자」, `MePage.test`, E2E `me.spec` 2-G: 표시 이름 폼 아래 「회원 항목」(`GET·POST /api/me/fields`, `@SignedIn`, 본인 행만, 모르는 키는 버림, 필수는 병합 결과). 정의가 없으면 절이 없고, 읽기 실패는 글자 한 줄, 쿼리 키는 `["me", "fields"]`. 시험: `UserFieldsApiTest` 「P2G_5_…」·「내_정보_…」, `MePage.test`, E2E `user-fields.spec` |
| P-109 | 비밀번호 변경 | 그대로 | 1-E4: `POST /api/me/password`(`@SignedIn`). 매번 현재 비밀번호(불일치는 422 `errors.current_password`), 재인증 버킷(`reauth:<id>`) 공유, 성공하면 다른 세션은 끊기고 이 세션은 새 ID·새 CSRF 토큰으로 이어진다. 재설정 토큰 지우기는 1-E2. 시험: `MeApiTest`, `MePasswordPage.test`, E2E `me.spec` |
| P-110 | 회원 탈퇴 | 그대로 |  |
| P-111 | 소셜 계정 연결 관리 | 그대로 |  |
| P-112 | 이메일 인증 확인 | 그대로 | 1-E3: `/verify#토큰`(비밀번호 방식) — 조각은 그리기 전에 모듈 변수로 옮겨 주소에서 지우고, 토큰과 가입 때 정한 비밀번호가 함께 맞을 때만 확인한다(24시간 1회, 로그인 버킷 공유, 세션 없음). 원문과 다른 곳: 링크를 여는 것만으로 확인하지 않는다(C-1, S-3b 임시 기본값). 시험: `VerifyApiTest`, `EmailVerificationTest`, `VerifyPage.test`, E2E `signup.spec` |
| P-113 | 인증 메일 재발송 | 그대로 | 1-E3: 화면 없음(S-3b 임시 기본값) — 확인 메일 재발송은 확인 전 로그인의 403 이 한다(계정 시간당 3). 시험: `LoginTest` 「로그인_403_은_확인_메일_일감을_넣고_넷째는_넣지_않는다_응답은_같다」 |
| P-201 | 홈 | 그대로 |  |
| P-202 | 정적 페이지 | 그대로 |  |
| P-203 | 게시판 목록 | 그대로 | 2-B 구현 `/board/:slug`(`BoardListPage`): 제목·글쓴이·날짜·조회(넓은 화면은 표처럼, 좁으면 줄 묶음), 「공지」·「비밀글」 글자, 「전체 N건」(요청마다 `count(*)` — BQ20), 정렬 최신·조회·제목(밖이면 최신), 쪽 번호 열 개 묶음·처음·이전·다음·마지막(`page` 는 서버가 고쳐 받음), `can.write` 면 「글쓰기」. 못 읽는 게시판은 「찾을 수 없습니다」. 2-C: 목록 표시 필드의 값은 열이 아니라 제목 아래 「라벨 값」 줄(정의 순서, 값이 있는 것만, 글자로만 — 사용자 확인 전). 시험: `PostsApiTest`·`BoardReadMatrixTest`, `BoardListPage.test`·`Pagination.test`, E2E `boards.spec`·`fields.spec`. 2-E1: A-305 「목록 모양」이 「갤러리」면 카드 격자(좁으면 두 칸, 넓으면 세 칸) — 카드는 표지 썸네일과 제목·공지·비밀글·「댓글 N」·목록 표시 필드·글쓴이·날짜. 표지는 정화된 본문의 첫 사진이고, 없거나 썸네일 없는 옛 사진이면 그림 없는 카드. 썸네일 `alt` 는 빈 값(제목이 같은 링크 안에 글자로 있다 — 사용자 확인 전). 시험: `PostsApiTest`·`BoardReadMatrixTest`, `BoardListPage.test`, E2E `gallery.spec`. 2-F: 「게시판 안 검색」 칸(search 역할, 제출하면 `q` 로 다시 읽고 1쪽 — 빈 값이면 `q` 를 뺀다), 쪽 링크·정렬 바꾸기가 `q` 를 지킨다, 상한이면 「전체 10,000건 이상」, `q` 결과 0 은 「검색 결과가 없습니다」(사용자 확인 전). 시험: `SearchApiTest`·`BoardReadMatrixTest`, `BoardListPage.test` |
| P-204 | 글 보기 | 그대로 | 2-B 구현 `/board/:slug/:id`(`PostView`): 서버가 정화한 본문을 `RichHtml`(DOMPurify)로, 글쓴이(빈 이름은 「이름 없음」)·시각·조회수(최대 30초 늦게 — BQ21)·「비밀글」. 숨긴 글·못 읽는 비밀글·다른 게시판 주소·옮긴 글의 옛 주소는 없는 글과 같은 「찾을 수 없습니다」. 조회수는 이 화면의 GET 만 센다(같은 IP·글은 한 시간에 한 번). 2-C: 메타 줄과 본문 사이 `<dl>` 에 지금 정의된 필드의 값(정의 순서, 글자로만, `url` 은 `linkHref` 를 지난 것만 링크 — 지운 필드의 값은 응답에 없다). 시험: `PostsApiTest`, `PostView.test` |
| P-205 | 글 쓰기 | 그대로 | 2-B 구현 `/board/:slug/write`(`PostEditPage`, lazy — 편집기는 이 화면에만): 제목·비밀글(게시판이 허용할 때)·본문 편집기(사진 단추는 2-E1 전까지 없음). 로그인 전이면 `/login?next=`, `can.write` 가 거짓이면 「찾을 수 없습니다」. 서버는 404 → 인증 전 계정 403(BQ26) → 422 차례, 평문 50,000자. 2-C: 비밀글 칸과 본문 사이에 커스텀 필드 칸(`CustomFieldsForm`) — 필수·숫자 꼴은 화면이 먼저 보고(서버와 같은 문구), 고친 칸만 보내며 빈 값은 `null`. 짝 없는 서버 오류(폼을 연 사이 필드가 바뀜·총량)는 폼 머리 글자. 시험: `PostsApiTest`, `PostEditPage.test`·`CustomFieldsForm.test`, E2E `boards.spec`·`fields.spec`. 2-E2: 게시판이 첨부를 허용하고 쓸 수 있으면 「첨부 파일」 칸(여럿). 글이 저장된 뒤 차례로 하나씩 올리고(올리는 동안 「올리는 중…」), 20 MiB 를 넘는 파일은 요청 없이 실패. 하나라도 실패하면 그 글의 수정 화면 머리에 「이름: 이유」 알림(사용자 확인 전). 시험: `PostEditPage.test`, E2E `attachments.spec` |
| P-206 | 글 수정 | 그대로 | 2-B 구현 `/board/:slug/:id/edit`: 작성자만(`can.edit`, superuser 도 남의 글은 2-F 의 A-307 몫). 비밀글 칸은 게시판이 허용하거나 이미 비밀인 글일 때(해석 11 — 사용자 확인 전). 남의 글·없는 글·다른 게시판 주소·숨긴 자기 글은 같은 404. 2-C: 필드 칸의 처음 값은 지금 타입·선택지와 맞는 옛 값만이고(맞지 않으면 빈 칸), 손대지 않은 칸은 보내지 않아 옛 값이 남는다(사용자 확인 전). 시험: `PostsApiTest` 「P2B_4_…」, `PostEditPage.test`. 2-E2: P-205 와 같은 「첨부 파일」 칸, 올리기가 실패하면 수정 화면에 머물러 알린다(스펙은 새 글만 — 사용자 확인 전). 올린 첨부 목록과 줄마다 「지우기」(확인 대화상자 → 자기 첨부 지우기 `POST /api/attachments/{id}/delete`) |
| P-207 | 글 삭제 | 그대로 | 2-B 구현: 글 보기의 「삭제」 확인 대화상자(「글을 지울까요?」) → `POST /api/boards/{slug}/posts/{id}/delete`, 작성자만, 작업 로그 없음(스펙 1.8). 시험: `PostsApiTest`, `PostView.test`, E2E `boards.spec`. 2-E2: 글의 첨부 파일 실물까지 지운다(글 행을 먼저 잠가 올리는 중인 첨부도 — `AttachmentsApiTest` 「글_삭제는_진행_중인_올리기의_첨부_파일도_지운다」) |
| P-208 | 댓글 작성 | 그대로 | 2-D 구현: 글 보기(P-204) 아래 「댓글」 구역(`Comments`) — 목록(최상위는 작성 순, 답글은 부모 아래 한 단계 들여쓰기), 본문·이름은 글자로만(줄바꿈 보존), 툼스톤은 「삭제된 댓글입니다」 한 줄. 아래 칸 「댓글」+「등록」, 최상위의 「답글」은 그 자리 폼(원문의 `?reply=` 주소 대신 — 사용자 확인 전). `can.comment` 가 거짓이면 폼 대신 한 줄: 「댓글을 받지 않는 게시판입니다」(A-305 「댓글 받기」 끔)·「로그인하면 댓글을 쓸 수 있습니다」+로그인 링크·「댓글을 쓸 수 없습니다」. 서버는 404 → 인증 전 계정 403 → 409 → 422 차례, 1~2,000자(코드 포인트), 답글은 같은 글의 살아 있는 최상위에만. 목록(P-203)의 제목 뒤 「댓글 N」(0 이면 없음). 시험: `CommentsApiTest`·`BoardReadMatrixTest`, `Comments.test`·`BoardListPage.test`, E2E `comments.spec` |
| P-209 | 댓글 수정 | 그대로 | 2-D 구현: 자기 댓글(`can.edit`)의 「수정」은 그 자리 글상자(「댓글 수정」)·「저장」·「취소」, 저장·취소 뒤 초점은 그 댓글. 그사이 지워지거나 숨겨진 댓글은 404 서버 문구를 구역 머리에 보이고 목록을 다시 읽는다. 남의 댓글·숨긴 글·못 읽게 된 게시판의 자기 댓글은 404. 시험: `CommentsApiTest` 「P2D_7_…」, `Comments.test`, E2E `comments.spec` |
| P-210 | 댓글 삭제 | 그대로 | 2-D 구현: 자기 댓글의 「삭제」 확인 대화상자(「댓글을 지울까요?」, lazy chunk — 공개 묶음에 싣지 않는다). 답글이 있으면 툼스톤(본문 비움), 없으면 행 삭제. 툼스톤의 마지막 답글을 지워도 툼스톤은 남는다(사용자 확인 전). 시험: `CommentsApiTest` 「P2D_2_…」, `Comments.test`, E2E `comments.spec` |
| P-211 | 첨부파일 다운로드 | 그대로 | 파일은 API 가 권한 검사 후 내려줌. 2-E2 구현 `GET /api/attachments/{id}`: 한 질의로 첨부 → 부모 글 → 게시판의 공개 모드 술어를 다시 본다(맞다 — 사진과 달리 첨부는 부모 글을 따른다). 없음·못 읽음은 같은 404, 글을 숨기거나 비밀로 바꾸면 같은 주소가 곧바로 404. `attachment`(`filename*` UTF-8)·`nosniff`·`no-store`·CORP `same-origin`(사용자 확인 전). 보기(P-204)의 「첨부 파일」 절이 링크다. 시험: `BoardReadMatrixTest` 「첨부_다운로드는_요청자_열_모두에서_판정_함수와_같고_404_몸은_하나다」, `AttachmentsApiTest` 「글을_숨기거나_비밀로_바꾸면_같은_첨부_주소가_곧바로_404_이고_응답은_no_store」, `PostView.test`, E2E `attachments.spec` |
| P-212 | 검색 결과 | 그대로 | 2-F 구현 `/search`(`SearchPage`): 공개 머리글의 검색 칸(`SiteSearch` — 메뉴와 사용자 칸 사이, 「사이트 검색」 search 역할, 빈 값도 `/search` 로 간다)에서 온다. h1 「검색」, 같은 검색 칸(처음 값은 주소의 `q`), 「전체 N건」(상한이면 「전체 10,000건 이상」), 결과 줄은 게시판 이름·제목·요약·날짜(글자로만 — 제목은 서버 꼴의 슬러그·id 일 때만 글 링크), 쪽 이동(`?q=…&page=n`). 빈 `q` 는 요청하지 않고 「검색어를 입력하세요」, 422 는 서버 문구 알림, 결과 0 은 「검색 결과가 없습니다」(사용자 확인 전). 쿼리 키는 `["boards", "search", …]` 라 로그인·로그아웃이 지운다. 시험: `SearchApiTest`·`BoardReadMatrixTest`, `SearchPage.test`·`PublicShell.test`, E2E `search.spec` |
| P-213 | 본문 사진 | 그대로 | **2-E1 정정**: 사진과 썸네일(`GET /api/media/{id}/thumb`, 긴 변 480)은 uuid 주소를 아는 누구나 받는다 — 비밀글·비공개 게시판의 본문에 넣어도 같다(사용자 결정 「주소를 아는 누구나」, `docs/decisions.md` 「Phase 1-C 사용자 결정」 사진 공개 범위). 권한 검사는 글(본문)에만 있다. 2-E1 앞 이 칸은 「파일은 API 가 권한 검사 후 내려줌」이었다(결정과 반대). 시험: `BoardMediaApiTest` 「GAP_33_비공개_게시판_비밀글_본문의_사진과_썸네일은_익명도_주소로_200_이고_그_글은_404」 |
| P-214 | 본문 사진 올리기 | 그대로 | 2-E1 구현 `POST /api/boards/{slug}/media`: 쓰기 화면(P-205·P-206)의 「사진」 단추 — 그 게시판에 쓸 수 있을 때만. 판정은 게시판 쓰기 술어 404 → 인증 전 계정 403 → 시간당 60장 429(형식이 틀린 시도도 셈 — 사용자 확인 전) → 공용 처리 자리(A-310 과 하나). 검증·재인코딩은 1-C3 그대로이고 480px 썸네일을 함께 만든다. 본문 읽기 시한 60초 408(사용자 확인 전). 편집기 아래 「올린 사진은 주소를 아는 누구나 볼 수 있습니다. 비밀글·비공개 게시판에 넣어도 같습니다」(사용자 확인 전). 작업 로그 없음. 시험: `BoardMediaApiTest`·`RequestSizeLimitTest`, `PostEditPage.test`, E2E `gallery.spec` |
| P-301 | 상품 목록 | 그대로 | 3-B 구현 `/shop`(`ProductList`, 공개 쇼핑몰 chunk `storefront` — 사이트가 shop 일 때만 받고, cms 는 찾을 수 없음): `GET /api/shop/products` 쪽 20개(1~100 — 손으로 고친 주소는 고쳐 읽는다), 정렬 넷(신상품·낮은 가격·높은 가격 — 판매 중 조합의 최저 단가·이름). 카드는 썸네일·이름 링크·`12,000원`(단가가 여럿이면 「~」, 판매 중 조합이 없으면 「판매 준비 중」)·「품절」. 질의 하나. 쇼핑몰 화면 위 띠(카테고리 트리·검색·「장바구니 (n)」). 시험: `StorefrontApiTest` 「P3B_2_…」, `ProductList.test`, `ShopRoute.test`, E2E `shop-storefront.spec` |
| P-302 | 카테고리별 목록 | 그대로 | 3-B 구현 `/shop/c/:slug` — 그 카테고리와 자손의 상품, 제목은 카테고리 이름, 없는 카테고리는 찾을 수 없음. 질의 둘. 시험: `StorefrontApiTest` 「P3B_3_…」, `ProductList.test`, E2E `shop-storefront.spec` |
| P-303 | 상품 상세 | 그대로 | 3-B 구현 `/shop/p/:slug`(`ProductDetail`): 판매 중 조합만(단가·재고 수 — R-1 사용자 확인 전), 옵션 그룹마다 고르기, 사진(첫 장 본 사진, 나머지 lazy), 설명은 평문. 숨긴 상품·없는 주소는 같은 404. 「장바구니에 담기」는 옵션을 모두 고르기 전·품절·판매하지 않는 조합이면 꺼진다. 질의 넷. 시험: `StorefrontApiTest` 「P3B_5_…」, `ProductDetail.test`, E2E `shop-storefront.spec` |
| P-304 | 옵션 조합 조회 (htmx) | 재설계 | htmx 조각 → API 로 흡수. 3-B 구현: 상세 응답이 판매 중 조합 전부를 싣고, 화면이 고른 옵션으로 조합을 찾는다(따로 묻지 않는다). 없으면 「판매하지 않는 조합입니다」. 시험: `ProductDetail.test` 「P3B_20_그룹_둘을_고르면_…」·「P3B_20_판매_중_조합이_없는_선택은_…」 |
| P-305 | 상품 검색 | 그대로 | 3-B 구현 — 목록의 `?q=`(P-301 과 같은 화면·API, 띠의 검색 칸). 시험: `StorefrontApiTest` 「P3B_4_…」, `ProductList.test` |
| P-306 | 상품 이미지 | 그대로 | 파일은 API 가 권한 검사 후 내려줌. 3-A2 구현(API 만 — 공개 상품 화면은 3-B): `GET /api/shop/images/{id}`·`/thumb` 은 세션을 읽지 않고 부모 상품의 `is_visible` 을 같은 질의에서 본다 — 숨긴 상품·없는 id·UUID 아님은 같은 404 몸. `no-store`(R-22 — 3-B 스펙 전에 다시 묻는다). 시험: `ProductImagesApiTest` 「P3A2_16_…」, `GatingTest` 「P3A2_19_…」 |
| P-401 | 장바구니 담기 | 그대로 | 3-B 구현 `POST /api/shop/cart/items` `{variant_id, quantity}` → 204. 없음·숨김·판매 중지는 같은 404, 재고·999·100가지는 422(이미 담긴 수를 문구에 싣는다), 숫자 아닌 글자는 400. 비회원은 성공한 첫 담기에서만 세션이 생긴다. 익명 IP 한도 둘(R-4). 화면은 상세의 담기 단추와 「장바구니에 담았습니다」·「장바구니 보기」. 시험: `CartApiTest` 「P3B_7~11_…」, `RateLimitTest`, `ProductDetail.test` |
| P-402 | 장바구니 보기 | 그대로 | 3-B 구현 `/cart`(`CartPage`)·`GET /api/shop/cart` — 늘 현재 단가, 줄 상태 셋(`ok`·`short` 「재고가 부족합니다(남은 수량 N개)」/「품절」·`unavailable` 「판매하지 않는 상품입니다 — 빼 주세요」), 합계는 `ok` 줄만, 20억 초과 안내, 빈 장바구니는 「상품 보러 가기」, 「장바구니 비우기」(확인). 키 없는 익명은 질의 없이 빈 장바구니이고 세션을 만들지 않는다. 「주문하기」·배송비는 3-C. 시험: `CartApiTest` 「P3B_14_…」, `CartPage.test`, E2E `shop-storefront.spec` |
| P-403 | 장바구니 수량 변경 | 그대로 | 3-B 구현 `POST /api/shop/cart/items/{id}` `{quantity}` — 1~999·재고, 판매 중지 줄은 422(빼기만, R-14), 남의 줄은 어떤 수량이든 404. 화면은 1~999 정수가 아니면 보내지 않고, 성공·422 뒤 장바구니를 다시 읽는다. 시험: `CartApiTest` 「P3B_12_…」·「P3B_13_…」, `CartPage.test`, E2E `shop-storefront.spec` |
| P-404 | 장바구니 항목 삭제 | 그대로 | 3-B 구현 `POST /api/shop/cart/items/{id}/delete`(확인 「장바구니에서 뺄까요?」 뒤, 단추 「<이름> 빼기」) — 남의 줄·없는 줄·UUID 아님은 같은 404. 비우기 `POST /api/shop/cart/clear` 는 자기 장바구니만. 시험: `CartApiTest` 「P3B_12_…」, `CartPage.test` |
| P-405 | 주문서 작성 | 그대로 | 3-C 구현 `/checkout`(`CheckoutPage`, storefront chunk)·`GET /api/shop/checkout`(질의 넷 — 줄·라벨·배송 설정·시행 중 약관): 줄·상품 합계·배송비(0 이면 「무료」)·결제 금액. 빈 장바구니·살 수 없는 줄·20억(배송비 포함)이면 폼이 없다. 폼은 주문하는 분(회원은 계정 이메일을 글자로)·받는 분(우편번호는 글자 칸)·약관 동의이고, 서버와 같은 판정으로 보내기 전에 본다. 장바구니의 「주문하기」는 줄이 있고 모두 `ok` 이고 20억이 아닐 때만 보인다. 시험: `CheckoutApiTest`, `CheckoutPage.test`, `CartPage.test`, E2E `shop-checkout.spec` |
| P-406 | 주문 생성 | 그대로 | 3-C 구현 `POST /api/shop/orders`(받을 칸 아홉 — 금액 칸 없음): 한 트랜잭션에서 장바구니 행 → `site.type` `FOR SHARE` → 상품 `KEY SHARE` → 조합 `NO KEY UPDATE`(id 순) → 잠금 뒤 줄 다시 읽기 → 판정(판매·재고·20억)·금액·배송비 → 주문·품목 스냅샷·동의 → 재고 차감 한 문장 → 산 줄 지우기. 201 은 `payment_pending` 이고 화면은 응답 금액의 접수 패널이다(결제 단추 없음 — R-19). 비회원은 커밋 뒤 세션 ID 를 바꾼다(같은 세션의 동시 요청이 되돌릴 수 있다 — R-26, 사용자 확인 전). 인증 전 회원 403, 한도는 비회원 IP·회원 계정 분당 10(R-6), DB 오류는 SQLState·제약 이름만 로그에 남긴다. 시험: `OrderApiTest`, `RateLimitTest` 「P3C_13_…」, `CheckoutPage.test`, E2E `shop-checkout.spec` |
| P-407 | 결제창 호출 | 그대로 |  |
| P-408 | 결제 승인 (successUrl) | 그대로 |  |
| P-409 | 결제 실패 (failUrl) | 그대로 |  |
| P-410 | 주문 완료 | 그대로 |  |
| P-411 | 약관 보기 | 그대로 | 3-C 구현 `/shop/terms/:id`(`TermsView`)·`GET /api/shop/terms/{id}` — 시행 중·지난·폐기된 버전은 200, 시행 전·없음·UUID 아님은 같은 404. 제목은 「종류 (버전)」, 본문은 글자. 시험: `TermsApiTest` 「P3C_19_P_411_…」, `TermsView.test` |
| P-501 | 내 주문 목록 | 그대로 |  |
| P-502 | 주문 상세 | 그대로 |  |
| P-503 | 비회원 주문 조회 폼 | 그대로 |  |
| P-504 | 비회원 주문 조회 실행 | 그대로 |  |
| P-505 | 배송 조회 | 그대로 |  |
| P-506 | 취소 요청 | 그대로 |  |
| P-507 | 부분 환불 요청 | 그대로 |  |
| P-508 | 취소·환불 상태 | 그대로 |  |
| P-509 | 주문서·영수증 | 그대로 |  |
| P-510 | 구매확정 | 그대로 |  |
| P-511 | 반품 요청 | 그대로 |  |
| P-512 | 교환 요청 | 그대로 |  |
| P-513 | 반품·교환 내역 | 그대로 |  |
| P-514 | 교환 차액 결제 | 그대로 |  |
| P-901 | sitemap.xml | 재설계 | SPA 화면이 아니라 서버 엔드포인트 |
| P-902 | robots.txt | 재설계 | SPA 화면이 아니라 서버 엔드포인트 |
| P-903 | 404 오류 | 재설계 | SPA 화면이 아니라 서버 엔드포인트 |
| P-904 | 500 오류 | 재설계 | SPA 화면이 아니라 서버 엔드포인트 |
| P-905 | 결제 웹훅 수신 | 재설계 | SPA 화면이 아니라 서버 엔드포인트 |
| P-906 | 테마 정적 자산 | 재설계 | SPA 화면이 아니라 서버 엔드포인트 |
| P-907 | 헬스체크 | 재설계 | SPA 화면이 아니라 서버 엔드포인트 |
| A-101 | 대시보드 | 그대로 |  |
| A-102 | 관리자 셸 (레이아웃·메뉴) | 그대로 |  |
| A-201 | 사이트 설정 | 그대로 | 1-E3: 「이메일 인증 필수」(끄는 저장만 재인증, 켜는 저장은 미확인 계정 세션을 끊고 요청자 본인이 미확인이면 409)·「가입 방식」(링크·비밀번호, 인증 켬일 때만 고름)·「회원가입 받지 않음」. 요약은 바뀐 키 이름. 저장 단추는 서버가 재인증을 물을 때만 대화상자를 연다. 시험: `SettingsApiTest`, `AuthSettingsTest`, `SettingsPage.test`, E2E `signup.spec`; 3-A1: 「사업자 정보」 절(열 칸, 「입력한 항목만 공개 화면 바닥글에 나옵니다」, 바꾼 칸이 있을 때만 열 칸을 보낸다, 422 는 `errors["business.<키>"]` 로 그 칸 옆), shop 이면 저장된 값 기준 의무 8칸 경고. 「사이트 유형」 카드(설정 폼과 별도): 지금 유형, 안내 한 줄 「사이트 유형은 「관리자」 역할만 바꿀 수 있습니다」(단추는 막지 않고 서버 403 문구), 확인 대화(재기동·메일·제한기, shop → cms 면 화면·메뉴), 202 → 대기(1초마다 `/api/site`, 60초 시한·「다시 시도」) → `/admin/settings` 새로 읽기, 204 → site 다시 읽기(계획 해석 7). 시험: `SettingsApiTest`·`SiteTypeApiTest`, `SettingsPage.test`, E2E `shop-gating.spec` |
| A-202 | 테마 목록·활성화 | 재설계 | D-1 (가) 런타임 토큰·레이아웃으로 결정. 1-D3: `/admin/themes` 목록·켜기·미리보기(`theme.view`·`theme.activate`) |
| A-203 | 테마 업로드 | 재설계 | D-1 (가) 런타임 토큰·레이아웃으로 결정. 업로드는 설정·자산만, JS 실행 없음. 1-D3: JSON 선언 한 파일 올리기·삭제(`theme.upload`, 재인증, 활성·내장 409, 20개 상한) |
| A-204 | 메뉴 관리 | 그대로 |  |
| A-205 | 메일 발송 설정 | 그대로 | 1-E1: `/admin/mail`(관리자 메뉴 아홉째 「메일 설정」). `settings.update` 로 보고, 저장·시험 발송은 superuser 만 한다(아니면 읽기 전용 목록과 안내). 원문과 다른 곳(1-E 스펙 16.2): 메일 링크 기준 주소(`site.url`)를 읽기 전용으로 보인다, 원문 화면 대신 관리자 메뉴 항목이다, 시험 발송 실패는 200 의 분류와 SMTP 응답 코드만 준다(원문 「SMTP 오류 요약」 대신), 비밀번호 칸은 「빈 칸 = 유지」에 더해 사용자를 비우면 지우고 호스트·포트·보안 연결·사용자를 바꾸면 다시 받는다. 시험: `MailApiTest`, `MailPage.test`, E2E `mail.spec` |
| A-206 | 소셜 로그인 설정 | 그대로 |  |
| A-207 | 약관 관리 | 그대로 | 3-C 구현 `/admin/shop/terms`(`TermsPage`, 관리 shop chunk, `settings.update`, 재인증 없음 — R-13): 목록(종류·버전·시행 시각·필수·「시행 중」·「폐기」 표지, 본문은 `details` 안의 글자), 추가 폼(시행 시각을 비우면 지금, 확인 「추가한 약관은 고치거나 지울 수 없습니다. 추가할까요?」). 고치기·지우기·폐기 단추는 없다(폐기는 SQL 로만 — R-11). 시행 중인 필수 약관이 없으면 경고한다. 작업 로그 `terms.create`. 시험: `TermsApiTest`, `TermsPage.test`, `OplogPage.test` |
| A-209 | 결제 설정 | 그대로 |  |
| A-210 | 파일 저장소 설정 | 그대로 |  |
| A-211 | 검색 노출 | 그대로 |  |
| A-212 | 테마 화면 | 재설계 | D-1 (가) 런타임 토큰·레이아웃으로 결정. 후속(U1) |
| A-301 | 페이지 목록 | 그대로 |  |
| A-302 | 페이지 편집 | 그대로 |  |
| A-303 | 페이지 발행 | 그대로 |  |
| A-304 | 게시판 목록 | 그대로 | 2-A2 구현 `/admin/boards`(`board.view`): 이름(편집 링크)·주소·부여 행 수, 0 이면 「부여 없음 — 관리자만 봅니다」를 글자로. 쪽 나누기 없음(S-28). 2-B: 「글」 열(숨긴 글·비밀글 포함 글 수) |
| A-305 | 게시판 생성·설정 | 그대로 | 2-A2 구현 `/admin/boards/new`·`/admin/boards/:id`: 이름·주소·모양·쪽당 글 수, 만들 때만 프리셋 라디오 셋(기본값 없음). 저장·삭제는 `board.manage` 일 때만, 삭제는 확인 대화상자(범위 부여 행 수) + 재인증. 메뉴는 지우지 않는다(BQ24 — 원문의 메뉴 삭제·409 확인 단계를 뒤집음). 2-B: 「비밀글 허용」 체크(기본 거짓), 삭제 대화상자가 함께 지워질 글 수를 말한다(글은 CASCADE). 2-C: 편집 화면(`board.manage`)에 「필드 관리」 링크(A-306). 2-E1: 「목록 모양」 고르기(「목록」·「갤러리」, 새 게시판 기본 「목록」 — 사용자 확인 전), 읽기 전용에 「목록 모양」 줄. 2-E2: 「파일 첨부 허용」 체크(새 게시판 기본 끔), 읽기 전용에 「파일 첨부 허용 예·아니요」 줄(사용자 확인 전), 삭제가 첨부 파일 실물까지 지운다. 시험: `BoardsApiTest`, `BoardEditPage.test` |
| A-306 | 커스텀 필드 스키마 편집기 | 그대로 | 2-C 구현 `/admin/boards/:id/fields`(`BoardFieldsPage`, A-305 의 「필드 관리」 링크 — `board.manage` 일 때만): 목록(순서·키 순)과 추가·고치기·지우기. 칸은 키·라벨·타입(이름표 여덟)·필수·목록에 보임·선택지(한 줄에 하나, 선택형일 때만)·순서. 고치기에서 키나 타입을 바꾸면 저장 전에 묻고, 지우기는 「이미 쓴 글의 값은 남고 화면에만 보이지 않습니다」를 묻는다. 쪽 나누기 없음(S-28) |
| A-307 | 글 관리 | 그대로 | 2-F 구현 `/admin/posts`(`PostsModPage`, 메뉴 「글 관리」 — 「게시판」 뒤·「댓글 관리」 앞, `post.moderate`): 게시판 고르기(「모든 게시판」+ 조정할 수 있는 게시판만), 최신순 100줄(게시판 이름·제목·글쓴이·「게시됨」/「숨김」·「공지」·「비밀글」·시각, 숨긴 글 포함, 비밀글은 `post.read_secret` 이 있거나 작성자일 때), 줄마다 고르기 칸. 고른 글이 있을 때만 「숨기기」·「보이기」·「고정」·「고정 풀기」·「삭제」(확인 대화상자 「글을 지울까요?」)와 「옮길 게시판」 고르기가 보이고, 「옮기기」는 옮길 게시판을 고른 뒤에만 보인다(사용자 확인 전). 보내는 id 는 지금 화면에 있는 줄만, 옮길 게시판은 지금 응답의 `boards` 만이다. 「이전」·「다음」은 커서 스택. 공개 글 링크가 없다(응답에 슬러그가 없고 숨긴 글은 공개 경로에서 404). 원문의 「수정」은 없다(S-13). 범위 밖 403·보이지 않는 대상 404 와 `post.denied` 행, 동작마다 글마다 `post.*` 행(작업 로그 이름표 「글 숨김」·「글 보이기」·「글 고정」·「글 고정 풀기」·「글 삭제」·「글 이동」·「글 조정 거절」). 재인증 대상 아님. 시험: `PostsModApiTest`·`BoardReadMatrixTest`·`ReauthTargetsTest`, `PostsModPage.test`·`AdminLayout.test`·`OplogPage.test` |
| A-308 | 댓글 관리 | 그대로 | 2-D 구현 `/admin/comments`(`CommentsModPage`, 메뉴 「댓글 관리」, `comment.moderate` — 범위 조정자에게도 메뉴가 보이고 판정은 서버): 게시판 고르기(「모든 게시판」+ 조정할 수 있는 게시판만), 최신순 100줄(글 제목·작성자·시각·본문, 툼스톤은 「삭제됨」이고 작성자는 보임 — 사용자 확인 전), 줄마다 고르기 칸과 「수정」(그 자리 글상자), 「선택 삭제」(확인 대화상자, 고른 것이 있을 때만), 「이전」·「다음」은 화면 상태의 커서 스택(새로 고치면 첫 쪽, 게시판·쪽을 바꾸면 고름을 비움 — 사용자 확인 전). 범위 밖 403·보이지 않는 대상 404 와 `comment.denied` 행, 삭제는 `comment.delete` 행(작업 로그 이름표 「댓글 삭제」·「댓글 조정 거절」). A-305 에 「댓글 받기」 체크(기본 참). 시험: `CommentsModApiTest`·`CommentLockTest`·`BoardReadMatrixTest`·`ReauthTargetsTest`, `CommentsModPage.test`·`AdminLayout.test`·`OplogPage.test`·`BoardEditPage.test` |
| A-309 | 첨부파일 관리 | 그대로 | 2-E2 구현 `/admin/attachments`(`AttachmentsModPage`, 메뉴 「첨부 관리」 — 「댓글 관리」 뒤, `post.moderate`): 게시판 고르기(「모든 게시판」+ 조정할 수 있는 게시판만), 최신순 200줄(글 제목·파일 이름·크기·시각, 숨긴 글의 첨부 포함, 비밀글은 `post.read_secret` 이 있을 때), 줄마다 「삭제」(확인 대화상자), 「이전」·「다음」은 커서 스택. 내려받기 링크가 없다(공개 경로는 숨긴 글의 첨부를 관리자에게도 404 — 사용자 확인 전). 범위 밖 403·보이지 않는 대상 404 와 `attachment.denied` 행, 삭제는 `attachment.delete` 행과 파일 실물 삭제(작업 로그 이름표 「첨부 삭제」·「첨부 조정 거절」). 재인증 대상 아님. 시험: `AttachmentsModApiTest`·`BoardReadMatrixTest`·`ReauthTargetsTest`·`LauncherTest`, `AttachmentsModPage.test`·`AdminLayout.test`·`OplogPage.test` |
| A-310 | 페이지 사진 올리기 | 그대로 | 2-E1: 긴 변 480px 썸네일을 함께 저장(`media.thumb_mime`), 처리 자리는 P-214 와 공용 하나, 본문 읽기 시한 60초 408(사용자 확인 전). 올리기 함수는 관리 편집 화면(`PageEditPage`)에만 있다 — 공개 쓰기 JS 에 이 경로 글자가 없다. 시험: `MediaApiTest`, `PageEditPage.test`·`RichEditor.test`, E2E `editor.spec`·`boards.spec` |
| A-401 | 사용자 목록 | 그대로 |  |
| A-402 | 사용자 상세·편집 | 그대로 | 1-E4: 표시 이름 수정 칸(`POST /api/admin/users/{id}/display-name`, `user.update`, 재인증 대상 아님, 상한 100). 시험: `UsersApiTest`, `UserDetailPage.test`. 1-E2: 상세의 「비밀번호」 줄(`password_set`)과 「비밀번호 재설정」 단추(`POST /api/admin/users/{id}/reset-password`, `user.reset_password`, 재인증 대상, 자기 계정·R6 403, 메일 설정이 없거나 봉투에 실을 수 없는 주소면 409, 비활성 대상은 메일 없이 비우기만). 새 사용자는 링크 방식(비밀번호 칸 없음, 메일 설정이 없으면 안내·409). 원문과 다른 곳(16.2): 강제 재설정의 회수·발급이 한 트랜잭션, 비활성 대상에 메일을 보내지 않는다. 시험: `ResetPasswordApiTest`, `UsersApiTest`, `UserDetailPage.test`·`UserNewPage.test`, E2E `users.spec`·`password.spec`. 경고 줄은 1-E3. 1-E3: 상세에 `email_verified_at`, 확인하지 않은 계정(인증 시각 없음 ∧ 비밀번호 있음)에 경고 줄 「이메일 주소를 확인하지 않은 계정입니다. …」(인증 켬이면 한 문장을 잇고, 「역할 부여」 칸의 설명에 든다). 시험: `UsersApiTest`, `UserDetailPage.test`, E2E `signup.spec` 「인증 끔: …」 2-G: 계정 칸 뒤 「회원 항목」 — 지금 정의된 항목의 값만 정의 순으로 읽기 전용(값은 글자로만, `url` 은 `linkHref` 를 지난 것만 링크). 값이 없으면 절이 없다. A-401 목록에는 값이 없다. 시험: `UserFieldsApiTest` 「P2G_9_…」 둘, `UserDetailPage.test` 「P2G_9_…」 |
| A-403 | 역할 목록·정의 | 그대로 | 2-A1: 부여 줄이 (키, 게시판)이고 범위 줄은 키 옆에 「(게시판: 이름)」. 같은 키의 전역 줄과 범위 줄은 따로 보이고 전역이 먼저다. 응답에 `boards`·`scoped`(범위 가능 권한), 질의 수 4(행 수와 무관). 시험 `RolesApiTest` 「같은_키의_전역과_범위_부여는_두_줄이고_전역이_먼저」, `RolesPage.test` |
| A-404 | 역할 권한 편집 | 그대로 | 2-A1: 범위 가능 권한을 고르면 게시판 고르기(기본 「모든 게시판」 = 전역)가 보이고, 빼기는 그 줄의 `board_id` 만 보낸다. 고르기에서 빠지는 것은 전역으로 가진 키뿐이다. 없는 게시판·범위 불가 키는 422 `errors.board_id`. 시험 `RolesApiTest` 「P2A_3_…」·「P2A_6_…」, `RolesPage.test` 새 일곱 |
| A-405 | 사용자 역할 부여 | 그대로 |  |
| A-406 | 회원 프로필 항목 정의 | 그대로 | 2-G 구현 `/admin/user-fields`(`UserFieldsPage` — A-306 과 같은 본문 `FieldDefsPage`, 메뉴 「회원 항목」은 「사용자」 바로 뒤, `user.update`): 목록(순서·키 순)과 추가·고치기·지우기. 칸은 키·라벨·타입(이름표 여덟)·필수·선택지(선택형일 때만)·순서 — 「목록에 보임」은 없다(S-20). 고치기에서 키나 타입을 바꾸면 회원 값 안내로 묻고, 지우기는 「회원이 넣은 값은 남고 화면에만 보이지 않습니다」를 묻는다. 쪽 나누기·개수 상한 없음. 시험: `UserFieldsApiTest`, `UserFieldsPage.test`, E2E `user-fields.spec` |
| A-501 | 상품 목록 | 그대로 | 3-A2 구현 `/admin/shop/products`(`ProductsPage`, 메뉴 「상품」은 「카테고리」 앞, `product.view`, 쇼핑몰일 때만): 검색·공개 거르기·쪽이 주소의 `?q=&visible=&page=`. 열은 사진(관리 썸네일, `alt=""`)·이름(편집 링크)·주소·기본가(`12,000원`)·공개·판매 중 조합·재고(판매 중 합 0 이면 「품절」, 판매 중 조합이 없으면 「판매할 조합 없음」). 관리 썸네일 GET 은 관리자 IP 한도에서 빠진다(R-20). 시험: `ProductsPage.test`, `ProductsApiTest` 「P3A2_5_…」, `RateLimitTest`, E2E `shop-products.spec` |
| A-502 | 상품 편집 | 그대로 | 3-A2 구현 `/admin/shop/products/new`(`product.manage`)·`/admin/shop/products/:id`(`product.view`) — 한 부품 `ProductEditPage`. 기본 정보 폼(이름·주소·설명·기본가 — 쉼표를 떼고 정수만·공개는 편집에서만·카테고리 트리 체크박스)과 「상품 지우기」(확인). 새 상품 201 이면 편집 주소로 간다 — `product.view` 가 없는 역할은 옮기지 않고 폼을 비우며, 새 상품·카테고리 화면에 안내 한 줄이 있다(R-11). 사진 칸: 썸네일 격자(첫 장 「대표」), 고른 파일을 차례로 한 장씩 올리고 거절은 파일 이름과 서버 문구, 10장이면 입력이 꺼진다. 시험: `ProductEditPage.test`, `ProductImages.test`, `CategoriesPage.test`, E2E `shop-products.spec` |
| A-503 | 옵션·재고 편집기 | 그대로 | 3-A2 구현(편집 화면의 칸 둘): 옵션 칸(그룹 셋까지·값은 줄 단위·확인 대화의 R-4 문장·`errors.options` 는 칸 위)과 조합 표(조합·SKU·바코드·가격 차액·단가·재고·재고 조정·판매 중지, `role="region"` 상자 「조합 표」). 바뀐 행만 보내고 재고는 `stock_delta` 로만. 원문의 「(또는) 재고 버전」 선택 칸은 없다(R-6 — 사용자 확인 전). 곱 밖 조합은 `<details>` 안에서 판매 중지 칸이 꺼진다. 시험: `ProductOptions.test`, `ProductVariants.test`, `VariantsApiTest`, E2E `shop-products.spec` |
| A-504 | 주문 목록 | 그대로 |  |
| A-505 | 주문 상세 | 그대로 |  |
| A-506 | 주문 상태 변경 | 그대로 |  |
| A-507 | 취소·환불 처리 | 그대로 |  |
| A-508 | 결제 목록 | 그대로 |  |
| A-509 | 상품 카테고리 관리 | 그대로 | 3-A1 구현 `/admin/shop/categories`(`CategoriesPage` — 관리자 커머스 chunk 하나 `features/admin/shop/`, 메뉴 「카테고리」는 「테마」 뒤, `product.manage`, 사이트 유형이 쇼핑몰일 때만 라우트·메뉴 — cms 면 「찾을 수 없습니다」이고 chunk 를 받지 않는다): 부모 사슬로 들여쓴 트리(DB 고리에서도 멈춤), 만들기(이름·주소·상위·순서), 고치기(이름·상위·순서 — 주소는 글자로만), 삭제(확인, 하위가 있으면 서버 409 문구). 원문의 라우트 다섯은 고치기 하나로(R-14). 시험: `CategoriesApiTest`, `CategoriesPage.test`, `AdminGate.test`·`AdminLayout.test`, E2E `shop-gating.spec` |
| A-510 | 배송 정보·송장 입력 | 그대로 |  |
| A-511 | 반품·교환 처리 | 그대로 |  |
| A-512 | 커머스 정책 설정 | 그대로 | 3-C 구현(배송 칸 둘) `/admin/shop/policy`(`PolicyPage`, `settings.update`, 재인증 없음): 주문 배송비·무료 배송 기준액(0 이면 늘 유료). 정수 칸은 상품 기본가와 같은 규칙이고 원 단위 미리보기가 있다. 저장은 한 트랜잭션이다(바뀐 키만 `settings.update` 기록, 기록이 실패하면 되돌림). SQL 로 깨진 값은 0 으로 떨어지지 않고 500 이다. 나머지 정책 칸은 뒤 단계. 시험: `PolicyApiTest`, `PolicyPage.test` |
| A-513 | QR 라벨 발행 | 그대로 |  |
| A-514 | 재고 입고 | 그대로 |  |
| A-515 | 재고 조사 | 그대로 |  |
| A-516 | 출고 피킹 대조 | 그대로 |  |
| A-517 | 재고 | 그대로 |  |
| A-601 | 작업 로그 | 그대로 |  |
| A-602 | 시스템 정보 | 그대로 |  |
| A-603 | 웹훅 수신 이력 | 그대로 |  |
| A-604 | 백업 내려받기 | 그대로 |  |
