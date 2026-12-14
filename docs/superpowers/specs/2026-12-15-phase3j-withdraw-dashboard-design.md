# Phase 3-J 설계 — 탈퇴·사용자 삭제·대시보드

작성 2026-12-15(초안), **2026-12-15 확정본** — 독립 검토(Critical 0·Important 5·Minor)와 그 검토의 DB 실측을 코드에서 다시 확인해 반영했다. 6절 「사용자 확인 전」은 답을 받기 전이다. 이 스펙은 각 항목의 추천안으로 만든다(RJ-1·RJ-3 포함 — 답이 다르면 그 부분을 고친다). 코드·빌드·시험은 하지 않았다. 원문 ondolith 는 읽기만 했다.

- **입력**:
  - 개요 3-J 절(`2026-12-10-phase3-commerce-overview.md:322-328`)·화면 표(:87-88·:92)·권한 행(:130)·넘어온 것(:438-442·:448)·측정(:533).
  - 앞 단계가 3-J 로 넘긴 것: 3-A1 스펙:42·:458 R-11(대시보드 사업자 경고, 부록 A:108), 3-F 스펙:48·:524(주문 요약은 `order.view` 일 때만), 3-G 스펙:484(환불 합의 정의), 3-B 스펙:85(회원 장바구니는 계정 삭제 때 CASCADE), decisions.md:3968(작성의 23503), :3301·:3345(최근 글은 BQ11 술어, 읽기 술어 시험 표의 대시보드 행), :3263(BQ1), :184·:194(Q14).
  - 요청서 3.2(`request-core.md:120`·:134)·3.7(:191-192).
  - 원문 10:65·181·183, 11:91·188, 12:120-123, 13:16-20·36·334-338, 15:107·244·379·479-480·530·565-571·582, 19:523-560·1953·3017·3040-3080, 30:59-97·106-118·832-836·1074-1082, 50:235, 80:110·131, 81:100·119·125, 86:42·54.
  - 원문 코드는 근거로만 읽었다: `internal/app/handler_account.go:217-277`(P-110), `internal/admin/handlers.go:836-894`(A-101)·`:1185-1210`(삭제), `internal/auth/store.go:336-355`, `internal/app/templates/admin/dashboard.html`.
- **표기**: 「확인」 = 파일·응답을 직접 본 사실, 「추정」, 「미확인」. 원문 `NN:줄` = 원문 `docs/NN-*.md`. 백엔드는 클래스 파일 이름, 프런트는 `src/front/src/…` 전체 경로로 적는다. **번호**: 결정 `PJ-n`, 완료 기준 `P3J-n`, 사용자 확인 전 `RJ-n`.
- **검토 반영 자리**: I-1 → PJ-2 ③·P3J-2·변이 / I-2 → P3J-1(소스 검사를 빼고 409 뒤 행 그대로) / I-3 → 2절 P-110·P3J-10 / I-4 → 2절 P-110 안내·체크 / I-5 → PJ-2 ④·3절 주문 행·P3J-1 / 실측 → 5절 1~3 결과 줄 / Minor → PJ-1(두 인자 `LastAdmin.run`·`account/` 새 클래스·`DEACTIVATE` 공유·확인 토큰 삭제·409 기록 안 함), PJ-2(마지막 관리자 409 기록), PJ-9·P3J-8(재현 꼴), 6절 한계(`user.delete` 의 넓은 권한·경쟁에서 진 쪽 기록), 0절(개요 「V29」), 표기(프런트 전체 경로).

## 0. 범위

- **한 PR**: P-110 탈퇴, A-402 삭제, A-101 대시보드(사업자 경고·최근 글·최근 주문), 작성의 23503 정리. 탈퇴·삭제와 대시보드는 서로 닿지 않는다 — 나눠야 하면 둘로 나뉜다.
- **마이그레이션 하나**: `V32__user_delete.sql` — 권한 한 행(PJ-3). 마지막은 V31 이다(`V31__return_split.sql`, 확인). 개요 :326·:346 의 「V29」는 3-H2a 가 쓴 번호라 이 커밋에서 V32 로 고쳤다. 3-I RI-2 가 (ㄷ)로 정해지면 V33 이 된다.
- **새 의존성 없음.**
- **위젯은 원문 완료 기준이 아니다.** 원문 81:119 「A-101 대시보드는 선택(FR-702)이므로 빈 셸이어도 완료」. 위젯은 이 저장소의 Ruling(decisions.md:3301)이다. 그래서 원문 코드처럼 위젯마다 5줄로 줄인다(`handlers.go:836` `dashboardItems = 5`).
- **브랜치**: `feat/phase3j-withdraw-dashboard` 는 `feat/phase3i-stock` 위에 쌓였다.
- **범위 밖**:
  - 탈퇴 때 개인정보 칸 비우기(RJ-1 (다)), 진행 중 주문 검사(RJ-3 (나))
  - 매출·환불 합계(RJ-5), 위젯 개인화(원문 18:61 OPEN-33)
  - 메일 미설정 경고 — 원문 대시보드 코드에 있지만(`handlers.go:890-892`) FR-702·FR-711 밖이다
  - 관리자 메뉴 숨김 FR-720 — CQ23 (가), Phase 6
  - 비밀번호를 정하지 않은 가입 계정의 자동 정리(1-E M-6) — A-402 삭제가 생기는 것으로 처분한다(개요:441). 자동 정리는 FR-216 과 함께
  - A-402 비활성화가 확인 토큰을 지우게 하기 — 탈퇴만 지운다(PJ-1). 확인 토큰은 활성 계정만 쓴다(EmailVerification.java:36-38)
  - 백업 안에 남은 지운 데이터(Phase 4)
  - 메모리 측정 — Phase 3 끝, 이 단계 뒤 한 번(개요:533)

## 1. 결정

