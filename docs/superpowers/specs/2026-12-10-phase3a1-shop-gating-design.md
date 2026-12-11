# Phase 3-A1 설계 — 커머스 게이팅·사이트 유형·사업자 정보·카테고리

작성 2026-12-10, 스펙 담당(역할 에이전트). **사용자 확인 전.** 브랜치 `docs/phase3-commerce-survey`(`253ca32`). 원문 ondolith(`~/projects/emirue/ondolith`, `1e16a43`)는 읽기만 했다. 같은 날 독립 검토(Critical 0·Important 4·Minor 8)를 반영했다 — 맨 아래 「독립 검토 반영」.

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
- 최고 관리자(superuser)가 A-201 에서 유형을 바꾸면 사이트가 재기동한다. 다음 요청부터 새 유형이다(R-16).
- 사업자 정보 10칸을 A-201 에서 넣으면 공개 바닥글에 입력한 칸만 나온다. 사이트 유형과 무관하다.
- shop 에서 표시 의무 8칸 가운데 빈 칸이 있으면 A-201 이 경고한다.
- 3-A2~3-J 가 그 위에 쌓을 뼈대가 생긴다. 뼈대는 커머스 패키지, 경로 이름 공간, 누설 점검, 「커머스 전용」 권한 표시, 관리자 메뉴 게이트, 관리자 커머스 지연 적재 경계다.

### 0.2 범위

| 항목 | 이 단계가 만드는 것 |
|---|---|
| FR-710 게이팅 | 모드 읽기(`SiteMode`), 패키지 단위 등록(`commerce` 패키지 ↔ `CommerceModule`), 경로 이름 공간과 기동 누설 점검, cms 의 INFO 한 줄 |
| FR-710 전환 | `POST /api/admin/site-type`(재인증·최고 관리자만·작업 로그), 응답 뒤 운영 컨텍스트 재기동, A-201 「사이트 유형」 카드·대기 화면 |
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
| CQ5 (가) | 유형 전환은 운영 컨텍스트 재기동, 모드는 컨텍스트를 띄우기 전에 읽는다 | 1절 A1-1~A1-6, 2절. 등록 장치는 개요의 「모드 속성 + 조건 애너테이션」이 아니라 패키지째 소스 추가다(11절, R-15) |
| CQ12 (가) | 관리자 커머스 화면은 `AdminGate` 안의 둘째 lazy chunk, 공개 쇼핑몰은 lazy 트리 하나 | A1-14, 5.3. 공개 트리는 3-B(R-1) |
| CQ13 (가) | 돈·재고 동작만 같은 트랜잭션 기록 | A1-12 — 카테고리·설정은 돈이 아니라 지금처럼 커밋 뒤 |
| CQ15 (가) | 권한은 처음 쓰는 단계에서 심는다, 「커머스 전용」 표시와 cms INFO 한 줄 | A1-5, 4절 |
| CQ16 (가) | 계층(깊이 10, 1-C4 트리 장치), P-302 는 자손 포함 | A1-10. 자손 포함 목록은 3-B |

---

## 1. 결정(번호·근거)

