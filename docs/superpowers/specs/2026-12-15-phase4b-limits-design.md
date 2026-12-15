# Phase 4-B 설계 — 시한과 IP 단위 한도

작성 2026-12-15. **독립 검토의 C-1·C-2, I-1·I-2·I-4, M-1·M-2 반영 — 사용자 확인 전.** I-3·M-3·M-4 는 내용이 이 문서 작성자에게 전달되지 않아 반영 전이다. 원문 ondolith 는 읽기만 했고 AWS 자원은 만들지 않았다.

- **입력**
  - 개요: #6·#7·#8(:29-31), #50(:73), 4-B 절(:97-99), R3·R4·R5(:160-162), U11(:147)
  - 4-A 스펙: RA-5(:153), PA-6(:48)
  - decisions.md: :4857(2-E2 M-1), :4591(2-E1 I-1), :4825, :4004(M-7), :5043(2-F I-2), :7752-7755(RI-4)
  - measure-lightsail.md: :627·:642·:698-701
  - 원문: 86:177(8.1 서버 시한), 86:185(8.9 A-508), 72:182(응답 시한)
- **표기**
  - 「확인」은 직접 본 것, 「추정」은 보지 않은 판단, 「계산」은 적은 수에서 셈한 것이다.
  - 번호: 결정 `PB-n`, 완료 기준 `P4B-n`, 사용자 확인 전 `RB-n`. 검토 번호(C-n·I-n·M-n)가 가리키도록 뺀 번호도 그대로 둔다.
  - 백엔드 경로는 `src/back/src/main/java/dev/ondolithj/` 를 뺐다.

## 0. 범위

- **한 PR 이고 서버 코드만 바꾼다.** 새 main 파일·마이그레이션·새 의존성이 없고, 프런트 손 코드도 바꾸지 않는다.
  - 429·503 설명을 문서에 더하므로 생성 파일 `src/front/openapi.json`·`schema.d.ts` 는 다시 만든다(`OpenApiFileTest`·`npm run gen:api`).
- **고치는 곳**
  - `application.properties` 두 줄(PB-1·PB-8)
  - `shared/ApiErrors.java` 에 429 예외와 처리기(M-1)
  - `auth/RateLimitProperties.java` 에 키 셋(PB-3·4·5), `auth/AuthConfig.java` 의 주석 한 줄
  - 처리기: `board/SearchController`, `board/PostsController`(list·create·photo), `commerce/catalog/StorefrontController`, `board/AttachmentsController`(IP 키·동시 수)
  - PG 조회: `commerce/payment/PaymentGateway`·`TossGateway`·`ReconcileController`(PB-6)
  - 새 시험 파일 하나: `board/IpLimitTest.java`(P4B-3·4·5·7·9)
  - 시험 고정값
    - `AuthFixture.start`(AuthFixture.java:56-63)와 `src/front/e2e/stack.ts:106` 의 jar 인자에 새 키 셋을 100000 으로 준다. 모든 시험이 한 IP(127.0.0.1)에서 돌기 때문이다.
    - `startWith(` 로 띄우는 시험 9파일은 새 한도의 경로(검색·목록·상품 목록·글 작성·올리기)를 부르지 않는다(grep 확인).
    - `FakeGateway` 가 받은 시한을 기록한다.
  - 낡는 `ponytail:` 다섯: SearchController.java:29, PostsController.java:497, AttachmentsController.java:65, ReconcileController.java:51, PhotoStore.java:46
- **범위 밖**
  - 댓글 작성 한도
  - 대사 반영(resolve)·결제 승인·환불의 30초 초과 → RB-9
  - 스레드 풀 크기, 첨부 읽기 시한 300초
  - 1 MiB 이하 본문의 전체 시한(뺀 PB-2, RB-3 (가))
  - 다른 제한기의 키 상한 → RB-7
  - 검색 구절 수 제한·건수 캐시(measure-lightsail.md:642), 상품 목록 질의 자체(U11 (나))
  - CloudFront·WAF(4-F), 운영 문서(4-E), 재측정(4-I)

