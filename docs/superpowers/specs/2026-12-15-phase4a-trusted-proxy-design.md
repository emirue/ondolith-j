# Phase 4-A 설계 — 믿을 프록시·원본 확인

작성 2026-12-15, **독립 검토(Critical 0, Important 4, Minor 8) 반영 — 사용자 확인 전.** 코드·빌드·시험은 하지 않았다. 원문 ondolith 는 읽기만 했고, AWS 자원은 만들지 않았다.

- **입력**
  - 개요(`2026-12-15-phase4-deploy-overview.md`): #3~#5(:26-28), 4-A 절(:92-95), R1·R2(:157-158), U6(:141)
  - request-core.md:255
  - decisions.md: :34(NFR-106), :153(D86 1.12), :1907(EQ10 /64), :2835(M-6), :4001(M-4), :5938(M-8), :6831(R-15), :7091(M-2)
  - phase0-design.md:78
  - 원문: 86:50(1.12), 72:114-144(프록시 뒤 한도), 72:176(원본 HTTPS), 72:196-200(웹훅), 71:154(서버에서 헬스 확인)
- **표기**
  - 「확인」은 파일·문서·바이트코드를 직접 본 것, 「추정」은 보지 않은 판단, 「미실행」은 돌리지 않은 것이다.
  - 번호: 결정 `PA-n`, 완료 기준 `P4A-n`, 사용자 확인 전 `RA-n`.
  - 백엔드 경로는 `src/back/src/main/java/dev/ondolithj/` 를 뺐다.

## 0. 범위

- **한 PR 이고 서버 코드만 바꾼다.** 마이그레이션·새 의존성·프런트 변경은 없다.
- **새 파일**: `shared/OriginCheck.java`(필터)와 그 시험.
- **고치는 곳**
  - `shared/ClientIp.java` — 방문자 IP 규칙(PA-5)과 `key`(PA-6)
  - `config/ConfigFile.java` — 선택 키 `origin.secret`(PA-2)
  - `Launcher.java` — 그 값을 속성으로 넘긴다(PA-2)
  - `application.properties` — 한 줄(PA-7)
  - `shared/RequestSizeLimit.java` — 거부 응답을 쓰는 메서드를 함께 쓴다(PA-3)
  - 한도 키를 만드는 9줄(PA-6)
  - 이 변경으로 낡는 `ponytail:` 주석 다섯: ClientIp.java:11, CartController.java:46, CheckoutController.java:64, OrdersController.java:49, Views.java:22
- **뒤 단계와의 관계**: 4-B 의 IP 한도는 PA-6 의 `key` 를 쓴다.
- **범위 밖**
  - 제한기 키 상한(RA-5)
  - 비밀 값 둘을 겹쳐 받기(RA-3)
  - CloudFront 와 Lightsail 방화벽 설정(4-F)
  - 운영 문서(4-E)
  - 원본 TLS(U6 — RA-1)
  - Tomcat 시한과 IP 한도(4-B)
  - 설치 컨텍스트의 원본 확인(PA-2)
  - 실제 CloudFront 를 거친 확인(미실행 — U4)

## 1. 결정