| # | 결정 | 근거 |
|---|---|---|
| **A1-1** | **커머스는 패키지째 등록한다.** 커머스 코드는 모두 `dev.ondolithj.commerce` 아래에 둔다(요청서 6절 「commerce(catalog·cart·order·…)」). `RunningApplication` 의 스캔은 `install` 과 같은 정규식 필터로 `dev\.ondolithj\.commerce\..*` 를 뺀다. 그 패키지는 `commerce/CommerceModule`(`@Configuration` + `@ComponentScan("dev.ondolithj.commerce")`) 하나가 스캔한다. `Launcher` 는 모드가 shop 일 때만 `CommerceModule` 을 소스로 더한다(`new SpringApplicationBuilder(RunningApplication.class, CommerceModule.class)`). 클래스마다 붙이는 조건 표시도 조건 속성도 없다. | 원문 20 「핸들러 안에 `if 커머스켜짐` 금지 — 빠뜨리면 결제 경로가 열린다」. 클래스마다 표시를 붙이면 빠뜨리는 길이 생긴다. 패키지에 두는 것 자체가 표시라 빠뜨릴 길이 없다. 설치 패키지를 운영에서 빼는 장치가 이미 같다(`RunningApplication.java:14`, 확인). 속성(`@ConditionalOnProperty`)으로 하지 않는 이유가 있다. `startRunning` 의 `.properties(...)` 는 기본 속성이라 `--` 인자가 덮는다(`Launcher.java:91-101`, 「시험은 같은 이름을 -- 인자로 덮는다」 주석 — 확인). 그러면 DB 의 유형과 라우트가 갈릴 수 있다. 다만 `--spring.main.sources=…` 로 소스를 더하는 Boot 의 길은 남는다(시험이 쓴다 — `ReauthTargetsTest.java:329`, 확인). 프로세스 인자를 바꾸는 사람은 운영자뿐이라 위협 모델 밖으로 둔다. 개요 CQ5 (가)의 「모드 속성 + 조건 애너테이션」 문언과 장치가 다르다(11절, R-15) |
| **A1-2** | **모드는 `Launcher.startRunning` 안에서, 컨텍스트를 띄우기 전에 DB 에서 한 줄 읽는다.** `shared/SiteMode`(`CMS`·`SHOP`)의 `read(Connection)` 이 `SELECT value FROM settings WHERE key = 'site.type'` 를 낸다. `'shop'` 이면 SHOP 이다. 그 밖은 모두 CMS 다: 행 없음, 다른 값, 표 없음(SQLState `42P01` — 새 DB 는 Flyway 전이다). 연결 실패 같은 다른 `SQLException` 은 기동 실패다. 예외 문구에는 SQLState 만 싣고 JDBC 주소·계정·비밀번호는 싣지 않는다. 읽은 값은 초기화기가 단일 빈 `siteMode` 로 등록한다(`installTarget` 과 같은 꼴, `Launcher.java:81-84` 확인) | 개요 CQ5 (가) 「`Launcher` 가 운영 컨텍스트를 띄우기 전에 `site.type` 을 JDBC 로 읽는다」. 조건은 빈을 만들기 전에 정해져야 하는데 그때는 앱의 DataSource 가 아직 없다. `InstallService` 도 원시 JDBC 를 쓴다(확인). 모르는 값을 cms 로 읽는 것은 fail-closed 다(커머스가 닫힌다). 원문 86 6.6 「로그에 DSN·비밀번호 없음」. 모든 시험 fixture 가 `startRunning` 을 부르므로(`AuthFixture`·`OpenApiFileTest`, 확인) 시험도 운영과 같은 길을 탄다 |
| **A1-3** | **경로 이름 공간은 둘이다.** 공개 API 는 `/api/shop/**`, 관리 API 는 `/api/admin/shop/**` 다. SPA 는 `/shop/**`(3-B)와 `/admin/shop/**` 다. **기동 점검이 「경로 ⇔ 패키지」를 강제한다.** 처리기 패턴이 두 접두 아래이면 그 처리기는 `dev.ondolithj.commerce` 안에 있어야 한다. 반대로 `dev.ondolithj.commerce` 의 처리기는 패턴이 모두 두 접두 아래여야 한다. 어긋나면 기동을 멈춘다(`GuardCheck.checkCommerce`) | 개요 4.5-9 「새 커머스 클래스가 조건 표시를 빠뜨리면 cms 에 결제 경로가 열린다 — 기동 점검이 잡게 한다」. A1-1 로 「패키지 안 = 조건 아래」는 구조로 성립한다. 남는 실수는 커머스 처리기를 패키지 밖에 두는 것뿐이고, 그것을 경로로 잡는다. 앞 방향 위반(패키지 밖 커머스 경로)은 두 모드 모두에서, 뒤 방향 위반(패키지 안 비커머스 경로 — cms 에서 사라질 코어 API)은 shop 기동에서 걸린다. `shop` 은 예약 슬러그다(`reserved-slugs.txt`, 확인) |
| **A1-4** | **처리기 안에서 유형을 보지 않고, 코어는 커머스를 끌어 쓰지 않는다.** ① `commerce` 패키지 소스에 `site.type`·`SiteMode` 가 나오지 않는다(소스 검사 시험). 예외는 3-C 의 주문 생성 하나다. 원문 19 A-201 「P-406 쪽 — `FOR SHARE` 가 유일한 예외」이며, 그때 그 파일 하나를 허용 목록에 더한다. ② `commerce` 밖 `src/main/java` 파일 가운데 `import dev.ondolithj.commerce` 줄이 있는 것은 **정확히 `Launcher.java` 하나**다(소스 검사 시험). 맨 글자 `dev.ondolithj.commerce` 로 찾지 않는다 — `GuardCheck.checkCommerce` 가 그 글자를 문자열로 갖는다 | ① 원문 81 W3-20 「핸들러 안에 `if 커머스켜짐` 이 없다(grep 으로 확인)」. ② 기동 점검은 `RequestMappingHandlerMapping` 만 본다(`GuardCheck.java:65-66`, 확인). 코어 필터·스케줄러가 커머스 클래스를 부르면 그 의존은 점검 밖에서 cms 로 샌다. import 방향을 묶어 커머스 동작이 코어에 스며드는 길을 닫는다(독립 검토 M-7) |
| **A1-5** | **`Permission` 에 「커머스 전용」 칸 `shop` 을 더한다.** 기존 3인자 생성자는 그대로 두고 4인자 생성자를 더한다. 기존 28행은 손대지 않는다. 이 단계의 커머스 키는 `PRODUCT_MANAGE("product.manage", false, false, true)` 하나다. `GuardCheck` 의 미사용 권한 처리(`GuardCheck.java:77-79`, 확인)는 이렇게 바뀐다. cms 이고 `shop()` 인 미사용 키는 WARN 대신 **INFO 한 줄**로 접는다: `사이트 유형 cms — 쇼핑몰이 아니라 등록하지 않은 API·권한: product.manage`. shop 이면 모든 키를 지금처럼 센다 | CQ15 (가), 원문 15 4.4(「cms 부팅마다 58줄이 진짜 경고를 묻었다」). 원문 FR-710 「경고가 아니라 INFO 한 줄」. `decisions.md` 「ondolith 2026-11-14 변경 확인」 표가 3-A1 로 넘겼다(확인). **이 칸·키·INFO 접기는 V20 과 같은 Task(9절 A-2)에서 들어간다.** `checkDb` 는 코드에만 있는 키를 기동 실패로 본다(`GuardCheck.java:215-220`, 확인) — enum 키와 V20 시드를 떼어 넣을 수 없다 |
| **A1-6** | **유형 전환 = 응답을 끝낸 뒤 운영 컨텍스트를 닫고 다시 띄운다.** 절차는 설치 → 운영 전환과 같다(`InstallController.java:58-63`: 202·`Content-Length: 0`·`Connection: close`·`flushBuffer` 뒤 전환, `Launcher.java:111-119` `switchToRunning` — 확인). `Launcher` 는 운영 컨텍스트마다 재기동 함수 `Restart`(`boolean request()`)를 단일 빈으로 등록한다. 이 함수는 **컨텍스트마다 한 번만** 비데몬 스레드를 띄운다. 둘째 호출부터는 거짓을 돌려주고 아무것도 하지 않는다(`AtomicBoolean`). 새 컨텍스트는 A1-2 로 DB 를 다시 읽는다. 그래서 겹친 전환 둘 가운데 **마지막으로 커밋한 값**으로 뜬다. 닫기는 graceful 이다 — Boot 4.1.2 의 `server.shutdown` 기본값이 `graceful`, `spring.lifecycle.timeout-per-shutdown-phase` 기본값이 `30s` 다(jar 메타데이터 확인). 진행 중 요청은 끝나고, 둘째 전환 요청의 커밋도 새 컨텍스트가 읽기 전에 끝난다. **새 모드로 뜨지 못하면 종료 1** 이다(`switchToRunning` 그대로). 다시 시작해도 같은 값을 읽는다(R-3). 그동안 관리 화면도 없으니 **복구는 DB 에서 SQL 로만** 한다(7절 위험, 최종 보고 항목) | CQ5 (가). 같은 포트에 컨텍스트 둘을 동시에 띄울 수 없다. 재기동을 하나로 묶지 않으면 둘째 컨텍스트가 포트 충돌로 죽는다 |
| **A1-7** | **`/api/site` 의 `type` 은 이 컨텍스트가 뜬 모드(`siteMode` 빈)다.** DB 를 새로 읽지 않는다(지금은 DB 값 — `SiteController.java:56-64`, 확인). | 라우트와 SPA 가 갈리지 않는다. DB 만 바뀌고 재기동 전인 틈에도 화면은 라우트가 있는 유형을 본다. A-201 대기 화면은 `type` 이 요청한 값으로 바뀌는 것으로 새 컨텍스트를 알아본다. `useHealthPoll` 은 `running` 만 보는데(확인) 옛 컨텍스트도 `running` 이라 쓸 수 없다 |
| **A1-8** | **전환 API 는 별도 경로 `POST /api/admin/site-type` 이고 늘 재인증하며, 최고 관리자(superuser)만 한다**(R-16). 차례는 A-205 메일 저장과 같다(`MailController.java:172-179`, 확인): `@AdminPermission(SETTINGS_UPDATE)` → 첫 줄 `reauth.require`(`ReauthTargetsTest` TARGETS) → `actor.superuser()` 가 거짓이면 작업 로그 `settings.denied`(target_id 없음, 요약 `site.type superuser_only`)를 남기고 403 고정 문구 「사이트 유형은 「관리자」 역할만 바꿀 수 있습니다.」. 요청 유형이 뜬 모드와 같으면 204 이고 재기동하지 않는다. 다르면 202 이고 재기동한다. 작업 로그는 DB 값이 실제로 바뀌었을 때만 `settings.update`, 요약 `site.type=<새 값>` 으로 남긴다 | 원문 15 5.3-1 「A-201 사이트 유형 전환(유형을 바꿀 때만)」, 원문 15 「사이트 유형 전환은 일반 저장과 폼을 나눠 일반 저장에 칸이 뜨지 않게 한다」, 원문 19 A-201 「유형은 일반 설정과 폼이 따로」. 경로가 따로라 이 경로를 부르는 것 자체가 「바꾸려는」 요청이다. 조건부로 재인증하지 않는다(R-4). `SettingsRequest` 는 지금도 `type` 을 읽지 않는다(`SettingsController.java:59-61`, `SettingsApiTest` 「본문의_다른_칸은_읽지_않는다」 — 확인). 그 성질은 그대로다. **최고 관리자만인 이유**: operator 도 `settings.update` 를 갖는다(`V3__admin_shell.sql:59-61`, 확인). 재인증 창은 15분이다(`Reauth.java:18`, 확인). 그 안에서 operator 가 전환을 거듭 보내면 사이트가 거듭 몇 초씩 끊긴다. 전환은 사이트 전체를 내리는 동작이라 메일 설정 저장(R7)과 같은 등급에 둔다(독립 검토 I-3) |
| **A1-9** | **사업자 정보는 공개 값이다.** `settings` 키 열 개(원문 `terms.go` 와 같은 이름: `business.name`·`owner`·`reg_no`·`sales_no`·`address`·`phone`·`email`·`privacy_on`·`fax`·`hours`)에 둔다. 저장은 기존 `POST /api/admin/settings` 의 `business` 칸으로 한다. 읽기는 `/api/site` 의 `business` 객체로 하고 관리 GET 은 두지 않는다. 표시 의무 8칸 판정은 화면이 한다 | 원문 13 A-201 「값 자체는 공개 정보이므로 열람 제한은 없다」, 원문 50 「8개 고정」. `SettingsController.java:35-36` 의 `ponytail:` 는 「사업자」를 비공개 칸으로 예상했다(확인). 이 결정으로 그 주석을 고친다(사업자 정보는 공개라 `/api/site` 가 낸다. 비공개 칸이 생기면 그때 관리 GET). 마이그레이션이 필요 없다(행은 저장 때 생긴다) |
| **A1-10** | **카테고리 트리는 1-C4 메뉴 장치를 재사용한다.** `MenusController.parentError`(`:136-170`, package-private — 확인)를 `shared/Tree.parentError(Map<UUID,UUID>, UUID id, UUID parentId)` 로 옮긴다. 돌려주는 값은 `Tree.Problem`(`CYCLE`·`DEPTH`) 또는 null 이다. 문구는 부르는 쪽이 정한다. 깊이 상한 `Tree.MAX_DEPTH = 10` 이고 뿌리가 1단계다. 잠금은 트랜잭션 첫 문장 `pg_advisory_xact_lock(CATEGORY_LOCK)` 이다. 키는 메뉴의 `TREE_LOCK`(`:61`)과도 Flyway 키와도 다른 새 상수다 | 개요 3.1 「트리 — 1-C4 메뉴 장치 → A-509」, 원문 30 「자기 참조 트리 — advisory 잠금으로 직렬화, 깊이 상한 10」. 쓰는 곳이 둘이 되어 shared 로 옮긴다(2-G 의 `CustomFields.defErrors` 이동과 같은 꼴). 메뉴의 시험은 고치지 않고 지난다 |
| **A1-11** | **카테고리 규칙.** 슬러그는 `Slug.error`(형식·100자·예약어 — `Slug.java:46-57`, 확인)를 그대로 쓰고 **만든 뒤에는 바꾸지 않는다**(수정 요청 레코드에 칸이 없다). 중복은 DB UNIQUE 위반 → 409 「이미 사용 중인 주소입니다」. 이름은 `SiteName.error(raw, 100)`. 순서는 메뉴와 같은 `BigDecimal.intValueExact` 꼴이다(`MenusController.java:98-105`). 삭제는 `parent_id ... ON DELETE RESTRICT` 위반(`23503`·`23001` — 원문 `store.go` `DeleteCategory` 도 둘 다 받는다, 확인) → 409 「상품이나 하위 카테고리가 있는 카테고리는 삭제할 수 없습니다」. 목록 정렬은 `sort_order, created_at, id` 의 평면 목록이고, 트리는 화면이 그린다. 개수 상한은 없다(R-9) | 원문 19 A-509(이름 100자, 슬러그 「주소는 공개 URL 이라 고치지 않는다」, 순환 422, 삭제 409, 원문 코드 「게시판·페이지와 **같은 함수**로 검사」 — `handlers_order.go` 확인), 원문 13 A-509 「슬러그 전역 UNIQUE, 경로형 아님」. 중복 409 는 이 저장소 관례(게시판 P2A-17)다(원문은 422 — R-8). 결과(3-A1): RESTRICT 위반의 실측 SQLState 는 `23503` 이 아니라 `23001` 이다(PostgreSQL 18 — `CategoriesApiTest` 「P3A1_16_…」 곁의 단언이 고정). 코드는 `23503`·`23001` 을 모두 409 로 받으므로 3-A2 의 `product_categories ... RESTRICT` 위반도 같은 길로 409 가 된다(그 표의 SQLState 도 `23001` 일 것이라는 것은 추정 — 3-A2 시험이 드러낸다) |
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
| ② | HTTP — 부재와 막힘을 가른다 | **익명 GET** `/api/admin/shop/categories`. URL 층이 `permitAll` 이고 없는 경로는 MVC 가 404 를 내므로(`SecurityConfig.java:66-67`, 확인) 처리기가 없으면 404, 있으면 메서드 보안이 401 이다 | 404 이고, 몸이 지어낸 경로 `/api/admin/shop/nope-3a1` 의 404 와 **경로를 치환한 뒤** 같은 바이트 | 401 |
| ② | 〃 superuser 세션 | GET 같은 경로 / CSRF 토큰을 실은 POST `/api/admin/shop/categories` | 404 / 404 | 200 / 201·422 |
| ③ | 처리기 안 유형 검사 없음·코어 → 커머스 import 없음 | `src/main/java/dev/ondolithj/commerce/**/*.java` 에 `site.type`·`SiteMode` 문자열 0. `commerce` 밖 `src/main/java/**/*.java` 가운데 `import dev.ondolithj.commerce` 줄이 있는 파일 집합 = `{Launcher.java}`(A1-4) | — | — |
| ④ | 누설 | **기동 수준 하나**: 운영 기동에 `--spring.main.sources=fixture.guard.ShopOutsideConfig` 를 더하면 기동이 멈추고 스택에 커머스 경로 문구와 `ShopOutside#probe` 가 있다. `ShopOutside` 는 `@RestController` + `@PublicApi @GetMapping("/api/shop/probe")` 하나다(표시가 정확히 하나라 다른 규칙이 걸리지 않는다). `ShopOutsideConfig` 는 `@Import(AllowOutsideConfig.class)` 를 단다 — 허용 빈이 없으면 `check` 의 「dev.ondolithj 밖의 처리기다」(`GuardCheck.java:93-96`)가 먼저 멈춰 `checkCommerce` 를 빼도 시험이 Red 가 되지 않는다(`GuardCheckTest.java:315-334`·`ReauthTargetsTest.java:327-331` 꼴, 확인). **단위 둘**: 앞·뒤 방향을 `checkCommerce` 에 직접 넣는다. 뒤 방향(패키지 안 비커머스 경로)은 단위로만 본다 — 가짜 처리기는 **스테레오타입 애너테이션이 없는 평범한 클래스**로 만들고 `HandlerMethod` 를 손으로 만든다. 시험 소스의 `dev.ondolithj.commerce` 아래에 `@RestController`·`@Component` 를 두면 shop 시험 컨텍스트가 그것을 스캔한다 | — | — |