**이미 있는 것(확인)**

| 항목 | 있음 | 없음 |
|---|---|---|
| #6 시한 | Tomcat 기본 connectionTimeout 60초(BoardMediaApiTest.java:459 가 단언)<br>본문 1 MiB(RequestSizeLimit.java:39), 폼 1MB(application.properties:20)<br>사진·첨부 본문의 **전체** 시한 60·300초(PhotoStore.java:43·144, AttachmentsController.java:61) | 1 MiB 이하 본문의 전체 시한, 짧은 유휴 시한<br>본문을 읽지 않은 응답 뒤의 swallow 상한(기본 2MB, C-1) |
| #7 검색·목록 | 제한기(RateLimiter.java:46), IP 키(ClientIp.java:28)<br>IP 한도를 처리기에서 거는 꼴(OrdersController.java:215, ApiErrors.java:80) | 세 경로 모두 한도 없음(SearchController.java:29 `ponytail:`) |
| #7 올리기 | 계정 시간당 60, 408 은 10번으로 센다(PostsController.java:71·488·499, AttachmentsController.java:191·212) | IP 키, 첨부 본문 읽기의 동시 수 상한 |
| #7 글 작성 | — | 한도 없음(PostsController.java:416, M-7) |
| #8 A-508 | 예산 20초(ReconcileController.java:137·215)<br>Toss 시한 30초는 연결·머리·본문을 함께 덮는 총 시한이다(TossGateway.java:46·305-316) | 대사 경로만의 짧은 시한 |

## 1. 결정