| # | 결정 | 근거 | 버린 대안 |
|---|---|---|---|
| **PJ-1** | **P-110 탈퇴는 비활성화만 한다**(RJ-1 (가), 사용자 확인 전). `POST /api/me/withdraw {password}`(`@SignedIn`, CSRF). 차례는 P-109(MeController.java:154-210)와 같다.<br>① `password` 가 비었으면 422 `errors.password` 「필수입니다」, 1,000자 초과면 「1000자 이하」<br>② 버킷 `reauth:<id>`(MeController.java:164 — 관리자 재인증·P-109 와 한 버킷). 넘으면 429(`ApiErrors.tooMany` — SignupController.java:135 꼴)<br>③ 비밀번호 대조 — 재인증 창이 열려 있어도 매번 한다. 틀리면 422 `errors.password` 「비밀번호가 올바르지 않습니다」. 계정을 읽지 못한 것은 500(MeController.java:172-180 꼴)<br>④ `LastAdmin.run(본인 id, 쓰기)` — **두 인자**(LastAdmin.java:39, 요청자 superuser 로 본다). 본인이므로 R6 이 없다. 쓰기는 한 트랜잭션에서 `LastAdmin.DEACTIVATE`(아래) → 1행이면 재설정 토큰 회수(`PasswordReset.revoke`, :189) → 확인 토큰 회수(`EmailVerification.revoke`, 새 public 메서드 — 있는 `DELETE` 상수 :27 를 쓴다). REFUSED 면 409 「마지막 관리자 계정은 탈퇴할 수 없습니다」(원문 19:549 문구)이고 **기록하지 않는다**(본인 화면의 실패다 — P-109 의 422 와 같다). GONE 이면 세션을 버리고 401(MeController.java:213-220 꼴)<br>⑤ 이 세션을 버린다(`invalidate`·`SecurityContextHolder.clearContext`) ⑥ 기록(PJ-4 — 커밋 뒤 `record`) ⑦ 204<br>본문의 `user_id`·`is_active`·`hard_delete` 는 읽지 않는다(원문 19:536-541). 확인 체크는 화면에만 둔다(MeController.java:63 관례). 입력 레코드는 `toString` 으로 비밀번호를 가린다(MeController.java:66-70 꼴).<br>**처리기는 `account/WithdrawController`(새 클래스)다.** auth 에 두면 보안 층(auth)이 admin 의 `LastAdmin` 을 부른다 — 피한다. 대가: account → admin 이 새로 생기고, admin → account(UsersController → `PasswordReset`)가 이미 있어 **두 패키지가 서로 부른다**. 패키지 순환 검사는 이 저장소에 없고(ArchUnit 없음 — 확인), auth ↔ account(LoginController → `EmailVerification`)·auth ↔ shared 도 이미 서로 부른다(확인).<br>**`DEACTIVATE` 공유**: UsersController.java:85-88 의 private 상수를 `LastAdmin` 의 `public static final String DEACTIVATE` 로 옮기고 A-402 비활성화·탈퇴가 같은 글자를 쓴다. 새 의존 방향이 생기지 않는다(account → admin 은 `LastAdmin` 때문에 이미 필요하다). `LastAdmin` 은 「보유자를 줄이는 쓰기는 모두 이것을 거친다」는 곳이다(LastAdmin.java:11).<br>**되돌릴 수 있다**: 관리자가 A-402 「활성화」로 연다(UsersController.java:301-328, 원문 19:3017). 되돌릴 수 없는 것은 A-402 삭제뿐이다 | 원문 코드는 `SetActive(false)` → 세션 회수 → 세션 파기이고 삭제 갈래가 없다(handler_account.go:217-277, 확인). 원문 19:556 「`is_active = false` — 삭제가 아니다」, 12:122. 주문 이력 보호는 A-402 의 RESTRICT 하나가 진다 — 「검사를 두 벌 적으면 한쪽만 고쳐진다」(15:570-571). 매번 비밀번호·한 버킷은 15:379·530, 19:531, 86:54 | (나) 서버가 주문 이력으로 비활성·삭제를 가른다(원문 19:538, decisions.md:3263 BQ1 의 읽기). (다) 비활성 + 계정 행의 개인정보 칸 비우기. 둘 다 원문이 정하지 않은 쪽이다 → **RJ-1**. 처리기를 `MeController` 에 — auth → admin 이 생긴다. 처리기를 admin 패키지에 — `/api/me` 경로가 관리 패키지에 들어간다 |
| **PJ-2** | **A-402 삭제** `POST /api/admin/users/{id}/delete`(`user.delete` + 재인증).<br>① `reauth.require`<br>② `refuse(id, actor, USER_DELETE, SELF)`(UsersController.java:408-413) — 없음 404, 자기 계정 403, R6 403. 403 둘은 기록한다<br>③ `LastAdmin.run(id, actor.superuser(), 쓰기)`. 쓰기 = `DELETE FROM users WHERE id = ?` → 1행이면 **같은 트랜잭션에서 `operationLog.recordInTx(actor, USER_DELETE, id, "", ip)`**(검토 I-1). 기록이 실패하면 삭제도 되돌아가 500 이다(OperationLog.java:97-101). `LastAdmin` 의 「기록은 부르는 곳이 커밋·롤백 뒤」(:12)에서 이 쓰기만 예외다 — 되돌릴 수 없는 동작이고, 누가 지웠는지는 이 행 하나뿐이다. R6 → 403(기록), REFUSED → `USER_DENIED` `user.delete last_admin` 을 커밋 뒤 기록하고 409 「마지막 관리자는 비활성화·삭제할 수 없습니다」(:289-291 과 같은 꼴·같은 문구), GONE → 404<br>④ `lastAdmin.run` 을 감싼 `catch (DataIntegrityViolationException)` 에서 가장 안쪽 원인이 `PSQLException` 이고 SQLState 가 23001·23503 이며 제약 이름이 `orders_user_fkey`(V23:9 가 이름을 단다)면 409 「주문 기록이 있어 삭제할 수 없습니다. 결제 실패·취소된 주문도 주문 기록입니다. 비활성화하세요」(검토 I-5). 기록하지 않는다(원문 코드와 같다). 그 밖의 무결성 오류는 그대로 던진다(500). 꼴은 ProductsController.java:406-412<br>⑤ 204<br>**주문을 미리 세지 않는다** — DB 가 막는다 | 원문 19:3040-3045(삭제는 POST 동작), 19:3051-3060(거부 조건), 19:3072-3080, 원문 `handlers.go:1185-1210`·`store.go:340-345`(23503·23001 을 둘 다 본다 — RESTRICT 는 23001). 하위 경로 POST 는 이 저장소 관례다(UsersController.java:266·301). 기록을 같은 트랜잭션에 두는 선례는 돈·재고(CQ13, OperationLog.java:15-16) | 앱에서 `EXISTS orders` 를 먼저 본다 — 검사가 두 벌이 되고, 확인과 DELETE 사이에 들어온 주문을 못 막는다. HTTP DELETE — 사용자 동작은 모두 하위 경로 POST 다. 커밋 뒤 `record` — 삭제는 남고 기록이 빠질 수 있다 |
| **PJ-3** | **권한**: `Permission.USER_DELETE("user.delete", false, false)`, 그리고 `V32__user_delete.sql` 한 문장 `INSERT INTO permissions (key, description) VALUES ('user.delete', '사용자를 지운다')`. **부여 행은 없다** — superuser 만 행 없이 통과한다 | 원문 15:107·:244(시드 칸이 빈 행)·:479-480(admin 전용), V20:16 꼴. enum 과 DB 행이 같은 커밋에 없으면 기동 점검이 멈춘다(V3:52). 개요 CQ15 (가) 「처음 쓰는 단계에서 심는다」 | operator 에 부여 — 원문 시드와 다르다 |
| **PJ-4** | **작업 로그**: 새 동작 `USER_DELETE("user.delete", "user")` 하나와 `src/front/src/features/admin/OplogPage.tsx` 이름표 한 줄(「사용자 삭제」)을 더한다. 탈퇴는 새 키 없이 기존 `USER_DEACTIVATE` 로 남긴다 — 주체 = 대상 = 본인, 요약 `withdraw`(RJ-4). 탈퇴 기록은 A-402 비활성화처럼 커밋 뒤 `record` 다 — 되돌릴 수 있는 동작이다 | 원문 19:560 「작업 로그: 계정 비활성」·19:3080. `action` 은 형식만 CHECK 한다(V3:14) — 마이그레이션이 필요 없다 | 탈퇴용 새 키 — 요약으로 이미 갈린다 |
| **PJ-5** | **대시보드 최근 글** `GET /api/admin/dashboard` → `{posts:[{board_slug, id, title, author_name, created_at}]}`, 최대 5줄. 처리기는 **`AdminController` 에 더한다** — 클래스 표시가 이미 `@RequiresPermission(ADMIN_ACCESS)` 다(AdminController.java:14-16).<br>SQL 한 문장: `BoardAccess.ACTOR + BoardAccess.readable("TRUE")`(SearchController.java:39 와 같은 머리) + `SELECT bd.slug, p.id, p.title, NULLIF(u.display_name, '') AS author_name, p.created_at FROM posts p JOIN bd ON bd.id = p.board_id CROSS JOIN actor a LEFT JOIN users u ON u.id = p.author_id WHERE ` + `BoardAccess.postVisible("p")`(BoardAccess.java:76-78) + ` ORDER BY p.created_at DESC, p.id DESC LIMIT 5`. 바인드는 `BoardAccess.binds(actor)`.<br>처리기에 `@BoardScope({POST_READ, POST_READ_SECRET})` 를 단다(SearchController.java:69 와 같다). 술어를 쓰는 처리기 클래스는 이 표시가 있어야 하고, 표시된 처리기는 읽기 행렬 표에 경로가 있어야 한다(BoardReadMatrixTest.java:59-63 `PATHS`·:687·:1562).<br>위젯의 「권한이 있을 때만」은 술어 자체가 맡는다 — 못 읽는 게시판의 글은 결과에 없다. 비밀글은 BQ11 규칙(작성자·`post.read_secret`)대로 보인다 → **RJ-6**.<br>`ponytail:` 게시판을 건너는 `created_at` 색인이 없어, 읽을 수 있는 발행 글을 모두 정렬한다. 글이 많아 느려지면 색인을 더한다(새 번호).<br>`GET /api/admin` 에는 싣지 않는다 — 깊은 링크마다 부르는 문이다(`src/front/src/features/auth/AdminGate.tsx:28-33`) | 원문 13:16-18, decisions.md:3301(BQ11 술어를 쓴다). 원문 코드의 문 `c.Can("post.view")`(handlers.go:850)는 옮기지 않는다. `post.view` 는 원문 문서 어디에도 없는 키다(원문 `docs/` grep 0건 — 확인) | A-307 조정 목록 재사용 — 숨긴 글이 보이고, `post.moderate` 가 없으면 403 이다. 새 처리기 클래스 — 클래스 하나가 늘 뿐 표시·경로는 같다 |
| **PJ-6** | **대시보드 최근 주문 — 서버를 고치지 않는다.** 화면이 `can["order.view"] && site.orderView` 일 때만 기존 `GET /api/admin/shop/orders` 를 부른다. 이 판정은 A-504 메뉴와 같다(`src/front/src/features/admin/AdminLayout.tsx:59`·:86). 이 경로는 20행을 질의 하나로 준다(AdminOrdersController.java:48·63-69·119-120). 화면은 앞 5행을 보인다.<br>칸은 주문번호(A-505 링크)·상태 글자(`src/front/src/shared/lib/orderStatus.ts:22` `orderStatusLabel`)·금액(`src/front/src/shared/lib/won.ts:4`)·주문일이다(원문 dashboard.html:37-44). 받은 수령인 이름은 그리지 않는다.<br>**위젯 코드는 커머스 lazy chunk 안에 둔다**: 대시보드가 `<ShopScreen screen="dashboardOrders" />`(`src/front/src/features/admin/AdminLayout.tsx:29` 의 경계, `src/front/src/features/admin/shop/index.tsx:16` `SCREENS`)를 그린다. 그래서 cms 관리자·편집자는 주문 코드를 받지 않는다(개요 CQ12 (가)). 대가는 `shop` chunk 가 조금 커지는 것이다(3-I RI-7 은 이미 예산을 넘었다).<br>**개요 완료 기준 ③ 「질의 수 시험」은 이렇게 옮긴다**:<br>· 대시보드 API(`AdminController`) 소스에 `orders` 글자가 없다(소스 검사)<br>· 화면이 그 요청을 보내지 않는다(요청 수 시험)<br>· 경로는 `order.view` 가 없으면 처리기 전에 403 이다(기존) | 원문 13:17-18, 3-F 스펙:524. admin 패키지 처리기는 사이트 모드를 보지 않는다(SiteMode.java:8-10). 주문 경로는 shop 과 cms + 주문 있음에서만 등록된다(OrderViewModule.java:5-8) | 대시보드 API 에 주문을 싣기 — admin 패키지가 사이트 모드를 알아야 하고, cms 에 주문 칸이 생긴다 |
| **PJ-7** | **사업자 정보 경고**: shop 이고 표시 의무 여덟 칸 가운데 빈 칸이 있으면 맨 위에 보인다. A-201 과 같은 함수·글자를 쓴다(`src/front/src/features/admin/SettingsPage.tsx:101`·:139, `src/front/src/shared/lib/business.ts:18` `missingRequired`). `settings.update` 가 있으면 「사이트 설정」 링크를 단다. 서버 판정은 없다. 사이트 값은 셸과 같은 `useSite()`(`src/front/src/features/home/useSite.ts:4`)다 | 원문 13:36·19:1953, 부록 A:108, 3-A1 스펙:42·:458 R-11(대시보드도 같은 `business.ts`) | — |
| **PJ-8** | **index 라우트**(`src/front/src/features/admin/AdminLayout.tsx:95` `element={null}`)를 `DashboardPage` 로 바꾼다. 제목 h2 「대시보드」. 위젯이 하나도 없으면 한 줄 「위 메뉴에서 관리할 항목을 고르세요」를 보인다(이 저장소의 메뉴는 셸 위쪽 가로 목록이다 — `src/front/src/features/admin/AdminLayout.tsx:113-120`) | 원문 dashboard.html:55-63 「비면 고장으로 보인다」 | — |
| **PJ-9** | **작성의 23503**(2-B 넘김): PostsController.java:442-445 는 지금 어떤 23503 이든 「게시판 없음」 404 로 바꾼다. 앞으로는 제약 이름이 `posts_board_id_fkey`(5절 3 실측)일 때만 404 다. 작성 중 계정이 지워진 `posts_author_id_fkey` 는 그대로 던진다(500, 원인은 응답에 없다) — 댓글이 이미 그렇다(CommentsController.java:154-158 `violates`, decisions.md:4405 M-5). 판정 꼴은 그 `violates` 와 같다(`PSQLException` 의 `getServerErrorMessage().getConstraint()`) | decisions.md:3968, 개요:440 | 작성자 FK 를 401 로 — 처리가 하나 늘고, 드문 경쟁이다 |