- **POST 로 재지 않는 이유**: CSRF 필터(`SecurityConfig.java:53`, `csrf.spa()` — 확인)가 처리기 유무와 상관없이 토큰 없는 POST 를 403 으로 막는다. 아무것도 증명하지 못한다. POST 는 토큰을 실은 superuser 칸에서만 쓴다.
- ①은 cms·shop 두 fixture 로 돈다(`commerce/GatingTest`).
- ②의 「같은 바이트」: 없는 경로의 몸은 Boot 기본 Problem Details 다(`spring.mvc.problemdetails.enabled=true`, `application.properties:4` — 확인). 그 몸은 `instance` 에 경로를 싣고, `detail` 에도 경로를 실을 수 있다(앞 `/` 가 없을 수 있다 — 미확인, 13절). 그래서 두 몸에서 각자의 경로 꼬리(`admin/shop/categories`·`admin/shop/nope-3a1`)를 `{p}` 로 바꾼 뒤 바이트로 견준다. 꼬리로 바꾸므로 `/api/…`·`api/…` 두 꼴이 함께 덮인다. 치환 뒤에도 다르면 단언을 줄이지 않고 멈춰 보고한다.

### 2.3 기동 점검의 변경(`GuardCheck`)

- `checkCommerce(mappings)`(A1-3): 위반 문구는 `<클래스#메서드>: 커머스 경로는 dev.ondolithj.commerce 안에만 둔다`·`<클래스#메서드>: commerce 패키지의 처리기는 /api/shop·/api/admin/shop 아래에만 둔다`. 접두 판정은 `checkAdminPaths` 와 같은 꼴(`p.equals(x) || p.startsWith(x + "/")`, `GuardCheck.java:141`, 확인)이다. 첫 마디 변수 금지(`checkApiRoot`)는 그대로라 `/api/{x}/…` 로 비켜 갈 수 없다.
- 미사용 권한(A1-5): `ObjectProvider<SiteMode>` 로 모드를 읽는다. 설치 컨텍스트에는 빈이 없지만, DataSource 가 없어 그 갈래를 타지 않는다(`GuardCheck.java:74-80`, 확인).
- **점검이 보지 않는 것**(독립 검토 M-7): 기동 점검은 `RequestMappingHandlerMapping` 의 처리기만 본다(`GuardCheck.java:65-66`). 필터·스케줄러·CSRF 제외 목록은 보지 않는다. 커머스의 필터·스케줄러는 `commerce` 패키지에 두므로 cms 에 생기지 않는다(A1-1). 코어가 커머스 클래스를 끌어 쓰는 길은 ③ 의 import 검사가 막는다. 3-E 의 CSRF 제외는 코어 `SecurityConfig` 에 경로 문자열로 남는다. cms 에서는 그 경로에 처리기가 없어 404 다. 3-E 스펙이 정확한 경로 하나로 둔다.

### 2.4 유형 전환의 동작

| 순서 | 동작 | 실패하면 |
|---|---|---|
| 1 | `@AdminPermission(SETTINGS_UPDATE)` | 401·403 |
| 2 | `reauth.require(request)` — 첫 줄 | 403 재인증 `type`, 아무것도 바뀌지 않음 |
| 3 | `actor.superuser()`(A1-8, R-16) | `settings.denied` 한 행(요약 `site.type superuser_only`) 뒤 403 고정 문구. DB·컨텍스트 그대로 |
| 4 | `type ∈ {cms, shop}` | 422 `errors.type` 「cms 또는 shop」 |
| 5 | 트랜잭션: 기존 `UPSERT`(`SettingsController.java:48-53` — 값이 바뀔 때만 `RETURNING key`)로 `site.type` | — |
| 6 | 커밋 뒤, DB 값이 바뀌었으면 작업 로그 `settings.update` `site.type=<새 값>` | 기록 실패는 요청을 실패시키지 않는다(지금 관례) |
| 7 | 요청 유형 = `siteMode` 면 204 로 끝 | — |
| 8 | 아니면 202·`Content-Length: 0`·`Connection: close`·`flushBuffer`, 그다음 `restart.request()` | 이미 재기동이 걸려 있으면 거짓이 돌아온다. 그래도 202 다 — 걸려 있는 재기동이 이 커밋 뒤의 DB 를 읽는다(A1-6) |

- **끊김**: 재기동 몇 초 동안 연결이 거부된다(개요 4.5-17). 세션은 DB(Spring Session JDBC)라 남는다. CSRF 는 쿠키라 남는다. 사라지는 것은 셋이다. ① 메일 큐에 넣어 둔 메일(`MailQueue.java:162` `shutdownNow`, 확인) ② 제한기 셈(로그인·가입·올리기 한도가 비워진다) ③ 조회수는 종료 때 쓴다(`Views.java:67`, 확인 — 잃지 않는다). A-201 확인 대화가 ①②를 말한다.
- **겹친 전환의 대기 화면**(독립 검토 M-6): 최고 관리자 A 의 `→ shop` 이 202 를 받은 뒤, 옛 컨텍스트가 닫히기 전에 최고 관리자 B 의 `→ cms` 가 커밋되면 새 컨텍스트는 cms 로 뜬다(A1-6 「마지막 커밋」). A 의 대기 화면은 `type` 이 `shop` 이 되기를 기다리므로 60초 시한까지 돈다. 시한 문구가 이 경우를 말한다(5.1). 전환은 최고 관리자만 하므로 두 최고 관리자가 몇 초 안에 반대로 바꿀 때만 생긴다 — 알려진 한계로 둔다.
- **shop → cms**: 커머스 라우트가 모두 내려간다. `categories` 표와 행은 그대로다(원문 13 「커머스를 끄는 것이 데이터 삭제를 뜻하지 않는다」). 다시 shop 으로 바꾸면 같은 카테고리가 보인다.
- **기동 실패**: 새 모드로 뜨지 못하면 종료 1 이다(A1-6, R-3). 관리 화면도 함께 내려가므로 **복구는 SQL 로만** 한다: DB 에서 `settings` 의 `site.type` 을 되돌리고 다시 시작한다. 절차 글은 운영 문서(Phase 4)가 다룬다. 같은 실패를 막는 둑은 shop 모드로 도는 기동 시험(8.3)이다. 7절 위험·최종 보고 항목이다.

---

## 3. API

| 메서드·경로 | 표시 | 요청 | 응답 | 오류 |
|---|---|---|---|---|
| `GET /api/site` | `@PublicApi` 그대로 | — | 기존 칸 + `business:{name, owner, reg_no, sales_no, address, phone, email, privacy_on, fax, hours}`(없는 키는 `""`), `type` = 뜬 모드(`cms`·`shop`) | — |
| `POST /api/admin/settings` | `@AdminPermission(SETTINGS_UPDATE)` 그대로 | 기존 + `business`(선택) | 204 그대로 | + 422 `errors["business.<키>"]` |
| `POST /api/admin/site-type` | `@AdminPermission(SETTINGS_UPDATE)`, 재인증(TARGETS) | `{type}` | 202(재기동 시작 — 본문 없음)·204(이미 그 유형) | 401·403(권한·CSRF·재인증 `type`·superuser 아님)·422 `errors.type`·429 |
| `GET /api/admin/shop/categories` | `@AdminPermission(PRODUCT_MANAGE)` | — | 200 `{items:[{id, name, slug, parent_id, sort_order}]}` 평면, `sort_order, created_at, id` 순 | 401·403·429 |
| `POST /api/admin/shop/categories` | 〃 | `{name, slug, parent_id?, sort_order?}` | 201 `{id}`(`UsersController.Created`) — 결과(3-A1): `UsersController` 는 `admin` 의 package-private 라 `CategoriesController.Created` 를 따로 두었고, 이름·칸이 같아 springdoc 이 스키마 `Created`(`id` 하나) 하나로 합친다(계획 해석 5) | 400(JSON 아님)·409(슬러그)·422(`name`·`slug`·`sort_order`·`parent_id`) |
| `POST /api/admin/shop/categories/{id}` | 〃 | `{name, parent_id?, sort_order?}` — **`slug` 칸 없음** | 204 | 400·404(없음·UUID 아님)·422(`name`·`sort_order`·`parent_id`) |
| `POST /api/admin/shop/categories/{id}/delete` | 〃 | — | 204 | 404·409(하위 — 3-A2 부터 상품 연결도) |

