# Phase 1-D 테마 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 운영자가 활성 테마를 바꾸면 **재빌드·재시작 없이** 모든 공개 화면의 색·글꼴·간격·모서리·머리글/메뉴 모양이 바뀐다(D-1 (가)). 테마는 닫힌 어휘로 된 JSON 선언(내장 둘 + 사용자 정의)이고 서버가 저장·내보낼 때 검증하며 SPA 가 한 번 더 걸러 `<html>` 에 적용한다. 깨진 값은 기본 테마로 대체되고, 공개 응답은 세션에 따라 달라지지 않는다. 페이지마다 모양 셋(FR-404)을 고르고, 운영자는 `/admin/themes` 에서 테마를 보고 켜며, 개발자는 선언 파일을 올려 미리 본다.

**Architecture:**
- 서버: `shared/ThemeSpec`(선언 검증·정규화·대비, 순수 함수), `shared/Themes`(내장 둘·활성 해결·`requires`·대체), 공개 `ops/SiteController` 가 `/api/site` 에 `theme` 을 싣고(질의 1~2), 관리 `admin/ThemesController`(목록·활성·상세·업로드·삭제). 저장은 V8 `themes` 표 + `settings.theme.active`.
- 프런트: `features/site/applyTheme.ts` 한 파일이 `<html>`(또는 미리보기 상자)에 색(`setProperty`)·열거형(`data-*`)·`dark` 클래스를 쓰고 되돌린다. `PublicShell` 이 마운트된 동안만 적용한다. 열거형 규칙은 `index.css` 의 속성 선택자, 레이아웃은 같은 DOM 의 클래스 전환(`SiteHeader`·`SiteFooter` 표시 부품), 오류는 경계 하나.
- 관리: `ThemesPage` 한 화면(A-202 목록·켜기, A-203 올리기·지우기, 미리보기).
- **세 PR 로 나눈다**(한 계획 파일, PR 경계는 아래 「▶ PR 경계」): 1-D1 토큰 → 1-D2 레이아웃·페이지 모양·오류 경계 → 1-D3 관리 화면·문서.

**Tech Stack:** Spring Boot 4.1.2, Java 25, PostgreSQL 18, jsonb, React 19.3.1, React Router 8.5.1, TanStack Query 5.107.1, Tailwind 4.3.5, Vitest(jsdom), Playwright(빌드 산출물 + CSP). 판은 스펙 1절 그대로이고 **새 의존성은 없다**(스펙 결정 18).

**Spec:** `docs/superpowers/specs/2026-12-04-phase1d-theme-design.md` — **15절 결정과 16절 「사용자 확인 필요」(임시 기본값)가 다른 절보다 우선한다.** 표(3절 어휘, 8.1 벡터, 9절 대비, 12절 FR 대조, 13절 D86)는 베끼지 않고 절 번호로 가리킨다.

**메모리 측정은 Phase 1 이 끝난 뒤 한 번에 한다**(사용자 지시 2026-12-03). 이 계획에 측정 Task 는 없다. 빌드의 chunk kB 기록은 측정이 아니라 빌드 출력이다.

## Global Constraints

이어받는 것(1-C4 계획 그대로):
- 저장소는 PUBLIC 이다. 실제 메일·홈 경로·비밀을 쓰지 않는다. 시험 값은 누가 봐도 가짜로(`*@ondolith.test`, `…-pass-…`, `evil.example`, 테마 키 `ocean`, 색 `#0b5cad`).
- TDD. 실패를 눈으로 본 뒤 구현한다. 단언 완화·skip 은 금지다. 처음부터 통과하는 시험은 구현을 잠시 깨뜨려(변이) Red 를 한 번 보고 되돌린다.
- 무거운 작업(빌드·Testcontainers·브라우저)은 한 번에 하나만, `nice -n 19`. Java 명령은 `mise x --`.
- 시험 명령
  - 백엔드 한 클래스: `cd src/back && nice -n 19 mise x -- ./mvnw -q -B test -Dtest=<클래스>`
  - 프런트: `cd src/front && npx vitest run <경로>`, 타입 `npm run typecheck`
  - E2E 한 파일: `cd src/front && nice -n 19 npx playwright test e2e/<파일> -g "<이름>"`
  - 셸: `for t in tests/*.test.sh; do bash "$t" || exit 1; done`
  - 전체: `nice -n 19 mise run test`, `mise run e2e`
- 시험 HTTP 는 `127.0.0.1`. 마이그레이션은 앞으로만 간다 — 새 파일은 V8·V9·V10 이다(`ls src/back/src/main/resources/db/migration` 이 V1~V7 인지 시작 전에 본다).
- 오류는 Problem Details, JSON 은 snake_case, 422 는 최상위 `errors{칸: 메시지}`, 404·409 `detail` 은 코드 상수다. `operation_logs` 는 시험도 비울 수 없다 — 행 단언은 새 계정으로 증분으로. 기록기를 부르는 처리기에 `@Transactional` 을 달지 않는다.
- **API 모양을 바꾸는 커밋은 같은 커밋에서** `OpenApiFileTest` 를 고치고 `src/front/openapi.json`·`src/front/src/shared/api/schema.d.ts` 를 다시 만든다(`OpenApiFileTest` 실행 → `cd src/front && npm run gen:api`).
- 권한을 심는 마이그레이션은 `enum Permission` 에 같은 커밋으로 더한다(아니면 기동 점검이 멈춘다). 처리기가 없는 권한을 심지 않는다 — V8 은 1-D1 의 처리기와, V10 은 1-D3 의 처리기와 같은 PR 이다.
- 빌드 출력·grep 결과 같은 작업 파일은 저장소 밖 스크래치 폴더에 두고 끝나면 지운다. 만든 컨테이너·볼륨은 끝에 정리한다.

1-D 에서 정한 것(스펙 그대로):
- **`<html>`·미리보기 상자를 만지는 코드는 `features/site/applyTheme.ts` 한 파일**이다. `setProperty`(색 일곱 키, 한 `for` 안 한 줄)·`dataset`·`classList` 만. `setAttribute(`·`style=`·`style={`·`cssText`·`adoptedStyleSheets`·`createElement(` 는 어디서도 쓰지 않는다(html-sinks 가 강제).
- 색은 `^#[0-9a-f]{6}$` 만 서버(저장·내보낼 때)·프런트(적용)가 받는다. 업로드만 대소문자를 받아 소문자로 정규화한다. 열거형은 이름만 오고 글꼴·길이 값은 프런트 표·`index.css` 에 있다.
- `/api/site` 는 `Actor`·세션을 받지 않는다. `no-store`. 질의: 내장 1·사용자 정의 2.
- 깨진 선언은 **200 + 기본 테마**이고 요청마다 로그를 남기지 않는다.
- 상수: 사용자 정의 테마 20개(새 키에만, 이미 있는 키 덮어쓰기는 허용, 잠금 아래 코드로 센다, `ponytail:`), 테마 쓰기 advisory 잠금 `THEME_LOCK`(활성 교체·업로드·삭제), FOUC 가림 상한 2000 ms(`ponytail:`), 이름·저자 50자, 정규화 정의 4096 B CHECK.
- 고정 문구
  - API: 422 `errors.<경로>`(예 `colors.primary`·`layout.header`·`format`·`key`·`name`·`template`)의 문구는 코드 상수. `errors.key` 「테마는 20개까지 둘 수 있습니다」·「사용할 수 없는 테마입니다」, 409 「사용 중인 테마는 덮어쓸 수 없습니다」·「내장 테마는 덮어쓸 수 없습니다」·「사용 중인 테마는 지울 수 없습니다」, 404 「테마를 찾을 수 없습니다」
  - 화면: 관리자 메뉴 「테마」(「메뉴」 뒤), h2 「테마」, 섹션 「테마 목록」·「테마 올리기」, 단추 「켜기」·「미리보기」·「삭제」·「올리기」, 상태 「사용 중」·「선택됨」·「깨짐」·「코어 버전 필요」, 경고 「개발 빌드라 요구 버전을 비교하지 않습니다」, 알림 「테마를 켰습니다」·「테마를 올렸습니다」·「테마를 지웠습니다」
  - 오류 경계: 「화면을 표시하지 못했습니다. 새로 고침하세요」
  - 작업 로그 이름표: 「테마 교체」·「테마 올리기」·「테마 지우기」, 페이지 모양 라벨 「페이지 모양」(값 표시 이름 `기본`·`넓게`·`가운데`)

## 스펙과 다르게(또는 스펙이 침묵해서) 정한 것

1. **탐침이 첫 Task 다**(Task 1). CSSOM 추정이 틀리면 개발 에이전트가 고치지 않고 **멈춰 보고**한다(스펙 결정 7 대안은 설계 담당 몫).
2. **`ThemeSpec.parse` 는 `JsonNode` 를 직접 받는다**(레코드 바인딩이 아니라) — 모르는 키를 거부하고 경로별 오류를 만들기 위해서다. Spring Boot 의 Jackson 기본은 모르는 키를 무시하므로 레코드로는 못 거른다(구현 때 `application.properties` 의 `fail-on-unknown-properties` 설정을 먼저 읽어 확인한다).
3. **`SettingRepository`·`Setting` 이 `SiteController` 에서만 쓰였다면** `SiteController` 를 `JdbcClient` 한 질의로 바꾼 뒤 남는 고아를 이 PR 이 지운다(내 변경이 만든 고아만). 다른 사용처가 있으면 그대로 둔다(Task 4 Step 1 에서 grep).
4. **`GET /api/admin/themes` 는 정의를 함께 읽는다**(스펙 13절 7.1) — `state` 를 계산하려면 선언을 검증해야 한다.
5. **E2E 에서 테마 준비는 API 가 아니라 SQL 로**(`stack.sql`) 사용자 정의 행을 넣는다(1-D1·1-D2). 1-D3 이 올리기 화면을 만든 뒤에야 화면으로 올린다.

## Review Focus

1. **jar·프런트 판 어긋남** — 서버가 모르는 열거형(`font: "future"`)을 내도 프런트가 기본으로 그리고 `data-font` 가 표 밖 값을 갖지 않는다. Task 6 시험.
2. **FOUC 표지가 기존 두 시험을 바꾸지 않는다** — 「메뉴_응답을_기다리는_동안에도_본문_h1_이_보이고_초점이_h1_에_있다」·「사이트_정보를_기다리는_동안에도_바닥글에_p_가_없다」가 **수정 없이** 통과한다. 고쳐야 한다면 방식이 틀렸다는 신호다(Task 7).
3. **공개 ↔ 관리자 오가기** — `/` → `/admin` → `/` 를 반복해도 `/admin` 에서 `<html>` 에 `style`·`data-*`·`dark` 가 없고, 공개로 돌아오면 다시 있다(정리 함수). Task 7·8.
4. **깨진 선언** — 요청마다 로그가 늘지 않고 200 이다. 네 종 + `format: 2`. Task 4.
5. **업로드 정규화** — 대문자로 올린 색이 소문자로 저장돼 내보낼 때(소문자만 받는 모드)에서 깨지지 않는다. Task 17.
6. **`AdminGate` 경고** — `ThemesPage` 를 더하기 전에 `RichEditor` 를 떼고, 빌드의 「larger than 500 kB」 0줄. Task 16·20.