| # | 결정 | 근거 | 버린 대안 |
|---|---|---|---|
| **PB-1** | **Tomcat 유휴 시한은 한 줄 `server.tomcat.connection-timeout=20s` 로 둔다.**<br>keep-alive 는 따로 두지 않는다. 그러면 20초를 따른다.<br>`threads.max` 200, `accept-count` 100, `max-connections` 8192 는 기본값 그대로다 | Boot 4.1.2 의 시한 속성은 `connection-timeout`·`keep-alive-timeout` 둘뿐이다(확인).<br>Tomcat 11.0.27 바이트코드(확인): `NioEndpoint` 가 소켓 읽기·쓰기 시한을 모두 이 값으로 둔다. 본문 읽기도 `disableUploadTimeout`(기본 true)이면 같은 값이다.<br>그래서 원문 넷(머리 10·읽기 30·쓰기 60·유휴 120초)을 따로 줄 수 없다. 이 값은 **유휴 시한이지 총 시한이 아니다**.<br>20초는 Tomcat 기본 `server.xml` 의 값이다. 멈춘 본문이 스레드와 사진 자리를 쥐는 시간이 60초에서 20초로 준다.<br>원본 keep-alive 가 CloudFront 값(기본 5초)보다 짧으면 CloudFront 가 닫힌 연결을 다시 쓸 수 있다(추정) | 10초 → RB-2.<br>keep-alive 120초. 유휴 연결 수만 는다 |
| **PB-2** | **뺐다(RB-3 (가), 검토 I-1).** 1 MiB 이하 본문의 전체 시한을 두지 않는다. `application.properties` 의 시한 줄 옆에 `ponytail:` 한 줄을 둔다 | 익명 경로(로그인·가입·담기)는 IP 한도가 본문을 읽은 뒤라 막지 못하고, 20초마다 1바이트를 보내는 본문은 스레드를 오래 쥔다(1 MiB × 19초, 계산).<br>**익명 느린 본문 200연결은 4-B 뒤에도 남는다.** 앞단 CloudFront·WAF(4-F)가 잇는다 | 세는 스트림에 30초 시한(초안). 시한 판정이 읽기가 돌아온 뒤라 상한이 「30초 + 유휴 한 번」이고, 다른 경로의 시한과 겹친다 |
| **PB-3** | **공개 읽기 IP 한도.** 통합 검색, 게시판 글 목록(게시판 안 `q` 포함), 상품 목록(`q` 포함) 세 처리기가 한 키 `read-ip:`+`ClientIp.key` 를 기본 제한기(분당, 키 상한 없음)에 센다.<br>설정은 `public-read-ip` 이고 기본 120 이다. 처리기 맨 앞, 입력 검사 전에 센다.<br>넘으면 `ApiErrors.TooMany` 를 던지고, `ApiErrors` 의 처리기가 기존 `tooMany`(429·`Retry-After`·Problem Details)로 바꾼다. **처리기 반환형은 그대로다**(검토 M-1). 문서에는 `@ApiResponse(429)` 만 더한다 | 이 IP 가 쓸 수 있는 몫(계산): 120/분은 2 req/s 다. 가장 비싼 구절 검색 처리량(22.51–28.53, :627)의 약 9%, 상품 목록(61–62, :701)의 약 3%다.<br>정상 사용(추정): 사람 한 명이 목록·검색을 5~10초에 한 번(6~12/분), 창 초점을 옮길 때 다시 부르는 몫(`main.tsx:12` 는 `retry` 만 끈다)으로 약 1.5배. 합쳐 9~18/분이라 IP 하나를 7~13명이 함께 써도 닿지 않는다.<br>관리 화면이 관리 경로 밖에서 부르는 것은 `/api/site` 하나다(`features/admin` grep). 재고 스캔(RI-4)은 admin-ip 60 만 쓴다.<br>U11 (가): IP 하나의 몫만 묶는다. 사이트 전체의 61 req/s 는 그대로다 | Tomcat `RateLimitFilter`. 키가 `getRemoteAddr` 라(javap 확인) 4-A 뒤에는 CloudFront 엣지로 센다.<br>`/api/**` 전체 한도. 관리·스캔 계산이 깨진다.<br>필터 하나. 새 파일·빈 둘·보안 체인 줄이 든다.<br>반환형을 `ResponseEntity<?>` 로 바꾸기(초안). 200 스키마를 손으로 다시 적어야 한다 |
| **PB-4** | **글 작성 IP 한도.** `POST /api/boards/{slug}/posts` 가 기본 제한기에 `post-ip:` 를 센다. 설정 `post-ip` 의 기본은 10/분이다.<br>차례는 존재 404 → 관문 403 → **429** → 입력 422 다. 사진 올리기와 같은 차례다(PostsController.java:478). 본문이 JSON 이 아닌 400 은 처리기 앞이라 세지 않는다 | M-7.<br>계정을 늘려도 IP 하나는 분당 10 이다. 가입도 IP 당 시간당 5 다(RateLimitProperties.java:14).<br>**양은 묶지 못한다**(계산): IP 하나가 하루 10 × 1 MiB × 1,440 ≈ 14 GiB 를 보낼 수 있다 → RB-5 | 계정 키·다른 창 → RB-5.<br>시간 창. `hourlyLimiter` 에 넣으면 상한 1만을 가입·재설정과 함께 센다(S-10) |
| **PB-5** | **올리기 IP 키.** 사진(:488)·첨부(:191)가 계정 키 다음에 `upload-ip:` 를 `uploadLimiter` 에 센다. 설정 `upload-ip-per-hour` 의 기본은 **300** 이다(검토 I-2).<br>408 이면 **두 키 모두** 10번으로 센다.<br>A-310 은 지금처럼 세지 않는다 | 2-E1 I-1 의 남는 위험(:4591).<br>408 가중 때문에 IP 키가 60 이면 공용 IP(사무실) 안에서 느린 올리기 여섯 번에 모두가 한 시간 막힌다. 300 이면 서른 번이다.<br>대가(계산): IP 하나가 계정을 여럿 써서 사진 자리를 쥐는 시간은 시간당 300/10 × (60 + 20)초 = 40분 이하다. 60 이면 8분이었다.<br>시간 창이라 상한이 필요하다. 그래서 올리기 키만 쓰는 `uploadLimiter`(AuthConfig.java:53-56)에 넣는다 | IP 키를 1번만 세기. 계정 여럿으로 자리를 쥐는 길이 남는다.<br>기본 60(초안). 공용 IP 가 막힌다 → RB-6 |
| **PB-6** | **A-508 목록의 PG 조회는 하나에 5초다.**<br>`PaymentGateway` 에 기본 메서드 `lookup(String, Duration)` 을 둔다. 기본 동작은 `lookup(String)` 을 부른다.<br>`TossGateway` 는 받은 시한으로 `call` 한다(`call` 에 시한 인자, 기존 세 호출은 30초). 이 메서드는 ReconcileController 의 목록만 부른다. 예산 20초는 그대로다 | 원문 8.9(86:185) 와 같은 값이다.<br>최악은 20 + 5초 + DB 로 약 25초다(계산). CloudFront 기본 응답 시한 30초 안이다.<br>넘으면 CloudFront 가 **GET 을 다시 보낸다**(기본 3번, AWS 문서 확인). 그러면 대사가 세 번 돌고 그때마다 payment-reconcile 한도를 쓴다 | 예산만 줄이기. 예산이 0 이어도 조회 하나가 30초다(계산).<br>공장에 시한 인자. 공장·`FakeGatewayConfig`·`PaymentSettings` 가 바뀐다 |
| **PB-7** | **키 상한(4-A RA-5 의 답).** 분당 키 `read-ip`·`post-ip` 는 상한이 없는 기본 제한기에 넣는다. 시간당 키 `upload-ip` 는 `uploadLimiter`(1만)에 넣는다. 다른 제한기의 상한은 그대로다 | 키 하나는 122 B 다(jshell 실측, JDK 25.0.5, 10만 키, 두 번 같음).<br>분당 창은 창이 바뀔 때 지도를 버린다(RateLimiter.java:49-52). 그래서 키 수는 처리량 × 60초 이하다.<br>천장은 `/api/health` 실측값으로 둔다: S5 1,737–2,253(:543), S6 1,472–1,689 req/s(:143). 창 하나는 약 16 MB(S5)·12 MB(S6)다(계산). 4-A 뒤 login-ip·admin-ip 로 이미 같은 천장이다. 힙에 견준 크기는 U5 가 미정이라 4-I 에서 본다.<br>상한을 두면 닫히는 쪽이다. /48 하나로 그 분 동안 모든 방문자의 목록이 429 가 된다 | 상한 있는 제한기 열 개를 모두 10만으로. 최악 합 122 MB(계산)<br>상한에 닿으면 통과 |
| **PB-8** | **본문을 읽지 않은 응답 뒤에 남은 본문을 읽지 않는다(검토 C-1).** `server.tomcat.max-swallow-size=0` 한 줄이다. Tomcat 은 응답을 낸 뒤 남은 본문을 한 번만 읽고 연결을 닫는다. 그 한 번은 막히는 읽기라, 본문을 한 바이트도 안 보낸 요청은 유휴 시한(20초)까지 스레드를 쥔다(최종 검토 I-2) | 기본(2MB)이면 413·403·408·429·503 모두 응답 뒤에 남은 본문을 손님 속도로 읽으며 작업 스레드를 쥔다(주 세션 실험, Tomcat 11.0.27 단독). 이 저장소에서도 작업 스레드 하나로 띄워 1초마다 1바이트를 보내면 health 가 9,093ms 뒤에 답했다(실측, P4B-1).<br>이 줄이 없으면 PB-3~5·PB-9 의 429·503 이 스레드를 놓지 못해 한도가 뜻을 잃는다.<br>**대가**: 본문을 보내는 중에 거절된 손님은 문구 대신 연결 끊김을 볼 수 있다(3절) | 기본 그대로. 한도·동시 수 상한이 스레드를 지키지 못한다.<br>작은 값(예: 64 KiB). 느린 손님에게는 64 KiB 를 읽는 동안이 길어 같은 문제다(추정) |
| **PB-9** | **첨부 본문 읽기의 동시 수 상한(검토 C-2, RB-1 (나)).** `AttachmentsController` 의 인스턴스 칸 `Semaphore`(상수 8, 설정 키 없음)를 본문 읽기 앞에서 `tryAcquire` 하고 못 얻으면 503 이다. 읽기가 끝나면(성공·413·408·IO 오류 모두) `finally` 에서 놓는다.<br>차례는 「… 디스크 503 → 이름·형식 422 → **동시 수 503** → 본문 413·408 → 내용 422」다. 한도(429)보다 뒤라 503 도 시간당 한도에 센다 | IP 키는 요청을 시작할 때 1번 세고 10배 가중은 408 뒤에야 걸린다. 시간 고정 창이라 창 경계에서 한 짝(계정, /64)이 계정 한도의 두 배(120)를 연달아 시작할 수 있다. **짝 둘이면 240 > 스레드 200 이라 사이트 전체가 약 5분 멈춘다**(계산, decisions.md:4825).<br>상한 8 이면 첨부만 막히고 사이트는 산다. 사진 자리(PhotoStore)와 같은 꼴이다.<br>**PB-8 이 전제다.** 그 줄이 없으면 503 을 받은 요청의 스레드가 본문을 손님 속도로 읽어 버린다.<br>인스턴스 칸이다. `static` 이면 한 JVM 의 시험 컨텍스트들이 자리를 나눠 쓴다 | (가) 4-F WAF 에 맡기기.<br>설정 키. 값을 바꿀 까닭이 아직 없다 |

