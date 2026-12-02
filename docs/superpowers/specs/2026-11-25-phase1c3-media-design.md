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
6. **180m 측정 `M7`**(11절): S7 조건(앱 180m, J2)에서 코어 jar 가 JPEG 4000×3000(`main`)·비 sRGB ICC 4000×3000(`icc`)·3264×2448(`p8m`)·2560×1920(`p5m`) 넷을 **모두 201·긴 변 1920** 으로 처리하고(18절 3·4 결정 — 결정 원본의 「4000×3000 하나」보다 엄격), 앱 컨테이너가 살아 있고 `OOMKilled=false`, 로그의 `OutOfMemoryError` 0건, 처리 뒤 `/api/health` 200. 나머지 측정 사진은 201(긴 변 1920)이나 422(「줄여서 올려 주세요」)이고 어느 쪽이든 죽지 않는다. 3회 모두. 유휴(S6·S7 `TARGET=core`)도 다시 잰다.
7. m-2: 편집기 출력 = 서버 `clean` 출력 = DOMPurify 출력이 `alt` 가 든 줄에서도 성립한다(9절).
8. 방문자가 공개 화면에서 내려받는 JS 에 업로드 코드 표지(`/api/admin/pages/media`)가 없고, 관리 편집 화면 JS 에는 있다. 빌드에 500 kB 경고가 없다(10절).

작업 순서(계획의 뼈대 — 측정을 앞당긴다, 18절 5 결정. 1-C2 IME 관문과 같은 꼴): ① **ICC 탐침**(11.2 `icc` — JDK 만으로 비 sRGB ICC JPEG 를 만들 수 있는지, 그 입력이 `JPEGImageReader` 변환 갈래를 타는지. TwelveMonkeys 는 아직 `pom.xml` 에 없으니 스크래치 클래스패스로) → ② 의존성·V6·`upload.dir` 연결 → ③ 처리 `Photo`(순수 함수, 첫 Red 가 가장 많다) → ④ 요청 크기 필터 경로 행·**최소** 올리기 API·저장 → ⑤ `measure.sh` `M7`·판정 셸 시험 → ⑥ **측정 관문**: `M7` 3회 + 진단 1회(11.4·11.5). FAIL 「7.2」 면 멈추고 7.2 를 사용자에게 묻는다(18절 4) → ⑦ 서빙 API·OpenAPI → ⑧ 정화기 `alt`(m-2) → ⑨ 편집기 `Image`·사진 단추·짝 시험 → ⑩ E2E·공개 묶음 → ⑪ 마지막 jar 로 `M7` 3회·유휴 S6·S7 다시(⑥ 뒤 코어가 바뀌었다 — CLAUDE.md 「기능을 붙이면 다시 잰다」) → ⑫ D86 대조.

## 1. 기술

| 항목 | 선택 | 근거(확인) |
|---|---|---|
| JPEG 리더·EXIF | **`com.twelvemonkeys.imageio:imageio-jpeg` 3.15.3** 하나를 `pom.xml` 에 판 고정으로 더한다 | Maven Central `maven-metadata.xml` 의 `<latest>`·`<release>` 가 3.15.3(`lastUpdated` 2026-10-06), 결정 원본의 판 그대로 최신 GA 다. 스크래치 POM 으로 푼 의존 나무: `imageio-core`·`imageio-metadata`·`common-lang`·`common-io`·`common-image` 다섯(모두 3.15.3, compile). 라이선스: `imageio-jpeg`·`imageio` POM 에 `<licenses>` 가 없고 parent POM 에 `The BSD License` 로 적혀 있다(구현 Task 1 에서 확인) |
| PNG | JDK ImageIO(새 의존 없음) | 받아 본 세 jar(`imageio-core`·`metadata`·`jpeg`)에 `png` 가 든 항목이 0이고, `imageio-jpeg` 의 리더 SPI 는 `JPEGImageReaderSpi` 하나다(`unzip -l` 확인). `common-*` 셋은 받지 않았다 — 그쪽에 PNG 리더가 없다는 것은 추정 |
| 편집기 사진 | **`@tiptap/extension-image` 3.35.0**(`package-lock.json`, 판 고정) | npm `latest` 3.35.0(2026-11-20), peer `@tiptap/core` 3.35.0 뿐 — 이미 있는 Tiptap 다섯과 같은 판. 새로 드는 패키지는 이것 하나(추정 — 넣을 때 lock 차이로 센다) |
| 새 서버·프런트 의존 그 밖 | 없음 | |

- **OSV**(`api.osv.dev/v1/querybatch`, 2026-11-25): 일곱(TwelveMonkeys 여섯 3.15.3 + `@tiptap/extension-image@3.35.0`) 모두 0건. `imageio-jpeg` 를 판 없이 물은 이력도 0건. 조회 꼴: `{"queries":[{"package":{"ecosystem":"Maven","name":"com.twelvemonkeys.imageio:imageio-jpeg"},"version":"3.15.3"}, …]}` 를 POST. **넣기 직전에** 그때의 최신 GA 와 같은 조회를 다시 한다(계획의 Global Constraints).
- 판 확인 명령: `curl -s https://repo1.maven.org/maven2/com/twelvemonkeys/imageio/imageio-jpeg/maven-metadata.xml`, `npm view @tiptap/extension-image version`.

배포 소스·실행에서 확인한 것 — 2·4·8절이 이것에 기댄다:
- **180m 컨테이너의 기본 최대 힙**: 측정 이미지(`eclipse-temurin:25-jre`, `measure.sh` 의 다이제스트, `openjdk 25.0.5.1`, linux/arm64)를 `--memory=180m --cpus=1` 로 띄워 `-XX:+PrintFlagsFinal` → `MaxHeapSize = 94371840`(90 MiB, ergonomic), `MinRAMPercentage = 50`, `UseSerialGC = true`. J2 옵션(`-Xss512k -XX:TieredStopAtLevel=1`)을 더해도 같다. 결정 4.4 의 「약 90 MB(추정)」가 맞았다.
- **ImageIO 캐시**: JDK 25 의 `ImageIO.getUseCache()` 기본값은 `true`(jshell 확인). TwelveMonkeys `imageio-core` 는 `META-INF/services/javax.imageio.spi.ImageInputStreamSpi` 에 `BufferedInputStreamImageInputStreamSpi` 를 올리고, 이것은 `useCacheFile` 이면 `FileCache`(임시 폴더의 파일)로 되감기 캐시를 만든다(소스 46~56행). 즉 **`ImageIO.createImageInputStream(InputStream)` 은 원본 바이트(EXIF 포함)를 임시 폴더에 쓴다.**
- `ByteArrayImageInputStream`(`com.twelvemonkeys.imageio.stream`, `public final`, 생성자 `(byte[])`)은 있지만 그 SPI(`ByteArrayImageInputStreamSpi`)는 services 파일에 **없다** — `ImageIO.createImageInputStream(byte[])` 로는 얻지 못하고 직접 만든다.
- EXIF: `JPEGSegmentUtil.readSegments(ImageInputStream, int marker, String identifier)`, `EXIFReader.read(ImageInputStream)` → `Directory`, `TIFF.TAG_ORIENTATION = 274`(모두 `public`). **구현은 `EXIFReader` 가 아니라 `TIFFReader` 로 읽는다** — 3.15.3 에서 `EXIFReader` 는 `@Deprecated` 이고 TwelveMonkeys 자신도 `parseExif` 에서 `TIFFReader` 를 쓴다(APP1 `data()` 는 `Exif\0` 뒤라 채움 1바이트를 건너뛴다).
- TwelveMonkeys `JPEGImageReader` 는 JDK 의 JPEG 리더를 `delegate` 로 감싼다(128~138행). 내장 ICC 가 sRGB 가 아니면 `ColorConvertOp` 로 바꾼다(340·423~453행) — 휴대폰의 Display P3 가 sRGB 로 바뀐다는 결정 4.2 의 「구현 때 확인」은 소스로는 닫혔다(동작은 추정, 13.1 시험). 이 변환이 펼친 크기만큼 한 벌 더 잡는지는 **구현 때 확인**(4.3) → 확인함: 대상 그림과 원 래스터 두 벌이 함께 산다(소스 417·498행). 띠 읽기에서는 띠 크기만큼이다(4.4.3).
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

`Photo.process(byte[] in, String declared, LongSupplier available, Path out)` → `Ok(String mime, int width, int height, long bytes)` 또는 `Bad(사유)`. `out` 은 처리기가 만든 0600 임시 파일(5.2)이고, 결과는 거기에 바로 쓴다 — 인코딩 결과가 힙에 머물지 않는다(아래 9). Spring·시계를 모른다 — 메모리·형식·EXIF 시험이 HTTP 없이 시험의 임시 폴더로 돈다(13.1). `available` 은 처리기가 넘기는 가용량 공급자(`Runtime` 식, 4.3)다 — `Photo` 가 검사 때 부르고, 검사가 실패하면 `System.gc()` 뒤 한 번 더 부른다. 메모리 거부의 시험 이음매다.

### 4.1 단계

> 구현 결과(2026-12-02, 1-C3 최종 검토 I-1·I-2·m-3·m-4): 메모리 검사 앞, 디코드 전에 JPEG 표지를 훑는다 — SOS 가 100 개를 넘으면 「읽을 수 없음」(길이 2 미만 세그먼트가 있으면 훑기가 멈춰 셈이 꺼지므로 그런 파일도 거부한다), 점진식·비 인터리브면 힙 밖 계수 버퍼(SOF 성분 표본으로 센 값)를 필요량에 더한다. PNG 는 JDK 리더의 원본 폭 줄 버퍼 셋을 필요량에 더한다. 디코더가 삼킨 예외는 클래스 이름만 WARN 「사진 거부(읽기): <예외 클래스>」 한 줄로 남긴다.

> 2026-12-02(사용자 결정 7.2): **3단계의 `setInput(iis, true, true)` 는 `(iis, false, true)` 로, 5~8단계는 4.4 가 대체한다**(띠로 읽는다). 아래 문장은 그 전의 판이다.

1. 입력 스트림: `new ByteArrayImageInputStream(in)`(TwelveMonkeys). **`ImageIO.createImageInputStream` 을 쓰지 않는다** — 기본 `useCache=true` 라 원본(EXIF 포함)이 임시 폴더 파일로 써진다(1절 확인). 그 경로를 다른 곳이 열지 않게 `ImageIO.setUseCache(false)` 도 처리기 빈 생성자에서 한 번 부른다(겹 둘).
2. 리더 고르기: `ImageIO.getImageReaders(iis)` 의 첫 리더(**내용으로** 고른다). 없으면 「읽을 수 없음」. 리더의 `getFormatName()` 을 소문자로 `jpeg`·`png` 로 보고, 선언 형식과 다르면 「형식 불일치」. 둘 다 아니면(GIF·BMP 등) 「형식 불일치」.
3. 헤더만: `reader.setInput(iis, true, true)`(메타데이터 무시 — PNG `zTXt`·`iCCP` 폭탄을 펼치지 않는다). `getWidth(0)`·`getHeight(0)` 의 곱(long)이 40,000,000 을 넘으면 「화소」.
4. JPEG 만: EXIF 방향값. `JPEGSegmentUtil.readSegments(별도 ByteArrayImageInputStream, JPEG.APP1, "Exif")` → `TIFFReader`(1절 — 구현은 `EXIFReader` 가 아니다) → `TAG_ORIENTATION`. 없거나 1~8 밖이면 1. 읽다가 예외가 나면 1(방향을 버릴 뿐 거부하지 않는다 — 깨진 EXIF 의 휴대폰 사진, 추정).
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

> 2026-12-02(사용자 결정 7.2): **필요량 식·「결과 두 벌」·「계산 — 180m」 표·gc 뒤 문턱·「긴 변 1921~3839 구간이 먼저 거부된다」 단락·ICC 「한 벌 더」 문장은 4.4 가 대체한다.** 가용량 식·검사 순서(gc 뒤 다시 재기)·여유 5분의 4·8 MiB·축소 샘플링 `floor`·동시성(처리 자리 하나)은 그대로다. 아래 문장은 그 전의 판이다.

