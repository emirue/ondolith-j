# Phase 1-C3 페이지 사진 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 편집자(`page.update`)가 A-302 편집기의 「사진」 단추로 jpg·png 를 올린다. 서버는 긴 변 1920px 이하로 다시 인코딩해 저장하고, 본문에 `<img src="/api/media/{id}" alt="…">` 가 들어간다. 발행하면 비로그인 방문자가 그 사진을 본다. EXIF 방향은 픽셀에 반영되고 EXIF 는 남지 않는다. 너무 큰 사진은 펼치기 전에 거부되고, 180m 컨테이너에서도 앱은 죽지 않는다.

**Architecture:**
- 처리는 `shared/Photo.java` 한 파일의 순수 함수다. Spring·HTTP 를 모르고, 가용 메모리는 호출자가 넘기는 공급자로 받는다.
- 올리기는 `admin/MediaUploadController.java`, 서빙은 `ops/MediaController.java` 다. 저장은 `<upload.dir>/media/YYYY/MM/<uuid>` 파일과 V6 `media` 행 한 줄이다.
- 요청 크기 필터는 한 경로만 10 MiB 다. 권한 검사가 본문 읽기보다 먼저다.
- 편집기 쪽(사진 노드·단추·대체 글 칸·올리기 호출)은 `RichEditor.tsx` 한 파일 안에 있어 관리 chunk 에만 실린다.
- **측정을 앞당긴다.** `Photo` → 최소 올리기 API → `M7` 측정 관문을 서빙·정화기·편집기·E2E 보다 먼저 한다(1-C2 IME 관문과 같은 꼴).

**Tech Stack:** Spring Boot 4.1.2, Java 25, TwelveMonkeys ImageIO 3.15.3(새, `imageio-jpeg` 하나 + 전이 다섯), JDK ImageIO(PNG), jsoup 1.24.1, React 19.3.1, Tiptap 3.35.0 + `@tiptap/extension-image` 3.35.0(새), DOMPurify 3.5.0, openapi-fetch 0.17.0, Vitest 5.1.0(jsdom), Playwright 1.65.0, `measure.sh`(Docker).

**Spec:** `docs/superpowers/specs/2026-11-25-phase1c3-media-design.md` — **18절 「결정」이 다른 절보다 우선한다.** 표(2.3 순서, 3.1 오류, 4.3 계산, 9.1·9.2 줄, 11.2 사진, 11.3 판정 입력, 14절 D86)는 베끼지 않고 절 번호와 줄 id 로 가리킨다. 결정 기록은 `docs/decisions.md` 「Phase 1-C3 스펙 결정 (2026-11-25)」.

## Global Constraints

이어받는 것(1-C2 계획 그대로):
- 저장소는 PUBLIC 이다. 실제 메일·홈 경로·비밀을 쓰지 않는다. 시험 값은 누가 봐도 가짜로 쓴다(`*@ondolith.test`, `…-pass-…`, `evil.example`, `U` = `00000000-0000-4000-8000-000000000001`). 측정 관리자 비밀번호는 상수 `measure-only-0000`(일회용 DB)이다.
- TDD. 실패를 눈으로 본 뒤 구현한다. 단언 완화·skip 은 금지다. 이미 통과하는 시험은 구현을 잠시 되돌리거나 망가뜨려 Red 를 한 번 본다.
- 무거운 작업(빌드·Testcontainers·측정·브라우저)은 한 번에 하나만, `nice -n 19` 로 돌린다. Java 명령은 `mise x --` 로 부른다. 빌드·생성 컨테이너는 `--cpus=2`.
- 시험 명령
  - 백엔드 한 클래스: `cd src/back && nice -n 19 mise x -- ./mvnw -q -B test -Dtest=<클래스>`
  - 프런트: `cd src/front && npx vitest run <경로>`
  - E2E 한 파일: `cd src/front && nice -n 19 npx playwright test e2e/<파일> -g "<이름>"`
  - 전체: `nice -n 19 mise run test`, `mise run e2e`
  - 셸: `for t in tests/*.test.sh; do bash "$t" || exit 1; done`
  - 측정: `TARGET=core JAR="$PWD/src/back/target/ondolith-j-0.0.1-SNAPSHOT.jar" LABEL=<라벨> ./measure.sh M7 <회차>`, 끝나면 `./measure.sh clean`
- 시험 HTTP 는 `127.0.0.1` 로 보낸다. 마이그레이션은 앞으로만 간다(V6 하나).
- 오류는 Problem Details, JSON 은 snake_case 다. 사진 422 는 칸 오류가 아니라 `detail` 만이다(`Refused(UNPROCESSABLE_CONTENT, …)`).
- `operation_logs` 는 시험도 비울 수 없다. 행 단언은 증분으로 한다. 사진 올리기는 작업 로그를 남기지 않는다(스펙 12절 원문 대조).
- 정규식은 전체 일치다. Java 는 `matches()`, TS 는 `^…$` 에 `m` 플래그를 쓰지 않는다.
- **API 모양을 바꾸는 커밋(Task 2·5)은 같은 커밋에서** `OpenApiFileTest` 를 고치고 `src/front/openapi.json`·`src/front/src/shared/api/schema.d.ts` 를 다시 만든다(`OpenApiFileTest` 실행 → `cd src/front && npm run gen:api`).
- `/api/admin` 의 GET 이 아닌 새 처리기는 `POST /api/admin/pages/media` 하나다. `ReauthTargetsTest.NOT_TARGETS` 에 넣는다(Task 2).
- 서버 허용 목록을 편집기 출력에 맞춰 넓히지 않는다. 편집기 쪽을 고치거나 멈추고 보고한다.
- CSP 는 지금 정책 그대로다(`img-src 'self'`, `style-src-attr 'none'`). `blob:`·`data:` 를 더하지 않는다. `script-src` 는 어떤 경우에도 넓히지 않는다.
- **IME 관문 E2E 는 묶음에 남는다.** `EXTENSIONS`·도구 막대를 바꾸는 Task(7·8)는 끝에 `npx playwright test e2e/editor.spec.ts -g "IME"` 를 다시 통과시킨다.

1-C3 에서 더하는 것:
- 새 의존성은 둘이다(스펙 1절)
  - 서버: `com.twelvemonkeys.imageio:imageio-jpeg` `3.15.3` 하나를 `pom.xml` 에 판을 적어 넣는다. 전이 `imageio-core`·`imageio-metadata`·`common-lang`·`common-io`·`common-image` 다섯도 3.15.3 이어야 한다.
  - 프런트: `@tiptap/extension-image` `3.35.0`, `npm install --save-exact`, `package-lock.json` 커밋.
- **넣기 직전에 판과 OSV 를 다시 본다**(스펙 1절)
  - 판: `curl -s https://repo1.maven.org/maven2/com/twelvemonkeys/imageio/imageio-jpeg/maven-metadata.xml` 의 `<release>`, `npm view @tiptap/extension-image version`.
  - OSV: `api.osv.dev/v1/querybatch` 에 스펙 1절의 조회 꼴로 POST 한다.
  - 1건이라도 나오면 멈추고 보고한다. 더 새 GA 가 있으면 그 판으로 넣고, 스펙 1절 「배포 소스에서 확인한 것」을 새 판의 소스로 다시 본다.
  - context7 이 되면 TwelveMonkeys·Tiptap Image·openapi-fetch 의 쓰는 이름을 그것으로 확인한다. 안 되면 배포 소스(`-sources.jar`, `node_modules/@tiptap/extension-image/src`)로 본다.
- 고정 값(스펙 그대로)
  - 상한: 사진 경로 본문 `10_485_760` 바이트, 그 밖 `1_048_576`, 화소 `40_000_000`, 긴 변 `1920`
  - 처리: JPEG 품질 `0.85`, 메모리 여유 `8 MiB`·가용량의 `4/5`, 축소 샘플링 `max(1, floor(긴 변 / 1920))`
  - 운영: 남은 디스크 `1 GiB`(기동 인자 `--ondolithj.media.min-free`), 처리 자리 대기 `10초`(`--ondolithj.media.wait`), 처리 자리 `Semaphore(1, true)`
- 서버 문구(스펙 3.1 표 그대로)
  - 413(처리기) 「사진이 너무 큽니다 (한 장에 10MB 까지)」, 413(필터) 「요청 본문이 너무 큽니다」
  - 415 「jpg·png 사진만 올릴 수 있습니다」
  - 422 「사진 형식이 맞지 않습니다」·「사진의 화소가 너무 많습니다」·「사진이 너무 큽니다. 줄여서 올려 주세요」·「사진을 읽을 수 없습니다」
  - 503 「잠시 뒤 다시 시도하세요」·「서버 저장 공간이 모자랍니다. 관리자에게 알리세요」
  - 서빙 404 「사진을 찾을 수 없습니다」(스펙이 침묵 — 「다르게 정한 것」 12)
- 화면 문구(스펙 8절 그대로): 단추 「사진」, 파일 칸 라벨 「사진 파일」, 보내는 중 「올리는 중…」, 칸 「대체 글」, 단추 「대체 글 적용」, 「대체 글에는 < 와 > 를 쓸 수 없습니다」, 「대체 글을 넣을 사진을 먼저 고르세요」, 8.4 막기를 넣을 때만 「사진은 「사진」 단추로 넣으세요」. 네트워크 실패 「사진을 올리지 못했습니다. 다시 시도하세요」(「다르게 정한 것」 15)
- 측정(CLAUDE.md 측정 규칙)
  - 고정 조건 그대로다: 이미지는 `measure.sh` 의 다이제스트, 가상 스레드 끔, HikariCP 기본값. 새로 고정하는 이미지는 생성용 `eclipse-temurin:25-jdk` 하나다.
  - 돌리지 않은 측정을 결과로 적지 않는다. 「떴다」는 HTTP 200 이다. 측정이 끝나면 `bench-*` 를 지운다.
  - `results/` 원본은 눈으로 훑고 `check-public.sh` 를 지난 뒤 커밋한다.
- **판정을 초록으로 만들려고 바꾸지 않는 것**: 메모리 검사식·여유 4/5·`floor` 샘플링·JVM 옵션·컨테이너 메모리·`M7` 사진 목록(스펙 11.2)·판정 함수. 이것을 바꾸는 것은 7.2 의 선택지이고 사용자 몫이다(스펙 18절 2·4).
- 결과는 늘 「긴 변 1920(원본이 더 작으면 원본)」 아니면 422 다. 1920 미만으로 낮춰 저장하는 길(스펙 4.3 의 버린 안 (라))을 만들지 않는다.
- Linux(CI) 실행은 아직 없다. PR CI 가 처음이다.

## 스펙과 다르게(또는 스펙이 침묵해서) 정한 것

1. **올리기 경로의 OpenAPI 는 Task 2 에 둔다.** 스펙 0절 ⑦ 은 「서빙 API·OpenAPI」로 묶었다. 그러나 API 모양이 바뀌는 커밋이 같은 커밋에서 `openapi.json` 을 갱신해야 해서 그렇게 했다. Task 5 는 서빙 몫만 더한다.
2. **관문 앞 「최소 올리기 API」는 `M7` 이 지나는 길 전부다.** 읽기 전 처리 자리, 메모리 버퍼, gc 뒤 다시 재기, 리더 INFO·거부 WARN 줄, 임시 파일 → 이동 → INSERT, 권한 순서, 415·413·422·503 갈래가 여기에 든다. 관문 뒤로 미루는 것은 서빙·정화기·프런트뿐이다. 관문 숫자가 마지막 코드의 힙 쓰임과 같아야 해서다.
3. **스펙 0절 ②(의존성·V6·`upload.dir`)는 그것을 쓰는 Task 에 접는다.** 의존성은 `Photo` 와 함께 Task 1 에, V6·`ondolithj.upload-dir` 은 처리기와 함께 Task 2 에 둔다.
4. **ICC 탐침이 답할 것은 셋이다**(Task 1 Step 1).
   - JDK 만으로 비 sRGB ICC JPEG 를 만들 수 있는가
   - 그 입력이 TwelveMonkeys 의 색 변환 갈래를 타는가
   - 그 변환이 펼친 크기만큼 한 벌 더 잡는가
   - 셋째가 스펙 4.3 계산의 `icc` 줄과 `Photo.need` 의 꼴을 정한다. 그래서 관문 앞에서 답한다.
5. **측정 라벨을 가른다.** `measure()` 가 `rm -rf "$OUT"` 를 하므로, 관문과 마지막 회차가 같은 라벨이면 관문 원본이 지워진다.
   - 관문: `core-1c3-gate`·`core-1c3-gate-gc`
   - 마지막: `core-1c3`·`core-1c3-gc`(스펙 11.4 의 이름)
6. **진단 회차의 스위치는 `M7_DIAG=1` 이다.**
   - 하네스가 `EXTRA_JOPTS` 앞에 `-Xlog:gc:stdout` 을 붙인다.
   - 사진 목록 앞에 `w11j` 를 한 장 더 보낸다. 그 결과는 `gc-probe.txt` 에 적고 `photos-result.txt` 에는 넣지 않는다 — `photo_judge` 의 「같은 이름 둘이면 FAIL」에 걸리지 않게.
   - 진단 회차도 판정 줄을 남기지만 관문 셈(3회)에 넣지 않는다(스펙 11.5).
7. **`photo_inputs_ok` 함수를 둔다.** 스펙 11.2 의 「장마다 ≤ 10,485,760 바이트, 넘으면 하네스 실패」와 「`photos.txt` 로 본다」를 고정 입력으로 시험되는 함수로 한다(CLAUDE.md 측정 규칙 — 판정 로직은 먼저 실패시킨다).
8. **보내는 쪽은 장수 컨테이너 `bench-client`(httpd 이미지) 하나다.** 사진마다 호스트가 `docker exec` 로 보내고 그 사이에 `docker stats` 표본을 뜬다. `cleanup` 이 지운다.
9. **편집기 `Image` 의 `alt` 속성은 읽을 때 `<`·`>` 가 든 값을 버린다.** 스펙 8.1 표에는 없다. 그러나 9.1 불변식(「`img[alt]` 에 `<`·`>` 가 없다」)이 `vectors.json` I12~I15 를 실은 편집기 출력에도 서야 해서 정했다.
10. **업로드 처리기는 `admin/MediaUploadController.java` 다.** 스펙은 서빙만 `ops/MediaController.java` 로 이름 지었다. 관리자 경로 처리기가 모인 `admin` 패키지(`PagesController` 옆)의 관례를 따른다. `GuardCheck` 는 `dev.ondolithj` 밖만 막으므로 어느 쪽이든 기동한다.
11. **필터 수준의 크기 시험은 `RequestSizeLimitTest` 에, 처리기 수준은 `MediaApiTest` 에 둔다.** 스펙 13.2 는 모두 `MediaApiTest` 에 적었다. 413 보안 헤더 도우미 `tooLarge` 가 `shared` 패키지 안에 있어서다.
    - 본문 크기 시험은 헤더만 보내는 원시 소켓 도우미로 본다. 스펙 2.3 마지막 줄의 연결 끊김 흔들림을 피한다.
