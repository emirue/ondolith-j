# 사이트 확장 — 코어 라이브러리 jar·사이트 표·관리 화면·앱 API·문자 로그인 (FR-728~730)

원문: ondolith `docs/42-site-extension.md`(전체), `10-requirements.md` FR-728~730, `11-screens.md` P-908·P-909·A-213~215,
`12-screens-public.md`·`13-screens-admin.md`·`19-screen-io.md` 의 같은 화면, `30-data-model.md` 「Phase 6 — 사이트 확장의 앱 키」·「앱 문자 로그인」,
원문 코드 `internal/applogin`(번호 규칙). 원문을 따른다. 5절 「원문과 다른 것」만 다르다.

- 사용자 지시(2026-12-17, `docs/decisions.md` 「남은 기능을 만든다」): 범위는 전체 — 라이브러리 분리, 사이트 표, 관리 화면, 앱 API, 문자 인증 로그인. 기능마다 승인으로 멈추지 않고 추천안대로 정한다.
- 표기: **(확인: …)** 은 공식 문서나 로컬 jar 로 본 것, **(추정)** 은 구현 때 확인할 것. context7 은 월 할당량 초과라 공식 문서를 직접 읽었다(2026-12-17).

## 1. 원문이 요구하는 것

| ID | 완료 기준(요약 — 정책값은 원문 그대로) | 원문 근거 |
|---|---|---|
| FR-728 | 사이트 저장소가 코어를 라이브러리로 가져와 자기 실행 파일을 빌드한다. 사이트 마이그레이션이 코어 뒤에 별도 버전 표로 돌아 `site_` 표를 만들고, 실패하면 서버가 뜨지 않는다. 사이트 API 는 정해진 접두 아래에만 붙는다. A-213(최고 관리자, 키 발급·폐기 때 재확인)에서 켜기·끄기, 앱 키 발급(32바이트 난수, 한 번만 보임, SHA-256 저장)·폐기. 끄면 404, 폐기한 키는 401. IP 분당 600(DB 읽기 전), (키, IP) 분당 120, 본문 1MB, 오류 한 모양, 처리기 예외 500. 사이트 실행 파일도 코어 판을 정확히 보인다. 확장이 없는 코어 실행 파일은 지금과 같다 | 10 FR-728, 42 §2~6·§10·§12, 11 P-908·A-213 |
| FR-729 | 사이트 관리자 화면과 권한(`site.` + 한 마디). 사이드바 「사이트」 묶음이 대시보드 바로 아래, 그 권한이 있는 관리자에게만 보이고, 없으면 관리자 틀 안의 403. 권한은 기동 때 권한 표에 들어가고(이름만 고침, 지우지 않음) 역할 편집기(A-403)가 이름과 함께 준다. 코어 관리자 틀·저장 알림·두 번 누르기 방지·교차 출처 보호·재확인·작업 로그를 그대로 쓴다. A-602 가 사이트 빌드를 보인다. 사이트 유형을 바꿔 다시 조립해도 남는다 | 10 FR-729, 42 §7, 11 A-214 |
| FR-730 | `Phone.Lookup` 이 있으면 `auth/code`(언제나 같은 202)·`auth/verify`(6자리·5분·틀린 입력 5번·한 번만, 실패는 이유와 관계없이 같은 401, IP 10분 30번)·`auth/logout`. 토큰은 32바이트, 해시로만 저장, 쓰는 동안 「지금 + 180일」로 1분에 한 번 연장, 끝난 토큰은 살리지 않는다. 토큰이 있어야 `PERSON` 라우트가 열리고 대상(subject)을 안다. 문자는 번호당 10분 3통·하루 10통, IP 당 시간 20통. `EndSessions` 로 토큰을 끊는다. A-215 SENS 설정(최고 관리자·재확인·시크릿 봉인·시험 발송 계정당 시간 5번), 사이트가 발송 함수를 주면 그것을 쓴다 | 10 FR-730, 42 §8·§9·§11, 11 P-909·A-215 |
| NFR-401 | 훅 포인트만 두고 런타임 로더는 만들지 않는다(컴파일 때 붙인다) | 42 지배 원칙 1, `docs/request-core.md` 92행 |

- 원문이 「하지 않는 것」으로 둔 것(42 §1)은 7절에 그대로 옮겼다. 시험 층(42 §14)은 4절의 PR 별 시험이 맡는다.
- 부록 A: `docs/appendix-a.md` 에 FR-728~730 세 행을 원문에서 옮겨 적었다(이 커밋).

## 2. 구조

### 2.1 백엔드 — 두 안

| | 안 A: 다중 모듈 | **안 B: 한 모듈 + `plain` jar (추천)** |
|---|---|---|
| 모양 | `src/back` 을 집합 pom 으로 바꾸고 `core`(라이브러리)·`app`(코어 실행 jar = core + 빈 확장)으로 나눈다 | `src/back` 그대로. `package` 가 지금의 실행 jar 에 더해 클래스만 든 `ondolith-j-<판>-plain.jar` 를 낸다(maven-jar-plugin 의 둘째 실행, 분류자 `plain`) |
| 실행 jar 경로 | `src/back/app/target/` 로 옮는다 → `e2e/stack.ts`·`scripts/release.sh`·`tests/release.test.sh`·`docs/deploy.md`·CI 단계를 고친다 | `src/back/target/ondolith-j-<판>.jar` 그대로. `stack.ts` 는 이미 `-plain.jar` 를 건너뛰고, `release.sh` 는 정확한 이름만 옮긴다 |
| 시험 | 시험 수백 개를 모듈로 옮긴다 | 그대로 |
| 경계 | 컴파일러가 `app → core` 방향만 허락 | 약속은 패키지 `dev.ondolithj.site` 하나다. Go 의 `internal/` 같은 컴파일 강제는 없고 문서와 기동 점검으로 지킨다 |

**B 를 고른다.** 명령·jar 경로를 그대로 두라는 제약을 지키고, 바뀌는 빌드 파일이 `pom.xml` 하나다. 잃는 것은 컴파일 강제 경계인데,
사이트 코드는 운영자가 직접 빌드하는 신뢰된 코드(원문 지배 원칙 2)라 실수를 막는 점검이면 된다.
- 분류자를 실행 jar 쪽(`exec`)에 달지 않는다. 공식 예시는 그쪽이지만 실행 jar 의 이름이 바뀐다. repackage 는 원래 산출물을 바꿔치고, 실행 jar 의 클래스는
  `BOOT-INF/classes` 에 있어 다른 모듈이 읽지 못한다 (확인: Spring Boot Maven Plugin 「Packaging Executable Archives — Custom Classifier」).
