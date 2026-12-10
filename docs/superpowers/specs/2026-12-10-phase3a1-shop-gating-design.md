# Phase 3-A1 설계 — 커머스 게이팅·사이트 유형·사업자 정보·카테고리

작성 2026-12-10, 스펙 담당(역할 에이전트). **사용자 확인 전.** 브랜치 `docs/phase3-commerce-survey`(`253ca32`). 원문 ondolith(`~/projects/emirue/ondolith`, `1e16a43`)는 읽기만 했다.

- **결정의 정본**: `docs/decisions.md` 맨 끝 「Phase 3 커머스 — 기획 결정 (2026-12-10)」이다. 거기서 채택한 추천안을 그대로 따르고 뒤집지 않는다. 이 단계에 닿는 것은 CQ5(운영 컨텍스트 재기동), CQ12(쇼핑몰 화면 지연 적재), CQ13(돈 작업 로그만 같은 트랜잭션), CQ15(권한은 처음 쓰는 단계에서), CQ16(카테고리 계층)이다. 범위·위험의 출처는 개요 `2026-12-10-phase3-commerce-overview.md` 의 3-A1 절, 2.0 제약 1·9·10, 3절, 4.5-9·17 이다.
- **기능 상세의 단일 출처**: 원문 `docs/` 다. 원문과 같은 것은 문서 이름·절만 적는다.
- **표기**: 「확인」은 이 작업에서 파일·코드를 직접 읽은 사실이다(`파일:줄`). 「추정」은 보지 않은 판단이다. 「미확인」은 13절에 모았다.
- **이 작업은 문서만 썼다.** 코드·빌드·시험·Docker 는 돌리지 않았다. 측정 Task 는 두지 않는다(Phase 3 끝에 한 번 — 개요 6절).
- 완료 기준 번호는 `P3A1-n`, 이 스펙의 결정은 `A1-n`, 승인 전 해석은 `R-n` 이다.

---

## 0. 목표·범위

### 0.1 목표

이 단계가 끝나면 다음이 성립한다.

- 일반 사이트(cms)의 운영 컨텍스트에는 커머스 처리기·빈이 **존재하지 않는다.** 숨기는 것이 아니다(원문 10 FR-710).
- 쇼핑몰(shop)의 운영 컨텍스트에는 카테고리 관리 API 가 있다.
- 관리자가 A-201 에서 유형을 바꾸면 사이트가 재기동한다. 다음 요청부터 새 유형이다.
- 사업자 정보 10칸을 A-201 에서 넣으면 공개 바닥글에 입력한 칸만 나온다. 사이트 유형과 무관하다.
- shop 에서 표시 의무 8칸 가운데 빈 칸이 있으면 A-201 이 경고한다.
- 3-A2~3-J 가 그 위에 쌓을 뼈대가 생긴다. 뼈대는 커머스 패키지, 경로 이름 공간, 누설 점검, 「커머스 전용」 권한 표시, 관리자 메뉴 게이트, 관리자 커머스 지연 적재 경계다.

### 0.2 범위

| 항목 | 이 단계가 만드는 것 |
|---|---|
| FR-710 게이팅 | 모드 읽기(`SiteMode`), 패키지 단위 등록(`commerce` 패키지 ↔ `CommerceModule`), 경로 이름 공간과 기동 누설 점검, cms 의 INFO 한 줄 |
| FR-710 전환 | `POST /api/admin/site-type`(재인증·작업 로그), 응답 뒤 운영 컨텍스트 재기동, A-201 「사이트 유형」 카드·대기 화면 |
| FR-711 | 사업자 정보 10칸(`settings` 의 `business.*`), A-201 칸, `/api/site` 의 `business`, 바닥글, shop 미입력 경고(A-201) |
| FR-615 일부 | V20 `categories`, A-509 API 넷과 화면(계층·순환·깊이·삭제 거부·정렬·슬러그), `product.manage` 와 operator 시드 |
| 공통 뼈대 | `Permission` 의 「커머스 전용」 칸, 관리자 메뉴·라우트의 `shop` 게이트, 관리자 커머스 화면 chunk 하나 |

### 0.3 범위 밖 — 이 단계는 만들지 않는다

- **상품·옵션·재고·상품 이미지**(3-A2), **`product_categories`**(3-A2 의 V21), **공개 상품·카테고리 화면과 그 API**(P-301~P-305, 3-B), **장바구니**(3-B), **주문·약관·배송비**(3-C), **결제·웹훅**(3-D·3-E), **그 밖의 커머스 권한 여덟**(`product.view` 는 3-A2, 나머지는 각 단계).
- **공개 쇼핑몰 화면 트리**(`/shop/**` 의 lazy 트리·메뉴). 들어갈 화면이 3-B 에 처음 생긴다(R-1).
- **셋째 모드 「cms + 주문 있음」.** `orders` 는 3-C 가 만들고, 그 모드에 남는 A-504·A-505 는 3-F 가 만든다(R-2).
- **전환의 미완결 주문 409 와 `site.type` 행 잠금**(원문 19 A-201 「동시성」·GAP-10 ②). 3-C 가 붙인다.
- **대시보드의 사업자 정보 경고**(원문 13 A-201 「이 화면과 대시보드」). 3-J 가 맡는다(FR-702).
- **P-302 의 자손 포함 목록과 그 캐시**(원문 13 A-509 마지막 문단). 3-B 가 맡는다.
- **`RequestSizeLimit` 변경.** 이 단계의 본문은 모두 1 MiB(`RequestSizeLimit.java:37`, 확인) 안이다. 상품 이미지(큰 쪽)는 3-A2, 웹훅 64 KiB(작은 쪽)는 3-E 가 맡는다(개요 2.0 제약 9).
- 관리자 메뉴 숨김 FR-720(CQ23, Phase 6). 메모리 측정(Phase 3 끝).

### 0.4 결정 → 절

| 결정 | 요지 | 이 스펙 |
|---|---|---|
| CQ5 (가) | 유형 전환은 운영 컨텍스트 재기동, 모드는 컨텍스트를 띄우기 전에 읽는다 | 1절 A1-1~A1-6, 2절 |
| CQ12 (가) | 관리자 커머스 화면은 `AdminGate` 안의 둘째 lazy chunk, 공개 쇼핑몰은 lazy 트리 하나 | A1-14, 5.3. 공개 트리는 3-B(R-1) |
| CQ13 (가) | 돈·재고 동작만 같은 트랜잭션 기록 | A1-12 — 카테고리·설정은 돈이 아니라 지금처럼 커밋 뒤 |
| CQ15 (가) | 권한은 처음 쓰는 단계에서 심는다, 「커머스 전용」 표시와 cms INFO 한 줄 | A1-5, 4절 |
| CQ16 (가) | 계층(깊이 10, 1-C4 트리 장치), P-302 는 자손 포함 | A1-10. 자손 포함 목록은 3-B |

---

## 1. 결정(번호·근거)

