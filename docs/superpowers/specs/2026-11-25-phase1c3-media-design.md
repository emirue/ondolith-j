# Phase 1-C3 설계 — 페이지 사진(A-310)

작성 2026-11-25. 사용자 답(`docs/decisions.md` 「Phase 1-C 사용자 결정」 — 사진은 주소를 아는 누구나 본다, Q22 공개 API 캐시 없음)과 역할 에이전트 결정(리치 텍스트 후속 결정 `.superpowers/phase1c/1c-decisions-richtext.md` 1절 1-C3 행·완료 기준, 3.2 Image, 4절 업로드, 7.2 조건부 질문 — **사용자 확인 전**)을 옮긴다. 두 결정이 다르면 사용자 답을 따른다(12절 표 첫 줄, 18절 1). 1-C1·1-C2 스펙과 「1-C2 최종 검토」 절의 넘어온 것(m-2 `alt`, m-6 의 사진 판정)을 이어받는다.
근거: 결정 원본(위 파일 1·3.2·4·7.2절, `1c-decisions.md` Q14·Q22), 요청서 `request-core.md` `:232~236`(업로드 네 겹)·`:264`·`:266`, ondolith 원문 D12:181~189(P-213)·D19:923~952(P-214)·D19:2928~2934(A-310)·D30:764~780(`media`)·D70:203~225(사진 처리 메모리)·FR-514·D15:115·D15:722~745(작업 로그)·D11:223·D60:115~133·D86 4.5·4.8·4.14.
표기는 1-C1·1-C2 스펙과 같다 — 「확인」은 이 작업에서 파일·레지스트리·배포 소스·실행 결과를 직접 본 사실, 「추정」은 보지 않은 판단, 「구현 때 확인」은 시험·공식 문서로 확정할 것. 제품 코드·시험은 돌리지 않았다. **측정은 모두 미실행이다.**
context7 은 이 세션에 도구가 없어 쓰지 못했다. 판은 Maven Central `maven-metadata.xml`·npm 레지스트리, API 는 배포 소스(Maven Central `-sources.jar`, npm tarball 을 스크래치에 풀었다)로 확인했다. 구현 때 context7 이 되면 TwelveMonkeys·Tiptap Image·openapi-fetch 의 쓰는 이름을 다시 본다.

## 0. 범위

| 넣는다 | 뺀다 |
|---|---|
| V6 `media` 표(5절) | 480px 썸네일 — Phase 2 갤러리(결정 4.3) |
| 올리기 `POST /api/admin/pages/media`(3·4절), 처리 `shared/Photo.java`(4절), 저장(5절) | GIF·WebP·SVG — 결정 4.1 |
| 서빙 `GET /api/media/{id}`(6절) | 고아 사진 지우기 — 원문 D30:780 「디스크가 문제가 될 때」(결정 4.8) |
| 요청 크기 필터의 한 경로 10 MiB(2절) | 끌어 놓기·붙여넣기로 사진 올리기 — 요청받지 않았다(8.4) |
| 정화기 `alt` 규칙(m-2, 7절) | 사진 지우기·사진 목록 화면 — 요청서·원문 A-310 에 없다 |
| 편집기 `Image` 확장·사진 단추·대체 글 칸(8절), 짝 시험 줄(9절) | S3 업로드 저장소 — 원문 FR-717(Phase 6) |
| 공개 묶음 반대 단언(10절) | 1-C 끝 전체 메모리 측정 — 1-C4 뒤(1-C1 스펙 11절). 1-C3 은 아래 11절만 |
| **180m 측정**: 새 시나리오 `M7`, 판정 함수와 셸 시험, 유휴 다시 재기(11절) | |

1-C3 이 끝나면: 편집자(`page.update`)가 A-302 편집기의 「사진」 단추로 jpg·png 를 고르면 서버가 긴 변 1920px 이하로 다시 인코딩해 저장하고, 본문에 `<img src="/api/media/{id}" alt="…">` 가 들어간다. 발행하면 비로그인 방문자가 공개 화면에서 그 사진을 본다. 휴대폰 사진의 회전이 반영되고 위치정보(EXIF)는 남지 않는다. 너무 큰 사진은 펼치기 전에 「줄여서 올려 주세요」로 거부되고, 앱은 죽지 않는다.

완료 기준(결정 원본 1절 1-C3 의 여섯에 m-2·공개 묶음을 더했다):
1. jpg·png 를 올리면 긴 변 1920px 이하로 다시 인코딩되어 저장되고, 본문 `<img src="/api/media/{id}">` 로 들어가 공개 화면에 보인다(E2E, 빌드 산출물 + CSP, 받지 않은 CSP 위반 0건).
2. EXIF 방향 여덟 가지가 픽셀에 반영된다. 결과 파일에 APP1 이 없다.
3. 거부: 선언 형식(415)·형식 불일치(422)·바이트 상한(413)·화소 상한(422)·메모리 부족(422)·디스크 부족(503). **모두 디코드 전에** 거부되고, 각각 독립 시험이 있다(13절).
4. 권한이 본문 읽기보다 먼저다. 익명·권한 없는 요청은 본문을 읽지 않고 401·403 이고, 파일·행이 생기지 않는다(2.3).
5. 저장 파일 0600, 폴더 0700, 이름은 서버가 만든 uuid 다.
6. **180m 측정 `M7`**(11절): S7 조건(앱 180m, J2)에서 코어 jar 가 4000×3000 JPEG 를 201 로 처리하고, 앱 컨테이너가 살아 있고 `OOMKilled=false`, 로그의 `OutOfMemoryError` 0건, 처리 뒤 `/api/health` 200. 나머지 측정 사진은 201 이나 422(「줄여서 올려 주세요」)이고 어느 쪽이든 죽지 않는다. 3회 모두. 유휴(S6·S7 `TARGET=core`)도 다시 잰다.
7. m-2: 편집기 출력 = 서버 `clean` 출력 = DOMPurify 출력이 `alt` 가 든 줄에서도 성립한다(9절).
8. 방문자가 공개 화면에서 내려받는 JS 에 업로드 코드 표지(`/api/admin/pages/media`)가 없고, 관리 편집 화면 JS 에는 있다. 빌드에 500 kB 경고가 없다(10절).

작업 순서(계획의 뼈대): ① 의존성·V6·`upload.dir` 연결 → ② 처리 `Photo`(순수 함수, 첫 Red 가 가장 많다) → ③ 요청 크기 필터 경로 행·올리기 API·저장 → ④ 서빙 API·OpenAPI → ⑤ 정화기 `alt`(m-2) → ⑥ 편집기 `Image`·사진 단추·짝 시험 → ⑦ E2E·공개 묶음 → ⑧ `measure.sh` `M7`·판정 셸 시험 → ⑨ 측정(코어 jar) → ⑩ D86 대조.

## 1. 기술

| 항목 | 선택 | 근거(확인) |
|---|---|---|
| JPEG 리더·EXIF | **`com.twelvemonkeys.imageio:imageio-jpeg` 3.15.3** 하나를 `pom.xml` 에 판 고정으로 더한다 | Maven Central `maven-metadata.xml` 의 `<latest>`·`<release>` 가 3.15.3(`lastUpdated` 2026-10-06), 결정 원본의 판 그대로 최신 GA 다. 스크래치 POM 으로 푼 의존 나무: `imageio-core`·`imageio-metadata`·`common-lang`·`common-io`·`common-image` 다섯(모두 3.15.3, compile). 라이선스는 BSD-3-Clause(추정 — 구현 때 POM 의 `<licenses>` 로 확인) |
| PNG | JDK ImageIO(새 의존 없음) | 받아 본 세 jar(`imageio-core`·`metadata`·`jpeg`)에 `png` 가 든 항목이 0이고, `imageio-jpeg` 의 리더 SPI 는 `JPEGImageReaderSpi` 하나다(`unzip -l` 확인). `common-*` 셋은 받지 않았다 — 그쪽에 PNG 리더가 없다는 것은 추정 |
| 편집기 사진 | **`@tiptap/extension-image` 3.35.0**(`package-lock.json`, 판 고정) | npm `latest` 3.35.0(2026-11-20), peer `@tiptap/core` 3.35.0 뿐 — 이미 있는 Tiptap 다섯과 같은 판. 새로 드는 패키지는 이것 하나(추정 — 넣을 때 lock 차이로 센다) |
| 새 서버·프런트 의존 그 밖 | 없음 | |

- **OSV**(`api.osv.dev/v1/querybatch`, 2026-11-25): 일곱(TwelveMonkeys 여섯 3.15.3 + `@tiptap/extension-image@3.35.0`) 모두 0건. `imageio-jpeg` 를 판 없이 물은 이력도 0건. 조회 꼴: `{"queries":[{"package":{"ecosystem":"Maven","name":"com.twelvemonkeys.imageio:imageio-jpeg"},"version":"3.15.3"}, …]}` 를 POST. **넣기 직전에** 그때의 최신 GA 와 같은 조회를 다시 한다(계획의 Global Constraints).
- 판 확인 명령: `curl -s https://repo1.maven.org/maven2/com/twelvemonkeys/imageio/imageio-jpeg/maven-metadata.xml`, `npm view @tiptap/extension-image version`.

배포 소스·실행에서 확인한 것 — 2·4·8절이 이것에 기댄다:
- **180m 컨테이너의 기본 최대 힙**: 측정 이미지(`eclipse-temurin:25-jre`, `measure.sh` 의 다이제스트, `openjdk 25.0.5.1`, linux/arm64)를 `--memory=180m --cpus=1` 로 띄워 `-XX:+PrintFlagsFinal` → `MaxHeapSize = 94371840`(90 MiB, ergonomic), `MinRAMPercentage = 50`, `UseSerialGC = true`. J2 옵션(`-Xss512k -XX:TieredStopAtLevel=1`)을 더해도 같다. 결정 4.4 의 「약 90 MB(추정)」가 맞았다.
- **ImageIO 캐시**: JDK 25 의 `ImageIO.getUseCache()` 기본값은 `true`(jshell 확인). TwelveMonkeys `imageio-core` 는 `META-INF/services/javax.imageio.spi.ImageInputStreamSpi` 에 `BufferedInputStreamImageInputStreamSpi` 를 올리고, 이것은 `useCacheFile` 이면 `FileCache`(임시 폴더의 파일)로 되감기 캐시를 만든다(소스 46~56행). 즉 **`ImageIO.createImageInputStream(InputStream)` 은 원본 바이트(EXIF 포함)를 임시 폴더에 쓴다.**
- `ByteArrayImageInputStream`(`com.twelvemonkeys.imageio.stream`, `public final`, 생성자 `(byte[])`)은 있지만 그 SPI(`ByteArrayImageInputStreamSpi`)는 services 파일에 **없다** — `ImageIO.createImageInputStream(byte[])` 로는 얻지 못하고 직접 만든다.
- EXIF: `JPEGSegmentUtil.readSegments(ImageInputStream, int marker, String identifier)`, `EXIFReader.read(ImageInputStream)` → `Directory`, `TIFF.TAG_ORIENTATION = 274`(모두 `public`).
- TwelveMonkeys `JPEGImageReader` 는 JDK 의 JPEG 리더를 `delegate` 로 감싼다(128~138행). 내장 ICC 가 sRGB 가 아니면 `ColorConvertOp` 로 바꾼다(340·423~453행) — 휴대폰의 Display P3 가 sRGB 로 바뀐다는 결정 4.2 의 「구현 때 확인」은 소스로는 닫혔다(동작은 추정, 13.1 시험). 이 변환이 펼친 크기만큼 한 벌 더 잡는지는 **구현 때 확인**(4.3).
- Tiptap `Image`(3.35.0 `src/image.ts`): 기본 `inline: false`·`allowBase64: false`·`resize: false`. 노드는 `draggable: true`, 속성은 `src`·`alt`·`title`·`width`·`height` 다섯(기본 `null`). `parseHTML` 은 `img[src]:not([src^="data:"])` — **`data:` 가 아니면 외부 주소도 받는다.** `renderHTML` 은 `['img', mergeAttributes(...)]` 로 **`style` 을 내지 않는다.** `style` 을 쓰는 곳은 `resize` 노드 뷰뿐이고 그것도 CSSOM(`el.style.width`, 249·282~287행)이다. 마크다운 입력 규칙 `![alt](src "title")` 이 있다(76·317~328행) — 친 글자로 **아무 주소의** 사진 노드를 만든다.
- DOMPurify 3.5.0: `SAFE_FOR_XML` 기본 `true` 이고, 속성 값이 `ATTR_VALUE_BREAKOUT = /((--!?|])>)|<\/(style|script|title|xmp|textarea|noscript|iframe|noembed|noframes)/i` 에 맞으면 속성째 지운다(`_isUnsafeAttributeValue`, `purify.es.mjs:985·2302`). m-2 의 원인이다.
- 측정 이미지의 도구: `httpd:2.4-alpine`(측정 다이제스트)에 `curl` 없음, busybox `wget`(`--header`·`--post-file`·`-S` 있음, 쿠키 저장 없음), `htpasswd`(`-nbB` 가 `$2y$` BCrypt 를 낸다) 있음. `eclipse-temurin:25-jre`(Ubuntu 26.04)에는 `curl`·`wget` 둘 다 없다.
- 코드: `ConfigFile` 에 `uploadDir` 가 있고 기본은 설정 파일 옆 `uploads`(`ConfigFile.dir`, 설치는 `InstallService.java:76`). 그러나 **운영 컨텍스트에 닿지 않는다** — `Launcher.startRunning` 은 DB·쿠키 속성만 넘기고, main 에서 `uploadDir` 를 읽는 곳이 없다(grep). 시험 고정물은 `dir.resolve("u")`, 측정은 `upload.dir=/tmp/uploads`(`measure.sh` `core_config`), E2E 는 설치가 만든 작업 폴더의 `uploads` 다.