- 가용량 `available = maxMemory − (totalMemory − freeMemory)`(처리기가 `Runtime` 에서 이 식을 재는 공급자를 넘긴다). **이미 읽은 입력 버퍼(≤ 10 MiB)는 `totalMemory − freeMemory` 안에 들어 있다** — 식에 따로 더하지 않는다.
- 필요량 = 펼칠 화소 × **화소당 바이트** + 결과 화소 × 4 × 2 + 8 MiB. 검사: 필요량 ≤ 가용량 × 4/5 면 통과.
- **검사 순서(18절 2 결정 — (가)+(나))**
  1. 공급자를 불러 검사한다. 통과하면 그대로 디코드한다 — **gc 를 부르지 않는다**(업로드마다 전체 수거를 하지 않는다).
  2. 실패하면 `System.gc()` 를 한 번 부르고 공급자를 **다시 불러** 같은 식으로 한 번 더 검사한다. 통과하면 디코드한다.
  3. 그래도 실패하면 펼치기 전에 「메모리」 → 422 「사진이 너무 큽니다. 줄여서 올려 주세요」.
  - 검사식·여유 5분의 4·축소 샘플링(`floor`, 4.1 의 5)은 그대로다. 그래서 결과는 늘 **긴 변 1920(원본이 더 작으면 원본) 아니면 422** 다 — 힙 상태가 바꾸는 것은 통과 여부뿐이고 저장 크기는 바꾸지 않는다.
  - Serial GC(1절 확인 — 180m 의 ergonomic 선택)에서 `System.gc()` 는 전체 수거라 두 번째 값은 거의 살아 있는 양만 센다(추정 — 진단 회차의 `Pause Full (System.gc())` 줄이 본다, 11.5).
  - **조건**: JVM 옵션에 `-XX:+DisableExplicitGC` 가 있으면 `System.gc()` 는 아무 일도 하지 않고 2 는 1 과 같은 값을 다시 잰다 — 검사가 (가) 하나로 돌아간다(죽지는 않고 쓰레기 때문에 거부가 늘 뿐). `measure.sh` 의 J2(`-Xss512k -XX:TieredStopAtLevel=1`)와 저장소 문서에는 이 옵션이 없다(grep 확인). `EXTRA_JOPTS` 나 설치처의 JVM 옵션으로 들어오면 같은 일이 난다.
  - 버린 안: (다) `MemoryPoolMXBean.getCollectionUsage` — 마지막 수거 뒤에 잡힌 메모리를 세지 않아 덜 센다. 넷 가운데 OOM 쪽으로 틀리는 유일한 안이다. (라) 축소 샘플링 `ceil(긴 변/1920)` — 1920 미만으로 저장한다. 요청서 `request-core.md:163` 「사진: 긴 변 1920px 로 줄이고」의 목표값과 다르고, 같은 사진이 힙 상태에 따라 다른 크기로 저장된다. **사용자 몫** — 7.2 를 물을 때 선택지 「거부 대신 낮춰 저장」으로 올린다(18절 2).
  - 화소당 바이트는 4 로 고정하지 않는다. `reader.getImageTypes(0)` 의 첫 형에서 `밴드 수 × 표본 비트 / 8` 로 잰다(16비트 RGBA PNG 는 8). 결정 4.4 의 「× 4」는 8비트 RGBA 를 가정했다 — 16비트 PNG 를 4 로 세면 절반을 놓친다(13.1 시험).
  - 결과 두 벌 = 축소 결과 + 방향 반영 결과. 원문은 「결과 세 벌」(D70:221)이었다 — 결정 원본의 두 벌을 따른다(12절).
  - 비 sRGB ICC 의 `ColorConvertOp` 가 펼친 크기만큼 한 벌 더 잡는지는 구현 때 확인한다(1절). 잡으면 그 경우에 펼친 크기를 한 번 더 센다 — 고정 입력 시험(13.1)과 `M7` 의 ICC 사진이 본다.
- 처리기는 거부할 때 WARN 한 줄을 남긴다: 필요량·gc 앞 가용량·gc 뒤 가용량·`maxMemory`(바이트 숫자만 — `Bad` 가 숫자를 싣는다). 측정이 거부의 크기를 읽는 데 쓴다(11.5).
- **계산 — 180m(최대 힙 94,371,840 바이트, 1절)에서**

| 사진 | s | 펼칠 크기 | 펼칠 × 4 | 결과 × 4 × 2 | + 8 MiB | 필요량 | 통과에 필요한 가용량(÷ 0.8) |
|---|---|---|---|---|---|---|---|
| JPEG 4000×3000 | 2 | 2000×1500 | 12,000,000 | 1920×1440 → 22,118,400 | 8,388,608 | **42,507,008** | 53,133,760 |
| JPEG 4000×3000 비 sRGB ICC — 변환이 펼친 크기만큼 한 벌 더 잡을 **때만**(구현 때 확인) | 2 | 2000×1500 | 12,000,000 × 2 = 24,000,000 | 22,118,400 | 8,388,608 | 54,507,008 | 68,133,760 |
| JPEG 6000×4000 | 3 | 2000×1334 | 10,672,000 | 1920×1281 → 19,676,160 | 8,388,608 | 38,736,768 | 48,420,960 |
| JPEG 3264×2448 | 1 | 원본 | 31,961,088 | 1920×1440 → 22,118,400 | 8,388,608 | 62,468,096 | 78,085,120 |
| JPEG 2560×1920 | 1 | 원본 | 19,660,800 | 1920×1440 → 22,118,400 | 8,388,608 | 50,167,808 | 62,709,760 |
| JPEG·PNG 3839×2879 | 1 | 원본 | 44,209,924 | 1920×1440 → 22,118,400 | 8,388,608 | 74,716,932 | 93,396,165 |
| JPEG·PNG 3839×3839 | 1 | 원본 | 58,951,684 | 1920×1920 → 29,491,200 | 8,388,608 | 96,831,492 | 121,039,365 |

  - > 구현 결과(2026-12-02): 이 표는 색 JPEG 도 화소당 4바이트로 센 값이다. 실제 코드는 위 규칙대로 `getImageTypes(0)` 첫 형에서 잰다 — TwelveMonkeys 의 색 JPEG 첫 형이 `TYPE_3BYTE_BGR` 라 **3** 이다(4000×3000 의 필요량이 표보다 3,000,000 바이트 작다). 표에 맞춰 4 로 바꾸지 않았다. 표 전체는 4.4.3 이 대체했다.
  - 4000×3000 이 통과하려면 검사 순간의 사용 중 힙(입력 버퍼와 **아직 거두지 않은 쓰레기** 포함)이 94,371,840 − 53,133,760 = **41,238,080 바이트(약 39.3 MiB) 이하**여야 한다. 첫 검사에서 넘으면 gc 뒤 다시 잰다 — 그때의 사용 중은 살아 있는 양(입력 버퍼 포함)에 가깝다(추정).
  - **gc 뒤 통과의 문턱 — 계산**(문턱 = 94,371,840 − 통과에 필요한 가용량, Full GC 뒤 사용 중 힙 `H` 가 이 이하면 2 에서 통과한다. `H` 에는 그 사진의 입력 버퍼가 든다)
    - 6000×4000: 94,371,840 − 48,420,960 = 45,950,880(약 43.8 MiB)
    - 4000×3000: 41,238,080(약 39.3 MiB)
    - 2560×1920: 94,371,840 − 62,709,760 = 31,662,080(약 30.2 MiB)
    - 4000×3000 ICC(한 벌 더 잡을 때): 94,371,840 − 68,133,760 = 26,238,080(약 25.0 MiB)
    - 3264×2448: 94,371,840 − 78,085,120 = 16,286,720(약 15.5 MiB)
    - 3839×3839: 필요량 96,831,492 가 0.8 × 94,371,840 = 75,497,472 를 넘어 `H` 와 무관하게 늘 422
    - 3839×2879: 94,371,840 − 93,396,165 = 975,675(약 0.9 MiB) — 입력 버퍼만으로 넘어 사실상 늘 422
    - `H` 는 재지 않았다. 진단 회차가 잰다(11.5) — (나)로 구제되는 범위가 그 숫자로 정해진다. 어느 사진이 통과할지는 예측하지 않는다.
  - 긴 변 3839 는 4:3 도 정사각형도 **필요량이 최대 힙에 가깝거나 넘어 늘 거부된다**(계산). 완료 기준 6 은 「처리 또는 거부, 죽지 않음」이라 기준 안이다.
  - 그 결과 **긴 변 1921~3839 구간의 사진이 4000×3000 보다 먼저 거부된다**(`s=1` 이라 원본을 다 펼친다). 예: 3264×2448(800만 화소 휴대폰) 필요량 62,468,096 → 통과에 가용량 78,085,120 바이트가 든다(최대 힙 94,371,840 — 사용 중이 약 15.5 MiB 이하여야 한다, 계산). 사용 중 힙이 약 40 MB 라면 4:3 사진은 긴 변 약 2,080 부터 거부된다(추정 계산 — 3L² + 30.5 MB ≤ 0.8 × 54 MB). 편집자에게는 「더 작은 사진이 거부된다」로 보인다 — 15절. 이 구간의 흔한 사진 둘(3264×2448·2560×1920)을 `M7` 필수 입력으로 넣었다(11.2, 18절 4). (라)는 채택하지 않았다(위 「버린 안」).
- **동시성**: 처리 자리 `Semaphore(1, fair)` — 처리기 필드 하나. `tryAcquire(10초)` 를 **본문을 읽기 전에** 하고(2.3 의 8), 읽기·처리·저장이 끝나면 `finally` 에서 놓는다.
  - 이유: 본문을 먼저 읽으면 동시 요청마다 10 MiB 가 힙에 쌓인다. 90 MiB 힙에서 편집자 다섯이 동시에 올리면 그것만 50 MiB 다(계산). 자리를 먼저 잡으면 힙의 입력 버퍼는 늘 하나다.
  - 대가: 본문을 천천히 보내는 편집자가 자리를 쥔다. 읽기 하나하나는 Tomcat 연결 시한(설정하지 않았다 — 기본값, 추정 60초)으로 끊기지만 전체 시간은 묶이지 않는다. 다른 업로드는 10초 뒤 503 이고 **앱은 죽지 않는다**. 닿는 사람은 `page.update` 를 가진 로그인 사용자뿐이다. `ponytail:` 문제가 되면 읽기 전체에 시한을 둔다.
  - 디스크 임시 파일로 먼저 받는 안은 버렸다 — 원본(EXIF)이 디스크에 닿는다(4.1).

### 4.4 띠 읽기 (2026-12-02 사용자 결정 7.2)

요구는 「512MB 서버(앱 상한 180m)에서 4000×3000 휴대폰 사진이 처리된다, 긴 변 1920px, EXIF 방향 반영, EXIF 제거」다. 관문 측정(`docs/measure-lightsail.md`)에서 4.3 의 사전 검사가 `icc`(4000×3000 ICC)·`p8m`(3264×2448)을 422 로 거절했고, 사용자가 **줄 단위(띠)로 읽는 방식으로 다시 만들기로 정했다**(거부 수용·1920 미만 저장은 채택하지 않았다). 이 절은 그 설계다. 근거 숫자와 한계는 `docs/decisions.md` 「조사 결과 — 줄 단위(띠) 읽기가 되는가」 — 요약: TwelveMonkeys 와 JDK PNG 리더의 영역 읽기는 띠 크기만 잡고(ICC 변환 포함), 띠마다 처음부터 다시 디코드해 시간이 약 `(N+1)/2` 배가 되며, 결과는 한 번에 읽은 것과 화소가 같다(차이 ≤ 1).