| # | 결정 | 근거 |
|---|---|---|
| **A1-1** | **커머스는 패키지째 등록한다.** 커머스 코드는 모두 `dev.ondolithj.commerce` 아래에 둔다(요청서 6절 「commerce(catalog·cart·order·…)」). `RunningApplication` 의 스캔은 `install` 과 같은 정규식 필터로 `dev\.ondolithj\.commerce\..*` 를 뺀다. 그 패키지는 `commerce/CommerceModule`(`@Configuration` + `@ComponentScan("dev.ondolithj.commerce")`) 하나가 스캔한다. `Launcher` 는 모드가 shop 일 때만 `CommerceModule` 을 소스로 더한다(`new SpringApplicationBuilder(RunningApplication.class, CommerceModule.class)`). 클래스마다 붙이는 조건 표시도 조건 속성도 없다. | 원문 20 「핸들러 안에 `if 커머스켜짐` 금지 — 빠뜨리면 결제 경로가 열린다」. 클래스마다 표시를 붙이면 빠뜨리는 길이 생긴다. 패키지에 두는 것 자체가 표시라 빠뜨릴 길이 없다. 설치 패키지를 운영에서 빼는 장치가 이미 같다(`RunningApplication.java:14`, 확인). 속성(`@ConditionalOnProperty`)으로 하지 않는 이유가 있다. `startRunning` 의 `.properties(...)` 는 기본 속성이라 `--` 인자가 덮는다(`Launcher.java:91-101`, 「시험은 같은 이름을 -- 인자로 덮는다」 주석 — 확인). 그러면 DB 의 유형과 라우트가 갈릴 수 있다. 다만 `--spring.main.sources=…` 로 소스를 더하는 Boot 의 길은 남는다(시험이 쓴다 — `ReauthTargetsTest.java:329`, 확인). 프로세스 인자를 바꾸는 사람은 운영자뿐이라 위협 모델 밖으로 둔다 |
| **A1-2** | **모드는 `Launcher.startRunning` 안에서, 컨텍스트를 띄우기 전에 DB 에서 한 줄 읽는다.** `shared/SiteMode`(`CMS`·`SHOP`)의 `read(Connection)` 이 `SELECT value FROM settings WHERE key = 'site.type'` 를 낸다. `'shop'` 이면 SHOP 이다. 그 밖은 모두 CMS 다: 행 없음, 다른 값, 표 없음(SQLState `42P01` — 새 DB 는 Flyway 전이다). 연결 실패 같은 다른 `SQLException` 은 기동 실패다. 예외 문구에는 SQLState 만 싣고 JDBC 주소·계정·비밀번호는 싣지 않는다. 읽은 값은 초기화기가 단일 빈 `siteMode` 로 등록한다(`installTarget` 과 같은 꼴, `Launcher.java:81-84` 확인) | 개요 CQ5 (가) 「`Launcher` 가 운영 컨텍스트를 띄우기 전에 `site.type` 을 JDBC 로 읽는다」. 조건은 빈을 만들기 전에 정해져야 하는데 그때는 앱의 DataSource 가 아직 없다. `InstallService` 도 원시 JDBC 를 쓴다(확인). 모르는 값을 cms 로 읽는 것은 fail-closed 다(커머스가 닫힌다). 원문 86 6.6 「로그에 DSN·비밀번호 없음」. 모든 시험 fixture 가 `startRunning` 을 부르므로(`AuthFixture`·`OpenApiFileTest`, 확인) 시험도 운영과 같은 길을 탄다 |
| **A1-3** | **경로 이름 공간은 둘이다.** 공개 API 는 `/api/shop/**`, 관리 API 는 `/api/admin/shop/**` 다. SPA 는 `/shop/**`(3-B)와 `/admin/shop/**` 다. **기동 점검이 「경로 ⇔ 패키지」를 강제한다.** 처리기 패턴이 두 접두 아래이면 그 처리기는 `dev.ondolithj.commerce` 안에 있어야 한다. 반대로 `dev.ondolithj.commerce` 의 처리기는 패턴이 모두 두 접두 아래여야 한다. 어긋나면 기동을 멈춘다(`GuardCheck.checkCommerce`) | 개요 4.5-9 「새 커머스 클래스가 조건 표시를 빠뜨리면 cms 에 결제 경로가 열린다 — 기동 점검이 잡게 한다」. A1-1 로 「패키지 안 = 조건 아래」는 구조로 성립한다. 남는 실수는 커머스 처리기를 패키지 밖에 두는 것뿐이고, 그것을 경로로 잡는다. 앞 방향 위반(패키지 밖 커머스 경로)은 두 모드 모두에서, 뒤 방향 위반(패키지 안 비커머스 경로 — cms 에서 사라질 코어 API)은 shop 기동에서 걸린다. `shop` 은 예약 슬러그다(`reserved-slugs.txt`, 확인) |
| **A1-4** | **처리기 안에서 유형을 보지 않는다.** `commerce` 패키지 소스에 `site.type`·`SiteMode` 가 나오지 않는다(소스 검사 시험). 예외는 3-C 의 주문 생성 하나다. 원문 19 A-201 「P-406 쪽 — `FOR SHARE` 가 유일한 예외」이며, 그때 그 파일 하나를 허용 목록에 더한다 | 원문 81 W3-20 「핸들러 안에 `if 커머스켜짐` 이 없다(grep 으로 확인)」 |
| **A1-5** | **`Permission` 에 「커머스 전용」 칸 `shop` 을 더한다.** 기존 3인자 생성자는 그대로 두고 4인자 생성자를 더한다. 기존 28행은 손대지 않는다. 이 단계의 커머스 키는 `PRODUCT_MANAGE("product.manage", false, false, true)` 하나다. `GuardCheck` 의 미사용 권한 처리(`GuardCheck.java:77-79`, 확인)는 이렇게 바뀐다. cms 이고 `shop()` 인 미사용 키는 WARN 대신 **INFO 한 줄**로 접는다: `사이트 유형 cms — 쇼핑몰이 아니라 등록하지 않은 API·권한: product.manage`. shop 이면 모든 키를 지금처럼 센다 | CQ15 (가), 원문 15 4.4(「cms 부팅마다 58줄이 진짜 경고를 묻었다」). 원문 FR-710 「경고가 아니라 INFO 한 줄」. `decisions.md` 「ondolith 2026-11-14 변경 확인」 표가 3-A1 로 넘겼다(확인) |
| **A1-6** | **유형 전환 = 응답을 끝낸 뒤 운영 컨텍스트를 닫고 다시 띄운다.** 절차는 설치 → 운영 전환과 같다(`InstallController.java:58-63`: 202·`Content-Length: 0`·`Connection: close`·`flushBuffer` 뒤 전환, `Launcher.java:111-119` `switchToRunning` — 확인). `Launcher` 는 운영 컨텍스트마다 재기동 함수 `Restart`(`boolean request()`)를 단일 빈으로 등록한다. 이 함수는 **컨텍스트마다 한 번만** 비데몬 스레드를 띄운다. 둘째 호출부터는 거짓을 돌려주고 아무것도 하지 않는다(`AtomicBoolean`). 새 컨텍스트는 A1-2 로 DB 를 다시 읽는다. 그래서 겹친 전환 둘 가운데 **마지막으로 커밋한 값**으로 뜬다. 닫기는 graceful 이다 — Boot 4.1.2 의 `server.shutdown` 기본값이 `graceful`, `spring.lifecycle.timeout-per-shutdown-phase` 기본값이 `30s` 다(jar 메타데이터 확인). 진행 중 요청은 끝나고, 둘째 전환 요청의 커밋도 새 컨텍스트가 읽기 전에 끝난다. **새 모드로 뜨지 못하면 종료 1** 이다(`switchToRunning` 그대로). 다시 시작해도 같은 값을 읽는다(R-3) | CQ5 (가). 같은 포트에 컨텍스트 둘을 동시에 띄울 수 없다. 재기동을 하나로 묶지 않으면 둘째 컨텍스트가 포트 충돌로 죽는다 |
| **A1-7** | **`/api/site` 의 `type` 은 이 컨텍스트가 뜬 모드(`siteMode` 빈)다.** DB 를 새로 읽지 않는다(지금은 DB 값 — `SiteController.java:56-64`, 확인). | 라우트와 SPA 가 갈리지 않는다. DB 만 바뀌고 재기동 전인 틈에도 화면은 라우트가 있는 유형을 본다. A-201 대기 화면은 `type` 이 요청한 값으로 바뀌는 것으로 새 컨텍스트를 알아본다. `useHealthPoll` 은 `running` 만 보는데(확인) 옛 컨텍스트도 `running` 이라 쓸 수 없다 |
| **A1-8** | **전환 API 는 별도 경로 `POST /api/admin/site-type` 이고 늘 재인증한다**(첫 줄 `reauth.require`, `ReauthTargetsTest` TARGETS). 요청 유형이 뜬 모드와 같으면 204 이고 재기동하지 않는다. 다르면 202 이고 재기동한다. 작업 로그는 DB 값이 실제로 바뀌었을 때만 `settings.update`, 요약 `site.type=<새 값>` 으로 남긴다 | 원문 15 5.3-1 「A-201 사이트 유형 전환(유형을 바꿀 때만)」, 원문 15 「사이트 유형 전환은 일반 저장과 폼을 나눠 일반 저장에 칸이 뜨지 않게 한다」, 원문 19 A-201 「유형은 일반 설정과 폼이 따로」. 경로가 따로라 이 경로를 부르는 것 자체가 「바꾸려는」 요청이다. 조건부로 재인증하지 않는다(R-4). `SettingsRequest` 는 지금도 `type` 을 읽지 않는다(`SettingsController.java:59-61`, `SettingsApiTest` 「본문의_다른_칸은_읽지_않는다」 — 확인). 그 성질은 그대로다 |
| **A1-9** | **사업자 정보는 공개 값이다.** `settings` 키 열 개(원문 `terms.go` 와 같은 이름: `business.name`·`owner`·`reg_no`·`sales_no`·`address`·`phone`·`email`·`privacy_on`·`fax`·`hours`)에 둔다. 저장은 기존 `POST /api/admin/settings` 의 `business` 칸으로 한다. 읽기는 `/api/site` 의 `business` 객체로 하고 관리 GET 은 두지 않는다. 표시 의무 8칸 판정은 화면이 한다 | 원문 13 A-201 「값 자체는 공개 정보이므로 열람 제한은 없다」, 원문 50 「8개 고정」. `SettingsController.java:35-36` 의 `ponytail:` 는 「사업자」를 비공개 칸으로 예상했다(확인). 이 결정으로 그 주석을 고친다(사업자 정보는 공개라 `/api/site` 가 낸다. 비공개 칸이 생기면 그때 관리 GET). 마이그레이션이 필요 없다(행은 저장 때 생긴다) |
| **A1-10** | **카테고리 트리는 1-C4 메뉴 장치를 재사용한다.** `MenusController.parentError`(`:136-170`, package-private — 확인)를 `shared/Tree.parentError(Map<UUID,UUID>, UUID id, UUID parentId)` 로 옮긴다. 돌려주는 값은 `Tree.Problem`(`CYCLE`·`DEPTH`) 또는 null 이다. 문구는 부르는 쪽이 정한다. 깊이 상한 `Tree.MAX_DEPTH = 10` 이고 뿌리가 1단계다. 잠금은 트랜잭션 첫 문장 `pg_advisory_xact_lock(CATEGORY_LOCK)` 이다. 키는 메뉴의 `TREE_LOCK`(`:61`)과도 Flyway 키와도 다른 새 상수다 | 개요 3.1 「트리 — 1-C4 메뉴 장치 → A-509」, 원문 30 「자기 참조 트리 — advisory 잠금으로 직렬화, 깊이 상한 10」. 쓰는 곳이 둘이 되어 shared 로 옮긴다(2-G 의 `CustomFields.defErrors` 이동과 같은 꼴). 메뉴의 시험은 고치지 않고 지난다 |
| **A1-11** | **카테고리 규칙.** 슬러그는 `Slug.error`(형식·100자·예약어 — `Slug.java:46-57`, 확인)를 그대로 쓰고 **만든 뒤에는 바꾸지 않는다**(수정 요청 레코드에 칸이 없다). 중복은 DB UNIQUE 위반 → 409 「이미 사용 중인 주소입니다」. 이름은 `SiteName.error(raw, 100)`. 순서는 메뉴와 같은 `BigDecimal.intValueExact` 꼴이다(`MenusController.java:98-105`). 삭제는 `parent_id ... ON DELETE RESTRICT` 위반(`23503`·`23001` — 원문 `store.go` `DeleteCategory` 도 둘 다 받는다, 확인) → 409 「상품이나 하위 카테고리가 있는 카테고리는 삭제할 수 없습니다」. 목록 정렬은 `sort_order, created_at, id` 의 평면 목록이고, 트리는 화면이 그린다. 개수 상한은 없다(R-9) | 원문 19 A-509(이름 100자, 슬러그 「주소는 공개 URL 이라 고치지 않는다」, 순환 422, 삭제 409, 원문 코드 「게시판·페이지와 **같은 함수**로 검사」 — `handlers_order.go` 확인), 원문 13 A-509 「슬러그 전역 UNIQUE, 경로형 아님」. 중복 409 는 이 저장소 관례(게시판 P2A-17)다(원문은 422 — R-8). 23503 하나로 받으면 3-A2 의 `product_categories ... RESTRICT` 도 같은 길로 409 가 된다 |
| **A1-12** | **작업 로그는 커밋 뒤 따로 남긴다**(지금 관례). 카테고리 `category.create`·`category.update`·`category.delete`(target_type `category`, target_id 는 id, 요약은 DB 의 슬러그)를 더한다. 설정·유형은 기존 `settings.update` 로 남긴다 | CQ13 (가)는 돈·재고 동작만 같은 트랜잭션으로 옮긴다. 카테고리·설정은 그 목록에 없다. 원문 15 7절 「카테고리 정의 변경(A-509)」·「사이트 설정·사업자 정보 변경」은 반드시 기록할 대상이다. `operation_logs.action` 은 형식만 CHECK 한다(`V3__admin_shell.sql:14`, 확인) — 마이그레이션이 필요 없다 |
| **A1-13** | **권한은 `product.manage` 하나를 V20 에서 심고 시드는 operator 전역이다.** 카테고리 API 넷 모두 `@AdminPermission(PRODUCT_MANAGE)` 다 | CQ15 (가), 원문 15 2.2(`product.manage` — A-509)·2.5(operator ●), 원문 19 A-509 「조회·생성·수정·삭제 단일 `product.manage`」 |
| **A1-14** | **관리자 메뉴·라우트 게이트와 chunk 경계.** `ADMIN_SCREENS` 에 선택 칸 `shop: true` 를 더한다. `site.type` 이 `shop` 일 때만 그 항목의 라우트와 메뉴를 만든다. 관리자 커머스 화면은 `features/admin/shop/` 에 두고 **lazy import 하나**(`ShopScreen`)로 받는다. 화면이 늘면 그 모듈의 표에 더한다 | 요청서 5절 「사이트 유형이 일반이면 커머스 화면과 메뉴가 없다」, CQ12 (가) 「둘째 lazy chunk」. `can` 만으로 거르면(`AdminLayout.tsx:79`, 확인) operator 가 cms 사이트에서도 「카테고리」 메뉴를 본다 — operator 는 `product.manage` 를 갖는다(A1-13) |
| **A1-15** | **시험이 shop 으로 띄우는 길은 운영과 같다.** 운영 코드에 시험 전용 모드 인자를 두지 않는다. fixture 는 ① 컨테이너 DB 에 Flyway `migrate`(설치와 같은 위치) ② `settings` 에 `site.type=shop` ③ 평소의 `Launcher.startRunning(config, …)` 순서로 띄운다. 운영 컨텍스트의 Flyway 는 할 일이 없다 | A1-2 의 읽기를 시험이 그대로 지난다. 운영 jar 에 모드를 바꾸는 우회 경로가 생기지 않는다 |