## 2. 요청 크기·순서 — 한 경로만 10 MiB, 권한이 본문보다 먼저

### 2.1 필터 한 행 (`shared/RequestSizeLimit.java`)

- 1-C1 스펙 17절 2 의 예약 그대로: **메서드가 `POST` 이고 원본 `getRequestURI()` 가 정확히 `/api/admin/pages/media` 일 때만 상한이 `MEDIA_MAX = 10_485_760`(10 MiB)**, 그 밖은 `MAX = 1 MiB` 그대로.
  - 변형(`/api/admin/pages/media/`, `;x`, `//`, 대소문자, 퍼센트 인코딩)은 정확히 같지 않으니 1 MiB 다(fail-closed). `;`·`//` 는 Spring Security `StrictHttpFirewall` 이 400 으로 먼저 막을 것이다(추정 — 시험이 상태를 「413 또는 400, 처리기 안 됨」으로 본다).
  - 두 상한이 같은 두 갈래(`Content-Length` 초과는 읽기 전 413, chunked 는 세어 상한 + 1 바이트째에 `TooLarge`)를 지난다. `Counted`·`CountingStream` 에 상한 값을 넘긴다. 클래스 머리의 `ponytail:` 줄을 이 행의 설명으로 바꾼다.
  - 설치 컨텍스트에도 같은 필터가 걸린다. 그 컨텍스트에는 이 경로의 처리기가 없어 404 이고 본문을 읽지 않는다(추정 — 시험 한 줄).
- `spring.servlet.multipart.enabled=false`·`server.tomcat.max-http-form-post-size=1MB` 는 **그대로**다. 업로드는 multipart 가 아니고 폼도 아니다.

### 2.2 처리기 안에서 넘으면 — 처리기가 413 으로 바꾼다

- chunked 본문을 처리기가 읽다가 `TooLarge` 가 나면, 그 예외는 MVC 안이라 `ApiErrors.unexpected(Exception)` 에 잡혀 **500** 이 된다(코드 확인: `unexpected` 는 `AccessDenied`·`Authentication` 만 다시 던진다). 필터의 catch 갈래까지 오지 않는다.
- 그래서 처리기가 읽기를 `try` 로 감싸 `RequestSizeLimit.TooLarge` 를 `Refused(HttpStatus.CONTENT_TOO_LARGE, …)` 로 바꾼다. 응답은 보안 체인 안이라 보안 헤더가 붙는다.
- Red: `MediaApiTest.chunked_10MiB_초과는_413_이고_500_이_아니다`(바꾸기 없이는 500), 행·파일 없음.

### 2.3 순서 — 본문을 읽는 곳은 권한 뒤 한 곳뿐

요청이 지나는 순서(코드에서 읽은 것이다. 같은 순서를 `MediaApiTest` 가 줄마다 고정한다 — CSRF 와 429 의 앞뒤를 직접 본 시험은 시험 이름 grep 으로 찾지 못했다, 없다는 것은 추정):

| 순서 | 곳 | 응답 | 본문을 읽나 |
|---|---|---|---|
| 1 | `RequestSizeLimit`(맨 앞) | `Content-Length` > 10 MiB → **413**(익명도) | 아니다 |
| 2 | 보안 체인 `CsrfFilter` | CSRF 헤더·쿠키 없음 → **403**. 헤더가 없으면 매개변수에서 토큰을 찾으려 `getParameter` 를 부를 수 있다 — `Content-Type` 이 폼일 때만 Tomcat 이 본문을 해석하고, 그때도 `max-http-form-post-size` 1 MiB 에서 끊겨 413(1-C1 의 갈래) | 폼일 때만, 1 MiB 까지 |
| 3 | `AdminRateLimitFilter`(`AuthorizationFilter` 앞) | IP 당 분당 60 넘음 → **429** | 아니다 |
| 4 | MVC 인자 해석 | `InputStream`·`@RequestHeader` 는 스트림을 얻을 뿐 읽지 않는다(추정 — 13.2 의 원시 소켓 시험이 본다) | 아니다 |
| 5 | `@AdminPermission(PAGE_UPDATE)`(메서드 보안) | 익명 **401**, `admin.access` 나 `page.update` 없음 **403** | 아니다 |
| 6 | 처리기 첫 줄 | `Content-Type` 이 정확히 `image/jpeg`·`image/png` 가 아니면 **415**(`multipart/form-data`·폼·`text/plain` 모두) | 아니다 |
| 7 | 처리기 | 남은 디스크 < 1 GiB → **503** | 아니다 |
| 8 | 처리기 | 처리 자리(`Semaphore(1)`)를 10초 안에 못 얻음 → **503** | 아니다 |
| 9 | 처리기 | 본문을 메모리로 읽는다(10 MiB + 1 에서 끊김 → **413**, 2.2). 빈 본문 → 422 | **여기서 처음** |
| 10 | `Photo`(4절) | 형식 불일치·화소·메모리·읽을 수 없음 → **422** | 이미 읽음 |

- `consumes` 로 415 를 MVC 에 맡기지 않는 이유: 그러면 핸들러 고르기에서 415 가 나 **5보다 앞**이 된다(익명 multipart 가 401 이 아니라 415). 본문을 읽지 않으니 보안 문제는 아니지만, 「권한이 먼저」를 한 줄로 말할 수 있게 처리기 안에서 본다.
- **「처리 코드가 불리지 않는다」의 증거**(13.2)
  1. 원시 소켓으로 `Content-Length: 10485760` 과 머리만 보내고 본문은 한 바이트도 보내지 않은 채 응답 줄을 기다린다 → 5초 안에 401·403·415 가 온다. 서버가 본문을 기다렸다면 응답이 오지 않는다.
  2. 그 뒤 `media` 행 0, 업로드 폴더 아래 파일 0(임시 파일 포함).
- multipart 를 켜지 않으므로 익명 요청이 임시 파일을 쓰는 길(결정 4.6 의 함정)은 없다. `multipart/form-data` 10 MiB 는 권한이 있으면 415, 없으면 401·403 이고 해석되지 않는다.
- 본문을 다 안 읽은 채 응답하면 Tomcat 이 남은 본문을 `max-swallow-size`(기본 2 MB, 바꾸지 않는다)까지 버리고 연결을 닫는다(추정). 클라이언트는 연결 끊김을 볼 수 있다 — 시험은 1 의 원시 소켓 꼴로 이 흔들림을 피한다.

## 3. 올리기 API (A-310)

### 3.1 요청·응답

- `POST /api/admin/pages/media` — `@AdminPermission(Permission.PAGE_UPDATE)`. 재인증 대상이 아니다(D15:545 일상 편집). 관리자 트리라 IP 당 분당 60회가 그대로 걸린다.
- 몸통 = 파일 바이트 그대로, `Content-Type: image/jpeg` 또는 `image/png`(브라우저 `File.type`). 파일 이름·글 id·크기·화질은 받지 않는다(D19:931~935 「받지 않는 필드」와 같은 이유 — 서버가 만든다).
- 처리기 인자: `@RequestHeader(value = "Content-Type", required = false) String type`, `InputStream body`, `@AuthenticationPrincipal Actor actor`. 매개변수 `;charset=…` 같은 꼬리가 붙은 값은 415 다(정확히 일치 — 브라우저가 붙이지 않는다, 추정).
- 성공: **201** `{"id": "<uuid>", "url": "/api/media/<uuid>"}`(결정 4.9). `Location` 은 달지 않는다(쓰는 곳이 없다).
- 오류(모두 Problem Details, `detail` 은 코드 상수 — 원문 D19:943~950 의 문구를 jpg·png 로 좁혀 옮겼다)

| 상태 | 때 | `detail` |
|---|---|---|
| 401 / 403 | 2.3 의 5 | 기존 문구 |
| 403 | CSRF | 기존 문구 |
| 413 | 10 MiB 초과(필터 또는 처리기) | 필터 「요청 본문이 너무 큽니다」, 처리기 「사진이 너무 큽니다 (한 장에 10MB 까지)」. 화면은 413 이면 상태만 보고 뒤 문구를 보인다 |
| 415 | 선언 형식 | 「jpg·png 사진만 올릴 수 있습니다」 |
| 422 | 선언과 내용이 다름 | 「사진 형식이 맞지 않습니다」(결정 4.1) |
| 422 | 화소 4,000만 초과 | 「사진의 화소가 너무 많습니다」 |
| 422 | 메모리 검사 | 「사진이 너무 큽니다. 줄여서 올려 주세요」 |
| 422 | 빈 본문·읽을 수 없음·디코드·인코드 실패 | 「사진을 읽을 수 없습니다」 |
| 429 | 관리자 횟수 | 기존 |
| 503 | 처리 자리 대기 10초 넘음 | 「잠시 뒤 다시 시도하세요」 |
| 503 | 남은 디스크 1 GiB 미만 | 「서버 저장 공간이 모자랍니다. 관리자에게 알리세요」 |

- 422 는 칸 오류(`errors{}`)가 아니다 — 칸이 없다. `Refused(UNPROCESSABLE_CONTENT, 문구)` 로 `detail` 만 낸다.
- 클라이언트가 중간에 끊으면(`ClientAbortException`) `unexpected` 가 500 으로 기록한다. 응답은 어차피 닿지 않는다 — 로그 한 줄의 잡음으로 둔다(`ponytail:`).
- 작업 로그: **남기지 않는다.** 원문 대조 결과는 12절 「원문 대조」.

### 3.2 OpenAPI

- 원시 바이너리 몸통은 springdoc 이 `InputStream` 인자에서 추론하지 못한다(추정). 처리기에 `@io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = { @Content(mediaType = "image/jpeg", schema = @Schema(type = "string", format = "binary")), @Content(mediaType = "image/png", …) })` 를 단다. `InputStream` 인자는 `@Parameter(hidden = true)`.
- 응답: 201 스키마 `MediaCreated(UUID id, String url)`, 413·415·422·503 `@ApiResponse`(기존 꼴, `application/problem+json`).
- 서빙: 200 `image/jpeg`·`image/png` binary, 404.
- `OpenApiFileTest` 가 확인하고, `src/front/openapi.json` 을 다시 내 `npm run gen:api` 로 `schema.d.ts` 를 만든다. 프런트 호출은 `api.POST("/api/admin/pages/media", { body, bodySerializer: (b) => b, headers: { "Content-Type": file.type } })` 꼴(openapi-fetch 의 요청별 `bodySerializer` — **구현 때 확인**. 안 되면 같은 CSRF 헤더를 붙이는 `fetch` 한 줄, `client.ts` 의 `cookie` 를 내보낸다).

