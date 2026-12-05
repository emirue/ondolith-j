# Phase 1-D 설계 — 테마(D-1 (가) 런타임 토큰·레이아웃 설정)

작성 2026-12-04, 설계 담당(제품 책임자·프런트엔드 설계자·보안·접근성 역할). 승인된 결정(`docs/decisions.md` D-1 「(가) 런타임 토큰·레이아웃 설정」, Q15 페이지별 템플릿은 1-D, Q22 공개 API 캐시 없음, D-2 서버 메타는 Phase 4, 요청서 `docs/request-core.md` 3.3)은 뒤집지 않는다. 결정이 필요한 곳은 15절에서 **역할 에이전트가 정했고(사용자 확인 전)**, 승인된 결정·원문 완료 기준을 좁히거나 바꾸는 것은 16절에 **「사용자 확인 필요」로 따로 모아 임시 기본값을 적었다.**
원문(읽기 전용, `~/projects/emirue/ondolith/docs/`): `40-theme.md`·`41-theme-admin.md`·`17-theme-contract.md`·`13-screens-admin.md`(A-202·A-203·A-212)·`19-screen-io.md`(A-202·A-203·A-212 입력표)·`12-screens-public.md`·`10-requirements.md`(FR-301~313·FR-404)·`15-access-control.md`·`18-open-decisions.md`·`86-security-performance-checklist.md`. 원문은 서버가 `html/template` 을 그리는 Go 구조를 전제로 한다. 기능별 상세·완료 기준·화면·정책값의 단일 출처는 원문이고, 구조 가정은 이 저장소 결정이 이긴다(1-C 와 같은 방식).
표기: 「확인」은 이 작업에서 파일·소스를 직접 읽은 사실이다. 「추정」은 보지 않은 판단이다. 「구현 때 확인」(17절)은 시험·공식 문서로 확정할 것이다. **코드·빌드·시험·Docker 는 돌리지 않았다(문서만).** context7 은 이 세션에 도구가 없어 쓰지 못했다 — 판·API 는 코드에 이미 있는 꼴과 설치된 소스에서만 읽었다.
**메모리 측정은 하지 않는다 — 측정은 Phase 1 이 끝난 뒤 한 번에 한다(사용자 지시 2026-12-03).** 이 스펙·계획에 측정 Task 는 없다.

## 0. 범위와 나누기

### 0.1 넣는다 / 뺀다

| 넣는다 | 뺀다(어디로) |
|---|---|
| 테마 선언 v1(`theme.json`): 색 묶음·글꼴·간격·모서리 토큰 + 레이아웃 변형 둘(3절) | **A-212 테마 선언 관리자 화면·`admin.json`(FR-311)·화면 단위 권한 `theme.edit_content`** — 소비자가 없다(15절 결정 12, 16절 U1) |
| 내장 테마 둘(`default`·`dark`)과 사용자 정의 테마(DB 표 `themes`)(4절) | 로고·파비콘(FR-310) — 후속(16절 U2) |
| 공개 `/api/site` 에 해결된 테마를 실어 전달(5.1), SPA 가 런타임에 적용(6절) | 색 고르는 편집 폼 — 후속(16절 U8) |
| 서버 검증(저장 때·내보낼 때)과 프런트 한 번 더, 대비 검사(9절), 잘못된 값은 기본 테마로(FR-312) | 테마 zip 업로드 — JSON 선언 한 파일로 바꿨다(FR-307, 16절 U3) |
| 활성 테마 교체 A-202(`theme.view`·`theme.activate`), 선언 업로드·삭제 A-203(`theme.upload`, 재인증), 미리보기(7절) | 게시판 스킨(FR-501, OPEN-13) — Phase 2 |
| 페이지별 템플릿 FR-404(`pages.template`, 코어가 만든 페이지 모양 셋)(15절 결정 11) | 서버 메타·FOUC 를 없애는 서버 전달 — Phase 4(D-2) |
| 1-C4 가 넘긴 것: 렌더 오류 경계, 공개 머리글 중첩 목록 모양(M-8), 바닥글 모양, 관리자 chunk 대비책(2절) | 측정(Phase 1 끝난 뒤) |

### 0.2 나누기 — 1-D 를 셋으로 나눈다(한 PR 하나, 계획 파일은 하나)

| PR | 범위 | 끝나면 |
|---|---|---|
| **1-D1** 토큰 | CSSOM·CSP 탐침, V8(`themes`·`theme.view`·`theme.activate`), 선언 검증기(레이아웃 값까지 검증), 내장 테마, `/api/site` 확장, 활성 교체·목록 API, 프런트 적용기·FOUC·html-sinks 규칙, E2E | 운영자가 API 로 `dark` 나 DB 에 넣은 사용자 정의 테마를 켜면 **재빌드·재시작 없이** 모든 공개 화면의 색·글꼴·간격·모서리가 바뀐다. 관리자 화면은 그대로다 |
| **1-D2** 레이아웃·템플릿 | V9(`pages.template`), 페이지 API·`PageEditPage` 선택, 공개 셸을 표시 부품으로 가르고 레이아웃 변형 둘 적용(M-8·바닥글 포함), 렌더 오류 경계 | 테마가 고른 머리글·메뉴 모양이 공개 화면에 보이고, 페이지마다 모양 셋 중 하나를 고른다 |
| **1-D3** 관리 화면 | `RichEditor` 둘째 경계, V10(`theme.upload`), 업로드·삭제 API(재인증), `ThemesPage`(A-202·A-203 한 화면)·미리보기, 문서·전체 시험 | 운영자가 `/admin/themes` 에서 테마를 보고 켜고, 개발자가 선언 파일을 올려 미리보고 켠다 |

**나누는 근거(1-C 가 넷으로 나눈 방식과 같다).** ① 한 PR 로 서버 검증기·내장·전달·적용·FOUC·레이아웃·페이지 모양·관리 화면 둘·재인증을 모두 싣으면 검토자가 보안 겹(검증기)과 화면 겹(관리 화면)을 한 번에 읽어야 한다. ② 세 PR 은 각자 끝에서 시험으로 닫힌다 — 1-D1 은 관리 화면 없이 API·E2E 로(1-C1 이 API 만 낸 방식), 1-D2 는 관리 화면 없이 `theme` 값을 SQL 로 넣어, 1-D3 은 앞 둘의 API 위에 화면만. ③ 업로드(1-D3)는 토큰·레이아웃 검증기가 둘 다 끝난 뒤에만 의미가 있다. ④ `AdminGate` chunk 는 500 kB 경고까지 5.63 kB 만 남았다(확인, `docs/decisions.md` 「묶음 크기 표」) — 관리 화면을 더하는 PR 은 1-D3 뿐이라 대비 Task 가 거기 모인다. 대가: PR 이 셋이라 검토가 세 번이고, 1-D1·1-D2 끝에서는 API 가 있어도 화면이 없는 기능이 main 에 있다(기본 테마만 쓰면 사용자 눈에는 변화 없음).

## 1. 기술과 사실