12. **서빙 404 의 `detail` 은 「사진을 찾을 수 없습니다」다.** 스펙에 문구가 없다. 경로 변수가 UUID 가 아니면 `ApiErrors` 의 기존 404 그대로다.
13. **`MediaApiTest` 의 주 고정물은 `--ondolithj.media.wait=PT0S` 로 띄운다.** 바쁨 시험이 10초를 기다리지 않게 하고, 나머지 시험은 차례로 돌아 영향이 없다. 디스크 부족은 `min-free` 를 `Long.MAX_VALUE` 로 띄운 둘째 고정물(nested 클래스) 하나에서 본다.
14. **`EDITOR_TAGS` 를 지운다.** 불변식 대상이 허용 요소 열둘 전부(`ALLOWED_TAGS`)가 된다(스펙 9.1).
15. **올리기 요청이 던지면(네트워크 실패) 「사진을 올리지 못했습니다. 다시 시도하세요」를 보인다.** 스펙 8.2 는 서버 응답이 있을 때의 문구만 정했다(Review Focus 5).
16. **`POST /api/admin/pages/media` 를 `ReauthTargetsTest.NOT_TARGETS` 에 넣는다.** 스펙 13.2 는 「`ReauthTargetsTest` 의 목록에 없다」고 적었다. 그러나 그 시험은 `/api/admin` 의 GET 이 아닌 처리기를 두 표 가운데 하나로 분류하라고 강제한다. 재인증 대상이 아님(D15:545 일상 편집)을 표에 적는 것이 같은 뜻이다.

## Review Focus

1. **회색조 JPEG·팔레트(색인) PNG** — 흔한 스캔·아이콘 사진이다. 거부되지 않고 RGB(JPEG)·ARGB(PNG)로 다시 인코딩된 `Ok` 여야 한다. Task 1 시험 `회색_JPEG_와_팔레트_PNG_도_다시_인코딩된다`.
2. **짧은 변이 0 으로 내려가는 길쭉한 사진**(파노라마·띠 그림, 예: 20000×3) — 축소한 뒤에도 짧은 변이 1 이상이고 `Ok` 다. 예외나 0 폭 파일이 나면 안 된다. Task 1 시험 `길쭉한_사진은_짧은_변이_1_이상이다`.
3. **같은 파일을 연달아 다시 고르기** — 파일 칸 값이 남으면 브라우저가 `change` 를 내지 않아 아무 일도 없다. 두 번째 고름도 올리기가 돌아야 한다. Task 8 시험 `같은_파일을_다시_골라도_다시_올린다`.
4. **올리는 중에 「사진」을 다시 누르기** — 요청은 하나이고 사진은 한 장만 들어가야 한다. Task 8 시험 `올리는_중에는_다시_눌러도_요청이_하나`.
5. **네트워크가 끊겨 요청이 던지기(fetch 거절)** — 알림이 뜨고 단추가 「올리는 중…」에 멈추지 않고 다시 풀려야 한다. Task 8 시험 `네트워크_실패면_알림이_뜨고_단추가_다시_풀린다`.

---

## 관문 (Task 1~4)

Task 1~4 가 스펙 0절 ①~⑥ 이다. **멈춤 규칙은 둘이다.**
- Task 1 Step 1 의 ICC 탐침이 실패하면 멈춘다.
- Task 4 의 판정이 FAIL 「7.2」 이거나 컨테이너가 죽으면 멈춘다.

Task 5 이후는 관문 통과(Task 4 의 「통과」)를 전제로 한다.

**2026-12-02: Task 4 가 갈래 2(FAIL 「7.2」)로 멈췄고 사용자가 줄 단위(띠) 읽기로 정했다(결정 7.2). Task 12~15(이 파일 끝)를 Task 5 앞에 한다 — 번호만 뒤에 붙였을 뿐 순서는 4 → 12 → 13 → 14 → 15 → 5 다. Task 15(관문 재판정)의 통과가 새 관문이다.**

### Task 1: ICC 탐침과 처리 `Photo` (스펙 1·4절, 13.1) — 관문 ①②③

**Files:**
- Modify: `src/back/pom.xml`
- Create: `src/back/src/main/java/dev/ondolithj/shared/Photo.java`, `src/back/src/test/java/dev/ondolithj/shared/PhotoTest.java`
- 스크래치(커밋하지 않음): 세션 스크래치 폴더 아래 `twelvemonkeys/`(jar)·`probe/`(탐침 코드) — 서로 다른 폴더

**Interfaces:**
- Produces(`Photo.java`, `public final class Photo` — 정적 메서드만)
  - `public sealed interface Result permits Ok, Bad`
  - `public record Ok(String mime, int width, int height, long bytes) implements Result` — `mime` 은 `image/jpeg`·`image/png`, `bytes` 는 `out` 에 쓴 크기
  - `public enum Reason { MISMATCH, PIXELS, MEMORY, UNREADABLE }` — 스펙 3.1 의 422 네 문구와 차례로 짝이다
  - `public record Bad(Reason reason, long need, long before, long after) implements Result`
    - 숫자 셋은 `MEMORY` 일 때만 채우고, 그 밖은 0 이다.
    - `before`·`after` 는 gc 앞·뒤 가용량, `need` 는 필요량이다. 처리기의 WARN 줄이 쓴다.
  - `public static Result process(byte[] in, String declared, LongSupplier available, Path out)`
    - 단계는 스펙 4.1 의 1~10 그대로다. `declared` 는 처리기가 이미 415 로 거른 두 값 가운데 하나다.
    - `out` 은 이미 있는 0600 파일이고, 그 위에 덮어 쓴다.
    - 디코드·인코드·쓰기의 `IOException` 은 모두 `Bad(UNREADABLE, 0, 0, 0)` 이다.
  - `static long need(long decodedPixels, int bytesPerPixel, long resultPixels)` = `decodedPixels × bytesPerPixel + resultPixels × 8 + 8_388_608`(스펙 4.3)
    - Step 1 (c) 가 「한 벌 더」면 넷째 인자 `int decodedCopies`(1 또는 2)를 더한다.
    - 검사는 정수로 `need * 5 <= available * 4` 다.
  - `static final long MAX_PIXELS = 40_000_000L`, `static final int LONG_EDGE = 1920`
  - `public static String jpegReaderName()` — `ImageIO.getImageReadersByFormatName("jpeg")` 첫 리더의 클래스 이름(처리기 INFO 줄과 시험이 쓴다)
- 시험 도우미(`PhotoTest` 안): `jpeg(int w, int h)`·`png(int w, int h, int type)` 는 ImageIO 로 만든다. `withExif(byte[] jpeg, int orientation)` 는 SOI 뒤에 APP1 Exif(TIFF 머리 + 방향 태그 하나)를 바이트로 끼운다. `iccJpeg(...)` 는 Step 1 에서 찾은 방법이다. 고정 바이너리 파일은 커밋하지 않는다.

- [ ] **Step 1: ICC 탐침**(스펙 0절 ①, 11.2 `icc`, 18절 3 — `pom.xml` 을 건드리기 전, 스크래치 클래스패스로)
  - jar 받기: Maven Central 에서 3.15.3 의 여섯 jar 와 `imageio-jpeg-3.15.3-sources.jar` 를 스크래치 `twelvemonkeys/` 에 받는다.
  - 탐침 코드: `probe/Probe.java` 에 쓰고 `mise x -- java -cp "<twelvemonkeys>/*" <probe>/Probe.java` 로 돌린다.
  - 세 물음에 답한다.
    - **(a) 만들 수 있나**
      - 400×300 의 같은 그림을 둘로 쓴다. 하나는 JDK JPEG writer 의 `javax_imageio_jpeg_image_1.0` 메타데이터에 `app2ICC` 노드(`setUserObject(ICC_Profile.getInstance(ColorSpace.CS_LINEAR_RGB))`)를 단 것이고, 하나는 ICC 가 없는 것이다.
      - 앞 파일에 APP2 `ICC_PROFILE` 세그먼트가 있으면 「만들었다」. 노드 이름·위치는 JDK `JPEGImageWriter` 문서로 확인한다.
    - **(b) 변환 갈래를 타나**: 둘을 TwelveMonkeys 리더로 읽어 중간 회색 영역의 채널 평균 차가 JPEG 오차보다 확실히 크면 「탔다」. 차이 값을 기록한다.
    - **(c) 한 벌 더 잡나**
      - `JPEGImageReader` 소스 340·423~453행 근처에서 `ColorConvertOp.filter` 의 대상이 새 래스터인지(`null`·새 `BufferedImage`) 제자리인지 읽는다.
      - 변환이 일어나는 조건(어떤 프로파일을 sRGB 가 아니라고 보는지)도 함께 적는다.
  - 판정
    - **(a) 나 (b) 가 아니면 여기서 멈추고 주 세션에 보고한다(사용자 질문 — 실제 ICC 파일을 커밋할지, PUBLIC 저장소의 라이선스·출처. 스펙 18절 3).** `pom.xml` 을 건드리지 않는다.
    - (c) 의 답은 `Photo.need` 의 꼴과 아래 ICC 시험 둘째 줄을 정한다. 「한 벌 더」면 그 조건(TwelveMonkeys 가 변환하는 조건과 같게)에서만 펼친 크기를 두 번 센다.
  - 결과(만든 방법·차이 값·소스 행·조건)는 Task 11 결정 문서 몫으로 메모해 둔다. 스크래치는 Step 3 뒤에 지운다.
- [ ] **Step 2: 판·OSV 다시 보기**(Global Constraints 규칙)
  - `<release>` 가 3.15.3 이 아니면 그 판으로 Step 1 의 (b)·(c) 를 다시 돌린다.
  - OSV 는 여섯 이름 × 판을 querybatch 로 본다. 0건이 아니면 멈추고 보고한다.
- [ ] **Step 3: 넣기**
  - `pom.xml` 에 `com.twelvemonkeys.imageio:imageio-jpeg` `<version>3.15.3</version>` 한 덩어리를 넣는다.
  - `nice -n 19 mise x -- ./mvnw -q -B dependency:tree -Dincludes=com.twelvemonkeys.*` 로 여섯이 모두 3.15.3·compile 인지 본다.
  - POM `<licenses>` 로 라이선스를 확인해 메모한다(스펙 1절 「추정」을 닫는다).
- [ ] **Step 4: 실패하는 시험**(`PhotoTest`, Spring 없음, 입력은 시험이 만든다)
  - **첫 Red** `JPEG_4000x3000_은_1920x1440_JPEG_이고_APP1_이_없다`: `Ok("image/jpeg", 1920, 1440, 파일 크기)`. 결과 바이트를 마커 단위로 걸어 `FF E1` 이 없다.
  - `작은_PNG_는_크기가_같고_바이트가_다르며_투명이_남는다`: 1000×800 ARGB, 한 화소 알파 0 → `Ok("image/png", 1000, 800, …)`, 결과 ≠ 입력, 그 화소 알파 0.
  - `방향_여덟_가지가_픽셀과_크기에_반영된다`(1~8 매개변수)
    - 입력은 64×32, 네 사분면이 빨강·초록·파랑·흰색이다.
    - 결과의 네 모서리 안쪽 4px 화소 색이 방향마다 기대 사분면이다(채널 차 ≤ 40).
    - 폭·높이: 5~8 은 32×64, 1~4 는 64×32.
  - `방향_없음_0_9_깨진_EXIF_는_1로_본다`(깨진 EXIF: TIFF 머리만 있고 IFD 가 잘림)
  - `입력의_COM_APPn_꼬리_표지가_결과에_없다`: COM·APP12 와 EOI 뒤에 `<script>x</script>` 를 넣는다 → 결과 바이트에 `<script` 가 없다.
  - `선언과_내용이_다르면_MISMATCH`: (`image/png`, JPEG 내용)·(`image/jpeg`, PNG 내용)·(`image/png`, GIF 내용)
  - `빈_바이트와_잡음은_UNREADABLE`
  - `화소_상한은_디코드_전이다`
    - IHDR 8000×6000 + 망가진 IDAT 인 PNG → `PIXELS`(디코드했다면 `UNREADABLE`)
    - SOF 에 8000×6000 을 적고 본문을 자른 JPEG → `PIXELS`
  - `메모리_거부는_디코드_전이다`: 정상 머리 + 망가진 본문 + 늘 1 을 내는 공급자 → `MEMORY`(디코드했다면 `UNREADABLE`)
  - 메모리 갈래 셋(스펙 13.1, 18절 2). 공급자는 정해 둔 값을 차례로 내고 불린 횟수를 센다.
    - `첫_값이_넉넉하면_공급자를_한_번만_부른다` → `Ok` 긴 변 1920, 횟수 1
    - `첫_값이_모자라고_둘째가_넉넉하면_1920_으로_Ok_공급자_두_번`
    - `두_값이_모두_모자라면_MEMORY_공급자_두_번_숫자를_싣는다`
      - 망가진 본문을 쓴다.
      - `Bad.before`·`after` 가 공급자의 두 값이고, `need` 는 `Photo.need(…)` 와 같다.
  - `경계는_필요량의_5_4_배면_통과_1_작으면_거부`
    - 크기는 `need` 가 4 의 배수가 되게 고른다.
    - 기대 필요량은 시험이 `Photo.need(펼칠 화소, 시험이 아는 화소당 바이트, 결과 화소)` 로 계산한다.
  - `16비트_RGBA_PNG_는_화소당_8바이트로_센다`: 16비트 RGBA PNG 에 `need(…, 4, …) × 5/4` 를 주면 `MEMORY`, `need(…, 8, …) × 5/4` 면 `Ok`.
  - `큰_zTXt_를_단_PNG_도_처리되고_결과에_그_덩어리가_없다`
  - `비_sRGB_ICC_JPEG_는_변환되어_1920_이고_ICC_없는_같은_픽셀과_값이_다르다`(Step 1 의 방법으로 4000×3000)
  - (Step 1 (c) 가 「한 벌 더」일 때만) `비_sRGB_ICC_JPEG_의_필요량은_펼친_크기를_두_번_센다`: 경계 시험과 같은 꼴로 `decodedCopies` 2 의 경계를 본다. 같은 크기 ICC 없는 JPEG 는 1 의 경계에서 통과한다.
  - `원본이_임시_폴더에_닿지_않는다`
    - 처리 전후 `java.io.tmpdir` 의 `imageio*` 파일 수가 같다.
    - 시험이 처음에 `ImageIO.setUseCache(true)` 를 걸고 `finally` 에서 이전 값으로 되돌린다. 같은 JVM 에서 처리기 생성자(Task 2)가 전역으로 `false` 를 걸었어도, `ByteArrayImageInputStream` 을 `ImageIO.createImageInputStream` 으로 바꾸는 변이에 실패하게 하려는 것이다.
  - `JPEG_리더는_TwelveMonkeys_것이다`: `Photo.jpegReaderName()` 이 `com.twelvemonkeys.` 로 시작한다.
  - Review Focus 1 `회색_JPEG_와_팔레트_PNG_도_다시_인코딩된다`: `TYPE_BYTE_GRAY` JPEG → `Ok("image/jpeg")`, 결과를 읽으면 밴드 3. `TYPE_BYTE_INDEXED` PNG → `Ok("image/png")`, 결과 밴드 4.
  - Review Focus 2 `길쭉한_사진은_짧은_변이_1_이상이다`: PNG 20000×3 → `Ok` 1920×1, 3×20000 → `Ok` 1×1920, 파일을 다시 읽어도 그 크기다.
- [ ] **Step 5: Red** — `-Dtest=PhotoTest` → 컴파일 실패(`Photo` 없음)를 본다.
  - 그다음 껍데기(입력을 `out` 에 그대로 쓰고 `Ok(declared, 원본 폭, 원본 높이, …)`)로 돌린다. 「APP1 없음」·「1920」·「방향」이 실패하는 것을 본다.