## 4. 처리 (`shared/Photo.java`, 순수 함수)

`Photo.process(byte[] in, String declared, long available, Path out)` → `Ok(String mime, int width, int height, long bytes)` 또는 `Bad(사유)`. `out` 은 처리기가 만든 0600 임시 파일(5.2)이고, 결과는 거기에 바로 쓴다 — 인코딩 결과가 힙에 머물지 않는다(아래 9). Spring·시계를 모른다 — 메모리·형식·EXIF 시험이 HTTP 없이 시험의 임시 폴더로 돈다(13.1). `available` 은 처리기가 잰 값을 넘긴다(4.3) — 메모리 거부의 시험 이음매다.

### 4.1 단계

1. 입력 스트림: `new ByteArrayImageInputStream(in)`(TwelveMonkeys). **`ImageIO.createImageInputStream` 을 쓰지 않는다** — 기본 `useCache=true` 라 원본(EXIF 포함)이 임시 폴더 파일로 써진다(1절 확인). 그 경로를 다른 곳이 열지 않게 `ImageIO.setUseCache(false)` 도 처리기 빈 생성자에서 한 번 부른다(겹 둘).
2. 리더 고르기: `ImageIO.getImageReaders(iis)` 의 첫 리더(**내용으로** 고른다). 없으면 「읽을 수 없음」. 리더의 `getFormatName()` 을 소문자로 `jpeg`·`png` 로 보고, 선언 형식과 다르면 「형식 불일치」. 둘 다 아니면(GIF·BMP 등) 「형식 불일치」.
3. 헤더만: `reader.setInput(iis, true, true)`(메타데이터 무시 — PNG `zTXt`·`iCCP` 폭탄을 펼치지 않는다). `getWidth(0)`·`getHeight(0)` 의 곱(long)이 40,000,000 을 넘으면 「화소」.
4. JPEG 만: EXIF 방향값. `JPEGSegmentUtil.readSegments(별도 ByteArrayImageInputStream, JPEG.APP1, "Exif")` → `EXIFReader.read` → `TAG_ORIENTATION`. 없거나 1~8 밖이면 1. 읽다가 예외가 나면 1(방향을 버릴 뿐 거부하지 않는다 — 깨진 EXIF 의 휴대폰 사진, 추정).
5. 축소 샘플링 `s = max(1, floor(긴 변 / 1920))`(결정 4.2 그대로), 펼칠 크기 `ceil(w/s) × ceil(h/s)`.
6. 메모리 검사(4.3) → 통과하면 `ImageReadParam.setSourceSubsampling(s, s, 0, 0)` 로 디코드.
7. 긴 변이 1920 을 넘으면 `Graphics2D`(`RenderingHints.VALUE_INTERPOLATION_BILINEAR`)로 긴 변 1920 에 맞춘다. 결과 형은 JPEG `TYPE_INT_RGB`, PNG `TYPE_INT_ARGB`(투명도 유지) — 1920 이하라 축소가 없어도 이 형으로 한 번 그린다(팔레트·회색·16비트를 한 꼴로).
8. 방향 반영(여덟 가지 — 회전·뒤집기 `AffineTransform`)을 **축소 뒤의 작은 그림**에 한다. 회전 90°·270° 는 폭·높이가 바뀐다.
9. 다시 인코딩: JPEG 는 `ImageWriteParam` 품질 0.85, PNG 는 기본. 메타데이터를 넘기지 않는다(`IIOImage(img, null, null)`). 결과에 APP1(0xFFE1)이 없음을 시험한다. 출력은 `out` 파일의 `ImageOutputStream`(`ImageIO.createImageOutputStream(File)` — 파일 대상이라 메모리 캐시를 거치지 않는다, 구현 때 확인)으로 바로 쓴다. 결과 바이트를 `byte[]` 로 들고 있지 않는 이유: 1920×1920 ARGB PNG 가 잘 압축되지 않으면 수 MB~십수 MB 이고(추정), 메모리 캐시 스트림이면 한때 두 벌이 된다 — 4.3 의 여유 8 MiB 를 넘을 수 있다. 결과에는 EXIF 가 없으니 디스크에 닿아도 4.1 의 원본 문제는 없다.
10. 리더·라이터 `dispose()`, 입력 스트림 닫기는 `finally`.

- 원본은 디스크에 닿지 않는다(1 과 5.1 의 메모리 버퍼). 원문 D30:779 「원본은 저장하지 않는다(EXIF 가 디스크에도 없다)」를 임시 파일까지 지킨다.
- 폴리글롯(이미지이면서 HTML): 다시 인코딩한 결과만 저장하므로 입력의 COM·APPn·꼬리 바이트가 남지 않는다. 시험은 입력 꼬리의 `<script>` 표지가 결과 바이트에 없음을 본다.
- `ponytail:` 점 샘플링 뒤 이중선형이라 잔무늬가 생길 수 있다 — 화질이 모자라면 원문처럼 띠 단위 면적 평균으로(결정 4.2).
- 처리 시간 상한은 **따로 두지 않는다.** 화소 4,000만 상한이 일의 양을 묶고, 처리는 한 번에 하나다(4.3). 원문의 Go 구현은 6000×4000 PNG 0.6초였다(D70:216). JVM 의 값은 `M7` 이 잰다(11절). `ponytail:` 오래 걸리는 입력이 보이면 감시 스레드에서 `ImageReader.abort()` 를 부른다.
- JDK 의 JPEG 디코더는 네이티브 libjpeg 를 쓴다(기억, 추정 — TwelveMonkeys 도 그것을 `delegate` 로 부른다, 1절). 방어는 디코드 전 상한·한 번에 하나·JDK 패치 판 유지(mise)뿐이다 — 15절.

### 4.2 플러그인

- 실행 jar 안에서 ImageIO 가 TwelveMonkeys 리더를 찾는지는 **구현 때 확인**이다(결정 4.2). 처리기 빈 생성자에서 `ImageIO.scanForPlugins()` 를 한 번 부르고, 고른 JPEG 리더의 클래스 이름을 기동 로그에 INFO 한 줄로 남긴다(사용자 값 없음). `M7`(코어 jar)의 `app-log-tail.txt` 가 그 줄을 보여 준다.
- 시험(클래스패스): `PhotoTest.JPEG_리더는_TwelveMonkeys_것이다`.

### 4.3 메모리 검사 (FR-514, 결정 4.4)

- 가용량 `available = maxMemory − (totalMemory − freeMemory)`(처리기가 `Runtime` 에서 재서 넘긴다). **이미 읽은 입력 버퍼(≤ 10 MiB)는 `totalMemory − freeMemory` 안에 들어 있다** — 식에 따로 더하지 않는다.
- 필요량 = 펼칠 화소 × **화소당 바이트** + 결과 화소 × 4 × 2 + 8 MiB. 필요량이 `available × 4/5` 를 넘으면 펼치기 전에 「메모리」.
  - 화소당 바이트는 4 로 고정하지 않는다. `reader.getImageTypes(0)` 의 첫 형에서 `밴드 수 × 표본 비트 / 8` 로 잰다(16비트 RGBA PNG 는 8). 결정 4.4 의 「× 4」는 8비트 RGBA 를 가정했다 — 16비트 PNG 를 4 로 세면 절반을 놓친다(13.1 시험).
  - 결과 두 벌 = 축소 결과 + 방향 반영 결과. 원문은 「결과 세 벌」(D70:221)이었다 — 결정 원본의 두 벌을 따른다(12절).
  - 비 sRGB ICC 의 `ColorConvertOp` 가 펼친 크기만큼 한 벌 더 잡는지는 구현 때 확인한다(1절). 잡으면 그 경우에 펼친 크기를 한 번 더 센다 — 고정 입력 시험(13.1)과 `M7` 의 ICC 사진이 본다.
- 처리기는 거부할 때 WARN 한 줄을 남긴다: 필요량·가용량·`maxMemory`(바이트 숫자만). 측정이 과잉 거부와 진짜 모자람을 가르는 데 쓴다(11.5).
- **계산 — 180m(최대 힙 94,371,840 바이트, 1절)에서**

| 사진 | s | 펼칠 크기 | 펼칠 × 4 | 결과 × 4 × 2 | + 8 MiB | 필요량 | 통과에 필요한 가용량(÷ 0.8) |
|---|---|---|---|---|---|---|---|
| JPEG 4000×3000 | 2 | 2000×1500 | 12,000,000 | 1920×1440 → 22,118,400 | 8,388,608 | **42,507,008** | 53,133,760 |
| JPEG 6000×4000 | 3 | 2000×1334 | 10,672,000 | 1920×1281 → 19,676,160 | 8,388,608 | 38,736,768 | 48,420,960 |
| JPEG·PNG 3839×2879 | 1 | 원본 | 44,209,924 | 1920×1440 → 22,118,400 | 8,388,608 | 74,716,932 | 93,396,165 |
| JPEG·PNG 3839×3839 | 1 | 원본 | 58,951,684 | 1920×1920 → 29,491,200 | 8,388,608 | 96,831,492 | 121,039,365 |

  - 4000×3000 이 통과하려면 검사 순간의 사용 중 힙(입력 버퍼와 **아직 거두지 않은 쓰레기** 포함)이 94,371,840 − 53,133,760 = **41,238,080 바이트(약 39.3 MiB) 이하**여야 한다. 유휴 때 사용 중 힙은 재지 않았다 — 넘으면 과잉 거부다(11.5, 열린 질문 2).
  - 긴 변 3839 는 4:3 도 정사각형도 **필요량이 최대 힙에 가깝거나 넘어 늘 거부된다**(계산). 완료 기준 6 은 「처리 또는 거부, 죽지 않음」이라 기준 안이다.
  - 그 결과 **긴 변 1921~3839 구간의 사진이 4000×3000 보다 먼저 거부된다**(`s=1` 이라 원본을 다 펼친다). 예: 3264×2448(800만 화소 휴대폰) 필요량 62,468,096 → 통과에 가용량 78,085,120 바이트가 든다(최대 힙 94,371,840 — 사용 중이 약 15.5 MiB 이하여야 한다, 계산). 사용 중 힙이 약 40 MB 라면 4:3 사진은 긴 변 약 2,080 부터 거부된다(추정 계산 — 3L² + 30.5 MB ≤ 0.8 × 54 MB). 편집자에게는 「더 작은 사진이 거부된다」로 보인다 — 15절, 열린 질문 2 의 (라).
- **동시성**: 처리 자리 `Semaphore(1, fair)` — 처리기 필드 하나. `tryAcquire(10초)` 를 **본문을 읽기 전에** 하고(2.3 의 8), 읽기·처리·저장이 끝나면 `finally` 에서 놓는다.
  - 이유: 본문을 먼저 읽으면 동시 요청마다 10 MiB 가 힙에 쌓인다. 90 MiB 힙에서 편집자 다섯이 동시에 올리면 그것만 50 MiB 다(계산). 자리를 먼저 잡으면 힙의 입력 버퍼는 늘 하나다.
  - 대가: 본문을 천천히 보내는 편집자가 자리를 쥔다. 읽기 하나하나는 Tomcat 연결 시한(설정하지 않았다 — 기본값, 추정 60초)으로 끊기지만 전체 시간은 묶이지 않는다. 다른 업로드는 10초 뒤 503 이고 **앱은 죽지 않는다**. 닿는 사람은 `page.update` 를 가진 로그인 사용자뿐이다. `ponytail:` 문제가 되면 읽기 전체에 시한을 둔다.
  - 디스크 임시 파일로 먼저 받는 안은 버렸다 — 원본(EXIF)이 디스크에 닿는다(4.1).