---

## 2. 게이팅 — FR-710 을 Spring 에서 증명하는 법

### 2.1 기동 순서

```
Launcher.startRunning(config, args)
 ├─ SiteMode.read(JDBC: config.dbUrl/user/password)        — 표 없음·행 없음·모르는 값 → CMS
 ├─ sources = [RunningApplication] (+ CommerceModule if SHOP)
 └─ initializers: siteMode 빈, restart 빈(컨텍스트당 한 번)
      └─ 컨텍스트 안: Flyway → 빈 → GuardCheck(누설·INFO/WARN) → 웹 서버
```

- 설치에서 shop 을 고른 사이트(`InstallRequest.java:28`, `InstallService.java:184` 가 `site.type` 을 쓴다 — 확인)는 첫 운영 컨텍스트부터 shop 이다. 업그레이드도 같다. Phase 2 DB 를 이 jar 로 올리면 설치 때 고른 유형대로 뜬다(개요 2.0 제약 1). 이 단계에서 shop 사이트가 얻는 것은 A-509 하나뿐이다.
- `settings` 표는 V1 이 만든다. 이 단계의 모드 읽기는 Flyway 앞이어도 표가 있다. 3-C 가 「주문 있음」을 읽을 때는 `orders`(V23)가 없을 수 있다. 그때 「표 없음 = 0」을 같은 함수에 더한다(3-C 로 넘김).

### 2.2 「존재하지 않는다」와 「404 다」를 가르는 시험

404 하나로는 부재가 증명되지 않는다. 필터나 처리기 안의 `if` 도 404 를 낼 수 있다. 그래서 넷으로 본다.

| # | 무엇을 | 어떻게 | cms | shop |
|---|---|---|---|---|
| ① | 구조 | 컨텍스트의 `RequestMappingHandlerMapping` 전체에서 빈 타입 패키지가 `dev.ondolithj.commerce` 인 `HandlerMethod` 수. 같은 패키지 클래스의 빈 정의 수(`CommerceModule` 포함) | 0, 0 | ≥ 4, ≥ 1 |
| ② | HTTP — 부재와 막힘을 가른다 | **익명 GET** `/api/admin/shop/categories`. URL 층이 `permitAll` 이고 없는 경로는 MVC 가 404 를 내므로(`SecurityConfig.java:66-67`, 확인) 처리기가 없으면 404, 있으면 메서드 보안이 401 이다 | 404 이고, 몸이 지어낸 경로 `/api/admin/shop/nope-3a1` 의 404 와 같은 바이트 | 401 |
| ② | 〃 superuser 세션 | GET 같은 경로 / CSRF 토큰을 실은 POST `/api/admin/shop/categories` | 404 / 404 | 200 / 201·422 |
| ③ | 처리기 안 유형 검사 없음 | `src/main/java/dev/ondolithj/commerce/**/*.java` 에 `site.type`·`SiteMode` 문자열 0(A1-4) | — | — |
| ④ | 누설 | `GuardCheck.checkCommerce` 단위 시험 둘. 가짜 처리기는 **스테레오타입 애너테이션이 없는 평범한 클래스**로 만든다. `HandlerMethod` 를 손으로 만든다. 시험 소스의 `dev.ondolithj.commerce` 아래에 `@RestController`·`@Component` 를 두면 shop 시험 컨텍스트가 그것을 스캔한다 | — | — |

- **POST 로 재지 않는 이유**: CSRF 필터(`SecurityConfig.java:53`, `csrf.spa()` — 확인)가 처리기 유무와 상관없이 토큰 없는 POST 를 403 으로 막는다. 아무것도 증명하지 못한다. POST 는 토큰을 실은 superuser 칸에서만 쓴다.
- ①은 cms·shop 두 fixture 로 돈다(`commerce/GatingTest`). ②의 「같은 바이트」는 Problem Details 의 `instance` 칸이 경로마다 다르면 그 칸만 빼고 견준다(미확인 — 13절).

### 2.3 기동 점검의 변경(`GuardCheck`)