**대체되는 것(그 밖은 그대로다)**

| 자리 | 전 | 4.4 |
|---|---|---|
| 4.1 의 3 | `reader.setInput(iis, true, true)`(forward-only) | `reader.setInput(iis, false, true)` — 같은 그림을 띠마다 다시 읽는다(forward-only 로도 JPEG·PNG 가 읽혔으나 보장이 아니다) |
| 4.1 의 5~8 | 줄여 읽기 → 이중선형 → 방향(한 번의 그리기) | 4.4.1 의 띠 반복 |
| 4.3 필요량 식 | 펼칠 화소 × 화소당 바이트 × 벌 수 + 결과 화소 × 8 + 디코더 + 8 MiB | 4.4.3 |
| 4.3 「결과 두 벌」 | 축소 결과 + 방향 반영 결과 | 결과는 **한 벌**(처음부터 최종 방향의 크기로 만든다 — 지금 코드도 한 번의 그리기라 한 벌이다) |
| 4.3 ICC 「한 벌 더」 | 펼친 크기만큼 한 벌 더(구현 때 확인) | 확인했다: 띠 크기만큼만 한 벌 더(4.4.3 의 벌 수 2) |
| 4.3 표·gc 뒤 문턱·「1921~3839 가 먼저 거부」·15절 두 행 | 3264×2448 문턱 15.5 MiB 등(최대 힙 94,371,840) | 4.4.3 의 표(실측 `maxMemory` 91,226,112). 3264×2448·3839 계열이 필요량 24~28 MB 라 거부가 아니다 |

**4.4.1 흐름 — 결과 한 벌에 띠를 누적한다**

`s`·`dw`·`dh`·`rw`·`rh`(축소 샘플링과 결과 크기)는 지금과 같다. 달라지는 것은 읽기·그리기뿐이다.

1. 결과 그림 `dst` 를 **처음부터 최종 방향의 크기**(`o >= 5` 면 `rh × rw`, 아니면 `rw × rh`)로 만든다(JPEG `TYPE_INT_RGB`, PNG `TYPE_INT_ARGB`). 방향을 돌리는 별도 단계도 별도 그림도 없다.
2. `rows = bandRows(...)`(4.4.2). `fy = (double) dh / rh`(≥ 1), 띠 하나가 맡는 결과 줄 수 `rowsPer = max(1, round(rows / fy))`.
3. 결과 줄 `[r0, r1)` 마다(`r0 += rowsPer`)
   - 필요한 줄여 읽은 줄: `a = max(0, floor((r0 + 0.5) * fy - 0.5))`, `b = min(dh - 1, floor((r1 - 0.5) * fy - 0.5) + 1)` — 이중선형이 이웃 한 줄을 쓰므로 위아래로 한 줄씩 걸친다(걸치지 않으면 띠 경계에 줄무늬가 생긴다 — 시험이 본다).
   - `param.setSourceSubsampling(s, s, 0, 0)`(한 번만), `param.setSourceRegion(new Rectangle(0, a * s, w, (b - a) * s + 1))`, `band = reader.read(0, param)` — 높이는 `b - a + 1`.
   - 그리기: `t = new AffineTransform(orient(o, rw, rh))`, `t.scale((double) rw / band.getWidth(), (double) rh / dh)`, `t.translate(0, a)`; `g.setClip(orient(o, rw, rh).createTransformedShape(new Rectangle(0, r0, rw, r1 - r0)))`; `g.drawImage(band, t, null)`. 합성 `AlphaComposite.Src`·`VALUE_INTERPOLATION_BILINEAR` 는 지금과 같다(알파는 이중선형이 그대로 섞는다).
4. 다 그리면 `write(dst, …)` 는 그대로다(결과 한 벌이 힙에 있는 채로 인코딩).

방향 변환 `orient` 는 클립까지 같은 변환을 먹여서 회전·뒤집기가 띠에서도 한 벌로 된다. `read` 가 돌려준 띠의 폭·높이가 요청(`dw`·`b - a + 1`)과 다르면 `IOException` 이다 — 무손실(SOF3) JPEG 는 TwelveMonkeys 리더가 영역·축소 샘플링을 무시하고 그림 전체를 돌려줘(3.15.3), 가드 없이는 한 띠로 끝나는 입력이 늘어난 그림으로 저장된다(최종 검토 I-2). 띠 하나의 `read` 는 예외를 던질 수 있고 `process` 의 `catch` 가 `UNREADABLE` 로 돌린다(지금과 같다). `out` 은 마지막에만 쓴다.

**4.4.2 띠 높이 — 줄 수가 아니라 바이트로 정한다**

```java
static final long BAND_BYTES = 4L * 1024 * 1024; // 띠 한 벌(화소당 바이트 × 폭 × 줄)

/** 줄여 읽은 영역 기준 띠 줄 수(1..dh). 계수 버퍼가 있는 JPEG 는 한 띠. */
static int bandRows(int dw, int dh, int bytesPerPixel, long coefficients, long bandBytes) {
	return coefficients > 0 ? dh : (int) Math.clamp(bandBytes / ((long) dw * bytesPerPixel), 1, dh);
}
```

- **4 MiB** 로 정한 근거(조사 표 1·2): 시간은 띠가 클수록 줄고(`main` 64줄 2.1초 → 512줄 0.56초 → n4 0.52초, 지금 방식 0.40초), 힙은 띠 4 MiB 부터 결과 한 벌과 시작 사용량이 대부분이라 더 줄지 않는다. 8 MiB 는 필요량 식의 안전 대조를 깬다(`p8m`: 새 `need × 5/4` 34.8 MB < 실측 필요량 37.0 MB). 64~256줄은 4000×3000 에서 0.8~2.2초, 6000×4000 에서 1.7~5.5초라 채택하지 않는다.
- 줄 수가 아니라 바이트인 이유: 폭·화소당 바이트(PNG 16비트 8)에 따라 같은 줄 수가 8배 차이 난다. 세로로 긴 그림(10×4,000,000 PNG, `s=2083`)은 줄 수 기준이면 띠가 천 개가 되어 `O(N²)` 로 멈춘다(탐침이 그랬다) — 바이트 기준이면 한 띠다.
- 띠 수 `N = ceil(dh / rows)`. 화소 상한 4,000만·`dw, dh < 3840`(`s = floor(긴 변/1920)`)이라 `N` 의 최대는 `dw = 3839`·화소당 8바이트(16비트 RGBA PNG)의 29 이다(3839 폭 JPEG 는 `rows` 364, 16비트 PNG 는 136).

**4.4.3 필요량 — 띠 + 결과 한 벌 + 디코더 + 상수**

```java
/** 필요량 = 띠 바이트 × 벌 수 + 결과 화소 × 4(한 벌) + 디코더 + 8 MiB. 검사는 그대로 need * 5 <= available * 4. */
static long need(long bandBytes, int copies, long resultPixels, long decoder) {
	return bandBytes * copies + resultPixels * 4 + decoder + SLACK;
}
```

- `bandBytes = (long) dw * rows * bytesPerPixel`(한 띠. 점진식은 `rows = dh` — 전체).
- `copies` — 지금 규칙 그대로: JPEG 는 `jpegCopies(reader)`(sRGB 3밴드 위임 갈래 1, 그 밖 — 회색·ICC·CMYK 등 — 2: TwelveMonkeys 가 대상 그림과 원 래스터를 따로 잡는다, 소스 339~342·417·498행), PNG 는 1.
- `decoder` — 지금 규칙 그대로: JPEG 는 `jpegScan` 의 계수 버퍼(힙 밖, 점진식·성분 부족 첫 스캔), PNG 는 `3 × w × bpp`(JDK `decodePass` 의 원본 폭 줄 버퍼 둘 + 1줄 래스터 — 띠와 무관해 극단 폭 PNG 는 그대로 거절된다).
- 가용량 식(`maxMemory − (totalMemory − freeMemory)`)·검사 순서(그대로 통과 → `System.gc()` → 다시 재기 → 422)·5분의 4·여유 8 MiB 는 바뀌지 않는다. **결과 두 벌 → 한 벌**과 **펼친 크기 → 띠 크기**가 바뀐 전부다.

180m(`maxMemory` 91,226,112 — 관문 측정 실측. 4.3 의 계산은 94,371,840 이라 3.1 MB 높았다)에서 계산:

| 사진 | 띠(줄) | 새 필요량 | × 5/4(통과에 필요한 가용량) | Full GC 뒤 사용 중 힙 문턱 | 전 필요량(4.3 식) |
|---|---|---|---|---|---|
| JPEG 4000×3000 | 3(699) | 23,641,808 | 29,552,260 | 61,673,852(58.8 MiB) | 39,507,008 |
| JPEG 4000×3000 비 sRGB ICC | 3(699) | 27,835,808 | 34,794,760 | 56,431,352(53.8 MiB) | 48,507,008 |
| JPEG 3264×2448 | 6(428) | 23,638,784 | 29,548,480 | 61,677,632(58.8 MiB) | 54,477,824 |
| JPEG 3264×2448 비 sRGB ICC | 6(428) | 27,829,760 | 34,787,200 | 56,438,912(53.8 MiB) | 78,448,640 |
| JPEG 2560×1920 | 4(546) | 23,641,088 | 29,551,360 | 61,674,752(58.8 MiB) | 45,252,608 |
| JPEG 6000×4000 | 2(699) | 22,420,688 | 28,025,860 | 63,200,252(60.3 MiB) | 36,068,768 |
| JPEG 3839×2879 | 8(364) | 23,639,996 | 29,549,995 | 61,676,117(58.8 MiB) | 63,664,451 |
| JPEG 3839×3839 | 11(364) | 27,326,396 | 34,157,995 | 57,068,117(54.4 MiB) | 82,093,571 |
| PNG 3839×2879 8비트 RGBA | 11(273) | 23,686,064 | 29,607,580 | 61,618,532(58.8 MiB) | 74,763,000 |
| PNG 3839×3839 8비트 RGBA | 15(273) | 27,372,464 | 34,215,580 | 57,010,532(54.4 MiB) | 96,877,560 |
| PNG 3839×3839 16비트 RGBA | 29(136) | 27,403,176 | 34,253,970 | 56,972,142(54.3 MiB) | 155,875,312 |
| PNG 4,000,000×10 RGBA(줄 셋 48 MB) | 1(1) | 56,403,972 | 70,504,965 | 20,721,147(19.8 MiB) | 56,411,652 — 그대로 거절 |
| 점진식 JPEG 4000×3000(계수 36.1 MB, 한 띠) | 1(1500) | 64,543,808 | 80,679,760 | 거절 — 지금처럼 | - |

- 관문 진단의 유휴 Full GC 뒤 `H` 는 28,747,237 바이트이고 입력 버퍼가 더해져 30.5 MiB(`main`·`icc`), 29.5(`p8m`), 28.7(`p5m`)이다 — 필수 넷의 문턱(53.8~58.8 MiB)에 **약 23 MiB 이상** 남는다(계산). 첫 검사(쓰레기 포함)에서 모자라도 gc 뒤 다시 재면 통과한다.
- 실측 대조(조사 결과): 새 `need × 5/4` 는 ICC 계열의 실측 필요량(`icc` 32.7·`p8mi` 32.8 MB)을 약 2 MB(6%) 웃돈다 — **얇다.** 천장에 닿은 행은 실측이 참값의 상한이라 새 `need × 5/4` 가 그 상한 이상이면 확인된 것인데 `big` 하나만 미결이다(28.0 < 28.4). 구현 뒤 4.4.6 의 작은 힙 시험과 `M7` 이 다시 판정한다. 모자라면 식의 `SLACK` 이 아니라 띠 크기·벌 수를 본다(조사 표).
- **화소당 2바이트 이하 형은 띠를 4바이트 더 센다**(최종 검토 I-1, 구현 `Geo.bandBpp`). Java2D 가 직접 변환하지 못하는 형(저비트 회색·팔레트·회색+알파·16비트 회색)의 띠는 `drawImage` 가 띠 전체를 int 화소로 한 벌 더 만든다 — 1비트 3839² 는 띠 줄 수가 1092 라 int 사본만 16.8 MB 인데 식은 띠를 4.2 MB 로 세어 통과한 뒤 OOM 이었다. 이 형은 `bandRows`·`need` 의 띠 항이 `화소당 바이트 + 4` 를 쓴다(줄 수가 줄어 실제 띠 + 사본이 4 MiB 안에 든다). **화소당 3바이트 이상(M7 사진 열한 장 — RGB·RGBA JPEG·PNG)은 값이 바뀌지 않는다**(위 표·상수 시험 그대로). 디코더 항(줄 버퍼)은 원본 화소당 바이트 그대로다.
- 「거부」 행(`PNG 4,000,000×10`·점진식)은 지금과 같은 사유(디코더가 원본 폭 줄 셋·계수 버퍼를 힙·힙 밖에 잡는다)이고 띠로 줄지 않는다.