---

### 시작 전: 기준선

- [ ] **Step 1: 브랜치·트리** — `git status`(깨끗), `git branch --show-current` = `feat/phase1d-theme`, `git log --oneline -1` 이 main `61b231d` 위에 있다. 앞선 결정·계획·스펙이 이미 이 브랜치에 있다. rebase·reset 하지 않는다.
- [ ] **Step 2: 새 의존성 없음 확인** — `git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 이 비어 있다. 비어 있지 않으면 멈추고 보고한다.
- [ ] **Step 3: 번호·판** — `ls src/back/src/main/resources/db/migration` 이 V1~V7. `cd src/front && npm ci` 뒤 스펙 1절의 판이 같은지 `npm ls react react-router vite @tanstack/react-query tailwindcss @playwright/test` 로 본다.
- [ ] **Step 4: 기준선 빌드** — `cd src/front && nice -n 19 npm run build` 의 `index-*.js`·`AdminGate-*.js`·공유 chunk 크기와 「larger than 500 kB」 줄 수를 스크래치에 적는다. 기대: 공개 321.65 kB·`AdminGate` 494.37 kB·경고 0줄(1-C4 최종 기록). 다르면 그 값을 새 기준선으로 기록한다.

---

## ▶ PR 1-D1 — 토큰·전달·적용·FOUC·검증

### Task 1: CSSOM·CSP 탐침 (스펙 1절, 17절 1·2, 8.4)

**Files:**
- Create: `src/front/e2e/csp-style.spec.ts`

**Interfaces:**
- Consumes: `e2e/stack.ts` 의 `test`·`expect`(자동 `guard`: 받지 않은 CSP 위반·대화상자 0), Playwright 설정(빌드 산출물 + `<meta>` CSP).
- Produces: 시험 셋. 이 시험은 지우지 않는다 — **「CSP 가 실제로 걸려 있다」의 회귀 시험**이 된다.

- [ ] **Step 1: 시험 쓰기**(jar 없이: 기존 lazy 실패 E2E 처럼 `await offline(page)`(`e2e/stack.ts`, `/api/*` 를 모의)를 먼저 부르고 `page.goto("/")` — 프록시 오류에 기대지 않는다. 빌드 `index.html` 의 `<meta>` CSP 가 걸린 문서에서 본다)
  - `setProperty_로_쓴_사용자_정의_속성은_적용되고_위반이_없다`: `page.evaluate` 로 `document.documentElement.style.setProperty("--probe", "#123456")` → 같은 호출의 `getComputedStyle(document.documentElement).getPropertyValue("--probe").trim()` 이 `#123456`. 끝에 `guard` 가 위반 0 을 단언한다.
  - `setProperty_는_값을_한_선언으로_가둔다`: `"#123456;}body{display:none"`·`"url(//evil.example/a)"` 를 `--probe2` 에 `setProperty` 한 뒤 `getPropertyValue` 가 그 문자열 그대로이거나 빈 문자열이다(어느 쪽이든 `body` 의 `getComputedStyle(...).display` 는 `none` 이 아니다). **관찰한 갈래를 시험 이름 아래 주석에 적는다**(스펙 17절 2).
  - `setAttribute_style_은_CSP_에_막힌다`: `guard.allow` 로 `directive` 가 `style-src-attr` 인 위반만 받아 두고 `document.documentElement.setAttribute("style", "color:red")` → 위반 이벤트가 1건 이상 모였다(`guard.violations`), `getComputedStyle(...).color` 가 빨강이 아니다.
- [ ] **Step 2: 실행** — 이 Task 는 구현이 없다. 세 시험이 통과하면 추정이 확인된 것이다. **첫째가 실패하면(`--probe` 가 안 보이거나 위반이 생기면) 멈추고 설계 담당에게 보고한다**(스펙 결정 7). 셋째가 통과하지 않으면(위반이 없다) CSP 가 걸려 있지 않다는 뜻이다 — 이것도 멈춰 보고한다.
- [ ] **Step 3: 변이** — 셋째 시험의 `setAttribute` 를 `style.setProperty("color","red")` 로 바꾸면 위반 0 이라 Red 가 된다(CSP 가 속성만 막는다는 것의 증거). 되돌린다.
- [ ] **Step 4: 기록** — Step 2 에서 본 갈래를 스펙 17절 1·2 에 한 줄로 적고 커밋 `테마 1: CSSOM 쓰기와 style 속성에 대한 CSP 탐침 시험`

### Task 2: V8 `themes` 표와 `theme.view`·`theme.activate` (스펙 4절)

**Files:**
- Create: `src/back/src/main/resources/db/migration/V8__themes.sql`
- Modify: `src/back/src/main/java/dev/ondolithj/auth/Permission.java`
- Modify(시험): `MigrationTest`, `RolesApiTest`, `MeTest`, `SystemApiTest`

**Interfaces:**
- Produces: 표 `themes(key text PK CHECK ^[a-z][a-z0-9-]{0,31}$, definition jsonb NOT NULL CHECK (jsonb_typeof(definition)='object' AND pg_column_size(definition) <= 4096), created_at, updated_at)`. 권한 행 `theme.view`·`theme.activate` 와 operator 부여. `Permission.THEME_VIEW("theme.view", false)`·`THEME_ACTIVATE("theme.activate", false)`(`MENU_MANAGE` 뒤).
- 이 Task 뒤 기동 로그에 「어느 API 도 쓰지 않는 권한」 WARN 이 난다(Task 5 가 없앤다). 이 WARN 을 실패로 보는 시험은 없다(1-C4 Task 1 과 같다, 확인: `GuardCheck` 의 `log.warn` 뿐).

- [ ] **Step 1: 실패하는 시험** — `MigrationTest`: 버전 목록에 `"8"`, 권한 수 16 → 18(1-C4 가 「V5 시험이 head 까지 올린다」고 적은 숫자 — 이 줄을 찾아 고친다), **Red** `V8_이_themes_표와_CHECK_를_만든다`: 키 형식 위반(대문자·33자·`_`·빈 값)·`definition` 이 배열·4097 B 이상 → `SQLException`, 정상 행 INSERT, `theme.view`·`theme.activate` 가 operator 에만 있고 editor·member·anonymous 에 없다. `RolesApiTest` operator 권한 `containsExactly` 에 두 키, `MeTest` operator `can["theme.view"]`·`["theme.activate"]` true·editor false, `SystemApiTest` A-602 버전 목록.
- [ ] **Step 2: Red** — `-Dtest='MigrationTest,RolesApiTest,MeTest,SystemApiTest'`.
- [ ] **Step 3: 구현** — V8, `Permission` 두 줄.
- [ ] **Step 4: Green** — 같은 명령 + 백엔드 전체(권한 수를 세는 다른 시험이 Task 5 까지 숨지 않게 — 1-C4 가 `SystemApiTest` 를 전체 시험에서 발견한 전례).
- [ ] **Step 5: 커밋** `테마 2: V8 themes 표와 theme.view·theme.activate 권한(operator)`

### Task 3: `ThemeSpec` — 선언 검증·정규화·대비 (스펙 3·8.1·9절)

**Files:**
- Create: `src/back/src/main/java/dev/ondolithj/shared/ThemeSpec.java`, `src/back/src/test/java/dev/ondolithj/shared/ThemeSpecTest.java`, `src/back/src/test/resources/theme/themes.json`

**Interfaces:**
- Produces(순수 함수, DB·Spring 없음)
  - `record Colors(String background, foreground, muted, mutedForeground, primary, primaryForeground, border)`, `record Layout(String header, String menu)`, `record Resolved(String key, String base, Colors colors, String font, String density, String radius, Layout layout)`(`colors` null 허용), `record Declaration(String name, String author, String version, String requires, Resolved resolved)`
  - `sealed interface Result permits Ok, Err` — `Ok(Declaration)`, `Err(Map<String,String> errors)`(경로 → 고정 문구)
  - `static Result parse(JsonNode in, boolean upload)` — `upload=true` 는 색 대소문자를 받아 소문자로 정규화, `false`(저장값을 내보낼 때)는 소문자만. 모르는 키·형·열거형·정규식·길이(이름·저자 50, 키 형식)·필수·`colors` 7개 한 벌·`format`==1·`requires`·`version` 형식·대비(9절 여섯 짝) 를 한꺼번에 모아 오류 지도로.
  - `static String toJson(Declaration)` — 정규화된 JSON(키 순서 고정). `static JsonNode`… 필요하면 `ObjectMapper` 는 호출자가 넘긴다.
  - `static double contrast(String hexA, String hexB)`, `static boolean requiresMet(String requires, String coreVersion)`(코어 버전이 `dev` 로 시작하면 true, 형식이 틀린 요구는 false)
  - 상수: 열거형 목록(글꼴 4·간격 3·모서리 4·머리글 2·메뉴 2). (내장 키 상수는 `Themes`(Task 4)에 둔다 — 검증기는 키 **형식**만 본다.)
- `themes.json` 꼴: `{"hex": {"allow": [...], "reject": [...]}, "declarations": [{"id", "json", "ok": true|false, "errors": ["colors.primary", ...]}], "contrast": [{"a","b","ratio_min": 4.5, "ok": …}]}` — 서버 시험과 프런트 시험이 같은 파일을 읽는다(스펙 8.1).

- [ ] **Step 1: 실패하는 시험** — `themes.json` 을 먼저 쓴다: 8.1 의 거부 벡터 전부(`url(`·`;}`·`@import`·이름 색·`rgb(`·4자리·7자리·`#ggg000`·끝 개행·끝 공백·`/**/`·NUL·`\`·`var(`·`inherit`·`calc(`·빈 문자열·숫자·`null`·배열)와 허용 벡터(`#000000`·`#ffffff`·`#0b5cad`). 선언 케이스: 정상(내장 꼴 `{format,key,name,base}`만, 색 7개 한 벌 포함, 전부 열거형 바꾼 것), 오류(색 6개·알 수 없는 키 `screens`·`logo`·`css`·`js`·`format` 2·`format` 문자열·키 33자·이름 51자·이름 공백만·이름에 제어 문자·`base` 가 `blue`·`font` 가 `comic`·`layout.header` 가 `left`·`requires` 가 `1.2`·`version` 이 `v1`·최상위가 배열·키 1000개). 대비: `#ffffff`↔`#000000` = 21, 경계 쌍 4.49 거부·4.5 허용, 3.0 경계(`primary`↔`background`).
  - `ThemeSpecTest` 시험: 모든 허용·거부 선언·벡터(`.as(id)`), 대문자 업로드 `#0B5CAD` → 소문자 저장·**같은 값을 `upload=false` 로 읽으면 거부**(내보낼 때 모드), 오류가 **한꺼번에 경로별**로 나오는지(둘 이상 틀린 선언), `requiresMet`(`0.1.0` ≤ `0.1.0` 통과·`0.2.0` > `0.1.0` 실패·`dev` 통과·`1.2` 실패), `toJson` 이 같은 입력에서 같은 문자열(결정적)이고 4096 B 이하.
- [ ] **Step 2: Red** — `-Dtest=ThemeSpecTest` 가 클래스 없음으로 실패 → 최소 뼈대(모든 `parse` 가 `Err`)로 컴파일시키면 허용 케이스에서 **옳은 이유로** 실패하는지 본다.
- [ ] **Step 3: 구현**.
- [ ] **Step 4: Green**.
- [ ] **Step 5: 변이** — 색 정규식의 `{6}` 를 `{3,6}` 으로(4자리 벡터가 통과해 Red), 대비 임계 4.5 → 4.0(경계 쌍 Red), 묶음 규칙(색 7개 한 벌) 제거(6개 케이스 Red), 모르는 키 거부 제거(`screens` Red), 대문자 정규화 제거(대문자 허용 케이스 Red). 하나씩 Red 를 보고 되돌린다.
- [ ] **Step 6: 커밋** `테마 3: ThemeSpec 선언 검증·정규화·대비와 공유 벡터 파일`

### Task 4: `Themes`·`/api/site` 확장 — 내장·해결·대체·질의 수 (스펙 5.1)

**Files:**
- Create: `src/back/src/main/java/dev/ondolithj/shared/Themes.java`, `src/back/src/test/java/dev/ondolithj/ops/SiteThemeApiTest.java`
- Modify: `src/back/src/main/java/dev/ondolithj/ops/SiteController.java`, `src/front/openapi.json`·`src/front/src/shared/api/schema.d.ts`(생성)
- Modify(시험): `OpenApiFileTest`

**Interfaces:**
- Consumes: `ThemeSpec`(Task 3), `JdbcClient`, `ObjectProvider<BuildProperties>`(`HealthController` 꼴, 없으면 `dev`).
- Produces(`Themes`, `@Component`, 두 컨텍스트 중 운영에만)
  - `static final Resolved DEFAULT`(`base: light`, 색 null, 기본 열거형) / `DARK`(`base: dark`), `static final Set<String> BUILTIN_KEYS = {"default","dark"}`, `static final long THEME_LOCK`(활성 교체·업로드·삭제가 `pg_advisory_xact_lock` 에 쓰는 상수 — 1-C4 `TREE_LOCK` 4160283911507·Flyway 키 77431708279161 과 다른 값, 구현 때 확인).
  - `Resolved effective(String activeKey)` — 내장이면 그것, 아니면 행 읽기(`SELECT definition FROM themes WHERE key = ?`) → `ThemeSpec.parse(…, false)` 실패·`format` 초과·`requires` 미달이면 `DEFAULT`. **로그 없음.**
  - `record Row(String key, String name, String author, String version, boolean builtin, String state)` 와 `List<Row> list()`·`String state(JsonNode def)`(`ok`·`invalid`·`requires`) — Task 5 가 쓴다.
- Produces(`GET /api/site`): `Site(String name, String type, SiteTheme theme)`; `SiteTheme(key, base, colors(nullable), font, density, radius, layout)`. `@Schema(nullable = true)` 는 `colors` 에(스펙 17절 9). **질의**: `SELECT key, value FROM settings WHERE key IN ('site.name','site.type','theme.active')` 한 번, 사용자 정의일 때만 `themes` 한 번.

- [ ] **Step 1: 구현 전 확인** — `grep -rn "SettingRepository" src/back/src` 로 사용처를 본다(계획 「다르게 정한 것」 3). `SiteController` 만 쓰면 바꾼 뒤 `Setting`·`SettingRepository` 를 지운다.
- [ ] **Step 2: 실패하는 시험** — `SiteThemeApiTest`(Testcontainers, `pg_stat_statements` 로 올린다 — `MenusApiTest` 꼴)
  - `테마_설정이_없으면_default` (완료 기준 1: 본문의 `theme` 이 기본값 그대로)
  - `내장_dark_를_켜면_base_dark_이고_색은_null`
  - `사용자_정의_테마는_해결된_값으로_나간다`(SQL 로 행 삽입 → 활성: 색 7개·열거형·`layout`)
  - `깨진_선언은_모두_default_이고_200_이고_로그가_늘지_않는다` — `@ParameterizedTest`: 모르는 키(`screens`)·색 `#fff;}body{display:none}`·대비 4.49 쌍·`requires` `99.0.0`·`format` 2·`definition` 이 JSON 배열(CHECK 를 지나려면 객체여야 하므로 이 경우는 `jsonb_typeof` 위반 → 시험에서 CHECK 가 막음을 단언하고 건너뜀)·**활성 키가 행이 없는 이름** 포함. 로그는 `OutputCaptureExtension` 으로 요청 전후 라인 수 비교.
  - `쿠키가_있어도_없어도_본문이_바이트까지_같다`(익명·operator·admin 쿠키, 사용자 정의 활성)
  - `Cache_Control_에_no_store`(200 단언이 먼저)
  - `질의_수는_내장_1_사용자_정의_2_테마_수와_무관` — 사용자 정의 20개가 있어도 같다
- [ ] **Step 3: Red** — `-Dtest=SiteThemeApiTest`: `theme` 칸이 없어 실패(옳은 이유).
- [ ] **Step 4: 구현** — `Themes`, `SiteController`(한 질의), OpenAPI 재생성.
- [ ] **Step 5: Green** — 같은 명령 + `OpenApiFileTest` + `cd src/front && npm run gen:api && npm run typecheck`.
- [ ] **Step 6: 변이** — 내보낼 때 재검증 줄 제거(깨진 선언이 그대로 나가 Red), `no-store` 응답 변이, `theme.active` 질의를 `findById` 로 되돌려 질의 수 Red, `Actor` 를 받게 해 바이트 일치 Red(되돌린다).
- [ ] **Step 7: 커밋** `테마 4: /api/site 에 해결된 테마를 싣고 깨진 선언은 default 로 대체`

### Task 5: 관리 API — 목록·활성 교체 (스펙 5.2 1-D1 둘)

**Files:**
- Create: `src/back/src/main/java/dev/ondolithj/admin/ThemesController.java`, `src/back/src/test/java/dev/ondolithj/admin/ThemesApiTest.java`
- Modify: `src/back/src/main/java/dev/ondolithj/shared/OperationLog.java`(`Action` 하나: `THEME_ACTIVATE`), `src/front/openapi.json`·`schema.d.ts`(생성)
- Modify(시험): `auth/ReauthTargetsTest`(`NOT_TARGETS` 에 `POST /api/admin/themes/active`), `OpenApiFileTest`

**Interfaces:**
- Consumes: `Themes`(Task 4), `Permission.THEME_VIEW`·`THEME_ACTIVATE`, `OperationLog.record`, `ClientIp.of`, `FieldErrors`, `Refused`.
- Produces
  - `GET /api/admin/themes` `@AdminPermission(THEME_VIEW)` → `ThemeList(List<ThemeRow> items, String activeKey, String effectiveKey, boolean devBuild)`. 내장 둘 + 사용자 정의, 정렬 내장 먼저·키 순.
  - `POST /api/admin/themes/active` `@AdminPermission(THEME_ACTIVATE)` 본문 `ActivateInput(String key)` → 204. 키 형식 위반·없는 키 404, 선언이 `ok` 가 아니면 422 `errors.key`. **`TransactionTemplate` 안에서 `pg_advisory_xact_lock(THEME_LOCK)` 을 먼저 잡고**(스펙 5.2 — 지워진 키가 활성이 되는 경쟁 차단) 키 존재·`state=ok` 를 본 뒤 UPSERT 한 문장(`INSERT … ON CONFLICT (key) DO UPDATE … WHERE settings.value IS DISTINCT FROM EXCLUDED.value RETURNING key`)이 돌려준 때만 커밋 뒤 기록(`target_id` = 키, 요약 `""`). 설정 API(`/api/admin/settings`)는 바꾸지 않는다.
  - 로그 이름표는 Task 19 가 화면에서 더한다(`OplogPage`) — 이 Task 는 서버만.

- [ ] **Step 1: 실패하는 시험** — `ThemesApiTest`
  - 권한 표: 익명 401, CSRF 없음 403, editor·`admin.access` 만 403, operator 허용(`theme.view`/`theme.activate`), admin 허용
  - `목록은_내장_둘과_사용자_정의를_보인다_상태_열이_맞다`(정상·깨짐·`requires` 초과 행)
  - `활성이_깨졌으면_active_key_와_effective_key_가_다르다`
  - `dark_로_바꾸면_204_이고_theme_active_가_바뀌고_기록이_한_줄`, `같은_값으로_다시_켜면_기록이_늘지_않는다`
  - `없는_키는_404_깨진_테마는_422_errors_key`, `형식이_틀린_키는_DB_에_가지_않고_404`
  - `설정_API_로는_테마를_못_바꾼다`(`POST /api/admin/settings` 본문에 `theme` 칸을 실어도 `theme.active` 불변 — 고정 레코드, D86 2.5)
  - 활성 교체 뒤 같은 요청에서 `/api/site` 의 `theme.key` 가 바뀐다(재시작 없음, FR-303)
- [ ] **Step 2: Red** — `cd src/back && nice -n 19 mise x -- ./mvnw -q -B test -Dtest=ThemesApiTest` → Expected: 컨트롤러가 없어 목록·활성 요청이 404 로 실패한다(권한 표 시험도 401/403 이 아니라 404). 컴파일은 된다.
- [ ] **Step 3: 구현** — `ThemesController`, `OperationLog.Action.THEME_ACTIVATE`.
- [ ] **Step 4: Green** — 같은 명령, 그 뒤 `-Dtest='ReauthTargetsTest,OpenApiFileTest,MeTest'` 와 백엔드 전체. Expected: 실패 0.
- [ ] **Step 5: 변이** — 활성 처리기의 `@AdminPermission` 을 `THEME_VIEW` 로(operator 말고 view 만 가진 역할 시험 Red), 로그 조건에서 `IS DISTINCT FROM` 제거(재교체 기록 Red), 목록 `state` 계산 제거.
- [ ] **Step 6: 커밋** `테마 5: 테마 목록·활성 교체 API(theme.view·theme.activate)와 작업 로그`

### Task 6: 프런트 적용기 `applyTheme` + 싱크 규칙 (스펙 6.1·6.2·8.2·8.3)

**Files:**
- Create: `src/front/src/features/site/applyTheme.ts`, `applyTheme.test.ts`
- Modify: `src/front/src/index.css`(속성 선택자 규칙), `src/front/src/test-vectors.ts`(`themes.json` 읽기), `tests/html-sinks.test.sh`

**Interfaces:**
- Produces
  - `export function applyTheme(root: HTMLElement, t: SiteTheme | undefined): () => void` — 스펙 6.2 표 그대로. `t` 가 없으면 기본(아무것도 안 씀). 돌려주는 함수는 쓴 것을 모두 지운다.
  - 표 상수 `FONTS`·`DENSITIES`·`RADII`(이름 목록), `COLOR_VARS`(파생 표), `HEX = /^#[0-9a-f]{6}$/`.
- `index.css` 규칙: `[data-font="system"|"serif"|"mono"]`(`font-family`), `[data-density="compact"|"relaxed"]`(`--spacing`), `[data-radius="none"|"small"|"large"]`(`--radius`). `sans`·`normal`·`medium` 은 규칙이 없다(기본). 레이어 밖에 둔다(스펙 17절 5).
- `SiteTheme` 형은 생성 타입(`components["schemas"]["SiteTheme"]`)에서 가져온다.

- [ ] **Step 1: 싱크 규칙 먼저(Red)** — `tests/html-sinks.test.sh` 에 고정 입력 셋: ① `features/site/Other.tsx` 에 `el.style.setProperty(` 가 있으면 실패 ② `applyTheme.ts` 의 첫 `setProperty` 통과 ③ 둘째 `setProperty` 실패 ④ `setAttribute(`·`cssText`·`adoptedStyleSheets`·`style={`·`style=`·`createElement(` 각 1건이 어느 파일이든 실패(`applyTheme.ts` 포함). `NAMES` 에 이 이름들을 더하고 예외 표에 `features/site/applyTheme.ts|setProperty|1|…`(스펙 8.3). 시험을 먼저 돌려 Red(이름이 아직 없어 ①이 통과해 버림)를 확인한 뒤 `NAMES`·예외를 더해 Green. 마지막 줄의 실제 `src` 검사가 통과해야 한다(지금 `src` 의 해당 이름은 0회).
- [ ] **Step 2: 실패하는 시험** — `applyTheme.test.ts`(jsdom)
  - `themes.json` 의 hex 허용 벡터는 `setProperty` 로 들어가고(`root.style.getPropertyValue`), 거부 벡터는 **하나도** 들어가지 않으며 그 변수는 비어 있다(짝 시험, 변이 방지로 전수).
  - `color_파생이_표대로`(`background` 가 `--background`·`--card`·`--popover` 셋 모두)
  - `colors_가_null_이면_색을_쓰지_않는다`, `base_dark_는_dark_클래스`, `theme_가_undefined_이면_기본`(기존 `offline()` 모의 `/api/site` 에는 `theme` 칸이 없다 — 스펙 17절 15)
  - **모르는 열거형은 기본**: `font: "future"` → `data-font` 없음(또는 기본), `density`·`radius` 도(Review Focus 1)
  - `root_에_style_속성이_없다`(색이 없는 테마) / 색이 있으면 `setProperty` 로만(`root.getAttribute("style")` 은 jsdom 이 직렬화하므로 **`el.style` 길이와 `--`로 시작하는 속성만**인지 본다)
  - `돌려준_함수가_모든_흔적을_지운다`(`style` 속성·`data-*`·`dark` 모두)
  - `미리보기_상자에도_같은_함수`(대상이 임의 `HTMLElement`)
  - `같은_함수를_두_번_부르면_이전_값이_남지_않는다`(교체)
- [ ] **Step 3: Red** — 파일 없음 → 뼈대로 옳은 이유의 실패. **Step 4: 구현**, **Step 5: Green** — `npx vitest run src/features/site/applyTheme.test.ts`, `bash tests/html-sinks.test.sh`.
- [ ] **Step 6: 변이** — 정규식 거르기 제거(주입 벡터 전수 시험이 Red), 열거형 표 거르기 제거(Review Focus 1 Red), 정리 함수에서 `removeProperty` 제거, 파생 표에서 `--card` 줄 제거(Red). 되돌린다.
- [ ] **Step 7: 커밋** `테마 6: applyTheme(색은 CSSOM·열거형은 속성)과 html-sinks 규칙`

### Task 7: `PublicShell` 연결 — 적용·정리·FOUC 표지 (스펙 6.3·6.4)

**Files:**
- Modify: `src/front/src/features/site/PublicShell.tsx`, `PublicShell.test.tsx`, `src/front/src/index.css`(`html[data-theme-pending] #root { opacity: 0 }`), `src/front/src/features/home/useSite.ts`(필요하면 `isSettled` 반환만)

**Interfaces:**
- Consumes: `applyTheme`(Task 6), `useSite()`(`["site"]`).
- Produces: `PublicShell` 안 효과 둘 — ① `useLayoutEffect`: 마운트에서 `<html data-theme-pending>` 켜고, `["site"]` 가 끝나면(성공·실패) 끄고 **정리에서도 끈다**. 상한 `FOUC_MAX_MS = 2000`(`// ponytail: …` 주석 — 서버가 안 대답해도 내용은 보인다, 늦게 온 테마는 그때 적용). ② `useEffect`: `site.data?.theme` 가 바뀔 때마다 `applyTheme(document.documentElement, theme)` 를 부르고 정리에서 돌려준 함수를 부른다.

- [ ] **Step 1: 실패하는 시험** — `PublicShell.test`
  - `사이트_정보가_오면_html_에_테마가_적용된다`(색·`data-density`·`dark`), `테마가_바뀌면_이전_값이_지워지고_새_값이_쓰인다`, `theme_칸이_없는_응답도_기본으로_그린다`(기존 `offline()` 모의)
  - `언마운트하면_html_에서_테마가_모두_사라진다`(Review Focus 3: 공개 → 관리자 이동)
  - `site_응답을_기다리는_동안_표지가_있고_오면_사라진다`, `site_가_실패해도_표지가_사라진다`, `2초가_지나면_표지가_사라지고_늦게_온_테마는_그때_적용된다`(가짜 타이머)
  - `표지_동안에도_본문_h1_이_DOM_에_있다`
  - **기존 두 시험은 고치지 않는다**: 「메뉴_응답을_기다리는_동안에도_본문_h1_이_보이고_초점이_h1_에_있다」·「사이트_정보를_기다리는_동안에도_바닥글에_p_가_없다」(Review Focus 2). 수정이 필요해지면 방식이 틀린 것이다 — 멈추고 보고한다.
  - `App.test` 의 「관리자_화면에는_…」 줄에 `<html>` 에 테마 흔적이 없다는 단언을 더한다.
- [ ] **Step 2: Red** — `cd src/front && npx vitest run src/features/site/PublicShell.test.tsx src/app/App.test.tsx` → Expected: 새 시험이 「`<html>` 에 적용되지 않는다」·「표지가 없다」로 실패하고 **기존 시험은 모두 통과**한다.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령 + `npm run typecheck`. Expected: 실패 0.
- [ ] **Step 5: 변이** — 정리 함수 호출 제거(언마운트 시험 Red), 표지 끄기 제거(Red), 2 초 상한 제거(Red).
- [ ] **Step 6: 커밋** `테마 7: 공개 셸이 테마를 적용·정리하고 첫 응답 전에 내용을 가린다`

### Task 8: E2E `theme.spec.ts` (스펙 10절 1~9, 11절)

**Files:**
- Create: `src/front/e2e/theme.spec.ts`
- Modify: `src/front/e2e/stack.ts`(필요하면 `activateTheme(page, key)` — 관리자 세션으로 `POST /api/admin/themes/active`, CSRF 쿠키 포함. 1-C 의 `loginAdmin`·`installSite` 를 쓴다)

**Interfaces:**
- Consumes: Task 1~7, `stack.sql`(사용자 정의 행 삽입), `watch`·`guard`.
- Produces: E2E 다섯. 모두 `guard`(CSP 위반 0·대화상자 0)와 빌드 산출물 위에서.

- [ ] **Step 1: 시험 쓰기**
  - `내장 dark 를 켜면 방문자 화면이 어두워진다`: 설치·관리자 로그인 → 활성 교체 → 별도 문맥(`browser.newContext`, `watch`)의 방문자가 `/` → `<html>` 에 `dark`, `body` 의 계산 `background-color` 가 어둡다, 재시작 없음. 되돌리면 밝다.
  - `사용자 정의 테마의 색·간격·모서리가 방문자 화면에 계산 값으로 나온다`: `stack.sql` 로 `ocean` 행(색 7·`density: compact`·`radius: large`) 삽입 → 활성 → `getComputedStyle(html).getPropertyValue('--primary')` = 선언, `getComputedStyle` 의 단추 `border-radius`·패딩이 기본과 다르다(스펙 17절 3 — `@theme inline` 이 따라가는지 여기서 확인, **안 따라가면 멈춰 보고**).
  - `관리자 화면에는 테마가 적용되지 않는다`: 같은 상태에서 `/admin` 에서 `<html>` 에 `data-*`·`dark`·`--primary` 속성이 없고, 다시 `/` 로 가면 있다(Review Focus 3, 여러 번 왕복).
  - `깨진 값은 기본 모양`: 주입 벡터(`#fff;}body{display:none}`·`url(`)가 든 `definition` 을 CHECK 를 지나게 SQL 로 넣고 활성 → 화면 200·본문 보임·`dark`·`--primary` 없음. 작업 로그·콘솔이 늘지 않는다.
  - `색이 있는 사용자 정의 테마의 대비`: 시험 안에 WCAG 대비 함수를 직접 구현(서버 코드 import 안 함)하고, `ocean` 을 켠 방문자 화면에서 `body` 의 `color`·`background-color` 비율이 4.5 이상임을 **단언**한다(규칙이 걸리는 대상). **내장 `default`·`dark` 의 비율은 단언하지 않고 계산해 시험 출력과 결정 문서에 기록만 한다**(스펙 9절·U10 — 실패하면 단언을 줄이는 구조를 만들지 않는다).
  - **판정 방법(먼저 확인)**: 내장 색은 oklch 라 Chromium 이 `getComputedStyle` 에 `oklch(…)` 문자열을 돌려줄 수 있다(스펙 17절 13). 시험은 `toRgb(page, css)` 도우미(캔버스 2D `fillStyle` 에 넣고 `getImageData` 로 sRGB 를 읽음)로 변환한 값을 쓴다. 「`dark` 면 배경이 어둡다」(Task 8 첫 시험)도 이 변환의 상대 휘도 < 0.2 로 판정한다. 도우미가 안 되면 멈춰 보고한다.
  - `/api/site 가 늦으면 표지 동안에도 h1 이 있고 오면 표지가 사라진다`: `page.route` 로 응답을 붙잡았다 푼다.
- [ ] **Step 2: 실행** — `nice -n 19 npx playwright test e2e/theme.spec.ts`. 1~7 이 완성돼 있으므로 통과해야 한다. 실패가 구현 결함이면 앞 Task 로 돌아간다.
- [ ] **Step 3: 변이(E2E Red)** — `PublicShell` 의 정리 효과 제거 → 「관리자 화면에는…」 Red. 서버 `Themes.effective` 의 재검증 제거 → 「깨진 값은…」 Red. 되돌린다.
- [ ] **Step 4: 커밋** `테마 8: 테마 E2E — 내장·사용자 정의 전환, 관리자 불적용, 깨진 값 대체, 대비`

### Task 9: ▶ PR 1-D1 경계 — 전체 시험·빌드 기록·공개 점검

- [ ] **Step 1** `nice -n 19 mise run test` 와 `mise run e2e`. 숫자(셸·백엔드·프런트·E2E 통과/실패)를 PR 메모에 적는다. 못 돌렸으면 「미실행」과 이유.
- [ ] **Step 2** `cd src/front && nice -n 19 npm run build` — 「larger than 500 kB」 0줄, 공개 `index-*.js`·`AdminGate-*.js` kB 를 기준선(시작 전 Step 4)과 나란히 PR 메모에.
- [ ] **Step 3** 스펙 17절 1·2·3·4·5·6 의 확인 결과를 스펙에 한 줄씩 적는다(탐침 갈래, 계산 값, 내장 대비 비율).
- [ ] **Step 4** `bash scripts/check-public.sh $(git diff --name-only main...HEAD)` → exit 0. `git config user.email` 이 noreply. 스크래치 정리·`dist/` 미커밋.
- [ ] **Step 5** PR 메모(주 세션에 넘긴다 — push·PR 은 사용자 승인 뒤): 「사용자 확인 요청: 스펙 16절 U1~U13(특히 U4 FOUC·U10 대비)」, CSSOM 탐침 결과 한 줄, 새 의존성 없음, **메모리 측정은 Phase 1 끝난 뒤**.

---

## ▶ PR 1-D2 — 레이아웃 변형·페이지 모양·오류 경계

### Task 10: V9 `pages.template` 과 페이지 API (스펙 4·5.3절, FR-404)

**Files:**
- Create: `src/back/src/main/resources/db/migration/V9__page_template.sql`
- Modify: `src/back/src/main/java/dev/ondolithj/admin/PagesController.java`(`PageInput`·`PageItem`·`PageDetail` 에 `template`, 검증·UPDATE/INSERT), `ops/PageController.java`(`PublicPage.template`), `src/front/openapi.json`·`schema.d.ts`(생성)
- Modify(시험): `MigrationTest`(버전 `"9"`, 열 존재), `PagesApiTest`, `OpenApiFileTest`

**Interfaces:**
- Produces: 열 `template text NOT NULL DEFAULT 'default' CHECK (template ~ '^[a-z][a-z0-9_]{0,31}$')`. 허용 목록 상수 `PageTemplates.ALLOWED = {default, wide, centered}`(코드, `PagesController` 안 private static 이면 충분 — 쓰는 곳이 둘이면 `shared` 로). 작성 본문 `template` 없으면 `default`, 수정 본문에 없으면 **유지**(칸이 없다 ≠ `default`). 공개 `template` 은 허용 밖이면 `default`.

- [ ] **Step 0: 번호 확인** — `ls src/back/src/main/resources/db/migration` 의 마지막 번호가 8 인지 본다. 1-E 가 병행해 이미 V9 이상이 있으면 이 Task 부터 번호를 다시 매기고(`V9` → 다음 번호) `MigrationTest` 의 버전 목록·스펙 4절·이 계획의 번호를 함께 고친다. 충돌이 있으면 멈추고 보고한다.
- [ ] **Step 1: 실패하는 시험** — `MigrationTest.V9_…`(열·기본값·CHECK: 대문자·33자·빈 값 위반). `PagesApiTest`: `template_을_고르면_저장되고_공개에_실린다`, `허용_밖은_422_errors_template_이고_행이_그대로`, `수정에서_칸이_없으면_유지`, `DB_에_직접_넣은_허용_밖_값은_공개에서_default`, **`발행된_페이지의_template_만_바꾸는_수정은_page_publish_가_없으면_403`**(1-C1 결정 ① — 같은 UPDATE 문이 `status = 'draft'` 조건으로 막는다는 기존 구조 그대로, 시험으로 고정)·있으면 204, 초안은 `page.update` 만으로 204, 기록 한 줄(값 없음).
- [ ] **Step 2: Red** — `-Dtest='MigrationTest,PagesApiTest'` → Expected: V9 가 없어 `template` 열이 없다(`MigrationTest`), 응답에 `template` 칸이 없다(`PagesApiTest`). 발행본 시험은 UPDATE 가 아직 `template` 을 모르므로 「값이 바뀌지 않음」으로 실패.
- [ ] **Step 3: 구현**(`PageList`·상세·공개 응답 포함) → **Step 4: Green** — 같은 명령 + `OpenApiFileTest`, `cd src/front && npm run gen:api && npm run typecheck`. Expected: 실패 0.
- [ ] **Step 5: 변이** — 수정 UPDATE 의 `status = 'draft'` 조건 제거(발행본 시험 Red), 공개 응답의 `default` 대체 제거(Red).
- [ ] **Step 6: 커밋** `테마 10: V9 pages.template 과 페이지 API(발행본의 모양 변경은 page.publish)`

### Task 11: 페이지 모양 화면 — `PageView`·`PageEditPage` (스펙 6.7)

**Files:**
- Modify: `src/front/src/features/page/PageView.tsx`·`PageView.test.tsx`, `src/front/src/features/admin/PageEditPage.tsx`·`PageEditPage.test.tsx`

**Interfaces:**
- Produces: `PageView` 의 `<main>` 클래스 — `default` = 지금 클래스 그대로(`mx-auto max-w-2xl p-6`), `wide` = `max-w-5xl`, `centered` = `max-w-2xl text-center`. 표에 없는 값은 `default`. `PageEditPage` 에 `<select>`(라벨 「페이지 모양」, 이름 `template`, 값 표시 `기본`·`넓게`·`가운데`), 저장 본문에 `template` 을 싣는다. 서버 422 `errors.template` 은 `<select>` 옆 문구와 초점(1-C4 `MenusPage` 의 `setFocus` 꼴).

- [ ] **Step 1: 실패하는 시험** — `PageView.test`: 세 값의 `main` 클래스, 모르는 값(`future`)·없는 값 → `default`, **`default` 클래스가 변경 전과 같다**(스냅샷 아닌 단언 `toHaveClass`). `PageEditPage.test`: 선택이 저장 본문에 실린다, 422 `errors.template` 문구·초점, 수정 화면이 서버 값을 채운다.
- [ ] **Step 2: Red** — `cd src/front && npx vitest run src/features/page/PageView.test.tsx src/features/admin/PageEditPage.test.tsx` → Expected: `wide`·`centered` 클래스가 없어 실패, 「페이지 모양」 선택 칸이 없어 실패(`default` 클래스 시험은 변경 전 동작을 고정하는 것이라 처음부터 통과한다 — Step 5 변이로 Red 를 본다).
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령 + `npm run typecheck`.
- [ ] **Step 5: 변이** — `default` 가 쓰는 클래스를 바꾸면 「`default` 클래스가 변경 전과 같다」 시험이 Red, `wide` 분기를 지우면 Red. 되돌린다.
- [ ] **Step 6: 커밋** `테마 11: 페이지 모양 선택(PageEditPage)과 PageView 클래스`

### Task 12: 공개 셸 표시 부품과 레이아웃 변형 (스펙 6.5, 결정 10, M-8)

**Files:**
- Create: `src/front/src/features/site/SiteHeader.tsx`, `SiteFooter.tsx`(+ 각 시험, 또는 `PublicShell.test` 에 합친다)
- Modify: `src/front/src/features/site/PublicShell.tsx`, `SiteMenu.tsx`, `SiteMenu.test.tsx`, `PublicShell.test.tsx`

**Interfaces:**
- Produces
  - `SiteHeader({ name, layout, menu, user }: …)` — 표시만. `menu` 는 `ReactNode`(`<SiteMenu layout=…/>` 또는 가짜), `user` 도 노드. 클래스 전환: `header`=`bar`(지금 클래스) / `centered`(`flex-col items-center text-center`). `SiteFooter({ name, layout })` — `centered` 면 `text-center`.
  - `SiteMenu` 가 `layout.menu` 를 받아 `inline`(최상위 `flex flex-wrap gap-4`, 하위 `ul` 들여쓰기·점 없음) / `stacked`(세로 `flex-col`, 들여쓰기만). 중첩 `ul` 에 **클래스가 있다**(M-8). 제목은 계속 텍스트 노드, `href={` 는 `SiteMenu.tsx` 1회 그대로(html-sinks).
  - `PublicShell` 은 `useSite().data?.theme.layout` 을 프런트 표(`HEADERS`·`MENUS`)로 걸러 기본으로 채워 넘긴다.
- 컴포넌트를 **갈아 끼우지 않는다**(같은 DOM, 클래스만) — 마운트·초점 이동 없음.

- [ ] **Step 1: 실패하는 시험** — `SiteHeader`: `bar`/`centered` 클래스, 모르는 값 → `bar`. `SiteMenu`: `inline`/`stacked` 클래스, 중첩 `ul` 클래스 존재(M-8), 제목의 태그는 글자로 보인다(기존 시험 그대로), 레이아웃 값이 바뀌어도 **링크 요소가 다시 마운트되지 않는다**(DOM 노드 동일성 단언). `PublicShell`: 레이아웃 값이 서버에서 `centered`/`stacked` 로 오면 반영, 모르는 값(`left`)은 기본. 바닥글 `centered` 도. 기존 시험(`공개_화면마다_사이트_메뉴와_바닥글이_있다` 등)은 그대로 통과해야 한다.
- [ ] **Step 2: Red** — `cd src/front && npx vitest run src/features/site` → Expected: `SiteHeader`·`SiteFooter` 모듈이 없어 import 실패, 레이아웃 클래스·M-8 클래스가 없어 실패(기존 시험은 통과).
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령 + `bash tests/html-sinks.test.sh`(실제 `src` 검사 줄까지 통과).
- [ ] **Step 5: 변이** — `centered` 분기 제거, 중첩 `ul` 클래스 제거(M-8 시험 Red).
- [ ] **Step 6: 커밋** `테마 12: 공개 셸을 표시 부품으로 나누고 머리글·메뉴 변형을 클래스로`

### Task 13: 렌더 오류 경계 (스펙 6.6, 결정 13)

**Files:**
- Create: `src/front/src/features/site/PublicErrorBoundary.tsx`, `PublicErrorBoundary.test.tsx`
- Modify: `src/front/src/app/App.tsx`(공개 라우트 묶음을 경계로 감싸고 `ponytail:` 주석 줄 삭제), `App.test.tsx`

**Interfaces:**
- Produces: 클래스 컴포넌트 `PublicErrorBoundary({ children }: …)`, `getDerivedStateFromError`, 주소가 바뀌면(`useLocation().key` 를 `resetKey` 로 받는 래퍼) 재시도. 고정 문구 h1(`useFocusOnMount` 꼴, 초점) 「화면을 표시하지 못했습니다. 새로 고침하세요」. 요청 주소·오류 메시지를 되비추지 않는다(NFR-210). 경계가 잡은 오류는 `console.error` 에 남기되 공개 응답에 영향이 없다.
- 관리자(`/admin/*`)·설치·대기 화면은 경계를 두지 않는다.

- [ ] **Step 1: 실패하는 시험** — 던지는 자식을 `PublicShell` 아래 라우트로 넣고: 고정 문구와 초점, 오류 문자열(`boom`)이 DOM 에 없다, 같은 경계 밖(`/admin`)은 영향 없음, **주소를 옮기면 다시 그려진다**, 경계가 잡은 뒤 `<html>` 의 테마가 되돌려져 있다(`data-*` 없음 — `PublicShell` 정리 효과). `App.test`: `/admin/*` 에 경계가 없다(관리자 자식이 던지면 기존 동작).
- [ ] **Step 2: Red** — `cd src/front && npx vitest run src/features/site/PublicErrorBoundary.test.tsx src/app/App.test.tsx` → Expected: 모듈 없음 → 뼈대 뒤에는 「던지는 자식이 렌더를 예외로 끝낸다(고정 문구 없음)」로 실패.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령 + `npm run typecheck`.
- [ ] **Step 5: 변이** — 경계 제거(Red), `resetKey` 제거(재시도 시험 Red).
- [ ] **Step 6: 커밋** `테마 13: 공개 화면 렌더 오류 경계(1-C1 ponytail 조건 처분)`

### Task 14: E2E `layout.spec.ts` (스펙 10절 11~15)

**Files:**
- Create: `src/front/e2e/layout.spec.ts`

- [ ] **Step 1: 시험 쓰기** — 모두 `guard`(CSP 0).
  - `centered·stacked 테마의 머리글·메뉴·바닥글`: SQL 로 사용자 정의 테마(`layout: {header: "centered", menu: "stacked"}`) 삽입 → 활성 → 방문자 `/` 에서 이름 링크가 메뉴 위에 있고(요소 `boundingBox` 의 y 비교), 중첩 `ul` 이 들여쓰기돼 있다(`boundingBox` 의 x 비교), 바닥글 가운데. **폭 320 px 에서 `scrollWidth <= clientWidth`**(긴 제목 50자 메뉴 포함, 1-C4 와 같은 시험 꼴).
  - `기본 테마에서 머리글 모양이 변경 전과 같다`(`bar`: 이름이 메뉴보다 왼쪽).
  - `페이지 모양`: 관리자가 페이지를 만들어 발행하고 「페이지 모양」을 `넓게` → 공개 `/slug` 의 `main` 폭이 기본보다 크다, `가운데` → 제목 가운데. 모양을 바꿔 저장해도 본문이 그대로.
  - `경계`: 던지게 하는 방법이 E2E 에 없으므로 이 시험은 단위 시험(Task 13)에 맡기고 여기서는 넣지 않는다 — **그 이유를 주석에 적는다**(실제 코드를 던지게 바꾸는 시험용 훅을 운영 번들에 넣지 않는다).
- [ ] **Step 2: 실행** — `nice -n 19 npx playwright test e2e/layout.spec.ts`.
- [ ] **Step 3: 변이(E2E Red)** — `centered` 분기 제거 → 첫 시험 Red, `SiteMenu` 의 `break-all` 제거 → 320 px 시험 Red(1-C4 에서 실제로 넘쳤다). 되돌린다.
- [ ] **Step 4: 커밋** `테마 14: 레이아웃·페이지 모양 E2E`

### Task 15: ▶ PR 1-D2 경계 — 전체 시험·빌드 기록

- [ ] **Step 1** `nice -n 19 mise run test` 와 `mise run e2e` 숫자 기록(미실행이면 이유).
- [ ] **Step 2** `npm run build` — 경고 0줄, 공개 chunk kB 를 1-D1 끝 값과 나란히(첫 화면 JS 증가를 기록하는 것이지 판정이 아니다).
- [ ] **Step 3** 공개 점검(`check-public.sh`·noreply·스크래치 정리).
- [ ] **Step 4** PR 메모: 「스펙 16절 U6(페이지 모양 셋)·U9(메뉴 모양)·`App.tsx` `ponytail:` 처분」, 새 의존성 없음, 메모리 측정은 Phase 1 끝난 뒤.

---

## ▶ PR 1-D3 — 관리 화면·미리보기·문서

### Task 16: `RichEditor` 를 둘째 경계로 — `AdminGate` 여유 만들기 (스펙 7절, 결정 15, 1-C2 스펙 8절)

**Files:**
- Modify: `src/front/src/features/admin/PageEditPage.tsx`(`lazy` 로 `RichEditor`), `PageEditPage.test.tsx`, 필요하면 `e2e/editor.spec.ts`(대체 문구가 필요하면)

**Interfaces:**
- Produces: `const RichEditor = lazy(() => import("./RichEditor").then(…).catch(…))` 와 `<Suspense fallback={…}>`. 실패하면 「편집기를 불러오지 못했습니다. 새로 고침하세요」(고정 문구, `LoadFailed` 꼴 — 1-C4 Task 7 의 같은 패턴). 로드 전 자리 표시는 편집 영역과 같은 높이(레이아웃 이동 최소)의 빈 영역 + `aria-busy`. `chunkSizeWarningLimit`·`manualChunks` 는 쓰지 않는다.

- [ ] **Step 1: 기준선** — `npm run build` 로 `AdminGate-*.js`(기대 494.37 kB)와 새로 생길 `RichEditor-*.js` 가 없음을 기록.
- [ ] **Step 2: 실패하는 시험** — `PageEditPage.test`: 편집기 chunk 가 늦게 와도 폼의 다른 칸이 보인다, 불러오기 실패 시 고정 문구, 불러온 뒤 편집기가 뜨고 저장이 동작한다. E2E `editor.spec`(21개)가 **그대로** 통과해야 한다(IME 시험 포함) — 이 Task 의 가장 큰 위험이다(1-C2 의 사용자 수동 IME 확인은 여전히 미실행이다 — 변경 뒤에도 PR 메모에 그대로 남긴다).
- [ ] **Step 3: Red** — `cd src/front && npx vitest run src/features/admin/PageEditPage.test.tsx` → Expected: 정적 import 라 「편집기가 늦게 와도 폼이 보인다」·「불러오기 실패 문구」가 실패한다. **구현** 뒤 같은 명령 Green, 그 뒤 `nice -n 19 npx playwright test e2e/editor.spec.ts` → Expected: 21 통과(IME 포함).
- [ ] **Step 4: 빌드 판정** — `npm run build`: `AdminGate-*.js` 가 줄었고(기록) `RichEditor-*.js` 가 생겼고 「larger than 500 kB」 0줄. 공개 `index-*.js` 에 `ProseMirror`·`tiptap` 표지가 없다(1-C2 E2E 가 본다). 공개 chunk 는 그대로여야 한다.
- [ ] **Step 5: 변이** — `lazy` 대신 정적 import 로 되돌리면 `AdminGate` 가 다시 494 kB 대로 돌아온다(빌드 기록으로 확인), 대체 문구 시험 Red.
- [ ] **Step 6: 커밋** `테마 16: RichEditor 를 둘째 경계로 떼어 AdminGate 여유를 만든다`

### Task 17: V10 `theme.upload` 와 업로드·삭제·상세 API (스펙 5.2 1-D3 셋, 결정 15)

**Files:**
- Create: `src/back/src/main/resources/db/migration/V10__theme_upload.sql`
- Modify: `src/back/src/main/java/dev/ondolithj/auth/Permission.java`(`THEME_UPLOAD`), `admin/ThemesController.java`, `shared/OperationLog.java`(`THEME_UPLOAD`·`THEME_DELETE`), `src/front/openapi.json`·`schema.d.ts`(생성)
- Modify(시험): `MigrationTest`(권한 19), `RolesApiTest`(operator 에 없음), `MeTest`, `ThemesApiTest`, `auth/ReauthTargetsTest`(`TARGETS` 에 `POST /api/admin/themes`, `NOT_TARGETS` 에 `POST /api/admin/themes/{key}/delete`), `OpenApiFileTest`

**Interfaces:**
- Consumes: `ThemeSpec.parse(in, true)`(Task 3), `Themes`(Task 4: `BUILTIN_KEYS`·`THEME_LOCK`), `Reauth.require(request)`, `TransactionTemplate`(`LastAdmin`·`MenusController` 꼴).
- Produces
  - `POST /api/admin/themes` `@AdminPermission(THEME_UPLOAD)` 본문 `JsonNode` → 201 `{key}`. 첫 줄 `reauth.require(request)`. `ThemeSpec.parse` 오류는 `FieldErrors`(경로 지도, 잠금보다 앞). **트랜잭션 안에서 `pg_advisory_xact_lock(THEME_LOCK)` 을 먼저 잡고** ① 키가 `BUILTIN_KEYS` 면 409 ② 같은 키가 `theme.active` 면 409 ③ **이미 있는 키가 아니고 사용자 정의가 20개 이상이면** 422 `errors.key` 「테마는 20개까지 둘 수 있습니다」(코드로 센다 — 잠금 아래라 정확하다, 덮어쓰기는 20개에서도 허용) ④ UPSERT(`?::jsonb` 에 `ThemeSpec.toJson` 결과). 커밋 뒤 기록 `theme.upload`(`target_id` = 키).
  - `POST /api/admin/themes/{key}/delete` `@AdminPermission(THEME_UPLOAD)` → 204. 키 형식 위반·내장·없음 404, 활성이면 409. 같은 `THEME_LOCK` 아래에서 활성 키를 읽고 `DELETE … WHERE key = ?`. 기록 `theme.delete`.
  - 활성 교체(Task 5)가 같은 잠금을 쓰므로 세 쓰기가 서로 직렬이다.
  - `GET /api/admin/themes/{key}` `@AdminPermission(THEME_VIEW)` → `ThemeDetail(String key, String name, String state, SiteTheme theme /*nullable*/)`.
- 권한 `theme.upload` 는 어떤 내장 역할에도 부여하지 않는다(admin 은 superuser 라 행이 없다).

- [ ] **Step 0: 번호 확인** — `ls src/back/src/main/resources/db/migration` 의 마지막 번호가 9 인지 본다. 1-E 가 병행해 이미 V10 이상이 있으면 번호를 다시 매기고 `MigrationTest`·스펙 4절·계획의 번호를 함께 고친다. 충돌이 있으면 멈추고 보고한다.
- [ ] **Step 1: 실패하는 시험** — `ThemesApiTest`(재인증은 1-B2 시험 도우미 `AuthFixture` 의 재인증 호출 사용, 코드 읽기로 확인)
  - 권한 표: 익명 401, CSRF 없음 403, editor·operator 403, admin(재인증 전) **재인증 전용 403**, admin(재인증 뒤) 201
  - `업로드_정상은_정규화된_정의로_저장되고_기록이_한_줄`(대문자 `#0B5CAD` 업로드 → DB 값 소문자·**그 행이 `/api/site` 에서 그대로 나온다** — Review Focus 5)
  - `거부_선언은_모두_422_경로별_이고_행과_기록이_그대로` — `themes.json` 의 선언 거부 전수(`.as(id)`)·응답 `errors` 키가 기대 경로와 같다
  - `같은_키가_활성이면_409_비활성이면_덮어쓴다`, `내장_키는_409`, `새_키_21번째는_422_errors_key`, **`20개에서도_같은_키_덮어쓰기는_허용`**, `본문이_1MiB_를_넘으면_413`(기존 필터 그대로 지남)
  - `지우기`: 활성 409, 내장·없음 404, 정상 204·기록, 결정적 동시 시험 둘(1-C4 `MenusApiTest` 의 `pg_locks` 대기 꼴을 따른다): `동시에_활성_교체와_삭제를_보내면_없는_키가_활성이_되지_않는다`(활성 전환이 이기면 삭제 409, 삭제가 이기면 활성 404), `동시에_활성_교체와_같은_키_업로드를_보내면_활성_테마가_덮어써지지_않는다`(활성 전환이 이기면 업로드 409, 업로드가 이기면 활성 전환이 새 정의로 ok)
  - `상세`: 정상·깨짐(`theme: null`+`state`)·404
  - `업로드_본문의_모르는_칸은_거부`(대량 할당 없음, D86 2.5), 응답 문구가 요청 값을 되비추지 않는다
- [ ] **Step 2: Red** — `-Dtest='ThemesApiTest,MigrationTest'` → Expected: 업로드·삭제·상세 경로가 없어 404, `theme.upload` 권한 행이 없어 `MigrationTest` 실패. 동시 시험은 **잠금 없는 뼈대**로 먼저 옳은 이유(둘 다 성공해 없는 키가 활성이 됨 / 활성 테마가 덮어써짐)의 Red 를 보고 나서 잠금을 넣는다.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령 + `OpenApiFileTest`·`ReauthTargetsTest`·백엔드 전체, OpenAPI 재생성(`npm run gen:api`·`typecheck`). Expected: 실패 0.
- [ ] **Step 5: 변이** — `THEME_LOCK` 줄 제거(동시 시험 둘이 Red), `reauth.require` 제거(재인증 전 403 시험 Red), 활성 409 제거, 20개 조건 제거, 업로드가 `parse(…, false)` 를 쓰게(대문자 시험 Red), 정규화 대신 받은 JSON 저장(`toJson` 시험 Red).
- [ ] **Step 6: 커밋** `테마 17: V10 theme.upload 와 업로드·삭제·상세 API(재인증, 활성 409, 20개 상한)`

### Task 18: `ThemesPage` — 목록·켜기·삭제 (A-202, 스펙 7.1)

**Files:**
- Create: `src/front/src/features/admin/ThemesPage.tsx`, `ThemesPage.test.tsx`
- Modify: `src/front/src/features/admin/AdminLayout.tsx`(`ADMIN_SCREENS` 에 `themes`·`theme.view`·메뉴 「테마」), `AdminLayout.test.tsx`, `OplogPage.tsx`(이름표 셋)·`OplogPage.test.tsx`, `adminCache.test.tsx`, `src/front/e2e/admin.spec.ts`·`users.spec.ts`(관리자 메뉴 일곱 → 여덟)

**Interfaces:**
- Consumes: 생성 타입 `ThemeList`·`ThemeRow`, `useSave`(알림·두 번 보내기 잠금), `confirm`(삭제), `useMe().data.can`.
- Produces: 라우트 `/admin/themes`, 쿼리 키 `["admin","themes"]`(로그인·로그아웃이 지운다, `adminCache.test`). 표: 이름(텍스트 노드)·키·저자·버전·내장/사용자 정의·상태 문구(스펙 7.1)·단추. 「켜기」는 `can["theme.activate"]` 이고 상태가 `ok` 인 비활성 행에만, 「삭제」는 `can["theme.upload"]`·사용자 정의·비활성에만(확인 대화상자 「‹이름›을 지웁니다」). 개발 빌드 경고 한 줄. 성공 알림·h2 초점은 1-B·1-C 관례.

- [ ] **Step 1: 실패하는 시험** — `ThemesPage.test`: 목록 그림·상태 문구(사용 중/선택됨/깨짐/코어 버전 필요), `can` 별 단추 숨김(`theme.view` 만: 단추 없음), 켜기 → 204 → 목록 다시 읽기·알림 「테마를 켰습니다」·**초점은 h2**, 422 `errors.key` 문구 표시, 삭제 확인 대화상자·취소 시 요청 0, **이름의 태그(`<img src=x onerror=…>`)는 글자로 보이고 요소가 없다**, 목록 실패 시 `role=alert` 고정 문구, `can` 을 모르는 동안(me 로딩)은 단추 없음. `AdminLayout.test`: 메뉴 「테마」는 `can["theme.view"]` 가 true 일 때만, 메뉴 개수 일곱 → 여덟. `OplogPage.test`: 이름표 셋.
- [ ] **Step 2: Red** — `cd src/front && npx vitest run src/features/admin/ThemesPage.test.tsx src/features/admin/AdminLayout.test.tsx src/features/admin/OplogPage.test.tsx src/features/admin/adminCache.test.tsx` → Expected: `ThemesPage` 모듈 없음, 메뉴 「테마」가 없고 개수가 일곱, 이름표 없음.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령 + `npm run typecheck`.
- [ ] **Step 5: 빌드 판정** — `npm run build` 의 「larger than 500 kB」 0줄(Task 16 이 확보한 여유 안), `AdminGate`·`RichEditor`·공개 chunk kB 기록.
- [ ] **Step 6: 변이** — `can["theme.activate"]` 조건 제거(단추 숨김 시험 Red), 이름을 `dangerouslySetInnerHTML` 로(싱크 검사 Red).
- [ ] **Step 7: 커밋** `테마 18: /admin/themes 목록·켜기·삭제(A-202)`

### Task 19: 올리기 폼 — 파일 읽기·422 경로·재인증 (A-203, 스펙 7.2)

**Files:**
- Modify: `src/front/src/features/admin/ThemesPage.tsx`, `ThemesPage.test.tsx`

**Interfaces:**
- Consumes: 1-B2 의 재인증 부품(Task 17 Step 의 코드 읽기 결과 — 이름·인터페이스를 이 Task 시작 때 확인해 적는다), `POST /api/admin/themes`.
- Produces: 「테마 올리기」 섹션(`can["theme.upload"]` 일 때만). `<input type="file" accept="application/json,.json">` → `File.text()` → `JSON.parse` 실패는 요청 없이 칸 오류 「JSON 파일이 아닙니다」. 성공 시 목록 다시 읽기·알림·h2 초점. 서버 422 `errors` 의 경로·문구를 목록으로 보인다(`aria-live`). 409 문구. 재인증 창이 닫혀 있으면 그 부품이 비밀번호를 묻는다. 올린 직후 즉시 켜지 않는다(7.2). 파일 크기 클라이언트 상한 1 MiB(서버 필터와 같다 — 넘으면 요청 없이 오류).

- [ ] **Step 1: 실패하는 시험** — 정상 업로드 → POST 본문이 파일의 JSON 과 같다·성공 알림·목록 갱신, JSON 아님 → 요청 0·고정 문구, 1 MiB 초과 → 요청 0, 422 경로 목록 표시(`colors.primary` 등)·초점, 409 문구, 재인증 필요 응답 → 비밀번호 입력 → 재시도, `can["theme.upload"]` 가 없으면 섹션이 없다, 보내는 동안 단추 잠금(두 번 보내기 없음).
- [ ] **Step 2: Red** — `cd src/front && npx vitest run src/features/admin/ThemesPage.test.tsx` → Expected: 「테마 올리기」 섹션이 없어 새 시험이 실패한다.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령 + `npm run typecheck`.
- [ ] **Step 5: 변이** — JSON 파싱 가드 제거(요청이 나가 Red), 422 경로 표시 제거(Red).
- [ ] **Step 6: 커밋** `테마 19: 선언 파일 올리기 폼(재인증·422 경로·409)`

### Task 20: 미리보기 상자 (스펙 7.3, 결정 16)

**Files:**
- Create: `src/front/src/features/admin/ThemePreview.tsx`, `ThemePreview.test.tsx`
- Modify: `ThemesPage.tsx`(행의 「미리보기」, 올리기 직후 선언 미리보기), `ThemesPage.test.tsx`

**Interfaces:**
- Consumes: `SiteHeader`·`SiteFooter`(Task 12 의 표시 부품)·`Button`·`applyTheme(root, theme)`(Task 6), `GET /api/admin/themes/{key}`.
- Produces: `ThemePreview({ theme }: { theme: SiteTheme })` — 가짜 데이터(이름 「미리보기」·메뉴 셋(하위 하나)·제목·한 단락·`Button`·흐린 글줄·테두리 상자)를 그리고 `useEffect` 에서 **`applyTheme(boxRef.current, theme)`**(정리 함수 반환). 상자 자신이 `bg-background text-foreground` 를 가져 안쪽이 상자의 변수를 쓴다. 서버에 `POST`·`PUT` 을 보내지 않는다. `<html>` 에는 아무것도 쓰지 않는다.

- [ ] **Step 1: 실패하는 시험** — `ThemePreview.test`: 상자에 `data-*`·`--primary` 가 쓰이고 **`<html>` 에는 없다**, 표시 부품의 레이아웃 변형이 반영(`centered`), 정리하면 상자의 흔적이 지워진다, 주입 값(`#fff;}`)을 넣으면 상자에 안 들어간다(프런트 겹). `ThemesPage.test`: 「미리보기」를 누르면 `GET /api/admin/themes/{key}` 만 나가고(요청 감시: `POST` 0), 깨진 테마(`theme: null`)면 「미리볼 수 없는 테마입니다」 고정 문구, 올리기 직후 선언도 미리보기 된다.
- [ ] **Step 2: Red** — `cd src/front && npx vitest run src/features/admin/ThemePreview.test.tsx src/features/admin/ThemesPage.test.tsx` → Expected: `ThemePreview` 모듈 없음, 「미리보기」 단추 없음.
- [ ] **Step 3: 구현** → **Step 4: Green** — 같은 명령 + `bash tests/html-sinks.test.sh`(`ThemePreview.tsx` 에 `setProperty` 가 없어야 한다).
- [ ] **Step 5: 변이** — `<html>` 에 적용하게 바꾸면 Red. **Step 6: 빌드** — 「larger than 500 kB」 0줄.
- [ ] **Step 7: 커밋** `테마 20: 서버를 거치지 않는 테마 미리보기 상자`

### Task 21: E2E `themes.spec.ts` — 올리기에서 방문자까지 (스펙 10절 17~20)

**Files:**
- Create: `src/front/e2e/themes.spec.ts`

- [ ] **Step 1: 시험 쓰기** — `guard`(CSP 0).
  - `올리기 → 미리보기 → 켜기 → 방문자`: admin 로그인 → `/admin/themes` → 정상 선언 파일(`setInputFiles`, 임시 파일은 시험 출력 폴더에 쓰고 끝에 지운다)을 올림(재인증 비밀번호 입력) → 목록에 나타남 → 「미리보기」(요청 감시로 POST 0, `<html>` 에 테마 없음) → 「켜기」 → 방문자 문맥에서 `--primary`·`data-density`·`layout` 반영 → 다른 테마(`default`)로 되돌리고 「삭제」(확인 대화상자)
  - `나쁜 선언은 거부되고 화면이 안 바뀐다`: 거부 선언 몇 개(`themes.json` 에서 대표 다섯: 색 6개·`#fff;}…`·`screens`·대비 4.49·`format` 2) → 422 경로 목록이 보이고 목록 행이 안 늘며 방문자 화면 불변
  - `권한`: operator 계정은 목록·켜기는 되고 「테마 올리기」 섹션이 없다. editor 는 메뉴가 없다.
  - `이름의 태그는 글자`: 이름에 `<img src=x onerror=…>` 가 든 선언(`__xss`·대화상자 0)
  - `활성 테마는 덮어쓸 수 없다`(409 문구)
- [ ] **Step 2: 실행** — `nice -n 19 npx playwright test e2e/themes.spec.ts`.
- [ ] **Step 3: 변이(E2E Red)** — 미리보기가 `<html>` 에 적용하도록 바꾸면 Red, 업로드 폼의 `can` 숨김 제거(operator 시험 Red). 되돌린다.
- [ ] **Step 4: 커밋** `테마 21: 테마 관리 E2E — 올리기에서 방문자까지`

### Task 22: ▶ PR 1-D3 경계 — 문서·전체 시험·공개 점검·PR 메모 (스펙 12·13절)

**Files:**
- Modify: `docs/decisions.md`, `docs/appendix-a.md`, `docs/appendix-b.md`, `docs/superpowers/specs/2026-12-04-phase1d-theme-design.md`(「구현 때 확인」 결과), `docs/superpowers/specs/2026-11-25-phase1c4-menus-design.md`·`docs/superpowers/specs/2026-11-24-phase1c1-pages-sanitize-design.md`(처분 표시 한 줄씩)

**Interfaces:**
- Consumes: 앞 Task 들의 결정 메모(탐침 갈래·내장 대비 비율·빌드 기록·시험 숫자), 스펙 12·13·15·16·17절. 이 Task 는 코드가 없다.

- [ ] **Step 1: 결정 문서 구현 결과 절** — `## Phase 1-D 구현 중 결정과 보안 점검 (<날짜>)`(이미 있는 `## Phase 1-D 결정 (2026-12-04, 설계 담당 — 사용자 확인 전)` 절 뒤): 구현하며 찾아 고친 것, 이 계획 「다르게 정한 것」 1~5 의 실제 결과, 스펙 17절 1~12 의 결과(CSSOM 탐침 갈래·`setProperty` 의 값 가둠·`--spacing` 따라감·내장 대비 비율·우선순위·opacity 가시성·재인증 부품·바뀐 기존 시험·OpenAPI nullable·`state` 비용·판·Linux 미실행), **묶음 크기 표**(시작 전 / 1-D1 끝 / 1-D2 끝 / `RichEditor` 분리 뒤 / 최종 — 공개 chunk·`AdminGate`·`RichEditor` kB, 경고 줄 수), D86 결과 표(스펙 13절 행마다 ✓·시험 이름·한계, **1.12 는 미해결 그대로 — Phase 4 배포 전 필수**), 스펙 10절 완료 기준 1~20 대조(시험 이름), 계획 Review Focus 여섯의 시험 이름, 「넘어온 것의 처리」 표(스펙 2절의 각 줄: 처분 PR·Task), 최종 검토에 넘길 것(고치지 않은 것·Red 를 따로 보지 못한 시험·확인 못 한 것: Linux·Safari·Firefox·IME·실제 어두운 테마의 첫 빈 문서 번쩍임), 사용자 확인 목록 U1~U13 재게시.
- [ ] **Step 2: 다른 스펙 표시** — 1-C1 스펙 8.2 와 1-C4 스펙 10절의 오류 경계 줄에 「1-D2 에서 처분」, 1-C4 스펙 15절 M-8 줄에 「1-D2 에서 처분」, 1-C4 스펙 18절 결정 3(바닥글 모양)에 「1-D2 에서 모양을 정함」.
- [ ] **Step 3: 부록 A** — FR-301~313 행의 비고: 스펙 12절 표 그대로 옮긴다(예 FR-301 「1-D: 내장 `default`·`dark` 는 코드 상수(재설계)」, FR-307 「JSON 선언 한 파일」, FR-310·311 「후속(U1·U2)」, FR-313 「내보낼 때 검사」). FR-404 「1-D2: 코어가 만든 모양 셋, 발행본의 변경은 `page.publish`」(역할 에이전트 결정, 사용자 확인 전). FR-703 비고에 「테마 선택은 A-202(1-D3)」. FR-309 「자산 없음(U13)」. A-202·A-203·A-212 행(부록 B)은 파일이 `docs/appendix-b.md` 이므로 같은 방식으로 고친다(A-212 는 「후속」).
- [ ] **Step 4: 전체 시험** — `nice -n 19 mise run test`, `mise run e2e`, 최종 `npm run build`. 셸·백엔드·프런트·E2E 의 통과·실패 숫자를 결정 문서에 적는다. 못 돌린 것은 「미실행」과 이유.
- [ ] **Step 5: 공개 점검** — `bash scripts/check-public.sh $(git diff --name-only main...HEAD | grep -v '^results/')` → exit 0, `git config user.email` 이 noreply, 스크래치·`dist/` 정리, 만든 컨테이너·볼륨 정리(`docker ps -a`·`volume ls` 읽기로 확인).
- [ ] **Step 6: 커밋** `테마 22: 1-D 결정·구현 결과를 결정 문서로, D86 대조, 부록 A·B`
- [ ] **Step 7: 완료 기준 대조** — 스펙 10절 완료 기준 1~20 이 결정 문서 대조표에서 모두 시험 이름을 가진다(빈 줄이 있으면 그 기준의 시험을 먼저 만든다).
- [ ] **Step 8: advisor** — 끝났다고 말하기 전, 커밋해서 결과를 남긴 뒤 advisor 를 부른다.
- [ ] **Step 9: PR 메모**(주 세션에 넘긴다 — push·PR 은 사용자 승인 뒤). PR 본문에 반드시 넣는다: 「사용자 확인 요청: 스펙 16절 U1~U13(A-212·FR-310·311 후속, zip→JSON, FOUC, 공개만 적용, 페이지 모양 셋, 대비 기준, 정책값, 재인증, FR-309 자산 없음)」, 묶음 크기 표 한 줄(기준선 → 최종, 경고 0), **1.12 미해결(Phase 4 배포 전 필수)**, **메모리 측정은 Phase 1 끝난 뒤(1-E 포함)**, 1-C2 의 IME 수동 확인 미실행이 그대로임.

---

## 스펙 대조표

| 스펙 | 시험 | Task |
|---|---|---|
| 1절·17절 1·2 CSSOM·CSP | `csp-style.spec` 셋 | 1 |
| 4절 V8·V9·V10, 권한 | `MigrationTest`·`RolesApiTest`·`MeTest`·`SystemApiTest` | 2·10·17 |
| 3·8.1·9절 검증기·벡터·대비 | `ThemeSpecTest`, `themes.json` | 3 |
| 5.1 `/api/site` · 완료 기준 1·4·5 | `SiteThemeApiTest` | 4 |
| 5.2 목록·활성 · 완료 기준 2 | `ThemesApiTest` | 5 |
| 6.1·6.2·8.2·8.3 · 완료 기준 6·8 | `applyTheme.test`, `html-sinks.test.sh` | 6 |
| 6.3·6.4 · 완료 기준 3·9 | `PublicShell.test`, `App.test` | 7 |
| 완료 기준 2·3·5·7·9 E2E | `theme.spec` | 8 |
| 5.3·완료 기준 11·12 | `PagesApiTest`, `MigrationTest` V9 | 10 |
| 6.7 · 완료 기준 15 | `PageView.test`·`PageEditPage.test` | 11 |
| 6.5 · 완료 기준 13 · M-8 | `SiteHeader`·`SiteMenu`·`PublicShell` 시험, `layout.spec` | 12·14 |
| 6.6 · 완료 기준 14 | `PublicErrorBoundary.test` | 13 |
| 7절 · 완료 기준 16 | 빌드 기록, `PageEditPage.test`, `editor.spec` | 16·18 |
| 5.2 업로드·삭제·상세 · 완료 기준 17·18 | `ThemesApiTest`(재인증·정규화·409·20개·동시) | 17 |
| 7.1 · 완료 기준 19 | `ThemesPage.test`, `AdminLayout.test`, `OplogPage.test` | 18 |
| 7.2 | `ThemesPage.test` 올리기 | 19 |
| 7.3 · 완료 기준 19 미리보기 | `ThemePreview.test`, `themes.spec` | 20·21 |
| 완료 기준 17~20 | `themes.spec` | 21 |
| 12·13절 · 17절 전부 | Task 22 Step 1~3·7 | 22 |

## 자체 검토

1. **스펙 범위**: 0.1 의 「넣는다」 일곱 줄과 완료 기준 20 개가 위 표에서 Task 를 가진다. 「뺀다」(A-212·FR-310·편집 폼·zip·게시판 스킨·서버 메타·측정)는 어느 Task 에도 없다 — 의도다.
2. **판정이 갈리는 곳의 멈춤 조건**: CSSOM 추정(Task 1), `@theme inline` 따라감(Task 8), FOUC 방식이 기존 시험을 바꿈(Task 7), 내장 대비 미달(Task 8) — 모두 「멈추고 설계 담당에 보고」로 적었다.
3. **이름 일치**: `ThemeSpec`·`Themes`·`Resolved`·`SiteTheme`(생성 타입)·`ThemeList`·`ThemeRow`·`ThemeDetail`·`applyTheme`·`COLOR_VARS`·`HEX`·`FOUC_MAX_MS`·`SiteHeader`·`SiteFooter`·`PublicErrorBoundary`·`ThemePreview`·`ThemesPage` 를 Task 사이에서 맞췄다.
4. **계획 밖으로 바뀔 기존 시험**: `MigrationTest`·`RolesApiTest`·`MeTest`·`SystemApiTest`·`ReauthTargetsTest`·`OpenApiFileTest`·`AdminLayout.test`·`App.test`·`adminCache.test`·`OplogPage.test`·E2E `admin.spec`·`users.spec` 를 Task 안에 적었다. 전체 시험에서 더 나올 수 있다(1-C4 전례, 스펙 17절 8).
5. **분량**: 코드 블록 없이 시그니처·시험 이름·단언·명령만 적었다. 스펙 표는 절 번호로 가리켰다.