- `checkCommerce(mappings)`(A1-3): 위반 문구는 `<클래스#메서드>: 커머스 경로는 dev.ondolithj.commerce 안에만 둔다`·`<클래스#메서드>: commerce 패키지의 처리기는 /api/shop·/api/admin/shop 아래에만 둔다`. 접두 판정은 `checkAdminPaths` 와 같은 꼴(`p.equals(x) || p.startsWith(x + "/")`, `GuardCheck.java:141`, 확인)이다. 첫 마디 변수 금지(`checkApiRoot`)는 그대로라 `/api/{x}/…` 로 비켜 갈 수 없다.
- 미사용 권한(A1-5): `ObjectProvider<SiteMode>` 로 모드를 읽는다. 설치 컨텍스트에는 빈이 없지만, DataSource 가 없어 그 갈래를 타지 않는다(`GuardCheck.java:74-80`, 확인).

### 2.4 유형 전환의 동작

| 순서 | 동작 | 실패하면 |
|---|---|---|
| 1 | `@AdminPermission(SETTINGS_UPDATE)` | 401·403 |
| 2 | `reauth.require(request)` — 첫 줄 | 403 재인증 `type`, 아무것도 바뀌지 않음 |
| 3 | `type ∈ {cms, shop}` | 422 `errors.type` 「cms 또는 shop」 |
| 4 | 트랜잭션: 기존 `UPSERT`(`SettingsController.java:48-53` — 값이 바뀔 때만 `RETURNING key`)로 `site.type` | — |
| 5 | 커밋 뒤, DB 값이 바뀌었으면 작업 로그 `settings.update` `site.type=<새 값>` | 기록 실패는 요청을 실패시키지 않는다(지금 관례) |
| 6 | 요청 유형 = `siteMode` 면 204 로 끝 | — |
| 7 | 아니면 202·`Content-Length: 0`·`Connection: close`·`flushBuffer`, 그다음 `restart.request()` | 이미 재기동이 걸려 있으면 거짓이 돌아온다. 그래도 202 다 — 걸려 있는 재기동이 이 커밋 뒤의 DB 를 읽는다(A1-6) |

- **끊김**: 재기동 몇 초 동안 연결이 거부된다(개요 4.5-17). 세션은 DB(Spring Session JDBC)라 남는다. CSRF 는 쿠키라 남는다. 사라지는 것은 셋이다. ① 메일 큐에 넣어 둔 메일(`MailQueue.java:162` `shutdownNow`, 확인) ② 제한기 셈(로그인·가입·올리기 한도가 비워진다) ③ 조회수는 종료 때 쓴다(`Views.java:67`, 확인 — 잃지 않는다). A-201 확인 대화가 ①②를 말한다.
- **shop → cms**: 커머스 라우트가 모두 내려간다. `categories` 표와 행은 그대로다(원문 13 「커머스를 끄는 것이 데이터 삭제를 뜻하지 않는다」). 다시 shop 으로 바꾸면 같은 카테고리가 보인다.
- **기동 실패**: 새 모드로 뜨지 못하면 종료 1 이다(A1-6, R-3). 복구는 운영 문서(Phase 4)가 다룬다. `settings` 의 `site.type` 을 되돌리고 다시 시작한다. 같은 실패를 막는 둑은 shop 모드로 도는 기동 시험(8.3)이다.

---

## 3. API

| 메서드·경로 | 표시 | 요청 | 응답 | 오류 |
|---|---|---|---|---|
| `GET /api/site` | `@PublicApi` 그대로 | — | 기존 칸 + `business:{name, owner, reg_no, sales_no, address, phone, email, privacy_on, fax, hours}`(없는 키는 `""`), `type` = 뜬 모드(`cms`·`shop`) | — |
| `POST /api/admin/settings` | `@AdminPermission(SETTINGS_UPDATE)` 그대로 | 기존 + `business`(선택) | 204 그대로 | + 422 `errors["business.<키>"]` |
| `POST /api/admin/site-type` | `@AdminPermission(SETTINGS_UPDATE)`, 재인증(TARGETS) | `{type}` | 202(재기동 시작 — 본문 없음)·204(이미 그 유형) | 401·403(권한·CSRF·재인증 `type`)·422 `errors.type`·429 |
| `GET /api/admin/shop/categories` | `@AdminPermission(PRODUCT_MANAGE)` | — | 200 `{items:[{id, name, slug, parent_id, sort_order}]}` 평면, `sort_order, created_at, id` 순 | 401·403·429 |
| `POST /api/admin/shop/categories` | 〃 | `{name, slug, parent_id?, sort_order?}` | 201 `{id}`(`UsersController.Created`) | 400(JSON 아님)·409(슬러그)·422(`name`·`slug`·`sort_order`·`parent_id`) |
| `POST /api/admin/shop/categories/{id}` | 〃 | `{name, parent_id?, sort_order?}` — **`slug` 칸 없음** | 204 | 400·404(없음·UUID 아님)·422(`name`·`sort_order`·`parent_id`) |
| `POST /api/admin/shop/categories/{id}/delete` | 〃 | — | 204 | 404·409(하위 — 3-A2 부터 상품 연결도) |

- **`business` 칸 규칙**: 칸마다 `null`(또는 빠짐)이면 그대로, 문자열이면 저장한다. 저장 값은 `SiteName.strip` 뒤 값이다. 공백·보이지 않는 문자만이면 `""`(지움)다. 제어 문자는 422 「쓸 수 없는 문자가 있습니다」다. 201자부터 422 「200자 이하」다(원문 19 A-201 「앞뒤 공백 제거 뒤 항목마다 200자, 형식 검증은 하지 않는다」). 이 판정은 `SiteName` 에 선택 칸용 함수 하나(`optionalError`)로 더한다. 기존 `error` 는 빈 값을 「필수입니다」로 막아 그대로 쓸 수 없다(`SiteName.java`, 확인). 요약은 지금처럼 바뀐 키 이름이다(`business.name,business.phone`). **값은 남기지 않는다** — 대표자명·전화는 개인정보다(1-A 「로그에 이메일 없음」).
- **`/api/site`**: 질의는 하나 그대로다. `IN` 목록에 키 열 개를 더한다. 「세션·권한·요청을 읽지 않는다 — 같은 바이트」(`SiteController.java:21`, 확인)는 그대로다.
- **카테고리 판정 순서**는 메뉴와 같다(`MenusController.java:196-249`, 확인). 칸 검사(422, 잠금 전) → 트랜잭션 첫 문장 잠금 → 전체 `id, parent_id` 읽기 → 대상 없음 404(수정) → 없는 상위 422 `errors.parent_id` 「없는 상위 카테고리입니다」 → `Tree.parentError` → 쓰기 → 커밋 → 작업 로그. 삭제는 잠금 → `DELETE … WHERE id = ? RETURNING slug` → 0행 404 / `23503`·`23001` 409. **만들기도 같은 깊이 판정을 지난다** — 원문 `CreateCategory` 는 잠금도 깊이 검사도 없이 INSERT 만 한다(`store.go:454-466`, 확인). 그래서 원문은 만들기로 상한 없이 깊어진다.
- **문구**: 순환 「자기 자신이나 하위 카테고리를 상위 카테고리로 지정할 수 없습니다」(원문 19 그대로), 깊이 「카테고리는 10단계까지 둘 수 있습니다」.
- 요청 레코드는 받을 칸만 갖는다. 수정의 `slug`, 모든 `id`·시각 칸은 보내도 읽지 않는다(D86 2.5). JSON 칸 이름은 snake_case(`application.properties:3`, 확인)다.
- 응답 코드 집합은 OpenAPI 애너테이션으로 적는다(기존 꼴). 생성 타입은 shop 모드에서 만든다(8.3).

---

## 4. 데이터 — `V20__categories.sql`

```sql
-- Phase 3-A1: 상품 카테고리(원문 30 「categories」). 순환·깊이 10 은 CHECK 로 막지 못한다 — 앱이 advisory 잠금 아래에서 막는다.
-- 메뉴(V7)와 달리 부모 삭제를 막는다(RESTRICT) — 하위·상품이 있는 카테고리는 지우지 않는다(원문 19 A-509).
CREATE TABLE categories (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    parent_id  uuid        REFERENCES categories(id) ON DELETE RESTRICT,
    name       text        NOT NULL CHECK (length(name) BETWEEN 1 AND 100),
    slug       text        NOT NULL UNIQUE CHECK (length(slug) <= 100 AND slug ~ '^[a-z0-9][a-z0-9-]*$'),
    sort_order integer     NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (parent_id IS NULL OR parent_id <> id)
);
CREATE INDEX categories_parent_sort_idx ON categories (parent_id, sort_order);

-- 원문 D15 2.5: operator 전역 ●. admin 은 is_superuser 라 행이 없다. 나머지 커머스 키는 쓰는 단계가 심는다(CQ15).
INSERT INTO permissions (key, description) VALUES ('product.manage', '상품·옵션·재고·카테고리를 고친다');
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p WHERE r.key = 'operator' AND p.key = 'product.manage';
```