| # | 결정 | 근거 | 버린 대안 |
|---|---|---|---|
| **PA-1** | **원본 확인은 비밀 헤더를 대조하는 필터로 한다.**<br>CloudFront 원본 설정에 사용자 정의 헤더 `X-Origin-Verify: <값>` 을 두고, 서버 필터가 그 값을 대조한다.<br>헤더 이름은 코드에 고정한다. 공개 저장소라 이름은 비밀이 아니고, 비밀은 값뿐이다. 값은 설정 파일에 둔다.<br>대조는 `getHeader` 값의 UTF-8 바이트를 `MessageDigest.isEqual` 로 견준다.<br>**모든 경로**에 건다. 4-D 가 HTML 요청을 Spring 으로 보내므로 `/api/*` 만으로는 모자란다.<br>필터는 운영 컨텍스트에만 둔다. `shared` 의 `@Component` 라 운영 컨텍스트가 스캔하고, 설치 컨텍스트의 `@Import` 목록(InstallApplication.java:27)에는 넣지 않는다 | R1(개요:157), request-core.md:255 「CloudFront 만 아는 헤더 확인」.<br>AWS 문서(확인 — 4절):<br>· 방문자가 같은 이름의 헤더를 보내도 CloudFront 가 값을 덮어쓴다.<br>· 이 이름은 CloudFront 가 붙일 수 없는 이름 목록(`X-Real-Ip`·`X-Amz-*`·`X-Edge-*`·`Host` 등)에 없다.<br>· 사용자 정의 원본은 「이 헤더가 있는 요청만 받게」 하라고 안내한다 | CloudFront 대역 목록과 대조하기. 대역이 바뀌어(원문 72:144) 목록을 설정에 넣고 계속 갱신해야 한다 |
| **PA-2** | **설정 키와, 키가 없을 때의 동작.** 설정 파일에 선택 키 `origin.secret` 을 둔다.<br>· **키가 없으면 끈다.** 지금 동작 그대로다. 로컬 개발·시험·E2E·설치 직후가 여기에 든다. 운영 컨텍스트가 뜰 때 WARN 한 줄을 남긴다: 「origin.secret 이 없어 원본 확인이 꺼져 있습니다」.<br>· **켜짐·꺼짐 판정, 값 검사, WARN 은 필터 생성자가 실효 속성 값으로 한다.** `Launcher` 가 넘기는 값은 기본 속성이라 환경변수·기동 인자·작업 폴더의 `application.properties` 가 덮기 때문이다. `ConfigFile` 도 같은 static 검사를 부른다.<br>· **키가 있으면** 다른 키처럼 앞뒤를 `strip` 한 뒤, 값이 base64·base64url 글자(`A-Za-z0-9+/=_-`) 32자 이상이어야 한다(최종 검토 I-1: `${…}` 는 해석기가 값을 오류 문구에 싣거나 바꾼다). 빈 값·짧은 값·안쪽 공백·비 ASCII 는 깨진 설정으로 보고 종료 1 한다(FR-110, Launcher.java:57-60). 오류 문구에 값을 싣지 않는다.<br>· `ConfigFile` 끝에 칸 `originSecret` 을 더한다(`""` 이면 없음). 지금의 9인자 생성자는 남겨 `""` 를 넘긴다. 그래서 `new ConfigFile(` 호출처 가운데 시험 9곳과 `InstallService` 는 그대로고, `load` 안의 한 곳(ConfigFile.java:46)만 10인자로 바뀐다. `render` 는 값이 있을 때만 쓴다. `toString` 은 칸을 하나씩 나열하는 꼴이라(ConfigFile.java:74-77) 새 칸이 저절로 빠진다.<br>· `Launcher` 가 값을 기본 속성 `ondolithj.origin-secret` 으로 넘긴다. seal-key 를 넘기는 자리와 같다(Launcher.java:117-125). 그 `Map.of` 에는 지금 9쌍이 들어 있어, 하나를 더하면 상한 10쌍에 닿는다. 그래서 값이 없을 때도 `""` 로 늘 넘긴다. 조건에 따라 넣는 꼴은 들어가지 않는다. 시험은 `--ondolithj.origin-secret=` 인자로 값을 준다(AuthFixture 의 `extra`).<br>· **설치 컨텍스트는 늘 끈다.** 설치 컨텍스트는 설정 파일이 없을 때만 뜬다(Launcher.java:53-55). 설치는 지금처럼 방화벽으로 막는다(README.md:31). 설치가 쓰는 파일에는 이 키가 없다 | 비밀을 두는 곳은 0600 설정 파일 하나다(ConfigFile.java:54-58, R1).<br>공백을 막는 까닭: 앞뒤 공백을 CloudFront 와 Tomcat 이 다르게 다루면, 맞는 값이 틀린 값으로 보여 사이트가 잠길 수 있다(추정).<br>32자는 `openssl rand -base64 32` 의 출력(44자)이 넘는 하한이다 | 키가 없으면 거부(fail-closed). 설치 직후 운영 컨텍스트가 모두 403 이 된다 → RA-2.<br>환경변수나 `config/application.properties`. 비밀을 담는 파일이 둘이 된다. Launcher.java:97 이 「환경변수·파일로 새지 않게」 하려고 피한 길이다 |
| **PA-3** | **거부 응답의 꼴과 필터 순서.**<br>거부는 403 Problem Details 이고 문구는 「CloudFront 를 거친 요청만 받습니다」 하나다. 헤더가 없는 경우와 틀린 경우를 가르지 않는다. 헤더 넷은 413 과 같다.<br>`RequestSizeLimit.refuse`(RequestSizeLimit.java:103-109)를 상태와 문구를 받는 static 메서드로 바꿔 둘이 함께 쓴다. 지금 부르는 곳은 :81·:95 둘이다.<br>순서는 `Ordered.HIGHEST_PRECEDENCE + 1` 이다. `RequestSizeLimit`(HIGHEST, :36) 다음이고 `SessionRepositoryFilter`(-2147483598 = MIN+50) 앞이다. 그래서 거부된 요청은 세션 표를 읽지 않고, 보안 체인·컨트롤러·한도에도 닿지 않는다 | 두 필터의 order 값이 같으면 차례가 정해지지 않는다.<br>`RequestSizeLimit` 이 앞이라 큰 Content-Length 요청은 403 보다 413 을 먼저 받을 수 있다. 어느 쪽이든 본문은 읽지 않는다 | `sendError(403)`. 오류 디스패치를 거치므로 응답 꼴이 컨테이너 설정에 달린다(추정) |
| **PA-4** | **헬스 하나만 예외로 둔다.** 메서드가 `GET` 이고 `getRequestURI()` 가 정확히 `/api/health` 일 때만 헤더 없이 통과시킨다. 방문자 IP 속성은 달지 않는다.<br>끝 `/`, `;x`, 대문자, 다른 메서드는 예외가 아니다 | 서버 안에서 헬스를 확인하는 절차(원문 71:154 꼴, NFR-301 업그레이드)와 U6 (다)의 LB 헬스 확인이 헤더 없이 돌아야 한다.<br>헬스 응답은 state 와 version 뿐이고(HealthController.java:13-27) CloudFront 로도 보인다.<br>정확 일치는 RequestSizeLimit 의 fail-closed 꼴(:28-29)과 같다 | 예외 없음. 서버 안의 확인도 값을 붙여야 해서 셸 이력에 값이 남는다.<br>루프백 예외. 같은 서버에 프록시를 두면 모든 요청이 루프백에서 와 확인이 꺼진다 → RA-4 |
| **PA-5** | **방문자 IP 를 정하는 규칙.** `ClientIp` 는 원본 확인을 **통과한 요청에서만** `X-Forwarded-For` 를 본다.<br>① `X-Forwarded-For` 헤더 줄이 정확히 하나여야 한다(`getHeaders` 로 센다). 둘 이상이면 믿지 않는다.<br>② 그 줄의 **마지막 조각**(`substring(lastIndexOf(',') + 1)` — `split` 은 끝의 빈 조각을 버려 쓰지 않는다)을 `strip` 하고 `InetAddress.ofLiteral` 로 읽는다. DNS 는 조회하지 않는다. 읽지 못하면 믿지 않는다.<br>③ 믿으면 `getHostAddress()` 값을 요청 속성에 단다.<br>④ **믿지 못하면 400 으로 거부한다.** XFF 가 없거나 두 줄 이상이거나, 마지막 조각을 읽지 못하는 경우다. 거부는 PA-3 과 같은 꼴이고, 문구는 「요청의 X-Forwarded-For 를 읽을 수 없습니다」다. 엣지 IP(`getRemoteAddr`)로 돌아가지 않는다. 확인이 켜져 있으면 TCP 피어는 늘 CloudFront 엣지이고 엣지는 여럿이다. 그래서 자기 버킷을 다 쓴 방문자가 XFF 를 일부러 두 줄로 보내면 엣지마다 새 버킷을 얻게 된다.<br>⑤ 차례: PA-4 의 헬스 예외를 먼저 보고, 다음에 헤더(403), 마지막에 XFF(400)를 본다.<br>필터는 헤더가 맞을 때 `ClientIp` 의 메서드 하나를 불러 믿을지 묻는다. 헤더를 읽고 판정하는 일은 `ClientIp` 한 곳에만 둔다.<br>설정이 없을 때의 `getRemoteAddr` 는 그대로다. 그때는 TCP 피어가 실제 방문자다. 설정이 켜진 채 속성이 없는 요청(헬스 예외)도 `of` 는 `getRemoteAddr` 를 돌려준다(헬스는 `of` 를 부르지 않는다) | AWS 문서(확인 — 4절): 방문자가 XFF 를 보내면 CloudFront 는 **그 끝에 방문자의 TCP 주소를 덧붙인다.** 그 앞 조각은 방문자가 쓴 값이다. 원문 72:137-139 도 마지막 값을 쓴다.<br>`ofLiteral` 동작(JDK 25.0.5 jshell 로 확인): `localhost`·`unknown`·`198.51.100.7:443`·빈 글자·앞 공백은 IAE 를 던진다. `::ffff:192.0.2.2` 는 Inet4 `192.0.2.2` 가 된다. `1`(→0.0.0.1)·`010.1.1.1`·`[2001:db8::1]` 도 읽고, 영역 붙은 주소(`%…`)는 기계에 따라 다르다. 마지막 조각은 CloudFront 가 쓰므로 위조 길은 아니다.<br>**U6 (다) LB 를 쓰면 마지막 값이 엣지 IP 가 된다** → RA-1 | `CloudFront-Viewer-Address`. 원본 요청 정책에 따로 넣어야 하고 `IP:포트` 를 풀어야 한다. 형식은 AWS 예제 주석에서만 보았다.<br>줄이 둘일 때 줄들을 이어 마지막 조각 쓰기. CloudFront 가 첫 줄 끝에 덧붙인다면 그대로 위조가 된다. 어느 줄에 덧붙이는지는 확인하지 못했다.<br>믿지 못할 때 엣지 IP 로 돌아가기. 위 ④의 구멍이 생긴다.<br>믿지 못할 때 고정 키 하나. 추가 버킷이 1개로 묶이지만, 상태가 셋(믿음·못 믿음·꺼짐)이 되어 `of` 의 기록 값까지 따로 정해야 한다 |
| **PA-6** | **IPv6 /64 묶음은 한도 키에만 쓴다.**<br>`ClientIp.of` 는 기록용 전체 주소를 돌려준다. 작업 로그의 `ip` 칸은 `inet` 이다(V3__admin_shell.sql:19, OperationLog.java:78-84).<br>새 `ClientIp.key` 는 한도 키를 돌려준다. IPv6 이면 아래 64비트를 0 으로 한 `…/64` 이고, IPv4 는 그대로이며, 읽지 못하는 값은 원래 글자다.<br>키를 만드는 9줄을 `key` 로 바꾼다:<br>· AdminRateLimitFilter.java:53<br>· LoginController.java:93 — 같은 메서드의 작업 로그(:146)는 `of` 를 따로 부른다<br>· VerifyController.java:76<br>· SignupController.java:133<br>· PasswordResetController.java:121<br>· CartController.java:168<br>· CheckoutController.java:241<br>· OrdersController.java:215<br>· PostsController.java:410(조회수) | EQ10(decisions.md:1907), M-2(:7091), M-4(:4001).<br>원본 확인과 관계없이, 서버가 IPv6 로 직접 열려 있을 때에도 맞는 묶음이다 | `of` 안에서 /64 로 묶기. 호출처는 그대로지만 IPv6 작업 로그가 망 주소가 된다(`inet` 칸은 그 값도 받는다). 대신 개요의 「`ClientIp` 한 곳만」(:93)에서 9줄 벗어난다 → RA-6 |
| **PA-7** | **표준 기능은 쓰지 않고, 그것이 켜지지 않게 한 줄로 막는다**: `server.forward-headers-strategy=none`.<br>· Tomcat `RemoteIpValve`(`native`)는 TCP 피어가 내부·신뢰 프록시 목록에 들 때만 헤더를 읽는다. 그래서 CloudFront 대역 목록이 필요하고, 이는 PA-1 에서 버린 길이다. 엔진 단계에서 돌기 때문에 비밀 헤더 대조 결과도 쓸 수 없다. 밸브가 켜지면 `X-Forwarded-Host`·`-Port`·`-Proto` 까지 반영한다. Host·Port 는 속성 기본값으로, Proto 는 바이트코드에서 비어 있으면 `X-Forwarded-Proto` 를 넣는 것으로 확인했다.<br>· Spring `ForwardedHeaderFilter`(`framework`)는 XFF 의 **맨 왼쪽** 값을 쓴다. CloudFront 뒤에서 그 값은 방문자가 쓴 값이다.<br>· 막는 까닭: 속성의 기본은 「미설정」이고, 그때 Boot 는 클라우드 플랫폼을 감지해 켠다(확인 — `getOrDeduceUseForwardHeaders` 바이트코드). 4.1.2 의 감지 목록에는 `KUBERNETES`·`AWS_ECS` 등이 있다. 그렇게 바뀌면 내부 대역(127/8·10/8 …)에서 온 XFF 를 믿게 되어, 「`getRemoteAddr` 는 TCP 피어다」라는 이 설계의 전제가 깨진다.<br>· **이 한 줄이 막는 것은 자동 감지뿐이다.** Boot 4.1.2 는 `server.tomcat.remoteip.remote-ip-header` 나 `protocol-header` 에 값이 있으면 전략과 관계없이 밸브를 켠다(확인 — `TomcatWebServerFactoryCustomizer.customizeRemoteIpValve` 바이트코드). 그래서 4-E 에 「이 두 속성은 넣지 않는다」를 한 줄 넣는다 | 확인(4절):<br>· 4.1.2 jar 메타데이터의 속성 이름과 기본값<br>· Tomcat 11 javadoc 의 처리 순서<br>· spring-web 7.0.10 `ForwardedHeaderUtils` 바이트코드(`getLeftMostValue`)<br>· Spring 문서 「신뢰 경계의 프록시가 forwarded 헤더를 지워야 한다」<br>· `CloudPlatform` 열거값<br>`X-Forwarded-Proto`·`-Host` 를 무시해도 잃는 것이 없다:<br>· 요청의 scheme·host 를 읽는 코드가 없다. `getScheme` 세 곳은 모두 `site.url` 의 URI 를 읽는다(InstallService.java:76, ConfigFile.java:127, MailLinks.java:18).<br>· 쿠키의 Secure 는 `site.url` 로 정한다(Launcher.java:125) | `RemoteIpValve` 에 대역 정규식을 넣는 방법, `ForwardedHeaderFilter` |