### 1.1 원문끼리 어긋나는 곳, 이 저장소에서 달라지는 곳

| 곳 | 원문 | 이 스펙 |
|---|---|---|
| P-110 비활성 대 삭제 | 19:538 「비활성이냐 삭제냐는 서버가 주문 이력으로 판단한다」 대 19:556 「삭제가 아니다」와 코드(비활성만) | 코드 쪽(PJ-1). 다른 쪽은 RJ-1 (나) |
| P-110 기록 | 19:560 「작업 로그: 계정 비활성」 대 코드(기록 호출이 없다 — handler_account.go:252-276, 확인) | 문서 쪽(PJ-4, RJ-4) |
| 「되돌릴 수 없다」 | 19:531·532(탈퇴 화면) 대 19:3017(「탈퇴도 비활성이라 활성화로 돌아온다」) | 계정은 관리자가 되돌린다. 화면 글자는 「스스로는 되돌릴 수 없습니다」로 쓴다(2절 — 안내와 체크가 같은 말) |
| P-110 확인·오류 코드 | 서버가 `confirm` 미체크 400, 비밀번호 400, 마지막 관리자 400 | 확인은 화면만(1-B Q3). 422·409(이 저장소 관례) |
| A-402 삭제 응답 | 303 + 안내 | 204, 거부는 409 |
| 대시보드 글 위젯의 문 | `c.Can("post.view")` — 원문 권한 목록에 없는 키. superuser 만 통과했을 것이다(추정) | 읽기 술어(PJ-5) |
| 대시보드 비밀글 | 늘 뺀다(handlers.go:859-861 주석) | BQ11 대로(RJ-6) |
| 주문 위젯의 문 | `d.Commerce != nil`(handlers.go:869) | `site.orderView` — shop 과 cms + 주문 있음 |
| 개요 완료 기준 ② | 「V1 SET NULL」 | V14:7·V16:12(글·댓글). V1 에는 작성자 칸이 없다 |
| **이 저장소의 앞 결정** | BQ1(decisions.md:3263)은 FR-212 를 Phase 3 으로 미룬 까닭을 「서버가 주문 이력으로 비활성·삭제를 가른다 — 그 갈림은 주문이 생겨야 시험할 수 있다」로 적었다. 개요 3-J 범위·완료 기준 ① 「본인도 지울 수 없다」도 P-110 의 삭제 갈래를 전제한다 | **PJ-1 은 그 갈래를 뺀다 — 앞 결정을 좁히는 선택이다**(RJ-1). BQ1 은 그 행의 「역할 결정 Ruling」 열이고 사용자 승인이 아니다(decisions.md:3263, 확인). 비삭제 쪽을 고른 까닭은 **되돌릴 수 있는 쪽**이라서다 — 비활성은 관리자가 다시 열 수 있고, 답이 (나)로 오면 삭제 갈래를 더하면 된다. 삭제로 만든 뒤 (가)로 오면 이미 지운 계정은 돌아오지 않는다. 개요 ① 의 「본인」 몫은 P-110 에 삭제 경로가 없어 저절로 참이 된다 |