- `plain` jar 에서는 `META-INF/build-info.properties` 를 뺀다(2.6).

### 2.2 사이트 저장소가 코어를 가져오는 법

- 사이트 저장소는 이 저장소를 git submodule `core/` 로 **코어 태그에** 고정한다. 자기 집합 pom 이 `core/src/back` 과 자기 `app` 모듈을 함께 묶는다(Maven reactor).
  `app` 은 `dev.ondolithj:ondolith-j:<코어 판>` 의 분류자 `plain` 에 의존하고, 자기 `spring-boot-maven-plugin` 으로 실행 jar 를 만든다. 빌드는 `-Drevision=<코어 판> package` 로 한다.
- install 도 원격 저장소도 쓰지 않는다. 이 pom 은 `${revision}` 을 쓰는데, flatten 플러그인 없이 install·deploy 한 pom 은 Maven 이 소비하지 못한다
  (확인: Maven 「CI Friendly Versions — Install / Deploy」). reactor 안에서는 그 문제가 없다(확인: PR1 `mise run site-example` — 로컬 저장소에 `dev/ondolithj` 가 없는 채로 빌드되고 사이트 jar 가 뜬다).
- 사이트 빌드는 `package` 이상으로 돌린다 — 실행 jar 가 그 단계에서 생긴다. (PR1: 「분류자 산출물은 `package` 뒤에야 붙는다」는 판정하지 못했다. `compile` 만 돌려도 깨지지 않았지만, 분류자 jar 가 붙어서인지 reactor 가 `target/classes` 로 대신해서인지는 가리지 못했다)
- `CORE_VERSION` 대조(원문 §12)는 사이트 저장소의 몫이다. `git -C core describe --tags --exact-match` 가 그 파일과 다르면 빌드를 멈춘다. `docs/deploy.md` 새 절에 한 줄로 적는다.

### 2.3 확장 지점 — 공개 패키지 `dev.ondolithj.site`(약속)

이 패키지와 프런트 `src/extension/api.ts`(2.7)만 사이트가 기댈 수 있다. 비호환으로 바꾸면 `CHANGELOG.md` 의 표시 규칙에 새로 둘
**[파괴적 변경: 사이트]** 를 단다(PR1 이 규칙을 더한다).

| 이름 | 하는 일 | PR |
|---|---|---|
| `SiteLauncher.main(String[] args, Class<?> siteModule)` | 사이트 `main` 의 한 줄. 코어 `Launcher` 와 같은 일을 하고, 운영 컨텍스트 소스에 `siteModule` 을 더한다 | 1 |
| 사이트 모듈 | 사이트의 `@Configuration` + 자기 패키지 `@ComponentScan`(`CommerceModule` 과 같은 모양). 패키지는 `dev.ondolithj` 밖이어야 한다 | 1 |
| `@AppApi(Auth)`, `enum Auth { APP, PERSON }` | `/api/app/` 아래 사이트 처리기에 반드시 단다. 없으면 기동 점검이 거부한다(빈 값이 열린 쪽이 되지 않게). `PERSON` 은 PR3 | 1·3 |
| `record AppCaller(String app, String subject)` | 앱 처리기가 `@AuthenticationPrincipal` 로 받는다. `app` 은 키 이름, `subject` 는 `PERSON` 일 때만 있다 | 1 |
| `record SiteExtension(List<SitePermission> permissions, PhoneLookup phone, SmsSender sms)` | 사이트 모듈이 빈으로 0개 또는 1개 둔다. `phone`·`sms` 가 null 이면 그 기능이 없다. 필드는 PR2(`permissions`)·PR3(`phone`·`sms`)에서 생긴다 | 2·3 |
| `record SitePermission(String key, String name)` | key 는 `^site\.[a-z][a-z0-9_]*$` 다. DB CHECK 가 두 마디만 받는다(V2 확인). name 은 1~60자 | 2 |
| `@SiteAdmin("site.키")` | `/api/admin/site/` 아래 사이트 처리기에 반드시 단다. `admin.access` 와 그 키를 함께 요구한다(`@AdminPermission` 과 같은 식 템플릿). 키는 `permissions` 에 적은 것만 된다 | 2 |
| `SiteAdminTools` 빈: `requireReauth(HttpServletRequest)`, `log(HttpServletRequest, String action, String targetId, String summary)` | 재확인 창(코어 `Reauth.require`)과 작업 로그 한 줄. `action` 은 `^site\.[a-z][a-z0-9_]*$`, 대상 종류는 `site` 다. 기록 실패는 요청을 망치지 않고 오류 로그만 남긴다 | 2 |
| `interface PhoneLookup { Optional<String> subject(String phone); }` | 정규화한 번호를 받아 로그인 대상을 돌려준다. code·verify 때 두 번 부른다 | 3 |
| `interface SmsSender { void send(String to, String text) throws Exception; }` | 주면 SENS 대신 쓴다(다른 업체, 개발용 로그 발송) | 3 |
| `Phones.normalize(String) : Optional<String>` | 원문 규칙: 숫자와 ` -+().` 만 받는다. `82` 로 시작하면 `0` 으로 바꾸고 `^01[0-9]{8,9}$` 이어야 한다 | 3 |
| `AppSessions` 빈: `endAll(String subject)` | 그 대상의 앱 토큰을 모두 끊는다 | 3 |

- 사이트 jar 는 classpath 루트의 `application.properties` 와 `db/migration`, Boot 가 `/**` 로 공개하는 정적 자원 폴더(`static`·`public`·`resources`·`META-INF/resources`)를 갖지 않는다. 같은 이름의 classpath 자원은 먼저 잡힌 한 벌만 읽혀,
  코어의 보안 설정(`forward-headers-strategy=none`, multipart 끔, `max-swallow-size=0`, 본문 로거 INFO 등)이 소리 없이 사라질 수 있다
  (추정 — Spring Boot 「Externalized Configuration」은 `classpath:` 위치에 와일드카드를 쓸 수 없다고만 한다). 기동 점검이 이 자원들이 코어(`Launcher` 의 코드 출처) 밖에서도 나오면 거부한다(PR1 확인: 사이트 실행 jar 의 `BOOT-INF/classes` 에 넣으면 `jar:nested:` 주소로 잡혀 뜨지 않는다. 「한 벌만 읽힌다」는 직접 보지 않았다).
  사이트 설정은 바깥 `config/application.properties`(`docs/deploy.md` 2절)에 둔다 — 키 단위로 덮는다.