- [ ] **Step 6: 구현** — 스펙 4.1·4.3 그대로다.
  - 화소당 바이트는 `reader.getImageTypes(0)` 첫 형의 `밴드 수 × 표본 비트 / 8` 이다.
  - 축소 뒤 크기는 `max(1, round(…))` 로 짧은 변을 1 이상으로 둔다(Review Focus 2).
  - 클래스 머리에 `ponytail:` 두 줄을 단다(스펙 4.1): 점 샘플링 + 이중선형의 잔무늬, 처리 시간 상한 없음.
- [ ] **Step 7: Green + 변이 Red**(하나씩 걸고 되돌린다)
  - gc 뒤 다시 재지 않고 첫 값을 다시 쓰면 → 둘째 갈래가 실패한다.
  - 통과해도 다시 재면 → 첫 갈래(횟수 1)가 실패한다.
  - 화소당 바이트를 4 로 고정하면 → 16비트 시험이 실패한다.
  - `setIgnoreMetadata` 를 빼면 → zTXt 시험이 실패하는지 본다. 실패하지 않으면 그 사실을 적는다.
- [ ] **Step 8: 커밋** `사진 1: ICC 탐침, TwelveMonkeys 3.15.3, 처리 Photo(형식·화소·메모리 검사는 디코드 전, EXIF 방향, 재인코딩)`

### Task 2: 최소 올리기 API — V6·`upload-dir`·크기 필터 한 행·처리기·저장 (스펙 2·3·5절, 13.2 올리기 몫) — 관문 ②④

**Files:**
- Create: `src/back/src/main/resources/db/migration/V6__media.sql`, `src/back/src/main/java/dev/ondolithj/admin/MediaUploadController.java`, `src/back/src/test/java/dev/ondolithj/admin/MediaApiTest.java`
- Modify: `src/back/src/main/java/dev/ondolithj/Launcher.java`(속성 한 줄), `shared/RequestSizeLimit.java`
- Modify(시험): `TestHttp.java`(원시 소켓 도우미), `auth/AuthFixture.java`(`uploads` 필드), `shared/RequestSizeLimitTest.java`, `MigrationTest.java`, `auth/ReauthTargetsTest.java`, `OpenApiFileTest.java`
- Modify(생성): `src/front/openapi.json`, `src/front/src/shared/api/schema.d.ts`

**Interfaces:**
- Consumes: `Photo.process`·`Ok`·`Bad`·`Reason`·`jpegReaderName()`(Task 1).
- `Launcher.startRunning` 의 속성 표에 `"ondolithj.upload-dir", config.uploadDir().toString()` 한 줄(스펙 5.1).
- `RequestSizeLimit`
  - `public static final long MEDIA_MAX = 10_485_760`, `static final String MEDIA_PATH = "/api/admin/pages/media"`
  - `static long limit(HttpServletRequest r)` — `"POST".equals(r.getMethod()) && MEDIA_PATH.equals(r.getRequestURI())` 면 `MEDIA_MAX`, 아니면 `MAX`.
  - `Content-Length` 검사와 `Counted(request, limit)`·`CountingStream(in, limit)` 가 이 값을 쓴다.
  - 머리의 `ponytail:` 줄을 이 행의 설명으로 바꾼다(스펙 2.1).
- `V6__media.sql` — 스펙 5.4 의 SQL 그대로(머리 주석 세 줄 포함).
- `MediaUploadController`(package-private 클래스)
  - 생성자 인자
    - `JdbcClient jdbc`
    - `@Value("${ondolithj.upload-dir}") Path uploadDir` — 값이 없으면 기동이 실패한다
    - `@Value("${ondolithj.media.min-free:1073741824}") long minFree`
    - `@Value("${ondolithj.media.wait:10s}") Duration wait`
  - 생성자 본문: `ImageIO.setUseCache(false)`, `ImageIO.scanForPlugins()`, INFO 한 줄 `JPEG 리더: <Photo.jpegReaderName()>`.
  - 필드 `private final Semaphore slot = new Semaphore(1, true)`
  - `record MediaCreated(UUID id, String url)`
  - 메서드 시그니처: `@AdminPermission(Permission.PAGE_UPDATE) @PostMapping("/api/admin/pages/media") ResponseEntity<MediaCreated> upload(@RequestHeader(value = "Content-Type", required = false) String type, @Parameter(hidden = true) InputStream body, @AuthenticationPrincipal Actor actor)`
    - `consumes` 를 쓰지 않는다(스펙 2.3).
  - 본문 순서(스펙 2.3 의 6~10)
    1. 정확히 `image/jpeg`·`image/png` 가 아니면 415.
    2. 월 폴더를 0700 으로 만든다(`createDirectories` + `PosixFilePermissions.asFileAttribute(rwx------)`). 남은 공간 < `minFree` 면 503.
    3. `slot.tryAcquire(wait)` 실패면 503.
    4. `try { body.readAllBytes() } catch (RequestSizeLimit.TooLarge)` → 413(처리기 문구). 빈 본문이면 422 「사진을 읽을 수 없습니다」.
    5. 같은 월 폴더에 `Files.createTempFile(dir, ".up-", ".tmp", rw-------)` 를 만든다.
    6. `Photo.process(bytes, type, AVAILABLE, tmp)` 를 부른다.
       - `Bad` 면 422 네 문구 가운데 하나를 낸다.
       - `MEMORY` 면 WARN 한 줄을 남긴다: `need`·`before`·`after`·`maxMemory`(바이트 숫자만).
    7. `Files.move(tmp, <월 폴더>/<id>, ATOMIC_MOVE)` 한다.
    8. `INSERT INTO media (id, uploader_id, stored_path, mime_type, width, height, byte_size) VALUES (?…)` 한 문장. 실패하면 파일을 지우고 다시 던진다.
    9. 201 `MediaCreated(id, "/api/media/" + id)` 를 낸다.
    - `finally`: 임시 파일 지우기, `slot.release()`(얻었을 때만).
  - `AVAILABLE` = `() -> { Runtime r = Runtime.getRuntime(); return r.maxMemory() - (r.totalMemory() - r.freeMemory()); }`
  - `id = UUID.randomUUID()` 다. 경로의 연·월은 `LocalDate.now(ZoneOffset.UTC)` 로 정한다.
  - `ponytail:` 셋(스펙 3.1·4.3·5.2)
    - `ClientAbortException` 이 500 로그 한 줄로 남는다.
    - 느린 본문이 처리 자리를 쥔다.
    - POSIX 가 아닌 파일시스템은 500 이다.
  - OpenAPI(스펙 3.2)
    - `@io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = {image/jpeg, image/png 각각 string·binary})`
    - 201 `MediaCreated`
    - 413·415·422·503 `@ApiResponse`(기존 꼴, `application/problem+json`)
- Produces(시험 도우미)
  - `TestHttp.headersOnly(String method, String path, String... headerLines): int`
    - 원시 소켓으로 요청 줄과 머리만 보내고 본문은 보내지 않는다. 5초 안에 온 응답 줄의 상태를 낸다. 응답이 없으면 `-1` 이다.
    - 쿠키·CSRF 는 호출자가 `cookie()`·`xsrf()` 값으로 머리 줄에 넣는다. 세션 쿠키 이름은 구현 때 확인한다.
  - `TestHttp.sendStream(String method, String path, String contentType, Supplier<InputStream> body, boolean csrf): CompletableFuture<HttpResponse<String>>` — chunked 로 비동기 전송한다(`BodyPublishers.ofInputStream`, `send` 와 같은 CSRF 처리). 바쁨 시험이 반쯤 보내고 래치에서 멈추는 스트림을 넘긴다.
  - `AuthFixture.uploads: Path` — `startWith` 가 만든 `dir.resolve("u")`.

- [ ] **Step 1: 실패하는 시험**
  - `RequestSizeLimitTest`(필터 수준, 「다르게 정한 것」 11)
    - **첫 Red** `사진_경로만_10MiB_까지_받는다`
      - 익명 `headersOnly("POST", "/api/admin/pages/media", "Content-Length: 2097152")` 가 413 이 아니다(401·403).
      - `Content-Length: 10485761` 이면 413 이다. 그 경우는 일반 요청으로 보내 `tooLarge` 의 보안 헤더 넷을 본다.
    - `사진_경로의_변형과_다른_경로는_1MiB_그대로`
      - `/api/admin/pages` 2 MiB → 413
      - `/api/admin/pages/media/`·`/api/admin/pages/media;x`·`//api/admin/pages/media` 2 MiB → 413 또는 400
      - `GET /api/admin/pages/media` 2 MiB → 413
    - `설치_컨텍스트의_사진_경로_2MiB_는_404_이고_본문을_읽지_않는다`(기존 `설치_컨텍스트에도_걸린다` 의 고정물)
  - `MediaApiTest`(`AuthFixture.start(false, "--ondolithj.media.wait=PT0S")`, 편집자 = `editor` 역할)
    - **Red** `편집자가_JPEG_를_올리면_201_과_행과_0600_파일`
      - 4000×3000 JPEG → 201 `{id, url = "/api/media/" + id}`
      - 행: `uploader_id`, `stored_path` 꼴 `media/YYYY/MM/<id>`, `image/jpeg`, 1920×1440, `byte_size` = 파일 크기
      - 권한: 파일 `rw-------`, `media`·`YYYY`·`MM` 폴더 `rwx------`
      - 월 폴더에 `.up-*.tmp` 가 없고, `operation_logs` 증분이 0 이다.
    - `권한이_먼저_본문을_보내지_않아도_5초_안에_401_403`
      - `headersOnly`, `Content-Length: 10485760`, `Content-Type: image/jpeg`
      - 기대: 익명(CSRF 있음) 401, `page.create` 만 403, `admin.access` 없이 `page.update` 만 403, 편집자 CSRF 없음 403
      - 그 뒤 `media` 행 0, `uploads` 아래 파일 0(임시 파일 포함)
      - Red 를 보는 법: 처리기 첫 줄에서 본문을 읽게 잠시 바꾸면 `-1` 로 실패한다.
    - `익명_multipart_는_415_가_아니라_401`
    - `편집자_multipart_10MiB_는_415_이고_파일이_생기지_않는다`(`uploads`·`java.io.tmpdir` 의 새 파일 0)
    - `text_plain_과_매개변수가_붙은_image_jpeg_는_415`(`image/jpeg;charset=x`)
    - `chunked_10MiB_초과는_413_이고_500_이_아니다`(`TestHttp.send(…, chunked = true, csrf = true)`, 처리기 문구, 행·파일 0)
    - `정확히_10MiB_잡음은_422_읽을_수_없음`
    - `폼_10MiB_는_CSRF_헤더가_없으면_413_있으면_415`
    - `형식이_다르면_422_화소가_많으면_422`(문구 둘, 입력은 `PhotoTest` 와 같은 꼴을 이 파일에서 만든다)
    - `바쁘면_503_이고_첫_요청은_마저_보내면_201`
      - 첫 요청: `sendStream` 에 반쯤 내준 뒤 래치에서 멈추는 `InputStream`
      - 그동안 둘째 요청 → 503 「잠시 뒤 다시 시도하세요」
      - 래치를 풀면 첫 요청이 201 이다.
    - nested `Disk`(`--ondolithj.media.min-free=9223372036854775807`) `남은_공간이_모자라면_503_이고_행도_파일도_없다`
  - `MigrationTest.V6_이_media_표와_CHECK_둑을_만든다`: `stored_path` 에 `media/../../etc/passwd`·`/abs`·`media/2026/11/X` 를 직접 INSERT 하면 CHECK 위반, `mime_type` `image/svg+xml` 도 위반이다.
  - `ReauthTargetsTest`
    - `NOT_TARGETS` 에 `"POST /api/admin/pages/media"` 를 더한다.
    - 루프 `대상_아님은_창이_닫혀도_재인증_type_을_내지_않는다` 에서 이 키만 `http.send("POST", "/api/admin/pages/media", "image/png", <작은 PNG>, false, true)` 로 보낸다. `call` 의 switch 에는 이 키를 위한 줄을 두지 않는다.
  - `OpenApiFileTest`: 새 경로의 `requestBody` 에 `image/jpeg`·`image/png` 두 형(`string`·`binary`)이 있다. 201 스키마 `MediaCreated` 의 칸은 `id`·`url` 이고, 413·415·422·503 이 있다.
  - `GuardCheckTest` 는 고치지 않고 통과해야 한다.
- [ ] **Step 2: Red** — `-Dtest='RequestSizeLimitTest,MediaApiTest,MigrationTest,ReauthTargetsTest,OpenApiFileTest'` → 사진 경로 2 MiB 413·처리기 없음(404)·V6 없음·`unclassified` 없음·문서에 경로 없음을 본다.
- [ ] **Step 3: 구현** — 위 Interfaces.
- [ ] **Step 4: Green** — 백엔드 전체 → `cd src/front && npm run gen:api && npm run typecheck`.
  - 변이 Red(하나씩 되돌린다)
    - 415 검사를 `consumes` 로 옮기면 → `익명_multipart_는_415_가_아니라_401` 이 실패한다.
    - `tryAcquire` 를 본문 읽기 뒤로 옮기면 → 바쁨 시험이 실패하는지 본다. 실패하지 않으면 적는다.
    - `TooLarge` 바꾸기를 빼면 → chunked 시험이 500 으로 실패한다.
- [ ] **Step 5: 커밋** `사진 2: V6 media, 올리기 API(권한이 본문보다 먼저, 한 경로 10 MiB, 처리 자리 하나, 0600·0700 저장), OpenAPI`

### Task 3: 측정 하네스 `M7` — 판정 함수와 셸 시험 먼저, 입력 생성기 (스펙 11.1~11.3, 13.5) — 관문 ⑤

**Files:**
- Modify: `measure.sh`, `tests/measure.test.sh`
- Create: `scripts/measure-photos.java`

**Interfaces:**
- 판정부(source 되는 순수 함수, Docker 없음)
  - `scenario`: `M7) echo "384m 128MB 180m J2 512"`(S7 과 같다)
  - `m7_target_ok` — `[ "${TARGET:-bench}" = core ]`
  - `PHOTOS="main icc p8m p5m big w43j w11j w43p w11p w11p16"`(스펙 11.2 표의 순서 = 보내는 순서), `PHOTO_MUST="main icc p8m p5m"`
  - `photo_inputs_ok <photos.txt 내용>`
    - 줄은 `이름 형식 폭 높이 바이트` 다.
    - 이름이 `PHOTOS` 와 순서까지 같아야 한다.
    - 형식·폭·높이가 11.2 표와 같아야 한다. `jpeg`·`png` 이고, `icc` 는 `jpeg 4000 3000` 이다.
    - 바이트는 숫자이고 `0 < b ≤ 10485760` 이어야 한다.
    - 어긋나면 사유를 stderr 에 내고 exit 1 이다.
  - `photo_judge <부하 뒤 상태> <OOM 건수> <health 상태> <이름=상태:폭x높이 …>` → `PASS` 또는 `FAIL:<사유>`(exit 1). 규칙·사유 문구는 스펙 11.3 그대로다.