## 2. 동작 표

| 설정 `origin.secret` | 요청 | 결과 | 한도 키·작업 로그 `ip` |
|---|---|---|---|
| 없음 | 무엇이든(헤더·XFF 를 보내도 같다) | 지금 그대로 | TCP 피어 |
| 있음 | 헤더가 맞고 XFF 를 믿을 수 있다 | 통과 | XFF 마지막 값(PA-5) |
| 있음 | 헤더는 맞지만 XFF 를 믿을 수 없다(없음·두 줄·못 읽음) | 400 | 한도·기록에 닿지 않는다 |
| 있음 | 헤더가 없거나 틀리고, 정확히 `GET /api/health` | 200 | 헬스에는 한도가 없다 |
| 있음 | 헤더가 없거나 틀리고, 그 밖의 요청 | 403 | 한도·기록에 닿지 않는다 |
| 키는 있으나 꼴이 틀림 | — | 뜨지 않고 종료 1 | — |
| (설치 컨텍스트) | 무엇이든 | 지금 그대로 | TCP 피어 |

**켜는 차례**(4-E 가 문서로 쓴다)
1. CloudFront 원본 설정에 헤더를 더한다.
2. 설정 파일에 같은 값을 넣는다.
3. **프로세스를 다시 시작한다.** 사이트 유형 전환의 컨텍스트 재시작은 설정 파일을 다시 읽지 않는다.