- 슬러그 CHECK 는 페이지와 같은 마지막 둑이다(`V5__pages.sql:8`, 확인). 앱 검사가 `Slug.error` 라 둘이 같은 꼴이다.
- 깊이 칼럼을 두지 않는다(원문 30 「깊이 컬럼을 두지 않는다」).
- 인덱스는 메뉴와 같은 꼴이다(`V7__menus.sql:16`). `parent_id` RESTRICT 검사도 이 인덱스를 쓴다(추정).
- 커머스 표는 유형과 무관하게 늘 만든다(원문 20, 개요 1.3). cms 사이트에도 빈 `categories` 가 생긴다.
- 사업자 정보·유형은 `settings` 행이라 마이그레이션이 없다.

---

## 5. 화면

### 5.1 A-201 사이트 설정(`SettingsPage.tsx`)

- **사업자 정보 절**(기존 저장 폼 안, 재인증 없음): 칸 열 개. 순서와 라벨은 원문 `terms.go` 의 `BusinessKeys`·`BusinessLabels` 를 따른다(상호·대표자명·사업자등록번호·통신판매업신고번호·주소·전화번호·이메일·개인정보관리책임자·팩스·업무시간). 키·라벨·의무 8칸은 `shared/lib/business.ts` 한 곳에 둔다. 바닥글도 같은 표를 쓴다. 안내 한 줄: 「입력한 항목만 공개 화면 바닥글에 나옵니다」.
- **미입력 경고**: `/api/site` 의 `type === "shop"` 이고, 저장된 값 가운데 의무 8칸에 빈 칸이 있으면 절 맨 위에 글자로 보인다: 「사업자 정보가 비어 있습니다: 상호, 대표자명 — 전자상거래법 표시 의무 항목입니다」(원문 19 A-201). 색에만 기대지 않는다. 팩스·업무시간은 세지 않는다. 저장을 막지 않는다.
- **「사이트 유형」 카드**(일반 저장과 다른 폼): 지금 유형을 글자로 보인다. 라디오는 「일반 사이트」·「쇼핑몰」이다. 「유형 바꾸기」 단추는 고른 값이 지금 유형과 다를 때만 쓸 수 있다. `ConfirmButton` 대화 문구는 다음 셋이다.
  - 「사이트를 다시 띄웁니다. 몇 초 동안 사이트가 응답하지 않습니다.」
  - 「보내려고 넣어 둔 메일이 사라지고 로그인·가입 횟수 제한이 초기화됩니다.」
  - (shop → cms 일 때) 「쇼핑몰 화면과 메뉴가 사라집니다. 카테고리 등 데이터는 지우지 않습니다.」
  재인증은 기존 `useSave` 흐름(403 `urn:ondolithj:problem:reauth-required` → 비밀번호 → 재시도)을 쓴다.
- **대기**: 202 를 받으면 `role="status"` 「사이트를 다시 띄우고 있습니다」를 보인다. `/api/site` 를 1초마다 읽는다. 연결 실패·5xx 는 「아직」이다. `type` 이 요청한 값이 되면 `window.location.assign("/admin/settings")` 로 새로 읽는다 — 관리자 chunk·쿼리 캐시를 버리기 위해서다. 60초가 지나면 「오래 걸립니다. 서버 로그를 확인하세요」와 「다시 시도」를 보인다(`WaitingScreen` 의 시한·문구와 같다, `useHealthPoll.ts` 기본 60,000ms — 확인). 204 는 알림 「이미 그 유형입니다」다.

### 5.2 공개 바닥글(`SiteFooter.tsx`)

- 지금은 사이트 이름 `<p>` 하나다(`SiteFooter.tsx:4-6`, 확인). 그 뒤에 `<dl className="site-business">` 를 두고 값이 있는 칸만 `<dt>`라벨 `<dd>`값으로 그린다. 순서는 `business.ts` 의 표다. 모든 칸이 비면 `<dl>` 이 없다. 유형과 무관하다.
- 값은 텍스트 노드로만 그린다. 이메일·전화도 링크로 만들지 않는다. `dangerouslySetInnerHTML` 을 쓰지 않는다.
- `useSite` 가 읽는 중이거나 실패면 `<dl>` 을 그리지 않는다(1-C4 바닥글 규칙과 같다).

### 5.3 관리자 셸과 A-509

- `ADMIN_SCREENS` 에 `{ path: "shop/categories", name: "카테고리", perm: "product.manage", menu: true, shop: true, element: <ShopScreen screen="categories" /> }` 를 더한다. `path`·`perm` 의 리터럴 형식을 넓힌다.
- `AdminTree`(`AdminGate.tsx:12-19`, 확인)는 `useSite()` 를 읽어 라우트를 거르고, `AdminLayout` 은 같은 값으로 메뉴를 거른다(`:79` 의 `can` 조건에 `!s.shop || shop` 을 더한다). site 를 읽는 동안에는 `["admin"]` 대기와 같이 아무것도 그리지 않는다. `site.type === "shop"` 일 때만 `shop: true` 항목의 라우트와 메뉴를 만든다. site 읽기에 실패하면 shop 이 아닌 것으로 본다. cms 에서 `/admin/shop/categories` 로 오면 다른 없는 하위 주소와 같은 「찾을 수 없습니다」이고 chunk 를 받지 않는다.
- `ShopScreen` = `lazy(() => import("./shop").catch(...LoadFailed))` 하나다. `features/admin/shop/index.tsx` 가 `{ categories: CategoriesPage }` 표에서 화면을 고른다. 이후 단계는 이 표와 `ADMIN_SCREENS` 에 행을 더한다. 화면마다 lazy 를 두지 않는다(CQ12 (나) 탈락 이유).
- **A-509** `features/admin/shop/CategoriesPage.tsx`: `MenusPage.tsx` 의 꼴을 따른다(확인 — `useSave`·`LoadError`·zod 폼). 목록은 들여쓴 트리다(부모 사슬로 깊이 계산). 만들기 폼은 이름·주소·상위(들여쓴 선택지, 「최상위」 기본)·순서다. 줄마다 「고치기」(이름·상위·순서 — 주소는 글자로만)와 「삭제」(`ConfirmButton`)를 둔다. 409·422 는 기존 알림·칸 오류로 보인다. 쿼리 키는 `["admin", "shop", "categories"]` 다(로그인·로그아웃이 `["admin"]` 을 지운다 — `AdminLayout.tsx:28`, 확인).
- `OplogPage.tsx` 의 `ACTIONS` 에 이름표 셋을 더한다: `category.create` 「카테고리 추가」, `category.update` 「카테고리 수정」, `category.delete` 「카테고리 삭제」.

---

## 6. 작업 로그·재인증 분류

| 동작 | target_type | 언제 | 요약 |
|---|---|---|---|
| `settings.update`(기존) | settings | 사업자 칸이 실제로 바뀜 | 바뀐 키 이름(값 없음) |
| `settings.update`(기존) | settings | `site.type` 이 실제로 바뀜 | `site.type=<새 값>` |
| `category.create`·`category.update`·`category.delete` | category | A-509 성공 | DB 의 슬러그 |

- 거절(422·409·404)은 남기지 않는다(원문 19 A-509 오류 표 「남기지 않음」).
- **재인증 분류**(`ReauthTargetsTest`): TARGETS 에 `POST /api/admin/site-type`, NOT_TARGETS 에 `POST /api/admin/shop/categories`·`/shop/categories/{id}`·`/shop/categories/{id}/delete` 를 더한다(원문 15 5.3-1 표에 A-509 가 없다). **이 시험은 shop 모드로 띄운다** — cms 로 띄우면 카테고리 경로가 열거되지 않아 `containsAll` 이 깨지고 분류가 조용히 빠진다(8.3).
- 재인증 창 밖의 전환 요청은 `ReauthTargetsTest.state()` 가 보는 상태를 바꾸지 않아야 한다. 재기동도 일어나지 않아야 한다(P3A1-6). 그 시험은 TARGETS 를 **창이 닫힌 상태로만** 보낸다(`ReauthTargetsTest.java:335-345`, 확인). 그래서 shop fixture 가 재기동하지 않는다. NOT_TARGETS 는 창이 닫혀도 2xx 를 기대한다(`:348-364`). `call()` 에 카테고리 세 경로의 본문과 id 를 더한다.

---

## 7. 보안 점검 — 원문 86 에서 이 단계에 닿는 행(Java·React 판)