**4.4.4 띠로 읽지 않는 것·띠가 줄이지 못하는 것**

- **점진식 JPEG(계수 버퍼가 있는 모든 JPEG) — 한 띠(`rows = dh`), 지금의 한 번 읽기.** 이유 셋(조사 확인 6): 계수 버퍼는 힙 밖이라 띠가 줄이지 못한다(RSS 변화 없음). 띠마다 모든 스캔을 다시 풀어 시간이 띠 수 배다(SOS 100 개 4000×3000: 4.3초 → 5띠 12.0초) — I-2 의 사건에 띠 수를 곱하는 길이다. 힙 쪽 이득은 있으나(3264×2448: 68.9 → 46.7 MiB) 계수 항이 식을 지배해 거절은 그대로다(점진식 4000×3000 필요량 64.5 MB). 결과: 점진식 4000×3000 은 지금처럼 422 이고 `M7` 의 `prog` 는 「201 또는 422」 판정 그대로다(스펙 11.2). 점진식을 풀려면 계수 버퍼 항을 어떻게 셀지 다시 정해야 한다 — 이 설계 밖이고 사용자 몫이다(4.4.8).
- **인터레이스 PNG — 띠로 읽는다.** JDK 리더가 일곱 패스를 띠마다 다 훑지만(`decodeImage` 1389~1400행) 힙은 한 줄 버퍼뿐이고 시간은 비인터레이스와 같은 꼴이다(3839² 16비트 4.50–4.66초 대 4.31–4.43초).
- **극단 폭 PNG(4,000,000×10)** — 한 줄(`curr`·`prior`·래스터 셋)이 48 MB 라 띠와 무관하다. 식의 `decoder` 항이 그대로 거절한다.
- **회색·CMYK·팔레트** — 회색·팔레트는 조사에서 같은 결과(띠 1~2개). 단 PNG 의 저비트·팔레트·회색(+알파)은 띠를 int 화소로 한 벌 더 만들어 4.4.3 의 `bandBpp` 규칙(+4)을 따른다(최종 검토 I-1). CMYK·YCCK 는 입력을 만들어 재지 않았다(소스상 색 변환 갈래라 띠 크기만 잡는 것으로 읽었다 — 추정). 4.3 의 기록대로 CMYK 는 대상 3 + 원 래스터 4 라 벌 수 2 로 1 바이트 덜 센다.

**4.4.5 시간 — 상한을 따로 두지 않는다(DoS 평가)**

- 전체 시간 `T ≈ T_full × (N + 1) / 2`(띠 하나의 시간이 띠 아래끝 위치에 비례, 조사 확인 2). 흔한 사진은 지금의 1.0~1.7배다(맥 호스트 JVM, 탐침: `main` 0.42–0.47 → 0.52–0.54초, `p8m` 0.37–0.42 → 0.55–0.61초). 컨테이너는 탐침의 2~3배로 추정한다.
- 새 최악(최종 검토 측정, 같은 호스트·같은 실행, load average 약 12 라 절대값은 부풀었다): 16비트 RGBA PNG 3839×3839(3.5 MB) 6.2초, Paeth 필터 5759×5759 PNG(274 KB) 9.6–9.7초(약 1.5배), 같은 크기 인터레이스 Paeth 8.1–8.5초. 덜 압축되는 10 MiB 입력은 더 느릴 수 있다(미확인). 폭증은 아니다. 이전에는 `MEMORY` 로 즉시 거절되던 입력이다. 처리 자리가 하나라 그동안 다른 업로드는 10초 뒤 503 이다. (앞 판의 「탐침 4.3–4.7초, 컨테이너 환산 약 9~14초」는 추정이었고 이 측정이 대체한다.)
- 지금 경로의 최악(점진식 SOS 100 개)보다 크지 않다: 7000×5700 SOS 100 개 탐침 12.3초이나 계수 버퍼 120 MB 라 사전 검사가 거절하고, 통과하는 점진식은 훨씬 작은 입력이다(추정). 그래서 **새 상한을 만들지 않고** 기존 `ponytail:`(감시 스레드에서 `ImageReader.abort()`)를 유지한다. `process` 머리의 그 주석에 「띠 읽기의 최악은 16비트 PNG 3839²」 한 줄을 더한다(Task 12 — 읽기를 바꾸는 Task. 조율자 Ruling).
- `M7` 이 사진별 초(스펙 11.1)로 반증한다. 컨테이너에서 w11p16 이 위 환산(9~14초)을 크게 넘으면 사용자에게 보고한다.

**4.4.6 시험 계획 — `PhotoTest` 에 더하고 고치는 것(13.1 에 더한다)**

시험 이음매 둘을 `Photo` 에 둔다(2026-12-02 조율자 Ruling: 계획 Task 12 가 정본 — `process` 오버로드가 아니라 `render` 이음매): 읽기·그리기를 `static Rendered render(…, long bandBytes)`(`record Rendered(BufferedImage image, int bands)`; 공개 `process` 는 `render(…, BAND_BYTES)` 를 부른다)로 빼 띠 수를 시험이 본다, 그리고 `bandRows`·`need`(패키지 공개 정적).

*식이 바뀌어 기대값이 바뀌는 기존 시험 — Red → Green 이다(단언 완화가 아니다. 기대값을 새 식 `Photo.need(띠 바이트, 벌 수, 결과 화소, 디코더)` 로 다시 계산한다).* `필요량은_펼칠_화소_화소당_바이트_벌_수_결과_두_벌_여유_8MiB`(식 자체 — 이름도 「띠·벌 수·결과_한_벌」로), `경계는_필요량의_5_4_배면_통과_1_작으면_거부`, `두_값이_모두_모자라면_MEMORY_공급자_두_번_숫자를_싣는다`, `점진식_JPEG_는_원본_계수_버퍼를_필요량에_더한다`(한 띠 = 전체 + 계수), `_16비트_RGBA_PNG_는_화소당_8바이트로_센다`, `아주_넓은_PNG_는_원본_줄_버퍼를_세어_디코드_전에_MEMORY`, `비_sRGB_ICC_JPEG_의_필요량은_펼친_크기를_두_번_센다`(→ 띠 바이트를 두 번 센다).

*새 시험.*
1. `띠로_읽은_결과는_한_번에_읽은_결과와_화소가_같다(허용 1)` — 같은 입력을 `bandBytes` 가 매우 작을 때(여러 띠)와 `Long.MAX_VALUE`(한 띠)로 처리해 디코드한 화소를 맞댄다(채널 차 ≤ 1). 입력: 위아래로 줄마다 색이 확 다른 줄무늬(띠 경계에서 이웃 줄이 빠지면 차이가 1 을 넘게)를 넣은 JPEG(sRGB·비 sRGB ICC·회색), PNG(일반·인터레이스(`ImageWriteParam.setProgressiveMode`)·16비트·팔레트).
2. `방향_여덟_가지는_띠_둘_이상에서도_같다` — 64×32 는 띠가 하나뿐이라 의미가 없다. 2560×1920 안팎(`s=1`)의 네 사분면 그림에 방향 1~8 을 넣고 `bandBytes` 로 띠 4개 이상을 강제해 모서리 색·폭·높이를 기존 시험과 같은 기준으로 본다.
3. `띠_경계를_넘는_알파가_남는다` — PNG ARGB 에 띠 경계를 가로지르는 반투명 가로줄을 넣고, 결과 알파가 띠 하나로 읽은 결과와 같다.
4. `bandRows` 단위 — 폭·화소당 바이트·`bandBytes` 로 줄 수가 나오고(1 이상·`dh` 이하), `coefficients > 0` 이면 `dh`, 세로로 긴 그림(`dw=1`)이 한 띠다.
5. `점진식은_한_띠로_읽는다` — `process` 에 매우 작은 `bandBytes` 를 주어도 점진식은 결과가 한 띠로 읽은 것과 같고(시험 1 의 방법), `bandRows(…, coefficients > 0, …)` 가 `dh` 다.
6. **작은 힙 시험 `PhotoHeapTest`(자식 JVM)** — 띠 읽기가 힙에서 실제로 이득인지 보는 유일한 시험이다. 자식 JVM `-Xmx64m -Xms8m -XX:+UseSerialGC` 가 28,747,237 바이트 배열을 붙잡은 채 `Photo.process`(가용량 공급자 `() -> 1L << 40` — 사전 검사를 우회해 디코더만 본다)를 불러 `OK 폭 높이` 를 출력한다(`PhotoHeapChild` — 시험 폴더의 `main`, 입력은 임시 파일로 넘긴다). 입력: 3264×2448 비 sRGB ICC(방향 6), 3264×2448, 4000×3000 ICC, 3839×3839 RGBA PNG. 탐침에서 같은 조건으로 지금 방식은 앞 셋이 `OutOfMemoryError`·`IIOException`(할당 실패)이었고 띠는 모두 처리됐다(맥 JDK, `-Xmx64m` 이 `maxMemory` 64.9 MB — Linux 에서는 값이 조금 다를 수 있어 구현 때 한 번 맞춘다). 시험은 단언을 느슨하게 하지 않고 힙 숫자를 구현 때 맞춘다(`-Xmx56m` 에서도 `p8mi`·3839² PNG 가 처리됐으므로 64m 는 약 8 MB 여유).
7. 띠 읽기가 켜졌음의 변이 확인(Green 뒤 하나씩 걸고 되돌린다): 결과 줄 걸침(`a`·`b` 의 ±1)을 뺀다 → 시험 1 이 실패한다. 클립을 뺀다 → 시험 1·3 이 실패한다. `translate(0, a)` 를 뺀다 → 시험 1·2 가 실패한다. **`setSourceRegion` 을 빼고 전체를 읽은 뒤 띠만 그리는 변이는 화소가 같아 시험 1~5 로는 잡히지 않는다 — 시험 6(힙)과 `M7` 만 잡는다.** 시험 6 이 Linux CI 에서 안정적인지는 아직 모른다(1-C 전체의 Linux 미실행과 같다).

*그대로 통과해야 하는 기존 시험*: `JPEG_4000x3000_은_1920x1440…`(이제 띠 3개로 읽힌다 — 통합 시험 몫), 방향 여덟(64×32, 띠 하나), 형식·화소·SOS 100·표지 훑기·zTXt·임시 폴더·회색·팔레트·길쭉한 사진. 이 가운데 하나라도 깨지면 구현을 고친다(시험을 고치지 않는다).

**4.4.7 측정 계획 — 관문 재판정**