1~3 사이에는 서버가 헤더를 무시하므로 잠기지 않는다(P4A-8). 끌 때는 그 줄을 지우고 다시 시작한다.

## 3. 완료 기준

- 시험은 `127.0.0.1` 로 보낸다. CloudFront 가 붙일 헤더는 시험이 직접 붙인다. 개요의 (ㄴ) 방식이지만, 루프백 대역 서버는 필요 없다.
- XFF 를 두 줄로 보내는 시험은 `TestHttp` 의 `Map` 헤더로는 만들 수 없다. `HttpRequest.Builder.header` 를 두 번 부른다.
- 로그인 한도 시험(P4A-1·2·3·7·10)에서 지킬 것:
  - 시도마다 이메일을 바꾼다. 계정 한도(`loginAccount` 기본 5)가 IP 한도(10)보다 먼저 닿기 때문이다(LoginController.java:166-170).
  - `AuthFixture.start` 는 `login-ip`·`admin-ip` 를 100000 으로 주므로(AuthFixture.java:57-62) `startWith` 로 띄운다.
- CloudFront 자체의 동작은 미실행이다.

### 3.1 위조로 뚫리는 길 — 뚫리면 실패

| # | 단언 |
|---|---|
| **P4A-1** | 설정이 있고 헤더가 없거나 틀리면 **403** 이다.<br>· 틀린 헤더의 꼴: 한 글자 다름, 앞 31자만, 빈 값, 대소문자 바꿈, 앞뒤 공백 붙임, 두 줄 중 첫 줄이 틀림.<br>· 응답: Problem Details, 헤더 넷, `Set-Cookie` 없음.<br>· 경로: `GET /api/me`, `POST /api/auth/login`, 관리 경로, `POST /api/webhooks/payment/x`, 지어낸 경로(404 가 아니라 403), `POST /api/health`, `/api/health/`, `/api/health;x`, `/API/health`.<br>· 거부된 로그인을 20번 보낸 뒤에도, 같은 XFF 에 맞는 헤더를 붙인 로그인은 200 이다. 거부된 요청이 한도에 닿지 않았다는 뜻이다 |
| **P4A-2** | 설정이 있고 헤더가 맞으며 `X-Forwarded-For: 203.0.113.66, 198.51.100.7` 이면, 로그인 성공 작업 로그의 `ip` 가 198.51.100.7 이다.<br>앞 조각을 매번 바꿔 실패 로그인을 10번 보내면 11번째가 429 다. 모두 한 버킷을 쓴다는 뜻이다(loginIp 기본 10, RateLimitProperties.java) |
| **P4A-3** | 설정이 있고 헤더가 맞아도, 아래 XFF 는 **400** 이고 한도·기록에 닿지 않는다.<br>· XFF 가 두 줄<br>· 마지막 조각이 `localhost`·`unknown`·`198.51.100.7:443`·빈 값<br>· XFF 가 없음<br>**구멍 시험**: 방문자 V 가 자기 login-ip 버킷을 다 쓴 뒤 맞는 헤더와 XFF 두 줄로 로그인하면 400 이다. 429 도 401 도 아니다. 엣지 IP 로 돌아가는 설계였다면 시험 피어 `127.0.0.1` 의 새 버킷으로 로그인 처리기에 닿으므로, 이 시험이 실패한다 |
| **P4A-4** | 다른 출처 헤더는 언제나 무시한다. `X-Real-IP`·`Forwarded`·`CloudFront-Viewer-Address`·`True-Client-IP` 를 보내도, 설정 유무와 관계없이 키와 작업 로그가 바뀌지 않는다.<br>설정이 없으면 XFF 도 무시한다 |
| **P4A-5** | `--spring.main.cloud-platform=kubernetes` 로 띄워도 P4A-4 그대로다. PA-7 의 한 줄을 빼면 이 시험이 실패해야 한다. 이 Red 는 지금은 추정이고, 계획의 첫 Task 에서 확인한다 |
| **P4A-6** | 비밀 값이 새지 않는다. 깨진 설정 문구, WARN, `ConfigFile.toString` 어디에도 값이 없다. 대조가 `MessageDigest.isEqual` 인지는 시험이 아니라 검토 항목이다 |
| **P4A-7** | IPv6 묶음이 맞다.<br>· `key` 가 `2001:db8:1:2::a` 와 `2001:db8:1:2:ffff::1` 을 같은 키로, `2001:db8:1:3::1` 을 다른 키로 본다.<br>· `::ffff:192.0.2.2` 의 키는 `192.0.2.2` 다.<br>· 같은 /64 의 두 주소를 XFF 로 보낸 실패 로그인이 한 버킷을 쓴다.<br>· 작업 로그 `ip` 에는 전체 주소가 남는다 |
| **P4A-13** | **재시작에도 남는다.** 설정이 있는 채 사이트 유형을 전환해도 헤더 없는 요청은 403, 맞는 헤더는 200 이다(`SiteTypeApiTest`·`RestartTest` 의 틀) |
| **P4A-14** | 헤더 없는 깨진 요청(Tomcat 이 필터 앞에서 거부하는 꼴)은 200 이 아니고 본문에 앱 데이터가 없다 |