새 한도 요약: `read-ip` 분당 120 · `post-ip` 분당 10 · `upload-ip` 시간당 300 · 첨부 동시 8. 앞의 셋은 `ondolithj.rate-limit.*` 로 바꿀 수 있다.

## 2. 완료 기준

시험은 `127.0.0.1` 로 보낸다. 한도 시험은 `startWith` 로 띄우고 값을 작게 준다(같은 키를 명령줄에 두 번 주지 않는다). 방문자를 바꿀 때는 `origin.secret` 을 켜고 XFF 를 붙인다(4-A 꼴).

| # | 단언 |
|---|---|
| **P4B-1** | 커넥터의 `connectionTimeout`·`keepAliveTimeout` 이 20000 이다(BoardMediaApiTest, 검토 M-2 — 20초 날 소켓 시험은 두지 않는다).<br>C-1 행동: 작업 스레드 하나·연결 시한 3초로 띄우고, 익명 JSON POST 에 CSRF 머리 없이 `Content-Length: 100000` 과 10바이트를 보내 403 을 받은 뒤 1초마다 1바이트를 6번 보낸다. 그동안 `GET /api/health` 가 1,500ms 안에 답한다. 커넥터 `maxSwallowSize` 가 0 이다(Boot 가 값을 넘기는지) |
| **P4B-2** | 뺐다(PB-2) |
| **P4B-3** | `public-read-ip=3` 이면 같은 방문자의 검색·목록·상품 목록 세 번 뒤 넷째가 429·`Retry-After`·Problem Details 다. 세 경로가 한 키를 쓴다.<br>다른 방문자는 422(낱말 없음)·404(없는 게시판)·422(쪽 0) 세 번 뒤 넷째가 429 다.<br>같은 방문자가 관리 경로·글 보기·`/api/site` 를 10번씩 불러도 세지 않는다.<br>셋째 방문자는 200 이다 |
| **P4B-4** | `post-ip=2` 면 404·403 은 세지 않고, 422 와 201 을 센 뒤 **다른 계정**의 셋째 작성이 429 이고 글 행 수가 그대로다. 한도를 빼는 변이에서 Red 다 |
| **P4B-5** | `upload-ip-per-hour=20` 에서 같은 IP 의 계정 A 가 첨부 408, 계정 B 가 사진 408 을 받으면 셋째 계정 C 의 올리기는 429 다.<br>사진·첨부 어느 한쪽에서 IP 키를 1번만 세는 변이에서 Red 다(다른 방문자 단언은 P4B-3 이 덮는다) |
| **P4B-6** | · `TossGatewayTest` 꼴로, 3초 늦게 답하는 루프백 서버에 `lookup(key, 200ms)` 를 부르면 600ms 안에 Unknown `timeout` 이다(어댑터 기본 시한은 1초).<br>· A-508 목록이 부른 lookup 의 시한이 모두 5초다(`FakeGateway` 기록). 시한 없는 `lookup` 을 부르는 변이에서 Red 다.<br>· 예산 + 조회 시한 ≤ 25초를 단언한다(원문 `TestReconcileFitsInsideCloudFrontsDefaultResponseTimeout` 꼴) |
| **P4B-7** | `read-ip`·`post-ip` 를 세는 세 처리기의 제한기 칸이 `@Primary` 빈과 같은 객체다(`ReflectionTestUtils`, `isSameAs`) |
| **P4B-8** | 기존 시험이 단언을 고치지 않은 채 녹색이다. 예외 셋:<br>· BoardMediaApiTest.java:459 의 60000 → 20000(의도한 값)<br>· `OpenApiFileTest` 의 응답 코드 목록에 429 를 더한다(검색·글 목록·상품 목록, 글 목록과 보기가 함께 쓰던 루프를 나눈다)<br>· `RequestSizeLimitTest` 의 chunked 2 MiB 두 시험(운영·설치 컨텍스트): 응답을 받으면 기존 단언 그대로, 연결이 끊기면 통과, 어느 쪽이든 서버 로그에 「처리하지 못한 예외」가 없다(PB-8 의 대가, 3절)<br>`openapi.json` 의 차이는 새 429 넷, 올리기 둘의 429 설명, 첨부 503 설명뿐이고, 200·201 스키마는 그대로다.<br>`npm test && npm run typecheck` 가 녹색이다. `mise run e2e` 는 미실행 |
| **P4B-9** | 한 회원이 느린 첨부 8개로 자리를 다 쥐면 아홉째(머리만)가 503 이다. 느린 첨부를 끝내면 여덟 모두 201 이고, 이어 올린 첨부가 201 이다. 상한을 빼는 변이에서 Red 다 |