- `M7` 입력은 그대로(스펙 11.2, 열한 장)이고 `photo_judge`(11.3)·JVM 옵션·컨테이너 메모리·swap(900 MiB, 사용자 결정)도 그대로다. 판정은 **필수 넷(`main`·`icc`·`p8m`·`p5m`)이 `201` 이고 긴 변 1920**, 나머지 여섯이 201(1920) 또는 422 이다(바꾸지 않는다).
- 이번 구현에서 예상하는 것(계산 — 판정 아님): `w43j`·`w11j`·`w43p`·`w11p`·`w11p16` 이 201(필요량 23.6~27.4 MB 라 사전 검사 통과), `prog` 는 422(점진식, 한 띠), `big` 201. 다르면 결과를 적고 원인을 본다.
- 읽을 것: 사진별 상태·초·결과 크기(`photos-result.txt`), `memory.peak`·`swap.peak`, OOM 0·health 200·`OOMKilled=false`, 진단 회차의 Full GC 뒤 힙과 멈춘 시간, WARN 줄(거부가 남았다면 필요량·가용량). 관문 숫자(`docs/measure-lightsail.md` 「관문」 소절)와 나란히 적는다.
- **422 의 WARN 이 `사진 거부(읽기): …IIOException` 이면 디코더 안의 할당 실패일 수 있다**(탐침에서 힙이 모자라면 JDK·TwelveMonkeys 리더가 `OutOfMemoryError` 를 `IIOException` 으로 감쌌다 — `Photo.process` 가 이를 `UNREADABLE` 로 돌린다). `photo_judge` 는 422 를 모두 「7.2」로 묶으므로 이 경우를 결함(갈래 3)이 아니라 메모리(갈래 2)로 다루고 WARN 사유로 가른다.
- 판정 갈래는 Task 4 의 넷 그대로다. 필수 사진이 또 422 거나 cgroup 이 앱을 죽이면 다시 멈추고 사용자에게 묻는다(그때의 선택지는 식의 `SLACK`·띠 크기를 건드리는 것이 아니라 사용자 몫).
- 측정은 로컬 Docker(linux/arm64)이고 실제 Lightsail 은 범위 밖(「미실행」)이다.

**4.4.8 남는 위험**

| 위험 | 대응 |
|---|---|
| 새 식의 여유가 얇다(ICC 계열 6%, 조사 표) | 작은 힙 시험(4.4.6-6)과 `M7`. 부족하면 사용자에게 보고하고 식을 고친다 |
| 띠 때문에 시간이 는다(최악 Paeth 5759² PNG 약 1.5배, 호스트 부하 속 9.6–9.7초 — 4.4.5) | 4.4.5 — 새 상한 없음, 기존 `ponytail:` 유지. `M7` 이 반증한다 |
| 점진식 4000×3000 은 계속 422(힙 밖 계수 버퍼가 식을 지배) | 4.4.4 — 설계 밖, 사용자 몫. 휴대폰 사진은 대개 기본식이다(추정) |
| 극단 폭 PNG 는 계속 422(줄 버퍼) | 한 줄이 48 MB 라 리더가 줄이지 못한다. 기준 6 의 「처리 또는 거부」 안 |
| 맥 JVM 탐침이라 컨테이너와 다르다(조사 「조건과 한계」) | `M7` 이 마지막 판정이다 |
| CMYK·YCCK·알파 PNG 의 띠 읽기는 재지 않았다 | 시험 3(알파)은 쓴다. CMYK 는 `ponytail:`(벌 수 2 로 1 바이트 덜 센다 — 4.3 기록) |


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
- 처리: 경로 변수 `UUID id`(형식이 틀리면 `ApiErrors` 가 404) → `SELECT stored_path, mime_type FROM media WHERE id = ?`(한 문장 — 구현은 `byte_size` 를 읽지 않는다, 아래 `Content-Length`) → 없으면 404 → `upload.dir.resolve(stored_path).normalize()` 가 `upload.dir` 아래인지 한 번 더 보고(CHECK 와 겹 둘) → 파일이 없으면 404(WARN 로그) → 본문.
  - 대문자 uuid 경로도 같은 행을 찾는다(`UUID` 변환이 받는다). 정화기는 대문자 `src` 를 지우므로 본문에 실리지는 않는다 — 막을 이유가 없다.
  - `/api/media/{id}/thumb`·`/api/media/` 는 매핑이 없어 404, `?x` 는 무시된다.
  - `HEAD` 는 MVC 가 `GET` 으로 받는다(추정 — 시험 한 줄).
- 응답 헤더

| 헤더 | 값 | 출처 |
|---|---|---|
| `Content-Type` | 행의 `mime_type`(다시 인코딩한 결과) | 처리기 |
| `Content-Length` | 파일 크기(`FileSystemResource` 가 낸다. 구현은 `byte_size` 를 읽지 않는다) | 처리기(`Resource`) |
| `Content-Disposition` | `inline` | 처리기(원문 D12:189) |
| `Cross-Origin-Resource-Policy` | `same-origin` | 처리기(결정 4.7) |
| `X-Content-Type-Options` | `nosniff` | 보안 체인 그대로 |
| `Content-Security-Policy` | `default-src 'none'; frame-ancestors 'none'` | 보안 체인 그대로 — 사진을 문서로 열어도 스크립트 자리가 없다 |
| `X-Frame-Options`·`Referrer-Policy` | 기존 | 보안 체인 그대로 |
| `Cache-Control` | **`no-cache, no-store, max-age=0, must-revalidate`**(체인 기본값) | **덮어쓰지 않는다** — 사용자 답 Q22 「캐시 없음(`no-store` 그대로)」. 결정 4.7 의 `private, max-age=31536000, immutable` 과 다르다(12절, **18절 1 결정 — 바꾸려면 사용자에게 다시 묻는다**) |

- 공개 응답은 세션·권한을 읽지 않는다(1-C 결정 Q10·Q16·Q22 의 시험 꼴): 같은 요청을 로그인 쿠키가 있을 때와 없을 때 보내 상태·헤더 이름 집합·본문 바이트가 같다(익명 쪽도 토큰 쿠키를 먼저 받아 둔 뒤 비교한다). 세션 쿠키는 어느 쪽에도 생기지 않는다. **`XSRF-TOKEN` 쿠키는 쿠키 없는 첫 요청에 보안 체인이 심는다 — 모든 경로 공통 동작(`csrf.spa()`)이고 사진 응답도 같다**(구현에서 실측, 시험이 `anyMatch(XSRF-TOKEN=)` 로 박았다. 이 문장의 앞 판은 「새로 심지 않는다」였다).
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
  3. 201 → `editor.chain().focus().setImage({ src: url, alt: 대체 글 칸 값 || undefined }).run()`. 서버가 준 `url` 만 넣는다(결정 3.2). **구현은 다르다**(2026-12-02, 최종 검토 C-1·I-3·m-1·m-2): 늘 `focus()` 하지 않고 201 때 초점이 「사진」 단추·어디에도 없음(body)·편집기에 있을 때만 한다(제목·대체 글·링크 칸에 있으면 건드리지 않는다. macOS Safari·Firefox 가 단추에 초점을 주지 않는다는 것은 추정이라 body 도 넣었고, E2E 는 Chromium 만이다). 삽입은 `insertContentAt(selection.to, image)` 로 선택을 접은 뒤 하고, 선택이 사진 노드가 되면 사진 뒤로 옮긴다(뒤가 사진이거나 문서 끝이면 `GapCursor`). 넣은 뒤 대체 글 칸을 비우고(꺾쇠 오류일 때는 그대로), `url` 이 `MEDIA` 꼴이 아니면 넣지 않고 실패 문구를 보인다.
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
- 파일 붙여넣기(스크린숏)·파일 끌어 놓기로 **올리기는 하지 않는다**(요청받지 않았다). 그때 브라우저 기본 동작(파일로 이동해 쓰던 글을 잃음, `file:`·`blob:` 사진 삽입)이 나는지는 **구현 때 E2E 로 먼저 본다**(13.4-4). 나면 `editorProps.handleDrop`·`handlePaste` 가 파일만 든 전달을 받아 막고 「사진은 「사진」 단추로 넣으세요」를 보인다(몇 줄). 안 나면 넣지 않는다. **구현 결과: 막기를 넣었다**(Task 9) — 파일만 든 `drop`·`paste`(`text/html`·`text/plain` 이 비고 파일이 하나 이상)를 막고, 안내는 `canUpload` 일 때만 보인다. 신뢰된 사진 붙여넣기에서 `data:image` 사진이 붙은 임시 div 에 들어가 `img-src` 위반이 났다.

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
  4. 사진을 **한 장씩 차례로**(11.2 표의 순서) `POST /api/admin/pages/media`(`--post-file`, `Content-Type`, 쿠키, CSRF 헤더). 장마다 HTTP 상태, 걸린 시간(요청 전후 시각 — 초 단위밖에 안 되면 그렇게 적는다), **결과 크기(폭·높이)** 를 `$OUT/photos-result.txt` 에 `이름 상태 폭 높이 초` 한 줄로. 201 응답은 `{id, url}` 뿐이라 크기는 응답 본문의 `id` 로 `media` 행의 `width`·`height` 를 `psql` 로 읽는다(2 와 같은 DB 컨테이너 — 응답 본문에서 `id` 를 셸로 뽑는 꼴은 구현 때 확인). 422 면 폭·높이는 `-`. 하나를 보낼 때마다 `docker stats` 표본을 뜬다(`run_ab` 의 표본 꼴).
  5. 뒤: `state`(Running·OOMKilled), 로그의 `OutOfMemoryError` 건수, `/api/health` 상태 코드, `memory.peak`, 로그 끝 40줄(4.2 의 리더 줄·4.3 의 WARN 줄이 든다, `redact` 를 지난다).
- 횟수 제한(관리자 60/분)은 한 회차에 로그인 1 + 사진 열(진단 회차는 열하나, 11.5)이라 걸리지 않는다. `psql` 은 앱을 거치지 않는다.
- 업로드 폴더는 컨테이너 안 `/tmp/uploads`(지금 `core_config` 그대로)다. 쓰는 파일은 컨테이너 쓰기 층의 페이지 캐시로 cgroup 메모리에 잡힐 수 있다(추정) — 결과 파일은 장당 수 MB 다.

### 11.2 입력 사진(`scripts/measure-photos.java` 가 만든다)

| 이름 | 형식·크기 | 꼴 | 판정 갈래 |
|---|---|---|---|
| `main` | JPEG 4000×3000 | 휴대폰 크기(목표 3~6 MB)가 되도록 매끈한 색면 + 씨앗 고정 잡음, EXIF 방향 6(세로 사진) | **201·긴 변 1920 이어야 한다** |
| `icc` | JPEG 4000×3000 | `main` 과 같되 비 sRGB ICC 내장(후보: JDK 의 `ICC_Profile.getInstance(ColorSpace.CS_LINEAR_RGB)` 를 `app2ICC` 로). **구현 첫 관문에서 탐침한다**(0절 작업 순서 ①): JDK 만으로 이 JPEG 를 만들 수 있는지, 같은 픽셀을 ICC 없이 넣은 것과 TwelveMonkeys 로 읽은 픽셀 값이 다른지(= `JPEGImageReader:340` 의 변환 갈래를 탔는지). JDK 내장 색 공간에 Display P3 는 없을 수 있다(추정) | **201·긴 변 1920 이어야 한다**(18절 3 결정 — 결정 원본 기준 6 보다 엄격). 만들지 못하거나 변환 갈래를 타지 않으면 이 줄은 「미실행」이고 1-C3 을 닫지 못한다 — 그때 실제 ICC 파일을 커밋할지(PUBLIC 저장소 — 라이선스·출처)를 따로 정한다 |
| `p8m` | JPEG 3264×2448(800만 화소) | `main` 과 같은 꼴, EXIF 방향 6 | **201·긴 변 1920 이어야 한다**(18절 4 결정 — `s=1` 구간의 흔한 휴대폰 사진) |
| `p5m` | JPEG 2560×1920 | `main` 과 같은 꼴, 방향 없음 | **201·긴 변 1920 이어야 한다**(18절 4) |
| `big` | JPEG 6000×4000 | `main` 과 같은 꼴 | 201(긴 변 1920) 또는 422 |
| `w43j`·`w11j` | JPEG 3839×2879·3839×3839 | 같은 꼴 | 201(긴 변 1920) 또는 422(4.3 계산으로는 422) |
| `w43p`·`w11p` | PNG 3839×2879·3839×3839, 8비트 RGBA | 10 MiB 안에 들게 매끈한 색면(압축이 잘 되게) | 201(긴 변 1920) 또는 422 |
| `w11p16` | PNG 3839×3839, 16비트 RGBA | 같은 꼴 | 201(긴 변 1920) 또는 422 |
| `prog` | 점진식 JPEG 4000×3000 *(구현이 더한 열한째 장 — 최종 검토 I-1)* | `main` 과 같은 꼴, SOF2·SOS 10 | 201(긴 변 1920) 또는 422(계수 버퍼를 세어 180m 에서는 늘 422 — 계산·측정. 필수 아님) |