- DB 는 Spring `JdbcClient` 를 주입받아 쓴다. 사이트 표에 JPA 엔티티를 두지 않는다(엔티티 스캔은 `dev.ondolithj` 아래다 — 추정).
- 오류는 Spring 예외(`ResponseStatusException` 등)로 던진다. 코어 `ApiErrors` 가 Problem Details 로 바꾼다.

### 2.4 기동 순서(운영 컨텍스트)

1. `Launcher.startRunning(ConfigFile, Class<?> siteModule, String...)`: 지금 시그니처는 `siteModule = null` 로 넘긴다. siteModule 이 있으면 소스에
   코어 내부 `dev.ondolithj.siteext.SiteExtensionModule` 과 siteModule 을 더하고, `RunningApplication` 의 스캔은 `siteext` 를 뺀다(커머스와 같은 방법).
   설치 → 운영 전환(`switchToRunning`)과 사이트 유형 재조립(`restartRunning`)도 같은 siteModule 을 넘긴다.
2. 코어 Flyway → 사이트 Flyway → 사이트 권한 넣기. `SiteExtensionModule` 의 `FlywayMigrationStrategy` 빈이 이 셋을 한 자리에서 한다
   (확인: spring-boot-flyway 4.1.2 jar 의 `org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy`). 확장이 없으면 이 빈이 없어 지금과 같다.
3. 권한 넣기: 없으면 넣고, 이름이 바뀌었으면 고친다. 지우지 않는다(그 권한을 준 역할이 있을 수 있다). 코드에서 빠진 `site.*` 키는 WARN 한 줄을 남긴다.
4. `GuardCheck`(웹 서버보다 먼저). 더하는 규칙은 아래와 같다.
   - `dev.ondolithj` 밖의 처리기는 사이트 모듈 패키지 아래일 때만 받는다. 이 접두는 Launcher 가 코드로 등록하고 설정으로는 열 수 없다(`Allowed` 와 같은 원칙).
     경로는 `/api/app/**` + `@AppApi`(단 `/api/app/auth/**` 는 코어 몫이라 거부), 또는 `/api/admin/site/**` + `@SiteAdmin` 만 된다. 다른 표시(`@PublicApi` 등)나 경로는 거부한다.
   - `@AppApi`·`@SiteAdmin` 도 권한 표시로 센다(「하나만」 규칙 안). `@SiteAdmin` 의 키는 등록된 키여야 하고, `PERSON` 처리기가 있으면 `phone` 이 있어야 한다.
   - `siteext` 처리기는 `/api/app/auth/**`·`/api/admin/app-api/**`·`/api/admin/sms/**` 에만 둔다.
   - `checkDb`: 코드 집합 = enum 키 ∪ 등록된 사이트 키. DB 의 `site.*` 행은 등록되지 않았어도 실패로 세지 않는다. 그래야 사이트 jar 에서 코어 jar 로 돌아가도 뜬다.

### 2.5 Flyway — 코어와 사이트가 함께 쓰는 법(번호 충돌)

- 코어는 지금대로 `classpath:db/migration`·`flyway_schema_history` 를 쓴다. 이 기능의 코어 표(`api_keys`, `app_sessions`, `app_login_codes`, 원문 §10 의 칸)도 여기에 두고, 그때 비어 있는 다음 번호를 쓴다(지금 main 기준 V36·V37). 코어만 쓰는 설치에도 빈 표로 생긴다.
- 사이트는 두 번째 Flyway 를 쓴다: `locations("classpath:db/site")`, `table("site_flyway_schema_history")`, `baselineOnMigrate(true)`, `baselineVersion("0")`.
  기록 표가 따로라 사이트 `V1` 과 코어 `V1` 이 부딪히지 않는다.
  - 기준 판을 `0` 으로 두는 이유: 비어 있지 않은 스키마에 기록 표가 없으면 Flyway 는 `baselineOnMigrate` 없이는 거부한다. 켜면 **기준 판보다 위의** 마이그레이션만 돈다.
    기본 기준 판이 `"1"` 이라 그대로 두면 사이트 `V1__` 이 영영 돌지 않는다
    (확인: Redgate Flyway 문서 `flyway-baseline-on-migrate-setting`·`flyway-baseline-version-setting`, flyway-core 12.4.0 의 `FluentConfiguration.table`·`baselineOnMigrate`·`baselineVersion` 와 "Found non-empty schema(s)" 문구).
  - 사이트 SQL 을 `db/migration` 에 두지 않는다. 코어 Flyway 가 읽어 번호가 부딪힌다. SQL 마이그레이션만 받고 Java 마이그레이션은 받지 않는다.
  - 마이그레이션 전에 검사한다: 사이트 SQL 의 `CREATE|ALTER|DROP TABLE` 대상이 `site_` 로 시작하지 않으면 거부한다(원문 지배 원칙 3).
  - 실패하면 컨텍스트가 뜨지 않는다. PostgreSQL DDL 은 트랜잭션 안이라 그 마이그레이션은 되돌려진다(NFR-303 결정과 같다).
- 설치 컨텍스트(`InstallService`)는 코어만 올린다. 사이트는 운영 컨텍스트가 뜰 때 붙는다(원문 §4-1).
- 백업은 `pg_dump` 로 DB 전체를 뜨므로 사이트 표도 들어간다.

### 2.6 판

- classpath 에서는 실행 jar 를 만든 쪽의 `META-INF/build-info.properties` 가 먼저 잡힌다. 사이트 jar 에서는 사이트의 것이다.
  지금 이 파일을 읽는 네 곳(`Launcher.version`, `SystemController`, `Themes` 의 테마 requires, `ShellSource`)을 `shared/CoreVersion` 하나로 모은다.
- 결정은 순수 함수 하나로 한다. 입력은 (코어 jar 의 `META-INF/maven/dev.ondolithj/ondolith-j/pom.properties`, build-info) 다.
  - 코어 판: pom.properties 의 `version`. 없으면 build-info 의 artifact 가 `ondolith-j` 일 때 그 판, 아니면 `dev`.
  - 사이트: build-info 의 artifact 가 `ondolith-j` 가 아니면 (이름, 판).
  - 확인(PR1): maven-archiver 가 pom.properties 를 `-Drevision` 값으로 찍는다(옛 `-Drevision` 빌드의 `target/maven-archiver/pom.properties`). 코어 실행 jar 에서도 루트의 그 파일이 읽힌다(build-info 를 지운 사본의 `--version` 이 같은 판). 못 읽어도 코어 실행 jar 는 둘째 갈래로 지금과 같은 값을 낸다.