### 3.2 잠겨서 관리자가 못 들어가는 길 — 잠기면 실패

| # | 단언 |
|---|---|
| **P4A-8** | **설정이 없으면 지금 그대로다.** 아래 기존 시험이 고치지 않은 채 녹색이다.<br>· `X_Forwarded_For_를_바꿔_보내도_한_번만_센다`(PostsApiTest.java:1789)<br>· MailApiTest.java:268, PasswordResetApiTest.java:246<br>· InstallApiTest<br>· `mise run e2e`<br>**켜는 차례도 시험한다.** 설정 없이 맞는 헤더와 XFF 를 보내면 200 이고 키는 TCP 피어다. 같은 값을 넣고 다시 띄우면 같은 요청이 200 이고 키는 XFF 마지막 값이다 |
| **P4A-9** | 설정이 있고 헤더가 맞으면, 로그인 → `/api/me` → CSRF 토큰을 붙인 관리 쓰기 하나가 모두 정상이다 |
| **P4A-10** | **D86 1.12 회귀**(원문 시험 `TestLoginRateLimitIsPerVisitorBehindTheProxy` 꼴, 원문 86:50).<br>같은 루프백 피어에서 방문자 A 가 login-ip(10)·admin-ip(60)를 다 써도, 방문자 B 는 로그인과 관리 경로를 통과한다. A 는 B 의 이메일을 쓰지 않는다 |
| **P4A-11** | 설정이 있고 헤더가 없어도 `GET /api/health` 는 200 이다 |
| **P4A-12** | 설정 파일 읽기:<br>· 키가 없으면 꺼진다.<br>· 빈 값, 31자, 공백 포함, 비 ASCII 는 종료 1 이다.<br>· 32자면 켜진다.<br>· `render` → `load` 를 거쳐도 값이 그대로다.<br>· 설치가 쓴 파일에는 키가 없다(InstallService 는 9인자 생성자를 그대로 쓴다) |