## 2. 화면·API

| 방법 · 경로 | 권한 | 입력 | 성공 | 거부 |
|---|---|---|---|---|
| `POST /api/me/withdraw` | 로그인(`@SignedIn`) | `{password}` | 204, 세션이 끝난다 | 400 본문 · 401 · 403 CSRF · 409 마지막 관리자 · 422 `errors.password` · 429 |
| `POST /api/admin/users/{id}/delete` | `user.delete` + 재인증 | — | 204 | 401 · 403(권한·재인증·자기 계정·R6·CSRF) · 404 · 409(주문 기록·마지막 관리자) · 429 |
| `GET /api/admin/dashboard` | `admin.access` | — | 200 `{posts}` | 401 · 403 · 429 |
| (재사용) `GET /api/admin/shop/orders` | `order.view` | — | 200 | 그대로 |

응답 코드는 `@ApiResponse` 로 적는다. 삭제 경로는 재인증 대상 표에 한 행 더한다(ReauthTargetsTest.java:43 `TARGETS`). `/api/me/withdraw` 는 `/api/admin` 밖이라 그 표의 분류 대상이 아니다(:169-183 `keys` 가 `/api/admin` 만 모은다).

### P-110 「회원 탈퇴」 `/me/delete`(원문 11:91 경로)

- 들어오는 길: 내 정보의 「비밀번호 변경」 아래에 「회원 탈퇴」 링크(`src/front/src/features/auth/MePage.tsx:76`). lazy 로 싣는다(`src/front/src/app/App.tsx:35` `MePasswordPage` 꼴, 라우트는 :91 옆).
- **안내**(모두 사실이다 — 근거는 3절. 괄호는 그 문장을 보이는 조건):
  - 「탈퇴하면 로그인할 수 없고, 스스로는 되돌릴 수 없습니다. 같은 이메일로 다시 가입할 수 없습니다.」
  - 「이메일·이름 등 계정 정보는 지워지지 않습니다. 삭제는 관리자에게 요청하세요.」(검토 I-4)
  - 「쓴 글은 남습니다. 다시 쓰려면 사이트 관리자에게 문의하세요.」
  - (`useSite()` 의 `order_view` 일 때) 「주문 내역을 볼 수 없게 되고, 주문 기록은 남습니다. 진행 중인 주문의 취소·반품·교환 신청을 온라인으로 할 수 없게 됩니다. 탈퇴 전에 끝내세요.」(RJ-3 (가))
- **칸**: 비밀번호, 그리고 체크 「스스로는 되돌릴 수 없음을 이해했습니다」(검토 I-4 — 1.1 의 「되돌릴 수 없다」와 같은 말). 체크 전에는 제출 단추가 `disabled` 다.
- **성공**: 로그아웃과 **같은 정리 함수**로 캐시를 잊고 `/` 로 간다(검토 I-3). `src/front/src/features/auth/useMe.ts:18-30` 의 `useLogout` 에서 정리·이동 부분을 `useForget()` 로 떼어 둘이 같이 쓴다(`useLogout` 은 `POST /api/auth/logout` 뒤 그것을 부른다). 알림 `role="status"` 「탈퇴했습니다」는 `useSave` 의 `noticePath: () => "/"`(`src/front/src/shared/api/useSave.tsx:44`·:94)로 `/` 에서 보인다.
- 409·422·429 는 문구를 띄운다(`useSave` 기존 처리).

### A-402 「삭제」 단추(사용자 상세)