- 실행부
  - `JDK_IMAGE=eclipse-temurin:25-jdk@sha256:<인덱스 다이제스트>` — 값은 `docker buildx imagetools inspect eclipse-temurin:25-jdk` 의 첫 Digest 줄로 확인한다. `check_platform`·`env` 의 이미지 목록에 더한다.
  - `CLIENT=bench-client` — `cleanup` 이 `APP`·`DB` 와 함께 지운다.
  - `main`: `M7) measure "$@"`, 사용법 줄과 `hf` 문구에 M7.
  - `measure()` 의 M7 갈래
    - 시작에서 `m7_target_ok || hf "M7 은 TARGET=core 만"`
    - 네트워크·DB 전에 입력을 만든다: `docker run --rm --cpus=2 --user "$(id -u):$(id -g)" -v "$ROOT/scripts":/s:ro -v "$CORE_DIR/photos":/out "$JDK_IMAGE" java /s/measure-photos.java /out > "$OUT/photos.txt"` → `photo_inputs_ok` 실패면 `hf`
      - `CORE_DIR` 를 만드는 줄을 이 앞으로 옮긴다.
    - 1~6단계(DB·앱·기동 200·데우기·유휴)는 그대로다.
    - 7단계 대신 `photo_run` 을 한다(스펙 11.1 의 2~5).
      - 관리자를 만든다: httpd 이미지 `htpasswd -nbBC 10 x measure-only-0000` → `psql` 로 `users`(`measure@ondolith.test`)·`user_roles`(`roles.key = 'admin'`).
      - `$2y$` 를 Spring 이 받는지는 구현 때 확인한다. 안 받으면 앞 세 글자를 `$2a$` 로 바꾼다.
      - `bench-client` 를 띄운다: httpd 이미지, `sleep 3600`, `-v "$CORE_DIR/photos":/photos:ro`, 같은 네트워크.
      - 로그인
        - `wget -S` 로 `/api/health` 를 받아 응답 머리의 `XSRF-TOKEN` 을 읽는다(`TestHttp.send` 가 같은 경로로 토큰을 받는다).
        - `POST /api/auth/login` 에 `{"email": "measure@ondolith.test", "password": "measure-only-0000"}` 를 보내고 세션 쿠키를 읽는다.
        - busybox 로 안 되면 스펙 11.1-3 의 대안(`-p 127.0.0.1::8080` + 호스트 `curl`)으로 바꾸고 이유를 적는다.
      - 사진은 `PHOTOS` 순서로 한 장씩 보낸다.
        - `docker exec bench-client sh -c '<시각>; wget -S --post-file … ; <시각>'` 꼴로 보낸다.
        - 상태와 응답 본문의 `id` 를 셸로 뽑는다(꼴은 구현 때 확인). 201 이면 `psql` 로 `media` 의 `width`·`height` 를 읽는다.
        - `$OUT/photos-result.txt` 에 `이름 상태 폭 높이 초` 를 적는다. 422 면 `-` 다.
        - 장마다 `docker stats` 표본을 `samples-photos.txt` 에 남긴다.
      - 뒤: `state`, `OutOfMemoryError` 건수, `/api/health` 상태, `memory.peak` 를 잰다.
        - 로그 끝 40줄을 `redact` 한다.
        - `JPEG 리더:`·사진 거부 WARN 줄은 `grep` 해 `photo-log.txt` 에 둔다(`redact`).
    - `M7_DIAG=1`(「다르게 정한 것」 6)
      - `EXTRA_JOPTS="-Xlog:gc:stdout${EXTRA_JOPTS:+ $EXTRA_JOPTS}"` 로 앱을 띄운다.
      - 유휴 뒤 `w11j` 를 먼저 한 장 보낸다. 그 결과는 `gc-probe.txt` 에 적는다.
      - 로그의 `Pause Full` 줄 전부를 `gc-full.txt` 에 둔다.
    - `summary.txt` 는 `finish` 를 쓰지 않고 같은 `키=값` 꼴로 쓴다.
      - `시나리오=M7 회차=n 판정=… 진단=예|아니오`
      - `기동(s)= 앱유휴(MiB)= DB유휴(MiB)=`
      - `앱cgroup최고(MiB)= 사진중앱최고표본(MiB)=`
      - `사진=<photo_judge 인자>`
    - 유휴 값을 숫자로 못 읽으면 PASS 로 두지 않는다(기존 꼴). `scripts/summarize.sh` 는 `S*` 만 읽는다 — 그대로 둔다.
- `scripts/measure-photos.java`(JDK 25 단일 파일 실행, JDK 만 쓴다)
  - `<폴더>` 에 `<이름>.jpg|.png` 열 장을 쓰고 stdout 에 `photos.txt` 줄을 낸다.
  - 씨앗은 고정이라 회차마다 같은 바이트다. 꼴은 스펙 11.2 표 그대로다.
    - JPEG 는 매끈한 색면 + 고정 잡음이다. 목표 3~6 MB 이고, 품질 값은 `photos.txt` 를 보고 정한다.
    - EXIF 방향 6 은 `PhotoTest.withExif` 와 같은 바이트 꼴로 넣는다.
    - `icc` 는 Task 1 Step 1 의 방법으로 만든다.
    - PNG 는 압축이 잘 되는 색면이다. 16비트 `w11p16` 이 10 MiB 를 넘으면 더 매끈하게 고친다.
  - 측정 앱 `bench/` 와 무관한 새 파일이다.

- [ ] **Step 1: 실패하는 셸 시험**(`tests/measure.test.sh` 에 절 셋)
  - `scenario M7` 이 `scenario S7` 과 같다. `m7_target_ok` 는 `TARGET=core` 면 0, `bench`·빈 값이면 1 이다.
  - `photo_inputs_ok`
    - 맞는 열 줄 → 0
    - 한 장 10485761 바이트 → 1
    - `icc` 줄 없음 → 1
    - 순서 바뀜 → 1
    - `main` 폭 3999 → 1
    - 바이트 `x` → 1
  - `photo_judge`: 스펙 11.3 의 고정 입력 표 전부다(`R` 과 그 변형 열다섯 줄 — 「7.2」 가 사유에 있는지·없는지까지).
- [ ] **Step 2: Red** — `bash tests/measure.test.sh` → `photo_judge`·`photo_inputs_ok`·`m7_target_ok` 가 없어 FAIL 줄이 나고 exit 1 이다(`scenario M7` 줄도 실패).
- [ ] **Step 3: 구현** — 판정부 함수. 셸 시험 Green(`for t in tests/*.test.sh; …`). 통과 숫자를 적는다.
- [ ] **Step 4: 실행부와 생성기** — 위 Interfaces.
  - 생성기만 먼저 돌려 본다: `docker run --rm --cpus=2 … "$JDK_IMAGE" java /s/measure-photos.java /out`. `photo_inputs_ok` 가 통과하는지 보고, 나온 파일은 스크래치에서 지운다.
- [ ] **Step 5: 시운전 1회(결과로 쓰지 않는다)**
  - Task 2 의 트리로 jar 를 빌드한다: `cd src/back && nice -n 19 mise x -- ./mvnw -q -B -DskipTests package`.
  - `TARGET=core JAR=… LABEL=core-1c3-try ./measure.sh M7 1` 을 돌린다. 하네스 실패(exit 2) 없이 `summary.txt` 가 나오면 된다.
  - 결과 폴더 `results/core-1c3-try/` 는 지우고 커밋하지 않는다. 끝나면 `./measure.sh clean`.
- [ ] **Step 6: 커밋** `사진 3: 측정 M7(코어 jar, 180m) — 판정 photo_judge·입력 검사 셸 시험, 입력 생성기, 진단 회차 스위치`

### Task 4: 측정 관문 — `M7` 3회 + 진단 1회 (스펙 11.4·11.5, 18절 4·5) — 관문 ⑥

**Files:**
- Create: `results/core-1c3-gate/`, `results/core-1c3-gate-gc/`(원본)
- Modify: `docs/measure-lightsail.md`(「Phase 1-C3 코어 jar 사진 측정」 절의 「관문」 소절)

- [ ] **Step 1: jar** — Task 3 커밋 트리에서 `cd src/back && nice -n 19 mise x -- ./mvnw -q -B -DskipTests package`. 커밋 해시를 적는다.
- [ ] **Step 2: 판정 3회**(각각 새 컨테이너, 하나씩)
  - `TARGET=core JAR="$PWD/src/back/target/ondolith-j-0.0.1-SNAPSHOT.jar" LABEL=core-1c3-gate ./measure.sh M7 1`, 이어서 `2`, `3`.
  - 앞 회차가 FAIL 이어도 세 회차를 다 돌린다.
- [ ] **Step 3: 진단 1회** — `M7_DIAG=1 TARGET=core JAR=… LABEL=core-1c3-gate-gc ./measure.sh M7 1` → `./measure.sh clean`.
- [ ] **Step 4: 읽기**
  - 회차마다 판정, 사진마다 상태·초·결과 크기, `memory.peak`, OOM 건수를 읽는다.
  - `photo-log.txt` 의 `JPEG 리더:` 줄이 `com.twelvemonkeys.` 인지 본다. 아니면 결함이다 — 아래 갈래 3.
  - 진단에서 읽는 것
    - `w11j` 뒤 첫 `Pause Full (System.gc())` 줄의 수거 뒤 힙에서 `w11j` 바이트를 뺀 값(유휴 Full GC 뒤 힙 `H`)
    - 그 뒤 줄마다 수거 뒤 힙·멈춘 시간
    - 스펙 4.3 의 문턱 넷과의 대조
    - 줄이 없으면 「가르지 못함」(스펙 11.5-3)
  - 로그 줄의 꼴은 구현 때 확인한다.
- [ ] **Step 5: 판정 — 갈래 넷**
  1. **세 회차 모두 PASS 이고 리더 줄이 TwelveMonkeys** → 관문 통과. Task 5 로 간다.
  2. **어느 회차든 FAIL 사유에 「7.2」가 있거나, OOMKilled·죽음이면 → 여기서 멈추고 주 세션에 보고한다(사용자 질문 — 7.2).**
     - 보고에 넣는 것
       - 그 회차의 WARN 줄(필요량·gc 앞·뒤 가용량·최대 힙)
       - 진단의 `H`·멈춤 시간
       - 어느 쪽이 났는지(422 인지 cgroup 인지)
       - 선택지 셋: 결정 원본 7.2 의 둘(띠 읽기 / 512MB 에서 거부를 받아들임)과 「거부 대신 낮춰 저장」(스펙 18절 2·4)
     - Task 5 이후를 하지 않는다.
  3. **그 밖의 FAIL**(500·빈 상태·긴 변이 1920 이 아닌 201·리더가 TwelveMonkeys 아님)은 결함이다.
     - 원인을 재현하는 실패 시험을 `PhotoTest`·`MediaApiTest` 에 먼저 쓰고(Red) 고친다(Green).
     - jar 를 다시 빌드해 Step 2~4 를 처음부터 다시 돌린다. 앞 원본은 지우고 그 사실을 적는다.
  4. **하네스 실패(exit 2)** → 하네스를 고치고(셸 시험이 닿는 곳이면 Red 먼저) 다시 돌린다.
  - Global Constraints 의 「판정을 초록으로 만들려고 바꾸지 않는 것」을 어떤 갈래에서도 바꾸지 않는다.
- [ ] **Step 6: 기록과 커밋**(갈래 1 일 때. 갈래 2 면 원본과 기록만 커밋하고 멈춘다)
  - 원본(`run.log`·`summary.txt`·`photos*.txt`·`photo-log.txt`·`gc-*.txt`·`app-log-tail.txt`)을 눈으로 훑는다. 절대 경로·생성 비밀번호가 없는지 보고, `bash scripts/check-public.sh $(git ls-files -o --exclude-standard results/)` 를 돌린다.
  - `docs/measure-lightsail.md` 에 「Phase 1-C3 코어 jar 사진 측정」 절을 만든다. 「관문」 소절에 돌린 것만 적는다.
    - jar 커밋, 회차 표(판정·기동·앱 유휴·cgroup 최고), 사진 표(이름·상태·크기·초 — 세 회차의 최소–최대)
    - 진단의 `H`·멈춤 시간, 리더 줄
    - 판정
  - 커밋 `사진 4: 측정 관문 — 코어 jar M7 3회·진단 1회(180m), 결과 원본과 측정 문서`

---

**여기부터는 Task 4 의 갈래 1(관문 통과)을 전제로 한다.**

### Task 5: 서빙 `GET /api/media/{id}` (스펙 6절, 13.2 서빙 몫) — ⑦

**Files:**
- Create: `src/back/src/main/java/dev/ondolithj/ops/MediaController.java`
- Modify(시험): `admin/MediaApiTest.java`, `OpenApiFileTest.java`
- Modify(생성): `src/front/openapi.json`, `src/front/src/shared/api/schema.d.ts`

**Interfaces:**
- Consumes: V6 `media`, `ondolithj.upload-dir`(Task 2).
- `MediaController`(package-private)
  - 생성자: `JdbcClient jdbc`, `@Value("${ondolithj.upload-dir}") Path uploadDir`
  - 메서드 시그니처: `@PublicApi @GetMapping("/api/media/{id}") ResponseEntity<Resource> media(@PathVariable UUID id)`
  - 순서
    1. `SELECT stored_path, mime_type, byte_size FROM media WHERE id = ?` 한 문장 → 없으면 404 「사진을 찾을 수 없습니다」
    2. `uploadDir.resolve(stored_path).normalize()` 가 `uploadDir` 아래가 아니면 404
    3. 파일이 없으면 WARN 한 줄 + 404
    4. 200
  - 헤더는 스펙 6절 표의 처리기 몫 넷이다: `Content-Type`(행 값), `Content-Length`, `Content-Disposition: inline`, `Cross-Origin-Resource-Policy: same-origin`. `Cache-Control` 은 덮어쓰지 않는다(스펙 18절 1).
  - OpenAPI: 200 `image/jpeg`·`image/png` `string`·`binary`, 404 problem.

- [ ] **Step 1: 실패하는 시험**(`MediaApiTest`, Task 2 의 올리기로 사진을 만든다)
  - **첫 Red** `서빙은_200_이고_바이트가_파일과_같고_헤더가_스펙_6절과_같다`: `Content-Type`·`Content-Length`·`inline`·CORP·`nosniff`·`default-src 'none'; frame-ancestors 'none'`·`X-Frame-Options`·`Referrer-Policy`, `Cache-Control` 에 `no-store`.
  - `로그인_쿠키가_있어도_없어도_상태_헤더_이름_집합_바이트가_같고_Set_Cookie_가_없다`
  - `HEAD_는_200_이고_본문이_없다`
  - `없는_id_UUID_아님_thumb_는_404`(`/api/media/<없는 uuid>`·`/api/media/x`·`/api/media/{id}/thumb`)
  - `대문자_uuid_도_같은_사진`
  - `행은_있고_파일이_없으면_404`(파일을 지운 뒤)
  - `OpenApiFileTest`: `/api/media/{id}` GET 의 200 두 미디어 형·404.
  - `GuardCheckTest` 는 고치지 않고 통과한다(`@PublicApi`, 관리자 경로 밖).
- [ ] **Step 2: Red** — `-Dtest='MediaApiTest,OpenApiFileTest'` → 404(매핑 없음)·문서에 경로 없음.
- [ ] **Step 3: 구현**
- [ ] **Step 4: Green** — 백엔드 전체 → `npm run gen:api && npm run typecheck`.
  - 변이: `normalize` 아래 검사와 CHECK 는 겹 둘이라 하나만 빼면 Red 가 나지 않는다(CHECK 가 막는다). 그 사실을 적는다.