## 3. 확인한 것과 못 한 것

**확인(2026-12-15)**
- spring-boot-tomcat 4.1.2 메타데이터(`~/.m2`): `connection-timeout`(기본 없음), `keep-alive-timeout`(없으면 connectionTimeout), `max-swallow-size`(기본 2MB), `threads.max` 200, `accept-count` 100, `max-connections` 8192
- Boot 가 `max-swallow-size=0` 을 커넥터에 넘긴다(시험 단언, P4B-1)
- Tomcat 11 문서(context7): connectionTimeout 의 정의, 기본 60000, `server.xml` 은 20000, `disableUploadTimeout` 이 true 면 본문에도 쓴다
- tomcat-embed-core 11.0.27 javap: `NioEndpoint` 가 읽기·쓰기 시한에 `getConnectionTimeout` 을 넘긴다. `RateLimitFilter` 는 `getRemoteAddr` 를 키로 쓴다
- 원본 확인 403 을 포함해 본문을 읽지 않은 응답 뒤 swallow 가 스레드를 쥔다(주 세션 실험 Tomcat 단독, 이 저장소의 P4B-1 시험)
- **swallow 0 의 대가 실측**: chunked 2 MiB 본문(1 MiB 초과)은 400 응답을 다 읽기 전에 연결이 끊겼다(`chunked transfer encoding, state: READING_LENGTH`). 설치 컨텍스트 3/3, 운영 컨텍스트 2/3(macOS). Content-Length 1 MiB + 1 의 413 과 작은 본문의 429·422 는 응답을 받았다(여섯 클래스 110건을 세 번)
- 프런트의 올리기 전 크기 검사: 회원·관리 사진(RichEditor.tsx:218), 첨부(PostEditPage.tsx:58), 테마(ThemesPage.tsx:162)는 있다. **상품 사진(ProductImages.tsx:49)은 없고** 413 응답의 문구만 바꾼다
- CloudFront 안내서(context7): 응답 시한 기본 30초(패킷 사이 유휴 시한이기도 하다), GET·HEAD 만 다시 보냄, keep-alive 기본 5초
- jshell(JDK 25.0.5, SerialGC): `HashMap<String,Integer>` 키 하나가 122 B 다