- `--version`: 코어 jar 는 지금처럼 `ondolith-j <판>` 그대로다(`release.sh` 가 정확히 대조한다). 사이트 jar 는 `ondolith-j <코어 판> · 사이트 <이름> <판>` 이다.
- 사이트 프런트는 `ONDOLITHJ_VERSION=<코어 판>` 으로 빌드한다. 껍데기의 `ondolith-version` 은 코어 판이다.

### 2.7 프런트(SPA)

- 사이트 화면도 컴파일 때 붙인다. 별칭 `@site` 는 기본이 `src/extension/none.ts`(`SITE = null`)이고, `ONDOLITHJ_SITE=1` 로 빌드할 때만
  `src/extension/site/index.ts` 다. 사이트 빌드 스크립트가 자기 `front/` 를 그 자리(`.gitignore` 로 막음)에 복사한 뒤 빌드한다.
  - 복사하는 이유: 프로젝트 루트 안이어야 `node_modules` 해석·Tailwind 소스 탐색·`tsc` 가 그대로 돈다. 루트 밖 경로를 별칭으로 걸면 `resolve.dedupe` 등을 따로 맞춰야 한다
    (확인: Vite 「shared options」 — `resolve.dedupe` 는 프로젝트 루트에서 찾고, `resolve.alias` 는 절대 경로를 쓴다).
  - 남은 복사본이 있어도 `ONDOLITHJ_SITE` 가 없으면 번들에 들어가지 않는다.
- `SITE` 는 `{ screens: SiteScreen[] }` 다. `SiteScreen` 은 `{ path(/admin/site/ 뒤), name(30자), perm(site.…), menu: boolean, element }` 로 `ADMIN_SCREENS` 와 같은 칸이다.
- `AdminLayout`:
  - `SITE` 가 있으면 대시보드 바로 아래에 「사이트」 묶음을 둔다. `can[perm]` 인 화면만 보이고, `menu: false` 는 라우트만 둔다. 메뉴 숨김(FR-720)은 코어 화면에만 걸린다.
  - 「커스텀 API」(A-213)·「문자(SMS)」(A-215) 메뉴와 라우트도 `SITE` 가 있을 때만 둔다.
- 사이트가 쓸 수 있는 부품은 `src/extension/api.ts` 가 다시 내보내는 것뿐이다(약속): CSRF 를 붙여 보내는 요청 함수, `useSave`(저장 알림·두 번 누르기 방지), `ConfirmButton`, 재확인 대화상자 흐름.
- 서버가 내려준 정의로 폼을 그리는 장치는 만들지 않는다(CLAUDE.md 「관리자 CRUD 자동 생성기 금지」).

### 2.8 코어만 쓰는 설치 — 동작 변화 0

- siteModule 이 null 이면 `SiteExtensionModule` 이 없다. 그래서 앱 체인, `/api/app/**`·A-213·A-215 API(404), `FlywayMigrationStrategy`, GuardCheck 의 새 대상이 모두 없다.
- 새 코어 표는 비어 있다. `/api/me` 의 `can` 은 등록된 사이트 키만 더하므로 지금과 같다. A-602 에는 사이트 칸이 없다.
- 프런트 기본 빌드는 `SITE = null` 이라 메뉴와 라우트가 지금과 같다.
- 메모리: 코어에 붙는 것은 빈 표와 클래스 몇 개뿐이다. 다시 재는 것은 사이트 확장이 끝난 뒤 한 번(CLAUDE.md 「측정 규칙」)이며, 재기 전에는 숫자를 적지 않는다.

## 3. 보안 경계

### 3.1 앱 API 인증 — Spring Security 체인

- `/api/app/**` 전용 `SecurityFilterChain` 을 둔다. `securityMatcher` 를 걸고 `@Order` 로 기본 `api` 체인보다 먼저 본다
  (확인: Spring Security 「Java Configuration — Multiple HttpSecurity Instances」). 셸 체인(`HIGHEST_PRECEDENCE`)과는 경로가 겹치지 않게 그대로 둔다.
- 이 체인은 무상태다. 세션을 만들지도 읽지도 않으니 관리자 세션 쿠키로는 열리지 않는다.
- 인증은 Spring Security 의 `AuthenticationFilter` + `AuthenticationConverter`(머리글 둘을 읽음) + `AuthenticationProvider`(해시로 표를 찾음)로 한다
  (확인: spring-security-web 7.1.2 jar 에 두 클래스가 있다). 키·토큰은 JDK `SecureRandom` 32바이트(base64url)로 만들고 SHA-256 으로 저장한다. 직접 만드는 것은 표 조회뿐이다.
- 권한 이름은 enum 값 그대로다: 유효한 키면 `APP`, 토큰까지 유효하면 `APP`·`PERSON` 둘 다. `@AppApi(X)` 는 `hasAuthority('{value}')` 템플릿의 `@PreAuthorize` 메타 애너테이션이라, 체인이 잘못 걸려도 메서드에서 한 번 더 막힌다.
- 머리글은 앱 키 `X-Ondolith-App-Key`, 토큰 `X-Ondolith-Session` 이다. `Authorization` 을 쓰지 않는 이유: CloudFront 는 GET·HEAD 요청의 `Authorization` 을 원본에 넘기기 전에 지운다.
  캐시 키에 넣어야 넘어가는데 `/api/*` 는 `CachingDisabled` 다. 사용자 정의 머리글은 `AllViewerExceptHostHeader` 가 넘긴다
  (확인: CloudFront 개발자 안내 「Request and response behavior for custom origins」 Authorization 행, 「Use managed origin request policies」). CloudFront 설정은 바꾸지 않는다.

| 순서 | 보는 것 | 실패 |
|---|---|---|
| 0 | 같은 IP 분당 600 — DB 를 읽기 전 | 429 |
| 1 | `api.enabled` 가 켜짐(꺼지면 `/api/app/auth/**` 도 닫힘) | 404 |
| 2 | 앱 키가 있고 해시가 맞고 폐기되지 않음 | 401 |
| 3 | (키, IP) 분당 120. 키 하나에 걸지 않는다(원문 §5) | 429 |
| 4 | `PERSON` 이면 토큰이 있고 끝나지도 끊기지도 않음. 403 이 아니라 401 | 401 |
| 5 | 본문 1 MiB. 지금의 `RequestSizeLimit` 가 맨 앞 필터라 실제로는 가장 먼저 걸린다 | 413 |
| 6 | 처리기 예외 → Problem Details | 500 |