- [ ] **Step 5: 커밋** `사진 5: 사진 서빙 GET /api/media/{id}(누구나, inline·CORP·no-store), OpenAPI`

### Task 6: 정화기 `alt` 규칙 m-2 와 벡터 표 (스펙 7절, 9.2, 13.3) — ⑧

**Files:**
- Modify: `src/back/src/main/java/dev/ondolithj/shared/RichText.java`, `src/back/src/test/resources/richtext/vectors.json`, `src/back/src/test/java/dev/ondolithj/shared/RichTextTest.java`, `src/front/src/shared/ui/RichHtml.test.tsx`, `src/front/src/features/admin/RichEditor.test.tsx`(줄 수만)
- Modify(파급이 날 때만): `src/front/e2e/pages.spec.ts`, `src/front/e2e/editor.spec.ts`(`PASTE_REPORTS`)

**Interfaces:**
- `RichText.once()` 의 값 검사에 `img[alt]` 갈래를 더한다: 푼 값(jsoup `attr`)에 `<` 나 `>` 가 있으면 `removeAttr("alt")`. 사진은 남긴다.
- `vectors.json`: 스펙 9.2 의 I12~I17 여섯 줄. `U` 를 넣고, `server` 는 스펙 표 그대로다. 96 → **102줄**.

- [ ] **Step 1: 실패하는 시험**
  - 줄 수 단언을 96 → 102 로 바꾼다: `RichTextTest:62`, `RichHtml.test.tsx:22`, `RichEditor.test.tsx:142`.
  - 기존 `벡터_표의_모든_줄이_server_와_바이트까지_같다` 가 새 줄도 돈다. 멱등 시험도 새 줄을 돈다.
- [ ] **Step 2: Red** — `-Dtest=RichTextTest` → I12·I13·I14·I15 가 `alt` 가 남아 실패한다. I16·I17 은 통과해야 한다(통과하지 않으면 멈추고 보고).
- [ ] **Step 3: 구현**
- [ ] **Step 4: 파급 확인**(1-C2 Task 2 Step 4 의 꼴)
  - `-Dtest='RichTextTest,PagesApiTest'` 를 돌린다. `PagesApiTest.벡터_입력을_저장하면_저장값과_공개_응답이_server_와_같다` 가 새 줄을 돈다. 성립하지 않으면 단언을 고치지 않고 멈춘다.
  - `npx vitest run src/shared/ui/RichHtml.test.tsx src/features/admin/RichEditor.test.tsx`
    - 편집기는 아직 `img` 를 모른다. 불변식 시험은 `EDITOR_TAGS` 그대로 통과해야 한다.
  - E2E `npx playwright test e2e/pages.spec.ts -g "DOMPurify"` 와 `e2e/editor.spec.ts -g "붙여넣기"` 를 돌린다.
    - 새 줄에서 붙이지 않은 문서 파싱 보고가 나면 경로(붙여넣기는 줄 id)·지시어·건수로 고정한다(1-C2 m-4 꼴).
    - `script-src`·`script-src-elem` 이면 멈추고 보고한다.
- [ ] **Step 5: Green** — 백엔드 전체, `npx vitest run`, `npm run typecheck`.
- [ ] **Step 6: 커밋** `사진 6: 정화기가 < 나 > 가 든 alt 를 지운다(m-2), 벡터 표 I12~I17`

### Task 7: 편집기 `Image` 확장과 짝 시험 (스펙 8.1·8.4 붙여넣기·9.1) — ⑨-1

**Files:**
- Modify: `src/front/package.json`·`package-lock.json`, `src/front/src/features/admin/RichEditor.tsx`, `src/front/src/test-vectors.ts`, `src/front/src/features/admin/RichEditor.test.tsx`, `src/back/src/test/resources/richtext/editor.json`, `src/back/src/test/java/dev/ondolithj/shared/RichTextTest.java`, `src/front/e2e/editor.spec.ts`(`EDITOR_TAGS` → `ALLOWED_TAGS`, `PASTE_REPORTS` 가 바뀔 때만)

**Interfaces:**
- `RichEditor.tsx`
  - `const MEDIA = /^\/api\/media\/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/` — 서버 `RichText.MEDIA` 와 같다
  - `const MediaImage = Image.extend({...}).configure({ inline: false, allowBase64: false, resize: false })`
    - `addAttributes`: 부모의 `src`·`alt` 둘만 둔다. `alt` 의 읽기는 `<`·`>` 가 든 값을 `null` 로 한다(「다르게 정한 것」 9).
    - `parseHTML`: `img[src]` 이고 `getAttrs` 가 `MEDIA` 전체 일치가 아니면 규칙 실패. 정확한 반환 꼴(`false`·`null`)은 Tiptap 3 소스로 확인한다.
    - `addInputRules`: `[]`
    - 꼴은 스펙 8.1 표 그대로다. `extend` 안의 부모 호출 꼴은 구현 때 확인한다.
  - `EXTENSIONS` 끝에 `MediaImage` 를 더한다.
- `test-vectors.ts`
  - `EDITOR_TAGS` 를 지운다. 쓰는 곳은 `ALLOWED_TAGS` 로 바꾼다(「다르게 정한 것」 14).
  - `editorInvariant` 의 속성 허용에 `img[src]`·`img[alt]` 를 더한다.
    - `src` 는 `MEDIA` 와 같은 정규식에 전체 일치, `alt` 에 `<`·`>` 가 없다.
    - `evaluate` 로 넘기므로 정규식은 함수 안에 둔다.
- `editor.json`: 스펙 9.1 의 E10·E11·E12·E13·E14-1·E14-2·E14-3·E15·E1-사진 아홉 줄을 더하고 E8 의 `editor` 를 바꾼다. 13 → **22줄**.
  - E14-1·2·3 은 `data:`·외부·대문자 uuid 다.
  - `editor` 열은 「실제 출력으로 고정」이다. 첫 Red 에서 본 값을 넣는다.

- [ ] **Step 1: 판·OSV 다시 보기와 설치**
  - `npm view @tiptap/extension-image version` 과 peer 를 본다.
  - 스크래치에서 `npm install --package-lock-only --ignore-scripts` 로 새로 드는 패키지를 뽑아 OSV querybatch 로 본다. 0건이 아니면 멈춘다.
  - `cd src/front && npm install --save-exact @tiptap/extension-image@3.35.0` 한다. `package.json` 판과 lock 의 새 패키지 수를 적는다. 스크래치는 지운다.
  - 3.35.0 이 아니게 되면 스펙 1절 Tiptap `Image` 항목(속성 다섯·`parseHTML`·`renderHTML`·입력 규칙)을 새 판 소스로 다시 본다.
- [ ] **Step 2: 실패하는 시험**
  - `RichEditor.test` 의 기존 짝 시험 넷(`editor_json_의_모든_줄에서_편집기_출력이_editor_와_같다`, `편집기_출력은_DOMPurify_가_바꾸지_않는다`, `편집기_출력을_다시_실어도_같다`, `vectors_입력을_실은_편집기_출력의_불변식`)이 새 줄을 돈다.
  - `RichTextTest`: `EDITOR_ROWS` `hasSize(13)` → 22. `편집기_고정_파일의_editor_는_clean_해도_같다` 가 새 줄을 돈다.
  - E8 의 기대가 바뀌는 것은 결정으로 동작이 바뀐 것이다(스펙 9.1). 커밋 본문에 적는다.
- [ ] **Step 3: Red** — `npx vitest run src/features/admin/RichEditor.test.tsx` → 확장이 없어 E10 등에서 사진이 빠져 실패한다. 확장을 넣은 뒤 「실제 출력」 줄의 값을 보고 고정한다.
  - 스펙 9.1 규칙에서 바로 나오는 기대(E10 입력 그대로, E13 두 속성, E14 사진 없음)와 다르면, 8.1 설정을 고치거나 멈추고 보고한다.
  - 변이 Red(하나씩 되돌린다)
    - `parseHTML` 덮어쓰기를 빼면 → E14-2(외부 주소)가 실패한다.
    - `addAttributes` 를 부모 그대로 두면 → E13 이 실패한다.
    - `alt` 의 `<`·`>` 거르기를 빼면 → `vectors` 불변식이 I12 에서 실패한다.
    - 백엔드 쪽은 `editor.json` 한 줄의 `alt` 를 `"a<b"` 로 바꾸면 `RichTextTest` 가 실패한다.
- [ ] **Step 4: 파급 확인**
  - `npx playwright test e2e/editor.spec.ts -g "붙여넣기"` 를 돌린다(102줄, 불변식이 사진을 받는다). 새 보고가 나면 `PASTE_REPORTS` 를 건수로 고친다. `script-src` 면 멈춘다.
  - IME 관문 `-g "IME"` 를 다시 통과시킨다.
- [ ] **Step 5: Green** — 백엔드 `RichTextTest`, `npx vitest run`, `npm run typecheck`, 셸 `html-sinks`.
- [ ] **Step 6: 커밋** `사진 7: 편집기 Image(서버 꼴 주소만, src·alt 둘, 입력 규칙 없음), 짝 시험 E10~E15·E1-사진`

### Task 8: 사진 단추·올리기·대체 글 칸, 공개 묶음 반대 단언 (스펙 8.2·8.3·8.5·10절) — ⑨-2

**Files:**
- Modify: `src/front/src/features/admin/RichEditor.tsx`·`RichEditor.test.tsx`, `src/front/src/features/admin/PageEditPage.tsx`·`PageEditPage.test.tsx`, `src/front/src/index.css`, `src/front/e2e/editor.spec.ts`(표지 시험)
- Modify(대안 경로일 때만): `src/front/src/shared/api/client.ts`(`cookie` 에 `export`), `src/front/src/shared/api/useSave.tsx`(401 실패 값을 만드는 함수에 `export`)

**Interfaces:**
- Consumes: `MediaImage`(Task 7), 생성 타입 `MediaCreated`(Task 2), `SaveAlert`·`SaveFailure`(`useSave.tsx`).
- **올리기·사진 코드는 모두 `RichEditor.tsx` 안에 둔다.** `shared/` 로 도우미를 빼지 않는다 — 공개 chunk 에 경로 문자열이 실린다(스펙 10절).
- `RichEditor` 에 속성 `canUpload?: boolean` 을 더한다. 거짓이면 사진 단추·파일 칸·대체 글 칸을 그리지 않는다.
- 도구 막대 끝에 「사진」 `Button` 을 둔다(`aria-pressed` 없음). 누르면 숨긴 `<input type="file" accept="image/jpeg,image/png">`(라벨 「사진 파일」)을 연다.
- 파일을 고르면(스펙 8.2 의 1~4)
  1. 편의 검사: `file.type`·`file.size` 가 맞지 않으면 문구를 보이고 요청을 보내지 않는다.
  2. 보낸다: `api.POST("/api/admin/pages/media", { body: file, bodySerializer: (b) => b, headers: { "Content-Type": file.type } })`.
     - 요청별 `bodySerializer` 는 openapi-fetch 0.17.0 소스로 구현 때 확인한다.
     - 안 되면 `fetch` 한 줄로 바꾸고 `client.ts` 의 `cookie` 를 내보내 `X-XSRF-TOKEN` 을 붙인다.
  3. 보내는 동안: 단추가 `aria-disabled="true"` 이고 글자는 「올리는 중…」이다. 누름은 무시한다(Review Focus 4).
  4. 201 이면 `editor.chain().focus().setImage({ src: url, alt: <대체 글 칸 값> || undefined }).run()` 한다. 서버가 준 `url` 만 넣는다.
  5. 오류 알림은 `role="alert"` 다.
     - 413 → 고정 문구, 그 밖 4xx·5xx → 서버 `detail` 이다.
     - 401 → `SaveAlert` 에 `useSave` 가 401 에 만드는 것과 같은 `SaveFailure`(새 탭 로그인 링크)를 넘긴다. 그 값을 만드는 꼴은 `useSave.tsx` 에서 확인한다. 내보내야 하면 `export` 만 더한다.
     - fetch 가 던지면 「사진을 올리지 못했습니다. 다시 시도하세요」(「다르게 정한 것」 15)를 보이고 단추를 푼다(Review Focus 5).
  6. 끝나면 늘 파일 칸 값을 `""` 로 비운다(Review Focus 3).
- 대체 글(스펙 8.3)
  - `Input`(라벨 「대체 글」)과 「대체 글 적용」 단추를 둔다.
  - 적용할 때
    - 고른 노드가 `image` 면 `updateAttributes("image", { alt: 값 || null })` 한다.
    - 아니면 「대체 글을 넣을 사진을 먼저 고르세요」를 보인다.
    - `<`·`>` 가 있으면 칸 오류(`aria-invalid`·`aria-describedby`·초점, 링크 칸과 같은 꼴)이고 사진은 그대로다.
- `PageEditPage`: 작성·수정이 함께 쓰는 `<RichEditor …>` 한 곳(지금 204행)에 `canUpload={can?.["page.update"] === true}` 를 넘긴다.
- `index.css`(스펙 8.5): `:is(.rich, .ProseMirror) img { max-width: 100%; height: auto; }`, `.ProseMirror-selectednode` 외곽선(1-C2 I-3 선택자 꼴).

- [ ] **Step 1: 실패하는 시험**
  - `RichEditor.test`(fetch 모의는 `test-api.tsx` 의 기존 꼴)
    - **첫 Red** `canUpload_가_없으면_사진_단추가_없다`, 있으면 있다.
    - `10MiB_더하기_1_파일과_gif_는_요청_없이_안내`(문구 둘, 요청 0)
    - `201_이면_서버_url_의_img_가_들어가고_대체_글_칸_값이_alt`(`getHTML()` 에 `<img src="/api/media/U" alt="설명">`, 보낸 요청의 `Content-Type` 이 `image/png`)
    - `422_detail_이_알림에_413_은_고정_문구`
    - `401_이면_새_탭_로그인_링크`(`target="_blank"`)
    - `대체_글에_꺾쇠면_칸_오류이고_사진은_그대로`
    - `사진을_고르고_대체_글_적용이면_alt_가_바뀐다_비우면_alt_가_없다`
    - `고른_사진_없이_적용하면_안내`
    - Review Focus 3 `같은_파일을_다시_골라도_다시_올린다`: 두 번 고르면 요청 2·사진 2이고, 매번 뒤에 `input.value === ""` 이다.
    - Review Focus 4 `올리는_중에는_다시_눌러도_요청이_하나`: 응답을 붙잡아 둔 동안 단추가 `aria-disabled` 이고, 다시 고르기를 해도 요청이 1 이다.
    - Review Focus 5 `네트워크_실패면_알림이_뜨고_단추가_다시_풀린다`: 모의 fetch 가 `TypeError` 를 던지면 알림이 뜨고, 단추는 「사진」·`aria-disabled` 아님이다.
  - `PageEditPage.test`
    - `page_update_가_없으면_사진_단추가_없다`(작성 화면, `page.create` 만)
    - `사진을_넣으면_dirty_가_된다`(`beforeunload` 가 묻는다)
  - E2E 표지(기존 `공개 화면 JS 에는 편집기 표지가 없고 관리 편집 화면에는 있다` 에 단언을 더한다)
    - `const hasUpload = (js: string) => js.includes("/api/admin/pages/media")`
    - 공개 세 화면의 JS 에서 `hasUpload` 0, `/admin/pages/new` 의 JS 에서 1 이상이다.