## 5. 저장

### 5.1 위치 — 설정 `upload.dir`, 하드코딩 없음

- `Launcher.startRunning` 의 속성 표에 `"ondolithj.upload-dir", config.uploadDir().toString()` 한 줄을 더한다(DB 접속과 같은 길 — 환경변수·파일로 새지 않는다). 처리기·서빙이 `@Value("${ondolithj.upload-dir}")` 로 받는다. 값이 없으면 기동이 실패한다(운영 컨텍스트는 늘 설정 파일에서 뜬다 — fail-closed).
  - 기본값은 이미 있다: 설정 파일 옆 `uploads`(`ConfigFile.dir`), 설정 파일에 `upload.dir` 을 적으면 그 경로(상대면 설정 파일 기준). 설치처마다 다른 경로는 설정 파일 한 줄로 바꾼다.
- 파일: `<upload.dir>/media/<YYYY>/<MM>/<uuid>`(UTC 연·월, 확장자 없음). `stored_path` 열에는 `media/…` 상대 경로만 둔다 — 서버를 옮겨 `upload.dir` 이 바뀌어도 행은 그대로다.
- 이름 uuid 는 `UUID.randomUUID()`(v4) — 행 id 와 같다. 원본 파일 이름은 받지도 저장하지도 않는다.

### 5.2 권한 0600·0700 (D86 4.14)

- 폴더: `Files.createDirectories(<upload.dir>/media/YYYY/MM, PosixFilePermissions.asFileAttribute(rwx------))` — 없던 `uploads` 루트도 이때 0700 으로 생긴다. 이미 있는 폴더(운영자가 만든 루트 등)의 권한은 바꾸지 않는다.
  - `createDirectories` 가 만든 **모든 단계**에 속성을 거는지, umask 가 깎지 않는지는 구현 때 확인 — 시험이 `media`·`YYYY`·`MM` 셋의 권한을 본다.
- 파일: 같은 월 폴더에 `Files.createTempFile(dir, ".up-", ".tmp", rw-------)`(`ConfigFile.reserve` 와 같은 꼴)을 **처리 전에** 만들어 `Photo.process` 의 `out` 으로 넘긴다 → 처리가 거기에 쓴다 → `Files.move(tmp, final, ATOMIC_MOVE)`. 같은 폴더라 원자적 이동이 된다. 거부(`Bad`)면 임시 파일을 지운다.
- POSIX 가 아닌 파일시스템(Windows)에서는 `UnsupportedOperationException` 으로 500 이다. 배포 대상은 Linux 다(`ponytail:`).

### 5.3 디스크 검사와 순서

- 남은 공간: `Files.getFileStore(<upload.dir>).getUsableSpace() < min-free` → 503(2.3 의 7). `min-free` 기본 1 GiB(결정 4.5, 숫자는 추정)는 기동 인자 `--ondolithj.media.min-free=<바이트>` 로 바꿀 수 있다 — **디스크 부족 시험의 이음매**다(`AuthFixture` 의 `--ondolithj.rate-limit.*` 와 같은 꼴). 대기 10초도 `--ondolithj.media.wait=<Duration>` 으로 둔다(바쁨 시험이 10초를 기다리지 않게). 둘 다 `@Value` 기본값이다.
  - 폴더가 아직 없으면 `createDirectories` 를 먼저 한다(`getFileStore` 는 있는 경로가 필요하다).
- 순서(결정 4.5 그대로): 처리 성공 → 파일 쓰기·이동 → 행 넣기(`INSERT INTO media …` 한 문장). 행이 실패하면 파일을 지운다. 지우기도 실패하면 고아 파일이 남는다 — 원문 「고아 파일이 고아 행보다 낫다」. 임시 파일은 어느 실패에서든 `finally` 에서 지운다.
  - 행 넣기 실패를 일부러 만드는 시험은 없다(한계 — 15절).

### 5.4 V6 `media`

```sql
-- Phase 1-C3: 페이지 사진(스펙 docs/superpowers/specs/2026-11-25-phase1c3-media-design.md 5절). 원문 D30:764 에서 썸네일 열과 gif 를 뺐다.
-- post_id·page_id 가 없다 — 사진은 글보다 먼저 생긴다. 글이 본문 HTML 로 사진(/api/media/{id})을 가리킨다.
-- stored_path CHECK 가 서빙 경로 조작의 마지막 둑이다(서빙은 이 열로만 경로를 만든다).
CREATE TABLE media (
    id          uuid        PRIMARY KEY,
    uploader_id uuid        REFERENCES users(id) ON DELETE SET NULL,
    stored_path text        NOT NULL UNIQUE CHECK (stored_path ~ '^media/[0-9]{4}/[0-9]{2}/[0-9a-f-]{36}$'),
    mime_type   text        NOT NULL CHECK (mime_type IN ('image/jpeg', 'image/png')),
    width       integer     NOT NULL CHECK (width > 0),
    height      integer     NOT NULL CHECK (height > 0),
    byte_size   bigint      NOT NULL CHECK (byte_size > 0),
    created_at  timestamptz NOT NULL DEFAULT now()
);
```

- `id` 에 `DEFAULT` 가 없다 — 파일 이름과 같은 값을 앱이 만든다. 새 권한은 없다(`page.update` 를 쓴다).
- 페이지 삭제는 사진을 건드리지 않는다(Q14 와 같은 결, 결정 4.8). 고아 사진은 남는다(원문 D30:780).

## 6. 서빙 `GET /api/media/{id}` (`ops/MediaController.java`)

- `@PublicApi`. 원문 P-213 처럼 **uuid 를 아는 누구에게나**다(사용자 답). `/api` 아래라 CloudFront 경로 규칙(`/api/*` → Lightsail)과 정화기의 `img src` 꼴(`^/api/media/<소문자 uuid>$`)과 CSP `img-src 'self'` 가 함께 맞는다.
- 처리: 경로 변수 `UUID id`(형식이 틀리면 `ApiErrors` 가 404) → `SELECT stored_path, mime_type, byte_size FROM media WHERE id = ?`(한 문장) → 없으면 404 → `upload.dir.resolve(stored_path).normalize()` 가 `upload.dir` 아래인지 한 번 더 보고(CHECK 와 겹 둘) → 파일이 없으면 404(WARN 로그) → 본문.
  - 대문자 uuid 경로도 같은 행을 찾는다(`UUID` 변환이 받는다). 정화기는 대문자 `src` 를 지우므로 본문에 실리지는 않는다 — 막을 이유가 없다.
  - `/api/media/{id}/thumb`·`/api/media/` 는 매핑이 없어 404, `?x` 는 무시된다.
  - `HEAD` 는 MVC 가 `GET` 으로 받는다(추정 — 시험 한 줄).
- 응답 헤더

| 헤더 | 값 | 출처 |
|---|---|---|
| `Content-Type` | 행의 `mime_type`(다시 인코딩한 결과) | 처리기 |
| `Content-Length` | 행의 `byte_size` 아니면 파일 크기 | 처리기(`Resource`) |
| `Content-Disposition` | `inline` | 처리기(원문 D12:189) |
| `Cross-Origin-Resource-Policy` | `same-origin` | 처리기(결정 4.7) |
| `X-Content-Type-Options` | `nosniff` | 보안 체인 그대로 |
| `Content-Security-Policy` | `default-src 'none'; frame-ancestors 'none'` | 보안 체인 그대로 — 사진을 문서로 열어도 스크립트 자리가 없다 |
| `X-Frame-Options`·`Referrer-Policy` | 기존 | 보안 체인 그대로 |
| `Cache-Control` | **`no-cache, no-store, max-age=0, must-revalidate`**(체인 기본값) | **덮어쓰지 않는다** — 사용자 답 Q22 「캐시 없음(`no-store` 그대로)」. 결정 4.7 의 `private, max-age=31536000, immutable` 과 다르다(12절, **열린 질문 1 — 사용자 결정에 닿는다**) |

- 공개 응답은 세션·권한을 읽지 않는다(1-C 결정 Q10·Q16·Q22 의 시험 꼴): 같은 요청을 로그인 쿠키가 있을 때와 없을 때 보내 상태·헤더 집합·본문 바이트가 같다. `XSRF-TOKEN`·세션 쿠키를 새로 심지 않는다.
- 다른 출처로 두지 않는다(결정 4.7 — 다시 인코딩한 JPEG·PNG + `nosniff` + `default-src 'none'`).
- 질의 하나. 횟수 제한은 없다(다른 공개 API 와 같다). `no-store` 라 사진이 든 페이지를 볼 때마다 사진을 다시 내려받는다 — 15절.

## 7. 정화기 `alt` 규칙 (m-2, `shared/RichText.java`)

- 문제(1-C1 최종 검토 m-2): 서버는 `alt="</style>"` 를 남기고 DOMPurify 는 `ATTR_VALUE_BREAKOUT`(1절)에 맞아 속성째 지운다 → 짝(편집기 = 서버 = DOMPurify)이 깨진다.
- 정한 것: **`alt` 값에 `<` 나 `>` 가 있으면 서버 `clean` 이 `alt` 속성을 지운다**(사진은 남긴다). `once()` 의 값 검사에 `img[alt]` 한 갈래를 더한다 — `href` 를 지우고 글자를 남기는 것과 같은 결.
  - DOMPurify 정규식을 그대로 옮기지 않는 이유: DOMPurify 판이 오르면 정규식이 바뀐다. `ATTR_VALUE_BREAKOUT` 의 모든 갈래(`-->`·`--!>`·`]>`·`</style` 등)는 `<` 나 `>` 를 품는다 — `<`·`>` 금지가 그 위집합이라 판이 바뀌어도 짝이 버틴다(새 갈래가 `<`·`>` 없이 생기면 벡터 표가 깨져 알린다).
  - jsoup 은 엔티티를 푼 값을 준다(`&lt;` → `<`) — 검사도 푼 값을 본다.
  - 저장 때·내보낼 때 둘 다다(`clean` 안). 옛 행도 내보낼 때 좁혀진다(1-C1 완료 기준 3 의 성질). 멱등이다.
- 편집기의 대체 글 칸은 같은 규칙으로 받지 않는다(편의, 8.3). 길이 상한은 따로 두지 않는다 — 본문 200,000자가 묶는다. 빈 칸이면 `alt` 속성을 내지 않는다.
- 벡터 표(`vectors.json`)에 줄을 더한다(9.2). 지금 값은 Red: 서버는 `alt` 를 남기고, 프런트의 「DOMPurify(server) == server」가 실패한다.

## 8. 편집기 (`features/admin/RichEditor.tsx`)

### 8.1 `Image` 확장 — 서버 허용 목록에 맞춘다

`Image.extend({...}).configure({ inline: false, allowBase64: false, resize: false })` 를 `EXTENSIONS` 에 더한다(짝 시험이 같은 값을 쓴다).

| 바꾸는 것 | 값 | 이유 |
|---|---|---|
| `addAttributes` | `src`·`alt` 둘(부모의 둘을 그대로 가져온다) | 붙여넣은 `title`·`width`·`height` 가 출력에 남으면 서버가 지워 저장할 때마다 본문이 바뀐다(I9 줄) |
| `parseHTML` | `{ tag: "img[src]", getAttrs: (el) => MEDIA.test(el.getAttribute("src") ?? "") && null }` — `MEDIA` 는 서버와 같은 `^/api/media/[0-9a-f]{8}-…-[0-9a-f]{12}$`(전체 일치, 플래그 없음) | 기본 규칙은 `data:` 만 빼고 외부 주소를 받는다(1절). 붙여넣은 `<img src="https://evil.example/x.png">` 가 노드가 되면 붙은 DOM 에 그려져 관리자 브라우저가 남의 서버로 요청하려 하고 CSP `img-src 'self'` 위반이 난다(지금의 붙여넣기 E2E 가 I1·I2·X3 를 붙인다). `getAttrs` 의 정확한 반환 꼴(`false` 면 규칙 실패)은 구현 때 Tiptap 3 API 로 확인 |
| `addInputRules` | `[]` | 마크다운 `![a](url)` 을 치면 아무 주소의 사진이 생긴다(1절). 사진은 단추로만 넣는다 |
| `resize` | `false`(기본) | `width`·`height` 를 서버가 받지 않는다. 켜면 노드 뷰가 생긴다 |