- 상한기는 지금의 `auth.RateLimiter`(메모리 고정 창)를 쓴다. 키 `last_used_at`, 토큰 `last_used_at`·`expires_at` 은 1분에 한 번만 고친다. CORS 는 두지 않는다(원문 §1).

### 3.2 CSRF 예외 범위

- 예외는 앱 체인(`/api/app/**`) 하나다. 이 체인에는 쿠키 인증이 없고 머리글만 본다. 브라우저가 몰래 실어 보낼 자격이 없으니 CSRF 토큰이 지킬 것도 없다.
- 기본 체인의 예외(PG 웹훅 한 경로)는 그대로다. `/api/admin/site/**`·A-213·A-215 는 지금처럼 세션 + CSRF 다.

### 3.3 문자 인증

| 항목 | 정한 것 |
|---|---|
| 요청(code) | 번호 정규화 → 상한(IP 시간 20 → 번호 10분 3 → 번호 하루 10, 이 순서, 넘으면 429) → 바로 202 `{"accepted":true}`. 그 뒤 전용 실행기(스레드 1, 대기 50, 넘치면 버리고 로그)에서 Lookup → 6자리(`SecureRandom`) → 해시 저장 → 발송 |
| 번호 열거 | 응답 전 일은 번호와 관계없이 같다. 상한은 Lookup 보다 먼저 건다. 429 는 「최근 요청함」만 말한다. Lookup 오류·발송 실패·사이트 예외는 응답에 드러나지 않고, 로그와 작업 로그 `sms.failed` 에만 남는다(번호는 가리고, 오류 문구에서 인증번호·번호 원문을 지운다) |
| 비용 | 허락된 번호에만 보낸다. 그래서 하루 최대 발송은 「허락된 번호 수 × 하루 10」이다. 알려진 한계: 상한기가 메모리라 재시작 때 풀린다. 고정 창이라 창 경계에서 두 배까지 나간다(하루 창은 UTC 0시 기준). 한 창의 키가 상한(10,000)에 닿으면 새 번호를 막는다(닫힌 쪽) |
| 저장 | `app_login_codes(phone PK, code_hash, expires_at, attempts)`. 번호당 마지막 하나만 두고, 새 인증번호는 틀린 횟수를 0 으로 되돌린다(원문 §11 이 받아들인 위험 그대로). 해시는 SHA-256(번호·코드)로 원문 그대로다 — 5분 안에 표를 읽히면 복원된다는 원문의 수용 위험도 그대로다 |
| 확인(verify) | 5분, 틀린 입력 5번. 틀린 횟수는 한 문장(UPDATE)으로 세어 동시 추측도 다섯 번에서 멈춘다. 맞으면 해시가 남아 있을 때만 지우고, 지운 요청만 토큰을 받는다. 그 뒤 Lookup 을 다시 부른다. 실패는 이유와 관계없이 같은 401 이다. IP 10분 30번 |
| 토큰 | `app_sessions(token_hash PK, subject, created_at, expires_at, last_used_at)`. 유휴 180일, 쓰는 동안 연장(1분 1회), 끝난 토큰은 연장하지 않는다. 절대 상한은 두지 않는다(원문 운영자 요구). 지난 행은 새 토큰·새 인증번호를 만들 때 지운다 |
| 문자 내용 | `[사이트 이름] 인증번호 123456 (5분)`. SMS 본문은 0~90바이트(확인: NCP 「sens-sms-send」 content 행). 원문대로 EUC-KR 로 세어 사이트 이름을 줄인다. 운영 JRE 에 EUC-KR 문자셋이 있는지는 추정 — PR3 에서 `eclipse-temurin:25-jre` 로 확인한다 |
| 발송 수단 없음 | 문자 로그인이 켜졌는데 `sms` 도 SENS 설정도 없으면 202 인데 문자가 나가지 않는다. 기동 경고와 A-215 화면 경고로 알린다 |

### 3.4 SENS 키

- 저장: `settings` 표에 `sms.sens.access_key`·`sms.sens.secret_key`·`sms.sens.service_id`·`sms.sens.from` 을 둔다. 시크릿은 코어 `Seal`(AES-256-GCM, AAD = 키 이름, 메일 SMTP 비밀번호와 같다)로 봉인한다.
  응답에는 시크릿이 없고 `secret_set` 만 있다. 빈 시크릿은 「그대로」다.
- 저장·시험 발송은 superuser + 재확인이다(메일 A-205 와 같은 모양). 시험 발송은 계정당 시간 5번.
  - **decisions 의 결정으로 바뀜**: 시험 발송은 재확인을 묻지 않는다(원문 A-215 권한 표·메일 시험 발송과 같음). `docs/decisions.md` 「사이트 확장 PR3 구현 결과」.
- 보내기: `POST https://sens.apigw.ntruss.com/sms/v2/services/{serviceId}/messages`, 본문 `type·from·content·messages[{to}]`.
  머리글은 `x-ncp-apigw-timestamp`(밀리초)·`x-ncp-iam-access-key`·`x-ncp-apigw-signature-v2` = Base64(HmacSHA256(시크릿, `"POST {경로}\n{timestamp}\n{accessKey}"`)) 다.
  응답 `statusCode` 가 `"202"` 면 접수다(확인: NCP API 문서 「sens-sms-send」·「common-ncpapi」).
  HMAC 은 JDK `javax.crypto.Mac` 으로 계산한다. 서비스 ID 는 `/ ? # .` 가 들면 거부하고, 서명에는 실제로 나가는 경로를 쓴다. 연결·읽기 시한은 `Turnstile` 과 같은 `RestClient` 모양으로 둔다.
- 시험은 127.0.0.1 의 가짜 SENS 서버로만 한다. 실제 발송은 「미실행」이고 사용자 몫이다(6절).

### 3.5 로그

- 키·토큰·인증번호·SENS 시크릿은 어떤 로그와 작업 로그에도 남기지 않는다. 키는 이름과 마지막 사용 시각만 남긴다.

## 4. PR 나누기

PR 마다 `mise run test` 와 `mise run e2e`(코어 화면이 그대로인지)를 돌리고, PR1 부터는 `mise run site-example` 도 돌린다.
TDD 로 한다: 시험이 옳은 이유로 실패하는지 먼저 본다. 아래는 구현자가 혼자 정할 수 없는 것만 적었다.

### PR1 — 골격: `plain` jar·사이트 표·앱 API(`APP`)·A-213·판 (원문 §15-1)