- [ ] **Step 2: Red** — `npx vitest run src/features/admin/RichEditor.test.tsx src/features/admin/PageEditPage.test.tsx` → 단추 없음. E2E `-g "표지"` → 반대 단언(관리 JS 에 표지 1 이상)이 실패한다(경로 문자열이 아직 어디에도 없다).
- [ ] **Step 3: 구현** — 위 Interfaces.
- [ ] **Step 4: 빌드 확인** — `cd src/front && npm run build`.
  - 「larger than 500 kB」 경고가 없어야 한다. 공개 `index-*.js`·`AdminGate-*.js` 크기(gzip 포함)를 적는다(1-C2 최종 497.83 kB).
  - **공개 chunk 가 경고를 내면 멈추고 보고한다**(스펙 10절 — `/login` lazy 는 Q21 과 함께 사용자 결정 몫).
- [ ] **Step 5: Green** — `npx vitest run`, `npm run typecheck`, E2E `-g "표지"`, IME 관문 `-g "IME"`, 셸 `html-sinks`.
- [ ] **Step 6: 커밋** `사진 8: 편집기 사진 단추·올리기·대체 글 칸, 공개 묶음에 올리기 코드 없음(반대 단언)`

### Task 9: 사진 E2E — 올려서 공개까지, 붙여넣기·마크다운·파일 끌어 놓기, CSP (스펙 8.4, 13.4) — ⑩

**Files:**
- Modify: `src/front/e2e/editor.spec.ts`
- Modify(13.4-4 가 실패할 때만): `src/front/src/features/admin/RichEditor.tsx`·`RichEditor.test.tsx`

**Interfaces:**
- Consumes: `test`(stack·guard)·`watch`·`offline`·`installSite`·`loginAdmin`(`e2e/stack.ts`), Task 2·5·8.
- `editor.spec.ts` 안(내보내지 않는다): `photoBytes(page: Page, w: number, h: number): Promise<Buffer>`
  - 문서 안 캔버스에 그린 뒤 `toBlob("image/jpeg")` 로 만든 바이트를 `number[]` 로 꺼낸다.
  - 고정 파일을 커밋하지 않는다.
- 8.4 막기를 넣을 때만(Step 2 결과)
  - `editorProps.handleDrop`·`handlePaste` 가 파일만 든 전달을 받으면 `true` 를 낸다(막는다).
  - 그리고 「사진은 「사진」 단추로 넣으세요」를 보인다.

- [ ] **Step 1: 시험**
  - `사진: 올려서 공개까지 — 편집기·미리보기·방문자 화면에 사진이 뜨고 응답 헤더가 스펙 6절과 같다`(stack, 완료 기준 1·7)
    - 설치 → 로그인 → 새 페이지 → 「사진」 → `setInputFiles({ name: "p.jpg", mimeType: "image/jpeg", buffer })`(2400×1800)
    - 편집기의 `img` 가 로드된다(`naturalWidth > 0`). 그 뒤 대체 글 → 적용 → 「만들기」.
    - 저장 요청 `body_html` 과 상세 응답 `body_html` 이 바이트까지 같고, `<img src="/api/media/<소문자 uuid>" alt="…">` 를 품는다.
    - 「발행」 → 미리보기 `img` 로드 → 「확인」
    - `browser.newContext()` + `watch` 로 `/{슬러그}` 를 연다. `.rich img` 가 로드되고, 그 응답의 헤더가 스펙 6절 표와 같다(`cache-control` 에 `no-store`).
    - 모든 문맥의 `check()` 가 받기 없이 통과한다.
  - `사진 붙여넣기: data·외부·없는 uuid 가운데 서버 꼴만 남고 img-src 위반 0`(offline)
    - `data:image/png;base64,…`·`https://evil.example/x.png`·`/api/media/<없는 uuid>` 세 `img` 를 한 HTML 로 붙인다.
    - `getHTML()` 에 마지막 하나만 남는다. `img-src` 위반이 0 이다.
  - `사진 마크다운 입력은 사진을 만들지 않는다`: `![a](https://evil.example/x.png) ` 를 친다 → `img` 없음, 위반 0.
  - `파일 끌어 놓기·붙여넣기는 주소를 옮기지 않고 사진을 넣지 않는다`
    - `DataTransfer` 에 파일만 넣어 편집 영역에 `drop`·`paste` 를 보낸다.
    - `page.url()` 이 그대로이고, `img` 가 없고(`file:`·`blob:` 없음), 위반이 0 이다.
- [ ] **Step 2: 판정과 갈래**
  - 끌어 놓기 시험이 처음부터 통과하면 막기를 넣지 않는다. 변이로 Red 를 볼 대상이 없으니 그 사실을 적는다.
  - 실패하면(스펙 8.4) 막기를 넣는다. `RichEditor.test` 에 `파일만_든_drop_과_paste_는_막고_안내` 를 먼저 Red 로 보고 → Green → E2E 다시.
  - 처음부터 통과하는 시험의 변이 Red(하나씩 되돌린다)
    - `parseHTML` 덮어쓰기를 빼면 → 붙여넣기 시험이 외부 주소 `img` 와 `img-src` 위반으로 실패한다.
    - `addInputRules: []` 를 빼면 → 마크다운 시험이 실패한다.
    - 저장값을 첫 `getHTML()` 로 고정하는 변이면 → 흐름 시험이 바이트에서 실패한다.
  - **`style-src-attr` 판정**(스펙 8.1, 1-C2 m-6)
    - 사진이 든 편집기·수정 화면·발행 미리보기·공개 화면의 붙은 DOM 에서 `style-src-attr` 위반이 하나라도 나면 멈춘다.
    - 증거(시험 이름·경로·`directive`·`blocked`)를 적는다. 정책은 풀지 않는다.
- [ ] **Step 3: Green** — `mise run e2e` 전체. 시험 수와 Playwright 시간을 적는다(1-C2 최종 31개 3.9m). 기존 시험도 모두 받지 않은 위반 0 이다.
- [ ] **Step 4: 커밋** `사진 9: E2E — 올려서 공개까지(헤더·CSP 0건), 외부·data 사진 붙여넣기, 마크다운 사진, 파일 끌어 놓기`

### Task 10: 마지막 jar 로 다시 재기 — `M7` 3회·진단·유휴 S6·S7 (스펙 11.4, 0절 ⑪) — ⑪

**Files:**
- Create: `results/core-1c3/`, `results/core-1c3-gc/`(원본)
- Modify: `docs/measure-lightsail.md`(같은 절의 「마지막 jar」 소절)

- [ ] **Step 1: jar** — Task 9 커밋 트리에서 `-DskipTests package`. 커밋 해시를 적는다.
- [ ] **Step 2: 측정**(하나씩, 각각 새 컨테이너)
  - `LABEL=core-1c3 ./measure.sh M7 1·2·3`
  - `M7_DIAG=1 LABEL=core-1c3-gc ./measure.sh M7 1`
  - `LABEL=core-1c3 ./measure.sh S6 1·2·3`, `S7 1·2·3`
  - 모두 `TARGET=core JAR=…` 를 붙이고, 끝에 `./measure.sh clean`.
- [ ] **Step 3: 판정** — Task 4 Step 5 의 갈래 넷을 그대로 쓴다.
  - **FAIL 「7.2」·OOMKilled·죽음이면 멈추고 주 세션에 보고한다(사용자 질문 — 7.2)**
  - 관문 뒤 늘어난 코드(서빙·정화기)가 이 길을 바꿨는지, 관문 숫자와 나란히 적는다.
  - S6·S7 은 기존 7절 판정이다. 1-B 의 S6 값(`docs/measure-lightsail.md` 1-B 절)과 같은 표에 둔다. 세션이 달라 차이를 원인으로 읽지 않는다.
- [ ] **Step 4: 기록과 커밋**
  - 원본을 훑고 `check-public.sh` 를 돌린다.
  - 측정 문서 「마지막 jar」 소절에 쓴다: M7 표·진단·S6·S7 표, 1-C 끝(1-C4 뒤) 전체 측정은 남는다는 줄.
  - 커밋 `사진 10: 마지막 jar 로 M7 3회·진단·유휴 S6·S7 다시 재기`

### Task 11: 문서, D86 대조, 공개 점검, 전체 시험 — ⑫

**Files:**
- Modify: `docs/decisions.md`, `docs/appendix-a.md`, `docs/superpowers/specs/2026-11-25-phase1c3-media-design.md`(「구현 때 확인」 결과 반영)

- [ ] **Step 1: 결정 문서** — `## Phase 1-C3 구현 중 결정과 보안 점검 (<날짜>)` 절을 쓴다(1-C2 절과 같은 꼴).
  - 스펙 17절이 말한 「Phase 1-C3 스펙」 정한 것: 2.3 순서, 4.3 자리·버퍼, 6절 `no-store`, 7절 `alt`, 11절 `M7`, 원문 대조 결과.
  - **ICC 탐침 보고**(Task 1 Step 1 — 방법·차이 값·소스 행·변환 조건·한 벌 더인지), 라이선스.
  - **측정 관문 보고**(Task 4 — 갈래, 회차 판정, `H`, 멈춤 시간, 리더 줄)와 마지막 jar 결과(Task 10).
  - 구현하며 찾아 고친 것(시험이 잡은 것).
  - 이 계획의 「스펙과 다르게 정한 것」 1~16 의 실제 결과.
  - 스펙 16절 「구현 때 확인」 항목마다의 결과
    - `bodySerializer`·`getAttrs` 꼴·`addAttributes`, `createDirectories` 0700·umask
    - MVC `InputStream`·`HEAD`·`StrictHttpFirewall` 상태
    - 실행 jar 의 플러그인, `-Xlog:gc` 줄 꼴, busybox 로그인·`$2y$`·`date` 해상도
    - 8.4 기본 동작, 9.1 실제 출력, chunk 크기
  - 넣을 때의 판·OSV(둘 다), lock 에 새로 든 수.
  - **D86 결과 표**: 스펙 14절 행마다 ✓·시험 이름·한계.
    - 1.12 는 「미해결 그대로 — Phase 4 배포 전 필수」, 새 쓰기 경로가 생겼음을 적는다.
  - 「1-C1 최종 검토」 표 m-2 의 갈 곳에 「1-C3 에서 고침(Task 6, 스펙 7절)」, 1-C2 의 m-6 사진 판정 결과(Task 9).
  - 최종 검토에 넘길 것(고치지 않은 것·Red 를 따로 보지 못한 시험·Linux 미실행).
- [ ] **Step 2: 부록 A**
  - FR-513: 사진 1-C3(`Image` — 서버 꼴 주소만, 대체 글).
  - FR-514: 자동 축소(긴 변 1920·EXIF 방향·재인코딩·메모리 검사)는 1-C3 에서 구현. 썸네일은 Phase 2 갤러리. 단계 칸은 원문 그대로 둔다.
- [ ] **Step 3: 전체 시험** — `nice -n 19 mise run test` 와 `mise run e2e`. 셸·백엔드·프런트·E2E 의 통과·실패 숫자와 시간을 결정 문서에 적는다. 못 돌린 것은 「미실행」과 이유를 적는다.
- [ ] **Step 4: 공개 점검**
  - `bash scripts/check-public.sh $(git diff --name-only main...HEAD)` → 출력 없음, exit 0.
  - `git config user.email` 이 noreply 인지 본다.
  - 스크래치(TwelveMonkeys jar·탐침·npm 풀이·OSV 결과·생성 사진)와 `bench-*` 컨테이너·네트워크·볼륨이 남지 않았는지 본다(`docker ps -a --filter name=bench-`).
- [ ] **Step 5: 커밋** `사진 11: 1-C3 구현 결과와 D86 대조, 부록 A`
- [ ] **Step 6: PR 메모(주 세션에 넘긴다)** — push·PR 은 사용자 승인 뒤 주 세션이 한다. PR 본문에 다음을 반드시 넣는다.
  - **사용자 몫 둘**
    - 사진 캐시를 결정 원본 4.7(`private, max-age=31536000, immutable`)로 바꿀지 — Q22 를 다시 묻는다
    - 7.2 가 섰는지와 그 선택지(관문에서 서지 않았으면 「서지 않음」)
  - 18절 결정 다섯은 「역할 에이전트 결정 — 사용자 확인 전」이다.
  - 측정은 로컬 Docker(linux/arm64)에서 쟀다. 실제 Lightsail 은 「미실행」이다.
  - Linux(CI) 실행은 이 PR CI 가 처음이다.
  - 「IME 사용자 수동 확인: 미실행 — 사용자 확인 요청」(1-C2 에서 넘어온 그대로)

---

## 스펙 대조표 (스펙 13절 시험 → Task)

| 스펙 | 시험 | Task |
|---|---|---|
| 0절 ① ICC 탐침 | Task 1 Step 1 (a)·(b)·(c) | 1 |
| 13.1 첫 Red·정상·방향 여덟·APP1·폴리글롯 | `JPEG_4000x3000_은_1920x1440_JPEG_이고_APP1_이_없다`, `작은_PNG_는…`, `방향_여덟_가지가…`, `방향_없음_0_9_깨진_EXIF_는_1로_본다`, `입력의_COM_APPn_꼬리_표지가…` | 1 |
| 13.1 형식·디코드 전 순서 | `선언과_내용이_다르면_MISMATCH`, `빈_바이트와_잡음은_UNREADABLE`, `화소_상한은_디코드_전이다`, `메모리_거부는_디코드_전이다` | 1 |
| 13.1 메모리 갈래 셋·경계·16비트 | `첫_값이_넉넉하면…`, `첫_값이_모자라고_둘째가…`, `두_값이_모두_모자라면…`, `경계는…`, `16비트_RGBA_PNG_는…` | 1 |
| 13.1 zTXt·ICC·임시 폴더·플러그인 | `큰_zTXt_를…`, `비_sRGB_ICC_JPEG_는…`(+ 두 번 세기), `원본이_임시_폴더에…`, `JPEG_리더는_TwelveMonkeys_것이다` | 1 |
| 13.2 올리기·권한이 먼저·순서 고정 | `편집자가_JPEG_를_올리면…`, `권한이_먼저…`, `익명_multipart_는…`, `편집자_multipart_10MiB_는…`, `text_plain_과…` | 2 |
| 13.2 크기 | `사진_경로만_10MiB_까지_받는다`·`사진_경로의_변형과_다른_경로는_1MiB_그대로`·`설치_컨텍스트의_사진_경로…`(`RequestSizeLimitTest`), `chunked_10MiB_초과는_413…`, `정확히_10MiB_잡음은…`, `폼_10MiB_는…` | 2 |
| 13.2 거부 각각 | `형식이_다르면_422_화소가_많으면_422`, `Disk.남은_공간이_모자라면_503…`, `바쁘면_503…`, 메모리는 13.1 | 1·2 |
| 13.2 DB 둑·기동 점검·OpenAPI(올리기) | `MigrationTest.V6_이_media_표와_CHECK_둑을_만든다`, `GuardCheckTest`(그대로), `ReauthTargetsTest`, `OpenApiFileTest` | 2 |
| 13.2 서빙·OpenAPI(서빙) | `서빙은_200…`, `로그인_쿠키가…`, `HEAD_는…`, `없는_id…`, `대문자_uuid…`, `행은_있고_파일이_없으면_404`, `OpenApiFileTest` | 5 |
| 13.3 정화기 | `RichTextTest` 벡터 102줄·멱등, `편집기_고정_파일의_editor_는_clean_해도_같다` 22줄 | 6·7 |
| 13.4 Vitest `RichEditor`·`PageEditPage` | Task 8 Step 1, 짝 줄·불변식은 Task 7 Step 2 | 7·8 |
| 13.4-1 올려서 공개까지 | `사진: 올려서 공개까지…` | 9 |
| 13.4-2 붙여넣기(벡터 줄마다 포함) | `사진 붙여넣기: …`, 기존 `붙여넣기: 오염 HTML…`(102줄) | 6·7·9 |
| 13.4-3 마크다운 | `사진 마크다운 입력은…` | 9 |
| 13.4-4 파일 끌어 놓기·붙여넣기 | `파일 끌어 놓기·붙여넣기는…`(+ 막기 갈래) | 9 |
| 13.4-5 공개 묶음 | 표지 시험의 `hasUpload` 단언 + 빌드 경고 | 8 |
| 13.4-6 기존 시험 위반 0 | `mise run e2e` 전체 | 9 |
| 13.5 셸 | `tests/measure.test.sh` 의 `scenario M7`·`m7_target_ok`·`photo_inputs_ok`·`photo_judge`, `html-sinks` 그대로 | 3 |
| 13.5 측정(관문) | `M7` 3회 + 진단 1회 | 4 |
| 13.5 측정(마지막)·유휴 | `M7` 3회 + 진단 + S6·S7 각 3회 | 10 |
| 14절 D86 | 결정 문서 D86 표 | 11 |
| Review Focus 1·2 | `회색_JPEG_와_팔레트_PNG_도_다시_인코딩된다`, `길쭉한_사진은_짧은_변이_1_이상이다` | 1 |
| Review Focus 3·4·5 | `같은_파일을_다시_골라도_다시_올린다`, `올리는_중에는_다시_눌러도_요청이_하나`, `네트워크_실패면_알림이_뜨고_단추가_다시_풀린다` | 8 |