**확인 못 함(추정·미실행)**
- NIO 가 요청 줄·머리를 기다리는 동안 작업 스레드를 놓는지(놓는다고 추정)
- CloudFront 가 방문자의 느린 본문을 원본에 모아서 넘기는지. PB-2 를 뺀 위험이 CloudFront 뒤에서 얼마나 남는지가 여기에 달렸다
- swallow 0 의 끊김이 Linux(CI·Lightsail)와 브라우저에서 얼마나 자주 나는지. 위 실측은 macOS 의 JDK HttpClient 다
- 원본 keep-alive 가 CloudFront 값보다 길어야 하는지, 짧으면 502 를 내는지
- JVM 이 512MB 등급에서 고를 최대 힙(PB-7 의 16 MB 와 견줄 값)
- 사람의 목록 호출 빈도(PB-3 의 수는 추정)
- 실제 CloudFront·Lightsail(U4)

## 4. 사용자 확인 전 — 위험

| # | 무엇 | 선택지 | 추천 |
|---|---|---|---|
| **RB-1** | 첨부 본문 읽기의 동시 수 | (가) 4-F WAF<br>(나) 상한 8(PB-9) | **(나)로 만들었다** |
| **RB-2** | 유휴 시한 값 | (가) 20초<br>(나) 10초<br>(다) 60초 그대로 | (가) |
| **RB-3** | 1 MiB 본문의 전체 시한 | (가) 받아들이고 `ponytail:` 만 남긴다<br>(나) 30초 | **(가)로 만들었다**(PB-2) |
| **RB-4** | `public-read-ip` 값 | (가) 120<br>(나) 60<br>(다) 300 | (가). 사무실은 설정으로 올린다. 4-E 에 RI-4 와 같은 줄을 넣는다 |
| **RB-5** | 글 작성의 키와 창(M-7 은 양의 문제다) | (가) IP 분당 10 만. IP 하나가 하루 약 14 GiB(계산)<br>(나) (가)에 계정 시간당 30 을 더한다. 계정 하나가 하루 약 0.7 GiB(계산). 한 줄과 설정 하나<br>(다) 계정만 | (나). **4-B 는 (가)만 만들었다** — (나)는 답을 받은 뒤에 더한다 |
| **RB-6** | `upload-ip-per-hour` | (가) 300 — 공용 IP 의 408 가중을 견딘다. IP 하나가 사진 자리를 시간당 40분까지 쥔다<br>(나) 60 — 8분. 느린 올리기 여섯 번에 공용 IP 전체가 한 시간 막힌다 | **(가)로 만들었다**(검토 I-2) |
| **RB-7** | 다른 제한기의 키 상한. `hourlyLimiter` 를 익명 reset·signup 과 관리자 mail-test·payment-verify 가 함께 쓴다. /64 를 바꿔 시간당 1만 키를 채우면 관리 작업도 닫힌다(계산) | (가) 그대로 두고 WAF 레이트 리밋(4-F)<br>(나) 상한 올리기<br>(다) 관리자 키만 다른 제한기로 | (가) |
| **RB-8** | **RA-2 와 겹치는 곳.** `origin.secret` 없이 CloudFront 뒤에 두면 키가 엣지 IP 가 된다. 4-B 부터는 그 엣지를 지나는 방문자 모두가 목록·검색 120/분을 나눠 써서 곧 429 가 된다.<br>**원본 앞에 LB 를 두면 설정이 있어도 다시 한 버킷이다**(검토 I-4). `ClientIp.trust` 가 XFF 의 마지막 값(LB 가 본 CloudFront 주소)을 방문자로 읽는다(4-A RA-1 의 `ponytail:`) | (가) 4-E 의 「켜는 차례」를 필수로 적고, LB 구성이면 「끝에서 둘째」로 고친다고 적는다<br>(나) 설정이 없으면 새 한도를 끈다 | (가) |
| **RB-9** | **30초를 넘는 POST**(범위 밖): 결제 승인(PaymentController.java:321-322, ExchangePayController.java:278-279), 환불 보내기(Refunds.java:414·553), 대사 반영(PaymentLedger.java:86). CloudFront 는 30초에 504 를 내고 다시 보내지 않는다 | (가) 4-F 에서 원본 응답 시한을 60초 이상으로<br>(나) 경로마다 시한 줄이기<br>(다) 그대로 | (가) |
| **RB-10** | **PB-8 의 대가.** 본문을 보내는 중에 거절된 손님(크기 413, 한도 429, 동시 수 503, 인증 401·403)은 문구 대신 연결 끊김을 볼 수 있다. 크기는 상품 사진을 뺀 화면이 올리기 전에 막는다. 크기가 아닌 거절은 선검사로 막을 수 없다 | (가) 받아들인다<br>(나) 상품 사진 화면에도 크기 선검사를 더한다(프런트 한 줄) | (가). (나)는 4-B 범위 밖이다 |