- 표의 순서가 보내는 순서다(필수 넷이 먼저, 열한 장). 「긴 변 1920」은 `max(폭, 높이) = 1920` 이다 — 방향 6 은 1440×1920 이 된다. 결과는 늘 긴 변 1920 아니면 422 다(4.3 — 이 표의 사진은 모두 긴 변이 1920 보다 크다).
- 하네스가 보내기 전에 장마다 `≤ 10,485,760` 바이트인지 본다. 넘으면 그 사진은 413 이라 처리 경로를 재지 못한다 — **하네스 실패**(exit 2, 생성기를 고친다).
- 생성기는 측정 앱 `bench/` 와 무관하다(새 파일). 시험 대상이 아니라 입력 도구이고, 맞게 만들었는지는 `photos.txt`(폭·높이·바이트)로 본다.

### 11.3 판정 — `photo_judge`(셸 함수, `tests/measure.test.sh` 가 source)

`photo_judge <부하 뒤 상태> <OOM 건수> <health 상태> <이름=상태:폭x높이 …>` → `PASS` 또는 `FAIL:<사유>`(exit 1). 사진 인자는 `photos-result.txt` 의 줄에서 만든다(422 는 `422:-`).
- 모두 성립해야 PASS: `container_ok`(`true false`), `no_oom`(숫자 0), health `200`, 사진 이름이 11.2 표의 열과 정확히 같다(빠짐·겹침·모르는 이름 없음), **필수 넷(`main`·`icc`·`p8m`·`p5m`)이 `201` 이고 긴 변 1920**, 나머지(구현은 일곱 — `prog` 가 더해졌다)가 `201`(긴 변 1920) 또는 `422`.
- 사유: 필수 사진이 `422` 면 「<이름> 이 422 — 7.2 질문」(하네스 실패가 아니라 판정 실패다 — 18절 4). 필수 사진이 다른 값이면 「<이름> 이 <값>」. `201` 인데 폭·높이가 비었거나 숫자가 아니거나 긴 변이 1920 이 아니면 「<이름> 결과 <폭x높이> — 긴 변 1920 아님」(4.3 의 불변식이 깨진 것이라 7.2 가 아니라 결함이다). `icc` 를 만들지 못해 보내지 않았으면 이름이 빠져 FAIL 이다(PASS 로 두지 않는다 — 11.2).
- 유휴 값을 숫자로 못 읽으면 통과로 두지 않는다(기존 7절 6번 꼴 그대로).
- **첫 Red — 고정 입력**(Docker 없음, 함수가 없어 실패부터 본다). 아래 `R` = `main=201:1440x1920 icc=201:1440x1920 p8m=201:1440x1920 p5m=201:1920x1440 big=201:1281x1920 w43j=422:- w11j=422:- w43p=422:- w11p=422:- w11p16=422:-`

| 입력 | 기대 |
|---|---|
| `true false` `0` `200` `R` | PASS |
| `R` 에서 `big` 을 `422:-` 로 | PASS |
| `true true` `0` `200` `R` | FAIL(OOMKilled) |
| `false false` … | FAIL(죽음) |
| … OOM `1` | FAIL |
| … OOM `''`·`x` | FAIL(비숫자) |
| … health `000`·`503`·`''` | FAIL |
| … `main`·`icc`·`p8m`·`p5m` 가운데 하나를 `422:-` 로(넷 각각) | FAIL, 사유에 「7.2」 |
| … 필수 하나를 `:`(wget 실패 — 상태 빈 값)·`500:-` 로 | FAIL, 사유에 「7.2」 없음 |
| … 필수 하나를 `201:1440x1919`·`201:1440x1921`·`201:-`·`201:x` 로 | FAIL(긴 변 1920 아님) |
| … 나머지 하나를 `201:3839x2879`(축소 안 됨)로 | FAIL(긴 변 1920 아님) |
| … 나머지에 `500`·`413`·`503`·`''` 상태 하나 | FAIL |
| … `icc=` 항목을 뺀다 | FAIL(사진 수가 모자람) |
| … 같은 이름 둘·모르는 이름 하나 | FAIL |
| … 사진 인자가 하나도 없음 | FAIL |

### 11.4 횟수와 유휴

- `M7` 3회(`LABEL=core-1c3`), 각각 새 컨테이너. 그와 함께 **진단 1회**(`LABEL=core-1c3-gc`, 11.5) — 판정에 넣지 않는다. 관문(0절 작업 순서 ⑥)과 마지막 jar(⑪)에서 각각 이 묶음을 돌린다.
- 결정 원본 1-C3 기준 「유휴 측정도 다시 한다」: S6·S7 을 `TARGET=core` 로 각 3회(같은 `LABEL`). 1-C 끝(1-C4 뒤) 전체 측정은 따로 남는다.
- `results/core-1c3/` 원본은 **눈으로 훑은 뒤** 커밋한다(로그 끝에 절대 경로·생성 비밀번호가 없는지, `check-public.sh`). 측정 문서 `docs/measure-lightsail.md` 에 「Phase 1-C3 코어 jar 사진 측정」 절을 더한다 — 돌린 것만 적는다.
- 측정이 끝나면 `bench-*` 컨테이너·네트워크·볼륨을 지운다(`./measure.sh clean`).

### 11.5 진단 회차 — Full GC 뒤 힙, 그리고 필수 사진이 422 일 때

- 4.3 의 검사는 첫 값이 모자라면 `System.gc()` 뒤 다시 잰다(18절 2 결정). 그래서 필수 사진의 422 는 「쓰레기 때문의 과잉 거부」가 아니라 **수거 뒤에도 식이 서지 않은 것**이다 → 7.2 조건이 선 것으로 친다(18절 4). 과잉 거부를 따로 가리는 갈래는 없앴다.
- **진단 회차**(앞당김 — 422 가 났는지와 무관하게 늘 돌린다, 18절 5): 같은 `M7` 을 `EXTRA_JOPTS='-Xlog:gc:stdout'` 로 한 번 더 돌린다. 판정 회차에 넣지 않는 이유: 로그 옵션이 메모리를 조금 바꿀 수 있고(추정), 판정 회차의 힙 상태를 건드리지 않으려고.
  1. 유휴 뒤, 11.2 의 순서보다 **앞에 `w11j` 를 한 장 더** 보낸다. `w11j` 는 필요량 96,831,492 > 0.8 × 94,371,840 = 75,497,472 라 힙 상태와 무관하게 첫 검사에서 늘 실패해 `System.gc()` 를 부른다(계산 — 그리고 gc 뒤에도 422). 그 `Pause Full (System.gc())` 줄의 「수거 뒤 힙」에서 `w11j` 의 바이트(`photos.txt`)를 빼면 **유휴 상태의 Full GC 뒤 힙**이다(입력 버퍼 밖의 요청 객체는 무시할 만하다 — 추정). 로그 줄의 꼴은 구현 때 확인. 따로 도구(`jcmd` 등)를 쓰지 않는다 — JRE 이미지에 있는지 확인하지 않았다.
  2. 그 뒤의 `Pause Full (System.gc())` 줄마다 수거 뒤 힙과 멈춘 시간을 읽는다 — 4.3 의 문턱과 맞대어 (나)가 어느 사진을 구제했는지, 전체 수거 한 번이 얼마나 멈추는지를 보고에 적는다.
  3. `w11j` 뒤에 `Pause Full` 줄이 **없으면** gc 가 돌지 않은 것이다(4.3 의 `DisableExplicitGC` 조건 등) — 진단은 「가르지 못함」이고, 그 사실을 보고한다. 판정 회차의 결과는 그대로 쓴다.
- 판정 회차에서 필수 사진이 422 면: 그 회차 로그의 WARN 줄(필요량·gc 앞·뒤 가용량·최대 힙, 4.3)과 진단 회차의 숫자를 함께 적어 **7.2 를 사용자에게 묻는다**(0절 작업 순서 ⑥에서 멈춘다). 물을 때 결정 원본 7.2 의 두 선택지에 「거부 대신 낮춰 저장」(4.3 의 버린 안 (라) — 1920 미만으로 저장한다)을 더한다(18절 2).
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
| 4.7 `Cache-Control: private, max-age=31536000, immutable` | 체인 기본 `no-store` 그대로 | 사용자 답 Q22 「캐시 없음(`no-store` 그대로)」을 글자대로. 결정 4.7 은 「`private` 이라 Q22 와 부딪히지 않는다」고 읽었지만 사용자 답이 결정보다 앞선다 — **18절 1 결정. 4.7 로 바꾸려면 사용자에게 다시 묻는다(사용자 몫)** |
| 4.4 동시 처리 하나(자리를 언제 잡는지 없음) | 본문을 **읽기 전에** 자리를 잡고, 본문은 메모리 버퍼 | 동시 입력 버퍼가 힙을 채우지 않게. 원본이 디스크에 닿지 않게(4.3) |
| 4.1 ① 415 | 처리기 안에서, 권한 뒤 | 순서를 「권한이 먼저」 한 줄로(2.3) |
| 4.4 「펼칠 크기 × 4」 | 화소당 바이트를 리더 형에서 잰다, 입력 버퍼는 사용 중에 든다 | 16비트 PNG(4.3) |
| 4.4 검사 한 번(`totalMemory − freeMemory`) | 실패하면 `System.gc()` 한 번 뒤 다시 재서 한 번 더 검사, 그래도 실패면 422 | 쓰레기를 사용 중으로 세는 과잉 거부를 줄인다. 식·여유·`floor` 샘플링은 그대로라 저장 크기는 늘 1920(18절 2) |
| 1절 1-C3 완료 기준 6 「4000×3000 JPEG 가 처리된다」 | `main`·`icc`·3264×2448·2560×1920 넷이 모두 201·긴 변 1920 | 휴대폰 색 공간(`icc`)과 `s=1` 구간의 흔한 사진이 실제로 거부되는데 「통과」로 적히지 않게(18절 3·4). 기준이 엄격해진다 |
| 7.2 「4000×3000 이 OOM 이나 「줄여 올리세요」일 때」, 선택지 둘 | 필수 넷 가운데 하나라도 422 면 묻는다, 선택지에 「거부 대신 낮춰 저장」을 더한다 | 조건을 넓혔다(18절 4). 낮춰 저장은 요청서 `:163` 과 달라 역할 에이전트가 정하지 않고 사용자에게 올린다(18절 2) |
| (없음 — 이 스펙의 앞 판은 측정을 끝 ⑧⑨ 에 두었다) | `Photo` → 최소 올리기 API → `M7` 관문을 편집기·프런트·E2E 앞에, 진단 회차(Full GC 뒤 힙)를 늘 함께 | 7.2 가 서면 편집기를 만들기 전에 안다(1-C2 IME 관문 꼴, 18절 5) |
| 4.2 `ImageIO` | `ByteArrayImageInputStream` 직접 + `setUseCache(false)` | 기본 캐시가 원본을 임시 파일로 쓴다(1절 확인) |
| 3.2 `Image`(`inline:false`·`allowBase64:false`) | 속성 둘·`parseHTML` 은 서버 꼴만·입력 규칙 없음 | 외부 사진 노드·마크다운 사진(1절 확인, 8.1) |
| (m-2 는 1-C3 칸 규칙으로) | 서버 `clean` 이 `<`·`>` 든 `alt` 를 지운다 + 칸이 받지 않는다 | 짝(7절). 정화기를 좁히는 쪽이다 |
| 4.5 1 GiB·4.4 10초(상수) | 기본값은 같고 기동 인자로 바꿀 수 있다 | 디스크·바쁨 독립 시험의 이음매(5.3) |
| (없음) | 메모리 거부 WARN 로그, 기동 때 JPEG 리더 이름 INFO | 측정이 가르고 jar 안 플러그인을 확인하려고(4.2·11.5) |
| (없음) | `ondolithj.upload-dir` 속성으로 `upload.dir` 을 운영 컨텍스트에 넘긴다 | 지금은 닿는 길이 없다(1절 확인) |