- 빌드: `src/back/pom.xml` 에 maven-jar-plugin 실행 `plain`(분류자 `plain`, `META-INF/build-info.properties` 제외)을 더한다. `CHANGELOG.md` 표시 규칙에 **[파괴적 변경: 사이트]** 를 더한다.
- 공개: `site/SiteLauncher`, `site/AppApi`, `site/Auth`(`APP`), `site/AppCaller`.
- 내부 `siteext/`:
  - `SiteExtensionModule`, `SiteMigrations`(전략 빈과 `site_` 검사).
  - `AppSecurity`(체인), `AppGate`(0·1·3 단계 필터), `AppKeys`.
  - `AppApiController`(A-213): `GET /api/admin/app-api`, `POST /api/admin/app-api`(켜기·끄기), `POST /api/admin/app-api/keys`(발급, 재확인), `POST /api/admin/app-api/keys/{id}/revoke`(재확인).
- 그 밖: `shared/CoreVersion` 과 네 곳, `Launcher`(2.4), `auth/GuardCheck`(2.4 중 `@AppApi` 규칙과 2.3 의 classpath 자원 검사), `db/migration/V36__api_keys.sql`, `OperationLog` 동작(`api.toggle`·`api.key_create`·`api.key_revoke`).
- 시험 고정물(패키지 `example.site`, `dev.ondolithj` 밖):
  - `src/back/src/test/java/example/site/ExampleSite`(모듈), `ExampleAppController`(`GET /api/app/v1/notes`, `APP`), `src/back/src/test/resources/db/site/V1__site_notes.sql`.
  - `EmptySite`(처리기 없는 모듈).
- `examples/site/`: 집합 pom(`../../src/back` + `app`)과 `app`(패키지 `example.outside`, 한 줄 main, 앱 API 하나, `db/site` 하나). 기본 판으로 빌드해 `target/` 에 새 jar 이름을 남기지 않는다. `mise.toml` 작업 `site-example` 이 빌드하고 `--version` 의 사이트 줄을 대조한다.
- 프런트: `vite.config.ts` 별칭 `@site`, `tsconfig.json` paths, `src/extension/none.ts`·`types.ts`, `.gitignore`, `features/admin/AppApiPage.tsx`, `AdminLayout`(A-213 메뉴).
- 시험(클래스 — 핵심 단언):
  - `CoreVersionTest` — pom 판이 있으면 그것이다 / pom 이 없고 build-info 가 코어면 그 판이다 / build-info 가 사이트면 코어는 `dev`, 사이트는 (이름, 판)이다.
  - `SiteMigrationsTest` — 코어 표가 있는 DB 에서 사이트 `V1` 이 실제로 돈다(`baselineVersion` 을 지우면 red) / `site_` 밖 표는 마이그레이션 전에 거부한다 / 사이트 실패면 컨텍스트가 뜨지 않는다 / `flyway_schema_history` 에 사이트 행이 없다.
  - `GuardCheckTest` — 밖 패키지 처리기는 사이트 모듈 아래만 된다 / `@AppApi` 없으면 거부한다 / 사이트 처리기가 `/api/app/auth/**`·`/api/admin/**`(site 밖)에 있으면 거부한다.
  - `AppApiTest`(예제 모듈) — 끄면 404 / 키 없음·틀림·폐기는 401 / 발급한 키로 200 과 `AppCaller.app` / IP 601번째는 DB 조회 없이 429 / (키, IP) 121번째 429, 다른 IP 는 통과 / 1 MiB 넘으면 413 / 처리기 예외는 500 Problem / 관리자 세션 쿠키만으로는 401 / `Origin` 없는 POST 가 XSRF 없이 통과 / 앱 요청은 `spring_session` 행을 만들지 않는다(1-A 스펙 3.3) / 출력 캡처에 키 원문이 없다.
  - `ClasspathGuardTest` — `application.properties` 두 벌을 가진 클래스 로더면 거부한다 / 코어 밖의 `db/migration` 자원은 거부한다.
  - `AppApiSettingsTest`(A-213) — superuser 가 아니면 403 / 발급·폐기는 재확인 / 키는 발급 응답에만 있고 목록에는 없다 / 표에는 SHA-256 해시뿐이다 / 작업 로그가 남는다 / 「이 실행 파일에는 사이트 API 가 없습니다」(등록 라우트 0개).
  - `SiteLaunchTest` — 확장이 없으면 `/api/app/v1/notes`·`/api/admin/app-api` 가 404 / 사이트 유형을 바꿔 다시 떠도 사이트 라우트가 남는다 / 설치 → 운영 전환에도 붙는다.
  - `OpenApiFileTest` — `EmptySite` 를 붙여 띄운다. `/api/admin/app-api…` 가 문서에 있고 예제 경로는 없다.
  - 프런트: `AdminLayout.test` 「SITE 가 없으면 커스텀 API 메뉴가 없다」, `AppApiPage.test` 「키는 한 번만 보인다」·「폐기는 확인 창」.
- 완료 기준: 위 시험과 CI 가 그대로 green 이다. 예제 모듈 컨텍스트에서 사이트 표가 생기고, 발급한 키로 200, 끄면 404, 폐기하면 401 이다.
  코어 jar 의 `--version` 은 그대로다. `site-example` 이 밖 패키지 사이트 jar 를 만들고 사이트 줄을 낸다(로컬).

### PR2 — 관리자 확장: 권한·사이트 화면·A-602 (원문 §15-2)

- 공개: `site/SitePermission`, `site/SiteExtension(permissions)`, `site/SiteAdmin`, `site/SiteAdminTools`.
- 내부: `siteext/SitePermissionsSync`(전략 빈 안에서 부른다).
- 권한 모델(문자열 키 길):
  - `Actor` 에 `Set<String> sitePermissions` 를 더한다. `ActorQuery` 에서 superuser 는 등록된 사이트 키를 모두 가진다(코어 권한과 같은 분기).
  - `SessionContextRepository` 는 사이트 키를 그대로 authority 로 둔다. `MeController` 의 `can` 에는 등록된 사이트 키를 더한다.
  - `GuardCheck.checkDb` 는 2.4 대로다. `RolesController` 는 DB 의 `site.*` 키를 주고 뺀다. member 보호(R9)에서 사이트 키는 방문자 권한 밖이다.