- **`business` 칸 규칙**(원문 19 A-201 「앞뒤 공백 제거 뒤 항목마다 200자, 형식 검증은 하지 않는다」). `SiteName` 에 선택 칸용 함수 둘을 더한다 — 저장 값 `optional(String raw): String`(아래 2·3)과 판정 `optionalError(String raw, int max): Optional<String>`(4·6). 기존 `error` 는 빈 값을 「필수입니다」로 막아 그대로 쓸 수 없다(`SiteName.java:28-37`, 확인). 칸마다 이 차례다(독립 검토 M-9).
  1. `null`·빠짐 → 그 키는 건드리지 않는다.
  2. `v = SiteName.strip(raw)`. 앞뒤의 `\p{Z}`·ASCII 공백류만 뗀다(`SiteName.java:10`). 영폭 공백 U+200B·BOM U+FEFF·방향 제어 U+202E 같은 `\p{Cf}` 는 떼지 않는다.
  3. `v` 가 `\p{Z}\p{C}` 로만 이뤄지면(`INVISIBLE`, `:13`) `""` 로 저장한다(지움). 영폭 문자·제어 문자만 든 값(`\u200B`·`\u0000`)도 여기서 지움이 된다. 그래서 보이지 않는 글자로 미입력 경고(5.1)를 비켜 갈 수 없다(R-12).
  4. `v` 에 `\p{Cc}` 가 있으면 422 「쓸 수 없는 문자가 있습니다」다(`a\u0000b`·`a\nb`). 차례는 `SiteName.error` 와 같다(보이지 않음 → 제어 문자).
  5. `\p{Cf}` 는 막지 않는다. 글자와 섞인 영폭·방향 제어 문자(`a\u200Bb`)는 그대로 저장된다. 사이트 이름과 같은 규칙이다(R-18).
  6. `v.length()`(UTF-16 단위 — `SiteName.error` 와 같다)가 200 을 넘으면 422 「200자 이하」다.
  7. 그 밖은 `v` 를 저장한다.
  - 422 가 하나라도 있으면 아무 키도 저장하지 않는다. 요약은 지금처럼 바뀐 키 이름이다(`business.name,business.phone`). **값은 남기지 않는다** — 대표자명·전화는 개인정보다(1-A 「로그에 이메일 없음」).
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
  - **최고 관리자만**(R-16): 카드에 늘 안내 한 줄 「사이트 유형은 「관리자」 역할만 바꿀 수 있습니다」를 보인다. SPA 는 요청자가 최고 관리자인지 모른다 — `/api/me` 는 `can` 만 낸다(`MeController.java:111-112`, 확인). A-205 처럼 자기 GET 의 `can_manage` 로 가를 수도 없다 — 이 단계는 관리 GET 을 두지 않는다(A1-9). `can["theme.upload"]` 로 대신 가르지 않는다 — A-404 로 다른 역할에 줄 수 있다. 그래서 단추는 막지 않고, 최고 관리자가 아니면 서버의 403 고정 문구가 기존 `useSave` 알림(403 은 서버 `detail` — `useSave.tsx:29`, 확인)으로 보인다. 비활성으로 올리려면 서버가 표시 하나(예: 관리 GET 의 `can_change_type`)를 내야 한다.
- **대기**: 202 를 받으면 `role="status"` 「사이트를 다시 띄우고 있습니다」를 보인다. `/api/site` 를 1초마다 읽는다. 연결 실패·5xx 는 「아직」이다. `type` 이 요청한 값이 되면 `window.location.assign("/admin/settings")` 로 새로 읽는다 — 관리자 chunk·쿼리 캐시를 버리기 위해서다. 60초가 지나면 「오래 걸립니다. 그사이 다른 관리자가 유형을 바꿨을 수 있으니 새로 고쳐 지금 유형을 확인하세요. 계속 응답이 없으면 서버 로그를 확인하세요」와 「다시 시도」를 보인다(2.4 「겹친 전환」, `WaitingScreen` 의 시한·문구와 같다, `useHealthPoll.ts` 기본 60,000ms — 확인). 204 는 알림 「이미 그 유형입니다」다.
  - 결과(3-A1, 계획 해석 7 — Ruling 후보): `useSave` 의 성공 문구는 고정이고 `onSuccess` 는 `data` 만 받는다. 그래서 성공 알림은 「사이트 유형 바꾸기를 요청했습니다」 하나이고, 카드가 상태 코드를 `data` 로 실어 202 면 대기, 204 면 `["site"]` 를 다시 읽는다. 단추는 고른 값이 지금 유형과 같으면 꺼져 있어 204 는 낡은 화면에서만 난다. 시험 `SettingsPage.test` 「204_면_site_를_다시_읽는다」

### 5.2 공개 바닥글(`SiteFooter.tsx`)

- 지금은 사이트 이름 `<p>` 하나다(`SiteFooter.tsx:4-6`, 확인). 그 뒤에 `<dl className="site-business">` 를 두고 값이 있는 칸만 `<dt>`라벨 `<dd>`값으로 그린다. 순서는 `business.ts` 의 표다. 모든 칸이 비면 `<dl>` 이 없다. 유형과 무관하다.
- 값은 텍스트 노드로만 그린다. 이메일·전화도 링크로 만들지 않는다. `dangerouslySetInnerHTML` 을 쓰지 않는다.
- `useSite` 가 읽는 중이거나 실패면 `<dl>` 을 그리지 않는다(1-C4 바닥글 규칙과 같다).

### 5.3 관리자 셸과 A-509

- `ADMIN_SCREENS` 에 `{ path: "shop/categories", name: "카테고리", perm: "product.manage", menu: true, shop: true, element: <ShopScreen screen="categories" /> }` 를 더한다. `path`·`perm` 의 리터럴 형식을 넓힌다.
- `adminRoutes` 는 지금 모듈 상수 JSX 다(`AdminLayout.tsx:61-66`, 확인). 모드로 거르려면 **함수 `adminRoutes(shop: boolean)`** 로 바꾼다(B-2). 부품이 아니라 함수인 이유: `<Routes>` 의 자식은 `<Route>`·Fragment 여야 한다(react-router 8.5.1 동작은 구현 때 context7 로 확인). 부르는 곳은 `AdminGate.tsx:15` 와 `AdminLayout.test.tsx:20` 둘이다(확인).
- `AdminTree`(`AdminGate.tsx:12-19`, 확인)는 `useSite()` 를 읽어 `adminRoutes(site.data?.type === "shop")` 로 라우트를 거르고, `AdminLayout` 은 같은 값으로 메뉴를 거른다(`:79` 의 `can` 조건에 `!s.shop || shop` 을 더한다). site 를 읽는 동안에는 `["admin"]` 대기와 같이 아무것도 그리지 않는다. `site.type === "shop"` 일 때만 `shop: true` 항목의 라우트와 메뉴를 만든다. site 읽기에 실패하면 shop 이 아닌 것으로 본다. cms 에서 `/admin/shop/categories` 로 오면 다른 없는 하위 주소와 같은 「찾을 수 없습니다」이고 chunk 를 받지 않는다.
- `ShopScreen` = `lazy(() => import("./shop").catch(...LoadFailed))` 하나다. `features/admin/shop/index.tsx` 가 `{ categories: CategoriesPage }` 표에서 화면을 고른다. 이후 단계는 이 표와 `ADMIN_SCREENS` 에 행을 더한다. 화면마다 lazy 를 두지 않는다(CQ12 (나) 탈락 이유).
- **A-509** `features/admin/shop/CategoriesPage.tsx`: `MenusPage.tsx` 의 꼴을 따른다(확인 — `useSave`·`LoadError`·zod 폼). 목록은 들여쓴 트리다(부모 사슬로 깊이 계산). 만들기 폼은 이름·주소·상위(들여쓴 선택지, 「최상위」 기본)·순서다. 줄마다 「고치기」(이름·상위·순서 — 주소는 글자로만)와 「삭제」(`ConfirmButton`)를 둔다. 409·422 는 기존 알림·칸 오류로 보인다. 쿼리 키는 `["admin", "shop", "categories"]` 다(로그인·로그아웃이 `["admin"]` 을 지운다 — `AdminLayout.tsx:28`, 확인).
- **cms 에서 `product.manage` 가 보이는 곳**(R-17, 독립 검토 M-8): `/api/me` 의 `can` 은 `Permission.values()` 전부를 싣는다(`MeController.java:111-112`). A-403 의 권한 목록은 `permissions` 표를 읽는다(`RolesController.java:169`, 확인). 그래서 cms 에서도 `product.manage` 가 보이고 A-404 로 줄 수 있다. 그대로 둔다 — `can` 은 화면용이고, 그 키로 열리는 처리기가 cms 에 없다. 관리자 메뉴는 A1-14 가 모드로 거른다.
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
| 1.13 | 재인증 15분, 위험 작업에 요구 | 유형 전환이 TARGETS(첫 줄 `reauth.require`). 창은 기존 15분(`Reauth.java:18`, 확인). 창 안의 반복 전환은 최고 관리자만 할 수 있다(A1-8) |
| 2.1 | 관리자 처리기가 자기 권한을 확인, 기동 점검 | 카테고리 넷 `@AdminPermission(PRODUCT_MANAGE)`, 전환 `SETTINGS_UPDATE` + superuser. `GuardCheck` 기존 규칙 + `checkCommerce` |
| 2.5 | 대량 할당 — 고정 레코드 | `SettingsRequest`(`type` 없음 그대로), `Business`(열 칸), 카테고리 수정 레코드(`slug` 없음) |
| 2.7 | `{id}` 는 UUID, 형식 불량 404 | `@PathVariable UUID` + 기존 `ApiErrors`(`:54-76`, 확인) |
| 2.8 | 관리자 트리 IP 한도 | 새 경로 둘 다 `/api/admin/**`(`AdminRateLimitFilter.java:34-35`, 확인) |
| 3.4·3.5(React 판) | 출력 인코딩 | 바닥글·A-201·A-509 는 텍스트 노드만, `dangerouslySetInnerHTML` 0(P3A1-11) |
| 3.10 | 오류가 내부를 말하지 않는다 | RESTRICT 위반(실측 `23001`)·`23503` → 409 고정 문구, 모드 읽기 실패는 SQLState 만 |
| 4.1 | SQL 바인딩 | 모두 바인딩. 잠금 키·권한 키는 상수 |
| 4.8 | 본문 상한 | 1 MiB 그대로, 새 예외 없음(0.3) |
| 4.15 | A-201 저장이 작업 로그에 남고 칸을 검사 | 사업자 칸 200자·제어 문자, 바뀐 키 이름 |
| 6.6 | 로그에 DSN·비밀번호 없음 | 모드 읽기 실패 메시지(P3A1-5) |
| 7.1 | 요청당 고정 질의 | `/api/site` 질의 하나 그대로 |
| 7.3 | 목록 N+1 없음 | 카테고리 목록 질의 하나 |
| **새 행(원문에 없다)** | **FR-710 — 커머스 경로는 cms 에 없다** | 2.2 의 ①~④. 원문 86 9절 「새 종류가 생기면 행을 먼저 더한다」에 따라 이 저장소 대조표에 행을 더한다 |