## 4. 확인한 것과 못 한 것

**확인(2026-12-15)**
- AWS CloudFront 개발자 안내서(context7 `/websites/aws_amazon_amazoncloudfront_developerguide`)
  - 「Request and response behavior for custom origins」
    - Client IP addresses 절: CloudFront 는 XFF 끝에 방문자 주소를 덧붙인다. LB 같은 장치는 그 뒤에 엣지 IP 를 또 붙인다.
    - 헤더 표: `X-Real-IP`·`X-Forwarded-Proto` 는 지운다.
  - 「Configure CloudFront to add custom headers to origin requests」
    - 방문자 요청에 같은 이름이 있으면 값을 덮어쓴다.
    - 붙일 수 없는 이름 목록이 있다.
  - 「Restrict access to files on custom origins」
    - 원본은 그 헤더가 있는 요청만 받게 하라고 안내한다.
    - 뷰어·원본 프로토콜 정책을 함께 써야 헤더가 암호화된 채 다닌다.
    - 값을 바꿀 때는 겹쳐 받는 차례를 권한다.
- Tomcat 11 `RemoteIpValve` javadoc(context7 `/websites/tomcat_apache_tomcat-11_0-doc`): TCP 피어가 목록에 들 때만 헤더를 읽고, 값은 오른쪽부터 본다.
- Spring Boot 4.1.2 jar 메타데이터
  - `server.forward-headers-strategy`(spring-boot-web-server)
  - `server.tomcat.remoteip.*` 기본값(spring-boot-tomcat)
  - `spring.main.cloud-platform`(spring-boot)