**원문과 다른 곳**(결정 원본 4.10 표 그대로 옮긴다 — 형식 jpg·png, 썸네일 없음, 10 MiB 상수, `page.update` 하나, `/api/media/{id}`, 201·Problem Details, 선언 MIME + 내용 판별 + 재인코딩, 링크 `rel`·새 창 없음). 더해 원문과 다른 것: 캐시 `no-store`(원문 `private, …, immutable`), 원본 파일 이름을 응답에 싣지 않음(원문 `name`), 한 요청에 한 장(원문 `file-0`~`file-9`).

## 13. 검증

### 13.1 처리 `PhotoTest`(JUnit, Spring 없음 — 입력은 시험이 ImageIO 로 만든다, 고정 바이너리를 커밋하지 않는다)

> 2026-12-02(사용자 결정 7.2): 띠 읽기가 시험을 더하고 고친다 — 4.4.6.

- **첫 Red**: `Photo` 가 없어 컴파일 실패 → 껍데기(입력을 그대로 돌려줌)면 아래 「APP1 없음」·「긴 변 1920」·「방향」이 실패하는 것을 본다.
- 정상: 4000×3000 JPEG → JPEG, 긴 변 1920(1920×1440), 1000×800 PNG → PNG 1000×800(축소 없음)이지만 **입력과 바이트가 다르다**(다시 인코딩). PNG 의 투명 화소가 남는다.
- 방향 여덟: 64×32 그림의 네 사분면을 다른 색으로 칠하고, 시험이 APP1 Exif(TIFF 머리 + 방향 태그 하나, 바이트로 만든다)를 SOI 뒤에 끼운다 → 결과의 네 모서리 색과 폭·높이가 방향마다 기대와 같다(JPEG 손실이라 색 거리 허용치). 방향 없음·0·9·깨진 EXIF → 1 로 처리.
- APP1 없음: 결과 바이트에서 마커 `FF E1` 이 없다(마커 단위로 걷는다). 입력의 COM·APPn·EOI 뒤 꼬리에 넣은 `<script>` 표지가 결과에 없다(폴리글롯).
- 형식: 선언 `image/png` + JPEG 내용 → 「형식 불일치」, 선언 `image/jpeg` + PNG 내용 → 같음, GIF 내용 → 같음, 빈 바이트·잡음 → 「읽을 수 없음」.
- **디코드 전 거부 — 순서 증명**: IHDR 에 8000×6000 을 적고 IDAT 은 망가뜨린 PNG → 「화소」(디코드했다면 「읽을 수 없음」). SOF 에 큰 값을 적은 JPEG 도 같다. 정상 머리 + 망가진 본문 + 늘 작은 값을 내는 `available` → 「메모리」(디코드했다면 「읽을 수 없음」).
- 메모리 — **가용량은 시험이 주는 공급자**(정해 둔 값을 차례로 내고 불린 횟수를 센다). 갈래 셋(18절 2 결정):
  1. 그대로 통과: 첫 값이 넉넉하다 → `Ok`(긴 변 1920), 공급자 1회 — 통과하는데 gc·다시 재기를 하는 변이면 실패.
  2. gc 뒤 통과: 첫 값 모자람·둘째 값 넉넉 → `Ok`(긴 변 1920 — 작게 저장하지 않는다), 공급자 2회 — 다시 재지 않고 첫 값을 다시 쓰는 변이면 실패.
  3. 422: 두 값 모두 모자람 → 「메모리」, 공급자 2회, 디코드하지 않음(위 순서 증명과 같은 망가진 본문).
  - 경계: 둘째 값이 필요량 × 5/4 와 같으면 통과, 1 작으면 거부. 16비트 RGBA PNG 의 필요량이 같은 크기 8비트의 것보다 크다(화소당 바이트 8 — 「× 4」로 바꾸는 변이면 실패).
  - 2·3 에서 `Photo` 는 실제로 `System.gc()` 를 부르지만 단언은 공급자 값에만 기댄다 — **`System.gc()` 의 실제 결과(힙이 얼마나 비는지)에 기대는 시험은 쓰지 않는다.**