닿지 않는 행: 5.x(돈이 없다), 4.13(A-209 는 3-D), 8.4·8.5(바깥 호출·비동기 처리가 없다).

**위협·위험**(독립 검토 반영)

| 위협·위험 | 처분 |
|---|---|
| operator(`settings.update` 보유)가 재인증 15분 창 안에서 전환을 거듭 보내 사이트를 거듭 끊는다 | 전환은 최고 관리자만(A1-8, R-16). operator 는 403 + `settings.denied` 한 행이고 재기동하지 않는다(P3A1-6). 최고 관리자의 반복은 받아들인다 — 사이트 주인이고 관리자 경로 IP 한도(2.8)가 걸린다 |
| **새 모드 기동 실패 = 사이트 정지**(R-3). 종료 1 뒤 다시 시작해도 같은 값을 읽어 같은 실패다. 관리 화면도 없다 | **복구는 DB 에서 SQL 로만** 한다(`site.type` 되돌림 → 재시작). 둑은 shop 기동 시험(8.3)이다. **최종 보고 항목** — 사용자가 「옛 유형으로 되돌려 띄우기」를 원하면 R-3 를 뒤집는다 |
| 기동 점검이 필터·스케줄러·CSRF 제외를 보지 않는다(2.3) | 커머스 코드는 패키지째(A1-1), 코어 → 커머스 import 는 `Launcher` 하나(A1-4 ②) |

---

## 8. 시험 계획

### 8.1 완료 기준

**게이팅·전환**

- **P3A1-1** (구조, 2.2 ①) cms 컨텍스트에는 `dev.ondolithj.commerce` 의 `HandlerMethod`·빈 정의가 0 이고, shop 컨텍스트에는 `CommerceModule` 빈과 카테고리 처리기 넷이 있다.
  - 결과(3-A1): `GatingTest` 「P3A1_1_cms_에는_커머스_처리기와_빈이_없고_shop_에는_CommerceModule_이_있다」(shop 처리기 ≥ 4 는 Task 2)
- **P3A1-2** (HTTP, 2.2 ②) cms 에서 익명 GET `/api/admin/shop/categories` 는 404 이고 몸이 지어낸 경로의 404 와 경로 치환 뒤 같다(2.2). superuser 의 GET 과 토큰을 실은 POST 도 404 다. shop 에서는 같은 요청이 401 / 200 / 201 이다.
  - 결과(3-A1): `GatingTest` 「P3A1_2_cms_에서는_익명_관리자_GET_과_토큰을_실은_POST_모두_404_이고_몸은_경로_치환_뒤_지어낸_경로와_같다」·「P3A1_2_shop_에서는_익명_401_superuser_GET_200_POST_201」
- **P3A1-3** (누설, 2.2 ③④)
  - 소스: `commerce` 소스에 `site.type`·`SiteMode` 가 없다. `commerce` 밖 main 소스에서 `import dev.ondolithj.commerce` 가 있는 파일은 `Launcher.java` 하나다.
  - 기동: 운영 기동에 `--spring.main.sources=fixture.guard.ShopOutsideConfig`(패키지 밖 `/api/shop/probe` 처리기 + 허용 빈)를 더하면 기동이 멈추고, 스택에 커머스 경로 문구와 `ShopOutside#probe` 가 있다.
  - 단위: `GuardCheck.checkCommerce` 는 「패키지 밖의 `/api/shop/x`·`/api/admin/shop/x`」와 「패키지 안의 `/api/x`」를 각각 문제로 낸다. 접두만 닮은 `/api/shopping` 은 문제가 아니다.
  - 결과(3-A1): `GatingTest` 「P3A1_3_commerce_소스에는_유형_검사가_없다」·「P3A1_3_코어에서_commerce_를_import_하는_파일은_Launcher_하나다」, `GuardCheckTest` 「패키지_밖의_커머스_경로_처리기를_더하면_운영_기동이_멈춘다」·「checkCommerce_는_패키지_밖의_커머스_경로를_문제로_낸다」·「checkCommerce_는_패키지_안의_비커머스_경로를_문제로_낸다」·「checkCommerce_는_접두만_닮은_경로를_문제로_보지_않는다」
- **P3A1-4** (모드 읽기) `SiteMode.read` 의 결과: 표 없음 → CMS, 행 없음 → CMS, `'SHOP'`·`'shop '`·`''` → CMS, `'shop'` → SHOP. 설치에서 shop 을 고르면 첫 운영 컨텍스트가 shop 이다(`SwitchTest` 「설치_뒤_…」 꼴).
  - 결과(3-A1): `SiteModeTest` 「P3A1_4_표가_없으면_CMS_이고_행이_없어도_CMS」·「P3A1_4_shop_만_SHOP_이고_대소문자_공백_빈_값은_CMS」, `SwitchTest` 「P3A1_4_설치에서_shop_을_고르면_첫_운영_컨텍스트가_shop_이다」
- **P3A1-5** (기동 실패) 모드 읽기의 연결이 실패하면 운영 컨텍스트를 띄우지 않는다. 출력에 설정 파일의 DB 비밀번호·JDBC 주소 문자열이 없다.
  - 결과(3-A1): `LauncherTest` 「P3A1_5_모드_읽기의_연결이_실패하면_운영_컨텍스트를_띄우지_않고_출력에_DB_비밀번호와_JDBC_주소가_없다」
- **P3A1-6** (전환, `SwitchTest`, 루프백 고정 포트) cms 에서 superuser 가 재인증한 뒤 `POST /api/admin/site-type {type:"shop"}` → 202 다. 같은 포트에 새 컨텍스트가 뜨고, 같은 세션 쿠키로 보낸 다음 GET `/api/admin/shop/categories` 가 200 이다. `/api/site.type` 은 `shop` 이다. 거꾸로 cms 로 바꾸면 404 이고 카테고리 행은 남는다. 같은 유형 요청은 204 이고 재기동·작업 로그가 없다. 재인증 창 밖은 403(재인증 `type`)이고 DB·컨텍스트가 그대로다. **operator(`settings.update` 보유)는 재인증 창이 열려 있어도 403 고정 문구이고, `settings.denied` 한 행(요약 `site.type superuser_only`)이 남으며 `site.type`·컨텍스트가 그대로이고 재기동이 없다**(R-16). `type:"x"` 는 422 다. 작업 로그에 `settings.update` `site.type=shop` 한 행이 남는다.
  - 결과(3-A1): `SwitchTest` 「P3A1_6_유형을_바꾸면_같은_포트에_새_컨텍스트가_뜨고_세션과_카테고리가_남는다」, `SiteTypeApiTest` 「P3A1_6_재인증_창_밖은_403_이고_DB_와_컨텍스트가_그대로다」·「P3A1_6_operator_는_창이_열려도_403_이고_settings_denied_한_행이며_재기동이_없다」·「P3A1_6_같은_유형은_204_이고_작업_로그와_재기동이_없다」·「P3A1_6_type_이_cms_shop_밖이면_422」, `ReauthTargetsTest` 「대상은_창이_닫히면_재인증_403_이고_DB_가_그대로다」(TARGETS 에 `POST /api/admin/site-type`)
- **P3A1-7** `/api/site.type` 은 뜬 모드다. SQL 로 `site.type` 만 바꾸고 재기동하지 않으면 그대로다.
  - 결과(3-A1): `SiteTypeApiTest` 「P3A1_7_api_site_type_은_뜬_모드이고_SQL_로_바꿔도_그대로다」
- **P3A1-8** (한 번만) `Restart` 를 두 번 부르면 둘째는 거짓이고 닫기·띄우기는 한 번이다. 시험은 전환 동작을 가짜로 넘겨 센다(단위 시험).
  - 결과(3-A1): `RestartTest` 「P3A1_8_두_번_불러도_동작은_한_번이고_둘째는_거짓이며_비데몬_스레드다」
- **P3A1-9** (INFO 한 줄, `LauncherTest` — V20·`PRODUCT_MANAGE` 와 같은 9절 A-2 에서 Green, A1-5) cms 기동: 「어느 API 도 쓰지 않는 권한」 WARN 이 0 이고, INFO 한 줄에 `product.manage` 가 있다. shop 기동: WARN 0, 그 INFO 줄 없음.
  - 결과(3-A1): `LauncherTest` 「P3A1_9_cms_기동은_미사용_권한_WARN_이_없고_INFO_한_줄에_product_manage」·「P3A1_9_shop_기동은_WARN_도_INFO_줄도_없다」

**사업자 정보**

- **P3A1-10** `POST /api/admin/settings` 의 `business` 를 검사한다.
  - 저장·지우기(`""`)·빠짐(그대로)이 각각 동작하고, `/api/site.business` 에 반영된다.
  - 201자와 글자 사이의 제어 문자(`a\u0000b`·`a\nb`)는 422 `errors["business.reg_no"]` 꼴이고 아무 키도 저장되지 않는다. 200자는 저장된다.
  - 정규화(3절 차례): 앞뒤 NBSP·공백은 뗀다. 영폭 문자·제어 문자만(`\u200B`·`\u0000`·`" \u00A0 "`)이면 `""` 로 저장된다. 글자와 섞인 영폭 문자(`a\u200Bb`)는 그대로 저장된다(R-18).
  - 작업 로그 요약은 바뀐 키 이름뿐이고, 행 어디에도 값이 없다.
  - 같은 값을 다시 보내면 행이 없다.
  - 결과(3-A1): `SettingsApiTest` 「P3A1_10_사업자_칸을_저장하고_지우고_빠지면_그대로이며_api_site_에_나온다」·「P3A1_10_201자와_글자_사이_제어_문자는_422_이고_아무_키도_저장되지_않는다」·「P3A1_10_보이지_않는_문자만이면_지움이고_섞인_영폭_문자는_그대로다」·「P3A1_10_작업_로그_요약은_바뀐_키_이름뿐이고_값이_없으며_같은_값은_행이_없다」, `SiteNameTest` 「선택_칸은_보이지_않는_문자만이면_빈_값이고_섞인_제어_문자와_200자_초과는_오류」