**한계**(받아들이는 것)

- 올리기 IP 키는 따로 1만 개까지 센다. IP 를 바꿔 가며 가득 채우면 그 시간 창 동안 새 IP 의 IP 한도가 꺼지고 계정 한도만 남는다(4-B 전과 같다).
- 머리만 보내고 본문을 안 보내면 거절(403·429·503) 뒤에도 스레드를 유휴 시한(20초)까지 쥔다. 익명 느린 본문과 같은 크기의 위험이다(4-F).
- 첨부 자리 8개는 계정 둘이 쥘 수 있다(20초마다 1바이트를 보내다 300초 직전에 끝내면 408 가중이 붙지 않는다 — 계산, 최종 검토 I-4). 그동안 모든 회원의 첨부가 503 이다. 계정별 동시 수나 최소 전송 속도는 넣지 않았다.
- 글 수정에는 IP 한도가 없다. 1 MiB 수정 반복의 DB 쓰기는 남는다.
- 첨부 422·409·404 와 사진 415 도 본문을 보내는 중이면 문구 대신 연결 끊김으로 보일 수 있다(RB-10, 추정).
- 응답을 조금씩 읽는 손님이 내려받기 스레드를 얼마나 쥐는지는 확인하지 않았다.
- 분당 고정 창이라 창 경계에서 두 배까지 지나갈 수 있다. 기존 한도와 같다(RateLimiter.java:11).
- 한 IP 에서 분당 120번 넘게 목록을 부르는 크롤러는 429 를 받는다(검색 노출 영향은 추정). 프런트는 목록 429 를 일반 오류로 보인다.
- IP 한도는 여러 IP·/48 로 나뉜 요청을 막지 못한다. WAF 가 잇는다(4-F, 원문 72:183).
- **익명 느린 본문 200연결은 4-B 뒤에도 남는다**(PB-2). CloudFront·WAF 가 잇는다.
- **4-I 에 넘길 것**: `measure.sh` 의 `board`·`board-q`·`search-wide`·`shop`·`shop-q` 는 `ab` 가 한 IP 에서 수천 번 보내므로 429(Non-2xx)로 실패한다. 4-I 는 `public-read-ip` 를 크게 주고 잰다.
- **4-E 에 한 줄**: CloudFront keep-alive 는 20초 이하로 둔다. 추정에 기댄 권고다(3절).