- `can["user.delete"]` 이고 자기 계정이 아닐 때 그린다. 비활성화 단추 옆, `ConfirmButton destructive`(`src/front/src/features/admin/UserDetailPage.tsx:177` 꼴). 자기 계정은 `/api/me` 의 `user.email` 과 상세의 `email` 이 같은지로 가린다 — 화면은 자기 id 를 모르고(`/api/me` 의 `user` 는 이메일·표시 이름뿐 — MeController.java:53), 두 값은 모두 저장된 글자다. 막는 것은 서버 403 이다(PJ-2 ②).
- 설명: 「되돌릴 수 없습니다. 쓴 글·댓글은 남고 작성자는 「이름 없음」이 됩니다. 결제 실패·취소된 주문을 포함해 주문 기록이 있으면 지울 수 없습니다 — 비활성화하세요.」
- 성공하면 `noticePath: () => "/admin/users"`(`src/front/src/features/admin/UserNewPage.tsx:36` 꼴)로 목록에서 「사용자를 삭제했습니다」. 409 는 서버 문구를 그대로 보인다. 재인증 403 은 기존 흐름이다.

### A-101 「대시보드」 `/admin`

- 위에서 아래로: h2 「대시보드」 → 사업자 경고(PJ-7) → 최근 글 → 최근 주문 → (위젯이 없으면) 안내 한 줄.
- 「위젯이 없다」 = 최근 글 응답의 `posts` 가 비었고 주문 위젯 조건(PJ-6)이 거짓이다.
- 최근 글: 제목은 `/board/{slug}/{id}` 링크, 작성자가 없으면 「이름 없음」(`src/front/src/features/boards/PostView.tsx:42` 꼴), 날짜.
- 최근 주문: 주문번호는 `/admin/shop/orders/{orderNo}` 링크, 상태·금액·날짜.

공개 쪽은 `/me/delete` 하나만 더한다.

## 3. 데이터 — 지우는 것과 남는 것

- **V32**: 권한 한 행(PJ-3). 표·칸은 바꾸지 않는다.
- **`users` 를 가리키는 FK 는 아홉이다**(`grep "REFERENCES users"` 전부, 확인): V1:39 · V3:11 · V6:6 · V11:6 · V12:8 · V14:7 · V16:12 · V22:6 · V23:9. RESTRICT 는 `orders_user_fkey`(V23:9) 하나다(5절 실측과 같다).
- 「원문」 칸: **정함** = 원문이 정한 것(파일:줄), **침묵** = 원문이 말하지 않는 것. 법령은 해석하지 않았다.

| 표 · 칸 | 탈퇴(PJ-1) | A-402 삭제(주문 없음) | 이 저장소 근거 | 원문 |
|---|---|---|---|---|
| `users.email` | 남는다. UNIQUE 라 같은 주소로 다시 가입할 수 없다 | 행째 사라진다 | V1:10 | 정함: 탈퇴는 행을 둔다(19:556), 삭제는 `DELETE FROM users`(원문 `internal/auth/queries/store.sql:98-99`). **탈퇴 뒤 칸을 비우는 것은 침묵** → RJ-1 |
| `users.password_hash` | 남는다. 로그인은 `is_active` 가 막는다(AuthConfig.java:95-97) | 〃 | V1:11 | 침묵 → RJ-1 |
| `users.display_name` | 남는다 — 글·댓글 작성자로 계속 보인다 | 〃. 글·댓글은 「이름 없음」 | V1:12, PostsController.java:102-103 | 침묵. 원문 대시보드는 지운 계정만 「(탈퇴)」(dashboard.html:22) → RJ-1·RJ-8 |
| `users.custom_fields`(회원 항목 값) | 남는다 | 〃 | V19:19-20 | 침묵 → RJ-1 |
| `users.is_active`·`sessions_valid_from`·`updated_at` | 거짓 · 앞으로 · now() | 〃 | UsersController.java:85-88(→ `LastAdmin.DEACTIVATE`) | 정함 19:556, 15:582 |
| `user_roles` | 남는다. 비활성이라 효력이 없고, 다시 켜면 되살아난다 | CASCADE | V1:39 | 정함 30:68 |
| `password_reset_tokens` | 같은 트랜잭션에서 지운다 | CASCADE | V11:6, UsersController.java:281-284 | 삭제는 정함 30:73. 탈퇴 때 지우는 것은 이 저장소 관례(1-E I-7) |
| `email_verification_tokens` | **같은 트랜잭션에서 지운다**(검토 Minor — 다시 켤 때 옛 링크가 살아나지 않게. 지금도 활성 계정만 쓴다 — EmailVerification.java:36-38) | CASCADE | V12:8 | 정함 30:73 |
| `SPRING_SESSION`·`_ATTRIBUTES` | 이 요청의 세션 행은 지운다. 다른 기기 행은 다음 요청에서 지워지고, 오지 않으면 만료(12시간)까지 남는다. 속성은 사용자 id·시각뿐이다 | 같다(계정이 없어 다음 요청에서 지운다) | SessionContextRepository.java:85-88·104-111, application.properties:12 | 정함 15:582, 19:558 |
| `carts`·`cart_items` | 남는다 | CASCADE | V22:6 | 정함 30:84 |
| `posts`(제목·본문·첨부·본문 사진) | 남는다 | `author_id` 만 NULL, 내용은 남는다 | V14:7 | 정함 30:62 「글은 남고 작성자만 사라진다」. **글 안의 개인정보는 침묵** |
| `comments` | 남는다 | `author_id` NULL(툼스톤도) | V16:12 | 정함 30:65 |
| `media.uploader_id` | 남는다 | NULL, 파일은 남는다 | V6:6 | 정함(30 `media` — `uploader_id` SET NULL, 30:769) |
| `operation_logs.actor_user_id` | 남는다 | NULL — 트리거가 이 전이만 통과시킨다(5절 2 실측) | V3:11·38-42 | 정함 30:97·106-108 |
| `operation_logs.actor_email`·`ip`·`summary`·`target_id` | 남는다(탈퇴 기록 한 행이 는다 — PJ-4) | **남는다. 지울 수 없다**(append-only, V3:36-50). 일반 회원도 주체인 행이 있다: P-109(MeController.java:207), P-105(PasswordResetController.java:172), 탈퇴(PJ-4). 관리자면 로그인 행도 있다(LoginController.java:146) | V3:13·17-19 | **정함** 30:97 「`actor_email` 스냅샷이 누구였는지 말한다」, 30:832-836 「보존 기간을 두지 않는다 — 지우지 않는다」 → RJ-4 |
| `orders` 와 딸린 표(`order_items`·`payments`·`refunds`·`returns`·`shipments`·`order_agreements`·`webhook_events`) | 남는다. 칸도 그대로다 — 주문자 이메일·전화, 수령인·주소 스냅샷(V23:22-31) | **상태와 무관하게 한 건이라도 있으면 삭제 전체가 409** 이고 아무것도 바뀌지 않는다(5절 1 — 문장 통째 롤백). **결제 실패(만료 포함 — PaymentExpiry.java:17)·취소 주문도 「주문 기록」이다**(검토 I-5) — RESTRICT 는 상태를 보지 않는다 | V23:9 RESTRICT, V23:98(삭제 거부)·:101-102(`user_id` 수정 거부) | 정함 15:565-571, 30:75-76, 30:1074-1082(연락처는 계정과 무관하게 남아야 주문이 열린다). 원문이 든 보존 근거는 50:235 의 문장이고, 여기서는 옮기기만 했다 |
| 비회원 주문(같은 이메일) | 관계없다 | 관계없다 | `user_id IS NULL` | — |
| 메일 큐(메모리) | 이미 넣은 편지는 나간다 | 〃 — 받는 주소를 넣을 때 잡는 편지가 있다(UsersController.java:361-362) | | 침묵(6절 한계) |
| 앱 로그 | 사용자 id 만 남고 이메일은 없다(MeController.java:137 꼴) | 같다 | | — |
| 백업 | 범위 밖(Phase 4) | | | 침묵 |