- **P3A1-11** (컴포넌트) 바닥글은 값이 있는 칸만 원문 순서로 그린다. 값 `<img src=x onerror=alert(1)>` 는 글자다. 모두 비면 `<dl>` 이 없다. 유형이 cms 여도 그린다.
  - 결과(3-A1): `SiteFooter.test` 「P3A1_11_값이_있는_칸만_원문_순서로_글자로_그리고_모두_비면_dl_이_없다」, `PublicShell.test` 「P3A1_11_유형이_cms_여도_사업자_줄을_그리고_site_실패면_그리지_않는다」(`dd` 를 `dangerouslySetInnerHTML` 로 바꾸는 변이에 첫 시험과 html-sinks 가 Red)
- **P3A1-12** (컴포넌트) A-201 경고를 본다.
  - shop 이고 상호·대표자명이 비면 경고 글자에 그 둘의 라벨이 있다.
  - 팩스·업무시간만 비면 경고가 없다.
  - cms 면 경고가 없다.
  - 결과(3-A1): `SettingsPage.test` 「P3A1_12_shop_이고_상호_대표자명이_비면_두_라벨이_든_경고」·「P3A1_12_팩스_업무시간만_비면_경고가_없다」·「P3A1_12_cms_면_경고가_없다」

**카테고리**

- **P3A1-13** 칸 검사: 이름 빈 값·101자 422, 슬러그 대문자·`-a`·101자·예약어(`admin`·`shop`) 422, 순서 `1.5`·int 밖 422, 없는 상위 422, 수정 본문의 `slug` 는 무시(DB 그대로), 없는 id·UUID 아닌 경로 404, 같은 슬러그는 409. 동시 생성 둘은 하나만 201 이고 나머지는 409 이며 남는 행이 없다.
  - 결과(3-A1): `CategoriesApiTest` 「P3A1_13_칸_검사는_422_이고_행이_없다」·「P3A1_13_수정_본문의_slug_는_읽지_않는다」·「P3A1_13_같은_슬러그는_409_이고_동시에_만들면_하나만_201」·「P3A1_13_없는_id_와_UUID_가_아닌_경로는_404」
- **P3A1-14** (권한) 익명 401, `product.manage` 없는 editor 403, 시드 operator 200·201, superuser 200. 성공마다 `category.*` 한 행(요약은 슬러그)이 남고 거절은 행이 없다.
  - 결과(3-A1): `CategoriesApiTest` 「P3A1_14_익명_401_editor_403_operator_와_superuser_는_된다」·「P3A1_14_성공마다_category_한_행이고_요약은_슬러그_거절은_행이_없다」
- **P3A1-15** (트리) 다음을 422 로 거부한다.
  - 자기 자신·자손을 상위로(순환)
  - 뿌리부터 10단계 사슬은 만들어지고 11번째는 422
  - 높이 3 인 서브트리를 깊이 8 아래로 옮김
  
  동시 `A→B`·`B→A` 는 하나만 204 이고 순환이 생기지 않는다. `MenusApiTest` 「동시에_A_를_B_아래로_B_를_A_아래로_보내면_하나만_204_이고_순환이_없다」(754행, 확인)의 꼴을 따른다 — 원시 연결이 잠금을 쥔 동안 HTTP 둘을 보내고, `pg_locks` 로 둘이 기다리는 것을 본 뒤 놓는다. `Tree.parentError` 의 표 시험(순환·깊이·DB 에 이미 있는 고리에서 멈춤)이 메뉴 문구와 무관하게 돈다.
  - 결과(3-A1): `CategoriesApiTest` 「P3A1_15_자기_자신과_자손을_상위로_하면_422」·「P3A1_15_십_단계_사슬은_201_열한_번째는_422」·「P3A1_15_높이_3_서브트리를_깊이_8_아래로_옮기면_422」·「P3A1_15_동시에_A_를_B_아래로_B_를_A_아래로_보내면_하나만_204_이고_순환이_없다」, `TreeTest` 「자기_자신과_자손을_상위로_하면_CYCLE」·「뿌리부터_10단계는_null_이고_11단계는_DEPTH」·「높이_3_서브트리를_깊이_8_아래로_옮기면_DEPTH」·「DB_에_이미_있는_고리에서_멈추고_무관한_항목은_문제없다」, `MenusApiTest` 무수정 통과
- **P3A1-16** (삭제) 하위가 있으면 409 이고 두 행이 그대로다. 잎은 204 다. 없는 id 는 404 다.
  - 결과(3-A1): `CategoriesApiTest` 「P3A1_16_하위가_있으면_409_이고_두_행이_그대로_잎은_204_없는_id_는_404」(RESTRICT 위반 SQLState 실측 `23001`)
- **P3A1-17** (목록) 한 번의 GET 이 질의 하나이고 행 수와 무관하다. 정렬은 `sort_order, created_at, id` 다.
  - 결과(3-A1): `CategoriesApiTest` 「P3A1_17_목록은_질의_하나이고_sort_order_created_at_id_순이며_평면이다」

**관리자 셸·묶음**

- **P3A1-18** (컴포넌트) `product.manage` 를 가진 사용자의 메뉴를 본다.
  - `type: "cms"` 이면 「카테고리」 메뉴가 없고 `/admin/shop/categories` 가 「찾을 수 없습니다」다. `ShopScreen` 모듈을 import 하지 않는다(가짜 모듈로 호출 수 0).
  - `type: "shop"` 이면 메뉴가 있고 화면이 뜬다.
  - 결과(3-A1): `AdminGate.test` 「P3A1_18_cms_면_카테고리_라우트가_없고_shop_모듈을_불러오지_않는다」·「P3A1_18_shop_이면_카테고리_화면이_뜬다」, `AdminLayout.test` 「shop_이고_product_manage_면_카테고리_메뉴가_테마_뒤에_있다」(cms 면 같은 권한에도 메뉴가 없음까지). cms 두 시험은 처음부터 Green 이라 라우트 거르기를 빼 Red 를 봤다
- **P3A1-19** (빌드 출력 확인) `npm run build` 에 관리자 커머스 chunk 가 따로 있고 `AdminGate` chunk 에 `CategoriesPage` 표지 문자열이 없다. 묶음 크기 표(`index`·`AdminGate`·새 chunk)를 결과에 적는다.
  - 결과(3-A1): `npm run build` — 커머스 표지(`api/admin/shop/categories`·「카테고리 목록」·「카테고리를 지울까요」)는 `shop-*.js`(5.55 kB, gzip 2.46 kB) 하나에만 있고 진입 `index-*.js`(317.93 kB)·`AdminGate-*.js`(97.00 kB)에는 없다(grep 0). 「larger than 500 kB」 0줄. `index` 가 2-G 보다 작은 것은 `useSave` 가 새 공용 chunk(2.85 kB)로 떨어졌기 때문이다 — 공개 첫 적재는 +1.08 kB(결정 문서 「Phase 3-A1 구현 결과」 묶음 크기 표)
- **P3A1-20** (E2E 하나, `e2e/shop-gating.spec.ts`) 다음 흐름을 실제 jar 로 돈다. 320px 에서 가로 스크롤이 없다.
  1. 설치한 cms 사이트에서 관리자가 A-201 에 상호를 넣으면 공개 바닥글에 보인다.
  2. 유형을 쇼핑몰로 바꾼다(재인증 비밀번호 → 대기 → 새로 읽음).
  3. 「카테고리」 메뉴가 생긴다. 부모·자식 카테고리를 만든다. 사업자 경고가 보인다.
  4. 다시 일반으로 바꾸면 메뉴가 사라진다.
  - 결과(3-A1): `e2e/shop-gating.spec.ts` 「cms 사이트에는 카테고리 메뉴가 없고, 상호를 넣으면 바닥글에 보이며, 쇼핑몰로 바꾸면 카테고리를 만들 수 있고, 다시 일반으로 바꾸면 메뉴가 사라지며, 320px 에서 가로 스크롤이 없다」. 2 의 「재인증 비밀번호」는 계획 해석 14 로 읽었다 — 로그인이 재인증 시각을 찍어(`LoginController` 의 `reauth.stamp`, 확인) 전환이 비밀번호를 묻지 않는다. 재인증 대화 흐름은 `SettingsPage.test` 「재인증_403_이면_비밀번호를_묻고_다시_보낸다」가 본다. 대기 뒤 새로 읽음은 앞 문서의 `window` 값이 사라진 것으로 본다. 메뉴 거르기 `(!s.shop || shop)` 를 빼면(`|| true`) 첫 단언(메뉴에 「카테고리」 0개)이 Red

### 8.2 변이 시험 — 보안 논리만

다음 열 가지는 고친 뒤 해당 시험이 Red 인지 실제로 돌려 본다(V7~V10 은 독립 검토에서 더했다). 그 밖(트리 순환·깊이·잠금, 사업자 칸 검사, 경고)은 일반 시험만 두고 변이를 돌리지 않는다.

| # | 변이 | Red 가 나야 할 시험 |
|---|---|---|
| V1 | `RunningApplication` 의 `commerce` 제외 필터를 뺀다 | P3A1-1·2(cms 에 처리기가 생긴다) |
| V2 | `Launcher` 가 모드와 무관하게 `CommerceModule` 을 더한다 | P3A1-1·2 |
| V3 | `SiteMode.read` 가 모르는 값(또는 표 없음)을 SHOP 으로 읽는다 | P3A1-4 |
| V4 | `GuardCheck.checkCommerce` 호출을 뺀다 | P3A1-3 기동 시험(`ShopOutsideConfig` 운영 기동이 뜬다). 단위 시험은 `checkCommerce` 를 직접 불러 이 변이를 보지 못한다 |
| V5 | `site-type` 처리기의 `reauth.require` 줄을 뺀다 | P3A1-6·`ReauthTargetsTest` |
| V6 | 카테고리 처리기의 `@AdminPermission(PRODUCT_MANAGE)` 를 `@RequiresPermission(ADMIN_ACCESS)` 로 | P3A1-14(editor 403 자리 200) |
| V7 | 모드 읽기 실패 예외 문구에 JDBC 주소(`config.dbUrl()`)를 싣는다 | P3A1-5 |
| V8 | `checkCommerce` 의 앞 방향(패키지 밖 커머스 경로) 조건을 뺀다 | P3A1-3 단위(패키지 밖 `/api/shop/x`)·기동 |
| V9 | `checkCommerce` 의 뒤 방향(패키지 안 비커머스 경로) 조건을 뺀다 | P3A1-3 단위(패키지 안 `/api/x`) |
| V10 | `site-type` 처리기의 `actor.superuser()` 판정을 뺀다 | P3A1-6 operator 칸(403 자리 202) |