- javap
  - `ForwardHeadersStrategy` = NATIVE·FRAMEWORK·NONE
  - `CloudPlatform` = NONE·CLOUD_FOUNDRY·HEROKU·SAP·NOMAD·KUBERNETES·AZURE_APP_SERVICE·AWS_ECS
  - spring-boot-tomcat 4.1.2 `TomcatWebServerFactoryCustomizer.customizeRemoteIpValve`(`javap -c`): `protocol-header`·`remote-ip-header` 중 하나에 값이 있거나 forwarded 전략이 켜져 있으면 밸브를 만든다. `protocol-header` 가 비어 있으면 `X-Forwarded-Proto` 를 넣는다
- Boot 4.1.2 가 관리하는 판: spring-framework 7.0.10, tomcat 11.0.27(spring-boot-dependencies-4.1.2.pom:196·215).
  - spring-web 7.0.10 `ForwardedHeaderUtils.parseForwardedFor` 가 `getLeftMostValue` 를 부른다(javap).
  - Spring Framework 문서 「Security Considerations」(context7).
- spring-session-core 4.1.1 의 `SessionRepositoryFilter.DEFAULT_ORDER` 는 -2147483598 이다(javap).
- JDK temurin 25.0.5 의 `InetAddress.ofLiteral`: PA-5 에 적은 값들을 jshell 로 돌려 보았다.
- 코드: 요청의 scheme·host 를 읽는 곳이 0이다. grep 대상은 `isSecure|getScheme|getServerName|getRequestURL|getServerPort|getRemoteHost` 다.

**확인 못 함(추정·미확인)**
- CloudFront
  - 방문자가 XFF 를 두 줄로 보낼 때 어떻게 처리하는지. 그래서 PA-5 는 두 줄을 믿지 않는다.
  - 원본 헤더 값의 최대 길이와 허용 글자.
  - 배포 설정을 바꾼 뒤 엣지에 퍼지는 시간. RA-3 의 틈이 얼마나 긴지가 여기에 달렸다.
  - `CloudFront-Viewer-Address` 의 형식. AWS 예제 주석에서만 보았다.
- 클라우드 플랫폼이 감지되면 forwarded 전략이 바뀐다는 말은 4.1 이 아닌 현재 판 문서에서 읽었다. 그 문서는 속성 이름도 `server.request.header.forwarded.strategy` 로 다르다. 4.1.2 의 동작은 P4A-5 로 확인한다.
- Lightsail
  - 방화벽이 CloudFront 관리형 접두사 목록을 받는지.
  - LB 헬스 확인이 사용자 정의 헤더를 붙이는지.
- 실제 CloudFront 를 거친 요청은 미실행이다(U4, CLAUDE.md:63).

## 5. 사용자 확인 전 — 위험