- 그 밖: `OperationLog`(문자열 `site.*` 동작), `SystemController`(A-602 사이트 칸).
- 고정물: `ExampleSite` 에 권한 둘을 넣고, `ExampleAdminController` 에 `GET·POST /api/admin/site/notes`(`@SiteAdmin`, POST 는 재확인과 작업 로그)를 둔다.
- 프런트: `src/extension/api.ts`, `AdminLayout`(사이트 묶음)·`adminRoutes`, `RolesPage`(사이트 키 옆 이름), `SystemPage`(사이트 칸), 시험용 예제 화면 `src/extension/example/`.
  `examples/site/front/` 를 두고 `site-example` 이 `ONDOLITHJ_SITE=1` 빌드까지 한다.
- 문서: `docs/deploy.md` 「14. 사이트 저장소」 — submodule·reactor·`-Drevision`·`CORE_VERSION` 대조·프런트 복사 빌드. 배포는 지금 절차 그대로다.
- 시험:
  - `SitePermissionsTest` — 기동 때 넣고 이름만 고친다 / 코드에서 빠진 키는 지우지 않고 WARN / 키 꼴이 틀리면 기동을 거부한다 / DB 에 `site.*` 가 남은 채 코어만으로 떠도 멈추지 않고, 그 키를 가진 역할의 사용자가 로그인하며 `/api/me`·역할 목록이 200 이다(`ActorQuery` 가 등록되지 않은 `site.*` 를 건너뛴다).
  - `SiteAdminApiTest` — 권한 없는 관리자는 403 / 사이트 키만 있고 `admin.access` 가 없으면 403 / superuser 는 통과 / CSRF 없는 POST 는 403 / 재확인 창이 닫혀 있으면 재인증 403 / 작업 로그 action 이 `site.` 로 시작 / 등록 안 된 `@SiteAdmin` 키는 기동 거부.
  - `MeApiTest` — `can` 에 가진 사이트 키가 있다 / 확장이 없으면 `can` 키 집합이 지금과 같다.
  - `RolesApiTest` — 사이트 키를 주고 뺀다 / member 에는 줄 수 없다.
  - `SystemApiTest` — 사이트 칸이 있다 / 확장이 없으면 없다.
  - 프런트 `AdminLayout.test` — 사이트 묶음은 대시보드 바로 아래 / 권한 없는 사이트 화면은 메뉴에 없다 / `menu: false` 는 라우트만 / 숨김 목록은 사이트 화면에 걸리지 않는다. `@site` 는 `vi.mock` 으로 바꾼다.
- 완료 기준: 예제 관리자 화면이 사이드바에 보이고, 권한 없는 관리자에게는 막히고, 저장하면 알림이 뜬다(컴포넌트 시험 + API 시험). `site-example` 이 사이트 화면이 든 프런트까지 빌드한다.

### PR3 — 앱 로그인·SENS·A-215 (원문 §15-3)

- 공개: `Auth.PERSON`, `site/PhoneLookup`, `site/SmsSender`, `site/Phones`, `site/AppSessions`, `SiteExtension` 의 `phone`·`sms`.
- 내부 `siteext/`:
  - `AppLoginController`(`POST /api/app/auth/code|verify|logout`), `AppLoginCodes`, `AppSessionStore`(`AppSessions` 구현), `SmsQueue`(실행기), `SensSms`.
  - `SmsSettingsController`(A-215: `GET·POST /api/admin/sms`, `POST /api/admin/sms/test`), `AppSecurity` 에 토큰 단계.
- 그 밖: `db/migration/V37__app_login.sql`, `OperationLog`(`sms.save`·`sms.test`·`sms.failed`).
  - **decisions 의 결정으로 바뀜**: 저장은 기존 `settings.update`, 시험 발송은 로그 없음, 새 동작은 `sms.failed` 하나다. `docs/decisions.md` 「사이트 확장 PR3 구현 결과」.
- 고정물: `ExampleSite` 에 Lookup(시험 표의 번호)과 붙잡는 발송 함수(마지막 문자를 보관)를 두고, `GET /api/app/v1/me`(`PERSON`)를 더한다.
- 프런트: `features/admin/SmsPage.tsx` 와 메뉴.
- 시험:
  - `PhonesTest` — `+82 10-1234-5678`→`01012345678` / 공백·점·괄호 허용 / 다른 문자는 거부 / 9자리·12자리 거부.
  - `SensSmsTest`:
    - 서명이 문서 규칙대로다 — 바깥(openssl)에서 계산한 고정 값을 시험에 적는다.
    - 가짜 서버가 받은 경로로 다시 계산한 서명과 같다.
    - 본문·머리글이 맞다 / `202` 가 아니면 SENS 오류를 그대로 돌려준다 / 시간 초과 / 서비스 ID 의 `/?#.` 는 거부한다.
  - `LoginTextTest` — 긴 사이트 이름도 EUC-KR 90바이트 안에 든다.
  - `AppLoginTest`:
    - 응답: 등록되지 않은 번호도 같은 202 이고 문자가 나가지 않는다 / Lookup 예외·발송 실패도 202 다 / 상한 IP 20·번호 3·하루 10(시계 주입) / 대기열이 차면 버리고 202.
    - 인증번호: 6자리·5분·5회 / 동시 추측도 다섯에서 멈춘다 / 같은 코드를 동시에 확인해도 토큰은 하나다 / 실패는 모두 같은 401 이다 / verify 때 Lookup 이 거절하면 401.
    - 토큰: 토큰으로 `PERSON` 라우트가 subject 를 안다 / 토큰 없음·만료·끊김은 401 / 쓰는 동안 1분 1회 연장 / 끝난 토큰은 연장하지 않는다 / `endAll` 뒤 401 / logout.
    - 저장과 로그: 인증번호·토큰은 해시로만 저장한다 / 출력 캡처와 작업 로그에 원문이 없다.
  - `GuardCheckTest` — `PERSON` 처리기가 있는데 `phone` 이 없으면 거부한다.
  - `SmsSettingsTest` — superuser·재확인 / 시크릿은 봉인되고 응답에 없다 / 시험 발송은 계정당 시간 5번 / 사이트 발송 함수가 있으면 그것으로 보낸다 / 설정이 없으면 경고.
  - `SiteRoundTripTest`(원문 §13 한 바퀴):
    - 흐름: 설치 → 사이트 표 → 관리자 사이트 API → A-213 켜기·키 → code(붙잡은 문자에서 번호를 읽음) → verify → `PERSON` API → 키 폐기 401·끄기 404·토큰 끊기 401.
    - 요청은 Flutter 앱과 같은 모양으로 보낸다: JSON, 머리글 둘, `Origin` 없음.
  - 프런트 `SmsPage.test` — 시크릿 칸은 비어 보이고 `secret_set` 을 표시한다 / 시험 발송 결과를 그린다.