- **`style-src-attr 'none'`(1-C2 m-6) 과의 관계**: `renderHTML` 은 `style` 을 내지 않는다(1절, 소스 확인). `resize` 노드 뷰도 CSSOM 이라 대상이 아니다. 그래도 판정은 소스가 아니라 E2E 다 — 사진이 든 편집기·저장 뒤 수정 화면·발행 미리보기·공개 화면을 지나는 모든 E2E 가 `guard`(받지 않은 위반 0)를 지난다(13.4). 붙은 DOM 에서 `style-src-attr` 위반이 하나라도 나면 멈추고 증거를 결정 문서에 적는다(정책을 풀지 않는다).
- 블록 노드다 — `<p><img></p>` 를 실으면 문단 밖으로 나온다. 1-C1 A1 의 `<p><img …></p>` 는 편집기 꼴이 아니다. 짝 줄은 실제 출력을 첫 Red 로 보고 고정한다(9.1).
- 드래그로 사진 노드를 옮기는 것(`draggable: true`)은 문서 안 이동이라 그대로 둔다.

### 8.2 사진 단추와 올리기

- 도구 막대에 「사진」 단추(`button`, `aria-pressed` 없음 — 상태가 아니다). `RichEditor` 에 `canUpload` 속성 하나를 더하고, 화면은 `can["page.update"]` 를 넘긴다(작성 화면에서도 — `page.create` 만 가진 역할에게는 단추가 없다. 서버도 403).
- 단추 → 숨긴 `<input type="file" accept="image/jpeg,image/png">`(라벨 「사진 파일」) → 고르면
  1. 편의 검사(방어 아님): `file.type` 이 `image/jpeg`·`image/png` 가 아니면 「jpg·png 사진만 올릴 수 있습니다」, `file.size` > 10,485,760 이면 「사진이 너무 큽니다 (한 장에 10MB 까지)」 — 요청을 보내지 않는다.
  2. `POST /api/admin/pages/media`(몸통 `file`, `Content-Type: file.type`, CSRF 헤더는 `api` 클라이언트). 보내는 동안 단추 `aria-disabled`·「올리는 중…」.
  3. 201 → `editor.chain().focus().setImage({ src: url, alt: 대체 글 칸 값 || undefined }).run()`. 서버가 준 `url` 만 넣는다(결정 3.2).
  4. 오류 → 칸 아래 알림(`role="alert"`): 서버 `detail`(413 은 1 의 문구, 401 은 1-C2 I-4 의 새 탭 로그인 링크 — `SaveAlert` 와 같은 꼴을 쓴다).
- 올리기는 본문을 바꾸지 않으므로 저장이 아니다. 사진을 넣는 순간 `onUpdate` 가 나 dirty 가 된다(1-C2 7.3 규칙 그대로).

### 8.3 대체 글 칸 (넘어온 m-2 의 칸 규칙)

- 사진 단추 옆 「대체 글」 `Input` 하나 + 「대체 글 적용」 단추.
  - 올리기 전에 적으면 새 사진에 들어간다.
  - 사진 노드를 고른 상태(NodeSelection)에서 「대체 글 적용」 → `updateAttributes("image", { alt })`. 고른 사진이 없으면 「대체 글을 넣을 사진을 먼저 고르세요」.
  - `<`·`>` 가 있으면 「대체 글에는 < 와 > 를 쓸 수 없습니다」, 칸에 `aria-invalid`·`aria-describedby`·초점(링크 칸과 같은 꼴, 1-C2 3.3).
  - 빈 값이면 `alt` 를 지운다(`null` — 속성을 내지 않는다).
- 필수로 두지 않는다 — 결정 3.2 는 「칸을 둔다」까지다. 비운 채 넣을 수 있다(15절 검토 초점).

### 8.4 붙여넣기·끌어 놓기

- HTML 붙여넣기의 `data:` 사진은 `allowBase64: false` 가 버린다(소스 확인). 외부 주소 사진은 8.1 의 `parseHTML` 이 버린다. 어느 쪽이든 서버도 지운다(1-C1 I7·I1·I2).
- 파일 붙여넣기(스크린숏)·파일 끌어 놓기로 **올리기는 하지 않는다**(요청받지 않았다). 그때 브라우저 기본 동작(파일로 이동해 쓰던 글을 잃음, `file:`·`blob:` 사진 삽입)이 나는지는 **구현 때 E2E 로 먼저 본다**(13.4-4). 나면 `editorProps.handleDrop`·`handlePaste` 가 파일만 든 전달을 받아 막고 「사진은 「사진」 단추로 넣으세요」를 보인다(몇 줄). 안 나면 넣지 않는다.

### 8.5 화면 모양

- `index.css` 의 `:is(.rich, .ProseMirror) img { max-width: 100%; height: auto; }`, 고른 사진 `.ProseMirror-selectednode` 에 외곽선(1-C2 I-3 의 선택자 꼴). 인라인 스타일이 아니라 CSS 파일이라 CSP 와 무관하다.

## 9. 짝 시험 — 고정 파일에 더하는 줄

### 9.1 `editor.json`(편집기 ↔ 서버)

`U` = `00000000-0000-4000-8000-000000000001`(서버가 남기는 꼴). `editor` 열은 **Tiptap 의 실제 출력을 첫 Red 로 보고 고정한다.** 아래 기대는 8.1 규칙에서 바로 나오는 것만 적었다 — 다르게 나오면 8.1 설정을 고치거나 멈추고 보고한다(허용 목록을 넓히지 않는다).

| id | 입력 | `editor` 기대 |
|---|---|---|
| E8(**기대가 바뀐다**) | 그대로 — 끝이 `<p><img src="/api/media/{U}" alt="g"></p>`(올바른 uuid, 확인) | 지금 `<p>a</p><p>b</p><p>cde</p><p>f</p><p></p>`(사진이 빠진 빈 문단). `Image` 를 더하면 사진이 남는다 — 끝 꼴은 실제 출력으로 고친다. 결정으로 동작이 바뀐 것이지 단언 완화가 아니다(제목·서식이 빠지는 단언은 그대로) |
| E10 | `<img src="/api/media/{U}" alt="a">` | 입력 그대로 |
| E11 | `<p><img src="/api/media/{U}" alt="a"></p>` | 블록이라 문단 밖 — 실제 출력으로 고정(빈 문단이 앞뒤에 남는지 이 줄이 알린다) |
| E12 | `<p>앞<img src="/api/media/{U}">뒤</p>` | 문단이 갈린다 — 실제 출력으로 고정 |
| E13 | `<img src="/api/media/{U}" alt="a" title="t" width="1" height="1" class="c" style="x">` | `<img src="/api/media/{U}" alt="a">` |
| E14 | `<img src="data:image/png;base64,iVBORw0KGgo=">`·`<img src="https://evil.example/x.png">`·`<img src="/api/media/{U대문자}">` 셋(줄마다 하나) | 사진 없음 — 실제 출력(`<p></p>` 등)으로 고정 |
| E15 | `<img src="/api/media/{U}" alt="">` | `alt=""` 를 남기는지 실제 출력으로 고정. 서버 `clean` 이 같은 값을 내야 한다(jsoup 은 빈 속성을 `alt=""` 로 낸다 — 1-C1 기록) |
| E1-사진 | 1-C1 A1 전체(사진 문단 포함) | E1 기대 + 사진 꼴(실제 출력) |

- 세 쪽(1-C2 5.2 그대로): 프런트 `RichEditor.test` — `getHTML() === editor`, `DOMPurify(editor) === editor`, 다시 실어도 같다. 백엔드 `RichTextTest` — `clean(editor) == editor`.
- **불변식 바뀜**(1-C2 5.2 「`img` 를 뺀 열하나」): `vectors.json` 의 모든 입력을 실은 편집기 출력에 허용 요소 **열둘** 밖이 없고, 속성은 `a[href]`·`ol[start]`·`img[src]`·`img[alt]` 뿐이며, `img[src]` 는 `MEDIA` 에 전체 일치, `img[alt]` 에 `<`·`>` 가 없다. 결정으로 동작이 바뀐 것이다 — 「없다」 단언은 남고 대상만 넓어진다.

### 9.2 `vectors.json`(서버 ↔ DOMPurify) — 96 → 102줄(추정)

| id | 입력 | `server` |
|---|---|---|
| I12 | `<img src="/api/media/{U}" alt="</style><img src=x onerror=alert(1)>">` | `<img src="/api/media/{U}">` |
| I13 | `… alt="a-->b"` | `alt` 없음 |
| I14 | `… alt="]>"` | `alt` 없음 |
| I15 | `… alt="&lt;b&gt;"`(엔티티) | `alt` 없음(푼 값을 본다) |
| I16 | `… alt="사진 &amp; 설명"` | 그대로(`&`·따옴표는 받는다) |
| I17 | `<p>a</p><img src="/api/media/{U}" alt="a"><p>b</p>`(편집기 꼴 — 맨 위 블록 사진) | 입력 그대로 |

- 백엔드 `벡터_표의_모든_줄이_server_와_바이트까지_같다`, 프런트 `RichHtml.test` 의 DOMPurify 짝, E2E 「DOMPurify 겹」(공개 화면 가로채기)이 새 줄도 돈다. E2E 붙여넣기 시험은 줄마다 CSP 보고 표(`PASTE_REPORTS`)를 쓴다 — 새 줄의 붙이지 않은 문서 보고는 첫 실행에서 보고 건수로 고정한다(1-C2 m-4 꼴).
- I10(`alt="&quot; onerror=&quot;x"`)은 `<`·`>` 가 없어 그대로다.

## 10. 공개 묶음

- 1-C2 최종: 공개 `index-*.js` 497.83 kB, 500 kB 경고까지 약 2.2 kB(확인 — `docs/decisions.md`).
- 1-C3 의 새 코드(사진 단추·올리기·대체 글 칸·`Image` 확장)는 모두 `RichEditor.tsx` 안이고, `RichEditor` 는 관리자 트리(lazy `AdminGate`)만 가져온다. 공개 쪽에서 바뀌는 것은 `index.css`(CSS 파일)와 `schema.d.ts`(형만, 실행 코드 없음)뿐이다 — **공개 JS 는 늘지 않을 것**(추정). `RichHtml`·`api` 클라이언트는 바꾸지 않는다(3.2 의 `fetch` 대안을 쓰면 `client.ts` 에 `export` 한 단어 — 바이트 차이는 빌드로 본다).
- 검사(E2E, 1-C2 8절 표지 검사에 한 줄): 공개 화면(`/`·`/about`·`/login`)에서 내려받은 모든 `.js` 에 `/api/admin/pages/media` 문자열이 없고, `/admin/pages/new` 에서 내려받은 JS 가운데 그 문자열이 든 것이 있다(반대 단언). openapi-fetch 경로 문자열이라 압축 뒤에도 남을 것이다(추정 — 반대 단언이 확인한다).
- 빌드 출력의 chunk 크기를 완료 보고에 적는다. 공개 chunk 가 500 kB 경고를 내면 1-C2 최종 검토의 처분대로 `/login` lazy 를 Q21 과 함께 다시 본다(사용자 결정 몫 — 1-C3 에서 고치지 않고 멈춘다).

## 11. 180m 측정 — 새 시나리오 `M7`

### 11.1 무엇을 재나