**요약**:
- **탈퇴 뒤**: 지워지는 개인정보는 없다(재설정·확인 토큰만 지운다). 로그인과 회원 화면만 막힌다.
- **삭제 뒤 남는 개인정보**: 작업 로그의 이메일·IP, 글·댓글·첨부·사진의 내용.
- **주문(상태 무관)이 있는 계정**: 누구도 지울 수 없다. 비활성화만 된다.

## 4. 완료 기준

| # | 단언 |
|---|---|
| **P3J-1** | **주문 RESTRICT**(개요 ①, 검토 I-2·I-5). `payment_failed` 주문 한 건을 가진 회원을 A-402 로 지우면 409 「주문 기록이 있어…」이고, 그 뒤 `users` 행·주문 행·`orders.user_id`·그 회원의 `user_roles`·`carts`·재설정 토큰·확인 토큰이 모두 그대로다(CASCADE 자식이 그대로인 것이 문장 통째 롤백의 증거다). 작업 로그는 0행 늘어난다.<br>소스 검사는 두지 않는다 — ④ 가 제약 이름 `orders_user_fkey` 를 글자로 가진다(검토 I-2). 앱 사전 검사가 없다는 것은 위 단언(DB 가 막은 409)과 변이로 본다.<br>같은 회원이 P-110 으로 탈퇴하면 204 이고, 주문 행의 모든 칸이 그대로다 |
| **P3J-2** | **주문 없는 회원의 삭제**(개요 ②·예상 위험). 글·댓글(툼스톤 포함)·사진·장바구니·재설정 토큰·확인 토큰·역할·P-109 작업 로그 행을 가진 회원을 지우면 204 다.<br>글·댓글 `author_id` 는 NULL 이고 본문은 그대로다. 공개 글 화면은 「이름 없음」이다. `media.uploader_id` 는 NULL 이다.<br>역할·토큰 둘·장바구니(줄 포함) 행은 0 이다.<br>작업 로그 행은 남고, `actor_user_id` 는 NULL, `actor_email` 은 그대로다.<br>`user.delete` 기록 한 행(대상 = 그 id, 요약 빈 글자)이 있다. **작업 로그 INSERT 를 트리거로 실패시키면 500 이고 `users` 행이 그대로다**(검토 I-1 — VariantsApiTest.java:563 꼴).<br>그 회원의 살아 있던 세션은 다음 요청에서 401 이다 |
| **P3J-3** | **삭제 거부**: `user.delete` 없음 403(기록 없음), 재인증 창 닫힘 403(기록 없음), 자기 계정 403·R6 403(기록), 없는 사용자·UUID 가 아닌 경로 404.<br>마지막 활성 관리자 409 와 `USER_DENIED` `user.delete last_admin` 한 행. 이 갈래는 HTTP 로는 경쟁에서만 닿는다 — 요청자가 superuser 라야 R6 을 지나고, 그러면 요청자도 활성 보유자라 셈이 둘 이상이다. 그래서 요청이 `roles` 잠금을 기다리는 사이 시험 연결이 같은 트랜잭션에서 **요청자**를 비활성으로 바꾸고 커밋하는 꼴로 고정한다(LastAdminTest.java:292 `afterCheck` 꼴 — 그쪽은 대상에게 admin 을 준다). 대상 행은 그대로다.<br>두 관리자가 서로를 동시에 지우면 하나만 204, 다른 하나는 409 다(원문 81:125 — LastAdminTest.java:223 `두_관리자가_서로를_동시에_비활성화하면_하나만_된다`·:126 `race` 꼴). 이 경쟁 시험은 기록을 단언하지 않는다(6절 한계) |
| **P3J-4** | **탈퇴**:<br>재인증 창이 열려 있어도 비밀번호를 받는다. 빈 값·틀린 값은 422 다.<br>재인증을 틀린 비밀번호로 다섯 번 보낸 뒤 맞는 P-110 은 429 다(86:54 — 한 버킷).<br>성공하면 `is_active` 가 거짓이고, 같은 쿠키의 다음 요청은 401, 다른 기기 세션도 다음 요청에서 401, 재설정·확인 토큰은 0행이다. 로그인은 틀린 비밀번호와 같은 응답이다. 작업 로그는 `user.deactivate`·요약 `withdraw`·주체 = 대상 한 행이다.<br>본문의 `user_id`(다른 사람)·`is_active`·`hard_delete` 는 효과가 없다.<br>마지막 활성 관리자는 409 이고 그대로이며 기록이 없다. 관리자 둘 가운데 하나(보유자)는 탈퇴된다 — R6 이 걸리지 않는다.<br>관리자가 A-402 「활성화」로 열면 다시 로그인된다. 옛 세션은 살아나지 않는다 |
| **P3J-5** | **대시보드 최근 글**: `BoardReadMatrixTest` `PATHS` 에 `GET /api/admin/dashboard` 를 더하고(decisions.md:3345), 요청자 열마다 — N·I 401, M·W·O·S 403(admin.access 없음 — Expect.java:156), C·E·P·A 200. 200 응답의 고정 글은 모두 판정 함수가 그 요청자에게 보인다고 한 공개 모드 글이고, 보이지 않는 고정 글(숨김·지움·못 읽는 게시판·남의 비밀글)의 id·제목은 응답 어디에도 없다. 5줄 이하다.<br>「최신 다섯」은 따로 고정 데이터로 본다(행렬의 다른 시험이 글을 더하고 옮겨 순서를 정할 수 없다): 일곱 글 가운데 최신 다섯이 `created_at`·`id` 내림차순으로 오고, 숨김·지움·비밀(남의 것)·못 읽는 게시판 글은 빠진다.<br>질의는 글·게시판 수와 무관하게 하나다(pg_stat_statements — ProductsApiTest.java:191-200 `reads` 꼴) |
| **P3J-6** | **대시보드 주문**(개요 ③): `order.view` 가 없거나 `order_view` 가 거짓(cms)이면 `/api/admin/shop/orders` 요청이 0건이다(화면 시험). 권한이 있으면 최근 다섯 줄이고, 주문번호가 A-505 링크다.<br>대시보드 API 소스(`AdminController.java`)에 `orders` 가 없다 |
| **P3J-7** | **사업자 경고**: shop 에 빈 의무 칸이 있으면 그 칸 이름이 든 경고가 뜬다. cms 면 없다. 팩스·업무시간만 비었으면 없다 |
| **P3J-8** | **작성의 23503**: 존재 확인 뒤 게시판이 지워지면 여전히 404 다(기존 PostsApiTest.java:1415-1436). 작성 중 작성자 계정이 지워지면(같은 꼴의 `BEFORE INSERT ON posts` 트리거가 `DELETE FROM users WHERE id = NEW.author_id`) 404 「게시판을 찾을 수 없습니다」가 아니라 500 이고, 계정·게시판은 그대로(롤백), 글은 0 이다 |
| **P3J-9** | **권한·문서**: `user.delete` 는 enum 과 DB 에 다 있고 기동 점검 경고가 없다. 어느 역할에도 부여 행이 없다. 삭제 경로가 재인증 대상 표에 있다. OpenAPI 파일에 새 경로 셋이 있다(OpenApiFileTest) |
| **P3J-10** | **화면**: 삭제 단추는 `user.delete` 가 있고 자기 계정이 아닐 때만 보인다. 409 문구가 보이고, 성공하면 목록으로 간다.<br>탈퇴 화면은 체크 전에 제출이 나가지 않는다. 안내의 주문 문장은 `order_view` 일 때만이다. 성공 뒤 `/` 이고 **`["shop", …]` 캐시가 지워졌다**(검토 I-3 — `src/front/src/features/auth/useMe.test.tsx:11-24` 와 같은 단언 한 줄).<br>대시보드에 위젯이 없으면 안내 한 줄이 보인다 |