- 완료 기준: 붙잡은 발송에서 받은 인증번호로 토큰을 받고, `PERSON` 라우트가 대상을 알고, 상한·만료·폐기가 문다.
  SENS 서명은 문서 규칙대로 계산한 값과 같다. 실제 SENS 왕복은 「미실행」이다.

## 5. 원문과 다른 것

| 원문 | 여기 | 이유 |
|---|---|---|
| Go 모듈 `require` + `site.Main(ext)` | `plain` 분류자 jar + 사이트 저장소의 Maven reactor(git submodule, 태그 고정) + `SiteLauncher.main(args, SiteModule.class)` | 2.1·2.2. jar 경로·명령을 그대로 두고, 원격 저장소·flatten 없이 태그로 고정한다 |
| goose `WithTableName("site_goose_db_version")` | 두 번째 Flyway: `site_flyway_schema_history`, `classpath:db/site`, `baselineOnMigrate` + `baselineVersion 0` | 2.5. 기준 판 기본값 "1" 이면 사이트 V1 을 건너뛴다 |
| 앱 API `/api/site/…`, 문자 로그인 `/api/site/auth/…` | `/api/app/…`, `/api/app/auth/…` | 이 저장소의 공개 `GET /api/site`(SPA 의 사이트 정보)와 접두가 겹친다 |
| `Authorization: Bearer <앱 키>` | `X-Ondolith-App-Key` | CloudFront 가 GET·HEAD 의 `Authorization` 을 지운다(3.1 확인) |
| 오류 `{"error": "…"}` | Problem Details(`detail` 에 한국어 문장) | 이 저장소 API 의 한 모양이다. 앱도 같은 것을 읽는다 |
| 라우트 표(`Route`·`Auth` 칸) | Spring `@RestController` + `@AppApi(APP|PERSON)` 표시. 없으면 기동 점검이 거부 | 이 저장소의 권한 표시·`GuardCheck` 방식과 같다 |
| `From(r)`(DB·App·Subject·Actor·Log) | `JdbcClient` 주입, `@AuthenticationPrincipal AppCaller`, 관리자는 지금의 세션 | Spring 표준 길을 쓴다 |
| 관리자 화면 `/admin/site/…` 서버 템플릿 + `RenderAdmin`·`Done`·`ReauthField` | SPA 화면 `/admin/site/*`(컴파일 때 붙임) + `/api/admin/site/**` API. 알림·확인 창·재확인은 코어 React 부품 | 관리자가 SPA 다(D-1). 「사이트 코드가 관리자 출처에서 돈다」는 신뢰 경계는 같다(빌드한 사람의 코드) |
| A-213·A-215 가 코어 실행 파일에도 있다 | 확장이 있을 때만 있다 | 코어만 쓰는 설치의 동작 변화를 0 으로 둔다 |
| A-213 `/admin/settings/api`, A-215 `/admin/settings/sms` | `/admin/app-api`, `/admin/sms` | 이 저장소 관리자 주소 관례(`/admin/mail`·`/admin/social`) |
| `EndSessions` 는 사이트 관리자 화면 안에서만 | `AppSessions.endAll` 빈, 부르는 곳을 가리지 않는다 | 작업 로그는 부르는 사이트 처리기가 `SiteAdminTools.log` 로 남긴다. 막을 대상이 사이트 자신의 코드다 |
| 상한기는 토큰 버킷(하루 10통 = 첫 24시간 최대 약 20통) | 지금의 고정 창 상한기(창 경계에서 두 배까지, 하루 창은 UTC 0시) | 이 저장소의 상한기 하나를 쓴다. 최악 통수는 원문과 같은 크기다 |
| 사이트 처리기 패닉 → 500 | 처리기 예외 → 500 Problem | 언어 차이 |
| 사이트 화면 브라우저 시험(`make ui`·Chrome) | 컴포넌트 시험 + API 시험. 실제 브라우저는 미실행 | CI 에 사이트 실행 jar 가 없다(8절) |

## 6. 사용자만 할 수 있는 것

- 네이버 클라우드 가입과 SENS 프로젝트 만들기(서비스 ID), 발신번호 등록(SENS 콘솔에 등록한 번호만 쓸 수 있다 — 확인: SENS 문서 `from` 행), API 인증키 발급(SENS 만 쓰는 하위 계정을 권한다), 요금 관리.
- 실제 문자 한 통 시험: 운영자 키로 A-215 시험 발송 단추를 누르고 결과를 기록한다. 키는 저장소에 넣지 않는다.
- 사이트 저장소(예: 인부 관리)와 Flutter 앱 만들기. 앱에 넣는 앱 키는 비밀이 아니다(원문 지배 원칙 5).
- 선택: `.github/` 에 사이트 예제 빌드 단계를 더할지 승인한다(8절). Maven Central 등 원격 저장소 게시는 사용자 계정·서명이 필요해 만들지 않는다(7절).

## 7. 만들지 않는 것

- 원문 §1 「하지 않는 것」 전부: 인부 관리 자체, 실행 중에 확장을 읽어 들이기(로더·WASM), 코어 사건 훅, 웹 회원과 앱 계정 잇기, CORS, 문자 업체를 화면에서 고르기, 푸시.
- Maven 원격 저장소 게시(Central·GitHub Packages)와 flatten 플러그인. 필요해지면 이 문서에 절을 더한다.
- 서버 템플릿 관리자 화면(`RenderAdmin`), 서버가 내려준 정의로 그리는 폼(CRUD 자동 생성기).
- 사이트 표의 JPA 엔티티, Java 사이트 마이그레이션, 사이트 Flyway 정보의 A-602 표시.
- 문자 발송 통수를 DB 로 세기(원문 §8 「비용이 문제되면」 단계). 메모리 상한기의 한계는 3.3 에 적었다.

## 8. `.github/`

- **필수 수정 없음.** 시험 고정물이 `src/back/src/test` 에 있어 지금의 `./mvnw -B test` 가 돌린다. 새 OpenAPI 경로는 지금의 차이 검사가 본다. 프런트는 지금의 `npm test`·`typecheck`·`build` 다.
- **선택(사용자 승인 필요):** `backend` 작업에 `mise run site-example` 한 단계를 더한다. 이유: 밖 저장소 모양의 빌드(`plain` jar 소비, 판 결정, `ONDOLITHJ_SITE=1` 프런트 빌드)가 깨지면 PR 에서 알게 된다(원문 §13 「코어 CI 가 먼저 안다」).
  권한·트리거·Action 은 바꾸지 않는다. 승인 전에는 이 확인이 로컬뿐이다.