- **새 의존성 없음**(서버·프런트). 대비 계산은 WCAG 상대 휘도 공식(서버 Java 함수 하나), 오류 경계는 클래스 컴포넌트 하나, 접근성 시험은 계산 함수를 시험에 직접 쓴다(`axe` 류를 들이지 않는다 — 15절 결정 17). 이 문서가 새 의존성을 정하지 않으므로 OSV 조회 Task 는 없다(계획 시작 전 Step 에서 `git diff main -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 이 비어 있는지만 본다).
- 판(확인, `src/front/package.json`·`pom.xml`): React 19.3.1, react-router 8.5.1, @tanstack/react-query 5.107.1, tailwindcss 4.3.5, vite 8.3.8, vitest 5.1.0, @playwright/test 1.65.0, radix-ui 1.8.1, Spring Boot 4.1.2, Java 25.
- **CSP**(확인, `src/front/vite.config.ts`): 빌드 `<meta>` CSP 는 `default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self'; font-src 'self'; connect-src 'self'; … style-src-attr 'none'`. `style-src 'unsafe-inline'` 는 Radix 대화상자가 `<style>` 을 넣어서 열려 있다(그 파일 주석). 그래서 **CSS 주입 방어는 CSP 에 기대지 않는다** — 검증과 적용 방식이 막는다(8절).
- **CSSOM 과 `style-src-attr`**: 
  - **확인(간접)**: `vite.config.ts` 주석은 「`style-src-attr 'none'` 은 마크업의 `style=` 속성만 막고 React·Radix·ProseMirror 는 CSSOM(`el.style`)으로 써서 대상이 아니다(E2E 전체로 확인)」라고 적는다(1-C2 m-6). 이 저장소 E2E 가 CSP 위반 0건으로 통과한 것은 앞 결정 문서에 있다(`docs/decisions.md` 1-C1 구현 절 6번: 「React 의 `style` 속성 쓰기는 위반이 없었다」, Radix 대화상자의 `<style>` 요소만 `style-src-elem` 위반이어서 `'unsafe-inline'` 을 더했다).
  - **추정(직접 미확인)**: `document.documentElement.style.setProperty('--primary', '#112233')` 같은 **사용자 정의 속성 쓰기**가 같은 길이라 막히지 않는다. 위 확인은 React `style` 속성·Radix·ProseMirror 의 CSSOM 쓰기를 본 것이지 이 호출을 본 것이 아니다. 같은 `el.style` 채널이라 막히지 않을 것으로 **추정**한다(CSP Level 3 가 `style-src-attr` 을 인라인 `style` 속성의 파싱 적용에 한정한다고 읽는다 — 명세 원문은 이 작업에서 확인하지 못했다).
  - **계획**: 1-D1 첫 Task 가 빌드 산출물 + CSP 아래 Chromium 에서 (a) `setProperty` 가 적용되고 위반이 0건인지, (b) 변이로 `setAttribute('style', …)` 를 쓰면 `style-src-attr` 위반이 실제로 생기는지(= CSP 가 걸려 있다는 증거)를 작은 시험으로 본다. (a)가 틀리면 15절 결정 7 의 대안(아래)으로 바꾸고 이 스펙의 6절을 고친다 — 그 판단은 개발 에이전트가 하지 않고 멈춰 보고한다.
- **현재 구조(확인)**:
  - 공개 셸 `features/site/PublicShell.tsx`: 머리글(`header.site-header`: 사이트 이름 링크·`SiteMenu`·`UserMenu`)·`<Outlet/>`·바닥글(`footer.site-footer`: 이름 `<p>`). 이름은 `useSite()`(`GET /api/site`, 쿼리 키 `["site"]`)로 읽고 읽기 전에는 그리지 않는다. `App.tsx` `Running` 이 `/admin/*`(lazy `AdminTree`) 밖에 공개 라우트를 `PublicShell` 레이아웃 아래로 둔다.
  - `GET /api/site` = `SiteController`: `settings` 표에서 `site.name`·`site.type` 을 **`findById` 두 번**(질의 둘)으로 읽는다. `@PublicApi`, 세션을 읽지 않는다.
  - `settings`(`V3`까지) 는 `key text PK, value text`. 저장은 `SettingsController`(`site.name` 만, `settings.update`, UPSERT 한 문장).
  - **`pages` 에는 `template` 칸이 없다**(확인, `V5__pages.sql`). 이 작업을 시킨 문서는 「`pages.template` 칸(1-C1 `V5__pages.sql`)」이라고 썼지만 틀렸다 — `docs/decisions.md` 482행도 「`template` 없음. 템플릿은 1-D(Q15)」다. FR-404 는 새 마이그레이션(V9)이 필요하다.
  - `index.css`: shadcn 변수(`--background`·`--primary`·`--radius` 등, oklch)가 `:root`·`.dark` 에 있고 `@theme inline` 이 `--color-*`·`--radius-*`·`--font-sans`(`'Geist Variable', sans-serif`)를 만든다. `.dark` 값이 이미 있다. `@custom-variant dark (&:is(.dark *))`. `html { @apply font-sans }`.
  - `button.tsx`·`input.tsx` 는 `dark:` 변형을 쓴다. Tailwind 4.3.5 의 `--spacing: 0.25rem` 은 설치된 `node_modules/tailwindcss/theme.css` 325행에서 확인했다.
  - html-sinks 검사(`tests/html-sinks.test.sh`)는 `localStorage`·`sessionStorage` 를 이미 금지 이름으로 센다. `src` 의 비시험 파일(`.ts`·`.tsx`·`.css`)에서 `setProperty`·`setAttribute`·`cssText`·`adoptedStyleSheets`·`style=`·`style={`·`createElement(` 는 **0회**다(확인, grep).
  - 공개 첫 화면 JS 는 약 385 kB(공개 chunk 321.65 + 공유 63.16)이고 `AdminGate-*.js` 는 494.37 kB 다(확인, `docs/decisions.md`). 1-C4 에서 `MenusPage` 하나가 `AdminGate` 를 488.23 → 494.37 kB(+6.14)로 키웠다 — 5.63 kB 여유는 화면 하나보다 작다.
- **`@theme inline` 이 런타임 덮어쓰기에 미치는 영향(추정)**: `--color-background: var(--background)` 처럼 변수를 가리키는 줄은 유틸리티가 `var(--background)` 를 그대로 쓰므로 런타임에 `--background` 를 바꾸면 따라간다고 읽는다. 반면 `--font-sans` 는 글꼴 목록 **값**이라 유틸리티가 값을 박을 수 있다 — 그래서 글꼴은 변수를 덮지 않고 `data-font` 속성 + CSS 규칙으로 `font-family` 를 직접 정한다(6.2). `--spacing` 은 4.3.5 의 `theme.css` 에 있고 유틸리티가 `calc(var(--spacing) * N)` 을 쓴다고 읽는다(추정, 17절 확인).

## 2. 입력 정리 — `docs/decisions.md` 에서 1-D 로 넘어온 줄과 처분

`grep -n -E "1-D|Q15|템플릿|레이아웃 변형|ponytail" docs/decisions.md` 로 찾은 줄 가운데 1-D 로 미룬 것 전부.

| 출처(`docs/decisions.md`) | 내용 | 1-D 처분 |
|---|---|---|
| 7~10행 D-1 | 색·글꼴·간격 토큰 + 레이아웃 변형 + 선언, API 가 내리고 SPA 가 런타임에 적용, JS 테마 없음, 영향표(304 없어짐, 301·302·306·307·308·312 바뀜, 303·305·309·310·311·313 유지) | 이 스펙 전체. 영향표 대조는 12절 |
| 101행(1-D 테마), 446행 Q15, 482행 | 페이지별 템플릿 FR-404 는 1-D. `pages.template` 없음 | **1-D2**: V9 + 모양 셋(15절 결정 11) |
| 1276·1394행 1-C1 8.2 `ponytail:` 「렌더 오류 경계」 | `App.tsx` 의 `ponytail:` 조건이 「설정값으로 화면을 고르는 부품이 생기면(1-D 레이아웃 변형) `Running` 에 경계 하나」 | **조건이 충족된다 → 1-D2 에서 경계 하나를 둔다**(6.6, 결정 13). `ponytail:` 주석을 지운다 |
| 1287행·1407행 1-C4 | 공개 머리글의 하위 메뉴 모양(펼침 부품 없음), 바닥글 모양(거의 빈 띠) | **1-D2**: `menu` 변형(`inline`·`stacked`)이 중첩 목록의 들여쓰기·점·배치를 정하고, 바닥글은 머리글 정렬을 따른다(6.5) |
| 1431행 M-8 | 공개 머리글 중첩 `ul` 에 클래스가 없어 들여쓰기·점이 눈에 안 보일 것 | **1-D2**(위와 같다). 모양을 사용자 확인 목록에 올리라던 것은 16절 U9 |
| 1349행 | `AdminGate-*.js` 494.37 kB, 500 kB 경고까지 5.63 kB, 관리 화면이 하나 늘면 경고, 대비책 = `RichEditor` 를 둘째 경계로 | **1-D3 첫 Task**(결정 15). 관리 화면(`ThemesPage`)을 더하기 **전에** 뗀다. `chunkSizeWarningLimit` 은 쓰지 않는다 |
| 1407행(1-C4 「고치지 않은 것」) | 공개 첫 화면 요청이 하나 늘었고 캐시가 없어 매 화면 DB 를 한 번 읽는다(Q22) | 테마를 **새 요청이 아니라 `/api/site` 에 싣는다**(결정 6) — 요청 수는 그대로, 질의는 5.1 에서 계산 |
| 1410행(`ponytail:` 전역 advisory 잠금, 100개 상한 상수) | 메뉴 쪽 | 해당 없음. 다만 테마 쓰기의 잠금(5.2 `THEME_LOCK`)은 같은 꼴을 쓴다 |

**원문·지시문과 달라지는 사실**: ① `pages.template` 은 V5 에 없다(위). ② 원문 A-212·FR-311 은 테마가 낸 **템플릿**이 `.Theme.<키>` 로 값을 읽는다는 전제인데 D-1 은 업로드한 코드·템플릿을 허용하지 않아 값을 읽을 소비자가 없다(결정 12).

## 3. 테마 선언 v1(`theme.json`) — 닫힌 어휘

테마는 **닫힌 어휘로 된 JSON 데이터**다. 코드·템플릿·CSS 문자열·URL 이 없다. 모르는 키는 거부한다(원문 D41 2절 「모르는 속성은 오타가 조용히 무시되지 않게」와 같은 이유).

```json
{
  "format": 1,
  "key": "ocean",
  "name": "오션",
  "author": "예시 제작자",
  "version": "1.0.0",
  "requires": "0.1.0",
  "base": "light",
  "colors": {
    "background": "#fbfdff", "foreground": "#0b1b2b",
    "muted": "#e6eef7", "muted-foreground": "#3a4d63",
    "primary": "#0b5cad", "primary-foreground": "#ffffff",
    "border": "#b8c7d9"
  },
  "font": "sans",
  "density": "normal",
  "radius": "medium",
  "layout": { "header": "bar", "menu": "inline" }
}
```

| 키 | 필수 | 규칙 |
|---|:---:|---|
| `format` | ✔ | 정수 `1`. 코어가 모르는 수면 거부(저장)·기본 테마로 대체(내보낼 때). FR-313 의 한 갈래(결정 14) |
| `key` | ✔ | `^[a-z][a-z0-9-]{0,31}$` 형식만 본다. 내장 키(`default`·`dark`)와 같은 **업로드는 검증기가 아니라 처리기가 409 로 막는다**(5.2, 결정 2) |
| `name` | ✔ | 1~50자, `SiteName.error` 규칙(공백만·제어 문자 거부). 화면에는 **텍스트 노드로만** 그린다 |
| `author`·`version` | | 0~50자·`major.minor.patch`(선택). 표시용 |
| `requires` | | `major.minor.patch` 숫자 비교(원문 D17). 코어 버전이 낮으면 기본 테마로(결정 14). 형식이 틀리면 저장 거부 |
| `base` | ✔ | `light` \| `dark`. 고르지 않은 토큰이 어느 내장 값에서 오는지(`dark` 면 `<html>` 에 `.dark` 클래스) |
| `colors` | | **7색을 모두 주거나 아예 없거나**(일부만이면 거부). 각 값 `#rrggbb`. 업로드는 대소문자를 받고 **소문자로 정규화해 저장**한다. 저장값·내보내는 값·프런트 적용은 `^#[0-9a-f]{6}$` 만 받는다. 대비 검사(9절) |
| `font` | | `sans`(번들 Geist, 기본) \| `system` \| `serif` \| `mono` — 이름만 받는다. 글꼴 목록 문자열은 프런트 표에 있고 서버·선언은 이름만 안다 |
| `density` | | `compact` \| `normal`(기본) \| `relaxed` — 간격 토큰(Tailwind `--spacing` 0.2·0.25·0.3 rem, 6.2) |
| `radius` | | `none` \| `small` \| `medium`(기본, 현재 `--radius` 0.625rem) \| `large` — 모서리 토큰 |
| `layout.header` | | `bar`(기본: 이름 왼쪽·메뉴·로그인 오른쪽) \| `centered`(이름 위·메뉴 아래, 가운데) |
| `layout.menu` | | `inline`(기본: 최상위 가로, 하위는 들여쓴 목록) \| `stacked`(세로 목록) |
| 그 밖의 키 | | 거부. 특히 `screens`(`admin.json` 칸)·`logo`·`favicon`·`css`·`js` 는 「지원하지 않는 칸」이다 |

- **색 한 묶음 규칙**: 색만 값이 자유 형식이고 나머지는 모두 이름(열거형)이다. 즉 선언이 CSS 로 흘러가는 문자열은 `#rrggbb` 일곱 개뿐이다(8절).
- **병합**: 사용자 정의 테마는 모든 칸이 선택이다. 없는 칸은 `base` 에 맞는 내장 값(= 코어 CSS 의 현재 값)이 쓰인다 — 원문 「부분 오버라이드가 정상 사용법」(FR-308·D40)을 이 어휘로 옮긴 것이다. 내장 테마 둘은 **색 토큰 값을 갖지 않는다**: `default` = `{base: light}`(오늘의 모양 그대로), `dark` = `{base: dark}`(`index.css` 의 `.dark` 값 그대로).
- **해결된 테마**(서버가 내보내는 모양): `key`·`base`·`colors`(없으면 `null`)·`font`·`density`·`radius`·`layout{header,menu}` — 선택 칸은 기본값으로 채운 **완전한** 값이다(5.1).
- **크기**: 이름·저자 길이 상한과 열거형이라 정규화한 JSON 은 약 1 kB 이하다(계산, 재지 않았다). 업로드 본문은 전 요청 1 MiB 상한(1-C1 결정 ②)이 막는다. 사용자 정의 테마는 **모두 20개**까지(추가에만, 정책값, 코드 상수 + `ponytail:` — 결정 2).

## 4. 저장

| 표·키 | 내용 |
|---|---|
| **V8** `themes` | `key text PK CHECK (key ~ '^[a-z][a-z0-9-]{0,31}$')`, `definition jsonb NOT NULL CHECK (jsonb_typeof(definition) = 'object' AND pg_column_size(definition) <= 4096)`, `created_at`·`updated_at`. `definition` 은 **서버가 정규화한 선언**이다(받은 바이트가 아니다). 내장 테마는 행이 없다(코드 상수) |
| `settings` 키 `theme.active` | 활성 테마 키. 없으면 `default`. 내장이든 사용자 정의든 같은 칸. 외래키가 없다(내장은 행이 없으므로) — 없는 키·깨진 선언은 내보낼 때 `default` 로 대체한다 |
| 권한 V8 | `theme.view`(A-202 조회)·`theme.activate`(A-202 교체) — operator 에게 부여, editor 에게는 없다(원문 D15 2.5 표). `Permission` enum 에 같은 커밋으로 |
| **V9** `pages.template` | `ALTER TABLE pages ADD COLUMN template text NOT NULL DEFAULT 'default' CHECK (template ~ '^[a-z][a-z0-9_]{0,31}$')`. **열거는 CHECK 에 넣지 않는다**(모양이 늘 때마다 마이그레이션이 필요하다) — 허용 목록은 코드가 정한다(저장 때 422, 내보낼 때 모르는 값은 `default`) |
| 권한 V10 | `theme.upload`(A-203) — **어떤 내장 역할에도 없다 = admin 만 가진다**(원문 D15 「빈 열」). enum 에 같은 커밋으로 |
| 시험이 숫자를 세는 곳 | `MigrationTest`(권한 수 16 → 18(V8) → 19(V10), 버전 목록 1..8·9·10), `RolesApiTest`(operator 목록), `MeTest`(`can` 키), `SystemApiTest`(A-602 마이그레이션 목록) — 1-C4 에서 계획 밖으로 바뀐 전례가 있다 |

작업 로그 동작 셋(`OperationLog.Action`): `theme.activate`·`theme.upload`·`theme.delete`, 대상 `theme`, `target_id` = 테마 키, 요약 비움. 내용(색 값)은 남기지 않는다. A-601 이름표 「테마 교체」·「테마 올리기」·「테마 지우기」.

## 5. API

### 5.1 공개 `GET /api/site`(확장 — 새 경로를 만들지 않는다, 결정 6)

```json
{ "name": "…", "type": "…",
  "theme": { "key": "ocean", "base": "light",
             "colors": { "background": "#fbfdff", … 7개 } ,
             "font": "sans", "density": "normal", "radius": "medium",
             "layout": { "header": "bar", "menu": "inline" } } }
```

- `colors` 는 `null` 이거나 일곱 개 모두. 나머지는 항상 값이 있다.
- **세션·권한을 읽지 않는다**(`Actor` 를 받지 않는다). 쿠키가 있든 없든 본문이 바이트까지 같다. 캐시는 없다(`no-store`, 사용자 답 Q22) — 지금의 공개 API 헤더 그대로.
- **질의 수 고정 둘**: ① `SELECT key, value FROM settings WHERE key IN ('site.name','site.type','theme.active')` 한 번(지금은 `findById` 두 번이므로 **1 줄어든다**), ② `theme.active` 가 내장이 아닐 때만 `SELECT definition FROM themes WHERE key = ?`. 행 수·테마 수와 관계없다(시험: `pg_stat_statements`, 1-C4 와 같은 꼴).
- **내보낼 때 다시 검증**(저장 때와 같은 검증기): 깨진 `definition`(DB 직접 수정)·`format` 초과·`requires` 가 코어보다 높음·대비 미달 중 하나면 **`default` 로 대체**하고 200 이다. 익명 요청마다 로그를 남기지 않는다(증폭기, 1-C4 와 같다). 운영자는 A-202 의 상태 열로 안다(5.2).
- **최악 바이트(계산, 재지 않았다)**: 이름 100자 한글 약 300 B + 유형 + 테마(키 32 + 색 7개 약 235 B + 열거 약 120 B) = **약 0.7 kB**. 모든 공개 요청에 실린다(캐시 없음). 사용자 정의 테마 수(20)는 이 응답에 영향이 없다.

### 5.2 관리 API(1-D1 둘, 1-D3 셋)

| 메서드·경로 | 권한 | 재인증 | 설명 |
|---|---|:---:|---|
| `GET /api/admin/themes`(1-D1) | `theme.view` | – | 내장 + 사용자 정의 목록: `key`·`name`·`author`·`version`·`builtin`·`state`. 그리고 `active_key`·`effective_key`·`dev_build`. `state`: `ok`·`invalid`(선언이 깨짐)·`requires`(코어보다 높은 요구). `active_key ≠ effective_key` 면 화면이 「선택됨」(원문 A-202 FR-313 문구)으로 보인다 |
| `POST /api/admin/themes/active`(1-D1) | `theme.activate` | 아니오(원문 D15:544 「켜기는 되돌릴 수 있다」) | 본문 `{key}`. 내장이거나 행이 있고 `state=ok` 인 키만 — 없으면 404, 깨진 것은 422 `errors.key`. UPSERT 한 문장. 값이 바뀔 때만 기록 |
| `GET /api/admin/themes/{key}`(1-D3) | `theme.view` | – | 해결된 테마 하나(5.1 의 `theme` 모양). 미리보기(7.3)가 쓴다. 없는 키·형식이 틀린 키는 404, 깨진 선언은 422 가 아니라 200 + `state` 로 알린다(미리보기에서 왜 안 되는지 보이게) — 단 해결된 값 대신 `theme: null` |
| `POST /api/admin/themes`(1-D3) | `theme.upload` | **예**(D15 5.3-1, 원문은 코드 업로드라 대상이었다 — 같은 값을 유지한다, 결정 15) | 본문 = 선언 JSON. 검증기 통과 못 하면 422 `errors{경로: 문구}`(예 `colors.primary`·`layout.header`·`format`). 같은 키가 **활성이면 409**, 비활성이면 덮어쓴다(원문 D40 「동명 테마 재업로드」). 내장 키는 409(「내장 테마는 덮어쓸 수 없습니다」). **새 키로 21번째**는 422 `errors.key` 「테마는 20개까지 둘 수 있습니다」 — 이미 있는 키를 덮어쓰는 것은 20개에서도 허용 |
| `POST /api/admin/themes/{key}/delete`(1-D3) | `theme.upload` | 아니오(다시 올릴 수 있다) | 활성이면 409, 내장·없는 키는 404 |

- **쓰기 경쟁 — 상수 키 advisory 잠금 하나**: 활성 교체·업로드·삭제는 모두 한 트랜잭션 안에서 `pg_advisory_xact_lock(THEME_LOCK)` 을 **먼저** 잡고 그 아래에서 읽고 쓴다(1-C4 `TREE_LOCK` 꼴). `THEME_LOCK` 은 `TREE_LOCK`(4160283911507)·Flyway 키(77431708279161)와 다른 상수다(구현 때 확인). 잠금이 없으면 두 순서가 열린다 — ① 활성 교체가 행을 읽은 뒤 삭제가 커밋돼 **없는 키가 활성**이 된다 ② 업로드가 「활성 아님」을 읽은 뒤 활성 교체가 끼어 **업로드가 활성 테마를 덮어쓴다**(409 규칙이 막으려던 바로 그 경우). `theme.active` 행이 아직 없는 설치도 있어 `FOR UPDATE` 로는 막을 수 없다. 20개 상한도 이 잠금 아래에서 코드로 센다(한 문장 `INSERT … WHERE count < 20` 은 덮어쓰기까지 0행으로 막는다). 활성 교체는 잠금 아래에서 키 존재·`state=ok` 를 보고 UPSERT 한다.
- 모든 처리기는 `@AdminPermission`(기동 점검 대상). 새 POST 는 `ReauthTargetsTest` 의 두 표 중 하나에 넣어야 통과한다(`TARGETS`: 업로드, `NOT_TARGETS`: 활성·삭제).
- 오류는 Problem Details, JSON 은 snake_case. 404·409 `detail` 은 코드 상수다(요청 값을 되비추지 않는다).
- 설정 API(`POST /api/admin/settings`, `settings.update`)에 테마를 얹지 않는다 — 원문이 활성 교체를 A-202 로 한정한 이유(권한 분리를 우회하지 않으려고)와 같다.

### 5.3 페이지(1-D2)

`pages.template` 이 `GET /api/admin/pages`(항목)·`GET /api/admin/pages/{id}`·작성·수정 본문(`template`, 없으면 작성 `default`·수정 **유지**)·공개 `GET /api/pages/{slug}`(`template`)에 실린다. 허용 값은 `default`·`wide`·`centered`. 모르는 값은 저장 때 422 `errors.template`. **발행된 페이지의 템플릿 변경은 수정의 일부라 1-C1 결정 ①(`page.publish` 도 요구)이 그대로 걸린다** — 공개 출력이 바뀌기 때문이다(시험으로 고정). 공개 응답의 `template` 은 내보낼 때 허용 목록 밖이면 `default`(프런트도 같은 규칙).

## 6. 프런트 적용

### 6.1 어휘와 한 곳

적용 코드는 `src/front/src/features/site/applyTheme.ts` **한 파일**이다. 이 파일만 `setProperty`·`dataset`·`classList` 로 `<html>` 을 만진다(html-sinks 가 강제, 8.3).

```
applyTheme(root: HTMLElement, t: SiteTheme | undefined): () => void   // 되돌리는 함수를 돌려준다
```

### 6.2 무엇을 어떻게 쓰는가 — 열거형은 속성, 색만 CSSOM

| 토큰 | 쓰는 법 | 값의 출처 |
|---|---|---|
| `base` | `root.classList.toggle("dark", base === "dark")` | `"dark"` 만 참 |
| `font` | `root.dataset.font = <열거형>` | 프런트 표(`sans`·`system`·`serif`·`mono`)에 있으면 그 이름, 아니면 `sans` |
| `density` | `root.dataset.density` | 표에 있으면, 아니면 `normal` |
| `radius` | `root.dataset.radius` | 표에 있으면, 아니면 `medium` |
| `colors` | 표에 있는 일곱 키마다 `/^#[0-9a-f]{6}$/` 이면 파생 표의 변수 이름마다 `root.style.setProperty("--변수", 값)`, 아니면 그 변수를 `removeProperty` | 서버 응답 값 — **프런트가 한 번 더 막는다**(8.2) |

- **`index.css` 에 더하는 것(1-D1)**: `[data-font="serif"] { font-family: … }`(`system`·`mono` 도), `[data-density="compact"] { --spacing: 0.2rem }`·`[data-density="relaxed"] { --spacing: 0.3rem }`, `[data-radius="none"] { --radius: 0 }`·`small 0.375rem`·`large 1rem`. 속성 선택자 하나라 `<html>` 에도 미리보기 상자(7.3)에도 쓰인다. **글꼴 문자열·값은 모두 코어 CSS 와 프런트 상수에 있고 서버에서 오지 않는다.**
- **색 파생 표**(shadcn 이 가진 변수가 선언의 일곱보다 많다): `background → --background·--card·--popover`, `foreground → --foreground·--card-foreground·--popover-foreground·--secondary-foreground·--accent-foreground`, `muted → --muted·--secondary·--accent`, `muted-foreground → --muted-foreground`, `primary → --primary`, `primary-foreground → --primary-foreground`, `border → --border·--input`. 표는 `applyTheme.ts` 한 곳에 상수로 둔다. 나머지(`--destructive`·`--ring`·`--chart-*`·`--sidebar-*`)는 `base` 의 값 그대로다. 대비 검사(9절)가 파생 짝(`foreground` 위의 `muted` 등)을 포함하는 까닭이다.
- **전부 `<html>` 에 쓴다**: Radix 포털이 `<body>` 로 나가도 상속받고, 어두운 테마의 바깥 여백(스크롤 끝)이 흰색으로 남지 않는다. 감싸는 `<div>` 에 쓰지 않는다.
- **돌려주는 함수**는 위에서 쓴 것을 모두 지운다(`removeProperty`·`delete dataset.*`·`classList.remove("dark")`). 시험이 「지운 뒤 `<html>` 에 `style` 속성도 `data-*` 도 `dark` 도 없다」를 본다.
- **대안(탐침이 CSSOM 추정을 부정할 때만, 결정 7)**: 색도 팔레트 이름 열거형으로 바꿔 `data-*` 규칙만 쓴다(자유 색을 잃는다) 또는 `<style>` 요소에 서버가 만든 규칙 문자열을 넣는다(CSP 는 이미 `unsafe-inline` 이라 막지 않지만 `;}` 탈출 자리가 생기고 html-sinks 의 문자열 싱크 규칙과 부딪힌다 — 고르지 않은 이유).

### 6.3 범위 — 공개 화면에만(결정 8)

`PublicShell` 이 마운트돼 있는 동안만 적용하고(`useEffect` 의 정리 함수가 되돌린다) `/admin/*`·설치·대기 화면은 코어 모양이다. `/login` 은 공개 셸 안이라 테마가 적용된다. 근거: 읽을 수 없는 선언이 그것을 고칠 화면까지 깨뜨리지 않는다(관리자는 언제나 코어 모양으로 복구한다). 원문도 관리자 배색을 따로 둔다(D19:1890). 대가: 운영자가 관리 화면에서는 자기 사이트의 색을 보지 못한다 → 미리보기(7.3)로 메운다.

### 6.4 FOUC 와 캐시 없음(Q22)(결정 9)

- **지금의 흐름(확인)**: 정적 `index.html` → 모듈 JS → `/api/health` → `Running` → `/api/site`·`/api/menus`·페이지 요청이 병렬. 테마는 `/api/site` 와 함께 온다(요청 수 그대로).
- **고른 방식**: `PublicShell` 이 `useLayoutEffect` 로 `<html data-theme-pending>` 을 켜고(첫 그리기 전), `["site"]` 쿼리가 **끝나면(성공이든 실패든)** 끈다. CSS `html[data-theme-pending] #root { opacity: 0 }` — **`visibility`·`display` 가 아니라 `opacity`** 다(숨겨도 초점이 가고 스크린 리더가 읽으며, `useFocusOnMount` 가 h1 에 초점을 주는 기존 시험·동작이 안 바뀐다). 상한 **2 초**(정책값, `ponytail:` — 서버가 안 대답해도 내용은 보인다. 늦게 온 테마는 그때 적용된다). `/api/site` 가 실패하면 기본 테마로 보인다.
- **이것이 없애는 것**: 「기본 모양으로 그려졌다가 테마로 바뀌는」 내용의 번쩍임.
- **없애지 못하는 것(추정)**: **JS 가 뜨기 전 빈 문서**의 배경은 코어 기본(흰색)이다. 어두운 테마의 방문자는 그 짧은 구간에 흰 화면을 볼 수 있다. 막으려면 서버가 첫 응답에 테마를 싣거나(D-2, Phase 4 에서 Spring 이 `index.html` 을 만들 때) `/api/theme.css` 를 `<link>` 로 걸어야 한다. 어느 쪽이든 Q22(캐시 없음)와 직접 부딪히지는 않지만 이 단계의 범위 밖이다(16절 U4). `localStorage` 에 마지막 테마를 두는 방식은 쓰지 않는다 — html-sinks 가 금지하는 이름이고, 클라이언트 캐시라 Q22 의 뜻과 부딪힐 수 있다.
- **바뀌는 기존 시험**: `PublicShell.test` 에 「메뉴_응답을_기다리는_동안에도_본문_h1_이_보이고_초점이_h1_에_있다」(1-C4)·「사이트_정보를_기다리는_동안에도_바닥글에_p_가_없다」가 있다. `opacity` 방식은 DOM 을 그대로 두므로 **이 둘은 바뀌지 않아야 한다** — 바뀌면 방식이 틀린 신호다(계획 Review Focus).

### 6.5 레이아웃 변형(1-D2, 결정 10)

- `PublicShell` 을 **데이터를 읽는 부품**(`PublicShell`: `useSite`·`useEffect` 적용)과 **표시 부품**(`SiteHeader`·`SiteFooter`: 이름·메뉴 노드·레이아웃 값을 받아 그린다)으로 가른다. 표시 부품은 7.3 미리보기도 쓴다.
- 변형은 **같은 DOM 에 클래스만 바꾼다**(컴포넌트를 갈아 끼우지 않는다 — 라우트 아래가 다시 마운트되거나 초점이 다시 옮겨지지 않게). `layout` 값은 프런트 표로 걸러 모르는 값은 기본으로 그린다.
  - `header`: `bar` = 지금 모양. `centered` = `flex-col items-center text-center`, 바닥글도 가운데(**바닥글 모양은 머리글 정렬을 따른다** — 1-C4 가 넘긴 질문의 답).
  - `menu`: `inline` = 최상위 항목 가로, 하위 `ul` 은 들여쓰고 점 없음. `stacked` = 모든 단계 세로, 들여쓰기만. 두 모양 모두 중첩 `ul` 에 클래스가 있다(M-8). 펼침 부품은 넣지 않는다(상호작용·접근성 비용).
- 첫 화면 JS 비용: 클래스 몇 줄(1-D2 끝 빌드로 기록, 계산하지 않는다).

### 6.6 렌더 오류 경계(1-D2, 결정 13)

`Running` 의 공개 라우트 묶음(`PublicShell` 레이아웃)을 클래스 컴포넌트 `PublicErrorBoundary` 하나로 감싼다. 던지면 고정 문구 「화면을 표시하지 못했습니다. 새로 고침하세요」(h1 에 초점, 요청 주소·오류를 되비추지 않는다 — NFR-210)와 **테마를 되돌린 상태**를 보인다(경계가 `applyTheme` 의 정리 함수를 부르게 `PublicShell` 정리 효과가 이미 있다). 주소가 바뀌면(`location.key`) 다시 시도한다. 관리자·설치 쪽은 경계를 두지 않는다(각자의 lazy 대체 화면이 있다). `App.tsx` 의 `ponytail:` 줄을 지운다.

### 6.7 페이지 템플릿(1-D2, 결정 11)

`PageView` 의 `<main>` 클래스: `default` = 지금(`max-w-2xl`), `wide` = `max-w-5xl`, `centered` = `max-w-2xl text-center`(제목·본문 가운데). `RichHtml` 은 건드리지 않는다. 템플릿은 **레이아웃 변형과 독립**이다(테마가 머리글·메뉴를 고르고, 페이지가 본문 폭·정렬을 고른다). `A-302` 의 선택은 `<select>` 하나(라벨 「페이지 모양」)이고 칸 이름은 API 키 `template` 이다.

## 7. 관리 화면(1-D3) — A-202·A-203 을 한 화면 `/admin/themes` 로

원문 A-202(목록·활성)와 A-203(업로드)은 권한이 갈리지만 한 화면에서 보이는 것이 짧다. 한 라우트 `themes`(메뉴 이름 「테마」, `theme.view`)에 **섹션 둘**: 「테마 목록」(항상), 「테마 올리기」(`can['theme.upload']` 일 때만 — 숨김은 편의, 막는 것은 서버).

- **7.1 목록·활성(A-202)**: 표 한 행에 이름(텍스트 노드)·키·저자·버전·`내장`/`사용자 정의`·상태(`사용 중`·`선택됨`(활성이지만 대체됨)·`깨짐`·`코어 버전 필요`·`—`)·단추 「켜기」(`theme.activate` 일 때, 깨진 행은 비활성)·「미리보기」·「삭제」(사용자 정의·비활성·`theme.upload`, 확인 대화상자). 개발 빌드(`dev`)면 `requires` 비교를 건너뛴다는 경고 한 줄(원문 A-202).
- **7.2 올리기(A-203)**: 파일 하나(`.json`, `accept` 는 편의)를 브라우저가 읽어(`File.text()`) JSON 으로 파싱해 보낸다. **multipart 가 아니다**(요청 해석기가 꺼져 있고, 업로드 한 경로 10 MiB 예외도 필요 없다). 파싱이 안 되면 요청 없이 칸 오류. 서버 422 의 `errors` 경로를 목록으로 보인다(문구는 서버 상수). 재인증 창이 닫혀 있으면 1-B2 의 재인증 부품을 그대로 쓴다(구현 때 코드 읽기로 확인). 성공하면 목록을 다시 읽고 초점은 h2 로. 같은 키가 활성이면 409 문구 「사용 중인 테마는 덮어쓸 수 없습니다. 다른 테마를 켠 뒤 올리세요」. **올린 즉시 켜지 않는다**(원문 D19 2024 「업로드 즉시 활성화 체크박스 없음」).
- **7.3 미리보기(결정 16)**: 행의 「미리보기」(그리고 올리기 직후의 선언)는 **서버를 거치지 않고** 선언을 `ThemePreview` 상자에 적용해 보인다 — 상자는 표시 부품(`SiteHeader`·`SiteFooter` + 제목·본문 한 단락·`Button`·흐린 글줄·테두리 상자)을 가짜 데이터로 그린다. `applyTheme` 의 대상은 `<html>` 이 아니라 **그 상자**(`root` 인자) — `[data-font]` 등이 속성 선택자라 상자에도 먹는다. 공개 응답이 세션에 따라 달라지지 않으므로 「미리보기용 서버 상태」를 만들지 않는다. 대가: 상자는 실제 화면의 축소 복제라 둘이 어긋날 수 있다 → 상자가 **같은 표시 부품**을 쓰게 해 어긋남을 줄인다(추정).
  - 미리보기에 쓰는 선언은 **서버가 이미 검증한 값**(목록 API 가 해결된 테마를 행마다 싣지 않는다 — 대신 `GET /api/admin/themes/{key}`(`theme.view`)가 해결된 테마 하나를 준다)이거나 올리기 전 선언(서버 검증을 거치지 않았으므로 `applyTheme` 의 프런트 겹이 막는다).
- 초점·알림: 1-B·1-C 관례(성공 문구는 공용 변경 함수의 필수 인자, 저장 중 단추 잠금, 알림은 `role=status`).
- **새 API**: `GET /api/admin/themes/{key}`(`theme.view`)를 1-D3 에서 더한다(5.2 표의 `GET /api/admin/themes/{key}` 줄).
- **`AdminGate` 크기**: 이 화면을 더하기 **전에** `RichEditor` 를 둘째 경계로 뗀다(결정 15, 계획 1-D3 첫 Task). 1-D3 끝 빌드에서 「larger than 500 kB」 0줄이 완료 기준이다.

## 8. 보안

### 8.1 위험 표(테마 값은 사용자가 쓴 값이고 CSS 로 흘러간다)

| # | 위험 | 막는 곳 | 시험 |
|---|---|---|---|
| T1 | **CSS 주입**: `url(…)`·`expression(…)`·`;}` 탈출·`@import`·`\` 이스케이프·주석 `/* */` 가 색 값에 | 색은 `^#[0-9a-f]{6}$`(서버 저장·내보낼 때, 프런트 적용 때 세 겹). 나머지는 이름 열거형이라 **문자열이 CSS 에 닿지 않는다**. 적용은 `setProperty` 로 **속성 하나에 갇힌다**(추정 — 값이 한 선언으로 파싱된다고 읽는다, 17절 확인) | `themes.json` 거부 벡터(아래), `applyTheme.test` 의 속성 불변식, E2E 에서 주입 값이 DB 에 있어도 화면이 기본 |
| T2 | **XSS**: 이름·저자·키가 HTML 로 | 텍스트 노드로만 그린다. `dangerouslySetInnerHTML` 은 `RichHtml` 1회 그대로(html-sinks) | `ThemesPage.test` 「이름의_태그는_글자」, E2E 에서 `__xss`·대화상자 0 |
| T3 | **CSP 위반**: 인라인 `style=` 속성·`<style>` 요소 | `setAttribute('style'`·`style=`·`cssText`·`adoptedStyleSheets`·`createElement("style")` 금지(html-sinks, 8.3). `style-src-attr 'none'` 은 그대로 | 모든 E2E 가 받지 않은 CSP 위반 0, 탐침 변이가 Red |
| T4 | **거대한 값** | 이름·저자 50자, 본문 1 MiB 필터, 정규화 후 4096 B CHECK, 20개 상한. 응답 약 0.7 kB | 벡터(51자·`colors` 한 개 누락·키 1000개), 20개 넘는 업로드, 21번째 422 |
| T5 | **잘못된 색·열거형이 화면을 깨뜨림(FR-312)** | 내보낼 때 다시 검증해 깨졌으면 기본 테마. 프런트도 모르는 열거형은 기본으로(jar·프런트 판 어긋남 대비, 결정 14) | DB 직접 수정 4종 벡터 → `/api/site` 기본 테마 200 |
| T6 | **공개 응답이 세션에 따라 달라짐** | `Actor` 를 받지 않는다. 같은 `/api/site` 에 관리용 필드를 섞지 않는다(관리 정보는 `/api/admin/themes`) | 「쿠키가_있어도_없어도_본문이_바이트까지_같다」(익명·operator·admin) |
| T7 | **권한 우회**: `settings.update` 만 가진 사람이 테마를 바꿈, `theme.activate` 가 업로드까지 | 설정 API 에 테마 칸 없음(고정 레코드), 활성·업로드 권한 분리(operator = 활성만, admin = 업로드), 업로드는 재인증 | `ThemesApiTest` 권한 표(editor·operator·admin·익명·CSRF 없음) |
| T8 | **저장 순서·경쟁**: 활성 테마를 지우거나 덮어씀, 지워진 키가 활성이 됨 | 활성 교체·업로드·삭제 모두 `THEME_LOCK` advisory 잠금 아래에서 읽고 쓴다(5.2) | 결정적 동시 시험 둘(활성 교체 vs 삭제, 활성 교체 vs 같은 키 업로드), 409 시험, 잠금 제거 변이 |
| T9 | **대비 낮은 테마로 읽을 수 없는 사이트** | 서버 검증(9절)이 저장·내보낼 때 거부·대체 | `themes.json` 경계 벡터(4.49 거부·4.5 허용) |
| T10 | **오류 메시지가 내부를 말함** | 422 `errors` 경로·문구는 코드 상수, 404·409 상수, 요청 값 되비춤 없음 | 문구 단언 |
| T11 | **서명·출처 없는 선언**(OPEN-10) | 업로드는 admin + 재인증 + 닫힌 어휘 + 20개 상한. 서명은 하지 않는다 — 코드가 아니라 데이터이므로 최악은 모양이 이상한 사이트이고 관리자 화면은 영향이 없다 | – |

**CSS 주입 거부 벡터**(`src/back/src/test/resources/theme/themes.json`, 서버 시험과 프런트 시험이 **같은 파일**을 읽는다 — 1-C 의 `links.json` 방식): `url(//evil.example/a)`·`#fff;}body{display:none}`·`#fff} @import "x"`·`red`(이름 색)·`rgb(0,0,0)`·`#ffff`(4자리)·`#fffffff`(7자리)·`#ggg000`·`#FFFFFF` 중 저장 후 대문자(업로드는 정규화, 내보낼 때·프런트는 거부)·`#fff\n`(끝 개행)·`#ffffff `(끝 공백)·`/**/`·NUL·`\` 이스케이프·`var(--x)`·`inherit`·`calc(…)`·빈 문자열·숫자·`null`·배열. 허용 벡터: `#000000`·`#ffffff`·`#0b5cad`·(업로드) `#0B5CAD`→`#0b5cad`.

### 8.2 값 검증의 겹(1-C 의 링크 검사처럼 저장·내보낼 때·그릴 때)

1. **저장 때(서버)**: 검증기 한 곳 `ThemeSpec.parse(JsonNode)` — 모르는 키·형·열거형·정규식·길이·필수·묶음 규칙·대비·`format`·`requires` 형식. 실패는 경로별 422.
2. **내보낼 때(서버)**: `definition` 을 같은 검증기로 다시 읽는다(저장값을 믿지 않는다). 실패하면 기본 테마.
3. **그릴 때(프런트)**: `applyTheme` 이 색을 정규식으로, 열거형을 표로 걸러 쓴다. 이 겹의 이유: 서버가 어긋난 판(jar 롤백·프런트 판 불일치)에서 모르는 값을 낼 수 있다.
4. DB `themes.definition` CHECK 는 객체 + 크기뿐이다 — 선언의 의미를 DB 가 검사하지 않는다(그 목록이 릴리스마다 는다). 마지막 둑이 아니라 방어선 둘(1·2) + 프런트(3)다.

### 8.3 싱크 검사(`tests/html-sinks.test.sh`) 규칙 추가(1-D1)

`NAMES` 에 `setProperty`·`setAttribute(`·`cssText`·`adoptedStyleSheets`·`style={`·`style=`·`createElement(` 를 더하고 예외 표에 `features/site/applyTheme.ts|setProperty|<횟수>`(색 일곱 키를 하나의 `for` 안에서 쓰므로 1) 한 줄만 둔다. 고정 입력 시험 셋(다른 파일의 `setProperty` 실패 / `applyTheme.ts` 의 첫 `setProperty` 통과 / 둘째 실패)을 먼저 Red 로 본다(1-C4 의 `href={` 예외와 같은 꼴). 한계: 파일·줄 단위 문자열 검사다. `setAttribute(` 는 `applyTheme.ts` 에서도 쓰지 않는다(`dataset`·`classList` 만) — 예외 없음.

### 8.4 CSP 는 바꾸지 않는다

`style-src-attr 'none'`·`style-src 'self' 'unsafe-inline'`·`script-src 'self'` 를 그대로 둔다. 1-D 는 인라인 `style=` 를 쓰지 않는다. 탐침(1-D1 첫 Task)이 이 줄의 전제를 확인한다.

## 9. 접근성 — 대비 검사

- **서버가 선언을 받을 때와 내보낼 때** WCAG 상대 휘도 공식으로 비율을 구한다(`Contrast.ratio(hexA, hexB)`, sRGB 를 선형화한 `0.2126R+0.7152G+0.0722B`, `(L1+0.05)/(L2+0.05)`). 기준:

  | 짝 | 최소 비율 | 까닭 |
  |---|---|---|
  | `foreground` ↔ `background` | 4.5 | 본문 |
  | `foreground` ↔ `muted` | 4.5 | 파생(`accent-foreground` 가 `accent`=`muted` 위) |
  | `muted-foreground` ↔ `background` | 4.5 | 인용문 |
  | `muted-foreground` ↔ `muted` | 4.5 | 흐린 글 |
  | `primary-foreground` ↔ `primary` | 4.5 | 단추 글자 |
  | `primary` ↔ `background` | 3.0 | 단추 경계(WCAG 1.4.11 비글자 3:1) |

  `border` 는 장식이라 짝이 없다. 색을 아예 주지 않은 테마(`default`·`dark`·색 없는 사용자 정의)는 검사 대상이 아니다.
- **색이 일곱 묶음 한 벌인 이유**: 일부만 바꾸면 안 바뀐 쪽이 코어의 oklch 값이라 서버가 비율을 알 수 없다(oklch → sRGB 변환을 서버가 하지 않는다). 한 벌이면 서버가 모든 짝을 계산한다. 대가: 색 하나만 바꾸려 해도 일곱을 적어야 한다.
- **내장 `default` 가 기준을 넘는지는 알지 못한다**(추정): `muted-foreground oklch(0.556 0 0)` 은 Tailwind neutral-500 이라 `#737373` 에 가깝고, 이것이 `muted oklch(0.97 0 0)`(`#f5f5f5` 가까이) 위에서 4.5 에 못 미칠 수 있다(대략 4.3~4.4 — **추정, 재지 않았다**). 1-D1 이 계산해 결정 문서에 적는다. **기존 값은 고치지 않는다**(인접 코드 개선 금지) — 못 미치면 사실만 적고 사용자 확인에 올린다(U10). 사용자 정의 테마는 이 기준을 그대로 지킨다(기존 기본보다 엄격할 수 있다).
- 포커스 링(`--ring`)·`dark` 의 `border` 불투명도 등 이 어휘 밖의 대비는 이 단계에서 검사하지 않는다(1-C3 가 `--ring` 이 흰 바탕에서 3:1 에 못 미침을 이미 적었다).
- **프런트 시험**: 대비 계산을 시험이 독립으로 구현해(서버 코드를 import 하지 않는다) E2E 에서 **색이 있는 사용자 정의 테마**의 `body` 의 `color`·`background-color` 비율이 기준 이상임을 단언한다(규칙이 걸리는 대상이 그것이다). **내장 둘의 비율은 단언하지 않고 기록만 한다**(아래 추정 — 단언을 약화하는 구조를 만들지 않는다). Chromium 은 oklch 색을 `oklch(…)` 문자열로 돌려줄 수 있어 시험은 캔버스 2D 로 sRGB 를 읽는 도우미(`toRgb`)를 쓴다(17절 13). `axe` 를 들이지 않는다(결정 17).
- 미리보기 상자·목록의 모든 단추·입력은 이름이 있다. 새 화면의 h2 에 초점(`useFocusOnMount`).

## 10. 완료 기준(검증 가능한 문장, PR 별)

**1-D1**
1. 테마 설정이 없는 설치의 `GET /api/site` 의 `theme` 은 `{key:"default", base:"light", colors:null, font:"sans", density:"normal", radius:"medium", layout:{header:"bar", menu:"inline"}}` 이고, 공개 `/` 의 `<html>` 에 `style` 속성이 없고 `dark` 클래스가 없다(기본 모양 불변).
2. `POST /api/admin/themes/active {key:"dark"}`(operator) 뒤 **재시작·재빌드 없이** 비로그인 `/` 의 `<html>` 에 `dark` 클래스가 있고 `body` 의 `background-color` 계산 값이 어둡다(E2E).
3. DB 에 넣은 사용자 정의 테마를 켜면 `getComputedStyle(html).getPropertyValue('--primary')` 가 선언 값이고 `[data-density]`·`[data-radius]`·`[data-font]` 가 그 열거형이다. `/admin/*` 에서는 이 값들이 **없다**(속성·`style`·`dark` 모두), 공개로 돌아오면 다시 있다.
4. `GET /api/site` 는 익명·operator·admin 쿠키에서 본문이 바이트까지 같고 `Cache-Control` 에 `no-store` 가 있으며 질의는 사용자 정의일 때 2·내장일 때 1 이다(행 수와 무관).
5. 깨진 선언 네 종(모르는 키·`#fff;}…`·대비 4.49·`requires` 가 코어보다 높음)과 `format: 2` 를 DB 에 직접 넣어 켜도 `/api/site` 는 200 이고 `theme.key` 는 `default` 이며 로그 줄이 늘지 않는다. A-202 목록 API 의 그 행은 `state` 가 `invalid`·`requires` 이고 `effective_key` 는 `default`.
6. `themes.json` 의 거부 벡터 전부를 서버 검증기가 거부하고(경로별 오류), 프런트 `applyTheme` 이 받아들인 값은 허용 벡터뿐이다. 허용 벡터는 둘 다 통과한다(짝 시험).
7. **CSP**: 모든 E2E 가 받지 않은 CSP 위반 0건이다. 탐침이 (a) 적용이 계산 값에 반영되고 위반 0, (b) `setAttribute('style', …)` 변이가 `style-src-attr` 위반 1건 이상으로 Red 임을 본다.
8. `html-sinks` 가 `applyTheme.ts` 밖의 `setProperty` 등을 실패시킨다(고정 입력 셋 Red→Green).
9. `/api/site` 를 붙잡아 둔 동안 `<html data-theme-pending>` 이 있고 본문 h1 이 DOM 에 있으며 초점이 h1 이다. 응답이 오면(또는 2 초 뒤) 표지가 없다.
10. 빌드에 「larger than 500 kB」 0줄. 공개 chunk kB·`AdminGate` kB 를 기록한다.

**1-D2**
11. `V9` 뒤 기존 페이지는 `template = 'default'` 이고, 공개 `/api/pages/{slug}` 에 `template` 이 있다. 허용 밖의 값은 작성·수정 422 `errors.template`, DB 에 직접 넣은 허용 밖 값은 공개에서 `default`.
12. 발행된 페이지의 `template` 만 바꾸는 수정은 `page.publish` 가 없으면 403 이고 있으면 204(1-C1 결정 ①과 같다).
13. `layout.header=centered`·`layout.menu=stacked` 인 테마에서 공개 머리글·바닥글이 그 모양이고(E2E 로 요소 위치·클래스), 폭 320 px 에서 가로 스크롤이 없다. 중첩 메뉴 `ul` 에 클래스가 있다(M-8).
14. 공개 트리 안 부품이 던지면(시험용 던지는 자식) 고정 문구 화면이 뜨고 `<html>` 의 테마 적용이 되돌려져 있으며(`data-*`·`style` 없음), 주소를 옮기면 다시 그려진다.
15. `PageEditPage` 의 「페이지 모양」 선택이 저장되어 `PageView` 의 `main` 클래스가 바뀐다(`default` 값은 변경 전과 같은 클래스).

**1-D3**
16. `AdminGate-*.js` 는 500 kB 미만이고(빌드 경고 0줄) 편집기 chunk 는 페이지 편집 화면에서만 받는다(공개·`/admin/themes` 에서 `ProseMirror` 표지 없음). 1-C2 E2E 가 그대로 통과한다.
17. `theme.upload` 를 가진 admin 이 재인증 뒤 올린 선언이 사용자 정의 테마로 저장되고(정규화), 허용 밖 값은 422 `errors{경로}` 이며 DB·작업 로그가 그대로다. 같은 키가 활성이면 409, 내장 키 409, 새 키 21번째 422(**20개에서 이미 있는 키를 덮어쓰는 것은 허용**), 활성 교체·삭제·업로드를 동시에 보내도 없는 키가 활성이 되거나 활성 테마가 덮어써지지 않는다(잠금), operator·editor 는 403(CSRF 없으면 403, 익명 401).
18. 업로드·활성 교체·삭제는 작업 로그에 동작마다 한 줄(값 없음)이고 A-601 이름표가 한국어로 보인다.
19. `/admin/themes` 의 목록·켜기·미리보기·올리기·지우기가 E2E 로 흐른다. 미리보기는 서버에 `PUT`·`POST` 를 보내지 않고(요청 감시) 공개 화면을 바꾸지 않는다. 이름의 태그는 글자로 보인다.
20. 올린 테마를 켜면 비로그인 방문자 화면이 바뀐다(E2E 전체 흐름). `mise run test`·`mise run e2e` 통과.

## 11. 시험 계획

| 층 | 무엇을 |
|---|---|
| 백엔드 단위(`ThemeSpecTest`) | `themes.json` 의 허용·거부 벡터, 경로별 오류, 묶음 규칙, 정규화(대문자→소문자), `format`·`requires`(숫자 비교, 형식 오류, 개발 빌드), 대비 경계(4.49/4.5, 3.0 경계), 열거형 전부, 모르는 키(`screens`·`logo`·`css`), 길이 상한. **변이**: 정규식 한 줄·대비 임계·묶음 규칙을 하나씩 깨 시험이 무는지 |
| 백엔드 통합(Testcontainers) | `SiteApiTest` — 기본·내장 `dark`·사용자 정의·깨진 선언 5종 대체·`no-store`·바이트 일치(익명·operator·admin)·질의 수(`pg_stat_statements`). `ThemesApiTest` — 목록·활성·권한 표(익명 401·CSRF 없음 403·editor 403·operator 허용)·`state` 열·로그 한 줄/값 없음·같은 값 재교체는 기록 없음. 1-D2 `PagesApiTest` 확장(template). 1-D3 업로드·삭제·409·상한·재인증(`ReauthTargetsTest` 두 표)·동시(활성 교체 vs 삭제). `MigrationTest` V8·V9·V10. `OpenApiFileTest`·`MeTest`·`RolesApiTest`·`SystemApiTest` 숫자 |
| 프런트 단위(Vitest) | `applyTheme.test`(벡터 짝·모르는 값 기본·`style` 속성 없음·정리 후 흔적 없음·`<html>` 과 상자 두 대상), `PublicShell.test`(적용·정리·FOUC 표지·기존 두 시험 불변), `SiteHeader`/`SiteFooter` 변형 클래스, `PublicErrorBoundary.test`, `PageView.test`(template 클래스, 허용 밖 → default), `PageEditPage.test`, `ThemesPage.test`(목록·상태 문구·켜기·올리기 422 경로 표시·재인증·이름 글자), `AdminLayout.test`(메뉴 「테마」·`can['theme.view']`), `adminCache.test`(키 `["admin", …]`) |
| E2E(Playwright, 빌드 + CSP) | 탐침(`csp-style.spec`), `theme.spec`(1-D1: 내장·사용자 정의 전환·관리자 화면 불적용·방문자 동일·깨진 값 대체·주입 벡터 DB→화면 기본·대비 독립 계산·CSP 0), `layout.spec`(1-D2: 변형·320 px·경계·페이지 모양), `themes.spec`(1-D3: 올리기→미리보기→켜기→방문자). 모든 E2E 가 `guard`(CSP 위반·대화상자 0) |
| 셸 | `html-sinks.test.sh` 고정 입력 셋(8.3). `check-public.test.sh`·나머지 그대로 |
| 공개 | `bash scripts/check-public.sh` exit 0, 시험·E2E 값은 누가 봐도 가짜(`*.example`, `ocean`, `#0b5cad`) |

변이 확인(옳은 이유로 Red): 서버 거부 정규식 줄 제거, 내보낼 때 재검증 제거(깨진 선언이 그대로 나감), `applyTheme` 의 정규식 거르기 제거(주입 벡터가 속성에 들어감), `setAttribute('style')` 사용, 정리 함수 제거(관리자 화면에 테마가 남음), 대비 임계 하향, 템플릿 변경의 `page.publish` 검사 제거.

## 12. 원문과 달라지는 곳 — FR·화면 대조

| 원문 | 1-D | 이유 |
|---|---|---|
| FR-301 기본 테마가 바이너리에 내장 | 내장 `default`·`dark` 는 코드 상수(jar 에 내장). **재설계**(템플릿이 아니라 선언) | D-1 영향표(바뀜) |
| FR-302 디스크 테마가 내장을 오버라이드(같은 이름이면 디스크가 쓰임) | 사용자 정의 테마는 **내장 키를 덮어쓰지 못한다**(409). 내장과 같은 키가 없다 | 내장 둘의 키를 사용자가 가져가면 「`default` 로 대체」의 의미가 흔들린다. 16절 U7 |
| FR-303 교체에 재컴파일·재시작 불필요 | **유지** — `settings.theme.active` 한 행을 바꾸면 다음 요청부터 | 완료 기준 2 |
| FR-304 함수맵 | 없다(D-1 영향표로 승인) | – |
| FR-305 테마에 비즈니스 로직을 넣을 수 없다 | **유지** — 선언은 닫힌 어휘 데이터다. 코드·템플릿·URL·CSS 문자열 없음 | 8절 |
| FR-306 개발 모드 템플릿 캐시 끔 | 해당 없음(템플릿 없음). 서버는 요청마다 읽고 캐시가 없다 | 같은 결과 |
| FR-307 테마 zip 업로드(Zip Slip) | **JSON 선언 한 파일**. 압축 해제가 없어 Zip Slip·zip bomb·심볼릭 링크가 없다. 재인증·`theme.upload`(admin 만)는 유지 | D-1(가)·부록 B 「업로드는 설정·자산만」. 16절 U3 |
| FR-308 요구 템플릿 목록 문서화·폴백 | 요구 어휘 = 3절 표(문서). **없는 칸은 `base` 의 내장 값으로 폴백**, 모르는 값은 기본으로 | 폴백 정신 유지 |
| FR-309 테마 정적 자산(CSS·JS·이미지) 서빙(영향표 「유지」) | **없다** — 테마가 CSS·JS·이미지 파일을 들고 오지 않는다(이미지는 미디어 저장소 1-C3 몫). 「테마 밖 파일 접근」 문제가 사라진다 | D-1 이 JS 실행 테마를 금했다. 「유지」를 좁히는 것이라 **16절 U13** |
| FR-310 로고·파비콘 | **뺀다**(후속) | 원문도 Phase 6. 16절 U2 |
| FR-311 `admin.json` 화면 선언 | **뺀다**(후속). 선언 v1 은 `screens` 를 거부한다 | 소비자 없음. 16절 U1 |
| FR-312 템플릿 실패 → 500 + 내장 오류 화면 | 값이 깨지면 **기본 테마로 대체(200)**, 렌더가 던지면 **오류 경계 고정 화면**(1-D2) | 서버가 템플릿을 그리지 않는다. 원문의 「반쪽 페이지가 나가지 않는다」를 지킨다 |
| FR-313 부팅 때 `requires` 검사, 높으면 내장 테마로 | **내보낼 때**(요청마다 같은 검사, 부팅 시점 판정은 없다 — 캐시가 없어 같은 결과) 기본 테마로 대체, A-202 가 「선택됨」·경고를 보인다. A-602 에 경고를 더하지 않는다 | 서버에 테마 파일 로더가 없다. 16절 U7 |
| FR-404 페이지별 템플릿(「테마가 제공하는 템플릿 중 선택」) | **코어가 만든 페이지 모양 셋 중 선택**(테마가 모양을 들고 오지 않는다) | 16절 U6. 결정 11 |
| A-202 목록·활성(`theme.view`·`theme.activate`, `base.html` 존재 검사) | 목록·켜기·상태. `base.html` 검사 대신 **선언 검증기가 필수 파일의 자리를 한다** | – |
| A-203 업로드(zip, 4중 검증, 활성 409) | JSON 한 파일. 검증기가 4중 검증의 자리. 활성 409·내장 409 유지, 삭제 추가(DB 행은 서버 셸로 지울 수 없다) | – |
| A-212 테마 화면 | **뺀다** | U1 |
| D40 「동명 테마 재업로드 — 활성이면 409」 | 유지(원자적 UPSERT 라 반쯤 있는 테마 문제는 없지만 권한 분리를 위해 유지) | 같은 이유 |
| D15 시드: `theme.view`·`theme.activate` = operator, `theme.upload` = 없음(admin 만), `theme.edit_content` = operator | `theme.edit_content` 는 시드하지 않는다(A-212 가 없다). 나머지 그대로 | – |

## 13. D86 대조 — 1-D 에 닿는 행

원본 표는 `~/projects/emirue/ondolith/docs/86-security-performance-checklist.md`(읽기 전용), 이 저장소의 지금 판은 `docs/decisions.md` 「D86 대조」 절들이다. 닿는 행만 적는다(해당 없음도 적는다).

| D86 | 1-D 에서 |
|---|---|
| **1.12 프록시 뒤 IP** | **미해결 그대로 — Phase 4 배포 전 필수.** 새 `theme.*` 작업 로그의 `ip` 도 같은 한계다 |
| 1.13 재인증 15분, 위험 작업(테마 업로드 포함) | **업로드 = 재인증 대상**(5.2). `ReauthTargetsTest` `TARGETS` 에 한 줄. 활성·삭제는 일상 편집 쪽(D15:544) |
| 2.1 모든 처리기가 권한 표시, 기동 점검 | 새 처리기 모두 `@AdminPermission`(관리)·`@PublicApi`(`/api/site` 는 이미). 쓰지 않는 권한 WARN 이 없도록 권한은 처리기와 같은 PR 에 심는다(V8↔1-D1, V10↔1-D3) |
| 2.5 대량 할당 | 업로드는 `JsonNode` 를 직접 검증해 모르는 키를 거부한다(`@RequestBody` 레코드의 무시를 쓰지 않는다). 활성 교체는 `{key}` 하나 |
| 2.7 `{id}` 는 uuid 만 | 해당 없음(테마 키는 형식 열거형 `^[a-z][a-z0-9-]{0,31}$`, 경로의 `{key}` 도 같은 정규식을 먼저 건다 — 맞지 않으면 DB 에 가지 않고 404) |
| 2.8 관리자 60/분 | 그대로(`/api/admin/**`) |
| 3.1 CSRF | 새 POST 모두 CSRF 필요(시험: 헤더 없음 403) |
| 3.3~3.5 이스케이프 우회 지점 | `html/template` 은 없다. **SPA 의 대응 행**: `dangerouslySetInnerHTML` 1회 그대로, `href={` 1회 그대로, 신규 **`setProperty` 1회(`applyTheme.ts`)**·`setAttribute(`·`cssText`·`adoptedStyleSheets`·`style=`·`createElement(` 0회(html-sinks 로 강제, 8.3) |
| 3.7·3.8 보안 헤더·CSP | CSP 를 넓히지 않는다. 모든 E2E 가 위반 0. 탐침이 `style-src-attr` 이 실제로 걸림을 본다 |
| 3.10 오류가 내부를 말하지 않는다 | 422·404·409 문구는 코드 상수. 선언 오류는 경로 + 고정 문구 |
| 4.1 SQL 바인딩 | `settings`·`themes` 질의 모두 상수 문자열 + `JdbcClient.param`. `jsonb` 는 정규화한 문자열을 `?::jsonb` 로 |
| 4.4 테마 zip(`os.Root`·경로 거부·상한) | **해당 없음** — zip 이 없다(JSON 선언 한 파일, U3). 대신 닫힌 어휘 + 1 MiB 본문 + 4096 B + 20개 상한이 같은 자리를 한다 |
| 4.8 본문 상한(테마 24 MiB) | 전 요청 1 MiB 필터 그대로, 업로드 예외 없음 |
| 4.9 테마 파일 경계·해시 | **해당 없음** — 파일이 없다 |
| 5.x 결제·커머스 | 해당 없음 |
| 7.1 요청당 고정 질의 수 | `/api/site` 내장 1·사용자 정의 2(**지금보다 1 줄어든다**). 관리 목록 1(내장은 코드, 행은 한 질의, 정의는 안 읽고 `state` 만 계산하려면 정의를 읽어야 하므로 **정의를 같이 읽는다** — 20개 × ≤4 kB 상한) |
| 7.2 `/static/` 이 세션·권한 조회를 타지 않는다 | 해당 없음(정적 자산은 S3) |
| 8.x 캐시 | 사용자 답 Q22 — 캐시 없음 그대로 |

## 14. 위험(남는 것)

- **CSSOM 추정이 틀릴 수 있다** — 탐침이 첫 Task 다. 틀리면 멈추고 결정 7 의 대안으로 이 스펙을 고친다.
- **FOUC 의 흰 문서 구간**(6.4)은 이 단계에서 없애지 못한다. 어두운 테마의 방문자에게 보일 수 있다(추정).
- **`@theme inline` 이 `--spacing`·`--radius` 를 런타임에 따라가게 하는지**는 설치된 소스를 읽고 추정했다. 17절 시험이 계산 값으로 확인한다. 안 따라가면 그 토큰만 효과가 없다(색은 영향 없음).
- **내장 `default` 가 대비 기준을 못 넘을 수 있다**(9절 추정). 사용자 정의 테마가 기본보다 엄격해진다.
- **미리보기 상자가 실제 화면과 어긋날 수 있다**(같은 표시 부품을 쓰지만 페이지 본문·`UserMenu` 는 가짜).
- **jar 와 프런트가 따로 배포된다**(D-3) — 열거형이 두 벌이다(서버 검증, 프런트 표). 한쪽만 올라간 순간 모르는 값을 받으면 프런트가 기본으로 그린다(시험). 같은 고정 입력 파일을 양쪽이 읽는다.
- **렌더 버그 하나로 공개 화면 전체가 빈다는 위험은 경계(1-D2)가 줄인다** — 경계 밖(`App`·`Running` 자체)에서 던지면 그대로다.
- **`/api/site` 가 모든 공개 요청에 실린다**: 약 0.7 kB 최악(계산). 캐시 없음.
- 이 단계에서도 **1.12(프록시 뒤 IP)는 미해결**이다 — Phase 4 배포 전 필수.
- 비개발자 운영자는 내장 둘과 JSON 업로드 밖의 길이 없다(U8).

## 15. 결정 — 선택지·고른 것·고르지 않은 것의 비용

각 결정에 「역할 에이전트 결정 — 사용자 확인 전」을 붙였다. 선택지는 순서와 무관하다(추천을 앞세우지 않는다). 승인된 결정·원문 완료 기준을 좁히는 것은 16절에 따로 모았다.

**결정 1. 범위 쪼개기** (역할 에이전트 결정 — 사용자 확인 전) — 선택지: (가) 한 PR, (나) 둘(토큰 / 나머지), (다) 셋(토큰 / 레이아웃·템플릿 / 관리 화면). **고른 것 (다)**. 이유: 0.2. 고르지 않은 것: (가) 보안 겹과 화면 겹을 한 번에 검토하고 되돌리기가 크다. (나) 둘째 PR 이 레이아웃·페이지 모양·두 관리 화면·재인증·`AdminGate` 대비를 모두 실어 1-C4 의 크기를 넘는다(추정). 비용(다): PR·검토 세 번, 앞 둘 끝에서 화면 없는 API 가 main 에 있다.

**결정 2. 테마 모델 — 내장 vs 사용자 정의 범위** (역할 에이전트 결정 — 사용자 확인 전) — 선택지: (가) 내장 둘 + `settings` 한 키에 색 덮어쓰기 JSON 하나, (나) 내장 둘 + 사용자 정의 여러 개(`themes` 표, 업로드), (다) 내장만, (라) 파일 시스템 `themes/` 폴더. **고른 것 (나)**, 내장 키는 사용자가 덮어쓰지 못하고(업로드 409) 사용자 정의 20개 상한(`ponytail:`). 이유: 원문 A-202·A-203 의 「목록에서 고르고 올린다」를 가장 작게 옮기고, 「테마 개발자」(D00)가 선언 파일을 올릴 수 있다. 내장은 행이 없다. 고르지 않은 것: (가) 테마를 이름으로 바꿔 끼우거나 여러 벌을 두지 못한다. (다) 테마 개발자가 쓸 입구가 없다. (라) 서버 셸 접근이 필요하고(비개발자 의도와 먼 길) 경로 검증·해시·캐시가 다시 생긴다(원문 4.9 의 부담). 비용(나): 새 표 하나, 20개 상한·삭제 API.

**결정 3. 토큰 종류와 값** (역할 에이전트 결정 — 사용자 확인 전) — 선택지: (가) 모든 shadcn 변수(30여 개)를 자유 색으로, (나) 핵심 색 일곱 + 글꼴·간격·모서리 열거형, (다) 팔레트 이름(열거형)만. **고른 것 (나)**. 색만 자유 형식 `#rrggbb`(일곱 한 벌), 글꼴 4·간격 3·모서리 4 열거형. 이유: 자유 문자열이 CSS 에 닿는 칸을 일곱 개로 줄이고(8절), 대비를 서버가 계산할 수 있다. 고르지 않은 것: (가) 검증할 칸이 많고 대비 짝이 폭발하며 어긋난 조합이 화면을 깬다. (다) 자유도가 D-1 의 「색 토큰」보다 낮다(안전은 가장 높다). 비용(나): 차트·사이드바·`destructive` 색은 바꾸지 못한다(`base` 값).

**결정 4. 값 검증 위치** (역할 에이전트 결정 — 사용자 확인 전) — 선택지: (가) 서버만, (나) 프런트만, (다) 서버(저장·내보낼 때) + 프런트(그릴 때). **고른 것 (다)**. 서버는 거부·대체, 프런트는 판 어긋남·응답 변조에도 CSS 에 닿는 값을 막는다. 고르지 않은 것: (가) jar·프런트 판 어긋남과 중간자에서 모르는 값이 그대로 속성에 쓰인다. (나) 서버 응답을 우회한 저장(DB 직접·API 직접)이 막히지 않는다. 비용: 정규식·열거형 표가 두 벌(고정 입력 파일을 같이 읽어 어긋남을 시험이 잡는다).

**결정 5. 저장 위치** (역할 에이전트 결정 — 사용자 확인 전) — 선택지: (가) `settings` 한 키에 JSON, (나) `settings.theme.active` + 새 표 `themes`, (다) 활성 선택까지 새 표(`theme_state`). **고른 것 (나)**. 이유: 활성 선택은 한 값이라 기존 키·같은 UPSERT 패턴으로 충분하고, 정의는 여러 개라 표가 맞다. 고르지 않은 것: (가) 여러 테마를 담기 어렵고 값 길이 제한이 없다. (다) 행 하나를 위한 표 하나다. 비용(나): 활성 키에 외래키가 없다(내장은 행이 없다) — 내보낼 때 대체가 그 몫을 한다.

**결정 6. 전달 방식** (역할 에이전트 결정 — 사용자 확인 전) — 선택지: (가) `/api/site` 확장, (나) 새 공개 `/api/theme`, (다) `<link rel=stylesheet href="/api/theme.css">`(서버가 CSS 를 생성), (라) 빌드 때 테마를 번들에 굽는다. **고른 것 (가)**. 이유: 공개 화면이 이미 `/api/site` 를 읽으므로 요청 수가 그대로이고(캐시 없음 Q22 아래 요청 하나가 하나 더 DB 를 읽지 않는다 — 오히려 질의가 1 줄어든다), 한 응답에 이름과 테마가 함께 와 첫 그리기를 한 번만 막으면 된다. 서버가 CSS 문자열을 만들지 않는다. 고르지 않은 것: (나) 요청·질의가 하나 늘고 두 응답이 서로 다른 시각에 도착해 번쩍임 방지(6.4)가 둘을 기다려야 한다. (다) 첫 그리기 전에 적용돼 **FOUC 에 가장 강하지만**(추정) D-1 의 「SPA 가 런타임에 적용」과 거리가 있고, 프런트 검증 겹이 없어지고, 서버가 CSS 를 쓰는 자리가 생기며, 미리보기용 별도 길이 필요하고, 설치 모드에서 그 요청이 404 다. (라) 재빌드가 필요해 D-1 을 위반한다. 비용(가): `/api/site` 가 커진다(약 0.7 kB 최악) — 관리자 설정 화면도 그 응답을 읽는다.

**결정 7. 적용 방식** (역할 에이전트 결정 — 사용자 확인 전) — 선택지: (가) 열거형은 `data-*` 속성 + `index.css` 규칙, 색만 `documentElement.style.setProperty`, (나) 색도 팔레트 이름 열거형(속성만), (다) `<style>` 요소에 서버가 만든 CSS 텍스트, (라) 생성한 스타일시트를 `adoptedStyleSheets` 로. **고른 것 (가)**. 이유: 자유 문자열이 닿는 곳이 `setProperty` 의 값 일곱 개로 줄고, 한 호출이 속성 하나에 갇힌다고 읽는다(추정), 대부분(글꼴·간격·모서리·레이아웃)은 CSS 에 문자열이 닿지 않는다. 고르지 않은 것: (나) 안전하지만 색 자유도가 없다 — **탐침이 (가)의 CSP 추정을 부정하면 이쪽으로 간다**. (다) CSP 는 이미 `style-src 'unsafe-inline'` 라 막지 않으며, `;}` 탈출 자리가 생기고 html-sinks 의 문자열 싱크 규칙과 부딪힌다. (라) 지원·CSP 동작을 이 작업에서 확인하지 못했다. 비용(가): 탐침이 필요하고 `setProperty` 가 한 파일에 갇혀야 한다(html-sinks).

**결정 8. 적용 범위** (역할 에이전트 결정 — 사용자 확인 전) — 선택지: (가) 공개 화면만(`PublicShell` 이 마운트된 동안 `<html>`), (나) 모든 화면, (다) 공개 셸 안의 감싸는 `<div>` 에만. **고른 것 (가)**. 이유: 6.3. 고르지 않은 것: (나) 읽을 수 없는 선언이 복구 화면까지 깬다. (다) Radix 포털이 `<body>` 로 나가 토큰을 못 받고 바깥 여백이 기본색이다. 비용(가): 관리 화면에서는 사이트 색을 못 본다(미리보기로 메움).

**결정 9. FOUC** (역할 에이전트 결정 — 사용자 확인 전) — 선택지: (가) 받아들인다(기본 모양으로 그렸다 바꾼다), (나) `<html data-theme-pending>` + `opacity: 0` 으로 `/api/site` 가 끝날 때까지(상한 2 초) 가린다, (다) 첫 그리기를 막는다(shell 을 그리지 않는다), (라) 첫 그리기 전에 적용되는 별도 수단 — `localStorage` 에 마지막 테마를 두거나 서버가 만든 `/api/theme.css` 를 `<link>` 로 건다(결정 6 의 (다)와 같은 길). **고른 것 (나)**. 이유: 내용의 번쩍임을 없애고 기존 시험·초점을 건드리지 않는다. 고르지 않은 것: (가) 번쩍임이 그대로. (다) 기존 시험(`사이트_정보를_기다리는_동안에도_바닥글에_p_가_없다` 등)이 바뀌고 초점이 늦다. (라) `localStorage` 는 클라이언트 캐시라 Q22 의 뜻과 부딪힐 수 있고 html-sinks 가 금지하는 이름이다, `theme.css` 는 결정 6 의 (다)와 같은 비용 → 쓰려면 사용자 확인(U4). 비용(나): JS 가 뜨기 전 빈 문서의 기본색 구간은 남는다(6.4), 응답이 2 초를 넘게 걸리면 늦게 바뀐다.

**결정 10. 레이아웃 변형 몇 종** (역할 에이전트 결정 — 사용자 확인 전) — 선택지: (가) 변형 없이 토큰만, (나) 축 둘(`header` 2값·`menu` 2값, 조합 가능), (다) 이름 붙은 변형 여러 개(`classic`·`modern`…), (라) 축 넷 이상(폭·바닥글 포함). **고른 것 (나)**. 이유: 1-C4 가 넘긴 질문(M-8 중첩 모양·바닥글·머리글 모양)에 직접 답하는 가장 작은 집합이고, 같은 DOM 에 클래스만 바꿔(컴포넌트 교체 없음) 마운트·초점 문제가 없다. 폭은 페이지 템플릿이 맡는다. 고르지 않은 것: (가) D-1 의 「레이아웃 변형 선택」을 비운다. (다) 이름마다 컴포넌트·시험이 는다. (라) 축마다 시험 조합이 곱으로 는다. 비용(나): 모양 선택이 좁다.

**결정 11. 페이지별 템플릿(FR-404)의 뜻과 선택 UI** (역할 에이전트 결정 — 사용자 확인 전) — 선택지: (가) 만들지 않는다, (나) 코어가 만든 페이지 모양 셋(`default`·`wide`·`centered`)을 페이지마다 고른다, (다) 테마가 모양 목록을 선언한다, (라) 모양 열거형을 CHECK 로 DB 에 박는다. **고른 것 (나)** + 칸 형식만 CHECK, 허용 목록은 코드(저장 422·내보낼 때 `default`). UI 는 `PageEditPage` 의 `<select>` 하나. 이유: Q15 가 1-D 로 넘겼고, 테마가 템플릿을 들고 올 수 없으니(D-1) 모양은 코어가 정한다. 모양이 늘 때마다 마이그레이션이 없다. 고르지 않은 것: (가) Q15 를 어긴다. (다) 소비자·검증 폭이 는다(선언 어휘를 키운다). (라) 모양이 늘 때마다 마이그레이션이다. 비용(나): 원문 완료 기준 「테마가 제공하는 템플릿 중 선택」과 다르다(U6).

**결정 12. `admin.json`·A-212** (역할 에이전트 결정 — 사용자 확인 전) — 선택지: (가) 1-D 에서 원문 D41 전부(설정형·모음형·칸 6종·화면 스코프 권한), (나) 선언 어휘에 `settings` 만 두고 코어 레이아웃이 아는 칸(예: 홈 배너)을 소비, (다) 뺀다(선언 v1 이 `screens` 를 거부하고 소비자가 생길 때 더한다). **고른 것 (다)**. 이유: 원문에서 `.Theme.<키>` 의 소비자는 테마의 **템플릿**인데 D-1 은 업로드한 템플릿을 금한다 — 코어 쪽 소비자는 아직 없다(소비자 없는 입력 화면은 만들지 않는다, 요청받은 것만). (가) 는 새 RBAC 차원(`role_permissions.theme_screen`)·JSONB 두 표·칸 6종 사진 업로드를 한 PR 군에 싣는다. 고르지 않은 것: (가) 크고 보안 표면이 넓은데 읽는 곳이 없다. (나) 코어 소비자(홈 배너)를 먼저 설계해야 하고 요청서에 없는 화면이다. 비용(다): 요청서 3.3 의 의도 하나(「테마가 선언하는 관리자 화면과 그 값」)가 비고, FR-311 「유지」 표시가 후속으로 밀린다 → **U1**.

**결정 13. 오류 시 대체(FR-312)와 오류 경계** (역할 에이전트 결정 — 사용자 확인 전) — 선택지: (가) 서버 검증만, (나) 서버 대체 + 프런트 열거형 기본값 + 오류 경계 하나, (다) 경계를 `Running` 전체에. **고른 것 (나)**: 공개 라우트 묶음에 클래스 컴포넌트 경계(고정 문구, 테마 되돌림, `location.key` 로 재시도). `App.tsx` `ponytail:` 조건 처분. 고르지 않은 것: (가) 렌더 버그 하나로 공개 화면이 빈다. (다) 관리·설치 쪽 lazy 대체 화면과 겹친다. 비용(나): 경계 밖에서 던지면 그대로.

**결정 14. 버전 호환(FR-313)** (역할 에이전트 결정 — 사용자 확인 전) — 선택지: (가) `requires` 만, (나) `format` 정수 + `requires`(숫자 비교) + 프런트의 열거형 기본값, (다) 비교하지 않는다. **고른 것 (나)**. 이유: jar·프런트가 따로 배포되고 jar 롤백 뒤 DB 에 더 새 값이 남을 수 있다 — 모르는 `format`·`requires` 가 높음은 기본 테마로, 개발 빌드(`dev`)는 비교를 건너뛰고 A-202 가 경고한다. 고르지 않은 것: (가) 모르는 열거형을 서버가 걸러도 프런트 판이 어긋나면 막지 못한다. (다) 거부할 이유가 사라지지만 원문 FR-313 의 의도(코어가 낮으면 내장으로)를 버린다. 비용: 비교 함수 하나(요청마다 문자열 세 마디 비교).

**결정 15. 화면 범위·권한·재인증·`AdminGate`** (역할 에이전트 결정 — 사용자 확인 전) — 선택지: (가) A-202·A-203 을 별도 화면 둘, (나) 한 화면 `/admin/themes` 에 섹션 둘, (다) 업로드 없이 목록만. **고른 것 (나)**. 권한 `theme.view`·`theme.activate`(operator)·`theme.upload`(admin 만), 업로드는 재인증, 활성·삭제는 재인증 없음. `RichEditor` 를 1-D3 첫 Task 에서 둘째 경계로 뗀다(그 후에 `ThemesPage`). 이유: 한 화면이 짧고 `AdminGate` 에 더하는 크기가 작다(그래도 5.63 kB 를 넘길 가능성이 높다 — `MenusPage` 가 +6.14 kB 였다). 고르지 않은 것: (가) 화면·메뉴·시험이 는다. (다) 개발자가 선언을 올릴 입구가 없다(결정 2 의 이유). 비용: 권한이 둘 섞인 한 화면이라 섹션 숨김 로직이 있다.

**결정 16. 미리보기** (역할 에이전트 결정 — 사용자 확인 전) — 선택지: (가) 클라이언트 상자에 선언을 적용(서버 상태 없음), (나) 관리자 세션에서만 `?preview=<key>` 로 공개 화면에 적용, (다) 없음. **고른 것 (가)**. 이유: 공개 응답이 세션에 따라 달라지지 않는 불변식(T6)을 지키고 서버 상태·요청이 없다. 고르지 않은 것: (나) 공개 경로에 세션 분기가 생겨 캐시·바이트 일치 시험이 깨진다. (다) 올린 테마가 어떻게 보일지 켜 봐야 안다(활성 교체가 즉시 모든 방문자에게 보인다). 비용(가): 실제 화면의 축소 복제라 어긋날 수 있다.

**결정 17. 접근성 검사 방식** (역할 에이전트 결정 — 사용자 확인 전) — 선택지: (가) 서버 대비 계산 + 시험이 독립 구현으로 계산 값 단언, (나) `@axe-core/playwright` 를 들인다, (다) 검사 없음. **고른 것 (가)**. 이유: 위반 조건이 정의된 닫힌 어휘(색 일곱)라 계산이 곧 검사이고 새 의존성이 필요 없다. 고르지 않은 것: (나) 새 의존성(판·OSV·유지 확인)이고 이 어휘 밖(포커스 링 등)의 기존 위반도 잡아 범위를 넓힌다. (다) 읽을 수 없는 테마가 저장된다. 비용(가): 어휘 밖 대비(`--ring` 등)는 보지 않는다.

**결정 18. 새 의존성** (역할 에이전트 결정 — 사용자 확인 전) — 선택지: (가) 없음(경계는 클래스 컴포넌트, 대비는 공식 한 줄, 적용기·검증기는 직접), (나) 오류 경계·색 계산·접근성 검사 라이브러리 각각. **고른 것 (가)**. 이유: 각 기능이 수십 줄이고 판·OSV·유지 확인 Task 가 늘어난다(저장소 원칙: 꼭 필요할 때만). 고르지 않은 것 (나): 대비·경계에 라이브러리 판이 하나씩 늘고 공개 chunk 가 커진다(추정). 비용 (가): 대비 공식·경계를 우리가 유지한다.

## 16. 사용자 확인 필요 — 승인된 결정·원문 완료 기준을 좁히거나 바꾸는 것

뒤집지 않고 **보류하고 임시 기본값**을 적었다. 사용자 답이 다르면 해당 절만 바뀐다.

| # | 무엇이 승인·원문과 어떻게 다른가 | 임시 기본값(지금 이 스펙이 하는 것) |
|---|---|---|
| **U1** | D-1 은 「`admin.json` 같은 선언」을 유지하고 요청서 3.3 은 「테마가 선언하는 관리자 화면과 그 값」을 의도로 둔다. 이 스펙은 **A-212·FR-311 을 1-D 에서 만들지 않는다**(소비자 없음, 결정 12). 영향표의 「311 유지」를 미룬다 | 만들지 않는다. 선언 v1 은 `screens` 를 거부한다. 소비자(코어가 아는 슬롯)가 정해지면 `format: 2` 로 더한다 |
| **U2** | FR-310 로고·파비콘(선택, 영향표 「유지」)을 1-D 에서 만들지 않는다 | 만들지 않는다. 미디어 id 를 `logo` 로 받는 후속 |
| **U3** | FR-307(「zip 업로드」, 영향표 「바뀜」)을 **JSON 선언 한 파일**로 바꾼다. 요청서의 「압축 해제 경로 검증(Zip Slip)」 조건은 압축이 없어 소멸한다 | JSON 한 파일(재인증·admin 만 유지). zip 이 필요한 테마 자산(CSS·이미지)은 D-1 이 허용하지 않는다 |
| **U4** | **FOUC**: JS 가 뜨기 전 빈 문서가 기본(흰색)이라 어두운 테마에서 번쩍일 수 있다. 막으려면 서버가 첫 응답에 테마를 싣거나(D-2 와 함께 Phase 4) `<link rel=stylesheet href="/api/theme.css">`(결정 6 (다))·`localStorage`(Q22 의 뜻과 부딪힐 수 있음)가 필요하다 | 받아들인다. 내용 번쩍임만 가린다(결정 9). Phase 4 에서 다시 본다 |
| **U5** | 테마를 **공개 화면에만** 적용한다. 원문 A-202 는 「모든 공개 화면의 렌더링을 결정한다」이고 관리자 배색은 따로다(D19:1890) — 뒤집지는 않는다. 다만 사용자가 「관리자도」를 원했는지 확인 | 공개만(결정 8) |
| **U6** | FR-404 완료 기준 「테마가 제공하는 템플릿 중 선택」이 「코어가 제공하는 페이지 모양 셋 중 선택」으로 바뀐다 | `default`·`wide`·`centered`. 모양을 더 원하면 목록과 시험 표를 함께 넓힌다 |
| **U7** | FR-302(디스크 테마가 같은 이름이면 내장을 덮어씀)를 쓰지 않는다 — 내장 키는 덮어쓸 수 없다(409). FR-313 을 **부팅이 아니라 내보낼 때** 검사한다(A-602 경고 없음) | 위와 같다 |
| **U8** | 요청서 3.3 의 「비개발자가 재빌드 없이 사이트 모양을 바꾼다」는 **내장 둘 중 고르기**와 **JSON 선언 파일 올리기**로만 충족된다(색 고르는 폼 없음). D-1 은 주 사용자가 개발자일 가능성이 높다고 적었다 | 폼 없음. 필요해지면 `ThemesPage` 에 선언 편집 폼을 더한다 |
| **U9** | 공개 머리글의 중첩 메뉴 모양(1-C4 M-8 이 사용자 확인 목록에 올리라고 함) | `menu` 두 모양 + 점 없음·들여쓰기(6.5) |
| **U10** | 대비 기준(본문 4.5:1·단추 경계 3:1)과, 내장 `default` 가 그 기준을 못 넘을 수 있다는 **추정**(9절). 못 넘으면 사용자 정의 테마가 기본보다 엄격하다 | 기준 그대로. 기본 값은 고치지 않고 사실만 결정 문서에 적는다 |
| **U11** | 정책값(원문에 없음): 사용자 정의 테마 20개 상한, FOUC 가림 상한 2 초, 이름·저자 50자, `colors` 일곱 한 벌 | 코드 상수 + `ponytail:` |
| **U12** | 업로드를 재인증 대상으로 둔다(원문은 코드 업로드라 대상). 데이터뿐인 선언에 재인증이 과한지 | 유지(원문 값). 완화는 `TARGETS`→`NOT_TARGETS` 한 줄 |
| **U13** | **FR-309(테마 정적 자산 서빙)** 는 D-1 영향표가 「유지」인데 이 스펙은 테마가 들고 오는 자산을 아예 두지 않는다(선언은 데이터뿐, 이미지는 후속 FR-310 이 미디어 id 로) | 자산 없음. 테마 자산이 필요하면 FR-310 과 함께 미디어 저장소 경로로 |

## 17. 구현 때 확인할 것

1. **CSSOM 탐침**(1-D1 첫 Task): `documentElement.style.setProperty('--x', …)` 적용·위반 0, `setAttribute('style', …)` 위반 1건 이상. 틀리면 멈춰 보고(결정 7 대안).
   - **확인(Task 1, `e2e/csp-style.spec.ts`)**: 빌드 CSP 아래 Chromium 에서 `setProperty('--probe','#123456')` 는 계산 값에 반영되고 위반 0, `setAttribute('style','color:red')` 는 `style-src-attr` 위반 1건 이상이며 색이 적용되지 않는다. 추정이 맞았다.
2. `setProperty('--primary', 값)` 에 `;}`·`url(` 같은 값을 넣었을 때 **값이 한 선언으로 파싱되어 거부·무시되는지**(Chromium 에서 계산 값 단언). 프런트 정규식이 먼저 막으므로 방어는 이중이다.
   - **확인(Task 1)**: `#123456;}body{display:none` 은 거부돼 계산 값이 빈 문자열이고 `body` 는 `block` 그대로, `url(//evil.example/a)` 는 사용자 정의 속성 값으로 그대로 남지만(요청 없음 — 쓰는 속성이 없다) 그 값이 쓰이는 곳은 정규식이 막아야 한다.
3. `--spacing`·`--radius`·`--color-*` 가 **런타임 덮어쓰기에 실제로 따라가는지**(`@theme inline` 이 값을 박는지) — 계산된 패딩·`border-radius`·`background-color` 로. 안 따라가면 `index.css` 의 해당 줄을 변수 경유로 바꾼다(그 줄만).
   - **확인(Task 8, `e2e/theme.spec.ts`)**: `/login` 단추의 `border-radius` 가 10px→16px, 좌측 패딩이 10px→8px, 배경이 `rgb(11, 92, 173)` 로 바뀐다. 런타임 덮어쓰기를 따라간다.
4. 내장 `default`·`dark` 의 대비 비율을 계산해 결정 문서에 적는다(9절 추정 확인).
   - **확인(Task 8, `e2e/theme.spec.ts`)**: 결정 문서 「내장 테마 대비 기록」. `default` 의 `muted-foreground`↔`muted` 가 4.35 로 4.5 미달(추정 4.3~4.4 이 맞음, U10).
5. Tailwind 가 `[data-density="compact"] { --spacing: … }` 를 우리 CSS 가 덮을 만큼 우선순위가 같은지(`@layer` 규칙: 우리 규칙이 레이어 밖이면 이긴다고 읽는다 — 추정).
   - **확인(Task 8, `e2e/theme.spec.ts`)**: `[data-density]` 규칙이 `:root` 뒤·레이어 밖에서 이겨 `--spacing` 이 `.2rem`→compact 값으로 바뀐다.
6. Playwright 가 `opacity: 0` 요소를 「보임」으로 보는지(6.4 의 시험 문장 전제) — 시험 안에서 계산 `opacity` 로 직접 단언한다.
   - **확인(Task 8, `e2e/theme.spec.ts`)**: `isVisible(h1)` 이 표지 동안 `true`(opacity 0 을 보임으로 본다). 시험은 계산 `opacity === "0"`·`toBeAttached`·`toHaveText` 로 단언한다.
7. 1-B2 재인증 부품의 재사용 인터페이스(코드 읽기). `ReauthTargetsTest` 두 표 갱신.
   - **확인(Task 19)**: 새 부품 없이 `useSave` + `ConfirmButton` 재사용. `ReauthTargetsTest` `TARGETS` 에 `POST /api/admin/themes`, `NOT_TARGETS` 에 활성·삭제.
8. `MigrationTest`·`RolesApiTest`·`MeTest`·`SystemApiTest`·`ReauthTargetsTest`·`OpenApiFileTest`·`AdminLayout.test`·`App.test`·E2E `admin.spec`·`users.spec` 의 숫자(권한 수·관리자 메뉴 수 일곱 → 여덟)가 이 PR 들에서 바뀐다 — 계획이 세지 않은 시험이 더 있을 수 있다(전체 시험에서 발견, 1-C4 전례).
   - **확인(Task 2·10·17·18)**: 계획이 센 열둘이 모두 바뀌었고(권한 16→18→19, 버전 목록 1~10, 메뉴 일곱→여덟) 계획 밖에서 `PagesApiTest`·`PageEditPage.test`·`PageView.test`·`PublicShell.test`·`SiteMenu.test`·`html-sinks.test.sh` 가 늘었다. 결정 문서 「스펙 17절 1~15 — 결과」.
9. `/api/site` 의 OpenAPI 스키마가 `theme.colors` 를 `nullable` 객체로 내는지(1-C4 의 `MenuNode.url` 전례). 생성 타입이 모든 칸 optional 이면 프런트가 없는 칸을 기본으로 읽는다.
   - **확인(Task 4)**: `oneOf` 후처리로 생성 타입이 `Colors | null`. 프런트는 없는 칸을 기본으로 읽는다.
10. `GET /api/admin/themes` 가 `state` 계산에 정의를 읽는 비용(≤ 21 행 × ≤ 4 kB).
   - **확인(Task 5)**: 정의를 한 질의로 읽는다. 비용은 **재지 않았다**(상한 계산뿐).
11. 판은 시작 전 `package.json`·`pom.xml` 과 같은지(새 의존성이 없는지).
   - **확인(Task 22)**: `git diff 61b231d..HEAD -- src/back/pom.xml src/front/package.json src/front/package-lock.json` 이 비어 있다.
12. Linux(CI) 실행은 지금 알 수 없다 — PR CI 가 첫 실행이다(1-C4 와 같다).
   - **결과**: 1-D1 #13·1-D2 #14 는 CI 네 작업 통과. 1-D3 는 PR CI 가 첫 실행이다(지금 미실행).
13. **내장 테마의 색은 oklch 라** Chromium 의 `getComputedStyle(...).backgroundColor` 가 `rgb()` 가 아니라 `oklch(…)` 문자열을 돌려줄 가능성이 크다(추정). 「`dark` 면 배경이 어둡다」 단언과 독립 대비 함수는 캔버스 2D(`fillStyle` 에 넣고 `getImageData` 로 sRGB 를 읽음)로 변환한 값을 쓴다. 되는지는 Task 8 에서 먼저 본다.
   - **확인(Task 8)**: 캔버스 2D 로 sRGB 로 바꿔 쓴다(`theme.spec`).
14. 마이그레이션 번호: 1-E 가 병행하면 V8·V9·V10 이 겹칠 수 있다 — 각 PR 시작에 `ls …/db/migration` 의 마지막 번호를 보고 이미 쓰였으면 번호를 다시 매긴다(스펙의 번호는 현재 main 기준).
   - **확인**: V8(1-D1)·V9(1-D2)·V10(1-D3) 그대로, 번호가 겹치지 않았다.
15. 기존 `e2e/stack.ts` 의 `offline()` 모의 `/api/site` 에는 `theme` 칸이 없다 — 프런트는 없는 `theme` 을 기본으로 읽어야 한다(`applyTheme(root, undefined)`, 시험으로 고정).
   - **확인(Task 6·7)**: `applyTheme.test` 「theme_가_undefined_이면_기본」, `PublicShell.test` 「theme_칸이_없는_응답도_기본으로_그린다」.

## 18. 측정

**측정은 Phase 1 이 끝난 뒤 한 번에 한다**(사용자 지시 2026-12-03). 1-D 어느 PR 도 메모리·부하 측정 Task 를 갖지 않는다. 공개 chunk·`AdminGate` 의 kB(빌드 출력)는 측정이 아니라 빌드 기록이다.