| D86 | 원문 항목 | 이 단계 |
|---|---|---|
| 1.13 | 재인증 15분, 위험 작업에 요구 | 유형 전환이 TARGETS(첫 줄 `reauth.require`). 창은 기존 15분(`Reauth.java:18`, 확인) |
| 2.1 | 관리자 처리기가 자기 권한을 확인, 기동 점검 | 카테고리 넷 `@AdminPermission(PRODUCT_MANAGE)`, 전환 `SETTINGS_UPDATE`. `GuardCheck` 기존 규칙 + `checkCommerce` |
| 2.5 | 대량 할당 — 고정 레코드 | `SettingsRequest`(`type` 없음 그대로), `Business`(열 칸), 카테고리 수정 레코드(`slug` 없음) |
| 2.7 | `{id}` 는 UUID, 형식 불량 404 | `@PathVariable UUID` + 기존 `ApiErrors`(`:54-76`, 확인) |
| 2.8 | 관리자 트리 IP 한도 | 새 경로 둘 다 `/api/admin/**`(`AdminRateLimitFilter.java:34-35`, 확인) |
| 3.4·3.5(React 판) | 출력 인코딩 | 바닥글·A-201·A-509 는 텍스트 노드만, `dangerouslySetInnerHTML` 0(P3A1-11) |
| 3.10 | 오류가 내부를 말하지 않는다 | `23503` → 409 고정 문구, 모드 읽기 실패는 SQLState 만 |
| 4.1 | SQL 바인딩 | 모두 바인딩. 잠금 키·권한 키는 상수 |
| 4.8 | 본문 상한 | 1 MiB 그대로, 새 예외 없음(0.3) |
| 4.15 | A-201 저장이 작업 로그에 남고 칸을 검사 | 사업자 칸 200자·제어 문자, 바뀐 키 이름 |
| 6.6 | 로그에 DSN·비밀번호 없음 | 모드 읽기 실패 메시지(P3A1-5) |
| 7.1 | 요청당 고정 질의 | `/api/site` 질의 하나 그대로 |
| 7.3 | 목록 N+1 없음 | 카테고리 목록 질의 하나 |
| **새 행(원문에 없다)** | **FR-710 — 커머스 경로는 cms 에 없다** | 2.2 의 ①~④. 원문 86 9절 「새 종류가 생기면 행을 먼저 더한다」에 따라 이 저장소 대조표에 행을 더한다 |

닿지 않는 행: 5.x(돈이 없다), 4.13(A-209 는 3-D), 8.4·8.5(바깥 호출·비동기 처리가 없다).

---

## 8. 시험 계획

### 8.1 완료 기준

**게이팅·전환**

- **P3A1-1** (구조, 2.2 ①) cms 컨텍스트에는 `dev.ondolithj.commerce` 의 `HandlerMethod`·빈 정의가 0 이고, shop 컨텍스트에는 `CommerceModule` 빈과 카테고리 처리기 넷이 있다.
- **P3A1-2** (HTTP, 2.2 ②) cms 에서 익명 GET `/api/admin/shop/categories` 는 404 이고 몸이 지어낸 경로의 404 와 같다. superuser 의 GET 과 토큰을 실은 POST 도 404 다. shop 에서는 같은 요청이 401 / 200 / 201 이다.
- **P3A1-3** (누설, 2.2 ③④) `commerce` 소스에 `site.type`·`SiteMode` 가 없다. `GuardCheck.checkCommerce` 는 「패키지 밖의 `/api/shop/x`·`/api/admin/shop/x`」와 「패키지 안의 `/api/x`」를 각각 문제로 낸다. 접두만 닮은 `/api/shopping` 은 문제가 아니다.
- **P3A1-4** (모드 읽기) `SiteMode.read` 의 결과: 표 없음 → CMS, 행 없음 → CMS, `'SHOP'`·`'shop '`·`''` → CMS, `'shop'` → SHOP. 설치에서 shop 을 고르면 첫 운영 컨텍스트가 shop 이다(`SwitchTest` 「설치_뒤_…」 꼴).
- **P3A1-5** (기동 실패) 모드 읽기의 연결이 실패하면 운영 컨텍스트를 띄우지 않는다. 출력에 설정 파일의 DB 비밀번호·JDBC 주소 문자열이 없다.
- **P3A1-6** (전환, `SwitchTest`, 루프백 고정 포트) cms 에서 superuser 가 재인증한 뒤 `POST /api/admin/site-type {type:"shop"}` → 202 다. 같은 포트에 새 컨텍스트가 뜨고, 같은 세션 쿠키로 보낸 다음 GET `/api/admin/shop/categories` 가 200 이다. `/api/site.type` 은 `shop` 이다. 거꾸로 cms 로 바꾸면 404 이고 카테고리 행은 남는다. 같은 유형 요청은 204 이고 재기동·작업 로그가 없다. 재인증 창 밖은 403(재인증 `type`)이고 DB·컨텍스트가 그대로다. `type:"x"` 는 422 다. 작업 로그에 `settings.update` `site.type=shop` 한 행이 남는다.
- **P3A1-7** `/api/site.type` 은 뜬 모드다. SQL 로 `site.type` 만 바꾸고 재기동하지 않으면 그대로다.
- **P3A1-8** (한 번만) `Restart` 를 두 번 부르면 둘째는 거짓이고 닫기·띄우기는 한 번이다. 시험은 전환 동작을 가짜로 넘겨 센다(단위 시험).
- **P3A1-9** (INFO 한 줄, `LauncherTest`) cms 기동: 「어느 API 도 쓰지 않는 권한」 WARN 이 0 이고, INFO 한 줄에 `product.manage` 가 있다. shop 기동: WARN 0, 그 INFO 줄 없음.

**사업자 정보**

- **P3A1-10** `POST /api/admin/settings` 의 `business` 를 검사한다.
  - 저장·지우기(`""`)·빠짐(그대로)이 각각 동작하고, `/api/site.business` 에 반영된다.
  - 201자와 제어 문자(`\u0000`·`\n`)는 422 `errors["business.reg_no"]` 꼴이고 아무 키도 저장되지 않는다. 보이지 않는 문자만이면 `""` 로 저장된다.
  - 작업 로그 요약은 바뀐 키 이름뿐이고, 행 어디에도 값이 없다.
  - 같은 값을 다시 보내면 행이 없다.
- **P3A1-11** (컴포넌트) 바닥글은 값이 있는 칸만 원문 순서로 그린다. 값 `<img src=x onerror=alert(1)>` 는 글자다. 모두 비면 `<dl>` 이 없다. 유형이 cms 여도 그린다.
- **P3A1-12** (컴포넌트) A-201 경고를 본다.
  - shop 이고 상호·대표자명이 비면 경고 글자에 그 둘의 라벨이 있다.
  - 팩스·업무시간만 비면 경고가 없다.
  - cms 면 경고가 없다.

**카테고리**

- **P3A1-13** 칸 검사: 이름 빈 값·101자 422, 슬러그 대문자·`-a`·101자·예약어(`admin`·`shop`) 422, 순서 `1.5`·int 밖 422, 없는 상위 422, 수정 본문의 `slug` 는 무시(DB 그대로), 없는 id·UUID 아닌 경로 404, 같은 슬러그는 409. 동시 생성 둘은 하나만 201 이고 나머지는 409 이며 남는 행이 없다.
- **P3A1-14** (권한) 익명 401, `product.manage` 없는 editor 403, 시드 operator 200·201, superuser 200. 성공마다 `category.*` 한 행(요약은 슬러그)이 남고 거절은 행이 없다.
- **P3A1-15** (트리) 다음을 422 로 거부한다.
  - 자기 자신·자손을 상위로(순환)
  - 뿌리부터 10단계 사슬은 만들어지고 11번째는 422
  - 높이 3 인 서브트리를 깊이 8 아래로 옮김
  
  동시 `A→B`·`B→A` 는 하나만 204 이고 순환이 생기지 않는다. `MenusApiTest` 「동시에_A_를_B_아래로_B_를_A_아래로_보내면_하나만_204_이고_순환이_없다」(754행, 확인)의 꼴을 따른다 — 원시 연결이 잠금을 쥔 동안 HTTP 둘을 보내고, `pg_locks` 로 둘이 기다리는 것을 본 뒤 놓는다. `Tree.parentError` 의 표 시험(순환·깊이·DB 에 이미 있는 고리에서 멈춤)이 메뉴 문구와 무관하게 돈다.
- **P3A1-16** (삭제) 하위가 있으면 409 이고 두 행이 그대로다. 잎은 204 다. 없는 id 는 404 다.
- **P3A1-17** (목록) 한 번의 GET 이 질의 하나이고 행 수와 무관하다. 정렬은 `sort_order, created_at, id` 다.

**관리자 셸·묶음**

- **P3A1-18** (컴포넌트) `product.manage` 를 가진 사용자의 메뉴를 본다.
  - `type: "cms"` 이면 「카테고리」 메뉴가 없고 `/admin/shop/categories` 가 「찾을 수 없습니다」다. `ShopScreen` 모듈을 import 하지 않는다(가짜 모듈로 호출 수 0).
  - `type: "shop"` 이면 메뉴가 있고 화면이 뜬다.
- **P3A1-19** (빌드 출력 확인) `npm run build` 에 관리자 커머스 chunk 가 따로 있고 `AdminGate` chunk 에 `CategoriesPage` 표지 문자열이 없다. 묶음 크기 표(`index`·`AdminGate`·새 chunk)를 결과에 적는다.
- **P3A1-20** (E2E 하나, `e2e/shop-gating.spec.ts`) 다음 흐름을 실제 jar 로 돈다. 320px 에서 가로 스크롤이 없다.
  1. 설치한 cms 사이트에서 관리자가 A-201 에 상호를 넣으면 공개 바닥글에 보인다.
  2. 유형을 쇼핑몰로 바꾼다(재인증 비밀번호 → 대기 → 새로 읽음).
  3. 「카테고리」 메뉴가 생긴다. 부모·자식 카테고리를 만든다. 사업자 경고가 보인다.
  4. 다시 일반으로 바꾸면 메뉴가 사라진다.