- 측정 규칙의 고정 조건 그대로: 이미지 `postgres:18-alpine`·`eclipse-temurin:25-jre`·`httpd:2.4-alpine`(모두 `measure.sh` 의 다이제스트), 입력 사진을 만드는 데 빌드 이미지 `eclipse-temurin:25-jdk`(다이제스트로 고정해 `measure.sh` 에 더한다 — 확인 명령은 `docker buildx imagetools inspect`, `docs/measure-lightsail.md`). 가상 스레드 끔, HikariCP 기본값. 대상은 코어 jar(`TARGET=core JAR=<코어 jar>`).
- `scenario()` 에 `M7) echo "384m 128MB 180m J2 512"` — S7 과 같은 자원. `main` 의 `case` 에 `M7` 을 더하고, `TARGET` 이 `core` 가 아니면 하네스 실패(exit 2).
- 흐름(기존 1~6단계 — 네트워크·DB·앱·기동 200·데우기·유휴 — 는 그대로, 7단계 부하 대신)
  1. **입력 만들기**(DB·앱을 띄우기 전, CPU 가 겹치지 않게): JDK 이미지에서 `--cpus=2` 로 `java scripts/measure-photos.java <폴더>`(JDK 25 단일 파일 실행) → `$CORE_DIR/photos/`(임시 폴더, `cleanup` 이 지운다). **커밋하지 않는다.** 고정 씨앗이라 회차마다 같은 바이트다. 만든 목록(이름·형식·폭·높이·바이트)을 `$OUT/photos.txt` 에 남긴다.
  2. 관리자 만들기: `htpasswd -nbBC 10 x <가짜 비밀번호>`(httpd 이미지)로 BCrypt → `psql` 로 `users`·`user_roles`(superuser 역할) 한 줄씩. 비밀번호는 누가 봐도 가짜인 상수(예: `measure-only-0000`), 일회용 DB 다. `$2y$` 를 Spring `BCryptPasswordEncoder` 가 받는지는 구현 때 확인(안 받으면 `$2a$` 로 앞 세 글자만 바꾼다 — 같은 알고리즘, 추정).
  3. 로그인: httpd 이미지의 busybox `wget -S` 로 `XSRF-TOKEN` 쿠키를 받는 GET(어느 경로가 심는지 구현 때 확인 — 프런트가 처음 받는 곳) → `POST /api/auth/login`(`--header 'Cookie: …' --header 'X-XSRF-TOKEN: …' --post-data <JSON>`) → 응답 머리의 세션 쿠키. **busybox wget 으로 로그인·CSRF 가 되는지는 구현 때 확인.** 안 되면 앱 컨테이너를 `-p 127.0.0.1::8080` 으로 열고(포트는 `docker port` 로 읽는다) 호스트 `curl --cookie-jar` 로 같은 일을 한다(CLAUDE.md 「루프백」).
  4. 사진을 **한 장씩 차례로** `POST /api/admin/pages/media`(`--post-file`, `Content-Type`, 쿠키, CSRF 헤더). 장마다 HTTP 상태와 걸린 시간(요청 전후 시각 — 초 단위밖에 안 되면 그렇게 적는다)을 `$OUT/photos-result.txt` 에. 하나를 보낼 때마다 `docker stats` 표본을 뜬다(`run_ab` 의 표본 꼴).
  5. 뒤: `state`(Running·OOMKilled), 로그의 `OutOfMemoryError` 건수, `/api/health` 상태 코드, `memory.peak`, 로그 끝 40줄(4.2 의 리더 줄·4.3 의 WARN 줄이 든다, `redact` 를 지난다).
- 횟수 제한(관리자 60/분)은 한 회차에 로그인 1 + 사진 여덟이라 걸리지 않는다.
- 업로드 폴더는 컨테이너 안 `/tmp/uploads`(지금 `core_config` 그대로)다. 쓰는 파일은 컨테이너 쓰기 층의 페이지 캐시로 cgroup 메모리에 잡힐 수 있다(추정) — 결과 파일은 장당 수 MB 다.

### 11.2 입력 사진(`scripts/measure-photos.java` 가 만든다)

| 이름 | 형식·크기 | 꼴 | 판정 갈래 |
|---|---|---|---|
| `main` | JPEG 4000×3000 | 휴대폰 크기(목표 3~6 MB)가 되도록 매끈한 색면 + 씨앗 고정 잡음, EXIF 방향 6(세로 사진) | **201 이어야 한다** |
| `icc` | JPEG 4000×3000 | `main` 과 같되 비 sRGB ICC 내장(JDK 의 `ICC_Profile.getInstance(ColorSpace.CS_LINEAR_RGB)` 를 `app2ICC` 로 — 이것으로 `JPEGImageReader:340` 의 변환 갈래를 타는지는 구현 때 확인. 못 만들면 그 사실을 한계로 적는다) | 201 또는 422 — 거부되면 7.2 질문의 근거로 함께 보고(열린 질문 3) |
| `big` | JPEG 6000×4000 | `main` 과 같은 꼴 | 201 또는 422 |
| `w43j`·`w11j` | JPEG 3839×2879·3839×3839 | 같은 꼴 | 201 또는 422(4.3 계산으로는 422) |
| `w43p`·`w11p` | PNG 3839×2879·3839×3839, 8비트 RGBA | 10 MiB 안에 들게 매끈한 색면(압축이 잘 되게) | 201 또는 422 |
| `w11p16` | PNG 3839×3839, 16비트 RGBA | 같은 꼴 | 201 또는 422 |

- 하네스가 보내기 전에 장마다 `≤ 10,485,760` 바이트인지 본다. 넘으면 그 사진은 413 이라 처리 경로를 재지 못한다 — **하네스 실패**(exit 2, 생성기를 고친다).
- 생성기는 측정 앱 `bench/` 와 무관하다(새 파일). 시험 대상이 아니라 입력 도구이고, 맞게 만들었는지는 `photos.txt`(폭·높이·바이트)로 본다.

### 11.3 판정 — `photo_judge`(셸 함수, `tests/measure.test.sh` 가 source)

`photo_judge <부하 뒤 상태> <OOM 건수> <health 상태> <main 상태> <나머지 상태…>` → `PASS` 또는 `FAIL:<사유>`(exit 1).
- 모두 성립해야 PASS: `container_ok`(`true false`), `no_oom`(숫자 0), health `200`, `main` 이 `201`, 나머지가 하나도 빠짐없이 `201` 또는 `422`.
- `main` 이 `422` 면 사유 「4000×3000 이 422 — 7.2 질문」(하네스 실패가 아니라 판정 실패다). `main` 이 다른 값이면 「4000×3000 이 <값>」.
- 유휴 값을 숫자로 못 읽으면 통과로 두지 않는다(기존 7절 6번 꼴 그대로).
- **첫 Red — 고정 입력**(Docker 없음, 함수가 없어 실패부터 본다)

| 입력 | 기대 |
|---|---|
| `true false` `0` `200` `201` `201 422 422 422 422 422 422` | PASS |
| `true true` …(나머지 PASS 꼴) | FAIL(OOMKilled) |
| `false false` … | FAIL(죽음) |
| … OOM `1` | FAIL |
| … OOM `''`·`x` | FAIL(비숫자) |
| … health `000`·`503`·`''` | FAIL |
| … main `422` | FAIL, 사유에 「7.2」 |
| … main `''`(wget 실패) | FAIL |
| … 나머지에 `500`·`413`·`503`·`''` 하나 | FAIL |
| … 나머지가 하나도 없음 | FAIL(사진 수가 모자람 — 목록 길이를 본다) |

### 11.4 횟수와 유휴

- `M7` 3회(`LABEL=core-1c3`), 각각 새 컨테이너.
- 결정 원본 1-C3 기준 「유휴 측정도 다시 한다」: S6·S7 을 `TARGET=core` 로 각 3회(같은 `LABEL`). 1-C 끝(1-C4 뒤) 전체 측정은 따로 남는다.
- `results/core-1c3/` 원본은 **눈으로 훑은 뒤** 커밋한다(로그 끝에 절대 경로·생성 비밀번호가 없는지, `check-public.sh`). 측정 문서 `docs/measure-lightsail.md` 에 「Phase 1-C3 코어 jar 사진 측정」 절을 더한다 — 돌린 것만 적는다.
- 측정이 끝나면 `bench-*` 컨테이너·네트워크·볼륨을 지운다(`./measure.sh clean`).

### 11.5 4000×3000 이 422 일 때 — 과잉 거부와 진짜 모자람을 가른다

- 4.3 계산대로면 사용 중 힙이 약 39.3 MiB 를 넘을 때 거부된다. 그 사용량에는 아직 거두지 않은 쓰레기가 든다(결정 4.4 「오거부가 날 수 있다」).
- 가르는 법(제품 코드에 검사 끄는 스위치를 두지 않는다)
  1. 그 회차 로그의 WARN 줄에서 필요량·가용량·최대 힙을 읽는다.
  2. 같은 시나리오를 한 번 더 `EXTRA_JOPTS='-Xlog:gc:stdout'`(`LABEL=core-1c3-gc`)로 돌려, 업로드 직전의 **`Pause Full` 줄**의 「수거 뒤 힙」만 읽는다. Serial GC 의 젊은 세대 수거(`Pause Young`) 뒤 값에는 옛 세대의 쓰레기가 남아 살아 있는 양을 넘겨 센다. 판정용 회차가 아니라 진단이다(로그 옵션은 메모리를 조금 바꿀 수 있다 — 추정).
  3. `Pause Full` 줄이 있고 `필요량 ≤ 0.8 × (최대 힙 − 수거 뒤 힙)` 이면 **과잉 거부**다 → 7.2 를 묻기 전에 열린 질문 2(검사 방법)를 결정 에이전트가 고른다. `Pause Full` 줄이 있고 식이 성립하지 않으면 **진짜 모자람**이다 → 7.2 질문을 사용자에게 묻는다(결정 원본 7.2 의 문구 그대로). **`Pause Full` 줄이 없으면 「가르지 못함」**이다 — 진짜 모자람으로 읽지 않고, 그 사실과 WARN 줄 숫자를 열린 질문 2 와 함께 결정 에이전트에게 넘긴다.
- OOMKilled(cgroup 이 앱을 죽임)는 힙 검사가 막지 못한다 — 유휴 때 이미 178–180 MiB/180m 이다(측정 문서 확인). 힙이 커지며 RSS 가 늘면 커널이 죽일 수 있다. 그때도 7.2 질문이다(어느 쪽이 났는지 함께 보고).

## 12. 다르게 정한 것 — 결정 원본·원문과

**원문 대조(결정 원본의 「미확인」을 원문으로 확인했다)**
- 작업 로그(결정 4.6 「미확인 — 스펙에서 원문 대조」): D15:722~741 「반드시 기록」 표에 A-310·P-214·사진 올리기가 **없다**(확인). 표의 「공개 화면의 출력을 바꾸는 관리자 변경」(D15:730)은 A-302·A-303·A-212 만 든다. D15:745 「이 표에 없는 SC-5 화면은 기록하지 않는다」의 글자는 SC-5 대상이고 A-310 은 SC-7 이다(D11:223) — SC-7 에 대한 같은 문장은 없다. 그래서 근거는 「표에 없다」까지이고, 결정 4.6 대로 남기지 않는다(사진은 페이지 저장의 기록 `page.update` 에 묻힌다).
- 권한: D19:2933 은 「`page.update` **또는** `page.create`」이지만 D15:115 권한 표는 A-310 을 `page.update` 한 줄에만 적는다(`page.create` 는 A-302 만) — 결정 4.6 의 `page.update` 하나가 D15 와는 같다(확인).
- D11:223 A-310: `/admin/pages/media`, POST, `page.update`, CSRF 있음, SC-7, FR-513·FR-514(확인).
- 메모리 식: 원문 D70:221 은 「펼친 원본 + 결과 세 벌 + 8MB」, 결정 4.4 는 「결과 두 벌」 — 결정 원본을 따른다(4.3). 원문은 `/proc/meminfo`, 여기는 힙이다(결정 그대로).

**결정 원본과 다르게(또는 더해) 정한 것**