| # | 무엇 | 선택지 | 추천 |
|---|---|---|---|
| **RA-1** | **원본 TLS(U6)에 기대는 곳.** 코드는 scheme 을 보지 않으므로 셋 모두에서 같다. 달라지는 것은 ①의 세기와 ②의 규칙이다 | (가) 원본이 HTTP. 비밀 헤더가 인터넷 구간을 평문으로 다닌다. 경로 위에서 엿보면 ①②가 함께 뚫린다. AWS 는 뷰어·원본 프로토콜 정책을 함께 써서 헤더를 암호화하라고 한다.<br>(나) Tomcat 이 TLS 를 한다. 4-A 는 그대로이고 서버 설정은 4-E 가 쓴다.<br>(다) Lightsail LB. LB 가 엣지 IP 를 XFF 끝에 덧붙이므로 PA-5 의 「마지막 값」이 틀린다. 「끝에서 둘째」로 고쳐야 한다(4-A 수정). LB 헬스 확인은 경로가 `/api/health` 이면 PA-4 로 통과한다 | (나). 개요 U6 의 추천과 같다. 4-A 는 (가)·(나) 어느 쪽에서도 고칠 것이 없다 |
| **RA-2** | **키가 없으면 꺼진다(fail-open).** 운영자가 값을 넣지 않으면 원본이 열린 채로 남는다. 그때도 XFF 는 믿지 않으므로 IP 위조는 되지 않는다. 다만 CloudFront 뒤라면 1.12(사이트 전체가 한 버킷)가 남는다 | (가) 끄고 WARN 한 줄을 남긴다.<br>(나) `site.url` 이 https 면 키를 필수로 한다. 설치가 키를 쓰지 않으므로 설치 직후 운영 컨텍스트가 모두 403 이 되어 잠긴다.<br>(다) 설치가 값을 만들어 보여 준다. 설치 API·화면이 커지고, CloudFront 를 먼저 설정하지 않았으면 잠긴다 | (가). **이 선택이면 D-3 의 NFR-106 과 D86 1.12 는 설정했을 때만 충족된다** — 사용자 확인을 받아 `decisions.md` 에 남기고, 4-E 의 「켜는 차례」 셋은 선택이 아니라 배포 필수로 적는다 |
| **RA-3** | **값이 하나뿐이라 바꾸는 동안 403 틈이 생긴다.** AWS 는 새 값을 먼저 보내고, 서버가 둘 다 받게 한 뒤, 옛 값을 지우라고 권한다. 값이 하나면 CloudFront 를 바꾼 뒤 서버를 재시작할 때까지 403 이다. 틈의 길이는 미확인이다 | (가) 값 하나. `ponytail:` 주석에 「정기적으로 바꾸게 되면 둘을 받는다」를 남긴다.<br>(나) 공백으로 나눈 값 둘을 받는다. 몇 줄이 는다 | (가) |
| **RA-4** | **헬스 예외**(PA-4) | (가) `GET /api/health` 정확 일치만.<br>(나) 예외 없음.<br>(다) 루프백 예외. 같은 서버의 프록시 뒤에 두면 확인이 꺼진다 | (가) |
| **RA-5** | **제한기 키 상한(개요 #5).**<br>4-A 뒤에는 방문자 IP 마다 키가 생긴다. 그래서 키 1만 개 상한을 여러 IP 로 채우기가 지금보다 쉬워진다. 지금은 CloudFront 뒤 IP 가 하나라 어렵다(decisions.md:2835).<br>/64 묶음은 주소 하나가 만드는 키를 줄일 뿐이다. /48 하나에는 /64 가 65,536개 들어 있다(계산).<br>상한이 차면 429 로 닫히므로 위조로 뚫리지는 않는다. 가용성 문제다. 닿는 곳:<br>· reset-ip 와 관리자 mail-test 가 함께 쓰는 상한(:2835)<br>· 담기(:5938)<br>· 비회원 조회(:6831)<br>· 조회수가 멈춤(:4001) | (가) 4-A 는 상한을 그대로 두고 4-B(IP 한도)에서 함께 본다.<br>(나) 4-A 에서 상한 구조를 바꾼다.<br>(다) 앞단 WAF 의 레이트 리밋(원문 72:183, 4-E·4-F) | (가)+(다) |
| **RA-6** | **/64 묶음과 고칠 호출처 9줄**(PA-6). 같은 /64 를 쓰는 사람들(한 집, 한 사무실 — 추정)은 한 버킷을 나눠 쓴다 | (가) `of` 와 `key` 로 나눈다.<br>(나) `of` 하나에서 묶는다. 호출처는 0줄이지만 IPv6 작업 로그가 망 주소로 남는다 | (가) |

**한계**(위험 표에 올리지 않고 받아들이는 것)
- 비밀 값이 새면 ①과 ②가 함께 무너진다. 샐 수 있는 곳: 설정 파일 백업, AWS 콘솔을 읽을 수 있는 사람, RA-1 (가)의 평문 구간. 회복은 값 바꾸기다(RA-3).
- 방문자나 중간 프록시가 XFF 를 두 줄로 보내고 CloudFront 가 그 두 줄을 그대로 넘긴다면, 그 방문자는 모든 요청에 400 을 받는다(PA-5 ④). CloudFront 가 두 줄을 어떻게 다루는지는 미확인이다. 브라우저는 XFF 를 보내지 않으므로 드물다고 본다(추정).
- PG 웹훅이나 외부 감시가 원본 주소로 바로 부르면 403 이다(헬스는 제외). 웹훅이 막히면 A-603 에 아무 기록도 남지 않는다(원문 72:196-200). 그래서 4-E 에 「웹훅 주소는 CloudFront 도메인으로 등록한다」를 한 줄 넣는다.
- 4-E 에 한 줄: 요청 헤더를 찍는 설정(`spring.mvc.log-request-details`, coyote DEBUG, 접근 로그의 `%{X-Origin-Verify}i`)을 켜지 않고, 값을 기동 인자로 주지 않는다(`ps` 에 보인다). 이 설정들이 실제로 찍는지는 확인하지 않았다.
- 4-F 에 넘길 것: CloudFront 가 웹훅의 POST 와 PG 서명 헤더를 원본에 넘기게 한다(원문 72:196-200 의 WAF 예외와 같은 줄).
- Lightsail 방화벽으로 CloudFront 대역만 여는 것은 겹치는 방어다. 대역이 바뀌므로(원문 72:144) 4-E·4-F 에 둔다.

---

- **이 문서가 하지 않은 것**: 코드·빌드·시험, 저장소 파일 변경.
- **조회 기록(2026-12-15)**
  - context7: `/websites/aws_amazon_amazoncloudfront_developerguide`, `/websites/tomcat_apache_tomcat-11_0-doc`, `/websites/spring_io_spring-boot`(4.1 색인이 없어 현재 판이 나왔다), `/websites/spring_io_spring-framework_reference`
  - 로컬 `~/.m2` 의 jar: 메타데이터(`unzip -p`)와 `javap`
  - JDK 25 `jshell`