---

## 줄 단위(띠) 읽기 — 사용자 결정 7.2 (2026-12-02): Task 12~15

**순서: Task 4 → 12 → 13 → 14 → 15 → 5 → … → 10 → 11.** 번호는 뒤에 붙였을 뿐이다. Task 15 가 통과해야 Task 5 로 간다(「관문」 절의 갈래 1). Task 10(마지막 jar)은 이 네 Task 가 바꾼 `Photo` 를 잰다 — 관문 숫자(Task 4)·Task 15 숫자와 나란히 적는다.

- **설계는 스펙 4.4**(근거 숫자: `docs/decisions.md` 「조사 결과 — 줄 단위(띠) 읽기가 되는가」). 이 절은 순서·시험·명령만 적고 식과 코드 꼴은 스펙을 가리킨다.
- **Global Constraints 와의 관계.** 「판정을 초록으로 만들려고 바꾸지 않는 것」 가운데 **메모리 검사식의 펼친 크기·결과 두 벌 항**이 이번에 바뀐다 — 7.2 의 결정(띠 읽기)이 곧 그 항을 바꾸는 것이라 이 Task 들이 한다(스펙 4.4.3). 여유 5분의 4·8 MiB·가용량 식·검사 순서·축소 샘플링 `floor`·JVM 옵션·컨테이너 메모리·swap(900 MiB)·`M7` 사진 목록·`photo_judge` 는 **그대로다**. 결과는 늘 「긴 변 1920(원본이 더 작으면 원본) 아니면 422」다(1920 미만 저장 금지 그대로).
- 만들지 않는 것: 새 의존성, 새 상한(시간), 점진식의 띠 읽기, 인터페이스·설정. 쓰는 곳이 하나인 것은 함수로 빼지 않는다(시험 이음매 둘만 예외 — Task 12).
- 이 구현에서 `Photo.java` 밖을 바꾸지 않는다(`MediaUploadController`·처리기는 `Photo.process` 의 공개 서명이 그대로라 그대로다).

### Task 12: 띠 읽기·그리기 — 결과 한 벌에 누적, 방향 포함 (스펙 4.4.1·4.4.2, 13.1) — 7.2 ①

**이 Task 는 메모리 검사식을 건드리지 않는다**(Task 13). 읽는 방식만 바꾸므로 기존 `PhotoTest` 가 모두 그대로 통과해야 한다 — 사전 검사는 이전 식이라 더 보수적이다.

**Files:**
- Modify: `src/back/src/main/java/dev/ondolithj/shared/Photo.java`, `src/back/src/test/java/dev/ondolithj/shared/PhotoTest.java`
- 스크래치(커밋하지 않음): 조사에 쓴 탐침이 필요하면 세션 스크래치 아래 새 폴더(코드는 스펙 4.4.1 이 전부다)

**Interfaces:**
- Produces(`Photo.java`)
  - `static final long BAND_BYTES = 4L * 1024 * 1024`
  - `static int bandRows(int dw, int dh, int bytesPerPixel, long coefficients, long bandBytes)` — 스펙 4.4.2 의 식 그대로(`coefficients > 0` 이면 `dh`, 아니면 `clamp(bandBytes / (dw × bytesPerPixel), 1, dh)`)
  - **시험 이음매(둘뿐)**: 띠 수를 시험이 보고 메모리 그림을 인코딩 잡음 없이 맞대려고 읽기·그리기를 `static Rendered render(…, long bandBytes)` 로 뺀다. `record Rendered(BufferedImage image, int bands)`. 인자는 구현이 정하되 `process` 가 이미 가진 값(리더·`jpeg`·방향·계수 버퍼)을 넘긴다. 공개 `process(in, declared, available, out)` 의 서명·동작은 그대로이고 `render(…, BAND_BYTES)` 를 부른다.
  - `reader.setInput(iis, false, true)`(스펙 4.4 의 대체 표 첫 줄)
- Consumes: Task 1 의 `process`·`orient`·`orientation`·`jpegScan`·`write`·시험 도우미(`jpeg`·`iccJpeg`·`progressive`·`withExif`·`encode`·`read`·`quadrants` 계열)

- [ ] **Step 1: 실패하는 시험**(`PhotoTest`, 스펙 4.4.6 의 새 시험 1~5)
  - 도우미: 위아래로 줄마다 색이 확 다른 줄무늬 그림(띠 경계에서 이웃 줄이 빠지면 채널 차가 1 을 넘게 — 매끈한 그림은 변이를 못 잡는다), 두 그림의 최대 채널 차를 재는 `maxDiff(a, b)`, 화소 메모리 그림을 만드는 입력 만들기(`BufferedImage` → `encode`).
  - `띠로_읽은_결과는_한_번에_읽은_결과와_화소가_같다`(매개변수: JPEG sRGB·비 sRGB ICC·회색, PNG 일반·인터레이스·16비트·팔레트 — 입력은 2000×1500 안팎, `bandBytes` 는 띠 4개 이상이 되게)
    - `Photo.render(…, 작은 bandBytes)` 와 `Photo.render(…, Long.MAX_VALUE)` 의 `image` 를 맞대 `maxDiff ≤ 1`, **그리고 작은 쪽 `bands ≥ 4`, 큰 쪽 `bands == 1`**(띠가 실제로 켜졌음 — 이것이 없으면 두 쪽이 같은 코드라 늘 통과한다).
  - `방향_여덟_가지는_띠_둘_이상에서도_같다`(1~8): 2560×1920 네 사분면 그림(`s=1`)에 `withExif`, 띠 4개 이상으로 모서리 색·폭·높이를 기존 `방향_여덟_가지가…` 와 같은 기준으로 본다(`bands ≥ 4` 도 단언).
  - `띠_경계를_넘는_알파가_남는다`: PNG ARGB 에 띠 경계를 가로지르는 반투명 가로줄 → 띠 하나로 읽은 결과와 같다(`maxDiff ≤ 1`, 알파 채널 포함).
  - `bandRows_는_폭_화소당_바이트로_줄_수를_정한다`: `(2000, 1500, 3, 0, 4 MiB) = 699`, `dh` 보다 크면 `dh`, 최소 1, `(1, 1921, 4, 0, 4 MiB) = 1921`(세로로 긴 그림이 한 띠), `coefficients > 0` 이면 `dh`.
  - `점진식은_한_띠로_읽는다`: 점진식 JPEG 에 아주 작은 `bandBytes` 를 주어도 `bands == 1`(Red 의 이유: 계수 버퍼를 한 띠로 두지 않으면 띠 수 배의 시간 — 스펙 4.4.4).
- [ ] **Step 2: Red** — `cd src/back && nice -n 19 mise x -- ./mvnw -q -B test -Dtest=PhotoTest`
  - 먼저 컴파일 실패(`render`·`bandRows`·`Rendered` 없음)를 본다.
  - 그다음 **껍데기**로 돌린다: `render` 가 지금 코드 그대로(한 번 읽기, `bands = 1`)를 돌려주게만 한다. Expected: 실패는 `bands ≥ 4` 단언을 가진 시험들(`띠로_읽은_결과는…` 일곱, `방향_여덟_가지는_띠_둘_이상에서도_같다` 여덟, `띠_경계를_넘는_알파가_남는다`)과 `bandRows` 시험이고, `점진식은_한_띠로_읽는다` 는 통과한다(껍데기도 한 띠). 화소 맞대기는 두 쪽이 같은 코드라 통과한다 — **그래서 `bands` 단언이 Red 의 이유다.**
- [ ] **Step 3: 구현** — 스펙 4.4.1·4.4.2 그대로.
  - 결과 그림을 처음부터 최종 방향의 크기로 만들고, `rowsPer`·`a`·`b`·`setSourceRegion`·변환(`orient ∘ scale ∘ translate`)·클립·`drawImage` 를 띠마다 한다.
  - 지금의 「`reader.read` 한 번 → `drawImage` 한 번」을 이 반복으로 바꾼다. `process` 의 사전 검사는 **손대지 않는다**(Task 13).
  - `ponytail:` 주석: 클래스 머리의 「처리 시간 상한이 없다」 줄에 「띠 읽기의 최악은 16비트 PNG 3839×3839(탐침 4.3–4.7초, 컨테이너 추정 9~14초)」를 더한다. 점 샘플링 주석은 그대로다.
- [ ] **Step 4: Green + 변이 Red**
  - `-Dtest=PhotoTest` Expected: exit 0, 실패·오류·skip 0. 시험 수는 `src/back/target/surefire-reports/*PhotoTest.txt` 의 `Tests run:` 줄로 적는다(이 Task 전 36건에 새 시험만큼 더한 값).
  - 변이를 하나씩 걸고 되돌린다. 각각 Red 를 본다(스펙 4.4.6-7).
    - `a`·`b` 의 걸침(`+ 1`·`- 0.5` 항)을 뺀다 → 줄무늬 시험이 실패한다.
    - `setClip` 을 뺀다 → 줄무늬·알파 시험이 실패한다.
    - `translate(0, a)` 를 뺀다 → 줄무늬·방향 시험이 실패한다.
    - `coefficients > 0` 분기를 뺀다 → `점진식은_한_띠로_읽는다` 가 실패한다.
    - **`setSourceRegion` 을 빼고 전체를 읽는 변이는 화소가 달라지니 위 시험이 잡는다. 「전체를 읽은 뒤 띠만 그리는」 변이(화소는 같고 메모리만 같다)는 여기서 잡히지 않는다 — Task 14 의 힙 시험과 Task 15 만 잡는다.** 이 사실을 보고에 적는다.
- [ ] **Step 5: 커밋** `사진 12: 띠 읽기 — 결과 한 벌에 띠를 누적(EXIF 방향 포함), 시험 이음매 render·bandRows`

### Task 13: 필요량 식을 새 모델로 (스펙 4.4.3, 13.1) — 7.2 ②

**Files:**
- Modify: `src/back/src/main/java/dev/ondolithj/shared/Photo.java`, `src/back/src/test/java/dev/ondolithj/shared/PhotoTest.java`

**Interfaces:**
- Produces: `static long need(long bandBytes, int copies, long resultPixels, long decoder)` = `bandBytes × copies + resultPixels × 4 + decoder + SLACK`(스펙 4.4.3). **지금의 5인자 `need(decodedPixels, bytesPerPixel, resultPixels, decodedCopies, decoder)` 는 없앤다.**
- `process` 의 사전 검사가 `bandBytes = (long) dw × bandRows(…) × bpp`(점진식은 `rows = dh`)로 새 `need` 를 부른다. 검사식 `need * 5 > before * 4`·gc 뒤 다시 재기·`Bad(MEMORY, need, before, after)` 는 그대로다. `jpegCopies`·`jpegScan`·PNG `3 × w × bpp` 도 그대로다.

- [ ] **Step 1: 기대값이 바뀌는 기존 시험을 새 식으로 다시 쓴다**(Red 를 보려면 구현 전에). **단언을 느슨하게 하지 않는다 — 기대값을 `Photo.need(띠 바이트, 벌 수, 결과 화소, 디코더)` 로 다시 계산한다.**
  - `필요량은_펼칠_화소_화소당_바이트_벌_수_결과_두_벌_여유_8MiB` → `필요량은_띠_벌_수_결과_한_벌_디코더_여유_8MiB`: `need(B, c, R, D) = B×c + R×4 + D + 8_388_608`, 스펙 4.4.3 표의 한 줄(JPEG 4000×3000 sRGB: 띠 699줄 → `23,641,808`)을 상수로 못 박는다.
  - `경계는_필요량의_5_4_배면_통과_1_작으면_거부`: 2000×1500 JPEG(`s=1`, 띠 699줄 × 2000 × 3 바이트)의 새 `need` 로 경계.
  - `두_값이_모두_모자라면_MEMORY_공급자_두_번_숫자를_싣는다`·`점진식_JPEG_는_원본_계수_버퍼를_필요량에_더한다`(한 띠 = `dw × dh × bpp` + 계수)·`_16비트_RGBA_PNG_는_화소당_8바이트로_센다`·`아주_넓은_PNG_는_원본_줄_버퍼를_세어_디코드_전에_MEMORY`(`3 × 4,000,000 × 8` 그대로)·`비_sRGB_ICC_JPEG_의_필요량은_펼친_크기를_두_번_센다`(→ `띠_바이트를_두_번_센다`)
  - 새 시험 `관문의_필수_넷은_gc_뒤_가용량_55MB_로_통과한다`: 4000×3000 sRGB·ICC, 3264×2448, 2560×1920 JPEG 입력(작은 줄무늬 말고 실제 크기, 시험이 만든다)에 `available = 55_500_000`(관문 `icc` 의 gc 뒤 가용량 55.5 MB)을 주어 `Ok` 가 나오고, 같은 입력에 `need × 5 / 4 − 1` 을 주면 `MEMORY`(경계). 관문의 두 422 가 풀렸다는 것을 시험이 못 박는다.
- [ ] **Step 2: Red** — `-Dtest=PhotoTest`
  - 새 `need`(4인자)가 없어 컴파일 실패를 본다 → 새 `need` 를 **추가만** 하고(지금 `process` 는 옛 식을 그대로 부른다) 다시 돌린다. Expected: 실패는 위에서 다시 쓴 시험 일곱과 `관문의_필수_넷…`(옛 식이라 `MEMORY`) — 기대한 숫자 불일치·`MEMORY` 다. 다른 시험이 실패하면 멈추고 원인을 본다.