| 결정 원본 | 1-C3 스펙 | 이유 |
|---|---|---|
| 4.7 `Cache-Control: private, max-age=31536000, immutable` | 체인 기본 `no-store` 그대로 | 사용자 답 Q22 「캐시 없음(`no-store` 그대로)」을 글자대로. 결정 4.7 은 「`private` 이라 Q22 와 부딪히지 않는다」고 읽었지만 사용자 답이 결정보다 앞선다 — **열린 질문 1(사용자 결정에 닿는다)** |
| 4.4 동시 처리 하나(자리를 언제 잡는지 없음) | 본문을 **읽기 전에** 자리를 잡고, 본문은 메모리 버퍼 | 동시 입력 버퍼가 힙을 채우지 않게. 원본이 디스크에 닿지 않게(4.3) |
| 4.1 ① 415 | 처리기 안에서, 권한 뒤 | 순서를 「권한이 먼저」 한 줄로(2.3) |
| 4.4 「펼칠 크기 × 4」 | 화소당 바이트를 리더 형에서 잰다, 입력 버퍼는 사용 중에 든다 | 16비트 PNG(4.3) |
| 4.2 `ImageIO` | `ByteArrayImageInputStream` 직접 + `setUseCache(false)` | 기본 캐시가 원본을 임시 파일로 쓴다(1절 확인) |
| 3.2 `Image`(`inline:false`·`allowBase64:false`) | 속성 둘·`parseHTML` 은 서버 꼴만·입력 규칙 없음 | 외부 사진 노드·마크다운 사진(1절 확인, 8.1) |
| (m-2 는 1-C3 칸 규칙으로) | 서버 `clean` 이 `<`·`>` 든 `alt` 를 지운다 + 칸이 받지 않는다 | 짝(7절). 정화기를 좁히는 쪽이다 |
| 4.5 1 GiB·4.4 10초(상수) | 기본값은 같고 기동 인자로 바꿀 수 있다 | 디스크·바쁨 독립 시험의 이음매(5.3) |
| (없음) | 메모리 거부 WARN 로그, 기동 때 JPEG 리더 이름 INFO | 측정이 가르고 jar 안 플러그인을 확인하려고(4.2·11.5) |
| (없음) | `ondolithj.upload-dir` 속성으로 `upload.dir` 을 운영 컨텍스트에 넘긴다 | 지금은 닿는 길이 없다(1절 확인) |

**원문과 다른 곳**(결정 원본 4.10 표 그대로 옮긴다 — 형식 jpg·png, 썸네일 없음, 10 MiB 상수, `page.update` 하나, `/api/media/{id}`, 201·Problem Details, 선언 MIME + 내용 판별 + 재인코딩, 링크 `rel`·새 창 없음). 더해 원문과 다른 것: 캐시 `no-store`(원문 `private, …, immutable`), 원본 파일 이름을 응답에 싣지 않음(원문 `name`), 한 요청에 한 장(원문 `file-0`~`file-9`).

## 13. 검증

### 13.1 처리 `PhotoTest`(JUnit, Spring 없음 — 입력은 시험이 ImageIO 로 만든다, 고정 바이너리를 커밋하지 않는다)

- **첫 Red**: `Photo` 가 없어 컴파일 실패 → 껍데기(입력을 그대로 돌려줌)면 아래 「APP1 없음」·「긴 변 1920」·「방향」이 실패하는 것을 본다.
- 정상: 4000×3000 JPEG → JPEG, 긴 변 1920(1920×1440), 1000×800 PNG → PNG 1000×800(축소 없음)이지만 **입력과 바이트가 다르다**(다시 인코딩). PNG 의 투명 화소가 남는다.
- 방향 여덟: 64×32 그림의 네 사분면을 다른 색으로 칠하고, 시험이 APP1 Exif(TIFF 머리 + 방향 태그 하나, 바이트로 만든다)를 SOI 뒤에 끼운다 → 결과의 네 모서리 색과 폭·높이가 방향마다 기대와 같다(JPEG 손실이라 색 거리 허용치). 방향 없음·0·9·깨진 EXIF → 1 로 처리.
- APP1 없음: 결과 바이트에서 마커 `FF E1` 이 없다(마커 단위로 걷는다). 입력의 COM·APPn·EOI 뒤 꼬리에 넣은 `<script>` 표지가 결과에 없다(폴리글롯).
- 형식: 선언 `image/png` + JPEG 내용 → 「형식 불일치」, 선언 `image/jpeg` + PNG 내용 → 같음, GIF 내용 → 같음, 빈 바이트·잡음 → 「읽을 수 없음」.
- **디코드 전 거부 — 순서 증명**: IHDR 에 8000×6000 을 적고 IDAT 은 망가뜨린 PNG → 「화소」(디코드했다면 「읽을 수 없음」). SOF 에 큰 값을 적은 JPEG 도 같다. 정상 머리 + 망가진 본문 + 작은 `available` → 「메모리」(디코드했다면 「읽을 수 없음」).
- 메모리: 같은 사진이 넉넉한 `available` 이면 통과, 필요량 × 5/4 보다 1 작으면 거부(경계). 16비트 RGBA PNG 의 필요량이 같은 크기 8비트의 것보다 크다(화소당 바이트 8 — 「× 4」로 바꾸는 변이면 실패).
- 메타데이터 무시: 큰 `zTXt` 덩어리를 단 PNG 가 처리되고 결과에 그 덩어리가 없다.
- 비 sRGB ICC JPEG 가 처리된다(`ColorConvertOp` 메모리는 구현 때 확인, 4.3).
- 원본이 디스크에 닿지 않는다: 처리 전후 `java.io.tmpdir` 의 `imageio*` 파일 수가 같다(`setUseCache(false)` 와 `ByteArrayImageInputStream` 둘 다 빼는 변이면 실패 — 하나만 빼면 통과할 수 있다, 겹 둘이라서).
- 플러그인: JPEG 리더 클래스가 TwelveMonkeys 것이다.

### 13.2 API `MediaApiTest`(Testcontainers, `AuthFixture` — `--ondolithj.media.min-free`·`--ondolithj.media.wait` 는 이 클래스만 바꾼다)

- 올리기: 편집자 JPEG → 201 `{id, url}`, 행(`uploader_id`·`stored_path` 꼴·`mime_type`·폭·높이·`byte_size` = 파일 크기), 파일 `<upload.dir>/media/YYYY/MM/<id>` 권한 `rw-------`, 폴더 `media`·`YYYY`·`MM` 이 `rwx------`, 월 폴더에 `.up-*.tmp` 없음, 작업 로그가 늘지 않는다.
- **권한이 먼저**(2.3): 익명·`page.create` 만·`admin.access` 없이 `page.update` 만·CSRF 없음 — 원시 소켓으로 `Content-Length: 10485760` 머리만 보내 5초 안에 401·403·403·403, 그 뒤 행 0·파일 0. (Red 를 보는 법: 처리기 첫 줄에서 본문을 읽게 바꾸면 응답이 오지 않아 실패한다.)
- 순서 고정: 익명 + `Content-Type: multipart/form-data` → 401(415 가 아니다), 편집자 + multipart 10 MiB → 415·해석 안 됨(임시 파일 없음), 편집자 + `text/plain` → 415, `image/jpeg;charset=x` → 415.
- 크기: 익명·편집자 모두 `Content-Length` 10 MiB + 1 → 413·보안 헤더 넷(1-C2 m-7 함수), chunked 10 MiB + 1 → 413(2.2 — 500 아님), 정확히 10 MiB 의 잡음 → 422 「읽을 수 없음」(상한이 정상 최대를 막지 않는다). 폼 `application/x-www-form-urlencoded` 10 MiB 를 CSRF 헤더 **없이** → 413(Tomcat 1 MB 폼 상한 — 2.3 의 2), CSRF 헤더 **있게** → 415(해석되지 않는다).
- 다른 경로는 1 MiB 그대로: `POST /api/admin/pages` 2 MiB → 413, `POST /api/admin/pages/media/`·`/api/admin/pages/media;x`·`//api/admin/pages/media` 2 MiB → 413 또는 400(처리기 안 됨), `GET /api/admin/pages/media` 2 MiB 몸통 → 413. 설치 컨텍스트의 같은 경로 2 MiB → 404·본문 안 읽음(`RequestSizeLimitTest` 에).
- 거부(각각 독립): 형식 불일치 422, 화소 422, 디스크 — `min-free` 를 `Long.MAX_VALUE` 로 띄운 문맥에서 503·행 0·파일 0, 바쁨 — `wait=0` 문맥에서 첫 요청이 chunked 본문을 반쯤 보내고 멈춘 사이 둘째 요청이 503, 첫 요청을 마저 보내면 201. 메모리는 13.1(순수 함수 — 처리기가 넘기는 값만 다르다).
- 서빙: 200·바이트가 파일과 같다·헤더 표(6절) 모두·`Cache-Control` 에 `no-store`, 로그인 쿠키 유무로 상태·헤더 이름 집합·바이트가 같고 `Set-Cookie` 없음, `HEAD` 200 본문 없음, 없는 id 404, UUID 아님 404, 대문자 uuid 200, 행은 있고 파일이 없으면 404, `/api/media/{id}/thumb` 404.
- DB 둑: `stored_path` 에 `media/../../etc/passwd`·`/abs`·`media/2026/11/X` 를 직접 넣으면 CHECK 위반, `mime_type` `image/svg+xml` 도.
- 기동 점검: 새 처리기 둘이 표시를 가진다(`GuardCheckTest` 그대로 통과), `ReauthTargetsTest` 의 목록에 없다.
- `OpenApiFileTest`: 새 경로 둘·요청 몸통 두 미디어 형.

### 13.3 정화기 `RichTextTest`

- 9.2 의 새 줄(벡터 표 전체 시험이 돈다), `editor.json` 새 줄의 `clean(editor) == editor`. 멱등(`clean(clean(x))`)은 기존 시험이 새 줄도 돈다.

### 13.4 프런트·E2E

- Vitest `RichEditor.test`: `canUpload` 가 없으면 「사진」 단추가 없다, 10 MiB + 1 파일·`image/gif` 파일은 요청 없이 안내, 201 이면 `img[src=url]` 이 들어가고 대체 글 칸 값이 `alt`, 422 `detail` 이 알림에, 413 은 고정 문구, 대체 글 `<` → 칸 오류·`aria-invalid`·사진 그대로, 사진을 고르고 「대체 글 적용」이면 `alt` 가 바뀐다, 고른 사진 없이 적용 → 안내, 9.1 짝 줄·불변식. `PageEditPage.test`: `page.update` 가 없으면 단추가 없다.
- E2E(빌드 산출물 + CSP, `e2e/editor.spec.ts`)
  1. **올려서 공개까지**(완료 기준 1·7): 설치 → 로그인 → 새 페이지 → 사진 파일(브라우저 캔버스 `toBlob('image/jpeg')` 로 만든 바이트를 `setInputFiles({ buffer })` — 고정 파일 없음) → 편집기의 `img` 가 로드된다(`naturalWidth > 0`) → 대체 글 → 만들기. 저장 요청 `body_html` 과 상세 응답이 바이트까지 같다 → 발행(미리보기에 사진) → 새 비로그인 문맥에서 `/{슬러그}` 의 사진이 로드되고 그 응답 헤더가 6절 표와 같다. 모든 문맥의 받지 않은 CSP 위반 0(m-6 의 사진 판정).
  2. **붙여넣기**: `data:`·외부·`/api/media/<없는 uuid>` 사진이 든 HTML → 편집기에 남는 것은 마지막 하나뿐이고 `img-src` 위반 0. 기존 붙여넣기 시험(벡터 줄마다)은 불변식이 9.1 로 바뀐다.
  3. **마크다운 입력**: `![a](https://evil.example/x.png) ` 를 치면 사진이 생기지 않는다(입력 규칙을 켜면 실패).
  4. **파일 끌어 놓기·붙여넣기**(8.4 의 구현 때 확인): `DataTransfer` 에 파일만 넣어 `drop`·`paste` → 주소가 그대로·사진 없음·위반 0. 실패하면 8.4 의 막기를 넣고 이 시험이 Red→Green 이 된다.
  5. **공개 묶음**(10절): 표지 검사와 반대 단언.
  6. 기존 시험 모두 위반 0(받은 예외는 각 시험의 `allow`).