### 8.3 바뀌는 기존 시험(스펙 변경 — 단언 완화가 아니다)

- `MigrationTest`: 판 목록 `containsExactly("1", …, "19")`(77행) → `"20"` 까지, 마지막 판 `isEqualTo("19")`(274행) → `"20"`, 권한 수 `containsExactly("28")`(146·215·243·255·301·333·413행) → `"29"`. editor 권한 수 `hasSize(13)`(150행)은 그대로다(`product.manage` 는 operator 만).
- `admin/SystemApiTest`: 판 목록 `containsExactly("1", …, "19")`(61행, 확인) → `"20"` 까지(독립 검토 뒤 더함 — 2-G 도 마이그레이션마다 고쳤다).
- `MeTest`: `can` 키 수 `hasSize(28)`(88·91행) → 29, 「can_의_키가_권한_열이다」(156행)에 `product.manage`.
- `LauncherTest` 「미사용_권한_WARN_은_정해진_집합이다」(62행): cms·shop 두 기동으로 나누고 INFO 줄을 단언한다(P3A1-9).
- `SiteThemeApiTest` 칸 목록(116행): `business` 가 더해진다.
- `ReauthTargetsTest`: fixture 를 shop 으로 띄우고(A1-15) TARGETS·NOT_TARGETS 행을 더한다(6절).
- `OpenApiFileTest`: 운영 컨텍스트를 shop 으로 띄운다(A1-15). shop 의 경로는 cms 의 상위집합이라, 커밋된 `src/front/openapi.json` 에 커머스 경로가 생긴다.
- `MenusApiTest`: **바뀌지 않는다** — `parentError` 이동이 동작을 바꾸지 않았다는 증거다.
- `SettingsApiTest` 「본문의_다른_칸은_읽지_않는다」(230~236행): **바뀌지 않는다** — `type:"shop"` 을 보내도 `cms` 다.
- `OplogPage.test`: 이름표 셋.
- `AdminLayout.test`: `{adminRoutes}`(20행) → `{adminRoutes(false)}`(5.3 함수화). 가짜 API 는 모르는 경로에 `/api/me` 몸을 200 으로 준다(9-16행, 확인) — `/api/site` 의 `type` 이 없어 shop 이 아니다. 메뉴 시험들은 `/api/site` 가 shop 이 아니면 지금 단언 그대로 지나야 한다. 「권한이 모두 true 면 메뉴는 아홉」(155행, 확인)도 그 하나다. shop 고정 데이터로 「카테고리」 메뉴 시험을 더한다(P3A1-18).

---

## 9. Task 나누기 — 구현 묶음 둘

PR 하나(`feat/phase3a1-shop-gating`, V20)다. 묶음마다 TDD 로 돌고, 묶음 A 가 끝나면 백엔드 시험이 서고 묶음 B 가 화면을 붙인다.

- **P3A1-9 를 A-1 에서 A-2 로 옮겼다**(독립 검토 I-2). A-1 에서 enum 에 `PRODUCT_MANAGE` 만 두면 `checkDb` 가 「코드에만 있는 권한」으로 기동을 멈춘다(`GuardCheck.java:215-220`). 반대로 V20 의 권한 시드를 A-1 로 당기면 V20 을 둘로 쪼개야 하고 3-A2 의 V21 과 번호가 부딪친다. 시험과 그 코드(INFO 접기·`Permission.shop`)를 V20 과 같은 Task 로 옮기는 쪽이 파일·번호를 건드리지 않아 더 단순하다.

**묶음 A — 백엔드(게이팅·전환·사업자·카테고리)**

| Task | 내용 | 먼저 실패시킬 시험 |
|---|---|---|
| A-1 | 다음을 만든다. `SiteMode`(읽기), `Launcher`(소스 선택·`siteMode`·`Restart` 빈), `RunningApplication` 제외 필터, 빈 `CommerceModule`, `GuardCheck.checkCommerce`, 소스 검사 둘(A1-4), fixture 의 shop 기동 길(A1-15) | P3A1-1(빈 모듈로 `CommerceModule` 빈 유무)·3·4·5·8 |
| A-2 | V20, `Permission.shop` 칸·`PRODUCT_MANAGE`·INFO 접기(A1-5), `shared/Tree`(메뉴에서 옮김), `commerce/catalog/CategoriesController`, 작업 로그 동작 셋, `ReauthTargetsTest` shop 기동·NOT_TARGETS | P3A1-2·9·13~17, 이어 `MenusApiTest` 무수정 통과 |
| A-3 | `POST /api/admin/site-type`(superuser 판정 포함), `SiteController` 의 `type`(뜬 모드)·`business`, `SettingsController` 의 `business` 와 `SiteName.optionalError`, `ponytail:` 주석 정정, `OpenApiFileTest` shop 기동, `openapi.json` 다시 생성 | P3A1-6·7·10, TARGETS |
| A-4 | 변이 V1~V6, 기존 시험 갱신 확인(8.3), `mise run test` 전체 | — |

**묶음 B — 프런트·E2E·문서**

| Task | 내용 | 먼저 실패시킬 시험 |
|---|---|---|
| B-1 | 다음을 만든다. `shared/lib/business.ts`, `SiteFooter` 사업자 줄, `SettingsPage` 사업자 절·경고·「사이트 유형」 카드·대기 | P3A1-11·12, 유형 카드 컴포넌트 시험(202 → `type` 바뀔 때까지 폴링 → 새로 읽기, 204 알림, 재인증 흐름) |
| B-2 | `ADMIN_SCREENS` 의 `shop` 칸, `adminRoutes` 를 함수 `adminRoutes(shop)` 로(5.3), `AdminGate` 게이트, `ShopScreen` lazy, `CategoriesPage`, `OplogPage` 이름표 | P3A1-18, A-509 컴포넌트 시험(트리 들여쓰기·만들기·고치기·삭제·409·422) |
| B-3 | E2E `shop-gating.spec.ts`, 빌드 출력 확인(P3A1-19), 문서(`docs/decisions.md` 「Phase 3-A1 구현 결과」, 부록 A FR-710·FR-711·FR-615 행, 부록 B A-201·A-509 행) | P3A1-20 |

---

## 10. 이후 단계가 기대는 것 — 이 단계가 어디까지 만드는가

| 뼈대 | 3-A1 이 만든 것 | 다음 단계가 더할 것 |
|---|---|---|
| 커머스 패키지 | `dev.ondolithj.commerce`·`CommerceModule`·`catalog` 하위 패키지 | 각 단계가 하위 패키지(`cart`·`order`·`payment`·…)에 클래스를 둔다. 조건 표시를 붙이지 않는다 |
| 경로 이름 공간 | `/api/shop/**`·`/api/admin/shop/**` ⇔ 패키지(기동 점검) | **P-905 웹훅 경로는 3-E 가 정한다**(최종 보고 항목). 두 제약이 맞선다. ① 이 단계의 규칙: `/api/shop/**` 처리기는 `commerce` 패키지에만 있고 그 패키지는 shop 에서만 뜬다. ② 개요: 「cms + 주문 있음」 모드도 남은 주문의 환불·입금 웹훅을 받아야 한다(개요 86행 P-905, CQ4). 웹훅을 `/api/shop/…` 에 두면 ②에서 받지 못한다. 3-E 는 개요의 `/api/webhooks/payment/{pg}` 를 3-F 의 둘째 등록 단위에 두는 길과, 경로 규칙에 예외를 두는 길 가운데 고른다. CSRF 제외는 어느 쪽이든 그 정확한 경로 하나다 |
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
| 개요 1.2 P-905 `/api/webhooks/payment/{pg}` | 바꾸지 않는다 — 3-E 가 정한다(10절, 최종 보고 항목) | A1-3 경로 ⇔ 패키지와 「cms + 주문 있음」의 웹훅 수신이 맞선다(독립 검토 M-11) |
| 개요 CQ5 (가) 「모드 속성을 넘기고 커머스 빈은 그 속성의 조건 애너테이션(`@ConditionalOnProperty` 꼴)으로만 생긴다」(개요 405행) | 모드는 속성이 아니라 소스 선택이다. 모드가 shop 일 때만 `Launcher` 가 `CommerceModule` 을 소스로 더하고, 커머스 클래스에는 조건 표시가 없다(A1-1) | 기본 속성은 `--` 인자가 덮어 DB 와 라우트가 갈릴 수 있다(`Launcher.java:91-101`). 클래스마다 표시를 달면 빠뜨리는 길이 생긴다. 「컨텍스트 재기동·모드 선읽기」라는 CQ5 (가)의 뼈대는 그대로다(R-15, 독립 검토 I-4) |
| 원문 15 4.4 INFO 「등록하지 않은 화면·권한」 | 「API·권한」 — 서버는 화면 목록을 모른다(SPA) | D-1 (가) |

---

## 12. 승인 전 해석 목록(Ruling 후보)