- 메타데이터 무시: 큰 `zTXt` 덩어리를 단 PNG 가 처리되고 결과에 그 덩어리가 없다.
- 비 sRGB ICC JPEG(입력은 첫 관문 탐침과 같은 방법 — 11.2 `icc`)가 처리되어 긴 변 1920 이고, 같은 픽셀을 ICC 없이 넣은 결과와 픽셀 값이 다르다(변환 갈래를 탔다는 증거). 탐침에서 만들지 못했으면 이 시험도 쓰지 못한다 — 11.2 의 처분을 따른다. `ColorConvertOp` 의 메모리는 구현 때 확인(4.3).
- 원본이 디스크에 닿지 않는다: `ImageIO.setCacheDirectory` 를 쓸 수 없는 폴더(0500)로 두고 처리가 `Ok` 이며 그 폴더가 비어 있다(디스크 캐시를 만들려 하면 「Can't create cache file」로 실패한다 — `ImageIO.createImageInputStream` 으로 바꾸는 변이는 `Bad[UNREADABLE]` 로 실패한다). **폴더 목록의 `imageio*` 수는 못 쓴다**: TwelveMonkeys `FileCache` 가 `DELETE_ON_CLOSE` 로 열고 JDK 가 유닉스에서 열자마자 unlink 해 목록에 안 보인다(그 방식은 같은 변이를 못 잡았다). 윈도에서는 확인하지 않았다.
- 플러그인: JPEG 리더 클래스가 TwelveMonkeys 것이다.

### 13.2 API `MediaApiTest`(Testcontainers, `AuthFixture` — `--ondolithj.media.min-free`·`--ondolithj.media.wait` 는 이 클래스만 바꾼다)

- 올리기: 편집자 JPEG → 201 `{id, url}`, 행(`uploader_id`·`stored_path` 꼴·`mime_type`·폭·높이·`byte_size` = 파일 크기), 파일 `<upload.dir>/media/YYYY/MM/<id>` 권한 `rw-------`, 폴더 `media`·`YYYY`·`MM` 이 `rwx------`, 월 폴더에 `.up-*.tmp` 없음, 작업 로그가 늘지 않는다.
- **권한이 먼저**(2.3): 익명·`page.create` 만·`admin.access` 없이 `page.update` 만·CSRF 없음 — 원시 소켓으로 `Content-Length: 10485760` 머리만 보내 5초 안에 401·403·403·403, 그 뒤 행 0·파일 0. (Red 를 보는 법: 처리기 첫 줄에서 본문을 읽게 바꾸면 응답이 오지 않아 실패한다.)
- 순서 고정: 익명 + `Content-Type: multipart/form-data` → 401(415 가 아니다), 편집자 + multipart 10 MiB → 415·해석 안 됨(임시 파일 없음), 편집자 + `text/plain` → 415, `image/jpeg;charset=x` → 415.
- 크기: 익명·편집자 모두 `Content-Length` 10 MiB + 1 → 413·보안 헤더 넷(1-C2 m-7 함수), chunked 10 MiB + 1 → 413(2.2 — 500 아님), 정확히 10 MiB 의 잡음 → 422 「읽을 수 없음」(상한이 정상 최대를 막지 않는다). 폼 `application/x-www-form-urlencoded` 10 MiB 를 CSRF 헤더 **없이** → 413(Tomcat 1 MB 폼 상한 — 2.3 의 2), CSRF 헤더 **있게** → 415(해석되지 않는다).
- 다른 경로는 1 MiB 그대로: `POST /api/admin/pages` 2 MiB → 413, `POST /api/admin/pages/media/`·`/api/admin/pages/media;x`·`//api/admin/pages/media` 2 MiB → 413 또는 400(처리기 안 됨), `GET /api/admin/pages/media` 2 MiB 몸통 → 413. 설치 컨텍스트의 같은 경로 2 MiB → 404·본문 안 읽음(`RequestSizeLimitTest` 에).
- 거부(각각 독립): 형식 불일치 422, 화소 422, 디스크 — `min-free` 를 `Long.MAX_VALUE` 로 띄운 문맥에서 503·행 0·파일 0, 바쁨 — `wait=0` 문맥에서 첫 요청이 chunked 본문을 반쯤 보내고 멈춘 사이 둘째 요청이 503, 첫 요청을 마저 보내면 201. 메모리는 13.1(순수 함수 — 처리기가 넘기는 공급자만 다르다).
- 서빙: 200·바이트가 파일과 같다·헤더 표(6절) 모두·`Cache-Control` 에 `no-store`, 로그인 쿠키 유무로 상태·헤더 이름 집합·바이트가 같고 `Set-Cookie` 없음(익명도 토큰 쿠키를 먼저 받은 뒤 — 6절), `HEAD` 200 본문 없음, 없는 id 404, UUID 아님 404, 대문자 uuid 200, 행은 있고 파일이 없으면 404, `/api/media/{id}/thumb` 404.
- DB 둑: `stored_path` 에 `media/../../etc/passwd`·`/abs`·`media/2026/11/X` 를 직접 넣으면 CHECK 위반, `mime_type` `image/svg+xml` 도.
- 기동 점검: 새 처리기 둘이 표시를 가진다(`GuardCheckTest` 그대로 통과), `ReauthTargetsTest` 의 `NOT_TARGETS`(재인증 대상 아님, D15:545 일상 편집)에 `POST /api/admin/pages/media` 를 더했다 — 그 시험이 `/api/admin` 의 GET 이 아닌 처리기를 두 표 중 하나로 분류하게 강제한다(계획 「다르게 정한 것」 16).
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
| 180m 에서 필수 넷(`main`·`icc`·`p8m`·`p5m`) 가운데 하나가 gc 뒤에도 422 거나 cgroup 이 앱을 죽인다 | FAIL 「7.2」 — 관문(0절 ⑥)에서 멈추고 7.2 를 사용자에게 묻는다(11.5). 쓰레기 때문의 과잉 거부는 gc 뒤 다시 재기가 줄인다(4.3) |
| 3264×2448 은 gc 뒤에도 Full GC 뒤 사용 중 힙(입력 버퍼 포함)이 약 15.5 MiB 이하여야 통과한다(4.3 계산) — 필수 넷 가운데 문턱이 가장 낮다 | 될지는 재지 않았다. 진단 회차의 Full GC 뒤 힙(11.5)이 답한다. 안 되면 7.2(선택지에 「거부 대신 낮춰 저장」) |
| 거부 직전의 `System.gc()` 는 전체 수거라 그동안 모든 요청이 멈춘다(Serial GC — 추정). 멈춤 시간은 재지 않았다 | 첫 검사가 실패할 때만 부르고, 처리 자리가 하나라 동시에 둘이 부르지 않는다(4.3). 진단 회차가 멈춤 시간을 잰다(11.5) |
| JVM 옵션에 `-XX:+DisableExplicitGC` 가 들어오면(설치처·`EXTRA_JOPTS`) gc 뒤 다시 재기가 아무 일도 하지 않는다 | 거부가 늘 뿐 앱은 죽지 않는다(4.3 조건). 측정 옵션에는 없다(grep 확인). 진단 회차에서 `Pause Full` 줄이 없으면 알린다 |
| 긴 변 1921~3839 의 사진이 4000×3000 보다 먼저 거부된다(4.3 계산) | 흔한 둘(3264×2448·2560×1920)은 완료 기준에 넣었다(18절 4) — 거부되면 FAIL 이다. 그 밖(긴 변 3839 등)은 기준 안. 축소 샘플링을 낮춰 늘 통과시키는 (라)는 채택하지 않았다 — 7.2 를 물을 때 사용자 선택지로 올린다. 7.2 (가) 띠 읽기도 푼다 |
| JPEG 디코더가 네이티브 코드로 신뢰하지 않는 입력을 읽는다(추정) | 디코드 전 상한·한 번에 하나·JDK 패치 판. 없애지 못한다 |
| 느린 본문이 처리 자리를 쥔다 | 다른 업로드만 503, 앱은 산다. `page.update` 로그인 사용자만 닿는다(4.3) |
| `no-store` 라 사진을 볼 때마다 다시 내려받는다(대역·디스크 읽기) | 받아들인다 — 18절 1 결정(사용자 답 Q22 글자대로). 캐시를 켜려면 사용자에게 다시 묻는다. 공개 API 횟수 제한은 없다 — Phase 4 앞단 |
| 탈취된 편집자 계정이 분당 60장을 올린다 | 남은 공간 1 GiB 검사가 DB 를 지키고 업로드만 멈춘다(결정 8절) |
| 사진 공개 범위(사용자 답 (가)) — 초안·지운 페이지의 사진도 uuid 로 열린다 | 사용자가 받아들인 대가다. 고아 사진은 남는다 |
| 행 넣기 실패 뒤 파일 지우기를 시험하지 못한다 | 한계. 코드 읽기로 본다 |
| 실행 jar 에서 TwelveMonkeys 를 못 찾으면 CMYK·ICC JPEG 처리가 달라진다(EXIF 는 직접 읽어 영향 없음) | 4.2 기동 로그 줄, `M7` 로그로 확인 |
| 공개 chunk 여유 약 2.2 kB | 10절 — 공개 JS 는 늘지 않을 것(추정). 경고가 나면 멈추고 1-C2 처분대로 |
| **Linux(CI) 실행이 아직 없다**(1-C2 까지 macOS 로컬) | PR CI 가 처음이다. 측정은 Docker(linux/arm64)라 Linux 다 |

> 2026-12-02(사용자 결정 7.2): 위 표의 「필수 넷 가운데 하나가 gc 뒤에도 422」·「3264×2448 은 gc 뒤에도 … 15.5 MiB 이하」·「긴 변 1921~3839 가 먼저 거부」 세 행은 4.4(띠 읽기)가 대체한다 — 새 위험은 4.4.8 이다. 「7.2 (가) 띠 읽기도 푼다」 는 이 결정으로 (가)를 채택했다는 뜻이 되었다.

검토 초점(시험이 다루지 않지만 사람이 쓸 때 문제가 될 것)
1. 대체 글을 비운 채 넣을 수 있다 — 화면 낭독기 사용자에게 사진이 「이미지」로만 읽힌다.
2. 편집 화면에서 지운 사진도 주소가 살아 있다(고아). 「지웠으니 안 보인다」로 오해할 수 있다.
3. 「줄여서 올려 주세요」가 나는 크기를 편집자가 미리 알 길이 없다(서버 힙 상태에 따라 다르다).

## 16. 구현 때 확인

- openapi-fetch 요청별 `bodySerializer`(3.2) · Tiptap 3 `parseHTML` `getAttrs` 의 거절 꼴(8.1) · `Image.extend` 의 `addAttributes` 꼴.
- `createDirectories` 가 만든 모든 단계에 0700 · umask(5.2).
- MVC `InputStream` 인자가 본문을 읽지 않는다(2.3 의 4 — 원시 소켓 시험이 본다) · `HEAD` · `StrictHttpFirewall` 이 `;`·`//` 를 막는 상태 코드.
- 실행 jar 의 ImageIO 플러그인(4.2) · 비 sRGB ICC 변환의 메모리(4.3) · ICC 입력 만들기는 첫 관문 탐침(0절 ①, 11.2) · TwelveMonkeys 라이선스.
- `-Xlog:gc` 의 `Pause Full (System.gc())` 줄 꼴(11.5) · 응답 본문에서 `id` 를 셸로 뽑아 `media` 행 크기 읽기(11.1).
- busybox wget 로그인·CSRF, `XSRF-TOKEN` 을 심는 경로, `$2y$` BCrypt(11.1) · busybox `date` 의 시간 해상도.
- 파일 끌어 놓기·붙여넣기의 브라우저 기본 동작(8.4).
- 9.1 의 실제 편집기 출력(E8·E11·E12·E14·E15·E1-사진).
- 공개 chunk 크기(10절).

> 결과(2026-12-02): `docs/decisions.md` 「Phase 1-C3 구현 중 결정과 보안 점검」의 「구현 때 확인의 결과」. 이 절의 항목 가운데 **확인 못 한 것**: umask 가 다른 환경·uploads 루트의 권한, `;x`·`//` 경로의 정확한 상태(시험이 413·400 둘 다 받는다), headful Chrome 의 파일 끌어 놓기 기본 동작, Linux(CI) 실행.

## 17. 다른 문서에서 고칠 것 (이 커밋은 스펙 파일 하나만 더한다)

- `docs/decisions.md`: 새 절 「Phase 1-C3 스펙」(정한 것 — 2.3 순서, 4.3 자리·버퍼, 6절 `no-store`, 7절 `alt`, 11절 `M7`; 원문 대조 결과). 18절 결정 다섯은 「Phase 1-C3 스펙 결정 (2026-11-25)」 절로 먼저 더했다. 「1-C1 최종 검토」 표 m-2 의 갈 곳에 「1-C3 스펙 7절」.
- `RequestSizeLimit.java` 머리의 `ponytail:` 줄(2.1), `application.properties` 의 multipart 주석은 그대로(사실이 같다).
- `docs/measure-lightsail.md`: 측정을 돌린 뒤에만 절을 더한다(11.4).
- `CLAUDE.md` 의 측정 규칙에 JDK 이미지가 이미 있다(빌드 `eclipse-temurin:25-jdk`) — 고치지 않는다.

## 18. 결정 (2026-11-25, 역할 에이전트 결정 — 사용자 확인 전)

앞 판의 열린 질문 셋을 정하고, 측정 입력과 순서 둘을 더 정했다. `docs/decisions.md` 「Phase 1-C3 스펙 결정 (2026-11-25)」 에 같은 내용을 적었다.

1. **사진 응답의 캐시 헤더 → (가) 체인 기본 `no-cache, no-store, max-age=0, must-revalidate` 그대로**(6절). 사용자 답 Q22 「캐시 없음」을 글자대로 따른다 — 조율자 판정, 사용자 결정을 뒤집지 않는 쪽. 대가: 사진이 든 페이지를 열 때마다 사진을 다시 내려받는다(Lightsail 대역·디스크 읽기·방문자 데이터, 15절). 결정 원본 4.7 의 `private, max-age=31536000, immutable` 은 채택하지 않는다. **바꾸려면 사용자에게 다시 물어야 한다 — 사용자 몫.**
2. **메모리 검사 → (가)+(나)**(4.3 — 조건부가 아니라 지금 정한다). 검사식·여유 5분의 4·축소 샘플링(`floor`)은 그대로 두고, 검사가 실패하면 `System.gc()` 한 번 뒤 가용량을 다시 재서 한 번 더 검사한다. 그래도 실패하면 422 「사진이 너무 큽니다. 줄여서 올려 주세요」. 결과는 늘 「긴 변 1920(원본이 더 작으면 원본)」 아니면 422 다.
   - (다) `MemoryPoolMXBean.getCollectionUsage` 는 뺀다 — 덜 세어 OOM 쪽으로 틀리는 유일한 안이다.
   - (라) 축소 샘플링을 `ceil(긴 변/1920)` 으로 낮춰 1920 미만으로 저장하는 안은 **채택하지 않는다 — 사용자 몫.** 요청서 `request-core.md:163` 「사진: 긴 변 1920px 로 줄이고」는 목표값이라 1920 미만 저장은 요청서와 다르고, 같은 사진이 힙 상태에 따라 다른 크기로 저장된다. 7.2 를 물을 때 선택지 「거부 대신 낮춰 저장」으로 올린다.
   - 조건: `measure.sh` 의 J2(`-Xss512k -XX:TieredStopAtLevel=1`)와 저장소 문서에 `-XX:+DisableExplicitGC` 가 없다(grep 확인). 있으면 (나)는 아무 일도 하지 않는다(4.3).
   - 시험: `PhotoTest` 가 가용량 공급자를 주입해 갈래 셋(그대로 통과·gc 뒤 통과·422)을 본다. 실제 `System.gc()` 결과에 기대는 시험은 쓰지 않는다(13.1).
3. **`icc` → (나) 본다** — `icc` 도 `main` 과 같은 규칙(201, 긴 변 1920)이어야 PASS(11.2·11.3). 결정 원본 기준 6 보다 엄격해진다. JDK 만으로 비 sRGB ICC JPEG 를 만들 수 있는지와 그 입력이 `JPEGImageReader` 변환 갈래를 타는지(픽셀 값이 바뀌는지)는 **구현 첫 관문에서 탐침**한다(0절 ①). 만들지 못하면 그 항목은 「미실행」이고 1-C3 을 닫지 못한다 — 그때 실제 ICC 파일을 커밋할지(PUBLIC 저장소 — 라이선스·출처)를 따로 정한다. JDK 내장 색 공간에 Display P3 가 없을 수 있다(추정).
4. **`M7` 입력 추가와 7.2 조건 넓힘** — `s=1` 구간의 흔한 사진 JPEG 3264×2448(`p8m`, 800만 화소, EXIF 방향 6)과 JPEG 2560×1920(`p5m`)을 11.2 에 더했다. 판정 갈래는 **201(긴 변 1920)이어야 한다**. 422 면 7.2 조건이 선 것으로 친다(결정 원본보다 엄격). 측정은 사진마다 상태와 결과 크기(폭·높이)를 남긴다(11.1). `main`·`icc`·새 두 장 가운데 하나라도 201·1920 이 아니면 판정은 FAIL 이다 — 사유는 422 면 「7.2」, 그 밖(500·빈 상태·긴 변이 1920 아닌 201)은 그 값을 싣는다(11.3. 7.2 는 메모리 조건이고, 그 밖은 결함이라 7.2 로 묻지 않는다).
5. **측정 앞당김** — 진단 회차(`-Xlog:gc`)에서 유휴 상태의 Full GC 뒤 힙을 함께 잰다(11.5). (나)로 구제되는 범위가 그 숫자로 정해진다(4.3 의 문턱 계산). 계획에서는 `Photo`(순수 함수) → 최소 올리기 API → `M7` 측정을 먼저 하고, 편집기·프런트·E2E 는 그 뒤에 둔다(0절 작업 순서 — 1-C2 IME 관문과 같은 꼴).

**사용자 몫**(역할 에이전트가 정하지 않는다)
- 사진 캐시를 결정 원본 4.7(`private, max-age=31536000, immutable`)로 바꿀지 — Q22 를 다시 묻는다(1).
- 7.2 — 조건이 서면(필수 넷 가운데 하나라도 422, 또는 OOMKilled) 결정 원본의 두 선택지(띠 읽기 / 512MB 에서 거부를 받아들임)에 「거부 대신 낮춰 저장」을 더해 묻는다(2·4).

그 밖(형식 좁힘·썸네일 없음·`alt` 규칙·순서)은 승인된 결정을 뒤집지 않는 좁힘이다.