### 13.5 셸·측정

- `tests/measure.test.sh`: 11.3 의 고정 입력 표(먼저 실패). `scenario M7` 이 S7 과 같은 칸을 낸다, `M7` 에 `TARGET` 이 `core` 가 아니면 하네스 실패(함수로 뗄 수 있으면 고정 입력, 아니면 실행부라 측정에서 본다).
- `tests/html-sinks.test.sh`: 새 파일 없음, `RichEditor.tsx` 가 금지 이름을 쓰지 않는다(그대로 통과).
- 측정: 11절. 완료 보고에 `M7` 3회의 판정·장마다 상태·시간·`memory.peak`, S6·S7 core 유휴. **이 스펙을 쓰는 지금 모두 미실행.**

## 14. D86 대조 — 1-C3 행

| D86 | 1-C3 에서 |
|---|---|
| 1.12 프록시 뒤 IP | **미해결 그대로 — Phase 4 배포 전 필수.** 새 쓰기 경로(올리기)가 생겼다. 관리자 횟수 제한이 IP 로 세는데 프록시 뒤면 모두 같은 IP 다 |
| 2.1 처리기 권한·기동 점검 | 올리기 `@AdminPermission(PAGE_UPDATE)`, 서빙 `@PublicApi`(관리자 경로 밖). 화면의 `can` 숨김은 편의 |
| 2.5 대량 할당 | 몸통이 바이트뿐이다. 이름·경로·크기를 받지 않는다 |
| 2.7 `{id}` 는 uuid 만 | 서빙 경로 변수 `UUID`, 형식이 틀리면 404 |
| 2.8 관리자 60/분 | 올리기 경로에 그대로 |
| 3.1 CSRF | 올리기에 그대로(SPA 헤더). 서빙은 GET |
| 3.6 리치 텍스트 정화 | `img` 는 1-C1 그대로(`/api/media/<소문자 uuid>` 만), `alt` 에 `<`·`>` 면 지움(7절) |
| 3.7 보안 헤더 | 사진 응답에 체인 헤더 그대로 + `Content-Disposition: inline`·CORP. 413(처리기 갈래 포함)에도 헤더 |
| 3.8 CSP | `img-src 'self'` 를 넓히지 않는다(`blob:`·`data:` 없음 — 미리보기도 서버 주소). 편집기 `parseHTML` 이 외부 사진을 붙은 DOM 에 올리지 않는다(8.1) |
| 3.10 오류가 내부를 말하지 않는다 | 거부 문구는 코드 상수. 경로·예외 이름을 싣지 않는다. WARN 로그의 숫자는 서버 로그에만 |
| 4.1 SQL 바인딩 | `INSERT`·`SELECT` 모두 `JdbcClient.param` |
| 4.5 업로드(허용 목록·매직바이트·`YYYY/MM/<uuid>`) | 선언 MIME 허용 목록 + 내용으로 고른 리더 + 다시 인코딩, `media/YYYY/MM/<uuid>`. 사진은 원문 P-213 처럼 `inline`(첨부의 `attachment` 와 다르다), 부모 권한 재확인 없음(사용자 답) |
| 4.8 본문 상한 | 올리기 한 경로 10 MiB, 나머지 1 MiB 그대로. 처리기 안 초과도 413 |
| 4.14 0600·0700 | 5.2 |
| 4.17 S3 | 해당 없음(FR-717, Phase 6) |
| 7.1 요청당 고정 질의 수 | 올리기: `INSERT` 1(세션·권한 읽기는 다른 관리자 요청과 같다). 서빙: `SELECT` 1, 세션 읽기 없음 |

## 15. 위험

| 위험 | 대응 |
|---|---|
| 180m 에서 4000×3000 이 과잉 거부되거나 cgroup 이 앱을 죽인다 | 11.5 로 가른다. 진짜 모자람이면 7.2 질문, 과잉 거부면 열린 질문 2 |
| 긴 변 1921~3839 의 사진이 4000×3000 보다 먼저 거부된다(4.3 계산) | 완료 기준 안이다. 편집자에게는 이상해 보인다 — 열린 질문 2 의 (라), 7.2 (가) 띠 읽기가 함께 푼다 |
| JPEG 디코더가 네이티브 코드로 신뢰하지 않는 입력을 읽는다(추정) | 디코드 전 상한·한 번에 하나·JDK 패치 판. 없애지 못한다 |
| 느린 본문이 처리 자리를 쥔다 | 다른 업로드만 503, 앱은 산다. `page.update` 로그인 사용자만 닿는다(4.3) |
| `no-store` 라 사진을 볼 때마다 다시 내려받는다(대역·디스크 읽기) | 열린 질문 1. 공개 API 횟수 제한은 없다 — Phase 4 앞단 |
| 탈취된 편집자 계정이 분당 60장을 올린다 | 남은 공간 1 GiB 검사가 DB 를 지키고 업로드만 멈춘다(결정 8절) |
| 사진 공개 범위(사용자 답 (가)) — 초안·지운 페이지의 사진도 uuid 로 열린다 | 사용자가 받아들인 대가다. 고아 사진은 남는다 |
| 행 넣기 실패 뒤 파일 지우기를 시험하지 못한다 | 한계. 코드 읽기로 본다 |
| 실행 jar 에서 TwelveMonkeys 를 못 찾으면 CMYK·ICC JPEG 처리가 달라진다(EXIF 는 직접 읽어 영향 없음) | 4.2 기동 로그 줄, `M7` 로그로 확인 |
| 공개 chunk 여유 약 2.2 kB | 10절 — 공개 JS 는 늘지 않을 것(추정). 경고가 나면 멈추고 1-C2 처분대로 |
| **Linux(CI) 실행이 아직 없다**(1-C2 까지 macOS 로컬) | PR CI 가 처음이다. 측정은 Docker(linux/arm64)라 Linux 다 |

검토 초점(시험이 다루지 않지만 사람이 쓸 때 문제가 될 것)
1. 대체 글을 비운 채 넣을 수 있다 — 화면 낭독기 사용자에게 사진이 「이미지」로만 읽힌다.
2. 편집 화면에서 지운 사진도 주소가 살아 있다(고아). 「지웠으니 안 보인다」로 오해할 수 있다.
3. 「줄여서 올려 주세요」가 나는 크기를 편집자가 미리 알 길이 없다(서버 힙 상태에 따라 다르다).

## 16. 구현 때 확인

- openapi-fetch 요청별 `bodySerializer`(3.2) · Tiptap 3 `parseHTML` `getAttrs` 의 거절 꼴(8.1) · `Image.extend` 의 `addAttributes` 꼴.
- `createDirectories` 가 만든 모든 단계에 0700 · umask(5.2).
- MVC `InputStream` 인자가 본문을 읽지 않는다(2.3 의 4 — 원시 소켓 시험이 본다) · `HEAD` · `StrictHttpFirewall` 이 `;`·`//` 를 막는 상태 코드.
- 실행 jar 의 ImageIO 플러그인(4.2) · 비 sRGB ICC 변환의 메모리와 측정 입력 만들기(4.3·11.2) · TwelveMonkeys 라이선스.
- busybox wget 로그인·CSRF, `XSRF-TOKEN` 을 심는 경로, `$2y$` BCrypt(11.1) · busybox `date` 의 시간 해상도.
- 파일 끌어 놓기·붙여넣기의 브라우저 기본 동작(8.4).
- 9.1 의 실제 편집기 출력(E8·E11·E12·E14·E15·E1-사진).
- 공개 chunk 크기(10절).

## 17. 다른 문서에서 고칠 것 (이 커밋은 스펙 파일 하나만 더한다)

- `docs/decisions.md`: 새 절 「Phase 1-C3 스펙」(정한 것 — 2.3 순서, 4.3 자리·버퍼, 6절 `no-store`, 7절 `alt`, 11절 `M7`; 원문 대조 결과; 열린 질문 셋). 「1-C1 최종 검토」 표 m-2 의 갈 곳에 「1-C3 스펙 7절」.
- `RequestSizeLimit.java` 머리의 `ponytail:` 줄(2.1), `application.properties` 의 multipart 주석은 그대로(사실이 같다).
- `docs/measure-lightsail.md`: 측정을 돌린 뒤에만 절을 더한다(11.4).
- `CLAUDE.md` 의 측정 규칙에 JDK 이미지가 이미 있다(빌드 `eclipse-temurin:25-jdk`) — 고치지 않는다.

## 18. 열린 질문 — 결정 에이전트가 고른다 (추천 없음)

1. **사진 응답의 캐시 헤더** — ⚠ **사용자 결정(Q22)에 닿는다.** 스펙은 (가)로 썼다.
   - (가) 체인 기본 `no-cache, no-store, max-age=0, must-revalidate` 그대로(사용자 답 Q22 를 글자대로). 비용: 사진이 든 페이지를 열 때마다 사진을 다시 내려받는다 — Lightsail 대역·디스크 읽기·방문자 데이터. 코드 0줄.
   - (나) `private, max-age=31536000, immutable`(결정 4.7·원문 D12:189). 비용: Q22 의 「캐시 없음」을 사진에서 다르게 읽는 것이라 **사용자에게 다시 물어야 한다**. 처리기에서 헤더를 달고 Spring Security 가 덮어쓰지 않는지 시험 한 줄. 나중에 사진 지우기를 만들어도 이미 본 브라우저에는 사본이 1년 남는다. CloudFront 는 `private` 이라 캐시하지 않는다(결정 4.7, 추정).
2. **(조건부 — 11.5 에서 4000×3000 이 과잉 거부로 판정될 때만) 메모리 검사의 「사용 중」을 어떻게 재나**
   - (가) 결정 그대로(`totalMemory − freeMemory`). 비용: 쓰레기를 사용 중으로 세어 정상 사진이 거부된다 → 7.2 를 사용자에게 묻게 된다.
   - (나) 거부하기 직전에 `System.gc()` 한 번 뒤 다시 잰다. 비용: 거부 직전마다 전체 수거 한 번(Serial GC, 90 MiB 힙 — 멈춤 시간은 재지 않았다). 명시 GC 는 흔히 피하는 꼴이다. 코드 몇 줄.
   - (다) 힙 풀의 「마지막 수거 뒤 사용량」(`MemoryPoolMXBean.getCollectionUsage`)으로 잰다. 비용: 마지막 수거 뒤에 잡힌 메모리를 세지 않아 덜 세는 쪽으로 틀릴 수 있다(OOM 위험이 늘어난다). 코드 몇 줄.
   - (라) 축소 샘플링을 `ceil(긴 변 / 1920)` 으로 바꿔 늘 1920 이하로 펼친다. 비용: 결과가 1920 보다 작아질 수 있다(예: 긴 변 3000 → 1500). 원문 「긴 변 1920px」에서 멀어진다. 대신 15절의 「더 작은 사진이 먼저 거부」가 사라진다. 한 줄.
3. **비 sRGB ICC 4000×3000(`icc`)이 거부될 때 완료 기준 실패로 보나**
   - (가) 보지 않는다 — 완료 기준은 결정 원본 문구 그대로 「4000×3000 JPEG」(`main`)만 필수, `icc` 는 결과를 보고한다. 비용: 휴대폰(Display P3) 사진이 실제로는 거부되는데 「통과」로 적힐 수 있다.
   - (나) 본다 — `icc` 도 201 이어야 PASS. 비용: 기준이 결정 원본보다 엄격해진다. 측정 입력을 만들지 못하면(11.2) 이 기준을 확인할 수 없어 「미실행」이 된다.

사용자 결정에 닿는 것: **열린 질문 1(Q22)** 하나. 7.2(512MB 에서 휴대폰 사진)는 결정 원본이 이미 정한 조건부 사용자 질문이고, 측정 뒤 조건이 서면 그 문구로 묻는다. 그 밖(형식 좁힘·썸네일 없음·`alt` 규칙·순서)은 승인된 결정을 뒤집지 않는 좁힘이다.