- [ ] **Step 3: 구현** — `process` 가 새 `need` 를 부르게 하고 옛 5인자 `need` 를 지운다. `Photo` 머리·`need` 의 javadoc 를 새 식으로 고친다. 스펙 4.3 의 「결과 두 벌」 문장이 코드에 남아 있지 않은지 `grep -n "두 벌\|× 2\|\* 8" src/back/src/main/java/dev/ondolithj/shared/Photo.java` 로 본다.
- [ ] **Step 4: Green** — `-Dtest=PhotoTest` Expected: exit 0, 실패·오류·skip 0(시험 수는 surefire 보고서의 `Tests run:` 줄). 이어서 `-Dtest=MediaApiTest`(Task 2 에서 만들었다면)도 돌려 통과를 확인한다 — `process` 서명이 그대로라 영향이 없어야 한다.
- [ ] **Step 5: 변이 Red**(하나씩) — 결과를 `× 8` 로 되돌린다 → `필요량은_…`·`관문의_필수_넷…` 이 실패한다. 벌 수를 1 로 고정한다 → ICC 시험이 실패한다. 점진식의 계수 항을 뺀다 → 점진식 시험이 실패한다. 띠 바이트 대신 펼친 전체를 센다 → `필요량은_…`·`관문의_필수_넷…` 이 실패한다.
- [ ] **Step 6: 커밋** `사진 13: 필요량 식을 띠 + 결과 한 벌로(스펙 4.4.3), 필수 넷 통과 시험`

### Task 14: 작은 힙 시험 — 띠 읽기가 힙에서 이득임을 못 박기 (스펙 4.4.6-6) — 7.2 ③

단위 시험이 못 잡는 변이(「전체를 읽은 뒤 띠만 그리는」)를 잡는 유일한 시험이다. 자식 JVM 이라 느리다(수 초) — 시험 하나만 둔다.

**Files:**
- Create: `src/back/src/test/java/dev/ondolithj/shared/PhotoHeapTest.java`, `src/back/src/test/java/dev/ondolithj/shared/PhotoHeapChild.java`

**Interfaces:**
- `PhotoHeapChild`(시험 폴더의 `main` 클래스): 인자 `<입력 파일> <출력 파일> <붙잡을 바이트>`. 배열을 만들어 만지고(JIT 가 지우지 못하게 끝에서 읽는다), 입력을 읽어 `Photo.process(in, declared, () -> 1L << 40, out)` 를 부르고 `OK <폭> <높이>`·`FAIL <Reason 이름>`·`OOM` 중 하나를 stdout 에 한 줄로 쓴다. **힙이 모자라면 디코더가 `OutOfMemoryError` 를 `IIOException` 으로 감싸고 `Photo.process` 가 `UNREADABLE` 로 돌리므로**(탐침: 「Unable to allocate destination image, out of memory」·「Caught exception during read」) 실패는 `FAIL UNREADABLE` 로 오는 것이 보통이고 `OOM` 은 `Error` 가 그대로 나올 때다(잡는다 — 자식이라 시험 도구일 뿐이다). 가용량 공급자는 사전 검사를 우회한다(`1L << 40`; `Long.MAX_VALUE` 는 `× 4` 가 넘쳐 쓰지 않는다).
- `PhotoHeapTest`: 입력을 시험이 만들어 임시 폴더에 쓰고 `ProcessBuilder(<java.home>/bin/java, "-Xmx64m", "-Xms8m", "-XX:+UseSerialGC", "-cp", System.getProperty("java.class.path"), PhotoHeapChild, …)` 로 띄워 stdout 을 읽는다(시한 60초). 입력과 기대: 3264×2448 비 sRGB ICC(EXIF 방향 6), 3264×2448 sRGB, 4000×3000 비 sRGB ICC, 3839×3839 RGBA PNG — 모두 `OK`(방향 6 은 1440×1920, 나머지는 긴 변 1920). 붙잡는 양은 `28_747_237`(관문 진단의 유휴 Full GC 뒤 힙 `H`).

- [ ] **Step 1: 시험을 쓴다.** 힙 숫자는 탐침(맥 JDK 25)에서 `-Xmx64m` 가 `maxMemory` 64.9 MB 였고 지금 방식이 앞 셋을 죽였으며(`OutOfMemoryError`·`IIOException`), 띠는 `-Xmx56m` 에서도 `p8mi`·3839² PNG 를 처리했다 — 이 값을 출발점으로 쓰되 **구현 때 이 머신에서 먼저 맞춘다**(Linux 는 `maxMemory` 가 몇 MB 작다). 기대를 느슨하게 하려고 `-Xmx` 를 키우지 않는다 — `-Xmx64m` 에서 지금 방식(`BAND_BYTES = Long.MAX_VALUE`)이 실패하는 것이 시험의 존재 이유다.
- [ ] **Step 2: Red** — `BAND_BYTES` 를 `Long.MAX_VALUE` 로 바꾼다(한 띠 = 지금 방식과 같은 메모리). `cd src/back && nice -n 19 mise x -- ./mvnw -q -B test -Dtest=PhotoHeapTest` Expected: 실패 — 자식이 `OK` 가 아닌 줄(`FAIL UNREADABLE` 또는 `OOM`)을 출력(앞 셋 — 지금 방식이 `-Xmx64m` 에서 죽던 입력). **`FAIL UNREADABLE` 도 올바른 Red 다 — 시험을 고치지 않는다.** 시험을 고쳐야 하는 경우는 자식이 안 뜸·시한 초과·출력 없음뿐이다.
  - **대조군(커밋하지 않는 수동 한 번)**: 같은 변이(`BAND_BYTES = Long.MAX_VALUE`)로 같은 입력을 `-Xmx256m` 에서 돌려 모두 `OK` 가 나오는 것을 본다 — 그래야 실패 원인이 입력이 아니라 힙임이 증명된다. 대조군 결과를 보고에 적는다.
- [ ] **Step 3: Green** — `BAND_BYTES` 를 `4L * 1024 * 1024` 로 되돌린다. 같은 명령 Expected: exit 0, 네 입력 모두 `OK`. 실행 시간을 적는다.
- [ ] **Step 3b: 경계 사례(advisor 지적 — 「식이 통과라 하면 실제 힙도 충분한가」)** — `PhotoHeapChild` 에 모드를 하나 더한다: 가용량 공급자를 `1L << 40` 이 아니라 **실제 `Runtime` 식**(`maxMemory − (totalMemory − freeMemory)`, 처리기와 같은 식)으로 두고, 자식이 붙잡는 배열 크기를 **가용량이 대략 `need × 5/4` 가 되게** 정한다(자식이 `Photo.need`·`bandRows` 로 입력의 필요량을 계산하고 `maxMemory`·GC 뒤 사용량으로 역산 — 식 통과 직전 경계). 입력은 6000×4000(`big`)과 4000×3000 비 sRGB ICC. 기대 `OK` — `FAIL UNREADABLE`·`OOM` 이 나오면 **식이 모자란 것이다. 시험을 고치지 않고 여기서 멈춰 주 세션에 보고한다**(스펙 4.4.8, 사용자 몫). `-Xmx` 값은 이 머신(맥)과 아래 Linux 컨테이너에서 각각 맞춰 본다.
- [ ] **Step 3c: Linux 에서 한 번** — CI 가 Linux 이므로 PR 전에 `eclipse-temurin:25-jdk`(다이제스트 고정, `--cpus=2`, 시험 후 컨테이너 삭제, 남의 자원·이미지 삭제 금지)에서 `-Dtest=PhotoHeapTest` 를 한 번 돌려 통과를 본다(Maven 캐시는 읽기 전용 마운트가 아니면 컨테이너 안에서 새로 받는다 — 지시가 어려우면 `mise run test` 가 아닌 jar·클래스 디렉터리를 마운트해 `java -cp … PhotoHeapChild` 직접 실행). 못 돌렸으면 「미실행」과 이유를 보고한다.
- [ ] **Step 4: 전체 `Photo` 시험** — `-Dtest='PhotoTest,PhotoHeapTest'` 통과(실패·오류·skip 0, 시험 수는 surefire 보고서). `nice -n 19 mise run test` 의 백엔드 몫이 느리면 이번 Task 는 이 두 클래스만 돌리고, 전체는 Task 11 에서 돌린다.
- [ ] **Step 5: 이 시험이 Linux CI 에서 안정적인지는 모른다**는 사실과 `-Xmx` 를 맞춘 값을 결정 문서 메모(Task 11 몫)로 적어 둔다. 스크래치를 정리한다.
- [ ] **Step 6: 커밋** `사진 14: 작은 힙 시험 PhotoHeapTest(자식 JVM -Xmx64m, 띠 읽기가 힙을 지킨다)`

### Task 15: M7 다시 재기(관문 재판정) (스펙 4.4.7, 11.4·11.5) — 7.2 ④

Task 4 와 같은 방법·같은 갈래다. 달라진 것은 코드(Task 12~14)뿐이다. **필수 넷이 `201` + 긴 변 1920 이면 새 관문 통과, Task 5 로 간다.**

**Files:**
- Create: `results/core-1c3-band/`, `results/core-1c3-band-gc/`(원본)
- Modify: `docs/measure-lightsail.md`(「Phase 1-C3 코어 jar 사진 측정」 절에 「띠 읽기 뒤 관문 재판정」 소절), `docs/decisions.md`(7.2 절 끝에 결과 한 문단)

- [ ] **Step 1: jar** — Task 14 커밋 트리에서 `cd src/back && nice -n 19 mise x -- ./mvnw -q -B -DskipTests package`. 커밋 해시를 적는다.
- [ ] **Step 2: swap 확인** — 시작 때 Docker VM 의 SwapFree 를 본다. 1024 MiB 에 못 미치면 사용자 결정(2026-12-02)대로 `SWAP_MIB_OVERRIDE=900` 을 붙인다(그 값과 VM SwapFree 를 결과에 남긴다). 다른 컨테이너가 swap 을 쓰고 있어 달라질 수 있다.
- [ ] **Step 3: 판정 3회**(각각 새 컨테이너, 하나씩) — `[SWAP_MIB_OVERRIDE=900] TARGET=core JAR="$PWD/src/back/target/ondolith-j-0.0.1-SNAPSHOT.jar" LABEL=core-1c3-band ./measure.sh M7 1`, 이어서 `2`·`3`. 앞 회차가 FAIL 이어도 세 회차를 다 돌린다.
- [ ] **Step 4: 진단 1회** — `M7_DIAG=1 …(같은 환경) LABEL=core-1c3-band-gc ./measure.sh M7 1` → `./measure.sh clean`.
- [ ] **Step 5: 읽기 — 관문 숫자(`docs/measure-lightsail.md` 「관문」)와 나란히**
  - 회차마다 판정, 사진마다 상태·초·결과 크기, `memory.peak`·`memory.swap.peak`, OOM 건수, `OOMKilled`, health.
  - 필수 넷의 상태(201·1920)와 초 — 탐침 환산(스펙 4.4.5: 흔한 사진은 지금의 1.0~1.7배, 컨테이너는 탐침의 2~3배)과 대조. 나머지 여섯(`big`·`w43j`·`w11j`·`w43p`·`w11p`·`w11p16`)과 `prog` 의 상태·초. 예상(계산, 판정 아님): `w43j`·`w11j`·`w43p`·`w11p`·`w11p16`·`big` 201, `prog` 422. **w11p16 의 초가 환산(9~14초)을 크게 넘으면 사용자에게 보고한다.**
  - 거부가 남았다면 WARN 줄(필요량·gc 앞·뒤 가용량·최대 힙)을 적는다. **WARN 이 `사진 거부(읽기): …IIOException` 이면 디코더 안의 할당 실패일 수 있다 — 결함(갈래 3)이 아니라 메모리(갈래 2)로 다룬다**(`photo_judge` 가 422 를 모두 「7.2」로 묶으므로 WARN 사유로 가른다, 스펙 4.4.7). 진단의 Full GC 뒤 힙·멈춘 시간(`H`)도 관문과 대조한다.
- [ ] **Step 6: 판정 — Task 4 Step 5 의 갈래 넷을 그대로 쓴다**
  1. 세 회차 PASS(필수 넷 201·1920, 리더가 TwelveMonkeys, OOM 0, health 200) → 새 관문 통과. Task 5 로 간다.
  2. 필수 사진이 또 422 이거나 OOMKilled·죽음 → **여기서 멈추고 주 세션에 보고한다(사용자 질문).** 숫자(WARN 줄·진단 `H`)와 어느 쪽이 났는지, 그리고 스펙 4.4.8 의 얇은 여유 위험이 현실이 된 것인지를 함께 적는다. 식의 `SLACK`·띠 크기를 판정을 초록으로 만들려고 고치지 않는다 — 그것은 사용자와 정한다.
  3. 그 밖의 FAIL(500·빈 상태·긴 변이 1920 이 아닌 201 — 예: 띠 경계 줄무늬로 크기가 틀림) → 결함. 재현하는 실패 시험을 `PhotoTest` 에 먼저 쓰고(Red) 고치고 Task 12~14 의 해당 시험과 이 Task 를 다시 돌린다. 앞 원본은 지우고 그 사실을 적는다.
  4. 하네스 실패(exit 2) → 하네스를 고치고(셸 시험이 닿는 곳이면 Red 먼저) 다시 돌린다.
- [ ] **Step 7: 기록과 커밋**(갈래 1 일 때. 갈래 2 면 원본과 기록만 커밋하고 멈춘다)
  - 원본을 눈으로 훑고 `bash scripts/check-public.sh $(git ls-files -o --exclude-standard results/)` 를 돌린다(출력 없음, exit 0).
  - `docs/measure-lightsail.md` 「띠 읽기 뒤 관문 재판정」 소절: jar 커밋, 회차 표(판정·기동·앱 유휴·cgroup 최고·swap 허용·VM SwapFree), 사진 표(이름·상태·크기·초 — 세 회차 최소–최대, 관문 열과 나란히), 진단 `H`·멈춤 시간, 탐침 환산과의 대조, 판정.
  - `docs/decisions.md` 7.2 절 끝에 결과 한 문단(7.2 가 어떻게 닫혔는지, 남은 사용자 몫: 점진식 4000×3000·극단 폭 PNG 가 422 로 남음).
  - 커밋 `사진 15: 띠 읽기 뒤 M7 다시 재기 — 관문 재판정, 결과 원본과 측정 문서`

### 스펙 4.4 대조표 (4.4 시험·측정 → Task)

| 스펙 | 시험·확인 | Task |
|---|---|---|
| 4.4.1 띠 반복·방향·클립 | `띠로_읽은_결과는_한_번에_읽은_결과와_화소가_같다`, `방향_여덟_가지는_띠_둘_이상에서도_같다`, `띠_경계를_넘는_알파가_남는다` | 12 |
| 4.4.2 띠 높이 `bandRows` | `bandRows_는_폭_화소당_바이트로_줄_수를_정한다`, `점진식은_한_띠로_읽는다` | 12 |
| 4.4.3 필요량 | `필요량은_띠_벌_수_결과_한_벌_디코더_여유_8MiB`, 경계·MEMORY·점진식·16비트·넓은 PNG·ICC 벌 수, `관문의_필수_넷은_gc_뒤_가용량_55MB_로_통과한다` | 13 |
| 4.4.6-6 힙 | `PhotoHeapTest` | 14 |
| 4.4.7 측정 | `M7` 3회 + 진단 1회, 필수 넷 201·1920 | 15 |
| 4.4.5 시간 | `M7` 사진별 초(w11p16 환산 9~14초와 대조) | 15 |