| # | 해석 | 이유 | 바꾸면 |
|---|---|---|---|
| R-1 | 공개 쇼핑몰 빈 셸(`/shop/**` lazy 트리)을 3-A1 에서 만들지 않고 3-B 로 넘긴다 | 그릴 화면이 없다. 빈 셸은 쓰는 곳 없는 뼈대다 | 3-A1 에 lazy 트리 하나·라우트 하나·표지 E2E 가 더해진다 |
| R-2 | 모드는 `cms`·`shop` 둘이고, 「cms + 주문 있음」은 3-C(읽기)·3-F(남는 화면)가 더한다 | `orders` 표가 3-C 에 생긴다. 셋째 모드에 담을 화면이 3-F 에 생긴다 | 쓰는 곳 없는 모드 값과 시험이 생긴다 |
| R-3 | 새 모드로 뜨지 못하면 종료 1(옛 유형으로 되돌려 띄우지 않는다). 복구는 관리 화면 없이 SQL 로만 한다(7절 위험) | 설치 → 운영 전환과 같은 처리다. 되돌려 띄우면 DB 와 라우트가 갈린다. 둑은 shop 기동 시험이다 | 되돌리려면 DB 값 복원 + 재기동 갈래가 생긴다 |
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
| R-15 | 커머스 등록은 모드 속성 + 조건 애너테이션이 아니라 패키지째 소스 추가다(개요 CQ5 (가) 문언과 다르다) | A1-1, 11절. `--` 인자가 기본 속성을 덮는다. 조건 표시는 빠뜨릴 수 있다 | 속성으로 하면 커머스 클래스마다 조건 표시와 그 누락 점검이 생기고, 인자로 DB 와 라우트가 갈릴 수 있다 |
| R-16 | 사이트 유형 전환은 최고 관리자(superuser)만 한다. operator 는 `settings.update` 가 있어도 403(`settings.denied`). 화면은 안내 한 줄 + 서버 403 문구이고 단추를 막지 않는다 | 독립 검토 I-3: 재인증 15분 창 안의 반복 전환이 사이트를 거듭 끊는다. 판정은 A-205 메일 저장과 같은 꼴(A1-8). SPA 에 superuser 표시가 없다(5.1) | `settings.update` 로 되돌리면 V10 과 operator 시험이 빠진다. 단추를 막으려면 서버가 표시 칸 하나를 낸다 |
| R-17 | cms 에서도 `product.manage` 가 `/api/me` 의 `can`·A-403 권한 목록에 보이고 A-404 로 줄 수 있다. 그대로 둔다 | `can` 은 화면용이고 cms 에는 그 키로 열리는 처리기가 없다. 메뉴는 모드로 거른다(A1-14) | 모드별로 숨기려면 `/api/me`·A-403 이 모드를 읽어야 한다(FR-720 과 함께 Phase 6 후보) |
| R-18 | 사업자 칸은 글자와 섞인 `\p{Cf}`(영폭·방향 제어)를 막지 않고 그대로 저장한다. 보이지 않는 문자만이면 `""` | 사이트 이름과 같은 규칙(3절). 값은 관리자가 넣고 텍스트 노드로만 그린다 | 막으려면 `optionalError` 에 `\p{Cf}` 422 한 줄과 시험 값 하나 |

**최종 보고 항목**(주 세션이 사용자에게 올린다): R-3(새 모드 기동 실패 시 SQL 로만 복구), R-15(CQ5 장치 변경), R-16(전환은 최고 관리자만), R-17(cms 의 `product.manage` 노출), P-905 웹훅 경로를 3-E 로 넘김(10절 — 경로 규칙과 「cms + 주문 있음」 수신이 맞선다).

---

## 13. 확인 못 한 것·구현 때 확인

- **Spring 동작(추정 — 시험이 증명한다)**: ① `@ComponentScan` 의 제외 필터는 `SpringApplicationBuilder` 에 소스로 넘긴 클래스에 걸리지 않는다. ② 그 클래스의 `@ComponentScan("dev.ondolithj.commerce")` 는 바깥 스캔의 필터와 무관하게 돈다. P3A1-1 이 두 모드에서 이것을 단언한다. 판·API 는 구현 때 context7 로 확인한다(CLAUDE.md).
  - 결과(3-A1): ①② 모두 사실이다 — cms 컨텍스트의 커머스 처리기·빈 0·0, shop 컨텍스트에 `CommerceModule` 빈(Task 1), shop 의 커머스 처리기 ≥ 4(Task 2). `GatingTest` 「P3A1_1_…」
- **graceful 종료가 진행 중 요청과 둘째 전환의 커밋을 기다리는지**: 기본값(`graceful`·30초)은 jar 메타데이터로 확인했다. 실제 순서는 P3A1-6 이 보지만, 두 전환이 겹치는 경우의 시험은 결정적으로 만들기 어렵다. P3A1-8(한 번만)과 「새 컨텍스트가 DB 를 다시 읽는다」로 나눠 본다.
- **RESTRICT 위반의 SQLState**: PostgreSQL 18 이 `ON DELETE RESTRICT` 위반에 `23503`·`23001` 가운데 무엇을 내는지 미확인이다. 둘 다 409 로 받고, P3A1-16 이 실제 값을 드러낸다.
  - 결과(3-A1): `23001`(restrict_violation)이다. `CategoriesApiTest` 가 원시 DELETE 의 SQLState 를 `23001` 로 고정한다. 코드는 둘 다 409 그대로다
- **404 몸 비교**: Boot 의 없는 경로 Problem Details 가 `detail` 에 경로를 싣는지, 싣는다면 앞 `/` 가 있는지는 미확인이다(`instance` 는 경로를 싣는다고 추정). 두 꼴을 모두 덮도록 경로 꼬리를 치환한 뒤 견준다(2.2). 치환 뒤에도 다르면 단언을 줄이지 않고 보고한다(P3A1-2).
  - 결과(3-A1): `detail` 은 「No static resource api/admin/shop/categories.」(앞 `/` 없음), `instance` 는 「/api/admin/shop/categories」다. 경로 꼬리를 치환하면 지어낸 경로의 몸과 같은 바이트다(POST 도 404)
- **프런트**: `useSave` 는 `response.ok` 로 성공을 가른다(`useSave.tsx:90`, 확인). 그래서 202 도 성공 갈래다. 본문 없는 202 를 `data` 로 읽을 때의 동작은 미확인이다. 「사이트 유형」 카드는 성공 뒤 `response.status` 로 202·204 를 가른다. E2E 하네스가 고정 포트 8080 에서 같은 jar 의 재기동을 견디는지도 미확인이다(설치 전환 E2E `install.spec.ts` 가 같은 길을 이미 지난다고 추정).
  - 결과(3-A1): openapi-fetch 0.17.0 은 204 이거나 `Content-Length: 0`(서버가 202 에 둔다)이면 `{ data: undefined, response }` 를 돌려주고, 길이 헤더가 없어도 빈 `text()` 라 `undefined` 다(`dist/index.mjs:179-190`, 확인). 어느 쪽이든 `useSave` 의 `response.ok` 갈래다. 고정 포트 8080 의 재기동은 `e2e/shop-gating.spec.ts` 가 두 번(cms → shop → cms) 지나며 통과했다 — 재기동 동안 미리보기 프록시의 연결 거부는 대기 화면이 「아직」으로 받는다
- **재기동 시간·옛 컨텍스트 메모리 회수**: 재지 않았다. Phase 3 끝 측정 후보(개요 6절)다.
- 원문 86 에 FR-710 행이 없다는 것은 이 작업에서 낱말 검색으로만 확인했다(`FR-710`·`사이트 유형`·`게이팅` 0건).

---

## 독립 검토 반영(2026-12-10)

검토 원문: Critical 0, Important 4, Minor 8, 별도 의견 1. 항목마다 `파일:줄` 을 다시 읽고 고쳤다.

| 검토 | 확인한 사실 | 처분 |
|---|---|---|
| I-1 V4 가 Red 를 못 냄 | P3A1-3 은 `checkCommerce` 를 직접 부르는 단위 시험뿐이었다 | 기동 시험 하나(`--spring.main.sources=fixture.guard.ShopOutsideConfig`, 허용 빈 포함)를 2.2 ④·P3A1-3 에 더하고 V4 를 거기에 걸었다 |
| I-2 P3A1-9 가 A-1 에서 Green 불가 | `checkDb` 가 코드에만 있는 키로 기동을 멈춘다(`GuardCheck.java:215-220`) | P3A1-9·INFO 접기·`Permission.shop` 을 V20 과 같은 A-2 로 옮겼다(9절 — V20 쪼개기보다 단순) |
| I-3 operator 의 반복 전환 | operator 가 `settings.update` 를 갖고(`V3__admin_shell.sql:59-61`) 창은 15분(`Reauth.java:18`) | 전환은 최고 관리자만(A1-8·2.4·5.1·7절·P3A1-6·V10, R-16) |
| I-4 개요 CQ5 (가)와 장치가 다름 | 개요 405행 「조건 애너테이션」 대 A1-1 「패키지째 소스」 | 0.4·11절 행, R-15 |
| M-5 404 몸에 경로 | 없는 경로 몸은 Boot 기본 Problem Details(`application.properties:4`) | 경로 꼬리 치환 뒤 비교(2.2·P3A1-2·13절) |
| M-6 겹친 전환의 대기 60초 | A1-6 「마지막 커밋」으로 B 의 값으로 뜬다 | 시한 문구에 그 경우를 적고 알려진 한계로(2.4·5.1) |
| M-7 점검 밖의 층 | 점검은 처리기 매핑만 본다(`GuardCheck.java:65-66`) | 코어 → 커머스 import 는 `Launcher` 하나라는 소스 검사(A1-4 ②·2.2 ③), 2.3 「점검이 보지 않는 것」 |
| M-8 cms 의 `product.manage` 노출 | `MeController.java:111-112`, `RolesController.java:169` | 그대로 둔다(5.3, R-17) |
| M-9 영폭 문자 | `SiteName.strip` 은 `\p{Z}`·공백류만 뗀다(`SiteName.java:10`) | 3절에 차례 일곱 줄, P3A1-10 값, R-18 |
| M-10 `adminRoutes` 상수 | `AdminLayout.tsx:61-66`, `AdminGate.tsx:15` | 함수 `adminRoutes(shop)` 로(5.3·9절 B-2·8.3) |
| M-11 웹훅 경로 | 「cms + 주문 있음」도 웹훅을 받아야 한다(개요 86행) | 10·11절에서 결정을 거두고 3-E 로, 최종 보고 항목 |
| M-12 변이 후보 | — | V7(JDBC 주소)·V8·V9(두 방향) 더함(8.2) |
| 별도 의견 R-3 | 종료 1 뒤 관리 화면이 없다 | 7절 위험·A1-6·R-3·최종 보고 항목 |
| (반영 중 발견) `SystemApiTest` 판 목록 | `SystemApiTest.java:61` 이 판 목록을 단언한다 | 8.3 에 더함 |