## 5. 실측해야 할 것(결과 줄은 각 항목 아래에 단다)

1. **사용자 삭제의 RESTRICT 위반 SQLState**(원문 store.go:340-343). 예외에 `orders_user_fkey` 이름이 실리는지.
   - 결과(확인 — 저장소): `MigrationTest.java:909` 가 `violates("23001", "orders_user_fkey", "DELETE FROM users WHERE id = ?", member)` 로 이미 고정한다. RESTRICT 의 SQLState 는 decisions.md:5357 에도 23001 이다.
   - 결과(독립 검토 실측, postgres 18.7, V1~V31): SQLState 23001, constraint `orders_user_fkey`, 문장이 통째로 롤백된다. 이 스펙은 같은 사실을 API 로 다시 고정한다(P3J-1).
   - 결과(3-J): `UserDeleteApiTest.P3J_1_payment_failed_주문이_있는_회원_삭제는_409_이고_사용자_주문_역할_장바구니_토큰_둘이_그대로`·`P3J_1_cancelled_주문도_409` 가 API 로 고정한다.
2. **작업 로그 행이 있는 사용자의 삭제가 트리거를 통과하는지**(V3:38-47). 원문은 실측했다(30:106-108).
   - 결과(독립 검토 실측, postgres 18.7, V1~V31): 통과한다. `actor_user_id` 는 NULL, `actor_email` 은 남는다. 이 저장소의 API 시험으로 고정한다(P3J-2).
   - 결과(3-J): `UserDeleteApiTest.P3J_2_주문_없는_회원을_지우면_글_댓글은_작성자_NULL_로_남고_자식_행은_0_작업_로그는_actor_NULL_이메일_그대로`.
3. **`posts` 두 FK 의 실제 이름.** V14 는 이름을 달지 않았다.
   - 결과(독립 검토 실측, postgres 18.7, V1~V31): `posts_board_id_fkey`·`posts_author_id_fkey`, 위반은 23503. PJ-9 가 앞의 이름을 상수로 쓴다. 시험으로 고정한다(P3J-8 — 작성자 FK 쪽은 500, 게시판 FK 쪽은 기존 404).
   - 결과(3-J): `PostsApiTest.P3J_8_작성_중_작성자_계정이_지워지면_404_가_아니라_500_이고_롤백`(작성자 FK 500)·`작성_중_게시판이_지워지면_500_이_아니라_404`(게시판 FK 404).
4. **대시보드 최근 글 질의의 계획과 시간** — 글이 많을 때. 재기만 하고 지금은 숫자를 적지 않는다.
   - 결과(3-J): 미실행 — 큰 데이터의 계획·시간은 재지 않았다. 질의가 하나인 것은 `DashboardApiTest.P3J_5_질의는_글_게시판_수와_무관하게_하나` 가 고정한다.
5. **묶음 크기**: `AdminGate`(대시보드 글·경고)·`shop`(주문 위젯 — PJ-6)·공개 쪽(`/me/delete`) chunk 의 증가분. `AdminGate` 가 `won`·`orderStatus` 를 끌어오지 않는지 본다.
   - 결과(3-J): 기준은 Task 3 바로 앞 트리(`0829e6a`)를 따로 풀어 빌드한 값이다(계획 「시작 전」 Step 3 값은 적어 두지 않았다 — Task 1·2 의 프런트 변경은 `openapi.json`·`schema.d.ts` 뿐이라 묶음은 같다). `AdminGate` 101.02 → 103.35 kB(**+2.33**, 계획 예산 +1.5 초과)·`index` 318.97 → 319.36 kB(**+0.39**, 예산 +0.2 초과)·`shop` 90.05 → 90.97 kB(+0.92, 예산 +1 안)·새 `MeDeletePage` 2.87 kB. `storefront` 48.09·`won` 1.96·`pay` 1.69 kB 그대로, 「larger than 500 kB」 0줄. `shop` 의 기준이 3-I 결과(89.72)보다 0.33 큰 것은 3-I 최종 검토 보정 `0cb5fef`(`StockPage`) 몫이다.
   - `AdminGate` 빌드 산출물의 import 에 `won` chunk 가 없다(`orderStatus.ts` 도 `won` chunk 에 든다). 소스에서 `shared/lib/won`·`orderStatus` 를 가져오는 관리 쪽 파일은 `features/admin/shop/` 안뿐이고, 3-J 에서는 `DashboardOrders.tsx` 하나가 더해졌다. 예산 초과는 결정 문서 「Phase 3-J 구현 결과」에 올렸다
6. **미실행으로 남길 것**: E2E(로컬 실행 금지, PR CI), 메모리 측정(Phase 3 끝 — 이 단계 뒤 한 번).
   - 결과(3-J): 둘 다 미실행 그대로다(결정 문서 「Phase 3-J 구현 결과」의 「미실행」). E2E 는 새 spec 을 쓰지 않았고, 기존 spec 은 `npm run typecheck` 로 컴파일만 보고 셀렉터를 화면 코드와 대조했다

## 6. 사용자 확인 전 — 위험