### 8.2 변이 시험 — 보안 논리만

다음 여섯 가지는 고친 뒤 해당 시험이 Red 인지 실제로 돌려 본다. 그 밖(트리 순환·깊이·잠금, 사업자 칸 검사, 경고)은 일반 시험만 두고 변이를 돌리지 않는다.

| # | 변이 | Red 가 나야 할 시험 |
|---|---|---|
| V1 | `RunningApplication` 의 `commerce` 제외 필터를 뺀다 | P3A1-1·2(cms 에 처리기가 생긴다) |
| V2 | `Launcher` 가 모드와 무관하게 `CommerceModule` 을 더한다 | P3A1-1·2 |
| V3 | `SiteMode.read` 가 모르는 값(또는 표 없음)을 SHOP 으로 읽는다 | P3A1-4 |
| V4 | `GuardCheck.checkCommerce` 호출을 뺀다 | P3A1-3 |
| V5 | `site-type` 처리기의 `reauth.require` 줄을 뺀다 | P3A1-6·`ReauthTargetsTest` |
| V6 | 카테고리 처리기의 `@AdminPermission(PRODUCT_MANAGE)` 를 `@RequiresPermission(ADMIN_ACCESS)` 로 | P3A1-14(editor 403 자리 200) |

### 8.3 바뀌는 기존 시험(스펙 변경 — 단언 완화가 아니다)

- `MigrationTest`: 판 목록 `containsExactly("1", …, "19")`(77행) → `"20"` 까지, 마지막 판 `isEqualTo("19")`(274행) → `"20"`, 권한 수 `containsExactly("28")`(146·215·243·255·301·333·413행) → `"29"`. editor 권한 수 `hasSize(13)`(150행)은 그대로다(`product.manage` 는 operator 만).
- `MeTest`: `can` 키 수 `hasSize(28)`(88·91행) → 29, 「can_의_키가_권한_열이다」(156행)에 `product.manage`.
- `LauncherTest` 「미사용_권한_WARN_은_정해진_집합이다」(62행): cms·shop 두 기동으로 나누고 INFO 줄을 단언한다(P3A1-9).
- `SiteThemeApiTest` 칸 목록(116행): `business` 가 더해진다.
- `ReauthTargetsTest`: fixture 를 shop 으로 띄우고(A1-15) TARGETS·NOT_TARGETS 행을 더한다(6절).
- `OpenApiFileTest`: 운영 컨텍스트를 shop 으로 띄운다(A1-15). shop 의 경로는 cms 의 상위집합이라, 커밋된 `src/front/openapi.json` 에 커머스 경로가 생긴다.
- `MenusApiTest`: **바뀌지 않는다** — `parentError` 이동이 동작을 바꾸지 않았다는 증거다.
- `SettingsApiTest` 「본문의_다른_칸은_읽지_않는다」(230~236행): **바뀌지 않는다** — `type:"shop"` 을 보내도 `cms` 다.
- `OplogPage.test`: 이름표 셋.
- `AdminLayout.test`: 메뉴 시험들은 `/api/site` 가 shop 이 아니면 지금 단언 그대로 지나야 한다. 「권한이 모두 true 면 메뉴는 아홉」(155행, 확인)도 그 하나다. shop 고정 데이터로 「카테고리」 메뉴 시험을 더한다(P3A1-18).

---

## 9. Task 나누기 — 구현 묶음 둘

PR 하나(`feat/phase3a1-shop-gating`, V20)다. 묶음마다 TDD 로 돌고, 묶음 A 가 끝나면 백엔드 시험이 서고 묶음 B 가 화면을 붙인다.

**묶음 A — 백엔드(게이팅·전환·사업자·카테고리)**

| Task | 내용 | 먼저 실패시킬 시험 |
|---|---|---|
| A-1 | 다음을 만든다. `SiteMode`(읽기), `Launcher`(소스 선택·`siteMode`·`Restart` 빈), `RunningApplication` 제외 필터, 빈 `CommerceModule`, `GuardCheck.checkCommerce`·INFO 접기, `Permission.shop` 칸, fixture 의 shop 기동 길(A1-15) | P3A1-1(빈 모듈로 `CommerceModule` 빈 유무)·3·4·5·8·9 |
| A-2 | V20, `PRODUCT_MANAGE`, `shared/Tree`(메뉴에서 옮김), `commerce/catalog/CategoriesController`, 작업 로그 동작 셋, `ReauthTargetsTest` shop 기동·NOT_TARGETS | P3A1-2·13~17, 이어 `MenusApiTest` 무수정 통과 |
| A-3 | `POST /api/admin/site-type`, `SiteController` 의 `type`(뜬 모드)·`business`, `SettingsController` 의 `business` 와 `SiteName.optionalError`, `ponytail:` 주석 정정, `OpenApiFileTest` shop 기동, `openapi.json` 다시 생성 | P3A1-6·7·10, TARGETS |
| A-4 | 변이 V1~V6, 기존 시험 갱신 확인(8.3), `mise run test` 전체 | — |

**묶음 B — 프런트·E2E·문서**

| Task | 내용 | 먼저 실패시킬 시험 |
|---|---|---|
| B-1 | 다음을 만든다. `shared/lib/business.ts`, `SiteFooter` 사업자 줄, `SettingsPage` 사업자 절·경고·「사이트 유형」 카드·대기 | P3A1-11·12, 유형 카드 컴포넌트 시험(202 → `type` 바뀔 때까지 폴링 → 새로 읽기, 204 알림, 재인증 흐름) |
| B-2 | `ADMIN_SCREENS` 의 `shop` 칸과 `AdminGate` 게이트, `ShopScreen` lazy, `CategoriesPage`, `OplogPage` 이름표 | P3A1-18, A-509 컴포넌트 시험(트리 들여쓰기·만들기·고치기·삭제·409·422) |
| B-3 | E2E `shop-gating.spec.ts`, 빌드 출력 확인(P3A1-19), 문서(`docs/decisions.md` 「Phase 3-A1 구현 결과」, 부록 A FR-710·FR-711·FR-615 행, 부록 B A-201·A-509 행) | P3A1-20 |

---

## 10. 이후 단계가 기대는 것 — 이 단계가 어디까지 만드는가

| 뼈대 | 3-A1 이 만든 것 | 다음 단계가 더할 것 |
|---|---|---|
| 커머스 패키지 | `dev.ondolithj.commerce`·`CommerceModule`·`catalog` 하위 패키지 | 각 단계가 하위 패키지(`cart`·`order`·`payment`·…)에 클래스를 둔다. 조건 표시를 붙이지 않는다 |
| 경로 이름 공간 | `/api/shop/**`·`/api/admin/shop/**` ⇔ 패키지(기동 점검) | **P-905 웹훅도 `/api/shop/…` 아래**(예: `/api/shop/webhooks/payment/{pg}`)로 둔다. 개요 1.2 의 `/api/webhooks/payment/{pg}` 는 3-E 스펙이 이 규칙에 맞춘다. CSRF 제외도 그 정확한 경로 하나다 |
| 셋째 모드 | `SiteMode` 둘, 읽기 함수 하나 | 3-C: 「주문 있음」 읽기(표 없음 = 0)와 전환의 미완결 주문 409·행 잠금, `commerce` 소스 검사의 허용 파일 하나(P-406 `FOR SHARE`). 3-F: 「cms + 주문 있음」 때 A-504·A-505 를 담을 둘째 등록 단위. 경로 ⇔ 패키지 규칙은 그대로 |
| 권한 | `Permission.shop` 칸, `product.manage`, cms INFO 접기 | 각 단계가 쓰는 키를 그 단계 마이그레이션에서 `shop` 칸과 함께 심는다(operator 전역) |
| 관리자 화면 | `ADMIN_SCREENS.shop`, `ShopScreen` chunk 하나, `features/admin/shop/` | A-501~517·A-207·A-209·A-603 이 이 표와 chunk 에 행을 더한다 |
| 공개 화면 | 없음(바닥글 사업자 줄만 — 코어) | 3-B: `/shop/**` lazy 트리, cms 공개 JS 표지 E2E. 3-F: 바닥글 비회원 주문 조회 링크(shop 일 때만) |
| 트리 | `shared/Tree`·`CATEGORY_LOCK`·`categories` | 3-A2: `product_categories`(RESTRICT → 같은 409), 상품 저장의 카테고리 집합 교체. 3-B: 자손 포함 목록(재귀 CTE 또는 원문의 「부팅 1회 + 변경 시 무효화」 캐시 — 3-B 스펙) |
| 전환 | 재기동·대기 화면·`/api/site.type` = 뜬 모드 | 3-D 이후 스케줄러·큐가 생기면 종료 때 잃는 것을 확인 대화 문구에 더한다 |

---

## 11. 원문·개요와 달라지는 곳