| # | 무엇 | 선택지 | 추천(만드는 안) |
|---|---|---|---|
| **RJ-1** | **탈퇴 때 계정 행의 개인정보**(이메일·비밀번호 해시·표시 이름·회원 항목). 원문은 「비활성」만 말하고 칸을 비울지는 침묵한다. 법령이 무엇을 요구하는지는 판단하지 않았다. **BQ1(decisions.md:3263)이 예정한 안은 (나)다 — 그러나 BQ1 은 역할 결정 Ruling 이고 사용자 승인이 아니다** | (가) 그대로(PJ-1). 관리자가 되돌릴 수 있고, 칸은 무기한 남는다. 안내가 「계정 정보는 지워지지 않습니다. 삭제는 관리자에게 요청하세요」라고 말한다<br>(나) 주문이 없으면 지우고, 있으면 비활성(원문 19:538). 고르면 P-110 에 삭제 갈래와 시험(주문 있음·없음 두 갈래, 삭제 거부 조건)이 붙는다. 주문 있는 회원만 남는다. 지우면 되돌릴 수 없고, 탈퇴 결과가 사람마다 달라진다<br>(다) 비활성 + `display_name`·`custom_fields` 비우기, `password_hash` 를 ''. 이메일은 UNIQUE·재가입(RJ-2) 때문에 따로 정해야 한다. 다시 켜도 원상태가 아니다 | **(가)로 만든다**(사용자 확인 전) — 원문 코드이고 가장 작고, **되돌릴 수 있는 쪽**이다. (나)·(다)로 답이 오면 그때 더한다. 반대로 (나)를 먼저 만들고 (가)로 답이 오면 이미 지운 계정은 돌아오지 않는다 |
| **RJ-2** | **탈퇴한 사람이 스스로 돌아올 길이 없다.** 재설정은 활성 계정만 받는다(PasswordReset.java:53). 같은 이메일 가입에는 「이미 가입」 메일만 간다(SignupController.java:62·181). 원문 침묵 | (가) 그대로 + 탈퇴 화면 안내(관리자에게 문의)<br>(나) 탈퇴(비활성) 계정에는 「이미 가입」 메일을 보내지 않는다<br>(다) RJ-1 (나)·(다)로 이메일을 비운다 | (가) |
| **RJ-3** | **진행 중 주문이 있는 회원의 탈퇴.** 원문 P-110 에는 주문 검사가 없다(19:543-550, 코드). 탈퇴하면 P-502·P-506~P-514(내역·취소·환불 요청·반품·교환·차액 결제·구매확정)에 닿지 못한다. 비회원 조회도 회원 주문은 찾지 않는다(OrdersController.java:96-98). 환불·자동 확정 같은 서버 쪽 흐름은 계정과 무관하게 돈다(추정 — 주문 행만 본다) | (가) 막지 않는다(원문) + 안내 「진행 중인 주문의 취소·반품·교환 신청을 온라인으로 할 수 없게 됩니다. 탈퇴 전에 끝내세요」<br>(나) 미완결 주문이 있으면 409. SiteTypeController.java:50-51 의 술어에 `user_id = ?` 를 더한다 — 질의 하나, 시험 둘<br>(다) (가) + 화면이 미완결 건수를 보이고 한 번 더 묻는다 | **(가)로 만든다**(사용자 확인 전) — 원문. 손님이 반품·교환 길을 스스로 끊는 것을 막으려면 (나) |
| **RJ-4** | **지울 수 없는 작업 로그 안의 이메일.** 원문이 정한 설계다(30:97·832-836). 그래도 올리는 까닭: 삭제 뒤에도 이메일이 남는데, 화면은 「지웠다」고 말한다. 이 스펙이 더하는 행은 탈퇴 기록 한 줄이다(PJ-4) | (가) 원문 문서대로 탈퇴를 기록한다 — 본인 이메일 행이 하나 는다<br>(나) 탈퇴는 기록하지 않는다(원문 코드)<br>(다) 탈퇴 기록의 `actor_email` 을 비운다(`OperationLog.record(UUID, String, …)` 로 '', OperationLog.java:117). 삭제 뒤에는 누구였는지 모른다<br>기존 행(P-109·P-105)은 어느 쪽이든 바꾸지 않는다 | (가) |
| **RJ-5** | **「주문 요약」 = 최근 다섯 건**(원문 코드). 원문 10:181 「주문 요약」은 무엇을 요약하는지 말하지 않는다. 3-G 스펙:484 는 환불 합의 정의만 남겼다 | (가) 최근 다섯 건<br>(나) + 오늘·이번 달 결제 합, 환불 합(`refunds.status = 'done'`) — 질의가 늘고, 기간·시간대·직접 환불을 어떻게 셀지 정의가 필요하다 | (가) |
| **RJ-6** | **대시보드 최근 글의 비밀글.** 원문은 늘 뺀다(「남의 비밀글 제목이 뜨면 그 글은 비밀이 아니다」). 이 저장소 BQ11 은 작성자·`post.read_secret` 보유자에게 보인다 | (가) BQ11 그대로 — 그 사람은 게시판 목록에서도 본다<br>(나) 원문처럼 `NOT p.is_secret` 한 줄 | (가) |
| **RJ-7** | **삭제 기록에 누구를 지웠는지.** 요약에 이메일을 넣지 않으면 대상 id 만 남는다(같은 id 를 가리키는 옛 기록과는 이을 수 있다). 넣으면 지운 사람의 이메일이 지울 수 없는 표에 남는다. 원문 코드는 「사용자 삭제」 글자뿐이다(handlers.go:1207) | (가) id 만<br>(나) 이메일도 | (가) |
| **RJ-8** | **탈퇴한(비활성) 회원의 표시 이름이 글·댓글에 계속 보인다.** 원문 침묵 | (가) 그대로<br>(나) 비활성 작성자는 「탈퇴한 회원」으로 보인다 — 글·댓글·검색·조정 목록 질의 여러 곳의 `display_name` 을 고친다 | (가) |

**한계**(위험 표에 올리지 않고 받아들이는 것):

- **`user.delete` 를 역할에 주면 그 역할은 자기보다 넓은 권한을 가진 계정도 지운다.** 막는 것은 R6(superuser 보유자)뿐이고 R2(요청자가 대상의 권한을 덮어야 함 — UsersController.java:312-316)는 활성화에만 있다. A-402 비활성화도 같다. 지금은 시드 부여가 없어 superuser 만 닿는다(PJ-3).
- **서로를 동시에 지운 두 관리자 가운데 진 쪽의 409 는 기록이 남지 않는다.** 그 요청의 주체 행이 방금 지워져 `USER_DENIED` INSERT 가 FK 로 실패하고, 커밋 뒤 `record` 는 실패를 삼킨다(OperationLog.java:13-14). 이긴 쪽의 `user.delete` 행은 남는다.
- 삭제와 겹친 그 사용자의 쓰기(주문 생성·댓글·사진·장바구니·글)는 FK 23503 으로 500 이다. 드물고, 댓글은 이미 그렇다(decisions.md:4405). 글은 PJ-9 로 같아진다.
- 큐에 이미 넣은 메일은 계정을 지운 뒤에도 나간다.
- 다른 기기의 세션 행은 그 기기가 다시 오지 않으면 12시간 남는다. 담긴 것은 사용자 id 뿐이다.

---

- **이 문서가 하지 않은 것**: 코드·빌드·시험. 구현 계획은 `docs/superpowers/plans/2026-12-15-phase3j-withdraw-dashboard.md`. 새 결정의 결정 문서 기록은 구현 마감 Task 가 「사용자 확인 항목」으로만 한다.
- **함께 고친 문서**: 개요 :326·:346 의 3-J 마이그레이션 「V29」 → 「V32」.