| 원문·개요 | 이 스펙 | 근거 |
|---|---|---|
| 원문 20 「트리를 다시 조립해 원자 교체, 재시작 없음, 조립 실패 시 옛 트리 유지」 | 운영 컨텍스트를 닫고 다시 띄운다. 몇 초 끊긴다. 실패하면 종료 1 | CQ5 (가) 채택. 같은 포트에 둘을 띄울 수 없다(R-3) |
| 원문 13 A-201 「대시보드도 경고」 | A-201 만. 대시보드는 3-J | FR-702 가 3-J |
| 원문 19 A-509 「슬러그 중복 422」 | 409 | 이 저장소 관례(P2A-17)(R-8) |
| 원문 코드 `CheckReparent`(상위 바꾸기만, `depth := 1`, 잎 높이 0, `depth+sub > 10`)는 뿌리를 0단계로 세어 **11단계**까지 허용한다(확인). 만들기(`CreateCategory`)는 깊이를 보지 않는다(확인) | 만들기·고치기 모두 뿌리를 1단계로 세어 **10단계**까지(메뉴와 같은 함수) | 원문 13·19 문서의 「안전 상한 10단계」 문언, 1-C4 메뉴와 같은 뜻(R-7) |
| 원문 A-509 라우트 다섯(만들기·이름 순서 고치기·상위 바꾸기·삭제·목록 — `internal/app/tree.go:508-517`, 확인) | 고치기 하나가 이름·상위·순서를 함께 받는다 | 1-C4 메뉴 API 와 같은 꼴. 판정 순서·잠금이 한 곳이다 |
| 개요 3-A1 「공개 SPA 가 쇼핑몰 트리·메뉴를 그림(빈 셸)」 | 3-B 로 | 들어갈 화면이 없다(R-1) |
| 개요 3-A1 「cms / cms + 주문 있음 / shop 세 모드」 | 둘. 셋째는 3-C·3-F | `orders` 가 없다(R-2) |
| 개요 1.2 P-905 `/api/webhooks/payment/{pg}` | `/api/shop/…` 아래(3-E 가 정한다) | A1-3 경로 ⇔ 패키지 |
| 원문 15 4.4 INFO 「등록하지 않은 화면·권한」 | 「API·권한」 — 서버는 화면 목록을 모른다(SPA) | D-1 (가) |

---

## 12. 승인 전 해석 목록(Ruling 후보)

| # | 해석 | 이유 | 바꾸면 |
|---|---|---|---|
| R-1 | 공개 쇼핑몰 빈 셸(`/shop/**` lazy 트리)을 3-A1 에서 만들지 않고 3-B 로 넘긴다 | 그릴 화면이 없다. 빈 셸은 쓰는 곳 없는 뼈대다 | 3-A1 에 lazy 트리 하나·라우트 하나·표지 E2E 가 더해진다 |
| R-2 | 모드는 `cms`·`shop` 둘이고, 「cms + 주문 있음」은 3-C(읽기)·3-F(남는 화면)가 더한다 | `orders` 표가 3-C 에 생긴다. 셋째 모드에 담을 화면이 3-F 에 생긴다 | 쓰는 곳 없는 모드 값과 시험이 생긴다 |
| R-3 | 새 모드로 뜨지 못하면 종료 1(옛 유형으로 되돌려 띄우지 않는다) | 설치 → 운영 전환과 같은 처리다. 되돌려 띄우면 DB 와 라우트가 갈린다. 둑은 shop 기동 시험이다 | 되돌리려면 DB 값 복원 + 재기동 갈래가 생긴다 |
| R-4 | 전환 경로는 같은 값이어도 늘 재인증한다(TARGETS). 같은 값은 재인증 뒤 204 | 경로가 따로라 부르는 것 자체가 바꾸려는 요청이다. 조건부 재인증은 전용 시험이 더 든다(이메일 인증 끄기 선례) | 「값이 다를 때만」으로 바꾸면 NOT_TARGETS + 전용 시험 둘 |
| R-5 | `/api/site.type` 은 DB 가 아니라 뜬 모드다 | A1-7 | DB 를 읽으면 재기동 전 틈에 화면과 라우트가 갈린다 |
| R-6 | 사업자 정보는 `/api/site` 로 공개하고 관리 GET 을 두지 않는다 | 원문 13 「공개 정보」, A1-9 | — |
| R-7 | 깊이 10 = 뿌리 1단계부터 10단계이고 만들기에도 건다(원문 코드: 상위 바꾸기는 11단계, 만들기는 검사 없음) | 원문 문서 문언, 메뉴와 같은 함수 | 11단계로 하면 `Tree.MAX_DEPTH` 를 갈라야 한다 |
| R-8 | 카테고리 슬러그는 페이지 규칙(`Slug.error` — 예약어 포함, 100자)이고 중복은 409, 만든 뒤 바꾸지 않는다. 게시판 슬러그(S-8 — 예약어 없음, 64자, 바꿀 수 있음)와 다르다 | 원문 「게시판·페이지와 같은 함수」·「주소는 고치지 않는다」, 이 저장소의 중복 409 관례 | 게시판 꼴로 하면 예약어 검사가 빠지고 CHECK 가 64자가 된다 |
| R-9 | 카테고리 개수 상한을 두지 않는다(메뉴는 100). 쓰기마다 전체 `id, parent_id` 를 읽는다 | 원문에 상한이 없다. 관리자 전용 작은 표다. `ponytail:` 「수천 개가 되면 부모 사슬만 읽는 질의로」를 처리기에 적는다 | 상한을 두면 422 하나와 시험 하나 |
| R-10 | 유형 전환 로그 요약은 `site.type=<새 값>`(값을 싣는다). 사업자 칸은 키 이름만 | 유형 값은 공개·두 값뿐이고 감사에 쓸모가 있다. 사업자 값은 개인정보가 섞인다 | — |
| R-11 | shop 미입력 경고는 화면이 저장된 값으로 계산한다. 서버는 판정하지 않는다 | 저장을 막지 않는 안내다. 대시보드(3-J)도 같은 `business.ts` 를 쓴다 | 서버 판정을 두면 `/api/site` 에 칸 하나 |
| R-12 | 사업자 칸이 보이지 않는 문자만이면 지움(`""`)으로 저장하고 422 로 하지 않는다 | 선택 칸이다. 「필수입니다」는 맞지 않는 문구다 | — |
| R-13 | 메뉴의 트리 판정을 `shared/Tree` 로 옮긴다(1-C4 코드의 이동) | 쓰는 곳이 둘이다. 두 벌이면 판정이 갈린다 | 복사하면 1-C4 코드는 그대로이고 같은 시험이 두 벌 |
| R-14 | 카테고리 고치기는 하나의 POST 가 이름·상위·순서를 받는다(원문은 이름·순서와 상위 바꾸기가 따로) | 메뉴 API 와 같은 꼴 | 둘로 나누면 경로 하나·시험 하나 |

---

## 13. 확인 못 한 것·구현 때 확인

- **Spring 동작(추정 — 시험이 증명한다)**: ① `@ComponentScan` 의 제외 필터는 `SpringApplicationBuilder` 에 소스로 넘긴 클래스에 걸리지 않는다. ② 그 클래스의 `@ComponentScan("dev.ondolithj.commerce")` 는 바깥 스캔의 필터와 무관하게 돈다. P3A1-1 이 두 모드에서 이것을 단언한다. 판·API 는 구현 때 context7 로 확인한다(CLAUDE.md).
- **graceful 종료가 진행 중 요청과 둘째 전환의 커밋을 기다리는지**: 기본값(`graceful`·30초)은 jar 메타데이터로 확인했다. 실제 순서는 P3A1-6 이 보지만, 두 전환이 겹치는 경우의 시험은 결정적으로 만들기 어렵다. P3A1-8(한 번만)과 「새 컨텍스트가 DB 를 다시 읽는다」로 나눠 본다.
- **RESTRICT 위반의 SQLState**: PostgreSQL 18 이 `ON DELETE RESTRICT` 위반에 `23503`·`23001` 가운데 무엇을 내는지 미확인이다. 둘 다 409 로 받고, P3A1-16 이 실제 값을 드러낸다.
- **404 몸 비교**: Boot 의 없는 경로 Problem Details 에 경로마다 다른 칸(`instance` 등)이 있는지는 미확인이다. 있으면 그 칸을 빼고 견준다(P3A1-2).
- **프런트**: `useSave` 는 `response.ok` 로 성공을 가른다(`useSave.tsx:90`, 확인). 그래서 202 도 성공 갈래다. 본문 없는 202 를 `data` 로 읽을 때의 동작은 미확인이다. 「사이트 유형」 카드는 성공 뒤 `response.status` 로 202·204 를 가른다. E2E 하네스가 고정 포트 8080 에서 같은 jar 의 재기동을 견디는지도 미확인이다(설치 전환 E2E `install.spec.ts` 가 같은 길을 이미 지난다고 추정).
- **재기동 시간·옛 컨텍스트 메모리 회수**: 재지 않았다. Phase 3 끝 측정 후보(개요 6절)다.
- 원문 86 에 FR-710 행이 없다는 것은 이 작업에서 낱말 검색으로만 확인했다(`FR-710`·`사이트 유형`·`게이팅` 0건).
